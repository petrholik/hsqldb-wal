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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * A row that is changed through an updatable ResultSet needs the same rights as
 * the statement that does the same, and it is not changed by a read only
 * session. Every set of rights is tried in both ways.
 */
@ForSubject(StatementResultUpdate.class)
public class ResultSetRightsTest extends TestCase {

    private static final int UPDATE = 0;
    private static final int UPDATE_BIG = 1;
    private static final int UPDATE_BOTH = 2;
    private static final int DELETE = 3;
    private static final int INSERT = 4;
    private static final int INSERT_BIG = 5;

    //
    private static final String[] STATEMENTS = {
        "UPDATE t SET v = 5 WHERE id = ", "UPDATE t SET v = 50 WHERE id = ",
        "UPDATE t SET v = 5, w = 6 WHERE id = ", "DELETE FROM t WHERE id = ",
        "INSERT INTO t VALUES (9, 9, 9)", "INSERT INTO t VALUES (9, 90, 9)"
    };

    // null is no right
    private static final String[] SELECTS = {
        "SELECT", "SELECT FILTER (WHERE v < 25)"
    };
    private static final String[][] RIGHTS = {
        { null, "UPDATE", "UPDATE(v)", "UPDATE(w)", "UPDATE(v, w)",
          "UPDATE FILTER (WHERE v < 10)",
          "UPDATE FILTER (WHERE id IN (SELECT a FROM x))" },
        { null, "DELETE", "DELETE FILTER (WHERE v < 10)",
          "DELETE FILTER (WHERE id IN (SELECT a FROM x))" },
        { null, "INSERT", "INSERT(id, v)", "INSERT FILTER (WHERE v < 10)",
          "INSERT FILTER (WHERE id NOT IN (SELECT a FROM x))" }
    };

    //
    private int number;

    protected void setUp() throws Exception {
        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");
    }

    public void testRights() throws Exception {

        int[] counts = new int[2];

        for (String table : new String[]{ "MEMORY", "CACHED" }) {
            for (String select : SELECTS) {
                for (int kind = 0; kind < RIGHTS.length; kind++) {
                    for (String right : RIGHTS[kind]) {
                        if (select.contains("FILTER") && right != null
                                && right.contains("FILTER")) {
                            continue;
                        }

                        checkRights(table, select, right, counts);
                    }
                }
            }
        }

        assertTrue(counts[0] + " " + counts[1],
                   counts[0] > 100 && counts[1] > 300);
    }

    private void checkRights(
            String table,
            String select,
            String right,
            int[] counts)
            throws SQLException {

        String url = "jdbc:hsqldb:mem:rsrights" + number++;

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            st.execute("CREATE USER u PASSWORD 'u'");
            st.execute("CREATE ROLE r");
            st.execute("GRANT r TO u");
            st.execute("CREATE TABLE x(a INT PRIMARY KEY)");
            st.execute("INSERT INTO x VALUES 1");
            st.execute(
                "CREATE " + table
                + " TABLE t(id INT PRIMARY KEY, v INT, w INT)");
            st.execute("GRANT SELECT ON x TO r");
            st.execute("GRANT " + select
                       + (right == null ? "" : ", " + right) + " ON t TO r");

            fill(st);

            for (int action = UPDATE; action <= INSERT_BIG; action++) {
                for (int id = 1; id <= 3; id++) {
                    if (id > 1 && action >= INSERT) {
                        continue;
                    }

                    String expected = change(url, false, action, id);
                    String actual   = change(url, true, action, id);
                    String message = table + ", " + select + ", " + right
                                     + ": " + STATEMENTS[action] + id;

                    if (actual.startsWith("no row")) {

                        // the FILTER of SELECT, nothing can be changed
                        assertTrue(message, id == 3
                                   && !select.equals("SELECT")
                                   && !expected.startsWith("1:"));
                    } else if (expected.startsWith("0:")) {

                        // the statement skips a row that the ResultSet refuses
                        assertEquals(message, expected,
                                     actual.replace("42501:", "0:"));
                    } else {
                        assertEquals(message, expected, actual);
                    }

                    counts[expected.startsWith("1:") ? 0 : 1]++;
                }
            }

            st.execute("SHUTDOWN");
        }
    }

    private static void fill(Statement st) throws SQLException {
        st.execute(
            "INSERT INTO t VALUES (1, 1, 0), (2, 20, 0), (3, 30, 0)");
    }

    /** the result for the user and the rows, which are then set back */
    private static String change(
            String url,
            boolean resultSet,
            int action,
            int id)
            throws SQLException {

        String result;

        try (Connection c = DriverManager.getConnection(url, "U", "u");
                Statement st = c.createStatement()) {
            st.execute("SET SCHEMA PUBLIC");

            c.setAutoCommit(false);

            try {
                result = resultSet
                         ? changeRow(c, action, id)
                         : "" + st.executeUpdate(STATEMENTS[action]
                                                 + (action < INSERT
                                                    ? "" + id
                                                    : ""));
            } catch (SQLException e) {
                result = e.getSQLState();
            }

            result += ": " + rows(st);

            c.rollback();
        }

        return result;
    }

    private static String changeRow(
            Connection c,
            int action,
            int id)
            throws SQLException {

        try (Statement st = c.createStatement(
                ResultSet.TYPE_SCROLL_INSENSITIVE, ResultSet.CONCUR_UPDATABLE);
                ResultSet rs = st.executeQuery(
                    "SELECT * FROM t WHERE id = " + id)) {
            assertEquals(ResultSet.CONCUR_UPDATABLE, rs.getConcurrency());

            if (action >= INSERT) {
                rs.moveToInsertRow();
                rs.updateInt(1, 9);
                rs.updateInt(2, action == INSERT ? 9 : 90);
                rs.updateInt(3, 9);
                rs.insertRow();

                return "1";
            }

            if (!rs.next()) {
                return "no row";
            }

            if (action == DELETE) {
                rs.deleteRow();

                return "1";
            }

            rs.updateInt(2, action == UPDATE_BIG ? 50 : 5);

            if (action == UPDATE_BOTH) {
                rs.updateInt(3, 6);
            }

            rs.updateRow();

            return "1";
        }
    }

    private static String rows(Statement st) throws SQLException {

        StringBuilder rows = new StringBuilder();

        try (ResultSet rs = st.executeQuery("SELECT * FROM t ORDER BY id")) {
            while (rs.next()) {
                rows.append(rs.getInt(1)).append('=').append(rs.getInt(2))
                    .append(',').append(rs.getInt(3)).append(' ');
            }
        }

        return rows.toString();
    }

    /** the right on the view is needed, not the one on its table */
    public void testView() throws Exception {

        String url = "jdbc:hsqldb:mem:rsrightsview";

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            st.execute("CREATE USER u PASSWORD 'u'");
            st.execute("CREATE ROLE r");
            st.execute("GRANT r TO u");
            st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT, w INT)");
            st.execute("CREATE VIEW a(y, x) AS SELECT v, id FROM t");
            fill(st);
            st.execute("GRANT SELECT ON a TO r");
            st.execute("GRANT ALL ON t TO r");
            assertEquals("42501", deleteFromView(url, 1));
            st.execute("REVOKE ALL ON t FROM r RESTRICT");
            assertEquals("42501", deleteFromView(url, 1));
            st.execute("GRANT DELETE ON a TO r");
            assertEquals("done", deleteFromView(url, 1));
            assertEquals("2=20,0 3=30,0 ", rows(st));
            st.execute("REVOKE ALL ON a FROM r RESTRICT");
            st.execute("GRANT SELECT, DELETE FILTER (WHERE y < 25 AND x > 1)"
                       + " ON a TO r");
            assertEquals("42501", deleteFromView(url, 3));
            assertEquals("done", deleteFromView(url, 2));
            assertEquals("3=30,0 ", rows(st));
            st.execute("SHUTDOWN");
        }
    }

    private static String deleteFromView(
            String url,
            int id)
            throws SQLException {

        try (Connection c = DriverManager.getConnection(url, "U", "u");
                Statement st = c.createStatement(ResultSet.TYPE_FORWARD_ONLY,
                    ResultSet.CONCUR_UPDATABLE);
                ResultSet rs = st.executeQuery(
                    "SELECT * FROM public.a WHERE x = " + id)) {
            assertTrue(rs.next());
            rs.deleteRow();

            return "done";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** the rights at the time of the change count, not those of the query */
    public void testRevokedRight() throws Exception {

        String url = "jdbc:hsqldb:mem:rsrightsrevoked";

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            st.execute("CREATE USER u PASSWORD 'u'");
            st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT, w INT)");
            fill(st);
            st.execute("GRANT SELECT, UPDATE ON t TO u");

            try (Connection u = DriverManager.getConnection(url, "U", "u");
                    Statement ust = u.createStatement(
                        ResultSet.TYPE_FORWARD_ONLY,
                        ResultSet.CONCUR_UPDATABLE);
                    ResultSet rs = ust.executeQuery(
                        "SELECT * FROM public.t ORDER BY id")) {

                // ORDER BY makes it read only
                assertEquals(ResultSet.CONCUR_READ_ONLY, rs.getConcurrency());
            }

            try (Connection u = DriverManager.getConnection(url, "U", "u");
                    Statement ust = u.createStatement(
                        ResultSet.TYPE_FORWARD_ONLY,
                        ResultSet.CONCUR_UPDATABLE);
                    ResultSet rs = ust.executeQuery(
                        "SELECT * FROM public.t")) {
                rs.next();
                rs.updateInt(2, 7);
                rs.updateRow();
                st.execute("REVOKE UPDATE ON t FROM u RESTRICT");
                rs.next();
                rs.updateInt(2, 7);

                try {
                    rs.updateRow();
                    fail("updated without the right");
                } catch (SQLException e) {
                    assertEquals("42501", e.getSQLState());
                }
            }

            assertEquals("1=7,0 2=20,0 3=30,0 ", rows(st));
            st.execute("SHUTDOWN");
        }
    }

    public void testReadOnlySession() throws Exception {

        for (String table : new String[]{ "MEMORY TABLE", "CACHED TABLE",
                "GLOBAL TEMPORARY TABLE" }) {
            String url = "jdbc:hsqldb:mem:rsrightsread" + number++;

            try (Connection c = DriverManager.getConnection(url, "SA", "");
                    Statement st = c.createStatement()) {
                boolean temp = table.contains("TEMPORARY");

                st.execute("CREATE " + table
                           + " t(id INT PRIMARY KEY, v INT, w INT)"
                           + (temp ? " ON COMMIT PRESERVE ROWS" : ""));
                fill(st);

                String[] results = { "1=5,0 ", "1=50,0 ", "1=5,6 ", "",
                                     "9=9,9 ", "9=90,9 " };

                for (int action = UPDATE; action <= INSERT_BIG; action++) {
                    for (int id = 1; id < 4; id++) {
                        c.setReadOnly(true);

                        String result;

                        try {
                            result = changeRow(c, action, id);
                        } catch (SQLException e) {
                            result = e.getSQLState();
                        }

                        c.setReadOnly(false);
                        assertEquals(table + " " + STATEMENTS[action] + id,
                                     temp ? "1" : "25006", result);

                        String rows = rows(st);

                        if (temp) {
                            assertTrue(rows, rows.contains(
                                results[action].replace("1=", id + "=")));
                        } else {
                            assertEquals("1=1,0 2=20,0 3=30,0 ", rows);
                        }

                        st.execute("DELETE FROM t");
                        fill(st);
                    }
                }

                st.execute("SHUTDOWN");
            }
        }
    }
}
