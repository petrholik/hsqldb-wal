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

import junit.framework.TestCase;

/**
 * ALTER VIEW with other objects that use the view.
 */
public class AlterViewTest extends TestCase {

    private File       dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("alterview").toFile();

        open();
    }

    protected void tearDown() throws Exception {

        try {
            s.execute("SHUTDOWN IMMEDIATELY");
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }

    private void open() throws SQLException {

        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir + "/db",
                                        "SA", "");
        s = c.createStatement();
    }

    private void reopen(String shutdown) throws SQLException {
        s.execute(shutdown);
        open();
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                sb.append(sb.length() == 0
                          ? ""
                          : " ");

                for (int i = 1; i <= count; i++) {
                    sb.append(i == 1
                              ? ""
                              : "/").append(rs.getString(i));
                }
            }
        }

        return sb.toString();
    }

    /** returns "" or the state of the error */
    private String execute(String sql) {

        try {
            s.execute(sql);

            return "";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private static final String[] shutdowns = { "SHUTDOWN", "SHUTDOWN SCRIPT",
            "SHUTDOWN IMMEDIATELY" };

    /** all the objects that use the view v, directly or not */
    private String results() throws SQLException {

        s.execute("DELETE FROM o");
        s.execute("INSERT INTO o VALUES (1, 0)");

        return query("SELECT a, b FROM v") + ", " + query("SELECT * FROM v2")
               + ", " + query("SELECT * FROM v3") + ", " + query("CALL f()")
               + ", " + query("SELECT * FROM v4") + ", "
               + query("SELECT * FROM o ORDER BY y");
    }

    private void createObjects() throws SQLException {

        s.execute("CREATE TABLE t(a INT, b SMALLINT, d VARCHAR(5))");
        s.execute("INSERT INTO t VALUES (1, 2, 'x')");
        s.execute("CREATE TABLE o(x INT, y INT)");
        s.execute("CREATE VIEW v AS SELECT a, b FROM t");
        s.execute("CREATE VIEW v2 AS SELECT b, a FROM v");
        s.execute("CREATE VIEW v3 AS SELECT b + 1 AS c FROM v2");
        s.execute("CREATE FUNCTION f() RETURNS INT READS SQL DATA RETURN"
                  + " (SELECT MAX(b) FROM v)");
        s.execute("CREATE VIEW v4 AS SELECT f() + a AS e FROM t");
        s.execute("CREATE TRIGGER r AFTER INSERT ON o REFERENCING NEW AS n FOR"
                  + " EACH ROW WHEN (n.y = 0) INSERT INTO o SELECT n.x, c FROM"
                  + " v3");
    }

    /** nothing is changed when an object can't be used with the new view */
    public void testRefused() throws SQLException {

        // the statement and its error
        String[][] refused = {
            { "ALTER VIEW v AS SELECT a FROM t", "42502" },
            { "ALTER VIEW v AS SELECT b FROM t", "42502" },
            { "ALTER VIEW v AS SELECT a AS b, b AS c FROM t", "42502" },
            { "ALTER VIEW v AS SELECT a, d AS b FROM t", "42502" },
            { "ALTER VIEW v AS SELECT a, DATE '2020-01-01' AS b FROM t",
              "42502" },
            { "ALTER VIEW v AS SELECT * FROM v", "42502" },
            { "ALTER VIEW v AS SELECT a, b FROM v WHERE a > 0", "42502" },
            { "ALTER VIEW v AS SELECT a, b FROM v2", "42502" },
            { "ALTER VIEW v AS SELECT c AS a, c AS b FROM v3", "42502" },
            { "ALTER VIEW v AS SELECT f() AS a, b FROM t", "42502" },
            { "ALTER VIEW v AS SELECT e AS a, e AS b FROM v4", "42502" },
            { "ALTER VIEW v AS SELECT a, b FROM t WHERE a IN (SELECT a FROM"
              + " v2)", "42502" },
            { "ALTER VIEW v AS SELECT a, b, x FROM t", "42501" },
            { "ALTER VIEW v AS SELECT a, b FROM x", "42501" },
            { "ALTER VIEW v AS SELECT a, b, a FROM t", "42504" },
            { "ALTER VIEW v2 AS SELECT a FROM v", "42502" },
            { "ALTER VIEW v2 AS SELECT c AS b, c AS a FROM v3", "42502" },
            { "ALTER VIEW v3 AS SELECT b FROM v2", "42502" },
            { "ALTER VIEW v3 AS SELECT x AS c FROM v3", "42501" },
            { "ALTER VIEW x AS SELECT a, b FROM t", "42501" },
            { "ALTER VIEW t AS SELECT a, b FROM o", "42501" },
            { "ALTER VIEW t RENAME TO tt", "42501" },
            { "ALTER VIEW o AS SELECT a, b FROM t", "42501" }
        };

        createObjects();

        String expected = "1/2, 2/1, 3, 2, 3, 1/0 1/3";

        assertEquals(expected, results());

        for (int i = 0; i < refused.length * 2; i++) {
            String sql = refused[i % refused.length][0];

            assertEquals(sql, refused[i % refused.length][1], execute(sql));
            assertEquals(sql, expected, results());

            // the objects still depend on the view
            assertEquals(sql, "42502", execute("DROP VIEW v"));
            assertEquals(sql, "42502", execute("DROP VIEW v3"));
            assertEquals(sql, "42502", execute("DROP FUNCTION f"));
            assertEquals(sql, "42536",
                         execute("ALTER TABLE t DROP COLUMN b"));

            if (i % 5 == 4) {
                reopen(shutdowns[i % 3]);
            }
        }

        reopen("SHUTDOWN");
        assertEquals(expected, results());
    }

    /** the objects use the new view, and the types of its columns */
    public void testAccepted() throws SQLException {

        // the query, the results, the type of v2.b
        String[][] accepted = {
            { "SELECT a, b FROM t", "1/2, 2/1, 3, 2, 3, 1/0 1/3",
              "SMALLINT" },
            { "SELECT a, b * 10 AS b FROM t",
              "1/20, 20/1, 21, 20, 21, 1/0 1/21", "BIGINT" },
            { "SELECT a, b, a + b AS c FROM t", "1/2, 2/1, 3, 2, 3, 1/0 1/3",
              "SMALLINT" },
            { "SELECT b, a FROM t", "1/2, 2/1, 3, 2, 3, 1/0 1/3",
              "SMALLINT" },
            { "SELECT d, a, b FROM t", "1/2, 2/1, 3, 2, 3, 1/0 1/3",
              "SMALLINT" },
            { "SELECT a, CAST(b AS BIGINT) AS b FROM t",
              "1/2, 2/1, 3, 2, 3, 1/0 1/3", "BIGINT" },
            { "SELECT b AS a, a AS b FROM t", "2/1, 1/2, 2, 1, 2, 1/0 1/2",
              "INTEGER" },
            { "SELECT a, b FROM t WHERE a > 5", ", , , null, null, 1/0",
              "SMALLINT" },
            { "SELECT 7 AS a, 8 AS b FROM (VALUES (0))",
              "7/8, 8/7, 9, 8, 9, 1/0 1/9", "INTEGER" },
            { "SELECT a, b FROM t UNION SELECT 3, 4 FROM t",
              "1/2 3/4, 2/1 4/3, 3 5, 4, 5, 1/0 1/3 1/5",
              "INTEGER" }
        };

        createObjects();

        for (int i = 0; i < accepted.length * accepted.length; i++) {
            String[] first  = accepted[i / accepted.length];
            String[] second = accepted[i % accepted.length];

            s.execute("ALTER VIEW v AS " + first[0]);

            try (PreparedStatement ps =
                    c.prepareStatement("SELECT a + b FROM v")) {
                ps.executeQuery();
                s.execute("ALTER VIEW v AS " + second[0]);

                for (int j = 0; j < 2; j++) {
                    String sql = first[0] + ' ' + second[0];

                    assertEquals(sql, second[1], results());
                    assertEquals(sql, second[2],
                                 query("SELECT data_type FROM"
                                       + " information_schema.columns WHERE"
                                       + " table_name = 'V2' AND column_name ="
                                       + " 'B'"));

                    if (j == 0) {
                        String sum = query("SELECT a + b FROM v");

                        try (ResultSet rs = ps.executeQuery()) {
                            assertEquals(sql, sum.length() > 0, rs.next());

                            if (sum.length() > 0) {
                                assertEquals(sql, sum.split(" ")[0],
                                             rs.getString(1));
                            }
                        }

                        if (i % 7 != 0) {
                            break;
                        }

                        reopen(shutdowns[i % 3]);
                    }
                }
            }
        }
    }

    /** the triggers of the view are kept, at the new places of the columns */
    public void testTriggers() throws SQLException {

        String[] accepted = {
            "SELECT a, b, a + b AS c FROM t", "SELECT b, a FROM t",
            "SELECT d, b, a FROM t", "SELECT b, a FROM t WHERE b < 100",
            "SELECT DISTINCT a, b FROM t", "SELECT a, b FROM t"
        };
        String[] refused  = {
            "SELECT a FROM t", "SELECT b FROM t", "SELECT a, b AS c FROM t",
            "SELECT a, d AS b FROM t"
        };

        s.execute("CREATE TABLE t(a INT, b INT, d VARCHAR(5))");
        s.execute("CREATE TABLE log(x VARCHAR(100))");
        s.execute("CREATE VIEW v AS SELECT a, b FROM t");
        s.execute("CREATE TRIGGER i INSTEAD OF INSERT ON v REFERENCING NEW AS"
                  + " n FOR EACH ROW INSERT INTO t(a, b) SELECT n.a, n.b * 10"
                  + " FROM (VALUES (0)) WHERE n.a > 0");
        s.execute("CREATE TRIGGER u INSTEAD OF UPDATE ON v REFERENCING NEW AS"
                  + " n OLD AS o FOR EACH ROW UPDATE t SET b = n.b + 1 WHERE"
                  + " a = o.a");
        s.execute("CREATE TRIGGER d INSTEAD OF DELETE ON v REFERENCING OLD AS"
                  + " o FOR EACH ROW INSERT INTO log VALUES ('a' || o.a || 'b'"
                  + " || o.b)");

        for (int i = 0; i < accepted.length * 3; i++) {
            String sql = accepted[i % accepted.length];

            s.execute("ALTER VIEW v AS " + sql);

            for (String other : refused) {
                assertEquals(other, "42502",
                             execute("ALTER VIEW v AS " + other));
            }

            if (i % 2 == 1) {
                reopen(shutdowns[i % 3]);
            }

            s.execute("INSERT INTO v(a, b) VALUES (1, 2), (0, 0), (2, 3)");
            assertEquals(sql, "1/20 2/30",
                         query("SELECT a, b FROM t ORDER BY a"));
            s.execute("UPDATE v SET b = 5 WHERE a = 2");
            assertEquals(sql, "1/20 2/6",
                         query("SELECT a, b FROM t ORDER BY a"));
            s.execute("DELETE FROM v WHERE a = 1");
            assertEquals(sql, "a1b20", query("SELECT * FROM log"));
            assertEquals(sql, "D I U",
                         query("SELECT trigger_name FROM"
                               + " information_schema.triggers ORDER BY 1"));
            s.execute("DELETE FROM t");
            s.execute("DELETE FROM log");
        }

        s.execute("DROP TRIGGER i");
        s.execute("INSERT INTO v(a, b) VALUES (1, 2)");
        s.execute("ALTER VIEW v AS SELECT a, b FROM t WHERE a = 1");
        s.execute("INSERT INTO v(a, b) VALUES (1, 3)");
        assertEquals("1/2 1/3", query("SELECT a, b FROM t ORDER BY b"));
        s.execute("DROP VIEW v");
        assertEquals("", query("SELECT trigger_name FROM"
                               + " information_schema.triggers"));
        s.execute("CREATE VIEW u AS SELECT a FROM t");
    }

    /** the rights to the columns with the same name and the comments */
    public void testRights() throws SQLException {

        s.execute("CREATE TABLE t(a INT, b INT, c INT)");
        s.execute("INSERT INTO t VALUES (1, 2, 3)");
        s.execute("CREATE VIEW v AS SELECT a, b, c FROM t");
        s.execute("COMMENT ON TABLE v IS 'the view'");
        s.execute("COMMENT ON COLUMN v.b IS 'the column'");
        s.execute("CREATE USER u PASSWORD 'u'");
        s.execute("CREATE USER w PASSWORD 'w'");
        s.execute("GRANT SELECT(b, c) ON v TO u");
        s.execute("GRANT SELECT ON v TO w");

        for (int i = 0; i < 4; i++) {
            if (i == 0) {
                s.execute("ALTER VIEW v AS SELECT b, a, b * 2 AS d FROM t");
                assertEquals("the column",
                             query("SELECT remarks FROM"
                                   + " information_schema.system_columns WHERE"
                                   + " table_name = 'V' AND remarks IS NOT"
                                   + " NULL"));
            } else {
                reopen(shutdowns[i - 1]);
            }

            assertEquals("the view",
                         query("SELECT remarks FROM"
                               + " information_schema.system_tables WHERE"
                               + " table_name = 'V'"));

            String url = "jdbc:hsqldb:file:" + dir + "/db";

            try (Connection u = DriverManager.getConnection(url, "U", "u");
                    Statement su = u.createStatement()) {
                try (ResultSet rs = su.executeQuery("SELECT b FROM v")) {
                    assertTrue(rs.next());
                    assertEquals(2, rs.getInt(1));
                }

                for (String column : new String[]{ "a", "c", "d", "*" }) {
                    try {
                        su.executeQuery("SELECT " + column + " FROM v");
                        fail(column);
                    } catch (SQLException e) {
                        assertEquals("42501", e.getSQLState());
                    }
                }
            }

            try (Connection w = DriverManager.getConnection(url, "W", "w");
                    Statement sw = w.createStatement();
                    ResultSet rs = sw.executeQuery("SELECT a, b, d FROM v")) {
                assertTrue(rs.next());
                assertEquals(4, rs.getInt(3));
            }
        }
    }
}
