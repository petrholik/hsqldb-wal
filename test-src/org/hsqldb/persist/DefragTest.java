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
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.BitSet;

import org.hsqldb.Database;
import org.hsqldb.lib.FileAccess;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * CHECKPOINT DEFRAG and SHUTDOWN COMPACT write the rows of the CACHED tables
 * to new files and replace the old files with them. Every row must be there
 * afterwards, found both by a scan and by the primary key, also after the
 * old .data file could not be replaced: on Windows a file cannot be replaced
 * while it is mapped or used by another program.
 */
@ForSubject(Log.class)
public class DefragTest extends TestCase {

    private static final int    ROWS = 20000;
    private static final String PAD  = new String(new char[300]).replace('\0',
        'x');
    private final BitSet        expected = new BitSet();
    private File                dir;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-defrag").toFile();
    }

    protected void tearDown() throws Exception {

        StorageHook.set(null);

        File[] files = dir.listFiles();

        for (int i = 0; files != null && i < files.length; i++) {
            files[i].delete();
        }

        dir.delete();
    }

    public void testRowsAfterDefragMapped() throws Exception {
        defragAndCompact(";hsqldb.nio_data_file=true");
    }

    public void testRowsAfterDefragNotMapped() throws Exception {
        defragAndCompact(";hsqldb.nio_data_file=false");
    }

    public void testRowsAfterDefragMappedMVCC() throws Exception {
        defragAndCompact(";hsqldb.nio_data_file=true;hsqldb.tx=mvcc");
    }

    /**
     * The defrag fails, nothing more is written to the files, and the next
     * open replaces them and has all the rows.
     */
    public void testDataFileNotReplaced() throws Exception {
        defragFails(".data", "SHUTDOWN");
    }

    public void testDataFileNotReplacedShutdownScript() throws Exception {
        defragFails(".data", "SHUTDOWN SCRIPT");
    }

    public void testDataFileNotReplacedCrash() throws Exception {
        defragFails(".data", "SHUTDOWN IMMEDIATELY");
    }

    public void testScriptFileNotReplaced() throws Exception {
        defragFails(".script", "SHUTDOWN");
    }

    private void defragAndCompact(String properties) throws Exception {

        for (int round = 0; round < 3; round++) {
            try (Connection c = connect(properties)) {
                if (round == 0) {
                    createTables(c);
                }

                insertAndDelete(c, round);
                execute(c, "CHECKPOINT DEFRAG");
                checkRows(c, "round " + round + " after the defrag");
                execute(c, "SHUTDOWN");
            }

            try (Connection c = connect(properties)) {
                checkRows(c, "round " + round + " after the defrag, reopened");
                execute(c, "SHUTDOWN COMPACT");
            }

            assertFalse(new File(dir, "db.data.new").exists());

            try (Connection c = connect(properties)) {
                checkRows(c, "round " + round + " after SHUTDOWN COMPACT");
                execute(c, "SHUTDOWN");
            }
        }
    }

    private void defragFails(String extension, String shutdown)
            throws Exception {

        StorageHook.set(new NotReplaced(extension));

        try (Connection c = connect("")) {
            createTables(c);
            insertAndDelete(c, 0);
            execute(c, "INSERT INTO M VALUES (1)");
            assertFails(c, "CHECKPOINT DEFRAG");

            // neither confirmed nor written over the new files
            assertFails(c, "INSERT INTO M VALUES (2)");
            assertFails(c, "CHECKPOINT");
            assertFails(c, "CHECKPOINT DEFRAG");
            assertFails(c, "BACKUP DATABASE TO '" + dir.getPath()
                           + "/b1/' NOT BLOCKING AS FILES");
            assertFails(c, "BACKUP DATABASE TO '" + dir.getPath()
                           + "/b2/' BLOCKING AS FILES");
            execute(c, shutdown);
        }

        // the files still cannot be replaced: the database does not open
        for (int i = 0; i < 2; i++) {
            try (Connection c = connect("")) {
                fail("opened with the old " + extension + " file");
            } catch (SQLException e) {
                assertTrue(e.toString(),
                           e.getMessage().contains("could not replace"));
            }
        }

        StorageHook.set(null);

        for (int i = 0; i < 2; i++) {
            try (Connection c = connect("")) {
                checkRows(c, "reopened " + i);

                try (Statement s = c.createStatement();
                        ResultSet r = s.executeQuery(
                            "SELECT COUNT(*), MAX(ID) FROM M")) {
                    r.next();
                    assertEquals(1, r.getInt(1));
                    assertEquals(1, r.getInt(2));
                }

                execute(c, "CHECKPOINT DEFRAG");
                checkRows(c, "reopened " + i + " after a defrag");
                execute(c, "SHUTDOWN");
            }
        }

        new File(dir, "b1").delete();
        new File(dir, "b2").delete();
    }

    private Connection connect(String properties) throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:file:"
                                           + new File(dir, "db").getPath()
                                           + properties, "SA", "");
    }

    private static void execute(Connection c, String sql) throws SQLException {

        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static void assertFails(Connection c, String sql) {

        try {
            execute(c, sql);
        } catch (SQLException e) {
            return;
        }

        fail("did not fail: " + sql);
    }

    private static void createTables(Connection c) throws SQLException {

        execute(c, "CREATE CACHED TABLE T(ID INT PRIMARY KEY, G INT,"
                   + " V VARCHAR(400))");
        execute(c, "CREATE INDEX T_G ON T(G)");
        execute(c, "CREATE MEMORY TABLE M(ID INT PRIMARY KEY)");
    }

    /** inserts ROWS rows and deletes every other one */
    private void insertAndDelete(Connection c, int round) throws SQLException {

        c.setAutoCommit(false);

        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO T VALUES (?, ?, ?)")) {
            for (int i = round * ROWS; i < (round + 1) * ROWS; i++) {
                ps.setInt(1, i);
                ps.setInt(2, i % 7);
                ps.setString(3, PAD + i);
                ps.executeUpdate();
                expected.set(i, i % 2 == 1);
            }
        }

        c.commit();
        c.setAutoCommit(true);
        execute(c, "DELETE FROM T WHERE MOD(ID, 2) = 0");
    }

    private void checkRows(Connection c, String when) throws SQLException {

        BitSet scanned = new BitSet();
        BitSet byGroup = new BitSet();
        BitSet byKey   = new BitSet();

        try (Statement s = c.createStatement()) {
            try (ResultSet r = s.executeQuery("SELECT ID, V FROM T")) {
                while (r.next()) {
                    assertFalse(when, scanned.get(r.getInt(1)));
                    scanned.set(r.getInt(1));
                    assertEquals(when, PAD + r.getInt(1), r.getString(2));
                }
            }

            for (int g = 0; g < 7; g++) {
                try (ResultSet r = s.executeQuery(
                        "SELECT ID FROM T WHERE G = " + g)) {
                    while (r.next()) {
                        byGroup.set(r.getInt(1));
                    }
                }
            }
        }

        try (PreparedStatement ps = c.prepareStatement(
                "SELECT V FROM T WHERE ID = ?")) {
            for (int i = expected.nextSetBit(0); i >= 0;
                    i = expected.nextSetBit(i + 1)) {
                ps.setInt(1, i);

                try (ResultSet r = ps.executeQuery()) {
                    if (r.next()) {
                        byKey.set(i);
                    }
                }
            }
        }

        assertEquals(when + ", rows by a scan", expected.cardinality(),
                     scanned.cardinality());
        assertEquals(when + ", rows by the primary key",
                     expected.cardinality(), byKey.cardinality());
        assertEquals(when + ", rows by the index", expected.cardinality(),
                     byGroup.cardinality());
        assertEquals(when, expected, scanned);
        assertEquals(when, expected, byGroup);
    }

    /** refuses to delete or replace one file, as Windows does with a file in use */
    private static class NotReplaced implements StorageHook {

        private final String extension;

        NotReplaced(String extension) {
            this.extension = extension;
        }

        public FileAccess wrap(Database database, FileAccess access) {

            return (FileAccess) Proxy.newProxyInstance(
                FileAccess.class.getClassLoader(),
                new Class<?>[]{ FileAccess.class },
                (proxy, method, args) -> {
                    boolean refused = false;

                    switch (method.getName()) {

                        case "removeElement" :
                        case "renameElement" :
                            refused = ((String) args[0]).endsWith(extension);
                            break;

                        case "renameElementOrCopy" :
                            refused = ((String) args[1]).endsWith(extension)
                                      && !isFirst((String) args[1]);
                            break;
                    }

                    if (refused) {
                        return false;
                    }

                    try {
                        return method.invoke(access, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        }

        /** a file that does not exist yet can be created */
        private static boolean isFirst(String fileName) {
            return !new File(fileName).exists();
        }

        public RandomAccessInterface wrap(Database database, String fileName,
                RandomAccessInterface file) {
            return file;
        }
    }
}
