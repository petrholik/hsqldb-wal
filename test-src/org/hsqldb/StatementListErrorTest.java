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

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * An error that is found between the compilation and the execution of the
 * statements of a request is returned as the error of the request. The
 * connection to a server can be used after it.
 */
@ForSubject(Session.class)
public class StatementListErrorTest extends WaitTestCase {

    private static final String[] NAMES = { "nope" };

    private void check(Connection c, String state, String sql, String[] names)
            throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute("DELETE FROM o");
            st.execute("DELETE FROM t");

            try {
                if (names == null) {
                    st.execute(sql);
                } else {
                    st.execute(sql, names);
                }

                fail(sql);
            } catch (SQLException e) {
                assertEquals(sql + ": " + e, state, e.getSQLState());
            }

            assertFalse(sql, c.isClosed());
            assertTrue(sql, c.isValid(5));

            // the statements before the error have been executed
            assertEquals(sql, "0", get(st, "SELECT COUNT(*) FROM o"));
            assertEquals(sql, sql.startsWith("INSERT INTO t")
                              ? "1"
                              : "0", get(st, "SELECT COUNT(*) FROM t"));
        }
    }

    private void checkErrors(Connection c) throws SQLException {

        for (boolean autoCommit : new boolean[]{ true, false }) {
            c.setAutoCommit(autoCommit);

            // the returned columns
            for (String sql : new String[] {
                "INSERT INTO o VALUES (7)", "UPDATE o SET id = 7",
                "DELETE FROM o",
                "MERGE INTO o USING (VALUES (1)) q(x) ON id = x "
                + "WHEN NOT MATCHED THEN INSERT VALUES (7)",
                "SET TIME ZONE LOCAL; INSERT INTO o VALUES (7)"
            }) {
                check(c, "42501", sql, NAMES);
            }

            // the column exists only in the first table
            check(c, "42501",
                  "INSERT INTO t VALUES (1, 1); INSERT INTO o VALUES (7)",
                  new String[]{ "v" });
        }

        c.setAutoCommit(true);
    }

    public void testErrors() throws Exception {
        for (String mode : MODES) {
            open(mode);

            try (Connection c = connect()) {
                checkErrors(c);
            }
        }
    }

    public void testNetwork() throws Exception {

        open("LOCKS");

        Server server = startServer(db, false);

        try (Connection c = connect(server)) {
            checkErrors(c);
        } finally {
            server.stop();
        }
    }

    public void testHttp() throws Exception {

        open("LOCKS");

        Server server = startServer(db, true);

        try (Connection c = connect(server)) {
            check(c, "42501", "INSERT INTO o VALUES (7)", NAMES);
            check(c, "42501", "INSERT INTO o VALUES (7)", new String[]{ "" });
        } finally {
            server.stop();
        }
    }
}
