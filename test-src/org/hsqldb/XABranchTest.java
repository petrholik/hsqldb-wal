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
import java.util.ArrayList;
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
import org.hsqldb.jdbc.pool.JDBCXID;
import org.hsqldb.testbase.ForSubject;

/**
 * Several connections in one global transaction and several global
 * transactions of one connection.
 */
@ForSubject(JDBCXAResource.class)
public class XABranchTest extends WaitTestCase {

    private static final AtomicInteger number = new AtomicInteger();

    /** A simple transaction manager that works as the specification says. */
    private static class Manager {

        final int              id       = number.incrementAndGet();
        final List<XAResource> branches = new ArrayList<>();
        final List<Xid>        xids     = new ArrayList<>();

        Xid newXid(int branch) {
            return new JDBCXID(1, new byte[]{ (byte) id, (byte) (id >> 8) },
                               new byte[]{ (byte) branch });
        }

        /** Resources of the same manager are used in the same branch. */
        Xid enlist(XAResource resource) throws XAException {

            for (int i = 0; i < branches.size(); i++) {
                if (branches.get(i).isSameRM(resource)) {
                    resource.start(xids.get(i), XAResource.TMJOIN);

                    return xids.get(i);
                }
            }

            Xid xid = newXid(branches.size());

            resource.start(xid, XAResource.TMNOFLAGS);
            branches.add(resource);
            xids.add(xid);

            return xid;
        }

        void end(boolean isCommit) throws XAException {

            for (int i = 0; i < branches.size() && isCommit; i++) {
                assertEquals(XAResource.XA_OK,
                             branches.get(i).prepare(xids.get(i)));
            }

            for (int i = 0; i < branches.size(); i++) {
                if (isCommit) {
                    branches.get(i).commit(xids.get(i), false);
                } else {
                    branches.get(i).rollback(xids.get(i));
                }
            }
        }
    }

    private interface Check {
        void run(String mode) throws Exception;
    }

    private static void checkAll(Check check) throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            actions.put(mode, () -> check.run(mode));
        }

        runAll(3, actions);
    }

    private static JDBCXADataSource getSource(Db db) throws Exception {

        JDBCXADataSource source = new JDBCXADataSource();

        source.setUrl(db.url);
        source.setUser("SA");
        source.setPassword("");

        return source;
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
            assertEquals(message + e, expected, e.errorCode);
        }
    }

    /**
     * All connections of a transaction are committed or rolled back.
     */
    public void testSeveralConnections() throws Exception {

        checkAll(mode -> {
            Db               db     = new Db(mode);
            JDBCXADataSource source = getSource(db);
            int              rows   = 0;

            for (int count = 1; count <= 4; count++) {
                for (boolean isCommit : new boolean[]{ true, false }) {
                    for (boolean isTogether : new boolean[]{ false, true }) {
                        String message = mode + ", " + count + ", " + isCommit
                                         + ", " + isTogether;

                        // the sessions would wait for each other
                        if (count > 1 && !mode.equals("MVCC")) {
                            for (int i = 0; i < count; i++) {
                                db.s.execute("CREATE TABLE IF NOT EXISTS o" + i
                                             + "(id INT)");
                            }
                        }

                        Manager            manager = new Manager();
                        List<XAConnection> list    = new ArrayList<>();
                        List<Xid>          xids    = new ArrayList<>();

                        for (int i = 0; i < count; i++) {
                            XAConnection xa    = source.getXAConnection();
                            String       table = mode.equals("MVCC")
                                                 || count == 1
                                                 ? "o"
                                                 : "o" + i;

                            list.add(xa);
                            xids.add(manager.enlist(xa.getXAResource()));

                            Connection c = xa.getConnection();

                            c.createStatement().execute(
                                "INSERT INTO " + table + " VALUES (1)");
                            c.close();

                            if (!isTogether) {
                                xa.getXAResource().end(xids.get(i),
                                                       XAResource.TMSUCCESS);
                            }
                        }

                        for (int i = 0; i < count && isTogether; i++) {
                            list.get(i).getXAResource().end(
                                xids.get(i),
                                XAResource.TMSUCCESS);
                        }

                        manager.end(isCommit);

                        if (isCommit) {
                            rows += count;
                        }

                        for (XAConnection xa : list) {
                            xa.close();
                        }

                        int all = Integer.parseInt(
                            get(db.s, "SELECT COUNT(*) FROM o"));

                        for (int i = 0; i < 4 && count > 1
                                && !mode.equals("MVCC"); i++) {
                            db.s.execute("CREATE TABLE IF NOT EXISTS o" + i
                                         + "(id INT)");

                            all += Integer.parseInt(
                                get(db.s, "SELECT COUNT(*) FROM o" + i));
                        }

                        assertEquals(message, rows, all);
                        assertEquals(message, "1",
                                     get(db.s, "SELECT COUNT(*) FROM"
                                         + " INFORMATION_SCHEMA."
                                         + "SYSTEM_SESSIONS"));
                    }
                }
            }

            db.s.execute("SHUTDOWN");
        });
    }

    public void testIsSameRM() throws Exception {

        Db               db     = new Db("MVCC");
        JDBCXADataSource source = getSource(db);
        XAConnection     a      = source.getXAConnection();
        XAConnection     b      = source.getXAConnection();
        XAResource       r      = a.getXAResource();

        assertTrue(r.isSameRM(r));
        assertTrue(r.isSameRM(a.getXAResource()));
        a.getConnection().close();
        assertTrue(r.isSameRM(a.getXAResource()));
        assertFalse(r.isSameRM(b.getXAResource()));
        assertFalse(r.isSameRM(
            getSource(db).getXAConnection().getXAResource()));
        assertFalse(r.isSameRM(null));
        db.s.execute("SHUTDOWN");
    }

    /**
     * A transaction manager that doesn't ask isSameRM() gets an error. The
     * work of the first connection is not lost.
     */
    public void testJoinOfOtherConnection() throws Exception {

        checkAll(mode -> {
            Db               db     = new Db(mode);
            JDBCXADataSource source = getSource(db);
            XAConnection     a      = source.getXAConnection();
            XAConnection     b      = source.getXAConnection();
            Xid              xid    = new Manager().newXid(0);

            a.getXAResource().start(xid, XAResource.TMNOFLAGS);
            a.getConnection().createStatement().execute(
                "INSERT INTO o VALUES (1)");

            for (int i = 0; i < 3; i++) {
                String message = mode + ", " + i;

                checkError(message, XAException.XAER_RMERR,
                           () -> b.getXAResource().start(xid,
                                                         XAResource.TMJOIN));
                checkError(message, XAException.XAER_RMERR,
                           () -> b.getXAResource().start(xid,
                                                         XAResource.TMRESUME));
                checkError(message, XAException.XAER_DUPID,
                           () -> b.getXAResource().start(
                               xid,
                               XAResource.TMNOFLAGS));

                if (i == 0) {
                    a.getXAResource().end(xid, XAResource.TMSUCCESS);
                } else if (i == 1) {
                    a.getXAResource().prepare(xid);
                }
            }

            // each resource can commit the transaction of another one
            b.getXAResource().commit(xid, false);
            assertEquals(mode, "1", get(db.s, "SELECT COUNT(*) FROM o"));

            // the other connection can be used
            Xid next = new Manager().newXid(0);

            b.getXAResource().start(next, XAResource.TMNOFLAGS);
            b.getConnection().createStatement().execute(
                "INSERT INTO o VALUES (1)");
            b.getXAResource().end(next, XAResource.TMSUCCESS);
            b.getXAResource().commit(next, true);
            assertEquals(mode, "2", get(db.s, "SELECT COUNT(*) FROM o"));
            db.s.execute("SHUTDOWN");
        });
    }

    /**
     * The transaction of the same connection goes on.
     */
    public void testJoinOfSameConnection() throws Exception {

        checkAll(mode -> {
            for (int[] flags : new int[][] {
                { XAResource.TMSUCCESS, XAResource.TMJOIN },
                { XAResource.TMSUSPEND, XAResource.TMRESUME }
            }) {
                Db           db       = new Db(mode);
                XAConnection xa       = getSource(db).getXAConnection();
                XAResource   resource = xa.getXAResource();
                Xid          xid      = new Manager().newXid(0);

                resource.start(xid, XAResource.TMNOFLAGS);

                for (int i = 0; i < 3; i++) {
                    Connection c = xa.getConnection();

                    c.createStatement().execute("INSERT INTO o VALUES (1)");
                    c.close();
                    resource.end(xid, flags[0]);
                    resource.start(xid, flags[1]);
                }

                resource.end(xid, XAResource.TMSUCCESS);
                resource.commit(xid, true);
                assertEquals(mode, "3", get(db.s, "SELECT COUNT(*) FROM o"));
                db.s.execute("SHUTDOWN");
            }
        });
    }

    /**
     * A session has only one transaction. A second global transaction must
     * not start before the first is committed or rolled back.
     */
    public void testSecondTransaction() throws Exception {

        checkAll(mode -> {
            for (boolean isCommit : new boolean[]{ true, false }) {
                Db           db       = new Db(mode);
                XAConnection xa       = getSource(db).getXAConnection();
                XAResource   resource = xa.getXAResource();
                Connection   c        = xa.getConnection();
                Xid          first    = new Manager().newXid(0);
                Xid          second   = new Manager().newXid(0);

                resource.start(first, XAResource.TMNOFLAGS);
                c.createStatement().execute("INSERT INTO o VALUES (1)");
                resource.end(first, XAResource.TMSUCCESS);

                for (int flags : new int[]{ XAResource.TMNOFLAGS,
                                            XAResource.TMJOIN }) {
                    checkError(mode, XAException.XAER_RMERR,
                               () -> resource.start(second, flags));
                }

                if (isCommit) {
                    resource.commit(first, true);
                } else {
                    resource.rollback(first);
                }

                resource.start(second, XAResource.TMNOFLAGS);
                c.createStatement().execute("INSERT INTO o VALUES (2)");
                resource.end(second, XAResource.TMSUCCESS);
                resource.commit(second, true);
                assertEquals(mode, isCommit
                                   ? "1 2"
                                   : "2",
                             get(db.s, "SELECT id FROM o ORDER BY id"));
                assertTrue(mode, c.getAutoCommit());
                db.s.execute("SHUTDOWN");
            }
        });
    }
}
