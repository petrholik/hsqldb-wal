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
import java.util.Comparator;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * ORDER BY and LIMIT after a query in parentheses are applied to the rows that
 * are left by those in the parentheses.
 */
@ForSubject(QueryExpression.class)
public class NestedOrderByTest extends TestCase {

    // the rows of the table in the order of the primary key
    private static final int[][] table = {
        { 1, 5, 2 }, { 2, 1, 9 }, { 3, 8, 4 }, { 4, 3, 7 }, { 5, 7, 1 },
        { 6, 2, 8 }, { 7, 6, 3 }
    };

    //
    private Connection connection;
    private Statement  st;

    /** ORDER BY a column and a slice, and the same for lists of rows */
    private static class Slice {

        final int     column;    // -1 for no ORDER BY
        final boolean descending;
        final int     offset;
        final int     limit;     // -1 for no limit

        Slice(int column, boolean descending, int offset, int limit) {
            this.column     = column;
            this.descending = descending;
            this.offset     = offset;
            this.limit      = limit;
        }

        String sql(boolean position) {

            StringBuilder sb = new StringBuilder();

            if (column >= 0) {
                sb.append(" ORDER BY ").append(position
                        ? String.valueOf(column + 1)
                        : new String[]{ "id", "x", "y" }[column]);
                sb.append(descending
                          ? " DESC"
                          : "");
            }

            if (offset > 0) {
                sb.append(" OFFSET ").append(offset).append(" ROWS");
            }

            if (limit >= 0) {
                sb.append(" FETCH ").append(limit).append(" ROWS ONLY");
            }

            return sb.toString();
        }

        List<int[]> apply(List<int[]> rows) {

            rows = new ArrayList<>(rows);

            if (column >= 0) {
                Comparator<int[]> c = Comparator.comparingInt(r -> r[column]);

                rows.sort(descending
                          ? c.reversed()
                          : c);
            }

            int from = Math.min(offset, rows.size());
            int to   = limit < 0
                       ? rows.size()
                       : Math.min(from + limit, rows.size());

            return rows.subList(from, to);
        }
    }

    private static List<Slice> slices() {

        List<Slice> list = new ArrayList<>();

        for (int column = -1; column < 3; column++) {
            for (int[] limit : new int[][]{ { 0, -1 }, { 0, 1 }, { 0, 3 },
                                            { 2, 4 }, { 1, -1 }, { 0, 20 },
                                            { 9, 2 } }) {
                list.add(new Slice(column, false, limit[0], limit[1]));

                if (column > 0) {
                    list.add(new Slice(column, true, limit[0], limit[1]));
                }
            }
        }

        return list;
    }

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:nestedorderbytest",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, y INT)");
        st.execute("CREATE INDEX ix ON t(x)");

        for (int[] row : table) {
            st.execute("INSERT INTO t VALUES (" + row[0] + ", " + row[1] + ", "
                       + row[2] + ")");
        }
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private static List<int[]> rows() {

        List<int[]> rows = new ArrayList<>();

        for (int[] row : table) {
            rows.add(row);
        }

        return rows;
    }

    private static String text(List<int[]> rows) {

        StringBuilder sb = new StringBuilder();

        for (int[] row : rows) {
            for (int i = 0; i < row.length; i++) {
                sb.append(row[i]).append(i == row.length - 1
                                         ? ";"
                                         : ",");
            }
        }

        return sb.toString();
    }

    private static String text(ResultSet rs) throws SQLException {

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

    private String query(String sql) throws SQLException {
        try {
            return text(st.executeQuery(sql));
        } catch (SQLException e) {
            throw new SQLException(sql, e);
        }
    }

    public void testTwoLevels() throws Exception {

        List<Slice> slices = slices();

        for (Slice inner : slices) {
            for (Slice outer : slices) {
                String sql = "(SELECT id, x, y FROM t" + inner.sql(false) + ")"
                             + outer.sql(false);
                String expected = text(outer.apply(inner.apply(rows())));

                assertEquals(sql, expected, query(sql));
                assertEquals(sql, expected,
                             query("SELECT * FROM (" + sql + ") q"));

                sql = "(SELECT * FROM t" + inner.sql(true) + ")"
                      + outer.sql(true);

                assertEquals(sql, expected, query(sql));
            }
        }
    }

    public void testThreeLevels() throws Exception {

        Slice[] slices = {
            new Slice(-1, false, 0, -1), new Slice(1, false, 0, 5),
            new Slice(2, true, 1, 4), new Slice(1, true, 0, -1),
            new Slice(-1, false, 0, 3), new Slice(2, false, 0, 2)
        };

        for (Slice a : slices) {
            for (Slice b : slices) {
                for (Slice c : slices) {
                    String sql = "((SELECT * FROM t" + a.sql(false) + ")"
                                 + b.sql(true) + ")" + c.sql(false);

                    assertEquals(sql,
                                 text(c.apply(b.apply(a.apply(rows())))),
                                 query(sql));
                    assertEquals(sql,
                                 text(c.apply(b.apply(a.apply(rows())))),
                                 query("(((" + sql + ")))"));
                }
            }
        }
    }

    /** in the parentheses is a set operation, or the parts of one are sliced */
    public void testSetOperations() throws Exception {

        List<int[]> union = rows();

        for (int[] row : table) {
            union.add(new int[]{ row[0] + 10, row[1] + 10, row[2] + 10 });
        }

        for (Slice inner : slices()) {
            for (Slice outer : slices()) {
                if (inner.column < 0 || outer.column < 0) {
                    continue;
                }

                String all = "SELECT * FROM t UNION ALL SELECT id + 10, x + 10,"
                             + " y + 10 FROM t";
                String sql = "(" + all + inner.sql(false) + ")"
                             + outer.sql(false);

                assertEquals(sql, text(outer.apply(inner.apply(union))),
                             query(sql));

                sql = "(" + all.replace(" ALL", "") + inner.sql(true) + ")"
                      + outer.sql(true);

                assertEquals(sql, text(outer.apply(inner.apply(union))),
                             query(sql));

                // the slices of the parts, and of the result
                List<int[]> parts = new ArrayList<>(inner.apply(rows()));

                parts.addAll(outer.apply(inner.apply(union.subList(7, 14))));

                sql = "(SELECT * FROM t" + inner.sql(false)
                      + ") UNION ALL ((SELECT id + 10 AS id, x + 10 AS x, y + 10"
                      + " AS y FROM t" + inner.sql(false) + ")"
                      + outer.sql(false) + ")" + outer.sql(false);

                assertEquals(sql, text(outer.apply(parts)), query(sql));
            }
        }
    }

    /** TOP and LIMIT after SELECT are applied after the ORDER BY */
    public void testTop() throws Exception {

        for (Slice inner : slices()) {
            if (inner.limit < 0) {
                continue;
            }

            Slice  order = new Slice(inner.column, inner.descending, 0, -1);
            String sql   = "SELECT LIMIT " + inner.offset + " " + inner.limit
                         + " * FROM t" + order.sql(false);

            assertEquals(sql, text(inner.apply(rows())), query(sql));

            for (Slice outer : slices()) {
                String nested = "(" + sql + ")" + outer.sql(false);

                assertEquals(nested,
                             text(outer.apply(inner.apply(rows()))),
                             query(nested));
            }

            if (inner.offset == 0) {
                sql = "SELECT TOP " + inner.limit + " * FROM t"
                      + order.sql(true);

                assertEquals(sql, text(inner.apply(rows())), query(sql));
            }
        }

        try {
            query("SELECT TOP 2 * FROM t ORDER BY x LIMIT 1");
            fail();
        } catch (SQLException e) {
            assertEquals("42549", ((SQLException) e.getCause()).getSQLState());
        }
    }

    public void testStatements() throws Exception {

        for (Slice inner : slices()) {
            Slice  outer    = new Slice(2, inner.column == 1, 0, 2);
            String sql      = "(SELECT * FROM t" + inner.sql(false) + ")"
                              + outer.sql(false);
            List<int[]> rows = outer.apply(inner.apply(rows()));
            String expected = text(rows);

            assertEquals(sql, expected,
                         query("WITH q AS (" + sql + ") SELECT * FROM q"));
            st.execute("CREATE VIEW v AS " + sql);
            assertEquals(sql, expected, query("SELECT * FROM v"));
            assertEquals(sql, expected, query("TABLE v"));
            st.execute("DROP VIEW v");
            st.execute("CREATE TABLE a AS (" + sql + ") WITH DATA");
            assertEquals(sql, expected, query("SELECT * FROM a"));
            st.execute("DELETE FROM a");
            st.execute("INSERT INTO a " + sql);
            assertEquals(sql, expected, query("SELECT * FROM a"));
            st.execute("DROP TABLE a");

            StringBuilder in    = new StringBuilder();
            StringBuilder array = new StringBuilder();

            for (int[] row : table) {
                boolean found = false;

                for (int[] r : rows) {
                    found |= r == row;
                }

                in.append(row[0]).append(found
                                         ? ",TRUE;"
                                         : ",FALSE;");
            }

            for (int[] r : rows) {
                array.append(array.length() == 0
                             ? ""
                             : ",").append(r[1]);
            }

            assertEquals(sql, in.toString(),
                         query("SELECT id, (id, x, y) IN (" + sql
                               + ") FROM t ORDER BY id"));
            assertEquals(sql, "ARRAY[" + array + "];",
                         query("SELECT ARRAY(SELECT x FROM (" + sql
                               + ") q) FROM t WHERE id = 1"));
        }
    }

    /** the inner query refers to the row of the outer statement */
    public void testCorrelated() throws Exception {

        StringBuilder expected = new StringBuilder();

        for (int[] row : table) {
            List<int[]> rows = rows();

            rows.removeIf(r -> r[0] < row[0]);

            rows = new Slice(0, true, 0, 3).apply(rows);
            rows = new Slice(1, true, 0, 1).apply(rows);

            expected.append(row[0]).append(',').append(
                rows.get(0)[1]).append(';');
        }

        assertEquals(expected.toString(),
                     query("SELECT id, ((SELECT x FROM t q WHERE q.id >= t.id"
                           + " ORDER BY q.id DESC FETCH 3 ROWS ONLY) ORDER BY x"
                           + " DESC FETCH 1 ROWS ONLY) FROM t ORDER BY id"));
        assertEquals("6;7;",
                     query("SELECT id FROM t WHERE NOT EXISTS ((SELECT x FROM t"
                           + " q WHERE q.id >= t.id ORDER BY x FETCH 3 ROWS"
                           + " ONLY) ORDER BY x OFFSET 2 ROWS) ORDER BY id"));
    }

    public void testParameters() throws Exception {

        String sql = "(SELECT * FROM t WHERE id > ? ORDER BY x LIMIT ?)"
                     + " ORDER BY y DESC LIMIT ? OFFSET ?";

        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int id = 0; id < 3; id++) {
                for (int limit = 1; limit < 8; limit += 2) {
                    int         first = id;
                    List<int[]> rows  = rows();

                    rows.removeIf(r -> r[0] <= first);
                    ps.setInt(1, id);
                    ps.setInt(2, limit);
                    ps.setInt(3, 2);
                    ps.setInt(4, id);
                    assertEquals(
                        text(new Slice(2, true, id, 2).apply(
                            new Slice(1, false, 0, limit).apply(rows))),
                        text(ps.executeQuery()));
                }
            }
        }
    }

    public void testErrors() throws Exception {

        for (String order : new String[]{ "z", "4", "x + 1", "0" }) {
            try {
                query("(SELECT id, x, y FROM t ORDER BY x FETCH 2 ROWS ONLY)"
                      + " ORDER BY " + order);
                fail(order);
            } catch (SQLException e) {
                assertEquals("42576",
                             ((SQLException) e.getCause()).getSQLState());
            }
        }

        // the rows cannot be changed
        st.execute("CREATE VIEW v AS (SELECT * FROM t ORDER BY x FETCH 2 ROWS"
                   + " ONLY) ORDER BY y");

        for (String sql : new String[]{ "UPDATE v SET x = 1", "DELETE FROM v",
                                        "INSERT INTO v VALUES (9, 9, 9)" }) {
            try {
                st.execute(sql);
                fail(sql);
            } catch (SQLException e) {
                assertEquals("42545", e.getSQLState());
            }
        }
    }
}
