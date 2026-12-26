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
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The result of LIKE does not depend on how the pattern is given: as a
 * constant, a parameter or a column.
 */
@ForSubject(ExpressionLike.class)
public class LikeTest extends TestCase {

    private Connection connection;
    private Statement  st;
    private boolean    blocked;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {

        if (!blocked) {
            st.execute("SHUTDOWN");
            connection.close();
        }
    }

    private static final String NULL = "CAST(NULL AS VARCHAR(5))";

    /** the condition is UNKNOWN when the value, pattern or escape is NULL */
    public void testNull() throws Exception {

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, s VARCHAR(5), "
                   + "p VARCHAR(5), e VARCHAR(5))");
        st.execute("CREATE INDEX i ON t(s)");
        st.execute("INSERT INTO t VALUES (1, NULL, '%', '!'), "
                   + "(2, 'a', NULL, '!'), (3, 'a', '%', NULL), "
                   + "(4, 'a', '%', '!'), (5, '', '%', '!'), "
                   + "(6, NULL, NULL, NULL)");

        // pattern, the rows for which it is TRUE and FALSE
        String[][] cases = {
            { NULL, "", "" },
            { NULL + " ESCAPE '!'", "", "" },
            { NULL + " ESCAPE " + NULL, "", "" },
            { "'a' ESCAPE " + NULL, "", "" },
            { "'%' ESCAPE " + NULL, "", "" },
            { "'a%' ESCAPE " + NULL, "", "" },
            { "LOWER(" + NULL + ")", "", "" },
            { "'a' || " + NULL, "", "" },
            { "'%'", "2 3 4 5", "" },
            { "'%%'", "2 3 4 5", "" },
            { "'%%%'", "2 3 4 5", "" },
            { "'%' ESCAPE '!'", "2 3 4 5", "" },
            { "'a%'", "2 3 4", "5" },
            { "'%a'", "2 3 4", "5" },
            { "'_%'", "2 3 4", "5" },
            { "'%_'", "2 3 4", "5" },
            { "'a'", "2 3 4", "5" },
            { "'b'", "", "2 3 4 5" },
            { "''", "5", "2 3 4" },
            { "p", "3 4 5", "" },
            { "p ESCAPE '!'", "3 4 5", "" },
            { "p ESCAPE e", "4 5", "" },
            { "'%' ESCAPE e", "2 4 5", "" },
            { "'a' ESCAPE e", "2 4", "5" },
            { "p ESCAPE " + NULL, "", "" },
        };

        for (String[] item : cases) {
            for (String table : new String[] {
                "t", "(SELECT * FROM t WHERE id > 0) t",
                "(SELECT * FROM t OFFSET 0) t"
            }) {
                checkRows(table, "s LIKE " + item[0], item[1], item[2]);
                checkRows(table, "s || '' LIKE " + item[0], item[1], item[2]);
            }
        }
    }

    /** a condition in all places, each form of NOT is the opposite */
    private void checkRows(String table, String condition, String rows,
                           String not) throws SQLException {

        String select = "SELECT id FROM " + table + " WHERE ";
        String order  = " ORDER BY id";

        assertEquals(condition, rows, list(select + condition + order));
        assertEquals("NOT " + condition, not,
                     list(select + "NOT " + condition + order));
        assertEquals("NOT LIKE " + condition, not,
                     list(select + condition.replace(" LIKE ", " NOT LIKE ")
                          + order));
        assertEquals("NOT NOT " + condition, rows,
                     list(select + "NOT (NOT (" + condition + "))" + order));
        assertEquals("IS TRUE " + condition, rows,
                     list(select + "(" + condition + ") IS TRUE" + order));
        assertEquals("IS FALSE " + condition, not,
                     list(select + "(" + condition + ") IS FALSE" + order));
        assertEquals("CASE " + condition, rows,
                     list(select + "CASE WHEN " + condition
                          + " THEN 1 ELSE 0 END = 1" + order));
        assertEquals("CASE NOT " + condition, not,
                     list(select + "CASE WHEN NOT " + condition
                          + " THEN 1 ELSE 0 END = 1" + order));
        assertEquals("OR " + condition, rows,
                     list(select + "(" + condition + " OR id < 0)" + order));
        assertEquals("AND NOT " + condition, not,
                     list(select + "(id > 0 AND NOT " + condition + ")"
                          + order));

        List<String> unknown = new ArrayList<String>();

        for (int i = 1; i <= 6; i++) {
            if (!(" " + rows + " " + not + " ").contains(" " + i + " ")) {
                unknown.add(String.valueOf(i));
            }
        }

        assertEquals("IS UNKNOWN " + condition, String.join(" ", unknown),
                     list(select + "(" + condition + ") IS UNKNOWN" + order));
    }

    public void testNullParameters() throws Exception {

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, s VARCHAR(5))");
        st.execute("CREATE INDEX i ON t(s)");
        st.execute("INSERT INTO t VALUES (1, NULL), (2, 'a'), (3, 'b')");

        PreparedStatement ps = connection.prepareStatement(
            "SELECT id FROM t WHERE s LIKE ? ESCAPE ? ORDER BY id");
        PreparedStatement not = connection.prepareStatement(
            "SELECT id FROM t WHERE NOT s LIKE ? ESCAPE ? ORDER BY id");
        String[][] cases = {
            { null, null, "", "" }, { "a", null, "", "" },
            { null, "!", "", "" }, { "a", "!", "2", "3" },
            { "%", "!", "2 3", "" }, { "%", null, "", "" }
        };

        for (int i = 0; i < 2; i++) {
            for (String[] item : cases) {
                ps.setString(1, item[0]);
                ps.setString(2, item[1]);
                assertEquals(item[0] + item[1], item[2], list(ps));
                not.setString(1, item[0]);
                not.setString(2, item[1]);
                assertEquals(item[0] + item[1], item[3], list(not));
            }
        }

        // the value and all together
        ps = connection.prepareStatement(
            "SELECT id FROM t WHERE ? LIKE ? ORDER BY id");

        ps.setString(1, null);
        ps.setString(2, "%");
        assertEquals("", list(ps));
        ps.setString(1, "x");
        assertEquals("1 2 3", list(ps));
        ps.setString(2, null);
        assertEquals("", list(ps));
    }

    /** a constraint is violated by FALSE only */
    public void testNullInConstraints() throws Exception {

        st.execute("CREATE TABLE t (id INT, s VARCHAR(5), "
                   + "g BOOLEAN GENERATED ALWAYS AS (NOT s LIKE '%'), "
                   + "h BOOLEAN GENERATED ALWAYS AS (s LIKE " + NULL + "), "
                   + "CONSTRAINT c1 CHECK (NOT s LIKE " + NULL + "), "
                   + "CONSTRAINT c2 CHECK (s LIKE 'a%' ESCAPE " + NULL + "), "
                   + "CONSTRAINT c3 CHECK (NOT s LIKE '%'))");
        st.execute("INSERT INTO t (id, s) VALUES (1, NULL)");

        try {
            st.execute("INSERT INTO t (id, s) VALUES (2, 'a')");
            fail("NOT s LIKE '%' is FALSE");
        } catch (SQLException e) {
            assertEquals("23513", e.getSQLState());
        }

        st.execute("ALTER TABLE t DROP CONSTRAINT c3");
        st.execute("INSERT INTO t (id, s) VALUES (2, 'a')");
        assertEquals("1", list("SELECT id FROM t WHERE g IS NULL"));
        assertEquals("2", list("SELECT id FROM t WHERE g = FALSE"));
        assertEquals("1 2",
                     list("SELECT id FROM t WHERE h IS NULL ORDER BY id"));
    }

    public void testNullInJoins() throws Exception {

        st.execute("CREATE TABLE a (id INT, s VARCHAR(5))");
        st.execute("CREATE TABLE b (id INT, p VARCHAR(5))");
        st.execute("INSERT INTO a VALUES (1, NULL), (2, 'a'), (3, 'b')");
        st.execute("INSERT INTO b VALUES (1, NULL), (2, '%'), (3, 'a%')");

        String select = "SELECT a.id * 10 + COALESCE(b.id, 0) FROM a ";

        assertEquals("22 23 32", list(select + "JOIN b ON s LIKE p ORDER BY 1"));
        assertEquals("33",
                     list(select + "JOIN b ON NOT s LIKE p ORDER BY 1"));
        assertEquals("10 22 23 32",
                     list(select + "LEFT JOIN b ON s LIKE p ORDER BY 1"));
        assertEquals("10 20 33",
                     list(select + "LEFT JOIN b ON NOT s LIKE p ORDER BY 1"));
        assertEquals("10 20 30",
                     list(select + "LEFT JOIN b ON s LIKE " + NULL
                          + " ORDER BY 1"));
        assertEquals("10 20 30",
                     list(select + "LEFT JOIN b ON NOT s LIKE '%'"
                          + " ORDER BY 1"));
        assertEquals("1", list("SELECT id FROM a WHERE (s LIKE '%') IS NULL"));
        assertEquals("0", list("SELECT COUNT(*) FROM a WHERE s NOT LIKE '%'"));
        assertEquals("0", list("SELECT COUNT(*) FROM a WHERE s LIKE " + NULL));
        st.execute("DELETE FROM a WHERE NOT s LIKE '%'");
        assertEquals("3", list("SELECT COUNT(*) FROM a"));
        st.execute("UPDATE a SET s = 'c' WHERE s LIKE " + NULL);
        assertEquals("0", list("SELECT COUNT(*) FROM a WHERE s = 'c'"));
    }

    /** the same results with LOBs, also over the ends of the blocks read */
    public void testLobs() throws Exception {

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, s VARCHAR(20000), "
                   + "c CLOB, v VARBINARY(20000), b BLOB)");
        st.execute("CREATE TABLE p (id INT PRIMARY KEY, s VARCHAR(20000), "
                   + "c CLOB, v VARBINARY(20000), b BLOB)");

        List<String> values = new ArrayList<String>();

        values.add(null);
        values.add("");
        values.add("a");
        values.add("ab");
        values.add("%");
        values.add("a%_");

        for (int length : new int[] {
            4095, 4096, 4097, 8191, 8192, 8193, 12288
        }) {
            values.add(repeat("a", length));
            values.add(repeat("a", length - 1) + "b");
            values.add("b" + repeat("a", length - 1));
            values.add(repeat("a", length - 3) + "abc" + repeat("a", 5));
        }

        String[] patterns = {
            null, "", "%", "a", "a%", "%a", "%b", "%b%", "%abc%", "b%", "_",
            "%_", "_%", "a!%!_", "a!%%", "!%", "%!%", "%a%b%c%",
            "%abc_____", "%abc____", repeat("a", 4096), repeat("_", 4096),
            repeat("a", 4096) + "%", repeat("a", 4095) + "b",
            "%" + repeat("a", 20), "%" + repeat("a", 20) + "%",
            "%" + repeat("a", 30) + "b", "b%" + repeat("a", 20) + "_",
            "%" + repeat("a", 20) + "abc%",
            repeat("a%", 100), repeat("a", 12289), "%ab%c%d"
        };

        insertLobs("t", values.toArray(new String[0]));
        insertLobs("p", patterns);

        String select = "SELECT p.id * 1000 + t.id FROM t, p WHERE ";

        for (String not : new String[] { "", "NOT " }) {
            String expected = list(select + "t.s " + not
                                   + "LIKE p.s ESCAPE '!' ORDER BY 1");

            for (String columns : new String[] {
                "t.v p.v", "t.b p.b", "t.b p.v", "t.v p.b"
            }) {
                String[] parts = columns.split(" ");

                assertEquals(not + columns, expected,
                             list(select + parts[0] + " " + not + "LIKE "
                                  + parts[1] + " ESCAPE X'21' ORDER BY 1"));
            }

            for (String columns : new String[] {
                "t.c p.c", "t.c p.s", "t.s p.c"
            }) {
                String[] parts = columns.split(" ");

                assertEquals(not + columns, expected,
                             list(select + parts[0] + " " + not + "LIKE "
                                  + parts[1] + " ESCAPE '!' ORDER BY 1"));
            }

            for (int i = 0; i < patterns.length; i++) {
                String pattern = patterns[i];

                expected = list("SELECT t.id FROM t, p WHERE p.id = " + i
                                + " AND t.s " + not
                                + "LIKE p.s ESCAPE '!' ORDER BY 1");

                PreparedStatement ps = connection.prepareStatement(
                    "SELECT id FROM t WHERE c " + not
                    + "LIKE ? ESCAPE '!' ORDER BY 1");

                ps.setString(1, pattern);
                assertEquals(not + pattern, expected, list(ps));

                ps = connection.prepareStatement("SELECT id FROM t WHERE b "
                                                 + not
                                                 + "LIKE ? ESCAPE X'21' "
                                                 + "ORDER BY 1");

                ps.setBytes(1, pattern == null ? null
                                               : pattern.getBytes("UTF-8"));
                assertEquals(not + pattern, expected, list(ps));

                if (pattern == null) {
                    continue;
                }

                for (String condition : new String[] {
                    "c " + not + "LIKE '" + pattern + "' ESCAPE '!'",
                    "v " + not + "LIKE " + hex(pattern) + " ESCAPE X'21'",
                    "b " + not + "LIKE " + hex(pattern) + " ESCAPE X'21'"
                }) {
                    assertEquals(condition, expected,
                                 list("SELECT id FROM t WHERE " + condition
                                      + " ORDER BY 1"));
                    assertEquals("CASE " + condition, expected,
                                 list("SELECT id FROM t WHERE CASE WHEN "
                                      + condition
                                      + " THEN 1 ELSE 0 END = 1 ORDER BY 1"));
                    list("EXPLAIN PLAN FOR SELECT id FROM t WHERE "
                         + condition);
                }
            }
        }

        // no other LOBs were made by the conditions
        assertEquals("0", list("SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS "
                               + "WHERE LOB_USAGE_COUNT <= 0"));
    }

    private void insertLobs(String table, String[] values) throws Exception {

        PreparedStatement ps = connection.prepareStatement("INSERT INTO "
            + table + " VALUES (?, ?, ?, ?, ?)");

        for (int i = 0; i < values.length; i++) {
            String s = values[i];

            ps.setInt(1, i);
            ps.setString(2, s);
            ps.setString(3, s);
            ps.setBytes(4, s == null ? null : s.getBytes("UTF-8"));
            ps.setBytes(5, s == null ? null : s.getBytes("UTF-8"));
            ps.execute();
        }
    }

    private static String hex(String s) {

        StringBuilder sb = new StringBuilder("X'");

        for (int i = 0; i < s.length(); i++) {
            sb.append(Integer.toHexString(s.charAt(i)));
        }

        return sb.append('\'').toString();
    }

    /** bytes that are not characters, and the negative ones */
    public void testBytes() throws Exception {

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, v VARBINARY(4), "
                   + "f BINARY(2), b BLOB)");
        st.execute("CREATE INDEX i ON t(v)");
        st.execute("CREATE INDEX j ON t(f)");
        st.execute("INSERT INTO t VALUES (1, X'00', X'00', X'00'), "
                   + "(2, X'FF80', X'FF80', X'FF80'), "
                   + "(3, X'80', X'80', X'80'), (4, X'8000', X'8000', X'8000'), "
                   + "(5, X'7FFF', X'7FFF', X'7FFF'), "
                   + "(6, X'FF25', X'FF25', X'FF25')");

        String[][] cases = {
            { "X'FF25'", "2 6", "2 6" }, { "X'8025'", "3 4", "3 4" },
            { "X'255F'", "1 2 3 4 5 6", "1 2 3 4 5 6" },
            { "X'25FF'", "5", "5" }, { "X'5F'", "1 3", "" },
            { "X'5F5F'", "2 4 5 6", "1 2 3 4 5 6" }, { "X'80'", "3", "" },
            { "X'8000'", "4", "3 4" }, { "X'2580'", "2 3", "2" },
            { "X'FF25' ESCAPE X'FF'", "", "" },
            { "X'FFFF25' ESCAPE X'80'", "", "" },
            { "X'FF8025' ESCAPE X'80'", "6", "6" },
            { "X'2500' ESCAPE X'80'", "1 4", "1 3 4" },
        };

        for (String[] item : cases) {
            assertEquals("v " + item[0], item[1],
                         list("SELECT id FROM t WHERE v LIKE " + item[0]
                              + " ORDER BY id"));
            assertEquals("b " + item[0], item[1],
                         list("SELECT id FROM t WHERE b LIKE " + item[0]
                              + " ORDER BY id"));
            assertEquals("f " + item[0], item[2],
                         list("SELECT id FROM t WHERE f LIKE " + item[0]
                              + " ORDER BY id"));
        }

        assertEquals("2 6", list("SELECT id FROM t WHERE b LIKE "
                                 + "X'FFFF25' ESCAPE X'FF' OR "
                                 + "b LIKE X'FF25' ORDER BY id"));

        for (String pattern : new String[] {
            "X'FF61' ESCAPE X'FF'", "X'61FF' ESCAPE X'FF'",
            "X'61' ESCAPE X'FFFF'", "X'61' ESCAPE X''"
        }) {
            for (String column : new String[] { "v", "f", "b" }) {
                try {
                    list("SELECT id FROM t WHERE " + column + " LIKE "
                         + pattern);
                    fail(column + pattern);
                } catch (SQLException e) {
                    assertTrue(pattern + e.getSQLState(),
                               e.getSQLState().startsWith("22"));
                }
            }
        }
    }

    /** the same result for a constant, a parameter, a column and a LOB */
    public void testCollations() throws Exception {

        // the collation of the value and of the pattern
        String[][] cases = {

            // value, pattern, escape, column types, result
            { "a ", "a", "SQL_TEXT", "SQL_TEXT", "false" },
            { "a", "a ", "SQL_TEXT", "SQL_TEXT", "false" },
            { "a ", "a_", "SQL_TEXT", "SQL_TEXT", "true" },
            { "", " ", "SQL_TEXT", "SQL_TEXT", "false" },
            { " ", "", "SQL_TEXT", "SQL_TEXT", "false" },
            { "a", "A", "SQL_TEXT", "SQL_TEXT", "false" },
            { "a", "A", "SQL_TEXT_UCC", "SQL_TEXT", "true" },
            { "a", "A", "SQL_TEXT", "SQL_TEXT_UCC", "true" },
            { "ab", "A%", "SQL_TEXT_UCC", "SQL_TEXT", "true" },
            { "ab", "A%", "SQL_TEXT", "SQL_TEXT_UCC", "true" },
            { "ab", "_B", "SQL_TEXT", "SQL_TEXT_UCC", "true" },
            { "a ", "A", "SQL_TEXT_UCC", "SQL_TEXT", "false" },

            // one character is one character
            { "\u00DF", "_", "SQL_TEXT_UCC", "SQL_TEXT", "true" },
            { "\u00DF", "__", "SQL_TEXT_UCC", "SQL_TEXT", "false" },
            { "\u00DF", "ss", "SQL_TEXT_UCC", "SQL_TEXT", "false" },
            { "x\u00DFy", "X_Y", "SQL_TEXT_UCC", "SQL_TEXT", "true" },
            { "x\u00DFy", "X_Y", "German UCC", "SQL_TEXT", "true" },
            { "x\u00DFy", "X\u00DFY", "German UCC", "SQL_TEXT", "true" },
            { "x\u00DFy", "X\u00DF%", "German UCC", "SQL_TEXT", "true" },
            { "\u017Eena", "\u017DENA", "Czech UCC", "SQL_TEXT", "true" },
            { "\u017Eena", "ZENA", "Czech UCC", "SQL_TEXT", "false" },
            { "\u017Eena", "\u017DENA", "Czech", "SQL_TEXT", "false" },
            { "chata", "c%", "Czech", "SQL_TEXT", "true" },
            { "chata", "ch%", "Czech", "SQL_TEXT", "true" },
            { "i", "I", "Turkish UCC", "SQL_TEXT", "false" },
            { "i", "\u0130", "Turkish UCC", "SQL_TEXT", "true" },
            { "\u0131", "I", "Turkish UCC", "SQL_TEXT", "true" },

            // the strengths of a language collation ignore some differences
            { "a", "\u00E1", "Czech 0", "SQL_TEXT", "true" },
            { "A", "\u00E1", "Czech 0", "SQL_TEXT", "true" },
            { "A", "a", "Czech 1", "SQL_TEXT", "true" },
            { "a", "\u00E1", "Czech 1", "SQL_TEXT", "false" },
            { "a", "A", "Czech 2", "SQL_TEXT", "false" },
            { "Karel \u010Capek", "karel cap%", "English 0", "SQL_TEXT",
              "true" },
            { "Karel \u010Capek", "%cap_k", "English 0", "SQL_TEXT",
              "true" },
            { "Karel \u010Capek", "%cap_k", "English 1", "SQL_TEXT",
              "false" },
        };

        for (int i = 0; i < cases.length; i++) {
            String[] item  = cases[i];
            String   table = "t" + i;

            for (String type : new String[] { "VARCHAR(20)", "CLOB" }) {
                st.execute("DROP TABLE " + table + " IF EXISTS");
                st.execute("CREATE TABLE " + table + " (s " + type
                           + " COLLATE \"" + item[2] + "\", p " + type
                           + " COLLATE \"" + item[3] + "\")");
                st.execute("INSERT INTO " + table + " VALUES ('" + item[0]
                           + "', '" + item[1] + "')");

                if (type != "CLOB") {
                    st.execute("CREATE INDEX i" + i + " ON " + table
                               + "(s)");
                }

                String message = type + " " + String.join(", ", item);
                String count   = item[4].equals("true") ? "1" : "0";
                String select  = "SELECT COUNT(*) FROM " + table + " WHERE ";

                assertEquals(message, count, list(select + "s LIKE p"));
                assertEquals(message, count,
                             list(select + "NOT (s NOT LIKE p)"));
                assertEquals(message, count,
                             list(select + "CASE WHEN s LIKE p "
                                  + "THEN 1 ELSE 0 END = 1"));

                // the pattern has the collation of the database
                if (!item[3].equals("SQL_TEXT")) {
                    continue;
                }

                String constant = "s LIKE '" + item[1] + "'";

                assertEquals(message, count, list(select + constant));
                assertEquals(message, count,
                             list(select + "NOT (NOT (" + constant + "))"));
                assertEquals(message, count,
                             list(select + "s LIKE '" + item[1]
                                  + "' ESCAPE '!'"));

                PreparedStatement ps =
                    connection.prepareStatement(select + "s LIKE ?");

                ps.setString(1, item[1]);
                assertEquals(message, count, list(ps));
            }
        }
    }

    /** an index is used, but the result does not change */
    public void testPlan() throws Exception {

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, s VARCHAR(5))");
        st.execute("CREATE INDEX i ON t(s)");
        assertPlan("s LIKE 'a'", true);
        assertPlan("s LIKE 'a%'", true);
        assertPlan("s LIKE ?", true);
        assertPlan("s LIKE 'a!%' ESCAPE '!'", true);
        assertPlan("s || '' LIKE 'a'", false);
    }

    private void assertPlan(String condition,
                            boolean index) throws SQLException {

        String plan = list("EXPLAIN PLAN FOR SELECT id FROM t WHERE "
                           + condition);

        assertEquals(condition + plan, index, plan.contains("[index=I "));
    }

    /** a condition with OR, and on two columns */
    public void testCombinedConditions() throws Exception {

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, a VARCHAR(5), "
                   + "b VARCHAR(5), UNIQUE(a, b))");
        st.execute("INSERT INTO t VALUES (1, 'a', 'x'), (2, 'a ', 'y'), "
                   + "(3, 'ab', 'x'), (4, 'b', 'xy'), (5, 'b', 'x '), "
                   + "(6, 'b', 'xa')");

        String select = "SELECT id FROM t WHERE ";

        assertEquals("1 4 5 6",
                     list(select + "a LIKE 'a' OR a LIKE 'b' ORDER BY id"));
        assertEquals("1 2 3",
                     list(select + "a LIKE 'a' OR a LIKE 'a_' ORDER BY id"));
        assertEquals("", list(select + "a LIKE 'a' AND a LIKE 'a_'"));
        assertEquals("1", list(select + "a LIKE 'a' AND b LIKE 'x'"));
        assertEquals("", list(select + "a LIKE 'a' AND b LIKE 'y'"));
        assertEquals("4 5 6",
                     list(select + "a = 'b' AND b LIKE 'x_' ORDER BY id"));
        assertEquals("1 2",
                     list(select + "a = 'a' AND b LIKE '_' ORDER BY id"));
        assertEquals("1 3", list(select + "b LIKE 'x' ORDER BY id"));
        assertEquals("1 2",
                     list("SELECT t.id FROM t JOIN (VALUES ('a')) v (c) "
                          + "ON t.a = v.c ORDER BY t.id"));
        assertEquals("1",
                     list("SELECT t.id FROM t JOIN (VALUES ('a')) v (c) "
                          + "ON t.a LIKE v.c ORDER BY t.id"));
        assertEquals("1 0 0 0 0 0",
                     list("SELECT SUM(CASE WHEN a LIKE 'a' THEN 1 ELSE 0 END)"
                          + " FROM t GROUP BY id ORDER BY id"));
        assertEquals("5 1",
                     list("SELECT COUNT(*) FROM t GROUP BY (a LIKE 'a')"
                          + " ORDER BY 1 DESC"));
    }

    /** the time grew about nine times with each % */
    public void testManyPercents() throws Exception {

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, s VARCHAR(5000), "
                   + "p VARCHAR(5000))");

        final String text = repeat("a", 5000);
        final String no   = repeat("%a", 30) + "%b";
        final String yes  = repeat("%a", 30) + "%a_";

        PreparedStatement ps =
            connection.prepareStatement("INSERT INTO t VALUES (1, ?, ?)");

        ps.setString(1, text);
        ps.setString(2, no);
        ps.execute();

        final StringBuffer result = new StringBuffer();
        Thread             thread = new Thread() {

            public void run() {

                try {
                    String select = "SELECT COUNT(*) FROM t WHERE ";

                    result.append(list(select + "s LIKE '" + no + "'"));
                    result.append(list(select + "s NOT LIKE '" + no + "'"));
                    result.append(list(select + "s LIKE p"));
                    result.append(list(select + "s LIKE '" + yes + "'"));
                    result.append(list(select + "s LIKE '"
                                       + repeat("a%_", 60) + "%'"));
                    result.append(list(select + "s LIKE '"
                                       + repeat("%_", 5000) + "'"));
                    result.append(list(select + "s LIKE '"
                                       + repeat("%_", 5001) + "'"));

                    PreparedStatement query =
                        connection.prepareStatement(select + "? LIKE ?");

                    query.setString(1, text);
                    query.setString(2, no);
                    result.append(list(query));
                } catch (Throwable e) {
                    result.append(e);
                }
            }
        };

        thread.setDaemon(true);
        thread.start();
        thread.join(20000);

        blocked = thread.isAlive();

        assertFalse("still running", blocked);
        assertEquals("01011100", result.toString());
    }

    private static String repeat(String s, int count) {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < count; i++) {
            sb.append(s);
        }

        return sb.toString();
    }

    /** many patterns and values, compared with regular expressions */
    public void testPatterns() throws Exception {
        checkPatterns("VARCHAR(8)", "ab%_!\\.", '!', false);
    }

    /**
     * An index has 'a' and 'a ' in the same place, and 'a\t' before them
     */
    public void testPatternsWithSpaces() throws Exception {
        checkPatterns("VARCHAR(8)", "ab ", '!', false);
    }

    public void testPatternsWithControlCharacters() throws Exception {
        checkPatterns("VARCHAR(8)", "a \t\u0001", '!', false);
    }

    public void testPatternsWithControlCharactersNoPad() throws Exception {
        st.execute("SET DATABASE COLLATION SQL_TEXT NO PAD");
        checkPatterns("VARCHAR(8)", "a \t\u0001", '!', false);
    }

    public void testPatternsWithSpacesIgnoreCase() throws Exception {
        st.execute("SET DATABASE COLLATION SQL_TEXT_UCC");
        checkPatterns("VARCHAR(8)", "aA \t", '!', true);
    }

    /** ch follows h, and the case and the accents are compared at last */
    public void testPatternsWithCzechCollation() throws Exception {
        st.execute("SET DATABASE COLLATION \"Czech\"");
        checkPatterns("VARCHAR(8)", "chCH\u010D ", '!', false);
    }

    /** spaces and hyphens are compared at last */
    public void testPatternsWithEnglishCollation() throws Exception {
        checkPatterns("VARCHAR(8) COLLATE \"English\"", "ab -", '!', false);
    }

    public void testPatternsWithLanguageIgnoreCase() throws Exception {
        checkPatterns("VARCHAR(8) COLLATE \"Czech UCC\"", "chCH ", 'c', true);
    }

    /**
     * The spaces at the end of a value must be matched by the pattern if it
     * has wild cards.
     */
    public void testPatternsWithChar() throws Exception {
        checkPatterns("CHAR(6)", "ab ", '!', false);
    }

    public void testPatternsWithCharIgnoreCase() throws Exception {
        st.execute("SET DATABASE COLLATION SQL_TEXT_UCC");
        checkPatterns("CHAR(6)", "aA ", '!', true);
    }

    public void testPatternsWithCharCzechCollation() throws Exception {
        st.execute("SET DATABASE COLLATION \"Czech\"");
        checkPatterns("CHAR(6)", "chC ", '!', false);
    }

    /** a value of the type CHAR(n) can also be an expression */
    public void testChar() throws Exception {

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, c CHAR(5), "
                   + "v VARCHAR(5), p VARCHAR(5), q CHAR(5))");
        st.execute("INSERT INTO t VALUES (1, 'abc', 'abc', 'abc', 'abc'), "
                   + "(2, 'abc', 'abc  ', 'abc ', 'ab_'), "
                   + "(3, '', '', '', ''), (4, NULL, NULL, 'a', 'a'), "
                   + "(5, 'abcde', 'abcde', 'abcde', 'abcde')");

        String[][] cases = {
            { "c LIKE 'abc'", "1 2" },
            { "c LIKE 'abc '", "1 2" },
            { "c LIKE 'abc        '", "1 2" },
            { "c LIKE 'ABC'", "" },
            { "c LIKE 'ab'", "" },
            { "c LIKE ' abc'", "" },
            { "c LIKE ''", "3" },
            { "c LIKE ' '", "3" },
            { "c LIKE 'abcde'", "5" },
            { "c LIKE 'abcde '", "5" },
            { "c LIKE 'ab_'", "" },
            { "c LIKE 'ab_  '", "1 2" },
            { "c LIKE '%c'", "" },
            { "c LIKE '%c%'", "1 2 5" },
            { "c LIKE 'abc%'", "1 2 5" },
            { "c LIKE '_____'", "1 2 3 5" },
            { "c LIKE 'ab!_' ESCAPE '!'", "" },
            { "c LIKE 'abc' ESCAPE '!'", "1 2" },
            { "c LIKE p", "1 2 3 5" },
            { "c LIKE q", "1 2 3 5" },
            { "TRIM(c) LIKE p", "1 3 5" },
            { "CAST(c AS VARCHAR(5)) LIKE 'abc'", "" },
            { "CAST(v AS CHAR(9)) LIKE 'abc'", "1 2" },
            { "c || '' LIKE 'abc'", "1 2" },
            { "c || CAST('' AS VARCHAR(1)) LIKE 'abc'", "" },
            { "c || CAST(' ' AS CHAR(1)) LIKE 'abc'", "1 2" },
            { "v LIKE 'abc'", "1" },
            { "v LIKE p", "1 3 5" },
            { "v LIKE q", "2 5" },
        };

        for (int i = 0; i < 2; i++) {
            for (String[] item : cases) {
                String select = "SELECT id FROM t WHERE ";

                assertEquals(item[0], item[1],
                             list(select + item[0] + " ORDER BY id"));
                assertEquals(item[0], item[1],
                             list(select + "NOT (NOT (" + item[0]
                                  + ")) ORDER BY id"));

                String like = " LIKE '";
                int    start = item[0].indexOf(like);

                if (start < 0) {
                    continue;
                }

                int end = item[0].indexOf('\'', start + like.length());
                PreparedStatement ps = connection.prepareStatement(select
                    + item[0].substring(0, start) + " LIKE ?"
                    + item[0].substring(end + 1) + " ORDER BY id");

                ps.setString(1, item[0].substring(start + like.length(), end));
                assertEquals(item[0], item[1], list(ps));
            }

            if (i == 0) {
                st.execute("CREATE INDEX i ON t(c)");
                st.execute("CREATE INDEX j ON t(v)");
            }
        }
    }

    public void testPatternsWithCharNoPad() throws Exception {
        st.execute("SET DATABASE COLLATION SQL_TEXT NO PAD");
        checkPatterns("CHAR(6)", "ab ", '!', false);
    }

    public void testPatternsNoPad() throws Exception {
        st.execute("SET DATABASE COLLATION SQL_TEXT NO PAD");
        checkPatterns("VARCHAR(8)", "ab ", '!', false);
    }

    /** the escape character has a case */
    public void testPatternsWithIgnoreCase() throws Exception {
        checkPatterns("VARCHAR_IGNORECASE(8)", "aAbB\u00DF\u00E9\u00C9", 'b',
                      true);
    }

    public void testPatternsWithLetterAsEscape() throws Exception {
        checkPatterns("VARCHAR(8)", "abB", 'b', false);
    }

    private void checkPatterns(String type, String characters, char escapeChar,
                               boolean ignoreCase) throws Exception {

        Random       random   = new Random(1);
        List<String> values   = new ArrayList<String>();
        boolean      padSpace = !getName().endsWith("NoPad");

        st.execute("CREATE TABLE plain (id INT PRIMARY KEY, s " + type + ")");
        st.execute("CREATE TABLE indexed (id INT PRIMARY KEY, s " + type
                   + ")");
        st.execute("CREATE INDEX i ON indexed(s)");

        // the keys x and 'x ' are equal with PAD SPACE
        st.execute("CREATE TABLE pairs (id INT PRIMARY KEY, s " + type
                   + ", k VARCHAR(5) DEFAULT 'x')");
        st.execute("CREATE INDEX j ON pairs(k, s)");

        for (int i = 0; i < 200; i++) {
            values.add(i == 0 ? null
                              : random(random, characters, 6));
        }

        for (String table : new String[] { "plain", "indexed", "pairs" }) {
            PreparedStatement ps = connection.prepareStatement("INSERT INTO "
                + table + " (id, s) VALUES (?, ?)");

            for (int i = 0; i < values.size(); i++) {
                ps.setInt(1, i);
                ps.setString(2, values.get(i));
                ps.execute();
            }
        }

        st.execute("UPDATE pairs SET k = 'x ' WHERE MOD(id, 2) = 0 "
                   + "AND k = 'x '");
        st.execute("INSERT INTO pairs SELECT id + 1000, s, 'w' FROM plain");
        st.execute("INSERT INTO pairs SELECT id + 2000, s, 'xx' FROM plain");

        for (int i = 0; i < 400; i++) {
            String pattern = random(random, characters + "%%%_", 6);
            String escape  = i % 2 == 0 ? null : String.valueOf(escapeChar);

            if (escape != null
                    && !pattern.matches("([^!]|![!%_])*".replace('!',
                        escapeChar))) {
                continue;
            }

            StringBuilder regex  = new StringBuilder();
            List<String>  rows   = new ArrayList<String>();
            List<String>  others = new ArrayList<String>();
            boolean       isWild = false;

            for (int j = 0; j < pattern.length(); j++) {
                char c = pattern.charAt(j);

                if (escape != null && c == escapeChar) {
                    c = fold(pattern.charAt(++j), ignoreCase);

                    regex.append(Pattern.quote(String.valueOf(c)));
                } else if (c == '%') {
                    regex.append(".*");

                    isWild = true;
                } else if (c == '_') {
                    regex.append('.');

                    isWild = true;
                } else {
                    c = fold(c, ignoreCase);

                    regex.append(Pattern.quote(String.valueOf(c)));
                }
            }

            // CHAR(n) is compared as with = if there are no wild cards
            if (!isWild && type.startsWith("CHAR") && padSpace) {
                regex = new StringBuilder(regex.toString()
                    .replaceAll("(\\\\Q \\\\E)+$", "") + " *");
            }

            for (int j = 1; j < values.size(); j++) {
                StringBuilder value = new StringBuilder();

                for (char c : values.get(j).toCharArray()) {
                    value.append(fold(c, ignoreCase));
                }

                while (type.equals("CHAR(6)") && value.length() < 6) {
                    value.append(' ');
                }

                if (Pattern.compile(regex.toString(), Pattern.DOTALL)
                        .matcher(value).matches()) {
                    rows.add(String.valueOf(j));
                } else {
                    others.add(String.valueOf(j));
                }
            }

            String constant = "'" + pattern + "'"
                              + (escape == null ? ""
                                                : " ESCAPE '" + escape + "'");
            String parameter = "?" + (escape == null ? "" : " ESCAPE ?");

            for (String table : new String[] {
                "plain", "indexed", "pairs"
            }) {
                String key = table == "pairs" ? "k = 'x' AND " : "";

                for (String operand : new String[] { constant, parameter }) {
                    for (String not : new String[] { "", "NOT " }) {
                        PreparedStatement ps = connection.prepareStatement(
                            "SELECT id FROM " + table + " WHERE " + key + "s " + not
                            + "LIKE " + operand + " ORDER BY id");

                        if (operand == parameter) {
                            ps.setString(1, pattern);

                            if (escape != null) {
                                ps.setString(2, escape);
                            }
                        }

                        assertEquals(table + " " + type + " " + not + constant
                                     + " " + operand,
                                     String.join(" ", not.isEmpty() ? rows
                                                                    : others),
                                     list(ps));
                        ps.close();
                    }
                }
            }
        }
    }

    private static char fold(char c, boolean ignoreCase) {
        return ignoreCase ? Character.toLowerCase(Character.toUpperCase(c))
                          : c;
    }

    private static String random(Random random, String characters,
                                 int maxLength) {

        StringBuilder sb = new StringBuilder();

        for (int i = random.nextInt(maxLength + 1); i > 0; i--) {
            sb.append(characters.charAt(random.nextInt(characters.length())));
        }

        return sb.toString();
    }

    private String list(String sql) throws SQLException {
        return list(st.executeQuery(sql));
    }

    private String list(PreparedStatement ps) throws SQLException {
        return list(ps.executeQuery());
    }

    private static String list(ResultSet rs) throws SQLException {

        List<String> rows = new ArrayList<String>();

        while (rs.next()) {
            rows.add(rs.getString(1));
        }

        rs.close();

        return String.join(" ", rows);
    }
}
