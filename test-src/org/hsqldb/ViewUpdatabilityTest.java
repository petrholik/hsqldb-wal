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
                    // the query of such a view is not merged
                    boolean updatable = (id || a)
                                        && (query == view[0]
                                            || !view[0].contains("MAX(i)"));

                    try (ResultSet rs = u.executeQuery(query)) {
                        assertEquals(query, updatable
                                            ? ResultSet.CONCUR_UPDATABLE
                                            : ResultSet.CONCUR_READ_ONLY,
                                     rs.getConcurrency());
                        assertTrue(query, rs.next()
                                   || view[0].contains("EXCEPT"));

                        if (updatable) {
                            checkUpdate(s, rs, view[0] + "; " + query, id, a);
                        }
                    }

                    c.rollback();
                }

                s.execute("DROP VIEW v");
            }

            s.execute("SHUTDOWN");
        }
    }

    /** updates each column of the first row, and inserts a row */
    private static void checkUpdate(
            Statement s,
            ResultSet rs,
            String message,
            boolean id,
            boolean a)
            throws SQLException {

        if (!id && !a) {
            return;
        }

        boolean[] writable = { id, a };
        String    changed  = "(" + (id
                                    ? "9"
                                    : "1") + ' ' + (a
                ? "9"
                : "1") + " 1)";

        for (int i = 1; i <= 2; i++) {
            assertEquals(message, writable[i - 1],
                         rs.getMetaData().isWritable(i));

            try {
                rs.updateInt(i, 9);
                assertTrue(message, writable[i - 1]);
            } catch (SQLException e) {
                assertFalse(message + ' ' + e, writable[i - 1]);
            }
        }

        rs.updateRow();
        assertEquals(message, "(2 2 2)" + changed,
                     id
                     ? rows(s)
                     : "(2 2 2)" + rows(s).replace("(2 2 2)", ""));

        if (id && a) {
            rs.moveToInsertRow();
            rs.updateInt(1, 5);
            rs.updateInt(2, 6);
            rs.insertRow();
            assertEquals(message, "(2 2 2)(5 6 1)" + changed, rows(s));
            rs.moveToCurrentRow();
        }

        rs.deleteRow();
        assertEquals(message, id && a
                              ? "(2 2 2)(5 6 1)"
                              : "(2 2 2)", rows(s));
    }

    /** the value of a generated column is computed as in the table */
    public void testGeneratedColumn() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement();
                Statement u = c.createStatement(
                    ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE)) {
            s.execute("CREATE TABLE t(id INT PRIMARY KEY, a INT,"
                      + " g INT GENERATED ALWAYS AS (a * 10))");
            s.execute("INSERT INTO t(id, a) VALUES (1, 1), (2, 2)");
            s.execute("CREATE VIEW v(x, y, z) AS SELECT g, a, id FROM t");
            s.execute("CREATE VIEW w AS SELECT z, x, y FROM v WHERE x > 0");

            for (String query : new String[]{ "SELECT id, g, a FROM t",
                    "SELECT z, x, y FROM v", "SELECT * FROM w" }) {
                try (ResultSet rs = u.executeQuery(query)) {
                    rs.next();
                    rs.updateInt(2, 3);
                    rs.updateInt(3, rs.getInt(3) + 2);
                    rs.updateRow();
                    assertEquals(query, rs.getInt(3) * 10, rs.getInt(2));
                }
            }

            assertEquals("(1 7 70)(2 2 20)", rows(s));
            s.execute("SHUTDOWN");
        }
    }

    /**
     * The rows of views that are based on a view with a subquery in its select
     * list are changed as those of the table: the changes were lost.
     */
    public void testNestedViews() throws Exception {

        String[] models   = { "LOCKS", "MVLOCKS", "MVCC" };
        String[] nested   = {
            "SELECT id AS k, a AS x, m AS y FROM v0",
            "SELECT k, x, y + 1 - 1 AS y FROM v1 WHERE y IS NOT NULL",
            "SELECT k, x, y FROM v3 WHERE k < 9"
        };
        String[][] changes  = {
            { "UPDATE v SET x = 5", "UPDATE t SET a = 5" },
            { "UPDATE v SET x = y, k = k + 1 WHERE k = 3",
              "UPDATE t SET a = 10, id = 4 WHERE id = 3" },
            { "UPDATE v SET x = x + y WHERE y = 10 AND x < 3",
              "UPDATE t SET a = a + 10 WHERE a < 3" },
            { "UPDATE v SET x = 5 WHERE y = 11", null },
            { "UPDATE v SET x = (SELECT SUM(x) FROM v) WHERE k = 2",
              "UPDATE t SET a = 6 WHERE id = 2" },
            { "UPDATE v z SET z.x = 7 WHERE EXISTS (SELECT 1 FROM o"
              + " WHERE i = z.k AND n = z.y)",
              "UPDATE t SET a = 7 WHERE id = 1" },
            { "DELETE FROM v", "DELETE FROM t" },
            { "DELETE FROM v WHERE k = 2", "DELETE FROM t WHERE id = 2" },
            { "DELETE FROM v WHERE x > y - 8",
              "DELETE FROM t WHERE a > 2" },
            { "DELETE FROM v WHERE y <> 10", null }
        };

        for (String model : models) {
            try (Connection c = open(); Statement s = c.createStatement()) {
                s.execute("SET DATABASE TRANSACTION CONTROL " + model);
                s.execute("CREATE TABLE t(id INT PRIMARY KEY, a INT, b INT)");
                s.execute("CREATE TABLE o(i INT PRIMARY KEY, n INT)");
                s.execute("INSERT INTO o VALUES (1, 10), (2, 20)");
                s.execute("INSERT INTO t VALUES (1, 1, 1), (2, 2, 2),"
                          + " (3, 3, 3)");
                s.execute("CREATE VIEW v0 AS SELECT id,"
                          + " (SELECT MIN(n) FROM o) AS m, a FROM t");
                s.execute("CREATE VIEW v1 AS " + nested[0]);
                s.execute("CREATE VIEW v3 AS " + nested[1]);

                String rows = rows(s);

                for (int i = 0; i < nested.length; i++) {
                    s.execute("CREATE VIEW v AS " + nested[i]);
                    s.execute("CREATE VIEW checked AS SELECT x, k FROM v"
                              + " WHERE y = 10 AND k < 3 WITH CHECK OPTION");
                    c.setAutoCommit(false);

                    for (String[] change : changes) {
                        String message = model + ' ' + nested[i] + ": "
                                         + change[0];
                        int    count   = 0;

                        if (change[1] != null) {
                            count = s.executeUpdate(change[1]);
                        }

                        String expected = rows(s);

                        c.rollback();
                        assertEquals(message, count,
                                     s.executeUpdate(change[0]));
                        assertEquals(message, expected, rows(s));
                        c.rollback();

                        // in a procedure
                        s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA"
                                  + " BEGIN ATOMIC " + change[0] + "; END");
                        s.execute("CALL p()");
                        assertEquals(message, expected, rows(s));
                        c.rollback();
                        s.execute("DROP PROCEDURE p");

                        // prepared, and compiled again
                        try (PreparedStatement ps =
                                c.prepareStatement(change[0])) {
                            s.execute("ALTER TABLE t ADD COLUMN c INT");
                            assertEquals(message, count, ps.executeUpdate());
                            assertEquals(message, expected, rows(s));
                            c.rollback();
                            s.execute("ALTER TABLE t DROP COLUMN c");
                        }
                    }

                    assertEquals("44000",
                                 execute(s,
                                         "UPDATE checked SET k = 8 WHERE"
                                         + " k = 1"));
                    assertNull(execute(s,
                                       "UPDATE checked SET x = 8 WHERE"
                                       + " k > 1"));
                    assertEquals("(1 1 1)(2 8 2)(3 3 3)", rows(s));
                    assertEquals("42545",
                                 execute(s, "UPDATE v SET y = 1"));
                    assertEquals("42545",
                                 execute(s, "INSERT INTO v(k) VALUES (9)"));
                    c.rollback();
                    c.setAutoCommit(true);
                    s.execute("DROP VIEW checked");
                    s.execute("DROP VIEW v");
                    assertEquals(rows, rows(s));
                }

                // the script is read with all of the views
                s.execute("CREATE VIEW v AS " + nested[2]);
                s.execute("CREATE VIEW checked AS SELECT x, k FROM v"
                          + " WHERE y = 10 AND k < 3 WITH CHECK OPTION");
                s.execute("CREATE PROCEDURE p(z INT) MODIFIES SQL DATA"
                          + " UPDATE checked SET x = z WHERE k = 2");
                s.execute("CREATE TRIGGER tr AFTER DELETE ON t"
                          + " REFERENCING OLD ROW AS r FOR EACH ROW"
                          + " UPDATE v SET x = r.a WHERE k = 1");
                s.execute("SHUTDOWN");
            }

            try (Connection c = open(); Statement s = c.createStatement()) {
                s.execute("CALL p(30)");
                assertEquals("(1 1 1)(2 30 2)(3 3 3)", rows(s));
                s.execute("DELETE FROM checked WHERE k = 2");
                assertEquals("(1 30 1)(3 3 3)", rows(s));
                s.execute("DROP SCHEMA public CASCADE");
                s.execute("SHUTDOWN");
            }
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
