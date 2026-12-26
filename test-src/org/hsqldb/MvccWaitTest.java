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
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.lib.HashSet;
import org.hsqldb.persist.HsqlDatabaseProperties;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * A statement in MVCC that meets the change of another transaction, which ends
 * before the statement starts to wait for it. The statement goes on, it does
 * not wait for a transaction that is not there.
 */
@ForSubject(TransactionManagerMVCC.class)
public class MvccWaitTest extends TestCase {

    private static final int[] ISOLATIONS = {
        Connection.TRANSACTION_READ_COMMITTED,
        Connection.TRANSACTION_REPEATABLE_READ,
        Connection.TRANSACTION_SERIALIZABLE
    };
    private static volatile CountDownLatch entered = new CountDownLatch(0);
    private static volatile CountDownLatch locked  = new CountDownLatch(0);
    private static volatile Thread         thread;

    private ExecutorService executor;
    private File            dir;
    private Connection      a;
    private Connection      b;
    private Connection      old;
    private Statement       s;

    /**
     * Called in the statement of b, before it changes the row. The first call
     * returns when the test holds the lock of the transaction manager.
     */
    public static int gate(int x) throws InterruptedException {

        thread = Thread.currentThread();

        entered.countDown();
        locked.await();

        return x;
    }

    private static HashSet<String> accessibleMethods() throws Exception {

        Field field = HsqlDatabaseProperties.class.getDeclaredField(
            "accessibleJavaMethodNames");

        field.setAccessible(true);

        return (HashSet<String>) field.get(null);
    }

    protected void setUp() throws Exception {

        accessibleMethods().add(getClass().getName() + ".*");

        executor = Executors.newCachedThreadPool();
        dir      = Files.createTempDirectory("mvccwait").toFile();

        String url = "jdbc:hsqldb:file:" + new File(dir, "db");

        a   = DriverManager.getConnection(url, "SA", "");
        b   = DriverManager.getConnection(url, "SA", "");
        old = DriverManager.getConnection(url, "SA", "");
        s   = DriverManager.getConnection(url, "SA", "").createStatement();

        s.execute("SET DATABASE TRANSACTION CONTROL MVCC");
        s.execute("SET FILES WRITE DELAY 10");
        s.execute("CREATE FUNCTION gate(x INT) RETURNS INT LANGUAGE JAVA NO SQL"
                  + " EXTERNAL NAME 'CLASSPATH:org.hsqldb.MvccWaitTest.gate'");
        s.execute("CREATE TABLE o(id INT PRIMARY KEY, v INT)");
        s.execute("INSERT INTO o VALUES (1, 0)");
        a.setAutoCommit(false);
        b.setAutoCommit(false);
        old.setAutoCommit(false);
    }

    protected void tearDown() throws Exception {

        locked.countDown();
        s.execute("SHUTDOWN IMMEDIATELY");
        executor.shutdownNow();
        accessibleMethods().remove(getClass().getName() + ".*");

        File[] files = dir.listFiles();

        if (files != null) {
            for (File file : files) {
                file.delete();
            }
        }

        dir.delete();
    }

    private static void execute(Connection c, String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static void all(Connection c, String sql) throws SQLException {

        for (String statement : sql.split("; ")) {
            execute(c, statement);
        }
    }

    /**
     * Executes the statement of b, and the end of the transaction of a at the
     * moment when b has met the change of a and has not looked at it yet.
     * Returns the result of b and the rows of the table.
     */
    private String meet(String change, String sql, String end, String later,
                        int isolation, boolean hasOldTransaction,
                        String type) throws Exception {

        old.rollback();
        s.execute("DROP TABLE t IF EXISTS");
        s.execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, v INT)");

        // the actions of the rows are kept while there is an old transaction
        if (hasOldTransaction) {
            execute(old, "SELECT * FROM o");
        }

        s.execute("INSERT INTO t VALUES (1, 0), (2, 0)");
        b.setTransactionIsolation(isolation);
        all(a, change);

        ReentrantLock lock = new ReentrantLock(a);

        entered = new CountDownLatch(1);
        locked  = new CountDownLatch(1);

        Future<String> result = executor.submit(() -> {
            try {
                execute(b, sql);
                b.commit();

                return "ok";
            } catch (SQLException e) {
                b.rollback();

                return e.getSQLState();
            }
        });

        try {
            assertTrue(entered.await(20, TimeUnit.SECONDS));
            lock.lock();

            try {
                locked.countDown();
                lock.awaitWaiting(thread);
                all(a, end);
            } finally {
                lock.unlock();
            }

            String state;

            if (later == null) {
                state = result.get(5, TimeUnit.SECONDS);
            } else {
                try {
                    state = result.get(50, TimeUnit.MILLISECONDS)
                            + " without waiting, ";
                } catch (TimeoutException e) {
                    state = "";
                }

                all(a, later);

                state += result.get(5, TimeUnit.SECONDS);
            }

            a.rollback();

            return state + ' ' + getRows();
        } catch (TimeoutException e) {

            // the next transaction of a wakes b up
            execute(a, "UPDATE o SET v = v + 1");
            a.commit();
            result.get(20, TimeUnit.SECONDS);

            return "waits for a transaction that has ended";
        }
    }

    private String getRows() throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("SELECT * FROM t ORDER BY id")) {
            while (rs.next()) {
                sb.append('(').append(rs.getInt(1)).append(' ');
                sb.append(rs.getInt(2)).append(')');
            }
        }

        return sb.toString();
    }

    /** the lock of the transaction manager */
    private static class ReentrantLock {

        private final TransactionManagerMVCC manager;

        ReentrantLock(Connection c) throws SQLException {

            Session session = (Session) c.unwrap(JDBCConnection.class)
                                         .getSession();

            manager = (TransactionManagerMVCC) session.database.txManager;
        }

        void lock() {
            manager.writeLock.lock();
        }

        void unlock() {
            manager.writeLock.unlock();
        }

        void awaitWaiting(Thread thread) throws InterruptedException {

            for (int i = 0; !manager.lock.hasQueuedThread(thread); i++) {
                assertTrue("no conflict", i < 20000);
                Thread.sleep(1);
            }
        }
    }

    private void check(String expected, String expectedSnapshot, String change,
                       String sql, String end,
                       String later) throws Exception {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            for (int isolation : ISOLATIONS) {
                for (boolean old : new boolean[]{ false, true }) {
                    boolean snapshot = isolation
                                       != Connection.TRANSACTION_READ_COMMITTED;

                    assertEquals(type + ' ' + isolation + ' ' + old + ' '
                                 + change + " / " + sql + " / " + end + " / "
                                 + later,
                                 snapshot
                                 ? expectedSnapshot
                                 : expected,
                                 meet(change, sql, end, later, isolation, old,
                                      type));
                }
            }
        }
    }

    private static final String[][] CHANGES = {
        // the change of a, the rows after it
        { "UPDATE t SET v = 7 WHERE id = 1", "(1 7)(2 0)" },
        { "DELETE FROM t WHERE id = 1", "(2 0)" },
        { "UPDATE t SET v = 7 WHERE id = 1; UPDATE t SET v = 8 WHERE id = 1",
          "(1 8)(2 0)" },
        { "UPDATE t SET v = 7", "(1 7)(2 7)" },
        { "DELETE FROM t WHERE id = 1; INSERT INTO t VALUES (1, 9)",
          "(1 9)(2 0)" },
    };

    /** the rows after the UPDATE of b, without or with the change of a */
    private static String updated(String rows) {
        return rows.replaceFirst("[(]1 .[)]", "(1 5)");
    }

    public void testRolledBack() throws Exception {

        for (String[] row : CHANGES) {
            check("ok (1 5)(2 0)", "40001 (1 0)(2 0)", row[0],
                  "UPDATE t SET v = gate(5) WHERE id = 1", "ROLLBACK", null);
            check("ok (2 0)", "40001 (1 0)(2 0)", row[0],
                  "DELETE FROM t WHERE id = gate(1)", "ROLLBACK", null);
        }

        check("ok (1 5)(2 0)(3 5)", "40001 (1 0)(2 0)", CHANGES[0][0],
              "MERGE INTO t USING (VALUES (1), (3)) x(i) ON t.id = x.i"
              + " WHEN MATCHED THEN UPDATE SET v = gate(5)"
              + " WHEN NOT MATCHED THEN INSERT VALUES (x.i, gate(5))",
              "ROLLBACK", null);
    }

    public void testCommitted() throws Exception {

        for (String[] row : CHANGES) {
            check("ok " + updated(row[1]), "40001 " + row[1], row[0],
                  "UPDATE t SET v = gate(5) WHERE id = 1", "COMMIT", null);
            check("ok " + row[1].replaceFirst("[(]1 .[)]", ""),
                  "40001 " + row[1], row[0],
                  "DELETE FROM t WHERE id = gate(1)", "COMMIT", null);
        }
    }

    /** a goes on without the change */
    public void testSavepoint() throws Exception {

        for (String[] row : CHANGES) {
            check("ok (1 5)(2 0)", "40001 (1 0)(2 0)",
                  "SAVEPOINT p; " + row[0],
                  "UPDATE t SET v = gate(5) WHERE id = 1",
                  "ROLLBACK TO SAVEPOINT p", null);
            check("ok (1 5)(2 0)", "40001 (1 0)(2 0)",
                  "UPDATE o SET v = 1; SAVEPOINT p; " + row[0],
                  "UPDATE t SET v = gate(5) WHERE id = 1",
                  "ROLLBACK TO SAVEPOINT p; UPDATE o SET v = 2", null);
        }
    }

    /** a has started its next transaction already */
    public void testNextTransaction() throws Exception {

        for (String[] row : CHANGES) {
            check("ok (1 5)(2 0)", "40001 (1 0)(2 0)", row[0],
                  "UPDATE t SET v = gate(5) WHERE id = 1",
                  "ROLLBACK; UPDATE o SET v = 3", null);
            check("ok " + updated(row[1]), "40001 " + row[1], row[0],
                  "UPDATE t SET v = gate(5) WHERE id = 1",
                  "COMMIT; UPDATE o SET v = 3", null);
        }

        // it changes the same row again
        check("ok (1 5)(2 0)", "40001 without waiting, 40001 (1 0)(2 0)",
              CHANGES[0][0], "UPDATE t SET v = gate(5) WHERE id = 1",
              "ROLLBACK; " + CHANGES[1][0], "ROLLBACK");
        check("ok (2 0)", "40001 without waiting, 40001 (2 0)", CHANGES[0][0],
              "UPDATE t SET v = gate(5) WHERE id = 1",
              "ROLLBACK; " + CHANGES[1][0], "COMMIT");
    }

    /** a has not ended, b waits for it */
    public void testNotEnded() throws Exception {

        for (String[] row : CHANGES) {
            check("ok (1 5)(2 0)",
                  "40001 without waiting, 40001 (1 0)(2 0)", row[0],
                  "UPDATE t SET v = gate(5) WHERE id = 1",
                  "UPDATE o SET v = 4", "ROLLBACK");
            check("ok " + updated(row[1]),
                  "40001 without waiting, 40001 " + row[1], row[0],
                  "UPDATE t SET v = gate(5) WHERE id = 1",
                  "UPDATE o SET v = 4", "COMMIT");
        }
    }

    public void testDuplicateKey() throws Exception {

        String add    = "INSERT INTO t VALUES (3, 7)";
        String insert = "INSERT INTO t VALUES (3, gate(5))";
        String update = "UPDATE t SET id = 3, v = gate(5) WHERE id = 2";

        check("ok (1 0)(2 0)(3 5)", "40001 (1 0)(2 0)", add, insert,
              "ROLLBACK", null);
        check("ok (1 0)(3 5)", "40001 (1 0)(2 0)", add, update, "ROLLBACK",
              null);
        check("23505 (1 0)(2 0)(3 7)", "40001 (1 0)(2 0)(3 7)", add, insert,
              "COMMIT", null);
        check("23505 (1 0)(2 0)(3 7)", "40001 (1 0)(2 0)(3 7)", add, update,
              "COMMIT", null);
        check("ok (1 0)(2 0)(3 5)", "40001 (1 0)(2 0)", add, insert,
              "ROLLBACK; UPDATE o SET v = 3", null);
        check("ok (1 0)(2 0)(3 5)",
              "40001 without waiting, 40001 (1 0)(2 0)", add, insert,
              "UPDATE o SET v = 4", "ROLLBACK");
        check("23505 (1 0)(2 0)(3 7)",
              "40001 without waiting, 40001 (1 0)(2 0)(3 7)", add, insert,
              "UPDATE o SET v = 4", "COMMIT");
        check("ok (1 0)(2 0)(3 5)",
              "40001 without waiting, 40001 (1 0)(2 0)", add, insert,
              "DELETE FROM t WHERE id = 3", "COMMIT");
    }

    /** the connection of a is closed, there is no next transaction */
    public void testClosedConnection() throws Exception {

        s.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT)");
        execute(old, "SELECT * FROM o");
        s.execute("INSERT INTO t VALUES (1, 0)");
        execute(a, "UPDATE t SET v = 7");

        ReentrantLock lock = new ReentrantLock(a);

        entered = new CountDownLatch(1);
        locked  = new CountDownLatch(1);

        Future<?> result = executor.submit(() -> {
            execute(b, "UPDATE t SET v = gate(5)");
            b.commit();

            return null;
        });

        assertTrue(entered.await(20, TimeUnit.SECONDS));
        lock.lock();

        try {
            locked.countDown();
            lock.awaitWaiting(thread);
            a.close();
        } finally {
            lock.unlock();
        }

        try {
            result.get(5, TimeUnit.SECONDS);
        } finally {

            // the test goes on when the statement waits
            ((Session) b.unwrap(JDBCConnection.class).getSession()).latch
                .setCount(0);
        }

        assertEquals("(1 5)", getRows());
    }
}
