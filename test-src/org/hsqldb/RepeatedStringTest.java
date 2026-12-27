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
 * REPEAT, SPACE, LPAD and RPAD with all types and lengths.
 */
@ForSubject(FunctionCustom.class)
public class RepeatedStringTest extends TestCase {

    private static final long[] numbers = {
        Integer.MIN_VALUE, -7, -1, 0, 1, 2, 3, 4, 5, 8, 9
    };
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE n (a INT)");

        for (long number : numbers) {
            st.execute("INSERT INTO n VALUES (" + number + ")");
        }
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    private static String repeat(String s, int count) {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < count; i++) {
            sb.append(s);
        }

        return sb.toString();
    }

    public void testRepeat() throws Exception {

        // value, type, result for one time
        String[][] values = {
            { "'ab'", "VARCHAR(5)", "ab" }, { "'ab'", "CHAR(4)", "ab  " },
            { "''", "VARCHAR(5)", "" }, { "'ab'", "CLOB", "ab" },
            { "''", "CLOB", "" }, { "X'01ff'", "VARBINARY(5)", "01ff" },
            { "X'01'", "BINARY(2)", "0100" }, { "X''", "VARBINARY(5)", "" },
            { "X'01ff'", "BLOB", "01ff" },
            { "'01234567-89ab-cdef-0123-456789abcdef'", "UUID",
              "0123456789abcdef0123456789abcdef" },
        };

        for (int i = 0; i < values.length; i++) {
            String[] item = values[i];

            st.execute("CREATE TABLE t" + i + " (s " + item[1] + ")");
            st.execute("INSERT INTO t" + i + " VALUES (" + item[0]
                       + "), (NULL)");

            String    text = "CAST(" + item[0] + " AS " + item[1] + ")";
            ResultSet rs = st.executeQuery("SELECT a, REPEAT(s, a), REPEAT("
                                           + text + ", a) FROM n, t" + i
                                           + " WHERE s IS NOT NULL");
            int count = 0;

            while (rs.next()) {
                String result = repeat(item[2], rs.getInt(1));

                assertEquals(item[1] + rs.getInt(1), result, rs.getString(2));
                assertEquals(item[1] + rs.getInt(1), result, rs.getString(3));

                count++;
            }

            assertEquals(numbers.length, count);
            assertEquals("0", get("SELECT COUNT(REPEAT(s, a)) FROM n, t" + i
                                  + " WHERE s IS NULL"));
            assertNull(get("REPEAT(" + text + ", NULL)"));

            // the constant must have the right length too
            assertEquals(item[1], repeat(item[2], 2),
                         get("SELECT REPEAT(s, 2) FROM t" + i
                             + " WHERE s IS NOT NULL"));
            assertEquals(item[1], "",
                         get("SELECT REPEAT(s, -2) FROM t" + i
                             + " WHERE s IS NOT NULL"));
        }

        assertError("42561", "REPEAT(B'01', 2)");
        assertError("42561", "REPEAT(12, 2)");
        assertError("42561", "REPEAT('ab', 'a')");
        assertNull(get("REPEAT(NULL, NULL)"));
        assertNull(get("REPEAT(NULL, 2)"));
        assertNull(get("REPEAT(CAST(NULL AS BLOB), 2)"));
    }

    /** nothing is allocated for a string that is too long */
    public void testTooLong() throws Exception {

        for (String value : new String[] {
            "'ab'", "CAST('ab' AS CLOB)", "X'0102'",
            "CAST(X'0102' AS BLOB)", "'abc'", "'0123456789'"
        }) {
            assertError("22001", "REPEAT(" + value + ", 2147483647)");
            assertError("22001", "REPEAT(" + value + ", 1073741824)");
            assertError("22003", "REPEAT(" + value + ", 4294967298)");
        }

        // these have no characters
        assertEquals("", get("REPEAT('', 2147483647)"));
        assertEquals("", get("REPEAT(X'', 2147483647)"));
        assertError("22003", "SPACE(4294967298)");
        assertError("22003", "LPAD('a', 4294967298)");
        assertError("22003", "RPAD('a', 4294967298, 'x')");
    }

    public void testSpace() throws Exception {

        ResultSet rs = st.executeQuery("SELECT a, SPACE(a) FROM n");

        while (rs.next()) {
            assertEquals(repeat(" ", rs.getInt(1)), rs.getString(2));
        }

        for (long number : numbers) {
            assertEquals(repeat(" ", (int) number),
                         get("SPACE(" + number + ")"));
        }

        assertNull(get("SPACE(NULL)"));
        assertEquals("a   b", get("'a' || SPACE(3) || 'b'"));
    }

    public void testPad() throws Exception {

        String[] types = { "VARCHAR(5)", "CHAR(5)", "CLOB" };

        for (int i = 0; i < types.length; i++) {
            st.execute("CREATE TABLE t" + i + " (s " + types[i] + ", p "
                       + types[i].replace("CHAR(5)", "CHAR(2)") + ")");
            st.execute("INSERT INTO t" + i + " VALUES ('abcd', 'xy')");

            ResultSet rs = st.executeQuery("SELECT a, LPAD(s, a), RPAD(s, a), "
                + "LPAD(s, a, p), RPAD(s, a, p) FROM n, t" + i);

            while (rs.next()) {
                int    a       = rs.getInt(1);
                String message = types[i] + " " + a;
                int    size    = Math.max(a, 0);
                String spaces  = repeat(" ", a);
                String other   = repeat("xy", a);
                int    more    = Math.max(size - 4, 0);

                // a string that is too long is truncated on the same side
                String left  = "abcd".substring(Math.max(4 - size, 0));
                String right = "abcd".substring(0, Math.min(size, 4));

                assertEquals(message, spaces.substring(0, more) + left,
                             rs.getString(2));
                assertEquals(message, right + spaces.substring(0, more),
                             rs.getString(3));
                assertEquals(message, other.substring(0, more) + left,
                             rs.getString(4));
                assertEquals(message, right + other.substring(0, more),
                             rs.getString(5));
            }

            for (String function : new String[] { "LPAD", "RPAD" }) {
                String from = " FROM t" + i;

                assertEquals("", get("SELECT " + function + "(s, -1)" + from));
                assertEquals("", get("SELECT " + function + "(s, 0)" + from));
                assertNull(get("SELECT " + function + "(s, NULL)" + from));
                assertNull(get("SELECT " + function + "(s, 6, CAST(NULL AS "
                               + types[i] + "))" + from));
                assertNull(get("SELECT " + function + "(CAST(NULL AS "
                               + types[i] + "), 6, 'x')" + from));
                assertNull(get("SELECT " + function + "(s, 6, NULL)"
                               + from));
                assertEquals(6, get("SELECT " + function + "(s, 6, '')"
                                    + from).length());

                // a constant length is the length of the type
                st.execute("CREATE TABLE " + function + i + " AS (SELECT "
                           + function + "(s, 0) a, " + function
                           + "(s, -5) b, " + function + "(s, 6) c" + from
                           + ") WITH DATA");
                assertEquals(6, get("SELECT a || b || c FROM " + function
                                    + i).length());
            }
        }
    }

    /** a value of another type is padded as its text */
    public void testPadOtherTypes() throws Exception {

        String[][] values = {
            { "BLOB", "X'0102'", "0102" }, { "BLOB", "X''", "" },
            { "BLOB", "REPEAT(X'01', 40000)", repeat("01", 40000) },
            { "VARBINARY(40000)", "X'0102'", "0102" },
            { "BINARY(3)", "X'0102'", "010200" },
            { "BIT(3)", "B'101'", "101" }, { "BOOLEAN", "TRUE", "TRUE" },
            { "INTEGER", "-12", "-12" }, { "DECIMAL(6,2)", "1.5", "1.50" },
            { "DATE", "DATE '2020-02-29'", "2020-02-29" },
            { "TIMESTAMP(0)", "TIMESTAMP '2020-02-29 01:02:03'",
              "2020-02-29 01:02:03" },
            { "INTERVAL DAY", "INTERVAL '2' DAY", "2" },
            { "UUID", "'01234567-89ab-cdef-0123-456789abcdef'",
              "01234567-89ab-cdef-0123-456789abcdef" }
        };

        for (int i = 0; i < values.length; i++) {
            String type = values[i][0];
            String text = values[i][2];
            String from = " FROM o" + i;

            st.execute("CREATE TABLE o" + i + " (id INT, s " + type + ")");

            // the ids of the values are not the same as in other tables
            for (int id = 0; id < 3; id++) {
                st.execute("INSERT INTO o" + i + " VALUES (" + id + ", "
                           + values[i][1] + ")");
            }

            for (int more : new int[] {
                -text.length(), -1, 0, 1, 12
            }) {
                int size = Math.max(text.length() + more, 0);
                int cut  = Math.min(text.length(), size);

                String left  = text.substring(text.length() - cut);
                String right = text.substring(0, cut);

                for (String value : new String[] {
                    "s", "CAST(" + values[i][1] + " AS " + type + ")"
                }) {
                    String    call = "PAD(" + value + ", " + size;
                    ResultSet rs = st.executeQuery("SELECT L" + call + "), R"
                        + call + "), L" + call + ", 'xy'), R" + call
                        + ", 'xy')" + from);

                    for (int id = 0; id < 3; id++) {
                        rs.next();
                        assertEquals(call, repeat(" ", more) + left,
                                     rs.getString(1));
                        assertEquals(call, right + repeat(" ", more),
                                     rs.getString(2));
                        assertEquals(call, repeat("xy", more).substring(0,
                                     Math.max(more, 0)) + left,
                                     rs.getString(3));
                        assertEquals(call, right
                                     + repeat("xy", more).substring(0,
                                         Math.max(more, 0)), rs.getString(4));
                    }
                }
            }

            assertNull(get("LPAD(CAST(NULL AS " + type + "), 3)"));
            assertNull(get("RPAD(CAST(NULL AS " + type + "), 3)"));
            assertEquals("3", get("SELECT COUNT(*)" + from + " WHERE LPAD(s, "
                                  + (text.length() + 1) + ") = ' " + text
                                  + "'"));
        }
    }

    public void testParameters() throws Exception {

        PreparedStatement ps = connection.prepareStatement(
            "VALUES (REPEAT(?, ?), SPACE(?), LPAD(?, ?, ?), RPAD(?, ?))");

        for (int i = 0; i < 3; i++) {
            ps.setString(1, "ab");
            ps.setInt(2, i - 1);
            ps.setInt(3, i - 1);
            ps.setString(4, "ab");
            ps.setInt(5, i - 1);
            ps.setString(6, "x");
            ps.setString(7, "ab");
            ps.setInt(8, i - 1);

            ResultSet rs = ps.executeQuery();

            rs.next();
            assertEquals(i == 2 ? "ab" : "", rs.getString(1));
            assertEquals(i == 2 ? " " : "", rs.getString(2));
            assertEquals(i == 2 ? "b" : "", rs.getString(3));
            assertEquals(i == 2 ? "a" : "", rs.getString(4));
        }
    }

    private String get(String expression) throws SQLException {

        ResultSet rs = st.executeQuery(expression.startsWith("SELECT")
                                       ? expression
                                       : "VALUES (" + expression + ")");

        assertTrue(rs.next());

        return rs.getString(1);
    }

    private void assertError(String state,
                             String expression) throws SQLException {

        try {
            fail(expression + ": " + get(expression));
        } catch (SQLException e) {
            assertEquals(expression, state, e.getSQLState());
        }
    }
}
