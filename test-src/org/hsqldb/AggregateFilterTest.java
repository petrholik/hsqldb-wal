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
import java.sql.Types;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The result of an aggregate function with a FILTER is the same as that of the
 * function for the rows that satisfy the condition.
 */
@ForSubject(ExpressionAggregate.class)
public class AggregateFilterTest extends TestCase {

    private static final String[] functions = {
        "COUNT(*)", "COUNT(x)", "COUNT(DISTINCT x)", "SUM(x)", "MIN(id)",
        "MAX(id)", "AVG(x)", "EVERY(b)", "SOME(b)", "STDDEV_POP(x)",
        "VAR_SAMP(x)", "MEDIAN(x)", "ARRAY_AGG(id ORDER BY id DESC)",
        "GROUP_CONCAT(id ORDER BY id SEPARATOR '-')",
        "LISTAGG(id, ',') WITHIN GROUP (ORDER BY id)", "total(x)",
        "SUM(x * (SELECT MAX(i) FROM f))",
        "MAX(CASE WHEN x IN (SELECT i FROM f) THEN x END)"
    };
    private static final String[] conditions = {
        "x > 1", "b", "NOT b", "b IS NOT TRUE", "x IS NULL", "x IN (1, 3)",
        "x IN (1, NULL)", "x NOT IN (2, 3)", "x IN (SELECT i FROM f)",
        "x NOT IN (SELECT i FROM f)", "x = (SELECT MAX(i) FROM f)",
        "x < ANY (SELECT i FROM f)", "x >= ALL (SELECT i FROM f)",
        "EXISTS (SELECT 1 FROM f WHERE i = x)",
        "NOT EXISTS (SELECT 1 FROM f WHERE i = x OR i = g)",
        "EXISTS (SELECT 1 FROM f WHERE i > 2)",
        "(x, g) IN ((1, 1), (3, 2))", "3 IN (x, g)", "x BETWEEN g AND 3",
        "id IN (1, 3, 5) AND b", "id = 4", "id > 90", "TRUE", "FALSE",
        "CASE WHEN x IN (1, 2) THEN g = 1 ELSE b END", "odd(x)"
    };

    // the rows have the columns id, x, b, g
    private static final String[] sources = {
        "t", "v", "w", "(SELECT * FROM t)", "(SELECT * FROM v WHERE id < 7)",
        "(SELECT DISTINCT id, x, b, g FROM t)", "t LEFT JOIN f ON x = i",
        "(SELECT g AS id, id AS x, b, x AS g FROM t)", "t NATURAL JOIN v",
        "(SELECT id, x, b, g FROM t UNION SELECT id + 10, x, NOT b, g FROM t)"
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:aggregatefiltertest",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE f(i INT)");
        st.execute("INSERT INTO f VALUES (1), (3)");
        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, b BOOLEAN,"
                   + " g INT)");
        st.execute("CREATE INDEX ix ON t(x)");
        st.execute("INSERT INTO t VALUES (1, 1, TRUE, 1), (2, 2, FALSE, 1),"
                   + " (3, 3, NULL, 2), (4, 4, TRUE, 2), (5, NULL, FALSE, 2),"
                   + " (6, 1, NULL, 2), (7, 3, TRUE, 3), (8, 1, FALSE, NULL)");
        st.execute("CREATE TABLE s(b INT, g BOOLEAN, id INT, x INT)");
        st.execute("INSERT INTO s SELECT x, b, g, id FROM t");
        st.execute("CREATE VIEW v(x, b, g, id) AS SELECT * FROM s");
        st.execute("CREATE VIEW w(b, x, id, g) AS SELECT x < 3, id - 3, id + x,"
                   + " (SELECT MAX(i) FROM f WHERE i <= x) FROM t WHERE id > 1");
        st.execute("CREATE FUNCTION odd(n INT) RETURNS BOOLEAN"
                   + " RETURN n IN (1, 3, 5, 7)");
        st.execute("CREATE AGGREGATE FUNCTION total(IN val INT, IN flag"
                   + " BOOLEAN, INOUT total INT, INOUT cnt INT) RETURNS INT"
                   + " CONTAINS SQL BEGIN ATOMIC IF flag THEN RETURN total;"
                   + " ELSE SET total = COALESCE(total, 0) + COALESCE(val, 0);"
                   + " RETURN NULL; END IF; END");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private static String rows(ResultSet rs) throws SQLException {

        StringBuilder sb    = new StringBuilder();
        int           count = rs.getMetaData().getColumnCount();

        while (rs.next()) {
            sb.append('(');

            for (int i = 1; i <= count; i++) {
                String value = rs.getString(i);

                // the last digits depend on the order of the rows
                if (rs.getMetaData().getColumnType(i) == Types.DOUBLE
                        && value != null) {
                    value = String.format("%.9f", rs.getDouble(i));
                }

                sb.append(value).append(i == count
                                        ? ")"
                                        : ", ");
            }
        }

        rs.close();

        return sb.toString();
    }

    private String rows(String sql) throws SQLException {
        try {
            return rows(st.executeQuery(sql));
        } catch (SQLException e) {
            throw new SQLException(sql, e);
        }
    }

    private static String source(String source) {
        return source.startsWith("(")
               ? source + " t"
               : source;
    }

    public void testFunctions() throws Exception {

        int notEmpty = 0;

        for (String table : sources) {
            String source = source(table);

            for (String condition : conditions) {
                StringBuilder filtered = new StringBuilder();
                StringBuilder expected = new StringBuilder();

                for (String function : functions) {
                    String sql = "SELECT " + function + " FILTER (WHERE "
                                 + condition + ") FROM " + source;
                    String one = rows("SELECT " + function + " FROM " + source
                                      + " WHERE " + condition);

                    assertEquals(sql, one, rows(sql));

                    if (!one.equals("(null)") && !one.equals("(0)")) {
                        notEmpty++;
                    }

                    filtered.append(filtered.length() == 0
                                    ? ""
                                    : ", ").append(function).append(
                                        " FILTER (WHERE ").append(
                                        condition).append(')');
                    expected.append(expected.length() == 0
                                    ? ""
                                    : ", ").append(function);
                }

                // all of them in one query
                assertEquals(source + " " + condition,
                             rows("SELECT " + expected + " FROM " + source
                                  + " WHERE " + condition),
                             rows("SELECT " + filtered + " FROM " + source));
            }
        }

        assertTrue(String.valueOf(notEmpty), notEmpty > 2500);
    }

    /** different conditions in one query, for each group */
    public void testGroups() throws Exception {

        for (String table : sources) {
            String source = source(table);
            String groups = rows("SELECT g FROM " + source
                                 + " GROUP BY g ORDER BY g");

            for (int i = 0; i < conditions.length; i++) {
                String a   = conditions[i];
                String b   = conditions[(i + 5) % conditions.length];
                String sql = "SELECT g, COUNT(*) FILTER (WHERE " + a
                             + "), COUNT(*) FILTER (WHERE " + b
                             + "), COUNT(*), SUM(x) FILTER (WHERE " + a
                             + ") FROM " + source + " GROUP BY g ORDER BY g";
                StringBuilder expected = new StringBuilder();

                for (String g : groups.substring(1, groups.length() - 1).split(
                        "\\)\\(")) {
                    String group = g.equals("null")
                                   ? "g IS NULL"
                                   : "g = " + g;

                    expected.append('(').append(g);

                    for (String part : new String[]{
                            "COUNT(*) FROM " + source + " WHERE " + a + " AND ",
                            "COUNT(*) FROM " + source + " WHERE " + b + " AND ",
                            "COUNT(*) FROM " + source + " WHERE ",
                            "SUM(x) FROM " + source + " WHERE " + a
                            + " AND " }) {
                        part = part.replace("WHERE " + a, "WHERE (" + a + ")");
                        part = part.replace("WHERE " + b, "WHERE (" + b + ")");

                        String value = rows("SELECT " + part + group);

                        expected.append(", ").append(value, 1,
                                                     value.length() - 1);
                    }

                    expected.append(')');
                }

                assertEquals(sql, expected.toString(), rows(sql));

                // in HAVING, in ORDER BY and in an expression
                assertEquals(sql,
                             rows("SELECT g FROM (" + sql.replace(
                                 " ORDER BY g", "") + ") q(g, a, b, c, s)"
                                 + " WHERE a > b OR a > 1 ORDER BY a * 10 - c,"
                                 + " g"),
                             rows("SELECT g FROM " + source + " GROUP BY g"
                                  + " HAVING COUNT(*) FILTER (WHERE " + a
                                  + ") > COUNT(*) FILTER (WHERE " + b
                                  + ") OR COUNT(*) FILTER (WHERE " + a
                                  + ") > 1 ORDER BY COUNT(*) FILTER (WHERE "
                                  + a + ") * 10 - COUNT(*), g"));
            }
        }
    }

    /** in a subquery with a reference to the row of the statement */
    public void testSubqueries() throws Exception {

        String[] correlated = {
            "t.x > i", "t.x = i", "t.x IN (i, 2)", "i IN (t.x, t.g)",
            "EXISTS (SELECT 1 FROM f q WHERE q.i = t.x AND q.i = f.i)",
            "t.x = (SELECT MAX(q.i) FROM f q WHERE q.i <= f.i)"
        };

        for (String condition : correlated) {
            for (String source : new String[]{ "t", "v t", "w t" }) {
                assertEquals(
                    condition,
                    rows("SELECT i, (SELECT COUNT(*) FROM " + source + " WHERE "
                         + condition + "), (SELECT SUM(id) FROM " + source
                         + " WHERE " + condition + ") FROM f ORDER BY i"),
                    rows("SELECT i, (SELECT COUNT(*) FILTER (WHERE " + condition
                         + ") FROM " + source
                         + "), (SELECT SUM(id) FILTER (WHERE " + condition
                         + ") FROM " + source + ") FROM f ORDER BY i"));
                assertEquals(
                    condition,
                    rows("SELECT i FROM f WHERE (SELECT COUNT(*) FROM " + source
                         + " WHERE " + condition + ") > 1 ORDER BY i"),
                    rows("SELECT i FROM f WHERE (SELECT COUNT(*) FILTER (WHERE "
                         + condition + ") FROM " + source
                         + ") > 1 ORDER BY i"));
            }
        }
    }

    public void testParameters() throws Exception {

        String sql = "SELECT COUNT(*) FILTER (WHERE x = ?), COUNT(*) FILTER"
                     + " (WHERE x IN (?, 2)), COUNT(*) FILTER (WHERE ?) FROM t";

        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < 6; i++) {
                ps.setInt(1, i);
                ps.setInt(2, i);
                ps.setBoolean(3, i % 2 == 0);
                assertEquals(
                    rows("SELECT (SELECT COUNT(*) FROM t WHERE x = " + i
                         + "), (SELECT COUNT(*) FROM t WHERE x IN (" + i
                         + ", 2)), " + (i % 2 == 0
                                        ? 8
                                        : 0) + " FROM t WHERE id = 1"),
                    rows(ps.executeQuery()));
            }
        }
    }

    /** the text of a view and of a routine, and the columns of a table */
    public void testStored() throws Exception {

        st.execute("CREATE VIEW sums AS SELECT g, COUNT(*) FILTER (WHERE x IN"
                   + " (SELECT i FROM f)) AS c, SUM(x) FILTER (WHERE b) AS s"
                   + " FROM t GROUP BY g");
        st.execute("CREATE FUNCTION c(n INT) RETURNS INT READS SQL DATA RETURN"
                   + " (SELECT COUNT(*) FILTER (WHERE x IN (n, 1)) FROM t)");

        String expected = rows("SELECT * FROM sums ORDER BY g");

        assertEquals("(null, 1, null)(1, 1, 1)(2, 2, 4)(3, 1, 3)", expected);
        assertEquals("(5)", rows("CALL c(3)"));
        st.execute("ALTER TABLE t ADD COLUMN added INT BEFORE x");
        assertEquals(expected, rows("SELECT * FROM sums ORDER BY g"));
        assertEquals("(5)", rows("CALL c(3)"));

        for (String column : new String[]{ "b", "x" }) {
            try {
                st.execute("ALTER TABLE t DROP COLUMN " + column);
                fail(column);
            } catch (SQLException e) {
                assertEquals("42536", e.getSQLState());
            }
        }
    }

    public void testErrors() throws Exception {

        String[][] errors = {
            { "x", "42568" }, { "NULL", "42568" }, { "'a'", "42568" },
            { "zz > 1", "42501" }, { "(SELECT MAX(i) FROM f)", "42568" },
            { "x IN (SELECT i, i FROM f)", "42564" }
        };

        for (String function : new String[]{ "COUNT(*)", "ARRAY_AGG(id)",
                                             "total(x)" }) {
            for (String[] error : errors) {
                try {
                    st.executeQuery("SELECT " + function + " FILTER (WHERE "
                                    + error[0] + ") FROM t");
                    fail(function + error[0]);
                } catch (SQLException e) {
                    assertEquals(function + error[0], error[1],
                                 e.getSQLState());
                }
            }
        }
    }
}
