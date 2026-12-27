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

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A prepared statement cannot be executed after a change of the tables that it
 * uses. The error is the same with each protocol and the connection can be
 * used afterwards.
 */
@ForSubject(Session.class)
public class InvalidStatementTest extends WaitTestCase {

    private static final String TEXT = new String(new char[20000]).replace(
        '\0',
        'x');

    private interface Parameters {
        void set(PreparedStatement p) throws SQLException;
    }

    /** the statement, its parameters, the change of the schema */
    private static final Object[][] STATEMENTS = {
        { "INSERT INTO d VALUES (1, 'a', 'b', X'01')", null, "DROP TABLE d" },
        { "INSERT INTO d VALUES (?, ?, 'b', X'01')", (Parameters) p -> {
            p.setInt(1, 5);
            p.setString(2, TEXT);
        }, "DROP TABLE d" },
        { "INSERT INTO d VALUES (6, 'a', ?, ?)", (Parameters) p -> {
            p.setCharacterStream(1, new StringReader(TEXT));
            p.setBinaryStream(2, new ByteArrayInputStream(TEXT.getBytes()));
        }, "DROP TABLE d" },
        { "UPDATE d SET v = ? WHERE id = 1",
          (Parameters) p -> p.setString(1, "x"),
          "ALTER TABLE d DROP COLUMN v" },
        { "SELECT id, v FROM d", null, "ALTER TABLE d DROP COLUMN v" },
        { "SELECT id FROM d WHERE v = ?",
          (Parameters) p -> p.setString(1, "x"),
          "ALTER TABLE d ALTER COLUMN v RENAME TO w" },
        { "SELECT * FROM d", null, "ALTER TABLE d ADD COLUMN more INT" },
        { "DELETE FROM d WHERE id = ?", (Parameters) p -> p.setInt(1, 1),
          "ALTER TABLE d RENAME TO e" }
    };

    public void testChangedTables() throws Exception {

        for (String protocol : new String[]{ "mem", "hsql", "http" }) {
            open("MVLOCKS");

            Server     server = protocol.equals("mem")
                                ? null
                                : startServer(db, protocol.equals("http"));
            Connection c      = server == null
                                ? connect()
                                : connect(server);

            for (Object[] statement : STATEMENTS) {
                String message = protocol + ", " + statement[0];

                s.execute("DROP TABLE d IF EXISTS");
                s.execute("DROP TABLE e IF EXISTS");
                s.execute(
                    "CREATE TABLE d(id INT, v VARCHAR(30000), c CLOB, b BLOB)");

                PreparedStatement p = c.prepareStatement(
                    (String) statement[0]);

                if (statement[1] != null) {
                    ((Parameters) statement[1]).set(p);
                }

                p.execute();

                PreparedStatement other = c.prepareStatement(
                    "INSERT INTO o VALUES (1)");

                s.execute((String) statement[2]);

                for (int i = 0; i < 3; i++) {
                    if (statement[1] != null) {
                        ((Parameters) statement[1]).set(p);
                    }

                    try {
                        p.execute();
                        fail(message);
                    } catch (SQLException e) {
                        assertEquals(message + ": " + e, "07502",
                                     e.getSQLState());
                    }

                    // the others are not affected
                    assertEquals(message, 1, other.executeUpdate());
                    assertEquals(message, "1",
                                 get(c.createStatement(), "VALUES 1"));
                }

                p.close();
            }

            assertEquals(protocol, "24", get(s, "SELECT COUNT(*) FROM o"));
            c.close();

            if (server != null) {
                check(protocol, "ok", start(() -> server.shutdown()));
            }

            s.execute("SHUTDOWN");
        }
    }
}
