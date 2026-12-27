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

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The tables that are locked by a statement that executes routines and
 * triggers, which execute others. All of them must be locked, regardless of
 * the order in which the routines, triggers and foreign keys were created.
 */
@ForSubject(StatementDML.class)
public class NestedTriggerLockTest extends TestCase {

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = connect("jdbc:hsqldb:mem:nestedlock");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        if (s != null) {
            s.execute("SHUTDOWN");
        }
    }

    private static Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url, "SA", "");
    }

    /** the tables that the statement changes / reads, without the views */
    private static String locks(Connection c, String sql) throws SQLException {

        Session session = (Session) ((JDBCConnection) c).getSession();
        org.hsqldb.Statement statement = session.compileStatement(sql);

        return names(statement.getTableNamesForWrite()) + "/"
               + names(statement.getTableNamesForRead());
    }

    private static String names(HsqlName[] list) {

        TreeSet<String> set = new TreeSet<>();

        for (HsqlName name : list) {
            assertTrue(name.name, set.add(name.name));
        }

        set.remove("V");
        set.remove("W");

        return String.join(" ", set);
    }

    private void locks(String expected, String sql) throws SQLException {
        assertEquals(sql, expected, locks(c, sql));
    }

    private void execute(String... list) throws SQLException {
        for (String sql : list) {
            s.execute(sql);
        }
    }

    private void createTables(int count) throws SQLException {

        for (int i = 1; i <= count; i++) {
            s.execute("CREATE TABLE t" + i + "(i INT, n INT)");
        }
    }

    /** all orders of creation of three objects that execute one another */
    public void testOrderOfCreation() throws SQLException {

        String[][] objects = {
            {
                "CREATE TRIGGER a AFTER INSERT ON t1 INSERT INTO t2 VALUES (1,"
                + " 1)",
                "CREATE TRIGGER b AFTER INSERT ON t2 UPDATE t3 SET n = n + 1"
                + " WHERE i IN (SELECT i FROM t5)",
                "CREATE TRIGGER d AFTER UPDATE ON t3 FOR EACH ROW DELETE FROM"
                + " t4"
            }, {
                "CREATE TRIGGER a BEFORE INSERT ON t1 REFERENCING NEW ROW AS n"
                + " FOR EACH ROW WHEN (n.i > (SELECT MAX(i) FROM t5)) SET n.n ="
                + " 1",
                "CREATE TRIGGER b AFTER INSERT ON t1 FOR EACH ROW MERGE INTO t2"
                + " USING t1 ON t1.i = t2.i WHEN MATCHED THEN UPDATE SET n = 1"
                + " WHEN NOT MATCHED THEN INSERT VALUES (1, 1)",
                "CREATE TRIGGER d AFTER UPDATE ON t2 FOR EACH ROW BEGIN ATOMIC"
                + " INSERT INTO t3 VALUES (1, 1); FOR SELECT i FROM t5 DO"
                + " DELETE FROM t4 WHERE t4.i = i; END FOR; END"
            }
        };
        int[][] orders = {
            { 0, 1, 2 }, { 0, 2, 1 }, { 1, 0, 2 }, { 1, 2, 0 }, { 2, 0, 1 },
            { 2, 1, 0 }
        };

        createTables(5);

        String[] calls = {
            "INSERT INTO t1 VALUES (1, 1)", "INSERT INTO t1 SELECT * FROM t1",
            "MERGE INTO t1 USING (VALUES 1) ON FALSE WHEN NOT MATCHED THEN"
            + " INSERT VALUES (1, 1)", "CALL p()", "CALL q()"
        };

        for (String[] list : objects) {
            for (int[] order : orders) {
                for (int position = 0; position < 4; position++) {
                    for (int i = 0; i < 4; i++) {
                        if (i == position) {
                            execute(
                                "CREATE PROCEDURE p() MODIFIES SQL DATA INSERT"
                                + " INTO t1 VALUES (1, 1)",
                                "CREATE PROCEDURE q() MODIFIES SQL DATA IF TRUE"
                                + " THEN CALL p(); END IF");
                        }

                        if (i < 3) {
                            s.execute(list[order[i]]);
                        }
                    }

                    for (String call : calls) {
                        locks("T1 T2 T3 T4/T5", call);
                    }

                    // the other statements don't fire the triggers
                    locks("T1/", "DELETE FROM t1");
                    locks("T1/", "UPDATE t1 SET n = 1");

                    // a trigger that is dropped is not used
                    s.execute("DROP TRIGGER d");

                    for (String call : calls) {
                        locks(list == objects[0]
                              ? "T1 T2 T3/T5"
                              : "T1 T2/T5", call);
                    }

                    s.execute(list[2]);
                    locks("T1 T2 T3 T4/T5", "CALL q()");
                    execute("DROP TRIGGER d", "DROP TRIGGER a",
                            "DROP TRIGGER b", "DROP PROCEDURE q",
                            "DROP PROCEDURE p");
                }
            }
        }

        locks("T1/", "INSERT INTO t1 VALUES (1, 1)");
    }

    /** routines and triggers that execute each other or themselves */
    public void testCycles() throws SQLException {

        createTables(6);
        execute("CREATE TRIGGER a AFTER INSERT ON t1 REFERENCING NEW ROW AS n"
                + " FOR EACH ROW WHEN (n.i < 3) INSERT INTO t2 VALUES (n.i + 1,"
                + " 0)", "CREATE TRIGGER b AFTER INSERT ON t2 REFERENCING NEW"
                + " ROW AS n FOR EACH ROW INSERT INTO t1 VALUES (n.i, 0)");
        locks("T1 T2/", "INSERT INTO t1 VALUES (1, 1)");
        locks("T1 T2/", "INSERT INTO t2 VALUES (1, 1)");
        execute("CREATE TRIGGER d AFTER INSERT ON t2 INSERT INTO t3 SELECT *"
                + " FROM t4", "CREATE TRIGGER e AFTER DELETE ON t5 REFERENCING"
                + " OLD ROW AS o FOR EACH ROW DELETE FROM t5 WHERE i = o.n");
        locks("T1 T2 T3/T4", "INSERT INTO t1 VALUES (1, 1)");
        locks("T1 T2 T3/T4", "INSERT INTO t2 VALUES (1, 1)");
        locks("T5/", "DELETE FROM t5");

        // a routine that calls itself
        s.execute("CREATE PROCEDURE p(IN i INT) MODIFIES SQL DATA INSERT INTO"
                  + " t2 VALUES (3, i)");
        s.execute("ALTER SPECIFIC ROUTINE " + specificName("P") + " BODY IF i >"
                  + " 0 THEN CALL p(i - 1); INSERT INTO t2 VALUES (3, i); END"
                  + " IF");
        locks("T1 T2 T3/T4", "CALL p(3)");
        execute("INSERT INTO t1 VALUES (1, 1)", "CALL p(3)");

        // a table that is read by one and changed by another
        s.execute("CREATE TRIGGER f AFTER INSERT ON t3 INSERT INTO t4 SELECT *"
                  + " FROM t6");
        locks("T1 T2 T3 T4/T6", "CALL p(3)");
        locks("T1 T2 T3 T4/T6", "INSERT INTO t1 VALUES (1, 1)");
        locks("T1/T2", "UPDATE t1 SET n = (SELECT MAX(n) FROM t2)");
    }

    /** functions, arguments, conditions, cursors and handlers */
    public void testRoutines() throws SQLException {

        createTables(6);
        execute("CREATE FUNCTION f() RETURNS INT READS SQL DATA RETURN (SELECT"
                + " MAX(i) FROM t1)",
                "CREATE FUNCTION g() RETURNS INT READS SQL DATA BEGIN ATOMIC"
                + " DECLARE x INT; SET x = f(); IF x > (SELECT MAX(i) FROM t2)"
                + " THEN RETURN 1; END IF; RETURN x; END",
                "CREATE FUNCTION h() RETURNS TABLE(i INT) READS SQL DATA RETURN"
                + " TABLE(SELECT i FROM t3 WHERE i = g())",
                "CREATE PROCEDURE p(IN i INT) MODIFIES SQL DATA INSERT INTO t4"
                + " VALUES (i, g())",
                "CREATE PROCEDURE q() READS SQL DATA DYNAMIC RESULT SETS 1"
                + " BEGIN ATOMIC DECLARE r CURSOR WITH RETURN FOR SELECT * FROM"
                + " t5; OPEN r; END",
                "CREATE PROCEDURE r(OUT x INT) MODIFIES SQL DATA BEGIN ATOMIC"
                + " DECLARE CONTINUE HANDLER FOR NOT FOUND CALL p(1); SELECT i"
                + " INTO x FROM t6; END");
        locks("/T1 T2", "CALL g()");
        locks("/T1 T2", "SELECT g() FROM (VALUES 1)");
        locks("/T1 T2 T5", "SELECT i FROM t5 WHERE i IN (SELECT g() FROM t5)");
        locks("/T1 T2 T3", "SELECT * FROM TABLE(h())");
        locks("/T1 T2 T3", "CALL h()");
        locks("T4/T1 T2", "CALL p(1)");
        locks("T4/T1 T2 T5", "CALL p((SELECT MAX(i) FROM t5))");
        locks("T4/T1 T2", "CALL p(f())");
        locks("/T5", "CALL q()");
        locks("T4/T1 T2 T6", "CALL r(?)");
        locks("T6/T1 T2", "UPDATE t6 SET n = g()");
        locks("T1/T2", "DELETE FROM t1 WHERE i = g()");

        // a trigger that uses the functions
        execute("CREATE TRIGGER a BEFORE UPDATE ON t6 REFERENCING NEW ROW AS n"
                + " FOR EACH ROW WHEN (n.i = f()) SET n.n = n.i",
                "CREATE TRIGGER b AFTER INSERT ON t4 FOR EACH ROW UPDATE t6 SET"
                + " n = 1");
        locks("T6/T1", "UPDATE t6 SET n = 1");
        locks("T4 T6/T1 T2", "CALL p(1)");
        locks("T4 T6/T1", "INSERT INTO t4 VALUES (1, 1)");

        // the body of a routine is changed
        s.execute("ALTER SPECIFIC ROUTINE " + specificName("F") + " BODY RETURN"
                  + " (SELECT MAX(i) FROM t5)");
        locks("/T2 T5", "CALL g()");
        locks("T4 T6/T2 T5", "CALL p(1)");
        locks("T6/T5", "UPDATE t6 SET n = 1");
    }

    private String specificName(String name) throws SQLException {

        try (ResultSet rs = s.executeQuery(
                "SELECT SPECIFIC_NAME FROM INFORMATION_SCHEMA.ROUTINES WHERE"
                + " ROUTINE_NAME = '" + name + "'")) {
            rs.next();

            return rs.getString(1);
        }
    }

    /** foreign keys created after a routine, and triggers of their tables */
    public void testForeignKeys() throws SQLException {

        execute("CREATE TABLE m(i INT PRIMARY KEY)",
                "CREATE TABLE c1(i INT PRIMARY KEY)",
                "CREATE TABLE c2(i INT)", "CREATE TABLE l(i INT)",
                "CREATE TABLE k(i INT)",
                "CREATE PROCEDURE p() MODIFIES SQL DATA DELETE FROM m",
                "CREATE PROCEDURE u() MODIFIES SQL DATA UPDATE m SET i = i + 1",
                "CREATE PROCEDURE n() MODIFIES SQL DATA INSERT INTO c2 VALUES"
                + " (1)");
        locks("M/", "CALL p()");
        locks("C2/", "CALL n()");
        s.execute("ALTER TABLE c1 ADD CONSTRAINT f1 FOREIGN KEY (i) REFERENCES"
                  + " m ON DELETE CASCADE");
        locks("C1 M/", "CALL p()");
        locks("M/C1", "CALL u()");
        s.execute("ALTER TABLE c2 ADD CONSTRAINT f2 FOREIGN KEY (i) REFERENCES"
                  + " c1 ON DELETE SET NULL");
        locks("C1 C2 M/", "CALL p()");
        locks("C2/C1", "CALL n()");
        s.execute("CREATE TRIGGER a AFTER UPDATE ON c2 INSERT INTO l VALUES"
                  + " (1)");
        locks("C1 C2 L M/", "CALL p()");
        locks("C1 C2 L M/", "DELETE FROM m");
        s.execute("CREATE TRIGGER b AFTER INSERT ON l INSERT INTO k VALUES"
                  + " (1)");
        locks("C1 C2 K L M/", "CALL p()");
        locks("C1 C2 K L M/", "DELETE FROM m WHERE i = 1");
        locks("M/C1", "CALL u()");
        s.execute("ALTER TABLE c2 DROP CONSTRAINT f2");
        locks("C1 M/", "CALL p()");
        locks("C2/", "CALL n()");
        s.execute("DROP TABLE c1");
        locks("M/", "CALL p()");
    }

    /** INSTEAD OF triggers and the triggers of the table of a view */
    public void testViews() throws SQLException {

        createTables(4);
        execute("CREATE VIEW v AS SELECT * FROM t1",
                "CREATE VIEW w AS SELECT MAX(i) AS i FROM t2",
                "CREATE PROCEDURE p() MODIFIES SQL DATA INSERT INTO v VALUES"
                + " (1, 1)");
        locks("T1/", "CALL p()");
        s.execute("CREATE TRIGGER a AFTER INSERT ON t1 INSERT INTO t3 VALUES"
                  + " (1, 1)");
        locks("T1 T3/", "CALL p()");
        locks("T1 T3/", "INSERT INTO v VALUES (1, 1)");
        execute("CREATE TRIGGER i INSTEAD OF DELETE ON w REFERENCING OLD ROW AS"
                + " o FOR EACH ROW INSERT INTO v VALUES (1, 1)",
                "CREATE PROCEDURE q() MODIFIES SQL DATA DELETE FROM w");
        locks("T1 T3/T2", "CALL q()");
        locks("T1 T3/T2", "DELETE FROM w");
        s.execute("CREATE TRIGGER j INSTEAD OF INSERT ON v REFERENCING NEW ROW"
                  + " AS n FOR EACH ROW UPDATE t4 SET i = n.i");
        locks("T4/T1", "INSERT INTO v VALUES (1, 1)");
        locks("T4/T1", "CALL p()");
        locks("T4/T1 T2", "CALL q()");
        s.execute("DROP TRIGGER j");
        locks("T1 T3/T2", "CALL q()");
    }

    /** the functions and tables of a FILTER */
    public void testFilter() throws SQLException {

        createTables(4);
        execute("CREATE FUNCTION f(x INT) RETURNS INT READS SQL DATA RETURN"
                + " (SELECT MAX(n) FROM t2 WHERE t2.i = x)",
                "CREATE USER u PASSWORD 'u'", "CREATE ROLE r", "GRANT r TO u",
                "GRANT SELECT FILTER (WHERE i = f(1) AND n IN (SELECT i FROM"
                + " t3)) ON t1 TO r", "GRANT INSERT ON t4 TO u");

        try (Connection u = DriverManager.getConnection(
                "jdbc:hsqldb:mem:nestedlock", "U", "u")) {
            assertEquals("/T1 T2 T3", locks(u, "SELECT * FROM t1"));

            String insert = "INSERT INTO t4 SELECT * FROM t1";

            assertEquals("T4/T1 T2 T3", locks(u, insert));
            s.execute("CREATE TRIGGER a AFTER INSERT ON t4 DELETE FROM t2");
            assertEquals("T2 T4/T1 T3", locks(u, insert));
        }
    }

    /** changes through a ResultSet */
    public void testResultSet() throws SQLException {

        createTables(3);
        execute("CREATE TRIGGER a AFTER UPDATE ON t1 DELETE FROM t2",
                "CREATE TRIGGER b AFTER DELETE ON t2 UPDATE t3 SET n = n + 1",
                "INSERT INTO t1 VALUES (1, 1)", "INSERT INTO t2 VALUES (1, 1)",
                "INSERT INTO t3 VALUES (1, 0)",
                "SET DATABASE TRANSACTION CONTROL MVLOCKS");

        try (Connection two = connect("jdbc:hsqldb:mem:nestedlock")) {
            two.setAutoCommit(false);
            two.createStatement().execute("UPDATE t3 SET n = n + 10");
            c.setAutoCommit(false);

            ResultSet rs = c.createStatement(
                ResultSet.TYPE_FORWARD_ONLY,
                ResultSet.CONCUR_UPDATABLE).executeQuery("SELECT i, n FROM t1");

            rs.next();
            rs.updateInt(2, 5);
            assertWaits(two, () -> {
                rs.updateRow();
                c.commit();
            });
            c.setAutoCommit(true);
        }

        assertEquals(11, getNumber("SELECT n FROM t3"));
    }

    private int getNumber(String sql) throws SQLException {

        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();

            return rs.getInt(1);
        }
    }

    private interface Action {
        void run() throws SQLException;
    }

    /** the action must wait for the transaction of the connection */
    private static void assertWaits(Connection two,
                                    Action action) throws SQLException {

        ExecutorService service = Executors.newSingleThreadExecutor();

        try {
            Future<?> future = service.submit(() -> {
                action.run();

                return null;
            });

            try {
                future.get(300, TimeUnit.MILLISECONDS);
                fail("does not wait");
            } catch (TimeoutException e) {

                // as expected
            }

            two.commit();
            future.get(30, TimeUnit.SECONDS);
        } catch (SQLException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            service.shutdownNow();
        }
    }

    /**
     * No change is lost with each transaction model, also when the trigger is
     * created after the statement was prepared.
     */
    public void testTransactions() throws SQLException {

        for (String model : new String[]{ "LOCKS", "MVLOCKS", "MVCC" }) {
            s.execute("SET DATABASE TRANSACTION CONTROL " + model);
            createTables(3);
            execute("CREATE TRIGGER a AFTER INSERT ON t1 INSERT INTO t2 VALUES"
                    + " (1, 1)", "CREATE PROCEDURE p() MODIFIES SQL DATA INSERT"
                    + " INTO t2 VALUES (1, 1)",
                    "INSERT INTO t3 VALUES (1, 0)");

            try (Connection one = connect("jdbc:hsqldb:mem:nestedlock");
                    Connection two = connect("jdbc:hsqldb:mem:nestedlock")) {
                String[] calls = { "INSERT INTO t1 VALUES (1, 1)", "CALL p()" };
                PreparedStatement[] prepared = {
                    one.prepareStatement(calls[0]), one.prepareStatement(
                        calls[1])
                };

                s.execute("CREATE TRIGGER b AFTER INSERT ON t2 UPDATE t3 SET n"
                          + " = n + 1 WHERE i = 1");
                one.setAutoCommit(false);
                two.setAutoCommit(false);

                int n = 0;

                for (int i = 0; i < 4; i++) {
                    Statement s2   = two.createStatement();
                    int       call = i;

                    s2.execute("UPDATE t3 SET n = n + 10");
                    assertWaits(two, () -> {
                        if (call < 2) {
                            prepared[call].execute();
                        } else {
                            one.createStatement().execute(calls[call - 2]);
                        }

                        one.commit();
                    });

                    n += 11;

                    assertEquals(model + i, n, getNumber("SELECT n FROM t3"));
                }
            }

            execute("DROP PROCEDURE p", "DROP TABLE t1", "DROP TABLE t2",
                    "DROP TABLE t3");
        }
    }

    /** the triggers are created after all routines when a database is opened */
    public void testReopened() throws Exception {

        File   dir = Files.createTempDirectory("nestedlock").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        s.execute("SHUTDOWN");

        s = null;
        c = connect(url);
        s = c.createStatement();

        createTables(5);
        execute("CREATE PROCEDURE p() MODIFIES SQL DATA INSERT INTO t1 VALUES"
                + " (1, 1)", "CREATE TRIGGER a AFTER INSERT ON t1 INSERT INTO"
                + " t2 VALUES (1, 1)", "CREATE TRIGGER b AFTER INSERT ON t2"
                + " INSERT INTO t3 SELECT * FROM t4",
                "ALTER TABLE t4 ADD PRIMARY KEY (i)",
                "ALTER TABLE t5 ADD FOREIGN KEY (i) REFERENCES t4 ON DELETE"
                + " CASCADE", "CREATE TRIGGER d AFTER INSERT ON t3 DELETE FROM"
                + " t4");

        for (int i = 0; i < 4; i++) {
            locks("T1 T2 T3 T4 T5/", "CALL p()");
            locks("T1 T2 T3 T4 T5/", "INSERT INTO t1 VALUES (1, 1)");
            locks("T4 T5/", "DELETE FROM t4");
            s.execute(i < 2
                      ? "SHUTDOWN IMMEDIATELY"
                      : "SHUTDOWN");

            s = null;
            c = connect(url);
            s = c.createStatement();
        }

        s.execute("SHUTDOWN");

        s = null;

        FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "/db");
        dir.delete();
    }

    /** routines that execute many others are compiled and called quickly */
    public void testManyRoutines() throws SQLException {

        int count = 300;

        createTables(2);
        s.execute("CREATE PROCEDURE p0() MODIFIES SQL DATA INSERT INTO t1"
                  + " VALUES (1, 1)");

        for (int i = 1; i < count; i++) {
            StringBuilder sb = new StringBuilder(
                "CREATE PROCEDURE p" + i
                + "() MODIFIES SQL DATA IF FALSE THEN ");

            for (int j = Math.max(0, i - 10); j < i; j++) {
                sb.append("CALL p").append(j).append("(); ");
            }

            s.execute(sb.append("END IF").toString());
        }

        s.execute("CREATE TRIGGER a AFTER INSERT ON t1 DELETE FROM t2");

        long time = System.nanoTime();

        for (int i = 0; i < 2000; i++) {
            locks("T1 T2/", "CALL p" + (count - 1) + "()");
        }

        time = (System.nanoTime() - time) / 1_000_000;

        assertTrue(time + " ms", time < 10_000);
    }
}
