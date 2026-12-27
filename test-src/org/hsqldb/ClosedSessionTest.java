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
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A session is closed by another session or by the shutdown of the database.
 * Its connection must not report that a lost transaction has been committed,
 * and does not fail with an internal error.
 */
@ForSubject(Session.class)
public class ClosedSessionTest extends WaitTestCase {

    private Connection        b;
    private Statement         sb;
    private PreparedStatement p;
    private Savepoint         savepoint;

    private static final String[] WAYS = { "SHUTDOWN", "CLOSE", "RELEASE" };

    private interface Use {
        Object run() throws Exception;
    }

    private void openSession(String mode) throws Exception {

        open(mode);

        b  = connect();
        sb = b.createStatement();
        p  = b.prepareStatement("INSERT INTO o VALUES (?)");
    }

    /** Closes the session of b. */
    private void close(String way) throws Exception {

        if (way.equals("SHUTDOWN")) {
            s.execute("SHUTDOWN");

            return;
        }

        String id = get(sb, "CALL SESSION_ID()");

        if (way.equals("RELEASE")) {
            s.execute("ALTER SESSION " + id + " RELEASE");
        }

        s.execute("ALTER SESSION " + id + " CLOSE");
    }

    private static String run(Use use) {

        try {
            return String.valueOf(use.run());
        } catch (SQLException e) {
            return e.getSQLState();
        } catch (Throwable e) {
            return e.toString();
        }
    }

    private void checkCommit(String message, String way, Use use)
            throws Exception {

        for (String mode : MODES) {
            openSession(mode);
            b.setAutoCommit(false);
            sb.execute("INSERT INTO o VALUES (1)");
            close(way);
            assertEquals(mode + ", " + way + ", " + message, "08503", run(use));

            // each time
            assertEquals(mode + ", " + way + ", " + message, "08503", run(use));

            if (!way.equals("SHUTDOWN")) {
                assertEquals(mode, "", get(s, "SELECT id FROM o"));
                s.execute("SHUTDOWN");
            }

            // the end of the connection is no error
            assertEquals(mode, "ok", run(() -> {
                b.rollback();
                b.close();

                return "ok";
            }));
            assertEquals(mode, "08003", run(use));
        }
    }

    public void testCommitOfLostTransaction() throws Exception {

        for (String way : new String[]{ "SHUTDOWN", "RELEASE" }) {
            checkCommit("commit", way, () -> {
                b.commit();

                return "ok";
            });
            checkCommit("setAutoCommit", way, () -> {
                b.setAutoCommit(true);

                return "ok";
            });
            checkCommit("COMMIT", way, () -> {
                b.createStatement().execute("COMMIT");

                return "ok";
            });
            checkCommit("insert", way, () -> {
                b.createStatement().execute("INSERT INTO o VALUES (2)");

                return "ok";
            });
        }
    }

    /**
     * Nothing is lost when the session has no uncommitted changes.
     */
    public void testCommitWithoutTransaction() throws Exception {

        for (String mode : MODES) {
            for (String way : WAYS) {
                openSession(mode);
                b.setAutoCommit(false);
                sb.execute("INSERT INTO o VALUES (1)");
                b.commit();

                if (way.equals("SHUTDOWN")) {
                    s.execute("SHUTDOWN");
                } else {
                    String id = get(sb, "CALL SESSION_ID()");

                    b.rollback();
                    s.execute("ALTER SESSION " + id + " CLOSE");
                    s.execute("SHUTDOWN");
                }

                b.commit();
                b.setAutoCommit(true);
                b.close();
            }
        }
    }

    /**
     * The session that closes the database loses its changes, too.
     */
    public void testOwnShutdown() throws Exception {

        for (String mode : MODES) {
            for (String how : new String[]{
                "SHUTDOWN", "SHUTDOWN IMMEDIATELY", "SHUTDOWN COMPACT",
                "SHUTDOWN SCRIPT"
            }) {
                for (boolean isLost : new boolean[]{ true, false }) {
                    String message = mode + ", " + how + ", " + isLost;

                    openSession(mode);
                    b.setAutoCommit(false);
                    sb.execute("INSERT INTO o VALUES (1)");

                    if (!isLost) {
                        b.commit();

                        // a transaction that has changed nothing
                        assertEquals(message, "1",
                                     get(sb, "SELECT id FROM o"));
                    }

                    sb.execute(how);
                    assertEquals(message, isLost
                                          ? "08503"
                                          : "ok", run(() -> {
                        b.commit();

                        return "ok";
                    }));
                    assertEquals(message, isLost
                                          ? "08503"
                                          : "ok", run(() -> {
                        b.setAutoCommit(true);

                        return "ok";
                    }));
                    b.rollback();
                    b.close();
                }
            }

            // each statement has been committed
            openSession(mode);
            sb.execute("INSERT INTO o VALUES (1)");
            sb.execute("SHUTDOWN");
            b.commit();
            b.setAutoCommit(false);
            b.close();
        }
    }

    /**
     * The other methods of a connection whose session is closed.
     */
    public void testOtherMethods() throws Exception {

        Map<String, Use> uses = new LinkedHashMap<>();

        uses.put("setSavepoint()", () -> b.setSavepoint());
        uses.put("setSavepoint(String)", () -> b.setSavepoint("x"));
        uses.put("rollback(Savepoint)", () -> {
            b.rollback(savepoint);

            return "ok";
        });
        uses.put("releaseSavepoint", () -> {
            b.releaseSavepoint(savepoint);

            return "ok";
        });
        uses.put("getCatalog", () -> b.getCatalog());
        uses.put("getSchema", () -> b.getSchema());
        uses.put("setSchema", () -> {
            b.setSchema("PUBLIC");

            return "ok";
        });
        uses.put("prepareStatement", () -> b.prepareStatement("VALUES 1"));
        uses.put("prepareCall", () -> b.prepareCall("CALL 1"));
        uses.put("execute", () -> sb.execute("VALUES 1"));
        uses.put("executeQuery", () -> sb.executeQuery("VALUES 1"));
        uses.put("executeBatch", () -> {
            sb.addBatch("VALUES 1");

            return sb.executeBatch();
        });
        uses.put("getTables", () -> b.getMetaData().getTables(
            null, null, null, null));
        uses.put("getUserName", () -> b.getMetaData().getUserName());

        for (String way : WAYS) {
            for (Map.Entry<String, Use> entry : uses.entrySet()) {
                String message = way + ", " + entry.getKey();

                openSession("MVLOCKS");
                b.setAutoCommit(false);

                savepoint = b.setSavepoint("a");

                close(way);
                assertEquals(message, "08503", run(entry.getValue()));

                // these ones have nothing to do
                assertEquals(message, "ok", run(() -> {
                    sb.cancel();
                    p.cancel();
                    sb.close();
                    p.close();
                    b.rollback();

                    return "ok";
                }));
                b.close();

                if (!way.equals("SHUTDOWN")) {
                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    public void testIsValid() throws Exception {

        for (boolean isServer : new boolean[]{ false, true }) {
            for (String way : WAYS) {
                String message = isServer + ", " + way;

                open("MVLOCKS");

                Server server = isServer
                                ? startServer(db, false)
                                : null;

                b  = isServer
                     ? connect(server)
                     : connect();
                sb = b.createStatement();

                assertTrue(message, b.isValid(5));
                assertTrue(message, b.isValid(0));
                close(way);
                assertFalse(message, b.isValid(5));
                assertFalse(message, b.isValid(0));
                b.close();
                assertFalse(message, b.isValid(5));

                if (isServer) {
                    server.stop();
                }

                if (!way.equals("SHUTDOWN")) {
                    s.execute("SHUTDOWN");
                }
            }
        }
    }
}
