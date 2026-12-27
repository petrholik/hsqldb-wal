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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.XAConnection;
import javax.transaction.xa.XAException;
import javax.transaction.xa.XAResource;
import javax.transaction.xa.Xid;

import org.hsqldb.jdbc.pool.JDBCXADataSource;
import org.hsqldb.jdbc.pool.JDBCXAResource;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A transaction manager decides by the error code of an XAException if it has
 * to call commit or rollback again. The code was always 0.
 */
@ForSubject(JDBCXAResource.class)
public class XAErrorTest extends WaitTestCase {

    private static final AtomicInteger number = new AtomicInteger();

    /** the identifier of a transaction manager, without equals() */
    private static class SimpleXid implements Xid {

        final byte[] id;
        final byte[] branch;

        SimpleXid(byte[] id, byte[] branch) {
            this.id     = id;
            this.branch = branch;
        }

        SimpleXid() {
            this(new byte[]{ (byte) number.incrementAndGet(),
                             (byte) (number.get() >> 8) }, new byte[]{ 3 });
        }

        SimpleXid copy() {
            return new SimpleXid(id.clone(), branch.clone());
        }

        public int getFormatId() {
            return 5;
        }

        public byte[] getGlobalTransactionId() {
            return id;
        }

        public byte[] getBranchQualifier() {
            return branch;
        }
    }

    /** One connection of a database and its resource. */
    private static class Source {

        final Db               db;
        final JDBCXADataSource source = new JDBCXADataSource();
        Server                 server;
        XAConnection           xa;
        XAResource             resource;

        Source(String protocol, String mode) throws Exception {

            db = new Db(mode);

            source.setUrl(db.url);
            source.setUser("SA");
            source.setPassword("");

            if (!protocol.equals("mem")) {
                server = startServer(db, protocol.equals("http"));

                source.setUrl("jdbc:hsqldb:" + protocol + "://localhost:"
                              + server.getPort() + "/wait");
            }

            open();
        }

        void open() throws SQLException {
            xa       = source.getXAConnection();
            resource = xa.getXAResource();
        }

        /** Starts a transaction with one row. */
        SimpleXid start() throws Exception {

            SimpleXid xid = new SimpleXid();

            resource.start(xid, XAResource.TMNOFLAGS);

            Connection c = xa.getConnection();

            c.createStatement().execute("INSERT INTO o VALUES (1)");
            c.close();

            return xid;
        }

        SimpleXid end() throws Exception {

            SimpleXid xid = start();

            resource.end(xid, XAResource.TMSUCCESS);

            return xid;
        }

        SimpleXid prepare() throws Exception {

            SimpleXid xid = end();

            resource.prepare(xid);

            return xid;
        }

        /** An administrator ends the transaction of the connection. */
        String release() throws Exception {

            String id = get(db.s,
                            "SELECT SESSION_ID FROM INFORMATION_SCHEMA."
                            + "SYSTEM_SESSIONS WHERE SESSION_ID"
                            + " <> SESSION_ID()");

            db.s.execute("ALTER SESSION " + id + " RELEASE");

            return id;
        }

        /** An administrator ends the session of the connection. */
        void lose() throws Exception {
            db.s.execute("ALTER SESSION " + release() + " CLOSE");
        }

        String getRows() throws SQLException {
            return get(db.s, "SELECT COUNT(*) FROM o");
        }

        /** The connection can be used for the next transaction. */
        void checkNext(String message) throws Exception {

            int rows = Integer.parseInt(getRows());

            resource.commit(end(), true);
            assertEquals(message, String.valueOf(rows + 1), getRows());

            Connection c = xa.getConnection();

            assertTrue(message, c.getAutoCommit());
            c.close();
            db.s.execute("DELETE FROM o");
        }

        void close() throws Exception {

            if (server != null) {
                server.shutdown();
            }

            db.s.execute("SHUTDOWN");
        }
    }

    private interface Check {
        void run(String message, Source source) throws Exception;
    }

    private static void checkAll(Check check) throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String protocol : new String[]{ "mem", "hsql", "http" }) {
            for (String mode : MODES) {
                String message = protocol + ", " + mode;

                actions.put(message, () -> {
                    Source source = new Source(protocol, mode);

                    check.run(message, source);
                    source.close();
                });
            }
        }

        runAll(3, actions);
    }

    private static void checkError(
            String message,
            int expected,
            Action action)
            throws Exception {

        try {
            action.run();
            fail(message);
        } catch (XAException e) {
            assertEquals(message + ": " + e, expected, e.errorCode);
        }
    }

    public void testUnknownXid() throws Exception {

        checkAll((message, source) -> {
            XAResource r = source.resource;

            for (int i = 0; i < 4; i++) {
                String    text = message + ", " + i;
                SimpleXid xid  = i == 0
                                 ? null
                                 : i == 1
                                   ? source.start()
                                   : i == 2
                                     ? source.end()
                                     : source.prepare();

                for (Xid x : new Xid[]{ new SimpleXid(), null }) {
                    int code = x == null
                               ? XAException.XAER_INVAL
                               : XAException.XAER_NOTA;

                    checkError(text, code, () -> r.commit(x, true));
                    checkError(text, code, () -> r.commit(x, false));
                    checkError(text, code, () -> r.rollback(x));
                    checkError(text, code, () -> r.prepare(x));
                    checkError(text, code, () -> r.forget(x));
                    checkError(text, code,
                               () -> r.end(x, XAResource.TMSUCCESS));
                }

                checkError(text, XAException.XAER_INVAL,
                           () -> r.start(null, XAResource.TMNOFLAGS));

                if (i == 1) {
                    r.end(xid, XAResource.TMSUCCESS);
                }

                if (i > 0) {
                    r.rollback(xid);
                    checkError(text, XAException.XAER_NOTA,
                               () -> r.rollback(xid));
                    checkError(text, XAException.XAER_NOTA,
                               () -> r.commit(xid, true));
                }

                assertEquals(text, "0", source.getRows());
                source.checkNext(text);
            }
        });
    }

    /**
     * Calls in a wrong order change nothing.
     */
    public void testWrongState() throws Exception {

        checkAll((message, source) -> {
            XAResource r   = source.resource;
            SimpleXid  xid = source.start();
            int        proto = XAException.XAER_PROTO;

            checkError(message, proto, () -> r.commit(xid, false));
            checkError(message, proto, () -> r.rollback(xid));
            checkError(message, proto, () -> r.prepare(xid));
            checkError(message, proto, () -> r.forget(xid));
            checkError(message, XAException.XAER_DUPID,
                       () -> r.start(xid, XAResource.TMNOFLAGS));
            checkError(message, proto,
                       () -> r.start(xid, XAResource.TMJOIN));
            checkError(message, proto,
                       () -> r.start(xid, XAResource.TMRESUME));
            checkError(message, XAException.XAER_INVAL,
                       () -> r.end(xid, XAResource.TMJOIN));
            r.end(xid, XAResource.TMSUCCESS);
            checkError(message, proto,
                       () -> r.end(xid, XAResource.TMSUCCESS));
            checkError(message, proto, () -> r.commit(xid, false));
            checkError(message, proto, () -> r.forget(xid));
            checkError(message, XAException.XAER_DUPID,
                       () -> r.start(xid, XAResource.TMNOFLAGS));
            checkError(message, proto,
                       () -> r.start(xid, XAResource.TMRESUME));
            checkError(message, XAException.XAER_INVAL,
                       () -> r.start(xid, XAResource.TMSUCCESS));
            r.prepare(xid);
            checkError(message, proto, () -> r.commit(xid, true));
            checkError(message, proto, () -> r.prepare(xid));
            checkError(message, proto, () -> r.forget(xid));
            checkError(message, proto,
                       () -> r.end(xid, XAResource.TMSUCCESS));
            checkError(message, proto,
                       () -> r.start(xid, XAResource.TMJOIN));
            assertEquals(message, "1", get(source.db.s,
                                           "SELECT COUNT(*) FROM"
                                           + " INFORMATION_SCHEMA."
                                           + "SYSTEM_SESSIONS WHERE"
                                           + " TRANSACTION_SIZE > 0"));
            r.commit(xid, false);
            assertEquals(message, "1", source.getRows());
            checkError(message, XAException.XAER_NOTA, () -> r.forget(xid));
            checkError(message, XAException.XAER_NOTA,
                       () -> r.start(xid, XAResource.TMRESUME));
            source.checkNext(message);
        });
    }

    /**
     * After TMFAIL the transaction can only be rolled back.
     */
    public void testMarkedForRollback() throws Exception {

        checkAll((message, source) -> {
            XAResource r = source.resource;

            for (int i = 0; i < 4; i++) {
                String    text = message + ", " + i;
                SimpleXid xid  = source.start();

                r.end(xid, XAResource.TMFAIL);

                // joined again
                if (i == 3) {
                    r.start(xid, XAResource.TMJOIN);
                    r.end(xid, XAResource.TMSUCCESS);
                }

                if (i == 0) {
                    r.rollback(xid);
                } else if (i == 1) {
                    checkError(text, XAException.XA_RBROLLBACK,
                               () -> r.commit(xid, true));
                } else {
                    checkError(text, XAException.XA_RBROLLBACK,
                               () -> r.prepare(xid));
                }

                checkError(text, XAException.XAER_NOTA, () -> r.rollback(xid));
                assertEquals(text, "0", source.getRows());
                source.checkNext(text);
            }
        });
    }

    public void testSuspend() throws Exception {

        checkAll((message, source) -> {
            XAResource r   = source.resource;
            SimpleXid  xid = source.start();

            for (int i = 0; i < 2; i++) {
                r.end(xid, XAResource.TMSUSPEND);
                checkError(message, XAException.XAER_PROTO,
                           () -> r.end(xid, XAResource.TMSUSPEND));
                r.start(xid, XAResource.TMRESUME);

                Connection c = source.xa.getConnection();

                c.createStatement().execute("INSERT INTO o VALUES (2)");
                c.close();
            }

            // ends without start
            r.end(xid, XAResource.TMSUSPEND);
            r.end(xid, XAResource.TMSUCCESS);
            checkError(message, XAException.XAER_PROTO,
                       () -> r.start(xid, XAResource.TMRESUME));
            r.commit(xid, true);
            assertEquals(message, "3", source.getRows());
            source.checkNext(message);
        });
    }

    /**
     * The session is lost in all states.
     */
    public void testLostSession() throws Exception {

        checkAll((message, source) -> {
            for (int i = 0; i < 7; i++) {
                String     text = message + ", " + i;
                XAResource r    = source.resource;
                SimpleXid  xid  = i == 0
                                  ? source.start()
                                  : i <= 3
                                    ? source.end()
                                    : source.prepare();

                source.lose();

                switch (i) {

                    case 0 :
                        r.end(xid, XAResource.TMSUCCESS);
                        r.rollback(xid);
                        break;

                    case 1 :
                        r.rollback(xid);
                        break;

                    case 2 :
                        checkError(text, XAException.XA_RBROLLBACK,
                                   () -> r.commit(xid, true));
                        break;

                    case 3 :
                        checkError(text, XAException.XA_RBROLLBACK,
                                   () -> r.prepare(xid));
                        break;

                    case 4 :
                        r.rollback(xid);
                        break;

                    // the other branches may have been committed
                    case 5 :
                        for (int j = 0; j < 2; j++) {
                            checkError(text, XAException.XA_HEURRB,
                                       () -> r.commit(xid, false));
                            assertEquals(
                                text, 1,
                                r.recover(XAResource.TMSTARTRSCAN).length);
                        }

                        r.forget(xid);
                        break;

                    case 6 :
                        checkError(text, XAException.XA_HEURRB,
                                   () -> r.commit(xid, false));
                        r.rollback(xid);
                        break;
                }

                checkError(text, XAException.XAER_NOTA, () -> r.rollback(xid));
                assertEquals(text, 0,
                             r.recover(XAResource.TMSTARTRSCAN).length);
                assertEquals(text, "0", source.getRows());

                // no new transaction with the lost session
                checkError(text, XAException.XAER_RMFAIL,
                           () -> r.start(xid, XAResource.TMNOFLAGS));
                source.open();
                source.checkNext(text);
            }
        });
    }

    /**
     * An administrator rolls the transaction back, the session stays.
     */
    public void testReleasedSession() throws Exception {

        checkAll((message, source) -> {
            XAResource r = source.resource;

            for (int i = 0; i < 6; i++) {
                String    text = message + ", " + i;
                SimpleXid xid  = i < 3
                                 ? source.end()
                                 : source.prepare();

                source.release();

                if (i % 3 == 0) {
                    r.rollback(xid);
                } else if (i < 3) {
                    boolean isOnePhase = i == 1;

                    checkError(text, XAException.XA_RBROLLBACK, () -> {
                        if (isOnePhase) {
                            r.commit(xid, true);
                        } else {
                            r.prepare(xid);
                        }
                    });
                } else {
                    checkError(text, XAException.XA_HEURRB,
                               () -> r.commit(xid, false));

                    // the next user gets the connection without forget() too
                    if (i == 4) {
                        r.forget(xid);
                    }
                }

                source.checkNext(text);
                checkError(text, XAException.XAER_NOTA, () -> r.rollback(xid));
                assertEquals(text, "0", source.getRows());
            }
        });
    }

    /**
     * The identifiers are compared by their values. The transaction manager
     * can use the arrays again.
     */
    public void testXidObjects() throws Exception {

        checkAll((message, source) -> {
            XAResource r   = source.resource;
            SimpleXid  xid = source.start();
            SimpleXid  id  = xid.copy();

            Arrays.fill(xid.id, (byte) 99);
            Arrays.fill(xid.branch, (byte) 98);
            checkError(message, XAException.XAER_NOTA,
                       () -> r.end(xid, XAResource.TMSUCCESS));
            r.end(id.copy(), XAResource.TMSUCCESS);
            r.start(id.copy(), XAResource.TMJOIN);
            r.end(id.copy(), XAResource.TMSUCCESS);
            r.prepare(id.copy());

            // other parts, the same values
            checkError(message, XAException.XAER_NOTA,
                       () -> r.commit(new SimpleXid(id.id, new byte[]{ 4 }),
                                      false));
            checkError(message, XAException.XAER_NOTA,
                       () -> r.commit(new SimpleXid(id.branch, id.id), false));

            Xid[] prepared = r.recover(XAResource.TMSTARTRSCAN
                                       | XAResource.TMENDRSCAN);

            assertEquals(message, 1, prepared.length);
            assertEquals(message, 5, prepared[0].getFormatId());
            assertTrue(message,
                       Arrays.equals(id.id,
                                     prepared[0].getGlobalTransactionId()));
            assertTrue(message,
                       Arrays.equals(id.branch,
                                     prepared[0].getBranchQualifier()));
            r.commit(prepared[0], false);
            assertEquals(message, "1", source.getRows());
            source.checkNext(message);
        });
    }

    /**
     * A transaction manager calls recover() until it returns nothing.
     */
    public void testRecover() throws Exception {

        Source             source = new Source("mem", "MVCC");
        List<XAConnection> list   = new ArrayList<>();

        for (int i = 0; i < 3; i++) {
            source.prepare();
            list.add(source.xa);
            source.open();
        }

        // these are not prepared
        source.end();
        list.add(source.xa);
        source.open();
        source.start();

        XAResource r     = list.get(0).getXAResource();
        List<Xid>  found = new ArrayList<>();
        int        flags = XAResource.TMSTARTRSCAN;

        for (int i = 0; i < 10; i++) {
            Xid[] xids = r.recover(flags);

            if (xids.length == 0) {
                break;
            }

            found.addAll(Arrays.asList(xids));

            flags = XAResource.TMNOFLAGS;
        }

        assertEquals(3, found.size());
        assertEquals(0, r.recover(XAResource.TMENDRSCAN).length);
        checkError("flags", XAException.XAER_INVAL,
                   () -> r.recover(XAResource.TMJOIN));

        // each resource can end the transaction of another one
        r.commit(found.get(0), false);
        r.rollback(found.get(1));
        r.commit(found.get(2), false);
        assertEquals(0, r.recover(XAResource.TMSTARTRSCAN).length);
        assertEquals("2", source.getRows());
        source.close();
    }

    /**
     * The same identifier is used by several threads.
     */
    public void testThreads() throws Exception {

        Source source = new Source("mem", "MVCC");

        for (int i = 0; i < 50; i++) {
            SimpleXid     xid     = new SimpleXid();
            AtomicInteger count   = new AtomicInteger();
            List<Running> threads = new ArrayList<>();

            for (int j = 0; j < 4; j++) {
                XAConnection xa = source.source.getXAConnection();

                threads.add(start(() -> {
                    try {
                        xa.getXAResource().start(xid, XAResource.TMNOFLAGS);
                        count.incrementAndGet();
                    } catch (XAException e) {
                        assertEquals(XAException.XAER_DUPID, e.errorCode);
                        xa.close();
                    }
                }));
            }

            for (Running thread : threads) {
                check("start", "ok", thread);
            }

            assertEquals(1, count.get());
        }

        source.close();
    }
}
