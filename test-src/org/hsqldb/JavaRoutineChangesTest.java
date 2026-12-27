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
import java.sql.BatchUpdateException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

/**
 * The statements that a Java routine executes are a part of the statement that
 * calls the routine. They are undone, repeated and committed together with it.
 */
@ForSubject(Session.class)
public class JavaRoutineChangesTest extends WaitTestCase {

    protected void setUp() throws Exception {
        allowMethods(getClass(), true);
    }

    protected void tearDown() throws Exception {
        allowMethods(getClass(), false);
    }

    /**
     * Executes the statements. The errors of those that begin with "try " are
     * ignored.
     */
    public static void run(Connection c, String list) throws SQLException {

        try (Statement s = c.createStatement()) {
            for (String sql : list.split(SEPARATOR)) {
                if (sql.equals("fail")) {
                    throw new SQLException("failed", "U0001");
                }

                if (!sql.startsWith("try ")) {
                    s.execute(sql);
                    continue;
                }

                try {
                    s.execute(sql.substring(4));
                } catch (SQLException e) {}
            }
        }
    }

    /** a semicolon that is not a part of a string */
    private static final String SEPARATOR =
        ";(?=(?:[^']*'[^']*')*[^']*$)";
    private static final String ONE  = "INSERT INTO o VALUES (11)";
    private static final String TWO  = "INSERT INTO o VALUES (12)";
    private static final String KEY  = "INSERT INTO t VALUES (1, 1)";
    private static final String NULL = "INSERT INTO t VALUES (NULL, 1)";

    private static String call(String... statements) {
        return "CALL run('" + String.join(";", statements).replace("'", "''")
               + "')";
    }

    private static String procedure(String name, String body) {
        return "CREATE PROCEDURE " + name + "() MODIFIES SQL DATA BEGIN ATOMIC "
               + body + " END";
    }

    private void createRoutines() throws SQLException {

        s.execute("CREATE PROCEDURE run(q VARCHAR(500)) MODIFIES SQL DATA"
                  + " LANGUAGE JAVA PARAMETER STYLE JAVA EXTERNAL NAME"
                  + " 'CLASSPATH:" + getClass().getName() + ".run'");
    }

    /** Executes the statement, and returns the SQLSTATE or "ok". */
    private static String execute(Statement st, String sql) {

        try {
            st.execute(sql);

            return "ok";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /**
     * A statement that fails leaves nothing behind, and the changes made
     * before it stay.
     */
    private void checkFailure(String state, String sql) throws Exception {

        String     message = get(s, "CALL TRANSACTION_CONTROL()") + ": " + sql;
        Connection b       = connect();
        Statement  sb      = b.createStatement();

        // autocommit
        assertEquals(message, state, execute(sb, sql));
        assertEquals(message, "", get(sb, "SELECT id FROM o"));
        assertEquals(message, "0 0", get(sb, "SELECT v FROM t ORDER BY id"));

        // in a transaction, as the first statement, after others, and twice
        b.setAutoCommit(false);
        assertEquals(message, state, execute(sb, sql));
        assertEquals(message, "", get(sb, "SELECT id FROM o"));
        sb.execute("INSERT INTO o VALUES (1)");
        sb.execute("UPDATE t SET v = v + 1");
        assertEquals(message, state, execute(sb, sql));
        assertEquals(message, "1", get(sb, "SELECT id FROM o"));
        assertEquals(message, "1 1", get(sb, "SELECT v FROM t ORDER BY id"));
        assertEquals(message, state, execute(sb, sql));
        assertEquals(message, "1", get(sb, "SELECT id FROM o"));
        assertEquals(message, "1 1", get(sb, "SELECT v FROM t ORDER BY id"));

        // a savepoint
        Savepoint savepoint = b.setSavepoint();

        sb.execute(call(TWO, "UPDATE t SET v = v + 1"));
        assertEquals(message, state, execute(sb, sql));
        assertEquals(message, "1 12", get(sb, "SELECT id FROM o ORDER BY id"));
        assertEquals(message, "2 2", get(sb, "SELECT v FROM t ORDER BY id"));
        b.rollback(savepoint);
        assertEquals(message, "1", get(sb, "SELECT id FROM o"));
        assertEquals(message, "1 1", get(sb, "SELECT v FROM t ORDER BY id"));

        // a batch
        sb.addBatch("INSERT INTO o VALUES (2)");
        sb.addBatch(sql);
        sb.addBatch("INSERT INTO o VALUES (3)");

        try {
            sb.executeBatch();
            fail(message);
        } catch (BatchUpdateException e) {
            assertEquals(message, state, e.getSQLState());
        }

        assertEquals(message, "1 2", get(sb, "SELECT id FROM o ORDER BY id"));
        b.commit();
        b.close();
        assertEquals(message, "1 2", get(s, "SELECT id FROM o ORDER BY id"));
        assertEquals(message, "1 1", get(s, "SELECT v FROM t ORDER BY id"));
        s.execute("DELETE FROM o");
        s.execute("UPDATE t SET v = 0");
    }

    public void testFailure() throws Exception {

        for (String mode : MODES) {
            open(mode);
            createRoutines();

            // the routine fails
            checkFailure("46000", call(ONE, "fail"));
            checkFailure("46000", call(ONE, TWO, "fail"));
            checkFailure("46000", call("UPDATE t SET v = v + 5", "fail"));
            checkFailure("46000", call("DELETE FROM t WHERE id = 1", "fail"));
            checkFailure("46000", call(ONE, "UPDATE t SET v = 7",
                                       "DELETE FROM o", "fail"));

            // its last statement fails
            checkFailure("46000", call(ONE, TWO, KEY));
            checkFailure("46000", call(ONE, TWO, NULL));
            checkFailure("46000", call(ONE, "try " + KEY, TWO, NULL));

            // another statement fails after the routine
            s.execute(procedure("p1", ONE + "; " + call(TWO) + "; " + KEY
                                + ";"));
            checkFailure("23505", "CALL p1()");
            s.execute(procedure("p2", call(ONE, "UPDATE t SET v = 9") + "; "
                                + NULL + ";"));
            checkFailure("23502", "CALL p2()");
            s.execute(procedure("p3", ONE + "; " + call(TWO, "fail") + ";"));
            checkFailure("46000", "CALL p3()");

            // without a statement that uses a table
            s.execute(procedure("p4", call(ONE) + "; " + call(TWO, "fail")
                                + ";"));
            checkFailure("46000", "CALL p4()");
            s.execute(procedure("p5", call(ONE) + "; SIGNAL SQLSTATE '45001';"
                                ));
            checkFailure("45001", "CALL p5()");

            // routines that execute each other
            checkFailure("46000", call(ONE, call(TWO), "fail"));
            checkFailure("46000", call(ONE, "CALL p1()"));
            checkFailure("46000", call(TWO, call(ONE, call(TWO, "fail"))));
            checkFailure("46000", call(ONE, "try " + call(TWO, "fail"),
                                       "fail"));
            s.execute(procedure("p6", call(call(ONE), "try CALL p4()") + "; "
                                + call("CALL p5()") + ";"));
            checkFailure("46000", "CALL p6()");

            // a trigger that executes a routine
            s.execute("CREATE TABLE w(k INT)");
            s.execute("CREATE TRIGGER wt AFTER INSERT ON w REFERENCING NEW AS n"
                      + " FOR EACH ROW BEGIN ATOMIC " + call(ONE, TWO)
                      + "; IF n.k = 2 THEN SIGNAL SQLSTATE '45002'; END IF;"
                      + " END");
            checkFailure("45002", "INSERT INTO w VALUES (1), (2)");
            assertEquals("", get(s, "SELECT k FROM w"));
            s.execute("SHUTDOWN");
        }
    }

    /**
     * Only the failed statement of a routine is undone when the routine goes
     * on, or when a handler of the calling routine does.
     */
    public void testFailureInRoutine() throws Exception {

        for (String mode : MODES) {
            for (boolean autoCommit : new boolean[]{ true, false }) {
                String message = mode + ", " + autoCommit;

                open(mode);
                createRoutines();
                s.execute(procedure("p1", "DECLARE CONTINUE HANDLER FOR"
                                    + " SQLEXCEPTION INSERT INTO o VALUES (8);"
                                    + call(ONE) + "; " + call(TWO, "fail")
                                    + "; INSERT INTO o VALUES (13);"));
                s.execute(procedure("p2", "DECLARE UNDO HANDLER FOR"
                                    + " SQLEXCEPTION INSERT INTO o VALUES (9);"
                                    + ONE + "; " + call(TWO, "UPDATE t SET"
                                        + " v = 9") + "; " + KEY + ";"));

                Connection b  = connect();
                Statement  sb = b.createStatement();

                b.setAutoCommit(autoCommit);
                sb.execute("INSERT INTO o VALUES (1)");
                sb.execute(call(ONE, "try " + KEY, TWO, "try " + NULL));
                assertEquals(
                    message,
                    "1 11 12",
                    get(sb, "SELECT id FROM o ORDER BY id"));
                sb.execute("DELETE FROM o");
                sb.execute(call(ONE, "try " + call(TWO, "fail"), "try "
                                + call(KEY)));
                assertEquals(message, "11", get(sb, "SELECT id FROM o"));
                sb.execute("DELETE FROM o");
                sb.execute("CALL p1()");
                assertEquals(
                    message,
                    "8 11 13",
                    get(sb, "SELECT id FROM o ORDER BY id"));
                sb.execute("DELETE FROM o");
                sb.execute("CALL p2()");
                assertEquals(message, "9", get(sb, "SELECT id FROM o"));
                assertEquals(message, "0 0", get(sb, "SELECT v FROM t"));

                // after a routine that has not failed
                sb.execute("INSERT INTO o VALUES (1)");
                sb.execute(call(TWO));
                assertEquals(message, "23505", execute(sb, KEY));
                b.commit();
                assertEquals(
                    message,
                    "1 9 12",
                    get(s, "SELECT id FROM o ORDER BY id"));
                s.execute("SHUTDOWN");
            }
        }
    }

    public static int count(Connection c) throws SQLException {

        try (Statement s = c.createStatement()) {
            return Integer.parseInt(get(s, "SELECT COUNT(*) FROM t"));
        }
    }

    /** Creates routines that use no table themselves. */
    private void createCallers() throws SQLException {

        s.execute("CREATE FUNCTION cnt() RETURNS INT READS SQL DATA LANGUAGE"
                  + " JAVA PARAMETER STYLE JAVA EXTERNAL NAME 'CLASSPATH:"
                  + getClass().getName() + ".count'");
        s.execute("CREATE FUNCTION cnt2() RETURNS INT READS SQL DATA"
                  + " RETURN cnt()");
        s.execute(procedure("p1", call(ONE) + ";"));
        s.execute(procedure("p2", call(ONE, TWO) + "; CALL p1();"));
        s.execute(procedure("p3", "DECLARE i INT; CALL p1(); SET i = cnt();"
                            + " IF i = 2 THEN CALL p2(); END IF;"));
        s.execute(procedure("p4", "DECLARE EXIT HANDLER FOR SQLEXCEPTION CALL"
                            + " p1(); CALL p2(); SIGNAL SQLSTATE '45003';"));
        s.execute(procedure("f1", "CALL p1(); SIGNAL SQLSTATE '45004';"));
    }

    /**
     * In autocommit, a statement whose changes were all made by Java routines
     * is committed as any other.
     */
    public void testAutoCommit() throws Exception {

        String[][] calls = {
            { "CALL p1()", "11" }, { "CALL p2()", "11 11 12" },
            { "CALL p3()", "11 11 11 12" }, { "CALL p4()", "11 11 11 12" },
            { call("CALL p1()"), "11" }, { "CALL f1()", "" },
            { "CALL cnt()", "" }, { "CALL cnt2()", "" },
            { "VALUES cnt()", "" }, { "VALUES (cnt2(), 1)", "" },
            { "SELECT cnt() FROM (VALUES 1)", "" }, { "SET vr = cnt()", "" }
        };

        for (String mode : MODES) {
            open(mode);
            createRoutines();
            createCallers();

            for (String[] pair : calls) {
                String     message = mode + ": " + pair[0];
                String     state   = pair[0].equals("CALL f1()")
                                     ? "45004"
                                     : "ok";
                Connection b       = connect();
                Statement  sb      = b.createStatement();
                Connection c       = connect();
                Statement  sc      = c.createStatement();

                sb.execute("DECLARE vr INT;");
                assertEquals(message, state, execute(sb, pair[0]));

                // the other sessions see the changes and can use the tables
                String[] rows = new String[1];

                check(
                    message,
                    "ok",
                    start(() -> rows[0] = get(
                        sc, "SELECT id FROM o ORDER BY id")));
                assertEquals(message, pair[1], rows[0]);
                check(
                    message,
                    "ok",
                    start(
                        sc,
                        "UPDATE t SET v = v + 1; INSERT INTO o VALUES (99);"
                        + " DELETE FROM o WHERE id = 99"));

                // nothing is undone when the connection ends or is rolled back
                b.setAutoCommit(false);
                b.rollback();
                b.close();
                assertEquals(
                    message,
                    pair[1],
                    get(s, "SELECT id FROM o ORDER BY id"));
                s.execute("DELETE FROM o");

                // without autocommit
                b  = connect();
                sb = b.createStatement();

                b.setAutoCommit(false);
                sb.execute("DECLARE vr INT;");
                assertEquals(message, state, execute(sb, pair[0]));
                b.rollback();
                assertEquals(message, "", get(s, "SELECT id FROM o"));
                assertEquals(message, state, execute(sb, pair[0]));
                b.commit();
                assertEquals(
                    message,
                    pair[1],
                    get(s, "SELECT id FROM o ORDER BY id"));
                s.execute("DELETE FROM o");
                b.close();
                c.close();
            }

            s.execute("SHUTDOWN");
        }
    }

    /**
     * The changes are in the log when the statement has ended.
     */
    public void testAutoCommitLogged() throws Exception {

        File   dir = Files.createTempDirectory("routine").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath().replace('\\', '/')
                     + "/db;hsqldb.write_delay=false";

        try {
            Connection c = DriverManager.getConnection(url, "SA", "");

            s = c.createStatement();

            s.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT)");
            s.execute("CREATE TABLE o(id INT)");
            createRoutines();
            createCallers();
            s.execute("CALL p2()");
            s.execute("SHUTDOWN IMMEDIATELY");

            c = DriverManager.getConnection(url, "SA", "");
            s = c.createStatement();

            assertEquals(
                "11 11 12",
                get(s, "SELECT id FROM o ORDER BY id"));
            s.execute("SHUTDOWN");
        } finally {
            FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "/db");
            dir.delete();
        }
    }

    /**
     * The transaction of a session is ended because of another one while a
     * routine is executed. The routine cannot go on, whatever it does with the
     * error, and nothing of the transaction is left.
     */
    public void testAborted() throws Exception {

        String   update = "UPDATE t SET v = v + 1";
        String   again  = "try INSERT INTO o VALUES (13)";
        String[] calls  = {
            call(update), call("try " + update),
            call(ONE, "try " + update, again, again), call("try " + call(ONE,
                "try " + update, again), again), "CALL b1()", "CALL b2()",
            "CALL b3()", "INSERT INTO w VALUES (1), (2)",
            "UPDATE o SET id = agg(id)", "VALUES agg(1)", "CALL agg(1)",
            "SELECT * FROM (SELECT DISTINCT agg(id) FROM o)"
        };

        for (String mode : MODES) {
            open(mode);
            createRoutines();
            s.execute(procedure("b1", call("try " + update) + "; "
                                + call(again) + ";"));
            s.execute(procedure("b2", "DECLARE CONTINUE HANDLER FOR"
                                + " SQLEXCEPTION INSERT INTO o VALUES (14);"
                                + ONE + "; " + call(update) + "; " + TWO
                                + ";"));
            s.execute(procedure("b3", "DECLARE i INT DEFAULT 0; WHILE i < 3 DO"
                                + " SET i = i + 1; " + call("try " + update,
                                    again) + "; END WHILE;"));
            s.execute("CREATE TABLE w(k INT)");
            s.execute("CREATE TRIGGER wt AFTER INSERT ON w FOR EACH ROW"
                      + " BEGIN ATOMIC " + call(ONE, "try " + update, again)
                      + "; END");
            s.execute("CREATE FUNCTION agg(i INT) RETURNS INT READS SQL DATA"
                      + " LANGUAGE JAVA PARAMETER STYLE JAVA EXTERNAL NAME"
                      + " 'CLASSPATH:" + getClass().getName() + ".read'");

            for (String sql : calls) {

                // reading waits for the other session only in LOCKS
                if (!sql.contains("agg") || mode.equals("LOCKS")) {
                    checkAborted(mode, sql);
                }
            }

            s.execute("SHUTDOWN");
        }
    }

    /** Reads a table, and ignores the error. */
    public static int read(Connection c, int value) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute("SELECT * FROM t");
        } catch (SQLException e) {}

        return value;
    }

    private void checkAborted(String mode, String sql) throws Exception {

        String     message = mode + ": " + sql;
        boolean    isMVCC  = mode.equals("MVCC");
        Connection a       = connect();
        Connection b       = connect();
        Statement  sa      = a.createStatement();
        Statement  sb      = b.createStatement();
        Running    waiting = null;

        a.setAutoCommit(false);
        b.setAutoCommit(false);

        if (isMVCC) {

            // the row was changed after the start of the transaction
            b.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
            sb.execute("INSERT INTO o VALUES (1)");
            sb.execute("SELECT * FROM t");
            sa.execute("UPDATE t SET v = v + 10");
            a.commit();
        } else {

            // each one waits for a table of the other one
            sb.execute("INSERT INTO o VALUES (1)");
            sa.execute("UPDATE t SET v = v + 10");

            waiting = start(sa, "INSERT INTO o VALUES (2)");

            assertTrue(message, waiting.runs());
        }

        String[] state = new String[1];

        check(message, "ok", start(() -> state[0] = execute(sb, sql)));
        assertEquals(message, "40001", state[0]);

        // the other one goes on
        if (waiting != null) {
            check(message, "ok", waiting);
            a.commit();
        }

        assertEquals(
            message,
            isMVCC
            ? ""
            : "2",
            get(s, "SELECT id FROM o ORDER BY id"));

        // the session has a new transaction
        sb.execute("INSERT INTO o VALUES (3)");
        sb.execute(call("UPDATE t SET v = v + 1"));
        b.commit();
        assertEquals(
            message,
            isMVCC
            ? "3"
            : "2 3",
            get(s, "SELECT id FROM o ORDER BY id"));
        assertEquals(message, "11 11", get(s, "SELECT v FROM t ORDER BY id"));
        assertEquals(message, "", get(s, "SELECT k FROM w"));
        s.execute("DELETE FROM o");
        s.execute("UPDATE t SET v = 0");
        a.close();
        b.close();
    }

    /**
     * In MVCC, a statement that needs a row changed by another transaction
     * waits for its end and is executed again.
     */
    public void testRepeated() throws Exception {

        String update = "UPDATE t SET v = v + 1";
        String[] bodies = {
            ONE + "; " + call(TWO) + "; " + update + ";",
            call(ONE) + "; " + call(TWO) + "; " + update + ";",
            call(ONE, TWO, update) + ";", call(ONE, TWO) + "; " + call(update)
            + ";", ONE + "; " + call(TWO, update) + ";",
            call(call(ONE), call(TWO), call(update)) + ";",
            update + "; " + call(ONE, TWO) + ";", call(update, ONE) + "; " + TWO
            + ";", "INSERT INTO w VALUES (1); " + TWO + ";",
            call("INSERT INTO w VALUES (1)", TWO) + ";"
        };

        for (String mode : MODES) {
            for (boolean commit : new boolean[]{ true, false }) {
                open(mode);
                createRoutines();
                s.execute("CREATE TABLE w(k INT)");
                s.execute("CREATE TRIGGER wt AFTER INSERT ON w BEGIN ATOMIC "
                          + call(ONE) + "; " + update + "; END");

                for (int i = 0; i < bodies.length; i++) {
                    String     message = mode + ", " + commit + ": "
                                         + bodies[i];
                    Connection a       = connect();
                    Connection b       = connect();
                    Statement  sa      = a.createStatement();
                    Statement  sb      = b.createStatement();

                    s.execute(procedure("p" + i, bodies[i]));
                    a.setAutoCommit(false);
                    b.setAutoCommit(i % 2 == 0);
                    sb.execute("INSERT INTO o VALUES (1)");

                    if (i % 2 == 1 && !mode.equals("MVCC")) {
                        b.commit();
                    }

                    sa.execute("UPDATE t SET v = v + 10 WHERE id = 1");

                    Running running = start(sb, "CALL p" + i + "()");

                    assertTrue(message, running.runs());

                    if (commit) {
                        a.commit();
                    } else {
                        a.rollback();
                    }

                    check(message, "ok", running);
                    b.commit();
                    assertEquals(
                        message,
                        "1 11 12",
                        get(s, "SELECT id FROM o ORDER BY id"));
                    assertEquals(
                        message,
                        commit
                        ? "11 1"
                        : "1 1",
                        get(s, "SELECT v FROM t ORDER BY id"));
                    s.execute("DELETE FROM o");
                    s.execute("UPDATE t SET v = 0");
                    a.close();
                    b.close();
                }

                assertEquals("1 1", get(s, "SELECT k FROM w"));
                s.execute("SHUTDOWN");
            }
        }
    }
}
