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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.DateFormat;

import junit.framework.TestCase;

/**
 * The elements of the formats of dates, alone and in all pairs.
 */
@ForSubject(DateFormat.class)
public class DateFormatElementTest extends TestCase {

    private static final String VALUE =
        "TIMESTAMP '2021-01-31 15:20:30.123456789+5:30'";

    /** the elements with the text for the value */
    private static final String[][] ELEMENTS = {
        { "RRRR", "2021" }, { "YYYY", "2021" }, { "IYYY", "2021" },
        { "YY", "21" }, { "IY", "21" }, { "BC", "AD" }, { "B.C.", "AD" },
        { "AD", "AD" }, { "A.D.", "AD" }, { "MON", "Jan" },
        { "MONTH", "January" }, { "MM", "01" }, { "DAY", "Sunday" },
        { "DY", "Sun" }, { "D", "5" }, { "W", "4" }, { "IW", "04" },
        { "DD", "31" }, { "DDD", "31" }, { "HH24", "15" }, { "HH12", "03" },
        { "HH", "15" }, { "MI", "20" }, { "SS", "30" }, { "AM", "pm" },
        { "PM", "pm" }, { "A.M.", "pm" }, { "P.M.", "pm" }, { "FF1", "1" },
        { "FF2", "12" }, { "FF3", "123" }, { "FF4", "1234" },
        { "FF5", "12345" }, { "FF6", "123456" }, { "FF7", "1234567" },
        { "FF8", "12345678" }, { "FF9", "123456789" }, { "FF", "123456" },
        { "TZ", "+05:30" }, { "TZH:TZM", "+05:30" }, { "TZHTZM", "+0530" },
        { "TZH", "+0530" }, { "\"T\"", "T" }, { "\"x H 'q'\"", "x H 'q'" }
    };
    private static final String[] LITERALS = {
        " ", ",", "-", ".", "/", ":", ";", " - "
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:dateformatelement",
                                        "SA", "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(d TIMESTAMP(9) WITH TIME ZONE, f"
                  + " VARCHAR(40))");
        s.execute("INSERT INTO t(d) VALUES (" + VALUE + ')');
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(Statement st, String sql) {

        try (ResultSet rs = st.executeQuery(sql)) {
            rs.next();

            return rs.getString(1);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private void assertFormat(String format, String expected)
    throws SQLException {

        String quoted = format.replace("'", "''");

        assertEquals(format, expected,
                     get(s, "SELECT TO_CHAR(d, '" + quoted + "') FROM t"));
        assertEquals(format, expected,
                     get(s, "SELECT CAST(d AS VARCHAR(60) FORMAT '" + quoted
                         + "') FROM t"));
        s.executeUpdate("UPDATE t SET f = '" + quoted + '\'');
        assertEquals(format, expected,
                     get(s, "SELECT TO_CHAR(d, f) FROM t"));
    }

    /** the text for a format, the longest element is used */
    private static String getExpected(String format) {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < format.length(); ) {
            String[] found = null;

            for (String[] element : ELEMENTS) {
                if (format.startsWith(element[0], i)
                        && (found == null
                            || element[0].length() > found[0].length())) {
                    found = element;
                }
            }

            if (found != null) {
                sb.append(found[1]);

                i += found[0].length();
            } else if (" ,-./:;".indexOf(format.charAt(i)) >= 0) {
                sb.append(format.charAt(i++));
            } else {
                return "22007";
            }
        }

        return sb.toString();
    }

    public void testElements() throws SQLException {

        for (String[] element : ELEMENTS) {
            assertFormat(element[0], element[1]);

            if (!element[0].startsWith("\"")) {
                assertFormat(element[0].toLowerCase(Locale.ENGLISH),
                             element[1]);
            }

            for (String literal : LITERALS) {
                assertFormat(literal + element[0], literal + element[1]);
                assertFormat(element[0] + literal, element[1] + literal);
            }
        }

        assertFormat("", "");
        assertFormat("YYYY-MM-DD\"T\"HH24:MI:SS.FF3",
                     "2021-01-31T15:20:30.123");
    }

    public void testPairs() throws SQLException {

        for (String[] first : ELEMENTS) {
            for (String[] second : ELEMENTS) {

                // Java refuses more than two letters of these elements
                if (first[0].equals(second[0])) {
                    continue;
                }

                String format   = first[0] + second[0];
                String expected = lower(getExpected(format));
                String actual   = lower(
                    get(s, "SELECT TO_CHAR(d, '" + format.replace("'", "''")
                        + "') FROM t"));

                if (expected.equals(lower(first[1] + second[1]))
                        && actual.equals("22007")) {
                    assertTrue(format, sameLetter(first[0], second[0]));
                } else if (!sameLetter(first[0], second[0])) {
                    assertEquals(format, expected, actual);
                }

                for (String literal : LITERALS) {
                    format = first[0] + literal + second[0];

                    assertEquals(format, lower(getExpected(format)),
                                 lower(get(s, "SELECT TO_CHAR(d, '"
                                           + format.replace("'", "''")
                                           + "') FROM t")));
                }
            }
        }
    }

    /** with the short name of the month, Java writes PM instead of pm */
    private static String lower(String value) {
        return value.toLowerCase(Locale.ENGLISH);
    }

    /** the letters of the Java format would be joined to one element */
    private static boolean sameLetter(String first, String second) {

        String java1 = DateFormat.toJavaDatePattern(first, false);
        String java2 = DateFormat.toJavaDatePattern(second, false);

        return java1.charAt(java1.length() - 1) == java2.charAt(0);
    }

    /** the first letters of an element are not ignored */
    public void testIncomplete() throws SQLException {

        List<String> literals = Arrays.asList(" ", "-", ":", "");

        for (String[] element : ELEMENTS) {
            for (int i = 1; i < element[0].length(); i++) {
                String part = element[0].substring(0, i);

                if (!getExpected(part).equals("22007")
                        || part.startsWith("\"")) {
                    continue;
                }

                for (String literal : literals) {
                    for (String format : new String[] {
                        part, literal + part, part + literal,
                        "YYYY" + literal + part, "MI" + literal + part,
                        "HH24:MI:SS" + literal + part + literal + "YYYY",
                        "MON" + literal + part
                    }) {
                        if (getExpected(format).equals("22007")) {
                            assertFormat(format, "22007");
                        }
                    }
                }
            }
        }

        for (String format : new String[] {
            "HH24:M", "YYYYYMM", "YYYMMDD", "DD.M.YYYY", "DD.MM.Y", "HH2:MI",
            "HH24:MI:S", "SS.F", "SS.FF0", "TZM", "TZH:M", "TZH:TZ:T", "x",
            "YYYY-MM-DDTHH24", "DDTH", "Q", "J", "1", "\"abc", "YYYY\"", "A",
            "P.M", "B.C", "_", "MM_DD"
        }) {
            assertFormat(format, "22007");
            assertEquals(format, "22007",
                         get(s, "SELECT TO_DATE('2020-01-31', '" + format
                             + "') FROM t"));
            assertEquals(format, "22007",
                         get(s, "SELECT CAST('2020' AS DATE FORMAT '" + format
                             + "') FROM t"));
        }
    }

    public void testZone() {

        String[][] rows = {
            { "+05:30", "TZH:TZM", "+5:30" }, { "+0530", "TZHTZM", "+5:30" },
            { "-1130", "TZHTZM", "-11:30" }, { "+05", "TZH", "+5:00" },
            { "-05", "TZH", "-5:00" }, { "+05:30", "TZ", "+5:30" },
            { "+00:00", "TZH:TZM", "+0:00" }, { "+0530", "TZH", "+5:30" },
            { "x", "TZH", null }, { "05:30", "TZH:TZM", null },
            { "+25:00", "TZH:TZM", null }, { "", "TZH:TZM", null }
        };

        for (String[] row : rows) {
            for (String space : new String[]{ "", " " }) {
                String text   = "2021-01-31 01:20" + space + row[0];
                String format = "YYYY-MM-DD HH24:MI" + space + row[1];
                String expected = row[2] == null
                                  ? "22007"
                                  : "2021-01-31 01:20:00.000000" + row[2];

                assertEquals(text, expected,
                             get(s, "VALUES TO_TIMESTAMP_TZ('" + text + "', '"
                                 + format + "')"));
                assertEquals(text, expected,
                             get(s, "VALUES CAST('" + text
                                 + "' AS TIMESTAMP WITH TIME ZONE FORMAT '"
                                 + format + "')"));
            }
        }
    }

    /**
     * An older version ignored the letters. The definitions in its database
     * keep the meaning, a new definition with the format is refused.
     */
    public void testOlderVersion() throws Exception {

        File   dir = Files.createTempDirectory("dateformat").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            try (Connection con = DriverManager.getConnection(url, "SA", "");
                    Statement st = con.createStatement()) {
                st.execute("CREATE TABLE g(k INT, d TIMESTAMP, v VARCHAR(30)"
                           + " GENERATED ALWAYS AS (TO_CHAR(d, 'HH24:MI')), w"
                           + " VARCHAR(30) GENERATED ALWAYS AS (CAST(d AS"
                           + " VARCHAR(30) FORMAT 'HH24:MI')), x VARCHAR(30),"
                           + " y TIMESTAMP GENERATED ALWAYS AS (TO_DATE(x,"
                           + " 'YYYY-MM-DDMI')), CHECK (TO_CHAR(d, 'YYYYMI') >"
                           + " '1999'))");
                st.execute("CREATE FUNCTION f(d TIMESTAMP) RETURNS VARCHAR(30)"
                           + " RETURN TO_CHAR(d, 'HH24:MI')");
                st.execute("CREATE TRIGGER r BEFORE INSERT ON g REFERENCING"
                           + " NEW AS n FOR EACH ROW SET n.k = CAST(TO_CHAR("
                           + "n.d, 'YYYYMI') AS INT)");
                st.execute("SHUTDOWN");
            }

            File   script = new File(dir, "db.script");
            String text   = new String(Files.readAllBytes(script.toPath()),
                                       "ISO-8859-1");
            String old = text.replace("HH24:MI'", "HH24:M'")
                             .replace("YYYYMI'", "YYYYM'")
                             .replace("DDMI'", "DDM'");

            assertEquals(old, text.length() - 6, old.length());
            Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

            for (int i = 1; i <= 3; i++) {
                try (Connection con = DriverManager.getConnection(url, "SA",
                                                                  "");
                        Statement st = con.createStatement()) {
                    st.execute("INSERT INTO g(d, x) VALUES (TIMESTAMP"
                               + " '2021-01-31 10:20:30', '2021-02-01')");
                    assertEquals("2021", get(st, "SELECT MIN(k) FROM g"));
                    assertEquals("10:", get(st, "SELECT MIN(v) FROM g"));
                    assertEquals("10:", get(st, "SELECT MIN(w) FROM g"));
                    assertEquals("2021-02-01 00:00:00.000000",
                                 get(st, "SELECT MIN(y) FROM g"));
                    assertEquals("" + i, get(st, "SELECT COUNT(*) FROM g"));
                    assertEquals("10:",
                                 get(st, "VALUES f(TIMESTAMP '2021-01-31"
                                     + " 10:20:30')"));

                    try {
                        st.execute("CREATE FUNCTION f2(d TIMESTAMP) RETURNS"
                                   + " VARCHAR(30) RETURN TO_CHAR(d,"
                                   + " 'HH24:M')");
                        fail();
                    } catch (SQLException e) {
                        assertEquals("22007", e.getSQLState());
                    }

                    // once without a checkpoint
                    st.execute(i == 1 ? "SHUTDOWN IMMEDIATELY" : "SHUTDOWN");
                }
            }
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }
}
