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
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Foreign keys in MVCC, where the statements of transactions do not lock the
 * tables. A statement waits only when its result depends on the other
 * transaction, and is refused only when the other transaction has committed.
 */
@ForSubject(TransactionManagerMVCC.class)
public class ForeignKeyMvccTest extends TestCase {

    private static final String[] TABLES = {
        "CREATE TABLE p(id INT PRIMARY KEY, u INT UNIQUE, v INT)",
        "CREATE TABLE c(id INT PRIMARY KEY, f INT REFERENCES p(id), v INT)",
        "INSERT INTO p VALUES (1, 10, 0), (2, 20, 0), (3, 30, 0)",
        "INSERT INTO c VALUES (1, 1, 0), (9, NULL, 0)"
    };
    private static final AtomicInteger databases = new AtomicInteger();

    private ExecutorService executor;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        executor = Executors.newCachedThreadPool();
    }

    protected void tearDown() throws Exception {
        executor.shutdownNow();
        super.tearDown();
    }

    /** the key is removed, or not, by a transaction that is not finished */
    public void testAddReference() throws Exception {

        String add = "b INSERT INTO c VALUES (2, 2, 0)";

        check("ok, waits, ok, b 23503", "ok, 40001, ok",
              "a DELETE FROM p WHERE id = 2", add, "a COMMIT");
        check("ok, waits, ok, b ok", "ok, 40001, ok",
              "a DELETE FROM p WHERE id = 2", add, "a ROLLBACK");
        check("ok, waits, ok, b 23503", "ok, 40001, ok",
              "a UPDATE p SET id = 5 WHERE id = 2", add, "a COMMIT");

        // a savepoint gives the key back, but the statement of b is waiting
        check("ok, ok, waits, ok, ok, b ok", "ok, ok, 40001, ok, ok",
              "a SAVEPOINT s", "a DELETE FROM p WHERE id = 2", add,
              "a ROLLBACK TO SAVEPOINT s", "a COMMIT");
        check("ok, ok, ok, ok, ok", null,
              "a SAVEPOINT s", "a DELETE FROM p WHERE id = 2",
              "a ROLLBACK TO SAVEPOINT s", add, "a COMMIT");

        // the key is there however the other transaction ends
        for (String end : new String[]{ "a COMMIT", "a ROLLBACK" }) {
            check("ok, ok, ok", null,
                  "a UPDATE p SET v = 1 WHERE id = 2", add, end);
            check("ok, ok, ok", null,
                  "a UPDATE p SET id = 2, v = 1 WHERE id = 2", add, end);
            check("ok, ok, ok, ok", null,
                  "a UPDATE p SET v = 1", "a UPDATE p SET v = 2", add, end);
            check("ok, ok, ok", null,
                  "a DELETE FROM p WHERE id = 3", add, end);

            // it was removed for a while, and a savepoint may remove it again
            check("ok, ok, waits, ok, b ok", "ok, ok, 40001, ok",
                  "a DELETE FROM p WHERE id = 2",
                  "a INSERT INTO p VALUES (2, 20, 7)", add, end);
            check("ok, ok, waits, ok, b ok", "ok, ok, 40001, ok",
                  "a UPDATE p SET id = 7 WHERE id = 2",
                  "a UPDATE p SET id = 2 WHERE id = 7", add, end);
            check("ok, waits, ok, b ok", "ok, 40001, ok",
                  "a UPDATE p SET id = CASE id WHEN 2 THEN 3 ELSE 2 END"
                  + " WHERE id IN (2, 3)", add, end);
        }

        // the updated row is deleted
        check("ok, ok, waits, ok, b 23503", "ok, ok, 40001, ok",
              "a UPDATE p SET v = 1", "a DELETE FROM p WHERE id = 2", add,
              "a COMMIT");
        check("ok, ok, waits, ok, b ok", "ok, ok, 40001, ok",
              "a UPDATE p SET v = 1", "a DELETE FROM p WHERE id = 2", add,
              "a ROLLBACK");
        check("ok, ok, waits, ok, b 23503", "ok, ok, 40001, ok",
              "a UPDATE p SET v = 1", "a UPDATE p SET id = 7 WHERE id = 2",
              add, "a COMMIT");

        // a key that is not committed is not there
        check("ok, 23503, ok", null,
              "a INSERT INTO p VALUES (4, 40, 0)",
              "b INSERT INTO c VALUES (2, 4, 0)", "a COMMIT");
        check("ok, ok, ok", "ok, ok, 23503",
              "a INSERT INTO p VALUES (4, 40, 0)", "a COMMIT",
              "b INSERT INTO c VALUES (2, 4, 0)");
        check("ok, ok, 23503", "ok, ok, 40001",
              "a DELETE FROM p WHERE id = 2", "a COMMIT", add);
        check("ok, ok, ok", null,
              "a UPDATE p SET v = 1 WHERE id = 2", "a COMMIT", add);
        check("ok, ok, ok, ok", null,
              "a DELETE FROM p WHERE id = 2",
              "a INSERT INTO p VALUES (2, 20, 7)", "a COMMIT", add);

        // the own changes
        check("ok, 23503", null, "b DELETE FROM p WHERE id = 2", add);
        check("ok, ok", null, "b INSERT INTO p VALUES (4, 40, 0)",
              "b INSERT INTO c VALUES (2, 4, 0)");
        check("ok, ok, ok", null, "b DELETE FROM p WHERE id = 2",
              "b INSERT INTO p VALUES (2, 20, 7)", add);
    }

    /** other statements that add a reference */
    public void testChangeReference() throws Exception {

        String[] changes = {
            "UPDATE c SET f = 2 WHERE id = 9", "UPDATE c SET f = 2",
            "UPDATE c SET (f, v) = (2, 1) WHERE id = 1",
            "INSERT INTO c SELECT 5, id, 0 FROM p WHERE id = 2",
            "INSERT INTO c VALUES (5, 3, 0), (6, 2, 0), (7, NULL, 0)",
            "MERGE INTO c USING (VALUES (9)) x(a) ON id = x.a"
            + " WHEN MATCHED THEN UPDATE SET f = 2"
        };

        for (String change : changes) {
            boolean reads = change.contains("SELECT");

            check("ok, waits, ok, b 23503".replace(
                      "23503", reads ? "ok" : "23503"), "ok, 40001, ok",
                  "a DELETE FROM p WHERE id = 2", "b " + change, "a COMMIT");
            check("ok, waits, ok, b ok", "ok, 40001, ok",
                  "a DELETE FROM p WHERE id = 2", "b " + change, "a ROLLBACK");
        }

        // the value of the reference stays
        check("ok, ok, ok", null, "a UPDATE p SET v = 1",
              "b UPDATE c SET v = 1", "a COMMIT");
        check("ok, ok, ok", null, "a UPDATE p SET v = 1",
              "b UPDATE c SET f = f, v = 1", "a COMMIT");
        check("ok, ok, waits, ok, b 23504", "ok, ok, 40001, ok",
              "a INSERT INTO c VALUES (2, 2, 0)", "a UPDATE c SET f = f",
              "b DELETE FROM p WHERE id = 2", "a COMMIT");
    }

    /** the references of a transaction that is not finished */
    public void testRemoveKey() throws Exception {

        for (String remove : new String[] {
            "b DELETE FROM p WHERE id = 2", "b DELETE FROM p WHERE id >= 2",
            "b UPDATE p SET id = 5 WHERE id = 2",
            "b MERGE INTO p USING (VALUES (2)) x(a) ON id = x.a"
            + " WHEN MATCHED THEN DELETE"
        }) {
            check("ok, waits, ok, b 23504", "ok, 40001, ok",
                  "a INSERT INTO c VALUES (2, 2, 0)", remove, "a COMMIT");
            check("ok, waits, ok, b ok", "ok, 40001, ok",
                  "a INSERT INTO c VALUES (2, 2, 0)", remove, "a ROLLBACK");
            check("ok, waits, ok, b 23504", "ok, 40001, ok",
                  "a UPDATE c SET f = 2 WHERE id = 1", remove, "a COMMIT");
            check("ok, ok, 23504", "ok, ok, 40001",
                  "a INSERT INTO c VALUES (2, 2, 0)", "a COMMIT", remove);

            // the other transaction has removed its reference, and may get it
            // back with a savepoint
            check("ok, ok, waits, ok, b ok", "ok, ok, 40001, ok",
                  "a INSERT INTO c VALUES (2, 2, 0)",
                  "a DELETE FROM c WHERE id = 2", remove, "a COMMIT");
            check("ok, ok, waits, ok, b ok", "ok, ok, 40001, ok",
                  "a INSERT INTO c VALUES (2, 2, 0)",
                  "a UPDATE c SET f = 3 WHERE id = 2",
                  remove.replace(">=", "="), "a COMMIT");
            check("ok, ok, ok, waits, ok, ok, b 23504",
                  "ok, ok, ok, 40001, ok, ok",
                  "a INSERT INTO c VALUES (2, 2, 0)", "a SAVEPOINT s",
                  "a DELETE FROM c WHERE id = 2", remove,
                  "a ROLLBACK TO SAVEPOINT s", "a COMMIT");

            // the statement that removes the reference is refused later
            check("ok, waits, 23505, ok, b 23504", "ok, 40001, 23505, ok",
                  "a INSERT INTO c VALUES (2, 2, 0)", remove,
                  "a UPDATE c SET f = 3, id = 1 WHERE id = 2", "a COMMIT");
            check("ok, ok, ok, ok", null,
                  "a INSERT INTO c VALUES (2, 2, 0)",
                  "a DELETE FROM c WHERE id = 2", "a COMMIT", remove);

            // or has kept it
            check("ok, ok, waits, ok, b 23504", "ok, ok, 40001, ok",
                  "a INSERT INTO c VALUES (2, 2, 0)",
                  "a UPDATE c SET v = 1 WHERE id = 2", remove, "a COMMIT");
        }

        // the key stays
        check("ok, ok, ok", null, "a INSERT INTO c VALUES (2, 2, 0)",
              "b UPDATE p SET v = 1", "a COMMIT");
        check("ok, ok, ok", null, "a INSERT INTO c VALUES (2, 2, 0)",
              "b UPDATE p SET id = id, u = u + 1", "a COMMIT");
        check("ok, ok, ok", null, "a INSERT INTO c VALUES (2, 2, 0)",
              "b UPDATE p SET id = CASE id WHEN 2 THEN 3 ELSE 2 END"
              + " WHERE id IN (2, 3)", "a COMMIT");
        check("ok, ok, ok", null, "a INSERT INTO c VALUES (2, 2, 0)",
              "b DELETE FROM p WHERE id = 3", "a COMMIT");
        check("ok, ok, ok", null, "a INSERT INTO c VALUES (2, NULL, 0)",
              "b DELETE FROM p WHERE id = 3", "a COMMIT");
    }

    /** the only reference is changed by a transaction that is not finished */
    public void testRemovedReference() throws Exception {

        for (String remove : new String[] {
            "b DELETE FROM p WHERE id = 1",
            "b UPDATE p SET id = 5 WHERE id = 1", "b TRUNCATE TABLE p"
        }) {
            boolean all = remove.contains("TRUNCATE");

            for (String change : new String[] {
                "a DELETE FROM c", "a UPDATE c SET f = 3"
            }) {
                String after = all && change.contains("UPDATE")
                               ? "23504"
                               : "ok";

                check("ok, waits, ok, b " + after, "ok, 40001, ok", change,
                      remove, "a COMMIT");
                check("ok, waits, ok, b 23504", "ok, 40001, ok", change,
                      remove, "a ROLLBACK");
                check("ok, ok, " + after, "ok, ok, 40001", change, "a COMMIT",
                      remove);
            }

            // another row references the key too
            check("ok, 23504, ok", null,
                  "c INSERT INTO c VALUES (4, 1, 0)",
                  "a DELETE FROM c WHERE id = 1", remove, "a COMMIT");
            check("ok, 23504, ok", null,
                  "c INSERT INTO c VALUES (0, 1, 0)",
                  "a DELETE FROM c WHERE id = 1", remove, "a COMMIT");
            check("ok, waits, ok, b 23504", "ok, 40001, ok",
                  "a UPDATE c SET v = 1", remove, "a COMMIT");
        }

        check("ok, waits, ok, b 23504", "ok, 40001, ok",
              "c DELETE FROM c", "a INSERT INTO c VALUES (2, 2, 0)",
              "b TRUNCATE TABLE p", "a COMMIT");
        check("ok, waits, ok, b ok", "ok, 40001, ok",
              "c DELETE FROM c", "a INSERT INTO c VALUES (2, 2, 0)",
              "b TRUNCATE TABLE p", "a ROLLBACK");
        check("ok, waits, ok, b 23503", "ok, 40001, ok",
              "c DELETE FROM c", "a TRUNCATE TABLE p",
              "b INSERT INTO c VALUES (2, 2, 0)", "a COMMIT");
    }

    /** the actions of the foreign keys, to the second level */
    public void testActions() throws Exception {

        String[] tables = {
            "CREATE TABLE p(id INT PRIMARY KEY, u INT UNIQUE, v INT)",
            "CREATE TABLE c(id INT PRIMARY KEY, f INT DEFAULT 3 REFERENCES"
            + " p(id) ON DELETE CASCADE ON UPDATE CASCADE, v INT)",
            "CREATE TABLE d(id INT PRIMARY KEY, f INT REFERENCES c(id)"
            + " ON DELETE CASCADE, g INT DEFAULT 3 REFERENCES p(id) ON DELETE"
            + " SET DEFAULT ON UPDATE SET NULL)",
            "INSERT INTO p VALUES (1, 10, 0), (2, 20, 0), (3, 30, 0)",
            "INSERT INTO c VALUES (1, 1, 0), (9, NULL, 0)",
            "INSERT INTO d VALUES (1, 1, 2)"
        };

        // d references c, which is deleted with p
        check(tables, "ok, waits, ok, b 23503", "ok, 40001, ok",
              "a DELETE FROM p WHERE id = 1", "b INSERT INTO d VALUES (2, 1, 2)",
              "a COMMIT");
        check(tables, "ok, waits, ok, b ok; [[1, 1, 2], [2, 1, 2]]",
              "ok, 40001, ok; [[1, 1, 2]]", "a DELETE FROM p WHERE id = 1",
              "b INSERT INTO d VALUES (2, 1, 2)", "a ROLLBACK", "SELECT d");
        check(tables, "ok, waits, ok, b ok; []",
              "ok, 40001, ok; [[1, 1, 2], [2, 1, 2]]",
              "a INSERT INTO d VALUES (2, 1, 2)", "b DELETE FROM p WHERE id = 1",
              "a COMMIT", "SELECT d");
        check(tables, "ok, waits, ok, b ok; [[1, 1, 3], [2, 1, 3]]",
              "ok, 40001, ok; [[1, 1, 2], [2, 1, 2]]",
              "a INSERT INTO d VALUES (2, 1, 2)", "b DELETE FROM p WHERE id = 2",
              "a COMMIT", "SELECT d");
        check(tables, "ok, waits, ok, b ok; [[1, 1, null], [2, 1, null]]",
              "ok, 40001, ok; [[1, 1, 2], [2, 1, 2]]",
              "a INSERT INTO d VALUES (2, 1, 2)",
              "b UPDATE p SET id = 7 WHERE id = 2", "a COMMIT", "SELECT d");
        check(tables, "ok, waits, ok, b ok; [[1, 7, 0], [2, 7, 0], [9, null, 0]]",
              "ok, 40001, ok; [[1, 1, 0], [2, 1, 0], [9, null, 0]]",
              "a INSERT INTO c VALUES (2, 1, 0)",
              "b UPDATE p SET id = 7 WHERE id = 1", "a COMMIT", "SELECT c");

        // the default is a key that the other transaction removes
        check(tables, "ok, waits, ok, b 23503", "ok, 40001, ok",
              "a DELETE FROM p WHERE id = 3", "b DELETE FROM p WHERE id = 2",
              "a COMMIT");
        check(tables, "ok, waits, ok, b ok; [[1, 1, 3]]",
              "ok, 40001, ok; [[1, 1, 2]]",
              "a DELETE FROM p WHERE id = 3", "b DELETE FROM p WHERE id = 2",
              "a ROLLBACK", "SELECT d");

        // an action updates one reference of a row and keeps the other one
        check(tables, "ok, ok, waits, ok, b ok; []",
              "ok, ok, 40001, ok; [[1, 1, 3], [2, 1, 3]]",
              "a INSERT INTO d VALUES (2, 1, 2)", "a DELETE FROM p WHERE id = 2",
              "b DELETE FROM c WHERE id = 1", "a COMMIT", "SELECT d");
    }

    /** two transactions that wait for each other */
    public void testDeadlock() throws Exception {
        check("ok, ok, waits, 40001, b ok", "ok, ok, 40001, ok",
              "a INSERT INTO c VALUES (2, 2, 0)",
              "b INSERT INTO c VALUES (3, 3, 0)", "b DELETE FROM p WHERE id = 2",
              "a DELETE FROM p WHERE id = 3");
        check("ok, ok, waits, 40001, b ok", "ok, ok, 40001, ok",
              "a DELETE FROM p WHERE id = 2", "b DELETE FROM p WHERE id = 3",
              "b INSERT INTO c VALUES (2, 2, 0)",
              "a INSERT INTO c VALUES (3, 3, 0)");
    }

    /**
     * Many transactions at once, with tables in memory and on disk, in all
     * modes. The keys are few, so that most statements meet another one.
     */
    public void testManyTransactions() throws Exception {

        List<Future<String>> results = new ArrayList<>();
        File                 dir     =
            Files.createTempDirectory("fkmv").toFile();

        try {
            for (String mode : new String[]{ "LOCKS", "MVLOCKS", "MVCC" }) {
                for (String type : new String[]{ "MEMORY", "CACHED" }) {
                    for (int isolation : new int[] {
                        Connection.TRANSACTION_READ_COMMITTED,
                        Connection.TRANSACTION_SERIALIZABLE
                    }) {
                        String url = "jdbc:hsqldb:file:"
                                     + new File(dir, mode + type + isolation)
                                     + "/db";

                        results.add(executor.submit(new Callable<String>() {

                            public String call() throws Exception {
                                return testMany(url, mode, type, isolation);
                            }
                        }));
                    }
                }
            }

            for (Future<String> result : results) {
                assertEquals("", result.get(120, TimeUnit.SECONDS));
            }
        } finally {
            delete(dir);
        }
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

    private String testMany(String url, String mode, String type,
                            int isolation) throws Exception {

        String        name   = mode + " " + type + " " + isolation + ": ";
        AtomicInteger done   = new AtomicInteger();
        List<Future<String>> results = new ArrayList<>();

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            st.execute("SET FILES WRITE DELAY 10");
            st.execute("SET DATABASE TRANSACTION CONTROL " + mode);
            st.execute("CREATE " + type + " TABLE p(id INT PRIMARY KEY, v INT)");
            st.execute("CREATE " + type + " TABLE c(id INT IDENTITY PRIMARY KEY,"
                       + " f INT REFERENCES p(id), v INT)");
            st.execute("CREATE " + type + " TABLE d(id INT IDENTITY PRIMARY KEY,"
                       + " f INT REFERENCES p(id) ON DELETE CASCADE ON UPDATE"
                       + " CASCADE, g INT REFERENCES c(id) ON DELETE SET NULL)");
            st.execute("INSERT INTO p SELECT n, 0 FROM"
                       + " UNNEST(SEQUENCE_ARRAY(1, 6, 1)) t(n)");

            for (int i = 0; i < 6; i++) {
                Random random = new Random(i);

                results.add(executor.submit(new Callable<String>() {

                    public String call() throws Exception {
                        return change(url, isolation, random, done);
                    }
                }));
            }

            StringBuilder errors = new StringBuilder();

            for (Future<String> result : results) {
                errors.append(result.get(100, TimeUnit.SECONDS));
            }

            for (String sql : new String[] {
                "SELECT f FROM c WHERE f IS NOT NULL AND f NOT IN (SELECT id"
                + " FROM p)",
                "SELECT f FROM d WHERE f NOT IN (SELECT id FROM p)",
                "SELECT g FROM d WHERE g IS NOT NULL AND g NOT IN (SELECT id"
                + " FROM c)"
            }) {
                List<String> orphans = getRows(st, sql);

                if (!orphans.isEmpty()) {
                    errors.append(sql).append(": ").append(orphans);
                }
            }

            if (done.get() < 100) {
                errors.append("only ").append(done.get()).append(" done");
            }

            st.execute("SHUTDOWN");

            return errors.length() == 0
                   ? ""
                   : name + errors;
        }
    }

    /** returns the unexpected errors */
    private static String change(String url, int isolation, Random random,
                                 AtomicInteger done) throws SQLException {

        String[] changes = {
            "INSERT INTO p VALUES (?, 0)", "DELETE FROM p WHERE id = ?",
            "UPDATE p SET v = v + 1 WHERE id = ?",
            "UPDATE p SET id = ? WHERE id = ?", "INSERT INTO c(f) VALUES (?)",
            "INSERT INTO c(f) VALUES (?)", "UPDATE c SET f = ? WHERE f = ?",
            "DELETE FROM c WHERE f = ?", "DELETE FROM c WHERE f = ?",
            "INSERT INTO d(f, g) VALUES (?, (SELECT MAX(id) FROM c))",
            "UPDATE d SET f = ? WHERE f = ?",
            "INSERT INTO d(f, g) SELECT ?, id FROM c"
        };
        StringBuilder errors = new StringBuilder();

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            c.setTransactionIsolation(isolation);
            c.setAutoCommit(false);

            for (int i = 0; i < 150; i++) {
                for (int j = random.nextInt(4); j >= 0; j--) {
                    String sql = changes[random.nextInt(changes.length)];

                    while (sql.contains("?")) {
                        sql = sql.replaceFirst("[?]",
                                               "" + (1 + random.nextInt(6)));
                    }

                    String state = execute(c, sql);

                    if (state.equals("ok")) {
                        done.incrementAndGet();
                    } else if (state.equals("40001")) {
                        break;
                    } else if (!state.startsWith("23")) {
                        errors.append(sql).append(": ").append(state);
                        errors.append("; ");
                    }
                }

                if (random.nextInt(4) == 0) {
                    c.rollback();
                } else {
                    c.commit();
                }
            }
        }

        return errors.toString();
    }

    private void check(String expected, String expectedSnapshot,
                       String... steps) throws Exception {
        check(TABLES, expected, expectedSnapshot, steps);
    }

    private void check(String[] tables, String expected,
                       String expectedSnapshot,
                       String... steps) throws Exception {

        String sql = String.join("; ", steps);

        assertEquals(sql, expected,
                     run(tables, Connection.TRANSACTION_READ_COMMITTED, steps));

        if (expectedSnapshot == null) {
            expectedSnapshot = expected;
        }

        assertEquals("snapshot: " + sql, expectedSnapshot,
                     run(tables, Connection.TRANSACTION_SERIALIZABLE, steps));
    }

    /**
     * Executes the steps, each in the connection named by its first letter,
     * and returns the results. The result of a statement that waits follows
     * the step that ends the waiting.
     */
    private String run(String[] tables, int isolation,
                       String... steps) throws Exception {

        String url = "jdbc:hsqldb:mem:fkmv" + databases.incrementAndGet();
        StringBuilder result = new StringBuilder();

        try (Connection a = DriverManager.getConnection(url, "SA", "");
                Connection b = DriverManager.getConnection(url, "SA", "");
                Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            Connection[]           all     = { a, b, c };
            List<Future<String>>   pending = new ArrayList<>();
            int                    i       = 0;

            st.execute("SET DATABASE TRANSACTION CONTROL MVCC");

            for (String table : tables) {
                st.execute(table);
            }

            // c has the auto commit, its first steps prepare the tables
            for (; steps[i].startsWith("c "); i++) {
                st.execute(steps[i].substring(2));
            }

            for (int j = 0; j < 3; j++) {
                pending.add(null);

                if (j < 2) {
                    all[j].setTransactionIsolation(isolation);
                    all[j].setAutoCommit(false);
                    execute(all[j], "SELECT COUNT(*) FROM p");
                }
            }

            for (; i < steps.length && !steps[i].startsWith("SELECT"); i++) {
                int        current = steps[i].charAt(0) - 'a';
                Connection con     = all[current];
                String     sql     = steps[i].substring(2);

                pending.set(current, executor.submit(new Callable<String>() {

                    public String call() {
                        return execute(con, sql);
                    }
                }));
                result.append(result.length() == 0 ? "" : ", ");
                result.append(getResult(all, pending, current));

                for (int j = 0; j < 3; j++) {
                    if (j != current && pending.get(j) != null) {
                        String s = getResult(all, pending, j);

                        if (!s.equals("waits")) {
                            result.append(", ").append(steps[i].charAt(0) == 'a'
                                                       ? 'b'
                                                       : 'a');
                            result.append(' ').append(s);
                        }
                    }
                }
            }

            a.commit();
            b.commit();

            if (i < steps.length) {
                result.append("; ").append(getRows(st, "SELECT * FROM "
                        + steps[i].substring(7) + " ORDER BY id"));
            }

            for (String key : getRows(st,
                    "SELECT FKTABLE_NAME, FKCOLUMN_NAME, PKTABLE_NAME,"
                    + " PKCOLUMN_NAME FROM"
                    + " INFORMATION_SCHEMA.SYSTEM_CROSSREFERENCE")) {
                String[] names = key.substring(1, key.length() - 1).split(", ");
                List<String> orphans = getRows(st,
                    "SELECT * FROM " + names[0] + " WHERE " + names[1]
                    + " IS NOT NULL AND " + names[1] + " NOT IN (SELECT " + names[3] + " FROM " + names[2]
                    + ")");

                if (!orphans.isEmpty()) {
                    result.append(" ORPHANS ").append(orphans);
                }
            }

            st.execute("SHUTDOWN");
        }

        return result.toString();
    }

    private static String getResult(Connection[] all,
                                    List<Future<String>> pending,
                                    int i) throws Exception {

        Session session = (Session) ((JDBCConnection) all[i]).getSession();
        long    limit   = System.currentTimeMillis() + 60000;

        while (!pending.get(i).isDone()) {
            if (session.latch.getCount() > 0) {
                return "waits";
            }

            if (System.currentTimeMillis() > limit) {
                fail("no result");
            }

            Thread.sleep(1);
        }

        String result = pending.get(i).get();

        pending.set(i, null);

        return result;
    }

    private static List<String> getRows(Statement st,
                                        String sql) throws SQLException {

        List<String> rows = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                List<Object> row = new ArrayList<>();

                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    row.add(rs.getObject(i));
                }

                rows.add(row.toString());
            }
        }

        return rows;
    }

    private static String execute(Connection c, String sql) {

        try (Statement st = c.createStatement()) {
            st.execute(sql);

            return "ok";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }
}
