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

import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The positions and lengths in the functions for strings can be any numbers.
 */
@ForSubject(FunctionSQL.class)
public class StringFunctionRangeTest extends TestCase {

    private static final long[] numbers = {
        Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MIN_VALUE + 2,
        Integer.MIN_VALUE - 5L, Integer.MIN_VALUE, -4294967298L, -4294967294L,
        -20, -6, -5, -4, -2, -1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 20,
        Integer.MAX_VALUE, Integer.MAX_VALUE + 1L, 4294967296L, 4294967297L,
        4294967298L, 4294967300L, Long.MAX_VALUE - 5, Long.MAX_VALUE - 1,
        Long.MAX_VALUE
    };
    private static final String text  = "abcdef";
    private static final String other = "xyz";

    // the types of the strings, the last two are for binary strings
    private static final String[] types = {
        "VARCHAR(20)", "CHAR(6)", "CLOB", "VARBINARY(20)", "BLOB"
    };
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE n (a BIGINT PRIMARY KEY)");

        PreparedStatement ps =
            connection.prepareStatement("INSERT INTO n VALUES (?)");

        for (long number : numbers) {
            ps.setLong(1, number);
            ps.execute();
        }

        for (int i = 0; i < types.length; i++) {
            boolean binary = i >= 3;
            String  type   = types[i];

            // the pattern and the new string can be shorter
            String otherType = type.replace("(6)", "(3)");

            st.execute("CREATE TABLE t" + i + " (s " + type + ", o "
                       + otherType + ")");
            st.execute("INSERT INTO t" + i + " VALUES ("
                       + (binary ? "X'616263646566', X'78797A'"
                                 : "'abcdef', 'xyz'") + ")");
        }
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    /** the characters from the start, before the end */
    private static String substring(String s, BigInteger start,
                                    BigInteger end) {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < s.length(); i++) {
            BigInteger position = BigInteger.valueOf(i + 1);

            if (position.compareTo(start) >= 0
                    && (end == null || position.compareTo(end) < 0)) {
                sb.append(s.charAt(i));
            }
        }

        return sb.toString();
    }

    private static BigInteger add(long a, long b) {
        return BigInteger.valueOf(a).add(BigInteger.valueOf(b));
    }

    public void testSubstring() throws Exception {

        for (int i = 0; i < types.length; i++) {
            ResultSet rs = st.executeQuery(
                "SELECT a, SUBSTRING(s FROM a), SUBSTR(s, a), "
                + "SUBSTRING(s, a) FROM n, t" + i);

            while (rs.next()) {
                long   start  = rs.getLong(1);
                String result = substring(text, BigInteger.valueOf(start),
                                          null);

                for (int j = 2; j <= 4; j++) {
                    assertEquals(types[i] + " " + start, result,
                                 getString(rs, i, j));
                }
            }

            rs = st.executeQuery("SELECT n.a, m.a, SUBSTRING(s FROM n.a FOR "
                                 + "m.a), SUBSTR(s, n.a, m.a) FROM n, n m, t"
                                 + i + " WHERE m.a >= 0");

            while (rs.next()) {
                long   start  = rs.getLong(1);
                long   length = rs.getLong(2);
                String result = substring(text, BigInteger.valueOf(start),
                                          add(start, length));

                for (int j = 3; j <= 4; j++) {
                    assertEquals(types[i] + " " + start + ", " + length,
                                 result, getString(rs, i, j));
                }
            }
        }
    }

    /** a position before the start is counted from the end */
    public void testSubstrInOracleMode() throws Exception {

        st.execute("SET DATABASE SQL SYNTAX ORA TRUE");

        for (int i = 0; i < 3; i++) {
            ResultSet rs = st.executeQuery("SELECT n.a, m.a, SUBSTR(s, n.a, "
                + "m.a), SUBSTR(s, n.a) FROM n, n m, t" + i
                + " WHERE m.a >= 0 AND (n.a >= -6 OR m.a > 4294967297)");

            while (rs.next()) {
                long start    = rs.getLong(1);
                long length   = rs.getLong(2);
                long position = start == 0 ? 1
                                           : start < 0 ? start + 7
                                                       : start;
                String message = types[i] + " " + start + ", " + length;

                assertEquals(message, substring(text,
                    BigInteger.valueOf(position), null),
                    getString(rs, i, 4));

                if (start >= -6) {
                    assertEquals(message, substring(text,
                        BigInteger.valueOf(position), add(position, length)),
                        getString(rs, i, 3));
                }
            }
        }
    }

    public void testLeftAndRight() throws Exception {

        for (int i = 0; i < 3; i++) {
            ResultSet rs = st.executeQuery(
                "SELECT a, RIGHT(s, a), CASE WHEN a >= 0 THEN LEFT(s, a) END "
                + "FROM n, t" + i);

            while (rs.next()) {
                long    count = rs.getLong(1);
                boolean all   = count >= 6;
                int     size  = all ? 6
                                    : (int) Math.max(count, 0);
                String  message = types[i] + " " + count;

                assertEquals(message, text.substring(6 - size),
                             getString(rs, i, 2).trim());
                assertEquals(message, count < 0 ? null
                                                : text.substring(0, size),
                             count < 0 ? getString(rs, i, 3)
                                       : getString(rs, i, 3).trim());
            }

            for (long number : numbers) {
                if (number < 0) {
                    assertError("22011", "SELECT LEFT(s, " + number
                                + ") FROM t" + i);
                }
            }
        }
    }

    public void testOverlay() throws Exception {

        for (int i = 0; i < types.length; i++) {
            ResultSet rs = st.executeQuery(
                "SELECT n.a, m.a, OVERLAY(s PLACING o FROM n.a FOR m.a), "
                + "OVERLAY(s PLACING o FROM n.a)"
                + (i < 3 ? ", INSERT(s, n.a, m.a, o)"
                         : "") + " FROM n, n m, t" + i + " WHERE n.a > 0");

            while (rs.next()) {
                long       start   = rs.getLong(1);
                long       length  = rs.getLong(2);
                String     message = types[i] + " " + start + ", " + length;
                BigInteger from    = BigInteger.valueOf(start);
                String     head    = substring(text, BigInteger.ONE, from);

                assertEquals(message, head + other
                             + substring(text, add(start, length), null),
                             getString(rs, i, 3));
                assertEquals(message, head + other
                             + substring(text, add(start, 3), null),
                             getString(rs, i, 4));

                if (i < 3) {
                    assertEquals(message, getString(rs, i, 3),
                                 getString(rs, i, 5));
                }
            }

            for (long number : numbers) {
                if (number <= 0) {
                    assertError("22011", "SELECT OVERLAY(s PLACING o FROM "
                                + number + " FOR 2) FROM t" + i);
                }
            }
        }
    }

    public void testLocate() throws Exception {

        for (int i = 0; i < 3; i++) {
            for (String pattern : new String[] {
                "a", "b", "f", "bc", "ef", "abcdef", "abcdefg", "x", ""
            }) {
                PreparedStatement ps = connection.prepareStatement(
                    "SELECT a, LOCATE(CAST(? AS " + types[i].replace("CHAR(6)",
                        "VARCHAR(9)") + "), s, a), INSTR(s, '" + pattern
                    + "', a) FROM n, t" + i);

                ps.setString(1, pattern);

                ResultSet rs = ps.executeQuery();

                while (rs.next()) {
                    long start  = rs.getLong(1);
                    int  result = start > 7
                                  ? 0
                                  : text.indexOf(pattern,
                                                 (int) Math.max(start - 1, 0))
                                    + 1;
                    String message = types[i] + " '" + pattern + "' " + start;

                    assertEquals(message, result, rs.getInt(2));
                    assertEquals(message, result, rs.getInt(3));
                }
            }
        }
    }

    /** the numbers as constants, parameters and numbers of other types */
    public void testTypes() throws Exception {

        String[][] cases = {
            { "SUBSTRING('abcdef' FROM #)", "4294967298", "" },
            { "SUBSTRING('abcdef' FROM #)", "2", "bcdef" },
            { "SUBSTRING('abcdef' FROM #)", "-9223372036854775808",
              "abcdef" },
            { "SUBSTRING('abcdef' FROM 2 FOR #)", "9223372036854775807",
              "bcdef" },
            { "SUBSTRING('abcdef' FROM 2 FOR #)", "4294967298", "bcdef" },
            { "SUBSTR('abcdef', 2, #)", "9223372036854775806", "bcdef" },
            { "LEFT('abcdef', #)", "4294967298", "abcdef" },
            { "RIGHT('abcdef', #)", "4294967298", "abcdef" },
            { "RIGHT('abcdef', #)", "4294967295", "abcdef" },
            { "OVERLAY('abcdef' PLACING 'x' FROM 2 FOR #)",
              "9223372036854775807", "ax" },
            { "OVERLAY('abcdef' PLACING 'x' FROM # FOR 2)",
              "9223372036854775807", "abcdefx" },
            { "INSERT('abcdef', 2, #, 'x')", "9223372036854775807", "ax" },
            { "LOCATE('b', 'abcdef', #)", "9223372036854775807", "0" },
            { "LOCATE('b', 'abcdef', #)", "4294967297", "0" },
            { "LOCATE('b', 'abcdef', #)", "2", "2" },
            { "INSTR('abcdef', 'b', #)", "4294967298", "0" },
        };

        for (String[] item : cases) {
            assertEquals(item[0] + item[1], item[2],
                         get(item[0].replace("#", item[1])));
            assertEquals(item[0] + item[1], item[2],
                         get(item[0].replace("#", "CAST(" + item[1]
                             + " AS DECIMAL(20))")));

            boolean isInteger = item[0].startsWith("LEFT")
                                || item[0].startsWith("RIGHT");

            // the parameters of LEFT and RIGHT are INTEGER
            for (int i = isInteger ? 2 : 0; i < 3; i++) {
                PreparedStatement ps = connection.prepareStatement(
                    "VALUES (" + item[0].replace("#", "?") + ")");

                if (i == 0) {
                    ps.setLong(1, Long.parseLong(item[1]));
                } else if (i == 1) {
                    ps.setString(1, item[1]);
                } else {
                    ps.setNull(1, java.sql.Types.BIGINT);
                }

                ResultSet rs = ps.executeQuery();

                rs.next();
                assertEquals(item[0] + item[1], i == 2 ? null
                                                       : item[2],
                             rs.getString(1));
            }

            // larger than a BIGINT
            for (String number : new String[] {
                "9223372036854775808", "18446744073709551618",
                "-9223372036854775809", "1E300"
            }) {
                if (isInteger && number.equals("1E300")) {
                    continue;
                }

                assertError("22003", "VALUES ("
                            + item[0].replace("#", number) + ")");
            }
        }
    }

    public void testChar() throws Exception {

        assertEquals("A", get("CHAR(65)"));
        assertEquals("\u0000", get("CHAR(0)"));
        assertEquals("\u010D", get("CHAR(269)"));
        assertEquals("\uFFFF", get("CHAR(65535)"));
        assertNull(get("CHAR(CAST(NULL AS INT))"));

        for (String number : new String[] {
            "-1", "65536", "65601", "1114111", "1114112", "2147483647",
            "-2147483583"
        }) {
            assertError("22511", "VALUES (CHAR(" + number + "))");
        }

        assertError("22003", "VALUES (CHAR(4294967361))");
    }

    private String get(String expression) throws SQLException {

        ResultSet rs = st.executeQuery("VALUES (" + expression + ")");

        rs.next();

        return rs.getString(1);
    }

    private static String getString(ResultSet rs, int type,
                                    int column) throws SQLException {

        if (type < 3) {
            return rs.getString(column);
        }

        byte[]        bytes = rs.getBytes(column);
        StringBuilder sb    = new StringBuilder();

        for (byte b : bytes) {
            sb.append((char) b);
        }

        return sb.toString();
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
