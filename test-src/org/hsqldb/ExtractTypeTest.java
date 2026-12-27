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
import java.time.format.TextStyle;
import java.util.Locale;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The parts of a date or time have the declared type, so they are the same in
 * a new table, a UNION, a CASE or a view.
 */
@ForSubject(FunctionSQL.class)
public class ExtractTypeTest extends TestCase {

    /** Each day of the week and each month. */
    private static final int ROWS = 366;
    private Connection       c;
    private Statement        s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:extract", "SA", "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(id INT, d DATE, ts TIMESTAMP(3),"
                  + " tz TIMESTAMP(0) WITH TIME ZONE, i TIME(2),"
                  + " y INTERVAL YEAR(4) TO MONTH,"
                  + " x INTERVAL DAY(4) TO SECOND(3))");

        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO t VALUES (?, DATE '2020-01-01' + ? DAY,"
                + " TIMESTAMP '2020-01-01 10:11:12.345' + ? DAY,"
                + " TIMESTAMP '2020-01-01 23:11:12-3:30' + ? DAY,"
                + " TIME '10:11:12.34' + ? MINUTE,"
                + " INTERVAL '1-1' YEAR TO MONTH * ?,"
                + " INTERVAL '1 02:03:04.567' DAY TO SECOND * ?)")) {
            for (int i = 0; i < ROWS; i++) {
                for (int j = 1; j <= 7; j++) {
                    p.setInt(j, i);
                }

                p.addBatch();
            }

            p.executeBatch();
        }

        s.execute("INSERT INTO t(id) VALUES (" + ROWS + ")");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    public void testNames() throws Exception {
        try (ResultSet r = s.executeQuery("SELECT DAYNAME(d), MONTHNAME(d),"
                + " EXTRACT(DAY_NAME FROM d), EXTRACT(MONTH_NAME FROM d)"
                + " FROM t WHERE id < " + ROWS + " ORDER BY id")) {
            for (int i = 0; i < ROWS; i++) {
                LocalDate date = LocalDate.of(2020, 1, 1).plusDays(i);
                String day = date.getDayOfWeek().getDisplayName(TextStyle.FULL,
                    Locale.ENGLISH);
                String month = date.getMonth().getDisplayName(TextStyle.FULL,
                    Locale.ENGLISH);

                assertTrue(r.next());
                assertEquals(day, r.getString(1));
                assertEquals(month, r.getString(2));
                assertEquals(day, r.getString(3));
                assertEquals(month, r.getString(4));
            }

            for (int i = 1; i < 5; i++) {
                assertEquals(java.sql.Types.VARCHAR,
                             r.getMetaData().getColumnType(i));
                assertTrue(r.getMetaData().getPrecision(i) >= 9);
                assertTrue(r.getMetaData().getColumnDisplaySize(i) >= 9);
            }
        }
    }

    /** All parts of all types. */
    public void testParts() throws Exception {
        String   date = " YEAR MONTH DAY DAY_NAME MONTH_NAME QUARTER"
                        + " DAY_OF_MONTH DAY_OF_YEAR DAY_OF_WEEK WEEK_OF_YEAR"
                        + " ISO_WEEK_OF_YEAR";
        String   time = " HOUR MINUTE SECOND";
        String   more = " SECONDS_SINCE_MIDNIGHT MILLISECOND MICROSECOND"
                        + " NANOSECOND";
        String[] parts = {
            "d" + date, "ts" + date + time + more,
            "tz" + date + time + more + " TIMEZONE_HOUR TIMEZONE_MINUTE",
            "i" + time + more, "y YEAR MONTH", "x DAY" + time
        };

        for (String line : parts) {
            String[] items = line.split(" ");

            for (int i = 1; i < items.length; i++) {
                check("EXTRACT(" + items[i] + " FROM " + items[0] + ")");
            }
        }
    }

    public void testExpressions() throws Exception {
        for (String name : new String[]{ "DAYNAME(d)", "MONTHNAME(ts)",
                "DAYNAME(tz)", "TO_CHAR(d, 'DAY')", "TO_CHAR(d, 'MONTH')" }) {
            for (String form : new String[] {
                "#", "# || 'x'", "'x' || #", "# || #", "UPPER(#)", "LOWER(#)",
                "TRIM(#)", "LEFT(#, 4)", "RIGHT(#, 4)", "REPEAT(#, 3)",
                "REPLACE(#, 'a', 'bcd')", "SUBSTRING(# FROM 2)",
                "REVERSE(#)", "INSERT(#, 1, 0, 'abc')", "CONCAT(#, #, 'x')",
                "CONCAT_WS(',', #, #)", "COALESCE(#, 'a')", "NULLIF(#, 'a')",
                "GREATEST(#, 'a')", "RPAD(#, 12)", "HEX(#)",
                "CAST(# AS VARCHAR(20))", "CAST(# AS CHAR(12))",
                "OVERLAY(# PLACING # FROM 2)"
            }) {
                check(form.replace("#", name));
            }
        }
    }

    /** The value is the same in all places that use its type. */
    private void check(String e) throws SQLException {
        String expected = get("SELECT " + e + " FROM t ORDER BY id");
        String none     = " WHERE id < 0 ";

        assertEquals(e, expected,
                     get("SELECT CASE WHEN id >= 0 THEN " + e
                         + " ELSE NULL END FROM t ORDER BY id"));
        assertEquals(e, expected,
                     get("SELECT x FROM (SELECT id, " + e
                         + " FROM t UNION ALL SELECT -1, " + e + " FROM t"
                         + none + ") AS u(id, x) ORDER BY id"));

        if (get("SELECT CASE WHEN (" + e + ") IS NULL THEN NULL ELSE 'x' END"
                + " FROM t WHERE id = " + ROWS).equals("null")) {
            String text = "SELECT x FROM (SELECT id, CAST(" + e
                          + " AS VARCHAR(100)) FROM t) AS u(id, x)"
                          + " ORDER BY id";

            // a short text does not limit the length of the result
            if (isCharacter(e)) {
                assertEquals(e, get(text),
                             get("SELECT x FROM (SELECT id, " + e
                                 + " FROM t UNION SELECT -1, 'a' FROM t" + none
                                 + ") AS u(id, x) ORDER BY id"));
                assertEquals(e, get(text),
                             get("SELECT CASE WHEN id < 0 THEN 'a' ELSE " + e
                                 + " END FROM t ORDER BY id"));
            }
        }

        s.execute("CREATE TABLE z AS (SELECT id, " + e
                  + " x FROM t) WITH DATA");
        assertEquals(e, expected, get("SELECT x FROM z ORDER BY id"));
        s.execute("DROP TABLE z");
        s.execute("CREATE VIEW v AS SELECT id, " + e + " x FROM t");
        assertEquals(e, expected, get("SELECT x FROM v ORDER BY id"));
        s.execute("DROP VIEW v");
        s.execute("DECLARE LOCAL TEMPORARY TABLE z AS (SELECT id, " + e
                  + " x FROM t) WITH DATA ON COMMIT PRESERVE ROWS");
        assertEquals(e, expected, get("SELECT x FROM z ORDER BY id"));
        s.execute("DROP TABLE SESSION.z");
    }

    private boolean isCharacter(String e) throws SQLException {
        try (ResultSet r = s.executeQuery("SELECT " + e
                                          + " FROM t WHERE id = 1")) {
            return r.getMetaData().getColumnType(1) == java.sql.Types.VARCHAR;
        }
    }

    private String get(String sql) throws SQLException {
        return WaitTestCase.get(s, sql);
    }
}
