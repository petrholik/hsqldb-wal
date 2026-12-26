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

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The expressions of generated columns and CHECK constraints are written into
 * the .script file. When the database is opened again, they must have the same
 * values.
 */
@ForSubject(Expression.class)
public class StoredExpressionTest extends TestCase {

    private static final String columns =
        "id INT, x INT, s VARCHAR(20), d TIMESTAMP, dt DATE, b BOOLEAN,"
        + " n DECIMAL(10,3), r INT ARRAY, bn VARBINARY(10),"
        + " z TIMESTAMP WITH TIME ZONE, tm TIME, db DOUBLE, u UUID,"
        + " iv INTERVAL DAY TO SECOND, bt BIT VARYING(8), c VARCHAR(5),"
        + " \"q\"\"t\" INT";
    private static final String names =
        "id, x, s, d, dt, b, n, r, bn, z, tm, db, u, iv, bt, c, \"q\"\"t\"";
    private static final String[] rows = {
        "1, 4, 'aBcabd  ', TIMESTAMP '2024-03-15 13:45:56',"
        + " DATE '2024-03-15', TRUE, 12.345, ARRAY[1,2,3], X'0102',"
        + " TIMESTAMP '2024-03-15 13:45:56+2:00', TIME '10:11:12', 1.5E0,"
        + " X'00000000000000000000000000000001',"
        + " INTERVAL '1 02:03:04' DAY TO SECOND, B'101', 'ab', 7",
        "2, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL,"
        + " NULL, NULL, NULL, NULL, NULL",
        "3, -5, 'x''y%z', TIMESTAMP '1999-12-31 23:59:59.5',"
        + " DATE '1999-12-31', FALSE, -0.5, ARRAY[3], X'ff',"
        + " TIMESTAMP '1999-12-31 23:59:59-3:00', TIME '23:59:59', -1E10,"
        + " X'ffffffffffffffffffffffffffffffff',"
        + " INTERVAL '0 00:00:01' DAY TO SECOND, B'0', 'zz', 0"
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("storedexpression").toFile();
        open();
    }

    protected void tearDown() throws Exception {

        try {
            st.execute("SHUTDOWN IMMEDIATELY");
        } catch (SQLException e) {}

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

    private String values(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(" | ");
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString();
    }

    /** the definitions of the tables */
    private List<String> script() throws SQLException {

        List<String> list = new ArrayList<>();

        try (ResultSet rs = st.executeQuery("SCRIPT")) {
            while (rs.next()) {
                if (rs.getString(1).contains(" TABLE PUBLIC.")) {
                    list.add(rs.getString(1));
                }
            }
        }

        return list;
    }

    private String type(String expression) throws SQLException {

        try (ResultSet rs = st.executeQuery("SELECT " + expression
                                            + " FROM t WHERE 1 = 2")) {
            ResultSetMetaData md    = rs.getMetaData();
            String            type  = md.getColumnTypeName(1);
            int               scale = md.getScale(1);

            if (type.startsWith("CHAR") || type.startsWith("VARCHAR")) {
                return "VARCHAR(600)";
            } else if (type.startsWith("DECIMAL")
                       || type.startsWith("NUMERIC")) {
                return "DECIMAL(" + Math.min(md.getPrecision(1), 60) + ","
                       + scale + ")";
            } else if (type.startsWith("VARBINARY")) {
                return "VARBINARY(100)";
            } else if (type.startsWith("TIME")) {
                return type.contains("(") || !type.contains(" ")
                       ? type.replaceFirst("(TIMESTAMP|TIME)(\\(\\d+\\))?",
                                           "$1(" + scale + ")")
                       : type.replaceFirst(" ", "(" + scale + ") ");
            }

            return type;
        }
    }

    /**
     * Each expression has its own table with a generated column and a CHECK
     * constraint that refuses only the values of the row with the id 4.
     */
    private void check(String... expressions) throws SQLException {

        List<String> expected = new ArrayList<>();
        String[]     types    = new String[expressions.length];

        st.execute("CREATE TABLE t(" + columns + ")");

        for (String row : rows) {
            st.execute("INSERT INTO t VALUES (" + row + ")");
        }

        for (int i = 0; i < expressions.length; i++) {
            String e = expressions[i];

            try {
                types[i] = type(e);

                expected.add(values("SELECT CAST(" + e + " AS " + types[i]
                                    + ") FROM t ORDER BY id"));
                st.execute("CREATE TABLE g" + i + "(" + columns + ", v "
                           + types[i] + " GENERATED ALWAYS AS (" + e
                           + "), CHECK (id < 4 OR " + e + " IS NULL))");

                for (String row : rows) {
                    st.execute("INSERT INTO g" + i + "(" + names
                               + ") VALUES (" + row + ")");
                }

                assertEquals(e, expected.get(i),
                             values("SELECT v FROM g" + i + " ORDER BY id"));
            } catch (SQLException x) {
                throw new SQLException(e + " " + types[i] + " "
                                       + x.getMessage(), x.getSQLState(), x);
            }
        }

        List<String> script = script();

        for (String shutdown : new String[]{ "SHUTDOWN", "SHUTDOWN SCRIPT",
                                             "SHUTDOWN COMPACT" }) {
            st.execute(shutdown);
            open();
            assertEquals(shutdown, String.join("\n", script),
                         String.join("\n", script()));

            for (int i = 0; i < expressions.length; i++) {
                String e     = expressions[i];
                String query = "SELECT v FROM g" + i + " ORDER BY id";

                assertEquals(e, expected.get(i), values(query));

                // calculated again
                st.execute("UPDATE g" + i + " SET id = id");
                assertEquals(e, expected.get(i), values(query));

                // the constraint
                boolean refused = false;

                try {
                    st.execute("INSERT INTO g" + i + "(" + names
                               + ") VALUES (4" + rows[0].substring(1) + ")");
                    st.execute("DELETE FROM g" + i + " WHERE id = 4");
                } catch (SQLException x) {
                    refused = true;

                    assertEquals(e, "23513", x.getSQLState());
                }

                assertEquals(e, !expected.get(i).startsWith("null |"),
                             refused);
            }
        }
    }

    public void testJson() throws Exception {
        check(
            "JSON_ARRAY()", "JSON_ARRAY(ABSENT ON NULL)", "JSON_ARRAY(NULL)",
            "JSON_ARRAY(NULL, x)", "JSON_ARRAY(x)",
            "JSON_ARRAY(x, s, d, dt, b, n, bn, z, tm, db, u, iv, bt, c)",
            "JSON_ARRAY(\"q\"\"t\")", "JSON_ARRAY(x, NULL ABSENT ON NULL)",
            "JSON_ARRAY(x + 1, s || 'a', 'x''y\"z')",
            "JSON_ARRAY(x RETURNING VARCHAR(50))",
            "JSON_ARRAY('[1,2]' FORMAT JSON, '[1,2]')",
            "JSON_ARRAY(JSON_ARRAY(x), JSON_OBJECT('a': x ABSENT ON NULL))",
            "JSON_ARRAY(CAST(JSON_ARRAY(x) AS VARCHAR(50)))", "JSON_ARRAY(r)",
            "JSON_ARRAY(ARRAY[x, 1], ARRAY[JSON_ARRAY(x)])",
            "JSON_ARRAY(CASE WHEN x = 4 THEN JSON_ARRAY(1) ELSE s END)",
            "JSON_ARRAY(TRUE, 1.50, 1E3, DATE '2020-01-01')", "JSON_OBJECT()",
            "JSON_OBJECT(ABSENT ON NULL)", "JSON_OBJECT('a': x)",
            "JSON_OBJECT('a': x, 'b': NULL ABSENT ON NULL)",
            "JSON_OBJECT(KEY 'a' VALUE x, KEY 'b' VALUE s NULL ON NULL WITH"
            + " UNIQUE KEYS)",
            "JSON_OBJECT(id: x, id + 1: s WITH UNIQUE KEYS RETURNING"
            + " VARCHAR(80))", "JSON_OBJECT('a': x WITHOUT UNIQUE KEYS)",
            "JSON_OBJECT('a''b\"c': '[1]' FORMAT JSON, 'd': JSON_ARRAY(x))",
            "JSON_OBJECT('k' || id: JSON_OBJECT('a': JSON_ARRAY(x, s ABSENT ON"
            + " NULL)) NULL ON NULL)",
            "JSON_OBJECT(CAST(JSON_ARRAY(id) AS VARCHAR(9)): x)",
            "CHAR_LENGTH(JSON_ARRAY(x, s))", "JSON_ARRAY(x) || JSON_ARRAY(id)",
            "CASE WHEN JSON_ARRAY(x) = '[4]' THEN 1 ELSE 0 END",
            "CASE WHEN JSON_ARRAY(x ABSENT ON NULL) = '[]' THEN 1 ELSE 0 END",
            "UPPER(JSON_OBJECT('a': x))",
            "CAST(JSON_ARRAY(x RETURNING CLOB) AS VARCHAR(20))");
    }

    /** the limits of the clauses are kept */
    public void testJsonClauses() throws Exception {

        st.execute("CREATE TABLE a(x INT, v VARCHAR(50) GENERATED ALWAYS AS"
                   + " (JSON_ARRAY(x RETURNING VARCHAR(4))))");
        st.execute("CREATE TABLE b(x VARCHAR(5), y VARCHAR(5), v VARCHAR(50)"
                   + " GENERATED ALWAYS AS (JSON_OBJECT(x: 1, y: 2 WITH UNIQUE"
                   + " KEYS)))");
        st.execute("CREATE TABLE c(x INT, CHECK (JSON_ARRAY(x ABSENT ON NULL)"
                   + " <> '[]'))");

        for (int i = 0; i < 3; i++) {
            st.execute("INSERT INTO a(x) VALUES (12)");
            assertFails("22001", "INSERT INTO a(x) VALUES (123)");
            st.execute("INSERT INTO b(x, y) VALUES ('a', 'b')");
            assertFails("23505", "INSERT INTO b(x, y) VALUES ('a', 'a')");
            assertFails("22004", "INSERT INTO b(x, y) VALUES ('a', NULL)");
            st.execute("INSERT INTO c VALUES (1)");
            assertFails("23513", "INSERT INTO c VALUES (NULL)");
            st.execute("SHUTDOWN");
            open();
        }

        assertEquals("[12] | [12] | [12] | ", values("SELECT v FROM a"));
    }

    private void assertFails(String state, String sql) {

        try {
            st.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + " " + e, state, e.getSQLState());
        }
    }
}
