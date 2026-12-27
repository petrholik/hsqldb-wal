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

import java.io.Reader;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

import org.hsqldb.jdbc.JDBCPool;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * The same session is used again when a connection is returned to a pool. The
 * transaction of the previous user is rolled back, and everything can be done
 * with the session as with a new one: with each protocol and each time.
 */
@ForSubject(ClientConnection.class)
public class PooledSessionTest extends WaitTestCase {

    private static final String[] PROTOCOLS = { "mem", "hsql", "http",
                                                "servlet" };

    private interface Check {
        void run(String message, Db db, JDBCPool pool) throws Exception;
    }

    /** With a pool that has a single connection. */
    private void checkAll(Check check) throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            for (String protocol : PROTOCOLS) {
                actions.put(protocol + ", " + mode,
                            () -> checkPool(protocol, mode, check));
            }
        }

        runAll(6, actions);
    }

    private static void checkPool(
            String protocol,
            String mode,
            Check check)
            throws Exception {

        Db                          db        = new Db(mode);
        Server                      server    = null;
        WebServerStopTest.Container container = null;
        String                      url       = db.url;

        switch (protocol) {

            case "hsql" :
            case "http" :
                server = startServer(db, protocol.equals("http"));
                url    = "jdbc:hsqldb:" + protocol + "://localhost:"
                         + server.getPort() + "/wait";
                break;

            case "servlet" :
                container = new WebServerStopTest.Container("mem:" + db.name);
                url       = "jdbc:hsqldb:http://localhost:"
                            + container.socket.getLocalPort() + "/servlet";
                break;

            default :
        }

        JDBCPool pool = new JDBCPool(1);

        pool.setUrl(url);
        pool.setUser("SA");
        pool.setPassword("");
        pool.setLoginTimeout(5);
        check.run(protocol + ", " + mode, db, pool);
        assertEquals(protocol, "2",
                     get(db.s, "SELECT COUNT(*) FROM"
                               + " INFORMATION_SCHEMA.SYSTEM_SESSIONS"));
        pool.close(0);
        assertEquals(protocol, "1",
                     get(db.s, "SELECT COUNT(*) FROM"
                               + " INFORMATION_SCHEMA.SYSTEM_SESSIONS"));

        if (server != null) {
            Server current = server;

            check(protocol, "ok", new Running(() -> current.shutdown()));
        }

        if (container != null) {
            container.servlet.destroy();
            container.close();
        }

        db.s.execute("SHUTDOWN");
    }

    /**
     * The changes are rolled back and the locks are released.
     */
    public void testTransaction() throws Exception {

        checkAll((message, db, pool) -> {
            Statement s = db.s;

            for (int i = 0; i < 3; i++) {
                try (Connection c = pool.getConnection()) {
                    assertTrue(message, c.getAutoCommit());
                    c.setAutoCommit(false);
                    c.createStatement().execute("UPDATE t SET v = v + 1");
                    c.createStatement().execute("INSERT INTO o VALUES (1)");
                    c.setSavepoint("sp");
                    c.createStatement().execute("INSERT INTO o VALUES (2)");
                }

                // does not wait
                check(message, "ok", start(s, "UPDATE t SET v = v + 10"));
                assertEquals(message, 10 * (i + 1) + " " + 10 * (i + 1),
                             get(s, "SELECT v FROM t"));
                assertEquals(message, "", get(s, "SELECT id FROM o"));

                try (Connection c = pool.getConnection()) {
                    assertTrue(message, c.getAutoCommit());
                    c.rollback();

                    try {
                        c.createStatement().execute("ROLLBACK TO SAVEPOINT sp");
                        fail(message);
                    } catch (SQLException e) {
                        assertEquals(message, "3B001", e.getSQLState());
                    }

                    c.createStatement().execute("INSERT INTO o VALUES (3)");
                    c.rollback();
                }

                assertEquals(message, "3", get(s, "SELECT id FROM o"));
                s.execute("DELETE FROM o");
            }
        });
    }

    /**
     * A waiting statement can be cancelled and its connection aborted.
     */
    public void testCancel() throws Exception {

        checkAll((message, db, pool) -> {
            Statement s = db.s;

            Connection other = db.connect();
            Statement  so    = other.createStatement();
            String     id    = null;

            other.setAutoCommit(false);

            for (int i = 0; i < 4; i++) {
                Connection c  = pool.getConnection();
                Statement  sc = c.createStatement();

                // the same session
                if (id == null) {
                    id = get(sc, "CALL SESSION_ID()");
                }

                assertEquals(message, id, get(sc, "CALL SESSION_ID()"));
                so.execute("UPDATE t SET v = 5");

                Running waiting = start(sc, "UPDATE t SET v = 6");

                assertTrue(message, waiting.runs());
                sc.cancel();
                check(message + ", cancel " + i, "40502", waiting);
                sc.execute("INSERT INTO o VALUES (1)");

                if (i == 1) {
                    sc.setQueryTimeout(1);
                    check(message + ", limit", "40502",
                          start(sc, "UPDATE t SET v = 6"));
                }

                other.rollback();
                c.close();
            }

            assertEquals(message, "4", get(s, "SELECT COUNT(*) FROM o"));

            // the last one is not used again
            Connection c  = pool.getConnection();
            Statement  sc = c.createStatement();

            so.execute("UPDATE t SET v = 5");

            Running waiting = start(sc, "UPDATE t SET v = 6");

            assertTrue(message, waiting.runs());
            c.abort(Runnable::run);
            assertNotNull(message, waiting.getState(LIMIT));

            // the session ends although the other one still has the lock
            for (int i = 0; i < 100; i++) {
                if (get(s, "SELECT COUNT(*) FROM INFORMATION_SCHEMA."
                           + "SYSTEM_SESSIONS WHERE SESSION_ID = "
                           + id).equals("0")) {
                    break;
                }

                Thread.sleep(50);
            }

            assertEquals(message, "0",
                         get(s, "SELECT COUNT(*) FROM INFORMATION_SCHEMA."
                                + "SYSTEM_SESSIONS WHERE SESSION_ID = " + id));
            other.close();

            // another connection is made
            try (Connection d = pool.getConnection()) {
                assertFalse(
                    message,
                    id.equals(get(d.createStatement(), "CALL SESSION_ID()")));
            }
        });
    }

    /**
     * Results of several parts, LOBs, prepared statements and batches.
     */
    public void testStatements() throws Exception {

        String text = new String(new char[50000]).replace('\0', 'x');

        checkAll((message, db, pool) -> {
            Statement s = db.s;

            s.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB)");

            for (int i = 0; i < 3; i++) {
                try (Connection c = pool.getConnection()) {
                    c.setAutoCommit(false);

                    PreparedStatement p = c.prepareStatement(
                        "INSERT INTO l VALUES (?, ?)");

                    p.setInt(1, i);
                    p.setCharacterStream(2, new StringReader(text + i),
                                         text.length() + 1);
                    p.execute();
                    c.commit();
                    p.setInt(1, 100 + i);
                    p.setString(2, "text");
                    p.addBatch();
                    p.setInt(1, 200 + i);
                    p.addBatch();
                    assertEquals(message, 2, p.executeBatch().length);

                    try (ResultSet rs = c.createStatement().executeQuery(
                            "SELECT c FROM l WHERE id = " + i)) {
                        assertTrue(message, rs.next());
                        assertEquals(message, text + i, rs.getString(1));

                        try (Reader reader = rs.getCharacterStream(1)) {
                            assertEquals(message, 'x', reader.read());
                        }
                    }

                    // the rest of the rows is not read
                    Statement sc = c.createStatement();

                    sc.setFetchSize(10);

                    ResultSet rs = sc.executeQuery(
                        "SELECT * FROM UNNEST(SEQUENCE_ARRAY(1, 1000, 1))");

                    for (int j = 1; j <= 25; j++) {
                        assertTrue(message, rs.next());
                        assertEquals(message, j, rs.getInt(1));
                    }
                }

                assertEquals(message, String.valueOf(i + 1),
                             get(s, "SELECT COUNT(*) FROM l"));
            }
        });
    }
}
