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
import java.sql.ParameterMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import junit.framework.TestCase;

/**
 * The functions with regular expressions, and all arguments of
 * REGEXP_REPLACE.
 */
public class RegexpFunctionsTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:regexp", "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        try (ResultSet rs = s.executeQuery(sql)) {
            assertTrue(sql, rs.next());

            return rs.getString(1);
        }
    }

    private String value(String expression) throws SQLException {
        return query("VALUES " + expression);
    }

    private void checkError(String state, String expression) {

        try {
            fail(expression + ' ' + value(expression));
        } catch (SQLException e) {
            assertEquals(expression + ' ' + e, state, e.getSQLState());
        }
    }

    /** the expected result is that of the Java classes */
    private static String replace(String text, String pattern, String replace,
                                  int start, int count, String options) {

        int flags = 0;

        for (char option : options.toCharArray()) {
            flags |= option == 'i'
                     ? Pattern.CASE_INSENSITIVE
                     : option == 'c'
                       ? Pattern.UNICODE_CASE
                       : option == 'n'
                         ? Pattern.DOTALL
                         : Pattern.MULTILINE;
        }

        if (start > text.length() + 1) {
            return text;
        }

        Matcher      m    = Pattern.compile(pattern, flags).matcher(text);
        StringBuffer sb   = new StringBuffer();
        boolean      next = m.find(start - 1);

        while (next) {
            m.appendReplacement(sb, replace);

            next = count == 0 && m.find();
        }

        return m.appendTail(sb).toString();
    }

    public void testReplaceArguments() throws SQLException {

        String[] texts = {
            "", "a", "aAbB aa", "abc\nABC\n", "\u010d\u010c \u00e1b", "x.x"
        };
        String[] patterns = {
            "a", "A", "\u010d", "^.", ".$", "^b", "c.A", "(a)(b)?", "", "x*",
            "(?<=a)a", "\\.", "[a-c]+"
        };
        String[] options = {
            "", "i", "c", "ic", "ci", "n", "m", "in", "imnc", "ii"
        };

        try (PreparedStatement all = c.prepareStatement(
                "VALUES REGEXP_REPLACE(CAST(? AS VARCHAR(20)), ?, ?, ?, ?,"
                + " ?)")) {
            for (String text : texts) {
                for (String pattern : patterns) {
                    for (String option : options) {
                        for (int start = 1; start < 10; start++) {
                            for (int count = 0; count < 2; count++) {
                                String expected = replace(text, pattern,
                                                          "[$0]", start,
                                                          count, option);

                                all.setString(1, text);
                                all.setString(2, pattern);
                                all.setString(3, "[$0]");
                                all.setInt(4, start);
                                all.setInt(5, count);
                                all.setString(6, option);

                                try (ResultSet rs = all.executeQuery()) {
                                    rs.next();
                                    assertEquals(text + ' ' + pattern + ' '
                                                 + start + ' ' + count + ' '
                                                 + option, expected,
                                                 rs.getString(1));
                                }

                                if (start < 4) {
                                    assertEquals(expected,
                                                 value("REGEXP_REPLACE('"
                                                       + text + "', '"
                                                       + pattern + "', '[$0]',"
                                                       + start + ", " + count
                                                       + ", '" + option
                                                       + "')"));
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    public void testExamples() throws SQLException {

        String[][] values = {
            { "REGEXP_REPLACE('aba', 'a')", "b" },
            { "REGEXP_REPLACE('aba', 'a', 'x')", "xbx" },
            { "REGEXP_REPLACE('aba', 'a', 'x', 1)", "xbx" },
            { "REGEXP_REPLACE('aba', 'a', 'x', 2)", "abx" },
            { "REGEXP_REPLACE('aba', 'a', 'x', 3)", "abx" },
            { "REGEXP_REPLACE('aba', 'a', 'x', 4)", "aba" },
            { "REGEXP_REPLACE('aba', 'a', 'x', 4294967297)", "aba" },
            { "REGEXP_REPLACE('aba', '$', 'x', 4)", "abax" },
            { "REGEXP_REPLACE('aba', 'a', 'x', 1, 1)", "xba" },
            { "REGEXP_REPLACE('aba', 'a', 'x', 2, 1)", "abx" },
            { "REGEXP_REPLACE('aba', '^b', 'x', 2)", "aba" },
            { "REGEXP_REPLACE('a', 'a', 'x', 1)", "x" },
            { "REGEXP_REPLACE('aba', 'A', 'x', 1, 0, 'i')", "xbx" },
            { "REGEXP_REPLACE('aba', 'A', 'x', 1, 1, 'i')", "xba" },
            { "REGEXP_REPLACE('aba', 'A', 'x', 1, 0, 'c')", "aba" },
            { "REGEXP_REPLACE('a-b', '(.)-(.)', '$2-$1')", "b-a" },
            { "REGEXP_REPLACE('a-b', '(?<x>.)-', '${x}\\$')", "a$b" },
            { "REGEXP_REPLACE(CAST('aba' AS CLOB), 'a', CAST('x' AS CLOB), 2)",
              "abx" },
            { "REGEXP_REPLACE(NULL, 'a', 'x')", null },
            { "REGEXP_REPLACE('a', NULL, 'x')", null },
            { "REGEXP_REPLACE('a', 'a', NULL)", null },
            { "REGEXP_REPLACE('a', 'a', 'x', NULL)", null },
            { "REGEXP_REPLACE('a', 'a', 'x', 1, NULL)", null },
            { "REGEXP_REPLACE('a', 'a', 'x', 1, 0, NULL)", null },
            { "REGEXP_COUNT('aba', 'a')", "2" },
            { "REGEXP_COUNT('aba', 'x')", "0" },
            { "REGEXP_COUNT('aba', '')", "4" },
            { "REGEXP_INSTR('aba', 'b')", "2" },
            { "REGEXP_INSTR('aba', 'x')", "0" },
            { "REGEXP_LIKE('aba', 'a')", "FALSE" },
            { "REGEXP_LIKE('aba', 'a.*')", "TRUE" },
            { "REGEXP_MATCHES('aba', '(?i)ABA')", "TRUE" },
            { "REGEXP_SUBSTR('aba', 'b.')", "ba" },
            { "REGEXP_SUBSTR('aba', 'x')", null },
            { "REGEXP_SUBSTRING('aba', '.b')", "ab" },
            { "CARDINALITY(REGEXP_SUBSTRING_ARRAY('aba', 'a'))", "2" },
            { "CARDINALITY(REGEXP_SUBSTRING_ARRAY('aba', 'x'))", "0" },
            { "REGEXP_COUNT(NULL, 'a')", null },
            { "REGEXP_LIKE('a', NULL)", null },
        };

        for (String[] value : values) {
            assertEquals(value[0], value[1], value(value[0]));
        }
    }

    public void testErrors() throws SQLException {

        s.execute("CREATE TABLE t(p VARCHAR(10))");
        s.execute("INSERT INTO t VALUES '('");

        for (String function : new String[] {
            "COUNT", "INSTR", "LIKE", "MATCHES", "REPLACE", "SUBSTR",
            "SUBSTRING", "SUBSTRING_ARRAY"
        }) {
            for (String pattern : new String[] {
                "'('", "'a{'", "'[b'", "'*'", "'(?<a'", "(SELECT p FROM t)"
            }) {
                checkError("2201B",
                           "REGEXP_" + function + "('a', " + pattern + ')');
            }

            checkError("42561", "REGEXP_" + function + "('a', 1)");
            checkError("42561", "REGEXP_" + function + "(1, 'a')");
            checkError("42561",
                       "REGEXP_" + function + "('a', CAST('a' AS CLOB))");
        }

        String prefix = "REGEXP_REPLACE('ab', 'a', ";

        checkError("2201V", prefix + "'$1')");
        checkError("2201V", prefix + "'$')");
        checkError("2201V", prefix + "'\\')");
        checkError("2201V", prefix + "'${x}')");
        checkError("42561", prefix + "5)");
        checkError("42561", prefix + "X'01')");
        checkError("42563", prefix + "'x', 'i')");
        checkError("42563", prefix + "'x', 1, 'i')");
        checkError("42563", prefix + "'x', TRUE)");
        checkError("42561", prefix + "'x', 1, 0, 1)");
        checkError("42561", prefix + "'x', 1, 0, CAST('i' AS CLOB))");
        checkError("22003", prefix + "'x', 0)");
        checkError("22003", prefix + "'x', -1)");
        checkError("22003", prefix + "'x', 1, -1)");
        checkError("22511", prefix + "'x', 1, 2)");
        checkError("22511", prefix + "'x', 1, 4294967296)");
        checkError("22511", prefix + "'x', 1, 0, 'q')");
        checkError("22511", prefix + "'x', 1, 0, 'iq')");

        // the replacement is not used
        assertEquals("ab", value("REGEXP_REPLACE('ab', 'x', '$1')"));

        // the pattern is longer than the stack allows
        try {
            value("REGEXP_COUNT(REPEAT('a', 200000), '(a|b)*')");
        } catch (SQLException e) {
            assertEquals("1", value("1"));
        }
    }

    /** the arguments are columns, with other values in each row */
    public void testColumns() throws SQLException {

        s.execute("CREATE TABLE t(id INT PRIMARY KEY, a VARCHAR(20), p"
                  + " VARCHAR(5), r VARCHAR(5), n BIGINT, c SMALLINT, o"
                  + " CHAR(1))");
        s.execute("INSERT INTO t VALUES (1, 'aAa', 'a', 'x', 1, 0, 'i'), (2,"
                  + " 'aAa', 'a', 'x', 2, 0, 'c'), (3, 'aAa', 'A', 'y', 1, 1,"
                  + " 'i'), (4, NULL, 'a', 'x', 1, 0, 'i'), (5, 'aAa', 'a',"
                  + " 'x', 1, 0, NULL)");

        String expression = "REGEXP_REPLACE(a, p, r, n, c, o)";

        assertEquals("xxx,aAx,yAa,-,-",
                     query("SELECT LISTAGG(COALESCE(" + expression
                           + ", '-'), ',') WITHIN GROUP (ORDER BY id) FROM"
                           + " t"));

        // a constant pattern, options of the row
        assertEquals("xxx,aAx,xAa,-,-",
                     query("SELECT LISTAGG(COALESCE(REGEXP_REPLACE(a, 'a', 'x',"
                           + " n, c, o), '-'), ',') WITHIN GROUP (ORDER BY id)"
                           + " FROM t"));

        // stored in definitions
        s.execute("CREATE VIEW v AS SELECT id, REGEXP_REPLACE(a, 'A', 'x', 1,"
                  + " 1, 'i') AS x FROM t");
        s.execute("ALTER TABLE t ADD COLUMN g VARCHAR(20) GENERATED ALWAYS AS"
                  + " (" + expression + ')');
        s.execute("ALTER TABLE t ADD CHECK (REGEXP_REPLACE(a, 'b', '', 1, 0,"
                  + " 'i') = a)");
        assertEquals("xAa", query("SELECT x FROM v WHERE id = 2"));
        assertEquals("yAa", query("SELECT g FROM t WHERE id = 3"));

        try {
            s.execute("UPDATE t SET a = 'aB' WHERE id = 1");
            fail();
        } catch (SQLException e) {
            assertEquals("23513", e.getSQLState());
        }

        s.execute("UPDATE t SET o = 'c' WHERE id = 1");
        assertEquals("xAx", query("SELECT g FROM t WHERE id = 1"));
    }

    public void testParameters() throws SQLException {

        try (PreparedStatement ps = c.prepareStatement(
                "VALUES REGEXP_REPLACE(?, ?, ?, ?, ?, ?)")) {
            ParameterMetaData md = ps.getParameterMetaData();
            StringBuilder     sb = new StringBuilder();

            for (int i = 1; i <= 6; i++) {
                sb.append(md.getParameterTypeName(i)).append(' ');
            }

            assertEquals("VARCHAR VARCHAR VARCHAR INTEGER INTEGER VARCHAR ",
                         sb.toString());

            Object[] values = { "aba", "A", "x", 2, 1, "i" };

            for (int i = -1; i < 6; i++) {
                for (int j = 0; j < 6; j++) {
                    ps.setObject(j + 1, i == j
                                        ? null
                                        : values[j]);
                }

                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    assertEquals(i == -1
                                 ? "abx"
                                 : null, rs.getString(1));
                }
            }
        }
    }
}
