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
 * A text column compared with a value of another type, whose text is longer
 * than the column. The comparison failed with "string data, right truncation"
 * and is now false.
 */
@ForSubject(ExpressionLogical.class)
public class TextComparisonTest extends TestCase {

    /** column, type, value */
    private static final String[][] VALUES = {
        { "u", "UUID", "CAST('01020304-0000-0000-0000-000000000001' AS UUID)" },
        { "di", "INTERVAL DAY(3)", "INTERVAL '100' DAY(3)" },
        { "hi", "INTERVAL HOUR TO SECOND(0)",
          "INTERVAL '1:02:03' HOUR TO SECOND(0)" },
        { "yi", "INTERVAL YEAR TO MONTH", "INTERVAL '1-2' YEAR TO MONTH" },
        { "vb", "VARBINARY(20)", "X'0102030405'" },
        { "bb", "BINARY(3)", "X'010203'" }
    };

    private static final String[] TEXTS = {
        "VARCHAR(2)", "CHAR(2)", "VARCHAR(1)", "VARCHAR(3)", "CHAR(9)"
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:textcomparison", "SA",
                                        "");
        s = c.createStatement();

        StringBuilder columns = new StringBuilder("id INT PRIMARY KEY");
        StringBuilder values  = new StringBuilder("1");

        for (String[] row : VALUES) {
            columns.append(", ").append(row[0]).append(' ').append(row[1]);
            columns.append(", t").append(row[0]).append(" VARCHAR(100)");
            values.append(", ").append(row[2]);
            values.append(", CAST(").append(row[2]);
            values.append(" AS VARCHAR(100))");
        }

        for (int i = 0; i < TEXTS.length; i++) {
            columns.append(", c").append(i).append(' ').append(TEXTS[i]);
            values.append(", '1'");
        }

        s.execute("CREATE TABLE t(" + columns + ")");
        s.execute("INSERT INTO t VALUES (" + values + ")");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e, e.getSQLState());
        }

        return sb.toString().trim();
    }

    private void check(String expected, String condition) throws SQLException {
        assertEquals(condition, expected,
                     get("SELECT id FROM t WHERE " + condition));
    }

    public void testShortText() throws SQLException {

        for (String[] row : VALUES) {
            for (String value : new String[]{ row[0], row[2] }) {
                for (int i = 0; i < TEXTS.length; i++) {
                    String column = "c" + i;

                    check("", column + " = " + value);
                    check("1", column + " <> " + value);
                    check("1", "NOT " + column + " = " + value);
                    check("", "ARRAY[" + column + "] = ARRAY[" + value + "]");
                    check("1", "NULLIF(" + column + ", " + value + ") = '1'");
                    check("1", "CASE " + column + " WHEN " + value
                               + " THEN 1 ELSE 2 END = 2");

                    // the order is that of the texts
                    for (String operator : new String[]{ "<", "<=", ">",
                                                         ">=" }) {
                        check(get("SELECT id FROM t WHERE " + column + " "
                                  + operator + " t" + row[0]),
                              column + " " + operator + " " + value);
                    }
                }
            }
        }
    }

    /** the text of the value is found */
    public void testEqualText() throws SQLException {

        for (String[] row : VALUES) {
            String length = get("SELECT CHAR_LENGTH(t" + row[0] + ") FROM t");

            for (String type : new String[]{ "VARCHAR(100)",
                                             "VARCHAR(" + length + ")",
                                             "CHAR(" + length + ")" }) {
                s.execute("CREATE TABLE x(v " + type + ")");
                s.execute("INSERT INTO x SELECT t" + row[0] + " FROM t");
                s.execute("INSERT INTO x VALUES ('1'), (NULL), ('')");

                for (int i = 0; i < 2; i++) {
                    String message = row[1] + " / " + type;

                    assertEquals(message, "1",
                                 get("SELECT COUNT(*) FROM x WHERE v = "
                                     + row[2]));
                    assertEquals(message, "1",
                                 get("SELECT COUNT(*) FROM x JOIN t ON v = "
                                     + row[0]));
                    assertEquals(message, "2",
                                 get("SELECT COUNT(*) FROM x WHERE v <> "
                                     + row[2]));
                    s.execute("CREATE INDEX i" + i + " ON x(v)");
                }

                assertEquals(1, s.executeUpdate("DELETE FROM x WHERE v = "
                                                + row[2]));
                s.execute("DROP TABLE x");
            }
        }
    }

    /** a value longer than the default length of a text */
    public void testLongBinary() throws SQLException {

        s.execute("CREATE TABLE x(v VARCHAR(100000), b VARBINARY(50000))");
        s.execute("INSERT INTO x VALUES (REPEAT('01', 50000), UNHEX(REPEAT("
                  + "'01', 50000)))");
        assertEquals("1", get("SELECT COUNT(*) FROM x WHERE v = b"));
        assertEquals("0", get("SELECT COUNT(*) FROM x WHERE v <> b"));
        s.execute("UPDATE x SET v = '01'");
        assertEquals("0", get("SELECT COUNT(*) FROM x WHERE v = b"));
    }

    /** the collation of the column is used */
    public void testCollation() throws SQLException {

        s.execute("CREATE TABLE x(v VARCHAR(5) COLLATE SQL_TEXT_UCC, w"
                  + " VARCHAR(40) COLLATE SQL_TEXT_UCC)");
        s.execute("INSERT INTO x VALUES ('ab', 'ABCDEF01-0000-0000-0000-"
                  + "000000000001')");

        String value = "CAST('abcdef01-0000-0000-0000-000000000001' AS UUID)";

        assertEquals("0", get("SELECT COUNT(*) FROM x WHERE v = " + value));
        assertEquals("1", get("SELECT COUNT(*) FROM x WHERE w = " + value));
        s.execute("CREATE INDEX i ON x(w)");
        assertEquals("1", get("SELECT COUNT(*) FROM x WHERE w = " + value));
    }

    /** in the definition of a table and with a parameter */
    public void testStored() throws SQLException {

        s.execute("CREATE TABLE x(v VARCHAR(2), u UUID, g INT GENERATED ALWAYS"
                  + " AS (CASE WHEN v = u THEN 1 ELSE 2 END), CHECK (v <> u))");
        s.execute("INSERT INTO x(v, u) VALUES ('ab', UUID()), ('ab', NULL)");
        assertEquals("2 2", get("SELECT g FROM x"));

        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM x WHERE v = CAST(? AS UUID)")) {
            ps.setString(1, "01020304-0000-0000-0000-000000000001");

            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals(0, rs.getInt(1));
            }
        }
    }
}
