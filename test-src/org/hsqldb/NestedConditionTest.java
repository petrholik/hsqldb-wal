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
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * A NOT FOUND condition raised in a trigger, function or procedure is not a
 * condition of the statement that has executed it.
 */
@ForSubject(Session.class)
public class NestedConditionTest extends TestCase {

    /** Statements that change or find nothing. */
    private static final String[] NOTHING = {
        "DELETE FROM t WHERE id = -1;", "UPDATE t SET id = 3 WHERE id = -1;",
        "INSERT INTO t SELECT id FROM t WHERE id = -1;",
        "MERGE INTO t USING (VALUES (-1)) AS x(k) ON t.id = x.k"
        + " WHEN MATCHED THEN DELETE;"
    };
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:conditions", "SA",
                                        "");
        s = c.createStatement();

        execute("CREATE TABLE t(id INT)", "CREATE TABLE a(id INT)",
                "CREATE TABLE log(n INT GENERATED ALWAYS AS IDENTITY,"
                + " x VARCHAR(30))",
                "INSERT INTO t VALUES (1), (2)", "INSERT INTO a VALUES (1)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private void execute(String... statements) throws SQLException {
        for (String sql : statements) {
            s.execute(sql);
        }
    }

    private static String log(String text) {
        return " INSERT INTO log(x) VALUES ('" + text + "');";
    }

    /**
     * Executes the statements in a procedure that has a handler and checks the
     * text written by the handler and by the statements.
     */
    private void check(String expected, String handler,
                       String statements) throws SQLException {

        String sql = "CREATE PROCEDURE p() MODIFIES SQL DATA BEGIN ATOMIC"
                     + " DECLARE x INT DEFAULT 0; DECLARE " + handler
                     + log("handler") + statements + " END";

        execute("DELETE FROM log", sql, "CALL p()", "DROP PROCEDURE p");
        assertEquals(sql, expected,
                     WaitTestCase.get(s, "SELECT x FROM log ORDER BY n"));
    }

    /** The statement finds rows and only the nested ones do not. */
    private void checkFound(String statement) throws SQLException {
        check("end", "CONTINUE HANDLER FOR NOT FOUND",
              statement + log("end"));
        check("end", "EXIT HANDLER FOR NOT FOUND", statement + log("end"));
        check("end", "UNDO HANDLER FOR NOT FOUND", statement + log("end"));
        check("end end", "EXIT HANDLER FOR NOT FOUND",
              "BEGIN ATOMIC " + statement + log("end") + " END; IF 1 = 1 THEN "
              + statement + log("end") + " END IF;");
    }

    public void testTriggers() throws Exception {

        for (String nothing : NOTHING) {
            for (String event : new String[]{ "INSERT", "UPDATE",
                    "DELETE" }) {
                String statement = event.equals("INSERT")
                                   ? "INSERT INTO a VALUES (7);"
                                   : event.equals("UPDATE")
                                     ? "UPDATE a SET id = 1;"
                                     : "DELETE FROM a WHERE id = 1;"
                                       + " INSERT INTO a VALUES (1);";

                for (String kind : new String[]{ "ROW", "STATEMENT" }) {
                    for (String body : new String[] {
                        " BEGIN ATOMIC " + nothing + " END",
                        " BEGIN ATOMIC IF 1 = 1 THEN " + nothing
                        + " END IF; END",
                        " " + nothing.substring(0, nothing.length() - 1),
                        " BEGIN ATOMIC " + nothing + log("t") + nothing
                        + " DELETE FROM log WHERE x = 't'; " + nothing
                        + " END"
                    }) {
                        s.execute("CREATE TRIGGER r AFTER " + event
                                  + " ON a FOR EACH " + kind + body);
                        checkFound(statement);
                        s.execute("DROP TRIGGER r");
                    }
                }
            }
        }
    }

    public void testNestedTriggers() throws Exception {
        execute("CREATE TABLE b(id INT)",
                "CREATE TRIGGER r1 AFTER INSERT ON a FOR EACH ROW"
                + " INSERT INTO b VALUES (1)",
                "CREATE TRIGGER r2 AFTER INSERT ON b FOR EACH ROW"
                + " DELETE FROM t WHERE id = -1",
                "CREATE VIEW v AS SELECT id FROM a",
                "CREATE TRIGGER r3 INSTEAD OF INSERT ON v FOR EACH ROW"
                + " BEGIN ATOMIC INSERT INTO a VALUES (5);"
                + " DELETE FROM t WHERE id = -1; END");
        checkFound("INSERT INTO a VALUES (7);");
        checkFound("INSERT INTO a VALUES (7), (8), (9);");
        checkFound("INSERT INTO v VALUES (7);");
    }

    public void testFunctions() throws Exception {
        execute("CREATE FUNCTION f() RETURNS INT READS SQL DATA BEGIN ATOMIC"
                + " DECLARE x INT DEFAULT 1; SELECT id INTO x FROM t"
                + " WHERE id = -1; RETURN x; END",
                "CREATE FUNCTION g() RETURNS INT READS SQL DATA BEGIN ATOMIC"
                + " DECLARE x INT; SET x = f(); RETURN x + f(); END");

        for (String f : new String[]{ "f()", "g()", "f() + g()" }) {
            checkFound("SET x = " + f + ";");
            checkFound("INSERT INTO t VALUES (" + f + ");");
            checkFound("UPDATE a SET id = " + f + ";");
            checkFound("IF " + f + " > 0 THEN SET x = 1; END IF;");
            checkFound("WHILE x < " + f + " DO SET x = x + 1; END WHILE;");
            checkFound("REPEAT SET x = x + 1; UNTIL x > " + f
                       + " END REPEAT;");
            checkFound("SELECT MAX(id) INTO x FROM t WHERE " + f
                       + " > 0;");
            checkFound("FOR SELECT id FROM a WHERE " + f
                       + " > 0 DO SET x = id; END FOR;");
            checkFound("CASE WHEN " + f + " > 0 THEN SET x = 1; END CASE;");
        }
    }

    public void testProcedures() throws Exception {
        for (String nothing : NOTHING) {
            execute("CREATE PROCEDURE q() MODIFIES SQL DATA BEGIN ATOMIC "
                    + nothing + " END",
                    "CREATE PROCEDURE q2() MODIFIES SQL DATA CALL q()",
                    "CREATE PROCEDURE q3(OUT o INT) MODIFIES SQL DATA"
                    + " BEGIN ATOMIC SET o = 5; CALL q(); END");
            checkFound("CALL q();");
            checkFound("CALL q2();");
            checkFound("CALL q3(x);");
            execute("DROP PROCEDURE q3", "DROP PROCEDURE q2",
                    "DROP PROCEDURE q");
        }
    }

    /** The conditions of the statement itself are still handled. */
    public void testOwnConditions() throws Exception {
        for (int i = 0; i < 2; i++) {
            for (String nothing : NOTHING) {
                check("handler end", "CONTINUE HANDLER FOR NOT FOUND",
                      nothing + log("end"));
                check("handler", "EXIT HANDLER FOR NOT FOUND",
                      nothing + log("end"));
                check("end handler", "EXIT HANDLER FOR NOT FOUND",
                      "INSERT INTO a VALUES (7);" + log("end") + nothing
                      + log("end"));

                // it was raised by an earlier statement
                check("handler end end", "CONTINUE HANDLER FOR NOT FOUND",
                      nothing + log("end") + "INSERT INTO a VALUES (7);"
                      + log("end"));
            }

            check("handler end", "CONTINUE HANDLER FOR NOT FOUND",
                  "SELECT id INTO x FROM t WHERE id = -1;" + log("end"));
            s.execute("CREATE TRIGGER r" + i + " AFTER INSERT ON a"
                      + " FOR EACH ROW DELETE FROM t WHERE id = -1");
            s.execute("CREATE TRIGGER q" + i + " AFTER DELETE ON t"
                      + " FOR EACH STATEMENT DELETE FROM a WHERE id = -1");
        }
    }

    /** A handler inside the trigger or routine handles the condition. */
    public void testInnerHandler() throws Exception {
        String body = " BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR NOT FOUND"
                      + log("inner") + " DELETE FROM t WHERE id = -1; END";

        execute("CREATE TRIGGER r AFTER INSERT ON a FOR EACH ROW" + body,
                "CREATE PROCEDURE q() MODIFIES SQL DATA" + body);
        check("inner end", "CONTINUE HANDLER FOR NOT FOUND",
              "INSERT INTO a VALUES (7);" + log("end"));
        check("inner inner end", "EXIT HANDLER FOR NOT FOUND",
              "INSERT INTO a VALUES (7), (8);" + log("end"));
        check("inner end", "CONTINUE HANDLER FOR NOT FOUND",
              "CALL q();" + log("end"));
    }

    /** Warnings are still passed to the statement. */
    public void testWarnings() throws Exception {
        String warning = " SELECT SUM(k) INTO x FROM (VALUES (1),"
                         + " (CAST(NULL AS INT))) AS q(k);";
        String nothing = " DELETE FROM t WHERE id = -1;";

        check("handler end", "CONTINUE HANDLER FOR SQLWARNING",
              warning + log("end"));

        for (String body : new String[]{ warning, warning + nothing,
                nothing + warning, nothing + warning + nothing }) {
            s.execute("CREATE TRIGGER r AFTER INSERT ON a FOR EACH ROW"
                      + " BEGIN ATOMIC DECLARE x INT;" + body + " END");
            check("handler end", "CONTINUE HANDLER FOR SQLWARNING",
                  "INSERT INTO a VALUES (7);" + log("end"));
            check("end", "CONTINUE HANDLER FOR NOT FOUND",
                  "INSERT INTO a VALUES (7);" + log("end"));
            check("end end", "CONTINUE HANDLER FOR NOT FOUND",
                  "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLSTATE '22012'"
                  + " SET x = 1; INSERT INTO a VALUES (7);" + log("end")
                  + " END;" + log("end"));
            s.execute("DROP TRIGGER r");
        }
    }

    /** An error after the condition. */
    public void testErrors() throws Exception {
        s.execute("CREATE TRIGGER r AFTER INSERT ON a FOR EACH ROW"
                  + " BEGIN ATOMIC DELETE FROM t WHERE id = -1;"
                  + " SIGNAL SQLSTATE '45000'; END");
        check("handler end", "CONTINUE HANDLER FOR SQLSTATE '45000'",
              "INSERT INTO a VALUES (7);" + log("end"));
        check("end", "CONTINUE HANDLER FOR NOT FOUND",
              "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLEXCEPTION"
              + " SET x = 1; INSERT INTO a VALUES (7); END;" + log("end"));
    }

    /** The usual loop over rows does not end too early. */
    public void testLoop() throws Exception {
        execute("CREATE TRIGGER r AFTER INSERT ON a FOR EACH ROW"
                + " DELETE FROM t WHERE id = -1",
                "CREATE PROCEDURE p(IN k INT, OUT n INT) MODIFIES SQL DATA"
                + " BEGIN ATOMIC DECLARE i INT DEFAULT 0;"
                + " DECLARE done BOOLEAN DEFAULT FALSE;"
                + " DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = TRUE;"
                + " DELETE FROM a; INSERT INTO t VALUES (3), (4);"
                + " WHILE NOT done DO"
                + " UPDATE t SET id = 100 + id WHERE id = i + 1 AND i < k;"
                + " IF NOT done THEN SET i = i + 1;"
                + " INSERT INTO a VALUES (1); END IF; END WHILE;"
                + " SET n = i; END");

        try (java.sql.CallableStatement p = c.prepareCall("{call p(9, ?)}")) {
            p.registerOutParameter(1, java.sql.Types.INTEGER);
            p.execute();
            assertEquals(4, p.getInt(1));
        }

        assertEquals("4", WaitTestCase.get(s, "SELECT COUNT(*) FROM a"));
    }

    public void testWarningsOfConnection() throws Exception {
        execute("CREATE TRIGGER r AFTER INSERT ON a FOR EACH ROW"
                + " DELETE FROM t WHERE id = -1",
                "CREATE PROCEDURE q() MODIFIES SQL DATA"
                + " DELETE FROM t WHERE id = -1");
        assertEquals(1, s.executeUpdate("INSERT INTO a VALUES (5)"));
        assertNull(s.getWarnings());
        s.execute("CALL q()");
        assertNull(s.getWarnings());

        // as before
        assertEquals(0, s.executeUpdate("DELETE FROM t WHERE id = -1"));
        assertEquals("02000", s.getWarnings().getSQLState());
        assertEquals(1, s.executeUpdate("INSERT INTO a VALUES (5)"));
        assertNull(s.getWarnings());
    }
}
