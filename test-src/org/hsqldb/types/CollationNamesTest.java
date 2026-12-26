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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.hsqldb.lib.Iterator;

import junit.framework.TestCase;

/**
 * The names of languages and countries of the collations are valid, and the
 * collations sort by them.
 */
public class CollationNamesTest extends TestCase {

    private Connection connection;
    private Statement  statement;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:collnames",
                                                 "SA", "");
        statement  = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        statement.execute("SHUTDOWN");
    }

    public void testNamesAreIsoCodes() {

        Set<String> languages =
            new HashSet<>(Arrays.asList(Locale.getISOLanguages()));
        Set<String> longCodes = new HashSet<>();
        Set<String> countries =
            new HashSet<>(Arrays.asList(Locale.getISOCountries()));

        // codes of three letters are used only for languages without a short one
        for (String language : Locale.getISOLanguages()) {
            longCodes.add(new Locale(language).getISO3Language());
        }

        Iterator<String> it = Collation.getLocalesIterator();
        int              count = 0;

        // replaced by sr
        languages.remove("sh");

        while (it.hasNext()) {
            String   name  = it.next();
            String[] parts = name.split("-");

            count++;
            assertTrue(name, parts[0].length() == 2
                             ? languages.contains(parts[0])
                             : !longCodes.contains(parts[0]));

            if (parts.length > 1) {
                assertTrue(name, countries.contains(parts[parts.length - 1]));
            }
        }

        assertTrue(count > 90);
    }

    /**
     * Letters with a caron follow all words with the plain letter in Serbian,
     * as in Croatian. They are not variants of it.
     */
    public void testSerbianLatin() throws Exception {

        String expected = "ca cd cz \u010da da dz \u0111a sz \u0161a zz \u017ea ";

        assertEquals(expected, sort("\"Croatian\""));
        assertEquals(expected, sort("\"Serbian_Latin\""));
        assertEquals(expected, sort("SR_LATN_RS"));
    }

    public void testNamesOfEarlierVersions() throws Exception {

        assertEquals(sort("\"Serbian_Latin\""), sort("SH_BA"));
        assertEquals(sort("\"Serbian_Cyrillic\""), sort("SR_YU"));
        assertEquals(sort("\"Azerbaijani_Cyrillic\""), sort("AZ_CYRILLIC"));
        assertEquals(sort("\"Venda\""), sort("VEN_ZA"));
    }

    private String sort(String collation) throws SQLException {

        statement.execute("DROP TABLE T IF EXISTS");
        statement.execute("CREATE TABLE T(W VARCHAR(10) COLLATE " + collation
                          + " PRIMARY KEY)");
        statement.execute(
            "INSERT INTO T VALUES ('zz'), ('\u017ea'), ('sz'), ('\u0161a'), "
            + "('dz'), ('\u0111a'), ('da'), ('cz'), ('\u010da'), ('cd'), ('ca')");

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = statement.executeQuery(
                "SELECT W FROM T ORDER BY W")) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        }

        return sb.toString();
    }
}
