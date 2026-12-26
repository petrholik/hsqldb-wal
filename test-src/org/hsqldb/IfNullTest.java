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
 * IFNULL, ISNULL, NVL, NVL2 and COALESCE with long strings and with values of
 * all types.
 */
@ForSubject(ExpressionOp.class)
public class IfNullTest extends TestCase {

    // two arguments; NVL2 with the first argument repeated
    private static final String[] functions = {
        "IFNULL(%1$s, %2$s)", "ISNULL(%1$s, %2$s)", "NVL(%1$s, %2$s)",
        "NVL2(%1$s, %1$s, %2$s)", "{fn IFNULL(%1$s, %2$s)}"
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

        String sql = "SELECT " + expression + " FROM t";

        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(sql, rs.next());

            String value = rs.getString(1);

            assertFalse(sql, rs.next());

            return value;
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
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

    private static String repeat(String s, int count) {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < count; i++) {
            sb.append(s);
        }

        return sb.toString();
    }

    /** strings of all types, longer than the default length 32768 */
    public void testLongStrings() throws Exception {

        String[] types = { "VARCHAR(50000)", "CHAR(40000)", "LONGVARCHAR",
                           "CLOB", "CLOB(1M)" };
        int[]    sizes = { 32767, 32768, 32769, 40000 };

        for (String type : types) {
            st.execute("CREATE TABLE t (n INT, s " + type
                       + ", v VARCHAR(10), l VARCHAR(60000), c CLOB)");

            for (int size : sizes) {
                String s = repeat("a", type.startsWith("CHAR")
                                       ? 40000
                                       : size);
                String l = repeat("b", size + 1);

                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO t VALUES (?, ?, 'v', ?, ?)")) {
                    ps.setInt(1, size);
                    ps.setString(2, s);
                    ps.setString(3, l);
                    ps.setString(4, l);
                    ps.execute();
                }

                for (String function : functions) {
                    for (String other : new String[] { "'x'", "v", "l", "c",
                                                       "n" }) {
                        String e = String.format(function, "s", other);

                        assertEquals(type + e, s, get(e));

                        // the second value
                        e = String.format(function, "v", "s");

                        assertEquals(type + e, "v", get(e));
                    }
                }

                // the type of the result is long enough
                st.execute("CREATE TABLE r AS (SELECT IFNULL(s, 'x') a,"
                           + " NVL2(n, s, 'x') b, IFNULL(s, 'x') || 'y' c"
                           + " FROM t) WITH DATA");

                try (ResultSet rs = st.executeQuery("SELECT * FROM r")) {
                    assertTrue(rs.next());
                    assertEquals(s, rs.getString(1));
                    assertEquals(s, rs.getString(2));
                    assertEquals(s + "y", rs.getString(3));
                }

                st.execute("DROP TABLE r");
                st.execute("UPDATE t SET s = NULL, v = NULL");

                for (String function : functions) {
                    assertEquals("x", get(String.format(function, "s",
                                                        "'x'")));
                    assertEquals(l, get(String.format(function, "s", "l")));
                    assertEquals(l, get(String.format(function, "s", "c")));
                    assertEquals(l, get(String.format(function, "v", "l")));
                    assertEquals(l, get(String.format(function, "v", "c")));
                    assertEquals(l, get(String.format(function, "NULL",
                                                      "l")));
                    assertNull(get(String.format(function, "s", "v")));
                    assertEquals("" + size, get(String.format(function, "s",
                                                              "n")));
                }


                if (!type.startsWith("CHAR")) {
                    st.execute("UPDATE t SET s = l, v = 'v'");
                    assertEquals(l, get("COALESCE(s, 'x')"));
                }

                st.execute("DELETE FROM t");
            }

            st.execute("DROP TABLE t");
        }
    }

    /** nested functions, parameters, WHERE and generated columns */
    public void testUse() throws Exception {

        String s = repeat("a", 40000);

        st.execute("CREATE TABLE t (s VARCHAR(50000), v VARCHAR(50000),"
                   + " g VARCHAR(50000) GENERATED ALWAYS AS (NVL(s, 'x')),"
                   + " CHECK (LENGTH(IFNULL(s, '')) < 45000))");
        st.execute("INSERT INTO t (s) VALUES (REPEAT('a', 40000))");
        assertEquals(s, get("g"));
        assertEquals(s, get("IFNULL(v, IFNULL(s, 'x'))"));
        assertEquals(s, get("IFNULL(IFNULL(v, s), 'x')"));
        assertEquals(s, get("NVL(NVL(v, NULL), NVL(s, ''))"));
        assertEquals("40000", get("LENGTH(NVL(s, 'x'))"));

        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT COUNT(*) FROM t WHERE IFNULL(s, 'x') = ?"
                + " AND IFNULL(v, ?) = 'p' AND IFNULL(?, s) = s")) {
            ps.setString(1, s);
            ps.setString(2, "p");
            ps.setString(3, null);

            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals(1, rs.getInt(1));
            }
        }

        try {
            st.execute("INSERT INTO t (s) VALUES (REPEAT('a', 45000))");
            fail();
        } catch (SQLException e) {
            assertEquals("23513", e.getSQLState());
        }

        // COALESCE converts to the type of the first value
        st.execute("SET DATABASE SQL SYNTAX MYS TRUE");
        assertEquals(s, get("COALESCE(v, s, 'x')"));
        assertEquals(s, get("COALESCE(s, v, 'x')"));
        assertEquals(s, get("COALESCE(NULL, v, s)"));
        assertEquals("1", get("COALESCE(v, 1, s)"));
    }

    /** the value has the type of the first argument */
    public void testTypes() throws Exception {

        String[][] values = {
            // type, value, other value, result with NULL
            { "INT", "1", "2", "2" },
            { "INT", "1", "2.7", "2" },
            { "INT", "1", "'3'", "3" },
            { "BIGINT", "1", "3000000000", "3000000000" },
            { "DECIMAL(5,2)", "1.10", "2.556", "2.56" },
            { "DECIMAL(5,2)", "1.10", "2", "2.00" },
            { "DOUBLE", "1.5E0", "2", "2.0E0" },
            { "BOOLEAN", "FALSE", "TRUE", "TRUE" },
            { "BOOLEAN", "FALSE", "'true'", "TRUE" },
            { "DATE", "2020-01-01", "DATE '2020-01-02'", "2020-01-02" },
            { "DATE", "2020-01-01", "'2020-01-02'", "2020-01-02" },
            { "DATE", "2020-01-01", "TIMESTAMP '2020-01-02 10:00:00'",
              "2020-01-02" },
            { "VARCHAR(3)", "abc", "'defghi'", "defghi" },
            { "VARCHAR(3)", "abc", "12345", "12345" },
            { "VARCHAR(3)", "abc", "DATE '2020-01-02'", "2020-01-02" },
            { "VARCHAR(3)", "abc", "TRUE", "TRUE" },
            { "VARCHAR(3)", "abc", "INTERVAL '10' DAY", "10" },
            { "CLOB", "abc", "CAST('de' AS CLOB)", "de" },
            { "CLOB", "abc", "5", "5" },
            { "CHAR(4)", "abc ", "'de'", "de" },
            { "VARBINARY(3)", "0101", "X'02'", "02" },
            { "INT ARRAY", "ARRAY[1]", "ARRAY[2, 3]", "ARRAY[2,3]" }
        };

        for (String[] item : values) {
            st.execute("CREATE TABLE t (c " + item[0] + ")");
            st.execute("INSERT INTO t VALUES (CAST("
                       + (item[1].startsWith("ARRAY")
                          ? item[1]
                          : (item[0].contains("BINARY")
                             ? "X"
                             : "") + "'" + item[1] + "'") + " AS " + item[0]
                                   + "))");

            for (String function : functions) {
                String e = String.format(function, "c", item[2]);

                assertEquals(item[0] + " " + e, item[1], get(e));
            }

            st.execute("UPDATE t SET c = NULL");

            for (String function : functions) {
                String e = String.format(function, "c", item[2]);

                assertEquals(item[0] + " " + e, item[3], get(e));

                e = String.format(function, "c", "NULL");

                assertNull(get(e));

                e = String.format(function, "NULL", item[2]);

                assertNotNull(get(e));
            }

            st.execute("DROP TABLE t");
        }

        st.execute("CREATE TABLE t (i INT, a INT ARRAY)");
        st.execute("INSERT INTO t VALUES (NULL, NULL)");

        for (String function : functions) {
            assertError("22018", String.format(function, "i", "'x'"));
            assertError("22003", String.format(function, "i", "3000000000"));
            assertError("42561", String.format(function, "i", "a"));
            assertError("42561", String.format(function, "a", "i"));
        }
    }
}
