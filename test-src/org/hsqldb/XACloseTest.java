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
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.ConnectionEvent;
import javax.sql.ConnectionEventListener;
import javax.sql.XAConnection;
import javax.transaction.xa.XAResource;
import javax.transaction.xa.Xid;

import org.hsqldb.jdbc.pool.JDBCXAConnection;
import org.hsqldb.jdbc.pool.JDBCXADataSource;
import org.hsqldb.jdbc.pool.JDBCXID;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * An application closes its connection when its work is done. The transaction
 * manager commits the global transaction later.
 */
@ForSubject(JDBCXAConnection.class)
public class XACloseTest extends WaitTestCase {

    /** when the application closes its connection */
    private static final String[] TIMES = {
        "before the end", "after the end", "after prepare",
        "after the transaction"
    };

    /** how the transaction manager ends the transaction */
    private static final String[] RESULTS = {
        "one phase", "two phases", "rollback", "rollback after prepare"
    };
    private static final AtomicInteger number = new AtomicInteger();

    private interface Check {
        void run(
                String message,
                Db db,
                JDBCXADataSource source)
                throws Exception;
    }

    private static void checkAll(Check check) throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String protocol : new String[]{ "mem", "hsql", "http" }) {
            for (String mode : MODES) {
                String message = protocol + ", " + mode;

                actions.put(message, () -> {
                    Db               db     = new Db(mode);
                    Server           server = null;
                    JDBCXADataSource source = new JDBCXADataSource();

                    source.setUrl(db.url);
                    source.setUser("SA");
                    source.setPassword("");

                    if (!protocol.equals("mem")) {
                        server = startServer(db, protocol.equals("http"));

                        source.setUrl("jdbc:hsqldb:" + protocol
                                      + "://localhost:" + server.getPort()
                                      + "/wait");
                    }

                    check.run(message, db, source);

                    if (server != null) {
                        server.shutdown();
                    }

                    db.s.execute("SHUTDOWN");
                });
            }
        }

        runAll(3, actions);
    }

    private static Xid newXid() {

        byte[] id = { (byte) number.incrementAndGet(),
                      (byte) (number.get() >> 8) };

        return new JDBCXID(7, id, new byte[]{ 1 });
    }

    private static void close(Connection c, XAConnection xa, boolean isAll)
            throws SQLException {

        c.close();

        if (isAll) {
            xa.close();
        }
    }

    /** Returns the values and checks that no lock is left. */
    private String getValues(Db db) throws Exception {

        String[] result = new String[1];

        check("locked", "ok", start(() -> {
            db.s.execute("UPDATE t SET v = v WHERE id = 1");

            result[0] = get(db.s, "SELECT v FROM t WHERE id = 1") + " "
                        + get(db.s, "SELECT COUNT(*) FROM o");
        }));

        return result[0];
    }

    private static void checkSessions(String message, Db db, int count)
            throws Exception {

        String sql = "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SYSTEM_SESSIONS";

        // the server may notice the end of a connection later
        for (int i = 0; i < 100; i++) {
            if (get(db.s, sql).equals(String.valueOf(count))) {
                return;
            }

            Thread.sleep(20);
        }

        assertEquals(message, String.valueOf(count), get(db.s, sql));
    }

    /** The connection is in the state of a new one. */
    private static void checkNext(String message, XAConnection xa)
            throws SQLException {

        Connection c = xa.getConnection();

        assertTrue(message, c.getAutoCommit());
        assertEquals(message, Connection.TRANSACTION_READ_COMMITTED,
                     c.getTransactionIsolation());

        try (Statement st = c.createStatement()) {
            st.execute("SELECT * FROM session.x");
            fail(message);
        } catch (SQLException e) {
            assertEquals(message, "42501", e.getSQLState());
        }

        c.close();
    }

    public void testClose() throws Exception {

        checkAll((protocol, db, source) -> {
            JDBCXAConnection xa    = null;
            int              value = 0;
            int              rows  = 0;

            for (String time : TIMES) {
                for (String result : RESULTS) {
                    for (boolean isAll : new boolean[]{ false, true }) {
                        boolean isPrepared = result.equals("two phases")
                                             || result.endsWith("prepare");
                        String  message    = protocol + ", closed " + time
                                             + (isAll ? " (all), "
                                                      : ", ") + result;

                        // the end of the physical connection is a rollback
                        if (time.equals("after prepare") && !isPrepared
                                || time.equals("before the end") && isAll) {
                            continue;
                        }

                        if (xa == null) {
                            xa = (JDBCXAConnection) source.getXAConnection();
                        }

                        Connection c        = xa.getConnection();
                        XAResource resource = xa.getXAResource();
                        Xid        xid      = newXid();
                        Statement  st       = c.createStatement();

                        st.execute("DECLARE LOCAL TEMPORARY TABLE x(i INT)");
                        resource.start(xid, XAResource.TMNOFLAGS);
                        st.execute("UPDATE t SET v = " + (value + 1)
                                   + " WHERE id = 1");
                        st.execute("INSERT INTO o VALUES (1)");

                        if (time.equals("before the end")) {
                            close(c, xa, isAll);
                        }

                        resource.end(xid, XAResource.TMSUCCESS);

                        if (time.equals("after the end")) {
                            close(c, xa, isAll);
                        }

                        if (isPrepared) {
                            assertEquals(message, XAResource.XA_OK,
                                         resource.prepare(xid));
                        }

                        if (time.equals("after prepare")) {
                            close(c, xa, isAll);
                        }

                        if (result.startsWith("rollback")) {
                            resource.rollback(xid);
                        } else {
                            resource.commit(xid, !isPrepared);

                            value++;
                            rows++;
                        }

                        if (time.equals("after the transaction")) {
                            assertFalse(message, c.isClosed());
                            assertTrue(message, c.getAutoCommit());
                            close(c, xa, isAll);
                        }

                        assertTrue(message, c.isClosed());
                        assertEquals(message, value + " " + rows,
                                     getValues(db));

                        if (isAll) {
                            checkSessions(message, db, 1);

                            xa = null;
                        } else {
                            checkNext(message, xa);
                            checkSessions(message, db, 2);
                        }
                    }
                }
            }
        });
    }

    /**
     * The application takes several connections in one transaction.
     */
    public void testSeveralConnections() throws Exception {

        checkAll((message, db, source) -> {
            XAConnection xa       = source.getXAConnection();
            XAResource   resource = xa.getXAResource();
            Xid          xid      = newXid();

            resource.start(xid, XAResource.TMNOFLAGS);

            for (int i = 0; i < 3; i++) {
                Connection c = xa.getConnection();

                assertFalse(message, c.getAutoCommit());
                c.createStatement().execute("INSERT INTO o VALUES (1)");
                assertEquals(message, String.valueOf(i + 1),
                             get(c.createStatement(),
                                 "SELECT COUNT(*) FROM o"));
                c.close();
            }

            resource.end(xid, XAResource.TMSUCCESS);

            // the changes of others must not become part of the transaction
            for (int i = 0; i < 2; i++) {
                try {
                    xa.getConnection();
                    fail(message);
                } catch (SQLException e) {}

                if (i == 0) {
                    assertEquals(message, XAResource.XA_OK,
                                 resource.prepare(xid));
                }
            }

            resource.commit(xid, false);
            assertEquals(message, "0 3", getValues(db));
            checkNext(message, xa);

            // one is still open when the transaction ends
            xid = newXid();

            xa.getConnection().close();
            resource.start(xid, XAResource.TMNOFLAGS);

            Connection first = xa.getConnection();

            first.createStatement().execute("INSERT INTO o VALUES (1)");
            first.close();

            Connection second = xa.getConnection();

            second.createStatement().execute("INSERT INTO o VALUES (1)");
            resource.end(xid, XAResource.TMSUCCESS);
            resource.commit(xid, true);
            assertEquals(message, "0 5", getValues(db));

            // and works without a global transaction
            second.createStatement().execute("INSERT INTO o VALUES (1)");
            assertEquals(message, "0 6", getValues(db));
            second.setAutoCommit(false);
            second.createStatement().execute("INSERT INTO o VALUES (1)");
            second.rollback();
            assertEquals(message, "0 6", getValues(db));
            second.close();
            checkNext(message, xa);
            xa.close();
        });
    }

    /**
     * The user must not end the global transaction, also not when only its
     * commit is left.
     */
    public void testMethodsOfUser() throws Exception {

        checkAll((message, db, source) -> {
            XAConnection xa       = source.getXAConnection();
            XAResource   resource = xa.getXAResource();
            Xid          xid      = newXid();
            Connection   c        = xa.getConnection();

            resource.start(xid, XAResource.TMNOFLAGS);
            c.createStatement().execute("INSERT INTO o VALUES (1)");

            for (int i = 0; i < 3; i++) {
                Action[] methods = {
                    () -> c.commit(), () -> c.rollback(),
                    () -> c.setAutoCommit(true), () -> c.setSavepoint(),
                    () -> c.setSavepoint("sp"),
                    () -> c.setTransactionIsolation(
                        Connection.TRANSACTION_SERIALIZABLE)
                };

                for (int j = 0; j < methods.length; j++) {
                    try {
                        methods[j].run();
                        fail(message + ", " + i + ", " + j);
                    } catch (SQLException e) {}
                }

                if (i == 0) {
                    resource.end(xid, XAResource.TMSUCCESS);
                } else if (i == 1) {
                    resource.prepare(xid);
                }
            }

            resource.rollback(xid);
            assertEquals(message, "0 0", getValues(db));
            c.setAutoCommit(false);
            c.createStatement().execute("INSERT INTO o VALUES (1)");
            c.commit();
            assertEquals(message, "0 1", getValues(db));

            // the mode of the user is the same after the transaction
            c.createStatement().execute("INSERT INTO o VALUES (1)");
            c.commit();

            xid = newXid();

            resource.start(xid, XAResource.TMNOFLAGS);
            c.createStatement().execute("INSERT INTO o VALUES (1)");
            resource.end(xid, XAResource.TMSUCCESS);
            resource.commit(xid, true);
            assertFalse(message, c.getAutoCommit());
            assertEquals(message, "0 3", getValues(db));
            xa.close();
        });
    }

    /**
     * The connection is closed for good while the application still works.
     */
    public void testCloseInUse() throws Exception {

        checkAll((message, db, source) -> {
            XAConnection xa       = source.getXAConnection();
            XAResource   resource = xa.getXAResource();
            Connection   c        = xa.getConnection();

            resource.start(newXid(), XAResource.TMNOFLAGS);
            c.createStatement().execute("INSERT INTO o VALUES (1)");
            xa.close();
            assertEquals(message, "0 0", getValues(db));
            checkSessions(message, db, 1);
            assertTrue(message, c.isClosed());

            try {
                xa.getConnection();
                fail(message);
            } catch (SQLException e) {
                assertEquals(message, "08003", e.getSQLState());
            }
        });
    }

    /**
     * A pool gets the event when the user closes the connection and not again
     * at the end of the transaction.
     */
    public void testEvents() throws Exception {

        checkAll((message, db, source) -> {
            XAConnection  xa       = source.getXAConnection();
            XAResource    resource = xa.getXAResource();
            StringBuilder events   = new StringBuilder();

            xa.addConnectionEventListener(new ConnectionEventListener() {

                public void connectionClosed(ConnectionEvent event) {
                    events.append("closed ");
                }

                public void connectionErrorOccurred(ConnectionEvent event) {
                    events.append("error ");
                }
            });

            for (int i = 0; i < 3; i++) {
                Xid        xid = newXid();
                Connection c   = xa.getConnection();

                resource.start(xid, XAResource.TMNOFLAGS);
                c.createStatement().execute("INSERT INTO o VALUES (1)");
                c.close();
                assertEquals(message, "closed ", events.toString());
                resource.end(xid, XAResource.TMSUCCESS);
                resource.commit(xid, true);
                c.close();
                assertEquals(message, "closed ", events.toString());
                events.setLength(0);
            }

            assertEquals(message, "0 3", getValues(db));

            // the session is lost
            Connection c = xa.getConnection();

            c.abort(Runnable::run);
            assertEquals(message, "error ", events.toString());
        });
    }

    /**
     * Two databases in one transaction.
     */
    public void testTwoDatabases() throws Exception {

        checkAll((message, db, source) -> {
            Db               db2     = new Db("MVCC");
            JDBCXADataSource source2 = new JDBCXADataSource();

            source2.setUrl(db2.url);
            source2.setUser("SA");
            source2.setPassword("");

            XAConnection[] xas  = { source.getXAConnection(),
                                    source2.getXAConnection() };
            int            rows = 0;

            for (boolean isCommit : new boolean[]{ true, false, true }) {
                Xid[] xids = { newXid(), newXid() };

                for (int i = 0; i < 2; i++) {
                    Connection c = xas[i].getConnection();

                    xas[i].getXAResource().start(xids[i],
                                                 XAResource.TMNOFLAGS);
                    c.createStatement().execute("INSERT INTO o VALUES (1)");
                    c.close();
                }

                for (int i = 0; i < 2; i++) {
                    xas[i].getXAResource().end(xids[i], XAResource.TMSUCCESS);
                }

                for (int i = 0; i < 2; i++) {
                    xas[i].getXAResource().prepare(xids[i]);
                }

                for (int i = 0; i < 2; i++) {
                    if (isCommit) {
                        xas[i].getXAResource().commit(xids[i], false);
                    } else {
                        xas[i].getXAResource().rollback(xids[i]);
                    }
                }

                if (isCommit) {
                    rows++;
                }

                assertEquals(message, "0 " + rows, getValues(db));
                assertEquals(message, "0 " + rows, getValues(db2));
            }

            db2.s.execute("SHUTDOWN");
        });
    }
}
