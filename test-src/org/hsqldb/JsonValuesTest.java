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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Values of all types and NULL in each JSON function.
 */
@ForSubject(ExpressionJSON.class)
public class JsonValuesTest extends TestCase {

    // the type, the SQL value, and the value in JSON
    private static final Object[][] types = {
        { "INT", "-12", new BigDecimal("-12") },
        { "TINYINT", "1", new BigDecimal("1") },
        { "BIGINT", "9223372036854775807",
          new BigDecimal("9223372036854775807") },
        { "DECIMAL(10,3)", "1.250", new BigDecimal("1.250") },
        { "DECIMAL(40)", "1234567890123456789012345678901234567890",
          new BigDecimal("1234567890123456789012345678901234567890") },
        { "DOUBLE", "1.5E0", new BigDecimal("1.5E0") },
        { "DOUBLE", "1E-300", new BigDecimal("1.0E-300") },
        { "BOOLEAN", "TRUE", Boolean.TRUE },
        { "BOOLEAN", "FALSE", Boolean.FALSE },
        { "VARCHAR(20)", "'a\"b\\'", "a\"b\\" },
        { "VARCHAR(20)", "''", "" }, { "CHAR(4)", "'ab'", "ab  " },
        { "CLOB", "'clob \"text\"'", "clob \"text\"" }, { "CLOB", "''", "" },
        { "DATE", "DATE '2024-01-02'", "2024-01-02" },
        { "TIME(0)", "TIME '13:02:03'", "13:02:03" },
        { "TIMESTAMP(3)", "TIMESTAMP '2024-01-02 03:04:05.678'",
          "2024-01-02 03:04:05.678" },
        { "TIMESTAMP(0) WITH TIME ZONE", "TIMESTAMP '2024-01-02 03:04:05+1:00'",
          "2024-01-02 03:04:05+1:00" },
        { "INTERVAL DAY TO MINUTE", "INTERVAL '1 02:03' DAY TO MINUTE",
          "1 02:03" },
        { "VARBINARY(10)", "X'0aff'", "0aff" }, { "BLOB", "X'0b'", "0b" },
        { "BIT VARYING(8)", "B'101'", "101" },
        { "UUID", "X'0000000000000000000000000000000a'",
          "00000000-0000-0000-0000-00000000000a" },
        { "INT ARRAY", "ARRAY[1, NULL, 3]",
          Arrays.asList(new BigDecimal(1), null, new BigDecimal(3)) },
        { "INT ARRAY", "CAST(ARRAY[] AS INT ARRAY)", Arrays.asList() },
        { "VARCHAR(5) ARRAY",
          "ARRAY[CAST('a\\' AS VARCHAR(5)), '\"', '']",
          Arrays.asList("a\\", "\"", "") }
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:jsonvaluestest",
            "SA",
            "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private String queryString(String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(sql, rs.next());

            String value = rs.getString(1);

            assertFalse(sql, rs.next());

            return value;
        } catch (SQLException e) {
            throw new SQLException(sql, e.getSQLState(), e);
        }
    }

    private Object query(String sql) throws SQLException {
        return JsonParser.parse(queryString(sql));
    }

    private void assertObject(
            String sql,
            List<?> keys,
            List<?> values) throws SQLException {

        JsonParser.Members members = (JsonParser.Members) query(sql);

        assertEquals(sql, keys, members.keys);
        assertEquals(sql, values, members.values);
    }

    private static List<Object> list(Object... values) {
        return Arrays.asList(values);
    }

    /** rows with the value, NULL and the value again */
    public void testTypes() throws Exception {

        for (Object[] type : types) {
            Object  v     = type[2];
            boolean noAgg = v instanceof List || type[0].equals("CLOB")
                            || type[0].equals("BLOB");

            st.execute("CREATE TABLE t(id INT, v " + type[0] + ")");
            st.execute("INSERT INTO t VALUES (1, " + type[1] + "), (2, NULL),"
                       + " (3, " + type[1] + ")");

            // a column and an expression
            for (String e : new String[]{ "v", "COALESCE(v, v)",
                                          "CAST(v AS " + type[0] + ")" }) {
                for (String nulls : new String[]{ "", " NULL ON NULL",
                                                  " ABSENT ON NULL" }) {
                    boolean  absent = nulls.contains("ABSENT");
                    String   from   = nulls + ") FROM t WHERE id = ";
                    Object[] row    = absent
                                      ? new Object[]{}
                                      : new Object[]{ null, null };

                    assertEquals(list(v, v), query(
                        "SELECT JSON_ARRAY(" + e + ", " + e + from + 1));
                    assertEquals(list(row), query(
                        "SELECT JSON_ARRAY(" + e + ", " + e + from + 2));
                    assertObject("SELECT JSON_OBJECT('a': " + e
                                 + ", KEY 'b' VALUE " + e + from + 1,
                                 list("a", "b"), list(v, v));
                    assertObject("SELECT JSON_OBJECT('a': " + e
                                 + ", KEY 'b' VALUE " + e + from + 2,
                                 absent
                                 ? list()
                                 : list("a", "b"), list(row));

                    // of three rows
                    List<Object> all = absent
                                       ? list(v, v)
                                       : list(v, null, v);

                    assertEquals(all, query("VALUES JSON_ARRAY(SELECT " + e
                                            + " FROM t ORDER BY id" + nulls
                                            + ")"));

                    if (noAgg) {
                        continue;
                    }

                    assertObject("SELECT JSON_OBJECTAGG(id: " + e + nulls
                                 + ") FROM t", absent
                                               ? list("1", "3")
                                               : list("1", "2", "3"), all);

                    // ABSENT ON NULL is the default
                    assertEquals(nulls.contains("NULL ON")
                                 ? all
                                 : list(v, v),
                                 query("SELECT JSON_ARRAYAGG(" + e
                                       + " ORDER BY id" + nulls + ") FROM t"));
                }
            }

            // as a key
            if (!(v instanceof List)) {
                String key = v instanceof BigDecimal || v instanceof Boolean
                             ? queryString("SELECT CAST(v AS VARCHAR(60)) FROM"
                                           + " t WHERE id = 1")
                             : (String) v;

                assertObject("SELECT JSON_OBJECT(v: v) FROM t WHERE id = 1",
                             list(key), list(v));

                if (!noAgg) {
                    assertObject("SELECT JSON_OBJECTAGG(v: id) FROM t",
                                 list(key, key),
                                 list(new BigDecimal(1), new BigDecimal(3)));
                }
            }

            // a parameter
            if (!noAgg) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "SELECT JSON_ARRAY(CAST(? AS " + type[0]
                        + "), v) FROM t WHERE id = 3")) {
                    ps.setObject(1, null);

                    ResultSet rs = ps.executeQuery();

                    rs.next();
                    assertEquals(list(null, v),
                                 JsonParser.parse(rs.getString(1)));
                }
            }

            st.execute("DROP TABLE t");
        }
    }

    /** JSON has no such numbers */
    public void testDoubleNaN() throws Exception {

        st.execute("SET DATABASE SQL DOUBLE NAN FALSE");
        assertEquals(list("Infinity", "-Infinity", "NaN"),
                     query("VALUES JSON_ARRAY(1E0/0, -1E0/0, 0E0/0E0)"));
    }

    public void testRows() throws Exception {
        assertEquals(list(list(new BigDecimal(1), "a\\", null), true),
                     query("VALUES JSON_ARRAY(ROW(1, 'a\\', CAST(NULL AS INT)),"
                           + " TRUE)"));
    }

    public void testNullLiteral() throws Exception {

        BigDecimal one = new BigDecimal(1);

        assertEquals(list(one, null), query("VALUES JSON_ARRAY(1, NULL)"));
        assertEquals(list(one, null, one),
                     query("VALUES JSON_ARRAY(1, NULL, 1 NULL ON NULL)"));
        assertEquals(list(one, one),
                     query("VALUES JSON_ARRAY(1, NULL, 1 ABSENT ON NULL)"));
        assertObject("VALUES JSON_OBJECT('a': NULL, 'b': 1)", list("a", "b"),
                     list(null, one));
        assertObject("VALUES JSON_OBJECT('a': NULL, 'b': 1 ABSENT ON NULL)",
                     list("b"), list(one));
        assertEquals(list((Object) null),
                     query("VALUES JSON_ARRAY(SELECT NULL FROM (VALUES (1)))"));
    }

    /** an object cannot have a member without a name */
    public void testNullKey() throws Exception {

        for (String sql : new String[]{
            "VALUES JSON_OBJECT(CAST(NULL AS INT): 1)",
            "VALUES JSON_OBJECT('a': 1, CAST(NULL AS VARCHAR(5)): 1)",
            "VALUES JSON_OBJECT(CAST(NULL AS VARCHAR(5)): NULL ABSENT ON NULL)"
        }) {
            try {
                queryString(sql);
                fail(sql);
            } catch (SQLException e) {
                assertEquals("22004", e.getSQLState());
            }
        }

        // these rows are skipped
        st.execute("CREATE TABLE t(k VARCHAR(5), v INT)");
        st.execute("INSERT INTO t VALUES ('a', 1), (NULL, 2), ('b', NULL)");
        assertObject("SELECT JSON_OBJECTAGG(k: v) FROM t", list("a", "b"),
                     list(new BigDecimal(1), null));
        assertObject("SELECT JSON_OBJECTAGG(k: v) FROM t WHERE v = 2", list(),
                     list());
    }

    /** the result of an aggregate function without rows is NULL */
    public void testNoRows() throws Exception {

        st.execute("CREATE TABLE t(g INT, v INT)");
        st.execute("INSERT INTO t VALUES (1, 5)");

        for (String nulls : new String[]{ "", " NULL ON NULL",
                                          " ABSENT ON NULL" }) {
            assertNull(queryString("SELECT JSON_ARRAYAGG(v" + nulls
                                   + ") FROM t WHERE g = 2"));
            assertNull(queryString("SELECT JSON_OBJECTAGG(g: v" + nulls
                                   + ") FROM t WHERE g = 2"));
            assertEquals("[5]", queryString("SELECT JSON_ARRAYAGG(v" + nulls
                                            + ") FROM t GROUP BY g"));
            assertEquals("[]", queryString("VALUES JSON_ARRAY(SELECT v FROM t"
                                           + " WHERE g = 2" + nulls + ")"));
        }

        assertEquals("[]", queryString("VALUES JSON_ARRAY()"));
        assertEquals("{}", queryString("VALUES JSON_OBJECT()"));
    }

    /** the results of other functions are not strings */
    public void testNested() throws Exception {

        BigDecimal one = new BigDecimal(1);

        st.execute("CREATE TABLE t(id INT, v INT)");
        st.execute("INSERT INTO t VALUES (1, 1), (2, NULL)");
        assertEquals(list(list(one, null), "[1]"),
                     query("SELECT JSON_ARRAY(JSON_ARRAY(id, NULL), CAST("
                           + "JSON_ARRAY(id) AS VARCHAR(9))) FROM t WHERE id ="
                           + " 1"));
        assertEquals("[[\"v\"]=[1], [\"v\"]=[null]]".replace("\"", ""),
                     query("SELECT JSON_ARRAYAGG(JSON_OBJECT('v': v) ORDER BY"
                           + " id) FROM t").toString());
        assertObject("SELECT JSON_OBJECTAGG(id: JSON_ARRAY(v)) FROM t",
                     list("1", "2"), list(list(one), list((Object) null)));
        assertObject("SELECT JSON_OBJECT('a': JSON_ARRAYAGG(v), 'b':"
                     + " JSON_ARRAYAGG(v NULL ON NULL)) FROM t",
                     list("a", "b"), list(list(one), list(one, null)));

        // a function that is NULL
        assertObject("SELECT JSON_OBJECT('a': JSON_ARRAYAGG(v), 'b': COUNT(*))"
                     + " FROM t WHERE id > 5", list("a", "b"),
                     list(null, new BigDecimal(0)));
        assertObject("SELECT JSON_OBJECT('a': JSON_ARRAYAGG(v), 'b': 1 ABSENT"
                     + " ON NULL) FROM t WHERE id > 5", list("b"), list(one));

        // an expression that is a column of the result of GROUP BY
        assertEquals("[[1]]", queryString("SELECT JSON_ARRAY(JSON_ARRAY(id))"
                                          + " FROM t WHERE id = 1 GROUP BY"
                                          + " JSON_ARRAY(id)"));

        // a column of a query is a string
        for (String distinct : new String[]{ "", "DISTINCT " }) {
            assertEquals(list("[1]"),
                         query("SELECT JSON_ARRAY(j) FROM (SELECT " + distinct
                               + "JSON_ARRAY(id) AS j FROM t) q WHERE j ="
                               + " '[1]'"));
        }
    }

    public void testReturning() throws Exception {

        st.execute("CREATE TABLE t(id INT, c CLOB, v VARCHAR(20))");

        String json = "(1, 'a' NULL ON NULL RETURNING ";

        st.execute("INSERT INTO t VALUES (1, JSON_ARRAY" + json + "CLOB),"
                   + " JSON_ARRAY" + json + "VARCHAR(7)))");
        assertEquals("[1,\"a\"]", queryString("SELECT c FROM t"));
        assertEquals("[1,\"a\"]", queryString("SELECT v FROM t"));
        assertEquals("7", queryString("SELECT CHAR_LENGTH(JSON_ARRAY(id, 'a'"
                                      + " NULL ON NULL RETURNING CLOB)) FROM"
                                      + " t"));
        assertEquals("[[1]]",
                     queryString("SELECT JSON_ARRAY(JSON_ARRAY(id NULL ON NULL"
                                 + " RETURNING CLOB)) FROM t"));

        StringBuilder sb = new StringBuilder();

        // more than the maximum length of VARCHAR in memory
        for (int i = 0; i < 40000; i++) {
            sb.append(i % 10);
        }

        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE t SET c = ?")) {
            ps.setString(1, sb.toString());
            ps.executeUpdate();
        }

        try (ResultSet rs = st.executeQuery(
                "SELECT JSON_OBJECT('c': c NULL ON NULL RETURNING CLOB) FROM"
                + " t")) {
            rs.next();
            assertEquals("{\"c\":\"" + sb + "\"}", rs.getString(1));
            assertEquals(40008, rs.getClob(1).length());
        }

        try {
            queryString("SELECT JSON_ARRAY" + json + "VARCHAR(6)) FROM t");
            fail();
        } catch (SQLException e) {
            assertEquals("22001", e.getSQLState());
        }
    }

    /** two aggregates of functions with the same arguments */
    public void testSimilar() throws Exception {

        st.execute("CREATE TABLE t(id INT, v INT)");
        st.execute("INSERT INTO t VALUES (1, NULL)");

        List<String> list = new ArrayList<>();

        Collections.addAll(list, "JSON_ARRAY(id, v)", "JSON_OBJECT(id: v)",
                           "JSON_ARRAY(id, v ABSENT ON NULL)",
                           "JSON_OBJECT(id: v ABSENT ON NULL)",
                           "JSON_OBJECT(id: v ABSENT ON NULL WITH UNIQUE KEYS)",
                           "JSON_ARRAY(SELECT 1 FROM t)",
                           "JSON_ARRAY(JSON_ARRAY(SELECT 1 FROM t))");

        for (String e1 : list) {
            for (String e2 : list) {
                String v1 = queryString("SELECT MAX(" + e1 + ") FROM t");
                String v2 = queryString("SELECT MAX(" + e2 + ") FROM t");

                try (ResultSet rs = st.executeQuery(
                        "SELECT MAX(" + e1 + "), MAX(" + e2 + ") FROM t")) {
                    rs.next();
                    assertEquals(e1, v1, rs.getString(1));
                    assertEquals(e2, v2, rs.getString(2));
                }
            }
        }

        list.clear();
        Collections.addAll(list, "JSON_ARRAYAGG(id)", "JSON_ARRAYAGG(v)",
                           "JSON_ARRAYAGG(v NULL ON NULL)",
                           "JSON_OBJECTAGG(id: v)",
                           "JSON_OBJECTAGG(id: v ABSENT ON NULL)",
                           "JSON_OBJECTAGG(v: id)");

        for (String e1 : list) {
            for (String e2 : list) {
                String v1 = queryString("SELECT " + e1 + " FROM t");

                assertEquals(e1 + e2, v1,
                             queryString("SELECT " + e1 + " FROM t HAVING " + e2
                                         + " IS NOT NULL ORDER BY " + e2));
            }
        }
    }
}
