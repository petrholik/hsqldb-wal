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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * GROUP BY with the key of a table and other columns of the table in the query
 * returns the same rows as GROUP BY with all the columns.
 */
@ForSubject(QuerySpecification.class)
public class GroupByKeyTest extends TestCase {

    /** columns of k, id is the key and u another key */
    static final String COLUMNS = "k.id, k.n, k.s, k.u, k.d";

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:groupbykey",
                "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE k(id INT PRIMARY KEY, n INT, s VARCHAR(5), u"
                   + " INT NOT NULL UNIQUE, d DATE, w INT UNIQUE)");
        st.execute("CREATE TABLE v(kid INT, i INT, t VARCHAR(5))");

        Random random = new Random(5);

        for (int i = 0; i < 12; i++) {
            st.execute("INSERT INTO k VALUES (" + i + ", "
                       + (i % 5 == 4
                          ? "NULL"
                          : "" + random.nextInt(4)) + ", "
                       + (i % 6 == 5
                          ? "NULL"
                          : "'s" + random.nextInt(3) + "'") + ", " + (50 - i)
                       + ", DATE '2020-02-0" + (1 + random.nextInt(3)) + "', "
                       + (i % 2 == 0
                          ? "NULL"
                          : "" + i) + ")");
        }

        for (int i = 0; i < 30; i++) {
            st.execute("INSERT INTO v VALUES (" + random.nextInt(14) + ", "
                       + (i % 7 == 6
                          ? "NULL"
                          : "" + random.nextInt(9)) + ", 's"
                       + random.nextInt(4) + "')");
        }
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
    }

    private static List<String> rows(ResultSet rs) throws SQLException {

        List<String> list  = new ArrayList<>();
        int          count = rs.getMetaData().getColumnCount();

        while (rs.next()) {
            StringBuilder sb = new StringBuilder();

            for (int i = 1; i <= count; i++) {
                sb.append(i == 1
                          ? ""
                          : ",").append(rs.getString(i));
            }

            list.add(sb.toString());
        }

        rs.close();

        return list;
    }

    private List<String> query(String sql) throws SQLException {

        try {
            return rows(st.executeQuery(sql));
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }
    }

    private void assertQuery(String sql, String... rows) throws SQLException {
        assertEquals(sql, java.util.Arrays.asList(rows).toString(),
                     query(sql).toString());
    }

    /** compares the query with that with all columns in place of the key */
    private void assertSameRows(String sql) throws SQLException {

        for (String key : new String[]{ "k.id", "k.u", "k.id, k.n",
                                        "k.n, k.u", "k.id, k.id + 1" }) {
            List<String> actual   = query(sql.replace("#", key));
            List<String> expected = query(sql.replace("#", COLUMNS));

            if (!sql.contains(" ORDER BY ")) {
                Collections.sort(actual);
                Collections.sort(expected);
            }

            assertEquals(sql.replace("#", key), expected.toString(),
                         actual.toString());
        }
    }

    static final String[] tables = {
        "k", "k JOIN v ON kid = id", "k LEFT JOIN v ON kid = id",
        "v RIGHT JOIN k ON kid = id AND i > 3", "v LEFT JOIN k ON kid = id",
        "v FULL JOIN k ON kid = id", "k, v"
    };

    public void testSelect() throws Exception {

        for (String table : tables) {
            for (String columns : new String[]{
                "k.id, n, s", "n", "n + 1, COUNT(*)", "n + COUNT(*)",
                "s || COUNT(*), n * SUM(id)", "MAX(id), s, d",
                "CASE WHEN COUNT(*) > 2 THEN s ELSE CAST(d AS VARCHAR(10))"
                + " END", "COUNT(*) FILTER (WHERE n > 1), n, SUM(n) + n",
                "COALESCE(n, -1), COALESCE(s, 'x') || COALESCE(n, COUNT(*))",
                "(SELECT COUNT(*) FROM v x WHERE x.i > n), id",
                "(SELECT COUNT(*) FROM v x WHERE x.i > n AND x.t = s),"
                + " COUNT(*)",
                "(SELECT MAX(x.i) + n FROM v x WHERE x.t >= k.s), COUNT(*)",
                "MAX(s) || s", "CASE WHEN n = COUNT(*) THEN 1 ELSE 0 END",
                "CASE WHEN n IS NULL THEN u END"
            }) {
                assertSameRows("SELECT " + columns + " FROM " + table
                               + " GROUP BY #");
                assertSameRows("SELECT DISTINCT " + columns + " FROM " + table
                               + " GROUP BY #");
                assertSameRows("SELECT " + columns + " FROM " + table
                               + " WHERE n > 0 OR s = 's1' GROUP BY #");
            }
        }
    }

    /** a column of the select list was NULL in HAVING, others were refused */
    public void testHaving() throws Exception {

        for (String table : tables) {
            for (String condition : new String[]{
                "n = 2", "n IS NULL", "n + 1 = 3", "n > 1 AND COUNT(*) > 1",
                "COUNT(*) > n", "s IN ('s1', 's2')", "s LIKE 's%1'",
                "n BETWEEN 1 AND 2 OR s IS NULL", "SUM(id) * n > 5",
                "EXISTS (SELECT 1 FROM v x WHERE x.i = n)",
                "NOT EXISTS (SELECT 1 FROM v x WHERE x.i = n AND x.t = s)",
                "n IN (SELECT i FROM v)", "s = (SELECT MAX(t) FROM v x WHERE"
                + " x.i = k.n)", "d = DATE '2020-02-02'", "NOT n = 2"
            }) {
                assertSameRows("SELECT k.id, n FROM " + table
                               + " GROUP BY # HAVING " + condition);
                assertSameRows("SELECT k.id FROM " + table
                               + " GROUP BY # HAVING " + condition);
                assertSameRows("SELECT n, s, COUNT(*) FROM " + table
                               + " GROUP BY # HAVING " + condition);
                assertSameRows("SELECT COUNT(*), MAX(s) FROM " + table
                               + " GROUP BY # HAVING " + condition);
            }
        }

        assertQuery("SELECT id, n FROM k GROUP BY id HAVING n IS NULL ORDER BY"
                    + " id", "4,null", "9,null");
    }

    public void testOrderBy() throws Exception {

        for (String table : tables) {
            for (String order : new String[]{
                "n", "n DESC NULLS LAST", "s, n", "n + COUNT(*)", "-n",
                "COALESCE(s, 'zz') DESC", "COUNT(*) * n",
                "(SELECT COUNT(*) FROM v x WHERE x.i > n)"
            }) {
                assertSameRows("SELECT k.id, COUNT(*) FROM " + table
                               + " GROUP BY # ORDER BY " + order + ", k.id");
                assertSameRows("SELECT k.id, n AS x FROM " + table
                               + " GROUP BY # ORDER BY " + order + ", k.id");
                assertSameRows("SELECT MAX(k.id), s FROM " + table
                               + " GROUP BY # ORDER BY " + order
                               + ", k.id LIMIT 4 OFFSET 2");
            }
        }
    }

    public void testOtherQueries() throws Exception {

        assertSameRows("SELECT x.id, x.n FROM (SELECT k.id, n FROM k GROUP BY #"
                       + " HAVING n > 0) x WHERE x.n < 3");
        assertSameRows("SELECT v.i, (SELECT s || COUNT(*) FROM k WHERE id = i"
                       + " GROUP BY #) FROM v");
        assertSameRows("SELECT n FROM k GROUP BY # UNION SELECT n + 5 FROM k"
                       + " GROUP BY # HAVING s = 's1'");
        assertSameRows("WITH w AS (SELECT n, COUNT(*) AS c FROM k GROUP BY #)"
                       + " SELECT * FROM w x JOIN w y ON x.n = y.n + 1");

        // two tables with keys
        assertQuery("SELECT COUNT(*) FROM (SELECT x.n, y.s, x.n + y.n FROM k x"
                    + " JOIN k y ON x.id = y.id + 1 GROUP BY x.id, y.id) z",
                    "11");
        assertEquals(query("SELECT x.id, y.s, x.n + COUNT(*) FROM k x, k y"
                           + " GROUP BY x.id, x.n, y.id, y.s, y.n HAVING x.n"
                           + " > y.n ORDER BY y.id, x.id").toString(),
                     query("SELECT x.id, y.s, x.n + COUNT(*) FROM k x, k y"
                           + " GROUP BY x.id, y.id HAVING x.n > y.n ORDER BY"
                           + " y.id, x.id").toString());

        // parameters
        for (String key : new String[]{ "id", "id, n, s" }) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT id, n + ? FROM k GROUP BY " + key
                    + " HAVING n = ? ORDER BY n * ?, id")) {
                for (int i = 0; i < 4; i++) {
                    ps.setInt(1, i);
                    ps.setInt(2, i);
                    ps.setInt(3, -1);
                    assertEquals(query("SELECT id, n + " + i + " FROM k WHERE n"
                                       + " = " + i + " ORDER BY id").toString(),
                                 rows(ps.executeQuery()).toString());
                }
            }
        }

        // in statements
        st.execute("CREATE TABLE r(id INT, n INT)");
        assertEquals(12, st.executeUpdate("INSERT INTO r SELECT id, n + COUNT(*)"
                                          + " FROM k GROUP BY id"));
        assertEquals(query("SELECT id, n + 1 FROM k ORDER BY id").toString(),
                     query("SELECT * FROM r ORDER BY id").toString());
        st.execute("CREATE VIEW w AS SELECT id, s, COUNT(*) AS c FROM k GROUP"
                   + " BY id HAVING n = 2");
        assertEquals(query("SELECT id, s, 1 FROM k WHERE n = 2 ORDER BY id")
                     .toString(),
                     query("SELECT * FROM w ORDER BY id").toString());
        st.execute("ALTER TABLE k ADD COLUMN x INT DEFAULT 5 BEFORE n");
        assertEquals(query("SELECT id, s, 1 FROM k WHERE n = 2 ORDER BY id")
                     .toString(),
                     query("SELECT * FROM w ORDER BY id").toString());
    }

    /** the values of these columns are not compared */
    public void testLobAndArray() throws Exception {

        st.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB, b BLOB, r INT"
                   + " ARRAY, m INT)");
        st.execute("INSERT INTO l VALUES (1, 'one', X'01', ARRAY[1, 2], 3),"
                   + " (2, 'two', X'02', ARRAY[3], 4), (3, NULL, NULL, NULL,"
                   + " NULL)");
        assertQuery("SELECT id, c, r, COUNT(*) FROM l GROUP BY id ORDER BY id",
                    "1,one,ARRAY[1,2],1", "2,two,ARRAY[3],1", "3,null,null,1");
        assertQuery("SELECT id, c FROM l GROUP BY id HAVING c = 'two'",
                    "2,two");
        assertQuery("SELECT id, OCTET_LENGTH(b), n FROM (SELECT id, b, m + 1"
                    + " AS n FROM l GROUP BY id HAVING m = 3) x", "1,1,4");
        assertQuery("SELECT id, r[1] + COUNT(*) FROM l GROUP BY id HAVING"
                    + " CARDINALITY(r) > 0 ORDER BY r[1] DESC", "2,4", "1,2");
        assertQuery("SELECT l.id, CHAR_LENGTH(c) + COUNT(*) FROM l, k GROUP BY"
                    + " l.id ORDER BY 1", "1,15", "2,15", "3,null");
    }

    /** more rows than are kept in memory */
    public void testResultMemoryRows() throws Exception {

        st.execute("CREATE TABLE big(id INT PRIMARY KEY, n INT, s"
                   + " VARCHAR(20))");
        st.execute("INSERT INTO big SELECT x, MOD(x, 100), 's' || x FROM"
                   + " UNNEST(SEQUENCE_ARRAY(1, 3000, 1)) z(x)");

        List<String> expected = query("SELECT id, s FROM big WHERE n = 5 ORDER"
                                      + " BY id");

        assertEquals(30, expected.size());

        for (int rows : new int[]{ 0, 50 }) {
            st.execute("SET SESSION RESULT MEMORY ROWS " + rows);
            assertEquals(expected.toString(),
                         query("SELECT id, s FROM big GROUP BY id HAVING n = 5"
                               + " ORDER BY id").toString());
            assertEquals(expected.toString(),
                         query("SELECT id, s FROM big GROUP BY id HAVING n = 5"
                               + " AND COUNT(*) = 1 ORDER BY n, id")
                               .toString());
        }

        st.execute("SET SESSION RESULT MEMORY ROWS 0");
    }

    public void testCompositeKey() throws Exception {

        st.execute("CREATE TABLE c(a INT, b INT, n INT, PRIMARY KEY (a, b))");
        st.execute("INSERT INTO c VALUES (1, 1, 5), (1, 2, 6), (2, 1, 7)");

        assertQuery("SELECT a, b, n + COUNT(*) FROM c GROUP BY b, a HAVING n >"
                    + " 5 ORDER BY n DESC", "2,1,8", "1,2,7");
        assertQuery("SELECT n FROM c GROUP BY a, b HAVING a = 1 ORDER BY 1",
                    "5", "6");
        assertRefused("SELECT a, n FROM c GROUP BY a");
        assertRefused("SELECT b, COUNT(*) FROM c GROUP BY b HAVING n = 5");
    }

    public void testRefused() throws Exception {
        assertRefused("SELECT id, n FROM k GROUP BY n");
        assertRefused("SELECT s FROM k GROUP BY id + 0");
        assertRefused("SELECT COUNT(*) FROM k GROUP BY n HAVING s = 's1'");
        assertRefused("SELECT COUNT(*) FROM k GROUP BY n ORDER BY s");
        assertRefused("SELECT id, i FROM k JOIN v ON id = kid GROUP BY id");
        assertRefused("SELECT id, n FROM k JOIN v ON id = kid GROUP BY kid");
        assertRefused("SELECT id, COUNT(*) FROM k, v GROUP BY id HAVING i = 1");
        assertRefused("SELECT x.id, y.n FROM k x, k y GROUP BY x.id");

        // UNIQUE accepts several rows with NULL
        assertRefused("SELECT w, n FROM k GROUP BY w");
        assertRefused("SELECT w, COUNT(*) FROM k GROUP BY w HAVING n = 1");

        // the key is not known
        assertRefused("SELECT id, n FROM (SELECT * FROM k UNION ALL SELECT *"
                      + " FROM k) x GROUP BY id");
    }

    /** the key is not unique in the versions of the rows */
    public void testSystemVersioned() throws Exception {

        st.execute("CREATE TABLE h(id INT PRIMARY KEY, n INT, s1 TIMESTAMP"
                   + " GENERATED ALWAYS AS ROW START, s2 TIMESTAMP GENERATED"
                   + " ALWAYS AS ROW END, PERIOD FOR SYSTEM_TIME(s1, s2)) WITH"
                   + " SYSTEM VERSIONING");
        st.execute("INSERT INTO h(id, n) VALUES (1, 5), (2, 6)");
        Thread.sleep(20);
        st.execute("UPDATE h SET n = 7 WHERE id = 1");

        assertQuery("SELECT id, n + COUNT(*) FROM h GROUP BY id ORDER BY n",
                    "2,7", "1,8");
        assertQuery("SELECT id, n FROM h FOR SYSTEM_TIME AS OF CURRENT_TIMESTAMP"
                    + " GROUP BY id HAVING n = 7", "1,7");

        String all = " FROM h FOR SYSTEM_TIME FROM TIMESTAMP '2000-01-01"
                     + " 00:00:00' TO TIMESTAMP '9999-01-01 00:00:00' GROUP BY"
                     + " id";

        assertQuery("SELECT id, COUNT(*)" + all + " ORDER BY id", "1,2", "2,1");
        assertRefused("SELECT id, n" + all);
        assertRefused("SELECT id, COUNT(*)" + all + " HAVING n = 5");
        assertRefused("SELECT id, n" + all.replace("FROM TIMESTAMP",
                "BETWEEN TIMESTAMP").replace(" TO ", " AND "));
        assertQuery("SELECT id, n" + all + ", n ORDER BY id, n", "1,5", "1,7",
                                                                 "2,6");
    }

    private void assertRefused(String sql) {

        try {
            query(sql);
        } catch (SQLException e) {
            assertTrue(sql + e, e.getSQLState().matches("4257[346]"));

            return;
        }

        fail(sql);
    }
}
