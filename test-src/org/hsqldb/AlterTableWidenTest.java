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
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;

import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Views, routines and triggers of a table after a type of its column has been
 * extended. They must be the same as those of a table that was created with
 * the longer type.
 */
@ForSubject(TableWorks.class)
public class AlterTableWidenTest extends TestCase {

    /** the types, and a value that is too long for the first one */
    private static final String[][] types = {
        { "VARCHAR(5)", "VARCHAR(50)", "'0123456789'" },
        { "VARCHAR(5)", "VARCHAR(20)", "'0123456789'", "VARCHAR(50)" },
        { "DECIMAL(5,2)", "DECIMAL(12,2)", "1234567890.12" },
        { "NUMERIC(3)", "NUMERIC(15)", "123456789012345" },
        { "VARBINARY(2)", "VARBINARY(10)", "X'0123456789'" },
        { "BIT VARYING(2)", "BIT VARYING(10)", "B'1010101'" },
        { "TIMESTAMP(0)", "TIMESTAMP(6)",
          "TIMESTAMP '2020-01-01 10:11:12.123456'" },
        { "TIME(0)", "TIME(3)", "TIME '10:11:12.123'" },
        { "INTERVAL DAY(2) TO SECOND(0)", "INTERVAL DAY(5) TO SECOND(3)",
          "INTERVAL '12345 10:11:12.123' DAY TO SECOND" },
        { "VARCHAR(5) ARRAY[2]", "VARCHAR(5) ARRAY[4]",
          "ARRAY['a', 'b', 'c']" },
        { "VARCHAR(2) ARRAY[2]", "VARCHAR(20) ARRAY[2]", "ARRAY['long']" },
        { "INT", "BIGINT", "12345678901" }, { "CHAR(2)", "CHAR(10)", "'abcd'" },
        { "VARCHAR(5)", "CLOB", "'0123456789'" },
        { "DECIMAL(5,2)", "DECIMAL(9,4)", "12345.1234" }
    };

    /** the names are not in the order in which they depend on each other */
    private static final String[] objects = {
        "CREATE VIEW v3 AS SELECT id, x FROM t",
        "CREATE VIEW v2(a, b) AS SELECT * FROM v3",
        "CREATE VIEW v1 AS SELECT b, a FROM v2 WHERE a > 0",
        "CREATE VIEW v5 AS SELECT x FROM t UNION SELECT b FROM v2",
        "CREATE VIEW v4 AS SELECT MAX(x) AS m, COUNT(DISTINCT x) AS n FROM t",
        "CREATE VIEW v6 AS SELECT COALESCE(b, m) AS c FROM v1, v4",
        "CREATE VIEW v7 AS WITH q(z) AS (SELECT x FROM t) SELECT z FROM q",
        "CREATE VIEW v8 AS SELECT v.id, CASE WHEN w.id = 1 THEN w.x END AS y"
        + " FROM t v LEFT JOIN t w ON v.id = w.id",
        "CREATE FUNCTION f2(p INT) RETURNS %s READS SQL DATA"
        + " RETURN (SELECT x FROM t WHERE id = p)",
        "CREATE FUNCTION f1(p INT) RETURNS TABLE(r %s) READS SQL DATA"
        + " RETURN TABLE(SELECT b FROM v1)",
        "CREATE VIEW v9 AS SELECT id, f2(id) AS g FROM t",
        "CREATE TABLE log(a INT, x %s)",
        "CREATE PROCEDURE p1(IN p INT) MODIFIES SQL DATA BEGIN ATOMIC"
        + " DECLARE v %s; SET v = (SELECT b FROM v2 WHERE a = p);"
        + " INSERT INTO log VALUES (3, v); END",
        "CREATE TRIGGER t1 AFTER INSERT ON t REFERENCING NEW AS n FOR EACH ROW"
        + " INSERT INTO log VALUES (1, n.x)",
        "CREATE TRIGGER t2 INSTEAD OF INSERT ON v2 REFERENCING NEW AS n"
        + " FOR EACH ROW INSERT INTO log VALUES (2, n.b)"
    };

    private static final String[] statements = {
        "INSERT INTO t(id, x) VALUES (1, %s)", "INSERT INTO v2 VALUES (2, %s)",
        "INSERT INTO v3 VALUES (3, %s)", "CALL p1(1)",
        "UPDATE v3 SET x = %s WHERE id = 1", "SELECT * FROM log",
        "SELECT * FROM v1", "SELECT * FROM v2", "SELECT * FROM v3",
        "SELECT * FROM v4", "SELECT * FROM v5", "SELECT * FROM v6",
        "SELECT * FROM v7", "SELECT * FROM v8", "SELECT * FROM v9",
        "SELECT b, COUNT(*) FROM v1 GROUP BY b", "SELECT * FROM TABLE(f1(1))",
        "SELECT * FROM v2 JOIN t ON b = x ORDER BY a, id",
        "SELECT a FROM v2 WHERE b = %s ORDER BY a",
        "CREATE TABLE c1 AS (SELECT * FROM v1) WITH DATA",
        "CREATE TABLE c2 AS (SELECT * FROM v6) WITH DATA",
        "CREATE TABLE c3 AS (SELECT * FROM v8) WITH DATA",
        "SELECT * FROM c1", "SELECT * FROM c2", "SELECT * FROM c3",
        "SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH,"
        + " NUMERIC_PRECISION, NUMERIC_SCALE, DATETIME_PRECISION,"
        + " INTERVAL_PRECISION, MAXIMUM_CARDINALITY"
        + " FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC'"
        + " ORDER BY 1, 2"
    };

    private static List<String> results(
            String[] type,
            boolean widen,
            List<String> alter)
            throws SQLException {

        List<String> results = new ArrayList<>();
        String       last    = type[type.length > 3
                                    ? 3
                                    : 1];

        try (Connection c = DriverManager.getConnection("jdbc:hsqldb:mem:widen",
                "SA", "");
                Statement s = c.createStatement()) {
            try {
                s.execute("CREATE TABLE t(id INT PRIMARY KEY, x "
                          + (widen
                             ? type[0]
                             : last) + ")");

                // some of them are not possible with each type
                for (String sql : objects) {
                    results.add(sql + " => "
                                + result(s, String.format(sql, last)));
                }

                for (int i = 1; widen && i < type.length; i++) {
                    if (i == 2) {
                        continue;
                    }

                    try {
                        s.execute("ALTER TABLE t ALTER COLUMN x SET DATA TYPE "
                                  + type[i]);
                    } catch (SQLException e) {
                        alter.add(e.getSQLState());
                    }
                }

                for (String sql : statements) {
                    results.add(sql + " => "
                                + result(s, String.format(sql, type[2])));
                }
            } finally {
                s.execute("SHUTDOWN");
            }
        }

        return results;
    }

    private static String result(Statement s, String sql) {

        StringBuilder sb = new StringBuilder();

        try {
            if (!s.execute(sql)) {
                return "" + s.getUpdateCount();
            }

            try (ResultSet rs = s.getResultSet()) {
                ResultSetMetaData md = rs.getMetaData();

                for (int i = 1; i <= md.getColumnCount(); i++) {
                    sb.append(md.getColumnTypeName(i)).append(' ')
                      .append(md.getPrecision(i)).append(' ')
                      .append(md.getScale(i)).append(' ');
                }

                while (rs.next()) {
                    sb.append('(');

                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        sb.append(rs.getString(i)).append(',');
                    }

                    sb.append(')');
                }
            }
        } catch (SQLException e) {
            sb.append(e.getSQLState()).append(' ').append(e.getMessage());
        }

        return sb.toString();
    }

    public void testObjects() throws Exception {

        int widened = 0;

        for (String[] type : types) {
            List<String> alter    = new ArrayList<>();
            List<String> expected = results(type, false, alter);
            List<String> results  = results(type, true, alter);

            // a change that converts the values is refused
            if (!alter.isEmpty()) {
                assertEquals(type[0] + ' ' + type[1], "[42502]",
                             alter.toString());
                continue;
            }

            widened++;

            for (int i = 0; i < expected.size(); i++) {
                assertFalse(expected.get(i), expected.get(i).contains(" 22"));
                assertEquals(type[0] + ' ' + type[1], expected.get(i),
                             results.get(i));
            }
        }

        assertTrue(widened + " types", widened >= 7);
    }
}
