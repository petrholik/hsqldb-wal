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
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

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
 * Each row has the text of a receipt, of 1 to 70 KB, twice: in a
 * LONGVARCHAR column, which is a VARCHAR stored in the row in the .data file,
 * and in a CLOB, so the .lobs file and the LOB metadata are written too.
 * Updating a row replaces both.<p>
 *
 * After the power loss, the files are built by {@link PowerLossImage} from
 * the recorded operations, with lost, applied and torn writes. The database
 * opened from them must contain the changes of all acknowledged transactions
 * and of no later one except possibly the one that was committing, and its
 * indexes must be consistent.<p>
 *
 * The workload runs with locks and a compressed .script file, and with MVCC
 * transaction control and a text .script file. By default a sample of the
 * power loss points is tested with one image each.
 * -Dhsqldb.test.powerloss=full tests every point with several images.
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

    /**
     * The default transaction control, two-phase locking, with the .script
     * file compressed with gzip (hsqldb.script_format=3).
     */
    public void testPowerLossLocks() throws Exception {
        powerLoss(";hsqldb.script_format=3");
    }

    /**
     * MVCC keeps deleted rows until no transaction can see them, so rows
     * are removed from the files at other times than with locks.
     */
    public void testPowerLossMvcc() throws Exception {
        powerLoss(";hsqldb.tx=mvcc");
    }

    /**
     * One run without power loss records all file operations. The operations
     * done before a power loss after operation n are the first n operations
     * of that run, as the workload is deterministic, so the images for each
     * point are built from them. A few runs with a real power loss check
     * that the database reacts to the I/O errors without leaving files
     * open, and that their operations are indeed the same.
     *
     * @param variant connection properties of the variant
     */
    private void powerLoss(String variant) throws Exception {

        boolean full = "full".equals(System.getProperty("hsqldb.test.powerloss"));

        // the operation count when each transaction was acknowledged
        long[]            committedAt = new long[transactions + 1];
        File              runDir      = new File(dir, "dry");
        PowerLossRecorder dry = new PowerLossRecorder(runDir, Long.MAX_VALUE);
        int acknowledged = runWorkload(runDir, dry, variant, committedAt);

        assertEquals(transactions, acknowledged);

        File    scriptFile = new File(runDir, "test.script");
        String  script     = readScript(scriptFile);
        boolean compressed = variant.contains("hsqldb.script_format=3");

        assertEquals("MVCC", variant.contains("hsqldb.tx=mvcc"),
                     script.contains("TRANSACTION CONTROL MVCC"));
        assertEquals("compressed .script", compressed,
                     isCompressed(scriptFile));

        deleteRecursively(runDir);

        List<Op>     dryOps   = dry.getOps();
        int          total    = dryOps.size();
        int          points   = full ? total + 1
                                     : Math.min(total + 1, 250);
        int          images   = full ? 4
                                     : 1;
        int          reruns   = full ? 200
                                     : 20;
        List<String> failures = new ArrayList<>();
        int          tested   = 0;

        for (int p = 0; p < points && failures.size() < maxFailures; p++) {
            int      powerLossAt = full ? p
                                        : (int) ((long) p * total
                                                 / (points - 1));
            List<Op> ops         = dryOps.subList(0, powerLossAt);

            acknowledged = acknowledgedAt(committedAt, powerLossAt);

            for (int i = 0; i < images && failures.size() < maxFailures;
                    i++) {
                long    seed     = powerLossAt * 31L + i;
                boolean torn     = full ? i % 2 == 1
                                        : p % 2 == 1;
                File    imageDir = new File(dir, "image" + p + "-" + i);
                String  failure  = checkImage(imageDir, ops, seed, torn,
                                              variant, acknowledged);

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
        }

        for (int r = 0; r < reruns && failures.size() < maxFailures; r++) {
            int powerLossAt = (int) ((long) r * total / reruns);

            // new directories each time, a database that failed to close
            // may still be registered under its path
            runDir = new File(dir, "run" + r);

            PowerLossRecorder recorder = new PowerLossRecorder(runDir,
                powerLossAt);
            int ack = runWorkload(runDir, recorder, variant, null);
            String failure = compareRun(recorder.getOps(), dryOps, ack,
                                        acknowledgedAt(committedAt,
                                            powerLossAt), compressed);

            if (failure != null) {
                failures.add("run with power loss after " + powerLossAt
                             + " of " + total + " operations: " + failure);
            }

            deleteOrReport(runDir, failures,
                           "after power loss at " + powerLossAt);
        }

        if (!failures.isEmpty()) {
            fail(failures.size() + " failures, " + tested + " images\n"
                 + String.join("\n\n", failures));
        }
    }

    /**
     * Returns the last transaction acknowledged before the given operation,
     * 0 when only the table was created, -1 when not even that.
     */
    private static int acknowledgedAt(long[] committedAt, int operations) {

        int acknowledged = -1;

        for (int tx = 0; tx < committedAt.length; tx++) {
            if (committedAt[tx] <= operations) {
                acknowledged = tx;
            }
        }

        return acknowledged;
    }

    /**
     * Checks that a run with a power loss did the same operations as the
     * start of the run without, and acknowledged the same transactions.<p>
     *
     * The .script file contains the time of the database creation and of
     * the checkpoint. With a compressed .script, the length of its writes
     * changes with the time, so only their kind is compared.
     */
    private static String compareRun(List<Op> ops, List<Op> dryOps,
                                     int acknowledged, int expected,
                                     boolean compressedScript) {

        if (acknowledged != expected) {
            return "acknowledged " + acknowledged + ", expected " + expected;
        }

        for (int i = 0; i < ops.size(); i++) {
            Op op  = ops.get(i);
            Op dry = dryOps.get(i);

            if (compressedScript && op.file.endsWith(".script.new")
                    && op.kind == dry.kind && op.file.equals(dry.file)) {
                continue;
            }

            if (op.kind != dry.kind || !op.file.equals(dry.file)
                    || op.position != dry.position
                    || (op.data == null) != (dry.data == null)
                    || (op.data != null
                        && op.data.length != dry.data.length)) {
                return "operation " + i + " is " + op + ", without power loss "
                       + dry;
            }
        }

        return null;
    }

    /**
     * Runs the workload in a new database in the directory until it ends or
     * the power is lost, then closes the database without writing.
     *
     * @param variant connection properties of the variant
     * @param committedAt receives the operation count when each transaction
     *   was acknowledged, or null
     * @return the last acknowledged transaction, 0 when only the table was
     *   created, -1 when not even that
     */
    static int runWorkload(File runDir, PowerLossRecorder recorder,
                           String variant, long[] committedAt) {

        int      acknowledged = -1;
        Database database     = null;

        StorageHook.set(recorder);

        try (Connection c = DriverManager.getConnection(
                url(runDir) + variant, "SA", "")) {
            database = ((Session) ((JDBCConnection) c).getSession())
                .getDatabase();

            execute(c,
                    "CREATE CACHED TABLE T(ID INT PRIMARY KEY, TX INT NOT NULL,"
                    + " V VARCHAR(200), B LONGVARCHAR, R CLOB)");
            execute(c, "CREATE INDEX T_TX ON T(TX)");

            acknowledged = 0;

            if (committedAt != null) {
                committedAt[0] = recorder.size();
            }

            c.setAutoCommit(false);

            for (int tx = 1; tx <= transactions; tx++) {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO T VALUES (?, ?, ?, ?, ?)")) {
                    for (int i = 0; i < rowsPerTx; i++) {
                        int id = tx * 1000 + i;

                        ps.setInt(1, id);
                        ps.setInt(2, tx);
                        ps.setString(3, baseValue(id));
                        ps.setString(4, bill(id));
                        ps.setString(5, receipt(id));
                        ps.executeUpdate();
                    }
                }

                if (tx > keepTx) {
                    execute(c, "DELETE FROM T WHERE TX = " + (tx - keepTx));
                }

                // the new CLOB replaces the old one, which is freed
                if (tx % 2 == 0) {
                    execute(c, "UPDATE T SET V = V || '+', B = B || '+',"
                               + " R = R || '+' WHERE TX = " + (tx - 1));
                }

                c.commit();

                acknowledged = tx;

                if (committedAt != null) {
                    committedAt[tx] = recorder.size();
                }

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
     * Builds the files after the power loss, opens the database with the
     * connection properties of the variant, as the application would, and
     * checks it. Returns the failure, or null.
     */
    static String checkImage(File imageDir, List<Op> ops, long seed,
                             boolean torn, String variant, int acknowledged) {

        try {
            imageDir.mkdirs();
            new PowerLossImage(ops, seed, torn).write(imageDir);
        } catch (IOException e) {
            return "image not written: " + e;
        }

        try (Connection c = DriverManager.getConnection(
                url(imageDir) + variant, "SA", "")) {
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
                    "SELECT ID, V, B, R FROM T ORDER BY ID")) {
            while (rs.next()) {
                actual.put(rs.getInt(1),
                           rs.getString(2) + "|" + rs.getString(3) + "|"
                           + rs.getString(4));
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
                int     id      = tx * 1000 + i;
                boolean updated = tx % 2 == 1 && tx + 1 <= last;
                String  suffix  = updated ? "+"
                                          : "";

                rows.put(id,
                         baseValue(id) + suffix + "|" + bill(id) + suffix
                         + "|" + receipt(id) + suffix);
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

    /**
     * The text of a receipt stored in a LONGVARCHAR, in the row in the .data
     * file, as the receipts of the cash register application. The large ones
     * are in other rows than the large CLOBs.
     */
    static String bill(int id) {
        return receipt(id + 1);
    }

    /**
     * The text of a receipt, stored in a CLOB: usually 1 to 3 KB, every
     * tenth one about 70 KB, which spans several blocks of the .lobs file.
     */
    static String receipt(int id) {

        StringBuilder sb    = new StringBuilder("Účtenka č. " + id + "\n");
        int           items = id % 10 == 0 ? 800
                                           : 20 + id % 40;

        for (int i = 0; i < items; i++) {
            sb.append(i + 1).append(". Rohlík tukový 0,5 kg ... ")
              .append((id * 7 + i) % 1000).append(",90 Kč\n");
        }

        return sb.append("Celkem: ").append(id % 9973).append(" Kč")
                 .toString();
    }

    private static String lastOps(List<Op> ops) {

        StringBuilder sb = new StringBuilder("\n  last operations:");

        for (int i = Math.max(0, ops.size() - 8); i < ops.size(); i++) {
            sb.append("\n    ").append(i).append(' ').append(ops.get(i));
        }

        return sb.toString();
    }

    /**
     * Whether the file is compressed with gzip.
     */
    private static boolean isCompressed(File file) throws IOException {

        byte[] bytes = Files.readAllBytes(file.toPath());

        return bytes.length >= 2 && (bytes[0] & 0xff) == 0x1f
               && (bytes[1] & 0xff) == 0x8b;
    }

    /**
     * The text of a .script file, compressed or not.
     */
    private static String readScript(File file) throws IOException {

        try (InputStream in = isCompressed(file)
                              ? new GZIPInputStream(new FileInputStream(file))
                              : new FileInputStream(file)) {
            return new String(in.readAllBytes(), "ISO-8859-1");
        }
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
