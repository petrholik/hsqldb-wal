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
 * Comparisons with a subquery that returns one row with several columns on the
 * left side.
 */
public class RowSubqueryTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:rowsubquery", "SA",
                                        "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        } catch (SQLException e) {
            return e.getSQLState();
        }

        return sb.toString();
    }

    private static final String[] conditions = {
        "= #", "<> #", "< #", "<= #", "> #", ">= #",
        "IS DISTINCT FROM #", "IS NOT DISTINCT FROM #",
        "BETWEEN # AND #", "NOT BETWEEN # AND #",
        "BETWEEN SYMMETRIC # AND (SELECT x, y FROM g WHERE id = 1)",
        "IN (#)", "NOT IN (#)", "IN (#, #)", "NOT IN (#, #)",
        "IN (SELECT x, y FROM g)", "NOT IN (SELECT x, y FROM g)",
        "IN (SELECT x, y FROM g WHERE x IS NOT NULL AND y IS NOT NULL)",
        "NOT IN (SELECT x, y FROM g WHERE x IS NOT NULL AND y IS NOT NULL)",
        "IN (SELECT x, y FROM g WHERE id < o.id)",
        "NOT IN (SELECT x, y FROM g WHERE id < o.id)",
        "IN (SELECT x, y FROM g WHERE id < 0)",
        "NOT IN (SELECT x, y FROM g WHERE id < 0)",
        "= ANY (SELECT x, y FROM g)", "<> ANY (SELECT x, y FROM g)",
        "< ANY (SELECT x, y FROM g)", ">= ANY (SELECT x, y FROM g)",
        "= ALL (SELECT x, y FROM g)", "<> ALL (SELECT x, y FROM g)",
        "> ALL (SELECT x, y FROM g)",
        "<= ALL (SELECT x, y FROM g WHERE x IS NOT NULL AND y IS NOT NULL)",
        "MATCH (SELECT x, y FROM g)", "MATCH FULL (SELECT x, y FROM g)",
        "MATCH UNIQUE (SELECT x, y FROM g)",
        "MATCH UNIQUE FULL (SELECT x, y FROM g)"
    };

    /** the two columns of f, those of g, values of the first and the second */
    private static final String[][] types = {
        { "INT", "INT", "INT", "INT", "1 2 3", "1 2 3" },
        { "INT", "BIGINT", "SMALLINT", "DECIMAL(10,1)", "1 2 3", "1 2 3" },
        { "DOUBLE", "INT", "BIGINT", "DOUBLE", "1 2 3", "1 2 3" },
        { "VARCHAR(5)", "INT", "CHAR(5)", "INT", "'a' 'B' 'a_'", "1 2 3" },
        { "VARCHAR(5) COLLATE SQL_TEXT_UCC", "INT", "VARCHAR(9)", "INT",
          "'a' 'A' 'b'", "1 2 3" },
        { "VARBINARY(5)", "INT", "BINARY(4)", "INT", "X'01' X'0100' X'02'",
          "1 2 3" },
        { "BINARY(4)", "DATE", "VARBINARY(5)", "DATE", "X'01' X'0100' X'02'",
          "DATE'2020-01-01' DATE'2020-01-02' DATE'1999-12-31'" },
        { "BOOLEAN", "UUID", "BOOLEAN", "UUID", "TRUE FALSE TRUE",
          "UUID() UUID() UUID()" },
        { "INT", "TIMESTAMP(0)", "INT", "TIMESTAMP(3)", "1 2 3",
          "TIMESTAMP'2020-01-01_01:00:00' TIMESTAMP'2020-01-01_02:00:00'"
          + " TIMESTAMP'2020-01-01_03:00:00'" }
    };

    private void createTables(String[] type) throws SQLException {

        String[] first  = type[4].split(" ");
        String[] second = type[5].split(" ");

        s.execute("DROP TABLE f IF EXISTS");
        s.execute("DROP TABLE g IF EXISTS");
        s.execute("CREATE TABLE f(id INT GENERATED BY DEFAULT AS IDENTITY"
                  + " PRIMARY KEY, a " + type[0] + ", b " + type[1] + ")");
        s.execute("CREATE TABLE g(id INT GENERATED BY DEFAULT AS IDENTITY"
                  + " PRIMARY KEY, x " + type[2] + ", y " + type[3] + ")");

        for (int i = 0; i < 16; i++) {
            String a = i / 4 == 3
                       ? "NULL"
                       : first[i / 4].replace('_', ' ');
            String b = i % 4 == 3
                       ? "NULL"
                       : second[i % 4].replace('_', ' ');

            if (i % 3 != 1) {
                s.execute("INSERT INTO f(a, b) VALUES (" + a + ", " + b + ")");
            }

            if (i % 3 != 2) {
                s.execute("INSERT INTO g(x, y) VALUES (" + a + ", " + b + ")");
            }
        }
    }

    /** the same result as with the row of the columns */
    public void testAllConditions() throws SQLException {

        String[] rights = { "(o.x, o.y)",
                            "(SELECT x, y FROM g WHERE id = o.id)" };
        int      found  = 0;

        for (String[] type : types) {
            createTables(type);

            for (int i = 0; i < conditions.length * rights.length * 2; i++) {
                String condition = conditions[i / 2 / rights.length];
                String right     = rights[i / 2 % rights.length];

                if (i % 2 == 1) {
                    s.execute("CREATE INDEX x ON g(x, y)");
                }

                condition = condition.replace("#", right);

                for (int id = 0; id < 11; id += 2) {
                    String e1 = "(f.a, f.b) " + condition;
                    String e2 = "(SELECT a, b FROM f WHERE id = " + id + ") "
                                + condition;
                    String q1 = query("SELECT o.id FROM g o, f WHERE f.id = "
                                      + id + " AND " + e1 + " ORDER BY 1");
                    String q2 = query("SELECT o.id FROM g o WHERE " + e2
                                      + " ORDER BY 1");
                    String q3 = query("SELECT CASE WHEN " + e1
                                      + " THEN 1 WHEN NOT (" + e1
                                      + ") THEN 0 END FROM g o, f WHERE f.id"
                                      + " = " + id + " ORDER BY o.id");
                    String q4 = query("SELECT CASE WHEN " + e2
                                      + " THEN 1 WHEN NOT (" + e2
                                      + ") THEN 0 END FROM g o ORDER BY"
                                      + " o.id");

                    assertEquals(type[0] + ' ' + type[1] + ' ' + e2, q1, q2);
                    assertEquals(type[0] + ' ' + type[1] + ' ' + e2, q3, q4);
                    assertFalse(q1, q1.startsWith("S1000"));

                    found += q3.contains("1") && q3.contains("0")
                             ? 1
                             : 0;
                }

                if (i % 2 == 1) {
                    s.execute("DROP INDEX x");
                }
            }
        }

        assertTrue(String.valueOf(found), found > 500);
    }

    public void testOtherQueries() throws SQLException {

        s.execute("CREATE TABLE f(a INT, b INT, d INT)");
        s.execute("CREATE TABLE g(x INT, y INT)");
        s.execute("INSERT INTO f VALUES (1, 2, 3)");
        s.execute("INSERT INTO g VALUES (1, 2), (3, 4), (1, NULL)");

        String[][] queries = {
            { "(SELECT a, b FROM f) = (x, y)", "1 " },
            { "(SELECT a, b FROM f) = (SELECT 1, 2 FROM f)", "3 " },
            { "(SELECT a, b FROM f) = (SELECT 1, 3 FROM f)", "0 " },
            { "(SELECT a, b FROM f) = (1, 3)", "0 " },
            { "(SELECT a, b FROM f) <> (1, 3)", "3 " },
            { "(VALUES (1, 2)) = (x, y)", "1 " },
            { "(TABLE g FETCH 1 ROW ONLY) = (x, y)", "1 " },
            { "(SELECT x, y FROM g ORDER BY x DESC FETCH 1 ROW ONLY) = (x, y)",
              "1 " },
            { "(SELECT a, b FROM f UNION SELECT a, b FROM f) = (x, y)", "1 " },
            { "(SELECT MAX(x), 4 FROM g) = (x, y)", "1 " },
            { "(SELECT a, y FROM f) = (x, 4)", "0 " },
            { "(SELECT x, y FROM f) = (3, 4)", "1 " },
            { "(SELECT x, b FROM f WHERE a = x) = (1, y)", "1 " },
            { "NOT (SELECT a, b FROM f) = (x, y)", "1 " },

            // no row is a row of nulls
            { "(SELECT a, b FROM f WHERE a = 9) = (x, y)", "0 " },
            { "(SELECT a, b FROM f WHERE a = 9) <> (x, y)", "0 " },
            { "(SELECT a, b FROM f WHERE a = 9) IS NULL", "3 " },
            { "(SELECT a, b FROM f WHERE a = 9) IS NOT DISTINCT FROM (NULL,"
              + " NULL)", "3 " },
            { "(SELECT x, y FROM g) = (x, y)", "21000" },
            { "(SELECT a, b, d FROM f) = (x, y)", "42564" },
            { "(SELECT a, b FROM f) = (x, y, x)", "42564" },
            { "(SELECT a, b FROM f) = (SELECT a, b, d FROM f)", "42564" },
            { "(SELECT a, b FROM f) = x", "42564" },
            { "x = (SELECT a, b FROM f)", "42564" },
            { "(SELECT a, b FROM f) IN ((x, y, x))", "42581" },
            { "(SELECT a, b FROM f) IN (x, y)", "42581" },
            { "(SELECT a, b FROM f) IN (SELECT a, b, d FROM f)", "42564" },
            { "(SELECT a, b FROM f) IS NOT DISTINCT FROM (x, y, x)", "42564" },
            { "(x, y) IS NOT DISTINCT FROM (x, y, x)", "42564" },
            { "(x, y, x) IS NOT DISTINCT FROM (x, y)", "42564" },
            { "(x, y, x) IS DISTINCT FROM (SELECT a, b FROM f)", "42564" },
            { "x IS NOT DISTINCT FROM (x, y)", "42564" },
            { "(SELECT a, b FROM f) = (x, 'a')", "42562" },
            { "(SELECT a, b FROM f) = (x, DATE '2020-01-01')", "42562" }
        };

        for (String[] q : queries) {
            assertEquals(q[0], q[1],
                         query("SELECT COUNT(*) FROM g WHERE " + q[0]));
        }

        s.execute("UPDATE g SET y = 9 WHERE (SELECT a, b FROM f) = (x, y)");
        assertEquals("4 9 null ",
                     query("SELECT y FROM g ORDER BY y NULLS LAST"));
        s.execute("DELETE FROM g WHERE (SELECT a, 9 FROM f) <> (x, y)");
        assertEquals("9 null ",
                     query("SELECT y FROM g ORDER BY y NULLS LAST"));
        s.execute("CREATE VIEW v AS SELECT y FROM g WHERE (SELECT a, 9 FROM f)"
                  + " = (x, y)");
        assertEquals("9 ", query("SELECT * FROM v"));
    }

    public void testParameters() throws SQLException {

        s.execute("CREATE TABLE f(a INT, b VARCHAR(5))");
        s.execute("INSERT INTO f VALUES (1, 'a')");

        String[][] conditions = {
            { "IN ((?, ?))", "true false" },
            { "IN ((5, 'e'), (?, ?))", "true false" },
            { "NOT IN ((?, ?))", "false true" },
            { "= (SELECT CAST(? AS INT), CAST(? AS VARCHAR(5)) FROM f)",
              "true false" }
        };

        for (String[] condition : conditions) {
            try (PreparedStatement ps =
                    c.prepareStatement("SELECT * FROM f WHERE (SELECT a, b"
                                       + " FROM f) " + condition[0])) {
                String result = "";

                for (String b : new String[]{ "a", "b" }) {
                    ps.setInt(1, 1);
                    ps.setString(2, b);

                    try (ResultSet rs = ps.executeQuery()) {
                        result += (result.isEmpty()
                                   ? ""
                                   : " ") + rs.next();
                    }
                }

                assertEquals(condition[0], condition[1], result);
            }
        }
    }
}
