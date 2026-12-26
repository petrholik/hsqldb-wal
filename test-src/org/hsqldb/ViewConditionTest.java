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

import junit.framework.TestCase;

/**
 * The conditions of a statement are added to the query of a view. This must
 * not change the view for the statements that come later.
 */
public class ViewConditionTest extends TestCase {

    private static final String[] views = {
        "SELECT k, d, c FROM b", "SELECT k, d, c FROM b WHERE d > 1 OR c = 1",
        "SELECT k, (SELECT MAX(i) FROM f WHERE i <= d + 2), c FROM b",
        "SELECT k, (SELECT MAX(i) FROM f), (SELECT MIN(i) FROM f WHERE i > c)"
        + " FROM b", "SELECT k, d, (SELECT i FROM f WHERE i = c) FROM b",
        "SELECT k, CASE WHEN EXISTS (SELECT 1 FROM f WHERE i = d) THEN d END,"
        + " c FROM b", "SELECT b.k, f.i, c FROM b LEFT JOIN f ON d = i",
        "SELECT DISTINCT k, d, c FROM b",
        "SELECT k, COUNT(*), MAX(c) FROM b, f WHERE i >= d GROUP BY k",
        "SELECT k, d, c FROM b ORDER BY k LIMIT 4",
        "SELECT k, d, c FROM b UNION SELECT i + 10, i, 1 FROM f",
        "SELECT a, m, n FROM w",
        "SELECT a, n, (SELECT COUNT(*) FROM f WHERE i > m) FROM w",
        "SELECT k, l.i, c FROM b, LATERAL (SELECT MAX(i) FROM f WHERE i <= d)"
        + " l(i)"
    };

    // # is the view or a table with its rows
    private static final String[] queries = {
        "SELECT * FROM #", "SELECT * FROM # WHERE y > 1",
        "SELECT * FROM # WHERE y = 3 AND x = 1", "SELECT * FROM # WHERE id = 3",
        "SELECT * FROM f, # v WHERE v.id = i",
        "SELECT * FROM # v, f WHERE v.id = i",
        "SELECT * FROM f, # v WHERE v.y = i",
        "SELECT * FROM f JOIN # v ON v.id = i AND v.y >= i",
        "SELECT * FROM f LEFT JOIN # v ON v.id = i",
        "SELECT i FROM f WHERE EXISTS (SELECT 1 FROM # v WHERE v.id = i)",
        "SELECT i FROM f WHERE EXISTS (SELECT 1 FROM # v WHERE v.y = i)",
        "SELECT i FROM f WHERE i IN (SELECT y FROM # v WHERE v.id > i)",
        "SELECT i, (SELECT MAX(y) FROM # v WHERE v.id = i) FROM f",
        "SELECT i, (SELECT x FROM # v WHERE v.id = i AND v.y > 0) FROM f",
        "WITH q(a, b) AS (SELECT y, x FROM #) SELECT b FROM q WHERE a > 1",
        "WITH q(a, b) AS (SELECT y, id FROM #) SELECT * FROM f, q WHERE a = i",
        "SELECT * FROM (SELECT y, id FROM #) q(a, b) WHERE a > 1",
        "SELECT * FROM f, (SELECT y, id FROM #) q(a, b) WHERE a = i",
        "SELECT * FROM (SELECT * FROM (SELECT * FROM #) q WHERE y > 1) r"
        + " WHERE id < 9",
        "SELECT * FROM # a, # b WHERE a.y = b.y AND a.id < 3",
        "SELECT * FROM f, LATERAL (SELECT y, x FROM # v WHERE v.id = i) l",
        "SELECT * FROM f, LATERAL (SELECT y FROM # v WHERE v.y > i) l",
        "SELECT y, COUNT(*) FROM # WHERE id > 1 GROUP BY y",
        "SELECT * FROM # WHERE y IN (SELECT i FROM f)",
        "SELECT * FROM # v WHERE EXISTS (SELECT 1 FROM f WHERE i = v.y)",
        "SELECT * FROM # v WHERE y > 1 UNION SELECT * FROM # v WHERE x > 1"
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:viewconditiontest",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE f(i INT PRIMARY KEY)");
        st.execute("INSERT INTO f VALUES (1), (3), (6), (9)");
        st.execute("CREATE TABLE b(d INT, c INT, k INT PRIMARY KEY)");
        st.execute("CREATE INDEX ib ON b(d)");
        st.execute("INSERT INTO b VALUES (1, 1, 1), (2, 1, 2), (3, 2, 3),"
                   + " (1, NULL, 6), (NULL, 3, 7), (3, 3, 9)");
        st.execute("CREATE VIEW w(m, n, a) AS SELECT d,"
                   + " (SELECT MAX(i) FROM f WHERE i < c + 1), k FROM b");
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
        Collections.sort(list);

        return list;
    }

    private List<String> rows(String sql) throws SQLException {
        try {
            return rows(st.executeQuery(sql));
        } catch (SQLException e) {
            throw new SQLException(sql, e);
        }
    }

    /** each query after each of the others */
    public void testViews() throws Exception {

        for (String view : views) {
            st.execute("CREATE VIEW v(id, y, x) AS " + view);
            st.execute("CREATE TABLE t AS (SELECT * FROM v) WITH DATA");

            List<List<String>>      expected = new ArrayList<>();
            List<PreparedStatement> prepared = new ArrayList<>();

            for (String query : queries) {
                expected.add(rows(query.replace("#", "t")));
                prepared.add(connection.prepareStatement(query.replace("#",
                    "v")));
            }

            for (int i = 0; i < queries.length; i++) {

                // the view is compiled again
                st.execute("DROP VIEW v");
                st.execute("CREATE VIEW v(id, y, x) AS " + view);

                for (int j = 0; j < queries.length; j++) {
                    for (int n : new int[]{ i, j }) {
                        assertEquals(view + ": " + queries[i] + "; "
                                     + queries[n], expected.get(n),
                                     rows(queries[n].replace("#", "v")));
                    }
                }

                assertEquals(view + ": " + queries[i], expected.get(i),
                             rows(prepared.get(i).executeQuery()));
            }

            for (PreparedStatement ps : prepared) {
                ps.close();
            }

            st.execute("DROP TABLE t");
            st.execute("DROP VIEW v");
        }
    }
}
