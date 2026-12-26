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
 * Functions that convert strings with arguments of all types.
 */
@ForSubject(FunctionCustom.class)
public class StringFunctionArgumentTest extends TestCase {

    /** types that are neither character nor binary strings nor numbers */
    private static final String[] others = {
        "TRUE", "DATE '2020-01-01'", "TIME '10:00:00'",
        "TIMESTAMP '2020-01-01 00:00:00'", "INTERVAL '1' DAY",
        "INTERVAL '1' YEAR", "ARRAY[1, 2]", "ARRAY['a']"
    };
    private static final String[] numbers = { "12", "1.5", "1.5E0" };
    private static final String[] binaries = {
        "X'0102'", "CAST(X'0102' AS BLOB)", "B'0101'",
        "CAST(X'0102' AS BINARY(16))", "UUID()"
    };
    private static final String[] strings = {
        "'0102'", "CAST('0102' AS CLOB)", "CAST('0102' AS VARCHAR(9))"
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

    private String get(String expression) throws SQLException {

        try (ResultSet rs = st.executeQuery(
                expression.startsWith("SELECT")
                ? expression
                : "VALUES (" + expression + ")")) {
            assertTrue(rs.next());

            return rs.getString(1);
        } catch (SQLException e) {
            throw new SQLException(expression + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }
    }

    private void assertError(String state, String expression) {

        try {
            fail(expression + ": " + get(expression));
        } catch (SQLException e) {
            assertEquals(e.getMessage(), state, e.getSQLState());
        }
    }

    private void assertRefused(String template, String[]... lists) {

        for (String[] list : lists) {
            for (String item : list) {
                assertError("42561", template.replace("#", item));
            }
        }
    }

    /** the value as a column of a table with the type */
    private void check(String expected, String template, String value,
                       String... types) throws SQLException {

        for (String type : types) {
            String cast = "CAST(" + value + " AS " + type + ")";

            assertEquals(template + type, expected,
                         get(template.replace("#", cast)));
            st.execute("CREATE TABLE t (v " + type + ")");
            st.execute("INSERT INTO t VALUES (" + value + "), (NULL)");

            String e = template.replace("#", "v");

            assertEquals(template + type, expected,
                         get("SELECT " + e + " FROM t WHERE v IS NOT NULL"));
            assertNull(template + type,
                       get("SELECT " + e + " FROM t WHERE v IS NULL"));

            // the type of the result is long enough
            st.execute("CREATE TABLE r AS (SELECT " + e
                       + " v FROM t) WITH DATA");
            assertEquals(template + type, expected,
                         get("SELECT v FROM r WHERE v IS NOT NULL"));
            st.execute("DROP TABLE t");
            st.execute("DROP TABLE r");
        }
    }

    public void testHex() throws Exception {

        for (String f : new String[] { "HEX(#)", "RAWTOHEX(#)" }) {
            check("0102ff", f, "X'0102ff'", "VARBINARY(3)",
                  "VARBINARY(2147483647)", "BINARY(3)", "BLOB", "BLOB(3)",
                  "BLOB(2G)");
            check("", f, "X''", "VARBINARY(3)", "BLOB");
            check("a0", f, "B'101'", "BIT(3)", "BIT VARYING(9)");
            check("ffa0", f, "B'11111111101'", "BIT(11)", "BIT VARYING(20)");
            check("00abcdef123400000000ffffffffffff", f,
                  "'00abcdef-1234-0000-0000-ffffffffffff'", "UUID");
            assertRefused(f, others);
        }

        assertRefused("RAWTOHEX(#)", numbers, strings);
        check("6162ff", "HEX(#)", "'ab\u00ff'", "VARCHAR(3)", "CHAR(3)",
              "CLOB", "CLOB(3)", "VARCHAR(2147483647)");
        check("ff", "HEX(#)", "255", "SMALLINT", "INT", "BIGINT",
              "DECIMAL(20,2)", "DOUBLE");
        check("ffffffffffffffff", "HEX(#)", "-1", "TINYINT", "SMALLINT",
              "INT", "BIGINT", "NUMERIC(3)", "DOUBLE");
        assertEquals("1", get("HEX(1.9)"));
        assertEquals("7fffffffffffffff", get("HEX(9223372036854775807)"));
        assertEquals("8000000000000000", get("HEX(-9223372036854775808)"));
        assertError("22003", "HEX(9223372036854775808)");
        assertError("22003", "HEX(1E30)");

        for (String f : new String[] { "UNHEX(#)", "HEXTORAW(#)" }) {
            check("0102ff", f, "'0102fF'", "VARCHAR(6)", "CHAR(6)", "CLOB",
                  "VARCHAR(2147483647)");
            check("", f, "''", "VARCHAR(6)", "CLOB");
            assertError("22018", f.replace("#", "'0'"));
            assertError("22018", f.replace("#", "'0g'"));
            assertRefused(f, others, numbers, binaries);
        }
    }

    public void testBase64() throws Exception {

        String[][] values = {
            { "", "" }, { "00", "AA==" }, { "ffff", "//8=" },
            { "0102ff", "AQL/" }, { "0102ff00", "AQL/AA==" }
        };

        for (String[] value : values) {
            check(value[1], "TO_BASE64(#)", "X'" + value[0] + "'",
                  "VARBINARY(4)", "VARBINARY(2147483647)", "BLOB",
                  "BLOB(2G)");
            check(value[0], "FROM_BASE64(#)", "'" + value[1] + "'",
                  "VARCHAR(8)", "CHAR(8)", "CLOB", "VARCHAR(2147483647)");
            check(value[0], "FROM_BASE64(#)", "'"
                  + value[1].replace("=", "") + "'", "VARCHAR(8)", "CLOB");
        }

        assertEquals("oA==", get("TO_BASE64(B'101')"));
        assertEquals("AKvN7wAAAAAAAAAAAAAAAA==", get("TO_BASE64(CAST('"
                + "00abcdef-0000-0000-0000-000000000000' AS UUID))"));

        for (String s : new String[] { "%", "A", "A A=", "AA=A", "AAAA=",
                                       "=", "A\u010dAA" }) {
            assertError("22018", "FROM_BASE64('" + s + "')");
            assertError("22018", "FROM_BASE64(CAST('" + s + "' AS CLOB))");
        }

        assertRefused("FROM_BASE64(#)", others, numbers, binaries);
        assertRefused("TO_BASE64(#)", others, numbers, strings);
    }

    public void testSound() throws Exception {

        check("W252", "SOUNDEX(#)", "'Washington'", "VARCHAR(10)",
              "CHAR(20)", "CLOB");
        check("0000", "SOUNDEX(#)", "''", "VARCHAR(10)", "CHAR(20)", "CLOB");
        assertRefused("SOUNDEX(#)", others, numbers, binaries);

        for (String other : new String[] { "'Wasington'",
                                           "CAST('Wasington' AS CLOB)" }) {
            check("4", "DIFFERENCE(#, " + other + ")", "'Washington'",
                  "VARCHAR(10)", "CHAR(20)", "CLOB");
            check("4", "DIFFERENCE(" + other + ", #)", "'Washington'",
                  "VARCHAR(10)", "CHAR(20)", "CLOB");
        }

        assertRefused("DIFFERENCE(#, 'a')", others, numbers, binaries);
        assertRefused("DIFFERENCE('a', #)", others, numbers, binaries);
        assertNull(get("DIFFERENCE(NULL, 'a')"));
        assertNull(get("DIFFERENCE('a', NULL)"));
    }

    public void testUnicode() throws Exception {

        check("\u010dau\\", "UNISTR(#)", "'\\010Dau\\\\'", "VARCHAR(9)",
              "CLOB");
        check("\\010Dau\\005C", "ASCIISTR(#)", "'\u010dau\\'",
              "VARCHAR(4)", "CHAR(4)", "CLOB(4)");
        check("269", "ASCII(#)", "'\u010dau'", "VARCHAR(4)", "CHAR(4)",
              "CLOB(4)");
        assertRefused("UNISTR(#)", others, numbers, binaries);
        assertRefused("ASCIISTR(#)", others, numbers, binaries);
        assertRefused("ASCII(#)", others, numbers, binaries);

        for (String s : new String[] { "\\", "\\0", "\\00e", "\\00eg",
                                       "a\\" }) {
            assertError("42586", "UNISTR('" + s + "')");
        }
    }

    public void testLob() throws Exception {

        assertNotNull(get("LOB_ID(CAST('a' AS CLOB))"));
        assertNotNull(get("LOB_ID(CAST(X'01' AS BLOB))"));
        assertNull(get("LOB_ID(CAST(NULL AS CLOB))"));
        assertNull(get("LOB_ID(NULL)"));
        assertRefused("LOB_ID(#)", others, numbers);
        assertError("42561", "LOB_ID('a')");
        assertError("42561", "LOB_ID(X'01')");

        String uuid = "00abcdef-0000-0000-0000-000000000001";

        check(uuid, "UUID(#)", "'" + uuid + "'", "VARCHAR(36)", "CHAR(36)",
              "CLOB");
        assertError("42563", "UUID(12)");
        assertError("42563", "UUID(DATE '2020-01-01')");
    }

    public void testCryptKey() throws Exception {

        assertEquals(64, get("CRYPT_KEY('AES', NULL)").length());
        assertEquals(64, get("CRYPT_KEY(CAST('AES' AS CLOB), NULL)")
            .length());
        assertEquals(64, get("CRYPT_KEY('AES', 'SunJCE')").length());
        assertNull(get("CRYPT_KEY(NULL, NULL)"));
        assertError("S0531", "CRYPT_KEY('nothing', NULL)");
        assertError("S0531", "CRYPT_KEY('', NULL)");
        assertError("S0531", "CRYPT_KEY('AES', '')");
        assertError("S0531", "CRYPT_KEY('AES', 'nothing')");
        assertRefused("CRYPT_KEY(#, NULL)", others, numbers, binaries);
        assertRefused("CRYPT_KEY('AES', #)", others, numbers, binaries);
    }

    /**
     * The functions that have no arguments or can be used without them.
     */
    public void testWithoutArguments() throws Exception {

        String[] functions = {
            "ACTION_ID()", "CURDATE()", "CURTIME()", "CURRENT_CATALOG",
            "CURRENT_DATE", "CURRENT_SCHEMA", "CURRENT_TIME",
            "CURRENT_TIMESTAMP", "CURRENT_USER", "DATABASE()",
            "DATABASE_ISOLATION_LEVEL()", "DATABASE_NAME()",
            "DATABASE_TIMEZONE()", "DATABASE_VERSION()", "IDENTITY()",
            "ISOLATION_LEVEL()", "LOCALTIME", "LOCALTIMESTAMP", "NOW()",
            "PI()", "RAND()", "ROWNUM()", "SESSIONTIMEZONE",
            "SESSIONTIMEZONE()", "SESSION_ID()", "SESSION_ISOLATION_LEVEL()",
            "SESSION_TIMEZONE()", "SESSION_USER", "SYSDATE", "SYSDATE()",
            "SYSTEM_USER", "TIMEZONE()", "TODAY", "TODAY()",
            "TRANSACTION_CONTROL()", "TRANSACTION_ID()", "TRANSACTION_SIZE()",
            "TRANSACTION_UTC()", "UNIX_MILLIS()", "UNIX_TIMESTAMP()", "USER",
            "USER()", "UUID()"
        };

        for (String function : functions) {
            assertNotNull(function, get(function));
            assertNotNull(function, get("COALESCE(" + function + ", NULL)"));
        }

        String id = get("SESSION_ID()");

        assertEquals(id, get("SESSION_ID()"));

        try (ResultSet rs = st.executeQuery("CALL SESSION_ID()")) {
            assertTrue(rs.next());
            assertEquals(id, rs.getString(1));
        }

        assertError("42581", "SESSION_ID(1)");
        assertError("42581", "ACTION_ID(NULL)");
    }

    public void testLoadFile() throws Exception {

        assertRefused("LOAD_FILE(#)", others, numbers, binaries);
        assertRefused("LOAD_FILE(#, 'UTF-8')", others, numbers, binaries);
        assertRefused("LOAD_FILE('a', #)", others, numbers, binaries);
        assertNull(get("LOAD_FILE(NULL)"));
        assertNull(get("LOAD_FILE(NULL, 'UTF-8')"));
        assertNull(get("LOAD_FILE('a', NULL)"));

        try (PreparedStatement ps = connection.prepareStatement(
                "VALUES (LOAD_FILE(?, ?))")) {
            ps.setString(1, null);
            ps.setString(2, "UTF-8");

            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertNull(rs.getString(1));
            }
        }
    }
}
