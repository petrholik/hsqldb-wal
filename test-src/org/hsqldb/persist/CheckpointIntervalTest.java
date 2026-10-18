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
import java.util.function.BooleanSupplier;

import org.hsqldb.testbase.ForSubject;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * SET FILES CHECKPOINT INTERVAL and hsqldb.checkpoint_interval start a
 * checkpoint after each interval in which something was written to the
 * log.
 */
@ForSubject(Logger.class)
public class CheckpointIntervalTest extends TestCase {

    private File   dir;
    private String url;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-checkpoint-interval").toFile();
        url = "jdbc:hsqldb:file:"
              + new File(dir, "test").getPath().replace('\\', '/');
    }

    protected void tearDown() throws Exception {

        try (Connection c = connect("")) {
            execute(c, "SHUTDOWN");
        } catch (SQLException e) {}

        deleteRecursively(dir);
    }

    public void testCheckpointAfterChanges() throws Exception {

        try (Connection c = connect(";hsqldb.checkpoint_interval=1")) {
            execute(c, "CREATE CACHED TABLE T(I INT)");
            execute(c, "INSERT INTO T VALUES 1");
            assertTrue(logLength() > 0);
            waitFor("checkpoint after changes", () -> logLength() == 0);

            // the next change is checkpointed too
            execute(c, "INSERT INTO T VALUES 2");
            assertTrue(logLength() > 0);
            waitFor("checkpoint after next change", () -> logLength() == 0);
        }
    }

    /**
     * Before the fix of the DISCONNECT logging, the session of each
     * checkpoint logged its DISCONNECT and the next interval found the log
     * modified again.
     */
    public void testNoCheckpointWithoutChanges() throws Exception {

        try (Connection c = connect(";hsqldb.checkpoint_interval=1")) {
            execute(c, "CREATE CACHED TABLE T(I INT)");
            waitFor("checkpoint after changes", () -> logLength() == 0);

            long modified = new File(dir, "test.script").lastModified();

            Thread.sleep(3000);
            assertEquals(0, logLength());
            assertEquals(
                "checkpoint without changes",
                modified,
                new File(dir, "test.script").lastModified());
        }
    }

    /**
     * Connections that only read do not write DISCONNECT to the log.
     */
    public void testReadOnlyConnectionWritesNothing() throws Exception {

        try (Connection c = connect("")) {
            execute(c, "CREATE CACHED TABLE T(I INT)");
            execute(c, "CHECKPOINT");
            assertEquals(0, logLength());

            try (Connection reader = connect("")) {
                queryString(reader, "SELECT COUNT(*) FROM T");
            }

            assertEquals(0, logLength());
        }
    }

    /**
     * The default of 600 seconds is not written to the .script file, so
     * that older versions can open the database.
     */
    public void testDefault() throws Exception {

        try (Connection c = connect("")) {
            assertEquals("600", intervalProperty(c));
            execute(c, "SHUTDOWN");
        }

        assertFalse(scriptContains("CHECKPOINT INTERVAL"));

        // an existing database also gets the default, after a normal
        // shutdown and after recovery
        try (Connection c = connect("")) {
            assertEquals("600", intervalProperty(c));
            execute(c, "CREATE CACHED TABLE T(I INT)");
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        try (Connection c = connect("")) {
            assertEquals("600", intervalProperty(c));
            execute(c, "SHUTDOWN");
        }

        assertFalse(scriptContains("CHECKPOINT INTERVAL"));
    }

    public void testSettingIsPersisted() throws Exception {

        try (Connection c = connect("")) {
            execute(c, "CREATE CACHED TABLE T(I INT)");
            execute(c, "SET FILES CHECKPOINT INTERVAL 1");
            execute(c, "SHUTDOWN");
        }

        try (Connection c = connect("")) {
            assertEquals("1", intervalProperty(c));
            execute(c, "INSERT INTO T VALUES 1");
            waitFor("checkpoint after reopen", () -> logLength() == 0);
            execute(c, "SET FILES CHECKPOINT INTERVAL 0");
            execute(c, "SHUTDOWN");
        }

        assertTrue(scriptContains("SET FILES CHECKPOINT INTERVAL 0"));

        try (Connection c = connect("")) {
            assertEquals("0", intervalProperty(c));
        }
    }

    private boolean scriptContains(String text) throws IOException {

        for (String line : Files.readAllLines(
                new File(dir, "test.script").toPath())) {
            if (line.contains(text)) {
                return true;
            }
        }

        return false;
    }

    /**
     * The URL property applies to an existing database when it is opened.
     */
    public void testUrlPropertyForExistingDatabase() throws Exception {

        try (Connection c = connect("")) {
            execute(c, "CREATE CACHED TABLE T(I INT)");
            execute(c, "SHUTDOWN");
        }

        try (Connection c = connect(";hsqldb.checkpoint_interval=1")) {
            assertEquals("1", intervalProperty(c));
            execute(c, "INSERT INTO T VALUES 1");
            waitFor("checkpoint", () -> logLength() == 0);
        }
    }

    private long logLength() {
        return new File(dir, "test.log").length();
    }

    private static String intervalProperty(Connection c) throws SQLException {
        return queryString(
            c,
            "SELECT PROPERTY_VALUE FROM INFORMATION_SCHEMA.SYSTEM_PROPERTIES"
            + " WHERE PROPERTY_NAME = 'hsqldb.checkpoint_interval'");
    }

    private static void waitFor(String what,
                                BooleanSupplier condition)
                                throws InterruptedException {

        long limit = System.currentTimeMillis() + 10000;

        while (!condition.getAsBoolean()) {
            assertTrue(
                "timed out waiting for " + what,
                System.currentTimeMillis() < limit);
            Thread.sleep(50);
        }
    }

    private Connection connect(String properties) throws SQLException {
        return DriverManager.getConnection(url + properties, "SA", "");
    }

    private static void execute(Connection c,
                                String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static String queryString(Connection c,
                                      String sql) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());

            return rs.getString(1);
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
        return new TestSuite(CheckpointIntervalTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
