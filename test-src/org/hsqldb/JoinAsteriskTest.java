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
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import junit.framework.TestCase;

/**
 * The columns of an asterisk with the name of a table are all its columns
 * without those that are joined with USING or NATURAL JOIN in this table.
 */
public class JoinAsteriskTest extends TestCase {

    private static final String[]   names   = { "a", "b", "c", "d", "e" };
    private static final String[][] columns = {
        { "id", "v", "p" }, { "w", "v", "id" }, { "id", "z", "v" },
        { "q", "id" }, { "v", "r" }
    };

    private static final String[]   connectors = { "JOIN", "LEFT JOIN",
            "RIGHT JOIN", "FULL JOIN" };
    private static final String[][] usings     = {
        { "id" }, { "v" }, { "id", "v" }, { "v", "id" }
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:joinasterisk", "SA",
                                        "");
        s = c.createStatement();

        for (int i = 0; i < names.length; i++) {
            s.execute("CREATE TABLE " + names[i] + '('
                      + String.join(" INT, ", columns[i]) + " INT)");

            for (int j = 0; j < 4; j++) {
                String values = "";

                for (String column : columns[i]) {
                    int value = column.equals("id")
                                ? (i + j) % 5
                                : column.equals("v")
                                  ? (i + j) % 5 * 10 + i * j % 2
                                  : 100 * i + j;

                    values += (values.isEmpty()
                               ? ""
                               : ", ") + value;
                }

                s.execute("INSERT INTO " + names[i] + " VALUES (" + values
                          + ")");
            }
        }
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /** the names of the columns and the rows, or the state of the error */
    private String query(String sql) {

        try (ResultSet rs = s.executeQuery(sql)) {
            ResultSetMetaData meta  = rs.getMetaData();
            int               count = meta.getColumnCount();
            StringBuilder     sb    = new StringBuilder();

            for (int i = 1; i <= count; i++) {
                sb.append(meta.getColumnLabel(i)).append(' ');
            }

            while (rs.next()) {
                sb.append('\n');

                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }

            return sb.toString();
        } catch (SQLException e) {
            return "error " + e.getSQLState();
        }
    }

    /**
     * Joins the tables, each with a connector and the joined columns or null
     * for a table that is not joined by the names of the columns.
     */
    private int check(int[] tables, String[] joins, String[][] using)
            throws SQLException {

        StringBuilder from = new StringBuilder(" FROM ");

        for (int i = 0; i < tables.length; i++) {
            if (i > 0) {
                from.append(joins[i].equals(",")
                            ? ", "
                            : ' ' + joins[i] + ' ');
            }

            from.append(names[tables[i]]);

            if (i == 0 || joins[i].equals(",") || joins[i].contains("CROSS")
                    || joins[i].contains("NATURAL")) {
                continue;
            }

            from.append(using[i] == null
                        ? " ON TRUE"
                        : " USING (" + String.join(", ", using[i]) + ')');
        }

        if (query("SELECT 1" + from).startsWith("error")) {

            // the column is in more than one of the tables on the left
            return 0;
        }

        for (int i = 0; i < tables.length; i++) {
            List<String> list =
                new ArrayList<>(Arrays.asList(columns[tables[i]]));

            for (int j = i; j < tables.length; j++) {
                if (j > i && joins[j].equals(",")) {
                    break;
                }

                if (j > 0 && using[j] != null) {
                    list.removeAll(Arrays.asList(using[j]));
                }
            }

            String name     = names[tables[i]];
            String expected = name + '.' + String.join(", " + name + '.',
                                                       list);
            String result   = query("SELECT " + expected + from);

            assertFalse(expected + from + result, result.startsWith("error"));
            assertEquals(name + ".*" + from, result,
                         query("SELECT " + name + ".*" + from));
            assertEquals(name + ".*" + from,
                         query("SELECT 1, " + expected + ", 2" + from),
                         query("SELECT 1, " + name + ".*, 2" + from));

            if (count++ % 20 == 0) {
                s.execute("CREATE VIEW vw AS SELECT " + name + ".*" + from);
                assertEquals(name + ".*" + from, result,
                             query("SELECT * FROM vw"));
                s.execute("DROP VIEW vw");
            }
        }

        return 1;
    }

    private int count;

    public void testTwoTables() throws SQLException {

        for (String join : connectors) {
            for (String[] using : usings) {
                check(new int[]{ 0, 1 }, new String[]{ null, join },
                      new String[][]{ null, using });
                check(new int[]{ 1, 2 }, new String[]{ null, join },
                      new String[][]{ null, using });
            }

            check(new int[]{ 0, 1 }, new String[]{ null, join },
                  new String[][]{ null, null });
            check(new int[]{ 0, 1 }, new String[]{ null, "NATURAL " + join },
                  new String[][]{ null, usings[2] });
            check(new int[]{ 4, 0 }, new String[]{ null, "NATURAL " + join },
                  new String[][]{ null, usings[1] });
        }

        check(new int[]{ 0, 1 }, new String[]{ null, "," },
              new String[][]{ null, null });
        check(new int[]{ 0, 1 }, new String[]{ null, "CROSS JOIN" },
              new String[][]{ null, null });
    }

    public void testMoreTables() throws SQLException {

        String[]   joins = { "JOIN", "LEFT JOIN", "RIGHT JOIN", "FULL JOIN",
                             ",", "CROSS JOIN", "JOIN" };
        int[][]    tables = {
            { 0, 1, 2 }, { 0, 1, 2, 3 }, { 1, 0, 2, 4 }, { 3, 0, 1, 4 },
            { 4, 2, 0, 3 }, { 0, 1, 2, 3, 4 }, { 2, 3, 0, 4, 1 }
        };
        int        valid = 0;

        for (int[] list : tables) {
            for (int n = 0; n < 500; n++) {
                String[]   connectors = new String[list.length];
                String[][] using      = new String[list.length][];
                int        code       = n * 7919;

                for (int i = 1; i < list.length; i++) {
                    connectors[i] = joins[code % joins.length];

                    code = code / joins.length + n;

                    if (connectors[i].endsWith("JOIN")
                            && !connectors[i].startsWith("CROSS")
                            && code % 5 < 4) {
                        using[i] = usings[code % 4];
                    }

                    code = code / 5 + i;
                }

                valid += check(list, connectors, using);
            }
        }

        assertTrue(String.valueOf(valid), valid > 1000);
    }

    public void testExamples() throws SQLException {

        s.execute("DELETE FROM a WHERE id <> 1");
        s.execute("DELETE FROM b WHERE id <> 1");
        s.execute("UPDATE b SET v = (SELECT v FROM a)");
        s.execute("DELETE FROM c WHERE id <> 2");
        assertEquals("ID Z V \n2 200 20 ",
                     query("SELECT c.* FROM a JOIN b USING (id, v), c"));
        assertEquals("ID Z V \n2 200 20 ",
                     query("SELECT c.* FROM c, a JOIN b USING (id, v)"));
        assertEquals("Z V ",
                     query("SELECT c.* FROM a JOIN b USING (id, v) JOIN c"
                           + " USING (id)"));
        assertEquals("P W \n1 100 ",
                     query("SELECT a.*, b.* FROM a JOIN b USING (id, v), c"));
        assertEquals("error 42501",
                     query("SELECT x.* FROM a JOIN b USING (id)"));

        // the names of a column list
        assertEquals("V ID Z \n20 2 200 ",
                     query("SELECT x.v, x.id, x.z FROM a JOIN b USING (id, v),"
                           + " c x"));
        assertEquals("ID V Z \n2 200 20 ",
                     query("SELECT x.* FROM a JOIN b USING (id, v), c x(id, v,"
                           + " z)"));

        // the columns of an INSERT and a subquery
        s.execute("CREATE TABLE t(id INT, z INT, v INT)");
        assertEquals(1,
                     s.executeUpdate("INSERT INTO t SELECT c.* FROM a JOIN b"
                                     + " USING (id, v), c"));
        assertEquals("ID Z V \n2 200 20 ", query("SELECT * FROM t"));
        assertEquals("C1 \n1 ",
                     query("SELECT COUNT(*) FROM t WHERE (id, z, v) IN (SELECT"
                           + " c.* FROM a JOIN b USING (id, v), c)"));
    }
}
