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
import java.net.ServerSocket;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.jdbc.JDBCPool;
import org.hsqldb.lib.FileUtil;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * Connection.setAutoCommit() and setReadOnly() have an effect whatever has
 * changed the mode before: another method, an SQL statement, a reset of the
 * session, or the previous user of a pooled connection.
 */
@ForSubject(ClientConnection.class)
public class NetworkSettingsTest extends WaitTestCase {

    private static final String[] PROTOCOLS = { "mem", "hsql", "http" };

    private interface Check {
        void run(String message, Connection c) throws Exception;
    }

    private interface Change {
        void run(Connection c, boolean mode) throws SQLException;
    }

    private static String getAutoCommitSQL(boolean mode) {
        return "SET AUTOCOMMIT " + (mode
                                    ? "TRUE"
                                    : "FALSE");
    }

    private static final Object[][] AUTOCOMMIT = {
        { "method", (Change) (c, mode) -> c.setAutoCommit(mode) },
        { "method twice", (Change) (c, mode) -> {
            c.setAutoCommit(!mode);
            c.setAutoCommit(mode);
        } },
        { "statement", (Change) (c, mode) -> c.createStatement().execute(
            getAutoCommitSQL(mode)) },
        { "first of two", (Change) (c, mode) -> c.createStatement().execute(
            getAutoCommitSQL(mode) + "; SELECT 1 FROM t") },
        { "second of two", (Change) (c, mode) -> c.createStatement().execute(
            "SELECT 1 FROM t; " + getAutoCommitSQL(mode)) },
        { "batch", (Change) (c, mode) -> {
            Statement sc = c.createStatement();

            sc.addBatch(getAutoCommitSQL(mode));
            sc.addBatch("DELETE FROM o WHERE id < 0");
            sc.executeBatch();
        } },
        { "prepared", (Change) (c, mode) -> c.prepareStatement(
            getAutoCommitSQL(mode)).execute() },
        { "reset", (Change) (c, mode) -> {
            c.createStatement().execute(getAutoCommitSQL(false));
            c.createStatement().execute("ALTER SESSION RESET ALL");

            if (!mode) {
                c.setAutoCommit(false);
            }
        } }
    };

    private void checkAll(Check check) throws Exception {

        for (String protocol : PROTOCOLS) {
            open("MVLOCKS");

            Server     server = protocol.equals("mem")
                                ? null
                                : startServer(db, protocol.equals("http"));
            Connection c      = server == null
                                ? connect()
                                : connect(server);

            check.run(protocol, c);
            c.close();

            if (server != null) {
                check(protocol, "ok", start(() -> server.shutdown()));
            }

            s.execute("SHUTDOWN");
        }
    }

    /** Checks the mode by its effect. */
    private void checkAutoCommit(
            String message,
            boolean mode,
            Connection c)
            throws SQLException {

        assertEquals(message, mode, c.getAutoCommit());

        // the change of the mode may have left a transaction with locks
        c.rollback();
        s.execute("DELETE FROM o");
        c.createStatement().execute("INSERT INTO o VALUES (1)");
        c.rollback();
        assertEquals(message, mode
                              ? "1"
                              : "", get(s, "SELECT id FROM o"));
    }

    public void testAutoCommit() throws Exception {

        checkAll((protocol, c) -> {
            for (Object[] change : AUTOCOMMIT) {
                for (int i = 0; i < 8; i++) {
                    boolean first   = (i & 1) != 0;
                    boolean second  = (i & 2) != 0;
                    boolean third   = (i & 4) != 0;
                    String  message = protocol + ", " + change[0] + ", "
                                      + first + ", " + second + ", " + third;

                    c.setAutoCommit(first);

                    // without a call of getAutoCommit() in between
                    ((Change) change[1]).run(c, second);
                    c.setAutoCommit(third);
                    checkAutoCommit(message, third, c);
                    ((Change) change[1]).run(c, second);
                    checkAutoCommit(message, second, c);
                    c.setAutoCommit(third);
                    checkAutoCommit(message, third, c);
                }
            }
        });
    }

    /**
     * A call that does not change the mode does not commit.
     */
    public void testSameMode() throws Exception {

        checkAll((message, c) -> {
            c.setAutoCommit(false);
            c.createStatement().execute("INSERT INTO o VALUES (1)");
            c.setAutoCommit(false);
            c.rollback();
            assertEquals(message, "", get(s, "SELECT id FROM o"));
            c.createStatement().execute("INSERT INTO o VALUES (2)");
            c.setAutoCommit(true);
            c.rollback();
            assertEquals(message, "2", get(s, "SELECT id FROM o"));

            // the mode was changed by a statement, the call commits
            c.createStatement().execute("SET AUTOCOMMIT FALSE; "
                                        + "INSERT INTO o VALUES (3)");
            c.setAutoCommit(true);
            c.rollback();
            assertEquals(message, "2 3",
                         get(s, "SELECT id FROM o ORDER BY id"));
        });
    }

    private static void checkReadOnly(
            String message,
            boolean mode,
            Connection c)
            throws SQLException {

        assertEquals(message, mode, c.isReadOnly());

        try {
            c.createStatement().execute("INSERT INTO o VALUES (1)");
            assertFalse(message, mode);
        } catch (SQLException e) {
            assertEquals(message, "25006", e.getSQLState());
            assertTrue(message, mode);
        }
    }

    public void testReadOnly() throws Exception {

        checkAll((protocol, c) -> {
            Statement sc = c.createStatement();

            for (int i = 0; i < 8; i++) {
                boolean first   = (i & 1) != 0;
                boolean second  = (i & 2) != 0;
                boolean third   = (i & 4) != 0;
                String  message = protocol + ", " + first + ", " + second
                                  + ", " + third;

                c.setReadOnly(first);
                sc.execute("SET SESSION CHARACTERISTICS AS TRANSACTION "
                           + (second
                              ? "READ ONLY"
                              : "READ WRITE"));
                c.setReadOnly(third);
                checkReadOnly(message, third, c);
                sc.execute("SET SESSION CHARACTERISTICS AS TRANSACTION "
                           + (second
                              ? "READ ONLY"
                              : "READ WRITE"));
                checkReadOnly(message, second, c);
                c.setReadOnly(third);
                checkReadOnly(message, third, c);
                c.setReadOnly(third);
                checkReadOnly(message, third, c);
            }
        });
    }

    /**
     * The mode of one transaction is not the mode of the connection.
     */
    public void testReadOnlyTransaction() throws Exception {

        checkAll((message, c) -> {
            Statement sc = c.createStatement();

            c.setAutoCommit(false);

            for (boolean mode : new boolean[]{ true, false }) {
                c.rollback();
                c.setReadOnly(!mode);
                sc.execute("SET TRANSACTION " + (mode
                                                 ? "READ ONLY"
                                                 : "READ WRITE"));
                assertEquals(message, !mode, c.isReadOnly());

                try {
                    sc.execute("INSERT INTO o VALUES (1)");
                    assertFalse(message, mode);
                } catch (SQLException e) {
                    assertEquals(message, "25006", e.getSQLState());
                    assertTrue(message, mode);
                }

                c.rollback();
                checkReadOnly(message, !mode, c);
                c.rollback();

                // the mode of the present transaction is not taken for the
                // mode of the connection
                sc.execute("SET TRANSACTION " + (mode
                                                 ? "READ ONLY"
                                                 : "READ WRITE"));
                c.isReadOnly();
                c.rollback();
                c.setReadOnly(mode);
                checkReadOnly(message, mode, c);
                c.rollback();
            }
        });
    }

    /**
     * A database opened with readonly=true cannot be changed.
     */
    public void testReadOnlyDatabase() throws Exception {

        File   dir  = Files.createTempDirectory("settings").toFile();
        String path = "file:" + dir.getPath().replace('\\', '/') + "/db";

        try (Connection c = DriverManager.getConnection("jdbc:hsqldb:" + path,
                "SA", "")) {
            c.createStatement().execute("CREATE TABLE o(id INT)");
            c.createStatement().execute("SHUTDOWN");
        }

        path += ";readonly=true";

        Connection first  = DriverManager.getConnection("jdbc:hsqldb:" + path,
            "SA", "");
        Server     server = new Server();

        try (ServerSocket socket = new ServerSocket(0)) {
            server.setPort(socket.getLocalPort());
        }

        server.setLogWriter(null);
        server.setErrWriter(null);
        server.setDatabaseName(0, "ro");
        server.setDatabasePath(0, path);
        server.start();

        for (String url : new String[] {
            "jdbc:hsqldb:" + path,
            "jdbc:hsqldb:hsql://localhost:" + server.getPort() + "/ro"
        }) {
            Connection c = DriverManager.getConnection(url, "SA", "");

            c.setAutoCommit(false);
            assertFalse(url, c.getAutoCommit());

            for (int i = 0; i < 2; i++) {
                try {
                    c.setReadOnly(false);
                    fail(url);
                } catch (SQLException e) {
                    assertTrue(e.toString(),
                               e.getMessage().contains("read only")
                               || e.getMessage().contains("read-only")
                               || e.getMessage().contains("readonly"));
                }

                checkReadOnly(url, true, c);
                c.rollback();
                c.setReadOnly(true);
                checkReadOnly(url, true, c);
                c.rollback();
            }

            c.close();
        }

        server.shutdown();
        first.createStatement().execute("SHUTDOWN");
        FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "/db");
        dir.delete();
    }

    /**
     * The next user of a connection of a pool.
     */
    public void testPool() throws Exception {

        for (String protocol : new String[]{ "mem", "hsql" }) {
            open("MVLOCKS");

            Server   server = protocol.equals("mem")
                              ? null
                              : startServer(db, false);
            JDBCPool pool   = new JDBCPool(1);

            pool.setUrl(server == null
                        ? db.url
                        : "jdbc:hsqldb:hsql://localhost:" + server.getPort()
                          + "/wait");
            pool.setUser("SA");
            pool.setPassword("");

            for (int i = 0; i < 8; i++) {
                boolean first   = (i & 1) != 0;
                boolean second  = (i & 2) != 0;
                boolean isSQL   = (i & 4) != 0;
                String  message = protocol + ", " + first + ", " + second
                                  + ", " + isSQL;

                try (Connection c = pool.getConnection()) {
                    if (isSQL) {
                        c.createStatement().execute(getAutoCommitSQL(first));
                    } else {
                        c.setAutoCommit(first);
                    }
                }

                try (Connection c = pool.getConnection()) {
                    c.setAutoCommit(second);
                    checkAutoCommit(message, second, c);
                }

                try (Connection c = pool.getConnection()) {
                    checkAutoCommit(message, true, c);
                }
            }

            pool.close(0);

            if (server != null) {
                check(protocol, "ok", start(() -> server.shutdown()));
            }

            s.execute("SHUTDOWN");
        }
    }
}
