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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.TimeZone;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * TIMESTAMP_WITH_ZONE has the same result as a cast, but with the zone that
 * was valid at the time. The fraction of the second was lost.
 */
@ForSubject(FunctionCustom.class)
public class TimestampWithZoneTest extends TestCase {

    private static final String[] zones = {
        "UTC", "Europe/Prague", "America/St_Johns", "Asia/Kolkata",
        "Australia/Lord_Howe"
    };

    //
    private TimeZone   zone;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        zone = TimeZone.getDefault();

        connect("UTC");
    }

    protected void tearDown() throws Exception {
        TimeZone.setDefault(zone);
        connection.close();
    }

    /** the session has the time zone of the calendar */
    private void connect(String id) throws SQLException {

        if (connection != null) {
            connection.close();
        }

        TimeZone.setDefault(TimeZone.getTimeZone(id));

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName() + id.replace('/', '_'), "SA", "");
        st         = connection.createStatement();
    }

    public void testTimestamp() throws Exception {

        for (String id : zones) {
            connect(id);

            for (String time : new String[] {
                "2020-01-31T10:20:30", "2020-07-31T10:20:30.1",
                "2020-01-31T10:20:30.123456", "2020-07-31T23:59:59.999999999",
                "1969-12-31T23:59:59.5", "1970-01-01T00:00:00.000000001",
                "1960-02-29T01:02:03.25", "2020-10-25T03:00:00.75",
                "2020-03-29T04:00:00.75"
            }) {
                LocalDateTime  local    = LocalDateTime.parse(time);
                OffsetDateTime expected =
                    local.atZone(ZoneId.of(id)).toOffsetDateTime();
                String literal = "TIMESTAMP '" + time.replace('T', ' ') + "'";

                assertEquals(id + " " + literal, expected,
                             value("TIMESTAMP_WITH_ZONE(" + literal + ")"));
                assertEquals(id + " " + literal, expected,
                             value("TIMESTAMP_WITH_ZONE(CAST(" + literal
                                   + " AS TIMESTAMP(9)))"));
            }
        }
    }

    /** the time is the same, the zone is that of the session */
    public void testTimestampWithZone() throws Exception {

        for (String id : zones) {
            connect(id);

            for (String time : new String[] {
                "2020-01-31T10:20:30.123456789+05:00",
                "2020-07-31T10:20:30.5-03:30", "2020-07-31T10:20:30+00:00",
                "1969-12-31T23:59:59.999999+00:00",
                "2020-10-25T00:59:59.9+00:00", "2020-10-25T01:00:00.1+00:00"
            }) {
                OffsetDateTime value    = OffsetDateTime.parse(time);
                OffsetDateTime expected =
                    value.atZoneSameInstant(ZoneId.of(id)).toOffsetDateTime();
                String literal = "TIMESTAMP '" + time.replace('T', ' ')
                                                     .replace("+05:", "+5:")
                                                     .replace("-03:", "-3:")
                                                     .replace("+00:", "+0:")
                                 + "'";

                assertEquals(id + " " + literal, expected,
                             value("TIMESTAMP_WITH_ZONE(" + literal + ")"));
            }
        }
    }

    public void testSeconds() throws Exception {

        for (String id : zones) {
            connect(id);

            for (long seconds : new long[] {
                0, 1000000, -1, 1577923200, 1596000000, -315619200,
                4102444800L, 253402200000L
            }) {
                OffsetDateTime expected =
                    Instant.ofEpochSecond(seconds).atZone(ZoneId.of(id))
                           .toOffsetDateTime();

                assertEquals(id + " " + seconds, expected,
                             value("TIMESTAMP_WITH_ZONE(" + seconds + ")"));
                assertEquals(id + " " + seconds, expected.toLocalDateTime(),
                             object("TIMESTAMP(" + seconds + ")",
                                    LocalDateTime.class));
            }

            // the argument is a number of seconds
            assertEquals(value("TIMESTAMP_WITH_ZONE(1000000)"),
                         value("TIMESTAMP_WITH_ZONE(1000000.75)"));
        }
    }

    public void testType() throws Exception {

        String[][] types = {
            { "1000000", "6" }, { "CAST(NULL AS BIGINT)", "6" }, { "?", "6" },
            { "TIMESTAMP '2020-01-31 10:20:30'", "6" },
            { "TIMESTAMP '2020-01-31 10:20:30.123456'", "6" },
            { "TIMESTAMP '2020-01-31 10:20:30.1234567'", "9" },
            { "TIMESTAMP '2020-01-31 10:20:30.123456789+1:00'", "9" },
            { "CAST(NULL AS TIMESTAMP(9))", "9" }
        };

        for (String[] type : types) {
            assertEquals(type[0], Integer.parseInt(type[1]),
                         connection.prepareStatement("VALUES"
                             + " TIMESTAMP_WITH_ZONE(" + type[0] + ")")
                             .getMetaData().getScale(1));
        }

        assertNull(value("TIMESTAMP_WITH_ZONE(CAST(NULL AS TIMESTAMP))"));
        assertNull(value("TIMESTAMP_WITH_ZONE(NULL)"));

        for (String argument : new String[] {
            "'2020-01-31 10:20:30'", "DATE '2020-01-31'", "TIME '10:20:30'",
            "TRUE", "INTERVAL '1' DAY"
        }) {
            assertFails("42561", "VALUES TIMESTAMP_WITH_ZONE(" + argument
                        + ")");
        }

        assertFails("22008", "VALUES TIMESTAMP_WITH_ZONE(9999999999999999)");
        assertFails("22008", "VALUES TIMESTAMP_WITH_ZONE(-99999999999999)");
    }

    public void testStored() throws Exception {

        st.execute("CREATE TABLE t(a TIMESTAMP(9) WITH TIME ZONE,"
                   + " v TIMESTAMP(9) WITH TIME ZONE GENERATED ALWAYS AS"
                   + " (TIMESTAMP_WITH_ZONE(a)))");
        st.execute("INSERT INTO t(a) VALUES"
                   + " (TIMESTAMP '2020-01-31 10:20:30.123456789+5:00')");

        ResultSet rs = st.executeQuery("SELECT v FROM t WHERE v = a");

        assertTrue(rs.next());
        assertEquals("2020-01-31 05:20:30.123456789+0:00", rs.getString(1));
    }

    private OffsetDateTime value(String expression) throws SQLException {
        return object(expression, OffsetDateTime.class);
    }

    private <T> T object(String expression, Class<T> type)
    throws SQLException {

        ResultSet rs = st.executeQuery("VALUES " + expression);

        rs.next();

        return rs.getObject(1, type);
    }

    private void assertFails(String state, String sql) {

        try {
            ResultSet rs = st.executeQuery(sql);

            rs.next();
            rs.getString(1);
        } catch (SQLException e) {
            assertEquals(sql + " " + e, state, e.getSQLState());

            return;
        }

        fail(sql);
    }
}
