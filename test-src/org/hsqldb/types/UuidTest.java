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


package org.hsqldb.types;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * UUID values as strings, binary strings, parameters and keys.
 */
@ForSubject(BinaryUUIDType.class)
public class UuidTest extends TestCase {

    private static final String uuid = "00abcdef-1234-5678-9ABC-ffffffffff0f";
    private File                dir;
    private Connection          connection;
    private Statement           st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("uuid").toFile();
        open();
    }

    protected void tearDown() throws Exception {

        st.execute("SHUTDOWN IMMEDIATELY");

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

    private String get(String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : "no row";
        }
    }

    private void assertRefused(String s, boolean cast) throws SQLException {

        try {
            fail(s + " " + get("VALUES (UUID('" + s + "'))"));
        } catch (SQLException e) {
            assertEquals(s, "22026", e.getSQLState());
        }

        if (!cast) {
            return;
        }

        try {
            fail(s + " " + get("VALUES (CAST('" + s + "' AS UUID))"));
        } catch (SQLException e) {
            assertEquals(s, "22018", e.getSQLState());
        }

        try {
            st.execute("INSERT INTO t (u) VALUES ('" + s + "')");
            fail(s);
        } catch (SQLException e) {
            assertEquals(s, "22018", e.getSQLState());
        }

        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO t (u) VALUES (?)")) {
            ps.setString(1, s);
            ps.execute();
            fail(s);
        } catch (SQLException e) {}
    }

    /** a wrong character in each place */
    public void testInvalidCharacters() throws Exception {

        st.execute("CREATE TABLE t (u UUID)");

        for (int i = 0; i < 36; i++) {
            boolean minus = uuid.charAt(i) == '-';

            for (char c : new char[] {
                'g', 'G', '-', '0', ' ', '/', ':', '@', '`', 'z', '\u0660',
                '\uff11', '\u0161'
            }) {
                if (minus ? c == '-' : c == '0') {
                    continue;
                }

                assertRefused(uuid.substring(0, i) + c
                              + uuid.substring(i + 1), true);
            }

            // too short and too long
            assertRefused(uuid.substring(0, i) + uuid.substring(i + 1),
                          !minus);
            assertRefused(uuid.substring(0, i) + "0" + uuid.substring(i),
                          true);
        }

        assertRefused("", true);
        assertRefused(uuid + "0", true);
        // the function takes the text as it is, a conversion without spaces
        assertRefused(" " + uuid, false);
        assertRefused(uuid.replace("-", ""), false);
        assertRefused("{" + uuid + "}", true);
        assertEquals("0", get("SELECT COUNT(*) FROM t"));
    }

    public void testConversions() throws Exception {

        String lower = uuid.toLowerCase(Locale.ENGLISH);
        String hex   = lower.replace("-", "");

        for (String s : new String[] { uuid, lower,
                                       uuid.toUpperCase(Locale.ENGLISH) }) {
            assertEquals(lower, get("VALUES (UUID('" + s + "'))"));
            assertEquals(lower, get("VALUES (CAST('" + s + "' AS UUID))"));
            assertEquals(lower, get("VALUES (CAST(' " + s + "  ' AS UUID))"));
        }

        assertEquals(lower, get("VALUES (UUID(X'" + hex + "'))"));
        assertEquals(lower, get("VALUES (UUID(UUID('" + uuid + "')))"));
        assertEquals(lower, get("VALUES (CAST(X'" + hex + "' AS UUID))"));
        assertEquals(lower, get("VALUES (CAST(CAST('" + uuid
                                + "' AS UUID) AS VARCHAR(36)))"));
        assertEquals(hex, get("VALUES (CAST(CAST('" + uuid
                              + "' AS UUID) AS BINARY(16)))"));
        assertEquals(hex, get("VALUES (RAWTOHEX(CAST('" + uuid
                              + "' AS UUID)))"));
        assertNull(get("VALUES (UUID(CAST(NULL AS VARCHAR(36))))"));
        assertNull(get("VALUES (UUID(CAST(NULL AS BINARY(16))))"));

        for (String s : new String[] { "", "00", hex.substring(2),
                                       hex + "00" }) {
            try {
                fail(s + get("VALUES (UUID(X'" + s + "'))"));
            } catch (SQLException e) {
                assertEquals(s, "22026", e.getSQLState());
            }
        }

        // random values are different and have the version 4
        String first  = get("VALUES (UUID())");
        String second = get("VALUES (UUID())");

        assertFalse(first.equals(second));
        assertEquals(4, UUID.fromString(first).version());
    }

    public void testParameters() throws Exception {

        UUID value = UUID.fromString(uuid);

        st.execute("CREATE TABLE t (id INT, u UUID)");

        PreparedStatement ps = connection.prepareStatement(
            "INSERT INTO t VALUES (?, ?)");

        ps.setInt(1, 1);
        ps.setObject(2, value);
        ps.execute();
        ps.setInt(1, 2);
        ps.setString(2, uuid);
        ps.execute();
        ps.setInt(1, 3);
        ps.setBytes(2, BinaryUUIDType.getBinary(value).getBytes());
        ps.execute();
        ps.setInt(1, 4);
        ps.setNull(2, java.sql.Types.BINARY);
        ps.execute();

        ResultSet rs = st.executeQuery("SELECT u FROM t ORDER BY id");

        for (int i = 0; i < 3; i++) {
            assertTrue(rs.next());
            assertEquals(value, rs.getObject(1));
            assertEquals(value, rs.getObject(1, UUID.class));
            assertEquals(value.toString(), rs.getString(1));
            assertEquals(16, rs.getBytes(1).length);
        }

        assertTrue(rs.next());
        assertNull(rs.getObject(1));
        assertNull(rs.getObject(1, UUID.class));
        assertNull(rs.getString(1));

        ps = connection.prepareStatement("SELECT COUNT(*) FROM t WHERE u = ?");

        ps.setObject(1, value);

        rs = ps.executeQuery();

        rs.next();
        assertEquals(3, rs.getInt(1));
    }

    /** the order is that of the text, also in an index and after opening */
    public void testKeys() throws Exception {

        List<String> list = new ArrayList<>();

        for (String s : new String[] {
            "00", "01", "7f", "80", "81", "ff", "fe", "a0", "0a"
        }) {
            String zeros = "00000000-0000-0000-0000-000000000000";

            list.add(s + zeros.substring(2));
            list.add(zeros.substring(0, 34) + s);
            list.add(zeros.substring(0, 16) + s + zeros.substring(18));
            list.add(zeros.substring(0, 19) + s + zeros.substring(21));
        }

        list = new ArrayList<>(new java.util.TreeSet<>(list));

        Collections.shuffle(list, new java.util.Random(1));

        for (String type : new String[] { "MEMORY", "CACHED" }) {
            st.execute("CREATE " + type + " TABLE " + type
                       + " (u UUID PRIMARY KEY)");

            for (String s : list) {
                st.execute("INSERT INTO " + type + " VALUES ('" + s + "')");

                try {
                    st.execute("INSERT INTO " + type + " VALUES ('"
                               + s.toUpperCase(Locale.ENGLISH) + "')");
                    fail(s);
                } catch (SQLException e) {
                    assertEquals("23505", e.getSQLState());
                }
            }
        }

        Collections.sort(list);

        for (String shutdown : new String[] { "SHUTDOWN", "SHUTDOWN SCRIPT",
                                              "SHUTDOWN COMPACT" }) {
            for (String type : new String[] { "MEMORY", "CACHED" }) {
                List<String> found = new ArrayList<>();
                ResultSet    rs    = st.executeQuery("SELECT u FROM " + type
                                                     + " ORDER BY u");

                while (rs.next()) {
                    found.add(rs.getString(1));
                }

                assertEquals(list, found);

                for (int i = 0; i < list.size(); i++) {
                    String s = list.get(i);

                    assertEquals(s, get("SELECT u FROM " + type
                                        + " WHERE u = '" + s + "'"));
                    assertEquals(s, get("SELECT u FROM " + type
                                        + " WHERE u = X'"
                                        + s.replace("-", "") + "'"));
                    assertEquals("" + i, get("SELECT COUNT(*) FROM " + type
                                             + " WHERE u < '" + s + "'"));
                    assertEquals("" + (list.size() - i),
                                 get("SELECT COUNT(*) FROM " + type
                                     + " WHERE u >= UUID('" + s + "')"));
                }
            }

            st.execute(shutdown);
            open();
        }
    }
}
