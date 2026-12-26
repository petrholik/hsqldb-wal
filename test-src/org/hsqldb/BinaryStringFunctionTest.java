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

/**
 * LOCATE, INSTR, INSERT, LTRIM, RTRIM and TRIM of character and binary strings
 * return the same.
 */
@ForSubject(FunctionSQL.class)
public class BinaryStringFunctionTest extends TestCase {

    // character type, binary type
    private static final String[][] types = {
        { "VARCHAR(10)", "VARBINARY(10)" }, { "CLOB", "BLOB" },
        { "CHAR(4)", "BINARY(4)" }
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

    private String get(String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(sql, rs.next());

            String s = rs.getString(1);

            return rs.wasNull() ? null : s;
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }
    }

    private void assertError(String state, String expression) {

        try {
            fail(expression + ": " + get("VALUES (" + expression + ")"));
        } catch (SQLException e) {
            assertEquals(e.getMessage(), state, e.getSQLState());
        }
    }

    /** each character of the string stands for one octet */
    private static String literal(String s) {

        StringBuilder sb = new StringBuilder("X'");

        for (int i = 0; i < s.length(); i++) {
            sb.append(s.charAt(i) == ' ' ? "00" : "0" + s.charAt(i));
        }

        return sb.append('\'').toString();
    }

    /** the text of the binary value */
    private static String binary(String s) {

        String literal = literal(s);

        return literal.substring(2, literal.length() - 1);
    }

    private static String cast(String value, String type) {
        return "CAST(" + value + " AS " + type + ")";
    }

    public void testPosition() throws Exception {

        String[] values = { "abcabc", "aaaa", "a", "", "bcab" };
        String[] others = { "a", "b", "bc", "ca", "abcabcd", "d", "", "aa" };

        for (int t = 0; t < 2; t++) {
            for (String value : values) {
                st.execute("CREATE TABLE t (b " + types[t][1] + ", c "
                           + types[t][0] + ")");
                st.execute("INSERT INTO t VALUES (" + literal(value) + ", '"
                           + value + "')");

                for (String other : others) {
                    String b = literal(other);
                    String c = "'" + other + "'";

                    for (int offset = -1; offset < 9; offset++) {
                        int    from     = Math.max(offset - 1, 0);
                        int    index    = value.indexOf(other, from);
                        String expected = "" + (from + other.length()
                                                > value.length()
                                                ? 0
                                                : index + 1);

                        for (String e : new String[] {
                            "LOCATE(" + b + ", b, " + offset + ")",
                            "INSTR(b, " + b + ", " + offset + ")",
                            "LOCATE(" + cast(b, "BLOB") + ", b, " + offset
                            + ")",
                            "LOCATE(" + b + ", "
                            + cast(literal(value), types[t][1]) + ", "
                            + offset + ")",
                            "LOCATE(" + c + ", c, " + offset + ")",
                            "INSTR(c, " + c + ", " + offset + ")",
                            "LOCATE(" + cast(c, "CLOB") + ", c, " + offset
                            + ")",
                            "LOCATE(" + c + ", "
                            + cast("'" + value + "'", types[t][0]) + ", "
                            + offset + ")"
                        }) {
                            assertEquals(value + " " + e, expected,
                                         get("SELECT " + e + " FROM t"));
                        }
                    }

                    String expected = "" + (value.indexOf(other) + 1);

                    for (String e : new String[] {
                        "LOCATE(" + b + ", b)", "INSTR(b, " + b + ")",
                        "POSITION(" + b + " IN b)", "LOCATE(" + c + ", c)",
                        "INSTR(c, " + c + ")", "POSITION(" + c + " IN c)"
                    }) {
                        assertEquals(value + " " + e, expected,
                                     get("SELECT " + e + " FROM t"));
                    }
                }

                assertNull(get("SELECT LOCATE(NULL, b) FROM t"));
                assertNull(get("SELECT LOCATE(X'01', b, NULL) FROM t"));
                assertNull(get("SELECT LOCATE(b, NULL) FROM t"));
                st.execute("DROP TABLE t");
            }
        }

        assertError("42563", "LOCATE('a', X'01')");
        assertError("42563", "LOCATE(X'01', 'a', 1)");
        assertError("42563", "INSTR(B'01', B'1')");
        assertError("42563", "LOCATE(1, '1')");
        assertError("42563", "LOCATE(X'01', X'0101', 'a')");
        assertEquals("3", get("VALUES (LOCATE(X'cd', UUID('00abcdef-0000-"
                              + "0000-0000-000000000000')))"));
    }

    public void testInsert() throws Exception {

        String value = "abcd";

        for (String[] type : types) {
            st.execute("CREATE TABLE t (b " + type[1] + ", c " + type[0]
                       + ")");
            st.execute("INSERT INTO t VALUES (" + literal(value) + ", '"
                       + value + "')");

            for (String other : new String[] { "", "e", "ef", "efabc" }) {
                for (int start = 1; start < 7; start++) {
                    for (int length = 0; length < 6; length++) {
                        int    from = Math.min(start - 1, value.length());
                        int    to   = Math.min(from + length, value.length());
                        String expected = value.substring(0, from) + other
                                          + value.substring(to);
                        String more = ", " + start + ", " + length + ", ";
                        String message = type[0] + more + other;

                        assertEquals(message, expected,
                                     get("SELECT INSERT(c" + more + "'"
                                         + other + "') FROM t"));
                        assertEquals(message, binary(expected),
                                     get("SELECT CAST(INSERT(b" + more
                                         + literal(other)
                                         + ") AS VARBINARY(20)) FROM t"));
                    }
                }
            }

            assertNull(get("SELECT CAST(INSERT(b, 1, 1, NULL) AS"
                           + " VARBINARY(9)) FROM t"));
            assertNull(get("SELECT CAST(INSERT(b, NULL, 1, X'01') AS"
                           + " VARBINARY(9)) FROM t"));
            st.execute("DROP TABLE t");
        }

        assertEquals("101", get("VALUES (INSERT(B'001', 1, 1, B'1'))"));
        assertError("42563", "INSERT(X'01', 1, 1, 'a')");
        assertError("42563", "INSERT('a', 1, 1, X'01')");
        assertError("42563", "INSERT(X'01', 1, 1, B'1')");
        assertError("42563", "INSERT(12, 1, 1, '1')");
    }

    private static String trim(String s, char c, boolean left,
                               boolean right) {

        int from = 0;
        int to   = s.length();

        while (left && from < to && s.charAt(from) == c) {
            from++;
        }

        while (right && from < to && s.charAt(to - 1) == c) {
            to--;
        }

        return s.substring(from, to);
    }

    public void testTrim() throws Exception {

        String[] values = {
            "aaba", "a", "aaaa", "", "baab", "  ab", "ab  ", " a b", "    "
        };

        for (String[] type : types) {
            for (String value : values) {
                st.execute("CREATE TABLE t (b " + type[1] + ", c " + type[0]
                           + ")");
                st.execute("INSERT INTO t VALUES (" + literal(value) + ", '"
                           + value + "')");

                String s = type[0].equals("CHAR(4)")
                           ? (value + "    ").substring(0, 4)
                           : value;

                for (char c : new char[] { 'a', 'b', ' ', '9' }) {
                    String left  = trim(s, c, true, false);
                    String right = trim(s, c, false, true);
                    String both  = trim(s, c, true, true);

                    checkTrim("LTRIM(#, ^)", c, left);
                    checkTrim("RTRIM(#, ^)", c, right);
                    checkTrim("TRIM(LEADING ^ FROM #)", c, left);
                    checkTrim("TRIM(TRAILING ^ FROM #)", c, right);
                    checkTrim("TRIM(BOTH ^ FROM #)", c, both);
                    checkTrim("TRIM(^ FROM #)", c, both);

                    if (c == ' ') {
                        checkTrim("LTRIM(#)", c, left);
                        checkTrim("RTRIM(#)", c, right);
                        checkTrim("TRIM(#)", c, both);
                        checkTrim("TRIM(LEADING FROM #)", c, left);
                        checkTrim("TRIM(TRAILING FROM #)", c, right);
                    }
                }

                st.execute("DROP TABLE t");
            }
        }
    }

    /** the trimmed string is a column, the character has different types */
    private void checkTrim(String template, char c,
                           String expected) throws SQLException {

        String e = template.replace("#", "c");

        for (String type : new String[] { "VARCHAR(1)", "CHAR(1)", "CLOB" }) {
            assertEquals(e + c + type, expected,
                         get("SELECT " + e.replace("^", cast("'" + c + "'",
                             type)) + " FROM t"));
        }

        if (c == '9') {
            return;
        }

        e = cast(template.replace("#", "b"), "VARBINARY(20)");

        for (String type : new String[] { "VARBINARY(1)", "BINARY(1)",
                                          "BLOB" }) {
            assertEquals(e + c + type, binary(expected),
                         get("SELECT " + e.replace("^", cast(literal("" + c),
                             type)) + " FROM t"));
        }

        // the character as a parameter
        if (template.contains("^")) {
            try (PreparedStatement ps = connection.prepareStatement("SELECT "
                    + template.replace("#", "c").replace("^", "?") + ", "
                    + e.replace("^", "?") + " FROM t")) {
                ps.setString(1, "" + c);
                ps.setBytes(2, new byte[] {
                    (byte) (c == ' ' ? 0 : Character.digit(c, 16))
                });

                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(template + c, expected, rs.getString(1));
                    assertEquals(template + c, binary(expected),
                                 rs.getString(2));
                }

                // the character is checked when it is known
                ps.setString(1, "ab");

                try {
                    ps.executeQuery();
                    fail(template);
                } catch (SQLException x) {
                    assertEquals("22027", x.getSQLState());
                }
            }
        }
    }

    public void testTrimTypes() throws Exception {

        for (String f : new String[] {
            "TRIM(^ FROM #)", "TRIM(LEADING ^ FROM #)",
            "TRIM(TRAILING ^ FROM #)", "LTRIM(#, ^)", "RTRIM(#, ^)"
        }) {
            String c = f.replace("#", "'112'");
            String b = f.replace("#", "X'0102'");
            String t = f.replace("#", "B'0010'");

            assertError("42563", c.replace("^", "1"));
            assertError("42563", c.replace("^", "X'01'"));
            assertError("42563", c.replace("^", "B'1'"));
            assertError("42563", c.replace("^", "DATE '2020-01-01'"));
            assertError("42563", c.replace("^", "TRUE"));
            assertError("42563", c.replace("^", "ARRAY['1']"));
            assertError("42563", b.replace("^", "1"));
            assertError("42563", b.replace("^", "'1'"));
            assertError("42563", b.replace("^", "B'1'"));
            assertError("42563", t.replace("^", "X'01'"));
            assertError("42563", t.replace("^", "'1'"));
            assertError("22027", c.replace("^", "'11'"));
            assertError("22027", c.replace("^", "''"));
            assertError("22027", c.replace("^", "CAST('11' AS CLOB)"));
            assertError("22027", b.replace("^", "X'0101'"));
            assertError("22027", b.replace("^", "X''"));
            assertError("22027", t.replace("^", "B'01'"));
            assertNull(get("VALUES (" + c.replace("^", "NULL") + ")"));
            assertNull(get("VALUES (" + b.replace("^", "NULL") + ")"));
            assertNull(get("VALUES (" + t.replace("^", "NULL") + ")"));
            assertError("42563", f.replace("#", "12").replace("^", "'1'"));
        }

        assertEquals("001", get("VALUES (RTRIM(B'0010', B'0'))"));
        assertEquals("10", get("VALUES (LTRIM(B'0010'))"));
        assertEquals("abcdef", get("VALUES (TRIM(UUID('00abcdef-0000-0000-"
                                   + "0000-000000000000')))"));
        assertNull(get("VALUES (LTRIM(NULL))"));
    }
}
