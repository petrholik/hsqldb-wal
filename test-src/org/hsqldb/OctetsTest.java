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
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * POSITION, SUBSTRING and CHAR_LENGTH with USING CHARACTERS or OCTETS. A
 * character has two octets.
 */
@ForSubject(FunctionSQL.class)
public class OctetsTest extends TestCase {

    private static final String[] types = { "VARCHAR(10)", "CHAR(6)", "CLOB" };
    private Connection            connection;
    private Statement             st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    private String get(String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());

            return rs.getString(1);
        }
    }

    public void testLength() throws Exception {

        for (String type : types) {
            for (String s : new String[] { "", "a", "\u017elut\u00fd", "abcdef" }) {
                String e = "CAST('" + s + "' AS " + type + ")";
                int    n = type.startsWith("CHAR") ? 6 : s.length();

                for (String f : new String[] {
                    "CHAR_LENGTH", "CHARACTER_LENGTH"
                }) {
                    String v = "VALUES (" + f + "(" + e;

                    assertEquals(v, "" + n, get(v + "))"));
                    assertEquals(v, "" + n, get(v + " USING CHARACTERS))"));
                    assertEquals(v, "" + 2 * n, get(v + " USING OCTETS))"));
                }

                assertEquals(e, "" + 2 * n,
                             get("VALUES (OCTET_LENGTH(" + e + "))"));
            }

            assertNull(get("VALUES (CHAR_LENGTH(CAST(NULL AS " + type
                           + ") USING OCTETS))"));
        }
    }

    public void testPosition() throws Exception {

        String s = "abcabc";

        for (String type : types) {
            for (String o : new String[] {
                "a", "b", "c", "bc", "ca", "abcabc", "x", "abcabca", ""
            }) {
                String v = "VALUES (POSITION('" + o + "' IN CAST('" + s
                           + "' AS " + type + ")";
                int    i = s.indexOf(o);

                assertEquals(v, "" + (i + 1), get(v + "))"));
                assertEquals(v, "" + (i + 1), get(v + " USING CHARACTERS))"));
                assertEquals(v, "" + (i < 0 ? 0 : 2 * i + 1),
                             get(v + " USING OCTETS))"));

                // the parts before and after the octet
                if (i >= 0) {
                    String e = "CAST('" + s + "' AS " + type + ")";
                    String p = "POSITION('" + o + "' IN " + e
                               + " USING OCTETS)";

                    assertEquals(s, get("VALUES (SUBSTRING(" + e
                        + " FROM 1 FOR " + p + " - 1 USING OCTETS) || "
                        + "SUBSTRING(" + e + " FROM " + p
                        + " USING OCTETS))"));
                }
            }
        }

        // a binary string consists of octets
        for (String using : new String[] { "", " USING OCTETS" }) {
            for (String type : new String[] { "VARBINARY(5)", "BLOB" }) {
                String in = " IN CAST(X'010203' AS " + type + ")" + using;

                assertEquals("1", get("VALUES (POSITION(X'01'" + in + "))"));
                assertEquals("3", get("VALUES (POSITION(X'03'" + in + "))"));
                assertEquals("2", get("VALUES (POSITION(X'0203'" + in
                                      + "))"));
                assertEquals("0", get("VALUES (POSITION(X'0202'" + in
                                      + "))"));
            }
        }
    }

    public void testSubstring() throws Exception {

        String s = "abcdef";

        for (String type : types) {
            String e = "CAST('" + s + "' AS " + type + ")";

            st.execute("CREATE TABLE t (s " + type + ")");
            st.execute("INSERT INTO t VALUES ('" + s + "')");

            for (int from = -4; from < 16; from++) {
                for (int length = -1; length < 16; length++) {

                    // the characters with both octets in the range
                    StringBuilder sb = new StringBuilder();

                    for (int i = 0; i < s.length(); i++) {
                        int first = 2 * i + 1;

                        if (first >= from
                                && (length < 0
                                    || first + 1 < from + length)) {
                            sb.append(s.charAt(i));
                        }
                    }

                    String f = " FROM " + from + (length < 0
                                                  ? ""
                                                  : " FOR " + length)
                               + " USING OCTETS)";

                    assertEquals(type + f, sb.toString(),
                                 get("SELECT SUBSTRING(s" + f + " FROM t"));
                    assertEquals(type + f, sb.toString(),
                                 get("VALUES (SUBSTRING(" + e + f + ")"));
                    assertEquals(type + f.replace("OCTETS", "CHARACTERS"),
                                 get("SELECT SUBSTRING(s"
                                     + f.replace(" USING OCTETS", "")
                                     + " FROM t"),
                                 get("SELECT SUBSTRING(s"
                                     + f.replace("OCTETS", "CHARACTERS")
                                     + " FROM t"));
                }
            }

            assertEquals("bcdef", get("SELECT SUBSTRING(s FROM 3 FOR"
                    + " 9223372036854775807 USING OCTETS) FROM t"));
            assertEquals("", get("SELECT SUBSTRING(s FROM"
                    + " 9223372036854775807 FOR 9223372036854775807"
                    + " USING OCTETS) FROM t"));
            assertNull(get("SELECT SUBSTRING(s FROM NULL FOR 2 USING OCTETS)"
                           + " FROM t"));
            assertNull(get("SELECT SUBSTRING(s FROM 1 FOR NULL USING OCTETS)"
                           + " FROM t"));

            for (String using : new String[] { "", " USING OCTETS" }) {
                try {
                    get("SELECT SUBSTRING(s FROM 1 FOR -1" + using
                        + ") FROM t");
                    fail(type + using);
                } catch (SQLException x) {
                    assertEquals("22011", x.getSQLState());
                }
            }

            st.execute("DROP TABLE t");
        }

        assertEquals("0203", get("VALUES (SUBSTRING(X'010203' FROM 2 FOR 2"
                                 + " USING OCTETS))"));
        assertEquals("0203", get("VALUES (SUBSTRING(X'010203' FROM 2"
                                 + " USING OCTETS))"));
    }

    public void testParameters() throws Exception {

        PreparedStatement ps = connection.prepareStatement(
            "VALUES (POSITION(? IN CAST(? AS VARCHAR(9)) USING OCTETS),"
            + " SUBSTRING(CAST(? AS VARCHAR(9)) FROM ? FOR ? USING OCTETS),"
            + " CHAR_LENGTH(CAST(? AS VARCHAR(9)) USING OCTETS))");

        ps.setString(1, "c");
        ps.setString(2, "abc");
        ps.setString(3, "abcd");
        ps.setInt(4, 3);
        ps.setInt(5, 4);
        ps.setString(6, "ab");

        ResultSet rs = ps.executeQuery();

        rs.next();
        assertEquals(5, rs.getInt(1));
        assertEquals("bc", rs.getString(2));
        assertEquals(4, rs.getInt(3));
    }
}
