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

import junit.framework.TestCase;

/**
 * NEXT VALUE FOR returns the same value within a row or within a statement
 * without rows, and a new value for the next row or the next statement.
 */
public class NextValueTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws SQLException {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:nextvalue", "SA", "");
        s = c.createStatement();

        s.execute("CREATE SEQUENCE q START WITH 1");
        s.execute("CREATE SEQUENCE q2 START WITH 100");
        s.execute("CREATE TABLE t(id INT, v INT)");
        s.execute("CREATE TABLE u(id INT)");
        s.execute("INSERT INTO u VALUES (1), (2), (3)");
        s.execute("DECLARE a INT;");
        s.execute("DECLARE b INT;");
    }

    protected void tearDown() throws SQLException {
        s.execute("SHUTDOWN");
        c.close();
    }

    /** each statement takes a new value, also after another statement */
    public void testStatements() throws SQLException {

        String[] statements = {
            "SET a = NEXT VALUE FOR q", "CALL NEXT VALUE FOR q",
            "SELECT NEXT VALUE FOR q FROM u WHERE id = 1",
            "VALUES (NEXT VALUE FOR q)", "INSERT INTO t VALUES (NEXT VALUE"
            + " FOR q, 0)", "UPDATE t SET id = NEXT VALUE FOR q",
            "CALL f1()", "CALL f2()", "CALL p1()",
            "SET (a, b) = (NEXT VALUE FOR q, NEXT VALUE FOR q)"
        };

        s.execute("INSERT INTO t VALUES (0, 0)");
        s.execute("CREATE FUNCTION f1() RETURNS INT CONTAINS SQL RETURN NEXT"
                  + " VALUE FOR q");
        s.execute("CREATE FUNCTION f2() RETURNS INT CONTAINS SQL BEGIN ATOMIC"
                  + " DECLARE x INT; SET x = NEXT VALUE FOR q; RETURN x; END");
        s.execute("CREATE PROCEDURE p1() MODIFIES SQL DATA BEGIN ATOMIC"
                  + " INSERT INTO t VALUES (NEXT VALUE FOR q, 1); END");

        int value = 0;

        for (String first : statements) {
            for (String second : statements) {
                s.execute("DELETE FROM t");
                s.execute("INSERT INTO t VALUES (0, 0)");
                s.execute(first);

                int rows = first.startsWith("INSERT")
                           || first.equals("CALL p1()")
                           ? 2
                           : 1;

                s.execute(second);
                s.execute(first);

                // an UPDATE takes a value for each row
                value += first.startsWith("UPDATE")
                         ? second.startsWith("INSERT")
                           || second.equals("CALL p1()")
                           ? 4
                           : 3
                         : second.startsWith("UPDATE")
                           ? 2 + rows
                           : 3;

                assertEquals(first + ", " + second, value, current());
            }
        }
    }

    public void testRows() throws SQLException {

        // each query starts with the value 1
        String[][] tests = {
            { "VALUES (NEXT VALUE FOR q, NEXT VALUE FOR q), (0, 0),"
              + " (NEXT VALUE FOR q, NEXT VALUE FOR q)", "1,1 0,0 2,2" },
            { "SELECT NEXT VALUE FOR q, id, NEXT VALUE FOR q FROM u",
              "1,1,1 2,2,2 3,3,3" },
            { "SELECT NEXT VALUE FOR q, NEXT VALUE FOR q2,"
              + " NEXT VALUE FOR q2 - NEXT VALUE FOR q FROM u",
              "1,100,99 2,101,99 3,102,99" },

            // a subquery is not a part of the row
            { "SELECT NEXT VALUE FOR q, (SELECT MAX(x.id) FROM u AS x"
              + " WHERE x.id < u.id), NEXT VALUE FOR q FROM u",
              "1,null,1 2,1,2 3,2,3" },
            { "SELECT NEXT VALUE FOR q, (SELECT MAX(x.id) FROM u AS x),"
              + " NEXT VALUE FOR q FROM u WHERE id > 1", "1,3,1 2,3,2" },
            { "SELECT NEXT VALUE FOR q, ARRAY(SELECT x.id FROM u AS x WHERE"
              + " x.id >= u.id)[1], NEXT VALUE FOR q FROM u",
              "1,1,1 2,2,2 3,3,3" },
            { "SELECT NEXT VALUE FOR q, (VALUES (u.id * 2)),"
              + " NEXT VALUE FOR q FROM u", "42501" },
            { "SELECT NEXT VALUE FOR q, NEXT VALUE FOR q FROM u WHERE EXISTS"
              + " (SELECT * FROM u AS x WHERE x.id > u.id)", "1,1 2,2" },
            { "CALL NEXT VALUE FOR q * 10 + (SELECT COUNT(*) FROM u) * 100"
              + " + NEXT VALUE FOR q", "311" },

            // the statements of a function are other statements
            { "SELECT NEXT VALUE FOR q, f(), NEXT VALUE FOR q, f() FROM u",
              "1,2,1,3 4,5,4,6 7,8,7,9" },
            { "SELECT f(), f() FROM u WHERE id < 3", "1,2 3,4" },
            { "SELECT * FROM v", "1,1 2,2 3,3" },
            { "CALL f() * 100 + f()", "102" },
            { "SELECT NEXT VALUE FOR q, g(id), NEXT VALUE FOR q FROM u",
              "1,1,1 2,2,2 3,3,3" }
        };

        s.execute("CREATE FUNCTION f() RETURNS INT CONTAINS SQL RETURN NEXT"
                  + " VALUE FOR q");
        s.execute("CREATE FUNCTION g(i INT) RETURNS INT READS SQL DATA RETURN"
                  + " (SELECT COUNT(*) FROM u WHERE id <= i)");
        s.execute("CREATE VIEW v AS SELECT f(), id FROM u");

        for (String[] test : tests) {
            assertRows(test[1], test[0]);

        }

        restart();

        try (PreparedStatement ps = c.prepareStatement(
                "CALL NEXT VALUE FOR q + CAST(? AS INT)")) {
            for (int i = 1; i < 4; i++) {
                ps.setInt(1, 10);
                assertEquals(String.valueOf(10 + i), rows(ps.executeQuery()));
            }
        }
    }

    public void testChanges() throws SQLException {

        // the statement and the rows of the table t
        String[][] tests = {
            { "INSERT INTO t VALUES (NEXT VALUE FOR q, NEXT VALUE FOR q),"
              + " (NEXT VALUE FOR q, NEXT VALUE FOR q)",
              "1,1 2,2 10,10 20,20" },
            { "INSERT INTO t SELECT NEXT VALUE FOR q, NEXT VALUE FOR q"
              + " FROM u", "1,1 2,2 3,3 10,10 20,20" },
            { "INSERT INTO t VALUES (NEXT VALUE FOR q, (SELECT MAX(id) FROM"
              + " u) * 100 + NEXT VALUE FOR q)", "1,301 10,10 20,20" },
            { "UPDATE t SET id = NEXT VALUE FOR q, v = NEXT VALUE FOR q",
              "1,1 2,2" },
            { "UPDATE t SET (id, v) = (NEXT VALUE FOR q, NEXT VALUE FOR q)",
              "1,1 2,2" },
            { "UPDATE t SET id = NEXT VALUE FOR q, v = NEXT VALUE FOR q"
              + " - (SELECT COUNT(*) FROM u WHERE u.id > t.v)", "1,1 2,2" },
            { "MERGE INTO t USING (VALUES (10), (11), (12)) AS x(i)"
              + " ON t.id = x.i WHEN MATCHED THEN UPDATE SET v = NEXT VALUE"
              + " FOR q WHEN NOT MATCHED THEN INSERT VALUES (NEXT VALUE FOR q"
              + " + 100, NEXT VALUE FOR q)", "10,1 20,20 102,2 103,3" },
            { "CALL p()", "1,2 4,3 5,5 6,7 8,6 9,9 10,10 10,11 11,12 20,20" },
            { "INSERT INTO t(id) SELECT id + 10 FROM u WHERE id < 3",
              "10,10 11,1 12,2 20,20", "CREATE TRIGGER r BEFORE INSERT ON t"
              + " REFERENCING NEW ROW AS n FOR EACH ROW SET n.v = NEXT VALUE"
              + " FOR q" },
            { "INSERT INTO w VALUES (30), (31)",
              "2,1 4,3 10,10 20,20", "CREATE TRIGGER r AFTER INSERT ON w"
              + " REFERENCING NEW ROW AS n FOR EACH ROW BEGIN ATOMIC"
              + " DECLARE x INT; DECLARE y INT; SET x = NEXT VALUE FOR q;"
              + " SET y = NEXT VALUE FOR q; INSERT INTO t VALUES (y, x); END" }
        };

        s.execute("CREATE TABLE w(id INT)");
        s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA BEGIN ATOMIC"
                  + " DECLARE x INT; DECLARE y INT;"
                  + " SET x = NEXT VALUE FOR q; SET y = NEXT VALUE FOR q;"
                  + " INSERT INTO t VALUES (x, y);"
                  + " SET y = NEXT VALUE FOR q;"
                  + " INSERT INTO t VALUES (NEXT VALUE FOR q, y);"
                  + " SET (x, y) = (NEXT VALUE FOR q, NEXT VALUE FOR q);"
                  + " INSERT INTO t VALUES (x, y);"
                  + " SET x = NEXT VALUE FOR q;"
                  + " IF NEXT VALUE FOR q = 7 THEN"
                  + "  INSERT INTO t VALUES (CURRENT VALUE FOR q - 1,"
                  + "    CURRENT VALUE FOR q); END IF;"
                  + " INSERT INTO t VALUES (NEXT VALUE FOR q, x);"
                  + " FOR SELECT id FROM u WHERE id < 4 DO"
                  + "  IF id = 1 THEN INSERT INTO t VALUES (NEXT VALUE FOR q,"
                  + "    CURRENT VALUE FOR q); ELSE"
                  + "    SET x = NEXT VALUE FOR q; SET y = x + 1;"
                  + "    INSERT INTO t VALUES (x, y); END IF; END FOR; END");

        for (String[] test : tests) {
            if (test.length > 2) {
                s.execute(test[2]);
            }

            s.execute("DELETE FROM t");
            s.execute("INSERT INTO t(id, v) VALUES (10, 10), (20, 20)");
            s.execute("UPDATE t SET v = id");
            restart();
            s.execute(test[0]);
            assertEquals(test[0], test[1],
                         rows(s.executeQuery("SELECT * FROM t"
                                             + " ORDER BY id, v")));

            if (test.length > 2) {
                s.execute("DROP TRIGGER r");
            }
        }
    }

    private void restart() throws SQLException {
        s.execute("ALTER SEQUENCE q RESTART WITH 1");
        s.execute("ALTER SEQUENCE q2 RESTART WITH 100");
    }

    private int current() throws SQLException {

        try (ResultSet rs = s.executeQuery("SELECT next_value FROM"
                                           + " information_schema.sequences"
                                           + " WHERE sequence_name = 'Q'")) {
            rs.next();

            return rs.getInt(1) - 1;
        }
    }

    private void assertRows(String expected, String sql) throws SQLException {

        restart();

        String result;

        try {
            result = rows(s.executeQuery(sql));
        } catch (SQLException e) {
            result = e.getSQLState();
        }

        assertEquals(sql, expected, result);
    }

    private static String rows(ResultSet rs) throws SQLException {

        StringBuilder sb = new StringBuilder();

        while (rs.next()) {
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                sb.append(i == 1
                          ? " "
                          : ",").append(rs.getString(i));
            }
        }

        rs.close();

        return sb.length() == 0
               ? ""
               : sb.substring(1);
    }
}
