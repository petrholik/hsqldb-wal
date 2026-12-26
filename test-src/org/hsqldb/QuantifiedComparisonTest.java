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

import junit.framework.TestCase;

/**
 * ANY and ALL give the same results as the comparisons with each value.
 */
public class QuantifiedComparisonTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:quantified", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE COLLATION no_pad FOR INFORMATION_SCHEMA.SQL_TEXT"
                  + " FROM INFORMATION_SCHEMA.SQL_TEXT NO PAD");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ')
                  .append(rs.getString(2)).append("; ");
            }
        }

        return sb.toString();
    }

    private static final String[][] types = {
        { "VARCHAR(5)", "VARCHAR(5)" },
        { "VARCHAR(5) COLLATE SQL_TEXT_UCC", "VARCHAR(5)" },
        { "VARCHAR(5)", "VARCHAR(5) COLLATE SQL_TEXT_UCC" },
        { "VARCHAR(5) COLLATE \"Czech\"", "VARCHAR(5)" },
        { "VARCHAR(5)", "VARCHAR(5) COLLATE \"Czech\"" },
        { "VARCHAR(5) COLLATE SQL_TEXT_UCC", "VARCHAR(5) COLLATE \"Czech\"" },
        { "VARCHAR(5) COLLATE \"Czech\"", "VARCHAR(5) COLLATE \"Czech\"" },
        { "VARCHAR(5) COLLATE no_pad", "VARCHAR(5)" },
        { "VARCHAR(5)", "VARCHAR(5) COLLATE no_pad" },
        { "CHAR(5)", "VARCHAR(5) COLLATE SQL_TEXT_UCC" },
        { "VARBINARY(5)", "VARBINARY(5)" }, { "BINARY(5)", "VARBINARY(5)" },
        { "VARBINARY(5)", "BINARY(3)" },
        { "INT", "DECIMAL(5,1)" }, { "DOUBLE", "INT" }, { "BIGINT", "DOUBLE" },
        { "DATE", "TIMESTAMP(0) WITH TIME ZONE" },
        { "TIMESTAMP(0) WITH TIME ZONE", "DATE" }
    };
    private static final String[]   texts   = { "'a'", "'B'", "'b'", "'C'",
            "'ch'", "'CH'", "'d'", "'h'", "'a '", "'\u010d'", "''" };
    private static final String[]   binary  = { "X''", "X'00'", "X'01'",
            "X'0100'", "X'0101'", "X'02'" };
    private static final String[]   numbers = { "0", "1", "2", "10", "-1" };
    private static final String[]   dates   = { "DATE '2020-01-01'",
            "DATE '2020-01-02'", "DATE '2020-10-25'", "DATE '2019-12-31'" };

    public void testAllTypes() throws SQLException {

        String[] operators = { "=", "<>", "<", "<=", ">", ">=" };
        int      results   = 0;

        for (String[] type : types) {
            String[] values = type[0].contains("CHAR")
                              ? texts
                              : type[0].contains("BINARY")
                                ? binary
                                : type[1].startsWith("DATE")
                                  || type[0].startsWith("DATE")
                                  ? dates
                                  : numbers;

            s.execute("DROP TABLE f IF EXISTS");
            s.execute("DROP TABLE g IF EXISTS");
            s.execute("CREATE TABLE f(a " + type[0] + ", n INT)");
            s.execute("CREATE TABLE g(id INT, x " + type[1]
                      + ", n INT DEFAULT 1)");
            s.execute("INSERT INTO f VALUES (NULL, -1)");

            for (int i = 0; i < values.length; i++) {
                s.execute("INSERT INTO f VALUES (" + values[i] + ", " + i
                          + ")");
            }

            // the subquery has different combinations of the values
            for (int id = 0; id < values.length * 3; id++) {
                for (int i = 0; i < values.length; i++) {
                    if ((i + 1) * (id + 3) % 7 < 3
                            || i == id % values.length) {
                        s.execute("INSERT INTO g(id, x) VALUES (" + id + ", "
                                  + values[i] + ")");
                    }
                }

                if (id % 5 == 4) {
                    s.execute("INSERT INTO g(id, x) VALUES (" + id
                              + ", NULL)");
                }
            }

            for (String operator : operators) {
                String count = "(SELECT COUNT(CASE WHEN a " + operator
                               + " x THEN 1 END) FROM g WHERE id = i)";
                String not = "(SELECT COUNT(CASE WHEN NOT a " + operator
                             + " x THEN 1 END) FROM g WHERE id = i)";
                String ids = "(SELECT DISTINCT id FROM g) AS q(i), f";
                String any = "SELECT i, CASE WHEN " + count
                             + " > 0 THEN 'yes' WHEN " + not
                             + " = (SELECT COUNT(*) FROM g WHERE id = i)"
                             + " THEN 'no' END FROM " + ids
                             + " ORDER BY i, f.n";
                String all = "SELECT i, CASE WHEN " + not
                             + " > 0 THEN 'no' WHEN " + count
                             + " = (SELECT COUNT(*) FROM g WHERE id = i)"
                             + " THEN 'yes' END FROM " + ids
                             + " ORDER BY i, f.n";
                String expectedAny = query(any);
                String expectedAll = query(all);

                assertTrue(expectedAny.contains("yes"));
                assertTrue(expectedAll.contains("no"));

                results += expectedAny.split(";").length;

                for (String row : new String[]{ "a", "(a, 1)", "(1, a)" }) {

                    // the constant would change the result of the others
                    if (row.length() > 1 && !operator.equals("=")) {
                        continue;
                    }

                    String list = row.replace("a", "x").replace("(", "")
                                     .replace(")", "").replace("1", "n");

                    assertEquals(type[0] + ", " + type[1] + ' ' + row
                                 + operator + " ANY", expectedAny,
                                 query("SELECT i, CASE WHEN " + row + operator
                                       + " ANY (SELECT " + list
                                       + " FROM g WHERE id = i) THEN 'yes'"
                                       + " WHEN NOT " + row + operator
                                       + " ANY (SELECT " + list
                                       + " FROM g WHERE id = i) THEN 'no'"
                                       + " END FROM " + ids
                                       + " ORDER BY i, f.n"));
                    assertEquals(type[0] + ", " + type[1] + ' ' + row
                                 + operator + " ALL", expectedAll,
                                 query("SELECT i, CASE WHEN " + row + operator
                                       + " ALL (SELECT " + list
                                       + " FROM g WHERE id = i) THEN 'yes'"
                                       + " WHEN NOT " + row + operator
                                       + " ALL (SELECT " + list
                                       + " FROM g WHERE id = i) THEN 'no'"
                                       + " END FROM " + ids
                                       + " ORDER BY i, f.n"));
                }
            }

            // a subquery that does not depend on the row
            for (int id = 0; id < values.length * 3; id += 2) {
                for (String operator : operators) {
                    String sub = " (SELECT x FROM g WHERE id = " + id + ")";

                    assertEquals(type[0] + ", " + type[1] + operator,
                                 query("SELECT 1, f.n FROM f WHERE (SELECT"
                                       + " COUNT(CASE WHEN a " + operator
                                       + " x THEN 1 END) FROM g WHERE id = "
                                       + id + ") = (SELECT COUNT(*) FROM g"
                                       + " WHERE id = " + id
                                       + ") ORDER BY f.n"),
                                 query("SELECT 1, f.n FROM f WHERE a "
                                       + operator + " ALL" + sub
                                       + " ORDER BY f.n"));
                }
            }
        }

        assertTrue(String.valueOf(results), results > 5000);
    }

    public void testEmptySubquery() throws SQLException {

        s.execute("CREATE TABLE f(a VARCHAR(5) COLLATE SQL_TEXT_UCC)");
        s.execute("CREATE TABLE g(x VARCHAR(5))");
        s.execute("INSERT INTO f VALUES 'a', NULL");

        for (String operator : new String[]{ "=", "<>", "<", ">=" }) {
            assertEquals("true false; true false; ",
                         query("SELECT (a " + operator
                               + " ALL (SELECT x FROM g)) = TRUE, (a "
                               + operator + " ANY (SELECT x FROM g)) = TRUE"
                               + " FROM f").toLowerCase());
        }
    }
}
