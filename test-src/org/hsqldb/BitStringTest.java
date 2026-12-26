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

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.BitType;

/**
 * The functions for parts of BIT strings, and of BINARY(n) and UUID values.
 */
@ForSubject(BitType.class)
public class BitStringTest extends TestCase {

    private static final String[] values = {
        "", "0", "1", "00", "01", "10110", "0010110", "00000000", "11111111",
        "101101110", "0000000001", "1000000000000000",
        "00110000000000001", "010110111011110111110"
    };
    private static final long[] numbers = {
        Long.MIN_VALUE, -5, -1, 0, 1, 2, 3, 7, 8, 9, 10, 16, 17, 21, 22, 40,
        4294967298L, Long.MAX_VALUE
    };
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    public void testSubstring() throws Exception {

        createTable();

        ResultSet rs = st.executeQuery("SELECT s, n.a, SUBSTRING(b FROM n.a) "
                                       + "FROM t, n");

        while (rs.next()) {
            String s = rs.getString(1);
            long   a = rs.getLong(2);

            assertEquals(s + " " + a, substring(s, a, Long.MAX_VALUE),
                         rs.getString(3));
        }

        rs = st.executeQuery("SELECT s, n.a, m.a, SUBSTRING(b FROM n.a FOR "
                             + "m.a) FROM t, n, n m WHERE m.a >= 0");

        while (rs.next()) {
            String s = rs.getString(1);
            long   a = rs.getLong(2);
            long   l = rs.getLong(3);
            long   e = a > 0 && l > Long.MAX_VALUE - a ? Long.MAX_VALUE
                                                       : a + l;

            assertEquals(s + " " + a + ", " + l, substring(s, a, e),
                         rs.getString(4));
        }

        assertError("22011", "VALUES (SUBSTRING(B'101' FROM 1 FOR -1))");
        assertError("22011", "SELECT SUBSTRING(b FROM 3 FOR -2) FROM t");
    }

    public void testOverlay() throws Exception {

        createTable();

        for (String other : new String[] { "", "0", "11", "010011010" }) {
            ResultSet rs = st.executeQuery("SELECT s, n.a, m.a, "
                + "OVERLAY(b PLACING B'" + other + "' FROM n.a FOR m.a), "
                + "OVERLAY(b PLACING B'" + other + "' FROM n.a) "
                + "FROM t, n, n m WHERE n.a > 0 AND m.a >= 0");

            while (rs.next()) {
                String s    = rs.getString(1);
                long   a    = rs.getLong(2);
                long   l    = rs.getLong(3);
                String head = substring(s, 1, a) + other;

                assertEquals(s + " " + a + ", " + l + ", " + other,
                             head + (a > 100 || l > 100 ? ""
                                 : substring(s, a + l, Long.MAX_VALUE)),
                             rs.getString(4));
                assertEquals(s + " " + a + ", " + other,
                             head + (a > 100 ? "" : substring(s,
                                 a + other.length(), Long.MAX_VALUE)),
                             rs.getString(5));
            }
        }

        assertError("22011", "SELECT OVERLAY(b PLACING B'1' FROM 0) FROM t");
        assertError("42563", "SELECT OVERLAY(b PLACING X'01' FROM 1) FROM t");
        assertError("42563",
                    "VALUES (OVERLAY(X'0102' PLACING B'1' FROM 1))");
    }

    public void testTrim() throws Exception {

        createTable();

        ResultSet rs = st.executeQuery(
            "SELECT s, TRIM(b), TRIM(LEADING FROM b), TRIM(TRAILING FROM b), "
            + "TRIM(B'0' FROM b), TRIM(BOTH B'1' FROM b), "
            + "TRIM(LEADING B'1' FROM b), TRIM(TRAILING B'1' FROM b) FROM t");
        int count = 0;

        while (rs.next()) {
            String s = rs.getString(1);

            assertEquals(s, s.replaceAll("^0+|0+$", ""), rs.getString(2));
            assertEquals(s, s.replaceAll("^0+", ""), rs.getString(3));
            assertEquals(s, s.replaceAll("0+$", ""), rs.getString(4));
            assertEquals(s, rs.getString(2), rs.getString(5));
            assertEquals(s, s.replaceAll("^1+|1+$", ""), rs.getString(6));
            assertEquals(s, s.replaceAll("^1+", ""), rs.getString(7));
            assertEquals(s, s.replaceAll("1+$", ""), rs.getString(8));

            count++;
        }

        assertEquals(values.length, count);
        assertError("22027", "VALUES (TRIM(B'00' FROM B'101'))");
        assertError("22027", "VALUES (TRIM(B'' FROM B'101'))");
        assertError("42563", "VALUES (TRIM(X'00' FROM B'101'))");
        assertError("42563", "VALUES (TRIM(B'0' FROM X'0001'))");
    }

    public void testNull() throws Exception {

        assertNull(get("SUBSTRING(CAST(NULL AS BIT(3)) FROM 1)"));
        assertNull(get("SUBSTRING(B'101' FROM CAST(NULL AS INT))"));
        assertNull(get("SUBSTRING(B'101' FROM 1 FOR CAST(NULL AS INT))"));
        assertNull(get("TRIM(CAST(NULL AS BIT(3)))"));
        assertNull(get("TRIM(CAST(NULL AS BIT(1)) FROM B'101')"));
        assertNull(get("OVERLAY(B'101' PLACING CAST(NULL AS BIT(3)) "
                       + "FROM 1)"));
        assertNull(get("OVERLAY(CAST(NULL AS BIT(3)) PLACING B'101' "
                       + "FROM 1)"));
        assertNull(get("TRIM(CAST(NULL AS UUID))"));
        assertNull(get("SUBSTRING(CAST(NULL AS UUID) FROM 1)"));
    }

    /** a part of a UUID is a binary string with fewer bytes */
    public void testUuid() throws Exception {

        String uuid = "CAST('00004567-89ab-cdef-0123-456789abcd00' AS UUID)";

        assertEquals("456789abcdef0123456789abcd00",
                     get("SUBSTRING(" + uuid + " FROM 3)"));
        assertEquals("4567", get("SUBSTRING(" + uuid + " FROM 3 FOR 2)"));
        assertEquals("0000", get("SUBSTRING(" + uuid + " FROM 0 FOR 3)"));
        assertEquals("00", get("SUBSTRING(" + uuid + " FROM 16 FOR 5)"));
        assertEquals("", get("SUBSTRING(" + uuid + " FROM 17)"));
        assertEquals("", get("SUBSTRING(" + uuid + " FROM 4294967299)"));
        assertEquals("456789abcdef0123456789abcd",
                     get("TRIM(" + uuid + ")"));
        assertEquals("00ff89abcdef0123456789abcd00",
                     get("SUBSTRING(OVERLAY(" + uuid
                         + " PLACING X'ff' FROM 3 FOR 2) FROM 2)"));
        assertEquals("3", get("POSITION(X'4567' IN " + uuid + ")"));
        assertError("22011", "VALUES (SUBSTRING(" + uuid + " FROM 1 FOR "
                    + "-1))");

        st.execute("CREATE TABLE u (id UUID, a VARBINARY(4) GENERATED ALWAYS "
                   + "AS (SUBSTRING(id FROM 1 FOR 4)))");
        st.execute("INSERT INTO u (id) VALUES (" + uuid + ")");

        PreparedStatement ps = connection.prepareStatement(
            "SELECT SUBSTRING(id FROM 3 FOR 2), a FROM u "
            + "WHERE SUBSTRING(id FROM 3 FOR 2) = ?");

        ps.setBytes(1, new byte[] { 0x45, 0x67 });

        ResultSet rs = ps.executeQuery();

        assertTrue(rs.next());
        assertEquals(2, rs.getBytes(1).length);
        assertEquals(4, rs.getBytes(2).length);
        assertEquals(2, ((byte[]) rs.getObject(1)).length);
    }

    /** the parts are not filled up to the length of the type */
    public void testTypes() throws Exception {

        String uuid = "CAST('00004567-89ab-cdef-0123-456789abcd00' AS UUID)";

        st.execute("CREATE TABLE c AS (SELECT "
                   + "SUBSTRING(CAST(X'010203' AS BINARY(5)) FROM 2 FOR 2) a, "
                   + "TRIM(CAST(X'0102' AS BINARY(5))) b, "
                   + "SUBSTRING(" + uuid + " FROM 1 FOR 3) c, "
                   + "TRIM(" + uuid + ") d, "
                   + "SUBSTRING(B'10110' FROM 2 FOR 3) e, "
                   + "TRIM(B'0010') f, "
                   + "OVERLAY(B'10110' PLACING B'1' FROM 2 FOR 3) g "
                   + "FROM (VALUES (1))) WITH DATA");

        ResultSet rs = st.executeQuery("SELECT * FROM c");

        rs.next();
        assertEquals("0203", rs.getString(1));
        assertEquals("0102", rs.getString(2));
        assertEquals("000045", rs.getString(3));
        assertEquals("456789abcdef0123456789abcd", rs.getString(4));
        assertEquals("011", rs.getString(5));
        assertEquals("1", rs.getString(6));
        assertEquals("110", rs.getString(7));

        rs = st.executeQuery("SELECT DATA_TYPE || CHARACTER_MAXIMUM_LENGTH "
                             + "FROM INFORMATION_SCHEMA.COLUMNS WHERE "
                             + "TABLE_NAME = 'C' ORDER BY ORDINAL_POSITION");

        for (String type : new String[] {
            "VARBINARY5", "VARBINARY5", "VARBINARY16", "VARBINARY16", "BIT VARYING5", "BIT VARYING4",
            "BIT VARYING6"
        }) {
            rs.next();
            assertEquals(type, rs.getString(1));
        }
    }

    private void createTable() throws SQLException {

        st.execute("CREATE TABLE t (id INT IDENTITY, b BIT VARYING(40), "
                   + "s VARCHAR(40))");
        st.execute("CREATE TABLE n (a BIGINT PRIMARY KEY)");

        for (String value : values) {
            st.execute("INSERT INTO t (b, s) VALUES (B'" + value + "', '"
                       + value + "')");
        }

        for (long number : numbers) {
            st.execute("INSERT INTO n VALUES (" + number + ")");
        }
    }

    /** the characters from the start, before the end, counted from 1 */
    private static String substring(String s, long start, long end) {

        StringBuilder sb = new StringBuilder();

        for (int i = 1; i <= s.length(); i++) {
            if (i >= start && i < end) {
                sb.append(s.charAt(i - 1));
            }
        }

        return sb.toString();
    }

    private String get(String expression) throws SQLException {

        ResultSet rs = st.executeQuery("VALUES (" + expression + ")");

        rs.next();

        return rs.getString(1);
    }

    private void assertError(String state, String sql) throws SQLException {

        try {
            ResultSet rs = st.executeQuery(sql);

            rs.next();
            fail(sql + ": " + rs.getString(1));
        } catch (SQLException e) {
            assertEquals(sql, state, e.getSQLState());
        }
    }
}
