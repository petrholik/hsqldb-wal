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

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.ConnectionEvent;
import javax.sql.ConnectionEventListener;
import javax.sql.PooledConnection;
import javax.sql.XAConnection;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.jdbc.JDBCPool;
import org.hsqldb.jdbc.pool.JDBCPooledDataSource;
import org.hsqldb.jdbc.pool.JDBCXADataSource;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * Connection.abort() is called by another thread than the one that uses the
 * connection, for example by a connection pool or an administrator. It ends
 * the running statement and does not wait for it.
 */
@ForSubject(JDBCConnection.class)
public class ConnectionAbortTest extends WaitTestCase {

    private static final Executor DIRECT = command -> command.run();
    private static final Executor THREAD = command -> {
        Thread t = new Thread(command);

        t.setDaemon(true);
        t.start();
    };
    private static final Executor REJECT = command -> {
        throw new RejectedExecutionException();
    };
    private static final String   LONG =
        "SELECT COUNT(*) FROM big a, big b, big c WHERE a.i < b.i"
        + " AND b.i < c.i";

    /** The state of a statement of an aborted connection. */
    private static boolean isEnded(String state) {
        return state != null
               && (state.startsWith("08") || state.equals("40001")
                   || state.equals("40502") || state.equals("S0504"));
    }

    private static void waitForSessions(
            String message,
            Db db,
            int count)
            throws Exception {

        long   limit = System.currentTimeMillis() + LIMIT;
        String sql   = "SELECT COUNT(*) FROM"
                       + " INFORMATION_SCHEMA.SYSTEM_SESSIONS";
        String now;

        while (!(now = get(db.s, sql)).equals(String.valueOf(count))) {
            assertTrue(message + ": sessions " + now,
                       System.currentTimeMillis() < limit);
            Thread.sleep(10);
        }
    }

    private static Connection connect(
            Db db,
            Server server)
            throws SQLException {

        return server == null
               ? DriverManager.getConnection("jdbc:hsqldb:mem:" + db.name,
                                             "SA", "")
               : connect(server);
    }

    /** protocol: 0 in process, 1 hsql, 2 http */
    private static void checkAbort(
            String message,
            String mode,
            int protocol,
            String what,
            Executor executor)
            throws Exception {

        Db db = new Db(mode);

        db.s.execute("CREATE TABLE big(i INT)");
        db.s.execute("INSERT INTO big SELECT x FROM"
                     + " UNNEST(SEQUENCE_ARRAY(1, 3000, 1)) z(x)");
        db.s.execute("CREATE PROCEDURE endless() MODIFIES SQL DATA"
                     + " BEGIN ATOMIC DECLARE i INT DEFAULT 1;"
                     + " INSERT INTO o VALUES (8);"
                     + " WHILE i > 0 DO SET i = MOD(i, 9) + 1; END WHILE;"
                     + " END");

        Server     server  = protocol == 0
                             ? null
                             : startServer(db, protocol == 2);
        Connection holder  = connect(db, server);
        Connection c       = connect(db, server);
        Statement  s       = c.createStatement();
        Running    running = null;

        c.setAutoCommit(false);
        s.execute("INSERT INTO o VALUES (7)");
        holder.setAutoCommit(false);
        holder.createStatement().execute("UPDATE t SET v = 3");

        switch (what) {

            case "waiting" :
                running = new Running(
                    () -> s.execute("UPDATE t SET v = v + 1"));
                break;

            case "prepared" :
                PreparedStatement p = c.prepareStatement(
                    "UPDATE t SET v = v + ?");

                p.setInt(1, 5);

                running = new Running(() -> p.execute());
                break;

            case "batch" :
                s.addBatch("INSERT INTO o VALUES (9)");
                s.addBatch("UPDATE t SET v = v + 1");
                s.addBatch("INSERT INTO o VALUES (10)");

                running = new Running(() -> s.executeBatch());
                break;

            case "loop" :
                running = new Running(() -> s.execute("CALL endless()"));
                break;

            case "long" :
                running = new Running(() -> s.executeQuery(LONG));
                break;

            default :
        }

        if (running != null) {
            assertTrue(message, running.runs());
        }

        check(message, "ok", new Running(() -> c.abort(executor)));

        // no waiting for the monitor of the connection
        check(message, "ok", new Running(() -> assertTrue(c.isClosed())));

        if (running != null) {
            String state = running.getState(LIMIT);

            assertTrue(message + " " + state, isEnded(state));
        }

        waitForSessions(message, db, 2);

        // closed for everything
        for (Action action : new Action[] {
            () -> s.execute("VALUES 1"), () -> c.createStatement(),
            () -> c.prepareStatement("VALUES 1"), () -> c.commit(),
            () -> c.setAutoCommit(true)
        }) {
            Running next  = new Running(action);
            String  state = next.getState(LIMIT);

            assertTrue(message + " " + state, isEnded(state));
        }

        // no effect
        c.close();
        c.abort(executor);
        assertFalse(message, c.isValid(1));

        // the other connections are not affected, the changes are undone
        holder.createStatement().execute("UPDATE t SET v = v + 1");
        holder.commit();
        assertEquals(message, "4 4",
                     get(holder.createStatement(), "SELECT v FROM t"));
        assertEquals(message, "", get(db.s, "SELECT id FROM o"));
        check(message, "ok", new Running(() -> {
            db.s.execute("INSERT INTO o VALUES (7)");
            db.s.execute("UPDATE t SET v = v + 1");
        }));
        holder.close();

        if (server != null) {
            check(message, "ok", new Running(() -> server.shutdown()));
        }

        db.s.execute("SHUTDOWN");
    }

    private void checkAll(int protocol) throws Exception {

        Map<String, Action> actions   = new LinkedHashMap<>();
        Executor[]          executors = { DIRECT, THREAD, REJECT };
        int                 count     = 0;

        for (String mode : MODES) {
            for (String what : new String[] {
                "idle", "waiting", "prepared", "batch", "loop", "long"
            }) {
                Executor executor = executors[count++ % executors.length];
                String   message  = protocol + ", " + mode + ", " + what;

                actions.put(
                    message,
                    () -> checkAbort(message, mode, protocol, what, executor));
            }
        }

        runAll(6, actions);
    }

    public void testInProcess() throws Exception {
        checkAll(0);
    }

    public void testServer() throws Exception {
        checkAll(1);
    }

    public void testWebServer() throws Exception {
        checkAll(2);
    }

    public void testArguments() throws Exception {

        Db         db = new Db("MVLOCKS");
        Connection c  = connect(db, null);

        try {
            c.abort(null);
            fail("no executor");
        } catch (SQLException e) {}

        assertFalse(c.isClosed());
        assertEquals("1", get(c.createStatement(), "VALUES 1"));

        // the connection is closed before the executor does its work
        List<Runnable> tasks = new ArrayList<>();

        c.abort(command -> tasks.add(command));
        assertTrue(c.isClosed());
        waitForSessions("before", db, 2);
        c.abort(command -> tasks.add(command));
        c.close();
        assertEquals(1, tasks.size());
        tasks.get(0).run();
        waitForSessions("after", db, 1);

        // closed before
        Connection closed = connect(db, null);

        closed.close();
        closed.abort(command -> tasks.add(command));
        assertEquals(1, tasks.size());
        db.s.execute("SHUTDOWN");
    }

    /**
     * Several threads abort and close the same connection.
     */
    public void testSameTime() throws Exception {

        Db     db     = new Db("MVLOCKS");
        Server server = startServer(db, false);

        for (int i = 0; i < 60; i++) {
            Connection c       = connect(db, i % 2 == 0
                                             ? null
                                             : server);
            Statement  s1      = c.createStatement();
            Statement  s2      = c.createStatement();
            Running[]  threads = new Running[5];

            for (int j = 0; j < threads.length; j++) {
                final int       n = j;
                final Statement s = n == 3
                                    ? s1
                                    : s2;

                threads[j] = start(() -> {
                    switch (n) {

                        case 0 :
                        case 1 :
                            c.abort(DIRECT);
                            break;

                        case 2 :
                            c.close();
                            break;

                        default :
                            try {
                                for (int k = 0; k < 1000; k++) {
                                    s.execute("VALUES " + k);
                                }
                            } catch (SQLException e) {
                                assertTrue(e.toString(),
                                           isEnded(e.getSQLState()));
                            }
                    }
                });
            }

            for (Running thread : threads) {
                check("thread", "ok", thread);
            }

            assertTrue(c.isClosed());
        }

        waitForSessions("same time", db, 1);
        check("stop", "ok", start(() -> server.shutdown()));
        db.s.execute("SHUTDOWN");
    }

    /**
     * A connection used by a Java routine cannot be closed by it.
     */
    public void testInternalConnection() throws Exception {

        allowMethods(getClass(), true);

        try {
            Db db = new Db("MVLOCKS");

            db.s.execute(
                "CREATE PROCEDURE aborts() LANGUAGE JAVA PARAMETER STYLE JAVA"
                + " MODIFIES SQL DATA EXTERNAL NAME 'CLASSPATH:"
                + getClass().getName() + ".abortInternal'");
            db.s.execute("CALL aborts()");
            assertEquals("5", get(db.s, "SELECT id FROM o"));
            db.s.execute("SHUTDOWN");
        } finally {
            allowMethods(getClass(), false);
        }
    }

    public static void abortInternal(Connection c) throws SQLException {
        c.abort(DIRECT);
        c.createStatement().execute("INSERT INTO o VALUES (5)");
    }

    /**
     * A pool replaces an aborted connection by a new one.
     */
    public void testPool() throws Exception {

        Db       db   = new Db("MVLOCKS");
        JDBCPool pool = new JDBCPool(2);

        pool.setUrl("jdbc:hsqldb:mem:" + db.name);
        pool.setUser("SA");
        pool.setPassword("");

        for (int i = 0; i < 5; i++) {
            Connection a = pool.getConnection();
            Connection b = pool.getConnection();

            a.setAutoCommit(false);
            a.createStatement().execute("UPDATE t SET v = 1");

            Running waiting = start(b.createStatement(),
                                    "UPDATE t SET v = v + 1");

            assertTrue(waiting.runs());
            check("abort", "ok", start(() -> b.abort(DIRECT)));
            assertTrue(isEnded(waiting.getState(LIMIT)));
            assertTrue(b.isClosed());
            waitForSessions("pool", db, 2);
            a.rollback();
            a.close();

            // both can be used again
            Connection c = pool.getConnection();
            Connection d = pool.getConnection();

            c.createStatement().execute("INSERT INTO o VALUES (1)");
            d.createStatement().execute("DELETE FROM o");
            c.close();
            d.close();
            waitForSessions("pool", db, 3);
        }

        pool.close(0);
        waitForSessions("closed pool", db, 1);
        db.s.execute("SHUTDOWN");
    }

    /**
     * The listener is told that the physical connection cannot be used.
     */
    public void testPooledConnection() throws Exception {

        Db                   db     = new Db("MVLOCKS");
        AtomicInteger        closed = new AtomicInteger();
        AtomicInteger        errors = new AtomicInteger();
        JDBCPooledDataSource pooled = new JDBCPooledDataSource();
        JDBCXADataSource     xa     = new JDBCXADataSource();

        pooled.setUrl("jdbc:hsqldb:mem:" + db.name);
        pooled.setUser("SA");
        pooled.setPassword("");
        xa.setUrl("jdbc:hsqldb:mem:" + db.name);
        xa.setUser("SA");
        xa.setPassword("");

        XAConnection     xaConnection = xa.getXAConnection();
        PooledConnection connection   = pooled.getPooledConnection();

        for (PooledConnection p : new PooledConnection[] {
            connection, xaConnection
        }) {
            closed.set(0);
            errors.set(0);
            p.addConnectionEventListener(new ConnectionEventListener() {

                public void connectionClosed(ConnectionEvent event) {
                    closed.incrementAndGet();
                }

                public void connectionErrorOccurred(ConnectionEvent event) {
                    assertNotNull(event.getSQLException());
                    errors.incrementAndGet();
                }
            });

            Connection first = p.getConnection();

            first.createStatement().execute("VALUES 1");
            first.close();
            assertEquals(1, closed.get());
            assertEquals(0, errors.get());

            Connection second = p.getConnection();

            second.createStatement().execute("VALUES 1");
            second.abort(DIRECT);
            second.abort(DIRECT);
            second.close();
            assertEquals(1, closed.get());
            assertEquals(1, errors.get());
        }

        waitForSessions("pooled", db, 1);
        db.s.execute("SHUTDOWN");
    }

    /**
     * The server cannot be reached any more. The thread that waits for an
     * answer is released at once.
     */
    public void testSilentNetwork() throws Exception {

        for (boolean isHttp : new boolean[]{ false, true }) {
            String message = "http " + isHttp;
            Db     db      = new Db("MVLOCKS");
            Server server  = startServer(db, isHttp);

            try (Network network = new Network(server.getPort())) {
                Connection c = DriverManager.getConnection(
                    "jdbc:hsqldb:" + (isHttp
                                      ? "http"
                                      : "hsql") + "://localhost:"
                                      + network.getPort() + "/wait", "SA", "");
                Statement  s = c.createStatement();

                s.execute("VALUES 1");
                network.isSilent.set(true);

                Running running = start(s, "VALUES 2");

                assertTrue(message, running.runs());
                check(message, "ok", start(() -> c.abort(THREAD)));

                String state = running.getState(LIMIT / 4);

                assertTrue(message + " " + state, isEnded(state));
                check(message, "ok", start(() -> assertTrue(c.isClosed())));

                // the abort itself has a limit
                Connection d = connect(server);

                d.close();
            }

            check(message, "ok", start(() -> server.shutdown()));
            db.s.execute("SHUTDOWN");
        }
    }

    /** Passes everything to the server until it becomes silent. */
    private static class Network implements AutoCloseable {

        final AtomicBoolean isSilent = new AtomicBoolean();
        final ServerSocket  socket   = new ServerSocket(
            0,
            50,
            InetAddress.getByName("localhost"));
        final List<Socket>  sockets  = new ArrayList<>();

        Network(int port) throws IOException {
            run(() -> {
                while (true) {
                    Socket client = socket.accept();
                    Socket server = new Socket("localhost", port);

                    synchronized (sockets) {
                        sockets.add(client);
                        sockets.add(server);
                    }

                    run(() -> copy(client, server));
                    run(() -> copy(server, client));
                }
            });
        }

        int getPort() {
            return socket.getLocalPort();
        }

        private static void run(Action action) {

            Thread t = new Thread(() -> {
                try {
                    action.run();
                } catch (Throwable e) {}
            });

            t.setDaemon(true);
            t.start();
        }

        private void copy(Socket from, Socket to) throws IOException {

            byte[] buffer = new byte[4096];
            int    count;

            while ((count = from.getInputStream().read(buffer)) > 0) {
                if (!isSilent.get()) {
                    to.getOutputStream().write(buffer, 0, count);
                }
            }

            if (!isSilent.get()) {
                to.shutdownOutput();
            }
        }

        public void close() throws IOException {

            socket.close();

            synchronized (sockets) {
                for (Socket s : sockets) {
                    s.close();
                }
            }
        }
    }
}
