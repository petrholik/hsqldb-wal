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



package org.hsqldb.persist;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Random;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * A cast to a shorter LOB type gives the beginning of the value, however the
 * LOBs are stored: as they are, compressed or encrypted.
 */
@ForSubject(LobManager.class)
public class LobCopyTest extends TestCase {

    private static final String key =
        ";crypt_key=604a6105889da65326bf35790a923932;crypt_type=AES";

    private File dir;

    protected void setUp() throws Exception {
        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-lobcopy").toFile();
    }

    protected void tearDown() throws Exception {

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
        super.tearDown();
    }

    public void testPlain() throws Exception {
        checkCopies("");
    }

    public void testCompressed() throws Exception {
        checkCopies(";hsqldb.lob_compressed=true");
    }

    public void testEncrypted() throws Exception {
        checkCopies(key);
    }

    public void testCompressedAndEncrypted() throws Exception {
        checkCopies(key + ";hsqldb.lob_compressed=true");
    }

    private void checkCopies(String properties) throws Exception {

        // random bytes do not get shorter by the compression
        byte[] bytes = new byte[1300000];
        char[] chars = new char[700000];

        new Random(1).nextBytes(bytes);

        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) ('a' + i % 23);
        }

        String text = new String(chars);
        String url = "jdbc:hsqldb:file:" + dir.getPath().replace('\\', '/')
                     + "/test" + properties;

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE T(ID INT PRIMARY KEY, C CLOB, B BLOB)");

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO T VALUES (?, ?, ?)")) {
                ps.setInt(1, 1);
                ps.setString(2, text);
                ps.setBytes(3, bytes);
                ps.execute();
                ps.setInt(1, 2);
                ps.setString(2, "some text");
                ps.setBytes(3, new byte[]{ 1, 2, 3, 4, 5 });
                ps.execute();
            }

            // the compressed parts have 512 KB
            int[] lengths = { 4, 40000, 262144, 262145, 524288, 600000 };

            for (int length : lengths) {
                try (ResultSet rs = st.executeQuery(
                        "SELECT CAST(C AS CLOB(" + length
                        + ")), CAST(B AS BLOB(" + length * 2
                        + ")) FROM T ORDER BY ID")) {
                    assertTrue(rs.next());
                    assertEquals("length " + length,
                                 text.substring(0, length), rs.getString(1));
                    assertTrue("length " + length,
                               Arrays.equals(Arrays.copyOf(bytes, length * 2),
                                             rs.getBytes(2)));
                    assertTrue(rs.next());
                    assertEquals(length == 4 ? "some" : "some text",
                                 rs.getString(1));
                }
            }

            // the copies are usable after a restart
            st.execute("CREATE TABLE U(C CLOB, B BLOB)");
            st.execute("INSERT INTO U SELECT CAST(C AS CLOB(300000)), "
                       + "CAST(B AS BLOB(900000)) FROM T WHERE ID = 1");
            st.execute("SHUTDOWN");
        }

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT C, B FROM U")) {
                assertTrue(rs.next());
                assertEquals(text.substring(0, 300000), rs.getString(1));
                assertTrue(Arrays.equals(Arrays.copyOf(bytes, 900000),
                                         rs.getBytes(2)));
            }

            st.execute("SHUTDOWN");
        }
    }
}
