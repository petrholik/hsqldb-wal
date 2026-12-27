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

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * Prepared statements that use a table declared in the session. After the
 * table was dropped, they must not use its rows any more. When another table
 * with the same name was declared, they use this one or they are refused.
 */
@ForSubject(SessionContext.class)
public class SessionTableStatementTest extends WaitTestCase {

    private static final String KEEP = " ON COMMIT PRESERVE ROWS";
    private static final String DECLARE =
        "DECLARE LOCAL TEMPORARY TABLE x(a INT, b INT)" + KEEP;

    private interface Check {
        void run(String message, Connection c) throws Exception;
    }

    private void checkAll(Check check) throws Exception {

        for (String protocol : new String[]{ "mem", "hsql", "http" }) {
            for (String mode : MODES) {
                String message = protocol + ", " + mode;

                open(mode);

                Server     server = protocol.equals("mem")
                                    ? null
                                    : startServer(
                                        db,
                                        protocol.equals("http"));
                Connection c      = server == null
                                    ? connect()
                                    : connect(server);

                check.run(message, c);
                c.close();

                if (server != null) {
                    check(message, "ok", start(() -> server.shutdown()));
                }

                s.execute("SHUTDOWN");
            }
        }
    }

    /** Returns the rows, the number of changed rows, or the error. */
    private static String run(PreparedStatement p) {

        try {
            if (!p.execute()) {
                return "count " + p.getUpdateCount();
            }

            StringBuilder sb = new StringBuilder();
            ResultSet     rs = p.getResultSet();
            int           n  = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= n; i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }

            return sb.toString().trim();
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private static PreparedStatement[] prepare(
            Connection c,
            String... sql)
            throws SQLException {

        PreparedStatement[] list = new PreparedStatement[sql.length];

        for (int i = 0; i < sql.length; i++) {
            list[i] = c.prepareStatement(sql[i]);
        }

        return list;
    }

    private static final String[] STATEMENTS = {
        "SELECT * FROM session.x", "SELECT a FROM x",
        "INSERT INTO session.x VALUES (5, 6)",
        "UPDATE session.x SET b = 9", "DELETE FROM session.x",
        "MERGE INTO session.x USING (VALUES (5, 6)) v(i, j) ON a = i"
        + " WHEN MATCHED THEN UPDATE SET b = j"
        + " WHEN NOT MATCHED THEN INSERT VALUES (i, j)",
        "INSERT INTO o SELECT a FROM session.x",
        "UPDATE t SET v = (SELECT MAX(b) FROM session.x)",
        "DELETE FROM o WHERE id IN (SELECT a FROM session.x)",
        "SELECT id FROM t WHERE EXISTS (SELECT * FROM session.x)"
    };

    /**
     * All statements are refused after DROP TABLE and nothing is changed.
     */
    public void testDropped() throws Exception {

        checkAll((message, c) -> {
            Statement sc = c.createStatement();

            sc.execute(DECLARE);
            sc.execute("INSERT INTO session.x VALUES (1, 2)");

            PreparedStatement[] list = prepare(c, STATEMENTS);

            for (PreparedStatement p : list) {
                assertFalse(message, run(p).startsWith("4"));
            }

            s.execute("DELETE FROM o");
            s.execute("UPDATE t SET v = 0");
            sc.execute("DROP TABLE session.x");

            for (int round = 0; round < 2; round++) {
                for (int i = 0; i < list.length; i++) {
                    assertEquals(message + ": " + STATEMENTS[i], "07502",
                                 run(list[i]));
                }
            }

            assertEquals(message, "0", get(s, "SELECT COUNT(*) FROM o"));
            assertEquals(message, "0", get(s, "SELECT MAX(v) FROM t"));

            // the connection can be used
            assertEquals(message, "1 2",
                         get(sc, "SELECT id FROM t ORDER BY id"));
        });
    }

    /**
     * The table is dropped and declared again before the statements are used.
     */
    public void testDeclaredAgain() throws Exception {

        checkAll((message, c) -> {
            Statement sc = c.createStatement();

            sc.execute(DECLARE);
            sc.execute("INSERT INTO session.x VALUES (1, 2)");

            PreparedStatement[] list = prepare(c, STATEMENTS);

            sc.execute("DROP TABLE session.x");
            sc.execute(DECLARE);
            sc.execute("INSERT INTO session.x VALUES (7, 8)");
            assertEquals(message, "7 8", run(list[0]));
            assertEquals(message, "7", run(list[1]));
            assertEquals(message, "count 1", run(list[2]));
            assertEquals(message, "7 8 5 6", run(list[0]));
            assertEquals(message, "count 2", run(list[3]));
            assertEquals(message, "7 9 5 9", run(list[0]));
            assertEquals(message, "count 1", run(list[5]));
            assertEquals(message, "7 9 5 6", run(list[0]));
            assertEquals(message, "count 2", run(list[6]));
            assertEquals(message, "5 7",
                         get(s, "SELECT id FROM o ORDER BY id"));
            assertEquals(message, "count 2", run(list[7]));
            assertEquals(message, "9 9", get(s, "SELECT v FROM t"));
            assertEquals(message, "count 2", run(list[8]));
            assertEquals(message, "1 2", run(list[9]));
            assertEquals(message, "count 2", run(list[4]));
            assertEquals(message, "", run(list[0]));
            assertEquals(message, "", run(list[9]));
        });
    }

    /**
     * The new table has other columns, or the same ones in another order.
     */
    public void testOtherColumns() throws Exception {

        checkAll((message, c) -> {
            Statement sc = c.createStatement();

            sc.execute(DECLARE);

            PreparedStatement[] list = prepare(
                c, "SELECT a FROM session.x", "SELECT * FROM session.x",
                "INSERT INTO session.x (a) VALUES (?)",
                "UPDATE session.x SET a = ? WHERE b IS NULL");

            sc.execute("DROP TABLE session.x");
            sc.execute("DECLARE LOCAL TEMPORARY TABLE x(b INT, a INT)"
                       + KEEP);
            sc.execute("INSERT INTO session.x VALUES (1, 2)");
            assertEquals(message, "2", run(list[0]));

            // the names of the columns are different
            assertTrue(message, "1 2 07502".contains(run(list[1])));
            list[2].setInt(1, 3);
            assertEquals(message, "count 1", run(list[2]));
            assertEquals(message, "null 3",
                         get(sc, "SELECT b || '' FROM session.x WHERE a = 3")
                         + " "
                         + get(sc, "SELECT a FROM session.x WHERE a = 3"));
            list[3].setInt(1, 4);
            assertEquals(message, "count 1", run(list[3]));
            assertEquals(message, "2 4",
                         get(sc, "SELECT a FROM session.x ORDER BY a"));

            // other types
            sc.execute("DROP TABLE session.x");
            sc.execute("DECLARE LOCAL TEMPORARY TABLE x(a VARCHAR(10))"
                       + KEEP);
            sc.execute("INSERT INTO session.x VALUES ('text')");
            assertEquals(message, "text", run(list[0]));
            assertEquals(message, "07502", run(list[1]));
            assertEquals(message, "07502", run(list[3]));
            assertEquals(message, "text", get(sc, "SELECT a FROM session.x"));

            // the same text prepared again
            assertEquals(message, "text",
                         run(c.prepareStatement("SELECT a FROM session.x")));
        });
    }

    /**
     * A name without SESSION means the declared table when there is one, and
     * otherwise the table of the schema.
     */
    public void testNameOfSchemaTable() throws Exception {

        checkAll((message, c) -> {
            Statement         sc = c.createStatement();
            PreparedStatement p  = c.prepareStatement("SELECT id FROM o");
            PreparedStatement q  = c.prepareStatement(
                "SELECT id FROM public.o");
            PreparedStatement d  = c.prepareStatement("DELETE FROM o");

            s.execute("INSERT INTO o VALUES (1)");
            assertEquals(message, "1", run(p));

            for (int i = 0; i < 2; i++) {
                sc.execute("DECLARE LOCAL TEMPORARY TABLE o(id INT)" + KEEP);
                sc.execute("INSERT INTO session.o VALUES (2)");
                assertEquals(message, "2", run(p));
                assertEquals(message, "1", run(q));
                assertEquals(message, "count 1", run(d));
                assertEquals(message, "", run(p));
                sc.execute("DROP TABLE session.o");
                assertEquals(message, "1", run(p));
                assertEquals(message, "1", run(q));
            }

            assertEquals(message, "count 1", run(d));
            assertEquals(message, "", run(q));
        });
    }

    /**
     * Batches, transactions, and the table of another session.
     */
    public void testBatchAndTransaction() throws Exception {

        checkAll((message, c) -> {
            Statement  sc    = c.createStatement();
            Connection other = connect();
            Statement  so    = other.createStatement();

            so.execute(DECLARE);

            PreparedStatement po = other.prepareStatement(
                "INSERT INTO session.x VALUES (3, 3)");

            sc.execute(DECLARE);

            PreparedStatement p = c.prepareStatement(
                "INSERT INTO session.x VALUES (?, 1)");

            c.setAutoCommit(false);
            p.setInt(1, 1);
            p.executeUpdate();
            sc.execute("INSERT INTO o VALUES (1)");
            sc.execute("DROP TABLE session.x");
            p.setInt(1, 2);
            p.addBatch();
            p.setInt(1, 3);
            p.addBatch();

            try {
                p.executeBatch();
                fail(message);
            } catch (SQLException e) {}

            sc.execute(DECLARE);
            assertEquals(message, "", get(sc, "SELECT a FROM session.x"));
            c.commit();
            assertEquals(message, "", get(sc, "SELECT a FROM session.x"));
            assertEquals(message, "1", get(s, "SELECT id FROM o"));

            // a batch prepared again
            p = c.prepareStatement("INSERT INTO session.x VALUES (?, 2)");

            sc.execute("DROP TABLE session.x");
            sc.execute(DECLARE);
            p.setInt(1, 4);
            p.addBatch();
            p.setInt(1, 5);
            p.addBatch();
            assertEquals(message, 2, p.executeBatch().length);
            c.rollback();
            assertEquals(message, "", get(sc, "SELECT a FROM session.x"));

            // the table of the other session is not affected
            assertEquals(message, "count 1", run(po));
            assertEquals(message, "3", get(so, "SELECT a FROM session.x"));
            other.close();
        });
    }
}
