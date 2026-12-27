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

import java.math.BigDecimal;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * SET of session variables, with prepared statements and parameters too.
 */
@ForSubject(StatementSet.class)
public class SessionVariableTest extends WaitTestCase {

    private interface Check {
        void run(String message, Connection c, Statement sc) throws Exception;
    }

    private void checkAll(Check check) throws Exception {

        for (String protocol : new String[]{ "mem", "hsql", "http" }) {
            open("MVLOCKS");
            s.execute("UPDATE t SET v = id * 10");
            s.execute("CREATE SEQUENCE sq START WITH 5");
            s.execute("CREATE PROCEDURE p(IN a INT, OUT b INT)"
                      + " SET b = a * 2");

            Server     server = protocol.equals("mem")
                                ? null
                                : startServer(db, protocol.equals("http"));
            Connection c      = server == null
                                ? connect()
                                : connect(server);
            Statement  sc     = c.createStatement();

            for (String type : new String[] {
                "i INT", "i2 BIGINT", "v VARCHAR(5)", "d DECIMAL(10,2)",
                "ts TIMESTAMP(0)", "b BOOLEAN", "a INT ARRAY",
                "w VARCHAR(3) ARRAY", "vb VARBINARY(4)"
            }) {
                sc.execute("DECLARE " + type + ";");
            }

            check.run(protocol, c, sc);
            c.close();

            if (server != null) {
                check(protocol, "ok", start(() -> server.shutdown()));
            }

            s.execute("SHUTDOWN");
        }
    }

    /**
     * Without parameters: the same result directly and prepared.
     */
    public void testPrepared() throws Exception {

        String[][] list = {
            { "SET i = 7", "VALUES i", "7" },
            { "SET i = NULL", "VALUES i", "null" },
            { "SET v = 'x' || 'y'", "VALUES v", "xy" },
            { "SET i = (SELECT MAX(v) FROM t)", "VALUES i", "20" },

            // no row, no change, as documented
            { "SET i = (SELECT v FROM t WHERE id < 0)", "VALUES i", "20" },
            { "SET (i, v) = (SELECT v, 'x' FROM t WHERE id < 0)",
              "VALUES (i, v)", "20 xy" },
            { "SET i = CAST('12' AS INT) + 1", "VALUES i", "13" },
            { "SET (i, v) = (1, 'one')", "VALUES (i, v)", "1 one" },
            { "SET (i, i2) = (SELECT id, v FROM t WHERE id = 2)",
              "VALUES (i, i2)", "2 20" },
            { "SET a = ARRAY[1, 2, 3]", "VALUES a", "ARRAY[1,2,3]" },
            { "SET a[2] = 9", "VALUES a[2]", "9" },
            { "SET (a[1], i) = (4, 5)", "VALUES (a[1], i)", "4 5" },
            { "SET i = a[1] + a[2]", "VALUES i", "13" },
            { "SET a = ARRAY(SELECT id FROM t ORDER BY id DESC)", "VALUES a",
              "ARRAY[2,1]" },
            { "SET a = ARRAY[1, 2]", "VALUES CARDINALITY(a)", "2" },
            { "SET b = 1 < 2", "VALUES b", "TRUE" },
            { "SET d = 1.005", "VALUES d", "1.00" },
            { "SET vb = X'0102'", "VALUES vb", "0102" }
        };

        checkAll((message, c, sc) -> {
            for (String[] item : list) {
                for (boolean isPrepared : new boolean[]{ false, true }) {
                    PreparedStatement p = c.prepareStatement(item[0]);

                    assertTrue(message + ": " + item[0],
                               p.getMetaData() == null
                               || p.getMetaData().getColumnCount() == 0);
                    assertEquals(message + ": " + item[0], 0,
                                 p.getParameterMetaData()
                                  .getParameterCount());

                    for (int i = 0; i < 2; i++) {
                        if (isPrepared) {
                            assertFalse(message + ": " + item[0],
                                        p.execute());
                            assertEquals(0, p.getUpdateCount());
                        } else {
                            sc.execute(item[0]);
                        }

                        assertEquals(message + ": " + item[0], item[2],
                                     get(sc, item[1]));
                    }

                    p.close();
                }
            }

            // each execution takes the next value
            PreparedStatement p = c.prepareStatement(
                "SET i = NEXT VALUE FOR sq");

            for (int i = 5; i < 8; i++) {
                p.executeUpdate();
                assertEquals(message, String.valueOf(i), get(sc, "VALUES i"));
            }
        });
    }

    /**
     * The parameters have the types of the variables.
     */
    public void testParameters() throws Exception {

        checkAll((message, c, sc) -> {
            Object[][] list = {
                { "i", Types.INTEGER, 5, "5" },
                { "i", Types.INTEGER, "12", "12" },
                { "i2", Types.BIGINT, 5000000000L, "5000000000" },
                { "v", Types.VARCHAR, "text", "text" },
                { "v", Types.VARCHAR, 12, "12" },
                { "d", Types.DECIMAL, new BigDecimal("1.25"), "1.25" },
                { "d", Types.DECIMAL, 3, "3.00" },
                { "ts", Types.TIMESTAMP,
                  Timestamp.valueOf("2020-02-03 04:05:06"),
                  "2020-02-03 04:05:06" },
                { "b", Types.BOOLEAN, true, "TRUE" },
                { "a", Types.ARRAY, c.createArrayOf("INTEGER",
                                                     new Object[]{ 1, 2 }),
                  "ARRAY[1,2]" },
                { "a[1]", Types.INTEGER, 7, "7" },
                { "a[2]", Types.INTEGER, "8", "8" },
                { "vb", Types.VARBINARY, new byte[]{ 1, 2 }, "0102" }
            };

            for (Object[] item : list) {
                String            sql = "SET " + item[0] + " = ?";
                PreparedStatement p   = c.prepareStatement(sql);

                assertEquals(message + ": " + sql, item[1],
                             p.getParameterMetaData().getParameterType(1));
                p.setObject(1, item[2]);
                p.execute();
                assertEquals(message + ": " + sql, item[3],
                             get(sc, "VALUES " + item[0]));

                if (!item[0].toString().startsWith("a")) {
                    p.setNull(1, (Integer) item[1]);
                    p.execute();
                    assertEquals(message + ": " + sql, "null",
                                 get(sc, "VALUES " + item[0]));
                    p.setObject(1, item[2]);
                    p.execute();
                    assertEquals(message + ": " + sql, item[3],
                                 get(sc, "VALUES " + item[0]));
                }
            }

            // several of them, and in expressions
            PreparedStatement p = c.prepareStatement(
                "SET (i, v, a[1]) = (?, ?, ?)");

            for (int j = 1; j < 4; j++) {
                p.setInt(1, j);
                p.setString(2, "v" + j);
                p.setInt(3, j * 100);
                p.execute();
                assertEquals(message, j + " v" + j + " " + j * 100,
                             get(sc, "VALUES (i, v, a[1])"));
            }

            p = c.prepareStatement("SET i = i + ?");

            p.setInt(1, 10);
            p.execute();
            p.setInt(1, 5);
            p.execute();
            assertEquals(message, "18", get(sc, "VALUES i"));

            // a batch
            for (int j = 1; j < 4; j++) {
                p.setInt(1, j);
                p.addBatch();
            }

            assertEquals(message, 3, p.executeBatch().length);
            assertEquals(message, "24", get(sc, "VALUES i"));

            p = c.prepareStatement(
                "SET i = (SELECT v FROM t WHERE id = ?)");

            p.setInt(1, 2);
            p.execute();
            assertEquals(message, "20", get(sc, "VALUES i"));

            // the variable as an OUT argument
            CallableStatement call = c.prepareCall("CALL p(?, i)");

            call.setInt(1, 21);
            call.execute();
            assertEquals(message, "42", get(sc, "VALUES i"));
        });
    }

    /**
     * Values that a variable cannot have, and wrong statements.
     */
    public void testErrors() throws Exception {

        checkAll((message, c, sc) -> {
            Object[][] values = {
                { "v", "too long", "22001" }, { "i", 5000000000L, "22003" },
                { "i", "x", "22018" }, { "w[1]", "abcd", "22001" },
                { "d", new BigDecimal("123456789012"), "22003" },
                { "vb", new byte[5], "22001" }
            };

            sc.execute("SET (i, v) = (1, 'old')");
            sc.execute("SET w = ARRAY['old']");

            for (Object[] item : values) {
                String            sql = "SET " + item[0] + " = ?";
                PreparedStatement p   = c.prepareStatement(sql);

                try {
                    p.setObject(1, item[1]);
                    p.execute();
                    fail(message + ": " + sql + ", " + item[1]);
                } catch (SQLException e) {

                    // some values are refused when the parameter is set
                    assertTrue(message + ": " + sql + ": " + e,
                               item[2].equals(e.getSQLState())
                               || "42561".equals(e.getSQLState())
                               || "22018".equals(e.getSQLState()));
                }
            }

            assertEquals(message, "1 old old",
                         get(sc, "VALUES (i, v, w[1])"));

            for (String[] item : new String[][] {
                { "SET x = ?", "42501" }, { "SET (i, i) = (?, ?)", "42579" },
                { "SET (i, v) = (?, ?, ?)", "42546" },
                { "SET i = ? || ?", "42567" }, { "SET i = 1, v = ?", "42581" }
            }) {
                try {
                    c.prepareStatement(item[0]);
                    fail(message + ": " + item[0]);
                } catch (SQLException e) {
                    assertFalse(message + ": " + item[0] + ": " + e,
                                "S1000".equals(e.getSQLState()));
                }
            }
        });
    }

    /**
     * Variables do not belong to a transaction.
     */
    public void testTransaction() throws Exception {

        checkAll((message, c, sc) -> {
            PreparedStatement p = c.prepareStatement("SET i = ?");

            c.setAutoCommit(false);
            p.setInt(1, 1);
            p.execute();
            sc.execute("INSERT INTO o VALUES (1)");
            p.setInt(1, 2);
            p.execute();
            c.rollback();
            assertEquals(message, "2", get(sc, "VALUES i"));
            assertEquals(message, "", get(sc, "SELECT id FROM o"));
            c.rollback();

            // compiled again after a change of the schema
            s.execute("CREATE TABLE another(i INT)");
            p.setInt(1, 3);
            p.execute();
            assertEquals(message, "3", get(sc, "VALUES i"));
        });
    }
}
