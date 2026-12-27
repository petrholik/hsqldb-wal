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
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * An OUT parameter that a procedure does not set is null. When a
 * CallableStatement was executed again, the program got the value that the
 * previous call had returned, and in a routine the argument kept its value.
 */
@ForSubject(StatementProcedure.class)
public class OutParameterTest extends WaitTestCase {

    private interface Test {
        void run(Connection c) throws Exception;
    }

    protected void setUp() throws Exception {

        open("MVLOCKS");
        allowMethods(getClass(), true);
        s.execute("CREATE TABLE r(id INT GENERATED ALWAYS AS IDENTITY, v"
                  + " VARCHAR(100))");
    }

    protected void tearDown() throws Exception {
        allowMethods(getClass(), false);
        s.execute("SHUTDOWN");
    }

    /** runs the test in the same process and over a network */
    private void run(Test test) throws Exception {

        try (Connection c = connect()) {
            test.run(c);
        }

        Server server = startServer(db, false);

        try (Connection c = connect(server)) {
            test.run(c);
        } finally {
            server.stop();
        }
    }

    private static final String[] types  = {
        "INTEGER", "VARCHAR(10)", "DECIMAL(10,2)", "BOOLEAN", "DATE",
        "TIMESTAMP(6)", "DOUBLE", "VARBINARY(10)", "UUID", "CLOB(1K)",
        "INTERVAL DAY", "INTEGER ARRAY", "TIME WITH TIME ZONE", "BIT(1)"
    };
    private static final String[] values = {
        "7", "'abc'", "1.25", "TRUE", "DATE '2020-01-02'",
        "TIMESTAMP '2020-01-02 03:04:05'", "1.5E0", "X'0102'", "UUID()",
        "'text'", "INTERVAL '3' DAY", "ARRAY[1, 2]",
        "TIME '01:02:03+1:00'", "B'1'"
    };

    public void testTypes() throws Exception {

        for (int i = 0; i < types.length; i++) {
            s.execute("CREATE PROCEDURE p" + i + "(IN x INT, OUT o " + types[i]
                      + ") READS SQL DATA BEGIN ATOMIC IF x > 0 THEN SET o = "
                      + values[i] + "; END IF; END");
        }

        run(c -> {
            for (int i = 0; i < types.length; i++) {
                try (CallableStatement p = c.prepareCall("CALL p" + i
                        + "(?, ?)")) {
                    for (int x : new int[]{ 0, 1, 0, 0, 1, 0 }) {
                        p.setInt(1, x);
                        p.execute();
                        assertEquals(types[i], x == 0,
                                     p.getObject(2) == null);
                        assertEquals(types[i], x == 0, p.wasNull());
                    }
                }
            }
        });
    }

    /** each of several parameters is separate, and INOUT is not changed */
    public void testModes() throws Exception {

        s.execute("CREATE PROCEDURE p(OUT a INT, IN x INT, INOUT b INT,"
                  + " OUT c VARCHAR(10)) READS SQL DATA BEGIN ATOMIC"
                  + " IF x = 1 THEN SET a = 10; ELSEIF x = 2 THEN SET c = 'c';"
                  + " ELSEIF x = 3 THEN SET b = b + 1; ELSEIF x = 4 THEN"
                  + " SET b = NULL; END IF; END");

        run(c -> {
            try (CallableStatement p = c.prepareCall("CALL p(?, ?, ?, ?)")) {
                p.registerOutParameter(1, Types.INTEGER);
                p.registerOutParameter(3, Types.INTEGER);
                p.registerOutParameter(4, Types.VARCHAR);
                p.setInt(3, 5);

                int[]    x        = { 1, 2, 3, 0, 3, 1, 4, 2 };
                String[] expected = {
                    "10 5 null", "null 5 c", "null 6 null", "null 6 null",
                    "null 7 null", "10 7 null", "null null null",
                    "null null c"
                };

                for (int i = 0; i < x.length; i++) {
                    p.setInt(2, x[i]);
                    p.execute();
                    assertEquals("" + i, expected[i],
                                 p.getObject(1) + " " + p.getObject(3) + " "
                                 + p.getObject(4));
                }
            }
        });
    }

    /** the values of the previous call are not used after an error */
    public void testError() throws Exception {

        s.execute("CREATE PROCEDURE p(IN x INT, OUT o INT) READS SQL DATA"
                  + " BEGIN ATOMIC IF x > 0 THEN SET o = 10 / (x - 1); END IF;"
                  + " END");

        run(c -> {
            try (CallableStatement p = c.prepareCall("CALL p(?, ?)")) {
                p.setInt(1, 2);
                p.execute();
                assertEquals(10, p.getInt(2));
                p.setInt(1, 1);

                try {
                    p.execute();
                    fail();
                } catch (SQLException e) {
                    assertEquals("22012", e.getSQLState());
                }

                p.setInt(1, 0);
                p.execute();
                assertEquals(0, p.getInt(2));
                assertTrue(p.wasNull());
            }
        });
    }

    /** the arguments of a CALL in a routine are variables */
    public void testVariables() throws Exception {

        s.execute("CREATE PROCEDURE p(IN x INT, OUT o VARCHAR(10), INOUT q"
                  + " VARCHAR(10)) READS SQL DATA BEGIN ATOMIC IF x > 0 THEN"
                  + " SET o = 'x' || x; SET q = q || x; END IF; END");
        s.execute("CREATE PROCEDURE outer1() MODIFIES SQL DATA BEGIN ATOMIC"
                  + " DECLARE v VARCHAR(10) DEFAULT 'old';"
                  + " DECLARE w VARCHAR(10) DEFAULT 'w';"
                  + " CALL p(0, v, w); INSERT INTO r(v) VALUES (v || w),"
                  + " (COALESCE(v, 'null') || w);"
                  + " CALL p(1, v, w); INSERT INTO r(v) VALUES (v || w);"
                  + " CALL p(0, v, w); INSERT INTO r(v) VALUES"
                  + " (COALESCE(v, 'null') || w); END");
        s.execute("CREATE PROCEDURE outer2(IN x INT, OUT o VARCHAR(10))"
                  + " READS SQL DATA BEGIN ATOMIC"
                  + " DECLARE v VARCHAR(10) DEFAULT 'old';"
                  + " DECLARE w VARCHAR(10); CALL p(x, v, w); SET o = v; END");

        s.execute("CALL outer1()");
        assertEquals("null nullw x1w1 nullw1",
                     get(s, "SELECT v FROM r ORDER BY id"));

        run(c -> {
            try (CallableStatement p = c.prepareCall("CALL outer2(?, ?)")) {
                for (int x : new int[]{ 0, 1, 0 }) {
                    p.setInt(1, x);
                    p.execute();
                    assertEquals(x == 0 ? null
                                        : "x1", p.getString(2));
                }
            }
        });
    }

    /** the variables of a loop */
    public void testLoop() throws Exception {

        s.execute("CREATE PROCEDURE p(IN x INT, OUT o INT) READS SQL DATA"
                  + " BEGIN ATOMIC IF MOD(x, 3) = 0 THEN SET o = x; END IF;"
                  + " END");
        s.execute("CREATE PROCEDURE q() MODIFIES SQL DATA BEGIN ATOMIC"
                  + " DECLARE i INT DEFAULT 1; DECLARE v INT; WHILE i < 8 DO"
                  + " CALL p(i, v); INSERT INTO r(v) VALUES (v);"
                  + " SET i = i + 1; END WHILE; END");
        s.execute("CALL q()");
        assertEquals("null null 3 null null 6 null",
                     get(s, "SELECT v FROM r ORDER BY id"));
    }

    public static void setOut(int x, Integer[] o, String[] q) {

        // the value at the begin of the method
        q[0] = o[0] + " " + q[0];

        if (x > 0) {
            o[0] = x;
        }
    }

    public void testJavaMethod() throws Exception {

        s.execute("CREATE PROCEDURE p(IN x INT, OUT o INT, INOUT q"
                  + " VARCHAR(100)) NO SQL LANGUAGE JAVA PARAMETER STYLE JAVA"
                  + " EXTERNAL NAME 'CLASSPATH:" + getClass().getName()
                  + ".setOut'");

        run(c -> {
            try (CallableStatement p = c.prepareCall("CALL p(?, ?, ?)")) {
                for (int x : new int[]{ 0, 5, 0, 6 }) {
                    p.setInt(1, x);
                    p.setString(3, "q");
                    p.execute();
                    assertEquals(x == 0 ? null
                                        : x, p.getObject(2));
                    assertEquals("null q", p.getString(3));
                }
            }
        });
    }

    /** SELECT INTO without a row does not set the parameter */
    public void testSelectInto() throws Exception {

        s.execute("UPDATE t SET v = id * 10");
        s.execute("CREATE PROCEDURE p(IN x INT, OUT o INT) READS SQL DATA"
                  + " SELECT v INTO o FROM t WHERE id = x");

        run(c -> {
            try (CallableStatement p = c.prepareCall("CALL p(?, ?)")) {
                for (int x : new int[]{ 1, 9, 2, 8 }) {
                    p.setInt(1, x);
                    p.execute();
                    assertEquals(x < 3 ? x * 10
                                       : null, p.getObject(2));
                }
            }
        });
    }

    /** a CLOB that was returned and does not exist any more */
    public void testMissingLob() throws Exception {

        s.execute("CREATE TABLE l(id INT, c CLOB(1K))");
        s.execute("CREATE PROCEDURE p(OUT o CLOB(1K)) READS SQL DATA"
                  + " SET o = (SELECT c FROM l)");

        run(c -> {
            try (CallableStatement p = c.prepareCall("CALL p(?)");
                 Statement q = c.createStatement()) {
                for (String text : new String[]{ "one", "two", "three" }) {
                    q.execute("INSERT INTO l VALUES (1, '" + text + "')");
                    p.execute();
                    assertEquals(text, p.getClob(1).getSubString(1, 10));
                    q.execute("DELETE FROM l");
                    q.execute("CHECKPOINT");
                }

                p.execute();
                assertNull(p.getClob(1));
            }
        });
    }
}
