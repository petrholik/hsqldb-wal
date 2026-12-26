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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Foreign keys in MVCC, when a transaction has changed the same row several
 * times and then ends, or goes back to a savepoint. All sequences of changes
 * are compared with a simple model, the list of the keys of the row.
 */
@ForSubject(KeyVersions.class)
public class ForeignKeyMvccSequenceTest extends TestCase {

    private static final int LENGTH = 4;

    /** the statements, with the state of the row before and after them */
    private static final String[][] PARENT = {
        { "*", "UPDATE p SET v = v + 1 WHERE v < 100", "=" },
        { "*", "UPDATE p SET id = id, u = u WHERE v < 100", "=" },
        { "*", "DELETE FROM p WHERE v < 100", "-" },
        { "-", "INSERT INTO p VALUES (2, 20, 0)", "2 20" },
        { "2 20", "UPDATE p SET id = 5, u = 50 WHERE id = 2", "5 50" },
        { "5 50", "UPDATE p SET id = 2, u = 20 WHERE id = 5", "2 20" },
        { "2 20", "UPDATE p SET id = 5, v = 3 WHERE id = 2", "5 20" },
        { "5 20", "UPDATE p SET id = 2 WHERE id = 5", "2 20" },
        { "5 20", "UPDATE p SET u = 50 WHERE id = 5", "5 50" }
    };
    private static final String[][] CHILD = {
        { "*", "UPDATE c SET v = v + 1", "=" },
        { "*", "UPDATE c SET f = f, v = 2", "=" },
        { "*", "DELETE FROM c", "-" },
        { "-", "INSERT INTO c VALUES (1, 2, 20, 0)", "2 20" },
        { "2 20", "UPDATE c SET f = 1, g = 10", "1 10" },
        { "1 10", "UPDATE c SET f = 2, g = 20", "2 20" },
        { "2 20", "UPDATE c SET f = NULL", "null 20" },
        { "null 20", "UPDATE c SET f = 2", "2 20" }
    };
    private static final int[] ISOLATIONS = {
        Connection.TRANSACTION_READ_COMMITTED,
        Connection.TRANSACTION_SERIALIZABLE
    };

    private ExecutorService executor;
    private Connection      a;
    private Connection      b;
    private Statement       s;
    private int             count;

    protected void setUp() throws Exception {

        String url = "jdbc:hsqldb:mem:fkmvccsequence";

        executor = Executors.newCachedThreadPool();
        a        = DriverManager.getConnection(url, "SA", "");
        b        = DriverManager.getConnection(url, "SA", "");
        s        = DriverManager.getConnection(url, "SA", "")
                                .createStatement();

        s.execute("SET DATABASE TRANSACTION CONTROL MVCC");
        s.execute("CREATE TABLE p(id INT PRIMARY KEY, u INT UNIQUE, v INT)");
        s.execute("CREATE TABLE c(id INT PRIMARY KEY, f INT REFERENCES p(id),"
                  + " g INT REFERENCES p(u), v INT)");
        a.setAutoCommit(false);
        b.setAutoCommit(false);
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
        executor.shutdownNow();
    }

    /** a sequence of changes, and the states of the row after each of them */
    private static class Sequence {

        final List<String> statements = new ArrayList<>();
        final List<String> states     = new ArrayList<>();

        Sequence(String state) {
            states.add(state);
        }

        Sequence(Sequence other, String statement, String state) {

            statements.addAll(other.statements);
            states.addAll(other.states);
            statements.add(statement);
            states.add(state);
        }

        String last() {
            return states.get(states.size() - 1);
        }

        /** all ways to end the transaction */
        List<String> ends() {

            List<String> ends = new ArrayList<>();

            ends.add("COMMIT");
            ends.add("ROLLBACK");

            for (int i = 0; i < statements.size(); i++) {
                ends.add("ROLLBACK TO SAVEPOINT s" + i);
            }

            return ends;
        }

        /** the state of the row after the end of the transaction */
        String state(String end) {

            return end.equals("COMMIT")
                   ? last()
                   : end.equals("ROLLBACK")
                     ? states.get(0)
                     : states.get(Integer.parseInt(
                         end.substring(end.length() - 1)));
        }
    }

    private static List<Sequence> sequences(String[][] changes, String start) {

        List<Sequence> list = new ArrayList<>();

        list.add(new Sequence(start));

        for (int i = 0; i < list.size(); i++) {
            Sequence sequence = list.get(i);

            if (sequence.statements.size() == LENGTH) {
                break;
            }

            for (String[] change : changes) {
                String  state    = sequence.last();
                boolean possible = change[0].equals("*")
                                   ? !state.equals("-")
                                   : change[0].equals(state);

                if (possible) {
                    list.add(new Sequence(sequence, change[1],
                                          change[2].equals("=")
                                          ? state
                                          : change[2]));
                }
            }
        }

        return list;
    }

    /**
     * Executes the changes in a, then the statement in b, and then ends a.
     * Returns the result of b, and if b has waited.
     */
    private String run(Sequence sequence, String sql, String end,
                       int isolation) throws Exception {

        count++;

        a.setTransactionIsolation(isolation);
        b.setTransactionIsolation(isolation);

        // the snapshot of b is older than the changes
        try (Statement st = b.createStatement()) {
            st.executeQuery("SELECT COUNT(*) FROM p");
        }

        try (Statement st = a.createStatement()) {
            for (int i = 0; i < sequence.statements.size(); i++) {
                String change = sequence.statements.get(i);

                st.execute("SAVEPOINT s" + i);
                assertEquals(change + sequence.statements, 1,
                             st.executeUpdate(change));
            }
        }

        Future<String> future = executor.submit(() -> {
            try (Statement st = b.createStatement()) {
                st.execute(sql);

                return "ok";
            } catch (SQLException e) {
                return e.getSQLState();
            }
        });
        Session session = (Session) b.unwrap(JDBCConnection.class)
                                     .getSession();
        String  waits   = "";

        for (int i = 0; !future.isDone(); i++) {
            if (session.latch.getCount() > 0) {
                waits = "waits ";
                break;
            }

            assertTrue(i < 100000);
            Thread.sleep(0, 100000);
        }

        try (Statement st = a.createStatement()) {
            st.execute(end);
        }

        a.commit();

        String result = waits + future.get(20, TimeUnit.SECONDS);

        b.commit();

        for (String orphans : new String[] {
            "SELECT * FROM c WHERE f IS NOT NULL AND f NOT IN (SELECT id FROM"
            + " p)",
            "SELECT * FROM c WHERE g IS NOT NULL AND g NOT IN (SELECT u FROM"
            + " p)"
        }) {
            try (ResultSet rs = s.executeQuery(orphans)) {
                if (rs.next()) {
                    result += " orphan";
                }
            }
        }

        return result;
    }

    private void reset(String parent, String child) throws SQLException {

        s.execute("DELETE FROM c");
        s.execute("DELETE FROM p");
        s.execute("INSERT INTO p VALUES (1, 10, 100)");

        if (parent != null) {
            s.execute("INSERT INTO p VALUES " + parent);
        }

        if (child != null) {
            s.execute("INSERT INTO c VALUES " + child);
        }
    }

    private void check(String expected, Sequence sequence, String sql,
                       String end, int isolation) throws Exception {
        assertEquals(sequence.statements + " / " + sql + " / " + end + " / "
                     + isolation, expected, run(sequence, sql, end, isolation));
    }

    private static boolean hasKey(String state, int column) {
        return !state.equals("-")
               && state.split(" ")[column].equals(column == 0 ? "2" : "20");
    }

    /**
     * The key can be referenced at once when the other transaction has never
     * removed it, because it can go back to each of its savepoints.
     */
    public void testAddReference() throws Exception {

        for (Sequence sequence : sequences(PARENT, "2 20")) {
            for (int column = 0; column < 2; column++) {
                String  sql    = column == 0
                                 ? "INSERT INTO c VALUES (7, 2, NULL, 0)"
                                 : "INSERT INTO c VALUES (7, NULL, 20, 0)";
                boolean exists = true;

                for (String state : sequence.states) {
                    exists &= hasKey(state, column);
                }

                for (int isolation : ISOLATIONS) {
                    boolean snapshot = isolation
                                       == Connection.TRANSACTION_SERIALIZABLE;

                    for (String end : sequence.ends()) {
                        reset("(2, 20, 0)", null);
                        check(exists ? "ok"
                                     : snapshot ? "40001"
                                     : hasKey(sequence.state(end), column)
                                       ? "waits ok"
                                       : "waits 23503",
                              sequence, sql, end, isolation);
                    }
                }
            }
        }

        assertTrue(String.valueOf(count), count > 1000);
    }

    /** a key that has not been committed can not be referenced */
    public void testAddReferenceToNewKey() throws Exception {

        for (Sequence sequence : sequences(PARENT, "-")) {
            for (int isolation : ISOLATIONS) {
                for (String end : sequence.ends()) {
                    reset(null, null);
                    check("23503", sequence, "INSERT INTO c VALUES (7, 2, 20,"
                          + " 0)", end, isolation);
                }
            }
        }
    }

    /**
     * The other transaction ends when a part of the versions of the row is
     * read. The rows are read in both directions, because the order of the
     * versions depends on their positions in the file.
     */
    public void testEndWhileReading() throws Exception {

        for (boolean isParent : new boolean[]{ true, false }) {
            for (Sequence sequence : sequences(isParent ? PARENT : CHILD,
                                               "2 20")) {
                if (sequence.statements.size() == LENGTH) {
                    break;
                }

                for (String end : sequence.ends()) {
                    for (int split = 0; split <= LENGTH; split++) {
                        checkEnd(sequence, isParent, true, split, end);
                        checkEnd(sequence, isParent, false, split, end);
                    }
                }
            }
        }
    }

    private void checkEnd(Sequence sequence, boolean isParent, boolean forward,
                          int split, String end) throws Exception {

        reset("(2, 20, 0)", isParent ? null : "(1, 2, 20, 0)");
        a.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
        b.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);

        // the changes are later than the last statement of b
        try (Statement st = b.createStatement();
                Statement change = a.createStatement()) {
            st.executeQuery("SELECT COUNT(*) FROM p");

            for (int i = 0; i < sequence.statements.size(); i++) {
                change.execute("SAVEPOINT s" + i);
                change.executeUpdate(sequence.statements.get(i));
            }

            Session session = (Session) b.unwrap(JDBCConnection.class)
                                         .getSession();
            Table   table   = session.database.schemaManager.getUserTable(
                "C", "PUBLIC");

            for (Constraint c : table.fkConstraints) {
                int         column   = c.core.refCols[0];
                KeyVersions versions = new KeyVersions(
                    session, isParent, isParent ? c.core.mainCols
                                                : c.core.refCols);
                List<Row>   rows     = new ArrayList<>();

                (isParent ? c.core.mainIndex : c.core.refIndex).forEachVersion(
                    session,
                    (isParent ? c.core.mainTable : table).getRowStore(session),
                    new Object[]{ column == 1 ? 2 : 20 }, new int[]{ 0 },
                    row -> rows.add(row));

                if (!forward) {
                    Collections.reverse(rows);
                }

                // the second constraint is read after the end
                for (int i = 0; i <= rows.size(); i++) {
                    if (i == Math.min(split, rows.size()) && column == 1) {
                        change.execute(end);
                        a.commit();
                    }

                    if (i < rows.size()) {
                        versions.test(rows.get(i));
                    }
                }

                boolean  exists  = hasKey(sequence.state(end), column - 1);
                String   message = sequence.statements + " / " + end + ' '
                                   + split + ' ' + forward + ' ' + column;

                if (isParent) {
                    assertFalse(message, versions.hasRow() && !exists);
                } else {

                    // a row that is visible is changed by the statement
                    assertFalse(message, exists && !versions.hasHiddenRow()
                                         && !versions.isVisible());
                }

                count++;
            }
        }

        a.commit();
        b.commit();
    }

    private static final String[] REMOVE = {
        "DELETE FROM p WHERE id = 2",
        "UPDATE p SET id = 6, u = 60 WHERE id = 2",
        "MERGE INTO p USING (VALUES (2)) x(i) ON p.id = x.i WHEN MATCHED THEN"
        + " DELETE"
    };

    /** a committed reference, the result depends on the other transaction */
    public void testRemoveKey() throws Exception {

        for (Sequence sequence : sequences(CHILD, "2 20")) {
            boolean changed = !sequence.statements.isEmpty();

            for (String sql : REMOVE) {
                for (int isolation : ISOLATIONS) {
                    boolean snapshot = isolation
                                       == Connection.TRANSACTION_SERIALIZABLE;

                    for (String end : sequence.ends()) {
                        reset("(2, 20, 0)", "(1, 2, 20, 0)");
                        check(!changed ? "23504"
                                       : snapshot ? "40001"
                                       : sequence.state(end).contains("2")
                                         ? "waits 23504"
                                         : "waits ok",
                              sequence, sql, end, isolation);
                    }
                }
            }
        }

        assertTrue(String.valueOf(count), count > 1000);
    }

    /** a reference that has not been committed */
    public void testRemoveKeyWithNewReference() throws Exception {

        for (Sequence sequence : sequences(CHILD, "-")) {
            boolean waits = false;

            // a reference that was deleted can come back
            for (String state : sequence.states) {
                waits |= state.contains("2");
            }

            for (String sql : REMOVE) {
                for (int isolation : ISOLATIONS) {
                    boolean snapshot = isolation
                                       == Connection.TRANSACTION_SERIALIZABLE;

                    for (String end : sequence.ends()) {
                        reset("(2, 20, 0)", null);
                        check(!waits ? "ok"
                                     : snapshot ? "40001"
                                     : sequence.state(end).contains("2")
                                       ? "waits 23504"
                                       : "waits ok",
                              sequence, sql, end, isolation);
                    }
                }
            }
        }

        assertTrue(String.valueOf(count), count > 1000);
    }
}
