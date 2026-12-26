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

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.IntervalType;

/**
 * Negative intervals with a fraction of a second: their sign and value are
 * kept in the text, in the .script file, in the conversions from numbers and
 * in multiplication and division.
 */
@ForSubject(IntervalType.class)
public class IntervalFractionTest extends TestCase {

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("intervalfraction").toFile();
        open();
    }

    protected void tearDown() throws Exception {

        try {
            st.execute("SHUTDOWN IMMEDIATELY");
        } catch (SQLException e) {}

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        connection = DriverManager.getConnection("jdbc:hsqldb:file:"
                + new File(dir, "db").getPath(), "SA", "");
        st         = connection.createStatement();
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

    /** the exact value, without its conversion to text */
    private static void assertDuration(
            String message,
            String expected,
            Duration value) {

        BigDecimal seconds = BigDecimal.valueOf(value.getSeconds()).add(
            BigDecimal.valueOf(value.getNano(), 9));

        assertEquals(message, 0, new BigDecimal(expected).compareTo(seconds));
    }

    public void testText() throws Exception {

        String[][] values = {
            { "'-0.5' SECOND", "-0.5" }, { "-'0.5' SECOND", "-0.5" },
            { "'0.5' SECOND", "0.5" }, { "'-1.5' SECOND", "-1.5" },
            { "'0' SECOND", "0" }, { "'-0' SECOND", "0" },
            { "'-0.0' SECOND", "0.0" }, { "'-0.000001' SECOND(2,6)",
                                          "-0.000001" },
            { "'-0:00.5' MINUTE TO SECOND", "-0:00.5" },
            { "'-0:01.5' MINUTE TO SECOND", "-0:01.5" },
            { "'-0:00:00.25' HOUR TO SECOND", "-0:00:00.25" },
            { "'-0 00:00:00.5' DAY TO SECOND", "-0 00:00:00.5" }
        };

        for (String[] value : values) {
            assertValue(value[1], "INTERVAL " + value[0]);
            assertValue(value[1], "CAST(INTERVAL " + value[0]
                                  + " AS VARCHAR(40))");
            assertValue("x" + value[1], "'x' || INTERVAL " + value[0]);
        }

        assertValue("-0.500000", "CAST('-0.5' AS INTERVAL SECOND)");
        assertValue("-0.500000",
                    "(TIMESTAMP '2020-01-01 00:00:00.3' - TIMESTAMP"
                    + " '2020-01-01 00:00:00.8') SECOND");
        assertValue("-0:00:00.500000",
                    "(TIME '10:00:00' - TIME '10:00:00.5') HOUR TO SECOND");
    }

    public void testScript() throws Exception {

        String[] tables = { "m", "c" };

        for (String table : tables) {
            st.execute("CREATE " + (table.equals("c")
                                    ? "CACHED"
                                    : "MEMORY") + " TABLE " + table
                                                + "(id INT, i INTERVAL SECOND,"
                                                + " d INTERVAL DAY TO SECOND"
                                                + " DEFAULT INTERVAL"
                                                + " '-0 00:00:00.5' DAY TO"
                                                + " SECOND, CHECK (i > INTERVAL"
                                                + " '-0.6' SECOND))");
            st.execute("INSERT INTO " + table + "(id, i) VALUES (1, INTERVAL"
                       + " '-0.5' SECOND), (2, INTERVAL '0.5' SECOND)");
        }

        // from the .log file, from the .script file and from the .data file
        for (String shutdown : new String[]{ "SHUTDOWN IMMEDIATELY",
                                             "SHUTDOWN SCRIPT",
                                             "SHUTDOWN COMPACT", "SHUTDOWN" }) {
            st.execute("SET FILES WRITE DELAY FALSE");
            st.execute(shutdown);
            open();

            for (String table : tables) {
                String message = table + " " + shutdown;

                assertEquals(message, "1",
                             query("SELECT id FROM " + table
                                   + " WHERE i < INTERVAL '0' SECOND"));
                assertEquals(message, "-0.500000 0.500000",
                             query("SELECT i FROM " + table
                                   + " ORDER BY id"));
                assertEquals(message, "2",
                             query("SELECT COUNT(*) FROM " + table
                                   + " WHERE d < INTERVAL '0' SECOND"));
            }
        }

        for (String table : tables) {
            st.execute("INSERT INTO " + table + "(id) VALUES (3)");
            assertEquals("-0 00:00:00.500000",
                         query("SELECT d FROM " + table + " WHERE id = 3"));

            try {
                st.execute("INSERT INTO " + table + "(i) VALUES (INTERVAL"
                           + " '-0.7' SECOND)");
                fail(table);
            } catch (SQLException e) {
                assertEquals("23513", e.getSQLState());
            }

            st.execute("INSERT INTO " + table
                       + "(i) VALUES (INTERVAL '-0.55' SECOND)");
        }
    }

    public void testNumbers() throws Exception {

        String[] numbers = {
            "0", "0.5", "1.5", "1.57", "0.000001", "12.999999", "2.0"
        };

        for (String number : numbers) {
            for (String sign : new String[]{ "", "-" }) {
                String type = " AS INTERVAL SECOND(3,6))";

                for (String expression : new String[]{
                    "CAST(" + sign + number + type,
                    "CAST(CAST(" + sign + number + " AS DECIMAL(12,8))" + type,
                    "CAST('" + sign + number + "'" + type,
                    "CAST(CAST(" + sign + number + " AS DOUBLE)" + type,
                    "INTERVAL '" + sign + number + "' SECOND(3,6)" }) {
                    try (ResultSet rs = st.executeQuery("SELECT " + expression
                            + " FROM (VALUES (1)) x")) {
                        rs.next();

                        // DOUBLE is not exact
                        if (expression.contains("DOUBLE")) {
                            double value = rs.getObject(1, Duration.class)
                                             .toMillis() / 1000.0;

                            assertEquals(expression,
                                         Double.parseDouble(sign + number),
                                         value, 0.0011);
                        } else {
                            assertDuration(expression, sign + number,
                                           rs.getObject(1, Duration.class));
                        }
                    }
                }
            }
        }

        assertValue("-1.5", "CAST(-1.57 AS INTERVAL SECOND(3,1))");
        assertValue("-1", "CAST(-1.57 AS INTERVAL SECOND(3,0))");
        assertValue("-0:30.5", "CAST(-30.5 AS INTERVAL MINUTE TO SECOND(1))");
    }

    public void testMultiplication() throws Exception {

        String[] seconds = { "0", "0.5", "1.5", "59.75", "90.25", "3661.5" };
        String[] factors = { "1", "2", "0.5", "1.25", "3", "0.1" };
        String[] signs   = { "", "-" };

        try (PreparedStatement multiply = connection.prepareStatement(
                 "SELECT CAST(? AS INTERVAL SECOND(9,6)) * f,"
                 + " f * CAST(? AS INTERVAL SECOND(9,6)),"
                 + " CAST(? AS INTERVAL SECOND(9,6)) / f FROM (VALUES"
                 + " (CAST(? AS DECIMAL(9,3)))) x(f)")) {
            for (String second : seconds) {
                for (String factor : factors) {
                    for (String s1 : signs) {
                        for (String s2 : signs) {
                            BigDecimal x = new BigDecimal(s1 + second);
                            BigDecimal y = new BigDecimal(s2 + factor);
                            Duration   d = Duration.ofMillis(
                                x.movePointRight(3).longValueExact());

                            multiply.setObject(1, d);
                            multiply.setObject(2, d);
                            multiply.setObject(3, d);
                            multiply.setBigDecimal(4, y);

                            try (ResultSet rs = multiply.executeQuery()) {
                                String message = x + " " + y;

                                rs.next();
                                assertDuration(message,
                                               x.multiply(y).toPlainString(),
                                               rs.getObject(1, Duration.class));
                                assertDuration(message,
                                               x.multiply(y).toPlainString(),
                                               rs.getObject(2, Duration.class));
                                assertEquals(message,
                                             x.doubleValue() / y.doubleValue(),
                                             rs.getObject(3, Duration.class)
                                               .toMillis() / 1000.0, 0.0011);
                            }
                        }
                    }
                }
            }
        }

        assertValue("-1.5", "INTERVAL '1.5' SECOND * -1");
        assertValue("-1:52", "INTERVAL '1:30' MINUTE TO SECOND * -1.25");
        assertValue("2019-12-31 23:59:58.5",
                    "TIMESTAMP '2020-01-01 00:00:00' + INTERVAL '0.5' SECOND *"
                    + " -3");
    }
}
