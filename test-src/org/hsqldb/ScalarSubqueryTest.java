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
 * A subquery used as one value must have one column. A subquery with several
 * columns can only be compared as a row or assigned to a list of columns.
 */
public class ScalarSubqueryTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:scalarsubquery", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(a INT, b INT, s VARCHAR(5), p BOOLEAN,"
                  + " d DATE, ar INT ARRAY)");
        s.execute("INSERT INTO t VALUES (1, 2, 'x', TRUE, DATE '2020-01-31',"
                  + " ARRAY[1, 2])");
        s.execute("CREATE TABLE one(id INT)");
        s.execute("INSERT INTO one VALUES (1)");
        s.execute("CREATE FUNCTION f(x INT) RETURNS INT RETURN x");
        s.execute("CREATE PROCEDURE p(IN x INT) READS SQL DATA BEGIN ATOMIC"
                  + " DECLARE y INT; SET y = x; END");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }
        }

        return sb.toString().trim();
    }

    private void checkRefused(String sql) {

        try {
            s.execute(sql);
        } catch (SQLException e) {
            if (e.getSQLState().equals("42564")
                    || e.getSQLState().equals("42565")
                    || e.getSQLState().equals("42568")
                    || e.getSQLState().equals("42546")) {
                return;
            }

            fail(sql + ' ' + e.getSQLState() + ' ' + e);
        }

        fail(sql + " accepted");
    }

    /** the same expression works with one column */
    public void testExpressions() throws SQLException {

        String[][] rows = {

            // expression, columns, value with the first column
            { "(#)", "a", "1" }, { "((#))", "a", "1" }, { "1 + (#)", "a", "2" },
            { "(#) * 2", "a", "2" }, { "-(#)", "a", "-1" },
            { "(#) || 'a'", "s", "xa" }, { "'a' || (#)", "s", "ax" },
            { "CAST((#) AS VARCHAR(5))", "a", "1" },
            { "CONVERT((#), VARCHAR(5))", "a", "1" }, { "ABS((#))", "a", "1" },
            { "UPPER((#))", "s", "X" }, { "SUBSTRING((#) FROM 1)", "s", "x" },
            { "SUBSTRING('abc' FROM (#))", "a", "abc" },
            { "TRIM((#))", "s", "x" }, { "CONCAT('a', (#))", "s", "ax" },
            { "CONCAT_WS(',', 'a', (#))", "s", "a,x" },
            { "COALESCE((#), 5)", "a", "1" }, { "COALESCE(5, (#))", "a", "5" },
            { "IFNULL((#), 5)", "a", "1" }, { "NULLIF((#), 5)", "a", "1" },
            { "NULLIF(5, (#))", "a", "5" }, { "NVL2(1, (#), 6)", "a", "1" },
            { "GREATEST((#), 0)", "a", "1" }, { "LEAST(0, (#))", "a", "0" },
            { "CASE WHEN TRUE THEN (#) ELSE 7 END", "a", "1" },
            { "CASE WHEN FALSE THEN 7 ELSE (#) END", "a", "1" },
            { "CASE WHEN (#) THEN 1 ELSE 2 END", "p", "1" },
            { "CASE (#) WHEN 1 THEN 5 END", "a", "5" },
            { "CASE 1 WHEN (#) THEN 5 END", "a", "5" },
            { "DECODE((#), 1, 5, 6)", "a", "5" },
            { "SUM((#))", "a", "1" }, { "COUNT((#))", "a", "1" },
            { "COUNT(DISTINCT (#))", "a", "1" }, { "MAX((#))", "a", "1" },
            { "ARRAY_AGG((#))", "a", "ARRAY[1]" },
            { "GROUP_CONCAT((#))", "a", "1" },
            { "COUNT(*) FILTER (WHERE (#))", "p", "1" },
            { "ARRAY[(#)]", "a", "ARRAY[1]" }, { "ARRAY[5, 6][(#)]", "a", "5" },
            { "(#)[2]", "ar", "2" }, { "CARDINALITY((#))", "ar", "2" },
            { "(#) DAY", "a", "1" },
            { "DATE '2020-01-01' + (#) DAY", "a", "2020-01-02" },
            { "EXTRACT(YEAR FROM (#))", "d", "2020" },
            { "DATEADD('day', (#), DATE '2020-01-01')", "a", "2020-01-02" },
            { "JSON_ARRAY((#))", "a", "[1]" },
            { "JSON_OBJECT('a': (#))", "a", "{\"a\":1}" },
            { "f((#))", "a", "1" }, { "(#) IS TRUE", "p", "TRUE" },
            { "NOT (#)", "p", "FALSE" }, { "((#) AND TRUE)", "p", "TRUE" },
            { "(FALSE OR (#))", "p", "TRUE" }, { "((#) LIKE 'x')", "s",
                                                 "TRUE" },
            { "('x' LIKE (#))", "s", "TRUE" },
            { "('x' LIKE 'x' ESCAPE (#))", "'!'", "TRUE" },
            { "REGEXP_MATCHES((#), 'x')", "s", "TRUE" },
            { "((#) = 1)", "a", "TRUE" }, { "(1 < (#))", "a", "FALSE" },
            { "((#) IN (SELECT 1 FROM one))", "a", "TRUE" },
            { "((#) BETWEEN 1 AND 2)", "a", "TRUE" },
            { "(1 BETWEEN (#) AND 2)", "a", "TRUE" },
            { "((#) IS NOT DISTINCT FROM 1)", "a", "TRUE" },
            { "(((#), 1) = (1, 1))", "a", "TRUE" },
            { "(((#), 1) IN (SELECT 1, 1 FROM one))", "a", "TRUE" },
            { "(ROW((#), 1) IS NULL)", "a", "FALSE" }
        };

        for (String[] row : rows) {
            String sql = "SELECT " + row[0] + " FROM one";

            assertEquals(row[0], row[2],
                         query(sql.replace("#", "SELECT " + row[1]
                                           + " FROM t")));

            // several columns of the same type, or of another one
            for (String more : new String[] { ", " + row[1], ", s", ", a, b",
                                              ", CAST(NULL AS INT)" }) {
                checkRefused(sql.replace("#", "SELECT " + row[1] + more
                                         + " FROM t"));
            }

            checkRefused(sql.replace("#", "SELECT * FROM t"));
            checkRefused(sql.replace("#", "TABLE t"));
            checkRefused(sql.replace("#", "SELECT " + row[1] + ", b FROM t"
                                     + " WHERE a = id"));
            checkRefused(sql.replace("#", "SELECT " + row[1] + ", b FROM t"
                                     + " UNION SELECT " + row[1]
                                     + ", a FROM t"));
        }
    }

    public void testClauses() throws SQLException {

        String two  = "(SELECT a, b FROM t)";
        String bool = "(SELECT p, p FROM t)";

        String[] refused = {
            "SELECT * FROM t WHERE " + bool,
            "SELECT * FROM t WHERE " + bool + " AND a = 1",
            "SELECT * FROM t JOIN one ON " + bool,
            "SELECT * FROM t LEFT JOIN one ON " + bool,
            "SELECT COUNT(*) FROM t HAVING " + bool,
            "SELECT a FROM t GROUP BY a HAVING " + bool,
            "SELECT * FROM t ORDER BY " + two,
            "SELECT * FROM t ORDER BY a, " + two + " DESC",
            "SELECT a FROM t UNION SELECT " + two + " FROM t",
            "SELECT * FROM UNNEST((SELECT ar, a FROM t))",
            "SELECT * FROM t WHERE a = " + two,
            "SELECT * FROM t WHERE a IN " + two,
            "SELECT * FROM t WHERE a = ANY " + two,
            "INSERT INTO t(a) VALUES (" + two + ")",
            "INSERT INTO t(a, b) VALUES (" + two + ")",
            "INSERT INTO t(a, b) VALUES (" + two + ", 1)",
            "INSERT INTO t(a, b) VALUES (1, 1), (1, " + two + ")",
            "UPDATE t SET a = " + two, "UPDATE t SET a = 1 + " + two,
            "UPDATE t SET (a, b) = (SELECT a, b, a FROM t)",
            "UPDATE t SET a = 9 WHERE " + bool, "DELETE FROM t WHERE " + bool,
            "MERGE INTO t USING one ON " + bool
            + " WHEN MATCHED THEN UPDATE SET a = 9",
            "MERGE INTO t USING one ON a = id WHEN MATCHED AND " + bool
            + " THEN UPDATE SET a = 9",
            "MERGE INTO t USING one ON a = id WHEN MATCHED THEN UPDATE SET a = "
            + two, "MERGE INTO t USING one ON a = 9 WHEN NOT MATCHED THEN"
                   + " INSERT (a, b) VALUES (" + two + ", 1)",
            "CREATE VIEW v AS SELECT a FROM t WHERE " + bool,
            "CREATE VIEW v AS SELECT a + " + two + " AS x FROM t",
            "CREATE TRIGGER tr BEFORE UPDATE ON t REFERENCING NEW AS n FOR EACH"
            + " ROW WHEN (" + bool + ") SET n.a = 5",
            "CREATE TRIGGER tr BEFORE UPDATE ON t REFERENCING NEW AS n FOR EACH"
            + " ROW SET n.a = " + two,
            "CREATE FUNCTION g() RETURNS INT READS SQL DATA RETURN " + two,
            "CREATE PROCEDURE g() READS SQL DATA BEGIN ATOMIC DECLARE x INT;"
            + " SET x = " + two + "; END", "CALL " + two, "CALL 1 + " + two,
            "CALL f(" + two + ")", "CALL p(" + two + ")"
        };

        for (String sql : refused) {
            checkRefused(sql);
        }

        assertEquals("1 2 x TRUE 2020-01-31 ARRAY[1,2]",
                     query("SELECT * FROM t"));
    }

    /** rows can still be compared and assigned */
    public void testRows() throws SQLException {

        String two = "(SELECT a, b FROM t)";

        for (String condition : new String[] {
            two + " = (1, 2)", "(1, 2) = " + two, two + " = " + two,
            '(' + two + ") = ((1, 2))", "ROW(" + two + ") = (1, 2)",
            two + " <> (2, 1)", two + " < (1, 3)", two + " >= (1, 2)",
            two + " IN (SELECT 1, 2 FROM one)", two + " IN ((1, 2), (3, 4))",
            two + " = ANY " + two, two + " IS NOT NULL",
            two + " BETWEEN (1, 1) AND (1, 3)",
            two + " IS NOT DISTINCT FROM (1, 2)",
            "(2, 1) IS DISTINCT FROM " + two, two + " MATCH " + two,
            "EXISTS " + two, "EXISTS (" + two + ')', "UNIQUE " + two,
            "(VALUES (1, 2)) = (1, 2)",
            "(WITH w AS (SELECT a, b FROM t) SELECT * FROM w) = (1, 2)",
            "(SELECT a, b FROM t WHERE a = id) = (id, 2)"
        }) {
            assertEquals(condition, "1",
                         query("SELECT id FROM one WHERE " + condition));
            assertEquals(condition, "TRUE",
                         query("SELECT (" + condition + ") FROM one"));
        }

        assertEquals("5", query("SELECT CASE " + two
                                + " WHEN (1, 2) THEN 5 END FROM one"));
        s.execute("CREATE PROCEDURE sw() MODIFIES SQL DATA BEGIN ATOMIC DECLARE"
                  + " x INT; DECLARE y INT; SET (x, y) = " + two
                  + "; UPDATE t SET a = y, b = x; END");
        s.execute("CALL sw()");
        assertEquals("2 1", query("SELECT a, b FROM t"));
        s.execute("UPDATE t SET (a, b) = (SELECT b, a FROM t)");
        assertEquals("1 2", query("SELECT a, b FROM t"));
        s.execute("UPDATE t SET (b, a) = ((SELECT a, b FROM t)), s = 'y'");
        assertEquals("2 1 y", query("SELECT a, b, s FROM t"));
    }
}
