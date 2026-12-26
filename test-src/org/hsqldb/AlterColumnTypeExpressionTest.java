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
 * Changes the type of a column that is used in the expressions of generated
 * columns and CHECK constraints. The table is compared with one created with
 * the new type.
 */
@ForSubject(TableWorks.class)
public class AlterColumnTypeExpressionTest extends TestCase {

    private static final String[] strings = {
        "x || 'a'", "x || x", "CHAR_LENGTH(x)", "UPPER(x)", "TRIM(x)",
        "COALESCE(x, 'zz')", "REPLACE(x, 'a', 'bb')", "SUBSTRING(x FROM 2)",
        "CASE WHEN x > 'b' THEN x ELSE 'q' END", "NULLIF(x, 'abc')",
        "CAST(x AS CHAR(12))", "OCTET_LENGTH(x)", "LEFT(x, 2)",
        "f1(x)", "x LIKE 'a%'", "REVERSE(x)", "x"
    };
    private static final String[] numbers = {
        "x", "x * 2", "x + 1", "x / 3", "x * x", "ABS(x)", "MOD(x, 7)",
        "COALESCE(x, 0)", "-x", "CASE WHEN x > 2 THEN x ELSE 0 END", "f2(x)",
        "ROUND(x, 1)", "FLOOR(x)", "x > 2", "CAST(x AS VARCHAR(50)) || 'a'"
    };
    private static final String[] times = {
        "x", "EXTRACT(HOUR FROM x)", "x + INTERVAL '1' DAY",
        "x > TIMESTAMP '2020-01-01 00:00:00'", "CAST(x AS DATE)",
        "COALESCE(x, x)",
        "EXTRACT(DAY FROM x)", "TRUNC(x, 'MM')",
        "CAST(x AS VARCHAR(50)) || 'a'"
    };
    private static final String[] texts = {
        "x", "COALESCE(x, x)", "CAST(x AS VARCHAR(50)) || 'a'",
        "CHAR_LENGTH(CAST(x AS VARCHAR(50)))"
    };
    private static final String[] binaries = {
        "x || X'01'", "OCTET_LENGTH(x)", "x", "SUBSTRING(x FROM 2)",
        "COALESCE(x, X'09')", "x > X'02'"
    };

    /** old and new type, a value for the new type, and the old values */
    private static final Object[][] changes = {
        {
            strings, "VARCHAR(3)", "VARCHAR(8)", "'abcdefgh'", "'abc'", "'a '",
            "''", "NULL", "'b'"
        }, {
            strings, "VARCHAR(3)", "CHAR(8)", "'abcdefgh'", "'abc'", "'a '",
            "''", "NULL"
        }, {
            strings, "CHAR(3)", "CHAR(8)", "'abcdefgh'", "'abc'", "'a'", "NULL"
        }, {
            strings, "CHAR(3)", "VARCHAR(8)", "'abcdefgh'", "'abc'", "'a'",
            "NULL"
        }, {
            strings, "VARCHAR(8)", "VARCHAR(3)", "'ab'", "'abc'", "'a '", "NULL"
        }, {
            strings, "VARCHAR(8)", "INTEGER", "1234567", "'12'", "' 3 '", "NULL"
        }, {
            strings, "VARCHAR(8)", "VARCHAR_IGNORECASE(8)", "'ABCDEFG'",
            "'abc'", "'B'", "NULL"
        }, {
            numbers, "INTEGER", "BIGINT", "12345678901", "1", "7", "NULL"
        }, {
            numbers, "INTEGER", "SMALLINT", "12345", "1", "7", "NULL"
        }, {
            numbers, "INTEGER", "DECIMAL(12, 2)", "1234567890.25", "1", "7",
            "NULL"
        }, {
            numbers, "INTEGER", "DOUBLE", "1.25E10", "1", "7", "NULL"
        }, {
            numbers, "INTEGER", "VARCHAR(12)", "'1234567890'", "1", "7",
            "NULL"
        }, {
            numbers, "DECIMAL(6, 2)", "DECIMAL(10, 2)", "12345678.25", "1.26",
            "2.51", "NULL"
        }, {
            numbers, "DECIMAL(6, 2)", "DECIMAL(10, 1)", "123456789.2", "1.26",
            "2.51", "NULL"
        }, {
            numbers, "DECIMAL(6, 2)", "DECIMAL(10, 4)", "123456.7891", "1.26",
            "2.51", "NULL"
        }, {
            numbers, "DECIMAL(6, 2)", "BIGINT", "123456789", "1.26", "2.51",
            "NULL"
        }, {
            times, "TIMESTAMP(0)", "TIMESTAMP(3)",
            "TIMESTAMP '2020-05-06 07:08:09.123'",
            "TIMESTAMP '2020-01-02 10:11:12'", "NULL"
        }, {
            times, "TIMESTAMP(3)", "TIMESTAMP(0)",
            "TIMESTAMP '2020-05-06 07:08:09'",
            "TIMESTAMP '2020-01-02 10:11:12.345'", "NULL"
        }, {
            times, "TIMESTAMP(3)", "DATE", "DATE '2020-05-06'",
            "TIMESTAMP '2020-01-02 10:11:12.345'", "NULL"
        }, {
            times, "DATE", "TIMESTAMP(0)", "TIMESTAMP '2020-05-06 07:08:09'",
            "DATE '2020-01-02'", "NULL"
        }, {
            texts, "TIMESTAMP(3)", "VARCHAR(40)", "'2020-05-06 07:08:09'",
            "TIMESTAMP '2020-01-02 10:11:12.345'", "NULL"
        }, {
            binaries, "VARBINARY(3)", "VARBINARY(8)", "X'0102030405060708'",
            "X'010203'", "X'01'", "X''", "NULL"
        }, {
            binaries, "BINARY(3)", "BINARY(8)", "X'0102030405060708'",
            "X'010203'", "X'01'", "NULL"
        }
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("altertypeexpression").toFile();
        open();
        execute("CREATE FUNCTION f1(a VARCHAR(20)) RETURNS VARCHAR(20)"
                + " DETERMINISTIC CONTAINS SQL RETURN a || 'f'",
                "CREATE FUNCTION f2(a DECIMAL(20, 5)) RETURNS DECIMAL(20, 5)"
                + " DETERMINISTIC CONTAINS SQL RETURN a + 1");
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

    private String getState(String sql) {

        try {
            st.execute(sql);

            return "00000";
        } catch (SQLException e) {
            return e.getSQLState();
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

    private String getTable(String type, String name, Object columnType,
                            String expression) {
        return "CREATE " + type + " TABLE " + name
               + "(id INT PRIMARY KEY, x " + columnType + ", g VARCHAR(100)"
               + " GENERATED ALWAYS AS (CAST(" + expression
               + " AS VARCHAR(100))))";
    }

    /**
     * Changes the type in a table with one generated column.
     *
     * @param allRows whether the rows inserted before the change are compared
     * @return false if the expression can't be used for one of the types
     */
    private boolean check(String type, Object[] change, String expression,
                          boolean allRows, boolean view) throws SQLException {

        String message = type + ' ' + change[1] + " to " + change[2] + ' '
                         + expression;
        String alter = "ALTER TABLE t ALTER COLUMN x SET DATA TYPE "
                       + change[2];

        if (!getState(getTable(type, "t", change[1], expression)).equals(
                "00000")) {
            return false;
        }

        for (int i = 4; i < change.length; i++) {
            execute("INSERT INTO t(id, x) VALUES (" + (i * 10) + ", "
                    + change[i] + ")");
        }

        if (view) {
            execute("CREATE VIEW v AS SELECT id, g FROM t");
        }

        String rows = rows("SELECT * FROM t ORDER BY id");

        if (getState(getTable(type, "e", change[2], expression)).equals(
                "00000")) {
            execute(alter,
                    "INSERT INTO e(id, x) SELECT id, x FROM t");

            // new rows, and old ones that are updated
            for (String table : new String[]{ "t", "e" }) {
                execute("INSERT INTO " + table + "(id, x) VALUES (1, "
                        + change[3] + ")",
                        "INSERT INTO " + table + "(id, x) VALUES (2, NULL)",
                        "UPDATE " + table + " SET x = " + change[3]
                        + " WHERE id = 40");
            }

            String condition = allRows ? "" : " WHERE id <= 40";

            assertEquals(message,
                         rows("SELECT * FROM e" + condition + " ORDER BY id"),
                         rows("SELECT * FROM t" + condition + " ORDER BY id"));

            if (view) {
                assertEquals(message,
                             rows("SELECT id, g FROM e" + condition
                                  + " ORDER BY id"),
                             rows("SELECT * FROM v" + condition
                                  + " ORDER BY id"));
            }

            execute("DROP TABLE e");
        } else {
            assertEquals(message, "42502", getState(alter));
            assertEquals(message, rows, rows("SELECT * FROM t ORDER BY id"));

            // the expression is still that of the old type
            execute("INSERT INTO t(id, x) SELECT id + 1, x FROM t");
            assertEquals(message,
                         rows("SELECT x, g FROM t WHERE MOD(id, 10) = 0"
                              + " ORDER BY id"),
                         rows("SELECT x, g FROM t WHERE MOD(id, 10) = 1"
                              + " ORDER BY id"));
        }

        if (view) {
            execute("DROP VIEW v");
        }

        execute("DROP TABLE t");

        return true;
    }

    private void check(String type, boolean allRows,
                       boolean view) throws SQLException {

        int count = 0;

        for (Object[] change : changes) {
            for (String expression : (String[]) change[0]) {
                if (check(type, change, expression, allRows, view)) {
                    count++;
                }
            }
        }

        assertTrue(count + " tests", count > 220);
    }

    public void testNewRows() throws SQLException {
        check("MEMORY", false, false);
        check("CACHED", false, true);
    }

    /** the expression can't be compiled with the new type */
    public void testInvalid() throws SQLException {

        execute("CREATE CACHED TABLE t(id INT PRIMARY KEY, d DECIMAL(5, 2),"
                + " e DECIMAL(20, 6) GENERATED ALWAYS AS (d / 4), y DATE,"
                + " z INT GENERATED ALWAYS AS (EXTRACT(YEAR FROM y)))",
                "INSERT INTO t(id, d, y) VALUES (1, 1, DATE '2020-01-02')");

        for (String mode : new String[]{ "", "SHUTDOWN", "SHUTDOWN SCRIPT" }) {
            if (!mode.isEmpty()) {
                execute(mode);
                open();
            }

            for (String sql : new String[] {
                "ALTER TABLE t ALTER COLUMN d SET DATA TYPE VARCHAR(10)",
                "ALTER TABLE t ALTER COLUMN d VARCHAR(10)",
                "ALTER TABLE t ALTER COLUMN y SET DATA TYPE VARCHAR(20)"
            }) {
                assertEquals(sql, "42502", getState(sql));
                assertEquals(sql, "1 1.00 0.250000 2020-01-02 2020|",
                             rows("SELECT * FROM t"));
                execute("INSERT INTO t(id, d, y) VALUES (2, 2, y'2021-01-02')"
                        .replace("y'", "DATE '"));
                assertEquals(sql, "2 2.00 0.500000 2021-01-02 2021|",
                             rows("SELECT * FROM t WHERE id = 2"));
                execute("DELETE FROM t WHERE id = 2");
            }
        }

        // no rows
        execute("DELETE FROM t");
        assertEquals("42502",
                     getState("ALTER TABLE t ALTER COLUMN d SET DATA TYPE"
                              + " VARCHAR(10)"));
        execute("ALTER TABLE t DROP COLUMN e",
                "ALTER TABLE t ALTER COLUMN d SET DATA TYPE VARCHAR(10)",
                "INSERT INTO t(id, d) VALUES (1, 'text')");
        assertEquals("1 text null null|", rows("SELECT * FROM t"));
    }

    /** a longer type of a column that is used in CHECK constraints */
    public void testCheckConstraint() throws SQLException {

        String[][] tests = {
            { "VARCHAR(3)", "VARCHAR(8)", "'abcdefgh'", "'abc'", "'q'",
              "'a'", "'qqqqqqqq'", "x || 'a' <> 'qa'",
              "COALESCE(x, y) <> 'q'", "CAST(x AS VARCHAR(9)) <> 'q'",
              "CHAR_LENGTH(x) > 1", "x || y || x <> 'q'",
              "x <> 'q' OR y = 'z'", "REPLACE(x, 'q', '') <> ''",
              "f1(x) <> 'qf'", "x IN ('a', 'abc', 'abcdefgh')",
              "x LIKE 'a%'" },
            { "DECIMAL(4, 2)", "DECIMAL(8, 2)", "123456.25", "1.25", "0",
              "-1", "999999.99", "x > 0", "x * 2 > 1", "x / 3 > 0.2",
              "ABS(x) > 0", "COALESCE(x, 0) + 1 > 1", "MOD(x, 5) > 0",
              "f2(x) > 1" },
            { "TIMESTAMP(0)", "TIMESTAMP(3)",
              "TIMESTAMP '2020-05-06 07:08:09.123'",
              "TIMESTAMP '2020-01-02 10:11:12'",
              "TIMESTAMP '2019-01-02 10:11:12.999'", "x > DATE '2020-01-01'",
              "x + INTERVAL '1' DAY > DATE '2020-01-01'",
              "EXTRACT(SECOND FROM x) > 9.1" },
            { "VARBINARY(3)", "VARBINARY(8)", "X'0102030405060708'",
              "X'010203'", "X'00'", "X''", "x || X'01' > X'01'",
              "OCTET_LENGTH(x) > 1", "SUBSTRING(x FROM 2) > X'01'" }
        };

        for (String[] test : tests) {
            for (int i = 3; i < test.length; i++) {
                if (test[i].indexOf('x') < 0) {
                    continue;
                }

                String message = test[0] + " to " + test[1] + ' ' + test[i];

                execute("CREATE TABLE t(id INT IDENTITY, x " + test[0]
                        + ", y VARCHAR(3), CONSTRAINT c CHECK (" + test[i]
                        + "))",
                        "CREATE TABLE e(id INT IDENTITY, x " + test[1]
                        + ", y VARCHAR(3), CONSTRAINT ce CHECK (" + test[i]
                        + "))",
                        "ALTER TABLE t ALTER COLUMN x SET DATA TYPE "
                        + test[1]);

                for (int j = 2; j < test.length && test[j].indexOf('x') < 0;
                        j++) {
                    for (String y : new String[]{ "NULL", "'z'" }) {
                        String values = "(x, y) VALUES (" + test[j] + ", " + y
                                        + ")";
                        String state = getState("INSERT INTO e" + values);

                        assertTrue(message + values + state,
                                   state.equals("00000")
                                   || state.equals("23513"));
                        assertEquals(message + ' ' + values, state,
                                     getState("INSERT INTO t" + values));
                    }
                }

                assertEquals(message, rows("SELECT x, y FROM e ORDER BY x, y"),
                             rows("SELECT x, y FROM t ORDER BY x, y"));
                execute("DROP TABLE t", "DROP TABLE e");
            }
        }
    }
}
