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
 * The index of an array element that is changed can be any expression: an
 * index with a subquery was NULL, and a column of a view was not found.
 */
public class ArrayElementUpdateTest extends TestCase {

    // the index, and its value in the two rows
    private static final Object[][] indexes = {
        { "2", 2, 2 }, { "a", 2, 3 }, { "id + 1", 2, 3 },
        { "CASE WHEN a = 2 THEN 1 ELSE 3 END", 1, 3 },
        { "(SELECT MAX(i) FROM o)", 3, 3 },
        { "(SELECT MIN(i) FROM o) + 1", 2, 2 },
        { "(SELECT i FROM o WHERE i = a)", 2, 3 },
        { "(SELECT COUNT(*) FROM o WHERE i <= id)", 1, 2 },
        { "r[1] - 9", 1, 2 }, { "?", 3, 3 }
    };
    private static final String[] statements = {
        "UPDATE t SET r[#] = a * 100", "UPDATE v SET r[#] = a * 100",
        "UPDATE w SET r[#] = a * 100",
        "UPDATE t x SET x.r[#] = x.a * 100 WHERE x.id IN (SELECT i FROM o)",
        "MERGE INTO t USING o ON id = i"
        + " WHEN MATCHED THEN UPDATE SET r[#] = a * 100",
        "MERGE INTO v USING o ON id = i"
        + " WHEN MATCHED THEN UPDATE SET r[#] = a * 100",
        "MERGE INTO w USING (SELECT i AS j FROM o) ON id = j"
        + " WHEN MATCHED THEN UPDATE SET r[#] = a * 100"
        + " WHEN NOT MATCHED THEN INSERT (id, a) VALUES (j, 0)"
    };

    private static void create(Statement s) throws SQLException {

        s.execute("CREATE TABLE t(id INT PRIMARY KEY, a INT, r INT ARRAY)");
        s.execute("CREATE TABLE o(i INT PRIMARY KEY)");
        s.execute("INSERT INTO t VALUES (1, 2, ARRAY[10, 11, 12]),"
                  + " (2, 3, ARRAY[11, 21, 22])");
        s.execute("INSERT INTO o VALUES 1, 2, 3");
        s.execute("CREATE VIEW v AS SELECT r, a, id FROM t WHERE id > 0");
        s.execute("CREATE VIEW w AS SELECT a, r, id FROM v");
    }

    private static String rows(Statement s) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(
                "SELECT id, r[1], r[2], r[3] FROM t WHERE id < 3"
                + " ORDER BY id")) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(':')
                  .append(rs.getString(2)).append(' ')
                  .append(rs.getString(3)).append(' ')
                  .append(rs.getString(4)).append(' ');
            }
        }

        return sb.toString();
    }

    private static String expected(Object[] index) {

        int[][] rows = { { 10, 11, 12 }, { 11, 21, 22 } };

        rows[0][(Integer) index[1] - 1] = 200;
        rows[1][(Integer) index[2] - 1] = 300;

        return "1:" + rows[0][0] + ' ' + rows[0][1] + ' ' + rows[0][2] + " 2:"
               + rows[1][0] + ' ' + rows[1][1] + ' ' + rows[1][2] + ' ';
    }

    public void testStatements() throws Exception {

        for (String model : new String[]{ "LOCKS", "MVLOCKS", "MVCC" }) {
            try (Connection c = DriverManager.getConnection(
                    "jdbc:hsqldb:mem:" + getName(), "SA", "");
                    Statement s = c.createStatement()) {
                create(s);
                s.execute("SET DATABASE TRANSACTION CONTROL " + model);
                c.setAutoCommit(false);

                for (String statement : statements) {
                    for (Object[] index : indexes) {
                        String sql = statement.replace("#",
                                                       (String) index[0]);

                        try (PreparedStatement ps = c.prepareStatement(sql)) {
                            if (sql.contains("?")) {
                                ps.setInt(1, (Integer) index[1]);
                            }

                            assertEquals(sql, sql.contains("NOT MATCHED")
                                              ? 3
                                              : 2, ps.executeUpdate());
                            assertEquals(sql, expected(index), rows(s));
                        } catch (SQLException e) {
                            throw new SQLException(sql, e);
                        }

                        c.rollback();
                    }
                }

                s.execute("SHUTDOWN");
            }
        }
    }

    /** the statements of a procedure are stored in the same way */
    public void testProcedures() throws Exception {

        try (Connection c = DriverManager.getConnection(
                "jdbc:hsqldb:mem:" + getName(), "SA", "");
                Statement s = c.createStatement()) {
            create(s);
            c.setAutoCommit(false);

            for (String statement : statements) {
                for (Object[] index : indexes) {
                    String sql = statement.replace(
                        "#",
                        ((String) index[0]).replace("?", "z"));

                    s.execute("CREATE PROCEDURE p(z INT) MODIFIES SQL DATA"
                              + " BEGIN ATOMIC " + sql + "; END");
                    s.execute("CALL p(" + index[1] + ")");
                    assertEquals(sql, expected(index), rows(s));
                    c.rollback();
                    s.execute("DROP PROCEDURE p");
                }
            }

            s.execute("SHUTDOWN");
        }
    }

    public void testSeveralElements() throws Exception {

        try (Connection c = DriverManager.getConnection(
                "jdbc:hsqldb:mem:" + getName(), "SA", "");
                Statement s = c.createStatement()) {
            create(s);
            s.execute("UPDATE w SET r[id] = 1, r[(SELECT MAX(i) FROM o)] = 3,"
                      + " a = r[1]");
            assertEquals("1:1 11 3 2:11 1 3 ", rows(s));

            try (ResultSet rs = s.executeQuery(
                    "SELECT SUM(a) FROM t")) {
                rs.next();
                assertEquals(21, rs.getInt(1));
            }

            for (String index : new String[]{ "(SELECT i FROM o WHERE i > 5)",
                                              "0", "NULLIF(id, id)" }) {
                try {
                    s.execute("UPDATE v SET r[" + index + "] = 1");
                    fail(index);
                } catch (SQLException e) {
                    assertEquals(index, "2202E", e.getSQLState());
                }
            }

            assertEquals("1:1 11 3 2:11 1 3 ", rows(s));
            s.execute("SHUTDOWN");
        }
    }

    /** the element of a variable */
    public void testVariables() throws Exception {

        try (Connection c = DriverManager.getConnection(
                "jdbc:hsqldb:mem:" + getName(), "SA", "");
                Statement s = c.createStatement()) {
            create(s);
            s.execute(
                "CREATE PROCEDURE p(k INT) MODIFIES SQL DATA BEGIN ATOMIC"
                + " DECLARE x INT ARRAY;"
                + " SET x = (SELECT r FROM t WHERE id = 1);"
                + " SET x[(SELECT MAX(i) FROM o)] = 7;"
                + " SET x[k] = (SELECT MIN(i) FROM o);"
                + " UPDATE t SET r = x WHERE id = 2; END");
            s.execute("CALL p(1)");
            assertEquals("1:10 11 12 2:1 11 7 ", rows(s));
            s.execute("DELETE FROM o WHERE i <> 2");
            s.execute("CALL p(3)");
            assertEquals("1:10 11 12 2:10 7 2 ", rows(s));
            s.execute("SHUTDOWN");
        }
    }
}
