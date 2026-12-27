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

import java.sql.SQLException;
import java.sql.SQLWarning;

import org.hsqldb.testbase.ForSubject;

/**
 * A handler for NOT FOUND or for warnings is executed after the statement
 * with the condition, also in the enclosing blocks. It was executed in the
 * enclosing block after the inner statement had ended, or in a later block
 * that had nothing to do with the condition.
 */
@ForSubject(StatementCompound.class)
public class HandlerWarningTest extends RoutineTestCase {

    private static final String X = "BEGIN ATOMIC DECLARE x INT DEFAULT 0; ";

    //
    private static final String[] NOT_FOUND = {
        "DELETE FROM u WHERE id = 9;", "UPDATE u SET v = 'z' WHERE id = 9;",
        "INSERT INTO e SELECT id FROM u WHERE id = 9;",
        "SELECT id INTO x FROM u WHERE id = 9;",
        "MERGE INTO u USING (SELECT id FROM u WHERE id = 9) AS q ON u.id ="
        + " q.id WHEN MATCHED THEN UPDATE SET v = 'z';"
    };

    //
    private static final String[] WARNING = {
        "SET x = (SELECT MAX(x) FROM w);", "SELECT SUM(x) INTO x FROM w;",
        "INSERT INTO e SELECT MIN(x) FROM w;"
    };

    private void check(String[] statements, String condition,
                       String other) throws SQLException {

        for (String statement : statements) {
            String start = X + "DECLARE CONTINUE HANDLER FOR " + condition
                           + " LOG('h'); ";
            String exit  = X + "DECLARE EXIT HANDLER FOR " + condition
                           + " LOG('h'); ";
            String part  = "LOG('a'); " + statement + " LOG('b'); ";

            checkBoth("a h b", start + part + "END");
            checkBoth("a h", exit + part + "END");
            check("h", exit.replace("EXIT", "UNDO") + part + "END");
            checkBoth("a h b a h b", start + part + part + "END");
            checkBoth("a b", X + "DECLARE CONTINUE HANDLER FOR " + other
                             + " LOG('h'); " + part + "END");
            checkBoth("a b", X + part + "END");

            // in other statements
            for (String nested : new String[]{
                "BEGIN ATOMIC " + part + "END;",
                "BEGIN ATOMIC BEGIN ATOMIC " + part + "END; END;",
                "IF x = 0 THEN " + part + "END IF;",
                "IF x = 1 THEN LOG('i'); ELSE " + part + "END IF;",
                "CASE x WHEN 0 THEN " + part + "END CASE;",
                "REPEAT " + part + "UNTIL TRUE END REPEAT;",
                "FOR SELECT id FROM u DO " + part + "END FOR;"
            }) {
                checkBoth("a h b c", start + nested + " LOG('c'); END");
                checkBoth("a h", exit + nested + " LOG('c'); END");
                checkBoth("a b c", X + nested + " LOG('c'); END");
            }

            // the inner handler is used and not the outer one too
            String inner = "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR "
                           + condition + " LOG('i'); " + part + "END; ";

            checkBoth("a i b c", start + inner + "LOG('c'); END");

            // no condition in the block with the handler
            checkBoth("a b c",
                      X + part + "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR "
                      + condition + " LOG('h'); LOG('c'); END; END");
            checkBoth("a b c d",
                      X + part + "BEGIN ATOMIC DECLARE EXIT HANDLER FOR "
                      + condition + " LOG('h'); LOG('c'); LOG('d'); END; END");

            // the handler does not use up the next one
            checkBoth("a h b a c b",
                      start + part + part.replace(statement, "LOG('c');")
                      + "END");
        }
    }

    public void testNotFound() throws SQLException {
        check(NOT_FOUND, "NOT FOUND", "SQLWARNING");
        check(NOT_FOUND, "SQLSTATE '02000'", "SQLEXCEPTION");
    }

    public void testWarning() throws SQLException {
        check(WARNING, "SQLWARNING", "NOT FOUND");
        check(WARNING, "SQLSTATE '01003'", "SQLEXCEPTION");

        for (String condition : new String[]{ "SQLWARNING",
                                              "SQLSTATE '01001'" }) {
            checkBoth("a h b", X + "DECLARE CONTINUE HANDLER FOR " + condition
                               + " LOG('h'); BEGIN ATOMIC LOG('a'); SIGNAL"
                               + " SQLSTATE '01001'; LOG('b'); END; END");
        }
    }

    /** a variable is changed by the statement before the handler */
    public void testLoop() throws SQLException {

        String loop = "SELECT id INTO x FROM (VALUES (1), (2)) v(id) WHERE id ="
                      + " x + 1; ";

        s.execute("CREATE PROCEDURE f(OUT total INT) READS SQL DATA BEGIN"
                  + " ATOMIC DECLARE x, t INT DEFAULT 0; DECLARE done BOOLEAN"
                  + " DEFAULT FALSE; BEGIN ATOMIC DECLARE"
                  + " CONTINUE HANDLER FOR NOT FOUND SET done = TRUE; WHILE NOT"
                  + " done AND x < 9 DO " + loop + "IF done THEN SET x = 99;"
                  + " ELSE SET t = t + x; END IF; END WHILE; END; SET total ="
                  + " t; END");

        try (java.sql.CallableStatement cs = c.prepareCall("CALL f(?)")) {
            cs.registerOutParameter(1, java.sql.Types.INTEGER);
            cs.execute();
            assertEquals(3, cs.getInt(1));
        }
    }

    /** the warnings of conditions and of the query of a FOR statement */
    public void testConditions() throws SQLException {

        String max = "(SELECT MAX(x) FROM w)";

        for (String[] row : new String[][]{
            { "IF " + max + " = 1 THEN LOG('i'); END IF;", "h i" },
            { "IF " + max + " = 2 THEN LOG('i'); ELSE LOG('e'); END IF;",
              "h e" },
            { "IF x = 1 THEN LOG('i'); ELSEIF " + max + " = 1 THEN LOG('j');"
              + " END IF;", "h j" },
            { "REPEAT LOG('r'); SET x = x + 1; UNTIL " + max
              + " < x END REPEAT;", "r h r h" },
            { "FOR SELECT MAX(x) AS q FROM w DO NUM(q); END FOR;", "h 1" }
        }) {
            String rest = " HANDLER FOR SQLWARNING LOG('h'); " + row[0]
                          + " LOG('b'); END";

            checkBoth(row[1] + " b", X + "DECLARE CONTINUE" + rest);
            checkBoth(row[1].substring(0, row[1].indexOf("h") + 1),
                      X + "DECLARE EXIT" + rest);
        }

        check("h w h b",
              X + "DECLARE CONTINUE HANDLER FOR SQLWARNING LOG('h'); WHILE x < "
              + max + " DO LOG('w'); SET x = x + 1; END WHILE; LOG('b'); END");
    }

    /** the condition of the statement of a handler */
    public void testConditionInHandler() throws SQLException {

        String none  = "DELETE FROM u WHERE id = 9; ";
        String inner = "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLEXCEPTION "
                       + none + "DUP; LOG('i'); END; LOG('b'); END";

        checkBoth("h i b", X + "DECLARE CONTINUE HANDLER FOR NOT FOUND"
                           + " LOG('h'); " + inner);
        checkBoth("h", X + "DECLARE EXIT HANDLER FOR NOT FOUND LOG('h'); "
                       + inner);

        // not by the same handler
        checkBoth("b", X + "DECLARE CONTINUE HANDLER FOR NOT FOUND " + none
                       + none + "LOG('b'); END");
        checkBoth("i b", X + "DECLARE CONTINUE HANDLER FOR NOT FOUND LOG('n');"
                         + " DECLARE CONTINUE HANDLER FOR SQLEXCEPTION " + none
                         + "DUP; LOG('i'); LOG('b'); END");
    }

    /** the value of RETURN is kept after a warning */
    public void testReturn() throws SQLException {

        for (String[] row : new String[][]{
            { "CONTINUE", "SET x = 5", "1" }, { "EXIT", "RETURN 7", "7" },
            { "CONTINUE", "RETURN 7", "7" }
        }) {
            s.execute("CREATE FUNCTION f() RETURNS INT READS SQL DATA BEGIN"
                      + " ATOMIC DECLARE x INT DEFAULT 0; BEGIN ATOMIC DECLARE "
                      + row[0] + " HANDLER FOR SQLWARNING " + row[1]
                      + "; RETURN (SELECT MAX(x) FROM w); END; RETURN 3; END");
            assertEquals(row[2], get("CALL f()"));
            s.execute("DROP FUNCTION f");
        }
    }

    /** a warning that is not handled is returned to the user */
    public void testWarningOfCall() throws SQLException {

        String set = "SET x = (SELECT MAX(x) FROM w);";

        s.execute("CREATE PROCEDURE p1() READS SQL DATA " + X + set + " END");
        s.execute("CREATE PROCEDURE p2() READS SQL DATA " + X
                  + "DECLARE CONTINUE HANDLER FOR SQLWARNING; " + set + " END");
        s.execute("CREATE PROCEDURE p3() READS SQL DATA " + X
                  + "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR NOT FOUND; "
                  + set + " SET x = 1; END; END");

        s.execute("CALL p1()");

        SQLWarning warning = s.getWarnings() == null
                             ? c.getWarnings()
                             : s.getWarnings();

        assertNotNull(warning);
        assertEquals("01003", warning.getSQLState());
        s.clearWarnings();
        c.clearWarnings();
        s.execute("CALL p2()");
        assertNull(s.getWarnings());
        assertNull(c.getWarnings());
        s.execute("CALL p3()");

        warning = s.getWarnings() == null
                  ? c.getWarnings()
                  : s.getWarnings();

        assertNotNull(warning);
        assertEquals("01003", warning.getSQLState());
    }
}
