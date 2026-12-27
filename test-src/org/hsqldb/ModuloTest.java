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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;

import org.hsqldb.testbase.ForSubject;

/**
 * MOD of numbers with a fraction: the fraction is removed in the default mode
 * and used in the Oracle mode.
 */
@ForSubject(FunctionSQL.class)
public class ModuloTest extends WaitTestCase {

    private static final String[] TYPES = {
        "INTEGER", "BIGINT", "SMALLINT", "TINYINT", "DECIMAL(6,2)",
        "NUMERIC(9,3)", "DECIMAL(5)", "DOUBLE"
    };
    private static final String[] VALUES = {
        "5.75", "-5.75", "2", "-2", "0.5", "7", "100", "-99.5", "2.25"
    };

    /** The value as it is stored in a column of the type. */
    private static BigDecimal getStored(String type, String value) {

        BigDecimal n = new BigDecimal(value);

        return type.indexOf(',') < 0 && !type.equals("DOUBLE")
               ? removeFraction(type, n) : n;
    }

    /** A DECIMAL is rounded, a value stored in an integer column is cut. */
    private static BigDecimal removeFraction(String type, BigDecimal n) {
        return n.setScale(0, type.endsWith("INT") || type.equals("INTEGER")
                             ? RoundingMode.DOWN : RoundingMode.HALF_DOWN);
    }

    private void checkAll(boolean isOracle) throws SQLException {

        StringBuilder errors = new StringBuilder();

        for (String x : TYPES) {
            for (String y : TYPES) {
                s.execute("DROP TABLE m IF EXISTS");
                s.execute("CREATE TABLE m(a " + x + ", b " + y + ")");

                for (String a : VALUES) {
                    for (String b : VALUES) {
                        BigDecimal m = getStored(x, a);
                        BigDecimal n = getStored(y, b);

                        s.execute("DELETE FROM m");

                        try (PreparedStatement p = admin.prepareStatement(
                                "INSERT INTO m VALUES (?, ?)")) {
                            p.setBigDecimal(1, m);
                            p.setBigDecimal(2, n);
                            p.executeUpdate();
                        }

                        if (!isOracle) {
                            m = removeFraction(x, m);
                            n = removeFraction(y, n);
                        }

                        String expected = n.signum() == 0 ? "22012"
                            : m.remainder(n).stripTrailingZeros()
                                .toPlainString();
                        String result   = getResult("SELECT MOD(a, b) FROM m");
                        String constant = getResult("SELECT MOD(CAST(" + a
                            + " AS " + x + "), CAST(" + b + " AS " + y
                            + ")) FROM (VALUES (1))");

                        if (!expected.equals(result)
                                || !expected.equals(constant)) {
                            errors.append(x).append(' ').append(a)
                            .append(" % ").append(y).append(' ').append(b)
                            .append(": ").append(result).append(", ")
                            .append(constant).append(", expected ")
                            .append(expected).append('\n');
                        }
                    }
                }
            }
        }

        assertEquals("", errors.toString());
    }

    private String getResult(String sql) {

        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();

            BigDecimal n = new BigDecimal(rs.getString(1));

            return n.signum() == 0 ? "0"
                                   : n.stripTrailingZeros().toPlainString();
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    public void testDefaultMode() throws Exception {
        open("LOCKS");
        checkAll(false);
    }

    public void testOracleMode() throws Exception {
        open("LOCKS");
        s.execute("SET DATABASE SQL SYNTAX ORA TRUE");
        checkAll(true);
    }

    /** The result has the type of the divisor or a type with a fraction. */
    public void testResultType() throws Exception {

        String[] sql = {
            "MOD(i, i)", "MOD(b, i)", "MOD(i, b)", "MOD(d, i)", "MOD(i, d)",
            "MOD(e, i)", "MOD(i, e)", "MOD(d, e)", "MOD(n, i)", "MOD(d, d)"
        };
        String[] types = {
            "INTEGER INTEGER BIGINT INTEGER DECIMAL INTEGER NUMERIC "
            + "NUMERIC INTEGER DECIMAL",
            "INTEGER INTEGER BIGINT DECIMAL DECIMAL DOUBLE DOUBLE "
            + "DOUBLE INTEGER DECIMAL"
        };

        open("LOCKS");
        s.execute("CREATE TABLE r(i INTEGER, b BIGINT, d DECIMAL(6,2), "
                  + "e DOUBLE, n DECIMAL(4))");

        for (int i = 0; i < types.length; i++) {
            if (i == 1) {
                s.execute("SET DATABASE SQL SYNTAX ORA TRUE");
            }

            StringBuilder b    = new StringBuilder();
            String        list = Arrays.toString(sql);

            try (ResultSet rs = s.executeQuery("SELECT "
                    + list.substring(1, list.length() - 1) + " FROM r")) {
                for (int j = 1; j <= sql.length; j++) {
                    b.append(rs.getMetaData().getColumnTypeName(j))
                    .append(' ');
                }
            }

            assertEquals(types[i], b.toString().trim());
        }
    }

    /** The result is stored, compared and used in calculations. */
    public void testStatements() throws Exception {

        open("LOCKS");
        s.execute("SET DATABASE SQL SYNTAX ORA TRUE");
        s.execute("CREATE TABLE z(id INTEGER, d NUMBER(8,2), "
                  + "g NUMBER(8,2) GENERATED ALWAYS AS (MOD(d, 2)), "
                  + "CHECK (MOD(d, 10) < 9.5))");
        s.execute("INSERT INTO z(id, d) VALUES (1, 5.75), (2, -5.75), "
                  + "(3, 4), (4, NULL)");
        assertEquals("1 1.75 2 -1.75 3 0.00 4 null",
                     get(s, "SELECT id, g FROM z ORDER BY id"));
        assertEquals("1 3", get(s, "SELECT id FROM z WHERE "
                                + "MOD(d, 2) IN (1.75, 0) ORDER BY id"));
        assertEquals("3.75", get(s, "SELECT MOD(d, 2) + 2 FROM z "
                                 + "WHERE id = 1"));

        try {
            s.execute("INSERT INTO z(id, d) VALUES (5, 19.75)");
            fail();
        } catch (SQLException e) {
            assertEquals(e.toString(), "23513", e.getSQLState());
        }

        // a parameter has the type of the other argument
        try (PreparedStatement p =
                admin.prepareStatement("SELECT MOD(?, d) FROM z "
                                       + "WHERE id = 1")) {
            p.setBigDecimal(1, new BigDecimal("7.25"));

            try (ResultSet rs = p.executeQuery()) {
                rs.next();
                assertEquals("1.50", rs.getString(1));
            }
        }
    }
}
