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

import java.util.Random;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * INSERT IGNORE, REPLACE and INSERT ... ON DUPLICATE KEY UPDATE. A table with
 * SYSTEM VERSIONING must have the same current rows as a table without it, and
 * so must a table that is changed through a view.
 */
@ForSubject(StatementInsert.class)
public class InsertDuplicateKeyTest extends TestCase {

    private static final String VERSIONED =
        ", s TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW START,"
        + " e TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW END,"
        + " PERIOD FOR SYSTEM_TIME(s, e)) WITH SYSTEM VERSIONING";
    private static final String[] models = { "LOCKS", "MVLOCKS", "MVCC" };

    private static Connection open() throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:mem:duplicatekey",
                                           "SA", "");
    }

    protected void tearDown() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement()) {
            s.execute("SHUTDOWN");
        }
    }

    private static void create(
            Statement s,
            String model)
            throws SQLException {

        s.execute("DROP SCHEMA PUBLIC CASCADE");
        s.execute("SET DATABASE TRANSACTION CONTROL " + model);
        s.execute("SET DATABASE SQL SYNTAX MYS TRUE");

        for (String table : new String[]{ "a", "b" }) {
            s.execute("CREATE TABLE " + table + "(id INT PRIMARY KEY, u INT,"
                      + " w INT, x INT DEFAULT 5, UNIQUE (u, w)"
                      + (table.equals("a")
                         ? ")"
                         : VERSIONED));
        }
    }

    /** returns the count of the changed rows, or the state of the error */
    private static String execute(Statement s, String sql) {

        try {
            return String.valueOf(s.executeUpdate(sql));
        } catch (SQLException e) {
            assertFalse(sql + ' ' + e, "S1000".equals(e.getSQLState()));

            return e.getSQLState();
        }
    }

    private static String rows(
            Statement s,
            String table)
            throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("SELECT id, u, w, x FROM " + table
                                           + " ORDER BY id")) {
            while (rs.next()) {
                sb.append('(').append(rs.getString(1)).append(',')
                  .append(rs.getString(2)).append(',').append(rs.getString(3))
                  .append(',').append(rs.getString(4)).append(')');
            }
        }

        return sb.toString();
    }

    /** each statement with the count and the rows after it */
    public void testStatements() throws Exception {

        String[][] tests = {
            { "INSERT INTO %s(id, u, w, x) VALUES (1, 1, 1, 0), (2, 2, 1, 0)",
              "2", "(1,1,1,0)(2,2,1,0)" },
            { "UPDATE %s SET x = 1", "2", "(1,1,1,1)(2,2,1,1)" },
            { "REPLACE INTO %s(id, u, w, x) VALUES (1, 3, 1, 2)", "1",
              "(1,3,1,2)(2,2,1,1)" },

            // a column without a value has the default
            { "REPLACE INTO %s(id, u, w) VALUES (1, 1, 1)", "1",
              "(1,1,1,5)(2,2,1,1)" },
            { "REPLACE %s(x, w, u, id) VALUES (6, 1, 1, 1)", "1",
              "(1,1,1,6)(2,2,1,1)" },

            // the other key
            { "REPLACE INTO %s(id, u, w, x) VALUES (3, 1, 1, 3)", "1",
              "(2,2,1,1)(3,1,1,3)" },
            { "REPLACE INTO %s(id, u, w, x) VALUES (1, 4, 1, 4)", "1",
              "(1,4,1,4)(2,2,1,1)(3,1,1,3)" },
            { "DELETE FROM %s WHERE id > 1", "2", "(1,4,1,4)" },

            // the keys of the deleted rows are free
            { "INSERT INTO %s(id, u, w, x) VALUES (2, 2, 1, 0)"
              + " ON DUPLICATE KEY UPDATE x = 9", "1", "(1,4,1,4)(2,2,1,0)" },
            { "INSERT INTO %s(id, u, w, x) VALUES (2, 7, 1, 0)"
              + " ON DUPLICATE KEY UPDATE x = x + 9", "1",
              "(1,4,1,4)(2,2,1,9)" },
            { "INSERT INTO %s(id, u, w, x) VALUES (7, 2, 1, 8)"
              + " ON DUPLICATE KEY UPDATE x = VALUES(x), u = 6", "1",
              "(1,4,1,4)(2,6,1,8)" },
            { "DELETE FROM %s WHERE id = 2", "1", "(1,4,1,4)" },
            { "INSERT IGNORE INTO %s(id, u, w, x) VALUES (2, 6, 1, 3)", "1",
              "(1,4,1,4)(2,6,1,3)" },
            { "INSERT IGNORE INTO %s(id, u, w, x) VALUES (2, 7, 7, 7),"
              + " (7, 6, 1, 7), (3, 3, 1, 7)", "1",
              "(1,4,1,4)(2,6,1,3)(3,3,1,7)" },

            // NULL is not a duplicate
            { "INSERT IGNORE INTO %s(id, u, w) VALUES (4, NULL, 1),"
              + " (5, NULL, 1), (6, NULL, NULL)", "3",
              "(1,4,1,4)(2,6,1,3)(3,3,1,7)(4,null,1,5)(5,null,1,5)"
              + "(6,null,null,5)" },
            { "DELETE FROM %s WHERE id > 2", "4", "(1,4,1,4)(2,6,1,3)" },
            { "REPLACE INTO %s(id, u, w) SELECT id + 1, NULL, NULL FROM %s",
              "2", "(1,4,1,4)(2,null,null,5)(3,null,null,5)" },
            { "INSERT INTO %s(id, u, w) SELECT id + 1, 1, id FROM %s"
              + " ON DUPLICATE KEY UPDATE x = 0", "3",
              "(1,4,1,4)(2,null,null,0)(3,null,null,0)(4,1,3,5)" },

            // the row of a statement is changed twice, or has two duplicates
            { "REPLACE INTO %s(id, x) VALUES (1, 1), (1, 2)", "27000",
              "(1,4,1,4)(2,null,null,0)(3,null,null,0)(4,1,3,5)" },
            { "REPLACE INTO %s(id, u, w) VALUES (1, 1, 3)", "23505",
              "(1,4,1,4)(2,null,null,0)(3,null,null,0)(4,1,3,5)" },
            { "INSERT INTO %s(id, u, w) VALUES (1, 1, 3)"
              + " ON DUPLICATE KEY UPDATE x = 8", "2",
              "(1,4,1,8)(2,null,null,0)(3,null,null,0)(4,1,3,8)" },

            // a subquery is evaluated for both rows
            { "INSERT INTO %s(id, x) VALUES (4, 10), (1, 20), (3, 30)"
              + " ON DUPLICATE KEY UPDATE x = VALUES(x)"
              + " + (SELECT COUNT(*) FROM %s z WHERE z.id < %s.id)"
              + " * (SELECT MAX(y.id) FROM %s y) + %s.id", "3",
              "(1,4,1,21)(2,null,null,0)(3,null,null,41)(4,1,3,26)" },
            { "INSERT INTO %s(id, x) SELECT z.id, z.x FROM %s z, %s y"
              + " WHERE z.id = 4 AND y.id = 1 ON DUPLICATE KEY UPDATE"
              + " x = (SELECT SUM(z.x) FROM %s z WHERE z.id < %s.id"
              + " AND z.x < VALUES(x)) - VALUES(x)", "1",
              "(1,4,1,21)(2,null,null,0)(3,null,null,41)(4,1,3,-5)" }
        };

        for (String model : models) {
            try (Connection c = open(); Statement s = c.createStatement()) {
                create(s, model);

                for (String[] test : tests) {
                    for (String table : new String[]{ "a", "b" }) {
                        String sql = test[0].replace("%s", table);

                        assertEquals(model + ' ' + sql, test[1],
                                     execute(s, sql));
                        assertEquals(model + ' ' + sql, test[2],
                                     rows(s, table));
                    }
                }
            }
        }
    }

    private static String value(Random random) {

        int i = random.nextInt(5);

        return i == 4
               ? "NULL"
               : String.valueOf(i);
    }

    private static String statement(Random random) {

        StringBuilder values = new StringBuilder();
        int           count  = 1 + random.nextInt(3);

        for (int i = 0; i < count; i++) {
            values.append(i == 0
                          ? "("
                          : ", (").append(random.nextInt(8)).append(", ")
                  .append(value(random)).append(", ").append(value(random))
                  .append(", ").append(random.nextInt(100)).append(')');
        }

        String rows = "INTO %s(id, u, w, x) VALUES " + values;

        switch (random.nextInt(11)) {

            case 0 :
                return "INSERT " + rows;

            case 1 :
                return "INSERT IGNORE " + rows;

            case 2 :
            case 3 :
                return "REPLACE " + rows;

            case 4 :
                return "INSERT " + rows
                       + " ON DUPLICATE KEY UPDATE x = x + VALUES(x)";

            case 5 :
                return "INSERT " + rows
                       + " ON DUPLICATE KEY UPDATE u = VALUES(u), w = "
                       + value(random);

            case 6 :
                return "UPDATE %s SET u = " + value(random) + ", w = "
                       + value(random) + " WHERE id = " + random.nextInt(8);

            case 7 :
                return "INSERT " + rows + " ON DUPLICATE KEY UPDATE x ="
                       + " CASE WHEN VALUES(u) > u THEN w ELSE VALUES(id) END,"
                       + " u = COALESCE(VALUES(w), id)";

            case 8 :
                return "INSERT " + rows + " ON DUPLICATE KEY UPDATE x ="
                       + " (SELECT COUNT(*) FROM %s z WHERE z.id < %s.id"
                       + " AND z.u <> %s.w) + VALUES(x)";

            case 9 :
                return "INSERT INTO %s(u, id, x, w)"
                       + " SELECT w, id + 1, u, x FROM %s WHERE id < "
                       + random.nextInt(4)
                       + " ON DUPLICATE KEY UPDATE w = VALUES(u) + id";

            default :
                return "DELETE FROM %s WHERE id = " + random.nextInt(8);
        }
    }

    /** the columns of the views are in another order */
    public void testViews() throws Exception {

        Random random = new Random(2);

        for (String model : models) {
            try (Connection c = open(); Statement s = c.createStatement()) {
                create(s, model);
                s.execute("CREATE TABLE p(id INT PRIMARY KEY, u INT, w INT,"
                          + " x INT DEFAULT 5, UNIQUE (u, w))");
                s.execute("CREATE VIEW v(k, x, w, u) AS"
                          + " SELECT id, x, w, u FROM p");
                s.execute("CREATE VIEW v1 AS SELECT x, u, w, id FROM p");
                s.execute("CREATE VIEW v2(w, u, id, x) AS"
                          + " SELECT w, u, k, x FROM v WHERE k >= 0");
                c.setAutoCommit(false);

                for (int i = 0; i < 1000; i++) {
                    String sql      = statement(random);
                    String message  = model + ' ' + i + ' ' + sql;
                    String expected = execute(s, sql.replace("%s", "a"));
                    String view     = random.nextBoolean()
                                      ? "v1"
                                      : "v2";

                    assertEquals(message, expected,
                                 execute(s, sql.replace("%s", view)));
                    assertEquals(message, rows(s, "a"), rows(s, "p"));

                    if (random.nextInt(4) == 0) {
                        if (random.nextBoolean()) {
                            c.commit();
                        } else {
                            c.rollback();
                        }
                    }
                }
            }
        }
    }

    public void testSpecialViews() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement()) {
            create(s, "LOCKS");
            s.execute("CREATE TABLE g(id INT PRIMARY KEY, x INT,"
                      + " y INT GENERATED ALWAYS AS (x * 2), r INT ARRAY)");
            s.execute("CREATE VIEW v(p, q, r, s) AS SELECT x, y, r, id FROM g");
            s.execute("CREATE VIEW checked(p, s) AS SELECT x, id FROM g"
                      + " WHERE x < 10 WITH CHECK OPTION");
            s.execute("CREATE VIEW computed(p, s) AS SELECT x + 1, id FROM g");
            s.execute("INSERT INTO v(p, r, s) VALUES (1, ARRAY[1, 2], 1)");

            // the first column of the view is not the first of the table
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO v(s, p) VALUES (?, ?)"
                    + " ON DUPLICATE KEY UPDATE p = p * ? + VALUES(p)")) {
                ps.setInt(1, 1);
                ps.setInt(2, 3);
                ps.setInt(3, 5);
                assertEquals(1, ps.executeUpdate());

                // the statement is compiled again
                s.execute("ALTER TABLE g ADD COLUMN n INT BEFORE id");
                assertEquals(1, ps.executeUpdate());
            }

            assertEquals("(1,43,86,ARRAY[1,2])", generated(s));
            assertEquals("1",
                         execute(s, "INSERT INTO v(s, p) VALUES (1, 1)"
                                 + " ON DUPLICATE KEY UPDATE r[s + 1]"
                                 + " = p, p = NULL"));
            assertEquals("(1,null,null,ARRAY[1,43])", generated(s));

            // refused as in the table
            for (String view : new String[]{ "v", "g" }) {
                String names = view.equals("v")
                               ? "(s, p) VALUES (1, 1)"
                               : "(id, x) VALUES (1, 1)";
                String name  = view.equals("v")
                               ? "q"
                               : "y";

                assertEquals("42513",
                             execute(s, "INSERT INTO " + view + names
                                     + " ON DUPLICATE KEY UPDATE " + name
                                     + " = 1"));
            }

            assertEquals("44000",
                         execute(s, "INSERT INTO checked(s, p) VALUES (1, 1)"
                                 + " ON DUPLICATE KEY UPDATE p = 9 + s"));
            assertEquals("1",
                         execute(s, "INSERT INTO checked(s, p) VALUES (1, 1)"
                                 + " ON DUPLICATE KEY UPDATE p = 8 + s"));
            assertEquals("44000",
                         execute(s, "REPLACE INTO checked(s, p)"
                                 + " VALUES (1, 10)"));
            assertEquals("42545",
                         execute(s, "INSERT INTO computed(s) VALUES (1)"
                                 + " ON DUPLICATE KEY UPDATE s = 2"));
            assertEquals("(1,9,18,ARRAY[1,43])", generated(s));

            // a trigger inserts the rows of the view, it has no key
            s.execute("CREATE VIEW t(p, s) AS SELECT x, id FROM g");
            s.execute("CREATE TRIGGER tr INSTEAD OF INSERT ON t"
                      + " REFERENCING NEW ROW AS n FOR EACH ROW"
                      + " INSERT INTO g(id, x) VALUES (n.s + 1, n.p)");
            assertEquals("1",
                         execute(s, "INSERT INTO t(s, p) VALUES (1, 1)"
                                 + " ON DUPLICATE KEY UPDATE p = 5"));
            assertEquals("(1,9,18,ARRAY[1,43])(2,1,2,null)", generated(s));
        }
    }

    private static String generated(Statement s) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("SELECT id, x, y, r FROM g"
                                           + " ORDER BY id")) {
            while (rs.next()) {
                sb.append('(').append(rs.getString(1)).append(',')
                  .append(rs.getString(2)).append(',').append(rs.getString(3))
                  .append(',').append(rs.getString(4)).append(')');
            }
        }

        return sb.toString();
    }

    public void testRandomStatements() throws Exception {

        Random random = new Random(1);

        for (String model : models) {
            try (Connection c = open(); Statement s = c.createStatement()) {
                create(s, model);
                c.setAutoCommit(false);

                for (int i = 0; i < 1000; i++) {
                    String sql      = statement(random);
                    String message  = model + ' ' + i + ' ' + sql;
                    String expected = execute(s, sql.replace("%s", "a"));

                    assertEquals(message, expected,
                                 execute(s, sql.replace("%s", "b")));
                    assertEquals(message, rows(s, "a"), rows(s, "b"));

                    if (random.nextInt(4) == 0) {
                        if (random.nextBoolean()) {
                            c.commit();
                        } else {
                            c.rollback();
                        }

                        assertEquals(message, rows(s, "a"), rows(s, "b"));
                    }
                }
            }
        }
    }

    /**
     * VALUES(column) in a subquery has the value of the row that is inserted.
     */
    public void testInsertedRowInSubquery() throws Exception {

        String[] expressions = {
            "(SELECT #x FROM o)", "(SELECT #x FROM o) + 0",
            "(SELECT n + #x FROM o)", "(SELECT n FROM o WHERE n > #x)",
            "(SELECT n FROM o WHERE n > #x) * 2 + #w",
            "(SELECT n + #x + %s.x FROM o) + %s.w",
            "(SELECT MAX(z.x) + #x FROM %s z WHERE z.id < #id)",
            "(SELECT MAX(z.x) FROM %s z WHERE z.id = #id) + #x",
            "(SELECT z.x FROM %s z WHERE z.id = #id)",
            "(SELECT SUM(z.x * #x) FROM %s z)", "(SELECT MAX(#x + n) FROM o)",
            "(SELECT COUNT(*) FROM %s z WHERE z.u = #u OR z.w < #w) + 0",
            "(SELECT COUNT(*) FROM %s z GROUP BY z.id HAVING z.id = #id)",
            "(SELECT SUM(z.x) FILTER (WHERE z.id < #id) FROM %s z)",
            "CASE WHEN EXISTS (SELECT 1 FROM o WHERE n < #x) THEN #id END",
            "CASE WHEN #x IN (SELECT n FROM o) THEN 3 ELSE #x END",
            "CASE WHEN #id IN (SELECT z.id - 1 FROM %s z WHERE z.x < #x)"
            + " THEN 3 ELSE 4 END",
            "CASE WHEN #x > ALL (SELECT z.x FROM %s z) THEN 3 ELSE 4 END",
            "CASE WHEN (#id, 9) IN (SELECT z.id, #x - 1 FROM %s z) THEN 1 END",
            "(SELECT (SELECT #x + n FROM o) FROM o) + 0",
            "(SELECT (SELECT #x + n + p.n FROM o) + %s.x FROM o p)",
            "(SELECT q.a FROM (SELECT #x + 7 FROM o) q(a))",
            "(SELECT q.a + #u FROM (SELECT x.a FROM (SELECT #x + 7 FROM o) x(a)"
            + ") q(a)) + 0", "(SELECT a FROM o, LATERAL (SELECT n + #x FROM o"
            + " p) q(a)) + 0", "(SELECT n FROM o UNION SELECT #x FROM o ORDER"
            + " BY 1 LIMIT 1)", "(SELECT z.id FROM %s z ORDER BY ABS(z.id -"
            + " #id), z.id LIMIT 1)", "(SELECT z.id FROM %s z ORDER BY #id +"
            + " #id * z.id DESC LIMIT 1)", "(SELECT DISTINCT #id FROM %s z"
            + " ORDER BY 1)", "(SELECT #id + 5 AS id FROM %s z ORDER BY id"
            + " LIMIT 1)", "(SELECT COUNT(*) + #id FROM %s z GROUP BY z.id"
            + " HAVING z.id = #id ORDER BY #id + 0)", "(SELECT COUNT(*) FROM %s"
            + " z WHERE z.id = 1 GROUP BY z.id, #x + 0)",
            "(SELECT p.n FROM o p JOIN %s z ON z.id = #id AND p.n > #x)",
            "(SELECT z.x FROM o LEFT JOIN %s z ON z.id = #id - 1)",
            "(WITH c(a) AS (SELECT n FROM o) SELECT a + #x"
            + " FROM c)", "CARDINALITY(ARRAY(SELECT 1 FROM %s z WHERE z.id <="
            + " #id))", "COALESCE((SELECT z.x FROM %s z WHERE z.id > #id + 5),"
            + " #x)"
        };
        String[] names = { "id", "u", "w", "x" };
        int[][]  rows  = { { 2, 5, 6, 10 }, { 1, 7, 8, 2 }, { 9, 9, 9, 9 } };

        try (Connection c = open(); Statement s = c.createStatement()) {
            create(s, "MVLOCKS");
            s.execute("CREATE TABLE o(n INT)");
            s.execute("INSERT INTO o VALUES (4)");
            s.execute("INSERT INTO a VALUES (1, 1, 1, 1), (2, 2, 1, 20), (3, 3,"
                      + " 1, 3)");
            s.execute("CREATE VIEW v(w, id, x, u) AS SELECT w, id, x, u FROM"
                      + " a");
            c.setAutoCommit(false);

            for (String table : new String[]{ "a", "v" }) {
                for (String expression : expressions) {
                    String update = " ON DUPLICATE KEY UPDATE x = "
                                    + expression.replace("%s", table);
                    String all    = "";

                    // the constants instead of the columns
                    for (int[] row : rows) {
                        String constant = update;
                        String values   = "(";

                        for (int i = 0; i < 4; i++) {
                            constant = constant.replaceAll("#" + names[i]
                                                           + "\\b",
                                                           "" + row[i]);
                            values   += (i == 0
                                         ? ""
                                         : ", ") + row[i];
                        }

                        values += ")";
                        all    += (all.isEmpty()
                                   ? ""
                                   : ", ") + values;

                        assertEquals(constant, "1",
                                     execute(s, "INSERT INTO " + table
                                             + "(id, u, w, x) VALUES " + values
                                             + constant));
                    }

                    String expected = rows(s, "a");

                    c.rollback();

                    update = update.replaceAll("#(\\w+)", "VALUES($1)");

                    for (String insert : new String[] {
                        "(id, u, w, x) VALUES " + all,
                        "(id, u, w, x) SELECT * FROM (VALUES " + all + ")"
                    }) {
                        String sql = "INSERT INTO " + table + insert + update;

                        // one statement does not see the changed rows
                        if (expression.contains("%s z")) {
                            for (int[] row : rows) {
                                s.execute("INSERT INTO a(id, u, w, x) VALUES ("
                                          + row[0] + ", " + row[1] + ", "
                                          + row[2] + ", " + row[3] + ")"
                                          + update.replace("v z", "a z")
                                                  .replace("v.", "a."));
                            }

                            assertEquals(sql, expected, rows(s, "a"));
                            c.rollback();
                            assertFalse(sql, execute(s, sql).startsWith("4"));
                        } else {
                            assertEquals(sql, "3", execute(s, sql));
                            assertEquals(sql, expected, rows(s, "a"));
                        }

                        c.rollback();
                    }
                }
            }

            // a column that is not in the table, and those of other tables
            for (String expression : new String[] {
                "VALUES(n)", "(SELECT VALUES(n) FROM o)",
                "(SELECT VALUES(n) + 1 FROM o) + 1", "(SELECT MAX(VALUES(n))"
                + " FROM o)", "(SELECT MAX(VALUES(x)) FROM o)",
                "(SELECT VALUES(z) FROM a z)"
            }) {
                assertEquals(expression, "42501",
                             execute(s, "INSERT INTO a VALUES (1, 1, 1, 1) ON"
                                     + " DUPLICATE KEY UPDATE x = "
                                     + expression));
            }

            assertEquals("42576",
                         execute(s, "INSERT INTO a VALUES (1, 1, 1, 1) ON"
                                 + " DUPLICATE KEY UPDATE x = (SELECT id FROM a"
                                 + " UNION SELECT n FROM o ORDER BY VALUES(id)"
                                 + " LIMIT 1)"));

            // the names of the columns are never those of the subquery
            s.execute("SET DATABASE SQL REFERENCES TRUE");

            String sql = "INSERT INTO a VALUES (2, 5, 6, 10) ON DUPLICATE KEY"
                         + " UPDATE x = (SELECT VALUES(x) + 1 FROM a z JOIN a y"
                         + " ON y.id = z.id WHERE z.id = VALUES(id)) + 0";

            assertEquals("1", execute(s, sql));
            assertEquals("(1,1,1,1)(2,2,1,11)(3,3,1,3)", rows(s, "a"));

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO a VALUES (?, 0, 0, ?) ON DUPLICATE KEY UPDATE"
                    + " x = (SELECT n * VALUES(x) + ? FROM o)")) {
                for (int i = 1; i <= 3; i++) {
                    ps.setInt(1, i);
                    ps.setInt(2, i * 10);
                    ps.setInt(3, i);
                    assertEquals(1, ps.executeUpdate());
                }
            }

            assertEquals("(1,1,1,41)(2,2,1,82)(3,3,1,123)", rows(s, "a"));
            c.commit();

            // stored in a routine and in a trigger
            s.execute("CREATE PROCEDURE p(i INT, y INT) MODIFIES SQL DATA"
                      + " INSERT INTO a VALUES (i, 0, 0, y) ON DUPLICATE KEY"
                      + " UPDATE x = (SELECT n + VALUES(x) + y FROM o)");
            s.execute("CREATE TRIGGER r AFTER INSERT ON o REFERENCING NEW AS n"
                      + " FOR EACH ROW INSERT INTO a VALUES (3, 0, 0, n.n) ON"
                      + " DUPLICATE KEY UPDATE x = (SELECT MAX(n) + VALUES(x) +"
                      + " a.x FROM o) + 0");
            s.execute("CALL p(1, 5)");
            assertEquals("(1,1,1,14)(2,2,1,82)(3,3,1,123)", rows(s, "a"));
            s.execute("INSERT INTO o VALUES (7)");
            assertEquals("(1,1,1,14)(2,2,1,82)(3,3,1,137)", rows(s, "a"));
        }
    }
}
