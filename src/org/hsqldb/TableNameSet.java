/* Copyright (c) 2026, Holik Labs s.r.o.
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
 * Neither the name of Holik Labs s.r.o. nor the names of its contributors
 * may be used to endorse or promote products derived from this software
 * without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL HOLIK LABS S.R.O. OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 */
package org.hsqldb;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.lib.OrderedHashSet;

/**
 * Collects the names of the tables that a statement reads or changes. The
 * routines and triggers that it executes are collected first, as each of them
 * can execute others, or itself. Their tables are those of the current
 * definitions: a trigger can be created after the routine that fires it.
 */
class TableNameSet extends OrderedHashSet<HsqlName> {

    private final OrderedHashSet<Routine> routines = new OrderedHashSet<>();

    void addRoutine(Routine routine) {
        if (routine.getProcedure() != null) {
            routines.add(routine);
        }
    }

    void addRoutines(Routine[] list) {
        for (int i = 0; i < list.length; i++) {
            addRoutine(list[i]);
        }
    }

    /**
     * Adds the tables of the collected routines.
     */
    void addTablesOfRoutines(SchemaManager schemaManager, boolean write) {
        for (int i = 0; i < routines.size(); i++) {
            addAll(schemaManager.getTableNames(routines.get(i), write));
        }
    }

    HsqlName[] getNames() {

        HsqlName[] names = new HsqlName[size()];

        toArray(names);

        return names;
    }

    /**
     * Returns the tables that a routine reads or changes, together with those
     * of all routines and triggers that it executes.
     */
    static HsqlName[] getTableNames(Routine routine, boolean write) {

        TableNameSet set = new TableNameSet();

        set.addRoutine(routine);

        // the statements add more routines
        for (int i = 0; i < set.routines.size(); i++) {
            Statement statement = set.routines.get(i).getProcedure();

            if (write) {
                statement.collectTableNamesForWrite(set);
            } else {
                statement.collectTableNamesForRead(set);
            }
        }

        return set.getNames();
    }
}
