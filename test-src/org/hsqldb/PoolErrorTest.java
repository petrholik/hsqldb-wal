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

import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.hsqldb.jdbc.JDBCPool;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * Errors of a pool: when it cannot connect, when all its connections are in
 * use and when the waiting thread is interrupted.
 */
@ForSubject(JDBCPool.class)
public class PoolErrorTest extends WaitTestCase {

    private interface Check {
        void run(String message, Db db, String url) throws Exception;
    }

    private static void checkAll(Check check) throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String protocol : new String[]{ "mem", "hsql", "http" }) {
            actions.put(protocol, () -> {
                Db     db     = new Db("MVLOCKS");
                Server server = null;
                String url    = db.url;

                if (!protocol.equals("mem")) {
                    server = startServer(db, protocol.equals("http"));
                    url    = "jdbc:hsqldb:" + protocol + "://localhost:"
                             + server.getPort() + "/wait";
                }

                check.run(protocol, db, url);

                if (server != null) {
                    server.shutdown();
                }

                db.s.execute("SHUTDOWN");
            });
        }

        runAll(3, actions);
    }

    private static JDBCPool getPool(
            String url,
            int size,
            int timeout)
            throws SQLException {

        JDBCPool pool = new JDBCPool(size);

        pool.setUrl(url);
        pool.setUser("SA");
        pool.setPassword("");
        pool.setLoginTimeout(timeout);

        return pool;
    }

    /** Returns the state of the error and if it came at once. */
    private static String getError(JDBCPool pool, int timeout) {

        long start = System.nanoTime();

        try {
            pool.getConnection().close();

            return "ok";
        } catch (SQLException e) {
            long time = (System.nanoTime() - start) / 1000000;

            return e.getSQLState() + (time < timeout * 1000 - 100
                                      ? " at once"
                                      : " after the limit");
        }
    }

    private static String getSessionCount(Db db) throws SQLException {
        return get(db.s, "SELECT COUNT(*) FROM"
                           + " INFORMATION_SCHEMA.SYSTEM_SESSIONS");
    }

    /** All connections of the pool can be used. */
    private static void checkSize(
            String message,
            JDBCPool pool,
            int size)
            throws SQLException {

        List<Connection> list = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            list.add(pool.getConnection());
        }

        for (Connection c : list) {
            assertEquals(message, "3",
                         get(c.createStatement(), "VALUES 1 + 2"));
        }

        for (Connection c : list) {
            c.close();
        }
    }

    /**
     * An error that will not go away is thrown at once and the pool can be
     * used after the correction.
     */
    public void testWrongLogin() throws Exception {

        checkAll((message, db, url) -> {
            JDBCPool pool = getPool(url, 2, 5);

            for (int i = 0; i < 3; i++) {
                pool.setPassword("wrong");
                assertEquals(message, "28000 at once", getError(pool, 5));
                pool.setUser("NOBODY");
                assertEquals(message, "28501 at once", getError(pool, 5));
                pool.setUser("SA");
            }

            pool.setPassword("");
            checkSize(message, pool, 2);
            pool.close(0);
            assertEquals(message, "1", getSessionCount(db));
        });
    }

    public void testDatabaseNotExisting() throws Exception {

        JDBCPool pool = getPool("jdbc:hsqldb:mem:poolnone;ifexists=true", 2, 5);

        for (int i = 0; i < 3; i++) {
            assertEquals("S1000 at once", getError(pool, 5));
        }

        pool.setUrl("jdbc:hsqldb:res:/poolnone");
        assertEquals("S1000 at once", getError(pool, 5));
    }

    /**
     * The server does not run. The error says so.
     */
    public void testNoServer() throws Exception {

        for (String protocol : new String[]{ "hsql", "http" }) {
            Db  db = new Db("MVLOCKS");
            int port;

            try (ServerSocket socket = new ServerSocket(0)) {
                port = socket.getLocalPort();
            }

            JDBCPool pool = getPool("jdbc:hsqldb:" + protocol + "://localhost:"
                                    + port + "/wait", 3, 1);
            long     start = System.nanoTime();

            try {
                pool.getConnection();
                fail(protocol);
            } catch (SQLException e) {
                assertEquals(protocol, "08", e.getSQLState().substring(0, 2));
                assertTrue(e.getMessage(),
                           e.getMessage().contains("refused"));
            }

            long time = (System.nanoTime() - start) / 1000000;

            assertTrue(protocol + time, time >= 1000 && time < 5000);

            // the server is started while the pool waits for it
            pool.setLoginTimeout(20);

            Running waiting = start(() -> pool.getConnection().close());

            assertNull(protocol, waiting.getState(STARTED));

            Server server = protocol.equals("http")
                            ? new org.hsqldb.server.WebServer()
                            : new Server();

            server.setPort(port);
            server.setLogWriter(null);
            server.setErrWriter(null);
            server.setDatabaseName(0, "wait");
            server.setDatabasePath(0, "mem:" + db.name);
            server.start();
            check(protocol, "ok", waiting);
            checkSize(protocol, pool, 3);
            pool.close(0);
            server.shutdown();
            db.s.execute("SHUTDOWN");
        }
    }

    public void testAllInUse() throws Exception {

        checkAll((message, db, url) -> {
            JDBCPool   pool   = getPool(url, 2, 1);
            Connection first  = pool.getConnection();
            Connection second = pool.getConnection();

            assertEquals(message, "08001 after the limit", getError(pool, 1));

            // returned while another user waits for it
            pool.setLoginTimeout(20);

            Running waiting = start(() -> {
                Connection c = pool.getConnection();

                assertEquals("3", get(c.createStatement(), "VALUES 1 + 2"));
                c.close();
            });

            assertNull(message, waiting.getState(STARTED));
            first.close();
            check(message, "ok", waiting);
            second.close();
            checkSize(message, pool, 2);
            assertEquals(message, "3", getSessionCount(db));
            pool.close(0);
        });
    }

    /**
     * A thread that waits for a connection can be interrupted.
     */
    public void testInterrupt() throws Exception {

        checkAll((message, db, url) -> {
            JDBCPool                pool  = getPool(url, 1, 20);
            Connection              c     = pool.getConnection();
            AtomicReference<String> error = new AtomicReference<>();
            Running waiting = start(() -> {
                String state = getError(pool, 20);

                error.set(state + " " + Thread.currentThread().isInterrupted());
            });

            assertNull(message, waiting.getState(STARTED));
            waiting.thread.interrupt();
            check(message, "ok", waiting);
            assertEquals(message, "08001 at once true", error.get());
            c.close();

            // not when a connection is available
            waiting = start(() -> {
                Thread.currentThread().interrupt();

                String state = getError(pool, 20);

                error.set(state + " " + Thread.interrupted());
            });

            check(message, "ok", waiting);
            assertEquals(message, "ok true", error.get());
            checkSize(message, pool, 1);
            pool.close(0);
        });
    }
}
