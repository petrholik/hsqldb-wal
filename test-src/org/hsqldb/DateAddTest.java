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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Each unit of TIMESTAMPADD, TIMESTAMPDIFF, DATEADD and DATEDIFF has several
 * names. All of them have the same result, also when the database is opened
 * again.
 */
@ForSubject(FunctionCustom.class)
public class DateAddTest extends TestCase {

    /** the name with SQL_TSI, the keyword and the names of DATEADD */
    private static final String[][] units = {
        { "SQL_TSI_FRAC_SECOND", "NANOSECOND", "ns" },
        { "SQL_TSI_MICRO_SECOND", "MICROSECOND", "mcs" },
        { "SQL_TSI_MILLI_SECOND", "MILLISECOND", "ms" },
        { "SQL_TSI_SECOND", "SECOND", "ss" },
        { "SQL_TSI_MINUTE", "MINUTE", "mi" },
        { "SQL_TSI_HOUR", "HOUR", "hh" },
        { "SQL_TSI_DAY", "DAY", "dd" },
        { "SQL_TSI_WEEK", "WEEK", "wk" },
        { "SQL_TSI_MONTH", "MONTH", "mm" },
        { "SQL_TSI_QUARTER", "QUARTER", "qq" },
        { "SQL_TSI_YEAR", "YEAR", "yy" }
    };

    /** the first unit that is a part of a DATE */
    private static final int DAY = 6;

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("dateadd").toFile();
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

        st.execute("SET TIME ZONE INTERVAL '1:00' HOUR TO MINUTE");
    }

    public void testAdd() throws Exception {

        String date  = "DATE '2020-01-31'";
        String stamp = "TIMESTAMP '2020-01-31 10:20:30.123456789'";
        String zoned = "TIMESTAMP '2020-01-31 10:20:30.5+3:00'";

        checkAdd(date, 5,
                 "2020-01-31 00:00:00.000000005", "2020-01-31 00:00:00.000005",
                 "2020-01-31 00:00:00.005", "2020-01-31 00:00:05",
                 "2020-01-31 00:05:00", "2020-01-31 05:00:00", "2020-02-05",
                 "2020-03-06", "2020-06-30", "2021-04-30", "2025-01-31");
        checkAdd(date, -1,
                 "2020-01-30 23:59:59.999999999", "2020-01-30 23:59:59.999999",
                 "2020-01-30 23:59:59.999", "2020-01-30 23:59:59",
                 "2020-01-30 23:59:00", "2020-01-30 23:00:00", "2020-01-30",
                 "2020-01-24", "2019-12-31", "2019-10-31", "2019-01-31");
        checkAdd(stamp, 1,
                 "2020-01-31 10:20:30.12345679",
                 "2020-01-31 10:20:30.123457789",
                 "2020-01-31 10:20:30.124456789",
                 "2020-01-31 10:20:31.123456789",
                 "2020-01-31 10:21:30.123456789",
                 "2020-01-31 11:20:30.123456789",
                 "2020-02-01 10:20:30.123456789",
                 "2020-02-07 10:20:30.123456789",
                 "2020-02-29 10:20:30.123456789",
                 "2020-04-30 10:20:30.123456789",
                 "2021-01-31 10:20:30.123456789");
        checkAdd(zoned, 100,
                 "2020-01-31 10:20:30.5000001+3:00",
                 "2020-01-31 10:20:30.5001+3:00",
                 "2020-01-31 10:20:30.6+3:00", "2020-01-31 10:22:10.5+3:00",
                 "2020-01-31 12:00:30.5+3:00", "2020-02-04 14:20:30.5+3:00",
                 "2020-05-10 10:20:30.5+3:00", "2021-12-31 10:20:30.5+3:00",
                 "2028-05-31 10:20:30.5+3:00", "2045-01-31 10:20:30.5+3:00",
                 "2120-01-31 10:20:30.5+3:00");
        checkAdd(date, 0, "2020-01-31 00:00:00", "2020-01-31 00:00:00",
                 "2020-01-31 00:00:00", "2020-01-31 00:00:00",
                 "2020-01-31 00:00:00", "2020-01-31 00:00:00", "2020-01-31",
                 "2020-01-31", "2020-01-31", "2020-01-31", "2020-01-31");
    }

    /** checks the value and the type of the result with all the names */
    private void checkAdd(String start, int count,
                          String... expected) throws SQLException {

        boolean isZoned = start.contains("+");

        for (int i = 0; i < units.length; i++) {
            String type = expected[i].length() == 10 ? "DATE"
                          : isZoned ? "TIMESTAMP WITH TIME ZONE"
                          : "TIMESTAMP";
            String value = (type.equals("DATE") ? "DATE '" : "TIMESTAMP '")
                           + expected[i] + "'";

            for (String e : add(units[i], String.valueOf(count), start)) {
                ResultSet rs = st.executeQuery("VALUES (" + e + ", CASE WHEN "
                    + e + " = " + value + " THEN 1 END)");

                rs.next();
                assertEquals(e, type, rs.getMetaData().getColumnTypeName(1));
                assertEquals(e + " " + rs.getString(1), 1, rs.getInt(2));
            }
        }
    }

    private String[] add(String[] names, String count, String start) {

        String args = ", " + count + ", " + start + ")";

        return new String[] {
            "TIMESTAMPADD(" + names[0] + args,
            "TIMESTAMPADD(" + names[1] + args,
            "DATEADD('" + names[1].toLowerCase() + "'" + args,
            "DATEADD('" + names[2] + "'" + args,
            "DATEADD(" + names[1] + args,
            "DATEADD(" + names[2].toUpperCase() + args,
            "{fn TIMESTAMPADD(" + names[0] + args + "}"
        };
    }

    private String[] diff(String[] names, String a, String b) {

        String args = ", " + a + ", " + b + ")";

        return new String[] {
            "TIMESTAMPDIFF(" + names[0] + args,
            "TIMESTAMPDIFF(" + names[1] + args,
            "DATEDIFF('" + names[1].toLowerCase() + "'" + args,
            "DATEDIFF('" + names[2] + "'" + args,
            "DATEDIFF(" + names[1] + args,
            "DATEDIFF(" + names[2].toUpperCase() + args,
            "{fn TIMESTAMPDIFF(" + names[0] + args + "}"
        };
    }

    public void testDifference() throws Exception {

        long day = 24 * 60 * 60;

        checkDifference("TIMESTAMP '2020-01-31 00:00:00'",
                        "TIMESTAMP '2021-03-01 00:00:00'",
                        day * 395 * 1000000000, day * 395 * 1000000,
                        day * 395 * 1000, day * 395, 24 * 60 * 395, 24 * 395,
                        395, 57, 14, 4, 1);
        checkDifference("DATE '2020-01-31'", "TIMESTAMP '2020-02-01 02:00:00'",
                        26 * 3600 * 1000000000L, 26 * 3600 * 1000000L,
                        26 * 3600 * 1000, 26 * 3600, 26 * 60, 26, 1, 1, 1, 0,
                        0);
        checkDifference("DATE '2020-01-31'",
                        "TIMESTAMP '2020-01-31 02:00:00+1:00'",
                        2 * 3600 * 1000000000L, 2 * 3600 * 1000000L,
                        2 * 3600 * 1000, 2 * 3600, 2 * 60, 2);
        checkDifference("TIMESTAMP '2020-01-31 10:00:00.9'",
                        "TIMESTAMP '2020-01-31 10:00:01.1'", 200000000,
                        200000, 200, 0, 0, 0, 0, 0, 0, 0, 0);

        // the result with two dates is the same as with timestamps
        checkDifference("DATE '2020-01-31'", "DATE '2021-03-01'", -1, -1, -1,
                        -1, -1, -1, 395, 57, 14, 4, 1);
        checkDifference("DATE '2020-12-31'", "DATE '2021-01-01'", -1, -1, -1,
                        -1, -1, -1, 1, 1, 1, 1, 1);

        // the first form of the difference has the later date first
        assertEquals("395", value("DATEDIFF(DATE '2021-03-01',"
                                  + " DATE '2020-01-31')"));
        assertEquals("-395", value("DATEDIFF(DATE '2020-01-31',"
                                   + " TIMESTAMP '2021-03-01 10:00:00')"));
    }

    /**
     * checks the result with all the names and with the arguments exchanged,
     * -1 is a unit that is refused for two dates
     */
    private void checkDifference(String a, String b,
                                 long... expected) throws SQLException {

        for (int i = 0; i < expected.length; i++) {
            for (String e : diff(units[i], a, b)) {
                if (expected[i] == -1) {
                    assertFails("42563", "VALUES " + e);
                } else {
                    assertEquals(e, String.valueOf(expected[i]), value(e));
                }
            }

            if (expected[i] != -1) {
                for (String e : diff(units[i], b, a)) {
                    assertEquals(e, String.valueOf(-expected[i]), value(e));
                }
            }
        }
    }

    /** the text of the expressions is stored */
    public void testStored() throws Exception {

        StringBuilder table = new StringBuilder("CREATE TABLE t(id INT, d DATE,"
            + " ts TIMESTAMP(9), z TIMESTAMP WITH TIME ZONE");
        int count = 0;

        for (int i = 0; i < units.length; i++) {
            for (String start : new String[]{ "d", "ts", "z" }) {
                String type = i < DAY && start.equals("d") ? "TIMESTAMP(9)"
                              : start.equals("d") ? "DATE"
                              : start.equals("ts") ? "TIMESTAMP(9)"
                              : "TIMESTAMP(9) WITH TIME ZONE";
                String end  = start.equals("z") ? "05:06:07+1:00'"
                                                : "05:06:07'";

                for (int j = 0; j < 6; j++) {
                    table.append(", a").append(++count).append(' ')
                         .append(type).append(" GENERATED ALWAYS AS (")
                         .append(add(units[i], "id", start)[j]).append(')');
                }

                for (int j = 0; j < 6; j++) {
                    table.append(", a").append(++count)
                         .append(" BIGINT GENERATED ALWAYS AS (")
                         .append(diff(units[i], start,
                                      "TIMESTAMP '2020-03-04 " + end)[j])
                         .append(')');
                }
            }
        }

        st.execute(table + ")");
        st.execute("INSERT INTO t(id, d, ts, z) VALUES (3, DATE '2020-01-31',"
                   + " TIMESTAMP '2020-01-31 10:20:30.123456789',"
                   + " TIMESTAMP '2020-01-31 10:20:30.5+3:00'),"
                   + " (-7, DATE '2020-03-31', TIMESTAMP '2020-03-31 23:59:59',"
                   + " TIMESTAMP '2020-12-31 23:59:59-3:00'),"
                   + " (NULL, NULL, NULL, NULL)");

        String expected = rows("SELECT * FROM t ORDER BY id");

        for (String shutdown : new String[] {
            "SHUTDOWN", "SHUTDOWN SCRIPT", "SHUTDOWN COMPACT"
        }) {
            st.execute(shutdown);
            open();
            assertEquals(shutdown, expected,
                         rows("SELECT * FROM t ORDER BY id"));
            st.execute("CREATE TABLE u AS (SELECT id, d, ts, z FROM t)"
                       + " WITH DATA");
            st.execute("DELETE FROM t");
            st.execute("INSERT INTO t(id, d, ts, z) SELECT * FROM u");
            st.execute("DROP TABLE u");
            assertEquals(expected, rows("SELECT * FROM t ORDER BY id"));
        }
    }

    public void testNames() throws Exception {

        for (String name : new String[] {
            "'dy'", "'dayofyear'", "'dw'", "'weekday'", "'DAY'", "Day"
        }) {
            assertEquals("2020-02-01",
                         value("DATEADD(" + name + ", 1, DATE '2020-01-31')"));
            assertEquals("1", value("DATEDIFF(" + name + ", DATE '2020-01-31',"
                                    + " DATE '2020-02-01')"));
        }

        assertEquals("2021-01-31",
                     value("DATEADD('yyyy', 1, DATE '2020-01-31')"));

        String stamp = "TIMESTAMP '2020-01-31 10:20:30'";

        for (String name : new String[] {
            "'tz'", "'tzoffset'", "'decade'", "''", "NULL", "HOURS", "' day'"
        }) {
            assertFails("42566",
                        "VALUES DATEADD(" + name + ", 1, " + stamp + ")");
            assertFails("42566", "VALUES DATEDIFF(" + name + ", " + stamp
                        + ", " + stamp + ")");
        }

        assertFails("42581", "VALUES TIMESTAMPADD(HOURS, 1, " + stamp + ")");
        assertFails("42581", "VALUES TIMESTAMPDIFF('hour', " + stamp + ", "
                    + stamp + ")");

        // it is not a reserved word
        st.execute("CREATE TABLE t(sql_tsi_micro_second INT)");
        st.execute("INSERT INTO t(sql_tsi_micro_second) VALUES (1)");
        assertEquals("(1)", rows("SELECT sql_tsi_micro_second FROM t"));
    }

    public void testNull() throws Exception {

        for (String[] names : units) {
            for (String e : add(names, "NULL", "DATE '2020-01-31'")) {
                assertNull(e, value(e));
            }

            for (String e : add(names, "1", "NULL")) {
                assertNull(e, value(e));
            }

            for (String e : add(names, "CAST(NULL AS INT)",
                                "CAST(NULL AS TIMESTAMP)")) {
                assertNull(e, value(e));
            }

            for (String e : diff(names, "NULL", "NULL")) {
                assertNull(e, value(e));
            }

            for (String e : diff(names, "NULL",
                                 "TIMESTAMP '2020-01-31 10:20:30'")) {
                assertNull(e, value(e));
            }

            for (String e : diff(names, "TIMESTAMP '2020-01-31 10:20:30'",
                                 "CAST(NULL AS DATE)")) {
                assertNull(e, value(e));
            }
        }
    }

    public void testTypes() throws Exception {

        for (String[] names : units) {
            for (String e : add(names, "1", "TIME '10:20:30'")) {
                assertFails("42561", "VALUES " + e);
            }

            for (String e : add(names, "'1'", "DATE '2020-01-31'")) {
                assertFails("42561", "VALUES " + e);
            }

            for (String e : diff(names, "TIME '10:20:30'",
                                 "TIME '10:20:30'")) {
                assertFails("42563", "VALUES " + e);
            }

            for (String e : diff(names, "DATE '2020-01-31'", "1")) {
                assertFails("42563", "VALUES " + e);
            }
        }
    }

    /** a number that was too large returned a date near the first one */
    public void testLargeNumbers() throws Exception {

        String[] numbers = {
            "9223372036854775807", "-9223372036854775808",
            "4611686018427387904", "-4611686018427387904",
            "3074457345618258603", "1537228672809129302",
            "-1537228672809129302", "307445734561825861", "768614336404564651",
            "106751991167300642", "213503982334602", "30500568904943",
            "-30500568904943", "1000000000000"
        };

        for (int i = 3; i < units.length; i++) {
            for (String number : numbers) {
                for (String start : new String[] {
                    "TIMESTAMP '2020-01-31 10:20:30'", "DATE '2020-01-31'",
                    "TIMESTAMP '2020-01-31 10:20:30+1:00'"
                }) {
                    for (String e : add(units[i], number, start)) {
                        assertRange("VALUES " + e);
                    }
                }
            }
        }

        // the fractions of a second have more digits
        for (String number : new String[] {
            "9223372036854775807", "-9223372036854775808"
        }) {
            for (int i = 1; i < 3; i++) {
                for (String e : add(units[i], number,
                                    "TIMESTAMP '2020-01-31 10:20:30'")) {
                    assertRange("VALUES " + e);
                }
            }
        }

        assertEquals("2312-04-11 23:47:16.854775807",
                     value("TIMESTAMPADD(NANOSECOND, 9223372036854775807,"
                           + " TIMESTAMP '2020-01-01 00:00:00')"));
        assertEquals("1727-09-22 00:12:43.145224192",
                     value("TIMESTAMPADD(NANOSECOND, -9223372036854775808,"
                           + " TIMESTAMP '2020-01-01 00:00:00')"));

        // the largest numbers that fit
        assertEquals("9999-12-31", value("DATEADD('day', 2914603,"
                                         + " DATE '2020-02-01')"));
        assertEquals("9999-12-25 00:00:00",
                     value("CAST(DATEADD('week', 416371,"
                           + " DATE '2020-02-01') AS TIMESTAMP(0))"));
        assertEquals("0001-01-01", value("DATEADD('month', -24228,"
                                         + " DATE '2020-01-01')"));
        assertFails("22008", "VALUES DATEADD('month', -24229,"
                    + " DATE '2020-01-01')");
    }

    public void testLargeDifference() throws Exception {

        for (String e : diff(units[0], "TIMESTAMP '1700-01-01 00:00:00'",
                             "TIMESTAMP '2020-01-01 00:00:00'")) {
            assertRange("VALUES " + e);
        }

        for (String e : diff(units[0], "TIMESTAMP '9999-01-01 00:00:00'",
                             "TIMESTAMP '0001-01-01 00:00:00'")) {
            assertRange("VALUES " + e);
        }

        assertEquals("9223286400000000000",
                     value("TIMESTAMPDIFF(NANOSECOND,"
                           + " TIMESTAMP '1727-09-23 00:00:00',"
                           + " TIMESTAMP '2020-01-01 00:00:00')"));
        assertEquals("9223372036854775807",
                     value("TIMESTAMPDIFF(NANOSECOND,"
                           + " TIMESTAMP '2020-01-01 00:00:00',"
                           + " TIMESTAMP '2312-04-11 23:47:16.854775807')"));
        assertRange("VALUES TIMESTAMPDIFF(NANOSECOND,"
                    + " TIMESTAMP '2020-01-01 00:00:00',"
                    + " TIMESTAMP '2312-04-11 23:47:16.854775808')");

        // the other units have no limit in the years 1 to 9999
        String[] expected = {
            "315537984000000000", "315537984000000", "315537984000",
            "5258966400", "87649440", "3652060", "521723", "119987", "39995",
            "9998"
        };

        for (int i = 0; i < expected.length; i++) {
            for (String e : diff(units[i + 1],
                                 "TIMESTAMP '0001-01-01 00:00:00'",
                                 "TIMESTAMP '9999-12-31 00:00:00'")) {
                assertEquals(e, expected[i], value(e));
            }
        }
    }

    public void testAddMonths() throws Exception {

        assertEquals("2020-02-29 00:00:00",
                     value("ADD_MONTHS(DATE '2020-01-31', 1)"));
        assertEquals("2020-03-31 00:00:00",
                     value("ADD_MONTHS(DATE '2020-02-29', 1.9)"));
        assertNull(value("ADD_MONTHS(DATE '2020-01-31', NULL)"));
        assertNull(value("ADD_MONTHS(NULL, 1)"));

        // one month was added
        assertRange("VALUES ADD_MONTHS(DATE '2020-01-31', 4294967297)");

        for (String number : new String[] {
            "2147483647", "-2147483648", "9223372036854775807", "1E30",
            "-1E300", "-4294967295"
        }) {
            assertRange("VALUES ADD_MONTHS(DATE '2020-01-31', " + number
                        + ")");
        }

        for (String number : new String[] {
            "'1'", "INTERVAL '1' MONTH", "TRUE", "DATE '2020-01-31'"
        }) {
            assertFails("42563", "VALUES ADD_MONTHS(DATE '2020-01-31', "
                        + number + ")");
        }
    }

    /** a value or an interval that is out of the range */
    private void assertRange(String sql) {

        try {
            ResultSet rs = st.executeQuery(sql);

            rs.next();
            fail(sql + " " + rs.getString(1));
        } catch (SQLException e) {
            assertTrue(sql + " " + e,
                       "22003 22008 22015".contains(e.getSQLState()));
        }
    }

    private String value(String expression) throws SQLException {

        ResultSet rs = st.executeQuery("VALUES " + expression);

        rs.next();

        return rs.getString(1);
    }

    private String rows(String sql) throws SQLException {

        ResultSet     rs    = st.executeQuery(sql);
        int           count = rs.getMetaData().getColumnCount();
        StringBuilder sb    = new StringBuilder();

        while (rs.next()) {
            sb.append('(');

            for (int i = 1; i <= count; i++) {
                sb.append(i == 1 ? "" : ", ").append(rs.getString(i));
            }

            sb.append(')');
        }

        return sb.toString();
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
