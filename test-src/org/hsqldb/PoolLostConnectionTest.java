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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.ConnectionEvent;
import javax.sql.ConnectionEventListener;
import javax.sql.PooledConnection;

import org.hsqldb.jdbc.JDBCPool;
import org.hsqldb.jdbc.pool.JDBCPooledDataSource;
import org.hsqldb.server.Server;
import org.hsqldb.server.WebServer;
import org.hsqldb.testbase.ForSubject;

/**
 * A pool replaces the connections that are lost because the server or the
 * database was restarted or because an administrator closed the sessions.
 */
@ForSubject(JDBCPool.class)
public class PoolLostConnectionTest extends WaitTestCase {

    /** longer than a returned connection is used again without a check */
    private static final int IDLE = 600;

    /** the database, how it is reached and how the connections are lost */
    private static class Source {

        final String                protocol;
        final boolean               isRestart;
        final Db                    db = new Db("MVLOCKS");
        Statement                   s  = db.s;
        Server                      server;
        WebServerStopTest.Container container;
        String                      url = db.url;

        Source(String protocol, boolean isRestart) throws Exception {

            this.protocol  = protocol;
            this.isRestart = isRestart;

            if (protocol.equals("servlet")) {
                container = new WebServerStopTest.Container("mem:" + db.name);
                url       = "jdbc:hsqldb:http://localhost:"
                            + container.socket.getLocalPort() + "/servlet";
            } else if (!protocol.equals("mem")) {
                server = startServer(db, protocol.equals("http"));
                url    = "jdbc:hsqldb:" + protocol + "://localhost:"
                         + server.getPort() + "/wait";
            }
        }

        /** Closes all sessions but the one of the administrator. */
        void lose() throws Exception {

            if (!isRestart) {
                List<String> ids = new ArrayList<>();
                ResultSet    r   = s.executeQuery(
                    "SELECT SESSION_ID FROM INFORMATION_SCHEMA.SYSTEM_SESSIONS"
                    + " WHERE SESSION_ID <> SESSION_ID()");

                while (r.next()) {
                    ids.add(r.getString(1));
                }

                for (String id : ids) {
                    try {
                        s.execute("ALTER SESSION " + id + " RELEASE");
                        s.execute("ALTER SESSION " + id + " CLOSE");
                    } catch (SQLException e) {

                        // closed in the meantime
                        assertEquals("2E000", e.getSQLState());
                    }
                }
            } else if (server == null) {
                s.execute("SHUTDOWN");

                s = db.connect().createStatement();
            } else {
                int port = server.getPort();

                server.shutdown();

                // the port may not be free at once
                for (int i = 0; i < 50; i++) {
                    server = server instanceof WebServer
                             ? new WebServer()
                             : new Server();

                    server.setPort(port);
                    server.setLogWriter(null);
                    server.setErrWriter(null);
                    server.setDatabaseName(0, "wait");
                    server.setDatabasePath(0, "mem:" + db.name);
                    server.start();

                    if (server.getServerError() == null) {
                        break;
                    }

                    Thread.sleep(100);
                }

                assertNull(server.getServerError());
            }
        }

        JDBCPool getPool(int size) throws SQLException {

            JDBCPool pool = new JDBCPool(size);

            pool.setUrl(url);
            pool.setUser("SA");
            pool.setPassword("");
            pool.setLoginTimeout(5);

            return pool;
        }

        String getSessionCount() throws SQLException {
            return get(s, "SELECT COUNT(*) FROM"
                             + " INFORMATION_SCHEMA.SYSTEM_SESSIONS");
        }

        void close() throws Exception {

            if (server != null) {
                server.shutdown();
            }

            if (container != null) {
                container.servlet.destroy();
                container.close();
            }

            s.execute("SHUTDOWN");
        }
    }

    private interface Check {
        void run(String message, Source source) throws Exception;
    }

    private void checkAll(Check check) throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String protocol : new String[]{ "mem", "hsql", "http",
                                             "servlet" }) {
            for (boolean isRestart : new boolean[]{ false, true }) {
                if (isRestart && protocol.equals("servlet")) {
                    continue;
                }

                String message = protocol + (isRestart
                                             ? ", restarted"
                                             : ", sessions closed");

                actions.put(message, () -> {
                    Source source = new Source(protocol, isRestart);

                    check.run(message, source);
                    source.close();
                });
            }
        }

        runAll(4, actions);
    }

    private static String use(Connection c) {

        try (Statement st = c.createStatement()) {
            return get(st, "VALUES 1 + 1");
        } catch (SQLException e) {
            String state = e.getSQLState();

            // ended while it was executed, or the web server doesn't know the
            // session any more
            return state.startsWith("08") || state.equals("40001")
                   || state.equals("S0504")
                   ? "lost"
                   : e.toString();
        }
    }

    /**
     * Lost while a user has the connection. The user gets an error, the next
     * user another connection.
     */
    public void testLostInUse() throws Exception {

        checkAll((message, source) -> {
            for (int size : new int[]{ 1, 3 }) {
                JDBCPool pool = source.getPool(size);

                for (int i = 0; i < 3; i++) {
                    Connection c = pool.getConnection();

                    assertEquals(message, "2", use(c));

                    if (i == 1) {
                        c.setAutoCommit(false);
                        use(c);
                    }

                    source.lose();
                    assertEquals(message, "lost", use(c));
                    c.close();
                    assertTrue(message, c.isClosed());

                    // without a wait
                    c = pool.getConnection();

                    assertEquals(message, "2", use(c));
                    assertTrue(message, c.isValid(1));
                    assertTrue(message, c.getAutoCommit());
                    c.close();
                }

                assertEquals(message, "2", source.getSessionCount());
                pool.close(0);
                assertEquals(message, "1", source.getSessionCount());
            }
        });
    }

    /**
     * Lost although the user has not noticed it before returning it.
     */
    public void testReturnedAfterLoss() throws Exception {

        checkAll((message, source) -> {
            JDBCPool pool = source.getPool(1);

            for (int i = 0; i < 3; i++) {
                Connection c = pool.getConnection();

                source.lose();
                c.close();

                c = pool.getConnection();

                assertEquals(message, "2", use(c));
                c.close();
            }

            pool.close(0);
            assertEquals(message, "1", source.getSessionCount());
        });
    }

    /**
     * Lost while they are in the pool, one or all of them.
     */
    public void testLostInPool() throws Exception {

        checkAll((message, source) -> {
            JDBCPool pool = source.getPool(3);

            for (int used = 1; used <= 3; used++) {
                List<Connection> list = new ArrayList<>();

                for (int i = 0; i < used; i++) {
                    list.add(pool.getConnection());
                }

                for (Connection c : list) {
                    c.close();
                }

                source.lose();
                Thread.sleep(IDLE);
                list.clear();

                long start = System.currentTimeMillis();

                for (int i = 0; i < 3; i++) {
                    list.add(pool.getConnection());
                }

                assertTrue(System.currentTimeMillis() - start < LIMIT);

                for (Connection c : list) {
                    assertEquals(message, "2", use(c));
                }

                assertEquals(message, "4", source.getSessionCount());

                for (Connection c : list) {
                    c.close();
                }
            }

            pool.close(0);
            assertEquals(message, "1", source.getSessionCount());
        });
    }

    /**
     * Connections that are not lost are used again.
     */
    public void testNotLost() throws Exception {

        checkAll((message, source) -> {
            JDBCPool   pool = source.getPool(2);
            Connection c    = pool.getConnection();
            String     id   = get(c.createStatement(), "VALUES SESSION_ID()");

            c.close();

            for (int i = 0; i < 6; i++) {
                if (i % 3 == 2) {
                    Thread.sleep(IDLE);
                }

                c = pool.getConnection();

                assertEquals(message, id,
                             get(c.createStatement(), "VALUES SESSION_ID()"));
                c.close();
            }

            pool.close(0);
        });
    }

    /**
     * Threads that use the pool while the connections are lost again and
     * again. They get errors only from the lost connections.
     */
    public void testThreads() throws Exception {

        checkAll((message, source) -> {
            final JDBCPool      pool    = source.getPool(3);
            final AtomicBoolean isEnded = new AtomicBoolean();
            List<Running>       threads = new ArrayList<>();

            for (int i = 0; i < 6; i++) {
                threads.add(new Running(() -> {
                    while (!isEnded.get()) {
                        try (Connection c = pool.getConnection()) {
                            String result = use(c);

                            if (!result.equals("lost")) {
                                assertEquals(message, "2", result);
                            }
                        }

                        // each request of HTTP uses a port for two minutes
                        Thread.sleep(message.startsWith("mem")
                                     ? 1
                                     : 20);
                    }
                }));
            }

            try {
                for (int i = 0; i < 5; i++) {
                    Thread.sleep(100);
                    source.lose();
                }

                Thread.sleep(IDLE);
            } finally {
                isEnded.set(true);
            }

            for (Running thread : threads) {
                assertEquals(message, "ok", thread.getState(LIMIT));
            }

            // idle ones may be lost too
            Thread.sleep(IDLE);

            List<Connection> list = new ArrayList<>();

            for (int i = 0; i < 3; i++) {
                list.add(pool.getConnection());
                assertEquals(message, "2", use(list.get(i)));
            }

            assertEquals(message, "4", source.getSessionCount());

            for (Connection c : list) {
                c.close();
            }

            pool.close(0);
            assertEquals(message, "1", source.getSessionCount());
        });
    }

    /**
     * Another pool that uses a PooledConnection is told about the loss.
     */
    public void testEvents() throws Exception {

        checkAll((message, source) -> {
            JDBCPooledDataSource data   = new JDBCPooledDataSource();
            final StringBuilder  events = new StringBuilder();

            data.setUrl(source.url);
            data.setUser("SA");
            data.setPassword("");

            PooledConnection pooled = data.getPooledConnection();

            pooled.addConnectionEventListener(new ConnectionEventListener() {

                public void connectionClosed(ConnectionEvent event) {
                    assertNull(event.getSQLException());
                    events.append("closed ");
                }

                public void connectionErrorOccurred(ConnectionEvent event) {

                    String state = event.getSQLException().getSQLState();

                    assertTrue(state, state.startsWith("08")
                                      || state.equals("S0504"));
                    events.append("error ");
                }
            });

            for (int i = 0; i < 2; i++) {
                Connection c = pooled.getConnection();

                assertEquals(message, "2", use(c));
                c.close();
                c.close();
            }

            assertEquals(message, "closed closed ", events.toString());

            Connection c = pooled.getConnection();

            source.lose();
            c.close();
            c.close();
            assertEquals(message, "closed closed error ", events.toString());
            pooled.close();

            // the user of the connection closes it later
            pooled = data.getPooledConnection();
            c      = pooled.getConnection();

            pooled.close();
            assertEquals(message, "lost", use(c));
            c.close();
            pooled.close();
            assertEquals(message, "1", source.getSessionCount());
        });
    }
}
