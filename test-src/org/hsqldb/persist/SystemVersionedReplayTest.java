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

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.Table;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Opens a database with a system-versioned table after a crash. The log has
 * only the key of a deleted row, and the old versions of the row have the same
 * key: the replay must delete the current version.
 */
@ForSubject(Table.class)
public class SystemVersionedReplayTest extends TestCase {

    private static final String history =
        " FOR SYSTEM_TIME FROM TIMESTAMP '2000-01-01 00:00:00'"
        + " TO TIMESTAMP '9000-01-01 00:00:00'";

    private File       dir;
    private Connection c;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-versions").toFile();
    }

    protected void tearDown() throws Exception {

        if (c != null && !c.isClosed()) {
            execute("SHUTDOWN IMMEDIATELY");
            c.close();
        }

        File[] files = dir.listFiles();

        for (int i = 0; files != null && i < files.length; i++) {
            files[i].delete();
        }

        dir.delete();
        super.tearDown();
    }

    public void testMemory() throws Exception {
        checkReplay("MEMORY", "INT PRIMARY KEY", "LOCKS");
    }

    public void testMemoryWithoutKey() throws Exception {
        checkReplay("MEMORY", "INT", "LOCKS");
    }

    public void testCached() throws Exception {
        checkReplay("CACHED", "INT PRIMARY KEY", "LOCKS");
    }

    public void testCachedWithoutKey() throws Exception {
        checkReplay("CACHED", "INT", "LOCKS");
    }

    public void testCachedMVLocks() throws Exception {
        checkReplay("CACHED", "INT PRIMARY KEY", "MVLOCKS");
    }

    public void testCachedMVCC() throws Exception {
        checkReplay("CACHED", "INT PRIMARY KEY", "MVCC");
    }

    private void checkReplay(String type, String key,
                             String mode) throws Exception {

        open(mode);
        execute("CREATE " + type + " TABLE T(ID " + key + ", V INT, L CLOB,"
                + " F TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW START,"
                + " E TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW END,"
                + " PERIOD FOR SYSTEM_TIME(F, E)) WITH SYSTEM VERSIONING");

        for (int i = 0; i < 5; i++) {
            execute("INSERT INTO T(ID, V, L) VALUES (" + i + ", 0, 'first')");
        }

        changeRows(10);

        String expected = getContents();

        // the first, 3 changes, 2 rows deleted and a new one
        assertEquals("5|", query("SELECT COUNT(ID) FROM T WHERE V >= 0"));
        assertEquals("22|", query("SELECT COUNT(*) FROM T" + history));

        reopenAfterCrash(mode);
        assertEquals(expected, getContents());

        // with rows of the old versions from the checkpoint
        execute("CHECKPOINT");
        assertEquals(expected, getContents());
        changeRows(20);

        expected = getContents();

        reopenAfterCrash(mode);
        assertEquals(expected, getContents());
        changeRows(30);

        expected = getContents();

        execute("SHUTDOWN");
        c.close();
        open(mode);
        assertEquals(expected, getContents());

        // deletes the old versions too
        execute("TRUNCATE TABLE T");
        execute("INSERT INTO T(ID, V, L) VALUES (1, 40, 'new')");
        assertEquals("1|", query("SELECT COUNT(*) FROM T" + history));

        expected = getContents();

        reopenAfterCrash(mode);
        assertEquals(expected, getContents());
    }

    private void changeRows(int value) throws Exception {

        for (int i = 0; i < 3; i++) {
            execute("UPDATE T SET V = " + (value + i) + ", L = 'text "
                    + (value + i) + "'");
            Thread.sleep(2);
        }

        execute("DELETE FROM T WHERE ID = 1");
        Thread.sleep(2);

        // several changes of a row in a transaction make one old version
        c.setAutoCommit(false);
        execute("DELETE FROM T WHERE ID = 2");
        execute("INSERT INTO T(ID, V, L) VALUES (1, " + value + ", 'again')");
        execute("INSERT INTO T(ID, V, L) VALUES (2, " + value + ", 'again')");
        execute("UPDATE T SET V = V + 1 WHERE ID = 2");
        execute("UPDATE T SET V = V + 1 WHERE ID = 2");
        c.commit();
        c.setAutoCommit(true);
        Thread.sleep(2);
    }

    private String getContents() throws SQLException {
        return query("SELECT ID, V, L FROM T ORDER BY ID") + "\n"
               + query("SELECT ID, V, L, F, E FROM T" + history
                       + " ORDER BY ID, F, E, V");
    }

    private void open(String mode) throws SQLException {
        c = DriverManager.getConnection(
            "jdbc:hsqldb:file:" + dir.getPath().replace('\\', '/')
            + "/test;hsqldb.write_delay=false;hsqldb.full_log_replay=true;"
            + "hsqldb.tx=" + mode, "SA", "");
    }

    private void reopenAfterCrash(String mode) throws SQLException {
        execute("SHUTDOWN IMMEDIATELY");
        c.close();
        open(mode);
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(i == 1 ? "" : ", ").append(rs.getString(i));
                }

                sb.append('|');
            }
        }

        return sb.toString();
    }

    private void execute(String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }
}
