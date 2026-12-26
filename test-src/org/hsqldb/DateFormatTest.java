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

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.DateFormat;

/**
 * TO_DATE, TO_TIMESTAMP, TO_TIMESTAMP_TZ, TO_CHAR and CAST with FORMAT return
 * the day of the text, also before the Gregorian calendar.
 */
@ForSubject(DateFormat.class)
public class DateFormatTest extends TestCase {

    static final String[] dates = {
        "0001-01-01", "0004-02-29", "0099-12-31", "0999-12-31", "1000-01-01",
        "1000-02-28", "1000-03-01", "1200-02-29", "1500-03-10", "1582-10-03",
        "1582-10-04", "1582-10-15", "1582-12-31", "1600-02-29", "1700-02-28",
        "1700-03-01", "1899-12-31", "1969-12-31", "1970-01-01", "2000-02-29",
        "2020-12-31", "2100-03-01", "9999-12-31"
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:dateformat",
                "SA", "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
    }

    private String value(String expression) throws SQLException {

        try (ResultSet rs = st.executeQuery("SELECT " + expression
                + " FROM (VALUES (1)) x")) {
            rs.next();

            return rs.getString(1);
        } catch (SQLException e) {
            throw new SQLException(expression + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }
    }

    private void assertValue(String expected, String expression)
    throws SQLException {
        assertEquals(expression, expected, value(expression));
    }

    private void assertFails(String expression) {

        try {
            fail(expression + " " + value(expression));
        } catch (SQLException e) {
            assertEquals(expression + e, "22007", e.getSQLState());
        }
    }

    public void testParse() throws Exception {

        for (String date : dates) {
            String local = date.substring(8) + "." + date.substring(5, 7) + "."
                           + date.substring(0, 4);
            String time  = date + " 23:30:01";

            assertValue(date + " 00:00:00",
                        "TO_DATE('" + date + "', 'YYYY-MM-DD')");
            assertValue(date + " 00:00:00",
                        "TO_DATE('" + local + "', 'DD.MM.YYYY')");
            assertValue(date + " 00:00:00",
                        "TO_DATE('" + date + "', 'JAVA:uuuu-MM-dd')");
            assertValue(date, "CAST('" + local
                        + "' AS DATE FORMAT 'DD.MM.YYYY')");
            assertValue(time + ".250000",
                        "TO_TIMESTAMP('" + time
                        + ".25', 'YYYY-MM-DD HH24:MI:SS.FF')");
            assertValue(time, "TO_DATE('" + time
                        + "', 'YYYY-MM-DD HH24:MI:SS')");
            assertValue(time, "CAST('" + time
                        + "' AS TIMESTAMP(0) FORMAT 'YYYY-MM-DD HH24:MI:SS')");

            for (String zone : new String[]{ "+02:00", "-11:30", "+00:00" }) {
                if (date.startsWith("9999") && zone.startsWith("-")) {
                    continue;    // the year 10000 in GMT
                }

                String expected = value("CAST(TIMESTAMP '" + time + zone
                                        + "' AS TIMESTAMP(6) WITH TIME ZONE)");

                assertValue(expected,
                            "TO_TIMESTAMP_TZ('" + time + zone
                            + "', 'YYYY-MM-DD HH24:MI:SSTZ')");
            }
        }

        // the literals refuse the missing days as well
        assertFails("TO_DATE('1582-10-05', 'YYYY-MM-DD')");
        assertFails("TO_DATE('1582-10-14', 'YYYY-MM-DD')");
        assertFails("DATE '1582-10-14'");
    }

    public void testFormat() throws Exception {

        for (String date : dates) {
            String time = date + " 23:30:01";

            assertValue(date, "TO_CHAR(DATE '" + date + "', 'YYYY-MM-DD')");
            assertValue(date, "CAST(DATE '" + date
                        + "' AS VARCHAR(20) FORMAT 'YYYY-MM-DD')");
            assertValue(time + ".250000",
                        "TO_CHAR(TIMESTAMP '" + time
                        + ".25', 'YYYY-MM-DD HH24:MI:SS.FF')");

            for (String zone : new String[]{ "+02:00", "-11:30", "+00:00" }) {
                if (date.startsWith("9999") && zone.startsWith("-")) {
                    continue;
                }

                assertValue(time + zone,
                            "TO_CHAR(TIMESTAMP '" + time + zone
                            + "', 'YYYY-MM-DD HH24:MI:SSTZ')");
            }

            // the same as the functions
            for (String[] pair : new String[][]{
                { "DAY", "DAYNAME(DATE '%s')" },
                { "MONTH", "MONTHNAME(DATE '%s')" },
                { "DDD", "DAYOFYEAR(DATE '%s')" },
                { "YYYY", "LPAD(CAST(YEAR(DATE '%s') AS VARCHAR(4)), 4, '0')" },
                { "IW", "LPAD(CAST(WEEK(DATE '%s') AS VARCHAR(2)), 2, '0')" },

                // the year of the Thursday in the same week
                { "IYYY", "TO_CHAR(DATE '%1$s' + CAST(3 - MOD(DAYOFWEEK(DATE"
                          + " '%1$s') + 5, 7) AS INTERVAL DAY), 'YYYY')" }
            }) {
                if (pair[0].equals("IYYY") && date.equals("0001-01-01")) {
                    continue;    // in the last week of the year before
                }

                assertValue(value(String.format(pair[1], date)),
                            "TO_CHAR(DATE '" + date + "', '" + pair[0] + "')");
            }
        }

        // a leap year only in the Julian calendar
        assertValue("1000-02-29 60",
                    "TO_CHAR(DATE '1000-02-29', 'YYYY-MM-DD DDD')");
        assertValue("Saturday 29 February 1500 AD",
                    "TO_CHAR(DATE '1500-02-28' + 1 DAY,"
                    + " 'DAY DD MONTH YYYY AD')");
        assertValue("Thursday, 4 Friday, 15",
                    "TO_CHAR(DATE '1582-10-04', 'JAVA:EEEE, d') || ' ' ||"
                    + " TO_CHAR(DATE '1582-10-04' + 1 DAY, 'JAVA:EEEE, d')");
    }

    /** the weeks started on Sunday when the format had MON */
    public void testWeekWithShortMonth() throws Exception {

        String[][] weeks = {
            { "2020-12-31", "Dec", "2020-53" },
            { "2021-01-02", "Jan", "2020-53" },
            { "2021-01-03", "Jan", "2020-53" },
            { "2021-01-04", "Jan", "2021-01" },
            { "2021-09-05", "Sep", "2021-35" },
            { "2021-09-06", "Sep", "2021-36" },
            { "2024-12-30", "Dec", "2025-01" },
            { "2023-01-01", "Jan", "2022-52" },
            { "1000-01-07", "Jan", "1000-01" },
            { "1000-01-08", "Jan", "1000-02" }
        };

        for (String[] week : weeks) {
            String date = "TO_CHAR(DATE '" + week[0] + "', '";

            assertValue(week[2], date + "IYYY-IW')");
            assertValue(week[1] + " " + week[2], date + "MON IYYY-IW')");
            assertValue(week[2] + " " + week[1], date + "IYYY-IW MON')");
            assertValue(value(date + "W')") + week[1], date + "WMON')");
            assertValue(week[1].toUpperCase(),
                        "UPPER(" + date + "MON'))");
            assertValue(week[0] + " 00:00:00",
                        "TO_DATE('" + week[0].substring(8) + "-"
                        + week[1].toUpperCase() + "-"
                        + week[0].substring(0, 4) + "', 'DD-MON-YYYY')");
        }

        // the other texts
        assertValue("Sun Sunday 05 Sep 2021",
                    "TO_CHAR(DATE '2021-09-05', 'DY DAY DD MON YYYY')");
        assertValue("Sep 03 PM",
                    "TO_CHAR(TIMESTAMP '2021-09-05 15:00:00', 'MON HH12 AM')");
    }

    /** the last day of the month was returned */
    public void testDayOfMonth() throws Exception {

        for (String date : new String[]{ "2021-02-29", "2021-02-30",
                                         "2021-02-31", "2020-02-30",
                                         "2100-02-29", "2021-04-31",
                                         "2021-06-31", "2021-09-31",
                                         "2021-11-31", "2021-01-32",
                                         "2021-01-00", "1500-02-30",
                                         "1000-04-31" }) {
            String local = date.substring(8) + "." + date.substring(5, 7) + "."
                           + date.substring(0, 4);

            assertFails("DATE '" + date + "'");
            assertFails("TO_DATE('" + date + "', 'YYYY-MM-DD')");
            assertFails("TO_DATE('" + local + "', 'DD.MM.YYYY')");
            assertFails("TO_DATE('" + date + "', 'JAVA:uuuu-MM-dd')");
            assertFails("CAST('" + local + "' AS DATE FORMAT 'DD.MM.YYYY')");
            assertFails("TO_TIMESTAMP('" + date
                        + " 10:20:30', 'YYYY-MM-DD HH24:MI:SS')");
            assertFails("TO_TIMESTAMP('" + date
                        + " 24:00:00', 'YYYY-MM-DD HH24:MI:SS')");
            assertFails("TO_TIMESTAMP_TZ('" + date
                        + " 10:20:30+02:00', 'YYYY-MM-DD HH24:MI:SSTZ')");
        }

        // the last days of the months
        for (String date : new String[]{ "2021-01-31", "2021-02-28",
                                         "2020-02-29", "2000-02-29",
                                         "2021-04-30", "2021-12-31" }) {
            String next = value("DATE '" + date + "' + 1 DAY");

            assertValue(date + " 00:00:00",
                        "TO_DATE('" + date + "', 'YYYY-MM-DD')");

            // the end of the day is the start of the next day
            assertValue(next + " 00:00:00",
                        "TO_DATE('" + date
                        + " 24:00:00', 'YYYY-MM-DD HH24:MI:SS')");
        }

        // the day of the year or the name of the month
        assertValue("2021-03-01 00:00:00", "TO_DATE('2021-60', 'YYYY-DDD')");
        assertValue("2020-12-31 00:00:00", "TO_DATE('2020-366', 'YYYY-DDD')");
        assertFails("TO_DATE('2021-366', 'YYYY-DDD')");
        assertValue("2020-02-29 00:00:00",
                    "TO_DATE('29-FEB-2020', 'DD-MON-YYYY')");
        assertFails("TO_DATE('29-FEB-2021', 'DD-MON-YYYY')");
        assertFails("TO_DATE('31 September 2021', 'DD MONTH YYYY')");
    }

    public void testStoredAndCompared() throws Exception {

        st.execute("CREATE TABLE t(d DATE, s VARCHAR(20) GENERATED ALWAYS AS"
                   + " (TO_CHAR(d, 'DD.MM.YYYY')))");

        for (String date : dates) {
            st.execute("INSERT INTO t(d) VALUES (TO_DATE('" + date
                       + "', 'YYYY-MM-DD'))");
            assertValue("1", "(SELECT COUNT(*) FROM t WHERE d = DATE '" + date
                        + "' AND s = '" + date.substring(8) + "."
                        + date.substring(5, 7) + "." + date.substring(0, 4)
                        + "')");
        }

        assertValue("0", "(SELECT COUNT(*) FROM t WHERE d <>"
                    + " CAST(TO_DATE(s, 'DD.MM.YYYY') AS DATE))");
    }
}
