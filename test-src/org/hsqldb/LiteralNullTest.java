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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * NULL has no type of its own. It gets the type of the other operands, or it is
 * refused, but never with an internal error.
 */
@ForSubject(ExpressionLogical.class)
public class LiteralNullTest extends TestCase {

    private static final String CAST_NEEDED = "42567";
    private static final String NOT_ALLOWED = "42571";

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:literalnull", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(i INT PRIMARY KEY, v VARCHAR(5), b BOOLEAN,"
                  + " d DATE, a INT ARRAY)");
        s.execute("INSERT INTO t VALUES (1, 'a', TRUE, DATE '2020-01-01',"
                  + " ARRAY[1]), (2, 'b', FALSE, NULL, NULL), (3, 'b', NULL,"
                  + " DATE '2020-01-01', ARRAY[])");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String sql) {

        try (ResultSet rs = s.executeQuery(sql)) {
            StringBuilder sb = new StringBuilder();

            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }

            return sb.toString().trim();
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private void check(String expected, String sql) {

        assertEquals(sql, expected, get(sql));

        // the same as a prepared statement and in a view
        try (PreparedStatement p = c.prepareStatement(sql)) {
            p.executeQuery().close();
            assertFalse(sql, expected.startsWith("42"));
        } catch (SQLException e) {
            assertEquals(sql, expected, e.getSQLState());
        }

        try {
            s.execute("CREATE VIEW w AS SELECT COUNT(*) AS n FROM (" + sql
                      + ") AS x");
            assertFalse(sql, expected.startsWith("42"));
            get("TABLE w");
            s.execute("DROP VIEW w");
        } catch (SQLException e) {
            assertEquals(sql, expected, e.getSQLState());
        }
    }

    public void testNot() throws SQLException {

        String[] values = { "NULL", "(NULL)", "((NULL))" };

        for (String value : values) {
            check(NOT_ALLOWED, "SELECT NOT " + value + " AS x FROM t");
            check(NOT_ALLOWED, "SELECT i FROM t WHERE NOT " + value);
            check(NOT_ALLOWED, "SELECT i FROM t WHERE NOT (" + value
                  + " OR b)");
            check(NOT_ALLOWED, "SELECT i FROM t WHERE b AND NOT " + value);
            check(NOT_ALLOWED, "SELECT i FROM t WHERE (NOT " + value
                  + ") IS NULL");
            check(NOT_ALLOWED, "SELECT t.i FROM t JOIN t z ON NOT " + value);
            check(NOT_ALLOWED, "SELECT i FROM t GROUP BY i HAVING NOT "
                  + value);
            check(NOT_ALLOWED, "SELECT CASE WHEN NOT " + value
                  + " THEN 1 END AS x FROM t");
        }

        String[] statements = {
            "UPDATE t SET b = NOT NULL", "DELETE FROM t WHERE NOT NULL",
            "INSERT INTO t(i, b) VALUES (4, NOT NULL)",
            "CREATE TABLE z(i INT, CHECK (NOT NULL))",
            "CREATE TABLE z(b BOOLEAN GENERATED ALWAYS AS (NOT NULL))"
        };

        for (String sql : statements) {
            try {
                s.execute(sql);
                fail(sql);
            } catch (SQLException e) {
                assertEquals(sql, NOT_ALLOWED, e.getSQLState());
            }
        }

        // a NULL with a type
        check("null null null",
              "SELECT NOT CAST(NULL AS BOOLEAN) AS x FROM t");
        check("", "SELECT i FROM t WHERE NOT CAST(NULL AS BOOLEAN)");
        check("2", "SELECT i FROM t WHERE NOT b");
        check("42563", "SELECT NOT 1 AS x FROM t");
        assertEquals("3", get("SELECT COUNT(*) FROM t"));
    }

    public void testAggregates() {

        String[] functions = {
            "MAX", "MIN", "SUM", "AVG", "EVERY", "SOME", "ANY_VALUE",
            "STDDEV_POP", "STDDEV_SAMP", "VAR_POP", "VAR_SAMP", "MEDIAN",
            "ARRAY_AGG", "GROUP_CONCAT", "JSON_ARRAYAGG"
        };

        for (String function : functions) {
            check(CAST_NEEDED, "SELECT " + function + "(NULL) AS x FROM t");
            check(CAST_NEEDED, "SELECT i, " + function
                  + "((NULL)) AS x FROM t GROUP BY i");

            // it has no FILTER
            if (!function.startsWith("JSON")) {
                check(CAST_NEEDED, "SELECT " + function
                      + "(NULL) FILTER (WHERE i > 1) AS x FROM t");
            }
        }

        for (int i = 0; i < 4; i++) {
            check(CAST_NEEDED, "SELECT " + functions[i]
                  + "(DISTINCT NULL) AS x FROM t");
        }

        check(CAST_NEEDED, "SELECT i FROM t GROUP BY i HAVING MAX(NULL) > 1");
        check("null", "SELECT MAX(CAST(NULL AS INT)) AS x FROM t");
        check("null", "SELECT EVERY(CAST(NULL AS BOOLEAN)) AS x FROM t");

        // the type is not needed to count
        check("0", "SELECT COUNT(NULL) AS x FROM t");
        check("0", "SELECT COUNT(DISTINCT NULL) AS x FROM t");
        check("0", "SELECT COUNT(DISTINCT (NULL)) AS x FROM t");
        check("0", "SELECT COUNT(DISTINCT NULL) FILTER (WHERE b) AS x FROM t");
        check("1 0 2 0", "SELECT COUNT(v) AS x, COUNT(DISTINCT NULL) AS y"
              + " FROM t GROUP BY v ORDER BY v");
        check("0 3", "SELECT COUNT(DISTINCT NULL) AS x, COUNT(DISTINCT i) AS y"
              + " FROM t");
        check("", "SELECT COUNT(DISTINCT NULL) AS x FROM t HAVING COUNT("
              + "DISTINCT NULL) > 0");

        // a row with a NULL is not NULL
        check("3", "SELECT COUNT((i, NULL)) AS x FROM t");
        check("3", "SELECT COUNT(DISTINCT (i, NULL)) AS x FROM t");
        check("2", "SELECT COUNT(DISTINCT (NULL, v)) AS x FROM t");
        check("1", "SELECT COUNT(DISTINCT (1, NULL, NULL)) AS x FROM t");
        check("1", "SELECT COUNT(DISTINCT (NULL, NULL)) AS x FROM t");
        check("2", "SELECT COUNT(DISTINCT (d, CAST(NULL AS INT))) AS x"
              + " FROM t");
        check("2", "SELECT COUNT(DISTINCT (d, NULL)) AS x FROM t");
    }

    public void testLike() {

        String[] operands = {
            "NULL LIKE v", "v LIKE NULL", "NULL LIKE NULL",
            "v LIKE v ESCAPE NULL", "v LIKE 'a' ESCAPE NULL",
            "'a' LIKE 'a' ESCAPE NULL", "'a' LIKE v ESCAPE (NULL)",
            "NULL LIKE 'a' ESCAPE NULL"
        };

        for (String operand : operands) {
            check(CAST_NEEDED, "SELECT i FROM t WHERE " + operand);
            check(CAST_NEEDED, "SELECT i FROM t WHERE NOT " + operand);
            check(CAST_NEEDED, "SELECT i FROM t WHERE "
                  + operand.replace("LIKE", "NOT LIKE"));
        }

        check("", "SELECT i FROM t WHERE v LIKE v ESCAPE CAST(NULL AS CHAR)");
        check("", "SELECT i FROM t WHERE NOT v LIKE 'a' ESCAPE"
              + " CAST(NULL AS CHAR)");
        check("", "SELECT i FROM t WHERE v LIKE CAST(NULL AS CHAR)");
        check("42563", "SELECT i FROM t WHERE v LIKE 'a' ESCAPE i");
        check("1", "SELECT i FROM t WHERE v LIKE 'a' ESCAPE '!'");
    }

    public void testUnnest() {

        String[] tables = {
            "UNNEST(NULL) AS x(y)", "UNNEST((NULL)) AS x(y)",
            "UNNEST(NULL) WITH ORDINALITY AS x(y, z)",
            "UNNEST(ARRAY[1], NULL) AS x(y, z)",
            "UNNEST(NULL, ARRAY[1]) AS x(y, z)",
            "t, UNNEST(NULL) AS x(y)", "t, UNNEST(t.a, NULL) AS x(y, z)"
        };

        for (String table : tables) {
            check(CAST_NEEDED, "SELECT y FROM " + table);
        }

        check(CAST_NEEDED, "SELECT i FROM t WHERE i IN (UNNEST(NULL))");
        check(CAST_NEEDED, "SELECT i FROM t WHERE i NOT IN (UNNEST(NULL))");

        check("", "SELECT y FROM UNNEST(CAST(NULL AS INT ARRAY)) AS x(y)");
        check("1 null", "SELECT y, z FROM UNNEST(ARRAY[1], CAST(NULL AS INT"
              + " ARRAY)) AS x(y, z)");
        check("1 1", "SELECT i, y FROM t, UNNEST(t.a) AS x(y)");
        check("", "SELECT i FROM t WHERE i IN (UNNEST(CAST(NULL AS INT"
              + " ARRAY)))");
        check("42563", "SELECT y FROM UNNEST(1) AS x(y)");

        // a parameter has no type either
        String[] parameters = {
            "SELECT y FROM UNNEST(?) AS x(y)",
            "SELECT y FROM UNNEST(ARRAY[1], ?) AS x(y, z)"
        };

        for (String sql : parameters) {
            try (PreparedStatement p = c.prepareStatement(sql)) {
                fail(sql);
            } catch (SQLException e) {
                assertEquals(sql, CAST_NEEDED, e.getSQLState());
            }
        }
    }

    public void testOverlaps() {

        String[] values  = { "NULL", "d", "DATE '2020-01-01'" };
        String[] lengths = {
            "NULL", "d", "DATE '2020-01-05'", "INTERVAL '1' DAY"
        };

        for (String a : values) {
            for (String b : lengths) {
                for (String c : values) {
                    for (String d : lengths) {
                        String period = "(" + a + ", " + b + ") OVERLAPS (" + c
                                        + ", " + d + ")";
                        boolean hasNull = period.contains("NULL");

                        check(hasNull ? ""
                                      : period.contains("d")
                                        ? "1 3"
                                        : "1 2 3", "SELECT i FROM t WHERE "
                                        + period + " ORDER BY i");
                        check(hasNull ? "1 2 3"
                                      : period.contains("d")
                                        ? "2"
                                        : "", "SELECT i FROM t WHERE ("
                                        + period + ") IS NULL ORDER BY i");
                    }
                }
            }
        }

        check("null null null", "SELECT (TIME '10:00:00', NULL) OVERLAPS (d,"
              + " d) AS x FROM t");
        check("null null null", "SELECT (NULL, NULL) OVERLAPS (TIME"
              + " '10:00:00', INTERVAL '1' HOUR) AS x FROM t");

        String[] wrong = {
            "(1, NULL) OVERLAPS (NULL, NULL)", "(NULL, 1) OVERLAPS (d, d)",
            "(NULL, NULL) OVERLAPS (NULL, 'a')",
            "(NULL, NULL) OVERLAPS (INTERVAL '1' DAY, NULL)",
            "(d, INTERVAL '1' HOUR) OVERLAPS (d, NULL)"
        };

        for (String period : wrong) {
            check("42563", "SELECT i FROM t WHERE " + period);
        }
    }
}
