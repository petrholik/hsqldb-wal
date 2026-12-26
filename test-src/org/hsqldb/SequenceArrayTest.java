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
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * SEQUENCE_ARRAY with arguments of different types.
 */
public class SequenceArrayTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:sequencearray", "SA",
                                        "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                if (sb.length() > 0) {
                    sb.append(',');
                }

                sb.append(rs.getString(1));
            }
        }

        return sb.toString();
    }

    private String values(String arguments) throws SQLException {
        return query("SELECT * FROM UNNEST(SEQUENCE_ARRAY(" + arguments
                     + "))");
    }

    private void checkError(String state, String arguments) {

        try {
            fail(arguments + ' ' + values(arguments));
        } catch (SQLException e) {
            assertEquals(arguments + ' ' + e, state, e.getSQLState());
        }
    }

    public void testValues() throws SQLException {

        String[][] rows = {
            { "1, 3, 1", "1,2,3" }, { "3, 1, -1", "3,2,1" },
            { "1, 1, 1", "1" }, { "1, 3, 5", "1" }, { "1, 3, 0", "1" },
            { "1, 3, -1", "1" }, { "3, 1, 1", "3" }, { "-1, 1, 1", "-1,0,1" },
            { "1, 3, 0.5", "1.0,1.5,2.0,2.5,3.0" },
            { "1.5, 3, 0.5", "1.5,2.0,2.5,3.0" },
            { "1, 2.5, 1", "1.0,2.0" }, { "1.5, 4, 1", "1.5,2.5,3.5" },
            { "1.25, 2, 0.5", "1.25,1.75" }, { "2, 1, -0.5", "2.0,1.5,1.0" },
            { "1, 2, 5E-1", "1.0E0,1.5E0,2.0E0" },
            { "1E0, 2, 0.5", "1.0E0,1.5E0,2.0E0" },
            { "1, 2E0, 0.5", "1.0E0,1.5E0,2.0E0" },

            // values of a greater type
            { "1, 5000000000, 2000000000", "1,2000000001,4000000001" },
            { "1, 5, 5000000000", "1" },
            { "5000000000, 1, -2000000000",
              "5000000000,3000000000,1000000000" },
            { "1, 20000000000000000000, 9000000000000000000",
              "1,9000000000000000001,18000000000000000001" },

            // the end of a type
            { "2147483645, 2147483647, 1", "2147483645,2147483646,2147483647" },
            { "2147483645, 2147483647, 2", "2147483645,2147483647" },
            { "-2147483647, -2147483648, -1", "-2147483647,-2147483648" },
            { "9223372036854775806, 9223372036854775807, 1",
              "9223372036854775806,9223372036854775807" },
            { "CAST(126 AS TINYINT), CAST(127 AS TINYINT), CAST(1 AS TINYINT)",
              "126,127" },
            { "CAST(32766 AS SMALLINT), CAST(32767 AS SMALLINT), 1",
              "32766,32767" },
            { "9.8, 9.9, 0.1", "9.8,9.9" },
            { "CAST(98 AS DECIMAL(2)), CAST(99 AS DECIMAL(2)), CAST(1 AS"
              + " DECIMAL(2))", "98,99" },

            // dates
            { "DATE '2020-02-28', DATE '2020-03-01', INTERVAL '1' DAY",
              "2020-02-28,2020-02-29,2020-03-01" },
            { "DATE '2020-01-03', DATE '2020-01-01', INTERVAL '-1' DAY",
              "2020-01-03,2020-01-02,2020-01-01" },
            { "DATE '2020-01-15', DATE '2020-04-14', INTERVAL '1' MONTH",
              "2020-01-15,2020-02-15,2020-03-15" },
            { "DATE '2020-01-01', DATE '2022-01-01', INTERVAL '1' YEAR",
              "2020-01-01,2021-01-01,2022-01-01" },
            { "DATE '9999-12-30', DATE '9999-12-31', INTERVAL '1' DAY",
              "9999-12-30,9999-12-31" },
            { "TIMESTAMP '2020-01-01 00:00:00', TIMESTAMP '2020-01-01"
              + " 00:00:01', INTERVAL '0.5' SECOND(1,1)",
              "2020-01-01 00:00:00.0,2020-01-01 00:00:00.5,2020-01-01"
              + " 00:00:01.0" },
            { "TIMESTAMP '2020-01-01 00:00:00', TIMESTAMP '2020-01-01"
              + " 00:00:01.25', INTERVAL '1' SECOND",
              "2020-01-01 00:00:00.00,2020-01-01 00:00:01.00" },
            { "TIMESTAMP '2020-01-01 22:00:00', TIMESTAMP '2020-01-02"
              + " 01:00:00', INTERVAL '1:30' HOUR TO MINUTE",
              "2020-01-01 22:00:00,2020-01-01 23:30:00,2020-01-02 01:00:00" },
            { "TIMESTAMP '2020-01-01 10:00:00+1:00', TIMESTAMP '2020-01-01"
              + " 10:00:00+0:00', INTERVAL '30' MINUTE",
              "2020-01-01 10:00:00+1:00,2020-01-01 10:30:00+1:00,2020-01-01"
              + " 11:00:00+1:00" },
            { "TIME '21:00:00', TIME '23:30:00', INTERVAL '1' HOUR",
              "21:00:00,22:00:00,23:00:00" },
            { "TIME '01:00:00', TIME '00:00:00', INTERVAL '-1' HOUR",
              "1:00:00,0:00:00" },

            // intervals
            { "INTERVAL '1' DAY, INTERVAL '3' DAY, INTERVAL '1' DAY", "1,2,3" },
            { "INTERVAL '1' DAY, INTERVAL '2' DAY, INTERVAL '12' HOUR",
              "1 00,1 12,2 00" },
            { "INTERVAL '1' HOUR, INTERVAL '2' DAY, INTERVAL '1' DAY",
              "0 01,1 01" },
            { "INTERVAL '10' MONTH, INTERVAL '1' YEAR, INTERVAL '1' MONTH",
              "0-10,0-11,1-00" },
            { "INTERVAL '98' DAY, INTERVAL '99' DAY, INTERVAL '1' DAY",
              "98,99" },

            // nulls
            { "NULL, 3, 1", "" }, { "1, NULL, 1", "" }, { "1, 3, NULL", "" },
            { "NULL, NULL, NULL", "" },
            { "CAST(NULL AS DATE), DATE '2020-01-01', INTERVAL '1' DAY", "" },
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1], values(row[0]));
        }
    }

    /** the elements have the type that is in the metadata */
    public void testTypes() throws SQLException {

        String[] types = {
            "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "DECIMAL(10,2)",
            "NUMERIC(5)", "DOUBLE"
        };

        for (String a : types) {
            for (String b : types) {
                for (String step : types) {
                    String sql = "SELECT * FROM UNNEST(SEQUENCE_ARRAY(CAST(1"
                                 + " AS " + a + "), CAST(5 AS " + b
                                 + "), CAST(2 AS " + step + ")))";

                    try (ResultSet rs = s.executeQuery(sql)) {
                        String name = rs.getMetaData().getColumnClassName(1);

                        for (int i = 1; i <= 5; i += 2) {
                            assertTrue(sql, rs.next());
                            assertEquals(sql, i, rs.getInt(1));
                            assertEquals(sql, name,
                                         rs.getObject(1).getClass().getName());
                        }

                        assertFalse(sql, rs.next());
                    }
                }
            }
        }

        s.execute("CREATE TABLE t AS (SELECT * FROM UNNEST(SEQUENCE_ARRAY(1.25,"
                  + " 3, 1))) WITH DATA");
        assertEquals("1.25,2.25", query("SELECT * FROM t"));
    }

    public void testErrors() throws SQLException {

        for (String value : new String[] {
            "'a'", "TRUE", "X'01'", "B'1'", "INTERVAL '1' DAY",
            "DATE '2020-01-01'", "ARRAY[1]"
        }) {
            checkError("42563", "1, 3, " + value);
            checkError("42563", "1, " + value + ", 1");
        }

        checkError("42563", "'a', 'c', 'b'");
        checkError("42563", "TRUE, FALSE, TRUE");
        checkError("42563", "X'01', X'03', X'01'");
        checkError("42563", "ARRAY[1], ARRAY[2], ARRAY[1]");

        String date = "DATE '2020-01-01', ";

        checkError("42563", date + date + "1");
        checkError("42563", date + date + "NULL");
        checkError("42562", date + "1, 1");
        checkError("42562",
                   date + "TIMESTAMP '2020-01-01 00:00:00', INTERVAL '1' DAY");
        checkError("42562",
                   "TIME '10:00:00', TIME '11:00:00', INTERVAL '1' MONTH");
        checkError("42562",
                   "INTERVAL '1' DAY, INTERVAL '3' MONTH, INTERVAL '1' DAY");
        checkError("42562",
                   "INTERVAL '1' DAY, INTERVAL '3' DAY, INTERVAL '1' MONTH");
        checkError("42563", "INTERVAL '1' DAY, INTERVAL '3' DAY, 1");
    }

    public void testColumnsAndParameters() throws SQLException {

        s.execute("CREATE TABLE t(id INT, a INT, b DECIMAL(5,1), c SMALLINT)");
        s.execute("INSERT INTO t VALUES (1, 1, 2.5, 1), (2, 3, 0.5, -1), (3,"
                  + " NULL, 1, 1)");
        assertEquals("ARRAY[1.0,2.0],ARRAY[3.0,2.0,1.0],null",
                     query("SELECT SEQUENCE_ARRAY(a, b, c) FROM t ORDER BY"
                           + " id"));
        s.execute("CREATE VIEW v AS SELECT id, x FROM t, UNNEST("
                  + "SEQUENCE_ARRAY(a, b, 0.5)) AS u(x)");
        assertEquals("1.0,1.5,2.0,2.5",
                     query("SELECT x FROM v WHERE id = 1 ORDER BY x"));

        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM UNNEST(SEQUENCE_ARRAY(CAST(? AS DECIMAL(5,2)),"
                + " ?, ?))")) {
            ps.setBigDecimal(1, new BigDecimal("1.25"));
            ps.setInt(2, 2);
            ps.setBigDecimal(3, new BigDecimal("0.5"));

            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals("1.25", rs.getString(1));
                rs.next();
                assertEquals("1.75", rs.getString(1));
                assertFalse(rs.next());
            }
        }
    }
}
