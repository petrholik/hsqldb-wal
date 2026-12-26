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
 * Statement.setMaxRows() and SET MAXROWS return the first rows of the result of
 * each kind of query, also when the rows are not kept in memory.
 */
@ForSubject(QueryExpression.class)
public class MaxRowsTest extends TestCase {

    // the queries with ORDER BY sort all the rows without ties
    private static final String[] ordered = {
        "SELECT * FROM t ORDER BY id", "SELECT * FROM t ORDER BY x DESC",
        "SELECT x, id FROM t ORDER BY x LIMIT 5",
        "SELECT x FROM t ORDER BY x OFFSET 3 ROWS",
        "SELECT DISTINCT y FROM t ORDER BY y DESC",
        "SELECT y, COUNT(*) FROM t GROUP BY y ORDER BY y DESC",
        "SELECT * FROM t WHERE x > 2 ORDER BY y, id",
        "SELECT id, x FROM t UNION SELECT id + 10, x FROM t ORDER BY x DESC,"
        + " id",
        "SELECT id, x FROM t UNION ALL SELECT id + 10, x FROM t ORDER BY x DESC,"
        + " id",
        "SELECT id, x FROM t UNION ALL SELECT id + 10, x FROM t ORDER BY x, id"
        + " DESC",
        "SELECT id, x FROM t UNION ALL SELECT id + 10, x FROM t ORDER BY id DESC"
        + " LIMIT 5",
        "SELECT id, x FROM t UNION ALL SELECT id + 10, x FROM t ORDER BY id"
        + " LIMIT 5 OFFSET 6",
        "SELECT id FROM t EXCEPT SELECT x FROM t WHERE y = 1 ORDER BY id DESC",
        "SELECT id FROM t INTERSECT SELECT x FROM t ORDER BY id DESC",
        "SELECT id FROM t UNION ALL SELECT x + 10 FROM t UNION ALL SELECT y + 20"
        + " FROM t WHERE id = 1 ORDER BY id DESC",
        "(SELECT * FROM t ORDER BY x LIMIT 5) ORDER BY id",
        "(SELECT * FROM t ORDER BY x LIMIT 5) ORDER BY x DESC LIMIT 3",
        "(SELECT id FROM t ORDER BY id DESC LIMIT 4) UNION ALL (SELECT x + 10"
        + " FROM t ORDER BY x) ORDER BY id DESC",
        "SELECT id AS a, x AS b FROM t UNION CORRESPONDING BY (a) SELECT id + 10"
        + " AS a, x AS c FROM t ORDER BY a DESC",
        "WITH q AS (SELECT id, x FROM t UNION ALL SELECT id + 10, x FROM t)"
        + " SELECT * FROM q ORDER BY id DESC",
        "WITH RECURSIVE r(n) AS (VALUES (1) UNION ALL SELECT n + 1 FROM r WHERE"
        + " n < 9) SELECT * FROM r ORDER BY n DESC",
        "SELECT * FROM (SELECT id FROM t UNION ALL SELECT id + 10 FROM t) q"
        + " ORDER BY id DESC"
    };
    private static final String[] unordered = {
        "SELECT * FROM t", "SELECT * FROM t LIMIT 5", "SELECT COUNT(*) FROM t",
        "SELECT DISTINCT y FROM t", "SELECT y, SUM(x) FROM t GROUP BY y",
        "SELECT id FROM t UNION SELECT id + 10 FROM t",
        "SELECT id FROM t UNION ALL SELECT id + 10 FROM t",
        "SELECT id FROM t UNION ALL SELECT id + 10 FROM t OFFSET 9 ROWS",
        "SELECT id FROM t UNION ALL SELECT id + 10 FROM t LIMIT 4 OFFSET 6",
        "SELECT id FROM t EXCEPT SELECT x FROM t WHERE y = 1",
        "SELECT id FROM t EXCEPT ALL SELECT x FROM t WHERE y = 1",
        "SELECT id FROM t INTERSECT SELECT x FROM t",
        "SELECT id FROM t INTERSECT ALL SELECT x FROM t",
        "(SELECT id FROM t UNION ALL SELECT id + 10 FROM t) INTERSECT"
        + " SELECT id + 10 FROM t",
        "(SELECT id FROM t LIMIT 6) LIMIT 5",
        "SELECT id FROM t WHERE id > 90 UNION ALL SELECT id FROM t",
        "VALUES (1), (2), (3), (4), (5)",
        "SELECT a.id, b.id FROM t a, t b WHERE a.id < 4"
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:maxrowstest",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, y INT)");
        st.execute("CREATE INDEX ix ON t(x)");
        st.execute("INSERT INTO t VALUES (1, 5, 1), (2, 1, 2), (3, 7, 1),"
                   + " (4, 3, 3), (5, 6, 2), (6, 2, 1), (7, 4, 3)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private static List<String> rows(ResultSet rs) throws SQLException {

        List<String> list  = new ArrayList<>();
        int          count = rs.getMetaData().getColumnCount();

        while (rs.next()) {
            StringBuilder sb = new StringBuilder();

            for (int i = 1; i <= count; i++) {
                sb.append(rs.getString(i)).append(' ');
            }

            list.add(sb.toString());
        }

        rs.close();

        return list;
    }

    private void check(
            String sql,
            boolean isOrdered,
            int max,
            List<String> all,
            List<String> rows) {

        String message = sql + " max " + max + ": " + rows + " of " + all;

        assertEquals(message, max == 0
                              ? all.size()
                              : Math.min(max, all.size()), rows.size());

        if (isOrdered) {
            assertEquals(message, all.subList(0, rows.size()), rows);
        } else {
            List<String> rest = new ArrayList<>(all);

            for (String row : rows) {
                assertTrue(message, rest.remove(row));
            }
        }
    }

    private void check(String[] queries, boolean isOrdered) throws Exception {

        // 0 is all the rows in memory
        for (int memory = 0; memory < 5; memory += 2) {
            st.execute("SET SESSION RESULT MEMORY ROWS " + memory);

            for (String sql : queries) {
                st.setMaxRows(0);

                List<String> all = rows(st.executeQuery(sql));

                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    for (int max = 0; max < 17; max++) {
                        st.setMaxRows(max);
                        check(sql, isOrdered, max, all,
                              rows(st.executeQuery(sql)));
                        ps.setMaxRows(max);
                        check(sql, isOrdered, max, all,
                              rows(ps.executeQuery()));

                        if (max % 4 == 1) {
                            ps.setFetchSize(2);
                            check(sql, isOrdered, max, all,
                                  rows(ps.executeQuery()));
                            ps.setFetchSize(0);
                        }
                    }
                }

                // for the next statement only
                st.setMaxRows(0);
                st.execute("SET MAXROWS 3");
                check(sql, isOrdered, 3, all, rows(st.executeQuery(sql)));
                check(sql, isOrdered, 0, all, rows(st.executeQuery(sql)));
            }
        }
    }

    public void testOrdered() throws Exception {
        check(ordered, true);
    }

    public void testUnordered() throws Exception {
        check(unordered, false);
    }

    /** a value that is not one row, and a value of a union */
    public void testScalar() throws Exception {

        String sql = "SELECT id, (SELECT x FROM t a WHERE a.id = t.id UNION ALL"
                     + " SELECT y FROM t b WHERE b.id = t.id + ? ORDER BY 1"
                     + " DESC#) FROM t WHERE id < 3 ORDER BY id";

        try (PreparedStatement ps = connection.prepareStatement(
                sql.replace("#", " LIMIT 1"))) {
            ps.setInt(1, 0);
            assertEquals("[1 5 , 2 2 ]", rows(ps.executeQuery()).toString());
            ps.setMaxRows(1);
            assertEquals("[1 5 ]", rows(ps.executeQuery()).toString());
        }

        try (PreparedStatement ps = connection.prepareStatement(
                sql.replace("#", ""))) {
            ps.setInt(1, 90);
            ps.setMaxRows(1);
            assertEquals("[1 5 ]", rows(ps.executeQuery()).toString());
            ps.setInt(1, 0);

            try {
                rows(ps.executeQuery());
                fail();
            } catch (SQLException e) {
                assertEquals("21000", e.getSQLState());
            }
        }
    }

    /** no rows for LIMIT 0 in the modes of MySQL and PostgreSQL */
    public void testZeroLimit() throws Exception {

        String[] queries = {
            "SELECT * FROM t LIMIT 0", "SELECT * FROM t ORDER BY y LIMIT 0",
            "SELECT * FROM t ORDER BY id LIMIT 0",
            "SELECT * FROM t ORDER BY y LIMIT 0 OFFSET 2",
            "SELECT DISTINCT y FROM t ORDER BY y LIMIT 0",
            "SELECT y, COUNT(*) FROM t GROUP BY y LIMIT 0",
            "SELECT id FROM t UNION SELECT x FROM t LIMIT 0",
            "SELECT id FROM t UNION ALL SELECT x FROM t ORDER BY id LIMIT 0"
        };

        for (int memory = 0; memory < 5; memory += 2) {
            st.execute("SET SESSION RESULT MEMORY ROWS " + memory);

            for (String mode : new String[]{ "MYS", "PGS" }) {
                st.execute("SET DATABASE SQL SYNTAX " + mode + " TRUE");

                for (String sql : queries) {
                    assertEquals(sql + mode + memory, "[]",
                                 rows(st.executeQuery(sql)).toString());
                }

                st.execute("SET DATABASE SQL SYNTAX " + mode + " FALSE");
            }

            for (String sql : queries) {
                assertEquals(sql,
                             rows(st.executeQuery(sql.replace("LIMIT 0",
                                 "LIMIT 99"))),
                             rows(st.executeQuery(sql)));
            }
        }
    }
}
