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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

/**
 * A user who has rights to some rows of a table only, by GRANT with FILTER,
 * must get the same results as if the table contained only these rows. Each
 * query is executed by such a user, and by the owner with a subquery that
 * returns only the rows of the filter in place of the table.
 */
public class RowFilterTest extends TestCase {

    private static final String url = "jdbc:hsqldb:mem:rowfiltertest";

    private Connection connection;
    private Statement  st;
    private Connection userConnection;
    private Statement  user;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(url, "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE o(id INT PRIMARY KEY, x INT)");
        st.execute("INSERT INTO o VALUES (1, 1), (2, 5), (3, 3), (9, 1)");
        st.execute("CREATE TABLE f(a INT)");
        st.execute("INSERT INTO f VALUES (1)");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("CREATE ROLE r");
        st.execute("GRANT r TO u");
        st.execute("GRANT SELECT ON o TO r");

        userConnection = DriverManager.getConnection(url, "U", "u");
        user           = userConnection.createStatement();
    }

    protected void tearDown() throws Exception {

        userConnection.close();
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    /** # is the table with the filter, and A, B, C are names of its columns */
    private static final String[] queries = {
        "SELECT * FROM #",
        "SELECT q.C, q.A FROM # WHERE q.B > 0 OR q.B IS NULL",
        "SELECT COUNT(B) FROM #",
        "SELECT MAX(A), MIN(A) FROM #",
        "SELECT MAX(A) FROM #",
        "SELECT MIN(A) FROM #",
        "SELECT MAX(B) FROM #",
        "SELECT MIN(B) FROM #",
        "SELECT DISTINCT B FROM #",
        "SELECT B, COUNT(*) FROM # GROUP BY B",
        "SELECT A FROM # ORDER BY A DESC",
        "SELECT A FROM # ORDER BY A DESC LIMIT 1",
        "SELECT A FROM # ORDER BY B, A LIMIT 1 OFFSET 1",
        "SELECT A FROM # WHERE A = 1",
        "SELECT A FROM # WHERE A = 1 OR A = 2",
        "SELECT A FROM # WHERE B = 5 OR B = 1",
        "SELECT A FROM # WHERE A IN (1, 2, 5)",
        "SELECT A FROM # WHERE B IS NULL",
        "SELECT A FROM # WHERE B IS NULL OR B IS NOT NULL",
        "SELECT o.id, q.A FROM o, # WHERE o.x = q.B",
        "SELECT o.id, q.A FROM o LEFT JOIN # ON o.x = q.B",
        "SELECT o.id, q.A FROM # LEFT JOIN o ON o.x = q.C",
        "SELECT o.id, q.A FROM o RIGHT JOIN # ON o.x = q.B",
        "SELECT o.id, q.A FROM o FULL JOIN # ON o.id = q.A"
        + " WHERE o.id = 1 OR q.A > 1",
        "SELECT o.id FROM o WHERE EXISTS (SELECT * FROM # WHERE q.A = o.id)",
        "SELECT o.id FROM o WHERE o.id NOT IN (SELECT A FROM #)",
        "SELECT o.id FROM o WHERE o.id IN (SELECT A FROM #)",
        "SELECT (SELECT MAX(A) FROM # WHERE B >= o.x) FROM o",
        "SELECT A FROM # UNION SELECT id FROM o",
        "SELECT id FROM o EXCEPT SELECT A FROM #",
        "SELECT * FROM (SELECT * FROM #) z",
        "SELECT * FROM (SELECT * FROM # LIMIT 9) z WHERE z.A > 1",
        "WITH z AS (SELECT A FROM #) SELECT * FROM z, z z2",
        "SELECT * FROM o, LATERAL (SELECT A FROM # WHERE B = o.x) z",
        "SELECT * FROM (VALUES (1), (2)) v WHERE 2 = ANY (SELECT A FROM #)",
        "SELECT ARRAY(SELECT A FROM # ORDER BY A) FROM o",
        "SELECT GROUP_CONCAT(A ORDER BY A) FROM #"
    };

    private static final String[] counts = {
        "SELECT COUNT(*) FROM #",
        "SELECT COUNT(1) FROM #",
        "SELECT COUNT(A) FROM #",
        "SELECT COUNT(DISTINCT A) FROM #",
        "SELECT COUNT(*) FROM # WHERE A > 1",
        "SELECT COUNT(*) FROM #, o",
        "SELECT COUNT(*) + 1 FROM #",
        "SELECT COUNT(*), MAX(A) FROM #",
        "SELECT COUNT(*) FROM # HAVING COUNT(*) < 6",
        "SELECT (SELECT COUNT(*) FROM #) FROM o",
        "SELECT * FROM o WHERE id = (SELECT COUNT(*) FROM #)",
        "SELECT * FROM (SELECT COUNT(*) AS n FROM #) z",
        "SELECT COUNT(*) FROM # UNION ALL SELECT id FROM o"
    };

    /** the ways to name a table and its columns in a query */
    private static final String[] references = {
        "", " q", " q(id, x, y)", " q(x, id, y)", " q(y, x, id)", " q(a, b, c)",
        " AS q(x, y, a)"
    };

    /**
     * The names in the filter are those of the table, also when the query uses
     * them for other columns or for other tables.
     */
    public void testNames() throws Exception {

        checkFilter("x = 1", queries);
        checkFilter("t.x = 1", queries);
        checkFilter("(id > 0 AND t.x = 1) OR y = 9 AND x = 0", queries);
        checkFilter("CASE WHEN x IS NULL THEN FALSE ELSE t.x = y AND y < 9 END", queries);
    }

    /** COUNT(*) without a condition is the number of rows of the table */
    public void testCount() throws Exception {
        checkFilter("t.x = 1", counts);
    }

    private int tables;

    private void checkFilter(String filter,
                             String[] sqls) throws SQLException {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            String name = "t" + tables++;

            st.execute("CREATE " + type + " TABLE " + name
                       + "(id INT PRIMARY KEY, x INT, y INT)");
            st.execute("CREATE INDEX i" + name + " ON " + name + "(x)");
            st.execute("INSERT INTO " + name + " VALUES (1, 5, 1), (2, 1, 1),"
                       + " (5, 2, 1), (6, NULL, 3), (7, 1, 1), (9, 9, 9)");
            st.execute("GRANT SELECT ON " + name + " FILTER (WHERE "
                       + filter.replace("t.", name + ".") + ") TO r");
            assertEquals("[[2, 1, 1], [7, 1, 1]]",
                         query(user, "SELECT * FROM " + name).toString());

            for (String reference : references) {
                checkQueries(name, reference, sqls);
            }
        }
    }

    private void checkQueries(String name, String reference,
                              String[] sqls) throws SQLException {

        String   alias = reference.isEmpty() ? name : "q";
        int      list  = reference.indexOf('(');
        String[] names = (list == -1 ? "id, x, y"
                                     : reference.substring(list + 1,
                                         reference.length() - 1)).split(", ");
        String filtered = "(SELECT * FROM " + name + " WHERE id IN (2, 7)) "
                          + alias
                          + (list == -1 ? "" : reference.substring(list));

        for (String sql : sqls) {
            sql = sql.replace("q.", alias + ".").replaceAll("\\bA\\b", names[0])
                     .replaceAll("\\bB\\b", names[1])
                     .replaceAll("\\bC\\b", names[2]);

            String userSql = sql.replace("#", name + reference);

            assertEquals(userSql,
                         query(st, sql.replace("#", filtered)).toString(),
                         query(user, userSql).toString());
        }
    }

    private static List<String> query(Statement st,
                                      String sql) throws SQLException {

        List<String> rows = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(sql)) {
            Object[] row = new Object[rs.getMetaData().getColumnCount()];

            while (rs.next()) {
                for (int i = 0; i < row.length; i++) {
                    row[i] = rs.getObject(i + 1);

                    if (row[i] instanceof java.sql.Array) {
                        row[i] = Arrays.toString(
                            (Object[]) ((java.sql.Array) row[i]).getArray());
                    }
                }

                rows.add(Arrays.toString(row));
            }
        } catch (SQLException e) {
            throw new SQLException(sql + ": " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        Collections.sort(rows);

        return rows;
    }
}
