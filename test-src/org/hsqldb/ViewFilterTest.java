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
 * The FILTER of the rights to a view is used for the rows and the columns of
 * the view, also when the query of the view is merged into the statement.
 */
public class ViewFilterTest extends TestCase {

    private static final String url = "jdbc:hsqldb:mem:viewfiltertest";

    // the views have the columns id, x, y in this or another order
    private static final String[][] views = {
        { "CREATE VIEW v AS SELECT * FROM t" },
        { "CREATE VIEW v(x, y, id) AS SELECT y, x, id FROM t" },
        { "CREATE VIEW v(id, x, y) AS SELECT k, c, d FROM b" },
        { "CREATE VIEW v(id, x, y) AS SELECT k, c, d FROM b WHERE w = 1" },
        { "CREATE VIEW v(id, x, y) AS SELECT k, c, d FROM b"
          + " WHERE w = 1 OR k IN (SELECT i FROM f)" },
        { "CREATE VIEW v(y, x, id) AS SELECT c + d, d * 2, k FROM b" },
        { "CREATE VIEW v(x, id, y) AS SELECT CASE WHEN w = 1 THEN c END, k,"
          + " 1 FROM b" },
        { "CREATE VIEW v(id, y, x) AS SELECT k,"
          + " (SELECT MAX(i) FROM f WHERE i <= d + 2), c FROM b" },
        { "CREATE VIEW v(id, x, y) AS SELECT k, c, c FROM b" },
        { "CREATE VIEW n(d, k, c) AS SELECT c, d, k FROM b WHERE w = 1",
          "CREATE VIEW v(id, y, x) AS SELECT c, k, d FROM n q WHERE q.c > 0" },
        { "CREATE VIEW n(d, k, c) AS SELECT c + 1, d, k FROM b",
          "CREATE VIEW v(id, y, x) AS SELECT c, k + d, d - 1 FROM n" },
        { "CREATE VIEW v(id, x, y) AS SELECT * FROM"
          + " (SELECT k, d, c FROM b WHERE w = 1) q" },
        { "CREATE VIEW v(x, y, id) AS SELECT DISTINCT c, d, c * d FROM b" },
        { "CREATE VIEW v(x, y, id) AS SELECT c, COUNT(*), SUM(k) FROM b"
          + " GROUP BY c" },
        { "CREATE VIEW v(x, y, id) AS SELECT c, d, k FROM b WHERE w = 1"
          + " UNION SELECT d, c, k + 20 FROM b" },
        { "CREATE VIEW v(x, y, id) AS SELECT b.c, t.y, k FROM b"
          + " LEFT JOIN t ON b.k = t.id AND t.x = 1" },
        { "CREATE VIEW v(x, y, id) AS SELECT b.c, t.y, k FROM b, t"
          + " WHERE b.k = t.id" },
        { "CREATE VIEW v(x, y, id) AS SELECT c, d, k FROM b"
          + " ORDER BY k DESC LIMIT 5" },
        { "CREATE VIEW v(x, y, id) AS VALUES (1, 1, 1), (2, 3, 4), (3, 2, 1)" }
    };
    private static final String[] filters = {
        "x < 3", "y IN (1, 2)", "x = 1 OR y = 3", "x IS NULL", "v.id > 3",
        "x + y > 3", "EXISTS (SELECT 1 FROM f WHERE i = 6) AND x <> 2",
        "id NOT IN (SELECT i + 1 FROM f)"
    };

    // # is the view, with the FILTER for the owner
    private static final String[] queries = {
        "SELECT * FROM # v", "SELECT y FROM # v", "SELECT 1 FROM # v",
        "SELECT COUNT(*) FROM # v", "SELECT COUNT(x), MAX(y) FROM # v",
        "SELECT x, COUNT(*) FROM # v GROUP BY x HAVING COUNT(*) > 1",
        "SELECT DISTINCT y FROM # v", "SELECT q.* FROM # q",
        "SELECT q.b, q.a FROM # q(a, b, c) WHERE q.a = 1",
        "SELECT * FROM # v WHERE id = 3",
        "SELECT * FROM # v WHERE x = 3 OR y = 1",
        "SELECT * FROM # v WHERE id IN (1, 3, 5, 9)",
        "SELECT * FROM # v WHERE x > 1 AND y IN (SELECT i FROM f)",
        "SELECT v.x, w.y FROM # v JOIN # w ON v.id = w.id",
        "SELECT v.x, w.y FROM # v LEFT JOIN # w ON v.id = w.id + 1",
        "SELECT v.x, w.y FROM # v RIGHT JOIN # w ON v.id = w.id + 1",
        "SELECT v.x, w.y FROM # v FULL JOIN # w ON v.id = w.id + 1",
        "SELECT i, x FROM f LEFT JOIN # v ON i = id",
        "SELECT i, x FROM # v RIGHT JOIN f ON i = id AND x < 3",
        "SELECT * FROM (SELECT y, id FROM # v) d(id, x) WHERE x > 1",
        "SELECT * FROM (SELECT * FROM # v WHERE x > 1) d",
        "SELECT * FROM (SELECT y + 1, x FROM # v) d(x, y) WHERE x > 2",
        "SELECT i, (SELECT MAX(x) FROM # v WHERE id >= i) FROM f",
        "SELECT i FROM f WHERE EXISTS (SELECT 1 FROM # v WHERE v.id = i)",
        "SELECT i FROM f WHERE i NOT IN (SELECT id FROM # v)",
        "SELECT i, x FROM f, LATERAL (SELECT x FROM # v WHERE v.id = i) l",
        "SELECT x FROM # v UNION ALL SELECT y FROM # v",
        "SELECT id FROM # v EXCEPT SELECT i FROM f",
        "WITH q(a, b) AS (SELECT y, x FROM # v) SELECT b FROM q WHERE a > 1",
        "SELECT * FROM # v ORDER BY id DESC, x, y FETCH 3 ROWS ONLY",
        "SELECT f.i, v.y FROM # v NATURAL JOIN (SELECT i AS id, i FROM f) f"
    };

    //
    private Connection connection;
    private Statement  st;
    private Connection userConnection;
    private Statement  user;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(url, "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE f(i INT PRIMARY KEY)");
        st.execute("INSERT INTO f VALUES (1), (3), (6), (9), (14)");
        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, y INT)");
        st.execute("CREATE INDEX ix ON t(x)");
        st.execute("CREATE TABLE b(w INT DEFAULT 1, d INT, c INT,"
                   + " k INT PRIMARY KEY)");
        st.execute("CREATE INDEX ic ON b(c)");

        int id = 0;

        for (int x = 1; x < 4; x++) {
            for (int y = 1; y < 4; y++) {
                st.execute("INSERT INTO t VALUES (" + ++id + ", " + x + ", "
                           + y + ")");
            }
        }

        st.execute("INSERT INTO t VALUES (10, NULL, 1), (11, 1, NULL)");
        st.execute("INSERT INTO b SELECT 1, y, x, id FROM t");
        st.execute("INSERT INTO b VALUES (0, 1, 2, 12), (0, 2, 1, 14)");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("CREATE ROLE r");
        st.execute("GRANT r TO u");
        st.execute("GRANT SELECT ON f TO r");

        userConnection = DriverManager.getConnection(url, "U", "u");
        user           = userConnection.createStatement();
    }

    protected void tearDown() throws Exception {

        userConnection.close();
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private static List<String> rows(
            Statement s,
            String sql)
            throws SQLException {

        List<String> list = new ArrayList<>();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                StringBuilder sb = new StringBuilder();

                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(' ');
                }

                list.add(sb.toString());
            }
        } catch (SQLException e) {
            throw new SQLException(sql, e);
        }

        Collections.sort(list);

        return list;
    }

    private void createView(String[] view) throws SQLException {
        for (String sql : view) {
            st.execute(sql);
        }
    }

    private void dropView() throws SQLException {
        st.execute("DROP VIEW v");
        st.execute("DROP VIEW n IF EXISTS");
    }

    public void testQueries() throws Exception {

        int fewer = 0;

        for (String[] view : views) {
            createView(view);

            for (String filter : filters) {
                st.execute("GRANT SELECT ON v FILTER (WHERE " + filter
                           + ") TO r");

                String filtered = "(SELECT * FROM v WHERE " + filter + ")";

                for (String query : queries) {
                    List<String> expected = rows(st, query.replace("#",
                        filtered));
                    String       sql      = query.replace("#", "v");

                    assertEquals(view[view.length - 1] + ", " + filter + ": "
                                 + query, expected, rows(user, sql));

                    try (PreparedStatement ps =
                            userConnection.prepareStatement(sql)) {
                        try (ResultSet rs = ps.executeQuery()) {
                            int count = 0;

                            while (rs.next()) {
                                count++;
                            }

                            assertEquals(sql, expected.size(), count);
                        }
                    }

                    if (!expected.equals(rows(st, sql))) {
                        fewer++;
                    }
                }

                st.execute("REVOKE SELECT ON v FROM r RESTRICT");
            }

            dropView();
        }

        assertTrue(String.valueOf(fewer), fewer > 2000);
    }

    /**
     * Another FILTER for some columns, the rights of several roles, and the
     * rights to a view and to the view on which it is based.
     */
    public void testSeveralRights() throws Exception {

        st.execute("CREATE VIEW n(p, q, r) AS SELECT d, k, c FROM b");
        st.execute("CREATE VIEW v(id, x, y) AS SELECT q, r, p FROM n");
        st.execute("CREATE ROLE r2");
        st.execute("GRANT r2 TO u");

        // the rows of one role or of the other
        st.execute("GRANT SELECT ON v FILTER (WHERE x = 1) TO r");
        st.execute("GRANT SELECT ON v FILTER (WHERE y = 1) TO r2");
        assertEquals(rows(st, "SELECT * FROM v WHERE x = 1 OR y = 1"),
                     rows(user, "SELECT * FROM v"));

        // both views in one statement, each with its own FILTER
        st.execute("GRANT SELECT ON n FILTER (WHERE q < 5) TO r");
        assertEquals(
            rows(st, "SELECT * FROM v, n WHERE id = q AND q < 5"
                 + " AND (x = 1 OR y = 1)"),
            rows(user, "SELECT * FROM v, n WHERE id = q"));
        assertEquals(rows(st, "SELECT * FROM n WHERE q < 5"),
                     rows(user, "SELECT * FROM n"));
        st.execute("REVOKE SELECT ON v FROM r2 RESTRICT");
        assertEquals(rows(st, "SELECT * FROM v WHERE x = 1"),
                     rows(user, "SELECT * FROM v"));

        // a FILTER that is changed, and a right to some columns
        st.execute("REVOKE SELECT ON v FROM r RESTRICT");
        st.execute("GRANT SELECT(id, y) ON v FILTER (WHERE y = 3) TO r");
        assertEquals(rows(st, "SELECT y, id FROM v WHERE y = 3"),
                     rows(user, "SELECT y, id FROM v"));

        try {
            user.executeQuery("SELECT x FROM v");
            fail();
        } catch (SQLException e) {
            assertEquals("42501", e.getSQLState());
        }

        // the user has no right to the table
        try {
            user.executeQuery("SELECT * FROM b");
            fail();
        } catch (SQLException e) {
            assertEquals("42501", e.getSQLState());
        }
    }

    public void testResultSets() throws Exception {

        connection.setAutoCommit(false);
        userConnection.setAutoCommit(false);

        int refused = 0;

        for (int i = 0; i < 4; i++) {
            createView(views[i]);

            for (String filter : filters) {
                st.execute("GRANT SELECT ON v TO r");
                st.execute("GRANT INSERT, UPDATE, DELETE ON v FILTER (WHERE "
                           + filter + ") TO r");
                connection.commit();

                for (int id = 1; id < 12; id++) {
                    for (int action = 0; action < 4; action++) {
                        String expected = change(st, filter, id, action, null);

                        connection.rollback();

                        String result = change(user, null, id, action, filter);

                        userConnection.rollback();
                        assertEquals(views[i][0] + ", " + filter + ": " + id
                                     + ' ' + action, expected, result);

                        if (result.startsWith("4")) {
                            refused++;
                        }
                    }
                }

                st.execute("REVOKE ALL ON v FROM r RESTRICT");
            }

            dropView();
        }

        assertTrue(String.valueOf(refused), refused > 300);
    }

    /**
     * Changes the row with the id in a ResultSet and returns the rows, or the
     * SQLSTATE. With a FILTER, the result is what the user with it should get.
     */
    private String change(
            Statement s,
            String filter,
            int id,
            int action,
            String userFilter)
            throws SQLException {

        if (filter != null && action != 0
                && rows(s, "SELECT 1 FROM v WHERE id = " + id + " AND ("
                        + filter + ")").isEmpty()) {
            return "42501";
        }

        try (Statement updatable = s.getConnection().createStatement(
                ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE);
                ResultSet rs = updatable.executeQuery(
                    "SELECT y, id, x FROM v WHERE id = " + id)) {
            assertTrue(rs.next());

            switch (action) {

                case 0 :
                    rs.moveToInsertRow();
                    rs.updateInt("id", id + 100);
                    rs.updateInt("x", id % 3 + 1);
                    rs.updateInt("y", id % 4);
                    rs.insertRow();
                    break;

                case 1 :
                    rs.updateInt("x", id % 3 + 1);
                    rs.updateRow();
                    break;

                case 2 :
                    rs.updateInt("y", 3);
                    rs.updateInt("x", 1);
                    rs.updateRow();
                    break;

                case 3 :
                    rs.deleteRow();
                    break;
            }
        } catch (SQLException e) {
            if (userFilter == null) {
                throw e;
            }

            return e.getSQLState();
        }

        if (filter != null && action != 3) {
            int newId = action == 0
                        ? id + 100
                        : id;

            if (rows(s, "SELECT 1 FROM v WHERE id = " + newId + " AND ("
                     + filter + ")").isEmpty()) {
                return "44000";
            }
        }

        return rows(s, "SELECT id, x, y FROM v").toString();
    }
}
