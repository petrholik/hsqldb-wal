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
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Savepoint;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

/**
 * An UNDO handler rolls back all the changes of its block. The changes were
 * kept when the error was raised in an inner block, and always in a trigger.
 */
@ForSubject(StatementCompound.class)
public class UndoHandlerTest extends RoutineTestCase {

    private static final String UNDO =
        "BEGIN ATOMIC DECLARE UNDO HANDLER FOR SQLEXCEPTION LOG('h'); ";

    public void testUndo() throws SQLException {

        checkBoth("h", UNDO + "LOG('a'); DUP; LOG('b'); END");
        checkBoth("a", UNDO + "LOG('a'); END");
        checkBoth("", "BEGIN ATOMIC DECLARE UNDO HANDLER FOR SQLEXCEPTION;"
                      + " LOG('a'); DUP; END");
        checkBoth("h", UNDO + "LOG('a'); LOG('b'); UPDATE l SET m = 'c'; DELETE"
                       + " FROM l WHERE n = 1; DUP; END");
        checkBoth("a h b", "BEGIN ATOMIC LOG('a'); " + UNDO + "LOG('i'); DUP;"
                           + " END; LOG('b'); END");
        checkBoth("a h h b", "BEGIN ATOMIC LOG('a'); " + UNDO + "LOG('i'); DUP;"
                             + " END; " + UNDO + "LOG('j'); DUP; END; LOG('b');"
                             + " END");
        checkBoth("!23505", "BEGIN ATOMIC DECLARE UNDO HANDLER FOR SQLSTATE"
                            + " '45000' LOG('h'); LOG('a'); DUP; END");
    }

    /** the error is raised in a statement in the block */
    public void testNestedStatements() throws SQLException {

        for (String nested : new String[]{
            "BEGIN ATOMIC LOG('i'); DUP; END;",
            "BEGIN ATOMIC LOG('i'); BEGIN ATOMIC LOG('j'); DUP; END; END;",
            "IF 1 = 1 THEN LOG('i'); DUP; END IF;",
            "IF 1 = 2 THEN LOG('i'); ELSE LOG('j'); DUP; END IF;",
            "CASE 1 WHEN 1 THEN LOG('i'); DUP; END CASE;",
            "REPEAT LOG('i'); BEGIN ATOMIC LOG('j'); DUP; END; UNTIL TRUE END"
            + " REPEAT;",
            "FOR SELECT x FROM (VALUES (2), (3), (1)) v(x) DO BEGIN ATOMIC"
            + " LOG('i'); INSERT INTO u VALUES (x, 'a'); END; END FOR;",
            "BEGIN ATOMIC DECLARE EXIT HANDLER FOR SQLSTATE '45000' LOG('e');"
            + " LOG('i'); DUP; END;",
            "BEGIN ATOMIC DECLARE EXIT HANDLER FOR SQLSTATE '23505' SIGNAL"
            + " SQLSTATE '45000'; LOG('i'); DUP; END;", "CALL q();"
        }) {
            if (nested.startsWith("CALL")) {
                s.execute(expand("CREATE PROCEDURE q() MODIFIES SQL DATA BEGIN"
                                 + " ATOMIC LOG('i'); BEGIN ATOMIC LOG('j');"
                                 + " DUP; END; END"));
            }

            checkBoth("h", UNDO + "LOG('a'); " + nested + " LOG('b'); END");
            checkBoth("0 h 1", "BEGIN ATOMIC LOG('0'); " + UNDO + "LOG('a'); "
                               + nested + " LOG('b'); END; LOG('1'); END");
            assertEquals("1", get("SELECT COUNT(*) FROM u"));
        }
    }

    /** only the block with the handler that is used */
    public void testNestedHandlers() throws SQLException {

        String outer = "BEGIN ATOMIC DECLARE UNDO HANDLER FOR SQLSTATE '45000'"
                       + " LOG('o'); LOG('0'); ";
        String inner = "BEGIN ATOMIC DECLARE UNDO HANDLER FOR SQLSTATE '23505'"
                       + " LOG('i'); LOG('1'); ";

        checkBoth("0 i 3", outer + inner + "DUP; LOG('2'); END; LOG('3'); END");
        checkBoth("o", outer + inner + "SIGNAL SQLSTATE '45000'; LOG('2');"
                       + " END; LOG('3'); END");
        checkBoth("o", outer + inner + "DUP; LOG('2'); END; LOG('3'); SIGNAL"
                       + " SQLSTATE '45000'; END");
        checkBoth("0 1 2 3", outer + inner + "LOG('2'); END; LOG('3'); END");

        // an UNDO handler in the statement of another one
        checkBoth("a x b",
                  "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR SQLEXCEPTION "
                  + UNDO.replace("'h'", "'x'") + "LOG('1'); DUP; END;"
                  + " LOG('a'); DUP; LOG('b'); END");

        // the error of the handler goes to the enclosing block
        checkBoth("o", outer + "BEGIN ATOMIC DECLARE UNDO HANDLER FOR SQLSTATE"
                       + " '23505' SIGNAL SQLSTATE '45000'; LOG('1'); DUP; END;"
                       + " LOG('3'); END");
    }

    /** each execution of the block has its own changes */
    public void testRepeated() throws SQLException {

        checkBoth("a h h b",
                  "BEGIN ATOMIC LOG('a'); FOR SELECT x FROM (VALUES (1), (1))"
                  + " v(x) DO " + UNDO + "LOG('i'); IF x = 1 THEN LOG('j');"
                  + " DUP; END IF; END; END FOR; LOG('b'); END");
        check("i ok h i ok",
              "BEGIN ATOMIC DECLARE i INT DEFAULT 0; WHILE i < 3 DO SET i = i +"
              + " 1; " + UNDO + "LOG('i'); IF i = 2 THEN DUP; END IF;"
              + " LOG('ok'); END; END WHILE; END");
    }

    public void testRecursion() throws SQLException {

        s.execute("CREATE PROCEDURE r(IN i INT) SPECIFIC r1 MODIFIES SQL DATA"
                  + " BEGIN ATOMIC DECLARE x INT; SET x = i; END");
        s.execute(expand("ALTER SPECIFIC ROUTINE r1 BODY BEGIN ATOMIC NUM(i);"
                         + " BEGIN ATOMIC DECLARE UNDO HANDLER FOR SQLEXCEPTION"
                         + " NUM(-i); NUM(i * 10); IF i < 3 THEN CALL r(i + 1);"
                         + " END IF; NUM(i * 100); IF MOD(i, 2) = 1 THEN BEGIN"
                         + " ATOMIC DUP; END; END IF; END; END"));

        // the third one and the first one fail
        assertEquals("3 -3", log("CALL r(3)"));
        assertEquals("2 20 3 -3 200", log("CALL r(2)"));
        assertEquals("1 -1", log("CALL r(1)"));
    }

    /** the changes of the transaction before the CALL are kept */
    public void testTransaction() throws SQLException {

        s.execute(expand("CREATE PROCEDURE p() MODIFIES SQL DATA " + UNDO
                         + "LOG('a'); BEGIN ATOMIC LOG('b'); DUP; END; END"));

        for (String model : new String[]{ "LOCKS", "MVLOCKS", "MVCC" }) {
            s.execute("SET DATABASE TRANSACTION CONTROL " + model);
            c.setAutoCommit(false);
            s.execute("INSERT INTO l(m) VALUES ('0')");

            Savepoint savepoint = c.setSavepoint("sp");

            s.execute("INSERT INTO l(m) VALUES ('1')");
            s.execute("CALL p()");
            s.execute("INSERT INTO l(m) VALUES ('2')");
            assertEquals(model, "0 1 h 2", get("SELECT m FROM l ORDER BY n"));
            c.rollback(savepoint);
            assertEquals(model, "0", get("SELECT m FROM l ORDER BY n"));
            s.execute("CALL p()");
            c.commit();
            assertEquals(model, "0 h", get("SELECT m FROM l ORDER BY n"));
            s.execute("DELETE FROM l");
            c.commit();
            c.setAutoCommit(true);
        }
    }

    /** the changes that were undone are not in the log of the database */
    public void testAfterCrash() throws Exception {

        String dir = new File(System.getProperty("java.io.tmpdir"),
                              "undohandler" + System.nanoTime()).getPath();
        String url = "jdbc:hsqldb:file:" + dir + "/db;hsqldb.write_delay=false";

        c.close();

        c = DriverManager.getConnection(url, "SA", "");
        s = c.createStatement();

        s.execute("CREATE TABLE l(n INT GENERATED ALWAYS AS IDENTITY, m"
                  + " VARCHAR(50))");
        s.execute("CREATE CACHED TABLE u(id INT PRIMARY KEY, v VARCHAR(3))");
        s.execute("INSERT INTO u VALUES (1, 'a')");
        s.execute(expand("CREATE PROCEDURE p() MODIFIES SQL DATA BEGIN ATOMIC"
                         + " LOG('0'); " + UNDO + "LOG('a'); BEGIN ATOMIC"
                         + " LOG('b'); INSERT INTO u VALUES (2, 'b'); DUP; END;"
                         + " END; LOG('1'); END"));
        s.execute("CALL p()");
        s.execute("SHUTDOWN IMMEDIATELY");

        c = DriverManager.getConnection(url, "SA", "");
        s = c.createStatement();

        assertEquals("0 h 1", get("SELECT m FROM l ORDER BY n"));
        assertEquals("1", get("SELECT id FROM u"));
        s.execute("SHUTDOWN");
        c.close();
        FileUtil.deleteOrRenameDatabaseFiles(dir + "/db");
        new File(dir).delete();

        c = DriverManager.getConnection("jdbc:hsqldb:mem:undohandler", "SA",
                                        "");
        s = c.createStatement();
    }
}
