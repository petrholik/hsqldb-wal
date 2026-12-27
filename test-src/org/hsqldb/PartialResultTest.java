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
import java.sql.Statement;

import org.hsqldb.jdbc.JDBCResultSet;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * With a fetch size, the rows of a result are read from the server in parts.
 * When the result had been closed at the end of its transaction, reading the
 * next part closed the connection, and the program got an exception that is
 * not an SQLException. It is now the error 24501 and the connection is kept.
 */
@ForSubject(JDBCResultSet.class)
public class PartialResultTest extends WaitTestCase {

    private static final int    ROWS   = 45;
    private static final String closed = "24501";

    private static final int hold    = ResultSet.HOLD_CURSORS_OVER_COMMIT;
    private static final int close   = ResultSet.CLOSE_CURSORS_AT_COMMIT;
    private static final int read    = ResultSet.CONCUR_READ_ONLY;
    private static final int update  = ResultSet.CONCUR_UPDATABLE;
    private static final int forward = ResultSet.TYPE_FORWARD_ONLY;
    private static final int scroll  = ResultSet.TYPE_SCROLL_INSENSITIVE;

    private Server     server;
    private Connection c;

    private interface Change {
        void run(Connection c, Statement q) throws SQLException;
    }

    protected void setUp() throws Exception {

        open("MVLOCKS");
        s.execute("CREATE TABLE r(id INT PRIMARY KEY, v INT)");
        s.execute("INSERT INTO r SELECT i, i * 2 FROM"
                  + " UNNEST(SEQUENCE_ARRAY(1, " + ROWS + ", 1)) AS q(i)");
        start(false);
    }

    private void start(boolean isHttp) throws Exception {

        if (server != null) {
            c.close();
            server.stop();
        }

        server = startServer(db, isHttp);
        c      = connect(server);
    }

    protected void tearDown() throws Exception {
        c.close();
        server.stop();
        s.execute("SHUTDOWN");
    }

    /**
     * Reads some rows, makes the change and reads the other rows. Returns the
     * error, or null if all rows have been read.
     */
    private String read(int type, int concurrency, int holdability,
                        boolean isAutoCommit, int fetchSize, int first,
                        boolean isPrepared, Change change)
    throws SQLException {

        String sql   = "SELECT * FROM r";
        String state = null;

        c.setAutoCommit(isAutoCommit);

        try (Statement p = isPrepared
                           ? c.prepareStatement(sql, type, concurrency,
                               holdability)
                           : c.createStatement(type, concurrency,
                               holdability);
             Statement q = c.createStatement()) {
            p.setFetchSize(fetchSize);

            ResultSet rs = isPrepared
                           ? ((PreparedStatement) p).executeQuery()
                           : p.executeQuery(sql);

            for (int i = 1; i <= ROWS; i++) {
                if (i == first + 1) {
                    change.run(c, q);
                }

                if (!rs.next()) {
                    fail("no row " + i);
                }

                try {
                    assertEquals(i, rs.getInt(1));
                    assertEquals(i * 2, rs.getInt("V"));
                    assertNull(state);
                } catch (SQLException e) {
                    state = e.getSQLState();

                    // the rows of the current part have been sent
                    assertTrue("row " + i, i > fetchSize);
                }
            }

            // the last part can be read or not, the end is known
            assertFalse(rs.next());
            rs.close();

            // the connection is not lost
            assertEquals("45", get(q, "SELECT COUNT(*) FROM r"));
        }

        if (!isAutoCommit) {
            c.commit();
        }

        c.setAutoCommit(true);

        return state;
    }

    private void check(String expected, int concurrency, int holdability,
                       boolean isAutoCommit, Change change)
    throws SQLException {

        for (int type : new int[]{ forward, scroll }) {
            for (boolean isPrepared : new boolean[]{ true, false }) {
                assertEquals(expected,
                             read(type, concurrency, holdability,
                                  isAutoCommit, 10, 5, isPrepared, change));
            }
        }
    }

    private static final Change none     = (c, q) -> {};
    private static final Change commit   = (c, q) -> c.commit();
    private static final Change rollback = (c, q) -> c.rollback();
    private static final Change query    = (c, q) -> get(q,
        "SELECT * FROM t");
    private static final Change write    = (c, q) -> q.executeUpdate(
        "UPDATE t SET v = v + 1");
    private static final Change ddl      = (c, q) -> {
        q.execute("CREATE TABLE d(i INT)");
        q.execute("DROP TABLE d");
    };
    private static final Change error    = (c, q) -> {
        try {
            q.execute("SELECT * FROM missing");
            fail();
        } catch (SQLException e) {}
    };
    private static final Change reset    = (c, q) -> q.execute(
        "ALTER SESSION RESET RESULT SETS");

    /** the result is kept until it is closed */
    public void testHoldable() throws Exception {

        for (Change change : new Change[]{ none, commit, rollback, query,
            write, ddl, error }) {
            check(null, read, hold, true, change);
            check(null, read, hold, false, change);
        }
    }

    public void testCloseAtCommit() throws Exception {

        for (Change change : new Change[]{ none, query, write, error }) {
            check(null, read, close, false, change);
        }

        for (Change change : new Change[]{ commit, rollback, ddl }) {
            check(closed, read, close, false, change);
        }

        // each statement ends the transaction
        for (Change change : new Change[]{ commit, query, write, ddl }) {
            check(closed, read, close, true, change);
        }

        check(null, read, close, true, none);
    }

    public void testUpdatable() throws Exception {

        for (int holdability : new int[]{ hold, close }) {
            for (Change change : new Change[]{ none, query, write, error }) {
                check(null, update, holdability, false, change);
            }

            for (Change change : new Change[]{ commit, rollback, ddl }) {
                check(closed, update, holdability, false, change);
            }
        }
    }

    public void testReset() throws Exception {

        for (int holdability : new int[]{ hold, close }) {
            check(closed, read, holdability, true, reset);
            check(closed, update, holdability, true, reset);
        }
    }

    /** all parts that begin before and after the change */
    public void testFetchSizes() throws Exception {

        for (int fetchSize : new int[]{ 1, 2, 7, 44 }) {
            for (int first : new int[]{ 1, 2, 7, 13, 14, 15, 44 }) {
                boolean isLast = first >= (ROWS - 1) / fetchSize * fetchSize
                                          + 1;

                assertEquals(fetchSize + " " + first, isLast ? null
                                                             : closed,
                             read(forward, read, close, false, fetchSize,
                                  first, false, commit));
                assertNull(read(forward, read, hold, false, fetchSize, first,
                                false, commit));
            }
        }

        // the whole result is sent at once
        for (int fetchSize : new int[]{ 0, ROWS, 100 }) {
            assertNull(read(forward, read, close, false, fetchSize, 1, false,
                            commit));
        }
    }

    public void testHttp() throws Exception {

        start(true);
        assertNull(read(forward, read, hold, false, 20, 5, false, commit));
        assertEquals(closed, read(forward, read, close, false, 20, 5, false,
                                  commit));
        assertEquals(closed, read(scroll, update, hold, false, 20, 5, true,
                                  rollback));
    }

    /** the parts that have not been sent are missing in both directions */
    public void testScroll() throws Exception {

        c.setAutoCommit(false);

        try (Statement q = c.createStatement(scroll, read, close)) {
            q.setFetchSize(10);

            ResultSet rs = q.executeQuery("SELECT * FROM r");

            assertTrue(rs.absolute(25));
            assertEquals(25, rs.getInt(1));
            assertTrue(rs.first());
            assertEquals(1, rs.getInt(1));
            assertTrue(rs.absolute(-1));
            assertEquals(ROWS, rs.getInt(1));
            assertTrue(rs.absolute(22));
            assertEquals(22, rs.getInt(1));
            c.commit();

            for (int i : new int[]{ 21, 30, 25 }) {
                assertTrue(rs.absolute(i));
                assertEquals(i, rs.getInt(1));
            }

            for (int i : new int[]{ 20, 31, 1, ROWS }) {
                assertTrue(rs.absolute(i));

                try {
                    rs.getInt(1);
                    fail("row " + i);
                } catch (SQLException e) {
                    assertEquals(closed, e.getSQLState());
                }
            }

            // the rows that are known can still be read
            assertTrue(rs.absolute(23));
            assertEquals(23, rs.getInt(1));
        }
    }

    /** the getters and the updates */
    public void testMethods() throws Exception {

        c.setAutoCommit(false);

        Statement q  = c.createStatement(forward, update, close);
        Statement q2 = c.createStatement();

        q.setFetchSize(10);

        ResultSet rs = q.executeQuery("SELECT * FROM r");

        for (int i = 0; i < 11; i++) {
            rs.next();
        }

        c.commit();

        Action[] actions = {
            () -> rs.getInt(1), () -> rs.getString(1), () -> rs.getObject(2),
            () -> rs.getObject(2, Long.class), () -> rs.getBigDecimal("V"),
            () -> rs.getBytes(1), () -> rs.getClob(1), () -> rs.getTime(1),
            () -> rs.getCharacterStream(1), () -> rs.getDate(1),
            () -> rs.deleteRow(), () -> {
                rs.updateInt(2, 5);
                rs.updateRow();
            }
        };

        for (int i = 0; i < actions.length; i++) {
            try {
                actions[i].run();
                fail("" + i);
            } catch (SQLException e) {
                assertEquals("" + i, closed, e.getSQLState());
            }

            assertEquals("45", get(q2, "SELECT COUNT(*) FROM r WHERE v = id *"
                                       + " 2"));
        }
    }

    /** the result of another statement is not closed with the first one */
    public void testTwoResults() throws Exception {

        try (Statement q = c.createStatement();
             Statement p = c.createStatement()) {
            q.setFetchSize(10);
            p.setFetchSize(10);

            ResultSet rs1 = q.executeQuery("SELECT id FROM r");
            ResultSet rs2 = p.executeQuery("SELECT v FROM r");

            for (int i = 1; i <= ROWS; i++) {
                assertTrue(rs2.next());
                assertEquals(i * 2, rs2.getInt(1));

                if (i <= 15) {
                    assertTrue(rs1.next());
                    assertEquals(i, rs1.getInt(1));
                } else {
                    rs1.close();
                }
            }
        }
    }
}
