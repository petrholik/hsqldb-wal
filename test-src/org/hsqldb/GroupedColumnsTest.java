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

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

/**
 * Columns in the expressions of a query with GROUP BY or aggregates, also in
 * the subqueries of the expressions. A column that is not grouped has no value
 * for a group and is refused.
 */
@ForSubject(QuerySpecification.class)
public class GroupedColumnsTest extends TestCase {

    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:groupedcol",
                "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE k(id INT PRIMARY KEY, n INT, s VARCHAR(5), g"
                   + " INT)");
        st.execute("INSERT INTO k VALUES (1, 10, 'a', 1), (2, 20, 'b', 2), (3,"
                   + " NULL, NULL, 2), (4, 5, 'a', 1), (5, 6, 'c', NULL), (6,"
                   + " 7, 'b', NULL), (7, 1, 'ab', 7)");
        st.execute("CREATE TABLE d(kid INT, v INT, t VARCHAR(5))");
        st.execute("INSERT INTO d VALUES (1, 5, 'a'), (1, 6, 'b'), (2, 7, 'a'),"
                   + " (4, 8, 'c'), (4, NULL, 'a'), (4, 1, NULL)");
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
                    sb.append(i == 1
                              ? ""
                              : ",").append(rs.getString(i));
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
        assertEquals(sql, java.util.Arrays.asList(rows).toString(),
                     query(sql).toString());
    }

    private void assertSame(String expected, String sql) throws SQLException {

        List<String> expectedRows = query(expected);
        List<String> rows         = query(sql);

        if (!sql.contains(" ORDER BY s, g")) {
            Collections.sort(expectedRows);
            Collections.sort(rows);
        }

        assertEquals(sql, expectedRows.toString(), rows.toString());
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

    /** conditions with the columns s and g of the table k */
    static final String[] conditions = {
        "s = 'a'", "s LIKE 'a%'", "s LIKE 'a%' ESCAPE '!'", "s NOT LIKE '%b'",
        "s IN ('a', 'c')", "s NOT IN ('a', 'c')", "s BETWEEN 'aa' AND 'b'",
        "s IN (SELECT t FROM d)", "s = ANY (SELECT t FROM d WHERE v < g + 6)",
        "s <> ALL (SELECT t FROM d WHERE t IS NOT NULL)",
        "EXISTS (SELECT 1 FROM d WHERE t = s)",
        "NOT EXISTS (SELECT 1 FROM d WHERE t = s AND kid > g)",
        "EXISTS (SELECT 1 FROM d WHERE v IN (SELECT v FROM d WHERE kid = g))",
        "UNIQUE (SELECT t FROM d WHERE t = s)",
        "(s, g) IN (SELECT t, kid FROM d)",
        "(s, g) MATCH SIMPLE (SELECT t, kid FROM d)",
        "3 < (SELECT MAX(v) FROM d WHERE t = s)",
        "(SELECT MAX(v + g) FROM d WHERE t = s) > 8",
        "(SELECT COUNT(*) FROM d WHERE v > g HAVING COUNT(*) > g) = 5",
        "(SELECT v FROM d WHERE v > g ORDER BY v * g, v LIMIT 1) = 5",
        "(SELECT MAX(x.v) FROM d x JOIN d y ON x.v = y.v + g) IS NOT NULL",
        "(SELECT MAX(x.w) FROM (SELECT v + g AS w FROM d) x) > 8",
        "(SELECT 1 FROM d WHERE kid = g AND v = 5 UNION SELECT 1 FROM d WHERE"
        + " t = s) = 1", "CASE WHEN g > 1 THEN s LIKE 'b' ELSE g = 1 END",
        "COALESCE(g, 1) = 1", "REGEXP_MATCHES(s, 'a.*')",
        "g IS DISTINCT FROM 1", "(g, s) = (1, 'a')", "g IS NULL"
    };

    /** gives the same as the query of the different values */
    public void testConditions() throws Exception {

        String distinct = "(SELECT DISTINCT s, g FROM k) k";

        for (String condition : conditions) {
            String value = "CASE WHEN " + condition + " THEN 1 ELSE 0 END";

            for (String from : new String[]{ "k", "k WHERE id < 6",
                                             "(SELECT * FROM k) k" }) {
                String different = "(SELECT DISTINCT s, g FROM " + from
                                   + ") k";

                // select list
                assertSame("SELECT s, g, " + value + " FROM " + different,
                           "SELECT s, g, " + value + " FROM " + from
                           + " GROUP BY s, g");
                assertSame("SELECT s, " + value + " FROM " + different,
                           "SELECT s, " + value + " FROM " + from
                           + " GROUP BY g, s");
                assertSame("SELECT " + value + ", s, x.c FROM " + different
                           + " JOIN (SELECT s AS s1, g AS g1, COUNT(*) AS c"
                           + " FROM " + from + " GROUP BY s, g) x ON s IS NOT"
                           + " DISTINCT FROM s1 AND g IS NOT DISTINCT FROM g1",
                           "SELECT " + value + ", s, COUNT(*) FROM " + from
                           + " GROUP BY s, g");
                assertSame("SELECT DISTINCT " + value + " FROM " + different,
                           "SELECT DISTINCT " + value + " FROM " + from
                           + " GROUP BY s, g");

                // HAVING
                assertSame("SELECT s, g FROM " + different + " WHERE "
                           + condition,
                           "SELECT s, g FROM " + from
                           + " GROUP BY s, g HAVING " + condition);
                assertSame("SELECT s, g, 1 FROM " + different + " WHERE "
                           + condition,
                           "SELECT s, g, 1 FROM " + from
                           + " GROUP BY s, g HAVING " + condition
                           + " AND COUNT(*) > 0");
            }

            // ORDER BY
            String order = " ORDER BY " + value + ", s, g";

            assertEquals(condition,
                         query("SELECT s, g FROM " + distinct + order)
                         .toString(),
                         query("SELECT s, g FROM k GROUP BY s, g" + order)
                         .toString());
            assertEquals(condition,
                         query("SELECT s, g FROM " + distinct + order)
                         .toString(),
                         query("SELECT DISTINCT s, g FROM k" + order)
                         .toString());
            assertEquals(condition,
                         query("SELECT s, g FROM " + distinct + order)
                         .toString(),
                         query("SELECT s, g FROM k GROUP BY s, g ORDER BY "
                               + value + " + 0 * COUNT(*), s, g").toString());
        }
    }

    /** conditions with the column n that is not grouped */
    static final String[] refused = {
        "n = 5", "n + g = 6", "s || n LIKE 'a%'", "n IN (5, 6)",
        "5 IN (g, n)", "n IN (SELECT v FROM d)",
        "5 IN (SELECT v FROM d WHERE v < n)",
        "EXISTS (SELECT 1 FROM d WHERE v < n)",
        "NOT EXISTS (SELECT 1 FROM d WHERE v < n)",
        "NOT EXISTS (SELECT 1 FROM d WHERE v < k.n AND t = s)",
        "EXISTS (SELECT n FROM d WHERE v < g GROUP BY v)",
        "EXISTS (SELECT 1 FROM d WHERE v IN (SELECT v FROM d WHERE kid = n))",
        "UNIQUE (SELECT t FROM d WHERE v < n)",
        "2 > (SELECT COUNT(*) FROM d WHERE v < n)",
        "2 > (SELECT COUNT(*) FROM d HAVING MAX(v) < n)",
        "2 < (SELECT MAX(v + n) FROM d)",
        "2 > (SELECT COUNT(*) FILTER (WHERE v < n) FROM d)",
        "2 < (SELECT v FROM d ORDER BY v * n LIMIT 1)",
        "2 < (SELECT MAX(x.v) FROM d x JOIN d y ON x.v = y.v + n)",
        "2 < (SELECT MAX(x.v) FROM d x LEFT JOIN d y ON x.v = y.v + n)",
        "2 < (SELECT MAX(x.w) FROM (SELECT v + n AS w FROM d) x)",
        "2 < (SELECT 1 FROM d WHERE v = 5 UNION SELECT n FROM d WHERE n >"
        + " 90)",
        "2 < (SELECT CASE WHEN (SELECT MAX(v) FROM d WHERE v < n) > 1 THEN 1"
        + " END FROM d WHERE v = 5)", "2 < n + (SELECT MAX(v) FROM d)"
    };

    /** the column was NULL in the subqueries of HAVING */
    public void testRefused() throws Exception {

        for (String condition : refused) {
            String value = "CASE WHEN " + condition + " THEN 1 ELSE 0 END";
            String group = " FROM k GROUP BY s, g";

            // the condition is correct
            query("SELECT " + value + " FROM k");

            assertRefused("SELECT s, " + value + group, "42574");
            assertRefused("SELECT s, COUNT(*), " + value + group, "42574");
            assertRefused("SELECT s, COUNT(*) + " + value + group, "42574");
            assertRefused("SELECT " + value + " + COUNT(*) FROM k", "42574");
            assertRefused("SELECT " + value + ", COUNT(*) FROM k", "42574");
            assertRefused("SELECT s, " + value + " FROM k GROUP BY ROLLUP(s,"
                          + " g)", "42574");
            assertRefused("SELECT s" + group + " HAVING " + condition,
                          "42573");
            assertRefused("SELECT s, COUNT(*)" + group + " HAVING " + condition,
                          "42573");
            assertRefused("SELECT s" + group + " HAVING COUNT(*) > 0 AND "
                          + condition, "42573");
            assertRefused("SELECT s FROM k GROUP BY CUBE(s, g) HAVING "
                          + condition, "42573");
            assertRefused("SELECT COUNT(*) FROM k HAVING " + condition,
                          "42573");
            assertRefused("SELECT 1 FROM k HAVING COUNT(*) > 0 OR "
                          + condition, "42573");
            assertRefused("SELECT s, g" + group + " ORDER BY " + value,
                          "42576");
            assertRefused("SELECT s, g" + group + " ORDER BY COUNT(*) + "
                          + value, "42576");
            assertRefused("SELECT DISTINCT s, g FROM k ORDER BY " + value,
                          "42576");
            assertRefused("SELECT COUNT(*) FROM k ORDER BY " + value, "42576");
        }
    }

    /** in the aggregates each column can be used */
    public void testAggregates() throws Exception {

        for (String condition : refused) {
            String value = "CASE WHEN " + condition + " THEN 1 ELSE 0 END";

            assertSame("SELECT s, SUM(x) FROM (SELECT s, " + value
                       + " AS x FROM k) y GROUP BY s",
                       "SELECT s, SUM(" + value + ") FROM k GROUP BY s");
            assertSame("SELECT s, SUM(x) FROM (SELECT s, " + value
                       + " AS x FROM k) y GROUP BY s HAVING SUM(x) > 0",
                       "SELECT s, SUM(" + value
                       + ") FROM k GROUP BY s HAVING SUM(" + value + ") > 0");
            assertSame("SELECT s, SUM(x) FROM (SELECT s, " + value
                       + " AS x FROM k) y GROUP BY s",
                       "SELECT s, COUNT(*) FILTER (WHERE " + condition
                       + ") FROM k GROUP BY s");
        }
    }

    /** the expression of GROUP BY has a value for the group, not the column */
    public void testGroupExpression() throws Exception {

        assertQuery("SELECT n + 1, COUNT(*) FROM k WHERE id < 5 GROUP BY n + 1"
                    + " HAVING EXISTS (SELECT 1 FROM d WHERE v < n + 1) ORDER"
                    + " BY 1", "6,1", "11,1", "21,1");
        assertRefused("SELECT n + 1, COUNT(*) FROM k GROUP BY n + 1 HAVING"
                      + " EXISTS (SELECT 1 FROM d WHERE v < n)", "42573");
        assertRefused("SELECT n + 1, COUNT(*) FROM k GROUP BY n + 1 HAVING"
                      + " EXISTS (SELECT 1 FROM d WHERE v < n + 1 AND v < n)",
                      "42573");
        assertQuery("SELECT UPPER(s), CASE WHEN UPPER(s) LIKE 'A%' THEN 1 ELSE"
                    + " 0 END FROM k WHERE s < 'c' GROUP BY UPPER(s) ORDER BY"
                    + " CASE WHEN UPPER(s) LIKE '%B' THEN 1 ELSE 0 END, 1",
                    "A,1", "AB,1", "B,0");
        assertRefused("SELECT CASE WHEN s LIKE 'a%' THEN 1 ELSE 0 END FROM k"
                      + " GROUP BY UPPER(s)", "42574");
    }

    /** a query with GROUP BY is itself a subquery with outer columns */
    public void testOuterColumns() throws Exception {

        assertQuery("SELECT id, (SELECT MAX(v) + id FROM d WHERE kid = id GROUP"
                    + " BY kid) FROM k WHERE id < 5 ORDER BY id", "1,7", "2,9",
                    "3,null", "4,12");
        assertQuery("SELECT id, (SELECT id FROM d WHERE v = 5 GROUP BY v) FROM"
                    + " k WHERE id < 4 ORDER BY id", "1,1", "2,2", "3,3");
        assertQuery("SELECT id, x.* FROM k, LATERAL (SELECT kid + id, COUNT(*)"
                    + " + id FROM d WHERE kid <= id GROUP BY kid HAVING kid + id"
                    + " > 2) x WHERE id < 4 ORDER BY 1, 2", "2,3,4", "2,4,3",
                    "3,4,5", "3,5,4");
        assertQuery("SELECT id, (SELECT DISTINCT v FROM d WHERE v > 0 ORDER BY"
                    + " ABS(v - id * 2), v LIMIT 1) FROM k WHERE id < 5 ORDER"
                    + " BY id", "1,1", "2,5", "3,6", "4,8");
        assertQuery("SELECT id, (SELECT v FROM d WHERE v > 0 GROUP BY v ORDER"
                    + " BY ABS(v - id * 2), v LIMIT 1) FROM k WHERE id < 5"
                    + " ORDER BY id", "1,1", "2,5", "3,6", "4,8");

        // the column of the outer query that is not grouped there
        assertRefused("SELECT s, (SELECT MAX(v) + n FROM d GROUP BY t) FROM k"
                      + " GROUP BY s", "42574");
        assertRefused("SELECT s FROM k GROUP BY s HAVING 1 < (SELECT MAX(v) + n"
                      + " FROM d)", "42573");
    }

    /** the rows are not yet grouped, some of these were internal errors */
    public void testAggregateInCondition() throws Exception {

        for (String aggregate : new String[]{
            "COUNT(*)", "SUM(n)", "MAX(n) + 1", "COUNT(*) FILTER (WHERE n > 1)",
            "CARDINALITY(ARRAY_AGG(n))", "(SELECT SUM(k.n) FROM d WHERE v = 5)",
            "(SELECT v FROM d WHERE v = SUM(k.n))"
        }) {
            for (String columns : new String[]{ "n", "1", "MAX(n)",
                                                "COUNT(*)" }) {
                String select = "SELECT " + columns + " FROM k ";

                assertRefused(select + "WHERE id < " + aggregate, "42574");
                assertRefused(select + "WHERE id = 1 OR id < " + aggregate
                              + " GROUP BY n", "42574");
                assertRefused(select + "JOIN d ON id < " + aggregate,
                              "42574");
                assertRefused(select + "LEFT JOIN d ON id < " + aggregate
                              + " GROUP BY n", "42574");
            }

            assertRefused("SELECT s FROM k WHERE EXISTS (SELECT 1 FROM d WHERE"
                          + " v < " + aggregate + ")", "42574");
        }

        // the aggregate of the outer query
        assertQuery("SELECT s FROM k GROUP BY s HAVING EXISTS (SELECT 1 FROM d"
                    + " WHERE v = SUM(k.id)) ORDER BY s", "a", "ab", "b", "c");
        assertQuery("SELECT s, (SELECT MAX(v) FROM d WHERE v < SUM(k.id)) FROM"
                    + " k WHERE s < 'c' GROUP BY s ORDER BY s", "a,1", "ab,6",
                    "b,7");
    }

    public void testJoinedColumns() throws Exception {

        st.execute("CREATE TABLE l(id INT, x VARCHAR(5))");
        st.execute("INSERT INTO l VALUES (1, 'p'), (2, 'q'), (9, 'r')");

        assertQuery("SELECT id, COUNT(*) FROM k JOIN l USING (id) GROUP BY id"
                    + " HAVING EXISTS (SELECT 1 FROM d WHERE v = id + 5) ORDER"
                    + " BY id", "1,1", "2,1");
        assertQuery("SELECT id, COUNT(*) FROM k RIGHT JOIN l USING (id) GROUP"
                    + " BY id HAVING NOT EXISTS (SELECT 1 FROM d WHERE v = id +"
                    + " 5) ORDER BY id", "9,1");
        assertQuery("SELECT l.id, x, COUNT(k.id) FROM l LEFT JOIN k ON k.id ="
                    + " l.id GROUP BY l.id, x HAVING x LIKE 'p' OR EXISTS"
                    + " (SELECT 1 FROM d WHERE d.kid = l.id - 7) ORDER BY 1",
                    "1,p,1", "9,r,0");
        assertRefused("SELECT l.id, COUNT(k.id) FROM l LEFT JOIN k ON k.id ="
                      + " l.id GROUP BY l.id HAVING EXISTS (SELECT 1 FROM d"
                      + " WHERE d.kid = k.id)", "42573");
    }

    /**
     * An older version accepted a column that is not grouped in a subquery of
     * HAVING. The database is opened and the definition fails when used.
     */
    public void testOlderVersion() throws Exception {

        File   dir = Files.createTempDirectory("groupedcolumns").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        tearDown();

        try {
            connection = DriverManager.getConnection(url, "SA", "");
            st         = connection.createStatement();

            st.execute("CREATE TABLE t(a INT, b INT)");
            st.execute("INSERT INTO t VALUES (1, 10), (1, 20), (2, 10)");
            st.execute("CREATE TABLE u(a INT, b INT)");
            st.execute("INSERT INTO u VALUES (10, 1)");

            String having = " FROM t GROUP BY b HAVING EXISTS (SELECT 1 FROM u"
                            + " WHERE u.a = t.b)";

            st.execute("CREATE VIEW v1 AS SELECT b, COUNT(*) AS c" + having);
            st.execute("CREATE VIEW v2 AS SELECT b, COUNT(*) AS c FROM t GROUP"
                       + " BY b HAVING (SELECT MAX(u.b) FROM u WHERE u.a = t.b)"
                       + " > 0");
            st.execute("CREATE VIEW v3 AS SELECT c FROM v1");
            st.execute("CREATE FUNCTION f() RETURNS INT READS SQL DATA RETURN"
                       + " (SELECT MAX(b)" + having + ")");
            st.execute("CREATE PROCEDURE p() MODIFIES SQL DATA DELETE FROM u"
                       + " WHERE a IN (SELECT b" + having + ")");
            st.execute("CREATE TRIGGER r AFTER INSERT ON t REFERENCING NEW ROW"
                       + " AS n FOR EACH ROW WHEN (n.a > 100) DELETE FROM u"
                       + " WHERE a IN (SELECT b" + having + ")");
            assertQuery("SELECT * FROM v1", "10,2");
            st.execute("SHUTDOWN");

            File   script = new File(dir, "db.script");
            String text   = new String(Files.readAllBytes(script.toPath()),
                                       "ISO-8859-1");
            String old    = text.replace("U.A=T.B", "U.A=T.A");

            assertEquals(text, 6, text.split("U\\.A=T\\.B").length);
            Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

            for (int i = 0; i < 2; i++) {
                st         = null;
                connection = DriverManager.getConnection(url, "SA", "");
                st         = connection.createStatement();

                assertQuery("SELECT * FROM t", "1,10", "1,20", "2,10");
                assertRefused("SELECT * FROM v1", "42573");
                assertRefused("SELECT * FROM v2", "42573");
                assertRefused("SELECT * FROM v3", "42573");
                assertRefused("CALL f()", "42573");
                assertRefused("SELECT f() FROM t", "42573");
                assertRefused("CALL p()", "42573");
                assertRefused("INSERT INTO t VALUES (101, 1)", "42573");
                assertRefused("CREATE VIEW x AS SELECT * FROM v1", "42573");
                assertRefused("CREATE VIEW x AS SELECT b, COUNT(*) AS c FROM t"
                              + " GROUP BY b HAVING EXISTS (SELECT 1 FROM u"
                              + " WHERE u.a = t.a)", "42573");
                assertQuery("SELECT * FROM u", "10,1");

                // the changes are read from the log
                st.execute("INSERT INTO t VALUES (3, 30)");
                st.execute("DELETE FROM t WHERE a = 3");

                if (i == 0) {
                    st.execute("SHUTDOWN");
                }
            }

            st.execute("DROP TRIGGER r");
            st.execute("DROP PROCEDURE p");
            st.execute("DROP FUNCTION f");
            st.execute("DROP VIEW v3");
            st.execute("DROP VIEW v2");
            st.execute("DROP VIEW v1");
            st.execute("INSERT INTO t VALUES (101, 1)");
            st.execute("ALTER TABLE t ADD COLUMN c INT");
        } finally {
            if (st != null) {
                st.execute("SHUTDOWN");
            }

            FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "/db");
            dir.delete();

            // for tearDown
            setUp();
        }
    }
}
