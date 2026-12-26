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

/**
 * A column with ON UPDATE CURRENT_TIMESTAMP is set in each row that is updated
 * without a value for it, whichever statement does it.
 */
public class UpdatedColumnTest extends TestCase {

    private static final String OLD = "TIMESTAMP '2000-01-01 00:00:00'";

    // the statement, and the column in the rows 1, 2 and 3
    private static final String[][] statements = {
        { "UPDATE %s SET a = 5", "now now now" },
        { "UPDATE %s SET a = 5 WHERE id > 1", "null now now" },
        { "UPDATE %s SET a = 5, u = " + OLD, "old old old" },
        { "UPDATE %s SET u = " + OLD + " WHERE id = 2", "null old null" },
        { "UPDATE %s SET (a, u) = (5, NULL)", "null null null" },
        { "MERGE INTO %s USING o ON id = i"
          + " WHEN MATCHED THEN UPDATE SET a = i + 1", "now now null" },
        { "MERGE INTO %s USING o ON id = i"
          + " WHEN MATCHED THEN UPDATE SET a = i + 1, u = " + OLD,
          "old old null" },
        { "MERGE INTO %s USING (SELECT i + 1 AS i FROM o) ON id = i"
          + " WHEN MATCHED THEN UPDATE SET a = i + 1"
          + " WHEN NOT MATCHED THEN INSERT (id, a) VALUES (i, i)",
          "null now now" },
        { "INSERT INTO %s(id, a) VALUES (1, 5)"
          + " ON DUPLICATE KEY UPDATE a = 7", "now null null" },
        { "INSERT INTO %s(id, a) VALUES (3, 5), (1, 6), (4, 7), (2, 8)"
          + " ON DUPLICATE KEY UPDATE a = VALUES(a) + a", "now now now" },
        { "INSERT INTO %s(id, a) SELECT i, i FROM o"
          + " ON DUPLICATE KEY UPDATE a = 7", "now now null" },
        { "INSERT INTO %s(id, u) SELECT i, " + OLD + " FROM o"
          + " ON DUPLICATE KEY UPDATE a = 7", "now now null" },
        { "INSERT INTO %s(id, u) SELECT i, " + OLD + " FROM o"
          + " ON DUPLICATE KEY UPDATE u = VALUES(u)", "old old null" },
        { "INSERT INTO %s(id, a) VALUES (1, 5), (2, 5)"
          + " ON DUPLICATE KEY UPDATE a = 7, u = NULL", "null null null" },
        { "REPLACE INTO %s(id, a) VALUES (1, 5)", "now null null" },
        { "REPLACE INTO %s(id, a) VALUES (3, 5), (1, 6), (4, 7), (2, 8)",
          "now now now" },
        { "REPLACE INTO %s(a, id) SELECT i, i FROM o", "now now null" },
        { "REPLACE INTO %s(u, id) SELECT " + OLD + ", i FROM o",
          "old old null" },
        { "REPLACE INTO %s(id, u) VALUES (3, " + OLD + "), (4, " + OLD
          + "), (1, NULL)", "null null old" },
        { "REPLACE INTO %s(id, a, u) VALUES (2, 5, " + OLD + ")",
          "null old null" },
        { "INSERT IGNORE INTO %s(id, a) VALUES (1, 5), (4, 5)",
          "null null null" }
    };

    private static String values(Statement s) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(
                "SELECT CASE WHEN u IS NULL THEN 'null'"
                + " WHEN u < TIMESTAMP '2001-01-01 00:00:00' THEN 'old'"
                + " ELSE 'now' END FROM t WHERE id <= 3 ORDER BY id")) {
            while (rs.next()) {
                sb.append(sb.length() == 0
                          ? ""
                          : " ").append(rs.getString(1).trim());
            }
        }

        return sb.toString();
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:mem:" + getName(),
                                           "SA", "");
    }

    private static void create(Statement s) throws SQLException {

        s.execute("SET DATABASE SQL SYNTAX MYS TRUE");
        s.execute("CREATE TABLE t(id INT PRIMARY KEY, a INT,"
                  + " g INT GENERATED ALWAYS AS (a * 2),"
                  + " u TIMESTAMP ON UPDATE CURRENT_TIMESTAMP)");
        s.execute("CREATE TABLE o(i INT)");
        s.execute("CREATE VIEW v AS SELECT u, a, id FROM t");
        s.execute("INSERT INTO t(id, a) VALUES (1, 1), (2, 2), (3, 3)");
        s.execute("INSERT INTO o VALUES (1), (2)");
    }

    public void testStatements() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement()) {
            create(s);
            c.setAutoCommit(false);

            for (String table : new String[]{ "t", "v" }) {
                for (String[] statement : statements) {
                    String sql = statement[0].replace("%s", table);

                    s.execute(sql);
                    assertEquals(sql, statement[1], values(s));

                    try (ResultSet rs = s.executeQuery(
                            "SELECT COUNT(*) FROM t WHERE g <> a * 2")) {
                        rs.next();
                        assertEquals(sql, 0, rs.getInt(1));
                    }

                    c.rollback();
                }
            }

            s.execute("SHUTDOWN");
        }
    }

    public void testResultSets() throws Exception {

        try (Connection c = open(); Statement s = c.createStatement();
                Statement u = c.createStatement(
                    ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE)) {
            create(s);

            for (String table : new String[]{ "t", "v" }) {
                s.execute("UPDATE t SET u = NULL");

                try (ResultSet rs = u.executeQuery("SELECT id, a, u FROM "
                                                   + table + " ORDER BY id")) {

                    // a sorted result is not updatable
                    assertEquals(ResultSet.CONCUR_READ_ONLY,
                                 rs.getConcurrency());
                }

                try (ResultSet rs = u.executeQuery("SELECT id, a, u FROM "
                                                   + table)) {
                    while (rs.next()) {
                        if (rs.getInt(1) == 1) {
                            rs.updateInt(2, 6);
                            rs.updateRow();
                            assertNotNull(table, rs.getTimestamp(3));
                        } else if (rs.getInt(1) == 2) {
                            rs.updateString(3, "2000-01-01 00:00:00");
                            rs.updateRow();
                        }
                    }
                }

                assertEquals(table, "now old null", values(s));
            }

            s.execute("SHUTDOWN");
        }
    }
}
