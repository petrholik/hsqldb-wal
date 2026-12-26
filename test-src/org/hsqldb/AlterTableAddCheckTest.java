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
 * ALTER TABLE ... ADD COLUMN with a CHECK constraint checks the rows that are
 * already in the table, like ADD CONSTRAINT does.
 */
@ForSubject(TableWorks.class)
public class AlterTableAddCheckTest extends TestCase {

    private File       dir;
    private Connection c;

    public void testCached() throws Exception {
        checkAdd("CACHED");
    }

    public void testMemory() throws Exception {
        checkAdd("MEMORY");
    }

    public void testTemp() throws Exception {
        execute("CREATE GLOBAL TEMPORARY TABLE T(ID INT PRIMARY KEY)"
                + " ON COMMIT PRESERVE ROWS");
        execute("INSERT INTO T VALUES (1)");
        assertFails("ALTER TABLE T ADD COLUMN N INT DEFAULT -1 CHECK (N > 0)",
                    ErrorCode.X_23513);
        execute("ALTER TABLE T ADD COLUMN N INT DEFAULT 1 CHECK (N > 0)");
        assertEquals("1 1|", query("SELECT * FROM T"));
    }

    private void checkAdd(String type) throws Exception {

        execute("CREATE " + type + " TABLE T(ID INT PRIMARY KEY, A INT)");
        execute("CREATE INDEX T_A ON T(A)");

        // no rows, nothing to check
        execute("ALTER TABLE T ADD COLUMN N INT DEFAULT -1 CHECK (N > 0)");
        execute("ALTER TABLE T DROP COLUMN N");
        execute("INSERT INTO T VALUES (1, 10), (2, 20), (3, 30)");

        assertFails("ALTER TABLE T ADD COLUMN N INT DEFAULT -1 CHECK (N > 0)",
                    ErrorCode.X_23513);
        assertFails("ALTER TABLE T ADD COLUMN N INT DEFAULT -1"
                    + " CONSTRAINT T_N CHECK (N > 0)", ErrorCode.X_23513);

        // of another column of the table, one row is wrong
        assertFails("ALTER TABLE T ADD COLUMN N INT DEFAULT 25"
                    + " CHECK (N > A)", ErrorCode.X_23513);
        assertFails("ALTER TABLE T ADD COLUMN G INT"
                    + " GENERATED ALWAYS AS (A * 2) CHECK (G < 60)",
                    ErrorCode.X_23513);
        assertFails("ALTER TABLE T ADD COLUMN N INT DEFAULT 1 CHECK (N > 0),"
                    + " ADD COLUMN M INT DEFAULT 1 CHECK (M > N)", ErrorCode.X_23513);

        // the table is as it was, and the name of the constraint is free
        assertEquals("1 10|2 20|3 30|", query("SELECT * FROM T ORDER BY ID"));
        assertEquals("1 10|2 20|3 30|",
                     query("SELECT * FROM T WHERE A > 0 ORDER BY A"));
        execute("INSERT INTO T VALUES (4, 40)");

        // NULL satisfies the constraint
        execute("ALTER TABLE T ADD COLUMN M INT CONSTRAINT T_N CHECK (M > 0)");
        execute("ALTER TABLE T ADD COLUMN N INT DEFAULT 41 CHECK (N > A)");
        execute("ALTER TABLE T ADD COLUMN G INT"
                + " GENERATED ALWAYS AS (A * 2) CHECK (G < 90)");
        assertFails("INSERT INTO T(ID, A) VALUES (5, 41)", ErrorCode.X_23513);
        assertFails("UPDATE T SET M = 0 WHERE ID = 1", ErrorCode.X_23513);

        String rows = "1 10 null 41 20|2 20 null 41 40|3 30 null 41 60|"
                      + "4 40 null 41 80|";

        assertEquals(rows, query("SELECT * FROM T ORDER BY ID"));

        // the constraints are kept by the next change of the table
        execute("ALTER TABLE T ADD COLUMN X INT DEFAULT -1");
        assertFails("INSERT INTO T(ID, A) VALUES (5, 41)", ErrorCode.X_23513);
        execute("ALTER TABLE T DROP COLUMN X");
        reopen();
        assertEquals(rows, query("SELECT * FROM T ORDER BY ID"));
        assertFails("INSERT INTO T(ID, A) VALUES (5, 41)", ErrorCode.X_23513);
        assertFails("UPDATE T SET M = 0 WHERE ID = 1", ErrorCode.X_23513);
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
