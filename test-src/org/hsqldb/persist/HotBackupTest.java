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


package org.hsqldb.persist;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.hsqldb.lib.tar.TarReader;
import org.hsqldb.map.BitMap;
import org.hsqldb.testbase.ForSubject;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * BACKUP DATABASE ... NOT BLOCKING copies the database files while the
 * database is used. A database restored from the backup must open and
 * contain a consistent state: all the transactions committed before the
 * backup started, no transaction in part, consistent indexes and intact
 * LOBs. The copy of the .data file may contain rows written during the
 * copy, so the restored database applies the .backup file to it and replays
 * the .log file, as after a crash.
 */
@ForSubject(Logger.class)
public class HotBackupTest extends TestCase {

    private File dir;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-hot-backup").toFile();
    }

    protected void tearDown() throws Exception {
        deleteRecursively(dir);
    }

    /**
     * After a checkpoint without later writes, the .data file is saved.
     * Rows written during the copy would then be in a copy that says it is
     * saved, and the restored database would not apply the .backup file to
     * it. The copies must say that the files are modified.
     */
    public void testCopiesAreSetAsModified() throws Exception {

        String url = url(new File(dir, "db"), "");

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CREATE CACHED TABLE T(ID INT PRIMARY KEY, V VARCHAR(20))");
            execute(c, "INSERT INTO T VALUES (1, 'one'), (2, 'two')");
            execute(c, "CHECKPOINT");
            assertTrue("saved after the checkpoint",
                       isSaved(new File(dir, "db/test.data")));
            backup(c, new File(dir, "backup"), true);
            execute(c, "INSERT INTO T VALUES (3, 'three')");
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        File backup = new File(dir, "backup");

        assertEquals("yes", modified(backup));
        assertFalse(".data copy set as not saved",
                    isSaved(new File(backup, "test.data")));
        assertTrue(".backup copy with a valid header",
                   hasShadowHeader(new File(backup, "test.backup")));

        try (Connection c = DriverManager.getConnection(url(backup, ""), "SA",
                "")) {
            assertEquals(2, count(c, "SELECT COUNT(*) FROM T"));
            assertEquals(null, checkIndexes(c));
            execute(c, "SHUTDOWN");
        }

        // the database recovers from the crash after the backup
        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            assertEquals(3, count(c, "SELECT COUNT(*) FROM T"));
            assertEquals(null, checkIndexes(c));
            execute(c, "SHUTDOWN");
        }
    }

    /**
     * Backups right after a checkpoint while another session moves amounts
     * between rows all over a CACHED table with a small cache, so rows are
     * written to the .data file while it is copied. The total of the
     * amounts does not change.
     */
    public void testBackupWhileRowsAreWritten() throws Exception {

        final int rows   = 60000;
        final int rounds = 15;
        String    url    = url(new File(dir, "db"), "");

        // filled with the default cache, then reopened with a small one
        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CREATE CACHED TABLE ACC(ID INT PRIMARY KEY,"
                       + " BAL INT NOT NULL, PAD VARCHAR(100))");
            execute(c, "CREATE INDEX ACC_BAL ON ACC(BAL)");
            c.setAutoCommit(false);

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO ACC VALUES (?, 100, ?)")) {
                for (int i = 0; i < rows; i++) {
                    ps.setInt(1, i);
                    ps.setString(2, "padding padding padding padding " + i);
                    ps.executeUpdate();
                }
            }

            c.commit();
            c.setAutoCommit(true);
            execute(c, "SET FILES CACHE ROWS 200");
            execute(c, "SET FILES CACHE SIZE 200");
            execute(c, "SHUTDOWN");
        }

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            for (int round = 0; round < rounds; round++) {
                execute(c, "CHECKPOINT");

                AtomicBoolean            stop    = new AtomicBoolean();
                AtomicReference<String>  failure = new AtomicReference<>();
                Random                   random  = new Random(round);
                Thread writer = new Thread(() -> {
                    try (Connection w = DriverManager.getConnection(url, "SA",
                            "");
                            PreparedStatement ps = w.prepareStatement(
                                "UPDATE ACC SET BAL = BAL + ? WHERE ID = ?")) {
                        w.setAutoCommit(false);

                        while (!stop.get()) {
                            for (int i = 0; i < 20; i++) {
                                ps.setInt(1, -1);
                                ps.setInt(2, random.nextInt(rows));
                                ps.executeUpdate();
                                ps.setInt(1, 1);
                                ps.setInt(2, random.nextInt(rows));
                                ps.executeUpdate();
                            }

                            w.commit();
                        }
                    } catch (SQLException e) {
                        failure.set(e.toString());
                    }
                });

                writer.start();

                File backup = new File(dir, "backup" + round);

                try {
                    backup(c, backup, true);
                } finally {
                    stop.set(true);
                    writer.join();
                }

                assertNull(failure.get());

                try (Connection b = DriverManager.getConnection(
                        url(backup, ""), "SA", "")) {
                    assertEquals("round " + round + " rows", rows,
                                 count(b, "SELECT COUNT(*) FROM ACC"));
                    assertEquals("round " + round + " total", rows * 100,
                                 count(b, "SELECT SUM(BAL) FROM ACC"));
                    assertEquals("round " + round, null, checkIndexes(b));
                    execute(b, "SHUTDOWN");
                }

                deleteRecursively(backup);
            }

            assertEquals(rows * 100, count(c, "SELECT SUM(BAL) FROM ACC"));
            execute(c, "SHUTDOWN");
        }
    }

    /**
     * During a backup of a large table, DML and DDL go on and CHECKPOINT
     * waits for the end of the backup. A SHUTDOWN during a backup also
     * waits, or the backup fails. The backups and the database are
     * consistent.
     */
    public void testStatementsAndShutdownDuringBackup() throws Exception {

        final int rows    = 150000;
        String    url     = url(new File(dir, "db"), "");
        File      backup1 = new File(dir, "backup1");
        File      backup2 = new File(dir, "backup2");
        AtomicReference<String> failure2 = new AtomicReference<>();

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CREATE CACHED TABLE T(ID INT PRIMARY KEY,"
                       + " V VARCHAR(200))");
            execute(c, "CREATE TABLE S(I INT)");
            c.setAutoCommit(false);

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO T VALUES (?, ?)")) {
                for (int i = 0; i < rows; i++) {
                    ps.setInt(1, i);
                    ps.setString(2, "padding padding padding padding"
                                    + " padding padding padding " + i);
                    ps.executeUpdate();
                }
            }

            c.commit();
            c.setAutoCommit(true);
            execute(c, "CHECKPOINT");

            AtomicReference<String> failure1 = new AtomicReference<>();
            Thread                  b1 = startBackup(url, backup1, failure1);

            waitForFile(new File(backup1, "test.properties"));
            execute(c, "INSERT INTO T VALUES (-1, 'during')");
            execute(c, "UPDATE T SET V = 'changed' WHERE ID BETWEEN 0 AND 999");
            execute(c, "ALTER TABLE S ADD COLUMN J INT");
            execute(c, "CHECKPOINT");
            b1.join();
            assertNull(failure1.get());

            Thread b2 = startBackup(url, backup2, failure2);

            waitForFile(new File(backup2, "test.properties"));
            execute(c, "SHUTDOWN");
            b2.join();
        }

        // the changes during the backup are there in full or not at all
        try (Connection c = DriverManager.getConnection(url(backup1, ""),
                "SA", "")) {
            int count   = count(c, "SELECT COUNT(*) FROM T");
            int changed = count(c, "SELECT COUNT(*) FROM T WHERE V = 'changed'");

            assertTrue("rows " + count, count == rows || count == rows + 1);
            assertTrue("changed " + changed, changed == 0 || changed == 1000);
            assertEquals(null, checkIndexes(c));
            execute(c, "SHUTDOWN");
        }

        if (failure2.get() == null) {
            try (Connection c = DriverManager.getConnection(
                    url(backup2, ""), "SA", "")) {
                assertEquals(rows + 1, count(c, "SELECT COUNT(*) FROM T"));
                assertEquals(null, checkIndexes(c));
                execute(c, "SHUTDOWN");
            }
        }

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            assertEquals(rows + 1, count(c, "SELECT COUNT(*) FROM T"));
            assertEquals(1000,
                         count(c, "SELECT COUNT(*) FROM T WHERE V = 'changed'"));
            assertEquals(0, count(c, "SELECT COUNT(J) FROM S"));
            assertEquals(null, checkIndexes(c));
            execute(c, "SHUTDOWN");
        }
    }

    /**
     * A CHECKPOINT during a backup, like the one started when the .log
     * passes its size, waits for the end of the backup, while the other
     * sessions go on committing; then it runs. MVLOCKS, as in the cash
     * register application.
     */
    public void testCheckpointDuringBackupDoesNotStopWriters()
            throws Exception {

        final int rows   = 200000;
        String    url    = url(new File(dir, "db"), ";hsqldb.tx=mvlocks");
        File      backup = new File(dir, "backup");

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CREATE CACHED TABLE T(ID INT PRIMARY KEY,"
                       + " V VARCHAR(300))");
            execute(c, "CREATE CACHED TABLE W(ID INT PRIMARY KEY)");
            c.setAutoCommit(false);

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO T VALUES (?, ?)")) {
                for (int i = 0; i < rows; i++) {
                    ps.setInt(1, i);
                    ps.setString(2, "padding padding padding padding"
                                    + " padding padding padding padding"
                                    + " padding padding padding " + i);
                    ps.executeUpdate();
                }
            }

            c.commit();
            c.setAutoCommit(true);
            execute(c, "CHECKPOINT");

            AtomicBoolean           stop    = new AtomicBoolean();
            AtomicReference<String> failure = new AtomicReference<>();
            java.util.List<Long>    commits =
                java.util.Collections.synchronizedList(
                    new java.util.ArrayList<>());
            Thread writer = new Thread(() -> {
                try (Connection w = DriverManager.getConnection(url, "SA", "");
                        PreparedStatement ps = w.prepareStatement(
                            "INSERT INTO W VALUES (?)")) {
                    for (int id = 0; !stop.get(); id++) {
                        ps.setInt(1, id);
                        ps.executeUpdate();
                        commits.add(System.nanoTime());
                    }
                } catch (SQLException e) {
                    failure.set(e.toString());
                }
            });
            AtomicLong              backupEnd     = new AtomicLong();
            AtomicLong              checkpointEnd = new AtomicLong();
            AtomicReference<String> backupFailure = new AtomicReference<>();
            AtomicReference<String> checkpointFailure =
                new AtomicReference<>();
            Thread backupThread = new Thread(() -> {
                try (Connection b = DriverManager.getConnection(url, "SA",
                        "")) {
                    backup(b, backup, false);
                } catch (SQLException e) {
                    backupFailure.set(e.toString());
                }

                backupEnd.set(System.nanoTime());
            });
            Thread checkpoint = new Thread(() -> {
                try (Connection k = DriverManager.getConnection(url, "SA",
                        "")) {
                    execute(k, "CHECKPOINT");
                } catch (SQLException e) {
                    checkpointFailure.set(e.toString());
                }

                checkpointEnd.set(System.nanoTime());
            });

            writer.start();
            backupThread.start();
            waitForFile(new File(backup, "backup.tar.gz-partial"));

            long checkpointStart = System.nanoTime();

            checkpoint.start();
            backupThread.join();
            checkpoint.join();
            stop.set(true);
            writer.join();

            assertNull(failure.get());
            assertNull(backupFailure.get());
            assertNull("the CHECKPOINT waits, it does not fail",
                       checkpointFailure.get());
            assertTrue("the CHECKPOINT ended before the backup",
                       checkpointEnd.get() >= backupEnd.get());

            // without a backup long enough, nothing can be said
            if (backupEnd.get() - checkpointStart > 300 * 1000000L) {
                long during;

                synchronized (commits) {
                    during = commits.stream().filter(
                        t -> t > checkpointStart + 100 * 1000000L
                             && t < backupEnd.get()).count();
                }

                assertTrue("no commit while the CHECKPOINT waited",
                           during > 0);
            }

            execute(c, "SHUTDOWN");
        }

        extract(backup);

        try (Connection c = DriverManager.getConnection(url(backup, ""), "SA",
                "")) {
            assertEquals(rows, count(c, "SELECT COUNT(*) FROM T"));
            assertEquals(null, checkIndexes(c));
            execute(c, "SHUTDOWN");
        }
    }

    /**
     * A backup started while a checkpoint runs waits for the end of the
     * checkpoint, then it backs up the database. In the LOCKS and MVLOCKS
     * modes the backup takes no locks, so nothing else holds it back; it
     * failed with "backup in progress". In the MVCC mode the transaction
     * manager holds it back.
     */
    public void testBackupDuringCheckpointWaitsLocks() throws Exception {
        backupDuringCheckpoint(";hsqldb.tx=locks");
    }

    public void testBackupDuringCheckpointWaitsMvlocks() throws Exception {
        backupDuringCheckpoint(";hsqldb.tx=mvlocks");
    }

    public void testBackupDuringCheckpointWaitsMvcc() throws Exception {
        backupDuringCheckpoint(";hsqldb.tx=mvcc");
    }

    private void backupDuringCheckpoint(String txProperties) throws Exception {

        final int rows      = 100000;
        final int lobs      = 20;
        String    url       = url(new File(dir, "db"), txProperties);
        File      backup    = new File(dir, "backup");
        File      newScript = new File(dir, "db/test.script.new");

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {

            // the checkpoint writes the MEMORY table to the .script, which
            // takes a while, and deletes the LOBs of the deleted rows
            execute(c, "CREATE MEMORY TABLE M(ID INT PRIMARY KEY,"
                       + " V VARCHAR(300))");
            execute(c, "CREATE CACHED TABLE L(ID INT PRIMARY KEY, C CLOB)");
            c.setAutoCommit(false);

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO M VALUES (?, ?)")) {
                for (int i = 0; i < rows; i++) {
                    ps.setInt(1, i);
                    ps.setString(2, "padding padding padding padding"
                                    + " padding padding padding padding"
                                    + " padding padding padding padding"
                                    + " padding padding padding padding"
                                    + " padding padding padding " + i);
                    ps.executeUpdate();
                }
            }

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO L VALUES (?, ?)")) {
                for (int i = 0; i < lobs; i++) {
                    ps.setInt(1, i);
                    ps.setString(2, largeText(i));
                    ps.executeUpdate();
                }
            }

            execute(c, "DELETE FROM L WHERE ID >= " + lobs / 2);
            c.commit();
            c.setAutoCommit(true);

            AtomicLong              checkpointEnd = new AtomicLong();
            AtomicLong              backupStart   = new AtomicLong();
            AtomicLong              backupEnd     = new AtomicLong();
            AtomicReference<String> checkpointFailure =
                new AtomicReference<>();
            AtomicReference<String> backupFailure = new AtomicReference<>();

            try (Connection k = DriverManager.getConnection(url, "SA", "");
                    Connection b = DriverManager.getConnection(url, "SA",
                        "")) {
                Thread checkpoint = new Thread(() -> {
                    try {
                        execute(k, "CHECKPOINT");
                    } catch (SQLException e) {
                        checkpointFailure.set(e.toString());
                    }

                    checkpointEnd.set(System.nanoTime());
                });
                Thread backupThread = new Thread(() -> {
                    backupStart.set(System.nanoTime());

                    try {
                        backup(b, backup, false);
                    } catch (SQLException e) {
                        backupFailure.set(e.toString());
                    }

                    backupEnd.set(System.nanoTime());
                });

                checkpoint.start();
                waitForFile(newScript);
                backupThread.start();
                checkpoint.join();
                backupThread.join();
            }

            assertNull(checkpointFailure.get());
            assertTrue("the checkpoint ended before the backup started",
                       backupStart.get() < checkpointEnd.get());
            assertNull("the backup waits for the checkpoint, it does not fail",
                       backupFailure.get());
            assertTrue("the backup ended before the checkpoint",
                       backupEnd.get() > checkpointEnd.get());

            // not in the backup
            execute(c, "INSERT INTO M VALUES (-1, 'after the backup')");
            execute(c, "SHUTDOWN");
        }

        extract(backup);

        try (Connection c = DriverManager.getConnection(url(backup, ""), "SA",
                "")) {
            assertEquals(rows, count(c, "SELECT COUNT(*) FROM M"));
            assertEquals(lobs / 2, count(c, "SELECT COUNT(*) FROM L"));

            try (Statement st = c.createStatement();
                    ResultSet rs = st.executeQuery(
                        "SELECT ID, C FROM L ORDER BY ID")) {
                while (rs.next()) {
                    assertEquals(largeText(rs.getInt(1)), rs.getString(2));
                }
            }

            assertEquals(null, checkIndexes(c));
            execute(c, "SHUTDOWN");
        }
    }

    private static Thread startBackup(String url, File backupDir,
                                      AtomicReference<String> failure) {

        Thread thread = new Thread(() -> {
            try (Connection c = DriverManager.getConnection(url, "SA", "")) {
                backup(c, backupDir, true);
            } catch (SQLException e) {
                failure.set(e.toString());
            }
        });

        thread.start();

        return thread;
    }

    /**
     * Waits until the backup has started to copy the files, or 10 seconds.
     */
    private static void waitForFile(File file) throws InterruptedException {

        for (int i = 0; i < 10000 && !file.exists(); i++) {
            Thread.sleep(1);
        }
    }

    /**
     * The .lobs file grows with the LOBs written during a backup. A .tar.gz
     * archive records the size of each file before it copies the file, so
     * the backup copies the .lobs file as it was when the backup started,
     * which has all the LOBs of the backup.
     */
    public void testTarBackupWhileLobsAreWritten() throws Exception {

        final int rows   = 300;
        final int rounds = 2;
        String    url    = url(new File(dir, "db"), "");

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CREATE CACHED TABLE L(ID INT PRIMARY KEY, C CLOB)");

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO L VALUES (?, ?)")) {
                for (int i = 0; i < rows; i++) {
                    ps.setInt(1, i);
                    ps.setString(2, largeText(i));
                    ps.executeUpdate();
                }
            }

            AtomicBoolean           stop      = new AtomicBoolean();
            AtomicInteger           committed = new AtomicInteger(rows);
            AtomicReference<String> failure   = new AtomicReference<>();
            Thread writer = new Thread(() -> {
                try (Connection w = DriverManager.getConnection(url, "SA", "");
                        PreparedStatement ps = w.prepareStatement(
                            "INSERT INTO L VALUES (?, ?)")) {
                    for (int id = rows; !stop.get(); id++) {
                        ps.setInt(1, id);
                        ps.setString(2, largeText(id));
                        ps.executeUpdate();
                        committed.set(id + 1);
                    }
                } catch (SQLException e) {
                    failure.set(e.toString());
                }
            });

            writer.start();

            try {
                for (int round = 0; round < rounds; round++) {
                    File backup = new File(dir, "backup" + round);
                    int  before = committed.get();

                    backup(c, backup, false);

                    int after = committed.get();

                    extract(backup);

                    try (Connection b = DriverManager.getConnection(
                            url(backup, ""), "SA", "")) {
                        int count = count(b, "SELECT COUNT(*) FROM L");

                        assertTrue("round " + round + " rows " + count
                                   + ", expected " + before + " to "
                                   + (after + 1), count >= before
                                                  && count <= after + 1);

                        try (Statement st = b.createStatement();
                                ResultSet rs = st.executeQuery(
                                    "SELECT ID, C FROM L ORDER BY ID")) {
                            while (rs.next()) {
                                assertEquals("round " + round + " clob "
                                             + rs.getInt(1),
                                             largeText(rs.getInt(1)),
                                             rs.getString(2));
                            }
                        }

                        assertEquals(null, checkIndexes(b));
                        execute(b, "SHUTDOWN");
                    }

                    deleteRecursively(backup);
                }
            } finally {
                stop.set(true);
                writer.join();
            }

            assertNull(failure.get());
            execute(c, "SHUTDOWN");
        }
    }

    /**
     * About 20000 characters, which take two blocks of the .lobs file.
     */
    private static String largeText(int id) {

        StringBuilder sb = new StringBuilder(20100);

        sb.append(id).append(':');

        while (sb.length() < 20000) {
            sb.append("receipt line ").append(id).append(' ');
        }

        return sb.toString();
    }

    public void testBackupsAreConsistentLocks() throws Exception {
        backupsAreConsistent("");
    }

    public void testBackupsAreConsistentMvcc() throws Exception {
        backupsAreConsistent(";hsqldb.tx=mvcc");
    }

    /**
     * A session writes receipts in a LONGVARCHAR and a CLOB column of a
     * CACHED table, deletes old ones and counts its transactions in a MEMORY
     * table, while backups are made, after a checkpoint or not, as files and
     * as .tar.gz archives. Each backup must contain the transactions up to
     * one committed after the backup started.
     */
    private void backupsAreConsistent(String txProperties) throws Exception {

        final int rounds = 8;
        String    url    = url(new File(dir, "db"), txProperties);

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CREATE MEMORY TABLE COUNTER(N INT)");
            execute(c, "INSERT INTO COUNTER VALUES 0");
            execute(c, "CREATE CACHED TABLE BILL(ID INT PRIMARY KEY,"
                       + " TX INT NOT NULL, TEXT LONGVARCHAR, R CLOB)");
            execute(c, "CREATE INDEX BILL_TX ON BILL(TX)");

            AtomicBoolean           stop      = new AtomicBoolean();
            AtomicInteger           committed = new AtomicInteger();
            AtomicReference<String> failure   = new AtomicReference<>();
            Thread writer = new Thread(() -> {
                try (Connection w = DriverManager.getConnection(url, "SA",
                        "")) {
                    writeReceipts(w, stop, committed);
                } catch (SQLException e) {
                    failure.set(e.toString());
                }
            });

            writer.start();

            try {
                for (int round = 0; round < rounds; round++) {
                    waitForCommits(committed, 20);

                    if (round % 2 == 0) {
                        execute(c, "CHECKPOINT");
                    }

                    File    backup = new File(dir, "backup" + round);
                    boolean asFiles = round % 4 < 2;
                    int     before = committed.get();

                    backup(c, backup, asFiles);

                    int after = committed.get();

                    if (!asFiles) {
                        extract(backup);
                    }

                    checkReceipts(backup, txProperties,
                                  "round " + round + (asFiles ? " files"
                                                              : " tar.gz"),
                                  before, after + 1);
                    deleteRecursively(backup);
                }
            } finally {
                stop.set(true);
                writer.join();
            }

            assertNull(failure.get());

            // the database itself, after a crash
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        checkReceipts(new File(dir, "db"), txProperties, "database",
                      0, Integer.MAX_VALUE);
    }

    /**
     * Each transaction inserts the receipts of one transaction, deletes the
     * receipts of the transaction five before it and sets the counter.
     */
    private static void writeReceipts(Connection c, AtomicBoolean stop,
                                      AtomicInteger committed)
                                      throws SQLException {

        c.setAutoCommit(false);

        try (PreparedStatement insert = c.prepareStatement(
                "INSERT INTO BILL VALUES (?, ?, ?, ?)");
                PreparedStatement delete = c.prepareStatement(
                    "DELETE FROM BILL WHERE TX = ?");
                PreparedStatement counter = c.prepareStatement(
                    "UPDATE COUNTER SET N = ?")) {
            for (int tx = 1; !stop.get(); tx++) {
                for (int i = 0; i < 4; i++) {
                    int id = tx * 10 + i;

                    insert.setInt(1, id);
                    insert.setInt(2, tx);
                    insert.setString(3, receipt(id));
                    insert.setString(4, receipt(id + 1));
                    insert.executeUpdate();
                }

                if (tx > 5) {
                    delete.setInt(1, tx - 5);
                    delete.executeUpdate();
                }

                counter.setInt(1, tx);
                counter.executeUpdate();
                c.commit();
                committed.set(tx);
            }
        }
    }

    /**
     * Opens the database in the directory and checks that it contains the
     * receipts after a transaction from first to last, and nothing else.
     */
    private static void checkReceipts(File dbDir, String txProperties,
                                      String what, int first,
                                      int last) throws SQLException {

        String url = url(dbDir, txProperties) + ";hsqldb.full_log_replay=true";

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            int n = count(c, "SELECT N FROM COUNTER");

            assertTrue(what + ": transaction " + n + ", expected " + first
                       + " to " + last, n >= first && n <= last);
            assertEquals(what + " rows", 4 * Math.min(n, 5),
                         count(c, "SELECT COUNT(*) FROM BILL"));

            try (Statement st = c.createStatement();
                    ResultSet rs = st.executeQuery(
                        "SELECT ID, TX, TEXT, R FROM BILL ORDER BY ID")) {
                while (rs.next()) {
                    int id = rs.getInt(1);
                    int tx = rs.getInt(2);

                    assertTrue(what + " tx " + tx, tx > n - 5 && tx <= n);
                    assertEquals(what + " text " + id, receipt(id),
                                 rs.getString(3));
                    assertEquals(what + " clob " + id, receipt(id + 1),
                                 rs.getString(4));
                }
            }

            assertEquals(what, null, checkIndexes(c));
            execute(c, "SHUTDOWN");
        }
    }

    private static String receipt(int id) {

        StringBuilder sb    = new StringBuilder("Účtenka č. " + id + "\n");
        int           items = id % 7 == 0 ? 300
                                          : 5 + id % 20;

        for (int i = 0; i < items; i++) {
            sb.append(i + 1).append(". Rohlík ... ")
              .append((id * 7 + i) % 100).append(",90 Kč\n");
        }

        return sb.toString();
    }

    private static void waitForCommits(AtomicInteger committed,
                                       int count) throws InterruptedException {

        int target = committed.get() + count;

        for (int i = 0; i < 1000 && committed.get() < target; i++) {
            Thread.sleep(10);
        }
    }

    /**
     * BACKUP DATABASE ... NOT BLOCKING, as files in the directory or as a
     * .tar.gz archive in it.
     */
    private static void backup(Connection c, File backupDir,
                               boolean asFiles) throws SQLException {

        String path = backupDir.getPath().replace(File.separatorChar, '/');

        if (asFiles) {
            execute(c, "BACKUP DATABASE TO '" + path
                       + "/' NOT BLOCKING AS FILES");
        } else {
            backupDir.mkdirs();
            execute(c, "BACKUP DATABASE TO '" + path
                       + "/backup.tar.gz' NOT BLOCKING COMPRESSED");
        }
    }

    private static void extract(File backupDir) throws Exception {

        File archive = new File(backupDir, "backup.tar.gz");

        new TarReader(archive, TarReader.EXTRACT_MODE, null, null,
                      backupDir).read();
        Files.delete(archive.toPath());
    }

    private static String modified(File dbDir) throws IOException {

        Properties p = new Properties();

        try (FileInputStream in = new FileInputStream(
                new File(dbDir, "test.properties"))) {
            p.load(in);
        }

        return p.getProperty("modified");
    }

    private static boolean isSaved(File dataFile) throws IOException {

        try (RandomAccessFile f = new RandomAccessFile(dataFile, "r")) {
            f.seek(DataFileCache.Positions.INT_FLAGS);

            return BitMap.isSet(f.readInt(),
                                DataFileCache.Flags.FLAG_ISSAVED);
        }
    }

    private static boolean hasShadowHeader(File backupFile)
            throws IOException {

        if (backupFile.length() < RAShadowFile.fileHeaderSize) {
            return false;
        }

        try (DataInputStream in = new DataInputStream(
                new FileInputStream(backupFile))) {
            return in.readInt() == RAShadowFile.FILE_MAGIC;
        }
    }

    private static String url(File dbDir, String properties) {
        return "jdbc:hsqldb:file:"
               + new File(dbDir, "test").getPath().replace('\\', '/')
               + ";hsqldb.checkpoint_interval=0;hsqldb.lock_file=false"
               + properties;
    }

    /**
     * Returns the first index that does not have all the rows, or null.
     */
    private static String checkIndexes(Connection c) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "PERFORM CHECK ALL TABLE INDEX")) {
            String rows = null;

            while (rs.next()) {
                String table = rs.getString(1);
                String index = rs.getString(2);
                String info  = rs.getString(3);

                if (index.isEmpty()) {
                    rows = info.substring("rows ".length());
                } else if (!info.equals("readable rows " + rows)) {
                    return table + "." + index + " " + info + " of " + rows;
                }
            }
        }

        return null;
    }

    private static int count(Connection c, String sql) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();

            return rs.getInt(1);
        }
    }

    private static void execute(Connection c,
                                String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static void deleteRecursively(File file) throws IOException {

        File[] files = file.listFiles();

        if (files != null) {
            for (File child : files) {
                deleteRecursively(child);
            }
        }

        Files.deleteIfExists(file.toPath());
    }

    public static Test suite() {
        return new TestSuite(HotBackupTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
