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
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Changes of the rows of a table by a user whose rights have a FILTER. Each
 * statement is executed by such a user, and by the owner with the conditions
 * of the filters, which are in the comments of the statement.
 */
@ForSubject(StatementDML.class)
public class RowFilterChangeTest extends TestCase {

    private static final String url = "jdbc:hsqldb:mem:rowfilterchangetest";

    // null is a right to all the rows
    private static final String[] filters = {
        null, "x < 3", "y IN (1, 2)", "x = 1 OR y = 3",
        "EXISTS (SELECT 1 FROM f WHERE i = 6) AND x <> 2",
        "id NOT IN (SELECT i + 1 FROM f)"
    };

    // # is the table, A is the FILTER for the change, S the one for SELECT
    private static final String[] statements = {
        "UPDATE # SET y = 2 /*WHERE A*/",
        "UPDATE # SET x = x + 1 /*WHERE A*/",
        "UPDATE # SET y = 1 WHERE id = 3 /*AND A*/",
        "UPDATE # SET y = 3, x = 1 WHERE id IN (2, 3, 5) /*AND A*/",
        "UPDATE # SET y = 3 WHERE /*(*/ x = 3 OR id = 1 /*) AND A*/",
        "UPDATE # q SET x = 2 WHERE q.y IN (1, 3) AND q.id IN (1, 2, 6)"
        + " /*AND A*/",
        "UPDATE # SET x = y WHERE id IN (SELECT i FROM f) /*AND A*/",
        "UPDATE # q SET y = (SELECT MAX(i) FROM f WHERE i <= q.x)"
        + " WHERE x > 1 /*AND A*/",
        "UPDATE # SET y = 2 WHERE EXISTS (SELECT 1 FROM f WHERE i = x)"
        + " /*AND A*/",
        "UPDATE # SET x = 1 WHERE id IN (1, 2, 3, 4) AND x IN (1, 3)"
        + " AND y IN (SELECT i FROM f) /*AND A*/",
        "DELETE FROM # /*WHERE A*/",
        "DELETE FROM # WHERE id = 1 /*AND A*/",
        "DELETE FROM # WHERE id IN (1, 2, 3) /*AND A*/",
        "DELETE FROM # WHERE /*(*/ x = 3 OR id = 1 /*) AND A*/",
        "DELETE FROM # q WHERE q.x IN (1, 3) AND q.id IN (1, 2, 6) /*AND A*/",
        "DELETE FROM # WHERE id IN (SELECT i FROM f) /*AND A*/",
        "DELETE FROM # WHERE NOT EXISTS (SELECT 1 FROM f WHERE i = y)"
        + " /*AND A*/",
        "INSERT INTO #(id, x, y) VALUES (20, 1, 2)",
        "INSERT INTO #(id, x, y) VALUES (20, 1, 1), (21, 3, 3)",
        "INSERT INTO #(id, y) VALUES (20, 1)",
        "INSERT INTO #(id, x, y) SELECT i + 20, i, i FROM f WHERE i IN (1, 3)",
        "MERGE INTO # q USING f ON q.id = f.i /*AND S*/"
        + " WHEN MATCHED /*AND A*/ THEN UPDATE SET y = 2",
        "MERGE INTO # q USING f ON q.id = f.i AND q.id IN (1, 2, 3) /*AND S*/"
        + " WHEN MATCHED AND q.x < 9 /*AND A*/ THEN DELETE",
        "MERGE INTO # q USING (VALUES (1, 2), (20, 1)) s(n, m) ON q.id = s.n"
        + " /*AND S*/ WHEN MATCHED /*AND A*/ THEN UPDATE SET x = s.m"
        + " WHEN NOT MATCHED THEN INSERT (id, x, y) VALUES (s.n, s.m, s.m)"
    };

    // the table of the rows, and the views v with the columns id, x, y
    private static final String[][] views = {
        { "t", "CREATE VIEW v(x, y, id) AS SELECT y, x, id FROM t" },
        { "t", "CREATE VIEW v AS SELECT id, y AS x, x AS y FROM t"
          + " WHERE id IN (SELECT i FROM f) OR y < 3 WITH CHECK OPTION" },
        { "b", "CREATE VIEW v(id, x, y) AS SELECT k, c, d FROM b WHERE w = 1" },
        { "b", "CREATE VIEW n(d, k, i, c) AS SELECT w, c, k, d FROM b",
          "CREATE VIEW v(id, y, x) AS SELECT i, c, k FROM n q WHERE d = 1" },
        { "b", "CREATE VIEW v(id, y, x, z) AS SELECT k, d, c, c + d FROM b"
          + " WHERE w = 1" },
        { "b", "CREATE VIEW v(id, x, y) AS SELECT k, c, d FROM b WHERE w = 1",
          "CREATE TRIGGER vi INSTEAD OF INSERT ON v REFERENCING NEW ROW AS n"
          + " FOR EACH ROW INSERT INTO b(k, c, d) VALUES (n.id, n.x, n.y)",
          "CREATE TRIGGER vu INSTEAD OF UPDATE ON v REFERENCING NEW ROW AS n"
          + " OLD ROW AS o FOR EACH ROW UPDATE b SET c = n.x, d = n.y"
          + " WHERE k = o.id",
          "CREATE TRIGGER vd INSTEAD OF DELETE ON v REFERENCING OLD ROW AS o"
          + " FOR EACH ROW DELETE FROM b WHERE k = o.id" }
    };

    // the table or view that is changed, and the table of its rows
    private String name  = "t";
    private String table = "t";

    //
    private Connection connection;
    private Statement  st;
    private Connection userConnection;
    private Statement  user;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(url, "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE f(i INT PRIMARY KEY)");
        st.execute("INSERT INTO f VALUES (1), (3), (6), (9)");
        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, y INT)");
        st.execute("CREATE INDEX ix ON t(x)");

        int id = 0;

        for (int x = 1; x < 4; x++) {
            for (int y = 1; y < 4; y++) {
                st.execute("INSERT INTO t VALUES (" + ++id + ", " + x + ", "
                           + y + ")");
            }
        }

        st.execute("INSERT INTO t VALUES (10, NULL, 1), (11, 1, NULL)");
        st.execute("CREATE TABLE b(w INT DEFAULT 1, d INT, c INT,"
                   + " k INT PRIMARY KEY)");
        st.execute("CREATE INDEX ib ON b(c)");
        st.execute("INSERT INTO b(k, c, d) SELECT * FROM t");
        st.execute("INSERT INTO b VALUES (0, 1, 1, 90), (0, 3, 2, 91)");
        st.execute("CREATE TABLE backup_t AS (SELECT * FROM t) WITH DATA");
        st.execute("CREATE TABLE backup_b AS (SELECT * FROM b) WITH DATA");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("CREATE ROLE r");
        st.execute("GRANT r TO u");
        st.execute("GRANT SELECT ON f TO r");

        userConnection = DriverManager.getConnection(url, "U", "u");
        user           = userConnection.createStatement();

        connection.setAutoCommit(false);
        userConnection.setAutoCommit(false);
    }

    protected void tearDown() throws Exception {

        userConnection.close();
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    /**
     * The FILTER uses the names of the view. They may be those of other columns
     * of the table.
     */
    public void testViews() throws Exception {

        for (String[] view : views) {
            for (int i = 1; i < view.length; i++) {
                st.execute(view[i]);
            }

            name  = "v";
            table = view[0];

            testChanges();
            testSelectFilters();
            st.execute("DROP VIEW v CASCADE");
            st.execute("DROP VIEW n IF EXISTS");
        }
    }

    public void testChanges() throws Exception {

        int refused = 0;
        int changed = 0;

        for (String filter : filters) {
            st.execute("GRANT SELECT ON " + name + " TO r");
            st.execute("GRANT INSERT, UPDATE, DELETE ON " + name
                       + (filter == null
                          ? ""
                          : " FILTER (WHERE " + filter + ")") + " TO r");

            for (String statement : statements) {
                String expected = expected(statement, null, filter);

                assertEquals(filter + ": " + statement, expected,
                             change(userConnection, user,
                                    statement.replace("#", name)));

                if (expected.startsWith("44000")) {
                    refused++;
                } else if (!expected.startsWith("0")
                           && !expected.startsWith("42545")) {
                    changed++;
                }
            }

            st.execute("REVOKE ALL ON " + name + " FROM r RESTRICT");
        }

        assertTrue(refused + " " + changed, refused > 10 && changed > 70);
    }

    /**
     * The rows that are changed must be accessible with the SELECT right too.
     * It limits also the new rows, unless the right of the change has a FILTER.
     */
    public void testSelectFilters() throws Exception {

        for (String selectFilter : filters) {
            if (selectFilter == null) {
                continue;
            }

            for (String filter : filters) {
                st.execute("GRANT SELECT ON " + name + " FILTER (WHERE "
                           + selectFilter + ") TO r");
                st.execute("GRANT INSERT, UPDATE, DELETE ON " + name
                           + (filter == null
                              ? ""
                              : " FILTER (WHERE " + filter + ")") + " TO r");

                for (String statement : statements) {
                    assertEquals(
                        selectFilter + ", " + filter + ": " + statement,
                        expected(statement, selectFilter, filter),
                        change(userConnection, user,
                               statement.replace("#", name)));
                }

                st.execute("REVOKE ALL ON " + name + " FROM r RESTRICT");
            }
        }
    }

    /**
     * The referential actions change the rows of the same table which the user
     * cannot access, like those of another table.
     */
    public void testReferentialActions() throws Exception {

        for (String table : new String[]{ "s", "c" }) {
            for (String filter : new String[]{ "", " FILTER (WHERE x = 1)" }) {
                st.execute("CREATE TABLE s(id INT PRIMARY KEY, x INT)");

                if (table.equals("s")) {
                    st.execute("ALTER TABLE s ADD COLUMN pid INT");
                } else {
                    st.execute("CREATE TABLE c(id INT PRIMARY KEY, x INT,"
                               + " pid INT)");
                }

                st.execute("ALTER TABLE " + table + " ADD FOREIGN KEY (pid)"
                           + " REFERENCES s(id) ON UPDATE CASCADE"
                           + " ON DELETE SET NULL");
                st.execute("INSERT INTO s(id, x) VALUES (1, 1), (2, 1), (3, 2)");
                st.execute("INSERT INTO " + table + "(id, x, pid) VALUES"
                           + " (4, 2, 1), (5, 2, 2)");
                st.execute("GRANT SELECT ON s" + filter + " TO r");
                st.execute("GRANT UPDATE, DELETE ON s FILTER (WHERE x = 1)"
                           + " TO r");
                connection.commit();
                user.execute("UPDATE s SET id = 11 WHERE id = 1");
                user.execute("DELETE FROM s WHERE id = 2");
                assertEquals(0, user.executeUpdate(
                    "UPDATE s SET id = 6 WHERE id = 3"));
                assertEquals(0, user.executeUpdate("DELETE FROM s WHERE x = 2"));

                try {
                    user.execute("UPDATE s SET id = 12, x = 2");
                    fail();
                } catch (SQLException e) {
                    assertEquals("44000", e.getSQLState());
                }

                userConnection.commit();

                try (ResultSet rs = st.executeQuery(
                        "SELECT id, pid FROM " + table
                        + " WHERE id IN (4, 5) ORDER BY id")) {
                    rs.next();
                    assertEquals(11, rs.getInt(2));
                    rs.next();
                    assertNull(rs.getString(2));
                }

                st.execute("DROP TABLE IF EXISTS c");
                st.execute("DROP TABLE s");
                connection.commit();
            }
        }
    }

    /**
     * Returns the result of the owner, with the conditions of the filters of
     * the SELECT right and of the right to change the rows.
     */
    private String expected(
            String statement,
            String selectFilter,
            String filter)
            throws SQLException {

        String sql = statement.replace("#", name).replace("/*", "").replace(
            "*/", "").replaceAll(
            "\\bA\\b", condition(selectFilter) + " AND "
            + condition(filter)).replaceAll(
            "\\bS\\b", condition(selectFilter));
        String check = filter == null
                       ? selectFilter
                       : filter;

        connection.rollback();

        List<String> before = rows(st);

        try {
            int          count = st.executeUpdate(sql);
            List<String> after = rows(st);

            for (String row : after) {
                if (before.contains(row)) {
                    continue;
                }

                try (ResultSet rs = st.executeQuery(
                        "SELECT id FROM " + name + " WHERE id = "
                        + row.substring(0, row.indexOf(' ')) + " AND "
                        + condition(check))) {
                    if (!rs.next()) {
                        return "44000 " + before;
                    }
                }
            }

            return count + " " + after;
        } catch (SQLException e) {
            // no INSERT into a view with a computed column
            assertFalse(sql + ": " + e,
                        e.getSQLState().startsWith("42")
                        && !e.getSQLState().equals("42545"));

            return e.getSQLState() + ' ' + before;
        } finally {
            connection.rollback();
        }
    }

    private static String condition(String filter) {
        return filter == null
               ? "TRUE"
               : "(" + filter + ")";
    }

    /** the result of the statement and the rows, which are then set back */
    private String change(
            Connection c,
            Statement s,
            String sql)
            throws SQLException {

        String result;

        try {
            result = s.executeUpdate(sql) + " ";
        } catch (SQLException e) {
            result = e.getSQLState() + ' ';

            if (e.getSQLState().startsWith("S1")
                    || e.getSQLState().startsWith("42")
                       && !e.getSQLState().equals("42545")) {
                result = sql + ": " + e;
            }
        }

        try {

            // the user may be unable to see all the rows
            c.commit();

            result += rows(st);
        } finally {
            connection.commit();
            st.execute("DELETE FROM " + table);
            st.execute("INSERT INTO " + table + " SELECT * FROM backup_"
                       + table);
            connection.commit();
        }

        return result;
    }

    private List<String> rows(Statement s) throws SQLException {

        List<String> list = new ArrayList<>();

        try (ResultSet rs = s.executeQuery(
                "SELECT id, x, y FROM " + name + " ORDER BY id")) {
            while (rs.next()) {
                list.add(rs.getInt(1) + " " + rs.getString(2) + " "
                         + rs.getString(3));
            }
        }

        return list;
    }
}
