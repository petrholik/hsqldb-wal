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
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

/**
 * The columns of the tables in a join in parentheses.
 */
public class NestedJoinTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:nestedjoin", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE SCHEMA other");
        s.execute("CREATE TABLE ta(id INT, v INT, p INT)");
        s.execute("CREATE TABLE tb(w INT, id BIGINT, v SMALLINT)");
        s.execute("CREATE TABLE tc(id INT, z INT, v INT)");
        s.execute("CREATE TABLE td(y INT, v INT, id INT)");
        s.execute("CREATE TABLE other.ta(w INT, id INT)");
        s.execute("INSERT INTO ta VALUES (1, 10, 11), (2, 20, 12), (3, 30,"
                  + " 13), (3, 31, 14), (NULL, 10, 15)");
        s.execute("INSERT INTO tb VALUES (21, 1, 10), (22, 3, 31), (23, 4,"
                  + " 40), (24, 4, NULL), (25, NULL, 20)");
        s.execute("INSERT INTO tc VALUES (1, 31, 10), (2, 32, 20), (4, 33,"
                  + " 40), (5, 34, 50)");
        s.execute("INSERT INTO td VALUES (41, 10, 1), (42, 40, 4), (43, 50,"
                  + " 5), (44, 60, 6), (45, 31, 3)");
        s.execute("INSERT INTO other.ta VALUES (51, 1), (52, 2), (53, 7)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /** the sorted rows or the state of the error */
    private String query(String sql) throws SQLException {

        List<String> rows = new ArrayList<>();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                StringBuilder sb = new StringBuilder();

                for (int i = 1; i <= count; i++) {
                    sb.append(i == 1
                              ? ""
                              : "/").append(rs.getString(i));
                }

                rows.add(sb.toString());
            }
        } catch (SQLException e) {
            return "error " + e.getSQLState();
        }

        Collections.sort(rows);

        return rows.toString();
    }

    private static final String[] joins      = { "JOIN", "LEFT JOIN",
            "RIGHT JOIN", "FULL JOIN" };
    private static final String[] conditions = { "USING (id)", "USING (id, v)",
            "USING (v)", "ON #.id = @.id" };

    private static String getCondition(int index, String left, String right) {
        return conditions[index].replace("#", left).replace("@", right);
    }

    private static String[] getLists(String[] tables, int first, int second,
                                     int third) {

        List<String> list = new ArrayList<>();

        list.add("*");

        for (String t : tables) {
            list.add(t + ".*");
            list.add(t + ".id");
            list.add(t + ".v");
        }

        list.add("a.p, b.w, a.id, b.id, a.v, b.v");
        list.add("b.*, a.*");

        String last = tables[tables.length - 1];

        list.add(last + ".*, a.*, " + last + ".id, b.*, b.id");
        list.add("COUNT(*), SUM(a.id), SUM(b.id), SUM(a.v), SUM(b.v)");
        list.add("a.id + b.id, a.p - b.w, COALESCE(a.v, b.v)");

        // the joined columns, those of an ON condition are not joined
        if (first == second && second == third || tables.length == 2) {
            if (first < 2) {
                list.add("id, b.id, id + 1");
            }

            if (first == 1 || first == 2) {
                list.add("v, a.v");
            }
        }

        return list.toArray(new String[0]);
    }

    private static final String[] ends = {
        "", " WHERE a.id = 1", " WHERE b.id IS NULL", " WHERE b.v > 10",
        " WHERE EXISTS (SELECT 1 FROM td x WHERE x.id = b.id)"
    };

    /** the same rows without the parentheses */
    private void check(String expected, String actual, String[] lists)
            throws SQLException {

        for (String list : lists) {
            for (String end : ends) {
                String result = query("SELECT " + list + expected + end);

                assertEquals(list + actual + end, result,
                             query("SELECT " + list + actual + end));

                queryCount++;

                if (result.startsWith("error")) {
                    errorCount++;
                }
            }
        }
    }

    private int queryCount;
    private int errorCount;

    public void testTwoTables() throws SQLException {

        String[] tables = { "a", "b" };

        for (String join : joins) {
            for (int i = 0; i < conditions.length; i++) {
                String sql = "ta a " + join + " tb b "
                             + getCondition(i, "a", "b");

                check(" FROM " + sql, " FROM (" + sql + ")",
                      getLists(tables, i, i, i));
            }

            String sql = "ta a NATURAL " + join + " tb b";

            check(" FROM " + sql, " FROM (" + sql + ")",
                  getLists(tables, 1, 1, 1));
        }

        assertEquals(0, errorCount);
        assertTrue(String.valueOf(queryCount), queryCount > 1000);
    }

    public void testThreeAndFourTables() throws SQLException {

        String[] three = { "a", "b", "c" };
        String[] four  = { "a", "b", "c", "d" };

        for (int n = 0; n < 4 * 4 * 4 * 4; n++) {
            int    i     = n / 4 % 4;
            int    j     = n / 64;
            String inner = "ta a " + joins[n % 4] + " tb b "
                           + getCondition(i, "a", "b");
            String outer = ' ' + joins[n / 16 % 4] + " tc c "
                           + getCondition(j, "a", "c");
            String[] lists = getLists(three, i, j, j);

            check(" FROM " + inner + outer, " FROM (" + inner + ")" + outer,
                  lists);
            check(" FROM " + inner + outer, " FROM ((" + inner + ")" + outer
                  + ")", lists);

            if (n % 3 != 0) {
                continue;
            }

            String last = ' ' + joins[n / 3 % 4] + " td d "
                          + getCondition(n / 5 % 4, "c", "d");

            lists = getLists(four, i, j, n / 5 % 4);

            check(" FROM " + inner + outer + last,
                  " FROM ((" + inner + ")" + outer + ")" + last, lists);
            check(" FROM " + inner + outer + last,
                  " FROM (" + inner + outer + ")" + last, lists);
        }

        // some USING columns are in more than one of the tables on the left
        assertTrue(errorCount + " of " + queryCount,
                   queryCount - errorCount > 10000);
    }

    /** the joined tables on the right side as a subquery with other names */
    public void testRightSide() throws SQLException {

        String columns = "c.id, c.z, c.v, #a.id, #a.v, #a.p, #b.w, #b.id,"
                         + " #b.v";
        String sub     = "(SELECT a.id AS xa_id, a.v AS xa_v, a.p AS xa_p, b.w"
                         + " AS xb_w, b.id AS xb_id, b.v AS xb_v FROM ";

        for (String join : joins) {
            for (int i = 0; i < 2; i++) {
                String inner = "ta a " + join + " tb b "
                               + getCondition(i, "a", "b");

                for (String outer : joins) {
                    String expected =
                        query("SELECT "
                              + columns.replace("#a.", "x.xa_")
                                       .replace("#b.", "x.xb_") + " FROM tc c "
                              + outer + ' ' + sub + inner
                              + ") x ON c.id = COALESCE(x.xa_id, x.xb_id)");

                    if (outer.equals("RIGHT JOIN")
                            || outer.equals("FULL JOIN")) {
                        assertTrue(expected, expected.contains("null/null"));
                    }

                    assertEquals(outer + inner, expected,
                                 query("SELECT " + columns.replace("#", "")
                                       + " FROM tc c " + outer + " (" + inner
                                       + ") USING (id)"));
                    assertEquals(outer + inner, expected,
                                 query("SELECT " + columns.replace("#", "")
                                       + " FROM tc c " + outer + " (" + inner
                                       + ") ON c.id = COALESCE(a.id, b.id)"));
                }
            }
        }

        assertEquals("[1/31/10/10/11/21/10, 2/32/20/20/12/null/null,"
                     + " 4/33/40/null/null/null/null,"
                     + " 5/34/50/null/null/null/null]",
                     query("SELECT * FROM tc LEFT JOIN (ta LEFT JOIN tb USING"
                           + " (id)) USING (id)"));
    }

    /** two tables of different schemas with the same name */
    public void testSameTableName() throws SQLException {

        String from = " FROM (ta JOIN other.ta ON public.ta.id = other.ta.id)";

        assertEquals("[1/51, 2/52]",
                     query("SELECT public.ta.id, other.ta.w" + from));
        assertEquals("[10/51/1/21, 20/52/2/25]",
                     query("SELECT public.ta.v, other.ta.w, other.ta.id, tb.w"
                           + from + " JOIN tb USING (v)"));
        assertEquals("[51/31, 52/32]",
                     query("SELECT o.w, tc.z FROM (ta JOIN other.ta o ON ta.id"
                           + " = o.id) JOIN tc USING (v)"));

        // the first one is used, or none with the strict references
        assertEquals("[1, 2]", query("SELECT id" + from));
        s.execute("CREATE VIEW vw AS SELECT id" + from);
        s.execute("SET DATABASE SQL REFERENCES TRUE");
        assertEquals("error 42580", query("SELECT id" + from));
        assertEquals("[51, 52]", query("SELECT w" + from));
        assertEquals("[1]",
                     query("SELECT id FROM (ta JOIN tb USING (id, v)) WHERE p"
                           + " = 11"));

        // a view that was accepted is still valid after a change of its table
        s.execute("ALTER TABLE ta ADD COLUMN n INT");
        assertEquals("[1, 2]", query("SELECT * FROM vw"));
        s.execute("SET DATABASE SQL REFERENCES FALSE");
    }

    public void testTableName() throws SQLException {

        String inner = " FROM (ta a LEFT JOIN tb b USING (id)) ";

        assertEquals("[1/21, 2/null, 3/22, 3/22, null/null]",
                     query("SELECT q.id, q.w" + inner + "q"));
        assertEquals("[1/10/11/21/10, 2/20/12/null/null, 3/30/13/22/31,"
                     + " 3/31/14/22/31, null/10/15/null/null]",
                     query("SELECT q.*" + inner + "q"));
        assertEquals("[11, 12, 13, 14, 15]",
                     query("SELECT x3" + inner + "AS q(x1, x2, x3, x4, x5)"));
        assertEquals("error 42593", query("SELECT * " + inner + "q(x1, x2)"));
        assertEquals("error 42593",
                     query("SELECT * " + inner
                           + "q(x1, x2, x3, x4, x5, x6, x7)"));
        assertEquals("error 42501", query("SELECT a.id" + inner + "q"));
        assertEquals("error 42501", query("SELECT b.*" + inner + "q"));
        assertEquals("error 42501", query("SELECT x.*" + inner));
        assertEquals("error 42501", query("SELECT x.id" + inner));
        assertEquals("error 42501", query("SELECT b.p" + inner));
        assertEquals("error 42501", query("SELECT a.w" + inner));
        assertEquals("[1/31]",
                     query("SELECT id, z FROM (ta a JOIN tb b USING (id)) q"
                           + " JOIN (SELECT id, z FROM tc) USING (id)"));
    }

    public void testStoredStatements() throws SQLException {

        String[] froms = {
            "(ta a LEFT JOIN tb b USING (id))",
            "(ta a LEFT JOIN tb b USING (id)) JOIN tc c USING (id)",
            "((ta a LEFT JOIN tb b USING (id)) JOIN tc c USING (id))",
            "tc c JOIN (ta a LEFT JOIN tb b USING (id)) USING (id)",
            "(ta a NATURAL FULL JOIN tb b) JOIN tc c ON a.id = c.id"
        };

        for (String from : froms) {
            for (String list : new String[] {
                "a.id AS i, b.id AS j, a.v AS x, b.v AS y, b.w",
                "a.*, b.id AS j, b.w", "b.w, a.p, id"
            }) {
                String sql = "SELECT " + list + " FROM " + from;

                if (list.contains(" id") && from.contains(" ON ")) {
                    continue;
                }

                String expected = query(sql);

                assertFalse(expected, expected.startsWith("error"));
                s.execute("CREATE VIEW vw AS " + sql);
                assertEquals(sql, expected, query("SELECT * FROM vw"));

                String text = query("SELECT view_definition FROM"
                                    + " information_schema.views WHERE"
                                    + " table_name = 'VW'");

                s.execute("DROP VIEW vw");
                s.execute("CREATE VIEW vw AS "
                          + text.substring(1, text.length() - 1));
                assertEquals(text, expected, query("SELECT * FROM vw"));
                s.execute("DROP VIEW vw");
            }
        }
    }
}
