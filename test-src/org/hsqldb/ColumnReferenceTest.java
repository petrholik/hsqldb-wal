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
 * The sequences and the types used by the columns, after ALTER TABLE.
 */
public class ColumnReferenceTest extends TestCase {

    private File       dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("columnreference").toFile();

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

    private void reopen() throws SQLException {
        s.execute("SHUTDOWN");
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

    private static final String[][] uses = {
        { "CREATE TABLE t(v INT, id #)" },
        { "CREATE TABLE t(v INT)", "ALTER TABLE t ADD COLUMN id #" },
        { "CREATE TABLE t(v INT)",
          "ALTER TABLE t ADD COLUMN w INT, ADD COLUMN id #" },
        { "CREATE TABLE t(v INT, id INT)", "ALTER TABLE t ALTER COLUMN id #" },
        { "CREATE TABLE t(v INT, id #)",
          "ALTER TABLE t ADD COLUMN w INT BEFORE id",
          "ALTER TABLE t DROP COLUMN w" },
        { "CREATE TABLE t(v INT, a #)",
          "ALTER TABLE t ALTER COLUMN a RENAME TO id" },
        { "CREATE TABLE u(v INT, id #)", "ALTER TABLE u RENAME TO t" },
        { "CREATE TABLE t(v INT, id #)",
          "ALTER TABLE t ADD UNIQUE (id)" },
        { "CREATE TABLE t(v INT, id #)", "CREATE INDEX x ON t(id)" }
    };

    private static final String[] ends = {
        "ALTER TABLE t DROP COLUMN id",
        "ALTER TABLE t DROP COLUMN id, DROP COLUMN w",
        "ALTER TABLE t ALTER COLUMN id SET DATA TYPE VARCHAR(20)",
        "ALTER TABLE t ALTER COLUMN id BIGINT",
        "ALTER TABLE t ALTER COLUMN id DROP GENERATED", "DROP TABLE t"
    };

    private void check(String create, String column, String drop,
                       int[] endIndexes) throws SQLException {

        for (int i = 0; i < uses.length * endIndexes.length; i++) {
            String[] use     = uses[i / endIndexes.length];
            String   end     = ends[endIndexes[i % endIndexes.length]];
            int      step    = i % 4;
            String   message = use[use.length - 1] + ' ' + end + ' ' + step;

            s.execute(create);

            for (String sql : use) {

                // a named sequence is added without the type
                s.execute(sql.replace("ALTER COLUMN id #",
                                      "ALTER COLUMN id "
                                      + column.replace("INT GENERATED",
                                          "GENERATED")).replace("#", column));
            }

            if (step % 2 == 1) {
                reopen();
            }

            // it is used
            assertEquals(message, "42502", execute(drop));

            if (end.endsWith("w")) {
                execute("ALTER TABLE t ADD COLUMN w INT");
            }

            s.execute("INSERT INTO t(v, id) VALUES (1, 7)");
            s.execute(end);

            // only the object is removed
            assertEquals(message, "",
                         execute(step < 2
                                 ? drop
                                 : drop + " CASCADE"));

            if (!end.startsWith("DROP")) {
                s.execute(end.contains("DROP COLUMN")
                          ? "INSERT INTO t(v) VALUES (2)"
                          : "INSERT INTO t(v, id) VALUES (2, 8)");
                assertEquals(message, "1 2",
                             query("SELECT v FROM t ORDER BY v"));
            }

            reopen();

            if (!end.startsWith("DROP")) {
                assertEquals(message, "1 2",
                             query("SELECT v FROM t ORDER BY v"));
                s.execute("DROP TABLE t");
            }

            // the names can be used again
            s.execute(create);
            s.execute(drop);
        }
    }

    public void testSequence() throws SQLException {
        check("CREATE SEQUENCE q", "INT GENERATED BY DEFAULT AS SEQUENCE q",
              "DROP SEQUENCE q", new int[]{ 0, 1, 3, 4, 5 });
    }

    public void testDomain() throws SQLException {
        check("CREATE DOMAIN d AS INT CHECK (VALUE > 5)", "d",
              "DROP DOMAIN d", new int[]{ 0, 1, 2, 3, 5 });
    }

    public void testType() throws SQLException {
        check("CREATE TYPE d AS INT", "d", "DROP TYPE d",
              new int[]{ 0, 1, 2, 3, 5 });
    }

    /** a type is replaced by another one with the same data */
    public void testReplacedType() throws SQLException {

        for (String table : new String[]{ "", "CACHED " }) {
            s.execute("CREATE DOMAIN d AS INT CHECK (VALUE > 5)");
            s.execute("CREATE DOMAIN d2 AS INT CHECK (VALUE > 7)");
            s.execute("CREATE " + table + "TABLE t(id d, v INT)");
            s.execute("INSERT INTO t VALUES (6, 1)");

            // refused, so the first type is used
            assertEquals("23513",
                         execute("ALTER TABLE t ALTER COLUMN id SET DATA TYPE"
                                 + " d2"));
            assertEquals("42502", execute("DROP DOMAIN d"));
            assertEquals("", execute("DROP DOMAIN d2"));
            s.execute("CREATE DOMAIN d2 AS INT CHECK (VALUE > 7)");
            s.execute("DELETE FROM t");
            s.execute("ALTER TABLE t ALTER COLUMN id SET DATA TYPE d2");
            assertEquals("", execute("DROP DOMAIN d"));
            assertEquals("42502", execute("DROP DOMAIN d2"));
            assertEquals("23513", execute("INSERT INTO t VALUES (6, 1)"));
            reopen();
            assertEquals("23513", execute("INSERT INTO t VALUES (6, 1)"));
            assertEquals("42502", execute("DROP DOMAIN d2"));
            s.execute("ALTER TABLE t ALTER COLUMN id SET DATA TYPE INT");
            assertEquals("", execute("DROP DOMAIN d2"));
            s.execute("INSERT INTO t VALUES (6, 1)");
            s.execute("DROP TABLE t");
        }
    }

    /** the other columns and tables still use it */
    public void testOtherReferences() throws SQLException {

        s.execute("CREATE SEQUENCE q");
        s.execute("CREATE DOMAIN d AS INT");
        s.execute("CREATE TABLE t(id d GENERATED BY DEFAULT AS SEQUENCE q,"
                  + " a d, b d, g d GENERATED ALWAYS AS (a + 1))");
        s.execute("CREATE TABLE u(id INT GENERATED BY DEFAULT AS SEQUENCE q,"
                  + " a d)");
        s.execute("CREATE VIEW w AS SELECT id, b FROM t");
        s.execute("ALTER TABLE t DROP COLUMN g");
        s.execute("ALTER TABLE t ALTER COLUMN id DROP GENERATED");
        assertEquals("42502", execute("DROP SEQUENCE q"));
        s.execute("DROP TABLE u");
        assertEquals("", execute("DROP SEQUENCE q"));
        s.execute("ALTER TABLE t ALTER COLUMN a SET DATA TYPE INT");
        assertEquals("42502", execute("DROP DOMAIN d"));

        // the view and the grants depend on the columns as before
        assertEquals("42536", execute("ALTER TABLE t DROP COLUMN b"));
        assertEquals("42502", execute("DROP TABLE t"));
        s.execute("ALTER TABLE t ALTER COLUMN b SET DATA TYPE INT");
        s.execute("ALTER TABLE t ALTER COLUMN id SET DATA TYPE INT");
        assertEquals("", execute("DROP DOMAIN d"));
        s.execute("INSERT INTO t VALUES (1, 2, 3)");
        reopen();
        assertEquals("1/3", query("SELECT * FROM w"));
        assertEquals("42536", execute("ALTER TABLE t DROP COLUMN b"));
    }

    /** the column used by a generated column */
    public void testDroppedExpression() throws SQLException {

        s.execute("CREATE TABLE t(a INT, g INT GENERATED ALWAYS AS (a + 1))");
        s.execute("INSERT INTO t(a) VALUES (1)");
        assertEquals("42536", execute("ALTER TABLE t DROP COLUMN a"));
        s.execute("ALTER TABLE t ALTER COLUMN g DROP EXPRESSION");
        s.execute("ALTER TABLE t DROP COLUMN a");
        reopen();
        assertEquals("2", query("SELECT * FROM t"));
    }
}
