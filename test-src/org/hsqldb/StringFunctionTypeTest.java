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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The type of the result of the functions for strings.
 */
@ForSubject(FunctionCustom.class)
public class StringFunctionTypeTest extends TestCase {

    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    // the result with abcdef, with the characters 1 to 7 if there are any
    private static final String[][] functions = {
        { "LEFT(#, 2)", "ab" },
        { "LEFT(#, 0)", "" },
        { "LEFT(#, 6)", "abcdef" },
        { "RIGHT(#, 2)", "ef" },
        { "SUBSTRING(# FROM 2 FOR 2)", "bc" },
        { "SUBSTR(#, 5)", "ef" },
        { "TRANSLATE(#, 'abcd', 'x')", "xef" },
        { "TRANSLATE(#, 'abcdef', '')", "" },
        { "UNISTR(REPLACE(#, 'abc', '\\0041'))", "Adef" },
        { "TRIM('a' FROM #)", "bcdef" },
        { "LTRIM(#, 'a')", "bcdef" },
        { "RTRIM(#, 'f')", "abcde" },
        { "REPLACE(#, 'cde', '')", "abf" },
        { "INSERT(#, 2, 4, '')", "af" },
        { "OVERLAY(# PLACING '' FROM 2 FOR 4)", "af" },
        { "REGEXP_REPLACE(#, '[b-e]', '')", "af" },
        { "REGEXP_SUBSTR(#, '[b-e]+')", "bcde" },
        { "LPAD(#, 8, '-')", "--abcdef" },
        { "RPAD(#, 8, '-')", "abcdef--" },
        { "REVERSE(#)", "fedcba" },
        { "UPPER(#)", "ABCDEF" },
        { "LOWER(#)", "abcdef" },
    };

    /** the result does not get spaces when it is stored or combined */
    public void testShortResults() throws Exception {

        String[] types = {
            "CHAR(6)", "VARCHAR(6)", "VARCHAR(20)", "VARCHAR_IGNORECASE(6)",
            "CHAR(6) COLLATE \"English\"", "CLOB"
        };

        for (int i = 0; i < types.length; i++) {
            String t = "t" + i;

            st.execute("CREATE TABLE " + t + " (s " + types[i] + ")");
            st.execute("INSERT INTO " + t + " VALUES ('abcdef')");

            for (int j = 0; j < functions.length; j++) {
                String function = functions[j][0].replace("#", "s");
                String message  = types[i] + " " + function;
                String result   = functions[j][1];

                if (types[i].equals("CLOB")
                        && (function.startsWith("UNISTR")
                            || function.startsWith("REVERSE")
                            || function.startsWith("TRANSLATE"))) {
                    continue;
                }

                assertEquals(message, result,
                             get("SELECT " + function + " FROM " + t));
                assertEquals(message, result,
                             get("SELECT CASE WHEN 1 = 1 THEN " + function
                                 + " ELSE s END FROM " + t));
                assertEquals(message, result + "|",
                             get("SELECT " + function + " || '|' FROM " + t));

                String copy = "c" + i + "_" + j;

                st.execute("CREATE TABLE " + copy + " AS (SELECT " + function
                           + " r FROM " + t + ") WITH DATA");
                assertEquals(message, result, get("SELECT r FROM " + copy));

                if (types[i].equals("CLOB")) {
                    continue;
                }

                assertEquals(message, result,
                             get("SELECT * FROM (SELECT " + function
                                 + " FROM " + t + " UNION SELECT "
                                 + function + " FROM " + t + ")"));
                assertEquals(message, result, get("SELECT MAX(" + function
                                                  + ") FROM " + t));
                assertEquals(message, String.valueOf(result.length()),
                             get("SELECT CHAR_LENGTH(r) FROM " + copy));
            }
        }
    }

    /** the collation of the argument is kept */
    public void testCollation() throws Exception {

        st.execute("CREATE TABLE t (id INT, c CHAR(6) COLLATE SQL_TEXT_UCC, "
                   + "v VARCHAR_IGNORECASE(6), s CHAR(6))");
        st.execute("INSERT INTO t VALUES (1, 'abcdef', 'abcdef', 'abcdef')");

        for (String function : new String[] {
            "LEFT(#, 2) = 'AB'", "RIGHT(#, 2) = 'EF'",
            "TRANSLATE(#, 'bcde', '') = 'AF'", "UNISTR(#) = 'ABCDEF'",
            "SUBSTRING(# FROM 2 FOR 1) = 'B'", "TRIM(#) = 'ABCDEF'",
            "LEFT(#, 2) IN ('AB', 'X')", "LEFT(#, 2) LIKE 'A_'"
        }) {
            assertEquals(function, "1",
                         get("SELECT COUNT(*) FROM t WHERE "
                             + function.replace("#", "c")));
            assertEquals(function, "1",
                         get("SELECT COUNT(*) FROM t WHERE "
                             + function.replace("#", "v")));
            assertEquals(function, "0",
                         get("SELECT COUNT(*) FROM t WHERE "
                             + function.replace("#", "s")));
        }
    }

    /** constants are of the type CHAR(n) */
    public void testConstants() throws Exception {

        for (String[] item : functions) {
            if (item[0].startsWith("UNISTR")) {
                continue;
            }

            String function = item[0].replace("#", "'abcdef'");

            assertEquals(function, item[1], get("VALUES (" + function + ")"));
            assertEquals(function, item[1],
                         get("SELECT a FROM (VALUES (" + function
                             + "), (" + function + ")) v (a)"));
            assertEquals(function, item[1],
                         get("SELECT ARRAY[" + function
                             + "][1] FROM (VALUES (1))"));
        }

        assertEquals("[A, bc, defgh]",
                     get("SELECT ARRAY[UNISTR('\\0041'), LEFT('bcxyz', 2), "
                         + "TRANSLATE('defghi', 'i', '')] "
                         + "FROM (VALUES (1))").replace("ARRAY", "")
                             .replace("'", "").replace(",", ", "));
    }

    private String get(String sql) throws SQLException {

        ResultSet rs = st.executeQuery(sql);

        assertTrue(rs.next());

        String result = rs.getString(1);

        rs.close();

        return result;
    }
}
