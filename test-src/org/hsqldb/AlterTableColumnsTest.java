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
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import org.hsqldb.testbase.ForSubject;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * ALTER TABLE ADD and DROP with several columns on a CACHED table: the
 * columns and the values are right after a crash, when the statement is
 * replayed from the log, and after a checkpoint. A statement that fails
 * changes nothing, before and after the crash. The LOBs of dropped columns
 * are released, those of added columns are kept. The syntax and the
 * constraints are tested by TestSelfAlterTableAddColumns.txt and
 * TestSelfAlterTableDropColumns.txt.
 */
@ForSubject(TableWorks.class)
public class AlterTableColumnsTest extends TestCase {

    static final int rows    = 500;
    static final int lobRows = 5;
    private File     dir;
    private String   url;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-alter-columns").toFile();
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

    public void testDropColumnsAfterCrashAndCheckpoint() throws Exception {

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CREATE CACHED TABLE T(ID INT PRIMARY KEY, A INT,"
                       + " B INT, C VARCHAR(20), D VARCHAR(20), E INT,"
                       + " CONSTRAINT T_BC UNIQUE (B, C))");
            execute(c, "CREATE INDEX T_D ON T(D)");

            for (int i = 0; i < rows; i++) {
                execute(c, "INSERT INTO T VALUES (" + i + ", " + i * 10 + ", "
                           + i + ", 'c" + i + "', 'd" + i + "', " + (i + 5)
                           + ")");
            }

            execute(c, "CHECKPOINT");

            // adjacent columns, with the constraint on them only
            execute(c, "ALTER TABLE T DROP (B, C)");

            // fails on the second column, so drops none
            try {
                execute(c, "ALTER TABLE T DROP D, DROP X");
                fail("a column that does not exist was dropped");
            } catch (SQLException e) {}

            execute(c, "ALTER TABLE T DROP COLUMN IF EXISTS X, DROP E");
            execute(c, "INSERT INTO T VALUES (" + rows + ", 1, 'new')");
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        // the log is replayed
        checkDroppedColumns();

        // the .script and .data of the checkpoint
        checkDroppedColumns();
    }

    /**
     * Checks the table and closes the database with a checkpoint.
     */
    private void checkDroppedColumns() throws SQLException {

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            assertEquals("ID,A,D", columns(c));
            assertEquals(
                rows,
                count(c, "SELECT COUNT(*) FROM T WHERE A = ID * 10"
                         + " AND D = 'd' || ID"));
            assertEquals(
                1,
                count(c, "SELECT COUNT(*) FROM T WHERE ID = " + rows
                         + " AND A = 1 AND D = 'new'"));
            assertEquals(
                0,
                count(c, "SELECT COUNT(*) FROM INFORMATION_SCHEMA"
                         + ".TABLE_CONSTRAINTS WHERE CONSTRAINT_NAME = 'T_BC'"));
            checkIndexes(c);
            execute(c, "SHUTDOWN");
        }
    }

    /**
     * Drops every set of the columns C1 to C6 from a MEMORY and a CACHED
     * table, alternately with DROP ( ... ) and with DROP ..., DROP ..., and
     * checks the values of the other columns and the indexes.
     */
    public void testDropEverySetOfColumns() throws Exception {

        final int columnCount = 6;
        final int rowCount    = 10;
        String    previous    = "";

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            for (String type : new String[] {
                "MEMORY", "CACHED"
            }) {
                for (int set = 1; set < 1 << columnCount; set++) {
                    try {
                        previous = dropSet(c, type, set, columnCount,
                                           rowCount);
                    } catch (SQLException e) {
                        throw new AssertionError(type + " set " + set
                                                 + ", previous: " + previous,
                                                 e);
                    }
                }
            }

            execute(c, "SHUTDOWN");
        }
    }

    /**
     * Creates the table, drops the columns of the set and checks the table.
     * Returns the ALTER TABLE statement.
     */
    private static String dropSet(Connection c, String type, int set,
                                  int columnCount,
                                  int rowCount) throws SQLException {

                    execute(c, "DROP TABLE T IF EXISTS");
                    execute(c, "CREATE " + type + " TABLE T(ID INT PRIMARY KEY,"
                               + " C1 INT, C2 VARCHAR(10), C3 INT,"
                               + " C4 VARCHAR(10), C5 INT, C6 INT)");
                    execute(c, "CREATE INDEX T_C3 ON T(C3)");
                    execute(c, "CREATE INDEX T_C5_C6 ON T(C5, C6)");

                    for (int r = 0; r < rowCount; r++) {
                        execute(c, "INSERT INTO T VALUES (" + r + ", "
                                   + value(r, 1) + ", '" + value(r, 2)
                                   + "', " + value(r, 3) + ", '"
                                   + value(r, 4) + "', " + value(r, 5) + ", "
                                   + value(r, 6) + ")");
                    }

                    StringBuilder dropped  = new StringBuilder();
                    StringBuilder expected = new StringBuilder("ID");

                    for (int col = 1; col <= columnCount; col++) {
                        if ((set & 1 << (col - 1)) == 0) {
                            expected.append(",C").append(col);
                        } else if (set % 2 == 0) {
                            dropped.append(dropped.length() == 0 ? ""
                                                                 : ", ")
                                   .append('C').append(col);
                        } else {
                            dropped.append(dropped.length() == 0 ? "DROP C"
                                                                 : ", DROP C")
                                   .append(col);
                        }
                    }

                    String sql = set % 2 == 0
                                 ? "ALTER TABLE T DROP (" + dropped + ")"
                                 : "ALTER TABLE T " + dropped;

                    execute(c, sql);
                    assertEquals(type + " " + sql, expected.toString(),
                                 columns(c));

                    try (Statement st = c.createStatement();
                            ResultSet rs = st.executeQuery(
                                "SELECT * FROM T ORDER BY ID")) {
                        for (int r = 0; r < rowCount; r++) {
                            assertTrue(rs.next());

                            for (int col = 1, i = 2; col <= columnCount;
                                    col++) {
                                if ((set & 1 << (col - 1)) == 0) {
                                    assertEquals(type + " " + sql + " row " + r
                                                 + " C" + col, value(r, col),
                                                 rs.getString(i++));
                                }
                            }
                        }
                    }

                    checkIndexes(c);

                    return type + " " + sql;
    }

    /**
     * The value of a column of a row, a string for the VARCHAR columns C2
     * and C4, a number for the others.
     */
    private static String value(int row, int col) {
        return col == 2 || col == 4 ? "c" + col + "-" + row
                                    : String.valueOf(row * 10 + col);
    }

    /**
     * Drops LOB columns after a column that is not a LOB, in one statement:
     * their LOBs are released and those of the other columns are kept, also
     * after a crash and after a checkpoint.
     */
    public void testDropColumnsReleasesLobs() throws Exception {

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CREATE CACHED TABLE T(ID INT PRIMARY KEY, A INT,"
                       + " C1 CLOB, B1 BLOB, C2 CLOB)");

            for (int i = 0; i < lobRows; i++) {
                execute(c, "INSERT INTO T VALUES (" + i + ", 1, 'c1-" + i
                           + "', X'0" + i + "', 'c2-" + i + "')");
            }

            // no LOBs to release
            execute(c, "INSERT INTO T VALUES (" + lobRows
                       + ", 1, NULL, NULL, NULL)");
            assertEquals(3 * lobRows, usedLobs(c));
            execute(c, "CHECKPOINT");
            execute(c, "ALTER TABLE T DROP (A, C1, B1)");
            assertEquals(lobRows, usedLobs(c));
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        // the log is replayed, then the .script and .data of the checkpoint
        checkLobs("ID,C2", "C2 = 'c2-' || ID", lobRows);
        checkLobs("ID,C2", "C2 = 'c2-' || ID", lobRows);
    }

    /**
     * Drops every set of LOB and other columns: exactly the LOBs of the
     * columns that are left are in use.
     */
    public void testDropEverySetOfLobColumns() throws Exception {

        String[] names = {
            "A", "C1", "B", "C2", "C3"
        };

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            for (String type : new String[] {
                "MEMORY", "CACHED"
            }) {
                for (int set = 1; set < 1 << names.length; set++) {
                    execute(c, "CREATE " + type + " TABLE T(ID INT PRIMARY KEY,"
                               + " A INT, C1 CLOB, B INT, C2 CLOB, C3 CLOB)");

                    for (int i = 0; i < lobRows; i++) {
                        execute(c, "INSERT INTO T VALUES (" + i
                                   + ", 1, 'x', 2, 'y', 'z')");
                    }

                    StringBuilder dropped  = new StringBuilder();
                    int           lobsLeft = 0;

                    for (int i = 0; i < names.length; i++) {
                        if ((set & 1 << i) != 0) {
                            dropped.append(dropped.length() == 0 ? ""
                                                                 : ", ")
                                   .append(names[i]);
                        } else if (names[i].startsWith("C")) {
                            lobsLeft += lobRows;
                        }
                    }

                    String sql = "ALTER TABLE T DROP (" + dropped + ")";

                    execute(c, sql);
                    assertEquals(type + " " + sql, lobsLeft, usedLobs(c));
                    execute(c, "DROP TABLE T");
                    assertEquals(type + " " + sql, 0, usedLobs(c));
                }
            }

            execute(c, "SHUTDOWN");
        }
    }

    /**
     * Adds LOB columns with a default after a column that is not a LOB, in
     * one statement: the rows share one LOB for each column, which a
     * checkpoint does not delete, and dropping the columns releases them.
     */
    public void testAddColumnsKeepsLobs() throws Exception {
        checkAddLobs("SHUTDOWN");
    }

    /**
     * The replay of the statement after a crash uses the logged LOBs.
     */
    public void testAddLobColumnsAfterCrash() throws Exception {
        checkAddLobs("SHUTDOWN IMMEDIATELY");
    }

    public void testAddLobColumnsAfterCrashMVLocks() throws Exception {

        url += ";hsqldb.tx=mvlocks";

        checkAddLobs("SHUTDOWN IMMEDIATELY");
    }

    public void testAddLobColumnsAfterCrashMVCC() throws Exception {

        url += ";hsqldb.tx=mvcc";

        checkAddLobs("SHUTDOWN IMMEDIATELY");
    }

    /**
     * An encrypted database has a text log.
     */
    public void testAddLobColumnsAfterCrashEncrypted() throws Exception {

        url += ";crypt_key=604a6105889da65326bf35790a923932;crypt_type=AES"
               + ";hsqldb.default_table_type=cached";

        checkAddLobs("SHUTDOWN IMMEDIATELY");
    }

    private void checkAddLobs(String shutdown) throws SQLException {

        // cast, as an encrypted database compares LOBs wrong, see BACKLOG.md
        String condition = "A = 1 AND CAST(C1 AS VARCHAR(9)) = 'one'"
                           + " AND CAST(C2 AS VARCHAR(9)) = 'two'"
                           + " AND CAST(B1 AS VARBINARY(9)) = X'0102'"
                           + " AND N1 IS NULL";

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            createLobTable(c);
            execute(c, addLobsSQL + " -- comment");
            assertEquals(3, usedLobs(c));
            assertEquals(3 * lobRows, lobUsage(c));

            // the other rows still use the LOBs
            execute(c, "DELETE FROM T WHERE ID = 0");
            execute(c, "UPDATE T SET C1 = 'new' WHERE ID = 1");
            execute(c, "INSERT INTO T(ID) VALUES (" + lobRows + ")");
            execute(c, "UPDATE T SET C1 = 'one' WHERE ID = 1");
            execute(c, shutdown);
        }

        // the default LOBs, those of the new row and the updated one
        checkLobs("ID,A,C1,C2,B1,N1", condition, 3 + 3 + 1);
        checkLobs("ID,A,C1,C2,B1,N1", condition, 3 + 3 + 1);

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            assertEquals(3 * lobRows, lobUsage(c));
            execute(c, "ALTER TABLE T DROP (A, C1, C2, B1, N1)");
            assertEquals(0, usedLobs(c));
            execute(c, "SHUTDOWN");
        }
    }

    private static final String addLobsSQL =
        "ALTER TABLE T ADD (A INT DEFAULT 1, C1 CLOB DEFAULT 'one',"
        + " C2 CLOB DEFAULT 'two', B1 BLOB DEFAULT X'0102', N1 CLOB)";

    private static void createLobTable(Connection c) throws SQLException {

        execute(c, "CREATE CACHED TABLE T(ID INT PRIMARY KEY)");

        for (int i = 0; i < lobRows; i++) {
            execute(c, "INSERT INTO T VALUES (" + i + ")");
        }

        execute(c, "CHECKPOINT");
    }

    /**
     * Cuts the log before, in and after every record from the ALTER TABLE
     * statement on, as a crash can: either the columns are not there or they are with their
     * LOBs, which are in use, or, for DROP, are not.
     */
    public void testAddAndDropLobColumnsWithCutLog() throws Exception {

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            createLobTable(c);
            execute(c, addLobsSQL);
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        int found = checkCutLog("ALTER TABLE T ADD", 3 * lobRows, 0);

        assertTrue("the statement was never replayed", found > 0);

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "CHECKPOINT");
            execute(c, "ALTER TABLE T DROP (A, C1, C2, B1, N1)");
            execute(c, "SHUTDOWN IMMEDIATELY");
        }

        found = checkCutLog("ALTER TABLE T DROP", 3 * lobRows, 0);

        assertTrue("the statement was always replayed", found > 0);
    }

    /**
     * Returns the number of cuts after which the table has the columns.
     */
    private int checkCutLog(String sql, int usageWith,
                            int usageWithout) throws Exception {

        byte[] log = Files.readAllBytes(new File(dir, "test.log").toPath());
        int start = new String(log, StandardCharsets.ISO_8859_1).indexOf(sql);
        int    found = 0;
        File   copy  = new File(dir, "copy");

        assertTrue(start > 0);

        // the file header, then records with their length and 12 more bytes
        int[] cuts     = new int[log.length];
        int   cutCount = 0;

        for (int pos = 32; pos < log.length; ) {
            int next = pos + 16 + ByteBuffer.wrap(log).getInt(pos);

            if (next > start) {
                cuts[cutCount++] = pos;
                cuts[cutCount++] = (pos + next) / 2;
            }

            pos = next;
        }

        cuts[cutCount++] = log.length;

        for (int i = 0; i < cutCount; i++) {
            int length = cuts[i];

            deleteRecursively(copy);
            assertTrue(copy.mkdir());

            for (File file : dir.listFiles()) {
                if (file.isFile() && !file.getName().endsWith(".lck")
                        && !file.getName().endsWith(".log")) {
                    Files.copy(file.toPath(),
                               new File(copy, file.getName()).toPath());
                }
            }

            Files.write(new File(copy, "test.log").toPath(),
                        Arrays.copyOf(log, length));

            String copyUrl = "jdbc:hsqldb:file:"
                             + new File(copy, "test").getPath().replace(
                                 '\\', '/');
            String message = sql + " cut at " + length + " of " + log.length;

            try (Connection c = DriverManager.getConnection(copyUrl, "SA",
                    "")) {
                if (columns(c).equals("ID")) {
                    assertEquals(message, usageWithout, lobUsage(c));
                } else {
                    assertEquals(message, "ID,A,C1,C2,B1,N1", columns(c));
                    assertEquals(message, usageWith, lobUsage(c));
                    assertEquals(message, lobRows,
                                 count(c, "SELECT COUNT(*) FROM T WHERE"
                                          + " C1 = 'one' AND C2 = 'two'"
                                          + " AND B1 = X'0102'"));

                    found++;
                }

                execute(c, "SHUTDOWN");
            }
        }

        deleteRecursively(copy);

        return found;
    }

    /**
     * Checks the columns of the table, that lobRows rows match the condition
     * and the number of LOBs in use, and closes the database with a
     * checkpoint, which deletes the LOBs that are not in use.
     */
    private void checkLobs(String columns, String condition,
                           int lobs) throws SQLException {

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            assertEquals(columns, columns(c));
            assertEquals(lobs, usedLobs(c));
            assertEquals(
                lobRows,
                count(c, "SELECT COUNT(*) FROM T WHERE " + condition));
            checkIndexes(c);
            execute(c, "SHUTDOWN");
        }
    }

    private static int usedLobs(Connection c) throws SQLException {
        return count(c, "SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS"
                        + " WHERE LOB_USAGE_COUNT > 0");
    }

    /**
     * The number of values of all rows that are LOBs.
     */
    private static int lobUsage(Connection c) throws SQLException {
        return count(c, "SELECT COALESCE(SUM(LOB_USAGE_COUNT), 0)"
                        + " FROM SYSTEM_LOBS.LOB_IDS");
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
        return new TestSuite(AlterTableColumnsTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
