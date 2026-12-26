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
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.NumberType;

/**
 * Numbers of all types are compared. Two exact numbers are compared exactly,
 * an exact number and a DOUBLE as DOUBLE values, in all predicates and joins,
 * with and without an index.
 */
@ForSubject(NumberType.class)
public class NumberComparisonTest extends TestCase {

    // name of the table and its column, type
    private static final String[][] columns = {
        { "i", "INT" }, { "b", "BIGINT" }, { "d", "DOUBLE" },
        { "n", "DECIMAL(20)" }, { "m", "DECIMAL(30,10)" },
        { "k", "DECIMAL(5,2)" }
    };
    private static final String[] values = {
        "0", "1", "-1", "1.5", "1.51", "2.1234567890", "2.1234567891",
        "9007199254740992", "9007199254740993", "9007199254740994",
        "9223372036854775807", "9223372036854775806", "-9007199254740993",
        "9007199254740993.5", "0.1", "0.3", "123456789012.0000000001"
    };
    private static final String[] operators = {
        "=", "<>", "<", "<=", ">", ">="
    };
    private Connection     connection;
    private Statement      st;
    private BigDecimal[][] stored;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();
        stored     = new BigDecimal[columns.length][values.length];

        for (int i = 0; i < columns.length; i++) {
            String c = columns[i][0];

            st.execute("CREATE TABLE t" + c + " (n" + c + " INT, " + c + " "
                       + columns[i][1] + ")");
            st.execute("INSERT INTO t" + c + " VALUES (-1, NULL)");

            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO t" + c + " VALUES (?, ?)")) {
                for (int j = 0; j < values.length; j++) {
                    BigDecimal value = getStored(columns[i][1], values[j]);

                    if (value == null) {
                        continue;
                    }

                    stored[i][j] = value;

                    ps.setInt(1, j);

                    if (columns[i][1].equals("DOUBLE")) {
                        ps.setDouble(2, value.doubleValue());
                    } else {
                        ps.setBigDecimal(2, value);
                    }

                    ps.execute();
                }
            }
        }
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    /** the value stored in the column, null if it is out of the range */
    private static BigDecimal getStored(String type, String value) {

        BigDecimal d = new BigDecimal(value);

        switch (type) {

            case "INT" :
                d = d.setScale(0, RoundingMode.DOWN);

                return d.abs().longValue() > Integer.MAX_VALUE
                       ? null
                       : d;

            case "BIGINT" :
            case "DECIMAL(20)" :
                return d.setScale(0, RoundingMode.DOWN);

            case "DECIMAL(5,2)" :
                d = d.setScale(2, RoundingMode.DOWN);

                return d.precision() > 5
                       ? null
                       : d;

            case "DOUBLE" :
                return new BigDecimal(d.doubleValue());

            default :
                return d;
        }
    }

    private void createIndexes() throws SQLException {

        for (String[] column : columns) {
            st.execute("CREATE INDEX x" + column[0] + " ON t" + column[0]
                       + " (" + column[0] + ")");
        }
    }

    private List<String> getRows(String sql) throws SQLException {

        List<String> rows = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                StringBuilder sb = new StringBuilder();

                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(' ');
                }

                rows.add(sb.toString());
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        Collections.sort(rows);

        return rows;
    }

    private static int compare(BigDecimal a, BigDecimal b, boolean isDouble) {
        return isDouble
               ? Double.compare(a.doubleValue(), b.doubleValue())
               : a.compareTo(b);
    }

    private static boolean test(String operator, int result) {

        switch (operator) {

            case "=" :
                return result == 0;

            case "<>" :
                return result != 0;

            case "<" :
                return result < 0;

            case "<=" :
                return result <= 0;

            case ">" :
                return result > 0;

            default :
                return result >= 0;
        }
    }

    private boolean isDouble(int i, int j) {
        return columns[i][1].equals("DOUBLE")
               || columns[j][1].equals("DOUBLE");
    }

    public void testColumns() throws Exception {

        for (int index = 0; index < 2; index++) {
            if (index == 1) {
                createIndexes();
            }

            for (int i = 0; i < columns.length; i++) {
                for (int j = 0; j < columns.length; j++) {
                    if (i == j) {
                        continue;
                    }

                    String a = columns[i][0];
                    String b = columns[j][0];

                    for (String operator : operators) {
                        List<String> expected = new ArrayList<>();

                        for (int x = 0; x < values.length; x++) {
                            for (int y = 0; y < values.length; y++) {
                                if (stored[i][x] != null
                                        && stored[j][y] != null
                                        && test(operator,
                                                compare(stored[i][x],
                                                        stored[j][y],
                                                        isDouble(i, j)))) {
                                    expected.add(x + " " + y + " ");
                                }
                            }
                        }

                        Collections.sort(expected);

                        String   where   = a + " " + operator + " " + b;
                        String   select  = "SELECT n" + a + ", n" + b
                                           + " FROM ";
                        String[] queries = {
                            "t" + a + " JOIN t" + b + " ON " + where,
                            "t" + b + " JOIN t" + a + " ON " + where,
                            "t" + a + ", t" + b + " WHERE CASE WHEN " + where
                            + " THEN TRUE ELSE FALSE END",
                            "t" + a + ", t" + b + " WHERE (" + a + ", 1) "
                            + operator + " (" + b + ", 1)"
                        };

                        for (String query : queries) {
                            assertEquals(index + " " + query, expected,
                                         getRows(select + query));
                        }

                        if (!operator.equals("=")) {
                            continue;
                        }

                        String[] wheres = {
                            a + " IN (" + b + ", NULL)",
                            a + " BETWEEN " + b + " AND " + b,
                            a + " IS NOT DISTINCT FROM " + b + " AND " + a
                            + " IS NOT NULL",
                            "NULLIF(" + a + ", " + b + ") IS NULL AND " + a
                            + " IS NOT NULL"
                        };

                        for (String query : wheres) {
                            assertEquals(index + " " + query, expected,
                                         getRows(select + "t" + a + ", t" + b
                                                 + " WHERE " + query));
                        }

                        // each row only once
                        List<String> rows = new ArrayList<>();

                        for (String row : expected) {
                            String id = row.substring(0, row.indexOf(' ') + 1);

                            if (!rows.contains(id)) {
                                rows.add(id);
                            }
                        }

                        Collections.sort(rows);

                        String sub = " (SELECT " + b + " FROM t" + b
                                     + " WHERE " + b + " IS NOT NULL)";

                        for (String in : new String[] { " IN", " = ANY" }) {
                            assertEquals(index + a + in + sub, rows, getRows(
                                "SELECT n" + a + " FROM t" + a + " WHERE " + a
                                + in + sub));
                        }

                        assertEquals(rows, getRows(
                            "SELECT n" + a + " FROM t" + a + " WHERE CASE"
                            + " WHEN " + a + " IN" + sub
                            + " THEN TRUE ELSE FALSE END"));
                        assertEquals(
                            getRows("SELECT COUNT(" + a + ") - " + rows.size()
                                    + " FROM t" + a),
                            getRows("SELECT COUNT(*) FROM t" + a + " WHERE "
                                    + a + " NOT IN" + sub));
                    }
                }
            }
        }
    }

    /** a condition is not derived when it does not follow from the others */
    public void testThreeTables() throws Exception {

        for (int index = 0; index < 2; index++) {
            if (index == 1) {
                createIndexes();
            }

            for (int i = 0; i < columns.length; i++) {
                for (int j = 0; j < columns.length; j++) {
                    for (int k = 0; k < columns.length; k++) {
                        if (i == j || i == k || j == k) {
                            continue;
                        }

                        String       a        = columns[i][0];
                        String       b        = columns[j][0];
                        String       c        = columns[k][0];
                        List<String> expected = new ArrayList<>();
                        List<String> constant = new ArrayList<>();

                        for (int x = 0; x < values.length; x++) {
                            for (int y = 0; y < values.length; y++) {
                                if (stored[i][x] == null
                                        || stored[j][y] == null
                                        || compare(stored[i][x], stored[j][y],
                                                   isDouble(i, j)) != 0) {
                                    continue;
                                }

                                for (int z = 0; z < values.length; z++) {
                                    if (stored[k][z] == null
                                            || compare(stored[j][y],
                                                       stored[k][z],
                                                       isDouble(j, k)) != 0) {
                                        continue;
                                    }

                                    String row = x + " " + y + " " + z + " ";

                                    expected.add(row);

                                    BigDecimal value =
                                        new BigDecimal("9007199254740993");

                                    if (compare(stored[j][y], value,
                                                isDouble(j, j)) == 0) {
                                        constant.add(row);
                                    }
                                }
                            }
                        }

                        Collections.sort(expected);
                        Collections.sort(constant);

                        String sql = "SELECT n" + a + ", n" + b + ", n" + c
                                     + " FROM t" + a + ", t" + b + ", t" + c
                                     + " WHERE " + a + " = " + b + " AND " + c
                                     + " = " + b;

                        assertEquals(sql, expected, getRows(sql));

                        sql += " AND " + b + " = 9007199254740993";

                        assertEquals(sql, constant, getRows(sql));
                    }
                }
            }
        }
    }

    /** constants and parameters */
    public void testConstants() throws Exception {

        st.execute("CREATE TABLE t (id INT, d DOUBLE, m DECIMAL(40,20))");
        st.execute("INSERT INTO t VALUES (1, 3.14159265358979323846,"
                   + " 3.14159265358979323846), (2, 0.1, 0.1),"
                   + " (3, 0.1E0 + 0.2E0, 0.3)");

        String[][] conditions = {
            { "d = 3.14159265358979323846", "[1 ]" },
            { "3.14159265358979323846 = d", "[1 ]" },
            { "d IN (3.14159265358979323846, 5)", "[1 ]" },
            { "m = 3.14159265358979323846E0", "[1 ]" },
            { "3.14159265358979323846E0 = m", "[1 ]" },
            { "m = 3.14159265358979323847", "[]" },
            { "m IN (3.14159265358979323847, 5)", "[]" },
            { "d = m", "[1 , 2 ]" }, { "m = d", "[1 , 2 ]" },
            { "d = 0.1", "[2 ]" }, { "0.1 = d", "[2 ]" },
            { "d = 0.3", "[]" }, { "0.3 = d", "[]" },
            { "d > 0.3", "[1 , 3 ]" }, { "0.3 < d", "[1 , 3 ]" },
            { "m <> d", "[3 ]" }, { "d <> m", "[3 ]" }
        };

        for (int index = 0; index < 2; index++) {
            if (index == 1) {
                st.execute("CREATE INDEX x1 ON t (d)");
                st.execute("CREATE INDEX x2 ON t (m)");
            }

            for (String[] condition : conditions) {
                assertEquals(condition[0], condition[1], getRows(
                    "SELECT id FROM t WHERE " + condition[0]).toString());
            }

            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT COUNT(*) FROM t WHERE d = ? AND ? = d")) {
                BigDecimal value = new BigDecimal("3.14159265358979323846");

                ps.setBigDecimal(1, value);
                ps.setBigDecimal(2, value);

                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    assertEquals(1, rs.getInt(1));
                }
            }
        }
    }

    /** infinite values and NaN are compared with exact numbers */
    public void testInfinity() throws Exception {

        st.execute("SET DATABASE SQL DOUBLE NAN FALSE");
        st.execute("CREATE TABLE t (id INT, d DOUBLE)");
        st.execute("INSERT INTO t VALUES (1, 1E0/0E0), (2, -1E0/0E0),"
                   + " (3, 0E0/0E0), (4, 5E0)");

        String[] types = { "INT", "BIGINT", "DECIMAL(30,2)", "DOUBLE" };

        for (String type : types) {
            String value = "CAST(5 AS " + type + ")";

            assertEquals(type, "[1 ]", getRows("SELECT id FROM t WHERE d > "
                                               + value).toString());
            assertEquals(type, "[1 ]", getRows("SELECT id FROM t WHERE "
                                               + value + " < d").toString());
            assertEquals(type, "[4 ]", getRows("SELECT id FROM t WHERE "
                                               + value + " = d").toString());
            assertEquals(type, "[4 ]", getRows("SELECT id FROM t WHERE d = "
                                               + value).toString());
            assertEquals(type, "[1 , 2 , 3 ]", getRows(
                "SELECT id FROM t WHERE " + value + " <> d").toString());
        }
    }
}
