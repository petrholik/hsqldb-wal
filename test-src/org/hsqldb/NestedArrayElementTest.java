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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * An element of an array of arrays is used in the same places as an element of
 * a simple array.
 */
@ForSubject(ParserDQL.class)
public class NestedArrayElementTest extends TestCase {

    private String     dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("hsqldb-nested").toString();

        open();
        s.execute("CREATE TABLE t(id INT, i INT ARRAY ARRAY,"
                  + " a VARCHAR(20) ARRAY ARRAY, d DATE ARRAY ARRAY,"
                  + " b BOOLEAN ARRAY ARRAY, n INT ARRAY ARRAY ARRAY)");
        s.execute("INSERT INTO t VALUES (1, ARRAY[ARRAY[1, 2], ARRAY[3]],"
                  + " ARRAY[ARRAY['a'], ARRAY['b', 'c']],"
                  + " ARRAY[ARRAY[DATE '2020-01-01']],"
                  + " ARRAY[ARRAY[TRUE, FALSE]],"
                  + " ARRAY[ARRAY[ARRAY[7, 8]]])");
    }

    protected void tearDown() throws Exception {

        try {
            s.execute("SHUTDOWN");
        } catch (SQLException e) {}

        FileUtil.deleteOrRenameDatabaseFiles(dir + "/db");
        new File(dir).delete();
    }

    private void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir + "/db",
                                        "SA", "");
        s = c.createStatement();
    }

    private void check(String expected, String sql) throws SQLException {
        assertEquals(sql, expected, WaitTestCase.get(s, sql));
    }

    private void checkError(String state, String sql) {
        try {
            WaitTestCase.get(s, sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + ": " + e, state, e.getSQLState());
        }
    }

    public void testConditions() throws Exception {

        for (String condition : new String[] {
            "i[1][2] = 2", "2 = i[1][2]", "i[1][1] < i[1][2]",
            "i[1][1] + 1 = i[1][2]", "i[1][1] + i[1][2] = i[2][1]",
            "-i[1][1] = -1", "b[1][1]", "NOT b[1][2]", "b[1][2] = FALSE",
            "b[1][2] IS FALSE", "a[2][1] LIKE 'b%'", "a[2][1] = 'b'",
            "a[2][1] || a[2][2] = 'bc'", "i[1][2] IN (2, 5)",
            "5 NOT IN (i[1][1], i[1][2])",
            "i[1][2] BETWEEN i[1][1] AND i[2][1]", "i[1][2] IS NOT NULL",
            "i[1][2] IS DISTINCT FROM i[1][1]",
            "d[1][1] + 1 DAY = DATE '2020-01-02'",
            "EXTRACT(YEAR FROM d[1][1]) = 2020",
            "(i[1][1], a[1][1]) = (1, 'a')", "(i[1][2]) = 2",
            "i[1][2] = ANY (SELECT i[1][2] FROM t)",
            "i[1][2] = (SELECT x.i[1][2] FROM t AS x WHERE x.id = t.id)",
            "(SELECT i FROM t)[1][2] = 2", "(i)[1][2] = 2",
            "(i[1])[2] = 2", "n[1][1][2] = 8", "n[1][1] = ARRAY[7, 8]",
            "ARRAY[ARRAY[1, 2]][1][2] = 2", "i[i[1][1]][i[1][2]] = 2",
            "i[1][i[1][1] + 1] = 2", "a[1] || a[2] = ARRAY['a', 'b', 'c']",
            "CARDINALITY(i[1]) = 2", "MOD(i[1][2], 2) = 0",
            "id = 1 AND (i[1][2] = 5 OR i[1][2] = 2)"
        }) {
            check("1", "SELECT COUNT(*) FROM t WHERE " + condition);
            check("0", "SELECT COUNT(*) FROM t WHERE NOT (" + condition + ")");
            check("yes", "SELECT CASE WHEN " + condition
                         + " THEN 'yes' ELSE 'no' END FROM t");
        }
    }

    public void testValues() throws Exception {
        check("2 b 8", "SELECT i[1][2], a[2][1], n[1][1][2] FROM t");
        check("2 -1 4 3 -1",
              "SELECT i[1][1] + 1, -i[1][1], i[1][2] * 2, 5 - i[1][2],"
              + " i[1][1] - i[1][2] FROM t");
        check("2020-01-02", "SELECT d[1][1] + 1 DAY FROM t");
        check("ok 2 2 2",
              "SELECT CASE i[1][2] WHEN 2 THEN 'ok' END, COALESCE(i[1][2], 0),"
              + " CAST(i[1][2] AS BIGINT), GREATEST(i[1][1], i[1][2])"
              + " FROM t");
        check("2 1", "SELECT i[1][2], COUNT(*) FROM t GROUP BY i[1][2]"
                     + " HAVING i[1][2] > 1 ORDER BY i[1][2]");
        check("1", "SELECT id FROM t ORDER BY i[1][2] DESC, a[1][1]");
        check("5", "SELECT SUM(i[1][2] + i[2][1]) FROM t");
        check("2", "SELECT x[1][2] FROM (SELECT i AS x FROM t) AS q");
    }

    public void testErrors() throws Exception {
        checkError("2202E", "SELECT i[1][5] + 1 FROM t");
        checkError("2202E", "SELECT id FROM t WHERE i[3][1] = 1");
        checkError("2202E", "SELECT id FROM t WHERE i[1][0] = 1");
        checkError("42563", "SELECT id FROM t WHERE i[1][1][1] = 1");
        checkError("42563", "SELECT id FROM t WHERE id[1][1] = 1");
        checkError("42581", "SELECT id FROM t WHERE i[1][] = 1");
        checkError("42581", "SELECT id FROM t WHERE i[1][1 = 1");
    }

    public void testNull() throws Exception {
        s.execute("INSERT INTO t(id, i) VALUES (2, NULL),"
                  + " (3, ARRAY[ARRAY[NULL, 1]])");
        check("2 3",
              "SELECT id FROM t WHERE i[1][1] IS NULL ORDER BY id");
    }

    public void testParameters() throws Exception {

        try (PreparedStatement p = c.prepareStatement(
                "SELECT i[?][?] FROM t"
                + " WHERE i[1][2] = ? AND i[1][1] < ? + i[1][2]")) {
            p.setInt(1, 2);
            p.setInt(2, 1);
            p.setInt(3, 2);
            p.setInt(4, 0);

            ResultSet r = p.executeQuery();

            assertTrue(r.next());
            assertEquals(3, r.getInt(1));
            assertFalse(r.next());
        }
    }

    /** The definitions are read again from the script. */
    public void testDefinitions() throws Exception {

        s.execute("CREATE TABLE u(i INT ARRAY ARRAY,"
                  + " g INT GENERATED ALWAYS AS (i[1][2] + 1),"
                  + " CHECK (i[1][1] > 0))");
        s.execute("CREATE VIEW v AS SELECT i[1][2] + 1 AS x FROM t"
                  + " WHERE i[1][2] = 2");
        s.execute("CREATE FUNCTION f(p INT ARRAY ARRAY) RETURNS INT"
                  + " BEGIN ATOMIC DECLARE x INT; SET x = p[1][2];"
                  + " IF p[1][1] = 1 THEN SET x = x + 10; END IF;"
                  + " RETURN x; END");
        s.execute("CREATE TABLE o(x INT)");
        s.execute("CREATE TRIGGER r AFTER INSERT ON u"
                  + " REFERENCING NEW AS n FOR EACH ROW WHEN (n.i[1][2] = 6)"
                  + " INSERT INTO o VALUES (n.i[1][2] * 2)");

        for (int j = 0; j < 3; j++) {
            s.execute("INSERT INTO u(i) VALUES (ARRAY[ARRAY[1, 6]])");
            check("7", "SELECT g FROM u");
            check("12", "SELECT x FROM o");
            checkError("23513",
                       "INSERT INTO u(i) VALUES (ARRAY[ARRAY[0, 6]])");
            check("3", "SELECT x FROM v");
            check("12", "VALUES f(ARRAY[ARRAY[1, 2]])");
            check("2", "VALUES f(ARRAY[ARRAY[2, 2]])");
            s.execute("DELETE FROM u WHERE i[1][2] = 6");
            s.execute("DELETE FROM o");
            s.execute("SHUTDOWN");
            open();
        }
    }

    public void testChanges() throws Exception {
        s.execute("UPDATE t SET id = i[1][2] + 5 WHERE i[1][2] = 2");
        check("7", "SELECT id FROM t");
        s.execute("UPDATE t SET i[1] = ARRAY[i[1][2], i[1][1]]");
        check("2 1", "SELECT i[1][1], i[1][2] FROM t");
        s.execute("MERGE INTO t USING (VALUES (1)) AS x(k) ON t.i[1][2] = k"
                  + " WHEN MATCHED THEN UPDATE SET id = i[1][1] * 100");
        check("200", "SELECT id FROM t");
        assertEquals(1, s.executeUpdate("DELETE FROM t WHERE i[1][1] = 2"));
    }
}
