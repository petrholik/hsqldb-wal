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
import java.net.BindException;
import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.lib.HashSet;
import org.hsqldb.persist.HsqlDatabaseProperties;
import org.hsqldb.server.Server;
import org.hsqldb.server.ServerConstants;
import org.hsqldb.server.WebServer;

import junit.framework.TestCase;

/**
 * Base of the tests with several sessions that wait for each other. A test
 * fails when a statement does not end in time, instead of waiting for it.
 */
public abstract class WaitTestCase extends TestCase {

    protected static final String[] MODES = { "LOCKS", "MVLOCKS", "MVCC" };

    /** a statement that does not end in this time waits or runs for ever */
    protected static final int LIMIT = 10000;

    /** after this time a started statement is expected to run or wait */
    protected static final int STARTED = 150;

    private static int count;

    protected Db         db;
    protected Connection admin;
    protected Statement  s;

    /**
     * Something done by another thread.
     */
    protected interface Action {
        void run() throws Exception;
    }

    protected static class Running {

        final Thread            thread;
        private final Session   session;
        private final long      start = System.currentTimeMillis();
        private volatile String state;
        private volatile long   time;

        Running(final Action action) {
            this(null, action);
        }

        /** The action executes a statement of the connection. */
        Running(Connection connection, final Action action) {

            session = findSession(connection);
            thread  = new Thread(() -> {
                String result = "ok";

                try {
                    action.run();
                } catch (SQLException e) {
                    result = e.getSQLState();
                } catch (Throwable e) {
                    result = e.toString();
                }

                time  = System.currentTimeMillis() - start;
                state = result;
            });

            thread.setDaemon(true);
            thread.start();
        }

        /** Returns ok, the SQLSTATE of the error, or null if it runs. */
        String getState(int millis) throws InterruptedException {

            thread.join(millis);

            return state;
        }

        /**
         * Waits until the session executes the statement. On a slow computer,
         * the thread may start much later than this method.
         */
        void awaitStart() throws InterruptedException {

            long limit = System.currentTimeMillis() + LIMIT;

            while (session != null && state == null && !isExecuting(session)
                    && System.currentTimeMillis() < limit) {
                Thread.sleep(1);
            }
        }

        /** Returns true if the action has not ended soon after its start. */
        boolean runs() throws InterruptedException {

            awaitStart();

            return getState(STARTED) == null;
        }

        long getTime() {
            return time;
        }
    }

    protected Running start(Action action) {
        return new Running(action);
    }

    protected Running start(final Statement statement, final String sql) {
        return new Running(getConnection(statement),
                           () -> statement.execute(sql));
    }

    protected Running start(final PreparedStatement statement) {
        return new Running(getConnection(statement),
                           () -> statement.execute());
    }

    /** Returns null if the statement is closed. */
    private static Connection getConnection(Statement statement) {

        try {
            return statement.getConnection();
        } catch (SQLException e) {
            return null;
        }
    }

    /** Returns the session of a connection, also of one to a server. */
    static Session findSession(Connection c) {

        try {
            SessionInterface proxy = c == null
                                     ? null
                                     : c.unwrap(JDBCConnection.class)
                                        .getSession();

            return proxy instanceof ClientConnection
                   ? DatabaseManager.getSession(
                       ((ClientConnection) proxy).databaseID,
                       proxy.getId())
                   : (Session) proxy;
        } catch (SQLException e) {
            return null;
        }
    }

    private static boolean isExecuting(Session session) {

        try {
            Field field = Session.class.getDeclaredField("isExecuting");

            field.setAccessible(true);

            return field.getBoolean(session);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    protected static void check(
            String message,
            String expected,
            Running running)
            throws Exception {

        String state = running.getState(LIMIT);

        if (state == null) {
            for (StackTraceElement line : running.thread.getStackTrace()) {
                message += "\n    " + line;
            }

            fail("runs or waits for ever: " + message);
        }

        assertEquals(message, expected, state);
    }

    /**
     * A new database with two tables.
     */
    protected static class Db {

        final String     name;
        final String     url;
        final Connection admin;
        final Statement  s;

        Db(String mode) throws SQLException {

            synchronized (WaitTestCase.class) {
                name = "wait" + (++count);
            }

            url   = "jdbc:hsqldb:mem:" + name;
            admin = connect();
            s     = admin.createStatement();

            s.execute("SET DATABASE TRANSACTION CONTROL " + mode);
            s.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT)");
            s.execute("CREATE TABLE o(id INT)");
            s.execute("INSERT INTO t VALUES (1, 0), (2, 0)");
        }

        Connection connect() throws SQLException {
            return DriverManager.getConnection(url, "SA", "");
        }
    }

    /** Opens another empty database in the transaction mode. */
    protected void open(String mode) throws Exception {

        db    = new Db(mode);
        admin = db.admin;
        s     = db.s;
    }

    protected Connection connect() throws SQLException {
        return db.connect();
    }

    /** Lets the routines of the databases use the methods of the class. */
    protected static void allowMethods(
            Class<?> cls,
            boolean allow)
            throws Exception {

        Field field = HsqlDatabaseProperties.class.getDeclaredField(
            "accessibleJavaMethodNames");

        field.setAccessible(true);

        HashSet<String> names = (HashSet<String>) field.get(null);

        if (allow) {
            names.add(cls.getName() + ".*");
        } else {
            names.remove(cls.getName() + ".*");
        }
    }

    protected static Server startServer(
            Db db,
            boolean isHttp)
            throws Exception {

        Server server = null;

        for (int i = 0; i < 20; i++) {
            server = isHttp
                     ? new WebServer()
                     : new Server();

            try (ServerSocket socket = new ServerSocket(0)) {
                server.setPort(socket.getLocalPort());
            }

            server.setLogWriter(null);
            server.setErrWriter(null);
            server.setDatabaseName(0, "wait");
            server.setDatabasePath(0, "mem:" + db.name);
            server.start();

            if (!(server.getServerError() instanceof BindException)) {
                break;
            }
        }

        assertEquals(
            String.valueOf(server.getServerError()),
            ServerConstants.SERVER_STATE_ONLINE,
            server.getState());

        return server;
    }

    protected static Connection connect(Server server) throws SQLException {
        return DriverManager.getConnection(
            "jdbc:hsqldb:" + (server instanceof WebServer
                              ? "http"
                              : "hsql") + "://localhost:" + server.getPort()
                              + "/wait",
            "SA",
            "");
    }

    /** Runs independent parts of a test, a few of them at the same time. */
    protected static void runAll(
            int parallel,
            Map<String, Action> actions)
            throws Exception {

        final ExecutorService       executor =
            Executors.newFixedThreadPool(parallel);
        Map<String, Future<Object>> results = new LinkedHashMap<>();

        try {
            for (Map.Entry<String, Action> entry : actions.entrySet()) {
                final Action action = entry.getValue();

                results.put(entry.getKey(), executor.submit(() -> {
                    action.run();

                    return null;
                }));
            }

            for (Map.Entry<String, Future<Object>> entry :
                    results.entrySet()) {
                try {
                    entry.getValue().get(60, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    throw (AssertionError) new AssertionError(
                        entry.getKey() + ": " + e.getCause()).initCause(
                            e.getCause());
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    protected static Session getSession(Connection c) throws SQLException {
        return (Session) c.unwrap(JDBCConnection.class).getSession();
    }

    /** Returns the values of all rows, the columns separated by a space. */
    protected static String get(
            Statement statement,
            String sql)
            throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = statement.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= columns; i++) {
                    sb.append(sb.length() == 0
                              ? ""
                              : " ").append(rs.getString(i));
                }
            }
        }

        return sb.toString();
    }
}
