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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Changes of rows through views that cannot be updated, those with columns
 * that cannot, and views over tables that are read only for some time.
 */
@ForSubject(View.class)
public class ViewUpdatabilityTest extends TestCase {

    /** the query, and if the columns ID and A can be updated */
    private static final String[][] views = {
        { "SELECT id, a FROM t", "yes", "yes" },
        { "SELECT id, a FROM t WHERE b > 0", "yes", "yes" },
        { "SELECT id, a FROM (SELECT a, id FROM t)", "no", "no" },
        { "SELECT id, a FROM base", "yes", "yes" },
        { "SELECT id, a + 1 AS a FROM t", "yes", "no" },
        { "SELECT id, CAST(a AS BIGINT) AS a FROM base", "yes", "no" },
        { "SELECT id, CURRENT_DATE AS a FROM t", "yes", "no" },
        { "SELECT id, (SELECT MAX(i) FROM o) AS a FROM t", "yes", "no" },
        { "SELECT 1 AS id, a FROM t", "no", "yes" },
        { "SELECT id + 1 AS id, a + 1 AS a FROM t", "no", "no" },
        { "SELECT 1 AS id, 2 AS a FROM t", "no", "no" },
        { "SELECT id, a FROM t UNION SELECT id, a FROM t", "no", "no" },
        { "SELECT id, a FROM t UNION ALL SELECT id, a FROM t", "no", "no" },
        { "SELECT id, a FROM t INTERSECT SELECT id, a FROM t", "no", "no" },
        { "SELECT id, a FROM t EXCEPT SELECT id, a FROM t", "no", "no" },
        { "(SELECT id, a FROM t) UNION (SELECT id, a FROM t) ORDER BY id",
          "no", "no" },
        { "SELECT id, a FROM (SELECT * FROM t UNION SELECT * FROM t)", "no",
          "no" },
        { "SELECT id, a FROM joined", "no", "no" },
        { "SELECT DISTINCT id, a FROM t", "no", "no" },
        { "SELECT MAX(id) AS id, a FROM t GROUP BY a", "no", "no" },
        { "SELECT MAX(id) AS id, MAX(a) AS a FROM t", "no", "no" },
        { "SELECT id, a FROM t, o", "no", "no" },
        { "SELECT id, a FROM t JOIN o ON id = i", "no", "no" },
        { "SELECT id, a FROM t ORDER BY id LIMIT 2", "no", "no" },
        { "SELECT id, a FROM t WHERE a = (SELECT MAX(a) FROM t)", "no", "no" },
        { "SELECT id, id AS a FROM t", "no", "no" },
        { "SELECT id, a FROM (VALUES (1, 2)) w(id, a)", "no", "no" },
        { "VALUES (1, 2)", "no", "no" },
        { "WITH q AS (SELECT * FROM t) SELECT id, a FROM q", "no", "no" }
    };
    private static final String[] statements = {
        "UPDATE v SET id = 9 WHERE id = 1", "UPDATE v SET a = 9 WHERE id = 1",
        "UPDATE v SET id = 9, a = 9 WHERE id = 1",
        "UPDATE v SET (a, id) = (9, 9) WHERE id = 1",
        "DELETE FROM v WHERE id = 1", "DELETE FROM v",
        "INSERT INTO v(id, a) VALUES (9, 9)",
        "INSERT INTO v(id, a) SELECT 9, 9 FROM o",
        "MERGE INTO v USING o ON id = i WHEN MATCHED THEN UPDATE SET id = 9",
        "MERGE INTO v USING o ON id = i WHEN MATCHED THEN UPDATE SET a = 9",
        "MERGE INTO v USING o ON id = i WHEN MATCHED THEN DELETE",
        "MERGE INTO v USING o ON id = i + 9"
        + " WHEN NOT MATCHED THEN INSERT (id, a) VALUES (9, 9)"
    };

    //
    private File   dir;
    private String url;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("views").toFile();
        url = "jdbc:hsqldb:file:" + dir + "/db";
    }

    protected void tearDown() {
        delete(dir);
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

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url, "SA", "");
    }

    private static void create(Statement s) throws SQLException {

        s.execute("CREATE TABLE t(id INT PRIMARY KEY, a INT, b INT DEFAULT 1)");
        s.execute("CREATE TABLE o(i INT PRIMARY KEY)");
        s.execute("INSERT INTO t VALUES (1, 1, 1), (2, 2, 2)");
        s.execute("INSERT INTO o VALUES (1)");
        s.execute("CREATE VIEW base AS SELECT b, a, id FROM t");
        s.execute("CREATE VIEW joined AS SELECT t.* FROM t JOIN o ON id > i");
    }

    private static String rows(Statement s) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("SELECT * FROM t ORDER BY id")) {
            while (rs.next()) {
                sb.append('(').append(rs.getString(1)).append(' ')
                  .append(rs.getString(2)).append(' ')
                  .append(rs.getString(3)).append(')');
            }
        }

        return sb.toString();
    }

    /** returns null or the state of the error */
    private static String execute(
            Statement s,
            String sql)
            throws SQLException {

        try {
            s.execute(sql);

            return null;
        } catch (SQLException e) {
            assertEquals(sql + ' ' + e, 5, e.getSQLState().length());

            return e.getMessage().contains("read only")
                   ? "read only"
                   : e.getSQLState();
        }
    }

    public void testStatements() throws Exception {

        String rows = "(1 1 1)(2 2 2)";

        try (Connection c = open(); Statement s = c.createStatement()) {
            create(s);
            c.setAutoCommit(false);

            for (String[] view : views) {
                boolean id = view[1].equals("yes");
                boolean a  = view[2].equals("yes");

                s.execute("CREATE VIEW v(id, a) AS " + view[0]);

                for (String statement : statements) {
                    boolean accepted = id || a;
                    String  message  = view[0] + ": " + statement;

                    if (statement.contains("INSERT")) {
                        accepted = id && a;
                    }

                    if (statement.contains("MERGE")) {

                        // the view must accept new rows too
                        accepted = id && a;
                    }

                    if (statement.contains("UPDATE")) {
                        String set = statement.substring(
                            statement.indexOf("SET"));

                        accepted &= (id || !set.contains("id = 9")
                                        && !set.contains("id)"))
                                    && (a || !set.contains("a = 9")
                                           && !set.contains("(a"));
                    }

                    String state = execute(s, statement);

                    if (accepted) {
                        assertNull(message + ' ' + state, state);
                        assertFalse(message, rows.equals(rows(s)));
                    } else {
                        assertEquals(message, "42545", state);
                        assertEquals(message, rows, rows(s));
                    }

                    c.rollback();
                }

                try (ResultSet rs = s.executeQuery(
                        "SELECT is_updatable, insertable_into"
                        + " FROM INFORMATION_SCHEMA.VIEWS"
                        + " WHERE table_name = 'V'")) {
                    rs.next();
                    assertEquals(view[0], id || a
                                          ? "YES"
                                          : "NO", rs.getString(1));
                    assertEquals(view[0], id && a
                                          ? "YES"
                                          : "NO", rs.getString(2));
                }

                s.execute("DROP VIEW v");
            }

            s.execute("SHUTDOWN");
        }
    }

    /** a ResultSet can be updated in the same cases */
    public void testResultSets() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement();
                Statement u = c.createStatement(
                    ResultSet.TYPE_SCROLL_INSENSITIVE,
                    ResultSet.CONCUR_UPDATABLE)) {
            create(s);
            c.setAutoCommit(false);

            for (String[] view : views) {
                boolean id = view[1].equals("yes");
                boolean a  = view[2].equals("yes");

                s.execute("CREATE VIEW v(id, a) AS " + view[0]);

                for (String query : new String[]{ view[0], "SELECT * FROM v",
                        "SELECT id, a FROM v WHERE id < 5" }) {
                    try (ResultSet rs = u.executeQuery(query)) {
                        assertEquals(query, id || a
                                            ? ResultSet.CONCUR_UPDATABLE
                                            : ResultSet.CONCUR_READ_ONLY,
                                     rs.getConcurrency());
                        assertTrue(query, rs.next()
                                   || view[0].contains("EXCEPT"));
                    }

                    c.rollback();
                }

                s.execute("DROP VIEW v");
            }

            s.execute("SHUTDOWN");
        }
    }

    /** a table can be set read only before or after the view is created */
    public void testReadOnlyTable() throws Exception {

        for (boolean before : new boolean[]{ true, false }) {
            try (Connection c = open(); Statement s = c.createStatement()) {
                create(s);

                if (before) {
                    s.execute("SET TABLE t READ ONLY");
                }

                s.execute("CREATE VIEW v AS SELECT id, a FROM base");
                s.execute("CREATE PROCEDURE p1() MODIFIES SQL DATA"
                          + " UPDATE v SET a = a + 1");
                s.execute("CREATE PROCEDURE p2() MODIFIES SQL DATA"
                          + " DELETE FROM base");
                s.execute("CREATE TABLE log(a INT)");
                s.execute("CREATE TRIGGER tr AFTER INSERT ON log"
                          + " INSERT INTO v VALUES (7, 7)");

                if (!before) {
                    s.execute("SET TABLE t READ ONLY");
                }

                checkReadOnly(s);
                s.execute("SHUTDOWN IMMEDIATELY");
            }

            for (String shutdown : new String[]{ "SHUTDOWN",
                    "SHUTDOWN SCRIPT", "SHUTDOWN COMPACT" }) {
                try (Connection c = open(); Statement s = c.createStatement()) {
                    checkReadOnly(s);
                    s.execute(shutdown);
                }
            }

            try (Connection c = open(); Statement s = c.createStatement()) {
                s.execute("SET TABLE t READ WRITE");
                s.execute("CALL p1()");
                assertEquals("(1 2 1)(2 3 2)", rows(s));
                s.execute("INSERT INTO log VALUES (1)");
                assertEquals("(1 2 1)(2 3 2)(7 7 1)", rows(s));
                s.execute("CALL p2()");
                assertEquals("", rows(s));
                s.execute("DROP SCHEMA PUBLIC CASCADE");
            }
        }
    }

    private static void checkReadOnly(Statement s) throws SQLException {

        for (String statement : statements) {
            assertEquals(statement, "read only", execute(s, statement));
        }

        assertEquals("read only", execute(s, "CALL p1()"));
        assertEquals("read only", execute(s, "CALL p2()"));
        assertEquals("read only", execute(s, "INSERT INTO log VALUES (1)"));
        assertEquals("(1 1 1)(2 2 2)", rows(s));

        try (ResultSet rs = s.executeQuery(
                "SELECT is_updatable, insertable_into"
                + " FROM INFORMATION_SCHEMA.VIEWS WHERE table_name = 'V'")) {
            rs.next();
            assertEquals("NO", rs.getString(1));
            assertEquals("NO", rs.getString(2));
        }
    }

    /** a read only database has procedures that use views */
    public void testReadOnlyDatabase() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement()) {
            create(s);
            s.execute("CREATE VIEW v AS SELECT id, a FROM base");
            s.execute("CREATE PROCEDURE p1() MODIFIES SQL DATA"
                      + " UPDATE v SET a = a + 1");
            s.execute("CREATE PROCEDURE p2() MODIFIES SQL DATA"
                      + " DELETE FROM base");
            s.execute("SHUTDOWN");
        }

        File file = new File(dir, "db.properties");
        String properties = new String(Files.readAllBytes(file.toPath()),
                                       "ISO-8859-1");

        Files.write(file.toPath(),
                    (properties + "\nreadonly=true\n").getBytes("ISO-8859-1"));

        try (Connection c = open(); Statement s = c.createStatement()) {
            for (String statement : statements) {
                assertEquals(statement, "25006", execute(s, statement));
            }

            assertEquals("25006", execute(s, "CALL p1()"));
            assertEquals("25006", execute(s, "CALL p2()"));
            assertEquals("(1 1 1)(2 2 2)", rows(s));
            s.execute("SHUTDOWN");
        }
    }
}
