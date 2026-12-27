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
 * A text that is compared with an interval is converted to an interval,
 * whatever the order of the two values.
 */
@ForSubject(ExpressionLogical.class)
public class IntervalTextComparisonTest extends TestCase {

    /** the type and its values from the smallest one */
    private static final String[][] types = {
        { "HOUR", "-10", "-9", "0", "1", "9", "10", "99" },
        { "MINUTE", "-10", "-9", "0", "9", "10", "59", "99" },
        { "DAY", "-10", "-9", "0", "9", "10", "99" },
        { "SECOND", "-10", "-9.5", "0", "0.5", "9", "10", "10.25" },
        { "SECOND(3,0)", "-10", "9", "10", "100" },
        { "YEAR", "-10", "-9", "0", "9", "10" },
        { "MONTH", "-10", "-9", "0", "9", "10" },
        { "YEAR TO MONTH", "-10-1", "-9-11", "0-2", "0-10", "9-1", "10-0" },
        { "DAY TO HOUR", "-10 00", "-9 23", "0 9", "0 10", "9 0", "10 0" },
        { "DAY TO MINUTE", "-1 10:00", "0 09:00", "0 10:00", "10 00:00" },
        { "DAY TO SECOND", "-10 00:00:00", "-9 23:00:00", "0 09:00:00",
          "0 10:00:00.5", "9 00:00:00", "10 00:00:00" },
        { "HOUR TO MINUTE", "-10:00", "-9:59", "9:00", "10:00" },
        { "HOUR TO SECOND", "-9:59:59", "9:00:00", "9:00:00.5", "10:00:00" },
        { "MINUTE TO SECOND", "-9:59", "9:00", "10:00", "10:00.125" }
    };
    private static final String[][] operators = {
        { "=", "=" }, { "<>", "<>" }, { "<", ">" }, { ">", "<" },
        { "<=", ">=" }, { ">=", "<=" }
    };

    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection =
            DriverManager.getConnection("jdbc:hsqldb:mem:intervaltext", "SA",
                                        "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private String get(String sql) throws SQLException {
        return get(st, sql);
    }

    private static String get(Statement st, String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        } catch (SQLException e) {
            throw new SQLException(sql + ": " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString().trim();
    }

    private static boolean compare(int i, String operator, int j) {

        switch (operator) {

            case "=" :
                return i == j;

            case "<>" :
                return i != j;

            case "<" :
                return i < j;

            case ">" :
                return i > j;

            case "<=" :
                return i <= j;

            default :
                return i >= j;
        }
    }

    /**
     * All pairs of values of all types, as constants and columns, with and
     * without an index.
     */
    public void testAllTypes() throws Exception {

        for (String[] type : types) {
            st.execute("CREATE TABLE t(id INT PRIMARY KEY, i INTERVAL "
                       + type[0] + ", x INTERVAL " + type[0]
                       + ", v VARCHAR(30), c CHAR(20), l CLOB(100),"
                       + " u VARCHAR_IGNORECASE(20))");
            st.execute("CREATE INDEX ix ON t(x)");

            for (int i = 1; i < type.length; i++) {
                String value = "CAST('" + type[i] + "' AS INTERVAL " + type[0]
                               + ")";
                String text = "'" + type[i] + "'";

                st.execute("INSERT INTO t VALUES (" + i + ", " + value + ", "
                           + value + ", " + text + ", " + text + ", " + text
                           + ", " + text + ")");
            }

            for (String[] operator : operators) {
                StringBuilder pairs = new StringBuilder();

                for (int i = 1; i < type.length; i++) {
                    StringBuilder expected = new StringBuilder();

                    for (int j = 1; j < type.length; j++) {
                        if (compare(j, operator[0], i)) {
                            expected.append(j).append(' ');
                            pairs.append(j * 100 + i).append(' ');
                        }
                    }

                    // the texts are the constants
                    for (String column : new String[]{ "i", "x" }) {
                        for (String condition : new String[] {
                            column + " " + operator[0] + " '" + type[i] + "'",
                            "'" + type[i] + "' " + operator[1] + " " + column
                        }) {
                            assertEquals(type[0] + ": " + condition,
                                         expected.toString().trim(),
                                         get("SELECT id FROM t WHERE "
                                             + condition + " ORDER BY id"));
                        }
                    }

                    // the intervals are the constants
                    for (String condition : new String[] {
                        "v " + operator[0] + " CAST('" + type[i]
                        + "' AS INTERVAL " + type[0] + ")",
                        "CAST('" + type[i] + "' AS INTERVAL " + type[0] + ") "
                        + operator[1] + " v"
                    }) {
                        assertEquals(type[0] + ": " + condition,
                                     expected.toString().trim(),
                                     get("SELECT id FROM t WHERE " + condition
                                         + " ORDER BY id"));
                    }
                }

                for (String interval : new String[]{ "i", "x" }) {
                    for (String text : new String[]{ "v", "c", "l", "u" }) {
                        for (String condition : new String[] {
                            "a." + interval + " " + operator[0] + " b." + text,
                            "b." + text + " " + operator[1] + " a." + interval
                        }) {
                            assertEquals(type[0] + ": " + condition,
                                         pairs.toString().trim(),
                                         get("SELECT a.id * 100 + b.id FROM t a"
                                             + " JOIN t b ON " + condition
                                             + " ORDER BY b.id, a.id"));
                        }
                    }
                }
            }

            st.execute("DROP TABLE t");
        }
    }

    /** the elements of arrays are converted in the same way */
    public void testArrays() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, h INTERVAL HOUR,"
                   + " a INTERVAL HOUR ARRAY, v VARCHAR(9),"
                   + " w VARCHAR(9) ARRAY)");
        st.execute("INSERT INTO t VALUES (1, INTERVAL '9' HOUR, ARRAY[INTERVAL"
                   + " '9' HOUR], '9', ARRAY['9']), (2, INTERVAL '10' HOUR,"
                   + " ARRAY[INTERVAL '10' HOUR], '010', ARRAY['010']), (3,"
                   + " INTERVAL '1' HOUR, ARRAY[INTERVAL '1' HOUR], '100',"
                   + " ARRAY['100'])");

        for (String[] test : new String[][] {
            { "h", "v" }, { "ARRAY[h]", "ARRAY[v]" }, { "a", "w" },
            { "a", "ARRAY[v]" }, { "ARRAY[h]", "w" },
            { "ARRAY[a]", "ARRAY[w]" }, { "ARRAY[h, h]", "ARRAY[v, v]" }
        }) {
            for (int i = 0; i < 2; i++) {
                String left  = test[i];
                String right = test[1 - i];

                assertEquals("1 2", get("SELECT id FROM t WHERE " + left
                                        + " = " + right + " ORDER BY id"));
                assertEquals("3", get("SELECT id FROM t WHERE " + left
                                      + " <> " + right));
            }
        }

        assertEquals("2", get("SELECT id FROM t WHERE a = ARRAY['10']"));
        assertEquals("2", get("SELECT id FROM t WHERE ARRAY['10'] = a"));
        assertEquals("1 2 3", get("SELECT id FROM t WHERE ARRAY['100'] <> a"
                                  + " ORDER BY id"));
        st.execute("UPDATE t SET w = ARRAY['x']");

        for (String condition : new String[]{ "a = w", "w = a" }) {
            try {
                get("SELECT id FROM t WHERE " + condition);
                fail(condition);
            } catch (SQLException e) {
                assertEquals(condition + e, "22006", e.getSQLState());
            }
        }
    }

    /** the text can be larger or more exact than the values of the type */
    public void testLimits() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, h INTERVAL HOUR,"
                   + " s INTERVAL SECOND(2,1), d INTERVAL DAY(3) TO SECOND(0),"
                   + " m INTERVAL MONTH(1))");
        st.execute("INSERT INTO t VALUES (1, INTERVAL '99' HOUR,"
                   + " INTERVAL '9.5' SECOND, INTERVAL '999 23:59:59' DAY TO"
                   + " SECOND, INTERVAL '9' MONTH), (2, NULL, NULL, NULL,"
                   + " NULL)");

        for (String[] test : new String[][] {
            { "h", "<", "'100'", ">" }, { "h", "<>", "'100'", "<>" },
            { "h", ">", "'-100'", "<" }, { "h", "<", "'999999999'", ">" },
            { "s", "<", "'9.51'", ">" }, { "s", "<>", "'9.51'", "<>" },
            { "s", ">", "'9.499999999'", "<" },
            { "s", "<", "'999999999999'", ">" }, { "s", "=", "'9.50'", "=" },
            { "d", "<", "'1000 00:00:00'", ">" },
            { "d", "<", "'999 23:59:59.000000001'", ">" },
            { "d", "=", "'999 23:59:59.000'", "=" },
            { "m", "<", "'10'", ">" }, { "m", "=", "' 9 '", "=" },
            { "m", "=", "'+9'", "=" }
        }) {
            assertEquals("1", get("SELECT id FROM t WHERE " + test[0] + " "
                                  + test[1] + " " + test[2]));
            assertEquals("1", get("SELECT id FROM t WHERE " + test[2] + " "
                                  + test[3] + " " + test[0]));
            assertEquals("", get("SELECT id FROM t WHERE NOT " + test[2] + " "
                                 + test[3] + " " + test[0]));
        }
    }

    /** other predicates and expressions that compare two values */
    public void testOther() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, h INTERVAL HOUR,"
                   + " v VARCHAR(9))");
        st.execute("INSERT INTO t VALUES (1, INTERVAL '9' HOUR, '10'),"
                   + " (2, INTERVAL '10' HOUR, '10'), (3, INTERVAL '24' HOUR,"
                   + " '100'), (4, NULL, '1'), (5, INTERVAL '1' HOUR, NULL)");

        for (String[] test : new String[][] {
            { "h BETWEEN '9' AND '100'", "1 2 3" },
            { "h BETWEEN '10' AND '9'", "" },
            { "h BETWEEN SYMMETRIC '10' AND '9'", "1 2" },
            { "'10' BETWEEN h AND INTERVAL '10' HOUR", "1 2 5" },
            { "v BETWEEN h AND INTERVAL '99' HOUR", "1 2" },
            { "v BETWEEN INTERVAL '9' HOUR AND h", "2" },
            { "'9' BETWEEN SYMMETRIC h AND INTERVAL '10' HOUR", "1 5" },
            { "NOT v > h", "2" }, { "NOT h < v", "2" },
            { "CASE h WHEN '9' THEN TRUE ELSE FALSE END", "1" },
            { "CASE v WHEN INTERVAL '10' HOUR THEN TRUE ELSE FALSE END",
              "1 2" },
            { "CASE '10' WHEN h THEN TRUE ELSE FALSE END", "2" },
            { "NULLIF(h, v) IS NULL", "2 4" },
            { "NULLIF(v, h) IS NULL", "2 5" },
            { "v > h + INTERVAL '1' HOUR", "3" },
            { "h + INTERVAL '1' HOUR < v", "3" },
            { "'10' = 2 * h", "" }, { "'18' = 2 * h", "1" },
            { "v || '0' > h", "1 2 3" }, { "h < v || '0'", "1 2 3" },
            { "'9' < (SELECT MAX(h) FROM t) AND id = 1", "1" },
            { "h = (SELECT MIN(v) FROM t WHERE v <> '1')", "2" }
        }) {
            assertEquals(test[0], test[1], get("SELECT id FROM t WHERE "
                                               + test[0] + " ORDER BY id"));
        }

        assertEquals("1", get("SELECT 1 FROM (VALUES (0)) WHERE '10' >"
                              + " INTERVAL '9' HOUR"));
        assertEquals("1", get("SELECT 1 FROM (VALUES (0)) WHERE INTERVAL '9'"
                              + " HOUR < '10'"));
    }

    /** an invalid text is an error in both orders, as for a date or number */
    public void testInvalidText() throws Exception {

        st.execute("CREATE TABLE t(h INTERVAL HOUR, v VARCHAR(9))");
        st.execute("INSERT INTO t VALUES (INTERVAL '9' HOUR, 'abc')");

        for (String condition : new String[] {
            "h < 'abc'", "'abc' > h", "h = 'abc'", "'abc' = h", "h = v",
            "v = h", "v <> h", "'1:00' > h", "'' = h", "h <> ''"
        }) {
            try {
                String result = get("SELECT 1 FROM t WHERE " + condition);

                fail(condition + ": " + result);
            } catch (SQLException e) {
                assertEquals(condition + e, "22006", e.getSQLState());
            }
        }
    }

    /** the conditions of a database do not change when it is opened again */
    public void testStored() throws Exception {

        File   dir = Files.createTempDirectory("intervaltext").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            for (int i = 0; i < 3; i++) {
                try (Connection con = DriverManager.getConnection(url, "SA",
                                                                  "");
                        Statement s = con.createStatement()) {
                    if (i == 0) {
                        s.execute("CREATE TABLE t(id INT PRIMARY KEY,"
                                  + " h INTERVAL HOUR, v VARCHAR(9),"
                                  + " g BOOLEAN GENERATED ALWAYS AS (v > h),"
                                  + " CONSTRAINT a CHECK ('10' > h),"
                                  + " CONSTRAINT b CHECK (h > '-100'),"
                                  + " CONSTRAINT c CHECK (v <> h))");
                        s.execute("CREATE VIEW w AS SELECT id FROM t WHERE"
                                  + " '9' > h AND 'abc' <> v");
                        s.execute("CREATE FUNCTION f(x VARCHAR(9),"
                                  + " y INTERVAL HOUR) RETURNS BOOLEAN RETURN x"
                                  + " > y AND '100' > y");
                    }

                    s.execute("INSERT INTO t(id, h, v) VALUES (1, '9', '10'),"
                              + " (2, '8', '7'), (3, '2', '3')");

                    for (String values : new String[] {
                        "(4, '10', '7')", "(4, '9', '9')"
                    }) {
                        try {
                            s.execute("INSERT INTO t(id, h, v) VALUES "
                                      + values);
                            fail(values);
                        } catch (SQLException e) {
                            assertEquals("23513", e.getSQLState());
                        }
                    }

                    assertEquals("TRUE FALSE TRUE",
                                 get(s, "SELECT g FROM t ORDER BY id"));
                    assertEquals("2 3", get(s, "SELECT id FROM w ORDER BY id"));
                    assertEquals("1 3", get(s, "SELECT id FROM t WHERE f(v, h)"
                                            + " ORDER BY id"));
                    s.execute("DELETE FROM t");
                    s.execute("SHUTDOWN");
                }
            }
        } finally {
            delete(dir);
        }
    }

    /**
     * An older version accepted any text before an interval. The database can
     * be opened, the view with the invalid text is refused when it is used.
     */
    public void testOlderVersion() throws Exception {

        File   dir = Files.createTempDirectory("intervaltext").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            try (Connection con = DriverManager.getConnection(url, "SA", "");
                    Statement s = con.createStatement()) {
                s.execute("CREATE TABLE t(id INT, h INTERVAL HOUR)");
                s.execute("CREATE VIEW w AS SELECT id FROM t WHERE '1' = h");
                s.execute("CREATE VIEW z AS SELECT id FROM t WHERE '10' > h");
                s.execute("INSERT INTO t VALUES (1, INTERVAL '9' HOUR)");
                s.execute("SHUTDOWN");
            }

            File   script = new File(dir, "db.script");
            String text   = new String(Files.readAllBytes(script.toPath()),
                                       "ISO-8859-1");
            String old    = text.replaceAll("'1' ?= ?H", "'abc'=H");

            assertFalse(text, text.equals(old));
            Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

            for (int i = 0; i < 2; i++) {
                try (Connection con = DriverManager.getConnection(url, "SA",
                                                                  "");
                        Statement s = con.createStatement()) {
                    assertEquals("1", get(s, "SELECT id FROM z"));
                    assertEquals("1", get(s, "SELECT id FROM t"));

                    try {
                        get(s, "SELECT id FROM w");
                        fail();
                    } catch (SQLException e) {
                        assertEquals("22006", e.getSQLState());
                    }

                    s.execute("SHUTDOWN");
                }
            }
        } finally {
            delete(dir);
        }
    }

    private static void delete(File dir) {

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }
}
