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
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * A column that is used as the argument of an SQL function is referenced in
 * the same way as one used in any other expression.
 */
@ForSubject(FunctionSQLInvoked.class)
public class FunctionArgumentReferenceTest extends TestCase {

    /** the expression of the first one is compared with the others */
    private static final String[] expressions = {
        "x + 1", "f1(x)", "f1(x + 0)", "f1(f1(x)) - 1", "f1(ABS(x))",
        "ABS(f1(x))", "f2(1, x)", "f2(x, 1)", "f2(f1(0), x)",
        "CASE WHEN x = -99 THEN 0 ELSE f1(x) END", "f3(1, f1(x), 0) - 1",
        "f1(CASE WHEN x IS NULL THEN NULL ELSE x END)", "j1(x) + 1"
    };

    /** objects that use the expression, without an alias of the table */
    private static final String[] objects = {
        "ALTER TABLE t ADD COLUMN g INT GENERATED ALWAYS AS (@)",
        "ALTER TABLE t ADD CONSTRAINT c CHECK (@ > 0)",
        "ALTER TABLE t ADD CONSTRAINT c CHECK (@ > id - 100)",
        "ALTER TABLE t ADD COLUMN g INT CHECK (g IS NULL OR @ > g)",
        "CREATE VIEW v AS SELECT id, @ AS e FROM t",
        "CREATE VIEW v AS SELECT id FROM t WHERE @ > 0",
        "CREATE VIEW v AS SELECT MAX(@) AS e FROM t",
        "CREATE VIEW v AS SELECT COUNT(*) AS e FROM t GROUP BY @",
        "CREATE FUNCTION h() RETURNS INT READS SQL DATA"
        + " RETURN (SELECT MAX(@) FROM t)",
        "CREATE TRIGGER r AFTER UPDATE ON t REFERENCING NEW ROW AS n"
        + " FOR EACH ROW WHEN (# > 0) INSERT INTO lg VALUES (n.id)",
        "CREATE TRIGGER r AFTER UPDATE ON t REFERENCING NEW ROW AS n"
        + " FOR EACH ROW INSERT INTO lg VALUES (#)",
        "CREATE TRIGGER r BEFORE UPDATE ON t REFERENCING NEW ROW AS n"
        + " FOR EACH ROW SET n.w = #",
        "CREATE TRIGGER r AFTER INSERT ON lg INSERT INTO lg2"
        + " SELECT @ FROM t"
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("functionargument").toFile();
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

    private void execute(String... statements) throws SQLException {

        for (String sql : statements) {
            try {
                st.execute(sql);
            } catch (SQLException e) {
                throw new SQLException(sql + " " + e.getMessage(),
                                       e.getSQLState(), e);
            }
        }
    }

    /** the rows, the count or the error */
    private String getResult(String sql) {

        StringBuilder sb = new StringBuilder();

        try {
            if (!st.execute(sql)) {
                return "count " + st.getUpdateCount();
            }

            try (ResultSet rs = st.getResultSet()) {
                int count = rs.getMetaData().getColumnCount();

                while (rs.next()) {
                    for (int i = 1; i <= count; i++) {
                        sb.append(rs.getString(i)).append(i == count
                                                          ? "|"
                                                          : " ");
                    }
                }
            }
        } catch (SQLException e) {
            return "error " + e.getSQLState();
        }

        return sb.toString();
    }

    private void createFunctions() throws SQLException {

        execute("CREATE FUNCTION f1(a INT) RETURNS INT DETERMINISTIC"
                + " CONTAINS SQL RETURN a + 1",
                "CREATE FUNCTION f2(a INT, b INT) RETURNS INT DETERMINISTIC"
                + " CONTAINS SQL RETURN a + b",
                "CREATE FUNCTION f3(a INT, b INT, c INT) RETURNS INT"
                + " DETERMINISTIC CONTAINS SQL RETURN a + b + c",
                "CREATE FUNCTION j1(a INT) RETURNS INT DETERMINISTIC NO SQL"
                + " RETURNS NULL ON NULL INPUT LANGUAGE JAVA EXTERNAL NAME"
                + " 'CLASSPATH:java.lang.Math.abs'",
                "CREATE TABLE lg(n INT)", "CREATE TABLE lg2(n INT)");
    }

    /** the results of the changes of the column */
    private String getResults(String object, String expression, String change,
                              boolean reopen) throws SQLException {

        StringBuilder sb = new StringBuilder();

        execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, w INT)",
                "INSERT INTO t VALUES (1, 5, 0), (2, 6, 0)",
                object.replace("@", expression).replace("#",
                               expression.replaceAll("\\b(x|id)\\b", "n.$1")));

        for (String sql : new String[] {
            change, "SELECT * FROM t ORDER BY id", "UPDATE t SET x = 7",
            "INSERT INTO lg VALUES (77)", "SELECT * FROM t ORDER BY id",
            "INSERT INTO t(id, x) VALUES (3, 4)",
            "INSERT INTO t(id) VALUES (4)", "SELECT * FROM v",
            "SELECT * FROM lg ORDER BY n",
            "SELECT * FROM lg2 ORDER BY n",
            "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS"
            + " WHERE TABLE_NAME = 'T'", "SELECT * FROM t ORDER BY id"
        }) {
            sb.append(sql).append(" => ").append(getResult(sql)).append('\n');
        }

        if (reopen) {
            execute("SHUTDOWN SCRIPT");
            open();
            sb.append("reopened ").append(
                getResult("SELECT * FROM t ORDER BY id"));
        }

        getResult("DROP VIEW v");
        getResult("DROP FUNCTION h");
        getResult("DROP TRIGGER r");
        execute("DROP TABLE t", "DELETE FROM lg", "DELETE FROM lg2");

        return sb.toString();
    }

    private void check(String change, boolean reopen) throws SQLException {

        for (String object : objects) {
            String expected = null;

            for (String expression : expressions) {
                String results = getResults(object, expression, change,
                                            reopen);

                if (expected == null) {
                    expected = results;
                }

                assertEquals(object + ' ' + expression + ' ' + change,
                             expected, results);
            }
        }
    }

    public void testDropColumn() throws SQLException {
        createFunctions();
        check("ALTER TABLE t DROP COLUMN x", false);
    }

    public void testDropColumnCascade() throws SQLException {
        createFunctions();
        check("ALTER TABLE t DROP COLUMN x CASCADE", false);
    }

    public void testRename() throws SQLException {
        createFunctions();
        check("ALTER TABLE t ALTER COLUMN x RENAME TO x2", false);
    }

    public void testDropOther() throws SQLException {
        createFunctions();
        check("ALTER TABLE t DROP COLUMN w", false);
    }

    public void testReopen() throws SQLException {

        createFunctions();

        for (String change : new String[] {
            "ALTER TABLE t DROP COLUMN x", "ALTER TABLE t DROP COLUMN x CASCADE"
        }) {
            for (int i = 0; i < 3; i++) {
                String expected = getResults(objects[i], expressions[0],
                                             change, true);

                assertEquals(expected,
                             getResults(objects[i], "f1(x)", change, true));
            }
        }
    }

    /** the generated column in detail */
    public void testGeneratedColumn() throws SQLException {

        createFunctions();
        execute("CREATE TABLE t(id INT PRIMARY KEY, x INT, z INT, y INT"
                + " GENERATED ALWAYS AS (f2(x, z)))",
                "INSERT INTO t(id, x, z) VALUES (1, 5, 6)");

        for (String sql : new String[] {
            "ALTER TABLE t DROP COLUMN x", "ALTER TABLE t DROP COLUMN z",
            "ALTER TABLE t DROP (x, z)"
        }) {
            assertEquals(sql, "error 42536", getResult(sql));
        }

        assertEquals("error 42502", getResult("DROP FUNCTION f2"));
        assertEquals("count 1",
                     getResult("INSERT INTO t(id, x, z) VALUES (2, 1, 1)"));
        assertEquals("1 5 6 11|2 1 1 2|",
                     getResult("SELECT * FROM t ORDER BY id"));
        execute("ALTER TABLE t DROP (y, z)");
        assertEquals("1 5|2 1|", getResult("SELECT * FROM t ORDER BY id"));
        execute("DROP FUNCTION f2");
    }
}
