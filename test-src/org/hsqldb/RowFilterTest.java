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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import junit.framework.TestCase;

/**
 * A user who has rights to some rows of a table only, by GRANT with FILTER,
 * must get the same results as if the table contained only these rows. Each
 * query is executed by such a user, and by the owner with a subquery that
 * returns only the rows of the filter in place of the table.
 */
public class RowFilterTest extends TestCase {

    private static final String url = "jdbc:hsqldb:mem:rowfiltertest";

    private Connection connection;
    private Statement  st;
    private Connection userConnection;
    private Statement  user;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(url, "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE o(id INT PRIMARY KEY, x INT)");
        st.execute("INSERT INTO o VALUES (1, 1), (2, 5), (3, 3), (9, 1)");
        st.execute("CREATE TABLE f(a INT)");
        st.execute("INSERT INTO f VALUES (1)");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("CREATE ROLE r");
        st.execute("GRANT r TO u");
        st.execute("GRANT SELECT ON o TO r");

        userConnection = DriverManager.getConnection(url, "U", "u");
        user           = userConnection.createStatement();
    }

    protected void tearDown() throws Exception {

        userConnection.close();
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    /** # is the table with the filter, and A, B, C are names of its columns */
    private static final String[] queries = {
        "SELECT * FROM #",
        "SELECT q.C, q.A FROM # WHERE q.B > 0 OR q.B IS NULL",
        "SELECT COUNT(B) FROM #",
        "SELECT MAX(A), MIN(A) FROM #",
        "SELECT MAX(A) FROM #",
        "SELECT MIN(A) FROM #",
        "SELECT MAX(B) FROM #",
        "SELECT MIN(B) FROM #",
        "SELECT DISTINCT B FROM #",
        "SELECT B, COUNT(*) FROM # GROUP BY B",
        "SELECT A FROM # ORDER BY A DESC",
        "SELECT A FROM # ORDER BY A DESC LIMIT 1",
        "SELECT A FROM # ORDER BY B, A LIMIT 1 OFFSET 1",
        "SELECT A FROM # WHERE A = 1",
        "SELECT A FROM # WHERE A = 1 OR A = 2",
        "SELECT A FROM # WHERE B = 5 OR B = 1",
        "SELECT A FROM # WHERE A IN (1, 2, 5)",
        "SELECT A FROM # WHERE B IS NULL",
        "SELECT A FROM # WHERE B IS NULL OR B IS NOT NULL",
        "SELECT o.id, q.A FROM o, # WHERE o.x = q.B",
        "SELECT o.id, q.A FROM o LEFT JOIN # ON o.x = q.B",
        "SELECT o.id, q.A FROM # LEFT JOIN o ON o.x = q.C",
        "SELECT o.id, q.A FROM o RIGHT JOIN # ON o.x = q.B",
        "SELECT o.id, q.A FROM o FULL JOIN # ON o.id = q.A"
        + " WHERE o.id = 1 OR q.A > 1",
        "SELECT o.id FROM o WHERE EXISTS (SELECT * FROM # WHERE q.A = o.id)",
        "SELECT o.id FROM o WHERE o.id NOT IN (SELECT A FROM #)",
        "SELECT o.id FROM o WHERE o.id IN (SELECT A FROM #)",
        "SELECT (SELECT MAX(A) FROM # WHERE B >= o.x) FROM o",
        "SELECT A FROM # UNION SELECT id FROM o",
        "SELECT id FROM o EXCEPT SELECT A FROM #",
        "SELECT * FROM (SELECT * FROM #) z",
        "SELECT * FROM (SELECT * FROM # LIMIT 9) z WHERE z.A > 1",
        "WITH z AS (SELECT A FROM #) SELECT * FROM z, z z2",
        "SELECT * FROM o, LATERAL (SELECT A FROM # WHERE B = o.x) z",
        "SELECT * FROM (VALUES (1), (2)) v WHERE 2 = ANY (SELECT A FROM #)",
        "SELECT ARRAY(SELECT A FROM # ORDER BY A) FROM o",
        "SELECT GROUP_CONCAT(A ORDER BY A) FROM #"
    };

    private static final String[] counts = {
        "SELECT COUNT(*) FROM #",
        "SELECT COUNT(1) FROM #",
        "SELECT COUNT(A) FROM #",
        "SELECT COUNT(DISTINCT A) FROM #",
        "SELECT COUNT(*) FROM # WHERE A > 1",
        "SELECT COUNT(*) FROM #, o",
        "SELECT COUNT(*) + 1 FROM #",
        "SELECT COUNT(*), MAX(A) FROM #",
        "SELECT COUNT(*) FROM # HAVING COUNT(*) < 6",
        "SELECT (SELECT COUNT(*) FROM #) FROM o",
        "SELECT * FROM o WHERE id = (SELECT COUNT(*) FROM #)",
        "SELECT * FROM (SELECT COUNT(*) AS n FROM #) z",
        "SELECT COUNT(*) FROM # UNION ALL SELECT id FROM o"
    };

    /** the ways to name a table and its columns in a query */
    private static final String[] references = {
        "", " q", " q(id, x, y)", " q(x, id, y)", " q(y, x, id)", " q(a, b, c)",
        " AS q(x, y, a)"
    };

    /**
     * The names in the filter are those of the table, also when the query uses
     * them for other columns or for other tables.
     */
    public void testNames() throws Exception {

        checkFilter("x = 1", queries);
        checkFilter("t.x = 1", queries);
        checkFilter("(id > 0 AND t.x = 1) OR y = 9 AND x = 0", queries);
        checkFilter("CASE WHEN x IS NULL THEN FALSE ELSE t.x = y AND y < 9 END", queries);
    }

    /** COUNT(*) without a condition is the number of rows of the table */
    public void testCount() throws Exception {
        checkFilter("t.x = 1", counts);
    }

    /** the filter reads tables that the user has no rights to */
    public void testSubquery() throws Exception {

        st.execute("CREATE TABLE g(b INT)");
        st.execute("INSERT INTO g VALUES (0), (1), (1), (3)");
        st.execute("CREATE FUNCTION fu(i INT) RETURNS BOOLEAN RETURN i = 1");

        for (String filter : new String[] {
            "x IN (SELECT a FROM f)",
            "t.x = (SELECT MAX(a) FROM f)",
            "id NOT IN (SELECT 9 FROM f) AND x = ANY (SELECT a FROM f)",
            "x IN (SELECT a FROM f WHERE a IN (SELECT b FROM g WHERE b > 0))",
            "x IN (SELECT a FROM f JOIN (SELECT DISTINCT b FROM g) z ON a = b)",
            "EXISTS (SELECT * FROM g WHERE b = 3) AND x = 1",
            "NOT EXISTS (SELECT * FROM f, g WHERE b > 3) AND t.x = 1",
            "(SELECT MAX(a) FROM f) = x",
            "(x, y + 1) = (SELECT a, a + 1 FROM f) AND id < 9",
            "(SELECT COUNT(*) FROM f, f f2, g) = 4 AND x = 1",
            "CASE WHEN EXISTS (SELECT * FROM f) THEN x ELSE id END = 1"
            + " AND id > 1",
            "x = (SELECT MIN(b) FROM g WHERE b >= (SELECT MAX(a) FROM f))",
            "x IN (WITH z AS (SELECT a FROM f) SELECT z.a FROM z, z z2)",
            "fu(x) AND (SELECT fu(MAX(a)) FROM f)"
        }) {
            checkFilter(filter, queries);
            checkFilter(filter, counts);
        }
    }

    /** the subqueries can use the columns of the filtered row */
    public void testCorrelatedSubquery() throws Exception {

        st.execute("CREATE TABLE g(b INT)");
        st.execute("INSERT INTO g VALUES (0), (1), (1), (3)");
        st.execute("CREATE FUNCTION fu(i INT) RETURNS BOOLEAN RETURN i = 1");

        for (String filter : new String[] {
            "EXISTS (SELECT * FROM f WHERE a = t.x)",
            "EXISTS (SELECT * FROM f WHERE a = x)",
            "x = (SELECT a FROM f WHERE a = t.y)",
            "x IN (SELECT a FROM f WHERE a = y)",
            "x IN (SELECT a FROM f) AND x IN (SELECT b FROM g WHERE b = y)",
            "(SELECT COUNT(*) FROM f WHERE a = t.x) = 1",
            "EXISTS (SELECT * FROM o WHERE o.id = t.y AND o.x = t.x)",
            "EXISTS (SELECT * FROM f WHERE a = 1 AND EXISTS (SELECT * FROM g"
            + " WHERE b = f.a AND b = t.x))",
            "EXISTS (SELECT * FROM g WHERE b = (SELECT MAX(a) FROM f"
            + " WHERE a = g.b)) AND x = 1",
            "NOT EXISTS (SELECT * FROM f WHERE a <> t.x OR t.x IS NULL)",
            "x + y = ALL (SELECT a + t.y FROM f)",
            "x = (SELECT MAX(a) FROM f WHERE a <= t.x) AND id > 0",
            "1 = (SELECT SUM(a + t.x) - 1 FROM f)",
            "fu(x) AND EXISTS (SELECT * FROM f WHERE fu(t.x))",
            "(SELECT t.x FROM f) = 1",
            "CASE WHEN id > 0 THEN (SELECT a FROM f WHERE a = t.x) END = 1"
        }) {
            checkFilter(filter, queries);
            checkFilter(filter, counts);
        }
    }

    /** the condition may read the table itself */
    public void testCorrelatedChanges() throws Exception {

        String[] filters = {
            "EXISTS (SELECT * FROM f WHERE a = t.x)",
            "x = (SELECT MIN(z.x) FROM t z WHERE z.y = t.y) AND x < 3",
            "1 = (SELECT z.x FROM t z WHERE z.id = t.id)",
            "x IN (SELECT a FROM f) AND EXISTS (SELECT * FROM f WHERE a = x)"
        };

        for (String filter : filters) {
            createTable(filter);
            st.execute("GRANT INSERT, UPDATE, DELETE ON t TO r");

            for (int i = 0; i < 2; i++) {
                assertEquals(filter, "[[2, 1, 1], [7, 1, 1]]",
                             query(user, "SELECT * FROM t").toString());
                assertEquals(filter, 2,
                             user.executeUpdate("UPDATE t SET y = 1"));
                assertEquals(filter, 0, user.executeUpdate(
                    "UPDATE t SET y = 0 WHERE id = 1 OR x > 1"));
                assertEquals(filter, 1,
                             user.executeUpdate("DELETE FROM t WHERE id > 2"));
                assertEquals(filter, "[[1], [2], [5], [6], [9]]", query(st,
                    "SELECT id FROM t ORDER BY id").toString());
                st.execute("INSERT INTO t VALUES (7, 1, 1)");

                // the condition is in the script of the database
                if (i == 0) {
                    String script = query(st, "SCRIPT").toString();

                    assertTrue(script, script.contains("FILTER"));
                }
            }

            st.execute("DROP TABLE t");
        }

        // new rows are checked with the values that they have
        createTable("EXISTS (SELECT * FROM f WHERE a = t.x)");
        st.execute("GRANT INSERT, UPDATE ON t TO r");
        assertEquals(1, user.executeUpdate("INSERT INTO t VALUES (20, 1, 7)"));
        assertEquals(1, user.executeUpdate(
            "UPDATE t SET x = 1, y = 8 WHERE id = 20"));

        for (String sql : new String[] {
            "INSERT INTO t VALUES (21, 2, 7)",
            "INSERT INTO t VALUES (22, 1, 7), (23, NULL, 7)",
            "UPDATE t SET x = 2 WHERE id = 20", "UPDATE t SET x = id",
            "UPDATE t SET x = NULL"
        }) {
            try {
                user.executeUpdate(sql);
                fail(sql);
            } catch (SQLException e) {
                assertEquals(sql + e, "44000", e.getSQLState());
            }
        }

        assertEquals("[[2, 1, 1], [20, 1, 8], [7, 1, 1]]",
                     query(user, "SELECT * FROM t").toString());
        st.execute("DROP TABLE t");
    }

    /** the reason why a condition is refused */
    public void testInvalidFilter() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, y INT)");

        for (String[] test : new String[][] {
            { "MAX(x) = 1", "42574", "MAX(" },
            { "x = MAX(x)", "42574", "MAX(" },
            { "COUNT(*) > 1", "42574", "COUNT(" },
            { "id > 0 AND EVERY(x = 1)", "42574", "EVERY(" },
            { "x = (SELECT MAX(t.x) FROM f)", "42574", "MAX(" },
            { "zz = 1", "42501", "ZZ" }, { "f.x = 1", "42501", "F.X" },
            { "x IN (SELECT zz FROM f)", "42501", "ZZ" },
            { "x IN (SELECT a FROM f) AND x IN (SELECT q.y FROM f)", "42501",
              "Q.Y" },
            { "x IN (SELECT a FROM nof)", "42501", "NOF" },
            { "x = ?", "42575", "" }, { "x", "42568", "" }
        }) {
            try {
                st.execute("GRANT SELECT ON t FILTER (WHERE " + test[0]
                           + ") TO r");
                fail(test[0]);
            } catch (SQLException e) {
                assertEquals(test[0] + e, test[1], e.getSQLState());

                String message = e.getMessage();
                int    index   = message.indexOf(" in statement");

                assertTrue(test[0] + e, (index == -1
                                         ? message
                                         : message.substring(0, index))
                                         .contains(test[2]));
            }
        }

        // nothing was granted
        try {
            query(user, "SELECT * FROM t");
            fail();
        } catch (SQLException e) {
            assertEquals("42501", e.getSQLState());
        }
    }

    /** the filter uses the current tables, not those of the time of GRANT */
    public void testChangedTables() throws Exception {

        String rows   = "[[2, 1], [7, 1]]";
        String select = "SELECT id, x FROM t";

        createTable("x IN (SELECT a FROM f) AND t.x > 0");

        PreparedStatement ps = userConnection.prepareStatement(select);

        assertEquals(rows, query(user, select).toString());
        assertEquals(rows, rows(ps.executeQuery()).toString());

        String[] changes = {
            "ALTER TABLE f ADD COLUMN c INT",
            "ALTER TABLE f ADD COLUMN d INT DEFAULT 5 BEFORE a",
            "ALTER TABLE f ALTER COLUMN a SET DATA TYPE BIGINT",
            "CREATE INDEX fa ON f(a)",
            "ALTER TABLE f DROP COLUMN d",
            "ALTER TABLE t ADD COLUMN c INT DEFAULT 1 BEFORE x",
            "CREATE INDEX tx ON t(x)",
            "ALTER TABLE t ALTER COLUMN x SET DATA TYPE BIGINT",
            "ALTER TABLE t DROP COLUMN c",
            "ALTER TABLE t ADD CONSTRAINT p CHECK (x < 100)",
            "SET TABLE f TYPE CACHED"
        };

        for (String change : changes) {
            st.execute(change);
            assertEquals(change, rows, query(user, select).toString());
            assertEquals(change, rows, rows(ps.executeQuery()).toString());

            // the filter reads the rows that the table has now
            st.execute("INSERT INTO f(a) VALUES (5)");
            assertEquals(change, "[[1, 5], [2, 1], [7, 1]]",
                         query(user, select).toString());
            assertEquals(change, "[[1, 5], [2, 1], [7, 1]]",
                         rows(ps.executeQuery()).toString());
            st.execute("DELETE FROM f WHERE a = 5");
            assertEquals(change, rows, query(user, select).toString());
        }

        // a filter that is no longer valid accepts nothing
        String[][] invalid = {
            { "ALTER TABLE f RENAME TO f2", "ALTER TABLE f2 RENAME TO f" },
            { "ALTER TABLE f ALTER COLUMN a RENAME TO e",
              "ALTER TABLE f ALTER COLUMN e RENAME TO a" },
            { "ALTER TABLE t ALTER COLUMN x RENAME TO e",
              "ALTER TABLE t ALTER COLUMN e RENAME TO x" },
            { "ALTER TABLE t RENAME TO t2", "ALTER TABLE t2 RENAME TO t" },
            { "DROP TABLE f", "CREATE TABLE f(a INT)" }
        };

        for (String[] change : invalid) {
            st.execute(change[0]);

            for (String table : new String[]{ "t", "t2" }) {
                try {
                    query(user, "SELECT * FROM " + table);
                    fail(change[0]);
                } catch (SQLException e) {
                    assertEquals(change[0] + e, "42501", e.getSQLState());
                }
            }

            st.execute(change[1]);
            query(user, select);
        }

        assertEquals("[]", query(user, select).toString());
        st.execute("INSERT INTO f VALUES (1)");
        assertEquals(rows, query(user, select).toString());
    }

    /** the change of an object that a filter uses, and how to undo it */
    private static final String[][] changes = {
        { "", "", "" },
        { "DROP TABLE f", "CREATE TABLE f(a INT)", "t0" },
        { "ALTER TABLE f RENAME TO e", "ALTER TABLE e RENAME TO f", "t0" },
        { "ALTER TABLE f ALTER COLUMN a RENAME TO b",
          "ALTER TABLE f ALTER COLUMN b RENAME TO a", "t0" },
        { "DROP FUNCTION fu CASCADE",
          "CREATE FUNCTION fu(i INT) RETURNS BOOLEAN RETURN i = 1", "t1" },
        { "DROP SEQUENCE sq", "CREATE SEQUENCE sq START WITH 5", "t2" },
        { "ALTER SCHEMA s RENAME TO s2", "ALTER SCHEMA s2 RENAME TO s", "t3" },
        { "DROP SCHEMA s CASCADE",
          "CREATE SCHEMA s CREATE TABLE s.g(a INT)", "t3" },
        { "DROP VIEW v", "CREATE VIEW v AS SELECT 1 AS a FROM (VALUES (0))",
          "t4" },
        { "ALTER TABLE t5 ALTER COLUMN x RENAME TO e",
          "ALTER TABLE t5 ALTER COLUMN e RENAME TO x", "t5" }
    };

    /** the filter of ALL is valid for each right, and for no other user */
    public void testAll() throws Exception {

        String all = "[[1, 5, 1], [2, 1, 1], [5, 2, 1], [6, null, 3],"
                     + " [7, 1, 1], [9, 9, 9]]";

        st.execute("CREATE USER owner PASSWORD 'o'");
        st.execute("CREATE SCHEMA own AUTHORIZATION owner");

        for (String sql : new String[]{ "ALL", "ALL PRIVILEGES" }) {
            createTable("FALSE");
            st.execute("REVOKE SELECT ON t FROM r RESTRICT");
            st.execute("CREATE TABLE own.t AS (SELECT * FROM t) WITH DATA");
            st.execute("GRANT " + sql + " ON t FILTER (WHERE x = 1) TO r");

            for (int i = 0; i < 2; i++) {
                assertEquals("[[2, 1, 1], [7, 1, 1]]",
                             query(user, "SELECT * FROM t").toString());

                // the owner of another schema and the administrator
                try (Connection c = DriverManager.getConnection(url, "OWNER",
                                                                "o");
                        Statement s = c.createStatement()) {
                    assertEquals(all, query(s, "SELECT * FROM own.t").toString());
                    assertEquals(4, s.executeUpdate(
                        "UPDATE own.t SET y = 1 WHERE y = 1 AND x < 9"));
                }

                assertEquals(all, query(st, "SELECT * FROM t").toString());

                // the rights as they are written to the script
                List<String> script = query(st, "SCRIPT");

                st.execute("REVOKE ALL ON t FROM r RESTRICT");

                for (String row : script) {
                    if (row.contains("PUBLIC.T TO R")) {
                        st.execute(row.substring(1, row.length() - 1));
                    }
                }
            }

            userConnection.setAutoCommit(false);
            assertEquals(2, user.executeUpdate("UPDATE t SET y = 2"));
            assertEquals(0, user.executeUpdate("DELETE FROM t WHERE id = 1"));
            assertEquals(2, user.executeUpdate("DELETE FROM t"));
            assertEquals(1, user.executeUpdate(
                "INSERT INTO t VALUES (10, 1, 0)"));

            try {
                user.execute("INSERT INTO t VALUES (11, 2, 0)");
                fail();
            } catch (SQLException e) {
                assertEquals("44000", e.getSQLState());
            }

            userConnection.rollback();
            userConnection.setAutoCommit(true);
            st.execute("DROP TABLE t");
            st.execute("DROP TABLE own.t");
        }

        try {
            user.executeQuery("SELECT * FROM own.t");
            fail();
        } catch (SQLException e) {
            assertEquals("42501", e.getSQLState());
        }
    }

    /**
     * The rights that are granted several times, to several roles, or with
     * different filters for some columns. For each column that a statement
     * uses, one of the filters of the rights to the column must be true.
     */
    public void testSeveralGrants() throws Exception {

        // null is a right without a filter
        String[] filters = {
            null, "x = 1", "y = 1", "x > 1 AND t.y < 9",
            "id IN (SELECT a FROM f)", "x IS NULL OR id = 9"
        };
        String[]           columns = { "id", "x", "y" };
        String[]           roles   = { "r", "r2", "PUBLIC" };
        List<Set<Integer>> visible = new ArrayList<>();
        Random             random  = new Random(1765);

        // the indexes of the filters for each role and column
        List<List<Set<Integer>>> rights = new ArrayList<>();

        createTable("FALSE");
        st.execute("REVOKE SELECT ON t FROM r RESTRICT");
        st.execute("CREATE ROLE r2");
        st.execute("GRANT r2 TO u");
        st.execute("INSERT INTO f VALUES (6), (NULL)");

        for (String filter : filters) {
            visible.add(ids(st, "SELECT id FROM t"
                            + (filter == null ? "" : " WHERE " + filter)));
        }

        for (int i = 0; i < roles.length; i++) {
            rights.add(new ArrayList<>());

            for (int j = 0; j < columns.length; j++) {
                rights.get(i).add(new TreeSet<>());
            }
        }

        StringBuilder log = new StringBuilder();

        for (int i = 0; i < 600; i++) {
            int           role   = random.nextInt(4) % 3;
            boolean       revoke = random.nextInt(3) == 0;
            StringBuilder sql    = new StringBuilder(revoke ? "REVOKE "
                                                            : "GRANT ");

            for (int j = random.nextInt(2); j >= 0; j--) {
                int set    = 1 + random.nextInt(7);
                int filter = random.nextInt(filters.length);

                sql.append("SELECT");

                for (int k = 0; k < columns.length; k++) {
                    if ((set & 1 << k) != 0) {
                        Set<Integer> right = rights.get(role).get(k);

                        if (revoke) {
                            right.clear();
                        } else {
                            right.add(filter);
                        }

                        sql.append((set & (1 << k) - 1) == 0 ? "(" : ", ")
                           .append(columns[k]);
                    }
                }

                sql.append(")");

                // all the columns
                if (set == 7) {
                    sql.setLength(sql.lastIndexOf("("));
                }

                if (!revoke && filters[filter] != null) {
                    sql.append(" FILTER (WHERE " + filters[filter] + ")");
                }

                sql.append(j == 0 ? "" : ", ");
            }

            sql.append(" ON t ")
               .append(revoke ? "FROM " : "TO ")
               .append(roles[role])
               .append(revoke ? " RESTRICT" : "");
            st.execute(sql.toString());
            log.append(sql).append('\n');

            // the rights as they are written to the script
            if (i % 5 == 0) {
                List<String> script = query(st, "SCRIPT");

                for (String name : roles) {
                    st.execute("REVOKE ALL ON t FROM " + name + " RESTRICT");
                }

                for (String row : script) {
                    if (row.contains("ON TABLE PUBLIC.T TO ")) {
                        st.execute(row.substring(1, row.length() - 1));
                    }
                }
            }

            for (int set = 0; set < 8; set++) {
                checkRights(log, columns, set, rights, visible);
            }
        }
    }

    private void checkRights(StringBuilder log, String[] columns, int set,
                             List<List<Set<Integer>>> rights,
                             List<Set<Integer>> visible) throws SQLException {

        Set<Integer>  expected = new TreeSet<>(visible.get(0));
        Set<Integer>  any      = new TreeSet<>();
        StringBuilder sql      = new StringBuilder("SELECT 0");
        boolean       refused  = false;

        for (int k = 0; k < columns.length; k++) {
            Set<Integer> ids = new TreeSet<>();
            boolean      has = false;

            for (List<Set<Integer>> right : rights) {
                for (int filter : right.get(k)) {
                    ids.addAll(visible.get(filter));

                    has = true;
                }
            }

            any.addAll(ids);

            if ((set & 1 << k) != 0) {
                refused |= !has;

                expected.retainAll(ids);
                sql.append(", ").append(columns[k]);
            }
        }

        try {
            if (set == 0) {
                assertEquals(log.toString(), "[[" + any.size() + "]]",
                             any.isEmpty() ? "[[0]]"
                                           : query(user,
                                                   "SELECT COUNT(*) FROM t")
                                                 .toString());

                return;
            }

            List<String> rows = rows(user.executeQuery(sql + " FROM t"));

            assertFalse(log + sql.toString(), refused);

            StringBuilder ids = new StringBuilder("-1");

            for (Integer id : expected) {
                ids.append(", ").append(id);
            }

            assertEquals(log + sql.toString(),
                         query(st, sql + " FROM t WHERE id IN (" + ids + ")"),
                         rows);
        } catch (SQLException e) {
            assertEquals(log + sql.toString() + e, "42501", e.getSQLState());
            assertTrue(log + sql.toString(), refused);
        }
    }

    /** a grantee can grant only the rights to the rows of the filter */
    public void testGrantOption() throws Exception {

        createTable("FALSE");
        st.execute("REVOKE SELECT ON t FROM r RESTRICT");
        st.execute("CREATE ROLE r2");
        st.execute("CREATE USER w PASSWORD 'w'");
        st.execute("GRANT SELECT, DELETE ON t FILTER (WHERE x = 1) TO r"
                   + " WITH GRANT OPTION");
        st.execute("GRANT INSERT(id, x), SELECT(id) ON t TO r"
                   + " WITH GRANT OPTION");

        try (Connection c = DriverManager.getConnection(url, "W", "w");
                Statement w = c.createStatement()) {
            String[][] grants = {

                // the rights, then the rows that w can see and the ids
                { "SELECT ON t TO w", null, null },
                { "SELECT ON t TO PUBLIC", null, null },
                { "SELECT ON t TO r2", null, null },
                { "SELECT(x) ON t TO r2", null, null },
                { "SELECT(id, x) ON t TO r2", null, null },
                { "SELECT(id), DELETE ON t TO r2", null, null },
                { "SELECT ON t FILTER (WHERE x = 1 OR TRUE) TO r2", null, null },
                { "SELECT ON t FILTER (WHERE x = 2) TO r2", null, null },
                { "UPDATE ON t FILTER (WHERE x = 1) TO r2", null, null },
                { "SELECT(id) ON t TO w", null, "[1, 2, 5, 6, 7, 9]" },
                { "SELECT(id), INSERT(x) ON t TO w", null,
                  "[1, 2, 5, 6, 7, 9]" },
                { "SELECT(id) FILTER (WHERE x = 2) ON t TO r2", null, "[5]" },
                { "SELECT ON t FILTER (WHERE x = 1) TO r2",
                  "[[2, 1, 1], [7, 1, 1]]", "[2, 7]" },
                { "SELECT(x, y, id) ON t FILTER (WHERE x = 1) TO PUBLIC",
                  "[[2, 1, 1], [7, 1, 1]]", "[2, 7]" },
                { "ALL ON t TO w", null, null }
            };

            st.execute("GRANT r2 TO w");

            for (String[] grant : grants) {
                user.execute("GRANT " + grant[0]);
                assertEquals(grant[0], grant[2] == null,
                             user.getWarnings() != null
                             || userConnection.getWarnings() != null);
                userConnection.clearWarnings();

                for (int i = 1; i < 3; i++) {
                    String sql = i == 1 ? "SELECT * FROM t"
                                        : "SELECT id FROM t";

                    try {
                        assertEquals(grant[0], grant[i],
                                     i == 1 ? query(w, sql).toString()
                                            : ids(w, sql).toString());
                    } catch (SQLException e) {
                        assertNull(grant[0] + ": " + e, grant[i]);
                        assertEquals("42501", e.getSQLState());
                    }
                }

                for (String name : new String[]{ "w", "r2", "PUBLIC" }) {
                    st.execute("REVOKE ALL ON t FROM " + name + " RESTRICT");
                }
            }
        }
    }

    private static Set<Integer> ids(Statement s,
                                    String sql) throws SQLException {

        Set<Integer> set = new TreeSet<>();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                set.add(rs.getInt(1));
            }
        }

        return set;
    }

    /** a database with a filter that is no longer valid can be opened */
    public void testOpen() throws Exception {

        File dir = Files.createTempDirectory("rowfilter").toFile();

        try {
            for (String end : new String[] {
                "SHUTDOWN", "SHUTDOWN SCRIPT", "SHUTDOWN IMMEDIATELY"
            }) {
                String base = "jdbc:hsqldb:file:" + dir + "/" + end + "/db";

                createDatabase(base);

                for (String[] change : changes) {
                    checkOpen(base, end, change);
                }

                try (Connection c = DriverManager.getConnection(base, "SA",
                                                                "")) {
                    c.createStatement().execute("SHUTDOWN IMMEDIATELY");
                }
            }
        } finally {
            delete(dir);
        }
    }

    private static final String[] filters = {
        "t0.x IN (SELECT a FROM f)", "fu(x)",
        "x < 5 AND x < NEXT VALUE FOR sq",
        "NOT EXISTS (SELECT * FROM s.g WHERE a = 7) AND x = 1",
        "x = (SELECT MAX(a) FROM v)", "x = 1",
        "'a)(' || x || 'b''\"' IN ('(', ')a', 'a)(1b''\"') -- )\n",
        "\"N m\" = 1 AND CAST(x AS CHAR(1)) = '1'"
    };

    private void createDatabase(String base) throws SQLException {

        try (Connection c = DriverManager.getConnection(base, "SA", "");
                Statement s = c.createStatement()) {
            s.execute("CREATE TABLE f(a INT)");
            s.execute("INSERT INTO f VALUES (1)");
            s.execute("CREATE ROLE r");
            s.execute("CREATE USER u PASSWORD 'u'");
            s.execute("GRANT r TO u");

            // creates the function, the sequence, the schema and the view
            for (int i = 4; i < 9; i += i == 5 ? 2 : 1) {
                s.execute(changes[i][1]);
            }

            for (int i = 0; i < filters.length; i++) {
                s.execute("CREATE TABLE t" + i
                          + "(id INT PRIMARY KEY, x INT, \"N m\" INT)");
                s.execute("INSERT INTO t" + i + " VALUES (1, 9, 9), (2, 1, 1)");
                s.execute("GRANT SELECT ON t" + i + " FILTER (WHERE "
                          + filters[i] + ") TO r");
            }
        }
    }

    private void checkOpen(String base, String end,
                           String[] change) throws SQLException {

        String message = change[0] + ", " + end;

        try (Connection c = DriverManager.getConnection(base, "SA", "");
                Statement s = c.createStatement()) {
            if (!change[0].isEmpty()) {
                s.execute(change[0]);
            }

            checkTables(base, message, change[2]);
            s.execute(end);
        }

        try (Connection c = DriverManager.getConnection(base, "SA", "");
                Statement s = c.createStatement()) {
            checkTables(base, message, change[2]);

            if (!change[1].isEmpty()) {
                s.execute(change[1]);
            }

            if (change[0].equals("DROP TABLE f")) {
                s.execute("INSERT INTO f VALUES (1)");
            }

            checkTables(base, message, "");
        } catch (SQLException e) {
            throw new SQLException(message + ": " + e.getMessage(), e);
        }
    }

    private void checkTables(String base, String message,
                             String invalid) throws SQLException {

        try (Connection c = DriverManager.getConnection(base, "U", "u");
                Statement s = c.createStatement()) {
            for (int i = 0; i < filters.length; i++) {
                String rows;

                try {
                    rows = query(s, "SELECT id FROM t" + i).toString();
                } catch (SQLException e) {
                    rows = e.getSQLState();
                }

                assertEquals(message + ", " + filters[i],
                             invalid.equals("t" + i) ? "42501" : "[[2]]",
                             rows);
            }
        }
    }

    private static void delete(File file) {

        File[] files = file.listFiles();

        if (files != null) {
            for (File f : files) {
                delete(f);
            }
        }

        file.delete();
    }

    /** the tables of the filter are locked as those of the statement */
    public void testLocks() throws Exception {

        createTable("x IN (SELECT a FROM f)");
        st.execute("CREATE TABLE t2(id INT PRIMARY KEY, x INT, y INT)");
        st.execute("INSERT INTO t2 VALUES (1, 1, 1)");
        st.execute("GRANT SELECT, UPDATE FILTER (WHERE x IN (SELECT a FROM f))"
                   + " ON t2 TO r");

        Connection other = DriverManager.getConnection(url, "SA", "");

        other.setAutoCommit(false);

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try (Statement change = other.createStatement();
                Statement update = userConnection.createStatement(
                    ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE)) {
            change.execute("DELETE FROM f");

            Future<List<String>> rows = executor.submit(
                () -> query(user, "SELECT id FROM t"));

            waitForLock(other);
            assertEquals("[[2], [7]]", rows.get().toString());

            ResultSet rs = update.executeQuery("SELECT * FROM t2");

            rs.next();
            change.execute("DELETE FROM f");

            Future<Void> updated = executor.submit(() -> {
                rs.updateInt("Y", 50);
                rs.updateRow();

                return null;
            });

            waitForLock(other);
            updated.get();
            assertEquals("[[50]]", query(st, "SELECT y FROM t2").toString());
            rs.close();
        } finally {
            other.close();
            executor.shutdownNow();
        }
    }

    /** the user has to wait for the other session, which then rolls back */
    private void waitForLock(Connection other) throws Exception {

        for (int i = 0; i < 500; i++) {
            if (!query(st, "SELECT 1 FROM INFORMATION_SCHEMA.SYSTEM_SESSIONS"
                       + " WHERE LATCH_COUNT > 0").isEmpty()) {
                other.rollback();

                return;
            }

            Thread.sleep(10);
        }

        other.rollback();
        fail("the statement does not wait");
    }

    private void createTable(String filter) throws SQLException {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, y INT)");
        st.execute("INSERT INTO t VALUES (1, 5, 1), (2, 1, 1), (5, 2, 1),"
                   + " (6, NULL, 3), (7, 1, 1), (9, 9, 9)");
        st.execute("GRANT SELECT ON t FILTER (WHERE " + filter + ") TO r");
    }

    private int tables;

    private void checkFilter(String filter,
                             String[] sqls) throws SQLException {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            String name = "t" + tables++;

            st.execute("CREATE " + type + " TABLE " + name
                       + "(id INT PRIMARY KEY, x INT, y INT)");
            st.execute("CREATE INDEX i" + name + " ON " + name + "(x)");
            st.execute("INSERT INTO " + name + " VALUES (1, 5, 1), (2, 1, 1),"
                       + " (5, 2, 1), (6, NULL, 3), (7, 1, 1), (9, 9, 9)");
            st.execute("GRANT SELECT ON " + name + " FILTER (WHERE "
                       + filter.replace("t.", name + ".") + ") TO r");
            assertEquals("[[2, 1, 1], [7, 1, 1]]",
                         query(user, "SELECT * FROM " + name).toString());

            for (String reference : references) {
                checkQueries(name, reference, sqls);
            }
        }
    }

    private void checkQueries(String name, String reference,
                              String[] sqls) throws SQLException {

        String   alias = reference.isEmpty() ? name : "q";
        int      list  = reference.indexOf('(');
        String[] names = (list == -1 ? "id, x, y"
                                     : reference.substring(list + 1,
                                         reference.length() - 1)).split(", ");
        String filtered = "(SELECT * FROM " + name + " WHERE id IN (2, 7)) "
                          + alias
                          + (list == -1 ? "" : reference.substring(list));

        for (String sql : sqls) {
            sql = sql.replace("q.", alias + ".").replaceAll("\\bA\\b", names[0])
                     .replaceAll("\\bB\\b", names[1])
                     .replaceAll("\\bC\\b", names[2]);

            String userSql = sql.replace("#", name + reference);

            assertEquals(userSql,
                         query(st, sql.replace("#", filtered)).toString(),
                         query(user, userSql).toString());
        }
    }

    private static List<String> query(Statement st,
                                      String sql) throws SQLException {

        try {
            return rows(st.executeQuery(sql));
        } catch (SQLException e) {
            throw new SQLException(sql + ": " + e.getMessage(),
                                   e.getSQLState(), e);
        }
    }

    private static List<String> rows(ResultSet result) throws SQLException {

        List<String> rows = new ArrayList<>();

        try (ResultSet rs = result) {
            Object[] row = new Object[rs.getMetaData().getColumnCount()];

            while (rs.next()) {
                for (int i = 0; i < row.length; i++) {
                    row[i] = rs.getObject(i + 1);

                    if (row[i] instanceof java.sql.Array) {
                        row[i] = Arrays.toString(
                            (Object[]) ((java.sql.Array) row[i]).getArray());
                    }
                }

                rows.add(Arrays.toString(row));
            }
        }

        Collections.sort(rows);

        return rows;
    }
}
