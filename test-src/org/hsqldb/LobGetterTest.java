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

import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import org.hsqldb.jdbc.JDBCBlob;
import org.hsqldb.jdbc.JDBCClob;
import org.hsqldb.jdbc.JDBCResultSet;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * The getters of a ResultSet and a CallableStatement for a CLOB or a BLOB that
 * does not exist any more threw an exception that is not an SQLException, as
 * did some getters on the insert row.
 */
@ForSubject(JDBCResultSet.class)
public class LobGetterTest extends WaitTestCase {

    private interface Getter {
        Object get(ResultSet rs, int index) throws Exception;
    }

    private static final Getter[] clobGetters = {
        (rs, i) -> rs.getString(i), (rs, i) -> rs.getNString(i),
        (rs, i) -> rs.getString("C"), (rs, i) -> rs.getCharacterStream(i),
        (rs, i) -> rs.getNCharacterStream(i), (rs, i) -> rs.getAsciiStream(i),
        (rs, i) -> rs.getObject(i, String.class),
        (rs, i) -> rs.getClob(i).getSubString(1,
            (int) rs.getClob(i).length()),
        (rs, i) -> rs.getClob(i).getCharacterStream(),
        (rs, i) -> rs.getClob(i).getAsciiStream()
    };
    private static final Getter[] blobGetters = {
        (rs, i) -> rs.getBytes(i), (rs, i) -> rs.getBytes("B"),
        (rs, i) -> rs.getBinaryStream(i),
        (rs, i) -> rs.getObject(i, byte[].class),
        (rs, i) -> rs.getBlob(i).getBytes(1, (int) rs.getBlob(i).length()),
        (rs, i) -> rs.getBlob(i).getBinaryStream()
    };

    private static String getText(Object o) throws Exception {

        StringBuilder sb = new StringBuilder();
        int           i;

        if (o instanceof Reader) {
            while ((i = ((Reader) o).read()) >= 0) {
                sb.append((char) i);
            }
        } else if (o instanceof InputStream) {
            while ((i = ((InputStream) o).read()) >= 0) {
                sb.append((char) i);
            }
        } else if (o instanceof byte[]) {
            sb.append(new String((byte[]) o));
        } else {
            sb.append(o);
        }

        return sb.toString();
    }

    private Server server;

    protected void setUp() throws Exception {

        open("MVLOCKS");
        s.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB(1M), b BLOB(1M))");

        server = startServer(db, false);
    }

    protected void tearDown() throws Exception {
        server.stop();
        s.execute("SHUTDOWN");
    }

    /** the kinds of connections */
    private Connection connect(int i) throws SQLException {

        switch (i) {

            case 0 :
                return connect();

            case 1 :
                return connect(server);

            case 2 :
                return java.sql.DriverManager.getConnection(
                    db.url + ";memory_lobs=true", "SA", "");

            default :
                return java.sql.DriverManager.getConnection(
                    "jdbc:hsqldb:hsql://localhost:" + server.getPort()
                    + "/wait;memory_lobs=true", "SA", "");
        }
    }

    private void insert() throws SQLException {
        s.execute("DELETE FROM l");
        s.execute("INSERT INTO l VALUES (1, 'hello', X'68656c6c6f'),"
                  + " (2, NULL, NULL), (3, '', X'')");
    }

    public void testValues() throws Exception {

        insert();

        for (int i = 0; i < 4; i++) {
            try (Connection c = connect(i);
                 Statement q = c.createStatement();
                 ResultSet rs = q.executeQuery("SELECT * FROM l ORDER BY id")) {
                for (String text : new String[]{ "hello", null, "" }) {
                    assertTrue(rs.next());

                    for (int j = 0; j < clobGetters.length; j++) {
                        if (text != null || j < 7) {
                            check(i + " clob " + j, text, clobGetters[j], rs,
                                  2);
                        }
                    }

                    for (int j = 0; j < blobGetters.length; j++) {
                        if (text != null || j < 4) {
                            check(i + " blob " + j, text, blobGetters[j], rs,
                                  3);
                        }
                    }

                    // the getters of the other type are refused
                    if (text != null) {
                        checkRefused("42561", clobGetters[0], rs, 3);
                        checkRefused("42561", clobGetters[3], rs, 3);
                        checkRefused("42561", blobGetters[0], rs, 2);
                        checkRefused("42561", blobGetters[2], rs, 2);
                    }
                }
            }
        }
    }

    private static void check(String message, String expected, Getter getter,
                              ResultSet rs, int index) throws Exception {

        Object result = getter.get(rs, index);

        if (expected == null) {
            assertNull(message, result);
            assertTrue(message, rs.wasNull());
        } else {
            assertEquals(message, expected, getText(result));
            assertFalse(message, rs.wasNull());
        }
    }

    private static void checkRefused(String state, Getter getter,
                                     ResultSet rs, int index)
    throws Exception {

        try {
            getter.get(rs, index);
            fail(state);
        } catch (SQLException e) {
            assertEquals(state, e.getSQLState());
        }
    }

    /** the values are deleted while the result is read */
    public void testMissingValues() throws Exception {

        // over a network, the length is not known before the getter is called
        for (int i : new int[]{ 1, 3 }) {
            try (Connection c = connect(i);
                 Statement q = c.createStatement()) {
                for (int j = 0; j < clobGetters.length + blobGetters.length;
                        j++) {
                    boolean isClob = j < clobGetters.length;

                    insert();

                    try (ResultSet rs = q.executeQuery("SELECT * FROM l")) {
                        rs.next();
                        s.execute("DELETE FROM l");
                        s.execute("CHECKPOINT");
                        checkRefused("0F502",
                                     isClob ? clobGetters[j]
                                            : blobGetters[j
                                                          - clobGetters
                                                              .length], rs,
                                     isClob ? 2
                                            : 3);

                        // the other columns can be read
                        assertEquals(1, rs.getInt(1));
                    }
                }
            }
        }
    }

    /** the values that have been set for a new row */
    public void testInsertRow() throws Exception {

        for (int i = 0; i < 2; i++) {
            s.execute("DELETE FROM l");

            try (Connection c = connect(i);
                 Statement q = c.createStatement(ResultSet.TYPE_FORWARD_ONLY,
                                                 ResultSet.CONCUR_UPDATABLE);
                 ResultSet rs = q.executeQuery("SELECT * FROM l")) {
                rs.moveToInsertRow();
                rs.updateInt(1, 1);

                for (int j = 0; j < 2; j++) {
                    if (j == 0) {
                        rs.updateString(2, "hello");
                        rs.updateBytes(3, "hello".getBytes());
                    } else {
                        rs.updateClob(2, new JDBCClob("hello"));
                        rs.updateBlob(3, new JDBCBlob("hello".getBytes()));
                    }

                    for (int k : new int[]{ 0, 1, 2, 3, 4, 5, 7, 8, 9 }) {
                        check("clob " + k, "hello", clobGetters[k], rs, 2);
                    }

                    for (int k : new int[]{ 0, 1, 2, 4, 5 }) {
                        check("blob " + k, "hello", blobGetters[k], rs, 3);
                    }
                }

                // a stream can be read only once, by the INSERT
                rs.updateCharacterStream(2, new StringReader("text"));
                checkRefused("42561", clobGetters[0], rs, 2);
                checkRefused("42561", clobGetters[3], rs, 2);
                rs.insertRow();
            }

            assertEquals("1 text 68656c6c6f",
                         get(s, "SELECT id, c, RAWTOHEX(b) FROM l"));
        }
    }

    public void testCallableStatement() throws Exception {

        s.execute("CREATE PROCEDURE p(OUT pc CLOB(1K), OUT pb BLOB(1K))"
                  + " READS SQL DATA BEGIN ATOMIC SET pc = (SELECT c FROM l"
                  + " WHERE id = 1); SET pb = (SELECT b FROM l WHERE id = 1);"
                  + " END");

        for (int i = 0; i < 2; i++) {
            try (Connection c = connect(i);
                 CallableStatement p = c.prepareCall("CALL p(?, ?)")) {
                p.registerOutParameter(1, Types.CLOB);
                p.registerOutParameter(2, Types.BLOB);

                Action[] getters = {
                    () -> getText(p.getCharacterStream(1)),
                    () -> getText(p.getNCharacterStream(1)),
                    () -> getText(p.getClob(1).getCharacterStream()),
                    () -> getText(p.getClob(1).getAsciiStream()),
                    () -> p.getClob(1).getSubString(1, 10),
                    () -> p.getBytes(2), () -> p.getBlob(2).getBytes(1, 10)
                };

                for (int j = 0; j < getters.length; j++) {
                    insert();
                    p.execute();
                    getters[j].run();
                    p.execute();
                    s.execute("DELETE FROM l");
                    s.execute("CHECKPOINT");

                    if (i == 0) {

                        // the length of the value can be known
                        continue;
                    }

                    try {
                        getters[j].run();
                        fail("" + j);
                    } catch (SQLException e) {
                        assertEquals("" + j, "0F502", e.getSQLState());
                    }
                }
            }
        }
    }
}
