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
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * The columns of the subqueries of a WITH clause: a list of values, columns
 * without a name and repeated names.
 */
public class NamedSubqueryColumnsTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:withcolumns", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(a INT PRIMARY KEY, b VARCHAR(5))");
        s.execute("INSERT INTO t VALUES (1, 'x'), (2, 'y'), (3, NULL)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        try (ResultSet rs = s.executeQuery(sql)) {
            return getRows(rs);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private String getRows(ResultSet rs) throws SQLException {

        StringBuilder sb    = new StringBuilder();
        int           count = rs.getMetaData().getColumnCount();

        while (rs.next()) {
            sb.append(sb.length() == 0
                      ? ""
                      : " ");

            for (int i = 1; i <= count; i++) {
                sb.append(i == 1
                          ? ""
                          : "/").append(rs.getString(i));
            }
        }

        return sb.toString();
    }

    private void check(String[][] queries) throws SQLException {
        for (String[] q : queries) {
            assertEquals(q[0], q[1], query(q[0]));
        }
    }

    public void testValues() throws SQLException {

        String two = "WITH q(i, v) AS (VALUES (1, 'x'), (4, 'z')) ";

        check(new String[][] {
            { two + "SELECT * FROM q", "1/x 4/z" },
            { two + "SELECT q.* FROM q", "1/x 4/z" },
            { two + "SELECT q.i FROM q", "1 4" },
            { two + "SELECT i FROM q", "1 4" },
            { two + "SELECT Q.I, q.v FROM q WHERE q.i > 1", "4/z" },
            { two + "SELECT x.i, y.i FROM q x, q y WHERE x.i < y.i", "1/4" },
            { two + "SELECT q.i, t.b FROM q JOIN t ON q.i = t.a", "1/x" },
            { two + "SELECT q.i, t.b FROM q LEFT JOIN t ON q.i = t.a",
              "1/x 4/null" },
            { two + "SELECT t.a, q.v FROM q RIGHT JOIN t ON q.i = t.a ORDER BY"
              + " 1", "1/x 2/null 3/null" },
            { two + "SELECT a FROM t WHERE a IN (SELECT q.i FROM q)", "1" },
            { two + "SELECT a FROM t WHERE a NOT IN (SELECT q.i FROM q)",
              "2 3" },
            { two + "SELECT a FROM t WHERE (a, b) = ANY (SELECT q.i, q.v FROM"
              + " q)", "1" },
            { two + "SELECT a FROM t WHERE EXISTS (SELECT 1 FROM q WHERE q.i ="
              + " t.a)", "1" },
            { two + "SELECT (SELECT q.v FROM q WHERE q.i = t.a) FROM t",
              "x null null" },
            { two + "SELECT MAX(q.i), MIN(q.v) FROM q", "4/x" },
            { two + "SELECT q.i FROM q UNION SELECT a FROM t ORDER BY 1",
              "1 2 3 4" },
            { two + ", r AS (SELECT q.i + 1 AS j FROM q) SELECT r.j FROM r",
              "2 5" },
            { two + ", r(j) AS (VALUES (7)) SELECT q.i, r.j FROM q, r",
              "1/7 4/7" },
            { two + "SELECT p.i FROM q AS p(i, w) WHERE p.w = 'z'", "4" },
            { "WITH q AS (VALUES (1, 'x')) SELECT * FROM q", "1/x" },
            { "WITH q AS (VALUES (1, 'x'), (2, 'y')) SELECT q.c1, c2 FROM q",
              "1/x 2/y" },
            { "WITH q AS (VALUES 1) SELECT * FROM q", "1" },
            { "WITH q(i) AS (VALUES (3), (1), (3)) SELECT q.i FROM q",
              "3 1 3" },
            { "WITH q(i) AS (VALUES (3), (1), (2) ORDER BY 1 FETCH 2 ROWS"
              + " ONLY) SELECT q.i FROM q", "1 2" },
            { "WITH q(i) AS (VALUES (3) UNION ALL VALUES (1)) SELECT q.i FROM"
              + " q", "3 1" },
            { "WITH q(i, j) AS (VALUES (1, NULL), (NULL, 2)) SELECT q.i, q.j"
              + " FROM q", "1/null null/2" },
            { "WITH q(i) AS (VALUES (1), (2.5)) SELECT q.i FROM q",
              "1.0 2.5" },
            { "WITH q(i) AS (VALUES (1, 2)) SELECT * FROM q", "42593" },
            { "WITH q(i, j) AS (VALUES (1)) SELECT * FROM q", "42593" },
            { "WITH q(i, i) AS (VALUES (1, 2)) SELECT * FROM q", "42577" },
            { "WITH q(i) AS (VALUES (1)) SELECT q.j FROM q", "42501" },
            { "WITH RECURSIVE q(n) AS (VALUES (1) UNION ALL SELECT n + 1 FROM"
              + " q WHERE n < 4) SELECT q.n FROM q", "1 2 3 4" }
        });
    }

    public void testColumnsWithoutName() throws SQLException {

        check(new String[][] {
            { "WITH q AS (SELECT 1 FROM t) SELECT * FROM q", "1 1 1" },
            { "WITH q AS (SELECT COUNT(*) FROM t) SELECT * FROM q", "3" },
            { "WITH q AS (SELECT a, a + 1 FROM t) SELECT * FROM q",
              "1/2 2/3 3/4" },
            { "WITH q AS (SELECT a, a + 1 FROM t) SELECT q.*, a FROM q WHERE"
              + " q.a = 2", "2/3/2" },
            { "WITH q AS (SELECT a, a + 1 FROM t) SELECT a FROM q", "1 2 3" },
            { "WITH q AS (SELECT a + 1, a + 2 FROM t) SELECT COUNT(*) FROM q",
              "3" },
            { "WITH q AS (SELECT a + 1 FROM t UNION SELECT a FROM t) SELECT *"
              + " FROM q ORDER BY 1", "1 2 3 4" },
            { "WITH q AS (SELECT MAX(a), b FROM t GROUP BY b), r AS (SELECT *"
              + " FROM q) SELECT * FROM r ORDER BY 1", "1/x 2/y 3/null" },
            { "WITH q AS (SELECT 1, 2 AS c1 FROM t) SELECT * FROM q",
              "1/2 1/2 1/2" },
            { "WITH q AS (SELECT a + 1 FROM t) SELECT a FROM t WHERE a IN"
              + " (SELECT * FROM q)", "2 3" },
            { "WITH q AS (SELECT a + 1, b FROM t) SELECT p.i FROM q AS p(i, j)"
              + " WHERE p.j = 'x'", "2" },

            // the name cannot be used, as with a subquery after FROM
            { "WITH q AS (SELECT a, a + 1 FROM t) SELECT c2 FROM q", "42501" },
            { "SELECT c2 FROM (SELECT a, a + 1 FROM t) q", "42501" }
        });

        try (ResultSet rs = s.executeQuery("WITH q AS (SELECT a, a + 1 FROM t)"
                                           + " SELECT * FROM q")) {
            ResultSetMetaData meta = rs.getMetaData();

            assertEquals("A", meta.getColumnName(1));
            assertEquals(2, meta.getColumnCount());
        }
    }

    public void testRepeatedNames() throws SQLException {
        check(new String[][] {
            { "WITH q AS (SELECT a, b AS a FROM t) SELECT * FROM q", "42578" },
            { "WITH q AS (SELECT a, a FROM t) SELECT 1 FROM q", "42578" },
            { "WITH q AS (SELECT 1, a, a FROM t) SELECT 1 FROM q", "42578" },
            { "WITH q AS (SELECT * FROM t x, t y) SELECT 1 FROM q", "42578" },
            { "WITH q AS (SELECT a, a FROM t UNION SELECT a, 1 FROM t) SELECT"
              + " 1 FROM q", "42578" },
            { "WITH q(i, j) AS (SELECT a, a FROM t) SELECT q.j FROM q",
              "1 2 3" }
        });
    }

    public void testParameters() throws SQLException {

        try (PreparedStatement ps = c.prepareStatement(
                "WITH q(i, v) AS (VALUES (CAST(? AS INT), CAST(? AS"
                + " VARCHAR(5)))) SELECT t.a, q.v FROM q JOIN t ON q.i ="
                + " t.a")) {
            for (int i = 1; i <= 4; i++) {
                ps.setInt(1, i);
                ps.setString(2, "p" + i);

                try (ResultSet rs = ps.executeQuery()) {
                    assertEquals(i == 4
                                 ? ""
                                 : i + "/p" + i, getRows(rs));
                }
            }
        }
    }

    public void testOtherStatements() throws SQLException {

        String two = "WITH q(i, v) AS (VALUES (8, 'x'), (9, 'z')) ";

        assertEquals(2, s.executeUpdate("INSERT INTO t " + two
                                        + "SELECT q.i, q.v FROM q"));
        assertEquals("1/x 2/y 3/null 8/x 9/z", query("SELECT * FROM t"));

        s.execute("CREATE VIEW v AS " + two + "SELECT q.i, q.v FROM q");
        s.execute("CREATE VIEW w AS WITH q AS (SELECT a, a + 1 FROM t) SELECT"
                  + " * FROM q");
        assertEquals("8/x 9/z", query("SELECT * FROM v"));
        assertEquals("1/2 2/3 3/4 8/9 9/10", query("SELECT * FROM w"));

        for (String view : new String[]{ "V", "W" }) {
            String text = query("SELECT view_definition FROM"
                                + " information_schema.views WHERE table_name"
                                + " = '" + view + "'");
            String rows = query("SELECT * FROM " + view);

            s.execute("DROP VIEW " + view);
            s.execute("CREATE VIEW " + view + " AS " + text);
            assertEquals(text, rows, query("SELECT * FROM " + view));
        }

        s.execute("CREATE FUNCTION f(p INT) RETURNS INT READS SQL DATA RETURN"
                  + " (WITH q(i) AS (VALUES (1), (2)) SELECT MAX(q.i) FROM q"
                  + " WHERE q.i <= p)");
        assertEquals("1/2/null", query("SELECT f(1), f(5), f(0) FROM t WHERE a"
                                       + " = 1"));
    }
}
