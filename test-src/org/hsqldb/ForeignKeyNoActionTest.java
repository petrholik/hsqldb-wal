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

import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Foreign keys without a referential action (NO ACTION and RESTRICT). A
 * statement is refused if a reference has no parent after all of its changes,
 * and only then.
 */
@ForSubject(StatementDML.class)
public class ForeignKeyNoActionTest extends TestCase {

    private static final String[] models  = { "LOCKS", "MVLOCKS", "MVCC" };
    private static final String[] options = {
        "", " ON UPDATE NO ACTION ON DELETE NO ACTION",
        " ON UPDATE RESTRICT ON DELETE RESTRICT"
    };

    private static Connection open() throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:mem:noaction", "SA",
                                           "");
    }

    protected void tearDown() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement()) {
            s.execute("SHUTDOWN");
        }
    }

    private static TreeMap<Integer, String> rows(
            Statement s,
            String table)
            throws SQLException {

        TreeMap<Integer, String> rows = new TreeMap<>();

        try (ResultSet rs = s.executeQuery("SELECT * FROM " + table)) {
            while (rs.next()) {
                rows.put(rs.getInt(1), rs.getString(2));
            }
        }

        return rows;
    }

    /**
     * Changes random rows of a table that references itself and is referenced
     * by another one, and compares the result with that of the test.
     */
    public void testRandomChanges() throws Exception {

        int size = 5;

        for (String model : models) {
            for (String option : options) {
                int[] counts = new int[2];

                try (Connection c = open(); Statement s = c.createStatement()) {
                    s.execute("SET DATABASE TRANSACTION CONTROL " + model);
                    s.execute("CREATE TABLE s(id INT PRIMARY KEY,"
                              + " p INT REFERENCES s" + option + ")");
                    s.execute("CREATE TABLE r(id INT PRIMARY KEY,"
                              + " p INT REFERENCES s" + option + ")");
                    c.setAutoCommit(false);

                    for (int seed = 0; seed < 1500; seed++) {
                        Random random = new Random(seed);
                        TreeMap<Integer, String> before     = new TreeMap<>();
                        TreeMap<Integer, String> after      = new TreeMap<>();
                        TreeMap<Integer, String> references = new TreeMap<>();
                        StringBuilder            values = new StringBuilder();
                        StringBuilder            ids    = new StringBuilder();
                        StringBuilder            parents = new StringBuilder();
                        StringBuilder            deleted = new StringBuilder(
                            "0");
                        boolean                  valid  = true;

                        // all rows, only updated ones or only deleted ones
                        int kind = random.nextInt(3);

                        for (int i = 1; i <= size; i++) {
                            before.put(i, value(random, size));

                            if (random.nextInt(2) == 0) {
                                references.put(i, value(random, size));
                            }
                        }

                        for (int i = 1; i <= size; i++) {
                            int    change = random.nextInt(4);
                            int    id     = i;
                            String p      = before.get(i);

                            if (kind == 2
                                    ? change > 1
                                    : kind == 0 && change == 1) {
                                deleted.append(", ").append(i);
                                values.append(", (" + i + ", TRUE, 0, 0)");
                                continue;
                            }

                            if (kind != 2) {
                                if (change > 1) {
                                    id = 1 + random.nextInt(size + 1);
                                }

                                if (change == 3) {
                                    p = value(random, size + 1);
                                }
                            }

                            valid &= after.put(id, p) == null
                                     && !(after.size() > size);

                            values.append(", (" + i + ", FALSE, " + id + ", "
                                          + p + ")");
                            ids.append(" WHEN " + i + " THEN " + id);
                            parents.append(" WHEN " + i + " THEN " + p);
                        }

                        for (TreeMap<Integer, String> map : new TreeMap[] {
                            after, references }) {
                            for (String p : map.values()) {
                                valid &= p.equals("NULL")
                                         || after.containsKey(
                                             Integer.valueOf(p));
                            }
                        }

                        String[] statements = {
                            "MERGE INTO s USING (VALUES "
                            + values.substring(2)
                            + ") v(i, d, n, p) ON id = i"
                            + " WHEN MATCHED AND d THEN DELETE"
                            + " WHEN MATCHED THEN UPDATE SET id = n, p = v.p",
                            kind == 1
                            ? "UPDATE s SET id = CASE id" + ids
                              + " END, p = CASE id" + parents
                              + " ELSE CAST(NULL AS INT) END"
                            : kind == 2
                              ? "DELETE FROM s WHERE id IN (" + deleted + ")"
                              : null
                        };

                        for (String sql : statements) {
                            if (sql == null) {
                                continue;
                            }

                            insert(s, "s", before);
                            insert(s, "r", references);

                            String message = model + option + ' ' + before
                                             + references + ' ' + sql;

                            try {
                                s.execute(sql);
                                assertTrue(message, valid);
                                assertEquals(message, text(after),
                                             rows(s, "s").toString());

                                counts[0]++;
                            } catch (SQLException e) {
                                assertFalse(message + ' ' + e, valid);
                                assertEquals(message, "235",
                                             e.getSQLState().substring(0, 3));
                                assertEquals(message, text(before),
                                             rows(s, "s").toString());

                                counts[1]++;
                            }

                            c.rollback();
                        }
                    }

                    assertTrue(counts[0] + " " + counts[1],
                               counts[0] > 200 && counts[1] > 1000);
                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    private static String value(Random random, int size) {
        return random.nextInt(2) == 0
               ? "NULL"
               : "" + (1 + random.nextInt(size));
    }

    private static String text(TreeMap<Integer, String> rows) {
        return rows.toString().replace("NULL", "null");
    }

    private static void insert(
            Statement s,
            String table,
            TreeMap<Integer, String> rows)
            throws SQLException {

        StringBuilder sql = new StringBuilder();

        for (Integer id : new TreeSet<>(rows.keySet())) {
            sql.append(", (" + id + ", " + rows.get(id) + ")");
        }

        if (sql.length() > 0) {
            s.execute("INSERT INTO " + table + " VALUES " + sql.substring(2));
        }
    }

    /** two foreign keys of a table, the other one has an action */
    public void testTwoKeys() throws Exception {

        String[] actions = { "CASCADE", "SET NULL", "SET DEFAULT" };

        // the change, and the rows after it for each action or null
        String[][] tests = {

            // the other key is changed too, and its references stay
            { "UPDATE p SET a = 7, b = 7 WHERE a = 1", null, null, null },
            { "UPDATE p SET a = 7 WHERE a = 1", "(7,1)(2,2)", "(null,1)(2,2)",
              "(3,1)(2,2)" },
            { "UPDATE p SET b = 7 WHERE a = 1", null, null, null },
            { "UPDATE p SET a = 7, b = 7 WHERE a = 3", "(1,1)(2,2)",
              "(1,1)(2,2)", "(1,1)(2,2)" },

            // another row gets the key
            { "UPDATE p SET a = a + 10, b = 3 - b WHERE a < 3",
              "(11,1)(12,2)", "(null,1)(null,2)", "(3,1)(3,2)" },
            { "UPDATE p SET a = a + 10, b = b + 1", null, null, null },
            { "DELETE FROM p WHERE a = 1", "(2,2)", null, null },
            { "DELETE FROM p WHERE a = 3", "(1,1)(2,2)", "(1,1)(2,2)",
              "(1,1)(2,2)" }
        };

        for (int i = 0; i < actions.length; i++) {
            for (String[] test : tests) {
                try (Connection c = open(); Statement s = c.createStatement()) {
                    s.execute("CREATE TABLE p(a INT UNIQUE, b INT UNIQUE)");
                    s.execute("CREATE TABLE r(a INT DEFAULT 3 REFERENCES p(a)"
                              + " ON UPDATE " + actions[i] + " ON DELETE "
                              + actions[i] + ", b INT REFERENCES p(b))");
                    s.execute("INSERT INTO p VALUES (1, 1), (2, 2), (3, 3)");
                    s.execute("INSERT INTO r VALUES (1, 1), (2, 2)");

                    String message = actions[i] + ' ' + test[0];
                    String result;

                    try {
                        s.execute(test[0]);

                        result = "";

                        try (ResultSet rs = s.executeQuery(
                                "SELECT * FROM r ORDER BY b")) {
                            while (rs.next()) {
                                result += "(" + rs.getString(1) + ','
                                          + rs.getString(2) + ')';
                            }
                        }
                    } catch (SQLException e) {
                        assertEquals(message, "23504", e.getSQLState());

                        result = null;
                    }

                    assertEquals(message, test[i + 1], result);
                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    /** the same code for UPDATE and DELETE, whatever the other action is */
    public void testErrorCode() throws Exception {

        for (String option : new String[]{ "", " ON DELETE CASCADE",
                " ON UPDATE CASCADE", " ON DELETE SET NULL",
                " ON UPDATE SET NULL" }) {
            for (String sql : new String[]{ "UPDATE p SET a = 7",
                    "DELETE FROM p" }) {
                boolean accepted = option.contains(sql.substring(0, 6));

                try (Connection c = open(); Statement s = c.createStatement()) {
                    s.execute("CREATE TABLE p(a INT PRIMARY KEY)");
                    s.execute("CREATE TABLE r(a INT REFERENCES p" + option
                              + ")");
                    s.execute("INSERT INTO p VALUES (1)");
                    s.execute("INSERT INTO r VALUES (1)");

                    try {
                        s.execute(sql);
                        assertTrue(option + ' ' + sql, accepted);
                    } catch (SQLException e) {
                        assertFalse(option + ' ' + sql, accepted);
                        assertEquals("23504", e.getSQLState());
                    }

                    s.execute("SHUTDOWN");
                }
            }
        }
    }
}
