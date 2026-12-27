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

import java.lang.reflect.Field;
import java.sql.BatchUpdateException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.lib.HashSet;
import org.hsqldb.persist.HsqlDatabaseProperties;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A statement is ended by its time limit, by Statement.cancel() and by ALTER
 * SESSION ... END STATEMENT, also when it waits for another session or when it
 * is in the loop of a routine.
 */
@ForSubject(Session.class)
public class StatementCancelTest extends WaitTestCase {

    private static final String[] WAYS = {
        "timeout", "cancel", "END STATEMENT"
    };
    private static final String   LOOP = "CALL loop1()";

    /** Executes a statement and ends it. */
    private static void end(
            String message,
            Db db,
            String way,
            Connection c,
            Statement statement,
            Action action)
            throws Exception {

        String id = get(c.createStatement(), "CALL SESSION_ID()");

        if (way.equals("timeout")) {
            statement.setQueryTimeout(1);
        }

        Running running = new Running(action);

        assertTrue(message, running.runs());

        if (way.equals("cancel")) {
            statement.cancel();
        } else if (way.equals("END STATEMENT")) {
            Connection other = db.connect();

            other.createStatement()
                 .execute("ALTER SESSION " + id + " END STATEMENT");
            other.close();
        }

        check(message, "40502", running);

        if (way.equals("timeout")) {
            assertTrue(
                message + " " + running.getTime(),
                running.getTime() > 900);
        }

        statement.setQueryTimeout(0);
    }

    private static void checkWaiting(
            String mode,
            String use,
            int state,
            String way)
            throws Exception {

        String message = mode + ", " + use + ", " + state + ", " + way;
        Db     db      = new Db(mode);

        db.s.execute("CREATE PROCEDURE change() MODIFIES SQL DATA BEGIN ATOMIC"
                     + " DECLARE CONTINUE HANDLER FOR SQLEXCEPTION INSERT INTO"
                     + " o VALUES (9); UPDATE t SET v = v + 1; END");

        Connection a  = db.connect();
        Connection b  = db.connect();
        Statement  sa = a.createStatement();
        Statement  sb = b.createStatement();

        a.setAutoCommit(false);
        b.setAutoCommit(state == 0);

        if (state == 2) {
            sb.execute("INSERT INTO o VALUES (1)");
        }

        sa.execute("UPDATE t SET v = 5");
        end(message, db, way, b, sb, () -> sb.execute(use));

        // the sessions no longer wait for each other
        if (state == 2) {
            assertEquals(message, "1", get(sb, "SELECT id FROM o"));

            Running insert = new Running(
                () -> sa.execute("INSERT INTO o VALUES (2)"));

            if (!mode.equals("MVCC")) {
                assertTrue(message, insert.runs());
                b.commit();
            }

            check(message, "ok", insert);
        }

        // and b goes on
        Running next = new Running(() -> sb.execute(use));

        assertTrue(message, next.runs());
        a.commit();
        check(message, "ok", next);

        if (state > 0) {
            b.commit();
        }

        assertEquals(
            message,
            use.startsWith("DELETE")
            ? ""
            : use.startsWith("MERGE")
              ? "8"
              : "6",
            get(db.s, "SELECT v FROM t WHERE id = 1"));
        assertEquals(
            message,
            state == 2
            ? "1 2"
            : "",
            get(db.s, "SELECT id FROM o ORDER BY id"));
        db.s.execute("SHUTDOWN");
    }

    /**
     * The statement waits for a table that is changed by another transaction.
     * It is the first or a later one in its transaction.
     */
    public void testWaiting() throws Exception {

        String[] uses = {
            "UPDATE t SET v = v + 1", "DELETE FROM t WHERE id = 1",
            "MERGE INTO t USING (VALUES (1)) AS x(i) ON t.id = x.i"
            + " WHEN MATCHED THEN UPDATE SET v = 8", "CALL change()"
        };
        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            for (String use : uses) {
                for (int state = 0; state < 3; state++) {
                    for (String way : WAYS) {
                        final int n = state;

                        actions.put(
                            mode + use + state + way,
                            () -> checkWaiting(mode, use, n, way));
                    }
                }
            }
        }

        runAll(12, actions);
    }

    /**
     * A schema change waits for the end of a transaction.
     */
    public void testWaitingSchemaChange() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            for (String way : WAYS) {
                for (boolean autoCommit : new boolean[]{ true, false }) {
                    String message = mode + ", " + way + ", " + autoCommit;

                    actions.put(message, () -> {
                        Db         db = new Db(mode);
                        Connection a  = db.connect();
                        Connection b  = db.connect();
                        Connection c  = db.connect();
                        Statement  sa = a.createStatement();
                        Statement  sb = b.createStatement();
                        Statement  sc = c.createStatement();

                        a.setAutoCommit(false);
                        b.setAutoCommit(autoCommit);
                        sa.execute("UPDATE t SET v = 5");
                        end(
                            message,
                            db,
                            way,
                            b,
                            sb,
                            () -> sb.execute("ALTER TABLE t ADD COLUMN x INT"));

                        // the other sessions do not wait for it
                        check(
                            message,
                            "ok",
                            new Running(
                                () -> sc.execute("INSERT INTO o VALUES (1)")));
                        a.commit();
                        check(
                            message,
                            "ok",
                            new Running(
                                () -> sc.execute(
                                    "ALTER TABLE t ADD COLUMN y INT")));
                        assertEquals(
                            message,
                            "1 5 null 2 5 null",
                            get(sb, "SELECT * FROM t ORDER BY id"));
                        db.s.execute("SHUTDOWN IMMEDIATELY");
                    });
                }
            }
        }

        runAll(9, actions);
    }

    private static void createRoutines(Statement s) throws SQLException {

        String start = "() MODIFIES SQL DATA BEGIN ATOMIC DECLARE i INT"
                       + " DEFAULT 1; ";

        s.execute("CREATE PROCEDURE loop1" + start
                  + "WHILE i > 0 DO SET i = MOD(i, 9) + 1; END WHILE; END");
        s.execute("CREATE PROCEDURE loop2" + start
                  + "REPEAT SET i = MOD(i, 9) + 1; UNTIL i < 0 END REPEAT;"
                  + " END");
        s.execute("CREATE PROCEDURE loop3" + start
                  + "a: LOOP SET i = MOD(i, 9) + 1; END LOOP a; END");
        s.execute("CREATE PROCEDURE loop4" + start
                  + "a: LOOP IF i < 0 THEN LEAVE a; END IF; END LOOP a; END");
        s.execute("CREATE PROCEDURE loop5" + start
                  + "a: LOOP BEGIN ATOMIC DECLARE x INT; SET x = i; END;"
                  + " END LOOP a; END");
        s.execute("CREATE PROCEDURE loop6" + start
                  + "INSERT INTO o VALUES (7); FOR SELECT a.x FROM"
                  + " UNNEST(SEQUENCE_ARRAY(1, 1000, 1)) a(x), "
                  + " UNNEST(SEQUENCE_ARRAY(1, 1000, 1)) b(y) DO"
                  + " UPDATE t SET v = v + 1; UPDATE t SET v = v + 1; END FOR;"
                  + " END");
        s.execute("CREATE PROCEDURE loop7" + start
                  + "WHILE i > 0 DO UPDATE t SET v = v + 1; END WHILE; END");

        // the handlers are not executed
        s.execute("CREATE PROCEDURE loop8" + start
                  + "DECLARE CONTINUE HANDLER FOR SQLEXCEPTION, NOT FOUND"
                  + " SET i = 1; DECLARE CONTINUE HANDLER FOR SQLSTATE '40502'"
                  + " SET i = 2; WHILE i > 0 DO BEGIN ATOMIC DECLARE EXIT"
                  + " HANDLER FOR SQLEXCEPTION INSERT INTO o VALUES (i);"
                  + " UPDATE t SET v = v + 1; SET i = MOD(i, 9) + 1; END;"
                  + " END WHILE; END");

        // without a loop
        s.execute("CREATE FUNCTION calls(n INT) RETURNS INT CONTAINS SQL"
                  + " RETURN n");
        s.execute("ALTER SPECIFIC ROUTINE "
                  + get(s, "SELECT specific_name FROM"
                        + " INFORMATION_SCHEMA.ROUTINES WHERE"
                        + " routine_name = 'CALLS'") + " BODY RETURN CASE"
                        + " WHEN n < 1 THEN 1 ELSE calls(n - 1) + calls(n - 2)"
                        + " END");
        s.execute("CREATE FUNCTION endless(n INT) RETURNS INT BEGIN ATOMIC"
                  + " DECLARE i INT; SET i = n; WHILE i > 0 DO SET i ="
                  + " MOD(i, 9) + 1; END WHILE; RETURN i; END");
        s.execute("CREATE TABLE w(k INT)");
        s.execute("CREATE TRIGGER wt AFTER INSERT ON w REFERENCING NEW AS n"
                  + " FOR EACH ROW BEGIN ATOMIC DECLARE i INT DEFAULT 1;"
                  + " WHILE i > 0 DO SET i = MOD(i, 9) + 1; END WHILE; END");
        s.execute("CREATE TABLE big(i INT)");
        s.execute("INSERT INTO big SELECT x FROM"
                  + " UNNEST(SEQUENCE_ARRAY(1, 5000, 1)) a(x)");
    }

    private static void checkRunning(
            String mode,
            String sql,
            boolean autoCommit,
            String way)
            throws Exception {

        String message = mode + ", " + sql + ", " + autoCommit + ", " + way;
        Db     db      = new Db(mode);

        createRoutines(db.s);

        Connection b  = db.connect();
        Statement  sb = b.createStatement();

        b.setAutoCommit(autoCommit);
        sb.execute("INSERT INTO o VALUES (1)");
        end(message, db, way, b, sb, () -> sb.execute(sql));

        // only the statement is undone
        assertEquals(
            message,
            "0 0",
            get(sb, "SELECT v FROM t ORDER BY id"));
        assertEquals(message, "1", get(sb, "SELECT id FROM o"));
        assertEquals(message, "0", get(sb, "SELECT COUNT(*) FROM w"));
        sb.execute("INSERT INTO o VALUES (2)");
        b.setAutoCommit(true);
        assertEquals(message, "1 2", get(db.s, "SELECT id FROM o ORDER BY id"));
        db.s.execute("SHUTDOWN");
    }

    public void testRunning() throws Exception {

        String[] list = {
            "CALL loop1()", "CALL loop2()", "CALL loop3()", "CALL loop4()",
            "CALL loop5()", "CALL loop6()", "CALL loop7()", "CALL loop8()",
            "CALL calls(200)", "SELECT calls(200) FROM t",
            "VALUES endless(1)", "INSERT INTO w VALUES (1)",
            "UPDATE t SET v = endless(id)",
            "SELECT COUNT(*) FROM big a, big b, big c WHERE a.i + b.i = c.i",
            "INSERT INTO t SELECT a.i * 5000 + b.i, 1 FROM big a, big b, big c"
            + " WHERE a.i + b.i + c.i = 7 AND a.i > 5",
            "DELETE FROM t WHERE (SELECT COUNT(*) FROM big a, big b WHERE"
            + " a.i * b.i * t.id > 0) = 0"
        };
        Map<String, Action> actions = new LinkedHashMap<>();
        int                 count   = 0;

        for (String sql : list) {
            for (String mode : MODES) {
                for (String way : WAYS) {
                    final boolean autoCommit = count++ % 2 == 0;

                    actions.put(
                        sql + mode + way,
                        () -> checkRunning(mode, sql, autoCommit, way));
                }
            }
        }

        runAll(8, actions);
    }

    /**
     * There is nothing to end.
     */
    public void testNothingToCancel() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Connection b  = connect();
            Statement  sb = b.createStatement();
            PreparedStatement p = b.prepareStatement(
                "INSERT INTO o VALUES (?)");
            String     end = "ALTER SESSION "
                             + get(sb, "CALL SESSION_ID()") + " END STATEMENT";
            int        count = 0;

            sb.cancel();
            s.execute(end);

            for (boolean autoCommit : new boolean[]{ true, false }) {
                b.setAutoCommit(autoCommit);

                for (int i = 0; i < 3; i++) {
                    p.setInt(1, i);
                    p.execute();
                    sb.cancel();
                    p.cancel();
                    s.execute(end);
                    sb.execute("INSERT INTO o VALUES (" + i + ")");
                    sb.cancel();

                    try {
                        sb.execute("INSERT INTO t VALUES (1, 1)");
                        fail();
                    } catch (SQLException e) {
                        assertEquals("23505", e.getSQLState());
                    }

                    p.cancel();
                    assertEquals(
                        String.valueOf(count += 2),
                        get(sb, "SELECT COUNT(*) FROM o"));
                    sb.cancel();
                    b.commit();
                    sb.cancel();
                    s.execute(end);
                }
            }

            // the own statement
            s.execute("ALTER SESSION " + get(s, "CALL SESSION_ID()")
                      + " END STATEMENT");
            assertEquals("12", get(s, "SELECT COUNT(*) FROM o"));
            s.execute("SHUTDOWN");
        }
    }

    /**
     * The limit is for each statement and does not hold after its end.
     */
    public void testStatementInTime() throws Exception {

        open("MVLOCKS");

        Connection b  = connect();
        Statement  sb = b.createStatement();

        sb.setQueryTimeout(1);

        long end = System.currentTimeMillis() + 2500;

        while (System.currentTimeMillis() < end) {
            sb.execute("UPDATE t SET v = v + 1");
        }

        sb.setQueryTimeout(0);

        Connection a = connect();

        a.setAutoCommit(false);
        a.createStatement().execute("UPDATE t SET v = 0");

        Running running = start(sb, "UPDATE t SET v = v + 1");

        assertNull(running.getState(2500));
        a.commit();
        check("without a limit", "ok", running);
        assertEquals("1 1", get(s, "SELECT v FROM t"));

        // very long limits
        sb.setQueryTimeout(Integer.MAX_VALUE);
        a.createStatement().execute("UPDATE t SET v = 5");

        running = start(sb, "UPDATE t SET v = v + 1");

        assertNull(running.getState(2500));
        a.commit();
        check("a long limit", "ok", running);
        s.execute("SHUTDOWN");
    }

    /**
     * The whole batch ends, no matter if a statement was executed at the time
     * or if one has just ended.
     */
    public void testBatch() throws Exception {

        open("MVLOCKS");

        for (int i = 0; i < 40; i++) {
            Connection        b = connect();
            PreparedStatement p = b.prepareStatement(
                "INSERT INTO o VALUES (?)");
            Statement direct = b.createStatement();
            boolean   isPrepared = i % 2 == 0;
            Statement batch      = isPrepared
                                   ? p
                                   : direct;

            b.setAutoCommit(i % 4 < 2);

            for (int j = 0; j < 100000; j++) {
                if (isPrepared) {
                    p.setInt(1, j);
                    p.addBatch();
                } else {
                    direct.addBatch("INSERT INTO o VALUES (" + j + ")");
                }
            }

            int[] count   = { -1 };
            Running running = start(() -> {
                try {
                    batch.executeBatch();
                } catch (BatchUpdateException e) {
                    count[0] = e.getUpdateCounts().length;

                    throw e;
                }
            });

            assertNull(running.getState(5 + i % 7));
            batch.cancel();
            check("batch " + i, "40502", running);
            assertTrue(count[0] + "", count[0] >= 0 && count[0] < 100000);

            // the statements before are not undone
            assertEquals(
                String.valueOf(count[0]),
                get(direct, "SELECT COUNT(*) FROM o"));
            direct.execute("DELETE FROM o");
            b.commit();
            b.close();
        }

        // several statements in one string
        Connection b  = connect();
        Statement  sb = b.createStatement();

        createRoutines(s);

        Running running = start(
            sb,
            "INSERT INTO o VALUES (1); CALL loop1(); INSERT INTO o VALUES (2)");

        assertTrue(running.runs());
        sb.cancel();
        check("several statements", "40502", running);
        assertEquals("1", get(s, "SELECT id FROM o"));
        s.execute("SHUTDOWN");
    }

    /**
     * Several sessions wait for each other all the time while their statements
     * are cancelled at random. Each transaction keeps the sum of the values.
     */
    public void testCancelUnderLoad() throws Exception {

        final int sessions = 5;

        for (String mode : MODES) {
            open(mode);
            s.execute("INSERT INTO t VALUES (3, 0), (4, 0)");

            Statement[]   statements = new Statement[sessions];
            Running[]     workers    = new Running[sessions];
            AtomicBoolean end        = new AtomicBoolean();
            AtomicInteger commits    = new AtomicInteger();
            AtomicInteger cancelled  = new AtomicInteger();

            for (int i = 0; i < sessions; i++) {
                Connection c      = connect();
                Statement  worker = c.createStatement();
                Random     random = new Random(i);

                c.setAutoCommit(false);

                statements[i] = worker;
                workers[i]    = start(() -> {
                    while (!end.get()) {
                        int from = random.nextInt(4) + 1;
                        int to   = random.nextInt(4) + 1;

                        try {
                            worker.execute("UPDATE t SET v = v - 1"
                                           + " WHERE id = " + from);
                            worker.execute("INSERT INTO o VALUES (0)");
                            worker.execute("UPDATE t SET v = v + 1"
                                           + " WHERE id = " + to);
                            c.commit();
                            commits.incrementAndGet();
                        } catch (SQLException e) {
                            String state = e.getSQLState();

                            c.rollback();

                            if (state.equals("40502")) {
                                cancelled.incrementAndGet();
                            } else if (!state.equals("40001")) {
                                throw e;
                            }
                        }
                    }
                });
            }

            Random random = new Random(99);
            long   time   = System.currentTimeMillis() + 1500;

            while (System.currentTimeMillis() < time) {
                statements[random.nextInt(sessions)].cancel();

                if (random.nextInt(4) == 0) {
                    Thread.sleep(1);
                }
            }

            // without the cancelling
            Thread.sleep(200);

            int count = commits.get();

            Thread.sleep(200);
            assertTrue(mode, commits.get() > count);
            end.set(true);

            for (Running worker : workers) {
                check(mode, "ok", worker);
            }

            assertTrue(mode + " " + cancelled, cancelled.get() > 10);
            assertEquals(mode, "0", get(s, "SELECT SUM(v) FROM t"));
            assertEquals(
                mode,
                String.valueOf(commits),
                get(s, "SELECT COUNT(*) FROM o"));
            s.execute("SHUTDOWN");
        }
    }

    private static HashSet<String> accessibleMethods() throws Exception {

        Field field = HsqlDatabaseProperties.class.getDeclaredField(
            "accessibleJavaMethodNames");

        field.setAccessible(true);

        return (HashSet<String>) field.get(null);
    }

    /**
     * Executes a statement with its own limit, and returns its SQLSTATE.
     */
    public static String nested(
            Connection c,
            String sql,
            int seconds)
            throws SQLException {

        try (Statement s = c.createStatement()) {
            s.setQueryTimeout(seconds);
            s.execute(sql);
        } catch (SQLException e) {
            return e.getSQLState();
        }

        return "ok";
    }

    /** The value of a query that must end in time. */
    private String getInTime(String sql) throws Exception {

        String[] value = new String[1];

        check(sql, "ok", start(() -> value[0] = get(s, sql)));

        return value[0];
    }

    public void testStatementOfRoutine() throws Exception {

        String name = getClass().getName();

        accessibleMethods().add(name + ".*");

        try {
            open("MVLOCKS");
            createRoutines(s);
            s.execute("CREATE FUNCTION nested(q VARCHAR(200), n INT) RETURNS"
                      + " VARCHAR(20) LANGUAGE JAVA PARAMETER STYLE JAVA"
                      + " READS SQL DATA EXTERNAL NAME 'CLASSPATH:" + name
                      + ".nested'");

            // only the inner limit
            assertEquals(
                "40502 5",
                getInTime("SELECT nested('VALUES endless(1)', 1), 5"
                          + " FROM (VALUES 1)"));

            // the outer limit is longer
            s.setQueryTimeout(30);
            assertEquals(
                "40502 ok 40502",
                getInTime("SELECT nested('VALUES endless(1)', 1),"
                          + " nested('VALUES 1', 1),"
                          + " nested('VALUES endless(1)', 1)"
                          + " FROM (VALUES 1)"));

            // the outer limit is shorter
            for (int inner : new int[]{ 0, 30 }) {
                s.setQueryTimeout(1);

                String sql = "SELECT nested('VALUES endless(1)', " + inner
                             + "), endless(1) FROM (VALUES 1)";

                check("outer limit, " + inner, "40502", start(s, sql));

                // it holds after the end of an inner statement
                sql = "SELECT nested('VALUES 1', " + inner
                      + "), endless(1) FROM (VALUES 1)";

                check("outer limit after, " + inner, "40502", start(s, sql));
            }

            s.setQueryTimeout(0);
            assertEquals("ok", get(s, "VALUES nested('VALUES 1', 1)"));
            s.execute("SHUTDOWN");
        } finally {
            accessibleMethods().remove(name + ".*");
        }
    }

    public void testServer() throws Exception {

        open("MVLOCKS");
        createRoutines(s);

        Server server = startServer(db, false);

        try {
            Connection a  = connect();
            Connection b  = connect(server);
            Statement  sb = b.createStatement();

            a.setAutoCommit(false);
            a.createStatement().execute("UPDATE t SET v = 5");

            for (String way : WAYS) {
                for (String sql : new String[]{ "UPDATE t SET v = 6", LOOP }) {
                    String message = way + " " + sql;

                    end(message, db, way, b, sb, () -> sb.execute(sql));
                }
            }

            a.commit();
            assertEquals("5 5", get(sb, "SELECT v FROM t"));
            b.close();
        } finally {
            check("stop", "ok", start(() -> server.stop()));
        }

        s.execute("SHUTDOWN");
    }

    /**
     * The transaction of an interrupted thread is rolled back. Nobody waits
     * for it.
     */
    public void testInterrupt() throws Exception {

        for (String mode : MODES) {
            open(mode);
            s.execute("SET DATABASE TRANSACTION ROLLBACK ON INTERRUPT TRUE");

            Connection a  = connect();
            Connection b  = connect();
            Statement  sa = a.createStatement();
            Statement  sb = b.createStatement();

            a.setAutoCommit(false);
            b.setAutoCommit(false);
            sb.execute("INSERT INTO o VALUES (1)");
            sa.execute("UPDATE t SET v = 5");

            Thread[] thread  = new Thread[1];
            Running  running = start(() -> {
                thread[0] = Thread.currentThread();

                sb.execute("UPDATE t SET v = 6");
            });

            assertTrue(mode, running.runs());
            thread[0].interrupt();
            check(mode, "40001", running);
            check(mode, "ok", start(sb, "INSERT INTO o VALUES (2)"));

            Running insert = start(sa, "INSERT INTO o VALUES (3)");

            if (!mode.equals("MVCC")) {
                assertTrue(mode, insert.runs());
            }

            b.commit();
            check(mode, "ok", insert);
            a.commit();
            assertEquals(mode, "2 3", get(s, "SELECT id FROM o ORDER BY id"));
            s.execute("SHUTDOWN");
        }
    }
}
