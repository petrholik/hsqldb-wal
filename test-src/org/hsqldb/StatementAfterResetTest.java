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

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A statement prepared before ALTER SESSION RESET ALL does the same afterwards
 * or fails. It must never execute the text of another prepared statement.
 */
@ForSubject(StatementManager.class)
public class StatementAfterResetTest extends WaitTestCase {

    private interface Check {
        void run(String message, Connection c) throws Exception;
    }

    private void checkAll(Check check) throws Exception {

        for (String protocol : new String[]{ "mem", "hsql", "http" }) {
            open("MVLOCKS");

            Server     server = protocol.equals("mem")
                                ? null
                                : startServer(db, protocol.equals("http"));
            Connection c      = server == null
                                ? connect()
                                : connect(server);

            check.run(protocol, c);
            c.close();

            if (server != null) {
                check(protocol, "ok", start(() -> server.shutdown()));
            }

            s.execute("SHUTDOWN");
        }
    }

    /** Executes the statement. Returns true if it is still valid. */
    private static boolean execute(
            String message,
            PreparedStatement p)
            throws SQLException {

        try {
            p.execute();

            return true;
        } catch (SQLException e) {
            assertEquals(message + ": " + e, "07502", e.getSQLState());

            return false;
        }
    }

    public void testOtherStatements() throws Exception {

        checkAll((message, c) -> {
            Statement           sc    = c.createStatement();
            PreparedStatement[] first = {
                c.prepareStatement("INSERT INTO o VALUES (1)"),
                c.prepareStatement("UPDATE t SET v = 5 WHERE id = 1"),
                c.prepareStatement("SELECT id FROM t ORDER BY id"),
                c.prepareStatement("INSERT INTO o VALUES (3)",
                                   Statement.RETURN_GENERATED_KEYS)
            };

            sc.execute("ALTER SESSION RESET ALL");

            PreparedStatement[] second = {
                c.prepareStatement("DELETE FROM t"),
                c.prepareStatement("DELETE FROM o"),
                c.prepareStatement("DROP TABLE o"),
                c.prepareStatement("DROP TABLE t"),
                c.prepareStatement("DELETE FROM t WHERE id = 1")
            };

            for (int i = 0; i < 2; i++) {
                String expected = "";

                s.execute("DELETE FROM o");
                s.execute("UPDATE t SET v = 0");

                if (execute(message, first[0])) {
                    expected += "1 ";
                }

                if (execute(message, first[3])) {
                    expected += "3";
                }

                assertEquals(message, expected.trim(),
                             get(s, "SELECT id FROM o ORDER BY id"));
                assertEquals(message,
                             execute(message, first[1])
                             ? "5 0"
                             : "0 0",
                             get(s, "SELECT v FROM t ORDER BY id"));

                if (execute(message, first[2])) {
                    ResultSet rs = first[2].getResultSet();

                    assertTrue(rs.next());
                    assertEquals(message, 1, rs.getInt(1));
                }

                // the statements are compiled again
                s.execute("CREATE TABLE other" + i + "(i INT)");
            }

            // the new ones are not affected
            assertEquals(message, 1, second[4].executeUpdate());
            assertEquals(message, 1, second[0].executeUpdate());

            for (PreparedStatement p : first) {
                p.close();
            }

            // closing the old ones does not remove the new ones
            assertEquals(message, 0, second[0].executeUpdate());
            second[2].execute();
        });
    }

    /**
     * With parameters, after several resets, and with calls and batches.
     */
    public void testParameters() throws Exception {

        checkAll((message, c) -> {
            Statement sc = c.createStatement();

            s.execute("CREATE PROCEDURE p(IN a INT) MODIFIES SQL DATA"
                      + " INSERT INTO o VALUES (a)");

            for (int i = 0; i < 4; i++) {
                PreparedStatement insert = c.prepareStatement(
                    "INSERT INTO o VALUES (?)");
                CallableStatement call   = c.prepareCall("CALL p(?)");
                PreparedStatement batch  = c.prepareStatement(
                    "INSERT INTO o VALUES (100 + ?)");

                insert.setInt(1, 1);
                insert.execute();
                call.setInt(1, 2);
                call.execute();
                batch.setInt(1, 3);
                batch.addBatch();
                batch.setInt(1, 4);
                batch.addBatch();
                sc.execute("ALTER SESSION RESET ALL");

                PreparedStatement other = c.prepareStatement(
                    "DELETE FROM t WHERE id = ?");
                PreparedStatement next  = c.prepareStatement(
                    "DELETE FROM t WHERE id = 2 AND v < ?");
                PreparedStatement last  = c.prepareStatement(
                    "DELETE FROM t WHERE 200 > ?");
                String            rows  = "1 2";

                insert.setInt(1, 5);
                call.setInt(1, 6);

                if (execute(message, insert)) {
                    rows += " 5";
                }

                if (execute(message, call)) {
                    rows += " 6";
                }

                try {
                    batch.executeBatch();

                    rows += " 103 104";
                } catch (SQLException e) {}

                assertEquals(message, rows,
                             get(s, "SELECT id FROM o ORDER BY id"));
                assertEquals(message, "1 2",
                             get(s, "SELECT id FROM t ORDER BY id"));
                s.execute("DELETE FROM o");
                other.setInt(1, 7);
                assertEquals(0, other.executeUpdate());
                next.setInt(1, -1);
                assertEquals(0, next.executeUpdate());
                last.setInt(1, 300);
                assertEquals(0, last.executeUpdate());
            }
        });
    }
}
