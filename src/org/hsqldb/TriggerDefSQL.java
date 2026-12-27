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
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.result.Result;

/**
 * Implementation of SQL TRIGGER objects.<p>
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.3
 * @since 1.9.0
 */
public class TriggerDefSQL extends TriggerDef {

    public TriggerDefSQL(
            HsqlNameManager.HsqlName name,
            int when,
            int operation,
            boolean forEachRow,
            Table table,
            Table[] transitions,
            RangeVariable[] rangeVars,
            StatementExpression condition,
            int[] updateColumns,
            Routine routine) {

        super(
            name,
            when,
            operation,
            forEachRow,
            table,
            transitions,
            rangeVars,
            condition,
            updateColumns);

        this.routine = routine;
    }

    public OrderedHashSet<HsqlName> getReferences() {

        OrderedHashSet<HsqlName> set = super.getReferences();

        set.addAll(routine.getReferences());

        return set;
    }

    public void compile(Session session, SchemaObject parentObject) {
        super.compile(session, parentObject);
        compileRoutine(session, routine);
    }

    /**
     * A statement of an INSTEAD OF trigger that does the operation of the
     * trigger on the view of the trigger changes the table of the view, the
     * same as when the trigger was created. It doesn't fire the trigger again.
     */
    private void compileRoutine(Session session, Routine routine) {

        View view = table.isView()
                    ? (View) table
                    : null;

        if (view == null || !view.hasInsteadOfTrigger(operationType)) {
            routine.compile(session, this);

            return;
        }

        view.setInsteadOfTrigger(operationType, false);

        try {
            routine.compile(session, this);
        } finally {
            view.setInsteadOfTrigger(operationType, true);
        }
    }

    void setTable(Table newTable) {
        super.setTable(newTable);

        routine.triggerTable = newTable;
    }

    void checkTable(Session session, Table newTable, RangeVariable[] ranges) {

        super.checkTable(session, newTable, ranges);

        Routine newRoutine = new Routine(
            newTable,
            ranges,
            routine.dataImpact,
            routine.triggerType,
            routine.triggerOperation);

        newRoutine.setProcedure(routine.statement);
        compileRoutine(session, newRoutine);
    }

    public String getClassName() {
        return null;
    }

    public boolean hasOldTable() {
        return transitions[OLD_TABLE] != null;
    }

    public boolean hasNewTable() {
        return transitions[NEW_TABLE] != null;
    }

    synchronized void pushPair(
            Session session,
            Object[] oldData,
            Object[] newData) {

        Result result      = Result.updateZeroResult;
        long   noDataState = session.getNoDataState();

        session.sessionContext.push();

        try {
            if (rangeVars[OLD_ROW] != null || rangeVars[NEW_ROW] != null) {
                session.sessionContext.triggerArguments = new Object[][] {
                    oldData, newData
                };
            }

            if (testCondition(session)) {
                int variableCount = routine.getVariableCount();

                session.sessionContext.routineVariables =
                    new Object[variableCount];
                result = routine.statement.execute(session);
            }
        } finally {
            session.sessionContext.pop();
            session.removeNoDataConditions(noDataState);
        }

        if (result.isError()) {
            throw result.getException();
        }
    }

    public String getSQL() {

        StringBuilder sb = getSQLMain();

        sb.append(routine.statement.getSQL());

        return sb.toString();
    }
}
