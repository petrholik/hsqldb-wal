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

import org.hsqldb.error.ErrorCode;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Drops columns that generated columns of the table are made from.
 */
@ForSubject(TableWorks.class)
public class AlterTableDropGeneratedTest extends TestCase {

    private File       dir;
    private Connection c;

    public void testCached() throws Exception {
        checkDrop("CACHED");
    }

    public void testMemory() throws Exception {
        checkDrop("MEMORY");
    }

    private void checkDrop(String type) throws Exception {

        execute("CREATE " + type + " TABLE T(ID INT PRIMARY KEY, A INT, B INT,"
                + " G INT GENERATED ALWAYS AS (B * 2), Z INT,"
                + " H INT GENERATED ALWAYS AS (B + Z))");
        execute("CREATE INDEX T_G ON T(G)");
        execute("INSERT INTO T(ID, A, B, Z) VALUES (1, 2, 3, 4), (2, 3, 4, 5)");

        // the default is RESTRICT
        assertFails("ALTER TABLE T DROP COLUMN B", ErrorCode.X_42536);
        assertFails("ALTER TABLE T DROP COLUMN B RESTRICT", ErrorCode.X_42536);
        assertFails("ALTER TABLE T DROP COLUMN Z, DROP COLUMN G",
                    ErrorCode.X_42536);
        assertEquals("1 2 3 6 4 7|2 3 4 8 5 9|",
                     query("SELECT * FROM T ORDER BY ID"));

        // a column before the used ones
        execute("ALTER TABLE T DROP COLUMN A");
        execute("INSERT INTO T(ID, B, Z) VALUES (3, 5, 6)");
        assertEquals("1 3 6 4 7|2 4 8 5 9|3 5 10 6 11|",
                     query("SELECT * FROM T ORDER BY ID"));

        // together with the only generated column that uses it
        execute("ALTER TABLE T DROP COLUMN Z, DROP COLUMN H");
        reopen();
        assertEquals("1 3 6|2 4 8|3 5 10|",
                     query("SELECT * FROM T ORDER BY ID"));

        execute("ALTER TABLE T ADD COLUMN K INT"
                + " GENERATED ALWAYS AS (B - 1) UNIQUE");
        execute("ALTER TABLE T ADD COLUMN N INT DEFAULT 1");
        execute("CREATE VIEW V AS SELECT ID, G FROM T");

        // CASCADE drops the generated columns, their indexes, constraints and
        // views
        execute("ALTER TABLE T DROP COLUMN B CASCADE");
        assertEquals("1 1|2 1|3 1|", query("SELECT * FROM T ORDER BY ID"));
        assertFails("SELECT * FROM V", ErrorCode.X_42501);
        execute("INSERT INTO T VALUES (4, 5)");
        reopen();
        assertEquals("1 1|2 1|3 1|4 5|", query("SELECT * FROM T ORDER BY ID"));
        execute("SHUTDOWN");
        open();
        assertEquals("1 1|2 1|3 1|4 5|", query("SELECT * FROM T ORDER BY ID"));

        // only a generated column can't be the rest of the table
        execute("CREATE TABLE U(A INT, G INT GENERATED ALWAYS AS (A))");
        assertFails("ALTER TABLE U DROP COLUMN A CASCADE", ErrorCode.X_42591);
        execute("INSERT INTO U(A) VALUES (1)");
        assertEquals("1 1|", query("SELECT * FROM U"));
    }

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-alter").toFile();

        open();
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

    private void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:"
                                        + dir.getPath().replace('\\', '/')
                                        + "/test;hsqldb.write_delay=false",
                                        "SA", "");
    }

    /** closes the database without a checkpoint, the log is replayed */
    private void reopen() throws SQLException {

        execute("SHUTDOWN IMMEDIATELY");
        c.close();
        open();
    }

    private void assertFails(String sql, int code) {

        try {
            execute(sql);
        } catch (SQLException e) {
            assertEquals(sql + ": " + e.getMessage(), -code,
                         e.getErrorCode());

            return;
        }

        fail(sql);
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(i == count
                                                      ? "|"
                                                      : " ");
                }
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
