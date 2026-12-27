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

import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.Arrays;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.BinaryType;

/**
 * A program can change the array of bytes that it got from the database. This
 * does not change the row, an index or a constant of the statement.
 */
@ForSubject(BinaryType.class)
public class ReturnedBytesTest extends WaitTestCase {

    private static final String[] TYPES = {
        "BINARY(4)", "VARBINARY(9)", "BIT(32)", "BIT VARYING(60)", "BLOB"
    };
    private static final int WAYS = 7;
    private static final byte[] shared = { 1, 2, 3, 4 };

    /** Used as a function, changes its argument. */
    public static int clear(byte[] bytes) {
        int first = bytes[0];

        Arrays.fill(bytes, (byte) 0);

        return first;
    }

    /** Used as a function, the array is changed by the next call. */
    public static byte[] getNext() {
        shared[0]++;

        return shared;
    }

    /** Changes the bytes read in all ways. */
    private static void change(ResultSet r, int way, int column,
                               String message) throws SQLException {
        Object o;

        switch (way) {
            case 0 :
                o = r.getBytes(column);
                break;

            case 1 :
                o = r.getObject(column);
                break;

            case 2 :
                o = r.getObject(column, byte[].class);
                break;

            case 3 :
                o = r.getBytes(r.getMetaData().getColumnLabel(column));
                break;

            case 4 :
                try {
                    o = r.getBlob(column);
                } catch (SQLException e) {

                    // not for BIT
                    assertEquals(message, "42561", e.getSQLState());

                    return;
                }

                break;

            case 5 :
                o = ((Object[]) r.getArray(column + 1).getArray())[0];
                break;

            default :
                o = ((Object[]) r.getArray(column + 1).getArray(1, 1))[0];
        }

        if (o instanceof Blob) {
            if (o.getClass().getSimpleName().equals("JDBCBlob")) {
                try {
                    ((Blob) o).setBytes(1, new byte[]{ 9, 9, 9, 9 });
                } catch (SQLException e) {}
            }

            return;
        }

        if (o instanceof byte[]) {
            byte[] bytes = (byte[]) o;

            assertEquals(message, 4, bytes.length);
            Arrays.fill(bytes, (byte) 9);
        }
    }

    private void checkAll(Connection c) throws SQLException {
        for (String kind : new String[]{ "MEMORY", "CACHED", "TEMP" }) {
            for (String type : TYPES) {
                check(c, kind, type);
            }
        }
    }

    private void check(Connection c, String kind,
                       String type) throws SQLException {
        boolean isBlob = type.equals("BLOB");
        boolean isBit = type.startsWith("BIT");

        try (Statement q = c.createStatement()) {
            q.execute("CREATE " + kind + " TABLE a(id INT PRIMARY KEY, a "
                      + type + ", r " + (isBlob ? "BINARY(4)" : type)
                      + " ARRAY)" + (kind.equals("TEMP")
                                     ? " ON COMMIT PRESERVE ROWS"
                                     : ""));

            if (!isBlob) {
                q.execute("CREATE INDEX xa ON a(a)");
            }

            for (int i = 1; i < 6; i++) {
                String value = isBit
                               ? "CAST(X'0" + i + "020304' AS " + type + ")"
                               : "X'0" + i + "020304'";

                q.execute("INSERT INTO a VALUES (" + i + ", " + value
                          + ", ARRAY[" + value + "])");
            }

            String rows = "SELECT id, CAST(a AS VARBINARY(9)),"
                          + " CAST(r[1] AS VARBINARY(9)) FROM a ORDER BY id";
            String expected = get(q, rows);

            assertTrue(expected, expected.startsWith("1 01020304 01020304"));

            for (int way = 0; way < WAYS; way++) {
                String message = kind + " " + type + " " + way;

                try (PreparedStatement p = c.prepareStatement(
                        "SELECT a, r FROM a");
                        ResultSet r = p.executeQuery()) {
                    while (r.next()) {
                        change(r, way, 1, message);

                        // the row of the result
                        assertEquals(message, 4, r.getBytes(1)[3]);
                    }
                }

                assertEquals(message, expected, get(q, rows));

                if (!isBlob) {
                    assertEquals(message, "3", get(q, "SELECT id FROM a WHERE"
                        + " a = CAST(X'03020304' AS " + type + ")"));
                }
            }

            q.execute("DROP TABLE a");
        }
    }

    private void checkConstants(Connection c) throws SQLException {
        for (String type : TYPES) {
            if (type.equals("BLOB")) {
                continue;
            }

            try (PreparedStatement p = c.prepareStatement(
                    "SELECT CAST(X'01020304' AS " + type + "), ARRAY[CAST("
                    + "X'01020304' AS " + type + ")], CAST(? AS " + type
                    + ") FROM (VALUES (1))")) {
                for (int way = 0; way < WAYS; way++) {
                    for (int i = 0; i < 2; i++) {
                        p.setBytes(1, new byte[]{ 1, 2, 3, 4 });

                        try (ResultSet r = p.executeQuery()) {
                            r.next();
                            assertEquals(type + way, "[1, 2, 3, 4]",
                                         Arrays.toString(r.getBytes(1)));
                            assertEquals(type + way, "[1, 2, 3, 4]",
                                         Arrays.toString(r.getBytes(3)));
                            change(r, way, 1, type + way);
                        }
                    }
                }
            }
        }
    }

    public void testEmbedded() throws Exception {
        open("LOCKS");
        checkAll(admin);
        checkConstants(admin);
    }

    public void testServer() throws Exception {
        open("LOCKS");

        Server server = startServer(db, false);

        try (Connection c = connect(server)) {
            checkAll(c);
            checkConstants(c);
        } finally {
            server.stop();
        }
    }

    public void testRoutines() throws Exception {
        open("LOCKS");
        allowMethods(getClass(), true);

        try {
            s.execute("CREATE TABLE a(id INT, a VARBINARY(9))");
            s.execute("INSERT INTO a VALUES (1, X'01020304'),"
                      + " (2, X'05020304')");
            s.execute("CREATE FUNCTION clr(a VARBINARY(9)) RETURNS INT NO SQL"
                      + " LANGUAGE JAVA EXTERNAL NAME 'CLASSPATH:"
                      + getClass().getName() + ".clear'");
            s.execute("CREATE FUNCTION nxt() RETURNS VARBINARY(9) NO SQL"
                      + " LANGUAGE JAVA EXTERNAL NAME 'CLASSPATH:"
                      + getClass().getName() + ".getNext'");
            assertEquals("1 5", get(s, "SELECT clr(a) FROM a ORDER BY id"));
            assertEquals("01020304 05020304",
                         get(s, "SELECT a FROM a ORDER BY id"));

            // the values returned by a function
            for (int i = 0; i < 3; i++) {
                s.execute("INSERT INTO a VALUES (" + (10 + i) + ", nxt())");
            }

            assertEquals("02020304 03020304 04020304",
                         get(s, "SELECT a FROM a WHERE id > 2 ORDER BY id"));

            s.execute("CREATE PROCEDURE p(IN i INT, OUT b VARBINARY(9), OUT c"
                      + " BIT(32), OUT u UUID) READS SQL DATA BEGIN ATOMIC"
                      + " SET b = (SELECT a FROM a WHERE id = i); SET c ="
                      + " CAST(X'01020304' AS BIT(32)); END");

            try (CallableStatement p = admin.prepareCall(
                    "{call p(?, ?, ?, ?)}")) {
                p.registerOutParameter(2, Types.VARBINARY);
                p.registerOutParameter(3, Types.BIT);
                p.registerOutParameter(4, Types.OTHER);
                p.setInt(1, 2);

                for (int i = 0; i < 2; i++) {
                    p.execute();

                    for (int j = 0; j < 4; j++) {
                        byte[] b = j % 2 == 0
                                   ? p.getBytes(2)
                                   : (byte[]) p.getObject(2);
                        byte[] c = p.getBytes(3);

                        assertEquals("[5, 2, 3, 4]", Arrays.toString(b));
                        assertEquals("[1, 2, 3, 4]", Arrays.toString(c));
                        Arrays.fill(b, (byte) 9);
                        Arrays.fill(c, (byte) 9);
                    }
                }
            }

            assertEquals("01020304 05020304",
                         get(s, "SELECT a FROM a WHERE id < 3 ORDER BY id"));
        } finally {
            allowMethods(getClass(), false);
        }
    }
}
