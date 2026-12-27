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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * A column with an index compared with an expression that contains a subquery
 * with a column of the same row. The results are the same as with a table
 * without indexes.
 */
@ForSubject(QueryExpression.class)
public class CorrelatedIndexTest extends TestCase {

    /** subqueries that depend on the row of t */
    private static final String[] SUBQUERIES = {
        "SELECT q.j FROM @ q WHERE q.i = t.i",
        "SELECT MAX(q.i) FROM @ q WHERE q.k > t.i",
        "SELECT COUNT(*) FROM @ q WHERE q.j = t.j",
        "SELECT MAX(q.i) - t.k FROM @ q", "SELECT t.j FROM o",
        "SELECT MIN(q.k) FROM @ q WHERE q.i IN (t.k, t.j)",
        "SELECT MAX(q.i) FROM @ q JOIN @ p ON p.i = q.i AND p.k = t.i",
        "SELECT MAX(q.i) FROM @ q LEFT JOIN @ p ON p.i = t.k AND p.j = q.j",
        "SELECT MAX(q.i) FROM @ q WHERE EXISTS (SELECT 1 FROM @ p WHERE p.i ="
        + " t.k AND p.j = q.j)",
        "SELECT MAX(x) FROM (SELECT q.i AS x FROM @ q WHERE q.k = t.i UNION"
        + " SELECT t.k FROM o) z",
        "SELECT a FROM o UNION SELECT q.i FROM @ q WHERE q.k = t.i ORDER BY 1"
        + " LIMIT 1", "SELECT q.i FROM @ q ORDER BY q.i LIMIT 1 OFFSET t.k",
        "SELECT q.i FROM @ q WHERE q.i < 2 OR q.k = t.i ORDER BY q.i DESC FETCH"
        + " 1 ROWS ONLY", "SELECT COUNT(*) FILTER (WHERE q.i > t.j) FROM @ q",
        "SELECT COUNT(*) FROM @ q GROUP BY q.i HAVING q.i = t.k",
        "SELECT y FROM (VALUES (1, 2), (3, 4)) v(x, y) WHERE x = t.i",
        "SELECT MAX(y) FROM UNNEST(ARRAY[1, 2, 3]) u(y) WHERE y <> t.i"
    };

    /** expressions with the subquery */
    private static final String[] EXPRESSIONS = {
        "(#)", "(#) + 0", "0 + (#)", "-(-(#))", "ABS((#))", "COALESCE((#), 1)",
        "COALESCE(NULL, (#))", "NULLIF((#), 9)", "GREATEST((#), 0)",
        "CASE WHEN (#) > 1 THEN 2 ELSE 1 END", "CASE (#) WHEN 1 THEN 3 END",
        "CASE WHEN t.i > 1 THEN (#) END", "CAST((#) AS BIGINT)",
        "CAST(CAST((#) AS VARCHAR(20)) AS INT)", "ARRAY[(#)][1]",
        "CASE WHEN CARDINALITY(ARRAY(#)) > 0 THEN ARRAY(#)[1] END",
        "CARDINALITY(ARRAY(#))", "f((#))", "(#) * (#)",
        "(SELECT (#) FROM o)", "(SELECT (#) + 0 FROM o) + 0",
        "(SELECT MAX(w.i) FROM @ w WHERE w.i = (#) + 0)", "t.j + (#)"
    };

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:correlatedindex", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE a(i INT PRIMARY KEY, j INT, k INT)");
        s.execute("CREATE INDEX x1 ON a(j)");
        s.execute("CREATE INDEX x2 ON a(k, i)");
        s.execute("CREATE TABLE b(i INT, j INT, k INT)");
        s.execute("CREATE TABLE o(a INT)");
        s.execute("INSERT INTO o VALUES (3)");
        s.execute("CREATE FUNCTION f(n INT) RETURNS INT RETURN n");
        fill();
    }

    private void fill() throws SQLException {

        for (String table : new String[]{ "a", "b" }) {
            s.execute("DELETE FROM " + table);
            s.execute("INSERT INTO " + table + " VALUES (0, 0, 5), (1, 1, 4),"
                      + " (2, NULL, 3), (3, 3, 2), (4, 0, 1), (5, 1, 0)");
        }
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /** the sorted rows of the table with indexes, checked with the other one */
    private List<String> check(String sql) throws SQLException {

        List<String> list = get(sql.replace("@", "b"));

        assertEquals(sql, list, get(sql.replace("@", "a")));

        return list;
    }

    private List<String> get(String sql) throws SQLException {

        List<String> list = new ArrayList<>();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                StringBuilder sb = new StringBuilder();

                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append(' ');
                }

                list.add(sb.toString());
            }
        } catch (SQLException e) {
            throw new SQLException(sql + ' ' + e, e);
        }

        Collections.sort(list);

        return list;
    }

    public void testConditions() throws SQLException {

        int count = 0;

        for (String subquery : SUBQUERIES) {
            for (String expression : EXPRESSIONS) {
                String e = expression.replace("#", subquery);

                for (String condition : new String[] {
                    "t.i = " + e, e + " = t.i", "t.j = " + e, "t.k = " + e,
                    "t.i > " + e, "t.i <= " + e, "t.k BETWEEN 0 AND " + e,
                    "t.k = 1 AND t.i = " + e, "t.k > 1 AND t.i < " + e,
                    "(t.i, t.j) = (" + e + ", t.j)", "t.i IN (" + e + ", 9)",
                    "t.i = " + e + " OR t.k = 9", "NOT t.i <> " + e
                }) {
                    count += check("SELECT * FROM @ t WHERE " + condition)
                        .size();
                }
            }
        }

        assertTrue(String.valueOf(count), count > 7000);
    }

    public void testJoins() throws SQLException {

        for (String subquery : SUBQUERIES) {
            for (String expression : new String[] {
                "(#)", "(#) + 0", "COALESCE((#), 1)", "ARRAY[(#)][1]"
            }) {
                String t = expression.replace("#", subquery);
                String u = t.replace("t.", "u.");

                for (String join : new String[] {
                    "@ t JOIN @ u ON t.i = " + u, "@ t JOIN @ u ON t.i = " + t,
                    "@ t JOIN @ u ON u.i = " + t + " AND t.i = " + u,
                    "@ t LEFT JOIN @ u ON u.i = " + t,
                    "@ t LEFT JOIN @ u ON u.i = " + u,
                    "@ t RIGHT JOIN @ u ON t.i = " + t + " AND u.i > 1",
                    "@ t FULL JOIN @ u ON t.i = " + u, "@ t, @ u WHERE t.i = "
                    + t + " AND u.i = " + u, "@ t, @ u WHERE t.i = u.i AND u.i"
                    + " = " + t, "@ t, LATERAL (SELECT * FROM @ u WHERE u.i = "
                    + t + ") u"
                }) {
                    check("SELECT t.i, u.i FROM " + join);
                }
            }
        }
    }

    public void testChanges() throws SQLException {

        for (String subquery : SUBQUERIES) {
            for (String expression : new String[] {
                "(#)", "(#) + 0", "COALESCE((#), 1)", "f((#))"
            }) {
                String e = expression.replace("#", subquery);

                for (String sql : new String[] {
                    "DELETE FROM @ t WHERE t.i = " + e,
                    "UPDATE @ t SET j = 7 WHERE t.i = " + e,
                    "UPDATE @ t SET j = 7 WHERE t.k = " + e + " AND i > 0",
                    "MERGE INTO @ t USING o ON t.i = " + e + " WHEN MATCHED"
                    + " THEN UPDATE SET j = 7 WHEN NOT MATCHED THEN INSERT"
                    + " VALUES (8, 8, 8)",
                    "INSERT INTO @ SELECT i + 10, j, k FROM @ t WHERE t.i = "
                    + e
                }) {
                    assertEquals(sql, s.executeUpdate(sql.replace("@", "b")),
                                 s.executeUpdate(sql.replace("@", "a")));
                    check("SELECT * FROM @");
                    fill();
                }
            }
        }
    }

    /** the statement is executed again after the rows are changed */
    public void testPrepared() throws SQLException {

        String sql = "SELECT COUNT(*) FROM a t WHERE t.i = (SELECT q.j FROM a q"
                     + " WHERE q.i = t.i AND q.i < ?) + CAST(? AS INT)";

        try (PreparedStatement p = c.prepareStatement(sql)) {
            for (int i = 0; i < 6; i++) {
                for (int n = 0; n < 2; n++) {
                    p.setInt(1, i);
                    p.setInt(2, n);

                    try (ResultSet rs = p.executeQuery()) {
                        rs.next();
                        assertEquals(get("SELECT COUNT(*) FROM b WHERE i < " + i
                                         + " AND i = j + " + n).get(0),
                                     rs.getString(1) + ' ');
                    }
                }

                s.execute("UPDATE a SET j = i WHERE i = " + i);
                s.execute("UPDATE b SET j = i WHERE i = " + i);
            }
        }
    }

    /** the index is still used with a subquery of other rows */
    public void testIndexIsUsed() throws SQLException {

        for (String condition : new String[] {
            "t.i = (SELECT MAX(q.i) FROM b q) + 0",
            "t.i = (SELECT MAX(q.i) FROM b q WHERE q.k = 3)",
            "t.i = COALESCE((SELECT q.j FROM b q WHERE q.i = 1), 1)"
        }) {
            assertTrue(condition,
                       get("EXPLAIN PLAN FOR SELECT * FROM a t WHERE "
                           + condition).toString().contains("INDEX PRED"));
        }

        String plan = get("EXPLAIN PLAN FOR SELECT * FROM b u JOIN a t ON t.i ="
                          + " (SELECT q.j FROM b q WHERE q.i = u.i) + 0")
            .toString();

        assertTrue(plan, plan.contains("INDEX PRED"));
    }
}
