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

import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.ParameterMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * The CAST of a parameter gives the same value as the CAST of a constant.
 */
@ForSubject(ParserDQL.class)
public class CastParameterTest extends WaitTestCase {

    /** Values and the types they are cast to. */
    private static final String[][] VALUES = {
        {
            "'abcdef'|' ab'|'a'|''|'abc   '|'12'|'-1.257'|'2020-02-29'"
            + "|'10:11:12.345'|'2020-02-29 10:11:12.345'|'TRUE'",
            "VARCHAR(3)|CHAR(3)|VARCHAR(20)|CHAR(8)|CLOB(3)|CLOB|LONGVARCHAR"
            + "|VARCHAR(1)|CHAR|VARCHAR_IGNORECASE(3)|INTEGER|SMALLINT"
            + "|DECIMAL(3,1)|DECIMAL(2)|DECIMAL|DOUBLE|BOOLEAN|DATE"
            + "|TIME(1)|TIME(3)|TIMESTAMP(0)|TIMESTAMP(3)"
        }, {
            "X'01020304'|X''|X'01'|X'010000'",
            "BINARY(3)|VARBINARY(3)|VARBINARY(20)|BINARY(5)|BLOB(3)|BLOB"
            + "|BINARY|BIT(8)|BIT(12)|BIT VARYING(8)|BIT VARYING(100)"
        }, {
            "12|0|-5|123456|32768",
            "SMALLINT|INTEGER|BIGINT|DECIMAL(3)|DECIMAL(4,1)|DECIMAL(9,2)"
            + "|NUMERIC(2)|DOUBLE|BOOLEAN"
        }, {
            "12.5|0.0|-1.257|1234.56",
            "INTEGER|BIGINT|DECIMAL(3)|DECIMAL(4,1)|DECIMAL(9,2)|NUMERIC(2)"
        }, {
            "TIMESTAMP '2020-02-29 10:11:12.987654'"
            + "|TIMESTAMP '1969-12-31 23:59:59.5'",
            "TIMESTAMP|TIMESTAMP(0)|TIMESTAMP(3)|DATE"
        }, {
            "DATE '2020-02-29'|DATE '1969-12-31'",
            "DATE|TIMESTAMP(0)|TIMESTAMP"
        }, {
            "TIME '10:11:12'|TIME '00:00:00'", "TIME|TIME(0)|TIME(3)"
        }
    };
    private Connection c;
    private Statement  s;

    private void checkAll() throws SQLException {
        for (String[] group : VALUES) {
            for (String value : group[0].split("[|]")) {
                for (String type : group[1].split("[|]")) {
                    check(value, type);
                }
            }
        }
    }

    private void check(String constant, String type) throws SQLException {
        Object value;

        try (ResultSet r = s.executeQuery("SELECT " + constant
                                          + " FROM (VALUES (1))")) {
            r.next();

            value = r.getObject(1);
        }

        String[] forms = {
            "CAST(# AS " + type + ")", "CONVERT(#, " + type + ")",
            "CAST(CAST(# AS " + type + ") AS VARCHAR(100))",
            "CAST(CAST(# AS " + type + ") AS CLOB)",
            "COALESCE(CAST(# AS " + type + "), NULL)",
            "CASE WHEN CAST(# AS " + type + ") IS NULL THEN 1 ELSE 2 END"
        };

        for (String form : forms) {
            String sql      = "SELECT " + form + " FROM (VALUES (1))";
            String message  = sql + " " + constant;
            String expected = get(sql.replace("#", constant), null);
            String result   = get(sql.replace('#', '?'), value);

            // the parameter has the type of the cast
            if (type.startsWith("DECIMAL") && expected.startsWith("22018")
                    || expected.startsWith("42561")) {
                continue;
            }

            assertEquals(message, expected, result);
            assertEquals(message, get(sql.replace("#", "CAST(NULL AS " + type
                         + ")"), null), get(sql.replace('#', '?'), "null"));
        }

        checkInsert(constant, type, value);
    }

    /** Stores the value in columns of the type and of a longer type. */
    private void checkInsert(String constant, String type,
                             Object value) throws SQLException {
        String cast = "CAST(# AS " + type + ")";
        String other = type.startsWith("VARCHAR") || type.startsWith("CHAR")
                       ? "VARCHAR(100)"
                       : type.startsWith("DECIMAL")
                         ? "DECIMAL(20,8)"
                         : type;

        s.execute("CREATE TABLE z(id INT, a " + type + ", b " + other + ")");

        String sql = "INSERT INTO z VALUES (#, " + cast + ", " + cast + ")";

        try {
            s.execute(sql.replaceFirst("#", "1").replace("#", constant));
        } catch (SQLException e) {
            s.execute("DROP TABLE z");

            return;
        }

        try (PreparedStatement p = c.prepareStatement(sql.replace("#",
                "?"))) {
            p.setInt(1, 2);
            p.setObject(2, value);
            p.setObject(3, value);
            p.executeUpdate();
        }

        String message = constant + " AS " + type;

        for (String column : new String[]{ "a", "b" }) {
            assertEquals(message,
                         get("SELECT " + column + " FROM z WHERE id = 1",
                             null),
                         get("SELECT " + column + " FROM z WHERE id = 2",
                             null));
        }

        s.execute("DROP TABLE z");
    }

    private String get(String sql, Object value) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            if (sql.indexOf('?') >= 0) {
                p.setObject(1, "null".equals(value) ? null : value);
            }

            try (ResultSet r = p.executeQuery()) {
                r.next();

                return toText(r.getObject(1)) + " "
                       + r.getMetaData().getColumnTypeName(1) + "("
                       + r.getMetaData().getPrecision(1) + ", "
                       + r.getMetaData().getScale(1) + ")";
            }
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private static String toText(Object o) throws SQLException {
        if (o instanceof byte[]) {
            return Arrays.toString((byte[]) o);
        } else if (o instanceof Clob) {
            return ((Clob) o).getSubString(1, (int) ((Clob) o).length());
        } else if (o instanceof Blob) {
            return Arrays.toString(((Blob) o).getBytes(1,
                (int) ((Blob) o).length()));
        } else if (o instanceof Array) {
            return Arrays.toString((Object[]) ((Array) o).getArray());
        }

        return String.valueOf(o);
    }

    public void testEmbedded() throws Exception {
        open("LOCKS");

        c = admin;
        s = super.s;

        checkAll();
    }

    public void testServer() throws Exception {
        open("LOCKS");

        Server server = startServer(db, false);

        try (Connection n = connect(server)) {
            c = n;
            s = n.createStatement();

            checkAll();
        } finally {
            server.stop();
        }
    }

    public void testDomain() throws Exception {
        open("LOCKS");

        c = admin;
        s = super.s;

        s.execute("CREATE DOMAIN d AS INTEGER CHECK (VALUE > 5)");
        s.execute("CREATE DOMAIN e AS VARCHAR(3) CHECK (VALUE <> 'abc')");

        for (String form : new String[]{ "CAST(# AS %s)",
                "CAST(CAST(# AS %s) AS VARCHAR(20))" }) {
            for (String[] item : new String[][] {
                { "d", "6" }, { "d", "5" }, { "d", "-1" }, { "e", "ab" },
                { "e", "abc" }, { "e", "abcd" }, { "e", "xyzabc" }
            }) {
                String constant = item[0].equals("d")
                                  ? item[1]
                                  : "'" + item[1] + "'";
                Object value = item[0].equals("d")
                               ? (Object) Integer.valueOf(item[1])
                               : item[1];
                String sql = "SELECT " + String.format(form, item[0])
                             + " FROM (VALUES (1))";

                assertEquals(sql + " " + constant,
                             get(sql.replace("#", constant), null),
                             get(sql.replace("#", "?"), value));
            }
        }
    }

    public void testNested() throws Exception {
        open("LOCKS");

        c = admin;
        s = super.s;

        for (String[] item : new String[][] {
            { "CAST(CAST(# AS DATE) AS TIMESTAMP(0))",
              "'2020-02-29'" },
            { "CAST(CAST(# AS TIMESTAMP(0)) AS DATE)",
              "'2020-02-29 10:11:12'" },
            { "CAST(CAST(# AS VARCHAR(2)) AS INTEGER)", "'1234'" },
            { "CAST(CAST(# AS CHAR(5)) AS VARCHAR(9)) || 'x'", "'12'" },
            { "CAST(CAST(CAST(# AS VARCHAR(4)) AS CHAR(2)) AS CHAR(4))"
              + " || 'x'", "'abcdef'" },
            { "CHAR_LENGTH(CAST(# AS CHAR(7)))", "'ab'" },
            { "OCTET_LENGTH(CAST(# AS BINARY(7)))", "X'01'" },
            { "BIT_LENGTH(CAST(# AS BIT(7)))", "B'01'" },
            { "CAST(# AS VARCHAR(3)) = 'abc'", "'abcd'" },
            { "CAST(# AS VARCHAR(3)) IN ('abc', 'x')", "'abcd'" },
            { "CAST(# AS VARCHAR(3)) LIKE 'a_c'", "'abcd'" }
        }) {
            Object value;

            try (ResultSet r = s.executeQuery("SELECT " + item[1]
                                              + " FROM (VALUES (1))")) {
                r.next();

                value = r.getObject(1);
            }

            String sql = "SELECT CASE WHEN TRUE THEN " + item[0]
                         + " END FROM (VALUES (1))";

            assertEquals(sql, get(sql.replace("#", item[1]), null),
                         get(sql.replace("#", "?"), value));
        }
    }

    /** The parameter keeps the type of the cast. */
    public void testMetaData() throws Exception {
        open("LOCKS");

        for (String type : new String[]{ "VARCHAR(3)", "CHARACTER(3)",
                "DECIMAL(4,1)", "BINARY(3)", "INTEGER", "DATE",
                "TIMESTAMP(3)", "VARBINARY(5)" }) {
            for (String sql : new String[] {
                "SELECT CAST(? AS " + type + ") FROM (VALUES (1))",
                "SELECT CAST(CAST(? AS " + type
                + ") AS VARCHAR(100)) FROM (VALUES (1))",
                "SELECT 1 FROM t WHERE CAST(? AS " + type + ") IS NULL",
                "SELECT CONVERT(?, " + type + ") FROM (VALUES (1))"
            }) {
                try (PreparedStatement p = admin.prepareStatement(sql)) {
                    ParameterMetaData m = p.getParameterMetaData();

                    assertEquals(sql, 1, m.getParameterCount());
                    assertEquals(sql, type.replaceFirst("\\(.*", ""),
                                 m.getParameterTypeName(1));

                    if (type.contains("(") && !type.startsWith("TIME")) {
                        assertTrue(sql, type.contains(
                            "(" + m.getPrecision(1)));
                    }
                }
            }
        }
    }

    /** An index is still used for the condition. */
    public void testStatements() throws Exception {
        open("LOCKS");

        c = admin;
        s = super.s;

        s.execute("CREATE TABLE z(v VARCHAR(5) PRIMARY KEY, d DATE)");
        s.execute("CREATE INDEX x ON z(d)");
        s.execute("INSERT INTO z VALUES ('abc', DATE '2020-02-29'),"
                  + " ('abcd', DATE '2020-03-01'), ('b', NULL)");

        for (String[] item : new String[][] {
            { "v = CAST(? AS VARCHAR(3))", "abcd", "abc" },
            { "v > CAST(? AS VARCHAR(3))", "abcd", "abcd b" },
            { "v IN (CAST(? AS VARCHAR(3)), 'b')", "abcd", "abc b" },
            { "d = CAST(? AS DATE)", "2020-03-01", "abcd" },
            { "d >= CAST(? AS DATE)", "2020-02-29", "abc abcd" }
        }) {
            String sql = "SELECT v FROM z WHERE " + item[0] + " ORDER BY v";

            try (PreparedStatement p = c.prepareStatement(sql)) {
                p.setString(1, item[1]);

                try (ResultSet r = p.executeQuery()) {
                    StringBuilder sb = new StringBuilder();

                    while (r.next()) {
                        sb.append(' ').append(r.getString(1));
                    }

                    assertEquals(sql, item[2], sb.substring(1));
                }
            }

            try (PreparedStatement p = c.prepareStatement(
                    "EXPLAIN PLAN FOR " + sql);
                    ResultSet r = p.executeQuery()) {
                StringBuilder sb = new StringBuilder();

                while (r.next()) {
                    sb.append(r.getString(1)).append('\n');
                }

                assertFalse(sql + sb, sb.indexOf("access=FULL SCAN") >= 0
                            && !item[0].contains("IN"));
            }
        }

        try (PreparedStatement p = c.prepareStatement("SELECT"
                + " CAST(? AS VARCHAR(2)) || MAX(v), COUNT(*) FROM z"
                + " GROUP BY CAST(? AS VARCHAR(2)), d ORDER BY"
                + " CAST(? AS CHAR(3)), 1")) {
            for (int i = 1; i < 4; i++) {
                p.setString(i, "xyz");
            }

            try (ResultSet r = p.executeQuery()) {
                r.next();
                assertEquals("xyabc", r.getString(1));
                r.next();
                assertEquals("xyabcd", r.getString(1));
            }
        }

        try (PreparedStatement p = c.prepareStatement("MERGE INTO z USING"
                + " (VALUES (CAST(? AS VARCHAR(3)))) AS n(v) ON z.v = n.v"
                + " WHEN MATCHED THEN UPDATE SET z.d = CAST(? AS DATE)"
                + " WHEN NOT MATCHED THEN INSERT (v) VALUES (n.v)")) {
            for (String v : new String[]{ "abcdef", "klmnop" }) {
                p.setString(1, v);
                p.setString(2, "1999-01-01");
                assertEquals(1, p.executeUpdate());
            }
        }

        assertEquals("abc 1999-01-01 klm null",
                     get(s, "SELECT v, d FROM z WHERE v IN ('abc', 'klm')"
                         + " ORDER BY v"));
    }
}
