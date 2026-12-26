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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The length of the text of the longest values of each type, which is the
 * length of the type they are converted to when they are used together with
 * strings.
 */
@ForSubject(Type.class)
public class DisplaySizeTest extends TestCase {

    // type, values
    private static final String[][] values = {
        { "TINYINT", "-128", "127" },
        { "SMALLINT", "-32768" },
        { "INT", "-2147483648" },
        { "BIGINT", "-9223372036854775808" },
        { "DECIMAL(5)", "-99999" },
        { "DECIMAL(5,2)", "-999.99", "0.05", "-0.05", "0" },
        { "DECIMAL(5,5)", "-0.99999", "0.00001", "-0.00001" },
        { "DECIMAL(1,1)", "-0.9" },
        { "NUMERIC(3,0)", "-999" },
        { "DECIMAL(40,20)", "-99999999999999999999.99999999999999999999" },
        { "DOUBLE", "-1.2345678901234567E-300", "-1.7976931348623157E308",
          "-2.2250738585072014E-308", "-1.2345678901234567E-5", "1E0" },
        { "REAL", "-1.2345678901234567E-300" },
        { "FLOAT", "-1.2345678901234567E-300" },
        { "BOOLEAN", "FALSE", "TRUE" },
        { "DATE", "DATE '2020-12-31'", "DATE '0001-01-01'" },
        { "TIME", "TIME '23:59:59'" },
        { "TIME(3)", "TIME '23:59:59.123'" },
        { "TIME(9)", "TIME '23:59:59.123456789'" },
        { "TIME WITH TIME ZONE", "TIME '23:59:59-12:30'" },
        { "TIME(9) WITH TIME ZONE", "TIME '23:59:59.123456789-12:30'" },
        { "TIMESTAMP", "TIMESTAMP '2020-12-31 23:59:59.123456'" },
        { "TIMESTAMP(0)", "TIMESTAMP '2020-12-31 23:59:59'" },
        { "TIMESTAMP(9)", "TIMESTAMP '2020-12-31 23:59:59.123456789'" },
        { "TIMESTAMP(1) WITH TIME ZONE",
          "TIMESTAMP '2020-12-31 23:59:59.1-12:30'" },
        { "TIMESTAMP(9) WITH TIME ZONE",
          "TIMESTAMP '2020-12-31 23:59:59.123456789-12:30'" },
        { "INTERVAL YEAR", "INTERVAL '-99' YEAR" },
        { "INTERVAL YEAR(9)", "INTERVAL '-999999999' YEAR(9)" },
        { "INTERVAL MONTH", "INTERVAL '-99' MONTH" },
        { "INTERVAL MONTH(9)", "INTERVAL '-999999999' MONTH(9)" },
        { "INTERVAL YEAR TO MONTH", "INTERVAL '-99-11' YEAR TO MONTH" },
        { "INTERVAL YEAR(5) TO MONTH",
          "INTERVAL '-99999-11' YEAR(5) TO MONTH" },
        { "INTERVAL DAY", "INTERVAL '-99' DAY" },
        { "INTERVAL DAY TO HOUR", "INTERVAL '-99 23' DAY TO HOUR" },
        { "INTERVAL DAY TO MINUTE", "INTERVAL '-99 23:59' DAY TO MINUTE" },
        { "INTERVAL DAY TO SECOND",
          "INTERVAL '-99 23:59:59.123456' DAY TO SECOND" },
        { "INTERVAL DAY(5) TO SECOND(9)",
          "INTERVAL '-99999 23:59:59.123456789' DAY(5) TO SECOND(9)" },
        { "INTERVAL HOUR", "INTERVAL '-99' HOUR" },
        { "INTERVAL HOUR TO MINUTE", "INTERVAL '-99:59' HOUR TO MINUTE" },
        { "INTERVAL HOUR TO SECOND",
          "INTERVAL '-99:59:59.123456' HOUR TO SECOND" },
        { "INTERVAL HOUR TO SECOND(0)",
          "INTERVAL '-99:59:59' HOUR TO SECOND(0)" },
        { "INTERVAL MINUTE", "INTERVAL '-99' MINUTE" },
        { "INTERVAL MINUTE TO SECOND",
          "INTERVAL '-99:59.123456' MINUTE TO SECOND" },
        { "INTERVAL SECOND", "INTERVAL '-99.123456' SECOND" },
        { "INTERVAL SECOND(5,9)", "INTERVAL '-99999.123456789' SECOND(5,9)" },
        { "INTERVAL SECOND(2,0)", "INTERVAL '-99' SECOND(2,0)" }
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

    private String get(String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(sql, rs.next());

            return rs.getString(1);
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }
    }

    /** each expression converts the value to a character string */
    public void testStrings() throws Exception {

        for (String[] list : values) {
            for (int i = 1; i < list.length; i++) {
                st.execute("CREATE TABLE t (v " + list[0] + ")");
                st.execute("INSERT INTO t VALUES (" + list[i] + ")");

                String text = get("SELECT CAST(v AS VARCHAR(200)) FROM t");

                try (ResultSet rs = st.executeQuery("SELECT v FROM t")) {
                    int size = rs.getMetaData().getColumnDisplaySize(1);

                    assertTrue(list[0] + " " + text + " " + size,
                               text.length() <= size);
                }

                String[][] expressions = {
                    { "v || 'y'", text + "y" },
                    { "'x' || v", "x" + text },
                    { "'x' || v || 'y'", "x" + text + "y" },
                    { "CONCAT(v, 'y')", text + "y" },
                    { "CONCAT('x', v)", "x" + text }
                };

                for (String[] item : expressions) {
                    assertEquals(list[0] + " " + item[0], item[1],
                                 get("SELECT " + item[0] + " FROM t"));

                    // the type of the result
                    st.execute("CREATE TABLE r AS (SELECT " + item[0]
                               + " r FROM t) WITH DATA");
                    assertEquals(list[0] + " " + item[0], item[1],
                                 get("SELECT r FROM r"));
                    st.execute("DROP TABLE r");
                }

                st.execute("DROP TABLE t");
            }
        }
    }

    /** a random value of each length of the digits and the exponent */
    public void testDoubles() throws Exception {

        java.util.Random random = new java.util.Random(5);

        st.execute("CREATE TABLE t (v DOUBLE)");
        st.execute("INSERT INTO t VALUES (0)");

        for (int i = 0; i < 2000; i++) {
            double d = Double.longBitsToDouble(random.nextLong());

            if (Double.isNaN(d) || Double.isInfinite(d)) {
                continue;
            }

            try (java.sql.PreparedStatement ps =
                    connection.prepareStatement("UPDATE t SET v = ?")) {
                ps.setDouble(1, d);
                ps.execute();
            }

            String text = get("SELECT 'x' || v FROM t").substring(1);

            assertEquals(d, Double.parseDouble(text));
        }
    }
}
