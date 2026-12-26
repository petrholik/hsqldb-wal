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
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.DateTimeType;

/**
 * The text of dates has no era. A date before the year 1 is refused, because
 * it was a date of the year 1 when the database was opened again.
 */
@ForSubject(DateTimeType.class)
public class DateRangeTest extends TestCase {

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("daterange").toFile();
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

        st.execute("SET TIME ZONE INTERVAL '0:00' HOUR TO MINUTE");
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

    private void assertFails(String expression) {

        try {
            fail(expression + " "
                 + query("SELECT " + expression + " FROM (VALUES (1)) x"));
        } catch (SQLException e) {
            assertEquals(expression + e, "22008", e.getSQLState());
        }
    }

    public void testExpressions() throws Exception {

        String first  = "DATE '0001-01-01'";
        String firstT = "TIMESTAMP '0001-01-01 00:00:00'";
        String firstZ = "TIMESTAMP '0001-01-01 00:00:00+2:00'";

        for (String value : new String[]{ first, firstT, firstZ }) {
            for (String field : new String[]{ "DAY", "MONTH", "YEAR" }) {
                assertFails(value + " - INTERVAL '1' " + field);
                assertFails(value + " + INTERVAL '-1' " + field);
                assertFails(value + " - 99 " + field);
                assertValue("TRUE",
                            "NULLIF(" + value + " + INTERVAL '0' " + field
                            + ", " + value + ") IS NULL");
            }
        }

        for (String field : new String[]{ "HOUR", "MINUTE", "SECOND" }) {
            assertFails(firstT + " - INTERVAL '1' " + field);
            assertFails(firstZ + " + INTERVAL '-1' " + field);
        }

        assertFails(firstT + " - INTERVAL '0.001' SECOND(2,3)");
        assertFails(first + " - INTERVAL '999999999' YEAR(9)");
        assertFails(first + " + INTERVAL '999999999' YEAR(9)");
        assertFails("DATE '2020-01-01' - INTERVAL '2020' YEAR(4)");
        assertFails("DATEADD('DAY', -1, " + first + ")");
        assertFails("DATEADD('YEAR', -2020, DATE '2020-01-01')");
        assertFails("TIMESTAMPADD(SQL_TSI_SECOND, -1, " + firstT + ")");
        assertFails("DATE_SUB(" + first + ", INTERVAL '1' DAY)");
        assertFails("DATE_ADD(" + first + ", INTERVAL '-1' MONTH)");
        assertFails("ADD_MONTHS(DATE '0001-01-31', -1)");
        assertFails("TO_DATE('0000-01-01', 'YYYY-MM-DD')");
        assertFails("TO_TIMESTAMP('0000-12-01 23:00', 'YYYY-MM-DD HH24:MI')");

        // the first day
        assertValue("0001-01-01", "DATE '0001-01-02' - INTERVAL '1' DAY");
        assertValue("0001-01-01", "DATE '0002-01-01' - INTERVAL '1' YEAR");
        assertValue("0001-01-01", "DATE '2020-01-01' - INTERVAL '2019' YEAR(4)");
        assertValue("0001-01-31 00:00:00",
                    "ADD_MONTHS(DATE '0001-02-28', -1)");
        assertValue("0001-01-01 00:00:00",
                    "TIMESTAMP '0001-01-01 00:00:01' - INTERVAL '1' SECOND");
        assertValue("0001-01-01 00:00:00+2:00",
                    "TIMESTAMP '0001-01-01 01:00:00+2:00' - INTERVAL '1' HOUR");

        // the last day is often used as a date without an end
        assertValue("10000-01-01", "DATE '9999-12-31' + INTERVAL '1' DAY");
        assertValue("10001-01-31", "DATE '9999-12-31' + INTERVAL '13' MONTH");
        assertEquals("1",
                     query("SELECT 1 FROM (VALUES (1)) x WHERE DATE"
                           + " '9999-12-31' + INTERVAL '3' MONTH >"
                           + " CURRENT_DATE"));
        assertEquals("9999-12-30 9999-12-31",
                     query("SELECT * FROM UNNEST(SEQUENCE_ARRAY(DATE"
                           + " '9999-12-30', DATE '9999-12-31', INTERVAL '1'"
                           + " DAY))"));
    }

    public void testStored() throws Exception {

        String[] types  = { "DATE", "TIMESTAMP", "TIMESTAMP WITH TIME ZONE" };
        String[] values = { "0001-01-01", "0001-12-31", "9999-12-31",
                            "1582-10-04", "1582-10-15" };

        for (String kind : new String[]{ "MEMORY", "CACHED" }) {
            st.execute("CREATE " + kind + " TABLE " + kind
                       + "_t(id INT, a DATE, b TIMESTAMP, c TIMESTAMP WITH TIME"
                       + " ZONE)");

            for (int i = 0; i < values.length; i++) {
                String ts = "TIMESTAMP '" + values[i] + " 00:00:00";

                st.execute("INSERT INTO " + kind + "_t VALUES (" + i
                           + ", DATE '" + values[i] + "', " + ts + "', " + ts
                           + "+0:00')");
            }

            // before the year 1
            for (int i = 0; i < 3; i++) {
                String column = "abc".substring(i, i + 1);
                String insert = "INSERT INTO " + kind + "_t(" + column
                                + ") VALUES (?)";
                String update = "UPDATE " + kind + "_t SET " + column
                                + " = ? WHERE id = 0";

                for (String sql : new String[]{ insert, update }) {
                    for (Object value : new Object[]{
                        LocalDate.of(0, 12, 1),
                        LocalDateTime.of(0, 12, 1, 23, 59, 59),
                        LocalDate.of(-43, 3, 15),
                        new Date(LocalDate.of(-1, 1, 1).toEpochDay()
                                 * 86400000L) }) {
                        if (types[i].equals("DATE")
                                && value instanceof LocalDateTime) {
                            continue;
                        }

                        try (PreparedStatement ps =
                                connection.prepareStatement(sql)) {
                            ps.setObject(1, value);
                            ps.executeUpdate();
                            fail(sql + value);
                        } catch (SQLException e) {
                            assertEquals(sql + value + e, "22008",
                                         e.getSQLState());
                        }
                    }
                }
            }
        }

        String expected = String.join(" ", values);

        for (String shutdown : new String[]{ "CHECKPOINT",
                                             "SHUTDOWN IMMEDIATELY",
                                             "SHUTDOWN SCRIPT", "SHUTDOWN" }) {
            if (shutdown.contains("IMM")) {
                st.execute("SET FILES WRITE DELAY FALSE");
            }

            st.execute(shutdown);

            if (!shutdown.equals("CHECKPOINT")) {
                open();
            }

            for (String kind : new String[]{ "MEMORY", "CACHED" }) {
                assertEquals(shutdown, expected,
                             query("SELECT a FROM " + kind
                                   + "_t ORDER BY id"));
                assertEquals(shutdown, "5",
                             query("SELECT COUNT(*) FROM " + kind
                                   + "_t WHERE b = a AND CAST(c AS DATE) = a"
                                   + " AND a = CASE id WHEN 0 THEN DATE '"
                                   + values[0] + "' WHEN 1 THEN DATE '"
                                   + values[1] + "' WHEN 2 THEN DATE '"
                                   + values[2] + "' WHEN 3 THEN DATE '"
                                   + values[3] + "' ELSE DATE '" + values[4]
                                   + "' END"));
            }
        }
    }

    /** the first local day of a time zone east of Greenwich */
    public void testTimeZone() throws Exception {

        st.execute("CREATE TABLE t(c TIMESTAMP WITH TIME ZONE)");
        st.execute("INSERT INTO t VALUES (TIMESTAMP '0001-01-01"
                   + " 00:00:00+2:00')");
        st.execute("SHUTDOWN SCRIPT");
        open();
        assertEquals("0001-01-01 00:00:00.000000+2:00",
                     query("SELECT c FROM t"));
        st.execute("INSERT INTO t SELECT * FROM t");

        try {
            st.execute("INSERT INTO t VALUES (TIMESTAMP '0001-01-01"
                       + " 00:00:00+2:00' - INTERVAL '1' SECOND)");
            fail();
        } catch (SQLException e) {
            assertEquals("22008", e.getSQLState());
        }
    }
}
