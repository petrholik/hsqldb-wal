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
import java.sql.Array;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.ParameterMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.UUID;

import org.hsqldb.result.ResultMetaData;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * The type of the elements of an array is the same over the network as in an
 * embedded database, with its length, precision and scale.
 */
@ForSubject(ResultMetaData.class)
public class ArrayNetworkTypeTest extends WaitTestCase {

    /** Types and the values stored. */
    private static final Object[][] ARRAYS = {
        { "DECIMAL(5,2)", new BigDecimal("1.5"), new BigDecimal("123.45"),
          null },
        { "DECIMAL(5,2)", new BigDecimal("1.555") },
        { "DECIMAL(20,10)", new BigDecimal("0.0123456789") },
        { "NUMERIC(9,3)", 1.125, 7, 3L, new BigDecimal("0.001") },
        { "DECIMAL", new BigDecimal("12") }, { "DOUBLE", 1.5, 1e300 },
        { "INTEGER", 1, 2 }, { "BIGINT", 1L << 40 }, { "SMALLINT", 3 },
        { "BOOLEAN", true, false }, { "VARCHAR(3)", "abc", "" },
        { "CHAR(5)", "abc" }, { "VARCHAR_IGNORECASE(4)", "aBc" },
        { "TIMESTAMP(0)", Timestamp.valueOf("2020-02-29 10:11:12.987") },
        { "TIMESTAMP(3)", Timestamp.valueOf("2020-02-29 10:11:12.987654") },
        { "TIMESTAMP(9)",
          Timestamp.valueOf("2020-02-29 10:11:12.987654321") },
        { "TIME(0)", LocalTime.parse("10:11:12.987") },
        { "TIME(4)", LocalTime.parse("10:11:12.987654") },
        { "TIMESTAMP(2) WITH TIME ZONE",
          OffsetDateTime.parse("2020-02-29T10:11:12.987+02:00") },
        { "INTERVAL DAY(5) TO SECOND(3)", Duration.ofMillis(90061234) },
        { "INTERVAL SECOND(4,6)", Duration.ofNanos(1234567000) },
        { "BINARY(3)", new byte[]{ 1, 2 } },
        { "VARBINARY(3)", new byte[]{ 1, 2 } }, { "BIT(4)", "1010" },
        { "BIT VARYING(9)", "101010101" }, { "UUID", new UUID(1, 2) }
    };

    private static String toString(Object o) throws SQLException {
        if (o instanceof Array) {
            Array a = (Array) o;

            return a.getBaseType() + a.getBaseTypeName()
                   + toString(a.getArray()) + a;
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

        return o == null ? "null" : o.getClass().getName() + ' ' + o;
    }

    private static String toString(ResultSetMetaData m,
                                   int i) throws SQLException {
        return m.getColumnTypeName(i) + ' ' + m.getColumnType(i) + ' '
               + m.getPrecision(i) + ' ' + m.getScale(i) + ' '
               + m.getColumnDisplaySize(i) + ' ' + m.getColumnClassName(i)
               + ' ' + m.isSigned(i) + ' ' + m.isSearchable(i);
    }

    private static String toString(ParameterMetaData m,
                                   int i) throws SQLException {
        return m.getParameterTypeName(i) + ' ' + m.getParameterType(i) + ' '
               + m.getPrecision(i) + ' ' + m.getScale(i) + ' '
               + m.getParameterClassName(i) + ' ' + m.isSigned(i);
    }

    /** Everything a program can see of arrays of the given element type. */
    private static String getResult(Connection c, String type,
                                    Object[] values) throws SQLException {
        StringBuilder b = new StringBuilder();

        try (Statement q = c.createStatement()) {
            q.execute("CREATE TABLE a(id INT IDENTITY, a " + type
                      + " ARRAY)");

            for (String sql : new String[] {
                "INSERT INTO a(a) VALUES (?)",
                "INSERT INTO a(a) VALUES (CAST(? AS " + type + " ARRAY))",
                "UPDATE a SET a = ? WHERE id = 1",
                "INSERT INTO a(a) SELECT a FROM a WHERE a = ?"
            }) {
                try (PreparedStatement p = c.prepareStatement(sql)) {
                    b.append(toString(p.getParameterMetaData(), 1))
                        .append('\n');
                    p.setObject(1, values);
                    b.append(p.executeUpdate()).append('\n');
                }
            }

            try (PreparedStatement p = c.prepareStatement(
                    "SELECT a, a[1], CAST(a AS VARCHAR(300)) FROM a"
                    + " ORDER BY id");
                    ResultSet r = p.executeQuery()) {
                ResultSetMetaData m = r.getMetaData();
                ResultSetMetaData n = p.getMetaData();

                for (int i = 1; i <= m.getColumnCount(); i++) {
                    b.append(toString(m, i)).append('\n');
                    assertEquals(toString(m, i), toString(n, i));
                }

                while (r.next()) {
                    for (int i = 1; i <= m.getColumnCount(); i++) {
                        b.append(toString(r.getObject(i))).append(' ')
                            .append(r.getString(i)).append('\n');
                    }
                }
            }

            // an array that was read is a parameter
            try (ResultSet r = q.executeQuery("SELECT a FROM a WHERE id = 0");
                    PreparedStatement p = c.prepareStatement(
                        "SELECT COUNT(*) FROM a WHERE a = ?")) {
                r.next();
                p.setArray(1, r.getArray(1));

                try (ResultSet x = p.executeQuery()) {
                    x.next();
                    b.append(x.getInt(1));
                }
            }

            q.execute("DROP TABLE a");
        }

        return b.toString();
    }

    private static String getRoutines(Connection c) throws SQLException {
        StringBuilder b = new StringBuilder();

        try (Statement q = c.createStatement()) {
            q.execute("CREATE FUNCTION f(a DECIMAL(5,2) ARRAY)"
                      + " RETURNS DECIMAL(6,3) ARRAY RETURN a");
            q.execute("CREATE PROCEDURE p(IN a DECIMAL(5,2) ARRAY,"
                      + " OUT b TIMESTAMP(3) ARRAY, INOUT c DECIMAL(4,1)"
                      + " ARRAY) BEGIN ATOMIC SET b = ARRAY[TIMESTAMP"
                      + " '2020-01-01 01:02:03.456']; SET c = a; END");

            try (PreparedStatement p = c.prepareStatement(
                    "SELECT f(?) FROM (VALUES (1))")) {
                p.setObject(1, new Object[]{ new BigDecimal("1.25"), 1.5 });

                try (ResultSet r = p.executeQuery()) {
                    r.next();
                    b.append(toString(p.getParameterMetaData(), 1))
                        .append(toString(r.getMetaData(), 1))
                        .append(toString(r.getObject(1)));
                }
            }

            try (CallableStatement p = c.prepareCall("{call p(?, ?, ?)}")) {
                p.registerOutParameter(2, Types.ARRAY);
                p.registerOutParameter(3, Types.ARRAY);
                p.setObject(1, new Object[]{ new BigDecimal("1.25") });
                p.setObject(3, new Object[]{ 2.5 });
                p.execute();

                for (int i = 1; i < 4; i++) {
                    b.append(toString(p.getParameterMetaData(), i));
                }

                b.append(toString(p.getArray(2)))
                    .append(toString(p.getArray(3)));
            }

            q.execute("DROP PROCEDURE p");
            q.execute("DROP FUNCTION f");
        }

        return b.toString();
    }

    private void compare(boolean isHttp) throws Exception {
        open("LOCKS");

        Server server = startServer(db, isHttp);

        try (Connection c = connect(server)) {
            for (Object[] item : isHttp
                                 ? Arrays.copyOf(ARRAYS, 3)
                                 : ARRAYS) {
                String type = (String) item[0];
                Object[] values = Arrays.copyOfRange(item, 1, item.length);

                assertEquals(type, getResult(admin, type, values),
                             getResult(c, type, values));
            }

            assertEquals(getRoutines(admin), getRoutines(c));
        } finally {
            server.stop();
        }
    }

    public void testServer() throws Exception {
        compare(false);
    }

    public void testWebServer() throws Exception {
        compare(true);
    }

    public void testValues() throws Exception {
        open("LOCKS");
        s.execute("CREATE TABLE a(a DECIMAL(5,2) ARRAY)");

        Server server = startServer(db, false);

        try (Connection c = connect(server);
                PreparedStatement p = c.prepareStatement(
                    "INSERT INTO a VALUES (?)")) {
            p.setObject(1, new Object[]{ 1.5, "2.25", 3 });
            p.addBatch();
            p.setArray(1, c.createArrayOf("DOUBLE",
                                          new Object[]{ 0.75, null }));
            p.addBatch();
            p.executeBatch();
            assertEquals("ARRAY[1.50,2.25,3.00] ARRAY[0.75,NULL]",
                         get(s, "SELECT a FROM a"));

            try {
                p.setObject(1, new Object[]{ 1234.5 });
                p.executeUpdate();
                fail();
            } catch (SQLException e) {
                assertEquals("22003", e.getSQLState());
            }
        } finally {
            server.stop();
        }
    }

    public void testNestedArrays() throws Exception {
        open("LOCKS");
        s.execute("CREATE TABLE a(i INT ARRAY ARRAY,"
                  + " d DECIMAL(5,2) ARRAY ARRAY ARRAY)");

        Server server = startServer(db, false);

        try (Connection c = connect(server); Statement q = c.createStatement();
                PreparedStatement p = c.prepareStatement(
                    "INSERT INTO a VALUES (?, ?)")) {
            Object[] numbers = { new Object[]{ 1, 2 }, null,
                                 new Object[0], new Object[]{ null } };
            Object[] decimals = { new Object[]{ new Object[]{
                new BigDecimal("1.5") }, new Object[]{ } }, new Object[0] };

            p.setObject(1, numbers);
            p.setObject(2, decimals);
            p.executeUpdate();

            String expected = "ARRAY[ARRAY[1,2],NULL,ARRAY[],ARRAY[NULL]]"
                              + " ARRAY[ARRAY[ARRAY[1.50],ARRAY[]],ARRAY[]]";

            assertEquals(expected, get(s, "SELECT i, d FROM a"));
            assertEquals(expected, get(q, "SELECT i, d FROM a"));

            for (Statement x : new Statement[]{ s, q }) {
                try (ResultSet r = x.executeQuery("SELECT * FROM a")) {
                    r.next();

                    Object[] a = (Object[]) r.getArray(1).getArray();

                    assertEquals(4, a.length);
                    assertEquals(2, ((Object[]) ((Array) a[0])
                        .getArray())[1]);
                }
            }
        } finally {
            server.stop();
        }
    }
}
