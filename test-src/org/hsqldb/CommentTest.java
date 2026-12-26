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

import junit.framework.TestCase;

/**
 * The comments on objects are kept when the database is opened again.
 */
public class CommentTest extends TestCase {

    private File       dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("comment").toFile();

        open();
    }

    protected void tearDown() throws Exception {

        try {
            s.execute("SHUTDOWN IMMEDIATELY");
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }

    private void open() throws SQLException {

        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir + "/db",
                                        "SA", "");
        s = c.createStatement();
    }

    private void reopen(String shutdown) throws SQLException {
        s.execute(shutdown);
        open();
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                sb.append(sb.length() == 0
                          ? ""
                          : " ");

                for (int i = 1; i <= count; i++) {
                    sb.append(i == 1
                              ? ""
                              : "/").append(rs.getString(i));
                }
            }
        }

        return sb.toString();
    }

    /** returns "" or the state of the error */
    private String execute(String sql) {

        try {
            s.execute(sql);

            return "";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private static final String[] shutdowns = { "SHUTDOWN", "SHUTDOWN SCRIPT",
            "SHUTDOWN COMPACT", "SHUTDOWN IMMEDIATELY" };

    private String comments() throws SQLException {
        return query("SELECT object_schema, object_name, object_type,"
                     + " column_name, comment FROM"
                     + " information_schema.system_comments ORDER BY 1, 2, 3,"
                     + " 4");
    }

    public void testReopen() throws SQLException {

        String[] objects = {
            "TABLE t", "TABLE c", "TABLE x", "TABLE v", "VIEW w",
            "TABLE s2.\"v x\"", "COLUMN t.a", "COLUMN t.b", "COLUMN c.a",
            "COLUMN x.a", "COLUMN v.b", "COLUMN w.a", "COLUMN w.b",
            "COLUMN s2.\"v x\".\"a b\"", "ROUTINE f", "ROUTINE p",
            "SEQUENCE q", "SEQUENCE s2.q", "TRIGGER r", "TRIGGER r2",
            "TRIGGER s2.r3"
        };
        String[] texts   = { "one", "it's -- 'two'", "\u017elu\u0165", "" };

        s.execute("CREATE TABLE t(a INT, b INT)");
        s.execute("CREATE CACHED TABLE c(a INT, b INT)");
        s.execute("CREATE TEXT TABLE x(a INT, b INT)");
        s.execute("CREATE SCHEMA s2");
        s.execute("CREATE TABLE s2.t(a INT, b INT)");
        s.execute("CREATE VIEW v AS SELECT a, b FROM t");
        s.execute("CREATE VIEW w AS SELECT a, b FROM v");
        s.execute("CREATE VIEW s2.\"v x\" (\"a b\", c) AS SELECT * FROM t");
        s.execute("CREATE FUNCTION f(i INT) RETURNS INT RETURN i");
        s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA DELETE FROM t");
        s.execute("CREATE SEQUENCE q");
        s.execute("CREATE SEQUENCE s2.q");
        s.execute("CREATE TRIGGER r AFTER INSERT ON t REFERENCING NEW AS n FOR"
                  + " EACH ROW INSERT INTO c VALUES (n.a, n.b)");
        s.execute("CREATE TRIGGER r2 INSTEAD OF DELETE ON v DELETE FROM c");
        s.execute("CREATE TRIGGER s2.r3 AFTER DELETE ON s2.t DELETE FROM t");
        assertEquals("", comments());

        for (int i = 0; i < texts.length * 2; i++) {
            String text = texts[i % texts.length];

            for (int j = 0; j < objects.length; j++) {
                s.execute("COMMENT ON " + objects[j] + " IS '"
                          + text.replace("'", "''") + (text.isEmpty()
                                                       ? ""
                                                       : j) + "'");
            }

            String expected = comments();

            assertEquals(objects.length, expected.split("PUBLIC/|S2/").length
                                         - 1);

            for (String shutdown : shutdowns) {
                reopen(shutdown);
                assertEquals(shutdown, expected, comments());
            }
        }
    }

    /** the comments are those of the object, also after it is changed */
    public void testChangedObjects() throws SQLException {

        s.execute("CREATE TABLE t(a INT, b INT, c INT)");
        s.execute("CREATE VIEW v AS SELECT a, b FROM t");
        s.execute("CREATE TRIGGER r AFTER INSERT ON t INSERT INTO t SELECT a,"
                  + " b, c FROM t WHERE a > 0");

        String[] objects = { "TABLE t", "COLUMN t.b", "COLUMN t.c", "TABLE v",
                             "COLUMN v.a", "COLUMN v.b", "TRIGGER r" };

        for (String object : objects) {
            s.execute("COMMENT ON " + object + " IS '"
                      + object.replace(' ', '_') + "'");
        }

        String[][] changes = {
            { "ALTER TABLE t ADD COLUMN d INT BEFORE a", null, null },
            { "ALTER TABLE t ALTER COLUMN d BIGINT", null, null },
            { "ALTER TABLE t ALTER COLUMN b SET NOT NULL", null, null },
            { "ALTER VIEW v AS SELECT d, b, a FROM t", null, null },
            { "ALTER TABLE t ADD PRIMARY KEY (b)", null, null },
            { "ALTER VIEW v RENAME TO v2", "PUBLIC/V/", "PUBLIC/V2/" },
            { "ALTER VIEW v2 AS SELECT a FROM t",
              " PUBLIC/V2/COLUMN/B/COLUMN_v.b", "" },
            { "DROP TRIGGER r", "PUBLIC/R/TRIGGER/null/TRIGGER_r ", "" },
            { "DROP VIEW v2", " PUBLIC/V2/COLUMN/A/COLUMN_v.a"
              + " PUBLIC/V2/VIEW/null/TABLE_v", "" },
            { "ALTER TABLE t ALTER COLUMN c RENAME TO e",
              "COLUMN/C/", "COLUMN/E/" },
            { "ALTER TABLE t DROP COLUMN e",
              " PUBLIC/T/COLUMN/E/COLUMN_t.c", "" },
            { "ALTER TABLE t RENAME TO t2", "PUBLIC/T/", "PUBLIC/T2/" }
        };
        String     expected = "PUBLIC/R/TRIGGER/null/TRIGGER_r"
                              + " PUBLIC/T/COLUMN/B/COLUMN_t.b"
                              + " PUBLIC/T/COLUMN/C/COLUMN_t.c"
                              + " PUBLIC/T/TABLE/null/TABLE_t"
                              + " PUBLIC/V/COLUMN/A/COLUMN_v.a"
                              + " PUBLIC/V/COLUMN/B/COLUMN_v.b"
                              + " PUBLIC/V/VIEW/null/TABLE_v";

        assertEquals(expected, comments());

        for (int i = 0; i < changes.length; i++) {
            s.execute(changes[i][0]);

            if (changes[i][1] != null) {
                assertTrue(expected, expected.contains(changes[i][1]));

                expected = expected.replace(changes[i][1], changes[i][2]);
            }

            assertEquals(changes[i][0], expected, comments());
            reopen(shutdowns[i % shutdowns.length]);
            assertEquals(changes[i][0], expected, comments());
        }

        s.execute("CREATE VIEW v2 AS SELECT a FROM t2");
        assertEquals("42501", execute("COMMENT ON COLUMN v2.b IS 'x'"));
        assertEquals("42501", execute("COMMENT ON TABLE v IS 'x'"));
        assertEquals("42501", execute("COMMENT ON TRIGGER r IS 'x'"));
    }
}
