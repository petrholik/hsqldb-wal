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
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A CHECKPOINT of another session does not delete the LOBs that are stored for
 * a statement that is not executed yet. The rows of a batch lost them and the
 * batch failed.
 */
@ForSubject(SessionData.class)
public class LobCheckpointTest extends WaitTestCase {

    private interface Setter {
        void set(PreparedStatement p, int i, String value) throws Exception;
    }

    private static final Setter[] clobs = {
        (p, i, v) -> p.setString(i, v),
        (p, i, v) -> p.setObject(i, v),
        (p, i, v) -> p.setCharacterStream(i, new StringReader(v)),
        (p, i, v) -> p.setCharacterStream(i, new StringReader(v), v.length()),
        (p, i, v) -> p.setClob(i, new StringReader(v)),
        (p, i, v) -> {
            Clob clob = p.getConnection().createClob();

            clob.setString(1, v);
            p.setClob(i, clob);
        }
    };
    private static final Setter[] blobs = {
        (p, i, v) -> p.setBytes(i, v.getBytes("US-ASCII")),
        (p, i, v) -> p.setBinaryStream(i, stream(v)),
        (p, i, v) -> p.setBinaryStream(i, stream(v), v.length()),
        (p, i, v) -> p.setBlob(i, stream(v)),
        (p, i, v) -> {
            Blob blob = p.getConnection().createBlob();

            blob.setBytes(1, v.getBytes("US-ASCII"));
            p.setBlob(i, blob);
        }
    };

    private static InputStream stream(String value) throws IOException {
        return new ByteArrayInputStream(value.getBytes("US-ASCII"));
    }

    protected void setUp() throws Exception {
        create("MVLOCKS");
    }

    private void create(String mode) throws Exception {

        open(mode);
        s.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB(1M),"
                  + " b BLOB(1M))");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /** a checkpoint deletes LOBs only when some have become unused */
    private void checkpoint(int count) throws SQLException {

        for (int i = 0; i < count; i++) {
            s.execute("INSERT INTO l VALUES (-1, 'unused', X'00')");
            s.execute("DELETE FROM l WHERE id = -1");
            s.execute("CHECKPOINT");
        }
    }

    private int getLobCount() throws SQLException {
        return Integer.parseInt(
            get(s, "SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS"));
    }

    private String rows() throws SQLException {

        StringBuilder b = new StringBuilder();

        try (Statement q = admin.createStatement();
             ResultSet r = q.executeQuery("SELECT * FROM l ORDER BY id")) {
            while (r.next()) {
                b.append(r.getInt(1)).append('=').append(r.getString(2));

                byte[] bytes = r.getBytes(3);

                b.append('/').append(bytes == null ? null
                                                   : new String(bytes,
                                                       0, bytes.length));
                b.append(' ');
            }
        }

        return b.toString().trim();
    }

    public void testBatch() throws Exception {

        for (String mode : MODES) {
            s.execute("SHUTDOWN");
            create(mode);

            for (boolean isAutoCommit : new boolean[]{ true, false }) {
                for (int count = 1; count < 4; count++) {
                    checkBatch(mode + " " + isAutoCommit + " " + count,
                               isAutoCommit, count);
                }
            }
        }
    }

    private void checkBatch(String message, boolean isAutoCommit,
                            int count) throws Exception {

        String expected = "";

        try (Connection c = connect();
             PreparedStatement p = c.prepareStatement(
                 "INSERT INTO l VALUES (?, ?, ?)")) {
            c.setAutoCommit(isAutoCommit);

            int max = Math.max(clobs.length, blobs.length);

            for (int i = 0; i < max; i++) {
                p.setInt(1, i);
                clobs[i % clobs.length].set(p, 2, "c" + i);
                blobs[i % blobs.length].set(p, 3, "b" + i);
                p.addBatch();
                checkpoint(count);

                expected += i + "=c" + i + "/b" + i + " ";
            }

            p.executeBatch();

            if (!isAutoCommit) {
                c.commit();
            }

            checkpoint(count);
        }

        assertEquals(message, expected.trim(), rows());
        s.execute("DELETE FROM l");
        s.execute("CHECKPOINT");
        assertEquals(message, 0, getLobCount());
    }

    /** a commit or a rollback of the same session does not end the batch */
    public void testOtherStatementsOfTheSession() throws Exception {

        try (Connection c = connect();
             Statement q = c.createStatement();
             PreparedStatement p = c.prepareStatement(
                 "INSERT INTO l VALUES (?, ?, ?)")) {
            c.setAutoCommit(false);

            for (int i = 0; i < 6; i++) {
                p.setInt(1, i);
                p.setString(2, "c" + i);
                p.setBytes(3, null);
                p.addBatch();
                q.execute("INSERT INTO l VALUES (" + (i + 100)
                          + ", 'other', NULL)");

                if (i % 2 == 0) {
                    c.commit();
                } else {
                    c.rollback();
                }

                checkpoint(i % 3);
            }

            p.executeBatch();
            c.commit();
        }

        assertEquals("0=c0/null 1=c1/null 2=c2/null 3=c3/null 4=c4/null"
                     + " 5=c5/null 100=other/null 102=other/null"
                     + " 104=other/null", rows());
        checkpoint(2);
        assertEquals(9, getLobCount());
    }

    /** a stream stays the value of the parameter for the next execution */
    public void testStreamIsUsedAgain() throws Exception {

        try (Connection c = connect();
             PreparedStatement p = c.prepareStatement(
                 "INSERT INTO l VALUES (?, ?, ?)")) {
            p.setCharacterStream(2, new StringReader("text"));
            p.setBinaryStream(3, stream("bytes"));

            for (int i = 0; i < 4; i++) {
                p.setInt(1, i);
                p.execute();
                assertEquals(i + "=text/bytes", rows());
                s.execute("DELETE FROM l");
                checkpoint(i);
                assertEquals(2, getLobCount());
            }

            // the last use of these streams
            p.setCharacterStream(2, new StringReader("text 2"));
            p.setBinaryStream(3, stream("bytes 2"));
            p.execute();
            assertEquals("3=text 2/bytes 2", rows());
            checkpoint(1);
            assertEquals(2, getLobCount());
        }
    }

    /** a stream that waits for checkpoints after the first bytes */
    private class CheckpointStream extends InputStream {

        final int     count;
        final boolean isWaiting;
        int           position;

        CheckpointStream(int count, boolean isWaiting) {
            this.count     = count;
            this.isWaiting = isWaiting;
        }

        public int read() throws IOException {

            if (position == 3) {
                try {

                    // until the previous parameter is stored
                    for (int i = 0; isWaiting && getLobCount() == 0; i++) {
                        assertTrue("not stored", i < 500);
                        Thread.sleep(10);
                    }

                    checkpoint(count);
                } catch (Exception e) {
                    throw new IOException(e);
                }
            }

            return position++ < 6 ? 'x'
                                  : -1;
        }
    }

    private void checkContentsDuringCheckpoint(Connection c, boolean isLarge,
            boolean isHttp) throws Exception {

        char[] large = new char[isLarge ? 700000
                                        : 5];

        Arrays.fill(large, 'c');

        String text = new String(large);

        for (int count = 1; count < 4; count++) {
            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO l VALUES (?, ?, ?)")) {
                p.setInt(1, count);
                p.setString(2, text);
                p.setBinaryStream(3, new CheckpointStream(count,
                    !isHttp));
                p.execute();
                p.setInt(1, count + 10);
                p.setString(2, text);
                p.setBinaryStream(3, new CheckpointStream(count,
                    !isHttp));
                p.addBatch();
                p.executeBatch();
            }

            assertEquals(count + "=" + text + "/xxxxxx " + (count + 10) + "="
                         + text + "/xxxxxx", rows());
            s.execute("DELETE FROM l");
            s.execute("CHECKPOINT");
            assertEquals(0, getLobCount());
        }
    }

    /** the LOBs of a request are stored before it is executed */
    public void testCheckpointDuringTheRequest() throws Exception {

        for (boolean isLarge : new boolean[]{ false, true }) {
            try (Connection c = connect()) {
                checkContentsDuringCheckpoint(c, isLarge, false);
            }
        }
    }

    public void testCheckpointDuringTheRequestOverNetwork() throws Exception {

        // small contents of a client can stay in a buffer until the end, and
        // an HTTP client sends the whole request at the end
        for (boolean isHttp : new boolean[]{ false, true }) {
            Server server = startServer(db, isHttp);

            try (Connection c = connect(server)) {
                checkContentsDuringCheckpoint(c, true, isHttp);
            } finally {
                server.stop();
            }
        }
    }

    private interface End {
        void run(Connection c, PreparedStatement p) throws Exception;
    }

    /** the LOBs are deleted when they are not needed any more */
    public void testUnusedLobsAreDeleted() throws Exception {

        End[] ends = {
            (c, p) -> p.clearBatch(),
            (c, p) -> p.close(),
            (c, p) -> c.close(),
            (c, p) -> getSession(c).resetSession(),
            (c, p) -> {
                try {
                    p.executeBatch();
                    fail();
                } catch (SQLException e) {
                    assertEquals("23505", e.getSQLState());
                }
            },
            (c, p) -> {
                c.setAutoCommit(false);
                s.execute("DELETE FROM l");
                p.executeBatch();
                c.rollback();
            }
        };

        for (int i = 0; i < ends.length; i++) {
            s.execute("DELETE FROM l");
            s.execute("INSERT INTO l VALUES (1, 'row', NULL)");
            checkpoint(1);
            assertEquals("start " + i, 1, getLobCount());

            Connection        c = connect();
            PreparedStatement p = c.prepareStatement(
                "INSERT INTO l VALUES (?, ?, ?)");

            p.setInt(1, 1);
            p.setString(2, "text");
            p.setBytes(3, new byte[3]);
            p.addBatch();
            p.setInt(1, 2);
            p.setBinaryStream(3, stream("stream"));
            p.addBatch();
            checkpoint(3);

            // both rows of the batch use the same text
            assertEquals("held " + i, 4, getLobCount());
            ends[i].run(c, p);

            // until then the stream is kept for the next execution
            if (i != 2) {
                p.close();
            }

            checkpoint(1);
            assertEquals("end " + i, i == 5 ? 0
                                            : 1, getLobCount());
            c.close();
        }
    }

    /** an open batch does not keep the other LOBs */
    public void testOtherLobsAreDeleted() throws Exception {

        s.execute("INSERT INTO l VALUES (-5, 'before', X'01')");
        s.execute("INSERT INTO l VALUES (-6, 'stays', NULL)");

        try (Connection c = connect();
             PreparedStatement p = c.prepareStatement(
                 "INSERT INTO l VALUES (?, ?, NULL)")) {
            for (int i = 0; i < 3; i++) {
                p.setInt(1, i);
                p.setString(2, "batch " + i);
                p.addBatch();
                s.execute("INSERT INTO l SELECT i + 1000, 'text', X'0102'"
                          + " FROM UNNEST(SEQUENCE_ARRAY(1, 700, 1)) AS q(i)");
                s.execute("INSERT INTO l VALUES (" + (i - 10)
                          + ", 'between', NULL)");
                s.execute("DELETE FROM l WHERE id > 1000 OR id = -5");

                // the first one keeps all LOBs after a new one of a session
                checkpoint(2);
                assertEquals(1 + 2 * (i + 1), getLobCount());
            }

            p.executeBatch();
        }

        assertEquals("-10=between/null -9=between/null -8=between/null"
                     + " -6=stays/null 0=batch 0/null 1=batch 1/null"
                     + " 2=batch 2/null", rows());
        checkpoint(1);
        assertEquals(7, getLobCount());
        s.execute("DELETE FROM l");
        s.execute("CHECKPOINT");
        assertEquals(0, getLobCount());
    }

    /** a LOB changed by the program before it is stored in a row */
    public void testChangedLob() throws Exception {

        s.execute("INSERT INTO l VALUES (1, 'text', X'616263')");

        try (Connection c = connect();
             Statement q = c.createStatement(
                 ResultSet.TYPE_SCROLL_INSENSITIVE,
                 ResultSet.CONCUR_UPDATABLE);
             ResultSet r = q.executeQuery("SELECT * FROM l")) {
            assertTrue(r.next());

            Clob clob = r.getClob(2);
            Blob blob = r.getBlob(3);

            clob.setString(1, "T");
            blob.setBytes(1, new byte[]{ 'A' });
            checkpoint(1);
            r.updateClob(2, clob);
            r.updateBlob(3, blob);
            r.updateRow();
        }

        assertEquals("1=Text/Abc", rows());
    }

    /** a checkpoint can come right after a new LOB was created */
    public void testRunningCheckpoints() throws Exception {

        for (String mode : MODES) {
            s.execute("SHUTDOWN");
            create(mode);

            Connection      other = connect();
            final boolean[] stop  = new boolean[1];
            Running         r     = start(() -> {
                try (Statement q = other.createStatement()) {
                    for (int i = 0; !stop[0]; i++) {
                        q.execute("INSERT INTO l VALUES (-1, 'x', NULL)");
                        q.execute("DELETE FROM l WHERE id = -1");
                        q.execute("CHECKPOINT");
                    }
                }
            });

            try (Connection c = connect();
                 Statement q = c.createStatement();
                 PreparedStatement p = c.prepareStatement(
                     "INSERT INTO l VALUES (?, ?, ?)")) {
                for (int i = 0; i < 400; i++) {
                    if (i % 2 == 0) {
                        p.setInt(1, i);
                        p.setString(2, "c" + i);
                        p.setBytes(3, new byte[]{ 'b' });
                        p.execute();
                    } else {
                        q.execute("INSERT INTO l VALUES (" + i + ", 'c" + i
                                  + "', X'62')");
                    }
                }
            } finally {
                stop[0] = true;
            }

            check(mode, "ok", r);
            other.close();

            StringBuilder expected = new StringBuilder();

            for (int i = 0; i < 400; i++) {
                expected.append(i).append("=c").append(i).append("/b ");
            }

            assertEquals(mode, expected.toString().trim(), rows());
        }
    }
}
