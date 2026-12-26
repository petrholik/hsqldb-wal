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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The values of MERGE are only those of the rows that it changes.
 */
@ForSubject(StatementDML.class)
public class MergeValuesTest extends TestCase {

    private Connection c;
    private Statement  st;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        c  = DriverManager.getConnection("jdbc:hsqldb:mem:mergevalues", "SA",
                                         "");
        st = c.createStatement();

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT)");
        st.execute("CREATE TABLE x(a INT, b INT)");
        st.execute("INSERT INTO t VALUES (1, 1), (2, 2)");
        st.execute("INSERT INTO x VALUES (1, 0), (2, 5), (3, 0), (4, 5)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        c.close();
        super.tearDown();
    }

    /** the values of a row that is not inserted are not evaluated */
    public void testInsertCondition() throws Exception {

        String merge = "MERGE INTO t USING x ON t.id = x.a"
                       + " WHEN NOT MATCHED AND x.b <> 0 THEN INSERT VALUES ";

        assertEquals("1", execute(merge + "(x.a, 10 / x.b)"));
        assertEquals("1=1 2=2 4=2 ", rows());

        // a sequence has no gaps
        st.execute("CREATE SEQUENCE s");
        st.execute("INSERT INTO x VALUES (5, 0), (6, 1), (7, 0), (8, 1)");
        assertEquals("2", execute(merge + "(x.a, NEXT VALUE FOR s)"));
        assertEquals("1=1 2=2 4=2 6=0 8=1 ", rows());
        assertEquals("2", value("VALUES NEXT VALUE FOR s"));
        st.execute("INSERT INTO x VALUES (10, 1), (11, 0)");

        assertEquals("6", execute(
            "MERGE INTO t USING x ON t.id = x.a"
            + " WHEN MATCHED THEN UPDATE SET v = v + 100"
            + " WHEN NOT MATCHED AND x.a = 10 THEN INSERT"
            + " VALUES (x.a, 7 / (11 - x.a))"));
        assertEquals("1=101 2=102 4=102 6=100 8=101 10=7 ", rows());
        assertEquals("0", execute(
            "MERGE INTO t USING x ON t.id = x.a"
            + " WHEN NOT MATCHED AND FALSE THEN INSERT"
            + " VALUES (x.a, 1 / (x.a - x.a))"));
    }

    /** an error of a matched row is reported as in the other statements */
    public void testErrors() throws Exception {

        String merge = "MERGE INTO t USING x ON t.id = x.a WHEN MATCHED ";

        // the row 1 has b = 0
        String[][] errors = {
            { "THEN UPDATE SET v = 10 / x.b", "22012" },
            { "AND 10 / x.b = 2 THEN UPDATE SET v = 7", "22012" },
            { "AND 10 / x.b = 2 THEN DELETE", "22012" },
            { "THEN UPDATE SET v = CAST('a' || x.b AS INT)", "22018" },
            { "THEN UPDATE SET v = x.b + 2147483647", "22003" },
            { "THEN UPDATE SET v = (SELECT a FROM x)", "21000" },
            { "THEN UPDATE SET id = 7", "23505" },
            { "THEN UPDATE SET id = NULL", "23502" },
            { "THEN UPDATE SET v = f(x.b)", "45000" }
        };

        st.execute("CREATE FUNCTION f(a INT) RETURNS INT BEGIN ATOMIC"
                   + " IF a = 5 THEN SIGNAL SQLSTATE '45000'"
                   + " SET MESSAGE_TEXT = 'five'; END IF; RETURN a; END");

        for (String[] error : errors) {
            assertEquals(error[0], error[1], execute(merge + error[0]));
            assertEquals(error[0], "1=1 2=2 ", rows());

            // the connection can go on
            assertEquals("1", execute(merge + "AND id = 2 THEN UPDATE SET v = 2"));
        }

        // a row can not be changed in two ways, but twice in the same way
        st.execute("INSERT INTO x VALUES (2, 6)");
        assertEquals("21000", execute(merge + "THEN UPDATE SET v = x.b"));
        assertEquals("21000", execute(merge + "AND x.b = 5 THEN UPDATE SET v = 7"
                                      + " WHEN MATCHED THEN DELETE"));
        assertEquals("21000", execute(merge + "AND x.b = 5 THEN DELETE"
                                      + " WHEN MATCHED THEN UPDATE SET v = 7"));
        assertEquals("1=1 2=2 ", rows());
        assertEquals("2", execute(merge + "THEN UPDATE SET v = 9"));
        assertEquals("1=9 2=9 ", rows());
        assertEquals("2", execute(merge + "THEN DELETE"));
        assertEquals("", rows());
    }

    /** a timeout in the values */
    public void testStoppedStatement() throws Exception {

        st.execute("INSERT INTO t SELECT a, a FROM"
                   + " UNNEST(SEQUENCE_ARRAY(10, 3000, 1)) s(a)");
        st.setQueryTimeout(1);

        long start = System.currentTimeMillis();

        try {
            st.executeUpdate("MERGE INTO t USING x ON t.id = x.a"
                             + " WHEN MATCHED THEN UPDATE SET v ="
                             + " (SELECT COUNT(*) FROM t a, t b"
                             + " WHERE a.v + b.v < x.a)");
            fail("not stopped");
        } catch (SQLException e) {
            assertEquals("40502", e.getSQLState());
        }

        assertTrue(System.currentTimeMillis() - start < 20000);
    }

    private String execute(String sql) {

        try {
            return "" + st.executeUpdate(sql);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private String value(String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());

            return rs.getString(1);
        }
    }

    private String rows() throws SQLException {

        StringBuilder rows = new StringBuilder();

        try (ResultSet rs = st.executeQuery("SELECT * FROM t ORDER BY id")) {
            while (rs.next()) {
                rows.append(rs.getString(1)).append('=').append(
                    rs.getString(2)).append(' ');
            }
        }

        return rows.toString();
    }
}
