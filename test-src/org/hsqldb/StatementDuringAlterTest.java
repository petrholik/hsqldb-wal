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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.hsqldb.lib.HashSet;
import org.hsqldb.persist.HsqlDatabaseProperties;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Statements of other sessions that arrive while ALTER TABLE rewrites their
 * table are compiled with the table as it was, wait for the ALTER and must be
 * compiled again before they run. Otherwise they run on the rows ALTER TABLE
 * has replaced: an INSERT fails or its row is lost, an UPDATE or DELETE does
 * nothing and a SELECT returns no row.
 */
@ForSubject(SchemaManager.class)
public class StatementDuringAlterTest extends TestCase {

    private static final int ROWS = 20;

    // the ALTER TABLE calls pause() for each row it moves
    private static volatile CountDownLatch altering;
    private static volatile CountDownLatch resume;

    private File dir;

    public static int pause(int value) throws InterruptedException {

        CountDownLatch latch = resume;

        if (latch != null) {
            altering.countDown();
            latch.await(60, TimeUnit.SECONDS);
        }

        return value;
    }

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-alter").toFile();

        accessibleMethods().add(getClass().getName() + ".pause");
    }

    protected void tearDown() throws Exception {

        accessibleMethods().remove(getClass().getName() + ".pause");

        resume = null;

        File[] files = dir.listFiles();

        for (int i = 0; files != null && i < files.length; i++) {
            files[i].delete();
        }

        dir.delete();
        super.tearDown();
    }

    // as the system property hsqldb.method_class_names, which is read once
    @SuppressWarnings("unchecked")
    private static HashSet<String> accessibleMethods() throws Exception {

        Field field = HsqlDatabaseProperties.class.getDeclaredField(
            "accessibleJavaMethodNames");

        field.setAccessible(true);

        return (HashSet<String>) field.get(null);
    }

    public void testCachedTableLocks() throws Exception {
        checkStatementsDuringAlter("locks", "CACHED");
    }

    public void testCachedTableMvlocks() throws Exception {
        checkStatementsDuringAlter("mvlocks", "CACHED");
    }

    public void testCachedTableMvcc() throws Exception {
        checkStatementsDuringAlter("mvcc", "CACHED");
    }

    public void testMemoryTableLocks() throws Exception {
        checkStatementsDuringAlter("locks", "MEMORY");
    }

    public void testMemoryTableMvlocks() throws Exception {
        checkStatementsDuringAlter("mvlocks", "MEMORY");
    }

    public void testMemoryTableMvcc() throws Exception {
        checkStatementsDuringAlter("mvcc", "MEMORY");
    }

    private void checkStatementsDuringAlter(
            String txModel,
            String tableType)
            throws Exception {

        String url = "jdbc:hsqldb:file:"
                     + new File(dir, "test").getPath().replace('\\', '/')
                     + ";hsqldb.tx=" + txModel;

        try (Connection conn = DriverManager.getConnection(url, "SA", "");
                Statement st = conn.createStatement()) {
            st.execute(
                "CREATE FUNCTION PAUSE(V INT) RETURNS INT DETERMINISTIC"
                + " NO SQL LANGUAGE JAVA EXTERNAL NAME 'CLASSPATH:"
                + getClass().getName() + ".pause'");
            st.execute("CREATE " + tableType
                       + " TABLE T(ID INT PRIMARY KEY, V VARCHAR(20))");

            for (int i = 0; i < ROWS; i++) {
                st.execute("INSERT INTO T VALUES(" + i + ", 'old')");
            }

            Worker[] workers = {
                new Worker(url, "INSERT INTO T (ID, V) VALUES (100, 'new')", false),
                new Worker(url, "INSERT INTO T (ID, V) VALUES (101, 'new')", true),
                new Worker(url, "UPDATE T SET V = 'new' WHERE ID = 0", false),
                new Worker(url, "UPDATE T SET V = 'new' WHERE ID = 1", true),
                new Worker(url, "DELETE FROM T WHERE ID = 2", false),
                new Worker(url, "DELETE FROM T WHERE ID = 3", true),
                new Worker(url, "SELECT V FROM T WHERE ID = 4", false),
                new Worker(url, "SELECT V FROM T WHERE ID = 5", true)
            };

            altering = new CountDownLatch(1);
            resume   = new CountDownLatch(1);

            Worker alter = new Worker(
                url,
                "ALTER TABLE T ADD COLUMN G INT GENERATED ALWAYS AS (PAUSE(ID))",
                false);

            try {
                alter.start();
                assertTrue(
                    "ALTER TABLE did not start: " + alter.error,
                    altering.await(30, TimeUnit.SECONDS));

                for (int i = 0; i < workers.length; i++) {
                    workers[i].start();
                    workers[i].awaitWaiting();
                }
            } finally {
                resume.countDown();
            }

            alter.finish();

            List<String> failures = new ArrayList<>();

            for (int i = 0; i < workers.length; i++) {
                workers[i].finish();

                if (workers[i].error != null) {
                    failures.add(workers[i].sql + ": " + workers[i].error);
                } else if (workers[i].count != 1) {
                    failures.add(workers[i].sql + ": " + workers[i].count
                                 + " rows");
                }
            }

            assertNull("ALTER TABLE: " + alter.error, alter.error);
            assertEquals("failed statements", "[]", failures.toString());
            assertEquals(
                "rows",
                ROWS,
                count(st, "SELECT COUNT(*) FROM T WHERE G = ID"));
            assertEquals(
                "changed rows",
                4,
                count(
                    st,
                    "SELECT COUNT(*) FROM T WHERE V = 'new'"
                    + " AND ID IN (0, 1, 100, 101)"));
            assertEquals(
                "deleted rows",
                0,
                count(st, "SELECT COUNT(*) FROM T WHERE ID IN (2, 3)"));
            st.execute("SHUTDOWN");
        }
    }

    private static int count(Statement st, String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            rs.next();

            return rs.getInt(1);
        }
    }

    /** Runs one statement in its own session. */
    private static class Worker extends Thread {

        final Connection   conn;
        final String       sql;
        final boolean      prepared;
        volatile int       count = -1;
        volatile Throwable error;

        Worker(String url, String sql, boolean prepared) throws SQLException {

            this.conn     = DriverManager.getConnection(url, "SA", "");
            this.sql      = sql;
            this.prepared = prepared;

            setDaemon(true);
        }

        public void run() {

            try (Connection c = conn;
                    Statement st = prepared
                                   ? c.prepareStatement(sql)
                                   : c.createStatement()) {
                boolean isResult = prepared
                                   ? ((PreparedStatement) st).execute()
                                   : st.execute(sql);

                if (isResult) {
                    int rows = 0;

                    try (ResultSet rs = st.getResultSet()) {
                        while (rs.next()) {
                            rows++;
                        }
                    }

                    count = rows;
                } else {
                    count = st.getUpdateCount();
                }
            } catch (Throwable t) {
                error = t;
            }
        }

        /** Waits until the statement is compiled and waits for the ALTER. */
        void awaitWaiting() throws InterruptedException {

            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

            while (getState() != State.WAITING) {
                assertTrue(
                    sql + " did not wait for ALTER TABLE: " + count + " rows, "
                    + error,
                    isAlive() && System.nanoTime() < end);
                Thread.sleep(1);
            }
        }

        void finish() throws InterruptedException {
            join(60000);
            assertFalse(sql + " hangs", isAlive());
        }
    }
}
