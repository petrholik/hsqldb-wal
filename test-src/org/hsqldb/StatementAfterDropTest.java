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
import java.util.concurrent.CyclicBarrier;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.persist.ScriptRunner;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * ALTER USER ... SET and DECLARE do not wait for other sessions. When another
 * one drops the user, the schema or the type at the same time, they are
 * written to the log after the DROP. The replay must go on.
 */
@ForSubject(ScriptRunner.class)
public class StatementAfterDropTest extends TestCase {

    /** The object, the statement that drops it, and the late statement. */
    private static final String[][] statements = {
        {
            "CREATE USER @ PASSWORD 'x'", "DROP USER @",
            "ALTER USER @ SET PASSWORD 'y'"
        }, {
            "CREATE USER \"a @\" PASSWORD 'x'", "DROP USER \"a @\"",
            "alter user \"a @\" set password 'y'"
        }, {
            "CREATE USER @ PASSWORD 'x'", "DROP USER @ CASCADE",
            "ALTER USER @ SET LOCAL TRUE"
        }, {
            "CREATE USER @ PASSWORD 'x'", "DROP USER @",
            "ALTER USER @ SET PASSWORD DIGEST"
            + " '9dd4e461268c8034f5c8564e155c67a6'"
        }, {
            "CREATE USER @ PASSWORD 'x'", "DROP USER @",
            "ALTER USER @ SET INITIAL SCHEMA PUBLIC"
        }, {
            "CREATE USER @ PASSWORD 'x'", "DROP USER @",
            "ALTER USER @ SET INITIAL SCHEMA DEFAULT"
        }, {
            "CREATE USER @ PASSWORD 'x'", "DROP USER @",
            "ALTER USER @ SET LOCAL FALSE"
        }, {
            "CREATE SCHEMA @", "DROP SCHEMA @",
            "ALTER USER OTHER SET INITIAL SCHEMA @"
        }, {
            "CREATE SCHEMA @", "ALTER SCHEMA @ RENAME TO R@",
            "ALTER USER OTHER SET INITIAL SCHEMA @"
        }, {
            "CREATE TYPE @ AS INT", "DROP TYPE @", "DECLARE V@ PUBLIC.@;"
        }, {
            "CREATE DOMAIN @ AS INT", "DROP DOMAIN @",
            "DECLARE V@ PUBLIC.@ DEFAULT 5;"
        }, {
            "CREATE SCHEMA @ CREATE TYPE T AS INT", "DROP SCHEMA @ CASCADE",
            "DECLARE V@ @.T;"
        }, {
            "CREATE DOMAIN @ AS INT", "ALTER DOMAIN @ RENAME TO R@",
            "DECLARE V@ PUBLIC.@;"
        }, {
            "CREATE COLLATION @ FOR INFORMATION_SCHEMA.SQL_TEXT FROM"
            + " \"English\"", "DROP COLLATION @",
            "DECLARE V@ VARCHAR(5) COLLATE PUBLIC.@;"
        }
    };

    private File       dir;
    private String     properties = "";
    private Connection a;
    private Connection b;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-drop").toFile();
    }

    protected void tearDown() throws Exception {

        try {
            execute(a, "SHUTDOWN IMMEDIATELY");
        } catch (SQLException e) {}

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
        super.tearDown();
    }

    private Connection connect(String user, String password)
            throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:file:" + dir + "/db"
                                           + properties, user, password);
    }

    private void open() throws SQLException {
        a = connect("SA", "");
        b = connect("SA", "");
    }

    private void crash() throws SQLException {
        execute(a, "SHUTDOWN IMMEDIATELY");
        open();
    }

    private static void execute(Connection c, String sql) throws SQLException {

        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static String get(Connection c, String sql) throws SQLException {

        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            return rs.next()
                   ? rs.getString(1)
                   : null;
        }
    }

    /** Only writes the statement to the log. */
    private static void log(Connection c, String sql) throws SQLException {

        Session session =
            (Session) c.unwrap(JDBCConnection.class).getSession();

        session.getDatabase().logger.writeOtherStatement(session, sql);
    }

    public void testStatementAfterDrop() throws Exception {
        checkStatements();
    }

    public void testStatementAfterDropFullReplay() throws Exception {

        properties = ";hsqldb.full_log_replay=true";

        checkStatements();
    }

    private void checkStatements() throws Exception {

        open();
        execute(a, "CREATE USER other PASSWORD 'o'");
        execute(a, "CREATE TABLE done(id INT)");

        for (int i = 0; i < statements.length; i++) {
            String[] list = statements[i].clone();

            for (int j = 0; j < list.length; j++) {
                list[j] = list[j].replace("@", "N" + i);
            }

            execute(a, list[0]);

            // it can be executed when the object exists
            execute(b, list[2]);
            execute(b, "ALTER USER other SET INITIAL SCHEMA DEFAULT");
            execute(a, list[1]);
            log(b, list[2]);

            // the same session and another one go on
            execute(b, "INSERT INTO done VALUES (" + i + ")");
            execute(a, "INSERT INTO done VALUES (" + i + ")");
            execute(a, "CREATE TABLE t" + i + "(id INT)");
        }

        crash();
        assertEquals(String.valueOf(2 * statements.length),
                     get(a, "SELECT COUNT(*) FROM done"));

        for (int i = 0; i < statements.length; i++) {
            execute(a, "DROP TABLE t" + i);
        }

        connect("OTHER", "o").close();

        // the script has no reference to the dropped objects
        execute(a, "SHUTDOWN");
        open();
        assertEquals("PUBLIC",
                     get(connect("OTHER", "o"), "CALL CURRENT_SCHEMA"));
    }

    /**
     * Other statements that fail still end the replay.
     */
    public void testOtherStatements() throws Exception {

        String[] list = {
            "DROP USER nobody", "DROP TYPE nothing", "ALTER USER SA SET LOCAL",
            "ALTER TABLE nothing ADD COLUMN c INT",
            "GRANT DBA TO nobody"
        };

        for (int i = 0; i < list.length; i++) {
            open();
            execute(a, "DROP SCHEMA PUBLIC CASCADE");
            execute(a, "CREATE TABLE done(id INT)");
            execute(a, "INSERT INTO done VALUES (1)");
            execute(a, "CHECKPOINT");
            execute(a, "INSERT INTO done VALUES (2)");
            log(b, list[i]);
            execute(a, "INSERT INTO done VALUES (3)");
            crash();
            assertEquals(list[i], "2", get(a, "SELECT MAX(id) FROM done"));
            execute(a, "SHUTDOWN");
        }

        open();
    }

    /**
     * The statements for objects that exist are not ignored.
     */
    public void testStatementsAreReplayed() throws Exception {

        open();
        execute(a, "CREATE USER u PASSWORD 'x'");
        execute(a, "CREATE SCHEMA n");
        execute(a, "CREATE TYPE ty AS INT");
        execute(b, "ALTER USER u SET PASSWORD 'y'");
        execute(b, "ALTER USER u SET INITIAL SCHEMA n");
        execute(b, "DECLARE v PUBLIC.ty DEFAULT 7;");
        execute(b, "SET v = 8");
        execute(b, "CREATE TABLE t(id INT)");
        execute(b, "INSERT INTO t VALUES (" + get(b, "CALL v") + ")");
        crash();
        assertEquals("8", get(a, "SELECT id FROM t"));

        Connection u = connect("U", "y");

        assertEquals("N", get(u, "CALL CURRENT_SCHEMA"));

        try {
            connect("U", "x");
            fail("old password");
        } catch (SQLException e) {
            assertEquals("28000", e.getSQLState());
        }
    }

    /**
     * Both statements at the same time: a user must not keep a schema that
     * has been dropped, as the database could not be opened again.
     */
    public void testAtTheSameTime() throws Exception {

        open();
        execute(a, "SET FILES WRITE DELAY 10000 MILLIS");
        execute(a, "CREATE USER other PASSWORD 'o'");
        execute(a, "CREATE TABLE done(id INT)");

        Connection[] list = { b, connect("SA", ""), connect("SA", "") };
        String[]     sql  = {
            "ALTER USER other SET INITIAL SCHEMA n",
            "ALTER USER u SET PASSWORD 'y'", "DECLARE v PUBLIC.ty;"
        };
        CyclicBarrier barrier = new CyclicBarrier(list.length + 1);
        int           rounds  = 300;
        Thread[]      threads = new Thread[list.length];
        Throwable[]   failure = new Throwable[1];

        for (int i = 0; i < list.length; i++) {
            Connection c         = list[i];
            String     statement = sql[i];

            threads[i] = new Thread(() -> {
                try {
                    for (int j = 0; j < rounds; j++) {
                        barrier.await();

                        try {
                            execute(c, statement);
                        } catch (SQLException e) {

                            // dropped, or the variable exists already
                        }

                        barrier.await();
                    }
                } catch (Throwable e) {
                    failure[0] = e;

                    barrier.reset();
                }
            });

            threads[i].start();
        }

        try {
            for (int j = 0; j < rounds; j++) {
                execute(a, "CREATE SCHEMA n");
                execute(a, "CREATE USER u PASSWORD 'x'");
                execute(a, "CREATE TYPE ty AS INT");
                barrier.await();

                for (int i = 0; i < j % 50; i++) {
                    Thread.yield();
                }

                execute(a, "DROP SCHEMA n");
                execute(a, "DROP USER u");
                execute(a, "DROP TYPE ty");
                barrier.await();
                execute(a, "INSERT INTO done VALUES (" + j + ")");
                assertNull("round " + j,
                           get(a, "SELECT initial_schema FROM"
                                  + " INFORMATION_SCHEMA.SYSTEM_USERS"
                                  + " WHERE user_name = 'OTHER'"));
            }
        } finally {
            barrier.reset();

            for (Thread thread : threads) {
                thread.join();
            }
        }

        assertNull(String.valueOf(failure[0]), failure[0]);
        crash();
        assertEquals(String.valueOf(rounds),
                     get(a, "SELECT COUNT(*) FROM done"));
        execute(a, "SHUTDOWN");
        open();
        assertEquals(String.valueOf(rounds),
                     get(a, "SELECT COUNT(*) FROM done"));
    }
}
