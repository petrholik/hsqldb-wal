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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * What a transaction sees that began before another one committed its
 * changes, with all isolation levels and transaction models.
 */
@ForSubject(Session.class)
public class RepeatableReadTest extends TestCase {

    private static final String   URL    = "jdbc:hsqldb:mem:repeatable";
    private static final String[] MODELS = { "LOCKS", "MVLOCKS", "MVCC" };
    private static final int[]    LEVELS = {
        Connection.TRANSACTION_READ_COMMITTED,
        Connection.TRANSACTION_REPEATABLE_READ,
        Connection.TRANSACTION_SERIALIZABLE
    };

    // what the other transaction commits
    private static final String[] OTHER = {
        "UPDATE t SET v = v + 100 WHERE id = 1", "UPDATE t SET v = v + 100",
        "DELETE FROM t WHERE id = 1", "DELETE FROM t",
        "INSERT INTO t VALUES (4, 40)", "UPDATE t SET id = 4 WHERE id = 1",
        "MERGE INTO t USING (VALUES (1, 7), (5, 8)) x(a, b) ON id = a"
        + " WHEN MATCHED THEN UPDATE SET v = b WHEN NOT MATCHED THEN INSERT"
        + " VALUES (a, b)",
        "UPDATE t SET v = 11 WHERE id = 1; UPDATE t SET v = 12 WHERE id = 1",
        "DELETE FROM t WHERE id = 1; INSERT INTO t VALUES (1, 13)",
        "INSERT INTO t VALUES (4, 40); DELETE FROM t WHERE id = 4"
    };

    // then the first transaction does this and commits
    private static final String[] FIRST = {
        "SELECT * FROM t", "SELECT SUM(v) FROM t WHERE v > 5",
        "SELECT v FROM t WHERE id = 1", "SELECT f() FROM x",
        "UPDATE t SET v = v + 1 WHERE id = 1", "UPDATE t SET v = v + 1",
        "UPDATE t SET v = v + 1 WHERE id = 1; UPDATE t SET v = v + 1"
        + " WHERE id = 1",
        "DELETE FROM t WHERE id = 1", "DELETE FROM t",
        "INSERT INTO t VALUES (4, 41)", "INSERT INTO t VALUES (1, 14)",
        "UPDATE t SET id = id + 3", "UPDATE t SET v = f() WHERE id = 2",
        "INSERT INTO x SELECT id, v FROM t; SELECT SUM(b) FROM x",
        "MERGE INTO t USING (VALUES (1, 9), (4, 6)) x(a, b) ON id = a"
        + " WHEN MATCHED THEN UPDATE SET v = v + b WHEN NOT MATCHED THEN INSERT"
        + " VALUES (a, b)",
        "UPDATE x SET b = 1; SELECT * FROM t; UPDATE t SET v = v + 1"
    };

    //
    private Connection first;
    private Connection other;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        first = DriverManager.getConnection(URL, "SA", "");
        other = DriverManager.getConnection(URL, "SA", "");
    }

    protected void tearDown() throws Exception {

        first.rollback();
        first.setAutoCommit(true);
        first.createStatement().execute("SHUTDOWN");
        first.close();
        other.close();
        super.tearDown();
    }

    /**
     * With locks, a transaction locks what it reads, so it sees everything
     * that was committed before, as if it ran after the other one.
     */
    public void testMemoryTables() throws Exception {
        checkLocks("MEMORY");
    }

    public void testCachedTables() throws Exception {
        checkLocks("CACHED");
    }

    private void checkLocks(String type) throws Exception {

        for (int level : LEVELS) {
            for (String others : OTHER) {
                for (String statements : FIRST) {
                    String expected = run("LOCKS", type, level, others,
                                          statements, "", true);
                    String name = type + " " + level + " " + others + " | "
                                  + statements;

                    for (String before : new String[]{ "SELECT * FROM x",
                            "UPDATE x SET b = b", "SAVEPOINT p" }) {
                        assertEquals(name, expected,
                                     run("LOCKS", type, level, others,
                                         statements, before, false));
                        assertEquals(name, expected,
                                     run("MVLOCKS", type, level, others,
                                         statements, before, false));
                    }
                }
            }
        }
    }

    /**
     * With MVCC, and in read-only transactions with MVLOCKS, a transaction
     * sees only what was committed before it began, or before the statement
     * with READ COMMITTED. It never changes a row that it does not see.
     */
    public void testSnapshots() throws Exception {

        for (int level : LEVELS) {
            boolean snapshot = level != Connection.TRANSACTION_READ_COMMITTED;

            for (String others : OTHER) {
                for (String statements : FIRST) {
                    String name  = level + " " + others + " | " + statements;
                    String after = run("LOCKS", "MEMORY", level, others,
                                       statements, "", true);
                    String before = run("LOCKS", "MEMORY", level, "",
                                        statements, "", true);
                    String actual = run("MVCC", "MEMORY", level, others,
                                        statements, "SELECT * FROM x", false);

                    if (!snapshot) {
                        assertEquals(name, after, actual);
                    } else if (statements.startsWith("SELECT")) {
                        assertEquals(name, results(before), results(actual));
                    } else if (!actual.contains("40001")) {

                        // only if the rows are not the same ones
                        assertTrue(name + ": " + actual,
                                   results(before).equals(results(actual))
                                   || results(after).equals(results(actual)));
                    }

                    if (statements.startsWith("SELECT")) {
                        first.setReadOnly(true);

                        actual = run("MVLOCKS", "MEMORY", level, others,
                                     statements, "SELECT * FROM x", false);

                        assertEquals(name, results(snapshot
                                                   ? before
                                                   : after), results(actual));
                    }
                }
            }
        }
    }

    /** no change of a counter is lost */
    public void testCounter() throws Exception {

        for (String model : MODELS) {
            for (int level : LEVELS) {
                create(model, "MEMORY");

                Statement st = first.createStatement();
                Statement so = other.createStatement();
                int       n  = 0;

                first.setAutoCommit(false);
                first.setTransactionIsolation(level);

                for (int i = 0; i < 20; i++) {
                    st.executeQuery("SELECT * FROM x").close();
                    so.executeUpdate("UPDATE t SET v = v + 1 WHERE id = 1");

                    n++;

                    try {
                        st.executeUpdate("UPDATE t SET v = v + 1 WHERE id = 1");
                        first.commit();

                        n++;
                    } catch (SQLException e) {
                        assertEquals("40001", e.getSQLState());
                        first.rollback();
                    }
                }

                assertEquals(model + level, model.equals("MVCC")
                                            && level != LEVELS[0]
                                            ? 20
                                            : 40, n);
                assertEquals(model + level, n + "; ",
                             query(so, "SELECT v - 10 FROM t WHERE id = 1"));
            }
        }
    }

    private static String results(String result) {
        return result.substring(0, result.indexOf('#'));
    }

    private void create(String model, String type) throws SQLException {

        first.rollback();
        first.setAutoCommit(true);
        first.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);

        Statement st = first.createStatement();

        st.execute("DROP FUNCTION f IF EXISTS");
        st.execute("DROP TABLE t IF EXISTS");
        st.execute("DROP TABLE x IF EXISTS");
        st.execute("SET DATABASE TRANSACTION CONTROL " + model);
        st.execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, v INT)");
        st.execute("CREATE TABLE x(a INT, b INT)");
        st.execute("INSERT INTO t VALUES (1, 10), (2, 20), (3, 30)");
        st.execute("INSERT INTO x VALUES (0, 0)");
        st.execute("CREATE FUNCTION f() RETURNS INT READS SQL DATA"
                   + " RETURN (SELECT SUM(v) FROM t)");
        st.close();
    }

    /** the results of the first transaction, then # and the rows at the end */
    private String run(
            String model,
            String type,
            int level,
            String others,
            String statements,
            String before,
            boolean serial)
            throws SQLException {

        boolean readOnly = first.isReadOnly();

        first.setReadOnly(false);
        create(model, type);
        first.setReadOnly(readOnly);

        Statement     st     = first.createStatement();
        Statement     so     = other.createStatement();
        StringBuilder result = new StringBuilder();

        first.setTransactionIsolation(level);
        first.setAutoCommit(false);

        if (before.startsWith("SAVEPOINT")) {
            first.setSavepoint("p");
        } else if (!serial) {
            st.execute(before);
        }

        if (others.length() > 0) {
            for (String sql : others.split("; ")) {
                so.executeUpdate(sql);
            }
        }

        try {
            for (String sql : statements.split("; ")) {
                if (sql.startsWith("SELECT")) {
                    result.append(query(st, sql)).append("/ ");
                } else {
                    result.append(st.executeUpdate(sql)).append("/ ");
                }
            }

            first.commit();
        } catch (SQLException e) {
            result.append(e.getSQLState());
            first.rollback();
        }

        first.setReadOnly(false);
        st.close();

        result.append('#').append(query(so, "SELECT * FROM t"));
        so.close();

        return result.toString();
    }

    private static String query(Statement st, String sql) throws SQLException {

        StringBuilder rows = new StringBuilder();

        if (sql.equals("SELECT * FROM t")) {
            sql += " ORDER BY id";
        }

        try (ResultSet rs = st.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= columns; i++) {
                    rows.append(i == 1
                                ? ""
                                : "=").append(rs.getString(i));
                }

                rows.append("; ");
            }
        }

        return rows.toString();
    }
}
