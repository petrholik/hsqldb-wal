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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The result of a statement and its locks do not depend on the length of the
 * name of a view, nor on spaces in the statement.
 */
@ForSubject(ParserDQL.class)
public class ViewNameLengthTest extends TestCase {

    private static final int LENGTHS = 64;

    // # is the name of the view, the tables follow
    private static final String[][] VIEWS = {
        { "SELECT w, id, v FROM t", "T" },
        { "SELECT w, id, v FROM t WHERE id IN (SELECT a FROM x WHERE b < 90)",
          "T", "X" },
        { "SELECT t.w, t.id, t.v FROM t JOIN x ON (t.id = x.a)"
          + " WHERE (x.b < 90)", "T", "X" },
        { "WITH q AS (SELECT * FROM t WHERE id IN (1, 2, 3))"
          + " SELECT q.w, q.id, q.v FROM q JOIN q r ON (q.id = r.id)", "T" },
        { "SELECT * FROM (SELECT w, id, v FROM t WHERE (id) IN (1, 2)"
          + " UNION SELECT y.b, y.a, y.b FROM y) z", "T", "Y" }
    };

    // the tables that are used here follow
    private static final String[][] QUERIES = {
        { "SELECT id FROM # WHERE id IN (1, 3)" },
        { "SELECT id FROM # WHERE (id, v) IN ((1, 10), (3, 30))" },
        { "SELECT id FROM # WHERE EXISTS (SELECT 1 FROM x WHERE #.id IN (1, 3))",
          "X" },
        { "SELECT id FROM # WHERE EXISTS (SELECT 1 FROM x WHERE (x.a = #.id)"
          + " AND (x.b < 9))", "X" },
        { "SELECT id FROM # WHERE (SELECT MAX(b) FROM x WHERE (x.a = #.id)) > 5",
          "X" },
        { "SELECT #.id, x.b FROM # JOIN x ON (#.id = x.a) WHERE (x.b > 5)",
          "X" },
        { "SELECT id, (SELECT b FROM x WHERE (a = id)) FROM #", "X" },
        { "SELECT #.id FROM #, (SELECT a FROM x WHERE a IN (1, 2)) y"
          + " WHERE y.a = #.id", "X" },
        { "SELECT #.id, z.id FROM # LEFT JOIN # z ON (#.id) = (z.id + 1)"
          + " AND z.id IN (1, 2) WHERE NOT EXISTS (SELECT 1 FROM y"
          + " WHERE (y.a) = (z.id) AND y.b IN (3, 4))", "Y" },
        { "SELECT id FROM # WHERE NOT EXISTS (SELECT 1 FROM # z"
          + " WHERE (z.id) < (#.id) AND z.id IN (1, 2))" },
        { "SELECT id FROM # UNION (SELECT a FROM x WHERE (a) IN (5, 6))",
          "X" },
        { "WITH c AS (SELECT id FROM # WHERE id IN (1, 2)) SELECT c.id, d.id"
          + " FROM c JOIN c d ON (c.id) <> (d.id) JOIN y ON (y.a = c.id)", "Y" },
        { "SELECT COUNT(*), CASE WHEN (id) IN (1, 3) THEN 'a' ELSE 'b' END"
          + " FROM # GROUP BY CASE WHEN (id) IN (1, 3) THEN 'a' ELSE 'b' END" },
        { "SELECT z.s FROM #, LATERAL (SELECT SUM(b) s FROM x"
          + " WHERE (a) IN (#.id, 3)) z", "X" }
    };
    private static final String[][] CHANGES = {
        { "UPDATE # SET v = 5 WHERE EXISTS (SELECT 1 FROM x"
          + " WHERE #.id IN (1, 3))", "X" },
        { "UPDATE # SET v = #.v + #.id, w = (SELECT MAX(b) FROM y"
          + " WHERE (y.a) = (#.id)) WHERE EXISTS (SELECT 1 FROM x"
          + " WHERE #.id = x.a AND #.id IN (1, 3))", "X", "Y" },
        { "UPDATE # SET (v, w) = (SELECT a, b FROM x WHERE (x.a) = (#.id))"
          + " WHERE (id) IN (2, 3)", "X" },
        { "DELETE FROM # WHERE EXISTS (SELECT 1 FROM x WHERE (#.id) IN (1, 3))",
          "X" },
        { "DELETE FROM # WHERE id IN (SELECT a FROM x WHERE (b) IN (10, 4))",
          "X" },
        { "INSERT INTO # (id, v) SELECT a + 10, (SELECT MAX(id) FROM #"
          + " WHERE (id) IN (1, 2)) FROM x WHERE (a) IN (1, 2)", "X" }
    };

    //
    private Connection         c;
    private java.sql.Statement st;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        c  = DriverManager.getConnection("jdbc:hsqldb:mem:viewname", "SA", "");
        st = c.createStatement();

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT, w INT)");
        st.execute("CREATE TABLE x(a INT, b INT)");
        st.execute("CREATE TABLE y(a INT, b INT)");
        st.execute("INSERT INTO t VALUES (1, 10, 1), (2, 20, 2), (3, 30, 3),"
                   + " (4, 5, 4)");
        st.execute("INSERT INTO x VALUES (1, 10), (2, 4), (3, 99), (5, 5),"
                   + " (6, 60)");
        st.execute("INSERT INTO y VALUES (1, 3), (2, 8)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        c.close();
        super.tearDown();
    }

    /** queries give the same as with the text of the view in their place */
    public void testQueries() throws Exception {

        int rows = 0;

        for (String[] view : VIEWS) {
            for (int length = 1; length <= LENGTHS; length++) {
                createView(length, view[0]);
            }

            for (String[] query : QUERIES) {
                String expected = query(
                    query[0].replace("FROM # z", "FROM (" + view[0] + ") z")
                            .replace("JOIN # z", "JOIN (" + view[0] + ") z")
                            .replace("FROM #", "FROM (" + view[0] + ") a")
                            .replace("#", "a"));

                rows += expected.length();

                for (int length = 1; length <= LENGTHS; length++) {
                    String sql = query[0].replace("#", name(length));

                    assertEquals(sql + " / " + view[0], expected, query(sql));
                    checkTables(sql, view, query, false);
                }
            }

            dropViews();
        }

        assertTrue("" + rows, rows > 500);
    }

    /** changes through a view that has one table */
    public void testChanges() throws Exception {

        for (int i = 0; i < 2; i++) {
            for (int length = 1; length <= LENGTHS; length++) {
                createView(length, VIEWS[i][0]);
            }

            c.setAutoCommit(false);

            for (String[] change : CHANGES) {
                String  expected = null;
                boolean insert   = change[0].startsWith("INSERT");

                for (int length = 0; length <= LENGTHS; length++) {
                    String sql = change[0].replace("#", name(length));

                    if (length == 0) {

                        // the same change of the table
                        sql = change[0].replace("INTO #", "INTO t").replace(
                            "UPDATE #", "UPDATE t").replace(
                            "DELETE FROM #", "DELETE FROM t").replace(
                            "#.", "t.").replace("FROM #", "FROM t");

                        if (i == 1 && !insert) {
                            sql += " AND t.id IN (SELECT a FROM x WHERE b < 90)";
                        }
                    }

                    String result = st.executeUpdate(sql) + " "
                                    + query("SELECT * FROM t");

                    c.rollback();

                    if (length == 0) {
                        expected = result;
                    } else {
                        assertEquals(sql, expected, result);
                        checkTables(sql, VIEWS[i], change, true);
                    }
                }

                assertFalse(expected, expected.startsWith("0"));
            }

            c.setAutoCommit(true);
            dropViews();
        }
    }

    /** spaces in the statement, with parameters and with nested views */
    public void testSpaces() throws Exception {

        createView(1, VIEWS[1][0]);
        st.execute("CREATE VIEW n(k, z) AS SELECT id, v FROM " + name(1)
                   + " WHERE (id) IN (SELECT a FROM y WHERE (b) IN (3, 8))");
        st.execute("CREATE VIEW o(m) AS SELECT n.k FROM n JOIN n p"
                   + " ON (n.k = p.k) AND n.k IN (1, 2)");

        String[] tables = { null, "T", "X", "Y" };
        char[]   spaces = new char[300];

        Arrays.fill(spaces, ' ');

        for (int i = 0; i <= spaces.length; i++) {
            String space = new String(spaces, 0, i);
            String sql   = "SELECT o.m, x.b FROM o " + space
                           + "JOIN x ON (x.a = o.m) WHERE (o.m) IN (?, ?)"
                           + " AND EXISTS (SELECT 1 FROM n WHERE (n.k = o.m)"
                           + " AND (n.z) IN (?, ?))";

            assertEquals(sql, "1,10; ", query(sql, 1, 2, 10, 5));
            assertEquals(sql, "1,10; 2,4; ", query(sql, 2, 1, 10, 20));
            checkTables(sql, tables, tables, false);

            sql = "UPDATE n " + space + "SET z = ? WHERE EXISTS (SELECT 1"
                  + " FROM o WHERE (o.m) = (n.k) AND n.k IN (?, ?))";

            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setInt(1, 10 + i % 2);
                ps.setInt(2, 1);
                ps.setInt(3, 3);
                assertEquals(sql, 1, ps.executeUpdate());
            }

            assertEquals(sql, 10 + i % 2 + "; ",
                         query("SELECT v FROM t WHERE id = 1"));
            checkTables(sql, tables, tables, true);
            st.execute("UPDATE t SET v = 10 WHERE id = 1");
        }

        st.execute("DROP VIEW o");
        st.execute("DROP VIEW n");
        dropViews();
    }

    /** all tables that a change reads and writes are locked */
    public void testLocks() throws Exception {

        for (int i = 0; i < 2; i++) {
            for (int length = 1; length <= LENGTHS; length++) {
                createView(length, VIEWS[i][0]);

                for (String[] change : CHANGES) {
                    checkTables(change[0].replace("#", name(length)), VIEWS[i],
                                change, true);
                }
            }

            dropViews();
        }
    }

    private void checkTables(
            String sql,
            String[] view,
            String[] statement,
            boolean change)
            throws SQLException {

        TreeSet<String> read  = new TreeSet<>();
        TreeSet<String> write = new TreeSet<>();

        read.addAll(Arrays.asList(view).subList(1, view.length));
        read.addAll(Arrays.asList(statement).subList(1, statement.length));

        if (change) {
            read.remove("T");
            write.add("T");
        }

        Session   session  = (Session) ((JDBCConnection) c).getSession();
        Statement compiled = session.compileStatement(sql);

        assertEquals(sql, write, names(compiled.getTableNamesForWrite()));
        assertEquals(sql, read, names(compiled.getTableNamesForRead()));
    }

    private static TreeSet<String> names(HsqlName[] names) {

        TreeSet<String> set = new TreeSet<>();

        for (HsqlName name : names) {
            if (name.type == SchemaObject.TABLE) {
                set.add(name.name);
            }
        }

        return set;
    }

    private static String name(int length) {

        char[] name = new char[length];

        Arrays.fill(name, 'Q');

        return new String(name);
    }

    private void createView(int length, String view) throws SQLException {
        st.execute("CREATE VIEW " + name(length) + " AS " + view);
    }

    private void dropViews() throws SQLException {
        for (int length = 1; length <= LENGTHS; length++) {
            st.execute("DROP VIEW " + name(length) + " IF EXISTS");
        }
    }

    private String query(String sql, int... parameters) throws SQLException {

        List<String> rows = new ArrayList<>();

        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                ps.setInt(i + 1, parameters[i]);
            }

            try (ResultSet rs = ps.executeQuery()) {
                int columns = rs.getMetaData().getColumnCount();

                while (rs.next()) {
                    StringBuilder row = new StringBuilder();

                    for (int i = 1; i <= columns; i++) {
                        row.append(i == 1
                                   ? ""
                                   : ",").append(rs.getString(i));
                    }

                    rows.add(row.append("; ").toString());
                }
            }
        }

        Collections.sort(rows);

        return String.join("", rows);
    }
}
