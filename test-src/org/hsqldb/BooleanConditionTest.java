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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * A condition must be boolean, in all statements and expressions.
 */
public class BooleanConditionTest extends TestCase {

    /** the type of each column is a type that is not boolean */
    private static final String[] COLUMNS = {
        "i INT", "b BIGINT", "d DECIMAL(5,2)", "e DOUBLE", "v VARCHAR(5)",
        "c CHAR(4)", "dt DATE", "ts TIMESTAMP", "tz TIMESTAMP WITH TIME ZONE",
        "tm TIME", "iv INTERVAL DAY", "vb VARBINARY(3)", "bt BIT(1)",
        "bv BIT VARYING(3)", "u UUID", "cl CLOB", "bl BLOB", "a INT ARRAY",
        "ba BOOLEAN ARRAY"
    };

    /** the statements of a function, with a condition */
    private static final String[] ROUTINES = {
        "IF $ THEN RETURN 1; END IF;",
        "IF p = 5 THEN RETURN 1; ELSEIF $ THEN RETURN 2; END IF;",
        "WHILE $ DO SET n = n + 1; IF n > 3 THEN RETURN n; END IF; END WHILE;",
        "REPEAT SET n = n + 1; UNTIL n > 3 OR n = 1 AND ($) END REPEAT;",
        "REPEAT SET n = n + 1; UNTIL $ END REPEAT;",
        "CASE WHEN $ THEN RETURN 1; ELSE RETURN 2; END CASE;",
        "CASE WHEN p = 5 THEN RETURN 1; WHEN $ THEN RETURN 2; ELSE RETURN 3;"
        + " END CASE;", "SET n = CASE WHEN $ THEN 1 ELSE 2 END;"
    };

    /** the queries with a condition */
    private static final String[] QUERIES = {
        "SELECT CASE WHEN $ THEN 1 ELSE 2 END FROM t",
        "SELECT CASE WHEN i = 7 THEN 1 WHEN $ THEN 2 END FROM t",
        "SELECT CASEWHEN($, 1, 2) FROM t", "SELECT * FROM t WHERE $",
        "SELECT * FROM t WHERE i = 1 AND ($)", "SELECT * FROM t WHERE NOT ($)",
        "SELECT * FROM t WHERE i = 1 OR ($)",
        "SELECT * FROM t JOIN (VALUES 1) x(y) ON $",
        "SELECT * FROM t LEFT JOIN (VALUES 1) x(y) ON $",
        "SELECT COUNT(*) FILTER (WHERE $) FROM t",
        "DELETE FROM t WHERE $", "UPDATE t SET i = 2 WHERE $",
        "UPDATE t SET i = CASE WHEN $ THEN 3 ELSE 4 END",
        "MERGE INTO t USING (VALUES 1) x(y) ON $ WHEN MATCHED THEN DELETE",
        "MERGE INTO t USING (VALUES 1) x(y) ON i = y WHEN MATCHED AND $ THEN"
        + " DELETE", "SELECT MAX(CASE WHEN $ THEN 1 END) FROM t"
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:booleancondition",
                                        "SA", "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(" + String.join(", ", COLUMNS)
                  + ", o BOOLEAN)");
        s.execute("INSERT INTO t(i, o) VALUES (1, TRUE)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private void refused(String sql, String... states) {

        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertTrue(sql + ' ' + e.getSQLState() + ' ' + e,
                       String.join(" ", states).contains(e.getSQLState()));
        }
    }

    private String get(String sql) throws SQLException {

        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();

            return rs.getString(1);
        }
    }

    private static String function(String type, String body) {
        return "CREATE FUNCTION f(p " + type + ") RETURNS INT READS SQL DATA"
               + " BEGIN ATOMIC DECLARE n INT DEFAULT 0; " + body
               + " RETURN n; END";
    }

    public void testRoutine() throws SQLException {

        for (String column : COLUMNS) {
            String type = column.substring(column.indexOf(' ') + 1);

            for (String routine : ROUTINES) {
                if (routine.contains("p = 5") && !type.equals("INT")) {
                    continue;
                }

                String sql = function(type, routine.replace("$", "p"));

                refused(sql, "42568");
            }
        }

        String[] conditions = {
            "1", "'true'", "B'1'", "(p, p)", "(p = 1, p = 2)", "p + 1",
            "(SELECT i FROM t)", "(SELECT o, o FROM t)", "p = 1 AND p",
            "CASE WHEN p = 1 THEN 1 ELSE 0 END", "CURRENT_DATE"
        };

        for (String condition : conditions) {
            for (String routine : ROUTINES) {
                refused(function("INT", routine.replace("$", condition)),
                        "42568", "42564", "42565", "42563");
            }
        }

        // the function was not created
        refused("DROP FUNCTION f", "42501");
    }

    public void testQuery() {

        for (String column : COLUMNS) {
            String name = column.substring(0, column.indexOf(' '));

            for (String query : QUERIES) {
                refused(query.replace("$", name), "42568", "42563");
            }
        }

        for (String condition : new String[] {
            "1", "'true'", "(SELECT i FROM t)", "(SELECT o, o FROM t)", "i + 1",
            "(o, o)", "(o, o, o)"
        }) {
            for (String query : QUERIES) {
                refused(query.replace("$", condition), "42568", "42563",
                        "42564", "42565");
            }
        }
    }

    public void testDefinition() throws SQLException {

        for (String column : COLUMNS) {
            String name = column.substring(0, column.indexOf(' '));

            refused("CREATE VIEW w AS SELECT CASE WHEN " + name
                    + " THEN 1 END AS x FROM t", "42568");
            refused("CREATE TRIGGER g BEFORE UPDATE ON t REFERENCING NEW AS n"
                    + " FOR EACH ROW WHEN (n." + name + ") SET n.i = 1",
                    "42568");
            refused("CREATE TRIGGER g BEFORE UPDATE ON t REFERENCING NEW AS n"
                    + " FOR EACH ROW IF n." + name + " THEN SET n.i = 1; END"
                    + " IF", "42568");
            refused("CREATE TABLE tt(" + column + ", CHECK (" + name + "))",
                    "42568", "42534");

            if (!column.matches(".*(LOB|ARRAY)")) {
                refused("CREATE TABLE tt(" + column + ", g INT GENERATED ALWAYS"
                        + " AS (CASE WHEN " + name + " THEN 1 END))", "42568");
            }
        }
    }

    /** boolean conditions, NULL is not true */
    public void testAccepted() throws SQLException {

        String[][] rows = {
            { "p", "TRUE", "FALSE", "NULL" },
            { "NOT p", "FALSE", "TRUE", "NULL" },
            { "p IS TRUE", "TRUE", "FALSE", "FALSE" },
            { "p IS NOT TRUE", "FALSE", "TRUE", "TRUE" },
            { "(p)", "TRUE", "FALSE", "NULL" },
            { "p = TRUE", "TRUE", "FALSE", "NULL" },
            { "p OR FALSE", "TRUE", "FALSE", "NULL" },
            { "p IS NULL", "FALSE", "FALSE", "TRUE" },
            { "COALESCE(p, TRUE)", "TRUE", "FALSE", "TRUE" },
            { "(SELECT o FROM t WHERE p)", "TRUE", "NULL", "NULL" },
            { "EXISTS (SELECT o FROM t WHERE p)", "TRUE", "FALSE", "FALSE" },
            { "CAST(p AS BOOLEAN)", "TRUE", "FALSE", "NULL" },
            { "CASE WHEN p THEN FALSE ELSE TRUE END", "FALSE", "TRUE",
              "TRUE" },
            { "TRUE", "TRUE", "TRUE", "TRUE" },
            { "NULL", "NULL", "NULL", "NULL" },
            { "CAST(NULL AS BOOLEAN)", "NULL", "NULL", "NULL" }
        };
        String[] arguments = { "TRUE", "FALSE", "NULL" };

        for (String[] row : rows) {
            s.execute("CREATE FUNCTION f(p BOOLEAN) RETURNS INT READS SQL DATA"
                      + " BEGIN ATOMIC DECLARE n INT DEFAULT 0; IF " + row[0]
                      + " THEN SET n = 1; END IF; IF p AND FALSE THEN SET n ="
                      + " 0; ELSEIF " + row[0] + " THEN SET n = n + 10; END"
                      + " IF; CASE WHEN " + row[0] + " THEN SET n = n + 100;"
                      + " ELSE SET n = n; END CASE; l: WHILE " + row[0]
                      + " DO SET n = n + 1000; LEAVE l; END WHILE l; l2: REPEAT"
                      + " SET n = n + 10000; IF MOD(n / 10000, 10) = 2 THEN"
                      + " LEAVE l2; END IF; UNTIL " + row[0] + " END REPEAT l2;"
                      + " SET n = n + CASE WHEN " + row[0]
                      + " THEN 100000 ELSE 0 END; RETURN n; END");

            for (int i = 0; i < arguments.length; i++) {
                assertEquals(row[0] + ' ' + arguments[i],
                             row[i + 1].equals("TRUE") ? "111111" : "20000",
                             get("VALUES f(CAST(" + arguments[i]
                                 + " AS BOOLEAN))"));
            }

            s.execute("DROP FUNCTION f");
        }
    }

    public void testParameter() throws SQLException {

        for (String sql : new String[] {
            "SELECT CASE WHEN ? THEN 1 ELSE 2 END FROM t",
            "SELECT CASEWHEN(?, 1, 2) FROM t",
            "SELECT CASE WHEN i = 5 THEN 3 WHEN ? THEN 1 ELSE 2 END FROM t",
            "SELECT CASE WHEN NOT ? THEN 2 WHEN o THEN 1 END FROM t WHERE"
            + " o OR ?"
        }) {
            try (PreparedStatement p = c.prepareStatement(sql)) {
                for (Boolean value : new Boolean[]{ true, false }) {
                    int count = p.getParameterMetaData().getParameterCount();

                    for (int i = 1; i <= count; i++) {
                        assertEquals(sql, "BOOLEAN",
                                     p.getParameterMetaData()
                                      .getParameterTypeName(i));
                        p.setBoolean(i, value);
                    }

                    try (ResultSet rs = p.executeQuery()) {
                        rs.next();
                        assertEquals(sql, value ? 1 : 2, rs.getInt(1));
                    }
                }
            }
        }

        assertEquals("2", get("SELECT CASE WHEN NULL THEN 1 ELSE 2 END FROM"
                              + " t"));
    }

    /**
     * A database of an older version with a function that is not valid now is
     * opened, and the function works in the same way as before.
     */
    public void testOlderVersion() throws Exception {

        File   dir = Files.createTempDirectory("booleancondition").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            try (Connection con = DriverManager.getConnection(url, "SA", "");
                    Statement st = con.createStatement()) {
                st.execute("CREATE FUNCTION f(x INT, y BOOLEAN) RETURNS INT"
                           + " BEGIN ATOMIC IF y THEN RETURN 1; END IF; RETURN"
                           + " 2; END");
                st.execute("CREATE TABLE r(x INT, y BOOLEAN)");
                st.execute("CREATE VIEW w AS SELECT CASE WHEN y THEN 1 END AS z"
                           + " FROM r");
                st.execute("SHUTDOWN");
            }

            File   script = new File(dir, "db.script");
            String text   = new String(Files.readAllBytes(script.toPath()),
                                       "ISO-8859-1");
            String old    = text.replace("IF Y THEN", "IF X THEN")
                                .replace("WHEN Y THEN", "WHEN X THEN")
                                .replace("WHEN PUBLIC.R.Y THEN",
                                         "WHEN PUBLIC.R.X THEN");

            assertFalse(text, text.equals(old));
            assertTrue(old, old.contains("IF X THEN"));
            Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

            for (int i = 0; i < 2; i++) {
                try (Connection con = DriverManager.getConnection(url, "SA",
                                                                  "");
                        Statement st = con.createStatement()) {
                    try (ResultSet rs = st.executeQuery(
                            "VALUES f(1, TRUE)")) {
                        rs.next();
                        assertEquals(2, rs.getInt(1));
                    }

                    st.execute("DELETE FROM r");
                    st.execute("SHUTDOWN");
                }
            }
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }
}
