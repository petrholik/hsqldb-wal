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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.Collation;

/**
 * Strings of columns with different collations are compared. The collation that
 * is used does not depend on the order of the columns, on the indexes and on
 * the order of the tables.
 */
@ForSubject(Collation.class)
public class CollationComparisonTest extends TestCase {

    // name of the table and its column, type, the ones with a higher number
    // have precedence
    private static final String[][] columns = {
        { "v", "VARCHAR(6)", "0" }, { "c", "CHAR(6)", "0" },
        { "e", "VARCHAR(6) COLLATE \"English 0\"", "1" },
        { "z", "VARCHAR(6) COLLATE \"Czech\"", "2" },
        { "p", "VARCHAR(6) COLLATE no_pad", "3" },
        { "u", "VARCHAR(6) COLLATE SQL_TEXT_UCC", "4" },
        { "i", "VARCHAR_IGNORECASE(6)", "4" }
    };
    private static final String[] values = {
        "abc", "ABC", "abc ", "Abc", "\u00e1bc", "", "b", "c", "ch", "h", "CH"
    };
    private static final String[] operators = {
        "=", "<>", "<", "<=", ">", ">="
    };
    private static final Collator english = getCollator("en",
                                                        Collator.PRIMARY);
    private static final Collator czech   = getCollator("cs", -1);
    private Connection            connection;
    private Statement             st;

    private static Collator getCollator(String language, int strength) {

        Collator collator = Collator.getInstance(new Locale(language));

        if (strength >= 0) {
            collator.setStrength(strength);
        }

        return collator;
    }

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE COLLATION no_pad FOR INFORMATION_SCHEMA.SQL_TEXT"
                   + " FROM INFORMATION_SCHEMA.SQL_TEXT NO PAD");

        for (String[] column : columns) {
            String c = column[0];

            st.execute("CREATE TABLE t" + c + " (n" + c + " INT, " + c + " "
                       + column[1] + ")");
            st.execute("INSERT INTO t" + c + " VALUES (-1, NULL)");

            for (int j = 0; j < values.length; j++) {
                st.execute("INSERT INTO t" + c + " VALUES (" + j + ", '"
                           + values[j] + "')");
            }
        }
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    private static String pad(String value, int length) {

        StringBuilder sb = new StringBuilder(value);

        while (sb.length() < length) {
            sb.append(' ');
        }

        return sb.toString();
    }

    /** the stored value */
    private static String getValue(int column, int index) {
        return column == 1
               ? pad(values[index], 6)
               : values[index];
    }

    private static int compare(int i, String a, int j, String b) {

        int rank = Math.max(Integer.parseInt(columns[i][2]),
                            Integer.parseInt(columns[j][2]));

        if (rank != 3) {
            int length = Math.max(a.length(), b.length());

            a = pad(a, length);
            b = pad(b, length);
        }

        switch (rank) {

            case 1 :
                return english.compare(a, b);

            case 2 :
                return czech.compare(a, b);

            case 4 :
                return a.compareToIgnoreCase(b);

            default :
                return a.compareTo(b);
        }
    }

    private static int compareRows(int i, int x, int j, int y) {
        return compare(i, getValue(i, x), j, getValue(j, y));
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

    public void testColumns() throws Exception {

        for (int index = 0; index < 2; index++) {
            if (index == 1) {
                createIndexes();
            }

            for (int i = 0; i < columns.length; i++) {
                for (int j = 0; j < columns.length; j++) {
                    if (i != j) {
                        checkColumns(i, j);
                    }
                }
            }
        }
    }

    private void checkColumns(int i, int j) throws SQLException {

        String a      = columns[i][0];
        String b      = columns[j][0];
        String select = "SELECT n" + a + ", n" + b + " FROM ";

        for (String operator : operators) {
            List<String> expected = new ArrayList<>();

            for (int x = 0; x < values.length; x++) {
                for (int y = 0; y < values.length; y++) {
                    if (test(operator, compareRows(i, x, j, y))) {
                        expected.add(x + " " + y + " ");
                    }
                }
            }

            Collections.sort(expected);

            String   where   = a + " " + operator + " " + b;
            String[] queries = {
                "t" + a + " JOIN t" + b + " ON " + where,
                "t" + b + " JOIN t" + a + " ON " + where,
                "t" + a + ", t" + b + " WHERE CASE WHEN " + where
                + " THEN TRUE ELSE FALSE END",
                "t" + a + ", t" + b + " WHERE (" + a + ", 1) " + operator
                + " (" + b + ", 1)",
                "t" + a + ", t" + b + " WHERE ARRAY[" + a + "] " + operator
                + " ARRAY[" + b + "] AND " + a + " IS NOT NULL AND " + b
                + " IS NOT NULL"
            };

            for (int k = 0; k < queries.length; k++) {
                if (k < 4 || operator.equals("=") || operator.equals("<>")) {
                    assertEquals(queries[k], expected,
                                 getRows(select + queries[k]));
                }
            }

            if (operator.equals("=")) {
                checkEqual(i, j, expected);
            }
        }
    }

    private void checkEqual(int i, int j,
                            List<String> expected) throws SQLException {

        String   a       = columns[i][0];
        String   b       = columns[j][0];
        String   notNull = " AND " + a + " IS NOT NULL";
        String[] wheres  = {
            a + " IN (" + b + ", NULL)", a + " IN (" + b + ")",
            a + " BETWEEN " + b + " AND " + b,
            a + " IS NOT DISTINCT FROM " + b + notNull,
            "NULLIF(" + a + ", " + b + ") IS NULL" + notNull,
            "CASE " + a + " WHEN " + b + " THEN 1 ELSE 0 END = 1",
            "(1, " + a + ") IN ((1, " + b + "), (2, 'x'))"
        };

        for (String where : wheres) {
            assertEquals(where, expected, getRows("SELECT n" + a + ", n" + b
                    + " FROM t" + a + ", t" + b + " WHERE " + where));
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

        String   sub        = "(SELECT " + b + " FROM t" + b + " WHERE " + b
                              + " IS NOT NULL)";
        String[] conditions = {
            a + " IN " + sub, a + " = ANY " + sub, "NOT " + a + " <> ALL "
            + sub, "CASE WHEN " + a + " IN " + sub
            + " THEN TRUE ELSE FALSE END",
            "EXISTS (SELECT * FROM t" + b + " WHERE " + a + " = " + b + ")",
            "EXISTS (SELECT * FROM t" + b + " WHERE " + b + " = " + a + ")"
        };

        for (String condition : conditions) {
            assertEquals(condition, rows, getRows("SELECT n" + a + " FROM t"
                    + a + " WHERE " + condition));
        }

        assertEquals(values.length - rows.size(),
                     getRows("SELECT n" + a + " FROM t" + a + " WHERE " + a
                             + " NOT IN " + sub).size());

        // the result of set operations
        assertEquals(getRows("SELECT COUNT(DISTINCT x) FROM (SELECT " + a
                             + " FROM t" + a + " UNION ALL SELECT " + b
                             + " FROM t" + b + ") q(x)"),
                     getRows("SELECT COUNT(DISTINCT x) FROM (SELECT " + b
                             + " FROM t" + b + " UNION ALL SELECT " + a
                             + " FROM t" + a + ") q(x)"));

        int count = 0;

        for (int x = 0; x < values.length; x++) {
            boolean found = false;

            for (int y = 0; y < values.length; y++) {
                found |= compareRows(i, x, j, y) == 0;
            }

            for (int y = 0; y < x; y++) {

                // the same collation as for two different columns
                if (compare(i, getValue(i, x), j, getValue(i, y)) == 0) {
                    found = false;
                }
            }

            if (found) {
                count++;
            }
        }

        assertEquals(count, getRows("SELECT " + a + " FROM t" + a + " WHERE "
                                    + a + " IS NOT NULL INTERSECT SELECT " + b
                                    + " FROM t" + b).size());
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
                        if (i != j && i != k && j != k) {
                            checkThreeTables(i, j, k);
                        }
                    }
                }
            }
        }
    }

    private void checkThreeTables(int i, int j, int k) throws SQLException {

        String       a        = columns[i][0];
        String       b        = columns[j][0];
        String       c        = columns[k][0];
        List<String> expected = new ArrayList<>();
        List<String> constant = new ArrayList<>();

        for (int x = 0; x < values.length; x++) {
            for (int y = 0; y < values.length; y++) {
                if (compareRows(i, x, j, y) != 0) {
                    continue;
                }

                for (int z = 0; z < values.length; z++) {
                    if (compareRows(j, y, k, z) != 0) {
                        continue;
                    }

                    String row = x + " " + y + " " + z + " ";

                    expected.add(row);

                    // the constant has the default collation
                    if (compare(j, getValue(j, y), 0, "ABC") == 0) {
                        constant.add(row);
                    }
                }
            }
        }

        Collections.sort(expected);
        Collections.sort(constant);

        String sql = "SELECT n" + a + ", n" + b + ", n" + c + " FROM t" + a
                     + ", t" + b + ", t" + c + " WHERE " + a + " = " + b
                     + " AND " + c + " = " + b;

        assertEquals(sql, expected, getRows(sql));

        sql += " AND " + b + " = 'ABC'";

        assertEquals(sql, constant, getRows(sql));
    }

    /** the collation of a column is used on both sides of a constant */
    public void testConstants() throws Exception {

        for (int index = 0; index < 2; index++) {
            if (index == 1) {
                createIndexes();
            }

            for (int i = 0; i < columns.length; i++) {
                String a = columns[i][0];

                for (String value : values) {
                    for (String operator : operators) {
                        List<String> left  = new ArrayList<>();
                        List<String> right = new ArrayList<>();

                        for (int x = 0; x < values.length; x++) {
                            int result = compare(i, getValue(i, x), 0, value);

                            if (test(operator, result)) {
                                left.add(x + " ");
                            }

                            if (test(operator, -result)) {
                                right.add(x + " ");
                            }
                        }

                        Collections.sort(left);
                        Collections.sort(right);

                        String   select     = "SELECT n" + a + " FROM t" + a
                                              + " WHERE ";
                        String[] conditions = {
                            a + " " + operator + " '" + value + "'",
                            "COALESCE(" + a + ", 'x') " + operator + " '"
                            + value + "'",
                            "COALESCE('" + value + "', " + a + ") "
                            + (operator.equals("=") ? "=" : operator) + " "
                            + a
                        };

                        assertEquals(conditions[0], left,
                                     getRows(select + conditions[0]));
                        assertEquals(conditions[1], left,
                                     getRows(select + conditions[1] + " AND "
                                             + a + " IS NOT NULL"));
                        assertEquals(conditions[2], right,
                                     getRows(select + conditions[2]));

                        String swapped = "'" + value + "' " + operator + " "
                                         + a;

                        assertEquals(swapped, right,
                                     getRows(select + swapped));
                    }
                }
            }
        }
    }

    /** the type of several values does not depend on their order */
    public void testCombinedTypes() throws Exception {

        st.execute("CREATE TABLE t (v VARCHAR(6), u VARCHAR(10) COLLATE"
                   + " SQL_TEXT_UCC, w VARCHAR(20), l CLOB)");
        st.execute("INSERT INTO t VALUES ('abc', 'abc', 'abc', 'abc')");

        String[] expressions = {
            "COALESCE(v, u)", "COALESCE(u, v)", "COALESCE(w, u)",
            "COALESCE(u, w)", "CASE WHEN TRUE THEN v ELSE u END",
            "CASE WHEN FALSE THEN u ELSE w END", "'' || u", "u || ''",
            "v || SUBSTRING(u FROM 1 FOR 0)", "GREATEST(v, u)", "LEAST(u, w)",
            "ANY_VALUE(u)", "(SELECT u FROM t)", "u", "UPPER(u)", "l || u",
            "u || l"
        };

        for (String expression : expressions) {
            boolean twice = expression.contains("l");
            String  value = twice
                            ? "'ABCABC'"
                            : "'ABC'";

            for (String condition : new String[] {
                expression + " = " + value, value + " = " + expression,
                expression + " IN (" + value + ", 'x')"
            }) {
                assertEquals(condition, "[1 ]", getRows(
                    "SELECT COUNT(*) FROM (SELECT " + expression
                    + " FROM t) q(x) WHERE " + condition.replace(
                        expression, "x")).toString());
            }
        }

        assertEquals("[TRUE TRUE TRUE TRUE ]", getRows(
            "SELECT (l = u), (u = l), (CAST('ABC' AS CLOB) = u),"
            + " (u = CAST('ABC' AS CLOB)) FROM t").toString());
        assertEquals("[FALSE FALSE ]", getRows(
            "SELECT (l = 'ABC'), (CAST('ABC' AS CLOB) = v)"
            + " FROM t").toString());

        // the rows of set operations
        for (String sql : new String[] {
            "SELECT v FROM t UNION SELECT UPPER(u) FROM t",
            "SELECT UPPER(u) FROM t UNION SELECT v FROM t",
            "SELECT v FROM t INTERSECT SELECT UPPER(u) FROM t",
            "SELECT UPPER(u) FROM t INTERSECT SELECT v FROM t"
        }) {
            assertEquals(sql, 1, getRows(sql).size());
        }

        assertEquals(0, getRows("SELECT v FROM t EXCEPT SELECT UPPER(u)"
                                + " FROM t").size());
        assertEquals(0, getRows("SELECT UPPER(u) FROM t EXCEPT SELECT v"
                                + " FROM t").size());
    }

    /** joins by names and MERGE */
    public void testJoinsAndMerge() throws Exception {

        st.execute("CREATE TABLE a (k VARCHAR(10), x INT)");
        st.execute("CREATE TABLE b (k VARCHAR(10) COLLATE SQL_TEXT_UCC,"
                   + " y INT)");
        st.execute("INSERT INTO a VALUES ('k', 1), ('K', 2), ('m', 3)");
        st.execute("INSERT INTO b VALUES ('k', 1), ('n', 2)");

        for (String sql : new String[] {
            "a NATURAL JOIN b", "b NATURAL JOIN a", "a JOIN b USING (k)",
            "b JOIN a USING (k)"
        }) {
            assertEquals(sql, "[1 1 , 2 1 ]",
                         getRows("SELECT x, y FROM " + sql).toString());
        }

        for (String sql : new String[] {
            "a FULL JOIN b USING (k)", "b FULL JOIN a USING (k)"
        }) {
            assertEquals(sql, "[1 1 , 2 1 , 3 null , null 2 ]",
                         getRows("SELECT x, y FROM " + sql).toString());
        }

        assertEquals(2, st.executeUpdate(
            "MERGE INTO a USING b ON a.k = b.k WHEN MATCHED THEN UPDATE SET"
            + " x = x + 10"));
        assertEquals(2, st.executeUpdate(
            "UPDATE a SET x = 5 WHERE k IN (SELECT k FROM b)"));
        assertEquals(1, st.executeUpdate(
            "DELETE FROM b WHERE k = ANY (SELECT k FROM a)"));
    }

    /** the default collation of the database */
    public void testDatabaseCollation() throws Exception {

        String[][] collations = {
            // collation, count of rows for v = 'abc', v = u, v = x
            { "SQL_TEXT", "1", "2", "1" }, { "SQL_TEXT_UCC", "1", "2", "1" },
            { "\"Czech\"", "1", "2", "1" }
        };

        for (String[] collation : collations) {
            st.execute("DROP SCHEMA PUBLIC CASCADE");
            st.execute("SET DATABASE COLLATION " + collation[0]);
            st.execute("CREATE TABLE t (v VARCHAR(6), x VARCHAR(6) COLLATE"
                       + " SQL_TEXT, u VARCHAR(6) COLLATE SQL_TEXT_UCC)");
            st.execute("INSERT INTO t VALUES ('abc', 'abc', 'ABC'),"
                       + " ('ABC', 'ABC', 'abc')");

            for (int index = 0; index < 2; index++) {
                if (index == 1) {
                    st.execute("CREATE INDEX i1 ON t (v)");
                    st.execute("CREATE INDEX i2 ON t (x)");
                    st.execute("CREATE INDEX i3 ON t (u)");
                }

                for (String[] condition : new String[][] {
                    { "v = 'abc'", "'abc' = v" }, { "v = u", "u = v" },
                    { "v = x", "x = v" }, { "v = u", "u IN (v)" }
                }) {
                    assertEquals(condition[0],
                                 getRows("SELECT x FROM t WHERE "
                                         + condition[0]),
                                 getRows("SELECT x FROM t WHERE "
                                         + condition[1]));
                }

                assertEquals("[2 ]", getRows(
                    "SELECT COUNT(*) FROM t WHERE v = u").toString());
                assertEquals("[1 ]", getRows(
                    "SELECT COUNT(*) FROM t WHERE x = 'abc'").toString());
                assertEquals("[2 ]", getRows(
                    "SELECT COUNT(*) FROM t WHERE 'aBc' = u").toString());
            }
        }
    }
}
