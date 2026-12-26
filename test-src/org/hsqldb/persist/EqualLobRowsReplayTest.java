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
 * The log has the whole row for a DELETE from a table without a primary key.
 * When other rows have the same values and LOBs with the same contents, the
 * replay must delete the row with the LOBs that are in the log: the others are
 * no longer in use, and the next checkpoint deletes them.
 */
@ForSubject(Table.class)
public class EqualLobRowsReplayTest extends TestCase {

    private static final int rows = 4;

    private File       dir;
    private Connection c;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-lobs").toFile();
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

    public void testWithoutIndex() throws Exception {
        checkDelete("CACHED", false);
    }

    public void testWithIndex() throws Exception {
        checkDelete("CACHED", true);
    }

    public void testMemory() throws Exception {
        checkDelete("MEMORY", false);
    }

    private void checkDelete(String type, boolean index) throws Exception {

        open();

        for (int i = 0; i < rows; i++) {
            execute("CREATE " + type + " TABLE T" + i + "(ID INT, V CLOB, B BLOB)");

            if (index) {
                execute("CREATE INDEX I" + i + " ON T" + i + "(ID)");
            }

            for (int j = 0; j < rows; j++) {
                execute("INSERT INTO T" + i
                        + " VALUES (1, 'same text', X'0102')");
            }

            // one more row that has no LOBs
            execute("INSERT INTO T" + i + " VALUES (1, NULL, NULL)");

            // another one of the equal rows in each table
            try (Statement st = c.createStatement(
                    ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE);
                    ResultSet rs = st.executeQuery("SELECT ID, V, B FROM T"
                                                   + i)) {
                for (int j = 0; j <= i; j++) {
                    assertTrue(rs.next());
                }

                rs.deleteRow();
            }
        }

        execute("SHUTDOWN IMMEDIATELY");
        c.close();
        open();

        // the LOBs that are not in use are deleted
        execute("INSERT INTO T0 VALUES (2, 'other', NULL)");
        execute("DELETE FROM T0 WHERE ID = 2");
        execute("CHECKPOINT");

        for (int i = 0; i < rows; i++) {
            try (Statement st = c.createStatement();
                    ResultSet rs = st.executeQuery("SELECT V, B FROM T" + i
                        + " WHERE V IS NOT NULL")) {
                for (int j = 1; j < rows; j++) {
                    assertTrue(rs.next());
                    assertEquals("same text", rs.getString(1));
                    assertEquals(2, rs.getBytes(2).length);
                }

                assertFalse(rs.next());
            }
        }

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS")) {
            assertTrue(rs.next());
            assertEquals(rows * (rows - 1) * 2, rs.getInt(1));
        }
    }

    private void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:"
                                        + dir.getPath().replace('\\', '/')
                                        + "/test;hsqldb.write_delay=false",
                                        "SA", "");
    }

    private void execute(String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }
}
