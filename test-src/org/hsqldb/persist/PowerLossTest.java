/* Copyright (c) 2001-2026, The HSQL Development Group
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
 * Neither the name of the HSQL Development Group nor the names of its
 * contributors may be used to endorse or promote products derived from this
 * software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL HSQL DEVELOPMENT GROUP, HSQLDB.ORG,
 * OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */


package org.hsqldb.persist;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.hsqldb.Database;
import org.hsqldb.Session;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.persist.PowerLossRecorder.Op;
import org.hsqldb.testbase.ForSubject;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * Simulates a power loss after each file operation of a workload and checks
 * that the database opens and contains every acknowledged transaction.<p>
 *
 * The workload creates a CACHED table and runs transactions that insert
 * rows, delete the rows of an older transaction and update the rows of the
 * previous one, with a CHECKPOINT in the middle. A small cache makes the
 * engine write to the .data file between checkpoints.<p>
 *
 * After the power loss, the files are built by {@link PowerLossImage} from
 * the recorded operations, with lost, applied and torn writes. The database
 * opened from them must contain the changes of all acknowledged transactions
 * and of no later one except possibly the one that was committing, and its
 * indexes must be consistent.<p>
 *
 * By default a sample of the power loss points is tested with one image
 * each. -Dhsqldb.test.powerloss=full tests every point with several images.
 */
@ForSubject(Logger.class)
public class PowerLossTest extends TestCase {

    static final int    transactions = 10;
    static final int    rowsPerTx    = 20;
    static final int    keepTx       = 3;
    static final int    maxFailures  = 20;
    static final String properties =
        ";hsqldb.cache_rows=100;hsqldb.cache_size=100"
        + ";hsqldb.checkpoint_interval=0;hsqldb.lock_file=false";
    private File        dir;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-powerloss").toFile();
    }

    protected void tearDown() throws Exception {
        StorageHook.set(null);
        deleteRecursively(dir);
    }

    public void testPowerLoss() throws Exception {

        boolean full = "full".equals(System.getProperty("hsqldb.test.powerloss"));

        // a run without power loss gives the number of file operations
        File              runDir = new File(dir, "dry");
        PowerLossRecorder dry    = new PowerLossRecorder(runDir, Long.MAX_VALUE);
        int               acknowledged = runWorkload(runDir, dry);

        assertEquals(transactions, acknowledged);

        int          total    = dry.getOps().size();
        int          points   = full ? total + 1
                                     : Math.min(total + 1, 250);
        int          images   = full ? 4
                                     : 1;
        List<String> failures = new ArrayList<>();
        int          tested   = 0;

        deleteRecursively(runDir);

        for (int p = 0; p < points && failures.size() < maxFailures; p++) {
            long powerLossAt = full ? p
                                    : (long) p * total / (points - 1);

            // new directories each time, a database that failed to close
            // may still be registered under its path
            runDir = new File(dir, "run" + p);

            PowerLossRecorder recorder = new PowerLossRecorder(runDir,
                powerLossAt);

            acknowledged = runWorkload(runDir, recorder);

            List<Op> ops = recorder.getOps();

            for (int i = 0; i < images && failures.size() < maxFailures;
                    i++) {
                long    seed     = powerLossAt * 31 + i;
                boolean torn     = full ? i % 2 == 1
                                        : p % 2 == 1;
                File    imageDir = new File(dir, "image" + p + "-" + i);
                String  failure  = checkImage(imageDir, ops, seed, torn,
                                              acknowledged);

                tested++;

                if (failure != null) {
                    failures.add("power loss after " + powerLossAt + " of "
                                 + total + " operations, seed " + seed
                                 + (torn ? ", torn"
                                         : "") + ", acknowledged "
                                         + acknowledged + ": " + failure
                                         + lastOps(ops));
                }

                deleteOrReport(imageDir, failures,
                               "after opening the image of power loss at "
                               + powerLossAt);
            }

            deleteOrReport(runDir, failures,
                           "after power loss at " + powerLossAt);
        }

        if (!failures.isEmpty()) {
            fail(failures.size() + " of " + tested + " images failed\n"
                 + String.join("\n\n", failures));
        }
    }

    /**
     * Runs the workload in a new database in the directory until it ends or
     * the power is lost, then closes the database without writing.
     *
     * @return the last acknowledged transaction, 0 when only the table was
     *   created, -1 when not even that
     */
    static int runWorkload(File runDir, PowerLossRecorder recorder) {

        int      acknowledged = -1;
        Database database     = null;

        StorageHook.set(recorder);

        try (Connection c = DriverManager.getConnection(url(runDir), "SA",
                "")) {
            database = ((Session) ((JDBCConnection) c).getSession())
                .getDatabase();

            execute(c,
                    "CREATE CACHED TABLE T(ID INT PRIMARY KEY, TX INT NOT NULL,"
                    + " V VARCHAR(200))");
            execute(c, "CREATE INDEX T_TX ON T(TX)");

            acknowledged = 0;

            c.setAutoCommit(false);

            for (int tx = 1; tx <= transactions; tx++) {
                for (int i = 0; i < rowsPerTx; i++) {
                    int id = tx * 1000 + i;

                    execute(c, "INSERT INTO T VALUES (" + id + ", " + tx
                               + ", '" + baseValue(id) + "')");
                }

                if (tx > keepTx) {
                    execute(c, "DELETE FROM T WHERE TX = " + (tx - keepTx));
                }

                if (tx % 2 == 0) {
                    execute(c, "UPDATE T SET V = V || '+' WHERE TX = "
                               + (tx - 1));
                }

                c.commit();

                acknowledged = tx;

                if (tx == transactions / 2) {
                    execute(c, "CHECKPOINT");
                }
            }

            c.setAutoCommit(true);
            execute(c, "SHUTDOWN");

            database = null;
        } catch (SQLException e) {

            // power lost
        } finally {
            StorageHook.set(null);

            if (database != null) {
                try {
                    database.close(Database.CLOSEMODE_IMMEDIATELY);
                } catch (Throwable t) {

                    // expected after the power loss
                }
            }
        }

        if (!recorder.isPowerLost() && acknowledged < transactions) {
            throw new IllegalStateException(
                "workload failed without power loss");
        }

        return acknowledged;
    }

    /**
     * Builds the files after the power loss, opens the database and checks
     * it. Returns the failure, or null.
     */
    static String checkImage(File imageDir, List<Op> ops, long seed,
                             boolean torn, int acknowledged) {

        try {
            imageDir.mkdirs();
            new PowerLossImage(ops, seed, torn).write(imageDir);
        } catch (IOException e) {
            return "image not written: " + e;
        }

        try (Connection c = DriverManager.getConnection(url(imageDir), "SA",
                "")) {
            try {
                String failure = checkContents(c, acknowledged);

                if (failure == null) {
                    failure = checkIndexes(c);
                }

                return failure;
            } finally {
                execute(c, "SHUTDOWN");
            }
        } catch (SQLException e) {
            return "database not opened or not usable: " + e + causes(e);
        }
    }

    /**
     * The causes of the exception with their first frames in HSQLDB.
     */
    private static String causes(Throwable t) {

        StringBuilder sb = new StringBuilder();

        for (Throwable cause = t.getCause(); cause != null;
                cause = cause.getCause()) {
            sb.append("\n  caused by ").append(cause);

            int frames = 0;

            for (StackTraceElement e : cause.getStackTrace()) {
                if (e.getClassName().startsWith("org.hsqldb")
                        && frames++ < 6) {
                    sb.append("\n      at ").append(e);
                }
            }
        }

        return sb.toString();
    }

    private static String checkContents(Connection c,
                                        int acknowledged)
                                        throws SQLException {

        Map<Integer, String> actual = new TreeMap<>();

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "SELECT ID, V FROM T ORDER BY ID")) {
            while (rs.next()) {
                actual.put(rs.getInt(1), rs.getString(2));
            }
        } catch (SQLException e) {
            if (acknowledged < 0) {

                // the table may not exist
                return null;
            }

            throw e;
        }

        if (actual.equals(expected(acknowledged))
                || actual.equals(expected(acknowledged + 1))) {
            return null;
        }

        return "contents differ: " + actual.size() + " rows, expected "
               + expected(acknowledged).size() + " (tx " + acknowledged
               + ") or " + expected(acknowledged + 1).size() + " (tx "
               + (acknowledged + 1) + "), tx of rows "
               + transactionsOf(actual);
    }

    /**
     * The rows after transactions 1 to last.
     */
    static Map<Integer, String> expected(int last) {

        Map<Integer, String> rows = new TreeMap<>();

        for (int tx = Math.max(1, last - keepTx + 1); tx <= last; tx++) {
            for (int i = 0; i < rowsPerTx; i++) {
                int    id    = tx * 1000 + i;
                String value = baseValue(id);

                if (tx % 2 == 1 && tx + 1 <= last) {
                    value += "+";
                }

                rows.put(id, value);
            }
        }

        return rows;
    }

    private static String transactionsOf(Map<Integer, String> rows) {

        Map<Integer, Integer> counts = new TreeMap<>();

        for (int id : rows.keySet()) {
            counts.merge(id / 1000, 1, Integer::sum);
        }

        return counts.toString();
    }

    private static String checkIndexes(Connection c) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "PERFORM CHECK ALL TABLE INDEX")) {
            long rows = -1;

            while (rs.next()) {
                String table = rs.getString(1);
                String index = rs.getString(2);
                String info  = rs.getString(3);

                if (table.isEmpty()) {
                    return "index check: " + info;
                }

                if (index.isEmpty()) {
                    rows = Long.parseLong(info.substring("rows ".length()));
                } else if (!info.equals("readable rows " + rows)) {
                    return "index check: " + table + "." + index + " " + info
                           + " of " + rows;
                }
            }
        }

        return null;
    }

    private static String baseValue(int id) {
        return "value " + id + " padding padding padding padding padding";
    }

    private static String lastOps(List<Op> ops) {

        StringBuilder sb = new StringBuilder("\n  last operations:");

        for (int i = Math.max(0, ops.size() - 8); i < ops.size(); i++) {
            sb.append("\n    ").append(i).append(' ').append(ops.get(i));
        }

        return sb.toString();
    }

    private static String url(File dbDir) {
        return "jdbc:hsqldb:file:"
               + new File(dbDir, "test").getAbsolutePath().replace('\\', '/')
               + properties;
    }

    private static void execute(Connection c,
                                String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    /**
     * A file that cannot be deleted on Windows is still open: the database
     * did not close it.
     */
    private static void deleteOrReport(File dir, List<String> failures,
                                       String when) {

        try {
            deleteRecursively(dir);
        } catch (IOException e) {
            failures.add("file left open " + when + ": " + e.getMessage());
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
        return new TestSuite(PowerLossTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
