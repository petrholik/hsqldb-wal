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
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.Arrays;

import junit.framework.TestCase;

/**
 * Arrays built from a list of elements or from a query are returned by
 * functions, assigned to variables and passed as arguments.
 */
public class ArrayRoutineTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:arrayroutine", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(id INT, d DECIMAL(5,2), v VARCHAR(5), a INT"
                  + " ARRAY)");
        s.execute("INSERT INTO t VALUES (1, 1.5, 'a', ARRAY[1]), (2, 2.5, 'b',"
                  + " ARRAY[1, 2]), (3, NULL, NULL, NULL)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /** the first value or the SQL state */
    private String get(String sql) {

        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();

            return rs.getString(1);
        } catch (SQLException e) {
            assertFalse(sql + ' ' + e, e.getSQLState().startsWith("S"));

            return e.getSQLState();
        }
    }

    private static final String[][] arrays = {
        { "INT ARRAY", "ARRAY[1, 2]", "ARRAY[1,2]" },
        { "INT ARRAY", "ARRAY[x, NULL, x + 1]", "ARRAY[2,NULL,3]" },
        { "INT ARRAY", "ARRAY[]", "ARRAY[]" },
        { "INT ARRAY", "ARRAY[NULL]", "ARRAY[NULL]" }, { "INT ARRAY", "NULL",
                                                         null },
        { "INT ARRAY", "CAST(NULL AS INT ARRAY)", null },
        { "INT ARRAY", "ARRAY[1] || ARRAY[x]", "ARRAY[1,2]" },
        { "INT ARRAY", "CASE WHEN x = 2 THEN ARRAY[5] ELSE ARRAY[6] END",
          "ARRAY[5]" },
        { "INT ARRAY", "COALESCE(NULL, ARRAY[x])", "ARRAY[2]" },
        { "BIGINT ARRAY", "ARRAY[1, x]", "ARRAY[1,2]" },
        { "DECIMAL(5,2) ARRAY", "ARRAY[1, x]", "ARRAY[1.00,2.00]" },
        { "DOUBLE ARRAY", "ARRAY[x]", "ARRAY[2.0E0]" },
        { "VARCHAR(3) ARRAY", "ARRAY['ab', 'cd']", "ARRAY['ab','cd']" },
        { "DATE ARRAY", "ARRAY[DATE '2020-01-01']", "ARRAY[DATE'2020-01-01']" },
        { "INT ARRAY", "ARRAY(SELECT id FROM t ORDER BY id)", "ARRAY[1,2,3]" },
        { "INT ARRAY", "ARRAY(SELECT id FROM t WHERE id < x ORDER BY id)",
          "ARRAY[1]" },
        { "INT ARRAY", "ARRAY(SELECT id FROM t WHERE id > 5)", "ARRAY[]" },
        { "INT ARRAY", "ARRAY(SELECT id FROM t ORDER BY id DESC LIMIT 2)",
          "ARRAY[3,2]" },
        { "INT ARRAY", "ARRAY(VALUES (1), (2))", "ARRAY[1,2]" },
        { "INT ARRAY", "(SELECT ARRAY_AGG(id ORDER BY id) FROM t)",
          "ARRAY[1,2,3]" }, { "INT ARRAY", "(SELECT a FROM t WHERE id = x)",
                              "ARRAY[1,2]" },
        { "DECIMAL(5,1) ARRAY", "ARRAY(SELECT id FROM t WHERE id = x)",
          "ARRAY[2.0]" },
        { "VARCHAR(5) ARRAY", "ARRAY(SELECT v FROM t ORDER BY id)",
          "ARRAY['a','b',NULL]" },
        { "INT ARRAY[2]", "ARRAY[1, 2, 3]", "2202F" },
        { "VARCHAR(2) ARRAY", "ARRAY['a', 'abc']", "22001" },
        { "SMALLINT ARRAY", "ARRAY[x * 100000]", "22003" }
    };

    public void testReturn() throws SQLException {

        for (String[] row : arrays) {
            String name = row[0] + ' ' + row[1];
            String head = "(x INT) RETURNS " + row[0] + " READS SQL DATA ";

            s.execute("CREATE FUNCTION f" + head + "RETURN " + row[1]);
            s.execute("CREATE FUNCTION g" + head
                      + "BEGIN ATOMIC IF x IS NULL THEN RETURN NULL; ELSE"
                      + " RETURN " + row[1] + "; END IF; END");
            s.execute("CREATE FUNCTION h" + head + "BEGIN ATOMIC DECLARE y "
                      + row[0] + "; SET y = " + row[1] + "; RETURN y; END");

            for (String function : new String[] { "f", "g", "h" }) {
                assertEquals(function + ' ' + name, row[2],
                             get("VALUES " + function + "(2)"));
                assertEquals(function + ' ' + name, row[2],
                             get("SELECT " + function
                                 + "(id) FROM t WHERE id = 2"));
                assertEquals(function + ' ' + name, row[2],
                             get("CALL " + function + "(2)"));

                if (row[2] == null || row[2].startsWith("2")) {
                    continue;
                }

                String count = get("SELECT CARDINALITY(" + function
                                   + "(2)) FROM t");

                assertEquals(name, count,
                             get("SELECT COUNT(*) FROM UNNEST(" + function
                                 + "(2)) u(x)"));
                assertEquals(name, "TRUE",
                             get("SELECT " + function + "(2) = f(2) FROM t"));
            }

            assertEquals(name, null, get("VALUES g(NULL)"));

            for (String function : new String[] { "f", "g", "h" }) {
                s.execute("DROP FUNCTION " + function);
            }
        }
    }

    public void testRefused() {

        String[][] rows = {
            { "INT", "ARRAY[1]", "42611" }, { "INT ARRAY", "1", "42611" },
            { "VARCHAR(5)", "ARRAY['a']", "42611" },
            { "INT ARRAY", "ARRAY['a']", "42611" },
            { "INT", "ARRAY(SELECT id FROM t)", "42611" },
            { "INT ARRAY", "ARRAY(SELECT v FROM t)", "42611" },
            { "INT ARRAY", "ARRAY(SELECT id, id FROM t)", "42564" },
            { "INT ARRAY", "ARRAY(SELECT a FROM t)", "42611" }
        };

        for (String[] row : rows) {
            try {
                s.execute("CREATE FUNCTION f() RETURNS " + row[0]
                          + " READS SQL DATA RETURN " + row[1]);
                fail(row[0] + ' ' + row[1]);
            } catch (SQLException e) {
                assertEquals(row[0] + ' ' + row[1], row[2], e.getSQLState());
            }
        }
    }

    public void testProcedure() throws SQLException {

        s.execute("CREATE PROCEDURE p(IN n INT, INOUT x INT ARRAY, OUT y"
                  + " VARCHAR(5) ARRAY) READS SQL DATA BEGIN ATOMIC SET x = x"
                  + " || ARRAY(SELECT id FROM t WHERE id > n ORDER BY id); SET"
                  + " y = ARRAY(SELECT v FROM t WHERE id <> n ORDER BY id); END");

        try (CallableStatement p = c.prepareCall("CALL p(?, ?, ?)")) {
            p.registerOutParameter(2, Types.ARRAY);
            p.registerOutParameter(3, Types.ARRAY);
            p.setInt(1, 1);
            p.setArray(2, c.createArrayOf("INTEGER", new Integer[]{ 9 }));
            p.execute();
            assertEquals("[9, 2, 3]",
                         Arrays.toString((Object[]) p.getArray(2).getArray()));
            assertEquals("[b, null]",
                         Arrays.toString((Object[]) p.getArray(3).getArray()));
        }

        s.execute("CREATE FUNCTION f(x INT ARRAY) RETURNS INT RETURN"
                  + " CARDINALITY(x)");
        assertEquals("3", get("VALUES f(ARRAY(SELECT id FROM t))"));
        assertEquals("2", get("VALUES f(ARRAY[1, 2])"));
    }

    /** an array from a query in other places */
    public void testArrayQuery() throws SQLException {

        String[][] rows = {
            { "ARRAY(SELECT id FROM t ORDER BY id)", "ARRAY[1,2,3]" },
            { "ARRAY(SELECT id FROM t ORDER BY id)[2]", "2" },
            { "ARRAY(SELECT id FROM t ORDER BY id) = ARRAY[1, 2, 3]", "TRUE" },
            { "CARDINALITY(ARRAY(SELECT id FROM t))", "3" },
            { "ARRAY(SELECT id FROM t WHERE id < x.id) || ARRAY[7]",
              "ARRAY[7]" },
            { "ARRAY(SELECT 1 FROM t WHERE id = 1) || ARRAY[x.id]",
              "ARRAY[1,1]" },
            { "CASE WHEN x.id = 1 THEN ARRAY(SELECT id FROM t WHERE id = x.id)"
              + " END", "ARRAY[1]" },
            { "COALESCE(CAST(NULL AS INT ARRAY), ARRAY(SELECT 5 FROM t WHERE id"
              + " = 1))", "ARRAY[5]" },
            { "CAST(ARRAY(SELECT id FROM t WHERE id = 1) AS VARCHAR(20))",
              "ARRAY[1]" }, { "ARRAY(SELECT id FROM t) IS NULL", "FALSE" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1],
                         get("SELECT " + row[0]
                             + " FROM t x WHERE id = 1"));
        }

        s.execute("UPDATE t SET a = ARRAY(SELECT id + t.id FROM t x WHERE id <"
                  + " 3 ORDER BY id)");
        assertEquals("ARRAY[4,5]", get("SELECT a FROM t WHERE id = 3"));
        s.execute("UPDATE t SET (id, a) = (5, ARRAY(SELECT id FROM t WHERE id ="
                  + " 1)) WHERE id = 3");
        assertEquals("ARRAY[1]", get("SELECT a FROM t WHERE id = 5"));
        s.execute("CREATE TABLE u AS (SELECT id, ARRAY(SELECT v FROM t x WHERE"
                  + " x.id = t.id) AS w FROM t) WITH DATA");
        assertEquals("ARRAY['b']", get("SELECT w FROM u WHERE id = 2"));
    }
}
