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

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

/**
 * LEAVE and ITERATE in all the kinds of loops and in blocks. LEAVE of a FOR
 * statement and ITERATE in the last row of it ended the enclosing blocks too,
 * and ITERATE of a REPEAT statement did not check the condition. WHILE
 * statements and labels were refused in triggers.
 */
@ForSubject(StatementCompound.class)
public class LeaveIterateTest extends RoutineTestCase {

    private static final String BEGIN =
        "BEGIN ATOMIC DECLARE i, j INT DEFAULT 0; ";
    private static final String END = " LOG('end'); END";

    //
    private static final String[] TYPES = {
        "WHILE", "REPEAT", "LOOP", "FOR"
    };

    /**
     * A loop with the label that sets the variable to 1, 2 and 3 in three
     * iterations at most. The variable of the loop has the name x and the
     * label.
     */
    private static String loop(String type, String label, String variable,
                               String body) {

        String start = "SET " + variable + " = " + variable + " + 1; "
                       + "IF " + variable + " > 9 THEN SIGNAL SQLSTATE '45009';"
                       + " END IF; ";
        String reset = "SET " + variable + " = 0; " + label + ": ";

        switch (type) {

            case "WHILE" :
                return reset + "WHILE " + variable + " < 3 DO " + start + body
                       + " END WHILE " + label + ";";

            case "REPEAT" :
                return reset + "REPEAT " + start + body + " UNTIL " + variable
                       + " >= 3 END REPEAT " + label + ";";

            case "LOOP" :
                return reset + "LOOP IF " + variable + " = 3 THEN LEAVE "
                       + label + "; END IF; " + start + body + " END LOOP "
                       + label + ";";

            default :
                return reset + "FOR SELECT x AS x" + label + " FROM (VALUES"
                       + " (1), (2), (3)) v(x) ORDER BY x DO " + start + body
                       + " END FOR " + label + ";";
        }
    }

    /** executes the body in a procedure and in a trigger */
    void check(String expected, String body) throws SQLException {
        super.check(expected, body);
        checkTrigger(expected, body);
    }

    public void testLoop() throws SQLException {

        for (String type : TYPES) {
            check("1 2 3 end",
                  BEGIN + loop(type, "a", "i", "NUM(i);") + END);
            check("end", BEGIN + loop(type, "a", "i", "LEAVE a; NUM(i);")
                         + END);
            check("1 end", BEGIN + loop(type, "a", "i", "NUM(i); LEAVE a;")
                           + END);
            check("1 end",
                  BEGIN + loop(type, "a", "i",
                               "IF i = 2 THEN LEAVE a; END IF; NUM(i);")
                  + END);
            check("end", BEGIN + loop(type, "a", "i", "ITERATE a; NUM(i);")
                         + END);
            check("1 2 3 end",
                  BEGIN + loop(type, "a", "i", "NUM(i); ITERATE a; LOG('x');")
                  + END);

            // the first, the second and the last iteration
            check("2 3 end",
                  BEGIN + loop(type, "a", "i",
                               "IF i = 1 THEN ITERATE a; END IF; NUM(i);")
                  + END);
            check("1 3 end",
                  BEGIN + loop(type, "a", "i",
                               "IF i = 2 THEN ITERATE a; END IF; NUM(i);")
                  + END);
            check("1 2 end",
                  BEGIN + loop(type, "a", "i",
                               "IF i = 3 THEN ITERATE a; END IF; NUM(i);")
                  + END);

            // in a block and in CASE
            check("1 end",
                  BEGIN + loop(type, "a", "i",
                               "BEGIN ATOMIC BEGIN ATOMIC NUM(i); LEAVE a; END;"
                               + " LOG('x'); END; LOG('y');") + END);
            check("1 3 end",
                  BEGIN + loop(type, "a", "i",
                               "BEGIN ATOMIC CASE i WHEN 2 THEN ITERATE a; ELSE"
                               + " NUM(i); END CASE; END;") + END);
        }
    }

    public void testNestedLoops() throws SQLException {

        for (String outer : TYPES) {
            for (String inner : TYPES) {
                String[][] rows = {
                    { "NUM((i * 10 + j));",
                      "11 12 13 a 21 22 23 a 31 32 33 a end" },
                    { "NUM((i * 10 + j)); LEAVE b;", "11 a 21 a 31 a end" },
                    { "NUM((i * 10 + j)); LEAVE a;", "11 end" },
                    { "NUM((i * 10 + j)); ITERATE b; LOG('x');",
                      "11 12 13 a 21 22 23 a 31 32 33 a end" },
                    { "NUM((i * 10 + j)); ITERATE a;", "11 21 31 end" },
                    { "IF j = 3 THEN ITERATE a; END IF; NUM((i * 10 + j));",
                      "11 12 21 22 31 32 end" },
                    { "IF i = 2 THEN LEAVE a; END IF; IF j = 2 THEN ITERATE b;"
                      + " END IF; NUM((i * 10 + j));", "11 13 a end" },
                    { "IF i = 2 THEN LEAVE b; END IF; NUM((i * 10 + j)); IF j"
                      + " = i THEN LEAVE b; END IF;", "11 a a 31 32 33 a end" }
                };

                for (String[] row : rows) {
                    check(row[1],
                          BEGIN + loop(outer, "a", "i",
                                       loop(inner, "b", "j", row[0])
                                       + " LOG('a');") + END);
                }
            }
        }
    }

    public void testBlocks() throws SQLException {

        check("a end", "BEGIN ATOMIC m: BEGIN ATOMIC LOG('a'); LEAVE m;"
                       + " LOG('b'); END m;" + END);
        check("a", "m: BEGIN ATOMIC LOG('a'); BEGIN ATOMIC LEAVE m; LOG('b');"
                   + " END; LOG('c'); END m");

        for (String type : TYPES) {
            check("1 end",
                  BEGIN + "m: BEGIN ATOMIC "
                  + loop(type, "a", "i", "NUM(i); LEAVE m; LOG('x');")
                  + " LOG('y'); END m;" + END);

            // the block is in the loop
            check("1 a 2 a 3 a end",
                  BEGIN + loop(type, "a", "i",
                               "m: BEGIN ATOMIC NUM(i); LEAVE m; LOG('x'); END"
                               + " m; LOG('a');") + END);
        }
    }

    /** an EXIT handler in a loop and one outside */
    public void testHandlers() throws SQLException {

        for (String type : TYPES) {
            check("1 h a 2 h a 3 h a end",
                  BEGIN + loop(type, "a", "i",
                               "BEGIN ATOMIC DECLARE EXIT HANDLER FOR"
                               + " SQLEXCEPTION LOG('h'); NUM(i); DUP;"
                               + " LOG('x'); END; LOG('a');") + END);
            check("1 h end",
                  BEGIN + "BEGIN ATOMIC DECLARE EXIT HANDLER FOR SQLEXCEPTION"
                  + " LOG('h'); "
                  + loop(type, "a", "i", "NUM(i); DUP; LOG('x');")
                  + " LOG('y'); END;" + END);

            // LEAVE and ITERATE in the statement of the handler
            check("1 2 3 end",
                  BEGIN + loop(type, "a", "i",
                               "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR"
                               + " SQLEXCEPTION ITERATE a; NUM(i); DUP;"
                               + " LOG('x'); END; LOG('y');") + END);
            check("1 end",
                  BEGIN + loop(type, "a", "i",
                               "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR"
                               + " SQLEXCEPTION LEAVE a; NUM(i); DUP;"
                               + " LOG('x'); END; LOG('y');") + END);
        }
    }

    /** a handler leaves its own block or an enclosing one */
    public void testLeaveInHandler() throws SQLException {

        for (String label : new String[]{ "k", "m" }) {
            for (String action : new String[]{ "LEAVE " + label + ";",
                    "BEGIN ATOMIC LEAVE " + label + "; LOG('x'); END;" }) {
                check(label.equals("k")
                      ? "a c end"
                      : "a end",
                      "BEGIN ATOMIC m: BEGIN ATOMIC k: BEGIN ATOMIC DECLARE"
                      + " CONTINUE HANDLER FOR SQLEXCEPTION " + action
                      + " LOG('a'); BEGIN ATOMIC DUP; LOG('b'); END; END k;"
                      + " LOG('c'); END m;" + END);
            }
        }
    }

    /** RETURN ends all of them */
    public void testReturn() throws SQLException {

        for (String type : TYPES) {
            String body = BEGIN + loop(type, "a", "i",
                                       loop(type, "b", "j",
                                            "IF i * 10 + j = n THEN RETURN n +"
                                            + " 100; END IF;"));

            s.execute("CREATE FUNCTION f(n INT) RETURNS INT " + body
                      + " RETURN -1; END");
            assertEquals(type, "111", get("CALL f(11)"));
            assertEquals(type, "122", get("CALL f(22)"));
            assertEquals(type, "133", get("CALL f(33)"));
            assertEquals(type, "-1", get("CALL f(34)"));
            s.execute("DROP FUNCTION f");
            s.execute("CREATE FUNCTION g(n INT) RETURNS TABLE(x INT) READS SQL"
                      + " DATA " + BEGIN
                      + loop(type, "a", "i",
                             "IF i = n THEN RETURN TABLE(SELECT x + n FROM w"
                             + " WHERE x = 1); SET i = 20; END IF;")
                      + " RETURN TABLE(SELECT id FROM u); END");
            assertEquals(type, "3", get("SELECT x FROM TABLE(g(2))"));
            assertEquals(type, "1", get("SELECT x FROM TABLE(g(5))"));
            s.execute("DROP FUNCTION g");
        }
    }

    /** triggers with loops and labels in a database that is reopened */
    public void testReopen() throws Exception {

        String dir = new File(System.getProperty("java.io.tmpdir"),
                              "leaveiterate" + System.nanoTime()).getPath();
        String url = "jdbc:hsqldb:file:" + dir + "/db";

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            Statement s = c.createStatement();

            s.execute("CREATE TABLE a(x INT)");
            s.execute("CREATE TABLE b(x INT)");
            s.execute("CREATE TRIGGER g AFTER INSERT ON a REFERENCING NEW AS n"
                      + " FOR EACH ROW m: BEGIN ATOMIC DECLARE i INT DEFAULT 0;"
                      + " \"Loop\": WHILE TRUE DO SET i = i + 1; IF i > n.x"
                      + " THEN LEAVE m; END IF; IF i = 2 THEN ITERATE \"Loop\"; END"
                      + " IF; INSERT INTO b VALUES (i); END WHILE \"Loop\"; END"
                      + " m");
            s.execute("CREATE TRIGGER h AFTER DELETE ON a FOR EACH STATEMENT k:"
                      + " LOOP DELETE FROM b; LEAVE k; END LOOP k");
        }

        for (int i = 0; i < 2; i++) {
            try (Connection c = DriverManager.getConnection(url, "SA", "")) {
                Statement s = c.createStatement();

                s.execute("INSERT INTO a VALUES (4)");

                try (ResultSet rs = s.executeQuery(
                        "SELECT LISTAGG(x, ',') WITHIN GROUP (ORDER BY x) FROM"
                        + " b")) {
                    rs.next();
                    assertEquals("1,3,4", rs.getString(1));
                }

                s.execute("DELETE FROM a");

                try (ResultSet rs = s.executeQuery("SELECT * FROM b")) {
                    assertFalse(rs.next());
                }

                s.execute(i == 0
                          ? "SHUTDOWN SCRIPT"
                          : "SHUTDOWN");
            }
        }

        FileUtil.deleteOrRenameDatabaseFiles(dir + "/db");
        new File(dir).delete();
    }

    public void testInvalidLabels() throws SQLException {

        refuse("42508", BEGIN + "m: BEGIN ATOMIC ITERATE m; END m;" + END);
        refuse("42508", BEGIN + "LEAVE m;" + END);

        for (String statement : new String[]{ "LEAVE m", "ITERATE m",
                "ITERATE k" }) {
            refuse("42508", "k: BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR"
                            + " SQLEXCEPTION " + statement + ";" + END);
            refuse("42508", "k: BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR"
                            + " SQLEXCEPTION BEGIN ATOMIC " + statement
                            + "; END;" + END);
        }

        for (String type : TYPES) {
            refuse("42508", BEGIN + loop(type, "a", "i", "LEAVE m;") + END);
            refuse("42508", BEGIN + loop(type, "a", "i", "ITERATE m;") + END);
            refuse("42508", BEGIN + loop(type, "a", "i", "NUM(i);")
                            + " LEAVE a;" + END);
        }
    }
}
