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

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.TreeMap;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The words of SQL statements are told apart by their numbers.
 */
@ForSubject(Tokens.class)
public class TokensTest extends TestCase {

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:tokens", "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private static Map<String, Object> getConstants(
            Class<?> type)
            throws Exception {

        Map<String, Object> map = new TreeMap<>();

        for (Field field : Tokens.class.getDeclaredFields()) {
            if (field.getType() == type
                    && Modifier.isStatic(field.getModifiers())
                    && Modifier.isFinal(field.getModifiers())) {
                field.setAccessible(true);
                map.put(field.getName(), field.get(null));
            }
        }

        return map;
    }

    private String get(String sql) throws SQLException {

        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();

            return rs.getString(1);
        }
    }

    private void refuse(String state, String sql) {

        try {
            s.execute(sql);
        } catch (SQLException e) {
            assertEquals(sql, state, e.getSQLState());

            return;
        }

        fail(sql);
    }

    public void testNumbersAreDifferent() throws Exception {

        Map<Object, String> names = new TreeMap<>();

        for (Map.Entry<String, Object> entry :
                getConstants(int.class).entrySet()) {
            String other = names.put(entry.getValue(), entry.getKey());

            assertNull(entry.getKey() + " and " + other, other);
        }

        assertTrue(names.size() > 900);
    }

    /**
     * Each word that is known to the parser returns its own number.
     */
    public void testNumbersOfWords() throws Exception {

        Map<String, Object> numbers = getConstants(int.class);
        int                 count   = 0;

        for (Map.Entry<String, Object> entry :
                getConstants(String.class).entrySet()) {
            Object number = numbers.get(entry.getKey().substring(2));
            int    known  = Tokens.get((String) entry.getValue());

            if (number == null || known == -1) {
                continue;
            }

            // these are other names of the same function or operator
            if (entry.getKey().equals("T_NVL")
                    || entry.getKey().equals("T_NOT_EQUALS_ALT")) {
                continue;
            }

            assertEquals(entry.getKey(), number, known);

            count++;
        }

        assertTrue(count > 700);
    }

    /**
     * A function with the name of a word that is not reserved is not taken
     * for a function of the database with another name.
     */
    public void testNamesOfFunctions() throws Exception {

        String[] names = {
            "input", "last", "level", "library", "matched", "message_text",
            "minvalue", "names", "object", "octets", "others", "partial",
            "server", "style", "source", "structure", "uncommitted", "scale",
            "simple", "sets", "temporary", "session", "type", "usage", "zone",
            "statement", "security", "sequence", "view", "work", "write"
        };

        for (String name : names) {
            s.execute("CREATE FUNCTION " + name + "(x INT) RETURNS VARCHAR(20)"
                      + " RETURN 'own ' || x");
            assertEquals(name, "own 3", get("VALUES " + name + "(3)"));
            assertEquals(
                name,
                "own 4",
                get("SELECT " + name + "(i) FROM (VALUES (4)) v(i)"));
        }

        assertEquals("   ", get("VALUES SPACE(3)"));
        assertEquals("3", get("VALUES LENGTH('abc')"));
    }

    public void testNamesOfColumns() throws Exception {

        String[] names = {
            "input", "last", "level", "library", "matched", "message_text",
            "minvalue", "names", "object", "octets", "others", "partial",
            "server", "style", "source", "structure", "uncommitted", "scale",
            "simple", "sets", "space", "length", "temporary", "session",
            "type", "usage", "zone"
        };

        for (int i = 0; i < names.length; i++) {
            String name = names[i];

            s.execute("CREATE TABLE " + name + "(" + name + " INT)");
            s.execute("INSERT INTO " + name + "(" + name + ") VALUES (" + i
                      + ")");
            s.execute("UPDATE " + name + " SET " + name + " = " + name
                      + " + 1");

            String expected = String.valueOf(i + 1);

            assertEquals(
                expected,
                get("SELECT " + name + " " + name + " FROM " + name + " "
                    + name + " WHERE " + name + "." + name + " > 0 GROUP BY "
                    + name + " ORDER BY " + name + " NULLS LAST"));
        }
    }

    /**
     * One of the words was accepted in place of the other one.
     */
    public void testWrongWords() throws Exception {

        refuse("42581", "CREATE OBJECT a AS INTEGER");
        refuse("42581", "CREATE NAMES TABLE a(i INT)");
        refuse("42581", "CREATE TABLE a(z TIME(0) WITH TIME PARTIAL)");
        refuse(
            "42581",
            "SELECT 1 FROM (VALUES 1) a(i) ORDER BY i NULLS SESSION");
        refuse("42581", "VALUES CHAR_LENGTH('abc' USING UNCOMMITTED)");
        refuse("42581", "SET TRANSACTION ISOLATION SETS SERIALIZABLE");
        refuse("42581", "SET TRANSACTION ISOLATION LEVEL READ OCTETS");
        refuse("42581", "SET DATABASE SQL TEMPORARY TRUE");
        refuse(
            "42501",
            "SET LAST CHARACTERISTICS AS TRANSACTION ISOLATION LEVEL"
            + " SERIALIZABLE");
        refuse(
            "42581",
            "SELECT i FROM (VALUES 1) a(i) GROUP BY GROUPING LEVEL ((i))");
        s.execute("CREATE TYPE a AS INTEGER");
        s.execute("CREATE TEMPORARY TABLE b(z TIME(0) WITH TIME ZONE)");
        s.execute("SET TRANSACTION ISOLATION LEVEL READ COMMITTED");
        s.execute("SET SESSION CHARACTERISTICS AS TRANSACTION ISOLATION LEVEL"
                  + " SERIALIZABLE");
        s.execute("SET DATABASE SQL NAMES FALSE");
        assertEquals("6", get("VALUES CHAR_LENGTH('abc' USING OCTETS)"));
        assertEquals(
            "1",
            get("SELECT i FROM (VALUES 1) a(i) GROUP BY GROUPING SETS ((i))"));
    }
}
