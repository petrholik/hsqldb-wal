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

import java.net.BindException;
import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.server.Server;
import org.hsqldb.server.ServerConstants;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * An updatable ResultSet has the values of the row after an update, whatever
 * columns are selected and in whatever order.
 */
@ForSubject(StatementResultUpdate.class)
public class ResultSetUpdatedRowTest extends TestCase {

    private static final String[] COLUMNS = { "id", "a", "b", "c" };
    private static final int[] TYPES = {
        ResultSet.TYPE_FORWARD_ONLY, ResultSet.TYPE_SCROLL_INSENSITIVE
    };

    //
    private static int number;
    private String     url;

    protected void setUp() throws Exception {
        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        url = "jdbc:hsqldb:mem:updatedrow" + number++;
    }

    public void testColumns() throws Exception {
        checkColumns();
    }

    /** the rows are sent back to the client */
    public void testWithServer() throws Exception {

        Server server = startServer();

        try {
            url = "jdbc:hsqldb:hsql://localhost:" + server.getPort() + "/rows";

            checkColumns();
            checkChangedByDatabase();
            checkCascadedRows();
        } finally {
            server.shutdown();
        }
    }

    /** every selection of one to four columns in every order */
    private void checkColumns() throws SQLException {

        for (String table : new String[]{ "MEMORY", "CACHED" }) {
            try (Connection c = connect();
                    Statement st = c.createStatement()) {
                st.execute("CREATE " + table + " TABLE t"
                           + "(id INT PRIMARY KEY, a INT, b CHAR(4), c DOUBLE)");
                assertEquals(64, checkColumns(st, new int[0]));
                st.execute("DROP TABLE t");
            }
        }
    }

    private static int checkColumns(
            Statement st,
            int[] columns)
            throws SQLException {

        int count = 0;

        if (columns.length > 0) {
            for (int type : TYPES) {
                checkUpdate(st, columns, type);
            }

            count++;
        }

        next:
        for (int i = 0; i < COLUMNS.length; i++) {
            int[] next = new int[columns.length + 1];

            for (int j = 0; j < columns.length; j++) {
                if (columns[j] == i) {
                    continue next;
                }

                next[j] = columns[j];
            }

            next[columns.length] = i;
            count                += checkColumns(st, next);
        }

        return count;
    }

    private static void checkUpdate(
            Statement st,
            int[] columns,
            int type)
            throws SQLException {

        st.execute("DELETE FROM t");
        st.execute("INSERT INTO t VALUES (1, 10, 'x', 0.5), (2, 20, 'y', 1.5),"
                   + " (3, 30, 'z', 2.5)");

        String[][] rows = {
            { "1", "10", "x   ", "0.5E0" }, { "2", "20", "y   ", "1.5E0" },
            { "3", "30", "z   ", "2.5E0" }
        };
        String[] changed = { "7", "77", "xy  ", "7.0E0" };
        StringBuilder list = new StringBuilder();

        for (int column : columns) {
            list.append(list.length() == 0 ? "" : ", ").append(COLUMNS[column]);
        }

        String sql = "SELECT " + list + " FROM t";

        try (Statement update = st.getConnection().createStatement(type,
                ResultSet.CONCUR_UPDATABLE);
                ResultSet rs = update.executeQuery(sql)) {
            for (int row = 0; row < rows.length; row++) {
                assertTrue(rs.next());
                checkRow(sql, rows[row], columns, rs);

                // one column of each row, then the others
                for (int i = 0; i < columns.length; i++) {
                    int column = columns[(row + i) % columns.length];
                    String value = column == 0
                                   ? "" + (Integer.parseInt(changed[0]) + row)
                                   : changed[column];

                    rs.updateString((row + i) % columns.length + 1,
                                    value.trim());
                    rs.updateRow();

                    rows[row][column] = value;

                    checkRow(sql, rows[row], columns, rs);
                    assertTrue(sql, rs.rowUpdated());
                }
            }

            if (type == ResultSet.TYPE_SCROLL_INSENSITIVE) {
                for (int row = rows.length - 1; row >= 0; row--) {
                    rs.absolute(row + 1);
                    checkRow(sql, rows[row], columns, rs);
                }
            }
        }

        try (ResultSet rs = st.executeQuery("SELECT * FROM t ORDER BY id")) {
            for (int row = 0; row < rows.length; row++) {
                assertTrue(rs.next());
                checkRow(sql, rows[row], new int[]{ 0, 1, 2, 3 }, rs);
            }

            assertFalse(rs.next());
        }
    }

    private static void checkRow(
            String message,
            String[] row,
            int[] columns,
            ResultSet rs)
            throws SQLException {

        for (int i = 0; i < columns.length; i++) {
            assertEquals(message + " column " + (i + 1), row[columns[i]],
                         rs.getString(i + 1));
        }
    }

    public void testChangedByDatabase() throws Exception {
        checkChangedByDatabase();
    }

    /** values that the database sets, and columns that are no columns */
    private void checkChangedByDatabase() throws SQLException {

        try (Connection c = connect(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE t(id INT PRIMARY KEY, a INT, b VARCHAR(9),"
                       + " g INT GENERATED ALWAYS AS (a * 2),"
                       + " u TIMESTAMP DEFAULT NULL"
                       + " ON UPDATE CURRENT_TIMESTAMP)");
            st.execute("CREATE TRIGGER r BEFORE UPDATE ON t"
                       + " REFERENCING NEW ROW AS n FOR EACH ROW"
                       + " SET n.b = 'n' || n.a");
            st.execute("INSERT INTO t(id, a, b) VALUES (1, 10, 'x')");

            try (Statement update = c.createStatement(
                    ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE);
                    ResultSet rs = update.executeQuery(
                        "SELECT u, 'k', g, b, a, id FROM t")) {
                assertTrue(rs.next());
                assertEquals("null k 20 x 10 1", row(rs));
                rs.updateInt(5, 11);
                rs.updateRow();
                assertTrue(row(rs), row(rs).startsWith("20"));
                assertTrue(row(rs), row(rs).endsWith(" k 22 n11 11 1"));
            }

            st.execute("DROP TABLE t");
        }
    }

    public void testCascadedRows() throws Exception {
        checkCascadedRows();
    }

    /** the other rows of the result that the update changes */
    private void checkCascadedRows() throws SQLException {

        try (Connection c = connect(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE t(a INT, id INT PRIMARY KEY, p INT,"
                       + " FOREIGN KEY(p) REFERENCES t(id) ON UPDATE CASCADE)");
            st.execute("INSERT INTO t VALUES (10, 1, NULL), (20, 2, 1),"
                       + " (30, 3, 1), (40, 4, 2)");

            try (Statement update = c.createStatement(
                    ResultSet.TYPE_SCROLL_INSENSITIVE,
                    ResultSet.CONCUR_UPDATABLE);
                    ResultSet rs = update.executeQuery("SELECT p, id FROM t")) {
                assertTrue(rs.next());
                rs.updateInt(2, 9);
                rs.updateRow();
                assertEquals("null 9", row(rs));

                for (String row : new String[]{ "9 2", "9 3", "2 4" }) {
                    assertTrue(rs.next());
                    assertEquals(row, row(rs));
                }
            }

            st.execute("DROP TABLE t");
        }
    }

    private static String row(ResultSet rs) throws SQLException {

        StringBuilder row   = new StringBuilder();
        int           count = rs.getMetaData().getColumnCount();

        for (int i = 1; i <= count; i++) {
            row.append(i == 1 ? "" : " ").append(rs.getString(i));
        }

        return row.toString();
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, "SA", "");
    }

    /**
     * Another program can take the free port before the server does.
     */
    private static Server startServer() throws Exception {

        Server server = null;

        for (int i = 0; i < 20; i++) {
            server = new Server();

            try (ServerSocket socket = new ServerSocket(0)) {
                server.setPort(socket.getLocalPort());
            }

            server.setLogWriter(null);
            server.setErrWriter(null);
            server.setDatabaseName(0, "rows");
            server.setDatabasePath(0, "mem:updatedrowserver");
            server.start();

            if (!(server.getServerError() instanceof BindException)) {
                break;
            }
        }

        assertEquals(String.valueOf(server.getServerError()),
                     ServerConstants.SERVER_STATE_ONLINE, server.getState());

        return server;
    }
}
