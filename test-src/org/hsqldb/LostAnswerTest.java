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
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * The network connection is broken after a request has been sent. The request
 * must never be executed twice, and the client must get an error because it
 * cannot know if the request has been executed.
 */
@ForSubject(ClientConnectionHTTP.class)
public class LostAnswerTest extends WaitTestCase {

    /** Executes a request with a broken connection. */
    private interface Request {
        void run(Connection c, Statement s) throws SQLException;
    }

    private static Connection connect(
            TestNetwork network,
            boolean isHttp)
            throws SQLException {

        return DriverManager.getConnection("jdbc:hsqldb:"
                                           + (isHttp
                                              ? "http"
                                              : "hsql") + "://localhost:"
                                              + network.getPort()
                                              + "/wait", "SA", "");
    }

    private void checkRequest(
            String name,
            String expected,
            Request request)
            throws Exception {

        for (boolean isHttp : new boolean[]{ false, true }) {

            // no byte of the answer, or a part of its header
            for (int bytes : new int[]{ 0, 10 }) {

                // hsql: the length of the answer is read
                if (!isHttp && bytes > 0) {
                    bytes = 1;
                }

                String message = name + ", http " + isHttp + ", " + bytes;
                Db     db      = new Db("MVLOCKS");
                Server server  = startServer(db, isHttp);

                db.s.execute("CREATE SEQUENCE seq");

                try (TestNetwork network = new TestNetwork(
                        server.getPort())) {
                    Connection c = connect(network, isHttp);
                    Statement  s = c.createStatement();

                    s.execute("INSERT INTO o VALUES (0)");

                    network.arrivedBytes = bytes;

                    network.lostAnswers.set(1);

                    Running running = start(() -> request.run(c, s));

                    check(message, "08006", running);
                    assertEquals(message, 0, network.lostAnswers.get());

                    // the server closes the hsql session itself
                    db.s.execute("CHECKPOINT");
                    assertEquals(
                        message,
                        expected,
                        get(db.s, "SELECT v FROM t ORDER BY id") + ", "
                        + get(db.s, "SELECT id FROM o ORDER BY id"));

                    // the request does not arrive
                    Connection d  = connect(network, isHttp);
                    Statement  sd = d.createStatement();

                    db.s.execute("DELETE FROM o");
                    db.s.execute("UPDATE t SET v = 0");
                    network.lostRequests.set(1);
                    check(message, "08006", start(() -> request.run(d, sd)));
                    assertEquals(message, 0, network.lostRequests.get());
                    assertEquals(
                        message,
                        "0 0, ",
                        get(db.s, "SELECT v FROM t ORDER BY id") + ", "
                        + get(db.s, "SELECT id FROM o ORDER BY id"));

                    // the network works again
                    Connection e = connect(network, isHttp);

                    e.createStatement().execute("INSERT INTO o VALUES (3)");
                    e.close();
                    assertEquals(message, "3", get(db.s,
                                                   "SELECT id FROM o"));
                }

                check(message, "ok", start(() -> server.shutdown()));
                db.s.execute("SHUTDOWN");
            }
        }
    }

    public void testInsert() throws Exception {
        checkRequest("insert", "0 0, 0 5",
                     (c, s) -> s.execute("INSERT INTO o VALUES (5)"));
    }

    public void testUpdate() throws Exception {
        checkRequest("update", "1 1, 0",
                     (c, s) -> s.executeUpdate("UPDATE t SET v = v + 1"));
    }

    public void testBatch() throws Exception {
        checkRequest("batch", "1 1, 0 5", (c, s) -> {
            s.addBatch("INSERT INTO o VALUES (5)");
            s.addBatch("UPDATE t SET v = v + 1");
            s.executeBatch();
        });
    }

    public void testSequence() throws Exception {
        checkRequest("sequence", "0 0, 0 1", (c, s) -> s.execute(
            "INSERT INTO o VALUES (NEXT VALUE FOR seq + 1)"));
    }

    /**
     * The preparation of the statement is lost, or its execution.
     */
    public void testPrepared() throws Exception {

        checkRequest("prepare", "0 0, 0", (c, s) -> {
            PreparedStatement p = c.prepareStatement(
                "INSERT INTO o VALUES (?)");

            p.setInt(1, 5);
            p.execute();
        });

        for (boolean isHttp : new boolean[]{ false, true }) {
            Db     db     = new Db("MVLOCKS");
            Server server = startServer(db, isHttp);

            try (TestNetwork network = new TestNetwork(server.getPort())) {
                Connection        c = connect(network, isHttp);
                PreparedStatement p = c.prepareStatement(
                    "INSERT INTO o VALUES (?)");

                for (int i = 0; i < 3; i++) {
                    p.setInt(1, i);
                    p.execute();
                }

                network.lostAnswers.set(1);
                p.setInt(1, 5);
                check("execute", "08006", start(p));
                db.s.execute("CHECKPOINT");
                assertEquals("0 1 2 5",
                             get(db.s, "SELECT id FROM o ORDER BY id"));
            }

            check("stop", "ok", start(() -> server.shutdown()));
            db.s.execute("SHUTDOWN");
        }
    }

    /**
     * Several requests one after the other, and longer ones than the buffers.
     */
    public void testLongRequests() throws Exception {

        StringBuilder text = new StringBuilder();

        for (int i = 0; i < 100000; i++) {
            text.append((char) ('a' + i % 26));
        }

        for (boolean isHttp : new boolean[]{ false, true }) {
            Db     db     = new Db("MVLOCKS");
            Server server = startServer(db, isHttp);

            db.s.execute(
                "CREATE TABLE long(id INT, c CLOB, v LONGVARCHAR, b BLOB)");

            Connection        c = connect(server);
            PreparedStatement p = c.prepareStatement(
                "INSERT INTO long VALUES (?, ?, ?, ?)");

            for (int i = 0; i < 20; i++) {
                p.setInt(1, i);
                p.setString(2, text.substring(i));
                p.setString(3, text.substring(2 * i));
                p.setBytes(4, text.substring(3 * i).getBytes("ISO-8859-1"));
                assertEquals(1, p.executeUpdate());
            }

            assertEquals(
                "20 1999810 1999620 1999430",
                get(c.createStatement(),
                    "SELECT COUNT(*), SUM(CHAR_LENGTH(c)),"
                    + " SUM(CHAR_LENGTH(v)), SUM(OCTET_LENGTH(b))"
                    + " FROM long"));
            assertEquals(text.substring(2 * 7),
                         get(c.createStatement(),
                             "SELECT v FROM long WHERE id = 7"));
            c.close();
            check("stop", "ok", start(() -> server.shutdown()));
            db.s.execute("SHUTDOWN");
        }
    }
}
