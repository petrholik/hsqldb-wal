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

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * A length with a letter, such as CLOB(1K), is kept in the stored statement of
 * a view, a routine or a trigger. It was stored as CLOB(), so a view was
 * refused and a database with such a routine could not be opened again.
 */
@ForSubject(Token.class)
public class StoredLengthTest extends TestCase {

    private static final String[] types = {
        "CLOB(1K)", "CLOB(2M)", "CLOB(1G)", "BLOB(1K)", "BLOB(3m)",
        "BLOB(1G)", "VARCHAR(1K)", "VARCHAR(2k)", "VARCHAR(1M)",
        "VARBINARY(1K)", "VARBINARY(1M)", "CHARACTER LARGE OBJECT(1K)",
        "BINARY LARGE OBJECT(1K)", "CHAR VARYING(1K)", "CLOB(1K CHARACTERS)",
        "VARCHAR( 1K )", "CLOB(1000)", "VARCHAR(10)", "CLOB", "BLOB"
    };
    private String     dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("hsqldb-length").toString();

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

    private interface Check {
        void run(String message) throws SQLException;
    }

    /** checks the database now, after a crash and after each SHUTDOWN */
    private void check(Check check) throws SQLException {

        check.run("new");

        for (String end : new String[] {
            "SHUTDOWN IMMEDIATELY", "SHUTDOWN", "SHUTDOWN SCRIPT",
            "SHUTDOWN COMPACT"
        }) {
            s.execute(end);
            open();
            check.run(end);
        }
    }

    private String get(String sql) throws SQLException {

        try (ResultSet r = s.executeQuery(sql)) {
            StringBuilder b = new StringBuilder();

            while (r.next()) {
                b.append(r.getString(1)).append(' ');
            }

            return b.toString().trim();
        }
    }

    private static boolean isBinary(String type) {
        return type.startsWith("B") || type.startsWith("VARB");
    }

    private static String literal(String type) {
        return isBinary(type) ? "X'0102'" : "'ab'";
    }

    /** a value that getString() can read, also of a BLOB */
    private static String readable(String type, String value) {
        return "CAST(" + value + " AS " + (isBinary(type) ? "VARBINARY(10)"
                                                          : "VARCHAR(10)")
               + ")";
    }

    private static String text(String type) {
        return isBinary(type) ? "0102" : "ab";
    }

    public void testVariablesOfProcedures() throws Exception {

        s.execute("CREATE TABLE r(id INT PRIMARY KEY, v VARCHAR(100))");

        for (int i = 0; i < types.length; i++) {
            s.execute("CREATE PROCEDURE p" + i + "() MODIFIES SQL DATA"
                      + " BEGIN ATOMIC DECLARE z " + types[i] + "; DECLARE y "
                      + types[i] + " DEFAULT " + literal(types[i])
                      + "; SET z = y; INSERT INTO r VALUES (" + i
                      + ", CAST(OCTET_LENGTH(z) AS VARCHAR(10))); END");
        }

        check(message -> {
            s.execute("DELETE FROM r");

            for (int i = 0; i < types.length; i++) {
                s.execute("CALL p" + i + "()");
                assertEquals(message + " " + types[i], 1,
                             Integer.parseInt(get("SELECT COUNT(*) FROM r"
                                 + " WHERE v IS NOT NULL AND id = " + i)));
            }
        });
    }

    public void testCastInFunctions() throws Exception {

        for (int i = 0; i < types.length; i++) {
            s.execute("CREATE FUNCTION f" + i + "(a " + types[i]
                      + ") RETURNS " + types[i] + " RETURN CAST(a AS "
                      + types[i] + ")");
        }

        check(message -> {
            for (int i = 0; i < types.length; i++) {
                assertEquals(message + " " + types[i], text(types[i]),
                             get("VALUES " + readable(types[i], "f" + i + "("
                                 + literal(types[i]) + ")")));
            }
        });
    }

    public void testViews() throws Exception {

        s.execute("CREATE TABLE t(v VARCHAR(10), b VARBINARY(10))");
        s.execute("INSERT INTO t VALUES ('ab', X'0102')");

        for (int i = 0; i < types.length; i++) {
            s.execute("CREATE VIEW w" + i + " AS SELECT CAST("
                      + (isBinary(types[i]) ? "b" : "v") + " AS " + types[i]
                      + ") AS x FROM t");
        }

        check(message -> {
            for (int i = 0; i < types.length; i++) {
                assertEquals(message + " " + types[i], text(types[i]),
                             get("SELECT " + readable(types[i], "x")
                                 + " FROM w" + i));
            }

            String length = "SELECT CHARACTER_MAXIMUM_LENGTH FROM"
                            + " INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME"
                            + " = 'W";

            assertEquals(message, "1024", get(length + "0'"));
            assertEquals(message, "2097152", get(length + "1'"));
            assertEquals(message, "1073741824", get(length + "2'"));
            assertEquals(message, "3145728", get(length + "4'"));
            assertEquals(message, "2048", get(length + "7'"));
        });
    }

    public void testTriggers() throws Exception {

        s.execute("CREATE TABLE t(id INT, v VARCHAR(2K), c CLOB(1K))");
        s.execute("CREATE TABLE l(v VARCHAR(2K))");
        s.execute("CREATE TRIGGER tb BEFORE INSERT ON t REFERENCING NEW AS n"
                  + " FOR EACH ROW WHEN (CAST(n.v AS VARCHAR(1K)) <> 'no')"
                  + " SET n.v = CAST(n.v || 'x' AS VARCHAR(1K))");
        s.execute("CREATE TRIGGER ta AFTER INSERT ON t REFERENCING NEW AS n"
                  + " FOR EACH ROW BEGIN ATOMIC DECLARE z CLOB(1K);"
                  + " SET z = n.v || 'y';"
                  + " INSERT INTO l VALUES (CAST(z AS VARCHAR(1K))); END");

        check(message -> {
            s.execute("DELETE FROM l");
            s.execute("DELETE FROM t");
            s.execute("INSERT INTO t VALUES (1, 'a', 'c'), (2, 'no', 'c')");
            assertEquals(message, "ax no", get("SELECT v FROM t ORDER BY id"));
            assertEquals(message, "axy noy",
                         get("SELECT v FROM l ORDER BY v"));
        });
    }

    /** these are stored from the parsed types and always worked */
    public void testTablesDomainsAndExpressions() throws Exception {

        s.execute("CREATE TYPE ty AS VARCHAR(1K)");
        s.execute("CREATE DOMAIN dm AS VARCHAR(1K)"
                  + " CHECK (CAST(VALUE AS VARCHAR(1K)) <> 'x')");
        s.execute("CREATE TABLE t(a CLOB(1K), b VARCHAR(2K), d dm, y ty,"
                  + " g VARCHAR(1K) GENERATED ALWAYS AS"
                  + " (CAST(b AS VARCHAR(1K))),"
                  + " CHECK (CAST(b AS VARCHAR(1K)) <> 'x'))");

        check(message -> {
            s.execute("DELETE FROM t");
            s.execute("INSERT INTO t(a, b, d) VALUES ('a', 'b', 'd')");
            assertEquals(message, "b", get("SELECT g FROM t"));
            assertEquals(message, "1024 2048 1024 1024 1024",
                         get("SELECT CHARACTER_MAXIMUM_LENGTH FROM"
                             + " INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME"
                             + " = 'T' ORDER BY ORDINAL_POSITION"));

            for (String values : new String[]{ "'x', 'd'", "'b', 'x'" }) {
                try {
                    s.execute("INSERT INTO t(b, d) VALUES (" + values + ")");
                    fail(message + " " + values);
                } catch (SQLException e) {
                    assertEquals(message, "23513", e.getSQLState());
                }
            }
        });
    }

    /** the length is written as it was, with the letter */
    public void testTextOfTheDefinition() throws Exception {

        s.execute("CREATE PROCEDURE p() READS SQL DATA BEGIN ATOMIC"
                  + " DECLARE z CLOB(1K); DECLARE y BLOB(3m); SET z = 'a';"
                  + " END");
        check(message -> {
            String sql = get("SELECT ROUTINE_DEFINITION FROM"
                             + " INFORMATION_SCHEMA.ROUTINES WHERE"
                             + " ROUTINE_NAME = 'P'");

            assertTrue(message + " " + sql, sql.contains("Z CLOB(1K);"));
            assertTrue(message + " " + sql, sql.toUpperCase().contains(
                "Y BLOB(3M);"));
        });
    }

    /** a statement that is compiled again after a change of its table */
    public void testCompiledAgain() throws Exception {

        s.execute("CREATE TABLE t(id INT, v VARCHAR(10))");
        s.execute("INSERT INTO t VALUES (1, 'ab')");
        s.execute("CREATE VIEW w AS SELECT CAST(v AS CLOB(1K)) AS x FROM t");
        s.execute("CREATE FUNCTION f() RETURNS VARCHAR(1K) READS SQL DATA"
                  + " RETURN (SELECT CAST(v AS VARCHAR(1K)) FROM t)");
        s.execute("ALTER TABLE t ADD COLUMN k INT BEFORE v");
        s.execute("ALTER TABLE t ALTER COLUMN v SET DATA TYPE VARCHAR(20)");
        check(message -> {
            assertEquals(message, "ab", get("SELECT x FROM w"));
            assertEquals(message, "ab", get("VALUES f()"));
        });
    }

    /** letters where they are not allowed are still refused */
    public void testRefused() throws Exception {

        for (String type : new String[] {
            "CHAR(1K)", "DECIMAL(1K)", "VARCHAR(1T)", "CLOB(1P)", "CLOB(K)",
            "CLOB(1 K)", "CLOB(0K)", "CLOB(1.5K)", "CLOB(1X)"
        }) {
            try {
                s.execute("CREATE PROCEDURE p() READS SQL DATA BEGIN ATOMIC"
                          + " DECLARE z " + type + "; SET z = NULL; END");
                fail(type);
            } catch (SQLException e) {
                assertTrue(type + " " + e.getSQLState(),
                           e.getSQLState().startsWith("42"));
            }
        }
    }
}
