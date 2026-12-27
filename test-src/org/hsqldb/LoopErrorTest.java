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
 * An error of a statement in a WHILE, REPEAT or LOOP statement ends the
 * routine. It was ignored, unless it was the error of the last statement of
 * the loop, and the routine went on without the change.
 */
@ForSubject(StatementCompound.class)
public class LoopErrorTest extends TestCase {

    private static final String DUPLICATE = "INSERT INTO u VALUES (1)";
    private static int          count;

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws SQLException {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:looperror" + count++,
                                        "SA", "");
        s = c.createStatement();

        s.execute("CREATE TABLE u(id INT PRIMARY KEY CHECK (id > 0))");
        s.execute("CREATE TABLE l(n INT GENERATED ALWAYS AS IDENTITY, m"
                  + " VARCHAR(20))");
        s.execute("INSERT INTO u VALUES (1)");
    }

    protected void tearDown() throws SQLException {
        s.execute("SHUTDOWN IMMEDIATELY");
        c.close();
    }

    private static String log(String value) {
        return "INSERT INTO l(m) VALUES ('" + value + "')";
    }

    private String log() throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("SELECT m FROM l ORDER BY n")) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        }

        s.execute("DELETE FROM l");

        return sb.toString().trim();
    }

    /** the kinds of loops with the statements, twice at most */
    private static String[] loops(String body) {
        return new String[]{
            "BEGIN ATOMIC DECLARE i INT DEFAULT 0; WHILE i < 2 DO SET i = i +"
            + " 1; " + body + " END WHILE; " + log("end") + "; END",
            "BEGIN ATOMIC DECLARE i INT DEFAULT 0; REPEAT SET i = i + 1; "
            + body + " UNTIL i > 1 END REPEAT; " + log("end") + "; END",
            "BEGIN ATOMIC DECLARE i INT DEFAULT 0; m: LOOP SET i = i + 1; IF i"
            + " > 2 THEN LEAVE m; END IF; " + body + " END LOOP m; "
            + log("end") + "; END",
            "BEGIN ATOMIC DECLARE i INT DEFAULT 0; FOR SELECT x FROM (VALUES"
            + " (1), (2)) v(x) DO SET i = i + 1; " + body + " END FOR; "
            + log("end") + "; END"
        };
    }

    private void check(String state, String body) throws SQLException {

        for (String loop : loops(body)) {
            s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA " + loop);

            try {
                s.execute("CALL p()");
                fail(loop);
            } catch (SQLException e) {
                assertEquals(loop, state, e.getSQLState());
            }

            assertEquals(loop, "", log());
            s.execute("DROP PROCEDURE p");
        }
    }

    public void testStatements() throws SQLException {

        String[][] rows = {
            { "23505", DUPLICATE }, { "23513", "INSERT INTO u VALUES (-1)" },
            { "22012", "SET i = 1 / (i - i)" }, { "22003",
              "SET i = 2147483647 + i" }, { "45000",
                                            "SIGNAL SQLSTATE '45000'" },
            { "23513", "UPDATE u SET id = -id" }, { "21000",
              "SET i = (SELECT x FROM (VALUES (1), (2)) v(x))" }
        };

        for (String[] row : rows) {
            check(row[0], row[1] + "; " + log("after") + ";");
            check(row[0], log("before") + "; " + row[1] + "; " + log("after")
                          + ";");
            check(row[0], log("before") + "; " + row[1] + ";");
        }

        assertEquals("1", get("SELECT SUM(id) FROM u"));
    }

    private String get(String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();

            return rs.getString(1);
        }
    }

    /** in a block, a condition, another loop and a called procedure */
    public void testNested() throws SQLException {

        String after = "; " + log("after") + "; ";

        s.execute("CREATE PROCEDURE q() MODIFIES SQL DATA BEGIN ATOMIC "
                  + DUPLICATE + after + "END");

        for (String body : new String[]{
            "BEGIN ATOMIC " + DUPLICATE + after + "END",
            "IF i = 1 THEN " + DUPLICATE + after + "END IF",
            "IF i = 5 THEN SET i = i; ELSE " + DUPLICATE + after + "END IF",
            "CASE i WHEN 1 THEN " + DUPLICATE + after + "END CASE",
            "WHILE TRUE DO " + DUPLICATE + after + "END WHILE",
            "REPEAT " + DUPLICATE + after + "UNTIL TRUE END REPEAT",
            "LOOP " + DUPLICATE + after + "END LOOP",
            "FOR SELECT y FROM (VALUES (1), (2)) w(y) DO " + DUPLICATE + after
            + "END FOR", "CALL q()"
        }) {
            check("23505", body + after);
        }
    }

    /** the first run changes the table, the second one fails */
    public void testLaterIteration() throws SQLException {

        for (String loop : loops("INSERT INTO u VALUES (3 - i); "
                                 + log("after") + ";")) {
            s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA " + loop);

            try {
                s.execute("CALL p()");
                fail(loop);
            } catch (SQLException e) {
                assertEquals(loop, "23505", e.getSQLState());
            }

            assertEquals(loop, "", log());
            assertEquals(loop, "1", get("SELECT SUM(id) FROM u"));
            s.execute("DROP PROCEDURE p");
        }
    }

    public void testHandled() throws SQLException {

        String body = DUPLICATE + "; " + log("after") + ";";

        for (String type : new String[]{ "CONTINUE", "EXIT", "UNDO" }) {
            for (String loop : loops(body)) {
                s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA "
                          + loop.replaceFirst("DEFAULT 0;",
                                              "DEFAULT 0; DECLARE " + type
                                              + " HANDLER FOR SQLSTATE '23505' "
                                              + log("handler") + ";"));
                s.execute("CALL p()");
                assertEquals(loop, type.equals("CONTINUE")
                                   ? "handler after handler after end"
                                   : "handler", log());
                s.execute("DROP PROCEDURE p");
            }
        }
    }

    /** the changes made before the CALL are kept, those of it are undone */
    public void testTransaction() throws SQLException {

        for (String loop : loops("UPDATE u SET id = id + 1; UPDATE u SET id ="
                                 + " -1 WHERE id = 11; " + log("after")
                                 + ";")) {
            s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA " + loop);
            c.setAutoCommit(false);
            s.execute("UPDATE u SET id = 10");

            try {
                s.execute("CALL p()");
                fail(loop);
            } catch (SQLException e) {
                assertEquals(loop, "23513", e.getSQLState());
            }

            assertEquals(loop, "10", get("SELECT id FROM u"));
            assertEquals(loop, "", log());
            c.rollback();
            c.setAutoCommit(true);
            assertEquals(loop, "1", get("SELECT id FROM u"));
            s.execute("DROP PROCEDURE p");
        }
    }

    public void testFunctionAndTrigger() throws SQLException {

        for (String loop : new String[]{
            "WHILE r < 3 DO SET r = r + 1; SET n = 1 / (a - 1); SET r = r + 5;"
            + " END WHILE;",
            "REPEAT SET r = r + 1; SET n = 1 / (a - 1); SET r = r + 5; UNTIL r"
            + " > 2 END REPEAT;",
            "m: LOOP SET r = r + 1; SET n = 1 / (a - 1); SET r = r + 5; LEAVE"
            + " m; END LOOP m;"
        }) {
            s.execute("CREATE FUNCTION f(a INT) RETURNS INT BEGIN ATOMIC"
                      + " DECLARE r, n INT DEFAULT 0; " + loop
                      + " RETURN r; END");
            assertEquals(loop, "6", get("CALL f(2)"));

            try {
                get("CALL f(1)");
                fail(loop);
            } catch (SQLException e) {
                assertEquals(loop, "22012", e.getSQLState());
            }

            s.execute("DROP FUNCTION f");
        }

        s.execute("CREATE TABLE a(x INT)");

        for (String loop : loops(DUPLICATE + "; " + log("after") + ";")) {
            if (loop.contains("WHILE")) {
                continue;
            }

            s.execute("CREATE TRIGGER g AFTER INSERT ON a FOR EACH ROW "
                      + loop.replace("m: ", "").replace("LOOP m", "LOOP")
                            .replace("LEAVE m;", "RESIGNAL SQLSTATE '45000';"));

            try {
                s.execute("INSERT INTO a VALUES (1)");
                fail(loop);
            } catch (SQLException e) {
                assertEquals(loop, "23505", e.getSQLState());
            }

            assertEquals(loop, "0", get("SELECT COUNT(*) FROM a"));
            assertEquals(loop, "", log());
            s.execute("DROP TRIGGER g");
        }
    }
}
