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

import junit.framework.TestCase;

/**
 * Comparisons and differences of values with and without a time zone. A value
 * without one has the time zone of the session, on both sides.
 */
public class TimeZoneComparisonTest extends TestCase {

    private static final String[] zones = {
        "INTERVAL '2:00' HOUR TO MINUTE", "INTERVAL '-5:30' HOUR TO MINUTE",
        "INTERVAL '0:00' HOUR TO MINUTE", "'Europe/Prague'"
    };
    private Connection            c;
    private Statement             s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:zones", "SA", "");
        s = c.createStatement();

        s.execute("SET TIME ZONE INTERVAL '2:00' HOUR TO MINUTE");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(sb.length() == 0
                              ? ""
                              : " ").append(rs.getString(i));
                }
            }
        } catch (SQLException e) {
            return e.getSQLState();
        }

        return sb.toString();
    }

    /** # is the first column and ? the second one */
    private static final String[] forms = {
        "SELECT a.id, b.id FROM a, b WHERE # @ ?",
        "SELECT a.id, b.id FROM b, a WHERE # @ ?",
        "SELECT a.id, b.id FROM a JOIN b ON # @ ?",
        "SELECT a.id, b.id FROM a LEFT JOIN b ON # @ ? WHERE b.id IS NOT NULL",
        "SELECT a.id, b.id FROM a, b WHERE (#, a.o) @ (?, b.o)",
        "SELECT a.id, b.id FROM a, b WHERE (a.o, #) @ (b.o, ?)",
        "SELECT a.id, b.id FROM a, b WHERE ((SELECT #, a.o FROM one)) @"
        + " (?, b.o)",
        "SELECT a.id, b.id FROM a, b WHERE (#, a.o) @ ((SELECT ?, b.o FROM"
        + " one))",
        "SELECT a.id, b.id FROM a, b WHERE ((SELECT #, a.o FROM one)) @"
        + " ((SELECT ?, b.o FROM one))",
        "SELECT a.id, b.id FROM a, b WHERE # @ (SELECT ? FROM one)",
        "SELECT a.id, b.id FROM a, b WHERE (SELECT # FROM one) @ ?",
        "SELECT a.id, b.id FROM a, b WHERE # @ ANY (SELECT ? FROM one)",
        "SELECT a.id, b.id FROM a, b WHERE # @ ALL (SELECT ? FROM one)",
        "SELECT a.id, b.id FROM a, b WHERE ARRAY[#] @ ARRAY[?] AND # IS NOT NULL"
        + " AND ? IS NOT NULL",
        "SELECT a.id, b.id FROM a, b WHERE CASE WHEN # @ ? THEN 1 END = 1",
        "SELECT a.id, b.id FROM a, b WHERE NOT (NOT (# @ ?))"
    };

    /** the condition depends only on the pair of the values */
    private static final String[] equalForms = {
        "SELECT a.id, b.id FROM a, b WHERE # IN (?)",
        "SELECT a.id, b.id FROM a, b WHERE # IN (?, ?)",
        "SELECT a.id, b.id FROM a, b WHERE (#, 1) IN ((?, 1), (?, 1))",
        "SELECT a.id, b.id FROM a, b WHERE # IN (SELECT ? FROM one)",
        "SELECT a.id, b.id FROM a, b WHERE NOT (# NOT IN (?))",
        "SELECT a.id, b.id FROM a, b WHERE # IS NOT DISTINCT FROM ? AND # IS"
        + " NOT NULL",
        "SELECT a.id, b.id FROM a, b WHERE # BETWEEN ? AND ?",
        "SELECT a.id, b.id FROM a, b WHERE CASE # WHEN ? THEN 1 END = 1",
        "SELECT a.id, b.id FROM a, b WHERE NULLIF(#, ?) IS NULL AND # IS NOT"
        + " NULL",
        "SELECT a.id, b.id FROM a, b WHERE DECODE(#, ?, 1) = 1 AND # IS NOT"
        + " NULL",
        "SELECT a.id, b.id FROM a, b WHERE # MATCH (SELECT ? FROM one) AND #"
        + " IS NOT NULL",
        "SELECT a.id, b.id FROM a, b WHERE # MATCH UNIQUE FULL (SELECT ? FROM"
        + " one) AND # IS NOT NULL",
        "SELECT a.id, b.id FROM a, b WHERE EXISTS (SELECT 1 FROM one WHERE # ="
        + " ?)",
        "SELECT a.id, b.id FROM a, b WHERE (SELECT COUNT(*) FROM (SELECT #"
        + " FROM one UNION SELECT ? FROM one) u) = 1 AND # IS NOT NULL",
        "SELECT a.id, b.id FROM a, b WHERE EXISTS (SELECT # FROM one INTERSECT"
        + " SELECT ? FROM one) AND # IS NOT NULL"
    };

    /** first type, second type, type of the comparison, values */
    private static final String[][] types = {
        { "TIMESTAMP(0)", "TIMESTAMP(0) WITH TIME ZONE", "TIMESTAMP(0)",
          "TIMESTAMP" },
        { "TIMESTAMP(3)", "TIMESTAMP(0) WITH TIME ZONE", "TIMESTAMP(3)",
          "TIMESTAMP" },
        { "TIMESTAMP(0)", "TIMESTAMP(6) WITH TIME ZONE", "TIMESTAMP(6)",
          "TIMESTAMP" },
        { "DATE", "TIMESTAMP(0) WITH TIME ZONE", "TIMESTAMP(0)",
          "TIMESTAMP" },
        { "TIME(0)", "TIME(0) WITH TIME ZONE", "TIME(0)", "TIME" },
        { "TIME(3)", "TIME(0) WITH TIME ZONE", "TIME(3)", "TIME" }
    };
    private static final String[]   dates = {
        "2020-01-01 00:00:00", "2020-01-01 02:00:00", "2019-12-31 22:00:00",
        "2020-01-01 05:30:00", "2020-01-01 00:00:00.5", "2020-01-02 00:00:00",
        "2020-10-25 01:30:00", "2020-10-25 02:30:00", "2020-10-25 03:30:00",
        "2020-03-29 01:30:00", "2020-03-29 02:30:00", "2020-03-29 03:30:00",
        "2020-07-01 00:00:00"
    };
    private static final String[]   times = {
        "00:00:00", "02:00:00", "22:00:00", "05:30:00", "02:00:00.5",
        "23:59:59", "12:00:00"
    };
    private static final String[]   displacements = { "+0:00", "+2:00",
            "-5:30", "+1:00" };

    private void createTables(String[] type) throws SQLException {

        s.execute("DROP TABLE a IF EXISTS");
        s.execute("DROP TABLE b IF EXISTS");
        s.execute("DROP TABLE one IF EXISTS");
        s.execute("CREATE TABLE one(o INT)");
        s.execute("INSERT INTO one VALUES 1");
        s.execute("CREATE TABLE a(id INT GENERATED BY DEFAULT AS IDENTITY, v "
                  + type[0] + ", o INT DEFAULT 1)");
        s.execute("CREATE TABLE b(id INT GENERATED BY DEFAULT AS IDENTITY, v "
                  + type[1] + ", o INT DEFAULT 1)");
        s.execute("INSERT INTO a(v) VALUES NULL");
        s.execute("INSERT INTO b(v) VALUES NULL");

        String[] values = type[3].equals("TIME")
                          ? times
                          : dates;

        for (int i = 0; i < values.length; i++) {
            s.execute("INSERT INTO a(v) VALUES CAST(" + type[3] + " '"
                      + values[i] + "' AS " + type[0] + ")");
            s.execute("INSERT INTO b(v) VALUES CAST(" + type[3] + " '"
                      + values[i] + displacements[i % 4] + "' AS " + type[1]
                      + ")");
            s.execute("INSERT INTO b(v) VALUES CAST(" + type[3] + " '"
                      + values[i] + displacements[(i + 1) % 4] + "' AS "
                      + type[1] + ")");
        }
    }

    /** the same result with both orders of the values as with a cast */
    public void testAllConditions() throws SQLException {

        String[][] operators = {
            { "=", "=" }, { "<>", "<>" }, { "<", ">" }, { "<=", ">=" },
            { ">", "<" }, { ">=", "<=" }
        };
        int        pairs     = 0;

        for (int t = 0; t < types.length; t++) {
            String[] type = types[t];

            createTables(type);

            for (int z = 0; z < zones.length; z++) {
                s.execute("SET TIME ZONE " + zones[z]);

                for (int index = 0; index < 2; index++) {
                    if (index == 1) {
                        s.execute("CREATE INDEX xa ON a(v)");
                        s.execute("CREATE INDEX xb ON b(v)");
                    }

                    for (String[] operator : operators) {
                        String expected =
                            query("SELECT a.id, b.id FROM a, b WHERE CAST(a.v"
                                  + " AS " + type[2] + " WITH TIME ZONE) "
                                  + operator[0]
                                  + " b.v ORDER BY a.id, b.id");

                        assertTrue(expected, expected.length() > 5
                                             || operator[0].equals("="));

                        pairs += expected.split(" ").length;

                        for (String form : forms) {
                            if (form.contains("ARRAY")
                                    && operator[0].charAt(0) != '='
                                    && !operator[0].equals("<>")) {
                                continue;
                            }

                            check(type, form.replace("@", operator[0]), "a.v",
                                  "b.v", expected);
                            check(type, form.replace("@", operator[1]), "b.v",
                                  "a.v", expected);
                        }

                        if (operator[0].equals("=")) {
                            for (String form : equalForms) {
                                check(type, form, "a.v", "b.v", expected);
                                check(type, form, "b.v", "a.v", expected);
                            }
                        }
                    }
                }

                s.execute("DROP INDEX xa");
                s.execute("DROP INDEX xb");
            }
        }

        assertTrue(String.valueOf(pairs), pairs > 10000);
    }

    private void check(String[] type, String form, String first,
                       String second, String expected) throws SQLException {

        // the rows of the two tables are exchanged in the row values
        if (first.equals("b.v")) {
            form = form.replace("a.o", "x.o").replace("b.o", "a.o")
                       .replace("x.o", "b.o");
        }

        String sql = form.replace("#", first).replace("?", second)
                     + " ORDER BY a.id, b.id";

        assertEquals(type[0] + ' ' + sql, expected, query(sql));
    }

    public void testKnownValues() throws SQLException {

        s.execute("CREATE TABLE f(t TIMESTAMP(0), d DATE, i TIME(0))");
        s.execute("CREATE TABLE g(z TIMESTAMP(0) WITH TIME ZONE, y TIME(0)"
                  + " WITH TIME ZONE)");
        s.execute("INSERT INTO f VALUES (TIMESTAMP '2020-01-01 00:00:00',"
                  + " DATE '2020-01-01', TIME '01:00:00')");
        s.execute("INSERT INTO g VALUES (TIMESTAMP '2019-12-31"
                  + " 22:00:00+0:00', TIME '23:00:00+0:00')");

        String[][] expressions = {
            { "z = t", "t = z", "TRUE" },
            { "z = d", "d = z", "TRUE" },
            { "y = i", "i = y", "TRUE" },
            { "z < t", "t < z", "FALSE" },
            { "z - t", "t - z", "0 00:00:00.000000000" },
            { "y - i", "i - y", "0 00:00:00.000000000" },
            { "z - d", "z - (d + INTERVAL '0' DAY)", "0 00:00:00.000000000" },
            { "d - z", "(d - z) DAY", "0" },
            { "(z - t) SECOND(5,0)", "(d - z) SECOND(5,0)", "0" },
            { "(d + INTERVAL '3' DAY - z) HOUR",
              "(t + INTERVAL '3' DAY - z) HOUR", "72" },
            { "NULLIF(z, d)", "NULLIF(d, z)", "null" },
            { "DECODE(z, d, 1, 0)", "DECODE(d, z, 1, 0)", "1" },
            { "CASE z WHEN t THEN 1 ELSE 0 END",
              "CASE t WHEN z THEN 1 ELSE 0 END", "1" },
            { "GREATEST(d, z) = z", "GREATEST(z, d) = z", "TRUE" },
            { "LEAST(d, z) = t", "LEAST(z, d) = t", "TRUE" },
            { "z = TIMESTAMP '2020-01-01 00:00:00'",
              "TIMESTAMP '2020-01-01 00:00:00' = z", "TRUE" },
            { "z IN (TIMESTAMP '2020-01-01 00:00:00')",
              "t IN (TIMESTAMP '2019-12-31 22:00:00+0:00')", "TRUE" },
            { "z = '2020-01-01 00:00:00'", "'2020-01-01 00:00:00' = z",
              "TRUE" },
            { "z = '2019-12-31 23:00:00+1:00'",
              "'2019-12-31 23:00:00+1:00' = z", "TRUE" },
            { "z > '2019-12-31 23:00:00'", "'2019-12-31 23:00:00' < z",
              "TRUE" },
            { "y = '01:00:00'", "'22:00:00-1:00' = y", "TRUE" },
            { "z = 'abc'", "'abc' = z", "42562" },
            { "z = y", "y = z", "42562" }, { "d = y", "y = d", "42562" },
            { "z = i", "i = z", "42562" }, { "z = 1", "1 = z", "42562" },
            { "(t, t + INTERVAL '1' HOUR) OVERLAPS (z, INTERVAL '1' MINUTE)",
              "(z, INTERVAL '1' MINUTE) OVERLAPS (t, t + INTERVAL '1' HOUR)",
              "TRUE" },
            { "PERIOD (t, t + INTERVAL '1' HOUR) EQUALS PERIOD (z, z +"
              + " INTERVAL '1' HOUR)",
              "PERIOD (z, z + INTERVAL '1' HOUR) EQUALS PERIOD (t, t +"
              + " INTERVAL '1' HOUR)", "TRUE" },
            { "PERIOD (t, t + INTERVAL '1' HOUR) CONTAINS z",
              "PERIOD (z, z + INTERVAL '1' HOUR) CONTAINS t", "TRUE" },
            { "DATEDIFF('SECOND', z, t)", "DATEDIFF('SECOND', t, z)", "0" }
        };

        for (String[] e : expressions) {
            for (int i = 0; i < 2; i++) {
                String result = query("SELECT CAST(" + e[i]
                                      + " AS VARCHAR(40)) FROM f, g");

                if (result.length() == 5 && result.startsWith("4")) {
                    result = query("SELECT " + e[i] + " FROM f, g");
                }

                assertEquals(e[i], e[2], result.replaceFirst("^-0", "0"));
            }
        }

        assertEquals("TRUE TRUE",
                     query("SELECT ARRAY[t] = ARRAY[z], ARRAY[z] = ARRAY[d]"
                           + " FROM f, g"));
        assertEquals("1", query("SELECT COUNT(*) FROM f NATURAL JOIN (SELECT z"
                                + " AS t FROM g)"));
    }

    /** the time zone of the session is used when a statement is executed */
    public void testPreparedStatement() throws SQLException {

        s.execute("CREATE TABLE g(id INT, z TIMESTAMP(0) WITH TIME ZONE)");
        s.execute("CREATE INDEX x ON g(z)");
        s.execute("INSERT INTO g VALUES (0, TIMESTAMP '2020-01-01"
                  + " 00:00:00+0:00'), (1, TIMESTAMP '2020-01-01"
                  + " 00:00:00+1:00'), (2, TIMESTAMP '2020-01-01"
                  + " 00:00:00+2:00')");

        String[] conditions = { "z = TIMESTAMP '2020-01-01 00:00:00'",
                                "TIMESTAMP '2020-01-01 00:00:00' = z",
                                "z = DATE '2020-01-01'",
                                "z = CAST(? AS TIMESTAMP(0))",
                                "z IN (CAST(? AS TIMESTAMP(0)))",
                                "(z, 1) = (CAST(? AS TIMESTAMP(0)), 1)" };

        for (String condition : conditions) {
            try (PreparedStatement ps =
                    c.prepareStatement("SELECT id FROM g WHERE "
                                       + condition)) {
                if (condition.contains("?")) {
                    ps.setString(1, "2020-01-01 00:00:00");
                }

                for (int i = 0; i < 3; i++) {
                    s.execute("SET TIME ZONE INTERVAL '" + i
                              + ":00' HOUR TO MINUTE");

                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(condition + ' ' + i, rs.next());
                        assertEquals(condition, i, rs.getInt(1));
                        assertFalse(rs.next());
                    }
                }
            }
        }
    }

    public void testUpdateAndDelete() throws SQLException {

        s.execute("CREATE TABLE f(id INT PRIMARY KEY, t TIMESTAMP(0))");
        s.execute("CREATE TABLE g(id INT PRIMARY KEY, z TIMESTAMP(0) WITH TIME"
                  + " ZONE, n INT)");
        s.execute("INSERT INTO f VALUES (1, TIMESTAMP '2020-01-01 02:00:00')");
        s.execute("INSERT INTO g VALUES (1, TIMESTAMP '2020-01-01"
                  + " 00:00:00+0:00', 0), (2, TIMESTAMP '2020-01-01"
                  + " 02:00:00+0:00', 0)");
        s.execute("UPDATE g SET n = 1 WHERE z = (SELECT t FROM f)");
        assertEquals("1 0", query("SELECT n FROM g ORDER BY id"));
        s.execute("MERGE INTO g USING f ON g.z = f.t WHEN MATCHED THEN UPDATE"
                  + " SET n = 2");
        assertEquals("2 0", query("SELECT n FROM g ORDER BY id"));
        assertEquals(1, s.executeUpdate("DELETE FROM g WHERE z > (SELECT t"
                                        + " FROM f)"));
        assertEquals("1", query("SELECT id FROM g"));
        assertEquals(1, s.executeUpdate("DELETE FROM g WHERE z IN (SELECT t"
                                        + " FROM f)"));
    }
}
