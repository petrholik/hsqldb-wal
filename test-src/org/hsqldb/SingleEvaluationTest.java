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
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.lib.HashSet;
import org.hsqldb.persist.HsqlDatabaseProperties;

import junit.framework.TestCase;

/**
 * The arguments of GREATEST, LEAST, COALESCE, IFNULL, NVL2, NULLIF, DECODE and
 * the operand of CASE are evaluated only once.
 */
public class SingleEvaluationTest extends TestCase {

    private static final AtomicInteger calls = new AtomicInteger();

    /** returns another value each time */
    public static Integer next(Integer value) {

        int count = calls.incrementAndGet();

        return value == null
               ? null
               : Integer.valueOf(value + count);
    }

    /** returns the same value each time */
    public static Integer same(Integer value) {

        calls.incrementAndGet();

        return value;
    }

    // as the system property hsqldb.method_class_names, which is read once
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

        c = DriverManager.getConnection("jdbc:hsqldb:mem:singleevaluation",
                                        "SA", "");
        s = c.createStatement();

        for (String name : new String[] { "next", "same" }) {
            s.execute("CREATE FUNCTION " + name + "(x INT) RETURNS INT LANGUAGE"
                      + " JAVA NO SQL CALLED ON NULL INPUT EXTERNAL NAME"
                      + " 'CLASSPATH:org.hsqldb.SingleEvaluationTest." + name
                      + "'");
        }

        s.execute("CREATE TABLE t(id INT PRIMARY KEY, a INT, b INT)");
        s.execute("INSERT INTO t VALUES (1, 5, 3), (2, NULL, 3), (3, 5, NULL),"
                  + " (4, 0, 0)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
        accessibleMethods().remove(getClass().getName() + ".*");
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        }

        return sb.toString().trim();
    }

    private void checkError(String state, String sql) {

        try {
            fail(sql + ' ' + query(sql));
        } catch (SQLException e) {
            assertEquals(sql + ' ' + e, state, e.getSQLState());
        }
    }

    /** expression, values for the rows, number of calls */
    public void testNumberOfCalls() throws SQLException {

        Object[][] rows = {
            { "GREATEST(same(a), b)", "5 3 null 0", 4 },
            { "GREATEST(b, same(a))", "5 null 5 0", 4 },
            { "LEAST(same(a), same(b))", "3 3 null 0", 8 },
            { "GREATEST(same(a), 1, 2, 3)", "5 3 5 3", 4 },
            { "GREATEST(1, same(a), 2, same(b), 4)", "5 4 4 4", 8 },
            { "COALESCE(same(a), 9)", "5 9 5 0", 4 },
            { "COALESCE(same(a), same(b), 9)", "5 3 5 0", 5 },
            { "COALESCE(COALESCE(COALESCE(same(a), 7), 8), 9)", "5 7 5 0", 4 },
            { "COALESCE(b, same(a))", "3 3 5 0", 1 },
            { "COALESCE(same(a), 1.5)", "5.0 1.5 5.0 0.0", 4 },
            { "IFNULL(same(a), 9)", "5 9 5 0", 4 },
            { "NVL(same(a), same(b))", "5 3 5 0", 5 },
            { "NVL2(same(a), 1, 2)", "1 2 1 1", 4 },
            { "NULLIF(same(a), 5)", "null null null 0", 4 },
            { "NULLIF(same(a), same(b))", "5 null 5 null", 8 },
            { "NULLIF(same(a), 5.5)", "5 null 5 0", 4 },
            { "CASE same(a) WHEN 1 THEN 'a' WHEN 5 THEN 'b' WHEN 0 THEN 'c'"
              + " END",
              "b null b c", 4 },
            { "CASE same(a) WHEN 1, 5 THEN 'a' WHEN 0 THEN 'b' ELSE 'c' END",
              "a c a b", 4 },
            { "CASE same(a) WHEN 1, 2, 3 THEN 'a' ELSE 'c' END", "c c c c", 4 },
            { "CASE same(a) WHEN 0 THEN 1 ELSE CASE WHEN b IS NULL THEN 2 ELSE"
              + " 3 END END", "3 3 2 1", 4 },
            { "DECODE(same(a), 5, 'x', NULL, 'y', 'z')", "x y x z", 4 },
            { "DECODE(same(a), 1, 'v', 2, 'w', 5, 'x')", "x null x null", 4 },
            { "COALESCE((SELECT same(a) FROM t x WHERE x.id = t.id), 9)",
              "5 9 5 0", 4 },
            { "NULLIF((SELECT same(a) FROM t x WHERE x.id = t.id), 5)",
              "null null null 0", 4 },
            { "GREATEST((SELECT same(a) FROM t x WHERE x.id = t.id), 1, 2)",
              "5 2 5 2", 4 },

            // operands that are not the same expression
            { "CASE WHEN same(a) = 1 THEN 1 WHEN same(a) = 5 THEN 2 END",
              "2 null 2 null", 8 },
            { "CASE WHEN same(a) IS NULL OR b IS NULL THEN 1 ELSE 2 END",
              "2 1 1 2", 4 },
            { "CASE WHEN same(a) = 5 AND b = 3 THEN 1 ELSE 2 END", "1 2 2 2",
              4 },
        };

        for (Object[] row : rows) {
            calls.set(0);

            String sql = "SELECT " + row[0] + " FROM t ORDER BY id";

            assertEquals(sql, row[1], query(sql));
            assertEquals(sql, row[2], calls.get());
        }

        // aggregates and conditions
        calls.set(0);
        assertEquals("10", query("SELECT SUM(COALESCE(same(a), 0)) FROM t"));
        assertEquals(4, calls.get());
        assertEquals("1 3", query("SELECT id FROM t WHERE COALESCE(same(a), 0)"
                                  + " > 0 ORDER BY id"));
        assertEquals(8, calls.get());
        assertEquals("5", query("SELECT COALESCE(same(MAX(a)), 0) FROM t"));
        assertEquals(9, calls.get());
    }

    /** the result is the value that was compared */
    public void testChangingValues() throws SQLException {

        for (int i = 0; i < 20; i++) {
            calls.set(0);
            assertEquals("1", query("VALUES GREATEST(next(0), 0)"));
            assertEquals("2", query("VALUES LEAST(next(0), 100)"));
            assertEquals("3", query("VALUES NULLIF(next(0), 100)"));
            assertEquals("4", query("VALUES COALESCE(next(0), 100)"));
            assertEquals("b", query("VALUES CASE next(0) WHEN 4 THEN 'a' WHEN 5"
                                    + " THEN 'b' WHEN 6 THEN 'c' END"));
        }

        String table = " FROM UNNEST(SEQUENCE_ARRAY(1, 2000, 1))";

        assertEquals("0", query("SELECT COUNT(CASE WHEN GREATEST(RAND(), 0.5E0)"
                                + " < 0.5E0 THEN 1 END)" + table));
        assertEquals("0", query("SELECT COUNT(CASE WHEN LEAST(0.5E0, RAND()) >"
                                + " 0.5E0 THEN 1 END)" + table));
        assertEquals("2000", query("SELECT COUNT(CASE CAST(RAND() * 3 AS INT)"
                                   + " WHEN 0 THEN 'a' WHEN 1 THEN 'b' WHEN 2"
                                   + " THEN 'c' END)" + table));
    }

    /** the time does not double with each argument */
    public void testManyArguments() throws SQLException {

        calls.set(0);
        assertEquals("9 9 9 9", query("SELECT GREATEST(same(a), 1, 2, 3, 4, 5,"
                                      + " 6, 7, 8, 9) FROM t"));
        assertEquals(4, calls.get());

        StringBuilder sb = new StringBuilder("a");

        for (int i = 1; i < 200; i++) {
            sb.append(", ").append(i % 90);
        }

        assertEquals("89 89 89 89",
                     query("SELECT GREATEST(" + sb + ") FROM t"));
        assertEquals("0 0 0 0",
                     query("SELECT LEAST(" + sb + ") FROM t"));

        String nested = "same(a)";

        for (int i = 1; i < 16; i++) {
            nested = "COALESCE(" + nested + ", " + i + ')';
        }

        calls.set(0);
        assertEquals("5 1 5 0", query("SELECT " + nested
                                      + " FROM t ORDER BY id"));
        assertEquals(4, calls.get());
    }

    public void testGreatestTypes() throws SQLException {

        String[][] rows = {
            { "(1, 2)", "2", "1" }, { "(1, 2.5, 2)", "2.5", "1.0" },
            { "(1, 1.5E0)", "1.5E0", "1.0E0" },
            { "(5000000000, 1)", "5000000000", "1" },
            { "('a', 'abc', 'ab')", "abc", "a" },
            { "(X'01', X'0102')", "0102", "01" }, { "(TRUE, FALSE)", "TRUE",
                                                    "FALSE" },
            { "(DATE '2020-01-02', DATE '2020-01-01')", "2020-01-02",
              "2020-01-01" },
            { "(DATE '2020-01-02', TIMESTAMP '2020-01-01 10:00:00')",
              "2020-01-02 00:00:00", "2020-01-01 10:00:00" },
            { "(INTERVAL '1' DAY, INTERVAL '30' HOUR)", "1 06", "1 00" },
            { "(NULL, 1)", "1", "1" }, { "(1, NULL)", null, null },
            { "(3, NULL, 1, 2)", "2", "1" }, { "(NULL, NULL, 1)", "1", "1" },
            { "(5)", "5", "5" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], String.valueOf(row[1]),
                         query("VALUES GREATEST" + row[0]));
            assertEquals(row[0], String.valueOf(row[2]),
                         query("VALUES LEAST" + row[0]));
        }

        for (String name : new String[] { "GREATEST", "LEAST" }) {
            checkError("42562", "VALUES " + name + "(1, 'a')");
            checkError("42562", "VALUES " + name + "(1, DATE '2020-01-01')");
            checkError("42562", "VALUES " + name + "(TIME '10:00:00', TIMESTAMP"
                       + " '2020-01-01 10:00:00')");
            checkError("42534", "VALUES " + name + "(CAST('a' AS CLOB), 'b')");
            checkError("42534", "VALUES " + name + "(ARRAY[1], ARRAY[2])");
            checkError("42567", "VALUES " + name + "(NULL, NULL)");
            checkError("42581", "VALUES " + name + "()");
            checkError("42581", "VALUES " + name + "(1,)");
            checkError("42590", "VALUES " + name + "(1, 2");
        }

        // parameters have the type of the other arguments
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT GREATEST(?, ?, b) FROM t WHERE id = 1")) {
            ps.setInt(1, 1);
            ps.setInt(2, 2);
            assertEquals("INTEGER",
                         ps.getParameterMetaData().getParameterTypeName(2));

            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals(3, rs.getInt(1));
            }
        }
    }

    /** the names of the functions can be names of tables and columns */
    public void testNamesAndStoredExpressions() throws SQLException {

        s.execute("CREATE TABLE greatest(id INT, \"LEAST\" INT, greatest INT)");
        s.execute("INSERT INTO greatest VALUES (1, 2, 3)");
        assertEquals("3", query("SELECT GREATEST(greatest.greatest, \"LEAST\")"
                                + " FROM greatest"));
        s.execute("CREATE TABLE g(a INT, b VARCHAR(5), x INT GENERATED ALWAYS"
                  + " AS (GREATEST(a, 3, 1)), y VARCHAR(8) GENERATED ALWAYS AS"
                  + " (LEAST(b, 'cd', 'x') || '|'), CHECK (LEAST(a, 100) <"
                  + " 50))");
        s.execute("CREATE VIEW v AS SELECT GREATEST(a, 2) AS p,"
                  + " COALESCE(NULLIF(a, 2), 9) AS q FROM g");
        s.execute("INSERT INTO g(a, b) VALUES (2, 'cde'), (7, 'a')");
        s.execute("ALTER TABLE g ADD COLUMN n INT BEFORE a");
        assertEquals("3 7", query("SELECT x FROM g ORDER BY a"));
        assertEquals("cd| a|", query("SELECT y FROM g ORDER BY a"));
        assertEquals("2 7", query("SELECT p FROM v ORDER BY p"));
        assertEquals("7 9", query("SELECT q FROM v ORDER BY q"));

        try {
            s.execute("INSERT INTO g(a) VALUES (60)");
            fail();
        } catch (SQLException e) {
            assertEquals("23513", e.getSQLState());
        }

        // a subquery in a routine that calls itself
        s.execute("CREATE FUNCTION r(n INT) RETURNS INT READS SQL DATA BEGIN"
                  + " ATOMIC DECLARE x INT; IF n = 0 THEN RETURN 0; END IF; SET"
                  + " x = COALESCE((SELECT MAX(id) FROM t WHERE id = n), 0);"
                  + " RETURN GREATEST(x, x + 1) + n; END");
        assertEquals("6", query("VALUES GREATEST(r(2), COALESCE(r(1), 0) + 3,"
                                + " NULLIF(r(0), 1))"));
    }
}
