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

import java.nio.file.Files;
import java.nio.file.Path;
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
 * The predicates with PERIOD have the same result as the comparisons of the
 * ends of the periods, in all places where a condition is used.
 */
@ForSubject(ExpressionPeriodOp.class)
public class PeriodPredicateTest extends TestCase {

    /** the predicate and the same condition for valid periods */
    private static final String[][] PREDICATES = {
        { "PERIOD (a, b) CONTAINS x", "a <= x AND x < b" },
        { "PERIOD (a, b) CONTAINS x + 1 DAY", "a <= x + 1 DAY AND b > x + 1 DAY"
        },
        { "PERIOD (a, b) CONTAINS PERIOD (x, y)", "a <= x AND y <= b" },
        { "PERIOD (a, b) CONTAINS DATE '2020-01-05'",
          "a <= DATE '2020-01-05' AND b > DATE '2020-01-05'" },
        { "PERIOD (a, b) EQUALS PERIOD (x, y)", "a = x AND b = y" },
        { "PERIOD (a, b) OVERLAPS PERIOD (x, y)", "a < y AND b > x" },
        { "PERIOD (a, b) PRECEDES PERIOD (x, y)", "b <= x" },
        { "PERIOD (a, b) SUCCEEDS PERIOD (x, y)", "a >= y" },
        { "PERIOD (a, b) IMMEDIATELY PRECEDES PERIOD (x, y)", "b = x" },
        { "PERIOD (a, b) IMMEDIATELY SUCCEEDS PERIOD (x, y)", "a = y" },
        { "NOT PERIOD (a, b) OVERLAPS PERIOD (x, y)", "NOT (a < y AND b > x)" },
        { "id > 3 OR PERIOD (a, b) CONTAINS x", "id > 3 OR (a <= x AND x < b)"
        },
        { "PERIOD (a, b + 1 DAY) CONTAINS PERIOD (x, x + 5 DAY)",
          "a <= x AND b >= x + 4 DAY" }
    };

    //
    private Path       path;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        path = Files.createTempDirectory("periodpredicate");

        connect();
        s.execute("CREATE TABLE t(id INT PRIMARY KEY, a DATE, b DATE, x DATE,"
                  + " y DATE, r INT DEFAULT 0)");

        // all orders of two periods with the limits 1, 5, 9 and 13
        int id = 0;

        for (int a = 1; a < 13; a += 4) {
            for (int b = a + 4; b < 14; b += 4) {
                for (int x = 1; x < 13; x += 4) {
                    for (int y = x + 4; y < 14; y += 4) {
                        s.execute("INSERT INTO t VALUES (" + ++id + ", DATE"
                                  + " '2020-01-01' + " + (a - 1) + " DAY, DATE"
                                  + " '2020-01-01' + " + (b - 1) + " DAY, DATE"
                                  + " '2020-01-01' + " + (x - 1) + " DAY, DATE"
                                  + " '2020-01-01' + " + (y - 1)
                                  + " DAY, 0)");
                    }
                }
            }
        }

        assertEquals(36, id);
        s.execute("INSERT INTO t (id, x, y) SELECT id + 100, x, y FROM t WHERE"
                  + " id < 4");
        s.execute("CREATE TABLE o AS (SELECT * FROM t) WITH DATA");
    }

    protected void tearDown() throws Exception {

        s.execute("SHUTDOWN");
        FileUtil.deleteOrRenameDatabaseFiles(path + "/db");
        Files.deleteIfExists(path);
    }

    private void connect() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:" + path + "/db",
                                        "SA", "");
        s = c.createStatement();
    }

    private void reopen() throws SQLException {
        s.execute("SHUTDOWN");
        connect();
    }

    private String get(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        } catch (SQLException e) {
            throw new SQLException(sql + ' ' + e, e);
        }

        return sb.toString();
    }

    private void refused(String state, String sql) {

        try {
            s.execute(sql);
        } catch (SQLException e) {
            assertEquals(sql + e, state, e.getSQLState());

            return;
        }

        fail(sql);
    }

    public void testQueries() throws SQLException {

        String[] queries = {
            "SELECT id FROM t WHERE @ ORDER BY id",
            "SELECT id FROM t WHERE (@) AND id > 5 ORDER BY id",
            "SELECT id FROM t WHERE CASE WHEN @ THEN TRUE END ORDER BY id",
            "SELECT CASE WHEN @ THEN 1 WHEN NOT (@) THEN 2 END FROM t ORDER BY"
            + " id",
            "SELECT (@) FROM t ORDER BY id",
            "SELECT id FROM t ORDER BY CASE WHEN @ THEN 1 ELSE 2 END, id",
            "SELECT COUNT(*) FILTER (WHERE @) FROM t",
            "SELECT COUNT(CASE WHEN @ THEN 1 END) FROM t",
            "SELECT id FROM t GROUP BY id HAVING @ ORDER BY id",
            "SELECT id FROM (SELECT id FROM t WHERE @) q ORDER BY id",
            "SELECT id FROM t q WHERE EXISTS (SELECT 1 FROM t WHERE t.id = q.id"
            + " AND (@)) ORDER BY id",
            "SELECT COUNT(*) FROM (SELECT id, a, b FROM t) JOIN (SELECT x, y"
            + " FROM t) ON @",
            "SELECT COUNT(*) FROM (SELECT id, a, b FROM t) JOIN (SELECT id AS"
            + " i, x, y FROM t) ON id = i AND (@)",
            "SELECT i FROM (SELECT id, a, b FROM t) LEFT JOIN (SELECT id AS i,"
            + " x, y FROM t) ON id = i AND (@) ORDER BY id",
            "SELECT i FROM (SELECT id, a, b FROM t) FULL JOIN (SELECT id AS i,"
            + " x, y FROM t) ON id = i AND (@) ORDER BY id, i",
            "SELECT id FROM t WHERE @ UNION SELECT id FROM t WHERE id < 3 AND"
            + " (@) ORDER BY id"
        };

        for (String[] predicate : PREDICATES) {
            assertTrue(get("SELECT id FROM t WHERE " + predicate[1]).length()
                       > 5);

            for (String query : queries) {
                assertEquals(query + predicate[0],
                             get(query.replace("@", predicate[1])),
                             get(query.replace("@", predicate[0])));
            }
        }
    }

    public void testChanges() throws SQLException {

        String[] changes = {
            "UPDATE t SET r = 1 WHERE @", "DELETE FROM t WHERE @",
            "UPDATE t SET r = CASE WHEN @ THEN 1 ELSE 2 END",
            "INSERT INTO t (id, r) SELECT id + 1000, 5 FROM t WHERE @",
            "MERGE INTO t USING (VALUES (1)) v(n) ON @ WHEN MATCHED THEN UPDATE"
            + " SET r = n",
            "MERGE INTO t USING (VALUES (1), (2)) v(n) ON id = n AND (@) WHEN"
            + " MATCHED THEN UPDATE SET r = n WHEN NOT MATCHED THEN INSERT"
            + " (id, r) VALUES (n + 1000, n)",
            "MERGE INTO t USING (VALUES (1)) v(n) ON TRUE WHEN MATCHED AND @"
            + " THEN DELETE WHEN MATCHED AND NOT (@) THEN UPDATE SET r = 7",
            "MERGE INTO t USING (SELECT id AS i, a, b FROM o) ON id = i AND"
            + " o.r IS NULL WHEN MATCHED THEN UPDATE SET r = 8",
            "MERGE INTO (SELECT id, r FROM t) USING (SELECT id AS i, a, b, x, y"
            + " FROM o) ON id = i AND @ WHEN MATCHED THEN UPDATE SET r = 8"
        };

        c.setAutoCommit(false);

        for (String[] predicate : PREDICATES) {
            for (String change : changes) {
                String[] result = new String[2];

                for (int i = 0; i < 2; i++) {
                    String sql = change.replace("@", predicate[i]);

                    try {
                        result[i] = s.executeUpdate(sql) + ": "
                                    + get("SELECT id || '-' || r FROM t ORDER"
                                          + " BY id");
                    } catch (SQLException e) {
                        result[i] = e.getSQLState();
                    }

                    c.rollback();
                }

                assertEquals(change + predicate[0], result[1], result[0]);
                assertFalse(change + result[0], "S1000".equals(result[0]));
            }
        }
    }

    /** the definitions are stored and used again in the next session */
    public void testDefinitions() throws SQLException {

        String        columns  = "id INT, a DATE, b DATE, x DATE, y DATE";
        StringBuilder expected = new StringBuilder();

        for (int i = 0; i < PREDICATES.length; i++) {
            String p = PREDICATES[i][0];

            s.execute("CREATE TABLE c" + i + "(" + columns + ", CHECK (" + p
                      + "))");
            s.execute("CREATE TABLE d" + i + "(" + columns + ", CONSTRAINT k"
                      + i + " CHECK (a IS NOT NULL AND (" + p + ")))");
            s.execute("CREATE TABLE g" + i + "(" + columns
                      + ", g BOOLEAN GENERATED ALWAYS AS (" + p + "))");
            s.execute("CREATE TABLE w" + i + "(" + columns + ", r INT)");
            s.execute("CREATE TRIGGER w" + i + " BEFORE INSERT ON w" + i
                      + " REFERENCING NEW AS n FOR EACH ROW WHEN ("
                      + p.replaceAll("\\b(id|a|b|x|y)\\b", "n.$1")
                      + ") SET n.r = 1");
            s.execute("CREATE TABLE z" + i + "(" + columns + ", r INT)");
            s.execute("CREATE TRIGGER z" + i + " BEFORE INSERT ON z" + i
                      + " REFERENCING NEW ROW AS n FOR EACH ROW BEGIN ATOMIC"
                      + " IF " + p.replaceAll("\\b(id|a|b|x|y)\\b", "n.$1")
                      + " THEN SET n.r = 1; END IF; END");
            s.execute("CREATE VIEW v" + i + " AS SELECT id FROM t WHERE " + p);
            s.execute("CREATE FUNCTION f" + i + "(" + columns
                      + ") RETURNS BOOLEAN RETURN " + p);
            expected.append(get("SELECT id FROM t WHERE id < 100 AND ("
                                + PREDICATES[i][1] + ") ORDER BY id"))
                    .append('\n');
        }

        for (int k = 0; k < 3; k++) {
            StringBuilder[] results = new StringBuilder[7];

            for (int j = 0; j < results.length; j++) {
                results[j] = new StringBuilder();
            }

            for (int i = 0; i < PREDICATES.length; i++) {
                String table = "cdgwz";

                for (int j = 0; j < table.length(); j++) {
                    String name = table.substring(j, j + 1) + i;

                    s.execute("DELETE FROM " + name);

                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO " + name + "(id, a, b, x, y) (SELECT"
                            + " id, a, b, x, y FROM t WHERE id = ?)")) {
                        for (int id = 1; id < 104; id++) {
                            ps.setInt(1, id);

                            try {
                                ps.executeUpdate();
                            } catch (SQLException e) {
                                assertEquals("23513", e.getSQLState());
                            }
                        }
                    }

                    // UNKNOWN is allowed by a constraint
                    assertEquals(name, (j == 1 ? 0 : 3) + " ",
                                 get("SELECT COUNT(*) FROM " + name
                                     + " WHERE id > 100"));
                    results[j].append(get("SELECT id FROM " + name
                                          + " WHERE id < 100"
                                          + (j == 2 ? " AND g"
                                             : j > 2 ? " AND r = 1" : "")
                                          + " ORDER BY id"))
                              .append('\n');
                }

                results[5].append(get("SELECT id FROM v" + i
                                      + " WHERE id < 100 ORDER BY id"))
                          .append('\n');
                results[6].append(get("SELECT id FROM t WHERE f" + i
                                      + "(id, a, b, x, y) AND id < 100 ORDER BY"
                                      + " id"))
                          .append('\n');
            }

            for (int j = 0; j < results.length; j++) {
                assertEquals(k + " " + j, expected.toString(),
                             results[j].toString());
            }

            reopen();
        }

        assertEquals("PERIOD(PUBLIC.G5.A,PUBLIC.G5.B) OVERLAPS"
                     + " PERIOD(PUBLIC.G5.X,PUBLIC.G5.Y) ",
                     get("SELECT GENERATION_EXPRESSION FROM"
                         + " INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = 'G5'"
                         + " AND COLUMN_NAME = 'G'"));
    }

    /** the start of a period is before its end */
    public void testInvalidPeriod() throws SQLException {

        s.execute("CREATE TABLE c(a DATE, b DATE, x DATE, CHECK (PERIOD (a, b)"
                  + " CONTAINS x))");
        s.execute("CREATE TABLE g(a DATE, b DATE, x DATE, z BOOLEAN GENERATED"
                  + " ALWAYS AS (PERIOD (a, b) CONTAINS x))");

        for (int i = 0; i < 2; i++) {
            for (String b : new String[]{ "2020-01-01", "2019-01-01" }) {
                String values = "(DATE '2020-01-01', DATE '" + b
                                + "', DATE '2019-05-01')";

                refused("22020", "INSERT INTO c VALUES " + values);
                refused("22020", "INSERT INTO g (a, b, x) VALUES " + values);
            }

            refused("22020",
                    "SELECT id FROM t WHERE PERIOD (b, a) CONTAINS x");
            refused("22020", "MERGE INTO t USING (VALUES (1)) v(n) ON PERIOD"
                             + " (b, a) CONTAINS x WHEN MATCHED THEN DELETE");
            reopen();
        }

        // the period is not checked without a value
        s.execute("INSERT INTO c VALUES (DATE '2020-01-01', NULL, NULL)");
        s.execute("INSERT INTO g (a, x) VALUES (DATE '2020-01-01', NULL)");
        assertEquals("null ", get("SELECT z FROM g"));
    }

    public void testAlterTable() throws SQLException {

        s.execute("CREATE TABLE c(a DATE, b DATE, x DATE, y INT, CONSTRAINT k"
                  + " CHECK (PERIOD (a, b) CONTAINS x))");
        s.execute("CREATE TABLE g(a DATE, b DATE, x DATE, y INT, z BOOLEAN"
                  + " GENERATED ALWAYS AS (PERIOD (a, b) CONTAINS x))");

        for (String table : new String[]{ "c", "g" }) {
            for (String column : new String[]{ "a", "b", "x" }) {
                refused("42536", "ALTER TABLE " + table + " DROP COLUMN "
                                 + column);
            }

            s.execute("ALTER TABLE " + table + " DROP COLUMN y");
            s.execute("ALTER TABLE " + table + " ALTER COLUMN x RENAME TO \"q"
                      + " r\"");
            s.execute("ALTER TABLE " + table + " ALTER COLUMN a RENAME TO"
                      + " start");
        }

        s.execute("ALTER TABLE t ADD CHECK (a IS NULL OR PERIOD (a, b) OVERLAPS"
                  + " PERIOD (a, a + 1 DAY))");
        refused("23513", "ALTER TABLE t ADD CHECK (PERIOD (a, b) CONTAINS x)");
        reopen();
        refused("23513", "INSERT INTO c VALUES (DATE '2020-01-01', DATE"
                         + " '2020-01-05', DATE '2020-01-05')");
        s.execute("INSERT INTO g (start, b, \"q r\") VALUES (DATE '2020-01-01',"
                  + " DATE '2020-01-05', DATE '2020-01-04')");
        assertEquals("TRUE ", get("SELECT z FROM g"));
        s.execute("ALTER TABLE c DROP CONSTRAINT k");
        s.execute("ALTER TABLE c DROP COLUMN \"q r\"");
    }

    public void testSystemTime() throws SQLException {

        String now  = "CURRENT_TIMESTAMP + 1 DAY";
        String past = "TIMESTAMP '2000-01-01 00:00:00+00:00'";

        s.execute("CREATE TABLE v(id INT PRIMARY KEY, s TIMESTAMP(6) WITH TIME"
                  + " ZONE GENERATED ALWAYS AS ROW START, e TIMESTAMP(6) WITH"
                  + " TIME ZONE GENERATED ALWAYS AS ROW END, z TIMESTAMP(6)"
                  + " WITH TIME ZONE, PERIOD FOR SYSTEM_TIME(s, e), CHECK (z IS"
                  + " NULL OR SYSTEM_TIME CONTAINS z)) WITH SYSTEM VERSIONING");
        s.execute("INSERT INTO v (id) VALUES (1)");

        for (int i = 0; i < 2; i++) {
            String[] found = {
                "SYSTEM_TIME CONTAINS " + now, "v.SYSTEM_TIME CONTAINS " + now,
                "SYSTEM_TIME EQUALS SYSTEM_TIME",
                "SYSTEM_TIME CONTAINS SYSTEM_TIME",
                "SYSTEM_TIME CONTAINS v.SYSTEM_TIME",
                "PERIOD (" + past + ", " + now + ") OVERLAPS SYSTEM_TIME",
                "NOT PERIOD (" + past + ", " + now + ") CONTAINS SYSTEM_TIME",
                "PERIOD (" + past + ", " + past + " + 1 DAY) PRECEDES"
                + " SYSTEM_TIME", "SYSTEM_TIME SUCCEEDS PERIOD (" + past + ", "
                + past + " + 1 DAY)", "NOT SYSTEM_TIME CONTAINS " + past
            };

            for (String condition : found) {
                assertEquals(condition, "1 ",
                             get("SELECT id FROM v WHERE " + condition));
                assertEquals(condition, 1, s.executeUpdate(
                    "MERGE INTO t USING v ON t.id = 1 AND " + condition
                    + " WHEN MATCHED THEN UPDATE SET r = v.id"));
            }

            refused("23513", "INSERT INTO v (id, z) VALUES (2, " + past + ")");
            s.execute("INSERT INTO v (id, z) VALUES (2, " + now + ")");
            s.execute("DELETE FROM v WHERE id = 2");
            reopen();
        }

        refused("42516", "SELECT id FROM t WHERE SYSTEM_TIME CONTAINS x");
        refused("42516", "SELECT id FROM t WHERE a CONTAINS x");
    }

    /** a period is not a value */
    public void testRefused() {

        for (String sql : new String[] {
            "SELECT PERIOD (a, b) FROM t", "VALUES (PERIOD (DATE '2020-01-01',"
            + " DATE '2020-01-02'))", "SELECT id FROM t WHERE PERIOD (a, b)"
            + " IS NULL",
            "SELECT id FROM t WHERE PERIOD (a, b) = PERIOD (x, y)",
            "SELECT id FROM t ORDER BY PERIOD (a, b)",
            "SELECT id FROM t WHERE PERIOD (a, b) IN ((a, b))",
            "SELECT COUNT(PERIOD (a, b)) FROM t",
            "UPDATE t SET a = PERIOD (a, b)",
            "SELECT id FROM t WHERE PERIOD (a, b)",
            "SELECT id FROM t WHERE PERIOD (a, b) CONTAINS",
            "SELECT id FROM t WHERE PERIOD (a) CONTAINS x",
            "SELECT id FROM t WHERE PERIOD (a, b, x) CONTAINS x",
            "SELECT id FROM t WHERE PERIOD (a, b) OVERLAPS x",
            "SELECT id FROM t WHERE PERIOD (a, b) CONTAINS (x, y, x)",
            "SELECT id FROM t WHERE PERIOD (a, b) CONTAINS id"
        }) {
            try {
                s.execute(sql);
            } catch (SQLException e) {
                assertTrue(sql + e, e.getSQLState().startsWith("425"));

                continue;
            }

            fail(sql);
        }
    }

    public void testParameters() throws SQLException {

        try (PreparedStatement p = c.prepareStatement(
                "SELECT COUNT(*) FROM t WHERE PERIOD (CAST(? AS DATE), CAST(?"
                + " AS DATE)) CONTAINS PERIOD (x, y) AND PERIOD (a, b) CONTAINS"
                + " CAST(? AS DATE)")) {
            p.setString(1, "2020-01-01");
            p.setString(2, "2020-01-09");
            p.setString(3, "2020-01-08");

            try (ResultSet rs = p.executeQuery()) {
                rs.next();
                assertEquals(
                    get("SELECT COUNT(*) FROM t WHERE y <= DATE '2020-01-09'"
                        + " AND a <= DATE '2020-01-08' AND b > DATE"
                        + " '2020-01-08'"), rs.getString(1) + ' ');
            }
        }
    }
}
