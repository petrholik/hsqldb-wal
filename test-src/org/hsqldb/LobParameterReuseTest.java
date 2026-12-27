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
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import org.hsqldb.jdbc.JDBCBlob;
import org.hsqldb.jdbc.JDBCClob;
import org.hsqldb.jdbc.JDBCPreparedStatement;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A prepared statement can be executed again with the same CLOB and BLOB
 * parameters. The driver sent only the id of the value of the first execution.
 * Over a network the id was not known any more: an INSERT of a BLOB reported
 * success and stored a row that could not be read, other statements failed.
 * Without a network, the same happened after the first row was deleted.
 */
@ForSubject(JDBCPreparedStatement.class)
public class LobParameterReuseTest extends WaitTestCase {

    private static final int notSet = -424;

    private Server     server;
    private Server     webServer;
    private Connection c;

    protected void setUp() throws Exception {

        open("MVLOCKS");
        s.execute("CREATE TABLE l(id INT GENERATED ALWAYS AS IDENTITY,"
                  + " c CLOB(1M), b BLOB(1M), x INT)");

        server    = startServer(db, false);
        webServer = startServer(db, true);
    }

    protected void tearDown() throws Exception {

        if (c != null) {
            c.close();
        }

        server.stop();
        webServer.stop();
        s.execute("SHUTDOWN");
    }

    private static final String[] kinds = { "embedded", "hsql", "http" };

    private void connect(String kind) throws SQLException {

        if (c != null) {
            c.close();
        }

        c = kind.equals("embedded") ? db.connect()
                                    : connect(kind.equals("hsql") ? server
                                                                  : webServer);
    }

    /** sets a value that is not a stream */
    private interface Setter {
        void set(PreparedStatement p, int index, String text)
        throws SQLException;
    }

    private static final Setter[] clobSetters = {
        (p, i, text) -> p.setString(i, text),
        (p, i, text) -> p.setObject(i, text),
        (p, i, text) -> p.setObject(i, text, Types.CLOB),
        (p, i, text) -> p.setNString(i, text),
        (p, i, text) -> p.setClob(i, new JDBCClob(text)),
        (p, i, text) -> p.setObject(i, new JDBCClob(text)), (p, i, text) -> {
        Clob clob = p.getConnection().createClob();

        clob.setString(1, text);
        p.setClob(i, clob);
    } };
    private static final Setter[] blobSetters = {
        (p, i, text) -> p.setBytes(i, text.getBytes()),
        (p, i, text) -> p.setObject(i, text.getBytes()),
        (p, i, text) -> p.setObject(i, text.getBytes(), Types.BLOB),
        (p, i, text) -> p.setBlob(i, new JDBCBlob(text.getBytes())),
        (p, i, text) -> p.setObject(i, new JDBCBlob(text.getBytes())),
        (p, i, text) -> {
        Blob blob = p.getConnection().createBlob();

        blob.setBytes(1, text.getBytes());
        p.setBlob(i, blob);
    } };
    private static final Setter[] clobStreams = {
        (p, i, text) -> p.setCharacterStream(i, new StringReader(text)),
        (p, i, text) -> p.setCharacterStream(i, new StringReader(text),
            text.length()),
        (p, i, text) -> p.setClob(i, new StringReader(text)),
        (p, i, text) -> p.setClob(i, new StringReader(text), text.length()),
        (p, i, text) -> p.setNCharacterStream(i, new StringReader(text))
    };
    private static final Setter[] blobStreams = {
        (p, i, text) -> p.setBinaryStream(i, stream(text)),
        (p, i, text) -> p.setBinaryStream(i, stream(text), text.length()),
        (p, i, text) -> p.setBlob(i, stream(text)),
        (p, i, text) -> p.setBlob(i, stream(text), text.length())
    };

    private static ByteArrayInputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes());
    }

    private static String getText(int length) {

        StringBuilder sb = new StringBuilder();

        while (sb.length() < length) {
            sb.append((char) ('a' + sb.length() % 23));
        }

        return sb.toString();
    }

    /** the texts of the CLOB, or of the BLOB, of all rows */
    private String getAll(boolean isClob) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("SELECT c, b FROM l ORDER BY id")) {
            while (rs.next()) {
                String text = isClob ? rs.getClob(1) == null ? null
                                                             : rs.getString(1)
                                     : rs.getBlob(2) == null ? null
                                                             : new String(
                                                                 rs.getBytes(
                                                                     2));

                sb.append(text).append(' ');
            }
        }

        return sb.toString().trim();
    }

    private void clear() throws SQLException {
        s.execute("DELETE FROM l");
        s.execute("CHECKPOINT");
    }

    public void testExecutions() throws Exception {

        // more than one block of the LOB file
        for (String text : new String[]{ "abc", "", getText(100000) }) {
            for (String kind : kinds) {
                connect(kind);

                for (int i = 0; i < 2; i++) {
                    boolean  isClob  = i == 0;
                    Setter[] setters = isClob ? clobSetters
                                              : blobSetters;
                    int      count   = kind.equals("http") || text.length() > 9
                                       ? 1
                                       : setters.length;

                    for (int j = 0; j < count; j++) {
                        checkExecutions(kind + " " + isClob + " " + j,
                                        setters[j], isClob, text);
                    }
                }
            }
        }
    }

    private void checkExecutions(String message, Setter setter, boolean isClob,
                                 String text) throws SQLException {

        String column = isClob ? "c"
                               : "b";
        String length = isClob ? "CHAR_LENGTH"
                               : "OCTET_LENGTH";

        clear();

        // the rows of the previous execution are deleted
        try (PreparedStatement p = c.prepareStatement("INSERT INTO l(" + column
                + ", x) VALUES (?, ?)")) {
            setter.set(p, 1, text);

            for (int i = 0; i < 3; i++) {
                p.setInt(2, i);
                assertEquals(message, 1, p.executeUpdate());
                assertEquals(message, text, getAll(isClob));
                clear();
            }

            // or they are kept
            p.executeUpdate();
            p.executeUpdate();
            assertEquals(message, (text + " " + text).trim(), getAll(isClob));
        }

        try (PreparedStatement p = c.prepareStatement("UPDATE l SET " + column
                + " = ?")) {
            setter.set(p, 1, text);

            for (int i = 0; i < 3; i++) {
                assertEquals(message, 2, p.executeUpdate());
                assertEquals(message, (text + " " + text).trim(),
                             getAll(isClob));
                s.execute("UPDATE l SET c = NULL, b = NULL");
                s.execute("CHECKPOINT");
            }

            p.executeUpdate();
        }

        try (PreparedStatement p = c.prepareStatement("SELECT " + length
                + "(CAST(? AS " + (isClob ? "CLOB"
                                          : "BLOB") + "(1M))), id FROM l"
                + " WHERE " + column + " = ?")) {
            setter.set(p, 1, text);
            setter.set(p, 2, text);

            for (int i = 0; i < 3; i++) {
                try (ResultSet rs = p.executeQuery()) {
                    for (int j = 0; j < 2; j++) {
                        assertTrue(message, rs.next());
                        assertEquals(message, text.length(), rs.getInt(1));
                    }

                    assertFalse(message, rs.next());
                }

                s.execute("CHECKPOINT");
            }
        }

        try (PreparedStatement p = c.prepareStatement("DELETE FROM l WHERE "
                + column + " = ? AND x = 1")) {
            setter.set(p, 1, text);

            for (int i = 0; i < 3; i++) {
                s.execute("UPDATE l SET x = 1");
                assertEquals(message, i == 0 ? 2
                                             : 0, p.executeUpdate());
                s.execute("CHECKPOINT");
            }
        }
    }

    public void testRollback() throws Exception {

        for (String kind : kinds) {
            connect(kind);
            c.setAutoCommit(false);
            clear();

            try (PreparedStatement p =
                    c.prepareStatement("INSERT INTO l(c, b) VALUES (?, ?)")) {
                p.setString(1, "abc");
                p.setBytes(2, "xyz".getBytes());

                for (int i = 0; i < 3; i++) {
                    p.executeUpdate();
                    c.rollback();
                    s.execute("CHECKPOINT");
                }

                p.executeUpdate();
                p.executeUpdate();
                c.commit();
                s.execute("CHECKPOINT");
            }

            assertEquals(kind, "abc abc", getAll(true));
            assertEquals(kind, "xyz xyz", getAll(false));
        }
    }

    /** the other parameters and NULL */
    public void testChangedParameters() throws Exception {

        for (String kind : kinds) {
            connect(kind);
            clear();

            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO l(c, b, x) VALUES (?, ?, ?)")) {
                p.setString(1, "c1");
                p.setBytes(2, "b1".getBytes());
                p.setInt(3, 1);
                p.executeUpdate();
                p.setString(1, "c2");
                p.executeUpdate();
                p.setNull(1, Types.CLOB);
                p.executeUpdate();
                p.setBytes(2, "b2".getBytes());
                p.executeUpdate();
                p.setString(1, "c3");
                p.setNull(2, Types.BLOB);
                p.setInt(3, 2);
                p.executeUpdate();
                p.executeUpdate();
                p.clearParameters();

                try {
                    p.executeUpdate();
                    fail(kind);
                } catch (SQLException e) {
                    assertEquals(kind, notSet, e.getErrorCode());
                }

                p.setString(1, "c4");
                p.setBytes(2, "b4".getBytes());
                p.setInt(3, 3);
                p.executeUpdate();
            }

            assertEquals(kind, "c1 c2 null null c3 c3 c4", getAll(true));
            assertEquals(kind, "b1 b1 b1 b2 null null b4", getAll(false));
        }
    }

    /** the contents at the time of the execution are used */
    public void testChangedObject() throws Exception {

        for (String kind : kinds) {
            connect(kind);
            clear();

            Clob clob = c.createClob();
            Blob blob = c.createBlob();

            try (PreparedStatement p =
                    c.prepareStatement("INSERT INTO l(c, b) VALUES (?, ?)")) {
                p.setClob(1, clob);
                p.setBlob(2, blob);

                for (int i = 1; i < 4; i++) {
                    clob.setString(1, "clob" + i);
                    blob.setBytes(1, ("blob" + i).getBytes());
                    p.executeUpdate();
                }
            }

            assertEquals(kind, "clob1 clob2 clob3", getAll(true));
            assertEquals(kind, "blob1 blob2 blob3", getAll(false));
        }
    }

    /** a statement that failed can be executed again */
    public void testFailedExecution() throws Exception {

        s.execute("ALTER TABLE l ADD CONSTRAINT u UNIQUE (x)");

        for (String kind : kinds) {
            connect(kind);
            clear();

            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO l(c, b, x) VALUES (?, ?, ?)")) {
                p.setString(1, "abc");
                p.setBytes(2, "xyz".getBytes());
                p.setInt(3, 1);
                p.executeUpdate();

                for (int i = 0; i < 2; i++) {
                    try {
                        p.executeUpdate();
                        fail(kind);
                    } catch (SQLException e) {
                        assertEquals(kind + e, "23505", e.getSQLState());
                    }

                    s.execute("CHECKPOINT");
                }

                p.setInt(3, 2);
                p.executeUpdate();
            }

            assertEquals(kind, "abc abc", getAll(true));
            assertEquals(kind, "xyz xyz", getAll(false));
        }
    }

    public void testBatch() throws Exception {

        for (String kind : kinds) {
            connect(kind);
            clear();

            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO l(c, b, x) VALUES (?, ?, ?)")) {
                p.setString(1, "c1");
                p.setBytes(2, "b1".getBytes());

                // three batches with the same values, then a changed one
                for (int i = 0; i < 4; i++) {
                    for (int j = 0; j < 4; j++) {
                        if (i == 3 && j == 2) {
                            p.setString(1, "c2");
                        }

                        p.setInt(3, j);
                        p.addBatch();
                    }

                    assertEquals(kind, 4, p.executeBatch().length);
                    assertEquals(kind, i == 3 ? "c1 c1 c2 c2"
                                              : "c1 c1 c1 c1", getAll(true));
                    assertEquals(kind, "b1 b1 b1 b1", getAll(false));
                    clear();
                }

                // without a batch
                p.executeUpdate();
                assertEquals(kind, "c2", getAll(true));
                assertEquals(kind, "b1", getAll(false));
            }
        }
    }

    public void testClearBatch() throws Exception {

        for (String kind : kinds) {
            connect(kind);
            clear();

            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO l(c, b, x) VALUES (?, ?, ?)")) {
                p.setString(1, "c1");
                p.setBytes(2, "b1".getBytes());
                p.setInt(3, 1);
                p.addBatch();
                p.addBatch();
                p.clearBatch();
                p.setInt(3, 2);
                p.addBatch();
                p.executeBatch();
                assertEquals(kind, "c1", getAll(true));
                assertEquals(kind, "b1", getAll(false));

                // the parameters are cleared, the rows of the batch are not
                p.addBatch();
                p.clearParameters();
                p.setNull(1, Types.CLOB);
                p.setBytes(2, "b2".getBytes());
                p.setInt(3, 3);
                p.addBatch();
                p.executeBatch();
                assertEquals(kind, "c1 c1 null", getAll(true));
                assertEquals(kind, "b1 b1 b2", getAll(false));

                // a stream was not read
                p.setCharacterStream(1, new StringReader("c3"));
                p.addBatch();
                p.clearBatch();
                p.addBatch();
                p.executeBatch();
            }

            assertEquals(kind, "c1 c1 null c3", getAll(true));
            assertEquals(kind, "b1 b1 b2 b2", getAll(false));
        }
    }

    /**
     * A stream is read once. In the same process its value is kept and can be
     * used again, over a network it must be set again.
     */
    public void testStreams() throws Exception {

        for (String kind : kinds) {
            connect(kind);

            for (int i = 0; i < 2; i++) {
                boolean  isClob  = i == 0;
                Setter[] setters = isClob ? clobStreams
                                          : blobStreams;
                int      count   = kind.equals("http") ? 1
                                                       : setters.length;

                for (int j = 0; j < count; j++) {
                    checkStreams(kind + " " + isClob + " " + j, setters[j],
                                 isClob, kind.equals("embedded"));
                }
            }
        }
    }

    private void checkStreams(String message, Setter setter, boolean isClob,
                              boolean isEmbedded) throws SQLException {

        String column = isClob ? "c"
                               : "b";

        clear();

        try (PreparedStatement p = c.prepareStatement("INSERT INTO l(" + column
                + ", x) VALUES (?, ?)")) {
            setter.set(p, 1, "abc");
            p.setInt(2, 1);
            p.executeUpdate();

            for (int i = 0; i < 2; i++) {
                try {
                    p.executeUpdate();
                    assertTrue(message, isEmbedded);
                } catch (SQLException e) {
                    assertFalse(message + e, isEmbedded);
                    assertEquals(message, notSet, e.getErrorCode());
                }
            }

            assertEquals(message, isEmbedded ? "abc abc abc"
                                             : "abc", getAll(isClob));
            clear();

            // the CHECKPOINT did not delete the value that is kept
            try {
                p.executeUpdate();
                assertTrue(message, isEmbedded);
            } catch (SQLException e) {
                assertFalse(message + e, isEmbedded);
                assertEquals(message, notSet, e.getErrorCode());
            }

            assertEquals(message, isEmbedded ? "abc"
                                             : "", getAll(isClob));
            clear();
            setter.set(p, 1, "def");
            p.executeUpdate();
            assertEquals(message, "def", getAll(isClob));
            clear();

            // one value for the rows of a batch
            setter.set(p, 1, "ghi");
            p.addBatch();
            p.addBatch();
            setter.set(p, 1, "jkl");
            p.addBatch();
            assertEquals(message, 3, p.executeBatch().length);
            assertEquals(message, "ghi ghi jkl", getAll(isClob));

            try {
                p.addBatch();
                p.executeBatch();
                assertTrue(message, isEmbedded);
            } catch (SQLException e) {
                assertFalse(message + e, isEmbedded);
                assertEquals(message, notSet, e.getErrorCode());
            }

            assertEquals(message, isEmbedded ? "ghi ghi jkl jkl"
                                             : "ghi ghi jkl", getAll(isClob));
        }
    }

    /** a Clob and a Blob of another database */
    public void testOtherDatabase() throws Exception {

        Db other = new Db("MVCC");

        try {
            other.s.execute("CREATE TABLE l(c CLOB(1K), b BLOB(1K))");
            other.s.execute("INSERT INTO l VALUES ('abc', X'78797a')");

            for (String kind : kinds) {
                connect(kind);

                try (ResultSet rs = other.s.executeQuery("SELECT * FROM l");
                     PreparedStatement p = c.prepareStatement(
                         "INSERT INTO l(c, b) VALUES (?, ?)")) {
                    rs.next();
                    clear();
                    p.setClob(1, rs.getClob(1));
                    p.setBlob(2, rs.getBlob(2));

                    for (int i = 0; i < 3; i++) {
                        p.executeUpdate();
                        assertEquals(kind, "abc", getAll(true));
                        assertEquals(kind, "xyz", getAll(false));
                        clear();
                    }

                    for (int i = 0; i < 2; i++) {
                        p.addBatch();
                        p.addBatch();
                        p.executeBatch();
                    }

                    assertEquals(kind, "abc abc abc abc", getAll(true));
                    assertEquals(kind, "xyz xyz xyz xyz", getAll(false));
                }
            }
        } finally {
            other.s.execute("SHUTDOWN");
        }
    }

    /** a Clob and a Blob of a row of the same database */
    public void testSameDatabase() throws Exception {

        for (String kind : kinds) {
            connect(kind);
            clear();
            s.execute("INSERT INTO l(c, b, x) VALUES ('abc', X'78797a', 1)");

            try (Statement q = c.createStatement();
                 PreparedStatement p = c.prepareStatement(
                     "INSERT INTO l(c, b) VALUES (?, ?)")) {
                try (ResultSet rs = q.executeQuery("SELECT c, b FROM l")) {
                    rs.next();
                    p.setClob(1, rs.getClob(1));
                    p.setBlob(2, rs.getBlob(2));
                }

                p.executeUpdate();
                p.executeUpdate();
                p.addBatch();
                p.executeBatch();
                assertEquals(kind, "abc abc abc abc", getAll(true));
                assertEquals(kind, "xyz xyz xyz xyz", getAll(false));

                // the last row that has the values keeps them
                s.execute("DELETE FROM l WHERE x = 1");
                s.execute("DELETE FROM l LIMIT 2");
                s.execute("CHECKPOINT");
                assertEquals(kind, "abc", getAll(true));
                assertEquals(kind, "xyz", getAll(false));
                p.executeUpdate();
                clear();

                try {
                    p.executeUpdate();
                    fail(kind);
                } catch (SQLException e) {
                    assertEquals(kind + e, "0F502", e.getSQLState());
                }

                assertEquals(kind, "", getAll(true));
            }
        }
    }

    public void testUpdatableResultSet() throws Exception {

        for (String kind : kinds) {
            connect(kind);
            clear();
            s.execute("INSERT INTO l(c, b, x) VALUES ('q', X'01', 1),"
                      + " ('q', X'01', 2), ('q', X'01', 3)");

            Clob clob = new JDBCClob("abc");
            Blob blob = new JDBCBlob("xyz".getBytes());

            try (Statement q = c.createStatement(ResultSet.TYPE_FORWARD_ONLY,
                                                 ResultSet.CONCUR_UPDATABLE);
                 ResultSet rs = q.executeQuery("SELECT c, b, x FROM l")) {
                while (rs.next()) {
                    if (rs.getInt(3) < 3) {
                        rs.updateClob(1, clob);
                        rs.updateBlob(2, blob);
                    } else {
                        rs.updateCharacterStream(1, new StringReader("def"));
                        rs.updateBinaryStream(2, stream("uvw"));
                    }

                    rs.updateRow();
                }
            }

            assertEquals(kind, "abc abc def", getAll(true));
            assertEquals(kind, "xyz xyz uvw", getAll(false));
        }
    }

    public void testCall() throws Exception {

        s.execute("CREATE PROCEDURE p1(IN pc CLOB(1K), IN pb BLOB(1K),"
                  + " OUT n INT) MODIFIES SQL DATA BEGIN ATOMIC"
                  + " INSERT INTO l(c, b) VALUES (pc, pb);"
                  + " SET n = CHAR_LENGTH(pc); END");
        s.execute("CREATE PROCEDURE p2(INOUT pc CLOB(1K)) READS SQL DATA"
                  + " SET pc = pc || 'x'");

        for (String kind : kinds) {
            connect(kind);
            clear();

            try (CallableStatement p = c.prepareCall("CALL p1(?, ?, ?)")) {
                p.registerOutParameter(3, Types.INTEGER);
                p.setString(1, "abc");
                p.setBytes(2, "xyz".getBytes());

                for (int i = 0; i < 3; i++) {
                    p.execute();
                    assertEquals(kind, 3, p.getInt(3));
                    assertEquals(kind, "abc", getAll(true));
                    assertEquals(kind, "xyz", getAll(false));
                    clear();
                }

                p.setString(1, "defg");
                p.execute();
                assertEquals(kind, 4, p.getInt(3));
                assertEquals(kind, "defg", getAll(true));
                assertEquals(kind, "xyz", getAll(false));
            }

            // the result is the value for the next call
            try (CallableStatement p = c.prepareCall("CALL p2(?)")) {
                p.registerOutParameter(1, Types.CLOB);
                p.setString(1, "a");

                for (String text : new String[]{ "ax", "axx", "axxx" }) {
                    p.execute();
                    assertEquals(kind, text,
                                 p.getClob(1).getSubString(1, 100));
                }
            }
        }
    }
}
