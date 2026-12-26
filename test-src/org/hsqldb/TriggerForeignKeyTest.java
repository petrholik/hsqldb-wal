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

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Keys and foreign keys that are not changed by the statement itself, but by a
 * BEFORE trigger or by a generated column. No row can be left without its
 * parent.
 */
@ForSubject(StatementDML.class)
public class TriggerForeignKeyTest extends TestCase {

    private static final String[] models  = { "LOCKS", "MVLOCKS", "MVCC" };
    private static final String[] actions = {
        "CASCADE", "SET NULL", "SET DEFAULT", "NO ACTION", "RESTRICT"
    };

    private static final String[] triggers = {
        null,
        "BEFORE UPDATE OF x ON p REFERENCING NEW AS n FOR EACH ROW"
        + " SET n.k = n.k + 10",
        "BEFORE UPDATE ON p REFERENCING NEW AS n FOR EACH ROW"
        + " SET n.k = n.k + 10",
        "BEFORE UPDATE ON p REFERENCING NEW AS n FOR EACH ROW"
        + " WHEN (n.k = 2) SET n.k = 9",
        "BEFORE UPDATE ON p REFERENCING NEW AS n FOR EACH ROW SET n.k = 1",
        "BEFORE UPDATE ON c REFERENCING NEW AS n FOR EACH ROW SET n.x = 77",
        "BEFORE UPDATE OF x ON c REFERENCING NEW AS n FOR EACH ROW"
        + " SET n.k = 777",
        "BEFORE UPDATE OF x ON c REFERENCING NEW AS n FOR EACH ROW"
        + " SET n.k = 4 - n.k",
        "BEFORE UPDATE OF k ON c REFERENCING NEW AS n FOR EACH ROW"
        + " SET n.k = 3",
        "BEFORE UPDATE OF k ON c REFERENCING NEW AS n FOR EACH ROW"
        + " SET n.x = NULL",
        "BEFORE UPDATE ON c REFERENCING NEW AS n FOR EACH ROW SET n.i = 5",
        "BEFORE UPDATE ON c REFERENCING OLD AS o NEW AS n FOR EACH ROW"
        + " SET n.k = o.k",
        "BEFORE UPDATE ON g REFERENCING NEW AS n FOR EACH ROW SET n.i = NULL",
        "BEFORE UPDATE ON g REFERENCING NEW AS n FOR EACH ROW SET n.i = 8",
        "BEFORE UPDATE ON s REFERENCING NEW AS n FOR EACH ROW"
        + " SET n.id = n.id + 10",
        "BEFORE UPDATE OF pid ON s REFERENCING NEW AS n FOR EACH ROW"
        + " SET n.x = n.x + 1"
    };

    private static final String[] statements = {
        "UPDATE p SET x = 5 WHERE k = 1", "UPDATE p SET x = 5",
        "UPDATE p SET k = 5 WHERE k = 1", "UPDATE p SET k = k + 20",
        "UPDATE p SET k = 4 - k", "UPDATE p SET x = 5, k = 6 WHERE k = 2",
        "DELETE FROM p WHERE k = 1", "DELETE FROM p WHERE k < 3",
        "DELETE FROM p", "UPDATE c SET x = 5", "UPDATE c SET k = 2",
        "UPDATE c SET k = 5 WHERE k = 1", "UPDATE c SET i = i + 50",
        "UPDATE c SET i = 9 WHERE i = 2", "DELETE FROM c WHERE i = 1",
        "MERGE INTO p USING (VALUES (1), (2)) v(a) ON k = a"
        + " WHEN MATCHED AND a = 1 THEN DELETE"
        + " WHEN MATCHED THEN UPDATE SET x = 7",
        "MERGE INTO c USING (VALUES (1), (2)) v(a) ON i = a"
        + " WHEN MATCHED THEN UPDATE SET x = 7", "UPDATE s SET x = 2",
        "UPDATE s SET id = id + 1", "UPDATE s SET id = 9 WHERE id = 1",
        "DELETE FROM s WHERE id = 1", "DELETE FROM s"
    };

    /** the foreign keys, each with its columns, the parent and its columns */
    private static final String[][] keys = {
        { "c", "k", "p", "k" }, { "d", "h", "p", "h" }, { "g", "i", "c", "i" },
        { "e", "f", "c", "f" }, { "s", "pid", "s", "id" }
    };

    private static String url(String name) {
        return "jdbc:hsqldb:mem:triggerfk" + name;
    }

    /**
     * Table h and f are generated columns, d and e reference them.
     */
    private static void create(
            Statement s,
            String update,
            String delete)
            throws SQLException {

        String options = " ON UPDATE " + update + " ON DELETE " + delete;

        s.execute("CREATE TABLE p(k INT PRIMARY KEY, x INT,"
                  + " h INT GENERATED ALWAYS AS (k * 2) UNIQUE)");
        s.execute("CREATE TABLE c(i INT PRIMARY KEY, k INT DEFAULT 3"
                  + " REFERENCES p" + options + ", x INT,"
                  + " f INT GENERATED ALWAYS AS (i * 100 + k) UNIQUE)");
        s.execute("CREATE TABLE d(h INT DEFAULT 6 REFERENCES p(h)" + options
                  + ")");
        s.execute("CREATE TABLE g(i INT DEFAULT 3 REFERENCES c" + options
                  + ")");
        s.execute("CREATE TABLE e(f INT DEFAULT 303 REFERENCES c(f)" + options
                  + ")");
        s.execute("CREATE TABLE s(id INT PRIMARY KEY, pid INT DEFAULT 3"
                  + " REFERENCES s" + options + ", x INT)");
        s.execute("INSERT INTO p(k, x) VALUES (1, 1), (2, 2), (3, 3)");
        s.execute("INSERT INTO c(i, k, x) VALUES (1, 1, 1), (2, 2, 2),"
                  + " (3, 3, 3), (4, NULL, 4)");
        s.execute("INSERT INTO d VALUES (2), (4), (4), (6), (NULL)");
        s.execute("INSERT INTO g VALUES (1), (2), (2), (3)");
        s.execute("INSERT INTO e VALUES (101), (202), (303)");
        s.execute("INSERT INTO s VALUES (1, NULL, 1), (2, 1, 1), (3, 2, 1),"
                  + " (4, 4, 1)");
    }

    private static String rows(Statement s, String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                sb.append('(');

                for (int i = 1; i <= count; i++) {
                    sb.append(i > 1
                              ? ","
                              : "").append(rs.getString(i));
                }

                sb.append(')');
            }
        }

        return sb.toString();
    }

    private static String state(Statement s) throws SQLException {

        StringBuilder sb = new StringBuilder();

        for (String table : new String[]{ "p", "c", "d", "g", "e", "s" }) {
            sb.append(table).append(' ').append(rows(s, "SELECT * FROM "
                    + table + " ORDER BY 1")).append(' ');
        }

        return sb.toString();
    }

    /** each trigger, statement, action and transaction model */
    public void testIntegrity() throws Exception {

        for (String model : models) {
            int done = 0;

            for (String action : actions) {
                for (String trigger : triggers) {
                    try (Connection c = DriverManager.getConnection(url(""),
                            "SA", "");
                            Statement s = c.createStatement()) {
                        s.execute("SET DATABASE TRANSACTION CONTROL " + model);
                        create(s, action, action);

                        if (trigger != null) {
                            s.execute("CREATE TRIGGER t " + trigger);
                        }

                        c.setAutoCommit(false);

                        String before = state(s);

                        for (String sql : statements) {
                            String message = model + ' ' + action + ' '
                                             + trigger + ": " + sql;

                            try {
                                s.execute(sql);

                                done++;
                            } catch (SQLException e) {
                                assertTrue(message + ' ' + e,
                                           e.getSQLState().startsWith("23")
                                           || e.getSQLState()
                                               .equals("27000"));
                                assertEquals(message, before, state(s));
                            }

                            // a changed key of a referenced row in the same
                            // table is not checked without an action
                            if (!action.endsWith("ACTION")
                                    && !action.equals("RESTRICT")
                                    || !sql.contains(" s ")) {
                                checkIntegrity(s, message);
                            }

                            c.rollback();
                            assertEquals(message, before, state(s));
                        }

                        s.execute("SHUTDOWN");
                    }
                }
            }

            assertTrue(done + " statements", done > 700);
        }
    }

    private static void checkIntegrity(
            Statement s,
            String message)
            throws SQLException {

        message += ' ' + state(s);

        for (String[] key : keys) {
            assertEquals(message, "", rows(s, "SELECT " + key[1] + " FROM "
                                           + key[0] + " c WHERE " + key[1]
                                           + " IS NOT NULL AND NOT EXISTS"
                                           + " (SELECT 1 FROM " + key[2]
                                           + " p WHERE p." + key[3] + " = c."
                                           + key[1] + ")"));
        }

        assertEquals(message, "",
                     rows(s, "SELECT * FROM p WHERE h <> k * 2"));
        assertEquals(message, "",
                     rows(s, "SELECT * FROM c WHERE f <> i * 100 + k"));
    }

    /** the rows after some of the statements */
    public void testResults() throws Exception {

        // a trigger, a statement and the result of a query
        String[][] tests = {
            { null, "UPDATE p SET k = 5 WHERE k = 1",
              "SELECT * FROM d ORDER BY h", "(null)(4)(4)(6)(10)" },
            { null, "UPDATE p SET k = 5 WHERE k = 1",
              "SELECT * FROM e ORDER BY f", "(105)(202)(303)" },
            { triggers[1], "UPDATE p SET x = 5 WHERE k = 1",
              "SELECT i, k, f FROM c ORDER BY i",
              "(1,11,111)(2,2,202)(3,3,303)(4,null,null)" },
            { triggers[1], "UPDATE p SET x = 5 WHERE k = 1",
              "SELECT * FROM d ORDER BY h", "(null)(4)(4)(6)(22)" },
            { triggers[2], "UPDATE p SET k = 5 WHERE k = 1",
              "SELECT i, k, f FROM c ORDER BY i",
              "(1,15,115)(2,2,202)(3,3,303)(4,null,null)" },
            { triggers[5], "UPDATE p SET k = 5 WHERE k = 1",
              "SELECT i, k, x FROM c ORDER BY i",
              "(1,5,77)(2,2,2)(3,3,3)(4,null,4)" },
            { triggers[7], "UPDATE c SET x = 5",
              "SELECT * FROM e ORDER BY f", "(103)(202)(301)" },
            { triggers[8], "UPDATE p SET k = 5 WHERE k = 1",
              "SELECT i, k, f FROM c ORDER BY i",
              "(1,3,103)(2,2,202)(3,3,303)(4,null,null)" },
            { triggers[14], "UPDATE s SET x = 2 WHERE id = 1",
              "SELECT * FROM s ORDER BY x DESC, id",
              "(11,null,2)(4,4,1)(12,11,1)(13,12,1)" },
            { triggers[15], "UPDATE s SET id = 9 WHERE id = 1",
              "SELECT * FROM s ORDER BY id",
              "(2,9,2)(3,2,1)(4,4,1)(9,null,1)" },

            // the trigger is fired once for a row that is changed twice
            { triggers[15], "UPDATE s SET id = id + 10",
              "SELECT * FROM s ORDER BY id",
              "(11,null,1)(12,11,2)(13,12,2)(14,14,2)" }
        };

        for (String[] test : tests) {
            try (Connection c = DriverManager.getConnection(url("results"),
                    "SA", "");
                    Statement s = c.createStatement()) {
                create(s, "CASCADE", "CASCADE");

                if (test[0] != null) {
                    s.execute("CREATE TRIGGER t " + test[0]);
                }

                s.execute(test[1]);
                assertEquals(test[0] + ": " + test[1], test[3],
                             rows(s, test[2]));
                s.execute("SHUTDOWN");
            }
        }
    }

    /** a value that the trigger sets is checked as that of the statement */
    public void testConstraints() throws Exception {

        String[][] tests = {
            { "u = 2", "23505" }, { "q = 20", "23513" }, { "m = NULL",
              "23502" }, { "o = 9", "23513" }, { "u = 5", null }
        };
        String[] changes = {
            "UPDATE p SET k = 5 WHERE k = 1", "UPDATE r SET x = 5 WHERE x = 1",
            "DELETE FROM p WHERE k = 1"
        };

        for (String[] test : tests) {
            for (String sql : changes) {
                try (Connection c = DriverManager.getConnection(
                        url("constraints"), "SA", "");
                        Statement s = c.createStatement()) {
                    s.execute("CREATE DOMAIN w AS INT CHECK (VALUE < 5)");
                    s.execute("CREATE TABLE p(k INT PRIMARY KEY)");
                    s.execute("CREATE TABLE r(k INT REFERENCES p"
                              + " ON UPDATE CASCADE ON DELETE SET NULL,"
                              + " x INT, u INT UNIQUE, q INT CHECK (q < 10),"
                              + " m INT NOT NULL, o w)");
                    s.execute("INSERT INTO p VALUES (1), (2)");
                    s.execute("INSERT INTO r VALUES (1, 1, 1, 1, 1, 1),"
                              + " (2, 2, 2, 2, 2, 2)");
                    s.execute("CREATE TRIGGER t BEFORE UPDATE ON r REFERENCING"
                              + " NEW AS n FOR EACH ROW SET n." + test[0]);

                    String state = rows(s, "SELECT * FROM r")
                                   + rows(s, "SELECT * FROM p");

                    try {
                        s.execute(sql);
                        assertNull(test[0] + ' ' + sql, test[1]);
                        assertEquals("(5)", rows(s,
                                                 "SELECT u FROM r WHERE u > 2"));
                    } catch (SQLException e) {
                        assertEquals(test[0] + ' ' + sql, test[1],
                                     e.getSQLState());
                        assertEquals(state, rows(s, "SELECT * FROM r")
                                     + rows(s, "SELECT * FROM p"));
                    }

                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    /** the tables of the keys that a trigger can change are locked */
    public void testLocks() throws Exception {

        // the table and the new value of the trigger, the change of the other
        // session, the statement, and the number of the updated rows or 0 if
        // it is refused
        String[][] tests = {
            { "c", "k = 2", "DELETE FROM p WHERE k = 2",
              "UPDATE c SET x = 9 WHERE i = 1", "0" },
            { "p", "k = 9", "UPDATE c SET x = 9 WHERE i = 1",
              "UPDATE p SET x = 9 WHERE k = 1", "1" },
            { "c", "k = 2", "DELETE FROM p WHERE k = 2",
              "UPDATE q SET k = 5", "0" }
        };

        for (String model : new String[]{ "LOCKS", "MVLOCKS" }) {
            for (String[] test : tests) {
                ExecutorService executor = Executors.newSingleThreadExecutor();

                try (Connection c = DriverManager.getConnection(url("locks"),
                        "SA", "");
                        Statement s = c.createStatement();
                        Connection other = DriverManager.getConnection(
                            url("locks"), "SA", "");
                        Statement change = other.createStatement();
                        Connection third = DriverManager.getConnection(
                            url("locks"), "SA", "");
                        Statement st = third.createStatement()) {
                    s.execute("SET DATABASE TRANSACTION CONTROL " + model);
                    s.execute("CREATE TABLE q(k INT PRIMARY KEY)");
                    s.execute("INSERT INTO q VALUES (7)");
                    create(s, "CASCADE", "NO ACTION");
                    s.execute("ALTER TABLE c ADD COLUMN w INT DEFAULT 7"
                              + " REFERENCES q ON UPDATE CASCADE");
                    s.execute("DELETE FROM g");
                    s.execute("DELETE FROM e");
                    s.execute("DELETE FROM d");
                    s.execute("DELETE FROM c WHERE i <> 1");
                    s.execute("CREATE TRIGGER t BEFORE UPDATE ON " + test[0]
                              + " REFERENCING NEW AS n FOR EACH ROW SET n."
                              + test[1]);
                    c.setAutoCommit(false);
                    other.setAutoCommit(false);

                    String message = model + ' ' + test[3];

                    change.execute(test[2]);

                    Future<Integer> result = executor.submit(
                        () -> s.executeUpdate(test[3]));

                    for (int i = 0; rows(st, "SELECT 1 FROM INFORMATION_SCHEMA"
                            + ".SYSTEM_SESSIONS WHERE LATCH_COUNT > 0")
                                .isEmpty(); i++) {
                        assertTrue(message + " does not wait",
                                   i < 1000 && !result.isDone());
                        Thread.sleep(2);
                    }

                    other.commit();

                    try {
                        assertEquals(1, result.get().intValue());
                        assertEquals(message, "1", test[4]);
                    } catch (ExecutionException e) {
                        assertEquals(message, "23503",
                                     ((SQLException) e.getCause())
                                         .getSQLState());
                        assertEquals(message, "0", test[4]);
                    }

                    c.commit();
                    checkIntegrity(st, message);
                    st.execute("SHUTDOWN");
                } finally {
                    executor.shutdownNow();
                }
            }
        }
    }
}
