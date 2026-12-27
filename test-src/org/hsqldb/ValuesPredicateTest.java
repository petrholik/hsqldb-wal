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

import org.hsqldb.testbase.ForSubject;

/**
 * VALUES as the subquery of a predicate has the same result as a table with
 * the same rows.
 */
@ForSubject(ExpressionLogical.class)
public class ValuesPredicateTest extends TestCase {

    // lists of values of one column and of two columns
    private static final String[][] lists = {
        {
            "(1)", "(1), (3)", "(3), (1), (3), (3)", "(2), (NULL)", "(NULL)",
            "(NULL), (NULL)", "(1.5), (2)", "(9)",
            "(CAST(2 AS BIGINT)), (1 + 2)", "(1), (2), (3), (4)"
        }, {
            "(1, 1)", "(1, 1), (3, 2)", "(3, 2), (3, 2), (1, 2)",
            "(1, NULL), (NULL, 2)", "(NULL, NULL)", "(NULL, 1), (3, 2)",
            "(1, 1), (2, 1), (3, 2), (4, 2)"
        }
    };
    private static final String[][] rows = {
        { "x", "x + 0", "g", "CAST(NULL AS INT)", "2" },
        { "(x, g)", "(g, x)", "(x, 1)", "(1, g)", "(x, CAST(NULL AS INT))" }
    };
    private static final String[] quantified = {
        " IN ", " NOT IN ", " = ANY ", " = ALL ", " <> ANY ", " <> ALL ",
        " < ANY ", " < ALL ", " <= ANY ", " <= ALL ", " > ANY ", " > ALL ",
        " >= SOME ", " >= ALL ", " MATCH ", " MATCH UNIQUE ", " MATCH PARTIAL ",
        " MATCH FULL ", " MATCH UNIQUE PARTIAL ", " MATCH UNIQUE FULL "
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:valuespredicatetest",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, g INT)");
        st.execute("CREATE INDEX ix ON t(x)");
        st.execute("CREATE TABLE one(a INT)");
        st.execute("INSERT INTO one VALUES (1)");
        st.execute("INSERT INTO t VALUES (1, 1, 1), (2, 2, 1), (3, 3, 2),"
                   + " (4, 4, 2), (5, NULL, 2), (6, 1, NULL),"
                   + " (7, NULL, NULL), (8, 3, 2)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    /** the rows of the result or the state of the error */
    private String rows(String sql) throws SQLException {
        try {
            return rows(st.executeQuery(sql));
        } catch (SQLException e) {
            if ("S1000".equals(e.getSQLState())) {
                throw new SQLException(sql, e);
            }

            return e.getSQLState();
        }
    }

    private static String rows(ResultSet rs) throws SQLException {

        StringBuilder sb    = new StringBuilder();
        int           count = rs.getMetaData().getColumnCount();

        while (rs.next()) {
            for (int i = 1; i <= count; i++) {
                sb.append(rs.getString(i)).append(i == count
                                                  ? ";"
                                                  : ",");
            }
        }

        rs.close();

        return sb.toString();
    }

    private void createList(int degree, String list) throws SQLException {

        st.execute("DROP TABLE l IF EXISTS");
        st.execute("CREATE TABLE l AS (SELECT * FROM (VALUES " + list
                   + ") q) WITH DATA");
    }

    public void testPredicates() throws Exception {

        int results = 0;

        for (int d = 0; d < 2; d++) {
            for (String list : lists[d]) {
                if (list.replaceAll("[(), ]", "").replace("NULL", "").isEmpty()) {
                    list = d == 0
                           ? list.replaceFirst("NULL", "CAST(NULL AS INT)")
                           : "(CAST(NULL AS INT), CAST(NULL AS INT))";
                } else if (list.startsWith("(NULL") || list.contains(
                        ", NULL)")) {
                    list = list.replace("NULL", "CAST(NULL AS INT)");
                }

                createList(d + 1, list);

                for (String row : rows[d]) {
                    for (String operator : quantified) {
                        String   a       = row + operator + "(VALUES " + list
                                           + ")";
                        String   b       = row + operator + "(SELECT * FROM l)";
                        String[] queries = {
                            "SELECT id, # FROM t ORDER BY id",
                            "SELECT id FROM t WHERE # ORDER BY id",
                            "SELECT id FROM t WHERE NOT (#) ORDER BY id",
                            "SELECT id FROM t WHERE # OR id = 2 ORDER BY id",
                            "SELECT id FROM t WHERE # AND id > 2 ORDER BY id",
                            "SELECT id, CASE WHEN # THEN 1 ELSE 0 END FROM t"
                            + " ORDER BY id",
                            "SELECT g, COUNT(*) FILTER (WHERE #) FROM t"
                            + " GROUP BY g ORDER BY g"
                        };

                        for (String query : queries) {
                            String expected = rows(query.replace("#", b));

                            assertEquals(query.replace("#", a), expected,
                                         rows(query.replace("#", a)));

                            // each number is read by a subquery
                            String e = row + operator + "(VALUES "
                                       + list.replaceAll("\\b([0-9.]+)\\b",
                                           "0 + (SELECT $1 FROM one)") + ")";

                            assertEquals(query.replace("#", e), expected,
                                         rows(query.replace("#", e)));

                            if (operator.contains("MATCH") || d == 1) {
                                continue;
                            }

                            String c = row + operator + "(UNNEST(ARRAY["
                                       + list.replaceAll("\\((.+?)\\)(,|$)",
                                                         "$1$2") + "]))";

                            assertEquals(query.replace("#", c), expected,
                                         rows(query.replace("#", c)));

                            if (expected.length() > 5) {
                                results++;
                            }
                        }
                    }
                }
            }
        }

        assertTrue(String.valueOf(results), results > 2500);
    }

    /** the values as a list, and as a derived table */
    public void testLists() throws Exception {

        for (int d = 0; d < 2; d++) {
            for (String list : lists[d]) {
                if (list.contains("NULL")) {
                    continue;
                }

                String values = d == 0
                                ? list.replaceAll("\\(([0-9.]+)\\)", "$1")
                                : list;

                for (String row : rows[d]) {
                    for (String not : new String[]{ "", "NOT " }) {
                        String query = "SELECT id, " + row + " " + not
                                       + "IN (#) FROM t ORDER BY id";
                        String expected = rows(query.replace("#", values));

                        assertEquals(query + list, expected,
                                     rows(query.replace("#",
                                                        "VALUES " + list)));
                        assertEquals(query + list, expected,
                                     rows(query.replace("#",
                                          "SELECT * FROM (VALUES " + list
                                          + ") q")));
                    }
                }
            }
        }
    }

    public void testOtherPredicates() throws Exception {

        assertEquals("TRUE;", rows("SELECT EXISTS (VALUES (1), (2)) FROM t"
                                   + " WHERE id = 1"));
        assertEquals("TRUE;", rows("SELECT UNIQUE (VALUES (1), (2)) FROM t"
                                   + " WHERE id = 1"));
        assertEquals("FALSE;", rows("SELECT UNIQUE (VALUES (1), (1)) FROM t"
                                    + " WHERE id = 1"));
        assertEquals("TRUE;",
                     rows("SELECT UNIQUE (VALUES (1, NULL), (1, NULL)) FROM t"
                          + " WHERE id = 1"));
        assertEquals("42564", rows("SELECT id FROM t WHERE x IN"
                                   + " (VALUES (1, 2))"));
        assertEquals("42564", rows("SELECT id FROM t WHERE (x, g) IN"
                                   + " (VALUES (1), (2))"));
        assertEquals("42563", rows("SELECT id FROM t WHERE x IN"
                                   + " (VALUES ('a'))"));
    }

    /** the statement is executed several times */
    public void testPrepared() throws Exception {

        String sql = "SELECT id FROM t WHERE x IN (VALUES (1), (3)) AND g >"
                     + " ALL (VALUES (1), (0)) AND id > ? ORDER BY id";

        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < 10; i++) {
                ps.setInt(1, i);
                assertEquals(rows("SELECT id FROM t WHERE x IN (1, 3) AND g > 1"
                                  + " AND id > " + i + " ORDER BY id"),
                             rows(ps.executeQuery()));
            }
        }

        sql = "SELECT id FROM t WHERE x IN (VALUES (CAST(? AS INT)), (3))"
              + " ORDER BY id";

        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < 6; i++) {
                ps.setInt(1, i);
                assertEquals(rows("SELECT id FROM t WHERE x IN (" + i
                                  + ", 3) ORDER BY id"),
                             rows(ps.executeQuery()));
            }
        }
    }

    /** the subqueries in the list are read each time */
    public void testSubqueriesInValues() throws Exception {

        String values = "(VALUES (0 + (SELECT a FROM one)), (4))";

        st.execute("CREATE VIEW v AS SELECT id FROM t WHERE x IN " + values);
        st.execute("CREATE FUNCTION f(n INT) RETURNS BOOLEAN READS SQL DATA"
                   + " RETURN n IN " + values);
        st.execute("CREATE FUNCTION h() RETURNS INT READS SQL DATA"
                   + " BEGIN ATOMIC DECLARE n INT DEFAULT 0;"
                   + " FOR SELECT id FROM t WHERE x IN " + values
                   + " DO SET n = n + 1; END FOR; RETURN n; END");

        String[] conditions = {
            "x IN " + values, "x = ANY " + values, "NOT x <> ALL " + values,
            "(x, x) IN (VALUES (0 + (SELECT a FROM one), 0 + (SELECT a FROM"
            + " one)), (4, 4))",
            "x IN (VALUES (0 + (SELECT MAX(a) FROM one WHERE a IN (VALUES (0 +"
            + " (SELECT a FROM one))))), (4))",
            "x IN (SELECT * FROM " + values + " q)",
            "x IN (VALUES (0 + (SELECT a FROM one)) UNION VALUES (4))",
            "EXISTS (SELECT 1 FROM one o WHERE t.x IN (VALUES (0 + (SELECT a"
            + " FROM one)), (4)))",
            "CASE WHEN x IN " + values + " THEN TRUE END", "f(x)",
            "id IN (SELECT id FROM v)", "x = 4 OR x IN " + values,
            "x IN (VALUES (CASE WHEN EXISTS (SELECT a FROM one) THEN 0 +"
            + " (SELECT a FROM one) END), (4))"
        };

        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT id FROM t WHERE x IN " + values + " ORDER BY id")) {
            for (int i = 1; i < 6; i++) {
                st.execute("UPDATE one SET a = " + i);

                String expected = rows("SELECT id FROM t WHERE x = " + i
                                       + " OR x = 4 ORDER BY id");

                assertEquals(expected, rows(ps.executeQuery()));
                assertEquals(expected, rows("SELECT id FROM v ORDER BY id"));
                assertEquals(expected.length() / 2 + ";", rows("VALUES h()"));
                assertEquals(i == 1 ? "1;4;" : i == 2 || i == 3 ? i + ";4;"
                                                                : "4;",
                             rows("SELECT x FROM t GROUP BY x HAVING x IN "
                                  + values + " ORDER BY x"));
                assertEquals(expected,
                             rows("SELECT id FROM t JOIN one ON x IN " + values
                                  + " ORDER BY id"));

                for (String condition : conditions) {
                    assertEquals(condition, expected,
                                 rows("SELECT id FROM t WHERE " + condition
                                      + " ORDER BY id"));
                }

                assertEquals(expected.length() / 2,
                             st.executeUpdate("UPDATE t SET g = " + i
                                              + " WHERE x IN " + values));
                assertEquals(1, st.executeUpdate(
                    "MERGE INTO t USING one ON id = 4 AND x IN " + values
                    + " WHEN MATCHED AND g IN (VALUES (0 + (SELECT a FROM"
                    + " one))) THEN UPDATE SET g = 0"));
            }
        }

        assertEquals(1, st.executeUpdate("DELETE FROM t WHERE x IN " + values));

        // more than one row of a subquery
        st.execute("INSERT INTO one VALUES (1)");
        assertEquals("21000", rows("SELECT id FROM t WHERE x IN " + values));

        // rights for the table of the subquery
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("GRANT SELECT ON t TO u");

        try (Connection c = DriverManager.getConnection(
                "jdbc:hsqldb:mem:valuespredicatetest", "U", "u")) {
            c.createStatement().executeQuery("SELECT id FROM t WHERE x IN "
                                             + values);
            fail("the table one is not visible");
        } catch (SQLException e) {
            assertEquals("42501", e.getSQLState());
        }
    }

    public void testStatements() throws Exception {

        st.execute("CREATE VIEW v AS SELECT * FROM t WHERE (x, g) IN"
                   + " (VALUES (1, 1), (3, 2))");
        st.execute("CREATE FUNCTION f(n INT) RETURNS BOOLEAN RETURN n IN"
                   + " (VALUES (1), (2))");
        st.execute("CREATE TABLE h(id INT)");
        st.execute("CREATE TRIGGER r AFTER UPDATE ON t REFERENCING NEW AS n"
                   + " FOR EACH ROW WHEN (n.x IN (VALUES (2), (4)))"
                   + " INSERT INTO h VALUES (n.id)");
        assertEquals("1;3;8;", rows("SELECT id FROM v ORDER BY id"));
        assertEquals("1;2;6;", rows("SELECT id FROM t WHERE f(x) ORDER BY id"));
        assertEquals("1,1;1,2;2,1;2,2;",
                     rows("SELECT a.id, b.id FROM t a JOIN t b ON (a.x, b.x) IN"
                          + " (VALUES (1, 1), (1, 2), (2, 1), (2, 2)) WHERE"
                          + " a.id < 3 AND b.id < 3 ORDER BY 1, 2"));
        assertEquals("1,2;2,null;",
                     rows("SELECT a.id, b.id FROM t a LEFT JOIN t b ON a.x + 1"
                          + " = b.x AND a.x IN (VALUES (1), (3)) WHERE a.id < 3"
                          + " ORDER BY 1, 2"));
        assertEquals("2;", rows("SELECT g FROM t GROUP BY g HAVING MAX(x) IN"
                                + " (VALUES (3), (4))"));
        assertEquals(5, st.executeUpdate("UPDATE t SET x = x + 1 WHERE x <> ALL"
                                         + " (VALUES (4), (5))"));
        assertEquals("1;2;3;6;8;",
                     rows("SELECT id FROM h WHERE id IN (VALUES (1), (2), (3),"
                          + " (6), (8)) UNION SELECT id FROM t WHERE x = 3"
                          + " ORDER BY id"));
        assertEquals(3, st.executeUpdate("DELETE FROM t WHERE x = ANY"
                                         + " (VALUES (4), (5))"));
        assertEquals(1, st.executeUpdate(
            "MERGE INTO t USING (VALUES (1, 2)) s(a, b) ON t.id = a AND x IN"
            + " (VALUES (2), (3)) WHEN MATCHED THEN UPDATE SET g = b"));
        assertEquals("1,2,2;2,3,1;5,null,2;6,2,null;7,null,null;",
                     rows("SELECT * FROM t ORDER BY id"));
    }
}
