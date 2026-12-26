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

import org.hsqldb.testbase.ForSubject;

/**
 * ORDER BY, LIMIT, OFFSET and FETCH after VALUES in a subquery have the same
 * result as for a table with the same rows.
 */
@ForSubject(TableDerived.class)
public class ValuesLimitTest extends TestCase {

    private static final String values = "VALUES (1, 'd'), (3, 'b'), (2, 'c'),"
                                         + " (2, 'a'), (5, NULL), (4, 'b')";
    private static final String[] slices = {
        "", "ORDER BY 1, 2", "ORDER BY 1 DESC, 2 DESC", "ORDER BY c2, c1",
        "LIMIT 1", "LIMIT 0", "LIMIT 6", "LIMIT 99", "LIMIT 2 OFFSET 1",
        "OFFSET 2 ROWS", "OFFSET 9 ROWS", "FETCH 1 ROWS ONLY",
        "FETCH FIRST ROW ONLY", "OFFSET 1 ROWS FETCH 3 ROWS ONLY",
        "ORDER BY 1, 2 LIMIT 3", "ORDER BY 1 DESC, 2 FETCH 2 ROWS ONLY",
        "ORDER BY 2 NULLS LAST, 1 LIMIT 5",
        "ORDER BY 1, 2 OFFSET 2 ROWS FETCH 2 ROWS ONLY",
        "ORDER BY c1 * -1, c2 LIMIT 2"
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:valueslimittest",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE l(c1 INT, c2 CHAR(1))");
        st.execute("INSERT INTO l " + values);
        st.execute("CREATE TABLE t(id INT, x INT)");
        st.execute("INSERT INTO t VALUES (1, 1), (2, 2), (3, 3), (4, 4),"
                   + " (5, 5), (6, 6), (7, NULL)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private String rows(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(i == count
                                                      ? ";"
                                                      : ",");
                }
            }
        } catch (SQLException e) {
            throw new SQLException(sql, e);
        }

        return sb.toString();
    }

    /** # is VALUES or a SELECT of the same rows */
    private void check(String query) throws SQLException {

        for (String slice : slices) {
            assertEquals(query + " " + slice,
                         rows(query.replace("#", "SELECT c1, c2 FROM l "
                                                 + slice)),
                         rows(query.replace("#", values + " " + slice)));
        }
    }

    public void testQueries() throws Exception {

        check("SELECT * FROM (#) q");
        check("SELECT a, b FROM (#) q(a, b)");
        check("SELECT COUNT(*), MIN(a), MAX(b) FROM (#) q(a, b)");
        check("SELECT a FROM (#) q(a, b) WHERE a > 1 ORDER BY a");
        check("SELECT a FROM (#) q(a, b) ORDER BY a LIMIT 2");
        check("SELECT id, a FROM t LEFT JOIN (#) q(a, b) ON a = x"
              + " ORDER BY id, a");
        check("SELECT id, a FROM t JOIN (#) q(a, b) ON a = x ORDER BY id, a");
        check("SELECT q.a, r.a FROM (#) q(a, b), (#) r(a, b)"
              + " ORDER BY 1, 2");
        check("WITH q(a, b) AS (#) SELECT * FROM q");
        check("WITH q(a, b) AS (#) SELECT s.a, r.b FROM q s, q r"
              + " ORDER BY 1, 2");
        check("SELECT * FROM ((#) UNION ALL SELECT 9, 'z' FROM t WHERE id = 1)"
              + " q(a, b) ORDER BY 1, 2");
        check("SELECT * FROM (SELECT * FROM (#) q) r");
        check("(#) UNION SELECT 9, 'z' FROM t ORDER BY 1, 2");
        check("SELECT * FROM t, LATERAL (#) q(a, b) WHERE a = id"
              + " ORDER BY id, b");
    }

    public void testPredicates() throws Exception {

        for (String predicate : new String[]{
            "x IN (SELECT a FROM (#) q(a, b))",
            "x NOT IN (SELECT a FROM (#) q(a, b))", "EXISTS (#)",
            "NOT EXISTS (#)", "UNIQUE (#)", "(x, 'b') IN (#)",
            "(x, 'b') NOT IN (#)", "(x, 'b') = ANY (#)", "(x, 'c') >= ALL (#)",
            "(x, 'b') MATCH (#)", "(x, 'b') MATCH UNIQUE (#)",
            "x = (SELECT MAX(a) FROM (#) q(a, b))"
        }) {
            check("SELECT id, " + predicate + " FROM t ORDER BY id");
            check("SELECT id FROM t WHERE " + predicate + " ORDER BY id");
        }
    }

    /** one column */
    public void testArray() throws Exception {

        for (String slice : new String[]{ "", "ORDER BY 1", "ORDER BY 1 DESC",
                                          "ORDER BY 1 LIMIT 2", "LIMIT 1" }) {
            assertEquals(rows("SELECT ARRAY(SELECT c1 FROM l " + slice
                              + ") FROM t WHERE id = 1"),
                         rows("SELECT ARRAY(VALUES (1), (3), (2), (2), (5), (4) "
                              + slice + ") FROM t WHERE id = 1"));
        }

        assertEquals("[1,3,2];", rows("SELECT JSON_ARRAY(VALUES (1), (3), (2))"
                                      + " FROM t WHERE id = 1"));
        assertEquals("[1,2];", rows("SELECT JSON_ARRAY(VALUES (1), (3), (2)"
                                    + " ORDER BY 1 LIMIT 2) FROM t"
                                    + " WHERE id = 1"));
        assertEquals("1;", rows("SELECT id FROM t WHERE x IN (VALUES (1), (3)"
                                + " LIMIT 1)"));
        assertEquals("1;3;", rows("SELECT id FROM t WHERE x IN (VALUES (1),"
                                  + " (3)) ORDER BY id"));
    }

    /** one row as a value */
    public void testValues() throws Exception {

        assertEquals("7;", rows("SELECT x + (VALUES (5)) FROM t WHERE id = 2"));
        assertEquals("8;", rows("SELECT x + (VALUES (5), (6) ORDER BY 1 DESC"
                                + " LIMIT 1) FROM t WHERE id = 2"));
        assertEquals("null;", rows("SELECT x + (VALUES (5) OFFSET 1 ROWS) FROM t"
                                   + " WHERE id = 2"));
        assertEquals("3;", rows("SELECT id FROM t WHERE x = (VALUES (3))"));
        assertEquals("3;", rows("SELECT id FROM t WHERE (id, x) ="
                                + " (VALUES (3, 3))"));
        assertEquals("4;", rows("SELECT id FROM t WHERE (id, x) ="
                                + " (VALUES (3, 3), (4, 4) OFFSET 1 ROWS)"));
        assertEquals("4;5;6;", rows("SELECT id FROM t WHERE x > (VALUES (3))"
                                    + " ORDER BY id"));

        try {
            st.executeQuery("SELECT id FROM t WHERE x = (VALUES (3), (4))");
            fail();
        } catch (SQLException e) {
            assertEquals("21000", e.getSQLState());
        }

        st.execute("UPDATE t SET x = (VALUES (50)) WHERE id = 5");
        st.execute("UPDATE t SET x = (VALUES (50), (60) OFFSET 1 ROWS)"
                   + " WHERE id = 6");
        assertEquals("50;60;", rows("SELECT x FROM t WHERE id IN (5, 6)"
                                    + " ORDER BY id"));
    }

    public void testStatements() throws Exception {

        for (String slice : slices) {
            String expected = rows("SELECT * FROM l " + slice);
            String query    = values + " " + slice;

            st.execute("CREATE TABLE a AS (SELECT * FROM (" + query
                       + ") q) WITH DATA");
            assertEquals(slice, expected, rows("SELECT * FROM a"));
            st.execute("DELETE FROM a");
            st.execute("INSERT INTO a SELECT * FROM (" + query + ") q");
            assertEquals(slice, expected, rows("SELECT * FROM a"));
            st.execute("CREATE VIEW v(a, b) AS SELECT * FROM (" + query
                       + ") q");
            assertEquals(slice, expected, rows("SELECT * FROM v"));
            st.execute("DROP VIEW v");
            st.execute("CREATE VIEW v(a, b) AS " + query);
            assertEquals(slice, expected, rows("SELECT * FROM v"));
            st.execute("DROP VIEW v");
            st.execute("DELETE FROM a");
            st.execute("MERGE INTO a USING (" + query + ") s(i, j) ON"
                       + " a.c1 = -1 WHEN NOT MATCHED THEN INSERT VALUES"
                       + " (i, j)");
            assertEquals(slice, expected, rows("SELECT * FROM a"));
            st.execute("DROP TABLE a");
        }
    }
}
