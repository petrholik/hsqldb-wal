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

/**
 * REPLACE and INSERT ... ON DUPLICATE KEY UPDATE change existing rows, which
 * needs the right to update them, with its FILTER.
 */
public class InsertDuplicateKeyRightsTest extends TestCase {

    private static final String url = "jdbc:hsqldb:mem:duplicatekeyrights";

    // the statement and the rights that it needs
    private static final String[][] statements = {
        { "INSERT INTO # VALUES (20, 1, 1)", "I" },
        { "INSERT IGNORE INTO # VALUES (1, 9, 9), (20, 1, 1)", "I" },
        { "REPLACE INTO # VALUES (1, 9, 9)", "IU" },
        { "REPLACE INTO # VALUES (20, 9, 9)", "IU" },
        { "REPLACE INTO #(id) VALUES (1)", "IU" },
        { "REPLACE INTO # SELECT i, i, i FROM f", "IU" },
        { "INSERT INTO # VALUES (1, 9, 9) ON DUPLICATE KEY UPDATE x = 7",
          "IU" },
        { "INSERT INTO # VALUES (20, 9, 9) ON DUPLICATE KEY UPDATE x = 7",
          "IU" },
        { "INSERT INTO #(id) VALUES (1) ON DUPLICATE KEY UPDATE x = NULL,"
          + " y = 5", "IU" },
        { "INSERT INTO # VALUES (1, 9, 8)"
          + " ON DUPLICATE KEY UPDATE x = VALUES(y) + VALUES(x)", "IU" },
        { "INSERT INTO # SELECT i, i, i FROM f ON DUPLICATE KEY UPDATE y = 7",
          "IU" },
        { "INSERT INTO # VALUES (1, 9, 9) ON DUPLICATE KEY UPDATE x = x + 1",
          "IUS" },
        { "INSERT INTO # VALUES (1, 9, 9)"
          + " ON DUPLICATE KEY UPDATE x = (SELECT MAX(z.y) FROM # z)", "IUS" }
    };

    // null is a right to all the rows
    private static final String[] filters = {
        null, "x < 3", "y IN (1, 2)", "x = 1 OR y = 3", "id > 5",
        "EXISTS (SELECT 1 FROM f WHERE i = 6) AND x <> 2",
        "id NOT IN (SELECT i + 1 FROM f)"
    };

    // the statement and the keys of the rows that exist
    private static final String[][] changes = {
        { "REPLACE INTO t VALUES (1, 1, 1)", "1" },
        { "REPLACE INTO t VALUES (2, 3, 3)", "2" },
        { "REPLACE INTO t(id, y) VALUES (8, 1)", "8" },
        { "REPLACE INTO t VALUES (20, 1, 2)", "" },
        { "REPLACE INTO t VALUES (20, 1, 2), (1, 1, 2), (3, 2, 2)", "1, 3" },
        { "REPLACE INTO t SELECT i, 1, i FROM f", "1, 3, 6, 9" },
        { "INSERT INTO t VALUES (1, 9, 9) ON DUPLICATE KEY UPDATE x = 1",
          "1" },
        { "INSERT INTO t VALUES (8, 9, 9) ON DUPLICATE KEY UPDATE x = 2",
          "8" },
        { "INSERT INTO t VALUES (6, 1, 2), (7, 2, 1), (21, 1, 1)"
          + " ON DUPLICATE KEY UPDATE x = VALUES(x), y = VALUES(y)", "6, 7" },
        { "INSERT INTO t VALUES (6, 1, 2), (1, 2, 1)"
          + " ON DUPLICATE KEY UPDATE x = y, y = x", "6, 1" },
        { "INSERT INTO t SELECT i, 1, 1 FROM f"
          + " ON DUPLICATE KEY UPDATE y = 1", "1, 3, 6, 9" },
        { "INSERT INTO t VALUES (1, 9, 9) ON DUPLICATE KEY UPDATE id = 30",
          "1" },
        { "INSERT IGNORE INTO t VALUES (1, 1, 1), (2, 3, 3), (20, 1, 2)", "" },
        { "INSERT IGNORE INTO t VALUES (2, 3, 3), (20, 3, 1)", "" }
    };

    //
    private Connection connection;
    private Statement  st;
    private Connection userConnection;
    private Statement  user;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(url, "SA", "");
        st         = connection.createStatement();

        st.execute("SET DATABASE SQL SYNTAX MYS TRUE");
        st.execute("CREATE TABLE f(i INT PRIMARY KEY)");
        st.execute("INSERT INTO f VALUES (1), (3), (6), (9)");
        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, y INT)");

        int id = 0;

        for (int x = 1; x < 4; x++) {
            for (int y = 1; y < 4; y++) {
                st.execute("INSERT INTO t VALUES (" + ++id + ", " + x + ", "
                           + y + ")");
            }
        }

        st.execute("CREATE VIEW v AS SELECT * FROM t");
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

    private static List<String> rows(Statement s) throws SQLException {

        List<String> list = new ArrayList<>();

        try (ResultSet rs = s.executeQuery("SELECT * FROM t ORDER BY id")) {
            while (rs.next()) {
                list.add(rs.getString(1) + ' ' + rs.getString(2) + ' '
                         + rs.getString(3));
            }
        }

        return list;
    }

    /** returns the state of the error, or the rows after the statement */
    private String change(String sql) throws SQLException {

        List<String> before = rows(st);

        connection.commit();

        try {
            user.execute(sql);
            userConnection.commit();

            return rows(st).toString();
        } catch (SQLException e) {
            userConnection.rollback();
            assertEquals(sql, before, rows(st));

            return e.getSQLState();
        } finally {
            connection.commit();
            restore(before);
        }
    }

    private void restore(List<String> rows) throws SQLException {

        st.execute("DELETE FROM t");

        for (String row : rows) {
            st.execute("INSERT INTO t VALUES (" + row.replace(' ', ',') + ")");
        }

        connection.commit();
    }

    public void testRights() throws Exception {

        String[] names = { "SELECT", "INSERT", "UPDATE" };

        for (String table : new String[]{ "t", "v" }) {
            for (String grantee : new String[]{ "u", "r", "PUBLIC" }) {
                for (int rights = 0; rights < 8; rights++) {
                    for (int i = 0; i < 3; i++) {
                        if ((rights & 1 << i) != 0) {
                            st.execute("GRANT " + names[i] + " ON " + table
                                       + " TO " + grantee);
                        }
                    }

                    for (String[] statement : statements) {
                        String  sql      = statement[0].replace("#", table);
                        boolean accepted = true;

                        for (int i = 0; i < 3; i++) {
                            accepted &= (rights & 1 << i) != 0
                                        || !statement[1].contains(
                                            names[i].substring(0, 1));
                        }

                        String result = change(sql);

                        assertEquals(rights + " " + sql + ": " + result,
                                     accepted, !result.equals("42501"));
                        assertTrue(rights + " " + sql + ": " + result,
                                   !accepted || result.startsWith("["));
                    }

                    st.execute("REVOKE ALL ON " + table + " FROM " + grantee
                               + " RESTRICT");
                }
            }
        }
    }

    public void testColumnRights() throws Exception {

        String[][] tests = {

            // the right, and the results of the statements
            { "UPDATE", "ok ok ok ok" }, { "UPDATE(x)", "no ok no no" },
            { "UPDATE(y)", "no no ok no" }, { "UPDATE(x, y)", "no ok ok no" },
            { "UPDATE(x, y, id)", "ok ok ok ok" }
        };
        String     insert = "INSERT INTO t VALUES (1, 2, 3)"
                            + " ON DUPLICATE KEY UPDATE ";
        String[]   sql    = {
            "REPLACE INTO t(id, x) VALUES (1, 1)", insert + "x = 4",
            insert + "y = VALUES(x)", insert + "y = 4, id = 40, x = 4"
        };

        for (String[] test : tests) {
            st.execute("GRANT INSERT, " + test[0] + " ON t TO u");

            StringBuilder sb = new StringBuilder();

            for (String s : sql) {
                String result = change(s);

                assertTrue(s + result, result.startsWith("[")
                                       || result.equals("42501"));
                sb.append(result.startsWith("[")
                          ? "ok "
                          : "no ");
            }

            assertEquals(test[0], test[1], sb.toString().trim());
            st.execute("REVOKE ALL ON t FROM u RESTRICT");
        }

        // the columns of the INSERT are checked in the same way
        st.execute("GRANT INSERT(id, x), UPDATE ON t TO u");
        assertEquals("42501", change("REPLACE INTO t VALUES (1, 1, 1)"));
        assertTrue(change("REPLACE INTO t(id, x) VALUES (1, 1)").startsWith(
            "[1 1 null, "));
    }

    public void testFilters() throws Exception {

        int[] counts = new int[3];

        for (String selectFilter : filters) {
            for (String filter : filters) {
                for (String rights : new String[]{ "INSERT, UPDATE",
                                                   "UPDATE" }) {
                    st.execute("GRANT SELECT ON t" + filter(selectFilter)
                               + " TO r");
                    st.execute("GRANT " + rights + " ON t" + filter(filter)
                               + " TO r");

                    if (rights.equals("UPDATE")) {
                        st.execute("GRANT INSERT ON t TO r");
                    }

                    connection.commit();

                    for (String[] change : changes) {
                        String expected = expected(change, selectFilter,
                                                   rights.equals("UPDATE")
                                                   ? null
                                                   : filter, filter);

                        assertEquals(selectFilter + ", " + rights + ' '
                                     + filter + ": "
                                     + change[0], expected,
                                     change(change[0]));

                        counts[expected.equals("42501")
                               ? 0
                               : expected.equals("44000")
                                 ? 1
                                 : 2]++;
                    }

                    st.execute("REVOKE ALL ON t FROM r RESTRICT");
                }
            }
        }

        for (int count : counts) {
            assertTrue(String.valueOf(count), count > 100);
        }
    }

    private static String filter(String filter) {
        return filter == null
               ? ""
               : " FILTER (WHERE " + filter + ")";
    }

    private int count(String keys, String filter) throws SQLException {

        if (keys.isEmpty() || filter == null) {
            return 0;
        }

        try (ResultSet rs = st.executeQuery(
                "SELECT COUNT(*) FROM t WHERE id IN (" + keys + ")"
                + " AND COALESCE(" + filter + ", FALSE) = FALSE")) {
            rs.next();

            return rs.getInt(1);
        }
    }

    /**
     * Executes the statement as the owner and checks the rows that existed, and
     * the changed rows with the FILTER of the right that they need.
     */
    private String expected(
            String[] change,
            String selectFilter,
            String insertFilter,
            String updateFilter)
            throws SQLException {

        if (count(change[1], selectFilter) + count(change[1], updateFilter)
                > 0) {
            return "42501";
        }

        List<String> before = rows(st);

        try {
            st.execute(change[0]);

            List<String> after = rows(st);

            for (String row : after) {
                if (before.contains(row)) {
                    continue;
                }

                String  key      = row.substring(0, row.indexOf(' '));
                boolean isUpdate = key.equals("30")
                                   || (", " + change[1] + ",").contains(
                                       " " + key + ",");
                String  filter   = isUpdate
                                   ? updateFilter
                                   : insertFilter;

                if (filter == null) {
                    filter = selectFilter;
                }

                if (count(key, filter) > 0) {
                    return "44000";
                }
            }

            return after.toString();
        } finally {
            connection.rollback();
        }
    }
}
