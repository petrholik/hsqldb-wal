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
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.TimeZone;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.DateTimeType;

/**
 * The dates and times of Java as parameters of statements: the value read from
 * the column is the value that was stored, also before 1970.
 */
@ForSubject(DateTimeType.class)
public class JavaDateTimeTest extends TestCase {

    static final LocalDateTime[] values = {
        LocalDateTime.of(2020, 1, 31, 10, 20, 30, 500000000),
        LocalDateTime.of(2020, 7, 1, 0, 0, 0),
        LocalDateTime.of(1970, 1, 1, 12, 0, 0, 1000000),
        LocalDateTime.of(1969, 12, 30, 23, 59, 58, 500000000),
        LocalDateTime.of(1969, 7, 20, 20, 17, 40, 999000000),
        LocalDateTime.of(1960, 2, 29, 12, 0, 0, 1000000),
        LocalDateTime.of(1901, 1, 1, 0, 0, 0, 999000000),
        LocalDateTime.of(1582, 10, 15, 0, 0, 0),
        LocalDateTime.of(1582, 10, 4, 23, 0, 0, 1000000),
        LocalDateTime.of(1000, 1, 1, 10, 0, 0, 250000000),
        LocalDateTime.of(1, 1, 2, 12, 0, 0),
        LocalDateTime.of(9999, 12, 30, 10, 59, 59, 999000000)
    };
    static final String[] zones = { "UTC", "Europe/Prague", "America/New_York",
                                    "Asia/Tokyo" };

    //
    private TimeZone   defaultZone;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        defaultZone = TimeZone.getDefault();

        open("UTC");
    }

    protected void tearDown() throws Exception {
        close();
        TimeZone.setDefault(defaultZone);
    }

    private void open(String zone) throws SQLException {

        TimeZone.setDefault(TimeZone.getTimeZone(zone));

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:javadatetime",
                "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t(d DATE, ts TIMESTAMP(3), tz TIMESTAMP(3)"
                   + " WITH TIME ZONE, ti TIME(3), tiz TIME(3) WITH TIME"
                   + " ZONE)");
    }

    private void close() throws SQLException {
        st.execute("SHUTDOWN");
    }

    private void store(Object value, String... columns) throws SQLException {

        st.execute("DELETE FROM t");

        // INSERT and UPDATE
        for (int i = 0; i < columns.length; i++) {
            String sql = i == 0
                         ? "INSERT INTO t(" + columns[i] + ") VALUES (?)"
                         : "UPDATE t SET " + columns[i] + " = ?";

            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setObject(1, value);
                assertEquals(1, ps.executeUpdate());
            } catch (SQLException e) {
                throw new SQLException(sql + " " + value, e.getSQLState(), e);
            }
        }
    }

    private <T> T read(String column, Class<T> type) throws SQLException {

        try (ResultSet rs = st.executeQuery("SELECT " + column + " FROM t")) {
            assertTrue(rs.next());

            return rs.getObject(1, type);
        }
    }

    private void assertColumns(String message, LocalDateTime value)
    throws SQLException {

        assertEquals(message, value.toLocalDate(), read("d", LocalDate.class));
        assertEquals(message, value, read("ts", LocalDateTime.class));
        assertEquals(message, value, read("tz", LocalDateTime.class));
        assertEquals(message, value.toLocalTime(),
                     read("ti", LocalTime.class));
        assertEquals(message, value.toLocalTime(),
                     read("tiz", LocalTime.class));

        // the fraction is a part of the value, not only of the result
        String literal = String.format("%s %02d:%02d:%02d.%03d",
                                       value.toLocalDate(), value.getHour(),
                                       value.getMinute(), value.getSecond(),
                                       value.getNano() / 1000000);

        try (ResultSet rs = st.executeQuery(
                "SELECT COUNT(*) FROM t WHERE ts = TIMESTAMP '" + literal
                + "' AND ti = TIME '" + literal.substring(literal.indexOf(' ')
                    + 1) + "' AND d = DATE '" + value.toLocalDate()
                    + "' AND CAST(ts AS VARCHAR(30)) = '" + literal
                    + "' AND EXTRACT(SECOND FROM ts) = "
                    + literal.substring(literal.lastIndexOf(':') + 1))) {
            rs.next();
            assertEquals(message + " " + literal, 1, rs.getInt(1));
        }
    }

    public void testDateAndTime() throws Exception {

        for (String zone : zones) {
            close();
            open(zone);

            for (LocalDateTime value : values) {
                Timestamp      ts       = Timestamp.valueOf(value);
                Calendar       calendar = Calendar.getInstance();
                OffsetDateTime tokyo    =
                    value.atZone(ZoneId.of("Asia/Tokyo")).toOffsetDateTime();

                calendar.setTimeInMillis(ts.getTime());

                Object[] objects = {
                    value, ts, new java.util.Date(ts.getTime()), calendar,
                    ts.toInstant(), value.atOffset(ZoneOffset.ofHours(3)),
                    value.atOffset(ZoneOffset.ofHours(-11)),
                    value.atOffset(ZoneOffset.UTC),
                    value.atZone(ZoneId.of("Asia/Tokyo"))
                };

                for (Object object : objects) {
                    String message = zone + " " + object.getClass() + " "
                                     + object;

                    store(object, "d", "ts", "tz", "ti", "tiz");
                    assertColumns(message, value);

                    if (object == objects[0]) {
                        assertEquals(message, ts,
                                     read("ts", Timestamp.class));
                        assertEquals(message, Date.valueOf(
                            value.toLocalDate()), read("d", Date.class));
                    }

                    if (object == objects[5] || object == objects[6]
                            || object == objects[7]) {
                        assertEquals(message, object,
                                     read("tz", OffsetDateTime.class));
                        assertEquals(message,
                                     ((OffsetDateTime) object).toOffsetTime(),
                                     read("tiz", OffsetTime.class));
                    }

                    if (object == objects[8]) {
                        assertEquals(message, tokyo,
                                     read("tz", OffsetDateTime.class));
                        assertEquals(message, tokyo.toOffsetTime(),
                                     read("tiz", OffsetTime.class));
                    }
                }
            }
        }
    }

    public void testDates() throws Exception {

        for (String zone : zones) {
            close();
            open(zone);

            for (LocalDateTime value : values) {
                LocalDate date = value.toLocalDate();

                for (Object object : new Object[]{ date, Date.valueOf(date) }) {
                    String message = zone + " " + object.getClass() + " "
                                     + object;

                    store(object, "d", "ts", "tz");
                    assertEquals(message, date, read("d", LocalDate.class));
                    assertEquals(message, date.atStartOfDay(),
                                 read("ts", LocalDateTime.class));
                    assertEquals(message, date.atStartOfDay(),
                                 read("tz", LocalDateTime.class));

                    for (String column : new String[]{ "ti", "tiz" }) {
                        try {
                            store(object, column);
                            fail(message);
                        } catch (SQLException e) {
                            assertEquals(message + e, "42561",
                                         e.getSQLState());
                        }
                    }
                }
            }
        }
    }

    public void testTimes() throws Exception {

        for (String zone : zones) {
            close();
            open(zone);

            for (LocalDateTime value : values) {
                LocalTime time = value.toLocalTime();
                Object[] objects = {
                    time, new Time(Timestamp.valueOf(LocalDate.of(1970, 1,
                        1).atTime(time)).getTime()),
                    time.atOffset(ZoneOffset.ofHours(3)),
                    time.atOffset(ZoneOffset.ofHours(-11))
                };

                for (Object object : objects) {
                    String message = zone + " " + object.getClass() + " "
                                     + time;

                    // the date of a timestamp is the current one
                    store(object, "ti", "tiz", "ts", "tz");
                    assertEquals(message, time, read("ti", LocalTime.class));
                    assertEquals(message, time, read("tiz", LocalTime.class));
                    assertEquals(message, time, read("ts",
                                                     LocalDateTime.class)
                        .toLocalTime());
                    assertEquals(message, time, read("tz",
                                                     LocalDateTime.class)
                        .toLocalTime());

                    int year = read("ts", LocalDateTime.class).getYear();

                    assertTrue(message + year,
                               Math.abs(year - LocalDate.now().getYear()) < 2);

                    if (object instanceof OffsetTime) {
                        assertEquals(message, object,
                                     read("tiz", OffsetTime.class));
                    }

                    if (object instanceof Time) {
                        assertEquals(message, ((Time) object).getTime(),
                                     read("ti", Time.class).getTime());
                    }

                    try {
                        store(object, "d");
                        fail(message);
                    } catch (SQLException e) {
                        assertEquals(message + e, "42561", e.getSQLState());
                    }
                }
            }
        }
    }

    /** a time before 1970 rounded to the seconds and to microseconds */
    public void testPrecision() throws Exception {

        st.execute("CREATE TABLE p(s TIMESTAMP(0), m TIMESTAMP(6), n"
                   + " TIMESTAMP(9))");

        Timestamp ts = Timestamp.valueOf("1960-01-01 00:00:00.123456789");

        try (PreparedStatement ps =
                connection.prepareStatement("INSERT INTO p VALUES (?, ?, ?)")) {
            for (int i = 1; i < 4; i++) {
                ps.setTimestamp(i, ts);
            }

            ps.executeUpdate();
        }

        try (ResultSet rs = st.executeQuery("SELECT * FROM p")) {
            rs.next();
            assertEquals("1960-01-01 00:00:00", rs.getString(1));
            assertEquals("1960-01-01 00:00:00.123456", rs.getString(2));
            assertEquals("1960-01-01 00:00:00.123456789", rs.getString(3));
            assertEquals(ts, rs.getTimestamp(3));
        }
    }

    /** with the calendar of another time zone */
    public void testCalendar() throws Exception {

        Calendar tokyo = new GregorianCalendar(
            TimeZone.getTimeZone("Asia/Tokyo"));

        for (LocalDateTime value : values) {
            if (value.getYear() < 1900) {
                continue;
            }

            Timestamp ts = Timestamp.from(value.toInstant(ZoneOffset.UTC));

            st.execute("DELETE FROM t");

            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO t(ts, tz, ti) VALUES (?, ?, ?)")) {
                ps.setTimestamp(1, ts, tokyo);
                ps.setTimestamp(2, ts, tokyo);
                ps.setTime(3, new Time(ts.getTime()), tokyo);
                ps.executeUpdate();
            }

            LocalDateTime local = value.atOffset(ZoneOffset.UTC)
                .atZoneSameInstant(ZoneId.of("Asia/Tokyo")).toLocalDateTime();

            assertEquals(local, read("ts", LocalDateTime.class));
            assertEquals(local, read("tz", LocalDateTime.class));
            assertEquals(local.toLocalTime(), read("ti", LocalTime.class));

            try (ResultSet rs = st.executeQuery("SELECT ts, tz FROM t")) {
                rs.next();
                assertEquals(ts, rs.getTimestamp(1, tokyo));
                assertEquals(ts, rs.getTimestamp(2, tokyo));
            }
        }
    }
}
