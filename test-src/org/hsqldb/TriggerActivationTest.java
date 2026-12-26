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
 * Which triggers are fired by a statement and by its referential actions, and
 * how many times.
 */
@ForSubject(StatementDML.class)
public class TriggerActivationTest extends TestCase {

    /** the names of the triggers that were fired */
    private static final List<String> calls =
        Collections.synchronizedList(new ArrayList<>());

    public static class JavaTrigger implements Trigger {

        public void fire(
                int type,
                String triggerName,
                String tableName,
                Object[] oldRow,
                Object[] newRow) {
            calls.add(triggerName);
        }
    }

    /** the columns after UPDATE OF, none for all the columns */
    private static final String[] updateColumns = {
        "", "id", "x", "k", "pid", "x, k", "pid, id", "id, x, k, pid"
    };

    /**
     * A statement, the columns that it sets in its table if it is an UPDATE of
     * the table, the updated columns of each row, and the number of deleted
     * and inserted rows. For a DELETE or INSERT the number is 0 when no row is
     * changed but the statement triggers are fired, and - if they are not.
     */
    private static final String[][] statements = {
        { "INSERT INTO t VALUES (5, 5, 1, NULL)", "-", "", "-", "1" },
        { "INSERT INTO t SELECT * FROM t WHERE FALSE", "-", "", "-", "0" },
        { "UPDATE t SET x = 3", "x", "x;x;x;x", "-", "-" },
        { "UPDATE t SET x = x", "x", "x;x;x;x", "-", "-" },
        { "UPDATE t SET x = 3 WHERE id = 7", "x", "", "-", "-" },
        { "UPDATE t SET (k, x) = (1, 1) WHERE id < 3", "k,x", "k,x;k,x", "-",
          "-" },
        { "UPDATE t SET k = 2, pid = NULL WHERE id = 3", "k,pid", "k,pid",
          "-", "-" },
        { "UPDATE v SET a = 7 WHERE d = 3", "x", "x", "-", "-" },
        { "UPDATE v SET c = 1", "k", "k;k;k;k", "-", "-" },

        // the actions of the foreign keys
        { "UPDATE t SET id = 9 WHERE id = 1", "id", "id;pid", "-", "-" },
        { "UPDATE t SET id = 9 WHERE id = 3", "id", "id", "-", "-" },
        { "UPDATE p SET k = 3 WHERE k = 2", "-", "k;k", "-", "-" },
        { "UPDATE p SET k = 3 WHERE k = 7", "-", "", "-", "-" },
        { "DELETE FROM p WHERE k = 2", "-", "k;k", "-", "-" },
        { "DELETE FROM q WHERE x = 4", "-", "", "1", "-" },
        { "DELETE FROM q WHERE x = 1", "-", "pid", "1", "-" },
        { "DELETE FROM q WHERE x = 8", "-", "", "-", "-" },
        { "DELETE FROM t WHERE id = 1", "-", "pid", "1", "-" },
        { "DELETE FROM t WHERE id = 3", "-", "", "1", "-" },
        { "DELETE FROM t WHERE id = 7", "-", "", "-", "-" },
        { "DELETE FROM t", "-", "", "4", "-" },
        { "DELETE FROM v WHERE d = 2", "-", "pid", "1", "-" },

        // several actions
        { "MERGE INTO t USING (VALUES (1), (6)) s(i) ON id = i"
          + " WHEN MATCHED THEN UPDATE SET x = 9"
          + " WHEN NOT MATCHED THEN INSERT VALUES (i, 1, 1, NULL)", "x", "x",
          "-", "1" },
        { "MERGE INTO t USING (VALUES (1), (2)) s(i) ON id = i"
          + " WHEN MATCHED AND i = 1 THEN UPDATE SET k = 2"
          + " WHEN MATCHED THEN DELETE", "k", "k;pid", "1", "-" },
        { "MERGE INTO t USING (VALUES (4)) s(i) ON id = i"
          + " WHEN MATCHED THEN DELETE", "-", "", "1", "-" },
        { "MERGE INTO v USING (VALUES (4), (3)) s(i) ON d = i"
          + " WHEN MATCHED THEN UPDATE SET c = 1", "k", "k;k", "-", "-" },
        { "INSERT INTO t VALUES (1, 5, 1, NULL), (6, 1, 1, 1)"
          + " ON DUPLICATE KEY UPDATE k = 2", "k", "k", "-", "1" },
        { "REPLACE INTO t VALUES (4, 5, 1, NULL), (6, 1, 1, 1)",
          "id,x,k,pid", "id,x,k,pid", "-", "1" }
    };

    private static void create(Statement s) throws SQLException {

        String call = " CALL \"" + JavaTrigger.class.getName() + "\"";

        s.execute("SET DATABASE SQL SYNTAX MYS TRUE");
        s.execute("CREATE TABLE p(k INT PRIMARY KEY)");
        s.execute("CREATE TABLE q(x INT PRIMARY KEY)");
        s.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT,"
                  + " k INT DEFAULT 1 REFERENCES p ON UPDATE CASCADE"
                  + " ON DELETE SET DEFAULT,"
                  + " pid INT REFERENCES t ON UPDATE CASCADE"
                  + " ON DELETE SET NULL)");
        s.execute("CREATE VIEW v(a, d, c) AS SELECT x, id, k FROM t");
        s.execute("INSERT INTO p VALUES (1), (2)");
        s.execute("INSERT INTO q VALUES (1), (2), (3), (4), (8)");
        s.execute("INSERT INTO t VALUES (1, 1, 1, NULL), (2, 2, 1, 1),"
                  + " (3, 3, 2, 2), (4, 4, 2, NULL)");

        for (String each : new String[]{ "ROW", "STATEMENT" }) {
            String end = " ON t FOR EACH " + each + call;

            for (int i = 0; i < updateColumns.length; i++) {
                String of = updateColumns[i].isEmpty()
                            ? ""
                            : " OF " + updateColumns[i];

                s.execute("CREATE TRIGGER " + each + i + " AFTER UPDATE" + of
                          + end);

                if (each.equals("ROW")) {
                    s.execute("CREATE TRIGGER BEFORE" + i + " BEFORE UPDATE"
                              + of + end);
                }
            }

            s.execute("CREATE TRIGGER DELETE" + each + " AFTER DELETE" + end);
            s.execute("CREATE TRIGGER INSERT" + each + " AFTER INSERT" + end);
        }
    }

    private static boolean contains(String updated, String columns) {

        if (columns.isEmpty()) {
            return true;
        }

        List<String> list = Arrays.asList(columns.split(", "));

        return !Collections.disjoint(list, Arrays.asList(updated.split(",")));
    }

    /** the triggers for the columns and rows of the statement */
    private static List<String> getExpected(String[] statement) {

        List<String> expected = new ArrayList<>();
        String[]     rows     = statement[2].isEmpty()
                                ? new String[0]
                                : statement[2].split(";");

        for (int i = 0; i < updateColumns.length; i++) {
            boolean fired = !statement[1].equals("-")
                            && contains(statement[1], updateColumns[i]);

            for (String row : rows) {
                if (contains(row, updateColumns[i])) {
                    expected.add("ROW" + i);
                    expected.add("BEFORE" + i);

                    fired = true;
                }
            }

            if (fired) {
                expected.add("STATEMENT" + i);
            }
        }

        for (int i = 3; i < 5; i++) {
            String name = i == 3
                          ? "DELETE"
                          : "INSERT";

            if (!statement[i].equals("-")) {
                expected.add(name + "STATEMENT");

                for (int j = Integer.parseInt(statement[i]); j > 0; j--) {
                    expected.add(name + "ROW");
                }
            }
        }

        Collections.sort(expected);

        return expected;
    }

    public void testStatements() throws Exception {

        for (String model : new String[]{ "LOCKS", "MVLOCKS", "MVCC" }) {
            String url = "jdbc:hsqldb:mem:activation" + model;

            try (Connection c = DriverManager.getConnection(url, "SA", "");
                    Statement s = c.createStatement()) {
                s.execute("SET DATABASE TRANSACTION CONTROL " + model);
                create(s);

                // the rows are deleted with those of q
                s.execute("ALTER TABLE t ADD CONSTRAINT fx FOREIGN KEY (x)"
                          + " REFERENCES q ON DELETE CASCADE");
                c.setAutoCommit(false);

                for (String[] statement : statements) {
                    calls.clear();

                    if (statement[0].contains("SET x")
                            || statement[0].contains("SET a")
                            || statement[0].contains(", 5, 1")) {
                        s.execute("INSERT INTO q VALUES (5), (7), (9)");
                    }

                    s.execute(statement[0]);
                    c.rollback();
                    Collections.sort(calls);
                    assertEquals(statement[0], getExpected(statement)
                        .toString(), calls.toString());
                }

                s.execute("SHUTDOWN");
            }
        }
    }

    /** the changes through a ResultSet, one row in each statement */
    public void testResultSet() throws Exception {

        String url = "jdbc:hsqldb:mem:activationresult";

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement s = c.createStatement()) {
            create(s);
            c.setAutoCommit(false);

            for (String table : new String[]{ "* FROM t",
                    "id, x, k FROM t" }) {
                try (Statement u = c.createStatement(
                        ResultSet.TYPE_FORWARD_ONLY,
                        ResultSet.CONCUR_UPDATABLE);
                        ResultSet rs = u.executeQuery("SELECT " + table)) {
                    rs.next();
                    calls.clear();
                    rs.updateInt(2, 4);
                    rs.updateRow();
                    check(table, "x", "x", "-", "-");
                    rs.next();
                    calls.clear();
                    rs.updateInt(3, 2);
                    rs.updateInt(2, 4);
                    rs.updateRow();
                    check(table, "k,x", "k,x", "-", "-");
                    calls.clear();
                    rs.deleteRow();
                    check(table, "-", "pid", "1", "-");
                    calls.clear();
                    rs.moveToInsertRow();
                    rs.updateInt(1, 11);
                    rs.updateInt(2, 12);
                    rs.updateInt(3, 1);

                    if (table.startsWith("* FROM t")) {
                        rs.updateNull(4);
                    }

                    rs.insertRow();
                    check(table, "-", "", "-", "1");
                }

                c.rollback();
            }

            s.execute("SHUTDOWN");
        }
    }

    private static void check(String... statement) {

        Collections.sort(calls);
        assertEquals(statement[0], getExpected(statement).toString(),
                     calls.toString());
    }
}
