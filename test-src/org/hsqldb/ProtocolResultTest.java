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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A client gets the same results in process, from the server, from the web
 * server and from the servlet.
 */
@ForSubject(DatabaseManager.class)
public class ProtocolResultTest extends WaitTestCase {

    private static final int[] TYPES = {
        ResultSet.TYPE_FORWARD_ONLY, ResultSet.TYPE_SCROLL_INSENSITIVE
    };
    private static final int[] FETCH_SIZES = { 0, 1, 2, 3, 5, 100 };
    private static final String ALL =
        "SELECT id, v, g FROM u ORDER BY id";

    private interface Check {
        void run(Connection c, Db db, StringBuilder text) throws Exception;
    }

    /**
     * Compares the text that a check writes for each kind of connection with
     * the one of a connection in process.
     */
    private void compare(Check check) throws Exception {

        final Map<String, String> texts   = new LinkedHashMap<>();
        Map<String, Action>       actions = new LinkedHashMap<>();

        for (String protocol : new String[]{ "mem", "hsql", "http",
                                             "servlet" }) {
            for (String table : new String[]{ "MEMORY", "CACHED" }) {
                actions.put(protocol + " " + table, () -> {
                    String text = run(protocol, table, check);

                    synchronized (texts) {
                        texts.put(protocol + " " + table, text);
                    }
                });
            }
        }

        runAll(4, actions);

        String expected = texts.get("mem MEMORY");

        assertTrue(expected.length() > 10);

        for (Map.Entry<String, String> entry : texts.entrySet()) {
            assertEquals(entry.getKey(), expected, entry.getValue());
        }
    }

    private static String run(
            String protocol,
            String table,
            Check check)
            throws Exception {

        Db                         db        = new Db("MVLOCKS");
        Server                     server    = null;
        WebServerStopTest.Container container = null;
        Connection                 c;
        StringBuilder              text      = new StringBuilder();

        db.s.execute("CREATE " + table + " TABLE u(id INT PRIMARY KEY,"
                     + " v VARCHAR(10), g INT GENERATED ALWAYS AS (id * 2))");
        fill(db);

        if (protocol.equals("mem")) {
            c = db.connect();
        } else if (protocol.equals("servlet")) {
            container = new WebServerStopTest.Container("mem:" + db.name);
            c         = container.connect();
        } else {
            server = startServer(db, protocol.equals("http"));
            c      = connect(server);
        }

        try {
            check.run(c, db, text);
            c.close();
        } finally {
            if (container != null) {
                container.servlet.destroy();
                container.close();
            }

            if (server != null) {
                server.shutdown();
            }
        }

        db.s.execute("SHUTDOWN");

        return text.toString();
    }

    private static void fill(Db db) throws SQLException {
        db.s.execute("DELETE FROM u");
        db.s.execute("INSERT INTO u(id, v) VALUES (1, 'a'), (2, 'b'),"
                     + " (3, 'c'), (4, 'd'), (5, 'e')");
    }

    private static String row(ResultSet r) throws SQLException {
        return "(" + r.getInt(1) + "," + r.getString(2) + "," + r.getObject(3)
               + ")";
    }

    /**
     * Updates each row of an updatable result once or more.
     */
    public void testUpdateRow() throws Exception {

        compare((c, db, text) -> {
            for (int type : TYPES) {
                for (int fetch : FETCH_SIZES) {
                    for (boolean isAutoCommit : new boolean[]{ true,
                                                               false }) {
                        c.setAutoCommit(isAutoCommit);

                        Statement st = c.createStatement(
                            type,
                            ResultSet.CONCUR_UPDATABLE);

                        st.setFetchSize(fetch);

                        ResultSet r = st.executeQuery("SELECT * FROM u");

                        text.append(r.getConcurrency()).append(r.getType());

                        while (r.next()) {
                            r.updateString(2, r.getString(2) + "x");
                            r.updateRow();
                            text.append(row(r)).append(r.rowUpdated());

                            // twice, the key and a generated column
                            if (r.getInt(1) % 2 == 1) {
                                int id = r.getInt(1);

                                r.updateInt("id", id + 10);
                                r.updateRow();
                                text.append(row(r));
                                r.updateInt("id", id);
                                r.updateRow();
                                text.append(row(r));
                            }

                            r.updateString(2, null);
                            r.cancelRowUpdates();
                            text.append(row(r));
                        }

                        r.close();

                        if (!isAutoCommit) {
                            c.commit();
                        }

                        text.append(get(db.s, ALL)).append('\n');
                        fill(db);
                    }
                }
            }
        });
    }

    /**
     * Deletes and inserts rows, moves in the result.
     */
    public void testDeleteAndInsertRow() throws Exception {

        compare((c, db, text) -> {
            for (int type : TYPES) {
                for (int fetch : FETCH_SIZES) {
                    Statement st = c.createStatement(
                        type,
                        ResultSet.CONCUR_UPDATABLE);

                    st.setFetchSize(fetch);

                    ResultSet r = st.executeQuery("SELECT id, v FROM u");

                    while (r.next()) {
                        int id = r.getInt(1);

                        if (id % 2 == 0) {
                            r.deleteRow();
                            text.append(id).append(r.rowDeleted());
                        } else {
                            r.updateString(2, "n" + id);
                            r.updateRow();
                            text.append(id).append(r.getString(2));
                        }

                        r.moveToInsertRow();
                        r.updateInt(1, id + 100);
                        r.updateString(2, "i" + id);
                        r.insertRow();
                        r.moveToCurrentRow();
                    }

                    if (type != ResultSet.TYPE_FORWARD_ONLY) {
                        for (int row : new int[]{ 5, 1, 3, -1, -5, 6 }) {
                            boolean isRow = r.absolute(row);

                            text.append(isRow);

                            if (isRow && !r.rowDeleted()) {
                                text.append(r.getString(2));
                            }
                        }

                        r.afterLast();

                        while (r.previous()) {
                            text.append(r.getRow());
                        }
                    }

                    r.close();
                    text.append(get(db.s, ALL)).append('\n');
                    fill(db);
                }
            }
        });
    }

    /**
     * Errors of an update do not break the result nor the connection.
     */
    public void testErrors() throws Exception {

        compare((c, db, text) -> {
            for (int fetch : FETCH_SIZES) {
                Statement st = c.createStatement(
                    ResultSet.TYPE_SCROLL_INSENSITIVE,
                    ResultSet.CONCUR_UPDATABLE);

                st.setFetchSize(fetch);

                ResultSet r = st.executeQuery("SELECT id, v FROM u");

                while (r.next()) {
                    int id = r.getInt(1);

                    try {
                        r.updateInt(1, id % 5 + 1);
                        r.updateRow();
                        text.append("updated");
                    } catch (SQLException e) {
                        text.append(e.getSQLState());
                        r.cancelRowUpdates();
                    }

                    try {
                        r.updateString(2, "much too long for it");
                        r.updateRow();
                        text.append("updated");
                    } catch (SQLException e) {
                        text.append(e.getSQLState());
                        r.cancelRowUpdates();
                    }

                    r.updateString(2, "ok" + id);
                    r.updateRow();
                    text.append(r.getInt(1)).append(r.getString(2));
                }

                r.close();
                text.append(get(db.s, ALL)).append('\n');
                fill(db);
            }
        });
    }

    /**
     * Results of queries with all fetch sizes, results on disk, results kept
     * after a commit and several of them open at the same time.
     */
    public void testQueries() throws Exception {

        compare((c, db, text) -> {
            for (int memoryRows : new int[]{ 0, 2 }) {
                c.createStatement()
                 .execute("SET SESSION RESULT MEMORY ROWS " + memoryRows);

                for (int type : TYPES) {
                    for (int fetch : FETCH_SIZES) {
                        Statement st = c.createStatement(
                            type,
                            ResultSet.CONCUR_READ_ONLY,
                            ResultSet.HOLD_CURSORS_OVER_COMMIT);
                        Statement other = c.createStatement();

                        st.setFetchSize(fetch);
                        c.setAutoCommit(false);

                        ResultSet r = st.executeQuery(
                            "SELECT a.id, b.v, a.g FROM u a, u b"
                            + " ORDER BY a.id DESC, b.id");
                        int count = 0;

                        while (r.next()) {
                            text.append(row(r));

                            if (++count % 7 == 0) {
                                c.commit();
                                text.append(get(other,
                                                "SELECT COUNT(*) FROM u"));
                            }
                        }

                        text.append(count).append(r.isAfterLast());
                        r.close();

                        // not read to the end
                        r = st.executeQuery(ALL);

                        r.next();
                        text.append(row(r));
                        r.close();
                        c.setAutoCommit(true);
                        st.close();
                        text.append('\n');
                    }
                }
            }
        });
    }

    /**
     * Generated keys, batches, their errors, and warnings.
     */
    public void testOtherResults() throws Exception {

        compare((c, db, text) -> {
            db.s.execute("CREATE TABLE k(id INT GENERATED ALWAYS AS IDENTITY,"
                         + " v VARCHAR(3), l CLOB)");

            PreparedStatement p = c.prepareStatement(
                "INSERT INTO k(v, l) VALUES (?, ?)",
                Statement.RETURN_GENERATED_KEYS);

            for (int i = 0; i < 3; i++) {
                p.setString(1, "a" + i);
                p.setString(2, "text " + i);
                text.append(p.executeUpdate());

                ResultSet r = p.getGeneratedKeys();

                while (r.next()) {
                    text.append(r.getInt(1));
                }

            }

            for (int i = 0; i < 3; i++) {
                p.setString(1, "b" + i);
                p.setString(2, null);
                p.addBatch();
            }

            text.append(p.executeBatch().length);

            ResultSet r = p.getGeneratedKeys();

            while (r.next()) {
                text.append(r.getInt(1));
            }

            for (String v : new String[]{ "ok", "too long", "ok" }) {
                p.setString(1, v);
                p.setString(2, v);
                p.addBatch();
            }

            try {
                p.executeBatch();
                text.append("executed");
            } catch (SQLException e) {
                text.append(e.getClass().getSimpleName());
            }

            Statement st = c.createStatement();

            r = st.executeQuery("SELECT id, v, l FROM k ORDER BY id");

            while (r.next()) {
                text.append(r.getInt(1)).append(r.getString(2))
                    .append(r.getString(3));
            }

            // the warning of a longer value that is cut
            r = st.executeQuery("SELECT CAST(v || 'long' AS VARCHAR(2)) FROM"
                                + " k ORDER BY id");

            while (r.next()) {
                text.append(r.getString(1));
            }

            for (SQLWarning w = st.getWarnings(); w != null;
                    w = w.getNextWarning()) {
                text.append(w.getSQLState());
            }

            for (SQLWarning w = c.getWarnings(); w != null;
                    w = w.getNextWarning()) {
                text.append(w.getSQLState());
            }
        });
    }
}
