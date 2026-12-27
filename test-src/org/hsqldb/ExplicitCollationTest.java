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

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The COLLATE clause of an expression is used wherever its value is compared.
 */
@ForSubject(ExpressionOrderBy.class)
public class ExplicitCollationTest extends TestCase {

    /** Ignores the case, so the results are those of UPPER. */
    private static final String EN = " COLLATE \"English 0\"";
    private static final String ST = " COLLATE SQL_TEXT";
    private String              dir;
    private Connection          c;
    private Statement           s;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("hsqldb-collate").toString();

        open();

        // the same values in both columns
        execute("CREATE TABLE t(id INT PRIMARY KEY, v VARCHAR(20),"
                + " w VARCHAR(20)" + EN + ", g INT)",
                "INSERT INTO t(id, v, g) VALUES (1, 'a', 1), (2, 'A', 1),"
                + " (3, 'b', 2), (4, 'B', 2), (5, NULL, 3), (6, 'ab', 3),"
                + " (7, 'AB', 3), (8, 'Ab', 3)",
                "UPDATE t SET w = v");
    }

    protected void tearDown() throws Exception {

        try {
            s.execute("SHUTDOWN");
        } catch (SQLException e) {}

        FileUtil.deleteOrRenameDatabaseFiles(dir + "/db");
        new File(dir).delete();
    }

    private void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir + "/db",
                                        "SA", "");
        s = c.createStatement();
    }

    private void reopen() throws SQLException {
        s.execute("SHUTDOWN");
        open();
    }

    private void execute(String... statements) throws SQLException {
        for (String sql : statements) {
            s.execute(sql);
        }
    }

    private String get(String sql) throws SQLException {
        try {
            return WaitTestCase.get(s, sql);
        } catch (SQLException e) {
            throw new SQLException(sql + ": " + e, e.getSQLState(), e);
        }
    }

    private void check(String expected, String sql) throws SQLException {
        assertEquals(sql, expected, get(sql));
    }

    private void checkError(String state, String sql) {
        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + ": " + e, state, e.getSQLState());
        }
    }

    private String getIds(String condition) throws SQLException {
        return get("SELECT id FROM t WHERE " + condition + " ORDER BY id");
    }

    private static final String[] PRIMARIES = {
        "v", "t.v", "(v)", "TRIM(v)", "SUBSTRING(v FROM 1 FOR 5)", "LOWER(v)",
        "REPLACE(v, 'x', 'y')", "LEFT(v, 9)", "COALESCE(v, 'A')",
        "CASE WHEN id > 0 THEN v ELSE 'x' END", "CAST(v AS VARCHAR(10))",
        "CAST(v AS CHAR(10))", "(SELECT x.v FROM t AS x WHERE x.id = t.id)",
        "(v || '')", "(ARRAY[v, 'q'])[1]", "NULLIF(v, 'zz')",
        "IFNULL(v, 'b')", "same(v)", "CONCAT(v, '')", "w"
    };
    private static final String[] COMPARISONS = {
        "= $'A'", "<> $'A'", "< $'B'", "<= $'a'", "> $'a'", ">= $'B'",
        "IN ($'A', $'B')", "NOT IN ($'A', $'B')", "BETWEEN $'A' AND $'AB'",
        "NOT BETWEEN $'A' AND $'AB'", "BETWEEN SYMMETRIC $'B' AND $'A'",
        "IS DISTINCT FROM $'A'", "IS NOT DISTINCT FROM $'A'",
        "= ANY (SELECT $v FROM t WHERE id = 2)",
        "<> ALL (SELECT $v FROM t WHERE id IN (2, 4))",
        "IN (SELECT $v FROM t WHERE id IN (2, 4))",
        "IN (VALUES $'A')", "= (SELECT $v FROM t WHERE id = 2)",
        "= $COALESCE(v, 'q')", "= $w"
    };

    /** The clause gives the same rows as the upper case of both values. */
    private void checkComparisons() throws SQLException {
        for (String e : PRIMARIES) {
            for (String c : COMPARISONS) {
                String expected = getIds("UPPER(" + e + ") "
                                         + c.replaceAll("\\$(\\w+\\(.*?\\))",
                                                        "UPPER($1)")
                                            .replaceAll("\\$('?\\w+'?)",
                                                        "UPPER($1)"));
                String plain = c.replace("$", "");

                assertEquals(e + " " + c, expected,
                             getIds(e + EN + " " + plain));

                // the first value has no clause
                if (!c.contains("SELECT") && !c.contains("VALUES")) {
                    String other =
                        c.replaceAll("\\$(\\w+\\(.*?\\))", "$1" + EN)
                         .replaceAll("\\$('?\\w+'?)", "$1" + EN);

                    assertEquals(e + " " + other, expected,
                                 getIds(e + " " + other));
                    assertEquals(e + EN + " " + other, expected,
                                 getIds(e + EN + " " + other));
                }
            }
        }
    }

    /** The results must be the same with indexes that have another order. */
    private void createIndexes() throws SQLException {
        execute("CREATE INDEX IF NOT EXISTS iv ON t(v)",
                "CREATE INDEX IF NOT EXISTS iw ON t(w)");
    }

    private void createFunction() throws SQLException {
        s.execute("CREATE FUNCTION same(p VARCHAR(20)) RETURNS VARCHAR(20)"
                  + " DETERMINISTIC RETURN p");
    }

    public void testComparisons() throws Exception {
        createFunction();
        checkComparisons();
    }

    /** An index with another order must not be used for the condition. */
    public void testComparisonsWithIndex() throws Exception {
        createFunction();
        createIndexes();
        checkComparisons();
    }

    /** The clause has precedence over the collation of the column. */
    public void testPrecedence() throws Exception {
        for (int i = 0; i < 2; i++) {
            for (String c : COMPARISONS) {
                if (c.contains("w")) {
                    continue;
                }

                String plain    = c.replace("$", "");
                String expected = getIds("v " + plain);

                assertEquals(c, expected, getIds("w" + ST + " " + plain));
            }

            check("1", "SELECT id FROM t WHERE w = 'a'" + ST);
            check("1", "SELECT id FROM t WHERE 'a'" + ST + " = w");
            check("1 6", "SELECT id FROM t WHERE w LIKE 'a%'" + ST
                         + " ORDER BY id");
            createIndexes();
        }
    }

    public void testLike() throws Exception {
        for (int i = 0; i < 2; i++) {
            for (String pattern : new String[]{ "a", "A%", "%b", "_B", "%",
                    "A_" }) {
                String expected = getIds("UPPER(v) LIKE UPPER('" + pattern
                                         + "')");

                for (String condition : new String[] {
                    "v" + EN + " LIKE '" + pattern + "'",
                    "v LIKE '" + pattern + "'" + EN,
                    "v" + EN + " LIKE '" + pattern + "'" + EN,
                    "v" + EN + " LIKE '" + pattern + "' ESCAPE '!'",
                    "v" + EN + " LIKE CAST('" + pattern + "' AS VARCHAR(9))",
                    "NOT v" + EN + " NOT LIKE '" + pattern + "'"
                }) {
                    assertEquals(condition, expected, getIds(condition));
                }

                assertEquals(getIds("v LIKE '" + pattern + "'"),
                             getIds("w" + ST + " LIKE '" + pattern + "'"));
            }

            createIndexes();
        }
    }

    public void testParameters() throws Exception {
        for (String condition : new String[] {
            "v" + EN + " = ?", "? = v" + EN, "v = ?" + EN, "?" + EN + " = v",
            "v" + EN + " IN (?)", "v" + EN + " IN ('x', ?)",
            "v" + EN + " LIKE ?", "v LIKE ?" + EN,
            "v" + EN + " BETWEEN ? AND 'A'",
            "(v" + EN + ", 1) = (?, 1)", "v" + EN + " = CAST(? AS CHAR(3))"
        }) {
            try (PreparedStatement p = c.prepareStatement(
                    "SELECT COUNT(*) FROM t WHERE " + condition)) {
                for (String value : new String[]{ "a", "A" }) {
                    p.setString(1, value);

                    ResultSet r = p.executeQuery();

                    assertTrue(r.next());
                    assertEquals(condition, 2, r.getInt(1));
                }
            }
        }
    }

    public void testRowsAndJoins() throws Exception {
        for (int i = 0; i < 2; i++) {
            assertEquals("1 2", getIds("(v" + EN + ", g) = ('A', 1)"));
            assertEquals("1 2", getIds("(v" + EN + ", g) IN (('A', 1))"));
            assertEquals("1 2 3 4",
                         getIds("(v" + EN + ", g) IN (SELECT x.v, x.g FROM t"
                                + " AS x WHERE x.id IN (1, 4))"));
            assertEquals("1 2",
                         getIds("(v, g) IN (SELECT x.v" + EN + ", x.g FROM t"
                                + " AS x WHERE x.id = 1)"));
            assertEquals("1 2", getIds("CASE v" + EN
                                       + " WHEN 'A' THEN TRUE ELSE FALSE END"));
            assertEquals("5 6 7 8",
                         getIds("v" + EN + " NOT IN ('a', 'b') OR v IS NULL"));

            String columns = "SELECT x.id, y.id FROM t AS x ";
            String order   = " ORDER BY x.id, y.id";
            String upper   = "ON UPPER(x.v) = UPPER(y.v)";

            for (String join : new String[]{ "JOIN", "LEFT JOIN",
                    "RIGHT JOIN", "FULL JOIN" }) {
                String expected = get(columns + join + " t AS y " + upper
                                      + order);

                for (String on : new String[] {
                    "ON x.v" + EN + " = y.v", "ON x.v = y.v" + EN,
                    "ON y.v" + EN + " = x.v" + EN, "ON y.v" + EN + " = x.w"
                }) {
                    check(expected, columns + join + " t AS y " + on + order);
                }

                check(get(columns + join + " t AS y ON x.v = y.v" + order),
                      columns + join + " t AS y ON x.w = y.w" + ST + order);
            }

            createIndexes();
        }
    }

    public void testGroups() throws Exception {
        for (int i = 0; i < 2; i++) {
            String expected = "null 1 a 2 ab 3 b 2";

            check(expected, "SELECT LOWER(v), COUNT(*) FROM t"
                            + " GROUP BY v" + EN + " ORDER BY 1");
            check(expected, "SELECT LOWER(x), COUNT(*) FROM (SELECT v" + EN
                            + " AS x FROM t) GROUP BY x ORDER BY 1");
            check(expected, "SELECT LOWER(v" + EN + "), COUNT(*) FROM t"
                            + " GROUP BY v" + EN + " ORDER BY 1");
            check("1 2 2 3", "SELECT COUNT(*) FROM t GROUP BY v" + EN
                             + " ORDER BY 1");
            check("1 2 2 3", "SELECT COUNT(*) FROM t GROUP BY TRIM(v)" + EN
                             + " ORDER BY 1");
            check("1 1 1 1 1 1 1 1",
                  "SELECT COUNT(*) FROM t GROUP BY w" + ST);
            check("1 1 1 1 1 1 1 1",
                  "SELECT COUNT(*) FROM t GROUP BY v, v" + EN);
            check("1 1 1 1 1 1 1 1",
                  "SELECT COUNT(*) FROM t GROUP BY v" + EN + ", v");
            check("1 1 1 1 1 1 1 1",
                  "SELECT COUNT(*) FROM t GROUP BY v" + EN + ", v" + ST);
            check("1 2 2 3", "SELECT COUNT(*) FROM t GROUP BY v" + EN + ", v"
                             + EN + " ORDER BY 1");
            check("1 2 2 3 8", "SELECT COUNT(*) FROM t GROUP BY ROLLUP(v" + EN
                               + ") ORDER BY 1");
            check("1 2 2 2 2 3 4 8",
                  "SELECT COUNT(*) FROM t GROUP BY GROUPING SETS ((v" + EN
                  + "), (g), ()) ORDER BY 1");
            check("0 1 0 2 0 2 0 3 1 8",
                  "SELECT GROUPING(v), COUNT(*) FROM t GROUP BY ROLLUP(v" + EN
                  + ") ORDER BY 1, 2");
            check("2", "SELECT COUNT(*) FROM t GROUP BY v" + EN
                       + " HAVING v" + EN + " = 'A'");
            check("2 2 3", "SELECT COUNT(*) FROM t GROUP BY v" + EN
                           + " HAVING MAX(v) IS NOT NULL ORDER BY 1");
            check("1 2 2 2 3 3",
                  "SELECT g, COUNT(*) FROM t WHERE v IS NOT NULL"
                  + " GROUP BY g, v" + EN + " ORDER BY 1, 2");
            createIndexes();
        }
    }

    public void testDistinctAndSets() throws Exception {
        for (int i = 0; i < 2; i++) {
            check("null a ab b", "SELECT DISTINCT LOWER(v" + EN + ") FROM t"
                                 + " ORDER BY 1");
            check("4", "SELECT COUNT(*) FROM (SELECT DISTINCT v" + EN
                       + " FROM t)");
            check("8", "SELECT COUNT(*) FROM (SELECT DISTINCT w" + ST
                       + " FROM t)");
            check("3 3 7", "SELECT COUNT(DISTINCT v" + EN + "),"
                           + " COUNT(DISTINCT w), COUNT(DISTINCT w" + ST
                           + ") FROM t");

            // a column of the select list can be used without the clause
            for (String order : new String[] {
                "v", "1", "v" + EN, "t.v", "t.v" + EN, "V" + EN + " ASC"
            }) {
                String values = get("SELECT DISTINCT v" + EN
                                    + " FROM t ORDER BY " + order);

                assertEquals(order, "null a ab b", values.toLowerCase());
            }

            check("A B", "SELECT DISTINCT UPPER(v)" + EN
                         + " FROM t WHERE g < 3 ORDER BY UPPER(v)");
            check("null 1", "SELECT DISTINCT v" + EN + " AS x, 1 FROM t"
                            + " WHERE id = 5 ORDER BY x");
            check("4", "SELECT COUNT(*) FROM (SELECT v" + EN
                       + " FROM t UNION SELECT v FROM t)");
            check("4", "SELECT COUNT(*) FROM (SELECT v FROM t"
                       + " UNION SELECT v" + EN + " FROM t)");
            check("8", "SELECT COUNT(*) FROM (SELECT w FROM t"
                       + " UNION SELECT v" + ST + " FROM t)");
            check("1", "SELECT COUNT(*) FROM (SELECT v" + EN + " FROM t"
                       + " INTERSECT SELECT 'aB' FROM t)");
            check("3", "SELECT COUNT(*) FROM (SELECT v" + EN + " FROM t"
                       + " EXCEPT SELECT 'aB' FROM t)");
            check("8", "SELECT COUNT(*) FROM (SELECT v FROM t"
                       + " EXCEPT SELECT 'aB' FROM t)");
            createIndexes();
        }
    }

    public void testOrder() throws Exception {
        String expected = get("SELECT id FROM t ORDER BY UPPER(v), id");
        String reverse  = get("SELECT id FROM t ORDER BY UPPER(v) DESC, id");
        String plain    = get("SELECT id FROM t ORDER BY v, id");

        assertEquals("5 1 2 6 7 8 3 4", expected);
        assertEquals("5 2 7 8 4 1 6 3", plain);

        for (int i = 0; i < 2; i++) {
            for (String e : new String[]{ "v", "t.v", "(v)", "TRIM(v)",
                    "COALESCE(v, '')", "(SELECT v FROM (VALUES (1)) AS q)" }) {
                check(expected, "SELECT id FROM t ORDER BY " + e + EN
                                + ", id");

                // an empty string is not NULL, which is first in both orders
                check(e.startsWith("COALESCE")
                      ? "3 4 6 7 8 1 2 5"
                      : reverse, "SELECT id FROM t ORDER BY " + e + EN
                                 + " DESC, id");
            }

            check(plain, "SELECT id FROM t ORDER BY w" + ST + ", id");
            check(expected, "SELECT id FROM (SELECT id, v" + EN
                            + " AS x FROM t) ORDER BY x, id");
            check("a A b B", "SELECT v" + EN + " AS x FROM t WHERE g < 3"
                             + " ORDER BY x, id");
            check("a A b B", "SELECT v" + EN + " FROM t WHERE g < 3"
                             + " ORDER BY v, id");
            check("A A B B a a b b",
                  "SELECT v, v" + EN + " AS x FROM t WHERE g < 3"
                  + " ORDER BY v, id");
            check("5 1", "SELECT id FROM t ORDER BY v" + EN
                         + ", id LIMIT 2");
            check("b", "SELECT LOWER(v) FROM t ORDER BY v" + EN
                       + " DESC NULLS LAST LIMIT 1");
            check("1 2 3 4", "SELECT id FROM t WHERE g < 3 UNION ALL"
                             + " SELECT id FROM t WHERE id < 0 ORDER BY id");
            check("A a B b", "SELECT v FROM t WHERE g < 3 UNION"
                             + " SELECT 'a' FROM t ORDER BY v" + EN + ", 1");
            createIndexes();
        }
    }

    public void testAggregates() throws Exception {
        s.execute("INSERT INTO t(id, v, w, g) VALUES (9, 'C', 'C', 4)");

        for (int i = 0; i < 2; i++) {
            check("b C C b", "SELECT MAX(v), MAX(v" + EN + "), MAX(w), MAX(w"
                             + ST + ") FROM t");
            check("A a", "SELECT MIN(v), LOWER(MIN(v" + EN + ")) FROM t");
            check("1,2,6,7,8,3,4,9",
                  "SELECT LISTAGG(id, ',') WITHIN GROUP (ORDER BY v" + EN
                  + ", id) FROM t WHERE v IS NOT NULL");
            check("9,3,4,6,7,8,1,2",
                  "SELECT GROUP_CONCAT(id ORDER BY v" + EN
                  + " DESC, id SEPARATOR ',') FROM t WHERE v IS NOT NULL");
            check("ARRAY[1,2,3,4]",
                  "SELECT ARRAY_AGG(id ORDER BY v" + EN
                  + ", id) FROM t WHERE g < 3");
            check("2,4,1,3",
                  "SELECT LISTAGG(id, ',') WITHIN GROUP (ORDER BY w" + ST
                  + ", id) FROM t WHERE g < 3");
            check("2", "SELECT COUNT(*) FILTER (WHERE v" + EN
                       + " = 'a') FROM t");
            check("B a a B",
                  "SELECT GREATEST(v" + EN + ", 'B'), LEAST(v, 'B'" + EN
                  + "), GREATEST(w" + ST + ", 'B'), LEAST(w, 'B'" + ST
                  + ") FROM t WHERE id = 1");
            createIndexes();
        }
    }

    public void testChanges() throws Exception {
        assertEquals(2, s.executeUpdate("UPDATE t SET g = 9 WHERE v" + EN
                                        + " = 'A'"));
        assertEquals(3, s.executeUpdate(
            "MERGE INTO t USING (VALUES ('aB')) AS x(k) ON t.v" + EN
            + " = x.k WHEN MATCHED THEN UPDATE SET g = 10"));
        check("9 9 2 2 3 10 10 10", "SELECT g FROM t ORDER BY id");
        assertEquals(2, s.executeUpdate("DELETE FROM t WHERE 'b'" + EN
                                        + " = v"));
        assertEquals(6, s.executeUpdate("UPDATE t SET v = v" + EN));
        check("1", "SELECT id FROM t WHERE v = 'a'");
        s.execute("CREATE TABLE n AS (SELECT id, v" + EN + " AS x, w" + ST
                  + " AS y FROM t) WITH DATA");

        // the columns have the collations, but not their precedence
        for (int i = 0; i < 2; i++) {
            check("1 2", "SELECT id FROM n WHERE x = 'a' ORDER BY id");
            check("1", "SELECT id FROM n WHERE y = 'a'");
            check("1", "SELECT id FROM n WHERE x = 'a'" + ST);
            check("1 2", "SELECT id FROM n WHERE x = y AND id < 3"
                         + " ORDER BY id");
            check("2", "SELECT COUNT(*) FROM n AS a JOIN n AS b"
                       + " ON a.x = b.y WHERE a.id = 1");
            reopen();
        }
    }

    public void testDefinitions() throws Exception {
        execute("CREATE COLLATION own FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM \"English 0\"",
                "CREATE TABLE u(v VARCHAR(20), w VARCHAR(20)" + EN + ","
                + " g VARCHAR(9) GENERATED ALWAYS AS (CASE WHEN v" + EN
                + " = 'A' THEN 'y' WHEN w" + ST + " = 'b' THEN 'b'"
                + " ELSE 'n' END),"
                + " CONSTRAINT c1 CHECK (v COLLATE own <> 'x'),"
                + " CONSTRAINT c2 CHECK (w" + ST + " <> 'y'),"
                + " CONSTRAINT c3 CHECK (v" + EN + " NOT LIKE 'q%'))",
                "CREATE TABLE o(x VARCHAR(20))",
                "CREATE TRIGGER r AFTER INSERT ON u REFERENCING NEW AS n"
                + " FOR EACH ROW WHEN (n.v" + EN + " = 'A')"
                + " INSERT INTO o VALUES (n.v)",
                "CREATE FUNCTION f(p VARCHAR(20)) RETURNS INT BEGIN ATOMIC"
                + " IF p COLLATE own = 'A' THEN RETURN 1; END IF;"
                + " RETURN 0; END",
                "CREATE VIEW x1 AS SELECT id, v" + EN + " FROM t",
                "CREATE VIEW x2 AS SELECT id FROM t WHERE v COLLATE own = 'A'",
                "CREATE VIEW x3(v, n) AS SELECT v" + EN + ", COUNT(*) FROM t"
                + " GROUP BY v" + EN,
                "CREATE ROLE ro", "CREATE USER us PASSWORD 'us'",
                "GRANT SELECT FILTER (WHERE v" + EN + " = 'A') ON t TO ro",
                "GRANT ro TO us");

        for (int i = 0; i < 3; i++) {
            s.execute("INSERT INTO u(v, w) VALUES ('a', 'x'), ('A', 'Y'),"
                      + " ('c', 'b'), ('d', 'B')");
            check("y y b n", "SELECT g FROM u ORDER BY v" + EN
                                  + ", v DESC");
            check("A a", "SELECT x FROM o ORDER BY x");
            checkError("23513", "INSERT INTO u(v) VALUES ('X')");
            checkError("23513", "INSERT INTO u(w) VALUES ('y')");
            checkError("23513", "INSERT INTO u(v) VALUES ('Qa')");
            check("1 1 0", "VALUES (f('a'), f('A'), f('b'))");
            check("1 2", "SELECT id FROM x1 WHERE v = 'A' ORDER BY id");
            check("1", "SELECT id FROM x1 WHERE v = 'a'" + ST);
            check("1 2", "SELECT id FROM x2 ORDER BY id");
            check("2", "SELECT n FROM x3 WHERE v = 'A'");

            try (Connection u = DriverManager.getConnection(
                    "jdbc:hsqldb:file:" + dir + "/db", "US", "us")) {
                assertEquals("1 2",
                             WaitTestCase.get(
                                 u.createStatement(),
                                 "SELECT id FROM t ORDER BY id"));
            }

            checkError("42502", "DROP COLLATION own");
            execute("DELETE FROM u", "DELETE FROM o",
                    "ALTER TABLE t ADD COLUMN q" + i + " INT");
            reopen();
        }
    }

    /** The column has the name and the type of the value. */
    public void testNames() throws Exception {

        ResultSet r = s.executeQuery("SELECT v" + EN + ", t.w" + ST + ", v"
                                     + EN + " AS z, UPPER(v)" + EN
                                     + " FROM t ORDER BY id");

        assertEquals("V", r.getMetaData().getColumnLabel(1));
        assertEquals("W", r.getMetaData().getColumnLabel(2));
        assertEquals("Z", r.getMetaData().getColumnLabel(3));
        assertEquals("VARCHAR", r.getMetaData().getColumnTypeName(1));
        assertEquals(20, r.getMetaData().getPrecision(1));
        assertTrue(r.next());
        assertEquals("a", r.getString("v"));
        assertEquals("a", r.getString("z"));
        check("a", "SELECT v FROM (SELECT id, v" + EN + " FROM t)"
                   + " WHERE id = 1");
    }

    public void testErrors() throws Exception {
        checkError("2H000", "SELECT id" + EN + " FROM t");
        checkError("2H000", "SELECT id FROM t WHERE id" + EN + " = 1");
        checkError("2H000", "SELECT CURRENT_DATE" + EN + " FROM t");
        checkError("2H000", "SELECT ARRAY['a']" + EN + " FROM t");
        checkError("2H000", "SELECT TRUE" + EN + " FROM t");
        checkError("42501", "SELECT v COLLATE nosuch FROM t");
        checkError("42501", "SELECT id FROM t WHERE v COLLATE nosuch = 'a'");
        checkError("42581", "SELECT v COLLATE FROM t");

        // two different clauses
        String de = " COLLATE \"German 0\"";

        for (String condition : new String[] {
            "v" + EN + " = 'a'" + de, "v" + EN + " LIKE 'a'" + de,
            "v" + EN + " IN ('a'" + de + ")", "v" + EN + " = v" + ST,
            "v" + EN + " BETWEEN 'a' AND 'b'" + de,
            "(v" + EN + ", 1) = (v" + de + ", 1)", "v" + EN + " > v" + de,
            "COALESCE(v" + EN + ", 'a'" + de + ") = 'a'",
            "v" + EN + " IS DISTINCT FROM 'a'" + de,
            "v" + EN + " = v" + de, "ARRAY[v" + EN + "] = ARRAY[v" + de + "]"
        }) {
            checkError("42562", "SELECT id FROM t WHERE " + condition);

            // also when nothing is compared
            checkError("42562", "SELECT id FROM t WHERE id < 0 AND "
                                + condition);
            checkError("42562", "CREATE VIEW x AS SELECT id FROM t WHERE "
                                + condition);
            checkError("42562",
                       "CREATE FUNCTION f(v VARCHAR(20)) RETURNS BOOLEAN"
                       + " IF " + condition + " THEN RETURN TRUE;"
                       + " ELSE RETURN FALSE; END IF");
        }

        checkError("42562", "SELECT v" + EN + " FROM t UNION SELECT v" + de
                            + " FROM t");
        checkError("42562", "CREATE VIEW x AS SELECT id FROM t WHERE v" + EN
                            + " = v" + de);

        // the columns of a subquery do not have the precedence
        check("1 2", "SELECT id FROM t WHERE v" + EN + " IN (SELECT v" + ST
                     + " FROM t WHERE id = 1) ORDER BY id");
        check("1", "SELECT id FROM t WHERE v" + ST + " IN (SELECT v" + EN
                   + " FROM t WHERE id = 1) ORDER BY id");

        // the last clause of a value in brackets
        check("1", "SELECT id FROM t WHERE (v" + EN + ")" + ST + " = 'a'");
        check("1 2", "SELECT id FROM t WHERE (v" + EN + ")" + EN
                     + " = 'a' ORDER BY id");
    }

    /** The clause was ignored by older versions, also where it is an error. */
    public void testOlderVersion() throws Exception {
        execute("CREATE VIEW x1 AS SELECT id FROM t WHERE v = 'A'",
                "CREATE VIEW x2 AS SELECT id AS i FROM t",
                "CREATE FUNCTION f(p INT) RETURNS INT BEGIN ATOMIC"
                + " IF p = 1 THEN RETURN 1; END IF; RETURN 0; END",
                "SHUTDOWN");

        java.nio.file.Path file   = new File(dir, "db.script").toPath();
        String             script =
            new String(Files.readAllBytes(file), "ISO-8859-1");
        String old = script.replace("WHERE V='A'",
                                    "WHERE V COLLATE \"English 0\"="
                                    + "'A'COLLATE \"German 0\"")
                           .replace("SELECT ID AS I",
                                    "SELECT ID COLLATE \"English 0\" AS I")
                           .replace("IF P=1",
                                    "IF P COLLATE \"English 0\"=1");

        assertEquals(5, old.split("COLLATE", -1).length
                        - script.split("COLLATE", -1).length + 1);
        Files.write(file, old.getBytes("ISO-8859-1"));

        for (int i = 0; i < 2; i++) {
            open();
            check("8", "SELECT COUNT(*) FROM t");
            check("1 0", "VALUES (f(1), f(2))");
            execute("DROP VIEW x1", "CREATE VIEW x1 AS SELECT id FROM t",
                    "SHUTDOWN");
        }

        open();
    }
}
