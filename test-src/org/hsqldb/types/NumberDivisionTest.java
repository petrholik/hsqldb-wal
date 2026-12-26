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
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Division and MOD with all pairs of exact numeric types. The results are
 * compared with those of BigDecimal.
 */
@ForSubject(NumberType.class)
public class NumberDivisionTest extends TestCase {

    /** type, scale, values */
    private static final String[][] types = {
        { "TINYINT", "0", "-128", "-7", "-1", "0", "1", "3", "10", "127" }, {
            "SMALLINT", "0", "-32768", "-7", "-1", "0", "1", "3", "10",
            "32767"
        }, {
            "INT", "0", "-2147483648", "-7", "-1", "0", "1", "3", "10", "100",
            "65536", "2147483647"
        }, {
            "BIGINT", "0", "-9223372036854775808", "-4294967297",
            "-4294967296", "-7", "-1", "0", "1", "3", "10", "2147483648",
            "4294967296", "4294967297", "9223372036854775807"
        }, {
            "DECIMAL(6, 2)", "2", "-9999.99", "-2.50", "-1.00", "-0.40",
            "-0.01", "0.00", "0.01", "0.40", "0.99", "1.00", "1.21", "2.50",
            "3.00", "10.00", "9999.99"
        }, {
            "DECIMAL(9, 0)", "0", "-999999999", "-1", "0", "1", "3", "10",
            "999999999"
        }, {
            "NUMERIC(30, 5)", "5", "-1234567890123456789012345.67891",
            "-0.40000", "0.00000", "0.00001", "1.00000", "2.50000",
            "9999999999999999999999999.99999"
        }, { "DECIMAL(24, 0)", "0", "-7", "0", "3", "4294967296",
             "999999999999999999999999" }
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws SQLException {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:division",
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

    private static boolean isIntegral(int type) {
        return type < 4;
    }

    /** the value as a string, or the state of the error */
    private String getValue(ResultSet rs) throws SQLException {

        rs.next();

        BigDecimal value = rs.getBigDecimal(1);

        return value == null ? "null" : value.toPlainString();
    }

    private String getValue(String sql) {

        try (ResultSet rs = st.executeQuery(sql)) {
            return getValue(rs);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private String getQuotient(int typeA, BigDecimal a, int typeB,
                               BigDecimal b, int avgScale) {

        if (b.signum() == 0) {
            return "22012";
        }

        int scale = Math.max(Math.max(a.scale(), b.scale()), avgScale);
        BigDecimal value = a.divide(b, scale, RoundingMode.DOWN);

        // the type of the quotient of integers is that of the dividend
        if (isIntegral(typeA) && isIntegral(typeB) && avgScale == 0
                && value.compareTo(new BigDecimal(typeA == 3
                        ? Long.MAX_VALUE
                        : Integer.MAX_VALUE)) > 0) {
            return "22003";
        }

        return value.signum() == 0
               ? BigDecimal.ZERO.setScale(scale).toPlainString()
               : value.toPlainString();
    }

    private void checkDivision(int avgScale) throws SQLException {

        execute("CREATE TABLE t(c0 TINYINT, c1 SMALLINT, c2 INT, c3 BIGINT,"
                + " c4 DECIMAL(6, 2), c5 DECIMAL(9, 0), c6 NUMERIC(30, 5),"
                + " c7 DECIMAL(24, 0))", "INSERT INTO t(c0) VALUES (NULL)");

        for (int i = 0; i < types.length; i++) {
            for (int j = 0; j < types.length; j++) {
                if (i == j) {
                    continue;
                }

                for (int k = 2; k < types[i].length; k++) {
                    for (int l = 2; l < types[j].length; l++) {
                        String a = types[i][k];
                        String b = types[j][l];
                        String expected = getQuotient(i, new BigDecimal(a), j,
                                                      new BigDecimal(b),
                                                      avgScale);
                        String message = types[i][0] + ' ' + a + " / "
                                         + types[j][0] + ' ' + b;

                        execute("UPDATE t SET c" + i + " = " + a + ", c" + j
                                + " = " + b);
                        assertEquals(message, expected,
                                     getValue("SELECT c" + i + " / c" + j
                                              + " FROM t"));
                    }
                }
            }
        }

        execute("DROP TABLE t");
    }

    public void testColumns() throws SQLException {
        checkDivision(0);
    }

    /** the result has at least this number of digits after the point */
    public void testAvgScale() throws SQLException {
        execute("SET DATABASE SQL AVG SCALE 4");
        checkDivision(4);
    }

    public void testSameType() throws SQLException {

        for (int i = 0; i < types.length; i++) {
            execute("CREATE TABLE s(a " + types[i][0] + ", b " + types[i][0]
                    + ")", "INSERT INTO s VALUES (NULL, NULL)");

            for (int k = 2; k < types[i].length; k++) {
                for (int l = 2; l < types[i].length; l++) {
                    String a = types[i][k];
                    String b = types[i][l];

                    execute("UPDATE s SET a = " + a + ", b = " + b);
                    assertEquals(types[i][0] + ' ' + a + " / " + b,
                                 getQuotient(i, new BigDecimal(a), i,
                                             new BigDecimal(b), 0),
                                 getValue("SELECT a / b FROM s"));
                }
            }

            execute("DROP TABLE s");
        }
    }

    public void testLiterals() throws SQLException {

        String[][] tests = {
            { "10 / 2.5", "4.0" }, { "10 / 0.4", "25.0" },
            { "100 / 1.21", "82.64" }, { "-100 / 1.21", "-82.64" },
            { "1 / 3.000", "0.333" }, { "0 / 0.5", "0.0" },
            { "10 / 4", "2" }, { "10.0 / 4", "2.5" }, { "7 / 0.0", "22012" },
            { "10 / 4294967296", "0" }, { "10 / 4294967297", "0" },
            { "4294967297 / 0.5", "8589934594.0" },
            { "1 / 99999999999999999999", "0" },
            { "2 * 10 / 2.5 + 1", "9.0" },
            { "10 / 2.5 / 0.5", "8.0" }, { "CAST(10 / 2.5 AS INT)", "4" },
            { "ROUND(10 / 0.3, 1)", "33.3" }
        };

        for (String[] test : tests) {
            assertEquals(test[0], test[1],
                         getValue("SELECT " + test[0] + " FROM (VALUES 1)"));
        }

        assertEquals("2.0",
                     getValue("SELECT COUNT(*) / 0.5 FROM (VALUES 1)"));
        assertEquals("1.33",
                     getValue("SELECT SUM(x) / 2.25 FROM (VALUES (1), (2))"
                              + " t(x)"));
        assertEquals("1",
                     getValue("SELECT COUNT(*) FROM (VALUES 10) t(x) WHERE"
                              + " x / 2.5 = 4 AND x / 2.5 > 3.9"));
    }

    public void testStatements() throws SQLException {

        execute("CREATE TABLE t(id INT PRIMARY KEY, cents INT, rate"
                + " DECIMAL(5, 2), net DECIMAL(12, 2) GENERATED ALWAYS AS"
                + " (cents / rate), r INT, CHECK (cents / rate >= 0.5))",
                "INSERT INTO t(id, cents, rate) VALUES (1, 121, 1.21),"
                + " (2, 100, 1.21), (3, 7, 10)",
                "CREATE INDEX i ON t(net)",
                "CREATE VIEW v AS SELECT id, cents / rate AS q FROM t");
        assertEquals("100.00", getValue("SELECT net FROM t WHERE id = 1"));
        assertEquals("82.64", getValue("SELECT q FROM v WHERE id = 2"));
        assertEquals("2", getValue("SELECT id FROM t WHERE net = 82.64"));
        assertEquals("183.34", getValue("SELECT SUM(cents / rate) FROM t"));

        try {
            st.execute("INSERT INTO t(id, cents, rate) VALUES (4, 1, 3)");
            fail();
        } catch (SQLException e) {
            assertEquals("23513", e.getSQLState());
        }

        // the value of the statement is converted to the type of the column
        execute("UPDATE t SET r = cents / rate",
                "UPDATE t SET rate = cents / rate WHERE id = 3");
        assertEquals("82", getValue("SELECT r FROM t WHERE id = 2"));
        assertEquals("0.70", getValue("SELECT rate FROM t WHERE id = 3"));
        assertEquals("10.00", getValue("SELECT net FROM t WHERE id = 3"));
    }

    public void testParameters() throws SQLException {

        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT CAST(? AS INT) / CAST(? AS DECIMAL(8, 3))"
                + " FROM (VALUES 1)")) {
            ps.setInt(1, 10);
            ps.setBigDecimal(2, new BigDecimal("2.5"));
            assertEquals(Types.DECIMAL, ps.getMetaData().getColumnType(1));
            assertEquals(3, ps.getMetaData().getScale(1));

            try (ResultSet rs = ps.executeQuery()) {
                assertEquals("4.000", getValue(rs));
            }
        }

        // the type of the parameter is that of the other number
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT x / ? FROM (VALUES 10) t(x)")) {
            ps.setInt(1, 4);

            try (ResultSet rs = ps.executeQuery()) {
                assertEquals("2", getValue(rs));
            }
        }
    }

    /** the type of the quotient of integers has not changed */
    public void testResultTypes() throws SQLException {

        String[][] tests = {
            { "c1 / c0", "INTEGER" }, { "c2 / c2", "INTEGER" },
            { "c2 / c3", "INTEGER" }, { "c3 / c2", "BIGINT" },
            { "c3 / c3", "BIGINT" }, { "c2 / c4", "DECIMAL" },
            { "c3 / c4", "DECIMAL" }, { "c0 / c7", "DECIMAL" },
            { "c4 / c2", "DECIMAL" }, { "c5 / c0", "DECIMAL" },
            { "c2 / 1.0E0", "DOUBLE" }
        };

        execute("CREATE TABLE t(c0 TINYINT, c1 SMALLINT, c2 INT, c3 BIGINT,"
                + " c4 DECIMAL(6, 2), c5 DECIMAL(9, 0), c7 DECIMAL(24, 0))");

        for (String[] test : tests) {
            try (ResultSet rs = st.executeQuery("SELECT " + test[0]
                    + " FROM t")) {
                assertEquals(test[0], test[1],
                             rs.getMetaData().getColumnTypeName(1));
            }
        }
    }

    /** MOD rounds its arguments to integers, and has the second type */
    public void testMod() throws SQLException {

        execute("CREATE TABLE t(c0 TINYINT, c1 SMALLINT, c2 INT, c3 BIGINT,"
                + " c4 DECIMAL(6, 2), c5 DECIMAL(9, 0), c6 NUMERIC(30, 5),"
                + " c7 DECIMAL(24, 0))", "INSERT INTO t(c0) VALUES (NULL)");

        for (int i = 0; i < types.length; i++) {
            for (int j = 0; j < types.length; j++) {
                if (i == j) {
                    continue;
                }

                for (int k = 2; k < types[i].length; k++) {
                    for (int l = 2; l < types[j].length; l++) {
                        String a = types[i][k];
                        String b = types[j][l];
                        BigDecimal x = new BigDecimal(a).setScale(0,
                            RoundingMode.HALF_DOWN);
                        BigDecimal y = new BigDecimal(b).setScale(0,
                            RoundingMode.HALF_DOWN);
                        String expected = y.signum() == 0 ? "22012"
                                          : x.remainder(y).toPlainString();
                        String message = "MOD(" + types[i][0] + ' ' + a + ", "
                                         + types[j][0] + ' ' + b + ")";

                        execute("UPDATE t SET c" + i + " = " + a + ", c" + j
                                + " = " + b);
                        assertEquals(message, expected,
                                     getValue("SELECT MOD(c" + i + ", c" + j
                                              + ") FROM t"));
                    }
                }
            }
        }
    }
}
