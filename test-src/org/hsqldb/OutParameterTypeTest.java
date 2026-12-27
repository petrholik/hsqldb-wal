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

import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Calendar;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import org.hsqldb.jdbc.JDBCCallableStatement;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * An OUT parameter is read as the same Java objects as a column of the same
 * type.
 */
@ForSubject(JDBCCallableStatement.class)
public class OutParameterTypeTest extends WaitTestCase {

    /** Types with values. */
    private static final String[][] VALUES = {
        { "TINYINT", "5" }, { "SMALLINT", "-300" }, { "INTEGER", "70000" },
        { "BIGINT", "5000000000" }, { "DECIMAL(9,3)", "1.255" },
        { "NUMERIC(9)", "12" }, { "DOUBLE", "1.5E0" }, { "BOOLEAN", "TRUE" },
        { "BOOLEAN", "FALSE" }, { "CHAR(5)", "'12'" },
        { "VARCHAR(30)", "'abc'" }, { "VARCHAR(30)", "'2020-02-29'" },
        { "VARCHAR(30)", "'2020-02-29 10:11:12.5'" },
        { "VARCHAR(30)", "'10:11:12'" }, { "VARCHAR(5)", "'TRUE'" },
        { "VARCHAR(40)", "'00000000-0000-0001-0000-000000000002'" },
        { "VARCHAR_IGNORECASE(9)", "'1.5'" }, { "DATE", "DATE '2020-02-29'" },
        { "TIME(3)", "TIME '10:11:12.345'" },
        { "TIME(3) WITH TIME ZONE", "TIME '10:11:12.345+5:30'" },
        { "TIMESTAMP(6)", "TIMESTAMP '2020-02-29 10:11:12.345678'" },
        { "TIMESTAMP(6) WITH TIME ZONE",
          "TIMESTAMP '2020-02-29 10:11:12.345678-3:00'" },
        { "INTERVAL YEAR", "INTERVAL '3' YEAR" },
        { "INTERVAL MONTH", "INTERVAL '14' MONTH" },
        { "INTERVAL YEAR TO MONTH", "INTERVAL '1-2' YEAR TO MONTH" },
        { "INTERVAL DAY", "INTERVAL '3' DAY" },
        { "INTERVAL DAY TO SECOND", "INTERVAL '1 02:03:04.5' DAY TO SECOND" },
        { "INTERVAL SECOND(3,2)", "INTERVAL '12.34' SECOND(3,2)" },
        { "BINARY(2)", "X'0102'" }, { "VARBINARY(20)", "X'010203'" },
        { "BINARY(16)", "X'00000000000000010000000000000002'" },
        { "UUID", "CAST('00000000-0000-0001-0000-000000000002' AS UUID)" },
        { "BIT", "B'1'" }, { "BIT(1)", "B'0'" }, { "BIT(4)", "B'1010'" },
        { "BIT(12)", "B'101010101011'" }, { "BIT VARYING(1)", "B'1'" },
        { "BIT VARYING(12)", "B'101010101'" }, { "CLOB", "'a long text'" },
        { "BLOB", "X'0A0B'" }, { "INTEGER ARRAY", "ARRAY[1, 2]" },
        { "BIT(4) ARRAY", "ARRAY[B'1010', NULL]" },
        { "UUID ARRAY",
          "ARRAY[CAST('00000000-0000-0001-0000-000000000002' AS UUID)]" },
        { "INTERVAL DAY ARRAY", "ARRAY[INTERVAL '3' DAY]" }
    };
    private static final Class<?>[] CLASSES = {
        Object.class, String.class, CharSequence.class, Integer.class,
        int.class, Long.class, Short.class, Byte.class, Double.class,
        Float.class, Boolean.class, boolean.class, BigDecimal.class,
        byte[].class, BitSet.class, UUID.class, Date.class, Time.class,
        Timestamp.class, LocalDate.class, LocalTime.class,
        LocalDateTime.class, OffsetTime.class, OffsetDateTime.class,
        Instant.class, Duration.class, Period.class, Blob.class, Clob.class,
        Array.class, Thread.class, Number.class
    };

    /** The getters with an index of both interfaces. */
    private static final String[] GETTERS = {
        "getObject", "getString", "getNString", "getBoolean", "getByte",
        "getShort", "getInt", "getLong", "getFloat", "getDouble",
        "getBigDecimal", "getBytes", "getDate", "getTime", "getTimestamp",
        "getBlob", "getClob", "getNClob", "getArray", "getCharacterStream",
        "getNCharacterStream"
    };

    private static String toString(Object o) throws Exception {
        if (o == null) {
            return "null";
        }

        if (o instanceof byte[]) {
            return Arrays.toString((byte[]) o);
        }

        if (o instanceof Object[]) {
            StringBuilder b = new StringBuilder("[");

            for (Object item : (Object[]) o) {
                b.append(toString(item)).append("; ");
            }

            return b.append(']').toString();
        }

        if (o instanceof Array) {
            return "array " + toString(((Array) o).getArray());
        }

        if (o instanceof Blob) {
            Blob b = (Blob) o;

            return "blob " + toString(b.getBytes(1, (int) b.length()));
        }

        if (o instanceof Clob) {
            Clob c = (Clob) o;

            return "clob " + c.getSubString(1, (int) c.length());
        }

        if (o instanceof Reader) {
            char[] c = new char[100];
            int count = ((Reader) o).read(c);

            return "reader " + new String(c, 0, Math.max(count, 0));
        }

        if (o instanceof InputStream) {
            return "stream " + ((InputStream) o).read();
        }

        String name = o.getClass().getName();

        // nothing internal
        return name + (name.startsWith("java.") ? " " + o : "");
    }

    private interface Reading {
        Object read() throws Exception;
    }

    private static String read(Reading r) throws Exception {
        try {
            return toString(r.read());
        } catch (SQLException e) {
            return "error " + e.getSQLState();
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof SQLException) {
                return "error " + ((SQLException) e.getCause()).getSQLState();
            }

            return e.getCause().toString();
        } catch (RuntimeException e) {
            return e.toString();
        }
    }

    private void checkAll(Connection c, boolean isNull) throws Exception {
        StringBuilder errors = new StringBuilder();

        try (Statement q = c.createStatement()) {
            for (String[] item : VALUES) {
                String type = item[0];
                String value = isNull ? "NULL" : item[1];

                q.execute("CREATE TABLE a(a " + type + ")");
                q.execute("INSERT INTO a VALUES (" + value + ")");
                q.execute("CREATE PROCEDURE p(IN i INT, OUT a " + type
                          + ") READS SQL DATA SET a = (SELECT a FROM a)");

                try (ResultSet r = q.executeQuery("SELECT a FROM a");
                        CallableStatement p = c.prepareCall(
                            "{call p(?, ?)}")) {
                    r.next();
                    p.setInt(1, 1);
                    p.registerOutParameter(2, Types.OTHER);
                    p.execute();
                    compare(r, p, type + " " + value, errors);
                }

                q.execute("DROP PROCEDURE p");
                q.execute("DROP TABLE a");
            }
        }

        assertEquals("", errors.toString());
    }

    private static void check(String message, String expected, String result,
                              StringBuilder errors) {
        if (!expected.equals(result)) {
            errors.append(message).append(": column ").append(expected)
                .append(", parameter ").append(result).append('\n');
        }

        if (expected.contains("org.hsqldb") || expected.contains("xception")
                || expected.contains("Error")) {
            errors.append(message).append(": ").append(expected).append('\n');
        }
    }

    private static void compare(final ResultSet r, final CallableStatement p,
                                String message,
                                StringBuilder errors) throws Exception {
        for (final String getter : GETTERS) {
            String s = read(() -> CallableStatement.class
                .getMethod(getter, int.class).invoke(p, 2));

            check(message + " " + getter,
                  read(() -> ResultSet.class.getMethod(getter, int.class)
                      .invoke(r, 1)), s, errors);
            check(message + " " + getter + " wasNull", "" + r.wasNull(),
                  "" + p.wasNull(), errors);

            // by the name
            assertEquals(message + " " + getter, s,
                read(() -> CallableStatement.class
                    .getMethod(getter, String.class).invoke(p, "A")));
        }

        for (final Class<?> type : CLASSES) {
            String s = read(() -> p.getObject(2, type));

            check(message + " " + type, read(() -> r.getObject(1, type)), s,
                  errors);
            assertEquals(message + " " + type, s,
                         read(() -> p.getObject("A", type)));
        }

        final Calendar calendar = Calendar.getInstance(
            TimeZone.getTimeZone("GMT+7"));

        check(message + " date", read(() -> r.getDate(1, calendar)),
              read(() -> p.getDate(2, calendar)), errors);
        check(message + " time", read(() -> r.getTime(1, calendar)),
              read(() -> p.getTime(2, calendar)), errors);
        check(message + " timestamp", read(() -> r.getTimestamp(1, calendar)),
              read(() -> p.getTimestamp(2, calendar)), errors);
        check(message + " map",
              read(() -> r.getObject(1, (Map<String, Class<?>>) null)),
              read(() -> p.getObject(2, (Map<String, Class<?>>) null)),
              errors);
    }

    public void testEmbedded() throws Exception {
        open("LOCKS");
        checkAll(admin, false);
    }

    public void testNull() throws Exception {
        open("LOCKS");
        checkAll(admin, true);
    }

    public void testServer() throws Exception {
        open("LOCKS");

        Server server = startServer(db, false);

        try (Connection c = connect(server)) {
            checkAll(c, false);
            checkAll(c, true);
        } finally {
            server.stop();
        }
    }
}
