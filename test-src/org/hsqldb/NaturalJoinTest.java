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
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * A NATURAL JOIN uses the columns that the tables have in common when the view
 * or the routine is created. Columns that are added later must not change its
 * result.
 */
@ForSubject(ParserDQL.class)
public class NaturalJoinTest extends TestCase {

    /** each NATURAL JOIN and the same join with the names of the columns */
    private static final String[][] joins = {
        {
            "ta NATURAL JOIN tb", "ta JOIN tb USING (id)"
        }, {
            "ta NATURAL INNER JOIN tb", "ta INNER JOIN tb USING (id)"
        }, {
            "ta NATURAL LEFT JOIN tb", "ta LEFT JOIN tb USING (id)"
        }, {
            "ta NATURAL LEFT OUTER JOIN tb", "ta LEFT OUTER JOIN tb USING (id)"
        }, {
            "ta NATURAL RIGHT JOIN tb", "ta RIGHT JOIN tb USING (id)"
        }, {
            "ta NATURAL FULL OUTER JOIN tb", "ta FULL JOIN tb USING (id)"
        }, {
            "tb NATURAL JOIN tq", "tb JOIN tq USING (id, \"y \"\"z\")"
        }, {
            "tq NATURAL LEFT JOIN tb",
            "tq LEFT JOIN tb USING (\"y \"\"z\", id)"
        }, {

            // no columns in common
            "ta NATURAL JOIN tc", "ta CROSS JOIN tc"
        }, {
            "ta NATURAL LEFT JOIN tc", "ta LEFT JOIN tc ON TRUE"
        }, {
            "ta NATURAL RIGHT JOIN te", "ta RIGHT JOIN te ON TRUE"
        }, {
            "ta NATURAL FULL JOIN te", "ta FULL JOIN te ON TRUE"
        }, {

            // names of the columns
            "ta a(i, j) NATURAL JOIN tb b(k, i)",
            "ta a(i, j) JOIN tb b(k, i) USING (i)"
        }, {
            "ta a(\"i \"\"\", j) NATURAL JOIN tb b(\"i \"\"\", k)",
            "ta a(\"i \"\"\", j) JOIN tb b(\"i \"\"\", k) USING (\"i \"\"\")"
        }, {
            "ta a NATURAL JOIN ta b", "ta a JOIN ta b USING (id, x)"
        }, {

            // subqueries
            "ta NATURAL JOIN (SELECT * FROM tb)",
            "ta JOIN (SELECT * FROM tb) USING (id)"
        }, {
            "ta NATURAL JOIN (SELECT id, 5 AS n FROM tb) q",
            "ta JOIN (SELECT id, 5 AS n FROM tb) q USING (id)"
        }, {
            "(VALUES (1, 2), (2, 10)) v(id, x) NATURAL JOIN ta",
            "(VALUES (1, 2), (2, 10)) v(id, x) JOIN ta USING (id, x)"
        }, {

            // more tables
            "ta NATURAL JOIN tb NATURAL JOIN tq",
            "ta JOIN tb USING (id) JOIN tq USING (id, \"y \"\"z\")"
        }, {
            "ta NATURAL LEFT JOIN tb NATURAL LEFT JOIN tc",
            "ta LEFT JOIN tb USING (id) LEFT JOIN tc ON TRUE"
        }, {
            "ta NATURAL JOIN tb JOIN tc ON k > id",
            "ta JOIN tb USING (id) JOIN tc ON k > id"
        }, {
            "tc JOIN tb ON k = 7 NATURAL JOIN ta",
            "tc JOIN tb ON k = 7 JOIN ta USING (id)"
        }, {
            "(ta NATURAL JOIN tb) CROSS JOIN tc",
            "(ta JOIN tb USING (id)) CROSS JOIN tc"
        }, {
            "tc CROSS JOIN (ta NATURAL FULL JOIN tb)",
            "tc CROSS JOIN (ta FULL JOIN tb USING (id))"
        }, {
            "(ta NATURAL JOIN tb) q", "(ta JOIN tb USING (id)) q"
        }, {
            "ta NATURAL JOIN tb, tc", "ta JOIN tb USING (id), tc"
        }
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("naturaljoin").toFile();

        open();
        execute("CREATE TABLE ta(id INT PRIMARY KEY, x INT)",
                "CREATE TABLE tb(id INT PRIMARY KEY, \"y \"\"z\" INT)",
                "CREATE TABLE tq(\"y \"\"z\" INT, id INT, w INT)",
                "CREATE TABLE tc(k INT)", "CREATE TABLE te(m INT)",
                "INSERT INTO ta VALUES (1, 10), (2, 10), (3, 2), (5, 1)",
                "INSERT INTO tb VALUES (1, 20), (3, 5), (4, 1), (5, 2)",
                "INSERT INTO tq VALUES (20, 1, 1), (5, 3, 2), (1, 5, 3)",
                "INSERT INTO tc VALUES (3), (7)");
    }

    protected void tearDown() throws Exception {

        try {
            st.execute("SHUTDOWN IMMEDIATELY");
        } catch (SQLException e) {}

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        connection = DriverManager.getConnection("jdbc:hsqldb:file:"
                + new File(dir, "db").getPath(), "SA", "");
        st         = connection.createStatement();
    }

    private void execute(String... statements) throws SQLException {

        for (String sql : statements) {
            try {
                st.execute(sql);
            } catch (SQLException e) {
                throw new SQLException(sql + " " + e.getMessage(),
                                       e.getSQLState(), e);
            }
        }
    }

    /** the names of the columns, then the rows in the order of their text */
    private List<String> rows(String sql) throws SQLException {

        List<String> list = new ArrayList<>();
        String       head = "";

        try (ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData meta = rs.getMetaData();

            for (int i = 1; i <= meta.getColumnCount(); i++) {
                head += meta.getColumnLabel(i) + ' ';
            }

            while (rs.next()) {
                String row = "";

                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    row += rs.getString(i) + ' ';
                }

                list.add(row);
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        Collections.sort(list);
        list.add(0, head);

        return list;
    }

    private String names(int count, String suffix) {

        StringBuilder sb = new StringBuilder();

        for (int i = 1; i <= count; i++) {
            sb.append(i == 1 ? "c" : ", c").append(i).append(suffix);
        }

        return sb.toString();
    }

    private void checkObjects(String when,
                              List<List<String>> results) throws SQLException {

        execute("DELETE FROM lg", "INSERT INTO fire VALUES (1)");

        for (int i = 0; i < joins.length; i++) {
            List<String> result  = results.get(i);
            String       message = when + ' ' + joins[i][0];
            List<String> rows    = rows("SELECT * FROM v" + i);

            assertEquals(message, result.subList(1, result.size()),
                         rows.subList(1, rows.size()));

            rows = rows("SELECT * FROM TABLE(f" + i + "())");

            assertEquals(message, result.subList(1, result.size()),
                         rows.subList(1, rows.size()));

            rows = rows("SELECT n FROM lg WHERE id = " + i);

            assertEquals(message, "[N , " + (result.size() - 1) + " ]",
                         rows.toString());
        }
    }

    /**
     * The query of a view can be a joined table without SELECT.
     */
    private static boolean isView(String join) {
        return !join.startsWith("(") && !join.contains(", tc");
    }

    public void testStored() throws SQLException {

        List<List<String>> results = new ArrayList<>();

        execute("CREATE TABLE fire(n INT)", "CREATE TABLE lg(id INT, n INT)");

        for (int i = 0; i < joins.length; i++) {
            String       sql   = "SELECT * FROM " + joins[i][0];
            List<String> rows  = rows(sql);
            int          count = rows.get(0).replace("y \"z", "y").trim()
                                     .split(" ").length;

            assertEquals(joins[i][0], rows("SELECT * FROM " + joins[i][1]),
                         rows);

            if (joins[i][0].contains("\"i \"\"\"")) {
                count = 3;
            }

            execute("CREATE VIEW v" + i + '(' + names(count, "") + ") AS "
                    + (isView(joins[i][0]) ? joins[i][0] : sql),
                    "CREATE FUNCTION f" + i + "() RETURNS TABLE("
                    + names(count, " INT") + ") READS SQL DATA RETURN TABLE("
                    + sql + ")",
                    "CREATE TRIGGER tr" + i + " AFTER INSERT ON fire"
                    + " INSERT INTO lg SELECT " + i + ", COUNT(*) FROM ("
                    + sql + ") q");
            results.add(rows);
        }

        checkObjects("created", results);
        execute("SHUTDOWN");
        open();
        checkObjects("opened", results);

        // a column with the same name but other values
        for (String[] column : new String[][] {
            { "ta", "added", "1" }, { "tb", "added", "2" },
            { "tq", "added", "3" }, { "tc", "added", "4" },
            { "te", "added", "5" }, { "tb", "x", "6" }, { "tc", "x", "7" },
            { "tq", "x", "9" }, { "te", "k", "0" }
        }) {
            execute("ALTER TABLE " + column[0] + " ADD COLUMN " + column[1]
                    + " INT DEFAULT " + column[2]);
        }

        checkObjects("columns added", results);
        execute("SHUTDOWN SCRIPT");
        open();
        checkObjects("columns added, opened", results);

        // a new statement uses all the columns
        assertEquals("[ID X ADDED y \"z ]",
                     rows("SELECT * FROM ta NATURAL JOIN tb").toString());
    }

    /**
     * The columns of the join can't be dropped, the others can.
     */
    public void testDropColumn() throws SQLException {

        execute("CREATE VIEW v AS SELECT x, w FROM ta NATURAL JOIN tq",
                "ALTER TABLE ta ADD COLUMN added INT DEFAULT 1",
                "ALTER TABLE tq ADD COLUMN added INT DEFAULT 2");
        assertEquals("[X W , 1 3 , 10 1 , 2 2 ]",
                     rows("SELECT * FROM v").toString());
        execute("ALTER TABLE ta DROP COLUMN added",
                "ALTER TABLE tq DROP COLUMN \"y \"\"z\"");

        for (String table : new String[]{ "ta", "tq" }) {
            try {
                execute("ALTER TABLE " + table + " DROP COLUMN id");
                fail(table);
            } catch (SQLException e) {
                assertTrue(e.toString(), e.getSQLState().startsWith("42"));
            }
        }

        execute("SHUTDOWN");
        open();
        assertEquals("[X W , 1 3 , 10 1 , 2 2 ]",
                     rows("SELECT * FROM v").toString());
    }

    public void testErrors() throws SQLException {

        for (String join : new String[] {
            "ta NATURAL tb", "ta NATURAL CROSS JOIN tb",
            "ta NATURAL NATURAL JOIN tb", "ta NATURAL JOIN tb USING (id)",
            "ta NATURAL JOIN tb ON TRUE", "ta NATURAL, tb",
            "ta NATURAL UNION JOIN tb", "ta NATURAL JOIN nothing",

            // more than one column with the name
            "ta JOIN tb ON ta.id = tb.id NATURAL JOIN tq",
            "tq NATURAL JOIN (SELECT id, id FROM ta) q"
        }) {
            for (String sql : new String[] {
                "SELECT * FROM " + join, "CREATE VIEW v AS SELECT 1 AS a FROM "
                + join
            }) {
                try {
                    execute(sql);
                    fail(sql);
                } catch (SQLException e) {
                    assertTrue(e.toString(), e.getSQLState().startsWith("42"));
                }
            }
        }
    }
}
