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
 * The syntax of the JSON functions with each of the optional clauses.
 */
@ForSubject(ParserDQL.class)
public class JsonSyntaxTest extends TestCase {

    // the values, and the array with NULL ON NULL and with ABSENT ON NULL
    private static final String[][] arrays = {
        { "", "[]", "[]" }, { "NULL", "[null]", "[]" },
        { "NULL, 1", "[null,1]", "[1]" }, { "1, NULL", "[1,null]", "[1]" },
        { "NULL, NULL", "[null,null]", "[]" }, { "1", "[1]", "[1]" },
        { "1, 'a', TRUE", "[1,\"a\",true]", "[1,\"a\",true]" },
        { "j", "[\"[1,2]\"]", "[\"[1,2]\"]" },
        { "j FORMAT JSON", "[[1,2]]", "[[1,2]]" },
        { "j FORMAT JSON, j, j FORMAT JSON", "[[1,2],\"[1,2]\",[1,2]]",
          "[[1,2],\"[1,2]\",[1,2]]" },
        { "n FORMAT JSON, 1", "[null,1]", "[1]" },
        { "'{\"a\":1}' FORMAT JSON", "[{\"a\":1}]", "[{\"a\":1}]" },
        { "format, returning, key, t.format", "[\"f\",\"r\",\"k\",\"f\"]",
          "[\"f\",\"r\",\"k\",\"f\"]" },
        { "format FORMAT JSON", "[f]", "[f]" },
        { "(1 + 2) * 3, (1)", "[9,1]", "[9,1]" },
        { "(SELECT MAX(a) FROM u), 1", "[4,1]", "[4,1]" },
        { "(SELECT MAX(a) FROM u) + 1", "[5]", "[5]" },
        { "(SELECT j FROM t) FORMAT JSON", "[[1,2]]", "[[1,2]]" },
        { "((SELECT 1 FROM t) UNION (SELECT 1 FROM u)), 2", "[1,2]", "[1,2]" },
        { "JSON_ARRAY(NULL), JSON_OBJECT()", "[[null],{}]", "[[null],{}]" },
        { "JSON_ARRAY(NULL ABSENT ON NULL)", "[[]]", "[[]]" },

        // queries
        { "SELECT a FROM u ORDER BY id", "[3,null,4]", "[3,4]" },
        { "SELECT a FROM u WHERE a > 3", "[4]", "[4]" },
        { "SELECT a FROM u WHERE a > 9", "[]", "[]" },
        { "SELECT NULL FROM t", "[null]", "[]" },
        { "SELECT a FROM u u2 WHERE u2.a = 3", "[3]", "[3]" },
        { "SELECT format.a FROM u format WHERE id = 1", "[3]", "[3]" },
        { "SELECT returning.a FROM u returning WHERE id = 1", "[3]", "[3]" },
        { "SELECT format.a FROM u AS format WHERE id = 1", "[3]", "[3]" },
        { "SELECT j FROM t", "[\"[1,2]\"]", "[\"[1,2]\"]" },
        { "SELECT j FROM t FORMAT JSON", "[[1,2]]", "[[1,2]]" },
        { "SELECT j FROM t q FORMAT JSON", "[[1,2]]", "[[1,2]]" },
        { "SELECT j FROM t WHERE k = 1 FORMAT JSON", "[[1,2]]", "[[1,2]]" },
        { "SELECT j FROM t ORDER BY k LIMIT 1 FORMAT JSON", "[[1,2]]",
          "[[1,2]]" },
        { "SELECT q.j FROM (SELECT j, k FROM t) q FORMAT JSON", "[[1,2]]",
          "[[1,2]]" },
        { "SELECT t.a FROM u JOIN u t ON t.id = u.id ORDER BY t.id DESC",
          "[4,null,3]", "[4,3]" },
        { "VALUES (1), (NULL), (2)", "[1,null,2]", "[1,2]" },
        { "TABLE w", "[7]", "[7]" }, { "(TABLE w) ORDER BY 1 LIMIT 1", "[7]",
                                       "[7]" },
        { "WITH q AS (SELECT a FROM u WHERE id = 1) SELECT a FROM q", "[3]",
          "[3]" },
        { "(SELECT 1 FROM t) UNION ALL (SELECT 2 FROM t)", "[1,2]", "[1,2]" },
        { "(SELECT 1 FROM t) UNION ALL SELECT NULL FROM t", "[1,null]",
          "[1]" },
        { "(SELECT a FROM u) EXCEPT (SELECT 3 FROM t) ORDER BY 1", "[null,4]",
          "[4]" },
        { "(SELECT j FROM t) INTERSECT (SELECT j FROM t) FORMAT JSON",
          "[[1,2]]", "[[1,2]]" },
        { "(SELECT a FROM u) ORDER BY 1 DESC NULLS LAST LIMIT 1", "[4]",
          "[4]" },
        { "(SELECT a FROM u WHERE a > 3) OFFSET 0 ROWS", "[4]", "[4]" }
    };

    // the members, and the object with each of the null clauses
    private static final String[][] objects = {
        { "", "{}", "{}" }, { "'a': 1", "{\"a\":1}", "{\"a\":1}" },
        { "'a': NULL, 'b': 1", "{\"a\":null,\"b\":1}", "{\"b\":1}" },
        { "KEY 'a' VALUE NULL, 'b' VALUE 1", "{\"a\":null,\"b\":1}",
          "{\"b\":1}" }, { "key: 1", "{\"k\":1}", "{\"k\":1}" },
        { "key VALUE 1", "{\"k\":1}", "{\"k\":1}" },
        { "KEY key VALUE 1", "{\"k\":1}", "{\"k\":1}" },
        { "t.key: 1, format: 2, returning: 3", "{\"k\":1,\"f\":2,\"r\":3}",
          "{\"k\":1,\"f\":2,\"r\":3}" },
        { "'a': j, 'b': j FORMAT JSON", "{\"a\":\"[1,2]\",\"b\":[1,2]}",
          "{\"a\":\"[1,2]\",\"b\":[1,2]}" },
        { "KEY 'a' VALUE j FORMAT JSON, 'b': n FORMAT JSON",
          "{\"a\":[1,2],\"b\":null}", "{\"a\":[1,2]}" },
        { "'a': (SELECT MAX(a) FROM u), 'b': JSON_ARRAY(SELECT a FROM u ORDER"
          + " BY id)", "{\"a\":4,\"b\":[3,null,4]}",
          "{\"a\":4,\"b\":[3,null,4]}" }
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:jsonsyntaxtest",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t(k INT, key VARCHAR(5), format VARCHAR(5),"
                   + " returning VARCHAR(5), j VARCHAR(30), n VARCHAR(5))");
        st.execute("INSERT INTO t VALUES (1, 'k', 'f', 'r', '[1,2]', NULL)");
        st.execute("CREATE TABLE u(id INT, a INT)");
        st.execute("INSERT INTO u VALUES (1, 3), (2, NULL), (3, 4)");
        st.execute("CREATE TABLE w(a INT)");
        st.execute("INSERT INTO w VALUES (7)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private String query(String sql) throws SQLException {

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

    private void assertFails(String sql) {

        try {
            query(sql);
            fail(sql);
        } catch (SQLException e) {
            assertTrue(sql + " " + e, e.getSQLState().startsWith("42"));
        }
    }

    /** the clauses in all combinations */
    private void check(
            String function,
            String[][] list,
            String[] unique) throws SQLException {

        for (String[] e : list) {
            for (String nulls : new String[]{ "", " NULL ON NULL",
                                              " ABSENT ON NULL" }) {
                for (String keys : unique) {
                    for (String type : new String[]{
                        "", " RETURNING VARCHAR(100)", " RETURNING CLOB",
                        " RETURNING CHARACTER VARYING(99)",
                        " RETURNING LONGVARCHAR" }) {
                        String sql = function + "(" + e[0] + nulls + keys
                                     + type + ")";
                        String expected = nulls.contains("ABSENT")
                                          ? e[2]
                                          : e[1];

                        assertEquals(sql, expected,
                                     query("SELECT " + sql + " FROM t"));
                        assertEquals(sql, "[" + expected + ",1]",
                                     query("SELECT JSON_ARRAY(" + sql
                                           + ", 1) FROM t"));

                        try (PreparedStatement ps =
                                connection.prepareStatement("SELECT " + sql
                                    + " FROM t WHERE k = ?")) {
                            ps.setInt(1, 1);

                            ResultSet rs = ps.executeQuery();

                            rs.next();
                            assertEquals(sql, expected, rs.getString(1));
                        }
                    }
                }
            }
        }
    }

    public void testArray() throws Exception {
        check("JSON_ARRAY", arrays, new String[]{ "" });
    }

    public void testObject() throws Exception {
        check("JSON_OBJECT", objects,
              new String[]{ "", " WITH UNIQUE", " WITH UNIQUE KEYS",
                            " WITHOUT UNIQUE", " WITHOUT UNIQUE KEYS" });
    }

    public void testAggregates() throws Exception {

        String[][] values = {
            { "a", "[3,null,4]", "[3,4]" },
            { "a FORMAT JSON", "[3,null,4]", "[3,4]" },
            { "'[' || a || ']'", "[\"[3]\",null,\"[4]\"]",
              "[\"[3]\",\"[4]\"]" },
            { "'[' || a || ']' FORMAT JSON", "[[3],null,[4]]", "[[3],[4]]" },
            { "JSON_ARRAY(a)", "[[3],[null],[4]]", "[[3],[null],[4]]" }
        };

        for (String[] value : values) {
            for (String order : new String[]{ "", " ORDER BY id" }) {
                for (String type : new String[]{ "", " RETURNING CLOB",
                                                 " RETURNING VARCHAR(50)" }) {
                    String sql = "SELECT JSON_ARRAYAGG(" + value[0] + order;

                    assertEquals(sql, value[2], query(sql + type
                                                      + ") FROM u"));
                    assertEquals(sql, value[1],
                                 query(sql + " NULL ON NULL" + type
                                       + ") FROM u"));
                    assertEquals(sql, value[2],
                                 query(sql + " ABSENT ON NULL" + type
                                       + ") FROM u"));
                }
            }

            for (String name : new String[]{ "id: ", "id VALUE ",
                                             "KEY id VALUE " }) {
                for (String nulls : new String[]{ "", " NULL ON NULL",
                                                  " ABSENT ON NULL" }) {
                    StringBuilder expected = new StringBuilder("{");
                    String[]      items    =
                        value[1].substring(1, value[1].length() - 1).split(",");

                    for (int i = 0; i < 3; i++) {
                        if (nulls.contains("ABSENT")
                                && items[i].equals("null")) {
                            continue;
                        }

                        expected.append(expected.length() == 1
                                        ? ""
                                        : ",").append('"').append(
                                            i + 1).append("\":").append(
                                            items[i]);
                    }

                    String sql = "SELECT JSON_OBJECTAGG(" + name + value[0]
                                 + nulls + " WITH UNIQUE KEYS RETURNING"
                                 + " CLOB) FROM u";

                    assertEquals(sql, expected + "}", query(sql));
                }
            }
        }
    }

    /** the words that are not reserved */
    public void testAliases() throws Exception {

        assertEquals("1", query("SELECT format.k FROM t format"));
        assertEquals("1", query("SELECT returning.k FROM t returning"));
        assertEquals("1", query("SELECT format.k FROM t AS format"));
        assertEquals("1", query("SELECT format.a FROM t format(a, b, c, d, e,"
                                + " f)"));
        assertEquals("1", query("SELECT returning.k FROM t returning JOIN w ON"
                                + " 1 = 1"));
        assertEquals("[\"f\"]", query("SELECT JSON_ARRAY(format) FROM t format"
                                      + " WHERE format.k = 1"));
    }

    public void testErrors() throws Exception {

        for (String sql : new String[] {
            "JSON_ARRAY(1 2)", "JSON_ARRAY(1, )", "JSON_ARRAY(, 1)",
            "JSON_ARRAY(1 NULL ON NULL ABSENT ON NULL)",
            "JSON_ARRAY(1 NULL ON)", "JSON_ARRAY(1 NULL)",
            "JSON_ARRAY(1 RETURNING INT)", "JSON_ARRAY(RETURNING BLOB)",
            "JSON_ARRAY(1 FORMAT)", "JSON_ARRAY(1 FORMAT XML)",
            "JSON_ARRAY(1 WITH UNIQUE KEYS)", "JSON_ARRAY(WITH UNIQUE KEYS)",
            "JSON_ARRAY(SELECT a FROM u, 1)", "JSON_ARRAY(1, SELECT a FROM u)",
            "JSON_ARRAY((1 + ) * 2)", "JSON_ARRAY(x)", "JSON_ARRAY(TABLE x)",
            "JSON_ARRAY(SELECT a, id FROM u)", "JSON_ARRAY",
            "JSON_OBJECT('a': 1 'b': 2)", "JSON_OBJECT('a', 1)",
            "JSON_OBJECT('a': 1, )", "JSON_OBJECT(KEY 'a': 1)",
            "JSON_OBJECT('a')", "JSON_OBJECT('a': )",
            "JSON_OBJECT(JSON_ARRAY(): 1)", "JSON_OBJECT(SELECT a FROM u)",
            "JSON_OBJECT('a': 1 WITH UNIQUE KEYS NULL ON NULL)",
            "JSON_ARRAYAGG()", "JSON_ARRAYAGG(a, a)", "JSON_OBJECTAGG()",
            "JSON_OBJECTAGG('a': 1, 'b': 2)", "JSON_OBJECTAGG(KEY 'a': 1)"
        }) {
            assertFails("SELECT " + sql + " FROM t");
        }
    }
}
