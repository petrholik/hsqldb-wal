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
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

import org.hsqldb.server.Server;
import org.hsqldb.server.ServerConstants;
import org.hsqldb.testbase.ForSubject;

/**
 * A server is stopped while its sessions wait for each other or execute
 * statements that do not end. The database can be used by other connections
 * and by another server afterwards.
 */
@ForSubject(Server.class)
public class ServerStopTest extends WaitTestCase {

    private static final String LOOP =
        "BEGIN ATOMIC DECLARE i INT DEFAULT 1; UPDATE t SET v = v + 1;"
        + " WHILE i > 0 DO SET i = MOD(i, 9) + 1; END WHILE; END";

    /** Overridden to test another protocol. */
    protected boolean isHttp() {
        return false;
    }

    /** The connection is closed. HTTP has an own code for a lost session. */
    protected static boolean isClosed(String state) {
        return state != null
               && (state.startsWith("08") || state.equals("S0504"));
    }

    /** Closes the connections of a server. */
    private interface Stop {
        void run(Server server) throws Exception;
    }

    private void checkStop(
            String message,
            String mode,
            int what,
            boolean isStopped,
            boolean isClosed,
            Stop stop)
            throws Exception {

        Db db = new Db(mode);

        db.s.execute("CREATE PROCEDURE endless() MODIFIES SQL DATA " + LOOP);

        Server       server  = startServer(db, isHttp());
        Connection[] list    = { connect(server), connect(server),
                                 connect(server) };
        Connection   idle    = list[what == 2
                                    ? 1
                                    : 0];
        Connection   other   = list[what == 2
                                    ? 0
                                    : 1];
        Statement    si      = idle.createStatement();
        Statement    so      = other.createStatement();
        Running      running = null;

        // the last one has executed a statement and does nothing
        list[2].createStatement().execute("INSERT INTO o VALUES (1)");
        idle.setAutoCommit(false);

        if (what < 3) {
            si.execute("UPDATE t SET v = 5");
        }

        if (what > 0) {
            running = new Running(
                other,
                () -> so.execute(what == 3
                                 ? "CALL endless()"
                                 : "UPDATE t SET v = 7"));

            assertTrue(message, running.runs());
        }

        check(message, "ok", new Running(() -> stop.run(server)));

        if (isStopped) {
            waitForState(message, server);
        } else {
            assertEquals(message, ServerConstants.SERVER_STATE_ONLINE,
                         server.getState());
        }

        boolean isDone = false;

        if (running != null) {
            String state = running.getState(LIMIT);

            // the waiting statement may end after the lock has been released
            isDone = what < 3 && "ok".equals(state);

            assertTrue(message + " " + state,
                       isDone || "40001".equals(state) || isClosed(state));
        }

        for (Connection c : list) {
            String state = "ok";

            try {
                c.createStatement().execute("VALUES 1");
            } catch (SQLException e) {
                state = e.getSQLState();
            }

            assertTrue(message + " " + state, isClosed(state));
            c.close();
        }

        String values = "0 0";

        if (!isClosed) {
            values = checkUsable(message, db);

            // its connection can also be closed before it returns
            assertTrue(message + " " + values,
                       values.equals("0 0") && !isDone
                       || (what == 1 || what == 2) && values.equals("7 7"));
        }

        if (!isStopped) {
            Connection c = connect(server);

            assertEquals(message, values,
                         get(c.createStatement(), "SELECT v FROM t"));
            c.close();
            check(message, "ok", new Running(() -> server.stop()));
            waitForState(message, server);
        }

        if (!isClosed) {

            // the database is still open and can have another server
            Server     next = startServer(db, isHttp());
            Connection c    = connect(next);

            assertEquals(message, "1",
                         get(c.createStatement(), "SELECT id FROM o"));
            check(message, "ok", new Running(() -> next.stop()));
            waitForState(message, next);
            c.close();
            db.s.execute("SHUTDOWN");
        }
    }

    private static void waitForState(String message, Server server)
            throws Exception {

        long limit = System.currentTimeMillis() + LIMIT;

        while (server.getState() != ServerConstants.SERVER_STATE_SHUTDOWN) {
            assertTrue(message + " " + server.getStateDescriptor(),
                       System.currentTimeMillis() < limit);
            Thread.sleep(10);
        }
    }

    /** No session of the server is left, and no lock. Returns the values. */
    private static String checkUsable(
            String message,
            Db db)
            throws Exception {

        assertEquals(
            message,
            "1",
            get(db.s, "SELECT COUNT(*) FROM"
                + " INFORMATION_SCHEMA.SYSTEM_SESSIONS"));
        check(message, "ok", new Running(() -> {
            db.s.execute("UPDATE t SET v = v + 1");
            db.s.execute("UPDATE t SET v = v - 1");
        }));

        return get(db.s, "SELECT v FROM t");
    }

    private void checkAll(
            String name,
            boolean isStopped,
            boolean isClosed,
            Stop stop)
            throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {

            // 0: only idle sessions, 1, 2: one session waits for another one,
            // 3: an endless loop
            for (int what = 0; what < 4; what++) {
                String    message = name + ", " + mode + ", " + what;
                final int n       = what;

                actions.put(
                    message,
                    () -> checkStop(
                        message, mode, n, isStopped, isClosed, stop));
            }
        }

        runAll(6, actions);
    }

    public void testStop() throws Exception {
        checkAll("stop", true, false, server -> server.stop());
    }

    public void testShutdown() throws Exception {
        checkAll("shutdown", true, false, server -> server.shutdown());
    }

    public void testCloseConnections() throws Exception {
        checkAll("close", false, false,
                 server -> server.signalCloseAllServerConnections());
    }

    public void testShutdownWithCatalogs() throws Exception {
        checkAll("immediately", true, true,
                 server -> server.shutdownWithCatalogs(
                     Database.CLOSEMODE_IMMEDIATELY));
    }

    public void testShutdownCatalogs() throws Exception {
        checkAll("catalogs", true, true, server -> server.shutdownCatalogs(
            Database.CLOSEMODE_IMMEDIATELY));
    }

    /**
     * One of the network sessions executes SHUTDOWN.
     */
    public void testShutdownStatement() throws Exception {
        checkAll("statement", true, true, server -> {
            try (Connection c = connect(server)) {
                c.createStatement().execute("SHUTDOWN IMMEDIATELY");
            }
        });
    }
}
