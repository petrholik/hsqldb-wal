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

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * The elements of an array given as a parameter are converted, and refused,
 * like a parameter of the element type.
 */
@ForSubject(JDBCConnection.class)
public class ArrayParameterTest extends WaitTestCase {

    private static final String[] TYPES = {
        "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "DECIMAL(5,2)", "DOUBLE",
        "BOOLEAN", "CHAR(3)", "VARCHAR(3)", "VARCHAR(30)",
        "VARCHAR_IGNORECASE(3)", "DATE", "TIME(0)", "TIMESTAMP(0)",
        "TIME(0) WITH TIME ZONE", "TIMESTAMP(3) WITH TIME ZONE", "BINARY(3)",
        "VARBINARY(3)", "VARBINARY(16)", "BINARY(16)", "UUID", "BIT(4)",
        "BIT(8)", "BIT VARYING(8)", "INTERVAL DAY",
        "INTERVAL DAY TO SECOND", "INTERVAL MONTH",
        "INTERVAL YEAR TO MONTH", "OTHER"
    };
    private static final Object[] VALUES = {
        (byte) 1, (short) 300, 7, 123456, 3000000000L, 1.5f, 2.5, 1e300,
        Double.NaN, new BigDecimal("12.345"), new BigDecimal("12345.6"),
        BigInteger.TEN, true, false, 'c', "", "1", "abc", "abcdef", " 5 ",
        "2020-02-29", "10:11:12", "2020-02-29 10:11:12.987", "TRUE",
        "0a0b0c", "00000000-0000-0001-0000-000000000002", "1010",
        new byte[0], new byte[]{ 1, 2, 3 }, new byte[]{ 1, 2, 3, 4 },
        new byte[16], new byte[17], new BitSet(),
        BitSet.valueOf(new long[]{ 5 }), new UUID(1, 2),
        Date.valueOf("2020-02-29"), Time.valueOf("10:11:12"),
        Timestamp.valueOf("2020-02-29 10:11:12.987"), new java.util.Date(0),
        LocalDate.of(2020, 2, 29), LocalTime.of(10, 11, 12),
        LocalDateTime.of(2020, 2, 29, 10, 11, 12),
        OffsetDateTime.parse("2020-02-29T10:11:12+02:00"),
        OffsetTime.parse("10:11:12+02:00"), Instant.ofEpochSecond(5),
        ZonedDateTime.parse("2020-02-29T10:11:12+02:00"),
        Duration.ofSeconds(90061), Period.ofMonths(14), Period.ofDays(3),
        Locale.ENGLISH, new StringBuilder("x"), new int[]{ 1 },
        new Object[]{ 1 }, new Object() {
            @Override
            public String toString() {
                return "object";
            }
        }
    };
    private static final int WAYS = 7;

    /** An array of another JDBC driver. */
    private static Array getArray(final Object data) {
        return (Array) Proxy.newProxyInstance(
            ArrayParameterTest.class.getClassLoader(),
            new Class<?>[]{ Array.class }, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method,
                                     Object[] args) {
                    return method.getName().equals("getArray") ? data : null;
                }
            });
    }

    private static String toString(Object o) {
        if (o instanceof int[]) {
            return Arrays.toString((int[]) o);
        }

        if (o instanceof Object[]) {
            return Arrays.toString((Object[]) o);
        }

        if (o instanceof byte[]) {
            return Arrays.toString((byte[]) o);
        }

        return o == null ? "null" : o.getClass().getSimpleName() + ' ' + o;
    }

    private static void set(PreparedStatement p, int way,
                            Object o) throws SQLException {
        Object[] array = { o };

        switch (way) {
            case 0 :
                p.setObject(1, o);
                break;

            case 1 :
                p.setObject(1, array);
                break;

            case 2 :
                p.setObject(1, new ArrayList<>(Arrays.asList(array)));
                break;

            case 3 :
                p.setArray(1, getArray(array));
                break;

            case 4 :
                p.setObject(1, getArray(array));
                break;

            case 5 :
                Object typed = java.lang.reflect.Array.newInstance(
                    o.getClass(), 1);

                java.lang.reflect.Array.set(typed, 0, o);
                p.setObject(1, typed);
                break;

            default :

                // the last of several elements
                p.setObject(1, new Object[]{ null, null, o });
        }
    }

    private void checkAll(Connection c) throws SQLException {
        for (String type : TYPES) {
            try (Statement q = c.createStatement()) {
                q.execute("CREATE TABLE a(a " + type + ", r " + type
                          + " ARRAY)");

                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO a(a) VALUES (?)");
                        PreparedStatement r = c.prepareStatement(
                            "INSERT INTO a(r) VALUES (?)")) {
                    for (Object value : VALUES) {
                        String expected = getResult(p, q, 0, value);

                        for (int way = 1; way < WAYS; way++) {
                            assertEquals(type + " way " + way + " "
                                         + toString(value), expected,
                                         getResult(r, q, way, value));
                        }

                        checkUpdate(c, q, type, value, expected);
                    }
                }

                q.execute("DROP TABLE a");
            }
        }
    }

    /** Returns the stored value or the SQLSTATE. */
    private static String getResult(PreparedStatement p, Statement q, int way,
                                    Object value) throws SQLException {
        q.execute("DELETE FROM a");

        try {
            set(p, way, value);
            p.executeUpdate();
        } catch (SQLException e) {
            return "error " + e.getSQLState();
        }

        return getStored(q, way == 0 ? "a" : way == 6 ? "r[3]" : "r[1]");
    }

    private static String getStored(Statement q,
                                    String column) throws SQLException {
        try (ResultSet r = q.executeQuery("SELECT " + column + " FROM a")) {
            assertTrue(r.next());

            String s = toString(r.getObject(1));

            assertFalse(r.next());

            return s;
        }
    }

    private void checkUpdate(Connection c, Statement q, String type,
                             Object value,
                             String expected) throws SQLException {
        for (int way = 0; way < 3; way++) {
            String result;

            q.execute("DELETE FROM a");

            try (Statement u = c.createStatement(
                    ResultSet.TYPE_SCROLL_SENSITIVE,
                    ResultSet.CONCUR_UPDATABLE);
                    ResultSet r = u.executeQuery("SELECT a, r FROM a")) {
                r.moveToInsertRow();
                r.updateNull(way == 0 ? 2 : 1);

                if (way == 0) {
                    r.updateObject(1, value);
                } else if (way == 1) {
                    r.updateObject(2, new Object[]{ value });
                } else {
                    r.updateArray(2, getArray(new Object[]{ value }));
                }

                r.insertRow();
                result = getStored(q, way == 0 ? "a" : "r[1]");
            } catch (SQLException e) {
                result = "error " + e.getSQLState();
            }

            assertEquals(type + " update " + way + " " + toString(value),
                         expected, result);
        }
    }

    public void testEmbedded() throws Exception {
        open("LOCKS");
        checkAll(admin);
    }

    public void testServer() throws Exception {
        open("LOCKS");

        Server server = startServer(db, false);

        try (Connection c = connect(server)) {
            checkAll(c);
            checkBytes(c);
        } finally {
            server.stop();
        }
    }

    private static void refuse(String state, PreparedStatement p,
                               Object value) {
        try {
            p.setObject(1, value);
            p.execute();
            fail(state + " expected for " + toString(value));
        } catch (SQLException e) {
            assertEquals(toString(value), state, e.getSQLState());
        }
    }

    public void testLimits() throws Exception {
        open("LOCKS");
        s.execute("CREATE TABLE a(v VARCHAR(2) ARRAY[2], n INT ARRAY ARRAY,"
                  + " d DATE ARRAY)");

        try (PreparedStatement p = admin.prepareStatement(
                "INSERT INTO a(v) VALUES (?)")) {
            refuse("22001", p, new Object[]{ "ab", "abc" });
            refuse("22001", p, admin.createArrayOf("VARCHAR",
                new Object[]{ "abc" }));
            refuse("2202F", p, new Object[]{ "a", "b", "c" });
            refuse("42563", p, "ab");
            refuse("42563", p, new int[]{ 1 });
            refuse("0A000", p, getArray(new int[]{ 1 }));
            refuse("0A000", p, getArray(null));

            // the statement can be used after the errors
            p.setObject(1, new Object[]{ "ab", null });
            assertEquals(1, p.executeUpdate());
            p.setObject(1, new Object[0]);
            assertEquals(1, p.executeUpdate());
            p.setObject(1, null);
            assertEquals(1, p.executeUpdate());
            p.setArray(1, null);
            assertEquals(1, p.executeUpdate());
            assertEquals("1 1 2", get(s, "SELECT"
                + " COUNT(CASE WHEN CARDINALITY(v) = 2 THEN 1 END),"
                + " COUNT(CASE WHEN CARDINALITY(v) = 0 THEN 1 END),"
                + " COUNT(CASE WHEN v IS NULL THEN 1 END) FROM a"));
            s.execute("DELETE FROM a");
        }

        try (PreparedStatement p = admin.prepareStatement(
                "INSERT INTO a(n) VALUES (?)")) {
            refuse("22018", p, new Object[]{ new Object[]{ 1, "x" } });
            refuse("42563", p, new Object[]{ 1 });
            refuse("22003", p, new Object[]{
                Collections.singletonList(1).toArray(),
                getArray(new Object[]{ 1L << 40 }) });
            p.setObject(1, new Object[]{ new Object[]{ 1, "2" }, null,
                new ArrayList<Object>(Arrays.asList(3L)),
                getArray(new Integer[]{ 4 }), new Integer[]{ 5, null } });
            assertEquals(1, p.executeUpdate());
            assertEquals("ARRAY[ARRAY[1,2],NULL,ARRAY[3],ARRAY[4],"
                         + "ARRAY[5,NULL]]", get(s, "SELECT n FROM a"));
            s.execute("DELETE FROM a");
        }

        // an array of the driver with elements of another type
        try (PreparedStatement p = admin.prepareStatement(
                "INSERT INTO a(d) VALUES (?)")) {
            refuse("42561", p, admin.createArrayOf("BOOLEAN",
                new Object[]{ true }));
            p.setArray(1, admin.createArrayOf("DATE",
                new Object[]{ "2020-02-29", LocalDate.of(2020, 3, 1) }));
            assertEquals(1, p.executeUpdate());
            assertEquals("2020-03-01", get(s, "SELECT d[2] FROM a"));
        }
    }

    public void testCreateArrayOf() throws Exception {
        open("LOCKS");

        UUID uuid = new UUID(1, 2);

        for (Object[] item : new Object[][] {
            { "UUID", uuid, uuid }, { "UUID", uuid.toString(), uuid },
            { "DATE", "2020-02-29", Date.valueOf("2020-02-29") },
            { "INTEGER", "12", 12 }, { "BIGINT", true, 1L },
            { "TIME", "10:11:12", Time.valueOf("10:11:12") },
            { "OTHER", Locale.ENGLISH, Locale.ENGLISH },
            { "BOOLEAN", 0, false }, { "VARCHAR", 12, "12" }
        }) {
            Object[] data = (Object[]) admin.createArrayOf(
                (String) item[0], new Object[]{ item[1], null }).getArray();

            assertEquals(2, data.length);
            assertEquals(item[2], data[0]);
            assertNull(data[1]);
        }

        for (Object[] item : new Object[][] {
            { "UUID", new byte[3], "22001" }, { "INTEGER", "x", "22018" },
            { "DATE", 1, "42561" }, { "TINYINT", 300, "22003" },
            { "INTEGER", new Object(), "42561" },
            { "BINARY", 1, "42563" }
        }) {
            try {
                admin.createArrayOf((String) item[0],
                                    new Object[]{ item[1] });
                fail((String) item[0]);
            } catch (SQLException e) {
                assertEquals((String) item[0], item[2], e.getSQLState());
            }
        }
    }

    /** A UUID with another number of bytes could not be read. */
    private void checkBytes(Connection c) throws SQLException {
        try (Statement q = c.createStatement()) {
            q.execute("CREATE TABLE a(u UUID, r UUID ARRAY)");
            q.execute("INSERT INTO a VALUES (NULL, ARRAY[NULL])");

            for (String sql : new String[] {
                "SELECT CAST(? AS UUID) FROM a",
                "SELECT COALESCE(u, ?) FROM a", "SELECT * FROM a WHERE u = ?",
                "SELECT * FROM a WHERE u IN (?, ?)", "UPDATE a SET u = ?",
                "SELECT CASE WHEN TRUE THEN ? ELSE u END FROM a",
                "SELECT u FROM a UNION SELECT ? FROM a"
            }) {
                try (PreparedStatement p = c.prepareStatement(sql)) {
                    if (sql.contains("?, ?")) {
                        p.setObject(2, null);
                    }

                    for (int length : new int[]{ 0, 1, 15, 17, 32 }) {
                        refuse("22001", p, new byte[length]);

                        try {
                            p.setBytes(1, new byte[length]);
                            p.execute();
                            fail(sql + length);
                        } catch (SQLException e) {
                            assertEquals(sql, "22001", e.getSQLState());
                        }
                    }

                    byte[] bytes = new byte[16];

                    bytes[7] = 1;
                    bytes[15] = 2;
                    p.setBytes(1, bytes);
                    p.execute();

                    if (sql.startsWith("SELECT C")) {
                        try (ResultSet r = p.getResultSet()) {
                            r.next();
                            assertEquals(new UUID(1, 2), r.getObject(1));
                        }
                    }
                }
            }

            assertEquals("00000000-0000-0001-0000-000000000002",
                         get(q, "SELECT u FROM a"));
            q.execute("DROP TABLE a");
        }
    }

    public void testUuidBytes() throws Exception {
        open("LOCKS");
        checkBytes(admin);
    }
}
