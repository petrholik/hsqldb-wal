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

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * An element of all kinds of array expressions, in all places where a value is
 * used.
 */
@ForSubject(ExpressionAccessor.class)
public class ArrayReferenceTest extends TestCase {

    /** expressions with the value of the column r */
    private static final String[] ARRAYS = {
        "r", "(r)", "((r))", "t.r", "(t.r)", "ARRAY[r[1], r[2]]",
        "(ARRAY[(r)[1], (r)[2]])", "(r || r)", "(r || ARRAY[9])",
        "(CASE WHEN i > 0 THEN r END)", "CASE WHEN i > 0 THEN r END",
        "(COALESCE(NULL, r))", "COALESCE(r, r)", "(SELECT q.r FROM t q WHERE"
        + " q.i = t.i)", "((SELECT q.r FROM t q WHERE q.i = t.i))",
        "(CAST(r AS BIGINT ARRAY))", "CAST(r AS INT ARRAY)", "(f(r))", "f(r)",
        "(TRIM_ARRAY(r || ARRAY[9], 1))"
    };

    //
    private Path       path;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        path = Files.createTempDirectory("arrayreference");

        connect();
        s.execute("CREATE TABLE t(i INT PRIMARY KEY, r INT ARRAY)");
        s.execute("INSERT INTO t VALUES (1, ARRAY[1, 5]), (2, ARRAY[2, 1]), (3,"
                  + " ARRAY[NULL, 3]), (4, NULL)");
        s.execute("CREATE FUNCTION f(a INT ARRAY) RETURNS INT ARRAY RETURN a");
    }

    protected void tearDown() throws Exception {

        s.execute("SHUTDOWN");
        FileUtil.deleteOrRenameDatabaseFiles(path + "/db");
        Files.deleteIfExists(path);
    }

    private void connect() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:" + path + "/db",
                                        "SA", "");
        s = c.createStatement();
    }

    private String get(String sql) {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        } catch (SQLException e) {
            return e.getSQLState();
        }

        return sb.toString();
    }

    public void testQueries() {

        String[] queries = {
            "SELECT @[1] FROM t ORDER BY i",
            "SELECT @[2] + 1 FROM t ORDER BY i",
            "SELECT -@[2] * 2 FROM t ORDER BY i",
            "SELECT 1 + @[2] FROM t ORDER BY i",
            "SELECT @[1] || 'a' FROM t ORDER BY i",
            "SELECT 'a' || @[1] FROM t ORDER BY i",
            "SELECT (@[1]) FROM t ORDER BY i",
            "SELECT (@[1] + @[2]) * 2 FROM t ORDER BY i",
            "SELECT @[@[2]] FROM t WHERE i = 2",
            "SELECT @[i] FROM t WHERE i < 3 ORDER BY i",
            "SELECT i FROM t WHERE @[1] = 1", "SELECT i FROM t WHERE 1 = @[1]",
            "SELECT i FROM t WHERE NOT @[1] = 1 ORDER BY i",
            "SELECT i FROM t WHERE (@[1] = 1 OR @[2] = 1) AND i > 0 ORDER BY i",
            "SELECT i FROM t WHERE @[1] IS NULL ORDER BY i",
            "SELECT i FROM t WHERE @[1] + 1 IN (@[2], 2) ORDER BY i",
            "SELECT i FROM t WHERE i IN (@[1], @[2]) ORDER BY i",
            "SELECT i FROM t WHERE (@[1], i) = (1, @[1])",
            "SELECT i FROM t WHERE i BETWEEN @[1] AND @[2]",
            "SELECT i FROM t WHERE @[1] BETWEEN i AND i ORDER BY i",
            "SELECT i FROM t WHERE @[1] IS NOT DISTINCT FROM i ORDER BY i",
            "SELECT i FROM t WHERE @[1] < ALL (SELECT 3 FROM t) ORDER BY i",
            "SELECT i FROM t WHERE @[1] LIKE '1' ORDER BY i",
            "SELECT CASE WHEN @[1] = 1 THEN @[2] ELSE i END FROM t ORDER BY i",
            "SELECT CASE @[1] WHEN 1 THEN 7 WHEN 2 THEN 8 END FROM t ORDER BY"
            + " i",
            "SELECT ABS(@[1]) FROM t ORDER BY i",
            "SELECT CAST(@[1] AS VARCHAR(5)) FROM t ORDER BY i",
            "SELECT i FROM t WHERE i < 3 ORDER BY @[2]",
            "SELECT MAX(@[1]) + MIN(@[2]) FROM t",
            "SELECT COUNT(*) FILTER (WHERE @[1] > 1) FROM t",
            "SELECT COUNT(*) FROM (VALUES 1, 2) JOIN t ON @[1] = 1",
            "SELECT (SELECT @[1] FROM (VALUES (1))) FROM t ORDER BY i",
            "SELECT @[5] FROM t WHERE i = 1", "SELECT @[0] FROM t WHERE i = 1",
            "SELECT @[1] FROM t WHERE @[1] = 1 UNION ALL SELECT @[2] FROM t"
            + " WHERE @[1] = 2"
        };

        for (String query : queries) {
            String expected = get(query.replace("@", "r"));

            assertTrue(query + expected,
                       query.contains("[5]") || query.contains("[0]")
                       ? expected.equals("2202E")
                       : !expected.startsWith("42") && expected.length() > 1);

            for (String array : ARRAYS) {
                String sql = query.replace("@", array);

                assertEquals(sql, expected, get(sql));
            }
        }
    }

    public void testChanges() throws SQLException {

        c.setAutoCommit(false);

        for (String array : ARRAYS) {
            for (String[] row : new String[][] {
                { "UPDATE t SET i = @[2] + 10 WHERE @[1] = 1", "15 2 3 4 " },
                { "UPDATE t SET i = @[2] + @[1] * 10 WHERE i < 3",
                  "15 21 3 4 " },
                { "UPDATE t SET (i, r) = (@[2] + 10, r) WHERE @[1] IS NULL AND"
                  + " i = 3", "1 2 13 4 " },
                { "DELETE FROM t WHERE @[1] = 1", "2 3 4 " },
                { "DELETE FROM t WHERE @[1] = 2 OR @[2] = 3", "1 4 " },
                { "INSERT INTO t (i) SELECT @[2] + 10 FROM t WHERE @[1] = 1",
                  "1 2 3 4 15 " },
                { "MERGE INTO t USING (VALUES (1)) v(n) ON @[1] = n WHEN"
                  + " MATCHED THEN UPDATE SET i = @[2] + 10", "15 2 3 4 " }
            }) {
                String sql = row[0].replace("@", array);

                try {
                    s.executeUpdate(sql);
                } catch (SQLException e) {
                    throw new SQLException(sql + ' ' + e, e);
                }

                String[] ids = row[1].split(" ");

                assertEquals(sql, ids.length + " ",
                             get("SELECT COUNT(*) FROM t WHERE i IN ("
                                 + String.join(", ", ids) + ")"));
                assertEquals(sql, ids.length + " ",
                             get("SELECT COUNT(*) FROM t"));
                c.rollback();
            }
        }
    }

    /** the expressions are stored and used again in the next session */
    public void testDefinitions() throws SQLException {

        String[] arrays = {
            "r", "(r)", "(r || r)", "(CASE WHEN i > 0 THEN r END)",
            "COALESCE(r, r)", "(COALESCE(r, r))", "CAST(r AS INT ARRAY)",
            "(CAST(r AS BIGINT ARRAY))", "ARRAY[r[1], r[2]]", "f(r)",
            "(TRIM_ARRAY(r || ARRAY[9], 1))"
        };

        for (int n = 0; n < arrays.length; n++) {
            String a = arrays[n] + "[1]";

            s.execute("CREATE TABLE d" + n + "(i INT, r INT ARRAY"
                      + (n == 9 ? ", g INT, CHECK (i > 0)"
                                : ", g INT GENERATED ALWAYS AS (" + a
                                  + "), CHECK (" + a + " = i OR " + a
                                  + " + 1 = i)") + ")");
            s.execute("CREATE VIEW v" + n + " AS SELECT " + a + " AS x, i FROM"
                      + " t WHERE " + a + " = i");
            s.execute("CREATE TABLE e" + n + "(i INT, r INT ARRAY)");
            s.execute("CREATE TRIGGER e" + n + " BEFORE INSERT ON e" + n
                      + " REFERENCING NEW AS n FOR EACH ROW WHEN ("
                      + a.replaceAll("\\b([ir])\\b", "n.$1") + " = 1)"
                      + " SET n.i = " + a.replaceAll("\\b([ir])\\b", "n.$1")
                      + " + 100");
            s.execute("CREATE FUNCTION g" + n + "(i INT, r INT ARRAY) RETURNS"
                      + " INT BEGIN ATOMIC DECLARE y INT; SET y = " + a
                      + "; IF " + a + " = 1 THEN SET y = " + a + " + y; END IF;"
                      + " RETURN y; END");
        }

        for (int k = 0; k < 3; k++) {
            for (int n = 0; n < arrays.length; n++) {
                String table = "d" + n;

                s.execute("DELETE FROM " + table);
                s.execute("INSERT INTO " + table + " (i, r) VALUES (1,"
                          + " ARRAY[1, 2]), (3, ARRAY[2, 2])");

                if (n != 9) {
                    assertEquals(arrays[n], "1 2 ",
                                 get("SELECT g FROM " + table + " ORDER BY i"));

                    try {
                        s.execute("INSERT INTO " + table + " (i, r) VALUES (1,"
                                  + " ARRAY[2, 1])");
                        fail(arrays[n]);
                    } catch (SQLException e) {
                        assertEquals("23513", e.getSQLState());
                    }
                }

                assertEquals(arrays[n], "1 2 ",
                             get("SELECT x FROM v" + n + " ORDER BY i"));
                s.execute("DELETE FROM e" + n);
                s.execute("INSERT INTO e" + n + " VALUES (1, ARRAY[1, 1]),"
                          + " (2, ARRAY[2, 2])");
                assertEquals(arrays[n], "2 101 ",
                             get("SELECT i FROM e" + n + " ORDER BY i"));
                assertEquals("2 2 null null ",
                             get("SELECT g" + n + "(i, r) FROM t ORDER BY i"));
            }

            s.execute("SHUTDOWN");
            connect();
        }
    }

    /** only an array has elements */
    public void testRefused() {

        for (String sql : new String[] {
            "SELECT (i)[1] FROM t", "SELECT (1, 2)[1] FROM t",
            "SELECT i FROM t WHERE (i = 1)[1]", "SELECT (r)['a'] FROM t",
            "SELECT i FROM t WHERE (i, 1)[1] = 1", "SELECT (r)[] FROM t",
            "SELECT i FROM t WHERE (r)[1]", "SELECT (r)[1 FROM t",
            "SELECT (r)[1][1] FROM t", "SELECT (r)[1, 2] FROM t",
            "SELECT i FROM t WHERE ('abc')[1] = 'a'"
        }) {
            assertTrue(sql + get(sql), get(sql).startsWith("425"));
        }
    }
}
