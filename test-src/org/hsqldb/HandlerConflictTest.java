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
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * A routine with a condition handler and a row that is changed by another
 * transaction. In MVCC the whole statement is repeated after the other
 * transaction has ended. The handler took this for an error of the routine
 * and went on. Then the statement was repeated, so that some changes were
 * made twice, and COMMIT failed with a NullPointerException.
 */
@ForSubject(StatementCompound.class)
public class HandlerConflictTest extends TestCase {

    private static int count;

    //
    private String     url;
    private Connection one;
    private Connection two;
    private Statement  s1;
    private Statement  s2;

    private void open(String model, String rollback,
                      String isolation) throws SQLException {

        url = "jdbc:hsqldb:mem:handlerconflict" + count++;
        one = DriverManager.getConnection(url, "SA", "");
        s1  = one.createStatement();

        s1.execute("SET DATABASE TRANSACTION CONTROL " + model);
        s1.execute("SET DATABASE TRANSACTION ROLLBACK ON CONFLICT "
                   + rollback);
        s1.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT)");
        s1.execute("CREATE TABLE l(n INT GENERATED ALWAYS AS IDENTITY, m"
                   + " VARCHAR(20))");
        s1.execute("INSERT INTO t VALUES (1, 0), (2, 0)");

        two = DriverManager.getConnection(url, "SA", "");
        s2  = two.createStatement();

        for (Connection c : new Connection[]{ one, two }) {
            try (Statement s = c.createStatement()) {
                s.execute("SET SESSION CHARACTERISTICS AS TRANSACTION"
                          + " ISOLATION LEVEL " + isolation);
            }

            c.setAutoCommit(false);
        }
    }

    private void close() throws SQLException {
        one.close();
        two.close();

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            c.createStatement().execute("SHUTDOWN IMMEDIATELY");
        }
    }

    private static String get(Statement s, String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        }

        return sb.toString().trim();
    }

    /**
     * The first session changes a row, the second one executes the statement,
     * then the first one commits or rolls back. Returns the SQL state or null.
     */
    private String conflict(String sql, boolean commit) throws Exception {

        String[] state = new String[1];

        // the snapshot of the transaction
        get(s2, "SELECT x FROM t");
        s1.execute("UPDATE t SET x = 10 WHERE id = 1");

        Thread thread = new Thread(() -> {
            try {
                s2.execute(sql);
            } catch (SQLException e) {
                state[0] = e.getSQLState();
            }
        });

        thread.start();

        // until the statement waits or has ended
        for (int i = 0; i < 500 && thread.isAlive(); i++) {
            Thread.sleep(2);

            if (thread.getState() == Thread.State.WAITING) {
                break;
            }
        }

        if (commit) {
            one.commit();
        } else {
            one.rollback();
        }

        thread.join(20000);
        assertFalse(sql, thread.isAlive());

        return state[0];
    }

    private static String procedure(String handler) {

        return "CREATE PROCEDURE p() MODIFIES SQL DATA BEGIN ATOMIC DECLARE "
               + handler + " INSERT INTO l(m) VALUES ('handler'); INSERT INTO"
               + " l(m) VALUES ('before'); UPDATE t SET x = x + 1 WHERE id = 1;"
               + " INSERT INTO l(m) VALUES ('after'); END";
    }

    /** the statement is repeated and the handler is not used */
    public void testRepeated() throws Exception {

        for (String rollback : new String[]{ "TRUE", "FALSE" }) {
            for (String type : new String[]{ "CONTINUE", "EXIT", "UNDO" }) {
                for (String condition : new String[]{ "SQLEXCEPTION",
                                                      "SQLSTATE '40501'",
                                                      "SQLSTATE '40001'" }) {
                    for (boolean commit : new boolean[]{ true, false }) {
                        open("MVCC", rollback, "READ COMMITTED");
                        s1.execute(procedure(type + " HANDLER FOR "
                                             + condition));

                        String message = type + " " + condition + " "
                                         + rollback + " " + commit;

                        assertNull(message, conflict("CALL p()", commit));
                        two.commit();
                        assertEquals(message, "before after",
                                     get(s1, "SELECT m FROM l ORDER BY n"));
                        assertEquals(message, commit
                                              ? "11 0"
                                              : "1 0", get(s1,
                                              "SELECT x FROM t ORDER BY id"));
                        close();
                    }
                }
            }
        }
    }

    /** the transaction cannot go on, or the statement has changed nothing */
    public void testRefused() throws Exception {

        for (String isolation : new String[]{ "REPEATABLE READ",
                                              "SERIALIZABLE" }) {
            for (String rollback : new String[]{ "TRUE", "FALSE" }) {
                for (String type : new String[]{ "CONTINUE", "EXIT",
                                                 "UNDO" }) {
                    open("MVCC", rollback, isolation);
                    s1.execute(procedure(type + " HANDLER FOR SQLEXCEPTION"));

                    String message = type + " " + rollback + " " + isolation;

                    s2.execute("INSERT INTO l(m) VALUES ('first')");
                    assertEquals(message, rollback.equals("TRUE")
                                          ? "40001"
                                          : "40501", conflict("CALL p()",
                                                              true));
                    two.commit();
                    assertEquals(message, rollback.equals("TRUE")
                                          ? ""
                                          : "first",
                                 get(s1, "SELECT m FROM l ORDER BY n"));
                    assertEquals(message, "10 0",
                                 get(s1, "SELECT x FROM t ORDER BY id"));

                    // the session can be used
                    s2.execute("CALL p()");
                    two.commit();
                    one.commit();
                    assertEquals(message, "11 0",
                                 get(s1, "SELECT x FROM t ORDER BY id"));
                    close();
                }
            }
        }
    }

    /** nested blocks, loops, calls and triggers */
    public void testNested() throws Exception {

        String[][] rows = {
            { "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLEXCEPTION INSERT"
              + " INTO l(m) VALUES ('h'); BEGIN ATOMIC DECLARE CONTINUE HANDLER"
              + " FOR SQLEXCEPTION INSERT INTO l(m) VALUES ('i'); UPDATE t SET"
              + " x = x + 1 WHERE id = 1; INSERT INTO l(m) VALUES ('a'); END;"
              + " END", "a" },
            { "BEGIN ATOMIC DECLARE i INT DEFAULT 0; DECLARE CONTINUE HANDLER"
              + " FOR SQLEXCEPTION INSERT INTO l(m) VALUES ('h'); WHILE i < 2"
              + " DO SET i = i + 1; INSERT INTO l(m) VALUES ('w'); UPDATE t SET"
              + " x = x + 1 WHERE id = i; END WHILE; END", "w w" },
            { "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLEXCEPTION INSERT"
              + " INTO l(m) VALUES ('h'); FOR SELECT id FROM t ORDER BY id DO"
              + " UPDATE t SET x = x + 1 WHERE t.id = id; INSERT INTO l(m)"
              + " VALUES ('f'); END FOR; END", null },
            { "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLEXCEPTION INSERT"
              + " INTO l(m) VALUES ('h'); IF 1 = 1 THEN INSERT INTO l(m) VALUES"
              + " ('i'); UPDATE t SET x = x + 1 WHERE id = 1; END IF; INSERT"
              + " INTO l(m) VALUES ('a'); END", "i a" },
            { "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLEXCEPTION INSERT"
              + " INTO l(m) VALUES ('h'); CALL q(); INSERT INTO l(m) VALUES"
              + " ('a'); END", "q a" }
        };

        for (String[] row : rows) {
            open("MVCC", "TRUE", "READ COMMITTED");
            s1.execute("CREATE PROCEDURE q() MODIFIES SQL DATA BEGIN ATOMIC"
                       + " DECLARE EXIT HANDLER FOR SQLEXCEPTION INSERT INTO"
                       + " l(m) VALUES ('hq'); INSERT INTO l(m) VALUES ('q');"
                       + " UPDATE t SET x = x + 1 WHERE id = 1; END");
            s1.execute("CREATE PROCEDURE p() MODIFIES SQL DATA " + row[0]);
            assertNull(row[0], conflict("CALL p()", true));
            two.commit();

            if (row[1] != null) {
                assertEquals(row[0], row[1],
                             get(s1, "SELECT m FROM l ORDER BY n"));
                assertTrue(row[0], get(s1, "SELECT x FROM t ORDER BY id")
                                   .startsWith("11 "));
            }

            assertEquals(row[0], "0",
                         get(s1, "SELECT COUNT(*) FROM l WHERE m = 'h'"));
            close();
        }
    }

    public void testTrigger() throws Exception {

        open("MVCC", "TRUE", "READ COMMITTED");
        s1.execute("CREATE TABLE a(x INT)");
        s1.execute("CREATE TRIGGER g AFTER INSERT ON a FOR EACH ROW BEGIN"
                   + " ATOMIC DECLARE CONTINUE HANDLER FOR SQLEXCEPTION INSERT"
                   + " INTO l(m) VALUES ('handler'); INSERT INTO l(m) VALUES"
                   + " ('before'); UPDATE t SET x = x + 1 WHERE id = 1; INSERT"
                   + " INTO l(m) VALUES ('after'); END");
        assertNull(conflict("INSERT INTO a VALUES (5)", true));
        two.commit();
        assertEquals("before after", get(s1, "SELECT m FROM l ORDER BY n"));
        assertEquals("5", get(s1, "SELECT x FROM a"));
        assertEquals("11 0", get(s1, "SELECT x FROM t ORDER BY id"));
        close();
    }

    /** the handler is still used for the errors of the routine */
    public void testOtherErrors() throws Exception {

        for (String model : new String[]{ "MVCC", "MVLOCKS", "LOCKS" }) {
            open(model, "TRUE", "READ COMMITTED");
            s1.execute("CREATE PROCEDURE p() MODIFIES SQL DATA BEGIN ATOMIC"
                       + " DECLARE CONTINUE HANDLER FOR SQLEXCEPTION INSERT"
                       + " INTO l(m) VALUES ('handler'); INSERT INTO l(m)"
                       + " VALUES ('before'); INSERT INTO t VALUES (2, 2);"
                       + " INSERT INTO l(m) VALUES ('between'); SIGNAL SQLSTATE"
                       + " '40001'; INSERT INTO l(m) VALUES ('after'); END");
            s1.execute("CALL p()");
            assertEquals(model, "before handler between handler after",
                         get(s1, "SELECT m FROM l ORDER BY n"));
            one.commit();
            close();
        }
    }
}
