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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Subqueries with aggregate functions that use the columns of a view. The
 * statements have the same result as with the table of the view.
 */
@ForSubject(QuerySpecification.class)
public class ViewAggregateTest extends TestCase {

    /** all of them depend on the row of t */
    private static final String[] SUBQUERIES = {
        "SELECT MAX(t.x + n) FROM o", "SELECT SUM(t.x * n) - t.id FROM o",
        "SELECT MIN(n) + MAX(n - t.id) FROM o",
        "SELECT SUM(t.w + n) FROM o GROUP BY n / 9",
        "SELECT MAX(t.x + n) FROM o GROUP BY n ORDER BY SUM(t.w + n) LIMIT 1",
        "SELECT COUNT(*) FROM o HAVING SUM(t.x + n) > 40",
        "SELECT COUNT(*) FILTER (WHERE n < t.id + 2) FROM o",
        "SELECT SUM(n + t.x) FILTER (WHERE n < t.id + 3) FROM o",
        "SELECT COUNT(DISTINCT n / t.id) FROM o",
        "SELECT SUM(CASE WHEN t.id = n - 2 THEN t.x ELSE t.w + n END) FROM o",
        "SELECT CARDINALITY(ARRAY_AGG(n + t.x)) + t.w FROM o",
        "SELECT MAX(y) FROM (SELECT SUM(t.x + n) FROM o GROUP BY n) q(y)",
        "SELECT MAX(y + t.w) FROM (SELECT MIN(t.x + n) FROM o) q(y)",
        "SELECT SUM(n + t.x) FROM o UNION SELECT SUM(n + t.w) FROM o ORDER BY 1"
        + " LIMIT 1", "SELECT MAX(n + (SELECT MIN(p.n + t.x) FROM o p)) FROM o",
        "SELECT SUM(o.n + t.x + p.n) FROM o JOIN o p ON p.n = o.n + t.id",
        "SELECT MAX(o.n + (SELECT SUM(p.n) FROM o p WHERE p.n > t.id)) FROM o",
        "SELECT CAST(LISTAGG(CAST(t.x + n AS VARCHAR(9)), '') WITHIN GROUP"
        + " (ORDER BY n * t.id) AS BIGINT) FROM o"
    };

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:viewaggregate", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE o(n INT)");
        s.execute("INSERT INTO o VALUES (3), (4), (5)");

        for (String table : new String[]{ "a", "b" }) {
            s.execute("CREATE TABLE " + table + "(id INT PRIMARY KEY, u BIGINT,"
                      + " w INT, x INT)");
        }

        // the columns are in another order
        s.execute("CREATE VIEW v1(w, id, x, u) AS SELECT w, id, x, u FROM b");
        s.execute("CREATE VIEW v2 AS SELECT x, w, u, id FROM b");
        s.execute("CREATE VIEW v3(u, x, w, id) AS SELECT u, x, w, id FROM v1");
        s.execute("CREATE VIEW v4(x, id, u, w) AS SELECT x + 0, id, u, w * 1"
                  + " FROM v2 WHERE id > 0");
        fill();
    }

    private void fill() throws SQLException {

        for (String table : new String[]{ "a", "b" }) {
            s.execute("DELETE FROM " + table);
            s.execute("INSERT INTO " + table + " VALUES (1, 100, 20, 7), (2,"
                      + " 200, 1, 30), (3, 300, 5, 13)");
        }
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }
        } catch (SQLException e) {
            throw new SQLException(sql + ' ' + e, e);
        }

        return sb.toString();
    }

    private int update(String sql) throws SQLException {

        try {
            return s.executeUpdate(sql);
        } catch (SQLException e) {
            throw new SQLException(sql + ' ' + e, e);
        }
    }

    public void testStatements() throws SQLException {

        for (String view : new String[]{ "v1", "v2", "v3", "v4" }) {
            for (String subquery : SUBQUERIES) {
                String value = get("SELECT (" + subquery
                                   + ") FROM a t WHERE id = 2").trim();

                assertFalse(subquery, value.equals("null"));

                for (String sql : new String[] {
                    "UPDATE @ t SET u = (" + subquery + ")",
                    "UPDATE @ t SET u = (" + subquery + ") + t.id",
                    "UPDATE @ t SET u = 5 WHERE (" + subquery + ") = " + value,
                    "UPDATE @ t SET u = (" + subquery + ") WHERE id = 2 AND ("
                    + subquery + ") >= " + value,
                    "DELETE FROM @ t WHERE (" + subquery + ") = " + value,
                    "DELETE FROM @ t WHERE " + value + " IN (" + subquery + ")",
                    "MERGE INTO @ t USING (VALUES (2)) y(k) ON (" + subquery
                    + ") = " + value + " WHEN MATCHED THEN UPDATE SET u = ("
                    + subquery + ") + y.k",
                    "MERGE INTO @ t USING (VALUES (2)) y(k) ON t.id = y.k WHEN"
                    + " MATCHED AND (" + subquery + ") = " + value
                    + " THEN DELETE", "INSERT INTO @ (id, u) SELECT id + 5, ("
                    + subquery + ") FROM @ t"
                }) {

                    // rows cannot be inserted into a view with expressions
                    if (view.equals("v4")
                            && (sql.startsWith("INSERT")
                                || sql.startsWith("MERGE"))) {
                        continue;
                    }

                    String message = view + ' ' + sql;

                    assertEquals(message, update(sql.replace("@", "a")),
                                 update(sql.replace("@", view)));
                    assertEquals(message,
                                 get("SELECT id, u, w, x FROM a ORDER BY id"),
                                 get("SELECT id, u, w, x FROM b ORDER BY id"));
                    assertFalse(message,
                                get("SELECT * FROM b ORDER BY id").equals(
                                    "1 100 20 7 2 200 1 30 3 300 5 13 "));
                    fill();
                }

                for (String sql : new String[] {
                    "SELECT id, (" + subquery + ") FROM @ t ORDER BY id",
                    "SELECT id FROM @ t WHERE (" + subquery + ") = " + value,
                    "SELECT id FROM @ t ORDER BY (" + subquery + "), id",
                    "SELECT MAX((" + subquery + ")) FROM @ t",
                    "SELECT t.id, q.y FROM @ t, LATERAL (" + subquery
                    + ") q(y) ORDER BY t.id",
                    "SELECT id, (" + subquery + ") FROM (SELECT x, w, id FROM @"
                    + " WHERE id > 1) t ORDER BY id",
                    "SELECT t.id FROM o LEFT JOIN @ t ON (" + subquery + ") = "
                    + value + " AND t.id = o.n - 1 ORDER BY n"
                }) {
                    assertEquals(view + ' ' + sql, get(sql.replace("@", "a")),
                                 get(sql.replace("@", view)));
                }
            }
        }
    }

    /** the subqueries in the views themselves */
    public void testViews() throws SQLException {

        for (String subquery : SUBQUERIES) {
            for (String table : new String[]{ "a", "v3" }) {
                s.execute("CREATE VIEW w(y, id, z) AS SELECT (" + subquery
                          + "), id, u FROM " + table + " t");
                assertEquals(subquery,
                             get("SELECT id, (" + subquery + "), u FROM a t"
                                 + " ORDER BY id"),
                             get("SELECT id, y, z FROM w ORDER BY id"));
                assertEquals(subquery,
                             get("SELECT id, (SELECT SUM(y + n) FROM o) FROM"
                                 + " (SELECT id, (" + subquery + ") FROM a t)"
                                 + " q(id, y) ORDER BY id"),
                             get("SELECT id, (SELECT SUM(w.y + n) FROM o) FROM"
                                 + " w ORDER BY id"));
                s.execute("DROP VIEW w");
            }
        }
    }
}
