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
 * SET TABLE ... READ ONLY. The rows of the table must not be changed in any
 * way until it is set to READ WRITE again.
 */
@ForSubject(Table.class)
public class ReadOnlyTableTest extends TestCase {

    // # is the table that is read only
    private static final String[] changes = {
        "INSERT INTO # VALUES (9, 1, 9)", "INSERT INTO #(id, x) VALUES (9, 9)",
        "INSERT INTO # SELECT id + 10, pid, x FROM #",
        "UPDATE # SET x = 9", "UPDATE # SET x = 9 WHERE id = 1",
        "DELETE FROM #", "DELETE FROM # WHERE id = 1",
        "MERGE INTO # USING (VALUES (1)) s(a) ON id = a"
        + " WHEN MATCHED THEN DELETE",
        "MERGE INTO # USING (VALUES (9)) s(a) ON id = a"
        + " WHEN NOT MATCHED THEN INSERT (id) VALUES (a)",
        "TRUNCATE TABLE #", "TRUNCATE TABLE # RESTART IDENTITY",
        "TRUNCATE TABLE # AND COMMIT", "TRUNCATE TABLE # AND COMMIT NO CHECK",
        "TRUNCATE SCHEMA public AND COMMIT",
        "TRUNCATE SCHEMA public AND COMMIT NO CHECK",
        "ALTER TABLE # ADD COLUMN y INT DEFAULT 1",

        // other statements that change the table
        "CALL change()", "INSERT INTO log VALUES (1)",
        "INSERT INTO log VALUES (2)", "INSERT INTO log VALUES (3)",
        "DELETE FROM p WHERE id = 1", "UPDATE p SET id = 7 WHERE id = 1",
        "DELETE FROM p", "UPDATE p SET id = id + 1"
    };

    // that do not change its rows
    private static final String[] others = {
        "DELETE FROM p WHERE id = 3", "UPDATE p SET id = 8 WHERE id = 3",
        "UPDATE p SET x = 9", "INSERT INTO p VALUES (9, 9)",
        "INSERT INTO log VALUES (4)", "UPDATE log SET a = 9"
    };

    //
    private File   dir;
    private String url;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("readonly").toFile();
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

        s.execute("CREATE TABLE p(id INT PRIMARY KEY, x INT)");
        s.execute("CREATE " + type + " TABLE c(id INT PRIMARY KEY, pid INT"
                  + " DEFAULT 2 REFERENCES p ON UPDATE " + action
                  + " ON DELETE " + action + ", x INT)");
        s.execute("CREATE TABLE log(a INT)");
        s.execute("CREATE PROCEDURE change() MODIFIES SQL DATA"
                  + " UPDATE c SET x = 7");
        s.execute("CREATE TRIGGER t1 AFTER INSERT ON log"
                  + " REFERENCING NEW AS n FOR EACH ROW WHEN (n.a = 1)"
                  + " INSERT INTO c VALUES (20, 2, 2)");
        s.execute("CREATE TRIGGER t2 AFTER INSERT ON log"
                  + " REFERENCING NEW AS n FOR EACH ROW WHEN (n.a = 2)"
                  + " UPDATE c SET x = 20");
        s.execute("CREATE TRIGGER t3 AFTER INSERT ON log"
                  + " REFERENCING NEW AS n FOR EACH ROW WHEN (n.a = 3)"
                  + " DELETE FROM c");
        s.execute("INSERT INTO p VALUES (1, 1), (2, 2), (3, 3)");
        s.execute("INSERT INTO c VALUES (1, 1, 1), (2, 2, 2)");
    }

    private static String rows(Statement s) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(
                "SELECT id, pid, x FROM c ORDER BY id")) {
            while (rs.next()) {
                sb.append('(').append(rs.getString(1)).append(' ')
                  .append(rs.getString(2)).append(' ')
                  .append(rs.getString(3)).append(')');
            }
        }

        return sb.toString();
    }

    private static void checkRefused(Statement s, String sql) {

        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertTrue(sql + ' ' + e, e.getMessage().contains("read only"));
        }
    }

    public void testChanges() throws Exception {

        String rows = "(1 1 1)(2 2 2)";

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            for (String action : new String[]{ "CASCADE", "SET NULL",
                    "SET DEFAULT" }) {
                String message = type + ' ' + action;

                try (Connection c = open(); Statement s = c.createStatement()) {
                    create(s, type, action);

                    try (PreparedStatement update = c.prepareStatement(
                            "UPDATE c SET x = ?");
                            CallableStatement call =
                                c.prepareCall("CALL change()");
                            PreparedStatement delete = c.prepareStatement(
                                "DELETE FROM p WHERE id = ?")) {
                        s.execute("SET TABLE c READ ONLY");
                        assertPrepared(update, 5);
                        assertPrepared(call, 0);
                        assertPrepared(delete, 1);
                    }

                    check(c, s, message, rows);
                    s.execute("SHUTDOWN IMMEDIATELY");
                }

                // from the log and from the script
                for (String shutdown : new String[]{ "SHUTDOWN",
                        "SHUTDOWN COMPACT", "SHUTDOWN SCRIPT" }) {
                    try (Connection c = open();
                            Statement s = c.createStatement()) {
                        check(c, s, message, rows);
                        s.execute(shutdown);
                    }
                }

                try (Connection c = open(); Statement s = c.createStatement()) {
                    check(c, s, message, rows);
                    s.execute("SET TABLE c READ WRITE");
                    c.setAutoCommit(false);

                    for (String change : changes) {
                        if (change.contains("COMMIT")
                                || change.contains("ALTER")) {
                            continue;
                        }

                        // removes the parent of the default
                        if (action.equals("SET DEFAULT")
                                && (change.equals("DELETE FROM p")
                                    || change.contains("id + 1"))) {
                            continue;
                        }

                        if (change.equals("INSERT INTO # VALUES (9, 1, 9)")
                                || !change.contains("INSERT INTO #")) {
                            s.execute(change.replace("#", "c"));
                            assertFalse(message + ' ' + change,
                                        rows.equals(rows(s)));
                            c.rollback();
                        }
                    }

                    s.execute("INSERT INTO log VALUES (1)");
                    assertEquals(message, rows + "(20 2 2)", rows(s));
                    s.execute("DROP SCHEMA PUBLIC CASCADE");
                }
            }
        }
    }

    private static void assertPrepared(PreparedStatement s, int value) {

        try {
            if (value > 0) {
                s.setInt(1, value);
            }

            s.execute();
            fail();
        } catch (SQLException e) {

            // or the statement cannot be prepared again
            assertTrue(e.toString(), e.getMessage().contains("read only")
                       || e.getSQLState().equals("07502"));
        }
    }

    private static void check(
            Connection c,
            Statement s,
            String message,
            String rows)
            throws SQLException {

        for (String change : changes) {
            checkRefused(s, change.replace("#", "c"));
            assertEquals(message + ' ' + change, rows, rows(s));
        }

        try (Statement u = c.createStatement(ResultSet.TYPE_SCROLL_INSENSITIVE,
                                             ResultSet.CONCUR_UPDATABLE);
                ResultSet rs = u.executeQuery("SELECT * FROM c")) {
            rs.next();

            try {
                rs.updateInt(3, 9);
                rs.updateRow();
                fail(message);
            } catch (SQLException e) {
                assertEquals(message, rows, rows(s));
            }
        }

        c.setAutoCommit(false);

        for (String other : others) {
            s.execute(other);
            assertEquals(message + ' ' + other, rows, rows(s));
            c.rollback();
        }

        c.setAutoCommit(true);
    }

    /** the parent of a foreign key is read only */
    public void testParent() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement()) {
            create(s, "MEMORY", "CASCADE");
            s.execute("SET TABLE p READ ONLY");
            checkRefused(s, "DELETE FROM p WHERE id = 3");
            checkRefused(s, "UPDATE p SET id = 7 WHERE id = 1");
            checkRefused(s, "TRUNCATE SCHEMA public AND COMMIT");
            s.execute("INSERT INTO c VALUES (3, 3, 3)");
            s.execute("DELETE FROM c WHERE id = 1");
            s.execute("UPDATE c SET pid = 1 WHERE id = 2");
            assertEquals("(2 1 2)(3 3 3)", rows(s));

            try {
                s.execute("INSERT INTO c VALUES (4, 4, 4)");
                fail();
            } catch (SQLException e) {
                assertEquals("23503", e.getSQLState());
            }

            s.execute("TRUNCATE TABLE c AND COMMIT");
            assertEquals("", rows(s));
            s.execute("DROP TABLE p CASCADE");
            s.execute("SHUTDOWN");
        }
    }

    /** a table that references itself, and the historic rows */
    public void testSystemVersioned() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE c(id INT PRIMARY KEY, pid INT REFERENCES c"
                      + " ON DELETE CASCADE, x INT, s TIMESTAMP(6) WITH TIME"
                      + " ZONE GENERATED ALWAYS AS ROW START, e TIMESTAMP(6)"
                      + " WITH TIME ZONE GENERATED ALWAYS AS ROW END,"
                      + " PERIOD FOR SYSTEM_TIME(s, e)) WITH SYSTEM VERSIONING");
            s.execute("INSERT INTO c(id, pid, x) VALUES (1, NULL, 1),"
                      + " (2, 1, 1)");
            s.execute("UPDATE c SET x = 2");
            s.execute("SET TABLE c READ ONLY");
            checkRefused(s, "DELETE FROM c WHERE id = 1");
            checkRefused(s, "TRUNCATE TABLE c VERSIONING TO CURRENT_TIMESTAMP");
            assertEquals("(1 null 2)(2 1 2)", rows(s));
            s.execute("SET TABLE c READ WRITE");
            s.execute("DELETE FROM c WHERE id = 1");
            assertEquals("", rows(s));
            s.execute("SHUTDOWN");
        }
    }
}
