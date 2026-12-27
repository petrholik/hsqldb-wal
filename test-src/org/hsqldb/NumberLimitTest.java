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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.NumberType;

/**
 * A number with a fraction is converted to an integer type when the number
 * without the fraction is in the range of the type.
 */
@ForSubject(NumberType.class)
public class NumberLimitTest extends WaitTestCase {

    private static final String[] TYPES = {
        "TINYINT", "SMALLINT", "INTEGER", "BIGINT"
    };
    private static final long[] MAX = {
        Byte.MAX_VALUE, Short.MAX_VALUE, Integer.MAX_VALUE, Long.MAX_VALUE
    };
    private static final String[] DISTANCES = {
        "-1000", "-1", "-0.999999", "-0.5", "-0.4", "-0.000001", "0",
        "0.000001", "0.4", "0.5", "0.999999", "1", "1.000001", "1.5", "1000"
    };

    private String getResult(String sql) {

        try {
            return get(s, sql);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** The result for a value that is converted by removing its fraction. */
    private static String truncate(BigDecimal value, long max,
                                   RoundingMode mode) {

        BigInteger n = value.setScale(0, mode).toBigInteger();

        return n.compareTo(BigInteger.valueOf(max)) > 0
               || n.compareTo(BigInteger.valueOf(-max - 1)) < 0 ? "22003"
                                                               : n.toString();
    }

    private void checkValue(StringBuilder errors, int type, String source,
                            String literal,
                            String expected) throws SQLException {

        String   name = TYPES[type];
        String[] sql  = {
            "SELECT CAST(" + literal + " AS " + name + ") FROM one",
            "SELECT CAST(v AS " + name + ") FROM c",
            "SELECT a FROM r", "SELECT a FROM r"
        };

        s.execute("DROP TABLE c IF EXISTS");
        s.execute("CREATE TABLE c(v " + source + ")");
        s.execute("INSERT INTO c VALUES (" + literal + ")");

        for (int i = 0; i < sql.length; i++) {
            String result = null;

            if (i >= 2) {
                s.execute("DROP TABLE r IF EXISTS");
                s.execute("CREATE TABLE r(a " + name + ")");

                try {
                    s.execute("INSERT INTO r "
                              + (i == 2 ? "SELECT v FROM c"
                                        : "VALUES (" + literal + ")"));
                } catch (SQLException e) {
                    result = e.getSQLState();
                }
            }

            if (result == null) {
                result = getResult(sql[i]);
            }

            if (!result.equals(expected)) {
                errors.append(name).append(" <- ").append(literal)
                .append(" way ").append(i).append(": ").append(result)
                .append(", expected ").append(expected).append('\n');
            }
        }
    }

    private void checkRange(boolean isTruncated) throws SQLException {

        StringBuilder errors = new StringBuilder();
        RoundingMode  mode   = isTruncated ? RoundingMode.DOWN
                                           : RoundingMode.HALF_EVEN;

        s.execute("DROP TABLE one IF EXISTS");
        s.execute("CREATE TABLE one(i INTEGER)");
        s.execute("INSERT INTO one VALUES (1)");

        for (int type = 0; type < TYPES.length; type++) {
            for (String text : DISTANCES) {
                BigDecimal distance = new BigDecimal(text);
                BigDecimal high     = BigDecimal.valueOf(MAX[type])
                    .add(distance);
                BigDecimal low      = BigDecimal.valueOf(-MAX[type] - 1)
                    .subtract(distance);

                for (BigDecimal value : new BigDecimal[]{ high, low }) {
                    checkValue(errors, type, "DECIMAL(30,6)",
                               value.toPlainString(),
                               truncate(value, MAX[type], RoundingMode.DOWN));

                    // the value of the nearest DOUBLE
                    BigDecimal d = new BigDecimal(value.doubleValue());

                    checkValue(errors, type, "DOUBLE",
                               value.toPlainString() + "E0",
                               truncate(d, MAX[type], mode));
                }
            }
        }

        assertEquals("", errors.toString());
    }

    public void testRange() throws Exception {
        open("LOCKS");
        checkRange(true);
    }

    /** A DOUBLE is rounded when SQL CONVERT TRUNCATE is FALSE. */
    public void testRounding() throws Exception {
        open("LOCKS");
        s.execute("SET DATABASE SQL CONVERT TRUNCATE FALSE");
        checkRange(false);
    }

    /** The smallest BIGINT is exact as a DOUBLE, the largest is not. */
    public void testSmallestBigint() throws Exception {

        String min = "-9223372036854775808";

        open("LOCKS");
        s.execute("CREATE TABLE d(id INTEGER, d DOUBLE, b BIGINT)");
        s.execute("INSERT INTO d VALUES (1, " + min + "E0, " + min + ")");
        assertEquals(min + " " + min + " TRUE",
                     get(s, "SELECT CAST(d AS BIGINT), b, "
                         + "CAST(d AS BIGINT) = b FROM d"));
        s.execute("UPDATE d SET b = 0");
        s.execute("UPDATE d SET b = d");
        assertEquals(min, get(s, "SELECT b FROM d"));
        assertEquals(min, get(s, "SELECT CAST('" + min + "E0' AS BIGINT) "
                              + "FROM d"));
        assertEquals(min, get(s, "SELECT CAST('-9.223372036854775808E18' "
                              + "AS BIGINT) FROM d"));
        s.execute("UPDATE d SET d = 9223372036854775807E0");
        assertEquals("22003", getResult("SELECT CAST(d AS BIGINT) FROM d"));

        // the next smaller DOUBLE
        s.execute("UPDATE d SET d = -9223372036854777856E0");
        assertEquals("22003", getResult("SELECT CAST(d AS BIGINT) FROM d"));

        for (String d : new String[] { "1E300", "-1E300" }) {
            s.execute("UPDATE d SET d = " + d);
            assertEquals("22003",
                         getResult("SELECT CAST(d AS BIGINT) FROM d"));
        }
    }

    /** The same limits hold for getLong, getInt, getShort and getByte. */
    public void testResultSet() throws Exception {

        open("LOCKS");
        s.execute("CREATE TABLE g(id INTEGER, d DOUBLE, n DECIMAL(30,6))");

        for (int type = 0; type < TYPES.length; type++) {
            for (String text : DISTANCES) {
                BigDecimal distance = new BigDecimal(text);

                for (int sign = -1; sign <= 1; sign += 2) {
                    BigDecimal value = sign > 0
                        ? BigDecimal.valueOf(MAX[type]).add(distance)
                        : BigDecimal.valueOf(-MAX[type] - 1)
                            .subtract(distance);

                    s.execute("DELETE FROM g");

                    try (PreparedStatement p = admin.prepareStatement(
                            "INSERT INTO g VALUES (1, ?, ?)")) {
                        p.setDouble(1, value.doubleValue());
                        p.setBigDecimal(2, value);
                        p.executeUpdate();
                    }

                    for (int column = 2; column <= 3; column++) {
                        BigDecimal v = column == 2
                                       ? new BigDecimal(value.doubleValue())
                                       : value;
                        String expected = truncate(v, MAX[type],
                                                   RoundingMode.DOWN);

                        assertEquals(TYPES[type] + " " + value + " " + column,
                                     expected.equals("22003") ? "42561"
                                                              : expected,
                                     getNumber(type, column));
                    }
                }
            }
        }
    }

    private String getNumber(int type, int column) throws SQLException {

        try (ResultSet rs = s.executeQuery("SELECT * FROM g")) {
            rs.next();

            switch (type) {

                case 0 :
                    return String.valueOf(rs.getByte(column));

                case 1 :
                    return String.valueOf(rs.getShort(column));

                case 2 :
                    return String.valueOf(rs.getInt(column));

                default :
                    return String.valueOf(rs.getLong(column));
            }
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    public void testParameters() throws Exception {

        open("LOCKS");
        s.execute("CREATE TABLE p(b BIGINT, i INTEGER)");

        try (PreparedStatement p =
                admin.prepareStatement("INSERT INTO p VALUES (?, ?)")) {
            p.setDouble(1, Long.MIN_VALUE);
            p.setBigDecimal(2, new BigDecimal("2147483647.9"));
            p.executeUpdate();
            p.setBigDecimal(1, new BigDecimal("-9223372036854775808.9"));
            p.setBigDecimal(2, new BigDecimal("-2147483648.9"));
            p.executeUpdate();
            p.setBigDecimal(1, new BigDecimal("9223372036854775807.9"));
            p.setObject(2, 2147483647.9);
            p.executeUpdate();

            for (Object value : new Object[] {
                new BigDecimal("9223372036854775808"),
                new BigDecimal("-9223372036854775809"),
                (double) Long.MAX_VALUE, 1e300, -1e300,
                new BigInteger("9223372036854775808")
            }) {
                try {
                    p.setObject(1, value);
                    p.executeUpdate();
                    fail(value.toString());
                } catch (SQLException e) {
                    assertEquals(e.toString(), "22003", e.getSQLState());
                }
            }
        }

        assertEquals("-9223372036854775808 -2147483648 "
                     + "-9223372036854775808 2147483647 "
                     + "9223372036854775807 2147483647",
                     get(s, "SELECT * FROM p ORDER BY b, i"));
    }
}
