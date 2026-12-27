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
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.Collation;

import junit.framework.TestCase;

/**
 * The name of a language collation can have a strength, a decomposition and
 * UCC. A collation made by the user can have any name.
 */
@ForSubject(Collation.class)
public class CollationOptionTest extends TestCase {

    private static int number;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {
        c = DriverManager.getConnection("jdbc:hsqldb:mem:collationoption"
                                        + number++, "SA", "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private void execute(String... statements) throws SQLException {
        for (String sql : statements) {
            s.execute(sql);
        }
    }

    private void checkError(String state, String sql) {
        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + ": " + e, state, e.getSQLState());
        }
    }

    /** Returns true if a column with the collation ignores the case. */
    private boolean isCaseIgnored(String name) throws SQLException {
        execute("CREATE TABLE t(v VARCHAR(20) COLLATE " + name + ")",
                "INSERT INTO t VALUES ('a')");

        String count = WaitTestCase.get(
            s, "SELECT COUNT(*) FROM t WHERE v = 'A'");

        execute("DROP TABLE t");

        return count.equals("1");
    }

    public void testLanguageNames() throws Exception {

        String[] names = {
            "English", "English 0", "English 1", "English 2", "English 3",
            "English 0 0", "English 1 1", "English 2 2", "English 3 0 UCC",
            "English UCC", "en-US", "EN_US", "EN_US 0", "Czech 1", "CS_CZ 1"
        };
        boolean[] ignored = {
            false, true, true, false, false, true, true, false, true, true,
            false, false, true, true, true
        };

        for (int i = 0; i < names.length; i++) {
            if (names[i].equals("en-US")) {
                checkError("42501", "CREATE TABLE t(v VARCHAR(20) COLLATE \""
                                    + names[i] + "\")");
                continue;
            }

            assertEquals(names[i], ignored[i],
                         isCaseIgnored('"' + names[i] + '"'));
            assertEquals(names[i], ignored[i],
                         isCaseIgnored("INFORMATION_SCHEMA.\"" + names[i]
                                       + '"'));
        }
    }

    public void testWrongNames() throws Exception {

        for (String name : new String[] {
            "", " ", "b c", "b", "0", "UCC", "English 4", "English 0 3",
            "English 0 0 0", "English x", "English 0x", "English 0 x",
            "English  0", " English", "English ", "English UCC UCC",
            "English UCC 0", "English 99999999999", "English 0 UCC x"
        }) {
            String quoted = '"' + name + '"';

            checkError("42501",
                       "CREATE TABLE t(v VARCHAR(20) COLLATE " + quoted + ")");
            checkError("42501",
                       "CREATE TABLE t(v VARCHAR(20) COLLATE"
                       + " INFORMATION_SCHEMA." + quoted + ")");
            checkError("42501",
                       "CREATE DOMAIN d AS VARCHAR(20) COLLATE " + quoted);
            checkError("42501", "SET DATABASE COLLATION " + quoted);
            checkError("42501",
                       "CREATE COLLATION z FOR INFORMATION_SCHEMA.SQL_TEXT"
                       + " FROM " + quoted);
            checkError("42501", "VALUES 'a' COLLATE " + quoted);

            // the same name for a collation of the user
            if (name.length() > 0) {
                execute("CREATE COLLATION " + quoted
                        + " FOR INFORMATION_SCHEMA.SQL_TEXT"
                        + " FROM \"English 0\"");
                assertTrue(name, isCaseIgnored(quoted));
                assertTrue(name, isCaseIgnored("PUBLIC." + quoted));
                execute("DROP COLLATION " + quoted);
            }
        }
    }

    /** The collations of the system have precedence. */
    public void testNameOfLanguageCollation() throws Exception {
        execute("CREATE COLLATION \"English\""
                + " FOR INFORMATION_SCHEMA.SQL_TEXT FROM \"English 0\"");
        assertFalse(isCaseIgnored("\"English\""));
        assertTrue(isCaseIgnored("PUBLIC.\"English\""));
        assertFalse(isCaseIgnored("INFORMATION_SCHEMA.\"English\""));
    }
}
