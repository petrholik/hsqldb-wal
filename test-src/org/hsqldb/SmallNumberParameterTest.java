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
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.NumberType;

/**
 * A number given as a parameter is stored as it is or refused.
 */
@ForSubject(NumberType.class)
public class SmallNumberParameterTest extends WaitTestCase {

    private static final long[] NUMBERS = {
        0, 1, -1, 100, 127, 128, -128, -129, 200, 255, 256, 300, 32767, 32768,
        -32768, -32769, 65535, 65536, 65537, 123456, -123456, 2147483647,
        2147483648L, -2147483648, -2147483649L, 4294967296L, 4294967297L,
        9223372036854775807L, -9223372036854775808L
    };
    private static final String[] COLUMNS = { "a", "b", "i", "l" };
    private static final int WAYS = 13;

    private static boolean isInRange(int column, long n) {
        switch (column) {
            case 0 :
                return n == (byte) n;

            case 1 :
                return n == (short) n;

            case 2 :
                return n == (int) n;

            default :
                return true;
        }
    }

    private static boolean isExact(long n) {
        return n == (long) (double) n
               && n != Long.MAX_VALUE
               && n != Long.MIN_VALUE;
    }

    /** Returns false if the number does not have the Java type. */
    private static boolean set(PreparedStatement p, int index, int way,
                               long n) throws SQLException {
        switch (way) {
            case 0 :
                p.setLong(index, n);

                return true;

            case 1 :
                p.setObject(index, n);

                return true;

            case 2 :
                p.setBigDecimal(index, BigDecimal.valueOf(n));

                return true;

            case 3 :
                p.setObject(index, BigInteger.valueOf(n));

                return true;

            case 4 :
                p.setString(index, String.valueOf(n));

                return true;

            case 5 :
                p.setObject(index, n, Types.BIGINT);

                return true;

            case 6 :
                if (isExact(n)) {
                    p.setDouble(index, n);

                    return true;
                }

                return false;

            case 7 :
                p.setObject(index, String.valueOf(n));

                return true;

            case 8 :
                if (n == (int) n) {
                    p.setInt(index, (int) n);
                }

                return n == (int) n;

            case 9 :
                if (n == (int) n) {
                    p.setObject(index, (int) n);
                }

                return n == (int) n;

            case 10 :
                if (n == (short) n) {
                    p.setShort(index, (short) n);
                }

                return n == (short) n;

            case 11 :
                if (n == (byte) n) {
                    p.setByte(index, (byte) n);
                }

                return n == (byte) n;

            default :
                if (isExact(n) && n == (long) (float) n) {
                    p.setFloat(index, n);

                    return true;
                }

                return false;
        }
    }

    private void checkAll(Connection c) throws Exception {
        Statement q = c.createStatement();

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            q.execute("CREATE " + type + " TABLE n(id INT IDENTITY, a TINYINT,"
                      + " b SMALLINT, i INTEGER, l BIGINT)");

            for (int column = 0; column < COLUMNS.length; column++) {
                String name = COLUMNS[column];

                for (String sql : new String[] {
                    "INSERT INTO n(" + name + ") VALUES (?)",
                    "UPDATE n SET " + name + " = ?",
                    "INSERT INTO n(" + name + ") VALUES (?), (1)",
                    "MERGE INTO n USING (VALUES (1)) AS x(k) ON n.id = -1"
                    + " WHEN NOT MATCHED THEN INSERT (" + name
                    + ") VALUES (?)"
                }) {
                    checkStored(c, q, sql, column);
                }

                checkResultSet(c, q, column);
                checkComparison(c, q, column);
            }

            q.execute("DROP TABLE n");
        }

        checkArithmetic(c);
    }

    private void checkStored(Connection c, Statement q, String sql,
                             int column) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            for (int way = 0; way < WAYS; way++) {
                for (long n : NUMBERS) {
                    String message = sql + " " + way + " " + n;

                    q.execute("DELETE FROM n");

                    if (sql.startsWith("UPDATE")) {
                        q.execute("INSERT INTO n(a) VALUES (1)");
                    }

                    try {
                        if (!set(p, 1, way, n)) {
                            continue;
                        }

                        p.executeUpdate();
                    } catch (SQLException e) {
                        assertFalse(message, isInRange(column, n));
                        assertEquals(message, "22003", e.getSQLState());

                        continue;
                    }

                    assertTrue(message, isInRange(column, n));
                    assertEquals(message, String.valueOf(n),
                                 get(q, "SELECT " + COLUMNS[column]
                                     + " FROM n ORDER BY id LIMIT 1"));
                    assertEquals(message, "1",
                                 get(q, "SELECT COUNT(*) FROM n WHERE "
                                     + COLUMNS[column] + " = " + n
                                     + (n == 1 ? " AND id = (SELECT MIN(id)"
                                        + " FROM n)" : "")));
                }
            }
        }
    }

    private void checkResultSet(Connection c, Statement q,
                                int column) throws SQLException {
        for (long n : NUMBERS) {
            for (int way = 0; way < 4; way++) {
                String message = COLUMNS[column] + " " + way + " " + n;

                q.execute("DELETE FROM n");

                try (Statement u = c.createStatement(
                        ResultSet.TYPE_SCROLL_SENSITIVE,
                        ResultSet.CONCUR_UPDATABLE);
                        ResultSet r = u.executeQuery("SELECT "
                            + COLUMNS[column] + " FROM n")) {
                    r.moveToInsertRow();

                    if (way == 0) {
                        r.updateLong(1, n);
                    } else if (way == 1) {
                        r.updateObject(1, n);
                    } else if (way == 2) {
                        r.updateBigDecimal(1, BigDecimal.valueOf(n));
                    } else if (n == (int) n) {
                        r.updateInt(1, (int) n);
                    } else {
                        continue;
                    }

                    r.insertRow();
                } catch (SQLException e) {
                    assertFalse(message, isInRange(column, n));
                    assertEquals(message, "22003", e.getSQLState());

                    continue;
                }

                assertTrue(message, isInRange(column, n));
                assertEquals(message, String.valueOf(n),
                             get(q, "SELECT " + COLUMNS[column] + " FROM n"));
            }
        }
    }

    /** All integers can be compared with the columns of the small types. */
    private void checkComparison(Connection c, Statement q,
                                 int column) throws SQLException {
        String name = COLUMNS[column];

        q.execute("DELETE FROM n");
        q.execute("INSERT INTO n(" + name + ") VALUES (1), (0), (-1), (64),"
                  + " (100), (-128), (127), (NULL)");

        for (int index = 0; index < 2; index++) {
            for (String condition : new String[] {
                "# = ?", "? = #", "# <> ?", "# < ?", "? < #", "# >= ?",
                "# IN (?, 5)", "# IN (5, ?)", "# NOT IN (?, 5)",
                "# BETWEEN ? AND 200000", "# BETWEEN -200000 AND ?",
                "# IS DISTINCT FROM ?", "(#, 1) = (?, 1)", "(?, 1) = (#, 1)",
                "(#, 1) IN ((?, 1), (5, 1))",
                "CASE # WHEN ? THEN TRUE ELSE FALSE END", "NOT # = ?",
                "NULLIF(#, ?) IS NULL"
            }) {
                String sql = "SELECT COUNT(*) FROM n WHERE "
                             + condition.replace("#", name);

                try (PreparedStatement p = c.prepareStatement(sql)) {
                    for (long n : NUMBERS) {
                        if (n != (int) n) {
                            continue;
                        }

                        String expected = get(q, sql.replace("?",
                            String.valueOf(n)));

                        for (int way = 0; way < 2; way++) {
                            if (way == 0) {
                                p.setInt(1, (int) n);
                            } else {
                                p.setLong(1, n);
                            }

                            try (ResultSet r = p.executeQuery()) {
                                r.next();
                                assertEquals(sql + " " + n, expected,
                                             r.getString(1));
                            }
                        }
                    }
                }
            }

            q.execute(index == 0
                      ? "CREATE INDEX xi ON n(" + name + ")"
                      : "DROP INDEX xi");
        }
    }

    private void checkArithmetic(Connection c) throws SQLException {
        try (Statement q = c.createStatement()) {
            q.execute("CREATE TABLE n(a TINYINT, b SMALLINT)");
            q.execute("INSERT INTO n VALUES (3, 1000)");

            for (String name : new String[]{ "a", "b" }) {
                for (String e : new String[] {
                    "# + ?", "? + #", "# - ?", "? - #", "# * ?", "? * #",
                    "# / ?", "? / #"
                }) {
                    String sql = "SELECT " + e.replace("#", name)
                                 + " FROM n";

                    try (PreparedStatement p = c.prepareStatement(sql)) {
                        for (int n : new int[]{ 1, -7, 200, 123456,
                                -123456 }) {
                            p.setInt(1, n);

                            try (ResultSet r = p.executeQuery()) {
                                r.next();
                                assertEquals(sql + " " + n,
                                             get(q, sql.replace("?",
                                                 String.valueOf(n))),
                                             r.getString(1));

                                // the type of the result is as before
                                assertEquals(sql, Types.INTEGER,
                                             r.getMetaData()
                                                 .getColumnType(1));
                            }
                        }
                    }
                }
            }

            q.execute("DROP TABLE n");
        }
    }

    private void checkArrays(Connection c) throws SQLException {
        try (Statement q = c.createStatement()) {
            q.execute("CREATE TABLE n(a TINYINT ARRAY, b SMALLINT ARRAY,"
                      + " i INTEGER ARRAY, l BIGINT ARRAY)");

            for (int column = 0; column < COLUMNS.length; column++) {
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO n(" + COLUMNS[column]
                        + ") VALUES (?)")) {
                    for (long n : NUMBERS) {
                        q.execute("DELETE FROM n");

                        try {
                            p.setArray(1, c.createArrayOf("BIGINT",
                                new Object[]{ 1L, n }));
                            p.executeUpdate();
                        } catch (RuntimeException | SQLException e) {
                            assertFalse(isInRange(column, n));

                            continue;
                        }

                        assertTrue(COLUMNS[column] + " " + n,
                                   isInRange(column, n));
                        assertEquals("ARRAY[1," + n + "]",
                                     get(q, "SELECT CAST(" + COLUMNS[column]
                                         + " AS VARCHAR(60)) FROM n"));
                    }
                }
            }

            q.execute("DROP TABLE n");
        }
    }

    public void testEmbedded() throws Exception {
        open("LOCKS");
        checkAll(admin);
        checkArrays(admin);
    }

    public void testServer() throws Exception {
        open("LOCKS");

        Server server = startServer(db, false);

        try (Connection c = connect(server)) {
            checkAll(c);
            checkArrays(c);
        } finally {
            server.stop();
        }
    }

    public void testRoutines() throws Exception {
        open("LOCKS");

        for (int column = 0; column < 3; column++) {
            String type = new String[]{ "TINYINT", "SMALLINT",
                                        "INTEGER" }[column];

            s.execute("CREATE FUNCTION f(i " + type + ") RETURNS "
                      + type + " RETURN i");
            s.execute("CREATE PROCEDURE p(IN i " + type
                      + ", OUT o VARCHAR(30)) SET o = 'x' || i");

            for (long n : NUMBERS) {
                if (n != (int) n) {
                    continue;
                }

                try (PreparedStatement p = admin.prepareStatement(
                        "SELECT f(?) FROM (VALUES (1))")) {
                    p.setInt(1, (int) n);

                    try (ResultSet r = p.executeQuery()) {
                        r.next();
                        assertEquals(type, n, r.getLong(1));
                    }

                    assertTrue(type + n, isInRange(column, n));
                } catch (SQLException e) {
                    assertFalse(type + n, isInRange(column, n));
                    assertEquals(type, "22003", e.getSQLState());
                }

                try (CallableStatement p = admin.prepareCall(
                        "{call p(?, ?)}")) {
                    p.registerOutParameter(2, Types.VARCHAR);
                    p.setInt(1, (int) n);
                    p.execute();
                    assertEquals(type, "x" + n, p.getString(2));
                    assertTrue(type + n, isInRange(column, n));
                } catch (SQLException e) {
                    assertFalse(type + n, isInRange(column, n));
                    assertEquals(type, "22003", e.getSQLState());
                }
            }

            s.execute("DROP PROCEDURE p");
            s.execute("DROP FUNCTION f");
        }
    }
}
