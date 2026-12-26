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


package org.hsqldb.types;

import java.net.BindException;
import java.net.ServerSocket;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import org.hsqldb.server.Server;
import org.hsqldb.server.ServerConstants;

import junit.framework.TestCase;

/**
 * Functions of character and binary values give the same results for CLOB and
 * BLOB as for VARCHAR and VARBINARY.
 */
public class LobFunctionsTest extends TestCase {

    private static final String URL = "jdbc:hsqldb:mem:lobfunctions";

    private Connection connection;
    private Statement  statement;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        open(URL);
    }

    protected void tearDown() throws Exception {
        statement.execute("SHUTDOWN");
        connection.close();
    }

    private void open(String url) throws Exception {
        connect(url);
        createTable();
    }

    private void connect(String url) throws Exception {
        connection = DriverManager.getConnection(url, "SA", "");
        statement  = connection.createStatement();
    }

    private void createTable() throws Exception {

        statement.execute(
            "CREATE TABLE T(ID INT PRIMARY KEY, V VARCHAR(100), C CLOB, "
            + "X VARBINARY(100), B BLOB)");
        statement.execute(
            "INSERT INTO T VALUES "
            + "(1, 'some long text text', 'some long text text', "
            + "X'0102030405030405', X'0102030405030405'), "
            + "(2, 'text', 'text', X'03', X'03'), "
            + "(3, '', '', X'', X''), (4, NULL, NULL, NULL, NULL)");
    }

    public void testCharacterFunctions() throws Exception {

        String[] functions = {
            "POSITION('text' IN %s)", "POSITION('nothing' IN %s)",
            "POSITION('' IN %s)", "POSITION(%s IN 'some long text text or')",
            "POSITION(V IN %s)", "POSITION(C IN %s)", "LOCATE('text', %s)",
            "LOCATE('text', %s, 12)", "LOCATE('text', %s, 17)",
            "INSTR(%s, 'text')", "REPLACE(%s, 'text', 'word')",
            "REPLACE('a text here', %s, 'word')",
            "REPLACE('a text here', 'text', %s)",
            "REGEXP_MATCHES(%s, '.*long.*')", "REGEXP_REPLACE(%s, 't.', '-')",
            "REGEXP_REPLACE('a text here', 't.', %s)",
            "REGEXP_SUBSTRING(%s, 't.x')", "REGEXP_COUNT(%s, 'te')",
            "REGEXP_INSTR(%s, 'te')", "OVERLAY(%s PLACING 'xx' FROM 2 FOR 3)",
            "OVERLAY(%s PLACING 'xx' FROM 2)",
            "OVERLAY('some value' PLACING %s FROM 3)",
            "OVERLAY(%s PLACING V FROM 3 FOR 1)",
            "OVERLAY(%s PLACING C FROM 3 FOR 1)",
            "SUBSTRING(%s FROM 6 FOR 4)", "UPPER(%s)", "TRIM(%s)",
            "%s || 'end'", "LEFT(%s, 4)", "RIGHT(%s, 4)"
        };

        for (String function : functions) {
            String expected = characters(function, "V");

            assertEquals(function, expected, characters(function, "C"));
        }

        assertEquals("some long word word|word||null|",
                     characters("REPLACE(%s, 'text', 'word')", "C"));
        assertEquals("11|1|0|null|", characters("POSITION('text' IN %s)", "C"));
    }

    public void testBinaryFunctions() throws Exception {

        String[] functions = {
            "SUBSTRING(%s FROM 2 FOR 2)", "SUBSTRING(%s FROM 2)",
            "SUBSTRING(%s FROM 1 FOR 2)", "SUBSTRING(%s FROM 20)",
            "%s || X'FF'", "TRIM(X'01' FROM %s)",
            "OVERLAY(%s PLACING X'AABB' FROM 2 FOR 1)",
            "OVERLAY(%s PLACING X'AABB' FROM 2)",
            "OVERLAY(X'0A0B0C0D' PLACING %s FROM 2)",
            "OVERLAY(%s PLACING X FROM 2 FOR 1)",
            "OVERLAY(%s PLACING B FROM 2 FOR 1)"
        };

        for (String function : functions) {
            assertEquals(function, bytes(function, "X"), bytes(function, "B"));
        }

        functions = new String[] {
            "POSITION(X'03' IN %s)", "POSITION(X'0304' IN %s)",
            "POSITION(X'09' IN %s)", "POSITION(X IN %s)", "POSITION(B IN %s)",
            "POSITION(%s IN X'0001020304050304050607')", "OCTET_LENGTH(%s)"
        };

        for (String function : functions) {
            assertEquals(function, characters(function, "X"),
                         characters(function, "B"));
        }

        assertEquals("[2, 3]|[]|[]|null|",
                     bytes("SUBSTRING(%s FROM 2 FOR 2)", "B"));
        assertEquals("[1, -86, -69, 3, 4, 5, 3, 4, 5]|[3, -86, -69]"
                     + "|[-86, -69]|null|",
                     bytes("OVERLAY(%s PLACING X'AABB' FROM 2 FOR 1)", "B"));
    }

    public void testJdbcPosition() throws Exception {
        checkJdbcPosition();
    }

    public void testJdbcPositionWithServer() throws Exception {

        Server server = startServer();

        tearDown();

        try {
            open("jdbc:hsqldb:hsql://localhost:" + server.getPort() + "/lobs");
            checkJdbcPosition();
            tearDown();
        } finally {
            server.shutdown();
            open(URL);
        }
    }

    /**
     * Another program can take the free port before the server does.
     */
    private static Server startServer() throws Exception {

        Server server = null;

        for (int i = 0; i < 20; i++) {
            server = new Server();

            try (ServerSocket socket = new ServerSocket(0)) {
                server.setPort(socket.getLocalPort());
            }

            server.setLogWriter(null);
            server.setErrWriter(null);
            server.setDatabaseName(0, "lobs");
            server.setDatabasePath(0, "mem:lobfunctionsserver");
            server.start();

            if (!(server.getServerError() instanceof BindException)) {
                break;
            }
        }

        assertEquals(String.valueOf(server.getServerError()),
                     ServerConstants.SERVER_STATE_ONLINE, server.getState());

        return server;
    }

    private void checkJdbcPosition() throws Exception {

        try (ResultSet rs = statement.executeQuery(
                "SELECT C, B FROM T ORDER BY ID")) {
            assertTrue(rs.next());

            Clob clob = rs.getClob(1);
            Blob blob = rs.getBlob(2);

            assertTrue(rs.next());

            assertEquals(11, clob.position("text", 1));
            assertEquals(11, clob.position("text", 11));
            assertEquals(16, clob.position("text", 12));
            assertEquals(-1, clob.position("text", 17));
            assertEquals(-1, clob.position("text", 100));
            assertEquals(16, clob.position(rs.getClob(1), 12));
            assertEquals(1, clob.position(clob, 1));
            assertEquals(-1, clob.position(clob, 2));

            byte[] pattern = { 3, 4 };

            assertEquals(3, blob.position(pattern, 1));
            assertEquals(6, blob.position(pattern, 4));
            assertEquals(-1, blob.position(pattern, 7));
            assertEquals(6, blob.position(rs.getBlob(2), 4));
            assertEquals(1, blob.position(blob, 1));
            assertEquals(-1, blob.position(blob, 2));
        }
    }

    public void testLongValues() throws Exception {
        checkLongValues();
    }

    /**
     * Compressed LOBs are written only from the beginning to the end.
     */
    public void testCompressedLobs() throws Exception {

        // the setting can be changed only while there are no LOBs
        tearDown();
        connect(URL);
        statement.execute("SET FILES LOB COMPRESSED TRUE");
        createTable();
        testCharacterFunctions();
        testBinaryFunctions();
        testCasts();
        testJdbcPosition();
        checkLongValues();
    }

    public void testCasts() throws Exception {

        assertEquals("some|text||null|", characters("CAST(%s AS CLOB(4))", "C"));
        assertEquals("[1, 2, 3]|[3]|[]|null|",
                     bytes("CAST(%s AS BLOB(3))", "B"));
    }

    /**
     * Patterns at all places around the ends of the parts that are read at once
     */
    private void checkLongValues() throws Exception {

        int    length = 300000;
        byte[] bytes  = new byte[length];

        Arrays.fill(bytes, (byte) 7);

        char[] chars = new char[length];

        Arrays.fill(chars, 'e');

        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO T(ID, C, B) VALUES (10, ?, ?)")) {
            int[] positions = {
                16382, 32766, 65534, 131070, 262142
            };

            for (int position : positions) {
                "text".getChars(0, 4, chars, position);
                bytes[position]     = 8;
                bytes[position + 1] = 9;
                bytes[position + 2] = 10;
                bytes[position + 3] = 11;
            }

            ps.setString(1, new String(chars));
            ps.setBytes(2, bytes);
            ps.execute();

            byte[] pattern = { 8, 9, 10, 11 };

            try (ResultSet rs = statement.executeQuery(
                    "SELECT C, B FROM T WHERE ID = 10")) {
                assertTrue(rs.next());

                Clob clob  = rs.getClob(1);
                Blob blob  = rs.getBlob(2);
                long start = 1;

                for (int position : positions) {
                    assertEquals(position + 1, clob.position("text", start));
                    assertEquals(position + 1, blob.position(pattern, start));

                    start = position + 2;
                }

                assertEquals(-1, clob.position("text", start));
                assertEquals(-1, blob.position(pattern, start));

                // a pattern that is longer than the parts
                String longText = new String(chars, 5, 200000);
                byte[] longBytes = Arrays.copyOfRange(bytes, 5, 200005);

                assertEquals(6, clob.position(longText, 1));
                assertEquals(6, blob.position(longBytes, 1));
                assertEquals(-1, clob.position(longText, 7));
                assertEquals(-1, blob.position(longBytes, 7));
            }
        }

        // compressed LOBs have parts of 512 KB
        try (ResultSet rs = statement.executeQuery(
                "SELECT CAST(B || B || B AS BLOB(700000)), "
                + "CAST(C || C AS CLOB(500000)) FROM T WHERE ID = 10")) {
            assertTrue(rs.next());

            byte[] expected = new byte[3 * length];

            for (int i = 0; i < 3; i++) {
                System.arraycopy(bytes, 0, expected, i * length, length);
            }

            assertTrue(Arrays.equals(Arrays.copyOf(expected, 700000),
                                     rs.getBytes(1)));

            String text = new String(chars);

            assertEquals((text + text).substring(0, 500000), rs.getString(2));
        }

        try (ResultSet rs = statement.executeQuery(
                "SELECT SUBSTRING(B FROM 16380 FOR 200000), "
                + "OVERLAY(B PLACING B FROM 11 FOR 299980), "
                + "REPLACE(C, 'text', 'word') FROM T WHERE ID = 10")) {
            assertTrue(rs.next());
            assertTrue(Arrays.equals(
                Arrays.copyOfRange(bytes, 16379, 216379), rs.getBytes(1)));

            byte[] expected = new byte[10 + length + 10];

            System.arraycopy(bytes, 0, expected, 0, 10);
            System.arraycopy(bytes, 0, expected, 10, length);
            System.arraycopy(bytes, length - 10, expected, 10 + length, 10);
            assertTrue(Arrays.equals(expected, rs.getBytes(2)));
            assertEquals(new String(chars).replace("text", "word"),
                         rs.getString(3));
        }
    }

    private String characters(String function,
                              String column) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = query(function, column)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append('|');
            }
        }

        return sb.toString();
    }

    private String bytes(String function, String column) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = query(function, column)) {
            while (rs.next()) {
                sb.append(Arrays.toString(rs.getBytes(1))).append('|');
            }
        }

        return sb.toString();
    }

    private ResultSet query(String function,
                            String column) throws SQLException {
        return statement.executeQuery("SELECT "
                                      + function.replace("%s", column)
                                      + " FROM T WHERE ID < 5 ORDER BY ID");
    }
}
