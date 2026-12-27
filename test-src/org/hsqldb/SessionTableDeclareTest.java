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
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

/**
 * A refused DECLARE LOCAL TEMPORARY TABLE leaves no table, and its name can be
 * used again.
 */
@ForSubject(StatementSession.class)
public class SessionTableDeclareTest extends WaitTestCase {

    private static final String DECLARE = "DECLARE LOCAL TEMPORARY TABLE ";

    /** the definition after the name and the error */
    private static final String[][] REFUSED = {
        { "(i INT, c CLOB)", "42534" },
        { "(b BLOB)", "42534" },
        { "(i INT PRIMARY KEY, j INT UNIQUE, c CLOB) ON COMMIT DELETE ROWS",
          "42534" },
        { " AS (SELECT CAST('x' AS CLOB) AS c FROM t) WITH DATA", "42534" },
        { " AS (SELECT CAST('x' AS CLOB) AS c FROM t) WITH NO DATA", "42534" },
        { " AS (SELECT 1 / v AS i FROM t) WITH DATA", "22012" },

        // the first row is good
        { " AS (SELECT 1 / (id - 2) AS i FROM t ORDER BY id) WITH DATA"
          + " ON COMMIT PRESERVE ROWS", "22012" },
        { " AS (SELECT CAST(w AS INTEGER) AS i FROM words) WITH DATA",
          "22018" },
        { " AS (SELECT (SELECT id FROM t) AS i FROM o) WITH DATA", "21000" },
        { "(i INT, i INT)", "42504" },
        { "(i INT, UNIQUE(j))", "42501" },
        { "(i INT, CHECK (i > j))", "42501" }
    };

    private static String run(Statement st, String sql) {

        try {
            st.execute(sql);

            return "ok";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    public void testRefused() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Connection c  = connect();
            Statement  sc = c.createStatement();

            s.execute("CREATE TABLE words(w VARCHAR(10))");
            s.execute("INSERT INTO words VALUES ('1'), ('a')");
            s.execute("INSERT INTO o VALUES (1)");

            for (boolean isAutoCommit : new boolean[]{ true, false }) {
                c.setAutoCommit(isAutoCommit);

                for (String ifNot : new String[]{ "", "IF NOT EXISTS " }) {
                    for (String[] item : REFUSED) {
                        String sql     = DECLARE + ifNot + "x" + item[0];
                        String message = mode + ": " + sql;

                        // the same error again, not "name already exists"
                        for (int i = 0; i < 2; i++) {
                            assertEquals(message, item[1], run(sc, sql));
                            assertEquals(message, "42501",
                                         run(sc, "SELECT * FROM session.x"));
                            assertEquals(message, "42501",
                                         run(sc, "DROP TABLE session.x"));
                        }

                        // the name can be used
                        sc.execute(DECLARE + "x(id INT PRIMARY KEY)"
                                   + " ON COMMIT PRESERVE ROWS");
                        assertEquals(message, "",
                                     get(sc, "SELECT id FROM session.x"));
                        sc.execute("INSERT INTO session.x VALUES (1)");
                        c.setAutoCommit(isAutoCommit);
                        assertEquals(message, "1",
                                     get(sc, "SELECT id FROM session.x"));
                        sc.execute("DROP TABLE session.x");
                    }
                }

                c.setAutoCommit(true);
            }

            admin.createStatement().execute("SHUTDOWN");
        }
    }

    /**
     * A second declaration does not change the first table.
     */
    public void testDeclaredTwice() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Statement sc = connect().createStatement();

            sc.execute(DECLARE + "x AS (SELECT id FROM t) WITH DATA"
                       + " ON COMMIT PRESERVE ROWS");
            s.execute("CREATE TABLE words(w VARCHAR(10))");

            for (String definition : new String[] {
                "(i INT)", "(id INT, c CLOB)",
                " AS (SELECT id FROM t) WITH DATA",
                " AS (SELECT id / 0 AS id FROM t) WITH DATA"
            }) {
                String message = mode + ": " + definition;

                assertEquals(message, "42504",
                             run(sc, DECLARE + "x" + definition));
                assertEquals(message, "ok",
                             run(sc, DECLARE + "IF NOT EXISTS x" + definition));
                assertEquals(message, "1 2",
                             get(sc, "SELECT id FROM session.x ORDER BY id"));
            }

            sc.execute("DROP TABLE session.x");
            assertEquals(mode, "42501", run(sc, "SELECT * FROM session.x"));
            assertEquals(mode, "ok",
                         run(sc, "DROP TABLE session.x IF EXISTS"));
            assertEquals(mode, "ok",
                         run(sc, DECLARE + "IF NOT EXISTS x(i INT)"));
            assertEquals(mode, "", get(sc, "SELECT i FROM session.x"));
            admin.createStatement().execute("SHUTDOWN");
        }
    }

    /**
     * The transaction in which a declaration is refused goes on.
     */
    public void testTransaction() throws Exception {

        for (String mode : MODES) {
            for (String end : new String[]{ "COMMIT", "ROLLBACK" }) {
                open(mode);

                Connection c  = connect();
                Statement  sc = c.createStatement();

                c.setAutoCommit(false);
                sc.execute("INSERT INTO o VALUES (1)");
                assertEquals(
                    mode,
                    "22012",
                    run(
                        sc,
                        DECLARE + "x AS (SELECT 1 / (id - 2) AS i FROM t"
                        + " ORDER BY id) WITH DATA ON COMMIT PRESERVE ROWS"));
                sc.execute("INSERT INTO o VALUES (2)");
                sc.execute(end);
                assertEquals(mode, end.equals("COMMIT")
                                   ? "1 2"
                                   : "",
                             get(s, "SELECT id FROM o ORDER BY id"));
                admin.createStatement().execute("SHUTDOWN");
            }
        }
    }
}
