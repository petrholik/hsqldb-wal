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

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Arrays whose elements have different types are compared the same as the
 * elements are, or refused. The comparison failed with an internal error.
 */
@ForSubject(ExpressionLogical.class)
public class ArrayComparisonTest extends TestCase {

    /** type and value of the columns, the name is c + the index */
    private static final String[][] COLUMNS = {
        { "INTEGER", "1" }, { "BIGINT", "1" }, { "DECIMAL(5,2)", "1" },
        { "DECIMAL(5,2)", "1.5" }, { "DOUBLE", "1" },
        { "VARCHAR(40)", "'1'" }, { "CHAR(3)", "'1'" },
        { "VARCHAR(40)", "'true'" }, { "VARCHAR(40)", "'2020-01-01'" },
        { "VARCHAR(40)", "'2020-01-01 00:00:00'" },
        { "VARCHAR(40)", "'01:02:03'" }, { "VARCHAR(40)", "'text'" },
        { "BOOLEAN", "TRUE" }, { "BIT(1)", "B'1'" },
        { "BIT VARYING(4)", "B'1'" }, { "VARBINARY(3)", "X'01'" },
        { "BINARY(3)", "X'01'" }, { "DATE", "DATE '2020-01-01'" },
        { "TIMESTAMP(0)", "TIMESTAMP '2020-01-01 00:00:00'" },
        { "TIMESTAMP(0)", "TIMESTAMP '2020-01-01 01:00:00'" },
        { "TIMESTAMP(0) WITH TIME ZONE",
          "TIMESTAMP '2020-01-01 00:00:00+0:00'" },
        { "TIME(0)", "TIME '01:02:03'" },
        { "TIME(0) WITH TIME ZONE", "TIME '01:02:03+0:00'" },
        { "INTERVAL DAY", "INTERVAL '1' DAY" },
        { "INTERVAL HOUR", "INTERVAL '24' HOUR" },
        { "INTERVAL YEAR", "INTERVAL '1' YEAR" },
        { "UUID", "CAST('01020304-0000-0000-0000-000000000001' AS UUID)" }
    };

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:arraycomparison",
                                        "SA", "");
        s = c.createStatement();

        s.execute("SET TIME ZONE INTERVAL '2:00' HOUR TO MINUTE");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private void createTable() throws SQLException {

        StringBuilder columns = new StringBuilder("id INT PRIMARY KEY");
        StringBuilder values  = new StringBuilder("1");

        for (int i = 0; i < COLUMNS.length; i++) {
            columns.append(", c").append(i).append(' ').append(COLUMNS[i][0]);
            columns.append(", a").append(i).append(' ').append(COLUMNS[i][0]);
            columns.append(" ARRAY");
            values.append(", ").append(COLUMNS[i][1]);
            values.append(", ARRAY[").append(COLUMNS[i][1]).append(']');
        }

        s.execute("CREATE TABLE t(" + columns + ")");
        s.execute("INSERT INTO t VALUES (" + values + ")");
    }

    /** returns the value or the SQL state */
    private String get(String sql) {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    if (sb.length() > 0) {
                        sb.append(' ');
                    }

                    sb.append(rs.getString(i));
                }
            }
        } catch (SQLException e) {
            assertFalse(sql + " " + e, "S1000".equals(e.getSQLState()));

            return e.getSQLState();
        }

        return sb.toString().trim();
    }

    private static String condition(String condition) {
        return "SELECT CASE WHEN " + condition
               + " THEN 'yes' ELSE 'no' END FROM t";
    }

    /** all pairs of types give the result of the comparison of the elements */
    public void testAllTypes() throws SQLException {

        createTable();

        int equal   = 0;
        int refused = 0;

        for (int i = 0; i < COLUMNS.length; i++) {
            for (int j = 0; j < COLUMNS.length; j++) {
                String names  = COLUMNS[i][0] + " " + COLUMNS[i][1] + " / "
                                + COLUMNS[j][0] + " " + COLUMNS[j][1];
                String single = get(condition("c" + i + " = c" + j));
                String array  = get(condition("a" + i + " = a" + j));

                assertEquals(names, single, array);
                assertEquals(names, single,
                             get(condition("ARRAY[c" + i + "] = a" + j)));
                assertEquals(names, single,
                             get(condition("ARRAY[a" + i + "] = ARRAY[a" + j
                                           + "]")));
                assertEquals(names, negate(single),
                             get(condition("a" + i + " <> a" + j)));
                assertEquals(names, negate(single),
                             get(condition("NOT a" + i + " = a" + j)));
                assertEquals(names, single,
                             get(condition("ARRAY[c" + i + ", c" + i
                                           + "] = ARRAY[c" + j + ", c" + j
                                           + "]")));

                if ("yes".equals(array)) {
                    equal++;

                    assertEquals(names, "1", get("SELECT x.id FROM t x JOIN t"
                                                 + " y ON x.a" + i + " = y.a"
                                                 + j));
                } else if (!"no".equals(array)) {
                    refused++;
                }

                // rows and lists do not convert the values
                String row = get(condition("(c" + i + ", 1) = (c" + j
                                           + ", 1)"));

                assertEquals(names, row,
                             get(condition("(a" + i + ", 1) = (a" + j
                                           + ", 1)")));

                String in = get(condition("c" + i + " IN (SELECT c" + j
                                          + " FROM t)"));

                assertEquals(names, in,
                             get(condition("a" + i + " IN (SELECT a" + j
                                           + " FROM t)")));
                assertEquals(names, in,
                             get(condition("a" + i + " = ANY (SELECT a" + j
                                           + " FROM t)")));
                assertEquals(names, negate(in),
                             get(condition("a" + i + " <> ALL (SELECT a" + j
                                           + " FROM t)")));
            }
        }

        assertTrue("" + equal, equal > 60);
        assertTrue("" + refused, refused > 100);
    }

    private static String negate(String value) {
        return "yes".equals(value)
               ? "no"
               : "no".equals(value)
                 ? "yes"
                 : value;
    }

    /** the number of elements, nulls and the depth of nested arrays */
    public void testValues() throws SQLException {

        s.execute("CREATE TABLE t(id INT, i INT ARRAY, v VARCHAR(5) ARRAY, n"
                  + " INT ARRAY ARRAY, w VARCHAR(5) ARRAY ARRAY)");
        s.execute("INSERT INTO t VALUES (1, ARRAY[1, 2], ARRAY['1', '2'],"
                  + " ARRAY[ARRAY[1, 2], ARRAY[3]], ARRAY[ARRAY['1', '2'],"
                  + " ARRAY['3']])");

        String[][] conditions = {
            { "i = v", "yes" }, { "v = i", "yes" }, { "i <> v", "no" },
            { "i = ARRAY['1', '02']", "yes" }, { "i = ARRAY['1']", "no" },
            { "i = ARRAY['1', '2', '3']", "no" }, { "i = ARRAY[]", "no" },
            { "ARRAY[] = v", "no" }, { "ARRAY[] = ARRAY[]", "yes" },
            { "i = ARRAY['2', '1']", "no" }, { "n = w", "yes" },
            { "w = n", "yes" }, { "w <> n", "no" },
            { "n = ARRAY[ARRAY['1', '2']]", "no" }, { "i IN (v)", "42562" },
            { "i IN (ARRAY['5'], v)", "42562" }, { "i = n", "42562" },
            { "n = i", "42562" }, { "n = v", "42562" }, { "i = 1", "42562" },
            { "1 = i", "42562" }, { "i = '1'", "42562" },
            { "i < v", "42534" }, { "(i, 1) = (n, 1)", "42562" },
            { "n IN (SELECT i FROM t)", "42563" },
            { "i = ARRAY['x', '2']", "22018" },
            { "i = CAST(NULL AS VARCHAR(5) ARRAY)", "no" },
            { "NOT i = CAST(NULL AS VARCHAR(5) ARRAY)", "no" },
            { "i = NULL", "no" }, { "(i, 1) = (ARRAY[], 1)", "no" },
            { "i IN (SELECT ARRAY[] FROM t)", "no" },
            { "i = ANY (VALUES (ARRAY[1.0, 2.0]))", "yes" }
        };

        for (String[] row : conditions) {
            assertEquals(row[0], row[1], get(condition(row[0])));
        }

        assertEquals("1", get("SELECT CASE i WHEN v THEN 1 ELSE 2 END FROM t"));
        assertEquals("null", get("SELECT NULLIF(i, v) FROM t"));
        assertEquals("ARRAY[1,2]",
                     get("SELECT NULLIF(i, ARRAY['1', '3']) FROM t"));
        assertEquals("1", get("SELECT COUNT(*) FROM t WHERE v = i"));

        s.execute("UPDATE t SET id = 2 WHERE i = v AND w = n");
        assertEquals("2", get("SELECT id FROM t"));
        s.execute("DELETE FROM t WHERE i <> v");
        assertEquals("2", get("SELECT id FROM t"));

        s.execute("SET DATABASE SQL TYPES TRUE");
        assertEquals("42562", get(condition("i = v")));
        assertEquals("yes", get(condition("i = i AND i = ARRAY[1.0, 2.0]")));
    }

    /** the referencing column of a foreign key must have the same type */
    public void testForeignKey() throws SQLException {

        s.execute("CREATE TABLE p(i INT ARRAY UNIQUE)");
        s.execute("INSERT INTO p VALUES (ARRAY[1, 2])");
        s.execute("CREATE TABLE f(i INT ARRAY REFERENCES p(i))");
        s.execute("INSERT INTO f VALUES (ARRAY[1, 2]), (NULL)");

        try {
            s.execute("INSERT INTO f VALUES (ARRAY[1])");
            fail();
        } catch (SQLException e) {
            assertEquals("23503", e.getSQLState());
        }

        for (String type : new String[]{ "VARCHAR(5) ARRAY", "INT ARRAY ARRAY",
                                         "DATE ARRAY", "INT" }) {
            try {
                s.execute("CREATE TABLE g(x " + type + " REFERENCES p(i))");
                fail(type);
            } catch (SQLException e) {
                assertEquals(type + e, "42562", e.getSQLState());
            }
        }
    }

    /** definitions with such a comparison, of an older version too */
    public void testDefinitions() throws Exception {

        File dir = Files.createTempDirectory("arraycomparison").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            try (Connection file = DriverManager.getConnection(url, "SA", "");
                    Statement fs = file.createStatement()) {
                fs.execute("CREATE TABLE t(i INT ARRAY, v VARCHAR(5) ARRAY, n"
                           + " INT ARRAY ARRAY, z INT ARRAY, u VARCHAR(5)"
                           + " ARRAY UNIQUE, b INT GENERATED ALWAYS AS (CASE"
                           + " WHEN i = v THEN 1 ELSE 2 END), CHECK (i = v OR i"
                           + " = ARRAY[5]))");
                fs.execute("INSERT INTO t(i, v, n, z) VALUES (ARRAY[1],"
                           + " ARRAY['1'], ARRAY[ARRAY[1]], ARRAY[1])");
                fs.execute("CREATE VIEW ok AS SELECT i FROM t WHERE i = v");
                fs.execute("CREATE VIEW x1 AS SELECT i FROM t WHERE i = z");
                fs.execute("CREATE VIEW x2 AS SELECT i FROM t WHERE (i, 1) ="
                           + " (z, 1)");
                fs.execute("CREATE VIEW x3 AS SELECT i FROM t WHERE i IN"
                           + " (SELECT z FROM t)");
                fs.execute("CREATE TABLE p(z INT ARRAY UNIQUE)");
                fs.execute("CREATE TABLE f(z INT ARRAY REFERENCES p(z))");
                fs.execute("SHUTDOWN");
            }

            // these comparisons are refused now
            File   script = new File(dir, "db.script");
            String text   = new String(Files.readAllBytes(script.toPath()),
                                       "ISO-8859-1");
            String changed = text.replace("I=Z", "I=N")
                                 .replace("(I,1)=(Z,1)", "(I,1)=(N,1)")
                                 .replace("SELECT Z FROM", "SELECT N FROM")
                                 .replace("F(Z INTEGER ARRAY",
                                          "F(Z VARCHAR(5) ARRAY");

            assertEquals(changed,
                         text.length() + "VARCHAR(5)".length()
                         - "INTEGER".length(), changed.length());
            assertTrue(changed, changed.contains("I=N"));
            assertTrue(changed, changed.contains("(I,1)=(N,1)"));
            assertTrue(changed, changed.contains("SELECT N FROM"));
            Files.write(script.toPath(), changed.getBytes("ISO-8859-1"));

            for (int i = 0; i < 2; i++) {
                try (Connection file = DriverManager.getConnection(url, "SA",
                        "");
                        Statement fs = file.createStatement()) {
                    Statement memory = s;

                    s = fs;

                    try {
                        assertEquals("ARRAY[1]", get("SELECT * FROM ok"));
                        assertEquals("1", get("SELECT b FROM t"));
                        assertEquals("42562", get("SELECT * FROM x1"));
                        assertEquals("42562", get("SELECT * FROM x2"));
                        assertEquals("42563", get("SELECT * FROM x3"));
                        assertEquals("", get("SELECT * FROM f"));
                    } finally {
                        s = memory;
                    }

                    try {
                        fs.execute("INSERT INTO t(i, v) VALUES (ARRAY[1],"
                                   + " ARRAY['2'])");
                        fail();
                    } catch (SQLException e) {
                        assertEquals("23513", e.getSQLState());
                    }

                    fs.execute("SHUTDOWN");
                }
            }
        } finally {
            FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "/db");
            dir.delete();
        }
    }
}
