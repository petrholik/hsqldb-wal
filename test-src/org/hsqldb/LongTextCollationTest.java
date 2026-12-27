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
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * A column of a type for long texts can have a collation like other character
 * columns.
 */
@ForSubject(ParserDQL.class)
public class LongTextCollationTest extends TestCase {

    private String     dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("hsqldb-longtext").toString();

        open();
    }

    protected void tearDown() throws Exception {

        try {
            s.execute("SHUTDOWN");
        } catch (SQLException e) {}

        FileUtil.deleteOrRenameDatabaseFiles(dir + "/db");
        new File(dir).delete();
    }

    private void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir + "/db",
                                        "SA", "");
        s = c.createStatement();
    }

    private void execute(String... statements) throws SQLException {
        for (String sql : statements) {
            s.execute(sql);
        }
    }

    private void check(String expected, String sql) throws SQLException {
        assertEquals(sql, expected, WaitTestCase.get(s, sql));
    }

    private void checkColumn(String expected, String type) throws Exception {
        execute("DROP TABLE t IF EXISTS",
                "CREATE TABLE t(id INT, v " + type + " DEFAULT 'x' NOT NULL)",
                "INSERT INTO t VALUES (1, 'a'), (2, 'A'), (3, 'b')",
                "INSERT INTO t(id) VALUES (4)");

        for (int i = 0; i < 3; i++) {
            check(expected, "SELECT id FROM t WHERE v = 'A' ORDER BY id");
            check("4", "SELECT id FROM t WHERE v = 'x'");
            s.execute("SHUTDOWN");
            open();
        }
    }

    public void testLongVarchar() throws Exception {
        checkColumn("2", "LONGVARCHAR");
        checkColumn("1 2", "LONGVARCHAR COLLATE \"English 0\"");
        checkColumn("1 2", "LONGVARCHAR(1000) COLLATE \"English 0\"");
        checkColumn("1 2", "LONGVARCHAR COLLATE SQL_TEXT_UCC");
        checkColumn("2", "LONGVARCHAR COLLATE \"English\"");
        checkColumn("1 2",
                    "LONGVARCHAR CHARACTER SET SQL_TEXT"
                    + " COLLATE \"English 0\"");
        execute("CREATE TABLE u(v LONGVARCHAR COLLATE \"English 0\" ARRAY)",
                "CREATE DOMAIN d AS LONGVARCHAR COLLATE \"English 0\"",
                "CREATE TABLE w(v d)", "INSERT INTO w VALUES ('a')");
        check("1", "SELECT COUNT(*) FROM w WHERE v = 'A'");

        // like VARCHAR
        try {
            s.execute("CREATE TABLE x(v LONGVARBINARY COLLATE SQL_TEXT)");
            fail();
        } catch (SQLException e) {
            assertEquals("42581", e.getSQLState());
        }
    }

    public void testClob() throws Exception {
        execute("SET DATABASE SQL LONGVAR IS LOB TRUE");
        checkColumn("2", "LONGVARCHAR");
        checkColumn("1 2", "LONGVARCHAR COLLATE \"English 0\"");
        checkColumn("1 2", "CLOB COLLATE \"English 0\"");
    }

    public void testOtherSyntax() throws Exception {
        execute("SET DATABASE SQL SYNTAX PGS TRUE");
        checkColumn("2", "TEXT");
        checkColumn("1 2", "TEXT COLLATE \"English 0\"");
        execute("SET DATABASE SQL SYNTAX PGS FALSE",
                "SET DATABASE SQL SYNTAX MYS TRUE");
        checkColumn("1 2", "TEXT COLLATE \"English 0\"");
        checkColumn("1 2", "LONGTEXT COLLATE \"English 0\"");
        execute("SET DATABASE SQL SYNTAX MYS FALSE",
                "SET DATABASE SQL SYNTAX MSS TRUE");
        checkColumn("1 2", "NTEXT COLLATE \"English 0\"");
    }
}
