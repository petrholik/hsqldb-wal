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
 * A condition with a constant part, such as 1 = 1 AND COUNT(*) > 2, is
 * replaced by the other part. The query returns the same rows as the query
 * with the other part only.
 */
@ForSubject(ExpressionLogical.class)
public class ConstantConditionTest extends TestCase {

    /** forms that have the same value as the condition */
    static final String[] forms = {
        "%s", "(1 = 1 AND %s)", "(%s AND 1 = 1)", "(TRUE AND %s)",
        "(%s AND 2 > 1)", "(FALSE OR %s)", "(%s OR FALSE)", "(1 = 0 OR %s)",
        "(%s OR 1 = 0)", "(1 = 1 AND (%s AND 1 = 1))",
        "((1 = 0 OR %1$s) AND (1 = 1 OR %1$s))",
        "(1 = 1 AND 1 = 1 AND %s)", "NOT (1 = 0 OR NOT %s)",
        "(1 = 1 AND (1 = 0 OR (%s AND TRUE)))"
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:constantcondition", "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t(a INT, b INT)");
        st.execute("INSERT INTO t VALUES (1, 1), (2, 1), (3, 2), (NULL, 2),"
                   + " (4, 2), (5, 3), (5, NULL)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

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
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString();
    }

    /** the query with # in the place of the condition */
    private void assertForms(String expected, String sql, String condition)
    throws SQLException {

        for (String form : forms) {
            String text = sql.replace("#", String.format(form, condition));

            assertEquals(text, expected, query(text));
        }
    }

    public void testHaving() throws Exception {
        assertForms("7;", "SELECT COUNT(*) FROM t HAVING #", "COUNT(*) > 2");
        assertForms("", "SELECT COUNT(*) FROM t HAVING #", "COUNT(*) > 7");
        assertForms("20;", "SELECT SUM(a) FROM t HAVING # AND COUNT(*) > 0",
                    "MAX(a) = 5");
        assertForms("1;", "SELECT 1 FROM t HAVING # AND COUNT(*) > 0",
                    "MIN(a) + 1 = 2");
        assertForms("1,2;2,3;",
                    "SELECT b, COUNT(*) FROM t GROUP BY b HAVING # ORDER BY b",
                    "COUNT(*) > 1");
        assertForms("3,1;", "SELECT b, COUNT(*) FROM t GROUP BY b HAVING #",
                    "b = 3");
        assertForms("3,1;", "SELECT b, COUNT(*) FROM t GROUP BY b HAVING # AND"
                    + " #", "b = 3");
    }

    public void testSelect() throws Exception {
        assertForms("TRUE;", "SELECT # AS c FROM t", "COUNT(*) > 2");
        assertForms("TRUE,7;", "SELECT # AS c, COUNT(*) FROM t",
                    "COUNT(*) > 2");
        assertForms("7,1;", "SELECT COUNT(*), CASE WHEN # THEN 1 ELSE 0 END"
                    + " FROM t", "MAX(a) = 5");
        assertForms("null,FALSE;1,TRUE;2,TRUE;3,FALSE;",
                    "SELECT b, # AS c FROM t GROUP BY b ORDER BY b",
                    "COUNT(*) > 1");
        assertForms("FALSE;FALSE;TRUE;null;TRUE;TRUE;TRUE;",
                    "SELECT # AS c FROM t", "a > 2");
        assertForms("3;", "SELECT COUNT(*) FILTER (WHERE #) FROM t", "a < 4");
    }

    public void testOrderBy() throws Exception {
        assertForms("null;1;2;3;4;5;5;", "SELECT a FROM t ORDER BY #, a",
                    "a > 2");
        assertForms("null;3;4;5;5;1;2;", "SELECT a FROM t ORDER BY # DESC, a",
                    "a > 2");
        assertForms("null;FALSE;FALSE;TRUE;TRUE;TRUE;TRUE;",
                    "SELECT # AS c FROM t ORDER BY 1", "a > 2");
        assertForms("null;FALSE;FALSE;TRUE;TRUE;TRUE;TRUE;",
                    "SELECT # AS c FROM t ORDER BY c", "a > 2");
        assertForms("null,1;3,1;1,2;2,3;",
                    "SELECT b, COUNT(*) FROM t GROUP BY b ORDER BY #, b",
                    "COUNT(*) > 1");
        assertForms("1,2;2,3;null,1;3,1;",
                    "SELECT b, COUNT(*) FROM t GROUP BY b ORDER BY # DESC, b",
                    "COUNT(*) > 1");
        assertForms("null;FALSE;TRUE;",
                    "SELECT DISTINCT # AS c FROM t ORDER BY c", "a > 2");
        assertForms("null;FALSE;TRUE;",
                    "SELECT DISTINCT # AS c FROM t ORDER BY #", "a > 2");
        assertForms("null;FALSE;TRUE;",
                    "SELECT # AS c FROM t UNION SELECT FALSE FROM t ORDER BY"
                    + " c", "a > 2");
        assertForms("1,2,3,4,5,5;",
                    "SELECT GROUP_CONCAT(a ORDER BY #, a) FROM t", "a > 2");
        assertForms("5,5,4,3,2,1;",
                    "SELECT GROUP_CONCAT(a ORDER BY # DESC, a DESC) FROM t",
                    "a > 2");
    }

    public void testGroupBy() throws Exception {
        assertForms("null,1;FALSE,2;TRUE,4;",
                    "SELECT # AS c, COUNT(*) FROM t GROUP BY # ORDER BY 1",
                    "a > 2");
        assertForms("null,1;FALSE,2;TRUE,4;",
                    "SELECT # AS c, COUNT(*) FROM t GROUP BY c ORDER BY c",
                    "a > 2");
    }

    public void testWhere() throws Exception {
        assertForms("3;4;5;5;", "SELECT a FROM t WHERE # ORDER BY a", "a > 2");
        assertForms("3;4;5;5;", "SELECT a FROM t WHERE # AND # ORDER BY a",
                    "a > 2");
        assertForms("1,2;2,1;",
                    "SELECT x.a, t.a FROM (VALUES (1), (2)) x(a) JOIN t ON x.a +"
                    + " t.a = 3 AND # ORDER BY 1", "t.a > 0");
        assertForms("3;", "SELECT (SELECT COUNT(*) FROM t WHERE #) FROM"
                    + " (VALUES (1)) x", "a < 4");
    }

    /** the whole condition is a constant */
    public void testConstants() throws Exception {

        for (String condition : new String[]{ "1 = 1 AND 2 = 2",
                                              "COUNT(*) > 100 OR 1 = 1",
                                              "1 = 1 OR COUNT(*) > 100" }) {
            assertEquals("7;", query("SELECT COUNT(*) FROM t HAVING "
                                     + condition));
            assertEquals("1;2;3;null;",
                         query("SELECT b FROM t GROUP BY b HAVING " + condition
                               + " ORDER BY b NULLS LAST"));
            assertEquals("null,TRUE;1,TRUE;2,TRUE;3,TRUE;",
                         query("SELECT b, (" + condition
                               + ") FROM t GROUP BY b ORDER BY (" + condition
                               + "), b"));
        }

        for (String condition : new String[]{ "1 = 1 AND 2 = 1",
                                              "COUNT(*) > 0 AND 1 = 0",
                                              "FALSE AND COUNT(*) > 0" }) {
            assertEquals("", query("SELECT COUNT(*) FROM t HAVING "
                                   + condition));
            assertEquals("", query("SELECT COUNT(a) FROM t HAVING "
                                   + condition));
            assertEquals("", query("SELECT MAX(a) FROM t HAVING "
                                   + condition));
            assertEquals("0;", query("SELECT COUNT(*) FROM (SELECT COUNT(*)"
                                     + " FROM t HAVING " + condition + ") x"));
            assertEquals("", query("SELECT b FROM t GROUP BY b HAVING "
                                   + condition));
        }
    }

    public void testParameters() throws Exception {

        try (java.sql.PreparedStatement ps = connection.prepareStatement(
                "SELECT b FROM t GROUP BY b HAVING 1 = 1 AND COUNT(*) > ?"
                + " ORDER BY (1 = 1 AND COUNT(*) > ?), b")) {
            ps.setInt(1, 0);
            ps.setInt(2, 2);

            StringBuilder sb = new StringBuilder();

            for (int i = 0; i < 2; i++) {
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        sb.append(rs.getString(1)).append(';');
                    }
                }
            }

            assertEquals("null;1;3;2;null;1;3;2;", sb.toString());
        }
    }
}
