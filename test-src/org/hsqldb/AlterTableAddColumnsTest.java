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
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * ALTER TABLE ADD with several columns on a CACHED table: the columns and
 * their values are there after a crash, when the statement is replayed from
 * the log, and after a checkpoint. A statement that fails adds no column,
 * before and after the crash. The syntax and the constraints are tested by
 * TestSelfAlterTableAddColumns.txt.
 */
@ForSubject(TableWorks.class)
public class AlterTableAddColumnsTest extends TestCase {

    static final int rows = 500;
    private File     dir;
    private String   url;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-add-columns").toFile();
        url = "jdbc:hsqldb:file:"
              + new File(dir, "test").getPath().replace('\\', '/')
              + ";hsqldb.cache_rows=100;hsqldb.cache_size=100"
              + ";hsqldb.full_log_replay=true";
    }

    protected void tearDown() throws Exception {
        deleteRecursively(dir);
    }

    public void testAddColumnsAfterCrashAndCheckpoint() throws Exception {

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CREATE CACHED TABLE T(ID INT PRIMARY KEY, V VARCHAR(100))");

            for (int i = 0; i < rows; i++) {
                execute(c, "INSERT INTO T VALUES (" + i + ", 'row " + i + "')");
            }

            execute(c, "CHECKPOINT");
            execute(c, "ALTER TABLE T ADD (A INT DEFAULT 1,"
                       + " B VARCHAR(20) DEFAULT 'b' NOT NULL, U INT UNIQUE)");

            // fails on the second column, so adds none
            try {
                execute(c, "ALTER TABLE T ADD X INT, ADD Y INT NOT NULL");
                fail("a NOT NULL column without default was added");
            } catch (SQLException e) {}

            execute(c, "INSERT INTO T VALUES (" + rows + ", 'new', 2, 'c', 5)");
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        // the log is replayed
        checkDatabase();

        // the .script and .data of the checkpoint
        checkDatabase();
    }

    /**
     * Checks the table and closes the database with a checkpoint.
     */
    private void checkDatabase() throws SQLException {

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            assertEquals("ID,V,A,B,U", columns(c));
            assertEquals(
                rows,
                count(c, "SELECT COUNT(*) FROM T WHERE A = 1 AND B = 'b'"
                         + " AND U IS NULL"));
            assertEquals(
                1,
                count(c, "SELECT COUNT(*) FROM T WHERE ID = " + rows
                         + " AND A = 2 AND B = 'c' AND U = 5"));

            try {
                execute(c, "UPDATE T SET U = 5 WHERE ID = 0");
                fail("the UNIQUE constraint of the new column is missing");
            } catch (SQLException e) {}

            checkIndexes(c);
            execute(c, "SHUTDOWN");
        }
    }

    private static String columns(Connection c) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS"
                    + " WHERE TABLE_NAME = 'T' ORDER BY ORDINAL_POSITION")) {
            while (rs.next()) {
                sb.append(sb.length() == 0 ? ""
                                           : ",").append(rs.getString(1));
            }
        }

        return sb.toString();
    }

    private static void checkIndexes(Connection c) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "PERFORM CHECK ALL TABLE INDEX")) {
            String rowCount = null;

            while (rs.next()) {
                String index = rs.getString(2);
                String info  = rs.getString(3);

                if (index.isEmpty()) {
                    rowCount = info.substring("rows ".length());
                } else {
                    assertEquals(index, "readable rows " + rowCount, info);
                }
            }
        }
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
        return new TestSuite(AlterTableAddColumnsTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
