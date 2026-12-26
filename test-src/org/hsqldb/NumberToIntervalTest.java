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
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * NUMTODSINTERVAL and NUMTOYMINTERVAL keep the whole value of the number.
 */
public class NumberToIntervalTest extends TestCase {

    private static final String[] UNITS   = { "DAY", "HOUR", "MINUTE",
                                              "SECOND" };
    private static final int[]    SECONDS = { 86400, 3600, 60, 1 };
    private static final String[] VALUES  = {
        "0", "1", "-1", "0.1", "-0.1", "0.5", "-0.5", "1.5", "-1.5", "0.25",
        "0.000000001", "-0.000000001", "0.0000000004", "0.0000000005",
        "0.999999999", "0.9999999999", "-0.9999999999", "1.123456789",
        "59.999999999", "60", "3661.000000001", "86399.999999999", "86400",
        "0.7", "1.1", "2.3", "0.0001", "0.33333333333333333333",
        "0.66666666666666666666", "123456.789", "4294967297", "-4294967297.5",
        "999999.999999"
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:numbertointerval",
                                        "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String expression) throws SQLException {
        return get(expression, 1);
    }

    private String get(String expression, int index) throws SQLException {

        try (ResultSet rs = s.executeQuery("VALUES " + expression)) {
            rs.next();

            return rs.getString(index);
        }
    }

    private String getOrState(String expression) {

        try {
            return get(expression);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** the interval of a number of seconds, as a text */
    private static String interval(BigDecimal seconds) {

        BigDecimal value = seconds.setScale(9, RoundingMode.HALF_UP);
        long       units = value.abs().longValue();
        long       nanos = value.abs()
                                .subtract(BigDecimal.valueOf(units))
                                .movePointRight(9)
                                .longValue();

        return String.format("%s%d %02d:%02d:%02d.%09d",
                             value.signum() < 0 ? "-" : "", units / 86400,
                             units / 3600 % 24, units / 60 % 60, units % 60,
                             nanos);
    }

    public void testValues() throws SQLException {

        for (int i = 0; i < UNITS.length; i++) {
            try (PreparedStatement p = c.prepareStatement(
                    "VALUES NUMTODSINTERVAL(?, '" + UNITS[i] + "')")) {
                for (String value : VALUES) {
                    BigDecimal number = new BigDecimal(value);
                    String expected = interval(
                        number.multiply(BigDecimal.valueOf(SECONDS[i])));
                    String sql = "NUMTODSINTERVAL(" + value + ", '" + UNITS[i]
                                 + "')";

                    if (number.abs().longValue() * SECONDS[i]
                            >= 86400L * 1000000000L) {
                        assertEquals(sql, "22015", getOrState(sql));
                        continue;
                    }

                    assertEquals(sql, expected, get(sql));
                    assertEquals(sql, expected,
                                 get(sql.replace(value,
                                                 "CAST(" + value
                                                 + " AS DECIMAL(40, 20))")));

                    // the same number, also as DOUBLE
                    if (value.length() < 14) {
                        assertEquals(sql, expected,
                                     get(sql.replace(value, value + "E0")));
                        p.setDouble(1, number.doubleValue());

                        try (ResultSet rs = p.executeQuery()) {
                            rs.next();
                            assertEquals(sql, expected, rs.getString(1));
                        }
                    }
                }
            }
        }
    }

    /** the guide says that the function works in the same way as CAST */
    public void testSameAsCast() throws SQLException {

        for (String value : VALUES) {
            BigDecimal number = new BigDecimal(value);

            if (number.scale() > 9) {
                continue;
            }

            assertEquals(value, "TRUE",
                         get("NUMTODSINTERVAL(" + value + ", 'SECOND') = CAST("
                             + value + " AS INTERVAL DAY(9) TO SECOND(9))"));
        }

        for (String unit : UNITS) {
            for (int i = -3; i < 100; i += 7) {
                assertEquals("TRUE",
                             get("NUMTODSINTERVAL(" + i + ", '" + unit
                                 + "') = CAST(" + i + " AS INTERVAL " + unit
                                 + "(9))"));
            }
        }

        for (int i = -30; i < 300; i += 7) {
            assertEquals("TRUE",
                         get("NUMTOYMINTERVAL(" + i
                             + ", 'MONTH') = CAST(" + i
                             + " AS INTERVAL MONTH(9))"));
            assertEquals("TRUE",
                         get("NUMTOYMINTERVAL(" + i
                             + ", 'YEAR') = CAST(" + i
                             + " AS INTERVAL YEAR(9))"));
        }
    }

    public void testUse() throws SQLException {

        assertEquals("2020-01-31 10:20:30.250000000",
                     get("TIMESTAMP '2020-01-31 10:20:30'"
                         + " + NUMTODSINTERVAL(0.25, 'SECOND')"));
        assertEquals("2020-01-31 10:20:29.750000000",
                     get("TIMESTAMP '2020-01-31 10:20:30'"
                         + " + NUMTODSINTERVAL(-0.25, 'SECOND')"));
        assertEquals("0.250000000",
                     get("EXTRACT(SECOND FROM NUMTODSINTERVAL(0.25,"
                         + " 'SECOND'))"));
        assertEquals("0 00:00:01.000000000",
                     get("NUMTODSINTERVAL(-0.25, 'SECOND') * -4"));
        assertEquals("0 08:00:00.000000000",
                     get("NUMTODSINTERVAL(1E0/3, 'DAY')"));
        assertEquals("TRUE",
                     get("NUMTODSINTERVAL(0.5, 'SECOND')"
                         + " > NUMTODSINTERVAL(0.25, 'SECOND')"));
        s.execute("CREATE TABLE t(n DECIMAL(10, 3), i INTERVAL SECOND(6, 3)"
                  + " GENERATED ALWAYS AS (CAST(NUMTODSINTERVAL(n, 'SECOND')"
                  + " AS INTERVAL SECOND(6, 3))))");
        s.execute("INSERT INTO t(n) VALUES (1.5), (-0.001)");
        assertEquals("1.500", get("(1, (SELECT MAX(i) FROM t))", 2));
        assertEquals("-0.001", get("(1, (SELECT MIN(i) FROM t))", 2));
    }

    public void testLimits() throws SQLException {

        assertEquals("999999999 23:59:59.136000000",
                     get("NUMTODSINTERVAL(999999999.99999, 'DAY')"));
        assertEquals("-999999999 00:00:00.000000000",
                     get("NUMTODSINTERVAL(-999999999, 'DAY')"));
        assertEquals("83333333-03", get("NUMTOYMINTERVAL(999999999, 'MONTH')"));
        assertEquals("999999999-06",
                     get("NUMTOYMINTERVAL(999999999.5, 'YEAR')"));
        assertEquals("0 00:00:00.000000000",
                     get("NUMTODSINTERVAL(1E-300, 'DAY')"));
        s.execute("SET DATABASE SQL DOUBLE NAN FALSE");

        for (String unit : UNITS) {
            for (String value : new String[] {
                "1E300", "-1E300", "1E0/0E0", "-1E0/0E0", "0E0/0E0",
                "9223372036854775807", "-9223372036854775808",
                "99999999999999999999999999", "86400000000000.0",
                "-86400000000000"
            }) {
                String sql = "NUMTODSINTERVAL(" + value + ", '" + unit + "')";

                assertEquals(sql, "22015", getOrState(sql));
            }
        }

        for (String unit : new String[]{ "YEAR", "MONTH" }) {
            for (String value : new String[] {
                "1E300", "-1E300", "1E0/0E0", "-1E0/0E0", "0E0/0E0",
                "9223372036854775807", "12000000000"
            }) {
                String sql = "NUMTOYMINTERVAL(" + value + ", '" + unit + "')";

                assertEquals(sql, "22015", getOrState(sql));
            }
        }
    }
}
