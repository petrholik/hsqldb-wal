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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.PooledConnection;

import org.hsqldb.jdbc.JDBCPool;
import org.hsqldb.jdbc.pool.JDBCPooledDataSource;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A pool is closed while its connections are used, returned and created.
 */
@ForSubject(JDBCPool.class)
public class PoolCloseTest extends WaitTestCase {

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
     * The connections in use wait for each other, in both orders.
     */
    public void testCloseWaiting() throws Exception {

        checkAll((message, db, url) -> {
            for (boolean isFirst : new boolean[]{ false, true }) {
                JDBCPool   pool    = getPool(url, 3, 5);
                Connection idle    = pool.getConnection();
                Connection a       = pool.getConnection();
                Connection b       = pool.getConnection();
                Connection writer  = isFirst
                                     ? a
                                     : b;
                Connection blocked = isFirst
                                     ? b
                                     : a;

                idle.close();
                writer.setAutoCommit(false);
                writer.createStatement().execute("UPDATE t SET v = 1");

                Statement update  = blocked.createStatement();
                Running   waiting = start(
                    () -> update.execute("UPDATE t SET v = 2"));

                assertNull(message, waiting.getState(STARTED));

                Running closing = start(() -> pool.close(0));

                check(message, "ok", closing);

                String state = waiting.getState(LIMIT);

                assertTrue(message + state,
                           "ok".equals(state) || "40001".equals(state)
                           || "08006".equals(state) || "08503".equals(state));

                for (Connection c : new Connection[]{ a, b, idle }) {
                    assertTrue(message, c.isClosed());

                    try {
                        c.createStatement();
                        fail(message);
                    } catch (SQLException e) {
                        assertEquals(message, "08003", e.getSQLState());
                    }
                }

                // no other changes and no locks are left
                check(message, "ok", start(() -> {
                    String values = get(db.s, "SELECT v FROM t ORDER BY id");

                    // the second one may be executed after the end of the first
                    assertTrue(state + ", " + values,
                               values.equals("0 0") && !"ok".equals(state)
                               || values.equals("2 2")
                                  && !"40001".equals(state));
                    db.s.execute("UPDATE t SET v = 0");
                }));

                for (int i = 0; i < 100; i++) {
                    if (getSessionCount(db).equals("1")) {
                        break;
                    }

                    Thread.sleep(50);
                }

                assertEquals(message, "1", getSessionCount(db));
            }
        });
    }

    /**
     * The users can finish their work in the time given for closing.
     */
    public void testCloseLater() throws Exception {

        checkAll((message, db, url) -> {
            JDBCPool   pool = getPool(url, 2, 20);
            Connection c    = pool.getConnection();
            Connection d    = pool.getConnection();

            c.setAutoCommit(false);
            c.createStatement().execute("UPDATE t SET v = 5 WHERE id = 1");
            d.setAutoCommit(false);
            d.createStatement().execute("INSERT INTO o VALUES (1)");

            Running waiting = start(() -> pool.getConnection());
            Running closing = start(() -> pool.close(1));

            assertNull(message, closing.getState(STARTED));

            // no new connections
            check(message, "08003", waiting);
            assertEquals(message, "08003 at once", getError(pool, 20));
            c.commit();
            c.close();
            check(message, "ok", closing);
            assertTrue(message, d.isClosed());
            assertEquals(message, "5 0",
                         get(db.s, "SELECT v FROM t ORDER BY id"));
            assertEquals(message, "0", get(db.s, "SELECT COUNT(*) FROM o"));

            // nothing happens
            c.close();
            d.close();
            pool.close(0);
            assertEquals(message, "08003 at once", getError(pool, 20));
        });
    }

    public void testCloseInterrupted() throws Exception {

        JDBCPool   pool = getPool("jdbc:hsqldb:mem:poolinterrupt", 2, 1);
        Connection c    = pool.getConnection();
        AtomicReference<Boolean> isKept = new AtomicReference<>();
        Running    closing = start(() -> {
            pool.close(60);
            isKept.set(Thread.interrupted());
        });

        assertNull(closing.getState(STARTED));
        closing.thread.interrupt();
        check("interrupted", "ok", closing);
        assertEquals(Boolean.TRUE, isKept.get());
        assertTrue(c.isClosed());
    }

    public void testCloseArguments() throws Exception {

        JDBCPool pool = getPool("jdbc:hsqldb:mem:poolarguments", 2, 1);

        for (int wait : new int[]{ -1, 61, Integer.MIN_VALUE,
                                   Integer.MAX_VALUE }) {
            try {
                pool.close(wait);
                fail(String.valueOf(wait));
            } catch (SQLException e) {}

            checkSize("not closed", pool, 2);
        }

        pool.close(0);
        pool.close(0);
    }

    /**
     * No connection stays open when a pool is closed while other threads take
     * and return connections.
     */
    public void testCloseWithThreads() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (int i = 0; i < 40; i++) {
            final int delay = i % 10;

            actions.put("pool " + i, () -> {
                Db            db      = new Db("MVLOCKS");
                JDBCPool      pool    = getPool(db.url, 4, 5);
                List<Running> threads = new ArrayList<>();

                for (int j = 0; j < 6; j++) {
                    threads.add(start(() -> {
                        while (true) {
                            Connection c = pool.getConnection();

                            try {
                                c.createStatement().execute("VALUES 1");
                            } catch (SQLException e) {
                                String state = e.getSQLState();

                                assertTrue(e.toString(),
                                           state.startsWith("08")
                                           || state.equals("40001"));
                            }

                            c.close();
                        }
                    }));
                }

                Thread.sleep(delay);
                check("close", "ok", start(() -> pool.close(0)));

                for (Running thread : threads) {
                    check("user", "08003", thread);
                }

                assertEquals("1", getSessionCount(db));
                db.s.execute("SHUTDOWN");
            });
        }

        runAll(4, actions);
    }

    /**
     * A pooled connection has a clear error after it is closed.
     */
    public void testPooledConnection() throws Exception {

        checkAll((message, db, url) -> {
            JDBCPooledDataSource source = new JDBCPooledDataSource();

            source.setUrl(url);
            source.setUser("SA");
            source.setPassword("");

            PooledConnection pooled = source.getPooledConnection();
            Connection       c      = pooled.getConnection();

            pooled.close();

            for (int i = 0; i < 2; i++) {
                try {
                    pooled.getConnection();
                    fail(message);
                } catch (SQLException e) {
                    assertEquals(message, "08003", e.getSQLState());
                }

                c.close();
                pooled.close();
            }
        });
    }
}
