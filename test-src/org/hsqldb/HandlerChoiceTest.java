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

import org.hsqldb.testbase.ForSubject;

/**
 * One handler is executed for a condition: the one of the innermost block,
 * and the one for the SQLSTATE before the general one. All the matching
 * handlers of a block were executed, and also those for the errors of other
 * handlers of the same block.
 */
@ForSubject(StatementCompound.class)
public class HandlerChoiceTest extends RoutineTestCase {

    private static final String BEGIN = "BEGIN ATOMIC DECLARE ";

    public void testOneHandler() throws SQLException {

        String rest = "LOG('a'); DUP; LOG('b'); END";

        checkBoth("a h b", BEGIN + "CONTINUE HANDLER FOR SQLEXCEPTION"
                           + " LOG('h'); " + rest);
        checkBoth("a h", BEGIN + "EXIT HANDLER FOR SQLEXCEPTION LOG('h'); "
                         + rest);
        check("h", BEGIN + "UNDO HANDLER FOR SQLEXCEPTION LOG('h'); " + rest);
        checkBoth("a h b", BEGIN + "CONTINUE HANDLER FOR SQLSTATE '23505'"
                           + " LOG('h'); " + rest);
        checkBoth("a h b", BEGIN + "CONTINUE HANDLER FOR SQLSTATE '45000',"
                           + " SQLSTATE '23505' LOG('h'); " + rest);
        checkBoth("!23505", BEGIN + "CONTINUE HANDLER FOR SQLSTATE '23503'"
                            + " LOG('h'); " + rest);
        checkBoth("!23505", BEGIN + "CONTINUE HANDLER FOR SQLWARNING"
                            + " LOG('h'); " + rest);
        checkBoth("!23505", BEGIN + "CONTINUE HANDLER FOR NOT FOUND LOG('h'); "
                            + rest);

        // without a statement
        checkBoth("a b", BEGIN + "CONTINUE HANDLER FOR SQLEXCEPTION; " + rest);
        checkBoth("a", BEGIN + "EXIT HANDLER FOR SQLEXCEPTION; " + rest);
        checkBoth("a", BEGIN + "EXIT HANDLER FOR SQLEXCEPTION LOG('h');"
                       + " LOG('a'); END");
    }

    public void testSpecificHandler() throws SQLException {

        String general  = " HANDLER FOR SQLEXCEPTION LOG('g'); ";
        String specific = " HANDLER FOR SQLSTATE '23505' LOG('s'); ";
        String rest     = "LOG('a'); DUP; LOG('b'); SIGNAL SQLSTATE '45000';"
                          + " LOG('c'); END";

        checkBoth("a s b g c", BEGIN + "CONTINUE" + specific
                               + "DECLARE CONTINUE" + general + rest);
        checkBoth("a s b g c", BEGIN + "CONTINUE" + general
                               + "DECLARE CONTINUE" + specific + rest);
        checkBoth("a s", BEGIN + "EXIT" + specific + "DECLARE CONTINUE"
                         + general + rest);
        checkBoth("a s", BEGIN + "CONTINUE" + general + "DECLARE EXIT"
                         + specific + rest);
        checkBoth("a s b g", BEGIN + "CONTINUE" + specific + "DECLARE EXIT"
                             + general + rest);
        checkBoth("a s b g", BEGIN + "EXIT" + general + "DECLARE CONTINUE"
                             + specific + rest);
        check("s", BEGIN + "CONTINUE" + general + "DECLARE UNDO" + specific
                   + rest);
        check("g", BEGIN + "UNDO" + general + "DECLARE CONTINUE" + specific
                   + rest);

        // three, and the general one is never used
        checkBoth("a s b t c", BEGIN + "CONTINUE" + general
                               + "DECLARE CONTINUE" + specific
                               + "DECLARE CONTINUE HANDLER FOR SQLSTATE"
                               + " '45000' LOG('t'); " + rest);
        refuse("42601", BEGIN + "CONTINUE" + general + "DECLARE EXIT" + general
                        + rest);
        refuse("42601", BEGIN + "CONTINUE" + specific + "DECLARE EXIT"
                        + specific + rest);
    }

    /** the general one of an inner block before a specific one outside */
    public void testInnerHandler() throws SQLException {

        String outer = BEGIN + "CONTINUE HANDLER FOR SQLSTATE '23505' LOG('o');"
                       + " LOG('1'); ";

        checkBoth("1 2 i 3 4",
                  outer + BEGIN + "CONTINUE HANDLER FOR SQLEXCEPTION LOG('i');"
                  + " LOG('2'); DUP; LOG('3'); END; LOG('4'); END");
        checkBoth("1 2 i 4",
                  outer + BEGIN + "EXIT HANDLER FOR SQLEXCEPTION LOG('i');"
                  + " LOG('2'); DUP; LOG('3'); END; LOG('4'); END");
        checkBoth("1 2 o 3 4",
                  outer + BEGIN + "EXIT HANDLER FOR SQLSTATE '45000' LOG('i');"
                  + " LOG('2'); DUP; LOG('3'); END; LOG('4'); END");
        checkBoth("1 2 o 3 4",
                  outer + "BEGIN ATOMIC BEGIN ATOMIC LOG('2'); DUP; LOG('3');"
                  + " END; END; LOG('4'); END");
        checkBoth("1 2 o",
                  outer.replace("CONTINUE", "EXIT")
                  + "BEGIN ATOMIC BEGIN ATOMIC LOG('2'); DUP; LOG('3'); END;"
                  + " LOG('3'); END; LOG('4'); END");

        // no handler for it anywhere
        checkBoth("!45000",
                  outer + BEGIN + "CONTINUE HANDLER FOR SQLSTATE '23505'"
                  + " LOG('i'); LOG('2'); SIGNAL SQLSTATE '45000'; LOG('3');"
                  + " END; LOG('4'); END");
    }

    /** an error of a handler is not one for the handlers of its block */
    public void testErrorInHandler() throws SQLException {

        for (String type : new String[]{ "CONTINUE", "EXIT" }) {
            for (String action : new String[]{ "DUP;",
                    "BEGIN ATOMIC LOG('x'); DUP; LOG('y'); END;" }) {
                boolean compound = action.length() > 10;
                String  handler  = type + " HANDLER FOR SQLSTATE '45000' "
                                   + action;

                // its own
                checkBoth("!23505",
                          BEGIN + type + " HANDLER FOR SQLEXCEPTION " + action
                          + " LOG('a'); SIGNAL SQLSTATE '45000'; LOG('b');"
                          + " END");

                // another one of the block
                checkBoth("!23505",
                          BEGIN + handler + " DECLARE " + type
                          + " HANDLER FOR SQLSTATE '23505' LOG('s'); LOG('a');"
                          + " SIGNAL SQLSTATE '45000'; LOG('b'); END");
                checkBoth("!23505",
                          BEGIN + type + " HANDLER FOR SQLSTATE '23505'"
                          + " LOG('s'); DECLARE " + handler + " LOG('a');"
                          + " SIGNAL SQLSTATE '45000'; LOG('b'); END");

                // those of the enclosing block, once
                String inner = BEGIN + handler + " LOG('1'); SIGNAL SQLSTATE"
                               + " '45000'; LOG('2'); END; ";
                String log   = compound
                               ? "a 1 x o y "
                               : "a 1 o ";

                if (type.equals("CONTINUE")) {
                    log += "2 ";
                }

                checkBoth(log + "b",
                          BEGIN + "CONTINUE HANDLER FOR SQLEXCEPTION LOG('o');"
                          + " LOG('a'); " + inner + "LOG('b'); END");
                checkBoth(compound
                          ? "a 1 x o"
                          : "a 1 o",
                          BEGIN + "EXIT HANDLER FOR SQLSTATE '23505' LOG('o');"
                          + " LOG('a'); " + inner + "LOG('b'); END");

                // the error of the outer handler too
                checkBoth("!22012",
                          BEGIN + "CONTINUE HANDLER FOR SQLEXCEPTION INSERT"
                          + " INTO e SELECT 1 / (id - 1) FROM u; LOG('a'); "
                          + inner + "LOG('b'); END");
            }
        }
    }

    /** an error for which there is no handler is searched for only once */
    public void testErrorInEnclosingBlocks() throws SQLException {

        checkBoth("!22012",
                  BEGIN + "CONTINUE HANDLER FOR SQLSTATE '23505' INSERT INTO e"
                  + " SELECT 1 / (id - 1) FROM u; DECLARE CONTINUE HANDLER FOR"
                  + " SQLSTATE '22012' LOG('never'); BEGIN ATOMIC BEGIN ATOMIC"
                  + " DUP; END; LOG('a'); END; LOG('b'); END");
        checkBoth("o c",
                  BEGIN + "CONTINUE HANDLER FOR SQLSTATE '22012' LOG('o'); "
                  + BEGIN + "EXIT HANDLER FOR SQLSTATE '23505' INSERT INTO e"
                  + " SELECT 1 / (id - 1) FROM u; BEGIN ATOMIC BEGIN ATOMIC"
                  + " DUP; END; LOG('a'); END; LOG('b'); END; LOG('c'); END");
    }

    /** RESIGNAL goes to the enclosing block */
    public void testResignal() throws SQLException {

        String inner = BEGIN + "EXIT HANDLER FOR SQLEXCEPTION BEGIN ATOMIC"
                       + " LOG('h'); RESIGNAL SQLSTATE '45007'; LOG('i'); END;"
                       + " LOG('a'); DUP; LOG('b'); END";

        checkBoth("!45007", inner);
        checkBoth("a h o",
                  BEGIN + "EXIT HANDLER FOR SQLSTATE '45007' LOG('o'); "
                  + inner + "; LOG('c'); END");
        checkBoth("a h o i c",
                  BEGIN + "CONTINUE HANDLER FOR SQLSTATE '45007' LOG('o'); "
                  + inner + "; LOG('c'); END");
    }

    /** a handler with its own handlers */
    public void testHandlerInHandler() throws SQLException {
        checkBoth("a 1 x 2 b",
                  BEGIN + "CONTINUE HANDLER FOR SQLEXCEPTION " + BEGIN
                  + "CONTINUE HANDLER FOR SQLEXCEPTION LOG('x'); LOG('1');"
                  + " DUP; LOG('2'); END; LOG('a'); DUP; LOG('b'); END");
        checkBoth("a 1 x b",
                  BEGIN + "CONTINUE HANDLER FOR SQLEXCEPTION " + BEGIN
                  + "EXIT HANDLER FOR SQLEXCEPTION LOG('x'); LOG('1'); DUP;"
                  + " LOG('2'); END; LOG('a'); DUP; LOG('b'); END");
    }

    /** the error of a condition or of the query of a FOR statement */
    public void testConditions() throws SQLException {

        String[] rows = {
            "IF 1 / z = 1 THEN LOG('i'); ELSE LOG('e'); END IF;",
            "IF z = 1 THEN LOG('i'); ELSEIF 1 / z = 1 THEN LOG('j'); END IF;",
            "CASE 1 / z WHEN 1 THEN LOG('i'); ELSE LOG('e'); END CASE;",
            "REPEAT LOG('undone'); UNTIL 1 / z = 1 END REPEAT;",
            "FOR SELECT 1 / (id - 1) AS q FROM u DO LOG('f'); END FOR;"
        };

        for (String row : rows) {
            String start = "BEGIN ATOMIC DECLARE z INT DEFAULT 0; DECLARE ";
            String rest  = " HANDLER FOR SQLSTATE '22012' LOG('h'); LOG('a'); "
                           + row + " LOG('b'); END";

            checkBoth("a h b", start + "CONTINUE" + rest);
            checkBoth("a h", start + "EXIT" + rest);
            checkBoth("a h b",
                      start + "CONTINUE HANDLER FOR SQLSTATE '22012' LOG('h');"
                      + " LOG('a'); BEGIN ATOMIC " + row + " END; LOG('b');"
                      + " END");
            checkBoth("!22012", "BEGIN ATOMIC DECLARE z INT DEFAULT 0;"
                                + " LOG('a'); " + row + " LOG('b'); END");
        }

        // the changes of the loop are undone, those before it are not
        check("a h b", "BEGIN ATOMIC DECLARE z INT DEFAULT 2; DECLARE CONTINUE"
                       + " HANDLER FOR SQLSTATE '22012' LOG('h'); LOG('a');"
                       + " WHILE 2 / z > 0 DO LOG('w'); SET z = z - 1; END"
                       + " WHILE; LOG('b'); END");
    }

    /** the changes of a CALL that has failed are undone */
    public void testCall() throws SQLException {

        s.execute(expand("CREATE PROCEDURE q() MODIFIES SQL DATA BEGIN ATOMIC"
                         + " LOG('q'); DUP; LOG('r'); END"));
        checkBoth("a h b", BEGIN + "CONTINUE HANDLER FOR SQLEXCEPTION LOG('h');"
                           + " LOG('a'); CALL q(); LOG('b'); END");
        checkBoth("a h", BEGIN + "EXIT HANDLER FOR SQLEXCEPTION LOG('h');"
                         + " LOG('a'); CALL q(); LOG('b'); END");
        checkBoth("!23505", BEGIN + "EXIT HANDLER FOR SQLEXCEPTION CALL q();"
                            + " LOG('a'); DUP; LOG('b'); END");
    }
}
