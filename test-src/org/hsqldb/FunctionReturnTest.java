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

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;

import junit.framework.TestCase;

import org.hsqldb.lib.HashSet;
import org.hsqldb.persist.HsqlDatabaseProperties;

/**
 * The value or the table returned by a function has the declared type. It is
 * converted like a value that is stored in a column of this type.
 */
public class FunctionReturnTest extends TestCase {

    private static final String[][] values = {
        { "TINYINT", "7" }, { "SMALLINT", "300" }, { "INTEGER", "-5" },
        { "INTEGER", "100000" }, { "BIGINT", "12345678901" },
        { "BIGINT", "2" }, { "DECIMAL(9,4)", "1.2355" },
        { "DECIMAL(9,4)", "12345.5" }, { "NUMERIC(3)", "2" },
        { "DOUBLE", "1.5E0" }, { "DOUBLE", "1E30" }, { "CHAR(2)", "'ab'" },
        { "VARCHAR(9)", "'abcdef'" }, { "VARCHAR(9)", "'ab    '" },
        { "VARCHAR(9)", "''" }, { "CLOB", "'abc'" }, { "CLOB", "'abcdefg'" },
        { "BINARY(2)", "X'0102'" }, { "VARBINARY(9)", "X'010203'" },
        { "VARBINARY(9)", "X'0100000000'" }, { "BLOB", "X'0102'" },
        { "BLOB", "X'010203040506'" }, { "BIT(3)", "B'101'" },
        { "BIT VARYING(9)", "B'10101'" }, { "BOOLEAN", "TRUE" },
        { "UUID", "CAST(X'0102030405060708090A0B0C0D0E0F10' AS UUID)" },
        { "DATE", "DATE '2020-02-29'" }, { "TIME(2)", "TIME '10:20:30.55'" },
        { "TIMESTAMP(3)", "TIMESTAMP '2020-02-29 10:20:30.567'" },
        { "TIMESTAMP(0) WITH TIME ZONE", "TIMESTAMP '2020-02-29 10:20:30+2:00'"
        }, { "TIME(0) WITH TIME ZONE", "TIME '10:20:30-3:30'" },
        { "INTERVAL DAY(3)", "INTERVAL '120' DAY(3)" },
        { "INTERVAL HOUR", "INTERVAL '5' HOUR" },
        { "INTERVAL YEAR TO MONTH", "INTERVAL '1-2' YEAR TO MONTH" },
        { "INTEGER ARRAY", "ARRAY[1, 2]" },
        { "DECIMAL(5,3) ARRAY", "ARRAY[1.255, 2]" }
    };
    private static final String[]   types  = {
        "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "DECIMAL(5,2)",
        "NUMERIC(3)", "DOUBLE", "REAL", "CHAR(4)", "VARCHAR(4)", "VARCHAR(40)",
        "CLOB(4)", "CLOB", "BINARY(4)", "VARBINARY(4)", "VARBINARY(40)",
        "BLOB(4)", "BLOB", "BIT(4)", "BIT VARYING(4)", "BOOLEAN", "UUID",
        "DATE", "TIME(0)", "TIME(1) WITH TIME ZONE", "TIMESTAMP(0)",
        "TIMESTAMP(1)", "TIMESTAMP(1) WITH TIME ZONE", "INTERVAL DAY(2)",
        "INTERVAL DAY TO SECOND(1)", "INTERVAL MONTH", "INTEGER ARRAY",
        "BIGINT ARRAY", "DECIMAL(5,2) ARRAY"
    };

    // functions in Java
    public static String text(String x) {
        return x;
    }

    public static BigDecimal decimal(String x) {
        return x == null ? null
                         : new BigDecimal(x);
    }

    public static Timestamp timestamp(String x) {
        return Timestamp.valueOf(x);
    }

    public static ResultSet table(Connection c, String sql)
    throws SQLException {
        return c.createStatement().executeQuery(sql);
    }

    @SuppressWarnings("unchecked")
    private static HashSet<String> accessibleMethods() throws Exception {

        Field field = HsqlDatabaseProperties.class.getDeclaredField(
            "accessibleJavaMethodNames");

        field.setAccessible(true);

        return (HashSet<String>) field.get(null);
    }

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        accessibleMethods().add(getClass().getName() + ".*");

        c = DriverManager.getConnection("jdbc:hsqldb:mem:functionreturn", "SA",
                                        "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
        accessibleMethods().remove(getClass().getName() + ".*");
    }

    /** the values of all rows or the SQL state */
    private String get(String sql) {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    Object value = rs.getObject(i);
                    String name  = rs.getMetaData().getColumnClassName(i);

                    if (value != null && !name.startsWith("[")
                            && !Class.forName(name).isInstance(value)) {
                        fail(sql + ' ' + name + ' ' + value.getClass());
                    }

                    sb.append(rs.getString(i)).append('|');
                }
            }
        } catch (SQLException e) {
            assertFalse(sql + ' ' + e, e.getSQLState().startsWith("S"));

            return e.getSQLState();
        } catch (ClassNotFoundException e) {
            fail(sql + ' ' + e);
        }

        return sb.toString();
    }

    /** returns false if the types are not compatible */
    private boolean create(String sql) throws SQLException {

        try {
            s.execute(sql);

            return true;
        } catch (SQLException e) {
            assertEquals(sql, "42611", e.getSQLState());

            return false;
        }
    }

    public void testAllTypes() throws SQLException {

        int count = 0;

        for (String[] value : values) {
            s.execute("CREATE TABLE v(x " + value[0] + ')');
            s.execute("INSERT INTO v VALUES (" + value[1] + ')');

            for (String type : types) {
                String argument = "(x " + value[0] + ") RETURNS ";

                if (!create("CREATE FUNCTION f" + argument + type
                            + " RETURN x")) {
                    continue;
                }

                s.execute("CREATE FUNCTION g" + argument + type
                          + " BEGIN ATOMIC DECLARE y " + value[0]
                          + "; SET y = x; IF y IS NULL THEN RETURN NULL; ELSE"
                          + " RETURN y; END IF; END");
                s.execute("CREATE FUNCTION h() RETURNS " + type
                          + " READS SQL DATA RETURN (SELECT x FROM v)");
                s.execute("CREATE FUNCTION k" + argument + "TABLE(a " + type
                          + ", b INTEGER) RETURN TABLE(SELECT x, 1 FROM (VALUES"
                          + " 1))");
                s.execute("CREATE TABLE r(x " + type + ')');

                String name = value[0] + ' ' + value[1] + " to " + type;
                String expected;

                try {
                    s.execute("INSERT INTO r SELECT x FROM v");

                    expected = get("SELECT x FROM r");
                } catch (SQLException e) {
                    expected = e.getSQLState();
                }

                assertEquals(name, expected, get("SELECT f(x) FROM v"));
                assertEquals(name, expected, get("SELECT g(x) FROM v"));
                assertEquals(name, expected, get("SELECT h() FROM v"));
                assertEquals(name, expected,
                             get("VALUES f((SELECT x FROM v))"));
                assertEquals(name, expected, get("CALL h()"));
                assertEquals(name, expected,
                             get("SELECT a FROM v, LATERAL (SELECT a FROM"
                                 + " TABLE(k(v.x)))"));
                assertEquals(name, "null|", get("SELECT f(NULL) FROM v"));

                // the value is really of this type
                if (expected.endsWith("|")) {
                    s.execute("DELETE FROM r");
                    s.execute("INSERT INTO r SELECT f(x) FROM v");
                    s.execute("INSERT INTO r SELECT a FROM v, TABLE(k(v.x))");
                    assertEquals(name, expected + expected,
                                 get("SELECT x FROM r"));

                    if (!type.contains("LOB")) {
                        assertEquals(name, "2|",
                                     get("SELECT COUNT(*) FROM r WHERE x ="
                                         + " (SELECT f(x) FROM v)"));
                    }

                    count++;
                }

                for (String function : new String[] { "f", "g", "h", "k" }) {
                    s.execute("DROP FUNCTION " + function);
                }

                s.execute("DROP TABLE r");
            }

            s.execute("DROP TABLE v");
        }

        assertTrue(String.valueOf(count), count > 100);
    }

    /** the result is used by other functions, conditions and columns */
    public void testUse() throws SQLException {

        s.execute("CREATE TABLE t(id INT, d DECIMAL(5,2), v VARCHAR(2), PRIMARY"
                  + " KEY (d))");
        s.execute("CREATE FUNCTION dec(x INT) RETURNS DECIMAL(5,2)"
                  + " DETERMINISTIC RETURN x");
        s.execute("CREATE FUNCTION dbl(x INT) RETURNS DOUBLE RETURN x");
        s.execute("CREATE FUNCTION sma(x BIGINT) RETURNS SMALLINT RETURN x");
        s.execute("CREATE FUNCTION dat(x TIMESTAMP) RETURNS DATE RETURN x");
        s.execute("CREATE FUNCTION cha(x VARCHAR(9)) RETURNS CHAR(4) RETURN x");
        s.execute("CREATE FUNCTION sho(x VARCHAR(9)) RETURNS VARCHAR(2) RETURN"
                  + " x");
        s.execute("CREATE FUNCTION fac(x INT) RETURNS BIGINT READS SQL DATA"
                  + " RETURN CASE WHEN x < 2 THEN 1 ELSE x END");

        String[][] rows = {
            { "dec(1)", "1.00" }, { "dec(1) + 1", "2.00" },
            { "dec(1) / 3", "0.33" }, { "dec(1) = 1", "TRUE" },
            { "COALESCE(dec(NULL), dec(2))", "2.00" }, { "dbl(1)", "1.0E0" },
            { "dbl(1) / 2", "0.5E0" },
            { "SUBSTRING('abcdef' FROM sma(2))", "bcdef" },
            { "sma(100000)", "22003" }, { "dec(1000)", "22003" },
            { "dat(TIMESTAMP '2020-01-01 10:20:30')", "2020-01-01" },
            { "dat(TIMESTAMP '2020-01-01 10:20:30') = DATE '2020-01-01'",
              "TRUE" },
            { "dat(TIMESTAMP '2020-01-01 10:20:30') IN (DATE '2020-01-01')",
              "TRUE" },
            { "CAST(dat(TIMESTAMP '2020-01-01 10:20:30') AS TIMESTAMP(0))",
              "2020-01-01 00:00:00" }, { "cha('ab') || 'x'", "ab  x" },
            { "CHAR_LENGTH(cha('ab'))", "4" }, { "sho('abc')", "22001" },
            { "sho('abc') || 'x'", "22001" }, { "sho('ab ') || 'x'", "abx" },
            { "fac(5) * 2", "10" }, { "MAX(dec(3))", "3.00" },
            { "SUM(dec(3))", "3.00" }, { "ARRAY[dec(3)]", "ARRAY[3.00]" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1].startsWith("22") ? row[1]
                                                         : row[1] + '|',
                         get("SELECT " + row[0] + " FROM (VALUES 1)"));
        }

        s.execute("INSERT INTO t SELECT i, dec(i), sho('ab') FROM (VALUES (1),"
                  + " (2), (3)) x(i)");
        s.execute("UPDATE t SET d = dec(id + 10) WHERE d = dec(2)");
        s.execute("DELETE FROM t WHERE d IN (dec(3), dec(4))");
        assertEquals("1|1.00|ab|2|12.00|ab|",
                     get("SELECT * FROM t ORDER BY d"));

        try {
            s.execute("INSERT INTO t VALUES (5, 12, NULL)");
            fail();
        } catch (SQLException e) {
            assertEquals("23505", e.getSQLState());
        }

        s.execute("CREATE VIEW w AS SELECT dec(id) AS x FROM t");
        assertEquals("1.00|2.00|", get("SELECT x FROM w ORDER BY x"));
        s.execute("CREATE TABLE g(id INT, d DECIMAL(5,2) GENERATED ALWAYS AS"
                  + " (dec(id)))");
        s.execute("INSERT INTO g(id) VALUES (4)");
        assertEquals("4|4.00|", get("SELECT * FROM g WHERE d = 4"));
    }

    /** a function in Java */
    public void testJavaFunctions() throws SQLException {

        String java = " LANGUAGE JAVA DETERMINISTIC NO SQL EXTERNAL NAME"
                      + " 'CLASSPATH:org.hsqldb.FunctionReturnTest.";

        s.execute("CREATE FUNCTION v2(x VARCHAR(20)) RETURNS VARCHAR(2)" + java
                  + "text'");
        s.execute("CREATE FUNCTION c4(x VARCHAR(20)) RETURNS CHAR(4)" + java
                  + "text'");
        s.execute("CREATE FUNCTION d5(x VARCHAR(20)) RETURNS DECIMAL(5,2)"
                  + java + "decimal'");
        s.execute("CREATE FUNCTION t0(x VARCHAR(30)) RETURNS TIMESTAMP(0)"
                  + java + "timestamp'");

        String[][] rows = {
            { "v2('ab')", "ab" }, { "v2('ab  ')", "ab" }, { "v2('')", "" },
            { "v2('abc')", "22001" }, { "v2('abc') || 'x'", "22001" },
            { "v2(CAST(NULL AS VARCHAR(5)))", "null" },
            { "c4('ab') || 'x'", "ab  x" }, { "c4('abcde')", "22001" },
            { "d5('1.2355')", "1.24" }, { "d5('1')", "1.00" },
            { "d5('1') + 1", "2.00" }, { "d5('12345')", "22003" },
            { "d5('12345') / 1000", "22003" },
            { "d5(CAST(NULL AS VARCHAR(5)))", "null" },
            { "t0('2020-01-01 10:20:30.6')", "2020-01-01 10:20:30" },
            { "t0('2020-01-01 10:20:30.6') = TIMESTAMP '2020-01-01 10:20:30'",
              "TRUE" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1].startsWith("22") ? row[1]
                                                         : row[1] + '|',
                         get("SELECT " + row[0] + " FROM (VALUES 1)"));
        }
    }

    public void testTables() throws SQLException {

        s.execute("CREATE TABLE t(id INT)");
        s.execute("INSERT INTO t VALUES (1), (2)");
        s.execute("CREATE FUNCTION j(q VARCHAR(200)) RETURNS TABLE(a INT, b"
                  + " DECIMAL(5,2), c CHAR(3), d CLOB) LANGUAGE JAVA READS SQL"
                  + " DATA EXTERNAL NAME"
                  + " 'CLASSPATH:org.hsqldb.FunctionReturnTest.table'");

        String[][] rows = {
            { "id, id, 'a', 'c'", "1|1.00|a  |c|2|2.00|a  |c|" },
            { "id, 2.225, NULL, NULL", "1|2.22|null|null|2|2.22|null|null|" },
            { "'7', '1.5', 'abc', CAST('x' AS CLOB)",
              "7|1.50|abc|x|7|1.50|abc|x|" },
            { "id, id, 'abc ', 'c'", "1|1.00|abc|c|2|2.00|abc|c|" },
            { "id, id, 'abcd', 'c'", "22001" }, { "'q', 1, 'a', 'c'", "22018" },
            { "id, 1000, 'a', 'c'", "22003" }, { "id, id", "42564" },
            { "id, id, 'a', 'c', 1", "42564" }
        };

        for (String[] row : rows) {
            String query = "('SELECT " + row[0].replace("'", "''")
                           + " FROM t')";

            assertEquals(row[0], row[1],
                         get("SELECT * FROM TABLE(j" + query + ")"));
            assertEquals(row[0], row[1], get("CALL j" + query));
        }

        s.execute("CREATE FUNCTION s(n BIGINT) RETURNS TABLE(a INT, b"
                  + " DECIMAL(5,2), c CHAR(3), d CLOB) READS SQL DATA RETURN"
                  + " TABLE(SELECT id * n, id, 'a', CAST(id AS VARCHAR(5)) FROM"
                  + " t)");
        assertEquals("5|1.00|a  |1|10|2.00|a  |2|",
                     get("SELECT * FROM TABLE(s(5))"));
        assertEquals("5|1.00|a  |1|10|2.00|a  |2|", get("CALL s(5)"));
        assertEquals("22003", get("SELECT * FROM TABLE(s(5000000000))"));
        assertEquals("5|", get("SELECT a FROM TABLE(s(5)) WHERE b = 1 AND c ="
                               + " 'a'"));
        assertEquals("6|5.00|a  x|", get("SELECT a + 1, a * b, c || 'x' FROM"
                                         + " TABLE(s(5)) WHERE a = 5"));

        // the names of the columns
        try (ResultSet rs = s.executeQuery("CALL s(5)")) {
            assertEquals("DECIMAL", rs.getMetaData().getColumnTypeName(2));
            assertEquals(5, rs.getMetaData().getPrecision(2));
            assertEquals(4, rs.getMetaData().getColumnCount());
            assertEquals("ID", rs.getMetaData().getColumnLabel(2));
        }

        // the rows of the query are not changed
        s.execute("CREATE FUNCTION v() RETURNS TABLE(a DOUBLE) RETURN"
                  + " TABLE(VALUES (1), (2))");

        for (int i = 0; i < 3; i++) {
            assertEquals("1.0E0|2.0E0|", get("SELECT a FROM TABLE(v())"));
        }

        s.execute("CREATE FUNCTION e() RETURNS TABLE(a DOUBLE) READS SQL DATA"
                  + " RETURN TABLE(SELECT id FROM t WHERE id > 5)");
        assertEquals("", get("SELECT a FROM TABLE(e())"));
        assertEquals("null|", get("SELECT SUM(a) FROM TABLE(e())"));
    }

    public void testAggregateFunction() throws SQLException {

        s.execute("CREATE AGGREGATE FUNCTION su(IN x INT, IN flag BOOLEAN,"
                  + " INOUT a BIGINT, INOUT n INT) RETURNS DECIMAL(5,2)"
                  + " CONTAINS SQL BEGIN ATOMIC IF flag THEN RETURN a; ELSE SET a"
                  + " = COALESCE(a, 0) + x; RETURN NULL; END IF; END");
        s.execute("CREATE TABLE t(g INT, x INT)");
        s.execute("INSERT INTO t VALUES (1, 5), (1, 6), (2, 7), (3, 1000)");
        assertEquals("11.00|", get("SELECT su(x) FROM t WHERE g = 1"));
        assertEquals("1|11.00|2|7.00|",
                     get("SELECT g, su(x) FROM t WHERE g < 3 GROUP BY g ORDER"
                         + " BY g"));
        assertEquals("12.00|", get("SELECT su(x) + 1 FROM t WHERE g = 1"));
        assertEquals("22003", get("SELECT su(x) FROM t"));
    }
}
