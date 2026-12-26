/* Copyright (c) 2001-2025, The HSQL Development Group
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * Redistributions of source code must retain the above copyright notice, this
 * list of conditions and the following disclaimer.
 *
 * Redistributions in binary form must reproduce the above copyright notice,
 * this list of conditions and the following disclaimer in the documentation
 * and/or other materials provided with the distribution.
 *
 * Neither the name of the HSQL Development Group nor the names of its
 * contributors may be used to endorse or promote products derived from this
 * software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL HSQL DEVELOPMENT GROUP, HSQLDB.ORG,
 * OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */


package org.hsqldb;

import java.util.Arrays;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;
import org.hsqldb.index.Index;
import org.hsqldb.lib.ArrayUtil;
import org.hsqldb.lib.HsqlArrayList;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.navigator.RowIterator;
import org.hsqldb.persist.DataSpaceManager;
import org.hsqldb.persist.PersistentStore;
import org.hsqldb.rights.Grantee;
import org.hsqldb.types.Type;
import org.hsqldb.types.Types;

/**
 * The methods in this class perform alterations to the structure of an
 * existing table which may result in a new Table object
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.3
 * @since 1.7.0
 */
public class TableWorks {

    OrderedHashSet<HsqlName> emptySet = new OrderedHashSet<>();
    private Database         database;
    private Table            table;
    private Session          session;

    public TableWorks(Session session, Table table) {

        this.database = table.database;
        this.table    = table;
        this.session  = session;

        if (table.isView()) {
            throw Error.error(ErrorCode.X_42524);
        }
    }

    public Table getTable() {
        return table;
    }

    void checkCreateForeignKey(Table fkTable, Constraint c) {

        int[] cols = c.getRefColumns();

        for (int i = 0; i < cols.length; i++) {
            ColumnSchema column = fkTable.getColumn(cols[i]);

            if (column.isSystemPeriod()) {
                throw Error.error(ErrorCode.X_42517);
            }
        }

        boolean check = c.hasTriggeredAction();

        if (check) {
            for (int i = 0; i < c.core.refCols.length; i++) {
                ColumnSchema col = fkTable.getColumn(c.core.refCols[i]);

                if (col.isGenerated()) {
                    throw Error.error(ErrorCode.X_42524, col.getNameString());
                }
            }
        }

        if (c.core.mainName == fkTable.getName()) {
            if (ArrayUtil.haveCommonElement(c.core.refCols, c.core.mainCols)) {
                throw Error.error(ErrorCode.X_42527);
            }
        }

        // column defaults
        check = c.getUpdateAction()
                == SchemaObject.ReferentialAction.SET_DEFAULT
                || c.getDeleteAction()
                   == SchemaObject.ReferentialAction.SET_DEFAULT;

        if (check) {
            for (int i = 0; i < c.core.refCols.length; i++) {
                ColumnSchema col     = fkTable.getColumn(c.core.refCols[i]);
                Expression   defExpr = col.getDefaultExpression();

                if (defExpr == null) {
                    String columnName = col.getName().statementName;

                    throw Error.error(ErrorCode.X_42521, columnName);
                }
            }
        }

        check = c.core.updateAction == SchemaObject.ReferentialAction.SET_NULL
                || c.core.deleteAction
                   == SchemaObject.ReferentialAction.SET_NULL;

        if (check && !session.isProcessingScript()) {
            for (int i = 0; i < c.core.refCols.length; i++) {
                ColumnSchema col = fkTable.getColumn(c.core.refCols[i]);

                if (!col.isNullable() || col.isPrimaryKey()) {
                    String columnName = col.getName().statementName;

                    throw Error.error(ErrorCode.X_42520, columnName);
                }
            }
        }

        database.schemaManager.checkSchemaObjectNotExists(c.getName());

        // duplicate name check for a new fkTable
        if (fkTable.getConstraint(c.getName().name) != null) {
            throw Error.error(ErrorCode.X_42504, c.getName().statementName);
        }

        // existing FK check
        if (fkTable.getFKConstraintForColumns(c.core.mainTable,
                c.core.mainCols,
                c.core.refCols) != null) {
            throw Error.error(ErrorCode.X_42528, c.getName().statementName);
        }

        if (c.core.mainTable.isTemp() != fkTable.isTemp()) {
            throw Error.error(ErrorCode.X_42524, c.getName().statementName);
        }

        Constraint unique = c.core.mainTable.getUniqueConstraintForColumns(
            c.core.mainCols);

        if (unique == null) {
            throw Error.error(
                ErrorCode.X_42529,
                c.getMain().getName().statementName);
        }

        // check after UNIQUE check
        c.core.mainTable.checkReferentialColumnsMatch(
            session,
            c.core.mainCols,
            fkTable,
            c.core.refCols);
        ArrayUtil.reorderMaps(
            unique.getMainColumns(),
            c.getMainColumns(),
            c.getRefColumns());

        boolean[] checkList = c.core.mainTable.getColumnCheckList(
            c.core.mainCols);
        Grantee grantee = session.getGrantee();

        grantee.checkReferences(c.core.mainTable, checkList);
    }

    /**
     * Creates a foreign key on an existing table. Foreign keys are enforced by
     * indexes on both the referencing (child) and referenced (main) tables.
     *
     * <p> Since version 1.7.2, a unique constraint on the referenced columns
     * must exist. The non-unique index on the referencing table is now always
     * created whether or not a PK or unique constraint index on the columns
     * exist. Foreign keys on temp tables can reference other temp tables with
     * the same rules above. Foreign keys on permanent tables cannot reference
     * temp tables. Duplicate foreign keys are now disallowed.
     *
     * @param c the constraint object
     */
    void addForeignKey(Constraint c) {

        checkModifyTable(false);
        checkCreateForeignKey(table, c);

        Constraint uniqueConstraint =
            c.core.mainTable.getUniqueConstraintForColumns(
                c.core.mainCols);
        Index   mainIndex = uniqueConstraint.getMainIndex();
        boolean isForward = false;

        if (c.core.mainTable.getSchemaName() == table.getSchemaName()) {
            int offset = database.schemaManager.getTableIndex(table);

            if (offset != -1
                    && offset
                       < database.schemaManager.getTableIndex(
                           c.core.mainTable)) {
                isForward = true;
            }
        } else {
            isForward = true;
        }

        HsqlName mainName = database.nameManager.newAutoName(
            "REF",
            c.getName().name,
            table.getSchemaName(),
            table.getName(),
            SchemaObject.INDEX);
        HsqlName indexName =
            session.database.nameManager.newConstraintIndexName(
                table.getName(),
                c.getName(),
                session.database.sqlSysIndexNames);
        Index refIndex = table.createIndexStructure(
            indexName,
            c.core.refCols,
            null,
            null,
            false,
            false,
            true,
            isForward);

        c.core.uniqueName = uniqueConstraint.getName();
        c.core.mainName   = mainName;
        c.core.mainIndex  = mainIndex;
        c.core.refTable   = table;
        c.core.refName    = c.getName();
        c.core.refIndex   = refIndex;
        c.isForward       = isForward;

        if (!session.isProcessingScript()) {
            c.checkReferencedRows(session, table);
        }

        Table tn = table.moveDefinition(
            session,
            table.tableType,
            ColumnSchema.emptyArray,
            c,
            refIndex,
            new int[0],
            0,
            emptySet,
            emptySet);

        if (!session.isProcessingScript()) {
            moveData(table, tn, new int[]{}, 0);
        }

        database.schemaManager.addSchemaObject(c);
        setNewTableInSchema(tn);

        Table mainTable = database.schemaManager.getUserTable(
            c.core.mainTable.getName());

        mainTable.addConstraint(new Constraint(mainName, c));
        updateConstraints(tn, emptySet);
        database.schemaManager.recompileDependentObjects(tn);
        database.schemaManager.recompileDependentObjects(mainTable);

        table = tn;
    }

    /**
     * Checks if the attributes of the Column argument, c, are compatible with
     * the operation of adding such a Column to the Table argument, table.
     *
     * @param col the Column to add to the Table, t
     */
    void checkAddColumn(ColumnSchema col) {

        checkModifyTable(true);

        if (table.isText() && !table.isEmpty(session)) {
            throw Error.error(ErrorCode.X_S0521);
        }

        if (table.findColumn(col.getName().name) != -1) {
            throw Error.error(ErrorCode.X_42504);
        }

        if (col.isPrimaryKey() && table.hasPrimaryKey()) {
            throw Error.error(ErrorCode.X_42530);
        }

        if (col.isIdentity() && table.hasIdentityColumn()) {
            throw Error.error(ErrorCode.X_42525);
        }

        if (!table.isEmpty(session)
                && !col.hasDefault()
                && (!col.isNullable() || col.isPrimaryKey())
                && !col.isIdentity()) {
            throw Error.error(ErrorCode.X_42531);
        }
    }

    void addColumn(
            ColumnSchema column,
            int colIndex,
            HsqlArrayList<Constraint> constraints) {

        HsqlArrayList<HsqlArrayList<Constraint>> constraintLists =
            new HsqlArrayList<>();

        constraintLists.add(constraints);
        addColumns(
            new ColumnSchema[]{ column },
            new int[]{ colIndex },
            constraintLists);
    }

    /**
     * Adds the columns at the end of the table. The table definition is
     * changed and the rows are copied once for all the columns, and either
     * all the columns are added or none.
     *
     * @param columns the new columns
     * @param constraintLists the constraints of each column: its primary key
     *   or a TEMP constraint, then its UNIQUE, FOREIGN KEY and CHECK
     *   constraints
     */
    void addColumns(
            ColumnSchema[] columns,
            HsqlArrayList<HsqlArrayList<Constraint>> constraintLists) {

        int[] colIndex = new int[columns.length];

        for (int i = 0; i < columns.length; i++) {
            colIndex[i] = table.getColumnCount() + i;
        }

        addColumns(columns, colIndex, constraintLists);
    }

    /**
     * Adds one column at any position, or several columns at the end.
     */
    private void addColumns(
            ColumnSchema[] columns,
            int[] colIndex,
            HsqlArrayList<HsqlArrayList<Constraint>> constraintLists) {

        OrderedHashSet<String> columnNames     = new OrderedHashSet<>();
        OrderedHashSet<String> constraintNames = new OrderedHashSet<>();
        boolean                hasIdentity     = false;

        for (int i = 0; i < columns.length; i++) {
            ColumnSchema column = columns[i];

            checkAddColumn(column);

            if (!columnNames.add(column.getName().name)) {
                throw Error.error(ErrorCode.X_42504, column.getName().name);
            }

            if (column.isIdentity()) {
                if (hasIdentity) {
                    throw Error.error(ErrorCode.X_42525);
                }

                hasIdentity = true;
            }

            // all names are checked before any is registered
            HsqlArrayList<Constraint> constraints = constraintLists.get(i);

            for (int j = 0; j < constraints.size(); j++) {
                Constraint c = constraints.get(j);

                if (c.getConstraintType()
                        == SchemaObject.ConstraintTypes.TEMP) {
                    continue;
                }

                if (!constraintNames.add(c.getName().name)) {
                    throw Error.error(ErrorCode.X_42504, c.getName().name);
                }

                database.schemaManager.checkSchemaObjectNotExists(c.getName());
            }
        }

        Constraint primaryKey = null;

        for (int i = 0; i < columns.length; i++) {
            Constraint c = constraintLists.get(i).get(0);

            if (c.getConstraintType()
                    != SchemaObject.ConstraintTypes.PRIMARY_KEY) {
                continue;
            }

            if (columns[i].getDataType().isLobType()) {
                throw Error.error(ErrorCode.X_42534);
            }

            if (primaryKey != null) {
                throw Error.error(ErrorCode.X_42532);
            }

            c.core.mainCols = new int[]{ colIndex[i] };

            database.schemaManager.checkSchemaObjectNotExists(c.getName());

            if (table.hasPrimaryKey()) {
                throw Error.error(ErrorCode.X_42530);
            }

            primaryKey = c;
        }

        Table tn = table.moveDefinition(
            session,
            table.tableType,
            columns,
            primaryKey,
            null,
            colIndex,
            1,
            emptySet,
            emptySet);
        HsqlArrayList<Constraint> mainConstraints = new HsqlArrayList<>();

        for (int i = 0; i < columns.length; i++) {
            HsqlArrayList<Constraint> constraints = constraintLists.get(i);
            Constraint mainConstraint = addColumnConstraints(
                tn,
                columns[i],
                colIndex[i],
                constraints,
                primaryKey != null && constraints.get(0) == primaryKey);

            if (mainConstraint != null) {
                mainConstraints.add(mainConstraint);
            }
        }

        for (int i = 0; i < columns.length; i++) {
            columns[i].compile(session, tn);
        }

        checkTriggers(tn);
        moveDataWithDependents(tn, colIndex, 1);

        for (int i = 0; i < mainConstraints.size(); i++) {
            Constraint mainConstraint = mainConstraints.get(i);

            mainConstraint.getMain().addConstraint(mainConstraint);
        }

        for (int i = 0; i < constraintLists.size(); i++) {
            registerConstraintNames(constraintLists.get(i));
        }

        setNewTableInSchema(tn);
        updateConstraints(tn, emptySet);

        for (int i = 0; i < columns.length; i++) {
            database.schemaManager.addSchemaObject(columns[i]);
        }

        database.schemaManager.recompileDependentObjects(tn);
        tn.compile(session, null);

        table = tn;
    }

    /**
     * Moves the rows to the new table. The objects that depend on the table are
     * compiled with the new one before. When this is not possible, or when the
     * rows can't be moved, nothing is changed.
     */
    private void moveDataWithDependents(Table tn, int[] colIndex, int adjust) {

        boolean done = false;

        // the rows of the new table may be accessed by the compilation
        setNewTableSpace(table, tn);
        setNewTableInSchema(tn);

        try {
            database.schemaManager.recompileDependentObjects(tn);
            moveData(table, tn, colIndex, adjust);

            done = true;
        } finally {
            setNewTableInSchema(table);

            if (!done) {
                removeStore(tn);
                database.schemaManager.recompileDependentObjects(table);
            }
        }
    }

    private void removeStore(Table t) {

        if (t.isTemp) {
            Session[] sessions = database.sessionManager.getAllSessions();

            for (int i = 0; i < sessions.length; i++) {
                sessions[i].sessionData.persistentStoreCollection.removeStore(
                    t);
            }
        } else {
            database.persistentStoreCollection.removeStore(t);
        }
    }

    /**
     * Checks that the triggers can be compiled with the new columns, before
     * anything is changed.
     */
    private void checkTriggers(Table tn) {

        TriggerDef[] triggers = table.getTriggers();

        for (int i = 0; i < triggers.length; i++) {
            triggers[i].checkTable(session, tn);
        }
    }

    /**
     * Adds the UNIQUE, FOREIGN KEY and CHECK constraints of a new column to
     * the new table. Returns the constraint to add to the referenced table
     * for a FOREIGN KEY, or null.
     *
     * @param addUnique true when the column is the primary key
     */
    private Constraint addColumnConstraints(
            Table tn,
            ColumnSchema column,
            int colIndex,
            HsqlArrayList<Constraint> constraints,
            boolean addUnique) {

        Index      index          = null;
        Constraint mainConstraint = null;
        boolean    addFK          = false;
        boolean    addCheck       = false;

        for (int i = 1; i < constraints.size(); i++) {
            Constraint c = constraints.get(i);

            switch (c.getConstraintType()) {

                case SchemaObject.ConstraintTypes.UNIQUE : {
                    if (addUnique) {
                        throw Error.error(ErrorCode.X_42522);
                    }

                    if (column.getDataType().isLobType()) {
                        throw Error.error(ErrorCode.X_42534);
                    }

                    addUnique       = true;
                    c.core.mainCols = new int[]{ colIndex };

                    database.schemaManager.checkSchemaObjectNotExists(
                        c.getName());

                    HsqlName indexName = database.nameManager.newAutoName(
                        "IDX",
                        c.getName().name,
                        table.getSchemaName(),
                        table.getName(),
                        SchemaObject.INDEX);

                    // create an autonamed index
                    index = tn.createAndAddIndexStructure(
                        session,
                        indexName,
                        c.getMainColumns(),
                        null,
                        null,
                        true,
                        true,
                        false);
                    c.core.mainTable = tn;
                    c.core.mainIndex = index;

                    tn.addConstraint(c);
                    break;
                }

                case SchemaObject.ConstraintTypes.FOREIGN_KEY : {
                    if (addFK) {
                        throw Error.error(ErrorCode.X_42528);
                    }

                    addFK           = true;
                    c.core.refCols  = new int[]{ colIndex };
                    c.core.mainTable = database.schemaManager.getUserTable(
                        c.getMainTableName());
                    c.core.refTable = tn;
                    c.core.refName  = c.getName();

                    boolean isSelf = table == c.core.mainTable;

                    if (isSelf) {
                        c.core.mainTable = tn;
                    }

                    c.setColumnsIndexes(tn);
                    checkCreateForeignKey(tn, c);

                    Constraint uniqueConstraint =
                        c.core.mainTable.getUniqueConstraintForColumns(
                            c.core.mainCols);
                    boolean isForward = c.core.mainTable.getSchemaName()
                                        != table.getSchemaName();
                    int offset = database.schemaManager.getTableIndex(table);

                    if (!isSelf
                            && offset
                               < database.schemaManager.getTableIndex(
                                   c.core.mainTable)) {
                        isForward = true;
                    }

                    HsqlName indexName = database.nameManager.newAutoName(
                        "IDX",
                        c.getName().name,
                        table.getSchemaName(),
                        table.getName(),
                        SchemaObject.INDEX);

                    index = tn.createAndAddIndexStructure(
                        session,
                        indexName,
                        c.getRefColumns(),
                        null,
                        null,
                        false,
                        true,
                        isForward);
                    c.core.uniqueName = uniqueConstraint.getName();
                    c.core.mainName = database.nameManager.newAutoName(
                        "REF",
                        c.core.refName.name,
                        table.getSchemaName(),
                        table.getName(),
                        SchemaObject.INDEX);
                    c.core.mainIndex  = uniqueConstraint.getMainIndex();
                    c.core.refIndex   = index;
                    c.isForward       = isForward;

                    tn.addConstraint(c);

                    mainConstraint = new Constraint(c.core.mainName, c);
                    break;
                }

                case SchemaObject.ConstraintTypes.CHECK :
                    if (addCheck) {
                        throw Error.error(ErrorCode.X_42528);
                    }

                    addCheck = true;

                    c.prepareCheckConstraint(session, tn);
                    tn.addConstraint(c);

                    if (c.isNotNull()) {
                        column.setNullable(false);
                        tn.setColumnTypeVars(colIndex);

                        if (!table.isEmpty(session) && !column.hasDefault()) {
                            throw Error.error(ErrorCode.X_42531);
                        }
                    }

                    break;
            }
        }

        return mainConstraint;
    }

    void updateConstraints(
            OrderedHashSet<Table> tableSet,
            OrderedHashSet<HsqlName> dropConstraints) {

        for (int i = 0; i < tableSet.size(); i++) {
            Table t = tableSet.get(i);

            updateConstraints(t, dropConstraints);
        }
    }

    void updateConstraints(Table t, OrderedHashSet<HsqlName> dropConstraints) {

        for (int i = t.constraintList.length - 1; i >= 0; i--) {
            Constraint c = t.constraintList[i];

            if (dropConstraints.contains(c.getName())) {
                t.removeConstraint(i);
                continue;
            }

            if (c.getConstraintType()
                    == SchemaObject.ConstraintTypes.FOREIGN_KEY) {
                Table refT = database.schemaManager.getUserTable(
                    c.core.refTable.getName());

                c.core.refTable = refT;

                Table mainT = database.schemaManager.getUserTable(
                    c.core.mainTable.getName());
                Constraint mainC = mainT.getConstraint(c.getMainName().name);

                mainC.core = c.core;
            } else if (c.getConstraintType()
                       == SchemaObject.ConstraintTypes.MAIN) {
                Table mainT = database.schemaManager.getUserTable(
                    c.core.mainTable.getName());

                c.core.mainTable = mainT;

                Table refT = database.schemaManager.getUserTable(
                    c.core.refTable.getName());
                Constraint refC = refT.getConstraint(c.getRefName().name);

                refC.core = c.core;
            }
        }
    }

    OrderedHashSet<Table> dropConstraintsAndIndexes(
            OrderedHashSet<Table> tableSet,
            OrderedHashSet<HsqlName> dropConstraintSet,
            OrderedHashSet<HsqlName> dropIndexSet) {

        OrderedHashSet<Table> newSet = new OrderedHashSet<>();

        for (int i = 0; i < tableSet.size(); i++) {
            Table      t  = tableSet.get(i);
            TableWorks tw = new TableWorks(session, t);

            tw.dropConstraintsAndIndexes(dropConstraintSet, dropIndexSet);
            newSet.add(tw.getTable());
        }

        return newSet;
    }

    /**
     * Drops a set of fk constraints, their indexes and other indexes in table.
     * Uses sets of names which may contain names that are unrelated to
     * this table.
     */
    void dropConstraintsAndIndexes(
            OrderedHashSet<HsqlName> dropConstraintSet,
            OrderedHashSet<HsqlName> dropIndexSet) {

        Table tn = table.moveDefinition(
            session,
            table.tableType,
            ColumnSchema.emptyArray,
            null,
            null,
            new int[0],
            0,
            dropConstraintSet,
            dropIndexSet);

        if (tn.indexList.length == table.indexList.length) {
            database.persistentStoreCollection.removeStore(tn);

            return;
        }

        moveData(table, tn, new int[]{}, 0);

        table = tn;
    }

    void alterIndex(Index index, int[] columns) {

        PersistentStore store = database.persistentStoreCollection.getStore(
            table);
        int       position  = index.getPosition();
        boolean[] modeFlags = new boolean[columns.length];
        Type[]    colTypes  = new Type[columns.length];

        ArrayUtil.projectRow(table.getColumnTypes(), columns, colTypes);

        Index newIndex = database.logger.newIndex(
            index.getName(),
            index.getPersistenceId(),
            table,
            columns,
            modeFlags,
            modeFlags,
            colTypes,
            false,
            false,
            index.isConstraint(),
            index.isForward());

        newIndex.setPosition(position);

        table.getIndexList()[position] = newIndex;

        table.setBestRowIdentifiers();

        Index[] indexes = store.getAccessorKeys();

        indexes[position] = newIndex;

        store.reindex(session, newIndex, null);
        database.schemaManager.recompileDependentObjects(table);
    }

    /**
     * Because of the way indexes and column data are held in memory and on
     * disk, it is necessary to recreate the table when an index is added to a
     * non-empty cached table.
     *
     * <p> With empty tables, Index objects are simply added
     *
     * <p> With MEOMRY and TEXT tables, a new index is built up and nodes for
     * earch row are interlinked (fredt@users)
     *
     * @param col int[]
     * @param name HsqlName
     * @param unique boolean
     * @return new index
     */
    Index addIndex(int[] col, HsqlName name, boolean unique) {

        Index newIndex;

        checkModifyTable(false);

        if (session.isProcessingScript()
                || table.isEmpty(session)
                || table.isIndexingMutable()) {
            newIndex = table.createIndex(
                session,
                name,
                col,
                null,
                null,
                unique,
                false,
                false);
        } else {
            newIndex = table.createIndexStructure(
                name,
                col,
                null,
                null,
                false,
                unique,
                false,
                false);

            Table tn = table.moveDefinition(
                session,
                table.tableType,
                ColumnSchema.emptyArray,
                null,
                newIndex,
                new int[0],
                0,
                emptySet,
                emptySet);

            moveData(table, tn, new int[]{}, 0);

            table = tn;

            setNewTableInSchema(table);
            updateConstraints(table, emptySet);
        }

        database.schemaManager.addSchemaObject(newIndex);
        database.schemaManager.recompileDependentObjects(table);

        return newIndex;
    }

    void addPrimaryKey(Constraint constraint) {

        checkModifyTable(true);

        if (table.hasPrimaryKey()) {
            throw Error.error(ErrorCode.X_42532);
        }

        database.schemaManager.checkSchemaObjectNotExists(constraint.getName());

        Table tn = table.moveDefinition(
            session,
            table.tableType,
            ColumnSchema.emptyArray,
            constraint,
            null,
            new int[0],
            0,
            emptySet,
            emptySet);

        moveData(table, tn, new int[]{}, 0);

        table = tn;

        database.schemaManager.addSchemaObject(constraint);
        setNewTableInSchema(table);
        updateConstraints(table, emptySet);
        database.schemaManager.recompileDependentObjects(table);
    }

    /**
     * A unique constraint relies on a unique index on the table. It can cover
     * a single column or multiple columns.
     *
     * <p> All constraint names are unique
     * within the database. Duplicate constraints (more than one unique
     * constraint on the same set of columns) are not allowed. (fredt@users)
     *
     * @param cols int[]
     * @param name HsqlName
     */
    void addUniqueConstraint(int[] cols, HsqlName name) {

        for (int i = 0; i < cols.length; i++) {
            ColumnSchema column = table.getColumn(cols[i]);

            if (column.isSystemPeriod()) {
                throw Error.error(ErrorCode.X_42517);
            }
        }

        checkModifyTable(false);
        database.schemaManager.checkSchemaObjectNotExists(name);

        if (table.getUniqueConstraintForColumns(cols) != null) {
            throw Error.error(ErrorCode.X_42522);
        }

        // create an autonamed index
        HsqlName indexname = database.nameManager.newAutoName(
            "IDX",
            name.name,
            table.getSchemaName(),
            table.getName(),
            SchemaObject.INDEX);
        Index index = table.createIndexStructure(
            indexname,
            cols,
            null,
            null,
            false,
            true,
            true,
            false);
        Constraint constraint = new Constraint(
            name,
            table,
            index,
            SchemaObject.ConstraintTypes.UNIQUE);
        Table tn = table.moveDefinition(
            session,
            table.tableType,
            ColumnSchema.emptyArray,
            constraint,
            index,
            new int[0],
            0,
            emptySet,
            emptySet);

        moveData(table, tn, new int[]{}, 0);

        table = tn;

        database.schemaManager.addSchemaObject(constraint);
        setNewTableInSchema(table);
        updateConstraints(table, emptySet);
        database.schemaManager.recompileDependentObjects(table);
    }

    void addUniqueConstraint(Constraint constraint) {

        int[] cols = constraint.getMainColumns();

        for (int i = 0; i < cols.length; i++) {
            ColumnSchema column = table.getColumn(cols[i]);

            if (column.isSystemPeriod()) {
                throw Error.error(ErrorCode.X_42517);
            }
        }

        checkModifyTable(false);
        database.schemaManager.checkSchemaObjectNotExists(constraint.getName());

        if (table.getUniqueConstraintForColumns(constraint.getMainColumns())
                != null) {
            throw Error.error(ErrorCode.X_42522);
        }

        Table tn = table.moveDefinition(
            session,
            table.tableType,
            ColumnSchema.emptyArray,
            constraint,
            constraint.getMainIndex(),
            new int[0],
            0,
            emptySet,
            emptySet);

        moveData(table, tn, new int[]{}, 0);

        table = tn;

        database.schemaManager.addSchemaObject(constraint);
        setNewTableInSchema(table);
        updateConstraints(table, emptySet);
        database.schemaManager.recompileDependentObjects(table);
    }

    void addCheckConstraint(Constraint c) {

        checkModifyTable(false);
        database.schemaManager.checkSchemaObjectNotExists(c.getName());
        c.prepareCheckConstraint(session, table);
        c.checkCheckConstraint(session, table);
        table.addConstraint(c);

        if (c.isNotNull()) {
            ColumnSchema column = table.getColumn(c.notNullColumnIndex);

            column.setNullable(false);
            table.setColumnTypeVars(c.notNullColumnIndex);
        }

        database.schemaManager.addSchemaObject(c);
    }

    /**
     * Because of the way indexes and column data are held in memory and on
     * disk, it is necessary to recreate the table when an index is added to or
     * removed from a non-empty table.
     *
     * <p> Originally, this method would break existing foreign keys as the
     * table order in the DB was changed. The new table is now linked in place
     * of the old table (fredt@users)
     *
     * @param indexName String
     */
    void dropIndex(String indexName) {

        Index index;

        checkModifyTable(false);

        index = table.getUserIndex(indexName);

        if (table.isIndexingMutable()) {
            table.dropIndex(session, index.getPosition());
        } else {
            OrderedHashSet<HsqlName> indexSet = new OrderedHashSet<>();

            indexSet.add(table.getIndex(indexName).getName());

            Table tn = table.moveDefinition(
                session,
                table.tableType,
                ColumnSchema.emptyArray,
                null,
                null,
                new int[0],
                0,
                emptySet,
                indexSet);

            moveData(table, tn, new int[]{}, 0);
            setNewTableInSchema(tn);
            updateConstraints(tn, emptySet);

            table = tn;
        }

        if (!index.isConstraint()) {
            database.schemaManager.removeSchemaObject(index.getName());
        }

        database.schemaManager.recompileDependentObjects(table);
    }

    void dropColumn(int colIndex, boolean cascade) {
        dropColumns(new int[]{ colIndex }, new boolean[]{ cascade });
    }

    /**
     * Drops the columns, with one change of the table definition and one
     * copy of its rows. The constraints on dropped columns only and the
     * indexes on a dropped column are dropped with them. A column that is in
     * a constraint with a column that is not dropped, that a FOREIGN KEY
     * references or that another object, such as a view, uses can be
     * dropped only with CASCADE, which drops these objects too. Either all
     * the columns are dropped or none.
     *
     * @param colIndexes the columns, in any order
     * @param cascades CASCADE, or else RESTRICT, for each column
     */
    void dropColumns(int[] colIndexes, boolean[] cascades) {

        for (int i = 0; i < colIndexes.length; i++) {
            HsqlName name = table.getColumn(colIndexes[i]).getName();

            // with CASCADE, the generated columns are dropped too
            for (int j = 0; j < table.getColumnCount(); j++) {
                ColumnSchema             column = table.getColumn(j);
                OrderedHashSet<HsqlName> references =
                    column.getGeneratedColumnReferences();

                if (references == null
                        || !references.contains(name)
                        || ArrayUtil.find(colIndexes, j) >= 0) {
                    continue;
                }

                if (!cascades[i]) {
                    throw Error.error(
                        ErrorCode.X_42536,
                        column.getName().getSchemaQualifiedStatementName());
                }

                colIndexes = (int[]) ArrayUtil.resizeArray(
                    colIndexes,
                    colIndexes.length + 1);
                cascades = (boolean[]) ArrayUtil.resizeArray(
                    cascades,
                    colIndexes.length);

                colIndexes[colIndexes.length - 1] = j;
                cascades[colIndexes.length - 1]   = true;
            }
        }

        int[]     columns = new int[colIndexes.length];
        boolean[] cascade = new boolean[colIndexes.length];

        // the columns in table order, for moveDefinition() and moveData()
        System.arraycopy(colIndexes, 0, columns, 0, colIndexes.length);
        ArrayUtil.sortArray(columns);

        for (int i = 0; i < columns.length; i++) {
            cascade[i] = cascades[ArrayUtil.find(colIndexes, columns[i])];
        }

        OrderedHashSet<HsqlName> columnNames = new OrderedHashSet<>();

        for (int i = 0; i < columns.length; i++) {
            ColumnSchema column = table.getColumn(columns[i]);

            if (column.isSystemPeriod()) {
                throw Error.error(ErrorCode.X_42517);
            }

            if (!columnNames.add(column.getName())) {
                throw Error.error(
                    ErrorCode.X_42577,
                    column.getName().statementName);
            }
        }

        if (columns.length >= table.getColumnCount()) {
            throw Error.error(ErrorCode.X_42591);
        }

        OrderedHashSet<HsqlName>   constraintNameSet = new OrderedHashSet<>();
        OrderedHashSet<Constraint> dependentConstraints =
            new OrderedHashSet<>();
        OrderedHashSet<Constraint> cascadingConstraints =
            new OrderedHashSet<>();
        OrderedHashSet<HsqlName>   indexNameSet      = new OrderedHashSet<>();
        OrderedHashSet<HsqlName>   referencingObjects = new OrderedHashSet<>();

        checkModifyTable(true);

        TriggerDef[] triggers = table.getTriggers();

        for (int i = 0; i < triggers.length; i++) {
            TriggerDef trig = triggers[i];

            if (trig instanceof TriggerDefSQL || trig.condition != null) {
                if (trig.hasOldTable()
                        || trig.hasNewTable()
                        || trig.hasOldRow()
                        || trig.hasNewRow()) {
                    throw Error.error(
                        ErrorCode.X_42502,
                        trig.getName().getSchemaQualifiedStatementName());
                }
            }

            for (int j = 0; j < columns.length; j++) {
                if (!trig.hasUpdateColumn(columns[j])) {
                    continue;
                }

                if (!cascade[j]) {
                    throw Error.error(
                        ErrorCode.X_42536,
                        trig.getName().getSchemaQualifiedStatementName());
                }

                referencingObjects.add(trig.getName());
            }
        }

        // all the checks are done before anything is changed
        for (int i = 0; i < columns.length; i++) {
            for (int j = 0; j < table.constraintList.length; j++) {
                Constraint c = table.constraintList[j];

                if (!c.hasColumn(columns[i])) {
                    continue;
                }

                if (c.hasColumnsOnly(columns)) {
                    dependentConstraints.add(c);

                    continue;
                }

                if (!cascade[i]) {
                    HsqlName name = c.getName();

                    if (c.getConstraintType()
                            == SchemaObject.ConstraintTypes.MAIN) {
                        name = c.getRefName();
                    }

                    throw Error.error(
                        ErrorCode.X_42536,
                        name.getSchemaQualifiedStatementName());
                }

                cascadingConstraints.add(c);
            }

            indexNameSet.addAll(table.getContainingIndexNames(columns[i]));
        }

        for (int i = 0; i < columns.length; i++) {
            OrderedHashSet<HsqlName> references =
                database.schemaManager.getReferencesTo(
                    table.getName(),
                    table.getColumn(columns[i]).getName());

            if (!cascade[i]) {
                mainLoop:
                for (int j = 0; j < references.size(); j++) {
                    HsqlName name = references.get(j);

                    // the dropped columns and the constraints dropped with them
                    if (columnNames.contains(name)) {
                        continue;
                    }

                    for (int k = 0; k < dependentConstraints.size(); k++) {
                        Constraint c = dependentConstraints.get(k);

                        if (c.getName() == name) {
                            continue mainLoop;
                        }
                    }

                    throw Error.error(
                        ErrorCode.X_42536,
                        name.getSchemaQualifiedStatementName());
                }
            }

            referencingObjects.addAll(references);
        }

        dependentConstraints.addAll(cascadingConstraints);
        cascadingConstraints.clear();

        OrderedHashSet<Table> tableSet = new OrderedHashSet<>();

        for (int i = 0; i < dependentConstraints.size(); i++) {
            Constraint c = dependentConstraints.get(i);

            if (c.getConstraintType()
                    == SchemaObject.ConstraintTypes.FOREIGN_KEY) {
                tableSet.add(c.getMain());
                constraintNameSet.add(c.getMainName());
                constraintNameSet.add(c.getRefName());
                indexNameSet.add(c.getRefIndex().getName());
            }

            if (c.getConstraintType() == SchemaObject.ConstraintTypes.MAIN) {
                tableSet.add(c.getRef());
                constraintNameSet.add(c.getMainName());
                constraintNameSet.add(c.getRefName());
                indexNameSet.add(c.getRefIndex().getName());
            }

            constraintNameSet.add(c.getName());
        }

        // a table that references itself is changed below
        tableSet.remove(table);

        tableSet = dropConstraintsAndIndexes(
            tableSet,
            constraintNameSet,
            indexNameSet);

        Table tn = table.moveDefinition(
            session,
            table.tableType,
            ColumnSchema.emptyArray,
            null,
            null,
            columns,
            -1,
            constraintNameSet,
            indexNameSet);

        moveData(table, tn, columns, -1);
        database.schemaManager.removeSchemaObjects(referencingObjects);

        // some of the triggers may have been removed
        tn.triggerList  = table.triggerList;
        tn.triggerLists = table.triggerLists;

        database.schemaManager.removeSchemaObjects(constraintNameSet);
        database.schemaManager.removeSchemaObjects(indexNameSet);

        for (int i = 0; i < columnNames.size(); i++) {
            database.schemaManager.removeSchemaObject(columnNames.get(i));
        }

        database.getGranteeManager().updateColumns(tn);
        setNewTableInSchema(tn);
        setNewTablesInSchema(tableSet);
        updateConstraints(tn, emptySet);
        updateConstraints(tableSet, constraintNameSet);
        database.schemaManager.recompileDependentObjects(tableSet);
        database.schemaManager.recompileDependentObjects(tn);
        tn.compile(session, null);

        table = tn;
    }

    void registerConstraintNames(HsqlArrayList<Constraint> constraints) {

        for (int i = 0; i < constraints.size(); i++) {
            Constraint c = constraints.get(i);

            switch (c.getConstraintType()) {
                case SchemaObject.ConstraintTypes.PRIMARY_KEY :
                case SchemaObject.ConstraintTypes.UNIQUE :
                case SchemaObject.ConstraintTypes.CHECK :
                    database.schemaManager.addSchemaObject(c);
            }
        }
    }

    void dropConstraint(String name, boolean cascade) {

        Constraint constraint = table.getConstraint(name);

        if (constraint == null) {
            throw Error.error(ErrorCode.X_42501, name);
        }

        switch (constraint.getConstraintType()) {

            case SchemaObject.ConstraintTypes.MAIN :
                throw Error.error(ErrorCode.X_28502);

            case SchemaObject.ConstraintTypes.PRIMARY_KEY :
            case SchemaObject.ConstraintTypes.UNIQUE : {
                checkModifyTable(false);

                OrderedHashSet<Constraint> dependentConstraints =
                    table.getDependentConstraints(
                        constraint);

                // throw if unique constraint is referenced by foreign key
                if (!cascade && !dependentConstraints.isEmpty()) {
                    Constraint c              = dependentConstraints.get(0);
                    HsqlName   constraintName = c.getName();

                    if (c.getConstraintType()
                            == SchemaObject.ConstraintTypes.MAIN) {
                        constraintName = c.getRefName();
                    }

                    throw Error.error(
                        ErrorCode.X_42533,
                        constraintName.getSchemaQualifiedStatementName());
                }

                OrderedHashSet<Table>    tableSet = new OrderedHashSet<>();
                OrderedHashSet<HsqlName> constraintNameSet =
                    new OrderedHashSet<>();
                OrderedHashSet<HsqlName> indexNameSet = new OrderedHashSet<>();

                for (int i = 0; i < dependentConstraints.size(); i++) {
                    Constraint c = dependentConstraints.get(i);
                    Table      t = c.getMain();

                    if (t != table) {
                        tableSet.add(t);
                    }

                    t = c.getRef();

                    if (t != table) {
                        tableSet.add(t);
                    }

                    constraintNameSet.add(c.getMainName());
                    constraintNameSet.add(c.getRefName());
                    indexNameSet.add(c.getRefIndex().getName());
                }

                constraintNameSet.add(constraint.getName());

                if (constraint.getConstraintType()
                        == SchemaObject.ConstraintTypes.UNIQUE) {
                    indexNameSet.add(constraint.getMainIndex().getName());
                }

                Table tn = table.moveDefinition(
                    session,
                    table.tableType,
                    ColumnSchema.emptyArray,
                    null,
                    null,
                    new int[0],
                    0,
                    constraintNameSet,
                    indexNameSet);

                // the query of a view may need the constraint
                moveDataWithDependents(tn, new int[]{}, 0);

                tableSet = dropConstraintsAndIndexes(
                    tableSet,
                    constraintNameSet,
                    indexNameSet);

                if (constraint.getConstraintType()
                        == SchemaObject.ConstraintTypes.PRIMARY_KEY) {
                    int[] cols = constraint.getMainColumns();

                    for (int i = 0; i < cols.length; i++) {

                        // todo - check if table arrays reflect the not-null correctly
                        tn.getColumn(cols[i]).setPrimaryKey(false);
                        tn.setColumnTypeVars(cols[i]);
                    }
                }

                //
                database.schemaManager.removeSchemaObjects(constraintNameSet);
                setNewTableInSchema(tn);
                setNewTablesInSchema(tableSet);
                updateConstraints(tn, emptySet);
                updateConstraints(tableSet, constraintNameSet);
                database.schemaManager.recompileDependentObjects(tableSet);
                database.schemaManager.recompileDependentObjects(tn);

                table = tn;

                // handle cascadingConstraints and cascadingTables
                break;
            }

            case SchemaObject.ConstraintTypes.FOREIGN_KEY : {
                checkModifyTable(false);

                OrderedHashSet<HsqlName> constraints = new OrderedHashSet<>();
                Table                    mainTable   = constraint.getMain();
                HsqlName                 mainName    = constraint.getMainName();

                constraints.add(mainName);
                constraints.add(constraint.getRefName());

                OrderedHashSet<HsqlName> indexes = new OrderedHashSet<>();

                indexes.add(constraint.getRefIndex().getName());

                Table tn = table.moveDefinition(
                    session,
                    table.tableType,
                    ColumnSchema.emptyArray,
                    null,
                    null,
                    new int[0],
                    0,
                    constraints,
                    indexes);

                moveData(table, tn, new int[]{}, 0);

                //
                database.schemaManager.removeSchemaObject(constraint.getName());
                setNewTableInSchema(tn);

                // if constraint references same table, nothing changes
                mainTable.removeConstraint(mainName.name);
                updateConstraints(tn, emptySet);
                database.schemaManager.recompileDependentObjects(table);

                table = tn;
                break;
            }

            case SchemaObject.ConstraintTypes.CHECK :
                if (constraint.isNotNull()) {
                    int          colIndex = constraint.notNullColumnIndex;
                    ColumnSchema column   = table.getColumn(colIndex);

                    // a column can have more than one of them
                    if (countNotNullConstraints(colIndex) == 1) {
                        checkColumnNullable(column, colIndex);
                    }
                }

                database.schemaManager.removeSchemaObject(constraint.getName());
                break;
        }
    }

    /**
     * Allows changing the type only.
     *
     * @param oldCol Column
     * @param newCol Column
     */
    void retypeColumn(ColumnSchema oldCol, ColumnSchema newCol) {

        Type oldType = oldCol.getDataType();
        Type newType = newCol.getDataType();

        if (oldType.equals(newType)
                && oldCol.getIdentitySequence()
                   == newCol.getIdentitySequence()) {
            return;
        }

        if (oldCol.isGenerated() || oldCol.isSystemPeriod()) {
            throw Error.error(ErrorCode.X_42517);
        }

        checkModifyTable(true);

        if (!table.isEmpty(session) && oldType.typeCode != newType.typeCode) {
            boolean allowed = newCol.getDataType()
                                    .canConvertFrom(oldCol.getDataType());

            switch (oldType.typeCode) {
                case Types.OTHER :
                case Types.JAVA_OBJECT :
                    allowed = false;
                    break;
            }

            if (!allowed) {
                throw Error.error(ErrorCode.X_42561);
            }
        }

        int colIndex = table.getColumnIndex(oldCol.getName().name);

        // 0 if only metadata change is required ; 1 only range check is required ; -1 data conversion is required
        int     checkData = newType.canMoveFrom(oldType);
        boolean isChecked = checkData == Type.ReType.check;

        if (newCol.isIdentity()
                && table.hasIdentityColumn()
                && table.identityColumn != colIndex) {
            throw Error.error(ErrorCode.X_42525);
        }

        if (newCol.isIdentity() && !oldCol.isIdentity()) {
            checkSetActions(colIndex);
        }

        if (checkData == Type.ReType.keep) {
            if (newCol.isIdentity()) {
                if (!(oldCol.isIdentity()
                        || !oldCol.isNullable()
                        || oldCol.isPrimaryKey())) {
                    checkData = Type.ReType.check;
                }
            }

            if (newType.isDomainType()
                    && newType.userTypeModifier.getConstraints().length > 0) {
                checkData = Type.ReType.check;
            }
        }

        if (checkData == Type.ReType.check) {
            checkData = checkConvertColDataType(oldCol, newCol)
                        ? Type.ReType.keep
                        : Type.ReType.change;
        }

        if (checkData == Type.ReType.keep) {

            // size of some types may be increased
            // default expressions can change
            // identity can be added or removed
            ColumnSchema savedCol  = oldCol.duplicate();
            int[]        generated = table.getGeneratedColumns(colIndex);
            boolean      done      = false;

            try {
                setColumnType(oldCol, newCol, colIndex, generated);

                if (!oldType.equals(newType)
                        && isGeneratedChanged(generated)) {
                    retypeColumn(oldCol.duplicate(), colIndex, generated);
                }

                done = true;
            } finally {
                if (!done) {
                    setColumnType(oldCol, savedCol, colIndex, generated);
                }
            }

            return;
        }

        database.schemaManager.checkColumnIsReferenced(
            table.getName(),
            table.getColumn(colIndex).getName());
        table.checkColumnInCheckConstraint(colIndex);
        table.checkColumnInFKConstraint(colIndex);

        // values converted to LOBs are checked when they are moved: each
        // conversion creates a new LOB, and the replay can't create any
        if (!isChecked
                && !newCol.getDataType().isLobType()
                && !(session.isProcessingLog()
                     && session.sessionData.loggedRows != null)) {
            checkConvertColDataType(oldCol, newCol);
        }

        retypeColumn(newCol, colIndex, table.getGeneratedColumns(colIndex));
    }

    /**
     * Returns true if the values of generated columns are different after the
     * type of a column that they use is changed, although its own values are
     * the same. The result of a division depends on the type, for example.
     */
    private boolean isGeneratedChanged(int[] columns) {

        if (columns.length == 0) {
            return false;
        }

        if (session.isProcessingLog()) {
            if (session.sessionData.loggedRows != null) {
                return true;
            }

            // when they were different, all the rows were logged
            for (int i = 0; i < columns.length; i++) {
                if (!table.getColumn(columns[i])
                          .getGeneratingExpression()
                          .isReproducible()) {
                    return false;
                }
            }
        }

        for (int i = 0; i < columns.length; i++) {

            // other sessions have their own rows, and each LOB is different
            if (table.isTemp
                    || table.getColumnTypes()[columns[i]].isLobType()) {
                return true;
            }
        }

        RowIterator it        = table.rowIterator(session);
        Object[]    oldValues = new Object[columns.length];
        Object[]    newValues = new Object[columns.length];

        while (it.next()) {
            Object[] data = it.getCurrent();

            for (int i = 0; i < columns.length; i++) {
                oldValues[i] = data[columns[i]];
                newValues[i] = table.getColumnDefaultOrGeneratedValue(
                    session,
                    table.getColumn(columns[i]),
                    data);
            }

            // the values can be arrays
            if (!Arrays.deepEquals(oldValues, newValues)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Checks that all values can be converted to the new type. Returns true if
     * no value is changed, for example without the spaces at the end.
     *
     * @param oldCol Column
     * @param newCol Column
     */
    boolean checkConvertColDataType(ColumnSchema oldCol, ColumnSchema newCol) {

        boolean     isSame   = true;
        int         colIndex = table.getColumnIndex(oldCol.getName().name);
        Type        oldType  = oldCol.getDataType();
        Type        newType  = newCol.getDataType();
        RowIterator it       = table.rowIterator(session);

        while (it.next()) {
            Row    row = it.getCurrentRow();
            Object o   = row.getField(colIndex);

            if (!newCol.isNullable() && o == null) {
                throw Error.error(ErrorCode.X_23502);
            }

            Object value = newType.convertToType(session, o, oldType);

            isSame &= value == o || (value != null && value.equals(o));

            if (newType.isDomainType()) {
                Constraint[] checks = newType.userTypeModifier.getConstraints();

                for (int i = 0; i < checks.length; i++) {
                    checks[i].checkCheckConstraint(
                        session,
                        table,
                        oldCol,
                        value);
                    checkAddDomainConstraint(newType, checks[i]);
                }
            }
        }

        return isSame;
    }

    /**
     *
     * @param domain domain
     * @param check  added constraint
     */
    void checkAddDomainConstraint(Type domain, Constraint check) {

        Type[]      dataTypes = table.getColumnTypes();
        RowIterator it        = table.rowIterator(session);

        while (it.next()) {
            Row row = it.getCurrentRow();

            for (int i = 0; i < table.getColumnCount(); i++) {
                if (dataTypes[i] == domain) {
                    ColumnSchema column = table.getColumn(i);

                    check.checkCheckConstraint(
                        session,
                        table,
                        column,
                        row.getField(i));
                }
            }
        }
    }

    /**
     * Changes the definition of a column when the values stay the same.
     */
    private void setColumnType(
            ColumnSchema column,
            ColumnSchema newCol,
            int colIndex,
            int[] generated) {

        column.setType(newCol);
        column.setDefaultExpression(newCol.getDefaultExpression());
        column.setIdentity(newCol.getIdentitySequence());
        table.setColumnTypeVars(colIndex);
        table.resetDefaultFlags();

        // the expressions, the views and the routines have the old size
        table.recompileGeneratedColumns(session, generated);
        table.recompileCheckConstraints(session, colIndex);
        database.schemaManager.recompileDependentObjects(table);
    }

    /**
     *
     * @param column Column
     * @param colIndex int
     * @param generated columns that are computed from the column
     */
    private void retypeColumn(
            ColumnSchema column,
            int colIndex,
            int[] generated) {

        // after the column, as the values are computed from the converted ones
        int[] columns = new int[generated.length + 1];

        columns[0] = colIndex;

        for (int i = 0; i < generated.length; i++) {
            table.checkColumnInFKConstraint(generated[i]);

            columns[i + 1] = generated[i];
        }

        Table tn = table.moveDefinition(
            session,
            table.tableType,
            new ColumnSchema[]{ column },
            null,
            null,
            new int[]{ colIndex },
            0,
            emptySet,
            emptySet);

        checkTriggers(tn);
        moveDataWithDependents(tn, columns, 0);
        setNewTableInSchema(tn);
        updateConstraints(tn, emptySet);
        database.schemaManager.recompileDependentObjects(table);

        table = tn;
    }

    /**
     * performs the work for changing the nullability of a column
     *
     * @param column Column
     * @param nullable boolean
     */
    /**
     * Compiles the objects that depend on the table with the nullable column.
     * The query of a view may need a unique constraint without null values.
     */
    private void checkColumnNullable(ColumnSchema column, int colIndex) {

        boolean done = false;

        column.setNullable(true);
        table.setColumnTypeVars(colIndex);

        try {
            database.schemaManager.recompileDependentObjects(table);

            done = true;
        } finally {
            if (!done) {
                column.setNullable(false);
                table.setColumnTypeVars(colIndex);
                database.schemaManager.recompileDependentObjects(table);
            }
        }
    }

    /**
     * Changes the type, the sequence, the default and the nullability of a
     * column. When a change is refused, nothing is changed.
     */
    void modifyColumn(
            ColumnSchema column,
            ColumnSchema newCol,
            boolean isNewDefault,
            Boolean nullable) {

        int colIndex = table.getColumnIndex(column.getName().name);

        if (isNewDefault) {
            if (column.isGenerated()
                    || column.isSystemPeriod()
                    || newCol.isIdentity()) {
                throw Error.error(ErrorCode.X_42517);
            }
        }

        HsqlArrayList<Constraint> constraints = new HsqlArrayList<>();
        byte                      oldValue    = column.nullability;

        if (nullable != null) {
            if (nullable.booleanValue()) {
                for (int i = 0; i < table.constraintList.length; i++) {
                    Constraint c = table.constraintList[i];

                    if (c.isNotNull() && c.notNullColumnIndex == colIndex) {
                        constraints.add(c);
                    }
                }
            }

            setColNullability(column, nullable.booleanValue());
        }

        newCol.nullability = column.nullability;

        boolean done = false;

        try {
            if (isNewDefault
                    && column.getDataType().equals(newCol.getDataType())) {
                setColDefaultExpression(
                    colIndex,
                    newCol.getDefaultExpression());
            } else {
                retypeColumn(column, newCol);
            }

            done = true;
        } finally {
            if (!done && column.nullability != oldValue) {
                restoreNullability(colIndex, constraints);
            }
        }
    }

    /**
     * Sets back the nullability after the rest of a change was refused.
     */
    private void restoreNullability(
            int colIndex,
            HsqlArrayList<Constraint> constraints) {

        if (constraints.size() > 0) {
            for (int i = 0; i < constraints.size(); i++) {
                Constraint c = constraints.get(i);

                table.addConstraint(c);
                database.schemaManager.addSchemaObject(c);
            }

            table.getColumn(colIndex).setNullable(false);
            table.setColumnTypeVars(colIndex);
        } else {
            removeColumnNotNullConstraints(colIndex);
        }
    }

    void setColNullability(ColumnSchema column, boolean nullable) {

        Constraint c        = null;
        int        colIndex = table.getColumnIndex(column.getName().name);

        if (column.isGenerated() || column.isSystemPeriod()) {
            throw Error.error(ErrorCode.X_42517);
        }

        // an identity column can have the constraint too
        boolean isNullable = column.isIdentity()
                             ? column.nullability
                               == SchemaObject.Nullability.NULLABLE
                             : column.isNullable();

        if (isNullable == nullable) {
            return;
        }

        if (nullable) {
            if (column.isPrimaryKey()) {
                throw Error.error(ErrorCode.X_42526);
            }

            checkColumnNullable(column, colIndex);
            removeColumnNotNullConstraints(colIndex);
        } else {

            // earlier versions allowed this, the log may contain it
            if (!session.isProcessingLog()) {
                table.checkColumnInFKConstraint(
                    colIndex,
                    SchemaObject.ReferentialAction.SET_NULL);
            }

            HsqlName constName = database.nameManager.newAutoName(
                "CT",
                table.getSchemaName(),
                table.getName(),
                SchemaObject.CONSTRAINT);

            c = new Constraint(
                constName,
                null,
                SchemaObject.ConstraintTypes.CHECK);
            c.check = new ExpressionLogical(column);

            c.prepareCheckConstraint(session, table);
            c.checkCheckConstraint(session, table);
            column.setNullable(false);
            table.addConstraint(c);
            table.setColumnTypeVars(colIndex);
            database.schemaManager.addSchemaObject(c);
        }
    }

    /**
     * performs the work for changing the default value of a column
     *
     * @param colIndex int
     * @param def Expression
     */
    void setColDefaultExpression(int colIndex, Expression def) {

        if (def == null) {
            table.checkColumnInFKConstraint(
                colIndex,
                SchemaObject.ReferentialAction.SET_DEFAULT);
        }

        ColumnSchema column = table.getColumn(colIndex);

        if (column.isGenerated() || column.isSystemPeriod()) {
            throw Error.error(ErrorCode.X_42517);
        }

        if (isDefaultSequence(column)) {
            column.setIdentity(null);
        } else if (column.isIdentity() && def != null) {
            throw Error.error(ErrorCode.X_42517);
        }

        column.setDefaultExpression(def);
        table.setColumnTypeVars(colIndex);
    }

    /**
     * DEFAULT nextval('name') of PostgreSQL is stored as an identity column
     * with a named sequence.
     */
    private boolean isDefaultSequence(ColumnSchema column) {
        return database.sqlSyntaxPgs
               && column.isIdentity()
               && column.getIdentitySequence().getName() != null;
    }

    /**
     * Makes an identity column from a column. The sequence is used instead of
     * the DEFAULT clause.
     */
    void setColIdentity(int colIndex, NumberSequence sequence) {

        ColumnSchema column = table.getColumn(colIndex);

        if (column.isGenerated() || column.isSystemPeriod()) {
            throw Error.error(ErrorCode.X_42517);
        }

        if (table.hasIdentityColumn() && !isDefaultSequence(column)) {
            throw Error.error(ErrorCode.X_42525);
        }

        checkSetActions(colIndex);

        if (column.isNullable()) {
            RowIterator it = table.rowIterator(session);

            while (it.next()) {
                if (it.getCurrentRow().getField(colIndex) == null) {
                    throw Error.error(ErrorCode.X_23502);
                }
            }
        }

        column.setDefaultExpression(null);
        column.setIdentity(sequence);
        table.setColumnTypeVars(colIndex);
    }

    /**
     * An identity column cannot be null and has no DEFAULT clause.
     */
    private void checkSetActions(int colIndex) {

        table.checkColumnInFKConstraint(
            colIndex,
            SchemaObject.ReferentialAction.SET_DEFAULT);
        table.checkColumnInFKConstraint(
            colIndex,
            SchemaObject.ReferentialAction.SET_NULL);
    }

    /**
     * Changes the type of the table
     *
     * @param newType int
     * @return boolean
     */
    public boolean setTableType(int newType) {

        int currentType = table.getTableType();

        if (currentType == newType) {
            return false;
        }

        switch (newType) {

            case TableBase.CACHED_TABLE :
            case TableBase.MEMORY_TABLE :
                break;

            default :
                return false;
        }

        Table tn;

        try {
            tn = table.moveDefinition(
                session,
                newType,
                ColumnSchema.emptyArray,
                null,
                null,
                new int[0],
                0,
                emptySet,
                emptySet);

            moveData(table, tn, new int[]{}, 0);
        } catch (HsqlException e) {
            return false;
        }

        setNewTableInSchema(tn);
        updateConstraints(tn, emptySet);

        table = tn;

        database.schemaManager.recompileDependentObjects(table);

        return true;
    }

    void addSystemPeriod(PeriodDefinition period) {

        if (table.systemPeriod != null) {
            throw Error.error(ErrorCode.X_0A501);
        }

        int   columnCount = table.getColumnCount();
        int[] colIndex    = new int[]{ columnCount, columnCount + 1 };
        ColumnSchema[] columns = new ColumnSchema[]{ period.startColumn,
                period.endColumn };

        checkAddColumn(period.startColumn);
        checkAddColumn(period.endColumn);

        Table tn = table.moveDefinition(
            session,
            table.tableType,
            columns,
            null,
            null,
            colIndex,
            2,
            emptySet,
            emptySet);

        tn.systemPeriod = period;

        checkTriggers(tn);

        // move data
        moveDataWithDependents(tn, colIndex, 2);
        replaceTable(tn);
    }

    void dropSystemPeriod(boolean cascade) {

        if (table.systemPeriod == null) {
            throw Error.error(ErrorCode.X_0A501);
        }

        // references in conditions and to the columns
        OrderedHashSet<HsqlName> referencingObjects =
            database.schemaManager.getReferencesTo(
                table.getName(),
                table.systemPeriod.startColumn.getName());
        OrderedHashSet<HsqlName> endReferences =
            database.schemaManager.getReferencesTo(
                table.getName(),
                table.systemPeriod.endColumn.getName());

        referencingObjects.addAll(endReferences);

        if (cascade) {
            if (!referencingObjects.isEmpty()) {
                HsqlName objectName = referencingObjects.get(0);

                throw Error.error(
                    ErrorCode.X_42502,
                    objectName.getSchemaQualifiedStatementName());
            }
        } else {
            if (!referencingObjects.isEmpty()) {
                HsqlName objectName = referencingObjects.get(0);

                throw Error.error(
                    ErrorCode.X_42502,
                    objectName.getSchemaQualifiedStatementName());
            }
        }

        int[] colIndex = new int[]{ table.systemPeriodStartColumn,
                                    table.systemPeriodEndColumn };
        Table tn = table.moveDefinition(
            session,
            table.tableType,
            ColumnSchema.emptyArray,
            null,
            null,
            colIndex,
            -2,
            emptySet,
            emptySet);

        tn.systemPeriod = null;

        checkTriggers(tn);
        moveData(table, tn, colIndex, -2);
        replaceTable(tn);
    }

    private void replaceTable(Table tn) {

        setNewTableInSchema(tn);
        updateConstraints(tn, emptySet);
        database.schemaManager.recompileDependentObjects(tn);
        tn.compile(session, null);

        table = tn;
    }

    void dropSystemVersioning(boolean cascade) {

        // references in range variable conditions
        OrderedHashSet<HsqlName> referencingObjects =
            database.schemaManager.getReferencesTo(
                table.getName(),
                table.systemPeriod.getName());

        if (cascade) {
            if (!referencingObjects.isEmpty()) {
                HsqlName objectName = referencingObjects.get(0);

                throw Error.error(
                    ErrorCode.X_42502,
                    objectName.getSchemaQualifiedStatementName());
            }
        } else {
            if (!referencingObjects.isEmpty()) {
                HsqlName objectName = referencingObjects.get(0);

                throw Error.error(
                    ErrorCode.X_42502,
                    objectName.getSchemaQualifiedStatementName());
            }
        }
    }

    void setNewTablesInSchema(OrderedHashSet<Table> tableSet) {

        for (int i = 0; i < tableSet.size(); i++) {
            Table t = tableSet.get(i);

            setNewTableInSchema(t);
        }
    }

    void setNewTableInSchema(Table newTable) {

        int i = database.schemaManager.getTableIndex(newTable);

        if (i != -1) {
            database.schemaManager.setTable(i, newTable);
        }
    }

    private int countNotNullConstraints(int colIndex) {

        int count = 0;

        for (int i = 0; i < table.constraintList.length; i++) {
            Constraint c = table.constraintList[i];

            if (c.isNotNull() && c.notNullColumnIndex == colIndex) {
                count++;
            }
        }

        return count;
    }

    void removeColumnNotNullConstraints(int colIndex) {

        for (int i = table.constraintList.length - 1; i >= 0; i--) {
            Constraint c = table.constraintList[i];

            if (c.isNotNull()) {
                if (c.notNullColumnIndex == colIndex) {
                    database.schemaManager.removeSchemaObject(c.getName());
                }
            }
        }

        ColumnSchema column = table.getColumn(colIndex);

        column.setNullable(true);
        table.setColumnTypeVars(colIndex);
    }

    private void checkModifyTable(boolean withContents) {

        if (session.getUser().isSystem()) {
            return;
        }

        if (session.isProcessingScript()) {
            return;
        }

        if (database.isFilesReadOnly() || table.isReadOnly()) {
            throw Error.error(ErrorCode.DATA_IS_READONLY);
        }

        if (table.isText() && table.isConnected()) {
            throw Error.error(ErrorCode.X_S0521);
        }
    }

    /**
     * The new table has the space of the old one until this method is called.
     */
    private void setNewTableSpace(Table oldTable, Table newTable) {

        if (newTable.isCached()
                && oldTable.getSpaceID() != DataSpaceManager.tableIdDefault
                && oldTable.getSpaceID() == newTable.getSpaceID()) {
            int tableSpaceID = database.logger.getCache().spaceManager
                                              .getNewTableSpaceID();

            newTable.setSpaceID(tableSpaceID);
        }
    }

    void moveData(Table oldTable, Table newTable, int[] colIndex, int adjust) {

        if (oldTable.isTemp) {
            Session[] sessions = database.sessionManager.getAllSessions();

            for (int i = 0; i < sessions.length; i++) {
                sessions[i].sessionData.persistentStoreCollection.moveData(
                    oldTable,
                    newTable,
                    colIndex,
                    adjust);
            }
        } else {
            PersistentStore oldStore =
                database.persistentStoreCollection.getStore(
                    oldTable);

            setNewTableSpace(oldTable, newTable);

            PersistentStore newStore =
                database.persistentStoreCollection.getStore(
                    newTable);

            try {
                newStore.moveData(session, oldStore, colIndex, adjust);
            } catch (HsqlException e) {
                database.persistentStoreCollection.removeStore(newTable);

                throw e;
            }

            database.persistentStoreCollection.removeStore(oldTable);
        }
    }
}
