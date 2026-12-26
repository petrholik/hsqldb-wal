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

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The index of an array element, which can be any number.
 */
@ForSubject(ExpressionAccessor.class)
public class ArrayIndexTest extends TestCase {

    // a part of the first ones is 1, 2 or 3
    private static final String[] outside = {
        "4294967297", "4294967298", "4294967299", "-4294967295",
        "-9223372036854775807", "9223372036854775807", "2147483648",
        "-2147483648", "-1", "0", "4", "0.9", "-0.5"
    };
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, a INT ARRAY[3], "
                   + "n DECIMAL(20,1), e DOUBLE)");
        st.execute("INSERT INTO t VALUES (1, ARRAY[10, 20, 30], 2, 2)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    public void testRead() throws Exception {

        for (String index : new String[] { "1", "2", "3", "2.9", "3.0E0" }) {
            String result = (int) Double.parseDouble(index) * 10 + "";

            assertEquals(index, result, get("SELECT a[" + index + "] FROM t"));
            assertEquals(index, result,
                         get("VALUES (ARRAY[10, 20, 30][" + index + "])"));
            st.execute("UPDATE t SET n = " + index + ", e = " + index);
            assertEquals(index, result, get("SELECT a[n] FROM t"));
            assertEquals(index, result, get("SELECT a[e] FROM t"));
        }

        for (String index : outside) {
            assertError("2202E", "SELECT a[" + index + "] FROM t");
            assertError("2202E",
                        "VALUES (ARRAY[10, 20, 30][" + index + "])");
            st.execute("UPDATE t SET n = " + index + ", e = " + index);
            assertError("2202E", "SELECT a[n] FROM t");

            // the largest numbers are no BIGINT when rounded to a DOUBLE
            assertError(index.contains("9223372036854775807") ? "22003"
                                                              : "2202E",
                        "SELECT a[e] FROM t");
        }

        assertError("22003", "SELECT a[18446744073709551617] FROM t");
        assertError("22003", "SELECT a[1E300] FROM t");
        assertNull(get("SELECT a[CAST(NULL AS INT)] FROM t"));
        assertNull(get("SELECT a[NULL] FROM t"));
        assertNull(get("SELECT CAST(NULL AS INT ARRAY)[4294967297] FROM t"));
    }

    public void testParameter() throws Exception {

        PreparedStatement ps =
            connection.prepareStatement("SELECT a[?] FROM t");

        ps.setInt(1, 2);

        ResultSet rs = ps.executeQuery();

        rs.next();
        assertEquals(20, rs.getInt(1));
        ps.setInt(1, 4);

        try {
            rs = ps.executeQuery();

            rs.next();
            rs.getInt(1);
            fail();
        } catch (SQLException e) {
            assertEquals("2202E", e.getSQLState());
        }

        try {
            ps.setLong(1, 4294967298L);
            fail();
        } catch (SQLException e) {
            assertEquals("22003", e.getSQLState());
        }
    }

    public void testUpdate() throws Exception {

        for (String index : outside) {
            assertUpdateError("2202E", "UPDATE t SET a[" + index + "] = 5");
        }

        assertUpdateError("22003",
                          "UPDATE t SET a[18446744073709551617] = 5");
        assertUpdateError("2202E", "UPDATE t SET a[NULL] = 5");
        assertUpdateError("42563", "UPDATE t SET a['1'] = 5");
        st.execute("UPDATE t SET a[2.5] = 5, n = 3");
        assertEquals("[10,5,30]", get("SELECT a FROM t").substring(5));
        st.execute("UPDATE t SET a[n] = 6");
        assertEquals("[10,5,6]", get("SELECT a FROM t").substring(5));

        // the array has less elements than its type allows
        st.execute("UPDATE t SET a = ARRAY[1]");
        assertUpdateError("2202E", "UPDATE t SET a[4] = 5");
        st.execute("UPDATE t SET a[3] = 5");
        assertEquals("[1,NULL,5]",
                     get("SELECT a FROM t").substring(5)
                         .toUpperCase(java.util.Locale.ENGLISH));
    }

    public void testRoutine() throws Exception {

        st.execute("CREATE FUNCTION f(i BIGINT) RETURNS INT BEGIN ATOMIC "
                   + "DECLARE x INT ARRAY; SET x = ARRAY[1, 2, 3]; "
                   + "SET x[i] = 7; RETURN x[i]; END");
        assertEquals("7", get("VALUES (f(3))"));
        assertError("2202E", "VALUES (f(4294967297))");
        assertError("2202E", "VALUES (f(0))");
    }

    public void testTypes() throws Exception {

        for (String index : new String[] {
            "'1'", "'a'", "DATE '2020-01-01'", "TRUE", "X'01'",
            "INTERVAL '1' DAY", "ARRAY[1]"
        }) {
            assertError("42563", "SELECT a[" + index + "] FROM t");
        }
    }

    public void testTrimArray() throws Exception {

        String[] results = { "[10,20,30]", "[10,20]", "[10]", "[]" };

        for (int i = 0; i < results.length; i++) {
            assertEquals(results[i],
                         get("SELECT TRIM_ARRAY(a, " + i
                             + ") FROM t").substring(5));
            st.execute("UPDATE t SET n = " + i);
            assertEquals(results[i],
                         get("SELECT TRIM_ARRAY(a, CAST(n AS BIGINT)) FROM t")
                             .substring(5));
        }

        for (String count : outside) {
            if (count.equals("0") || count.contains(".")) {
                continue;
            }

            assertError("2202E", "SELECT TRIM_ARRAY(a, " + count
                        + ") FROM t");
        }

        assertNull(get("SELECT TRIM_ARRAY(a, NULL) FROM t"));
        assertNull(get("SELECT TRIM_ARRAY(CAST(NULL AS INT ARRAY), 5) "
                       + "FROM t"));
    }

    private String get(String sql) throws SQLException {

        ResultSet rs = st.executeQuery(sql);

        assertTrue(rs.next());

        return rs.getString(1);
    }

    private void assertError(String state, String sql) throws SQLException {

        try {
            fail(sql + ": " + get(sql));
        } catch (SQLException e) {
            assertEquals(sql, state, e.getSQLState());
        }
    }

    private void assertUpdateError(String state,
                                   String sql) throws SQLException {

        try {
            st.executeUpdate(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql, state, e.getSQLState());
        }
    }
}
