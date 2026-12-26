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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

@ForSubject(FunctionSQL.class)
public class WidthBucketTest extends TestCase {

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws SQLException {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:widthbucket",
                "SA", "");
        st = connection.createStatement();
    }

    protected void tearDown() throws SQLException {
        st.execute("SHUTDOWN");
    }

    private String getValue(String sql) {

        try (ResultSet rs = st.executeQuery(sql)) {
            rs.next();

            return rs.getString(1);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private static String getBucket(BigDecimal value, BigDecimal from,
                                    BigDecimal to, int count) {

        int order = from.compareTo(to);

        if (order == 0) {
            return "2201G";
        }

        if (value.compareTo(from) * order > 0) {
            return "0";
        }

        if (value.compareTo(to) * order <= 0) {
            return count == Integer.MAX_VALUE ? "22003"
                                              : String.valueOf(count + 1);
        }

        BigDecimal bucket = value.subtract(from).multiply(
            BigDecimal.valueOf(count)).divideToIntegralValue(
            to.subtract(from));

        return String.valueOf(bucket.intValueExact() + 1);
    }

    public void testExactNumbers() throws SQLException {

        String[][] types = {
            { "TINYINT", "-128", "-1", "0", "3", "127" },
            { "INT", "-2147483648", "-1", "0", "7", "2000000000",
              "2147483647" }, {
                "BIGINT", "-9223372036854775808", "-4294967296", "0", "3",
                "9223372036854775807"
            }, { "DECIMAL(4, 2)", "-99.99", "-0.01", "0.00", "50.05", "99.99" },
            { "DECIMAL(60, 40)", "-99999999999999999999.0",
              "0.0000000000000000000000000000000000000001",
              "0.0000000000000000000000000000000000000003", "0",
              "99999999999999999999" }
        };

        for (String[] type : types) {
            st.execute("CREATE TABLE t(v " + type[0] + ", a " + type[0]
                       + ", b " + type[0] + ")");
            st.execute("INSERT INTO t VALUES (NULL, NULL, NULL)");

            for (int i = 1; i < type.length; i++) {
                for (int j = 1; j < type.length; j++) {
                    for (int k = 1; k < type.length; k++) {
                        st.execute("UPDATE t SET v = " + type[i] + ", a = "
                                   + type[j] + ", b = " + type[k]);

                        for (int count : new int[]{ 1, 2, 7, 1000,
                                                    2147483647 }) {
                            String message = type[0] + ' ' + type[i] + ", "
                                             + type[j] + ", " + type[k] + ", "
                                             + count;

                            assertEquals(message,
                                         getBucket(new BigDecimal(type[i]),
                                                   new BigDecimal(type[j]),
                                                   new BigDecimal(type[k]),
                                                   count),
                                         getValue("SELECT WIDTH_BUCKET(v, a,"
                                                  + " b, " + count
                                                  + ") FROM t"));
                        }
                    }
                }
            }

            st.execute("DROP TABLE t");
        }
    }

    public void testOtherTypes() {

        String[][] tests = {
            { "5, 10, 110, 10", "0" }, { "23, 10, 110, 10", "2" },
            { "100, 10, 110, 10", "10" }, { "200, 10, 110, 10", "11" },
            { "1E0, 0E0, 3E0, 3", "2" }, { "1, 0, 3E0, 3", "2" },
            { "2.5E0, 3E0, 0E0, 3", "1" }, { "0.5E0, 3E0, 0E0, 3", "3" },
            { "3E0, 3E0, 0E0, 3", "1" }, { "0E0, 3E0, 0E0, 3", "4" },
            { "4E0, 3E0, 0E0, 3", "0" }, {
                "DATE '2020-05-05', DATE '2020-01-01', DATE '2021-01-01', 4",
                "2"
            }, {
                "DATE '2020-05-05', DATE '2021-01-01', DATE '2020-01-01', 4",
                "3"
            }, {
                "TIMESTAMP '2020-01-01 11:59:59.9',"
                + " TIMESTAMP '2020-01-01 00:00:00',"
                + " TIMESTAMP '2020-01-02 00:00:00', 2", "1"
            }, {
                "TIMESTAMP '2020-01-01 12:00:00',"
                + " TIMESTAMP '2020-01-01 00:00:00',"
                + " TIMESTAMP '2020-01-02 00:00:00', 2", "2"
            }, { "TIME '12:00:00', TIME '00:00:00', TIME '18:00:00', 3", "3" },
            { "1, 0, 5, 0", "2201G" }, { "1, 0, 5, -1", "2201G" },
            { "9, 0, 5, 0", "2201G" }, { "1, 5, 5, 3", "2201G" },
            { "1E0, 5E0, 5E0, 3", "2201G" }, { "CAST(NULL AS INT), 0, 3, 3",
                                               null },
            { "1, NULL, 3, 3", null }, { "1, 0, NULL, 3", null },
            { "1, 0, 3, NULL", null }, { "1, 0, 3, 3000000000", "1000000001" },
            { "1, 0, 3, CAST(3 AS SMALLINT)", "2" }, { "1, 0, 3, 2.5",
                                                       "42563" },
            { "'1', 0, 3, 3", "42562" }
        };

        for (String[] test : tests) {
            assertEquals(test[0], test[1],
                         getValue("SELECT WIDTH_BUCKET(" + test[0]
                                  + ") FROM (VALUES 1)"));
        }
    }
}
