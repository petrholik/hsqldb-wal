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
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * ALTER SESSION ... RELEASE rolls back the transaction of another session and
 * ALTER SESSION ... CLOSE closes a session without a transaction, no matter
 * what the session does. The other sessions are not stopped.
 */
@ForSubject(Session.class)
public class AlterSessionTest extends WaitTestCase {

    private static final String LOOP =
        "BEGIN ATOMIC DECLARE i INT DEFAULT 1; WHILE i > 0 DO SET i ="
        + " MOD(i, 9) + 1; END WHILE; END";
    private static final String LONG =
        "SELECT COUNT(*) FROM big a, big b, big c WHERE a.i + b.i = c.i";

    private static void createRoutines(Statement s) throws SQLException {

        s.execute("CREATE PROCEDURE endless() MODIFIES SQL DATA " + LOOP);
        s.execute("CREATE PROCEDURE handled() MODIFIES SQL DATA BEGIN ATOMIC"
                  + " DECLARE CONTINUE HANDLER FOR SQLEXCEPTION INSERT INTO o"
                  + " VALUES (8); UPDATE t SET v = v + 1; CALL endless();"
                  + " END");
        s.execute("CREATE TABLE big(i INT)");
        s.execute("INSERT INTO big SELECT x FROM"
                  + " UNNEST(SEQUENCE_ARRAY(1, 5000, 1)) a(x)");
    }

    /** Executes an ALTER SESSION, which never waits. */
    private static void alter(
            String message,
            Db db,
            String id,
            String action)
            throws Exception {

        String sql = "ALTER SESSION " + id + " " + action;

        check(message + " " + action, "ok", new Running(
            () -> db.s.execute(sql)));
    }

    private static String getId(Statement s) throws SQLException {
        return get(s, "CALL SESSION_ID()");
    }

    private static String execute(Statement st, String sql) {

        try {
            st.execute(sql);

            return "ok";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** Another connection can use all tables at once. */
    private static void checkOthers(
            String message,
            Db db,
            String values,
            String rows)
            throws Exception {

        Connection c  = db.connect();
        Statement  sc = c.createStatement();

        check(message, "ok", new Running(() -> {
            sc.execute("UPDATE t SET v = v + 100");
            sc.execute("UPDATE t SET v = v - 100");
            sc.execute("INSERT INTO o VALUES (99)");
            sc.execute("DELETE FROM o WHERE id = 99");
        }));
        assertEquals(message, values, get(sc, "SELECT v FROM t ORDER BY id"));
        assertEquals(message, rows, get(sc, "SELECT id FROM o ORDER BY id"));
        c.close();
    }

    /** The statements that are executed when the session is ended. */
    private static final String[] LIST = {
        "UPDATE t SET v = v + 1", "CALL endless()", "CALL handled()", LONG,
        "INSERT INTO t SELECT a.i * 5000 + b.i, 1 FROM big a, big b, big c"
        + " WHERE a.i + b.i + c.i = 7 AND a.i > 5"
    };

    /**
     * @param state 0: autocommit, 1: the first statement of a transaction, 2: a
     *   later one
     * @param isWaiting if the statement waits for another session
     */
    private static void checkExecuting(
            String mode,
            String sql,
            int state,
            boolean isWaiting,
            boolean isClosed)
            throws Exception {

        String message = mode + ", " + sql + ", " + state + ", " + isWaiting
                         + ", " + isClosed;
        Db     db      = new Db(mode);

        createRoutines(db.s);

        Connection a  = db.connect();
        Connection b  = db.connect();
        Statement  sa = a.createStatement();
        Statement  sb = b.createStatement();
        String     id = getId(sb);

        a.setAutoCommit(false);
        b.setAutoCommit(state == 0);

        if (state == 2) {
            sb.execute("INSERT INTO o VALUES (1)");
        }

        if (isWaiting) {
            sa.execute("UPDATE t SET v = 5");
        }

        Running running = new Running(b, () -> sb.execute(sql));

        assertTrue(message, running.runs());
        alter(message, db, id, "RELEASE");

        if (isClosed) {
            alter(message, db, id, "CLOSE");
        }

        check(message, "40001", running);

        if (isWaiting) {

            // it does not wait for the closed one
            check(
                message,
                "ok",
                new Running(() -> sa.execute("INSERT INTO o VALUES (3)")));
            a.commit();
        }

        checkOthers(
            message,
            db,
            isWaiting
            ? "5 5"
            : "0 0",
            isWaiting
            ? "3"
            : "");

        if (isClosed) {

            // the loss of the transaction has been reported
            b.commit();
            assertEquals(message, "08503", execute(sb, "VALUES 1"));
            assertEquals(
                message,
                "0",
                get(db.s, "SELECT COUNT(*) FROM INFORMATION_SCHEMA"
                    + ".SYSTEM_SESSIONS WHERE session_id = " + id));
        } else {
            assertEquals(message, id, getId(sb));
            sb.execute("UPDATE t SET v = 7");
            b.setAutoCommit(true);
            assertEquals(message, "7 7", get(db.s, "SELECT v FROM t"));
        }

        db.s.execute("SHUTDOWN");
    }

    public void testExecuting() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            for (int i = 0; i < LIST.length; i++) {
                String  sql       = LIST[i];
                boolean isWaiting = i == 0;

                for (int state = 0; state < 3; state++) {
                    for (int k = 0; k < 2; k++) {
                        final int     n        = state;
                        final boolean isClosed = k == 0;

                        actions.put(
                            mode + sql + state + k,
                            () -> checkExecuting(
                                mode, sql, n, isWaiting, isClosed));
                    }
                }
            }
        }

        runAll(8, actions);
    }

    /**
     * CLOSE alone ends a statement that has no transaction yet.
     */
    public void testCloseWithoutTransaction() throws Exception {

        for (String mode : MODES) {
            for (boolean autoCommit : new boolean[]{ true, false }) {
                for (String sql : new String[]{ LIST[0], LIST[1] }) {
                    String message = mode + ", " + autoCommit + ", " + sql;

                    open(mode);
                    createRoutines(s);

                    Connection a  = connect();
                    Connection b  = connect();
                    Statement  sa = a.createStatement();
                    Statement  sb = b.createStatement();
                    String     id = getId(sb);

                    a.setAutoCommit(false);
                    b.setAutoCommit(autoCommit);
                    sa.execute("UPDATE t SET v = 5");

                    Running running = start(sb, sql);

                    assertTrue(message, running.runs());

                    if (mode.equals("MVCC") && sql == LIST[0]) {

                        // the transaction has started before the wait
                        alter(message, db, id, "RELEASE");
                    }

                    alter(message, db, id, "CLOSE");
                    check(message, "40001", running);
                    a.commit();
                    checkOthers(message, db, "5 5", "");
                    assertEquals(message, "08503", execute(sb, "VALUES 1"));
                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    private static final String[][] CHANGES = {
        { "ALTER TABLE big ADD COLUMN c INT DEFAULT 5",
          "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE"
          + " TABLE_NAME = 'BIG' AND COLUMN_NAME = 'C'" },
        { "ALTER TABLE big ALTER COLUMN i VARCHAR(20)",
          "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE"
          + " TABLE_NAME = 'BIG' AND DATA_TYPE LIKE '%VARYING'" },
        { "CREATE INDEX ix ON big(i)",
          "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SYSTEM_INDEXINFO"
          + " WHERE INDEX_NAME = 'IX'" },
        { "CREATE TABLE copy AS (SELECT * FROM big) WITH DATA",
          "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE"
          + " TABLE_NAME = 'COPY'" },
        { "ALTER TABLE big ADD CONSTRAINT ck CHECK (i > 0)",
          "SELECT COUNT(*) FROM INFORMATION_SCHEMA.CHECK_CONSTRAINTS WHERE"
          + " CONSTRAINT_NAME = 'CK'" }
    };

    /**
     * A change of the schema cannot be rolled back. The session is told that
     * it failed only if it was not made.
     */
    public void testSchemaChange() throws Exception {

        Random random = new Random(3);
        int    made   = 0;
        int    failed = 0;

        for (String mode : MODES) {
            for (String[] change : CHANGES) {
                for (int i = 0; i < 12; i++) {
                    String message = mode + ", " + change[0] + ", " + i;

                    open(mode);
                    createRoutines(s);
                    s.execute("INSERT INTO big SELECT i + 5000 FROM big");

                    Connection b       = connect();
                    Statement  sb      = b.createStatement();
                    String     id      = getId(sb);
                    boolean    isClose = i % 3 == 0;

                    b.setAutoCommit(i % 2 == 0);

                    Running running = start(sb, change[0]);

                    // the first ones end before the statement
                    java.util.concurrent.locks.LockSupport.parkNanos(
                        (long) (random.nextDouble() * i * 1500000));
                    alter(message, db, id, "RELEASE");

                    if (isClose) {
                        alter(message, db, id, "CLOSE");
                    }

                    String  state  = running.getState(LIMIT);
                    boolean isMade = get(s, change[1]).equals("1");

                    if (isMade) {
                        assertEquals(message, "ok", state);

                        made++;
                    } else if (!"08503".equals(state)) {
                        assertEquals(message, "40001", state);

                        failed++;
                    }

                    assertEquals(message, "10000",
                                 get(s, "SELECT COUNT(*) FROM big"));

                    // it can be made again or used
                    if (!isMade) {
                        s.execute(change[0]);
                        assertEquals(message, "1", get(s, change[1]));
                    }

                    checkOthers(message, db, "0 0", "");
                    s.execute("SHUTDOWN");
                }
            }
        }

        assertTrue(made + " " + failed, made > 0);
    }

    /**
     * A change of the schema that waits for the end of a transaction.
     */
    public void testWaitingSchemaChange() throws Exception {

        for (String mode : MODES) {
            for (String[] change : CHANGES) {
                for (boolean isClosed : new boolean[]{ true, false }) {
                    String message = mode + ", " + change[0] + ", " + isClosed;

                    open(mode);
                    createRoutines(s);

                    Connection a  = connect();
                    Connection b  = connect();
                    Statement  sa = a.createStatement();
                    Statement  sb = b.createStatement();
                    String     id = getId(sb);

                    a.setAutoCommit(false);
                    sa.execute("INSERT INTO big VALUES (3)");

                    Running running = start(sb, change[0]);

                    assertTrue(message, running.runs());
                    alter(message, db, id, "RELEASE");

                    if (isClosed) {
                        alter(message, db, id, "CLOSE");
                    }

                    check(message, "40001", running);
                    a.commit();
                    assertEquals(message, "0", get(s, change[1]));
                    s.execute(change[0]);
                    assertEquals(message, "1", get(s, change[1]));
                    checkOthers(message, db, "0 0", "");
                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    /**
     * The session does nothing, in a transaction or without one.
     */
    public void testIdle() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Connection b  = connect();
            Statement  sb = b.createStatement();
            String     id = getId(sb);

            // there is nothing to roll back
            alter(mode, db, id, "RELEASE");
            assertEquals(mode, id, getId(sb));
            b.setAutoCommit(false);
            alter(mode, db, id, "RELEASE");
            sb.execute("INSERT INTO o VALUES (1)");
            b.commit();
            alter(mode, db, id, "RELEASE");
            checkOthers(mode, db, "0 0", "1");

            // a session with a transaction is not closed
            sb.execute("UPDATE t SET v = 3");
            alter(mode, db, id, "CLOSE");
            assertEquals(mode, "3 3", get(sb, "SELECT v FROM t"));
            b.commit();
            checkOthers(mode, db, "3 3", "1");

            // the locks are released at once
            sb.execute("UPDATE t SET v = 4");
            sb.execute("INSERT INTO o VALUES (2)");
            alter(mode, db, id, "RELEASE");
            checkOthers(mode, db, "3 3", "1");
            b.rollback();
            assertEquals(mode, id, getId(sb));
            sb.execute("UPDATE t SET v = 6");
            b.commit();
            checkOthers(mode, db, "6 6", "1");

            // a waiting session gets the locks
            sb.execute("UPDATE t SET v = 4");

            Connection c       = connect();
            Running    running = start(c.createStatement(),
                                       "UPDATE t SET v = v + 1");

            assertTrue(mode, running.runs());
            alter(mode, db, id, "RELEASE");
            check(mode, "ok", running);
            alter(mode, db, id, "CLOSE");
            assertEquals(mode, "08503", execute(sb, "VALUES 1"));
            checkOthers(mode, db, "7 7", "1");

            // it is unknown now
            assertEquals(
                mode,
                "2E000",
                execute(s, "ALTER SESSION " + id + " CLOSE"));
            assertEquals(
                mode,
                "2E000",
                execute(s, "ALTER SESSION 99999999 RELEASE"));
            s.execute("SHUTDOWN");
        }
    }

    /** What the application does first after its transaction was released. */
    private interface Next {
        void run(Connection c, Statement st) throws Exception;
    }

    /**
     * The application is told that its transaction has been rolled back.
     * Otherwise only its next changes would be stored.
     */
    public void testReleasedTransaction() throws Exception {

        Map<String, Next> failing = new LinkedHashMap<>();
        Map<String, Next> working = new LinkedHashMap<>();

        for (String sql : new String[]{
            "INSERT INTO o VALUES (2)", "SELECT * FROM t", "VALUES 1",
            "COMMIT", "COMMIT AND CHAIN", "CALL endless()",
            "ROLLBACK TO SAVEPOINT a", "CREATE TABLE n(i INT)"
        }) {
            failing.put(sql, (c, st) -> st.execute(sql));
        }

        failing.put("prepared", (c, st) -> c.prepareStatement(
            "INSERT INTO o VALUES (2)").execute());
        failing.put("commit", (c, st) -> c.commit());
        failing.put("setAutoCommit", (c, st) -> c.setAutoCommit(true));
        failing.put("batch", (c, st) -> {
            st.addBatch("INSERT INTO o VALUES (2)");
            st.addBatch("INSERT INTO o VALUES (3)");
            st.executeBatch();
        });
        working.put("ROLLBACK", (c, st) -> st.execute("ROLLBACK"));
        working.put("AND CHAIN", (c, st) -> st.execute("ROLLBACK AND CHAIN"));
        working.put("rollback", (c, st) -> c.rollback());

        for (String mode : MODES) {
            open(mode);
            createRoutines(s);

            for (boolean isFailing : new boolean[]{ true, false }) {
                for (Map.Entry<String, Next> entry : (isFailing
                                                      ? failing
                                                      : working).entrySet()) {
                    String     message = mode + ", " + entry.getKey();
                    Connection b       = connect();
                    Statement  sb      = b.createStatement();
                    String     id      = getId(sb);

                    b.setAutoCommit(false);
                    sb.execute("INSERT INTO o VALUES (1)");
                    sb.execute("SAVEPOINT a");
                    alter(message, db, id, "RELEASE");
                    check(
                        message,
                        isFailing
                        ? "40001"
                        : "ok",
                        start(() -> entry.getValue().run(b, sb)));

                    // only once
                    b.setAutoCommit(false);
                    sb.execute("INSERT INTO o VALUES (4)");
                    b.commit();
                    assertEquals(
                        message,
                        "4",
                        get(s, "SELECT id FROM o ORDER BY id"));
                    s.execute("DELETE FROM o");

                    // the session has no transaction
                    alter(message, db, id, "RELEASE");
                    b.commit();
                    b.close();
                }
            }

            // the connection is closed after it
            Connection b  = connect();
            Statement  sb = b.createStatement();
            String     id = getId(sb);

            b.setAutoCommit(false);
            sb.execute("INSERT INTO o VALUES (1)");
            alter(mode, db, id, "RELEASE");
            b.close();
            checkOthers(mode, db, "0 0", "");
            s.execute("SHUTDOWN");
        }
    }

    public void testOwnSession() throws Exception {

        for (String mode : MODES) {
            open(mode);

            String id = getId(s);

            admin.setAutoCommit(false);
            s.execute("INSERT INTO o VALUES (1)");
            alter(mode, db, id, "CLOSE");
            alter(mode, db, id, "END STATEMENT");
            assertEquals(mode, "1", get(s, "SELECT id FROM o"));
            alter(mode, db, id, "RELEASE");
            assertEquals(mode, "", get(s, "SELECT id FROM o"));
            alter(mode, db, id, "CLOSE");
            s.execute("INSERT INTO o VALUES (2)");
            admin.commit();
            assertEquals(mode, "2", get(s, "SELECT id FROM o"));
            admin.setAutoCommit(true);
            alter(mode, db, id, "RELEASE");
            alter(mode, db, id, "CLOSE");
            checkOthers(mode, db, "0 0", "2");
            s.execute("SHUTDOWN");
        }
    }

    /**
     * Only an administrator can end other sessions.
     */
    public void testRights() throws Exception {

        open("MVLOCKS");
        s.execute("CREATE USER u PASSWORD 'u'");

        String     id = getId(s);
        Connection b  = java.sql.DriverManager.getConnection(db.url, "U", "u");
        Statement  sb = b.createStatement();

        admin.setAutoCommit(false);
        s.execute("INSERT INTO o VALUES (1)");

        for (String action : new String[]{ "RELEASE", "CLOSE",
                                           "END STATEMENT" }) {
            assertEquals(
                action,
                "42507",
                execute(sb, "ALTER SESSION " + id + " " + action));
            assertEquals(
                action,
                "42507",
                execute(sb, "ALTER SESSION " + getId(sb) + " " + action));
        }

        admin.commit();
        assertEquals("1", get(s, "SELECT id FROM o"));
        s.execute("SHUTDOWN");
    }

    public void testServer() throws Exception {

        for (boolean isHttp : new boolean[]{ false, true }) {
            String message = "http " + isHttp;

            open("MVLOCKS");
            createRoutines(s);

            Server server = startServer(db, isHttp);

            try {
                Connection b  = connect(server);
                Statement  sb = b.createStatement();
                String     id = getId(sb);

                b.setAutoCommit(false);
                sb.execute("INSERT INTO o VALUES (1)");

                Running running = start(sb, LONG);

                assertTrue(message, running.runs());
                alter(message, db, id, "RELEASE");
                check(message, "40001", running);
                checkOthers(message, db, "0 0", "");
                assertEquals(message, id, getId(sb));

                running = start(sb, "CALL endless()");

                assertTrue(message, running.runs());
                alter(message, db, id, "RELEASE");
                alter(message, db, id, "CLOSE");
                check(message, "40001", running);

                assertEquals(
                    message,
                    isHttp
                    ? "S0504"
                    : "08503",
                    execute(sb, "VALUES 1"));
                checkOthers(message, db, "0 0", "");
            } finally {
                check("stop", "ok", start(() -> server.stop()));
            }

            s.execute("SHUTDOWN");
        }
    }

    /**
     * Two sessions end each other at the same time.
     */
    public void testEachOther() throws Exception {

        open("MVLOCKS");

        for (int i = 0; i < 300; i++) {
            Connection[] list    = { connect(), connect() };
            Statement[]  st      = { list[0].createStatement(),
                                     list[1].createStatement() };
            String[]     id      = { getId(st[0]), getId(st[1]) };
            Running[]    running = new Running[2];

            // both are ready before one of them can end the other
            for (int k = 0; k < 2; k++) {
                list[k].setAutoCommit(false);
                st[k].execute("SELECT * FROM t");
            }

            for (int k = 0; k < 2; k++) {
                final int n = k;

                running[n] = start(() -> {
                    execute(st[n], "ALTER SESSION " + id[1 - n] + " RELEASE");
                    execute(st[n], "ALTER SESSION " + id[1 - n] + " CLOSE");
                });
            }

            check("first", "ok", running[0]);
            check("second", "ok", running[1]);

            // at least one is closed
            assertTrue(list[0].isClosed() || list[1].isClosed()
                       || execute(st[0], "VALUES 1").equals("08503")
                       || execute(st[1], "VALUES 1").equals("08503"));
            list[0].close();
            list[1].close();
        }

        assertEquals(
            "1",
            get(s, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SYSTEM_SESSIONS"));
        checkOthers("each other", db, "0 0", "");
        s.execute("SHUTDOWN");
    }

    /**
     * Sessions that wait for each other are ended at random. All statements of
     * a transaction are stored or none.
     */
    public void testUnderLoad() throws Exception {

        final int sessions = 5;

        for (String mode : MODES) {
            open(mode);
            s.execute("INSERT INTO t VALUES (3, 0), (4, 0)");

            Db            database = db;
            Running[]     workers  = new Running[sessions];
            String[]      ids      = new String[sessions];
            AtomicBoolean end      = new AtomicBoolean();
            AtomicInteger commits  = new AtomicInteger();
            AtomicInteger ended    = new AtomicInteger();

            for (int i = 0; i < sessions; i++) {
                final int n = i;

                workers[i] = start(() -> {
                    Random     random = new Random(n);
                    Connection c      = null;
                    Statement  worker = null;

                    while (!end.get()) {
                        try {
                            if (c == null) {
                                c      = database.connect();
                                worker = c.createStatement();
                                ids[n] = getId(worker);

                                c.setAutoCommit(false);
                            }

                            worker.execute(
                                "UPDATE t SET v = v - 1 WHERE id = "
                                + (random.nextInt(4) + 1)
                                + "; INSERT INTO o VALUES (0);"
                                + " UPDATE t SET v = v + 1 WHERE id = "
                                + (random.nextInt(4) + 1));
                            c.commit();
                            commits.incrementAndGet();
                        } catch (SQLException e) {
                            String state = e.getSQLState();

                            if (state.equals("08503")) {
                                c = null;

                                ended.incrementAndGet();
                            } else if (state.equals("40001")) {
                                c.rollback();
                                ended.incrementAndGet();
                            } else {
                                throw e;
                            }
                        }
                    }

                    if (c != null) {
                        c.close();
                    }
                });
            }

            check(mode, "ok", start(() -> {
                Random random = new Random(99);
                long   time   = System.currentTimeMillis() + 1500;

                while (System.currentTimeMillis() < time
                        || ended.get() <= 10) {
                    String id     = ids[random.nextInt(sessions)];
                    String action = random.nextInt(3) == 0
                                    ? " CLOSE"
                                    : " RELEASE";

                    if (id != null) {
                        execute(s, "ALTER SESSION " + id + action);
                    }

                    if (random.nextInt(4) == 0) {
                        Thread.sleep(1);
                    }
                }
            }));
            Thread.sleep(200);

            int  count = commits.get();
            long limit = System.currentTimeMillis() + LIMIT;

            while (commits.get() == count
                    && System.currentTimeMillis() < limit) {
                Thread.sleep(10);
            }

            assertTrue(mode, commits.get() > count);
            end.set(true);

            for (Running worker : workers) {
                check(mode, "ok", worker);
            }

            assertEquals(mode, "0", get(s, "SELECT SUM(v) FROM t"));

            // no commit has been reported for a lost transaction
            assertEquals(
                mode,
                String.valueOf(commits),
                get(s, "SELECT COUNT(*) FROM o"));
            s.execute("SHUTDOWN");
        }
    }
}
