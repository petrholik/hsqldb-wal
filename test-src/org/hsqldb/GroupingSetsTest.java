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

import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * ROLLUP, CUBE and GROUPING SETS return the same rows as a query for each of
 * the grouping sets.
 */
@ForSubject(QuerySpecification.class)
public class GroupingSetsTest extends TestCase {

    /** specification and the columns of each of its sets */
    static final String[][] specifications = {
        { "ROLLUP(a, b)", "ab", "a", "" },
        { "ROLLUP(a, b, c)", "abc", "ab", "a", "" },
        { "CUBE(a, b)", "ab", "a", "b", "" },
        { "ROLLUP((a, b), c)", "abc", "ab", "" },
        { "CUBE(a, (b, c))", "abc", "a", "bc", "" },
        { "GROUPING SETS((a, b), a, ())", "ab", "a", "" },
        { "GROUPING SETS(a, b, c)", "a", "b", "c" },
        { "GROUPING SETS(a, a, ())", "a", "a", "" },
        { "a, ROLLUP(b, c)", "abc", "ab", "a" },
        { "ROLLUP(a), CUBE(b)", "ab", "a", "b", "" },
        { "GROUPING SETS(ROLLUP(a, b), c)", "ab", "a", "", "c" },
        { "DISTINCT GROUPING SETS(a, a, (), ())", "a", "" },
        { "a, b", "ab" }, { "(a, b), c", "abc" }, { "a, ()", "a" },
        { "ROLLUP((a, b))", "ab", "" }, { "CUBE((a, b, c))", "abc", "" },
        { "a, ROLLUP((b, c))", "abc", "a" }, { "ROLLUP((a))", "a", "" },
        { "GROUPING SETS(CUBE((a, b)), ROLLUP(c))", "ab", "", "c", "" },
        { "()", "" }, { "GROUPING SETS((), ())", "", "" },
        { "GROUPING SETS((), a, (), b)", "", "a", "", "b" }
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:groupingsets",
                "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t(a INT, b INT, c VARCHAR(5), i INT, l BIGINT,"
                   + " d DECIMAL(8,2), r DOUBLE, s VARCHAR(5), dt DATE, iv"
                   + " INTERVAL DAY TO SECOND(2), bo BOOLEAN)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
    }

    private List<String> query(String sql) throws SQLException {

        List<String> list = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                StringBuilder sb = new StringBuilder();

                for (int i = 1; i <= count; i++) {
                    Object value = rs.getObject(i);

                    if (value instanceof Array) {
                        String[] array = Arrays.toString(
                            (Object[]) ((Array) value).getArray()).split(
                            "[^0-9a-z]+");

                        Arrays.sort(array);

                        value = Arrays.toString(array);
                    } else if (value instanceof Double) {
                        value = String.format("%.6e", value);
                    } else {
                        value = rs.getString(i);
                    }

                    sb.append(i == 1
                              ? ""
                              : ",").append(value);
                }

                list.add(sb.toString());
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return list;
    }

    private void assertQuery(String sql, String... rows) throws SQLException {
        assertEquals(sql, Arrays.asList(rows).toString(),
                     query(sql).toString());
    }

    /** the table with random values, a part of them NULL */
    private void fill(int rows) throws SQLException {

        Random random = new Random(rows);

        st.execute("DELETE FROM t");

        for (int i = 0; i < rows; i++) {
            String[] values = {
                "" + random.nextInt(3), "" + random.nextInt(3),
                "'c" + random.nextInt(2) + "'", "" + random.nextInt(9),
                random.nextInt(9) + "00000000000", random.nextInt(99) + ".25",
                random.nextInt(9) + ".5E0", "'s" + random.nextInt(4) + "'",
                "DATE '20" + (10 + random.nextInt(80)) + "-05-03'",
                "INTERVAL '" + random.nextInt(9) + " 1:02:03.5' DAY TO SECOND",
                random.nextBoolean()
                ? "TRUE"
                : "FALSE"
            };

            for (int j = 0; j < values.length; j++) {
                if (random.nextInt(4) == 0) {
                    values[j] = "NULL";
                }
            }

            st.execute("INSERT INTO t VALUES (" + String.join(", ", values)
                       + ")");
        }
    }

    /** replaces GROUPING(a, b) with its value for a set of columns */
    private static String replaceGrouping(String expressions, String set) {

        for (int start; (start = expressions.indexOf("GROUPING(")) != -1; ) {
            int end   = expressions.indexOf(')', start);
            int value = 0;

            for (String column : expressions.substring(start + 9,
                    end).split(", ")) {
                value = value * 2 + (set.contains(column)
                                     ? 0
                                     : 1);
            }

            expressions = expressions.substring(0, start) + value
                          + expressions.substring(end + 1);
        }

        return expressions;
    }

    /**
     * Compares the rows with those of a query for each set. The expressions
     * may have HAVING at the end.
     */
    private void assertSameAsGroups(String[] specification, String expressions,
                                    String where) throws SQLException {

        String columns = "";

        for (String column : new String[]{ "a", "b", "c" }) {
            for (int i = 1; i < specification.length; i++) {
                if (specification[i].contains(column)) {
                    columns += column + ", ";
                    break;
                }
            }
        }

        int    index  = expressions.indexOf(" HAVING");
        String having = index == -1
                        ? ""
                        : expressions.substring(index);

        if (index != -1) {
            expressions = expressions.substring(0, index);
        }

        String       sql    = "SELECT " + columns + expressions + " FROM t"
                              + where + " GROUP BY " + specification[0]
                              + having;
        List<String> actual   = query(sql);
        List<String> expected = new ArrayList<>();

        for (int i = 1; i < specification.length; i++) {
            StringBuilder select  = new StringBuilder("SELECT ");
            StringBuilder groupBy = new StringBuilder();

            for (String column : columns.split(", ")) {
                if (column.isEmpty()) {
                    continue;
                }

                if (specification[i].contains(column)) {
                    select.append(column).append(", ");
                    groupBy.append(groupBy.length() == 0
                                   ? " GROUP BY "
                                   : ", ").append(column);
                } else {
                    select.append("CAST(NULL AS INT), ");
                }
            }

            expected.addAll(query(select
                                  + replaceGrouping(expressions,
                                      specification[i]) + " FROM t" + where
                                          + groupBy
                                          + replaceGrouping(having,
                                              specification[i])));
        }

        Collections.sort(actual);
        Collections.sort(expected);
        assertEquals(sql, expected.toString(), actual.toString());
    }

    private void assertSameAsGroups(String expressions) throws SQLException {

        for (String[] specification : specifications) {
            for (String where : new String[]{ "", " WHERE i > 3",
                                              " WHERE FALSE" }) {
                assertSameAsGroups(specification, expressions, where);
            }
        }
    }

    /** groups with NULL values only and groups without rows for FILTER */
    public void testAggregates() throws Exception {

        for (int rows : new int[]{ 40, 7, 1, 0 }) {
            fill(rows);
            assertSameAsGroups("COUNT(*), COUNT(i), COUNT(DISTINCT s)");
            assertSameAsGroups("SUM(i), AVG(i), MIN(i), MAX(i)");
            assertSameAsGroups("SUM(l), AVG(l), MIN(l), MAX(l)");
            assertSameAsGroups("SUM(d), AVG(d), MIN(d), MAX(d)");
            assertSameAsGroups("SUM(r), AVG(r), MIN(r), MAX(r)");
            assertSameAsGroups("AVG(dt), MIN(dt), MAX(dt), MIN(s), MAX(s)");
            assertSameAsGroups("SUM(iv), AVG(iv), MIN(iv), MAX(iv)");
            assertSameAsGroups("EVERY(bo), SOME(bo), ANY_VALUE(1)");
            assertSameAsGroups("SUM(DISTINCT i), AVG(DISTINCT d)");
            assertSameAsGroups("VAR_POP(i), VAR_SAMP(d), STDDEV_POP(r),"
                               + " STDDEV_SAMP(l), VARIANCE(i), STDDEV(i)");
            assertSameAsGroups("ARRAY_AGG(i), MEDIAN(i), MEDIAN(d)");
            assertSameAsGroups("GROUP_CONCAT(s ORDER BY s),"
                               + " GROUP_CONCAT(DISTINCT s ORDER BY s)");
            assertSameAsGroups("SUM(i) + COUNT(*), CASE WHEN SUM(d) > 100"
                               + " THEN MAX(s) ELSE 'x' END");
        }
    }

    public void testFilter() throws Exception {

        for (int rows : new int[]{ 40, 7, 0 }) {
            fill(rows);

            for (String filter : new String[]{ "i > 3", "b = 1", "c IS NULL",
                                               "FALSE" }) {
                filter = " FILTER (WHERE " + filter + ")";

                assertSameAsGroups("COUNT(*)" + filter + ", SUM(i)" + filter
                                   + ", SUM(d)" + filter + ", AVG(d)"
                                   + filter);
                assertSameAsGroups("COUNT(*), ARRAY_AGG(i)" + filter
                                   + ", MEDIAN(i)" + filter
                                   + ", GROUP_CONCAT(s ORDER BY s)" + filter);
                assertSameAsGroups("MIN(s)" + filter + ", EVERY(bo)" + filter
                                   + ", VAR_POP(i)" + filter
                                   + ", COUNT(DISTINCT i)" + filter);
            }
        }
    }

    /** a function defined by the user is called for the rows of each set */
    public void testUserAggregate() throws Exception {

        // the sum, or -1 without rows, and the number of rows as a fraction
        st.execute("CREATE AGGREGATE FUNCTION total(IN val INT, IN flag"
                   + " BOOLEAN, INOUT total DECIMAL(12,3), INOUT cnt INT)"
                   + " RETURNS DECIMAL(12,3) CONTAINS SQL BEGIN ATOMIC IF flag"
                   + " THEN IF val IS NOT NULL THEN SIGNAL SQLSTATE '45000';"
                   + " END IF; RETURN COALESCE(total, -1) + COALESCE(cnt, 0) *"
                   + " 0.001; ELSE SET cnt = COALESCE(cnt, 0) + 1; SET total ="
                   + " COALESCE(total, 0) + COALESCE(val, 0); RETURN NULL; END"
                   + " IF; END");
        st.execute("CREATE AGGREGATE FUNCTION longest(IN val VARCHAR(9), IN"
                   + " flag BOOLEAN, INOUT s VARCHAR(9), INOUT cnt INT) RETURNS"
                   + " VARCHAR(9) CONTAINS SQL BEGIN ATOMIC IF flag THEN RETURN"
                   + " s; ELSE SET s = GREATEST(COALESCE(s, val),"
                   + " COALESCE(val, s)); RETURN NULL; END IF; END");

        for (int rows : new int[]{ 40, 7, 1, 0 }) {
            fill(rows);
            assertSameAsGroups("total(i)");
            assertSameAsGroups("total(i), total(b), longest(s), COUNT(*)");
            assertSameAsGroups("total(i + a) * 2, SUM(i), longest(c || s)");
            assertSameAsGroups("total(i) FILTER (WHERE b = 1), longest(s)"
                               + " FILTER (WHERE FALSE)");

            for (String[] specification : specifications) {
                assertSameAsGroups(specification,
                                   "COUNT(*) HAVING total(i) > 5", "");
                assertSameAsGroups(specification,
                                   "total(i) HAVING longest(s) = 's3'", "");
            }
        }

        st.execute("DELETE FROM t");
        st.execute("INSERT INTO t(a, i) VALUES (1, 1), (1, 2), (2, 5), (NULL,"
                   + " 9)");
        assertQuery("SELECT a FROM t GROUP BY ROLLUP(a) ORDER BY total(i)",
                    "1", "2", "null", "null");
        assertQuery("SELECT total(i) AS x FROM t GROUP BY ROLLUP(a) ORDER BY x"
                    + " DESC", "17.004", "9.001", "5.001", "3.002");
        assertQuery("SELECT total(i) FROM t GROUP BY ()", "17.004");
        assertQuery("SELECT total(i) FROM t", "17.004");

        // an error in the function
        st.execute("CREATE AGGREGATE FUNCTION wrong(IN val INT, IN flag"
                   + " BOOLEAN, INOUT total INT, INOUT cnt INT) RETURNS INT"
                   + " CONTAINS SQL BEGIN ATOMIC IF val = 5 THEN SIGNAL SQLSTATE"
                   + " '45001'; END IF; RETURN 1; END");

        for (String groupBy : new String[]{ "", " GROUP BY a", " GROUP BY ()",
                                            " GROUP BY ROLLUP(a)" }) {
            try {
                query("SELECT wrong(i) FROM t" + groupBy);
                fail(groupBy);
            } catch (SQLException e) {
                assertEquals("45001", e.getSQLState());
            }

            assertEquals(1, new java.util.HashSet<>(query(
                "SELECT wrong(i) FROM t WHERE i < 5" + groupBy)).size());
        }
    }

    /** an expression beside ROLLUP or in parentheses was always NULL */
    public void testExpressions() throws Exception {

        fill(20);

        // the table with the values of the expressions as columns
        String[][] expressions = {
            { "a + 1", "b" }, { "b", "a * 2 + b" }, { "ABS(a)", "b" },
            { "COALESCE(a, 7)", "UPPER(c)" }, { "a + b", "b + a" },
            { "CASE WHEN a = 1 THEN b ELSE 5 END", "CAST(b AS BIGINT)" },
            { "a || c", "SUBSTRING(c FROM 2)" }, { "-a", "(a + 1) * 2" },
            { "GREATEST(a, b)", "EXTRACT(YEAR FROM dt)" }
        };
        String[] sets = {
            "x, ROLLUP(y)", "ROLLUP(x), y", "ROLLUP((x, y))",
            "ROLLUP((x, y), i)", "CUBE(x, y)", "CUBE((x, i), y)",
            "GROUPING SETS((x, y), y)", "GROUPING SETS((x, y), x, ())",
            "GROUPING SETS(x, y)", "GROUPING SETS(x, ROLLUP(y))",
            "(x, y), ()", "x, y", "ROLLUP(x), CUBE(y)", "ROLLUP(x, y)"
        };

        for (String[] expression : expressions) {
            for (String set : sets) {
                String sql = "SELECT x, y, COUNT(*), SUM(i), GROUPING(x),"
                             + " GROUPING(y, x) + COUNT(i) FROM ";
                String actualSql = (sql + "t GROUP BY " + set).replaceAll(
                    "\\bx\\b", "\u0001").replaceAll(
                    "\\by\\b", "\u0002").replace(
                    "\u0001", expression[0]).replace("\u0002", expression[1]);
                List<String> actual   = query(actualSql);
                List<String> expected = query(sql + "(SELECT t.*, "
                                              + expression[0] + " AS x, "
                                              + expression[1]
                                              + " AS y FROM t) z GROUP BY "
                                              + set);

                Collections.sort(actual);
                Collections.sort(expected);
                assertEquals(actualSql, expected.toString(),
                             actual.toString());
            }
        }

        st.execute("DELETE FROM t");
        st.execute("INSERT INTO t(a, b) VALUES (1, 1), (2, 1), (NULL, 2)");
        assertQuery("SELECT a + 1, b, COUNT(*) FROM t GROUP BY a + 1,"
                    + " ROLLUP(b) ORDER BY 1, 2", "null,null,1", "null,2,1",
                        "2,null,1", "2,1,1", "3,null,1", "3,1,1");
        assertQuery("SELECT 5, a, COUNT(*) FROM t GROUP BY 5, ROLLUP(a) ORDER"
                    + " BY 2, 3", "5,null,1", "5,null,3", "5,1,1", "5,2,1");
        assertQuery("SELECT GROUPING(a + 1), GROUPING((a + 1, b)), GROUPING("
                    + "b, a + 1) FROM t GROUP BY GROUPING SETS(a + 1, b)"
                    + " ORDER BY 1, 2, 3", "0,1,2", "0,1,2", "0,1,2",
                        "1,2,1", "1,2,1");
    }

    /** ROLLUP and CUBE of one alias was a simple GROUP BY */
    public void testAliases() throws Exception {

        st.execute("INSERT INTO t(a, b) VALUES (1, 1), (2, 1), (NULL, 2)");

        String[][] queries = {
            { "SELECT a + 1 AS x, COUNT(*), GROUPING(a + 1) FROM t GROUP BY",
              "a + 1" },
            { "SELECT a AS x, COUNT(*), GROUPING(a) FROM t GROUP BY", "a" },
            { "SELECT a + 1 AS x FROM t GROUP BY", "a + 1" },
            { "SELECT a AS x, MAX(b) FROM t GROUP BY", "a" }
        };

        for (String[] query : queries) {
            String[] sets = {
                "", "ROLLUP(#)", "CUBE(#)", "ROLLUP((#))", "ROLLUP(#, b)",
                "CUBE(b, #)", "CUBE((#, b))", "GROUPING SETS(#, ())",
                "GROUPING SETS((#, b), #)", "GROUPING SETS(ROLLUP(#), b)",
                "b, ROLLUP(#)", "#, ROLLUP(b)"
            };

            for (String set : sets) {
                if (set.isEmpty()) {
                    set = "#";
                }

                String select = query[0].contains("GROUPING")
                                || set.equals("#")
                                ? query[0]
                                : query[0].replace(" FROM",
                                                   ", COUNT(b) + 1 FROM");
                List<String> expected = query(select + " "
                                              + set.replace("#", query[1]));
                List<String> actual   = query(select + " "
                                              + set.replace("#", "x"));

                Collections.sort(expected);
                Collections.sort(actual);
                assertEquals(select + set, expected.toString(),
                             actual.toString());
            }
        }

        assertQuery("SELECT a + 1 AS x, COUNT(*) FROM t GROUP BY ROLLUP(x)"
                    + " ORDER BY 1, 2", "null,1", "null,3", "2,1", "3,1");
        assertQuery("SELECT a AS x, b AS y, COUNT(*) FROM t GROUP BY"
                    + " CUBE((x, y)) ORDER BY 1, 2", "null,null,3",
                        "null,2,1", "1,1,1", "2,1,1");
    }

    /** other columns of the table with a key were always NULL */
    public void testKeyColumns() throws Exception {

        st.execute("CREATE TABLE k(id INT PRIMARY KEY, n INT, u INT NOT NULL"
                   + " UNIQUE)");
        st.execute("INSERT INTO k VALUES (1, 10, 5), (2, 20, 6)");

        assertQuery("SELECT id, n FROM k GROUP BY id ORDER BY 1", "1,10",
                    "2,20");
        assertQuery("SELECT u, n + 1 FROM k GROUP BY u ORDER BY 1", "5,11",
                    "6,21");
        assertQuery("SELECT id, n FROM k GROUP BY ROLLUP((id, n)) ORDER BY 1",
                    "null,null", "1,10", "2,20");
        assertQuery("SELECT id, MAX(n) FROM k GROUP BY ROLLUP(id) ORDER BY 1",
                    "null,20", "1,10", "2,20");
        assertQuery("SELECT k.id, k.n, b, COUNT(*) FROM k, t GROUP BY k.id, b");

        for (String sql : new String[]{
            "SELECT id, n FROM k GROUP BY ROLLUP(id)",
            "SELECT id, n FROM k GROUP BY CUBE(id)",
            "SELECT id, n + 1 FROM k GROUP BY GROUPING SETS(id, ())",
            "SELECT u, n FROM k GROUP BY GROUPING SETS(u)",
            "SELECT id, n, COUNT(*) FROM k GROUP BY ROLLUP(id)",
            "SELECT id, n FROM k GROUP BY id, ROLLUP(u)",
            "SELECT id, n, COUNT(*) FROM k GROUP BY ROLLUP(id) HAVING n = 1",
            "SELECT * FROM k GROUP BY ROLLUP(id)",
            "SELECT k.id, k.n, b, COUNT(*) FROM k, t GROUP BY k.id, ROLLUP(b)"
        }) {
            try {
                query(sql);
                fail(sql);
            } catch (SQLException e) {
                assertEquals(sql + e, "42574", e.getSQLState());
            }
        }
    }

    /** GROUPING had the value of the last set or of another query */
    public void testGrouping() throws Exception {

        for (int rows : new int[]{ 40, 7, 0 }) {
            fill(rows);

            for (String[] specification : specifications) {
                if (!specification[0].contains("b")) {
                    continue;
                }

                for (String expressions : new String[]{
                    "COUNT(*), GROUPING(a), GROUPING(b), GROUPING(b, a)",
                    "SUM(i) + GROUPING(a, b) * 1000",
                    "CASE WHEN GROUPING(a) = 1 THEN SUM(i) ELSE MAX(l) END",
                    "COUNT(*) HAVING GROUPING(a) = 1",
                    "COUNT(*) HAVING GROUPING(a, b) = 0",
                    "COUNT(*) HAVING GROUPING(b) = 1 AND COUNT(*) > 2",
                    "GROUPING(a) HAVING COUNT(*) > GROUPING(a, b) + 1",
                    "GROUPING(b), (SELECT COUNT(*) + 1 FROM t GROUP BY"
                    + " GROUPING SETS(())) HAVING GROUPING(b) = 0"
                }) {
                    assertSameAsGroups(specification, expressions, "");
                }
            }
        }
    }

    /** a query after or inside of a query with grouping sets */
    public void testGroupingInSubquery() throws Exception {

        st.execute("INSERT INTO t(a, b) VALUES (1, 1), (2, 1), (NULL, 2)");

        for (int i = 0; i < 2; i++) {
            assertQuery("SELECT GROUPING(a), a, COUNT(*) FROM t GROUP BY a"
                        + " ORDER BY a", "0,null,1", "0,1,1", "0,2,1");
            assertQuery("SELECT GROUPING(a) + COUNT(*) FROM t GROUP BY a",
                        "1", "1", "1");
            assertQuery("SELECT a, GROUPING(a) FROM t GROUP BY ROLLUP(a) ORDER"
                        + " BY 2, 1", "null,0", "1,0", "2,0", "null,1");
        }

        // the inner query has other sets
        assertQuery("SELECT a, GROUPING(a), (SELECT SUM(x) FROM (SELECT"
                    + " GROUPING(b) + 10 AS x FROM t GROUP BY ROLLUP(b)) y),"
                    + " COUNT(*) + GROUPING(a) FROM t GROUP BY ROLLUP(a) ORDER"
                    + " BY 2, 1", "null,0,31,1", "1,0,31,1", "2,0,31,1",
                                  "null,1,31,4");
        assertQuery("SELECT * FROM (SELECT a, GROUPING(a) AS g FROM t GROUP BY"
                    + " ROLLUP(a)) x JOIN (SELECT b, GROUPING(b) AS h FROM t"
                    + " GROUP BY CUBE(b)) y ON g = h AND g = 1",
                    "null,1,null,1");
        assertQuery("SELECT GROUPING(a) FROM t GROUP BY ROLLUP(a) HAVING"
                    + " GROUPING(a) = 1 UNION ALL SELECT GROUPING(b) + 5 FROM"
                    + " t GROUP BY b", "1", "5", "5");

        // names of the totals
        assertQuery("SELECT CASE WHEN GROUPING(a) = 1 THEN 'total' ELSE"
                    + " COALESCE(CAST(a AS VARCHAR(5)), 'none') END || ' ' ||"
                    + " COUNT(*) AS n FROM t GROUP BY ROLLUP(a) ORDER BY 1",
                    "1 1", "2 1", "none 1", "total 3");
    }

    /** sorts by each expression as by a column of a derived table */
    public void testOrderBy() throws Exception {

        for (int rows : new int[]{ 40, 7, 0 }) {
            fill(rows);

            for (String[] specification : specifications) {
                if (!specification[0].contains("a")
                        || !specification[0].contains("b")) {
                    continue;
                }

                for (String expression : new String[]{
                    "-a", "a + b", "COALESCE(a, 100)", "GROUPING(a)",
                    "GROUPING(a, b) * 10 - a", "a * 100 + SUM(i)", "SUM(i)",
                    "CASE WHEN a IS NULL THEN COUNT(*) ELSE -b END",
                    "CASE WHEN GROUPING(b) = 1 THEN 1 ELSE 0 END",
                    "(SELECT MIN(v) FROM (VALUES (1, 5), (2, 3)) x(k, v)"
                    + " WHERE k = a)"
                }) {
                    for (String order : new String[]{ "", " DESC",
                                                      " NULLS LAST" }) {
                        for (String count : new String[]{ "",
                                                          ", COUNT(*)" }) {
                            String select = "SELECT a, b, a + b" + count;
                            String from = " FROM t GROUP BY "
                                          + specification[0];
                            String rest = count.isEmpty()
                                          ? ", 1, 2, 3"
                                          : ", 1, 2, 3, 4";
                            String sql = select + from + " ORDER BY "
                                         + expression + order + rest;
                            List<String> expected = new ArrayList<>();

                            for (String row :
                                    query("SELECT * FROM (" + select + ", "
                                          + expression + " AS o" + from
                                          + ") x ORDER BY o" + order + rest)) {
                                expected.add(
                                    row.substring(0, row.lastIndexOf(',')));
                            }

                            assertEquals(sql, expected.toString(),
                                         query(sql).toString());
                        }
                    }
                }
            }
        }
    }

    /** ORDER BY a column of the select list that is an expression */
    public void testOrderByColumn() throws Exception {

        st.execute("INSERT INTO t(a, b) VALUES (1, 1), (2, 1), (NULL, 2)");

        for (String order : new String[]{ "1", "x", "a + 1",
                                          "x * 1", "0 + x" }) {
            assertQuery("SELECT a + 1 AS x FROM t GROUP BY ROLLUP(a) ORDER BY "
                        + order, "null", "null", "2", "3");
            assertQuery("SELECT a + 1 AS x FROM t GROUP BY ROLLUP(a) ORDER BY "
                        + order + " DESC NULLS LAST", "3", "2", "null",
                                                      "null");
            assertQuery("SELECT a + 1 AS x, COUNT(*) FROM t GROUP BY ROLLUP(a)"
                        + " ORDER BY " + order + ", 2", "null,1", "null,3",
                                                        "2,1", "3,1");
            assertQuery("SELECT a + 1 AS x FROM t GROUP BY ROLLUP(a + 1) ORDER"
                        + " BY " + order, "null", "null", "2", "3");
            assertQuery("SELECT DISTINCT a + 1 AS x FROM t GROUP BY ROLLUP(a)"
                        + " ORDER BY " + (order.length() == 1
                                          ? order
                                          : "x"), "null", "2", "3");
            assertQuery("SELECT a + 1 AS x FROM t GROUP BY ROLLUP(a) ORDER BY "
                        + order + " LIMIT 2 OFFSET 1", "null", "2");
        }

        assertQuery("SELECT a, b, a + b AS x FROM t GROUP BY CUBE(a, b) ORDER"
                    + " BY x DESC NULLS LAST, GROUPING(a, b), a, b", "2,1,3",
                        "1,1,2", "null,2,null", "null,null,null",
                        "1,null,null", "2,null,null", "null,1,null", "null,2,null",
                        "null,null,null");
        assertQuery("SELECT GROUPING(a) AS g, a FROM t GROUP BY ROLLUP(a)"
                    + " ORDER BY g DESC, a DESC NULLS LAST", "1,null", "0,2",
                        "0,1", "0,null");
        assertQuery("SELECT a FROM t GROUP BY ROLLUP(a) ORDER BY GROUPING(a)"
                    + " DESC, a LIMIT 2", "null", "null");
        assertQuery("SELECT a FROM t GROUP BY ROLLUP(a) UNION ALL SELECT 5"
                    + " FROM t GROUP BY ROLLUP(b) ORDER BY 1 DESC NULLS LAST",
                        "5", "5", "5", "2", "1", "null", "null");
        assertQuery("SELECT x FROM (SELECT a + 1 AS x FROM t GROUP BY"
                    + " ROLLUP(a) ORDER BY -a NULLS LAST LIMIT 2) y ORDER BY"
                    + " x", "2", "3");
    }

    /** the row of the total had the value of the expression for NULL */
    public void testGroupExpression() throws Exception {

        st.execute("INSERT INTO t(a, b) VALUES (1, 1), (2, 1), (NULL, 2)");

        assertQuery("SELECT COALESCE(a, -1), COUNT(*), GROUPING(a) FROM t"
                    + " GROUP BY ROLLUP(a) ORDER BY 3, 1", "-1,1,0", "1,1,0",
                        "2,1,0", "-1,3,1");
        assertQuery("SELECT COALESCE(a, -1) AS x, COUNT(*) FROM t GROUP BY"
                    + " ROLLUP(COALESCE(a, -1)) ORDER BY 1, 2", "null,3",
                        "-1,1", "1,1", "2,1");
        assertQuery("SELECT COUNT(*) FROM t GROUP BY ROLLUP(COALESCE(a, -1))"
                    + " HAVING COALESCE(a, -1) IS NULL", "3");
        assertQuery("SELECT COUNT(*) FROM t GROUP BY ROLLUP(COALESCE(a, -1))"
                    + " HAVING COALESCE(a, -1) = -1", "1");
        assertQuery("SELECT 'x' || b, b + 1 FROM t GROUP BY GROUPING SETS("
                    + "'x' || b, b + 1, ()) ORDER BY 1, 2", "null,null",
                        "null,2", "null,3", "x1,null", "x2,null");
    }

    /** GROUP BY () is one group, also when the table is empty */
    public void testEmptySet() throws Exception {

        for (int rows : new int[]{ 3, 0 }) {
            fill(rows);

            for (String where : new String[]{ "", " WHERE FALSE",
                                              " WHERE 1 = 1" }) {
                String count = where.equals(" WHERE FALSE")
                               ? "0"
                               : "" + rows;

                for (String groupBy : new String[]{
                    "()", "(), ()", "GROUPING SETS(())",
                    "DISTINCT GROUPING SETS((), ())"
                }) {
                    String from = " FROM t" + where + " GROUP BY " + groupBy;

                    assertQuery("SELECT 1" + from, "1");
                    assertQuery("SELECT DISTINCT 1" + from, "1");
                    assertQuery("SELECT 1" + from + " ORDER BY 1 LIMIT 1",
                                "1");
                    assertQuery("SELECT 1" + from + " OFFSET 1");
                    assertQuery("SELECT 1" + from + " HAVING FALSE");
                    assertQuery("SELECT 1" + from + " HAVING COUNT(*) = "
                                + count, "1");
                    assertQuery("SELECT COUNT(*)" + from, count);
                    assertQuery("SELECT COUNT(*) + 1, 'x'" + from,
                                (Integer.parseInt(count) + 1) + ",x");
                    assertQuery("SELECT COUNT(*)" + from
                                + " HAVING COUNT(*) > 5");
                    assertQuery("SELECT x FROM (SELECT 1 AS x" + from
                                + ") y WHERE x = 1", "1");
                    assertQuery("SELECT x FROM (SELECT 1 AS x" + from
                                + ") y WHERE x = 2");
                    assertQuery("SELECT COUNT(*) FROM (SELECT 1 AS x" + from
                                + ") y", "1");
                    assertQuery("SELECT (SELECT 5" + from
                                + ") FROM (VALUES (1), (2)) y", "5", "5");
                    assertQuery("SELECT 1 FROM (VALUES (1)) y WHERE EXISTS"
                                + " (SELECT 1" + from + ")", "1");
                    assertQuery("SELECT 1" + from + " UNION ALL SELECT 1"
                                + from, "1", "1");
                }

                String from = " FROM t" + where
                              + " GROUP BY GROUPING SETS((), ())";

                assertQuery("SELECT 1" + from, "1", "1");
                assertQuery("SELECT DISTINCT 1" + from, "1");
                assertQuery("SELECT COUNT(*)" + from, count, count);
                assertQuery("SELECT COUNT(i) - COUNT(i)" + from, "0", "0");
                assertQuery("SELECT COUNT(*)" + from + " LIMIT 1", count);
                assertQuery("SELECT COUNT(*)" + from + " HAVING COUNT(*) = "
                            + count, count, count);
            }
        }
    }

    /** a column cannot be used without the group */
    public void testEmptySetRefused() throws Exception {

        st.execute("CREATE TABLE k(id INT PRIMARY KEY, n INT)");

        for (String sql : new String[]{
            "SELECT a FROM t GROUP BY ()", "SELECT id FROM k GROUP BY ()",
            "SELECT id, n FROM k GROUP BY ()",
            "SELECT COUNT(*), n FROM k GROUP BY GROUPING SETS((), ())",
            "SELECT 1 FROM t GROUP BY () ORDER BY a",
            "SELECT 1 FROM t GROUP BY () HAVING a = 1",
            "SELECT * FROM k GROUP BY ()",
            "SELECT GROUPING(a) FROM t GROUP BY ()"
        }) {
            try {
                query(sql);
                fail(sql);
            } catch (SQLException e) {
                assertTrue(sql + e, e.getSQLState().matches("4257[346]"));
            }
        }
    }

    /** GROUPING was zero for each row there */
    public void testGroupingRefused() throws Exception {

        for (String sql : new String[]{
            "SELECT GROUPING(a) FROM t",
            "SELECT a FROM t WHERE GROUPING(a) = 0",
            "SELECT a FROM t WHERE GROUPING(a) = 0 GROUP BY ROLLUP(a)",
            "SELECT x.a FROM t x JOIN t y ON GROUPING(x.a) = 0",
            "SELECT SUM(GROUPING(a)) FROM t GROUP BY ROLLUP(a)",
            "SELECT MAX(b) FILTER (WHERE GROUPING(a) = 0) FROM t GROUP BY"
            + " ROLLUP(a)",
            "SELECT ARRAY_AGG(GROUPING(a)) FROM t GROUP BY a",
            "SELECT GROUPING(b) FROM t GROUP BY ROLLUP(a)",
            "SELECT a FROM t ORDER BY GROUPING(a)"
        }) {
            try {
                query(sql);
                fail(sql);
            } catch (SQLException e) {
                assertTrue(sql + e, e.getSQLState().equals("42574")
                                    || e.getSQLState().equals("42581"));
            }
        }
    }

    public void testNullGroup() throws Exception {

        st.execute("INSERT INTO t(a, b, d) VALUES (1, 1, 1.50), (1, 2, NULL),"
                   + " (2, 1, NULL), (2, 2, NULL)");
        assertQuery("SELECT a, b, SUM(d) FROM t GROUP BY ROLLUP(a, b) ORDER BY"
                    + " a, b, 3", "null,null,1.50", "1,null,1.50", "1,1,1.50",
                                  "1,2,null", "2,null,null", "2,1,null",
                                  "2,2,null");
        assertQuery("SELECT a, SUM(d) FILTER (WHERE b = 1), COUNT(*) FILTER"
                    + " (WHERE b = 3) FROM t GROUP BY ROLLUP(a) ORDER BY a",
                    "null,1.50,0", "1,1.50,0", "2,null,0");
    }
}
