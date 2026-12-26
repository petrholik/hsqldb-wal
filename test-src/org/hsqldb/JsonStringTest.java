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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.lib.StringConverter;
import org.hsqldb.testbase.ForSubject;

/**
 * Character strings with any characters in the result of the JSON functions.
 */
@ForSubject(StringConverter.class)
public class JsonStringTest extends TestCase {

    private static final String[] strings = {
        "", " ", "a", "\"", "\\", "\\\\", "C:\\dir\\file", "\\n", "a\\",
        "\\\"", "say \"yes\"", "\"\"", "a\nb", "\n", "\r\n", "\t", "\0",
        "a\u0001\u001fb", "\u007f", "a/b", "'", "''", "{\"a\":1}", "[1,2]",
        "null", "true", "1", "\u017elu\u0165ou\u010dk\u00fd k\u016f\u0148",
        "\u20ac", "\ud83d\ude00", "a\ud83d\ude00\"", "\ud83d", "\ude00",
        "\ude00\ud83d", "\ud83d\ud83d\ude00", "\ud83da", "\u2028\u2029",
        "\ufeff", "\uffff", "\\u0041", "%s", "a,b", ":"
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:jsonstringtest",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t(id INT IDENTITY, s VARCHAR(1000), c"
                   + " CHAR(20))");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private Object query(String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());

            Object value = JsonParser.parse(rs.getString(1));

            assertFalse(rs.next());

            return value;
        }
    }

    private void insert(List<String> list) throws SQLException {

        st.execute("DELETE FROM t");

        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO t(s) VALUES (?)")) {
            for (String s : list) {
                ps.setString(1, s);
                ps.addBatch();
            }

            ps.executeBatch();
        }
    }

    /** the values and the keys of all functions */
    private void check(List<String> list) throws SQLException {

        List<String> keys = new ArrayList<>();

        insert(list);

        for (int i = 0; i < list.size(); i++) {
            keys.add("k" + i);
        }

        assertEquals(list, query("SELECT JSON_ARRAYAGG(s ORDER BY id) FROM t"));
        assertEquals(list, query("SELECT JSON_ARRAY(SELECT s FROM t ORDER BY"
                                 + " id) FROM (VALUES (1))"));

        JsonParser.Members members = (JsonParser.Members) query(
            "SELECT JSON_OBJECTAGG(s: s) FROM t");

        assertEquals(list, members.keys);
        assertEquals(list, members.values);

        try (ResultSet rs = st.executeQuery(
                "SELECT JSON_ARRAY(s, s), JSON_OBJECT(s: s), JSON_OBJECT('a'"
                + " VALUE JSON_ARRAY(s)) FROM t ORDER BY id")) {
            for (String s : list) {
                rs.next();
                assertEquals(Arrays.asList(s, s),
                             JsonParser.parse(rs.getString(1)));

                members = (JsonParser.Members) JsonParser.parse(
                    rs.getString(2));

                assertEquals(Arrays.asList(s), members.keys);
                assertEquals(Arrays.asList(s), members.values);

                members = (JsonParser.Members) JsonParser.parse(
                    rs.getString(3));

                assertEquals(Arrays.asList(Arrays.asList(s)), members.values);
            }
        }
    }

    public void testStrings() throws Exception {
        check(Arrays.asList(strings));
    }

    /** every character alone, after another one, and before a quote */
    public void testAllCharacters() throws Exception {

        List<String> list = new ArrayList<>();

        for (int i = 0; i < 0x300; i++) {
            list.add(String.valueOf((char) i));
            list.add("a" + (char) i + "b");
            list.add((char) i + "\"");
            list.add("\\" + (char) i);
        }

        for (int i = 0x300; i < 0x10000; i += 0x100) {
            StringBuilder sb = new StringBuilder();

            for (int j = 0; j < 0x100; j++) {
                sb.append((char) (i + j));
            }

            list.add(sb.toString());
            list.add(sb.reverse().toString());
        }

        check(list);
    }

    public void testLiterals() throws Exception {

        assertEquals(Arrays.asList("C:\\dir", "a\"b", "\u20ac"),
                     query("VALUES JSON_ARRAY('C:\\dir', 'a\"b', U&'\\20ac')"));
        assertEquals("[C:\\dir]=[a\\b]",
                     query("VALUES JSON_OBJECT('C:\\dir': 'a\\b')").toString());

        // only what must be escaped is escaped
        try (ResultSet rs = st.executeQuery(
                "VALUES JSON_ARRAY('a/b''\u017e\u007f', 'x\\y', 'x\"y', 'x\ny')")) {
            rs.next();
            assertEquals("[\"a/b'\u017e\u007f\",\"x\\\\y\",\"x\\\"y\","
                         + "\"x\\u000Ay\"]", rs.getString(1));
        }
    }

    /** the spaces at the end of CHAR, and the longest result */
    public void testLength() throws Exception {

        st.execute("INSERT INTO t(c) VALUES ('a\\b')");
        assertEquals(Arrays.asList("a\\b                 "),
                     query("SELECT JSON_ARRAY(c) FROM t"));
        assertEquals("[a\\b                 ]=[1]",
                     query("SELECT JSON_OBJECT(c: 1) FROM t").toString());

        // the escaped characters count
        for (int length = 7; length < 10; length++) {
            try {
                query("VALUES JSON_ARRAY('a\\b\\' NULL ON NULL RETURNING"
                      + " VARCHAR(" + length + "))");
                fail();
            } catch (SQLException e) {
                assertEquals("22001", e.getSQLState());
            }
        }

        assertEquals(Arrays.asList("a\\b\\"),
                     query("VALUES JSON_ARRAY('a\\b\\' NULL ON NULL RETURNING"
                           + " VARCHAR(10))"));
    }
}
