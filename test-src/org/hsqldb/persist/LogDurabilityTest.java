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
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.Database;
import org.hsqldb.Session;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.lib.FileAccess;
import org.hsqldb.scriptio.ScriptWriterBase;
import org.hsqldb.testbase.ForSubject;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * A commit that is acknowledged must survive a crash. Errors writing the
 * log or the .properties file must fail the commit instead of being
 * logged and ignored.
 */
@ForSubject(Logger.class)
public class LogDurabilityTest extends TestCase {

    private File   dir;
    private String url;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-log-durability").toFile();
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
     * Before the fix a failed sync of the .log was logged as a warning and
     * the commit succeeded.
     */
    public void testSyncFailureFailsCommit() throws Exception {

        createDatabase("SET FILES WRITE DELAY FALSE");

        try (Connection c = connect()) {
            execute(c, "INSERT INTO T VALUES 1");
            failLogSync(c);
            assertInsertFails(c, 2);

            // the log is not written to again until the database is reopened
            assertInsertFails(c, 3);

            // reads still work
            queryInt(c, "SELECT COUNT(*) FROM T");

            // a normal shutdown writes the whole database to a new .script
            execute(c, "SHUTDOWN");
        }

        try (Connection c = connect()) {
            assertEquals(1, queryInt(c, "SELECT COUNT(*) FROM T WHERE I = 1"));
            execute(c, "INSERT INTO T VALUES 4");
        }
    }

    /**
     * With a write delay the log is synced by a timer. A failed sync there
     * fails the following commits.
     */
    public void testBackgroundSyncFailureFailsLaterCommits() throws Exception {

        createDatabase("SET FILES WRITE DELAY 100 MILLIS");

        try (Connection c = connect()) {
            execute(c, "INSERT INTO T VALUES 1");
            failLogSync(c);

            // not synced at commit with a write delay
            execute(c, "INSERT INTO T VALUES 2");

            long limit = System.currentTimeMillis() + 10000;

            while (getDatabase(c).logger.log.dbLogWriter.getFailure() == null) {
                assertTrue(
                    "timer did not sync the log",
                    System.currentTimeMillis() < limit);
                Thread.sleep(50);
            }

            assertInsertFails(c, 3);
        }
    }

    /**
     * The first change after a checkpoint saves modified=yes to the
     * .properties file. A database opened with modified=no deletes the .log
     * without replaying it. Before the fix the .log was written first, so a
     * crash before the .properties file was saved lost a commit that had
     * been acknowledged. Here saving the .properties file fails.
     */
    public void testNoCommitAcknowledgedBeforeModifiedStateSaved()
    throws Exception {

        File    blocker = new File(dir, "test.properties.new");
        boolean acknowledged;

        // one connection: closing a connection logs DISCONNECT, which would
        // save modified=yes before the INSERT
        try (Connection c = connect()) {
            execute(c, "CREATE CACHED TABLE T(I INT)");
            execute(c, "SET FILES WRITE DELAY FALSE");
            execute(c, "CHECKPOINT");
            assertEquals("modified=no", modifiedProperty());

            // a directory with a file in it cannot be deleted or written to
            assertTrue(blocker.mkdir());
            assertTrue(new File(blocker, "x").createNewFile());

            try {
                execute(c, "INSERT INTO T VALUES 1");

                acknowledged = true;
            } catch (SQLException e) {
                acknowledged = false;
            }

            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        deleteRecursively(blocker);

        try (Connection c = connect()) {
            int count = queryInt(c, "SELECT COUNT(*) FROM T");

            if (acknowledged) {
                assertEquals("acknowledged commit lost", 1, count);
            }
        }
    }

    /**
     * A new database syncs each commit unless a write delay is set.
     */
    public void testWriteDelayDefaults() throws Exception {

        assertEquals(0, writeDelay("wd1", ""));
        assertEquals(100, writeDelay("wd2", ";hsqldb.write_delay_millis=100"));
        assertEquals(500, writeDelay("wd3", ";hsqldb.write_delay=true"));
        assertEquals(
            0,
            writeDelay(
                "wd4",
                ";hsqldb.write_delay=false;hsqldb.write_delay_millis=100"));
    }

    private int writeDelay(String name,
                           String properties) throws SQLException {

        String dbUrl = "jdbc:hsqldb:file:"
                       + new File(dir, name).getPath().replace('\\', '/')
                       + properties;

        try (Connection c = DriverManager.getConnection(dbUrl, "SA", "")) {
            int delay = getDatabase(c).logger.getWriteDelay();

            execute(c, "SHUTDOWN");

            return delay;
        }
    }

    /**
     * Creates table T, applies the setting and ends with a checkpoint, so
     * that the .properties file has modified=no.
     */
    private void createDatabase(String setting) throws SQLException {

        try (Connection c = connect()) {
            execute(c, "CREATE CACHED TABLE T(I INT)");
            execute(c, setting);
            execute(c, "CHECKPOINT");
        }
    }

    private String modifiedProperty() throws IOException {

        for (String line : Files.readAllLines(
                new File(dir, "test.properties").toPath())) {
            if (line.startsWith("modified=")) {
                return line;
            }
        }

        return null;
    }

    /**
     * Makes every later sync of the .log fail.
     */
    private static void failLogSync(Connection c) throws Exception {

        ScriptWriterBase writer = getDatabase(c).logger.log.dbLogWriter;
        Field            field  =
            ScriptWriterBase.class.getDeclaredField("outDescriptor");

        field.setAccessible(true);
        field.set(writer, (FileAccess.FileSync) () -> {
            throw new IOException("injected sync failure");
        });
    }

    private static Database getDatabase(Connection c) {
        return ((Session) ((JDBCConnection) c).getSession()).getDatabase();
    }

    private static void assertInsertFails(Connection c,
                                          int value) throws SQLException {

        try {
            execute(c, "INSERT INTO T VALUES " + value);
            fail("commit succeeded after a log failure");
        } catch (SQLException e) {}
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
        return new TestSuite(LogDurabilityTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
