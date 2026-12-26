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
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * ASCII, ASCIISTR and UNISTR with all characters.
 */
@ForSubject(FunctionCustom.class)
public class AsciiStringTest extends TestCase {

    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t (n INT, v VARCHAR(50000), c CLOB)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    private static String escape(String s) {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);

            if (c >= 32 && c < 127 && c != '\\') {
                sb.append(c);
            } else {
                sb.append(String.format("\\%04X", (int) c));
            }
        }

        return sb.toString();
    }

    private void insert(int n, String s) throws Exception {

        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO t VALUES (?, ?, ?)")) {
            ps.setInt(1, n);
            ps.setString(2, s);
            ps.setString(3, s);
            ps.execute();
        }
    }

    private void check(int n, String s) throws Exception {

        ResultSet rs = st.executeQuery("SELECT ASCIISTR(v), ASCIISTR(c),"
            + " UNISTR(ASCIISTR(v)), UNISTR(ASCIISTR(c)), ASCII(v), ASCII(c)"
            + " FROM t WHERE n = " + n);

        assertTrue(rs.next());

        String expected = escape(s);

        assertEquals("VARCHAR " + n, expected, rs.getString(1));
        assertEquals("CLOB " + n, expected, rs.getString(2));
        assertEquals("VARCHAR " + n, s, rs.getString(3));
        assertEquals("CLOB " + n, s, rs.getString(4));

        for (int i = 5; i < 7; i++) {
            int code = rs.getInt(i);

            if (s.isEmpty()) {
                assertTrue(rs.wasNull());
            } else {
                assertEquals(s.charAt(0), code);
            }
        }
    }

    /** strings with a thousand different characters */
    public void testAllCharacters() throws Exception {

        for (int first = 0; first < 65536; first += 1024) {
            StringBuilder sb = new StringBuilder();

            for (int i = 0; i < 1024; i++) {
                sb.append((char) (first + i));
            }

            insert(first, sb.toString());
            check(first, sb.toString());
        }
    }

    /** each length around the sizes of the blocks */
    public void testLengths() throws Exception {

        int n = 0;

        for (int length : new int[] {
            0, 1, 2, 3, 4, 5, 16383, 16384, 16385, 32768, 32769, 49999
        }) {
            StringBuilder sb = new StringBuilder();

            for (int i = 0; i < length; i++) {
                sb.append(i % 7 == 0
                          ? '\u010d'
                          : i % 7 == 1
                            ? '\\'
                            : (char) ('a' + i % 26));
            }

            insert(++n, sb.toString());
            check(n, sb.toString());
        }

        ResultSet rs = st.executeQuery("VALUES (ASCIISTR(NULL), ASCIISTR("
            + "CAST(NULL AS CLOB)), UNISTR(NULL), ASCII(CAST(NULL AS CLOB)),"
            + " ASCIISTR(CAST('a' AS CHAR(3))))");

        rs.next();
        assertNull(rs.getString(1));
        assertNull(rs.getString(2));
        assertNull(rs.getString(3));
        assertNull(rs.getString(4));
        assertEquals("a  ", rs.getString(5));
    }
}
