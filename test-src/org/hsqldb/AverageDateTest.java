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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.math.BigInteger;
import java.util.Random;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * AVG and MEDIAN of dates, timestamps and times.
 */
@ForSubject(SetFunctionValueAggregate.class)
public class AverageDateTest extends TestCase {

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:averagedate",
                "SA", "");
        st         = connection.createStatement();

        st.execute("SET TIME ZONE INTERVAL '0:00' HOUR TO MINUTE");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(i == count
                                                      ? ";"
                                                      : ",");
                }
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString();
    }

    /** AVG and MEDIAN of values */
    private void assertAverage(String expected, String type, String... values)
    throws SQLException {

        StringBuilder sb = new StringBuilder();

        for (String value : values) {
            sb.append(sb.length() == 0
                      ? ""
                      : ", ").append('(').append(value == null
                                                 ? "CAST(NULL AS " + type + ")"
                                                 : type + " '" + value + "'")
                             .append(')');
        }

        String from = "(d) FROM (VALUES " + sb + ") x(d)";

        assertEquals("AVG" + from, expected + ";", query("SELECT AVG" + from));

        if (values.length < 3) {
            assertEquals("MEDIAN" + from, expected + ";",
                         query("SELECT MEDIAN" + from));
        }
    }

    public void testDate() throws Exception {
        assertAverage("1980-01-01", "DATE", "1980-01-01", "1980-01-02");
        assertAverage("1980-01-02", "DATE", "1980-01-01", "1980-01-03");
        assertAverage("1960-01-01", "DATE", "1960-01-01", "1960-01-02");
        assertAverage("1960-01-02", "DATE", "1960-01-01", "1960-01-03");
        assertAverage("1960-01-01", "DATE", "1960-01-01");
        assertAverage("1970-01-01", "DATE", "1970-01-01", "1970-01-02");
        assertAverage("1969-12-31", "DATE", "1969-12-31", "1970-01-01");
        assertAverage("1970-01-01", "DATE", "1969-12-31", "1970-01-02");
        assertAverage("2020-02-29", "DATE", "2020-02-28", "2020-02-29",
                      "2020-03-01", null);
        assertAverage("0001-01-01", "DATE", "0001-01-01", "0001-01-02");
        assertAverage("9999-12-31", "DATE", "9999-12-31", "9999-12-31");
        assertAverage("1582-10-04", "DATE", "1582-10-04", "1582-10-15");
        assertAverage(null, "DATE", null, null);
    }

    public void testTimestamp() throws Exception {

        assertAverage("1960-01-01 00:00:00", "TIMESTAMP",
                      "1960-01-01 00:00:00", "1960-01-01 00:00:01");
        assertAverage("1980-01-01 00:00:00", "TIMESTAMP",
                      "1980-01-01 00:00:00", "1980-01-01 00:00:01");
        assertAverage("1960-01-01 00:00:01.0", "TIMESTAMP",
                      "1960-01-01 00:00:00.5", "1960-01-01 00:00:01.5");
        assertAverage("1980-01-01 00:00:00.5", "TIMESTAMP",
                      "1980-01-01 00:00:00.5", "1980-01-01 00:00:00.5",
                      "1980-01-01 00:00:00.5", "1980-01-01 00:00:00.5");
        assertAverage("1960-01-01 00:00:00.5", "TIMESTAMP",
                      "1960-01-01 00:00:00.0", "1960-01-01 00:00:01.0");
        assertAverage("1969-12-31 23:59:59.999", "TIMESTAMP",
                      "1969-12-31 23:59:59.999", "1970-01-01 00:00:00.000");
        assertAverage("1970-01-01 00:00:00.000", "TIMESTAMP",
                      "1969-12-31 23:59:59.999", "1970-01-01 00:00:00.001");
        assertAverage("1960-01-01 12:00:00.000000000", "TIMESTAMP",
                      "1960-01-01 00:00:00.000000001",
                      "1960-01-01 23:59:59.999999999");
        assertAverage("1960-01-01 10:00:00+0:00", "TIMESTAMP",
                      "1960-01-01 12:00:00+2:00", "1960-01-01 05:00:01-5:00");
        assertAverage(null, "TIMESTAMP", null, null);
    }

    public void testTime() throws Exception {
        assertAverage("10:00:00", "TIME", "10:00:00", "10:00:01");
        assertAverage("10:00:01.0", "TIME", "10:00:00.5", "10:00:01.5");
        assertAverage("10:00:00.5", "TIME", "10:00:00.0", "10:00:01.0");
        assertAverage("10:00:01.00", "TIME", "10:00:00.25", "10:00:01.75");
        assertAverage("11:59:59.999", "TIME", "0:00:00.000", "23:59:59.999");
        assertAverage("23:59:59.9", "TIME", "23:59:59.9", "23:59:59.9");
        assertAverage("8:00:00.5+0:00", "TIME", "10:00:00.0+2:00",
                      "10:00:01.0+2:00");
        assertAverage(null, "TIME", null, null);
    }

    /** many values compared with the average calculated here */
    public void testManyValues() throws Exception {

        Random random = new Random(1);

        st.execute("CREATE TABLE t(g INT, h INT, d DATE, ts TIMESTAMP(9),"
                   + " ti TIME(9))");

        for (int[] years : new int[][]{ { 1700, 1960 }, { 1950, 1990 },
                                        { 1980, 2100 }, { 1583, 9999 } }) {
            BigInteger[] day = { BigInteger.ZERO, BigInteger.ZERO };
            BigInteger[] ts  = { BigInteger.ZERO, BigInteger.ZERO };
            BigInteger[] ti  = { BigInteger.ZERO, BigInteger.ZERO };
            int[]        n   = { 0, 0 };

            st.execute("DELETE FROM t");

            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO t VALUES (?, ?, ?, ?, ?)")) {
                for (int i = 0; i < 301; i++) {
                    int       g     = random.nextInt(2);
                    LocalDate date  = LocalDate.ofYearDay(
                        years[0] + random.nextInt(years[1] - years[0]),
                        1 + random.nextInt(365));
                    LocalTime time  = LocalTime.ofNanoOfDay(
                        (long) (random.nextDouble() * 86400000000000L));
                    LocalDateTime dt = date.atTime(time);

                    ps.setInt(1, g);
                    ps.setInt(2, random.nextInt(4));
                    ps.setObject(3, date);
                    ps.setObject(4, dt);
                    ps.setObject(5, time);
                    ps.executeUpdate();

                    n[g]++;

                    day[g] = day[g].add(BigInteger.valueOf(date.toEpochDay()));
                    ts[g] = ts[g].add(nanos(dt));
                    ti[g] = ti[g].add(BigInteger.valueOf(time.toNanoOfDay()));
                }
            }

            // the groups are merged by ROLLUP
            for (String groupBy : new String[]{ "GROUP BY g ORDER BY g",
                                                "GROUP BY ROLLUP(g, h) HAVING"
                                                + " h IS NULL ORDER BY g" }) {
                try (ResultSet rs = st.executeQuery(
                        "SELECT g, AVG(d), AVG(ts), AVG(ti) FROM t "
                        + groupBy)) {
                    while (rs.next()) {
                        int     g     = rs.getInt(1);
                        boolean total = rs.wasNull();

                        assertEquals(LocalDate.ofEpochDay(
                            floor(day, n, g, total).longValue()),
                                     rs.getObject(2, LocalDate.class));
                        assertEquals(floor(ts, n, g, total),
                                     nanos(rs.getObject(3,
                                         LocalDateTime.class)));
                        assertEquals(floor(ti, n, g, total).longValue(),
                                     rs.getObject(4, LocalTime.class)
                                         .toNanoOfDay());
                    }
                }
            }
        }

        // each value once
        assertEquals(query("SELECT AVG(d), AVG(ts) FROM (SELECT DISTINCT d,"
                           + " CAST(d AS TIMESTAMP(9)) ts FROM t) x"),
                     query("SELECT AVG(DISTINCT d), AVG(DISTINCT CAST(d AS"
                           + " TIMESTAMP(9))) FROM t"));
    }

    private static BigInteger nanos(LocalDateTime dt) {
        return BigInteger.valueOf(dt.toEpochSecond(ZoneOffset.UTC)).multiply(
            BigInteger.valueOf(1000000000)).add(
            BigInteger.valueOf(dt.getNano()));
    }

    private static BigInteger floor(BigInteger[] sums, int[] counts, int group,
                                    boolean total) {

        BigInteger sum     = total
                             ? sums[0].add(sums[1])
                             : sums[group];
        BigInteger divisor = BigInteger.valueOf(total
                                                ? counts[0] + counts[1]
                                                : counts[group]);

        return sum.subtract(sum.mod(divisor)).divide(divisor);
    }

    /** the day of a stored average is a day without time */
    public void testStored() throws Exception {

        st.execute("CREATE TABLE a(d DATE PRIMARY KEY)");
        st.execute("INSERT INTO a SELECT AVG(x) FROM (VALUES (DATE"
                   + " '1960-01-01'), (DATE '1960-01-04')) y(x)");
        st.execute("INSERT INTO a SELECT AVG(x) FROM (VALUES (DATE"
                   + " '2020-01-01'), (DATE '2020-01-04')) y(x)");
        assertEquals("1960-01-02;",
                     query("SELECT d FROM a WHERE d = DATE '1960-01-02'"));
        assertEquals("2020-01-02;",
                     query("SELECT d FROM a WHERE d = DATE '2020-01-02'"));
    }
}
