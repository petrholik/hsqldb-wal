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
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.persist.LobManager;
import org.hsqldb.persist.LobStore;
import org.hsqldb.result.ResultLob;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * The contents of a CLOB or BLOB parameter cannot be read or stored. The row
 * was stored with other contents than those of the program, and over a network
 * the program and all other sessions that use LOBs waited for ever.
 */
@ForSubject(ResultLob.class)
public class LobContentsTest extends WaitTestCase {

    /** LOBs over a network are sent in parts of this size */
    private static final int PART = 512 * 1024;

    private interface Setter {
        void set(PreparedStatement p) throws SQLException;
    }

    private static InputStream newStream(int length, boolean fails) {

        return new InputStream() {

            private int position;

            public int read() throws IOException {

                if (position < length) {
                    return 'a' + position++ % 26;
                }

                if (fails) {
                    throw new IOException("no contents");
                }

                return -1;
            }
        };
    }

    private static Reader newReader(int length, boolean fails) {

        InputStream in = newStream(length, fails);

        return new Reader() {

            public int read(char[] buffer, int offset, int count)
            throws IOException {

                int i = 0;

                // a short read is normal
                for (; i < count && i < 3000; i++) {
                    int c;

                    try {
                        c = in.read();
                    } catch (IOException e) {
                        if (i > 0) {
                            break;
                        }

                        throw e;
                    }

                    if (c < 0) {
                        break;
                    }

                    buffer[offset + i] = (char) c;
                }

                return i == 0 && count > 0 ? -1
                                           : i;
            }

            public void close() {}
        };
    }

    /** an object of another driver, its length can be wrong */
    private static <T> T newLob(Class<T> cls, long length, int realLength,
                                boolean fails) {

        return cls.cast(Proxy.newProxyInstance(cls.getClassLoader(),
                                               new Class<?>[]{ cls },
                                               (proxy, method, args) -> {
            switch (method.getName()) {

                case "length" :
                    return length;

                case "getBinaryStream" :
                    return newStream(realLength, fails);

                case "getCharacterStream" :
                    return newReader(realLength, fails);

                default :
                    throw new SQLException(method.getName());
            }
        }));
    }

    private Server server;
    private Server webServer;

    protected void setUp() throws Exception {
        open("MVLOCKS");
        s.execute("CREATE TABLE l(id INT GENERATED ALWAYS AS IDENTITY,"
                  + " c CLOB(10M), b BLOB(10M))");
    }

    protected void tearDown() throws Exception {

        if (server != null) {
            server.stop();
        }

        if (webServer != null) {
            webServer.stop();
        }

        start(s, "SHUTDOWN").getState(LIMIT);
    }

    /** the kinds of connections */
    private Connection connect(int i) throws Exception {

        switch (i) {

            case 0 :
                return connect();

            case 1 :
                if (server == null) {
                    server = startServer(db, false);
                }

                return connect(server);

            default :
                if (webServer == null) {
                    webServer = startServer(db, true);
                }

                return connect(webServer);
        }
    }

    /** the lengths of all values, checks their contents */
    private static List<Integer> getLengths(Statement s) throws SQLException {

        List<Integer> list = new ArrayList<>();

        try (ResultSet rs = s.executeQuery("SELECT c, b FROM l ORDER BY id")) {
            while (rs.next()) {
                byte[] bytes  = rs.getBytes(2);
                String string = rs.getString(1);
                int length = bytes != null ? bytes.length
                                           : string != null ? string.length()
                                                            : -1;

                for (int i = 0; i < length; i++) {
                    if ((bytes == null ? string.charAt(i)
                                       : bytes[i]) != 'a' + i % 26) {
                        fail("position " + i + " of " + length);
                    }
                }

                list.add(length);
            }
        }

        return list;
    }

    /**
     * Inserts a value alone and in a batch between two other rows.
     *
     * @param length the length that is stored, less than 0 for an error
     */
    private void insert(String name, Connection c, boolean isClob,
                        Setter setter, int length) throws Exception {

        for (boolean isBatch : new boolean[]{ false, true }) {
            List<Integer> expected = new ArrayList<>();
            String        message  = name + " batch " + isBatch;

            s.execute("DELETE FROM l");

            if (length >= 0) {
                expected.add(length);

                if (isBatch) {
                    expected.add(0, 5);
                    expected.add(-1);
                }
            }

            check(message, length < 0 ? "S1000"
                                      : "ok", start(() -> {
                try (PreparedStatement p = c.prepareStatement(isClob
                        ? "INSERT INTO l(c) VALUES (?)"
                        : "INSERT INTO l(b) VALUES (?)")) {
                    if (isBatch) {
                        if (isClob) {
                            p.setString(1, "abcde");
                        } else {
                            p.setBytes(1, "abcde".getBytes());
                        }

                        p.addBatch();
                    }

                    setter.set(p);

                    if (isBatch) {
                        p.addBatch();
                        p.setNull(1, isClob ? Types.CLOB
                                            : Types.BLOB);
                        p.addBatch();
                        p.executeBatch();
                    } else {
                        p.execute();
                    }
                }
            }));

            // the connection and the LOBs of other sessions can be used
            check(message, "ok", start(() -> {
                try (Statement q = c.createStatement()) {
                    assertEquals(message, expected, getLengths(q));
                }

                assertEquals(message, expected, getLengths(s));
            }));
        }
    }

    /** a stream or an object that throws an exception */
    private void testFailing(int kind) throws Exception {

        try (Connection c = connect(kind)) {
            for (int n : new int[]{ 0, 10, PART - 1, PART, PART + 1,
                                    2 * PART }) {
                String name = "kind " + kind + " length " + n;

                insert(name + " stream", c, false,
                       p -> p.setBinaryStream(1, newStream(n, true)), -1);
                insert(name + " stream with length", c, false,
                       p -> p.setBinaryStream(1, newStream(n, true), n + 9),
                       -1);
                insert(name + " reader", c, true,
                       p -> p.setCharacterStream(1, newReader(n, true)), -1);
                insert(name + " blob", c, false,
                       p -> p.setBlob(1, newLob(Blob.class, n + 9, n, true)),
                       -1);
                insert(name + " clob", c, true,
                       p -> p.setClob(1, newLob(Clob.class, n + 9, n, true)),
                       -1);
            }
        }
    }

    public void testFailing() throws Exception {
        testFailing(0);
    }

    public void testFailingOverNetwork() throws Exception {
        testFailing(1);
    }

    public void testFailingOverHttp() throws Exception {
        testFailing(2);
    }

    /** objects that return another length than that of their contents */
    private void testLengths(int kind) throws Exception {

        try (Connection c = connect(kind)) {
            for (int n : new int[]{ 0, 10, PART - 1, PART, PART + 1,
                                    2 * PART }) {
                String name = "kind " + kind + " length " + n;

                insert(name + " blob", c, false,
                       p -> p.setBlob(1, newLob(Blob.class, n, n, false)), n);
                insert(name + " clob", c, true,
                       p -> p.setClob(1, newLob(Clob.class, n, n, false)), n);
                insert(name + " shorter blob", c, false,
                       p -> p.setBlob(1, newLob(Blob.class, n + 9, n, false)),
                       n);
                insert(name + " shorter clob", c, true,
                       p -> p.setClob(1, newLob(Clob.class, n + 9, n, false)),
                       n);
                insert(name + " longer blob", c, false,
                       p -> p.setBlob(1, newLob(Blob.class, n, n + 9, false)),
                       n);
                insert(name + " longer clob", c, true,
                       p -> p.setClob(1, newLob(Clob.class, n, n + 9, false)),
                       n);
                insert(name + " stream", c, false,
                       p -> p.setBinaryStream(1, newStream(n, false)), n);
                insert(name + " reader", c, true,
                       p -> p.setCharacterStream(1, newReader(n, false)), n);
            }
        }
    }

    public void testLengths() throws Exception {
        testLengths(0);
    }

    public void testLengthsOverNetwork() throws Exception {
        testLengths(1);
    }

    public void testLengthsOverHttp() throws Exception {
        testLengths(2);
    }

    /** the contents of compressed LOBs are stored in another way */
    public void testCompressed() throws Exception {

        s.execute("SET FILES LOB COMPRESSED TRUE");
        testLengths(0);
        testLengths(1);
        testFailing(0);
        testFailing(1);
    }

    /** one of several parameters cannot be read */
    public void testSeveralParameters() throws Exception {

        for (int i = 0; i < 3; i++) {
            Connection c = connect(i);

            for (int failing = 1; failing <= 2; failing++) {
                boolean isFirst = failing == 1;

                s.execute("DELETE FROM l");

                PreparedStatement p = c.prepareStatement(
                    "INSERT INTO l(c, b) VALUES (?, ?)");

                p.setCharacterStream(1, newReader(PART + 5, isFirst));
                p.setBinaryStream(2, newStream(PART + 7, !isFirst));
                check("failing " + failing, "S1000", start(p));

                // a stream that was read must be set again
                check("not set " + failing, "S1000", start(p));
                assertEquals("[]", "" + getLengths(s));
                p.setString(1, "abc");
                p.setBytes(2, "ab".getBytes());
                check("both set", "ok", start(p));
                assertEquals("[2]", "" + getLengths(s));
                p.close();
            }

            // the program can use the transaction
            c.setAutoCommit(false);

            try (Statement q = c.createStatement();
                 PreparedStatement p = c.prepareStatement(
                     "UPDATE l SET c = ?")) {
                q.execute("INSERT INTO l(c) VALUES ('abcd')");
                p.setCharacterStream(1, newReader(3, true));
                check("transaction", "S1000", start(p));
                q.execute("INSERT INTO l(c) VALUES ('abcde')");
                c.commit();
                assertEquals("[2, 4, 5]", "" + getLengths(s));
            }

            c.close();
        }
    }

    /** a ResultSet is changed */
    public void testResultSet() throws Exception {

        for (int i = 0; i < 2; i++) {
            Connection c = connect(i);

            s.execute("DELETE FROM l");
            s.execute("INSERT INTO l(c) VALUES ('abc')");
            check("kind " + i, "ok", start(() -> {
                try (Statement q = c.createStatement(
                         ResultSet.TYPE_FORWARD_ONLY,
                         ResultSet.CONCUR_UPDATABLE);
                     ResultSet rs = q.executeQuery("SELECT * FROM l")) {
                    rs.next();
                    rs.updateCharacterStream(2, newReader(5, true));

                    try {
                        rs.updateRow();
                        fail();
                    } catch (SQLException e) {
                        assertEquals("S1000", e.getSQLState());
                    }
                }

                assertEquals("[3]", "" + getLengths(s));
            }));
            c.close();
        }
    }

    /** the disk is full */
    public void testStoreFails() throws Exception {

        LobManager manager = getSession(admin).database.lobManager;
        Field      field   = LobManager.class.getDeclaredField("lobStore");

        field.setAccessible(true);

        LobStore store = (LobStore) field.get(manager);
        LobStore fullStore = (LobStore) Proxy.newProxyInstance(
            LobStore.class.getClassLoader(), new Class<?>[]{ LobStore.class },
            (proxy, method, args) -> {
                if (method.getName().equals("setBlockBytes")) {
                    throw Error.error(ErrorCode.FILE_IO_ERROR, "full");
                }

                try {
                    return method.invoke(store, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });

        for (int i = 0; i < 3; i++) {
            Connection c = connect(i);

            for (int n : new int[]{ 10, 3 * PART }) {
                Setter[] setters = {
                    p -> p.setBytes(1, new byte[n]),
                    p -> p.setBinaryStream(1, newStream(n, false)),
                    p -> p.setBlob(1, newLob(Blob.class, n, n, false)),
                    p -> p.setString(1, new String(new char[n])),
                    p -> p.setCharacterStream(1, newReader(n, false)),
                    p -> p.setClob(1, newLob(Clob.class, n, n, false))
                };

                for (int j = 0; j < setters.length; j++) {
                    String name = "kind " + i + " length " + n + " value " + j;
                    boolean isClob = j > 2;

                    s.execute("DELETE FROM l");
                    field.set(manager, fullStore);

                    try (PreparedStatement p = c.prepareStatement(
                            "INSERT INTO l(" + (isClob ? "c"
                                                       : "b")
                            + ") VALUES (?)")) {
                        Setter setter = setters[j];

                        check(name, "S1000", start(() -> {
                            setter.set(p);
                            p.execute();
                        }));
                    } finally {
                        field.set(manager, store);
                    }

                    assertEquals(name, "0", get(s, "SELECT COUNT(*) FROM l"));
                    insert(name, c, isClob, p -> {
                        if (isClob) {
                            p.setString(1, "abc");
                        } else {
                            p.setBytes(1, "abc".getBytes());
                        }
                    }, 3);
                }
            }

            c.close();
        }
    }

    /** the contents cannot be stored in a read-only database */
    public void testReadOnlyDatabase() throws Exception {

        File   dir = Files.createTempDirectory("lobcontents").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            try (Connection c = DriverManager.getConnection(url, "SA", "");
                 Statement q = c.createStatement()) {
                q.execute("CREATE TABLE l(id INT, c CLOB(1M), b BLOB(1M))");
                q.execute("INSERT INTO l VALUES (1, 'abc', X'0102')");
                q.execute("SHUTDOWN");
            }

            try (FileWriter writer = new FileWriter(new File(dir,
                    "db.properties"), true)) {
                writer.write("\nreadonly=true\n");
            }

            Setter[] setters = {
                p -> p.setString(1, "abc"),
                p -> p.setCharacterStream(1, new StringReader("abc")),
                p -> p.setBytes(1, new byte[]{ 1, 2 }),
                p -> p.setBinaryStream(1, new ByteArrayInputStream(
                    new byte[]{ 1, 2 }))
            };

            try (Connection first = DriverManager.getConnection(url, "SA",
                                                                "")) {
                String   name    = getSession(first).database.getPath();
                Server[] servers = { new Server(),
                                     new org.hsqldb.server.WebServer() };

                for (int i = 0; i < 3; i++) {
                    String current = url;

                    if (i > 0) {
                        Server server = servers[i - 1];

                        try (java.net.ServerSocket socket =
                                new java.net.ServerSocket(0)) {
                            server.setPort(socket.getLocalPort());
                        }

                        server.setLogWriter(null);
                        server.setErrWriter(null);
                        server.setDatabaseName(0, "ro");
                        server.setDatabasePath(0, "file:" + name);
                        server.start();

                        current = "jdbc:hsqldb:" + (i == 1 ? "hsql"
                                                           : "http")
                                  + "://localhost:" + server.getPort()
                                  + "/ro";
                    }

                    for (int j = 0; j < setters.length; j++) {
                        String message = "kind " + i + " value " + j;
                        Setter setter  = setters[j];
                        Connection c = DriverManager.getConnection(current,
                            "SA", "");
                        PreparedStatement p = c.prepareStatement(
                            "SELECT id FROM l WHERE " + (j < 2 ? "c"
                                                               : "b")
                            + " = ?");

                        check(message, "S1000", start(() -> {
                            setter.set(p);
                            p.execute();
                        }));
                        check(message, "ok", start(() -> {
                            assertEquals("1 abc",
                                         get(c.createStatement(),
                                             "SELECT id, c FROM l"));
                            c.close();
                        }));
                    }
                }

                for (Server server : servers) {
                    server.stop();
                }

                first.createStatement().execute("SHUTDOWN");
            }
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }
}
