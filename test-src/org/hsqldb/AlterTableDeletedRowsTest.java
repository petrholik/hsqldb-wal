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

import org.hsqldb.persist.RowStoreAVL;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * With MVLOCKS, a deleted row and the old version of an updated one stay in the
 * table until the transactions that were open at that time have ended. ALTER
 * TABLE and CREATE INDEX do not wait for those that did not use the table. They
 * must not bring the deleted rows back, and the other transaction must be able
 * to commit afterwards.
 */
@ForSubject(RowStoreAVL.class)
public class AlterTableDeletedRowsTest extends TestCase {

    private File       dir;
    private String     url;
    private Connection c;

    // has a transaction open, but does not use the table
    private Connection other;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-deleted").toFile();
        url = "jdbc:hsqldb:file:" + dir.getPath().replace('\\', '/')
              + "/test;hsqldb.tx=mvlocks";
        c     = DriverManager.getConnection(url, "SA", "");
        other = DriverManager.getConnection(url, "SA", "");

        execute("CREATE TABLE O(ID INT)");
        execute("INSERT INTO O VALUES 1");
        other.setAutoCommit(false);
    }

    protected void tearDown() throws Exception {

        try {
            execute("SHUTDOWN IMMEDIATELY");
        } finally {
            c.close();
            other.close();

            File[] files = dir.listFiles();

            for (int i = 0; files != null && i < files.length; i++) {
                files[i].delete();
            }

            dir.delete();
            super.tearDown();
        }
    }

    public void testDeletedRowsAddColumnCached() throws Exception {
        checkDeletedRows("CACHED", "ALTER TABLE T ADD COLUMN C INT");
    }

    public void testDeletedRowsAddColumnMemory() throws Exception {
        checkDeletedRows("MEMORY", "ALTER TABLE T ADD COLUMN C INT");
    }

    public void testDeletedRowsDropColumnCached() throws Exception {
        checkDeletedRows("CACHED", "ALTER TABLE T DROP COLUMN X");
    }

    public void testDeletedRowsDropColumnMemory() throws Exception {
        checkDeletedRows("MEMORY", "ALTER TABLE T DROP COLUMN X");
    }

    public void testDeletedRowsCreateIndexCached() throws Exception {
        checkDeletedRows("CACHED", "CREATE INDEX T_N ON T(N)");
    }

    public void testDeletedRowsCreateIndexMemory() throws Exception {
        checkDeletedRows("MEMORY", "CREATE INDEX T_N ON T(N)");
    }

    private void checkDeletedRows(String type, String ddl) throws Exception {

        createTable(type, "ID INT PRIMARY KEY");
        openOther();
        execute("DELETE FROM T WHERE ID <= 3");
        assertEquals("4 5 6 7 8 9 10", rows());
        execute(ddl);
        assertEquals("4 5 6 7 8 9 10", rows());
        other.commit();
        assertEquals("4 5 6 7 8 9 10", rows());

        // the keys of the deleted rows are free
        execute("INSERT INTO T(ID, N) VALUES (1, 1)");
        reopen();
        assertEquals("1 4 5 6 7 8 9 10", rows());
    }

    public void testUpdatedRowsCached() throws Exception {
        checkUpdatedRows("CACHED");
    }

    public void testUpdatedRowsMemory() throws Exception {
        checkUpdatedRows("MEMORY");
    }

    /** without a primary key, both versions of a row could be in the table */
    private void checkUpdatedRows(String type) throws Exception {

        createTable(type, "ID INT");
        openOther();
        execute("UPDATE T SET N = 100 WHERE ID <= 3");
        execute("ALTER TABLE T ADD COLUMN C INT");
        assertEquals("1 2 3 4 5 6 7 8 9 10", rows());
        assertEquals("3", query("SELECT COUNT(*) FROM T WHERE N = 100"));
        other.commit();
        assertEquals("1 2 3 4 5 6 7 8 9 10", rows());
    }

    public void testUpdatedRowsPrimaryKeyCached() throws Exception {
        checkUpdatedRowsPrimaryKey("CACHED");
    }

    public void testUpdatedRowsPrimaryKeyMemory() throws Exception {
        checkUpdatedRowsPrimaryKey("MEMORY");
    }

    /** the old versions of the rows have the same key as the new ones */
    private void checkUpdatedRowsPrimaryKey(String type) throws Exception {

        createTable(type, "ID INT PRIMARY KEY");
        openOther();
        execute("UPDATE T SET N = 100 WHERE ID <= 3");
        execute("ALTER TABLE T ADD COLUMN C INT");
        assertEquals("1 2 3 4 5 6 7 8 9 10", rows());
        assertEquals("3", query("SELECT COUNT(*) FROM T WHERE N = 100"));
        other.commit();
        assertEquals("1 2 3 4 5 6 7 8 9 10", rows());
    }

    public void testCommitAfterAlterTableCached() throws Exception {
        checkCommitAfterAlterTable("CACHED");
    }

    public void testCommitAfterAlterTableMemory() throws Exception {
        checkCommitAfterAlterTable("MEMORY");
    }

    /** the commit removes the deleted rows, whose table is not there now */
    private void checkCommitAfterAlterTable(String type) throws Exception {

        createTable(type, "ID INT PRIMARY KEY");
        openOther();

        try (Statement st = other.createStatement()) {
            st.execute("INSERT INTO O VALUES 2");
        }

        execute("DELETE FROM T WHERE ID <= 3");
        execute("ALTER TABLE T ADD COLUMN C INT");
        other.commit();
        reopen();
        assertEquals("2", query("SELECT COUNT(*) FROM O"));
    }

    public void testCommitAfterDropTableCached() throws Exception {
        checkCommitAfterDropTable("CACHED");
    }

    public void testCommitAfterDropTableMemory() throws Exception {
        checkCommitAfterDropTable("MEMORY");
    }

    private void checkCommitAfterDropTable(String type) throws Exception {

        createTable(type, "ID INT PRIMARY KEY");
        openOther();

        try (Statement st = other.createStatement()) {
            st.execute("INSERT INTO O VALUES 2");
        }

        execute("DELETE FROM T WHERE ID <= 3");
        execute("DROP TABLE T");
        other.commit();
        reopen();
        assertEquals("2", query("SELECT COUNT(*) FROM O"));
    }

    public void testLobsCached() throws Exception {
        checkLobs("CACHED");
    }

    public void testLobsMemory() throws Exception {
        checkLobs("MEMORY");
    }

    /** the LOBs of a deleted row are released once, with the row */
    private void checkLobs(String type) throws Exception {

        createTable(type, "ID INT PRIMARY KEY, L CLOB");
        execute("UPDATE T SET L = 'clob ' || ID");
        openOther();
        execute("DELETE FROM T WHERE ID <= 3");
        execute("ALTER TABLE T DROP COLUMN X");
        assertEquals("7", query("SELECT COUNT(*) FROM T"
                                + " WHERE CAST(L AS VARCHAR(20)) = 'clob ' || ID"));
        execute("ALTER TABLE T DROP COLUMN L");
        other.commit();
        assertEquals("4 5 6 7 8 9 10", rows());
        assertEquals("0",
                     query("SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS"
                           + " WHERE LOB_USAGE_COUNT <> 0"));
    }

    /** the rows with the history of a table are not deleted rows */
    public void testSystemVersionedTable() throws Exception {

        execute("CREATE CACHED TABLE T(ID INT PRIMARY KEY, N INT,"
                + " F TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW START,"
                + " E TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW END,"
                + " PERIOD FOR SYSTEM_TIME(F, E)) WITH SYSTEM VERSIONING");
        execute("INSERT INTO T(ID, N) VALUES (1, 1), (2, 2), (3, 3)");
        Thread.sleep(5);
        execute("UPDATE T SET N = 5 WHERE ID = 1");
        execute("DELETE FROM T WHERE ID = 2");

        String all = "SELECT COUNT(*) FROM T FOR SYSTEM_TIME FROM"
                     + " TIMESTAMP '2000-01-01 00:00:00+0:00' TO"
                     + " TIMESTAMP '9000-01-01 00:00:00+0:00'";

        assertEquals("4", query(all));
        execute("CREATE INDEX T_N ON T(N)");
        assertEquals("4", query(all));
        assertEquals("1 3", rows());
    }

    private void createTable(String type, String columns) throws SQLException {
        execute("CREATE " + type + " TABLE T(" + columns + ", N INT, X INT)");
        execute("INSERT INTO T(ID, N, X) SELECT I, I, I"
                + " FROM UNNEST(SEQUENCE_ARRAY(1, 10, 1)) AS S(I)");
    }

    private void openOther() throws SQLException {

        try (Statement st = other.createStatement();
                ResultSet rs = st.executeQuery("SELECT * FROM O")) {
            assertTrue(rs.next());
        }
    }

    private void reopen() throws SQLException {

        execute("SHUTDOWN");
        c.close();

        c = DriverManager.getConnection(url, "SA", "");
    }

    private String rows() throws SQLException {
        return query("SELECT GROUP_CONCAT(ID ORDER BY ID SEPARATOR ' ')"
                     + " FROM T");
    }

    private String query(String sql) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();

            return rs.getString(1);
        }
    }

    private void execute(String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }
}
