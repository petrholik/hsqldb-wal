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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * The database can be opened after its SQL settings were changed when there
 * were already schema objects.
 */
public class SettingsChangeTest extends TestCase {

    /**
     * The setting, the first value, the second value, the state of the error,
     * the name of the object in the message, statements and queries.
     */
    private static final String[][] settings = {
        {
            "REFERENCES", "FALSE", "TRUE", "42502", "PUBLIC.VW",
            "CREATE VIEW vw AS SELECT id AS i FROM ta JOIN tb ON ta.id ="
            + " tb.id",
            "SELECT * FROM vw"
        }, {
            "REFERENCES", "FALSE", "TRUE", "42502", "PUBLIC.F",
            "CREATE FUNCTION f() RETURNS INT READS SQL DATA RETURN (SELECT"
            + " MAX(id) FROM ta, tb)",
            "VALUES f()"
        }, {
            "REFERENCES", "FALSE", "TRUE", null, null,
            "CREATE VIEW vw AS SELECT ta.id FROM ta JOIN tb ON ta.id = tb.id",
            "SELECT * FROM vw"
        }, {
            "TYPES", "FALSE", "TRUE", "42502", "PUBLIC.VW",
            "CREATE VIEW vw AS SELECT v || 1 AS x FROM ta WHERE v = 2",
            "SELECT * FROM vw"
        }, {
            "TYPES", "FALSE", "TRUE", "42502", "PUBLIC.TR",
            "CREATE TRIGGER tr AFTER INSERT ON ta REFERENCING NEW ROW AS n FOR"
            + " EACH ROW WHEN (n.v = 5) INSERT INTO tb(id) VALUES (n.id)",
            "SELECT * FROM tb"
        }, {
            "TYPES", "FALSE", "TRUE", null, null,
            "CREATE VIEW vw AS SELECT v || '1' AS x FROM ta WHERE v = '2'",
            "SELECT * FROM vw"
        }, {
            "NAMES", "FALSE", "TRUE", "42502", "PUBLIC.TC",
            "CREATE TABLE tc(count INT, year INT)", "SELECT * FROM tc"
        }, {
            "NAMES", "FALSE", "TRUE", null, null,
            "CREATE SEQUENCE count", "SELECT id FROM ta"
        }, {
            "NAMES", "FALSE", "TRUE", null, null,
            "CREATE TABLE tc(\"COUNT\" INT, y INT)", "SELECT * FROM tc"
        }, {
            "REGULAR NAMES", "FALSE", "TRUE", "42502", "PUBLIC.TC",
            "CREATE TABLE tc(_a INT, $b INT)", "SELECT * FROM tc"
        }, {
            "SIZE", "FALSE", "TRUE", null, null,
            "CREATE FUNCTION f(x VARCHAR) RETURNS VARCHAR RETURN CAST(x AS"
            + " VARCHAR) || 'a'",
            "VALUES f('b')"
        }, {
            "SYNTAX ORA", "TRUE", "FALSE", "42502", "PUBLIC.VW",
            "CREATE VIEW vw AS SELECT id FROM ta WHERE ROWNUM < 2",
            "SELECT * FROM vw"
        }, {
            "SYNTAX ORA", "TRUE", "FALSE", "42502", "PUBLIC.VW",
            "CREATE VIEW vw AS SELECT 1 AS x FROM dual", "SELECT * FROM vw"
        }, {
            "SYNTAX ORA", "TRUE", "FALSE", "42502", "PUBLIC.F",
            "CREATE FUNCTION f(x INT) RETURNS VARCHAR(10) BEGIN ATOMIC DECLARE"
            + " y VARCHAR2(10); SET y = CAST(CAST(x AS NUMBER(2)) AS"
            + " VARCHAR2(5)); RETURN y; END",
            "VALUES f(5)"
        }, {
            "SYNTAX ORA", "TRUE", "FALSE", "42502", "PUBLIC.F",
            "CREATE FUNCTION f() RETURNS INT READS SQL DATA RETURN (SELECT"
            + " COUNT(*) FROM dual)",
            "VALUES f()"
        }, {
            "SYNTAX DB2", "TRUE", "FALSE", "42502", "PUBLIC.TR",
            "CREATE TRIGGER tr AFTER INSERT ON ta INSERT INTO tb SELECT 7 FROM"
            + " dual", "SELECT * FROM tb"
        }, {
            "SYNTAX ORA", "TRUE", "FALSE", "42502", "PUBLIC.VX",
            "CREATE VIEW vw AS SELECT 1 AS x FROM (VALUES 1);;CREATE VIEW vx AS"
            + " SELECT vw.x FROM vw, dual", "SELECT * FROM vx"
        }, {
            "SYNTAX ORA", "TRUE", "FALSE", null, null,
            "CREATE TABLE tc(a NUMBER(5), d DATE, v VARCHAR2(5), CHECK"
            + " (CAST(d AS DATE) > DATE '2000-01-01'))",
            "SELECT * FROM tc"
        }, {
            "SYNTAX ORA", "FALSE", "TRUE", null, null,
            "CREATE TABLE tc(a DECIMAL(5), d DATE, v VARCHAR(5), CHECK"
            + " (CAST(d AS DATE) > DATE '2000-01-01'))",
            "SELECT * FROM tc"
        }, {
            "SYNTAX MSS", "TRUE", "FALSE", "42502", "PUBLIC.VW",
            "CREATE VIEW vw AS SELECT 5 AS x", "SELECT * FROM vw"
        }, {
            "SYNTAX MSS", "TRUE", "FALSE", "42502", "PUBLIC.VW",
            "CREATE VIEW vw AS SELECT CONVERT(MONEY, id) AS x FROM ta",
            "SELECT * FROM vw"
        }, {
            "SYNTAX MYS", "TRUE", "FALSE", "42502", "PUBLIC.F",
            "CREATE FUNCTION f() RETURNS INT READS SQL DATA RETURN (SELECT"
            + " 5)", "VALUES f()"
        }, {
            "SYNTAX MYS", "TRUE", "FALSE", null, null,
            "CREATE TABLE tc(`a b` INT AUTO_INCREMENT PRIMARY KEY, t TEXT, e"
            + " ENUM ('a', 'b'))", "SELECT * FROM tc"
        }, {
            "SYNTAX PGS", "TRUE", "FALSE", "42502", "PUBLIC.VW",
            "CREATE VIEW vw AS SELECT CAST(id AS TEXT) AS x FROM ta",
            "SELECT * FROM vw"
        }, {
            "SYNTAX PGS", "TRUE", "FALSE", null, null,
            "CREATE TABLE tc(a SERIAL, t TEXT, b BYTEA)", "SELECT * FROM tc"
        }, {
            "SYNTAX DB2", "TRUE", "FALSE", "42502", "PUBLIC.TR",
            "CREATE TRIGGER tr BEFORE INSERT ON ta REFERENCING NEW ROW AS n"
            + " FOR EACH ROW SET n.id = sq.NEXTVAL",
            "SELECT * FROM ta"
        }, {
            "LONGVAR IS LOB", "FALSE", "TRUE", null, null,
            "CREATE TABLE tc(a LONGVARCHAR, b LONGVARBINARY)",
            "SELECT * FROM tc"
        }, {
            "LONGVAR IS LOB", "TRUE", "FALSE", null, null,
            "CREATE TABLE tc(a LONGVARCHAR, b LONGVARBINARY)",
            "SELECT * FROM tc"
        }
    };

    private File       dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("settings").toFile();

        open();
    }

    protected void tearDown() throws Exception {

        s.execute("SHUTDOWN");

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir.getPath()
                                        + "/db", "SA", "");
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
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(' ');
                }

                sb.append('\n');
            }
        }

        return sb.toString();
    }

    private String getSettings() throws SQLException {
        return query("SELECT property_name, property_value FROM"
                     + " information_schema.system_properties WHERE"
                     + " property_name LIKE 'sql.%' ORDER BY 1");
    }

    /** returns the message */
    private String checkError(String state, String sql) {

        try {
            s.execute(sql);
        } catch (SQLException e) {
            assertEquals(sql + ' ' + e, state, e.getSQLState());

            return e.getMessage();
        }

        fail(sql);

        return null;
    }

    public void testSettings() throws SQLException {

        for (int i = 0; i < settings.length; i++) {
            String[] row     = settings[i];
            String   set     = "SET DATABASE SQL " + row[0] + ' ';
            String   message = i + " " + set + row[2] + ' ' + row[5];

            s.execute(set + row[1]);
            s.execute("CREATE TABLE ta(id INT, v VARCHAR(10))");
            s.execute("CREATE TABLE tb(id INT)");
            s.execute("CREATE SEQUENCE sq");
            s.execute("INSERT INTO ta VALUES (1, '2')");
            s.execute("INSERT INTO tb VALUES (1)");

            for (String sql : row[5].split(";;")) {
                s.execute(sql);
            }

            String expected = query(row[6]);
            String values   = getSettings();

            if (row[3] == null) {
                s.execute(set + row[2]);
                assertFalse(message, values.equals(getSettings()));

                values = getSettings();
            } else {
                String error = checkError(row[3], set + row[2]);

                assertTrue(message + error, error.contains(row[4]));
            }

            // the log, the script and a change of the tables
            for (String shutdown : new String[] {
                "SHUTDOWN IMMEDIATELY", "SHUTDOWN SCRIPT", "SHUTDOWN"
            }) {
                assertEquals(message, values, getSettings());
                assertEquals(message, expected, query(row[6]));

                try {
                    reopen(shutdown);
                } catch (SQLException e) {
                    fail(message + ' ' + shutdown + ' ' + e);
                }
            }

            assertEquals(message, values, getSettings());
            assertEquals(message, expected, query(row[6]));

            // without the object
            s.execute("DROP SCHEMA public CASCADE");
            s.execute(set + row[2]);
            s.execute(set + (row[2].equals("TRUE")
                             ? "FALSE"
                             : "TRUE"));
            s.execute(set + row[2]);

            if (!query("SELECT property_value FROM"
                       + " information_schema.system_properties WHERE"
                       + " property_name = 'sql.regular_names'").equals(
                           "true \n")) {
                s.execute("SET DATABASE SQL REGULAR NAMES TRUE");
            }

            if (row[0].startsWith("SYNTAX") || !row[1].equals("TRUE")) {
                s.execute(set + "FALSE");
            }
        }
    }

    public void testUniqueNulls() throws SQLException {

        String[] types = { "MEMORY", "CACHED" };

        for (String type : types) {
            s.execute("SET DATABASE SQL UNIQUE NULLS TRUE");
            s.execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, a INT, b"
                      + " INT, CONSTRAINT uc UNIQUE (a, b))");

            // all values are null, or one of the rows has other values
            s.execute("INSERT INTO t VALUES (1, NULL, NULL), (2, NULL, NULL),"
                      + " (3, 1, NULL), (4, NULL, 1), (5, 1, 1), (6, 2,"
                      + " NULL)");
            s.execute("SET DATABASE SQL UNIQUE NULLS FALSE");
            reopen("SHUTDOWN");
            checkError("23505", "INSERT INTO t VALUES (7, 1, NULL)");
            s.execute("SET DATABASE SQL UNIQUE NULLS TRUE");
            s.execute("INSERT INTO t VALUES (7, 1, NULL)");

            String message = checkError("23505",
                "SET DATABASE SQL UNIQUE NULLS FALSE");

            assertTrue(message, message.contains("UC"));
            s.execute("INSERT INTO t VALUES (8, 1, NULL)");
            reopen("SHUTDOWN IMMEDIATELY");
            reopen("SHUTDOWN SCRIPT");
            assertEquals("8 \n", query("SELECT COUNT(*) FROM t"));
            s.execute("DELETE FROM t WHERE id IN (7, 8)");
            s.execute("SET DATABASE SQL UNIQUE NULLS FALSE");
            reopen("SHUTDOWN");
            s.execute("SET DATABASE SQL UNIQUE NULLS TRUE");

            // the first column is null, a unique index
            s.execute("INSERT INTO t VALUES (7, NULL, 1)");
            checkError("23505", "SET DATABASE SQL UNIQUE NULLS FALSE");
            s.execute("DELETE FROM t WHERE id = 7");
            s.execute("CREATE UNIQUE INDEX ix ON t(id, a, b)");
            s.execute("SET DATABASE SQL UNIQUE NULLS FALSE");
            s.execute("DROP TABLE t");
        }

        s.execute("CREATE TEMP TABLE tt(a INT, b INT, UNIQUE (a, b))");
        s.execute("SET DATABASE SQL UNIQUE NULLS TRUE");
        s.execute("SET DATABASE SQL UNIQUE NULLS FALSE");
    }

    public static class TestTrigger implements Trigger {

        static int objects;
        static int calls;

        public TestTrigger() {
            objects++;
        }

        public void fire(int type, String name, String table, Object[] oldRow,
                         Object[] newRow) {
            calls++;
        }
    }

    /** the check has no effect on the database, its files and classes */
    public void testOtherObjects() throws Exception {

        s.execute("CREATE SCHEMA other");
        s.execute("CREATE ROLE ro");
        s.execute("CREATE USER us PASSWORD 'x'");
        s.execute("GRANT ro TO us");
        s.execute("CREATE TYPE ty AS VARCHAR(5)");
        s.execute("CREATE DOMAIN other.dm AS INT CHECK (VALUE > 0)");
        s.execute("CREATE COLLATION co FOR INFORMATION_SCHEMA.SQL_TEXT FROM"
                  + " INFORMATION_SCHEMA.SQL_TEXT NO PAD");
        s.execute("CREATE CACHED TABLE tc(id INT IDENTITY, a ty, b other.dm, v"
                  + " VARCHAR(5) COLLATE co, l CLOB, UNIQUE (a))");
        s.execute("CREATE TEXT TABLE tt(id INT, v VARCHAR(5))");
        s.execute("SET TABLE tt SOURCE \"tt.csv\"");
        s.execute("CREATE TEMP TABLE temp(id INT) ON COMMIT PRESERVE ROWS");
        s.execute("CREATE TABLE other.ref(id INT REFERENCES public.tc ON"
                  + " DELETE CASCADE)");
        s.execute("CREATE FUNCTION jf(d DOUBLE) RETURNS DOUBLE LANGUAGE JAVA"
                  + " DETERMINISTIC NO SQL EXTERNAL NAME"
                  + " 'CLASSPATH:java.lang.Math.sinh'");
        s.execute("CREATE TRIGGER tj AFTER INSERT ON tc FOR EACH ROW CALL"
                  + " \"org.hsqldb.SettingsChangeTest$TestTrigger\"");
        s.execute("CREATE SYNONYM syn FOR tc");
        s.execute("GRANT SELECT FILTER (WHERE id >= 0) ON tc TO ro");
        s.execute("INSERT INTO tc(a, b, v, l) VALUES ('a', 1, 'b', 'c')");
        s.execute("INSERT INTO tt VALUES (1, 'x')");
        s.execute("INSERT INTO other.ref VALUES 0");
        s.execute("INSERT INTO temp VALUES 1");

        int    objects = TestTrigger.objects;
        int    files   = dir.list().length;
        String values  = getSettings();

        for (String name : new String[] {
            "REFERENCES", "TYPES", "NAMES", "SIZE", "SYNTAX ORA", "SYNTAX MYS",
            "SYNTAX MSS", "SYNTAX PGS", "SYNTAX DB2", "UNIQUE NULLS",
            "CONCAT NULLS", "CHARACTER LITERAL", "DOUBLE NAN"
        }) {
            boolean value = getValue(name);

            for (int i = 0; i < 2; i++) {
                value = !value;

                s.execute("SET DATABASE SQL " + name + ' ' + value);
                assertEquals(name, value, getValue(name));
            }
        }

        assertEquals(values, getSettings());
        assertEquals(objects, TestTrigger.objects);
        assertEquals(1, TestTrigger.calls);
        assertEquals(files, dir.list().length);
        assertEquals("0 a 1 b c \n", query("SELECT * FROM tc"));
        assertEquals("1 x \n", query("SELECT * FROM tt"));
        assertEquals("1 \n", query("SELECT * FROM temp"));

        // a filter of a right is not valid
        s.execute("GRANT SELECT FILTER (WHERE v = 5) ON tt TO ro");

        String message = checkError("42502", "SET DATABASE SQL TYPES TRUE");

        assertTrue(message, message.contains("GRANT SELECT FILTER")
                                    && message.contains("TT TO RO"));
        assertEquals(values, getSettings());
        s.execute("REVOKE SELECT ON tt FROM ro RESTRICT");
        s.execute("SET DATABASE SQL TYPES TRUE");
        reopen("SHUTDOWN");
        assertEquals("0 a 1 b c \n", query("SELECT * FROM syn"));
        assertEquals("0 \n", query("SELECT * FROM other.ref"));

        // only an administrator
        try (Connection user = DriverManager.getConnection(
                "jdbc:hsqldb:file:" + dir.getPath() + "/db", "US", "x")) {
            user.createStatement().execute("SET DATABASE SQL TYPES FALSE");
            fail();
        } catch (SQLException e) {
            assertEquals("42507", e.getSQLState());
        }

        assertTrue(getValue("TYPES"));
    }

    private boolean getValue(String name) throws SQLException {

        String property = name.equals("CHARACTER LITERAL")
                          ? "char_literal"
                          : name.toLowerCase().replace(' ', '_');

        if (name.matches("REFERENCES|TYPES|NAMES|SIZE")) {
            property = "enforce_" + (name.equals("REFERENCES")
                                     ? "refs"
                                     : property);
        }

        return query("SELECT property_value FROM"
                     + " information_schema.system_properties WHERE"
                     + " property_name = 'sql." + property
                     + '\'').trim().equals("true");
    }

    /** a statement that was prepared before the change uses the new setting */
    public void testPreparedStatements() throws SQLException {

        s.execute("CREATE TABLE t(a VARCHAR(5), b INT)");
        s.execute("INSERT INTO t VALUES (NULL, 1), ('x', 2)");
        s.execute("CREATE VIEW v AS SELECT a || 'y' AS x, AVG(b) AS y FROM t"
                  + " GROUP BY a");
        s.execute("SET DATABASE SQL AVG SCALE 0");

        String sql = "SELECT CASE WHEN b = 1 THEN 'a' ELSE 'bc' END || '|', a"
                     + " || 'z' FROM t ORDER BY b";

        try (PreparedStatement ps = c.prepareStatement(sql);
                PreparedStatement avg = c.prepareStatement(
                    "SELECT AVG(b) FROM t")) {
            assertEquals("a | null bc| xz ", getRow(ps));
            assertEquals("1 ", getRow(avg));
            s.execute("SET DATABASE SQL CHARACTER LITERAL FALSE");
            s.execute("SET DATABASE SQL CONCAT NULLS FALSE");
            s.execute("SET DATABASE SQL AVG SCALE 2");
            assertEquals("a| z bc| xz ", getRow(ps));
            assertEquals("a| z \nbc| xz \n", query(sql));
            assertEquals("1.50 ", getRow(avg));
            assertEquals("y 1.00 \nxy 2.00 \n",
                         query("SELECT * FROM v ORDER BY y"));
        }
    }

    private static String getRow(PreparedStatement ps) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }
        }

        return sb.toString();
    }
}
