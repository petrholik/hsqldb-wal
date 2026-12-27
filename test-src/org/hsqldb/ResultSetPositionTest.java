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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Random;

import org.hsqldb.navigator.RowSetNavigator;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * Moves in a ResultSet, compared with a simple model of the position.
 */
@ForSubject(RowSetNavigator.class)
public class ResultSetPositionTest extends WaitTestCase {

    private static final int[] SIZES = { 0, 1, 2, 3, 7, 20 };

    /**
     * The position is 0 before the first row and size + 1 after the last one.
     */
    private static class Model {

        final int size;
        int       position;

        Model(int size) {
            this.size = size;
        }

        boolean set(long newPosition) {

            position = size == 0
                       ? 0
                       : (int) Math.max(0, Math.min(newPosition, size + 1));

            return isRow();
        }

        boolean isRow() {
            return position > 0 && position <= size;
        }

        boolean absolute(int row) {
            return set(row < 0
                       ? size + 1L + row
                       : row);
        }

        boolean relative(int rows) {
            return set((long) position + rows);
        }
    }

    /** each kind of result in process and in a client */
    private void checkResults(Connection c, String message) throws Exception {

        Statement setting = c.createStatement();

        for (int memoryRows : new int[]{ 0, 1, 5 }) {
            setting.execute("SET SESSION RESULT MEMORY ROWS " + memoryRows);

            for (int concurrency : new int[]{ ResultSet.CONCUR_READ_ONLY,
                                              ResultSet.CONCUR_UPDATABLE }) {
                for (int fetch : new int[]{ 0, 1, 2, 3, 6 }) {
                    for (int size : SIZES) {
                        Statement st = c.createStatement(
                            ResultSet.TYPE_SCROLL_INSENSITIVE,
                            concurrency);

                        st.setFetchSize(fetch);

                        for (String sql : new String[] {
                            "SELECT id FROM u WHERE id <= " + size,
                            "SELECT id FROM u WHERE id <= " + size
                            + " ORDER BY id",
                            "SELECT DISTINCT id FROM u WHERE id <= " + size
                            + " ORDER BY id"
                        }) {
                            ResultSet r = st.executeQuery(sql);

                            checkMoves(message + ", " + memoryRows
                                       + " rows in memory, concurrency "
                                       + concurrency + ", fetch size "
                                       + fetch + ": " + sql, r, size);
                            r.close();
                        }

                        st.close();
                    }
                }
            }
        }
    }

    private static void checkMoves(
            String message,
            ResultSet r,
            int size)
            throws SQLException {

        Model         model  = new Model(size);
        Random        random = new Random(size);
        StringBuilder moves  = new StringBuilder(message);

        checkPosition(message, r, model);

        for (int i = 0; i < 60; i++) {
            int     kind = random.nextInt(9);
            int     n    = random.nextInt(2 * size + 5) - size - 2;
            boolean expected;
            boolean result;

            // the largest numbers do not overflow
            if (random.nextInt(12) == 0) {
                n = random.nextBoolean()
                    ? Integer.MAX_VALUE - random.nextInt(2)
                    : Integer.MIN_VALUE + random.nextInt(2);
            }

            switch (kind) {

                case 0 :
                    moves.append(" first");

                    expected = model.set(1);
                    result   = r.first();
                    break;

                case 1 :
                    moves.append(" last");

                    expected = model.set(size);
                    result   = r.last();
                    break;

                case 2 :
                    moves.append(" beforeFirst");
                    r.beforeFirst();

                    expected = model.set(0);
                    result   = expected;
                    break;

                case 3 :
                    moves.append(" afterLast");
                    r.afterLast();

                    expected = model.set(size + 1);
                    result   = expected;
                    break;

                case 4 :
                    moves.append(" previous");

                    expected = model.relative(-1);
                    result   = r.previous();
                    break;

                case 5 :
                case 6 :
                    moves.append(" absolute ").append(n);

                    expected = model.absolute(n);
                    result   = r.absolute(n);
                    break;

                case 7 :
                    moves.append(" relative ").append(n);

                    expected = model.relative(n);
                    result   = r.relative(n);
                    break;

                default :
                    moves.append(" next");

                    expected = model.relative(1);
                    result   = r.next();
            }

            assertEquals(moves.toString(), expected, result);
            checkPosition(moves.toString(), r, model);
        }
    }

    private static void checkPosition(
            String message,
            ResultSet r,
            Model model)
            throws SQLException {

        int size = model.size;

        assertEquals(message, size > 0 && model.position == 0,
                     r.isBeforeFirst());
        assertEquals(message, size > 0 && model.position == size + 1,
                     r.isAfterLast());
        assertEquals(message, size > 0 && model.position == 1, r.isFirst());
        assertEquals(message, size > 0 && model.position == size, r.isLast());
        assertEquals(message, model.isRow()
                              ? model.position
                              : 0, r.getRow());

        if (model.isRow()) {
            assertEquals(message, model.position, r.getInt(1));
        } else {
            try {
                r.getInt(1);
                fail(message);
            } catch (SQLException e) {
                assertEquals(message, "24", e.getSQLState().substring(0, 2));
            }
        }
    }

    private void createTable() throws Exception {
        open("LOCKS");
        s.execute("CREATE TABLE u(id INT PRIMARY KEY)");
        s.execute("INSERT INTO u (SELECT * FROM UNNEST(SEQUENCE_ARRAY(1, 20,"
                  + " 1)))");
    }

    public void testInProcess() throws Exception {
        createTable();
        checkResults(connect(), "mem");
    }

    public void testServer() throws Exception {

        createTable();

        Server     server = startServer(db, false);
        Connection c      = connect(server);

        checkResults(c, "hsql");
        c.close();
        server.shutdown();
    }

    /**
     * Results that do not come from a query on a table.
     */
    public void testOtherResults() throws Exception {

        createTable();

        Connection c = connect();
        Statement  st = c.createStatement(
            ResultSet.TYPE_SCROLL_INSENSITIVE,
            ResultSet.CONCUR_READ_ONLY);

        checkMoves("VALUES", st.executeQuery("VALUES 1"), 1);
        checkMoves("CALL", st.executeQuery("CALL 1"), 1);
        checkMoves("VALUES (1), (2)", st.executeQuery("VALUES (1), (2)"), 2);
        checkMoves("UNION", st.executeQuery(
            "SELECT id FROM u WHERE id < 3 UNION VALUES (3) ORDER BY 1"), 3);
        checkMoves("UNNEST", st.executeQuery(
            "SELECT * FROM UNNEST(ARRAY[1, 2, 3])"), 3);
        checkMoves("LIMIT", st.executeQuery(
            "SELECT id FROM u ORDER BY id LIMIT 3"), 3);
        st.setMaxRows(4);
        checkMoves("max rows", st.executeQuery(
            "SELECT id FROM u ORDER BY id"), 4);
    }

    /**
     * Forward only results move only forward.
     */
    public void testForwardOnly() throws Exception {

        createTable();

        ResultSet r = s.executeQuery("SELECT id FROM u ORDER BY id");

        for (int row = 1; row <= 20; row++) {
            assertTrue(r.next());
            assertEquals(row, r.getRow());

            Action[] moves = {
                () -> r.first(), () -> r.last(), () -> r.beforeFirst(),
                () -> r.afterLast(), () -> r.previous(), () -> r.absolute(1),
                () -> r.absolute(0), () -> r.relative(1), () -> r.relative(0)
            };

            for (Action move : moves) {
                try {
                    move.run();
                    fail();
                } catch (SQLException e) {
                    assertEquals("0A000", e.getSQLState());
                }
            }

            assertEquals(row, r.getInt(1));
        }

        assertFalse(r.next());
        assertFalse(r.next());
        assertTrue(r.isAfterLast());
        assertEquals(0, r.getRow());
    }
}
