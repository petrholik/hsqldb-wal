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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * A conversion to or from a CLOB gives the same as the one of a VARCHAR, and
 * a conversion to or from a BLOB the same as the one of a VARBINARY.
 */
public class LobCastTest extends TestCase {

    private static final String[][] values = {
        { "TINYINT", "7" }, { "SMALLINT", "-300" }, { "INTEGER", "123456" },
        { "BIGINT", "12345678901" }, { "DECIMAL(6,2)", "1234.50" },
        { "NUMERIC(3)", "0" }, { "DOUBLE", "1.5E10" }, { "REAL", "0" },
        { "BOOLEAN", "TRUE" }, { "BOOLEAN", "FALSE" },
        { "DATE", "DATE '2020-02-29'" }, { "TIME(2)", "TIME '10:20:30.25'" },
        { "TIMESTAMP(3)", "TIMESTAMP '2020-02-29 10:20:30.123'" },
        { "TIMESTAMP(0) WITH TIME ZONE", "TIMESTAMP '2020-02-29 10:20:30+2:00'"
        }, { "TIME(0) WITH TIME ZONE", "TIME '10:20:30-3:30'" },
        { "INTERVAL DAY(3) TO SECOND(1)", "INTERVAL '1 2:03:04.5' DAY TO SECOND"
        }, { "INTERVAL YEAR TO MONTH", "INTERVAL '1-2' YEAR TO MONTH" },
        { "INTERVAL HOUR", "INTERVAL '5' HOUR" }, { "CHAR(4)", "'ab'" },
        { "VARCHAR(10)", "''" }, { "VARCHAR(10)", "' '" },
        { "VARCHAR(10)", "'true'" }, { "VARCHAR(10)", "' FALSE '" },
        { "VARCHAR(10)", "'unknown'" }, { "VARCHAR(10)", "'12'" },
        { "VARCHAR(10)", "' -12.5 '" }, { "VARCHAR(10)", "'0a0B'" },
        { "VARCHAR(10)", "'0a0'" }, { "VARCHAR(10)", "'xyz'" },
        { "VARCHAR(10)", "'2020-02-29'" }, { "VARCHAR(8)", "'10:20:30'" },
        { "VARCHAR(20)", "'2020-02-29 10:20:30'" },
        { "VARCHAR(36)", "'01020304-0506-0708-090a-0b0c0d0e0f10'" },
        { "BINARY(3)", "X'0102'" }, { "VARBINARY(5)", "X'0102'" },
        { "VARBINARY(5)", "X''" }, { "VARBINARY(5)", "X'0100000000'" },
        { "BIT(1)", "B'1'" }, { "BIT(3)", "B'101'" },
        { "BIT VARYING(12)", "B'1010101011'" },
        { "UUID", "CAST(X'0102030405060708090A0B0C0D0E0F10' AS UUID)" },
        { "INTEGER ARRAY", "ARRAY[1, 2]" }
    };
    private static final String[]   types  = {
        "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "DECIMAL(6,2)",
        "NUMERIC(2)", "DOUBLE", "REAL", "BOOLEAN", "DATE", "TIME(0)", "TIME(2)",
        "TIMESTAMP(0)", "TIMESTAMP(3)", "TIMESTAMP(0) WITH TIME ZONE",
        "TIME(0) WITH TIME ZONE", "INTERVAL DAY TO SECOND(1)",
        "INTERVAL YEAR TO MONTH", "INTERVAL HOUR", "INTERVAL MINUTE", "CHAR(2)",
        "CHAR(40)", "VARCHAR(1)", "VARCHAR(2)", "VARCHAR(40)", "BINARY(1)",
        "BINARY(4)", "VARBINARY(1)", "VARBINARY(20)", "BIT(1)", "BIT(8)",
        "BIT VARYING(5)", "BIT VARYING(200)", "UUID"
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:lobcast", "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /** the value and its length, or the SQL state of the error */
    private String get(String expression, String from) {

        String sql = "SELECT " + expression + from;

        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();

            String value = rs.getString(1);

            assertFalse(rs.next());

            return value;
        } catch (SQLException e) {
            assertFalse(sql + ' ' + e, e.getSQLState().startsWith("S"));

            return e.getSQLState();
        }
    }

    private static String cast(String value, String type) {
        return "CAST(" + value + " AS " + type + ')';
    }

    private void createTable() throws SQLException {

        StringBuilder table  = new StringBuilder("CREATE TABLE t(id INT");
        StringBuilder insert = new StringBuilder("INSERT INTO t VALUES (1");
        StringBuilder nulls  = new StringBuilder("INSERT INTO t VALUES (2");

        for (int i = 0; i < values.length; i++) {
            table.append(", c").append(i).append(' ').append(values[i][0]);
            insert.append(", ").append(values[i][1]);
            nulls.append(", NULL");
        }

        s.execute(table.append(')').toString());
        s.execute(insert.append(')').toString());
        s.execute(nulls.append(')').toString());
    }

    /** each type to CLOB as to VARCHAR, and to BLOB as to VARBINARY */
    public void testToLob() throws SQLException {

        createTable();

        int count = 0;

        for (int i = 0; i < values.length; i++) {
            String[][] sources = {
                { cast(values[i][1], values[i][0]), " FROM (VALUES 1)" },
                { "c" + i, " FROM t WHERE id = 1" },
                { "c" + i, " FROM t WHERE id = 2" },
                { "(SELECT c" + i + " FROM t WHERE id = 1)", " FROM (VALUES 1)"
                }
            };

            for (String[] source : sources) {
                for (String length : new String[] { "(1)", "(2)", "(4)",
                                                    "(40)" }) {
                    String expected = get(cast(source[0], "VARCHAR" + length),
                                          source[1]);
                    String clob     = cast(source[0], "CLOB" + length);

                    assertEquals(clob, expected,
                                 get(cast(clob, "VARCHAR(100)"), source[1]));
                    assertEquals(clob, expected, get(clob, source[1]));

                    if (expected != null && !expected.startsWith("22")) {
                        assertEquals(clob,
                                     String.valueOf(expected.length()),
                                     get("CHAR_LENGTH(" + clob + ')',
                                         source[1]));

                        count++;
                    }

                    expected = get(cast(source[0], "VARBINARY" + length),
                                   source[1]);

                    String blob   = cast(source[0], "BLOB" + length);
                    String actual = get(cast(blob, "VARBINARY(100)"),
                                        source[1]);

                    assertEquals(blob, expected, actual);

                    if (expected != null
                            && expected.matches("([0-9a-f]{2})*")) {
                        assertEquals(blob,
                                     String.valueOf(expected.length() / 2),
                                     get("OCTET_LENGTH(" + blob + ')',
                                         source[1]));

                        count++;
                    }
                }
            }
        }

        assertTrue(String.valueOf(count), count > 400);
    }

    /** a CLOB to each type as a VARCHAR, and a BLOB as a VARBINARY */
    public void testFromLob() throws SQLException {

        s.execute("CREATE TABLE t(v VARCHAR(40), c CLOB(40))");
        s.execute("CREATE TABLE u(v VARBINARY(20), c BLOB(20))");
        s.execute("INSERT INTO t VALUES (NULL, NULL)");
        s.execute("INSERT INTO u VALUES (NULL, NULL)");

        int count = 0;

        for (String[] value : values) {
            boolean binary = value[1].startsWith("X")
                             || value[1].startsWith("CAST(X");

            if (value[0].startsWith("VARCHAR") || value[0].startsWith("CHAR")) {
                s.execute("UPDATE t SET (v, c) = (" + value[1] + ", " + value[1]
                          + ')');
            } else if (binary) {
                s.execute("UPDATE u SET (v, c) = ("
                          + cast(value[1], "VARBINARY(20)") + ", "
                          + cast(value[1], "BLOB(20)") + ')');
            } else {
                continue;
            }

            String name = binary ? "BLOB"
                                 : "CLOB";
            String from = binary ? " FROM u"
                                 : " FROM t";

            for (String type : types) {
                String expected = get(cast("v", type), from);

                assertEquals(value[1] + ' ' + type, expected,
                             get(cast("c", type), from));
                assertEquals(value[1] + ' ' + type, expected,
                             get(cast(cast(value[1], name), type), from));

                if (expected != null && !expected.startsWith("22")) {
                    count++;
                }
            }
        }

        assertTrue(String.valueOf(count), count > 100);

        for (String type : types) {
            assertEquals(null,
                         get(cast("CAST(NULL AS CLOB)", type), " FROM t"));
        }
    }

    /** values of other types stored in the columns */
    public void testAssignment() throws SQLException {

        createTable();
        s.execute("CREATE TABLE l(c CLOB(9), v VARCHAR(9))");
        s.execute("CREATE TABLE m(c BLOB(4), v VARBINARY(4))");

        int count = 0;

        for (int i = 0; i < values.length; i++) {
            for (String table : new String[] { "l", "m" }) {
                String[] sources = {
                    " VALUES (" + values[i][1] + ')',
                    " SELECT c" + i + " FROM t WHERE id = 1"
                };

                for (String source : sources) {
                    String expected = insert(table, "v", source);
                    String actual   = insert(table, "c", source);

                    // a type that cannot be converted
                    if (expected != null && expected.equals("22501")) {
                        expected = "42561";
                    }

                    assertEquals(table + source, expected, actual);

                    if (expected == null || !expected.startsWith("22")
                            && !expected.startsWith("42")) {
                        count++;
                    }
                }
            }
        }

        assertTrue(String.valueOf(count), count > 70);
    }

    private String insert(String table, String column, String source)
    throws SQLException {

        s.execute("DELETE FROM " + table);

        String sql = "INSERT INTO " + table + '(' + column + ')' + source;

        try {
            s.execute(sql);
        } catch (SQLException e) {
            assertFalse(sql + ' ' + e, e.getSQLState().startsWith("S"));

            return e.getSQLState();
        }

        return get(table.equals("m") ? cast(column, "VARBINARY(9)")
                                     : cast(column, "VARCHAR(9)"),
                   " FROM " + table);
    }

    /** the standard asks for a warning when characters or octets are cut */
    public void testWarning() throws SQLException {

        s.execute("CREATE TABLE t(c CLOB, b BLOB)");
        s.execute("INSERT INTO t VALUES ('abcdef', X'010203')");

        String[][] rows = {
            { "CAST(c AS VARCHAR(2))", "ab", "" },
            { "CAST(c AS CHAR(5))", "abcde", "" },
            { "CAST(c AS CLOB(3))", "abc", "" },
            { "CAST(c AS VARCHAR(6))", "abcdef", null },
            { "CAST(b AS VARBINARY(2))", "0102", "" },
            { "CAST(b AS BINARY(1))", "01", "" },
            { "CAST(b AS VARBINARY(3))", "010203", null },
            { "CAST(b AS BINARY(4))", "01020300", null },
            { "CAST(CAST(b AS BLOB(1)) AS VARBINARY(9))", "01", "" }
        };

        for (String[] row : rows) {
            c.clearWarnings();
            assertEquals(row[0], row[1], get(row[0], " FROM t"));
            assertEquals(row[0], row[2] != null, c.getWarnings() != null);
        }
    }

    /** a text longer than the largest VARCHAR of a literal */
    public void testLongValues() throws SQLException {

        s.execute("CREATE TABLE t(c CLOB, b BLOB)");
        s.execute("INSERT INTO t VALUES (REPEAT(CAST('0123456789' AS CLOB),"
                  + " 10000), CAST(REPEAT(CAST('0123456789' AS CLOB), 10000)"
                  + " AS BLOB))");
        assertEquals("100000", get("CHAR_LENGTH(c)", " FROM t"));
        assertEquals("50000", get("OCTET_LENGTH(b)", " FROM t"));
        assertEquals("01234567890123456789",
                     get("CAST(c AS VARCHAR(20))", " FROM t"));
        assertEquals("70000",
                     get("CHAR_LENGTH(CAST(c AS CLOB(70000)))", " FROM t"));
        assertEquals("70000",
                     get("CHAR_LENGTH(CAST(c AS VARCHAR(70000)))", " FROM t"));
        assertEquals("30000",
                     get("OCTET_LENGTH(CAST(b AS BLOB(30000)))", " FROM t"));
        assertEquals("30000",
                     get("OCTET_LENGTH(CAST(b AS VARBINARY(30000)))",
                         " FROM t"));
        assertEquals("0123456789012345678901234",
                     get("SUBSTRING(CAST(b AS CLOB) FROM 99991) || '01234567890"
                         + "1234'", " FROM t"));
    }
}
