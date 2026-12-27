/* Copyright (c) 2001-2026, The HSQL Development Group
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

import java.util.Locale;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.HsqlNameManager.SimpleName;
import org.hsqldb.ParserDQL.CompileContext;
import org.hsqldb.RangeVariable.RangeIteratorRight;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.index.Index;
import org.hsqldb.lib.ArrayListIdentity;
import org.hsqldb.lib.ArrayUtil;
import org.hsqldb.lib.HashSet;
import org.hsqldb.lib.HsqlArrayList;
import org.hsqldb.lib.IntValueHashMap;
import org.hsqldb.lib.Iterator;
import org.hsqldb.lib.List;
import org.hsqldb.lib.OrderedHashMap;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.lib.OrderedIntHashSet;
import org.hsqldb.lib.Set;
import org.hsqldb.map.ValuePool;
import org.hsqldb.navigator.RangeIterator;
import org.hsqldb.navigator.RowSetNavigatorData;
import org.hsqldb.navigator.RowSetNavigatorDataTable;
import org.hsqldb.persist.PersistentStore;
import org.hsqldb.result.Result;
import org.hsqldb.result.ResultMetaData;
import org.hsqldb.result.ResultProperties;
import org.hsqldb.types.Type;
import org.hsqldb.types.Types;

/**
 * Implementation of an SQL query specification, including SELECT.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 *
 * @version 2.7.5
 * @since 1.9.0
 */
public class QuerySpecification extends QueryExpression {

    //
    public int                           resultRangePosition;
    public boolean                       isDistinctSelect;
    public boolean                       isAggregated;
    public boolean                       isGrouped;
    public boolean                       isGroupingSets;
    private int                          groupedColumnError;
    boolean                              isDistinctGroups;
    public boolean                       isOrderSensitive;
    public boolean                       isSimpleDistinct;
    RangeVariable[]                      rangeVariables;
    private HsqlArrayList<RangeVariable> rangeVariableList;
    int                                  startInnerRange = -1;
    int                                  endInnerRange   = -1;
    Expression                           queryCondition;
    Expression                           checkQueryCondition;
    Expression[]                         exprColumns;
    HsqlArrayList<Expression>            exprColumnList;

    /** all columns, when there is only a table or a joined table */
    ExpressionColumn joinedTableColumns;

    // number of columns of a joined table without the additional ones
    private int joinedColumnCount;
    GroupSet                             groupSet;
    private int                          groupByColumnCount;    // (0 or more)
    private int                          keyedColumnCount;    // at the end of the group columns
    private int                          havingColumnCount;     // (0 or 1)
    public int                           indexLimitVisible;
    private int                          indexLimitRowId;
    private int                          indexStartHaving;
    public int                           indexStartOrderBy;
    public int                           indexStartAggregates;
    private int                          indexLimitExpressions;
    public int                           indexLimitData;
    private boolean                      isSimpleCount;
    private boolean                      isSingleMemoryTable;
    private boolean                      hasSubqueryColumn;

    //
    public boolean isUniqueResultRows;

    //
    Type[] resultColumnTypes;

    //
    private ArrayListIdentity<Expression> aggregateList;

    //
    private ArrayListIdentity<Expression> resolvedSubqueryExpressions = null;

    //
    private boolean[] aggregateCheck;

    //
    private OrderedHashSet<Expression> tempSet = new OrderedHashSet<>();

    //
    int[]         columnMap;
    private Table baseTable;

    // the table or view of an updatable query before it is merged
    private int[] targetColumnMap;
    private Table targetTable;

    //
    public Index groupIndex;

    //

    //
    QuerySpecification(
            Session session,
            Table table,
            CompileContext compileContext,
            boolean isValueList) {

        this(compileContext);

        this.isValueList = isValueList;

        RangeVariable range = new RangeVariable(
            table,
            null,
            null,
            null,
            compileContext);

        range.addTableColumns(exprColumnList, 0, null);

        indexLimitVisible = exprColumnList.size();

        addRangeVariable(session, range);

        sortAndSlice    = SortAndSlice.noSort;
        isBaseMergeable = true;
        isMergeable     = true;
        isTable         = true;
    }

    QuerySpecification(CompileContext compileContext) {

        super(compileContext);

        resultRangePosition = compileContext.getNextResultRangeVarIndex();
        rangeVariableList   = new HsqlArrayList<>();
        exprColumnList      = new HsqlArrayList<>();
        sortAndSlice        = SortAndSlice.noSort;
        isBaseMergeable     = true;
        isMergeable         = true;
    }

    void addRangeVariable(Session session, RangeVariable rangeVar) {
        rangeVariableList.add(rangeVar);
    }

    public TableDerived getValueListTable() {

        if (isValueList) {
            RangeVariable range = null;

            if (rangeVariables == null) {
                if (rangeVariableList.size() == 1) {
                    range = rangeVariableList.get(0);
                }
            } else if (rangeVariables.length == 1) {
                range = rangeVariables[0];
            }

            if (range != null) {
                return (TableDerived) range.getTable();
            }
        }

        return null;
    }

    public RangeVariable[] getRangeVariables() {
        return rangeVariables;
    }

    public int getCurrentRangeVariableCount() {
        return rangeVariableList.size();
    }

    // range variable sub queries are resolved fully
    private void resolveRangeVariables(
            Session session,
            RangeGroup[] rangeGroups) {

        if (rangeVariables == null
                || rangeVariables.length < rangeVariableList.size()) {
            rangeVariables = new RangeVariable[rangeVariableList.size()];

            rangeVariableList.toArray(rangeVariables);
        }

        for (int i = 0; i < rangeVariables.length; i++) {
            RangeGroup rangeGroup;

            if (rangeVariables[i].isLateral) {
                RangeVariable[] rangeVars =
                    (RangeVariable[]) ArrayUtil.resizeArray(
                        rangeVariables,
                        i);

                rangeGroup = new RangeGroupSimple(rangeVars, this);
            } else if (rangeGroups == RangeGroup.emptyArray) {
                rangeGroup = RangeGroup.emptyGroup;
            } else {
                rangeGroup = new RangeGroupSimple(
                    RangeVariable.emptyArray,
                    this);
            }

            rangeVariables[i].resolveRangeTable(
                session,
                rangeGroup,
                rangeGroups);
        }
    }

    void addSelectColumnExpression(Expression e) {

        if (e.getType() == OpTypes.ROW) {
            throw Error.error(ErrorCode.X_42564);
        }

        if (indexLimitVisible > 0) {
            if (e.opType == OpTypes.MULTICOLUMN) {
                if (((ExpressionColumn) e).getTableName() == null) {
                    throw Error.error(ErrorCode.X_42578);
                }
            }

            Expression first = exprColumnList.get(0);

            if (first.opType == OpTypes.MULTICOLUMN
                    && ((ExpressionColumn) first).getTableName() == null) {
                throw Error.error(ErrorCode.X_42578);
            }
        }

        exprColumnList.add(e);

        indexLimitVisible++;
    }

    void addQueryCondition(Expression e) {
        queryCondition = e;
    }

    void setDistinctSelect() {
        isDistinctSelect = true;
    }

    void setDistinctGroups() {
        isDistinctGroups = true;
    }

    void addGroupingSets(Expression[] groupingExpressions) {
        groupSet = new GroupSet(groupingExpressions, isDistinctGroups);
    }

    /**
     * fully resolve all group by columns
     * add each group by expression to exprColumnList
     */
    void resolveColumnReferencesInGroupingSets(
            Session session,
            RangeGroup[] rangeGroups) {

        if (groupSet == null) {
            return;
        }

        Expression[] groupExpressions = groupSet.groupExpressions;

        for (int i = 0; i < groupExpressions.length; i++) {
            Expression e = groupExpressions[i];

            tempSet.clear();
            e.resolveColumnReferences(
                session,
                this,
                rangeVariables.length,
                rangeGroups,
                tempSet,
                false);

            if (!tempSet.isEmpty()) {
                if (session.database.sqlEnforceRefs) {
                    ExpressionColumn.checkColumnsResolved(tempSet);
                    continue;
                }

                // when a column reference does not resolve to range variables,
                // resolve to aliases in select list
                // this is non-standard and probably should be allowed only
                // for basic group by lists
                Expression resolved = e.replaceAliasInOrderBy(
                    session,
                    exprColumnList,
                    indexLimitVisible);

                if (resolved != e) {
                    groupExpressions[i] = resolved;
                }

                tempSet.clear();
                resolved.resolveColumnReferences(
                    session,
                    this,
                    rangeVariables.length,
                    RangeGroup.emptyArray,
                    tempSet,
                    false);
                ExpressionColumn.checkColumnsResolved(tempSet);
            }
        }

        tempSet.clear();
        collectGroupingColumns(groupExpressions, tempSet);
        replaceGroupingCollations(groupExpressions, tempSet);
        tempSet.clear();
        addGroupingExpressions(groupExpressions, tempSet);

        Iterator<Expression> it = tempSet.iterator();

        while (it.hasNext()) {
            Expression e = it.next();

            if (e.getType() == OpTypes.ROW) {
                throw Error.error(ErrorCode.X_42564);
            }

            e.resultTableColumnIndex = indexLimitVisible + groupByColumnCount;    //

            exprColumnList.add(e.resultTableColumnIndex, e);

            groupByColumnCount++;
        }

        groupSet.process();

        // GROUP BY () is a single group, also when there are no rows
        if (groupSet.nullSets > 0 && !isGrouped) {
            isGrouped      = true;
            isGroupingSets = true;
        }
    }

    /**
     * collect all expressions in an extended group by expression
     * set the flags for grouping set and group by
     */
    void addGroupingExpressions(
            Expression[] nodes,
            OrderedHashSet<Expression> set) {

        for (int i = 0; i < nodes.length; i++) {
            Expression e = nodes[i];

            if (e.groupingType != OpTypes.NONE) {
                isGroupingSets = true;
            }

            if (e.opType == OpTypes.ROW || e.opType == OpTypes.VALUELIST) {
                for (int j = 0; j < e.nodes.length; j++) {
                    addGroupingExpressions(e.nodes, set);
                }
            } else {
                if (e.opType == OpTypes.NONE) {
                    continue;
                }

                nodes[i]  = set.getOrAdd(e);
                isGrouped = true;
            }
        }
    }

    /**
     * Collects the grouping columns without a COLLATE clause.
     */
    private static void collectGroupingColumns(
            Expression[] nodes,
            OrderedHashSet<Expression> set) {

        for (int i = 0; i < nodes.length; i++) {
            Expression e = nodes[i];

            if (e.opType == OpTypes.ROW || e.opType == OpTypes.VALUELIST) {
                collectGroupingColumns(e.nodes, set);
            } else if (e.opType != OpTypes.COLLATE) {
                set.add(e);
            }
        }
    }

    /**
     * The COLLATE clause of a grouping column is used for comparing the rows
     * and the column can be used without the clause in the select list. If the
     * same column is also grouped without the clause or with another one, the
     * two are different expressions.
     */
    private static void replaceGroupingCollations(
            Expression[] nodes,
            OrderedHashSet<Expression> set) {

        for (int i = 0; i < nodes.length; i++) {
            Expression e = nodes[i];

            if (e.opType == OpTypes.ROW || e.opType == OpTypes.VALUELIST) {
                replaceGroupingCollations(e.nodes, set);
            } else if (e.opType == OpTypes.COLLATE) {
                Expression column = e.getLeftNode();
                Expression first  = set.getOrAdd(column);

                if (first == column) {
                    column.collation = e.collation;
                }

                if (first.collation == e.collation) {
                    nodes[i] = first;
                }
            }
        }
    }

    void addHavingExpression(Expression e) {
        exprColumnList.add(e);

        havingColumnCount = 1;
    }

    void addSortAndSlice(SortAndSlice sortAndSlice) {
        this.sortAndSlice = sortAndSlice;
    }

    public void resolveReferences(Session session, RangeGroup[] rangeGroups) {

        if (isReferencesResolved) {
            return;
        }


        resolveRangeVariables(session, rangeGroups);
        resolveColumnReferencesForAsterisk();

        if (isJoinedTable) {
            addJoinedColumns();
        }

        // must be after asterisk expansion
        resolveColumnReferencesInGroupingSets(session, rangeGroups);
        setColumnIndexes();
        resolveColumnReferences(session, rangeGroups);
        addKeyedColumns();
        finaliseColumns();
        setReferenceableColumns();

        unresolvedExpressions = Expression.resolveColumnSet(
            session,
            RangeVariable.emptyArray,
            rangeGroups,
            unresolvedExpressions);
        unionColumnTypes     = new Type[indexLimitVisible];
        isReferencesResolved = true;
    }

    public boolean areColumnsResolved() {
        return super.areColumnsResolved();
    }

    public void resolveTypes(Session session) {

        if (isResolved) {
            return;
        }

        resolveTypesPartOne(session);
        resolveTypesPartTwo(session);
        resolveTypesPartThree(session);
        ArrayUtil.copyArray(
            resultTable.colTypes,
            unionColumnTypes,
            unionColumnTypes.length);
    }

    void resolveTypesPartOne(Session session) {

        if (isPartOneResolved) {
            return;
        }

        resolveExpressionTypes(session);
        resolveAggregates();

        for (int i = 0; i < unionColumnTypes.length; i++) {
            unionColumnTypes[i] = Type.getAggregateType(
                unionColumnTypes[i],
                exprColumns[i].getDataType());
        }

        isPartOneResolved = true;
    }

    /**
     * additional resolution for union
     */
    void resolveTypesPartTwoRecursive(Session session) {

        for (int i = 0; i < unionColumnTypes.length; i++) {
            setColumnType(session, i, unionColumnTypes[i]);
        }

        setResultColumnTypes();
        createResultMetaData(session);
        createTable(session);
    }

    void resolveTypesPartTwo(Session session) {

        if (isPartTwoResolved) {
            return;
        }

        resolveGroups();
        resolveGroupingSets();
        checkGroupedColumns(session);

        for (int i = 0; i < unionColumnTypes.length; i++) {
            Type type = unionColumnTypes[i];

            if (type == null) {
                if (session.database.sqlEnforceTypes) {
                    throw Error.error(ErrorCode.X_42567);
                }

                type                = Type.SQL_VARCHAR_DEFAULT;
                unionColumnTypes[i] = type;
            }

            setColumnType(session, i, type);

            if (exprColumns[i].dataType.isArrayType()
                    && exprColumns[i].dataType.collectionBaseType() == null) {
                throw Error.error(ErrorCode.X_42567);
            }
        }

        for (int i = indexLimitVisible; i < indexStartHaving; i++) {
            if (exprColumns[i].dataType == null) {
                throw Error.error(ErrorCode.X_42567);
            }
        }

        checkLobUsage();
        setMergeability();
        setUpdatability(session);
        setResultColumnTypes();
        createResultMetaData(session);
        createTable(session);
        mergeQuery(session);

        isPartTwoResolved = true;
    }

    /**
     * Sets the type of a column to the type of the column of the UNION. The
     * value of an expression is calculated with its own type, then converted.
     */
    private void setColumnType(Session session, int index, Type type) {

        Expression e = exprColumns[index];

        if (e.dataType == null
                || e.opType == OpTypes.COLUMN
                || e.opType == OpTypes.COALESCE
                || e.opType == OpTypes.VALUE && !type.isLobType()
                || e.dataType.equals(type)) {
            e.setDataType(session, type);
        } else {
            exprColumns[index] = ExpressionOp.getConvertExpression(
                session,
                e,
                type);
            exprColumns[index].alias = e.getSimpleName();
        }
    }

    void resolveTypesPartThree(Session session) {

        if (isResolved) {
            return;
        }

        sortAndSlice.setSortIndex(this);
        setRangeVariableConditions(session);
        setDistinctConditions(session);
        setAggregateConditions(session);
        sortAndSlice.setSortRange(this);

        for (int i = 0; i < rangeVariables.length; i++) {
            rangeVariables[i].resolveRangeTableTypes(session, rangeVariables);
        }

        setResultNullability();

        rangeVariableList = null;
        tempSet           = null;
        compileContext    = null;
        isResolved        = true;
    }

    public void addExtraConditions(Expression e) {

        if (isAggregated || isGrouped) {
            return;
        }

        queryCondition = ExpressionLogical.andExpressions(queryCondition, e);
    }

    /**
     * Resolves all column expressions in the GROUP BY clause and beyond.
     * Replaces any alias column expression in the ORDER BY clause
     * with the actual select column expression.
     */
    private void resolveColumnReferences(
            Session session,
            RangeGroup[] rangeGroups) {

        if (isDistinctSelect || isGrouped) {
            acceptsSequences = false;
        }

        // these are refused later
        int groupByAggregates = isAggregated
                                ? aggregateList.size()
                                : 0;

        for (int i = 0; i < rangeVariables.length; i++) {
            Expression e = rangeVariables[i].getJoinCondition();

            if (e == null) {
                continue;
            }

            resolveColumnReferencesAndAllocate(
                session,
                e,
                i + 1,
                rangeGroups,
                false);
        }

        resolveColumnReferencesAndAllocate(
            session,
            queryCondition,
            rangeVariables.length,
            rangeGroups,
            false);

        // conditions are evaluated before the rows are grouped
        if (isAggregated && aggregateList.size() > groupByAggregates) {
            throw Error.error(
                ErrorCode.X_42574,
                aggregateList.get(groupByAggregates).getSQL());
        }

        if (resolvedSubqueryExpressions != null) {

            // subqueries in conditions not to be converted to SIMPLE_COLUMN
            resolvedSubqueryExpressions.setSize(0);
        }

        for (int i = 0; i < indexLimitVisible; i++) {
            Expression e = exprColumnList.get(i);

            resolveColumnReferencesAndAllocate(
                session,
                e,
                rangeVariables.length,
                rangeGroups,
                acceptsSequences);

            if (!isGrouped && !isDistinctSelect) {
                List<TableDerived> list = e.collectAllSubqueries(null);

                if (list != null) {
                    hasSubqueryColumn = true;
                }

                List<Expression> set = e.collectAllExpressions(
                    null,
                    OpTypes.sequenceExpressionSet,
                    OpTypes.subqueryAggregateExpressionSet);

                if (set != null) {
                    isOrderSensitive = true;
                    isMergeable      = false;
                    isBaseMergeable  = false;
                }
            }
        }

        for (int i = indexStartHaving; i < indexStartOrderBy; i++) {
            Expression e = exprColumnList.get(i);

            resolveColumnReferencesAndAllocate(
                session,
                e,
                rangeVariables.length,
                rangeGroups,
                false);
        }

        resolveColumnReferencesInOrderBy(session, rangeGroups, sortAndSlice);
    }

    void resolveColumnReferencesInOrderBy(
            Session session,
            RangeGroup[] rangeGroups,
            SortAndSlice sortAndSlice) {

        // replace the aliases with expressions
        // replace column names with expressions and resolve the table columns
        int orderCount = sortAndSlice.getOrderLength();

        for (int i = 0; i < orderCount; i++) {
            ExpressionOrderBy e = (ExpressionOrderBy) sortAndSlice.exprList.get(
                i);

            replaceColumnIndexInOrderBy(e);

            if (e.getLeftNode().resultTableColumnIndex != -1) {
                continue;
            }

            if (sortAndSlice.sortUnion) {
                if (e.getLeftNode().getType() != OpTypes.COLUMN) {
                    throw Error.error(ErrorCode.X_42576);
                }
            }

            e.replaceAliasInOrderBy(session, exprColumnList, indexLimitVisible);
            resolveColumnReferencesAndAllocate(
                session,
                e,
                rangeVariables.length,
                rangeGroups,
                false);

            if (isDistinctSelect) {
                replaceCollatedInOrderBy(e);
            }
        }

        unresolvedExpressions = sortAndSlice.resolveLimitReferences(
            session,
            this,
            rangeGroups,
            unresolvedExpressions);

        sortAndSlice.prepare(indexStartOrderBy);
    }

    /**
     * The value of a distinct column with a COLLATE clause is also accepted
     * without the clause and refers to the column.
     */
    private void replaceCollatedInOrderBy(Expression orderBy) {

        Expression e     = orderBy.getLeftNode();
        Expression match = null;

        for (int i = 0; i < indexLimitVisible; i++) {
            Expression column = exprColumnList.get(i);

            if (column.equals(e)) {
                return;
            }

            if (match == null
                    && column.getType() == OpTypes.COLLATE
                    && column.getLeftNode().equals(e)) {
                match = column;
            }
        }

        if (match != null) {
            orderBy.setLeftNode(match);
        }
    }

    private boolean resolveColumnReferences(
            Session session,
            Expression e,
            int rangeCount,
            boolean withSequences) {

        if (e == null) {
            return true;
        }

        int oldSize = unresolvedExpressions == null
                      ? 0
                      : unresolvedExpressions.size();

        unresolvedExpressions = e.resolveColumnReferences(
            session,
            this,
            rangeCount,
            RangeGroup.emptyArray,
            unresolvedExpressions,
            withSequences);

        int newSize = unresolvedExpressions == null
                      ? 0
                      : unresolvedExpressions.size();

        return oldSize == newSize;
    }

    /**
     * Adds the columns joined with USING or NATURAL JOIN of each table to the
     * columns of a joined table in parentheses. They can be selected with the
     * name of the table and are different from each other in an outer join.
     */
    private void addJoinedColumns() {

        joinedColumnCount = indexLimitVisible;

        for (int i = 0; i < joinedColumnCount; i++) {
            Expression e = exprColumnList.get(i);

            if (e.opType == OpTypes.COALESCE) {
                for (int j = 0; j < e.nodes.length; j++) {
                    addJoinedColumn(
                        e.nodes[j].getRangeVariable(),
                        e.nodes[j].getColumnIndex());
                }
            }
        }

        // those of the joined tables inside this one
        for (int i = 0; i < rangeVariables.length; i++) {
            RangeVariable range = rangeVariables[i];

            if (range.hasTableAlias()) {
                continue;
            }

            for (int j = range.getVisibleColumnCount();
                    j < range.rangeTable.getColumnCount(); j++) {
                addJoinedColumn(range, j);
            }
        }
    }

    private void addJoinedColumn(RangeVariable range, int index) {
        exprColumnList.add(
            indexLimitVisible++,
            new ExpressionColumn(range, index));
    }

    /**
     * Returns the number of the columns that are selected by an asterisk.
     */
    int getVisibleColumnCount() {
        return isJoinedTable
               ? joinedColumnCount
               : indexLimitVisible;
    }

    private void resolveColumnReferencesForAsterisk() {

        for (int pos = 0; pos < indexLimitVisible; ) {
            Expression e = exprColumnList.get(pos);

            if (e.getType() == OpTypes.MULTICOLUMN) {
                exprColumnList.remove(pos);

                String tablename = ((ExpressionColumn) e).getTableName();

                if (tablename == null) {
                    addAllJoinedColumns(e);
                } else {
                    boolean resolved = false;

                    for (int i = 0; i < rangeVariables.length; i++) {
                        RangeVariable range =
                            rangeVariables[i].getRangeForTableName(
                                tablename);

                        if (range != null) {
                            rangeVariables[i].addTableColumns(range, e);

                            resolved = true;
                            break;
                        }
                    }

                    if (!resolved) {
                        throw Error.error(ErrorCode.X_42501, tablename);
                    }
                }

                for (int i = 0; i < e.nodes.length; i++) {
                    exprColumnList.add(pos, e.nodes[i]);

                    pos++;
                }

                indexLimitVisible += e.nodes.length - 1;
            } else {
                pos++;
            }
        }
    }

    private void resolveColumnReferencesAndAllocate(
            Session session,
            Expression expression,
            int rangeCount,
            RangeGroup[] rangeGroups,
            boolean withSequences) {

        if (expression == null) {
            return;
        }

        List<Expression> list = expression.resolveColumnReferences(
            session,
            this,
            rangeCount,
            rangeGroups,
            null,
            withSequences);

        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                Expression e        = list.get(i);
                boolean    resolved = true;

                if (e.isSelfAggregate()) {
                    List<Expression> colList = null;

                    for (int j = 0; j < e.nodes.length; j++) {
                        colList = e.nodes[j].resolveColumnReferences(
                            session,
                            this,
                            rangeCount,
                            rangeGroups,
                            colList,
                            false);
                    }

                    if (colList != null) {
                        if (unresolvedExpressions == null) {
                            unresolvedExpressions = new ArrayListIdentity<>();
                        }

                        unresolvedExpressions.addAll(colList);
                        continue;
                    }

                    resolved = !isAggregateOfOuterQuery(e, rangeGroups);
                } else {
                    resolved = resolveColumnReferences(
                        session,
                        e,
                        rangeCount,
                        withSequences);
                }

                if (resolved) {
                    if (e.isSelfAggregate()) {
                        addAggregateToList(expression, e);
                    }

                    if (resolvedSubqueryExpressions == null) {
                        resolvedSubqueryExpressions =
                            new ArrayListIdentity<Expression>();
                    }

                    resolvedSubqueryExpressions.add(e);
                } else {
                    if (unresolvedExpressions == null) {
                        unresolvedExpressions = new ArrayListIdentity<>();
                    }

                    unresolvedExpressions.add(e);
                }
            }
        }
    }

    /**
     * An aggregate belongs to the innermost query with a table that has a
     * column in the arguments. The other columns can be those of outer queries.
     * Without any columns, it belongs to the query where it is used.
     */
    private boolean isAggregateOfOuterQuery(
            Expression e,
            RangeGroup[] rangeGroups) {

        if (e.collectRangeVariables(rangeVariables, null) != null) {
            return false;
        }

        for (int i = 0; i < rangeGroups.length; i++) {
            if (!rangeGroups[i].isVariable()
                    && e.collectRangeVariables(
                        rangeGroups[i].getRangeVariables(),
                        null) != null) {
                return true;
            }
        }

        return false;
    }

    private void addAggregateToList(Expression parent, Expression e) {

        if (aggregateList == null) {
            aggregateList = new ArrayListIdentity<>();
        }

        aggregateList.add(e);

        isAggregated = true;

        parent.setAggregate();
        e.setCorrelatedReferences(this);
    }

    public Expression getEquiJoinExpressions(
            OrderedHashSet<String> nameSet,
            RangeVariable rightRange,
            boolean fullList) {

        HashSet<String>        set             = new HashSet<>();
        Expression             result          = null;
        OrderedHashSet<String> joinColumnNames = new OrderedHashSet<>();

        for (int i = rangeVariableList.size() - 1; i >= 0; i--) {
            RangeVariable range = rangeVariableList.get(i);
            int           count = range.getVisibleColumnCount();

            for (int j = 0; j < count; j++) {
                String  name         = range.getColumnAlias(j).name;
                boolean columnInList = nameSet.contains(name);
                boolean namedJoin = range.namedJoinColumns != null
                                    && range.namedJoinColumns.contains(name);
                boolean repeated     = !namedJoin && !set.add(name);

                if (repeated && (!fullList || columnInList)) {
                    throw Error.error(ErrorCode.X_42578, name);
                }

                if (!columnInList) {
                    continue;
                }

                joinColumnNames.add(name);

                // the names may be those of a column list after the table
                int        rightPosition = rightRange.findColumn(name);
                Expression e = new ExpressionLogical(
                    range,
                    j,
                    rightRange,
                    rightPosition);
                ExpressionColumn col = range.getColumnExpression(name);

                if (col == null) {
                    col = new ExpressionColumn(
                        new Expression[]{ e.getLeftNode(), e.getRightNode() },
                        name);

                    range.addNamedJoinColumnExpression(name, col, j);

                    result = ExpressionLogical.andExpressions(result, e);

                    rightRange.addNamedJoinColumnExpression(
                        name,
                        col,
                        rightPosition);
                } else if (rightRange.getColumnExpression(name) == null
                           && (!range.isLeftJoin || range.isRightJoin)) {
                    if (range.isLeftJoin && range.isRightJoin) {

                        // the value of the tables on the left only, the column
                        // of the right table is added to the other list below
                        e = new ExpressionLogical(
                            new ExpressionColumn(col.nodes, name),
                            e.getRightNode());
                    }

                    col.nodes = (Expression[]) ArrayUtil.resizeArray(
                        col.nodes,
                        col.nodes.length + 1);
                    col.nodes[col.nodes.length - 1] = e.getRightNode();
                    result = ExpressionLogical.andExpressions(result, e);

                    rightRange.addNamedJoinColumnExpression(
                        name,
                        col,
                        rightPosition);
                }
            }

            if (!range.isJoin) {
                break;
            }
        }

        if (fullList && !joinColumnNames.containsAll(nameSet)) {
            throw Error.error(ErrorCode.X_42501);
        }

        rightRange.addNamedJoinColumns(joinColumnNames);

        return result;
    }

    private void addAllJoinedColumns(Expression e) {

        HsqlArrayList<Expression> list = new HsqlArrayList<>();

        for (int i = 0; i < rangeVariables.length; i++) {
            rangeVariables[i].addTableColumns(list);
        }

        Expression[] nodes = new Expression[list.size()];

        list.toArray(nodes);

        e.nodes = nodes;
    }

    private void setColumnIndexes() {

        for (int i = 0; i < indexLimitVisible; i++) {
            Expression e = exprColumnList.get(i);

            e.resultTableColumnIndex = i;
        }

        indexLimitRowId      = indexLimitVisible;
        indexStartHaving     = indexLimitRowId + groupByColumnCount;
        indexStartOrderBy    = indexStartHaving + havingColumnCount;
        indexStartAggregates = indexStartOrderBy
                               + sortAndSlice.getOrderLength();
        indexLimitData       = indexLimitExpressions = indexStartAggregates;
    }

    private void finaliseColumns() {

        exprColumns = new Expression[indexLimitExpressions];

        exprColumnList.toArray(exprColumns);

        exprColumnList = null;

        if (sortAndSlice.hasOrder()) {
            for (int i = 0; i < sortAndSlice.getOrderLength(); i++) {
                exprColumns[indexStartOrderBy + i] = sortAndSlice.exprList.get(
                    i);
            }
        }
    }

    private int replaceColumnIndexInOrderBy(Expression orderBy) {

        Expression e = orderBy.getLeftNode();

        if (e.getType() != OpTypes.VALUE) {
            return -1;
        }

        Type type = e.getDataType();

        if (type != null && type.typeCode == Types.SQL_INTEGER) {
            int i = ((Integer) e.getValue(null)).intValue();

            if (0 < i && i <= indexLimitVisible) {
                orderBy.setLeftNode(exprColumnList.get(i - 1));

                return i;
            }
        }

        throw Error.error(ErrorCode.X_42576);
    }

    OrderedHashSet<RangeVariable> collectRangeVariables(
            RangeVariable[] rangeVars,
            OrderedHashSet<RangeVariable> set) {

        // includes the aggregates, which are at the end
        for (int i = 0; i < exprColumns.length; i++) {
            if (exprColumns[i] != null) {
                set = exprColumns[i].collectRangeVariables(rangeVars, set);
            }
        }

        if (queryCondition != null) {
            set = queryCondition.collectRangeVariables(rangeVars, set);
        }

        if (sortAndSlice.hasLimit()) {
            set = sortAndSlice.limitCondition.collectRangeVariables(
                rangeVars,
                set);
        }

        for (int i = 0; i < rangeVariables.length; i++) {
            set = rangeVariables[i].collectRangeVariables(rangeVars, set);
        }

        return set;
    }

    OrderedHashSet<RangeVariable> collectRangeVariables(
            OrderedHashSet<RangeVariable> set) {

        for (int i = 0; i < exprColumns.length; i++) {
            if (exprColumns[i] != null) {
                set = exprColumns[i].collectRangeVariables(set);
            }
        }

        if (queryCondition != null) {
            set = queryCondition.collectRangeVariables(set);
        }

        if (sortAndSlice.hasLimit()) {
            set = sortAndSlice.limitCondition.collectRangeVariables(set);
        }

        return set;
    }

    /**
     * Sets the types of all the expressions used in this SELECT list.
     */
    public void resolveExpressionTypes(Session session) {

        Expression rowExpression = new Expression(OpTypes.ROW, exprColumns);

        for (int i = 0; i < indexStartAggregates; i++) {
            Expression e = exprColumns[i];

            e.resolveTypes(session, rowExpression);

            if (e.getType() == OpTypes.ROW) {
                throw Error.error(ErrorCode.X_42565);
            }

            if (e.getType() == OpTypes.ROW_SUBQUERY && e.getDegree() > 1) {
                throw Error.error(ErrorCode.X_42565);
            }

            if (e.getDataType() != null
                    && e.getDataType().typeCode == Types.SQL_ROW) {
                throw Error.error(ErrorCode.X_42565);
            }
        }

        rowExpression.nodes = new Expression[1];

        for (int i = 0; i < rangeVariables.length; i++) {
            Expression e = rangeVariables[i].getJoinCondition();

            if (e != null) {
                rowExpression.setLeftNode(e);
                e.resolveTypes(session, rowExpression);

                e = rowExpression.getLeftNode();

                rangeVariables[i].setJoinCondition(e);

                if (e.getDataType() != Type.SQL_BOOLEAN) {
                    throw Error.error(ErrorCode.X_42568);
                }
            }
        }

        if (queryCondition != null) {
            rowExpression.setLeftNode(queryCondition);
            queryCondition.resolveTypes(session, rowExpression);

            queryCondition = rowExpression.getLeftNode();

            if (queryCondition.getDataType() != Type.SQL_BOOLEAN) {
                throw Error.error(ErrorCode.X_42568);
            }
        }

        if (havingColumnCount != 0) {
            if (exprColumns[indexStartHaving].getDataType()
                    != Type.SQL_BOOLEAN) {
                throw Error.error(ErrorCode.X_42568);
            }
        }

        if (sortAndSlice.limitCondition != null) {
            sortAndSlice.limitCondition.resolveTypes(session, null);
        }
    }

    private void resolveAggregates() {

        tempSet.clear();

        if (isAggregated) {
            aggregateCheck = new boolean[indexStartAggregates];

            tempSet.addAll(aggregateList);

            indexLimitData = indexLimitExpressions = exprColumns.length
                    + tempSet.size();
            exprColumns = (Expression[]) ArrayUtil.resizeArray(
                exprColumns,
                indexLimitExpressions);

            for (int i = indexStartAggregates, j = 0; i < indexLimitExpressions;
                    i++, j++) {
                Expression e = tempSet.get(j);

                exprColumns[i]          = e.duplicate();
                exprColumns[i].nodes    = e.nodes;    // keep original nodes
                exprColumns[i].dataType = e.dataType;

                if (e.hasCondition()) {
                    exprColumns[i].setCondition(e.getCondition());
                }
            }

            tempSet.clear();
        }
    }

    private void setRangeVariableConditions(Session session) {

        RangeVariableResolver rangeResolver = new RangeVariableResolver(
            session,
            this);

        rangeResolver.processConditions();

        rangeVariables = rangeResolver.rangeVariables;

        if (rangeVariables.length > 1) {
            isMergeable = false;
        }
    }

    private void setDistinctConditions(Session session) {

        if (!isDistinctSelect && !isGrouped) {
            return;
        }

        if (isAggregated || isGroupingSets || keyedColumnCount > 0) {
            return;
        }

        for (int i = 0; i < rangeVariables.length; i++) {
            if (rangeVariables[i].isRightJoin) {
                return;
            }
        }

        RangeVariable range = null;
        int[]         colMap;

        if (isGrouped) {
            colMap = new int[groupByColumnCount];

            for (int i = 0; i < groupByColumnCount; i++) {
                if (exprColumns[indexLimitRowId + i].getType()
                        != OpTypes.COLUMN) {
                    return;
                }

                if (range == null) {
                    range = exprColumns[indexLimitRowId + i].getRangeVariable();
                } else {
                    if (range != exprColumns[indexLimitRowId + i].getRangeVariable()) {
                        return;
                    }
                }

                colMap[i] = exprColumns[i].columnIndex;
            }
        } else {
            colMap = new int[indexLimitVisible];
        }

        for (int i = 0; i < indexLimitVisible; i++) {
            if (exprColumns[i].getType() != OpTypes.COLUMN) {
                return;
            }

            if (range == null) {
                range = exprColumns[i].getRangeVariable();
            } else {
                if (range != exprColumns[i].getRangeVariable()) {
                    return;
                }
            }

            if (!isGrouped) {
                colMap[i] = exprColumns[i].columnIndex;
            }
        }

        if (range != rangeVariables[0]) {
            return;
        }

        boolean check = ArrayUtil.areAllIntIndexesAsBooleanArray(
            colMap,
            range.usedColumns);

        if (!check) {
            return;
        }

        if (!range.hasAnyIndexCondition()) {
            Index index = range.rangeTable.getIndexForAllColumns(colMap);

            if (index != null) {
                range.setSortIndex(index, false);
            }
        }

        isSimpleDistinct = range.setDistinctColumnsOnIndex(colMap);
    }

    private void setAggregateConditions(Session session) {

        if (!isAggregated) {
            return;
        }

        if (isGrouped) {
            setGroupedAggregateConditions(session);
        } else if (!sortAndSlice.hasOrder()
                   && !sortAndSlice.hasLimit()
                   && aggregateList.size() == 1
                   && indexLimitVisible == 1) {
            Expression e      = exprColumns[indexStartAggregates];
            int        opType = e.getType();
            Expression expr   = e.getLeftNode();

            switch (opType) {

                case OpTypes.MAX :
                case OpTypes.MIN : {
                    if (e.hasCondition()) {
                        break;
                    }

                    SortAndSlice slice = new SortAndSlice();

                    slice.isGenerated = true;

                    slice.addLimitCondition(ExpressionOp.limitOneExpression);

                    if (slice.prepareSpecial(session, this)) {
                        this.sortAndSlice = slice;
                    }

                    break;
                }

                case OpTypes.COUNT : {
                    if (!e.hasCondition()
                            && rangeVariables.length == 1
                            && queryCondition == null
                            && havingColumnCount == 0
                            && !rangeVariables[0].getTable()
                                                 .isSystemVersioned()) {
                        if (expr.getType() == OpTypes.ASTERISK) {
                            isSimpleCount = true;
                            break;
                        } else if (expr.getNullability()
                                   == SchemaObject.Nullability.NO_NULLS) {
                            if (e.isDistinctAggregate) {
                                if (expr.opType == OpTypes.COLUMN) {
                                    Table t = expr.getRangeVariable()
                                                  .getTable();

                                    if (t.getPrimaryKey().length == 1) {
                                        if (t.getColumn(t.getPrimaryKey()[0])
                                                == expr.getColumn()) {
                                            isSimpleCount = true;
                                            break;
                                        }
                                    }
                                }
                            } else {
                                isSimpleCount = true;
                                break;
                            }
                        }
                    }

                    break;
                }

                default :
            }
        }
    }

    private void setGroupedAggregateConditions(Session session) {

        //
    }

    void checkLobUsage() {}

    private void resolveGroups() {

        // - 1.9.0 is standard compliant but has more extended support for
        //   referencing columns
        // - check there is no direct aggregate expression in group by
        // - check each expression in select list can be
        //   decomposed into the expressions in group by or any aggregates
        //   this allows direct function of group by expressions, but
        //   doesn't allow indirect functions. e.g.
        //     select 2*abs(cola) , sum(colb) from t group by abs(cola) // ok
        //     select 2*(cola + 10) , sum(colb) from t group by cola + 10 // ok
        //     select abs(cola) , sum(colb) from t group by cola // ok
        //     select 2*cola + 20 , sum(colb) from t group by cola + 10 // not allowed although correct
        //     select cola , sum(colb) from t group by abs(cola) // not allowed because incorrect
        // - group by can introduce invisible, derived columns into the query table
        // - check the having expression can be decomposed into
        //   select list expressions plus group by expressions
        // - having cannot introduce additional, derived columns
        // - having cannot reference columns not in the select or group by list
        // - if there is any aggregate in select list but no group by, no
        //   non-aggregates is allowed
        // - check order by columns
        // - if distinct select, order by must be composed of the select list columns
        // - if grouped by, then order by should be decomposed into the
        //   select list plus group by list
        // - references to column aliases are allowed only in order by (Standard
        //   compliance) and take precedence over references to non-alias
        //   column names.
        // - references to table / correlation and column list in correlation
        //   names are handled according to the Standard
        //  fredt@users
        checkGroupingUse();

        if (isAggregated || isGrouped) {
            int orderColumnCount = sortAndSlice.getOrderLength();

            for (int i = indexStartOrderBy;
                    i < indexStartOrderBy + orderColumnCount; i++) {
                Expression e = exprColumns[i];

                if (!isComposedOf(e.getLeftNode(),
                                  0,
                                  indexStartHaving,
                                  true,
                                  isEvaluatedForGroup(i))) {
                    throw Error.error(ErrorCode.X_42576);
                }
            }
        }

        tempSet.clear();

        if (isGrouped) {
            for (int i = indexLimitVisible;
                    i < indexLimitVisible + groupByColumnCount; i++) {
                exprColumns[i].collectAllExpressions(
                    tempSet,
                    OpTypes.aggregateFunctionSet,
                    OpTypes.subqueryExpressionSet);

                if (!tempSet.isEmpty()) {
                    throw Error.error(
                        ErrorCode.X_42572,
                        tempSet.get(0).getSQL());
                }
            }

        }

        if (isAggregated || isGrouped) {
            for (int i = 0; i < indexLimitVisible; i++) {
                if (!isComposedOf(exprColumns[i],
                                  indexLimitVisible,
                                  indexStartHaving,
                                  true,
                                  isEvaluatedForGroup(i))) {
                    throw Error.error(
                        ErrorCode.X_42574,
                        exprColumns[i].getSQL());
                }
            }
        }

        tempSet.clear();

        if (havingColumnCount != 0) {
            if (!isComposedOf(exprColumns[indexStartHaving],
                              indexLimitVisible,
                              indexStartHaving,
                              true,
                              true)) {
                throw Error.error(ErrorCode.X_42573);
            }
        }

        if (isDistinctSelect) {
            int orderCount = sortAndSlice.getOrderLength();

            for (int i = 0; i < orderCount; i++) {
                Expression e = sortAndSlice.exprList.get(i);

                if (e.resultTableColumnIndex != -1) {
                    continue;
                }

                if (!isComposedOf(e, 0, indexLimitVisible, false, false)) {
                    throw Error.error(ErrorCode.X_42576);
                }
            }
        }

        OrderedHashSet<Expression> expressions = new OrderedHashSet<>();

        for (int i = indexStartAggregates; i < indexLimitExpressions; i++) {
            Expression e = exprColumns[i];

            e.resultTableColumnIndex = i;

            expressions.add(e);
        }

        // the grouped columns first, GROUPING needs their positions, also of
        // those that are the same object as a column of the select list
        for (int i = 0; i < indexStartHaving; i++) {
            if (i >= indexLimitVisible || !exprColumns[i].hasAggregate()) {
                exprColumns[i].resultTableColumnIndex = i;
            }
        }

        for (int i = indexLimitVisible; i < indexStartHaving; i++) {
            expressions.add(exprColumns[i]);
        }

        for (int i = 0; i < indexLimitVisible; i++) {
            if (!exprColumns[i].hasAggregate()) {
                expressions.add(exprColumns[i]);
            }
        }

        if (!isAggregated) {
            return;
        }

        // order by with aggregate
        int orderCount = sortAndSlice.getOrderLength();

        for (int i = 0; i < orderCount; i++) {
            Expression e = sortAndSlice.exprList.get(i);

            if (e.getLeftNode().hasAggregate()) {
                e.setAggregate();
            }
        }

        for (int i = indexStartOrderBy; i < indexStartAggregates; i++) {
            if (exprColumns[i].getLeftNode().hasAggregate()) {
                exprColumns[i].setAggregate();
            }
        }

        for (int i = 0; i < indexStartAggregates; i++) {
            Expression e = exprColumns[i];

            if (!e.hasAggregate() /* && !e.isCorrelated() */) {
                continue;
            }

            aggregateCheck[i] = true;
            exprColumns[i] = e.replaceExpressions(
                expressions,
                resultRangePosition);
        }

        if (resolvedSubqueryExpressions != null) {
            for (int i = 0; i < resolvedSubqueryExpressions.size(); i++) {
                Expression e = resolvedSubqueryExpressions.get(i);

                e.replaceExpressions(expressions, resultRangePosition);
            }
        }
    }

    /**
     * Checks that the expression has the same value for all rows of a group. It
     * can use the given columns of the query, the columns of outer queries and
     * the aggregates of the query, if allowed. The subqueries in expressions
     * that are evaluated for a group are checked by checkGroupedColumns().
     */
    private boolean isComposedOf(
            Expression e,
            int start,
            int end,
            boolean allowAggregates,
            boolean isForGroup) {

        if (e.getType() == OpTypes.VALUE) {
            return true;
        }

        for (int i = start; i < end; i++) {
            if (e.equals(exprColumns[i])) {
                return true;
            }
        }

        if (e.getType() == OpTypes.COLUMN) {
            return !isColumnOfQuery(e);
        }

        if (e.isSelfAggregate()
                && aggregateList != null
                && aggregateList.contains(e)) {
            return allowAggregates;
        }

        for (int i = 0; i < e.nodes.length; i++) {
            if (e.nodes[i] != null
                    && !isComposedOf(e.nodes[i],
                                     start,
                                     end,
                                     allowAggregates,
                                     isForGroup)) {
                return false;
            }
        }

        if (e.hasCondition()
                && !isComposedOf(e.getCondition(),
                                 start,
                                 end,
                                 allowAggregates,
                                 isForGroup)) {
            return false;
        }

        if (!isForGroup
                && e.table != null
                && e.table.queryExpression != null) {
            List<Expression> list =
                e.table.queryExpression.collectAllExpressions(
                    new OrderedHashSet<Expression>(),
                    OpTypes.columnExpressionSet,
                    OpTypes.emptyExpressionSet);

            for (int i = 0; i < list.size(); i++) {
                Expression column = list.get(i);

                if (!isColumnOfQuery(column)) {
                    continue;
                }

                boolean found = false;

                for (int j = start; j < end && !found; j++) {
                    found = column.equals(exprColumns[j]);
                }

                if (!found) {
                    return false;
                }
            }
        }

        return true;
    }

    private boolean isColumnOfQuery(Expression e) {
        return ArrayUtil.find(rangeVariables, e.getRangeVariable()) >= 0;
    }

    /**
     * True for the expressions that are evaluated for each group with the
     * values of the grouped columns and of the aggregates, false for those
     * that are evaluated for the rows before they are grouped.
     */
    private boolean isEvaluatedForGroup(int index) {

        if (index < indexLimitVisible
                || index >= indexStartOrderBy && index < indexStartAggregates) {
            return isGroupingSets || exprColumns[index].hasAggregate();
        }

        return index >= indexStartHaving && index < indexStartOrderBy;
    }

    /**
     * After the grouped columns and the aggregates have been replaced, there
     * cannot be another column of the query, including in subqueries. It has no
     * value for the group. A stored query of an older version, which accepted
     * the columns in the subqueries of HAVING, fails when it is executed.
     */
    private void checkGroupedColumns(Session session) {

        for (int i = 0; i < indexStartAggregates; i++) {
            if (!isEvaluatedForGroup(i)) {
                continue;
            }

            List<Expression> list = exprColumns[i].collectAllExpressions(
                new OrderedHashSet<Expression>(),
                OpTypes.columnExpressionSet,
                OpTypes.emptyExpressionSet);

            for (int j = 0; j < list.size(); j++) {
                if (!isColumnOfQuery(list.get(j))) {
                    continue;
                }

                if (Expression.isOpening(session)) {
                    groupedColumnError = ErrorCode.X_42573;

                    return;
                }

                if (i < indexLimitVisible) {
                    throw Error.error(
                        ErrorCode.X_42574,
                        list.get(j).getSQL());
                }

                throw Error.error(i < indexStartOrderBy
                                  ? ErrorCode.X_42573
                                  : ErrorCode.X_42576);
            }
        }
    }

    /**
     * replace all expressions in select list and having condition with
     * pointers to columns for group by and aggregate expressions
     */
    public void resolveGroupingSets() {

        if (!isGrouped) {
            return;
        }

        tempSet.clear();

        for (int i = indexLimitVisible; i < indexStartHaving; i++) {
            tempSet.add(exprColumns[i]);
        }

        for (int i = indexStartAggregates; i < indexLimitExpressions; i++) {
            tempSet.add(exprColumns[i]);
        }

        if (isGroupingSets) {
            for (int i = indexStartAggregates; i < indexLimitExpressions;
                    i++) {
                if (exprColumns[i].getType() == OpTypes.USER_AGGREGATE) {
                    ((FunctionSQLInvoked) exprColumns[i]).setGroupingSets();
                }
            }

            for (int i = 0; i < indexLimitVisible; i++) {
                exprColumns[i] = exprColumns[i].replaceExpressions(
                    tempSet,
                    resultRangePosition);
            }

            for (int i = indexStartOrderBy; i < indexStartAggregates; i++) {
                exprColumns[i] = exprColumns[i].replaceExpressions(
                    tempSet,
                    resultRangePosition);
            }
        }

        for (int i = indexStartHaving; i < indexStartHaving + havingColumnCount;
                i++) {
            exprColumns[i] = exprColumns[i].replaceExpressions(
                tempSet,
                resultRangePosition);
        }
    }

    /**
     * GROUPING has a value for a group. It cannot be used for the rows before
     * they are grouped or in a query without GROUP BY.
     */
    private void checkGroupingUse() {

        checkGroupingUse(queryCondition);

        for (int i = 0; i < rangeVariables.length; i++) {
            checkGroupingUse(rangeVariables[i].getJoinCondition());
        }

        for (int i = indexStartAggregates; i < indexLimitExpressions; i++) {
            Expression[] arguments = exprColumns[i].nodes;

            for (int j = 0; j < arguments.length; j++) {
                checkGroupingUse(arguments[j]);
            }

            checkGroupingUse(exprColumns[i].getCondition());
        }

        if (groupSet == null) {
            for (int i = 0; i < indexStartAggregates; i++) {
                checkGroupingUse(exprColumns[i]);
            }
        }
    }

    private static void checkGroupingUse(Expression e) {

        if (e == null) {
            return;
        }

        List<Expression> list = e.collectAllExpressions(
            null,
            OpTypes.groupingExpressionSet,
            OpTypes.subqueryExpressionSet);

        if (list != null && !list.isEmpty()) {
            throw Error.error(ErrorCode.X_42574, list.get(0).getSQL());
        }
    }

    /**
     * With GROUP BY the key of a table, the other columns of the table can be
     * used without an aggregate. These are added after the columns of GROUP
     * BY and their values are available for each group, also in HAVING, ORDER
     * BY, subqueries and expressions with aggregates.
     */
    private void addKeyedColumns() {

        if (!isGrouped || isGroupingSets) {
            return;
        }

        boolean hasKey = false;

        for (int i = indexLimitVisible; i < indexStartHaving; i++) {
            Expression e = exprColumnList.get(i);

            if (e.getType() == OpTypes.COLUMN) {
                e.getRangeVariable().columnsInGroupBy[e.getColumnIndex()] =
                    true;
            }
        }

        for (int i = 0; i < rangeVariables.length; i++) {
            RangeVariable range = rangeVariables[i];

            // several versions of a row have the same key
            if (range.periodCondition != null
                    && range.periodCondition.isSystemPeriodRange()) {
                continue;
            }

            range.hasKeyedColumnInGroupBy =
                range.rangeTable.getUniqueNotNullColumnGroup(
                    range.columnsInGroupBy) != null;
            hasKey |= range.hasKeyedColumnInGroupBy;
        }

        if (!hasKey) {
            return;
        }

        OrderedHashSet<Expression> set = new OrderedHashSet<>();

        for (int i = 0; i < indexStartOrderBy; i++) {
            if (i < indexLimitVisible || i >= indexStartHaving) {
                collectKeyedColumns(exprColumnList.get(i), set);
            }
        }

        for (int i = 0; i < sortAndSlice.getOrderLength(); i++) {
            collectKeyedColumns(sortAndSlice.exprList.get(i), set);
        }

        for (int i = indexLimitVisible; i < indexStartHaving; i++) {
            set.remove(exprColumnList.get(i));
        }

        if (set.isEmpty()) {
            return;
        }

        for (int i = 0; i < set.size(); i++) {
            Expression e = set.get(i);
            Expression column = new ExpressionColumn(
                e.getRangeVariable(),
                e.getColumnIndex());

            column.resultTableColumnIndex = indexStartHaving + i;

            exprColumnList.add(column.resultTableColumnIndex, column);
        }

        keyedColumnCount   = set.size();
        groupByColumnCount += keyedColumnCount;

        setColumnIndexes();
        sortAndSlice.prepare(indexStartOrderBy);
    }

    /**
     * Collects the columns of the tables with the key in GROUP BY, except those
     * in the aggregates of this query.
     */
    private void collectKeyedColumns(
            Expression e,
            OrderedHashSet<Expression> set) {

        if (e == null || aggregateList != null && aggregateList.contains(e)) {
            return;
        }

        addKeyedColumn(e, set);

        for (int i = 0; i < e.nodes.length; i++) {
            collectKeyedColumns(e.nodes[i], set);
        }

        if (e.table != null && e.table.queryExpression != null) {
            List<Expression> list =
                e.table.queryExpression.collectAllExpressions(
                    new OrderedHashSet<Expression>(),
                    OpTypes.columnExpressionSet,
                    OpTypes.emptyExpressionSet);

            for (int i = 0; i < list.size(); i++) {
                addKeyedColumn(list.get(i), set);
            }
        }
    }

    private void addKeyedColumn(Expression e, OrderedHashSet<Expression> set) {

        if (e.getType() != OpTypes.COLUMN) {
            return;
        }

        for (int i = 0; i < rangeVariables.length; i++) {
            if (rangeVariables[i] == e.getRangeVariable()
                    && rangeVariables[i].hasKeyedColumnInGroupBy) {
                set.add(e);
            }
        }
    }

    /**
     * Returns the result of executing this Select.
     *
     * @param maxRows may be 0 to indicate no limit on the number of rows.
     * Positive values limit the size of the result set.
     * @return the result of executing this Select
     */
    Result getResult(Session session, int maxRows) {

        if (groupedColumnError != 0) {
            throw Error.error(groupedColumnError);
        }

        RowSetNavigatorData navigator  = new RowSetNavigatorData(session, this);
        int[] limits = sortAndSlice.getLimits(session, this, maxRows);
        int                 skipCount  = 0;
        int                 limitCount = limits[2];

        if (sortAndSlice.skipFullResult) {
            skipCount  = limits[0];
            limitCount = limits[1];
        }

        Result   r;
        GroupSet outerGroupSet = session.sessionContext.getGroupSet();
        List     outerGroup    = session.sessionContext.getGroup();

        // GROUPING belongs to this query and not to the query with this one
        session.sessionContext.setGroupSet(null);
        session.sessionContext.setGroup(null);

        try {
            r = buildResult(session, navigator, skipCount, limitCount);
        } finally {
            session.sessionContext.setGroupSet(outerGroupSet);
            session.sessionContext.setGroup(outerGroup);
        }

        navigator = (RowSetNavigatorData) r.getNavigator();

        if (isDistinctSelect) {
            navigator.removeDuplicates();
        }

        if (sortAndSlice.hasOrder() && !sortAndSlice.skipSort) {
            navigator.sortOrder();
        }

        if (limits != SortAndSlice.defaultLimits
                && !sortAndSlice.skipFullResult) {
            navigator.trim(limits[0], limits[1]);
        }

        r.getNavigator().reset();

        return r;
    }

    private Result buildResult(
            Session session,
            RowSetNavigatorData navigator,
            int skipCount,
            int limitCount) {

        Result  result          = Result.newResult(navigator);
        boolean isResultGrouped = isGrouped && !isSimpleDistinct;

        result.metaData = resultMetaData;

        if (isUpdatable) {
            result.rsProperties = ResultProperties.updatablePropsValue;
        }

        if (isSimpleCount && rangeVariables[0].filterCondition == null) {
            getSimpleCountResult(session, navigator);

            return result;
        }

        if (limitCount == 0) {
            return result;
        }

        int memoryRowLimit = (!isAggregated
                              && !isSingleMemoryTable
                              && !isGroupingSets)
                             ? session.resultMaxMemoryRows
                             : 0;
        int fullJoinIndex = 0;
        RangeIterator[] rangeIterators =
            new RangeIterator[rangeVariables.length];

        for (int i = 0; i < rangeVariables.length; i++) {
            rangeIterators[i] = rangeVariables[i].getIterator(session);
        }

        session.sessionContext.rownum = 1;

        for (int currentIndex = 0; ; ) {
            if (currentIndex < fullJoinIndex) {

                // finished current span
                // or finished outer rows on right navigator
                boolean end = true;

                for (int i = fullJoinIndex + 1; i < rangeVariables.length;
                        i++) {
                    if (rangeVariables[i].isRightJoin) {
                        fullJoinIndex = i;
                        currentIndex  = i;
                        end           = false;

                        ((RangeIteratorRight) rangeIterators[i]).setOnOuterRows();
                        break;
                    }
                }

                if (end) {
                    break;
                }
            }

            RangeIterator it = rangeIterators[currentIndex];

            if (it.next()) {
                if (currentIndex < rangeVariables.length - 1) {
                    currentIndex++;
                    continue;
                }
            } else {
                it.reset();

                currentIndex--;
                continue;
            }

            session.sessionData.startRowProcessing();

            Object[] data  = new Object[indexLimitData];
            int      start = 0;
            int      limit = indexStartAggregates;

            if (isGroupingSets) {

                // the other expressions depend on the grouping set
                start = indexLimitVisible;
                limit = indexStartHaving;
            }

            for (int i = start; i < limit; i++) {
                if (isAggregated && aggregateCheck[i]) {
                    continue;
                } else if (havingColumnCount > 0 && i == indexStartHaving) {
                    continue;
                } else {
                    data[i] = exprColumns[i].getValue(session);
                }
            }

            for (int i = indexLimitVisible; i < indexLimitRowId; i++) {
                if (i == indexLimitVisible + ResultMetaData.SysOffsets.rowId) {
                    data[i] = Long.valueOf(it.getRowId());
                } else if (i == indexLimitVisible
                           + ResultMetaData.SysOffsets.rowNum) {
                    data[i] = Long.valueOf(session.sessionContext.rownum - 1);
                } else if (i == indexLimitVisible
                           + ResultMetaData.SysOffsets.row) {
                    if (isSingleMemoryTable) {
                        data[i] = it.getCurrentRow();
                    }
                }
            }

            session.sessionContext.rownum++;

            if (skipCount > 0) {
                skipCount--;
                continue;
            }

            Object[] groupData = null;

            if (isAggregated || isResultGrouped) {
                groupData = navigator.getGroupData(data);

                if (groupData != null) {
                    data = groupData;
                }
            }

            for (int i = indexStartAggregates; i < indexLimitExpressions; i++) {
                data[i] = exprColumns[i].updateAggregatingValue(
                    session,
                    (SetFunction) data[i]);
            }

            if (groupData == null) {
                navigator.add(data);

                if (isSimpleDistinct) {
                    for (int i = 1; i < rangeVariables.length; i++) {
                        rangeIterators[i].reset();
                    }

                    currentIndex = 0;
                }
            } else if (isAggregated) {
                navigator.updateData(groupData, data);
            }

            int rowCount = navigator.getSize();

            if (rowCount == memoryRowLimit) {
                navigator = new RowSetNavigatorDataTable(
                    session,
                    this,
                    navigator);

                result.setNavigator(navigator);

                memoryRowLimit = 0;
            }

            if (isAggregated || isResultGrouped) {
                if (!sortAndSlice.isGenerated) {
                    continue;
                }
            }

            if (rowCount >= limitCount) {
                break;
            }
        }

        navigator.reset();

        for (int i = 0; i < rangeVariables.length; i++) {
            rangeIterators[i].reset();
        }

        if (!isGroupingSets && !isAggregated && havingColumnCount == 0) {
            return result;
        }

        session.sessionContext.setRangeIterator(navigator);

        // the rows of each grouping set follow those of the previous one
        List[] groups      = null;
        int[]  groupLimits = null;

        if (isGroupingSets) {
            session.sessionContext.setGroupSet(groupSet);

            groups      = new List[groupSet.sets.size() + 1];
            groupLimits = new int[groups.length];

            Iterator   groupsIterator = groupSet.getIterator();
            int        baseResultSize = navigator.getSize();
            Object[][] baseResult     = navigator.removeDataTable();

            if (groupSet.nullSets != 0) {
                Object[] data = new Object[indexLimitData];

                navigator.add(data);
                navigator.next();
                setGroupingSetValues(session, data);

                if (isAggregated) {
                    for (int i = 0; i < baseResultSize; i++) {
                        Object[] row = baseResult[i];

                        for (int j = indexStartAggregates;
                                j < indexLimitExpressions; j++) {
                            data[j] = exprColumns[j].updateAggregatingValue(
                                session,
                                (SetFunction) data[j],
                                (SetFunction) row[j]);
                        }
                    }

                    for (int i = indexStartAggregates;
                            i < indexLimitExpressions; i++) {
                        data[i] = exprColumns[i].getAggregatedValue(
                            session,
                            (SetFunction) data[i]);
                    }

                    for (int i = 0; i < indexStartAggregates; i++) {
                        if (aggregateCheck[i]) {
                            data[i] = exprColumns[i].getValue(session);
                        }
                    }
                }

                for (int i = 1; i < groupSet.nullSets; i++) {
                    navigator.add(data);
                    navigator.next();
                }
            }

            groupLimits[0] = navigator.getSize();

            for (int setIndex = 1; groupsIterator.hasNext(); setIndex++) {
                navigator.resetRowMap();

                List set = (List) groupsIterator.next();

                session.sessionContext.setGroup(set);

                for (int i = 0; i < baseResultSize; i++) {
                    Object[] row  = baseResult[i];
                    Object[] data = new Object[indexLimitData];

                    for (int j = indexLimitVisible; j < indexStartHaving; j++) {
                        if (set.contains(j)) {
                            data[j] = row[j];
                        }
                    }

                    Object[] groupData = navigator.getGroupDataAndPosition(
                        data);

                    if (groupData == null) {
                        navigator.add(data);    // must populate before positioning
                        navigator.absolute(navigator.getSize() - 1);
                    } else {
                        data = groupData;
                    }

                    for (int j = indexStartAggregates;
                            j < indexLimitExpressions; j++) {
                        data[j] = exprColumns[j].updateAggregatingValue(
                            session,
                            (SetFunction) data[j],
                            (SetFunction) row[j]);
                    }

                    setGroupingSetValues(session, data);
                    navigator.updateData(groupData, data);
                }

                groups[setIndex]      = set;
                groupLimits[setIndex] = navigator.getSize();
            }
        }

        navigator.reset();

        if (isAggregated) {
            if (!isResultGrouped && navigator.getSize() == 0) {
                Object[] data = new Object[exprColumns.length];

                for (int i = 0; i < indexStartAggregates; i++) {
                    if (!aggregateCheck[i]) {
                        data[i] = exprColumns[i].getValue(session);
                    }
                }

                navigator.add(data);
            }

            if (isGroupingSets) {
                for (int i = 0; i < groupSet.nullSets; i++) {
                    navigator.next();
                }
            }

            int setIndex = 0;
            int row      = isGroupingSets
                           ? groupSet.nullSets
                           : 0;

            for (; navigator.next(); row++) {
                Object[] data = navigator.getCurrent();

                if (isGroupingSets) {
                    while (row >= groupLimits[setIndex]) {
                        setIndex++;
                    }

                    session.sessionContext.setGroup(groups[setIndex]);
                }

                for (int i = indexStartAggregates; i < indexLimitExpressions;
                        i++) {
                    data[i] = exprColumns[i].getAggregatedValue(
                        session,
                        (SetFunction) data[i]);
                }

                for (int i = 0; i < indexStartAggregates; i++) {
                    if (aggregateCheck[i]) {
                        data[i] = exprColumns[i].getValue(session);
                    }
                }
            }
        }

        navigator.reset();

        if (havingColumnCount != 0) {
            int setIndex = 0;

            for (int row = 0; navigator.next(); row++) {
                if (isGroupingSets) {
                    while (row >= groupLimits[setIndex]) {
                        setIndex++;
                    }

                    session.sessionContext.setGroup(groups[setIndex]);
                }

                boolean test = exprColumns[indexStartHaving].testCondition(
                    session);

                if (!test) {
                    navigator.removeCurrent();
                }
            }

            navigator.reset();
        }

        session.sessionContext.unsetRangeIterator(navigator);

        return result;
    }

    /**
     * Sets the visible columns and the ORDER BY columns of a row of a grouping
     * set, except those with aggregates.
     */
    private void setGroupingSetValues(Session session, Object[] data) {

        for (int i = 0; i < indexStartAggregates; i++) {
            if (i == indexLimitVisible) {
                i = indexStartOrderBy;

                if (i == indexStartAggregates) {
                    break;
                }
            }

            if (!isAggregated || !aggregateCheck[i]) {
                data[i] = exprColumns[i].getValue(session);
            }
        }
    }

    private void getSimpleCountResult(
            Session session,
            RowSetNavigatorData navigator) {

        Object[] data  = new Object[indexLimitData];
        Table    table = rangeVariables[0].getTable();

        table.materialise(session);

        PersistentStore store = table.getRowStore(session);
        long            count = store.elementCount(session);

        data[indexStartAggregates] = ValuePool.getLong(count);

        navigator.add(data);
        navigator.reset();
        session.sessionContext.setRangeIterator(navigator);

        if (navigator.next()) {
            data = navigator.getCurrent();

            for (int i = 0; i < indexStartAggregates; i++) {
                data[i] = exprColumns[i].getValue(session);
            }
        }

        session.sessionContext.unsetRangeIterator(navigator);
    }

    void setReferenceableColumns() {

        accessibleColumns = new boolean[indexLimitVisible];

        IntValueHashMap<String> aliases = new IntValueHashMap<>();

        for (int i = 0; i < getVisibleColumnCount(); i++) {
            Expression expression = exprColumns[i];
            String     alias      = expression.getAlias();

            if (alias.isEmpty()) {
                SimpleName name = HsqlNameManager.getAutoColumnName(i);

                expression.setAlias(name);
                continue;
            }

            int index = aliases.get(alias, -1);

            if (index == -1) {
                aliases.put(alias, i);

                accessibleColumns[i] = true;
            } else {
                accessibleColumns[index] = false;
                hasDuplicateColumns      = true;
            }
        }
    }

    void setColumnAliases(SimpleName[] names) {

        if (names.length != indexLimitVisible) {
            throw Error.error(ErrorCode.X_42593);
        }

        for (int i = 0; i < indexLimitVisible; i++) {
            exprColumns[i].setAlias(names[i]);
        }
    }

    private void createResultMetaData(Session session) {

        resultMetaData = ResultMetaData.newResultMetaData(
            resultColumnTypes,
            columnMap,
            indexLimitVisible,
            indexLimitRowId);

        for (int i = 0; i < indexLimitVisible; i++) {
            Expression   e           = exprColumns[i];
            ColumnSchema tableColumn = null;
            ColumnBase   column;

            tableColumn                   = e.getColumn();
            resultMetaData.columnTypes[i] = e.getDataType();

            if (tableColumn == null) {
                column = new ColumnBase();
            } else {
                column = new ColumnBase(
                    session.database.getCatalogName(),
                    tableColumn,
                    lowerCaseResultIdentifier);
            }

            column.setType(e.getDataType());

            // the column may be that of a view
            if (isUpdatable && columnMap[i] != -1) {
                column.setWriteable(
                    baseTable.getColumn(columnMap[i]).isWriteable());
            }

            SimpleName alias    = e.getSimpleName();
            String     colLabel = alias == null
                                  ? ""
                                  : alias.name;

            if (lowerCaseResultIdentifier) {
                if (!alias.isNameQuoted) {
                    colLabel = colLabel.toLowerCase(Locale.ENGLISH);
                }
            }

            resultMetaData.columns[i]      = column;
            resultMetaData.columnLabels[i] = colLabel;
        }
    }

    private void setResultNullability() {

        for (int i = 0; i < indexLimitVisible; i++) {
            Expression e           = exprColumns[i];
            byte       nullability = e.getNullability();

            if (e.opType == OpTypes.COLUMN) {
                RangeVariable range = e.getRangeVariable();

                if (range != null) {
                    if (range.rangePositionInJoin >= startInnerRange
                            && range.rangePositionInJoin < endInnerRange) {

                        //
                    } else {
                        nullability = SchemaObject.Nullability.NULLABLE;
                    }
                }
            }

            resultMetaData.columns[i].setNullability(nullability);
        }
    }

    void createTable(Session session) {

        createResultTable(session);

        mainIndex = resultTable.getPrimaryIndex();

        if (sortAndSlice.hasOrder() && !sortAndSlice.skipSort) {
            orderIndex = sortAndSlice.getNewIndex(session, resultTable);
        }

        if (isDistinctSelect || isFullOrder) {
            createFullIndex(session);
        }

        if (isGrouped) {
            int[] groupCols = new int[groupByColumnCount - keyedColumnCount];

            for (int i = 0; i < groupCols.length; i++) {
                groupCols[i] = indexLimitRowId + i;
            }

            groupIndex = resultTable.createAndAddIndexStructure(
                session,
                null,
                groupCols,
                null,
                null,
                false,
                false,
                false);
        } else if (isAggregated) {
            groupIndex = mainIndex;
        }

        if (isUpdatable && view == null) {
            int[] idCols = new int[]{
                indexLimitVisible + ResultMetaData.SysOffsets.rowId };

            idIndex = resultTable.createAndAddIndexStructure(
                session,
                null,
                idCols,
                null,
                null,
                false,
                false,
                false);

            int[] rowNumCols = new int[]{
                indexLimitVisible + ResultMetaData.SysOffsets.rowNum };

            rowNumIndex = resultTable.createAndAddIndexStructure(
                session,
                null,
                rowNumCols,
                null,
                null,
                false,
                false,
                false);
            mainIndex = rowNumIndex;
        }
    }

    private void createFullIndex(Session session) {

        int[] fullCols = new int[indexLimitVisible];

        ArrayUtil.fillSequence(fullCols);

        fullIndex = resultTable.createAndAddIndexStructure(
            session,
            null,
            fullCols,
            null,
            null,
            false,
            false,
            false);
        resultTable.fullIndex = fullIndex;
    }

    private void setResultColumnTypes() {

        resultColumnTypes = new Type[indexLimitData];

        for (int i = 0; i < indexLimitVisible; i++) {
            Expression e = exprColumns[i];

            resultColumnTypes[i] = e.getDataType();
        }

        for (int i = indexLimitVisible; i < indexLimitRowId; i++) {
            if (i == indexLimitVisible + ResultMetaData.SysOffsets.rowId) {
                resultColumnTypes[i] = Type.SQL_BIGINT;
            } else if (i == indexLimitVisible
                       + ResultMetaData.SysOffsets.rowStatus) {
                resultColumnTypes[i] = Type.SQL_INTEGER;
            } else if (i == indexLimitVisible
                       + ResultMetaData.SysOffsets.rowNum) {
                resultColumnTypes[i] = Type.SQL_BIGINT;
            } else if (i == indexLimitVisible + ResultMetaData.SysOffsets.row) {
                resultColumnTypes[i] = Type.SQL_ALL_TYPES;
            }
        }

        for (int i = indexLimitRowId; i < indexLimitData; i++) {
            Expression e    = exprColumns[i];
            Type       type = e.getDataType();

            if (type.getCollation() != e.collation && e.collation != null) {
                type = Type.getType(type, e.collation);
            }

            resultColumnTypes[i] = type;
        }
    }

    void createResultTable(Session session) {

        HsqlName tableName =
            session.database.nameManager.getSubqueryTableName();
        int tableType = persistenceScope == TableBase.SCOPE_STATEMENT
                        ? TableBase.SYSTEM_SUBQUERY
                        : TableBase.RESULT_TABLE;
        OrderedHashMap<String, ColumnSchema> columnList =
            new OrderedHashMap<>();

        for (int i = 0; i < indexLimitVisible; i++) {
            Expression e          = exprColumns[i];
            SimpleName simpleName = e.getSimpleName();
            String     nameString = simpleName.name;
            HsqlName name =
                session.database.nameManager.newColumnSchemaHsqlName(
                    tableName,
                    simpleName);

            if (!accessibleColumns[i]) {
                nameString = HsqlNameManager.getAutoNoNameColumnString(i);
            }

            ColumnSchema column = new ColumnSchema(
                name,
                e.dataType,
                true,
                false,
                null);

            columnList.add(nameString, column);
        }

        resultTable = new TableDerived(
            session.database,
            tableName,
            tableType,
            resultColumnTypes,
            columnList,
            ValuePool.emptyIntArray);
    }

    public String getSQL() {

        StringBuilder sb = new StringBuilder();
        int           limit;

        sb.append(Tokens.T_SELECT).append(' ');

        limit = indexLimitVisible;

        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                sb.append(',');
            }

            sb.append(exprColumns[i].getSQL());
        }

        sb.append(Tokens.T_FROM);

        limit = rangeVariables.length;

        for (int i = 0; i < limit; i++) {
            RangeVariable rangeVar = rangeVariables[i];

            if (i > 0) {
                if (rangeVar.isLeftJoin && rangeVar.isRightJoin) {
                    sb.append(Tokens.T_FULL).append(' ');
                } else if (rangeVar.isLeftJoin) {
                    sb.append(Tokens.T_LEFT).append(' ');
                } else if (rangeVar.isRightJoin) {
                    sb.append(Tokens.T_RIGHT).append(' ');
                }

                sb.append(Tokens.T_JOIN).append(' ');
            }

            sb.append(rangeVar.getTable().getName().statementName);
        }

        if (isGrouped) {
            sb.append(' ')
              .append(Tokens.T_GROUP)
              .append(' ')
              .append(Tokens.T_BY);

            limit = indexLimitVisible + groupByColumnCount;

            for (int i = indexLimitVisible; i < limit; i++) {
                sb.append(exprColumns[i].getSQL());

                if (i < limit - 1) {
                    sb.append(',');
                }
            }
        }

        if (havingColumnCount != 0) {
            sb.append(' ')
              .append(Tokens.T_HAVING)
              .append(' ')
              .append(exprColumns[indexStartHaving].getSQL());
        }

        if (sortAndSlice.hasOrder()) {
            limit = indexStartOrderBy + sortAndSlice.getOrderLength();

            sb.append(' ')
              .append(Tokens.T_ORDER)
              .append(' ')
              .append(Tokens.T_BY)
              .append(' ');

            for (int i = indexStartOrderBy; i < limit; i++) {
                sb.append(exprColumns[i].getSQL());

                if (i < limit - 1) {
                    sb.append(',');
                }
            }
        }

        if (sortAndSlice.hasLimit()) {
            sb.append(sortAndSlice.limitCondition.getLeftNode().getSQL());
        }

        return sb.toString();
    }

    public ResultMetaData getMetaData() {
        return resultMetaData;
    }

    public String describe(Session session, int blanks) {

        String        temp;
        StringBuilder sb = new StringBuilder();
        StringBuilder b  = new StringBuilder(blanks);

        for (int i = 0; i < blanks; i++) {
            b.append(' ');
        }

        sb.append(b)
          .append("isDistinctSelect=[")
          .append(isDistinctSelect)
          .append("]\n")
          .append(b)
          .append("isGrouped=[")
          .append(isGrouped)
          .append("]\n")
          .append(b)
          .append("isAggregated=[")
          .append(isAggregated)
          .append("]\n")
          .append(b)
          .append("columns=[\n");

        for (int i = 0; i < indexLimitVisible; i++) {
            int index = i;

            if (exprColumns[i].getType() == OpTypes.SIMPLE_COLUMN) {
                index = exprColumns[i].columnIndex;
            }

            sb.append(b);

            temp = exprColumns[index].describe(session, 2);

            sb.append(temp, 0, temp.length() - 1);

            if (resultMetaData.columns[i].getNullability()
                    == SchemaObject.Nullability.NO_NULLS) {
                sb.append(" not nullable\n");
            } else {
                sb.append(" nullable\n");
            }
        }

        sb.append(b).append("]\n");

        for (int i = 0; i < rangeVariables.length; i++) {
            sb.append(b)
              .append("[")
              .append("range variable ")
              .append(i + 1)
              .append("\n")
              .append(rangeVariables[i].describe(session, blanks + 2))
              .append(b)
              .append("]");
        }

        sb.append(b).append("]\n");

        temp = queryCondition == null
               ? "null"
               : queryCondition.describe(session, blanks);

        if (isGrouped) {
            sb.append(b).append("groupColumns=[");

            for (int i = indexLimitRowId;
                    i < indexLimitRowId + groupByColumnCount; i++) {
                int index = i;

                if (exprColumns[i].getType() == OpTypes.SIMPLE_COLUMN) {
                    index = exprColumns[i].columnIndex;
                }

                sb.append(exprColumns[index].describe(session, blanks));
            }

            sb.append(b).append("]\n");
        }

        if (havingColumnCount != 0) {
            temp = exprColumns[indexStartHaving].describe(session, blanks);

            sb.append(b).append("havingCondition=[").append(temp).append("]\n");
        }

        if (sortAndSlice.hasOrder()) {
            sb.append(b).append("order by=[\n");

            for (int i = 0; i < sortAndSlice.exprList.size(); i++) {
                sb.append(b)
                  .append(
                      sortAndSlice.exprList.get(i).describe(session, blanks));
            }

            if (sortAndSlice.primaryTableIndex != null) {
                sb.append(b).append("uses index");
            }

            sb.append(b).append("]\n");
        }

        if (sortAndSlice.hasLimit()) {
            if (sortAndSlice.limitCondition.getLeftNode() != null) {
                sb.append(b)
                  .append("offset=[")
                  .append(
                      sortAndSlice.limitCondition.getLeftNode()
                                                 .describe(session, b.length()))
                  .append("]\n");
            }

            if (sortAndSlice.limitCondition.getRightNode() != null) {
                sb.append(b)
                  .append("limit=[")
                  .append(
                      sortAndSlice.limitCondition.getRightNode()
                                                 .describe(session, b.length()))
                  .append("]\n");
            }
        }

        return sb.toString();
    }

    void setMergeability() {

        isOrderSensitive |= sortAndSlice.hasLimit() || sortAndSlice.hasOrder();

        if (isOrderSensitive) {
            isMergeable = false;
        }

        if (isAggregated) {
            isMergeable = false;
        }

        if (isGrouped || isDistinctSelect) {
            isBaseMergeable = false;
            isMergeable     = false;
        }

        if (rangeVariables.length != 1) {
            isBaseMergeable = false;
            isMergeable     = false;
        }
    }

    void setUpdatability(Session session) {

        if (!isUpdatable) {
            return;
        }

        isUpdatable = false;

        if (isGrouped || isDistinctSelect || isAggregated) {
            return;
        }

        if (!isBaseMergeable) {
            return;
        }

        if (!isTopLevel) {
            return;
        }

        if (sortAndSlice.hasLimit() || sortAndSlice.hasOrder()) {
            if (!session.database.sqlSyntaxDb2) {
                return;
            }
        }

        RangeVariable rangeVar  = rangeVariables[0];
        Table         table     = rangeVar.getTable();
        Table         baseTable = table.getBaseTable();

        if (baseTable == null) {
            return;
        }

        // the rows of a query that is not merged are not those of the table
        if (table.isQueryBased() && !isBaseMerged(table)) {
            return;
        }

        if (view != null
                && table == baseTable
                && !table.isQueryBased()
                && table.getTableType() != TableBase.INFO_SCHEMA_TABLE) {

            // the table may be read only just now, which is checked when a
            // statement is executed
            isInsertable = true;
            isUpdatable  = true;
        } else {
            isInsertable = table.isInsertable();
            isUpdatable  = table.isUpdatable();
        }

        if (view == null && !baseTable.isWritable()) {
            isInsertable = false;
            isUpdatable  = false;
        }

        if (!isInsertable && !isUpdatable) {
            return;
        }

        IntValueHashMap<String> columns = new IntValueHashMap<>();
        boolean[]               checkList;
        int[]                   baseColumnMap = table.getBaseTableColumnMap();
        int[]                   columnMap     = new int[indexLimitVisible];
        int[]                   targetColumnMap = new int[indexLimitVisible];

        if (queryCondition != null) {
            HashSet<HsqlName> nameSet = collectReferencesInSubQueries(
                queryCondition);

            if (nameSet != null) {
                if (nameSet.contains(table.getName())
                        || nameSet.contains(baseTable.getName())) {
                    isUpdatable  = false;
                    isInsertable = false;

                    return;
                }
            }
        }

        for (int i = 0; i < indexLimitVisible; i++) {
            Expression expression = exprColumns[i];

            if (expression.getType() == OpTypes.COLUMN) {
                String name = expression.getColumn().getName().name;

                if (columns.containsKey(name)) {
                    columns.put(name, 1);
                    continue;
                }

                columns.put(name, 0);
            } else {
                HashSet<HsqlName> nameSet = collectReferencesInSubQueries(
                    expression);

                if (nameSet != null) {
                    if (nameSet.contains(table.getName())) {
                        isUpdatable  = false;
                        isInsertable = false;

                        return;
                    }
                }
            }
        }

        isUpdatable = false;

        for (int i = 0; i < indexLimitVisible; i++) {
            if (accessibleColumns[i]) {
                Expression expression = exprColumns[i];

                if (expression.getType() == OpTypes.COLUMN) {
                    String name = expression.getColumn().getName().name;

                    if (columns.get(name) == 0) {
                        int index = table.findColumn(name);

                        columnMap[i]       = baseColumnMap[index];
                        targetColumnMap[i] = index;

                        if (columnMap[i] != -1) {
                            isUpdatable = true;
                        }

                        continue;
                    }
                }
            }

            columnMap[i]       = -1;
            targetColumnMap[i] = -1;
            isInsertable       = false;
        }

        if (isInsertable) {
            checkList = baseTable.getColumnCheckList(columnMap);

            for (int i = 0; i < checkList.length; i++) {
                if (checkList[i]) {
                    continue;
                }

                ColumnSchema column = baseTable.getColumn(i);

                if (column.isIdentity()
                        || column.isGenerated()
                        || column.hasDefault()
                        || column.isNullable()) {}
                else {
                    isInsertable = false;
                    break;
                }
            }
        }

        if (!isUpdatable) {
            isInsertable = false;
        }

        if (isUpdatable) {
            this.columnMap       = columnMap;
            this.baseTable       = baseTable;
            this.targetColumnMap = targetColumnMap;
            this.targetTable     = table;

            if (view != null) {
                return;
            }

            indexLimitRowId += ResultMetaData.SysOffsets.limitWithRow;

            if (!baseTable.isFileBased()) {
                isSingleMemoryTable = true;
            }

            indexLimitData = indexLimitRowId;
        }
    }

    /**
     * Returns true if the query of the table is merged into this query, so
     * that the rows are read from the underlying table.
     */
    private boolean isBaseMerged(Table table) {

        QueryExpression baseQueryExpression = table.getQueryExpression();

        return isBaseMergeable
               && baseQueryExpression != null
               && baseQueryExpression.isMergeable
               && !((TableDerived) table).isShared
               && (!baseQueryExpression.getMainSelect().hasSubqueryColumn
                   || isViewChange());
    }

    /**
     * A query with a subquery in the select list is merged only if the rows
     * of the view are changed. Otherwise the subquery may be executed several
     * times for each row.
     */
    private boolean isViewChange() {
        return view != null
               && compileContext.isViewChange
               && !isAggregated
               && !isOrderSensitive;
    }

    /**
     * isBaseMergeable is simply a flag to allow merging the current query
     * isMergeable is a flag to allow this to act as base for a query
     *
     */
    void mergeQuery(Session session) {

        RangeVariable   rangeVar            = rangeVariables[0];
        Table           table               = rangeVar.getTable();
        Expression      localQueryCondition = queryCondition;
        QueryExpression baseQueryExpression = table.getQueryExpression();

        if (isBaseMerged(table)) {
            QuerySpecification baseSelect = baseQueryExpression.getMainSelect();

            rangeVar.setMerged(baseSelect);

            rangeVariables[0] = baseSelect.rangeVariables[0];

            rangeVariables[0].resetConditions();

            for (int i = 0; i < indexLimitExpressions; i++) {
                Expression e = exprColumns[i];

                exprColumns[i] = e.replaceColumnReferences(
                    session,
                    rangeVar,
                    baseSelect.exprColumns);
            }

            if (localQueryCondition != null) {
                localQueryCondition =
                    localQueryCondition.replaceColumnReferences(
                        session,
                        rangeVar,
                        baseSelect.exprColumns);
            }

            Expression baseQueryCondition = baseSelect.queryCondition;

            checkQueryCondition = baseSelect.checkQueryCondition;
            queryCondition = ExpressionLogical.andExpressions(
                baseQueryCondition,
                localQueryCondition);
        }

        if (view != null) {
            switch (view.getCheckOption()) {

                case SchemaObject.ViewCheckModes.CHECK_LOCAL :
                    if (!isUpdatable) {
                        throw Error.error(ErrorCode.X_42537);
                    }

                    checkQueryCondition = localQueryCondition;
                    break;

                case SchemaObject.ViewCheckModes.CHECK_CASCADE :
                    if (!isUpdatable) {
                        throw Error.error(ErrorCode.X_42537);
                    }

                    checkQueryCondition = queryCondition;
                    break;
            }
        }
    }

    private HashSet<HsqlName> collectReferencesInSubQueries(
            Expression expression) {

        tempSet.clear();
        expression.collectAllExpressions(
            tempSet,
            OpTypes.subqueryExpressionSet,
            OpTypes.emptyExpressionSet);

        if (tempSet.isEmpty()) {
            return null;
        }

        HashSet<HsqlName> nameSet = new HashSet<>();

        for (int i = 0; i < tempSet.size(); i++) {
            Expression e = tempSet.get(i);

            e.collectObjectNames(nameSet);
        }

        return nameSet;
    }

    public OrderedHashSet<TableDerived> getSubqueries() {

        OrderedHashSet<TableDerived> set = null;

        for (int i = 0; i < indexLimitExpressions; i++) {
            set = exprColumns[i].collectAllSubqueries(set);
        }

        if (queryCondition != null) {
            set = queryCondition.collectAllSubqueries(set);
        }

        for (int i = 0; i < rangeVariables.length; i++) {
            OrderedHashSet<TableDerived> temp =
                rangeVariables[i].getSubqueries();

            set = OrderedHashSet.addAll(set, temp);
        }

        return set;
    }

    public Table getBaseTable() {
        return baseTable;
    }

    public OrderedHashSet<Expression> collectOuterColumnExpressions(
            OrderedHashSet<Expression> set,
            OrderedHashSet<Expression> exclude) {

        set = collectAllExpressions(
            set,
            OpTypes.columnExpressionSet,
            OpTypes.subqueryAggregateExpressionSet);

        if (set == null) {
            return null;
        }

        for (int i = set.size() - 1; i >= 0; i--) {
            Expression col = set.get(i);

            if (ArrayUtil.find(rangeVariables, col.getRangeVariable()) >= 0) {
                set.remove(i);
            }

            if (exclude.contains(col)) {
                set.remove(i);
            }
        }

        if (set.isEmpty()) {
            set = null;
        }

        return set;
    }

    public OrderedHashSet<Expression> collectAllExpressions(
            OrderedHashSet<Expression> set,
            OrderedIntHashSet typeSet,
            OrderedIntHashSet stopAtTypeSet) {

        // including the aggregates
        for (int i = 0; i < indexLimitExpressions; i++) {
            set = exprColumns[i].collectAllExpressions(
                set,
                typeSet,
                stopAtTypeSet);
        }

        if (queryCondition != null) {
            set = queryCondition.collectAllExpressions(
                set,
                typeSet,
                stopAtTypeSet);
        }

        if (sortAndSlice.hasLimit()) {
            set = sortAndSlice.limitCondition.collectAllExpressions(
                set,
                typeSet,
                stopAtTypeSet);
        }

        for (int i = 0; i < rangeVariables.length; i++) {
            set = rangeVariables[i].collectAllExpressions(
                set,
                typeSet,
                stopAtTypeSet);
        }

        return set;
    }

    public void collectObjectNames(Set<HsqlName> set) {

        for (int i = 0; i < indexStartAggregates; i++) {
            exprColumns[i].collectObjectNames(set);
        }

        if (queryCondition != null) {
            queryCondition.collectObjectNames(set);
        }

        if (sortAndSlice.hasLimit()) {
            sortAndSlice.limitCondition.collectObjectNames(set);
        }

        for (int i = 0, len = rangeVariables.length; i < len; i++) {
            HsqlName name = rangeVariables[i].getTable().getName();

            set.add(name);
        }
    }

    public void replaceColumnReferences(
            Session session,
            RangeVariable range,
            Expression[] list) {

        // including the aggregates
        for (int i = 0; i < indexLimitExpressions; i++) {
            exprColumns[i] = exprColumns[i].replaceColumnReferences(
                session,
                range,
                list);
        }

        if (queryCondition != null) {
            queryCondition = queryCondition.replaceColumnReferences(
                session,
                range,
                list);
        }

        if (sortAndSlice.hasLimit()) {
            sortAndSlice.limitCondition.replaceColumnReferences(
                session,
                range,
                list);
        }

        for (int i = 0, len = rangeVariables.length; i < len; i++) {
            rangeVariables[i].replaceColumnReferences(session, range, list);
        }
    }

    public void replaceRangeVariables(
            RangeVariable[] ranges,
            RangeVariable[] newRanges) {

        for (int i = 0; i < indexStartAggregates; i++) {
            exprColumns[i].replaceRangeVariables(ranges, newRanges);
        }

        if (queryCondition != null) {
            queryCondition.replaceRangeVariables(ranges, newRanges);
        }

        if (sortAndSlice.hasLimit()) {
            sortAndSlice.limitCondition.replaceRangeVariables(
                ranges,
                newRanges);
        }

        for (int i = 0, len = rangeVariables.length; i < len; i++) {
            rangeVariables[i].getSubqueries();
        }
    }

    public void replaceExpressions(
            OrderedHashSet<Expression> expressions,
            int resultRangePosition) {

        // including the aggregates
        for (int i = 0; i < indexLimitExpressions; i++) {
            exprColumns[i] = exprColumns[i].replaceExpressions(
                expressions,
                resultRangePosition);
        }

        if (queryCondition != null) {
            queryCondition = queryCondition.replaceExpressions(
                expressions,
                resultRangePosition);
        }

        if (sortAndSlice.hasLimit()) {
            sortAndSlice.limitCondition.replaceExpressions(
                expressions,
                resultRangePosition);
        }

        for (int i = 0, len = rangeVariables.length; i < len; i++) {
            rangeVariables[i].replaceExpressions(
                expressions,
                resultRangePosition);
        }
    }

    /**
     * Not for views. Only used on root node.
     */
    public void setReturningResult() {

        setReturningResultSet();

        acceptsSequences = true;
        isTopLevel       = true;
    }

    void setReturningResultSet() {
        persistenceScope = TableBase.SCOPE_SESSION;
    }

    public boolean isSingleColumn() {
        return indexLimitVisible == 1;
    }

    public String[] getColumnNames() {

        String[] names = new String[indexLimitVisible];

        for (int i = 0; i < indexLimitVisible; i++) {
            names[i] = exprColumns[i].getAlias();
        }

        return names;
    }

    public Type[] getColumnTypes() {

        if (resultColumnTypes.length == indexLimitVisible) {
            return resultColumnTypes;
        }

        Type[] types = new Type[indexLimitVisible];

        ArrayUtil.copyArray(resultColumnTypes, types, types.length);

        return types;
    }

    public int getColumnCount() {
        return indexLimitVisible;
    }

    public int[] getBaseTableColumnMap() {
        return columnMap;
    }

    Table getTargetTable() {
        return targetTable;
    }

    int[] getTargetTableColumnMap() {
        return targetColumnMap;
    }

    public Expression getCheckCondition() {
        return queryCondition;
    }

    void getBaseTableNames(OrderedHashSet<HsqlName> set) {

        for (int i = 0; i < rangeVariables.length; i++) {
            Table    rangeTable = rangeVariables[i].rangeTable;
            HsqlName name       = rangeTable.getName();

            if (rangeTable.isView()) {
                continue;
            }

            if (rangeTable.isDataReadOnly() || rangeTable.isTemp()) {
                continue;
            }

            if (name.schema == SqlInvariants.SYSTEM_SCHEMA_HSQLNAME) {
                continue;
            }

            set.add(name);
        }
    }

    boolean isEquivalent(QueryExpression other) {

        if (this == other) {
            return true;
        }

        if (!(other instanceof QuerySpecification)) {
            return false;
        }

        QuerySpecification otherSpec = (QuerySpecification) other;

        if (isDistinctSelect != otherSpec.isDistinctSelect
                || isAggregated != otherSpec.isAggregated
                || isGrouped != otherSpec.isGrouped
                || isGroupingSets
                || otherSpec.isGroupingSets
                || indexLimitVisible != otherSpec.indexLimitVisible
                || groupByColumnCount != otherSpec.groupByColumnCount
                || havingColumnCount != otherSpec.havingColumnCount
                || !sortAndSlice.isEquivalent(otherSpec.sortAndSlice)) {
            return false;
        }

        if (!Expression.equals(exprColumns, otherSpec.exprColumns)) {
            return false;
        }

        if (!Expression.equals(queryCondition, otherSpec.queryCondition)) {
            return false;
        }

        if (rangeVariables.length != otherSpec.rangeVariables.length) {
            return false;
        }

        for (int i = 0; i < rangeVariables.length; i++) {
            if (!rangeVariables[i].isEquivalent(otherSpec.rangeVariables[i])) {
                return false;
            }
        }

        return true;
    }
}
