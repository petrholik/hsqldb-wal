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

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import org.hsqldb.jdbc.JDBCBlob;
import org.hsqldb.jdbc.JDBCClob;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * An error in an operation with a Clob or Blob that uses the server, for
 * example position() of a value that was deleted, closed the connection
 * (08006) with its transaction. The error is now returned to the program, the
 * same one as without a network.
 */
@ForSubject(Session.class)
public class LobNetworkErrorTest extends WaitTestCase {

    private interface Get {
        Object get(Clob clob, Blob blob) throws Exception;
    }

    private static final Get[] operations = {
        (c, b) -> c.length(), (c, b) -> c.getSubString(1, 2),
        (c, b) -> c.getSubString(3, 100), (c, b) -> c.getSubString(0, 1),
        (c, b) -> c.getSubString(1, -1), (c, b) -> c.position("lo", 1),
        (c, b) -> c.position("lo", 0), (c, b) -> c.position("lo", 5),
        (c, b) -> c.position("lo", 100), (c, b) -> c.position("", 1),
        (c, b) -> c.position(new JDBCClob("ll"), 1),
        (c, b) -> c.position(c, 1), (c, b) -> c.getCharacterStream(),
        (c, b) -> c.getCharacterStream(2, 3),
        (c, b) -> c.getCharacterStream(2, 100),
        (c, b) -> c.setString(1, "q"), (c, b) -> c.setString(0, "q"), (c,
        b) -> {
        c.truncate(2);

        return c.length() + c.getSubString(1, 10);
    }, (c, b) -> {
        c.free();

        return c.length();
    }, (c, b) -> b.length(), (c, b) -> b.getBytes(1, 2),
        (c, b) -> b.getBytes(2, 100), (c, b) -> b.getBytes(0, 1),
        (c, b) -> b.getBytes(1, -1),
        (c, b) -> b.position(new byte[]{ 3 }, 1),
        (c, b) -> b.position(new byte[]{ 3 }, 0),
        (c, b) -> b.position(new byte[]{ 3 }, 4),
        (c, b) -> b.position(new byte[]{ 3 }, 100),
        (c, b) -> b.position(new JDBCBlob(new byte[]{ 2, 3 }), 1),
        (c, b) -> b.position(b, 1), (c, b) -> b.getBinaryStream(),
        (c, b) -> b.getBinaryStream(2, 2),
        (c, b) -> b.getBinaryStream(2, 100),
        (c, b) -> b.setBytes(1, new byte[]{ 9 }), (c, b) -> {
        b.truncate(2);

        return b.length() + Arrays.toString(b.getBytes(1, 10));
    }, (c, b) -> {
        b.free();

        return b.length();
    } };

    private static String getText(Object o) throws Exception {

        StringBuilder sb = new StringBuilder();
        int           i;

        if (o instanceof Reader) {
            while ((i = ((Reader) o).read()) >= 0) {
                sb.append((char) i);
            }
        } else if (o instanceof InputStream) {
            while ((i = ((InputStream) o).read()) >= 0) {
                sb.append(i).append(' ');
            }
        } else if (o instanceof byte[]) {
            sb.append(Arrays.toString((byte[]) o));
        } else {
            sb.append(o);
        }

        return sb.toString();
    }

    protected void setUp() throws Exception {

        open("MVLOCKS");
        s.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB(1K),"
                  + " b BLOB(1K))");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /**
     * Returns the results of all operations, and checks that the connection
     * can be used after each of them.
     */
    private String[] getResults(Connection c, boolean isMissing)
    throws Exception {

        String[] results = new String[operations.length];

        c.setAutoCommit(false);

        for (int i = 0; i < operations.length; i++) {
            s.execute("DELETE FROM l");
            s.execute("INSERT INTO l VALUES (1, 'hello', X'010203')");

            Clob clob;
            Blob blob;

            try (Statement q = c.createStatement();
                 ResultSet rs = q.executeQuery("SELECT c, b FROM l")) {
                rs.next();

                clob = rs.getClob(1);
                blob = rs.getBlob(2);
            }

            c.commit();

            if (isMissing) {
                s.execute("DELETE FROM l");
                s.execute("CHECKPOINT");
            }

            try (Statement q = c.createStatement()) {
                q.execute("INSERT INTO o VALUES (" + i + ")");
            }

            String result;

            try {
                result = getText(operations[i].get(clob, blob));
            } catch (SQLException e) {
                result = e.getSQLState();
            } catch (IOException e) {

                // the stream of a value whose length is known
                result = String.valueOf(e.getMessage());

                if (result.contains("lob is no longer valid")) {
                    result = missing;
                }
            }

            results[i] = result;

            // the transaction goes on
            c.commit();
            assertEquals(i + ": " + result, "1",
                         get(s, "SELECT COUNT(*) FROM o WHERE id = " + i));
        }

        s.execute("DELETE FROM o");

        return results;
    }

    private static final String missing = "0F502";

    public void testAllOperations() throws Exception {

        String[] expected;

        try (Connection c = connect()) {
            expected = getResults(c, false);

            checkMissing(expected, getResults(c, true), 20);
        }

        for (boolean isHttp : new boolean[]{ false, true }) {
            Server server = startServer(db, isHttp);

            try (Connection c = connect(server)) {
                assertEquals(Arrays.toString(expected),
                             Arrays.toString(getResults(c, false)));
                checkMissing(expected, getResults(c, true), 25);
            } finally {
                server.stop();
            }
        }
    }

    /** some errors and lengths are known without the value */
    private void checkMissing(String[] expected, String[] results, int min) {

        int count = 0;

        for (int i = 0; i < results.length; i++) {
            if (results[i].equals(missing)) {
                count++;
            } else {
                assertEquals(i + ": " + Arrays.toString(results), expected[i],
                             results[i]);
            }
        }

        assertTrue(Arrays.toString(results), count >= min);
    }

    /** a missing value used by a statement */
    public void testStatements() throws Exception {

        for (boolean isHttp : new boolean[]{ false, true }) {
            Server server = startServer(db, isHttp);

            try (Connection c = connect(server);
                 Statement q = c.createStatement()) {
                s.execute("INSERT INTO l VALUES (1, 'hello', X'010203')");

                Clob clob;

                try (ResultSet rs = q.executeQuery("SELECT c FROM l")) {
                    rs.next();

                    clob = rs.getClob(1);
                }

                s.execute("DELETE FROM l");
                s.execute("CHECKPOINT");

                for (String sql : new String[]{
                    "SELECT CHAR_LENGTH(CAST(? AS CLOB(1K))) FROM t",
                    "SELECT UPPER(COALESCE(?, c)) FROM l RIGHT JOIN t ON TRUE",
                    "INSERT INTO l(id, c) VALUES (2, ?)",
                    "SELECT id FROM t WHERE CAST(? AS CLOB(1K)) = 'x'" }) {
                    try (PreparedStatement p = c.prepareStatement(sql)) {
                        p.setClob(1, clob);
                        p.execute();
                        fail(sql);
                    } catch (SQLException e) {
                        assertEquals(sql + e, "0F502", e.getSQLState());
                    }

                    assertEquals("0", get(q, "SELECT COUNT(*) FROM l"));
                }
            } finally {
                server.stop();
            }
        }
    }
}
