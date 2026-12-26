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

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The rights needed by all the forms of TRUNCATE. The statement does not read
 * the rows, so it must be refused when a FILTER hides some of them.
 */
@ForSubject(StatementCommand.class)
public class TruncateRightsTest extends TestCase {

    private static final String url = "jdbc:hsqldb:mem:truncaterights";

    // the rights, with R for a role and U for the user, and if it is enough
    private static final String[][] rights = {
        { "", "no" },
        { "GRANT SELECT, INSERT, UPDATE ON t TO R", "no" },
        { "GRANT DELETE ON t TO U", "yes" },
        { "GRANT DELETE ON t TO R", "yes" },
        { "GRANT ALL ON t TO R", "yes" },
        { "GRANT SELECT, DELETE ON t TO R", "yes" },
        { "GRANT DELETE ON t FILTER (WHERE x = 1) TO R", "no" },
        { "GRANT DELETE ON t FILTER (WHERE x IN (SELECT id FROM t)) TO R",
          "no" },
        { "GRANT ALL ON t FILTER (WHERE x = 1) TO R", "no" },
        { "GRANT SELECT, DELETE FILTER (WHERE x = 1) ON t TO R", "no" },
        { "GRANT DELETE, SELECT FILTER (WHERE x = 1) ON t TO R", "no" },
        { "GRANT DELETE, INSERT FILTER (WHERE x = 1),"
          + " UPDATE FILTER (WHERE x = 1) ON t TO R", "yes" },

        // a right to all the rows contains the one with a FILTER
        { "GRANT DELETE ON t FILTER (WHERE x = 1) TO R;"
          + "GRANT DELETE ON t TO U", "yes" },
        { "GRANT ALL ON t FILTER (WHERE x = 1) TO R;"
          + "GRANT DELETE ON t TO U", "no" },
        { "GRANT ALL ON t FILTER (WHERE x = 1) TO R;"
          + "GRANT SELECT, DELETE ON t TO U", "yes" },
        { "GRANT SELECT(id), DELETE ON t TO R", "yes" },
        { "GRANT SELECT(id) ON t FILTER (WHERE x = 1) TO R;"
          + "GRANT DELETE ON t TO U", "no" },
        { "GRANT DELETE ON t FILTER (WHERE x = 1) TO R; GRANT DBA TO U",
          "yes" }
    };
    private static final String[] statements = {
        "TRUNCATE TABLE t", "TRUNCATE TABLE t RESTART IDENTITY",
        "TRUNCATE TABLE t AND COMMIT",
        "TRUNCATE TABLE t RESTART IDENTITY AND COMMIT NO CHECK",
        "TRUNCATE TABLE t VERSIONING TO CURRENT_TIMESTAMP",
        "TRUNCATE SCHEMA public AND COMMIT"
    };

    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection(url, "SA", "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private int count(String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            rs.next();

            return rs.getInt(1);
        }
    }

    public void testRights() throws Exception {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            for (String[] right : rights) {
                for (String statement : statements) {
                    check(type, right[0], statement, right[1].equals("yes"));
                }
            }
        }
    }

    private void check(
            String type,
            String right,
            String statement,
            boolean accepted)
            throws SQLException {

        boolean versioned = statement.contains("VERSIONING");
        String  message   = type + ' ' + right + ": " + statement;

        st.execute("CREATE " + type + " TABLE t(id INT GENERATED BY DEFAULT"
                   + " AS IDENTITY PRIMARY KEY, x INT,"
                   + " s TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW"
                   + " START, e TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS"
                   + " AS ROW END, PERIOD FOR SYSTEM_TIME(s, e))"
                   + (versioned
                      ? " WITH SYSTEM VERSIONING"
                      : ""));
        st.execute("INSERT INTO t(x) VALUES (1), (2)");
        st.execute("CREATE ROLE r");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("GRANT r TO u");

        for (String grant : right.split(";")) {
            if (!grant.isEmpty()) {
                st.execute(grant.replace("TO R", "TO r")
                                .replace("TO U", "TO u"));
            }
        }

        if (versioned) {
            st.execute("UPDATE t SET x = x + 1");
        }

        if (statement.contains("SCHEMA")) {
            accepted = right.contains("DBA");
        }

        try (Connection c = DriverManager.getConnection(url, "U", "u");
                Statement s = c.createStatement()) {
            s.execute(statement);
            assertTrue(message, accepted);
        } catch (SQLException e) {
            assertFalse(message + ' ' + e, accepted);
            assertEquals(message, "42501", e.getSQLState());
        }

        if (versioned) {
            assertEquals(message, 2, count("SELECT COUNT(*) FROM t"));
        } else {
            assertEquals(message, accepted
                    ? 0
                    : 2, count("SELECT COUNT(*) FROM t"));
        }

        st.execute("INSERT INTO t(x) VALUES (7)");
        assertEquals(message, accepted && statement.contains("RESTART")
                ? 0
                : 2, count("SELECT id FROM t WHERE x = 7"));
        st.execute("DROP USER u");
        st.execute("DROP ROLE r");
        st.execute("DROP TABLE t");
    }

    /** the historic rows are removed only with the right to all of them */
    public void testHistoricRows() throws Exception {

        String history = "SELECT COUNT(*) FROM t FOR SYSTEM_TIME FROM TIMESTAMP"
                         + " '2000-01-01 00:00:00+0:00' TO CURRENT_TIMESTAMP"
                         + " + 1 DAY";

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT,"
                   + " s TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW"
                   + " START, e TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS"
                   + " AS ROW END, PERIOD FOR SYSTEM_TIME(s, e))"
                   + " WITH SYSTEM VERSIONING");
        st.execute("INSERT INTO t(id, x) VALUES (1, 1), (2, 2)");
        Thread.sleep(20);
        st.execute("UPDATE t SET x = x + 1");
        st.execute("CREATE ROLE r");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("GRANT r TO u");
        st.execute("GRANT SELECT, DELETE ON t FILTER (WHERE x = 1) TO r");

        // the end of the rows is compared in seconds
        Thread.sleep(1100);
        assertEquals(4, count(history));

        try (Connection c = DriverManager.getConnection(url, "U", "u");
                Statement s = c.createStatement()) {
            try {
                s.execute("TRUNCATE TABLE t VERSIONING TO CURRENT_TIMESTAMP");
                fail();
            } catch (SQLException e) {
                assertEquals("42501", e.getSQLState());
            }

            assertEquals(4, count(history));
            st.execute("GRANT SELECT, DELETE ON t TO u");
            s.execute("TRUNCATE TABLE t VERSIONING TO CURRENT_TIMESTAMP");
            assertEquals(2, count(history));
            assertEquals(2, count("SELECT COUNT(*) FROM t"));
        }
    }

    /** the owner of the schema has all the rights */
    public void testSchemaOwner() throws Exception {

        st.execute("CREATE USER o PASSWORD 'o'");
        st.execute("CREATE SCHEMA s AUTHORIZATION o");
        st.execute("CREATE TABLE s.t(id INT PRIMARY KEY, x INT)");

        for (String statement : new String[]{ "TRUNCATE TABLE s.t",
                "TRUNCATE TABLE s.t AND COMMIT",
                "TRUNCATE SCHEMA s AND COMMIT" }) {
            st.execute("INSERT INTO s.t VALUES (1, 1), (2, 2)");

            try (Connection c = DriverManager.getConnection(url, "O", "o");
                    Statement s = c.createStatement()) {
                s.execute(statement);
            }

            assertEquals(statement, 0, count("SELECT COUNT(*) FROM s.t"));
        }
    }

    /** the right may be changed after the statement was prepared */
    public void testChangedRight() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, x INT)");
        st.execute("INSERT INTO t VALUES (1, 1), (2, 2)");
        st.execute("CREATE ROLE r");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("GRANT r TO u");
        st.execute("GRANT DELETE ON t TO r");

        for (String statement : new String[]{ "TRUNCATE TABLE t",
                "TRUNCATE TABLE t AND COMMIT" }) {
            try (Connection c = DriverManager.getConnection(url, "U", "u");
                    PreparedStatement ps =
                        c.prepareStatement(statement)) {
                st.execute("REVOKE DELETE ON t FROM r RESTRICT");
                st.execute("GRANT DELETE ON t FILTER (WHERE x = 1) TO r");

                try {
                    ps.execute();
                    fail(statement);
                } catch (SQLException e) {


                    // the statement cannot be prepared again
                    assertTrue(e.toString(), e.getSQLState().equals("42501")
                               || e.getSQLState().equals("07502"));
                }

                assertEquals(statement, 2, count("SELECT COUNT(*) FROM t"));
                st.execute("REVOKE DELETE ON t FROM r RESTRICT");
                st.execute("GRANT DELETE ON t TO r");

                try (Statement s = c.createStatement()) {
                    s.execute(statement);
                }

                assertEquals(statement, 0, count("SELECT COUNT(*) FROM t"));
                st.execute("INSERT INTO t VALUES (1, 1), (2, 2)");
            }
        }
    }
}
