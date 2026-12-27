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
 * The spaces before and after a text are ignored when it is converted to
 * another type. A CHAR(n) value, which is filled with spaces, was converted
 * only to a number or to BOOLEAN.
 */
@ForSubject(Scanner.class)
public class TextCastTest extends TestCase {

    /** type, text, SQL state of an invalid text */
    private static final String[][] VALUES = {
        { "INTEGER", "12", "22018" }, { "BIGINT", "-12", "22018" },
        { "DECIMAL(5,2)", "1.50", "22018" }, { "DOUBLE", "1.5E3", "22018" },
        { "BOOLEAN", "TRUE", "22018" }, { "DATE", "2020-02-29", "22007" },
        { "TIME(0)", "10:20:30", "22007" },
        { "TIME(3)", "10:20:30.123", "22007" },
        { "TIME(0) WITH TIME ZONE", "10:20:30+3:00", "22007" },
        { "TIMESTAMP(0)", "2020-02-29 10:20:30", "22007" },
        { "TIMESTAMP(6)", "2020-02-29 10:20:30.123456", "22007" },
        { "TIMESTAMP(0)", "2020-02-29", "22007" },
        { "TIMESTAMP(0) WITH TIME ZONE", "2020-02-29 10:20:30-3:30", "22007" },
        { "INTERVAL DAY(3)", "123", "22006" },
        { "INTERVAL DAY(3)", "-5", "22006" },
        { "INTERVAL DAY(3) TO SECOND(2)", "5 6:07:08.09", "22006" },
        { "INTERVAL HOUR TO MINUTE", "5:06", "22006" },
        { "INTERVAL YEAR TO MONTH", "5-06", "22006" },
        { "INTERVAL MONTH", "INTERVAL '5' MONTH", "22006" },
        { "UUID", "01020304-0000-0000-0000-00000000000a", "22018" },
        { "BINARY(3)", "01020a", "22018" }, { "VARBINARY(9)", "0102", "22018" },
        { "BIT(3)", "101", "22018" }, { "BIT VARYING(9)", "0101", "22018" }
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:textcast", "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String sql) {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }
        } catch (SQLException e) {
            return e.getSQLState();
        }

        return sb.toString().trim();
    }

    private static String quote(String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    public void testCast() throws SQLException {

        for (String[] row : VALUES) {
            String type     = row[0];
            String text     = row[1];
            String expected = get("SELECT CAST(" + quote(text) + " AS " + type
                                  + ") FROM (VALUES 1)");

            assertFalse(type, expected.isEmpty() || expected.equals(row[2]));
            s.execute("CREATE TABLE t(id INT PRIMARY KEY, c CHAR(60), v"
                      + " VARCHAR(60), x " + type + ")");
            s.execute("INSERT INTO t VALUES (1, " + quote(text) + ", "
                      + quote("   " + text + " ") + ", " + quote(text) + ")");

            for (String value : new String[]{ "c", "v", quote(text + "  "),
                    quote("  " + text), quote(" " + text + "  ") }) {
                String message = type + " " + value;

                assertEquals(message, expected,
                             get("SELECT CAST(" + value + " AS " + type
                                 + ") FROM t"));
                assertEquals(message, expected,
                             get("SELECT x FROM t WHERE x = CAST(" + value
                                 + " AS " + type + ")"));

                // converted by the comparison
                assertEquals(message, "1",
                             get("SELECT id FROM t WHERE x = " + value));
                assertEquals(message, "",
                             get("SELECT id FROM t WHERE x <> " + value));
                assertEquals(message, "1",
                             get("SELECT id FROM t WHERE ARRAY[x] = ARRAY["
                                 + value + "]"));

                // converted by the assignment
                assertEquals(1, s.executeUpdate("UPDATE t SET x = NULL"));
                assertEquals(1, s.executeUpdate("UPDATE t SET x = " + value));
                assertEquals(message, expected, get("SELECT x FROM t"));
                assertEquals(1, s.executeUpdate("INSERT INTO t(id, x) SELECT 2,"
                                                + " " + value + " FROM t"));
                assertEquals(message, expected,
                             get("SELECT x FROM t WHERE id = 2"));
                assertEquals(1, s.executeUpdate("DELETE FROM t WHERE id = 2"));
            }

            checkParameter(type, text, expected);
            checkInvalid(type, text, row[2]);

            // the type of the column is changed
            s.execute("ALTER TABLE t ALTER COLUMN c SET DATA TYPE " + type);
            s.execute("ALTER TABLE t ALTER COLUMN v SET DATA TYPE " + type);
            assertEquals(type, expected, get("SELECT c FROM t"));
            assertEquals(type, expected, get("SELECT v FROM t"));
            s.execute("DROP TABLE t");
        }
    }

    private void checkParameter(String type, String text,
                                String expected) throws SQLException {

        try (PreparedStatement ps = c.prepareStatement("SELECT CAST(CAST(? AS"
                + " VARCHAR(80)) AS " + type + ") FROM t WHERE x = ?")) {
            ps.setString(1, "  " + text + " ");
            ps.setString(2, " " + text + "   ");

            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(type, rs.next());
                assertEquals(type, expected, rs.getString(1));
            }
        }
    }

    private void checkInvalid(String type, String text, String state) {

        String  end   = text.substring(text.length() - 1);
        boolean empty = type.startsWith("BI")
                        && (type.contains("BINARY") || type.startsWith("BIT"))
                        || type.startsWith("VARBINARY");

        for (String value : new String[] {
            text.substring(0, text.length() - 1) + " " + end, text + " x",
            "x " + text, text + "\t", text + "\u00a0"
        }) {
            if (type.equals("BIGINT") || type.startsWith("INT")
                    || type.startsWith("D") || type.equals("BOOLEAN")) {

                // white space is allowed by the scanner of numbers
                if (value.endsWith("\t") || value.endsWith("\u00a0")
                        || !value.contains("x")) {
                    continue;
                }
            }

            String result = get("SELECT CAST(" + quote(value) + " AS " + type
                                + ") FROM t");

            assertEquals(type + " [" + value + "]", state, result);
        }

        for (String value : new String[]{ "", " ", "    " }) {
            String result = get("SELECT CAST(" + quote(value) + " AS " + type
                                + ") FROM t");

            if (empty) {
                assertEquals(type,
                             get("SELECT CAST('' AS " + type + ") FROM t"),
                             result);
                assertFalse(type, state.equals(result));
            } else {
                assertEquals(type + " [" + value + "]", state, result);
            }
        }
    }

    /** a literal is not converted */
    public void testLiterals() {

        String[][] literals = {
            { "DATE ' 2020-01-01'", "22007" },
            { "DATE '2020-01-01 '", "22007" },
            { "TIME ' 10:20:30'", "22006" }, { "TIME '10:20:30 '", "22009" },
            { "TIMESTAMP '2020-01-01 10:20:30 '", "22007" }
        };

        for (String[] row : literals) {
            assertEquals(row[0], row[1],
                         get("SELECT " + row[0] + " FROM (VALUES 1)"));
        }

        for (String literal : new String[]{ "INTERVAL '1 ' DAY",
                "INTERVAL ' 1' DAY", "INTERVAL ' 1:02' HOUR TO MINUTE" }) {
            assertEquals(literal, "22006",
                         get("SELECT " + literal + " FROM (VALUES 1)"));
        }
    }

    /** CHAR columns are compared and joined with columns of other types */
    public void testJoin() throws SQLException {

        s.execute("CREATE TABLE a(c CHAR(12), i CHAR(5), g DATE GENERATED"
                  + " ALWAYS AS (CAST(c AS DATE)))");
        s.execute("CREATE TABLE b(d DATE PRIMARY KEY, i INTERVAL DAY)");
        s.execute("INSERT INTO a(c, i) VALUES ('2020-01-01', '1'),"
                  + " ('2020-01-02', '2'), ('2020-01-03', '3'), (NULL, NULL)");
        s.execute("INSERT INTO b VALUES ('2020-01-02', '2'), ('2020-01-03',"
                  + " '4')");
        assertEquals("2020-01-02 2020-01-03",
                     get("SELECT d FROM a JOIN b ON a.c = b.d ORDER BY d"));
        assertEquals("2020-01-02 2020-01-03",
                     get("SELECT d FROM a JOIN b ON b.d = a.c ORDER BY d"));
        assertEquals("2020-01-02",
                     get("SELECT d FROM a JOIN b ON b.i = a.i ORDER BY d"));
        assertEquals("2020-01-01 2020-01-02 2020-01-03",
                     get("SELECT g FROM a WHERE g IS NOT NULL ORDER BY g"));
    }
}
