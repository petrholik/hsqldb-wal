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
import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * An asterisk in the statement of a view, a routine or a trigger is stored as
 * the list of the columns. The statement must have the same result when the
 * database is opened again, and when columns are added to the tables.
 */
@ForSubject(Token.class)
public class StoredStatementsTest extends TestCase {

    private static final String[] tables = {
        "CREATE TABLE ta(id INT PRIMARY KEY, x INT,"
        + " \"lower case\" VARCHAR(9))",
        "CREATE TABLE tb(id INT PRIMARY KEY, x INT, z INT)",
        "CREATE SCHEMA other",
        "CREATE TABLE other.ta(id INT, w INT)",
        "CREATE TABLE \"a.\"\"b\"(\"x \"\"y\" INT, \"select\" INT, \"*\" INT)",
        "INSERT INTO ta VALUES (1, 1, 'p'), (2, 5, 'q')",
        "INSERT INTO tb VALUES (1, 1, 7), (3, 5, 9)",
        "INSERT INTO other.ta VALUES (1, 77)",
        "INSERT INTO \"a.\"\"b\" VALUES (1, 2, 3)",
        "CREATE FUNCTION tf(p INT) RETURNS TABLE(k INT, m INT)"
        + " READS SQL DATA RETURN TABLE(SELECT id, x + p FROM ta)"
    };
    private static final String[] queries = {

        // tables
        "SELECT * FROM ta",
        "SELECT * FROM ta \"q r\"",
        "SELECT * FROM other.ta",
        "SELECT ta.* FROM other.ta",
        "SELECT \"TA\".* FROM ta",
        "SELECT ta.*, other.ta.w FROM ta JOIN other.ta ON ta.id = w",
        "SELECT * FROM ta ORDER BY id DESC LIMIT 1",
        "SELECT * FROM ta FETCH 1 ROWS ONLY",
        "SELECT ta.*, 1 AS one, ta.* FROM ta",
        "SELECT * FROM INFORMATION_SCHEMA.SCHEMATA WHERE FALSE",
        "TABLE ta",
        "TABLE other.ta",
        "TABLE ta UNION ALL TABLE ta",
        "(TABLE ta) ORDER BY 1 LIMIT 1",
        "SELECT * FROM (TABLE ta) q(i, j, k)",
        "SELECT id FROM ta WHERE (id, x) IN"
        + " (SELECT id, w - 76 FROM (TABLE other.ta))",

        // not columns
        "SELECT id * x AS m, 2 * id AS n FROM ta",
        "SELECT COUNT(*), COUNT(*) FILTER (WHERE id > 1) FROM ta",
        "SELECT CASE WHEN id = 1 THEN x * 2 ELSE 3 * x END FROM ta",

        // names in quotes
        "SELECT * FROM \"a.\"\"b\"",
        "SELECT \"a.\"\"b\".* FROM \"a.\"\"b\"",
        "SELECT \"a.\"\"b\".\"x \"\"y\", \"select\" FROM \"a.\"\"b\"",
        "SELECT \"y \"\"q\".* FROM tb AS \"y \"\"q\"",
        "SELECT \"y \"\"q\".\"a \"\"b\""
        + " FROM tb AS \"y \"\"q\"(\"a \"\"b\", c, d)",
        "SELECT * FROM ta q(\"a b\", \"SELECT\", \"x\"\"y\")",
        "SELECT x.\"lower case\", y.*"
        + " FROM ta x(\"lower case\", j, \"a.b\")"
        + " JOIN tb AS \"y \"\"q\" ON TRUE JOIN tb y ON TRUE",
        "WITH \"w \"\"1\"(\"a \"\"b\") AS (SELECT id FROM ta)"
        + " SELECT \"w \"\"1\".* FROM \"w \"\"1\"",
        "SELECT * FROM (SELECT id \"Id\", x \"a.b\" FROM ta) \"Q\"",

        // names of the columns
        "SELECT * FROM ta AS q(i, j, k)",
        "SELECT q.* FROM ta AS q(i, j, k)",
        "SELECT * FROM ta q(x, id, y) WHERE id = 5",
        "SELECT DISTINCT * FROM ta q(i, j, k)",
        "SELECT COUNT(*) FROM ta q(i, j, k)",
        "SELECT * FROM ta q(i, j, k) WHERE q.i = 1 OR j = 5",
        "SELECT * FROM ta q(i, j, k) JOIN tb r(l, m, n) ON i = l",
        "SELECT q.*, r.n FROM ta q(i, j, k) JOIN tb r(l, m, n) ON i = l",
        "SELECT * FROM ta q(i, added, k) JOIN tb ON i = tb.id",

        // values
        "VALUES (1, 2)",
        "SELECT * FROM (VALUES (1, 2))",
        "SELECT * FROM (VALUES (1, 2)) t",
        "SELECT * FROM (VALUES (1)) t(a)",
        "SELECT * FROM (VALUES (1, 2), (3, 4)) t(a, b)",
        "SELECT * FROM (SELECT * FROM (VALUES (1, 2)) t(a, b)) u"
        + " JOIN (VALUES (1, 3)) w(c, d) ON a = c",

        // subqueries, also with columns without a name or with the same name
        "SELECT * FROM (SELECT * FROM ta) q",
        "SELECT * FROM (SELECT * FROM ta) q(i, j, k)",
        "SELECT * FROM (SELECT id AS a, x AS b FROM ta)",
        "SELECT * FROM (SELECT id AS a, x AS b FROM ta) q",
        "SELECT * FROM (SELECT id AS a, x AS b FROM ta) q(c, d)",
        "SELECT q.* FROM (SELECT id a, x b FROM ta) q, tb",
        "SELECT * FROM (SELECT id, x + 1 FROM ta)",
        "SELECT * FROM (SELECT id, x + 1 FROM ta) q",
        "SELECT * FROM (SELECT id, x + 1 FROM ta) q(i, j)",
        "SELECT * FROM (SELECT COUNT(*) FROM ta) q(c)",
        "SELECT * FROM (SELECT x, COUNT(*) FROM ta GROUP BY x) q(c, d)",
        "SELECT * FROM (SELECT 1 FROM (VALUES (0))) q",
        "SELECT * FROM (SELECT id, id FROM ta) q",
        "SELECT * FROM (SELECT id, id FROM ta) q(a, b)",
        "SELECT q.*, 1 AS one, q.* FROM (SELECT id, id FROM ta) q",
        "SELECT * FROM (SELECT id, id, x FROM ta) q JOIN tb USING (x)",
        "SELECT q.x FROM (SELECT id, id, x FROM ta) q",
        "SELECT * FROM (SELECT id, id FROM ta), (SELECT x, x FROM ta) q",
        "SELECT * FROM (SELECT id, x + 1 FROM ta), (SELECT x, x FROM ta) q",
        "SELECT * FROM (SELECT id, id FROM ta), ta",
        "SELECT * FROM ta, (SELECT z AS added FROM tb)",
        "SELECT i, x AS y FROM (SELECT id AS i, x FROM ta)",
        "SELECT * FROM (SELECT * FROM (SELECT * FROM ta, tb))",
        "SELECT * FROM ta UNION SELECT id, x, 'z' FROM tb",
        "SELECT * FROM (SELECT * FROM ta q(i, j, k) UNION SELECT * FROM ta) u",
        "SELECT id FROM ta WHERE EXISTS"
        + " (SELECT * FROM tb WHERE tb.id = ta.id)",
        "SELECT id FROM ta WHERE EXISTS"
        + " (SELECT * FROM (VALUES (1)) t(a) WHERE a = ta.id)",
        "SELECT id FROM ta WHERE id IN (SELECT * FROM (VALUES (1)) t(a))",
        "SELECT id FROM ta WHERE (id, x, 1) IN"
        + " (SELECT * FROM (VALUES (1, 1, 1)) t(a, b, c))",
        "SELECT id, (SELECT * FROM (VALUES (5)) t(a)) FROM ta",
        "SELECT ARRAY(SELECT * FROM (VALUES (1), (2)) t(a)) FROM ta",

        // joins
        "SELECT * FROM ta, tb",
        "SELECT * FROM ta CROSS JOIN tb",
        "SELECT * FROM ta JOIN tb USING (id)",
        "SELECT * FROM ta JOIN tb USING (id, x)",
        "SELECT * FROM ta NATURAL JOIN tb",
        "SELECT * FROM ta FULL JOIN tb USING (id)",
        "SELECT * FROM ta a RIGHT JOIN tb b USING (id)",
        "SELECT a.* FROM ta a RIGHT JOIN tb b USING (id)",
        "SELECT b.* FROM ta a RIGHT JOIN tb b USING (id)",
        "SELECT ta.* FROM ta NATURAL LEFT JOIN tb",
        "SELECT * FROM ta a(i, x, k) JOIN tb b(j, x, n) USING (x)",
        "SELECT * FROM (ta JOIN tb ON ta.id = tb.id)",
        "SELECT * FROM (ta a JOIN tb b ON a.id = b.id)",
        "SELECT * FROM (ta a JOIN tb b ON a.id = b.id) q",
        "SELECT q.* FROM ((ta a JOIN tb b ON a.id = b.id)"
        + " LEFT JOIN other.ta o ON o.w = b.id) q",
        "SELECT * FROM ((ta a JOIN tb b ON a.id = b.id) q"
        + " LEFT JOIN other.ta o ON o.w = 1)",
        "SELECT q.z, q.\"lower case\""
        + " FROM (ta a JOIN tb b ON a.id = b.id) q",
        "SELECT * FROM (ta JOIN tb USING (id)) q",
        "SELECT * FROM (ta JOIN tb USING (id))",
        "SELECT * FROM (ta JOIN tb USING (id))"
        + " JOIN other.ta o ON ta.x = o.id",
        "SELECT * FROM ta LEFT JOIN (tb JOIN other.ta o ON tb.id = o.id)"
        + " ON ta.id = tb.id",

        // lateral
        "SELECT * FROM ta, LATERAL (SELECT z FROM tb WHERE tb.id = ta.id)",
        "SELECT * FROM ta, LATERAL (SELECT z FROM tb WHERE tb.id = ta.id) l",
        "SELECT * FROM ta,"
        + " LATERAL (SELECT z FROM tb WHERE tb.id = ta.id) l(c)",
        "SELECT * FROM UNNEST(ARRAY[1, 2])",
        "SELECT * FROM UNNEST(ARRAY[1, 2]) u(v)",
        "SELECT * FROM UNNEST(ARRAY[1, 2], ARRAY[3, 4]) u(v, w)",
        "SELECT * FROM UNNEST(ARRAY[1, 2]) WITH ORDINALITY u(v, w)",
        "SELECT * FROM TABLE(tf(3))",
        "SELECT * FROM TABLE(tf(3)) q(a, b)",

        // named subqueries
        "WITH w AS (SELECT * FROM ta) SELECT * FROM w",
        "WITH w AS (TABLE ta) TABLE w",
        "WITH w(a, b, c) AS (SELECT * FROM ta) SELECT * FROM w",
        "WITH w(a, b, c) AS (SELECT * FROM ta) SELECT * FROM w q(d, e, f)",
        "WITH w(a) AS (VALUES (1), (2)) SELECT * FROM w",
        "WITH w(a) AS (VALUES (1), (2)) SELECT * FROM w x, w y",
        "WITH w AS (SELECT * FROM ta), w2 AS (SELECT * FROM w)"
        + " SELECT * FROM w2 JOIN w ON w2.id = w.id",
        "WITH RECURSIVE r(n) AS (VALUES (1) UNION ALL"
        + " SELECT n + 1 FROM r WHERE n < 4) SELECT * FROM r q(m)"
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("storedstatements").toFile();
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

    private void reopen(String mode) throws SQLException {
        st.execute(mode);
        open();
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

    /** the rows in the order of their text, the first is the column names */
    private List<String> rows(String sql,
                              boolean names) throws SQLException {

        List<String> list = new ArrayList<>();
        String       head = "";

        try (ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData meta = rs.getMetaData();

            for (int i = 1; i <= meta.getColumnCount(); i++) {
                head += meta.getColumnLabel(i) + ' ';
            }

            while (rs.next()) {
                StringBuilder sb = new StringBuilder();

                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    Object o = rs.getObject(i);

                    if (o instanceof Array) {
                        o = Arrays.toString((Object[]) ((Array) o).getArray());
                    }

                    sb.append(o).append(' ');
                }

                list.add(sb.toString());
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        Collections.sort(list);

        if (names) {
            list.add(0, head);
        }

        return list;
    }

    private String rows(String sql) throws SQLException {
        return rows(sql, false).toString();
    }

    private String getState(String sql) {

        try {
            st.execute(sql);

            return "ok";
        } catch (SQLException e) {
            return e.getSQLState() + ' ' + e.getMessage();
        }
    }

    /** the columns of the query for a routine, or only their names */
    private String getColumns(String sql, boolean types) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData meta = rs.getMetaData();

            for (int i = 1; i <= meta.getColumnCount(); i++) {
                String type = meta.getColumnTypeName(i);

                if (type.contains("CHAR")) {
                    type = "VARCHAR(200)";
                }

                sb.append(i == 1 ? "" : ", ").append("c").append(i);

                if (types) {
                    sb.append(' ').append(type);
                }
            }
        }

        return sb.toString();
    }

    /**
     * The view, the function and the trigger of each query.
     */
    private void checkObjects(String when, List<List<String>> results) {

        try {
            execute("DELETE FROM lg", "INSERT INTO fire VALUES (1)");
        } catch (SQLException e) {
            fail(when + ' ' + e.getMessage());
        }

        for (int i = 0; i < queries.length; i++) {
            List<String> result   = results.get(i);
            String       message  = when + ' ' + queries[i];
            List<String> rowsOnly = result.subList(1, result.size());

            try {
                assertEquals(message, result, rows("SELECT * FROM v" + i,
                                                   true));
                assertEquals(message, rowsOnly,
                             rows("SELECT * FROM TABLE(f" + i + "())", false));
                assertEquals(message, "[" + rowsOnly.size() + " ]",
                             rows("SELECT c FROM lg WHERE n = " + i));
            } catch (SQLException e) {
                fail(message + ' ' + e.getMessage());
            }
        }
    }

    /** the text of the views, an asterisk is stored with more spaces */
    private List<String> definitions() throws SQLException {

        List<String> list = new ArrayList<>();

        try (ResultSet rs =
                st.executeQuery("SELECT view_definition FROM"
                                + " information_schema.views WHERE"
                                + " table_schema = 'PUBLIC' ORDER BY"
                                + " table_name")) {
            while (rs.next()) {
                list.add(rs.getString(1).replaceAll(" +", " ")
                           .replaceAll(" ?, ?", ",")
                           .replace("FROM (", "FROM("));
            }
        }

        return list;
    }

    private void assertDefinitions(List<String> expected) throws SQLException {

        List<String> list = definitions();

        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i), list.get(i));
        }
    }

    public void testQueries() throws SQLException {

        execute(tables);
        execute("CREATE TABLE fire(n INT)", "CREATE TABLE lg(n INT, c INT)");

        List<List<String>> results = new ArrayList<>();

        for (int i = 0; i < queries.length; i++) {
            List<String> rows  = rows(queries[i], true);
            String       names = " ";

            try {
                execute("CREATE VIEW v" + i + " AS " + queries[i]);
            } catch (SQLException e) {

                // two columns with the same name
                assertEquals(queries[i], "42504", e.getSQLState());

                names = '(' + getColumns(queries[i], false) + ')';

                execute("CREATE VIEW v" + i + names + " AS " + queries[i]);

                rows.set(0, rows("SELECT * FROM v" + i, true).get(0));
            }

            execute("CREATE FUNCTION f" + i + "() RETURNS TABLE("
                    + getColumns(queries[i], true)
                    + ") READS SQL DATA RETURN TABLE(" + queries[i] + ")",
                    "CREATE TRIGGER tr" + i + " AFTER INSERT ON fire"
                    + " INSERT INTO lg SELECT " + i + ", COUNT(*) FROM ("
                    + queries[i] + ") qq");
            results.add(rows);
        }

        List<String> definitions = definitions();

        assertEquals(queries.length, definitions.size());
        checkObjects("created", results);
        reopen("SHUTDOWN IMMEDIATELY");
        checkObjects("log", results);
        assertDefinitions(definitions);
        reopen("SHUTDOWN SCRIPT");
        checkObjects("script", results);
        assertDefinitions(definitions);

        for (String table : new String[] {
            "ta", "tb", "other.ta", "\"a.\"\"b\""
        }) {
            execute("ALTER TABLE " + table + " ADD COLUMN added INT DEFAULT 3");
        }

        checkObjects("column added", results);
        reopen("SHUTDOWN IMMEDIATELY");
        checkObjects("column added, log", results);
        reopen("SHUTDOWN");
        checkObjects("column added, script", results);

        // columns with the names used in the statements
        execute("ALTER TABLE ta ADD (i INT DEFAULT 4, a INT DEFAULT 5)",
                "ALTER TABLE tb ADD (m INT DEFAULT 6, kk INT)");
        checkObjects("more columns added", results);
        reopen("SHUTDOWN SCRIPT");
        checkObjects("more columns added, script", results);
        execute("ALTER TABLE \"a.\"\"b\" DROP COLUMN added");
        checkObjects("column dropped", results);
    }

    /**
     * Columns can be dropped when the statement does not need them.
     */
    public void testDropColumn() throws SQLException {

        execute("CREATE TABLE t(a INT, b INT, c INT, d INT)",
                "INSERT INTO t VALUES (1, 2, 3, 4)",
                "CREATE VIEW v1 AS SELECT j FROM t q(i, j, k, l)",
                "CREATE FUNCTION f() RETURNS INT READS SQL DATA"
                + " RETURN (SELECT k FROM t q(i, j, k, l))",
                "CREATE TABLE fire(n INT)", "CREATE TABLE lg(n INT)",
                "CREATE TRIGGER tr AFTER INSERT ON fire"
                + " INSERT INTO lg SELECT l FROM t q(i, j, k, l)",
                "ALTER TABLE t ADD (e INT DEFAULT 5, f INT DEFAULT 6)");

        for (String column : new String[]{ "a", "b", "c", "d" }) {
            String state = getState("ALTER TABLE t DROP COLUMN " + column);

            assertTrue(state, state.startsWith("42536"));
        }

        execute("ALTER TABLE t DROP COLUMN e");

        for (int phase = 0; phase < 2; phase++) {
            execute("DELETE FROM lg", "INSERT INTO fire VALUES (1)");
            assertEquals("[2 ]", rows("SELECT * FROM v1"));
            assertEquals("[3 ]", rows("VALUES (f())"));
            assertEquals("[4 ]", rows("SELECT * FROM lg"));
            assertEquals("[1 2 3 4 6 ]", rows("SELECT * FROM t"));
            reopen("SHUTDOWN");
        }

        execute("ALTER TABLE t DROP COLUMN a CASCADE");
        assertEquals("[2 3 4 6 ]", rows("SELECT * FROM t"));
        assertTrue(getState("SELECT * FROM v1").startsWith("42501"));
        assertTrue(getState("VALUES (f())").startsWith("42501"));
        execute("DELETE FROM lg", "INSERT INTO fire VALUES (1)");
        assertEquals("[]", rows("SELECT * FROM lg"));
        reopen("SHUTDOWN");
        assertEquals("[2 3 4 6 ]", rows("SELECT * FROM t"));
    }

    /**
     * A view can be defined without SELECT.
     */
    public void testTableAsView() throws SQLException {

        String[] tableNames = {
            "ta", "other.ta", "ta q(i, j, k)", "ta JOIN tb USING (id)",
            "(ta JOIN tb USING (id))", "ta NATURAL LEFT JOIN tb",
            "(ta JOIN other.ta o ON ta.id = o.w - 76) q",
            "((ta JOIN tb USING (id)) JOIN other.ta o ON ta.x = o.id) q",
            "tb JOIN (SELECT id, id FROM ta) ON tb.x = 5",
            "tb JOIN (VALUES (1, 2)) t(a, b) ON a = tb.id",
            "(ta LEFT JOIN tb USING (id)) JOIN other.ta o ON ta.id = o.w - 76",
            "((ta JOIN tb USING (id)) LEFT JOIN other.ta o ON tb.id = o.id)"
        };
        String[] results = new String[tableNames.length];

        execute(tables);

        for (int i = 0; i < tableNames.length; i++) {
            String sql = "SELECT * FROM " + tableNames[i];

            execute("CREATE VIEW v" + i + '(' + getColumns(sql, false)
                    + ") AS " + tableNames[i]);

            results[i] = rows(sql);
        }

        for (int phase = 0; phase < 5; phase++) {
            switch (phase) {

                case 1 :
                    reopen("SHUTDOWN IMMEDIATELY");
                    break;

                case 2 :
                    reopen("SHUTDOWN SCRIPT");
                    break;

                case 3 :
                    execute("ALTER TABLE ta ADD COLUMN added INT DEFAULT 3");
                    execute("ALTER TABLE other.ta ADD COLUMN z INT DEFAULT 4");
                    break;

                case 4 :
                    reopen("SHUTDOWN");
                    break;
            }

            for (int i = 0; i < tableNames.length; i++) {
                assertEquals(phase + tableNames[i], results[i],
                             rows("SELECT * FROM v" + i));
            }
        }

        // a view on a table only can be updated
        execute("UPDATE v0 SET c2 = 50 WHERE c1 = 1",
                "INSERT INTO v0 VALUES (4, 60, 'n')",
                "UPDATE v2 SET c2 = 70 WHERE c1 = 2");
        assertEquals("[1 50 3 , 2 70 3 , 4 60 3 ]",
                     rows("SELECT id, x, added FROM ta"));
    }

    /**
     * The number of the names must be right in a new statement.
     */
    public void testWrongNumberOfNames() throws SQLException {

        execute(tables);

        for (String sql : new String[] {
            "SELECT * FROM ta q(i)", "SELECT i FROM ta q(i, j)",
            "SELECT i FROM ta q(i, j, k, l)",
            "SELECT i FROM (SELECT * FROM ta) q(i, j)",
            "WITH w(i, j) AS (SELECT * FROM ta) SELECT i FROM w"
        }) {
            assertTrue(sql, getState(sql).startsWith("42593"));
            assertTrue(sql, getState("CREATE VIEW v AS " + sql).startsWith(
                "42593"));
            assertTrue(sql, !getState("CREATE FUNCTION f() RETURNS INT"
                                      + " READS SQL DATA RETURN ("
                                      + "SELECT COUNT(*)"
                                      + " FROM (" + sql + "))").equals("ok"));
        }

        // the names of the columns that were added cannot be used
        execute("CREATE VIEW v AS SELECT i, j FROM ta q(i, j, k)",
                "ALTER TABLE ta ADD COLUMN l INT DEFAULT 1");
        assertTrue(getState("SELECT i FROM ta q(i, j, k)").startsWith("42593"));
        assertTrue(getState("SELECT i FROM ta q(i, j, k) WHERE l = 1")
            .startsWith("42593"));
        assertEquals("[1 1 1 , 2 5 1 ]",
                     rows("SELECT i, j, l FROM ta q(i, j, k, l)"));
        assertEquals("[1 1 , 2 5 ]", rows("SELECT * FROM v"));
    }

    /**
     * The error of the query must be reported, not that of a table name.
     */
    public void testErrorsOfViews() throws SQLException {

        execute(tables);

        assertTrue(getState("CREATE VIEW v AS SELECT * FROM nothing")
            .startsWith("42501"));
        assertTrue(getState("CREATE VIEW v AS SELECT id FROM ta WHERE")
            .startsWith("42590"));
        assertTrue(getState("CREATE VIEW v AS SELECT id id2 id3 FROM ta")
            .contains("ID3"));
        assertTrue(getState("CREATE VIEW v AS (SELECT id id2 id3 FROM ta)")
            .contains("ID3"));
        assertTrue(getState("CREATE VIEW v AS nothing").startsWith("42501"));
        assertTrue(getState("CREATE VIEW v AS ta JOIN").startsWith("42590"));
        assertEquals("[]", rows("SELECT TABLE_NAME FROM"
                                + " INFORMATION_SCHEMA.VIEWS WHERE"
                                + " TABLE_SCHEMA = 'PUBLIC'"));
    }

    /**
     * INSERT without the names of the columns.
     */
    public void testInsert() throws SQLException {

        String name = "\"a.\"\"b\"";

        execute(tables);
        execute("CREATE TABLE fire(n INT)",
                "CREATE VIEW vb AS SELECT * FROM tb",
                "CREATE TRIGGER t1 AFTER INSERT ON fire REFERENCING NEW AS n"
                + " FOR EACH ROW WHEN (n.n = 1) INSERT INTO " + name
                + " VALUES (n.n, 20, 30)",
                "CREATE TRIGGER t2 AFTER INSERT ON fire REFERENCING NEW AS n"
                + " FOR EACH ROW WHEN (n.n = 2) INSERT INTO " + name
                + " SELECT * FROM tb",
                "CREATE TRIGGER t3 AFTER INSERT ON fire REFERENCING NEW AS n"
                + " FOR EACH ROW WHEN (n.n = 3) MERGE INTO " + name
                + " USING (VALUES (1, 2, 3), (44, 45, 46)) s(a, b, c)"
                + " ON \"x \"\"y\" = a WHEN MATCHED THEN UPDATE SET \"*\" = 99"
                + " WHEN NOT MATCHED THEN INSERT VALUES (a, b, c)",
                "CREATE TRIGGER t4 AFTER INSERT ON fire REFERENCING NEW AS n"
                + " FOR EACH ROW WHEN (n.n = 4) MERGE INTO vb"
                + " USING (VALUES (1, 2, 3), (44, 45, 46)) s(a, b, c)"
                + " ON id = a WHEN NOT MATCHED THEN INSERT VALUES a, b, c",
                "CREATE PROCEDURE p5() MODIFIES SQL DATA BEGIN ATOMIC"
                + " MERGE INTO tb USING (VALUES (1, 2, 3), (54, 55, 56))"
                + " s(a, b, c) ON id = a WHEN NOT MATCHED THEN"
                + " INSERT (id, z) VALUES (a, b);"
                + " INSERT INTO vb VALUES (64, 65, 66);"
                + " INSERT INTO vb TABLE vb EXCEPT SELECT * FROM tb; END");

        for (int phase = 0; phase < 4; phase++) {
            switch (phase) {

                case 1 :
                    reopen("SHUTDOWN SCRIPT");
                    break;

                case 2 :
                    execute("ALTER TABLE " + name
                            + " ADD COLUMN added INT DEFAULT 0",
                            "ALTER TABLE tb ADD COLUMN added INT DEFAULT 0");
                    break;

                case 3 :
                    reopen("SHUTDOWN");
                    break;
            }

            connection.setAutoCommit(false);
            execute("DELETE FROM " + name, "INSERT INTO fire VALUES (1)");
            assertEquals("[1 20 30 ]",
                         rows("SELECT \"x \"\"y\", \"select\", \"*\" FROM "
                              + name));
            execute("INSERT INTO fire VALUES (3)");
            assertEquals("[1 20 99 , 44 45 46 ]",
                         rows("SELECT \"x \"\"y\", \"select\", \"*\" FROM "
                              + name));
            execute("DELETE FROM " + name, "INSERT INTO fire VALUES (2)");
            assertEquals("[1 1 7 , 3 5 9 ]",
                         rows("SELECT \"x \"\"y\", \"select\", \"*\" FROM "
                              + name));
            execute("INSERT INTO fire VALUES (4)", "CALL p5()");
            assertEquals("[1 1 7 , 3 5 9 , 44 45 46 , 54 null 55 , 64 65 66 ]",
                         rows("SELECT id, x, z FROM tb"));
            connection.rollback();
            connection.setAutoCommit(true);
        }
    }
}
