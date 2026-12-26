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
 * Foreign keys of system versioned tables. Only the current rows have foreign
 * keys and can be referenced, the historic ones have no part in them.
 */
@ForSubject(Constraint.class)
public class SystemVersionedForeignKeyTest extends TestCase {

    private static final String VERSIONED =
        ", s TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW START,"
        + " e TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW END,"
        + " PERIOD FOR SYSTEM_TIME(s, e)) WITH SYSTEM VERSIONING";
    private static final String[] models = { "LOCKS", "MVLOCKS", "MVCC" };

    private static Connection open() throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:mem:versionedfk", "SA",
                                           "");
    }

    protected void tearDown() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement()) {
            s.execute("SHUTDOWN");
        }
    }

    private static void create(
            Statement s,
            String model,
            boolean parent,
            boolean child,
            String actions)
            throws SQLException {

        s.execute("DROP SCHEMA PUBLIC CASCADE");
        s.execute("SET DATABASE TRANSACTION CONTROL " + model);
        s.execute("CREATE TABLE p(id INT PRIMARY KEY, u INT UNIQUE, x INT"
                  + (parent
                     ? VERSIONED
                     : ")"));
        s.execute("CREATE TABLE c(id INT PRIMARY KEY,"
                  + " pid INT CONSTRAINT fk1 REFERENCES p" + actions
                  + ", u INT REFERENCES p(u)" + actions + (child
                ? VERSIONED
                : ")"));
        s.execute("INSERT INTO p(id, u, x) VALUES (1, 10, 0), (2, 20, 0),"
                  + " (3, 30, 0), (4, 40, 0)");
    }

    private static void execute(Statement s, String sql, String state) {

        try {
            s.execute(sql);
            assertNull(sql, state);
        } catch (SQLException e) {
            assertEquals(sql + ' ' + e, state, e.getSQLState());
        }
    }

    private static String rows(Statement s, String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append('(');

                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(i > 1
                              ? ","
                              : "").append(rs.getString(i));
                }

                sb.append(')');
            }
        }

        return sb.toString();
    }

    /** keys that only the historic rows have */
    public void testRemovedKeys() throws Exception {

        String parent = "23503";

        for (String model : models) {
            for (int i = 0; i < 4; i++) {
                try (Connection c = open(); Statement s = c.createStatement()) {
                    create(s, model, i % 2 == 0, i > 1, "");

                    // 1 is updated, 2 is deleted, 3 has a new key
                    s.execute("UPDATE p SET x = 1 WHERE id = 1");
                    s.execute("DELETE FROM p WHERE id = 2");
                    s.execute("UPDATE p SET id = 5, u = 50 WHERE id = 3");
                    execute(s, "INSERT INTO c(id, pid) VALUES (1, 1)", null);
                    execute(s, "INSERT INTO c(id, pid) VALUES (2, 2)", parent);
                    execute(s, "INSERT INTO c(id, pid) VALUES (3, 3)", parent);
                    execute(s, "INSERT INTO c(id, u) VALUES (4, 20)", parent);
                    execute(s, "INSERT INTO c(id, u) VALUES (5, 30)", parent);
                    execute(s, "INSERT INTO c(id, u) VALUES (6, 50)", null);
                    execute(s, "UPDATE c SET pid = 2", parent);
                    execute(s, "UPDATE c SET u = 30", parent);
                    execute(s, "MERGE INTO c USING (VALUES (1)) v(a) ON id = a"
                            + " WHEN MATCHED THEN UPDATE SET pid = 3", parent);
                    execute(s, "UPDATE c SET pid = 5", null);

                    // the references to the key of a row are changed first
                    execute(s, "DELETE FROM p WHERE id = 5", "23504");
                    execute(s, "UPDATE p SET id = 6 WHERE id = 5", "23504");
                    execute(s, "UPDATE p SET x = 6 WHERE id = 5", null);
                    execute(s, "UPDATE c SET pid = 4, u = 40", null);
                    execute(s, "DELETE FROM p WHERE id = 5", null);
                    execute(s, "INSERT INTO c(id, pid) VALUES (7, 5)", parent);

                    // the key is back
                    execute(s, "INSERT INTO p(id, u) VALUES (5, 50)", null);
                    execute(s, "INSERT INTO c(id, pid) VALUES (7, 5)", null);
                    assertEquals("(1,4,40)(6,4,40)(7,5,null)",
                                 rows(s, "SELECT id, pid, u FROM c"
                                         + " ORDER BY id"));

                    // the historic rows need no parent
                    s.execute("DELETE FROM c");
                    s.execute("DELETE FROM p");
                    s.execute("ALTER TABLE c DROP CONSTRAINT fk1");
                    s.execute("ALTER TABLE c ADD FOREIGN KEY (pid)"
                              + " REFERENCES p(id) ON DELETE CASCADE");
                    execute(s, "INSERT INTO c(id, pid) VALUES (7, 5)", parent);
                }
            }
        }
    }

    /** the actions change only the current rows */
    public void testActions() throws Exception {

        String[][] tests = {
            { " ON UPDATE CASCADE ON DELETE CASCADE", "(1,9)(2,9)", "" },
            { " ON UPDATE SET NULL ON DELETE SET NULL", "(1,null)(2,null)",
              "(1,null)(2,null)" }
        };

        for (String model : models) {
            for (String[] test : tests) {
                for (int i = 0; i < 4; i++) {
                    try (Connection c = open();
                            Statement s = c.createStatement()) {
                        create(s, model, i % 2 == 0, i > 1, test[0]);
                        s.execute("INSERT INTO c(id, pid) VALUES (1, 1),"
                                  + " (2, 1), (3, 1), (4, 1)");
                        s.execute("DELETE FROM c WHERE id = 3");
                        s.execute("UPDATE c SET pid = 4 WHERE id = 4");
                        s.execute("UPDATE p SET x = 2");
                        s.execute("UPDATE p SET id = 9 WHERE id = 1");
                        assertEquals(test[1] + "(4,4)",
                                     rows(s, "SELECT id, pid FROM c"
                                             + " ORDER BY id"));
                        s.execute("DELETE FROM p WHERE id = 9");
                        assertEquals(test[2] + "(4,4)",
                                     rows(s, "SELECT id, pid FROM c"
                                             + " ORDER BY id"));
                    }
                }
            }
        }
    }

    /** the parent is removed by another transaction */
    public void testTransactions() throws Exception {

        for (String model : models) {
            for (String change : new String[]{ "DELETE FROM p WHERE id = 1",
                    "UPDATE p SET id = 9 WHERE id = 1",
                    "UPDATE p SET x = 9 WHERE id = 1" }) {
                for (boolean commit : new boolean[]{ true, false }) {
                    ExecutorService executor =
                        Executors.newSingleThreadExecutor();
                    boolean         accepted = !commit
                                               || change.contains("x = 9");
                    String          message  = model + ' ' + change + ' '
                                               + commit;

                    try (Connection c = open();
                            Statement s = c.createStatement();
                            Connection other = open();
                            Statement st = other.createStatement()) {
                        create(s, model, true, true, "");
                        c.setAutoCommit(false);
                        s.execute(change);

                        Future<?> insert = executor.submit(() -> {
                            st.execute("INSERT INTO c(id, pid) VALUES (1, 1)");

                            return null;
                        });

                        Thread.sleep(20);

                        if (commit) {
                            c.commit();
                        } else {
                            c.rollback();
                        }

                        try {
                            insert.get();
                            assertTrue(message, accepted);
                        } catch (ExecutionException e) {
                            assertFalse(message, accepted);
                            assertEquals(message, "23503",
                                         ((SQLException) e.getCause())
                                             .getSQLState());
                        }

                        assertEquals(message, "",
                                     rows(st, "SELECT id FROM c WHERE pid"
                                              + " NOT IN (SELECT id FROM p)"));
                        c.commit();
                    } finally {
                        executor.shutdownNow();
                    }
                }
            }
        }
    }
}
