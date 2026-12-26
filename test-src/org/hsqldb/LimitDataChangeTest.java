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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * LIMIT in DELETE and UPDATE statements. An OFFSET is refused, it was ignored
 * and other rows were changed.
 */
@ForSubject(ParserDML.class)
public class LimitDataChangeTest extends TestCase {

    private static final int ROWS = 5;

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:limitdatachange",
                                        "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private void create(String type) throws SQLException {

        s.execute("DROP TABLE t IF EXISTS CASCADE");
        s.execute("CREATE " + type + " TABLE t(i INT PRIMARY KEY, n INT)"
                  + (type.equals("TEMP")
                     ? " ON COMMIT PRESERVE ROWS"
                     : ""));

        if (!type.equals("TEMP")) {
            s.execute("CREATE VIEW v AS SELECT i, n FROM t WHERE i > 0");
        }
    }

    private void fill() throws SQLException {

        s.execute("DELETE FROM t");

        for (int i = 1; i <= ROWS; i++) {
            s.execute("INSERT INTO t VALUES (" + i + ", 0)");
        }
    }

    private int count(String condition) throws SQLException {
        return count(s, condition);
    }

    private static int count(Statement st, String condition)
    throws SQLException {

        try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM t WHERE "
                                            + condition)) {
            rs.next();

            return rs.getInt(1);
        }
    }

    private static final String[] DELETES = {
        "DELETE FROM t", "DELETE FROM t x", "DELETE FROM t AS x",
        "DELETE FROM t AS limit", "DELETE FROM t limit",
        "DELETE FROM t \"LIMIT\"", "DELETE FROM t WHERE i > 0",
        "DELETE FROM t WHERE n = 0", "DELETE FROM t x WHERE x.i > 0",
        "DELETE FROM t limit WHERE limit.i > 0", "DELETE FROM PUBLIC.t",
        "DELETE FROM v", "DELETE FROM v x WHERE x.n = 0"
    };
    private static final String[] UPDATES = {
        "UPDATE t SET n = 1", "UPDATE t x SET x.n = 1",
        "UPDATE t limit SET limit.n = 1", "UPDATE t SET n = 1 WHERE i > 0",
        "UPDATE t SET n = 1 WHERE n = 0", "UPDATE t x SET n = 1 WHERE x.i > 0",
        "UPDATE v SET n = 1", "UPDATE v x SET n = 1 WHERE x.n = 0",
        "UPDATE t SET n = 1 WHERE i IN (SELECT i FROM t LIMIT 9)"
    };

    public void testCounts() throws SQLException {

        for (String type : new String[]{ "MEMORY", "CACHED", "TEMP" }) {
            create(type);

            for (int limit = 0; limit <= ROWS + 1; limit++) {

                // zero means no limit
                int count = limit == 0
                            ? ROWS
                            : Math.min(limit, ROWS);

                for (String sql : DELETES) {
                    if (type.equals("TEMP") && sql.contains(" v")) {
                        continue;
                    }

                    for (String suffix : new String[] {
                        " LIMIT @", " LIMIT 0, @", " LIMIT @ OFFSET 0"
                    }) {
                        String text = sql + suffix.replace("@", "" + limit);

                        fill();
                        assertEquals(text, count, s.executeUpdate(text));
                        assertEquals(text, ROWS - count, count("TRUE"));
                    }

                    fill();

                    PreparedStatement p = c.prepareStatement(sql
                        + " LIMIT ?");

                    p.setInt(1, limit);
                    assertEquals(sql, count, p.executeUpdate());
                    assertEquals(sql, ROWS - count, count("TRUE"));
                    p.close();
                }

                for (String sql : UPDATES) {
                    if (type.equals("TEMP") && sql.contains(" v")) {
                        continue;
                    }

                    fill();

                    String text = sql + " LIMIT " + limit;

                    assertEquals(text, count, s.executeUpdate(text));
                    assertEquals(text, count, count("n = 1"));
                    assertEquals(text, ROWS - count, count("n = 0"));
                }
            }
        }
    }

    /** delete all rows in chunks as the documentation recommends */
    public void testChunks() throws SQLException {

        create("CACHED");

        for (int size = 1; size <= ROWS + 1; size++) {
            fill();

            int total = 0;
            int count;

            do {
                count = s.executeUpdate("DELETE FROM t LIMIT " + size);
                total += count;
            } while (count == size);

            assertEquals(ROWS, total);
            assertEquals(0, count("TRUE"));
        }
    }

    public void testZeroLimit() throws SQLException {

        create("MEMORY");

        for (String mode : new String[]{ "PGS", "MYS" }) {
            s.execute("SET DATABASE SQL SYNTAX " + mode + " TRUE");
            fill();
            assertEquals(0, s.executeUpdate("DELETE FROM t LIMIT 0"));
            assertEquals(0, s.executeUpdate("UPDATE t SET n = 1 LIMIT 0"));
            assertEquals(ROWS, count("n = 0"));
            assertEquals(1, s.executeUpdate("DELETE FROM t LIMIT 1"));
            s.execute("SET DATABASE SQL SYNTAX " + mode + " FALSE");
        }
    }

    public void testOffset() throws SQLException {

        create("MEMORY");
        fill();

        for (String[] statements : new String[][]{ DELETES, UPDATES }) {
            for (String sql : statements) {
                for (String suffix : new String[] {
                    " LIMIT 1 OFFSET 1", " LIMIT 1, 1", " LIMIT ? OFFSET ?",
                    " LIMIT 1 OFFSET ?", " LIMIT ?, 1", " LIMIT 1 OFFSET 1 + 0",
                    " OFFSET 1 ROWS", " OFFSET 1 ROWS FETCH 1 ROWS ONLY",
                    " FETCH 1 ROWS ONLY", " ORDER BY i LIMIT 1",
                    " LIMIT 1 LIMIT 1", " LIMIT -1", " LIMIT"
                          + " (SELECT 1 FROM t)"
                }) {
                    try {
                        c.prepareStatement(sql + suffix);
                        fail(sql + suffix);
                    } catch (SQLException e) {
                        String state = e.getSQLState();

                        assertTrue(sql + suffix + e,
                                   state.equals("42581")
                                   || state.equals("42563"));
                    }
                }
            }
        }

        assertEquals(ROWS, count("n = 0"));
    }

    /**
     * The routine of an older version keeps ignoring the offset, because the
     * database must be opened.
     */
    public void testOlderVersion() throws Exception {

        File   dir = Files.createTempDirectory("limitdatachange").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            try (Connection con = DriverManager.getConnection(url, "SA", "");
                    Statement st = con.createStatement()) {
                st.execute("CREATE TABLE t(i INT)");
                st.execute("INSERT INTO t VALUES (1), (2), (3), (4), (5)");
                st.execute("CREATE PROCEDURE p() MODIFIES SQL DATA DELETE FROM"
                           + " t WHERE i > 0 LIMIT 1");
                st.execute("SHUTDOWN");
            }

            File   script = new File(dir, "db.script");
            String text   = new String(Files.readAllBytes(script.toPath()),
                                       "ISO-8859-1");

            assertTrue(text.contains("LIMIT 1"));
            Files.write(script.toPath(),
                        text.replace("LIMIT 1", "LIMIT 1 OFFSET 2")
                            .getBytes("ISO-8859-1"));

            for (int i = 1; i <= 2; i++) {
                try (Connection con = DriverManager.getConnection(url, "SA",
                                                                  "");
                        Statement st = con.createStatement()) {
                    st.execute("CALL p()");
                    assertEquals(5 - i, count(st, "TRUE"));
                    st.execute("SHUTDOWN");
                }
            }
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }
}
