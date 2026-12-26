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
        checkPatterns("VARCHAR(8)", "ab%_!\\.");
    }

    private void checkPatterns(String type,
                               String characters) throws Exception {

        Random       random = new Random(1);
        List<String> values = new ArrayList<String>();

        st.execute("CREATE TABLE plain (id INT PRIMARY KEY, s " + type + ")");
        st.execute("CREATE TABLE indexed (id INT PRIMARY KEY, s " + type
                   + ")");
        st.execute("CREATE INDEX i ON indexed(s)");

        for (int i = 0; i < 200; i++) {
            values.add(i == 0 ? null
                              : random(random, characters, 6));
        }

        for (String table : new String[] { "plain", "indexed" }) {
            PreparedStatement ps = connection.prepareStatement("INSERT INTO "
                + table + " VALUES (?, ?)");

            for (int i = 0; i < values.size(); i++) {
                ps.setInt(1, i);
                ps.setString(2, values.get(i));
                ps.execute();
            }
        }

        for (int i = 0; i < 400; i++) {
            String pattern = random(random, characters + "%%%_", 6);
            String escape  = i % 2 == 0 ? null : "!";

            if (escape != null
                    && !pattern.matches("([^!]|![!%_])*")) {
                continue;
            }

            StringBuilder regex  = new StringBuilder();
            List<String>  rows   = new ArrayList<String>();
            List<String>  others = new ArrayList<String>();

            for (int j = 0; j < pattern.length(); j++) {
                char c = pattern.charAt(j);

                if (escape != null && c == '!') {
                    regex.append(
                        Pattern.quote(pattern.substring(++j, j + 1)));
                } else if (c == '%') {
                    regex.append(".*");
                } else if (c == '_') {
                    regex.append('.');
                } else {
                    regex.append(Pattern.quote(String.valueOf(c)));
                }
            }

            for (int j = 1; j < values.size(); j++) {
                if (values.get(j).matches("(?s)" + regex)) {
                    rows.add(String.valueOf(j));
                } else {
                    others.add(String.valueOf(j));
                }
            }

            String constant = "'" + pattern + "'"
                              + (escape == null ? "" : " ESCAPE '!'");
            String parameter = "?" + (escape == null ? "" : " ESCAPE ?");

            for (String table : new String[] { "plain", "indexed" }) {
                for (String operand : new String[] { constant, parameter }) {
                    for (String not : new String[] { "", "NOT " }) {
                        PreparedStatement ps = connection.prepareStatement(
                            "SELECT id FROM " + table + " WHERE s " + not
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
