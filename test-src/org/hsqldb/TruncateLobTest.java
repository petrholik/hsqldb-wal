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
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * All the forms of TRUNCATE release the LOBs of the removed rows, but not
 * those that rows of another table use. The rows that another transaction still
 * keeps in the MVLOCKS mode have released theirs before.
 */
@ForSubject(StatementCommand.class)
public class TruncateLobTest extends TestCase {

    private static final int rows = 6;

    private File       dir;
    private Connection c;
    private Connection other;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-truncate").toFile();
    }

    protected void tearDown() throws Exception {

        if (c != null && !c.isClosed()) {
            execute(c, "SHUTDOWN IMMEDIATELY");
            c.close();
        }

        File[] files = dir.listFiles();

        for (int i = 0; files != null && i < files.length; i++) {
            files[i].delete();
        }

        dir.delete();
        super.tearDown();
    }

    public void testTable() throws Exception {
        checkTruncate("TRUNCATE TABLE S.T", "LOCKS");
        checkTruncate("TRUNCATE TABLE S.T", "MVLOCKS");
        checkTruncate("TRUNCATE TABLE S.T", "MVCC");
    }

    public void testTableAndCommit() throws Exception {
        checkTruncate("TRUNCATE TABLE S.T AND COMMIT", "LOCKS");
        checkTruncate("TRUNCATE TABLE S.T AND COMMIT", "MVLOCKS");
        checkTruncate("TRUNCATE TABLE S.T AND COMMIT", "MVCC");
    }

    public void testSchema() throws Exception {
        checkTruncate("TRUNCATE SCHEMA S AND COMMIT", "LOCKS");
        checkTruncate("TRUNCATE SCHEMA S AND COMMIT", "MVLOCKS");
        checkTruncate("TRUNCATE SCHEMA S AND COMMIT", "MVCC");
    }

    public void testVersioning() throws Exception {

        String sql =
            "TRUNCATE TABLE S.T VERSIONING TO TIMESTAMP '2100-01-01 00:00:00'";

        checkTruncate(sql, "LOCKS");
        checkTruncate(sql, "MVLOCKS");
        checkTruncate(sql, "MVCC");
    }

    public void testDropVersioning() throws Exception {
        checkTruncate("ALTER TABLE S.T DROP SYSTEM VERSIONING", "LOCKS");
        checkTruncate("ALTER TABLE S.T DROP SYSTEM VERSIONING", "MVLOCKS");
        checkTruncate("ALTER TABLE S.T DROP SYSTEM VERSIONING", "MVCC");
    }

    private void checkTruncate(String sql, String mode) throws Exception {

        String  message     = sql + " " + mode;
        boolean isVersioned = sql.contains("VERSIONING");

        open(mode);
        execute(c, "CREATE SCHEMA S");
        execute(c, "CREATE CACHED TABLE S.T(ID INT PRIMARY KEY, V CLOB"
                   + (isVersioned
                      ? ", F TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW START,"
                        + " E TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW END,"
                        + " PERIOD FOR SYSTEM_TIME(F, E)) WITH SYSTEM VERSIONING"
                      : ")"));
        execute(c, "CREATE TABLE K(ID INT PRIMARY KEY, V CLOB)");
        execute(c, "CREATE TABLE O(ID INT)");

        for (int i = 0; i < rows; i++) {
            execute(c, "INSERT INTO S.T(ID, V) VALUES (" + i + ", 'text')");
        }

        // these LOBs are in two tables
        execute(c, "INSERT INTO K SELECT ID, V FROM S.T WHERE ID < 4");

        // the transaction does not use the table
        other = DriverManager.getConnection(getUrl(mode), "SA", "");

        other.setAutoCommit(false);
        execute(other, "INSERT INTO O VALUES 1");
        Thread.sleep(2);
        execute(c, "DELETE FROM S.T WHERE ID IN (0, 5)");
        execute(c, "UPDATE S.T SET V = 'new' WHERE ID = 1");

        // schema changes wait in the MVCC mode
        Thread commit = new Thread() {

            public void run() {

                try {
                    Thread.sleep(200);
                    other.commit();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        };

        commit.start();
        execute(c, sql);
        commit.join();
        other.close();

        // 0 to 3 in K, and with versions, the new one in 1, and 2 to 4
        int lobs  = 4;
        int usage = 4;

        if (isVersioned) {
            lobs  += 2;
            usage += 4;
        }

        assertEquals(message, usage, getInt("SELECT SUM(LOB_USAGE_COUNT)"
                                            + " FROM SYSTEM_LOBS.LOB_IDS"));
        execute(c, "SHUTDOWN IMMEDIATELY");
        c.close();
        open(mode);
        assertEquals(message, usage, getInt("SELECT SUM(LOB_USAGE_COUNT)"
                                            + " FROM SYSTEM_LOBS.LOB_IDS"));

        // deletes the LOBs that are not in use, after a change of LOBs
        execute(c, "INSERT INTO K VALUES (10, 'x')");
        execute(c, "DELETE FROM K WHERE ID = 10");
        execute(c, "CHECKPOINT");
        assertEquals(message, lobs,
                     getInt("SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS"));
        assertEquals(message, 4, getInt("SELECT COUNT(*) FROM K"
                                        + " WHERE CHAR_LENGTH(V) = 4"));
        assertEquals(message, isVersioned ? 4 : 0,
                     getInt("SELECT COUNT(ID) FROM S.T WHERE V IS NOT NULL"));

        if (isVersioned) {
            assertEquals(message, 3, getInt("SELECT COUNT(ID) FROM S.T"
                                            + " WHERE CHAR_LENGTH(V) = 4"));
        }

        execute(c, "DROP SCHEMA PUBLIC CASCADE");
        execute(c, "DROP SCHEMA S CASCADE");
        execute(c, "SHUTDOWN");
        c.close();
    }

    private String getUrl(String mode) {
        return "jdbc:hsqldb:file:" + dir.getPath().replace('\\', '/')
               + "/test;hsqldb.write_delay=false;hsqldb.full_log_replay=true;"
               + "hsqldb.tx=" + mode;
    }

    private void open(String mode) throws SQLException {
        c = DriverManager.getConnection(getUrl(mode), "SA", "");

        execute(c, "SET DATABASE TRANSACTION CONTROL " + mode);
    }

    private int getInt(String sql) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());

            return rs.getInt(1);
        }
    }

    private static void execute(Connection c, String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }
}
