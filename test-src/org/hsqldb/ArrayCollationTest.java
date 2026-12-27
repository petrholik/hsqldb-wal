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
import org.hsqldb.types.ArrayType;

import junit.framework.TestCase;

/**
 * The elements of an array have the collation of the column, also after the
 * database is opened again.
 */
@ForSubject(ArrayType.class)
public class ArrayCollationTest extends TestCase {

    private String     dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("hsqldb-arraycollation").toString();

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

    private void reopen() throws SQLException {
        s.execute("SHUTDOWN");
        open();
    }

    private void execute(String... statements) throws SQLException {
        for (String sql : statements) {
            s.execute(sql);
        }
    }

    private void check(String expected, String sql) throws SQLException {
        assertEquals(sql, expected, WaitTestCase.get(s, sql));
    }

    /**
     * Checks a column whose elements ignore the case or not, before and after
     * the database is opened from the log and from the script.
     */
    private void checkColumn(String type, boolean isIgnored) throws Exception {

        String count = isIgnored
                       ? "2"
                       : "1";
        String index = isIgnored
                       ? "1"
                       : "2";

        execute("DROP TABLE t IF EXISTS",
                "CREATE TABLE t(id INT PRIMARY KEY, a " + type + ")",
                "INSERT INTO t VALUES (1, ARRAY['a', 'b']),"
                + " (2, ARRAY['A', 'B']), (3, ARRAY['c']), (4, NULL)");

        for (int i = 0; i < 4; i++) {
            check(count, "SELECT COUNT(*) FROM t WHERE a = ARRAY['a', 'b']");
            check(count, "SELECT COUNT(*) FROM t WHERE a[1] = 'A'");
            check(isIgnored
                  ? "1 2"
                  : "2", "SELECT id FROM t WHERE a = ARRAY['A', 'B']"
                         + " ORDER BY id");
            check(index,
                  "SELECT POSITION_ARRAY('A' IN ARRAY['a', 'A'] || a)"
                  + " FROM t WHERE id = 1");
            check(isIgnored
                  ? "2"
                  : "3", "SELECT COUNT(DISTINCT a) FROM t");

            if (i == 0) {
                s.execute("SHUTDOWN IMMEDIATELY");
                open();
            } else {
                reopen();
            }
        }
    }

    public void testCollations() throws Exception {
        execute("CREATE COLLATION en FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM \"English 0\"");
        checkColumn("VARCHAR(20) COLLATE \"English 0\" ARRAY", true);
        checkColumn("VARCHAR(20) COLLATE en ARRAY", true);
        checkColumn("VARCHAR(20) COLLATE \"English\" ARRAY", false);
        checkColumn("VARCHAR(20) COLLATE SQL_TEXT_UCC ARRAY[5]", true);
        checkColumn("VARCHAR(20) COLLATE SQL_TEXT ARRAY[5]", false);
        checkColumn("VARCHAR(20) ARRAY", false);
        checkColumn("VARCHAR_IGNORECASE(20) ARRAY", true);
        checkColumn("CHAR(1) COLLATE \"English 0\" ARRAY", true);
    }

    /** The collation of the database is that of all columns. */
    public void testDatabaseCollation() throws Exception {
        execute("SET DATABASE COLLATION \"English 0\"");
        checkColumn("VARCHAR(20) ARRAY", true);
        checkColumn("VARCHAR(20) COLLATE \"English\" ARRAY", false);
        checkColumn("VARCHAR(20) COLLATE SQL_TEXT ARRAY", false);
    }

    public void testNestedArray() throws Exception {
        execute("CREATE TABLE t(a VARCHAR(20) COLLATE \"English 0\""
                + " ARRAY[3] ARRAY[4])",
                "INSERT INTO t VALUES (ARRAY[ARRAY['a'], ARRAY['b']])");

        for (int i = 0; i < 3; i++) {
            check("1", "SELECT COUNT(*) FROM t"
                       + " WHERE a = ARRAY[ARRAY['A'], ARRAY['B']]");
            check("1", "SELECT COUNT(*) FROM t WHERE (a[2])[1] = 'B'");
            check("VARCHAR(20) ARRAY[3] ARRAY[4]",
                  "SELECT DTD_IDENTIFIER FROM INFORMATION_SCHEMA.COLUMNS"
                  + " WHERE TABLE_NAME = 'T'");
            reopen();
        }
    }

    /** The other ways to define a table and the constraints. */
    public void testOtherTables() throws Exception {
        execute("CREATE CACHED TABLE t(id INT DEFAULT 1 NOT NULL,"
                + " a VARCHAR(20) COLLATE \"English 0\" ARRAY[5]"
                + " DEFAULT ARRAY[] NOT NULL)",
                "INSERT INTO t VALUES (1, ARRAY['a'])",
                "CREATE TABLE u AS (SELECT * FROM t) WITH DATA",
                "CREATE TABLE w(LIKE t INCLUDING DEFAULTS)",
                "INSERT INTO w SELECT * FROM t",
                "CREATE TABLE x(a VARCHAR(20) ARRAY)",
                "INSERT INTO x VALUES (ARRAY['a'])",
                "ALTER TABLE x ALTER COLUMN a"
                + " SET DATA TYPE VARCHAR(20) COLLATE \"English 0\" ARRAY",
                "CREATE VIEW v AS SELECT a FROM t",
                "INSERT INTO t(id) VALUES (2)");

        for (int i = 0; i < 3; i++) {
            for (String table : new String[] {
                "t", "u", "w", "x", "v"
            }) {
                check("1", "SELECT COUNT(*) FROM " + table
                           + " WHERE a = ARRAY['A']");
            }

            check("1", "SELECT COUNT(*) FROM t WHERE CARDINALITY(a) = 0");
            reopen();
        }
    }
}
