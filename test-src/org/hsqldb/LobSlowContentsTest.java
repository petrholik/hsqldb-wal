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
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;

import org.hsqldb.persist.LobManager;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * The contents of a CLOB or BLOB parameter are supplied slowly, by the program
 * or by the network. All other sessions that used LOBs, and a CHECKPOINT,
 * waited until the last byte was read.
 */
@ForSubject(LobManager.class)
public class LobSlowContentsTest extends WaitTestCase {

    private static final int[] LENGTHS = { 10, 100000, 1200000 };

    private interface Setter {
        void set(PreparedStatement p) throws SQLException;
    }

    /** waits in the middle of the contents until it is released */
    private static class Gate extends InputStream {

        final CountDownLatch reached  = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        final int            length;
        private int          position;

        Gate(int length) {
            this.length = length;
        }

        public int read() throws IOException {

            if (position == length / 2) {
                reached.countDown();

                try {
                    released.await();
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
            }

            return position < length ? 'a' + position++ % 26
                                     : -1;
        }

        public int read(byte[] b, int offset, int size) throws IOException {

            int i = 0;

            for (; i < size && i < 1000; i++) {
                int c = read();

                if (c < 0) {
                    return i == 0 ? -1
                                  : i;
                }

                b[offset + i] = (byte) c;
            }

            return i;
        }

        <T> T newLob(Class<T> cls) {

            return cls.cast(Proxy.newProxyInstance(cls.getClassLoader(),
                                                   new Class<?>[]{ cls },
                                                   (proxy, method, args) -> {
                switch (method.getName()) {

                    case "length" :
                        return (long) length;

                    case "getBinaryStream" :
                        return this;

                    case "getCharacterStream" :
                        return newReader();

                    default :
                        throw new SQLException(method.getName());
                }
            }));
        }

        Reader newReader() {
            return new InputStreamReader(this,
                                         java.nio.charset.StandardCharsets
                                             .US_ASCII);
        }
    }

    protected void setUp() throws Exception {
        open("MVLOCKS");
        s.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB(10M),"
                  + " b BLOB(10M))");
    }

    protected void tearDown() throws Exception {
        start(s, "SHUTDOWN").getState(LIMIT);
    }

    /** the LOBs can be used by another session */
    private void checkOthers(String message) throws Exception {

        check(message, "ok", start(() -> {
            try (Connection c = connect(); Statement q = c.createStatement()) {
                q.execute("INSERT INTO l VALUES (100, 'other', X'0102')");
                assertEquals("other", get(q,
                                          "SELECT c FROM l WHERE id = 100"));

                try (PreparedStatement p = c.prepareStatement(
                        "UPDATE l SET c = ?, b = ? WHERE id = 100")) {
                    p.setString(1, "changed");
                    p.setBytes(2, new byte[]{ 3 });
                    p.execute();
                }

                try (ResultSet rs = q.executeQuery(
                        "SELECT c, b FROM l WHERE id = 100")) {
                    rs.next();
                    assertEquals("changed", rs.getClob(1).getSubString(1, 7));
                    assertEquals(3, rs.getBlob(2).getBytes(1, 1)[0]);
                }

                q.execute("CHECKPOINT");
                q.execute("DELETE FROM l WHERE id = 100");
            }
        }));
    }

    private void checkContents(String message, int id, int length)
    throws SQLException {

        try (ResultSet rs = s.executeQuery(
                "SELECT COALESCE(CAST(c AS VARCHAR(10M)), RAWTOHEX(b)), b"
                + " FROM l WHERE id = " + id)) {
            assertTrue(message, rs.next());

            byte[] bytes = rs.getBytes(2);
            String text  = bytes == null ? rs.getString(1)
                                         : new String(bytes);

            assertEquals(message, length, text.length());

            for (int i = 0; i < length; i++) {
                if (text.charAt(i) != 'a' + i % 26) {
                    fail(message + " position " + i);
                }
            }
        }
    }

    private static Setter[] getSetters(Gate gate) {

        return new Setter[] {
            p -> p.setBlob(1, gate.newLob(Blob.class)),
            p -> p.setBinaryStream(1, gate),
            p -> p.setBinaryStream(1, gate, gate.length),
            p -> p.setClob(1, gate.newLob(Clob.class)),
            p -> p.setCharacterStream(1, gate.newReader()),
            p -> p.setCharacterStream(1, gate.newReader(), gate.length)
        };
    }

    /** the program supplies the contents slowly */
    private void testProgram(Connection c) throws Exception {

        int id = 0;

        for (int length : LENGTHS) {
            for (int i = 0; i < 6; i++) {
                String message = "length " + length + " value " + i;
                Gate   gate    = new Gate(length);
                Setter setter  = getSetters(gate)[i];
                PreparedStatement p = c.prepareStatement("INSERT INTO l(id, "
                    + (i < 3 ? "b"
                             : "c") + ") VALUES (" + ++id + ", ?)");
                Running insert = start(() -> {
                    setter.set(p);
                    p.execute();
                });

                gate.reached.await();
                assertTrue(message, insert.runs());
                checkOthers(message);
                assertTrue(message, insert.runs());
                gate.released.countDown();
                check(message, "ok", insert);
                p.close();
                checkContents(message, id, length);
            }
        }

        c.close();
    }

    public void testProgram() throws Exception {
        testProgram(connect());
    }

    public void testProgramOverNetwork() throws Exception {

        Server server = startServer(db, false);

        testProgram(connect(server));
        server.stop();
    }

    /** passes on a part of what the client sends */
    private static class SlowProxy extends Thread {

        final ServerSocket   socket   = new ServerSocket(
            0, 1, InetAddress.getByName("localhost"));
        final CountDownLatch reached  = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        final int            serverPort;
        volatile long        limit = Long.MAX_VALUE;
        volatile boolean     isLost;
        Socket               client;
        Socket               server;

        SlowProxy(int serverPort) throws IOException {

            this.serverPort = serverPort;

            setDaemon(true);
            start();
        }

        public void run() {

            try {
                client = socket.accept();
                server = new Socket("localhost", serverPort);

                Thread back = new Thread(() -> copy(server, client, false));

                back.setDaemon(true);
                back.start();
                copy(client, server, true);
            } catch (IOException e) {}
        }

        private void copy(Socket from, Socket to, boolean isLimited) {

            byte[] buffer = new byte[4096];

            try {
                InputStream  in  = from.getInputStream();
                OutputStream out = to.getOutputStream();

                while (true) {
                    int size = in.read(buffer);

                    if (size < 0) {
                        break;
                    }

                    if (isLimited && size > limit) {
                        int first = (int) limit;

                        out.write(buffer, 0, first);
                        reached.countDown();
                        released.await();

                        if (isLost) {
                            break;
                        }

                        out.write(buffer, first, size - first);

                        limit = Long.MAX_VALUE;
                    } else {
                        out.write(buffer, 0, size);

                        if (isLimited && limit != Long.MAX_VALUE) {
                            limit -= size;
                        }
                    }
                }
            } catch (Exception e) {}

            close();
        }

        void close() {

            try {
                socket.close();
                client.close();
                server.close();
            } catch (IOException e) {}
        }
    }

    /** the network is slow or gets lost while the contents are sent */
    public void testNetwork() throws Exception {

        Server server = startServer(db, false);
        int    id     = 0;

        for (boolean isLost : new boolean[]{ false, true }) {
            for (boolean isClob : new boolean[]{ false, true }) {
                for (int length : new int[]{ 5000, 100000, 1200000 }) {
                    String message = "lost " + isLost + " clob " + isClob
                                     + " length " + length;
                    SlowProxy proxy = new SlowProxy(server.getPort());
                    Connection c = DriverManager.getConnection(
                        "jdbc:hsqldb:hsql://localhost:"
                        + proxy.socket.getLocalPort() + "/wait", "SA", "");

                    c.setAutoCommit(false);
                    c.createStatement().execute("INSERT INTO o VALUES (1)");

                    PreparedStatement p = c.prepareStatement(
                        "INSERT INTO l(id, " + (isClob ? "c"
                                                       : "b") + ") VALUES ("
                        + ++id + ", ?)");
                    byte[] bytes = new byte[length];

                    for (int i = 0; i < length; i++) {
                        bytes[i] = (byte) ('a' + i % 26);
                    }

                    // a CHECKPOINT waits for the end of the transaction
                    c.commit();

                    proxy.limit = length / 2;

                    Running insert = start(() -> {
                        if (isClob) {
                            p.setString(1, new String(bytes));
                        } else {
                            p.setBytes(1, bytes);
                        }

                        p.execute();
                        c.commit();
                    });

                    proxy.reached.await();
                    checkOthers(message);

                    proxy.isLost = isLost;

                    proxy.released.countDown();
                    check(message, isLost ? "08006"
                                          : "ok", insert);
                    checkOthers(message);

                    if (isLost) {
                        assertEquals(message, "0",
                                     get(s, "SELECT COUNT(*) FROM l WHERE id = "
                                         + id));
                    } else {
                        checkContents(message, id, length);
                        c.close();
                    }

                    proxy.close();
                }
            }
        }

        server.stop();
    }

    /** two databases copy LOBs from each other */
    public void testTwoDatabases() throws Exception {

        Connection c1 = connect();
        Db         db2 = new Db("MVLOCKS");
        Connection c2 = db2.connect();

        db2.s.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB(10M),"
                      + " b BLOB(10M))");

        String text  = new String(new char[200000]).replace('\0', 'x');
        byte[] bytes = new byte[300000];

        for (Connection c : new Connection[]{ c1, c2 }) {
            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO l VALUES (0, ?, ?)")) {
                p.setString(1, text);
                p.setBytes(2, bytes);
                p.execute();
            }
        }

        Running[] running = new Running[2];

        for (int k = 0; k < 2; k++) {
            Connection to = k == 0 ? c1
                                   : c2;
            Connection from = k == 0 ? db2.connect()
                                     : connect();

            running[k] = start(() -> {
                try (Statement q = from.createStatement();
                     PreparedStatement p = to.prepareStatement(
                         "INSERT INTO l VALUES (?, ?, ?)")) {
                    for (int i = 1; i <= 40; i++) {
                        try (ResultSet rs = q.executeQuery(
                                "SELECT c, b FROM l WHERE id = 0")) {
                            rs.next();
                            p.setInt(1, i);
                            p.setClob(2, rs.getClob(1));
                            p.setBlob(3, rs.getBlob(2));
                            p.execute();
                        }
                    }
                }
            });
        }

        check("first", "ok", running[0]);
        check("second", "ok", running[1]);

        for (Statement q : new Statement[]{ s, db2.s }) {
            assertEquals("41 200000 200000 300000 300000",
                         get(q, "SELECT COUNT(*), MIN(CHAR_LENGTH(c)),"
                             + " MAX(CHAR_LENGTH(c)), MIN(OCTET_LENGTH(b)),"
                             + " MAX(OCTET_LENGTH(b)) FROM l"));
        }

        db2.s.execute("SHUTDOWN");
    }
}
