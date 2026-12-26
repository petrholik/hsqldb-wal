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

import java.util.function.Predicate;

import org.hsqldb.lib.OrderedHashSet;

/**
 * How the rows with one key stand when the changes of all sessions are taken
 * into account.<p>
 *
 * A session of MVCC reads the rows of its snapshot. This is not enough to check
 * a foreign key, where the changes that the other sessions have made since the
 * snapshot, or have not committed yet, decide if a key exists and if a row
 * references it.
 */
final class KeyVersions implements Predicate<Row> {

    private final Session session;
    private final boolean isParent;
    private final int[]   keyColumns;

    /** a row that is not changed by any other session */
    private boolean exists;

    /** a row that the session reads in its snapshot */
    private boolean isVisible;

    /** a row that was committed later than the snapshot */
    private boolean isNew;

    /** the session that has deleted or updated the row of the key */
    private Session changing;

    /**
     * another session has deleted a row, or changed its key. The key may be
     * missing at the end of its transaction even when the session has added it
     * again, because it can go back to a savepoint.
     */
    private boolean isRemoved;

    /**
     * the sessions that have added a row, and those that have not changed it
     * later. A row that was deleted can come back in the same way.
     */
    private final OrderedHashSet<Session> adding    = new OrderedHashSet<>();
    private final OrderedHashSet<Session> remaining = new OrderedHashSet<>();

    KeyVersions(Session session, boolean isParent, int[] keyColumns) {
        this.session    = session;
        this.isParent   = isParent;
        this.keyColumns = keyColumns;
    }

    /** the rows of the table that the constraint references */
    static KeyVersions ofParent(
            Session session,
            Constraint c,
            Object[] data,
            int[] dataColumns) {

        KeyVersions versions = new KeyVersions(session, true, c.core.mainCols);

        c.core.mainIndex.forEachVersion(
            session,
            c.core.mainTable.getRowStore(session),
            data,
            dataColumns,
            versions);

        return versions;
    }

    /** the rows that reference the row by the constraint */
    static KeyVersions ofReferences(
            Session session,
            Constraint c,
            Object[] data) {

        KeyVersions versions = new KeyVersions(session, false, c.core.refCols);

        c.core.refIndex.forEachVersion(
            session,
            c.core.refTable.getRowStore(session),
            data,
            c.core.mainCols,
            versions);

        return versions;
    }

    /** all rows of the table */
    static KeyVersions ofTable(Session session, Table table) {

        KeyVersions versions = new KeyVersions(session, false, new int[0]);

        table.getPrimaryIndex()
             .forEachVersion(
                 session,
                 table.getRowStore(session),
                 null,
                 new int[0],
                 versions);

        return versions;
    }

    /** adds a row, returns false when the other rows are not needed */
    public boolean test(Row row) {

        // the historic rows of a system versioned table are not referenced
        if (keyColumns.length > 0 && !row.isCurrentSystemVersion()) {
            return true;
        }

        RowAction action = row.rowAction;

        if (action == null) {
            exists    = true;
            isVisible = true;
        } else {
            action.addVersion(session, keyColumns, this);
        }

        return isParent
               ? !(exists && isVisible)
               : !hasHiddenRow();
    }

    /** a row that is deleted for good, but may still be in the snapshot */
    void addRemoved(boolean isVisible) {
        this.isVisible |= isVisible;
    }

    void add(
            Session adding,
            Session removing,
            boolean keepsKey,
            boolean isVisible) {

        this.isVisible |= isVisible;

        if (removing != null && !keepsKey) {
            isRemoved = true;
        }

        if (adding != null) {
            this.adding.add(adding);

            if (removing == null) {
                this.remaining.add(adding);
            }
        } else {
            if (removing == null) {
                exists = true;
            } else {
                changing = removing;
            }

            if (!isVisible) {
                isNew = true;
            }
        }
    }

    boolean isVisible() {
        return isVisible;
    }

    /**
     * Returns true when there is a row with the key, whether the other sessions
     * commit their changes or roll them back. This is right also when one of
     * them ends while the rows are read.
     */
    boolean hasRow() {
        return exists
               || changing != null
                  && !isRemoved
                  && remaining.contains(changing);
    }

    /**
     * Returns true when the key exists, whether the other sessions commit their
     * changes or roll them back, all or a part of them. A key is unique,
     * therefore only one session can have changed it. The new version of an
     * updated row may not be there yet. No session may end while the rows are
     * read.
     */
    boolean exists() {
        return exists || changing != null && !isRemoved;
    }

    /** Returns the session that decides if the key will exist, or null */
    Session getChangingSession() {
        return exists()
               ? null
               : changing;
    }

    /** Returns a session that has added a row that is not committed, or null */
    Session getAddingSession() {
        return adding.isEmpty()
               ? null
               : adding.get(0);
    }

    /** Returns true when there may be a row that the session does not read */
    boolean hasHiddenRow() {
        return isNew || !adding.isEmpty();
    }
}
