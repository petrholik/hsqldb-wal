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
 * A constant converted to a CLOB or BLOB is a new LOB for each execution of the
 * statement, also in a view, a function, a trigger or a prepared statement.
 */
public class LobConstantTest extends TestCase {

    /** a definition and a query that uses it */
    private static final String[][] definitions = {
        { "CREATE VIEW vw AS SELECT CAST('a' AS CLOB) AS x FROM ta",
          "SELECT x FROM vw" },
        { "CREATE VIEW vw AS SELECT CONVERT('a', CLOB) AS x FROM ta",
          "SELECT x FROM vw" },
        { "CREATE VIEW vw AS SELECT CAST(X'01' AS BLOB) AS x FROM ta",
          "SELECT CAST(x AS VARBINARY(5)) FROM vw" },
        { "CREATE VIEW vw AS SELECT CAST('01' AS BLOB(3)) AS x FROM ta",
          "SELECT CAST(x AS VARBINARY(5)) FROM vw" },
        { "CREATE VIEW vw AS SELECT CAST(12 AS CLOB(3)) AS x FROM ta",
          "SELECT x FROM vw" },
        { "CREATE VIEW vw AS SELECT CAST(NULL AS CLOB) AS x, CAST(NULL AS BLOB)"
          + " AS y FROM ta", "SELECT x, y FROM vw" },
        { "CREATE VIEW vw AS SELECT id FROM ta WHERE c = CAST('b' AS CLOB)",
          "SELECT id FROM vw" },
        { "CREATE VIEW vw AS SELECT id FROM ta WHERE b = CAST(X'0102' AS BLOB)",
          "SELECT id FROM vw" },
        { "CREATE VIEW vw AS SELECT c FROM ta UNION ALL SELECT 'x' FROM ta",
          "SELECT c FROM vw ORDER BY CAST(c AS VARCHAR(5))" },
        { "CREATE VIEW vw AS SELECT 'x' AS c FROM ta UNION ALL SELECT c FROM"
          + " ta", "SELECT c FROM vw ORDER BY CAST(c AS VARCHAR(5))" },
        { "CREATE VIEW vw AS SELECT b FROM ta UNION ALL SELECT X'03' FROM ta",
          "SELECT CAST(b AS VARBINARY(5)) AS b FROM vw ORDER BY b" },
        { "CREATE VIEW vw AS SELECT c FROM ta UNION ALL SELECT NULL FROM ta",
          "SELECT c FROM vw ORDER BY CAST(c AS VARCHAR(5))" },
        { "CREATE VIEW vw AS SELECT c FROM ta UNION ALL (SELECT 'x' FROM ta"
          + " UNION ALL SELECT 'y' FROM ta)",
          "SELECT c FROM vw ORDER BY CAST(c AS VARCHAR(5))" },
        { "CREATE VIEW vw AS SELECT * FROM (VALUES (1, CAST('t' AS CLOB)), (2,"
          + " CAST('u' AS CLOB)), (3, 'v')) v(a, b)",
          "SELECT a, b FROM vw ORDER BY a" },
        { "CREATE VIEW vw AS WITH w AS (SELECT CAST('t' AS CLOB) AS x FROM ta)"
          + " SELECT x || 'z' AS x FROM w", "SELECT x FROM vw" },
        { "CREATE VIEW vw AS SELECT COALESCE(c, 'x') AS x, CASE WHEN id = 2"
          + " THEN c ELSE CAST('y' AS CLOB) END AS y, COALESCE(NULL, CAST('q'"
          + " AS CLOB)) AS z FROM ta", "SELECT x, y, z FROM vw" },
        { "CREATE VIEW vw AS SELECT (SELECT CAST('s' AS CLOB) FROM (VALUES 1))"
          + " AS x, CHAR_LENGTH(CAST('abc' AS CLOB)) AS y FROM ta",
          "SELECT x, y FROM vw" },
        { "CREATE FUNCTION f() RETURNS CLOB RETURN CAST('a' AS CLOB)",
          "VALUES f()" },
        { "CREATE FUNCTION f() RETURNS CLOB RETURN 'a'", "VALUES f()" },
        { "CREATE FUNCTION f() RETURNS CLOB BEGIN ATOMIC DECLARE x CLOB DEFAULT"
          + " 'd'; DECLARE y CLOB; SET y = CAST('e' AS CLOB); IF y = 'e' THEN"
          + " SET x = x || y; END IF; RETURN x; END", "VALUES f()" },
        { "CREATE FUNCTION f(z CLOB) RETURNS INT RETURN CHAR_LENGTH(z ||"
          + " CAST('xx' AS CLOB))", "VALUES f('abc'), f(CAST('a' AS CLOB))" },
        { "CREATE FUNCTION f() RETURNS TABLE(a INT, c CLOB) READS SQL DATA"
          + " RETURN TABLE(SELECT id, CAST('k' AS CLOB) FROM ta)",
          "SELECT a, c FROM TABLE(f())" },
        { "CREATE TRIGGER tr AFTER INSERT ON tb REFERENCING NEW AS n FOR EACH"
          + " ROW WHEN (n.id > 0) INSERT INTO ta VALUES (n.id + 10, CAST('t' AS"
          + " CLOB), CAST(X'09' AS BLOB))",
          "SELECT id, c, CAST(b AS VARBINARY(5)) FROM ta ORDER BY id" },
        { "CREATE TRIGGER tr BEFORE INSERT ON tb REFERENCING NEW AS n FOR EACH"
          + " ROW SET n.c = CAST('u' AS CLOB)", "SELECT id, c FROM tb" },
        { "CREATE TABLE tc(c CLOB, CHECK (c <> CAST('x' AS CLOB)), g INT"
          + " GENERATED ALWAYS AS (POSITION(CAST('b' AS CLOB) IN c)))",
          "SELECT c, g FROM tc" }
    };

    private File       dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("lobconstant").toFile();

        open();
    }

    protected void tearDown() throws Exception {

        s.execute("SHUTDOWN");

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir.getPath()
                                        + "/db", "SA", "");
        s = c.createStatement();
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }
        } catch (SQLException e) {
            throw new SQLException(sql, e);
        }

        return sb.toString();
    }

    private void createTables() throws SQLException {
        s.execute("DROP SCHEMA PUBLIC CASCADE");
        s.execute("CREATE TABLE ta(id INT, c CLOB, b BLOB)");
        s.execute("CREATE TABLE tb(id INT, c CLOB)");
        s.execute("INSERT INTO ta VALUES (1, 'b', X'0102')");
    }

    public void testReopen() throws SQLException {

        String[] shutdown = { "SHUTDOWN", "SHUTDOWN IMMEDIATELY",
                              "SHUTDOWN COMPACT", "SHUTDOWN SCRIPT" };

        for (int i = 0; i < definitions.length; i++) {
            String create = definitions[i][0];
            String query  = definitions[i][1];

            createTables();
            s.execute(create);

            String  expected = query(query);
            boolean insert   = create.startsWith("CREATE TRIGGER");

            for (int j = 0; j < 2; j++) {
                s.execute(shutdown[(i + j) % shutdown.length]);

                try {
                    open();
                } catch (SQLException e) {
                    fail(create + ' ' + e);
                }

                assertEquals(create, expected, query(query));
            }

            if (insert) {
                s.execute("INSERT INTO tb VALUES (1, 'q'), (2, 'r')");
                assertEquals(create,
                             create.contains("AFTER")
                             ? "1 b 0102 11 t 09 12 t 09 "
                             : "1 u 2 u ", query(query));
            } else if (create.startsWith("CREATE TABLE")) {
                s.execute("INSERT INTO tc(c) VALUES ('ab')");
                assertEquals(create, "ab 2 ", query(query));

                try {
                    s.execute("INSERT INTO tc(c) VALUES ('x')");
                    fail(create);
                } catch (SQLException e) {
                    assertEquals("23513", e.getSQLState());
                }
            }

            // the LOBs of earlier results are deleted
            s.execute("CHECKPOINT");

            if (!insert && !create.startsWith("CREATE TABLE")) {
                assertEquals(create, expected, query(query));
                assertEquals(create, expected, query(query));
            }
        }
    }

    /** the LOB of one execution is not used by the rows of the next one */
    public void testPreparedStatement() throws SQLException {

        createTables();
        s.execute("DELETE FROM ta");

        String[] inserts = {
            "INSERT INTO ta VALUES (?, CAST('abc' AS CLOB), CAST(X'0102' AS"
            + " BLOB))",
            "INSERT INTO ta SELECT ?, CAST('abc' AS CLOB), CAST(X'0102' AS"
            + " BLOB) FROM (VALUES 1)",
            "INSERT INTO ta VALUES (?, 'abc', X'0102')",
            "MERGE INTO ta USING (VALUES CAST(? AS INT)) x(i) ON ta.id = x.i"
            + " WHEN NOT MATCHED THEN INSERT VALUES (x.i, CAST('abc' AS CLOB),"
            + " CAST(X'0102' AS BLOB))"
        };

        for (String insert : inserts) {
            for (int mode = 0; mode < 2; mode++) {
                boolean autoCommit = mode == 0;

                c.setAutoCommit(autoCommit);

                try (PreparedStatement p = c.prepareStatement(insert);
                        PreparedStatement q = c.prepareStatement(
                            "SELECT COUNT(*) FROM ta WHERE c = CAST('abc' AS"
                            + " CLOB) AND b = CAST(X'0102' AS BLOB)")) {
                    for (int i = 1; i <= 4; i++) {
                        p.setInt(1, i);
                        assertEquals(insert, 1, p.executeUpdate());

                        try (ResultSet rs = q.executeQuery()) {
                            rs.next();
                            assertEquals(insert, i % 2 == 1 ? 1
                                                            : 2, rs.getInt(1));
                        }

                        assertEquals(
                            insert, i % 2 == 1 ? i + " abc 0102 "
                                               : i - 1 + " abc 0102 " + i
                                                 + " abc 0102 ", query(
                                "SELECT id, c, CAST(b AS VARBINARY(9)) FROM ta"
                                + " ORDER BY id"));

                        if (i % 2 == 0) {
                            s.execute("DELETE FROM ta");
                        }

                        c.commit();
                        s.execute("CHECKPOINT");
                    }
                }
            }
        }

        c.setAutoCommit(true);
    }

    /** rows inserted by one statement have their own LOBs */
    public void testRowsOfOneStatement() throws SQLException {

        createTables();
        s.execute("DELETE FROM ta");
        s.execute("INSERT INTO ta SELECT i, CAST('abc' AS CLOB), CAST(X'0102'"
                  + " AS BLOB) FROM UNNEST(SEQUENCE_ARRAY(1, 5, 1)) t(i)");
        s.execute("DELETE FROM ta WHERE id = 1");
        s.execute("UPDATE ta SET c = CAST('new' AS CLOB) WHERE id < 4");
        s.execute("DELETE FROM ta WHERE id = 2");
        s.execute("CHECKPOINT");
        assertEquals("3 new 0102 4 abc 0102 5 abc 0102 ",
                     query("SELECT id, c, CAST(b AS VARBINARY(9)) FROM ta ORDER"
                           + " BY id"));
        assertEquals("6 ",
                     query("SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS WHERE"
                           + " LOB_USAGE_COUNT > 0"));
    }

    /** the results are the same as before */
    public void testExpressions() throws SQLException {

        createTables();

        String[][] rows = {
            { "CAST('abc' AS CLOB)", "abc" },
            { "CAST('abc' AS CLOB(2))", "ab" },
            { "CAST(CAST('abc' AS CLOB) AS VARCHAR(2))", "ab" },
            { "CAST(CAST(CAST('abc' AS CLOB) AS CLOB) AS CHAR(4)) || 'x'",
              "abc x" }, { "CAST('abc' AS CLOB) || 'x'", "abcx" },
            { "UPPER(CAST('abc' AS CLOB))", "ABC" },
            { "SUBSTRING(CAST('abc' AS CLOB) FROM 2)", "bc" },
            { "POSITION('b' IN CAST('abc' AS CLOB))", "2" },
            { "OCTET_LENGTH(CAST(X'010203' AS BLOB))", "3" },
            { "CAST('b' AS CLOB) = c", "TRUE" },
            { "c = CAST('b' AS CLOB)", "TRUE" },
            { "CAST('b' AS CLOB) = 'b'", "TRUE" },
            { "CAST('b' AS CLOB) IN ('a', c)", "TRUE" },
            { "c IN (CAST('b' AS CLOB), CAST('d' AS CLOB))", "TRUE" },
            { "CAST('b' AS CLOB) IS NULL", "FALSE" },
            { "CAST(NULL AS CLOB) IS NULL", "TRUE" },
            { "CAST('b' AS CLOB) LIKE 'b%'", "TRUE" },
            { "NULLIF(CAST('b' AS CLOB), c)", null },
            { "COALESCE(CAST(NULL AS CLOB), CAST('z' AS CLOB))", "z" },
            { "(SELECT MAX(CHAR_LENGTH(CAST('zz' AS CLOB))) FROM ta)", "2" }
        };

        for (String[] row : rows) {
            assertEquals(row[0], row[1] + ' ',
                         query("SELECT " + row[0] + " FROM ta"));
        }

        assertEquals("1 ", query("SELECT COUNT(CAST('zz' AS CLOB)) FROM ta"));

        try {
            query("SELECT CAST('abcdef' AS BLOB(2)), CAST('zz' AS BLOB) FROM"
                  + " ta");
            fail();
        } catch (SQLException e) {
            assertEquals("22018", ((SQLException) e.getCause()).getSQLState());
        }
    }
}
