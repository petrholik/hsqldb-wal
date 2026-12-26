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
 * The numbers of LIMIT, OFFSET, FETCH and TOP: constants of all sizes,
 * parameters and values of all types.
 */
@ForSubject(SortAndSlice.class)
public class LimitValueTest extends TestCase {

    private static final int ROWS = 5;

    /** the queries return the numbers 1 to 5 in the order */
    private static final String[] QUERIES = {
        "SELECT i FROM t", "SELECT i FROM t ORDER BY i",
        "SELECT i FROM t ORDER BY n DESC",
        "SELECT i FROM t ORDER BY n + 0 DESC",
        "SELECT i FROM t WHERE i > 0", "SELECT DISTINCT i FROM t ORDER BY i",
        "SELECT i FROM t GROUP BY i ORDER BY i",
        "SELECT i FROM t WHERE i < 3 UNION SELECT i FROM t ORDER BY i",
        "SELECT i FROM t WHERE i < 3 UNION ALL SELECT i FROM t WHERE i > 2",
        "(SELECT i FROM t) ORDER BY i",
        "SELECT * FROM (VALUES (1), (2), (3), (4), (5)) v(i) WHERE i > 0"
    };

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:limitvalue", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(i INT PRIMARY KEY, n INT)");
        s.execute("CREATE INDEX x ON t(n)");

        for (int i = 1; i <= ROWS; i++) {
            s.execute("INSERT INTO t VALUES (" + i + ", " + -i + ')');
        }
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private static String read(ResultSet rs) throws SQLException {

        StringBuilder sb = new StringBuilder();

        while (rs.next()) {
            sb.append(rs.getString(1)).append(' ');
        }

        rs.close();

        return sb.toString().trim();
    }

    private String get(String sql) {

        try {
            return read(s.executeQuery(sql));
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** the numbers after the skipped ones */
    private static String getExpected(double offset, double limit) {

        StringBuilder sb = new StringBuilder();

        for (int i = 1; i <= ROWS; i++) {
            if (i > offset && i <= offset + limit) {
                sb.append(i).append(' ');
            }
        }

        return sb.toString().trim();
    }

    private static final String[] NUMBERS = {
        "0", "1", "2", "4", "5", "6", "2147483642", "2147483646",
        "2147483647", "2147483648", "2147483649", "4294967295", "4294967296",
        "4294967297", "9223372036854775806", "9223372036854775807",
        "9223372036854775808", "18446744073709551617",
        "100000000000000000000000000000"
    };

    public void testConstants() {

        for (String query : QUERIES) {
            for (String offset : NUMBERS) {
                double skip = Double.parseDouble(offset);

                assertEquals(query + offset,
                             getExpected(skip, Double.MAX_VALUE),
                             get(query + " OFFSET " + offset + " ROWS"));

                for (String limit : NUMBERS) {
                    double count = Double.parseDouble(limit);
                    String name  = query + ' ' + offset + ' ' + limit;

                    // LIMIT 0 returns all the rows, FETCH 0 is refused
                    String expected = getExpected(skip, count == 0
                                                        ? Double.MAX_VALUE
                                                        : count);

                    assertEquals(name, expected,
                                 get(query + " LIMIT " + limit + " OFFSET "
                                     + offset));
                    assertEquals(name, expected,
                                 get(query + " LIMIT " + offset + ", "
                                     + limit));
                    assertEquals(name, expected,
                                 get(query + " OFFSET " + offset + " LIMIT "
                                     + limit));
                    assertEquals(name, count == 0
                                       ? "2201W"
                                       : expected,
                                 get(query + " OFFSET " + offset
                                     + " ROWS FETCH NEXT " + limit
                                     + " ROWS ONLY"));
                    assertEquals(name, "" + (expected.isEmpty()
                                             ? 0
                                             : expected.split(" ").length),
                                 get("SELECT COUNT(*) FROM (" + query
                                     + " LIMIT " + limit + " OFFSET " + offset
                                     + ')'));
                }
            }
        }
    }

    public void testTop() {

        for (String limit : NUMBERS) {
            double count    = Double.parseDouble(limit);
            String expected = getExpected(0, count == 0
                                             ? Double.MAX_VALUE
                                             : count);

            assertEquals(limit, expected,
                         get("SELECT TOP " + limit + " i FROM t"));
            assertEquals(limit, expected,
                         get("SELECT TOP " + limit
                             + " i FROM t ORDER BY i"));

            for (String offset : NUMBERS) {
                double skip = Double.parseDouble(offset);

                expected = getExpected(skip, count == 0
                                             ? Double.MAX_VALUE
                                             : count);

                assertEquals(limit, expected,
                             get("SELECT LIMIT " + offset + ' ' + limit
                                 + " i FROM t"));
            }
        }
    }

    /** in these modes zero means no rows */
    public void testZeroLimit() throws SQLException {

        for (String mode : new String[]{ "PGS", "MYS" }) {
            s.execute("SET DATABASE SQL SYNTAX " + mode + " TRUE");

            for (String query : QUERIES) {
                assertEquals(query, "", get(query + " LIMIT 0"));
                assertEquals(query, "", get(query + " LIMIT 0 OFFSET 1"));
                assertEquals(query, "", get(query + " LIMIT 0 OFFSET 0"));
                assertEquals(query, "2 3 4 5",
                             get(query + " LIMIT 5000000000 OFFSET 1"));
                assertEquals(query, "1", get(query + " LIMIT 1"));
            }

            s.execute("SET DATABASE SQL SYNTAX " + mode + " FALSE");
        }
    }

    public void testParameters() throws SQLException {

        for (String query : QUERIES) {
            PreparedStatement p = c.prepareStatement(query
                + " LIMIT ? OFFSET ?");

            for (int limit : new int[]{ 0, 1, 3, 5, Integer.MAX_VALUE }) {
                for (int offset : new int[]{ 0, 1, 4, 5, Integer.MAX_VALUE }) {
                    p.setInt(1, limit);
                    p.setLong(2, offset);
                    assertEquals(query + limit + ' ' + offset,
                                 getExpected(offset, limit == 0
                                                     ? Double.MAX_VALUE
                                                     : limit),
                                 read(p.executeQuery()));
                }
            }

            Object[][] refused = {
                { -1, 0, "2201W" }, { null, 0, "2201W" }, { 1, -1, "2201X" },
                { 1, null, "2201X" }, { Integer.MIN_VALUE, 0, "2201W" }
            };

            for (Object[] row : refused) {
                p.setObject(1, row[0]);
                p.setObject(2, row[1]);

                try {
                    p.executeQuery();
                    fail(query + row[0] + ' ' + row[1]);
                } catch (SQLException e) {
                    assertEquals(row[2], e.getSQLState());
                }
            }

            p.close();
        }
    }

    /** the number is a column of the outer query */
    public void testTypes() throws SQLException {

        s.execute("CREATE TABLE u(k INT PRIMARY KEY, a TINYINT, b SMALLINT,"
                  + " c INT, d BIGINT, e DECIMAL(20), f NUMERIC(20, 0))");
        s.execute("INSERT INTO u VALUES (1, 0, 0, 0, 0, 0, 0), (2, 1, 1, 1, 1,"
                  + " 1, 1), (3, 3, 3, 3, 3, 3, 3), (4, 127, 32767, 2147483647,"
                  + " 9223372036854775807, 99999999999999999999,"
                  + " 99999999999999999999), (5, -1, -1, -1, -1, -1, -1),"
                  + " (6, -128, -32768, -2147483648, -9223372036854775808,"
                  + " -99999999999999999999, -99999999999999999999), (7, NULL,"
                  + " NULL, NULL, NULL, NULL, NULL)");

        String[][] rows = {
            { "12345", "12345" }, { "1", "2345" }, { "123", "45" },
            { "12345", "" }, { "2201W", "2201X" }, { "2201W", "2201X" },
            { "2201W", "2201X" }
        };

        for (String column : new String[]{ "a", "b", "c", "d", "e", "f" }) {
            for (int i = 0; i < rows.length; i++) {
                String where = " FROM u WHERE k = " + (i + 1);

                assertEquals(column + i, rows[i][0],
                             join(get("SELECT ARRAY(SELECT t.i FROM t ORDER BY"
                                      + " t.i LIMIT u." + column + ")"
                                      + where)));
                assertEquals(column + i, rows[i][1],
                             join(get("SELECT ARRAY(SELECT t.i FROM t ORDER BY"
                                      + " t.i OFFSET u." + column + " ROWS)"
                                      + where)));
            }
        }
    }

    private static String join(String array) {
        return array.replaceAll("ARRAY|[\\[\\],]", "");
    }

    public void testRefused() {

        for (String query : QUERIES) {
            for (String limit : new String[] {
                "1.5", "1.0", "1E0", "'1'", "X'01'", "0.0"
            }) {
                assertEquals(limit, "42563", get(query + " LIMIT " + limit));
                assertEquals(limit, "42563",
                             get(query + " OFFSET " + limit + " ROWS"));
            }

            assertTrue(query, get(query + " LIMIT -1").startsWith("425"));
        }

        for (String limit : new String[]{ "1.5", "1E0", "'1'", "0.0" }) {
            assertEquals(limit, "42563",
                         get("SELECT TOP " + limit + " i FROM t"));
            assertEquals(limit, "42563",
                         get("SELECT LIMIT 0 " + limit + " i FROM t"));
            assertEquals(limit, "42563",
                         get("SELECT LIMIT " + limit + " 1 i FROM t"));
        }
    }

    public void testMaxRows() throws SQLException {

        for (String query : QUERIES) {
            s.setMaxRows(2);
            assertEquals(query, "1 2", get(query + " LIMIT 9999999999"));
            assertEquals(query, "4 5",
                         get(query + " LIMIT 9999999999 OFFSET 3"));
            assertEquals(query, "5",
                         get(query + " LIMIT 9999999999 OFFSET 4"));
            assertEquals(query, "", get(query + " OFFSET 9999999999 ROWS"));
            s.setMaxRows(Integer.MAX_VALUE);
            assertEquals(query, "4 5",
                         get(query + " LIMIT 9999999999 OFFSET 3"));
            s.setMaxRows(0);
        }
    }

    /** the number is stored with the view */
    public void testView() throws SQLException {

        s.execute("CREATE VIEW v AS SELECT i FROM t ORDER BY i LIMIT"
                  + " 9223372036854775807 OFFSET 2");
        s.execute("CREATE VIEW w AS SELECT i FROM t OFFSET 5000000000 ROWS");
        assertEquals("3 4 5", get("SELECT i FROM v"));
        assertEquals("4", get("SELECT i FROM v WHERE i = 4"));
        assertEquals("", get("SELECT i FROM w"));
        assertEquals("0", get("SELECT COUNT(*) FROM w"));
    }

    public void testChanges() throws SQLException {

        assertEquals(1, s.executeUpdate("UPDATE t SET n = 0 WHERE i > 1 LIMIT"
                                        + " 1"));
        assertEquals(4, s.executeUpdate("UPDATE t SET n = 0 WHERE i > 1 LIMIT"
                                        + " 5000000000"));
        assertEquals(1, s.executeUpdate("DELETE FROM t WHERE i > 1 LIMIT 1"));
        assertEquals(3, s.executeUpdate("DELETE FROM t WHERE i > 1 LIMIT"
                                        + " 9999999999999999999999999"));
        assertEquals("1", get("SELECT i FROM t"));
    }
}
