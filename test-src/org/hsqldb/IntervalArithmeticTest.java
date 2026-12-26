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

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.IntervalType;

/**
 * The results of the operators and of the aggregate functions of intervals.
 * The expected results are calculated with BigDecimal from the months or the
 * seconds of the operands.
 */
@ForSubject(IntervalType.class)
public class IntervalArithmeticTest extends TestCase {

    // type, value, months
    private static final String[][] months = {
        { "YEAR", "0", "0" }, { "YEAR", "2", "24" }, { "YEAR", "-99",
                                                       "-1188" },
        { "YEAR TO MONTH", "1-11", "23" }, { "YEAR TO MONTH", "-0-01",
                                             "-1" },
        { "YEAR TO MONTH", "99-11", "1199" }, { "MONTH", "5", "5" },
        { "MONTH", "-99", "-99" }, { "YEAR(9)", "999999999", "11999999988" }
    };

    // type, value, seconds
    private static final String[][] seconds = {
        { "DAY", "0", "0" }, { "DAY", "99", "8553600" }, { "DAY", "-1",
                                                           "-86400" },
        { "DAY(9)", "-999999999", "-86399999913600" },
        { "DAY TO HOUR", "1 23", "169200" }, { "DAY TO MINUTE", "-1 23:59",
                                               "-172740" },
        { "DAY TO SECOND(3)", "-99 23:59:59.999", "-8639999.999" },
        { "HOUR", "99", "356400" }, { "HOUR TO MINUTE", "-0:01", "-60" },
        { "HOUR TO SECOND(6)", "0:00:00.000001", "0.000001" },
        { "MINUTE", "-99", "-5940" }, { "MINUTE TO SECOND(2)", "0:59.75",
                                        "59.75" },
        { "SECOND(2,1)", "-0.5", "-0.5" }, { "SECOND(3,9)", "-999.999999999",
                                             "-999.999999999" },
        { "SECOND(2,0)", "99", "99" }, { "SECOND(12,3)", "999999999999.999",
                                         "999999999999.999" }
    };
    private static final String[] fields = {
        "YEAR", "MONTH", "DAY", "HOUR", "MINUTE", "SECOND"
    };
    private static final long[]   factors = { 12, 1, 86400, 3600, 60, 1 };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + "intervalarithmetic", "SA", "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString().trim();
    }

    private void assertValue(String expected, String expression)
    throws SQLException {
        assertEquals(expression, expected,
                     query("SELECT " + expression + " FROM (VALUES (1)) x"));
    }

    private void assertFails(String state, String expression) {

        try {
            fail(expression + " "
                 + query("SELECT " + expression + " FROM (VALUES (1)) x"));
        } catch (SQLException e) {
            assertEquals(expression + e, state, e.getSQLState());
        }
    }

    private static int firstField(String type) {

        for (int i = 0; i < fields.length; i++) {
            if (type.startsWith(fields[i])) {
                return i;
            }
        }

        throw new IllegalArgumentException(type);
    }

    private static int lastField(String type) {

        int to = type.indexOf(" TO ");

        return firstField(to < 0
                          ? type
                          : type.substring(to + 4));
    }

    /** the months or the seconds of the text of an interval */
    private static BigDecimal parse(String text, int first) {

        boolean negative = text.startsWith("-");
        BigDecimal value = BigDecimal.ZERO;
        String[] parts   = text.substring(negative
                                          ? 1
                                          : 0).split("[-: ]");

        for (int i = 0; i < parts.length; i++) {
            value = value.add(new BigDecimal(parts[i]).multiply(
                BigDecimal.valueOf(factors[first + i])));
        }

        return negative
               ? value.negate()
               : value;
    }

    private static void assertNumber(
            String message,
            BigDecimal expected,
            BigDecimal value) {
        assertEquals(message + " " + expected + " " + value, 0,
                     expected.compareTo(value));
    }

    private void checkSums(String[][] values) throws SQLException {

        for (String[] a : values) {
            for (String[] b : values) {
                String x     = "INTERVAL '" + a[1] + "' " + a[0];
                String y     = "INTERVAL '" + b[1] + "' " + b[0];
                int    first = Math.min(firstField(a[0]), firstField(b[0]));
                BigDecimal m = new BigDecimal(a[2]);
                BigDecimal n = new BigDecimal(b[2]);

                // the first field of the result has at most 9 digits, unless
                // an operand has more
                BigDecimal limit = BigDecimal.valueOf(factors[first]).multiply(
                    BigDecimal.TEN.pow((x + y).contains("(12")
                                       ? 12
                                       : 9));

                for (String operator : new String[]{ " + ", " - " }) {
                    String     expression = x + operator + y;
                    BigDecimal expected   = operator.equals(" + ")
                                            ? m.add(n)
                                            : m.subtract(n);

                    if (expected.abs().compareTo(limit) >= 0) {
                        assertFails("22015", expression);
                        continue;
                    }

                    // constants and columns
                    for (String sql : new String[]{
                        "SELECT " + expression + " FROM (VALUES (1)) v",
                        "SELECT x" + operator + "y FROM (VALUES (" + x + ", "
                        + y + ")) v(x, y)" }) {
                        assertNumber(sql, expected, parse(query(sql), first));
                    }
                }
            }
        }
    }

    public void testSums() throws Exception {
        checkSums(months);
        checkSums(seconds);
    }

    public void testNegation() throws Exception {

        for (String[][] values : new String[][][]{ months, seconds }) {
            for (String[] value : values) {
                String     x        = "INTERVAL '" + value[1] + "' " + value[0];
                int        first    = firstField(value[0]);
                BigDecimal expected = new BigDecimal(value[2]).negate();
                String     from     = " FROM (VALUES (" + x + ")) v(x)";

                assertNumber(x, expected,
                             parse(query("SELECT -" + x + from), first));
                assertNumber(x, expected,
                             parse(query("SELECT -x" + from), first));
                assertNumber(x, expected.negate(),
                             parse(query("SELECT -(-x)" + from), first));
                assertNumber(x, expected.abs(),
                             parse(query("SELECT ABS(-x)" + from), first));
                assertEquals(x, "1", query("SELECT 1" + from
                                           + " WHERE x + -x = -x + x AND"
                                           + " -x - -x = x - x"));
            }
        }

        assertValue("2020-01-29",
                    "DATE '2020-01-31' + -INTERVAL '2' DAY");
        assertValue("2019-10-23 00:00:00",
                    "TIMESTAMP '2020-01-31 00:00:00' + -100 DAY");
        assertValue("2020-05-10 00:00:00",
                    "TIMESTAMP '2020-01-31 00:00:00' - -100 DAY");
        assertValue(null + "", "-CAST(NULL AS INTERVAL DAY)");
        assertFails("42563", "-TRUE");
        assertFails("42563", "-DATE '2020-01-01'");
    }

    private void checkProducts(String[][] values) throws SQLException {

        String[] numbers = { "1", "-1", "2", "0.5", "-1.25", "0", "7" };

        for (String[] value : values) {
            String     x       = "INTERVAL '" + value[1] + "' " + value[0];
            int        first   = firstField(value[0]);
            int        last    = lastField(value[0]);
            BigDecimal units   = new BigDecimal(value[2]);
            int        digits  = value[0].contains("(12")
                                 ? 12
                                 : 9;
            int        comma   = value[0].indexOf(',');
            int        scale   = last < 5
                                 ? 0
                                 : Integer.parseInt(
                                     value[0].substring(
                                         comma < 0
                                         ? value[0].lastIndexOf('(') + 1
                                         : comma + 1,
                                         value[0].length() - 1));
            BigDecimal limit = BigDecimal.valueOf(factors[first]).multiply(
                BigDecimal.TEN.pow(digits));
            BigDecimal unit = BigDecimal.valueOf(factors[last]);

            for (String number : numbers) {
                BigDecimal n = new BigDecimal(number);

                for (int i = 0; i < 3; i++) {
                    String expression = i == 0
                                        ? x + " * " + number
                                        : i == 1
                                          ? number + " * " + x
                                          : x + " / " + number;

                    if (i == 2 && n.signum() == 0) {
                        assertFails("22012", expression);
                        continue;
                    }

                    BigDecimal expected = i == 2
                                          ? units.divide(n, 9,
                                                         RoundingMode.DOWN)
                                          : units.multiply(n).setScale(9,
                                              RoundingMode.HALF_DOWN);

                    // only the fields of the type
                    expected = expected.divide(unit, scale,
                                               RoundingMode.DOWN).multiply(
                                                   unit);

                    if (expected.abs().compareTo(limit) >= 0) {
                        assertFails("22015", expression);
                        continue;
                    }

                    assertNumber(expression, expected,
                                 parse(query("SELECT " + expression
                                             + " FROM (VALUES (1)) v"), first));
                }
            }
        }
    }

    public void testProducts() throws Exception {

        checkProducts(months);
        checkProducts(seconds);
        assertFails("42562", "INTERVAL '1' DAY * INTERVAL '1' DAY");
        assertFails("42562", "1 / INTERVAL '1' DAY");
        assertFails("42562", "INTERVAL '1' DAY + 1");
    }

    public void testQuotients() throws Exception {

        for (String[][] values : new String[][][]{ months, seconds }) {
            for (String[] a : values) {
                for (String[] b : values) {
                    String x = "INTERVAL '" + a[1] + "' " + a[0];
                    String y = "INTERVAL '" + b[1] + "' " + b[0];
                    BigDecimal n = new BigDecimal(b[2]);

                    if (n.signum() == 0) {
                        assertFails("22012", x + " / " + y);
                        continue;
                    }

                    BigDecimal expected = new BigDecimal(a[2]).divide(
                        n,
                        values == months
                        ? 0
                        : 9,
                        RoundingMode.DOWN);

                    for (String sql : new String[]{
                        "SELECT " + x + " / " + y + " FROM (VALUES (1)) v",
                        "SELECT x / y FROM (VALUES (" + x + ", " + y
                        + ")) v(x, y)" }) {
                        assertNumber(sql, expected,
                                     new BigDecimal(query(sql)));
                    }
                }
            }
        }

        // the result is a number
        assertValue("3", "INTERVAL '1' YEAR / INTERVAL '6' MONTH + 1");
        assertValue("25.500000000",
                    "1 + INTERVAL '49' HOUR / INTERVAL '2' HOUR");
        assertValue(null + "",
                    "INTERVAL '1' DAY / CAST(NULL AS INTERVAL DAY)");
    }

    public void testMonthsAndSeconds() throws Exception {

        String day   = "INTERVAL '1' DAY";
        String month = "INTERVAL '1' MONTH";

        for (String[] pair : new String[][]{ { day, month }, { month, day } }) {
            for (String operator : new String[]{ " + ", " - ", " / ",
                                                 " * " }) {
                assertFails("42562", pair[0] + operator + pair[1]);
            }

            assertFails("42562", "CASE WHEN RAND() < 2 THEN " + pair[0]
                                 + " ELSE " + pair[1] + " END");
            assertFails("42562", "COALESCE(" + pair[0] + ", " + pair[1] + ")");

            try {
                query("VALUES (" + pair[0] + "), (" + pair[1] + ")");
                fail(pair[0]);
            } catch (SQLException e) {
                assertEquals("42562", e.getSQLState());
            }

            try {
                query("SELECT " + pair[0] + " FROM (VALUES (1)) x UNION SELECT "
                      + pair[1] + " FROM (VALUES (1)) x");
                fail(pair[0]);
            } catch (SQLException e) {
                assertEquals("42562", e.getSQLState());
            }
        }
    }

    public void testAggregates() throws Exception {

        for (String[][] values : new String[][][]{ months, seconds }) {
            for (String[] value : values) {
                for (int count = 1; count < 5; count++) {
                    BigDecimal units = new BigDecimal(value[2]);
                    BigDecimal sum   =
                        units.multiply(BigDecimal.valueOf(count));
                    int        first = firstField(value[0]);
                    String     from  = " FROM t, UNNEST(SEQUENCE_ARRAY(1, "
                                       + count + ", 1))";

                    st.execute("CREATE TABLE t(i INTERVAL " + value[0] + ")");
                    st.execute("INSERT INTO t VALUES (INTERVAL '" + value[1]
                               + "' " + value[0] + ")");
                    assertNumber(value[1] + " " + count, units,
                                 parse(query("SELECT AVG(i)" + from), first));

                    if (count > 1 && (value[0].contains("(9")
                                      || value[0].contains("(12"))) {
                        try {
                            query("SELECT SUM(i)" + from);
                            fail(value[1]);
                        } catch (SQLException e) {
                            assertEquals("22015", e.getSQLState());
                        }
                    } else {
                        assertNumber(value[1] + " " + count, sum,
                                     parse(query("SELECT SUM(i)" + from),
                                           first));
                    }

                    st.execute("DROP TABLE t");
                }
            }
        }
    }

    public void testCasts() throws Exception {

        String[][] casts = {
            { "'1.57' SECOND", "1.57", "1" }, { "'-1.57' SECOND", "-1.57",
                                                "-1" },
            { "'-0.57' SECOND", "-0.57", "0" }, { "'90' MINUTE", "90.00",
                                                  "90" },
            { "'1:30' HOUR TO MINUTE", "1.50", "1" },
            { "'0:01.5' MINUTE TO SECOND", "0.02", "0" },
            { "'0:03' MINUTE TO SECOND", "0.05", "0" },
            { "'-1:30' MINUTE TO SECOND", "-1.50", "-1" },
            { "'2 12' DAY TO HOUR", "2.50", "2" },
            { "'1-06' YEAR TO MONTH", "1.50", "1" }, { "'-18' MONTH",
                                                       "-18.00", "-18" }
        };

        for (String[] cast : casts) {
            String x = "CAST(INTERVAL " + cast[0] + " AS ";

            assertValue(cast[1], x + "DECIMAL(9,2))");
            assertValue(cast[1], x + "NUMERIC(9,2))");
            assertValue(cast[2], x + "INTEGER)");
            assertValue(cast[2], x + "BIGINT)");
            assertEquals(cast[0], Double.parseDouble(cast[1]),
                         Double.parseDouble(query("SELECT " + x
                                 + "DOUBLE) FROM (VALUES (1)) v")), 0.006);
        }

        assertValue("999999999999.123456789",
                    "CAST(INTERVAL '999999999999.123456789' SECOND(12,9) AS"
                    + " DECIMAL(24,9))");
        assertFails("22003", "CAST(INTERVAL '99' DAY AS DECIMAL(1))");
        assertValue("23",
                    "CAST(CAST(INTERVAL '1-11' YEAR TO MONTH AS INTERVAL"
                    + " MONTH) AS INT)");
    }

    /** the longest differences of datetime values */
    public void testDifferences() throws Exception {

        String[] parts = { "YEAR", "MONTH", "WEEK", "DAY", "HOUR", "MINUTE",
                           "SECOND", "MILLISECOND" };
        String[] results = { "9998", "119987", "521723", "3652058",
                             "87649415", "5258964959", "315537897599",
                             "315537897599000" };

        try (PreparedStatement ps = connection.prepareStatement(
                 "SELECT DATEDIFF('SECOND', a, b) FROM (VALUES (CAST(? AS"
                 + " TIMESTAMP), CAST(? AS TIMESTAMP))) x(a, b)")) {
            ps.setString(1, "0001-01-01 00:00:00");
            ps.setString(2, "9999-12-31 23:59:59");

            try (ResultSet rs = ps.executeQuery()) {
                rs.next();

                results[6] = rs.getString(1);
            }
        }

        BigInteger all = new BigInteger(results[6]);

        assertTrue(all.toString(), all.bitLength() > 38);

        results[5] = all.divide(BigInteger.valueOf(60)).toString();
        results[4] = all.divide(BigInteger.valueOf(3600)).toString();
        results[3] = all.divide(BigInteger.valueOf(86400)).toString();
        results[7] = all + "000";

        String a = "TIMESTAMP '0001-01-01 00:00:00'";
        String b = "TIMESTAMP '9999-12-31 23:59:59'";

        for (int i = 0; i < parts.length; i++) {
            if (parts[i].equals("WEEK")) {
                continue;
            }

            assertValue(results[i],
                        "DATEDIFF('" + parts[i] + "', " + a + ", " + b + ")");
            assertValue("-" + results[i],
                        "DATEDIFF('" + parts[i] + "', " + b + ", " + a + ")");
        }
    }
}
