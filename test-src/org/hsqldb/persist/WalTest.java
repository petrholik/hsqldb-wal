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
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.scriptio.ScriptWriterWal;
import org.hsqldb.testbase.ForSubject;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * Recovery from the binary .log: a torn last record is ignored, a damaged
 * record followed by valid ones stops the open, and a log of another
 * checkpoint is not replayed.
 */
@ForSubject(ScriptWriterWal.class)
public class WalTest extends TestCase {

    private File   dir;
    private String url;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-wal").toFile();
        url = "jdbc:hsqldb:file:"
              + new File(dir, "test").getPath().replace('\\', '/');
    }

    protected void tearDown() throws Exception {

        try (Connection c = connect()) {
            execute(c, "SHUTDOWN");
        } catch (SQLException e) {}

        deleteRecursively(dir);
    }

    /**
     * Data types, deletes, updates and DDL survive a crash.
     */
    public void testReplay() throws Exception {

        try (Connection c = connect()) {
            execute(c, "CREATE CACHED TABLE T(ID INT PRIMARY KEY,"
                       + " D DECIMAL(10,2), S VARCHAR(20), B VARBINARY(4),"
                       + " TS TIMESTAMP, N INT)");
            execute(c, "CREATE TABLE U(X VARCHAR(10))");
            execute(c, "CHECKPOINT");
            execute(c, "INSERT INTO T VALUES (1, 12.50, 'příliš',"
                       + " X'0102', TIMESTAMP '2026-10-18 10:00:00', NULL)");
            execute(c, "INSERT INTO T VALUES (2, -1.25, NULL, NULL, NULL, 5)");
            execute(c, "INSERT INTO T VALUES (3, 0, 'x', NULL, NULL, 7)");
            execute(c, "UPDATE T SET N = 8 WHERE ID = 3");
            execute(c, "DELETE FROM T WHERE ID = 2");
            execute(c, "INSERT INTO U VALUES ('a'), ('a'), ('b')");
            execute(c, "DELETE FROM U WHERE X = 'b'");
            execute(c, "ALTER TABLE T ADD COLUMN E INT DEFAULT 9");
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        try (Connection c = connect()) {
            assertEquals("1|12.50|příliš|0102|2026-10-18 10:00:00.000000|null|9;"
                         + "3|0.00|x|null|null|8|9;",
                         rows(c, "SELECT * FROM T ORDER BY ID"));
            assertEquals("a;a;", rows(c, "SELECT * FROM U"));
        }
    }

    /**
     * The last record was written only in part before a crash.
     */
    public void testTornLastRecordIgnored() throws Exception {

        crashWithRows(3);

        // cut the COMMIT record of the third row
        long lastCommit = -1;

        try (RandomAccessFile raf = new RandomAccessFile(logFile(), "rw")) {
            long position = 32;

            while (position < raf.length()) {
                raf.seek(position);

                int length = raf.readInt();

                raf.seek(position + 16);

                if (raf.read() == 4) {
                    lastCommit = position;
                }

                position += 16 + length;
            }

            raf.setLength(lastCommit + 5);
        }

        try (Connection c = connect()) {
            assertEquals(2, count(c));
        }
    }

    /**
     * A damaged record followed by valid records ends the log, like torn
     * writes after the last sync; with hsqldb.full_log_replay=true the
     * database is not opened.
     */
    public void testDamagedRecord() throws Exception {

        crashWithRows(3);
        damageFirstRecord();

        try {
            DriverManager.getConnection(url + ";hsqldb.full_log_replay=true",
                                        "SA", "").close();
            fail("database with a damaged log was opened");
        } catch (SQLException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("damaged"));
        }

        try (Connection c = connect()) {
            assertEquals(0, count(c));
        }
    }

    private void damageFirstRecord() throws IOException {

        try (RandomAccessFile raf = new RandomAccessFile(logFile(), "rw")) {

            // a byte in the first record after the file header
            long position = 32 + 16 + 4;

            raf.seek(position);

            int b = raf.read();

            raf.seek(position);
            raf.write(b ^ 0xff);
        }
    }

    /**
     * A log left from an earlier checkpoint, for example when its deletion
     * was not durable, is not replayed again.
     */
    public void testLogOfOtherCheckpointIgnored() throws Exception {

        crashWithRows(3);

        File old = new File(dir, "old.log");

        Files.copy(logFile().toPath(), old.toPath());

        // the open replays the log and makes a checkpoint
        try (Connection c = connect()) {
            assertEquals(3, count(c));
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        Files.copy(old.toPath(), logFile().toPath(),
                   StandardCopyOption.REPLACE_EXISTING);
        setModified();

        try (Connection c = connect()) {
            assertEquals(3, count(c));
        }
    }

    /**
     * Inserts rows in a table without a primary key, so that a replay of
     * the same log twice would duplicate them.
     */
    private void crashWithRows(int rows) throws SQLException {

        try (Connection c = connect()) {
            execute(c, "CREATE TABLE T(ID INT)");
            execute(c, "CHECKPOINT");

            for (int i = 0; i < rows; i++) {
                execute(c, "INSERT INTO T VALUES " + i);
            }

            execute(c, "SHUTDOWN IMMEDIATELY");
        }
    }

    /**
     * Sets modified=yes, so that the next open replays the log.
     */
    private void setModified() throws IOException {

        File   props   = new File(dir, "test.properties");
        String content = new String(Files.readAllBytes(props.toPath()),
                                    "ISO-8859-1");

        content = content.replaceAll("modified=[a-z-]+", "modified=yes");

        Files.write(props.toPath(), content.getBytes("ISO-8859-1"),
                    StandardOpenOption.TRUNCATE_EXISTING);
    }

    private File logFile() {
        return new File(dir, "test.log");
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, "SA", "");
    }

    private static int count(Connection c) throws SQLException {
        return Integer.parseInt(rows(c, "SELECT COUNT(*) FROM T").replace(";",
                ""));
    }

    private static String rows(Connection c,
                               String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= columns; i++) {
                    if (i > 1) {
                        sb.append('|');
                    }

                    sb.append(rs.getString(i));
                }

                sb.append(';');
            }
        }

        return sb.toString();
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
        return new TestSuite(WalTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
