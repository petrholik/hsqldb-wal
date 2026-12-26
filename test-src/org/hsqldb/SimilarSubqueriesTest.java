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
import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * An aggregate function that is used several times in a query is calculated
 * only once. Two of them must not be taken as the same when their subqueries
 * differ in any part.
 */
@ForSubject(Expression.class)
public class SimilarSubqueriesTest extends TestCase {

    private static final String[] queries = {
        "SELECT 1 FROM f", "SELECT 4 FROM f", "SELECT DISTINCT 1 FROM f",
        "SELECT 1 FROM g", "SELECT 1 FROM f WHERE 1 = 2",
        "SELECT 1 FROM f WHERE i > 1", "SELECT 1 FROM f WHERE i = 1",
        "SELECT 1 FROM f WHERE x = 4", "SELECT 1 FROM f WHERE x = 5",
        "SELECT 1 FROM f WHERE i < x",

        // GROUP BY and HAVING
        "SELECT 1 FROM f GROUP BY i", "SELECT 1 FROM f GROUP BY i / 2",
        "SELECT 1 FROM f GROUP BY i HAVING 1 = 2",
        "SELECT 1 FROM f GROUP BY i HAVING MAX(i) > 2",
        "SELECT 1 FROM f HAVING COUNT(*) > 2",
        "SELECT 1 FROM f HAVING COUNT(*) > 3",
        "SELECT 1 FROM f GROUP BY ROLLUP(i)",
        "SELECT 1 FROM f GROUP BY GROUPING SETS ((i), (i), ())",

        // joins
        "SELECT 1 FROM f a, f b", "SELECT 1 FROM f a, f b, f c",
        "SELECT 1 FROM f a, f b WHERE a.i = b.i",
        "SELECT 1 FROM f a, f b WHERE a.i > b.i",
        "SELECT 1 FROM f a, g b", "SELECT 1 FROM g a, f b WHERE 1 = 1",
        "SELECT 1 FROM f a JOIN f b ON 1 = 2",
        "SELECT 1 FROM f a JOIN f b ON a.i <= b.i",
        "SELECT 1 FROM f a JOIN f b ON x = 4 AND a.i = 1",
        "SELECT 1 FROM f a LEFT JOIN f b ON 1 = 2",
        "SELECT 1 FROM f a RIGHT JOIN f b ON 1 = 2 AND x = 1",
        "SELECT 1 FROM f a FULL JOIN f b ON 1 = 2",
        "SELECT 1 FROM f a LEFT JOIN f b ON a.i > b.i",
        "SELECT 1 FROM f a RIGHT JOIN f b ON a.i > b.i OR 1 = 1",
        "SELECT 1 FROM f a FULL JOIN f b ON a.i > b.i",
        "SELECT 1 FROM f a NATURAL JOIN f b",
        "SELECT 1 FROM f a JOIN f b USING (i) WHERE 1 = 1",
        "SELECT 1 FROM f a LEFT JOIN f b ON a.i = b.i WHERE b.i = 1",
        "SELECT 1 FROM f a JOIN (f b JOIN f c ON b.i = c.i) ON 1 = 1",
        "SELECT 1 FROM f a JOIN (f b JOIN f c ON b.i < c.i) ON a.i = 1",
        "SELECT 1 FROM f a, LATERAL(SELECT 1 FROM f b WHERE b.i < a.i) q",
        "SELECT 1 FROM f a, LATERAL(SELECT 1 FROM f b WHERE b.i <= a.i) q",
        "SELECT 1 FROM (SELECT 1 FROM f LIMIT 1) q",
        "SELECT 1 FROM (SELECT 1 FROM f LIMIT 2) q",
        "SELECT 1 FROM v", "SELECT 1 FROM w",
        "SELECT 1 FROM UNNEST(ARRAY[1])", "SELECT 1 FROM UNNEST(ARRAY[1, 2])",
        "SELECT 1 FROM TABLE(ft(1))", "SELECT 1 FROM TABLE(ft(2))",

        // history
        "SELECT 1 FROM h",
        "SELECT 1 FROM h FOR SYSTEM_TIME FROM TIMESTAMP '1900-01-01 00:00:00'"
        + " TO CURRENT_TIMESTAMP",
        "SELECT 1 FROM h FOR SYSTEM_TIME AS OF TIMESTAMP '1900-01-01 00:00:00'",

        // limits
        "SELECT 1 FROM f LIMIT 1", "SELECT 1 FROM f LIMIT 2",
        "SELECT 1 FROM f OFFSET 2 ROWS", "SELECT 1 FROM f OFFSET 3 ROWS",
        "SELECT 1 FROM f LIMIT 2 OFFSET 2", "SELECT TOP 2 1 FROM f",
        "SELECT 1 FROM f FETCH 1 ROWS ONLY",
        "SELECT CASE i WHEN 1 THEN 1 ELSE 4 END FROM f ORDER BY i LIMIT 1",
        "SELECT CASE i WHEN 1 THEN 1 ELSE 4 END FROM f ORDER BY i DESC LIMIT 1",
        "(SELECT 1 FROM f LIMIT 2) LIMIT 1", "(SELECT 1 FROM f LIMIT 3) LIMIT 2",

        // set operations
        "SELECT 1 FROM f UNION SELECT 4 FROM f",
        "SELECT 1 FROM f UNION ALL SELECT 4 FROM f",
        "SELECT 1 FROM f EXCEPT SELECT 4 FROM f",
        "SELECT 1 FROM f EXCEPT ALL SELECT 4 FROM f",
        "SELECT 1 FROM f INTERSECT SELECT 4 FROM f",
        "SELECT 1 FROM f INTERSECT SELECT 1 FROM f",
        "SELECT 1 FROM f INTERSECT ALL SELECT 1 FROM f",
        "SELECT 1 FROM f UNION ALL SELECT 4 FROM f LIMIT 4",
        "SELECT 1 FROM f UNION SELECT 4 FROM f ORDER BY 1 LIMIT 1",
        "SELECT 1 FROM f UNION SELECT 4 FROM f ORDER BY 1 DESC LIMIT 1",
        "SELECT 1 FROM f UNION ALL (SELECT 4 FROM f LIMIT 2)",
        "(SELECT 1 FROM f LIMIT 2) UNION ALL (SELECT 4 FROM f LIMIT 2)",
        "(SELECT 1 FROM f UNION ALL SELECT 4 FROM f) EXCEPT ALL SELECT 4 FROM f",
        "SELECT 1 FROM f UNION ALL (SELECT 4 FROM f EXCEPT SELECT 4 FROM f)",
        "SELECT 1 AS a, 4 AS b FROM f UNION CORRESPONDING BY (b) SELECT 7 AS b,"
        + " 1 AS a FROM f",
        "SELECT 1 AS a, 4 AS b FROM f UNION CORRESPONDING BY (a) SELECT 7 AS b,"
        + " 1 AS a FROM f",

        // values
        "VALUES (1)", "VALUES (4)", "VALUES (1), (4)", "VALUES (1), (4) LIMIT 1",
        "VALUES (4), (4)", "VALUES (1), (NULL) ORDER BY 1 LIMIT 1",
        "VALUES (1), (NULL) ORDER BY 1 NULLS LAST LIMIT 1",
        "VALUES (1), (4) UNION ALL VALUES (1), (4)"
    };
    private static final String[] predicates = {
        "EXISTS (#)", "x IN (#)", "x NOT IN (#)", "x = ANY (#)", "x > ALL (#)",
        "x > ANY (#)", "x MATCH (#)", "x MATCH UNIQUE (#)", "UNIQUE (#)"
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:similarsubqueriestest",
            "SA",
            "");
        st         = connection.createStatement();

        for (String sql : new String[] {
            "CREATE TABLE f(i INT)", "INSERT INTO f VALUES (1), (3), (2)",
            "CREATE TABLE g(i INT)", "INSERT INTO g VALUES (1), (2)",
            "CREATE TABLE t(id INT, x INT)",
            "INSERT INTO t VALUES (1, 4), (2, 1)",
            "CREATE VIEW v AS SELECT i FROM f WHERE i > 1",
            "CREATE VIEW w AS SELECT i FROM f WHERE i > 2",
            "CREATE TABLE h(a INT, st TIMESTAMP(6) WITH TIME ZONE GENERATED"
            + " ALWAYS AS ROW START, en TIMESTAMP(6) WITH TIME ZONE GENERATED"
            + " ALWAYS AS ROW END, PERIOD FOR SYSTEM_TIME(st, en)) WITH SYSTEM"
            + " VERSIONING",
            "INSERT INTO h(a) VALUES (1), (2)",
            "CREATE FUNCTION ft(n INT) RETURNS TABLE(q INT) READS SQL DATA"
            + " RETURN TABLE(SELECT i FROM f WHERE i <= n)"
        }) {
            st.execute(sql);
        }

        Thread.sleep(20);
        st.execute("DELETE FROM h WHERE a = 1");
        Thread.sleep(20);
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(i == count
                                                      ? ";"
                                                      : ",");
                }
            }
        } catch (SQLException e) {
            throw new SQLException(sql, e);
        }

        return sb.toString();
    }

    /** each two of the expressions in one query, and alone */
    private void check(List<String> list) throws Exception {

        String[] values = new String[list.size()];

        for (int i = 0; i < values.length; i++) {
            String e = list.get(i);

            values[i] = query("SELECT " + e + " FROM t").replace(";", "");

            // the same expression three times
            assertEquals(e, values[i] + "," + values[i] + ";",
                         query("SELECT " + e + ", " + e + " FROM t HAVING " + e
                               + " IS NOT NULL OR 1 = 1"));
        }

        for (int i = 0; i < values.length; i++) {
            for (int j = 0; j < values.length; j++) {
                if (i != j && !values[i].equals(values[j])) {
                    String sql = "SELECT " + list.get(i) + ", " + list.get(j)
                                 + " FROM t";

                    assertEquals(sql, values[i] + "," + values[j] + ";",
                                 query(sql));
                }
            }
        }
    }

    public void testRowCount() throws Exception {

        List<String> list = new ArrayList<>();

        for (String sql : queries) {
            list.add("SUM(CARDINALITY(ARRAY(" + sql + ")))");
        }

        check(list);
    }

    public void testPredicates() throws Exception {

        for (String predicate : predicates) {
            List<String> list = new ArrayList<>();

            for (String sql : queries) {
                list.add("SUM(CASE WHEN " + predicate.replace("#", sql)
                         + " THEN 1 ELSE 0 END)");
            }

            check(list);
        }
    }

    /** the same query in different predicates, and in the FILTER */
    public void testDifferentPredicates() throws Exception {

        for (String sql : queries) {
            List<String> list = new ArrayList<>();

            for (String predicate : predicates) {
                String condition = predicate.replace("#", sql);

                list.add("SUM(CASE WHEN " + condition
                         + " THEN 1 ELSE 0 END)");
                list.add("SUM(CASE WHEN " + condition
                         + " THEN 0 WHEN NOT " + condition + " THEN 1 END)");
                list.add("COUNT(*) FILTER (WHERE " + condition + ")");
            }

            check(list);
        }
    }

    public void testScalar() throws Exception {

        List<String> list = new ArrayList<>();

        for (String sql : queries) {
            if (query("SELECT MAX(CARDINALITY(ARRAY(" + sql
                      + "))) FROM t").compareTo("2") < 0) {
                list.add("SUM(x + (" + sql + "))");
                list.add("SUM(CASE WHEN x = (" + sql + ") THEN 1 END)");
            }
        }

        assertTrue(list.size() > 30);
        check(list);
    }

    public void testRows() throws Exception {

        List<String> list = new ArrayList<>();

        for (String rows : new String[] {
            "SELECT 4, 1 FROM f", "SELECT 4, 2 FROM f", "SELECT 1, 4 FROM f",
            "SELECT 4, 1 FROM f OFFSET 3 ROWS", "VALUES (4, 1), (1, 3)",
            "VALUES (4, 1), (1, 2)", "VALUES (4, 1), (1, 2) LIMIT 1",
            "SELECT 4, 1 FROM f a JOIN f b ON 1 = 2",
            "SELECT 4, 1 FROM f UNION SELECT 1, 2 FROM f",
            "SELECT 4, 1 FROM f UNION SELECT 1, 2 FROM f ORDER BY 1 LIMIT 1"
        }) {
            list.add("SUM(CASE WHEN (x, id) IN (" + rows + ") THEN 1 END)");
            list.add("SUM(CASE WHEN (x, id) MATCH (" + rows + ") THEN 1 END)");
        }

        check(list);
    }

    /** the group is selected and sorted by an aggregate that is not selected */
    public void testHavingAndOrder() throws Exception {

        st.execute("INSERT INTO t VALUES (1, 5), (3, 2)");

        String sum = "SUM(x * (SELECT 1 FROM f LIMIT 1))";

        assertEquals("1,9;2,1;3,2;",
                     query("SELECT id, " + sum + " FROM t GROUP BY id ORDER BY"
                           + " id"));
        assertEquals("1,9;3,2;",
                     query("SELECT id, " + sum + " FROM t GROUP BY id HAVING "
                           + sum + " > 1 ORDER BY " + sum + " DESC"));
        assertEquals("",
                     query("SELECT id, " + sum + " FROM t GROUP BY id HAVING "
                           + sum.replace("LIMIT 1", "LIMIT 1 OFFSET 3")
                           + " > 1"));
        assertEquals("1,9;",
                     query("SELECT id, " + sum + " FROM t GROUP BY id HAVING"
                           + " SUM(x * (SELECT 2 FROM f a JOIN f b ON a.i = b.i"
                           + " LIMIT 1)) > 4"));
        assertEquals("2,1;3,2;1,9;",
                     query("SELECT id, " + sum + " FROM t GROUP BY id ORDER BY "
                           + "SUM(x * (SELECT 1 FROM f a JOIN f b ON 1 = 1 LIMIT"
                           + " 1))"));
    }

    /** ORDER BY after SELECT DISTINCT must use a selected expression */
    public void testDistinct() throws Exception {

        String[] same = {
            "x * (SELECT 1 FROM f LIMIT 1)",
            "x * (SELECT 1 FROM f ORDER BY 1 LIMIT 1)",
            "x * (SELECT 1 FROM f UNION SELECT 4 FROM f ORDER BY 1 LIMIT 1)",
            "CASE WHEN x IN (VALUES (4)) THEN 9 ELSE 0 END",
            "CASE WHEN x IN (SELECT 4 FROM f) THEN 9 ELSE 0 END"
        };

        for (String e1 : same) {
            for (String e2 : same) {
                String sql = "SELECT DISTINCT " + e1 + " FROM t ORDER BY " + e2
                             + " DESC";

                try {
                    String result = query(sql);

                    assertSame(sql, e1, e2);
                    assertEquals(sql, e1.startsWith("x")
                                      ? "4;1;"
                                      : "9;0;", result);
                } catch (SQLException e) {
                    assertNotSame(sql, e1, e2);
                    assertEquals(
                        sql, "42576",
                        ((SQLException) e.getCause()).getSQLState());
                }
            }
        }
    }
}
