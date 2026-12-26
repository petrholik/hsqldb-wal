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
import java.sql.Types;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The results of the string functions longer than 32768, the default length of
 * a VARCHAR.
 */
@ForSubject(FunctionCustom.class)
public class StringFunctionLengthTest extends TestCase {

    // expression, length of the result; s has 40000 characters, v 5,
    // b has 40000 bytes, n = 40000, m = 2
    private static final String[][] functions = {
        { "REPLACE(s, 'b', 'bb')", "60000" },
        { "REPLACE(s, 'b')", "20000" },
        { "REPLACE(s, 'zz', 'bb')", "40000" },
        { "REPLACE(v, 'b', s)", "80003" },
        { "REPLACE(v, 'b', 'bb')", "7" },
        { "REPLACE(s, v, '')", "6670" },
        { "REGEXP_REPLACE(s, 'b', 'bb')", "60000" },
        { "REGEXP_REPLACE(s, 'b')", "20000" },
        { "REGEXP_REPLACE(s, 'b*', 'xyz')", "140003" },
        { "REGEXP_REPLACE(s, '(ab)', '$1$1$1')", "120000" },
        { "REGEXP_REPLACE(v, 'b', s)", "80003" },
        { "REGEXP_SUBSTR(s, '.*')", "40000" },
        { "REGEXP_SUBSTRING(s, '[ab]*')", "40000" },
        { "REGEXP_SUBSTRING_ARRAY(s, '.*')[1]", "40000" },
        { "ASCIISTR(s)", "40000" },
        { "ASCIISTR(REPLACE(s, 'b', U&'\\010d'))", "120000" },
        { "UNISTR(ASCIISTR(REPLACE(s, 'b', U&'\\010d')))", "40000" },
        { "REPEAT(s, 2)", "80000" },
        { "REPEAT(s, m)", "80000" },
        { "REPEAT('ab', 40000)", "80000" },
        { "REPEAT('ab', n)", "80000" },
        { "REPEAT('ab', 0)", "0" },
        { "REPEAT('', n)", "0" },
        { "REPEAT(b, 2)", "80000" },
        { "REPEAT(b, m)", "80000" },
        { "REPEAT(X'0102', 40000)", "80000" },
        { "REPEAT(X'0102', n)", "80000" },
        { "SPACE(40000)", "40000" },
        { "SPACE(n)", "40000" },
        { "LPAD('a', 40000)", "40000" },
        { "RPAD('a', 40000, 'xy')", "40000" },
        { "LPAD('a', n)", "40000" },
        { "RPAD('a', n, 'xy')", "40000" },
        { "RPAD(s, n + 5)", "40005" },
        { "UNHEX(REPEAT('ab', 40000))", "40000" },
        { "HEXTORAW(REPEAT('ab', n))", "40000" },
        { "HEX(REPEAT(X'01', 40000))", "80000" },
        { "HEX(b)", "80000" },
        { "RAWTOHEX(REPEAT(b, 2))", "160000" },
        { "TO_BASE64(REPEAT(X'01', 40000))", "53336" },
        { "FROM_BASE64(REPEAT('abcd', 20000))", "60000" },
        { "FROM_BASE64(TO_BASE64(b))", "40000" },
        { "IFNULL(REPEAT('a', n), 'x')", "40000" },
        { "COALESCE(REPEAT('a', n), 'x')", "40000" },
        { "CASE WHEN n > 0 THEN SPACE(n) ELSE 'x' END", "40000" },
        { "REPEAT('a', n) || 'b'", "40001" },
        { "CONCAT_WS(',', SPACE(n), SPACE(n))", "80001" },
        { "UPPER(REPEAT('ab', n))", "80000" },
        { "TRIM(RPAD('a', n, 'b'))", "40000" },
        { "SUBSTRING(REPLACE(s, 'b', 'bb') FROM 2)", "59999" },
        { "LEFT(REPLACE(s, 'b', 'bb'), 50000)", "50000" },
        { "INSERT(REPEAT('a', n), 1, 0, 'b')", "40001" },
        { "OVERLAY(s PLACING s FROM 40001)", "80000" },
        { "INSERT(s, 1, 0, s)", "80000" },
        { "REVERSE(REPEAT('ab', n))", "80000" },
        { "TRANSLATE(REPEAT('ab', n), 'a', 'c')", "80000" }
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

    private static int getLength(ResultSet rs) throws SQLException {

        int type = rs.getMetaData().getColumnType(1);

        assertTrue(rs.next());

        return type == Types.VARBINARY || type == Types.BLOB
               ? rs.getBytes(1).length
               : rs.getString(1).length();
    }

    private void check(String stringType, String binaryType) throws Exception {

        st.execute("CREATE TABLE t (s " + stringType + ", v VARCHAR(5), b "
                   + binaryType + ", n INT, m INT)");
        st.execute("INSERT INTO t VALUES (RPAD('ab', 40000, 'ab'), 'ababa',"
                   + " CAST(RPAD('01', 80000, '01') AS VARBINARY(40000)),"
                   + " 40000, 2)");

        for (String[] item : functions) {
            try {
                int length = Integer.parseInt(item[1]);

                assertEquals(item[0], length, getLength(st.executeQuery(
                    "SELECT " + item[0] + " FROM t")));

                // the length of the column
                st.execute("CREATE TABLE r AS (SELECT " + item[0]
                           + " c FROM t) WITH DATA");
                assertEquals(item[0], length, getLength(st.executeQuery(
                    "SELECT c FROM r")));
                st.execute("DROP TABLE r");
            } catch (SQLException e) {
                throw new SQLException(item[0] + " " + e.getMessage(),
                                       e.getSQLState(), e);
            }
        }
    }

    public void testVarchar() throws Exception {
        check("VARCHAR(40000)", "VARBINARY(40000)");
    }

    public void testChar() throws Exception {
        check("CHAR(40000)", "BINARY(40000)");
    }

    public void testLob() throws Exception {
        check("CLOB", "BLOB");
    }

    /** long values and lengths in parameters */
    public void testParameters() throws Exception {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < 20000; i++) {
            sb.append("ab");
        }

        String   s     = sb.toString();
        Object[][] calls = {
            { "REPLACE(?, 'b', 'bb')", s, 60000 },
            { "REPLACE('ababa', 'b', ?)", s, 80003 },
            { "REGEXP_REPLACE(?, 'b', 'bb')", s, 60000 },
            { "REGEXP_SUBSTR(?, '.*')", s, 40000 },
            { "ASCIISTR(?)", s, 40000 },
            { "UNISTR(?)", s, 40000 },
            { "REPEAT(?, 2)", s, 80000 },
            { "REPEAT('ab', ?)", 40000, 80000 },
            { "UNHEX(REPEAT('ab', ?))", 40000, 40000 },
            { "UNHEX(?)", s, 20000 },
            { "FROM_BASE64(?)", s, 30000 },
            { "SPACE(?)", 40000, 40000 },
            { "LPAD('a', ?)", 40000, 40000 },
            { "RPAD(?, 40001)", s, 40001 },
            { "LEFT(?, 39000)", s, 39000 },
            { "REVERSE(?)", s, 40000 },
            { "UPPER(?)", s, 40000 },
            { "TRIM(?)", s, 40000 },
            { "TRANSLATE(?, 'a', 'c')", s, 40000 },
            { "INSERT(?, 1, 0, 'b')", s, 40001 },
            { "OVERLAY(? PLACING 'b' FROM 1 FOR 0)", s, 40001 },
            { "SUBSTRING(? FROM 2)", s, 39999 }
        };

        st.execute("CREATE TABLE t (n INT)");
        st.execute("INSERT INTO t VALUES (1)");

        for (Object[] call : calls) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT " + call[0] + " FROM t")) {
                ps.setObject(1, call[1]);
                assertEquals((String) call[0], ((Integer) call[2]).intValue(),
                             getLength(ps.executeQuery()));
            } catch (SQLException e) {
                throw new SQLException(call[0] + " " + e.getMessage(),
                                       e.getSQLState(), e);
            }
        }
    }

    /** the length of short results is still the default length */
    public void testShortResults() throws Exception {

        String[][] results = {
            { "REPLACE(v, 'b', 'bb')", "32768" },
            { "REGEXP_REPLACE(v, 'b', 'bb')", "32768" },
            { "REGEXP_SUBSTR(v, 'b')", "32768" },
            { "ASCIISTR(v)", "32768" },
            { "REPEAT(v, 5)", "32768" },
            { "REPEAT(v, 10000)", "50000" },
            { "REPEAT(X'01', 5)", "32768" },
            { "SPACE(5)", "32768" },
            { "SPACE(-5)", "32768" },
            { "SPACE(NULL)", "32768" },
            { "LPAD(v, 100)", "100" }
        };

        st.execute("CREATE TABLE t (v VARCHAR(5))");

        for (String[] item : results) {
            try (ResultSet rs = st.executeQuery("SELECT " + item[0]
                    + " FROM t")) {
                assertEquals(item[0], Integer.parseInt(item[1]),
                             rs.getMetaData().getPrecision(1));
            }
        }
    }

    /** a longer value is still refused by a column */
    public void testColumns() throws Exception {

        st.execute("CREATE TABLE t (n INT, v VARCHAR(40000),"
                   + " g VARCHAR(40000) GENERATED ALWAYS AS (REPEAT('a', n)))");
        st.execute("INSERT INTO t (n, v) VALUES (40000, SPACE(40000))");

        for (String values : new String[] { "(40001, '')",
                                            "(1, SPACE(40000) || 'x')",
                                            "(1, REPEAT('a', 40001))" }) {
            try {
                st.execute("INSERT INTO t (n, v) VALUES " + values);
                fail(values);
            } catch (SQLException e) {
                assertEquals(values, "22001", e.getSQLState());
            }
        }

        st.execute("CREATE VIEW w AS SELECT REPLACE(g, 'a', 'bb') c FROM t");
        assertEquals(80000, getLength(st.executeQuery("SELECT c FROM w")));
        assertEquals(80000, getLength(st.executeQuery(
            "SELECT * FROM (SELECT c FROM w UNION SELECT 'x' FROM t)"
            + " ORDER BY LENGTH(c) DESC")));
    }
}
