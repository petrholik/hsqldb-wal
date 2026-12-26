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

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.trigger.Trigger;

/**
 * The WHEN condition of a trigger. The rows for which a trigger is activated
 * must be those that a query with the same condition returns.
 */
@ForSubject(TriggerDef.class)
public class TriggerConditionTest extends TestCase {

    private static final String[] conditions = {
        "n.x > 2", "n.x IS NULL", "NOT (n.x BETWEEN 2 AND 3)",
        "n.x IN (1, 3)", "n.x NOT IN (1, 3)", "n.x IN (n.id, 7)",
        "(n.id, n.x) IN ((1, 1), (2, 3), (4, 5))",
        "n.x IN (SELECT i FROM f)", "n.x NOT IN (SELECT i FROM f)",
        "n.x = (SELECT MAX(i) FROM f)", "n.x < (SELECT COUNT(*) FROM f)",
        "EXISTS (SELECT 1 FROM f WHERE i = n.x)",
        "EXISTS (SELECT 1 FROM f WHERE i > 4)",
        "NOT EXISTS (SELECT 1 FROM f q WHERE q.i = n.x OR q.i = n.id)",
        "n.x = ANY (SELECT i FROM f)", "n.x >= ALL (SELECT i FROM f)",
        "n.x IN (SELECT i FROM f WHERE i IN (1, n.id))", "isodd(n.x)",
        "n.x = (SELECT MIN(i) FROM f WHERE isodd(i))",
        "CASE WHEN n.x IN (1, 2) THEN n.id = 1 ELSE n.id > 3 END"
    };

    private static final String ROWS =
        "(VALUES (1, 1), (2, 2), (3, 3), (4, 5), (5, NULL), (6, 1))";

    /** the triggers that were fired for the row with the id */
    private static final Set<String> fired =
        Collections.synchronizedSet(new TreeSet<>());

    public static class JavaTrigger implements Trigger {

        public void fire(
                int type,
                String triggerName,
                String tableName,
                String[] columnNames,
                Object[] oldRow,
                Object[] newRow) {
            fired.add(triggerName + " " + newRow[0]);
        }
    }

    private File   dir;
    private String url;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("trigger").toFile();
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

    public void testConditions() throws Exception {

        String java = " CALL \"" + JavaTrigger.class.getName() + "\"";

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement s = c.createStatement()) {
            create(s);

            for (int i = 0; i < conditions.length; i++) {
                String on = " ON t" + i + " REFERENCING NEW ROW AS n"
                            + " FOR EACH ROW ";
                String when = " WHEN (" + conditions[i] + ")";

                s.execute("CREATE TABLE t" + i
                          + "(id INT PRIMARY KEY, x INT, y INT)");
                s.execute("CREATE TRIGGER a" + i + " BEFORE INSERT" + on + when
                          + " SET n.y = 1");
                s.execute("CREATE TRIGGER b" + i + " AFTER INSERT" + on + when
                          + " INSERT INTO log VALUES ('insert', n.id)");
                s.execute("CREATE TRIGGER c" + i + " AFTER UPDATE" + on + when
                          + " INSERT INTO log VALUES ('update', n.id)");
                s.execute("CREATE TRIGGER d" + i + " AFTER DELETE"
                          + on.replace("NEW", "OLD") + when
                          + " INSERT INTO log VALUES ('delete', n.id)");
                s.execute("CREATE TRIGGER e" + i + " AFTER INSERT" + on + when
                          + java);
                s.execute("CREATE TRIGGER f" + i + " AFTER INSERT" + on
                          + "QUEUE 5" + when + java);
            }

            checkConditions(s);

            // the conditions use the present rows of the other table
            s.execute("DELETE FROM f WHERE i = 3");
            s.execute("INSERT INTO f VALUES (6, 0), (2, 0)");
            checkConditions(s);

            // and its present columns
            s.execute("ALTER TABLE f DROP COLUMN z");
            s.execute("ALTER TABLE f ADD COLUMN w INT DEFAULT 1 BEFORE i");
            checkConditions(s);
            s.execute("SHUTDOWN");
        }

        for (String shutdown : new String[]{ "SHUTDOWN SCRIPT",
                "SHUTDOWN IMMEDIATELY", "SHUTDOWN" }) {
            try (Connection c = DriverManager.getConnection(url, "SA", "");
                    Statement s = c.createStatement()) {
                checkConditions(s);
                s.execute(shutdown);
            }
        }
    }

    private static void create(Statement s) throws SQLException {

        s.execute("CREATE TABLE f(z INT, i INT)");
        s.execute("INSERT INTO f(i) VALUES (1), (3)");
        s.execute("CREATE TABLE log(a VARCHAR(9), b INT)");
        s.execute("CREATE FUNCTION isodd(p INT) RETURNS BOOLEAN"
                  + " RETURN 1 = MOD(p, 2)");
    }

    private static void checkConditions(Statement s) throws Exception {

        for (int i = 0; i < conditions.length; i++) {
            String expected = ids(s, "SELECT id FROM " + ROWS
                                     + " n(id, x) WHERE " + conditions[i]);
            String table = "t" + i;

            fired.clear();
            s.execute("INSERT INTO " + table + "(id, x) " + ROWS);
            assertEquals(conditions[i], expected,
                         ids(s, "SELECT id FROM " + table + " WHERE y = 1"));
            s.execute("UPDATE " + table + " SET y = 5");
            s.execute("DELETE FROM " + table);

            for (String log : new String[]{ "insert", "update", "delete" }) {
                assertEquals(log + " " + conditions[i], expected,
                             ids(s, "SELECT b FROM log WHERE a = '" + log
                                    + "'"));
            }

            s.execute("DELETE FROM log");

            TreeSet<String> names = new TreeSet<>();

            for (String id : expected.split(" ")) {
                if (!id.isEmpty()) {
                    names.add("E" + i + " " + id);
                    names.add("F" + i + " " + id);
                }
            }

            // the queue has its own thread
            for (int j = 0; j < 500 && fired.size() < names.size(); j++) {
                Thread.sleep(2);
            }

            if (names.size() == fired.size() && names.size() < 12) {
                Thread.sleep(2);
            }

            synchronized (fired) {
                assertEquals(conditions[i], names, fired);
            }
        }
    }

    private static String ids(Statement s, String sql) throws SQLException {

        TreeSet<Integer> ids = new TreeSet<>();
        int              n   = 0;

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                ids.add(rs.getInt(1));

                n++;
            }
        }

        assertEquals(sql, ids.size(), n);

        return ids.toString().replaceAll("[\\[,\\]]", "");
    }

    /** the objects that the condition uses belong to the trigger */
    public void testReferences() throws Exception {

        // the condition, and the object which is dropped
        String[][] objects = {
            { "EXISTS (SELECT 1 FROM f WHERE i = n.x)", "TABLE f" },
            { "n.x IN (SELECT i FROM f)", "TABLE f" },
            { "n.x IN (SELECT i FROM f)", "COLUMN" },
            { "n.x > (SELECT MAX(a) FROM v)", "VIEW v" },
            { "isodd(n.x)", "FUNCTION isodd" },
            { "n.x < CAST(n.id AS d)", "TYPE d" }
        };
        String[] actions = {
            "INSERT INTO log VALUES ('insert', n.id)",
            "CALL \"" + JavaTrigger.class.getName() + "\""
        };

        for (String[] object : objects) {
            for (String action : actions) {
                String drop = object[1].equals("COLUMN")
                              ? "ALTER TABLE f DROP COLUMN i"
                              : "DROP " + object[1];

                url = "jdbc:hsqldb:mem:triggerreferences";

                try (Connection c = DriverManager.getConnection(url, "SA", "");
                        Statement s = c.createStatement()) {
                    create(s);
                    s.execute("CREATE TABLE f2(a INT)");
                    s.execute("CREATE VIEW v AS SELECT a FROM f2");
                    s.execute("CREATE TYPE d AS INT");
                    s.execute("CREATE TABLE t(id INT, x INT)");
                    s.execute("CREATE TRIGGER tr AFTER INSERT ON t REFERENCING"
                              + " NEW ROW AS n FOR EACH ROW WHEN (" + object[0]
                              + ") " + action);

                    try {
                        s.execute(drop + " RESTRICT");
                        fail(drop + ": " + object[0]);
                    } catch (SQLException e) {
                        assertTrue(e.toString(),
                                   e.getSQLState().equals("42502")
                                   || e.getSQLState().equals("42536"));
                    }

                    s.execute("INSERT INTO t VALUES (1, 1)");
                    s.execute(drop + " CASCADE");
                    assertEquals("", triggers(s));
                    s.execute("INSERT INTO t VALUES (2, 1)");
                    s.execute("DROP TABLE t");
                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    private static String triggers(Statement s) throws SQLException {

        StringBuilder names = new StringBuilder();

        try (ResultSet rs = s.executeQuery(
                "SELECT TRIGGER_NAME FROM INFORMATION_SCHEMA.TRIGGERS")) {
            while (rs.next()) {
                names.append(rs.getString(1)).append(' ');
            }
        }

        return names.toString();
    }

    /** the names in the condition are those of the schema of the trigger */
    public void testSchema() throws Exception {

        String trigger = "CREATE TRIGGER s2.# AFTER INSERT ON s2.t REFERENCING"
                         + " NEW ROW AS n FOR EACH ROW"
                         + " WHEN (n.x IN (SELECT i FROM f)) ";

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA s2");
            s.execute("SET SCHEMA s2");
            create(s);
            s.execute("CREATE TABLE t(id INT, x INT)");
            s.execute("SET SCHEMA public");
            s.execute("CREATE TABLE f(i INT)");
            s.execute("INSERT INTO f VALUES (2)");
            s.execute(trigger.replace('#', 'a')
                      + "INSERT INTO log VALUES ('insert', n.id)");
            s.execute(trigger.replace('#', 'b')
                      + "CALL \"" + JavaTrigger.class.getName() + "\"");
            checkSchema(s);
            s.execute("SHUTDOWN");
        }

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement s = c.createStatement()) {
            checkSchema(s);
            s.execute("SHUTDOWN");
        }
    }

    private static void checkSchema(Statement s) throws SQLException {

        fired.clear();
        s.execute("INSERT INTO s2.t VALUES (1, 1), (2, 2), (3, 3)");
        assertEquals("1 3", ids(s, "SELECT b FROM s2.log"));
        assertEquals("[B 1, B 3]", fired.toString());
        s.execute("DELETE FROM s2.log");
    }

    /** a condition that fails ends only the statement */
    public void testError() throws Exception {

        String[] actions = {
            "INSERT INTO log VALUES ('insert', n.id)",
            "CALL \"" + JavaTrigger.class.getName() + "\""
        };

        for (String action : actions) {
            url = "jdbc:hsqldb:mem:triggererror";

            try (Connection c = DriverManager.getConnection(url, "SA", "");
                    Statement s = c.createStatement()) {
                create(s);
                s.execute("CREATE TABLE t(id INT, x INT)");
                s.execute("CREATE TRIGGER tr AFTER INSERT ON t REFERENCING NEW"
                          + " ROW AS n FOR EACH ROW WHEN (10 / n.x > 2) "
                          + action);
                c.setAutoCommit(false);
                s.execute("INSERT INTO t VALUES (1, 1)");

                for (int i = 0; i < 3; i++) {
                    try {
                        s.execute("INSERT INTO t VALUES (2, 1), (3, 0)");
                        fail();
                    } catch (SQLException e) {
                        assertEquals("22012", e.getSQLState());
                    }
                }

                assertEquals("1", ids(s, "SELECT id FROM t"));
                s.execute("INSERT INTO t VALUES (4, 1)");
                c.commit();
                assertEquals("1 4", ids(s, "SELECT id FROM t"));

                // was refused, because the session was still in the trigger
                s.execute("CREATE TABLE t2(id INT)");
                s.execute("SHUTDOWN");
            }
        }
    }

    /** the tables of the condition are locked as those of the statement */
    public void testLocks() throws Exception {

        String[] changes = {
            "INSERT INTO t VALUES (5, 1)", "UPDATE t SET x = 1",
            "DELETE FROM t",
            "MERGE INTO t USING (VALUES (5)) v(a) ON t.id = v.a"
            + " WHEN NOT MATCHED THEN INSERT VALUES (a, 1)"
        };
        String[] actions = {
            "INSERT INTO log VALUES ('insert', n.id)",
            "CALL \"" + JavaTrigger.class.getName() + "\""
        };

        for (String action : actions) {
            url = "jdbc:hsqldb:mem:triggerlocks";

            ExecutorService executor = Executors.newSingleThreadExecutor();

            try (Connection c = DriverManager.getConnection(url, "SA", "");
                    Statement s = c.createStatement();
                    Connection other = DriverManager.getConnection(url, "SA",
                        "");
                    Statement change = other.createStatement();
                    Connection third = DriverManager.getConnection(url, "SA",
                        "");
                    Statement st = third.createStatement()) {
                create(s);
                s.execute("CREATE TABLE t(id INT, x INT)");

                for (String event : new String[]{ "INSERT", "UPDATE",
                        "DELETE" }) {
                    s.execute("CREATE TRIGGER t" + event + " BEFORE " + event
                              + " ON t REFERENCING "
                              + (event.equals("DELETE")
                                 ? "OLD"
                                 : "NEW") + " ROW AS n FOR EACH ROW"
                              + " WHEN (n.x IN (SELECT i FROM f)) "
                              + (action.startsWith("CALL")
                                 ? action
                                 : "SIGNAL SQLSTATE '45000'"));
                }

                s.execute("SET DATABASE REFERENTIAL INTEGRITY FALSE");
                s.execute("INSERT INTO t VALUES (1, 7)");
                s.execute("SET DATABASE REFERENTIAL INTEGRITY TRUE");
                c.setAutoCommit(false);
                other.setAutoCommit(false);

                for (String sql : changes) {
                    change.execute("DELETE FROM f");

                    Future<Integer> result = executor.submit(
                        () -> s.executeUpdate(sql));

                    for (int i = 0; ids(st, "SELECT LATCH_COUNT FROM"
                            + " INFORMATION_SCHEMA.SYSTEM_SESSIONS WHERE"
                            + " LATCH_COUNT > 0").isEmpty(); i++) {
                        assertTrue(sql + " does not wait", i < 500);
                        assertFalse(sql + " does not wait", result.isDone());
                        Thread.sleep(2);
                    }

                    other.rollback();

                    try {
                        assertEquals(1, result.get().intValue());
                    } catch (java.util.concurrent.ExecutionException e) {
                        assertEquals("45000", ((SQLException) e.getCause())
                            .getSQLState());
                    }

                    c.rollback();
                }

                st.execute("SHUTDOWN");
            } finally {
                executor.shutdownNow();
            }
        }
    }

    /** QUEUE and NOWAIT are accepted before and after WHEN */
    public void testQueue() throws Exception {

        String   when    = "WHEN (n.id > 1) ";
        String[] options = {
            when, "QUEUE 5 " + when, when + "QUEUE 5 ", when + "QUEUE 0 ",
            "QUEUE 7 NOWAIT " + when, when + "QUEUE 7 NOWAIT ",
            "QUEUE 7 " + when + "NOWAIT ", "QUEUE 5 ", "QUEUE 7 NOWAIT ", ""
        };
        String   expected = null;

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement s = c.createStatement()) {
            for (int i = 0; i < options.length; i++) {
                s.execute("CREATE TABLE t" + i + "(id INT PRIMARY KEY)");
                s.execute("CREATE TRIGGER tr" + i + " AFTER INSERT ON t" + i
                          + " REFERENCING NEW ROW AS n FOR EACH ROW "
                          + options[i] + "CALL \"" + JavaTrigger.class.getName()
                          + "\"");
            }

            expected = script(s);

            s.execute("SHUTDOWN");
        }

        for (int i = 0; i < 2; i++) {
            try (Connection c = DriverManager.getConnection(url, "SA", "");
                    Statement s = c.createStatement()) {
                assertEquals(expected, script(s));
                s.execute("SHUTDOWN SCRIPT");
            }
        }
    }

    /** the triggers in the script */
    private static String script(Statement s) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("SCRIPT")) {
            while (rs.next()) {
                if (rs.getString(1).startsWith("CREATE TRIGGER")) {
                    sb.append(rs.getString(1)).append('\n');
                }
            }
        }

        assertTrue(sb.toString(),
                   sb.indexOf("TR5") > 0 && sb.indexOf("QUEUE 7 NOWAIT") > 0);

        return sb.toString();
    }
}
