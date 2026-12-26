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
import java.util.Random;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * IN and NOT IN with rows of columns in any order, also with the same column
 * more than once, return the same rows with and without indexes.
 */
@ForSubject(ExpressionLogical.class)
public class RowInSubqueryTest extends TestCase {

    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t (id INT, a INT, b INT, c INT)");
        st.execute("CREATE TABLE s (x INT, y INT, z INT)");
        st.execute("INSERT INTO t VALUES (1, 1, 1, 1), (2, 1, 2, 1),"
                   + " (3, 2, 1, 1), (4, 2, 2, 2), (5, NULL, 1, 1),"
                   + " (6, 1, NULL, 2), (7, 3, 3, 3), (8, 1, 1, 1)");
        st.execute("INSERT INTO s VALUES (1, 2, 1), (2, 2, 1), (1, 1, 2),"
                   + " (1, 1, 2), (3, 3, 3), (NULL, 1, 1), (2, 3, NULL)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    private String getRows(String sql) throws SQLException {

        List<Integer> rows = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                rows.add(rs.getInt(1));
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        Collections.sort(rows);

        return rows.toString();
    }

    public void testRepeatedColumn() throws Exception {

        String[][] conditions = {
            { "(a, a) IN (SELECT x, y FROM s)", "[1, 2, 3, 4, 6, 7, 8]" },
            { "(a, a) IN ((1, 2), (2, 3))", "[]" },
            { "(a, a) IN ((1, 2), (2, 2), (2, 2))", "[3, 4]" },
            { "(a, a, b) IN (SELECT x, y, z FROM s)", "[2, 3, 7]" },
            { "(a, b, a) IN (SELECT x, y, z FROM s)", "[2, 7]" },
            { "(b, a, a) IN (SELECT x, y, z FROM s)", "[7]" },
            { "(a, a) = ANY (VALUES (1, 1), (3, 2))", "[1, 2, 6, 8]" },
            { "(a, a) NOT IN ((1, 2), (2, 2))", "[1, 2, 6, 7, 8]" },
            { "(a, a) IN ((1, 1)) AND (b, b) IN ((1, 1), (2, 1))",
              "[1, 8]" }
        };

        for (String index : new String[] {
            null, "(a)", "(a, b)", "(b, a)", "(a, b, c)"
        }) {
            if (index != null) {
                st.execute("CREATE INDEX i ON t " + index);
            }

            for (String[] condition : conditions) {
                assertEquals(index + " " + condition[0], condition[1],
                             getRows("SELECT id FROM t WHERE "
                                     + condition[0]));
            }

            if (index != null) {
                st.execute("DROP INDEX i");
            }
        }
    }

    public void testParameters() throws Exception {

        st.execute("CREATE INDEX i ON t (a)");

        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT COUNT(*) FROM t WHERE (a, a) IN ((?, ?), (?, ?))")) {
            int[][] values = {
                // four values, count
                { 1, 2, 2, 1, 0 }, { 1, 1, 2, 1, 4 }, { 1, 1, 2, 2, 6 },
                { 3, 3, 3, 3, 1 }
            };

            for (int[] row : values) {
                for (int i = 0; i < 4; i++) {
                    ps.setInt(i + 1, row[i]);
                }

                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    assertEquals(row[4], rs.getInt(1));
                }
            }
        }
    }

    public void testUpdates() throws Exception {

        st.execute("CREATE INDEX i ON t (a)");
        assertEquals(0, st.executeUpdate(
            "UPDATE t SET c = 9 WHERE (a, a) IN ((1, 2), (2, 1))"));
        assertEquals(0, st.executeUpdate(
            "DELETE FROM t WHERE (a, a) IN ((1, 2), (2, 1))"));
        assertEquals(2, st.executeUpdate(
            "DELETE FROM t WHERE (a, a) IN ((1, 2), (2, 2))"));
    }

    /**
     * All rows of columns in random tables with the subquery in different
     * positions of joins.
     */
    public void testAllRows() throws Exception {

        Random   random  = new Random(11);
        String[] columns = { "a", "b", "c" };
        String[] other   = { "x", "y", "z" };

        st.execute("DELETE FROM t");
        st.execute("DELETE FROM s");

        for (int i = 0; i < 40; i++) {
            st.execute("INSERT INTO t VALUES (" + i + ", " + random.nextInt(4)
                       + ", " + random.nextInt(4) + ", " + random.nextInt(4)
                       + ")");
        }

        for (int i = 0; i < 12; i++) {
            st.execute("INSERT INTO s VALUES (" + random.nextInt(4) + ", "
                       + random.nextInt(4) + ", " + random.nextInt(4) + ")");
        }

        List<String> queries  = new ArrayList<>();
        List<String> expected = new ArrayList<>();

        for (int degree = 1; degree <= 3; degree++) {
            int count = (int) Math.pow(3, degree);

            for (int i = 0; i < count; i++) {
                StringBuilder row    = new StringBuilder();
                StringBuilder list   = new StringBuilder();
                StringBuilder equals = new StringBuilder();

                for (int j = 0, k = i; j < degree; j++, k /= 3) {
                    String column = "t." + columns[k % 3];

                    row.append(j == 0 ? "" : ", ").append(column);
                    list.append(j == 0 ? "" : ", ").append(other[j]);
                    equals.append(j == 0 ? "" : " AND ").append(column)
                          .append(" = ").append(other[j]);
                }

                String in  = "(" + row + ") IN (SELECT " + list + " FROM s)";
                String all = getRows("SELECT id FROM t WHERE (SELECT COUNT(*)"
                                     + " FROM s WHERE " + equals + ") > 0");
                String not = getRows("SELECT id FROM t WHERE (SELECT COUNT(*)"
                                     + " FROM s WHERE " + equals + ") = 0");

                queries.add("SELECT id FROM t WHERE " + in);
                expected.add(all);
                queries.add("SELECT id FROM t WHERE NOT " + in);
                expected.add(not);
                queries.add("SELECT t.id FROM (VALUES (1)) v(v) JOIN t ON "
                            + in);
                expected.add(all);
                queries.add("SELECT t.id FROM t LEFT JOIN (VALUES (1)) v(v)"
                            + " ON t.a = v.v WHERE " + in);
                expected.add(all);
                queries.add("SELECT DISTINCT t.id FROM (VALUES (1)) v(v) LEFT"
                            + " JOIN t ON " + in + " WHERE t.id IS NOT NULL");
                expected.add(all);
                queries.add("SELECT id FROM t WHERE " + in
                            + " AND a BETWEEN 0 AND 3");
                expected.add(all);
            }
        }

        for (String index : new String[] {
            null, "(a)", "(b)", "(a, b)", "(b, a, c)", "(c, a)"
        }) {
            if (index != null) {
                st.execute("CREATE INDEX i ON t " + index);
            }

            for (int i = 0; i < queries.size(); i++) {
                assertEquals(index + " " + queries.get(i), expected.get(i),
                             getRows(queries.get(i)));
            }

            if (index != null) {
                st.execute("DROP INDEX i");
            }
        }
    }
}
