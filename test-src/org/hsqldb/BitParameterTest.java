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
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.BitType;

/**
 * All bits of the bytes given as a parameter are used.
 */
@ForSubject(BitType.class)
public class BitParameterTest extends WaitTestCase {

    private static final String URL   = "jdbc:hsqldb:mem:bitparameter";
    private static final int    LIMIT = 40;

    /** Used as a function. */
    public static byte[] getBytes(int length) {
        byte[] bytes = new byte[length];

        Arrays.fill(bytes, (byte) 0xa5);

        return bytes;
    }

    private static String toBits(byte[] bytes, int length) {
        StringBuilder sb = new StringBuilder();

        for (byte b : bytes) {
            for (int i = 7; i >= 0; i--) {
                sb.append((b >> i) & 1);
            }
        }

        while (sb.length() < length) {
            sb.append('0');
        }

        return sb.toString();
    }

    private static byte[][] getValues() {
        byte[][] values = new byte[40][];

        for (int i = 0; i < values.length; i++) {
            values[i] = new byte[i % 6];

            for (int j = 0; j < values[i].length; j++) {
                values[i][j] = (byte) (i * 37 + j * 91);
            }
        }

        return values;
    }

    /** Sets the bytes in each way that JDBC has. */
    private void checkTypes(Connection c) throws SQLException {
        Statement s = c.createStatement();

        for (int length = 1; length <= LIMIT; length += length < 17 ? 1 : 7) {
            s.execute("CREATE TABLE t(id INT PRIMARY KEY, v BIT VARYING("
                      + length + "), f BIT(" + length + "))");

            int id = 0;

            for (byte[] value : getValues()) {
                byte[] original = value.clone();
                String bits     = toBits(value, 0);
                String fixed    = toBits(value, length);

                // the bits after the length must be zero in the last byte
                boolean isValid = bits.length() < length + 8
                                  && fixed.indexOf('1', length) < 0;

                if (bits.length() > length) {
                    bits = bits.substring(0, length);
                }

                fixed = fixed.substring(0, length);

                for (int way = 0; way < 4; way++) {
                    String message = length + " " + toBits(value, 0) + " "
                                     + way;

                    id++;

                    try {
                        set(c, id, way, value);
                    } catch (SQLException e) {
                        assertFalse(message, isValid);
                        assertEquals(message, "22001", e.getSQLState());

                        continue;
                    }

                    assertTrue(message, isValid);
                    assertTrue(message, Arrays.equals(original, value));

                    try (ResultSet r = s.executeQuery("SELECT v, f,"
                            + " BIT_LENGTH(v), CAST(v AS VARCHAR(100)),"
                            + " CAST(f AS VARCHAR(100)), v = B'" + bits
                            + "', f = B'" + fixed + "' FROM t WHERE id = "
                            + id)) {
                        r.next();
                        assertEquals(message, bits.length(), r.getInt(3));
                        assertEquals(message, bits, r.getString(4));
                        assertEquals(message, fixed, r.getString(5));
                        assertTrue(message, r.getBoolean(6));
                        assertTrue(message, r.getBoolean(7));

                        // the returned bytes give the same value
                        byte[] v = r.getBytes(1);
                        byte[] f = r.getBytes(2);

                        assertEquals(message, (bits.length() + 7) / 8,
                                     v.length);
                        assertEquals(message, (length + 7) / 8, f.length);
                        assertEquals(message, fixed,
                                     toBits(f, 0).substring(0, length));
                        set(c, ++id, 0, f);
                        assertEquals(message, fixed + " " + fixed,
                                     get(s, "SELECT CAST(v AS VARCHAR(100)),"
                                         + " CAST(f AS VARCHAR(100)) FROM t"
                                         + " WHERE id = " + id));
                    }
                }
            }

            s.execute("DROP TABLE t");
        }

        checkExpressions(c);
        s.close();
    }

    private static void set(Connection c, int id, int way,
                            byte[] value) throws SQLException {
        switch (way) {
            case 0 :
            case 1 :
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO t VALUES (?, ?, ?)")) {
                    p.setInt(1, id);

                    for (int i = 2; i < 4; i++) {
                        if (way == 0) {
                            p.setBytes(i, value);
                        } else {
                            p.setObject(i, value);
                        }
                    }

                    p.executeUpdate();
                }

                break;

            case 2 :
                try (PreparedStatement p = c.prepareStatement(
                        "MERGE INTO t USING (VALUES (?)) AS x(id) ON t.id"
                        + " = x.id WHEN NOT MATCHED THEN INSERT VALUES"
                        + " (x.id, ?, ?)")) {
                    p.setInt(1, id);
                    p.setBytes(2, value);
                    p.setBytes(3, value);
                    p.executeUpdate();
                }

                break;

            default :
                try (Statement s = c.createStatement(
                        ResultSet.TYPE_SCROLL_SENSITIVE,
                        ResultSet.CONCUR_UPDATABLE);
                        ResultSet r = s.executeQuery("SELECT * FROM t")) {
                    r.moveToInsertRow();
                    r.updateInt(1, id);
                    r.updateBytes(2, value);
                    r.updateObject(3, value);
                    r.insertRow();
                }
        }
    }

    private void checkExpressions(Connection c) throws SQLException {
        byte[] x = { (byte) 0xff, 0x0f };

        try (PreparedStatement p = c.prepareStatement(
                "SELECT BIT_LENGTH(?), CAST(B'101' || ? AS VARCHAR(100)),"
                + " CAST(? || X'01' AS VARCHAR(100)),"
                + " CAST(? || B'' AS VARCHAR(100)),"
                + " BITAND(B'1010101010101010', ?), B'1111111100001111' = ?,"
                + " B'1111111100001110' = ?, B'11' = ?, B'11' < ?"
                + " FROM (VALUES (1))")) {
            for (int i = 1; i < 10; i++) {
                p.setBytes(i, x);
            }

            try (ResultSet r = p.executeQuery()) {
                r.next();
                assertEquals(16, r.getInt(1));
                assertEquals("1011111111100001111", r.getString(2));
                assertEquals("ff0f01", r.getString(3));
                assertEquals("1111111100001111", r.getString(4));
                assertEquals("1010101000001010", r.getString(5));
                assertTrue(r.getBoolean(6));
                assertFalse(r.getBoolean(7));

                // a longer value is not an error
                assertFalse(r.getBoolean(8));
                assertTrue(r.getBoolean(9));
            }
        }
    }

    public void testEmbedded() throws Exception {
        try (Connection c = DriverManager.getConnection(URL, "SA", "")) {
            checkTypes(c);
            c.createStatement().execute("SHUTDOWN");
        }
    }

    public void testServer() throws Exception {
        open("LOCKS");
        s.execute("DROP TABLE t");

        Server server = startServer(db, false);

        try (Connection c = connect(server)) {
            checkTypes(c);
        } finally {
            server.stop();
        }
    }

    public void testFunction() throws Exception {
        try (Connection c = DriverManager.getConnection(URL, "SA", "")) {
            Statement s = c.createStatement();

            allowMethods(getClass(), true);

            try {
                s.execute("CREATE FUNCTION f(i INT) RETURNS BIT VARYING(30)"
                          + " NO SQL LANGUAGE JAVA EXTERNAL NAME"
                          + " 'CLASSPATH:" + getClass().getName()
                          + ".getBytes'");
                assertEquals("16", get(s, "SELECT BIT_LENGTH(f(2)) FROM"
                                       + " (VALUES (1))"));
                assertEquals("1010010110100101",
                             get(s, "SELECT CAST(f(2) AS VARCHAR(30)) FROM"
                                 + " (VALUES (1))"));
                assertEquals("0", get(s, "SELECT BIT_LENGTH(f(0)) FROM"
                                      + " (VALUES (1))"));
            } finally {
                allowMethods(getClass(), false);
            }

            s.execute("SHUTDOWN");
        }
    }
}
