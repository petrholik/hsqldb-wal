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
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The concatenation operator, CONCAT and CONCAT_WS with values of all types.
 */
@ForSubject(ExpressionArithmetic.class)
public class ConcatenationTest extends TestCase {

    private static final String[] strings = {
        "'ab'", "CAST('ab' AS CHAR(3))", "CAST('ab' AS CLOB)", "''"
    };
    private static final String[] binaries = {
        "X'01'", "CAST(X'01' AS BINARY(2))", "CAST(X'01' AS BLOB)", "X''",
        "UUID('00abcdef-0000-0000-0000-000000000000')"
    };
    private static final String[] others = {
        "1", "-1.50", "1.5E0", "TRUE", "DATE '2020-01-01'",
        "TIME '10:00:00'", "TIMESTAMP '2020-01-01 00:00:00'",
        "INTERVAL '1' DAY", "INTERVAL '1-1' YEAR TO MONTH"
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

    /** the text of the value, a BLOB in hexadecimal digits */
    private String get(String expression) throws SQLException {

        String sql = expression.startsWith("SELECT")
                     ? expression
                     : "VALUES (" + expression + ")";

        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(sql, rs.next());

            if (rs.getMetaData().getColumnType(1) == java.sql.Types.BLOB) {
                byte[]        bytes = rs.getBytes(1);
                StringBuilder sb    = new StringBuilder();

                if (bytes == null) {
                    return null;
                }

                for (byte b : bytes) {
                    sb.append(String.format("%02x", b));
                }

                return sb.toString();
            }

            return rs.getString(1);
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }
    }

    private void assertError(String state, String expression) {

        try {
            fail(expression + ": " + get(expression));
        } catch (SQLException e) {
            assertEquals(e.getMessage(), state, e.getSQLState());
        }
    }

    private String text(String value) throws SQLException {
        return get("CAST(" + value + " AS VARCHAR(100))");
    }

    private String hex(String value) throws SQLException {
        return get("RAWTOHEX(" + value + ")");
    }

    private void check(String expected, String a,
                       String b) throws SQLException {

        assertEquals(expected, get(a + " || " + b));
        assertEquals(expected, get("CONCAT(" + a + ", " + b + ")"));

        // columns
        st.execute("CREATE TABLE a AS (VALUES (" + a + ")) WITH DATA");
        st.execute("CREATE TABLE b AS (VALUES (" + b + ")) WITH DATA");
        assertEquals(a + b, expected, get("SELECT a.c1 || b.c1 FROM a, b"));
        assertEquals(a + b, expected,
                     get("SELECT CONCAT(a.c1, b.c1) FROM a, b"));
        assertEquals(a + b, expected, get("SELECT " + a + " || c1 FROM b"));
        assertEquals(a + b, expected, get("SELECT c1 || " + b + " FROM a"));

        // the type of the result
        st.execute("CREATE TABLE r AS (SELECT a.c1 || b.c1 c FROM a, b)"
                   + " WITH DATA");
        assertEquals(a + b, expected, get("SELECT c FROM r"));
        st.execute("DROP TABLE r");

        // the values are NULL
        st.execute("DELETE FROM a");
        st.execute("INSERT INTO a VALUES (NULL)");
        assertNull(get("SELECT a.c1 || b.c1 FROM a, b"));
        assertNull(get("SELECT b.c1 || a.c1 FROM a, b"));
        assertNull(get("SELECT NULL || c1 FROM b"));
        assertNull(get("SELECT c1 || NULL FROM b"));
        st.execute("SET DATABASE SQL CONCAT NULLS FALSE");

        String text = get("SELECT c1 FROM b").toLowerCase();

        assertEquals(b, text,
                     get("SELECT a.c1 || b.c1 FROM a, b").toLowerCase()
                         .replace("-", text.contains("-") ? "-" : ""));

        if (a.startsWith("X") || a.contains("'ab'")) {
            assertNull(get("SELECT a.c1 || a.c1 FROM a"));
        }

        st.execute("SET DATABASE SQL CONCAT NULLS TRUE");
        st.execute("DROP TABLE a");
        st.execute("DROP TABLE b");
    }

    public void testStrings() throws Exception {

        for (String a : strings) {
            for (String b : strings) {
                check(text(a) + text(b), a, b);
            }

            for (String b : others) {
                check(text(a) + text(b), a, b);
                check(text(b) + text(a), b, a);
            }
        }
    }

    public void testBinaries() throws Exception {

        for (String a : binaries) {
            for (String b : binaries) {
                if (a.startsWith("UUID") || b.startsWith("UUID")) {
                    assertEquals(hex(a) + hex(b), hex(a + " || " + b));
                } else {
                    check(hex(a) + hex(b), a, b);
                }
            }

            for (String b : strings) {
                assertError("42563", a + " || " + b);
                assertError("42563", b + " || " + a);
                assertError("42563", "CONCAT(" + a + ", " + b + ")");
            }

            for (String b : others) {
                assertError("42563", a + " || " + b);
                assertError("42563", b + " || " + a);
                assertError("42563", "CONCAT(" + a + ", " + b + ")");
            }
        }

        assertEquals("10110", get("B'101' || B'10'"));
        assertNull(get("B'101' || NULL"));
        st.execute("SET DATABASE SQL CONCAT NULLS FALSE");
        assertEquals("101", get("B'101' || NULL"));
        assertEquals("101", get("NULL || B'101'"));
        assertEquals("01", get("NULL || X'01'"));
        assertEquals("01a0", get("X'01' || NULL || B'101'"));
    }

    /** two values that are not strings */
    public void testOthers() throws Exception {

        for (String a : others) {
            for (String b : others) {
                assertError("42562", a + " || " + b);
                assertError("42562", "CONCAT(" + a + ", " + b + ")");
                assertError("42562", a + " || " + b + " || 'a'");
                assertEquals(text(a) + "," + text(b),
                             get(a + " || ',' || " + b));
            }
        }
    }

    public void testArrays() throws Exception {

        assertEquals("ARRAY[1,2,3]", get("ARRAY[1] || ARRAY[2, 3]"));
        assertEquals("ARRAY[1]", get("ARRAY[1] || ARRAY[]"));
        assertNull(get("ARRAY[1] || NULL"));
        assertNull(get("NULL || ARRAY[1]"));
        assertError("42562", "ARRAY[1] || ARRAY['a']");

        for (String b : new String[] { "1", "'a'", "X'01'" }) {
            assertError("42563", "ARRAY[1] || " + b);
            assertError("42563", b + " || ARRAY[1]");
        }

        st.execute("SET DATABASE SQL CONCAT NULLS FALSE");
        assertEquals("ARRAY[1]", get("ARRAY[1] || NULL"));
        assertEquals("ARRAY[1]", get("NULL || ARRAY[1]"));
    }

    public void testParameters() throws Exception {

        try (PreparedStatement ps = connection.prepareStatement(
                "VALUES ('a' || ?, ? || 'a', X'01' || ?, ? || X'01',"
                + " 1 || ?, CAST('a' AS CLOB) || ?, CONCAT_WS(?, ?, ?),"
                + " CONCAT_WS(',', ?, 5), B'101' || ?)")) {
            ps.setString(11, "1");

            for (int i = 1; i <= 10; i++) {
                if (i == 3 || i == 4) {
                    ps.setBytes(i, new byte[] { (byte) i });
                } else {
                    ps.setString(i, "p" + i);
                }
            }

            try (ResultSet rs = ps.executeQuery()) {
                String[] expected = {
                    "ap1", "p2a", "0103", "0401", "1p5", "ap6", "p8p7p9",
                    "p10,5", "1011"
                };

                assertTrue(rs.next());

                for (int i = 0; i < expected.length; i++) {
                    assertEquals(expected[i], rs.getString(i + 1));
                }
            }
        }
    }

    public void testSeparator() throws Exception {

        String[] values = new String[strings.length + others.length + 1];

        System.arraycopy(strings, 0, values, 0, strings.length);
        System.arraycopy(others, 0, values, strings.length, others.length);

        values[values.length - 1] = "NULL";

        for (String a : values) {
            for (String b : values) {
                String left     = text(a);
                String right    = text(b);
                String expected = left == null
                                  ? right == null ? "" : right
                                  : right == null
                                    ? left
                                    : left + "-" + right;

                assertEquals(expected, get("CONCAT_WS('-', " + a + ", " + b
                                           + ")"));

                String nulls = expected.replace("-", "")
                               .equals("") && left == null && right == null
                               ? "z"
                               : expected + "-z";

                assertEquals(nulls, get("CONCAT_WS('-', " + a + ", " + b
                                        + ", NULL, 'z')"));

                // columns
                if (!a.equals("NULL") && !b.equals("NULL")) {
                    st.execute("CREATE TABLE t AS (VALUES (" + a + ", " + b
                               + ")) WITH DATA");

                    String e = "CONCAT_WS('-', c1, c2)";

                    try (ResultSet rs = st.executeQuery("SELECT " + e
                            + ", c1, c2 FROM t")) {
                        ResultSet types = null;

                        rs.next();
                        assertEquals(expected, rs.getString(1));

                        // the types of the columns are not changed
                        ResultSetMetaData md   = rs.getMetaData();
                        int               type = md.getColumnType(2);

                        types = st.executeQuery("SELECT c1, c2 FROM t");

                        assertEquals(types.getMetaData().getColumnType(1),
                                     type);
                        assertEquals(types.getMetaData().getColumnType(2),
                                     md.getColumnType(3));
                    }

                    st.execute("DROP TABLE t");
                }
            }

            String separator = text(a);

            assertEquals(separator == null ? null : "x" + separator + "y",
                         get("CONCAT_WS(" + a + ", 'x', 'y')"));
        }

        for (String b : new String[] { "X'01'", "ARRAY[1]", "ARRAY['a']",
                                       "CAST(X'01' AS BLOB)", "B'1'" }) {
            assertError("42563", "CONCAT_WS(',', 'a', " + b + ")");
            assertError("42563", "CONCAT_WS(',', " + b + ", 'a')");
            assertError("42563", "CONCAT_WS(" + b + ", 'a', 'b')");
        }

        assertError("42581", "CONCAT_WS(',', 'a')");
        assertError("42581", "CONCAT('a')");
    }

    /** the type of the result has the length of all strings */
    public void testLongStrings() throws Exception {

        st.execute("CREATE TABLE t (a VARCHAR(40000), b VARCHAR(40000))");
        st.execute("INSERT INTO t VALUES (REPEAT('a', 40000),"
                   + " REPEAT('b', 40000))");
        st.execute("CREATE TABLE r AS (SELECT CONCAT_WS('--', a, b, 'c') c,"
                   + " a || b d FROM t) WITH DATA");
        assertEquals("80005", get("SELECT CHAR_LENGTH(c) FROM r"));
        assertEquals("80000", get("SELECT CHAR_LENGTH(d) FROM r"));
    }

    public void testEnforcedTypes() throws Exception {

        st.execute("SET DATABASE SQL TYPES TRUE");
        assertEquals("ab", get("'a' || 'b'"));
        assertEquals("a,b", get("CONCAT_WS(',', 'a', 'b')"));

        for (String b : others) {
            assertError("42562", "'a' || " + b);
            assertError("42562", b + " || 'a'");
            assertError("42562", "CONCAT_WS(',', 'a', " + b + ")");
        }
    }
}
