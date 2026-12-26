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
 * Each part of a MERGE needs the right of the INSERT, UPDATE or DELETE that
 * does the same, with its columns and its FILTER. Every set of rights is tried
 * with the MERGE and with the statement, which must end in the same way.
 */
@ForSubject(StatementDML.class)
public class MergeRightsTest extends TestCase {

    private static final String MERGE =
        "MERGE INTO t USING x ON t.id = x.a ";
    private static final String MATCHED =
        " WHERE EXISTS (SELECT a FROM x WHERE a = id)";

    // the part of the MERGE and the statement
    private static final String[][] STATEMENTS = {
        { "WHEN MATCHED THEN DELETE", "DELETE FROM t" + MATCHED },
        { "WHEN MATCHED AND v = 2 THEN DELETE",
          "DELETE FROM t" + MATCHED + " AND v = 2" },
        { "WHEN MATCHED THEN UPDATE SET v = v + 1",
          "UPDATE t SET v = v + 1" + MATCHED },
        { "AND t.id IN (2, 3) WHEN MATCHED THEN UPDATE SET v = v + 1",
          "UPDATE t SET v = v + 1" + MATCHED + " AND (id = 2 OR id = 3)" },
        { "WHEN MATCHED THEN UPDATE SET v = v + 9",
          "UPDATE t SET v = v + 9" + MATCHED },
        { "WHEN MATCHED THEN UPDATE SET w = 5, v = 3",
          "UPDATE t SET w = 5, v = 3" + MATCHED },
        { "WHEN NOT MATCHED THEN INSERT VALUES (x.a, x.b, 0)",
          "INSERT INTO t SELECT a, b, 0 FROM x WHERE a > 3" },
        { "WHEN NOT MATCHED THEN INSERT (id, v) VALUES (x.a, x.b)",
          "INSERT INTO t(id, v) SELECT a, b FROM x WHERE a > 3" },
        { "WHEN NOT MATCHED THEN INSERT (id, v) VALUES (x.a, x.b + 9)",
          "INSERT INTO t(id, v) SELECT a, b + 9 FROM x WHERE a > 3" },
        { "WHEN NOT MATCHED THEN INSERT (id) VALUES (x.a)",
          "INSERT INTO t(id) SELECT a FROM x WHERE a > 3" }
    };

    // null is no right
    private static final String[] DELETE = {
        null, "DELETE", "DELETE FILTER (WHERE v < 10)",
        "DELETE FILTER (WHERE id IN (SELECT a FROM x WHERE a < 2))"
    };
    private static final String[] UPDATE = {
        null, "UPDATE", "UPDATE(v)", "UPDATE(w)",
        "UPDATE FILTER (WHERE v < 10)"
    };
    private static final String[] INSERT = {
        null, "INSERT", "INSERT(id, v)", "INSERT(id)",
        "INSERT FILTER (WHERE v < 10)"
    };

    //
    private String url;

    protected void setUp() throws Exception {
        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");
    }

    public void testRights() throws Exception {

        int allowed = 0;
        int refused = 0;
        int number  = 0;

        for (String delete : DELETE) {
            for (String update : UPDATE) {
                for (String insert : INSERT) {
                    url = "jdbc:hsqldb:mem:mergerights" + number++;

                    try (Connection c = DriverManager.getConnection(url, "SA",
                            ""); Statement st = c.createStatement()) {
                        create(st);
                        grant(st, "SELECT", delete, update, insert);

                        for (String[] statement : STATEMENTS) {
                            String expected = execute(statement[1]);

                            assertEquals(delete + ", " + update + ", " + insert
                                         + ": " + statement[0], expected,
                                         execute(MERGE + statement[0]));

                            if (expected.startsWith("42501")) {
                                refused++;
                            } else {
                                allowed++;
                            }
                        }

                        st.execute("SHUTDOWN");
                    }
                }
            }
        }

        assertTrue(allowed + " " + refused, allowed > 300 && refused > 200);
    }

    /** a MERGE with more parts needs all their rights */
    public void testAllParts() throws Exception {

        url = "jdbc:hsqldb:mem:mergerightsall";

        String merge = MERGE + "WHEN MATCHED AND v = 2 THEN DELETE"
                       + " WHEN MATCHED THEN UPDATE SET v = v + 1"
                       + " WHEN NOT MATCHED THEN INSERT (id, v)"
                       + " VALUES (x.a, x.b)";

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            create(st);
            grant(st, "SELECT");

            String[] rights = { "DELETE", "UPDATE(v)", "INSERT(id, v)" };

            for (String right : rights) {
                assertTrue(execute(merge).startsWith("42501"));
                grant(st, right);
            }

            assertEquals("5: 1=2 3=31 4=4 5=5", execute(merge));

            for (String right : rights) {
                st.execute("REVOKE " + right + " ON t FROM r RESTRICT");
                assertTrue(right, execute(merge).startsWith("42501"));
                grant(st, right);
            }

            st.execute("SHUTDOWN");
        }
    }

    private static void create(Statement st) throws SQLException {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT, w INT)");
        st.execute("CREATE TABLE x(a INT PRIMARY KEY, b INT)");
        st.execute("INSERT INTO t VALUES (1, 1, 0), (2, 2, 0), (3, 30, 0)");
        st.execute("INSERT INTO x VALUES (1, 1), (2, 2), (3, 3), (4, 4), (5, 5)");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("CREATE ROLE r");
        st.execute("GRANT r TO u");
        st.execute("GRANT SELECT ON x TO r");
    }

    private static void grant(
            Statement st,
            String... rights)
            throws SQLException {

        StringBuilder list = new StringBuilder();

        for (String right : rights) {
            if (right != null) {
                list.append(list.length() == 0 ? "" : ", ").append(right);
            }
        }

        st.execute("GRANT " + list + " ON t TO r");
    }

    /** the result for the user and the rows, which are then set back */
    private String execute(String sql) throws SQLException {

        StringBuilder result = new StringBuilder();

        try (Connection c = DriverManager.getConnection(url, "U", "u");
                Statement st = c.createStatement()) {
            st.execute("SET SCHEMA PUBLIC");
            c.setAutoCommit(false);

            try {
                result.append(st.executeUpdate(sql));
            } catch (SQLException e) {
                result.append(e.getSQLState());
            }

            result.append(':');

            try (ResultSet rs =
                    st.executeQuery("SELECT id, v FROM t ORDER BY id")) {
                while (rs.next()) {
                    result.append(' ').append(rs.getInt(1)).append('=').append(
                        rs.getString(2));
                }
            }

            c.rollback();
        }

        return result.toString();
    }
}
