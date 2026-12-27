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
import java.sql.Timestamp;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.DateTimeType;

import junit.framework.TestCase;

/**
 * All positions of two periods against each other.
 */
@ForSubject(DateTimeType.class)
public class OverlapsPredicateTest extends TestCase {

    private static final int COUNT = 5;

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:overlaps", "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String sql) throws SQLException {

        try (ResultSet rs = s.executeQuery(sql)) {
            StringBuilder sb = new StringBuilder();

            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }

            return sb.toString().trim();
        } catch (SQLException e) {
            throw new SQLException(sql + ' ' + e, e);
        }
    }

    /** the definition of the SQL Standard, the limits can be exchanged */
    private static boolean overlaps(int a, int b, int c, int d) {

        int s1 = Math.min(a, b);
        int t1 = Math.max(a, b);
        int s2 = Math.min(c, d);
        int t2 = Math.max(c, d);

        return s1 > s2 && !(s1 >= t2 && t1 >= t2)
               || s2 > s1 && !(s2 >= t1 && t2 >= t1) || s1 == s2;
    }

    public void testValues() throws SQLException {

        String[][] types = {

            // the value and the interval, # is a number
            { "DATE '2020-01-0#'", "INTERVAL '#' DAY" },
            { "TIMESTAMP '2020-01-01 0#:00:00'", "INTERVAL '#' HOUR" },
            { "TIMESTAMP '2020-01-01 10:0#:00+1:00'", "INTERVAL '#' MINUTE" },
            { "TIME '0#:00:00'", "INTERVAL '#' HOUR" },
            { "DATE '202#-02-01'", "INTERVAL '#' YEAR" }
        };

        for (String[] type : types) {
            s.execute("DROP TABLE t IF EXISTS");
            s.execute("CREATE TABLE t(a " + (type[0].contains("+")
                                             ? "TIMESTAMP WITH TIME ZONE"
                                             : type[0].substring(
                                                 0, type[0].indexOf(' ')))
                      + ", n INT PRIMARY KEY)");

            for (int i = 1; i <= COUNT; i++) {
                s.execute("INSERT INTO t VALUES (" + type[0].replace("#",
                          "" + i) + ", " + i + ")");
            }

            StringBuilder expected = new StringBuilder();

            for (int i = 0; i < COUNT * COUNT * COUNT * COUNT; i++) {
                int     a      = i / (COUNT * COUNT * COUNT) + 1;
                int     b      = i / (COUNT * COUNT) % COUNT + 1;
                int     c      = i / COUNT % COUNT + 1;
                int     d      = i % COUNT + 1;
                String  va     = type[0].replace("#", "" + a);
                String  vb     = type[0].replace("#", "" + b);
                String  vc     = type[0].replace("#", "" + c);
                String  vd     = type[0].replace("#", "" + d);
                boolean result = overlaps(a, b, c, d);
                String  sql    = "(" + va + ", " + vb + ") OVERLAPS (" + vc
                                 + ", " + vd + ")";

                expected.append(result ? "1 " : "0 ");

                assertEquals(sql, result ? "1" : "0",
                             get("CALL CASE WHEN " + sql
                                 + " THEN 1 ELSE 0 END"));

                if (b >= a && d >= c) {
                    String ib = type[1].replace("#", "" + (b - a));
                    String id = type[1].replace("#", "" + (d - c));

                    sql = "(" + va + ", " + ib + ") OVERLAPS (" + vc + ", "
                          + id + ")";

                    assertEquals(sql, result ? "1" : "0",
                                 get("CALL CASE WHEN " + sql
                                     + " THEN 1 ELSE 0 END"));

                    sql = "(" + va + ", " + vb + ") OVERLAPS (" + vc + ", "
                          + id + ")";

                    assertEquals(sql, result ? "0" : "1",
                                 get("CALL CASE WHEN NOT " + sql
                                     + " THEN 1 ELSE 0 END"));
                }

                if (b > a && d > c) {
                    sql = "PERIOD (" + va + ", " + vb + ") OVERLAPS PERIOD ("
                          + vc + ", " + vd + ")";

                    assertEquals(sql, result ? "1" : "0",
                                 get("CALL CASE WHEN " + sql
                                     + " THEN 1 ELSE 0 END"));
                }
            }

            // the same with columns
            assertEquals(type[0], expected.toString().trim(),
                         get("SELECT CASE WHEN (a.a, b.a) OVERLAPS (c.a, d.a)"
                             + " THEN 1 ELSE 0 END FROM t a, t b, t c, t d"
                             + " ORDER BY a.n, b.n, c.n, d.n"));

            // no difference when the periods are exchanged
            assertEquals(type[0], "0",
                         get("SELECT COUNT(*) FROM t a, t b, t c, t d WHERE"
                             + " (a.a, b.a) OVERLAPS (c.a, d.a) AND NOT"
                             + " (c.a, d.a) OVERLAPS (a.a, b.a)"));
        }
    }

    public void testNull() throws SQLException {

        String[] values = {
            "DATE '2020-01-01'", "DATE '2020-01-05'", "CAST(NULL AS DATE)"
        };

        for (String a : values) {
            for (String b : values) {
                for (String c : values) {
                    for (String d : values) {
                        String sql = "(" + a + ", " + b + ") OVERLAPS (" + c
                                     + ", " + d + ")";

                        if (sql.contains("NULL")) {
                            assertEquals(sql, "null",
                                         get("CALL CASE WHEN " + sql
                                             + " THEN 1 WHEN NOT " + sql
                                             + " THEN 0 END"));
                        }
                    }
                }
            }
        }

        assertEquals("null",
                     get("CALL CASE WHEN (DATE '2020-01-01', CAST(NULL AS"
                         + " INTERVAL DAY)) OVERLAPS (DATE '2020-01-01', DATE"
                         + " '2020-01-01') THEN 1 ELSE NULL END"));
    }

    /** a DATE is the beginning of the day */
    public void testMixedTypes() throws SQLException {

        String[][] tests = {
            { "DATE '2020-01-02'", "DATE '2020-01-02'",
              "TIMESTAMP '2020-01-02 00:00:00'",
              "TIMESTAMP '2020-01-02 00:00:01'", "1" },
            { "DATE '2020-01-02'", "DATE '2020-01-02'",
              "TIMESTAMP '2020-01-01 23:59:59'",
              "TIMESTAMP '2020-01-02 00:00:01'", "1" },
            { "DATE '2020-01-02'", "DATE '2020-01-02'",
              "TIMESTAMP '2020-01-01 23:59:59'",
              "TIMESTAMP '2020-01-02 00:00:00'", "0" },
            { "DATE '2020-01-02'", "INTERVAL '1' DAY",
              "TIMESTAMP '2020-01-02 23:59:59.999999'", "INTERVAL '0' SECOND",
              "1" },
            { "DATE '2020-01-02'", "INTERVAL '1' DAY",
              "TIMESTAMP '2020-01-03 00:00:00'", "INTERVAL '0' SECOND", "0" }
        };

        for (String[] test : tests) {
            String first  = "(" + test[0] + ", " + test[1] + ")";
            String second = "(" + test[2] + ", " + test[3] + ")";

            assertEquals(first + second, test[4],
                         get("CALL CASE WHEN " + first + " OVERLAPS " + second
                             + " THEN 1 ELSE 0 END"));
            assertEquals(first + second, test[4],
                         get("CALL CASE WHEN " + second + " OVERLAPS " + first
                             + " THEN 1 ELSE 0 END"));
        }
    }

    public void testParameters() throws SQLException {

        s.execute("CREATE TABLE t(a TIMESTAMP(0), b TIMESTAMP(0))");
        s.execute("INSERT INTO t VALUES (TIMESTAMP '2020-01-01 10:00:00',"
                  + " TIMESTAMP '2020-01-01 10:00:00')");

        try (PreparedStatement p = c.prepareStatement(
                "SELECT COUNT(*) FROM t WHERE (a, b) OVERLAPS (?, ?)")) {
            for (int i = 8; i <= 11; i++) {
                for (int j = 8; j <= 11; j++) {
                    p.setTimestamp(1, Timestamp.valueOf("2020-01-01 " + i
                                                        + ":00:00"));
                    p.setTimestamp(2, Timestamp.valueOf("2020-01-01 " + j
                                                        + ":00:00"));

                    try (ResultSet rs = p.executeQuery()) {
                        rs.next();
                        assertEquals(i + " " + j, overlaps(10, 10, i, j)
                                                  ? 1
                                                  : 0, rs.getInt(1));
                    }
                }
            }
        }
    }
}
