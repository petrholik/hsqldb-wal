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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;

import org.hsqldb.testbase.ForSubject;

/**
 * ROUND, TRUNC, TRUNCATE, POWER and calculations with an INTERVAL use the
 * fraction of a number that is given as a parameter.
 */
@ForSubject(FunctionCustom.class)
public class FractionParameterTest extends WaitTestCase {

    /** The parameter is at the place of #. */
    private static final String[] NUMBERS = {
        "ROUND(#)", "ROUND(#, 0)", "ROUND(#, 1)", "ROUND(#, 2)",
        "ROUND(#, 5)", "ROUND(#, -1)", "ROUND(#, n)", "ROUND(#, -n)",
        "TRUNC(#)", "TRUNC(#, 0)", "TRUNC(#, 1)", "TRUNC(#, 2)",
        "TRUNC(#, 5)", "TRUNC(#, -1)", "TRUNC(#, n)", "TRUNC(#, -n)",
        "TRUNCATE(#, 0)", "TRUNCATE(#, 1)", "TRUNCATE(#, 2)",
        "TRUNCATE(#, 5)", "TRUNCATE(#, -1)", "TRUNCATE(#, n)",
        "ROUND(#) + d", "d + ROUND(#)", "i - ROUND(#, 1)",
        "TRUNC(#) * i", "i + TRUNC(#, 1)",
        "CASE WHEN d < ROUND(#) THEN 1 ELSE 2 END",
        "CASE WHEN ROUND(#, 1) >= i THEN 1 ELSE 2 END",
        "ABS(ROUND(#, 1))", "ROUND(ROUND(#, 2), 1)", "ROUND(ABS(#), 1)",
        "CAST(ROUND(#, 1) AS DECIMAL(20, 4))"
    };
    private static final String[] POWERS = {
        "POWER(#, 1)", "POWER(#, 2)", "POWER(2, #)", "POWER(#, i)",
        "POWER(#, 2.0)", "POWER(#, d)", "POWER(d, #)", "POWER(1.5E0, #)",
        "POWER(1 + 1, #)"
    };
    private static final String[] INTERVALS = {
        "INTERVAL '2' DAY * #", "# * INTERVAL '2' DAY",
        "INTERVAL '200' SECOND(3) / #", "s * #", "# * s", "s / #",
        "INTERVAL '10' MONTH * #", "# * INTERVAL '1-2' YEAR TO MONTH",
        "TIMESTAMP '2020-02-29 10:11:12' + # * s",
        "TIMESTAMP '2020-02-29 10:11:12' - s * #"
    };
    private static final String[] VALUES = {
        "2.555", "-2.555", "0.5", "-0.5", "1.5", "2.5", "15", "-14.95",
        "0.049", "1", "123456789.987654321"
    };

    private Object getValue(PreparedStatement p) throws SQLException {

        try (ResultSet rs = p.executeQuery()) {
            rs.next();

            return rs.getObject(1);
        }
    }

    private void checkAll(String[] templates,
                          String[] values) throws SQLException {

        StringBuilder errors = new StringBuilder();

        for (String template : templates) {
            String sql = "SELECT " + template + " FROM f";

            try (PreparedStatement p =
                    admin.prepareStatement(sql.replace('#', '?'))) {
                for (String value : values) {
                    Object     expected;
                    BigDecimal number = new BigDecimal(value);

                    try (PreparedStatement q = admin.prepareStatement(
                            sql.replace("#", "CAST(" + value
                                        + " AS DECIMAL(30, 10))"))) {
                        expected = getValue(q);
                    }

                    for (int i = 0; i < 5; i++) {
                        switch (i) {

                            case 0 :
                                p.setBigDecimal(1, number);
                                break;

                            case 1 :
                                p.setObject(1, number);
                                break;

                            case 2 :
                                p.setDouble(1, number.doubleValue());
                                break;

                            case 3 :
                                p.setObject(1, number.doubleValue());
                                break;

                            default :
                                p.setObject(1, value);
                        }

                        Object result = getValue(p);

                        if (!isEqual(expected, result)) {
                            errors.append(template).append(' ').append(value)
                            .append(" way ").append(i).append(": ")
                            .append(result).append(", expected ")
                            .append(expected).append('\n');
                        }
                    }
                }
            } catch (SQLException e) {
                errors.append(template).append(": ").append(e).append('\n');
            }
        }

        assertEquals("", errors.toString());
    }

    private static boolean isEqual(Object expected, Object result) {

        if (expected instanceof Double) {
            return Math.abs((Double) expected - (Double) result)
                   <= Math.abs((Double) expected) * 1E-12;
        } else if (expected instanceof Number) {
            return new BigDecimal(expected.toString()).compareTo(
                new BigDecimal(result.toString())) == 0;
        }

        return expected.equals(result);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        open("LOCKS");
        s.execute("CREATE TABLE f(i INTEGER, d DECIMAL(6,2), n INTEGER, "
                  + "s INTERVAL SECOND(6,3))");
        s.execute("INSERT INTO f VALUES (2, 1.25, 1, "
                  + "INTERVAL '100.5' SECOND(6,3))");
    }

    public void testRound() throws Exception {
        checkAll(NUMBERS, VALUES);
    }

    public void testPower() throws Exception {
        checkAll(POWERS, new String[] {
            "2.555", "0.5", "1.5", "3", "0.049", "10"
        });

        // both arguments
        try (PreparedStatement p =
                admin.prepareStatement("SELECT POWER(?, ?) FROM f")) {
            p.setDouble(1, 2.25);
            p.setBigDecimal(2, new BigDecimal("0.5"));
            assertEquals(1.5, getValue(p));
            p.setInt(1, 3);
            p.setLong(2, 4);
            assertEquals(81.0, getValue(p));
            p.setObject(1, null);
            assertNull(getValue(p));
        }
    }

    public void testInterval() throws Exception {
        checkAll(INTERVALS, new String[] {
            "2.5", "0.5", "-1.5", "3", "0.25"
        });
    }

    /** The number of digits can be a parameter too. */
    public void testDigits() throws Exception {

        for (String name : new String[]{ "ROUND", "TRUNC", "TRUNCATE" }) {
            for (int digits = -2; digits <= 4; digits++) {
                String expected = get(s, "SELECT CAST(" + name
                    + "(CAST(155.5555 AS DECIMAL(10,4)), " + digits
                    + ") AS DECIMAL(10,4)) FROM f");

                try (PreparedStatement p = admin.prepareStatement(
                        "SELECT CAST(" + name
                        + "(?, ?) AS DECIMAL(10,4)) FROM f")) {
                    p.setBigDecimal(1, new BigDecimal("155.5555"));
                    p.setInt(2, digits);
                    assertEquals(name + " " + digits, expected,
                                 getValue(p).toString());
                }
            }
        }
    }

    public void testStatements() throws Exception {

        // the condition and the stored value use the fraction
        try (PreparedStatement p = admin.prepareStatement(
                "SELECT COUNT(*) FROM f WHERE d < ROUND(?, 1)")) {
            p.setDouble(1, 1.26);
            assertEquals(1L, getValue(p));
            p.setDouble(1, 1.24);
            assertEquals(0L, getValue(p));
        }

        try (PreparedStatement p = admin.prepareStatement(
                "UPDATE f SET d = ROUND(?, 1), i = ROUND(?), "
                + "s = s * ?")) {
            p.setDouble(1, 7.77);
            p.setDouble(2, 7.77);
            p.setBigDecimal(3, new BigDecimal("0.5"));
            assertEquals(1, p.executeUpdate());
        }

        assertEquals("8 7.80 50.250", get(s, "SELECT i, d, s FROM f"));

        // a part of a date gives the type TIMESTAMP as before
        try (PreparedStatement p = admin.prepareStatement(
                "SELECT TRUNC(?, 'MM') FROM f")) {
            p.setTimestamp(1, Timestamp.valueOf("2020-02-29 10:11:12"));
            assertEquals(Timestamp.valueOf("2020-02-01 00:00:00"),
                         getValue(p));
        }

        // values out of the range and other types are still refused
        try (PreparedStatement p =
                admin.prepareStatement("SELECT ROUND(?, 1) FROM f")) {
            for (Object value : new Object[]{ Double.NaN, 1e300, "x",
                                              new java.sql.Date(0) }) {
                try {
                    p.setObject(1, value);
                    fail(value + ": " + getValue(p));
                } catch (SQLException e) {
                    assertTrue(e.toString(),
                               "22003 22018 42561".contains(e.getSQLState()));
                }
            }
        }
    }
}
