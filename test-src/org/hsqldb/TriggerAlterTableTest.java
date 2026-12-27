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

import java.math.BigDecimal;

import java.nio.file.Files;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.trigger.Trigger;

/**
 * The triggers of a table whose definition is changed. They must do the same
 * for the same columns wherever the columns are.
 */
@ForSubject(TriggerDef.class)
public class TriggerAlterTableTest extends TestCase {

    /** the calls of the Java triggers */
    private static final List<String> calls =
        Collections.synchronizedList(new ArrayList<>());

    /** finds the columns by their names */
    public static class JavaTrigger implements Trigger {

        public void fire(
                int type,
                String triggerName,
                String tableName,
                String[] columnNames,
                Object[] oldRow,
                Object[] newRow) {

            if (type == INSERT_BEFORE_ROW) {
                int b = Arrays.asList(columnNames).indexOf("B");

                // a value of the type of the column
                newRow[b] = newRow[b] instanceof BigDecimal
                            ? (Object) BigDecimal.valueOf(100)
                            : (Object) 100;
            }

            calls.add(triggerName + row(columnNames, oldRow)
                      + row(columnNames, newRow));
        }

        private static String row(String[] columnNames, Object[] row) {

            StringBuilder sb = new StringBuilder(" (");

            if (row != null) {
                assertEquals(columnNames.length, row.length);

                for (String name : new String[]{ "A", "X", "B" }) {
                    int i = Arrays.asList(columnNames).indexOf(name);

                    if (i >= 0) {
                        sb.append(name).append('=').append(row[i]).append(' ');
                    }
                }
            }

            return sb.append(')').toString();
        }
    }

    private static final String JAVA = "CALL \"" + JavaTrigger.class.getName()
                                       + "\"";

    private static final String[] sqlTriggers = {
        "i AFTER INSERT ON t REFERENCING NEW ROW AS n FOR EACH ROW"
        + " INSERT INTO log VALUES ('i', n.a, n.x, n.b)",
        "ic AFTER INSERT ON t REFERENCING NEW ROW AS n FOR EACH ROW"
        + " WHEN (n.x IN (7, (SELECT MAX(i) FROM f)))"
        + " INSERT INTO log VALUES ('ic', n.a, n.x, n.b)",
        "ib BEFORE INSERT ON t REFERENCING NEW ROW AS n FOR EACH ROW"
        + " SET n.b = n.x + 100",
        "u AFTER UPDATE OF x ON t REFERENCING OLD ROW AS o NEW ROW AS n"
        + " FOR EACH ROW INSERT INTO log VALUES ('u', n.a, o.x, n.x)",
        "uc AFTER UPDATE ON t REFERENCING NEW AS n OLD AS o FOR EACH ROW"
        + " WHEN (n.b > o.b) INSERT INTO log VALUES ('uc', o.a, o.b, n.b)",
        "ub BEFORE UPDATE OF b, a ON t REFERENCING OLD ROW AS o NEW ROW AS n"
        + " FOR EACH ROW WHEN (o.x < 3)"
        + " BEGIN ATOMIC SET n.b = n.b * 2; END",
        "d AFTER DELETE ON t REFERENCING OLD ROW AS o FOR EACH ROW"
        + " BEGIN ATOMIC DECLARE v INT; SET v = o.b + 1;"
        + " INSERT INTO log VALUES ('d', o.a, o.x, v); END",
        "s AFTER UPDATE ON t FOR EACH STATEMENT"
        + " INSERT INTO log SELECT 's', MAX(a), MIN(a), COUNT(*) FROM t"
    };

    private static final String[] conditionTriggers = {
        "ib BEFORE INSERT ON t REFERENCING NEW ROW AS n FOR EACH ROW"
        + " WHEN (n.x > 1) " + JAVA,
        "uc AFTER UPDATE OF x ON t REFERENCING NEW AS n OLD AS o FOR EACH ROW"
        + " WHEN (n.b < 50 AND o.x IN (1, 2)) " + JAVA,
        "d AFTER DELETE ON t REFERENCING OLD ROW AS o FOR EACH ROW"
        + " WHEN (o.x <> 3) " + JAVA
    };

    private static final String[] javaTriggers = {
        "i AFTER INSERT ON t FOR EACH ROW " + JAVA,
        "ib BEFORE INSERT ON t FOR EACH ROW " + JAVA,
        "u AFTER UPDATE OF x ON t FOR EACH ROW " + JAVA,
        "ub BEFORE UPDATE OF b, a ON t FOR EACH ROW " + JAVA,
        "d AFTER DELETE ON t FOR EACH ROW " + JAVA,
        "s AFTER UPDATE ON t FOR EACH STATEMENT " + JAVA
    };

    private static final String[] changes = {
        "ALTER TABLE t ADD COLUMN c1 INT DEFAULT 55 BEFORE q",
        "ALTER TABLE t ADD COLUMN c2 INT GENERATED ALWAYS AS (a + 5) BEFORE x",
        "ALTER TABLE t ADD COLUMN c3 VARCHAR(5) DEFAULT 'a' BEFORE b"
        + "; ALTER TABLE t DROP COLUMN c3",
        "ALTER TABLE t ADD COLUMN c4 INT, ADD COLUMN c5 INT DEFAULT 1",
        "ALTER TABLE t ALTER COLUMN x SET DATA TYPE SMALLINT",
        "ALTER TABLE t ALTER COLUMN x SET DATA TYPE BIGINT",
        "ALTER TABLE t ALTER COLUMN b SET DATA TYPE NUMERIC(10)",
        "ALTER TABLE t ADD CONSTRAINT k UNIQUE (a, x)"
        + "; ALTER TABLE t DROP CONSTRAINT k",
        "ALTER TABLE t ADD CONSTRAINT r FOREIGN KEY (q) REFERENCES f(i)"
        + "; ALTER TABLE t DROP CONSTRAINT r",
        "ALTER TABLE t ADD CONSTRAINT c CHECK (x > 0)",
        "ALTER TABLE t DROP PRIMARY KEY", "CREATE INDEX i ON t(b, a)",
        "SET TABLE t TYPE CACHED", "ALTER TABLE f ADD COLUMN h INT BEFORE i",
        "ALTER TABLE log ADD COLUMN h INT BEFORE op",
        "ALTER TABLE t ALTER COLUMN q SET DATA TYPE VARCHAR(9)",
        "ALTER TABLE t DROP COLUMN q"
    };

    private File dir;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("trigger").toFile();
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

    private Connection connect(String name) throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:file:" + dir + "/"
                                           + name, "SA", "");
    }

    private static void create(
            Statement s,
            String... triggers)
            throws SQLException {

        s.execute("CREATE TABLE f(i INT PRIMARY KEY)");
        s.execute("INSERT INTO f VALUES (1), (2)");
        s.execute("CREATE TABLE log(op VARCHAR(9), a INT, b INT, c INT)");
        s.execute("CREATE TABLE t(q INT, a INT PRIMARY KEY, x INT, b INT)");

        for (String trigger : triggers) {
            s.execute("CREATE TRIGGER " + trigger);
        }
    }

    /** the rows of the log and the calls for some statements */
    private static String run(Statement s) throws SQLException {

        calls.clear();
        s.execute("INSERT INTO t(a, x, b) VALUES (1, 1, 1), (2, 2, 2)");
        s.execute("UPDATE t SET x = x + 1");
        s.execute("UPDATE t SET b = 7 - b");
        s.execute("UPDATE t SET a = a + 10");
        s.execute("UPDATE t SET (x, b) = (9, 9) WHERE a = 11");
        s.execute("MERGE INTO t USING (VALUES (12), (13)) v(k) ON a = k"
                  + " WHEN MATCHED THEN UPDATE SET x = 2"
                  + " WHEN NOT MATCHED THEN INSERT (a, x, b)"
                  + " VALUES (k, 7, 7)");
        s.execute("DELETE FROM t");

        List<String> log = new ArrayList<>(calls);

        try (ResultSet rs = s.executeQuery("SELECT op, a, b, c FROM log")) {
            while (rs.next()) {
                log.add(rs.getString(1) + ' ' + rs.getInt(2) + ' '
                        + rs.getInt(3) + ' ' + rs.getInt(4));
            }
        }

        s.execute("DELETE FROM log");
        Collections.sort(log);

        return String.join("\n", log);
    }

    /** the same results before and after each change, and when opened again */
    public void testChanges() throws Exception {

        String[][] triggers = { sqlTriggers, conditionTriggers, javaTriggers };

        for (int i = 0; i < triggers.length; i++) {
            String expected;

            try (Connection c = connect("expected" + i);
                    Statement s = c.createStatement()) {
                create(s, triggers[i]);

                expected = run(s);

                for (String trigger : triggers[i]) {
                    String name = trigger.substring(0, trigger.indexOf(' '));

                    // these two only change the row
                    if (i > 0 || !name.equals("ib") && !name.equals("ub")) {
                        assertTrue(name + " in " + expected,
                                   expected.contains((i == 0
                                                      ? name
                                                      : name.toUpperCase())
                                                      + ' '));
                    }
                }

                s.execute("SHUTDOWN");
            }

            for (int j = 0; j < changes.length; j++) {
                String name    = "db" + i + '_' + j;
                String message = i + ": " + changes[j];
                boolean refused;

                try (Connection c = connect(name);
                        Statement s = c.createStatement()) {
                    create(s, triggers[i]);

                    refused = !change(s, changes[j]);

                    assertEquals(message, expected, run(s));
                    s.execute("SHUTDOWN");
                }

                // with old and new rows it is not known which are used, and
                // the type of a column that a trigger sets is not changed
                assertEquals(message,
                             i < 2 && changes[j].contains("DROP COLUMN")
                             || i == 0 && changes[j].contains("COLUMN b SET"),
                             refused);

                try (Connection c = connect(name);
                        Statement s = c.createStatement()) {
                    assertEquals(message, expected, run(s));
                    s.execute("SHUTDOWN");
                }
            }

            // all of them, with rows in the table
            try (Connection c = connect("all" + i);
                    Statement s = c.createStatement()) {
                create(s, triggers[i]);

                for (String change : changes) {
                    s.execute("INSERT INTO t(a, x, b) VALUES (1, 1, 1)");
                    change(s, change);
                    s.execute("DELETE FROM t");
                    s.execute("DELETE FROM log");
                    assertEquals(i + ": " + change, expected, run(s));
                }

                s.execute("SHUTDOWN");
            }
        }
    }

    private static boolean change(
            Statement s,
            String change)
            throws SQLException {

        boolean done = true;

        for (String sql : change.split("; ")) {
            try {
                s.execute(sql);
            } catch (SQLException e) {
                assertEquals(sql, "42502", e.getSQLState());

                done = false;
            }
        }

        return done;
    }

    /** a column of UPDATE OF is dropped only together with the trigger */
    public void testDropColumn() throws Exception {

        String[] triggers = {
            "k AFTER UPDATE OF a ON t FOR EACH ROW " + JAVA,
            "u AFTER UPDATE OF a, x ON t FOR EACH ROW " + JAVA,
            "us AFTER UPDATE OF x ON t FOR EACH STATEMENT"
            + " INSERT INTO log VALUES ('us', 1, 1, 1)",
            "s AFTER UPDATE ON t FOR EACH STATEMENT"
            + " INSERT INTO log SELECT 's', x, x, 1 FROM t"
        };

        for (int i = 1; i < triggers.length; i++) {
            try (Connection c = connect("drop" + i);
                    Statement s = c.createStatement()) {
                create(s, triggers[0], triggers[i]);

                for (String restrict : new String[]{ "", " RESTRICT" }) {
                    try {
                        s.execute("ALTER TABLE t DROP COLUMN x" + restrict);
                        fail(triggers[i]);
                    } catch (SQLException e) {
                        assertEquals("42536", e.getSQLState());
                    }
                }

                assertEquals(2, count(s));
                s.execute("ALTER TABLE t DROP COLUMN q");
                assertEquals(2, count(s));
                s.execute("ALTER TABLE t DROP COLUMN x CASCADE");
                assertEquals(1, count(s));
                checkDropColumn(s);
                s.execute("SHUTDOWN SCRIPT");
            }

            try (Connection c = connect("drop" + i);
                    Statement s = c.createStatement()) {
                assertEquals(1, count(s));
                checkDropColumn(s);
                s.execute("SHUTDOWN");
            }
        }
    }

    private static void checkDropColumn(Statement s) throws SQLException {

        calls.clear();
        s.execute("DELETE FROM t");
        s.execute("INSERT INTO t VALUES (1, 1)");
        s.execute("UPDATE t SET b = 2");
        s.execute("UPDATE t SET a = 2");
        assertEquals(1, calls.size());

        try (ResultSet rs = s.executeQuery("SELECT * FROM log")) {
            assertFalse(rs.next());
        }
    }

    private static int count(Statement s) throws SQLException {

        try (ResultSet rs = s.executeQuery(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TRIGGERS")) {
            rs.next();

            return rs.getInt(1);
        }
    }

    /** a renamed column, also when it was moved before */
    public void testRenameColumn() throws Exception {

        for (int i = 0; i < 2; i++) {
            try (Connection c = connect("rename" + i);
                    Statement s = c.createStatement()) {
                create(s, "u AFTER UPDATE OF y ON t FOR EACH ROW " + JAVA);
                fail();
            } catch (SQLException e) {
                assertEquals("42501", e.getSQLState());
            }

            try (Connection c = connect("rename" + i);
                    Statement s = c.createStatement()) {
                s.execute("CREATE TRIGGER u AFTER UPDATE OF x ON t"
                          + " FOR EACH ROW " + JAVA);

                if (i > 0) {
                    s.execute("ALTER TABLE t ADD COLUMN h INT BEFORE q");
                }

                s.execute("ALTER TABLE t ALTER COLUMN x RENAME TO y");
                s.execute("ALTER TABLE t ALTER COLUMN q RENAME TO x");
                checkRename(s);
                s.execute("SHUTDOWN");
            }

            try (Connection c = connect("rename" + i);
                    Statement s = c.createStatement()) {
                checkRename(s);
                s.execute("DROP TRIGGER u");
                s.execute("CREATE TRIGGER u AFTER UPDATE ON t REFERENCING"
                          + " NEW ROW AS n FOR EACH ROW WHEN (n.y = 1) "
                          + JAVA);

                try {
                    s.execute("ALTER TABLE t ALTER COLUMN y RENAME TO z");
                    fail();
                } catch (SQLException e) {
                    assertEquals("42502", e.getSQLState());
                }

                s.execute("SHUTDOWN");
            }
        }
    }

    private static void checkRename(Statement s) throws SQLException {

        calls.clear();
        s.execute("DELETE FROM t");
        s.execute("INSERT INTO t(a, x, y, b) VALUES (1, 2, 3, 4)");
        s.execute("UPDATE t SET x = 5, a = 5, b = 5");
        assertEquals("[]", calls.toString());
        s.execute("UPDATE t SET y = 6");
        assertEquals("[U (A=5 X=5 B=5 ) (A=5 X=5 B=5 )]", calls.toString());
    }

    /** a type that the trigger can't use is refused and nothing is changed */
    public void testIncompatibleType() throws Exception {

        String[] triggers = {
            "ic AFTER INSERT ON t REFERENCING NEW ROW AS n FOR EACH ROW"
            + " WHEN (n.x > 1) " + JAVA,
            "i AFTER INSERT ON t REFERENCING NEW ROW AS n FOR EACH ROW"
            + " INSERT INTO log VALUES ('i', n.a, MOD(n.x, 5), n.b)",
            "s BEFORE INSERT ON t REFERENCING NEW ROW AS n FOR EACH ROW"
            + " SET n.x = n.a + 1"
        };

        for (int i = 0; i < triggers.length; i++) {
            try (Connection c = connect("type" + i);
                    Statement s = c.createStatement()) {
                create(s, triggers[i], "d AFTER DELETE ON t REFERENCING OLD"
                       + " ROW AS o FOR EACH ROW WHEN (o.a = 1) " + JAVA);

                try {
                    s.execute("ALTER TABLE t ALTER COLUMN x SET DATA TYPE"
                              + " DATE");
                    fail(triggers[i]);
                } catch (SQLException e) {
                    assertDependent(e, triggers[i].split(" ")[0]);
                }

                calls.clear();
                s.execute("INSERT INTO t(a, x) VALUES (1, 5)");
                s.execute("DELETE FROM t");
                assertEquals("D (A=1 X=" + (i == 2
                                            ? 2
                                            : 5) + " B=null ) ()",
                             calls.get(calls.size() - 1));
                s.execute("ALTER TABLE t ALTER COLUMN q SET DATA TYPE DATE");
                s.execute("SHUTDOWN");
            }
        }
    }

    /** the error has the name of the trigger, the same as that of a view */
    private static void assertDependent(SQLException e, String name) {

        String message = e.getMessage();

        assertEquals(message, "42502", e.getSQLState());
        assertTrue(message, message.contains(" PUBLIC." + name.toUpperCase()
                                             + ' '));
    }

    /** columns that make a name in a trigger ambiguous */
    public void testAmbiguousColumn() throws Exception {

        String[] triggers = {
            "one AFTER INSERT ON t INSERT INTO log(a) (SELECT i FROM t, f)",
            "two AFTER DELETE ON t WHEN (EXISTS (SELECT 1 FROM t, f WHERE i ="
            + " 1)) INSERT INTO log(a) VALUES (1)"
        };
        String[] changes  = {
            "ADD COLUMN i INT", "ADD COLUMN i INT BEFORE a",
            "ADD (h INT, i INT)"
        };

        for (int i = 0; i < triggers.length; i++) {
            try (Connection c = connect("ambiguous" + i);
                    Statement s = c.createStatement()) {
                s.execute("SET DATABASE SQL REFERENCES TRUE");
                create(s, "ok AFTER INSERT ON t REFERENCING NEW ROW AS n FOR"
                       + " EACH ROW INSERT INTO log(b) VALUES (n.a)",
                       triggers[i]);

                for (String change : changes) {
                    try {
                        s.execute("ALTER TABLE t " + change);
                        fail(change);
                    } catch (SQLException e) {
                        assertDependent(e, triggers[i].split(" ")[0]);
                    }
                }

                try (ResultSet rs = s.executeQuery("SELECT * FROM t")) {
                    assertEquals(4, rs.getMetaData().getColumnCount());
                }

                s.execute("INSERT INTO t(a) VALUES (1)");
                s.execute("DROP TRIGGER " + triggers[i].split(" ")[0]);
                s.execute("ALTER TABLE t " + changes[i]);
                s.execute("INSERT INTO t(a) VALUES (2)");

                s.execute("SHUTDOWN");
            }
        }
    }
}
