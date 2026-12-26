/* Copyright (c) 2001-2024, The HSQL Development Group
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

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.ParserDQL.CompileContext;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.types.Type;

// fredt@users 20020420 - patch523880 by leptipre@users - VIEW support - modified
// fredt@users 20031227 - reimplemented as compiled query

/**
 * Represents an SQL VIEW based on a query expression
 *
 * @author leptipre@users
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.3
 * @since 1.7.0
 */
public class View extends TableDerived {

    private String statement;

    //
    private HsqlName[] columnNames;

    /** Names of SCHEMA objects referenced in VIEW */
    private OrderedHashSet<HsqlName> schemaObjectNames;

    /** check option */
    private int checkOption;

    //
    private Table baseTable;

    //
    boolean isTriggerInsertable;
    boolean isTriggerUpdatable;
    boolean isTriggerDeletable;

    View(Database db, HsqlName name, HsqlName[] columnNames, int check) {

        super(db, name, TableBase.VIEW_TABLE);

        this.columnNames = columnNames;
        this.checkOption = check;
    }

    public int getType() {
        return SchemaObject.VIEW;
    }

    public OrderedHashSet<HsqlName> getReferences() {
        return schemaObjectNames;
    }

    /**
     * Compiles the query expression and sets up the columns.
     */
    public void compile(Session session, SchemaObject parentObject) {

        ParserDQL p = new ParserDQL(
            session,
            new Scanner(session, statement),
            null);

        p.isViewDefinition             = true;
        p.compileContext.isViewChange = true;
        p.compileContext.isStored     = true;

        p.read();

        TableDerived viewSubQueryTable = p.XreadViewSubqueryTable(this, true);

        queryExpression = viewSubQueryTable.queryExpression;

        if (getColumnCount() == 0) {
            if (columnNames == null) {
                columnNames =
                    viewSubQueryTable.queryExpression.getResultColumnNames();
            }

            if (columnNames.length
                    != viewSubQueryTable.queryExpression.getColumnCount()) {
                throw Error.error(ErrorCode.X_42593, getName().statementName);
            }

            TableUtil.setColumnsInSchemaTable(
                this,
                columnNames,
                queryExpression.getColumnTypes());
        } else {

            // the type of a column of a table was changed
            Type[] types = queryExpression.getColumnTypes();

            for (int i = 0; i < columnNames.length; i++) {
                getColumn(i).setType(types[i]);
                setColumnTypeVars(i);
            }
        }

        //
        schemaObjectNames = p.compileContext.getSchemaObjectNames();
        canRecompile      = true;
        baseTable         = queryExpression.getBaseTable();

        if (baseTable == null) {
            return;
        }

        switch (checkOption) {

            case SchemaObject.ViewCheckModes.CHECK_NONE :
            case SchemaObject.ViewCheckModes.CHECK_LOCAL :
            case SchemaObject.ViewCheckModes.CHECK_CASCADE :
                break;

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "View");
        }
    }

    public String getSQL() {

        StringBuilder sb = new StringBuilder(128);

        sb.append(Tokens.T_CREATE)
          .append(' ')
          .append(Tokens.T_VIEW)
          .append(' ')
          .append(getName().getSchemaQualifiedStatementName())
          .append(' ')
          .append('(');

        int count = getColumnCount();

        for (int j = 0; j < count; j++) {
            sb.append(getColumn(j).getName().statementName);

            if (j < count - 1) {
                sb.append(',');
            }
        }

        sb.append(')')
          .append(' ')
          .append(Tokens.T_AS)
          .append(' ')
          .append(getStatement());

        return sb.toString();
    }

    public int[] getUpdatableColumns() {
        return queryExpression.getBaseTableColumnMap();
    }

    public boolean isTriggerInsertable() {
        return isTriggerInsertable;
    }

    public boolean isTriggerUpdatable() {
        return isTriggerUpdatable;
    }

    public boolean isTriggerDeletable() {
        return isTriggerDeletable;
    }

    public boolean isInsertable() {
        return !isTriggerInsertable && super.isInsertable();
    }

    public boolean isUpdatable() {
        return !isTriggerUpdatable && super.isUpdatable();
    }

    void addTrigger(TriggerDef td, HsqlName otherName) {

        switch (td.operationType) {

            case StatementTypes.INSERT :
                if (isTriggerInsertable) {
                    throw Error.error(ErrorCode.X_42538);
                }

                isTriggerInsertable = true;
                break;

            case StatementTypes.DELETE_WHERE :
                if (isTriggerDeletable) {
                    throw Error.error(ErrorCode.X_42538);
                }

                isTriggerDeletable = true;
                break;

            case StatementTypes.UPDATE_WHERE :
                if (isTriggerUpdatable) {
                    throw Error.error(ErrorCode.X_42538);
                }

                isTriggerUpdatable = true;
                break;

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "View");
        }

        super.addTrigger(td, otherName);
    }

    void removeTrigger(TriggerDef td) {

        switch (td.operationType) {

            case StatementTypes.INSERT :
                isTriggerInsertable = false;
                break;

            case StatementTypes.DELETE_WHERE :
                isTriggerDeletable = false;
                break;

            case StatementTypes.UPDATE_WHERE :
                isTriggerUpdatable = false;
                break;

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "View");
        }

        super.removeTrigger(td);
    }

    /**
     * Throws if a trigger of this view can't be used with the new view.
     */
    private void checkTriggers(Session session, View newView) {

        for (int i = 0; i < triggerList.length; i++) {
            try {
                triggerList[i].checkTable(session, newView);
            } catch (HsqlException e) {
                throw Error.error(
                    e,
                    ErrorCode.X_42502,
                    triggerList[i].getName().getSchemaQualifiedStatementName()
                    + " (" + e.getMessage() + ')');
            }
        }
    }

    /**
     * Uses the new view, with a compiled query, instead of this one. The
     * objects that use this view must be valid with the columns of the new
     * view and must not be used by it, otherwise nothing is changed.
     */
    void replaceWith(Session session, View newView) {

        SchemaManager            schemaManager = database.schemaManager;
        OrderedHashSet<HsqlName> names         = new OrderedHashSet<>();

        schemaManager.getCascadingReferencesTo(tableName, names);
        names.add(tableName);

        OrderedHashSet<HsqlName> references = newView.getReferences();

        for (int i = 0; i < references.size(); i++) {
            if (names.contains(references.get(i))) {
                throw Error.error(
                    ErrorCode.X_42502,
                    references.get(i).getSchemaQualifiedStatementName());
            }
        }

        checkTriggers(session, newView);

        boolean done = false;

        try {
            setInSchema(newView);
            schemaManager.recompileDependentObjects(newView);

            done = true;
        } finally {
            if (!done) {
                newView.setInSchema(this);
                schemaManager.recompileDependentObjects(this);
            }
        }

        for (int i = 0; i < columnCount; i++) {
            HsqlName name  = getColumn(i).getName();
            int      index = newView.findColumn(name.name);

            if (index >= 0) {
                newView.getColumn(index).getName().comment = name.comment;
            }
        }

        database.getGranteeManager().updateColumns(newView);
    }

    /**
     * Sets the view in the schema in the place of this one, with its triggers.
     */
    private void setInSchema(View view) {

        SchemaManager schemaManager = database.schemaManager;

        schemaManager.setTable(schemaManager.getTableIndex(this), view);
        schemaManager.replaceReferences(this, view);

        view.triggerList         = triggerList;
        view.triggerLists        = triggerLists;
        view.isTriggerInsertable = isTriggerInsertable;
        view.isTriggerUpdatable  = isTriggerUpdatable;
        view.isTriggerDeletable  = isTriggerDeletable;

        for (int i = 0; i < triggerList.length; i++) {
            triggerList[i].setTable(view);
        }
    }

    /**
     * Overridden to disable SET TABLE READONLY DDL for View objects.
     */
    public void setDataReadOnly(boolean value) {
        throw Error.error(ErrorCode.X_28000);
    }

    public int getCheckOption() {
        return checkOption;
    }

    /**
     * Returns the query expression for the view.
     */
    public String getStatement() {
        return statement;
    }

    public void setStatement(String sql) {
        statement = sql;
    }

    public TableDerived newDerivedTable(
            Session session,
            CompileContext baseContext) {
        return newDerivedTable(session, baseContext, false);
    }

    /**
     * @param isChange true if the rows of the view are changed: the queries of
     *   all the views it is based on are then merged into one
     */
    TableDerived newDerivedTable(
            Session session,
            CompileContext baseContext,
            boolean isChange) {

        TableDerived td;
        ParserDQL    p = new ParserDQL(session, new Scanner(), baseContext);

        // signals the type of subquery table, if view
        p.compileContext.setCurrentSubquery(tableName);
        p.reset(session, statement);

        p.compileContext.isViewChange |= isChange;
        p.compileContext.isStored     = true;

        p.read();

        td = p.XreadViewSubqueryTable(this, false);

        return td;
    }
}
