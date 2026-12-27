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
import java.math.BigInteger;
import java.sql.Array;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Locale;
import java.util.UUID;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * Connection.createArrayOf keeps the values of the elements and accepts all
 * names returned by Array.getBaseTypeName.
 */
@ForSubject(JDBCConnection.class)
public class CreateArrayTest extends WaitTestCase {

    /** A type of an array column and the text of an array. */
    private static final String[][] COLUMNS = {
        { "TINYINT", "-128, 127, NULL" },
        { "SMALLINT", "-32768, 32767" },
        { "INTEGER", "-2147483648, 2147483647" },
        { "BIGINT", "-9223372036854775808, 9223372036854775807" },
        { "DECIMAL(9,3)", "1.255, NULL, -0.001, 999999.999" },
        { "DECIMAL(40,30)", "1234567890.123456789012345678901234567891" },
        { "NUMERIC(20)", "12345678901234567890, 0" },
        { "NUMERIC(5,5)", "0.00001, 0.99999" },
        { "DOUBLE", "1.5E0, -1.0E300, 1.0E-300" },
        { "REAL", "1.5E0" }, { "FLOAT", "0.1E0" },
        { "BOOLEAN", "TRUE, FALSE, NULL" },
        { "CHAR(3)", "'a', 'abc', NULL" },
        { "VARCHAR(10)", "'', 'a ', 'abcdefghij'" },
        { "VARCHAR_IGNORECASE(5)", "'aB', 'Ab'" },
        { "LONGVARCHAR", "'abc', NULL" }, { "DATE", "DATE '2020-02-29'" },
        { "TIME(0)", "TIME '10:11:12', NULL" },
        { "TIME(0) WITH TIME ZONE", "TIME '10:11:12+2:00'" },
        { "TIME(9) WITH TIME ZONE", "TIME '10:11:12.123456789-1:30'" },
        { "TIMESTAMP(0)", "TIMESTAMP '2020-02-29 10:11:12'" },
        { "TIMESTAMP", "TIMESTAMP '2020-02-29 10:11:12.123456'" },
        { "TIMESTAMP(9)", "TIMESTAMP '1950-02-28 10:11:12.123456789'" },
        { "TIMESTAMP WITH TIME ZONE",
          "TIMESTAMP '2020-02-29 10:11:12.123456+5:30', NULL" },
        { "BINARY(3)", "X'010203', X'00FF00'" },
        { "VARBINARY(20)", "X'', X'01', X'0102030405'" },
        { "LONGVARBINARY", "X'0102'" },
        { "UUID", "UUID('00000000-0000-0001-0000-000000000002'), NULL" },
        { "BIT(1)", "B'1', B'0', NULL" }, { "BIT(4)", "B'1010', B'0000'" },
        { "BIT(8)", "B'00000001'" }, { "BIT(16)", "B'1000000000000001'" },
        { "BIT(20)", "B'10000000000000010001'" },
        { "BIT VARYING(16)", "B'11111111', B'0000000000000001'" },
        { "INTERVAL YEAR", "INTERVAL '3' YEAR, INTERVAL '-99' YEAR" },
        { "INTERVAL YEAR(5) TO MONTH",
          "INTERVAL '12345-11' YEAR(5) TO MONTH, NULL" },
        { "INTERVAL MONTH(9)", "INTERVAL '123456789' MONTH(9)" },
        { "INTERVAL DAY(5)", "INTERVAL '12345' DAY(5)" },
        { "INTERVAL DAY TO HOUR", "INTERVAL '3 04' DAY TO HOUR" },
        { "INTERVAL DAY TO MINUTE", "INTERVAL '3 04:05' DAY TO MINUTE" },
        { "INTERVAL DAY(4) TO SECOND(9)",
          "INTERVAL '-1234 05:06:07.123456789' DAY(4) TO SECOND(9)" },
        { "INTERVAL HOUR(3)", "INTERVAL '123' HOUR(3)" },
        { "INTERVAL HOUR TO MINUTE", "INTERVAL '12:34' HOUR TO MINUTE" },
        { "INTERVAL HOUR TO SECOND",
          "INTERVAL '12:34:56.123456' HOUR TO SECOND" },
        { "INTERVAL MINUTE", "INTERVAL '34' MINUTE" },
        { "INTERVAL MINUTE TO SECOND(3)",
          "INTERVAL '34:56.789' MINUTE TO SECOND(3)" },
        { "INTERVAL SECOND", "INTERVAL '56.123456' SECOND" },
        { "INTERVAL SECOND(12,9)",
          "INTERVAL '123456789012.123456789' SECOND(12,9)" },
    };

    private static String show(Object o) {

        if (o instanceof Object[]) {
            StringBuilder b = new StringBuilder("[");

            for (Object e : (Object[]) o) {
                b.append(b.length() == 1 ? "" : ", ").append(show(e));
            }

            return b.append(']').toString();
        }

        return o instanceof byte[] ? "X" + Arrays.toString((byte[]) o)
                                   : String.valueOf(o);
    }

    /** The elements of a new array after a way through the connection. */
    private static String create(Connection c, String type,
                                 Object... elements) throws SQLException {
        return show(c.createArrayOf(type, elements).getArray());
    }

    private static void assertRefused(Connection c, String state,
                                      String type, Object... elements) {

        try {
            fail(type + ": " + create(c, type, elements));
        } catch (SQLException e) {
            assertEquals(e.toString(), state, e.getSQLState());
        }
    }

    private void checkColumns(Connection c) throws SQLException {

        StringBuilder errors = new StringBuilder();
        Statement     st     = c.createStatement();

        for (String[] column : COLUMNS) {
            String name = column[0] + " ARRAY[" + column[1] + "]: ";

            st.execute("DROP TABLE a IF EXISTS");
            st.execute("CREATE TABLE a(id INTEGER PRIMARY KEY, a "
                       + column[0] + " ARRAY)");
            st.execute("INSERT INTO a VALUES (1, ARRAY[" + column[1] + "])");

            try (PreparedStatement p =
                    c.prepareStatement("INSERT INTO a VALUES (?, ?)");
                    ResultSet rs = st.executeQuery("SELECT a FROM a")) {
                rs.next();

                Array    a        = rs.getArray(1);
                Object[] elements = (Object[]) a.getArray();
                Array    copy     = c.createArrayOf(a.getBaseTypeName(),
                                                    elements);

                if (!show(elements).equals(show(copy.getArray()))) {
                    errors.append(name).append(show(copy.getArray()))
                    .append('\n');
                }

                p.setInt(1, 2);
                p.setArray(2, copy);
                p.executeUpdate();
            } catch (SQLException | RuntimeException e) {
                errors.append(name).append(e).append('\n');

                continue;
            }

            String result = get(st, "SELECT x.a = y.a, "
                + "CAST(x.a AS VARCHAR(500)) = CAST(y.a AS VARCHAR(500)) "
                + "FROM a x, a y WHERE x.id = 1 AND y.id = 2");

            if (!result.equals("TRUE TRUE")) {
                errors.append(name)
                .append(get(st, "SELECT a FROM a ORDER BY id")).append('\n');
            }
        }

        assertEquals("", errors.toString());
    }

    /** An array of each type can be created again from its own elements. */
    public void testColumnTypes() throws Exception {

        for (String mode : new String[] { "LOCKS", "MVCC" }) {
            open(mode);
            checkColumns(connect());
        }
    }

    public void testServer() throws Exception {

        open("MVLOCKS");

        for (boolean isHttp : new boolean[] { false, true }) {
            Server server = startServer(db, isHttp);

            try (Connection c = connect(server)) {
                if (isHttp) {
                    assertEquals("[1.255, 3]",
                                 create(c, "DECIMAL", "1.255",
                                        3).replace(".000", ""));
                } else {
                    checkColumns(c);
                }
            } finally {
                server.stop();
            }
        }
    }

    /** The type is wide enough for all elements. */
    public void testDecimals() throws Exception {

        open("LOCKS");

        for (String type : new String[] { "DECIMAL", "NUMERIC", "DEC" }) {
            assertEquals("[1.555]",
                         create(admin, type, new BigDecimal("1.555")));
            assertEquals("[1.500, 12345678901234567890.000, 0.001, null]",
                         create(admin, type, new BigDecimal("1.5"),
                                new BigInteger("12345678901234567890"),
                                new BigDecimal("0.001"), null));
            assertEquals("[1.25, 0.50, -3.00, 7.00, 1.00, 0.00, 5.00]",
                         create(admin, type, 1.25, 0.5f, " -3 ", 7L, true,
                                false, (byte) 5));
            assertEquals("[1000, 20]",
                         create(admin, type, new BigDecimal("1E3"), "2e1"));
            assertEquals("[0.00, 0.01]",
                         create(admin, type, BigDecimal.ZERO,
                                new BigDecimal("0.01")));
            assertEquals("[1000.001]",
                         create(admin, type, "1000.001000"));

            BigDecimal small = new BigDecimal("1E-50");
            BigDecimal large = new BigDecimal(BigInteger.TEN.pow(200));
            Object[] result = (Object[]) admin.createArrayOf(type,
                new Object[]{ small, large }).getArray();

            assertEquals(small, result[0]);
            assertEquals(0, large.compareTo((BigDecimal) result[1]));
            assertEquals("[null, null]", create(admin, type, null, null));
            assertEquals("[]", create(admin, type));
            assertRefused(admin, "22018", type, "x");
            assertRefused(admin, "42561", type, new Date(0));
            assertRefused(admin, "22003", type, Double.NaN);
        }

        // the column rounds and limits the elements as for one value
        s.execute("CREATE TABLE d(a DECIMAL(5,2) ARRAY)");

        try (PreparedStatement p =
                admin.prepareStatement("INSERT INTO d VALUES (?)")) {
            p.setArray(1, admin.createArrayOf("DECIMAL",
                new Object[]{ new BigDecimal("1.256"), 999.99, "7" }));
            p.executeUpdate();
            assertEquals("ARRAY[1.26,999.99,7.00]",
                         get(s, "SELECT a FROM d"));
            try {
                p.setArray(1, admin.createArrayOf("DECIMAL",
                    new Object[]{ 1, new BigDecimal("1000.1") }));
                p.executeUpdate();
                fail();
            } catch (SQLException e) {
                assertEquals(e.toString(), "22003", e.getSQLState());
            }
        }

        assertEquals("1", get(s, "SELECT COUNT(*) FROM d"));
    }

    /** The fractions of a second are kept. */
    public void testTimes() throws Exception {

        open("LOCKS");

        Timestamp ts = Timestamp.valueOf("2020-02-29 10:11:12.123456789");

        assertEquals("[2020-02-29 10:11:12.123456789, null]",
                     create(admin, "TIMESTAMP", ts, null));
        assertEquals("[2020-02-29 10:11:12.123456789]",
                     create(admin, "datetime",
                            "2020-02-29 10:11:12.123456789"));
        assertEquals("[2020-02-29T10:11:12.123456789+02:00]",
                     create(admin, "TIMESTAMP WITH TIME ZONE",
                            OffsetDateTime.parse(
                                "2020-02-29T10:11:12.123456789+02:00")));
        assertEquals("[10:11:12.123456789+02:00]",
                     create(admin, "TIME WITH TIME ZONE",
                            OffsetTime.parse("10:11:12.123456789+02:00")));

        s.execute("CREATE TABLE m(a TIME(9) ARRAY, b TIME(3) ARRAY)");

        try (PreparedStatement p =
                admin.prepareStatement("INSERT INTO m VALUES (?, ?)")) {
            Array a = admin.createArrayOf("TIME", new Object[]{
                LocalTime.parse("10:11:12.123456789"),
                "10:11:12.5", Time.valueOf("10:11:12") });

            p.setArray(1, a);
            p.setArray(2, a);
            p.executeUpdate();
        }

        assertEquals("ARRAY[TIME'10:11:12.123456789',"
                     + "TIME'10:11:12.500000000',TIME'10:11:12.000000000'] "
                     + "ARRAY[TIME'10:11:12.123',TIME'10:11:12.500',"
                     + "TIME'10:11:12.000']", get(s, "SELECT * FROM m"));
    }

    public void testIntervals() throws Exception {

        open("LOCKS");
        assertEquals("[PT296304H]",
                     create(admin, "INTERVAL DAY", Duration.ofDays(12346)));
        assertEquals("[PT24H0.123456789S, null]",
                     create(admin, "INTERVAL DAY TO SECOND",
                            Duration.ofDays(1).plusNanos(123456789), null));
        assertEquals("[PT25H]",
                     create(admin, "INTERVAL DAY TO HOUR",
                            Duration.ofHours(25)));
        assertEquals("[P1Y2M]",
                     create(admin, "interval year to month",
                            Period.ofMonths(14)));
        assertEquals("[PT277777H46M39.000000001S]",
                     create(admin, "INTERVAL SECOND",
                            Duration.ofSeconds(999999999, 1)));
        assertRefused(admin, "22015", "INTERVAL DAY",
                      Duration.ofDays(1000000000));

        // the limits of the column are checked as for one value
        s.execute("CREATE TABLE i(a INTERVAL DAY(2) ARRAY)");

        try (PreparedStatement p =
                admin.prepareStatement("INSERT INTO i VALUES (?)")) {
            try {
                p.setArray(1, admin.createArrayOf("INTERVAL DAY",
                    new Object[]{ Duration.ofDays(100) }));
                p.executeUpdate();
                fail();
            } catch (SQLException e) {
                assertEquals(e.toString(), "22015", e.getSQLState());
            }
        }
    }

    public void testBits() throws Exception {

        open("LOCKS");
        assertEquals("[X[1, 2]]", create(admin, "BIT", new byte[]{ 1, 2 }));
        assertEquals("[X[1, 0], X[2, 3], null]",
                     create(admin, "BIT", new byte[]{ 1 },
                            new byte[]{ 2, 3 }, null));
        assertEquals("[X[1], X[2, 3]]",
                     create(admin, "BIT VARYING", new byte[]{ 1 },
                            new byte[]{ 2, 3 }));
        assertEquals("[X[-96]]",
                     create(admin, "BIT", BitSet.valueOf(new long[]{ 5 })));
        assertEquals("[X[-96]]", create(admin, "BIT", "101"));
        assertEquals("[null]", create(admin, "BIT", (Object) null));
        create(admin, "BIT", new byte[128]);
        assertEquals("[X[]]", create(admin, "BIT VARYING", new byte[0]));
        assertRefused(admin, "22001", "BIT VARYING", new byte[129]);

        s.execute("CREATE TABLE b(a BIT(1) ARRAY, b BIT(4) ARRAY)");

        try (PreparedStatement p =
                admin.prepareStatement("INSERT INTO b VALUES (?, ?)")) {
            p.setArray(1, admin.createArrayOf("BIT",
                new Object[]{ true, false, 1, "0", null }));
            p.setArray(2, admin.createArrayOf("BIT",
                new Object[]{ "101", new byte[]{ (byte) 0xF0 } }));
            p.executeUpdate();
        }

        assertEquals("ARRAY[B'1',B'0',B'1',B'0',NULL] "
                     + "ARRAY[B'1010',B'1111']", get(s, "SELECT * FROM b"));
    }

    /** All names of a type mean the same type. */
    public void testNames() throws Exception {

        open("LOCKS");

        UUID       uuid  = new UUID(1, 2);
        Object[][] names = {
            { "abc", "CHAR", "CHARACTER", "VARCHAR", "NVARCHAR",
              "CHARACTER VARYING", "CHAR VARYING", "LONGVARCHAR",
              "VARCHAR_IGNORECASE", "varchar", " Varchar " },
            { "X[1, 2]", "BINARY", "VARBINARY", "LONGVARBINARY",
              "BINARY VARYING", "varbinary" },
            { "1.5", "DOUBLE", "DOUBLE PRECISION", "FLOAT", "REAL",
              "DECIMAL", "NUMERIC", "DEC" },
            { "7", "INTEGER", "INT", "SMALLINT", "TINYINT", "BIGINT",
              "DECIMAL" }, { "true", "BOOLEAN" },
            { uuid.toString(), "UUID", "VARCHAR" },
            { "2020-02-29", "DATE" },
            { "10:11:12", "TIME", "TIME WITHOUT TIME ZONE" },
            { "2020-02-29 10:11:12.5", "TIMESTAMP", "DATETIME",
              "TIMESTAMP WITHOUT TIME ZONE" }, { "en", "OTHER", "OBJECT" }
        };
        Object[] values = {
            "abc", new byte[]{ 1, 2 }, 1.5, 7, true, uuid.toString(),
            "2020-02-29", "10:11:12", "2020-02-29 10:11:12.5", Locale.ENGLISH
        };

        for (int i = 0; i < names.length; i++) {
            for (int j = 1; j < names[i].length; j++) {
                String name = (String) names[i][j];

                assertEquals(name, "[" + names[i][0] + ", null]",
                             create(admin, name, values[i], null));
            }
        }

        for (String name : new String[] {
            "", "x", "INTERVAL", "INTERVAL YEAR TO DAY", "INTERVAL CENTURY",
            "CLOB", "BLOB", "ARRAY", "INTEGER ARRAY", "ROW", "NULL",
            "VARCHAR(10)", "CHARACTER LARGE OBJECT"
        }) {
            assertRefused(admin, "S1000", name, 1);
        }

        assertRefused(admin, "S1000", null, 1);
        assertRefused(admin, "S1000", "INTEGER", (Object[]) null);
    }
}
