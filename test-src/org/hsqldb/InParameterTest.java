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
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.UUID;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Parameters in the list of an IN predicate find the same rows as with the
 * equality operator, also when the value does not fit in the column.
 */
@ForSubject(Expression.class)
public class InParameterTest extends TestCase {

    private static final String[] predicates = {
        "%s IN (?)", "%s IN (?, ?)", "%s IN (?, NULL)", "? IN (%s)",
        "? IN (%s, NULL)", "(%s, 1) IN ((?, 1))", "NOT %s NOT IN (?)"
    };
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    private int count(String sql, Object value) throws SQLException {

        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            int count = ps.getParameterMetaData().getParameterCount();

            for (int i = 1; i <= count; i++) {
                ps.setObject(i, value);
            }

            try (ResultSet rs = ps.executeQuery()) {
                rs.next();

                return rs.getInt(1);
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }
    }

    /**
     * Each value is searched with all predicates, with and without an index.
     */
    private void check(String type, Object[] values,
                       int[] counts) throws SQLException {

        for (int i = 0; i < 2; i++) {
            if (i == 1) {
                st.execute("CREATE INDEX ic ON t (c)");
            }

            for (int j = 0; j < values.length; j++) {
                String message = type + " " + values[j] + " index " + i + " ";
                String select  = "SELECT COUNT(*) FROM t WHERE ";

                assertEquals(message + "=", counts[j],
                             count(select + "c = ?", values[j]));

                for (String predicate : predicates) {
                    String sql = select + predicate.replace("%s", "c");

                    assertEquals(message + sql, counts[j],
                                 count(sql, values[j]));
                }

                // rows found by NOT IN
                String sql = "SELECT COUNT(*) FROM t WHERE c NOT IN (?, ?)";

                assertEquals(message + sql, 2 - counts[j],
                             count(sql, values[j]));
            }
        }
    }

    private void createTable(String type, String first,
                             String second) throws SQLException {
        st.execute("DROP TABLE t IF EXISTS");
        st.execute("CREATE TABLE t (c " + type + ")");
        st.execute("INSERT INTO t VALUES (" + first + "), (" + second
                   + "), (NULL)");
    }

    public void testBinary() throws Exception {

        createTable("VARBINARY(2)", "X'0102'", "X'01'");
        check("VARBINARY(2)", new Object[] {
            new byte[] { 1, 2 }, new byte[] { 1 }, new byte[] { 1, 2, 3 },
            new byte[] { 1, 2, 0, 0 }, new byte[] { 1, 0 }, new byte[0],
            new byte[40000], new UUID(1, 1)
        }, new int[] {
            1, 1, 0, 0, 0, 0, 0, 0
        });
        createTable("VARBINARY(50000)", "X'0102'",
                    "CAST(REPEAT(X'01', 40000) AS VARBINARY(50000))");

        byte[] bytes = new byte[40000];

        java.util.Arrays.fill(bytes, (byte) 1);
        check("VARBINARY(50000)", new Object[] {
            bytes, new byte[60000], new byte[] { 1, 2 }
        }, new int[] {
            1, 0, 1
        });
        createTable("BINARY(3)", "X'0102'", "X'01'");
        check("BINARY(3)", new Object[] {
            new byte[] { 1, 2 }, new byte[] { 1 }, new byte[] { 1, 2, 3 },
            new byte[] { 1, 2, 0 }, new byte[0]
        }, new int[] {
            1, 1, 0, 1, 0
        });
    }

    public void testDecimal() throws Exception {

        createTable("DECIMAL(4,2)", "1.50", "-99.99");
        check("DECIMAL(4,2)", new Object[] {
            new BigDecimal("1.5"), new BigDecimal("1.500"),
            new BigDecimal("-99.99"), new BigDecimal("99.99"),
            new BigDecimal("100"), new BigDecimal("12345.5"),
            new BigDecimal("1E+30"), 1.5, 1, 5000000000L, 1e10
        }, new int[] {
            1, 1, 1, 0, 0, 0, 0, 1, 0, 0, 0
        });
        createTable("NUMERIC(3)", "150", "-999");
        check("NUMERIC(3)", new Object[] {
            new BigDecimal("150"), new BigDecimal("150.00"), -999, 1000,
            Integer.MAX_VALUE, Long.MIN_VALUE
        }, new int[] {
            1, 1, 1, 0, 0, 0
        });
    }

    public void testStrings() throws Exception {

        StringBuilder sb = new StringBuilder("ab");

        for (int i = 0; i < 40000; i++) {
            sb.append('c');
        }

        for (String type : new String[] { "VARCHAR(4)", "CHAR(4)" }) {
            createTable(type, "'ab'", "'abcd'");
            check(type, new Object[] {
                "ab", "ab ", "ab         ", "abcd", "abcde", "", "AB",
                sb.toString()
            }, new int[] {
                1, 1, 1, 1, 0, 0, 0, 0
            });
        }
    }

    public void testOtherTypes() throws Exception {

        createTable("SMALLINT", "15", "-1");
        check("SMALLINT", new Object[] { 15, 15L, -1, 40000, 15.0, "15" },
              new int[] { 1, 1, 1, 0, 1, 1 });
        createTable("DOUBLE", "1.5E0", "1E300");
        check("DOUBLE", new Object[] { 1.5, 1e300, 1,
                                       new BigDecimal("1.5") },
              new int[] { 1, 1, 0, 1 });
        createTable("DATE", "DATE '2020-01-01'", "DATE '1999-12-31'");
        check("DATE", new Object[] { Date.valueOf("2020-01-01"),
                                     "1999-12-31",
                                     Date.valueOf("2020-01-02") },
              new int[] { 1, 1, 0 });
        createTable("TIMESTAMP(0)", "TIMESTAMP '2020-01-01 10:00:00'",
                    "TIMESTAMP '1999-12-31 00:00:00'");
        check("TIMESTAMP(0)", new Object[] {
            Timestamp.valueOf("2020-01-01 10:00:00"), "1999-12-31 00:00:00",
            Timestamp.valueOf("2020-01-01 10:00:01")
        }, new int[] {
            1, 1, 0
        });
        createTable("UUID", "'00000000-0000-0001-0000-000000000001'",
                    "'00000000-0000-0002-0000-000000000001'");
        check("UUID", new Object[] { new UUID(1, 1), new UUID(2, 1),
                                     new UUID(3, 1) },
              new int[] { 1, 1, 0 });
    }

    /** constants and columns together with parameters */
    public void testMixedLists() throws Exception {

        createTable("DECIMAL(4,2)", "1.50", "-99.99");

        for (String list : new String[] { "?, 1.5", "1.5, ?", "?, ?, c",
                                          "1.5, 1234567.891, ?" }) {
            String sql = "SELECT COUNT(*) FROM t WHERE c IN (" + list + ")";
            int    all = list.endsWith("c")
                         ? 2
                         : 1;

            assertEquals(sql, all, count(sql, new BigDecimal("12345.5")));
            assertEquals(sql, 2, count(sql, new BigDecimal("-99.99")));
        }

        createTable("VARBINARY(2)", "X'0102'", "X'01'");

        for (String list : new String[] { "?, X'0102'", "X'0102', ?",
                                          "X'0102', X'01020304', ?" }) {
            String sql = "SELECT COUNT(*) FROM t WHERE c IN (" + list + ")";

            assertEquals(sql, 1, count(sql, new byte[] { 1, 2, 3, 4, 5 }));
            assertEquals(sql, 2, count(sql, new byte[] { 1 }));
        }
    }
}
