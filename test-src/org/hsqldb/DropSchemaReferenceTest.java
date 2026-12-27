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
 * The objects used by a dropped schema can be dropped or changed. There are no
 * dependent objects any more.
 */
@ForSubject(SchemaManager.class)
public class DropSchemaReferenceTest extends TestCase {

    private static final String[] OBJECTS = {
        "CREATE DOMAIN d AS VARCHAR(20)", "CREATE TYPE y AS INT",
        "CREATE SEQUENCE sq",
        "CREATE FUNCTION f(a INT) RETURNS INT DETERMINISTIC RETURN a + 1",
        "CREATE TABLE b(id INT PRIMARY KEY, n INT)",
        "CREATE VIEW w AS SELECT id FROM b",
        "CREATE PROCEDURE p(x INT) MODIFIES SQL DATA"
        + " INSERT INTO b VALUES (x, x)"
    };
    private static final String[] DROPS = {
        "DROP PROCEDURE p", "DROP VIEW w", "DROP TABLE b", "DROP FUNCTION f",
        "DROP SEQUENCE sq", "DROP TYPE y", "DROP DOMAIN d"
    };
    private String     dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("hsqldb-dropschema").toString();

        open();
        execute(OBJECTS);
        execute("CREATE SCHEMA s2");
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

    private void checkError(String state, String sql) {
        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + ": " + e, state, e.getSQLState());
        }
    }

    /**
     * The first object is used only by the given objects of the schema.
     */
    private void check(String drop, String... statements) throws Exception {
        execute(statements);
        checkError("42502", drop);
        execute("DROP SCHEMA s2 CASCADE");
        checkError("3F000", "DROP SCHEMA s2");
        execute(DROPS);

        // the same again, dropped after the database is opened
        execute(OBJECTS);
        execute("CREATE SCHEMA s2");
        execute(statements);
        reopen();
        checkError("42502", drop);
        execute("DROP SCHEMA s2 CASCADE");
        execute(DROPS);
        reopen();
        execute(OBJECTS);
    }

    public void testColumnOfDomain() throws Exception {
        check("DROP DOMAIN d", "CREATE TABLE s2.t(v PUBLIC.d, i INT)");
    }

    public void testColumnOfType() throws Exception {
        check("DROP TYPE y", "CREATE TABLE s2.t(v PUBLIC.y)");
    }

    public void testGeneratedColumn() throws Exception {
        check("DROP FUNCTION f",
              "CREATE TABLE s2.t(j INT,"
              + " g INT GENERATED ALWAYS AS (PUBLIC.f(j)))");
    }

    public void testCheckConstraint() throws Exception {
        check("DROP FUNCTION f",
              "CREATE TABLE s2.t(j INT CHECK (PUBLIC.f(j) > 0))");
    }

    public void testForeignKey() throws Exception {
        check("DROP TABLE b",
              "CREATE TABLE s2.t(j INT REFERENCES PUBLIC.b)");
    }

    public void testView() throws Exception {
        check("DROP FUNCTION f",
              "CREATE VIEW s2.v AS SELECT id, PUBLIC.f(id) AS x"
              + " FROM PUBLIC.w");
        execute(DROPS);
        execute(OBJECTS);
        execute("CREATE SCHEMA s2");
        check("DROP VIEW w",
              "CREATE VIEW s2.v AS SELECT id, PUBLIC.f(id) AS x"
              + " FROM PUBLIC.w");
    }

    public void testRoutines() throws Exception {
        check("DROP SEQUENCE sq",
              "CREATE PROCEDURE s2.p() MODIFIES SQL DATA"
              + " INSERT INTO PUBLIC.b VALUES (NEXT VALUE FOR PUBLIC.sq, 1)");
        execute(DROPS);
        execute(OBJECTS);
        execute("CREATE SCHEMA s2");
        check("DROP FUNCTION f",
              "CREATE FUNCTION s2.f(a INT) RETURNS INT DETERMINISTIC"
              + " RETURN PUBLIC.f(a)",
              "CREATE FUNCTION s2.f(a VARCHAR(9)) RETURNS INT DETERMINISTIC"
              + " RETURN PUBLIC.f(1)");
    }

    public void testTrigger() throws Exception {
        check("DROP PROCEDURE p", "CREATE TABLE s2.t(i INT)",
              "CREATE TRIGGER s2.r AFTER INSERT ON s2.t"
              + " REFERENCING NEW AS n FOR EACH ROW CALL PUBLIC.p(n.i)");
    }

    public void testTypeOfOtherType() throws Exception {
        check("DROP FUNCTION f",
              "CREATE DOMAIN s2.d AS INT CHECK (PUBLIC.f(VALUE) > 0)");
    }

    /** Dropped objects of the schema are not dropped a second time. */
    public void testDropCascade() throws Exception {

        String[] statements = {
            "CREATE SCHEMA s2",
            "CREATE TABLE s2.t(i INT, j INT REFERENCES PUBLIC.b,"
            + " CHECK (PUBLIC.f(i) > 0))",
            "CREATE VIEW s2.v AS SELECT PUBLIC.f(id) AS x FROM PUBLIC.w",
            "CREATE PROCEDURE s2.q() MODIFIES SQL DATA"
            + " INSERT INTO PUBLIC.b VALUES (PUBLIC.f(1), 1)"
        };

        execute("DROP SCHEMA s2");
        execute(statements);
        execute("DROP SCHEMA s2 CASCADE", "DROP FUNCTION f CASCADE",
                "DROP TABLE b CASCADE");

        // new objects with the same names are not affected
        execute("CREATE FUNCTION f(a INT) RETURNS INT DETERMINISTIC RETURN a",
                "CREATE TABLE b(id INT PRIMARY KEY, n INT)",
                "CREATE VIEW w AS SELECT id FROM b");
        execute(statements);
        checkError("42502", "DROP FUNCTION f");
        checkError("42502", "DROP TABLE b");
        execute("DROP FUNCTION f CASCADE", "INSERT INTO s2.t(i) VALUES (1)");
        checkError("42501", "SELECT * FROM s2.v");
        reopen();
        assertEquals("1", WaitTestCase.get(s, "SELECT COUNT(*) FROM s2.t"));
    }

    /** ALTER TABLE looks for the dependent objects too. */
    public void testAlterTable() throws Exception {
        execute("DROP PROCEDURE p", "DROP VIEW w",
                "CREATE VIEW s2.v AS SELECT id, n FROM PUBLIC.b");
        checkError("42536", "ALTER TABLE b DROP COLUMN n");
        execute("DROP SCHEMA s2 CASCADE",
                "ALTER TABLE b ALTER COLUMN n RENAME TO m",
                "ALTER TABLE b DROP COLUMN m");
        reopen();
        execute("INSERT INTO b VALUES (1)");
    }

    /** The objects of other schemas are still protected. */
    public void testOtherSchema() throws Exception {
        execute("CREATE SCHEMA s3", "CREATE TABLE s2.t(v PUBLIC.d)",
                "CREATE TABLE s3.t(v PUBLIC.d)",
                "CREATE VIEW s2.v AS SELECT id FROM PUBLIC.w",
                "CREATE VIEW s3.v AS SELECT id FROM PUBLIC.w",
                "DROP SCHEMA s2 CASCADE");
        checkError("42502", "DROP DOMAIN d");
        checkError("42502", "DROP VIEW w");
        reopen();
        checkError("42502", "DROP DOMAIN d");
        checkError("42502", "DROP VIEW w");
        execute("DROP SCHEMA s3 CASCADE");
        execute(DROPS);
    }

    /** The default schema is replaced by an empty one. */
    public void testDefaultSchema() throws Exception {
        execute("CREATE TABLE s2.k(id INT PRIMARY KEY)",
                "CREATE FUNCTION s2.f(a INT) RETURNS INT DETERMINISTIC"
                + " RETURN a",
                "CREATE TABLE t(i INT REFERENCES s2.k, CHECK (s2.f(i) > 0))",
                "CREATE VIEW v AS SELECT id FROM s2.k");
        checkError("42502", "DROP FUNCTION s2.f");
        checkError("42502", "DROP TABLE s2.k");
        execute("DROP SCHEMA PUBLIC CASCADE", "DROP FUNCTION s2.f",
                "DROP TABLE s2.k");
        execute(OBJECTS);
        reopen();
        execute(DROPS);
    }

    /** The schemas of a user are dropped with the user. */
    public void testDropUser() throws Exception {
        execute("CREATE USER u PASSWORD 'u'",
                "CREATE SCHEMA s3 AUTHORIZATION u",
                "GRANT SELECT ON b TO u",
                "CREATE VIEW s3.v AS SELECT id FROM PUBLIC.b");
        checkError("42502", "DROP TABLE b");
        execute("DROP USER u CASCADE");
        execute(DROPS);
    }
}
