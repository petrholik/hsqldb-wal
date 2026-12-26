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

import junit.framework.TestCase;

/**
 * Changes of the options of a sequence that is used by other sessions.
 */
public class SequenceAlterTest extends TestCase {

    private File       dir;
    private String     name = "db";
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("sequencealter").toFile();

        open();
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

    private String url() {
        return "jdbc:hsqldb:file:" + dir + '/' + name;
    }

    private void open() throws SQLException {

        c = DriverManager.getConnection(url(), "SA", "");
        s = c.createStatement();
    }

    private void reopen(String shutdown) throws SQLException {
        s.execute(shutdown);
        open();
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
        }

        return sb.toString();
    }

    /** returns "" or the state of the error */
    private String execute(String sql) {

        try {
            s.execute(sql);

            return "";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** opens a copy of the files, with the state after a crash */
    private void openCopy() throws Exception {

        String copy = name + 'x';

        for (File file : dir.listFiles()) {
            String fileName = file.getName();

            if (!fileName.endsWith(".lck") && file.isFile()) {
                Files.copy(file.toPath(),
                           new File(dir, copy + fileName.substring(
                               name.length())).toPath());
            }
        }

        s.execute("SHUTDOWN IMMEDIATELY");

        for (File file : dir.listFiles()) {
            if (file.getName().startsWith(name + '.')) {
                file.delete();
            }
        }

        name = copy;

        open();
    }

    /** the next value, of the sequence or of the column */
    private String next(Statement st, boolean isColumn) throws SQLException {

        if (isColumn) {
            st.execute("INSERT INTO t(v) VALUES (1)");
        }

        try (ResultSet rs = st.executeQuery(isColumn
                                            ? "CALL IDENTITY()"
                                            : "CALL NEXT VALUE FOR q")) {
            rs.next();

            return rs.getString(1);
        }
    }

    private void create(String min, int first) throws SQLException {

        s.execute("CREATE SEQUENCE q MINVALUE " + min);
        s.execute("CREATE TABLE t(id INT GENERATED BY DEFAULT AS IDENTITY"
                  + " (MINVALUE " + min + "), v INT)");
        s.execute("CREATE TABLE o(id INT, x INT)");

        if (first != 0) {
            s.execute("ALTER SEQUENCE q RESTART WITH " + first);
            s.execute("ALTER TABLE t ALTER COLUMN id RESTART WITH " + first);
        }
    }

    private void drop() throws SQLException {

        s.execute("DROP TABLE t");
        s.execute("DROP TABLE o");
        s.execute("DROP SEQUENCE q");
    }

    /** the values used after the statement was prepared are not repeated */
    public void testPrepared() throws SQLException {

        // the options, the error, the next four values after 0 to 4 are used
        String[][] options = {
            { "MAXVALUE 1000", "", "5 6 7 8" },
            { "NO MAXVALUE", "", "5 6 7 8" },
            { "MINVALUE -5", "", "5 6 7 8" },
            { "MINVALUE 0", "", "5 6 7 8" },
            { "NO MINVALUE", "", "5 6 7 8" }, { "CYCLE", "", "5 6 7 8" },
            { "NO CYCLE", "", "5 6 7 8" },
            { "INCREMENT BY 5", "", "5 10 15 20" },
            { "INCREMENT BY -1", "", "5 4 3 2" },
            { "MAXVALUE 6,CYCLE,MINVALUE 0", "", "5 6 0 1" },
            { "MAXVALUE 5,CYCLE,MINVALUE 0", "", "5 0 1 2" },
            { "MAXVALUE 4", "42597", "5 6 7 8" },
            { "MAXVALUE 4,CYCLE", "42597", "5 6 7 8" },
            { "MAXVALUE 4,INCREMENT BY 2", "42597", "5 6 7 8" },
            { "RESTART", "", "0 1 2 3" },
            { "RESTART WITH 3", "", "3 4 5 6" },
            { "RESTART WITH 3,INCREMENT BY 2", "", "3 5 7 9" },
            { "MAXVALUE 4,RESTART", "", "0 1 2 3" },
            { "START WITH 9", "", "9 10 11 12" }
        };

        for (int i = 0; i < options.length * 4; i++) {
            String[] option     = options[i / 4];
            boolean  isColumn   = i % 2 == 1;
            boolean  isPrepared = i % 4 < 2;

            if (isColumn && option[0].startsWith("START")) {
                continue;
            }

            String sql = "ALTER SEQUENCE q";

            if (isColumn) {
                sql = "ALTER TABLE t ALTER COLUMN id";
            }

            for (String part : option[0].split(",")) {
                sql += isColumn && !part.startsWith("RESTART")
                       ? " SET " + part
                       : " " + part;
            }

            create("-100", 0);

            PreparedStatement ps = isPrepared
                                   ? c.prepareStatement(sql)
                                   : null;

            for (int j = 0; j < 5; j++) {
                assertEquals(sql, String.valueOf(j), next(s, isColumn));
            }

            String state = "";

            if (isPrepared) {
                try {
                    ps.execute();
                } catch (SQLException e) {
                    state = e.getSQLState();
                }

                ps.close();
            } else {
                state = execute(sql);
            }

            assertEquals(sql, option[1], state);

            String[] values = option[2].split(" ");

            assertEquals(sql, values[0], next(s, isColumn));
            assertEquals(sql, values[1], next(s, isColumn));
            reopen("SHUTDOWN IMMEDIATELY");
            assertEquals(sql, values[2], next(s, isColumn));
            assertEquals(sql, values[3], next(s, isColumn));
            drop();
        }
    }

    /** the statement waits for a transaction that uses the sequence */
    public void testWaiting() throws Exception {

        String[][] options = {
            { "SET MAXVALUE 1000", "4 5" }, { "SET NO MAXVALUE", "4 5" },
            { "SET MINVALUE 0", "4 5" }, { "SET CYCLE", "4 5" },
            { "SET INCREMENT BY 3", "4 7" }, { "RESTART WITH 50", "50 51" },
            { "RESTART", "0 1" }, { "SET DATA TYPE BIGINT", "4 5" },
            { "SET NOT NULL", "4 5" }, { "SET MAXVALUE 2", "4 5" }
        };

        for (String mode : new String[]{ "LOCKS", "MVLOCKS", "MVCC" }) {
            s.execute("SET DATABASE TRANSACTION CONTROL " + mode);

            for (String[] option : options) {
                String sql = "ALTER TABLE t ALTER COLUMN id " + option[0];
                String message = mode + ' ' + sql;

                create("-100", 0);

                try (Connection d = DriverManager.getConnection(url(), "SA",
                        "");
                        Statement sd = d.createStatement()) {
                    d.setAutoCommit(false);
                    assertEquals("0", next(sd, true));
                    assertEquals("1", next(sd, true));

                    String[] state  = new String[1];
                    Thread   thread = new Thread(() -> state[0] = execute(sql));

                    thread.start();
                    thread.join(150);
                    assertEquals(message, "2", next(sd, true));
                    assertEquals(message, "3", next(sd, true));
                    d.commit();
                    thread.join(20000);
                    assertEquals(message, option[0].endsWith("VALUE 2")
                                          ? "42597"
                                          : "", state[0]);
                }

                String[] values = option[1].split(" ");

                assertEquals(message, values[0], next(s, true));
                assertEquals(message, "0 1 2 3 " + values[0],
                             query("SELECT id FROM t"));
                assertEquals(message, values[1], next(s, true));
                drop();
            }
        }
    }

    /**
     * The values of a transaction that was not finished, or was rolled back,
     * are not in the log. The new limit excludes the first values.
     */
    public void testReplay() throws Exception {

        String[] ends = { "rollback", "commit before", "commit after",
                          "rollback after", "not finished" };

        for (int i = 0; i < ends.length * 8; i++) {
            String  end      = ends[i / 8];
            boolean isColumn = i % 2 == 1;
            boolean isDown   = i % 4 > 1;
            boolean isBoth   = i % 8 > 3;
            String  message  = end + ' ' + i;
            String  limit    = isDown
                               ? "MAXVALUE 0"
                               : "MINVALUE 0";
            String sql = isColumn
                         ? "ALTER TABLE t ALTER COLUMN id SET " + limit
                         : "ALTER SEQUENCE q " + limit;

            if (isBoth) {
                sql += isColumn
                       ? " SET CYCLE"
                       : " CYCLE";
            }

            s.execute("SET FILES WRITE DELAY FALSE");
            create("-1000", isDown
                            ? 5
                            : -5);

            if (isDown) {
                s.execute("ALTER SEQUENCE q INCREMENT BY -1");
                s.execute("ALTER TABLE t ALTER COLUMN id SET INCREMENT BY -1");
            }

            int    count = 0;
            String value;

            try (Connection d = DriverManager.getConnection(url(), "SA", "");
                    Statement sd = d.createStatement()) {
                d.setAutoCommit(false);

                for (int j = 0; j < 9; j++) {
                    if (isColumn) {
                        next(sd, true);
                    } else {
                        sd.execute("INSERT INTO t(id, v) VALUES (NEXT VALUE"
                                   + " FOR q, 1)");
                    }
                }

                if (end.equals("rollback")) {
                    d.rollback();
                } else if (end.equals("commit before") || isColumn) {
                    d.commit();

                    count = 9;
                }

                s.execute(sql);

                if (count == 0) {
                    if (end.equals("commit after")) {
                        d.commit();

                        count = 9;
                    } else if (end.equals("rollback after")) {
                        d.rollback();
                    }
                }

                s.execute("INSERT INTO o VALUES (1, 2)");
                s.execute("CREATE TABLE last(id INT)");

                if (count == 0 && !end.startsWith("rollback")) {
                    // the first value inside the limits is possible
                    openCopy();

                    value = "0";
                } else {
                    reopen("SHUTDOWN IMMEDIATELY");

                    value = isDown
                            ? "-4"
                            : "4";

                    // the log has no rows that were rolled back
                    if (isColumn && count == 0) {
                        value = "0";
                    }
                }
            }

            // all that follows the statement in the log is there
            assertEquals(message, "1/2", query("SELECT * FROM o"));
            assertEquals(message, "", query("SELECT * FROM last"));
            assertEquals(message, String.valueOf(count),
                         query("SELECT COUNT(*) FROM t"));
            assertEquals(message, value, next(s, isColumn));
            s.execute("DROP TABLE last");
            drop();
        }
    }
}
