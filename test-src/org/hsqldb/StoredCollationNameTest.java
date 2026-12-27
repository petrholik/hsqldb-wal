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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Views, routines and triggers that use a collation of the user can be used in
 * any schema and after the database is opened again.
 */
@ForSubject(ParserDQL.class)
public class StoredCollationNameTest extends TestCase {

    private String     dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("hsqldb-collation").toString();

        open();
        execute("CREATE SCHEMA s1", "CREATE SCHEMA s2",
                "CREATE COLLATION c1 FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM \"English 0\"",
                "CREATE COLLATION s1.\"c 2\" FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM \"English 0\"",
                "CREATE TABLE t(id INT, v VARCHAR(20))",
                "INSERT INTO t VALUES (1, 'b'), (2, 'B'), (3, 'a')");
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

    private void checkRefused(String sql) {
        checkError("42502", sql);
    }

    private void checkError(String state, String sql) {
        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + ": " + e, state, e.getSQLState());
        }
    }

    private void createViews() throws SQLException {
        execute("CREATE VIEW v1 AS SELECT v, id FROM t"
                + " ORDER BY v COLLATE c1, id",
                "CREATE VIEW s2.v2 AS SELECT MIN(v) AS x, COUNT(*) AS n"
                + " FROM t GROUP BY v COLLATE c1",
                "SET SCHEMA s1",
                "CREATE VIEW v3 AS SELECT id FROM public.t"
                + " ORDER BY v COLLATE \"c 2\", id",
                "CREATE VIEW s2.v4 AS SELECT q.id FROM (SELECT id"
                + " FROM public.t ORDER BY v COLLATE \"c 2\", id LIMIT 1)"
                + " AS q",
                "SET SCHEMA public");
    }

    private void checkViews() throws SQLException {
        check("a b B", "SELECT v FROM public.v1");
        check("1 2", "SELECT n FROM s2.v2 ORDER BY n");
        check("3 1 2", "SELECT id FROM s1.v3");
        check("3", "SELECT id FROM s2.v4");
    }

    public void testViews() throws Exception {
        createViews();

        for (int i = 0; i < 3; i++) {
            for (String schema : new String[]{ "s1", "s2", "public" }) {
                s.execute("SET SCHEMA " + schema);
                checkViews();
            }

            // the views are made again
            execute("ALTER TABLE t ADD COLUMN x INT",
                    "ALTER TABLE t DROP COLUMN x");
            checkViews();
            s.execute("SHUTDOWN");
            open();
        }
    }

    /** The collations are dropped only when nothing uses them. */
    public void testDrop() throws Exception {
        createViews();

        for (int i = 0; i < 2; i++) {
            checkRefused("DROP COLLATION c1");
            checkRefused("DROP COLLATION s1.\"c 2\"");
            checkViews();
            s.execute("SHUTDOWN");
            open();
        }

        execute("DROP VIEW v1", "DROP VIEW s2.v2", "DROP COLLATION c1");

        // the views of the other schemas are dropped too
        checkError("2B000", "DROP SCHEMA s1 RESTRICT");
        execute("DROP SCHEMA s1 CASCADE", "SHUTDOWN");
        open();
        checkError("42501", "SELECT id FROM s2.v4");
        check("1 2 3", "SELECT id FROM t ORDER BY id");
    }

    public void testRoutines() throws Exception {

        String body =
            " BEGIN ATOMIC DECLARE x INT;"
            + " SET x = SELECT MIN(id) FROM (SELECT id FROM t"
            + " ORDER BY v COLLATE c1, id LIMIT 1) AS q;";

        execute("CREATE FUNCTION f() RETURNS INT READS SQL DATA" + body
                + " RETURN x; END",
                "CREATE PROCEDURE p(OUT r INT) READS SQL DATA" + body
                + " SET r = x; END",
                "CREATE TABLE o(id INT)",
                "CREATE TRIGGER r AFTER INSERT ON t FOR EACH ROW" + body
                + " INSERT INTO o VALUES (x); END");

        for (int i = 0; i < 3; i++) {
            check("3", "VALUES f()");
            s.execute("SET SCHEMA s1");
            check("3", "VALUES public.f()");

            try (CallableStatement call =
                    c.prepareCall("{call public.p(?)}")) {
                call.registerOutParameter(1, Types.INTEGER);
                call.execute();
                assertEquals(3, call.getInt(1));
            }

            s.execute("INSERT INTO public.t VALUES (10, 'z')");
            check("3", "SELECT id FROM public.o");
            s.execute("DELETE FROM public.o");
            checkRefused("DROP COLLATION public.c1");
            s.execute("SHUTDOWN");
            open();
        }
    }

    /**
     * An older version did not store the schema of the collation and could not
     * open the database again.
     */
    public void testOlderVersion() throws Exception {
        createViews();
        s.execute("SHUTDOWN");

        File   file   = new File(dir, "db.script");
        String script = new String(Files.readAllBytes(file.toPath()),
                                   StandardCharsets.ISO_8859_1);
        String old = script.replace("COLLATE PUBLIC.C1", "COLLATE C1")
                           .replace("COLLATE S1.\"c 2\"", "COLLATE \"c 2\"");

        Files.write(file.toPath(), old.getBytes(StandardCharsets.ISO_8859_1));
        open();

        for (int i = 0; i < 2; i++) {
            checkViews();
            s.execute("SET SCHEMA s1");
            checkViews();
            checkRefused("DROP COLLATION public.c1");
            s.execute("SHUTDOWN");
            open();
        }
    }

    /** A collation of another schema with the same name is another one. */
    public void testSameName() throws Exception {
        execute("CREATE COLLATION s2.c1 FOR INFORMATION_SCHEMA.SQL_TEXT"
                + " FROM SQL_TEXT",
                "CREATE VIEW v1 AS SELECT id FROM t ORDER BY v COLLATE c1, id",
                "CREATE VIEW v2 AS SELECT id FROM t"
                + " ORDER BY v COLLATE s2.c1, id",
                "SET SCHEMA s2",
                "CREATE VIEW v3 AS SELECT id FROM public.t"
                + " ORDER BY v COLLATE c1, id");

        for (int i = 0; i < 3; i++) {
            check("3 1 2", "SELECT id FROM public.v1");
            check("2 3 1", "SELECT id FROM public.v2");
            check("2 3 1", "SELECT id FROM s2.v3");
            checkRefused("DROP COLLATION s2.c1");
            s.execute("SHUTDOWN");
            open();
        }

        execute("DROP VIEW v2", "DROP VIEW s2.v3", "DROP COLLATION s2.c1");
        checkRefused("DROP COLLATION c1");
        check("3 1 2", "SELECT id FROM v1");
    }

    /** The collations of the system have no schema in the definitions. */
    public void testSystemCollation() throws Exception {
        execute("CREATE VIEW s2.v1 AS SELECT id FROM t"
                + " ORDER BY v COLLATE \"English 0\", id",
                "CREATE VIEW s2.v2 AS SELECT id FROM t"
                + " ORDER BY v COLLATE INFORMATION_SCHEMA.\"English 0\", id",
                "CREATE VIEW s2.v3 AS SELECT id FROM t"
                + " ORDER BY v COLLATE SQL_TEXT, id");

        for (int i = 0; i < 2; i++) {
            check("3 1 2", "SELECT id FROM s2.v1");
            check("3 1 2", "SELECT id FROM s2.v2");
            check("2 3 1", "SELECT id FROM s2.v3");
            s.execute("SHUTDOWN");
            open();
        }
    }
}
