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

import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import org.hsqldb.server.Server;

import junit.framework.TestCase;

/**
 * The columns of a UNION, EXCEPT and INTERSECT are calculated with their own
 * types, then converted to the common type.
 */
public class UnionTypeTest extends TestCase {

    private static final String[][] expressions = {

        // the same value with another type is in the same row
        {
            "id", "id + 1", "id / 2", "-id", "MOD(id, 5)", "ABS(-id)",
            "CAST(id AS SMALLINT)", "CAST(d AS INT)", "id * 2147483647",
            "CASE WHEN id = 7 THEN 1 ELSE 2 END", "COALESCE(id, 2)",
            "NULLIF(id, 0)", "GREATEST(id, 3)", "(SELECT MAX(id) FROM t)",
            "CHAR_LENGTH(v)", "ARRAY[id][1]", "ROWNUM()",
            "CAST(NULL AS INT)", "NULL", "5000000000", "2.5", "d", "d * 2",
            "id / 2.5", "CAST(d AS DECIMAL(3,1))", "ROUND(d, 1)", "id * d",
            "2.5E0", "e", "e / 3", "CAST(d AS DOUBLE)", "SQRT(id)",
            "MAX(id)", "MIN(d)", "SUM(id)", "AVG(id)", "COUNT(*)", "COUNT(id)",
            "MAX(e)", "SUM(d) / 2", "MAX(id) / 2", "COUNT(*) + 1"
        }, {
            "v", "UPPER(v)", "CAST(v AS VARCHAR(2))", "CAST(v AS CHAR(2))",
            "CAST(v AS CHAR(8))", "SUBSTRING(v FROM 2)", "v || 'x'",
            "CAST(id AS VARCHAR(5))", "TO_CHAR(dt, 'YYYY')", "'abcdefghi'",
            "CONCAT(v, id)", "(SELECT MAX(v) FROM t)", "MAX(v)",
            "GROUP_CONCAT(v)", "CASE WHEN id = 7 THEN v ELSE 'x' END", "NULL",
            "c", "CAST(v AS CLOB)", "c || 'x'", "COALESCE(c, v)", "UPPER(c)"
        }, {
            "b", "CAST(b AS VARBINARY(1))", "b || b", "X'010203'", "NULL",
            "CAST(b AS BINARY(4))", "MAX(b)", "l", "CAST(b AS BLOB)"
        }, {
            "dt", "ts", "tz", "dt + 1 DAY", "CAST(ts AS DATE)",
            "CAST(ts AS TIMESTAMP(0))", "TO_DATE('2020-02-29', 'YYYY-MM-DD')",
            "TIMESTAMP '2020-07-01 10:00:00.5'", "MAX(ts)", "MIN(tz)", "NULL",
            "CASE WHEN id = 7 THEN ts END", "(SELECT MAX(tz) FROM t)",
            "TIMESTAMP '2020-01-01 10:00:00+5:00'", "ts + 1.5 SECOND"
        }, {
            "tm", "CAST(ts AS TIME)", "TIME '10:00:00+5:00'", "MAX(tm)",
            "CAST(tm AS TIME(0))", "tm + 1 HOUR"
        }, {
            "id DAY", "INTERVAL '1 10' DAY TO HOUR", "(ts - ts) DAY TO SECOND",
            "MAX(id) HOUR", "INTERVAL '90' MINUTE", "NULL"
        }, { "id > 5", "TRUE", "v LIKE 'x%'", "EVERY(id > 1)", "NULL" }, {
            "ARRAY[id]", "ARRAY[2.5]", "ARRAY_AGG(id)", "ARRAY[id / 2]",
            "ARRAY[CAST(d AS INT)]", "ARRAY[e]"
        }, { "u", "CAST(X'00000000000000000000000000000001' AS UUID)",
             "MAX(u)", "NULL" }
    };

    private Server     server;
    private Connection c;
    private Connection remote;
    private Statement  s;

    protected void setUp() throws Exception {

        server = new Server();

        server.setLogWriter(null);
        server.setErrWriter(null);
        server.setSilent(true);
        server.setDatabaseName(0, "uniontype");
        server.setDatabasePath(0, "mem:uniontype");

        for (int port = 9130; ; port++) {
            server.setPort(port);

            try {
                server.start();
                server.checkRunning(true);

                break;
            } catch (RuntimeException e) {
                if (port == 9140) {
                    throw e;
                }
            }
        }

        c = DriverManager.getConnection("jdbc:hsqldb:mem:uniontype", "SA", "");
        s = c.createStatement();

        connect();
        s.execute("SET TIME ZONE INTERVAL '3:00' HOUR TO MINUTE");
        s.execute("CREATE TABLE t(id INT, v VARCHAR(6), d DECIMAL(5,3), e"
                  + " DOUBLE, c CLOB, b VARBINARY(5), l BLOB, dt DATE, ts"
                  + " TIMESTAMP, tz TIMESTAMP WITH TIME ZONE, tm TIME, u"
                  + " UUID)");
        s.execute("INSERT INTO t VALUES (7, 'xyzabc', 1.567, 0.1, 'clob',"
                  + " X'0A0B', X'0C', '2020-01-31', '2020-03-01 10:20:30.25',"
                  + " '2020-03-01 10:20:30+5:00', '10:20:30.0',"
                  + " CAST(X'000000000000000000000000000000FF' AS UUID))");
    }

    private void connect() throws SQLException {

        if (remote != null) {
            remote.close();
        }

        remote = DriverManager.getConnection("jdbc:hsqldb:hsql://localhost:"
                                             + server.getPort() + "/uniontype",
                                             "SA", "");

        try (Statement st = remote.createStatement()) {
            st.execute("SET TIME ZONE INTERVAL '3:00' HOUR TO MINUTE");
        }
    }

    protected void tearDown() throws Exception {

        remote.close();
        s.execute("SHUTDOWN");
        server.stop();
    }

    private static String toString(ResultSet rs, int i) throws SQLException {

        Object o = rs.getObject(i);

        if (o == null) {
            return "null";
        }

        // the class is that of the type of the column
        Class<?> type;

        try {
            type = Class.forName(rs.getMetaData().getColumnClassName(i));
        } catch (ClassNotFoundException e) {
            throw new SQLException(e);
        }

        if (!type.isInstance(o)) {
            return type + " is " + o.getClass() + ' ' + o;
        }

        if (o instanceof Clob) {
            Clob clob = (Clob) o;

            o = clob.getSubString(1, (int) clob.length());
        } else if (o instanceof Blob) {
            Blob blob = (Blob) o;

            o = Arrays.toString(blob.getBytes(1, (int) blob.length()));
        } else if (o instanceof byte[]) {
            o = Arrays.toString((byte[]) o);
        }

        return type.getSimpleName() + ' ' + o;
    }

    private static String query(Connection c, String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(toString(rs, i)).append('|');
                }
            }
        }

        return sb.toString();
    }

    private String getType(String sql) throws SQLException {

        try (ResultSet rs = s.executeQuery(sql)) {
            ResultSetMetaData md   = rs.getMetaData();
            String            type = md.getColumnTypeName(1);
            int               size = md.getPrecision(1);

            switch (type) {

                case "DECIMAL" :
                    return type + '(' + size + ',' + md.getScale(1) + ')';

                case "CHARACTER" :
                case "VARCHAR" :
                case "BINARY" :
                case "VARBINARY" :
                    return type + '(' + size + ')';

                case "TIME" :
                case "TIMESTAMP" :
                case "TIME WITH TIME ZONE" :
                case "TIMESTAMP WITH TIME ZONE" :
                    int    end  = type.indexOf(' ');
                    String zone = end == -1
                                  ? ""
                                  : type.substring(end);

                    return (end == -1
                            ? type
                            : type.substring(0, end)) + '(' + md.getScale(1)
                                                      + ')' + zone;

                case "DECIMAL ARRAY" :
                    return "DECIMAL(10,1) ARRAY";

                default :
                    return type;
            }
        }
    }

    /** each column has the value of the separate query with the common type */
    public void testAllPairs() throws SQLException {

        int count = 0;

        for (String[] group : expressions) {
            for (String left : group) {
                for (String right : group) {
                    String first  = "SELECT " + left + " AS x FROM t";
                    String second = "SELECT " + right + " AS x FROM t";
                    String sql    = first + " UNION ALL " + second;
                    String type;

                    if (left.equals("NULL") && right.equals("NULL")) {
                        continue;
                    }

                    type = getType(sql);

                    String expected = "";

                    for (String part : new String[] { first, second }) {
                        expected += part.contains(" NULL ")
                                    ? "null|"
                                    : query(c, "SELECT CAST(x AS " + type
                                               + ") FROM (" + part + ')');
                    }

                    assertEquals(sql + ' ' + type, expected, query(c, sql));

                    try {
                        assertEquals(sql, expected, query(remote, sql));
                    } catch (SQLException e) {
                        fail(sql + ' ' + e);
                    }

                    count++;
                }
            }
        }

        assertTrue(count > 2000);
    }

    /** the operations that compare the rows find the same value */
    public void testSetOperations() throws SQLException {

        String[][] rows = {
            { "id", "7.0" }, { "id", "7E0" }, { "MAX(id)", "7.0" },
            { "id / 2", "3.0" }, { "COUNT(*)", "1.0" }, { "COUNT(*)", "1E0" },
            { "CAST(d AS DECIMAL(3,1))", "1.600" },
            { "CAST(v AS VARCHAR(2))", "CAST('xy' AS VARCHAR(10))" },
            { "UPPER(v)", "CAST('XYZABC' AS CHAR(6))" },
            { "SUM(d)", "1.567E0" }, { "MOD(id, 5)", "2.00" },
            { "ts", "CAST(ts AS TIMESTAMP WITH TIME ZONE)" },
            { "TIMESTAMP '2020-03-01 08:20:30'", "tz" },
            { "CAST(ts AS DATE)", "TIMESTAMP '2020-03-01 00:00:00'" },
            { "id DAY", "INTERVAL '7 00' DAY TO HOUR" },
            { "ARRAY[id]", "ARRAY[7.0]" }
        };

        for (String[] row : rows) {
            for (int i = 0; i < 2; i++) {
                String left  = "SELECT " + row[i] + " FROM t";
                String right = " SELECT " + row[1 - i] + " FROM t";
                String sql   = left + " # " + right;

                assertEquals(sql, 1, getCount(left + " UNION" + right));
                assertEquals(sql, 2, getCount(left + " UNION ALL" + right));
                assertEquals(sql, 1, getCount(left + " INTERSECT" + right));
                assertEquals(sql, 1, getCount(left + " INTERSECT ALL" + right));
                assertEquals(sql, 0, getCount(left + " EXCEPT" + right));
                assertEquals(sql, 0, getCount(left + " EXCEPT ALL" + right));
            }
        }

        assertEquals(2, getCount("SELECT id / 2 FROM t UNION SELECT 3.5 FROM"
                                 + " t"));
        assertEquals(0, getCount("SELECT id / 2 FROM t INTERSECT SELECT 3.5"
                                 + " FROM t"));
        assertEquals(1, getCount("SELECT CAST(v AS VARCHAR(2)) FROM t EXCEPT"
                                 + " SELECT v FROM t"));
    }

    private int getCount(String sql) throws SQLException {

        try (ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM (" + sql
                                           + ')')) {
            rs.next();

            return rs.getInt(1);
        }
    }

    /** the other clauses of the queries use the value before the conversion */
    public void testClauses() throws SQLException {

        s.execute("CREATE TABLE q(id INT, v VARCHAR(5))");
        s.execute("INSERT INTO q VALUES (1, 'a'), (2, 'abc'), (3, 'abd'),"
                  + " (7, 'x')");

        String[][] rows = {
            { "SELECT id / 2 FROM q UNION ALL SELECT 2.5 FROM t",
              "0.0 1.0 1.0 3.0 2.5" },
            { "SELECT DISTINCT id / 2 FROM q UNION ALL SELECT 2.5 FROM t",
              "0.0 1.0 3.0 2.5" },
            { "SELECT id / 2 FROM q UNION SELECT 1.0 FROM t ORDER BY 1 DESC",
              "3.0 1.0 0.0" },
            { "SELECT id / 2 AS x FROM q UNION ALL SELECT 2.5 FROM t ORDER BY x"
              + " DESC FETCH 2 ROWS ONLY", "3.0 2.5" },
            { "(SELECT id / 2 FROM q ORDER BY id / 2 DESC FETCH 2 ROWS ONLY)"
              + " UNION ALL SELECT 2.5 FROM t", "3.0 1.0 2.5" },
            { "(SELECT DISTINCT id / 2 AS x FROM q ORDER BY x DESC FETCH 2 ROWS"
              + " ONLY) UNION ALL SELECT 2.5 FROM t", "3.0 1.0 2.5" },
            { "SELECT id / 2 FROM q GROUP BY id / 2 UNION ALL SELECT 2.5 FROM"
              + " t", "0.0 1.0 3.0 2.5" },
            { "SELECT COUNT(*) FROM q GROUP BY id / 2 HAVING id / 2 = 1 UNION"
              + " ALL SELECT 2.5 FROM t", "2.0 2.5" },
            { "SELECT COUNT(*) FROM q GROUP BY ROLLUP(id / 2) UNION ALL SELECT"
              + " 2.5 FROM t", "4.0 1.0 2.0 1.0 2.5" },
            { "SELECT id / 2 FROM q WHERE id / 2 = 1 UNION ALL SELECT 2.5 FROM"
              + " t", "1.0 1.0 2.5" },
            { "SELECT x FROM (SELECT id / 2 FROM q UNION ALL SELECT 2.5 FROM t)"
              + " AS z(x) WHERE x > 1 ORDER BY x", "2.5 3.0" },
            { "SELECT MAX(x) FROM (SELECT id / 2 FROM q UNION ALL SELECT 2.5"
              + " FROM t) AS z(x)", "3.0" },
            { "SELECT id / 2 FROM q UNION ALL SELECT 2 FROM t UNION ALL SELECT"
              + " 2.5 FROM t", "0.0 1.0 1.0 3.0 2.0 2.5" },
            { "SELECT id / 2 FROM q UNION ALL (SELECT id / 3 FROM t UNION ALL"
              + " SELECT 2.5 FROM t)", "0.0 1.0 1.0 3.0 2.0 2.5" },
            { "SELECT id / 2 AS x, id AS y FROM q UNION ALL CORRESPONDING"
              + " SELECT 'a' AS z, 2.5 AS x FROM t",
              "0.0 1.0 1.0 3.0 2.5" },
            { "WITH RECURSIVE r(n) AS (SELECT 1 FROM t UNION SELECT n + 1 FROM"
              + " r WHERE n < 4) SELECT n / 2 FROM r UNION ALL SELECT 2.5 FROM"
              + " t", "0.0 1.0 1.0 2.0 2.5" },
            { "SELECT ROWNUM() FROM q UNION ALL SELECT 2.5 FROM t",
              "1.0 2.0 3.0 4.0 2.5" },
            { "SELECT id FROM q JOIN t USING (id) UNION ALL SELECT 2.5 FROM t",
              "7.0 2.5" },
            { "SELECT CAST(v AS VARCHAR(2)) FROM q UNION SELECT 'abcde' FROM t"
              + " ORDER BY 1", "a ab abcde x" }
        };

        for (String[] row : rows) {
            StringBuilder sb = new StringBuilder();

            try (ResultSet rs = s.executeQuery(row[0])) {
                while (rs.next()) {
                    sb.append(rs.getString(1)).append(' ');
                }
            }

            assertEquals(row[0], row[1], sb.toString().trim());
        }

        // the names of the columns are kept
        try (ResultSet rs = s.executeQuery(
                "SELECT id / 2 AS half, COUNT(*) AS \"n\", id FROM q GROUP BY"
                + " id UNION ALL SELECT 2.5, 2.5, 2.5 FROM t")) {
            assertEquals("HALF", rs.getMetaData().getColumnLabel(1));
            assertEquals("n", rs.getMetaData().getColumnLabel(2));
            assertEquals("ID", rs.getMetaData().getColumnLabel(3));
        }

        // stored and inserted
        s.execute("CREATE VIEW w(x) AS SELECT CAST(v AS CHAR(2)) FROM q UNION"
                  + " ALL SELECT 'abc' FROM t");
        s.execute("CREATE TABLE i(x) AS (SELECT * FROM w) WITH DATA");
        s.execute("INSERT INTO i SELECT * FROM w");
        assertEquals(2, getCount("SELECT * FROM i WHERE x = 'abc'"));
        assertEquals(4, getCount("SELECT * FROM i WHERE x = 'ab'"));
    }

    /** a value of a domain is not checked by the conversion */
    public void testDomain() throws SQLException {

        s.execute("CREATE DOMAIN small AS INT CHECK (VALUE < 10)");
        s.execute("CREATE TABLE m(n small)");
        s.execute("INSERT INTO m VALUES (5)");
        assertEquals("Integer 5|Integer 17|",
                     query(c, "SELECT n FROM m UNION ALL SELECT GREATEST(id,"
                              + " 17) FROM t"));
        assertEquals("Long 14|Long 5|",
                     query(c, "SELECT id * 2 FROM t UNION ALL SELECT n FROM"
                              + " m"));
        assertEquals("Integer 5|Integer 99|",
                     query(c, "SELECT n FROM m UNION ALL SELECT 99 FROM t"));
    }
}
