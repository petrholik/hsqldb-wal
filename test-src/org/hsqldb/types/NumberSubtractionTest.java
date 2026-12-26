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
package org.hsqldb.types;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Sums, differences and products of all pairs of exact numeric types, with the
 * largest and the smallest values. A result is the exact one, or refused.
 */
@ForSubject(NumberType.class)
public class NumberSubtractionTest extends TestCase {

    private static final String[][] types = {
        { "TINYINT", "-128", "-1", "0", "1", "127" },
        { "SMALLINT", "-32768", "-1", "0", "1", "32767" }, {
            "INT", "-2147483648", "-2147483647", "-1", "0", "1", "2147483646",
            "2147483647"
        }, {
            "BIGINT", "-9223372036854775808", "-9223372036854775807",
            "-2147483649", "-1", "0", "1", "2147483648",
            "9223372036854775806", "9223372036854775807"
        }, { "DECIMAL(4, 2)", "-99.99", "-0.01", "0.00", "0.01", "99.99" },
        { "DECIMAL(6, 0)", "-999999", "-1", "0", "1", "999999" }, {
            "NUMERIC(30, 5)", "-9999999999999999999999999.99999", "-0.00001",
            "0.00000", "1.50000", "9999999999999999999999999.99999"
        }
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws SQLException {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:subtraction",
                "SA", "");
        st = connection.createStatement();
    }

    protected void tearDown() throws SQLException {
        st.execute("SHUTDOWN");
    }

    private void execute(String... statements) throws SQLException {

        for (String sql : statements) {
            try {
                st.execute(sql);
            } catch (SQLException e) {
                throw new SQLException(sql + " " + e.getMessage(),
                                       e.getSQLState(), e);
            }
        }
    }

    private String getValue(String sql) {

        try (ResultSet rs = st.executeQuery(sql)) {
            rs.next();

            BigDecimal value = rs.getBigDecimal(1);

            return value == null ? "null" : value.toPlainString();
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private static boolean isInRange(BigDecimal value, int typeA, int typeB) {

        if (typeA > 3 || typeB > 3) {
            return true;
        }

        return Math.max(typeA, typeB) == 3
               ? value.toBigInteger().bitLength() < 64
               : value.toBigInteger().bitLength() < 32;
    }

    public void testAllTypes() throws SQLException {

        execute("CREATE TABLE t(a0 TINYINT, a1 SMALLINT, a2 INT, a3 BIGINT,"
                + " a4 DECIMAL(4, 2), a5 DECIMAL(6, 0), a6 NUMERIC(30, 5),"
                + " b0 TINYINT, b1 SMALLINT, b2 INT, b3 BIGINT,"
                + " b4 DECIMAL(4, 2), b5 DECIMAL(6, 0), b6 NUMERIC(30, 5))",
                "INSERT INTO t(a0) VALUES (NULL)");

        for (int i = 0; i < types.length; i++) {
            for (int j = 0; j < types.length; j++) {
                for (int k = 1; k < types[i].length; k++) {
                    for (int l = 1; l < types[j].length; l++) {
                        String     x = types[i][k];
                        String     y = types[j][l];
                        BigDecimal a = new BigDecimal(x);
                        BigDecimal b = new BigDecimal(y);
                        BigDecimal value   = a.subtract(b);
                        String     message = types[i][0] + ' ' + x + ", "
                                             + types[j][0] + ' ' + y;

                        execute("UPDATE t SET a" + i + " = " + x + ", b" + j
                                + " = " + y);
                        assertEquals(message, isInRange(value, i, j)
                                              ? value.toPlainString()
                                              : "22003",
                                     getValue("SELECT a" + i + " - b" + j
                                              + " FROM t"));
                        assertEquals(message, a.add(b).toPlainString(),
                                     getValue("SELECT a" + i + " + b" + j
                                              + " FROM t"));
                        assertEquals(message, a.multiply(b).toPlainString(),
                                     getValue("SELECT a" + i + " * b" + j
                                              + " FROM t"));

                        // the comparison uses the difference
                        if (isInRange(value, i, j)) {
                            assertEquals(message,
                                         a.compareTo(b) < 0 ? "1" : "0",
                                         getValue("SELECT COUNT(*) FROM t"
                                                  + " WHERE a" + i + " - b"
                                                  + j + " < 0"));
                        }
                    }
                }
            }
        }
    }

    public void testChain() throws SQLException {

        execute("CREATE TABLE t(i INT, b BIGINT, d DECIMAL(3, 1))",
                "INSERT INTO t VALUES (2147483647, 9223372036854775807, 99.9)");

        String[][] tests = {
            { "0 - i - i", "22003" }, { "0 - (i + i)", "-4294967294" },
            { "i - i - i", "-2147483647" }, { "-i - 1", "-2147483648" },
            { "-i - 2", "22003" }, { "CAST(-i AS BIGINT) - 2", "-2147483649" },
            { "b - b", "0" }, { "-b - 1", "-9223372036854775808" },
            { "-b - 2", "22003" }, {
                "CAST(-b AS DECIMAL(20)) - 2", "-9223372036854775809"
            }, { "0.0 - d - d", "-199.8" }, { "-d - d - d", "-299.7" },
            { "d - (-d)", "199.8" }, { "1 - d", "-98.9" },
            { "SUM(i) - 1", "2147483646" }, { "-SUM(b) - 2",
                                              "-9223372036854775809" },
            { "MAX(d) - MIN(-d)", "199.8" }
        };

        for (String[] test : tests) {
            assertEquals(test[0], test[1],
                         getValue("SELECT " + test[0] + " FROM t"));
        }
    }

    public void testStatements() throws SQLException {

        execute("CREATE TABLE t(id INT PRIMARY KEY, i INT, b BIGINT, g INT"
                + " GENERATED ALWAYS AS (i - 10), CHECK (b - 10 < 0))");

        for (String values : new String[] {
            "(1, -2147483640, 0)", "(1, 0, -9223372036854775800)"
        }) {
            try {
                st.execute("INSERT INTO t(id, i, b) VALUES " + values);
                fail(values);
            } catch (SQLException e) {
                assertEquals(values, "22003", e.getSQLState());
            }
        }

        execute("INSERT INTO t(id, i, b) VALUES (1, -2147483638, 9)");
        assertEquals("-2147483648", getValue("SELECT g FROM t"));

        for (String sql : new String[] {
            "UPDATE t SET i = i - 100", "UPDATE t SET b = i - 100",
            "UPDATE t SET b = -9223372036854775807 - b",
            "DELETE FROM t WHERE i - 100 > 0",
            "CREATE TABLE u AS (SELECT i - 100 AS x FROM t) WITH DATA"
        }) {
            try {
                st.execute(sql);
                fail(sql);
            } catch (SQLException e) {
                assertEquals(sql, "22003", e.getSQLState());
            }
        }

        assertEquals("1", getValue("SELECT COUNT(*) FROM t WHERE i ="
                                   + " -2147483638 AND b = 9"));

        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT i - ?, ? - i FROM t")) {
            for (int value : new int[]{ 10, 11 }) {
                ps.setInt(1, value);
                ps.setInt(2, 0 - value);

                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    assertEquals(Integer.MIN_VALUE, rs.getInt(1));
                    assertEquals(2147483628, rs.getInt(2));
                    assertEquals(10, value);
                } catch (SQLException e) {
                    assertEquals("22003", e.getSQLState());
                    assertEquals(11, value);
                }
            }
        }
    }

    /** the type of the difference of integers has not changed */
    public void testResultTypes() throws SQLException {

        execute("CREATE TABLE t(t TINYINT, s SMALLINT, i INT, b BIGINT,"
                + " d DECIMAL(4, 2), n NUMERIC(8, 3))",
                "INSERT INTO t VALUES (-128, -32768, 1, 2, 3, 4)");

        String[][] tests = {
            { "i - i", "INTEGER", "32" }, { "i - b", "BIGINT", "64" },
            { "b - b", "BIGINT", "64" }, { "s - s", "INTEGER", "32" },
            { "t - t", "INTEGER", "32" }, { "t - s", "INTEGER", "32" },
            { "d - d", "DECIMAL", "5" }, { "d - n", "DECIMAL", "9" },
            { "n - d", "DECIMAL", "9" }, { "i - d", "DECIMAL", "13" }
        };

        for (String[] test : tests) {
            try (ResultSet rs = st.executeQuery("SELECT " + test[0]
                    + " FROM t")) {
                assertEquals(test[0], test[1],
                             rs.getMetaData().getColumnTypeName(1));
                assertEquals(test[0], test[2],
                             String.valueOf(rs.getMetaData().getPrecision(1)));
            }
        }

        execute("CREATE TABLE u AS (SELECT s - 1 - s - s AS x, s - s - t AS y"
                + " FROM t) WITH DATA");
        assertEquals("32767", getValue("SELECT x FROM u"));
        assertEquals("128", getValue("SELECT y FROM u"));
    }
}
