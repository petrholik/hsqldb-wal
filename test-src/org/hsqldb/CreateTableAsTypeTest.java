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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The columns of CREATE TABLE ... AS have the types that are stored, so the
 * table is the same after the database is opened again.
 */
@ForSubject(TableUtil.class)
public class CreateTableAsTypeTest extends TestCase {

    // each value is used on its own, in an array and as a union
    private static final String[] VALUES = {
        "''", "'abc'", "' '", "TRIM('')", "UPPER('')", "SUBSTRING('' FROM 1)",
        "REPLACE('a', 'a', '')", "'' || ''", "'' || v", "MAX(v)", "MAX('')",
        "CAST('' AS CHAR(3))", "CAST('' AS VARCHAR(3))", "CAST('' AS CLOB)",
        "NULL", "X''", "X'0102'", "X'' || X''", "CAST(X'' AS VARBINARY(3))",
        "CAST(X'' AS BLOB)", "UNHEX('')", "B''", "B'101'", "B'' || B''",
        "CAST(B'' AS BIT VARYING(3))", "1", "1.50", "0.00", "1.5E0",
        "CAST(1 AS SMALLINT)", "CAST(1 AS NUMERIC(5, 2))", "MAX(i) + 1",
        "SUM(i) / 3.0", "AVG(i)", "COUNT(*)", "TRUE", "MAX(i) = 1",
        "DATE '2020-01-01'", "TIME '10:20:30'", "TIME '10:20:30.123'",
        "TIME '10:20:30+1:00'", "TIMESTAMP '2020-01-01 10:20:30'",
        "TIMESTAMP '2020-01-01 10:20:30.123456789'",
        "TIMESTAMP '2020-01-01 10:20:30+1:00'", "INTERVAL '3' DAY",
        "INTERVAL '100' HOUR", "INTERVAL '1:20:30.5' HOUR TO SECOND",
        "INTERVAL '1-2' YEAR TO MONTH", "CURRENT_USER", "ARRAY[]",
        "ARRAY[NULL]", "ARRAY['']", "ARRAY['', '']", "ARRAY[X'']",
        "ARRAY[1, 2.5]", "ARRAY['a', 'abc']", "CAST(ARRAY[] AS INT ARRAY)",
        "CAST(ARRAY[1] AS BIGINT ARRAY[5])", "ARRAY_AGG(v)", "ARRAY_AGG('')",
        "CAST('01234567-89ab-cdef-0123-456789abcdef' AS UUID)",
        "COALESCE(NULL, '')", "CASE WHEN MAX(i) = 1 THEN '' ELSE NULL END",
        "ARRAY[ARRAY[1, 2], ARRAY[], NULL]", "ARRAY[ARRAY[]]",
        "ARRAY[ARRAY['']]", "ARRAY[ARRAY[ARRAY[1.5]]]",
        "COALESCE(ARRAY[], ARRAY[1])", "COALESCE(CAST(NULL AS INT ARRAY),"
        + " ARRAY[])"
    };

    //
    private File       dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("hsqldb-create-as").toFile();

        connect();
        s.execute("CREATE TABLE d(i INT, v VARCHAR(5))");
        s.execute("INSERT INTO d VALUES (1, 'a')");
    }

    protected void tearDown() throws Exception {

        s.execute("SHUTDOWN");

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void connect() throws SQLException {

        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir.getPath()
                                        + "/db", "SA", "");
        s = c.createStatement();
    }

    private void reopen() throws SQLException {
        s.execute("SHUTDOWN");
        connect();
    }

    private String get(String sql) {

        try (ResultSet rs = s.executeQuery(sql)) {
            StringBuilder sb = new StringBuilder();

            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append(' ');
                }

                sb.append('\n');
            }

            return sb.toString();
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private void refused(String state, String sql) {

        try {
            s.execute(sql);
        } catch (SQLException e) {
            assertEquals(sql, state, e.getSQLState());

            return;
        }

        fail(sql);
    }

    /** the types as they are reported and as they are used in the script */
    private String getTypes() throws SQLException {

        StringBuilder sb = new StringBuilder(get("SELECT TABLE_NAME,"
            + " COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH,"
            + " NUMERIC_PRECISION, NUMERIC_SCALE, DATETIME_PRECISION,"
            + " INTERVAL_TYPE, INTERVAL_PRECISION, MAXIMUM_CARDINALITY,"
            + " COLLATION_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE"
            + " TABLE_SCHEMA = 'PUBLIC' ORDER BY TABLE_NAME,"
            + " ORDINAL_POSITION"));

        try (ResultSet rs = c.getMetaData().getColumns(null, "PUBLIC", "%",
                "%")) {
            while (rs.next()) {
                sb.append(rs.getString("TABLE_NAME")).append(' ')
                  .append(rs.getString("TYPE_NAME")).append(' ')
                  .append(rs.getString("COLUMN_SIZE")).append('\n');
            }
        }

        try (ResultSet rs = s.executeQuery("SCRIPT")) {
            while (rs.next()) {
                if (rs.getString(1).contains(" TABLE ")) {
                    sb.append(rs.getString(1)).append('\n');
                }
            }
        }

        return sb.toString();
    }

    public void testReopened() throws SQLException {

        int count = 0;

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            for (String value : VALUES) {
                String  from  = " AS a FROM d";
                boolean isLob = value.contains("LOB");

                count++;

                s.execute("CREATE " + type + " TABLE t" + count + " AS (SELECT "
                          + value + from + ") WITH DATA");
                s.execute("CREATE " + type + " TABLE n" + count + "(b) AS"
                          + " (SELECT " + value + from + ") WITH NO DATA");

                if (isLob) {
                    continue;
                }

                s.execute("CREATE " + type + " TABLE u" + count + " AS (SELECT "
                          + value + from + " UNION ALL SELECT " + value + from
                          + ") WITH DATA");

                if (!value.contains("ARRAY") && !value.contains("(v)")
                        && !value.contains("(i)")) {
                    s.execute("CREATE " + type + " TABLE a" + count
                              + " AS (SELECT ARRAY[" + value + "]" + from
                              + ") WITH DATA");
                }

                if (type.equals("MEMORY")) {
                    s.execute("CREATE VIEW v" + count + " AS SELECT " + value
                              + from);
                    s.execute("CREATE TABLE l" + count + "(LIKE v" + count
                              + ")");
                    s.execute("CREATE TABLE w" + count + " AS (SELECT * FROM v"
                              + count + ") WITH DATA");
                    s.execute("INSERT INTO l" + count + " SELECT * FROM v"
                              + count);
                }
            }
        }

        // no column without a length or without a type
        assertEquals("", get("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.COLUMNS"
                             + " WHERE TABLE_SCHEMA = 'PUBLIC' AND"
                             + " CHARACTER_MAXIMUM_LENGTH = 0 AND TABLE_NAME"
                             + " NOT LIKE 'V%'"));

        String         types = getTypes();
        String[]       rows  = new String[count * 6];
        final String[] names = { "t", "n", "u", "a", "l", "w" };

        for (int i = 0; i < rows.length; i++) {
            rows[i] = get("SELECT * FROM " + names[i % 6] + (i / 6 + 1));
        }

        for (int j = 0; j < 2; j++) {
            reopen();
            assertEquals(types, getTypes());

            for (int i = 0; i < rows.length; i++) {
                String name = names[i % 6] + (i / 6 + 1);

                assertEquals(name + VALUES[i / 6 % VALUES.length], rows[i],
                             get("SELECT * FROM " + name));
            }
        }
    }

    /** the same values are accepted before and after */
    public void testLength() throws SQLException {

        s.execute("CREATE TABLE t AS (SELECT '' AS a, X'' AS b, B'' AS c,"
                  + " 'x' AS e, X'01' AS f, ARRAY[''] AS g, ARRAY[] AS h"
                  + " FROM d) WITH DATA");

        for (int i = 0; i < 2; i++) {
            s.execute("INSERT INTO t(a, b, c, e, f, g, h) VALUES ('abcdef',"
                      + " X'010203', B'10101', 'y', X'02', ARRAY['abc', 'd'],"
                      + " ARRAY['xy', 'yz'])");
            s.execute("INSERT INTO t(h) VALUES (ARRAY[1, 2])");
            s.execute("INSERT INTO t(a) VALUES (REPEAT('x', 32768))");
            refused("22001", "INSERT INTO t(a) VALUES (REPEAT('x', 32769))");
            refused("22001", "INSERT INTO t(e) VALUES ('xy')");
            refused("22001", "INSERT INTO t(f) VALUES (X'0102')");
            assertEquals("ARRAY[] \nARRAY['xy','yz'] \nARRAY['1','2'] \n",
                         get("SELECT h FROM t WHERE h IS NOT NULL OFFSET "
                             + i * 3 + " ROWS"));
            assertEquals("abcdef 010203 10101 ", get("SELECT a, b, c FROM t"
                + " WHERE e = 'y' LIMIT 1").trim() + ' ');
            s.execute("DELETE FROM t WHERE LENGTH(a) > 100");
            reopen();

            if (i == 0) {
                s.execute("INSERT INTO t(h) VALUES (ARRAY[])");
            }
        }
    }

    /** the parts of a long text have its length */
    public void testRegexpArray() throws SQLException {

        s.execute("CREATE TABLE t(s VARCHAR(10), l VARCHAR(100000), c CLOB)");
        s.execute("INSERT INTO t VALUES ('a,b', REPEAT('ab', 50000),"
                  + " REPEAT('abc', 20000))");
        s.execute("CREATE TABLE r AS (SELECT REGEXP_SUBSTRING_ARRAY(s,"
                  + " '[^,]+') AS s, REGEXP_SUBSTRING_ARRAY(l, '.+') AS l,"
                  + " REGEXP_SUBSTRING_ARRAY(c, '.+') AS c,"
                  + " REGEXP_SUBSTRING_ARRAY('', '.+') AS e FROM t) WITH DATA");

        for (int i = 0; i < 2; i++) {
            assertEquals("ARRAY['a','b'] 100000 60000 ARRAY[] \n",
                         get("SELECT s, CHAR_LENGTH(l[1]), CHAR_LENGTH(c[1]), e"
                             + " FROM r"));
            assertEquals("VARCHAR(32768) ARRAY \nVARCHAR(100000) ARRAY \n",
                         get("SELECT DTD_IDENTIFIER FROM INFORMATION_SCHEMA."
                             + "COLUMNS WHERE TABLE_NAME = 'R' AND COLUMN_NAME"
                             + " IN ('S', 'L') ORDER BY ORDINAL_POSITION"));
            reopen();
        }
    }

    /** ARRAY can follow each type, except LOBs, domains and distinct types */
    public void testElementTypes() throws SQLException {

        String[] types = {
            "CHAR(2)", "VARCHAR(5)", "VARCHAR(5) COLLATE SQL_TEXT_UCC",
            "VARCHAR_IGNORECASE(5)", "BINARY(2)", "VARBINARY(5)", "BIT(3)",
            "BIT VARYING(5)", "UUID", "BOOLEAN", "TINYINT", "SMALLINT",
            "INTEGER", "BIGINT", "NUMERIC(5, 2)", "DECIMAL(5)", "DOUBLE",
            "DATE", "TIME", "TIME(3)", "TIME WITH TIME ZONE",
            "TIME(3) WITH TIME ZONE", "TIMESTAMP", "TIMESTAMP(0)",
            "TIMESTAMP(3) WITH TIME ZONE", "INTERVAL YEAR",
            "INTERVAL MONTH(4)", "INTERVAL YEAR TO MONTH", "INTERVAL DAY",
            "INTERVAL DAY(3) TO HOUR", "INTERVAL HOUR TO MINUTE",
            "INTERVAL SECOND", "INTERVAL SECOND(4, 3)",
            "INTERVAL MINUTE(3) TO SECOND(0)", "OTHER"
        };

        for (int i = 0; i < types.length; i++) {
            String type = types[i];

            s.execute("CREATE TABLE t" + i + "(a " + type + " ARRAY, b " + type
                      + " ARRAY[3], c " + type + " ARRAY ARRAY, d " + type
                      + " ARRAY[1] ARRAY[2], e " + type + ")");

            // a parameter has no collation
            type = type.replaceAll(" COLLATE.*", "");

            s.execute("CREATE FUNCTION f" + i + "(x " + type + " ARRAY)"
                      + " RETURNS " + type + " ARRAY ARRAY RETURN ARRAY[x]");
            s.execute("CREATE TABLE u" + i + " AS (SELECT a, b, c, d, e,"
                      + " ARRAY[e] AS f, ARRAY[ARRAY[e]] AS g, f" + i
                      + "(a) AS h FROM t" + i + ") WITH DATA");
            s.execute("CREATE TABLE w" + i + " AS (SELECT CAST(NULL AS " + type
                      + " ARRAY) AS a FROM d) WITH DATA");
            s.execute("INSERT INTO t" + i + " VALUES (ARRAY[NULL], ARRAY[],"
                      + " ARRAY[ARRAY[NULL], NULL], ARRAY[], NULL)");
            refused("2202F", "INSERT INTO t" + i + "(b) VALUES (ARRAY[NULL,"
                    + " NULL, NULL, NULL])");
            refused("2202F", "INSERT INTO t" + i + "(d) VALUES (ARRAY[ARRAY["
                    + "NULL, NULL]])");
        }

        String stored  = getTypes();
        String unknown = "UNKNOWN";    // a BOOLEAN that is null

        for (int j = 0; j < 2; j++) {
            reopen();
            assertEquals(stored, getTypes());

            for (int i = 0; i < types.length; i++) {
                assertEquals(types[i], "ARRAY[NULL] ARRAY[] ARRAY[ARRAY[NULL],"
                             + "NULL] ARRAY[] null \n",
                             get("SELECT * FROM t" + i).replace(unknown,
                                 "NULL"));
                assertEquals(types[i], "ARRAY[ARRAY[NULL]] \n",
                             get("SELECT f" + i + "(a) FROM t" + i).replace(
                                 unknown, "NULL"));
            }
        }

        s.execute("INSERT INTO t28(a, b) VALUES (ARRAY[INTERVAL '5' DAY,"
                  + " INTERVAL '-7' DAY], ARRAY[INTERVAL '99' DAY])");
        refused("22015", "INSERT INTO t28(a) VALUES (ARRAY[INTERVAL '100'"
                + " DAY(3)])");
        assertEquals("-7 \n", get("SELECT a[2] FROM t28 WHERE a[1] = INTERVAL"
                                  + " '5' DAY"));

        // the elements get the base type
        s.execute("CREATE DOMAIN dom AS VARCHAR(5) CHECK (VALUE <> 'x')");
        s.execute("CREATE TYPE typ AS INTEGER");
        refused("42581", "CREATE TABLE z(a dom ARRAY)");
        refused("42581", "CREATE TABLE z(a typ ARRAY)");
        s.execute("CREATE TABLE z AS (SELECT CAST('a' AS dom) AS a, CAST(1 AS"
                  + " typ) AS b, ARRAY[CAST('a' AS dom)] AS c, ARRAY[ARRAY["
                  + "CAST(1 AS typ)]] AS e FROM d) WITH DATA");

        stored = getTypes();

        assertTrue(stored, stored.contains("(A PUBLIC.DOM,B PUBLIC.TYP,"
                                           + "C VARCHAR(5) ARRAY,"
                                           + "E INTEGER ARRAY ARRAY)"));
        reopen();
        assertEquals(stored, getTypes());
        assertEquals("a 1 ARRAY['a'] ARRAY[ARRAY[1]] \n", get("TABLE z"));
    }

    public void testArraysOfArrays() throws SQLException {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            s.execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, a INT"
                      + " ARRAY ARRAY, b VARCHAR(2) ARRAY[2] ARRAY[3])");
            s.execute("INSERT INTO t VALUES (1, ARRAY[ARRAY[1, 2], ARRAY[],"
                      + " NULL], ARRAY[ARRAY['a', 'b'], ARRAY['c']])");
            s.execute("INSERT INTO t(id, a) VALUES (2, ARRAY[ARRAY['5']])");

            for (int i = 0; i < 2; i++) {
                assertEquals("1 ARRAY[ARRAY[1,2],ARRAY[],NULL] ARRAY[ARRAY['a',"
                             + "'b'],ARRAY['c']] \n2 ARRAY[ARRAY[5]] null \n",
                             get("SELECT * FROM t ORDER BY id"));
                assertEquals("1 2 c \n", get("SELECT id, a[1][2], b[2][1] FROM"
                    + " t WHERE a[1] = ARRAY[1, 2]"));
                assertEquals("2 \n1 \n", get("SELECT id FROM t ORDER BY a"
                    + " DESC"));
                assertEquals("1 \n", get("SELECT id FROM t WHERE a = ARRAY["
                    + "ARRAY[1, 2], ARRAY[], NULL]"));
                assertEquals("ARRAY[1,2] \nARRAY[] \nnull \n", get("SELECT x"
                    + " FROM t, UNNEST(a) AS u(x) WHERE id = 1"));
                assertEquals("ARRAY[ARRAY['5'],ARRAY['6']] \n",
                             get("SELECT CAST(a || ARRAY[ARRAY[6]] AS"
                                 + " VARCHAR(5) ARRAY ARRAY) FROM t WHERE id"
                                 + " = 2"));

                // each array has its own limit, as well as its elements
                refused("2202F", "UPDATE t SET b = ARRAY[ARRAY['a', 'b',"
                        + " 'c']]");
                refused("2202F", "UPDATE t SET b = ARRAY[ARRAY['a'], ARRAY["
                        + "'b'], ARRAY['c'], ARRAY['d']]");
                refused("22001", "UPDATE t SET b = ARRAY[ARRAY['abc']]");
                refused("42562", "UPDATE t SET a = ARRAY[1]");
                reopen();
            }

            s.execute("DROP TABLE t");
        }

        s.execute("CREATE FUNCTION f(x INT ARRAY ARRAY) RETURNS INT ARRAY"
                  + " RETURN x[2]");
        reopen();
        assertEquals("ARRAY[2,3] \n",
                     get("CALL f(ARRAY[ARRAY[1], ARRAY[2, 3]])"));
    }

    /** an array of LOBs can be a value, but not a column */
    public void testArraysOfLobs() throws SQLException {

        for (String type : new String[]{ "CLOB", "BLOB" }) {
            for (String value : new String[]{
                "ARRAY[CAST(NULL AS " + type + ")]",
                "ARRAY[ARRAY[CAST(NULL AS " + type + ")]]"
            }) {
                refused("42534", "CREATE TABLE t AS (SELECT " + value
                        + " AS a FROM d) WITH DATA");
                refused("42534", "CREATE TABLE t AS (SELECT " + value
                        + " AS a FROM d) WITH NO DATA");
                s.execute("CREATE VIEW v AS SELECT " + value + " AS a FROM d");
                refused("42534", "CREATE TABLE t(LIKE v)");
                s.execute("DROP VIEW v");
            }

            refused("42581", "CREATE TABLE t(a " + type + " ARRAY)");
            refused("42581", "CREATE TABLE t(a " + type + " ARRAY ARRAY)");
        }

        s.execute("CREATE TABLE t AS (SELECT CAST(ARRAY[CAST('abc' AS CLOB)]"
                  + " AS VARCHAR(5) ARRAY) AS a FROM d) WITH DATA");
        reopen();
        assertEquals("ARRAY['abc'] \n", get("SELECT * FROM t"));
    }

    /** the type of a UNION is known, as that of a single query */
    public void testUnionOfNulls() throws SQLException {

        String[] queries = {
            "SELECT NULL AS a FROM d", "SELECT NULL AS a FROM d UNION SELECT"
            + " NULL FROM d", "SELECT NULL AS a FROM d UNION ALL SELECT NULL"
            + " FROM d UNION ALL SELECT NULL FROM d", "SELECT NULL AS a FROM d"
            + " INTERSECT SELECT NULL FROM d", "(SELECT NULL AS a FROM d UNION"
            + " SELECT NULL FROM d) UNION (SELECT NULL FROM d EXCEPT SELECT"
            + " NULL FROM d WHERE i = 2)", "SELECT NULL AS a, i FROM d UNION"
            + " SELECT NULL AS a, 2 FROM d ORDER BY i", "SELECT NULL AS a, 1 AS"
            + " b FROM d UNION CORRESPONDING SELECT 2 AS b, NULL AS a FROM d",
            "VALUES (NULL), (NULL)"
        };

        for (int i = 0; i < queries.length; i++) {
            s.execute("CREATE VIEW v" + i + " AS " + queries[i]);
            s.execute("CREATE TABLE t" + i + " AS (" + queries[i]
                      + ") WITH DATA");
            s.execute("CREATE TABLE l" + i + "(LIKE v" + i + ")");
            s.execute("CREATE FUNCTION f" + i + "() RETURNS INT READS SQL DATA"
                      + " RETURN (SELECT COUNT(*) FROM (" + queries[i]
                      + ") AS q)");
        }

        for (int j = 0; j < 2; j++) {
            for (int i = 0; i < queries.length; i++) {
                String rows = get(queries[i]);

                assertTrue(queries[i], rows.contains("null"));
                assertEquals(queries[i], rows, get("SELECT * FROM v" + i));
                assertEquals(queries[i], rows, get("SELECT * FROM t" + i));
                assertEquals(queries[i], rows.split("\n").length + " \n",
                             get("CALL f" + i + "()"));
            }

            reopen();
        }

        s.execute("INSERT INTO t1 VALUES ('abc')");
        assertEquals("null \nabc \n", get("SELECT * FROM t1 ORDER BY 1"));
        refused("42502", "SET DATABASE SQL TYPES TRUE");

        for (int i = 0; i < queries.length; i++) {
            s.execute("DROP FUNCTION f" + i);
            s.execute("DROP VIEW v" + i);
        }

        s.execute("SET DATABASE SQL TYPES TRUE");
        assertEquals("42567", get(queries[0]));
        assertEquals("42567", get(queries[1]));
    }

    public void testTemporary() throws SQLException {

        s.execute("CREATE GLOBAL TEMPORARY TABLE t AS (SELECT '' AS a, ARRAY[]"
                  + " AS b FROM d) WITH DATA ON COMMIT PRESERVE ROWS");
        s.execute("DECLARE LOCAL TEMPORARY TABLE l AS (SELECT '' AS a, ARRAY[]"
                  + " AS b FROM d) WITH DATA ON COMMIT PRESERVE ROWS");

        for (String name : new String[]{ "t", "session.l" }) {
            s.execute("INSERT INTO " + name + " VALUES ('abc', ARRAY['x'])");
            assertEquals(" ARRAY[] \nabc ARRAY['x'] \n",
                         get("SELECT * FROM " + name + " ORDER BY a"));
        }

        reopen();
        s.execute("INSERT INTO t VALUES ('abc', ARRAY['x'])");
        assertEquals("abc ARRAY['x'] \n", get("SELECT * FROM t"));
    }

    /** a value must have a type with this setting */
    public void testEnforceTypes() throws SQLException {

        s.execute("SET DATABASE SQL TYPES TRUE");

        for (String array : new String[]{ "ARRAY[]", "ARRAY[NULL]" }) {
            refused("42567", "CREATE TABLE t AS (SELECT " + array
                    + " AS a FROM d) WITH DATA");
        }

        s.execute("CREATE TABLE t AS (SELECT CAST(ARRAY[] AS INT ARRAY) AS a,"
                  + " '' AS b FROM d) WITH DATA");
        s.execute("INSERT INTO t VALUES (ARRAY[1], 'abc')");
        reopen();
        assertEquals("ARRAY[]  \nARRAY[1] abc \n", get("TABLE t"));
    }

    /** such a table had the type NULL ARRAY, which could not be read */
    public void testOlderVersion() throws Exception {

        s.execute("CREATE TABLE t(a VARCHAR(32768) ARRAY, i INT)");
        s.execute("INSERT INTO t VALUES (ARRAY[NULL], 5)");
        s.execute("CREATE TABLE t2(a VARCHAR(32768) ARRAY[7], i INT)");
        s.execute("INSERT INTO t2 VALUES (ARRAY[], 6)");

        // an array of LOBs
        s.execute("CREATE TABLE c(c CLOB)");
        s.execute("INSERT INTO c VALUES ('a text')");
        s.execute("CREATE TABLE t3(a BIGINT ARRAY)");
        s.execute("INSERT INTO t3 VALUES (ARRAY[1])");
        s.execute("SHUTDOWN");

        File   script = new File(dir, "db.script");
        String text   = new String(Files.readAllBytes(script.toPath()),
                                   "ISO-8859-1");
        String old    = text.replace("VARCHAR(32768) ARRAY", "NULL ARRAY")
                             .replace("BIGINT ARRAY", "CLOB(1G) ARRAY");

        assertFalse(text, text.equals(old));
        Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

        for (int i = 0; i < 2; i++) {
            connect();
            assertEquals("ARRAY[NULL] 5 \n", get("SELECT * FROM t"));
            assertEquals("ARRAY[] 6 \n", get("SELECT * FROM t2"));
            assertEquals("a text \n", get("SELECT a[1] FROM t3"));
            s.execute("INSERT INTO t VALUES (ARRAY['abc'], 7)");
            assertEquals("ARRAY['abc'] \n", get("SELECT a FROM t WHERE i = 7"));
            s.execute("DELETE FROM t WHERE i = 7");
            refused("2202F", "INSERT INTO t2 VALUES (ARRAY['1', '2', '3', '4',"
                    + " '5', '6', '7', '8'], 7)");

            if (i == 0) {
                s.execute("SHUTDOWN");
            }
        }

        // only in the files of a database
        refused("42509", "CREATE TABLE t4(a NULL ARRAY)");
        refused("42509", "CREATE TABLE t4(a NULL)");
    }
}
