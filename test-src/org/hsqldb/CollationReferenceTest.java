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
 * A collation or a character set that is used by another object cannot be
 * dropped and the database can be opened again.
 */
@ForSubject(SchemaManager.class)
public class CollationReferenceTest extends TestCase {

    private static final String COLLATION =
        "CREATE COLLATION en FOR INFORMATION_SCHEMA.SQL_TEXT"
        + " FROM \"English 0\"";
    private String     dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("hsqldb-collation").toString();

        open();
        s.execute(COLLATION);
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

    /** The database is opened from the script and from the log. */
    private void reopen() throws SQLException {
        s.execute("SHUTDOWN");
        open();
        s.execute("SHUTDOWN IMMEDIATELY");
        open();
    }

    private void execute(String... statements) throws SQLException {
        for (String sql : statements) {
            s.execute(sql);
        }
    }

    private void checkError(String state, String sql) {
        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + ": " + e, state, e.getSQLState());
        }
    }

    private void check(String expected, String sql) throws SQLException {
        assertEquals(sql, expected, WaitTestCase.get(s, sql));
    }

    /** The collation is used until the statement is executed. */
    private void checkUsed(String drop, String release) throws SQLException {
        checkError("42502", drop);
        reopen();
        checkError("42502", drop);
        s.execute(release);
        s.execute(drop);
        reopen();

        try {
            s.execute(drop);
            fail(drop);
        } catch (SQLException e) {}
    }

    public void testColumn() throws Exception {
        execute("CREATE TABLE t(id INT, v VARCHAR(20) COLLATE en)",
                "INSERT INTO t VALUES (1, 'a'), (2, 'A')");
        checkUsed("DROP COLLATION en", "DROP TABLE t");
    }

    public void testColumnOfCachedTable() throws Exception {
        execute("CREATE CACHED TABLE t(id INT, v VARCHAR(20) COLLATE en,"
                + " PRIMARY KEY (id, v))",
                "INSERT INTO t VALUES (1, 'a'), (2, 'A')");
        check("1 2", "SELECT id FROM t WHERE v = 'a' ORDER BY id");
        checkError("42502", "DROP COLLATION en");
        reopen();
        check("1 2", "SELECT id FROM t WHERE v = 'a' ORDER BY id");
        checkUsed("DROP COLLATION en", "DROP TABLE t CASCADE");
    }

    public void testTwoColumns() throws Exception {
        execute("CREATE TABLE t(id INT, v VARCHAR(20) COLLATE en,"
                + " w CHAR(5) COLLATE en, l CLOB COLLATE en)");
        checkError("42502", "DROP COLLATION en");
        execute("ALTER TABLE t DROP COLUMN v");
        checkError("42502", "DROP COLLATION en");
        execute("ALTER TABLE t ALTER COLUMN w SET DATA TYPE CHAR(5)");
        checkUsed("DROP COLLATION en", "ALTER TABLE t DROP COLUMN l");
        check("0", "SELECT COUNT(*) FROM t");
    }

    public void testChangedColumn() throws Exception {
        execute("CREATE TABLE t(id INT, v VARCHAR(20))",
                "INSERT INTO t VALUES (1, 'a'), (2, 'A')",
                "ALTER TABLE t ADD COLUMN w VARCHAR(20) COLLATE en");
        checkError("42502", "DROP COLLATION en");
        execute("ALTER TABLE t DROP COLUMN w",
                "ALTER TABLE t ALTER COLUMN v"
                + " SET DATA TYPE VARCHAR(20) COLLATE en");
        checkError("42502", "DROP COLLATION en");
        check("2", "SELECT COUNT(*) FROM t WHERE v = 'a'");

        // other changes of the table
        execute("ALTER TABLE t ALTER COLUMN v RENAME TO x",
                "ALTER TABLE t ADD COLUMN y INT BEFORE x",
                "ALTER TABLE t ADD CONSTRAINT c PRIMARY KEY (id)",
                "ALTER TABLE t RENAME TO u");
        checkUsed("DROP COLLATION en",
                  "ALTER TABLE u ALTER COLUMN x SET DATA TYPE VARCHAR(20)");
        check("1", "SELECT COUNT(*) FROM u WHERE x = 'a'");
    }

    public void testArrayColumn() throws Exception {
        execute("CREATE TABLE t(id INT, v VARCHAR(20) COLLATE en ARRAY)");
        checkError("42502", "DROP COLLATION en");
        execute("DROP TABLE t", "DROP COLLATION en");
    }

    public void testTableLike() throws Exception {
        execute("CREATE TABLE t(id INT, v VARCHAR(20) COLLATE en)",
                "CREATE TABLE u(LIKE t)",
                "CREATE TABLE w AS (SELECT v FROM t) WITH DATA",
                "CREATE GLOBAL TEMPORARY TABLE x(v VARCHAR(9) COLLATE en)");

        for (String table : new String[] {
            "t", "u", "w"
        }) {
            checkError("42502", "DROP COLLATION en");
            execute("DROP TABLE " + table);
        }

        checkUsed("DROP COLLATION en", "DROP TABLE x");
    }

    public void testDomainAndType() throws Exception {
        execute("CREATE DOMAIN d AS VARCHAR(20) COLLATE en",
                "CREATE TYPE y AS VARCHAR(20) COLLATE en",
                "CREATE TABLE t(v d, w y)", "INSERT INTO t VALUES ('a', 'A')");
        checkError("42502", "DROP COLLATION en");
        reopen();
        check("1", "SELECT COUNT(*) FROM t WHERE v = 'A'");
        execute("DROP TABLE t", "DROP DOMAIN d");
        checkUsed("DROP COLLATION en", "DROP TYPE y");
    }

    /** The columns keep the collation of the dropped domain. */
    public void testDroppedDomain() throws Exception {
        execute("CREATE DOMAIN d AS VARCHAR(20) COLLATE en",
                "CREATE TABLE t(v d)", "INSERT INTO t VALUES ('a')",
                "DROP DOMAIN d CASCADE");
        check("1", "SELECT COUNT(*) FROM t WHERE v = 'A'");
        checkError("42502", "DROP COLLATION en");
        reopen();
        check("1", "SELECT COUNT(*) FROM t WHERE v = 'A'");
        checkUsed("DROP COLLATION en", "DROP TABLE t");
    }

    public void testCollationOfCollation() throws Exception {

        // the order of the names is not the order of the definitions
        execute("CREATE COLLATION aa FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM en NO PAD",
                "CREATE COLLATION \"bc\" FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM aa",
                "CREATE TABLE t(v VARCHAR(20) COLLATE \"bc\")",
                "INSERT INTO t VALUES ('a')");
        checkError("42502", "DROP COLLATION en");
        checkError("42502", "DROP COLLATION aa");
        reopen();
        check("1", "SELECT COUNT(*) FROM t WHERE v = 'A'");
        execute("DROP TABLE t");
        checkError("42502", "DROP COLLATION aa");
        execute("DROP COLLATION \"bc\"");
        checkUsed("DROP COLLATION en", "DROP COLLATION aa");
    }

    public void testCollationOfOtherSchema() throws Exception {
        execute("CREATE SCHEMA a2", "CREATE SCHEMA z2",
                "CREATE COLLATION a2.en FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM en",
                "CREATE COLLATION z2.en FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM a2.en",
                "CREATE TABLE a2.t(v VARCHAR(20) COLLATE z2.en)",
                "CREATE TABLE z2.t(v VARCHAR(20) COLLATE PUBLIC.en)",
                "INSERT INTO a2.t VALUES ('a')",
                "INSERT INTO z2.t VALUES ('a')");
        reopen();
        check("1", "SELECT COUNT(*) FROM a2.t WHERE v = 'A'");
        check("1", "SELECT COUNT(*) FROM z2.t WHERE v = 'A'");
        checkError("42502", "DROP COLLATION en");
        checkError("42502", "DROP COLLATION a2.en");
        checkError("42502", "DROP COLLATION z2.en");
        execute("DROP TABLE a2.t", "DROP COLLATION z2.en",
                "DROP COLLATION a2.en");
        checkUsed("DROP COLLATION en", "DROP TABLE z2.t");
    }

    public void testDropSchema() throws Exception {
        execute("CREATE SCHEMA s2",
                "CREATE COLLATION s2.en FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM \"English 0\"",
                "CREATE TABLE s2.t(v VARCHAR(20) COLLATE s2.en)",
                "CREATE DOMAIN s2.d AS VARCHAR(20) COLLATE s2.en",
                "CREATE TABLE t(v VARCHAR(20) COLLATE s2.en)",
                "INSERT INTO t VALUES ('a')");
        checkError("2B000", "DROP SCHEMA s2");
        checkError("42502", "DROP SCHEMA s2 CASCADE");

        // nothing was dropped
        check("0", "SELECT COUNT(*) FROM s2.t");
        execute("DROP TABLE t",
                "CREATE DOMAIN d AS VARCHAR(20) COLLATE s2.en");
        checkError("42502", "DROP SCHEMA s2 CASCADE");
        execute("DROP DOMAIN d",
                "CREATE TYPE y AS VARCHAR(20) COLLATE s2.en");
        checkError("42502", "DROP SCHEMA s2 CASCADE");
        execute("DROP TYPE y",
                "CREATE COLLATION e2 FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM s2.en");
        checkError("42502", "DROP SCHEMA s2 CASCADE");
        reopen();
        checkError("42502", "DROP SCHEMA s2 CASCADE");
        execute("DROP COLLATION e2");

        // the objects of the schema can use it
        execute("DROP SCHEMA s2 CASCADE");
        reopen();
        checkError("42501", "SELECT COUNT(*) FROM s2.t");
    }

    /** A schema is also dropped with its tables that use other collations. */
    public void testDropSchemaWithTable() throws Exception {
        execute("CREATE SCHEMA s2",
                "CREATE TABLE s2.t(v VARCHAR(20) COLLATE en)");
        checkUsed("DROP COLLATION en", "DROP SCHEMA s2 CASCADE");
    }

    public void testCharacterSet() throws Exception {
        execute("CREATE CHARACTER SET cs AS GET INFORMATION_SCHEMA.SQL_TEXT",
                "CREATE CHARACTER SET a2 AS GET cs",
                "CREATE COLLATION aa FOR a2 FROM \"English 0\"");
        checkError("42502", "DROP CHARACTER SET a2");
        checkError("42502", "DROP CHARACTER SET cs");
        reopen();
        execute("CREATE TABLE t(v VARCHAR(20) COLLATE aa)", "DROP TABLE t");
        checkError("42502", "DROP CHARACTER SET cs");
        execute("DROP COLLATION aa");
        checkUsed("DROP CHARACTER SET cs", "DROP CHARACTER SET a2");
    }

    public void testCharacterSetOfOtherSchema() throws Exception {
        execute("CREATE SCHEMA s2",
                "CREATE CHARACTER SET s2.cs"
                + " AS GET INFORMATION_SCHEMA.SQL_TEXT",
                "CREATE COLLATION aa FOR s2.cs FROM \"English 0\"");
        checkError("42502", "DROP SCHEMA s2 CASCADE");
        reopen();
        checkUsed("DROP SCHEMA s2 CASCADE", "DROP COLLATION aa");
    }

    /** The collations of the system are not dropped and have no users. */
    public void testSystemCollations() throws Exception {
        execute("DROP COLLATION en",
                "CREATE TABLE t(a VARCHAR(20) COLLATE \"English 0\","
                + " b VARCHAR_IGNORECASE(20), c VARCHAR(20) COLLATE SQL_TEXT)",
                "INSERT INTO t VALUES ('a', 'a', 'a')");
        checkError("3F000",
                   "DROP COLLATION INFORMATION_SCHEMA.\"English 0\"");
        checkError("42501", "DROP COLLATION \"English 0\"");
        execute("DROP COLLATION IF EXISTS en");
        reopen();
        check("1 1 0",
              "SELECT COUNT(CASE WHEN a = 'A' THEN 1 END),"
              + " COUNT(CASE WHEN b = 'A' THEN 1 END),"
              + " COUNT(CASE WHEN c = 'A' THEN 1 END) FROM t");
        checkError("42501", "CREATE COLLATION x FOR"
                            + " INFORMATION_SCHEMA.SQL_TEXT FROM y");
    }
}
