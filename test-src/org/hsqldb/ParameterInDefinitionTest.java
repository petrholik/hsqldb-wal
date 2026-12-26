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
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import junit.framework.TestCase;

/**
 * A parameter in a stored definition never has a value.
 */
public class ParameterInDefinitionTest extends TestCase {

    // each question mark is refused
    private static final String[] definitions = {
        "CREATE TABLE x(id INT, CHECK (id > ?))",
        "CREATE TABLE x(id INT CONSTRAINT c CHECK (id IN (1, ?)))",
        "CREATE TABLE x(id INT, b INT GENERATED ALWAYS AS (id + ?))",
        "CREATE TABLE x AS (SELECT * FROM t WHERE id > ?) WITH DATA",
        "CREATE TABLE x AS (SELECT * FROM t WHERE id > ?) WITH NO DATA",
        "DECLARE LOCAL TEMPORARY TABLE x AS (SELECT * FROM t WHERE id > ?)"
        + " WITH DATA", "ALTER TABLE t ADD CHECK (id > ?)",
        "ALTER TABLE t ADD CONSTRAINT c CHECK (id > ? OR id < ?)",
        "ALTER TABLE t ADD COLUMN x INT GENERATED ALWAYS AS (id * ?)",
        "ALTER TABLE t ADD COLUMN x INT CHECK (x <> ?)",
        "CREATE DOMAIN x AS INT CHECK (VALUE > ?)",
        "CREATE VIEW x AS SELECT * FROM t WHERE id > ?",
        "CREATE VIEW x AS SELECT id + ? AS c FROM t",
        "CREATE VIEW x AS SELECT * FROM (SELECT * FROM t WHERE id IN"
        + " (SELECT ? FROM t)) AS a",
        "CREATE VIEW x AS VALUES (1, CAST(? AS INT))",
        "CREATE VIEW x AS SELECT * FROM t LIMIT ?",
        "ALTER VIEW v AS SELECT * FROM t WHERE id > ?",
        "CREATE FUNCTION x(i INT) RETURNS INT RETURN i + ?",
        "CREATE FUNCTION x(i INT) RETURNS INT BEGIN ATOMIC DECLARE j INT;"
        + " SET j = ?; RETURN j; END",
        "CREATE FUNCTION x(i INT) RETURNS INT BEGIN ATOMIC IF i > ? THEN"
        + " RETURN 1; END IF; RETURN 2; END",
        "CREATE PROCEDURE x() MODIFIES SQL DATA INSERT INTO t VALUES (?)",
        "CREATE PROCEDURE x() MODIFIES SQL DATA BEGIN ATOMIC"
        + " DELETE FROM t WHERE id = ?; END",
        "CREATE PROCEDURE x() MODIFIES SQL DATA UPDATE t SET id = ?",
        "CREATE PROCEDURE x() MODIFIES SQL DATA BEGIN ATOMIC"
        + " FOR SELECT id FROM t WHERE id > ? DO DELETE FROM t; END FOR; END",
        "CREATE PROCEDURE x(OUT i INT) READS SQL DATA"
        + " SELECT id INTO i FROM t WHERE id = ?",
        "CREATE TRIGGER x AFTER INSERT ON t REFERENCING NEW ROW AS n"
        + " FOR EACH ROW WHEN (n.id > ?) DELETE FROM u",
        "CREATE TRIGGER x AFTER INSERT ON t REFERENCING NEW ROW AS n"
        + " FOR EACH ROW DELETE FROM u WHERE id = ?",
        "CREATE TRIGGER x BEFORE INSERT ON t REFERENCING NEW ROW AS n"
        + " FOR EACH ROW SET n.id = ?",
        "CREATE SCHEMA x AUTHORIZATION dba CREATE VIEW x AS"
        + " SELECT 1 FROM (VALUES (1)) AS a(b) WHERE b = ?",
        "GRANT SELECT FILTER (WHERE id > ?) ON t TO r",
        "GRANT SELECT, DELETE FILTER (WHERE id > 1 AND id < ?) ON t TO r",
        "GRANT ALL ON t FILTER (WHERE id > ?) TO r", "SET TIME ZONE ?"
    };

    // a string or a name is not a parameter
    private static final String[] others = {
        "CREATE VIEW x AS SELECT '?' AS c, \"?\" FROM w",
        "CREATE FUNCTION x(i INT) RETURNS VARCHAR(5) RETURN '?' || i",
        "ALTER TABLE w ADD CHECK (\"?\" <> 3)",
        "GRANT SELECT FILTER (WHERE \"?\" > 1) ON w TO r"
    };

    protected void setUp() throws SQLException {

        try (Connection c = connect("mem:parameterdef");
                Statement s = c.createStatement()) {
            create(s);
        }
    }

    protected void tearDown() throws SQLException {

        try (Connection c = connect("mem:parameterdef");
                Statement s = c.createStatement()) {
            s.execute("SHUTDOWN");
        }
    }

    private static Connection connect(String path) throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:" + path, "SA", "");
    }

    private static void create(Statement s) throws SQLException {
        s.execute("CREATE TABLE t(id INT)");
        s.execute("CREATE TABLE u(id INT)");
        s.execute("CREATE TABLE w(\"?\" INT)");
        s.execute("CREATE VIEW v AS SELECT * FROM t");
        s.execute("CREATE ROLE r");
    }

    public void testRefused() throws SQLException {

        try (Connection c = connect("mem:parameterdef");
                Statement s = c.createStatement()) {
            String before = script(s);

            for (String definition : definitions) {

                // also with a name and with the number of the parameter
                for (String parameter : new String[]{ "?", ":p", ":0" }) {
                    String sql = definition.replace("?", parameter);

                    try {
                        s.execute(sql);
                        fail(sql);
                    } catch (SQLException e) {
                        assertEquals(sql + ' ' + e, "42575", e.getSQLState());
                    }

                    // the parts of a schema are only compiled when executed
                    if (sql.startsWith("CREATE SCHEMA")) {
                        continue;
                    }

                    try (PreparedStatement ps = c.prepareStatement(sql)) {
                        ps.setInt(1, 1);
                        fail(sql);
                    } catch (SQLException e) {
                        assertEquals(sql + ' ' + e, "42575", e.getSQLState());
                    }
                }

                assertEquals(definition, before, script(s));
            }

            // the parser is not changed
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO t VALUES (?)")) {
                ps.setInt(1, 7);
                assertEquals(1, ps.executeUpdate());
            }

            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id + ? FROM t WHERE id = :x")) {
                ps.setInt(1, 1);
                ps.setInt(2, 7);

                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(8, rs.getInt(1));
                }
            }
        }
    }

    public void testAccepted() throws SQLException {

        for (String sql : others) {
            try (Connection c = connect("mem:parameterdef");
                    Statement s = c.createStatement()) {
                s.execute(sql);
            }

            tearDown();
            setUp();

            try (Connection c = connect("mem:parameterdef");
                    PreparedStatement ps = c.prepareStatement(sql)) {
                assertEquals(sql, 0,
                             ps.getParameterMetaData().getParameterCount());
                ps.execute();
            }

            tearDown();
            setUp();
        }
    }

    /** the condition of a FILTER is a boolean, as in WHERE */
    public void testFilterType() throws SQLException {

        try (Connection c = connect("mem:parameterdef");
                Statement s = c.createStatement()) {
            s.execute("CREATE TABLE b(id INT, f BOOLEAN)");

            String[][] tests = {
                { "id", "42568" }, { "id + 1", "42568" }, { "NULL", "42568" },
                { "'true'", "42568" },
                { "x > 1", "42501" }, { "id > DATE '2020-01-01'", "42562" },
                { "f", null }, { "NOT f", null }, { "f IS NULL", null },
                { "TRUE", null }, { "id > 1", null },
                { "EXISTS (SELECT * FROM t)", null },
                { "id IN (SELECT id FROM t)", null },
                { "COALESCE(f, id > 1)", null },
                { "CURRENT_USER = 'SA'", null }
            };

            for (String[] test : tests) {
                String state = null;

                try {
                    s.execute("GRANT SELECT FILTER (WHERE " + test[0]
                              + ") ON b TO r");
                } catch (SQLException e) {
                    state = e.getSQLState();
                }

                assertEquals(test[0], test[1], state);

                try {
                    s.executeQuery("SELECT * FROM b WHERE " + test[0]).close();

                    state = null;
                } catch (SQLException e) {
                    state = e.getSQLState();
                }

                assertEquals(test[0], test[1], state);
            }
        }
    }

    /** a database with a definition of an older version can be opened */
    public void testOldDefinitions() throws Exception {

        File   dir  = Files.createTempDirectory("parameterdef").toFile();
        String path = "file:" + dir + "/db";

        try {
            try (Connection c = connect(path);
                    Statement s = c.createStatement()) {
                create(s);
                s.execute("SHUTDOWN");
            }

            Path         script = new File(dir, "db.script").toPath();
            List<String> lines  = new ArrayList<>(Files.readAllLines(script,
                StandardCharsets.ISO_8859_1));
            int          i      = 0;

            while (!lines.get(i).startsWith("CREATE VIEW PUBLIC.V ")) {
                i++;
            }

            lines.addAll(i + 1, Arrays.asList(
                            "CREATE MEMORY TABLE PUBLIC.TC(ID INTEGER,"
                            + "CHECK(PUBLIC.TC.ID>(?)))",
                            "CREATE MEMORY TABLE PUBLIC.TG(ID INTEGER,G INTEGER"
                            + " GENERATED ALWAYS AS(PUBLIC.TG.ID+(?)))",
                            "CREATE VIEW PUBLIC.X (ID) AS SELECT ID FROM"
                            + " PUBLIC.T WHERE ID>: 0",
                            "CREATE FUNCTION PUBLIC.F(IN I INTEGER) RETURNS"
                            + " INTEGER SPECIFIC F_10099 LANGUAGE SQL NOT"
                            + " DETERMINISTIC CONTAINS SQL CALLED ON NULL INPUT"
                            + " RETURN I+: 0",
                            "CREATE TRIGGER PUBLIC.TR AFTER INSERT ON PUBLIC.T"
                            + " REFERENCING NEW ROW AS N FOR EACH ROW WHEN"
                            + " (n.id > :0 ) DELETE FROM PUBLIC.T WHERE"
                            + " ID=: 0"));
            Files.write(script, lines, StandardCharsets.ISO_8859_1);

            for (i = 0; i < 2; i++) {
                try (Connection c = connect(path);
                        Statement s = c.createStatement()) {
                    if (i == 1) {
                        s.execute("DROP VIEW x");
                        s.execute("DROP FUNCTION f");
                        s.execute("DROP TRIGGER tr");
                        s.execute("DROP TABLE tc");
                        s.execute("DROP TABLE tg");
                        s.execute("INSERT INTO t VALUES (1)");
                    }

                    s.execute("SHUTDOWN SCRIPT");
                }
            }
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }

    private static String script(Statement s) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("SCRIPT")) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append('\n');
            }
        }

        return sb.toString();
    }
}
