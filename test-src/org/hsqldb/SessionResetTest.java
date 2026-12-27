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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.hsqldb.jdbc.JDBCPool;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A connection of a pool that has been used, and a connection after ALTER
 * SESSION RESET ALL, cannot be distinguished from a new connection. Whatever
 * the previous user has changed is not seen by the next one.
 */
@ForSubject(Session.class)
public class SessionResetTest extends WaitTestCase {

    private static final String[] PROTOCOLS = { "mem", "hsql", "http" };

    private interface Use {
        void run(Connection c, Statement s) throws SQLException;
    }

    private static final Object[][] USES = {
        { "nothing", (Use) (c, s) -> {} },
        { "transaction", (Use) (c, s) -> {
            c.setAutoCommit(false);
            s.execute("INSERT INTO public.t VALUES (5, 5)");
        } },
        { "autocommit false", (Use) (c, s) -> c.setAutoCommit(false) },
        { "SET AUTOCOMMIT", (Use) (c, s) -> s.execute(
            "SET AUTOCOMMIT FALSE") },
        { "savepoint", (Use) (c, s) -> {
            c.setAutoCommit(false);
            s.execute("INSERT INTO o VALUES (5)");
            s.execute("SAVEPOINT sp");
        } },
        { "serializable", (Use) (c, s) -> c.setTransactionIsolation(
            Connection.TRANSACTION_SERIALIZABLE) },
        { "repeatable read", (Use) (c, s) -> c.setTransactionIsolation(
            Connection.TRANSACTION_REPEATABLE_READ) },
        { "read only", (Use) (c, s) -> c.setReadOnly(true) },
        { "SET TRANSACTION SERIALIZABLE", (Use) (c, s) -> s.execute(
            "SET TRANSACTION ISOLATION LEVEL SERIALIZABLE") },
        { "SET TRANSACTION READ UNCOMMITTED", (Use) (c, s) -> s.execute(
            "SET TRANSACTION ISOLATION LEVEL READ UNCOMMITTED") },
        { "SET TRANSACTION READ ONLY", (Use) (c, s) -> s.execute(
            "SET TRANSACTION READ ONLY") },
        { "SET SESSION CHARACTERISTICS", (Use) (c, s) -> s.execute(
            "SET SESSION CHARACTERISTICS AS TRANSACTION READ ONLY,"
            + " ISOLATION LEVEL SERIALIZABLE") },
        { "variable", (Use) (c, s) -> {
            s.execute("DECLARE x INT DEFAULT 5;");
            s.execute("DECLARE y VARCHAR(10);");
            s.execute("SET y = 'secret'");
        } },
        { "session table", (Use) (c, s) -> {
            s.execute("DECLARE LOCAL TEMPORARY TABLE x(id INT PRIMARY KEY)"
                      + " ON COMMIT PRESERVE ROWS");
            s.execute("INSERT INTO session.x VALUES (1)");
        } },
        { "session table with a name of the schema", (Use) (c, s) -> {
            s.execute("DECLARE LOCAL TEMPORARY TABLE t(id INT PRIMARY KEY)"
                      + " ON COMMIT PRESERVE ROWS");
            s.execute("INSERT INTO t VALUES (100)");
        } },
        { "global temporary table", (Use) (c, s) -> s.execute(
            "INSERT INTO gt VALUES (1)") },
        { "time zone", (Use) (c, s) -> s.execute(
            "SET TIME ZONE INTERVAL '7:00' HOUR TO MINUTE") },
        { "schema", (Use) (c, s) -> s.execute("SET SCHEMA other") },
        { "setSchema", (Use) (c, s) -> c.setSchema("OTHER") },
        { "max rows", (Use) (c, s) -> s.execute("SET MAXROWS 1") },
        { "ignore case", (Use) (c, s) -> s.execute("SET IGNORECASE TRUE") },
        { "authorization", (Use) (c, s) -> s.execute(
            "SET SESSION AUTHORIZATION 'U'") },
        { "role", (Use) (c, s) -> s.execute("SET ROLE 'R'") },
        { "identity", (Use) (c, s) -> s.execute(
            "INSERT INTO i(v) VALUES (1)") },
        { "sequence", (Use) (c, s) -> s.executeQuery(
            "VALUES NEXT VALUE FOR sq") },
        { "sequence in a transaction", (Use) (c, s) -> {
            c.setAutoCommit(false);
            s.executeQuery("VALUES NEXT VALUE FOR sq");
        } },
        { "random numbers", (Use) (c, s) -> s.executeQuery(
            "VALUES (RAND(5), RAND(5), RAND(5))") },
        { "memory rows", (Use) (c, s) -> s.execute(
            "SET SESSION RESULT MEMORY ROWS 7") },
        { "row count", (Use) (c, s) -> s.executeUpdate(
            "UPDATE t SET v = 0") },
        { "error", (Use) (c, s) -> {
            c.setAutoCommit(false);
            s.execute("INSERT INTO o VALUES (7)");

            try {
                s.execute("INSERT INTO t VALUES (8, 8), (1, 1)");
                fail("duplicate");
            } catch (SQLException e) {
                assertEquals("23505", e.getSQLState());
            }
        } },
        { "open result", (Use) (c, s) -> {
            c.setHoldability(ResultSet.HOLD_CURSORS_OVER_COMMIT);
            s.setFetchSize(2);
            assertTrue(s.executeQuery("SELECT id FROM t").next());
        } }
    };

    /** The value, the values of the rows, or the error. */
    private static String getValue(Statement s, String sql) {

        try {
            return get(s, sql);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** All that a user can find out about a connection. */
    private static String describe(Connection c) throws SQLException {

        StringBuilder sb = new StringBuilder();
        Statement     s  = c.createStatement();

        sb.append("autocommit ").append(c.getAutoCommit());
        sb.append(", read only ").append(c.isReadOnly());
        sb.append(", isolation ").append(c.getTransactionIsolation());
        sb.append(", schema ").append(c.getSchema());
        sb.append(", catalog ").append(c.getCatalog());
        sb.append(", holdability ").append(c.getHoldability());
        sb.append(", warnings ").append(c.getWarnings());

        // first the values that a statement can change
        for (String sql : new String[] {
            "VALUES DIAGNOSTICS(ROW_COUNT)",
            "SELECT id FROM t ORDER BY id", "SELECT id FROM t ORDER BY id",
            "VALUES IDENTITY()",
            "VALUES CURRENT VALUE FOR sq", "VALUES x", "VALUES y",
            "SELECT * FROM session.x", "SELECT * FROM session.t",
            "SELECT * FROM gt", "VALUES USER", "VALUES SESSION_USER",
            "VALUES CURRENT_ROLE", "VALUES CURRENT_SCHEMA",
            "VALUES ISOLATION_LEVEL()", "VALUES SESSION_ISOLATION_LEVEL()",
            "VALUES IS_AUTOCOMMIT()", "VALUES IS_READONLY_SESSION()",
            "VALUES SESSION_TIMEZONE()", "VALUES TIMEZONE()",
            "VALUES CAST(TIMESTAMP '2020-01-01 12:00:00+3:00' AS TIMESTAMP)",
            "VALUES (RAND(5), RAND(5))", "SELECT id FROM o",
            "SELECT KEY, VALUE FROM INFORMATION_SCHEMA.SYSTEM_SESSIONINFO"
            + " WHERE KEY NOT IN ('SESSION ID', 'CONNECTED')"
            + " ORDER BY KEY",
            "SELECT USER_NAME, IS_ADMIN, AUTOCOMMIT, READONLY,"
            + " LAST_IDENTITY, TRANSACTION_SIZE, SCHEMA"
            + " FROM INFORMATION_SCHEMA.SYSTEM_SESSIONS"
            + " WHERE SESSION_ID = SESSION_ID()"
        }) {
            sb.append('\n').append(sql).append(": ").append(getValue(s, sql));
        }

        // the settings by their effect
        s.execute("CREATE TABLE created(v VARCHAR(10))");
        s.execute("INSERT INTO created VALUES ('a')");
        c.rollback();
        sb.append("\ncreated in ").append(
            getValue(s, "SELECT TABLE_SCHEM FROM INFORMATION_SCHEMA."
                        + "SYSTEM_TABLES WHERE TABLE_NAME = 'CREATED'"));
        sb.append(", rows ").append(getValue(s, "SELECT * FROM created"));
        sb.append(", ignore case ").append(
            getValue(s, "SELECT COUNT(*) FROM created WHERE v = 'A'"));
        s.execute("DROP TABLE created");

        try {
            s.execute("ROLLBACK TO SAVEPOINT sp");
            sb.append(", savepoint");
        } catch (SQLException e) {
            sb.append(", ").append(e.getSQLState());
        }

        return sb.toString();
    }

    private String getUrl(String protocol, Server server) {
        return server == null
               ? db.url
               : "jdbc:hsqldb:" + protocol + "://localhost:"
                 + server.getPort() + "/wait";
    }

    private JDBCPool getPool(String url) {

        JDBCPool pool = new JDBCPool(1);

        pool.setUrl(url);
        pool.setUser("SA");
        pool.setPassword("");

        return pool;
    }

    private void createObjects() throws SQLException {

        for (String sql : new String[] {
            "CREATE GLOBAL TEMPORARY TABLE gt(i INT) ON COMMIT PRESERVE ROWS",
            "CREATE TABLE i(id INT GENERATED ALWAYS AS IDENTITY, v INT)",
            "CREATE SEQUENCE sq", "CREATE SCHEMA other",
            "CREATE USER u PASSWORD 'u' ADMIN", "CREATE ROLE r",
            "GRANT r TO SA", "CREATE TABLE other.o(id INT, x INT)",
            "SET FILES LOG FALSE"
        }) {
            try {
                s.execute(sql);
            } catch (SQLException e) {

                // the last one is not for a memory database
                assertTrue(sql + e, sql.startsWith("SET FILES"));
            }
        }
    }

    private void checkUses(boolean isPool) throws Exception {

        for (String protocol : PROTOCOLS) {
            open("MVLOCKS");
            createObjects();

            Server     server = protocol.equals("mem")
                                ? null
                                : startServer(db, protocol.equals("http"));
            String     url    = getUrl(protocol, server);
            JDBCPool   pool   = getPool(url);
            Connection other  = java.sql.DriverManager.getConnection(
                url,
                "SA",
                "");

            // one after the other, and at the end all of them
            for (int i = 0; i <= USES.length; i++) {
                String     message = protocol + ", " + (i < USES.length
                                                        ? USES[i][0]
                                                        : "all");

                // each request of HTTP uses a port for two minutes
                if (protocol.equals("http") && i < USES.length
                        && i % 3 != 0) {
                    continue;
                }

                Connection c       = isPool
                                     ? pool.getConnection()
                                     : other;

                for (int j = 0; j < USES.length; j++) {
                    if (i == j) {
                        ((Use) USES[j][1]).run(c, c.createStatement());
                    }
                }

                if (i == USES.length) {
                    for (int j : new int[] {
                        12, 13, 15, 23, 20, 24, 26, 27, 16, 28, 18, 5, 1
                    }) {
                        ((Use) USES[j][1]).run(c, c.createStatement());
                    }
                }

                if (isPool) {
                    c.close();

                    c = pool.getConnection();
                } else {
                    c.createStatement().execute("ALTER SESSION RESET ALL");
                }

                String actual = describe(c);
                String expected;

                try (Connection first =
                        java.sql.DriverManager.getConnection(url, "SA", "")) {
                    expected = describe(first);
                }

                assertEquals(message, expected, actual);

                if (isPool) {
                    c.close();
                }
            }

            other.close();
            pool.close(0);

            if (server != null) {
                check(protocol, "ok", start(() -> server.shutdown()));
            }

            s.execute("SHUTDOWN");
        }
    }

    public void testPool() throws Exception {
        checkUses(true);
    }

    public void testResetAll() throws Exception {
        checkUses(false);
    }

    /**
     * The settings of the database for new sessions are used after a reset.
     */
    public void testChangedDefaults() throws Exception {

        for (String protocol : PROTOCOLS) {
            open("MVLOCKS");
            createObjects();

            Server   server = protocol.equals("mem")
                              ? null
                              : startServer(db, protocol.equals("http"));
            String   url    = getUrl(protocol, server);
            JDBCPool pool   = getPool(url);

            for (String sql : new String[] {
                "SET DATABASE DEFAULT ISOLATION LEVEL SERIALIZABLE",
                "SET DATABASE DEFAULT INITIAL SCHEMA other",
                "ALTER USER SA SET INITIAL SCHEMA other",
                "ALTER USER SA SET INITIAL SCHEMA public",
                "SET DATABASE DEFAULT ISOLATION LEVEL READ COMMITTED",
                "SET DATABASE TRANSACTION ROLLBACK ON CONFLICT FALSE",
                "SET DATABASE DEFAULT RESULT MEMORY ROWS 100"
            }) {
                String message = protocol + ", " + sql;

                pool.getConnection().close();
                s.execute(sql);

                try (Connection c = pool.getConnection()) {

                    // set when the connection was returned
                    describe(c);
                }

                try (Connection c = pool.getConnection();
                        Connection first =
                            java.sql.DriverManager.getConnection(url, "SA",
                                                                 "")) {
                    String actual = describe(c);

                    assertEquals(message, describe(first), actual);
                }
            }

            pool.close(0);

            if (server != null) {
                check(protocol, "ok", start(() -> server.shutdown()));
            }

            s.execute("SHUTDOWN");
        }
    }

    /**
     * A statement prepared before the reset cannot use a removed variable or
     * table. The names can be used again.
     */
    public void testDefinitions() throws Exception {

        for (String protocol : PROTOCOLS) {
            open("MVLOCKS");

            Server     server = protocol.equals("mem")
                                ? null
                                : startServer(db, protocol.equals("http"));
            Connection c      = java.sql.DriverManager.getConnection(
                getUrl(protocol, server),
                "SA",
                "");
            Statement  sc     = c.createStatement();

            for (int i = 0; i < 3; i++) {
                sc.execute("DECLARE a INT DEFAULT 1;");
                sc.execute("DECLARE b INT DEFAULT " + (i + 5) + ";");
                sc.execute("DECLARE LOCAL TEMPORARY TABLE x(i INT)"
                           + " ON COMMIT PRESERVE ROWS");
                sc.execute("INSERT INTO session.x VALUES (" + i + ")");

                List<PreparedStatement> list = new ArrayList<>();

                for (String sql : new String[] {
                    "VALUES b", "VALUES a + b", "VALUES (a, b)",
                    "SELECT * FROM session.x",
                    "INSERT INTO session.x VALUES (1)",
                    "SELECT id FROM t WHERE id NOT IN"
                    + " (SELECT i FROM session.x)"
                }) {
                    PreparedStatement p = c.prepareStatement(sql);

                    p.execute();
                    list.add(p);
                }

                assertEquals(protocol, String.valueOf(i + 5),
                             get(sc, "VALUES b"));
                sc.execute("ALTER SESSION RESET ALL");

                for (PreparedStatement p : list) {
                    try {
                        p.execute();
                        fail(protocol + ": " + p);
                    } catch (SQLException e) {
                        assertEquals(protocol + e, "07502", e.getSQLState());
                    }
                }

                assertEquals(protocol, "42501", getValue(sc, "VALUES b"));
                assertEquals(protocol, "42501",
                             getValue(sc, "SELECT * FROM session.x"));
            }

            c.close();

            if (server != null) {
                check(protocol, "ok", start(() -> server.shutdown()));
            }

            s.execute("SHUTDOWN");
        }
    }

    /** used by a routine */
    public static void reset(Connection c) throws SQLException {

        try (Statement s = c.createStatement()) {
            s.execute("INSERT INTO o VALUES (1)");
            s.execute("ALTER SESSION RESET ALL");
            s.execute("INSERT INTO o VALUES (2)");
        }
    }

    /**
     * A routine is a part of a transaction and cannot reset the session.
     */
    public void testRoutine() throws Exception {

        allowMethods(getClass(), true);

        try {
            for (String mode : MODES) {
                open(mode);
                s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA"
                          + " LANGUAGE JAVA EXTERNAL NAME 'CLASSPATH:"
                          + getClass().getName() + ".reset'");

                for (boolean isAutoCommit : new boolean[]{ true, false }) {
                    admin.setAutoCommit(isAutoCommit);

                    try {
                        s.execute("CALL p()");
                        fail(mode);
                    } catch (SQLException e) {
                        assertEquals(mode, "46000", e.getSQLState());
                    }

                    // the changes of the routine are undone, the session is
                    // the same
                    assertEquals(mode, "", get(s, "SELECT id FROM o"));
                    assertEquals(mode, isAutoCommit, admin.getAutoCommit());
                    admin.rollback();
                }

                s.execute("SHUTDOWN");
            }
        } finally {
            allowMethods(getClass(), false);
        }
    }
}
