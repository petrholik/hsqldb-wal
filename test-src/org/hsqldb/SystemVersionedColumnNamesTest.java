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
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * A system-versioned table with a list of column names after its name.
 */
public class SystemVersionedColumnNamesTest extends TestCase {

    private File       dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("columnnames").toFile();

        open();
        s.execute("CREATE TABLE s(a INT, b INT, f TIMESTAMP(6) GENERATED"
                  + " ALWAYS AS ROW START, g TIMESTAMP(6) GENERATED ALWAYS AS"
                  + " ROW END, PERIOD FOR SYSTEM_TIME (f, g)) WITH SYSTEM"
                  + " VERSIONING");
        s.execute("CREATE TABLE p(f TIMESTAMP(6) GENERATED ALWAYS AS ROW"
                  + " START, a INT, g TIMESTAMP(6) GENERATED ALWAYS AS ROW"
                  + " END, b INT, PERIOD FOR SYSTEM_TIME (f, g)) WITH SYSTEM"
                  + " VERSIONING");
        s.execute("CREATE TABLE t(a INT)");
        s.execute("INSERT INTO t VALUES 1, 9");

        for (String table : new String[]{ "s", "p" }) {
            s.execute("INSERT INTO " + table + "(a, b) VALUES (1, 2), (3, 4),"
                      + " (5, 6)");
        }

        Thread.sleep(20);

        for (String table : new String[]{ "s", "p" }) {
            s.execute("UPDATE " + table + " SET b = 5 WHERE a = 1");
            s.execute("DELETE FROM " + table + " WHERE a = 5");
        }

        Thread.sleep(20);
    }

    protected void tearDown() throws Exception {

        try {
            s.execute("SHUTDOWN IMMEDIATELY");
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }

    private void open() throws SQLException {

        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir + "/db",
                                        "SA", "");
        s = c.createStatement();
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                sb.append(sb.length() == 0
                          ? ""
                          : " ");

                for (int i = 1; i <= count; i++) {
                    sb.append(i == 1
                              ? ""
                              : "/").append(rs.getString(i));
                }
            }
        } catch (SQLException e) {
            return e.getSQLState();
        }

        return sb.toString();
    }

    /** the names of a, b, f, g of the first table */
    private static final String[][] names = {
        { "a", "b", "f", "g" }, { "c", "d", "f", "g" },
        { "c", "d", "x", "y" }, { "b", "a", "g", "f" },
        { "f", "g", "a", "b" }, { "g", "f", "c", "d" },
        { "f", "x", "g", "y" }, { "x", "g", "y", "f" }
    };
    private static final String     all     =
        " FOR SYSTEM_TIME FROM TIMESTAMP '1970-01-01 00:00:00' TO"
        + " CURRENT_TIMESTAMP + INTERVAL '1' DAY";

    public void testAllNames() throws SQLException {

        for (String[] n : names) {
            for (String table : new String[]{ "s", "p" }) {
                String list = table.equals("s")
                              ? "(" + n[0] + ", " + n[1] + ", " + n[2] + ", "
                                + n[3] + ")"
                              : "(" + n[2] + ", " + n[0] + ", " + n[3] + ", "
                                + n[1] + ")";
                String ab     = n[0] + ", " + n[1];
                String order  = " ORDER BY 1, 2";
                String[][] queries = {
                    { "SELECT " + ab + " FROM " + table + " q" + list + order,
                      "1/5 3/4" },
                    { "SELECT q." + n[1] + " FROM " + table + " AS q" + list
                      + " WHERE q." + n[0] + " = 3", "4" },
                    { "SELECT " + ab + " FROM " + table + all + " AS q" + list
                      + order, "1/2 1/5 3/4 5/6" },
                    { "SELECT " + ab + " FROM " + table + all + " q" + list
                      + " WHERE " + n[1] + " > 4" + order, "1/5 5/6" },
                    { "SELECT " + ab + " FROM " + table
                      + " FOR SYSTEM_TIME AS OF CURRENT_TIMESTAMP q" + list
                      + order, "1/5 3/4" },
                    { "SELECT " + ab + " FROM " + table
                      + " FOR SYSTEM_TIME AS OF TIMESTAMP '1970-01-01"
                      + " 00:00:00' q" + list + order, "" },
                    { "SELECT " + ab + " FROM " + table + " q" + list
                      + " WHERE q.SYSTEM_TIME CONTAINS CURRENT_TIMESTAMP"
                      + order, "1/5 3/4" },
                    { "SELECT " + ab + " FROM " + table + all + " q" + list
                      + " WHERE q.SYSTEM_TIME CONTAINS CURRENT_TIMESTAMP"
                      + order, "1/5 3/4" },
                    { "SELECT " + ab + " FROM " + table + all + " q" + list
                      + " WHERE q." + n[2] + " < q." + n[3] + " AND q." + n[3]
                      + " < CURRENT_TIMESTAMP" + order, "1/2 5/6" },
                    { "SELECT q." + n[1] + ", t.a FROM " + table + " q" + list
                      + " JOIN t ON q." + n[0] + " = t.a", "5/1" },
                    { "SELECT q." + n[1] + ", t.a FROM t LEFT JOIN " + table
                      + " q" + list + " ON q." + n[0] + " = t.a ORDER BY 2",
                      "5/1 null/9" },
                    { "SELECT q." + n[1] + ", t.a FROM t RIGHT JOIN " + table
                      + " q" + list + " ON q." + n[0] + " = t.a ORDER BY 1",
                      "4/null 5/1" },
                    { "SELECT a FROM t WHERE a IN (SELECT " + n[0] + " FROM "
                      + table + " q" + list + ")", "1" },
                    { "SELECT a, (SELECT MAX(" + n[1] + ") FROM " + table
                      + " q" + list + " WHERE " + n[0] + " = t.a) FROM t"
                      + order, "1/5 9/null" },
                    { "SELECT COUNT(*), SUM(" + n[1] + ") FROM " + table
                      + " q" + list, "2/9" },
                    { "SELECT x." + n[1] + ", y." + n[1] + " FROM " + table
                      + " x" + list + ", " + table + all + " y" + list
                      + " WHERE x." + n[0] + " = y." + n[0] + order,
                      "4/4 5/2 5/5" }
                };

                for (String[] q : queries) {
                    assertEquals(q[0], q[1], query(q[0]));
                }
            }
        }
    }

    public void testIndexes() throws SQLException {

        s.execute("CREATE INDEX xs ON s(a)");
        s.execute("CREATE INDEX xp ON p(b, a)");
        testAllNames();
    }

    public void testView() throws SQLException {

        s.execute("CREATE VIEW v AS SELECT g, f FROM s q(g, f, a, b)");
        s.execute("CREATE VIEW w AS SELECT x.g, x.f, t.a FROM t LEFT JOIN p"
                  + all + " AS x(a, g, b, f) ON x.g = t.a");

        for (int i = 0; i < 2; i++) {
            assertEquals("1/5 3/4", query("SELECT * FROM v ORDER BY 1"));
            assertEquals("1/2/1 1/5/1 null/null/9",
                         query("SELECT * FROM w ORDER BY 3, 2"));
            s.execute("SHUTDOWN");
            open();
        }
    }
}
