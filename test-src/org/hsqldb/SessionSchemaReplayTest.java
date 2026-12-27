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
import java.util.Random;
import java.util.TreeSet;
import java.util.concurrent.CyclicBarrier;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.scriptio.ScriptReaderWal;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The schema of the sessions in the replay of the log, when the schema is
 * dropped, renamed or created again by the same or another session.
 */
@ForSubject(ScriptReaderWal.class)
public class SessionSchemaReplayTest extends TestCase {

    private static final String key =
        ";crypt_key=604a6105889da65326bf35790a923932;crypt_type=AES";
    private static final String[] sets = {
        "SET SCHEMA @", "SET SCHEMA '@'", "SET SCHEMA \"@\"", null
    };

    private File       dir;
    private String     properties = "";
    private int        count;
    private Connection a;
    private Connection b;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-schemas").toFile();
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

    private Connection connect() throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:file:" + dir + "/db"
                                           + count + properties, "SA", "");
    }

    private void open() throws SQLException {
        a = connect();
        b = connect();
    }

    private void create() throws SQLException {
        count++;

        open();
        execute(a, "SET FILES WRITE DELAY 10000 MILLIS");
        execute(a, "CREATE SCHEMA n");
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

    /** Null is Connection.setSchema(). */
    private static void setSchema(Connection c, String sql, String name)
            throws SQLException {

        if (sql == null) {
            c.setSchema(name);
        } else {
            execute(c, sql.replace("@", name));
        }
    }

    private static String get(Connection c, String sql) throws SQLException {

        TreeSet<String> set = new TreeSet<>();

        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                set.add(rs.getString(1));
            }
        }

        return set.toString();
    }

    private static String getTables(Connection c) throws SQLException {
        return get(c, "SELECT table_schem || '.' || table_name FROM"
                      + " INFORMATION_SCHEMA.SYSTEM_TABLES"
                      + " WHERE table_schem NOT IN ('INFORMATION_SCHEMA',"
                      + " 'SYSTEM_LOBS')");
    }

    /**
     * Another session sets the schema at the same time, so its statement is
     * written after the one that drops the schema.
     */
    public void testSetSchemaAfterDrop() throws Exception {

        String[] changes = {
            "DROP SCHEMA @", "ALTER SCHEMA @ RENAME TO M@",
            "DROP SCHEMA @ CASCADE"
        };
        String[] logged = {
            "SET SCHEMA @", "set schema \"@\"", " /* a */ SET  SCHEMA @",
            "SET -- b\n SCHEMA @"
        };
        int no = 0;

        create();

        Session session =
            (Session) b.unwrap(JDBCConnection.class).getSession();

        for (String change : changes) {
            for (String sql : logged) {
                String name = "N" + (++no);

                execute(a, "CREATE SCHEMA " + name);
                execute(a, change.replace("@", name));
                session.getDatabase().logger.writeOtherStatement(
                    session,
                    sql.replace("@", name));

                // the same session and another one
                execute(b, "CREATE TABLE b" + no + "(id INT)");
                execute(b, "INSERT INTO b" + no + " VALUES (1)");
                execute(a, "CREATE TABLE a" + no + "(id INT)");
                execute(a, "INSERT INTO a" + no + " VALUES (2)");
            }
        }

        String tables = getTables(a);

        crash();
        assertEquals(tables, getTables(a));

        for (int i = 1; i <= no; i++) {
            assertEquals("[1]", get(a, "SELECT id FROM PUBLIC.b" + i));
            assertEquals("[2]", get(a, "SELECT id FROM PUBLIC.a" + i));
        }
    }

    /**
     * The schema of the session is dropped and created again. Before the fix,
     * the next tables were created in PUBLIC after a crash, and the rest of
     * the log was lost.
     */
    public void testSchemaCreatedAgain() throws Exception {

        int no = 0;

        create();

        for (String set : sets) {
            for (String next : sets) {

                // by another session or the same one, with or without
                // another statement before the schema is set again
                for (int i = 0; i < 4; i++) {
                    String     name = "N" + (++no);
                    Connection c    = i % 2 == 0
                                      ? a
                                      : b;

                    execute(a, "CREATE SCHEMA " + name);
                    setSchema(b, set, name);
                    execute(b, "CREATE TABLE q(id INT)");
                    execute(c, "DROP SCHEMA " + name + " CASCADE");
                    execute(c, "CREATE SCHEMA " + name);
                    execute(i < 2
                            ? a
                            : b, "CREATE TABLE PUBLIC.p" + no + "(id INT)");
                    execute(a, "INSERT INTO PUBLIC.p" + no + " VALUES (3)");
                    setSchema(b, next, name);
                    execute(b, "CREATE TABLE x(id INT)");
                    execute(b, "CREATE VIEW v AS SELECT id + 1 AS w FROM x");
                    execute(b, "INSERT INTO x VALUES (" + no + ")");
                    execute(b, "ALTER TABLE x ADD COLUMN y INT DEFAULT 5");
                    execute(b, "SET SCHEMA PUBLIC");
                }
            }
        }

        String tables = getTables(a);

        crash();
        assertEquals(tables, getTables(a));

        for (int i = 1; i <= no; i++) {
            assertEquals("[3]", get(a, "SELECT id FROM p" + i));
            assertEquals("[" + (i + 6) + "]",
                         get(a, "SELECT w + y FROM N" + i + ".v, N" + i
                                + ".x"));
        }
    }

    /**
     * The session stays in a renamed schema.
     */
    public void testRenamedSchema() throws Exception {

        int no = 0;

        create();

        for (String set : sets) {
            String name = "N" + (++no);

            execute(a, "CREATE SCHEMA " + name);
            setSchema(b, set, name);
            execute(b, "CREATE TABLE q(id INT)");
            execute(a, "ALTER SCHEMA " + name + " RENAME TO M" + no);
            execute(b, "CREATE TABLE r(id INT)");
            execute(a, "CREATE SCHEMA " + name);
            execute(b, "CREATE TABLE s(id INT)");
            setSchema(b, set, name);
            execute(b, "CREATE TABLE x(id INT)");
            execute(b, "INSERT INTO x VALUES (4)");
        }

        String tables = getTables(a);

        crash();
        assertEquals(tables, getTables(a));

        for (int i = 1; i <= no; i++) {
            assertEquals("[4]", get(a, "SELECT id FROM N" + i + ".x"));
            assertEquals("[]", get(a, "SELECT id FROM M" + i + ".s"));
        }
    }

    public void testRandomStatements() throws Exception {
        for (int seed = 0; seed < 5; seed++) {
            checkRandomStatements(seed);
        }
    }

    public void testRandomStatementsEncrypted() throws Exception {

        properties = key;

        for (int seed = 5; seed < 7; seed++) {
            checkRandomStatements(seed);
        }
    }

    private void checkRandomStatements(int seed) throws Exception {

        Random random = new Random(seed);

        create();

        for (int crashes = 0; crashes < 3; crashes++) {
            Connection[] list = { a, b, connect(), connect() };

            for (int i = 0; i < 150; i++) {
                Connection c      = list[random.nextInt(list.length)];
                String     schema = random.nextInt(6) == 0
                                    ? "PUBLIC"
                                    : random.nextBoolean()
                                      ? "N"
                                      : "M";

                try {
                    switch (random.nextInt(10)) {

                        case 0 :
                        case 1 :
                            execute(c, "CREATE SCHEMA " + schema);
                            break;

                        case 2 :
                            execute(c, "DROP SCHEMA " + schema + " CASCADE");
                            break;

                        case 3 :
                            execute(c, "ALTER SCHEMA " + schema
                                       + " RENAME TO "
                                       + (random.nextBoolean()
                                          ? "N"
                                          : "M"));
                            break;

                        case 4 :
                            c.setSchema(schema);
                            break;

                        case 5 :
                            execute(c, "SET SCHEMA " + schema);
                            break;

                        case 6 :
                        case 7 :
                            execute(c, "SET SCHEMA '" + schema + "'");
                            break;

                        default :
                            execute(c, "CREATE TABLE t" + i + "(id INT)");
                            execute(c, "INSERT INTO t" + i + " VALUES (" + i
                                       + ")");
                            execute(c, "CREATE VIEW v" + i
                                       + " AS SELECT * FROM t" + i);
                            break;
                    }
                } catch (SQLException e) {

                    // the schema exists or does not exist
                }
            }

            String tables = getTables(a);

            crash();
            assertEquals("seed " + seed, tables, getTables(a));

            for (String table : tables.replaceAll("[\\[\\] ]", "").split(",")) {
                if (!table.isEmpty()) {
                    assertEquals(
                        "seed " + seed + " " + table,
                        "[" + table.replaceAll(".*[TV]", "") + "]",
                        get(a, "SELECT id FROM " + table));
                }
            }
        }

        execute(a, "SHUTDOWN");
    }

    /**
     * A session that sets the schema while another one drops it must not
     * stay in the dropped schema.
     */
    public void testSetSchemaDuringDrop() throws Exception {

        create();

        Connection[]  list    = { b, connect(), connect() };
        CyclicBarrier barrier = new CyclicBarrier(list.length + 1);
        Throwable[]   failure = new Throwable[1];
        int           rounds  = 400;
        Thread[]      threads = new Thread[list.length];

        for (int i = 0; i < list.length; i++) {
            Connection c = list[i];

            threads[i] = new Thread(() -> {
                try {
                    for (int j = 0; j < rounds; j++) {
                        barrier.await();

                        try {
                            setSchema(c, sets[j % sets.length], "N");
                        } catch (SQLException e) {

                            // it has been dropped
                            assertTrue(e.toString(),
                                       "3F000".equals(e.getSQLState())
                                       || sets[j % sets.length] == null);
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
                barrier.await();

                for (int i = 0; i < j % 50; i++) {
                    Thread.yield();
                }

                execute(a, "DROP SCHEMA n");
                barrier.await();

                for (Connection c : list) {
                    assertEquals("round " + j, "[PUBLIC]",
                                 get(c, "CALL CURRENT_SCHEMA"));
                }

                execute(a, "CREATE SCHEMA n");
            }
        } finally {
            barrier.reset();

            for (Thread thread : threads) {
                thread.join();
            }
        }

        assertNull(String.valueOf(failure[0]), failure[0]);
        execute(b, "CREATE TABLE t1(id INT)");
        crash();
        assertEquals("[PUBLIC.T1]", getTables(a));
    }
}
