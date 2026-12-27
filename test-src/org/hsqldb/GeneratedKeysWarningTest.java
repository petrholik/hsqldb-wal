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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A statement returns the generated keys, the warnings and the update count
 * together.
 */
@ForSubject(Session.class)
public class GeneratedKeysWarningTest extends WaitTestCase {

    /** without a warning and with one */
    private static final String[] VALUES = {
        "'ab'", "CAST(w AS VARCHAR(2))"
    };
    private static final String[] STATEMENTS = {
        "INSERT INTO k(v) SELECT %s FROM src WHERE id = 1",
        "INSERT INTO k(v) SELECT %s FROM src WHERE id <= 3 ORDER BY id",
        "INSERT INTO k(v) VALUES (SELECT %s FROM src WHERE id = 1)",
        "UPDATE k SET v = (SELECT %s FROM src WHERE id = 1) WHERE id < 2",
        "MERGE INTO k USING (SELECT id AS sid, %s AS sv FROM src) ON sid = 0"
        + " WHEN NOT MATCHED THEN INSERT (v) VALUES (sv)",
        "INSERT INTO k(v) SELECT %s FROM src WHERE id = 100"
    };

    private interface Execution {
        Statement run(Connection c, String sql) throws SQLException;
    }

    private static final Execution[] EXECUTIONS = {
        (c, sql) -> {
            Statement st = c.createStatement();

            st.executeUpdate(sql, Statement.RETURN_GENERATED_KEYS);

            return st;
        }, (c, sql) -> {
            Statement st = c.createStatement();

            assertFalse(st.execute(sql, new String[]{ "ID" }));

            return st;
        }, (c, sql) -> {
            Statement st = c.createStatement();

            st.executeUpdate(sql, new int[]{ 1 });

            return st;
        }, (c, sql) -> {
            PreparedStatement p = c.prepareStatement(
                sql,
                Statement.RETURN_GENERATED_KEYS);

            p.executeUpdate();

            return p;
        }, (c, sql) -> {
            PreparedStatement p = c.prepareStatement(sql,
                                                     new String[]{ "ID" });

            p.execute();

            return p;
        }
    };

    private void createTables() throws Exception {
        open("LOCKS");
        s.execute("CREATE TABLE src(id INT PRIMARY KEY, w VARCHAR(9))");
        s.execute("INSERT INTO src VALUES (1, 'longer 1'), (2, 'longer 2'),"
                  + " (3, 'longer 3')");
    }

    private void createTarget() throws SQLException {
        s.execute("DROP TABLE k IF EXISTS");
        s.execute("CREATE TABLE k(id INT GENERATED ALWAYS AS IDENTITY PRIMARY"
                  + " KEY, v VARCHAR(5))");
        s.execute("INSERT INTO k(v) VALUES ('x'), ('y')");
    }

    private static String getKeys(Statement st) throws SQLException {

        StringBuilder sb = new StringBuilder("keys");
        ResultSet     r  = st.getGeneratedKeys();

        while (r.next()) {
            sb.append(' ').append(r.getInt(1));
        }

        r.close();

        return sb.toString();
    }

    private static boolean hasWarning(Statement st) throws SQLException {

        for (SQLWarning w = st.getWarnings(); w != null;
                w = w.getNextWarning()) {
            if ("01004".equals(w.getSQLState())) {
                return true;
            }
        }

        return false;
    }

    private void check(Connection c, String message) throws Exception {

        for (String statement : STATEMENTS) {
            for (int i = 0; i < EXECUTIONS.length; i++) {
                String[] results = new String[VALUES.length];

                for (int j = 0; j < VALUES.length; j++) {
                    createTarget();

                    String    sql  = String.format(statement, VALUES[j]);
                    String    text = message + ", " + i + ": " + sql;
                    Statement st   = EXECUTIONS[i].run(c, sql);

                    results[j] = "count " + st.getUpdateCount() + " "
                                 + getKeys(st);

                    assertEquals(text, j > 0 && !sql.endsWith("100"),
                                 hasWarning(st));

                    // the next statement of the connection has no warning
                    st.close();

                    st = c.createStatement();

                    st.execute("INSERT INTO k(v) VALUES ('n')");
                    assertFalse(text, hasWarning(st));
                    st.close();
                }

                assertEquals(message + ", " + i + ": " + statement,
                             results[0], results[1]);

                if (statement.startsWith("INSERT")
                        && !statement.endsWith("100")) {
                    assertTrue(results[0], results[0].contains("keys 2"));
                }
            }
        }
    }

    public void testInProcess() throws Exception {
        createTables();
        check(connect(), "mem");
    }

    public void testServer() throws Exception {

        createTables();

        for (boolean isHttp : new boolean[]{ false, true }) {
            Server     server = startServer(db, isHttp);
            Connection c      = connect(server);

            check(c, isHttp
                     ? "http"
                     : "hsql");
            c.close();
            server.shutdown();
        }
    }

    /**
     * Batches with values that are cut.
     */
    public void testBatch() throws Exception {

        createTables();

        Connection c = connect();

        for (String value : VALUES) {
            createTarget();

            String sql = "INSERT INTO k(v) SELECT " + value
                         + " FROM src WHERE id = ?";
            PreparedStatement p = c.prepareStatement(
                sql,
                Statement.RETURN_GENERATED_KEYS);

            for (int i = 1; i <= 3; i++) {
                p.setInt(1, i);
                p.addBatch();
            }

            assertEquals(3, p.executeBatch().length);
            assertEquals(sql, "keys 2 3 4", getKeys(p));
            assertEquals(sql, value.startsWith("CAST"), hasWarning(p));
        }
    }
}
