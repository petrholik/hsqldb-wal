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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import junit.framework.TestCase;

/**
 * The elements of an array are calculated with their own types and converted to
 * the type of the array afterwards.
 */
public class ArrayElementTypeTest extends TestCase {

    private static final String[][] groups = {
        {
            "ti", "i", "bi", "d", "e", "i / 2", "ti + 1", "-i", "bi * 2",
            "MOD(i, 3)", "ABS(i)", "CHAR_LENGTH(v)", "EXTRACT(YEAR FROM ts)",
            "CAST(d AS INTEGER)", "CAST(e AS DECIMAL(3,1))", "7", "2.55",
            "1.5E0", "CAST(NULL AS INTEGER)", "COALESCE(i, 1)", "NULLIF(i, 7)",
            "CASE WHEN i > 5 THEN 1 ELSE i END", "GREATEST(i, 3)",
            "(SELECT MAX(i) FROM t)", "ROW_NUMBER() OVER ()", "ROUND(d, 1)",
            "SECOND(ts)", "CARDINALITY(ARRAY[i, 1])", "ARRAY[i, 4][2]"
        }, {
            "v", "c", "'abcdef'", "CAST(v AS VARCHAR(1))", "CAST(c AS CHAR(7))",
            "UPPER(v)", "v || 'x'", "SUBSTRING(v FROM 2)", "CAST(i AS CHAR(3))",
            "CAST(NULL AS VARCHAR(3))", "(SELECT MAX(v) FROM t)", "''"
        }, {
            "dt", "ts", "tz", "CAST(ts AS DATE)", "CAST(ts AS TIMESTAMP(0))",
            "DATE '2020-05-05'", "TIMESTAMP '2020-05-05 01:02:03.123'",
            "LAST_DAY(dt)", "dt + 1 DAY", "TRUNC(ts, 'YYYY')"
        }, {
            "b", "X'0102'", "CAST(b AS VARBINARY(1))", "b || X'09'",
            "CAST(b AS BINARY(4))"
        }, {
            "iv", "INTERVAL '3' HOUR", "INTERVAL '1 2:3:4.5' DAY TO SECOND",
            "(ts - dt) HOUR", "iv * 2"
        }
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:arrayelement", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(ti TINYINT, i INT, bi BIGINT, d DECIMAL(6,2),"
                  + " e DOUBLE, v VARCHAR(5), c CHAR(5), dt DATE, ts"
                  + " TIMESTAMP(3), tz TIMESTAMP(0) WITH TIME ZONE, b"
                  + " VARBINARY(3), iv INTERVAL DAY TO HOUR)");
        s.execute("INSERT INTO t VALUES (3, 5, 70000000000, 12.55, 2.75E0,"
                  + " 'abc', 'xy', '2020-02-29', '2020-02-29 10:20:30.5',"
                  + " '2020-02-29 10:20:30+2:00', X'010203', INTERVAL '1 5' DAY"
                  + " TO HOUR), (4, 7, 8, 0.5, 1E0, 'z', 'z', '1999-12-31',"
                  + " '1999-12-31 23:59:59.999', '1999-12-31 23:59:59+0:00',"
                  + " X'', INTERVAL '0 3' DAY TO HOUR)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String sql) {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    Object o = rs.getObject(i);

                    sb.append(rs.getString(i)).append(' ');

                    if (o != null) {
                        sb.append(o.getClass().getSimpleName()).append(' ');
                    }
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException(sql, e);
        }

        return sb.toString();
    }

    /** the elements are the same as the results of a CASE expression */
    public void testAllTypes() {

        int count = 0;

        for (String[] group : groups) {
            for (String a : group) {
                for (String b : group) {
                    String expected = get(
                        "SELECT CASE WHEN x.n = 1 THEN " + a + " ELSE " + b
                        + " END FROM t, (VALUES (1), (2)) x(n) ORDER BY t.i,"
                        + " x.n");

                    // the numbers of the rows are different with two tables
                    if (a.startsWith("ROW") || b.startsWith("ROW")) {
                        expected = null;
                    }

                    check(expected, "ARRAY[" + a + ", " + b + ']');

                    count++;
                }
            }
        }

        assertTrue(String.valueOf(count), count > 1000);
    }

    private void check(String expected, String array) {

        String actual = get("SELECT x[1], x[2] FROM (SELECT i, " + array
                            + " AS x FROM t) ORDER BY i");

        if (expected != null) {
            assertEquals(array, expected, actual);
        }

        assertEquals(array, actual,
                     get("SELECT y FROM (SELECT i, " + array
                         + " AS x FROM t), UNNEST(x) WITH ORDINALITY AS u(y, n)"
                         + " ORDER BY i, n"));
    }

    public void testAggregates() {

        String[][] rows = {
            { "ARRAY[SUM(i), AVG(d)]", "ARRAY[12.00,6.52]" },
            { "ARRAY[COUNT(*), 2.5]", "ARRAY[2.0,2.5]" },
            { "ARRAY[AVG(i), 2.5]", "ARRAY[6.0,2.5]" },
            { "ARRAY[MAX(i) / 2, MIN(d)]", "ARRAY[3.00,0.50]" },
            { "ARRAY[MAX(i), MIN(e)]", "ARRAY[7.0E0,1.0E0]" },
            { "ARRAY[MAX(v), 'long text']", "ARRAY['z','long text']" },
            { "ARRAY[COUNT(DISTINCT i) + 1, NULL, SUM(d)]",
              "ARRAY[3.00,NULL,13.05]" }
        };

        for (String[] row : rows) {
            try (ResultSet rs = s.executeQuery("SELECT " + row[0]
                                               + " FROM t")) {
                rs.next();
                assertEquals(row[0], row[1], rs.getString(1));
            } catch (SQLException e) {
                fail(row[0] + ' ' + e);
            }
        }

        assertEquals("5.0 BigDecimal 1 Long 7.0 BigDecimal 1 Long ",
                     get("SELECT ARRAY[i, 2.5][1], COUNT(*) FROM t GROUP BY i"
                         + " ORDER BY i"));
    }

    /** other uses of the same columns in the statement keep their type */
    public void testOtherColumns() throws SQLException {

        assertEquals("5 Integer 5.0 BigDecimal 2 Integer 5 Integer ",
                     get("SELECT i, ARRAY[i, 2.5][1], i / 2, i FROM t WHERE i ="
                         + " 5"));
        assertEquals("2.0 BigDecimal 3.0 BigDecimal ",
                     get("SELECT ARRAY[i / 2, 0.5][1] FROM t GROUP BY i / 2"
                         + " ORDER BY i / 2"));
        s.execute("CREATE TABLE a(n INT ARRAY, d DECIMAL(5,1) ARRAY)");
        s.execute("INSERT INTO a SELECT ARRAY[i / 2, 0.5], ARRAY[i / 2, 7] FROM"
                  + " t WHERE i = 5");
        assertEquals("2 Integer 0 Integer 2.0 BigDecimal 7.0 BigDecimal ",
                     get("SELECT n[1], n[2], d[1], d[2] FROM a"));
        s.execute("UPDATE a SET n = ARRAY[7 / 2, 0.5]");
        assertEquals("3 Integer 0 Integer ", get("SELECT n[1], n[2] FROM a"));
    }

    public void testParameter() throws SQLException {

        String sql = "SELECT ARRAY[?, i / 2, d] FROM t WHERE ARRAY[i / 2, ?] ="
                     + " ARRAY[2, 3.5]";

        try (PreparedStatement p = c.prepareStatement(sql)) {
            p.setInt(1, 9);
            p.setString(2, "3.5");

            try (ResultSet rs = p.executeQuery()) {
                assertFalse(rs.next());
            }
        }

        sql = "SELECT ARRAY[?, i / 2, d] FROM t WHERE ARRAY[i / 2, 3.5, ?] ="
              + " ARRAY[2, 3.5, 1]";

        try (PreparedStatement p = c.prepareStatement(sql)) {
            p.setInt(1, 9);
            p.setInt(2, 1);

            try (ResultSet rs = p.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("[9.00, 2.00, 12.55]",
                             Arrays.toString((Object[]) rs.getArray(1)
                                                          .getArray()));
            }
        }
    }

    /** null elements, also in an array of arrays, read with JDBC */
    public void testNullElement() throws SQLException {

        String[] values = {
            "i", "bi", "d", "e", "v", "c", "dt", "ts", "tz", "b", "iv", "TRUE",
            "B'1'", "CAST(v AS CLOB)", "CAST(b AS BLOB)", "TIME '01:02:03'",
            "INTERVAL '1' YEAR", "UUID()", "ARRAY[i, 2]", "ARRAY[NULL, v]",
            "ARRAY[ARRAY[i], NULL]"
        };

        for (String value : values) {
            String sql = "SELECT ARRAY[NULL, " + value + ", NULL], CAST(NULL AS"
                         + " INT ARRAY) FROM t WHERE i = 5";

            try (ResultSet rs = s.executeQuery(sql)) {
                rs.next();
                assertNull(rs.getArray(2));

                java.sql.Array array    = rs.getArray(1);
                Object[]       elements = (Object[]) array.getArray();

                assertEquals(value, 3, elements.length);
                assertNull(value, elements[0]);
                assertNotNull(value, elements[1]);
                assertNull(value, elements[2]);

                elements = (Object[]) array.getArray(2, 2);

                assertEquals(value, 2, elements.length);
                assertNotNull(value, elements[0]);
                assertNull(value, elements[1]);

                try (ResultSet rows = array.getResultSet()) {
                    for (int i = 1; i <= 3; i++) {
                        assertTrue(value, rows.next());
                        assertEquals(value, i, rows.getInt(1));
                        assertEquals(value, i != 2, rows.getObject(2) == null);
                        assertEquals(value, i != 2, rows.wasNull());
                    }

                    assertFalse(value, rows.next());
                }
            }
        }

        // the elements of an array in an array
        try (ResultSet rs = s.executeQuery(
                "SELECT ARRAY[ARRAY[1, NULL], NULL, ARRAY[]] FROM t")) {
            rs.next();

            Object[] outer = (Object[]) rs.getArray(1).getArray();
            Object[] inner =
                (Object[]) ((java.sql.Array) outer[0]).getArray();

            assertEquals("[1, null]", Arrays.toString(inner));
            assertNull(outer[1]);

            inner = (Object[]) ((java.sql.Array) outer[2]).getArray();

            assertEquals(0, inner.length);
        }
    }

    /** the size of a column in the metadata */
    public void testDisplaySize() throws SQLException {

        Object[][] rows = {
            { "INT ARRAY[10]", 7 + 12 * 10 },
            { "VARCHAR(20) ARRAY[3]", 7 + 21 * 3 },
            { "VARCHAR(10000000) ARRAY[100]", 1000000107 },
            { "VARCHAR(10000000) ARRAY[214]", 2140000221 },
            { "VARCHAR(10000000) ARRAY[215]", Integer.MAX_VALUE },
            { "VARCHAR(10000000) ARRAY", Integer.MAX_VALUE },
            { "VARCHAR(16777216) ARRAY[256]", Integer.MAX_VALUE },
            { "VARCHAR(5) ARRAY[1000000]", 6000007 },
            { "VARCHAR(100000) ARRAY[100] ARRAY[1000]", Integer.MAX_VALUE },
            { "INT ARRAY[2] ARRAY[3]", 7 + (7 + 12 * 2 + 1) * 3 }
        };

        for (Object[] row : rows) {
            s.execute("CREATE TABLE a(x " + row[0] + ")");

            try (ResultSet rs = s.executeQuery("SELECT x FROM a")) {
                assertEquals(row[0].toString(), row[1],
                             rs.getMetaData().getColumnDisplaySize(1));
            }

            try (ResultSet rs = c.getMetaData().getColumns(null, null, "A",
                    "X")) {
                assertTrue(rs.next());
                assertTrue(row[0].toString(), rs.getInt("COLUMN_SIZE") >= 0);
            }

            s.execute("DROP TABLE a");
        }
    }

    public void testRefused() {

        String[][] rows = {
            { "ARRAY[1, 'a']", "42562" }, { "ARRAY[i, v]", "42562" },
            { "ARRAY[TRUE, 1]", "42562" }, { "ARRAY[dt, 1]", "42562" },
            { "ARRAY[1, ARRAY[1]]", "42562" }, { "ARRAY[?]", "42567" }
        };

        for (String[] row : rows) {
            try {
                s.executeQuery("SELECT " + row[0] + " FROM t");
                fail(row[0]);
            } catch (SQLException e) {
                assertEquals(row[0] + ' ' + e, row[1], e.getSQLState());
            }
        }
    }
}
