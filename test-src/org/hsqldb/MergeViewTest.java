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
 * MERGE through a view changes the rows of its table as INSERT, UPDATE and
 * DELETE do.
 */
@ForSubject(StatementDML.class)
public class MergeViewTest extends TestCase {

    // the name, and those of the columns of t in it
    private static final String[][] VIEWS = {
        { "same", "id", "v", "CREATE VIEW same AS SELECT * FROM t" },
        { "part", "id", "v", "CREATE VIEW part AS SELECT id, v FROM t" },
        { "swapped", "id", "v", "CREATE VIEW swapped AS SELECT v, id FROM t" },
        { "renamed", "v", "id",
          "CREATE VIEW renamed(v, id) AS SELECT id, v FROM t" },
        { "filter", "i", "y",
          "CREATE VIEW filter(y, w, i) AS SELECT v, w, id FROM t"
          + " WHERE v < 25" },
        { "checked", "i", "y",
          "CREATE VIEW checked(y, i) AS SELECT v, id FROM t WHERE v < 25"
          + " WITH CHECK OPTION" },
        { "nested", "k", "z",
          "CREATE VIEW nested(k, z) AS SELECT i, y FROM filter WHERE i < 9" },
        { "nestedchecked", "k", "z",
          "CREATE VIEW nestedchecked(k, z) AS SELECT i, y FROM filter"
          + " WHERE i < 9 WITH CASCADED CHECK OPTION" },
        { "subquery", "id", "v",
          "CREATE VIEW subquery AS SELECT w, id, v FROM t"
          + " WHERE id IN (SELECT a FROM x WHERE b < 90)" }
    };

    // %i and %v are the columns, %t is the view
    private static final String[] CONDITIONS = {
        "%t.%i = x.a", "%t.%i = x.a AND %t.%v < 15", "%t.%i = x.a AND x.b > 5",
        "%t.%i = x.a AND %t.%i IN (1, 3)", "FALSE", "%t.%v = x.b"
    };
    private static final String[][] CHANGES = {
        null, { "DELETE", "DELETE FROM %t" },
        { "UPDATE SET %v = 21", "UPDATE %t SET %v = 21" },
        { "UPDATE SET %v = 90", "UPDATE %t SET %v = 90" },
        { "UPDATE SET %v = %t.%v + %t.%i",
          "UPDATE %t SET %v = %t.%v + %t.%i" },
        { "UPDATE SET %i = %t.%i + 20, %v = 3",
          "UPDATE %t SET %i = %t.%i + 20, %v = 3" },
        { "UPDATE SET %v = x.b",
          "UPDATE %t SET %v = (SELECT MAX(x.b) FROM x WHERE %c)" }
    };
    private static final String[] INSERTS = {
        null, "(%i, %v) VALUES (x.a, x.b)", "(%v, %i) VALUES (x.b, x.a + 10)",
        "(%i) VALUES (x.a + 10)"
    };

    //
    private Connection c;
    private Statement  st;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        c  = DriverManager.getConnection("jdbc:hsqldb:mem:mergeview", "SA", "");
        st = c.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        c.close();
        super.tearDown();
    }

    public void testSameAsStatements() throws Exception {

        int changed = 0;
        int errors  = 0;

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            st.execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, v INT,"
                       + " w INT DEFAULT 7)");
            st.execute("CREATE TABLE x(a INT, b INT)");
            st.execute("INSERT INTO t VALUES (1, 10, 1), (2, 20, 2),"
                       + " (3, 30, 3), (4, 5, 4)");
            st.execute("INSERT INTO x VALUES (1, 10), (2, 4), (3, 99), (5, 5),"
                       + " (6, 60)");

            for (String[] view : VIEWS) {
                st.execute(view[3]);
            }

            c.setAutoCommit(false);

            for (String[] view : VIEWS) {
                for (String condition : CONDITIONS) {
                    for (String[] change : CHANGES) {
                        for (String insert : INSERTS) {
                            if (change == null && insert == null) {
                                continue;
                            }

                            String result = checkMerge(view, condition, change,
                                                       insert);

                            if (Character.isDigit(result.charAt(0))) {
                                changed++;
                            } else {
                                errors++;
                            }
                        }
                    }
                }
            }

            c.setAutoCommit(true);
            st.execute("DROP TABLE t CASCADE");
            st.execute("DROP TABLE x");
        }

        assertTrue(changed + " " + errors, changed > 1500 && errors > 500);
    }

    private String checkMerge(
            String[] view,
            String condition,
            String[] change,
            String insert)
            throws SQLException {

        String merge = "MERGE INTO %t USING x ON " + condition
                       + (change == null
                          ? ""
                          : " WHEN MATCHED THEN " + change[0])
                       + (insert == null
                          ? ""
                          : " WHEN NOT MATCHED THEN INSERT " + insert);

        merge     = replace(merge, view);
        condition = replace(condition, view);

        String expected = "";
        int    count    = 0;

        try {
            if (insert != null) {
                st.execute("DECLARE LOCAL TEMPORARY TABLE n AS (SELECT * FROM x"
                           + " WHERE NOT EXISTS (SELECT 1 FROM " + view[0]
                           + " WHERE " + condition
                           + ")) WITH DATA ON COMMIT PRESERVE ROWS");
            }

            if (change != null) {
                count += st.executeUpdate(replace(change[1], view).replace("%c",
                                                  condition)
                                          + " WHERE EXISTS (SELECT 1 FROM x"
                                          + " WHERE " + condition + ")");
            }

            if (insert != null) {
                count += st.executeUpdate(
                    "INSERT INTO " + view[0] + " "
                    + replace(insert, view).replace("VALUES (", "SELECT ")
                                           .replaceAll("\\)$", "")
                    + " FROM session.n x");
            }

            expected = count + ": " + rows();
        } catch (SQLException e) {
            expected = "error " + e.getSQLState();
        }

        c.rollback();

        if (insert != null) {
            st.execute("DROP TABLE session.n");
        }

        String before = rows();
        String actual;

        try {
            actual = st.executeUpdate(merge) + ": " + rows();
        } catch (SQLException e) {
            actual = "error " + e.getSQLState();

            assertEquals(merge, before, rows());
        }

        c.rollback();
        assertEquals(merge, expected, actual);

        return actual;
    }

    private static String replace(String sql, String[] view) {
        return sql.replace("%t", view[0]).replace("%i", view[1]).replace("%v",
                           view[2]);
    }

    private String rows() throws SQLException {

        StringBuilder rows = new StringBuilder();

        try (ResultSet rs = st.executeQuery("SELECT * FROM t ORDER BY id")) {
            while (rs.next()) {
                rows.append(rs.getString(1)).append('=').append(
                    rs.getString(2)).append(',').append(
                    rs.getString(3)).append(' ');
            }
        }

        return rows.toString();
    }

    /** the view with an alias, as the source, and the same view in both */
    public void testNames() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT, w INT)");
        st.execute("CREATE VIEW q(y, i) AS SELECT v, id FROM t");
        st.execute("INSERT INTO t VALUES (1, 10, 0), (2, 20, 0), (3, 30, 0)");
        assertEquals(1, st.executeUpdate(
            "MERGE INTO q AS z USING (VALUES (1), (2)) x(a) ON z.i = x.a"
            + " WHEN MATCHED AND z.y > 15 THEN UPDATE SET y = z.y + x.a"));
        assertEquals("1=10,0 2=22,0 3=30,0 ", rows());
        assertEquals(3, st.executeUpdate(
            "MERGE INTO q USING q AS s ON q.i = s.i + 1"
            + " WHEN MATCHED THEN UPDATE SET y = s.y"
            + " WHEN NOT MATCHED THEN INSERT VALUES (s.y, s.i + 1)"));
        assertEquals("1=10,0 2=10,0 3=22,0 4=30,null ", rows());
        assertEquals(4, st.executeUpdate(
            "MERGE INTO t USING q ON t.id = q.i"
            + " WHEN MATCHED THEN UPDATE SET w = q.y"));
        assertEquals("1=10,10 2=10,10 3=22,22 4=30,30 ", rows());
    }

    public void testGeneratedColumn() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT,"
                   + " w INT GENERATED ALWAYS AS (v * 2))");
        st.execute("CREATE VIEW a(z, y, i) AS SELECT w, v, id FROM t");
        st.execute("INSERT INTO t(id, v) VALUES (1, 10)");

        String merge = "MERGE INTO a USING (VALUES (1), (2)) x(b) ON a.i = x.b ";

        assertEquals("42513",
                     execute(merge + "WHEN MATCHED THEN UPDATE SET z = 1"));
        assertEquals("42513", execute(
            merge + "WHEN MATCHED THEN UPDATE SET y = 1, z = 1"));
        assertEquals("2", execute(
            merge + "WHEN MATCHED AND z = 20 THEN UPDATE SET y = a.z + 1"
            + " WHEN NOT MATCHED THEN INSERT (y, i) VALUES (x.b, x.b)"));
        assertEquals("1=21,42 2=2,4 ", rows());
    }

    /** the rights to the view are needed, not those to its table */
    public void testRights() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT, w INT)");
        st.execute("CREATE VIEW a(z, y, i) AS SELECT w, v, id FROM t");
        st.execute("INSERT INTO t VALUES (1, 10, 5)");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("GRANT SELECT (i, y), UPDATE (y), INSERT (i, y) ON a TO u");

        String merge  = "MERGE INTO a USING (VALUES (1), (2)) x(b) ON a.i = x.b ";
        String update = "WHEN MATCHED THEN UPDATE SET y = a.y + 1";
        String insert = " WHEN NOT MATCHED THEN INSERT (i, y) VALUES (x.b, 7)";

        try (Connection user = DriverManager.getConnection(
                "jdbc:hsqldb:mem:mergeview", "U", "u")) {
            Statement admin = st;

            st = user.createStatement();

            assertEquals("42501", execute(merge + "WHEN MATCHED THEN DELETE"));
            assertEquals("42501", execute(merge + update.replace("SET y",
                    "SET z")));
            assertEquals("42501", execute(merge + update.replace("a.y", "a.z")));
            assertEquals("42501", execute(merge.replace("a.i", "a.z") + update));
            assertEquals("42501", execute(
                merge + "WHEN NOT MATCHED THEN INSERT (i, z) VALUES (x.b, 7)"));
            assertEquals("42501", execute(merge.replace("INTO a", "INTO t a")
                    .replace("a.i", "a.id") + insert.replace("i, y",
                                                "id, v")));
            assertEquals("2", execute(merge + update + insert));

            st = admin;
        }

        assertEquals("1=11,5 2=7,null ", rows());
    }

    /** a view that has no column for a needed value can not be merged into */
    public void testNotUpdatable() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT NOT NULL, w INT)");
        st.execute("INSERT INTO t VALUES (1, 10, 0)");

        String[] views = {
            "SELECT id, w FROM t", "SELECT DISTINCT id, v FROM t",
            "SELECT id, v + 1 FROM t", "SELECT id, MAX(v) FROM t GROUP BY id",
            "SELECT t.id, t.v FROM t JOIN t u ON t.id = u.id",
            "SELECT id, v FROM t UNION SELECT id, w FROM t"
        };

        for (String view : views) {
            st.execute("CREATE VIEW a(i, y) AS " + view);

            try {
                st.executeUpdate("MERGE INTO a USING (VALUES (1), (2)) x(b)"
                                 + " ON a.i = x.b WHEN MATCHED THEN DELETE");
                fail(view);
            } catch (SQLException e) {
                assertEquals(view, "42545", e.getSQLState());
            }

            st.execute("DROP VIEW a");
        }

        assertEquals("1=10,0 ", rows());
    }

    public void testInsteadOfTriggers() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT, w INT)");
        st.execute("INSERT INTO t VALUES (1, 10, 0), (2, 20, 0)");
        st.execute("CREATE TABLE log(i INT IDENTITY, s VARCHAR(99))");
        st.execute("CREATE VIEW a(y, i) AS SELECT v, id FROM t");

        String x      = " USING (VALUES (1), (5)) x(b) ON a.i = x.b ";
        String update = "WHEN MATCHED THEN UPDATE SET y = a.y + 1";
        String delete = "WHEN MATCHED THEN DELETE";
        String insert = " WHEN NOT MATCHED THEN INSERT (i) VALUES (x.b)";

        // a trigger for one action only
        st.execute("CREATE TRIGGER d INSTEAD OF DELETE ON a REFERENCING OLD ROW"
                   + " AS o FOR EACH ROW INSERT INTO log(s)"
                   + " VALUES ('d' || o.i || ' ' || o.y)");
        assertEquals("42545", execute("MERGE INTO a" + x + delete));
        assertEquals("2", execute("MERGE INTO a" + x + update + insert));
        assertEquals("1=11,0 2=20,0 5=null,null ", rows());
        st.execute("DELETE FROM t WHERE id = 5");
        st.execute("CREATE TRIGGER u INSTEAD OF UPDATE ON a REFERENCING OLD ROW"
                   + " AS o NEW ROW AS n FOR EACH ROW INSERT INTO log(s)"
                   + " VALUES ('u' || o.i || ' ' || o.y || '>' || n.y)");
        assertEquals("42545", execute("MERGE INTO a" + x + update));
        st.execute("CREATE TRIGGER i INSTEAD OF INSERT ON a REFERENCING NEW ROW"
                   + " AS n FOR EACH ROW INSERT INTO log(s)"
                   + " VALUES ('i' || n.i || ' ' || COALESCE(n.y, 0))");
        assertEquals("1", execute("MERGE INTO a" + x + update));
        assertEquals("2", execute("MERGE INTO a" + x + delete + insert));
        assertEquals("1=11,0 2=20,0 ", rows());

        StringBuilder log = new StringBuilder();

        try (ResultSet rs = st.executeQuery("SELECT s FROM log ORDER BY i")) {
            while (rs.next()) {
                log.append(rs.getString(1)).append("; ");
            }
        }

        assertEquals("u1 11>12; d1 11; i5 0; ", log.toString());
        st.execute("DROP TRIGGER d");
        assertEquals("42545", execute("MERGE INTO a" + x + delete));
    }

    private String execute(String sql) {

        try {
            return "" + st.executeUpdate(sql);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }
}
