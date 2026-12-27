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
import org.hsqldb.RangeGroup.RangeGroupSimple;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.lib.ArrayUtil;
import org.hsqldb.lib.HashMap;
import org.hsqldb.lib.HsqlDeque;
import org.hsqldb.lib.List;
import org.hsqldb.lib.LongDeque;
import org.hsqldb.lib.OrderedHashMap;
import org.hsqldb.map.ValuePool;
import org.hsqldb.navigator.RangeIterator;
import org.hsqldb.navigator.RowSetNavigatorDataChange;
import org.hsqldb.navigator.RowSetNavigatorDataChangeMemory;
import org.hsqldb.result.Result;

/**
 * Session execution context and temporary data structures
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.3
 * @since 1.9.0
 */
public class SessionContext {

    Session session;

    //
    public boolean isAutoCommit;
    boolean        isReadOnly;
    boolean        noSQL;
    int            autoCommitRows;
    int            currentMaxRows;

    //
    OrderedHashMap<String, ColumnSchema> sessionVariables;
    RangeVariable[]                      sessionVariablesRange;

    // the values of the session variables, also read by other sessions
    private volatile Object[] sessionVariableValues =
        ValuePool.emptyObjectArray;
    RangeGroup[]                         sessionVariableRangeGroups;

    //
    private HsqlDeque<Object> stack;

    //
    Object[]   diagnosticsVariables = ValuePool.emptyObjectArray;
    Object[]   routineArguments     = ValuePool.emptyObjectArray;
    Object[]   routineVariables     = ValuePool.emptyObjectArray;
    Result[]   routineCursors       = Result.emptyArray;
    Object[]   dynamicArguments     = ValuePool.emptyObjectArray;
    Object[][] triggerArguments     = null;
    public int depth;
    boolean    isInRoutine;

    //
    Number                          lastIdentity = ValuePool.INTEGER_0;
    OrderedHashMap<String, Integer> savepoints;
    LongDeque                       savepointTimestamps;

    // number of row actions and timestamp at the start of executing blocks
    HashMap<StatementCompound, long[]> undoPoints = new HashMap<>();

    // range variable data
    RangeIterator[] rangeIterators;

    // the values of sequences for the present row or statement
    HashMap<HsqlName, Number> sequenceMap;

    // grouping sets data
    GroupSet groupSet;
    List     currentGroup;

    // session tables
    OrderedHashMap<String, Table> sessionTables;
    OrderedHashMap<String, Table> popSessionTables;

    //
    public volatile Statement currentStatement;
    public volatile boolean   invalidStatement;

    //
    public int rownum;

    /**
     * Reusable set of all FK constraints that have so far been enforced while
     * a cascading insert or delete is in progress.
     */
    StatementResultUpdate rowUpdateStatement = new StatementResultUpdate();

    //

    /**
     * Creates a new instance of CompiledStatementExecutor.
     *
     * @param session the context in which to perform the execution
     */
    SessionContext(Session session) {

        this.session          = session;
        diagnosticsVariables =
            new Object[ExpressionColumn.diagnosticsVariableTokens.length];
        rangeIterators        = new RangeIterator[8];
        savepoints            = new OrderedHashMap<>(4);
        savepointTimestamps   = new LongDeque();
        sessionVariables      = new OrderedHashMap<>();
        sessionVariablesRange = new RangeVariable[1];
        sessionVariablesRange[0] = new RangeVariable(
            sessionVariables,
            null,
            true,
            RangeVariable.VARIALBE_RANGE);
        sessionVariableRangeGroups = new RangeGroup[]{ new RangeGroupSimple(
            sessionVariablesRange,
            true) };
        isAutoCommit          = false;
        isReadOnly            = false;
        noSQL                 = false;
        isInRoutine           = false;
    }

    void resetStack() {
        while (depth > 0) {
            pop(isInRoutine);
        }
    }

    public void push() {
        push(false);
    }

    private void push(boolean isRoutine) {

        if (depth > 256) {
            throw Error.error(ErrorCode.X_22522);
        }

        session.sessionData.persistentStoreCollection.push(isRoutine);

        if (stack == null) {
            stack = new HsqlDeque<>();
        }

        stack.add(diagnosticsVariables);
        stack.add(dynamicArguments);
        stack.add(routineArguments);
        stack.add(triggerArguments);
        stack.add(routineVariables);
        stack.add(routineCursors);
        stack.add(rangeIterators);
        stack.add(savepoints);
        stack.add(savepointTimestamps);
        stack.add(lastIdentity);
        stack.add(isAutoCommit);
        stack.add(isReadOnly);
        stack.add(noSQL);
        stack.add(isInRoutine);
        stack.add(ValuePool.getInt(currentMaxRows));
        stack.add(ValuePool.getInt(rownum));
        stack.add(currentStatement);
        stack.add(sequenceMap);

        //
        sequenceMap = null;
        diagnosticsVariables =
            new Object[ExpressionColumn.diagnosticsVariableTokens.length];
        rangeIterators      = new RangeIterator[8];
        savepoints          = new OrderedHashMap<>(4);
        savepointTimestamps = new LongDeque();
        isAutoCommit        = false;
        currentMaxRows      = 0;
        isInRoutine         = Boolean.valueOf(isRoutine);

        depth++;
    }

    public void pop() {
        pop(false);
    }

    private void pop(boolean isRoutine) {

        session.sessionData.persistentStoreCollection.pop(isRoutine);

        sequenceMap = (HashMap<HsqlName, Number>) stack.removeLast();
        currentStatement     = (Statement) stack.removeLast();
        rownum               = ((Integer) stack.removeLast()).intValue();
        currentMaxRows       = ((Integer) stack.removeLast()).intValue();
        isInRoutine          = (Boolean) stack.removeLast();
        noSQL                = (Boolean) stack.removeLast();
        isReadOnly           = (Boolean) stack.removeLast();
        isAutoCommit         = (Boolean) stack.removeLast();
        lastIdentity         = (Number) stack.removeLast();
        savepointTimestamps  = (LongDeque) stack.removeLast();
        savepoints = (OrderedHashMap<String, Integer>) stack.removeLast();
        rangeIterators       = (RangeIterator[]) stack.removeLast();
        routineCursors       = (Result[]) stack.removeLast();
        routineVariables     = (Object[]) stack.removeLast();
        triggerArguments     = ((Object[][]) stack.removeLast());
        routineArguments     = (Object[]) stack.removeLast();
        dynamicArguments     = (Object[]) stack.removeLast();
        diagnosticsVariables = (Object[]) stack.removeLast();

        depth--;
    }

    public void pushRoutineInvocation() {
        push(true);
    }

    public void popRoutineInvocation() {
        pop(true);
    }

    public void pushDynamicArguments(Object[] args) {
        push();

        dynamicArguments = args;
    }

    public void pushStatementState() {

        if (stack == null) {
            stack = new HsqlDeque<>();
        }

        stack.addLast(ValuePool.getInt(rownum));
        stack.addLast(sequenceMap);

        // the subquery has its own rows
        sequenceMap = null;
    }

    public void popStatementState() {
        sequenceMap = (HashMap<HsqlName, Number>) stack.removeLast();
        rownum      = ((Integer) stack.removeLast()).intValue();
    }

    public void setDynamicArguments(Object[] args) {
        dynamicArguments = args;
    }

    RowSetNavigatorDataChange getRowSetDataChange() {
        return new RowSetNavigatorDataChangeMemory(session);
    }

    void clearStructures(StatementDMQL cs) {

        int count = cs.rangeIteratorCount;

        if (count > rangeIterators.length) {
            count = rangeIterators.length;
        }

        for (int i = 0; i < count; i++) {
            if (rangeIterators[i] != null) {
                rangeIterators[i].release();

                rangeIterators[i] = null;
            }
        }
    }

    RangeIterator checkIterator = new RangeVariable.RangeIteratorCheck();

    public RangeIterator getCheckIterator(RangeVariable rangeVariable) {

        int position = rangeVariable.rangePosition;

        if (position >= rangeIterators.length) {
            int size = (int) ArrayUtil.getBinaryNormalisedCeiling(position + 1);

            rangeIterators = (RangeIterator[]) ArrayUtil.resizeArray(
                rangeIterators,
                size);
        }

        rangeIterators[position] = checkIterator;

        return checkIterator;
    }

    public void setRangeIterator(RangeIterator iterator) {

        int position = iterator.getRangePosition();

        if (position >= rangeIterators.length) {
            int size = (int) ArrayUtil.getBinaryNormalisedCeiling(position + 1);

            rangeIterators = (RangeIterator[]) ArrayUtil.resizeArray(
                rangeIterators,
                size);
        }

        rangeIterators[position] = iterator;
    }

    public RangeIterator getRangeIterator(int position) {

        RangeIterator[] ranges = rangeIterators;

        if (stack != null) {
            for (int i = 0; i < stack.size(); i++) {
                Object o = stack.get(i);

                if (o instanceof RangeIterator[]) {
                    ranges = (RangeIterator[]) o;
                    break;
                }
            }
        }

        return ranges[position];
    }

    public void unsetRangeIterator(RangeIterator iterator) {
        int position = iterator.getRangePosition();

        rangeIterators[position] = null;
    }

    public void setGroupSet(GroupSet set) {
        groupSet = set;
    }

    public GroupSet getGroupSet() {
        return groupSet;
    }

    public List getGroup() {
        return currentGroup;
    }

    public void setGroup(List group) {
        currentGroup = group;
    }

    public void addSessionVariable(ColumnSchema variable) {

        int index = sessionVariables.size();

        if (!sessionVariables.add(variable.getName().name, variable)) {
            throw Error.error(ErrorCode.X_42504);
        }

        Object[] vars = new Object[sessionVariables.size()];

        ArrayUtil.copyArray(routineVariables, vars, routineVariables.length);

        routineVariables        = vars;
        routineVariables[index] = variable.getDefaultValue(session);
        sessionVariableValues   = vars;
    }

    Object[] getSessionVariableValues() {
        return sessionVariableValues;
    }

    /** Returns true if the session has variables or tables of its own. */
    boolean hasDefinitions() {
        return !sessionVariables.isEmpty()
               || (sessionTables != null && !sessionTables.isEmpty());
    }

    public void pushRoutineTables() {
        popSessionTables = sessionTables;
        sessionTables    = new OrderedHashMap<>();
    }

    public void popRoutineTables() {
        sessionTables.clear();

        sessionTables = popSessionTables;
    }

    public void addSessionTable(Table table) {

        if (sessionTables == null) {
            sessionTables = new OrderedHashMap<>();
        }

        if (sessionTables.containsKey(table.getName().name)) {
            throw Error.error(ErrorCode.X_42504);
        }

        sessionTables.add(table.getName().name, table);
    }

    public void setSessionTables(Table[] tables) {}

    public Table findSessionTable(String name) {

        if (sessionTables == null) {
            return null;
        }

        return sessionTables.get(name);
    }

    public void dropSessionTable(String name) {
        sessionTables.remove(name);
    }
}
