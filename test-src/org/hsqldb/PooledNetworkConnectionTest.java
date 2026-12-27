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
import java.util.Arrays;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.jdbc.JDBCPool;
import org.hsqldb.jdbc.pool.JDBCPooledDataSource;
import org.hsqldb.jdbc.pool.JDBCXADataSource;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A connection of a pool does the same as a connection made directly, also
 * over the network.
 */
@ForSubject(JDBCConnection.class)
public class PooledNetworkConnectionTest extends WaitTestCase {

    private static final String[] KINDS     = { "direct", "pool", "pooled",
                                                "xa" };
    private static final String[] PROTOCOLS = { "mem", "hsql", "http" };

    private interface Check {
        void run(String message, Db db, Server server, Connection c)
                throws Exception;
    }

    private static Connection connect(
            String kind,
            String url)
            throws SQLException {

        switch (kind) {

            case "pool" : {
                JDBCPool source = new JDBCPool(2);

                source.setUrl(url);
                source.setUser("SA");
                source.setPassword("");

                return source.getConnection();
            }

            case "pooled" : {
                JDBCPooledDataSource source = new JDBCPooledDataSource();

                source.setUrl(url);
                source.setUser("SA");
                source.setPassword("");

                return source.getPooledConnection().getConnection();
            }

            case "xa" : {
                JDBCXADataSource source = new JDBCXADataSource();

                source.setUrl(url);
                source.setUser("SA");
                source.setPassword("");

                return source.getXAConnection().getConnection();
            }

            default :
                return DriverManager.getConnection(url, "SA", "");
        }
    }

    private void checkAll(Check check) throws Exception {

        for (String protocol : PROTOCOLS) {
            for (String kind : KINDS) {
                Db     db     = new Db("MVLOCKS");
                Server server = protocol.equals("mem")
                                ? null
                                : startServer(db, protocol.equals("http"));
                String url    = server == null
                                ? db.url
                                : "jdbc:hsqldb:" + protocol + "://localhost:"
                                  + server.getPort() + "/wait";

                check.run(protocol + ", " + kind, db, server,
                          connect(kind, url));

                if (server != null) {
                    check("stop", "ok", start(() -> server.shutdown()));
                }

                // the first one may have been closed
                db.connect().createStatement().execute("SHUTDOWN");
            }
        }
    }

    public void testIsNetwork() throws Exception {
        checkAll((message, db, server, c) -> assertEquals(
            message,
            server != null,
            c.unwrap(JDBCConnection.class).isNetwork()));
    }

    /**
     * A connection that has been lost is not valid.
     */
    public void testIsValid() throws Exception {

        checkAll((message, db, server, c) -> {
            assertTrue(message, c.isValid(5));
            assertTrue(message, c.isValid(0));
            c.setAutoCommit(false);
            c.createStatement().execute("INSERT INTO o VALUES (1)");
            assertTrue(message, c.isValid(5));

            // the transaction goes on
            c.rollback();
            assertEquals(message, "", get(db.s, "SELECT id FROM o"));

            if (server != null) {
                check(message, "ok", start(() -> server.shutdown()));
            } else {
                db.s.execute("SHUTDOWN");
                db.connect();
            }

            assertFalse(message, c.isValid(5));
        });

        checkAll((message, db, server, c) -> {
            String id = get(c.createStatement(), "CALL SESSION_ID()");

            db.s.execute("ALTER SESSION " + id + " CLOSE");
            assertFalse(message, c.isValid(5));
        });

        checkAll((message, db, server, c) -> {
            c.close();
            assertFalse(message, c.isValid(5));
        });
    }

    /**
     * The server does not respond.
     */
    public void testIsValidWithTimeout() throws Exception {

        for (String kind : KINDS) {
            for (boolean isHttp : new boolean[]{ false, true }) {
                Db     db     = new Db("MVLOCKS");
                Server server = startServer(db, isHttp);

                try (TestNetwork network = new TestNetwork(
                        server.getPort())) {
                    Connection c = connect(
                        kind,
                        "jdbc:hsqldb:" + (isHttp
                                          ? "http"
                                          : "hsql") + "://localhost:"
                                          + network.getPort() + "/wait");

                    assertTrue(kind, c.isValid(5));

                    network.isSilent = true;

                    check(kind, "ok", start(() -> assertFalse(c.isValid(1))));
                }

                check("stop", "ok", start(() -> server.shutdown()));
                db.s.execute("SHUTDOWN");
            }
        }
    }

    /**
     * The changes made through a result are seen in it.
     */
    public void testUpdatableResult() throws Exception {

        checkAll((message, db, server, c) -> {
            db.s.execute("CREATE TABLE u(id INT PRIMARY KEY, n INT,"
                         + " v VARCHAR(20), b VARBINARY(10))");
            db.s.execute("INSERT INTO u VALUES (1, 1, 'a', X'01'),"
                         + " (2, 2, 'b', X'02'), (3, 3, 'c', X'03')");

            for (int type : new int[] {
                ResultSet.TYPE_FORWARD_ONLY, ResultSet.TYPE_SCROLL_INSENSITIVE
            }) {
                Statement s  = c.createStatement(type,
                                                 ResultSet.CONCUR_UPDATABLE);
                ResultSet rs = s.executeQuery("SELECT * FROM u");

                assertTrue(rs.next());
                rs.updateInt(2, 10);
                rs.updateString(3, "changed");
                rs.updateBytes(4, new byte[]{ 9, 8 });
                rs.updateRow();
                assertEquals(message, 10, rs.getInt(2));
                assertEquals(message, "changed", rs.getString(3));
                assertTrue(message, Arrays.equals(new byte[]{ 9, 8 },
                                                  rs.getBytes(4)));
                assertTrue(rs.next());
                assertEquals(message, 2, rs.getInt(2));
                rs.updateInt(2, 20);
                rs.updateRow();
                assertEquals(message, 20, rs.getInt(2));
                rs.updateInt(2, 21);
                rs.updateRow();
                assertEquals(message, 21, rs.getInt(2));
                assertTrue(rs.next());
                rs.deleteRow();

                if (type == ResultSet.TYPE_SCROLL_INSENSITIVE) {
                    assertTrue(rs.first());
                    assertEquals(message, 10, rs.getInt(2));
                    assertEquals(message, "changed", rs.getString(3));
                    assertTrue(rs.next());
                    assertEquals(message, 21, rs.getInt(2));
                }

                rs.close();
                assertEquals(message,
                             "1 10 changed 0908 2 21 b 02",
                             get(db.s, "SELECT * FROM u ORDER BY id"));
                db.s.execute("DELETE FROM u");
                db.s.execute("INSERT INTO u VALUES (1, 1, 'a', X'01'),"
                             + " (2, 2, 'b', X'02'), (3, 3, 'c', X'03')");
            }
        });
    }

    /**
     * The bytes of a parameter may be changed after it has been set.
     */
    public void testBinaryParameters() throws Exception {

        checkAll((message, db, server, c) -> {
            db.s.execute("CREATE TABLE u(id INT, b VARBINARY(10))");

            PreparedStatement p     = c.prepareStatement(
                "INSERT INTO u VALUES (?, ?)");
            byte[]            bytes = { 1, 2, 3 };

            for (int i = 0; i < 3; i++) {
                p.setInt(1, i);
                p.setBytes(2, bytes.clone());
                p.addBatch();
            }

            p.executeBatch();
            p.setInt(1, 5);
            p.setBytes(2, bytes);
            p.executeUpdate();

            bytes[0] = 7;

            assertEquals(message,
                         "0 010203 1 010203 2 010203 5 010203",
                         get(db.s, "SELECT * FROM u ORDER BY id"));
        });
    }
}
