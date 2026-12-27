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
import java.sql.Statement;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.result.Result;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * Statement.cancel() of a network connection is sent through another
 * connection. It ends the statement, the session and its transaction go on.
 */
@ForSubject(Server.class)
public class ServerCancelTest extends WaitTestCase {

    private static final String LONG =
        "SELECT COUNT(*) FROM big a, big b, big c WHERE a.i + b.i = c.i";

    private Server     server;
    private Connection c;
    private Statement  st;

    private void openServer(String mode, boolean isHttp) throws Exception {

        open(mode);
        s.execute("CREATE TABLE big(i INT)");
        s.execute("INSERT INTO big SELECT x FROM"
                  + " UNNEST(SEQUENCE_ARRAY(1, 5000, 1)) a(x)");

        server = startServer(db, isHttp);
        c      = connect(server);
        st     = c.createStatement();

        c.setAutoCommit(false);
        st.execute("DECLARE LOCAL TEMPORARY TABLE tt(i INT)"
                   + " ON COMMIT PRESERVE ROWS");
        st.execute("INSERT INTO SESSION.tt VALUES (3)");
        st.execute("INSERT INTO o VALUES (1)");
    }

    private void closeServer() throws Exception {

        c.close();
        server.stop();
        s.execute("SHUTDOWN");
    }

    private void checkSession(String message, String id) throws Exception {

        // the server may need some time for a wrong end of the session
        Thread.sleep(100);
        assertEquals(message, id, get(st, "CALL SESSION_ID()"));
        assertEquals(message, "3", get(st, "SELECT i FROM SESSION.tt"));
        assertEquals(message, "1", get(st, "SELECT id FROM o"));

        // the changes are still uncommitted, others wait for them or not
        if (get(st, "CALL TRANSACTION_CONTROL()").equals("MVCC")) {
            assertEquals(message, "", get(s, "SELECT id FROM o"));
        }
    }

    public void testCancel() throws Exception {

        for (int k = 0; k < 6; k++) {
            boolean isHttp = k % 2 == 1;

            openServer(MODES[k / 2], isHttp);

            String            message = MODES[k / 2] + ", http " + isHttp;
            String            id      = get(st, "CALL SESSION_ID()");
            PreparedStatement p       = c.prepareStatement(LONG);

            for (int i = 0; i < 3; i++) {
                Running running = start(st, LONG);

                assertTrue(message, running.runs());
                st.cancel();
                check(message, "40502", running);
                checkSession(message, id);

                running = start(p);

                assertTrue(message, running.runs());

                // it does not matter which statement of the connection is used
                (i == 0
                 ? st
                 : p).cancel();
                check(message, "40502", running);
                checkSession(message, id);

                // nothing is executed
                st.cancel();
                p.cancel();
                checkSession(message, id);
            }

            c.commit();
            assertEquals(message, "1", get(s, "SELECT id FROM o"));
            closeServer();
        }
    }

    /**
     * A request without the secret number of the session is ignored.
     */
    public void testCancelWithWrongNumber() throws Exception {

        for (int k = 0; k < 6; k++) {
            boolean isHttp = k % 2 == 1;

            openServer(MODES[k / 2], isHttp);

            String           message = MODES[k / 2] + ", http " + isHttp;
            String           id      = get(st, "CALL SESSION_ID()");
            SessionInterface client  = c.unwrap(JDBCConnection.class)
                                        .getSession();

            for (long wrong : new long[]{ 0, 1, client.getRandomId() + 1 }) {
                client.cancel(Result.newCancelRequest(wrong, -1, ""));
                checkSession(message, id);
            }

            Running running = start(st, LONG);

            assertTrue(message, running.runs());
            client.cancel(
                Result.newCancelRequest(client.getRandomId() + 1, -1, ""));
            assertTrue(message, running.runs());
            st.cancel();
            check(message, "40502", running);
            checkSession(message, id);
            closeServer();
        }
    }

    /**
     * The session has already ended.
     */
    public void testCancelAfterClose() throws Exception {

        for (int k = 0; k < 6; k++) {
            boolean isHttp = k % 2 == 1;

            openServer(MODES[k / 2], isHttp);

            String           message = MODES[k / 2] + ", http " + isHttp;
            Connection       other   = connect(server);
            SessionInterface client  = other.unwrap(JDBCConnection.class)
                                            .getSession();
            Result request = Result.newCancelRequest(
                client.getRandomId(),
                -1,
                "");
            String id = get(st, "CALL SESSION_ID()");

            other.close();
            client.cancel(request);
            checkSession(message, id);
            closeServer();
        }
    }
}
