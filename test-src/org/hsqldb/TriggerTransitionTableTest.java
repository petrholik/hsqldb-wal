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
import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.trigger.Trigger;

/**
 * The names for the tables with the old and the new rows of a trigger. They are
 * kept when the database is opened, and cannot be used in the action.
 */
@ForSubject(TriggerDef.class)
public class TriggerTransitionTableTest extends TestCase {

    // the clause, and the names of the old and the new table
    private static final String[][] names = {
        { "OLD TABLE AS ot", "OT", null }, { "OLD TABLE ot", "OT", null },
        { "OLD TABLE \"ot\"", "ot", null }, { "NEW TABLE AS nt", null, "NT" },
        { "NEW TABLE nt", null, "NT" },
        { "NEW TABLE AS \"new \"\" rows\"", null, "new \" rows" },
        { "OLD TABLE AS ot NEW TABLE AS nt", "OT", "NT" },
        { "NEW TABLE AS nt OLD TABLE AS ot", "OT", "NT" },
        { "NEW TABLE \"select\" OLD TABLE \"Insert\"", "Insert", "select" },
        { "OLD TABLE AS \"OT\" NEW TABLE nt", "OT", "NT" },
        { "OLD TABLE t NEW TABLE log", "T", "LOG" }
    };
    private static final String[] events = { "INSERT", "UPDATE", "UPDATE OF x",
                                             "DELETE" };
    private static final String[] options = {
        " ", " FOR EACH STATEMENT ", " WHEN (1 = 1) ",
        " FOR EACH STATEMENT WHEN (EXISTS (SELECT 1 FROM f)) "
    };

    public static class JavaTrigger implements Trigger {

        static final List<String> fired = new ArrayList<>();

        public void fire(
                int type,
                String triggerName,
                String tableName,
                String[] columnNames,
                Object[] oldRow,
                Object[] newRow) {
            fired.add(triggerName);
        }
    }

    private File   dir;
    private String url;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("trigger").toFile();
        url = "jdbc:hsqldb:file:" + dir + "/db";
    }

    protected void tearDown() {

        File[] files = dir.listFiles();

        for (File file : files) {
            file.delete();
        }

        dir.delete();
    }

    private static List<String> rows(Statement s, String sql)
            throws SQLException {

        List<String> list = new ArrayList<>();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                StringBuilder sb = new StringBuilder();

                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(i == count
                                                      ? ""
                                                      : ", ");
                }

                list.add(sb.toString());
            }
        }

        return list;
    }

    public void testNames() throws Exception {

        List<String> expected = new ArrayList<>();
        List<String> triggers = new ArrayList<>();
        String       java     = "CALL \"" + JavaTrigger.class.getName() + "\"";

        JavaTrigger.fired.clear();

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement s = c.createStatement()) {
            s.execute("CREATE TABLE f(i INT)");
            s.execute("INSERT INTO f VALUES 1");
            s.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT)");
            s.execute("CREATE TABLE log(s VARCHAR(20))");

            for (String event : events) {
                for (String[] name : names) {
                    if (event.equals("INSERT") && name[1] != null
                            || event.equals("DELETE") && name[2] != null) {
                        continue;
                    }

                    for (String option : options) {
                        for (int i = 0; i < 2; i++) {
                            String trigger = "TR" + (1000 + triggers.size());

                            s.execute("CREATE TRIGGER " + trigger + " AFTER "
                                      + event + " ON t REFERENCING " + name[0]
                                      + option
                                      + (i == 0
                                         ? java
                                         : "INSERT INTO log VALUES '" + trigger
                                           + "'"));
                            triggers.add((i == 0
                                          ? "J "
                                          : "S ") + event.charAt(0) + trigger);
                            expected.add(trigger + ", " + name[1] + ", "
                                         + name[2] + ", STATEMENT");
                        }
                    }
                }
            }

            check(s, expected, triggers);
            s.execute("SHUTDOWN IMMEDIATELY");
        }

        // the statements in the log and in the script
        for (String close : new String[]{ "SHUTDOWN", "SHUTDOWN SCRIPT",
                                          "SHUTDOWN" }) {
            try (Connection c = DriverManager.getConnection(url, "SA", "");
                    Statement s = c.createStatement()) {
                check(s, expected, triggers);
                s.execute(close);
            }
        }
    }

    private static void check(
            Statement s,
            List<String> expected,
            List<String> triggers)
            throws SQLException {

        assertEquals(expected,
                     rows(s, "SELECT trigger_name, action_reference_old_table,"
                          + " action_reference_new_table, action_orientation"
                          + " FROM information_schema.triggers"
                          + " ORDER BY trigger_name"));

        String[] changes = { "INSERT INTO t VALUES (1, 1), (2, 2)",
                             "UPDATE t SET x = 3", "DELETE FROM t" };

        for (String change : changes) {
            List<String> java = new ArrayList<>();
            List<String> sql  = new ArrayList<>();

            for (String trigger : triggers) {
                if (trigger.charAt(2) == change.charAt(0)) {
                    (trigger.charAt(0) == 'J'
                     ? java
                     : sql).add(trigger.substring(3));
                }
            }

            JavaTrigger.fired.clear();
            s.execute("DELETE FROM log");
            assertEquals(2, s.executeUpdate(change));
            assertEquals(change, sql, rows(s, "SELECT s FROM log ORDER BY s"));
            assertEquals(change, java, JavaTrigger.fired);
        }
    }

    /** a trigger that would fail for each change of the table is not created */
    public void testErrors() throws Exception {

        String   insert = "AFTER INSERT ON t REFERENCING NEW TABLE AS nt ";
        String   update = "AFTER UPDATE ON t REFERENCING ";
        String   log    = " INSERT INTO log VALUES 'a'";
        String[] errors = {
            insert + "INSERT INTO log SELECT id FROM nt",
            insert + "INSERT INTO log VALUES (nt.id)",
            insert + "INSERT INTO log VALUES (id)",
            insert + "INSERT INTO log SELECT nt.id FROM t",
            insert + "WHEN (nt.id > 1)" + log, insert + "WHEN (id > 1)" + log,
            insert + "WHEN (EXISTS (SELECT 1 FROM nt))" + log,
            insert + "DELETE FROM log WHERE s = nt.x",
            update + "OLD TABLE AS ot UPDATE log SET s = ot.x",
            update + "OLD TABLE AS ot UPDATE log SET s = x",
            update + "OLD TABLE AS ot NEW TABLE AS ot" + log,
            update + "NEW TABLE AS ot OLD TABLE AS ot" + log,
            update + "OLD TABLE AS a OLD TABLE AS b" + log,
            update + "NEW TABLE AS a NEW TABLE AS b" + log,
            update + "NEW TABLE AS nt OLD ROW AS o" + log,
            update + "NEW ROW AS n OLD TABLE AS ot FOR EACH ROW" + log,
            update + "OLD TABLE AS ot FOR EACH ROW" + log,
            "BEFORE UPDATE ON t REFERENCING OLD TABLE AS ot" + log,
            "AFTER INSERT ON t REFERENCING OLD TABLE AS ot" + log,
            "AFTER DELETE ON t REFERENCING NEW TABLE AS nt" + log
        };

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement s = c.createStatement()) {
            s.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT)");
            s.execute("CREATE TABLE log(s VARCHAR(20))");

            for (String error : errors) {
                try {
                    s.execute("CREATE TRIGGER tr " + error);
                    fail(error);
                } catch (SQLException e) {
                    assertTrue(error + ": " + e,
                               e.getSQLState().equals("42501")
                               || e.getSQLState().equals("42581"));
                }
            }

            assertEquals(1, s.executeUpdate("INSERT INTO t VALUES (1, 1)"));
            assertEquals(1, s.executeUpdate("UPDATE t SET x = 2"));
            assertEquals(1, s.executeUpdate("DELETE FROM t"));
            s.execute("SHUTDOWN");
        }
    }
}
