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
import java.sql.ParameterMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;

/**
 * A comparison of rows with parameters gives the same result as with
 * literals.
 */
public class RowParameterTest extends TestCase {

    private static final String[] operators = {
        "=", "<>", "<", "<=", ">", ">=", "IS DISTINCT FROM",
        "IS NOT DISTINCT FROM"
    };

    /** the definition of the column and values of the type */
    private static final String[][] types = {
        { "INTEGER", "1", "2", "3" },
        { "BIGINT", "1", "2", "3000000000" },
        { "DECIMAL(10,2)", "1.50", "2.00", "2.50" },
        { "DOUBLE", "1.5E0", "2E0", "2.5E0" },
        { "VARCHAR(5)", "'a'", "'ab'", "'b'" },
        { "CHAR(3)", "'a'", "'ab'", "'b'" },
        { "DATE", "DATE '2020-01-01'", "DATE '2020-01-02'",
          "DATE '2021-01-01'" },
        { "TIMESTAMP(3)", "TIMESTAMP '2020-01-01 10:00:00'",
          "TIMESTAMP '2020-01-01 10:00:00.5'",
          "TIMESTAMP '2021-01-01 00:00:00'" },
        { "BOOLEAN", "FALSE", "TRUE", "TRUE" },
        { "VARBINARY(4)", "X'01'", "X'0102'", "X'02'" },
        { "UUID", "CAST(X'00000000000000000000000000000001' AS UUID)",
          "CAST(X'00000000000000000000000000000002' AS UUID)",
          "CAST(X'00000000000000000000000000000003' AS UUID)" },
        { "INTERVAL DAY TO SECOND", "INTERVAL '1 10:00:00' DAY TO SECOND",
          "INTERVAL '2 00:00:00' DAY TO SECOND",
          "INTERVAL '3 10:00:00' DAY TO SECOND" }
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:rowparameter", "SA",
                                        "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /** the parameters are the values of the literals */
    private String query(String sql, List<String> literals)
    throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < literals.size(); i++) {
                Object value = null;

                if (!literals.get(i).equals("NULL")) {
                    try (ResultSet rs = s.executeQuery("VALUES "
                                                       + literals.get(i))) {
                        rs.next();

                        value = rs.getObject(1);
                    }
                }

                ps.setObject(i + 1, value);
            }

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sb.append(rs.getString(1)).append(' ');
                }
            }
        } catch (SQLException e) {
            fail(sql + ' ' + literals + ' ' + e);
        }

        return sb.toString();
    }

    private String query(String sql) throws SQLException {
        return query(sql, new ArrayList<>());
    }

    private static String getPredicate(String[] values, int parameters,
                                       String operator, boolean isSwapped,
                                       List<String> literals) {

        String[] row = values.clone();

        for (int i = 0; i < row.length; i++) {
            if ((parameters & 1 << i) != 0) {
                literals.add(row[i]);

                row[i] = "?";
            }
        }

        String constants = '(' + String.join(", ", row) + ')';

        return isSwapped
               ? constants + ' ' + operator + " (a, b)"
               : "(a, b) " + operator + ' ' + constants;
    }

    /** both columns have each of the types */
    public void testAllTypes() throws SQLException {

        for (int i = 0; i < types.length; i++) {
            String[] first  = types[i];
            String[] second = types[(i + 5) % types.length];

            s.execute("DROP TABLE t IF EXISTS");
            s.execute("CREATE TABLE t(id INT GENERATED ALWAYS AS IDENTITY, a "
                      + first[0] + ", b " + second[0] + ')');

            for (String a : new String[] { first[1], first[2], first[3],
                                           "NULL" }) {
                for (String b : new String[] { second[1], second[2], second[3],
                                               "NULL" }) {
                    s.execute("INSERT INTO t(a, b) VALUES (" + a + ", " + b
                              + ')');
                }
            }

            String[][] rows = {
                { first[2], second[2] }, { first[1], second[3] },
                { first[2], "NULL" }, { "NULL", second[2] },
            };

            for (String[] row : rows) {
                for (String operator : operators) {
                    for (int swapped = 0; swapped < 2; swapped++) {
                        String sql = "SELECT id FROM t WHERE ";
                        String expected = query(sql
                            + getPredicate(row, 0, operator, swapped == 1,
                                           new ArrayList<>())
                            + " ORDER BY id");

                        for (int k = 1; k < 4; k++) {
                            List<String> literals = new ArrayList<>();
                            String predicate = getPredicate(row, k, operator,
                                                            swapped == 1,
                                                            literals);

                            assertEquals(predicate + ' ' + literals + first[0]
                                         + ' ' + second[0], expected,
                                         query(sql + predicate
                                               + " ORDER BY id", literals));

                            // the negation and a join
                            String not = sql + "NOT (";

                            assertEquals(predicate,
                                         query(not
                                               + getPredicate(row, 0,
                                                   operator, swapped == 1,
                                                   new ArrayList<>())
                                               + ") ORDER BY id"),
                                         query(not + predicate
                                               + ") ORDER BY id", literals));
                        }
                    }
                }
            }

            // one value
            for (String operator : operators) {
                for (String value : new String[] { first[2], "NULL" }) {
                    List<String> literals = new ArrayList<>();

                    literals.add(value);

                    if (value.equals("NULL")
                            && !operator.contains("DISTINCT")) {
                        assertEquals("", query("SELECT id FROM t WHERE a "
                                               + operator + " ?", literals));

                        continue;
                    }

                    String expected = query("SELECT id FROM t WHERE a "
                                            + operator + ' ' + value
                                            + " ORDER BY id");

                    assertEquals(first[0] + operator, expected,
                                 query("SELECT id FROM t WHERE a " + operator
                                       + " ? ORDER BY id", literals));

                    expected = query("SELECT id FROM t WHERE " + value + ' '
                                     + operator + " a ORDER BY id");

                    assertEquals(first[0] + operator, expected,
                                 query("SELECT id FROM t WHERE ? " + operator
                                       + " a ORDER BY id", literals));
                }
            }
        }
    }

    /** literals of the parameters are after the statement */
    private void check(String sql, String... literals) throws SQLException {

        String       text   = sql;
        List<String> values = new ArrayList<>();

        for (String literal : literals) {
            text = text.replaceFirst("\\?", literal);

            values.add(literal);
        }

        assertEquals(sql, query(text), query(sql, values));
    }

    private void createTable() throws SQLException {
        s.execute("CREATE TABLE t(id INT PRIMARY KEY, a INT, b VARCHAR(5), d"
                  + " DATE)");
        s.execute("CREATE INDEX ix ON t(a, b)");
        s.execute("INSERT INTO t VALUES (1, 1, 'a', DATE '2020-01-01'), (2, 1,"
                  + " 'b', NULL), (3, 2, 'a', DATE '2020-01-03'), (4, NULL,"
                  + " 'a', NULL), (5, 2, NULL, DATE '2020-01-05')");
    }

    public void testOtherStatements() throws SQLException {

        createTable();

        String sql = "SELECT id FROM t WHERE ";

        check(sql + "(a, b) BETWEEN (?, 'a') AND (2, ?)", "1", "'a'");
        check(sql + "(a, b) NOT BETWEEN (?, ?) AND (?, ?)", "1", "'b'", "2",
              "'a'");
        check(sql + "(?, ?) BETWEEN (a, b) AND (2, 'z')", "1", "'b'");
        check(sql + "(SELECT x.a, x.b FROM t x WHERE x.id = t.id) = (?, ?)",
              "2", "'a'");
        check(sql + "(?, ?) >= (SELECT x.a, x.b FROM t x WHERE x.id = t.id)",
              "1", "'b'");
        check(sql + "(?, ?) IS NOT DISTINCT FROM (SELECT x.a, x.b FROM t x"
              + " WHERE x.id = t.id)", "1", "'b'");
        check(sql + "(a, b) IN ((?, ?), (?, 'b'))", "2", "'a'", "1");
        check(sql + "(?, ?) IN (SELECT x.a, x.b FROM t x WHERE x.id = t.id)",
              "1", "'b'");
        check(sql + "(a, b) > ANY (SELECT ?, ? FROM (VALUES 1))".replace("?, ?",
              "CAST(? AS INT), CAST(? AS VARCHAR(5))"), "1", "'a'");
        check(sql + "(?, ?) < ALL (SELECT a, b FROM t WHERE id IN (2, 3))", "1",
              "'a'");
        check(sql + "(?, ?) MATCH (SELECT a, b FROM t)", "2", "'a'");
        check(sql + "(a, id, b) <= (?, 2, ?)", "2", "'a'");
        check(sql + "((a + 1), (b || 'x')) > (?, ?)", "2", "'bx'");
        check(sql + "CASE WHEN (a, b) < (?, ?) THEN 1 ELSE 2 END = 2", "2",
              "'a'");
        check("SELECT x.id * 10 + y.id FROM t x JOIN t y ON (x.a, y.b) > (?, ?)"
              + " ORDER BY 1", "1", "'a'");
        check("SELECT a FROM t GROUP BY a HAVING (MAX(id), MIN(b)) >= (?, ?)"
              + " ORDER BY 1", "2", "'a'");
        check("SELECT (a, b) < (?, ?) FROM t ORDER BY id", "2", "'a'");
        check("SELECT a IS DISTINCT FROM ? FROM t ORDER BY id", "2");

        for (String literal : new String[] { "3", "NULL" }) {
            check("SELECT COUNT(*) FROM t WHERE (id, a) IS DISTINCT FROM (?,"
                  + " 2)", literal);
        }

        try (PreparedStatement ps = c.prepareStatement(
                "DELETE FROM t WHERE (a, b) > (?, ?)")) {
            ps.setInt(1, 1);
            ps.setString(2, "a");

            // with the null value of the row (2, NULL)
            assertEquals(3, ps.executeUpdate());
        }

        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE t SET a = 9 WHERE a IS NOT DISTINCT FROM ?")) {
            ps.setObject(1, null);
            assertEquals(1, ps.executeUpdate());
            ps.setInt(1, 1);
            assertEquals(1, ps.executeUpdate());
        }

        assertEquals("1 4 ", query("SELECT id FROM t WHERE a = 9 ORDER BY 1"));
    }

    public void testParameterMetaData() throws SQLException {

        createTable();

        String[][] predicates = {
            { "(a, d) < (?, ?)", "INTEGER DATE " },
            { "(?, ?) < (d, b)", "DATE VARCHAR " },
            { "(a, ?) <= (?, b)", "VARCHAR INTEGER " },
            { "? IS DISTINCT FROM d", "DATE " },
            { "(SELECT a, d FROM t) >= (?, ?)", "INTEGER DATE " },
            { "(a, b) BETWEEN (?, ?) AND (?, ?)",
              "INTEGER VARCHAR INTEGER VARCHAR " }
        };

        for (String[] predicate : predicates) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT * FROM t WHERE " + predicate[0])) {
                ParameterMetaData md = ps.getParameterMetaData();
                StringBuilder     sb = new StringBuilder();

                for (int i = 1; i <= md.getParameterCount(); i++) {
                    sb.append(md.getParameterTypeName(i)).append(' ');
                }

                assertEquals(predicate[0], predicate[1], sb.toString());
            }
        }
    }

    public void testErrors() throws SQLException {

        createTable();

        // both elements have no type, other degrees, other types
        String[][] predicates = {
            { "(?, a) < (?, 1)", "42567" }, { "(?, ?) = (?, ?)", "42567" },
            { "(a, NULL) < (1, ?)", "42567" },
            { "? IS DISTINCT FROM ?", "42567" },
            { "(a, b) < (?, ?, ?)", "42564" },
            { "(SELECT a, b FROM t) < (?, ?, ?)", "42564" },
            { "(a, ?) < ('x', b)", "42562" },
        };

        for (String[] predicate : predicates) {
            try {
                c.prepareStatement("SELECT * FROM t WHERE " + predicate[0]);
                fail(predicate[0]);
            } catch (SQLException e) {
                assertEquals(predicate[0], predicate[1], e.getSQLState());
            }
        }
    }
}
