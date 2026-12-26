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

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Variables of routines and triggers and columns of outer queries in LIMIT,
 * OFFSET and FETCH.
 */
@ForSubject(SortAndSlice.class)
public class LimitVariableTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:limitvariable", "SA",
                                        "");
        s = c.createStatement();

        for (String sql : new String[] {
            "CREATE TABLE t(i INT)", "CREATE TABLE a(i INT, n INT)",
            "CREATE TABLE b(i INT, n BIGINT)",
            "INSERT INTO t VALUES (1), (2), (3), (4)",
            "INSERT INTO a VALUES (1, 1), (2, 2), (3, 3)",
            "INSERT INTO b VALUES (1, 3), (2, 2), (3, 1)"
        }) {
            s.execute(sql);
        }
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String sql) {
        return get(s, sql);
    }

    private static String get(Statement st, String sql) {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(i == 1 ? "" : ",").append(rs.getString(i));
                }

                sb.append(' ');
            }

            return sb.toString().replaceAll("ARRAY\\[([0-9,]*)\\]", "[$1]")
                     .trim();
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private void assertRefused(String state, String sql) {

        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + e, state, e.getSQLState());
        }
    }

    /** N is the parameter, the queries return numbers from 1 */
    private static final String[] QUERIES = {
        "SELECT i FROM t ORDER BY i LIMIT N", "SELECT i FROM t LIMIT N",
        "SELECT i FROM t WHERE i > 0 LIMIT N",
        "SELECT i FROM t FETCH FIRST N ROWS ONLY",
        "SELECT i FROM t OFFSET 0 ROWS FETCH FIRST N ROWS ONLY",
        "SELECT i FROM t LIMIT 0, N", "SELECT i FROM t LIMIT N OFFSET 0",
        "SELECT DISTINCT i FROM t ORDER BY i LIMIT N",
        "SELECT i FROM t GROUP BY i ORDER BY i LIMIT N",
        "SELECT MAX(i) FROM t GROUP BY i ORDER BY 1 LIMIT N",
        "SELECT i FROM t UNION SELECT i FROM t ORDER BY i LIMIT N",
        "SELECT i FROM t UNION SELECT i FROM a ORDER BY 1 LIMIT N",
        "SELECT i FROM t UNION ALL SELECT i FROM t WHERE i < 0 LIMIT N",
        "SELECT i FROM t INTERSECT SELECT i FROM t ORDER BY i LIMIT N",
        "SELECT i FROM t EXCEPT SELECT 7 FROM t ORDER BY i LIMIT N",
        "(SELECT i FROM t) ORDER BY i LIMIT N",
        "(SELECT i FROM t LIMIT 4) ORDER BY i LIMIT N",
        "(SELECT i FROM t ORDER BY i LIMIT N) ORDER BY i LIMIT 4",
        "(SELECT i FROM t ORDER BY i LIMIT N) UNION (SELECT i FROM t ORDER BY"
        + " i LIMIT N) ORDER BY i",
        "SELECT * FROM (SELECT i FROM t ORDER BY i LIMIT N) x ORDER BY i",
        "SELECT i FROM t WHERE i IN (SELECT i FROM t ORDER BY i LIMIT N)",
        "SELECT i FROM t WHERE i IN (SELECT i FROM t UNION SELECT i FROM t"
        + " ORDER BY i LIMIT N) ORDER BY i",
        "SELECT * FROM (VALUES (1), (2), (3), (4)) v(i) ORDER BY i LIMIT N",
        "WITH w AS (SELECT i FROM t ORDER BY i LIMIT N) SELECT i FROM w",
        "SELECT i FROM t JOIN a USING (i) ORDER BY i LIMIT N"
    };

    /** a is a table with a column that has the name of the parameter */
    private static final String[] NAMES = {
        "x", "n", "\"x\"", "\"LIMIT\"", "size", "k", "first"
    };

    public void testRoutines() throws SQLException {

        for (String name : NAMES) {
            for (String type : new String[]{ "SMALLINT", "INT", "BIGINT" }) {
                for (String query : QUERIES) {
                    String sql = "ARRAY(" + query.replace("N", "@")
                        .replaceAll("@([A-Z]+)", "N$1")
                        .replaceAll("([A-Z])@", "$1N").replace("@", name)
                                 + ')';

                    s.execute("CREATE FUNCTION f(" + name + ' ' + type
                              + ") RETURNS INT ARRAY READS SQL DATA RETURN "
                              + sql);
                    s.execute("CREATE FUNCTION g(p " + type
                              + ") RETURNS INT ARRAY READS SQL DATA BEGIN"
                              + " ATOMIC DECLARE " + name + ' ' + type
                              + "; SET " + name + " = p; RETURN " + sql
                              + "; END");

                    for (String f : new String[]{ "f", "g" }) {
                        String call = "VALUES " + f + '(';

                        assertEquals(sql, "[1]", get(call + "1)"));
                        assertEquals(sql, "[1,2,3]", get(call + "3)"));
                        assertEquals(sql, "[1,2]", get(call + "2)"));
                        assertEquals(sql, "2201W", get(call + "-1)"));
                        assertEquals(sql, "2201W",
                                     get(call + "CAST(NULL AS " + type
                                         + "))"));
                    }

                    s.execute("DROP FUNCTION f");
                    s.execute("DROP FUNCTION g");
                }
            }
        }
    }

    public void testOffset() throws SQLException {

        for (String query : new String[] {
            "SELECT i FROM t ORDER BY i OFFSET n ROWS",
            "SELECT i FROM t OFFSET n ROWS", "SELECT i FROM t OFFSET n",
            "SELECT i FROM t OFFSET n ROWS FETCH 9 ROWS ONLY",
            "SELECT i FROM t LIMIT 9 OFFSET n", "SELECT i FROM t LIMIT n, 9",
            "SELECT i FROM t LIMIT m OFFSET n",
            "SELECT i FROM t UNION SELECT i FROM t ORDER BY 1 LIMIT m OFFSET n",
            "SELECT i FROM t UNION SELECT i FROM t ORDER BY 1 OFFSET n ROWS"
        }) {
            s.execute("CREATE FUNCTION f(n INT, m BIGINT) RETURNS INT ARRAY"
                      + " READS SQL DATA RETURN ARRAY(" + query + ')');
            assertEquals(query, "[1,2,3,4]", get("VALUES f(0, 5000000000)"));
            assertEquals(query, "[2,3,4]", get("VALUES f(1, 3)"));
            assertEquals(query, "[]", get("VALUES f(4, 3)"));
            assertEquals(query, "2201X", get("VALUES f(-1, 3)"));
            assertEquals(query, "2201X",
                         get("VALUES f(CAST(NULL AS INT), 3)"));
            s.execute("DROP FUNCTION f");
        }
    }

    public void testWrongTypes() {

        for (String type : new String[] {
            "DECIMAL(5,2)", "DOUBLE", "VARCHAR(5)", "BOOLEAN", "DATE",
            "INT ARRAY"
        }) {
            for (String query : new String[] {
                "SELECT i FROM t LIMIT x", "SELECT i FROM t OFFSET x ROWS",
                "SELECT i FROM t UNION SELECT i FROM t LIMIT x",
                "SELECT i FROM t UNION SELECT i FROM t OFFSET x ROWS"
            }) {
                assertRefused("42563",
                              "CREATE FUNCTION f(x " + type
                              + ") RETURNS INT ARRAY READS SQL DATA RETURN"
                              + " ARRAY(" + query + ')');
            }

            for (String sql : new String[] {
                "DELETE FROM t LIMIT x", "UPDATE t SET i = 1 LIMIT x"
            }) {
                sql = sql.replace("LIMIT", "WHERE i > 0 LIMIT");

                assertRefused("42563",
                              "CREATE PROCEDURE p(x " + type
                              + ") MODIFIES SQL DATA " + sql);
            }
        }
    }

    public void testChanges() throws SQLException {

        s.execute("CREATE VIEW v AS SELECT i AS j FROM t WHERE i > 1");
        s.execute("CREATE PROCEDURE d(IN n BIGINT) MODIFIES SQL DATA DELETE"
                  + " FROM t WHERE i > 0 LIMIT n");
        s.execute("CREATE PROCEDURE u(IN i INT) MODIFIES SQL DATA UPDATE t"
                  + " SET i = -1 WHERE t.i > 0 LIMIT i");
        s.execute("CREATE PROCEDURE dv(IN n INT) MODIFIES SQL DATA DELETE"
                  + " FROM v WHERE j > 0 LIMIT n");
        s.execute("CREATE PROCEDURE uv() MODIFIES SQL DATA BEGIN ATOMIC"
                  + " DECLARE x INT DEFAULT 1; UPDATE v SET j = j + 10 LIMIT"
                  + " x; END");
        s.execute("CREATE PROCEDURE n(IN n INT) MODIFIES SQL DATA INSERT INTO"
                  + " t SELECT i + 100 FROM a ORDER BY i DESC LIMIT n");
        s.execute("CREATE PROCEDURE m(IN x INT) MODIFIES SQL DATA MERGE INTO t"
                  + " USING (SELECT i FROM a ORDER BY i DESC LIMIT x) q ON t.i"
                  + " = q.i WHEN MATCHED THEN UPDATE SET i = q.i + 20 WHEN NOT"
                  + " MATCHED THEN INSERT VALUES (q.i + 30)");

        String count = "SELECT COUNT(*) FROM t WHERE i ";

        s.execute("CALL u(2)");
        assertEquals("2", get(count + "= -1"));
        s.execute("CALL u(1)");
        assertEquals("3", get(count + "= -1"));
        s.execute("CALL d(5000000000)");
        assertEquals("3", get(count + "= -1"));
        assertEquals("0", get(count + "> 0"));
        s.execute("DELETE FROM t");
        s.execute("INSERT INTO t VALUES (1), (2), (3), (4), (5)");
        s.execute("CALL d(1)");
        assertEquals("4", get(count + "> 0"));
        s.execute("DELETE FROM t");
        s.execute("INSERT INTO t VALUES (1), (2), (3), (4), (5)");
        s.execute("CALL dv(3)");
        assertEquals("1", get(count + "= 1"));
        assertEquals("1", get(count + "> 1"));
        s.execute("CALL uv()");
        assertEquals("1", get(count + "> 10"));
        s.execute("DELETE FROM t");
        s.execute("CALL n(2)");
        assertEquals("102 103", get("SELECT i FROM t ORDER BY i"));
        s.execute("INSERT INTO t VALUES 3");
        s.execute("CALL m(2)");
        assertEquals("23 32 102 103", get("SELECT i FROM t ORDER BY i"));
        assertRefused("2201W", "CALL d(-1)");
        assertRefused("2201W", "CALL u(NULL)");
        assertEquals("23 32 102 103", get("SELECT i FROM t ORDER BY i"));
    }

    public void testTriggers() throws SQLException {

        s.execute("CREATE TRIGGER x AFTER UPDATE ON a REFERENCING OLD AS o NEW"
                  + " AS w FOR EACH ROW BEGIN ATOMIC DELETE FROM t WHERE i > 0"
                  + " LIMIT w.n; INSERT INTO t SELECT i + 10 FROM b ORDER BY i"
                  + " LIMIT 1 OFFSET o.n; END");
        s.execute("UPDATE a SET n = 3 WHERE i = 2");
        assertEquals("13", get("SELECT i FROM t WHERE i > 10"));
        assertEquals("1", get("SELECT COUNT(*) FROM t WHERE i < 10"));
    }

    public void testStatementsInRoutines() throws SQLException {

        s.execute("CREATE FUNCTION f(n INT) RETURNS INT READS SQL DATA BEGIN"
                  + " ATOMIC DECLARE r INT DEFAULT 0; DECLARE k INT; FOR"
                  + " SELECT i FROM t ORDER BY i LIMIT n DO SET r = r * 10 +"
                  + " i; END FOR; SET k = (SELECT i FROM t ORDER BY i LIMIT 1"
                  + " OFFSET n); SET r = r * 10 + k; IF EXISTS (SELECT i FROM"
                  + " t OFFSET n ROWS) THEN SET r = -r; END IF; RETURN r;"
                  + " END");
        assertEquals("-123", get("VALUES f(2)"));
        assertEquals("-12", get("VALUES f(1)"));
        assertEquals("-1234", get("VALUES f(3)"));
        s.execute("CREATE PROCEDURE p(IN n INT) READS SQL DATA DYNAMIC RESULT"
                  + " SETS 1 BEGIN ATOMIC DECLARE r CURSOR WITH RETURN FOR"
                  + " SELECT i FROM t UNION SELECT i FROM a ORDER BY i LIMIT"
                  + " n; OPEN r; END");
        s.execute("CALL p(3)");
        assertTrue(s.getMoreResults());

        ResultSet rs = s.getResultSet();

        for (int i = 1; i <= 3; i++) {
            assertTrue(rs.next());
            assertEquals(i, rs.getInt(1));
        }

        assertFalse(rs.next());
        rs.close();
    }

    public void testOuterColumns() throws SQLException {

        s.execute("CREATE VIEW v AS SELECT i AS x, n AS y FROM a WHERE i > 1");

        String[][] rows = {
            { "SELECT a.i, b.n FROM a, b WHERE a.i IN (SELECT i FROM t ORDER"
              + " BY i LIMIT b.n) ORDER BY 1, 2", "1,1 1,2 1,3 2,2 2,3 3,3" },
            { "SELECT a.i, b.n FROM b, a WHERE a.i IN (SELECT i FROM t ORDER"
              + " BY i LIMIT b.n) ORDER BY 1, 2", "1,1 1,2 1,3 2,2 2,3 3,3" },
            { "SELECT a.i, b.n FROM a, b WHERE a.i = (SELECT MAX(i) FROM"
              + " (SELECT i FROM t ORDER BY i LIMIT 1 OFFSET b.n)) ORDER BY 1",
              "2,1 3,2" },
            { "SELECT a.i, b.n FROM a, b WHERE a.i = (SELECT i FROM t ORDER BY"
              + " i LIMIT 1 OFFSET b.n) ORDER BY 1", "2,1 3,2" },
            { "SELECT a.i, b.n FROM a, b WHERE a.i = (SELECT i FROM t UNION"
              + " SELECT 9 FROM t ORDER BY i LIMIT 1 OFFSET b.n) ORDER BY 1",
              "2,1 3,2" },
            { "SELECT a.i, b.n FROM a JOIN b ON a.i = (SELECT i FROM t ORDER"
              + " BY i LIMIT 1 OFFSET b.n) ORDER BY 1", "2,1 3,2" },
            { "SELECT a.i, b.n FROM a LEFT JOIN b ON a.i = (SELECT i FROM t"
              + " ORDER BY i LIMIT 1 OFFSET b.n) ORDER BY 1",
              "1,null 2,1 3,2" },
            { "SELECT n, ARRAY(SELECT i FROM t ORDER BY i LIMIT a.n) FROM a"
              + " GROUP BY n ORDER BY n", "1,[1] 2,[1,2] 3,[1,2,3]" },
            { "SELECT n, ARRAY(SELECT i FROM t ORDER BY i LIMIT n) FROM a"
              + " GROUP BY n ORDER BY n", "1,[1] 2,[1,2] 3,[1,2,3]" },
            { "SELECT n, ARRAY(SELECT i FROM t UNION SELECT i FROM t ORDER BY"
              + " i LIMIT a.n) FROM a GROUP BY n ORDER BY n",
              "1,[1] 2,[1,2] 3,[1,2,3]" },
            { "SELECT n, ARRAY(SELECT i FROM t ORDER BY i LIMIT a.i) FROM a"
              + " GROUP BY n", "42574" },
            { "SELECT n FROM a GROUP BY n HAVING 2 IN (SELECT i FROM t ORDER"
              + " BY i LIMIT a.n) ORDER BY n", "2 3" },
            { "SELECT SUM((SELECT i FROM t ORDER BY i LIMIT 1 OFFSET a.n)),"
              + " SUM((SELECT i FROM t ORDER BY i DESC LIMIT 1 OFFSET a.n)),"
              + " MAX((SELECT i FROM t ORDER BY i LIMIT 1 OFFSET a.i)) FROM a",
              "9,6,4" },
            { "SELECT x, ARRAY(SELECT i FROM t ORDER BY i LIMIT v.y) FROM"
              + " (SELECT i, n FROM a) v(x, y) ORDER BY x",
              "1,[1] 2,[1,2] 3,[1,2,3]" },
            { "SELECT x, ARRAY(SELECT i FROM t UNION SELECT i FROM t ORDER BY"
              + " i LIMIT v.y) FROM v ORDER BY x", "2,[1,2] 3,[1,2,3]" },
            { "SELECT x, ARRAY(SELECT i FROM t ORDER BY i LIMIT y) FROM v"
              + " ORDER BY x", "2,[1,2] 3,[1,2,3]" },
            { "SELECT x FROM v WHERE 3 IN (SELECT i FROM t ORDER BY i LIMIT"
              + " v.y)", "3" },
            { "SELECT a.i, x.i FROM a, LATERAL (SELECT i FROM t ORDER BY i"
              + " LIMIT a.n) x WHERE a.i < 3 ORDER BY 1, 2", "1,1 2,1 2,2" },
            { "SELECT a.i, x.i FROM a, LATERAL (SELECT i FROM t UNION SELECT"
              + " i FROM t ORDER BY i LIMIT a.n) x WHERE a.i < 3 ORDER BY 1,"
              + " 2", "1,1 2,1 2,2" },
            { "SELECT i, (SELECT COUNT(*) FROM (SELECT i FROM t LIMIT a.n))"
              + " FROM a ORDER BY i", "1,1 2,2 3,3" },
            { "SELECT i, EXISTS (SELECT i FROM t OFFSET a.n ROWS) FROM a ORDER"
              + " BY i", "1,TRUE 2,TRUE 3,TRUE" },
            { "SELECT i FROM a ORDER BY (SELECT i FROM t ORDER BY i DESC LIMIT"
              + " 1 OFFSET a.n)", "3 2 1" },
            { "SELECT i, CASE WHEN 2 IN (SELECT i FROM t ORDER BY i LIMIT a.n)"
              + " THEN 1 ELSE 0 END FROM a ORDER BY i", "1,0 2,1 3,1" },

            // two levels
            { "SELECT i, ARRAY(SELECT i FROM t WHERE i IN (SELECT i FROM t"
              + " ORDER BY i LIMIT a.n) ORDER BY i) FROM a ORDER BY i",
              "1,[1] 2,[1,2] 3,[1,2,3]" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1], get(row[0]));
        }

        assertEquals(1,
                     s.executeUpdate("UPDATE v SET y = 7 WHERE 3 IN (SELECT i"
                                     + " FROM t ORDER BY i LIMIT v.y)"));
        assertEquals("1,1 2,2 3,7", get("SELECT * FROM a ORDER BY i"));
        assertEquals(1,
                     s.executeUpdate("DELETE FROM v WHERE 3 IN (SELECT i FROM"
                                     + " t UNION SELECT i FROM t ORDER BY i"
                                     + " LIMIT v.y)"));
        assertEquals("1,1 2,2", get("SELECT * FROM a ORDER BY i"));
    }

    /** the columns of the query itself have no value in the LIMIT */
    public void testOwnColumns() {

        for (String sql : new String[] {
            "SELECT i FROM t LIMIT i", "SELECT i FROM t ORDER BY i LIMIT i",
            "SELECT i FROM t WHERE i > 0 LIMIT t.i",
            "SELECT i FROM t OFFSET i ROWS",
            "SELECT i AS k FROM t ORDER BY i LIMIT k",
            "SELECT i FROM t ORDER BY i LIMIT nothing",
            "SELECT i FROM t UNION SELECT i FROM t LIMIT i",
            "SELECT i FROM t UNION SELECT i FROM t OFFSET i ROWS",
            "SELECT * FROM (SELECT i FROM t ORDER BY i LIMIT i)",
            "SELECT * FROM a, (SELECT i FROM t ORDER BY i LIMIT a.n) x",
            "SELECT ARRAY(SELECT i FROM t ORDER BY i LIMIT t.i) FROM a",
            "SELECT ARRAY(SELECT i FROM t ORDER BY i LIMIT b.n) FROM a",
            "DELETE FROM t WHERE i > 0 LIMIT i",
            "UPDATE t SET i = 1 WHERE i > 0 LIMIT i",
            "UPDATE t SET i = 1 LIMIT t.i",
            "CREATE VIEW v AS SELECT i FROM t ORDER BY i LIMIT i"
        }) {
            assertRefused("42501", sql);
        }

        assertEquals("1 2 3 4", get("SELECT i FROM t ORDER BY i"));

        // but the same name is found in the outer query
        assertEquals("[1] [1,2] [1,2,3]",
                     get("SELECT ARRAY(SELECT i FROM t ORDER BY i LIMIT i)"
                         + " FROM a ORDER BY i"));
    }

    /** the column in the LIMIT is a dependency of the view */
    public void testDependency() throws SQLException {

        s.execute("CREATE VIEW v AS SELECT i, ARRAY(SELECT i FROM t ORDER BY i"
                  + " LIMIT a.n) AS r FROM a");
        s.execute("CREATE VIEW w AS SELECT i, ARRAY(SELECT i FROM t UNION"
                  + " SELECT i FROM t ORDER BY i LIMIT b.n) AS r FROM b");

        for (String table : new String[]{ "a", "b" }) {
            assertRefused("42536", "ALTER TABLE " + table + " DROP COLUMN n");
            assertRefused("42502",
                          "ALTER TABLE " + table
                          + " ALTER COLUMN n RENAME TO m");
        }

        assertEquals("1,[1] 2,[1,2] 3,[1,2,3]",
                     get("SELECT * FROM v ORDER BY i"));
        assertEquals("1,[1,2,3] 2,[1,2] 3,[1]",
                     get("SELECT * FROM w ORDER BY i"));
    }

    /** a right to the column in the LIMIT is needed */
    public void testRights() throws SQLException {

        s.execute("CREATE USER U PASSWORD ''");
        s.execute("GRANT SELECT ON t TO U");
        s.execute("GRANT SELECT(i) ON a TO U");

        try (Connection con = DriverManager.getConnection(
                    "jdbc:hsqldb:mem:limitvariable", "U", "");
                Statement st = con.createStatement()) {
            for (String query : new String[] {
                "SELECT ARRAY(SELECT i FROM t ORDER BY i LIMIT a.n) FROM a",
                "SELECT ARRAY(SELECT i FROM t UNION SELECT i FROM t ORDER BY i"
                + " LIMIT a.n) FROM a"
            }) {
                query += " ORDER BY a.i";

                s.execute("REVOKE SELECT ON a FROM U RESTRICT");
                s.execute("GRANT SELECT(i) ON a TO U");
                assertEquals(query, "42501", get(st, query));
                s.execute("GRANT SELECT(n) ON a TO U");
                assertEquals(query, "[1] [1,2] [1,2,3]", get(st, query));
            }
        }
    }

    /**
     * An older version accepted the columns of the query and wrong types, but
     * always failed when the statement was executed. The definitions must not
     * prevent opening the database.
     */
    public void testOlderVersion() throws Exception {

        File   dir = Files.createTempDirectory("limitvariable").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            try (Connection con = DriverManager.getConnection(url, "SA", "");
                    Statement st = con.createStatement()) {
                for (String sql : new String[] {
                    "CREATE TABLE t(i INT, n INT, d DECIMAL(5,2))",
                    "INSERT INTO t VALUES (1, 1, 1), (2, 2, 2), (3, 3, 3)",
                    "CREATE VIEW v1 AS SELECT i FROM t ORDER BY i LIMIT 11",
                    "CREATE VIEW v2 AS SELECT i FROM t UNION SELECT n FROM t"
                    + " LIMIT 11",
                    "CREATE VIEW v3 AS SELECT ARRAY(SELECT i FROM t x ORDER BY"
                    + " i LIMIT 12) AS r FROM t",
                    "CREATE FUNCTION f(n INT) RETURNS INT ARRAY READS SQL DATA"
                    + " RETURN ARRAY(SELECT i FROM t ORDER BY i LIMIT 13)",
                    "CREATE FUNCTION g(n VARCHAR(5)) RETURNS INT ARRAY READS"
                    + " SQL DATA RETURN ARRAY(SELECT i FROM t UNION SELECT i"
                    + " FROM t LIMIT 13)",
                    "CREATE PROCEDURE p(n DECIMAL(5,2)) MODIFIES SQL DATA"
                    + " DELETE FROM t WHERE i > 0 LIMIT 13",
                    "CREATE PROCEDURE q(n INT) MODIFIES SQL DATA DELETE FROM t"
                    + " WHERE i > 0 LIMIT 11", "SHUTDOWN"
                }) {
                    st.execute(sql);
                }
            }

            File   script = new File(dir, "db.script");
            String text   = new String(Files.readAllBytes(script.toPath()),
                                       "ISO-8859-1");
            String old = text.replace("LIMIT 11", "LIMIT I")
                             .replace("LIMIT 12", "LIMIT X.I")
                             .replace("LIMIT 13", "LIMIT N");

            assertEquals(old, text.length() - 5, old.length());
            Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

            for (int i = 0; i < 2; i++) {
                try (Connection con = DriverManager.getConnection(url, "SA",
                                                                  "");
                        Statement st = con.createStatement()) {
                    assertEquals("42501", get(st, "SELECT * FROM v1"));
                    assertEquals("42501", get(st, "SELECT * FROM v2"));
                    assertEquals("42501", get(st, "SELECT * FROM v3"));
                    assertEquals("[1,2]", get(st, "VALUES f(2)"));
                    assertEquals("42563", get(st, "VALUES g('2')"));
                    assertEquals("42563", get(st, "CALL p(1)"));
                    assertEquals("42501", get(st, "CALL q(1)"));
                    assertEquals("1 2 3", get(st, "SELECT i FROM t"));
                    st.execute("SHUTDOWN");
                }
            }
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }
}
