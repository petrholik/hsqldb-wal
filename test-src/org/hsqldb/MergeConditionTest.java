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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The rows of the source that match no row of the target are inserted by MERGE,
 * whatever the condition is. The results are compared with those of INSERT,
 * UPDATE and DELETE statements that have the condition in EXISTS.
 */
@ForSubject(StatementDML.class)
public class MergeConditionTest extends TestCase {

    // conditions for the target, the source, both or none
    private static final String[] CONDITIONS = {
        "TRUE", "FALSE", "1 = 0", "CAST(NULL AS BOOLEAN)", "t.id = x.a",
        "t.v = x.b", "t.id < x.a", "t.id BETWEEN x.a AND x.b", "t.id = 2",
        "t.id IN (1, 2)", "t.id IN (x.a, x.b)", "t.v IS NULL", "t.v > 15",
        "t.id IN (SELECT a FROM x)", "x.a = 2", "x.a IS NULL", "x.b > 15",
        "x.a IN (2, 5)", "x.a NOT IN (SELECT id FROM t WHERE id > 2)",
        "EXISTS (SELECT a FROM x y WHERE y.a = t.id AND y.b = x.b)"
    };
    private static final String[] SOURCES = {
        "x", "(SELECT a, b FROM x WHERE a IS NOT NULL) x",
        "(VALUES (1, 10), (2, 99), (5, 50), (NULL, 20)) x(a, b)"
    };
    private static final String[] INDEXES = {
        null, "CREATE INDEX i ON t(v, id)", "CREATE INDEX i ON x(a, b)"
    };

    protected void setUp() throws Exception {
        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");
    }

    /** each condition alone and with every other one */
    public void testConditions() throws Exception {

        ExecutorService  threads = Executors.newFixedThreadPool(6);
        List<Future<?>> results = new ArrayList<>();

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            for (String index : INDEXES) {
                results.add(threads.submit(() -> {
                    checkConditions(type, index);

                    return null;
                }));
            }
        }

        threads.shutdown();

        for (Future<?> result : results) {
            result.get();
        }
    }

    private static void checkConditions(
            String type,
            String index)
            throws SQLException {

        String url = "jdbc:hsqldb:mem:mergecondition" + type
                     + (index == null ? "" : index.replaceAll("\\W", ""));

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            st.execute("CREATE " + type
                       + " TABLE t(id INT PRIMARY KEY, v INT)");
            st.execute("CREATE " + type + " TABLE x(a INT, b INT)");
            st.execute("INSERT INTO t VALUES (1, 10), (2, 20), (3, NULL),"
                       + " (4, 40)");
            st.execute("INSERT INTO x VALUES (1, 10), (2, 99), (5, 50),"
                       + " (NULL, 20), (4, NULL)");

            if (index != null) {
                st.execute(index);
            }

            c.setAutoCommit(false);

            for (String source : SOURCES) {
                for (String first : CONDITIONS) {
                    checkCondition(st, source, first);

                    for (String second : CONDITIONS) {
                        checkCondition(st, source,
                                       first + " AND " + second);

                        if (index == null) {
                            checkCondition(st, source,
                                           first + " OR " + second);
                        }
                    }
                }
            }

            // no row of the target
            st.execute("DELETE FROM t");
            c.commit();

            for (String condition : CONDITIONS) {
                checkMerge(st, SOURCES[0], condition, "");
            }

            st.execute("SHUTDOWN");
        }
    }

    private static void checkCondition(
            Statement st,
            String source,
            String condition)
            throws SQLException {
        checkMerge(st, source, condition, "");
        checkMerge(st, source, condition, "DELETE");
        checkMerge(st, source, condition, "UPDATE SET v = -1");
    }

    private static void checkMerge(
            Statement st,
            String source,
            String condition,
            String matched)
            throws SQLException {

        String merge = "MERGE INTO t USING " + source + " ON " + condition
                       + (matched.isEmpty()
                          ? ""
                          : " WHEN MATCHED THEN " + matched)
                       + " WHEN NOT MATCHED THEN INSERT"
                       + " VALUES (COALESCE(x.a, 0) + 100, x.b)";

        // the same with other statements
        st.execute("DECLARE LOCAL TEMPORARY TABLE n AS (SELECT"
                   + " COALESCE(x.a, 0) + 100 AS i, x.b AS v FROM " + source
                   + " WHERE NOT EXISTS (SELECT 1 FROM t WHERE " + condition
                   + ")) WITH DATA ON COMMIT PRESERVE ROWS");

        int count = 0;

        if (!matched.isEmpty()) {
            count = st.executeUpdate((matched.equals("DELETE")
                                      ? "DELETE FROM t"
                                      : "UPDATE t SET v = -1")
                                     + " WHERE EXISTS (SELECT 1 FROM " + source
                                     + " WHERE " + condition + ")");
        }

        count += st.executeUpdate("INSERT INTO t SELECT i, v FROM session.n");

        String expected = count + ": " + rows(st);

        st.getConnection().rollback();
        st.execute("DROP TABLE session.n");

        String actual = st.executeUpdate(merge) + ": " + rows(st);

        st.getConnection().rollback();
        assertEquals(merge, expected, actual);

        // without the insert
        if (!matched.isEmpty()) {
            merge  = merge.substring(0, merge.indexOf(" WHEN NOT MATCHED"));
            actual = st.executeUpdate(merge) + ": " + rows(st);

            st.getConnection().rollback();

            StringBuilder changed = new StringBuilder();
            int           n       = 0;

            for (String row :
                    expected.substring(expected.indexOf(' ') + 1).split(" ")) {
                if (row.length() < 3 || row.indexOf('=') < 3) {
                    changed.append(row).append(row.isEmpty() ? "" : " ");
                } else {
                    n++;
                }
            }

            assertEquals(merge, (count - n) + ": " + changed, actual);
        }
    }

    private static String rows(Statement st) throws SQLException {

        StringBuilder rows = new StringBuilder();

        try (ResultSet rs = st.executeQuery("SELECT * FROM t ORDER BY id")) {
            while (rs.next()) {
                rows.append(rs.getString(1)).append('=').append(
                    rs.getString(2)).append(' ');
            }
        }

        return rows.toString();
    }

    /** the example of the ticket 1727 of HSQLDB */
    public void testInsertAll() throws Exception {

        try (Connection c = DriverManager.getConnection(
                "jdbc:hsqldb:mem:mergecondition1727", "SA", "");
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE t(id INT IDENTITY, a INT)");
            assertEquals(2, st.executeUpdate(
                "MERGE INTO t USING (VALUES (1), (2)) x(a) ON FALSE"
                + " WHEN NOT MATCHED THEN INSERT (a) VALUES (x.a)"));
            assertEquals("0=1 1=2 ", rows(st));

            // a parameter in the condition of the source
            try (PreparedStatement ps = c.prepareStatement(
                    "MERGE INTO t USING (VALUES (1), (2), (3)) x(a)"
                    + " ON t.a = x.a AND x.a > ?"
                    + " WHEN MATCHED THEN UPDATE SET a = t.a * 10"
                    + " WHEN NOT MATCHED THEN INSERT (a) VALUES (x.a)")) {
                ps.setInt(1, 1);
                assertEquals(3, ps.executeUpdate());
                assertEquals("0=1 1=20 2=1 3=3 ", rows(st));
                ps.setInt(1, 9);
                assertEquals(3, ps.executeUpdate());
                assertEquals("0=1 1=20 2=1 3=3 4=1 5=2 6=3 ", rows(st));
            }

            st.execute("SHUTDOWN");
        }
    }
}
