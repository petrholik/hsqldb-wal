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
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.zip.CRC32;

import org.hsqldb.testbase.ForSubject;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * After a crash the .data file is restored from the page copies in the
 * .backup file. A record at the end of the .backup file that was not
 * completely written must be ignored, and a .backup file of a different
 * checkpoint must not be applied.
 */
@ForSubject(RAShadowFile.class)
public class ShadowFileRestoreTest extends TestCase {

    private static final int pageSize = 1 << 14;
    private File             dir;
    private String           url;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-shadow").toFile();
        url = "jdbc:hsqldb:file:"
              + new File(dir, "test").getPath().replace('\\', '/')
              + ";hsqldb.cache_rows=100;hsqldb.cache_size=100";
    }

    protected void tearDown() throws Exception {

        try (Connection c = connect()) {
            execute(c, "SHUTDOWN");
        } catch (SQLException e) {}

        deleteRecursively(dir);
    }

    /**
     * Before the fix every record was applied, a torn record at the end
     * overwrote a page that had not been changed.
     */
    public void testTornRecordIgnored() throws Exception {

        int rows = crashWithModifiedDataFile();

        // a record for page 1 that was not completely written: zeros and a
        // wrong CRC, then one cut short
        byte[] torn = new byte[12 + pageSize + 4];

        putInt(torn, 0, pageSize);
        putLong(torn, 4, pageSize);
        Files.write(backupFile().toPath(), torn, StandardOpenOption.APPEND);
        Files.write(
            backupFile().toPath(),
            new byte[100],
            StandardOpenOption.APPEND);

        try (Connection c = connect()) {
            assertEquals(rows, queryInt(c, "SELECT COUNT(*) FROM T"));
            assertEquals(
                rows,
                queryInt(c, "SELECT COUNT(*) FROM T WHERE V LIKE 'value %'"));
            assertIndexesValid(c);
        }
    }

    /**
     * Page copies of another checkpoint would restore the wrong pages.
     */
    public void testBackupOfOtherCheckpointRejected() throws Exception {

        crashWithModifiedDataFile();

        try (RandomAccessFile raf = new RandomAccessFile(backupFile(), "rw")) {
            byte[] header = new byte[RAShadowFile.fileHeaderSize];

            raf.readFully(header);
            assertEquals(RAShadowFile.FILE_MAGIC, getInt(header, 0));
            putLong(header, 12, getLong(header, 12) - 1);

            CRC32 crc = new CRC32();

            crc.update(header, 0, header.length - 4);
            putInt(header, header.length - 4, (int) crc.getValue());
            raf.seek(0);
            raf.write(header);
        }

        try {
            connect().close();
            fail("backup file of another checkpoint was applied");
        } catch (SQLException e) {}
    }

    /**
     * Fills table T, checkpoints, changes many rows with a small cache so
     * that changed pages are written to the .data file, then stops the
     * database without a checkpoint.
     *
     * @return the number of committed rows
     */
    private int crashWithModifiedDataFile() throws SQLException {

        int rows = 0;

        try (Connection c = connect()) {
            execute(
                c,
                "CREATE CACHED TABLE T(I INT PRIMARY KEY, V VARCHAR(200))");
            execute(c, "CREATE INDEX TV ON T(V)");
            execute(c, "SET FILES WRITE DELAY FALSE");

            for (; rows < 2000; rows++) {
                insert(c, rows);
            }

            execute(c, "CHECKPOINT");

            for (; rows < 4000; rows++) {
                insert(c, rows);
            }

            execute(c, "UPDATE T SET V = V || ' x' WHERE MOD(I, 3) = 0");
            assertTrue(
                "no pages were copied to the .backup file",
                backupFile().length() > RAShadowFile.fileHeaderSize);
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        return rows;
    }

    private void insert(Connection c, int i) throws SQLException {
        execute(c, "INSERT INTO T VALUES (" + i + ", 'value " + i
                   + " padding padding padding padding padding padding')");
    }

    private File backupFile() {
        return new File(dir, "test.backup");
    }

    private static void assertIndexesValid(Connection c) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "PERFORM CHECK ALL TABLE INDEX")) {
            long rows = -1;

            while (rs.next()) {
                String table = rs.getString(1);
                String index = rs.getString(2);
                String info  = rs.getString(3);

                assertFalse("index check: " + info, table.isEmpty());

                if (index.isEmpty()) {
                    rows = Long.parseLong(info.substring("rows ".length()));
                } else {
                    assertEquals(
                        "index " + index,
                        "readable rows " + rows,
                        info);
                }
            }
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, "SA", "");
    }

    private static void execute(Connection c,
                                String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static int queryInt(Connection c,
                                String sql) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());

            return rs.getInt(1);
        }
    }

    private static int getInt(byte[] b, int offset) {
        return ((b[offset] & 0xff) << 24) | ((b[offset + 1] & 0xff) << 16)
               | ((b[offset + 2] & 0xff) << 8) | (b[offset + 3] & 0xff);
    }

    private static long getLong(byte[] b, int offset) {
        return ((long) getInt(b, offset) << 32)
               | (getInt(b, offset + 4) & 0xffffffffL);
    }

    private static void putInt(byte[] b, int offset, int v) {

        b[offset]     = (byte) (v >>> 24);
        b[offset + 1] = (byte) (v >>> 16);
        b[offset + 2] = (byte) (v >>> 8);
        b[offset + 3] = (byte) v;
    }

    private static void putLong(byte[] b, int offset, long v) {
        putInt(b, offset, (int) (v >>> 32));
        putInt(b, offset + 4, (int) v);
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
        return new TestSuite(ShadowFileRestoreTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
