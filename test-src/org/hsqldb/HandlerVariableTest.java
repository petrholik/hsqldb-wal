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
import java.sql.ResultSet;
import java.sql.SQLException;

import org.hsqldb.testbase.ForSubject;

/**
 * Handlers and cursors use the variables declared in the same block. They
 * were not found, and the variables of a block in a handler took the place of
 * those of the block with the handler and changed their values.
 */
@ForSubject(StatementCompound.class)
public class HandlerVariableTest extends RoutineTestCase {

    private static final String X = "BEGIN ATOMIC DECLARE x INT DEFAULT 5; ";
    private static final String CONTINUE =
        "DECLARE CONTINUE HANDLER FOR SQLEXCEPTION ";

    public void testHandler() throws SQLException {

        checkBoth("7", X + CONTINUE + "SET x = 7; DUP; NUM(x); END");
        checkBoth("5 b", X + CONTINUE + "NUM(x); DUP; LOG('b'); END");
        checkBoth("6 7", X + CONTINUE + "SET x = x + 1; DUP; NUM(x); DUP;"
                         + " NUM(x); END");
        checkBoth("5 6", X + CONTINUE + "BEGIN ATOMIC NUM(x); SET x = x + 1;"
                         + " END; DUP; NUM(x); END");
        checkBoth("9", X + CONTINUE + "IF x = 5 THEN SET x = 9; END IF; DUP;"
                       + " NUM(x); END");
        checkBoth("1", X + CONTINUE + "SELECT id INTO x FROM u; DUP; NUM(x);"
                       + " END");
        checkBoth("1", X + CONTINUE + "FOR SELECT id FROM u DO SET x = id; END"
                       + " FOR; DUP; NUM(x); END");
        checkBoth("5", X + "DECLARE EXIT HANDLER FOR SQLEXCEPTION NUM(x);"
                       + " DUP; LOG('b'); END");
        checkBoth("6", X + "DECLARE UNDO HANDLER FOR SQLEXCEPTION NUM(x); SET x"
                       + " = 6; LOG('a'); DUP; LOG('b'); END");

        // several variables and handlers
        checkBoth("1 2 3",
                  "BEGIN ATOMIC DECLARE a, b INT DEFAULT 0; DECLARE d"
                  + " VARCHAR(5); DECLARE CONTINUE HANDLER FOR SQLSTATE"
                  + " '23505' SET a = 1; DECLARE CONTINUE HANDLER FOR SQLSTATE"
                  + " '45000' SET (b, d) = (2, '3'); DUP; SIGNAL SQLSTATE"
                  + " '45000'; NUM(a); NUM(b); LOG(d); END");

        // with those of the enclosing blocks and of a FOR statement
        checkBoth("16 27",
                  "BEGIN ATOMIC DECLARE a INT DEFAULT 0; FOR SELECT x AS q FROM"
                  + " (VALUES (1), (2)) v(x) DO BEGIN ATOMIC DECLARE b INT;"
                  + " DECLARE CONTINUE HANDLER FOR SQLEXCEPTION SET (a, b) = (a"
                  + " + 1, q * 10 + 5); SET b = 0; DUP; SET b = b + a; NUM(b);"
                  + " END; END FOR; END");
        refuse("42501", "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR"
                        + " SQLEXCEPTION SET y = 1; BEGIN ATOMIC DECLARE y INT;"
                        + " DUP; END; END");
        refuse("42606", X + CONTINUE + "BEGIN ATOMIC DECLARE x INT; SET x = 1;"
                        + " END; DUP; END");
    }

    /** the variables of a handler are not those of its block */
    public void testVariablesOfHandler() throws SQLException {

        checkBoth("99 5", X + CONTINUE + "BEGIN ATOMIC DECLARE k INT DEFAULT"
                          + " 99; NUM(k); END; DUP; NUM(x); END");
        checkBoth("5 a 9 8 5 a",
                  "BEGIN ATOMIC DECLARE x INT DEFAULT 5; DECLARE y VARCHAR(3)"
                  + " DEFAULT 'a'; " + CONTINUE + "BEGIN ATOMIC DECLARE k, l"
                  + " INT DEFAULT 9; SET l = 8; NUM(x); LOG(y); NUM(k); NUM(l);"
                  + " END; DUP; NUM(x); LOG(y); END");
        checkBoth("7 14 5", X + CONTINUE + "FOR SELECT x * 7 AS q FROM (VALUES"
                            + " (1), (2)) v(x) DO NUM(q); END FOR; DUP; NUM(x);"
                            + " END");
        checkBoth("99 5", X + "DECLARE CONTINUE HANDLER FOR NOT FOUND BEGIN"
                          + " ATOMIC DECLARE k INT DEFAULT 99; NUM(k); END;"
                          + " DELETE FROM u WHERE id = 9; NUM(x); END");
    }

    /** the handler is executed while an inner block has variables */
    public void testVariablesOfInnerBlock() throws SQLException {

        String handler = "BEGIN ATOMIC " + CONTINUE;
        String block   = "BEGIN ATOMIC DECLARE k, l INT DEFAULT 99; SET l = 98;"
                         + " NUM(k); END; ";
        String inner   = "BEGIN ATOMIC DECLARE y INT DEFAULT 5; DECLARE z"
                         + " VARCHAR(3) DEFAULT 'z'; DUP; NUM(y); LOG(z); END;"
                         + " END";

        checkBoth("99 5 z", handler + block + inner);
        checkBoth("7 14 5 z",
                  handler + "FOR SELECT x * 7 AS q FROM (VALUES (1), (2)) v(x)"
                  + " DO NUM(q); END FOR; " + inner);
        checkBoth("99 7 5 z",
                  X + CONTINUE + block.replace("NUM(k);",
                                               "NUM(k); SET x = 7;")
                  + inner.replace("DUP;", "DUP; NUM(x);"));

        // the row of a FOR statement
        checkBoth("99 1 99 2",
                  handler + block + "FOR SELECT x AS q FROM (VALUES (1), (2))"
                  + " v(x) ORDER BY x DO DUP; NUM(q); END FOR; END");
        checkBoth("99 1 b 99 2 b",
                  handler + block + "FOR SELECT x AS q, 'b' AS r FROM (VALUES"
                  + " (1), (2)) v(x) ORDER BY x DO BEGIN ATOMIC DUP; NUM(q);"
                  + " LOG(r); END; END FOR; END");

        // in two enclosing blocks and with handlers in handlers
        checkBoth("99 6 5 z",
                  handler + block + "BEGIN ATOMIC DECLARE m INT DEFAULT 6; "
                  + inner.replace("DUP;", "DUP; NUM(m);") + "; END");
        checkBoth("1 9 98 5 z",
                  "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLSTATE '22012'"
                  + " BEGIN ATOMIC DECLARE i, j, n, o INT DEFAULT 1; NUM(o);"
                  + " END; BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLSTATE"
                  + " '23505' BEGIN ATOMIC DECLARE k INT DEFAULT 9; DECLARE l"
                  + " INT DEFAULT 98; SET l = l / (k - 9); NUM(k); NUM(l);"
                  + " END; " + inner + "; END");

        // the handler calls a routine that has variables
        s.execute(expand("CREATE PROCEDURE q() MODIFIES SQL DATA BEGIN ATOMIC"
                         + " DECLARE a, b INT DEFAULT 77; SET a = 78; NUM(b);"
                         + " END"));
        checkBoth("77 5 z", handler + "CALL q(); " + inner);
    }

    /** the variables and parameters in functions and with OUT parameters */
    public void testRoutines() throws SQLException {

        s.execute("CREATE FUNCTION f(a INT) RETURNS INT BEGIN ATOMIC DECLARE r"
                  + " INT DEFAULT 100; DECLARE EXIT HANDLER FOR SQLSTATE"
                  + " '22012' RETURN -a - r; SET r = r / a; RETURN r; END");
        assertEquals("20", get("CALL f(5)"));
        assertEquals("-100", get("CALL f(0)"));
        assertEquals("50 -100", get("SELECT f(x) FROM (VALUES (2), (0)) v(x)"
                                    + " ORDER BY x DESC"));

        s.execute(expand("CREATE PROCEDURE o(IN a INT, OUT o INT, INOUT i INT)"
                         + " MODIFIES SQL DATA BEGIN ATOMIC DECLARE x INT"
                         + " DEFAULT 5; DECLARE EXIT HANDLER FOR SQLEXCEPTION"
                         + " SET (o, i) = (x + a, i + x); SET x = 6; INSERT"
                         + " INTO u VALUES (a, 'x'); SET o = 0; END"));

        try (CallableStatement cs = c.prepareCall("CALL o(?, ?, ?)")) {
            for (int i = 1; i < 3; i++) {
                cs.setInt(1, i);
                cs.registerOutParameter(2, java.sql.Types.INTEGER);
                cs.setInt(3, 10);
                cs.execute();
                assertEquals(i == 1
                             ? 7
                             : 0, cs.getInt(2));
                assertEquals(i == 1
                             ? 16
                             : 10, cs.getInt(3));
            }
        }
    }

    private String getCursor(int argument) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (CallableStatement cs = c.prepareCall("CALL p(?)")) {
            cs.setInt(1, argument);
            cs.execute();

            try (ResultSet rs = cs.getResultSet()) {
                while (rs.next()) {
                    sb.append(rs.getString(1)).append(' ');
                }
            }
        }

        s.execute("DROP PROCEDURE p");

        return sb.toString().trim();
    }

    public void testCursor() throws SQLException {

        String start  = "CREATE PROCEDURE p(IN a INT) READS SQL DATA DYNAMIC"
                        + " RESULT SETS 1 BEGIN ATOMIC DECLARE y INT DEFAULT"
                        + " 2; ";
        String cursor = "DECLARE z CURSOR WITH RETURN FOR SELECT x FROM (VALUES"
                        + " (1), (2), (3), (4)) v(x) WHERE x >= y AND x < a"
                        + " ORDER BY x; ";

        s.execute(start + cursor + "OPEN z; END");
        assertEquals("2 3", getCursor(4));
        s.execute(start + cursor + "SET y = 3; OPEN z; END");
        assertEquals("3 4", getCursor(9));

        // opened in an inner block, a condition and a handler
        s.execute(start + cursor + "BEGIN ATOMIC DECLARE k INT DEFAULT 7; SET y"
                  + " = 4; OPEN z; END; END");
        assertEquals("4", getCursor(5));
        s.execute(start + cursor + "IF a = 3 THEN OPEN z; END IF; END");
        assertEquals("2", getCursor(3));
        s.execute(start + cursor + "DECLARE EXIT HANDLER FOR SQLEXCEPTION OPEN"
                  + " z; SET y = 1; SET y = 1 / (y - 1); END");
        assertEquals("1 2", getCursor(3));

        for (String[] row : new String[][]{
            { "34000", start + cursor + "OPEN q; END" },
            { "34000", start + "BEGIN ATOMIC " + cursor + "OPEN z; END; OPEN z;"
                       + " END" },
            { "42501", start + "DECLARE z CURSOR WITH RETURN FOR SELECT x FROM"
                       + " (VALUES (1)) v(x) WHERE x > q; OPEN z; END" }
        }) {
            try {
                s.execute(row[1]);
                fail(row[1]);
            } catch (SQLException e) {
                assertEquals(row[1], row[0], e.getSQLState());
            }
        }
    }

    /** a table declared in the block */
    public void testDeclaredTable() throws SQLException {
        check("1 2",
              "BEGIN ATOMIC DECLARE TABLE temp(id INT); DECLARE x INT DEFAULT"
              + " 1; " + CONTINUE + "BEGIN ATOMIC INSERT INTO temp VALUES (x);"
              + " SET x = x + 1; END; DUP; DUP; FOR SELECT id AS q FROM temp"
              + " ORDER BY id DO NUM(q); END FOR; END");
    }
}
