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

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.UUID;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A parameter as the first argument of NULLIF has the type of the second one,
 * the same as in CASE and COALESCE.
 */
@ForSubject(ExpressionOp.class)
public class NullIfParameterTest extends WaitTestCase {

    private static final UUID uuid =
        UUID.fromString("01020304-0000-0000-0000-000000000001");

    private String get(Connection c, String sql,
                       Object... values) throws SQLException {

        try (PreparedStatement p = c.prepareStatement(sql)) {
            // the second execution uses the same statement
            String result = null;

            for (int i = 0; i < 2; i++) {
                StringBuilder sb = new StringBuilder();

                for (int j = 0; j < values.length; j++) {
                    p.setObject(j + 1, values[j]);
                }

                try (ResultSet rs = p.executeQuery()) {
                    while (rs.next()) {
                        sb.append(rs.getString(1)).append(' ');
                    }
                }

                assertTrue(sql, result == null
                                || result.equals(sb.toString().trim()));

                result = sb.toString().trim();
            }

            return result;
        }
    }

    private void createTable() throws SQLException {

        s.execute("CREATE TABLE p(id INT PRIMARY KEY, v VARCHAR(5), h CHAR(5),"
                  + " n DECIMAL(9,2), f DOUBLE, g BIGINT, d DATE,"
                  + " z TIMESTAMP, b BOOLEAN, u UUID, y VARBINARY(5),"
                  + " c CLOB(100), m SMALLINT, e INTERVAL DAY)");
        s.execute("INSERT INTO p VALUES (1, 'abc', 'abc', 1.25, 2.5E0,"
                  + " 9000000000, DATE '2020-01-02', TIMESTAMP '2020-01-02"
                  + " 03:04:05', TRUE, CAST('" + uuid + "' AS UUID), X'0102',"
                  + " 'abc', 7, INTERVAL '3' DAY)");
    }

    /** column, equal value, another value, its text */
    private static final Object[][] VALUES = {
        { "v", "abc", "ab", "ab" }, { "v", "abc", "abcdefgh", "abcdefgh" },
        { "v", "abc", "", "" }, { "h", "abc", "x", "x" },
        { "n", new BigDecimal("1.25"), new BigDecimal("1.26"), "1.26" },
        { "f", 2.5, 2.25, "2.25E0" }, { "g", 9000000000L, 5, "5" },
        { "id", 1, 2, "2" }, { "id", "1", "2", "2" },
        { "d", Date.valueOf("2020-01-02"), Date.valueOf("2020-01-03"),
          "2020-01-03" },
        { "z", "2020-01-02 03:04:05", "2020-01-02 03:04:06",
          "2020-01-02 03:04:06.000000" },
        { "b", true, false, "FALSE" }, { "u", uuid, new UUID(1, 2),
          "00000000-0000-0001-0000-000000000002" },
        { "y", new byte[]{ 1, 2 }, new byte[]{ 1, 3 }, "0103" },
        { "c", "abc", "x", "x" }, { "m", 7, 70000, "70000" },
        { "e", "3", "4", "4" }
    };

    private void checkTypes(Connection c) throws SQLException {

        for (Object[] row : VALUES) {
            String sql = "SELECT NULLIF(?, " + row[0] + ") FROM p";

            assertEquals(sql, "null", get(c, sql, row[1]));
            assertEquals(sql, row[3], get(c, sql, row[2]));
            assertEquals(sql, "null", get(c, sql, new Object[]{ null }));

            // the same expression with CASE
            sql = "SELECT CASE WHEN CAST(NULL AS INT) IS NULL THEN NULLIF(?, "
                  + row[0] + ") ELSE " + row[0] + " END FROM p";

            assertEquals(sql, "null", get(c, sql, row[1]));
            assertEquals(sql, row[3], get(c, sql, row[2]));
        }

        try (PreparedStatement p = c.prepareStatement(
                "SELECT NULLIF(?, n), NULLIF(?, v), NULLIF(?, m) FROM p")) {
            assertEquals(Types.DECIMAL,
                         p.getParameterMetaData().getParameterType(1));
            assertEquals(Types.VARCHAR,
                         p.getParameterMetaData().getParameterType(2));

            // see SmallNumberParameterTest
            assertEquals(Types.INTEGER,
                         p.getParameterMetaData().getParameterType(3));
            assertEquals(Types.DECIMAL, p.getMetaData().getColumnType(1));
            assertEquals(Types.VARCHAR, p.getMetaData().getColumnType(2));
            assertEquals(Types.INTEGER, p.getMetaData().getColumnType(3));
        }
    }

    public void testTypes() throws Exception {

        open("MVLOCKS");
        createTable();
        checkTypes(admin);
    }

    public void testNetwork() throws Exception {

        open("MVLOCKS");
        createTable();

        Server server = startServer(db, false);

        try (Connection c = connect(server)) {
            checkTypes(c);
        } finally {
            server.stop();
        }
    }

    /** the usual use for empty texts of a form */
    public void testChanges() throws Exception {

        open("MVLOCKS");
        createTable();

        try (PreparedStatement insert = admin.prepareStatement(
                 "INSERT INTO p(id, v, n) VALUES (NULLIF(?, 0),"
                 + " NULLIF(?, ''), NULLIF(?, 0.00))");
             PreparedStatement update = admin.prepareStatement(
                 "UPDATE p SET v = NULLIF(?, ''), n = NULLIF(?, id)"
                 + " WHERE id = NULLIF(?, -1)")) {
            insert.setInt(1, 2);
            insert.setString(2, "");
            insert.setBigDecimal(3, new BigDecimal("0"));
            assertEquals(1, insert.executeUpdate());
            insert.setInt(1, 3);
            insert.setString(2, "abcde");
            insert.setBigDecimal(3, new BigDecimal("1.75"));
            assertEquals(1, insert.executeUpdate());
            assertEquals("2 null null 3 abcde 1.75",
                         get(s, "SELECT id, v, n FROM p WHERE id > 1 ORDER BY"
                                + " id"));

            // the limits of the columns hold
            insert.setInt(1, 4);
            insert.setString(2, "abcdef");

            try {
                insert.executeUpdate();
                fail();
            } catch (SQLException e) {
                assertEquals("22001", e.getSQLState());
            }

            insert.setInt(1, 0);
            insert.setString(2, "a");

            try {
                insert.executeUpdate();
                fail();
            } catch (SQLException e) {
                assertEquals("23502", e.getSQLState());
            }

            update.setString(1, "x");
            update.setInt(2, 3);
            update.setInt(3, 3);
            assertEquals(1, update.executeUpdate());
            update.setInt(3, -1);
            assertEquals(0, update.executeUpdate());
            assertEquals("x null", get(s, "SELECT v, n FROM p WHERE id = 3"));
        }
    }

    /** NULLIF inside other expressions */
    public void testNested() throws Exception {

        open("MVLOCKS");
        createTable();

        for (Object[] row : new Object[][] {
            { "COALESCE(NULLIF(?, ''), v)", "", "abc" },
            { "COALESCE(NULLIF(?, ''), v)", "q", "q" },
            { "COALESCE(NULLIF(?, id), 5)", 1, "5" },
            { "NULLIF(NULLIF(?, 1), 2)", 1, "null" },
            { "NULLIF(NULLIF(?, 1), 2)", 2, "null" },
            { "NULLIF(NULLIF(?, 1), 2)", 3, "3" },
            { "NULLIF(id, NULLIF(?, 5))", 1, "null" },
            { "NULLIF(?, 1) + 1", 2, "3" }, { "1 + NULLIF(?, 1)", 1, "null" },
            { "NULLIF(?, '') || 'z'", "y", "yz" },
            { "UPPER(NULLIF(?, 'a'))", "b", "B" },
            { "NULLIF(?, (SELECT MAX(id) FROM p))", 1, "null" },
            { "(SELECT NULLIF(?, 5) FROM p)", 1, "1" },
            { "CASE NULLIF(?, 5) WHEN 1 THEN 'a' ELSE 'b' END", 1, "a" },
            { "CASE WHEN NULLIF(?, 5) IS NULL THEN 'a' ELSE 'b' END", 5, "a" },
            { "GREATEST(NULLIF(?, 5), id)", 7, "7" },
            { "SUM(NULLIF(?, 5))", 7, "7" },
            { "NULLIF(?, id + 1)", 2, "null" },
            { "NULLIF(CAST(? AS INT), id)", 1, "null" },
            { "NULLIF((?), id)", 1, "null" }
        }) {
            String sql = "SELECT " + row[0] + " FROM p";

            assertEquals(sql, row[2], get(admin, sql, row[1]));
        }

        assertEquals("1", get(admin, "SELECT id FROM p WHERE v = NULLIF(?,"
                                     + " '')", "abc"));
        assertEquals("", get(admin, "SELECT id FROM p WHERE v = NULLIF(?,"
                                    + " '')", ""));
        assertEquals("1", get(admin, "SELECT id FROM p WHERE NULLIF(?, '') IS"
                                     + " NULL OR v = NULLIF(?, '')", "", ""));
        assertEquals("null", get(admin, "SELECT NULLIF(v, ?) FROM p", "abc"));
        assertEquals("abc", get(admin, "SELECT NULLIF(v, ?) FROM p", "b"));
        assertEquals("2", get(admin, "SELECT COALESCE(NULLIF(?, 1), ?) FROM"
                                     + " p", 1, 2));
    }

    /** the type is not known */
    public void testUnknownType() throws Exception {

        open("MVLOCKS");
        createTable();

        for (String expression : new String[] {
            "NULLIF(?, ?)", "NULLIF(NULL, ?)", "NULLIF(?, NULL)",
            "NULLIF(NULL, NULL)", "COALESCE(?, ?)", "COALESCE(NULL, ?)",
            "CASE WHEN id = 1 THEN ? END", "CASE id WHEN 1 THEN ? END",
            "CASE WHEN id = 1 THEN ? ELSE ? END",
            "CASE ? WHEN id THEN ? ELSE NULL END"
        }) {
            try {
                admin.prepareStatement("SELECT " + expression + " FROM p");
                fail(expression);
            } catch (SQLException e) {
                assertEquals(expression + e, "42567", e.getSQLState());
            }
        }
    }
}
