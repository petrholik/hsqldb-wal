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
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The result of a bit function fits its declared type.
 */
@ForSubject(FunctionCustom.class)
public class BitFunctionTypeTest extends TestCase {

    /** Type and values, the limits of the type included. */
    private static final String[][] TYPES = {
        { "TINYINT", "0", "9", "-128", "127", "-1" },
        { "SMALLINT", "0", "6", "-32768", "32767", "-1" },
        { "INTEGER", "0", "9", "-2147483648", "2147483647", "-1" },
        { "BIGINT", "0", "6", "-9223372036854775808", "9223372036854775807",
          "-1" },
        { "DECIMAL(1)", "0", "9", "-9", "6", "-1" },
        { "DECIMAL(3,1)", "0", "9.9", "-99.9", "99.9", "-1.5" },
        { "NUMERIC(2,2)", "0", "0.99", "-0.99", "0.1", "-0.01" },
        { "DECIMAL(30,5)", "0", "6.5", "-9223372036854775808",
          "9223372036854775807", "-1" },
        { "NUMERIC(19)", "0", "8", "-9223372036854775808",
          "9223372036854775807", "-1" }
    };
    private static final String[] FUNCTIONS = {
        "BITAND(a, b)", "BITOR(a, b)", "BITXOR(a, b)", "BITANDNOT(a, b)",
        "BITNOT(a)", "BITNOT(b)"
    };
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:bits", "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private static BigDecimal calculate(int function, long a, long b) {
        switch (function) {
            case 0 :
                return BigDecimal.valueOf(a & b);

            case 1 :
                return BigDecimal.valueOf(a | b);

            case 2 :
                return BigDecimal.valueOf(a ^ b);

            case 3 :
                return BigDecimal.valueOf(a & ~b);

            case 4 :
                return BigDecimal.valueOf(~a);

            default :
                return BigDecimal.valueOf(~b);
        }
    }

    public void testAllTypes() throws Exception {
        for (String[] first : TYPES) {
            for (String[] second : TYPES) {
                String message = first[0] + ", " + second[0];

                s.execute("CREATE TABLE t(a " + first[0] + ", b " + second[0]
                          + ")");

                for (int i = 1; i < first.length; i++) {
                    for (int j = 1; j < second.length; j++) {
                        s.execute("INSERT INTO t VALUES (" + first[i] + ", "
                                  + second[j] + ")");
                    }
                }

                String list = String.join(", ", FUNCTIONS);

                // all of them must accept each value of the declared type
                check(message, "SELECT a, b, " + list + " FROM t");
                check(message, "SELECT a, b, " + list.replace("BIT",
                      "+BIT") + " FROM t");
                check(message, "SELECT a, b, "
                      + list.replaceAll("BIT[^)]*\\)",
                          "CASE WHEN TRUE THEN $0 ELSE NULL END")
                      + " FROM t");
                check(message, "SELECT a, b, " + list
                      + " FROM t UNION ALL SELECT a, b, " + list
                      + " FROM t WHERE FALSE");
                s.execute("CREATE TABLE z(a, b, c, d, e, f, g, h) AS (SELECT"
                          + " a, b, " + list + " FROM t) WITH DATA");
                check(message, "SELECT * FROM z");
                s.execute("CREATE VIEW v(a, b, c, d, e, f, g, h) AS SELECT"
                          + " a, b, " + list + " FROM t");
                check(message, "SELECT * FROM v");
                s.execute("DROP VIEW v");
                s.execute("DROP TABLE z");
                s.execute("DROP TABLE t");
            }
        }
    }

    private void check(String message, String sql) throws SQLException {
        try (ResultSet r = s.executeQuery(sql)) {
            ResultSetMetaData m     = r.getMetaData();
            int               count = 0;

            for (; r.next(); count++) {
                BigDecimal a = r.getBigDecimal(1);
                BigDecimal b = r.getBigDecimal(2);
                String     text = message + ": " + a + ", " + b + " " + sql;

                for (int i = 0; i < FUNCTIONS.length; i++) {
                    BigDecimal value = r.getBigDecimal(3 + i);
                    BigDecimal expected = calculate(i,
                        a.setScale(0, RoundingMode.DOWN).longValueExact(),
                        b.setScale(0, RoundingMode.DOWN).longValueExact());

                    assertEquals(text, 0, expected.compareTo(value));
                    assertEquals(text, 0, m.getScale(3 + i));
                    assertEquals(text, 0, value.scale());
                    assertTrue(text,
                               value.precision() <= m.getPrecision(3 + i));
                    assertEquals(text, m.getColumnClassName(3 + i),
                                 r.getObject(3 + i).getClass().getName());
                }
            }

            assertEquals(message, 25, count);
        }
    }

    public void testNullAndErrors() throws Exception {
        s.execute("CREATE TABLE t(a DECIMAL(30,5), b DECIMAL(3,1),"
                  + " d DOUBLE)");
        s.execute("INSERT INTO t VALUES (NULL, 1.5, 1),"
                  + " (9223372036854775808, 1.5, 1)");

        for (String f : FUNCTIONS) {
            if (f.contains("a")) {
                assertEquals(f, "null", WaitTestCase.get(s, "SELECT " + f
                             + " FROM t WHERE a IS NULL"));
                assertError("22003", "SELECT " + f
                            + " FROM t WHERE a IS NOT NULL");
            }

            assertError("42561", "SELECT "
                        + f.replaceAll("\\b[ab]\\b", "d")
                        + " FROM t WHERE a IS NULL");
        }
    }

    public void testParameters() throws Exception {
        try (PreparedStatement p = c.prepareStatement(
                "SELECT BITOR(CAST(? AS DECIMAL(1)), ?), BITNOT(CAST(? AS"
                + " DECIMAL(2,1))) FROM (VALUES (1))")) {
            p.setInt(1, 9);
            p.setBigDecimal(2, new BigDecimal(6));
            p.setBigDecimal(3, new BigDecimal("9.9"));

            try (ResultSet r = p.executeQuery()) {
                r.next();
                assertEquals("15", r.getBigDecimal(1).toString());
                assertEquals("-10", r.getBigDecimal(2).toString());
            }
        }
    }

    public void testGeneratedColumn() throws Exception {
        s.execute("CREATE TABLE t(a DECIMAL(2,1), b DECIMAL(3) GENERATED"
                  + " ALWAYS AS (BITOR(a, 6)), CHECK (BITNOT(a) <> 8))");
        s.execute("INSERT INTO t(a) VALUES (9.5), (-1.5)");
        assertEquals("9.5 15 -1.5 -1", WaitTestCase.get(s,
                     "SELECT a, b FROM t ORDER BY b DESC"));
        assertError("23513", "INSERT INTO t(a) VALUES (-9.9)");
    }

    private void assertError(String state, String sql) {
        try {
            s.execute(sql);
        } catch (SQLException e) {
            assertEquals(sql, state, e.getSQLState());

            return;
        }

        fail(sql);
    }
}
