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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * BETWEEN is the same as two comparisons, also when the three values have
 * different types. A constant text that was compared with a date and with a
 * text failed with an internal error, because the first comparison changed
 * the constant that the other one uses too.
 */
@ForSubject(ExpressionLogical.class)
public class BetweenTest extends TestCase {

    private static final String[] VALUES = {
        "i", "bi", "dc", "e", "d", "ts", "tz", "tm", "v", "w", "c", "b", "bt",
        "vb", "u", "di", "yi", "cl", "bl", "a", "1", "1.5", "2E0",
        "'2020-01-15'", "'2020-01-15 10:20:30'", "'10:20:30'", "'1'", "'text'",
        "DATE '2020-01-15'", "TIMESTAMP '2020-01-15 10:20:30'", "X'01'",
        "INTERVAL '1' DAY", "TRUE", "NULL"
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:between", "SA", "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(id INT PRIMARY KEY, i INT, bi BIGINT, dc"
                  + " DECIMAL(5,2), e DOUBLE, d DATE, ts TIMESTAMP(0), tz"
                  + " TIMESTAMP(0) WITH TIME ZONE, tm TIME(0), v VARCHAR(20),"
                  + " w VARCHAR(20), c CHAR(12), b BOOLEAN, bt BIT(3), vb"
                  + " VARBINARY(10), u UUID, di INTERVAL DAY, yi INTERVAL YEAR,"
                  + " cl CLOB(100), bl BLOB(100), a INT ARRAY)");
        s.execute("INSERT INTO t VALUES (1, 1, 1, 1.5, 1.5E0, '2020-01-10',"
                  + " '2020-01-20 10:20:30', '2020-01-20 10:20:30+1:00',"
                  + " '10:20:30', '2020-01-20', '1', '2020-01-10', TRUE,"
                  + " B'101', X'01', '01020304-0000-0000-0000-000000000001',"
                  + " INTERVAL '1' DAY, INTERVAL '1' YEAR, 'a', X'01',"
                  + " ARRAY[1])");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String sql) {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        } catch (SQLException e) {
            assertFalse(sql + " " + e, "S1000".equals(e.getSQLState()));

            return e.getSQLState();
        }

        return sb.toString().trim();
    }

    private String count(String condition) {
        return get("SELECT COUNT(*) FROM t WHERE " + condition);
    }

    /** all combinations of types */
    public void testAllTypes() {

        int found = 0;

        for (String x : VALUES) {
            for (String y : VALUES) {
                for (String z : VALUES) {
                    String between = x + " BETWEEN " + y + " AND " + z;
                    String result  = count(between);
                    String low     = count(x + " >= " + y);
                    String high    = count(x + " <= " + z);

                    // the null takes the type of y
                    if (x.equals("NULL") && result.length() == 5) {
                        continue;
                    }

                    if (low.length() == 5 || high.length() == 5) {

                        // one of the comparisons is refused or fails, the
                        // second one is not calculated after the first is
                        // false
                        assertTrue(between + " " + result + " " + low + " "
                                   + high, result.equals(low)
                                           || result.equals(high)
                                           || result.equals("0"));
                        continue;
                    }

                    String expected = low.equals("1") && high.equals("1")
                                      ? "1"
                                      : "0";

                    assertEquals(between, expected, result);
                    assertEquals(between, expected,
                                 count(x + " >= " + y + " AND " + x + " <= "
                                       + z));

                    if ("1".equals(expected)) {
                        found++;

                        assertEquals(between, "0",
                                     count(x + " NOT BETWEEN " + y + " AND "
                                           + z));
                        assertEquals(between, "1",
                                     count(x + " BETWEEN SYMMETRIC " + z
                                           + " AND " + y));
                    }
                }
            }
        }

        assertTrue("" + found, found > 200);
    }

    /** a constant with texts and dates */
    public void testConstant() {

        String[][] rows = {
            { "'2020-01-15' BETWEEN d AND ts", "1" },
            { "'2020-01-15' BETWEEN d AND v", "1" },
            { "'2020-01-15' BETWEEN c AND ts", "1" },
            { "'2020-01-15' BETWEEN c AND v", "1" },
            { "'2020-01-15' BETWEEN w AND ts", "1" },
            { "'2020-01-15' BETWEEN d AND w", "0" },
            { "'2020-01-20 10:20:31' BETWEEN d AND ts", "0" },
            { "'2020-01-20 10:20:30' BETWEEN d AND ts", "1" },
            { "'2020-01-20 10:20:30' BETWEEN ts AND v", "0" },
            { "'2020-01-10' BETWEEN d AND d", "1" },
            { "'2020-01-10 00:00:01' BETWEEN d AND d", "0" },
            { "'2020-01-15' NOT BETWEEN d AND v", "0" },
            { "'2020-01-15' BETWEEN SYMMETRIC v AND d", "1" },
            { "'2020-01-15' BETWEEN ASYMMETRIC v AND d", "0" },
            { "'text' BETWEEN d AND v", "22007" },
            { "'text' BETWEEN v AND d", "22007" },
            { "'10:20:30' BETWEEN tm AND v", "1" },
            { "'2020-01-10' BETWEEN vb AND d", "1" },
            { "CASE '2020-01-20' WHEN d THEN 1 WHEN v THEN 2 ELSE 3 END = 2",
              "1" },
            { "CASE '2020-01-10' WHEN v THEN 1 WHEN d THEN 2 ELSE 3 END = 2",
              "1" },
            { "CASE '2020-01-10' WHEN ts THEN 1 WHEN c THEN 2 ELSE 3 END = 2",
              "1" }, { "NULLIF('2020-01-10', d) IS NULL", "1" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1], count(row[0]));
        }
    }

    /** in definitions, with an index and with parameters */
    public void testStored() throws SQLException {

        s.execute("CREATE VIEW x AS SELECT id FROM t WHERE '2020-01-15' BETWEEN"
                  + " d AND v");
        assertEquals("1", get("SELECT * FROM x"));
        s.execute("CREATE TABLE y(d DATE, v VARCHAR(20), g INT GENERATED ALWAYS"
                  + " AS (CASE WHEN '2020-01-15' BETWEEN d AND v THEN 1 ELSE 2"
                  + " END), CHECK ('2020-01-16' NOT BETWEEN v AND d))");
        s.execute("INSERT INTO y(d, v) VALUES ('2020-01-10', '2020-01-20'),"
                  + " ('2020-01-10', '2020-01-12')");
        assertEquals("1 2", get("SELECT g FROM y ORDER BY g"));

        for (String index : new String[]{ "d", "v", "d, v" }) {
            s.execute("CREATE INDEX i ON y(" + index + ")");
            assertEquals("1", get("SELECT g FROM y WHERE '2020-01-15' BETWEEN d"
                                  + " AND v"));
            s.execute("DROP INDEX i");
        }

        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM y WHERE CAST(? AS VARCHAR(20)) BETWEEN d"
                + " AND v")) {
            for (String[] row : new String[][]{ { "2020-01-15", "1" },
                                                { "2020-01-11", "2" },
                                                { "2020-01-09", "0" } }) {
                ps.setString(1, row[0]);

                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    assertEquals(row[0], row[1], rs.getString(1));
                }
            }
        }
    }
}
