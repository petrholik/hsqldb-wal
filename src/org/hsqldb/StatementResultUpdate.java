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
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;
import org.hsqldb.lib.ArrayUtil;
import org.hsqldb.lib.HsqlArrayList;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.navigator.RangeIterator;
import org.hsqldb.navigator.RowSetNavigatorData;
import org.hsqldb.navigator.RowSetNavigatorDataChange;
import org.hsqldb.persist.PersistentStore;
import org.hsqldb.result.Result;
import org.hsqldb.result.ResultConstants;
import org.hsqldb.result.ResultMetaData;
import org.hsqldb.rights.GrantConstants;
import org.hsqldb.rights.Grantee;
import org.hsqldb.rights.Right;
import org.hsqldb.types.Type;

/**
 * Implementation of Statement for updating result rows.<p>
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.4
 * @since 1.9.0
 */
public class StatementResultUpdate extends StatementDML {

    int    actionType;
    Type[] types;
    Result result;

    // the columns of the table or view that was read
    private int[] targetColumnMap;

    // the FILTER of the rights for the changed and for the new rows
    private RangeVariable filterRange;
    private Expression    rowFilter;
    private Expression    dataFilter;

    StatementResultUpdate() {

        super();

        routines   = Routine.emptyArray;
        subqueries = TableDerived.emptyArray;

        setCompileTimestamp(Long.MAX_VALUE);
    }

    public String describe(Session session) {
        return "";
    }

    public Result execute(Session session) {

        Result result;

        try {
            result = getResult(session);

            clearStructures(session);
        } catch (Throwable t) {
            clearStructures(session);

            result = Result.newErrorResult(t);
        }

        return result;
    }

    Result getResult(Session session) {

        session.getTransactionUTC();
        checkAccessRights(session);

        if (subqueries.length > 0) {
            materializeSubQueries(session);
        }

        Object[]        args = session.sessionContext.dynamicArguments;
        Row             row;
        PersistentStore store = baseTable.getRowStore(session);

        switch (actionType) {

            case ResultConstants.UPDATE_CURSOR : {
                row = getRow(session, args);

                if (row == null || row.isDeleted(session, store)) {
                    throw Error.error(ErrorCode.X_24521);
                }

                if (!isAccepted(session, rowFilter, row.getData())) {
                    throw Error.error(
                        ErrorCode.X_42501,
                        targetTable.getName().name);
                }

                RowSetNavigatorDataChange list =
                    session.sessionContext.getRowSetDataChange();
                Object[] data = (Object[]) ArrayUtil.duplicateArray(
                    row.getData());

                for (int i = 0; i < baseColumnMap.length; i++) {
                    if (types[i] == Type.SQL_ALL_TYPES) {
                        continue;
                    }

                    data[baseColumnMap[i]] = args[i];
                }

                list.addRow(
                    session,
                    row,
                    data,
                    baseTable.getColumnTypes(),
                    updateColumnMap);
                list.endMainDataSet();
                update(session, baseTable, list, null);

                return updateNavigator(session, list);
            }

            case ResultConstants.DELETE_CURSOR : {
                row = getRow(session, args);

                if (row == null || row.isDeleted(session, store)) {
                    throw Error.error(ErrorCode.X_24521);
                }

                if (!isAccepted(session, rowFilter, row.getData())) {
                    throw Error.error(
                        ErrorCode.X_42501,
                        targetTable.getName().name);
                }

                RowSetNavigatorDataChange list =
                    session.sessionContext.getRowSetDataChange();

                list.addRow(row);
                list.endMainDataSet();
                delete(session, baseTable, list, null);

                return updateNavigator(session, list);
            }

            case ResultConstants.INSERT_CURSOR : {
                Object[] data = baseTable.getNewRowData(session);

                for (int i = 0; i < baseColumnMap.length; i++) {
                    data[baseColumnMap[i]] = args[i];
                }

                return insertSingleRow(session, store, data);
            }

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "StatementResultUpdate");
        }
    }

    Result updateNavigator(Session session, RowSetNavigatorDataChange list) {

        HsqlArrayList<Object[]> updateList = new HsqlArrayList<>();

        list.beforeFirst();

        while (list.next()) {
            Row oldRow = list.getCurrentRow();
            Row newRow = list.getUpdatedRow();

            if (oldRow.getTable() != baseTable) {
                continue;
            }

            long     oldId         = oldRow.getId();
            Object[] oldResultData = result.getNavigator().getData(oldId);

            if (oldResultData == null) {
                continue;
            }

            Object[] newResultData;

            if (newRow == null) {
                newResultData = new Object[oldResultData.length];
                newResultData[result.metaData.getColumnCount() + ResultMetaData.SysOffsets.rowId] =
                    oldId;
                newResultData[result.metaData.getColumnCount() + ResultMetaData.SysOffsets.rowStatus] =
                    ResultMetaData.RowStatus.deleted;
                newResultData[result.metaData.getColumnCount() + ResultMetaData.SysOffsets.rowNum] =
                    oldResultData[result.metaData.getColumnCount() + ResultMetaData.SysOffsets.rowNum];
            } else {
                newResultData = (Object[]) ArrayUtil.duplicateArray(
                    oldResultData);

                ArrayUtil.projectRow(
                    newRow.getData(),
                    baseColumnMap,
                    newResultData);

                newResultData[result.metaData.getColumnCount() + ResultMetaData.SysOffsets.rowStatus] =
                    ResultMetaData.RowStatus.updated;

                long newId = newRow.getId();

                newResultData[result.metaData.getColumnCount() + ResultMetaData.SysOffsets.rowId] =
                    newId;

                if (!baseTable.isFileBased()) {
                    newResultData[result.metaData.getColumnCount() + ResultMetaData.SysOffsets.row] =
                        newRow;
                }
            }

            ((RowSetNavigatorData) result.getNavigator()).updateData(
                oldId,
                newResultData);
            updateList.add(newResultData);
        }

        Result updateResult;

        if (session.isNetwork) {
            RowSetNavigatorData updateNavigator = new RowSetNavigatorData(
                session,
                updateList);

            updateResult = Result.newDataResult(result.metaData);

            updateResult.setNavigator(updateNavigator);
        } else {
            updateResult = Result.updateOneResult;
        }

        return updateResult;
    }

    long getRowId(Object[] args) {

        int  columnCount = result.metaData.getColumnCount();
        int  rowIdPos    = columnCount + ResultMetaData.SysOffsets.rowId;
        long rowId       = (Long) args[rowIdPos];

        return rowId;
    }

    Object[] getData(long rowId) {
        return result.getNavigator().getData(rowId);
    }

    Row getRow(Session session, Object[] args) {

        int  columnCount = result.metaData.getColumnCount();
        long rowId       = getRowId(args);
        Row  row         = null;

        if (baseTable.isFileBased()) {
            PersistentStore store = baseTable.getRowStore(session);
            long            id    = rowId & 0x000000FF_FFFFFFFFL;

            row = (Row) store.get(id, false);
        } else {
            Object[] data = getData(rowId);

            if (data != null) {
                row = (Row) data[columnCount + ResultMetaData.SysOffsets.row];
            }
        }

        return row;
    }

    void setRowActionProperties(
            Session session,
            Result result,
            int action,
            StatementQuery statement,
            Type[] types) {

        QueryExpression qe = statement.queryExpression;

        this.result               = result;
        this.actionType           = action;
        this.targetTable          = qe.getTargetTable();
        this.targetColumnMap      = qe.getTargetTableColumnMap();
        this.baseTable            = qe.getBaseTable();
        this.types                = types;
        this.baseColumnMap        = qe.getBaseTableColumnMap();
        this.rangeVariables       = qe.getRangeVariables();
        this.targetRangeVariables = qe.getRangeVariables();

        if (action == ResultConstants.UPDATE_CURSOR) {
            setUpdateColumnMap();
        }

        subqueries = TableDerived.emptyArray;

        setTableNames();

        try {

            // adds the tables that are read by the FILTER of the right
            checkAccessRights(session);
        } catch (HsqlException e) {

            // thrown again when the statement is executed
        }

        // used for statement logging - needs improvements to list only the updated values
        this.sql               = statement.getSQL();
        this.parameterMetaData = qe.getMetaData();
    }

    private void setUpdateColumnMap() {

        boolean[] columnCheck = baseTable.getNewColumnCheckList();

        for (int i = 0; i < baseColumnMap.length; i++) {
            if (types[i] != Type.SQL_ALL_TYPES) {
                columnCheck[baseColumnMap[i]] = true;
            }
        }

        updateColumnMap = ArrayUtil.booleanArrayToIntIndexes(columnCheck);
    }

    /**
     * The tables of the foreign keys and triggers are locked as well, as for
     * the other statements that change a table.
     */
    private void setTableNames() {

        OrderedHashSet<HsqlName> set = new OrderedHashSet<>();

        collectTableNamesForWrite(set);

        writeTableNames = new HsqlName[set.size()];

        set.toArray(writeTableNames);
        set.clear();
        collectTableNamesForRead(set);
        set.removeAll(writeTableNames);

        readTableNames = new HsqlName[set.size()];

        set.toArray(readTableNames);
    }

    int getChangeType() {

        switch (actionType) {

            case ResultConstants.UPDATE_CURSOR :
                return StatementTypes.UPDATE_WHERE;

            case ResultConstants.DELETE_CURSOR :
                return StatementTypes.DELETE_WHERE;

            case ResultConstants.INSERT_CURSOR :
                return StatementTypes.INSERT;

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "StatementResultUpdate");
        }
    }

    /**
     * A row can be changed with the right of the statement that does the same,
     * on the table or view that was read.
     */
    void checkAccessRights(Session session) {

        subqueries         = TableDerived.emptyArray;
        rangeIteratorCount = 1;
        rowFilter          = null;
        dataFilter         = null;

        if (!baseTable.isTemp()) {
            baseTable.checkDataReadOnly();
            session.checkReadWrite();
        }

        if (session.isAdmin()) {
            return;
        }

        Grantee grantee = session.getGrantee();
        Right   right;

        filterRange = targetTable.getDefaultRanges()[0];

        if (targetTable != baseTable) {
            filterRange = new RangeVariable(targetTable, 0);

            filterRange.setMerged(
                targetTable.getQueryExpression().getMainSelect());

            rangeIteratorCount = filterRange.getRowRange().rangePosition + 1;
        }

        Expression selectFilter = getSelectFilter(session);

        switch (actionType) {

            case ResultConstants.UPDATE_CURSOR : {
                right = grantee.checkUpdate(targetTable, getColumnCheckList());
                dataFilter = getFilter(
                    session,
                    right,
                    GrantConstants.UPDATE,
                    getColumnCheckList(),
                    filterRange);
                rowFilter = ExpressionLogical.andExpressions(
                    selectFilter,
                    dataFilter);
                break;
            }

            case ResultConstants.DELETE_CURSOR : {
                right = grantee.checkDelete(targetTable);
                rowFilter = ExpressionLogical.andExpressions(
                    selectFilter,
                    getFilter(
                        session,
                        right,
                        GrantConstants.DELETE,
                        null,
                        filterRange));
                break;
            }

            case ResultConstants.INSERT_CURSOR : {
                right = grantee.checkInsert(targetTable, getColumnCheckList());
                dataFilter = getFilter(
                    session,
                    right,
                    GrantConstants.INSERT,
                    getColumnCheckList(),
                    filterRange);
                break;
            }
        }

        if (dataFilter == null) {
            dataFilter = selectFilter;
        }
    }

    /** the FILTER for the columns that were read, or null */
    private Expression getSelectFilter(Session session) {

        Grantee grantee = session.getGrantee();

        if (!grantee.isAccessible(
                targetTable.getName(),
                GrantConstants.SELECT)) {
            return null;
        }

        boolean[] columnCheck = targetTable.getNewColumnCheckList();

        for (int i = 0; i < targetColumnMap.length; i++) {
            if (targetColumnMap[i] != -1) {
                columnCheck[targetColumnMap[i]] = true;
            }
        }

        return getFilter(
            session,
            grantee.checkSelect(targetTable, columnCheck),
            GrantConstants.SELECT,
            columnCheck,
            filterRange);
    }

    private boolean[] getColumnCheckList() {

        boolean[] columnCheck = targetTable.getNewColumnCheckList();

        for (int i = 0; i < targetColumnMap.length; i++) {
            if (targetColumnMap[i] != -1 && types[i] != Type.SQL_ALL_TYPES) {
                columnCheck[targetColumnMap[i]] = true;
            }
        }

        return columnCheck;
    }

    private boolean isAccepted(
            Session session,
            Expression filter,
            Object[] data) {

        if (filter == null) {
            return true;
        }

        RangeIterator it = session.sessionContext.getCheckIterator(
            filterRange.getRowRange());

        it.setCurrent(data);

        return filter.testCondition(session);
    }

    void checkRowFilter(Session session, Object[] data, boolean isInsert) {

        if (!isAccepted(session, dataFilter, data)) {
            throw Error.error(ErrorCode.X_44000);
        }
    }
}
