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

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * ON UPDATE CASCADE and ON DELETE CASCADE in tables that reference themselves
 * or each other. The actions go on until no more rows reference the changed
 * ones, and the number of the levels is not limited by the stack.
 */
@ForSubject(StatementDML.class)
public class ReferentialActionTest extends TestCase {

    private static final String[] models = { "LOCKS", "MVLOCKS", "MVCC" };

    /** the tables of a tree: all rows in one, or the levels take turns */
    private static final int[] tableCounts = { 1, 2, 3 };

    /** the same change written in different ways */
    private static final String[] updates = {
        "UPDATE %1$s SET a = 2 WHERE id IN (%2$s)",
        "MERGE INTO %1$s USING (SELECT * FROM %1$s WHERE id IN (%2$s)) v"
        + " ON %1$s.id = v.id WHEN MATCHED THEN UPDATE SET a = 2",
        "UPDATE v_%1$s SET a = 2 WHERE id IN (%2$s)",
        "SELECT * FROM %1$s WHERE id IN (%2$s)"
    };

    private static final String[] deletes = {
        "DELETE FROM %1$s WHERE id IN (%2$s)",
        "MERGE INTO %1$s USING (SELECT * FROM %1$s WHERE id IN (%2$s)) v"
        + " ON %1$s.id = v.id WHEN MATCHED THEN DELETE",
        "DELETE FROM v_%1$s WHERE id IN (%2$s)",
        "SELECT * FROM %1$s WHERE id IN (%2$s)"
    };

    private static Connection open(String name) throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:mem:refaction" + name,
                                           "SA", "");
    }

    /** level i is in table i % count, and references the level before */
    private static void create(
            Statement s,
            int count,
            String options)
            throws SQLException {

        for (int i = 0; i < count; i++) {
            s.execute("CREATE TABLE t" + i + "(a INT, id INT, p INT,"
                      + " PRIMARY KEY (a, id))");
            s.execute("CREATE VIEW v_t" + i + " AS SELECT * FROM t" + i);
        }

        for (int i = 0; i < count; i++) {
            s.execute("ALTER TABLE t" + i + " ADD FOREIGN KEY (a, p)"
                      + " REFERENCES t" + (i + count - 1) % count + options);
        }
    }

    private static TreeMap<Integer, String> rows(
            Statement s,
            int count)
            throws SQLException {

        TreeMap<Integer, String> rows = new TreeMap<>();

        for (int i = 0; i < count; i++) {
            try (ResultSet rs = s.executeQuery("SELECT * FROM t" + i)) {
                while (rs.next()) {
                    rows.put(rs.getInt(2), i + " " + rs.getInt(1) + ' '
                                           + rs.getString(3));
                }
            }
        }

        return rows;
    }

    private static void execute(
            Connection c,
            Statement s,
            String sql,
            String table,
            String ids,
            boolean delete)
            throws SQLException {

        sql = String.format(sql, table, ids);

        if (!sql.startsWith("SELECT")) {
            s.execute(sql);

            return;
        }

        try (Statement st = c.createStatement(ResultSet.TYPE_FORWARD_ONLY,
                ResultSet.CONCUR_UPDATABLE);
                ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                if (delete) {
                    rs.deleteRow();
                } else {
                    rs.updateInt(1, 2);
                    rs.updateRow();
                }
            }
        }
    }

    /** random trees, compared with the descendants found by the test */
    public void testTrees() throws Exception {

        int nodes = 40;

        for (String model : models) {
            for (int count : tableCounts) {
                try (Connection c = open("tree");
                        Statement s = c.createStatement()) {
                    s.execute("SET DATABASE TRANSACTION CONTROL " + model);
                    create(s, count, " ON UPDATE CASCADE ON DELETE CASCADE");
                    c.setAutoCommit(false);

                    for (int seed = 0; seed < 40; seed++) {
                        Random random = new Random(seed);
                        int[]  parent = new int[nodes];
                        int[]  level  = new int[nodes];

                        // deep trees and wide ones
                        int width = 1 + random.nextInt(6);

                        for (int i = 1; i < nodes; i++) {
                            parent[i] = random.nextInt(9) == 0
                                        ? 0
                                        : Math.max(0,
                                                   i - 1
                                                   - random.nextInt(width));
                            level[i]  = parent[i] == 0
                                        ? 0
                                        : level[parent[i]] + 1;

                            s.execute("INSERT INTO t" + level[i] % count
                                      + " VALUES (1, " + i + ", "
                                      + (parent[i] == 0
                                         ? "NULL"
                                         : "" + parent[i]) + ")");
                        }

                        TreeMap<Integer, String> before = rows(s, count);

                        s.execute("SAVEPOINT x");

                        // some of the roots in the first table
                        boolean[]     changed = new boolean[nodes];
                        StringBuilder ids     = new StringBuilder("0");

                        for (int i = 1; i < nodes; i++) {
                            if (parent[i] == 0) {
                                changed[i] = random.nextInt(3) > 0;

                                if (changed[i]) {
                                    ids.append(',').append(i);
                                }
                            } else {
                                changed[i] = changed[parent[i]];
                            }
                        }

                        for (int i = 0; i < updates.length * 2; i++) {
                            boolean  delete = i >= updates.length;
                            String[] list   = delete
                                              ? deletes
                                              : updates;
                            String   sql    = list[i % updates.length];
                            String   message = model + ' ' + count + ' '
                                               + seed + ' ' + sql;
                            TreeMap<Integer, String> expected =
                                new TreeMap<>(before);

                            for (int j = 1; j < nodes; j++) {
                                if (changed[j]) {
                                    if (delete) {
                                        expected.remove(j);
                                    } else {
                                        expected.put(j,
                                                     before.get(j).replace(
                                                         " 1 ", " 2 "));
                                    }
                                }
                            }

                            execute(c, s, sql, "t0", ids.toString(), delete);
                            assertEquals(message, expected, rows(s, count));
                            s.execute("ROLLBACK TO SAVEPOINT x");
                            assertEquals(message, before, rows(s, count));
                        }

                        c.rollback();
                        assertTrue(rows(s, count).isEmpty());
                    }

                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    /** a list in which each row references the previous one */
    public void testDepth() throws Exception {

        int size = 30000;

        for (String model : models) {
            for (int count : tableCounts) {
                try (Connection c = open("depth");
                        Statement s = c.createStatement()) {
                    s.execute("SET DATABASE TRANSACTION CONTROL " + model);
                    create(s, count, " ON UPDATE CASCADE ON DELETE CASCADE");
                    s.execute("SET DATABASE REFERENTIAL INTEGRITY FALSE");

                    for (int i = 0; i < count; i++) {
                        s.execute("INSERT INTO t" + i
                                  + " SELECT 1, i, NULLIF(i - 1, 0) FROM"
                                  + " UNNEST(SEQUENCE_ARRAY(1, " + size
                                  + ", 1)) q(i) WHERE MOD(i - 1, " + count
                                  + ") = " + i);
                    }

                    s.execute("SET DATABASE REFERENTIAL INTEGRITY TRUE");
                    assertEquals(1, s.executeUpdate(
                        "UPDATE t0 SET a = 2 WHERE id = 1"));

                    TreeMap<Integer, String> rows = rows(s, count);

                    assertEquals(size, rows.size());

                    for (String row : rows.values()) {
                        assertTrue(row, row.contains(" 2 "));
                    }

                    assertEquals(1, s.executeUpdate(
                        "DELETE FROM t0 WHERE id = 1"));
                    assertEquals(0, rows(s, count).size());
                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    /** rows that reference themselves and each other */
    public void testCycles() throws Exception {

        for (String model : models) {
            try (Connection c = open("cycle");
                    Statement s = c.createStatement()) {
                s.execute("SET DATABASE TRANSACTION CONTROL " + model);
                s.execute("CREATE TABLE x(a INT PRIMARY KEY, b INT)");
                s.execute("CREATE TABLE y(a INT PRIMARY KEY REFERENCES x"
                          + " ON UPDATE CASCADE ON DELETE CASCADE)");
                s.execute("SET DATABASE REFERENTIAL INTEGRITY FALSE");
                s.execute("ALTER TABLE x ADD FOREIGN KEY (a) REFERENCES y"
                          + " ON UPDATE CASCADE ON DELETE CASCADE");
                s.execute("INSERT INTO x VALUES (1, 1), (2, 2), (3, 3)");
                s.execute("INSERT INTO y VALUES (1), (2), (3)");
                s.execute("SET DATABASE REFERENTIAL INTEGRITY TRUE");
                s.execute("UPDATE x SET a = a + 1");
                s.execute("UPDATE y SET a = 9 WHERE a = 4");
                assertRows(s, "SELECT * FROM x ORDER BY b",
                           "(2,1)(3,2)(9,3)");
                assertRows(s, "SELECT * FROM y ORDER BY a", "(2)(3)(9)");
                s.execute("DELETE FROM y WHERE a = 9");
                s.execute("DELETE FROM x WHERE a = 2");
                assertRows(s, "SELECT * FROM x", "(3,2)");
                assertRows(s, "SELECT * FROM y", "(3)");

                // a -> b -> c -> a, and a row that is its own parent
                s.execute("CREATE TABLE z(a INT, id INT, p INT,"
                          + " PRIMARY KEY (a, id), FOREIGN KEY (a, p)"
                          + " REFERENCES z ON UPDATE CASCADE"
                          + " ON DELETE CASCADE)");
                s.execute("INSERT INTO z VALUES (1, 1, 3), (1, 2, 1),"
                          + " (1, 3, 2), (1, 4, 4), (1, 5, 4), (1, 6, 5)");
                s.execute("UPDATE z SET a = 2 WHERE id = 2");
                assertRows(s, "SELECT * FROM z ORDER BY id",
                           "(2,1,3)(2,2,1)(2,3,2)(1,4,4)(1,5,4)(1,6,5)");
                s.execute("UPDATE z SET a = 3 WHERE id = 4");
                assertRows(s, "SELECT * FROM z ORDER BY id",
                           "(2,1,3)(2,2,1)(2,3,2)(3,4,4)(3,5,4)(3,6,5)");
                s.execute("DELETE FROM z WHERE id = 4");
                s.execute("DELETE FROM z WHERE id = 3");
                assertRows(s, "SELECT * FROM z", "");
                s.execute("SHUTDOWN");
            }
        }
    }

    /** other actions after some levels of cascades */
    public void testMixedActions() throws Exception {

        String[][] tests = {
            { "SET NULL", "(2,1)(2,2)(2,3)(2,4)", "(1,null)(2,null)(3,null)" },
            { "SET DEFAULT", "(2,1)(2,2)(2,3)(2,4)", "(1,7)(2,7)(3,7)" },
            { "CASCADE", "(2,1)(2,2)(2,3)(2,4)", "(1,2)(2,2)(3,2)" },
            { "NO ACTION", null, null }, { "RESTRICT", null, null }
        };

        for (String[] test : tests) {
            try (Connection c = open("mixed");
                    Statement s = c.createStatement()) {
                create(s, 1, " ON UPDATE CASCADE ON DELETE CASCADE");
                s.execute("INSERT INTO t0 VALUES (1, 1, NULL), (1, 2, 1),"
                          + " (1, 3, 2), (1, 4, 3), (7, 4, NULL)");

                // references the row of the fourth level
                s.execute("CREATE TABLE u(i INT, k INT DEFAULT 4,"
                          + " a INT DEFAULT 7, FOREIGN KEY (a, k) REFERENCES"
                          + " t0 ON UPDATE " + test[0] + " ON DELETE "
                          + test[0] + ")");
                s.execute("INSERT INTO u VALUES (1, 4, 1), (2, 4, 1),"
                          + " (3, 4, 1)");

                for (String sql : new String[]{
                    "UPDATE t0 SET a = 2 WHERE id = 1",
                    "DELETE FROM t0 WHERE id = 1" }) {
                    try {
                        s.execute(sql);
                        assertNotNull(test[0] + ' ' + sql, test[1]);
                    } catch (SQLException e) {
                        assertNull(test[0] + ' ' + sql + ' ' + e, test[1]);
                        assertEquals("23", e.getSQLState().substring(0, 2));
                        assertRows(s, "SELECT a, id FROM t0 ORDER BY a, id",
                                   "(1,1)(1,2)(1,3)(1,4)(7,4)");
                        assertRows(s, "SELECT i, a FROM u ORDER BY i",
                                   "(1,1)(2,1)(3,1)");

                        continue;
                    }

                    if (sql.startsWith("UPDATE")) {
                        assertRows(s, "SELECT a, id FROM t0 ORDER BY a, id",
                                   test[1] + "(7,4)");
                        assertRows(s, "SELECT i, a FROM u ORDER BY i",
                                   test[2]);
                    } else {
                        assertRows(s, "SELECT a, id FROM t0", "(7,4)");
                        assertRows(s, "SELECT i, a FROM u ORDER BY i",
                                   test[0].equals("CASCADE")
                                   ? ""
                                   : test[2]);
                    }
                }

                s.execute("SHUTDOWN");
            }
        }
    }

    /** the triggers are fired once for each row on each level */
    public void testTriggers() throws Exception {

        try (Connection c = open("trigger");
                Statement s = c.createStatement()) {
            create(s, 1, " ON UPDATE CASCADE ON DELETE CASCADE");
            s.execute("CREATE TABLE l(e CHAR, id INT, a INT)");
            s.execute("CREATE TRIGGER u AFTER UPDATE ON t0 REFERENCING NEW AS n"
                      + " FOR EACH ROW INSERT INTO l VALUES ('U', n.id, n.a)");
            s.execute("CREATE TRIGGER d AFTER DELETE ON t0 REFERENCING OLD AS o"
                      + " FOR EACH ROW INSERT INTO l VALUES ('D', o.id, o.a)");
            s.execute("INSERT INTO t0 VALUES (1, 1, NULL), (1, 2, 1),"
                      + " (1, 3, 1), (1, 4, 3), (1, 5, 4), (1, 6, NULL)");
            s.execute("UPDATE t0 SET a = 2 WHERE id = 1");
            assertRows(s, "SELECT * FROM l ORDER BY id",
                       "(U,1,2)(U,2,2)(U,3,2)(U,4,2)(U,5,2)");
            s.execute("DELETE FROM l");
            s.execute("DELETE FROM t0 WHERE id = 1");
            assertRows(s, "SELECT * FROM l ORDER BY id",
                       "(D,1,2)(D,2,2)(D,3,2)(D,4,2)(D,5,2)");
            s.execute("SHUTDOWN");
        }
    }

    private static void assertRows(
            Statement s,
            String sql,
            String expected)
            throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(i > 1
                              ? ","
                              : "(").append(rs.getString(i));
                }

                sb.append(')');
            }
        }

        assertEquals(sql, expected, sb.toString());
    }
}
