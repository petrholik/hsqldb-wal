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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Period;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.IntervalType;

/**
 * The values of intervals are stored without the fields and the digits that
 * their columns do not have, and the limit of the first field is checked for
 * the positive and the negative values.
 */
@ForSubject(IntervalType.class)
public class IntervalLimitsTest extends TestCase {

    // type, larger value, the same value as it is stored
    private static final String[][] truncated = {
        { "SECOND(3,0)", "'1.75' SECOND", "'1' SECOND" },
        { "SECOND(3,0)", "'-1.75' SECOND", "'-1' SECOND" },
        { "SECOND(3,1)", "'1.75' SECOND", "'1.7' SECOND" },
        { "SECOND(3,1)", "'0:59.75' MINUTE TO SECOND", "'59.7' SECOND" },
        { "MINUTE", "'59.99' SECOND", "'0' MINUTE" },
        { "MINUTE", "'1:59.99' MINUTE TO SECOND", "'1' MINUTE" },
        { "MINUTE", "'-1:59' MINUTE TO SECOND", "'-1' MINUTE" },
        { "HOUR", "'1:59' HOUR TO MINUTE", "'1' HOUR" },
        { "HOUR", "'1 02:03:04.5' DAY TO SECOND", "'26' HOUR" },
        { "HOUR(3) TO MINUTE", "'1 02:03:04.5' DAY TO SECOND",
          "'26:03' HOUR TO MINUTE" },
        { "HOUR(3) TO SECOND(1)", "'1 02:03:04.56' DAY TO SECOND",
          "'26:03:04.5' HOUR TO SECOND" },
        { "DAY", "'1 23:59:59' DAY TO SECOND", "'1' DAY" },
        { "DAY", "'-1 23:59:59' DAY TO SECOND", "'-1' DAY" },
        { "DAY", "'47' HOUR", "'1' DAY" },
        { "DAY TO HOUR", "'1 23:59:59' DAY TO SECOND",
          "'1 23' DAY TO HOUR" },
        { "DAY TO MINUTE", "'1 23:59:59' DAY TO SECOND",
          "'1 23:59' DAY TO MINUTE" },
        { "DAY TO SECOND(0)", "'1 23:59:59.9' DAY TO SECOND",
          "'1 23:59:59' DAY TO SECOND" },
        { "YEAR", "'1-11' YEAR TO MONTH", "'1' YEAR" },
        { "YEAR", "'-1-11' YEAR TO MONTH", "'-1' YEAR" },
        { "YEAR", "'23' MONTH", "'1' YEAR" },
        { "YEAR TO MONTH", "'23' MONTH", "'1-11' YEAR TO MONTH" },
        { "MONTH", "'1-11' YEAR TO MONTH", "'23' MONTH" }
    };

    // type, largest value, smallest value that is too large
    private static final String[][] limits = {
        { "SECOND(3,0)", "999' SECOND(3)", "1000' SECOND(4)" },
        { "SECOND(3,2)", "999.99' SECOND(3,2)", "1000' SECOND(4)" },
        { "MINUTE", "99' MINUTE", "100' MINUTE(3)" },
        { "MINUTE TO SECOND(0)", "99:59' MINUTE TO SECOND",
          "100:00' MINUTE(3) TO SECOND" },
        { "HOUR(1)", "9' HOUR", "10' HOUR" },
        { "HOUR TO MINUTE", "99:59' HOUR TO MINUTE",
          "100:00' HOUR(3) TO MINUTE" },
        { "HOUR TO SECOND", "99:59:59.999999' HOUR TO SECOND(6)",
          "100:00:00' HOUR(3) TO SECOND" },
        { "DAY", "99' DAY", "100' DAY(3)" },
        { "DAY(4)", "9999' DAY(4)", "10000' DAY(5)" },
        { "DAY TO HOUR", "99 23' DAY TO HOUR", "100 00' DAY(3) TO HOUR" },
        { "DAY TO MINUTE", "99 23:59' DAY TO MINUTE",
          "100 00:00' DAY(3) TO MINUTE" },
        { "DAY TO SECOND", "99 23:59:59' DAY TO SECOND",
          "100 00:00:00' DAY(3) TO SECOND" },
        { "YEAR", "99' YEAR", "100' YEAR(3)" },
        { "YEAR TO MONTH", "99-11' YEAR TO MONTH",
          "100-00' YEAR(3) TO MONTH" },
        { "YEAR(3) TO MONTH", "999-11' YEAR(3) TO MONTH",
          "1000-00' YEAR(4) TO MONTH" }, { "MONTH", "99' MONTH",
                                           "100' MONTH(3)" }
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("intervallimits").toFile();
        open();
    }

    protected void tearDown() throws Exception {

        try {
            st.execute("SHUTDOWN IMMEDIATELY");
        } catch (SQLException e) {}

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        connection = DriverManager.getConnection("jdbc:hsqldb:file:"
                + new File(dir, "db").getPath(), "SA", "");
        st         = connection.createStatement();
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString().trim();
    }

    private void assertFails(String sql) {

        try {
            st.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + " " + e, "22015", e.getSQLState());
        }
    }

    public void testTruncated() throws Exception {

        String[] kinds = { "MEMORY", "CACHED" };

        for (String kind : kinds) {
            for (int i = 0; i < truncated.length; i++) {
                String[] value = truncated[i];
                String   table = kind + i;
                String   large = "INTERVAL " + value[1];

                st.execute("CREATE " + kind + " TABLE " + table
                           + "(id INT IDENTITY, c INTERVAL " + value[0]
                           + ", v INTERVAL " + value[0] + " UNIQUE)");
                st.execute("INSERT INTO " + table + "(c, v) VALUES (" + large
                           + ", " + large + ")");
                st.execute("INSERT INTO " + table + "(c) SELECT " + large
                           + " FROM (VALUES (1)) x");
                st.execute("INSERT INTO " + table
                           + "(c) SELECT i FROM (VALUES (" + large
                           + ")) x(i)");
                st.execute("INSERT INTO " + table + "(c) VALUES (INTERVAL "
                           + value[2] + ")");
                st.execute("UPDATE " + table + " SET c = " + large
                           + " WHERE id = 3");
                st.execute("MERGE INTO " + table + " USING (VALUES (1)) x ON 1"
                           + " = 2 WHEN NOT MATCHED THEN INSERT (c) VALUES ("
                           + large + ")");
            }
        }

        for (int j = 0; j < 2; j++) {
            for (String kind : kinds) {
                for (int i = 0; i < truncated.length; i++) {
                    checkTruncated(kind + i, truncated[i]);
                }
            }

            st.execute("SHUTDOWN");
            open();
        }
    }

    private void checkTruncated(
            String table,
            String[] value)
            throws SQLException {

        String message = table + " " + String.join(", ", value);
        String large   = "INTERVAL " + value[1];
        String small   = "INTERVAL " + value[2];
        String cast    = "CAST(" + large + " AS INTERVAL " + value[0] + ")";
        String equal   = query("VALUES (" + large + " = " + small + ")");

        assertEquals(message, "1",
                     query("SELECT COUNT(DISTINCT c) FROM " + table));
        assertEquals(message, "5",
                     query("SELECT COUNT(*) FROM " + table + " WHERE c = "
                           + small));
        assertEquals(message, equal.equals("TRUE")
                              ? "5"
                              : "0",
                     query("SELECT COUNT(*) FROM " + table + " WHERE c = "
                           + large));

        try {
            st.execute("INSERT INTO " + table + "(v) VALUES (" + small + ")");
            fail(message);
        } catch (SQLException e) {
            assertEquals(message, "23505", e.getSQLState());
        }

        // the same as CAST
        assertEquals(message, "TRUE",
                     query("VALUES (" + cast + " = " + small + ")"));
        assertEquals(message,
                     query("SELECT c * 2 FROM " + table + " WHERE id = 0"),
                     query("VALUES (" + cast + " * 2)"));
    }

    public void testLimits() throws Exception {

        String[] signs = { "'", "'-" };

        for (int i = 0; i < limits.length; i++) {
            String type = "INTERVAL " + limits[i][0];

            st.execute("CREATE TABLE t" + i + "(c " + type + ")");

            for (String sign : signs) {
                String largest = "INTERVAL " + sign + limits[i][1];
                String larger  = "INTERVAL " + sign + limits[i][2];

                st.execute("INSERT INTO t" + i + " VALUES (" + largest + ")");
                st.execute("INSERT INTO t" + i + " SELECT " + largest
                           + " FROM (VALUES (1)) x");
                st.execute("UPDATE t" + i + " SET c = " + largest
                           + " WHERE c = " + largest);
                assertFails("INSERT INTO t" + i + " VALUES (" + larger + ")");
                assertFails("INSERT INTO t" + i + " SELECT " + larger
                            + " FROM (VALUES (1)) x");
                assertFails("UPDATE t" + i + " SET c = " + larger);
                assertFails("VALUES (CAST(" + larger + " AS " + type + "))");
                assertEquals(type, "TRUE",
                             query("VALUES (CAST(" + largest + " AS " + type
                                   + ") = " + largest + ")"));
            }
        }

        // the database can be opened
        for (String shutdown : new String[]{ "CHECKPOINT", "SHUTDOWN SCRIPT",
                                             "SHUTDOWN" }) {
            st.execute(shutdown);

            if (!shutdown.equals("CHECKPOINT")) {
                open();
            }

            for (int i = 0; i < limits.length; i++) {
                for (String sign : signs) {
                    assertEquals(limits[i][0], "2",
                                 query("SELECT COUNT(*) FROM t" + i
                                       + " WHERE c = INTERVAL " + sign
                                       + limits[i][1]));
                }
            }
        }
    }

    public void testNumbers() throws Exception {

        for (String field : new String[]{ "YEAR", "MONTH", "DAY", "HOUR",
                                          "MINUTE", "SECOND" }) {
            for (String sign : new String[]{ "", "-" }) {
                String type = "INTERVAL " + field + "(3)";

                assertEquals(type, "TRUE",
                             query("VALUES (CAST(CAST(" + sign + "999 AS "
                                   + type + ") AS INT) = " + sign + "999)"));

                for (String number : new String[]{ "1000", "1000000",
                                                   "9223372036854775807",
                                                   "1000.5", "1E3" }) {
                    assertFails("VALUES (CAST(" + sign + number + " AS " + type
                                + "))");
                }
            }
        }

        assertEquals("1",
                     query("VALUES (CAST(1.57 AS INTERVAL SECOND(3,0)))"));
        assertEquals("1.5",
                     query("VALUES (CAST('1.57' AS INTERVAL SECOND(3,1)))"));
    }

    private void setParameter(
            String sql,
            Object value,
            String error)
            throws SQLException {

        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setObject(1, value);
            ps.executeUpdate();
            assertNull(sql + value, error);
        } catch (SQLException e) {
            assertEquals(sql + value + e, error, e.getSQLState());
        }
    }

    public void testParameters() throws Exception {

        st.execute("CREATE TABLE t(s INTERVAL SECOND(3,0), y INTERVAL YEAR,"
                   + " g INTERVAL SECOND(5,2) GENERATED ALWAYS AS (s * 10))");

        String[] statements = {
            "INSERT INTO t(s) VALUES (?)", "UPDATE t SET s = ?"
        };

        for (String sql : statements) {
            setParameter(sql, Duration.ofSeconds(1000), "22015");
            setParameter(sql, Duration.ofSeconds(-1000), "22015");
            setParameter(sql, Duration.ofSeconds(999), null);
            setParameter(sql, Duration.ofSeconds(-999), null);
            setParameter(sql, Duration.ofMillis(1750), null);
        }

        assertEquals("1 1 1", query("SELECT s FROM t"));
        assertEquals("10.00 10.00 10.00", query("SELECT g FROM t"));
        assertEquals("3",
                     query("SELECT COUNT(*) FROM t WHERE s = INTERVAL '1'"
                           + " SECOND"));
        setParameter("UPDATE t SET y = ?", Period.ofYears(100), "22015");
        setParameter("UPDATE t SET y = ?", Period.ofYears(-100), "22015");
        setParameter("UPDATE t SET y = ?", Period.ofYears(-99), null);
        setParameter("UPDATE t SET y = ?", Period.ofMonths(-23), null);
        assertEquals("3",
                     query("SELECT COUNT(*) FROM t WHERE y = INTERVAL '-1'"
                           + " YEAR"));
    }

    public void testArithmetic() throws Exception {

        // only the whole days are used
        String x = "TIMESTAMP '2020-01-03 12:00:00'";
        String y = "TIMESTAMP '2020-01-01 00:00:00'";

        assertEquals("1",
                     query("SELECT 1 FROM (VALUES (1)) x WHERE (" + x + " - "
                           + y + ") DAY = INTERVAL '2' DAY"));
        assertEquals("1",
                     query("SELECT 1 FROM (VALUES (1)) x WHERE (" + y + " - "
                           + x + ") DAY = INTERVAL '-2' DAY"));

        for (String dates : new String[]{
            "DATE '2020-12-31' - DATE '2020-01-01'",
            "DATE '2020-01-01' - DATE '2020-12-31'" }) {
            query("SELECT (" + dates + ") DAY(3) FROM (VALUES (1)) x");
            assertFails("SELECT (" + dates + ") DAY(2) FROM (VALUES (1)) x");
            assertFails("SELECT (" + dates + ") HOUR(3) FROM (VALUES (1)) x");
        }
    }

    /** the values that were stored without the limits by other versions */
    public void testStoredValues() throws Exception {

        st.execute("CREATE TABLE t(id INT, s INTERVAL SECOND(3,0), y INTERVAL"
                   + " YEAR(2) TO MONTH)");
        st.execute("INSERT INTO t VALUES (1, INTERVAL '777' SECOND(3),"
                   + " INTERVAL '77-07' YEAR TO MONTH)");
        st.execute("INSERT INTO t VALUES (2, INTERVAL '-777' SECOND(3),"
                   + " INTERVAL '-77-07' YEAR TO MONTH)");
        st.execute("SHUTDOWN");

        Path   script = new File(dir, "db.script").toPath();
        String text   = new String(Files.readAllBytes(script),
                                   StandardCharsets.UTF_8);

        assertTrue(text, text.contains("777'") && text.contains("77-07"));

        text = text.replace("777'", "7777'").replace("77-07", "777-07");

        Files.write(script, text.getBytes(StandardCharsets.UTF_8));
        open();
        assertEquals("7777 -7777", query("SELECT s FROM t ORDER BY id"));
        assertEquals("777-07 -777-07", query("SELECT y FROM t ORDER BY id"));
        assertFails("UPDATE t SET id = 3");
        st.execute("UPDATE t SET s = INTERVAL '1' SECOND, y = NULL");
        st.execute("UPDATE t SET id = 3");
        assertEquals("1 1", query("SELECT s FROM t"));
    }
}
