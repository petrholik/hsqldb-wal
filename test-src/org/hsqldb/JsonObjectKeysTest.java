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
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * All the members of JSON_OBJECT, with names from any expressions.
 */
@ForSubject(ExpressionJSON.class)
public class JsonObjectKeysTest extends TestCase {

    // expressions with the name for the first row, and for the second row
    private static final String[][] names = {
        { "a", "x", "v" }, { "b", "y", "w" }, { "t.b", "y", "w" },
        { "PUBLIC.t.a", "x", "v" }, { "n", "1", "2" }, { "m", "3", "4" },
        { "UPPER(a)", "X", "V" }, { "UPPER(b)", "Y", "W" },
        { "LOWER(a)", "x", "v" }, { "a || b", "xy", "vw" },
        { "b || a", "yx", "wv" }, { "n + m", "4", "6" }, { "m - n", "2", "2" },
        { "n - m", "-2", "-2" }, { "CAST(n AS VARCHAR(5))", "1", "2" },
        { "CAST(m AS VARCHAR(5))", "3", "4" }, { "f(n)", "11", "12" },
        { "f(m)", "13", "14" }, { "COALESCE(a, b)", "x", "v" },
        { "COALESCE(b, a)", "y", "w" }, { "CASE WHEN n = 1 THEN a ELSE b END",
                                          "x", "w" },
        { "CASE WHEN m = 1 THEN a ELSE b END", "y", "w" },
        { "(SELECT MAX(a) FROM t)", "x", "x" },
        { "(SELECT MAX(b) FROM t)", "y", "y" }, { "'a'", "a", "a" },
        { "'b'", "b", "b" }, { "1", "1", "1" }, { "DATE '2024-01-02'",
                                                  "2024-01-02", "2024-01-02" }
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:jsonobjectkeystest",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t(a VARCHAR(5), b VARCHAR(5), n INT, m INT)");
        st.execute("INSERT INTO t VALUES ('x', 'y', 1, 3), ('v', 'w', 2, 4)");
        st.execute("CREATE FUNCTION f(i INT) RETURNS INT RETURN i + 10");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    /** the object of each row */
    private void check(
            String sql,
            List<List<String>> keys,
            List<?> values) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            for (List<String> list : keys) {
                assertTrue(sql, rs.next());

                JsonParser.Members members =
                    (JsonParser.Members) JsonParser.parse(rs.getString(1));

                assertEquals(sql, list, members.keys);
                assertEquals(sql, values, members.values);
            }

            assertFalse(rs.next());
        } catch (SQLException e) {
            throw new SQLException(sql, e.getSQLState(), e);
        }
    }

    /** any two names, also the same */
    public void testTwoNames() throws Exception {

        List<Object> values = Arrays.asList(new BigDecimal(1),
                                            new BigDecimal(2));

        for (String[] e1 : names) {
            for (String[] e2 : names) {
                List<List<String>> keys = Arrays.asList(
                    Arrays.asList(e1[1], e2[1]),
                    Arrays.asList(e1[2], e2[2]));
                String sql = "SELECT JSON_OBJECT(" + e1[0] + ": 1, " + e2[0]
                             + ": 2) FROM t ORDER BY n";

                check(sql, keys, values);
                check("SELECT JSON_OBJECT(KEY " + e1[0] + " VALUE 1, " + e2[0]
                      + " VALUE 2 WITHOUT UNIQUE KEYS) FROM t ORDER BY n",
                      keys, values);

                boolean unique = !e1[1].equals(e2[1]) && !e1[2].equals(e2[2]);

                sql = "SELECT JSON_OBJECT(" + e1[0] + ": 1, " + e2[0]
                      + ": 2 WITH UNIQUE KEYS) FROM t ORDER BY n";

                try {
                    check(sql, keys, values);
                    assertTrue(sql, unique);
                } catch (SQLException e) {
                    assertFalse(sql, unique);
                    assertEquals("23505", e.getSQLState());
                }
            }
        }
    }

    public void testAllNames() throws Exception {

        StringBuilder sb     = new StringBuilder("SELECT JSON_OBJECT(");
        List<String>  first  = new ArrayList<>();
        List<String>  second = new ArrayList<>();
        List<Object>  values = new ArrayList<>();

        for (int i = 0; i < names.length; i++) {
            sb.append(i == 0
                      ? ""
                      : ", ").append(names[i][0]).append(": ").append(i);
            first.add(names[i][1]);
            second.add(names[i][2]);
            values.add(new BigDecimal(i));
        }

        check(sb + ") FROM t ORDER BY n", Arrays.asList(first, second), values);
    }

    /** the same columns of two tables, and of a query */
    public void testTables() throws Exception {

        List<Object> values = Arrays.asList(new BigDecimal(1),
                                            new BigDecimal(2));

        check("SELECT JSON_OBJECT(q.a: q.n, r.a: r.n) FROM t q, t r WHERE q.n ="
              + " 1 AND r.n = 2", Arrays.asList(Arrays.asList("x", "v")),
              values);
        check("SELECT JSON_OBJECT(q.a: 1, q.b: 2) FROM (SELECT DISTINCT a, b"
              + " FROM t WHERE n = 1) q",
              Arrays.asList(Arrays.asList("x", "y")), values);
        check("SELECT JSON_OBJECT(a: 1, b: 2) FROM t WHERE n = 1 GROUP BY a, b",
              Arrays.asList(Arrays.asList("x", "y")), values);
        check("SELECT JSON_OBJECT(MIN(a): 1, MIN(b): 2, MAX(a): 1, MAX(b): 2)"
              + " FROM t", Arrays.asList(Arrays.asList("v", "w", "x", "y")),
              Arrays.asList(new BigDecimal(1), new BigDecimal(2),
                            new BigDecimal(1), new BigDecimal(2)));
        st.execute("CREATE VIEW v AS SELECT JSON_OBJECT(a: 1, b: 2) AS j FROM t"
                   + " WHERE n = 2");
        check("SELECT j FROM v", Arrays.asList(Arrays.asList("v", "w")),
              values);
    }

    public void testAggregate() throws Exception {

        for (String[] name : names) {
            check("SELECT JSON_OBJECTAGG(" + name[0] + ": n) FROM t",
                  Arrays.asList(Arrays.asList(name[1], name[2])),
                  Arrays.asList(new BigDecimal(1), new BigDecimal(2)));
        }
    }

    public void testParameters() throws Exception {

        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT JSON_OBJECT(CAST(? AS VARCHAR(5)): CAST(? AS INT),"
                + " CAST(? AS VARCHAR(5)): CAST(? AS INT) WITH UNIQUE KEYS)"
                + " FROM t WHERE n = 1")) {
            ps.setString(1, "p");
            ps.setInt(2, 1);
            ps.setString(3, "q");
            ps.setInt(4, 2);

            ResultSet rs = ps.executeQuery();

            rs.next();
            assertEquals("{\"p\":1,\"q\":2}", rs.getString(1));
            ps.setString(3, "p");

            try {
                ps.executeQuery();
                fail();
            } catch (SQLException e) {
                assertEquals("23505", e.getSQLState());
            }
        }
    }
}
