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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Values that begin with a subquery or with a bracket, in all the places where
 * brackets can also contain a query or a row.
 */
@ForSubject(ParserDQL.class)
public class SubqueryValueTest extends TestCase {

    /** expressions with the value 7 */
    private static final String[] VALUES = {
        "7", "(7)", "((7))", "(3 + 4)", "(3) + 4", "(3 + 4) * 1",
        "((1 + 2) * 2 + 1)", "((1 + 2)) * 2 + 1", "-(-(7))",
        "(SELECT a FROM o)", "((SELECT a FROM o))", "(((SELECT a FROM o)))",
        "(SELECT a FROM o) + 0", "((SELECT a FROM o) + 0)",
        "((SELECT a FROM o)) + 0", "((SELECT a FROM o) - 1) + 1",
        "((SELECT a FROM o) - 1) * 2 - 5", "0 + (SELECT a FROM o)",
        "(SELECT a FROM o) * (SELECT 1 FROM o)",
        "(SELECT (SELECT a FROM o) FROM o) + 0",
        "(SELECT MAX(i) FROM t) * 0 + 7", "(VALUES (7))", "(VALUES (7)) + 0",
        "((VALUES ((SELECT a FROM o) - 1)) + 1)",
        "(WITH w AS (SELECT a FROM o) SELECT a FROM w) + 0", "(TABLE o)",
        "(TABLE o) + 0", "((SELECT a FROM o) UNION (SELECT a FROM o))",
        "((SELECT a FROM o) UNION (SELECT a FROM o)) + 0",
        "((SELECT a FROM o) UNION SELECT 9 FROM o ORDER BY a LIMIT 1) + 0",
        "((SELECT a FROM o) ORDER BY a)", "((SELECT a FROM o) LIMIT 1) + 0",
        "((SELECT a FROM o) EXCEPT (SELECT 1 FROM o)) + 0",
        "((SELECT a FROM o) INTERSECT (SELECT a FROM o))",
        "((SELECT a FROM o) FETCH 1 ROWS ONLY)",
        "((SELECT a FROM o) OFFSET 0 ROWS)",
        "CASE WHEN (SELECT a FROM o) = 7 THEN (SELECT a FROM o) + 0 END",
        "(CASE (SELECT a FROM o) WHEN 7 THEN 7 END)",
        "CAST((SELECT a FROM o) + 0 AS INT)", "ABS((SELECT a FROM o))",
        "(ARRAY(SELECT a FROM o))[1]", "ARRAY(SELECT a FROM o)[1]",
        "(ARRAY(SELECT a FROM o) || ARRAY[1])[1] + 0",
        "(SELECT ')' || a FROM o) IS NULL"
    };

    /** the last one is a boolean value */
    private static final int COUNT = VALUES.length - 1;

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:subqueryvalue", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(i INT, j INT)");
        s.execute("CREATE TABLE o(a INT)");
        s.execute("CREATE TABLE u(a INT, b INT)");
        s.execute("INSERT INTO t VALUES (1, 2), (3, 4)");
        s.execute("INSERT INTO o VALUES (7)");
        s.execute("INSERT INTO u VALUES (5, 6)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String sql) {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(i == 1 ? "" : ",").append(rs.getString(i));
                }

                sb.append(' ');
            }

            return sb.toString().trim();
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private String update(String sql) {

        try {
            return "" + s.executeUpdate(sql);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    public void testQueries() {

        String[][] templates = {
            { "VALUES (@)", "7" }, { "VALUES ((@))", "7" },
            { "VALUES (@, 1)", "7,1" }, { "VALUES (1, @)", "1,7" },
            { "VALUES (@, @)", "7,7" }, { "VALUES ((@, 1))", "7,1" },
            { "VALUES (@), (1)", "7 1" }, { "VALUES (1), (@)", "1 7" },
            { "VALUES (@, 1), (2, @)", "7,1 2,7" },
            { "VALUES ROW(@, 1)", "7,1" },
            { "SELECT * FROM (VALUES (@)) v", "7" },
            { "SELECT * FROM (VALUES (@, 1), (@, @)) v(x, y)", "7,1 7,7" },
            { "SELECT @ FROM o", "7" }, { "SELECT @, 1 FROM o", "7,1" },
            { "SELECT i FROM t WHERE i + 6 IN (@)", "1" },
            { "SELECT i FROM t WHERE i + 6 IN (@, 8)", "1" },
            { "SELECT i FROM t WHERE i + 6 IN (@, @)", "1" },
            { "SELECT i FROM t WHERE i + 6 IN (9, @)", "1 3" },
            { "SELECT i FROM t WHERE i + 6 NOT IN (@, 1)", "3" },
            { "SELECT i FROM t WHERE (i + 6, j) IN ((@, 2))", "1" },
            { "SELECT i FROM t WHERE (i + 6, j) IN ((@, 2), (@, 3))", "1" },
            { "SELECT i FROM t WHERE (j, i + 6) IN ((2, @), (4, @))", "1" },
            { "SELECT i FROM t WHERE (i + 6, j) IN (VALUES (@, 2))", "1" },
            { "SELECT i FROM t WHERE (i + 6, j) = (@, 2)", "1" },
            { "SELECT i FROM t WHERE (@, 2) = (i + 6, j)", "1" },
            { "SELECT i FROM t WHERE i + 6 = @", "1" },
            { "SELECT i FROM t WHERE @ = i + 6", "1" },
            { "SELECT i FROM t WHERE i + 6 BETWEEN @ AND @", "1" },
            { "SELECT EVERY(i < @) FROM t", "TRUE" },
            { "SELECT ANY(i > @) FROM t", "FALSE" },
            { "SELECT MAX(@) FROM o", "7" },
            { "CALL @", "7" },
            { "SELECT COALESCE(@, 1), NULLIF(1, @) FROM o", "7,1" },
            { "VALUES (CARDINALITY(ARRAY[@, @]))", "2" }
        };

        for (int i = 0; i < COUNT; i++) {
            for (String[] template : templates) {
                String sql = template[0].replace("@", VALUES[i]);

                assertEquals(sql, template[1], get(sql));
            }
        }

        assertEquals("FALSE,1", get("VALUES (" + VALUES[COUNT] + ", 1)"));
    }

    public void testChanges() throws SQLException {

        String[][] templates = {
            { "UPDATE t SET i = @", "7,2 7,4" },
            { "UPDATE t SET i = @ WHERE j = 2", "3,4 7,2" },
            { "UPDATE t SET i = @ LIMIT 1", "3,4 7,2" },
            { "UPDATE t SET i = @, j = @", "7,7 7,7" },
            { "UPDATE t SET j = 1, i = @ WHERE i = 1", "3,4 7,1" },
            { "UPDATE t SET (i) = (@)", "7,2 7,4" },
            { "UPDATE t SET (i, j) = (@, 1)", "7,1 7,1" },
            { "UPDATE t SET (i, j) = (1, @)", "1,7 1,7" },
            { "UPDATE t SET (i, j) = (@, @) WHERE i = 1", "3,4 7,7" },
            { "UPDATE t SET (i, j) = ((@, 1))", "7,1 7,1" },
            { "UPDATE t SET (i, j) = ROW(@, 1) LIMIT 1", "3,4 7,1" },
            { "UPDATE t SET (i, j) = (VALUES (@, 1))", "7,1 7,1" },
            { "UPDATE t SET (j) = (@), (i) = (@)", "7,7 7,7" },
            { "INSERT INTO t VALUES (@, 1)", "1,2 3,4 7,1" },
            { "INSERT INTO t VALUES (@, 1), (@, @)", "1,2 3,4 7,1 7,7" },
            { "INSERT INTO t VALUES (1, @)", "1,2 1,7 3,4" },
            { "INSERT INTO t (j, i) VALUES (@, 1)", "1,2 1,7 3,4" },
            { "INSERT INTO t (j) VALUES (@)", "null,7 1,2 3,4" },
            { "INSERT INTO t (j) VALUES @", "null,7 1,2 3,4" },
            { "DELETE FROM t WHERE (i + 6, j) IN ((@, 2), (@, 1))", "3,4" },
            { "MERGE INTO t USING o ON t.i = 1 WHEN MATCHED THEN UPDATE SET i ="
              + " @, j = @", "3,4 7,7" },
            { "MERGE INTO t USING o ON t.i = 1 WHEN MATCHED THEN UPDATE SET (i,"
              + " j) = (@, 1)", "3,4 7,1" },
            { "MERGE INTO t USING o ON t.i = 9 WHEN NOT MATCHED THEN INSERT"
              + " VALUES (@, 1)", "1,2 3,4 7,1" },
            { "MERGE INTO t USING (VALUES (@, 1)) v(x, y) ON t.i = v.y WHEN"
              + " MATCHED THEN UPDATE SET i = x", "3,4 7,2" }
        };

        c.setAutoCommit(false);

        for (int i = 0; i < COUNT; i++) {
            for (String[] template : templates) {
                String sql = template[0].replace("@", VALUES[i]);

                // a value without brackets is accepted, but not an operator
                if (sql.contains("VALUES " + VALUES[i]) && i > 1) {
                    continue;
                }

                try {
                    s.executeUpdate(sql);
                } catch (SQLException e) {
                    throw new SQLException(sql + ' ' + e, e);
                }

                assertEquals(sql, template[1],
                             get("SELECT * FROM t ORDER BY i, j"));
                c.rollback();
            }
        }
    }

    public void testRoutines() throws SQLException {

        for (int i = 0; i < COUNT; i++) {
            for (String body : new String[] {
                "RETURN @",
                "BEGIN ATOMIC DECLARE x INT; SET x = @; RETURN x; END",
                "BEGIN ATOMIC DECLARE x INT; DECLARE y INT; SET (x, y) = (@,"
                + " 1); RETURN x * y; END",
                "BEGIN ATOMIC DECLARE x INT; DECLARE y INT; SET (y, x) = (1,"
                + " @); RETURN x * y; END",
                "BEGIN ATOMIC DECLARE x INT DEFAULT 0; IF @ = 7 THEN SET x ="
                + " @; END IF; RETURN x; END",
                "BEGIN ATOMIC DECLARE x INT DEFAULT 0; WHILE @ > x DO SET x ="
                + " x + 1; END WHILE; RETURN x; END"
            }) {
                String sql = "CREATE FUNCTION f() RETURNS INT READS SQL DATA "
                             + body.replace("@", VALUES[i]);

                try {
                    s.execute(sql);
                } catch (SQLException e) {
                    throw new SQLException(sql + ' ' + e, e);
                }

                assertEquals(sql, "7", get("VALUES f()"));
                s.execute("DROP FUNCTION f");
            }

            String sql = "CREATE TRIGGER r BEFORE UPDATE ON t REFERENCING NEW"
                         + " AS n FOR EACH ROW SET n.i = " + VALUES[i];

            s.execute(sql);
            s.executeUpdate("UPDATE t SET i = 0");
            assertEquals(sql, "7,2 7,4", get("SELECT * FROM t ORDER BY j"));
            s.execute("DROP TRIGGER r");
        }
    }

    /** the subqueries have columns of the updated row and parameters */
    public void testCorrelatedAndParameters() throws SQLException {

        assertEquals("2",
                     update("UPDATE t SET i = (SELECT a + t.j FROM o) * t.i,"
                            + " (j) = ((SELECT a FROM o WHERE a > t.i) + 1)"));
        assertEquals("9,8 33,8", get("SELECT * FROM t ORDER BY i"));

        PreparedStatement p = c.prepareStatement(
            "UPDATE t SET (i, j) = ((SELECT a + CAST(? AS INT) FROM o) + ?, ?)"
            + " WHERE (i, 8) IN (((SELECT a FROM o) + ?, ?), (0, 0)) LIMIT ?");

        int[] values = { 10, 100, 5, 2, 8, 9 };

        for (int i = 0; i < values.length; i++) {
            p.setInt(i + 1, values[i]);
        }

        assertEquals(1, p.executeUpdate());
        assertEquals("33,8 117,5", get("SELECT * FROM t ORDER BY i"));
        p.close();

        // the parameters are counted once
        String[] updates = {
            "UPDATE t SET i = (SELECT a + ? FROM o) WHERE j = ?",
            "UPDATE t SET i = (SELECT a + ? FROM o) + 0 WHERE j = ?",
            "UPDATE t SET i = ((SELECT a FROM o) + ?) WHERE j = ?",
            "UPDATE t SET (i) = ((SELECT a FROM o) + ?) WHERE j = ?",
            "UPDATE t SET (i, j) = ((SELECT a FROM o) + ?, j) WHERE j = ?",
            "UPDATE t SET (i, j) = (SELECT a + ?, t.j FROM o) WHERE j = ?",
            "MERGE INTO t USING o ON TRUE WHEN MATCHED AND i > 7 THEN UPDATE"
            + " SET i = (SELECT a + ? FROM o) WHEN NOT MATCHED AND a = ? THEN"
            + " INSERT VALUES (1, 2)"
        };

        for (int i = 0; i < updates.length; i++) {
            p = c.prepareStatement(updates[i]);

            assertEquals(updates[i], 2,
                         p.getParameterMetaData().getParameterCount());
            p.setInt(1, i);
            p.setInt(2, 8);
            p.executeUpdate();
            p.close();
            assertEquals(updates[i], "" + (i + 7),
                         get("SELECT i FROM t WHERE j = 8"));
        }

        p = c.prepareStatement("SELECT * FROM (VALUES ((SELECT a FROM o) + ?,"
                               + " 1), (CAST(? AS INT), (2))) v(x, y)");

        p.setInt(1, 3);
        p.setInt(2, 4);

        try (ResultSet rs = p.executeQuery()) {
            assertTrue(rs.next());
            assertEquals(10, rs.getInt(1));
            assertTrue(rs.next());
            assertEquals(4, rs.getInt(1));
        }

        p.close();
    }

    /** the forms without brackets that have always been accepted */
    public void testQueriesWithoutBrackets() throws SQLException {

        String[][] rows = {
            { "UPDATE t SET i = SELECT a FROM o", "7,2 7,4" },
            { "UPDATE t SET i = SELECT a FROM o WHERE a = 7", "7,2 7,4" },
            { "UPDATE t SET (i, j) = SELECT a, b FROM u", "5,6 5,6" },
            { "UPDATE t SET i = (SELECT a FROM o) UNION (SELECT 7 FROM o)",
              "7,2 7,4" },
            { "UPDATE t SET i = (SELECT i FROM t) ORDER BY i DESC LIMIT 1",
              "3,2 3,4" },
            { "UPDATE t SET (i, j) = (SELECT a, b FROM u) EXCEPT (SELECT 1, 1"
              + " FROM o)", "5,6 5,6" },
            { "UPDATE t SET (i, j) = (SELECT a, b FROM u)", "5,6 5,6" },
            { "UPDATE t SET (i, j) = ((SELECT a, b FROM u)) WHERE i = 1",
              "3,4 5,6" },
            { "UPDATE t SET (i, j) = (WITH w AS (SELECT a, b FROM u) SELECT a,"
              + " b FROM w)", "5,6 5,6" },
            { "UPDATE t SET (i, j) = (TABLE u)", "5,6 5,6" }
        };

        c.setAutoCommit(false);

        for (String[] row : rows) {
            s.executeUpdate(row[0]);
            assertEquals(row[0], row[1], get("SELECT * FROM t ORDER BY i, j"));
            c.rollback();
        }

        assertEquals("1,2", get("VALUES 1, 2"));
        assertEquals("1 7",
                     get("SELECT 1 FROM o UNION SELECT a FROM o ORDER BY 1"));
        assertEquals("1 3",
                     get("SELECT i FROM t WHERE i IN ((SELECT 1 FROM o) UNION"
                         + " (SELECT 3 FROM o)) ORDER BY i"));
        assertEquals("1",
                     get("SELECT i FROM t WHERE i IN ((SELECT i FROM t) ORDER"
                         + " BY i LIMIT 1)"));
        assertEquals("1 3",
                     get("SELECT i FROM t WHERE i = ANY ((SELECT 1 FROM o)"
                         + " UNION (SELECT 3 FROM o)) ORDER BY i"));
    }

    public void testRefused() {

        String[][] rows = {
            { "UPDATE t SET (i, j) = ((SELECT a FROM o))", "42546" },
            { "UPDATE t SET (i, j) = (SELECT a FROM o)", "42546" },
            { "UPDATE t SET (i, j) = ((SELECT a FROM o) + 1)", "42546" },
            { "UPDATE t SET (i, j) = ((SELECT a FROM o), 1, 2)", "42546" },
            { "UPDATE t SET (i, j) = ((SELECT a, b FROM u), 1)", "42561" },
            { "UPDATE t SET i = (SELECT a, b FROM u)", "42546" },
            { "UPDATE t SET i = (TABLE u)", "42546" },
            { "UPDATE t SET i = (SELECT a, b FROM u) + 1", "42564" },
            { "UPDATE t SET i = (SELECT a FROM o) 1", "42581" },
            { "UPDATE t SET i = (SELECT a FROM o", "42590" },
            { "UPDATE t SET i = ((SELECT a FROM o)", "42590" },
            { "UPDATE t SET i = (SELECT a FROM o))", "42581" },
            { "UPDATE t SET i = (SELECT a FROM o), 1", "42581" },
            { "UPDATE t SET i = (SELECT i FROM t)", "21000" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1], update(row[0]));
        }

        rows = new String[][] {
            { "VALUES ((1, 2), (3, 4))", "42565" },
            { "VALUES ((SELECT a FROM o), 1), (2)", "42564" },
            { "VALUES ((SELECT a, b FROM u), 1)", "42564" },
            { "VALUES ((SELECT a FROM o), 1", "42590" },
            { "VALUES ((SELECT a FROM o) 1)", "42581" },
            { "SELECT i FROM t WHERE i IN ((SELECT a, b FROM u), 1)", "42564" },
            { "SELECT i FROM t WHERE (i, j) IN ((SELECT a FROM o), 1)",
              "42564" },
            { "SELECT i FROM t WHERE i IN ((SELECT a FROM o) 1)", "42581" },
            { "SELECT i FROM t WHERE i IN ((SELECT a FROM o), )", "42581" }
        };

        for (String[] row : rows) {
            assertTrue(row[0] + get(row[0]), get(row[0]).startsWith("425"));
        }

        assertEquals("1,2 3,4", get("SELECT * FROM t ORDER BY i"));
    }
}
