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

import org.hsqldb.testbase.ForSubject;

/**
 * Generated columns are computed from the right columns after a change of the
 * table, and after one that is refused.
 */
@ForSubject(Table.class)
public class GeneratedColumnAlterTest extends TestCase {

    /** changes that fail, and those that do not */
    private static final String[] refused = {
        "ADD COLUMN n INT DEFAULT 1 UNIQUE BEFORE #",
        "ADD COLUMN n INT DEFAULT 1 CHECK (n > 5) BEFORE #",
        "ADD COLUMN n INT DEFAULT 1 REFERENCES p BEFORE #",
        "ADD COLUMN n INT GENERATED ALWAYS AS (id - id) UNIQUE BEFORE #",
        "ADD COLUMN n SMALLINT GENERATED ALWAYS AS (id * 30000) BEFORE #",
        "ADD COLUMN n INT DEFAULT 1 CHECK (m > 5) BEFORE #",
        "ADD (n INT DEFAULT 1, m INT DEFAULT 1 UNIQUE)",
        "ADD UNIQUE (n)", "ADD CONSTRAINT c CHECK (a < 0)",
        "ADD CONSTRAINT c UNIQUE (c)",
        "ADD CONSTRAINT c FOREIGN KEY (a) REFERENCES p",
        "ALTER COLUMN a SET DATA TYPE SMALLINT",
        "ALTER COLUMN c SET DATA TYPE INT", "DROP COLUMN x",
        "DROP COLUMN a, DROP COLUMN x"
    };
    private static final String[] accepted = {
        "ADD COLUMN n INT DEFAULT 1 BEFORE #",
        "ADD COLUMN n INT GENERATED ALWAYS AS (id + a) BEFORE #",
        "ADD (n INT DEFAULT 1, m INT DEFAULT 2)",
        "ADD CONSTRAINT c UNIQUE (id, x)", "ADD CONSTRAINT c CHECK (x < 9999)",
        "ALTER COLUMN a RENAME TO a2", "ALTER COLUMN x RENAME TO \"x 2\"",
        "ALTER COLUMN x SET DATA TYPE BIGINT",
        "ALTER COLUMN a SET DATA TYPE VARCHAR(20)", "DROP COLUMN a",
        "DROP (c, h)", "DROP COLUMN g", "DROP (a, g)", "DROP COLUMN x CASCADE"
    };
    private static final String[] positions = { "id", "a", "x", "g", "h", "c" };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("generatedalter").toFile();
        open();
    }

    protected void tearDown() throws Exception {

        try {
            st.execute("SHUTDOWN IMMEDIATELY");
        } catch (SQLException e) {}

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        connection = DriverManager.getConnection("jdbc:hsqldb:file:"
                + new File(dir, "db").getPath(), "SA", "");
        st         = connection.createStatement();
    }

    private void execute(String... statements) throws SQLException {

        for (String sql : statements) {
            try {
                st.execute(sql);
            } catch (SQLException e) {
                throw new SQLException(sql + " " + e.getMessage(),
                                       e.getSQLState(), e);
            }
        }
    }

    private String rows(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(i == count ? "|" : " ");
                }
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString();
    }

    private void create(String type) throws SQLException {

        execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, a INT, x INT,"
                + " g INT GENERATED ALWAYS AS (x * 2), h VARCHAR(20)"
                + " GENERATED ALWAYS AS (c || '-' || x), c VARCHAR(5))"
                + (type.contains("TEMP") ? " ON COMMIT PRESERVE ROWS" : ""),
                "INSERT INTO t(id, a, x, c) VALUES (1, 100000, 1, 'c'),"
                + " (2, 200000, 2, 'c'), (3, 300000, 2, 'd')");
    }

    /** the values of the generated columns, also of new and changed rows */
    private void checkValues(String message, String a, String x, String c,
                             boolean hasG, boolean hasH) throws SQLException {

        String condition = "";

        if (hasG) {
            condition += " AND g = " + x + " * 2";
        }

        if (hasH) {
            condition += " AND h = " + (c == null ? "'c'" : c)
                         + " || '-' || CAST(" + x + " AS INT)";
        }

        String count = "SELECT COUNT(*) FROM t WHERE TRUE" + condition;

        assertEquals(message, "3|", rows(count));
        execute("UPDATE t SET id = id",
                "INSERT INTO t(id, " + x + (c == null ? "" : ", " + c)
                + ") VALUES (4, 40" + (c == null ? "" : ", 'x'") + ")",
                "UPDATE t SET " + x + " = " + x + " + 1 WHERE id = 1",
                "UPDATE t SET " + x + " = 7 WHERE id = 2");

        if (a != null) {
            execute("UPDATE t SET " + a + " = 0");
        }

        assertEquals(message, "4|", rows(count));
        assertEquals(message, "2 7 40 2|",
                     rows("SELECT MIN(" + x + "), MAX(CASE WHEN id = 2 THEN "
                          + x + " END), MAX(" + x + "), MAX(CASE WHEN id = 3"
                          + " THEN " + x + " END) FROM t"));
    }

    private void checkRefused(String type) throws SQLException {

        for (String change : refused) {
            for (String position : positions) {
                if (!change.contains("#") && !position.equals("id")) {
                    continue;
                }

                String sql = "ALTER TABLE t " + change.replace("#", position);

                create(type);

                String rows = rows("SELECT * FROM t ORDER BY id");

                try {
                    st.execute(sql);
                    fail(sql);
                } catch (SQLException e) {}

                assertEquals(sql, rows, rows("SELECT * FROM t ORDER BY id"));
                checkValues(type + ' ' + sql, "a", "x", "c", true, true);
                execute("DROP TABLE t");
            }
        }
    }

    private void checkAccepted(String type, String mode) throws SQLException {

        for (String change : accepted) {
            for (String position : positions) {
                if (!change.contains("#") && !position.equals("id")) {
                    continue;
                }

                String sql = "ALTER TABLE t " + change.replace("#", position);

                create(type);
                execute(sql);

                if (mode != null) {
                    execute(mode);
                    open();
                }

                if (sql.contains("DROP COLUMN x")) {
                    assertEquals("1 100000 c|2 200000 c|3 300000 d|",
                                 rows("SELECT * FROM t ORDER BY id"));
                    execute("DROP TABLE t");
                    continue;
                }

                String a = sql.contains("DROP COLUMN a")
                           || sql.contains("(a, g)") ? null
                           : sql.contains("a2") ? "a2" : "a";
                String x = sql.contains("x 2") ? "\"x 2\"" : "x";
                boolean hasC = !sql.contains("(c, h)");

                if (sql.contains("a SET DATA TYPE VARCHAR")) {
                    a = null;
                }

                checkValues(type + ' ' + sql + ' ' + mode, a, x,
                            hasC ? "c" : null,
                            !sql.contains("DROP COLUMN g")
                            && !sql.contains("(a, g)"), hasC);
                execute("DROP TABLE t");
            }
        }
    }

    public void testRefused() throws SQLException {

        execute("CREATE TABLE p(k INT PRIMARY KEY)");

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            checkRefused(type);
        }
    }

    public void testRefusedTemp() throws SQLException {
        execute("CREATE GLOBAL TEMPORARY TABLE p(k INT PRIMARY KEY)");
        checkRefused("GLOBAL TEMPORARY");
    }

    public void testAccepted() throws SQLException {

        for (String type : new String[] {
            "MEMORY", "CACHED", "GLOBAL TEMPORARY"
        }) {
            checkAccepted(type, null);
        }
    }

    public void testReopen() throws SQLException {
        checkAccepted("CACHED", "SHUTDOWN IMMEDIATELY");
        checkAccepted("MEMORY", "SHUTDOWN SCRIPT");
    }

    /** the wrong values were written to the log and to the script */
    public void testReopenAfterRefused() throws SQLException {

        execute("CREATE TABLE p(k INT PRIMARY KEY)");

        for (String mode : new String[] {
            "SHUTDOWN IMMEDIATELY", "SHUTDOWN SCRIPT", "SHUTDOWN"
        }) {
            create("CACHED");

            try {
                st.execute("ALTER TABLE t ADD COLUMN n INT DEFAULT 1 UNIQUE"
                           + " BEFORE a");
                fail();
            } catch (SQLException e) {}

            execute("UPDATE t SET a = 5",
                    "INSERT INTO t(id, a, x, c) VALUES (4, 6, 9, 'e')", mode);
            open();
            assertEquals(mode, "1 5 1 2 c-1 c|2 5 2 4 c-2 c|3 5 2 4 d-2 d|"
                         + "4 6 9 18 e-9 e|",
                         rows("SELECT * FROM t ORDER BY id"));
            execute("DROP TABLE t");
        }
    }
}
