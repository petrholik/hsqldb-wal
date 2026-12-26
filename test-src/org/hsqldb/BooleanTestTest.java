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

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * IS [ NOT ] TRUE, FALSE or UNKNOWN is TRUE or FALSE for all values, including
 * NULL.
 */
@ForSubject(ExpressionLogical.class)
public class BooleanTestTest extends TestCase {

    private static final String[] operands = {
        "b", "c", "(b)", "(b AND c)", "(b OR c)", "(NOT b)", "(x > 1)",
        "(x = y)", "(b = c)", "(b IS NULL)", "(b IS TRUE)", "(b IS NOT TRUE)",
        "(x IN (1, NULL))", "(x NOT IN (SELECT i FROM f))",
        "(x BETWEEN 1 AND y)", "(s LIKE 'a%')",
        "(EXISTS (SELECT 1 FROM f WHERE i = x))",
        "(SELECT b FROM t q WHERE q.id = t.id)", "COALESCE(b, c)",
        "CASE WHEN x = 1 THEN b ELSE c END", "CAST(s2 AS BOOLEAN)",
        "NULLIF(b, c)", "TRUE", "FALSE", "CAST(NULL AS BOOLEAN)"
    };

    // the results for TRUE, FALSE and NULL
    private static final String[][] tests = {
        { " IS TRUE", "TFF" }, { " IS NOT TRUE", "FTT" },
        { " IS FALSE", "FTF" }, { " IS NOT FALSE", "TFT" },
        { " IS UNKNOWN", "FFT" }, { " IS NOT UNKNOWN", "TTF" }
    };

    private File       dir;
    private String     url;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("booleantest").toFile();
        url = "jdbc:hsqldb:file:" + dir + "/db";

        open();
        st.execute("CREATE TABLE f(i INT)");
        st.execute("INSERT INTO f VALUES (1), (3)");
        st.execute("CREATE TABLE t(id INT PRIMARY KEY, b BOOLEAN, c BOOLEAN,"
                   + " x INT, y INT, s VARCHAR(10), s2 VARCHAR(10))");
        st.execute("INSERT INTO t VALUES (1, TRUE, TRUE, 1, 1, 'a', 'true'),"
                   + " (2, TRUE, FALSE, 1, 2, 'b', 'false'),"
                   + " (3, TRUE, NULL, 2, NULL, 'abc', NULL),"
                   + " (4, FALSE, TRUE, 3, 3, NULL, 'true'),"
                   + " (5, FALSE, FALSE, 3, 1, 'ba', 'false'),"
                   + " (6, FALSE, NULL, NULL, 1, '', NULL),"
                   + " (7, NULL, TRUE, 4, 4, 'ab', 'true'),"
                   + " (8, NULL, FALSE, 5, 4, 'a', 'false'),"
                   + " (9, NULL, NULL, NULL, NULL, NULL, NULL)");
    }

    protected void tearDown() throws Exception {

        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        connection = DriverManager.getConnection(url, "SA", "");
        st         = connection.createStatement();
    }

    private List<Integer> ids(String sql) throws SQLException {

        List<Integer> list = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                list.add(rs.getInt(1));
            }
        }

        return list;
    }

    private static boolean result(String[] test, Object value) {

        int index = value == null
                    ? 2
                    : (Boolean) value
                      ? 0
                      : 1;

        return test[1].charAt(index) == 'T';
    }

    private Map<Integer, Object> values(String operand) throws SQLException {

        Map<Integer, Object> values = new TreeMap<>();

        try (ResultSet rs = st.executeQuery("SELECT id, " + operand
                                            + " FROM t")) {
            while (rs.next()) {
                values.put(rs.getInt(1), rs.getObject(2));
            }
        }

        return values;
    }

    public void testExpressions() throws Exception {

        for (int index = 0; index < 2; index++) {
            for (String operand : operands) {
                Map<Integer, Object> values = values(operand);

                for (String[] test : tests) {
                    for (String not : new String[]{ "", "NOT " }) {
                        check(operand, not + operand + test[0], test,
                              not.isEmpty(), values);
                    }
                }
            }

            st.execute("CREATE INDEX IF NOT EXISTS ib ON t(b)");
            st.execute("CREATE INDEX IF NOT EXISTS ic ON t(c, b)");
        }
    }

    private void check(
            String operand,
            String sql,
            String[] test,
            boolean expected,
            Map<Integer, Object> values)
            throws SQLException {

        List<Integer> accepted = new ArrayList<>();
        List<Integer> refused  = new ArrayList<>();

        for (Map.Entry<Integer, Object> entry : values.entrySet()) {
            (result(test, entry.getValue()) == expected
             ? accepted
             : refused).add(entry.getKey());
        }

        try (ResultSet rs = st.executeQuery("SELECT id, " + sql + ", (" + sql
                                            + ") IS NULL FROM t")) {
            assertEquals(sql, Types.BOOLEAN, rs.getMetaData().getColumnType(2));

            while (rs.next()) {
                assertEquals(sql, accepted.contains(rs.getInt(1)),
                             rs.getObject(2));
                assertFalse(sql, rs.getBoolean(3));
            }
        }

        // the values that are TRUE and those that are not
        String[] queries = {
            "SELECT id FROM t WHERE # ORDER BY id",
            "SELECT id FROM t WHERE # AND id > 0 ORDER BY id",
            "SELECT id FROM t WHERE (#) = TRUE ORDER BY id",
            "SELECT id FROM t WHERE # OR id = 77 ORDER BY id",
            "SELECT id FROM t WHERE CASE WHEN # THEN 1 END = 1 ORDER BY id",
            "SELECT id FROM t GROUP BY id, b, c, x, y, s, s2 HAVING #"
            + " ORDER BY id",
            "SELECT t.id FROM f RIGHT JOIN t ON # AND i = 1 WHERE i = 1"
            + " ORDER BY t.id",
            "SELECT t.id FROM t LEFT JOIN f ON # AND i = 1 WHERE i IS NOT NULL"
            + " ORDER BY t.id",
            "SELECT DISTINCT t.id FROM f, t WHERE # ORDER BY t.id",
            "SELECT id FROM (SELECT * FROM t) t WHERE # ORDER BY id"
        };

        for (String query : queries) {
            if (query.contains("GROUP BY") && sql.contains("t.id")) {
                continue;
            }

            assertEquals(query + ": " + sql, accepted,
                         ids(query.replace("#", sql)));
        }

        assertEquals(sql, refused,
                     ids("SELECT id FROM t WHERE NOT (" + sql
                         + ") ORDER BY id"));

        try (ResultSet rs = st.executeQuery(
                "SELECT COUNT(*) FROM t WHERE " + sql)) {
            rs.next();
            assertEquals(sql, accepted.size(), rs.getInt(1));
        }
    }

    public void testParameters() throws Exception {

        for (String[] test : tests) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT (CAST(? AS BOOLEAN))" + test[0] + ", (b = ?)"
                    + test[0] + " FROM t WHERE id = 1")) {
                for (Object value : new Object[]{ true, false, null }) {
                    ps.setObject(1, value);
                    ps.setObject(2, value);

                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        assertEquals(test[0] + value, result(test, value),
                                     rs.getObject(1));
                        assertEquals(test[0] + value, result(test, value),
                                     rs.getObject(2));
                    }
                }
            }

            if (test[0].endsWith("UNKNOWN")) {
                continue;
            }

            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT COUNT(*) FROM t WHERE ?" + test[0])) {
                for (Object value : new Object[]{ true, false, null }) {
                    ps.setObject(1, value);

                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        assertEquals(test[0] + value, result(test, value)
                                                      ? 9
                                                      : 0, rs.getInt(1));
                    }
                }
            }
        }
    }

    /** two different expressions, although the TRUE values are the same */
    public void testGroups() throws Exception {

        try (ResultSet rs = st.executeQuery(
                "SELECT b IS TRUE, COUNT(*) FROM t GROUP BY b IS TRUE"
                + " ORDER BY 1")) {
            rs.next();
            assertEquals(false, rs.getObject(1));
            assertEquals(6, rs.getInt(2));
            rs.next();
            assertEquals(true, rs.getObject(1));
            assertEquals(3, rs.getInt(2));
            assertFalse(rs.next());
        }

        for (String[] pair : new String[][]{ { "b IS TRUE", "b = TRUE" },
                                             { "b = TRUE", "b IS TRUE" },
                                             { "b IS TRUE", "b IS FALSE" } }) {
            try {
                st.executeQuery("SELECT " + pair[1] + " FROM t GROUP BY "
                                + pair[0]);
                fail(pair[0] + " " + pair[1]);
            } catch (SQLException e) {
                assertEquals(pair[1], "42574", e.getSQLState());
            }
        }
    }

    /** the expressions that are stored in the database */
    public void testStored() throws Exception {

        List<String> names = new ArrayList<>();

        for (String operand : new String[]{ "b", "(b AND c)", "(x > 1)" }) {
            for (String[] test : tests) {
                for (String not : new String[]{ "", "NOT " }) {
                    names.add(not + operand + test[0]);
                }
            }
        }

        for (int i = 0; i < names.size(); i++) {
            String sql = names.get(i);

            st.execute("CREATE TABLE a" + i + "(id INT, b BOOLEAN, c BOOLEAN,"
                       + " x INT, y INT, s VARCHAR(10), s2 VARCHAR(10),"
                       + " g BOOLEAN GENERATED ALWAYS AS (" + sql
                       + "), CHECK (" + sql + " OR id < 0))");
            st.execute("CREATE VIEW v" + i + " AS SELECT id, " + sql
                       + " AS g FROM t WHERE " + sql);
            st.execute("CREATE FUNCTION f" + i + "(b BOOLEAN, c BOOLEAN,"
                       + " x INT) RETURNS BOOLEAN BEGIN ATOMIC IF " + sql
                       + " THEN RETURN TRUE; ELSE RETURN FALSE; END IF; END");
            st.execute("CREATE FUNCTION r" + i + "(b BOOLEAN, c BOOLEAN,"
                       + " x INT) RETURNS BOOLEAN RETURN (" + sql + ")");
            st.execute("CREATE TABLE l" + i + "(id INT)");
            st.execute("CREATE TRIGGER tr" + i + " AFTER INSERT ON a" + i
                       + " REFERENCING NEW ROW AS n FOR EACH ROW WHEN ("
                       + sql.replaceAll("\\b([bcx])\\b", "n.$1") + ") INSERT"
                       + " INTO l" + i + " VALUES n.id");
        }

        for (int run = 0; run < 3; run++) {
            for (int i = 0; i < names.size(); i++) {
                checkStored(names.get(i), i);
            }

            st.execute(run == 0
                       ? "SHUTDOWN"
                       : "SHUTDOWN SCRIPT");
            open();
        }
    }

    private void checkStored(String sql, int i) throws SQLException {

        List<Integer> accepted = ids("SELECT id FROM t WHERE " + sql
                                     + " ORDER BY id");

        assertEquals(sql, accepted, ids("SELECT id FROM v" + i
                                        + " WHERE g ORDER BY id"));
        st.execute("DELETE FROM a" + i);
        st.execute("DELETE FROM l" + i);

        for (int id = 1; id < 10; id++) {
            String insert = "INSERT INTO a" + i + "(id, b, c, x, y, s, s2)"
                            + " SELECT id, b, c, x, y, s, s2 FROM t"
                            + " WHERE id = " + id;

            try {
                st.execute(insert);
                assertTrue(sql, accepted.contains(id));
            } catch (SQLException e) {
                assertEquals(sql, "23513", e.getSQLState());
                assertFalse(sql, accepted.contains(id));
            }
        }

        assertEquals(sql, accepted, ids("SELECT id FROM l" + i
                                        + " ORDER BY id"));
        st.execute("INSERT INTO a" + i + "(id, b, c, x, y, s, s2)"
                   + " SELECT -id, b, c, x, y, s, s2 FROM t WHERE id > 0");
        assertEquals(sql, accepted, ids("SELECT -id FROM a" + i
                                        + " WHERE g AND id < 0 ORDER BY 1"));

        for (String function : new String[]{ "f", "r" }) {
            assertEquals(sql, accepted,
                         ids("SELECT id FROM t WHERE " + function + i
                             + "(b, c, x) ORDER BY id"));
        }

        try (ResultSet rs = st.executeQuery("CALL f" + i
                + "(NULL, NULL, NULL)")) {
            rs.next();
            assertEquals(sql, accepted.contains(9), rs.getObject(1));
        }
    }

    /** the values which are converted to BOOLEAN, as for = TRUE */
    public void testTypes() throws Exception {

        st.execute("CREATE TABLE o(id INT, n INT, c CHAR(6), v VARCHAR(6),"
                   + " t BIT(1))");
        st.execute("INSERT INTO o VALUES (1, 1, 'true', 'true', B'1'),"
                   + " (2, 0, 'false', 'false', B'0'),"
                   + " (3, NULL, NULL, NULL, NULL)");

        for (String column : new String[]{ "n", "c", "v", "t" }) {
            for (String[] test : tests) {
                try (ResultSet rs = st.executeQuery(
                        "SELECT id, " + column + test[0] + ", (" + column + ")"
                        + test[0] + " FROM o ORDER BY id")) {
                    for (Object value : new Object[]{ true, false, null }) {
                        rs.next();
                        assertEquals(column + test[0] + value,
                                     result(test, value), rs.getObject(2));
                        assertEquals(column + test[0] + value,
                                     result(test, value), rs.getObject(3));
                    }
                }
            }
        }

        try (ResultSet rs = st.executeQuery(
                "VALUES (NULL IS TRUE, NULL IS NOT TRUE, NULL IS FALSE,"
                + " NULL IS NOT FALSE, NULL IS UNKNOWN)")) {
            rs.next();
            assertEquals(false, rs.getObject(1));
            assertEquals(true, rs.getObject(2));
            assertEquals(false, rs.getObject(3));
            assertEquals(true, rs.getObject(4));
            assertEquals(true, rs.getObject(5));
        }
    }

    /** the index is used as for b = TRUE */
    public void testIndex() throws Exception {

        st.execute("CREATE INDEX ib ON t(b)");

        for (String condition : new String[]{ "b IS TRUE", "b IS FALSE",
                                              "id > 0 AND b IS FALSE" }) {
            StringBuilder sb = new StringBuilder();

            try (ResultSet rs = st.executeQuery(
                    "EXPLAIN PLAN FOR SELECT * FROM t WHERE " + condition)) {
                while (rs.next()) {
                    sb.append(rs.getString(1)).append('\n');
                }
            }

            assertTrue(sb.toString(), sb.indexOf("INDEX PRED") > 0);
        }
    }
}
