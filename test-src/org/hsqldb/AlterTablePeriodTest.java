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

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * ALTER TABLE that adds and drops the period and the system versioning of a
 * table which is used by foreign keys, views, routines and triggers.
 */
@ForSubject(TablePeriodWorks.class)
public class AlterTablePeriodTest extends TestCase {

    private static final String PERIOD =
        " ADD PERIOD FOR SYSTEM_TIME(s, e)"
        + " ADD COLUMN s TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW"
        + " START ADD COLUMN e TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS"
        + " ROW END";
    private static final String[] changes = {
        "ALTER TABLE %s" + PERIOD, "ALTER TABLE %s ADD SYSTEM VERSIONING",
        "ALTER TABLE %s DROP SYSTEM VERSIONING",
        "ALTER TABLE %s DROP PERIOD FOR SYSTEM_TIME"
    };

    /** each with the query that has the same result */
    private static final String[][] queries = {
        { "SELECT * FROM v1", "SELECT id, x FROM p" },
        { "SELECT * FROM v2", "SELECT x, id FROM p WHERE id > 1" },
        { "SELECT * FROM v3", "SELECT COUNT(*), SUM(x) FROM p" },
        { "SELECT * FROM v4",
          "SELECT p.id, c.id FROM p LEFT JOIN c ON p.id = pid" },
        { "SELECT * FROM v5",
          "SELECT id FROM c WHERE pid IN (SELECT id FROM p WHERE x > 0)" },
        { "SELECT f1() FROM (VALUES (0))", "SELECT COUNT(*) FROM p" },
        { "SELECT * FROM TABLE(f2())", "SELECT id FROM p" }
    };

    private File   dir;
    private String url;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("period").toFile();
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

    private static void create(
            Statement s,
            String type,
            String action)
            throws SQLException {

        s.execute("CREATE " + type + " TABLE p(id INT PRIMARY KEY, x INT)");
        s.execute("CREATE " + type + " TABLE c(id INT PRIMARY KEY,"
                  + " pid INT REFERENCES p" + action + ")");
        s.execute("CREATE TABLE log(n INT)");
        s.execute("CREATE VIEW v1 AS SELECT id, x FROM p");
        s.execute("CREATE VIEW v2(b, a) AS SELECT x, id FROM v1 WHERE id > 1");
        s.execute("CREATE VIEW v3 AS SELECT COUNT(*) AS n, SUM(x) AS x FROM p");
        s.execute("CREATE VIEW v4 AS SELECT p.id, c.id AS c FROM p"
                  + " LEFT JOIN c ON p.id = pid");
        s.execute("CREATE VIEW v5 AS SELECT id FROM c"
                  + " WHERE pid IN (SELECT id FROM p WHERE x > 0)");
        s.execute("CREATE FUNCTION f1() RETURNS INT READS SQL DATA"
                  + " RETURN (SELECT COUNT(*) FROM p)");
        s.execute("CREATE FUNCTION f2() RETURNS TABLE(i INT) READS SQL DATA"
                  + " RETURN TABLE(SELECT id FROM p)");
        s.execute("CREATE PROCEDURE p1() MODIFIES SQL DATA"
                  + " UPDATE p SET x = x + 1");
        s.execute("CREATE TRIGGER t1 AFTER UPDATE ON p REFERENCING NEW AS n"
                  + " FOR EACH ROW INSERT INTO log"
                  + " SELECT COUNT(*) FROM p WHERE id = n.id");
        s.execute("INSERT INTO p(id, x) VALUES (1, 1), (2, 2), (3, 3), (4, 4)");
        s.execute("INSERT INTO c(id, pid) VALUES (1, 1), (2, 2), (3, 2)");
    }

    private static String rows(Statement s, String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql + (sql.startsWith("SELECT f")
                ? ""
                : " ORDER BY 1, 1"))) {
            while (rs.next()) {
                sb.append('(');

                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append(' ');
                }

                sb.append(')');
            }
        }

        return sb.toString();
    }

    private static void execute(Statement s, String sql, String state) {

        try {
            s.execute(sql);
            assertNull(sql, state);
        } catch (SQLException e) {
            assertEquals(sql + ' ' + e, state, e.getSQLState());
        }
    }

    /**
     * Changes the rows and checks everything that depends on the tables.
     *
     * @param id a new key in each call
     */
    private static void check(
            Connection c,
            PreparedStatement select,
            String message,
            int id,
            boolean cascade)
            throws SQLException {

        try (Statement s = c.createStatement()) {
            s.execute("INSERT INTO p(id, x) VALUES (" + id + ", 1), ("
                      + (id + 1) + ", 1), (" + (id + 2) + ", 1)");
            s.execute("INSERT INTO c(id, pid) VALUES (" + id + ", " + id
                      + ")");
            execute(s, "INSERT INTO c(id, pid) VALUES (0, 0)", "23503");
            execute(s, "UPDATE c SET pid = 0 WHERE id = " + id, "23503");
            execute(s, "DELETE FROM p WHERE id = " + id, cascade
                    ? null
                    : "23504");
            s.execute("UPDATE p SET x = x + 1 WHERE id = " + (id + 1));
            s.execute("DELETE FROM p WHERE id = " + (id + 2));
            s.execute("UPDATE v1 SET x = x + 1 WHERE id = " + (id + 1));
            s.execute("DELETE FROM log");

            try (CallableStatement call = c.prepareCall("CALL p1()")) {
                call.execute();
            }

            // one for each row of the table
            assertEquals(message, rows(s, "SELECT COUNT(*), 1 FROM p"),
                         rows(s, "SELECT COUNT(*), MAX(n) FROM log"));
            assertEquals(message, "(" + (id + 1) + " 4 )",
                         rows(s, "SELECT id, x FROM p WHERE id > " + id));

            for (String[] query : queries) {
                assertEquals(message + ' ' + query[0], rows(s, query[1]),
                             rows(s, query[0]));
            }

            try (ResultSet rs = select.executeQuery()) {
                rs.next();
                assertEquals(message, rows(s, "SELECT COUNT(*) FROM p"),
                             "(" + rs.getString(1) + " )");
            }
        }
    }

    public void testDependentObjects() throws Exception {

        int id = 10;

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            for (String action : new String[]{ "", " ON DELETE CASCADE" }) {
                for (String table : new String[]{ "p", "c" }) {
                    try (Connection c = open();
                            Statement s = c.createStatement()) {
                        create(s, type, action);
                    }

                    for (String change : changes) {
                        String message = type + action + ' ' + table + ' '
                                         + change;

                        try (Connection c = open();
                                Statement s = c.createStatement();
                                PreparedStatement select = c.prepareStatement(
                                    "SELECT COUNT(*) FROM p")) {
                            check(c, select, message, id += 10,
                                  !action.isEmpty());

                            String rows = rows(s, "SELECT id, x FROM p");

                            s.execute(String.format(change, table));
                            assertEquals(message, rows,
                                         rows(s, "SELECT id, x FROM v1"));
                            check(c, select, message, id += 10,
                                  !action.isEmpty());
                            s.execute("SHUTDOWN IMMEDIATELY");
                        }

                        try (Connection c = open();
                                Statement s = c.createStatement();
                                PreparedStatement select = c.prepareStatement(
                                    "SELECT COUNT(*) FROM p")) {
                            check(c, select, message, id += 10,
                                  !action.isEmpty());
                            s.execute("SHUTDOWN");
                        }
                    }

                    try (Connection c = open();
                            Statement s = c.createStatement()) {
                        s.execute("DROP SCHEMA PUBLIC CASCADE");
                    }
                }
            }
        }
    }

    /** objects that use the period or its columns */
    public void testReferences() throws Exception {

        String[][] tests = {

            // the object, and the changes that it does not allow
            { "CREATE VIEW v AS SELECT id, s FROM t", "3" },
            { "CREATE VIEW v AS SELECT id, e FROM t", "3" },
            { "CREATE VIEW v AS SELECT id FROM t WHERE e > CURRENT_TIMESTAMP",
              "3" },
            { "CREATE VIEW v AS SELECT id FROM t FOR SYSTEM_TIME AS OF"
              + " CURRENT_TIMESTAMP", "2, 3" },
            { "CREATE VIEW v AS SELECT id FROM t", "" },
            { "CREATE FUNCTION v() RETURNS INT READS SQL DATA"
              + " RETURN (SELECT MAX(id) FROM t WHERE s IS NOT NULL)", "3" },
            { "CREATE FUNCTION v() RETURNS INT READS SQL DATA"
              + " RETURN (SELECT MAX(id) FROM t FOR SYSTEM_TIME AS OF"
              + " CURRENT_TIMESTAMP)", "2, 3" }
        };

        for (String[] test : tests) {
            try (Connection c = open(); Statement s = c.createStatement()) {
                s.execute("CREATE TABLE t(id INT PRIMARY KEY)");
                s.execute(String.format(changes[0], "t"));
                s.execute(String.format(changes[1], "t"));
                s.execute("INSERT INTO t(id) VALUES (1), (2)");
                s.execute(test[0]);

                boolean isView = test[0].contains("VIEW");
                String  query  = isView
                                 ? "SELECT id FROM v"
                                 : "SELECT v() FROM (VALUES (0))";
                String  rows   = rows(s, query);

                execute(s, String.format(changes[3], "t"), "42518");
                execute(s, String.format(changes[2], "t"),
                        test[1].contains("2")
                        ? "42502"
                        : null);
                assertEquals(rows, rows(s, query));

                if (!test[1].contains("2")) {
                    execute(s, String.format(changes[3], "t"),
                            test[1].contains("3")
                            ? "42502"
                            : null);
                    assertEquals(rows, rows(s, query));
                }

                s.execute(isView
                          ? "DROP VIEW v"
                          : "DROP FUNCTION v");

                if (test[1].contains("2")) {
                    execute(s, String.format(changes[2], "t"), null);
                }

                if (test[1].contains("3")) {
                    execute(s, String.format(changes[3], "t"), null);
                }

                assertEquals("(1 )(2 )", rows(s, "SELECT * FROM t"));
                s.execute("DROP TABLE t");
            }
        }
    }
}
