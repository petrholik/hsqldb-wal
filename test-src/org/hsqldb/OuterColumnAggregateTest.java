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
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Columns of the outer query in the aggregates and in ORDER BY of a subquery.
 * An aggregate with a column of the subquery belongs to the subquery.
 */
@ForSubject(QuerySpecification.class)
public class OuterColumnAggregateTest extends TestCase {

    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:outeraggr",
                "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE k(id INT PRIMARY KEY, n INT, s VARCHAR(5))");
        st.execute("INSERT INTO k VALUES (1, 10, 'a'), (2, 20, 'b'), (3, NULL,"
                   + " NULL), (4, 5, 'a')");
        st.execute("CREATE TABLE d(kid INT, v INT)");
        st.execute("INSERT INTO d VALUES (1, 5), (1, 6), (2, 7), (4, 8), (4,"
                   + " NULL), (4, 1)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
    }

    private static String rows(ResultSet rs) throws SQLException {

        List<String> list  = new ArrayList<>();
        int          count = rs.getMetaData().getColumnCount();

        while (rs.next()) {
            StringBuilder sb = new StringBuilder();

            for (int i = 1; i <= count; i++) {
                sb.append(i == 1
                          ? ""
                          : ",").append(rs.getString(i));
            }

            list.add(sb.toString());
        }

        rs.close();

        return list.toString();
    }

    private String query(String sql) throws SQLException {

        try {
            return rows(st.executeQuery(sql));
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }
    }

    private void assertQuery(String sql, String... rows) throws SQLException {
        assertEquals(sql, java.util.Arrays.asList(rows).toString(),
                     query(sql));
    }

    private void assertRefused(String sql, String state) {

        try {
            query(sql);
        } catch (SQLException e) {
            assertEquals(sql + e, state, e.getSQLState());

            return;
        }

        fail(sql);
    }

    static final String[] arguments = {
        "SUM(v * n)", "MAX(v + id)", "MIN(n - v)", "COUNT(v + n)",
        "AVG(v * n)", "SUM(DISTINCT v * 0 + n)", "COUNT(DISTINCT v + n)",
        "MAX(CASE WHEN v > n THEN v ELSE n + v * 0 END)",
        "SUM(COALESCE(v, 0) * COALESCE(n, 2))", "SUM(v) * MAX(v + n)",
        "SUM(v * n) + SUM(v)", "SUM(v) FILTER (WHERE v < n)",
        "SUM(v + n) FILTER (WHERE v < n)", "COUNT(*) + SUM(v * 0 + id)",
        "MAX(s || v)", "STDDEV_POP(v * 0 + id)", "MEDIAN(v + n)",
        "GROUP_CONCAT(v + n ORDER BY v)",
        "GROUP_CONCAT(v ORDER BY v * (2 - id))",
        "ARRAY_AGG(v + id ORDER BY v)", "EVERY(v < n)", "ANY_VALUE(id + v * 0)"
    };

    /** the subquery for each row returns the same as the join with GROUP BY */
    public void testAggregates() throws Exception {

        for (String argument : arguments) {
            String expected = query("SELECT id, " + argument
                                    + " FROM k JOIN d ON kid = id GROUP BY id,"
                                    + " n, s ORDER BY id");

            for (String sql : new String[]{
                "SELECT id, (SELECT # FROM d WHERE kid = id) FROM k WHERE id"
                + " <> 3 ORDER BY id",
                "SELECT id, x.a FROM k, LATERAL (SELECT # FROM d WHERE kid ="
                + " id) AS x(a) WHERE id <> 3 ORDER BY id",
                "SELECT id, (SELECT # FROM d WHERE kid = id GROUP BY kid) FROM"
                + " k WHERE id <> 3 ORDER BY id",
                "SELECT id, (SELECT # FROM d WHERE kid = id) FROM k WHERE id <>"
                + " 3 GROUP BY id, n, s ORDER BY id",
                "SELECT id, (SELECT # FROM d WHERE kid = id) FROM k WHERE id <>"
                + " 3 GROUP BY id ORDER BY id",
                "SELECT id, (SELECT a FROM (SELECT # FROM d WHERE kid = id) AS"
                + " x(a)) FROM k WHERE id <> 3 ORDER BY id"
            }) {
                String query = sql.replace("#", argument);

                if (query.contains("(SELECT a FROM")) {

                    // columns of outer queries need LATERAL in FROM
                    query = query.replace("FROM (SELECT",
                                          "FROM LATERAL (SELECT");
                }

                assertEquals(query, expected, query(query));
            }
        }
    }

    public void testConditions() throws Exception {

        assertQuery("SELECT id FROM k WHERE 100 < (SELECT SUM(v * n) FROM d"
                    + " WHERE kid = id) ORDER BY id", "1", "2");
        assertQuery("SELECT id FROM k WHERE EXISTS (SELECT SUM(v * n) FROM d"
                    + " WHERE kid = id HAVING SUM(v * n) < 120) ORDER BY id",
                    "1", "4");
        assertQuery("SELECT id FROM k WHERE id + 6 IN (SELECT MAX(v + id) FROM"
                    + " d GROUP BY kid) ORDER BY id", "1", "2", "3",
                    "4");
        assertQuery("SELECT id FROM k ORDER BY (SELECT SUM(v * n) FROM d WHERE"
                    + " kid = id) DESC NULLS LAST, id", "2", "1", "4", "3");
        assertQuery("SELECT s, SUM((SELECT MAX(v + n) FROM d WHERE kid = id))"
                    + " FROM k GROUP BY s ORDER BY s", "null,null", "a,29",
                                                       "b,27");
        assertQuery("SELECT id FROM k GROUP BY id HAVING (SELECT SUM(v + id)"
                    + " FROM d WHERE kid = id) > 12 ORDER BY id", "1", "4");
    }

    /** a subquery inside the aggregate and columns of two outer queries */
    public void testNested() throws Exception {

        assertQuery("SELECT id, (SELECT SUM(v + (SELECT MAX(x.v) FROM d x WHERE"
                    + " x.kid = d.kid AND x.v < n)) FROM d WHERE kid = id) FROM"
                    + " k ORDER BY id", "1,23", "2,14", "3,null", "4,11");
        assertQuery("SELECT id, (SELECT SUM((SELECT MAX(x.v) FROM d x WHERE"
                    + " x.kid = d.kid AND x.v < n)) FROM d WHERE kid = id) FROM"
                    + " k ORDER BY id", "1,12", "2,7", "3,null", "4,3");
        assertQuery("SELECT id, (SELECT SUM((SELECT MAX(x.n + d.v + k.id) FROM"
                    + " k x WHERE x.id = d.kid)) FROM d WHERE kid = id) FROM k"
                    + " ORDER BY id", "1,33", "2,29", "3,null", "4,27");
        assertQuery("SELECT id, (SELECT SUM(x.n) FROM k x WHERE (SELECT"
                    + " SUM(d.v + x.id + k.id) FROM d WHERE kid = x.id) > 14)"
                    + " FROM k ORDER BY id", "1,15", "2,15", "3,15", "4,15");
    }

    /** the aggregate belongs to the outer query without an inner column */
    public void testAggregateOfOuterQuery() throws Exception {

        String groups = " FROM k GROUP BY s ORDER BY s";

        assertQuery("SELECT s, (SELECT SUM(k.id) + v FROM d WHERE v = 5)"
                    + groups, "null,8", "a,10", "b,7");
        assertQuery("SELECT s, (SELECT SUM(k.id) + SUM(v) FROM d)" + groups,
                    "null,30", "a,32", "b,29");
        assertQuery("SELECT s, (SELECT (SELECT SUM(k.id) + y.v FROM d WHERE v ="
                    + " 5) FROM d y WHERE v = 6)" + groups, "null,9", "a,11",
                    "b,8");
        assertQuery("SELECT s, (SELECT (SELECT SUM(y.v) + SUM(d.v) FROM d) FROM"
                    + " d y)" + groups, "null,54", "a,54", "b,54");
        assertQuery("SELECT s, (SELECT (SELECT SUM(y.v + d.v) FROM d) FROM d y"
                    + " WHERE v = 6)" + groups, "null,57", "a,57", "b,57");
        assertQuery("SELECT s, (SELECT v FROM d WHERE v > 0 ORDER BY v *"
                    + " (SUM(k.id) - 4), v LIMIT 1)" + groups, "null,8", "a,1",
                    "b,8");
        assertQuery("SELECT s FROM k GROUP BY s HAVING EXISTS (SELECT 1 FROM d"
                    + " WHERE v = SUM(k.id))", "a");
        assertQuery("SELECT (SELECT SUM(k.id) FROM d WHERE v = 5), COUNT(*)"
                    + " FROM k", "10,4");

        // without a column it belongs to the subquery
        assertQuery("SELECT s, (SELECT COUNT(*) FROM d WHERE v > 3)" + groups,
                    "null,4", "a,4", "b,4");
        assertQuery("SELECT s, (SELECT SUM(1) FROM d WHERE v > 3)" + groups,
                    "null,4", "a,4", "b,4");

        // the column of the subquery is in the condition
        assertQuery("SELECT (SELECT SUM(k.id) FILTER (WHERE v > 5) FROM d) FROM"
                    + " k ORDER BY id", "3", "6", "9", "12");
        assertRefused("SELECT id, (SELECT SUM(k.n) FROM d WHERE kid = id) FROM"
                      + " k", "42574");
        assertRefused("SELECT id, (SELECT SUM(v + x) FROM d) FROM k",
                      "42501");
    }

    public void testOrderBy() throws Exception {

        assertQuery("SELECT id, (SELECT v FROM d WHERE kid = 1 ORDER BY v * (id"
                    + " - 2), v DESC LIMIT 1) FROM k ORDER BY id", "1,6",
                    "2,6", "3,5", "4,5");
        assertQuery("SELECT id, (SELECT v FROM d WHERE v IS NOT NULL ORDER BY"
                    + " ABS(v - n), v LIMIT 1) FROM k ORDER BY id", "1,8",
                    "2,8", "3,1", "4,5");
        assertQuery("SELECT id, (SELECT kid FROM d WHERE v IS NOT NULL ORDER BY"
                    + " CASE WHEN kid = id THEN 0 ELSE 1 END, v LIMIT 1) FROM k"
                    + " ORDER BY id", "1,1", "2,2", "3,4", "4,4");
        assertQuery("SELECT id, ARRAY(SELECT v FROM d WHERE v > 5 ORDER BY v *"
                    + " (id - 2), v) FROM k ORDER BY id", "1,ARRAY[8,7,6]",
                    "2,ARRAY[6,7,8]", "3,ARRAY[6,7,8]", "4,ARRAY[6,7,8]");
        assertQuery("SELECT id, x.v FROM k, LATERAL (SELECT v FROM d WHERE v >"
                    + " 0 ORDER BY ABS(v - n) LIMIT 1) x WHERE id <> 3 ORDER BY"
                    + " id", "1,8", "2,8", "4,5");
        assertQuery("SELECT id, (SELECT v FROM d WHERE kid = 1 ORDER BY id, v"
                    + " LIMIT 1) FROM k ORDER BY id", "1,5", "2,5", "3,5",
                    "4,5");
        assertQuery("SELECT id FROM k WHERE 6 = (SELECT v FROM d WHERE kid = 1"
                    + " ORDER BY v * (id - 2), v LIMIT 1)", "1");
        assertQuery("SELECT id, (SELECT v FROM d WHERE kid = 1 ORDER BY (SELECT"
                    + " MAX(x.v) * (k.id - 2) * d.v FROM d x), v LIMIT 1) FROM"
                    + " k ORDER BY id", "1,6", "2,5", "3,5", "4,5");
        assertRefused("SELECT id, (SELECT v FROM d ORDER BY x LIMIT 1) FROM k",
                      "42501");

        // the alias and the column of the subquery first
        assertQuery("SELECT id, (SELECT -v AS n FROM d WHERE v > 0 ORDER BY n"
                    + " LIMIT 1) FROM k ORDER BY id", "1,-8", "2,-8", "3,-8",
                    "4,-8");
    }

    public void testStatements() throws Exception {

        assertEquals(4, st.executeUpdate("UPDATE k SET n = (SELECT SUM(v + n)"
                                         + " FROM d WHERE kid = id)"));
        assertQuery("SELECT id, n FROM k ORDER BY id", "1,31", "2,27",
                    "3,null", "4,19");
        assertEquals(2, st.executeUpdate("DELETE FROM k WHERE (SELECT MAX(v +"
                                         + " n) FROM d WHERE kid = id) > 30"));
        assertQuery("SELECT id FROM k ORDER BY id", "3", "4");
        st.execute("CREATE VIEW w AS SELECT id, (SELECT SUM(v * n) FROM d WHERE"
                   + " kid = id) AS m FROM k");
        assertQuery("SELECT * FROM w ORDER BY id", "3,null", "4,171");

        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT (SELECT SUM(v * n + ?) FROM d WHERE kid = id) FROM k"
                + " WHERE id = ?")) {
            for (int i = 0; i < 3; i++) {
                ps.setInt(1, i);
                ps.setInt(2, 4);
                assertEquals("[" + (171 + 2 * i) + "]",
                             rows(ps.executeQuery()));
            }
        }

        // variables of a routine
        st.execute("CREATE FUNCTION f(p INT) RETURNS INT READS SQL DATA RETURN"
                   + " (SELECT SUM(v * p) FROM d WHERE kid = p)");
        assertQuery("VALUES (f(1), f(2), f(3))", "11,14,null");
        st.execute("CREATE FUNCTION g(p INT) RETURNS INT READS SQL DATA RETURN"
                   + " (SELECT SUM((SELECT SUM(v * n * p) FROM d WHERE kid ="
                   + " id)) FROM k)");
        assertQuery("VALUES (g(1), g(2))", "171,342");
    }
}
