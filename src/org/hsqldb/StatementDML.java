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
import java.util.Locale;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.ParserDQL.CompileContext;
import org.hsqldb.RangeGroup.RangeGroupSimple;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;
import org.hsqldb.index.Index;
import org.hsqldb.lib.ArrayUtil;
import org.hsqldb.lib.HsqlDeque;
import org.hsqldb.lib.LongKeyHashMap;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.navigator.RangeIterator;
import org.hsqldb.navigator.RowIterator;
import org.hsqldb.navigator.RowSetNavigator;
import org.hsqldb.navigator.RowSetNavigatorClient;
import org.hsqldb.navigator.RowSetNavigatorDataChange;
import org.hsqldb.persist.PersistentStore;
import org.hsqldb.result.Result;
import org.hsqldb.result.ResultConstants;
import org.hsqldb.result.ResultMetaData;
import org.hsqldb.rights.GrantConstants;
import org.hsqldb.rights.Grantee;
import org.hsqldb.rights.Right;
import org.hsqldb.trigger.Trigger;
import org.hsqldb.types.Type;
import org.hsqldb.types.Types;

/**
 * Implementation of Statement for DML statements.<p>
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.5
 * @since 1.9.0
 */

// support for MERGE statement originally contributed by Justin Spadea (jzs9783@users dot sourceforge.net)
public class StatementDML extends StatementDMQL {

    boolean isTruncate;
    boolean isMergeDeleteFirst;

    //
    Expression mergeInsertCondition;
    Expression mergeUpdateCondition;
    Expression mergeDeleteCondition;

    // the FILTER of the rights to insert and update with MERGE
    private Expression insertFilter;
    private Expression updateFilter;

    // the columns that need the right to SELECT, and the conditions of MERGE
    // without the FILTER of the rights
    private boolean[]  selectColumns;
    private Expression updateCondition;
    private Expression deleteCondition;

    //
    boolean        isSimpleInsert;
    int            generatedType;
    ResultMetaData generatedInputMetaData;

    //
    SortAndSlice sortAndSlice;

    /** column indexes for generated values */
    int[] generatedIndexes;

    /** ResultMetaData for generated values */
    ResultMetaData generatedResultMetaData;

    public StatementDML(int type, HsqlName schemaName) {
        super(type, StatementTypes.X_SQL_DATA_CHANGE, schemaName);
    }

    /**
     * Instantiate this as a DELETE statement
     */
    StatementDML(
            Session session,
            Table targetTable,
            RangeVariable targetRange,
            RangeVariable[] rangeVars,
            CompileContext compileContext,
            boolean restartIdentity,
            int type,
            SortAndSlice sortAndSlice) {

        super(
            StatementTypes.DELETE_WHERE,
            StatementTypes.X_SQL_DATA_CHANGE,
            session.getCurrentSchemaHsqlName());

        this.targetTable          = targetTable;
        this.baseTable            = targetTable.isTriggerDeletable()
                                    ? targetTable
                                    : targetTable.getBaseTable();
        this.targetRange          = targetRange;
        this.targetRangeVariables = rangeVars;
        this.restartIdentity      = restartIdentity;
        this.sortAndSlice         = sortAndSlice;

        setDatabaseObjects(session, compileContext);
        checkAccessRights(session);

        if (type == StatementTypes.TRUNCATE) {
            isTruncate = true;

            session.getGrantee().checkDeleteAll(targetTable);
        }

        targetRange.addAllColumns();
    }

    /**
     * Instantiate this as an UPDATE statement.
     */
    StatementDML(
            Session session,
            Expression[] targets,
            Table targetTable,
            RangeVariable targetRange,
            RangeVariable[] rangeVars,
            int[] updateColumnMap,
            Expression[] colExpressions,
            boolean[] checkColumns,
            CompileContext compileContext,
            SortAndSlice sortAndSlice) {

        super(
            StatementTypes.UPDATE_WHERE,
            StatementTypes.X_SQL_DATA_CHANGE,
            session.getCurrentSchemaHsqlName());

        this.targets              = targets;
        this.targetTable          = targetTable;
        this.baseTable            = targetTable.isTriggerUpdatable()
                                    ? targetTable
                                    : targetTable.getBaseTable();
        this.updateColumnMap      = updateColumnMap;
        this.updateExpressions    = colExpressions;
        this.updateCheckColumns   = checkColumns;
        this.targetRange          = targetRange;
        this.targetRangeVariables = rangeVars;
        this.sortAndSlice         = sortAndSlice;

        setupChecks();
        setDatabaseObjects(session, compileContext);
        checkAccessRights(session);
        targetRange.addAllColumns();
    }

    /**
     * Instantiate this as a MERGE statement.
     */
    StatementDML(
            Session session,
            Expression[] targets,
            RangeVariable sourceRange,
            RangeVariable targetRange,
            RangeVariable[] rangeVars,
            int[] insertColMap,
            int[] updateColMap,
            boolean[] checkColumns,
            boolean[] updateCheckColumns,
            Expression mergeCondition,
            Expression insertExpr,
            Expression[] updateExpr,
            boolean deleteFirst,
            Expression insertCondition,
            Expression updateCondition,
            Expression deleteCondition,
            CompileContext compileContext) {

        super(
            StatementTypes.MERGE,
            StatementTypes.X_SQL_DATA_CHANGE,
            session.getCurrentSchemaHsqlName());

        this.targets              = targets;
        this.sourceTable          = sourceRange.rangeTable;
        this.targetTable          = targetRange.rangeTable;
        this.baseTable            = targetTable.isTriggerUpdatable()
                                    ? targetTable
                                    : targetTable.getBaseTable();
        this.insertCheckColumns   = checkColumns;
        this.insertColumnMap      = insertColMap;
        this.updateColumnMap      = updateColMap;
        this.updateCheckColumns   = updateCheckColumns;
        this.insertExpression     = insertExpr;
        this.updateExpressions    = updateExpr;
        this.targetRange          = targetRange;
        this.targetRangeVariables = rangeVars;
        this.condition            = mergeCondition;
        this.mergeInsertCondition = insertCondition;
        this.mergeUpdateCondition = updateCondition;
        this.mergeDeleteCondition = deleteCondition;
        this.isMergeDeleteFirst   = deleteFirst;

        setupChecks();
        setDatabaseObjects(session, compileContext);
        checkAccessRights(session);
    }

    /**
     * Instantiate this as a CURSOR operation statement.
     */
    StatementDML() {

        super(
            StatementTypes.UPDATE_CURSOR,
            StatementTypes.X_SQL_DATA_CHANGE,
            null);
    }

    Expression[] getConditions() {
        return new Expression[]{ condition, mergeInsertCondition,
                                 mergeUpdateCondition, mergeDeleteCondition };
    }

    void setupChecks() {

        if (targetTable != baseTable) {
            QuerySpecification select = targetTable.getQueryExpression()
                    .getMainSelect();

            this.updatableTableCheck = select.checkQueryCondition;
            this.checkRangeVariable =
                select.rangeVariables[select.rangeVariables.length - 1];
        }
    }

    /**
     * Each part of a MERGE needs the right of the statement that does the same.
     */
    void checkAccessRights(Session session) {

        if (selectColumns == null) {
            selectColumns   = targetRange.usedColumns.clone();
            updateCondition = mergeUpdateCondition;
            deleteCondition = mergeDeleteCondition;
        }

        insertFilter = null;
        updateFilter = null;

        super.checkAccessRights(session);

        if (session.isAdmin()) {
            return;
        }

        RangeVariable range        = getChangedRange();
        Expression    selectFilter = range.filterCondition;

        // the rows that are changed must be accessible with both rights
        switch (type) {

            case StatementTypes.INSERT :
                insertFilter = getInsertFilter(session);

                if (hasUpdate()) {
                    updateFilter = getUpdateFilter(session);
                    range.filterCondition = ExpressionLogical.andExpressions(
                        selectFilter,
                        updateFilter);
                }

                break;

            case StatementTypes.UPDATE_WHERE :
                updateFilter = getUpdateFilter(session);
                range.filterCondition = ExpressionLogical.andExpressions(
                    selectFilter,
                    updateFilter);
                break;

            case StatementTypes.DELETE_WHERE :
                range.filterCondition = ExpressionLogical.andExpressions(
                    selectFilter,
                    getDeleteFilter(session));
                break;

            case StatementTypes.MERGE :
                if (insertExpression != null) {
                    insertFilter = getInsertFilter(session);
                }

                if (updateExpressions.length != 0) {
                    updateFilter = getUpdateFilter(session);
                    mergeUpdateCondition = ExpressionLogical.andExpressions(
                        updateCondition,
                        updateFilter);
                }

                if (mergeDeleteCondition != null) {
                    mergeDeleteCondition = ExpressionLogical.andExpressions(
                        deleteCondition,
                        getDeleteFilter(session));
                }

                break;

            default :
        }

        if (insertFilter == null) {
            insertFilter = selectFilter;
        }

        if (updateFilter == null) {
            updateFilter = selectFilter;
        }
    }

    /**
     * Returns the range of the rows that are changed. The ranges for the
     * values of IN conditions are before it.
     */
    private RangeVariable getChangedRange() {
        return targetRangeVariables[targetRangeVariables.length - 1]
            .getRowRange();
    }

    /**
     * Returns the range of the table or view of the statement, for the names in
     * a FILTER.
     */
    private RangeVariable getFilterRange() {
        return targetRange.mergedRange == null
               ? getChangedRange()
               : targetRange;
    }

    private Expression getInsertFilter(Session session) {
        return getFilter(
            session,
            session.getGrantee().checkInsert(targetTable, insertCheckColumns),
            GrantConstants.INSERT,
            insertCheckColumns,
            getFilterRange());
    }

    private Expression getUpdateFilter(Session session) {
        return getFilter(
            session,
            session.getGrantee().checkUpdate(targetTable, updateCheckColumns),
            GrantConstants.UPDATE,
            updateCheckColumns,
            getFilterRange());
    }

    private Expression getDeleteFilter(Session session) {
        return getFilter(
            session,
            session.getGrantee().checkDelete(targetTable),
            GrantConstants.DELETE,
            null,
            getFilterRange());
    }

    Result getResult(Session session) {

        Result result = null;
        int    limit  = Integer.MAX_VALUE;

        checkTableReadOnly();
        session.getTransactionUTC();

        if (sortAndSlice != null) {
            int[] limits = sortAndSlice.getLimits(
                session,
                null,
                Integer.MAX_VALUE);

            limit = limits[1];
        }

        switch (type) {

            case StatementTypes.UPDATE_WHERE :
                result = executeUpdateStatement(session, limit);
                break;

            case StatementTypes.MERGE :
                result = executeMergeStatement(session);
                break;

            case StatementTypes.DELETE_WHERE :
                if (isTruncate) {
                    result = executeDeleteTruncateStatement(session);
                } else {
                    result = executeDeleteStatement(session, limit);
                }

                break;

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "StatementDML");
        }

        session.sessionContext.diagnosticsVariables[ExpressionColumn.idx_row_count] =
            Integer.valueOf(
                result.getUpdateCount());

        return result;
    }

    // this fk references -> other  :  other read lock
    /**
     * The type of the change for the locks. A change of a ResultSet row has its
     * own statement type.
     */
    int getChangeType() {
        return type;
    }

    /**
     * Returns true if rows are updated by this statement or by a part of it.
     */
    boolean hasUpdate() {
        return getChangeType() == StatementTypes.UPDATE_WHERE
               || updateExpressions.length != 0;
    }

    /**
     * The table may have been set read only after the statement of a trigger
     * was compiled.
     */
    void checkTableReadOnly() {
        if (!baseTable.isTemp()) {
            baseTable.checkDataReadOnly();
        }
    }

    void collectTableNamesForRead(TableNameSet set) {

        int type = getChangeType();

        if (baseTable.isView()) {
            getTriggerTableNames(set, false);
        } else if (!baseTable.isTemp()) {
            int[] changeColumns = updateColumnMap == null
                                  ? null
                                  : baseTable.getChangeableColumns(
                                      updateColumnMap);

            for (int i = 0; i < baseTable.fkConstraints.length; i++) {
                Constraint constraint = baseTable.fkConstraints[i];

                switch (type) {

                    case StatementTypes.UPDATE_WHERE : {
                        if (ArrayUtil.haveCommonElement(
                                constraint.getRefColumns(),
                                changeColumns)) {
                            set.add(
                                baseTable.fkConstraints[i].getMain().getName());
                        }

                        break;
                    }

                    case StatementTypes.INSERT : {
                        set.add(baseTable.fkConstraints[i].getMain().getName());
                        break;
                    }

                    case StatementTypes.MERGE : {
                        if (updateColumnMap != null) {
                            if (ArrayUtil.haveCommonElement(
                                    constraint.getRefColumns(),
                                    changeColumns)) {
                                set.add(
                                    baseTable.fkConstraints[i].getMain()
                                                              .getName());
                            }
                        }

                        if (insertExpression != null) {
                            set.add(
                                baseTable.fkConstraints[i].getMain().getName());
                        }

                        break;
                    }
                }
            }

            if (hasUpdate()) {
                baseTable.collectFKReadLocks(changeColumns, set);
            }

            if (type == StatementTypes.DELETE_WHERE
                    || mergeDeleteCondition != null) {
                baseTable.collectFKReadLocks(null, set);
            }

            getTriggerTableNames(set, false);
        }

        for (int i = 0; i < rangeVariables.length; i++) {
            Table    rangeTable = rangeVariables[i].rangeTable;
            HsqlName name       = rangeTable.getName();

            if (rangeTable.isDataReadOnly() || rangeTable.isTemp()) {
                continue;
            }

            if (name.schema == SqlInvariants.SYSTEM_SCHEMA_HSQLNAME) {
                continue;
            }

            set.add(name);
        }

        for (int i = 0; i < subqueries.length; i++) {
            if (subqueries[i].queryExpression != null) {
                subqueries[i].queryExpression.getBaseTableNames(set);
            }
        }

        collectRoutines(set);
    }

    void collectTableNamesForWrite(TableNameSet set) {

        int type = getChangeType();

        // other fk references this :  if constraint trigger action  : other write lock
        if (baseTable.isView()) {
            getTriggerTableNames(set, true);
        } else if (!baseTable.isTemp()) {
            set.add(baseTable.getName());

            if (hasUpdate()) {
                baseTable.collectFKWriteLocks(
                    baseTable.getChangeableColumns(updateColumnMap),
                    set);
            }

            if (type == StatementTypes.DELETE_WHERE
                    || mergeDeleteCondition != null) {
                baseTable.collectFKWriteLocks(null, set);
            }

            getTriggerTableNames(set, true);
        }
    }

    /*
     * @todo - fredt - low priority - this does not work with different prepare calls
     * with the same SQL statement, but different generated column requests
     * To fix, add comment encapsulating the generated column list to SQL
     * to differentiate between the two invocations
     */
    public void setGeneratedColumnInfo(
            Session session,
            int generate,
            ResultMetaData meta) {

        // also covers INSERT_SELECT
        switch (type) {

            case StatementTypes.INSERT :
            case StatementTypes.MERGE :
            case StatementTypes.UPDATE_WHERE :
            case StatementTypes.DELETE_WHERE :
                break;

            default :
                return;
        }

        int            idColIndex = baseTable.getIdentityColumnIndex();
        ColumnSchema[] columns    = null;

        generatedType          = generate;
        generatedInputMetaData = meta;

        switch (generate) {

            case ResultConstants.RETURN_NO_GENERATED_KEYS :
                return;

            case ResultConstants.RETURN_GENERATED_KEYS_COL_INDEXES :
                int[] indexes = meta.getGeneratedColumnIndexes();

                generatedIndexes = new int[indexes.length];
                columns          = new ColumnSchema[indexes.length];

                for (int i = 0; i < indexes.length; i++) {
                    if (indexes[i] < 0
                            || indexes[i] >= targetTable.getColumnCount()) {
                        throw Error.error(ErrorCode.X_42501);
                    }

                    columns[i]          = targetTable.getColumn(indexes[i]);
                    generatedIndexes[i] = getBaseColumnIndex(indexes[i]);
                }

                break;

            case ResultConstants.RETURN_GENERATED_KEYS :
                if (baseTable.hasGeneratedColumn()) {
                    if (idColIndex >= 0) {
                        int generatedCount = ArrayUtil.countTrueElements(
                            baseTable.colGenerated) + 1;

                        generatedIndexes = new int[generatedCount];

                        for (int i = 0, j = 0;
                                i < baseTable.colGenerated.length; i++) {
                            if (baseTable.colGenerated[i] || i == idColIndex) {
                                generatedIndexes[j++] = i;
                            }
                        }
                    } else {
                        generatedIndexes = ArrayUtil.booleanArrayToIntIndexes(
                            baseTable.colGenerated);
                    }
                } else if (idColIndex >= 0) {
                    generatedIndexes = new int[]{ idColIndex };
                } else {
                    return;
                }

                break;

            case ResultConstants.RETURN_GENERATED_KEYS_COL_NAMES :
                String[] columnNames = meta.getGeneratedColumnNames();

                generatedIndexes = new int[columnNames.length];
                columns          = new ColumnSchema[columnNames.length];

                for (int i = 0; i < columnNames.length; i++) {
                    if (columnNames[i] == null) {
                        throw Error.error(ErrorCode.X_42501, "NULL");
                    }

                    int index = findColumn(targetTable, columnNames[i]);

                    if (index >= 0) {
                        columns[i]          = targetTable.getColumn(index);
                        generatedIndexes[i] = getBaseColumnIndex(index);
                        continue;
                    }

                    // the table of a view can have other columns
                    index = findColumn(baseTable, columnNames[i]);

                    if (index < 0) {
                        throw Error.error(
                            ErrorCode.X_42501,
                            columnNames[i]);
                    }

                    columns[i]          = baseTable.getColumn(index);
                    generatedIndexes[i] = index;
                }

                break;

            case ResultConstants.RETURN_PRIMARY_KEYS :
                generatedIndexes = baseTable.getPrimaryKey();
                break;
        }

        if (isReadingRows() && !session.isAdmin()) {
            checkGeneratedColumns(
                session,
                generate == ResultConstants.RETURN_GENERATED_KEYS);

            if (generatedIndexes == null) {
                return;
            }
        }

        generatedResultMetaData = ResultMetaData.newResultMetaData(
            generatedIndexes.length);

        for (int i = 0; i < generatedIndexes.length; i++) {
            generatedResultMetaData.columns[i] = columns == null
                    ? baseTable.getColumn(generatedIndexes[i])
                    : columns[i];
        }

        generatedResultMetaData.prepareData();

        isSimpleInsert = false;
    }

    private static int findColumn(Table table, String name) {

        int index = table.findColumn(name);

        return index < 0
               ? table.findColumn(name.toUpperCase(Locale.ENGLISH))
               : index;
    }

    /**
     * Returns the index in the base table for a column of the table or view.
     */
    private int getBaseColumnIndex(int index) {

        int baseIndex = targetTable == baseTable
                        ? index
                        : targetTable.getBaseTableColumnMap()[index];

        // an expression in a view
        if (baseIndex < 0) {
            throw Error.error(
                ErrorCode.X_42501,
                targetTable.getColumn(index).getName().name);
        }

        return baseIndex;
    }

    /**
     * Returns true if the returned rows existed before the statement. All
     * columns of new rows can be returned to the user that has added them.
     */
    private boolean isReadingRows() {

        switch (type) {

            case StatementTypes.UPDATE_WHERE :
                return true;

            case StatementTypes.DELETE_WHERE :
                return !isTruncate;

            case StatementTypes.MERGE :
                return updateExpressions.length != 0
                       || mergeDeleteCondition != null;

            default :
                return false;
        }
    }

    /**
     * The columns of existing rows are returned with the right to SELECT them,
     * and a FILTER of this right limits the rows that are changed, as when the
     * statement itself reads the columns.
     *
     * @param isOptional true to leave out the columns without the right
     */
    private void checkGeneratedColumns(Session session, boolean isOptional) {

        Grantee   grantee = session.getGrantee();
        boolean[] columns = selectColumns.clone();
        int[]     indexes = new int[generatedIndexes.length];
        int       count   = 0;

        for (int i = 0; i < generatedIndexes.length; i++) {
            int index = generatedIndexes[i];

            if (setSelectColumn(grantee, columns, index)) {
                indexes[count++] = index;
            } else if (!isOptional) {
                throw Error.error(
                    ErrorCode.X_42501,
                    baseTable.getColumn(index).getName().name);
            }
        }

        if (count == 0) {
            generatedIndexes = null;

            return;
        }

        generatedIndexes = (int[]) ArrayUtil.resizeArrayIfDifferent(
            indexes,
            count);

        if (!Arrays.equals(columns, selectColumns)) {
            boolean[] usedColumns = targetRange.usedColumns;

            targetRange.usedColumns = columns;

            checkAccessRights(session);

            targetRange.usedColumns = usedColumns;
        }
    }

    /**
     * Adds a column of the base table to the list of the columns of the table
     * or view that are selected. Returns false without the right.
     */
    private boolean setSelectColumn(
            Grantee grantee,
            boolean[] columns,
            int index) {

        int[] columnMap = targetTable == baseTable
                          ? baseTable.defaultColumnMap
                          : targetTable.getBaseTableColumnMap();

        for (int i = 0; i < columnMap.length; i++) {
            if (columnMap[i] != index) {
                continue;
            }

            if (columns[i]) {
                return true;
            }

            columns[i] = true;

            if (grantee.canSelect(targetTable, columns)) {
                return true;
            }

            columns[i] = false;
        }

        // the owner of the table can return the columns that are not in a view
        return targetTable != baseTable
               && grantee.isFullyAccessibleByRole(baseTable.getName());
    }

    Object[] getGeneratedColumns(Object[] data) {

        if (generatedIndexes == null) {
            return null;
        }

        Object[] values = new Object[generatedIndexes.length];

        for (int i = 0; i < generatedIndexes.length; i++) {
            values[i] = data[generatedIndexes[i]];
        }

        return values;
    }

    public boolean hasGeneratedColumns() {
        return generatedIndexes != null;
    }

    public ResultMetaData generatedResultMetaData() {
        return generatedResultMetaData;
    }

    void getTriggerTableNames(TableNameSet set, boolean write) {
        getTriggerTableNames(
            baseTable,
            getChangeType(),
            mergeDeleteCondition != null,
            set,
            write);

        // such as INSERT with ON DUPLICATE KEY UPDATE
        if (getChangeType() == StatementTypes.INSERT && hasUpdate()) {
            getTriggerTableNames(
                baseTable,
                StatementTypes.UPDATE_WHERE,
                false,
                set,
                write);
        }
    }

    static void getTriggerTableNames(
            Table table,
            int type,
            boolean isMergeDelete,
            TableNameSet set,
            boolean write) {

        for (int i = 0; i < table.triggerList.length; i++) {
            TriggerDef td = table.triggerList[i];

            switch (type) {

                case StatementTypes.INSERT :
                    if (td.getStatementType() == StatementTypes.INSERT) {
                        break;
                    }

                    continue;
                case StatementTypes.UPDATE_WHERE :
                    if (td.getStatementType() == StatementTypes.UPDATE_WHERE) {
                        break;
                    }

                    continue;
                case StatementTypes.DELETE_WHERE :
                    if (td.getStatementType() == StatementTypes.DELETE_WHERE) {
                        break;
                    }

                    continue;
                case StatementTypes.MERGE :
                    if (td.getStatementType() == StatementTypes.INSERT
                            || td.getStatementType()
                               == StatementTypes.UPDATE_WHERE
                            || (td.getStatementType()
                                == StatementTypes.DELETE_WHERE
                                && isMergeDelete)) {
                        break;
                    }

                    continue;
                default :
                    throw Error.runtimeError(ErrorCode.U_S0500, "StatementDML");
            }

            if (td.condition != null && !write) {
                td.condition.collectTableNamesForRead(set);
            }

            if (td.routine != null) {
                set.addRoutine(td.routine);
            }
        }
    }

    /**
     * Executes an UPDATE statement.
     *
     * @return Result object
     */
    Result executeUpdateStatement(Session session, int limit) {

        int             count              = 0;
        RowSetNavigatorDataChange rowset =
            session.sessionContext.getRowSetDataChange();
        Type[]          colTypes           = baseTable.getColumnTypes();
        RangeIterator it = RangeVariable.getIterator(
            session,
            targetRangeVariables);
        Result          resultOut          = null;
        RowSetNavigator generatedNavigator = null;

        if (generatedIndexes != null) {
            resultOut = Result.newUpdateCountResult(generatedResultMetaData, 0);
            generatedNavigator = resultOut.getChainedResult().getNavigator();
        }

        session.sessionContext.rownum = 1;

        int rowCount = 0;

        // the limit can be zero
        while (rowCount < limit && it.next()) {
            session.sessionData.startRowProcessing();

            Row      row     = it.getCurrentRow();
            Object[] newData = row.getDataCopy();

            getUpdatedData(
                session,
                targets,
                baseTable,
                updateColumnMap,
                updateExpressions,
                colTypes,
                newData);
            rowset.addRow(session, row, newData, colTypes, updateColumnMap);

            session.sessionContext.rownum++;
            rowCount++;
        }

        rowset.endMainDataSet();
        it.release();

/* debug 190
        if (rowset.size() == 0) {
            System.out.println(targetTable.getName().name + " zero update: session "
                               + session.getId());
        } else if (rowset.size() >1) {
           System.out.println("multiple update: session "
                              + session.getId() + ", " + rowset.size());
       }

//* debug 190 */
        rowset.beforeFirst();

        count = update(session, baseTable, rowset, generatedNavigator);

        if (count == 0) {
            session.addWarning(HsqlException.noDataCondition);
        }

        if (resultOut == null) {
            if (count == 1) {
                return Result.updateOneResult;
            } else if (count == 0) {
                return Result.updateZeroResult;
            }

            return new Result(ResultConstants.UPDATECOUNT, count);
        } else {
            resultOut.setUpdateCount(count);

            return resultOut;
        }
    }

    static void getUpdatedData(
            Session session,
            Expression[] targets,
            Table targetTable,
            int[] columnMap,
            Expression[] colExpressions,
            Type[] colTypes,
            final Object[] data) {

        for (int i = 0, ix = 0; i < columnMap.length; ) {
            Expression expr = colExpressions[ix++];

            if (expr.getType() == OpTypes.ROW) {
                Object[] values = expr.getRowValue(session);

                for (int j = 0; j < values.length; j++, i++) {
                    int        colIndex = columnMap[i];
                    Expression e        = expr.nodes[j];

                    // transitional - still supporting null for identity generation
                    if (targetTable.identityColumn == colIndex) {
                        if (e.getType() == OpTypes.VALUE
                                && e.valueData == null) {
                            continue;
                        }
                    }

                    if (e.getType() == OpTypes.DEFAULT) {
                        if (targetTable.identityColumn == colIndex) {
                            continue;
                        }

                        if (targetTable.colDefaults[colIndex] == null) {
                            data[colIndex] = null;
                        } else {
                            data[colIndex] =
                                targetTable.colDefaults[colIndex].getValue(
                                    session,
                                    colTypes[colIndex]);
                        }

                        continue;
                    }

                    data[colIndex] = colTypes[colIndex].convertToType(
                        session,
                        values[j],
                        e.dataType);
                }
            } else if (expr.getType() == OpTypes.ROW_SUBQUERY) {
                Object[] values = expr.getRowValue(session);

                for (int j = 0; j < values.length; j++, i++) {
                    int colIndex = columnMap[i];
                    Type colType =
                        expr.table.queryExpression.getMetaData().columnTypes[j];

                    data[colIndex] = colTypes[colIndex].convertToType(
                        session,
                        values[j],
                        colType);
                }
            } else {
                int colIndex = columnMap[i];

                if (expr.getType() == OpTypes.DEFAULT) {
                    if (targetTable.identityColumn == colIndex) {
                        i++;
                        continue;
                    }

                    if (targetTable.colDefaults[colIndex] == null) {
                        data[colIndex] = null;
                    } else {
                        data[colIndex] =
                            targetTable.colDefaults[colIndex].getValue(
                                session,
                                colTypes[colIndex]);
                    }

                    i++;
                    continue;
                }

                Object value = expr.getValue(session);

                if (targets[i].getType() == OpTypes.ARRAY_ACCESS) {
                    data[colIndex] =
                        ((ExpressionAccessor) targets[i]).getUpdatedArray(
                            session,
                            (Object[]) data[colIndex],
                            value,
                            true);
                } else {
                    data[colIndex] = colTypes[colIndex].convertToType(
                        session,
                        value,
                        expr.dataType);
                }

                i++;
            }
        }
    }

    /**
     * Executes a MERGE statement.
     *
     * @return Result object
     */
    Result executeMergeStatement(Session session) {

        Type[]          colTypes           = baseTable.getColumnTypes();
        Result          resultOut          = null;
        RowSetNavigator generatedNavigator = null;
        boolean hasWhenMatched = mergeDeleteCondition != null
                                 || updateExpressions.length != 0;

        if (generatedIndexes != null) {
            resultOut = Result.newUpdateCountResult(generatedResultMetaData, 0);
            generatedNavigator = resultOut.getChainedResult().getNavigator();
        }

        int count = 0;

        // data generated for non-matching rows
        RowSetNavigatorClient newData = new RowSetNavigatorClient(8);

        // rowset for update operation
        RowSetNavigatorDataChange updateRowSet =
            session.sessionContext.getRowSetDataChange();
        RangeVariable[] joinRangeVariables = targetRangeVariables;

        // populate insert and update lists
        RangeIterator[] rangeIterators =
            new RangeIterator[joinRangeVariables.length];

        for (int i = 0; i < joinRangeVariables.length; i++) {
            rangeIterators[i] = joinRangeVariables[i].getIterator(session);
        }

        for (int currentIndex = 0; currentIndex >= 0; ) {
            RangeIterator it = rangeIterators[currentIndex];

            if (it.next()) {
                if (currentIndex < joinRangeVariables.length - 1) {
                    currentIndex++;
                    continue;
                }
            } else {
                it.reset();

                currentIndex--;
                continue;
            }

            // the last iterator is that of the target, with an outer row when
            // no row matches
            Row row = it.getCurrentRow();

            if (row == null) {
                if (mergeInsertCondition.testCondition(session)) {
                    newData.add(
                        getInsertData(
                            session,
                            colTypes,
                            insertExpression.nodes[0].nodes));
                }

                continue;
            }

            // row matches!
            if (hasWhenMatched) {
                session.sessionData.startRowProcessing();

                try {
                    boolean test = false;

                    // process whichever WHEN MATCHED action is first and exclude
                    // from subsequent WHEN MATCHED action if row was used
                    if (isMergeDeleteFirst && mergeDeleteCondition != null) {
                        test = mergeDeleteCondition.testCondition(session);

                        if (test) {
                            updateRowSet.addRow(row);
                        }
                    }

                    if (!test && mergeUpdateCondition != null) {
                        test = mergeUpdateCondition.testCondition(session);

                        if (test) {
                            Object[] data = row.getDataCopy();

                            getUpdatedData(
                                session,
                                targets,
                                baseTable,
                                updateColumnMap,
                                updateExpressions,
                                colTypes,
                                data);
                            updateRowSet.addRow(
                                session,
                                row,
                                data,
                                colTypes,
                                updateColumnMap);
                        }
                    }

                    if (!test
                            && !isMergeDeleteFirst
                            && mergeDeleteCondition != null) {
                        test = mergeDeleteCondition.testCondition(session);

                        if (test) {
                            updateRowSet.addRow(row);
                        }
                    }
                } catch (HsqlException e) {
                    for (int i = 0; i < joinRangeVariables.length; i++) {
                        rangeIterators[i].reset();
                    }

                    // a row that is changed in two ways
                    if (e.getErrorCode() == -ErrorCode.X_27000) {
                        throw Error.error(ErrorCode.X_21000);
                    }

                    throw e;
                }
            }
        }

        updateRowSet.endMainDataSet();

        for (int i = 0; i < joinRangeVariables.length; i++) {
            rangeIterators[i].reset();
        }

        // run the transaction as a whole, updating and inserting where needed
        // update any matched rows
        if (hasWhenMatched) {
            count = update(
                session,
                baseTable,
                updateRowSet,
                generatedNavigator);
        }

        // insert any non-matched rows
        if (newData.getSize() > 0) {
            insertRowSet(session, generatedNavigator, newData);

            count += newData.getSize();
        }

        if (insertExpression != null
                && baseTable.triggerLists[Trigger.INSERT_AFTER].length > 0) {
            baseTable.fireTriggers(session, Trigger.INSERT_AFTER, newData);
        }

        if (count == 0) {
            session.addWarning(HsqlException.noDataCondition);
        }

        if (resultOut == null) {
            if (count == 1) {
                return Result.updateOneResult;
            } else if (count == 0) {
                return Result.updateZeroResult;
            }

            return new Result(ResultConstants.UPDATECOUNT, count);
        } else {
            resultOut.setUpdateCount(count);

            return resultOut;
        }
    }

    void insertRowSet(
            Session session,
            RowSetNavigator generatedNavigator,
            RowSetNavigator newData) {

        PersistentStore store         = baseTable.getRowStore(session);
        RangeIterator   checkIterator = null;

        if (updatableTableCheck != null) {
            checkIterator = session.sessionContext.getCheckIterator(
                checkRangeVariable);
        }

        newData.beforeFirst();

        if (baseTable.identityColumn != -1) {
            while (newData.next()) {
                Object[] data = newData.getCurrent();

                session.sessionData.startRowProcessing();
                baseTable.setIdentityColumn(session, data);
            }

            newData.beforeFirst();
        }

        if (baseTable.triggerLists[Trigger.INSERT_BEFORE_ROW].length > 0) {
            while (newData.next()) {
                Object[] data = newData.getCurrent();

                session.sessionData.startRowProcessing();
                baseTable.fireTriggers(
                    session,
                    Trigger.INSERT_BEFORE_ROW,
                    null,
                    data,
                    null);
            }

            newData.beforeFirst();
        }

        while (newData.next()) {
            Object[] data = newData.getCurrent();

            // for identity using global sequence
            session.sessionData.startRowProcessing();
            baseTable.checkLobs(session, data, null);
            baseTable.insertSingleRow(session, store, data, null);

            if (updatableTableCheck != null) {
                checkIterator.setCurrent(data);

                boolean check = updatableTableCheck.testCondition(session);

                if (!check) {
                    throw Error.error(ErrorCode.X_44000);
                }
            }

            if (generatedNavigator != null) {
                Object[] generatedValues = getGeneratedColumns(data);

                generatedNavigator.add(generatedValues);
            }
        }

        newData.beforeFirst();

        while (newData.next()) {
            Object[] data = newData.getCurrent();

            checkRowFilter(session, data, true);
            performIntegrityChecks(
                session,
                baseTable,
                null,
                data,
                null,
                false);
        }

        newData.beforeFirst();

        if (baseTable.triggerLists[Trigger.INSERT_AFTER_ROW].length > 0) {
            while (newData.next()) {
                Object[] data = newData.getCurrent();

                baseTable.fireTriggers(
                    session,
                    Trigger.INSERT_AFTER_ROW,
                    null,
                    data,
                    null);
            }

            newData.beforeFirst();
        }
    }

    Result insertSingleRow(
            Session session,
            PersistentStore store,
            Object[] data) {

        session.sessionData.startRowProcessing();
        baseTable.setIdentityColumn(session, data);

        if (baseTable.triggerLists[Trigger.INSERT_BEFORE_ROW].length > 0) {
            baseTable.fireTriggers(
                session,
                Trigger.INSERT_BEFORE_ROW,
                null,
                data,
                null);
        }

        baseTable.checkLobs(session, data, null);
        baseTable.insertSingleRow(session, store, data, null);
        checkRowFilter(session, data, true);
        performIntegrityChecks(session, baseTable, null, data, null, false);

        if (baseTable.triggerLists[Trigger.INSERT_AFTER_ROW].length > 0) {
            baseTable.fireTriggers(
                session,
                Trigger.INSERT_AFTER_ROW,
                null,
                data,
                null);
        }

        if (baseTable.triggerLists[Trigger.INSERT_AFTER].length > 0) {
            baseTable.fireTriggers(
                session,
                Trigger.INSERT_AFTER,
                (RowSetNavigator) null);
        }

        session.sessionContext.diagnosticsVariables[ExpressionColumn.idx_row_count] =
            Integer.valueOf(
                1);

        return Result.updateOneResult;
    }

    Object[] getInsertData(
            Session session,
            Type[] colTypes,
            Expression[] rowArgs) {

        Object[] data = baseTable.getNewRowData(session);

        session.sessionData.startRowProcessing();

        for (int i = 0; i < rowArgs.length; i++) {
            Expression e        = rowArgs[i];
            int        colIndex = insertColumnMap[i];

            if (e.opType == OpTypes.DEFAULT) {
                if (baseTable.identityColumn == colIndex) {
                    continue;
                }

                if (baseTable.colDefaults[colIndex] != null) {
                    data[colIndex] = baseTable.colDefaults[colIndex].getValue(
                        session,
                        colTypes[colIndex]);
                }

                continue;
            }

            Object value = e.getValue(session);
            Type   type  = colTypes[colIndex];

            if (session.database.sqlSyntaxMys
                    || session.database.sqlSyntaxPgs) {
                try {
                    value = type.convertToType(session, value, e.dataType);
                } catch (HsqlException ex) {
                    if (type.typeCode == Types.SQL_DATE) {
                        value = Type.SQL_TIMESTAMP.convertToType(
                            session,
                            value,
                            e.dataType);
                        value = type.convertToType(
                            session,
                            value,
                            Type.SQL_TIMESTAMP);
                    } else if (type.typeCode == Types.SQL_TIMESTAMP) {
                        value = Type.SQL_DATE.convertToType(
                            session,
                            value,
                            e.dataType);
                        value = type.convertToType(
                            session,
                            value,
                            Type.SQL_DATE);
                    } else {
                        throw ex;
                    }
                }
            }

            data[colIndex] = value;
        }

        return data;
    }

    /**
     * The columns that have a value in the statement. The other columns with
     * ON UPDATE are set to its value.
     */
    int[] getAssignedColumns() {
        return updateColumnMap;
    }

    /**
     * Highest level multiple row update method.<p>
     *
     * Following clauses from SQL Standard section 11.8 are enforced 9) Let ISS
     * be the innermost SQL-statement being executed. 10) If evaluation of these
     * General Rules during the execution of ISS would cause an update of some
     * site to a value that is distinct from the value to which that site was
     * previously updated during the execution of ISS, then an exception
     * condition is raised: triggered data change violation. 11) If evaluation
     * of these General Rules during the execution of ISS would cause deletion
     * of a row containing a site that is identified for replacement in that
     * row, then an exception condition is raised: triggered data change
     * violation.
     *
     * The rows without changed data are those MERGE deletes.
     *
     * @param session Session
     * @param table Table
     * @return int
     */
    int update(
            Session session,
            Table table,
            RowSetNavigatorDataChange navigator,
            RowSetNavigator generatedNavigator) {

        int           mainRowCount  = navigator.getSize();
        RangeIterator checkIterator = null;
        boolean       hasDelete     = false;

        if (updatableTableCheck != null) {
            checkIterator = session.sessionContext.getCheckIterator(
                checkRangeVariable);
        }

        navigator.beforeFirst();

        // set identity column where null and check columns
        while (navigator.next()) {
            Object[] data = navigator.getCurrentChangedData();

            if (data == null) {
                hasDelete = true;
                continue;
            }

            // for identity using global sequence
            session.sessionData.startRowProcessing();

            /*
             * @todo 1.9.0 - make optional using database property -
             * this means the identity column can be set to null to force
             * creation of a new identity value
             */
            table.setIdentityColumn(session, data);
            table.setGeneratedColumns(session, data);
            table.setUpdatedColumns(session, data, getAssignedColumns());
        }

        int[] mainColumns = null;

        navigator.beforeFirst();

        while (navigator.next()) {
            Object[] data = navigator.getCurrentChangedData();

            fireBeforeTriggers(
                session,
                navigator.getCurrentRow(),
                data,
                navigator.getCurrentChangedColumns(),
                null);

            if (data == null) {
                continue;
            }

            // the same for all the rows
            mainColumns = navigator.getCurrentChangedColumns();

            // check the view condition after all the triggered changed
            if (updatableTableCheck != null) {
                checkIterator.setCurrent(data);

                boolean check = updatableTableCheck.testCondition(session);

                if (!check) {
                    throw Error.error(ErrorCode.X_44000);
                }
            }
        }

        if (table.isView) {
            navigator.beforeFirst();

            while (navigator.next()) {
                Object[] data = navigator.getCurrentChangedData();

                if (data != null) {
                    checkRowFilter(session, data, false);
                }
            }

            return mainRowCount;
        }

        navigator.beforeFirst();

        if (table.fkMainConstraints.length > 0) {
            if (hasDelete && table.cascadingDeletes > 0) {
                for (int i = 0; i < mainRowCount; i++) {
                    navigator.next();

                    if (navigator.getCurrentChangedData() == null) {
                        performReferentialActions(
                            session,
                            navigator,
                            navigator.getCurrentRow(),
                            null,
                            null,
                            true);
                    }
                }

                navigator.beforeFirst();
            }

            // includes the rows added by the cascading deletes
            int newCount = navigator.getSize();

            for (int i = 0; i < newCount; i++) {
                navigator.next();

                Row      row  = navigator.getCurrentRow();
                Object[] data = navigator.getCurrentChangedData();

                performReferentialActions(
                    session,
                    navigator,
                    row,
                    data,
                    data == null
                    ? null
                    : table.getChangedColumns(
                        session,
                        row.getData(),
                        data,
                        navigator.getCurrentChangedColumns()),
                    false);
            }

            navigator.beforeFirst();
            fireBeforeDeleteTriggers(session, navigator, mainRowCount);
        }

        while (navigator.next()) {
            Row             row          = navigator.getCurrentRow();
            Table           currentTable = ((Table) row.getTable());
            PersistentStore store        = currentTable.getRowStore(session);
            int[] changedColumns         = getChangedColumns(
                session,
                navigator);

/*
            changedColumns = getActualUpdateColumns(
                session,
                navigator,
                currentTable,
                mainRowCount,
                row,
                changedColumns);
*/
            session.addDeleteAction(
                currentTable,
                store,
                row,
                getChangedKeyColumns(session, navigator, changedColumns));
        }

        navigator.beforeFirst();

        while (navigator.next()) {
            Row             row          = navigator.getCurrentRow();
            Object[]        data         = navigator.getCurrentChangedData();
            Table           currentTable = ((Table) row.getTable());
            int[] changedColumns         = getChangedColumns(
                session,
                navigator);
            PersistentStore store        = currentTable.getRowStore(session);

            if (currentTable.isSystemVersioned()) {
                Object[] history = row.getData();
                Row historyRow = currentTable.insertSystemVersionHistoryRow(
                    session,
                    store,
                    history);
            }

            if (data == null) {
                continue;
            }

            currentTable.checkLobs(session, data, row.getData());

            Row newRow = currentTable.insertSingleRow(
                session,
                store,
                data,
                changedColumns);

            navigator.addUpdatedRow(newRow);

            if (generatedNavigator != null) {
                Object[] generatedValues = getGeneratedColumns(data);

                generatedNavigator.add(generatedValues);
            }

//            newRow.rowAction.updatedAction = row.rowAction;
        }

        navigator.beforeFirst();
        checkRemovedKeys(session, navigator);

        for (int i = 0; navigator.next(); i++) {
            Row      row          = navigator.getCurrentRow();
            Object[] data         = navigator.getCurrentChangedData();
            Table    currentTable = ((Table) row.getTable());

            if (i < mainRowCount && data != null) {
                checkRowFilter(session, data, false);
            }

            performIntegrityChecks(
                session,
                currentTable,
                row,
                data,
                getChangedColumns(session, navigator),
                i >= mainRowCount
                || navigator.getCurrentChangedColumns() != mainColumns);
        }

        fireAfterTriggers(
            session,
            table,
            navigator,
            type != StatementTypes.MERGE || updateExpressions.length != 0,
            mergeDeleteCondition != null);

        return mainRowCount;
    }

/*
    private static int[] getActualUpdateColumns(
            Session session,
            RowSetNavigatorDataChange navigator,
            Table currentTable,
            int mainRowCount,
            Row row,
            int[] changedColumns) {

        if (session.database.txManager.isMVCC()
                && currentTable.fkMainConstraints.length > 0
                && navigator.getRowPosition() < mainRowCount) {
            Object[] newData = navigator.getCurrentChangedData();

            if (newData != null) {
                int[] newChangedColumns = getUpdatedColumns(
                    session,
                    row.getData(),
                    newData,
                    currentTable.colTypes,
                    currentTable.getPrimaryKey(),
                    changedColumns);

                if (changedColumns != newChangedColumns) {
                    changedColumns = newChangedColumns;

                    navigator.setCurrentChangedColumns(newChangedColumns);
                }
            }
        }

        return changedColumns;
    }

    private static int[] getUpdatedColumns(
            Session session,
            Object[] data,
            Object[] newData,
            Type[] colTypes,
            int[] constraintColumns,
            int[] updatedColumns) {

        for (int i = 0; i < constraintColumns.length; i++) {
            int colIndex = constraintColumns[i];

            if (colTypes[colIndex].compare(session,
                                           data[colIndex],
                                           newData[colIndex]) != 0) {
                return updatedColumns;
            }
        }

        return ArrayUtil.except(updatedColumns, constraintColumns);
    }
*/

    /**
     * Executes a DELETE statement.
     *
     * @return the result of executing the statement
     */
    Result executeDeleteStatement(Session session, int limit) {

        int             count              = 0;
        RangeIterator it = RangeVariable.getIterator(
            session,
            targetRangeVariables);
        RowSetNavigatorDataChange rowset =
            session.sessionContext.getRowSetDataChange();
        Result          resultOut          = null;
        RowSetNavigator generatedNavigator = null;

        if (generatedIndexes != null) {
            resultOut = Result.newUpdateCountResult(generatedResultMetaData, 0);
            generatedNavigator = resultOut.getChainedResult().getNavigator();
        }

        session.sessionContext.rownum = 1;

        int rowCount = 0;

        // the limit can be zero
        while (rowCount < limit && it.next()) {
            Row currentRow = it.getCurrentRow();

            rowset.addRow(currentRow);

            session.sessionContext.rownum++;
            rowCount++;
        }

        it.release();
        rowset.endMainDataSet();

        if (rowset.getSize() > 0) {
            count = delete(session, baseTable, rowset, generatedNavigator);
        }

        if (count == 0) {
            session.addWarning(HsqlException.noDataCondition);
        }

        if (resultOut == null) {
            if (count == 1) {
                return Result.updateOneResult;
            } else if (count == 0) {
                return Result.updateZeroResult;
            }

            return new Result(ResultConstants.UPDATECOUNT, count);
        } else {
            resultOut.setUpdateCount(count);

            return resultOut;
        }
    }

    Result executeDeleteTruncateStatement(Session session) {

        PersistentStore store = targetTable.getRowStore(session);

        // not the deleted rows that are kept for other transactions
        RowIterator it      = targetTable.rowIterator(session);
        boolean     hasData = false;

        for (int i = 0; i < targetTable.fkMainConstraints.length; i++) {
            if (targetTable.fkMainConstraints[i].getRef() != targetTable) {
                HsqlName tableName = targetTable.fkMainConstraints[i].getRef()
                        .getName();
                Table refTable = session.database.schemaManager.getUserTable(
                    tableName);

                RowIterator refIterator = refTable.rowIterator(session);
                Row         changedRow  = null;

                while (refIterator.next()) {
                    Row refRow = refIterator.getCurrentRow();

                    if (!session.database.txManager.isChangedByOther(session,
                            refRow)) {
                        throw Error.error(
                            ErrorCode.X_23504,
                            refTable.getName().name);
                    }

                    changedRow = refRow;
                }

                if (changedRow != null) {
                    session.database.txManager.repeatAfterChange(
                        session,
                        changedRow);
                }
            }
        }

        try {
            while (it.next()) {
                Row row = it.getCurrentRow();

                session.addDeleteAction(
                    (Table) row.getTable(),
                    store,
                    row,
                    null);

                hasData = true;
            }

            if (restartIdentity && targetTable.identitySequence != null) {
                targetTable.identitySequence.reset();
            }
        } finally {
            it.release();
        }

        for (Constraint c : targetTable.fkMainConstraints) {
            if (c.getRef() != targetTable) {
                session.database.txManager.checkEmpty(
                    session,
                    session.database.schemaManager.getUserTable(
                        c.getRef().getName()));
            }
        }

        if (!hasData) {
            session.addWarning(HsqlException.noDataCondition);
        }

        return Result.updateOneResult;
    }

    /**
     *  Highest level multiple row delete method. Corresponds to an SQL
     *  DELETE.
     */
    int delete(
            Session session,
            Table table,
            RowSetNavigatorDataChange navigator,
            RowSetNavigator generatedNavigator) {

        int mainRowCount = navigator.getSize();

        navigator.beforeFirst();

        if (table.fkMainConstraints.length > 0) {
            if (table.cascadingDeletes > 0) {
                for (int i = 0; i < mainRowCount; i++) {
                    navigator.next();

                    Row row = navigator.getCurrentRow();

                    performReferentialActions(
                        session,
                        navigator,
                        row,
                        null,
                        null,
                        true);
                }

                navigator.beforeFirst();
            }

            int newCount = navigator.getSize();

            for (int i = 0; i < newCount; i++) {
                navigator.next();

                Row row = navigator.getCurrentRow();

                performReferentialActions(
                    session,
                    navigator,
                    row,
                    null,
                    null,
                    false);
            }

            navigator.beforeFirst();
        }

        fireBeforeDeleteTriggers(session, navigator, 0);

        if (table.isView) {
            return mainRowCount;
        }

        boolean hasUpdate = false;
        boolean hasPeriod = false;

        while (navigator.next()) {
            Row             row          = navigator.getCurrentRow();
            Object[]        data         = navigator.getCurrentChangedData();
            Table           currentTable = ((Table) row.getTable());
            PersistentStore store        = currentTable.getRowStore(session);

            session.addDeleteAction(
                currentTable,
                store,
                row,
                getChangedKeyColumns(
                    session,
                    navigator,
                    getChangedColumns(session, navigator)));

            if (generatedNavigator != null) {
                Object[] generatedValues = getGeneratedColumns(row.getData());

                generatedNavigator.add(generatedValues);
            }

            if (data != null) {
                hasUpdate = true;
            }

            if (currentTable.isSystemVersioned()) {
                hasPeriod = true;
            }
        }

        navigator.beforeFirst();

        if (hasUpdate || hasPeriod) {
            while (navigator.next()) {
                Row             row          = navigator.getCurrentRow();
                Object[]        data         =
                    navigator.getCurrentChangedData();
                Table           currentTable = ((Table) row.getTable());
                int[] changedColumns = getChangedColumns(session, navigator);
                PersistentStore store        = currentTable.getRowStore(
                    session);

                if (currentTable.isSystemVersioned()) {
                    Object[] history = row.getData();
                    Row newRow = currentTable.insertSystemVersionHistoryRow(
                        session,
                        store,
                        history);
                }

                if (data == null) {
                    continue;
                }

                currentTable.checkLobs(session, data, row.getData());

                Row newRow = currentTable.insertSingleRow(
                    session,
                    store,
                    data,
                    changedColumns);
            }

            navigator.beforeFirst();
        }

        checkRemovedKeys(session, navigator);

        if (mainRowCount != navigator.getSize()) {
            while (navigator.next()) {
                Object[] changedData = navigator.getCurrentChangedData();

                if (changedData != null) {
                    Row row = navigator.getCurrentRow();

                    performIntegrityChecks(
                        session,
                        ((Table) row.getTable()),
                        row,
                        changedData,
                        getChangedColumns(session, navigator),
                        true);
                }
            }
        }

        fireAfterTriggers(session, table, navigator, false, true);

        return mainRowCount;
    }

    /**
     * Fires the BEFORE row triggers for a row. They can change the new data of
     * the row.
     *
     * @param data the new data, or null for a deleted row
     * @param changedColumns the updated columns
     * @param firedColumns the updated columns for which the triggers of the
     *   row have already been fired, or null
     */
    private static void fireBeforeTriggers(
            Session session,
            Row row,
            Object[] data,
            int[] changedColumns,
            int[] firedColumns) {

        Table currentTable = ((Table) row.getTable());

        if (currentTable instanceof TableDerived) {
            currentTable = ((TableDerived) currentTable).view;
        }

        if (data == null) {
            currentTable.fireTriggers(
                session,
                Trigger.DELETE_BEFORE_ROW,
                row.getData(),
                null,
                null);

            return;
        }

        if (!currentTable.hasTrigger(Trigger.UPDATE_BEFORE_ROW)) {
            return;
        }

        session.sessionData.startRowProcessing();
        currentTable.fireTriggers(
            session,
            Trigger.UPDATE_BEFORE_ROW,
            row.getData(),
            data,
            changedColumns,
            firedColumns);

        if (!currentTable.isView) {
            currentTable.setGeneratedColumns(session, data);
        }

        currentTable.enforceRowConstraints(session, data);
    }

    /**
     * Fires the BEFORE DELETE row triggers. Those for the updated rows are
     * fired before the referential actions of the row.
     *
     * @param start the first row for which no trigger has been fired
     */
    private static void fireBeforeDeleteTriggers(
            Session session,
            RowSetNavigatorDataChange navigator,
            int start) {

        for (int i = 0; navigator.next(); i++) {
            if (i >= start && navigator.getCurrentChangedData() == null) {
                fireBeforeTriggers(
                    session,
                    navigator.getCurrentRow(),
                    null,
                    null,
                    null);
            }
        }

        navigator.beforeFirst();
    }

    private static int[] getChangedColumns(
            Session session,
            RowSetNavigatorDataChange navigator) {

        Row      row     = navigator.getCurrentRow();
        Object[] data    = navigator.getCurrentChangedData();
        int[]    columns = navigator.getCurrentChangedColumns();

        if (data == null) {
            return columns;
        }

        return ((Table) row.getTable()).getChangedColumns(
            session,
            row.getData(),
            data,
            columns);
    }

    /**
     * Fires the AFTER triggers for the changes of a statement and of its
     * referential actions: the row triggers for each changed row, then the
     * statement triggers once for each table.
     *
     * @param table the table of the statement
     * @param isUpdate true if the statement can update rows of its table
     * @param isDelete true if the statement can delete rows of its table
     */
    private void fireAfterTriggers(
            Session session,
            Table table,
            RowSetNavigatorDataChange navigator,
            boolean isUpdate,
            boolean isDelete) {

        OrderedHashSet<Table> updateTables = new OrderedHashSet<>();
        OrderedHashSet<Table> deleteTables = new OrderedHashSet<>();

        boolean               hasRowTriggers = false;

        navigator.beforeFirst();

        while (navigator.next()) {
            Table   currentTable = ((Table) navigator.getCurrentRow()
                    .getTable());
            boolean deleted      = navigator.getCurrentChangedData() == null;

            if (deleted) {
                deleteTables.add(currentTable);
            } else {
                updateTables.add(currentTable);
            }

            hasRowTriggers |= currentTable.hasTrigger(
                deleted
                ? Trigger.DELETE_AFTER_ROW
                : Trigger.UPDATE_AFTER_ROW);
        }

        navigator.beforeFirst();

        while (hasRowTriggers && navigator.next()) {
            Row      row          = navigator.getCurrentRow();
            Object[] changedData  = navigator.getCurrentChangedData();
            Table    currentTable = ((Table) row.getTable());

            currentTable.fireTriggers(
                session,
                changedData == null
                ? Trigger.DELETE_AFTER_ROW
                : Trigger.UPDATE_AFTER_ROW,
                row.getData(),
                changedData,
                navigator.getCurrentChangedColumns());
        }

        // those of the table of the statement are fired without rows too
        if (updateTables.remove(table) || isUpdate) {
            fireUpdateTriggers(session, table, navigator, isUpdate);
        }

        if (deleteTables.remove(table) || isDelete) {
            table.fireTriggers(session, Trigger.DELETE_AFTER, navigator);
        }

        for (int i = 0; i < updateTables.size(); i++) {
            fireUpdateTriggers(session, updateTables.get(i), navigator, false);
        }

        for (int i = 0; i < deleteTables.size(); i++) {
            deleteTables.get(i)
                        .fireTriggers(
                            session,
                            Trigger.DELETE_AFTER,
                            navigator);
        }

        navigator.beforeFirst();
    }

    /**
     * Fires the UPDATE statement triggers of a table for the columns that were
     * updated in any of its rows.
     */
    private void fireUpdateTriggers(
            Session session,
            Table table,
            RowSetNavigatorDataChange navigator,
            boolean isUpdate) {

        if (!table.hasTrigger(Trigger.UPDATE_AFTER)) {
            return;
        }

        boolean[] columnCheckList = table.getNewColumnCheckList();

        if (isUpdate) {
            ArrayUtil.intIndexesToBooleanArray(
                updateColumnMap,
                columnCheckList);
        }

        int[] columns = null;

        navigator.beforeFirst();

        while (navigator.next()) {
            int[] changedColumns = navigator.getCurrentChangedColumns();

            // usually the same array for all the rows
            if (navigator.getCurrentRow().getTable() == table
                    && navigator.getCurrentChangedData() != null
                    && changedColumns != columns) {
                ArrayUtil.intIndexesToBooleanArray(
                    changedColumns,
                    columnCheckList);

                columns = changedColumns;
            }
        }

        table.fireTriggers(
            session,
            Trigger.UPDATE_AFTER,
            null,
            null,
            ArrayUtil.booleanArrayToIntIndexes(columnCheckList));
    }

    /**
     * Checks the constraints for a new or updated row.
     *
     * @param isActionRow true if the row was updated by a referential action:
     *   its old key may have no parent any more, and a trigger may have
     *   restored it
     */
    void performIntegrityChecks(
            Session session,
            Table table,
            Row oldRow,
            Object[] newData,
            int[] updatedColumns,
            boolean isActionRow) {

        if (newData == null) {
            return;
        }

        Object[] oldData = oldRow == null
                           ? null
                           : oldRow.getData();

        for (int i = 0, size = table.checkConstraints.length; i < size; i++) {
            table.checkConstraints[i].checkInsert(
                session,
                table,
                newData,
                oldData);
        }

        if (!session.database.isReferentialIntegrity()) {
            return;
        }

        for (int i = 0, size = table.fkConstraints.length; i < size; i++) {
            boolean    check     = oldData == null;
            Constraint c         = table.fkConstraints[i];
            int[]      fkColumns = c.getRefColumns();

            if (!check) {
                check = ArrayUtil.haveCommonElement(fkColumns, updatedColumns);
            }

            if (check) {
                c.checkInsert(
                    session,
                    table,
                    newData,
                    isActionRow
                    ? null
                    : oldData);
            }
        }
    }

    /**
     * Checks that the user has the right to a new or updated row. This is not
     * used for the rows that are changed by the referential actions.
     */
    void checkRowFilter(Session session, Object[] data, boolean isInsert) {

        Expression filter = isInsert
                            ? insertFilter
                            : updateFilter;

        if (filter == null) {
            return;
        }

        if (!isAccepted(session, filter, data)) {
            throw Error.error(ErrorCode.X_44000);
        }
    }

    /**
     * Checks that the user has the right to change an existing row that was
     * found by its key, for which the condition of the range was not used.
     */
    void checkChangedRow(Session session, Row row) {

        Expression filter = getChangedRange().filterCondition;

        if (filter != null && !isAccepted(session, filter, row.getData())) {
            throw Error.error(
                ErrorCode.X_42501,
                targetTable.getName().name);
        }
    }

    private boolean isAccepted(
            Session session,
            Expression filter,
            Object[] data) {

        RangeIterator it = session.sessionContext.getCheckIterator(
            getChangedRange());

        it.setCurrent(data);

        return filter.testCondition(session);
    }

    static void performReferentialActions(
            Session session,
            RowSetNavigatorDataChange navigator,
            Row row,
            Object[] data,
            int[] changedCols,
            boolean deleteCascade) {

        if (!session.database.isReferentialIntegrity()) {
            return;
        }

        // the changed rows whose references are not changed yet
        RowChanges changes = new RowChanges();

        changeReferences(
            session,
            navigator,
            row,
            data,
            changedCols,
            deleteCascade,
            changes);

        while (!changes.isEmpty()) {
            RowChange change = changes.removeFirst();

            row  = change.row;
            data = navigator.getChangedData(row);

            if (change.oldData == null) {
                changedCols = null;
            } else if (data == null) {

                // deleted by another action after it was updated
                continue;
            } else {
                Table table = (Table) row.getTable();

                table.setGeneratedColumns(session, data);
                fireBeforeTriggers(
                    session,
                    row,
                    data,
                    navigator.getChangedColumns(row),
                    change.oldColumns);

                changedCols = table.getChangedColumns(
                    session,
                    change.oldData,
                    data);
            }

            changeReferences(
                session,
                navigator,
                row,
                data,
                changedCols,
                deleteCascade,
                changes);
        }
    }

    /**
     * Performs the actions for the rows that reference a row directly.
     *
     * @param changes receives the changed rows
     */
    private static void changeReferences(
            Session session,
            RowSetNavigatorDataChange navigator,
            Row row,
            Object[] data,
            int[] changedCols,
            boolean deleteCascade,
            RowChanges changes) {

        boolean delete = data == null;
        Table   table  = (Table) row.getTable();

        for (int i = 0, size = table.fkMainConstraints.length; i < size; i++) {
            Constraint c      = table.fkMainConstraints[i];
            int        action = delete
                                ? c.getDeleteAction()
                                : c.getUpdateAction();

            if (deleteCascade
                    ^ (delete
                       && action == SchemaObject.ReferentialAction.CASCADE)) {
                continue;
            }

            // checked by checkRemovedKeys() after the changes
            if (action == SchemaObject.ReferentialAction.NO_ACTION) {
                continue;
            }

            if (!delete) {
                if (!ArrayUtil.haveCommonElement(changedCols,
                                                 c.core.mainCols)) {
                    continue;
                }

                if (c.core.mainIndex.compareRowNonUnique(session,
                        row.getData(),
                        data,
                        c.core.mainCols) == 0) {
                    continue;
                }
            }

            RowIterator refiterator = c.findFkRef(session, row.getData());
            Row         changedRow  = null;

            while (refiterator.next()) {
                Row      refRow  = refiterator.getCurrentRow();
                Object[] refData = null;

                /* @todo use MATCH */
                if (c.core.refIndex.compareRowNonUnique(session,
                        refRow.getData(),
                        row.getData(),
                        c.core.mainCols) != 0) {
                    break;
                }

                if (delete && refRow.getId() == row.getId()) {
                    continue;
                }

                if (!refRow.isCurrentSystemVersion()) {
                    continue;
                }

                c.core.refTable.checkDataReadOnly();

                switch (action) {

                    case SchemaObject.ReferentialAction.CASCADE : {
                        if (delete) {
                            boolean result;

                            try {
                                result = navigator.addRow(refRow);
                            } catch (HsqlException e) {
                                String[] info = getConstraintInfo(c);

                                refiterator.release();

                                throw Error.error(
                                    null,
                                    ErrorCode.X_27000,
                                    ErrorCode.CONSTRAINT,
                                    info);
                            }

                            if (result) {
                                changes.add(new RowChange(refRow, null, null));
                            }

                            continue;
                        }

                        refData = c.core.refTable.getEmptyRowData();

                        System.arraycopy(
                            refRow.getData(),
                            0,
                            refData,
                            0,
                            refData.length);

                        for (int j = 0; j < c.core.refCols.length; j++) {
                            refData[c.core.refCols[j]] =
                                data[c.core.mainCols[j]];
                        }

                        break;
                    }

                    case SchemaObject.ReferentialAction.SET_NULL : {
                        refData = c.core.refTable.getEmptyRowData();

                        System.arraycopy(
                            refRow.getData(),
                            0,
                            refData,
                            0,
                            refData.length);

                        for (int j = 0; j < c.core.refCols.length; j++) {
                            refData[c.core.refCols[j]] = null;
                        }

                        break;
                    }

                    case SchemaObject.ReferentialAction.SET_DEFAULT : {
                        refData = c.core.refTable.getEmptyRowData();

                        System.arraycopy(
                            refRow.getData(),
                            0,
                            refData,
                            0,
                            refData.length);

                        for (int j = 0; j < c.core.refCols.length; j++) {
                            ColumnSchema col = c.core.refTable.getColumn(
                                c.core.refCols[j]);

                            refData[c.core.refCols[j]] = col.getDefaultValue(
                                session);
                        }

                        break;
                    }

                    case SchemaObject.ReferentialAction.RESTRICT : {
                        if (session.database.txManager.isChangedByOther(session,
                                refRow)) {
                            changedRow = refRow;
                            continue;
                        }

                        String[] info = getConstraintInfo(c);

                        refiterator.release();

                        throw Error.error(
                            null,
                            ErrorCode.X_23001,
                            ErrorCode.CONSTRAINT,
                            info);
                    }

                    default :
                        continue;
                }

                Object[] oldData    = navigator.getChangedData(refRow);
                int[]    oldColumns = navigator.getChangedColumns(refRow);

                if (oldData == null) {
                    oldData = refRow.getData();
                } else {
                    oldData = (Object[]) ArrayUtil.duplicateArray(oldData);
                }

                try {
                    refData = navigator.addRow(
                        session,
                        refRow,
                        refData,
                        c.core.refTable.getColumnTypes(),
                        c.core.refCols);
                } catch (HsqlException e) {
                    String[] info = getConstraintInfo(c);

                    refiterator.release();

                    throw Error.error(
                        null,
                        ErrorCode.X_27000,
                        ErrorCode.CONSTRAINT,
                        info);
                }

                if (refData == null) {

                    // happens only with enforceDeleteOrUpdate=false and updated row is already deleted
                    continue;
                }

                if (c.core.refTable.fkMainConstraints.length > 0
                        || c.core.refTable.hasOtherChanges()) {
                    changes.add(new RowChange(refRow, oldData, oldColumns));
                }
            }

            refiterator.release();

            if (changedRow != null) {
                session.database.txManager.repeatAfterChange(
                    session,
                    changedRow);
            }
        }
    }

    /**
     * Returns the changed columns without those that belong to a foreign key or
     * are referenced by one, and get the value they had. In MVCC a transaction
     * that needs a key waits for another one that changes it.
     */
    private static int[] getChangedKeyColumns(
            Session session,
            RowSetNavigatorDataChange navigator,
            int[] columns) {

        Object[] data  = navigator.getCurrentChangedData();
        Row      row   = navigator.getCurrentRow();
        Table    table = (Table) row.getTable();

        if (data == null
                || columns == null
                || !session.database.txManager.isMVCC()
                || table.fkMainConstraints.length == 0
                   && table.fkConstraints.length == 0) {
            return columns;
        }

        Object[]  oldData = row.getData();
        boolean[] isKey   = new boolean[data.length];
        int[]     changed = new int[columns.length];
        int       count   = 0;

        for (Constraint c : table.fkMainConstraints) {
            for (int i : c.getMainColumns()) {
                isKey[i] = true;
            }
        }

        for (Constraint c : table.fkConstraints) {
            for (int i : c.getRefColumns()) {
                isKey[i] = true;
            }
        }

        for (int i : columns) {
            if (!isKey[i]
                    || table.getColumnTypes()[i].compare(
                        session,
                        oldData[i],
                        data[i]) != 0) {
                changed[count++] = i;
            }
        }

        return count == columns.length
               ? columns
               : ArrayUtil.arraySlice(changed, 0, count);
    }

    /**
     * A row that was changed by a referential action.
     */
    private static final class RowChange {

        final Row row;

        /** the data before the action, or null if the row is deleted */
        final Object[] oldData;

        /** the columns that were updated before the action, or null */
        final int[] oldColumns;

        RowChange(Row row, Object[] oldData, int[] oldColumns) {
            this.row        = row;
            this.oldData    = oldData;
            this.oldColumns = oldColumns;
        }
    }

    /**
     * The rows changed by the referential actions, in the order of the
     * changes. If a row is updated again before its first change is handled,
     * both are handled together, so that its triggers are fired once.
     */
    private static final class RowChanges {

        private final HsqlDeque<RowChange> list    = new HsqlDeque<>();
        private final LongKeyHashMap<Row>  updated = new LongKeyHashMap<>();

        void add(RowChange change) {

            long id = change.row.getId();

            if (change.oldData != null) {
                if (updated.containsKey(id)) {
                    return;
                }

                updated.put(id, change.row);
            }

            list.add(change);
        }

        RowChange removeFirst() {

            RowChange change = list.removeFirst();

            if (change.oldData != null) {
                updated.remove(change.row.getId());
            }

            return change;
        }

        boolean isEmpty() {
            return list.isEmpty();
        }
    }

    /**
     * Checks that there are no references to the keys that the statement has
     * removed: neither those of a constraint without a referential action,
     * nor those added by other transactions.
     */
    private static void checkRemovedKeys(
            Session session,
            RowSetNavigatorDataChange navigator) {

        if (!session.database.isReferentialIntegrity()) {
            return;
        }

        while (navigator.next()) {
            Row      row     = navigator.getCurrentRow();
            Object[] oldData = row.getData();
            Object[] data    = navigator.getCurrentChangedData();
            Table    table   = (Table) row.getTable();

            for (Constraint c : table.fkMainConstraints) {
                if (ArrayUtil.hasNull(oldData, c.core.mainCols)) {
                    continue;
                }

                if (data == null
                        || c.core.mainIndex.compareRowNonUnique(session,
                            oldData,
                            data,
                            c.core.mainCols) != 0) {
                    int action = data == null
                                 ? c.getDeleteAction()
                                 : c.getUpdateAction();

                    if (action == SchemaObject.ReferentialAction.NO_ACTION) {
                        checkNoReference(session, c, oldData);
                    }

                    session.database.txManager.checkRemovedKey(
                        session,
                        c,
                        oldData);
                }
            }
        }

        navigator.beforeFirst();
    }

    /**
     * Checks that no row has a key that was removed from the referenced table.
     */
    private static void checkNoReference(
            Session session,
            Constraint c,
            Object[] key) {

        Row refRow = findCurrentRow(
            session,
            c.findFkRef(session, key),
            c.core.refIndex,
            key,
            c.core.mainCols);

        if (refRow == null) {
            return;
        }

        // another row may have got the key in the same statement
        Row mainRow = findCurrentRow(
            session,
            c.findUniqueRows(session, key),
            c.core.mainIndex,
            key,
            c.core.mainCols);

        if (mainRow != null) {
            return;
        }

        if (session.database.txManager.isChangedByOther(session, refRow)) {
            session.database.txManager.repeatAfterChange(session, refRow);
        }

        throw Error.error(
            null,
            ErrorCode.X_23504,
            ErrorCode.CONSTRAINT,
            getConstraintInfo(c));
    }

    private static Row findCurrentRow(
            Session session,
            RowIterator it,
            Index index,
            Object[] key,
            int[] keyColumns) {

        Row changedRow = null;

        try {
            while (it.next()) {
                Row row = it.getCurrentRow();

                if (index.compareRowNonUnique(session,
                                              row.getData(),
                                              key,
                                              keyColumns) != 0) {
                    break;
                }

                if (row.isCurrentSystemVersion()) {
                    if (!session.database.txManager.isChangedByOther(session,
                            row)) {
                        return row;
                    }

                    changedRow = row;
                }
            }
        } finally {
            it.release();
        }

        return changedRow;
    }

    static String[] getConstraintInfo(Constraint c) {
        return new String[]{ c.core.refName.name,
                             c.core.refTable.getName().name };
    }

    public void clearStructures(Session session) {
        session.sessionContext.clearStructures(this);
    }
}
