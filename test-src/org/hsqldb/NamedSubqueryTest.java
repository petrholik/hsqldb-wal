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
 * A query named in WITH gives the same rows wherever it is used in the
 * statement, and as often as it is used.
 */
@ForSubject(TableDerived.class)
public class NamedSubqueryTest extends TestCase {

    // give the columns id, v, w
    private static final String[] BODIES = {
        "SELECT id, v, w FROM t", "SELECT * FROM t",
        "SELECT w - 1 + 1 id, v, w FROM t", "SELECT id, v, w FROM t WHERE v > 5",
        "SELECT id, v, w FROM t WHERE id IN (SELECT a FROM x)",
        "SELECT id, v, w FROM t WHERE EXISTS (SELECT 1 FROM x WHERE a = t.id)",
        "SELECT DISTINCT id, v, w FROM t",
        "SELECT id, MAX(v) v, SUM(w) w FROM t GROUP BY id",
        "SELECT id, v, w FROM t ORDER BY v DESC LIMIT 3",
        "SELECT id, v, w FROM t WHERE id < 3 UNION SELECT a, b, a FROM x",
        "SELECT t.id, t.v, x.b w FROM t LEFT JOIN x ON t.id = x.a",
        "SELECT * FROM q", "SELECT * FROM (VALUES (1, 10, 5), (2, 20, 6)) y(id, v, w)"
    };
    private static final String[] QUERIES = {
        "SELECT a.id, z.id FROM a, a z", "SELECT a.id, z.v FROM a, a z WHERE z.id > 2",
        "SELECT a.id, z.v FROM a, a z WHERE a.id = 2 AND z.id = 1",
        "SELECT a.id, z.v FROM a, a z WHERE a.id < 3 AND z.v = 10",
        "SELECT a.id, z.id FROM a JOIN a z ON a.id = z.id + 1",
        "SELECT a.id, z.id FROM a JOIN a z ON a.id = z.id + 1 WHERE a.id < 4"
        + " AND z.id > 1",
        "SELECT a.id, z.id FROM a LEFT JOIN a z ON a.id = z.id - 1 AND z.v > 5"
        + " WHERE a.id > 1",
        "SELECT a.id, z.id FROM a FULL JOIN a z ON a.id = z.id - 1",
        "SELECT a.id, y.id, z.id FROM a JOIN a y ON a.id = y.id JOIN a z"
        + " ON z.id < y.id WHERE a.id = 3",
        "SELECT id FROM a WHERE EXISTS (SELECT 1 FROM a z WHERE z.id = a.id + 1)",
        "SELECT id FROM a WHERE NOT EXISTS (SELECT 1 FROM a z WHERE z.id < a.id)",
        "SELECT id FROM a WHERE NOT EXISTS (SELECT 1 FROM a z"
        + " WHERE (z.id) < (a.id) AND z.id IN (1, 2))",
        "SELECT id FROM a WHERE id IN (SELECT id + 1 FROM a)",
        "SELECT id FROM a WHERE id NOT IN (SELECT id FROM a WHERE v > 10)",
        "SELECT id FROM a WHERE v = (SELECT MAX(v) FROM a)",
        "SELECT id FROM a WHERE (SELECT COUNT(*) FROM a z WHERE z.id < a.id) = 1",
        "SELECT id, (SELECT COUNT(*) FROM a z WHERE z.id < a.id) FROM a",
        "SELECT id, (SELECT SUM(z.v) FROM a z WHERE z.id = a.id) FROM a"
        + " WHERE id > 1",
        "SELECT id, (SELECT MAX(v) FROM a), (SELECT MIN(v) FROM a WHERE id > 1)"
        + " FROM a",
        "SELECT q.id FROM a q WHERE q.id = 1 UNION SELECT z.id FROM a z"
        + " WHERE z.id = 2",
        "SELECT id FROM a UNION ALL SELECT v FROM a UNION ALL SELECT id FROM a",
        "SELECT id FROM a EXCEPT SELECT id FROM a WHERE v > 10",
        "SELECT id FROM a INTERSECT SELECT id + 1 FROM a",
        "SELECT * FROM (SELECT id FROM a WHERE id < 3) q"
        + " JOIN (SELECT id FROM a WHERE id > 1) z ON q.id = z.id",
        "SELECT * FROM (SELECT id FROM a WHERE id < 3) q,"
        + " (SELECT MAX(v) FROM a WHERE id > 1) z",
        "SELECT COUNT(*), SUM(a.v) FROM a JOIN a z ON a.id = z.id",
        "SELECT z.id, COUNT(*) FROM a JOIN a z ON a.id <= z.id GROUP BY z.id"
        + " HAVING COUNT(*) < (SELECT COUNT(*) FROM a)",
        "SELECT id, s FROM a, LATERAL (SELECT SUM(v) s FROM a z"
        + " WHERE z.id < a.id) y",
        "SELECT id FROM a WHERE v > ALL (SELECT v FROM a z WHERE z.id < a.id)",
        "SELECT id FROM a WHERE (id, v) IN (SELECT id, v FROM a WHERE id <> 2)",
        "SELECT c, COUNT(*) FROM (SELECT CASE WHEN id IN (SELECT id FROM a"
        + " WHERE v > 15) THEN 'a' ELSE 'b' END c FROM a) y GROUP BY c",
        "SELECT id FROM a JOIN t USING (id) JOIN a z USING (id)",
        "TABLE a UNION ALL TABLE a",
        "SELECT id FROM a WHERE id = 2", "SELECT id FROM a WHERE v > 5",
        "SELECT v FROM a a WHERE a.id < 3"
    };

    //
    private Connection c;
    private Statement  st;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        c  = DriverManager.getConnection("jdbc:hsqldb:mem:named", "SA", "");
        st = c.createStatement();

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT, w INT)");
        st.execute("CREATE TABLE x(a INT, b INT)");
        st.execute("INSERT INTO t VALUES (1, 10, 1), (2, 20, 2), (3, 30, 3),"
                   + " (4, 5, 4)");
        st.execute("INSERT INTO x VALUES (1, 10), (2, 4), (3, 99), (5, 5)");
        st.execute("CREATE VIEW q AS SELECT * FROM t WHERE id > 1");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        c.close();
        super.tearDown();
    }

    /** a query on the named query gives the same as on a table with its rows */
    public void testQueries() throws Exception {

        int rows = 0;

        for (String body : BODIES) {
            st.execute("CREATE TABLE a AS (" + body + ") WITH DATA");

            for (String query : QUERIES) {
                List<String> expected = query(query);

                rows += expected.size();

                for (String with : new String[] {
                    "WITH a AS (" + body + ") ",
                    "WITH a(id, v, w) AS (" + body + ") ",
                    "WITH b AS (" + body + "), a AS (SELECT * FROM b) ",
                    "WITH b(i, j, k) AS (" + body + "), a(id, v, w) AS (SELECT"
                    + " b.i, c.j, b.k FROM b JOIN b c ON b.i = c.i"
                    + " AND b.j = c.j AND b.k IS NOT DISTINCT FROM c.k) ",
                    "WITH b AS (" + body + "), c AS (SELECT v FROM b"
                    + " WHERE id = 1), a AS (SELECT id, v, w FROM b"
                    + " WHERE id = 1 OR id > (SELECT COUNT(*) - COUNT(*)"
                    + " FROM c)) "
                }) {
                    assertEquals(with + query, expected, query(with + query));
                }
            }

            st.execute("DROP TABLE a");
        }

        assertTrue("" + rows, rows > 1000);
    }

    /** in a view, in other statements, with parameters, in a subquery */
    public void testStatements() throws Exception {

        String with = "WITH a AS (SELECT id, v FROM t WHERE id < ?) ";
        String join = "SELECT a.id, z.v FROM a JOIN a z ON a.id = z.id + ?"
                      + " WHERE a.v > ? AND z.v < ?";

        assertEquals("[2,10; , 3,20; ]", query(with + join, 5, 1, 5, 25)
            .toString());
        assertEquals("[3,20; ]", query(with + join, 4, 1, 25, 25).toString());
        assertEquals("[]", query(with + join, 2, 1, 5, 25).toString());

        String fixed = "WITH a AS (SELECT id, v FROM t) SELECT a.id, z.v FROM a"
                       + " JOIN a z ON a.id = z.id + 1 WHERE a.id < 4"
                       + " AND z.v > 10";

        st.execute("CREATE VIEW y AS " + fixed);
        assertEquals("[3,20; ]", query("SELECT * FROM y").toString());
        assertEquals("[3,3; ]",
                     query("SELECT y.id, u.id FROM y JOIN y u ON y.v = u.v")
                         .toString());
        assertEquals("[3; ]",
                     query("SELECT id FROM t WHERE (id, 20) IN (" + fixed + ")")
                         .toString());
        assertEquals("[1; , 2; , 4; ]",
                     query("SELECT id FROM t WHERE NOT EXISTS (SELECT 1 FROM ("
                           + fixed + ") f WHERE f.id = t.id)").toString());
        assertEquals(1, st.executeUpdate("INSERT INTO x " + fixed));
        assertEquals("[1,10; , 2,4; , 3,20; , 3,99; , 5,5; ]",
                     query("SELECT * FROM x").toString());
        assertEquals(1, st.executeUpdate("UPDATE t SET w = 0 WHERE id IN"
                                         + " (SELECT id FROM (" + fixed
                                         + ") f)"));
        assertEquals("[3; ]", query("SELECT id FROM t WHERE w = 0").toString());
        assertEquals(1, st.executeUpdate("DELETE FROM t WHERE (id, 20) IN ("
                                         + fixed + ")"));
        assertEquals("[]", query("SELECT * FROM y").toString());
    }

    /** the same name for a column, for a table, and for an inner named query */
    public void testNames() throws Exception {

        assertEquals("[1,10; , 2,20; ]", query(
            "WITH v AS (SELECT id, v FROM t WHERE id < 3) SELECT id, v FROM v")
            .toString());
        assertEquals("[2; ]", query(
            "WITH a AS (SELECT * FROM t WHERE id < 3), \"a\" AS (SELECT * FROM t"
            + " WHERE id > 1) SELECT a.id FROM a JOIN \"a\" ON a.id = \"a\".id")
            .toString());
        assertEquals("[2,1; , 3,1; ]", query(
            "WITH a AS (SELECT id FROM t WHERE id < 2) SELECT * FROM (WITH a AS"
            + " (SELECT id FROM t WHERE id > 1) SELECT z.id FROM a JOIN a z"
            + " ON a.id = z.id + 1) b, a").toString());
        assertEquals("[1; , 2; , 3; , 4; , 5; ]", query(
            "WITH RECURSIVE a(n) AS (VALUES (1) UNION SELECT n + 1 FROM a"
            + " WHERE n < 5) SELECT a.n FROM a JOIN a z ON a.n = z.n")
            .toString());
    }

    /** the index of the table is used as before when it is used only once */
    public void testIndexOfTable() throws Exception {

        String query = "WITH a AS (SELECT * FROM t WHERE v > 1) SELECT * FROM a"
                       + " WHERE id = 3";

        assertEquals("[3,30,3; ]", query(query).toString());

        String plan = query("EXPLAIN PLAN FOR " + query).toString();

        assertTrue(plan, plan.contains("INDEX PRED"));
        assertFalse(plan, plan.contains("SUBQUERIES[;"));
    }

    private List<String> query(String sql, int... params) throws SQLException {

        List<String> rows = new ArrayList<>();

        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setInt(i + 1, params[i]);
            }

            try (ResultSet rs = ps.executeQuery()) {
                int columns = rs.getMetaData().getColumnCount();

                while (rs.next()) {
                    StringBuilder row = new StringBuilder();

                    for (int i = 1; i <= columns; i++) {
                        row.append(i == 1
                                   ? ""
                                   : ",").append(rs.getString(i));
                    }

                    rows.add(row.append("; ").toString());
                }
            }
        }

        Collections.sort(rows);

        return rows;
    }
}
