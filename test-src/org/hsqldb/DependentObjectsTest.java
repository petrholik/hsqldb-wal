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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * A change of a table is refused when a view, a routine or a trigger can't be
 * compiled with the changed table. The table must not be changed at all then,
 * and the database must open.
 */
@ForSubject(TableWorks.class)
public class DependentObjectsTest extends TestCase {

    /** the objects with a query, and the statement that uses them */
    private static final String[][] objects = {
        {
            "CREATE VIEW o AS @", "SELECT * FROM o", "DROP VIEW o"
        }, {
            "CREATE VIEW o AS SELECT * FROM (@) q WHERE a > 0",
            "SELECT * FROM o", "DROP VIEW o"
        }, {
            "CREATE FUNCTION o() RETURNS TABLE(c1 INT, c2 INT)"
            + " READS SQL DATA RETURN TABLE(@)", "SELECT * FROM TABLE(o())",
            "DROP FUNCTION o"
        }, {
            "CREATE PROCEDURE o() MODIFIES SQL DATA BEGIN ATOMIC"
            + " INSERT INTO lg @; END",
            "CALL o()", "DROP PROCEDURE o"
        }, {
            "CREATE TRIGGER o AFTER INSERT ON fire INSERT INTO lg @",
            "INSERT INTO fire VALUES (1)", "DROP TRIGGER o"
        }, {
            "CREATE TRIGGER o AFTER UPDATE ON t FOR EACH ROW INSERT INTO lg @",
            "UPDATE t SET x = x WHERE id = 1", "DROP TRIGGER o"
        }
    };

    /** a query and a change of the table that makes it invalid */
    private static final String[][] changes = {
        {
            "SELECT id AS a, y AS b FROM t, tb WHERE x = z",
            "ALTER TABLE t ADD COLUMN y INT DEFAULT 5"
        }, {
            "SELECT id AS a, y AS b FROM t, tb WHERE x = z",
            "ALTER TABLE t ADD COLUMN y INT GENERATED ALWAYS AS (x + 1)"
        }, {
            "SELECT id AS a, y AS b FROM t, tb WHERE x = z",
            "ALTER TABLE t ADD COLUMN y INT DEFAULT 5 CHECK (y > 0)"
        }, {
            "SELECT id AS a, y AS b FROM t, tb WHERE x = z",
            "ALTER TABLE t ADD COLUMN y INT CONSTRAINT cy UNIQUE"
            + " CONSTRAINT fy REFERENCES t2"
        }, {
            "SELECT id AS a, y AS b FROM t, tb WHERE x = z",
            "ALTER TABLE t ADD (w INT DEFAULT 1, y INT DEFAULT 2)"
        }, {
            "SELECT id AS a, y AS b FROM t, tb WHERE x = z",
            "ALTER TABLE t ADD PERIOD FOR SYSTEM_TIME(y, y2)"
            + " ADD COLUMN y TIMESTAMP(6) WITH TIME ZONE"
            + " GENERATED ALWAYS AS ROW START"
            + " ADD COLUMN y2 TIMESTAMP(6) WITH TIME ZONE"
            + " GENERATED ALWAYS AS ROW END"
        }, {
            "SELECT id AS a, x AS b FROM t JOIN tb ON x = z JOIN t2 USING (k)",
            "ALTER TABLE t ADD COLUMN k INT DEFAULT 5"
        }, {
            "SELECT id AS a, x AS b FROM t GROUP BY id",
            "ALTER TABLE t DROP PRIMARY KEY"
        }, {
            "SELECT u AS a, x AS b FROM t GROUP BY u",
            "ALTER TABLE t DROP CONSTRAINT cu"
        }, {
            "SELECT u AS a, x AS b FROM t GROUP BY u",
            "ALTER TABLE t ALTER COLUMN u SET NULL"
        }
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("dependentobjects").toFile();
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

        List<String> list = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                String row = "";

                for (int i = 1; i <= count; i++) {
                    row += rs.getString(i) + ' ';
                }

                list.add(row);
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        Collections.sort(list);

        return list.toString();
    }

    private String getState(String sql) {

        try {
            st.execute(sql);

            return "ok";
        } catch (SQLException e) {
            return e.getSQLState() + ' ' + e.getMessage();
        }
    }

    /** the rows of the object, or those it writes */
    private String use(String sql) throws SQLException {

        if (sql.startsWith("SELECT")) {
            return rows(sql);
        }

        execute("DELETE FROM lg", sql);

        return rows("SELECT * FROM lg");
    }

    /** the definition of the table and of the constraints */
    private String script() throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery("SCRIPT")) {
            while (rs.next()) {
                String s = rs.getString(1);

                if (s.contains("TABLE PUBLIC.T(") || s.contains(" PUBLIC.O")) {
                    sb.append(s.replace(" ", "")).append('\n');
                }
            }
        }

        return sb.toString();
    }

    private void createTables(String type) throws SQLException {

        execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, x INT,"
                + " u INT NOT NULL, c CLOB, CONSTRAINT cu UNIQUE (u))",
                "CREATE TABLE tb(z INT, y INT, k INT)",
                "CREATE TABLE t2(k INT PRIMARY KEY)",
                "CREATE TABLE lg(a INT, b INT)", "CREATE TABLE fire(n INT)",
                "INSERT INTO t VALUES (1, 10, 5, 'text'), (2, 20, 6, NULL)",
                "INSERT INTO tb VALUES (10, 11, 5), (20, 21, 3)",
                "INSERT INTO t2 VALUES (5), (3)");
    }

    /**
     * The table is as before, and can be changed after the object is dropped.
     */
    private void checkChange(String[] object,
                             String[] change) throws SQLException {

        String message = change[0] + ' ' + change[1] + ' ' + object[0];

        execute(object[0].replace("@", change[0]));

        String rows   = use(object[1]);
        String script = script();
        String state  = getState(change[1]);

        assertTrue(message + ' ' + state, state.startsWith("42502"));
        assertTrue(message + ' ' + state, state.contains("PUBLIC.O"));
        assertEquals(message, script, script());
        assertEquals(message, rows, use(object[1]));
        assertEquals(message, "[1 10 5 text , 2 20 6 null ]",
                     rows("SELECT * FROM t"));

        // the constraints
        execute("INSERT INTO t VALUES (3, 30, 7, 'new')",
                "DELETE FROM t WHERE id = 3");
        assertTrue(message,
                   getState("INSERT INTO t VALUES (1, 1, 1, '')").startsWith(
                       "23505"));
        assertTrue(message,
                   getState("INSERT INTO t VALUES (4, 1, 5, '')").startsWith(
                       "23505"));
        assertTrue(message,
                   getState("INSERT INTO t VALUES (4, 1, NULL, '')").startsWith(
                       "23502"));

        // the names of the constraints are not used
        assertEquals("[0 ]",
                     rows("SELECT COUNT(*) FROM INFORMATION_SCHEMA"
                          + ".TABLE_CONSTRAINTS WHERE CONSTRAINT_NAME"
                          + " IN ('CY', 'FY')"));
    }

    public void testRefused() throws SQLException {

        createTables("MEMORY");
        execute("SET DATABASE SQL REFERENCES TRUE");

        for (String[] change : changes) {
            for (String[] object : objects) {
                connection.setAutoCommit(true);
                checkChange(object, change);
                execute(object[2]);
            }
        }

        for (String[] change : changes) {
            String[] object = objects[0];

            checkChange(object, change);

            String rows = use(object[1]);

            execute("SHUTDOWN");
            open();
            assertEquals(change[1], rows, use(object[1]));
            assertEquals(change[1], "[1 10 5 text , 2 20 6 null ]",
                         rows("SELECT * FROM t"));
            execute(object[2]);
        }
    }

    public void testTableTypes() throws SQLException {

        execute("SET DATABASE SQL REFERENCES TRUE");

        for (String type : new String[]{ "CACHED", "SPACE" }) {
            if (type.equals("SPACE")) {
                execute("SET FILES SPACE TRUE");
                createTables("CACHED");
                execute("SET TABLE t NEW SPACE", "CHECKPOINT DEFRAG");
            } else {
                createTables(type);
            }

            for (String[] change : changes) {
                String[] object = objects[1];

                checkChange(object, change);
                execute("CHECKPOINT");
                assertEquals(type, "[1 10 5 text , 2 20 6 null ]",
                             rows("SELECT * FROM t"));
                execute(object[2]);
            }

            execute("SHUTDOWN");
            open();
            assertEquals(type, "[1 10 5 text , 2 20 6 null ]",
                         rows("SELECT * FROM t"));

            // without the object all the changes are made
            for (String[] change : changes) {
                if (change[1].contains("DEFAULT 5 CHECK")
                        || change[1].contains("GENERATED")
                        || change[1].contains("cu")
                        || change[1].contains("PERIOD")
                        || change[1].contains("fy")) {
                    continue;
                }

                execute(change[1].replace("(w INT", "(w INT DEFAULT 0, v INT")
                                 .replace(" y INT DEFAULT 2", " s INT"));
            }

            assertEquals(type, "[1 10 5 text 5 0 1 null 5 ,"
                         + " 2 20 6 null 5 0 1 null 5 ]",
                         rows("SELECT * FROM t"));
            execute("SHUTDOWN");
            open();
            assertEquals(type, "[1 10 5 text 5 0 1 null 5 ,"
                         + " 2 20 6 null 5 0 1 null 5 ]",
                         rows("SELECT * FROM t"));
            execute("DROP TABLE t", "DROP TABLE tb", "DROP TABLE t2",
                    "DROP TABLE lg", "DROP TABLE fire");
        }
    }

    /**
     * Each session has its rows of a temporary table.
     */
    public void testTemporaryTable() throws SQLException {

        execute("SET DATABASE SQL REFERENCES TRUE",
                "CREATE GLOBAL TEMPORARY TABLE t(id INT PRIMARY KEY, x INT)"
                + " ON COMMIT PRESERVE ROWS",
                "CREATE TABLE tb(y INT)", "INSERT INTO tb VALUES (7)",
                "INSERT INTO t VALUES (1, 10)",
                "CREATE VIEW o AS SELECT id, y FROM t, tb",
                "CREATE VIEW o2 AS SELECT id, x FROM t GROUP BY id");

        for (String sql : new String[] {
            "ALTER TABLE t ADD COLUMN y INT DEFAULT 5",
            "ALTER TABLE t DROP PRIMARY KEY"
        }) {
            String state = getState(sql);

            assertTrue(state, state.startsWith("42502"));
            assertEquals("[1 10 ]", rows("SELECT * FROM t"));
            assertEquals("[1 7 ]", rows("SELECT * FROM o"));
            assertEquals("[1 10 ]", rows("SELECT * FROM o2"));
            assertTrue(getState("INSERT INTO t VALUES (1, 1)").startsWith(
                "23505"));
        }

        execute("DROP VIEW o", "DROP VIEW o2",
                "ALTER TABLE t ADD COLUMN y INT DEFAULT 5",
                "ALTER TABLE t DROP PRIMARY KEY",
                "INSERT INTO t VALUES (1, 1, 1)");
        assertEquals("[1 1 1 , 1 10 5 ]", rows("SELECT * FROM t"));
    }

    /**
     * The objects are compiled again when the rows can't be changed.
     */
    public void testInvalidRows() throws SQLException {

        createTables("CACHED");
        execute("CREATE VIEW o AS SELECT * FROM t",
                "CREATE VIEW o2 AS SELECT COUNT(*) AS c FROM t q(a, b, c, d)");

        for (String sql : new String[] {
            "ALTER TABLE t ADD COLUMN y INT DEFAULT 5 UNIQUE",
            "ALTER TABLE t ADD COLUMN y INT DEFAULT 5 CHECK (y < id * 5)",
            "ALTER TABLE t ADD COLUMN y INT NOT NULL",
            "ALTER TABLE t ADD COLUMN y SMALLINT"
            + " GENERATED ALWAYS AS (x * 10000)"
        }) {
            String state = getState(sql);

            assertTrue(sql + ' ' + state,
                       state.startsWith("23") || state.startsWith("22")
                       || state.startsWith("42531"));
            assertEquals(sql, "[1 10 5 text , 2 20 6 null ]",
                         rows("SELECT * FROM o"));
            assertEquals(sql, "[2 ]", rows("SELECT * FROM o2"));
            execute("INSERT INTO t VALUES (3, 30, 7, 'new')");
            assertEquals(sql, "[3 ]", rows("SELECT * FROM o2"));
            execute("DELETE FROM t WHERE id = 3");
        }

        execute("SHUTDOWN");
        open();
        assertEquals("[1 10 5 text , 2 20 6 null ]", rows("SELECT * FROM o"));
        assertEquals("[2 ]", rows("SELECT * FROM o2"));
    }

    /**
     * Changes that do not matter for the objects.
     */
    public void testAllowed() throws SQLException {

        createTables("MEMORY");
        execute("SET DATABASE SQL REFERENCES TRUE",
                "CREATE VIEW o AS SELECT id AS a, x AS b FROM t GROUP BY id",
                "CREATE VIEW o2 AS SELECT u AS a, id, x FROM t GROUP BY u, id",
                "ALTER TABLE t DROP CONSTRAINT cu",
                "ALTER TABLE t ALTER COLUMN u SET NULL",
                "ALTER TABLE t ADD COLUMN y INT DEFAULT 5",
                "ALTER TABLE t ADD CONSTRAINT cy UNIQUE (y, id)",
                "ALTER TABLE t DROP CONSTRAINT cy",
                "ALTER TABLE t DROP COLUMN y",
                "INSERT INTO t VALUES (3, 10, NULL, NULL)");
        assertEquals("[1 10 , 2 20 , 3 10 ]", rows("SELECT * FROM o"));
        assertEquals("[5 1 10 , 6 2 20 , null 3 10 ]",
                     rows("SELECT * FROM o2"));
        execute("SHUTDOWN");
        open();
        assertEquals("[1 10 , 2 20 , 3 10 ]", rows("SELECT * FROM o"));
        assertEquals("[5 1 10 , 6 2 20 , null 3 10 ]",
                     rows("SELECT * FROM o2"));
    }
}
