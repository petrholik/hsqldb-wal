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
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import junit.framework.TestCase;

/**
 * SYS_EXTRACT_UTC of values with and without a time zone.
 */
public class SysExtractUtcTest extends TestCase {

    private static final String[] ZONES = {
        "INTERVAL '3:00' HOUR TO MINUTE", "INTERVAL '-11:30' HOUR TO MINUTE",
        "INTERVAL '0:00' HOUR TO MINUTE", "INTERVAL '14:00' HOUR TO MINUTE",
        "LOCAL"
    };
    private static final ZoneOffset[] OFFSETS = {
        ZoneOffset.ofHours(3), ZoneOffset.ofHoursMinutes(-11, -30),
        ZoneOffset.UTC, ZoneOffset.ofHours(14), null
    };
    private static final String[] TIMES = {
        "2020-01-31T10:20:30.123456", "2020-07-31T23:59:59.999999",
        "2020-01-01T00:00", "1969-12-31T23:59:59.5", "1850-02-28T12:00",
        "9999-12-30T00:00:01"
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:sysextractutc", "SA",
                                        "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private LocalDateTime get(String expression) throws SQLException {

        try (ResultSet rs = s.executeQuery("VALUES " + expression)) {
            rs.next();
            assertEquals("TIMESTAMP", rs.getMetaData().getColumnTypeName(1));

            return rs.getObject(1, LocalDateTime.class);
        }
    }

    private static LocalDateTime utc(LocalDateTime time, ZoneOffset offset) {

        ZoneId zone = offset == null ? ZoneId.systemDefault() : offset;

        return time.atZone(zone).withZoneSameInstant(ZoneOffset.UTC)
                   .toLocalDateTime();
    }

    public void testZones() throws SQLException {

        for (int i = 0; i < ZONES.length; i++) {
            s.execute("SET TIME ZONE " + ZONES[i]);

            for (String text : TIMES) {
                LocalDateTime time = LocalDateTime.parse(text);

                if (OFFSETS[i] == null && time.getYear() < 1950) {
                    continue;
                }

                String literal = "TIMESTAMP '" + text.replace('T', ' ')
                                 + (text.length() == 16 ? ":00" : "") + '\'';
                LocalDateTime expected = utc(time, OFFSETS[i]);
                String        name     = ZONES[i] + ' ' + text;

                assertEquals(name, expected,
                             get("SYS_EXTRACT_UTC(" + literal + ")"));
                assertEquals(name, expected,
                             get("SYS_EXTRACT_UTC(CAST(" + literal
                                 + " AS TIMESTAMP WITH TIME ZONE))"));
                assertEquals(name, expected.toLocalDate(),
                             get("SYS_EXTRACT_UTC(CAST(" + literal
                                 + " AS TIMESTAMP(0)))").toLocalDate());

                // the zone of the session is not used
                String zoned = literal.substring(0, literal.length() - 1)
                               + "+5:30'";

                assertEquals(name, time.minusMinutes(330),
                             get("SYS_EXTRACT_UTC(" + zoned + ")"));

                // a DATE is the beginning of the day
                LocalDateTime day = time.toLocalDate().atStartOfDay();

                assertEquals(name, utc(day, OFFSETS[i]),
                             get("SYS_EXTRACT_UTC(DATE '"
                                 + text.substring(0, 10) + "')"));
            }
        }
    }

    public void testColumnsAndParameters() throws SQLException {

        s.execute("SET TIME ZONE INTERVAL '3:00' HOUR TO MINUTE");
        s.execute("CREATE TABLE t(k INT, ts TIMESTAMP, tz TIMESTAMP WITH TIME"
                  + " ZONE, d DATE)");
        s.execute("INSERT INTO t VALUES (1, TIMESTAMP '2020-01-31 10:00:00',"
                  + " TIMESTAMP '2020-01-31 10:00:00-1:00', DATE"
                  + " '2020-01-31'), (2, NULL, NULL, NULL)");

        try (ResultSet rs = s.executeQuery("SELECT SYS_EXTRACT_UTC(ts),"
                + " SYS_EXTRACT_UTC(tz), SYS_EXTRACT_UTC(d) FROM t ORDER BY"
                + " k")) {
            rs.next();
            assertEquals(LocalDateTime.of(2020, 1, 31, 7, 0),
                         rs.getObject(1, LocalDateTime.class));
            assertEquals(LocalDateTime.of(2020, 1, 31, 11, 0),
                         rs.getObject(2, LocalDateTime.class));
            assertEquals(LocalDateTime.of(2020, 1, 30, 21, 0),
                         rs.getObject(3, LocalDateTime.class));
            rs.next();

            for (int i = 1; i <= 3; i++) {
                assertNull(rs.getObject(i));
            }
        }

        try (PreparedStatement p = c.prepareStatement(
                "VALUES SYS_EXTRACT_UTC(?)")) {
            p.setObject(1, OffsetDateTime.parse("2020-01-31T10:00:00-02:00"));

            try (ResultSet rs = p.executeQuery()) {
                rs.next();
                assertEquals(LocalDateTime.of(2020, 1, 31, 12, 0),
                             rs.getObject(1, LocalDateTime.class));
            }
        }

        assertNull(get("SYS_EXTRACT_UTC(NULL)"));
        assertNull(get("SYS_EXTRACT_UTC(CAST(NULL AS DATE))"));
    }

    public void testWrongTypes() {

        for (String argument : new String[] {
            "1", "1.5", "1E0", "'2020-01-31 10:00:00'", "'x'", "TRUE", "X'01'",
            "B'1'", "TIME '10:00:00'", "INTERVAL '1' DAY", "UUID()",
            "ARRAY[1]", "CAST('x' AS CLOB)", "CAST(X'01' AS BLOB)"
        }) {
            try {
                c.prepareStatement("VALUES SYS_EXTRACT_UTC(" + argument + ")");
                fail(argument);
            } catch (SQLException e) {
                assertEquals(argument, "42563", e.getSQLState());
            }
        }
    }

    /** a view of an older version with a wrong argument, which never worked */
    public void testOlderVersion() throws Exception {

        File   dir = Files.createTempDirectory("sysextractutc").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            try (Connection con = DriverManager.getConnection(url, "SA", "");
                    Statement st = con.createStatement()) {
                st.execute("CREATE TABLE r(ts TIMESTAMP, ii INT)");
                st.execute("CREATE VIEW w AS SELECT SYS_EXTRACT_UTC(ts) AS x"
                           + " FROM r");
                st.execute("SHUTDOWN");
            }

            File   script = new File(dir, "db.script");
            String text   = new String(Files.readAllBytes(script.toPath()),
                                       "ISO-8859-1");
            String old = text.replaceAll("(SYS_EXTRACT_UTC\\([^)]*)TS\\)",
                                         "$1II)");

            assertFalse(text.equals(old));
            Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

            for (int i = 0; i < 2; i++) {
                try (Connection con = DriverManager.getConnection(url, "SA",
                                                                  "");
                        Statement st = con.createStatement()) {
                    st.execute("INSERT INTO r VALUES (LOCALTIMESTAMP, 5)");

                    try (ResultSet rs = st.executeQuery("TABLE w")) {
                        rs.next();
                        fail();
                    } catch (SQLException e) {
                        assertEquals("42563", e.getSQLState());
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
