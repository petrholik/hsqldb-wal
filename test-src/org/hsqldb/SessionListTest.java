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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.testbase.ForSubject;

/**
 * Statements that look at all the sessions while others are opened, closed or
 * wait for each other: the list of the sessions, DROP USER and DROP SCHEMA.
 */
@ForSubject(SessionManager.class)
public class SessionListTest extends WaitTestCase {

    private static final int    TIME = 700;
    private static final String LIST =
        "SELECT * FROM INFORMATION_SCHEMA.SYSTEM_SESSIONS";

    private final AtomicBoolean end   = new AtomicBoolean();
    private final AtomicInteger count = new AtomicInteger();

    private File dir;

    protected void tearDown() throws Exception {

        super.tearDown();

        if (dir != null) {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }

    /** Repeats the action until the test ends or the action fails. */
    private Running repeat(Action action) {

        return start(() -> {
            try {
                while (!end.get()) {
                    action.run();
                }
            } finally {
                end.set(true);
            }
        });
    }

    /** Executes all actions for some time. All must succeed. */
    private void repeatAll(String message, Action... actions)
            throws Exception {

        Running[] list = new Running[actions.length];

        end.set(false);
        count.set(0);

        for (int i = 0; i < list.length; i++) {
            list[i] = repeat(actions[i]);
        }

        long limit = System.currentTimeMillis() + TIME;

        // on a slow computer until something has been done
        while (!end.get()
                && (System.currentTimeMillis() < limit
                    || count.get() < 20)) {
            Thread.sleep(10);
        }

        end.set(true);

        for (int i = 0; i < list.length; i++) {
            check(message + ", action " + i, "ok", list[i]);
        }
    }

    /** Opens and closes sessions of the user. */
    private Action connects(String user) {

        return () -> {
            try (Connection c = DriverManager.getConnection(
                    db.url,
                    user,
                    "")) {
                c.setAutoCommit(false);
                c.createStatement().execute("INSERT INTO PUBLIC.o VALUES (1)");
                c.rollback();
            }
        };
    }

    /** Reads all columns of the list. */
    private Action reads(String message, Statement statement) {

        return () -> {
            try (ResultSet rs = statement.executeQuery(LIST)) {
                int     columns = rs.getMetaData().getColumnCount();
                boolean isOwn   = false;

                while (rs.next()) {
                    for (int i = 1; i <= columns; i++) {
                        rs.getObject(i);
                    }

                    assertNotNull(message, rs.getString("USER_NAME"));
                    assertNotNull(message, rs.getString("CONNECTED"));

                    isOwn |= LIST.equals(rs.getString("CURRENT_STATEMENT"));
                }

                assertTrue(message, isOwn);
            }

            count.incrementAndGet();
        };
    }

    /** Executes a statement that may fail with one of the states. */
    private Action executes(
            Statement statement,
            String sql,
            String... states) {

        return () -> {
            try {
                statement.execute(sql);
            } catch (SQLException e) {
                for (String state : states) {
                    if (state.equals(e.getSQLState())) {
                        count.incrementAndGet();

                        return;
                    }
                }

                throw new IllegalStateException(sql, e);
            }

            count.incrementAndGet();
        };
    }

    public void testClosedSessions() throws Exception {

        for (String mode : MODES) {
            open(mode);
            s.execute("CREATE USER u PASSWORD '' ADMIN");
            repeatAll(
                mode,
                connects("SA"),
                connects("U"),
                connects("SA"),
                reads(mode, connect().createStatement()),
                reads(mode, connect().createStatement()));
            s.execute("SHUTDOWN");
        }
    }

    /**
     * A user without rights sees only the own session.
     */
    public void testOwnSession() throws Exception {

        open("MVLOCKS");
        s.execute("CREATE USER u PASSWORD ''");
        s.execute("GRANT ALL ON o TO u");

        Connection c = DriverManager.getConnection(db.url, "U", "");

        repeatAll(
            "own",
            connects("SA"),
            connects("U"),
            reads("own", c.createStatement()));
        assertEquals(
            "U",
            get(c.createStatement(),
                "SELECT user_name FROM INFORMATION_SCHEMA.SYSTEM_SESSIONS"));
        s.execute("SHUTDOWN");
    }

    /**
     * The sessions wait for each other all the time.
     */
    public void testWaitingSessions() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Action[] actions = new Action[6];

            for (int i = 0; i < 4; i++) {
                Connection c = connect();
                Statement  u = c.createStatement();

                c.setAutoCommit(false);

                actions[i] = () -> {
                    try {
                        u.execute("UPDATE t SET v = v + 1");
                        c.commit();
                    } catch (SQLException e) {
                        assertEquals("40001", e.getSQLState());
                        c.rollback();
                    }
                };
            }

            actions[4] = reads(mode, connect().createStatement());
            actions[5] = reads(mode, connect().createStatement());

            repeatAll(mode, actions);
            assertEquals(
                mode,
                " ",
                get(s, "SELECT DISTINCT waiting_for_this || ' '"
                       + " || this_waiting_for FROM"
                       + " INFORMATION_SCHEMA.SYSTEM_SESSIONS"));
            s.execute("SHUTDOWN");
        }
    }

    /**
     * Which session waits for which one.
     */
    public void testWaitingIds() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Connection a  = connect();
            Connection b  = connect();
            Statement  sb = b.createStatement();
            String     ia = get(a.createStatement(), "CALL SESSION_ID()");
            String     ib = get(sb, "CALL SESSION_ID()");

            a.setAutoCommit(false);
            a.createStatement().execute("UPDATE t SET v = 5");

            Running running = start(sb, "UPDATE t SET v = 6");

            assertTrue(mode, running.runs());

            String sql = " FROM INFORMATION_SCHEMA.SYSTEM_SESSIONS"
                         + " WHERE session_id = ";

            assertEquals(
                mode,
                ib + "x",
                get(s, "SELECT waiting_for_this || 'x'" + sql + ia));
            assertEquals(
                mode,
                "x UPDATE t SET v = 6",
                get(s, "SELECT waiting_for_this || 'x', current_statement"
                       + sql + ib));
            a.commit();
            check(mode, "ok", running);
            s.execute("SHUTDOWN");
        }
    }

    /**
     * A user with a session cannot be dropped, one with a closed session can.
     */
    public void testDropUser() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Statement sc = connect().createStatement();

            s.execute("CREATE USER u PASSWORD '' ADMIN");
            repeatAll(
                mode,
                () -> {

                    // the user has no session for a while
                    Thread.sleep(1);

                    try {
                        connects("U").run();
                    } catch (SQLException e) {

                        // the user has been dropped before or after the
                        // connect, or while the statement waited
                        assertTrue(
                            e.toString(),
                            e.getSQLState().startsWith("28")
                            || e.getSQLState().equals("42501")
                            || e.getSQLState().equals("40001"));
                    }
                },
                () -> {
                    executes(sc, "DROP USER u", "42539").run();
                    executes(sc, "CREATE USER u PASSWORD '' ADMIN",
                             "28503").run();
                });
            s.execute("SHUTDOWN");
        }
    }

    /**
     * The check that DROP USER makes, as often as possible.
     */
    public void testActiveUser() throws Exception {

        open("MVLOCKS");
        s.execute("CREATE USER u PASSWORD '' ADMIN");

        SessionManager manager =
            findSession(connect()).getDatabase().getSessionManager();

        assertTrue(manager.isUserActive("SA"));
        assertFalse(manager.isUserActive("U"));
        assertFalse(manager.isUserActive("NONE"));

        Action checks = () -> {
            for (int i = 0; i < 1000; i++) {
                manager.isUserActive("U");
                assertFalse(manager.isUserActive("NONE"));
            }

            count.incrementAndGet();
        };

        repeatAll(
            "active",
            connects("U"),
            connects("U"),
            connects("U"),
            checks,
            checks);
        assertFalse(manager.isUserActive("U"));

        Connection c = DriverManager.getConnection(db.url, "U", "");

        assertTrue(manager.isUserActive("U"));
        c.close();
        assertFalse(manager.isUserActive("U"));
        s.execute("SHUTDOWN");
    }

    /**
     * The sessions that use the dropped schema get another one.
     */
    public void testDropSchema() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Statement  sc    = connect().createStatement();
            Connection other = connect();

            s.execute("CREATE SCHEMA n");
            other.createStatement().execute("SET SCHEMA n");
            s.execute("DROP SCHEMA n");
            assertEquals(mode, "PUBLIC",
                         get(other.createStatement(), "CALL CURRENT_SCHEMA"));
            s.execute("CREATE SCHEMA n");

            Action uses = () -> {
                Connection c = connect();

                try {
                    c.createStatement().execute("SET SCHEMA n");
                } catch (SQLException e) {

                    // the schema has been dropped
                    assertEquals("3F000", e.getSQLState());
                }

                c.close();
            };

            repeatAll(mode, uses, uses, uses, () -> {
                executes(sc, "DROP SCHEMA n").run();
                executes(sc, "CREATE SCHEMA n").run();
            });
            s.execute("SHUTDOWN");
        }
    }

    /**
     * A dropped schema is dropped after a crash too, and the statements after
     * it are not lost. Before the fix, DROP SCHEMA dropped the schema and
     * failed, so it was not written to the log.
     */
    public void testDropSchemaAfterCrash() throws Exception {

        dir = Files.createTempDirectory("hsqldb-sessions").toFile();

        for (String mode : MODES) {
            String     url = "jdbc:hsqldb:file:" + dir + "/" + mode;
            Connection a   = DriverManager.getConnection(url, "SA", "");
            Statement  sa  = a.createStatement();

            sa.execute("SET DATABASE TRANSACTION CONTROL " + mode);
            sa.execute("CREATE TABLE done(id INT PRIMARY KEY)");

            Action uses = () -> {
                try (Connection c = DriverManager.getConnection(
                        url,
                        "SA",
                        "")) {
                    c.createStatement().execute("SET SCHEMA n");
                } catch (SQLException e) {

                    // the schema has been dropped
                    assertEquals("3F000", e.getSQLState());
                }
            };
            int[] errors = { 0 };

            repeatAll(mode, uses, uses, uses, () -> {
                int i = count.incrementAndGet();

                sa.execute("CREATE SCHEMA n");
                sa.execute("CREATE TABLE n.t(id INT)");
                sa.execute("INSERT INTO n.t VALUES (" + i + ")");

                try {
                    sa.execute("DROP SCHEMA n CASCADE");
                } catch (SQLException e) {
                    errors[0]++;
                }

                sa.execute("INSERT INTO done VALUES (" + i + ")");
            });
            sa.execute("SHUTDOWN IMMEDIATELY");

            Statement after = DriverManager.getConnection(
                url,
                "SA",
                "").createStatement();

            assertEquals(
                mode,
                count.get() + " 0 0",
                get(after, "SELECT COUNT(*) || ' " + errors[0] + " ' || (SELECT"
                        + " COUNT(*) FROM INFORMATION_SCHEMA.SCHEMATA"
                        + " WHERE schema_name = 'N') FROM done"));
            after.execute("SHUTDOWN");
        }
    }
}
