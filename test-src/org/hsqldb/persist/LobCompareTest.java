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
import java.io.StringReader;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.hsqldb.Session;
import org.hsqldb.Table;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.navigator.RowIterator;
import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.BinaryData;
import org.hsqldb.types.Type;

import junit.framework.TestCase;

/**
 * Compares BLOB and CLOB values with literals, parameters and each other. The
 * result must be the same as for the bytes or strings, however the values are
 * stored: as they are, compressed or encrypted.
 */
@ForSubject(LobManager.class)
public class LobCompareTest extends TestCase {

    private static final String key =
        ";crypt_key=604a6105889da65326bf35790a923932;crypt_type=AES";

    private File       dir;
    private Connection c;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-lobs").toFile();
    }

    protected void tearDown() throws Exception {

        if (c != null) {
            execute("SHUTDOWN IMMEDIATELY");
            c.close();
        }

        File[] files = dir.listFiles();

        for (int i = 0; files != null && i < files.length; i++) {
            files[i].delete();
        }

        dir.delete();
        super.tearDown();
    }

    public void testPlain() throws Exception {
        checkCompare("");
    }

    public void testCompressed() throws Exception {
        checkCompare(";hsqldb.lob_compressed=true");
    }

    public void testEncrypted() throws Exception {
        checkCompare(key);
    }

    public void testEncryptedSmallBlocks() throws Exception {
        checkCompare(key + ";hsqldb.lob_file_scale=2");
    }

    public void testCompressedAndEncrypted() throws Exception {
        checkCompare(key + ";hsqldb.lob_compressed=true");
    }

    private void checkCompare(String properties) throws Exception {

        String url = "jdbc:hsqldb:file:" + dir.getPath().replace('\\', '/')
                     + "/test" + properties;

        c = DriverManager.getConnection(url, "SA", "");

        execute("CREATE TABLE B(ID INT PRIMARY KEY, V BLOB(4M))");
        execute("CREATE TABLE T(ID INT PRIMARY KEY, V CLOB(4M))");

        List<byte[]> blobs = getBlobs();
        List<String> clobs = getClobs();

        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO B VALUES ?, ?")) {
            for (int i = 0; i < blobs.size(); i++) {
                ps.setInt(1, i);
                ps.setBytes(2, blobs.get(i));
                ps.executeUpdate();
            }
        }

        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO T VALUES ?, ?")) {
            for (int i = 0; i < clobs.size(); i++) {
                ps.setInt(1, i);
                ps.setCharacterStream(2, new StringReader(clobs.get(i)));
                ps.executeUpdate();
            }
        }

        Object[] blobData = getColumn("B", blobs.size());
        Object[] clobData = getColumn("T", clobs.size());
        Session  session  =
            (Session) c.unwrap(JDBCConnection.class).getSession();

        for (int i = 0; i < blobs.size(); i++) {
            for (int j = 0; j < blobs.size(); j++) {
                int    expected = compare(blobs.get(i), blobs.get(j));
                String message  = "blobs " + i + " and " + j + properties;

                assertCompare(message, expected,
                              Type.SQL_BLOB.compare(session, blobData[i],
                                  blobData[j]));
                assertCompare(message + " as bytes", expected,
                              Type.SQL_BLOB.compare(session, blobData[i],
                                  new BinaryData(blobs.get(j), false)));
            }

            assertEquals("blob = bytes, " + i, i + " ",
                         ids("SELECT ID FROM B WHERE V ="
                             + " CAST(? AS VARBINARY(4000000))", blobs.get(i)));
            assertEquals("blob = blob, " + i, i + " ",
                         ids("SELECT B.ID FROM B, B AS X WHERE X.ID = ?"
                             + " AND B.V = X.V", i));
        }

        for (int i = 0; i < clobs.size(); i++) {
            for (int j = 0; j < clobs.size(); j++) {
                int    expected = clobs.get(i).compareTo(clobs.get(j));
                String message  = "clobs " + i + " and " + j + properties;

                assertCompare(message, expected,
                              Type.SQL_CLOB.compare(session, clobData[i],
                                  clobData[j]));
                assertCompare(message + " as a string", expected,
                              Type.SQL_CLOB.compare(session, clobData[i],
                                  clobs.get(j)));
            }

            assertEquals("clob = string, " + i, i + " ",
                         ids("SELECT ID FROM T WHERE V ="
                             + " CAST(? AS VARCHAR(4000000))", clobs.get(i)));
            assertEquals("clob = clob, " + i, i + " ",
                         ids("SELECT T.ID FROM T, T AS X WHERE X.ID = ?"
                             + " AND T.V = X.V", i));
        }

        assertEquals("3 ", ids("SELECT ID FROM T WHERE V = 'some text'"
                               + " AND ID > ?", 0));
        assertEquals("3 ", ids("SELECT ID FROM T WHERE V IN ('x', 'some text')"
                               + " AND ID > ?", 0));
    }

    private static List<byte[]> getBlobs() {

        List<byte[]> list = new ArrayList<>();

        list.add(new byte[]{});
        list.add(new byte[]{ 1 });
        list.add(new byte[]{ 1, 0 });
        list.add(new byte[]{ 1, 0, 0 });
        list.add(new byte[]{ 1, 2 });
        list.add(new byte[]{ (byte) 0x80 });
        list.add(new byte[]{ 0x7f, 5 });

        // around the ends of the blocks and of the compressed parts
        for (int size : new int[] {
            2048, 32768, 1 << 19, 1 << 20
        }) {
            for (int length = size - 1; length <= size + 1; length++) {
                byte[] value = new byte[length];

                Arrays.fill(value, (byte) 3);
                list.add(value);
            }

            byte[] value = new byte[size + 10];

            Arrays.fill(value, (byte) 3);

            value[size + 5] = 2;

            list.add(value);
        }

        return list;
    }

    private static List<String> getClobs() {

        List<String> list = new ArrayList<>();

        list.add("");
        list.add("a");
        list.add("ab");
        list.add("some text");
        list.add("some texts");
        list.add("\u017elu\u0165");

        for (int size : new int[] {
            1024, 16384, 1 << 18, 1 << 19
        }) {
            char[] value = new char[size + 10];

            Arrays.fill(value, 'm');

            for (int length = size - 1; length <= size + 1; length++) {
                list.add(new String(value, 0, length));
            }

            value[size + 5] = 'k';

            list.add(new String(value));
        }

        return list;
    }

    private static int compare(byte[] a, byte[] b) {

        for (int i = 0; i < a.length && i < b.length; i++) {
            if (a[i] != b[i]) {
                return (a[i] & 0xff) - (b[i] & 0xff);
            }
        }

        return a.length - b.length;
    }

    private static void assertCompare(String message, int expected,
                                      int result) {
        assertEquals(message, Integer.signum(expected),
                     Integer.signum(result));
    }

    /** the second column of the rows, with the ID as the index */
    private Object[] getColumn(String table, int count) throws Exception {

        Session session =
            (Session) c.unwrap(JDBCConnection.class).getSession();
        Table t = session.getDatabase().schemaManager.getUserTable(table,
            "PUBLIC");
        RowIterator it   = t.getRowStore(session).rowIterator();
        Object[]    data = new Object[count];

        while (it.next()) {
            Object[] row = it.getCurrentRow().getData();

            data[((Integer) row[0]).intValue()] = row[1];
        }

        return data;
    }

    private String ids(String sql, Object parameter) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, parameter);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sb.append(rs.getInt(1)).append(' ');
                }
            }
        }

        return sb.toString();
    }

    private void execute(String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }
}
