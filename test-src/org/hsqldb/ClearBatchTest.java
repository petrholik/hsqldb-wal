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

import org.hsqldb.jdbc.JDBCPreparedStatement;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * After clearBatch() a prepared statement can be executed without a batch. It
 * was refused with 07505 until executeBatch() was called.
 */
@ForSubject(JDBCPreparedStatement.class)
public class ClearBatchTest extends WaitTestCase {

    private static final String batch   = "07505";
    private static final String noBatch = "07506";

    private interface Test {
        void run(Connection c, PreparedStatement p) throws Exception;
    }

    /** runs the test in the same process and over a network */
    private void run(String sql, Test test) throws Exception {

        open("MVLOCKS");

        Server server = startServer(db, false);

        try {
            for (int i = 0; i < 2; i++) {
                s.execute("DELETE FROM t");

                try (Connection c = i == 0 ? connect()
                                           : connect(server);
                     PreparedStatement p = c.prepareStatement(sql)) {
                    test.run(c, p);
                }
            }
        } finally {
            server.stop();
            s.execute("SHUTDOWN");
        }
    }

    private static void add(PreparedStatement p, int id) throws SQLException {
        p.setInt(1, id);
        p.addBatch();
    }

    private void checkRows(String expected) throws SQLException {
        assertEquals(expected, get(s, "SELECT id FROM t ORDER BY id"));
    }

    private static void checkRefused(String state, Action action)
    throws Exception {

        try {
            action.run();
            fail(state);
        } catch (SQLException e) {
            assertEquals(state, e.getSQLState());
        }
    }

    private static final String insert = "INSERT INTO t(id) VALUES (?)";

    public void testExecuteUpdate() throws Exception {

        run(insert, (c, p) -> {
            add(p, 1);
            add(p, 2);
            p.clearBatch();
            assertEquals(1, p.executeUpdate());
            checkRows("2");
            p.setInt(1, 3);
            assertFalse(p.execute());
            assertEquals(1, p.getUpdateCount());
            checkRows("2 3");

            // the next batch has only its own rows
            add(p, 4);
            p.clearBatch();
            add(p, 5);
            add(p, 6);
            assertEquals(2, p.executeBatch().length);
            checkRows("2 3 5 6");
            p.setInt(1, 7);
            assertEquals(1, p.executeUpdate());
            checkRows("2 3 5 6 7");
        });
    }

    /** a batch that is not empty is not lost by mistake */
    public void testNotCleared() throws Exception {

        run(insert, (c, p) -> {
            add(p, 1);
            checkRefused(batch, () -> p.executeUpdate());
            checkRefused(batch, () -> p.execute());
            add(p, 2);
            checkRefused(batch, () -> p.executeUpdate());
            checkRows("");
            assertEquals(2, p.executeBatch().length);
            checkRows("1 2");
        });
    }

    public void testEmptyBatch() throws Exception {

        run(insert, (c, p) -> {
            p.clearBatch();
            checkRefused(noBatch, () -> p.executeBatch());
            add(p, 1);
            p.clearBatch();
            p.clearBatch();

            // the batch is empty
            assertEquals(0, p.executeBatch().length);
            checkRefused(noBatch, () -> p.executeBatch());
            add(p, 2);
            p.clearBatch();
            p.executeUpdate();
            checkRefused(noBatch, () -> p.executeBatch());
            checkRows("2");
        });
    }

    public void testFailedBatch() throws Exception {

        run(insert, (c, p) -> {
            add(p, 1);
            add(p, 1);
            checkRefused("23505", () -> p.executeBatch());

            // the batch ends also after an error
            p.setInt(1, 2);
            assertEquals(1, p.executeUpdate());
            add(p, 3);
            p.clearBatch();
            p.setInt(1, 2);
            checkRefused("23505", () -> p.executeUpdate());
            p.setInt(1, 4);
            assertEquals(1, p.executeUpdate());
            checkRows("1 2 4");
        });
    }

    public void testParameters() throws Exception {

        run(insert, (c, p) -> {
            add(p, 1);
            p.clearBatch();
            p.clearParameters();
            checkRefused("S1000", () -> p.executeUpdate());
            checkRefused("S1000", () -> p.addBatch());

            // the parameters are not cleared with the batch
            add(p, 2);
            p.clearBatch();
            p.addBatch();
            assertEquals(1, p.executeBatch().length);
            checkRows("2");
        });
    }

    public void testQuery() throws Exception {

        run("SELECT CAST(? AS INTEGER) FROM (VALUES (1))", (c, p) -> {
            add(p, 5);
            checkRefused(batch, () -> p.executeQuery());
            p.clearBatch();

            try (ResultSet rs = p.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(5, rs.getInt(1));
                assertFalse(rs.next());
            }
        });
    }

    /** a statement without parameters was never refused */
    public void testStatement() throws Exception {

        run(insert, (c, p) -> {
            try (Statement q = c.createStatement()) {
                q.addBatch("INSERT INTO t(id) VALUES (1)");
                q.clearBatch();
                q.executeUpdate("INSERT INTO t(id) VALUES (2)");
                assertEquals(0, q.executeBatch().length);
                q.addBatch("INSERT INTO t(id) VALUES (3)");
                assertEquals(1, q.executeBatch().length);
                checkRows("2 3");
            }
        });
    }
}
