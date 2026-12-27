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

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.ArrayType;

import junit.framework.TestCase;

/**
 * The concatenation of two arrays. The elements of both must be converted to
 * the element type of the result. The type of the result was that of the first
 * array, and the elements of the second one were not converted.
 */
@ForSubject(ArrayType.class)
public class ArrayConcatenationTest extends TestCase {

    /** element types that can be combined, with a value of each */
    private static final String[][][] TYPES = {
        {
            { "SMALLINT", "3" }, { "INTEGER", "70000" },
            { "BIGINT", "5000000000" }, { "DECIMAL(5,2)", "2.55" },
            { "NUMERIC(20)", "123456789012" }, { "DOUBLE", "0.5E0" }
        }, {
            { "CHAR(3)", "'ab'" }, { "VARCHAR(2)", "'xy'" },
            { "VARCHAR(20)", "'longer text'" }
        }, {
            { "BINARY(2)", "X'0102'" }, { "VARBINARY(4)", "X'010203'" }
        }, {
            { "BIT(4)", "B'0101'" }, { "BIT VARYING(6)", "B'011'" }
        }, {
            { "DATE", "DATE '2020-05-06'" },
            { "TIMESTAMP(0)", "TIMESTAMP '2021-02-03 04:05:06'" },
            { "TIMESTAMP(3)", "TIMESTAMP '2021-02-03 04:05:06.789'" },
            { "TIMESTAMP(0) WITH TIME ZONE",
              "TIMESTAMP '2021-02-03 04:05:06+3:00'" }
        }, {
            { "TIME(0)", "TIME '04:05:06'" },
            { "TIME(3)", "TIME '04:05:06.789'" },
            { "TIME(0) WITH TIME ZONE", "TIME '04:05:06+3:00'" }
        }, {
            { "INTERVAL DAY(3)", "INTERVAL '5' DAY" },
            { "INTERVAL DAY(3) TO HOUR", "INTERVAL '5 6' DAY TO HOUR" },
            { "INTERVAL MINUTE(3) TO SECOND(2)",
              "INTERVAL '5:06.78' MINUTE TO SECOND(2)" }
        }, {
            { "INTERVAL YEAR", "INTERVAL '5' YEAR" },
            { "INTERVAL YEAR TO MONTH", "INTERVAL '5-6' YEAR TO MONTH" }
        }, {
            { "BOOLEAN", "TRUE" }, { "BOOLEAN", "FALSE" }
        }, {
            { "UUID", "CAST('01020304-0000-0000-0000-000000000001' AS UUID)" },
            { "UUID", "CAST('01020304-0000-0000-0000-000000000002' AS UUID)" }
        }, {
            { "INT ARRAY", "ARRAY[1, 2]" },
            { "DECIMAL(3,1) ARRAY", "ARRAY[2.5]" }
        }
    };

    //
    private File       dir;
    private String     url;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("arrayconcat").toFile();
        url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        connect();
    }

    protected void tearDown() throws Exception {

        if (s != null) {
            s.execute("SHUTDOWN");
        }

        FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "/db");
        dir.delete();
    }

    private void connect() throws SQLException {

        s = null;
        c = DriverManager.getConnection(url, "SA", "");
        s = c.createStatement();
    }

    private String get(String sql) throws SQLException {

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
        }

        return sb.toString();
    }

    private Object[] getArray(String sql) throws SQLException {

        try (ResultSet rs = s.executeQuery(sql)) {
            assertTrue(rs.next());

            return (Object[]) rs.getArray(1).getArray();
        }
    }

    private void refused(String state, String sql) {

        try {
            s.executeQuery(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + " " + e, state, e.getSQLState());
        }
    }

    /** the elements are the same as those of the combined type */
    public void testTypes() throws SQLException {

        s.execute("CREATE TABLE t(id INT)");
        s.execute("INSERT INTO t VALUES (1)");

        for (String[][] group : TYPES) {
            for (String[] one : group) {
                for (String[] two : group) {
                    s.execute("ALTER TABLE t ADD (a " + one[0] + " ARRAY, b "
                              + two[0] + " ARRAY, x " + one[0] + ", y " + two[0]
                              + ")");
                    s.execute("UPDATE t SET a = ARRAY[" + one[1] + ", NULL], b"
                              + " = ARRAY[" + two[1] + "], x = " + one[1]
                              + ", y = " + two[1]);
                    checkTypes(one, two);
                    s.execute("ALTER TABLE t DROP (a, b, x, y)");
                }
            }
        }
    }

    private void checkTypes(String[] one, String[] two) throws SQLException {

        String message = one[0] + " / " + two[0];

        Object[] expected = getArray("SELECT ARRAY[x, NULL, y] FROM t");
        String[] list = {
            "SELECT a || b FROM t",
            "SELECT a || ARRAY[] || b FROM t",
            "SELECT a || (ARRAY[] || b) FROM t",
            "SELECT ARRAY[] || a || b FROM t",
            "SELECT ARRAY[x, NULL] || ARRAY[y] FROM t",
            "SELECT z FROM (SELECT a || b AS z FROM t)"
        };

        for (String sql : list) {
            assertElements(message + " " + sql, expected, getArray(sql));
        }

        for (int i = 0; i < 3; i++) {
            assertElements(
                message,
                new Object[]{ expected[i] },
                getArray("SELECT ARRAY[(a || b)[" + (i + 1) + "]] FROM t"));
        }

        assertEquals(message, "3", get("SELECT CARDINALITY(a || b) FROM t"));

        // the values read again are the same
        s.execute("CREATE TABLE w AS (SELECT a || b AS z FROM t) WITH DATA");
        assertElements(message, expected, getArray("SELECT z FROM w"));
        assertEquals(message, "1",
                     get("SELECT COUNT(*) FROM w, t WHERE z = a || b"));
        s.execute("DROP TABLE w");

        // assigned to a column of the first type
        try {
            s.execute("UPDATE t SET a = a || b");
        } catch (SQLException e) {
            assertTrue(message + e, e.getSQLState().startsWith("22"));

            return;
        }

        Object[] stored = getArray("SELECT a FROM t");

        for (int i = 0; i < 3; i++) {
            assertElements(
                message,
                new Object[]{ stored[i] },
                getArray("SELECT ARRAY[CAST(ARRAY[x, NULL, y][" + (i + 1)
                         + "] AS " + one[0] + ")] FROM t"));
        }
    }

    private static void assertElements(String message, Object[] expected,
                                       Object[] actual) throws SQLException {

        assertEquals(message, expected.length, actual.length);

        for (int i = 0; i < expected.length; i++) {
            assertEquals(message + i, toString(expected[i]),
                         toString(actual[i]));
        }
    }

    private static String toString(Object o) throws SQLException {

        if (o == null) {
            return "null";
        }

        if (o instanceof java.sql.Array) {
            o = ((java.sql.Array) o).getArray();
        }

        if (o instanceof Object[]) {
            StringBuilder sb = new StringBuilder("[");

            for (Object element : (Object[]) o) {
                sb.append(toString(element)).append(' ');
            }

            return sb.append(']').toString();
        }

        if (o instanceof byte[]) {
            return java.util.Arrays.toString((byte[]) o);
        }

        return o.getClass().getSimpleName() + " " + o;
    }

    /** the elements are used in calculations */
    public void testValues() throws SQLException {

        s.execute("CREATE TABLE t(id INT, i INT ARRAY, d DECIMAL(5,2) ARRAY, v"
                  + " VARCHAR(3) ARRAY)");
        s.execute("INSERT INTO t VALUES (1, ARRAY[7, 2], ARRAY[2.5], ARRAY['a'"
                  + "])");

        assertEquals("ARRAY[7.00,2.00,2.50]", get("SELECT i || d FROM t"));
        assertEquals("ARRAY[2.50,7.00,2.00]", get("SELECT d || i FROM t"));
        assertEquals("11.50",
                     get("SELECT SUM(x) FROM t, UNNEST(i || d) AS u(x)"));
        assertEquals("3.5", get("SELECT SUM(x) FROM UNNEST(ARRAY[1] ||"
                                + " ARRAY[2.5]) AS u(x)"));
        assertEquals("ARRAY[2.00,2.50,7.00]",
                     get("SELECT SORT_ARRAY(i || d) FROM t"));
        assertEquals("ARRAY[7.00,2.00]",
                     get("SELECT TRIM_ARRAY(i || d, 1) FROM t"));
        assertEquals("1", get("SELECT id FROM t WHERE i || d = ARRAY[7, 2,"
                              + " 2.5]"));

        // the division of integers is not used
        assertEquals("TRUE",
                     get("SELECT CASE WHEN (i || d)[1] / 2 = 3.5 THEN TRUE END"
                         + " FROM t"));
        assertEquals("ARRAY['a','long']",
                     get("SELECT v || ARRAY['long'] FROM t"));

        // NULL and empty arrays
        assertEquals("null null null",
                     get("SELECT i || NULL, NULL || i, i || CAST(NULL AS INT"
                         + " ARRAY) FROM t"));
        assertEquals("ARRAY[7,2] ARRAY[7,2] ARRAY[]",
                     get("SELECT i || ARRAY[], ARRAY[] || i, ARRAY[] || ARRAY[]"
                         + " FROM t"));
        assertEquals("ARRAY[7,2,NULL] ARRAY[NULL,7,2]",
                     get("SELECT i || ARRAY[NULL], ARRAY[NULL] || i FROM t"));
        s.execute("SET DATABASE SQL CONCAT NULLS FALSE");
        assertEquals("ARRAY[7,2] ARRAY[2.50] null",
                     get("SELECT i || CAST(NULL AS DECIMAL(5,2) ARRAY), CAST("
                         + "NULL AS INT ARRAY) || d, CAST(NULL AS INT ARRAY) ||"
                         + " CAST(NULL AS INT ARRAY) FROM t").replace(".00",
                                                                      ""));
        s.execute("SET DATABASE SQL CONCAT NULLS TRUE");

        for (String sql : new String[] {
            "i || v", "v || i", "i || ARRAY[ARRAY[1]]", "ARRAY[i] || i",
            "i || ARRAY[TRUE]", "v || ARRAY[X'00']",
            "ARRAY[DATE '2020-01-01'] || i"
        }) {
            refused("42562", "SELECT " + sql + " FROM t");
        }

        refused("42563", "SELECT i || 1 FROM t");
    }

    /** an element of an array of arrays is concatenated */
    public void testElement() throws SQLException {

        s.execute("CREATE TABLE t(id INT, a INT ARRAY, n INT ARRAY ARRAY, v"
                  + " VARCHAR(5) ARRAY, w DECIMAL(3,1) ARRAY ARRAY, z INT ARRAY"
                  + " GENERATED ALWAYS AS (a || n[2]))");
        s.execute("INSERT INTO t VALUES (1, ARRAY[1, 2], ARRAY[ARRAY[3], ARRAY["
                  + "4, 5]], ARRAY['a', 'b'], ARRAY[ARRAY[0.5]], DEFAULT)");

        String[][] rows = {
            { "a || n[1]", "ARRAY[1,2,3]" }, { "a || n[2]", "ARRAY[1,2,4,5]" },
            { "a || (n[2])", "ARRAY[1,2,4,5]" },
            { "n[2] || a", "ARRAY[4,5,1,2]" },
            { "n[1] || n[2]", "ARRAY[3,4,5]" },
            { "a || a || n[2]", "ARRAY[1,2,1,2,4,5]" },
            { "a || n[1] || a", "ARRAY[1,2,3,1,2]" },
            { "a || n[a[2]]", "ARRAY[1,2,4,5]" },
            { "a || w[1]", "ARRAY[1.0,2.0,0.5]" },
            { "w[1] || n[1]", "ARRAY[0.5,3.0]" },
            { "ARRAY[] || n[2]", "ARRAY[4,5]" },
            { "a || ARRAY[ARRAY[7], ARRAY[8]][2]", "ARRAY[1,2,8]" },
            { "CARDINALITY(a || n[2])", "4" }, { "(a || n[2])[4]", "5" },
            { "n || ARRAY[a]", "ARRAY[ARRAY[3],ARRAY[4,5],ARRAY[1,2]]" },
            { "z", "ARRAY[1,2,4,5]" },

            // the index of the whole concatenation, as before
            { "a || a[3]", "1" }, { "(a || a)[4]", "2" }, { "v || v[4]", "b" },
            { "a || n[2][3]", "4" }, { "a || n[2][1]", "1" },
            { "n || n[4]", "ARRAY[4,5]" }, { "ARRAY[a] || n[1]", "ARRAY[1,2]" },
            { "v[1] || v[2]", "ab" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1], get("SELECT " + row[0] + " FROM t"));
        }

        assertEquals("1", get("SELECT id FROM t WHERE a || n[2] = ARRAY[1, 2,"
                              + " 4, 5]"));
        assertEquals("1", get("SELECT id FROM t WHERE a || a[3] = 1"));
        refused("42562", "SELECT v || n[1] FROM t");
        refused("2202E", "SELECT a || n[3] FROM t");
        s.execute("SHUTDOWN SCRIPT");
        connect();
        s.execute("UPDATE t SET a = a || n[1]");
        assertEquals("ARRAY[1,2,3] ARRAY[1,2,3,4,5]",
                     get("SELECT a, z FROM t"));
    }

    /** arrays of parameters, and a constant expression */
    public void testParameters() throws SQLException {

        s.execute("CREATE TABLE t(i INT ARRAY)");
        s.execute("INSERT INTO t VALUES (ARRAY[7, 2])");

        try (PreparedStatement ps = c.prepareStatement(
                "SELECT i || ?, ARRAY[1] || ARRAY[2.5] FROM t")) {
            ps.setArray(1, c.createArrayOf("INTEGER", new Object[]{ 5 }));

            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals("ARRAY[7,2,5]", rs.getString(1));
                assertEquals("ARRAY[1.0,2.5]", rs.getString(2));
            }
        }

        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE t SET i = i || ARRAY[CAST(? AS DECIMAL(5,2))]")) {
            ps.setBigDecimal(1, new java.math.BigDecimal("2.75"));
            ps.executeUpdate();
        }

        Object[] array = getArray("SELECT i FROM t");

        assertEquals(Integer.valueOf(2), array[2]);
    }

    /** the values that are stored can be read again */
    public void testStored() throws SQLException {

        String[] types = { "MEMORY", "CACHED" };

        for (String type : types) {
            s.execute("CREATE " + type + " TABLE " + type + "(si SMALLINT ARRAY"
                      + ", i INT ARRAY, b BIGINT ARRAY, d DECIMAL(5,2) ARRAY, e"
                      + " DOUBLE ARRAY, dt DATE ARRAY, g DECIMAL(9,2) ARRAY"
                      + " GENERATED ALWAYS AS (i || d), CHECK (CARDINALITY(i ||"
                      + " d) < 100))");
            s.execute("INSERT INTO " + type + " VALUES (ARRAY[1], ARRAY[1],"
                      + " ARRAY[1], ARRAY[1], ARRAY[1], ARRAY[DATE '2020-01-01'"
                      + "], DEFAULT)");
        }

        String[] values = {
            "ARRAY[2.6]", "ARRAY[2.6E0]", "ARRAY[2]", "ARRAY[CAST(2 AS BIGINT)]"
        };
        String numbers = "";

        for (String value : values) {
            for (String type : types) {
                s.execute("UPDATE " + type + " SET si = si || " + value
                          + ", i = i || " + value + ", b = b || " + value
                          + ", d = d || " + value + ", e = e || " + value);
            }

            numbers += value.contains(".")
                       ? " 2.6"
                       : " 2";
        }

        for (String type : types) {
            s.execute("UPDATE " + type + " SET dt = dt || ARRAY[TIMESTAMP"
                      + " '2020-01-02 10:20:30']");
        }

        String[] shutdown = {
            "SHUTDOWN IMMEDIATELY", "SHUTDOWN", "SHUTDOWN SCRIPT",
            "SHUTDOWN COMPACT"
        };

        for (int i = 0; ; i++) {
            for (String type : types) {
                assertEquals("ARRAY[1,2,2,2,2] ARRAY[1,2,2,2,2] ARRAY[1,2,2,2,2"
                             + "] ARRAY[1.00,2.60,2.60,2.00,2.00]"
                             + " ARRAY[1.0E0,2.6E0,2.6E0,2.0E0,2.0E0]"
                             + " ARRAY[DATE'2020-01-01',DATE'2020-01-02']"
                             + " ARRAY[1.00,2.00,2.00,2.00,2.00,1.00,2.60,2.60,"
                             + "2.00,2.00]", get("SELECT * FROM " + type));

                String sql = "SELECT * FROM " + type;
                Class[] classes = {
                    Integer.class, Integer.class, Long.class,
                    java.math.BigDecimal.class, Double.class,
                    java.sql.Date.class
                };

                try (ResultSet rs = s.executeQuery(sql)) {
                    rs.next();

                    for (int j = 0; j < classes.length; j++) {
                        for (Object o : (Object[]) rs.getArray(j + 1)
                                .getArray()) {
                            assertEquals(classes[j], o.getClass());
                        }
                    }
                }
            }

            if (i == shutdown.length) {
                break;
            }

            s.execute(shutdown[i]);
            connect();
        }
    }

    /** an older version stored elements of another number type */
    public void testOlderVersion() throws Exception {

        s.execute("CREATE TABLE t(si SMALLINT ARRAY, i INT ARRAY, b BIGINT"
                  + " ARRAY, d DECIMAL(5,2) ARRAY, e DOUBLE ARRAY)");
        s.execute("INSERT INTO t VALUES (ARRAY[11], ARRAY[12], ARRAY[13],"
                  + " ARRAY[14], ARRAY[15])");
        s.execute("SHUTDOWN");

        s = null;

        File   script = new File(dir, "db.script");
        String text   = new String(Files.readAllBytes(script.toPath()),
                                   "ISO-8859-1");
        String row    = "ARRAY[11],ARRAY[12],ARRAY[13],ARRAY[14.00],ARRAY["
                        + "15.0E0]";
        String spaced = row.replace("],", "], ");

        assertTrue(text, text.contains(row) || text.contains(spaced));

        String more = ",2.5,-2.5E0,3,-4,NULL]";

        text = text.replace(text.contains(row)
                            ? row
                            : spaced, "ARRAY[11" + more + ",ARRAY[12" + more
                                      + ",ARRAY[13" + more + ",ARRAY[14" + more
                                      + ",ARRAY[15" + more);

        Files.write(script.toPath(), text.getBytes("ISO-8859-1"));

        for (int i = 0; i < 2; i++) {
            connect();
            assertEquals("ARRAY[11,2,-2,3,-4,NULL] ARRAY[12,2,-2,3,-4,NULL]"
                         + " ARRAY[13,2,-2,3,-4,NULL]"
                         + " ARRAY[14.00,2.50,-2.50,3.00,-4.00,NULL]"
                         + " ARRAY[15.0E0,2.5E0,-2.5E0,3.0E0,-4.0E0,NULL]",
                         get("SELECT * FROM t"));
            assertEquals("3 10.00 9.0E0",
                         get("SELECT i[2] + 1, d[1] + d[5], e[1] - 6 FROM t"));
            s.execute(i == 0
                      ? "SHUTDOWN SCRIPT"
                      : "SHUTDOWN");
        }

        s = null;
    }
}
