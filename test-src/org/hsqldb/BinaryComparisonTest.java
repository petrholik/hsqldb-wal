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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Binary strings of different types and lengths are compared. When one of them
 * is BINARY, the shorter one is extended with zeros, otherwise the shorter one
 * is smaller.
 */
@ForSubject(ExpressionLogical.class)
public class BinaryComparisonTest extends TestCase {

    private static final String[] values = {
        "", "00", "01", "0100", "0102", "010200", "01020000", "0102000000",
        "01020001", "0102000001", "010203", "01020304", "0102030400", "02",
        "ff", "7f"
    };
    private static final String[] operators = {
        "=", "<>", "<", "<=", ">", ">="
    };

    // name, type, longest value
    private static final String[][] columns = {
        { "f", "BINARY(4)", "4" }, { "g", "BINARY(5)", "5" },
        { "b", "VARBINARY(5)", "5" }, { "l", "BLOB", "5" }
    };
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();

        for (String[] column : columns) {
            String c = column[0];

            st.execute("CREATE TABLE t" + c + " (n" + c + " INT, " + c + " "
                       + column[1] + ")");

            for (int i = 0; i < values.length; i++) {
                if (values[i].length() / 2 <= Integer.parseInt(column[2])) {
                    st.execute("INSERT INTO t" + c + " VALUES (" + i + ", X'"
                               + values[i] + "')");
                }
            }

            st.execute("INSERT INTO t" + c + " VALUES (-1, NULL)");
        }
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    private void createIndexes() throws SQLException {
        st.execute("CREATE INDEX i1 ON tf (f)");
        st.execute("CREATE INDEX i2 ON tg (g)");
        st.execute("CREATE INDEX i3 ON tb (b)");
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

        java.util.Collections.sort(rows);

        return rows;
    }

    private static int compare(String a, String b, boolean isPadded) {

        if (isPadded) {
            while (a.length() < b.length()) {
                a += "00";
            }

            while (b.length() < a.length()) {
                b += "00";
            }
        }

        return Integer.signum(a.compareTo(b));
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

    private static String getStored(String[] column, String value) {

        if (column[1].startsWith("BINARY")) {
            while (value.length() / 2 < Integer.parseInt(column[2])) {
                value += "00";
            }
        }

        return value;
    }

    /** two columns, the first table is searched first or second */
    public void testColumns() throws Exception {

        for (int i = 0; i < 2; i++) {
            if (i == 1) {
                createIndexes();
            }

            for (String[] a : columns) {
                for (String[] b : columns) {
                    if (a == b) {
                        continue;
                    }

                    boolean isPadded = (a[1] + b[1]).contains("BINARY(4)")
                                       || (a[1] + b[1]).startsWith("BINARY")
                                       || b[1].startsWith("BINARY");

                    for (String operator : operators) {
                        boolean isLob = (a[1] + b[1]).contains("BLOB");

                        if (isLob && !operator.equals("=")
                                && !operator.equals("<>")) {
                            continue;
                        }

                        List<String> expected = new ArrayList<>();

                        for (int j = 0; j < values.length; j++) {
                            for (int k = 0; k < values.length; k++) {
                                String x = values[j];
                                String y = values[k];

                                if (x.length() / 2 <= Integer.parseInt(a[2])
                                        && y.length() / 2
                                           <= Integer.parseInt(b[2])
                                        && test(operator,
                                                compare(getStored(a, x),
                                                        getStored(b, y),
                                                        isPadded))) {
                                    expected.add(j + " " + k + " ");
                                }
                            }
                        }

                        java.util.Collections.sort(expected);

                        String where = a[0] + " " + operator + " " + b[0];
                        String cols  = "SELECT n" + a[0] + ", n" + b[0]
                                       + " FROM ";

                        assertEquals(where, expected, getRows(
                            cols + "t" + a[0] + " JOIN t" + b[0] + " ON "
                            + where));
                        assertEquals(where, expected, getRows(
                            cols + "t" + b[0] + " JOIN t" + a[0] + " ON "
                            + where));
                        assertEquals(where, expected, getRows(
                            cols + "t" + a[0] + ", t" + b[0] + " WHERE CASE"
                            + " WHEN " + where + " THEN TRUE ELSE FALSE END"));

                        if (!isLob) {
                            assertEquals(where, expected, getRows(
                                cols + "t" + a[0] + ", t" + b[0]
                                + " WHERE (" + a[0] + ", 1) " + operator
                                + " (" + b[0] + ", 1)"));
                        }

                        if (!operator.equals("=")) {
                            continue;
                        }

                        String[] equals = {
                            "NOT " + a[0] + " <> " + b[0],
                            "CASE " + a[0] + " WHEN " + b[0]
                            + " THEN 1 ELSE 0 END = 1",
                            "NULLIF(" + a[0] + ", " + b[0] + ") IS NULL AND "
                            + a[0] + " IS NOT NULL"
                        };

                        for (String equal : equals) {
                            assertEquals(equal, expected, getRows(
                                cols + "t" + a[0] + ", t" + b[0] + " WHERE "
                                + equal));
                        }

                        if (isLob) {
                            continue;
                        }

                        equals = new String[] {
                            a[0] + " IS NOT DISTINCT FROM " + b[0]
                            + " AND " + a[0] + " IS NOT NULL",
                            a[0] + " BETWEEN " + b[0] + " AND " + b[0],
                            a[0] + " IN (" + b[0] + ")",
                            a[0] + " IN (" + b[0] + ", NULL)",
                            "(" + a[0] + ", 1) IN ((" + b[0] + ", 1))"
                        };

                        for (String equal : equals) {
                            assertEquals(equal, expected, getRows(
                                cols + "t" + a[0] + ", t" + b[0] + " WHERE "
                                + equal));
                        }
                    }
                }
            }
        }
    }

    /** subqueries of all quantifiers */
    public void testSubqueries() throws Exception {

        for (int i = 0; i < 2; i++) {
            if (i == 1) {
                createIndexes();
            }

            for (String[] a : columns) {
                for (String[] b : columns) {
                    if (a == b || (a[1] + b[1]).contains("BLOB")) {
                        continue;
                    }

                    String ta     = "SELECT n" + a[0] + " FROM t" + a[0]
                                    + " WHERE ";
                    String exists = getRows(ta + "EXISTS (SELECT * FROM t"
                                            + b[0] + " WHERE " + a[0] + " = "
                                            + b[0] + ")").toString();
                    String sub    = "(SELECT " + b[0] + " FROM t" + b[0]
                                    + " WHERE " + b[0] + " IS NOT NULL)";
                    String none   = getRows(ta + "NOT EXISTS (SELECT * FROM t"
                                            + b[0] + " WHERE " + a[0] + " = "
                                            + b[0] + ") AND " + a[0]
                                            + " IS NOT NULL").toString();

                    assertEquals(exists, getRows(ta + a[0] + " IN "
                                                 + sub).toString());
                    assertEquals(exists, getRows(ta + a[0] + " = ANY "
                                                 + sub).toString());
                    assertEquals(exists, getRows(ta + "(" + a[0]
                        + ", 1) IN (SELECT " + b[0] + ", 1 FROM t" + b[0]
                        + ")").toString());
                    assertEquals(exists, getRows(ta + "CASE WHEN " + a[0]
                        + " IN " + sub + " THEN TRUE ELSE FALSE END")
                        .toString());
                    assertEquals(none, getRows(ta + a[0] + " NOT IN "
                                               + sub).toString());
                    assertEquals(none, getRows(ta + a[0] + " <> ALL "
                                               + sub).toString());

                    for (String operator : new String[] { "<", "<=", ">",
                                                          ">=" }) {
                        String any = getRows(ta + "EXISTS (SELECT * FROM t"
                                             + b[0] + " WHERE " + a[0] + " "
                                             + operator + " " + b[0] + ")")
                                     .toString();

                        assertEquals(any, getRows(ta + a[0] + " " + operator
                                                  + " ANY " + sub)
                                          .toString());
                    }
                }
            }
        }
    }

    /** constants and parameters on both sides */
    public void testConstants() throws Exception {

        for (int i = 0; i < 2; i++) {
            if (i == 1) {
                createIndexes();
            }

            for (String[] a : columns) {
                for (String value : values) {
                    List<String> expected = new ArrayList<>();
                    boolean      isPadded = a[1].startsWith("BINARY");

                    for (int j = 0; j < values.length; j++) {
                        if (values[j].length() / 2 <= Integer.parseInt(a[2])
                                && compare(getStored(a, values[j]), value,
                                           isPadded) == 0) {
                            expected.add(j + " ");
                        }
                    }

                    java.util.Collections.sort(expected);

                    String   from  = "SELECT n" + a[0] + " FROM t" + a[0]
                                     + " WHERE ";
                    String   x     = "X'" + value + "'";
                    String[] wheres = {
                        "%1$s = %2$s", "%2$s = %1$s", "%1$s IN (%2$s)",
                        "%1$s IN (%2$s, X'99')", "%2$s IN (%1$s)",
                        "%1$s = ANY (VALUES (%2$s), (X'99'))",
                        "%1$s IN (SELECT %2$s FROM tb)",
                        "(%1$s, 1) = (%2$s, 1)",
                        "(%1$s, 1) IN ((%2$s, 1), (X'99', 1))"
                    };

                    for (String where : wheres) {
                        if (a[1].equals("BLOB") && where.contains("SELECT")) {
                            continue;
                        }

                        String sql = from + String.format(where, a[0], x);

                        assertEquals(sql, expected, getRows(sql));
                    }

                    try (PreparedStatement ps = connection.prepareStatement(
                            "SELECT COUNT(*) FROM t" + a[0] + " WHERE "
                            + a[0] + " = ? OR ? = " + a[0])) {
                        byte[] bytes = new byte[value.length() / 2];

                        for (int j = 0; j < bytes.length; j++) {
                            bytes[j] = (byte) Integer.parseInt(
                                value.substring(2 * j, 2 * j + 2), 16);
                        }

                        ps.setBytes(1, bytes);
                        ps.setBytes(2, bytes);

                        try (ResultSet rs = ps.executeQuery()) {
                            rs.next();
                            assertEquals(a[1] + value, expected.size(),
                                         rs.getInt(1));
                        }
                    }
                }
            }
        }
    }

    /** several conditions on the same columns */
    public void testCombinedConditions() throws Exception {

        String[] conditions = {
            "f = b AND f = X'0102'", "f = b AND b = X'0102'",
            "b = f AND f = X'01020000'", "b = f AND b = X'01020000'",
            "f = b AND f IN (X'0102', X'01')",
            "f = b AND b IN (X'0102', X'01')", "f = b AND f > X'0101'",
            "f = b AND b > X'0102'", "f = b AND g = b AND f = X'0102'",
            "f = b AND g = f AND b = X'0102'",
            "f = g AND g = b AND g = X'0102'",
            "f = b OR (f = X'01' AND b = X'0102')",
            "(f = X'0102' OR f = X'01') AND b = f"
        };
        List<List<String>> results = new ArrayList<>();

        for (String condition : conditions) {

            // the conditions are not used to search in the tables
            results.add(getRows("SELECT nf, ng, nb FROM tf, tg, tb WHERE CASE"
                                + " WHEN " + condition
                                + " THEN TRUE ELSE FALSE END"));
        }

        for (int i = 0; i < 2; i++) {
            if (i == 1) {
                createIndexes();
            }

            for (int j = 0; j < conditions.length; j++) {
                for (String from : new String[] { "tf, tg, tb", "tb, tg, tf",
                                                  "tg, tf, tb" }) {
                    String sql = "SELECT nf, ng, nb FROM " + from + " WHERE "
                                 + conditions[j];

                    assertFalse(sql, results.get(j).isEmpty());
                    assertEquals(sql, results.get(j), getRows(sql));
                }
            }
        }
    }

    /** a BLOB longer than the part that is compared at once */
    public void testLongLob() throws Exception {

        st.execute("CREATE TABLE t (n INT, l BLOB)");
        st.execute("INSERT INTO t VALUES"
                   + " (1, X'0102' || REPEAT(X'00', 20000)),"
                   + " (2, X'0102' || REPEAT(X'00', 20000) || X'01'),"
                   + " (3, REPEAT(X'01', 20000))");
        assertEquals("[1 ]", getRows("SELECT n FROM t, tf WHERE l = f AND"
                                     + " f = X'0102' AND nf = 4").toString());
        assertEquals("[1 ]", getRows("SELECT n FROM t, tf WHERE f = l AND"
                                     + " nf = 4").toString());
        assertEquals("[2 , 3 ]", getRows("SELECT n FROM t, tf WHERE f <> l"
                                         + " AND nf = 4").toString());
        assertEquals("[]", getRows("SELECT n FROM t, tb WHERE b = l OR l = b")
                           .toString());
        assertEquals("[3 ]", getRows(
            "SELECT n FROM t WHERE l = REPEAT(X'01', 20000)").toString());
        assertEquals("[3 ]", getRows(
            "SELECT n FROM t WHERE REPEAT(X'01', 20000) = l").toString());
    }

    /** a UUID and a binary string or a BLOB */
    public void testUuid() throws Exception {

        st.execute("CREATE TABLE u (u UUID, l BLOB, f BINARY(16),"
                   + " b VARBINARY(20))");
        st.execute("INSERT INTO u VALUES"
                   + " ('00abcdef-0000-0000-0000-000000000000',"
                   + " X'00abcdef000000000000000000000000',"
                   + " X'00abcdef', X'00abcdef000000000000000000000000')");

        for (String a : new String[] { "u", "l", "f", "b" }) {
            for (String b : new String[] { "u", "l", "f", "b" }) {
                String condition = a + " = " + b;

                assertEquals(condition, "[1 ]", getRows(
                    "SELECT COUNT(*) FROM u WHERE " + condition).toString());
                assertEquals(condition, "[1 ]", getRows(
                    "SELECT COUNT(*) FROM u WHERE NOT " + a + " <> " + b)
                    .toString());
            }
        }

        assertEquals("[null ]", getRows("SELECT NULLIF(u, l) FROM u")
                                .toString());
    }
}
