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
import java.util.Random;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * A comparison of an indexed column with another column of the same table can
 * not start a search in the index. It was used for it when there was another
 * condition on the indexed column, and the rows were not found (ticket 1771 of
 * HSQLDB).
 */
@ForSubject(RangeVariableResolver.class)
public class RangeConditionTest extends TestCase {

    private Connection c;
    private Statement  st;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        c  = DriverManager.getConnection("jdbc:hsqldb:mem:rangecond", "SA", "");
        st = c.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        c.close();
        super.tearDown();
    }

    public void testTicket1771() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, c1 INT)");
        st.execute("INSERT INTO t VALUES (5, 0)");
        assertEquals("[1]", rows("SELECT COUNT(*) FROM t "
                                 + "WHERE id BETWEEN c1 AND 100"));
        assertEquals("[1]", rows("SELECT SUM(CASE WHEN id BETWEEN c1 AND 100 "
                                 + "THEN 1 ELSE 0 END) FROM t"));
    }

    public void testPrimaryKey() throws Exception {
        checkConditions("id INT PRIMARY KEY, a INT, b INT", null);
    }

    public void testPrimaryKeyOfTwoColumns() throws Exception {
        checkConditions("id INT, a INT, b INT, PRIMARY KEY(id, a)", null);
    }

    public void testIndex() throws Exception {
        checkConditions("id INT, a INT, b INT", "CREATE INDEX i ON t(id)");
    }

    /**
     * A condition whose left side is a column of another table can not start
     * a search in the index either, although that column has the same position
     * as the indexed one.
     */
    public void testColumnOfAnotherTable() throws Exception {

        String[] operators  = { "<", "<=", ">", ">=" };
        String[] values     = {
            "t.a + 0", "0 + t.a", "t.id + 1", "t.id - t.a", "t.a", "t.id"
        };
        String[] conditions = {
            "t.id < 10", "10 > t.id", "t.id > 0", "t.id BETWEEN 1 AND 8",
            "t.id IS NOT NULL", "t.id < u.n + 3"
        };
        String[] joins      = {
            "u JOIN t ON ", "u LEFT JOIN t ON ", "t JOIN u ON ",
            "t LEFT JOIN u ON ", "t RIGHT JOIN u ON ", "u, t WHERE "
        };

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, a INT)");
        st.execute("CREATE TABLE u(n INT PRIMARY KEY)");
        st.execute("CREATE TABLE tplain(id INT, a INT)");
        st.execute("CREATE TABLE uplain(n INT)");

        for (String table : new String[]{ "", "plain" }) {
            st.execute("INSERT INTO u" + table + " VALUES (0), (2), (5), (9)");
            st.execute("INSERT INTO t" + table + " VALUES (1, 5), (2, 5),"
                       + " (3, 5), (4, 0), (7, 9), (12, 3)");
        }

        assertEquals("[2 1, 2 2, 2 3]",
                     rows("SELECT u.n, t.id FROM u JOIN t ON u.n < t.a + 0"
                          + " AND t.id < 4 WHERE u.n = 2"));

        for (String join : joins) {
            String plain = join.replace("u ", "uplain u ")
                               .replace("t ", "tplain t ")
                               .replace("u,", "uplain u,");

            for (String operator : operators) {
                for (String value : values) {
                    for (String condition : conditions) {
                        String on = "u.n " + operator + " " + value + " AND "
                                    + condition;

                        assertEquals(join + on,
                                     rows("SELECT u.n, t.id FROM " + plain
                                          + on),
                                     rows("SELECT u.n, t.id FROM " + join
                                          + on));
                    }
                }
            }
        }
    }

    /**
     * Each statement must do the same on a table with an index and on one
     * without any.
     */
    private void checkConditions(String columns,
                                 String index) throws Exception {

        String[] conditions = {
            "t.id BETWEEN t.a AND 10", "t.id >= t.a AND t.id <= 10",
            "t.id > t.a AND t.id > 3", "10 >= t.id AND t.a < t.id",
            "t.id <= t.a AND t.id < 10", "t.id BETWEEN -2 AND t.a",
            "t.id BETWEEN t.a AND t.b", "t.id BETWEEN t.a AND 10 AND t.b > 0",
            "t.id >= t.a + 1 AND t.id <= 10",
            "t.id > t.a AND t.id > 3 AND t.id < 12",
            "t.id = t.a AND t.id < 10", "t.id > t.a AND t.id IS NOT NULL"
        };
        Random random = new Random(1);

        st.execute("CREATE TABLE t(" + columns + ")");
        st.execute("CREATE TABLE plain(id INT, a INT, b INT)");
        st.execute("CREATE TABLE u(n INT PRIMARY KEY)");
        st.execute("INSERT INTO u VALUES (1), (6), (12)");

        if (index != null) {
            st.execute(index);
        }

        for (int i = -5; i < 25; i++) {
            int    a      = i % 6 == 2 ? i : random.nextInt(30) - 5;
            String values = "(" + i + ", " + a + ", "
                            + (random.nextInt(30) - 5) + ")";

            st.execute("INSERT INTO t VALUES " + values);
            st.execute("INSERT INTO plain VALUES " + values);
        }

        c.setAutoCommit(false);

        for (String condition : conditions) {
            String[] queries = {
                "SELECT t.id FROM # t WHERE " + condition,
                "SELECT t.id FROM # t WHERE " + condition + " ORDER BY t.id",
                "SELECT t.id, u.n FROM u JOIN # t ON t.id > u.n AND "
                + condition,
                "SELECT t.id, u.n FROM u LEFT JOIN # t ON t.id > u.n AND "
                + condition,
                "SELECT n FROM u WHERE EXISTS (SELECT 1 FROM # t WHERE "
                + "t.id > u.n AND " + condition + ")"
            };

            for (String query : queries) {
                String expected = rows(query.replace("#", "plain"));

                assertEquals(query, expected, rows(query.replace("#", "t")));
            }

            String[] updates = {
                "DELETE FROM # t WHERE " + condition,
                "UPDATE # t SET b = 100 WHERE " + condition
            };

            for (String update : updates) {
                int count = st.executeUpdate(update.replace("#", "plain"));

                assertTrue(update, count > 0);
                assertEquals(update, count,
                             st.executeUpdate(update.replace("#", "t")));
                assertEquals(update, rows("SELECT id, b FROM plain"),
                             rows("SELECT id, b FROM t"));
                c.rollback();
            }
        }
    }

    private String rows(String query) throws SQLException {

        List<String> rows = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(query)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                String row = rs.getString(1);

                for (int i = 2; i <= count; i++) {
                    row += " " + rs.getString(i);
                }

                rows.add(row);
            }
        }

        Collections.sort(rows);

        return rows.toString();
    }
}
