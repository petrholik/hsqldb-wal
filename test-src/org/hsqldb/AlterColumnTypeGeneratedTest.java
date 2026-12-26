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
 * The values of generated columns are computed again when the type of a column
 * that they use is changed. The indexes and constraints on them must be those
 * of the new values, also after the database is opened again.
 */
@ForSubject(TableWorks.class)
public class AlterColumnTypeGeneratedTest extends TestCase {

    /** old and new type, expression, type of the generated column, values */
    private static final String[][] changes = {
        {
            "DECIMAL(10, 2)", "DECIMAL(10, 1)", "x * 2", "DECIMAL(12, 2)",
            "1.26", "2.51", "7.04", "NULL"
        }, {
            "DECIMAL(6, 2)", "DECIMAL(10, 4)", "x / 3", "DECIMAL(20, 8)", "1",
            "5", "7.04", "NULL"
        }, {
            "TIMESTAMP(0)", "TIMESTAMP(3)", "CAST(x AS VARCHAR(40))",
            "VARCHAR(40)", "TIMESTAMP '2020-01-02 10:11:12'",
            "TIMESTAMP '2021-01-02 10:11:12'", "NULL"
        }, {
            "TIMESTAMP(3)", "TIMESTAMP(0)", "EXTRACT(SECOND FROM x)",
            "DECIMAL(10, 3)", "TIMESTAMP '2020-01-02 10:11:12.345'",
            "TIMESTAMP '2021-01-02 10:11:14.999'", "NULL"
        }, {
            "TIMESTAMP(0)", "DATE", "EXTRACT(DAY FROM x) || '/'",
            "VARCHAR(10)", "TIMESTAMP '2020-01-02 10:11:12'",
            "TIMESTAMP '2021-01-03 10:11:12'", "NULL"
        }, {
            "VARCHAR(5)", "CHAR(8)", "CHAR_LENGTH(x)", "INT", "'a'", "NULL"
        }, {
            "VARCHAR(5)", "VARCHAR_IGNORECASE(5)",
            "CASE WHEN x = 'abc' THEN x || '=' ELSE x END", "VARCHAR(10)",
            "'abc'", "'ABC'", "'b'", "NULL"
        }, {
            "VARCHAR(5)", "INT", "CAST(x AS VARCHAR(9))", "VARCHAR(10)",
            "' 1 '", "'02'", "'-3'", "NULL"
        }, {
            "INT", "DOUBLE", "CAST(x AS VARCHAR(20))", "VARCHAR(20)", "1",
            "20", "-3", "NULL"
        }, {
            "VARBINARY(3)", "BINARY(4)", "x || X'01'", "VARBINARY(9)",
            "X'01'", "X'010203'", "NULL"
        }, {
            "INT", "BIGINT", "x + 1", "BIGINT", "1", "20", "-3", "NULL"
        }, {
            "VARCHAR(5)", "VARCHAR(50)", "x || 'a'", "VARCHAR(51)", "'abc'",
            "'ABC'", "NULL"
        }
    };
    private static final String[] types = {
        "MEMORY", "CACHED", "GLOBAL TEMPORARY"
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("altertypegenerated").toFile();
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

    private void refuse(String state, String sql) {

        try {
            st.execute(sql);
        } catch (SQLException e) {
            assertEquals(sql + ' ' + e.getMessage(), state, e.getSQLState());

            return;
        }

        fail(sql);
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

    private void create(String type, String name, String columnType,
                        String[] change) throws SQLException {

        String options = type.contains("TEMP") ? " ON COMMIT PRESERVE ROWS"
                                               : "";

        execute("CREATE " + type + " TABLE " + name + "(id INT PRIMARY KEY,"
                + " g " + change[3] + " GENERATED ALWAYS AS (" + change[2]
                + "), x " + columnType + ", o INT DEFAULT 5, h VARCHAR(60)"
                + " GENERATED ALWAYS AS (o || '-' || COALESCE(CAST(x AS"
                + " VARCHAR(50)), 'none')), i INT GENERATED ALWAYS AS (o + 1))"
                + options,
                "CREATE INDEX " + name + "g ON " + name + "(g)",
                "CREATE INDEX " + name + "h ON " + name + "(h, x)",
                "CREATE INDEX " + name + "i ON " + name + "(i, o)");
    }

    /** the rows are those of a new table, and are found by the indexes */
    private void checkRows(String message, String type,
                           String[] change) throws SQLException {

        create(type, "e", change[1], change);
        execute("INSERT INTO e(id, x) SELECT id, x FROM t");

        String rows = rows("SELECT * FROM e ORDER BY id");

        assertEquals(message, rows, rows("SELECT * FROM t ORDER BY id"));

        for (String column : new String[]{ "g", "h", "i", "x" }) {
            assertEquals(message + column, rows,
                         rows("SELECT t.* FROM e LEFT JOIN t ON t." + column
                              + " = e." + column + " AND t.id = e.id OR t."
                              + column + " IS NULL AND e." + column
                              + " IS NULL AND t.id = e.id ORDER BY e.id"));
            assertEquals(message + column,
                         rows("SELECT id, " + column + " FROM e WHERE "
                              + column + " IS NOT NULL ORDER BY " + column
                              + ", id"),
                         rows("SELECT id, " + column + " FROM t WHERE "
                              + column + " IS NOT NULL ORDER BY " + column
                              + ", id"));
        }

        execute("DROP TABLE e");
    }

    private void insert(String[] change) throws SQLException {

        for (int i = 4; i < change.length; i++) {
            execute("INSERT INTO t(id, x) VALUES (" + i + ", " + change[i]
                    + ")");
        }
    }

    private void check(String type, String mode) throws SQLException {

        for (String[] change : changes) {
            String message = type + ' ' + change[0] + " to " + change[1] + ' '
                             + change[2] + ' ' + mode;

            create(type, "t", change[0], change);
            insert(change);
            execute("ALTER TABLE t ALTER COLUMN x SET DATA TYPE " + change[1]);

            if (mode != null) {
                execute(mode);
                open();
            }

            checkRows(message, type, change);

            // the rows can be changed and removed
            execute("UPDATE t SET o = 6 WHERE id = 4",
                    "DELETE FROM t WHERE id = 5",
                    "INSERT INTO t(id, x) SELECT 5, x FROM t WHERE id = 4",
                    "UPDATE t SET o = 5");
            checkRows(message, type, change);
            execute("DELETE FROM t WHERE g IS NOT NULL OR g IS NULL");
            assertEquals(message, "", rows("SELECT * FROM t"));
            execute("DROP TABLE t");
        }
    }

    public void testValues() throws SQLException {

        for (String type : types) {
            check(type, null);
        }

        execute("SET DATABASE TRANSACTION CONTROL MVLOCKS");
        check("CACHED", null);
        execute("SET DATABASE TRANSACTION CONTROL MVCC");
        check("MEMORY", null);
    }

    public void testReopenLog() throws SQLException {
        check("MEMORY", "SHUTDOWN IMMEDIATELY");
        check("CACHED", "SHUTDOWN IMMEDIATELY");
    }

    public void testReopen() throws SQLException {
        check("CACHED", "SHUTDOWN");
        check("CACHED", "SHUTDOWN SCRIPT");
        check("MEMORY", "SHUTDOWN COMPACT");
    }

    public void testTableSpaces() throws SQLException {

        execute("SET FILES SPACE TRUE");
        check("CACHED", null);
        check("CACHED", "SHUTDOWN IMMEDIATELY");
        check("CACHED", "SHUTDOWN");
    }

    /** the new values do not satisfy the constraints */
    public void testConstraints() throws SQLException {

        String[][] tests = {
            { "TIMESTAMP(3)", "TIMESTAMP(0)", "CAST(x AS VARCHAR(40))",
              "VARCHAR(40) UNIQUE", "23505",
              "TIMESTAMP '2020-01-02 10:11:12.1'",
              "TIMESTAMP '2020-01-02 10:11:12.2'" },
            { "TIMESTAMP(3)", "DATE", "EXTRACT(DAY FROM x) || CAST(x AS "
              + "VARCHAR(40))", "VARCHAR(40) UNIQUE", "23505",
              "TIMESTAMP '2020-01-02 10:11:12.1'",
              "TIMESTAMP '2020-01-02 11:11:12.1'" },
            { "VARCHAR(5)", "CHAR(8)", "CHAR_LENGTH(x)", "INT CHECK (g < 5)",
              "23513", "'a'", "'b'" },
            { "VARCHAR(5)", "VARCHAR_IGNORECASE(5)",
              "CASE WHEN x = 'abc' THEN x END",
              "VARCHAR(5) CHECK (g IS NULL)", "23513", "'ABC'", "'d'" },
            { "VARCHAR(5)", "VARCHAR_IGNORECASE(5)",
              "CASE WHEN x <> 'abc' THEN x END", "VARCHAR(5) NOT NULL",
              "23502", "'d'", "'ABC'" },
            { "TIMESTAMP(0)", "TIMESTAMP(6)", "CAST(x AS VARCHAR(40))",
              "VARCHAR(20)", "22001", "TIMESTAMP '2020-01-02 10:11:12'",
              "NULL" },
            { "DECIMAL(4, 1)", "INT", "10.0 / (x - 1)", "INT", "22012", "1.4",
              "5" }
        };

        for (String type : types) {
            for (String[] test : tests) {
                for (String key : new String[]{ "INT PRIMARY KEY", "INT" }) {
                    int i = (test[3] + " UNIQUE").indexOf(' ');

                    execute("CREATE " + type + " TABLE t(id " + key + ", x "
                            + test[0] + ", g " + test[3].substring(0, i)
                            + " GENERATED ALWAYS AS (" + test[2] + ")"
                            + test[3].substring(i) + ")"
                            + (type.contains("TEMP")
                               ? " ON COMMIT PRESERVE ROWS" : ""));
                    execute("INSERT INTO t(id, x) VALUES (1, " + test[5]
                            + "), (2, " + test[6] + ")");

                    String rows = rows("SELECT * FROM t ORDER BY id");
                    String sql = "ALTER TABLE t ALTER COLUMN x SET DATA TYPE "
                                 + test[1];

                    refuse(test[4], sql);
                    assertEquals(sql, rows,
                                 rows("SELECT * FROM t ORDER BY id"));
                    execute("INSERT INTO t(id, x) SELECT id + 2, NULL FROM t"
                            + " WHERE id = 1 AND 1 = "
                            + (test[4].equals("23502") ? 0 : 1),
                            "UPDATE t SET id = id",
                            "DELETE FROM t WHERE id = 3");
                    assertEquals(sql, rows,
                                 rows("SELECT * FROM t ORDER BY id"));

                    // without the row the type can be changed
                    execute("DELETE FROM t WHERE 'CHAR(8)' = '" + test[1]
                            + "' OR x = "
                            + test[test[4].equals("23502") ? 6 : 5], sql,
                            "DROP TABLE t");
                }
            }
        }
    }

    /** a generated column can be part of the key and of foreign keys */
    public void testKeys() throws SQLException {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            execute("CREATE " + type + " TABLE p(x TIMESTAMP(0), g VARCHAR(40)"
                    + " GENERATED ALWAYS AS (CAST(x AS VARCHAR(40))) PRIMARY"
                    + " KEY)",
                    "INSERT INTO p(x) VALUES TIMESTAMP '2020-01-02 10:11:12',"
                    + " TIMESTAMP '2020-01-03 10:11:12'",
                    "ALTER TABLE p ALTER COLUMN x SET DATA TYPE TIMESTAMP(3)");
            assertEquals("2020-01-02 10:11:12.000 2020-01-02 10:11:12.000|",
                         rows("SELECT * FROM p WHERE g ="
                              + " '2020-01-02 10:11:12.000'"));
            execute("CREATE " + type + " TABLE c(id INT, r VARCHAR(40)"
                    + " REFERENCES p, x TIMESTAMP(3), f VARCHAR(40) GENERATED"
                    + " ALWAYS AS (CAST(x AS VARCHAR(40))) REFERENCES p)",
                    "INSERT INTO c(id, r, x) VALUES (1,"
                    + " '2020-01-02 10:11:12.000',"
                    + " TIMESTAMP '2020-01-03 10:11:12.000')");

            String rows = rows("SELECT * FROM p, c ORDER BY g");

            for (String table : new String[]{ "p", "c" }) {
                for (String to : new String[] {
                    "TIMESTAMP(0)", "TIMESTAMP(6)", "DATE", "VARCHAR(40)"
                }) {
                    refuse("42533", "ALTER TABLE " + table + " ALTER COLUMN x"
                           + " SET DATA TYPE " + to);
                    assertEquals(rows, rows("SELECT * FROM p, c ORDER BY g"));
                }

                refuse(table.equals("p") ? "23504" : "23503",
                       "UPDATE " + table + " SET x = NOW() WHERE x"
                       + " = (SELECT MAX(x) FROM c)");
            }

            assertEquals(rows, rows("SELECT * FROM p, c ORDER BY g"));
            execute("DROP TABLE c", "DROP TABLE p");
        }
    }

    /** the values of the column stay the same, those of the other change */
    public void testKeyOfChangedColumn() throws SQLException {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            for (String mode : new String[]{ null, "SHUTDOWN IMMEDIATELY" }) {
                execute("CREATE " + type + " TABLE p(x TIMESTAMP(0) PRIMARY"
                        + " KEY, g VARCHAR(40) GENERATED ALWAYS AS (CAST(x AS"
                        + " VARCHAR(40))), CHECK (x > DATE '2000-01-01'))",
                        "INSERT INTO p(x) VALUES TIMESTAMP '2020-01-02"
                        + " 10:11:12', TIMESTAMP '2020-01-03 10:11:12'",
                        "CREATE " + type + " TABLE c(id INT, x TIMESTAMP(0)"
                        + " REFERENCES p, g VARCHAR(40) GENERATED ALWAYS AS"
                        + " (CAST(x AS VARCHAR(40))))",
                        "INSERT INTO c(id, x) SELECT 1, x FROM p",
                        "CREATE VIEW v AS SELECT p.g AS a, c.g AS b, p.x FROM p"
                        + " JOIN c USING (x)",
                        "ALTER TABLE c ALTER COLUMN x SET DATA TYPE"
                        + " TIMESTAMP(1)",
                        "ALTER TABLE p ALTER COLUMN x SET DATA TYPE"
                        + " TIMESTAMP(2)");

                if (mode != null) {
                    execute(mode);
                    open();
                }

                assertEquals("2020-01-02 10:11:12.00 2020-01-02 10:11:12.0"
                             + " 2020-01-02 10:11:12.00|"
                             + "2020-01-03 10:11:12.00 2020-01-03 10:11:12.0"
                             + " 2020-01-03 10:11:12.00|",
                             rows("SELECT a, b, x FROM v ORDER BY x"));
                refuse("23504", "DELETE FROM p WHERE g LIKE '%.00'");
                refuse("23503", "INSERT INTO c(id, x) VALUES (2, NOW())");
                refuse("23505", "INSERT INTO p(x) SELECT x FROM c");
                refuse("23513",
                       "INSERT INTO p(x) VALUES (DATE '1999-01-01')");
                execute("DELETE FROM c", "DELETE FROM p", "DROP VIEW v",
                        "DROP TABLE c", "DROP TABLE p");
            }
        }
    }

    /** LOBs and arrays are compared, and the old LOBs are not kept */
    public void testLobs() throws SQLException {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            for (String mode : new String[]{ null, "SHUTDOWN IMMEDIATELY",
                                             "SHUTDOWN SCRIPT" }) {
                execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, x"
                        + " VARCHAR(9), c CLOB GENERATED ALWAYS AS (CAST(x"
                        + " || CHAR_LENGTH(x) AS CLOB)), a VARCHAR(9) ARRAY"
                        + " GENERATED ALWAYS AS (ARRAY[x, 'a']), o CLOB)",
                        "INSERT INTO t(id, x, o) VALUES (1, 'one', 'o1'),"
                        + " (2, NULL, NULL), (3, 'three', 'o3')",
                        "ALTER TABLE t ALTER COLUMN x SET DATA TYPE"
                        + " VARCHAR(12)");

                String sql = "SELECT id, x, CAST(c AS VARCHAR(20)), a, CAST(o"
                             + " AS VARCHAR(20)) FROM t ORDER BY id";

                assertEquals("1 one one3 ARRAY['one','a'] o1|2 null null"
                             + " ARRAY[NULL,'a'] null|"
                             + "3 three three5 ARRAY['three','a'] o3|",
                             rows(sql));
                execute("ALTER TABLE t ALTER COLUMN x SET DATA TYPE CHAR(8)");

                if (mode != null) {
                    execute(mode);
                    open();
                }

                assertEquals("1 one      one     8 ARRAY['one     ','a']"
                             + " o1|2 null null ARRAY[NULL,'a'] null|3 three"
                             + "    three   8 ARRAY['three   ','a'] o3|",
                             rows(sql));

                // only the current values are left
                execute("CHECKPOINT");
                assertEquals("4|", rows("SELECT COUNT(*) FROM"
                             + " SYSTEM_LOBS.LOB_IDS WHERE LOB_USAGE_COUNT"
                             + " > 0"));
                execute("DROP TABLE t", "CHECKPOINT");
                assertEquals("0|", rows("SELECT COUNT(*) FROM"
                             + " SYSTEM_LOBS.LOB_IDS WHERE LOB_USAGE_COUNT"
                             + " > 0"));
            }
        }
    }

    /** the values depend on the time zone of the session */
    public void testTimeZone() throws SQLException {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            for (String mode : new String[]{ null, "SHUTDOWN IMMEDIATELY",
                                             "SHUTDOWN SCRIPT" }) {
                execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, x"
                        + " TIMESTAMP(0), g VARCHAR(50) GENERATED ALWAYS AS"
                        + " (CAST(CAST(x AS TIMESTAMP(0) WITH TIME ZONE) AS"
                        + " VARCHAR(50))))",
                        "SET TIME ZONE INTERVAL '5:00' HOUR TO MINUTE",
                        "INSERT INTO t(id, x) VALUES (1,"
                        + " TIMESTAMP '2020-01-02 10:11:12')",
                        "SET TIME ZONE INTERVAL '-3:00' HOUR TO MINUTE",
                        "ALTER TABLE t ALTER COLUMN x SET DATA TYPE"
                        + " TIMESTAMP(2)");

                String rows = rows("SELECT id, g FROM t");

                assertTrue(rows, rows.contains("-3:00")
                                 && !rows.contains("+5:00"));

                if (mode != null) {
                    execute(mode);
                    open();
                }

                assertEquals(type + mode, rows, rows("SELECT id, g FROM t"));
                execute("DROP TABLE t");
            }
        }
    }

    /** the converted column is an identity */
    public void testIdentity() throws SQLException {

        for (String type : types) {
            execute("CREATE " + type + " TABLE t(id SMALLINT GENERATED BY"
                    + " DEFAULT AS IDENTITY PRIMARY KEY, g DECIMAL(30, 15)"
                    + " GENERATED ALWAYS AS (id / 3.0), v INT)"
                    + (type.contains("TEMP") ? " ON COMMIT PRESERVE ROWS"
                                             : ""),
                    "INSERT INTO t(v) VALUES (1), (2), (3)",
                    "ALTER TABLE t ALTER COLUMN id SET DATA TYPE BIGINT",
                    "INSERT INTO t(v) VALUES (4)");
            assertEquals("0 1|1 2|2 3|3 4|",
                         rows("SELECT id, v FROM t ORDER BY id"));
            assertEquals("4|",
                         rows("SELECT COUNT(*) FROM t WHERE g ="
                              + " CAST(id / 3.0 AS DECIMAL(30, 15))"));
            execute("DROP TABLE t");
        }
    }

    public void testSystemVersioned() throws SQLException {

        execute("CREATE TABLE t(id INT PRIMARY KEY, x TIMESTAMP(0), g"
                + " VARCHAR(40) GENERATED ALWAYS AS (CAST(x AS VARCHAR(40))),"
                + " s TIMESTAMP GENERATED ALWAYS AS ROW START, e TIMESTAMP"
                + " GENERATED ALWAYS AS ROW END, PERIOD FOR SYSTEM_TIME (s, e))"
                + " WITH SYSTEM VERSIONING",
                "INSERT INTO t(id, x) VALUES (1,"
                + " TIMESTAMP '2020-01-02 10:11:12')",
                "UPDATE t SET x = TIMESTAMP '2021-01-02 10:11:12'",
                "ALTER TABLE t ALTER COLUMN x SET DATA TYPE TIMESTAMP(1)");

        for (int i = 0; i < 2; i++) {
            assertEquals("2021-01-02 10:11:12.0|", rows("SELECT g FROM t"));
            assertEquals("2020-01-02 10:11:12.0|2021-01-02 10:11:12.0|",
                         rows("SELECT g FROM t FOR SYSTEM_TIME FROM DATE"
                              + " '1999-01-01' TO DATE '2999-01-01'"
                              + " ORDER BY g"));
            execute("SHUTDOWN IMMEDIATELY");
            open();
        }
    }
}
