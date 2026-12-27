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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The function POSITION_ARRAY with a value of another type than the elements.
 * The elements were converted to the type of the value or the comparison
 * failed with an internal error.
 */
@ForSubject(FunctionCustom.class)
public class ArrayFunctionTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:arrayfunction", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(id INT PRIMARY KEY)");
        s.execute("INSERT INTO t VALUES (1)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String expression) {

        try (ResultSet rs = s.executeQuery("SELECT " + expression
                                           + " FROM t")) {
            rs.next();

            return rs.getString(1);
        } catch (SQLException e) {
            assertFalse(expression + " " + e, "S1000".equals(e.getSQLState()));

            return e.getSQLState();
        }
    }

    /** all numbers in arrays of all number types */
    public void testNumbers() throws SQLException {

        String[] types = {
            "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "DECIMAL(5,2)",
            "NUMERIC(20,4)", "DOUBLE"
        };

        for (String array : types) {
            boolean exact = array.startsWith("DEC") || array.startsWith("NUM")
                            || array.equals("DOUBLE");

            s.execute("CREATE TABLE a(v " + array + " ARRAY)");
            s.execute("INSERT INTO a VALUES (ARRAY[NULL, 1, 2, -3, 2"
                      + (exact
                         ? ", 2.5, 7.25]"
                         : "]") + ")");

            for (String type : types) {
                boolean decimal = type.startsWith("DEC")
                                  || type.startsWith("NUM")
                                  || type.equals("DOUBLE");
                String[][] values = {
                    { "1", "2" }, { "2", "3" }, { "-3", "4" }, { "3", "0" },
                    { "2.5", decimal
                             ? exact
                               ? "6"
                               : "0"
                             : "3" }, { "7.25", exact && decimal
                             ? "7"
                             : "0" }, { "-2.5", "0" }
                };

                for (String[] row : values) {
                    String value   = "CAST(" + row[0] + " AS " + type + ")";
                    String message = value + " IN " + array;

                    assertEquals(message, row[1],
                                 get("(SELECT POSITION_ARRAY(" + value
                                     + " IN v) FROM a)"));

                    // the same as the comparison of each element
                    assertEquals(message, row[1],
                                 get("COALESCE((SELECT MIN(o) FROM a, UNNEST(v"
                                     + ") WITH ORDINALITY AS u(e, o) WHERE e ="
                                     + " " + value + "), 0)"));
                }
            }

            s.execute("DROP TABLE a");
        }

        // values that are not in the range of the elements
        for (String type : types) {
            for (String value : new String[]{ "257", "65537", "4294967297",
                                              "18446744073709551617",
                                              "1.0000001", "1E300" }) {
                assertEquals(type + value, "0",
                             get("POSITION_ARRAY(" + value + " IN CAST(ARRAY[1]"
                                 + " AS " + type + " ARRAY))"));
            }
        }
    }

    /** the start position, nulls, and a parameter */
    public void testPosition() throws SQLException {

        String[][] rows = {
            { "POSITION_ARRAY(2 IN ARRAY[1, 2, 2] FROM 3)", "3" },
            { "POSITION_ARRAY(2.0 IN ARRAY[1, 2, 2] FROM 3)", "3" },
            { "POSITION_ARRAY(1 IN ARRAY[1, 2, 2] FROM 2)", "0" },
            { "POSITION_ARRAY(1 IN ARRAY[1] FROM 2)", "0" },
            { "POSITION_ARRAY(1 IN ARRAY[1] FROM 100)", "0" },
            { "POSITION_ARRAY(1 IN ARRAY[1] FROM 0)", "22003" },
            { "POSITION_ARRAY(1 IN ARRAY[1] FROM -1)", "22003" },
            { "POSITION_ARRAY(1 IN ARRAY[1] FROM 4294967297)", "22003" },
            { "POSITION_ARRAY(1 IN ARRAY[1] FROM CAST(NULL AS INT))", null },
            { "POSITION_ARRAY(1 IN CAST(NULL AS INT ARRAY))", null },
            { "POSITION_ARRAY(1.5 IN CAST(NULL AS INT ARRAY))", null },
            { "POSITION_ARRAY(CAST(NULL AS INT) IN ARRAY[1.5])", "0" },
            { "POSITION_ARRAY(1 IN CAST(ARRAY[] AS INT ARRAY))", "0" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1], get(row[0]));
        }

        try (PreparedStatement ps = c.prepareStatement(
                "SELECT POSITION_ARRAY(? IN ARRAY[1.5, 2.5] FROM ?),"
                + " POSITION_ARRAY(CAST(? AS DOUBLE) IN ARRAY[1, 2]) FROM t")) {
            ps.setBigDecimal(1, new java.math.BigDecimal("2.5"));
            ps.setInt(2, 1);
            ps.setDouble(3, 2.5);

            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals(2, rs.getInt(1));
                assertEquals(0, rs.getInt(2));
            }
        }
    }

    /** elements that are not numbers */
    public void testOtherTypes() throws SQLException {

        String[][] rows = {
            { "POSITION_ARRAY('ab' IN ARRAY['a', 'ab'])", "2" },
            { "POSITION_ARRAY(CAST('ab' AS VARCHAR(9)) IN CAST(ARRAY['a', 'ab'"
              + "] AS CHAR(5) ARRAY))", "2" },
            { "POSITION_ARRAY(X'01' IN ARRAY[X'0100', X'01'])", "2" },
            { "POSITION_ARRAY(TRUE IN ARRAY[FALSE, TRUE])", "2" },
            { "POSITION_ARRAY(DATE '2020-01-02' IN ARRAY[DATE '2020-01-01',"
              + " DATE '2020-01-02'])", "2" },
            { "POSITION_ARRAY(INTERVAL '24' HOUR IN ARRAY[INTERVAL '1' HOUR,"
              + " INTERVAL '1' DAY])", "2" },
            { "POSITION_ARRAY('1' IN ARRAY[1])", "42563" },
            { "POSITION_ARRAY(1 IN ARRAY['1'])", "42563" },
            { "POSITION_ARRAY(DATE '2020-01-02' IN ARRAY[TIMESTAMP"
              + " '2020-01-01 00:00:00'])", "42563" },
            { "POSITION_ARRAY(1 IN ARRAY[ARRAY[1]])", "42563" },
            { "POSITION_ARRAY(ARRAY[1] IN ARRAY[1])", "42563" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1], get(row[0]));
        }
    }

    /** the elements are arrays */
    public void testArrayOfArrays() throws SQLException {

        String[][] rows = {
            { "POSITION_ARRAY(ARRAY[2] IN ARRAY[ARRAY[1], ARRAY[2]])", "2" },
            { "POSITION_ARRAY(ARRAY[2.5] IN ARRAY[ARRAY[1], ARRAY[2]])", "0" },
            { "POSITION_ARRAY(ARRAY[2.0] IN ARRAY[ARRAY[1], ARRAY[2]])", "2" },
            { "POSITION_ARRAY(ARRAY[2] IN ARRAY[ARRAY[2.5], ARRAY[2.0]])", "2"
            }, { "POSITION_ARRAY(ARRAY[2, 1] IN ARRAY[ARRAY[2]])", "0" },
            { "POSITION_ARRAY(ARRAY[] IN ARRAY[ARRAY[2], ARRAY[]])", "2" },
            { "POSITION_ARRAY(ARRAY['2'] IN ARRAY[ARRAY[2]])", "42563" },
            { "POSITION_ARRAY(ARRAY[2] IN ARRAY[ARRAY['2']])", "42563" },
            { "POSITION_ARRAY(ARRAY[ARRAY[2]] IN ARRAY[ARRAY[2]])", "42563" },
            { "POSITION_ARRAY(ARRAY[TIMESTAMP '2020-01-01 00:00:00'] IN ARRAY["
              + "ARRAY[TIMESTAMP '2020-01-01 00:00:00+0:00']])", "42563" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1], get(row[0]));
        }
    }

    /** in the definition of a table */
    public void testStored() throws SQLException {

        s.execute("CREATE TABLE a(i INT ARRAY, d DECIMAL(3,1), p INT GENERATED"
                  + " ALWAYS AS (POSITION_ARRAY(d IN i)), CHECK (POSITION_ARRAY"
                  + "(2.5 IN i) = 0))");
        s.execute("INSERT INTO a(i, d) VALUES (ARRAY[1, 2], 2.0), (ARRAY[1, 2]"
                  + ", 1.5)");

        try (ResultSet rs = s.executeQuery("SELECT p FROM a ORDER BY d DESC")) {
            rs.next();
            assertEquals(2, rs.getInt(1));
            rs.next();
            assertEquals(0, rs.getInt(1));
        }
    }
}
