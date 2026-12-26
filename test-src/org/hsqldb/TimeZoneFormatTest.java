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

import junit.framework.TestCase;

/**
 * Formats of values with a time zone.
 */
public class TimeZoneFormatTest extends TestCase {

    private static final int[] ZONE_MINUTES = {
        -14 * 60, -12 * 60, -11 * 60 - 30, -60, -1, 0, 1, 60, 330, 12 * 60,
        14 * 60
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:timezoneformat",
                                        "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String expression) throws SQLException {

        try (ResultSet rs = s.executeQuery("VALUES " + expression)) {
            rs.next();

            return rs.getString(1);
        }
    }

    private static String zone(int minutes) {

        return (minutes < 0 ? "-" : "+")
               + String.format("%d:%02d", Math.abs(minutes) / 60,
                               Math.abs(minutes) % 60);
    }

    /** each hour of the day in each zone, also when UTC has another day */
    public void testFormatTime() throws SQLException {

        for (int minutes : ZONE_MINUTES) {
            for (int hour = 0; hour < 24; hour++) {
                String time = String.format("%02d:59:58", hour);
                String sql  = "TIME '" + time + ".123" + zone(minutes) + '\'';

                assertEquals(sql, time,
                             get("TO_CHAR(" + sql + ", 'HH24:MI:SS')"));
                assertEquals(sql, time + ".123",
                             get("TO_CHAR(" + sql + ", 'HH24:MI:SS.FF3')"));
                assertEquals(sql, time,
                             get("CAST(" + sql + " AS VARCHAR(20) FORMAT"
                                 + " 'HH24:MI:SS')"));

                String zone = get("TO_CHAR(" + sql + ", 'TZ')");

                assertEquals(sql, zone(minutes),
                             zone.substring(0, 1)
                             + zone.substring(1).replaceFirst("^0", ""));

                sql = "TIMESTAMP '2020-01-31 " + time + ".123" + zone(minutes)
                      + '\'';

                assertEquals(sql, "2020-01-31 " + time,
                             get("TO_CHAR(" + sql
                                 + ", 'YYYY-MM-DD HH24:MI:SS')"));
            }
        }

        // the same with a changed zone and with an interval
        assertEquals("23:30",
                     get("TO_CHAR(TIME '01:30:00+2:00' AT TIME ZONE INTERVAL"
                         + " '0:00' HOUR TO MINUTE, 'HH24:MI')"));
        assertEquals("01:30",
                     get("TO_CHAR(TIME '23:30:00+0:00' AT TIME ZONE INTERVAL"
                         + " '2:00' HOUR TO MINUTE, 'HH24:MI')"));
        assertEquals("02:30",
                     get("TO_CHAR(TIME '23:30:00+2:00' + INTERVAL '3' HOUR,"
                         + " 'HH24:MI')"));
        assertEquals("22:30",
                     get("TO_CHAR(TIME '01:30:00-2:00' - INTERVAL '3' HOUR,"
                         + " 'HH24:MI')"));
    }

    /** a text without a zone is a time in the zone of the session */
    public void testParseTimestamp() throws SQLException {

        String[] times = {
            "2020-01-31 10:20:30", "2020-07-31 00:00:00",
            "2020-12-31 23:59:59", "1999-12-31 01:00:00",
            "2020-03-29 01:59:59", "2020-03-29 03:00:00"
        };

        for (int i = -1; i < ZONE_MINUTES.length; i++) {
            String zone = i < 0 ? "LOCAL"
                                : "INTERVAL '" + zone(ZONE_MINUTES[i])
                                                     .replace("+", "")
                                  + "' HOUR TO MINUTE";

            s.execute("SET TIME ZONE " + zone);

            for (String time : times) {
                String name     = zone + ' ' + time;
                String expected = get("CAST(TIMESTAMP '" + time
                                      + "' AS TIMESTAMP WITH TIME ZONE)");

                assertTrue(name, expected.startsWith(time));
                assertEquals(name, expected,
                             get("TO_TIMESTAMP_TZ('" + time
                                 + "', 'YYYY-MM-DD HH24:MI:SS')"));
                assertEquals(name, expected,
                             get("CAST('" + time + "' AS TIMESTAMP WITH TIME"
                                 + " ZONE FORMAT 'YYYY-MM-DD HH24:MI:SS')"));

                // the format may be computed
                assertEquals(name, expected,
                             get("TO_TIMESTAMP_TZ('" + time
                                 + "', LOWER('YYYY-MM-DD HH24:MI:SS'))"));

                // only a date
                assertEquals(name,
                             get("CAST(DATE '" + time.substring(0, 10)
                                 + "' AS TIMESTAMP WITH TIME ZONE)"),
                             get("TO_TIMESTAMP_TZ('" + time.substring(0, 10)
                                 + "', 'YYYY-MM-DD')"));

                // a zone in the text is kept
                for (int minutes : ZONE_MINUTES) {
                    String offset = zone(minutes).length() == 5
                                    ? zone(minutes).substring(0, 1) + '0'
                                      + zone(minutes).substring(1)
                                    : zone(minutes);

                    assertEquals(name + offset,
                                 time + ".000000" + zone(minutes),
                                 get("TO_TIMESTAMP_TZ('" + time + offset
                                     + "', 'YYYY-MM-DD HH24:MI:SSTZ')"));
                }

                // types without a zone do not depend on the session
                assertEquals(name, time + ".000000",
                             get("TO_TIMESTAMP('" + time
                                 + "', 'YYYY-MM-DD HH24:MI:SS')"));
                assertEquals(name, time,
                             get("TO_DATE('" + time
                                 + "', 'YYYY-MM-DD HH24:MI:SS')"));
                assertEquals(name, time.substring(0, 10),
                             get("CAST('" + time
                                 + "' AS DATE FORMAT 'YYYY-MM-DD')"));
            }
        }
    }

    /** a formatted value is read as the same value */
    public void testRoundTrip() throws SQLException {

        s.execute("SET TIME ZONE INTERVAL '5:30' HOUR TO MINUTE");

        for (int minutes : ZONE_MINUTES) {
            String value = "TIMESTAMP '2020-01-31 10:20:30.123456"
                           + zone(minutes) + '\'';

            assertEquals(value, "TRUE",
                         get("TO_TIMESTAMP_TZ(TO_CHAR(" + value
                             + ", 'DD.MM.YYYY HH24:MI:SS.FF TZ'),"
                             + " 'DD.MM.YYYY HH24:MI:SS.FF TZ') = " + value));
            assertEquals(value, "TRUE",
                         get("TO_TIMESTAMP_TZ(TO_CHAR(" + value
                             + " AT LOCAL, 'DD.MM.YYYY HH24:MI:SS.FF'),"
                             + " 'DD.MM.YYYY HH24:MI:SS.FF') = " + value));
        }
    }
}
