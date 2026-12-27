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

import junit.framework.TestCase;

/**
 * Executes the bodies of procedures and triggers that write a log. In a body
 * LOG('a') adds a text to the log, NUM(i) a number, and DUP is a statement
 * that fails with SQLSTATE 23505.
 */
abstract class RoutineTestCase extends TestCase {

    private static int count;

    //
    Connection c;
    Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:routinelog"
                                        + count++, "SA", "");
        s = c.createStatement();

        // the table of the log, the one of DUP, one with a null, an empty one
        s.execute("CREATE TABLE l(n INT GENERATED ALWAYS AS IDENTITY, m"
                  + " VARCHAR(50))");
        s.execute("CREATE TABLE u(id INT PRIMARY KEY, v VARCHAR(3))");
        s.execute("CREATE TABLE w(x INT)");
        s.execute("CREATE TABLE e(id INT)");
        s.execute("CREATE TABLE fire(x INT)");
        s.execute("INSERT INTO u VALUES (1, 'a')");
        s.execute("INSERT INTO w VALUES (1), (NULL)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN IMMEDIATELY");
        c.close();
    }

    static String expand(String body) {
        return body.replace("LOG(", "INSERT INTO l(m) VALUES (")
                   .replace("NUM(", "INSERT INTO l(m) VALUES ('' || ")
                   .replace("DUP", "INSERT INTO u VALUES (1, 'x')");
    }

    String get(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        }

        return sb.toString().trim();
    }

    /** executes the statement, returns the log and deletes it */
    String log(String sql) throws SQLException {

        String state = "";

        try {
            s.execute(sql);
        } catch (SQLException e) {
            state = "!" + e.getSQLState() + " ";
        }

        String log = get("SELECT m FROM l ORDER BY n");

        s.execute("DELETE FROM l");
        s.execute("DELETE FROM u WHERE id <> 1");
        s.execute("DELETE FROM e");
        s.execute("DELETE FROM fire");

        return (state + log).trim();
    }

    /** executes the body in a procedure */
    void check(String expected, String body) throws SQLException {

        s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA " + expand(body));
        assertEquals(body, expected, log("CALL p()"));
        s.execute("DROP PROCEDURE p");
    }

    /** executes the body in a trigger */
    void checkTrigger(String expected, String body) throws SQLException {

        s.execute("CREATE TRIGGER g AFTER INSERT ON fire FOR EACH ROW "
                  + expand(body));
        assertEquals("trigger " + body, expected,
                     log("INSERT INTO fire VALUES (1)"));
        s.execute("DROP TRIGGER g");
    }

    /** executes the body in a procedure and in a trigger */
    void checkBoth(String expected, String body) throws SQLException {
        check(expected, body);
        checkTrigger(expected, body);
    }

    /** the definition of the body is refused */
    void refuse(String state, String body) throws SQLException {

        try {
            s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA "
                      + expand(body));
            fail(body);
        } catch (SQLException e) {
            assertEquals(body, state, e.getSQLState());
        }
    }
}
