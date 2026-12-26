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
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Two transactions at once, one adds a row that references a key and the other
 * removes the key. However they do it and whichever is first, no row may be
 * left without its key, and a transaction that was rolled back must not make
 * the statement of the other one fail.
 */
@ForSubject(Constraint.class)
public class ForeignKeyTransactionsTest extends TestCase {

    // the statements that begin with RS change a row of an updatable ResultSet
    private static final String[] ADD_REFERENCE = {
        "INSERT INTO k VALUES (14, 42)", "UPDATE k SET f = 42 WHERE id = 1",
        "MERGE INTO k USING (VALUES (14, 42)) x(a, b) ON k.id = x.a"
        + " WHEN NOT MATCHED THEN INSERT VALUES (x.a, x.b)",
        "MERGE INTO k USING (VALUES (1, 42)) x(a, b) ON k.id = x.a"
        + " WHEN MATCHED THEN UPDATE SET f = x.b", "RS INSERT", "RS UPDATE",
        "REPLACE INTO k VALUES (1, 42)",
        "INSERT INTO k VALUES (1, 7) ON DUPLICATE KEY UPDATE f = 42"
    };
    private static final String[] REMOVE_KEY = {
        "DELETE FROM p WHERE id = 42", "UPDATE p SET id = 50 WHERE id = 42",
        "MERGE INTO p USING (VALUES (42)) x(a) ON p.id = x.a"
        + " WHEN MATCHED THEN DELETE",
        "MERGE INTO p USING (VALUES (42)) x(a) ON p.id = x.a"
        + " WHEN MATCHED THEN UPDATE SET id = 50", "RS DELETE", "RS KEY",
        "REPLACE INTO p VALUES (50, 0, 142)",
        "INSERT INTO p VALUES (42, 0, 1) ON DUPLICATE KEY UPDATE id = 50"
    };
    private static final String[] ACTIONS = {
        "", "ON DELETE RESTRICT", "ON DELETE SET NULL", "ON DELETE CASCADE",
        "ON DELETE SET DEFAULT", "ON UPDATE CASCADE"
    };
    private static final AtomicInteger databases = new AtomicInteger();

    private ExecutorService cases;
    private ExecutorService waiting;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        cases   = Executors.newFixedThreadPool(8);
        waiting = Executors.newCachedThreadPool();
    }

    protected void tearDown() throws Exception {

        cases.shutdownNow();
        waiting.shutdownNow();
        super.tearDown();
    }

    public void testLocks() throws Exception {
        testAll("LOCKS", Connection.TRANSACTION_READ_COMMITTED);
        testAll("LOCKS", Connection.TRANSACTION_SERIALIZABLE);
    }

    public void testMvlocks() throws Exception {
        testAll("MVLOCKS", Connection.TRANSACTION_READ_COMMITTED);
        testAll("MVLOCKS", Connection.TRANSACTION_SERIALIZABLE);
    }

    public void testMvcc() throws Exception {
        testAll("MVCC", Connection.TRANSACTION_READ_COMMITTED);
        testAll("MVCC", Connection.TRANSACTION_SERIALIZABLE);
    }

    /**
     * A change locks the tables that its foreign keys lead to, with those of
     * the triggers that are fired there.
     */
    public void testLockedTables() throws Exception {

        String url = "jdbc:hsqldb:mem:fktx" + databases.incrementAndGet();

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE p(id INT PRIMARY KEY, u INT UNIQUE,"
                       + " v INT)");
            st.execute("CREATE TABLE q(id INT PRIMARY KEY)");
            st.execute("CREATE TABLE log(s INT)");
            st.execute("CREATE TABLE source(s INT)");
            st.execute("CREATE TABLE plain(id INT PRIMARY KEY,"
                       + " f INT REFERENCES p(id), g INT)");
            st.execute("CREATE TABLE unique_key(id INT PRIMARY KEY,"
                       + " f INT REFERENCES p(u) ON UPDATE CASCADE)");
            st.execute("CREATE TABLE nulls(id INT PRIMARY KEY,"
                       + " f INT REFERENCES p(id) ON DELETE SET NULL,"
                       + " FOREIGN KEY(f) REFERENCES q(id))");
            st.execute("CREATE TABLE child(id INT PRIMARY KEY,"
                       + " f INT REFERENCES p(id) ON DELETE CASCADE,"
                       + " self INT REFERENCES child(id) ON DELETE CASCADE)");
            st.execute("CREATE TABLE grandchild(id INT PRIMARY KEY,"
                       + " f INT REFERENCES child(id) ON DELETE CASCADE"
                       + " ON UPDATE CASCADE)");
            st.execute("CREATE TABLE last(f INT REFERENCES grandchild(id))");
            st.execute("CREATE TRIGGER td AFTER DELETE ON grandchild FOR EACH"
                       + " ROW INSERT INTO log SELECT s FROM source");
            st.execute("CREATE TRIGGER tu AFTER UPDATE ON grandchild FOR EACH"
                       + " ROW DELETE FROM source");
            check(c, "DELETE FROM p", "[CHILD, GRANDCHILD, LOG, NULLS, P]",
                  "[LAST, PLAIN, Q, SOURCE, UNIQUE_KEY]");
            check(c, "UPDATE p SET id = id + 1", "[P]",
                  "[CHILD, NULLS, PLAIN]");
            check(c, "UPDATE p SET u = 1", "[P, UNIQUE_KEY]", "[]");
            check(c, "UPDATE p SET v = 1", "[P]", "[]");
            check(c, "INSERT INTO p VALUES (1, 1, 1)", "[P]", "[]");
            check(c, "UPDATE child SET id = 1", "[CHILD, GRANDCHILD, SOURCE]",
                  "[]");
            check(c, "UPDATE child SET f = 1", "[CHILD]", "[P]");
            check(c, "DELETE FROM child", "[CHILD, GRANDCHILD, LOG]",
                  "[LAST, SOURCE]");
            check(c, "INSERT INTO nulls VALUES (1, 1)", "[NULLS]", "[P, Q]");
            check(c, "UPDATE plain SET g = 1", "[PLAIN]", "[]");
            check(c, "DELETE FROM plain", "[PLAIN]", "[]");
            check(c, "UPDATE grandchild SET id = 1", "[GRANDCHILD, SOURCE]",
                  "[LAST]");

            String merge = "MERGE INTO p USING source ON p.id = source.s WHEN ";

            check(c, merge + "MATCHED THEN DELETE",
                  "[CHILD, GRANDCHILD, LOG, NULLS, P]",
                  "[LAST, PLAIN, Q, SOURCE, UNIQUE_KEY]");
            check(c, merge + "MATCHED THEN UPDATE SET u = 1", "[P, UNIQUE_KEY]",
                  "[SOURCE]");
            check(c, merge + "NOT MATCHED THEN INSERT VALUES (s, s, s)", "[P]",
                  "[SOURCE]");

            // the rows that have the key are updated
            st.execute("SET DATABASE SQL SYNTAX MYS TRUE");
            check(c, "REPLACE INTO p VALUES (1, 1, 1)", "[P, UNIQUE_KEY]",
                  "[CHILD, NULLS, PLAIN]");
            check(c, "REPLACE INTO p(id) SELECT s FROM source",
                  "[P, UNIQUE_KEY]", "[CHILD, NULLS, PLAIN, SOURCE]");
            check(c, "REPLACE INTO grandchild VALUES (1, 1)",
                  "[GRANDCHILD, SOURCE]", "[CHILD, LAST]");
            check(c, "INSERT IGNORE INTO p VALUES (1, 1, 1)", "[P]", "[]");
            check(c, "INSERT IGNORE INTO grandchild VALUES (1, 1)",
                  "[GRANDCHILD]", "[CHILD]");
            check(c, "INSERT INTO p VALUES (1, 1, 1)"
                  + " ON DUPLICATE KEY UPDATE v = 1", "[P]", "[]");
            check(c, "INSERT INTO p VALUES (1, 1, 1)"
                  + " ON DUPLICATE KEY UPDATE u = 1", "[P, UNIQUE_KEY]", "[]");
            check(c, "INSERT INTO grandchild VALUES (1, 1)"
                  + " ON DUPLICATE KEY UPDATE f = 1", "[GRANDCHILD, SOURCE]",
                  "[CHILD]");
            check(c, "INSERT INTO grandchild SELECT s, s FROM log"
                  + " ON DUPLICATE KEY UPDATE id = 1", "[GRANDCHILD, SOURCE]",
                  "[CHILD, LAST, LOG]");
            st.execute("SHUTDOWN");
        }
    }

    private static void check(Connection c, String sql, String write,
                              String read) throws SQLException {

        Session              session  =
            (Session) ((JDBCConnection) c).getSession();
        org.hsqldb.Statement compiled = session.compileStatement(sql);

        assertEquals(sql, write, names(compiled.getTableNamesForWrite()));
        assertEquals(sql, read, names(compiled.getTableNamesForRead()));
    }

    private static String names(HsqlNameManager.HsqlName[] names) {

        TreeSet<String> set = new TreeSet<>();

        for (HsqlNameManager.HsqlName name : names) {
            set.add(name.name);
        }

        return set.toString();
    }

    private void testAll(String mode, int isolation) throws Exception {

        List<Future<String>> results = new ArrayList<>();

        for (String action : ACTIONS) {
            for (String add : ADD_REFERENCE) {
                for (String remove : REMOVE_KEY) {
                    for (int i = 0; i < 4; i++) {
                        String  first  = i < 2 ? add : remove;
                        String  second = i < 2 ? remove : add;
                        boolean commit = i % 2 == 0;

                        results.add(cases.submit(new Callable<String>() {

                            public String call() throws Exception {
                                return test(mode, isolation, action, first,
                                            second, commit);
                            }
                        }));
                    }
                }
            }
        }

        List<String> errors = new ArrayList<>();

        for (Future<String> result : results) {
            String error = result.get(120, TimeUnit.SECONDS);

            if (error != null) {
                errors.add(error);
            }
        }

        assertTrue(errors.size() + " of " + results.size() + " wrong, first "
                   + (errors.isEmpty() ? "" : errors.get(0)),
                   errors.isEmpty());
    }

    /** returns what is wrong, or null */
    private String test(String mode, int isolation, String action,
                        String first, String second,
                        boolean commit) throws Exception {

        String url = "jdbc:hsqldb:mem:fktx" + databases.incrementAndGet();
        String result;
        String orphan;

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Connection one = DriverManager.getConnection(url, "SA", "");
                Connection two = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            st.execute("SET DATABASE TRANSACTION CONTROL " + mode);
            st.execute("SET DATABASE SQL SYNTAX MYS TRUE");
            st.execute("CREATE TABLE p(id INT PRIMARY KEY, v INT,"
                       + " w INT UNIQUE)");
            st.execute("CREATE TABLE k(id INT PRIMARY KEY, f INT DEFAULT 43,"
                       + " FOREIGN KEY(f) REFERENCES p(id) " + action + ")");
            st.execute("CREATE TABLE other(i INT)");
            st.execute("INSERT INTO p VALUES (42, 0, 142), (43, 0, 143)");
            st.execute("INSERT INTO k VALUES (1, NULL)");
            one.setTransactionIsolation(isolation);
            two.setTransactionIsolation(isolation);
            one.setAutoCommit(false);
            two.setAutoCommit(false);

            // the transaction, and its snapshot, begins before the other one
            try (Statement s = two.createStatement()) {
                s.executeQuery("SELECT * FROM other").close();
            }

            String firstResult = execute(one, first);

            if (!firstResult.equals("ok")) {
                return first + ": " + firstResult;
            }

            Future<String> future = waiting.submit(new Callable<String>() {

                public String call() throws Exception {

                    String s = execute(two, second);

                    two.commit();

                    return s;
                }
            });
            Session session = (Session) ((JDBCConnection) two).getSession();

            while (!future.isDone() && session.latch.getCount() == 0) {
                Thread.sleep(1);
            }

            if (commit) {
                one.commit();
            } else {
                one.rollback();
            }

            result = future.get(60, TimeUnit.SECONDS);

            try (ResultSet rs = st.executeQuery(
                    "SELECT f FROM k WHERE f NOT IN (SELECT id FROM p)")) {
                orphan = rs.next() ? "no key " + rs.getInt(1) : null;
            }

            st.execute("SHUTDOWN");
        }

        // a snapshot that is out of date may be refused
        boolean retry = mode.equals("MVCC")
                        && isolation == Connection.TRANSACTION_SERIALIZABLE
                        && result.startsWith("40001");
        boolean refused = commit && result.startsWith("23");

        if (orphan == null && (result.equals("ok") || refused || retry)) {
            return null;
        }

        return mode + " " + isolation + " [" + action + "] " + first
               + (commit ? "; COMMIT; " : "; ROLLBACK; ") + second + ": "
               + result + ", " + orphan;
    }

    private static String execute(Connection c, String sql) {

        try (Statement st = c.createStatement(ResultSet.TYPE_FORWARD_ONLY,
                                              ResultSet.CONCUR_UPDATABLE)) {
            if (!sql.startsWith("RS")) {
                st.execute(sql);

                return "ok";
            }

            String table = sql.equals("RS INSERT") || sql.equals("RS UPDATE")
                           ? "k WHERE id = 1"
                           : "p WHERE id = 42";

            try (ResultSet rs = st.executeQuery("SELECT * FROM " + table)) {
                if (!rs.next()) {
                    return "ok";
                }

                switch (sql) {

                    case "RS INSERT" :
                        rs.moveToInsertRow();
                        rs.updateInt(1, 14);
                        rs.updateInt(2, 42);
                        rs.insertRow();
                        break;

                    case "RS UPDATE" :
                        rs.updateInt(2, 42);
                        rs.updateRow();
                        break;

                    case "RS DELETE" :
                        rs.deleteRow();
                        break;

                    default :
                        rs.updateInt(1, 50);
                        rs.updateRow();
                }
            }

            return "ok";
        } catch (SQLException e) {
            return e.getSQLState() + " " + e.getMessage();
        }
    }
}
