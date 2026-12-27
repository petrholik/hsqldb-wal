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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.servlet.ServletConfig;
import javax.servlet.ServletContext;
import javax.servlet.ServletInputStream;
import javax.servlet.ServletOutputStream;
import javax.servlet.ReadListener;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.server.Server;
import org.hsqldb.server.Servlet;
import org.hsqldb.server.WebServer;
import org.hsqldb.testbase.ForSubject;

/**
 * The sessions of the clients that use HTTP are not bound to a network
 * connection. They must not stay in the database when the web server or the
 * servlet is stopped.
 */
@ForSubject(WebServer.class)
public class WebServerStopTest extends ServerStopTest {

    protected boolean isHttp() {
        return true;
    }

    private static int getSize(Object owner) throws Exception {

        Class<?> c = owner.getClass();

        java.lang.reflect.Field field = c.getDeclaredField("httpSessions");

        field.setAccessible(true);

        Object sessions = field.get(owner);

        java.lang.reflect.Method size = sessions.getClass().getDeclaredMethod(
            "size");

        size.setAccessible(true);

        return (Integer) size.invoke(sessions);
    }

    private static String getSessions(Db db) throws SQLException {
        return get(db.s, "SELECT COUNT(*) FROM"
                         + " INFORMATION_SCHEMA.SYSTEM_SESSIONS");
    }

    /**
     * The server does not remember the sessions that have been closed in any
     * other way.
     */
    public void testClosedSessions() throws Exception {

        Db         db     = new Db("MVLOCKS");
        Server     server = startServer(db, true);
        Connection a      = connect(server);

        assertEquals(1, getSize(server));

        for (int i = 0; i < 5; i++) {
            connect(server).close();
        }

        assertEquals(1, getSize(server));

        // refused
        try {
            DriverManager.getConnection("jdbc:hsqldb:http://localhost:"
                                        + server.getPort() + "/wait", "SA",
                                            "wrong");
            fail("refused");
        } catch (SQLException e) {
            assertEquals("28000", e.getSQLState());
        }

        assertEquals(1, getSize(server));

        // closed by the client, by itself, by another session
        Connection b = connect(server);
        Connection c = connect(server);

        assertEquals(3, getSize(server));
        db.s.execute("ALTER SESSION "
                     + get(b.createStatement(), "CALL SESSION_ID()")
                     + " CLOSE");
        assertEquals("3", getSessions(db));
        c.close();
        connect(server).close();
        assertEquals(1, getSize(server));

        // the other database is not closed
        a.createStatement().execute("INSERT INTO o VALUES (3)");
        assertEquals("3", get(db.s, "SELECT id FROM o"));
        a.createStatement().execute("SHUTDOWN");
        assertEquals(0, getSize(server));
    }

    /**
     * Connections made while the server is stopped.
     */
    public void testConnectAndStop() throws Exception {

        for (int i = 0; i < 15; i++) {
            Db            db       = new Db("MVLOCKS");
            Server        server   = startServer(db, true);
            AtomicBoolean end      = new AtomicBoolean();
            AtomicInteger count    = new AtomicInteger();
            Running[]     connects = new Running[4];

            for (int j = 0; j < connects.length; j++) {
                connects[j] = start(() -> {
                    while (!end.get()) {
                        try {
                            connect(server);
                            count.incrementAndGet();
                        } catch (SQLException e) {
                            assertTrue(
                                e.toString(),
                                isClosed(e.getSQLState())
                                || e.getMessage().contains(
                                    "database alias does not exist"));
                        }
                    }
                });
            }

            Thread.sleep(30 + i * 5);
            check("stop", "ok", start(() -> server.shutdown()));
            end.set(true);

            for (Running connect : connects) {
                check("connect", "ok", connect);
            }

            assertTrue(count.get() > 0);
            assertEquals("1", getSessions(db));
            assertEquals(0, getSize(server));
            db.s.execute("SHUTDOWN");
        }
    }

    /**
     * One of two databases of a server is closed.
     */
    public void testTwoDatabases() throws Exception {

        Db     db     = new Db("MVLOCKS");
        Db     other  = new Db("MVLOCKS");
        Server server = new WebServer();

        try (ServerSocket socket = new ServerSocket(0)) {
            server.setPort(socket.getLocalPort());
        }

        server.setLogWriter(null);
        server.setErrWriter(null);
        server.setDatabaseName(0, "a");
        server.setDatabasePath(0, "mem:" + db.name);
        server.setDatabaseName(1, "b");
        server.setDatabasePath(1, "mem:" + other.name);
        server.start();

        String     url = "jdbc:hsqldb:http://localhost:" + server.getPort();
        Connection a   = DriverManager.getConnection(url + "/a", "SA", "");
        Connection b   = DriverManager.getConnection(url + "/b", "SA", "");

        assertEquals(2, getSize(server));
        db.s.execute("SHUTDOWN");
        assertEquals(1, getSize(server));
        b.createStatement().execute("INSERT INTO o VALUES (4)");
        assertEquals("4", get(other.s, "SELECT id FROM o"));

        try {
            a.createStatement().execute("INSERT INTO o VALUES (4)");
            fail("closed");
        } catch (SQLException e) {
            assertTrue(e.getSQLState(), isClosed(e.getSQLState()));
        }

        check("stop", "ok", start(() -> server.shutdown()));
        assertEquals("1", getSessions(other));
        other.s.execute("SHUTDOWN");
    }

    /**
     * The clients of a servlet that is stopped. The database is closed with
     * its last session when it has the property shutdown=true.
     */
    public void testServlet() throws Exception {

        for (boolean isAutomatic : new boolean[]{ false, true }) {
            File dir  = Files.createTempDirectory("servlet").toFile();
            File lock = new File(dir, "db.lck");

            try (Container container = new Container(
                    "file:" + dir.getPath().replace('\\', '/') + "/db"
                    + (isAutomatic
                       ? ";shutdown=true"
                       : ""))) {
                Connection a = container.connect();
                Connection b = container.connect();

                a.createStatement().execute("CREATE TABLE t(i INT)");
                a.createStatement().execute("INSERT INTO t VALUES (1)");
                assertEquals(2, getSize(container.servlet));
                container.connect().close();
                assertEquals(2, getSize(container.servlet));

                // b waits for a
                a.setAutoCommit(false);
                a.createStatement().execute("UPDATE t SET i = 2");

                Statement s       = b.createStatement();
                Running   waiting = start(s, "UPDATE t SET i = i + 5");

                assertTrue(waiting.runs());
                assertTrue(lock.exists());
                check("destroy", "ok",
                      start(() -> container.servlet.destroy()));
                assertEquals(0, getSize(container.servlet));
                assertNotNull(waiting.getState(LIMIT));
                assertEquals(!isAutomatic, lock.exists());
            }

            Connection c = DriverManager.getConnection(
                "jdbc:hsqldb:file:" + dir.getPath() + "/db", "SA", "");
            String     i = get(c.createStatement(), "SELECT i FROM t");

            // the waiting statement may end after the lock has been released
            assertTrue(i, i.equals("1") || i.equals("6"));
            c.createStatement().execute("SHUTDOWN");
            FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "/db");
            dir.delete();
        }
    }

    /** A minimal container for the servlet. */
    private static class Container implements AutoCloseable {

        final Servlet      servlet = new Servlet();
        final ServerSocket socket  = new ServerSocket(
            0,
            50,
            InetAddress.getByName("localhost"));

        Container(String path) throws Exception {

            ServletContext context = proxy(
                ServletContext.class,
                (name, args) -> null);

            servlet.init(proxy(ServletConfig.class, (name, args) -> {
                switch (name) {

                    case "getInitParameter" :
                        return "hsqldb.server.database".equals(args[0])
                               ? path
                               : null;

                    case "getServletContext" :
                        return context;

                    case "getInitParameterNames" :
                        return Collections.emptyEnumeration();

                    default :
                        return "servlet";
                }
            }));

            Thread thread = new Thread(() -> {
                while (!socket.isClosed()) {
                    try {
                        Socket client = socket.accept();
                        Thread t      = new Thread(() -> serve(client));

                        t.setDaemon(true);
                        t.start();
                    } catch (IOException e) {}
                }
            });

            thread.setDaemon(true);
            thread.start();
        }

        Connection connect() throws SQLException {
            return DriverManager.getConnection("jdbc:hsqldb:http://localhost:"
                                               + socket.getLocalPort()
                                               + "/servlet", "SA", "");
        }

        public void close() throws IOException {
            socket.close();
        }

        private void serve(Socket client) {

            try (Socket c = client) {
                InputStream   in     = c.getInputStream();
                StringBuilder header = new StringBuilder();

                while (header.indexOf("\r\n\r\n") < 0) {
                    int b = in.read();

                    if (b < 0) {
                        return;
                    }

                    header.append((char) b);
                }

                String text   = header.toString().toLowerCase();
                int    start  = text.indexOf("content-length: ") + 16;
                byte[] body   = new byte[Integer.parseInt(
                    text.substring(start, text.indexOf('\r', start)).trim())];
                int    length = 0;

                while (length < body.length) {
                    length += in.read(body, length, body.length - length);
                }

                ByteArrayOutputStream bytes = new ByteArrayOutputStream();

                servlet.doPost(
                    proxy(
                        HttpServletRequest.class,
                        (name, args) -> new Input(body)),
                    proxy(
                        HttpServletResponse.class,
                        (name, args) -> name.equals("getOutputStream")
                                        ? new Output(bytes)
                                        : null));

                OutputStream out = c.getOutputStream();

                out.write(("HTTP/1.0 200 OK\r\nContent-Length: "
                           + bytes.size() + "\r\n\r\n").getBytes(
                               StandardCharsets.ISO_8859_1));
                out.write(bytes.toByteArray());
                out.flush();
            } catch (IOException e) {}
        }
    }

    private interface Call {
        Object run(String name, Object[] args);
    }

    private static <T> T proxy(Class<T> type, Call call) {
        return type.cast(
            Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{ type },
                (proxy, method, args) -> call.run(method.getName(), args)));
    }

    private static class Input extends ServletInputStream {

        private final InputStream in;

        Input(byte[] bytes) {
            in = new ByteArrayInputStream(bytes);
        }

        public int read() throws IOException {
            return in.read();
        }

        public boolean isFinished() {
            return false;
        }

        public boolean isReady() {
            return true;
        }

        public void setReadListener(ReadListener listener) {}
    }

    private static class Output extends ServletOutputStream {

        private final OutputStream out;

        Output(OutputStream out) {
            this.out = out;
        }

        public void write(int b) throws IOException {
            out.write(b);
        }

        public boolean isReady() {
            return true;
        }

        public void setWriteListener(WriteListener listener) {}
    }
}
