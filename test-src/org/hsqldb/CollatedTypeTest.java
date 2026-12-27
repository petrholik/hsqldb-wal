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
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * VARCHAR_IGNORECASE and a collation are also used in a CAST and for the
 * parameters, variables and results of routines, not only for columns.
 */
@ForSubject(Routine.class)
public class CollatedTypeTest extends TestCase {

    private static final String[] TYPES = {
        "VARCHAR_IGNORECASE(20)", "VARCHAR_IGNORECASE",
        "VARCHAR(20) COLLATE \"English 0\"",
        "VARCHAR(20) COLLATE SQL_TEXT_UCC", "CHAR(20) COLLATE \"English 0\"",
        "VARCHAR(20) CHARACTER SET SQL_TEXT COLLATE \"English 0\"",
        "LONGVARCHAR COLLATE \"English 0\"", "VARCHAR(20) COLLATE own"
    };
    private String     dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("hsqldb-type").toString();

        open();
        execute("CREATE COLLATION own FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM \"English 0\"",
                "CREATE TABLE t(id INT, v VARCHAR(20))",
                "INSERT INTO t VALUES (1, 'a'), (2, 'A'), (3, 'b')");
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

    private void checkError(String state, String sql) {
        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + ": " + e, state, e.getSQLState());
        }
    }

    public void testCast() throws Exception {
        for (String type : TYPES) {
            for (String e : new String[] {
                "CAST(v AS " + type + ") = 'A'",
                "'A' = CAST(v AS " + type + ")",
                "CONVERT(v, " + type + ") = 'A'",
                "v = CAST('A' AS " + type + ")",
                "CAST(v AS " + type + ") IN ('A', 'x')",
                "CAST(v AS " + type + ") LIKE 'A%'",
                "(CAST(v AS " + type + "), 1) = ('A', 1)",
                "COALESCE(CAST(v AS " + type + "), 'x') = 'A'",
                "CAST(ARRAY[v] AS " + type + " ARRAY)[1] = 'A'"
            }) {
                if (type.startsWith("CHAR") && e.contains("LIKE")) {
                    continue;
                }

                check("1 2", "SELECT id FROM t WHERE " + e + " ORDER BY id");
            }

            check("2", "SELECT COUNT(DISTINCT CAST(v AS " + type
                       + ")) FROM t");
            check("1 2 3", "SELECT id FROM t ORDER BY CAST(v AS " + type
                           + "), id");

            try (PreparedStatement p = c.prepareStatement(
                    "SELECT COUNT(*) FROM t WHERE v = CAST(? AS " + type
                    + ")")) {
                p.setString(1, "a");

                ResultSet r = p.executeQuery();

                assertTrue(r.next());
                assertEquals(type, 2, r.getInt(1));
            }
        }

        // a cast to another type loses the collation
        s.execute("CREATE TABLE i(v VARCHAR_IGNORECASE(20))");
        s.execute("INSERT INTO i VALUES ('a')");
        check("1", "SELECT COUNT(*) FROM i WHERE v = 'A'");
        check("0", "SELECT COUNT(*) FROM i"
                   + " WHERE CAST(v AS VARCHAR(20)) = 'A'");
        checkError("42581", "VALUES CAST('a' AS INTEGER COLLATE SQL_TEXT)");
        checkError("42501", "VALUES CAST('a' AS VARCHAR(20) COLLATE nosuch)");
        checkError("42501", "VALUES CAST('a' AS VARCHAR(20) COLLATE \"\")");
    }

    /** The definitions are read again from the script. */
    public void testCastInDefinitions() throws Exception {
        for (int j = 0; j < TYPES.length; j++) {
            String type = TYPES[j];

            execute("CREATE TABLE k" + j + "(v VARCHAR(20),"
                    + " g VARCHAR(1) GENERATED ALWAYS AS"
                    + " (CASE WHEN CAST(v AS " + type
                    + ") = 'A' THEN 'y' ELSE 'n' END),"
                    + " h VARCHAR(1) GENERATED ALWAYS AS"
                    + " (CASE WHEN v = CAST('A' AS " + type
                    + ") THEN 'y' ELSE 'n' END),"
                    + " CHECK (CAST(v AS " + type + ") <> 'x'),"
                    + " CHECK (v <> CAST('q' AS " + type + ")))",
                    "CREATE VIEW w" + j + " AS SELECT id, CAST(v AS " + type
                    + ") AS x FROM t");
        }

        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < TYPES.length; j++) {
                String message = TYPES[j] + " " + i + " ";

                s.execute("INSERT INTO k" + j
                          + "(v) VALUES ('a'), ('A'), ('b')");
                assertEquals(message, "y y y y n n",
                             WaitTestCase.get(s, "SELECT g, h FROM k" + j
                                                 + " ORDER BY g DESC"));
                checkError("23513", "INSERT INTO k" + j + "(v) VALUES ('X')");
                checkError("23513", "INSERT INTO k" + j + "(v) VALUES ('Q')");
                assertEquals(message, "1 2",
                             WaitTestCase.get(s, "SELECT id FROM w" + j
                                                 + " WHERE x = 'A'"
                                                 + " ORDER BY id"));
                s.execute("DELETE FROM k" + j);
            }

            checkError("42502", "DROP COLLATION own");
            reopen();
        }
    }

    public void testRoutines() throws Exception {
        for (int j = 0; j < TYPES.length; j++) {
            String type = TYPES[j];
            String test = " IF x = 'A' THEN RETURN 1; ELSE RETURN 0; END IF;";

            execute("CREATE FUNCTION p" + j + "(x " + type
                    + ") RETURNS INT BEGIN ATOMIC" + test + " END",
                    "CREATE FUNCTION d" + j + "(y VARCHAR(20)) RETURNS INT"
                    + " BEGIN ATOMIC DECLARE x " + type + "; SET x = y;"
                    + test + " END",
                    "CREATE FUNCTION r" + j + "(y VARCHAR(20)) RETURNS "
                    + type + " RETURN y",
                    "CREATE FUNCTION a" + j + "(x " + type
                    + " ARRAY) RETURNS INT BEGIN ATOMIC"
                    + test.replace("x =", "x[1] =") + " END",
                    "CREATE FUNCTION t" + j + "() RETURNS TABLE(id INT, x "
                    + type + ") READS SQL DATA"
                    + " RETURN TABLE(SELECT id, v FROM t)",
                    "CREATE PROCEDURE c" + j + "(INOUT x " + type
                    + ") BEGIN ATOMIC IF x = 'A' THEN SET x = 'yes';"
                    + " END IF; END");
        }

        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < TYPES.length; j++) {
                check("1 1 0", "VALUES (p" + j + "('a'), p" + j + "('A'), p"
                               + j + "('b'))");
                check("1 1 0", "VALUES (d" + j + "('a'), d" + j + "('A'), d"
                               + j + "('b'))");
                check("1 0", "VALUES (a" + j + "(ARRAY['a']), a" + j
                             + "(ARRAY['b']))");
                check("1 2", "SELECT id FROM t WHERE r" + j
                             + "(v) = 'A' ORDER BY id");
                check("1 2", "SELECT id FROM TABLE(t" + j
                             + "()) WHERE x = 'A' ORDER BY id");

                try (CallableStatement p = c.prepareCall("{call c" + j
                        + "(?)}")) {
                    p.setString(1, "a");
                    p.registerOutParameter(1, java.sql.Types.VARCHAR);
                    p.execute();
                    assertEquals(TYPES[j], "yes", p.getString(1).trim());
                }
            }

            reopen();
        }
    }

    /** A collation is not dropped while a routine uses it. */
    public void testDrop() throws Exception {

        String   type = "VARCHAR(20) COLLATE public.own";
        String[] list = {
            "CREATE FUNCTION s.f(x " + type + ") RETURNS INT RETURN 1",
            "CREATE FUNCTION s.f(x " + type + " ARRAY) RETURNS INT RETURN 1",
            "CREATE FUNCTION s.f() RETURNS " + type + " RETURN 'a'",
            "CREATE FUNCTION s.f() RETURNS " + type + " ARRAY"
            + " RETURN ARRAY['a']",
            "CREATE FUNCTION s.f() RETURNS TABLE(x " + type
            + ") RETURN TABLE(VALUES ('a'))",
            "CREATE FUNCTION s.f() RETURNS INT BEGIN ATOMIC DECLARE x " + type
            + "; RETURN 1; END",
            "CREATE FUNCTION s.f() RETURNS INT RETURN CASE WHEN CAST('a' AS "
            + type + ") = 'A' THEN 1 ELSE 0 END"
        };

        s.execute("CREATE SCHEMA s");

        for (String sql : list) {
            s.execute(sql);

            for (int i = 0; i < 2; i++) {
                checkError("42502", "DROP COLLATION own");
                reopen();
            }

            s.execute("DROP FUNCTION s.f");
        }

        s.execute("DROP COLLATION own");
        reopen();
        checkError("42501", list[0]);
    }

    public void testSessionVariable() throws Exception {
        for (int j = 0; j < TYPES.length; j++) {
            execute("DECLARE x" + j + " " + TYPES[j] + ";",
                    "SET x" + j + " = 'a'");
            check("yes", "VALUES CASE WHEN x" + j
                         + " = 'A' THEN 'yes' ELSE 'no' END");
        }
    }

    /** SET IGNORECASE is only for the columns of new tables. */
    public void testIgnoreCaseSetting() throws Exception {
        execute("SET IGNORECASE TRUE", "CREATE TABLE i(v VARCHAR(20))",
                "INSERT INTO i VALUES ('a')",
                "CREATE FUNCTION f(x VARCHAR(20)) RETURNS INT"
                + " IF x = 'A' THEN RETURN 1; ELSE RETURN 0; END IF");

        for (int i = 0; i < 2; i++) {
            check("a", "SELECT v FROM i WHERE v = 'A'");
            check("0", "SELECT COUNT(*) FROM i"
                       + " WHERE CAST(v AS VARCHAR(20)) = 'A'");
            check("0 1", "VALUES (f('a'), f('A'))");
            reopen();
        }
    }

    public void testCitext() throws Exception {
        execute("SET DATABASE SQL SYNTAX PGS TRUE",
                "CREATE FUNCTION f(x CITEXT) RETURNS INT BEGIN ATOMIC"
                + " IF x = 'A' THEN RETURN 1; END IF; RETURN 0; END");

        for (int i = 0; i < 2; i++) {
            check("1 2", "SELECT id FROM t WHERE CAST(v AS CITEXT) = 'A'"
                         + " ORDER BY id");
            check("1 0", "VALUES (f('a'), f('b'))");
            reopen();
        }
    }
}
