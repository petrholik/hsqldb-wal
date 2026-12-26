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
import java.time.LocalDateTime;

import junit.framework.TestCase;

/**
 * CAST with a FORMAT clause.
 */
public class CastFormatTest extends TestCase {

    private static final String TABLE =
        "CREATE TABLE t(k INT PRIMARY KEY, v VARCHAR(30), c CHAR(12), cl CLOB,"
        + " d DATE, ts TIMESTAMP, tz TIMESTAMP WITH TIME ZONE, tm TIME,"
        + " tmz TIME WITH TIME ZONE, i INT)";
    private static final String ROWS =
        "INSERT INTO t VALUES (1, '31.01.2020', '31.01.2020', '31.01.2020',"
        + " DATE '2020-01-31', TIMESTAMP '2020-01-31 10:20:30',"
        + " TIMESTAMP '2020-01-31 10:20:30+2:00', TIME '10:20:30',"
        + " TIME '10:20:30+2:00', 5), (2, NULL, NULL, NULL, NULL, NULL, NULL,"
        + " NULL, NULL, NULL)";

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:castformat", "SA",
                                        "");
        s = c.createStatement();

        s.execute(TABLE);
        s.execute(ROWS);
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private static String get(Statement st, String expression,
                              int row) throws SQLException {

        try (ResultSet rs = st.executeQuery("SELECT " + expression
                                            + " FROM t WHERE k = " + row)) {
            rs.next();

            return rs.getString(1);
        }
    }

    private String getOrState(String expression) {

        try {
            return get(s, expression, 1);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    public void testNull() throws SQLException {

        for (String source : new String[]{ "v", "c", "cl" }) {
            for (String type : new String[] {
                "DATE", "TIMESTAMP", "TIMESTAMP(0)", "TIMESTAMP WITH TIME ZONE"
            }) {
                String sql = "CAST(" + source + " AS " + type
                             + " FORMAT 'DD.MM.YYYY')";

                assertTrue(sql, get(s, sql, 1).startsWith("2020-01-31"));
                assertNull(sql, get(s, sql, 2));
                assertNull(sql, get(s, sql.replace(source + " AS",
                                                   "NULL AS"), 1));
                assertNull(sql,
                           get(s, sql.replace(source + " AS",
                                              "CAST(NULL AS VARCHAR(5)) AS"),
                               1));
            }
        }

        for (String source : new String[]{ "d", "ts", "tz" }) {
            for (String type : new String[] {
                "VARCHAR(20)", "CHAR(10)", "CLOB", "LONGVARCHAR",
                "VARCHAR_IGNORECASE(10)"
            }) {
                String sql = "CAST(" + source + " AS " + type
                             + " FORMAT 'DD.MM.YYYY')";

                assertEquals(sql, "31.01.2020", get(s, sql, 1));
                assertNull(sql, get(s, sql, 2));
                assertNull(sql, get(s, sql.replace(source + " AS",
                                                   "NULL AS"), 1));
                assertNull(sql,
                           get(s, sql.replace(source + " AS",
                                              "CAST(NULL AS DATE) AS"), 1));
            }
        }

        for (String source : new String[]{ "tm", "tmz" }) {
            String sql = "CAST(" + source + " AS VARCHAR(8) FORMAT 'HH24:MI')";

            assertEquals(sql, "10:20", get(s, sql, 1));
            assertNull(sql, get(s, sql, 2));
        }
    }

    /** the result has the length of its type */
    public void testLength() throws SQLException {

        String format = " FORMAT 'DD.MM.YYYY')";

        assertEquals("31.01.2020  ",
                     getOrState("CAST(d AS CHAR(12)" + format));
        assertEquals("[31.01.2020  ]",
                     getOrState("'[' || CAST(d AS CHAR(12)" + format
                                + " || ']'"));
        assertEquals("[31.01.2020]",
                     getOrState("'[' || CAST(d AS VARCHAR(12)" + format
                                + " || ']'"));
        assertEquals("31.01.2020", getOrState("CAST(d AS CHAR(10)" + format));

        // spaces are cut, other characters are not
        assertEquals("2020",
                     getOrState("CAST(d AS VARCHAR(4) FORMAT 'YYYY  ')"));

        for (String type : new String[]{ "VARCHAR(9)", "CHAR(4)", "CHAR",
                                         "VARCHAR(1)", "CLOB(5)" }) {
            assertEquals(type, "22001",
                         getOrState("CAST(d AS " + type + format));

            // the same as without the format
            assertEquals(type, "22001",
                         getOrState("CAST(d AS " + type + ")"));
        }
    }

    public void testLob() throws SQLException {

        s.execute("CREATE TABLE x(a CLOB, b DATE)");
        s.execute("INSERT INTO x SELECT CAST(d AS CLOB FORMAT 'YYYY/MM'),"
                  + " CAST(cl AS DATE FORMAT 'DD.MM.YYYY') FROM t");

        try (ResultSet rs = s.executeQuery("SELECT a, b, LENGTH(a) FROM x"
                + " WHERE b IS NOT NULL")) {
            rs.next();
            assertEquals("2020/01", rs.getClob(1).getSubString(1, 20));
            assertEquals("2020-01-31", rs.getString(2));
            assertEquals(7, rs.getInt(3));
        }

        try (ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM x WHERE a IS"
                + " NULL AND b IS NULL")) {
            rs.next();
            assertEquals(1, rs.getInt(1));
        }
    }

    /** the format is used also for a parameter */
    public void testParameter() throws SQLException {

        try (PreparedStatement p = c.prepareStatement(
                "SELECT CAST(? AS DATE FORMAT 'DD.MM.YYYY'), CAST(? AS"
                + " TIMESTAMP FORMAT 'YYYY/DD/MM HH24'), CAST(? AS VARCHAR(20)"
                + " FORMAT 'MM-DD') FROM t WHERE k = 1")) {
            assertEquals("VARCHAR",
                         p.getParameterMetaData().getParameterTypeName(1));
            assertEquals("VARCHAR",
                         p.getParameterMetaData().getParameterTypeName(2));
            assertEquals("TIMESTAMP",
                         p.getParameterMetaData().getParameterTypeName(3));

            for (int i = 0; i < 2; i++) {
                p.setString(1, "05.03.2021");
                p.setString(2, "2021/25/12 13");
                p.setObject(3, LocalDateTime.of(2021, 7, 9, 0, 0));

                try (ResultSet rs = p.executeQuery()) {
                    rs.next();
                    assertEquals("2021-03-05", rs.getString(1));
                    assertEquals(LocalDateTime.of(2021, 12, 25, 13, 0),
                                 rs.getObject(2, LocalDateTime.class));
                    assertEquals("07-09", rs.getString(3));
                }

                p.setString(1, null);
                p.setString(2, null);
                p.setTimestamp(3, null);

                try (ResultSet rs = p.executeQuery()) {
                    rs.next();
                    assertNull(rs.getString(1));
                    assertNull(rs.getString(2));
                    assertNull(rs.getString(3));
                }
            }

            p.setString(1, "2021-03-05");

            try {
                p.executeQuery();
                fail();
            } catch (SQLException e) {
                assertEquals("22007", e.getSQLState());
            }
        }

        // the type is refused in the same way as without a parameter
        for (String source : new String[]{ "?", "v", "5" }) {
            try {
                c.prepareStatement("SELECT CAST(" + source
                                   + " AS INT FORMAT 'YYYY') FROM t");
                fail(source);
            } catch (SQLException e) {
                assertEquals(source, "42561", e.getSQLState());
            }
        }
    }

    public void testTime() throws SQLException {

        String[][] rows = {
            { "10:20", "TIME", "HH24:MI", "10:20:00" },
            { "10:20:59", "TIME", "HH24:MI:SS", "10:20:59" },
            { "00:00:00", "TIME", "HH24:MI:SS", "00:00:00" },
            { "23:59:59", "TIME", "HH24:MI:SS", "23:59:59" },
            { "102030", "TIME", "HH24MISS", "10:20:30" },
            { "10", "TIME", "HH24", "10:00:00" },
            { "10 PM", "TIME", "HH12 PM", "22:00:00" },
            { "30/20/10", "TIME", "SS/MI/HH24", "10:20:30" },
            { "31.01.2020 10:20", "TIME", "DD.MM.YYYY HH24:MI",
              "10:20:00" },
            { "10:20:30.123", "TIME", "HH24:MI:SS.FF", "10:20:30" },
            { "10:20:30.123", "TIME(3)", "HH24:MI:SS.FF",
              "10:20:30.123" },
            { "10:20:30.129", "TIME(2)", "HH24:MI:SS.FF",
              "10:20:30.12" },
            { "10:20:30.123456789", "TIME(9)", "HH24:MI:SS.FF",
              "10:20:30.123456789" },
            { "10:20+05:30", "TIME", "HH24:MITZ", "10:20:00" },
            { "10:20", "TIME WITH TIME ZONE", "HH24:MI",
              "10:20:00+3:00" },
            { "01:20", "TIME WITH TIME ZONE", "HH24:MI",
              "01:20:00+3:00" },
            { "10:20+05:30", "TIME WITH TIME ZONE", "HH24:MITZ",
              "10:20:00+5:30" },
            { "01:20+05:30", "TIME WITH TIME ZONE", "HH24:MITZ",
              "01:20:00+5:30" },
            { "23:20-05:30", "TIME WITH TIME ZONE", "HH24:MITZ",
              "23:20:00-5:30" },
            { "10:20:30.5-01:00", "TIME(1) WITH TIME ZONE",
              "HH24:MI:SS.FFTZ", "10:20:30.5-1:00" },
            { "24:00", "TIME", "HH24:MI", "22007" },
            { "24:00", "TIME WITH TIME ZONE", "HH24:MI", "22007" },
            { "25:00", "TIME", "HH24:MI", "22007" },
            { "10:60", "TIME", "HH24:MI", "22007" },
            { "10", "TIME", "HH24:MI", "22007" },
            { "20", "TIME", "MI", "22007" },
            { "31.01.2020", "TIME", "DD.MM.YYYY", "22007" },
            { "", "TIME", "HH24:MI", "22007" },
            { "x", "TIME", "HH24:MI", "22007" }
        };

        s.execute("SET TIME ZONE INTERVAL '3:00' HOUR TO MINUTE");
        s.execute("CREATE TABLE y(k INT, x VARCHAR(30), y CLOB)");

        for (String[] row : rows) {
            String text = '\'' + row[0] + '\'';

            s.execute("DELETE FROM y");
            s.execute("INSERT INTO y VALUES (1, " + text + ", " + text + ')');

            for (String source : new String[] {
                text, "(SELECT x FROM y)", "(SELECT y FROM y)"
            }) {
                String cast = "CAST(" + source + " AS " + row[1] + " FORMAT '"
                              + row[2] + "')";
                String type = row[1].equals("TIME") ? "TIME(0)" : row[1];
                String actual =
                    getOrState("CAST(" + cast + " AS VARCHAR(40))");

                // the hour has one digit in a text
                assertEquals(cast, row[3].replaceFirst("^0", ""), actual);

                if (row[3].length() > 5) {
                    assertEquals(cast, "TRUE",
                                 getOrState(cast + " = CAST('" + row[3]
                                            + "' AS " + type + ')'));
                    assertEquals(cast, row[3].substring(0, 5),
                                 getOrState("CAST(" + cast
                                            + " AS CHAR(5) FORMAT"
                                            + " 'HH24:MI')"));
                }
            }
        }

        for (String type : new String[]{ "TIME", "TIME WITH TIME ZONE" }) {
            assertNull(getOrState("CAST(NULL AS " + type
                                  + " FORMAT 'HH24:MI')"));
        }
    }

    public void testRefused() {

        String[][] rows = {
            { "CAST(i AS VARCHAR(10) FORMAT 'YYYY')", "42561" },
            { "CAST(v AS VARCHAR(10) FORMAT 'YYYY')", "42561" },
            { "CAST(d AS DATE FORMAT 'YYYY')", "42561" },
            { "CAST(i AS DATE FORMAT 'YYYY')", "42561" },
            { "CAST(v AS INT FORMAT 'YYYY')", "42561" },
            { "CAST(d AS INT FORMAT 'YYYY')", "42561" },
            { "CAST(d AS BLOB FORMAT 'YYYY')", "42561" },
            { "CAST(v AS DATE FORMAT 'YYYY')", "22007" },
            { "CAST(v AS DATE FORMAT 'x')", "22007" },
            { "CAST(d AS VARCHAR(10) FORMAT 'x')", "22007" },
            { "CAST(tm AS VARCHAR(10) FORMAT 'YYYY')", "22007" },
            { "CAST('' AS DATE FORMAT 'YYYY')", "22007" },
            { "CAST(v AS DATE FORMAT v)", "42581" },
            { "CAST(v AS DATE FORMAT NULL)", "42581" },
            { "CAST(v AS DATE FORMAT ?)", "42581" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1], getOrState(row[0]));
        }
    }

    public void testDomain() throws SQLException {

        s.execute("CREATE DOMAIN dm AS VARCHAR(10) CHECK (VALUE > '2020')");
        s.execute("CREATE DOMAIN dd AS DATE CHECK (VALUE > DATE"
                  + " '2020-01-01')");
        assertEquals("2020/01", getOrState("CAST(d AS dm FORMAT 'YYYY/MM')"));
        assertEquals("23513", getOrState("CAST(d AS dm FORMAT 'MM')"));
        assertEquals("22001",
                     getOrState("CAST(ts AS dm FORMAT 'YYYYMMDDHH24MI')"));
        assertEquals("2020-01-31",
                     getOrState("CAST(v AS dd FORMAT 'DD.MM.YYYY')"));
        assertEquals("23513",
                     getOrState("CAST('01.01.1999' AS dd FORMAT"
                                + " 'DD.MM.YYYY')"));
        assertNull(getOrState("CAST(NULL AS dd FORMAT 'DD.MM.YYYY')"));
    }

    /** rows without a value can be inserted, also after opening */
    public void testDefinitions() throws Exception {

        File   dir = Files.createTempDirectory("castformat").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            for (int i = 0; i < 3; i++) {
                try (Connection con = DriverManager.getConnection(url, "SA",
                                                                  "");
                        Statement st = con.createStatement()) {
                    if (i == 0) {
                        st.execute(TABLE);
                        st.execute(ROWS);
                        st.execute("CREATE TABLE g(k INT, v VARCHAR(20), a"
                                   + " DATE GENERATED ALWAYS AS (CAST(v AS"
                                   + " DATE FORMAT 'DD.MM.YYYY')), d DATE, b"
                                   + " VARCHAR(20) GENERATED ALWAYS AS (CAST(d"
                                   + " AS VARCHAR(20) FORMAT 'YYYY \"o''c\"'))"
                                   + ", CHECK (CAST(d AS VARCHAR(4) FORMAT"
                                   + " 'YYYY') > '1999'))");
                        st.execute("CREATE VIEW w AS SELECT k, CAST(d AS CLOB"
                                   + " FORMAT 'MM') AS x, CAST(cl AS DATE"
                                   + " FORMAT 'DD.MM.YYYY') AS y, CAST(NULL AS"
                                   + " DATE FORMAT 'YYYY') AS z FROM t");
                    }

                    st.execute("INSERT INTO g(k, v, d) VALUES (" + i
                               + ", '01.02.2021', DATE '2022-01-01'), (" + i
                               + ", NULL, NULL)");

                    try {
                        st.execute("INSERT INTO g(k, d) VALUES (9, DATE"
                                   + " '1999-12-31')");
                        fail();
                    } catch (SQLException e) {
                        assertEquals("23513", e.getSQLState());
                    }

                    try (ResultSet rs = st.executeQuery("SELECT a, b, COUNT(*)"
                            + " FROM g GROUP BY a, b ORDER BY a NULLS LAST")) {
                        rs.next();
                        assertEquals("2021-02-01", rs.getString(1));
                        assertEquals("2022 o'c", rs.getString(2));
                        assertEquals(i + 1, rs.getInt(3));
                        rs.next();
                        assertNull(rs.getString(1));
                        assertNull(rs.getString(2));
                        assertEquals(i + 1, rs.getInt(3));
                    }

                    try (ResultSet rs = st.executeQuery("SELECT x, y, z FROM w"
                            + " ORDER BY k")) {
                        rs.next();
                        assertEquals("01", rs.getString(1));
                        assertEquals("2020-01-31", rs.getString(2));
                        assertNull(rs.getString(3));
                        rs.next();
                        assertNull(rs.getString(1));
                        assertNull(rs.getString(2));
                    }

                    st.execute("SHUTDOWN");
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
