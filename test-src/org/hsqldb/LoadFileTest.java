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
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.file.Files;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import junit.framework.TestCase;

import org.hsqldb.jdbc.JDBCClob;
import org.hsqldb.testbase.ForSubject;

/**
 * LOAD_FILE with files of different lengths and encodings.
 */
@ForSubject(SessionData.class)
public class LoadFileTest extends TestCase {

    // around the sizes of the blocks
    private static final int[] sizes = {
        0, 1, 2, 3, 100, 16383, 16384, 16385, 32767, 32768, 32769, 262143,
        262144, 262145, 300000
    };
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("loadfile").toFile();
        open();
    }

    protected void tearDown() throws Exception {

        st.execute("SHUTDOWN");

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        connection = DriverManager.getConnection("jdbc:hsqldb:file:"
                + new File(dir, "db").getPath(), "SA", "");
        st         = connection.createStatement();
    }

    /** each third character has more than one byte in UTF-8 */
    private static String text(int length) {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < length; i++) {
            sb.append(i % 3 == 1
                      ? (i % 2 == 0 ? '\u010d' : '\u20ac')
                      : (char) ('a' + i % 26));
        }

        return sb.toString();
    }

    private void check(boolean compressed) throws Exception {

        st.execute("SET FILES LOB COMPRESSED " + compressed);
        st.execute("CREATE TABLE t (id INT GENERATED ALWAYS AS IDENTITY,"
                   + " e VARCHAR(20), n INT, c CLOB, b BLOB)");

        String[] encodings = { "UTF-8", "UTF-16", "UTF-16LE",
                               "windows-1250" };

        for (String encoding : encodings) {
            for (int size : sizes) {
                Files.write(new File(dir, "a.txt").toPath(),
                            text(size).getBytes(encoding));
                st.execute("INSERT INTO t (e, n, c, b) VALUES ('" + encoding
                           + "', " + size + ", LOAD_FILE('a.txt', '"
                           + encoding + "'), LOAD_FILE('a.txt'))");
            }
        }

        for (int i = 0; i < 2; i++) {
            int       count = 0;
            ResultSet rs    = st.executeQuery("SELECT e, n, c, b,"
                + " CHAR_LENGTH(c), OCTET_LENGTH(b), c = c || '' FROM t");

            while (rs.next()) {
                String message = rs.getString(1) + " " + rs.getInt(2);
                String text    = text(rs.getInt(2));

                assertEquals(message, text, rs.getString(3));
                assertEquals(message, text.length(), rs.getInt(5));

                byte[] bytes = text.getBytes(rs.getString(1));

                assertEquals(message, bytes.length, rs.getInt(6));
                assertTrue(message, Arrays.equals(bytes,
                    rs.getBlob(4).getBytes(1, bytes.length)));
                assertTrue(message, rs.getBoolean(7));

                count++;
            }

            assertEquals(encodings.length * sizes.length, count);

            // after opening
            st.execute(i == 0 ? "SHUTDOWN" : "CHECKPOINT DEFRAG");

            if (i == 0) {
                open();
            }
        }

        st.execute("DROP TABLE t");
    }

    public void testLoad() throws Exception {
        check(false);
    }

    public void testLoadCompressed() throws Exception {
        check(true);
    }

    public void testRefused() throws Exception {

        Files.write(new File(dir, "a.txt").toPath(), new byte[] { 65, 66 });

        for (String arguments : new String[] {
            "'b.txt'", "'b.txt', 'UTF-8'", "'a.txt', 'nothing'",
            "'../a.txt'", "'" + new File(dir, "a.txt").getAbsolutePath()
                .replace("a.txt", "../a.txt") + "'"
        }) {
            try {
                st.executeQuery("VALUES (LOAD_FILE(" + arguments + "))");
                fail(arguments);
            } catch (SQLException e) {}
        }

        // only an administrator
        st.execute("CREATE USER u PASSWORD 'u'");

        try (Connection other = DriverManager.getConnection(
                "jdbc:hsqldb:file:" + new File(dir, "db").getPath(), "U",
                "u")) {
            other.createStatement()
                 .executeQuery("VALUES (LOAD_FILE('a.txt'))");
            fail();
        } catch (SQLException e) {
            assertEquals("42507", e.getSQLState());
        }

        ResultSet rs = st.executeQuery(
            "VALUES (LOAD_FILE('a.txt', 'US-ASCII'))");

        rs.next();
        assertEquals("AB", rs.getString(1));
    }

    /** a value from another driver that has less characters than its length */
    public void testShortClob() throws Exception {

        st.execute("CREATE TABLE t (n INT, c CLOB)");

        PreparedStatement ps =
            connection.prepareStatement("INSERT INTO t VALUES (?, ?)");

        for (int size : sizes) {
            for (final int more : new int[] { 0, 1, 10, size, 40000 }) {
                final String text = text(size);
                Clob         clob = (Clob) java.lang.reflect.Proxy
                    .newProxyInstance(getClass().getClassLoader(),
                                      new Class[] { Clob.class },
                                      (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "length" :
                                return (long) text.length() + more;

                            case "getCharacterStream" :
                                return new StringReader(text);

                            default :
                                return method.invoke(new JDBCClob(text),
                                                     arguments);
                        }
                    });

                ps.setInt(1, size);
                ps.setClob(2, clob);
                ps.execute();
            }
        }

        ResultSet rs = st.executeQuery("SELECT n, c, CHAR_LENGTH(c) FROM t");
        int       count = 0;

        while (rs.next()) {
            assertEquals(rs.getInt(1), rs.getInt(3));
            assertEquals(text(rs.getInt(1)), rs.getString(2));

            try (Reader reader = rs.getCharacterStream(2)) {
                assertEquals(rs.getInt(1), length(reader));
            }

            count++;
        }

        assertEquals(5 * sizes.length, count);
    }

    private static int length(Reader reader) throws IOException {

        int count = 0;

        while (reader.read() != -1) {
            count++;
        }

        return count;
    }
}
