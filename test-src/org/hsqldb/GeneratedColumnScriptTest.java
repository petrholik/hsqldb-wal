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

import junit.framework.TestCase;

/**
 * A generated column goes into the .script as it was written, so the
 * database opens again after a checkpoint. An IN predicate was written as
 * the row comparison (C)=(('A'),('B')), and the next open failed with
 * "row column count mismatch".
 */
@ForSubject(ParserTable.class)
public class GeneratedColumnScriptTest extends TestCase {

    private File   dir;
    private String url;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-generated-column").toFile();
        url = "jdbc:hsqldb:file:"
              + new File(dir, "test").getPath().replace('\\', '/');
    }

    protected void tearDown() throws Exception {

        try (Connection c = connect()) {
            execute(c, "SHUTDOWN");
        } catch (SQLException e) {}

        deleteRecursively(dir);
    }

    public void testInPredicateOpensAgainAfterCheckpoint() throws Exception {

        try (Connection c = connect()) {
            execute(c, "CREATE CACHED TABLE T (ID INT PRIMARY KEY,"
                       + " K VARCHAR(10), N VARCHAR(20),"
                       + " S VARCHAR(20) GENERATED ALWAYS AS (CASE WHEN"
                       + " K IN ('A', 'B') AND N LIKE '%-%' THEN N END),"
                       + " O BOOLEAN GENERATED ALWAYS AS"
                       + " (K NOT IN ('A', 'B')))");
            execute(c, "INSERT INTO T (ID, K, N) VALUES (1, 'A', '01-1'),"
                       + " (2, 'C', '01-2'), (3, 'B', '12')");
            execute(c, "CHECKPOINT");
            execute(c, "SHUTDOWN");
        }

        try (Connection c = connect();
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "SELECT S, O FROM T ORDER BY ID")) {
            assertTrue(rs.next());
            assertEquals("01-1", rs.getString(1));
            assertFalse(rs.getBoolean(2));
            assertTrue(rs.next());
            assertNull(rs.getString(1));
            assertTrue(rs.getBoolean(2));
            assertTrue(rs.next());
            assertNull(rs.getString(1));
            assertFalse(rs.getBoolean(2));
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, "SA", "");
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
}
