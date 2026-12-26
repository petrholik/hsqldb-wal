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
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.DateTimeType;

/**
 * The sum of a date and an interval with hours is a DATE without a time. It
 * had the time, which was not visible, but the date was not found by its value.
 */
@ForSubject(DateTimeType.class)
public class DateIntervalTest extends TestCase {

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("dateinterval").toFile();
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
        connection = DriverManager.getConnection("jdbc:hsqldb:file:" + dir
                + "/db", "SA", "");
        st         = connection.createStatement();
    }

    /** interval, sum with 2020-01-31, difference */
    private static final String[][] sums = {
        { "INTERVAL '5' HOUR", "2020-01-31", "2020-01-30" },
        { "INTERVAL '0' HOUR", "2020-01-31", "2020-01-31" },
        { "INTERVAL '24' HOUR", "2020-02-01", "2020-01-30" },
        { "INTERVAL '30' HOUR", "2020-02-01", "2020-01-29" },
        { "INTERVAL '-5' HOUR", "2020-01-30", "2020-01-31" },
        { "INTERVAL '1' MINUTE", "2020-01-31", "2020-01-30" },
        { "INTERVAL '1' SECOND", "2020-01-31", "2020-01-30" },
        { "INTERVAL '0.000001' SECOND", "2020-01-31", "2020-01-30" },
        { "INTERVAL '-0.000001' SECOND", "2020-01-30", "2020-01-31" },
        { "INTERVAL '1 23' DAY TO HOUR", "2020-02-01", "2020-01-29" },
        { "INTERVAL '1 23:59' DAY TO MINUTE", "2020-02-01", "2020-01-29" },
        { "INTERVAL '1 23:59:59.9' DAY TO SECOND", "2020-02-01",
          "2020-01-29" },
        { "INTERVAL '23:59' HOUR TO MINUTE", "2020-01-31", "2020-01-30" },
        { "INTERVAL '23:59:59' HOUR TO SECOND", "2020-01-31", "2020-01-30" },
        { "INTERVAL '59:59' MINUTE TO SECOND", "2020-01-31", "2020-01-30" },
        { "INTERVAL '1' DAY", "2020-02-01", "2020-01-30" },
        { "INTERVAL '1' MONTH", "2020-02-29", "2019-12-31" },
        { "INTERVAL '1' YEAR", "2021-01-31", "2019-01-31" },
        { "INTERVAL '1-1' YEAR TO MONTH", "2021-02-28", "2018-12-31" },
        { "1 DAY", "2020-02-01", "2020-01-30" },
        { "1.5 HOUR", "2020-01-31", "2020-01-30" },
    };

    public void testSum() throws Exception {

        String date = "DATE '2020-01-31'";

        for (String[] sum : sums) {
            String[] expressions = {
                date + " + " + sum[0], sum[0] + " + " + date,
                "DATE_ADD(" + date + ", " + sum[0] + ")",
                "CAST(" + date + " AS DATE) - (-(" + sum[0] + "))"
            };

            for (String e : expressions) {
                check(e, sum[1]);
            }

            check(date + " - " + sum[0], sum[2]);
            check("DATE_SUB(" + date + ", " + sum[0] + ")", sum[2]);
        }
    }

    private void check(String e, String expected) throws SQLException {

        ResultSet rs = st.executeQuery("VALUES (" + e + ", CASE WHEN " + e
            + " = DATE '" + expected + "' THEN 1 END, CAST(" + e
            + " AS TIMESTAMP(0)))");

        rs.next();
        assertEquals(e, expected, rs.getString(1));
        assertEquals(e, "DATE", rs.getMetaData().getColumnTypeName(1));
        assertEquals(e, 1, rs.getInt(2));
        assertEquals(e, expected + " 00:00:00", rs.getString(3));
    }

    /** the values of a table were found only after the database was reopened */
    public void testTable() throws Exception {

        for (String table : new String[]{ "MEMORY", "CACHED" }) {
            st.execute("CREATE " + table + " TABLE t(id INT IDENTITY, d DATE,"
                       + " i INTERVAL DAY(3) TO SECOND, v DATE GENERATED"
                       + " ALWAYS AS (d + i))");
            st.execute("CREATE INDEX x ON t(d)");
            st.execute("CREATE INDEX y ON t(v)");

            int count = 0;

            for (String[] sum : sums) {
                st.execute("INSERT INTO t(d) VALUES (DATE '2020-01-31' + "
                           + sum[0] + ")");
                count += sum[1].equals("2020-01-31") ? 1 : 0;
            }

            st.execute("INSERT INTO t(d, i) SELECT DATE '2020-01-31',"
                       + " INTERVAL '1' HOUR * n FROM UNNEST(SEQUENCE_ARRAY(0,"
                       + " 23, 1)) u(n)");
            st.execute("INSERT INTO t(d) VALUES (DATE '2020-01-31')");

            count += 25;

            for (int i = 0; i < 2; i++) {
                assertEquals(count, count("d = DATE '2020-01-31'"));
                assertEquals(count, count("d IN (DATE '2020-01-31', NULL)"));
                assertEquals(count, count("CAST(d AS VARCHAR(10))"
                                          + " = '2020-01-31'"));
                assertEquals(24, count("v = DATE '2020-01-31'"));
                assertEquals(0, count("CAST(d AS TIMESTAMP) <> d"));
                assertEquals(
                    count("TRUE"),
                    count("d = CAST(CAST(d AS VARCHAR(10)) AS DATE)"));
                assertEquals("1", value("SELECT COUNT(*) FROM (SELECT d FROM t"
                    + " WHERE d BETWEEN DATE '2020-01-31' AND"
                    + " DATE '2020-01-31' GROUP BY d)"));
                assertEquals(value("SELECT COUNT(DISTINCT CAST(d AS"
                                   + " VARCHAR(10))) FROM t"),
                             value("SELECT COUNT(DISTINCT d) FROM t"));

                st.execute(i == 0 ? "CHECKPOINT" : "SHUTDOWN");

                if (i == 1) {
                    open();
                }
            }

            assertEquals(count, count("d = DATE '2020-01-31'"));
            st.execute("UPDATE t SET d = d + INTERVAL '1' HOUR,"
                       + " i = INTERVAL '10' HOUR");
            assertEquals(count, count("d = DATE '2020-01-31'"));
            assertEquals(count, count("v = DATE '2020-01-31'"));
            st.execute("UPDATE t SET d = d - INTERVAL '1' HOUR");
            assertEquals(count, count("d = DATE '2020-01-30'"));
            st.execute("DELETE FROM t WHERE d = DATE '2020-01-30'");
            assertEquals(0, count("CAST(d AS VARCHAR(10)) = '2020-01-30'"));
            st.execute("DROP TABLE t");
        }
    }

    /** a key was used twice, a reference was refused */
    public void testKeys() throws Exception {

        st.execute("CREATE TABLE p(d DATE PRIMARY KEY)");
        st.execute("CREATE TABLE c(d DATE REFERENCES p(d))");
        st.execute("INSERT INTO p VALUES (DATE '2020-01-31')");
        assertFails("23505", "INSERT INTO p VALUES (DATE '2020-01-31'"
                    + " + INTERVAL '1' HOUR)");
        st.execute("INSERT INTO c VALUES (DATE '2020-01-31'"
                   + " + INTERVAL '1' HOUR)");
        assertFails("23503", "INSERT INTO c VALUES (DATE '2020-01-31'"
                    + " - INTERVAL '1' HOUR)");
        st.execute("INSERT INTO p VALUES (DATE '2020-01-31'"
                   + " + INTERVAL '25' HOUR)");
        assertFails("23505", "INSERT INTO p VALUES (DATE '2020-02-01')");
        assertFails("23505", "UPDATE p SET d = DATE '2020-01-31'"
                    + " + INTERVAL '1' HOUR WHERE d = DATE '2020-02-01'");
    }

    public void testParameters() throws Exception {

        st.execute("CREATE TABLE t(d DATE)");

        PreparedStatement ps = connection.prepareStatement(
            "INSERT INTO t VALUES (CAST(? AS DATE)"
            + " + CAST(? AS INTERVAL HOUR(3)))");

        for (int i = -24; i < 48; i++) {
            ps.setString(1, "2020-01-31");
            ps.setInt(2, i);
            ps.executeUpdate();
        }

        assertEquals(24, count("d = DATE '2020-01-30'"));
        assertEquals(24, count("d = DATE '2020-01-31'"));
        assertEquals(24, count("d = DATE '2020-02-01'"));

        ps = connection.prepareStatement("SELECT COUNT(*) FROM t"
                                         + " WHERE d = CAST(? AS DATE)"
                                         + " - INTERVAL '1' SECOND");

        ps.setString(1, "2020-02-01");

        ResultSet rs = ps.executeQuery();

        rs.next();
        assertEquals(24, rs.getInt(1));
    }

    public void testSequence() throws Exception {

        assertEquals("ARRAY[DATE'2020-01-31',DATE'2020-02-01',"
                     + "DATE'2020-02-02']",
                     value("VALUES SEQUENCE_ARRAY(DATE '2020-01-31',"
                           + " DATE '2020-02-02', INTERVAL '1' DAY)"));
        assertEquals("3", value("SELECT COUNT(*) FROM UNNEST(SEQUENCE_ARRAY("
            + "DATE '2020-01-31', DATE '2020-02-02',"
            + " INTERVAL '1 12' DAY TO HOUR)) u(d) WHERE d IN"
            + " (DATE '2020-01-31', DATE '2020-02-01', DATE '2020-02-02')"));

        // it does not increase the date
        assertEquals("ARRAY[DATE'2020-01-31']",
                     value("VALUES SEQUENCE_ARRAY(DATE '2020-01-31',"
                           + " DATE '2020-02-02', INTERVAL '1' HOUR)"));
    }

    /** a time and a timestamp keep the parts of the interval */
    public void testOtherTypes() throws Exception {

        String[][] sums = {
            { "TIMESTAMP '2020-01-31 00:00:00'", "INTERVAL '5' HOUR",
              "2020-01-31 05:00:00", "2020-01-30 19:00:00" },
            { "TIMESTAMP '2020-01-31 00:00:00'", "INTERVAL '0.5' SECOND(2,1)",
              "2020-01-31 00:00:00.5", "2020-01-30 23:59:59.5" },
            { "TIMESTAMP '2020-01-31 00:00:00'",
              "INTERVAL '0.123456789' SECOND(2,9)",
              "2020-01-31 00:00:00.123456789",
              "2020-01-30 23:59:59.876543211" },
            { "TIMESTAMP '2020-01-31 00:00:00+1:00'",
              "INTERVAL '1:30' HOUR TO MINUTE", "2020-01-31 01:30:00+1:00",
              "2020-01-30 22:30:00+1:00" },
            { "TIME '10:00:00'", "INTERVAL '15' HOUR", "1:00:00",
              "19:00:00" },
            { "TIME '10:00:00'", "INTERVAL '0.25' SECOND(2,2)", "10:00:00.25",
              "9:59:59.75" },
            { "TIME '10:00:00+1:00'", "INTERVAL '1' MINUTE", "10:01:00+1:00",
              "9:59:00+1:00" },
        };

        for (String[] sum : sums) {
            for (String e : new String[] {
                sum[0] + " + " + sum[1], "DATE_ADD(" + sum[0] + ", " + sum[1]
                                         + ")"
            }) {
                assertEquals(e, normal(sum[2]), normal(value("VALUES " + e)));
            }

            for (String e : new String[] {
                sum[0] + " - " + sum[1], "DATE_SUB(" + sum[0] + ", " + sum[1]
                                         + ")"
            }) {
                assertEquals(e, normal(sum[3]), normal(value("VALUES " + e)));
            }
        }
    }

    private static String normal(String time) {
        return time.length() > 1 && time.charAt(1) == ':' ? "0" + time
                                                          : time;
    }

    public void testDateAdd() throws Exception {

        check("DATE_ADD(DATE '2020-01-31', 1)", "2020-02-01");
        check("DATE_SUB(DATE '2020-01-31', 1)", "2020-01-30");
        check("DATE_ADD(DATE '2020-01-31', 1000)", "2022-10-27");
        check("DATE_SUB(DATE '2020-01-31', -100000)", "2293-11-15");
        assertEquals("2020-02-29 00:00:00.000000",
                     value("VALUES DATE_ADD('2020-01-31',"
                           + " INTERVAL '1' MONTH)"));
        assertNull(value("VALUES DATE_ADD(NULL, INTERVAL '1' HOUR)"));
        assertNull(value("VALUES DATE_ADD(DATE '2020-01-31', NULL)"));

        for (String function : new String[]{ "DATE_ADD", "DATE_SUB" }) {
            for (String args : new String[] {
                "DATE '2020-01-31', '1'", "DATE '2020-01-31', TRUE",
                "DATE '2020-01-31', DATE '2020-01-31'", "1, 1",
                "1, INTERVAL '1' DAY", "INTERVAL '1' DAY, INTERVAL '1' DAY"
            }) {
                assertFails("42563", "VALUES " + function + "(" + args + ")");
            }
        }
    }

    /** a time has no months */
    public void testTimeAndMonths() throws Exception {

        for (String interval : new String[] {
            "INTERVAL '1' MONTH", "INTERVAL '1' YEAR",
            "INTERVAL '1-1' YEAR TO MONTH"
        }) {
            for (String time : new String[] {
                "TIME '10:00:00'", "TIME '10:00:00+1:00'"
            }) {
                assertFails("42562", "VALUES " + time + " + " + interval);
                assertFails("42562", "VALUES " + time + " - " + interval);
                assertFails("42562", "VALUES " + interval + " + " + time);
                assertFails("42562",
                            "VALUES DATE_ADD(" + time + ", " + interval + ")");
                assertFails("42562",
                            "VALUES DATE_SUB(" + time + ", " + interval + ")");
            }
        }
    }

    private int count(String condition) throws SQLException {
        return Integer.parseInt(value("SELECT COUNT(*) FROM t WHERE "
                                      + condition));
    }

    private String value(String sql) throws SQLException {

        ResultSet rs = st.executeQuery(sql);

        rs.next();

        return rs.getString(1);
    }

    private void assertFails(String state, String sql) {

        try {
            st.execute(sql);
        } catch (SQLException e) {
            assertEquals(sql + " " + e, state, e.getSQLState());

            return;
        }

        fail(sql);
    }
}
