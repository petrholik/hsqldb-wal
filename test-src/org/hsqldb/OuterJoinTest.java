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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The results of joins compared with those of a simple evaluation in Java,
 * which goes through all combinations of the rows.
 */
@ForSubject(RangeVariable.class)
public class OuterJoinTest extends TestCase {

    private static final String[]      COLUMNS   = { "id", "x", "y" };
    private static final String[]      OPERATORS = {
        "=", "=", "=", "<", "<=", ">", ">=", "<>"
    };
    private static final AtomicInteger databases = new AtomicInteger();

    private Connection c;
    private Statement  st;
    private String     url;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        url = "jdbc:hsqldb:mem:outerjoin" + databases.incrementAndGet();
        c   = DriverManager.getConnection(url, "SA", "");
        st  = c.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        c.close();
        super.tearDown();
    }

    /** tables with indexes, which the conditions can use */
    public void testTables() throws Exception {
        testRandom(1, 3000, "#");
    }

    /** each part of an OR in WHERE can use an index */
    public void testOrInWhere() throws Exception {

        st.execute("CREATE TABLE a(id INT PRIMARY KEY, x INT)");
        st.execute("CREATE TABLE b(id INT PRIMARY KEY, x INT)");
        st.execute("INSERT INTO a VALUES (1, 1), (2, 2), (3, 3)");
        st.execute("INSERT INTO b VALUES (1, 1), (2, 2), (4, 4), (5, 5),"
                   + " (6, 6)");

        for (String type : new String[]{ "RIGHT", "FULL" }) {
            String join = "SELECT a.id, b.id FROM a " + type
                          + " JOIN b ON a.x = b.x ";

            check("[[1, 1], [null, 5]]", join + "WHERE b.id = 1 OR b.id = 5");
            check("[[null, 5], [null, 6]]",
                  join + "WHERE b.id = 5 OR b.id = 6");
            check("[[null, 5], [null, 6]]",
                  join + "WHERE b.id = 5 OR b.id = 6 OR b.id = 7");
            check("[[null, 5], [null, 6]]",
                  join + "WHERE b.id >= 5 OR b.id = 6 OR b.id > 4");
            check("[[1, 1], [null, 5], [null, 6]]",
                  join + "WHERE b.id = 1 OR b.id > 4 AND b.x < 7");
            check("[[null, 6]]",
                  join + "WHERE (b.id = 5 OR b.id = 6) AND b.x = 6");
            check("[[1, 1], [2, 2], [null, 4]]",
                  join + "OR a.id = b.id WHERE b.id < 5");
            check("[[1, 1], [null, 5]]",
                  join + "OR a.id = b.id WHERE b.id = 1 OR b.id = 5");
        }

        check("[[1, 1, null], [null, 5, null], [null, null, 4],"
              + " [null, null, 5]]",
              "SELECT a.id, b.id, c.id FROM a RIGHT JOIN b ON a.x = b.x"
              + " FULL JOIN b c ON FALSE WHERE b.id = 1 OR b.id = 5"
              + " OR c.id = 4 OR c.id = 5");
        check("[[null, 5, 5], [null, 6, 6]]",
              "SELECT a.id, b.id, c.id FROM a RIGHT JOIN b ON a.x = b.x"
              + " LEFT JOIN b c ON b.id = c.id WHERE b.id = 5 OR b.id = 6");
    }

    public void testDerivedTables() throws Exception {
        testRandom(2, 1500, "(SELECT * FROM #)");
        testRandom(3, 1000, "(SELECT id, x, y FROM # WHERE id > 0 LIMIT 10)");
        testRandom(4, 1000,
                   "(SELECT id, MAX(x) x, MIN(y) y FROM # GROUP BY id)");
    }

    /** the tables of the join depend on the row of the outer query */
    public void testCorrelatedTables() throws Exception {

        st.execute("CREATE TABLE doc(id INT PRIMARY KEY, prev INT)");
        st.execute("CREATE TABLE part(doc INT, p INT, PRIMARY KEY(doc, p))");
        st.execute("INSERT INTO doc VALUES (1, NULL), (2, 1), (3, 2), (4, 9)");
        st.execute("INSERT INTO part VALUES (1, 1), (1, 2), (2, 1), (2, 2),"
                   + " (3, 2), (3, 3), (4, 1), (4, 2)");

        String[][] joins = {
            { "INNER", "[[1, 0], [2, 2], [3, 1], [4, 0]]" },
            { "LEFT", "[[1, 2], [2, 2], [3, 2], [4, 2]]" },
            { "RIGHT", "[[1, 0], [2, 2], [3, 2], [4, 0]]" },
            { "FULL", "[[1, 2], [2, 2], [3, 3], [4, 2]]" }
        };

        for (String[] join : joins) {
            String tables = " (SELECT p FROM part WHERE doc = doc.id) a "
                            + join[0] + " JOIN (SELECT p FROM part WHERE"
                            + " doc = doc.prev) b ON a.p = b.p";

            check(join[1], "SELECT id, (SELECT COUNT(*) FROM" + tables
                  + ") FROM doc");
            check(join[1], "SELECT id, n FROM doc, LATERAL(SELECT COUNT(*) FROM"
                  + tables + ") t(n)");
        }

        check("[[1, 1, null], [1, 2, null], [2, 1, 1], [2, 2, 2],"
              + " [3, 2, 2], [3, 3, null], [3, null, 1], [4, 1, null],"
              + " [4, 2, null]]",
              "SELECT id, x, y FROM doc, LATERAL(SELECT a.p, b.p FROM (SELECT p"
              + " FROM part WHERE doc = doc.id) a FULL JOIN (SELECT p FROM part"
              + " WHERE doc = doc.prev) b ON a.p = b.p) t(x, y)");
        check("[[1, 1, null], [1, 2, 2], [1, null, 3]]",
              "SELECT id, x, y FROM doc, LATERAL(SELECT a.x, b.y FROM"
              + " UNNEST(ARRAY[id, id + 1]) a(x) FULL JOIN UNNEST(ARRAY[id + 1,"
              + " id + 2]) b(y) ON a.x = b.y) t WHERE id = 1");

        testRandom(5, 1000, "(SELECT * FROM # WHERE id <> o.k)");
        testRandom(6, 1000, "(SELECT MIN(id) id, x, MAX(y) y FROM # WHERE id"
                   + " <> o.k GROUP BY x, id)");
        testRandom(7, 500, "(SELECT * FROM # WHERE id <> o.k OFFSET 0 ROWS)");
    }

    /** a row without a key does not match when more tables are joined */
    public void testUsing() throws Exception {

        st.execute("CREATE TABLE a(k INT, x INT)");
        st.execute("CREATE TABLE b(k INT, y INT)");
        st.execute("CREATE TABLE c(k INT, z INT)");
        st.execute("INSERT INTO a VALUES (2, 1)");
        st.execute("INSERT INTO b VALUES (NULL, 10), (4, 11)");
        st.execute("INSERT INTO c VALUES (4, 21), (5, 22), (NULL, 23)");
        check("[[2, 1, null, null], [4, null, 11, 21], [5, null, null, 22],"
              + " [null, null, 10, null], [null, null, null, 23]]",
              "SELECT * FROM a FULL JOIN b USING (k) FULL JOIN c USING (k)");
        check("[[2, 1, null, null], [4, null, 11, 21],"
              + " [null, null, 10, null]]",
              "SELECT * FROM a FULL JOIN b USING (k) LEFT JOIN c USING (k)");
        check("[[4, null, 11, 21]]",
              "SELECT * FROM a FULL JOIN b USING (k) JOIN c USING (k)");
        check("[[4, null, 11, 21], [5, null, null, 22],"
              + " [null, null, null, 23]]",
              "SELECT * FROM a NATURAL FULL JOIN b NATURAL RIGHT JOIN c");
        testRandomUsing(false);
    }

    /** the names of USING are those of the column lists of the tables */
    public void testColumnLists() throws Exception {

        st.execute("CREATE TABLE a(id INT PRIMARY KEY, x INT)");
        st.execute("CREATE TABLE b(id INT PRIMARY KEY, x INT, z INT)");
        st.execute("INSERT INTO a VALUES (1, 1), (2, 5)");
        st.execute("INSERT INTO b VALUES (1, 5, 7), (3, 2, 9)");
        check("[[2, 5, 3, 9]]",
              "SELECT * FROM a JOIN b b(x, id, n) USING (id)");
        check("[[5, 2, 1, 7]]",
              "SELECT * FROM a a(x, id) JOIN b b(u, id, v) USING (id)");
        check("[[1, 1, 5, 7]]",
              "SELECT * FROM a a(k, l) JOIN b b(k, m, n) USING (k)");
        check("[[1, 1, 5, 7]]",
              "SELECT * FROM a a(k, l) NATURAL JOIN b b(k, m, n)");
        check("[[1, 1, null, null], [5, 2, 1, 7]]",
              "SELECT * FROM a a(l, k) LEFT JOIN b b(m, k, n) USING (k)");
        check("[[2, 3, null, 9], [5, 1, 2, 7]]",
              "SELECT * FROM a a(l, k) RIGHT JOIN b b(m, k, n) USING (k)"
              .replace("SELECT *", "SELECT k, m, l, n"));
        check("[[1]]", "SELECT k FROM a a(k, l) JOIN b b(k, m, n) USING (k)");
        check("[[1, 5]]",
              "SELECT a.k, b.m FROM a a(k, l) JOIN b b(k, m, n) USING (k)");

        for (String sql : new String[] {
            "SELECT * FROM a a(k, l) JOIN b USING (k)",
            "SELECT * FROM a JOIN b b(k, m, n) USING (id)",
            "SELECT * FROM a a(k, l) JOIN b b(k, m, n) USING (id)"
        }) {
            assertTrue(sql, query(st, sql).toString().contains("not found"));
        }

        testRandomUsing(true);
    }

    private Integer[][][] usingTables;

    private void testRandomUsing(boolean columnLists) throws SQLException {

        Random random = new Random(1);
        int[]  counts = new int[4];

        for (int i = 0; i < 2000; i++) {
            testRandomUsing(random, i, counts, columnLists);
        }

        for (int count : counts) {
            assertTrue(Arrays.toString(counts), count > 200);
        }
    }

    private void testRandomUsing(Random random, int i, int[] counts,
                                 boolean columnLists) throws SQLException {

        if (i % 50 == 0) {
            usingTables = createTables(random);
        }

        String[]      types   = { "INNER", "LEFT", "RIGHT", "FULL" };
        int           size    = 2 + random.nextInt(3);
        int           keys    = 1 + random.nextInt(2);
        String[][]    names   = new String[size][3];
        StringBuilder sql     = new StringBuilder("SELECT * FROM ");
        List<TreeMap<String, Integer>> rows = null;

        // k0 and k1 are any of the columns, the names of the others differ
        for (int t = 0; t < size; t++) {
            int first = random.nextInt(3);

            for (int j = 0; j < 3; j++) {
                int n = (j + first) % 3;

                names[t][j] = n < keys ? "K" + n : "C" + t + j;
            }

            String type = types[random.nextInt(4)];

            if (t > 0) {
                sql.append(' ');

                if (random.nextInt(3) == 0) {
                    sql.append("NATURAL ").append(type).append(" JOIN ");
                } else {
                    sql.append(type).append(" JOIN ");
                    type += "USING";
                }
            }

            String table = "t" + t % 3;

            if (columnLists) {
                sql.append(random.nextBoolean()
                           ? table
                           : "(SELECT * FROM " + table + ")");
                sql.append(" r").append(t).append('(');
                sql.append(String.join(", ", names[t])).append(')');
            } else {
                sql.append("(SELECT id AS ").append(names[t][0]);
                sql.append(", x AS ").append(names[t][1]);
                sql.append(", y AS ").append(names[t][2]);
                sql.append(" FROM ").append(table).append(") r").append(t);
            }

            if (type.endsWith("USING")) {
                sql.append(keys == 1 ? " USING (k0)" : " USING (k1, k0)");

                type = type.replace("USING", "");
            }

            List<TreeMap<String, Integer>> right = new ArrayList<>();

            for (Integer[] row : usingTables[t % 3]) {
                TreeMap<String, Integer> map = new TreeMap<>();

                for (int j = 0; j < 3; j++) {
                    map.put(names[t][j], row[j]);
                }

                right.add(map);
            }

            if (t == 0) {
                rows = right;
            } else {
                rows = joinUsing(rows, right, type, keys);

                counts[Arrays.asList(types).indexOf(type)]++;
            }
        }

        List<String> expected = new ArrayList<>();
        List<String> result   = new ArrayList<>();

        for (TreeMap<String, Integer> row : rows) {
            row.values().removeIf(value -> value == null);
            expected.add(row.toString());
        }

        try (ResultSet rs = st.executeQuery(sql.toString())) {
            assertEquals(sql.toString(), size * 3 - (size - 1) * keys,
                         rs.getMetaData().getColumnCount());

            while (rs.next()) {
                TreeMap<String, Integer> row = new TreeMap<>();

                for (int j = rs.getMetaData().getColumnCount(); j > 0; j--) {
                    if (rs.getObject(j) != null) {
                        row.put(rs.getMetaData().getColumnLabel(j),
                                rs.getInt(j));
                    }
                }

                result.add(row.toString());
            }
        }

        Collections.sort(expected);
        Collections.sort(result);
        assertEquals(sql + " of " + Arrays.deepToString(usingTables),
                     expected.toString(), result.toString());
    }

    private static List<TreeMap<String, Integer>> joinUsing(
            List<TreeMap<String, Integer>> left,
            List<TreeMap<String, Integer>> right, String type, int keys) {

        List<TreeMap<String, Integer>> result = new ArrayList<>();
        boolean[]                      found  = new boolean[right.size()];

        for (TreeMap<String, Integer> row : left) {
            boolean match = false;

            for (int i = 0; i < found.length; i++) {
                boolean equal = true;

                for (int k = 0; k < keys; k++) {
                    Integer value = row.get("K" + k);

                    equal &= value != null
                             && value.equals(right.get(i).get("K" + k));
                }

                if (equal) {
                    TreeMap<String, Integer> joined = new TreeMap<>(row);

                    joined.putAll(right.get(i));
                    result.add(joined);

                    match    = true;
                    found[i] = true;
                }
            }

            if (!match && (type.equals("LEFT") || type.equals("FULL"))) {
                result.add(new TreeMap<>(row));
            }
        }

        for (int i = 0; i < found.length; i++) {
            if (!found[i] && (type.equals("RIGHT") || type.equals("FULL"))) {
                result.add(new TreeMap<>(right.get(i)));
            }
        }

        return result;
    }

    /** the user has rights to some rows only */
    public void testRowFilter() throws Exception {

        createTables(new Random(1));
        st.execute("DELETE FROM t0");
        st.execute("DELETE FROM t1");
        st.execute("DELETE FROM t2");
        st.execute("INSERT INTO t0 VALUES (1, 1, 1), (2, 2, 2), (3, 3, 3)");
        st.execute("INSERT INTO t1 VALUES (1, 1, 1), (2, 5, 2), (4, 4, 4),"
                   + " (5, 5, 5), (6, 6, 6)");
        st.execute("INSERT INTO t2 SELECT * FROM t1");
        st.execute("CREATE ROLE reader");
        st.execute("GRANT SELECT ON t0 TO reader");
        st.execute("GRANT SELECT ON t1 FILTER (WHERE id < 5) TO reader");
        st.execute("GRANT SELECT ON t2 FILTER (WHERE id < 3 OR id = 6)"
                   + " TO reader");
        st.execute("CREATE USER u PASSWORD 'u'");
        st.execute("GRANT reader TO u");

        String[][] queries = {
            { "SELECT id FROM t1", "[[1], [2], [4]]" },
            { "SELECT a.id, b.id FROM t0 a RIGHT JOIN t1 b ON a.id = b.id",
              "[[1, 1], [2, 2], [null, 4]]" },
            { "SELECT a.id, b.id FROM t0 a FULL JOIN t1 b ON a.id = b.id",
              "[[1, 1], [2, 2], [3, null], [null, 4]]" },
            { "SELECT a.id, b.id FROM t0 a RIGHT JOIN t1 b ON FALSE",
              "[[null, 1], [null, 2], [null, 4]]" },
            { "SELECT a.id, b.id FROM t0 a RIGHT JOIN t1 b ON a.id = b.id"
              + " WHERE b.id = 4 OR b.id = 5", "[[null, 4]]" },
            { "SELECT a.id, b.id FROM t0 a RIGHT JOIN t1 b ON a.id = b.id"
              + " WHERE b.id >= 2", "[[2, 2], [null, 4]]" },
            { "SELECT a.id, b.id FROM t1 a LEFT JOIN t0 b ON a.id = b.id",
              "[[1, 1], [2, 2], [4, null]]" },
            { "SELECT a.id, b.id FROM t2 a FULL JOIN t1 b ON a.id = b.id",
              "[[1, 1], [2, 2], [6, null], [null, 4]]" },
            { "SELECT a.id, b.id, c.id FROM t2 a FULL JOIN t1 b ON a.id = b.id"
              + " RIGHT JOIN t2 c ON b.id = c.id",
              "[[1, 1, 1], [2, 2, 2], [null, null, 6]]" },
            { "SELECT COUNT(*) FROM t0 a RIGHT JOIN (SELECT * FROM t1) b"
              + " ON a.id = b.id", "[[3]]" },
            { "SELECT (SELECT MAX(b.id) FROM t0 a RIGHT JOIN t1 b ON a.id = b.id"
              + " AND a.id = c.id) FROM t0 c", "[[4], [4], [4]]" }
        };

        try (Connection user = DriverManager.getConnection(url, "U", "u");
                Statement s = user.createStatement()) {
            for (String[] query : queries) {
                assertEquals(query[0], query[1],
                             query(s, query[0]).toString());
            }
        }

        // the owner reads all rows
        check("[[1, 1], [2, 2], [null, 4], [null, 5], [null, 6]]",
              queries[1][0]);
    }

    /** the old rows of a table are read only when the query asks for them */
    public void testSystemVersions() throws Exception {

        st.execute("CREATE TABLE a(id INT PRIMARY KEY)");
        st.execute("INSERT INTO a VALUES (1), (2)");
        st.execute("CREATE TABLE b(id INT PRIMARY KEY, x INT,"
                   + " s TIMESTAMP GENERATED ALWAYS AS ROW START,"
                   + " e TIMESTAMP GENERATED ALWAYS AS ROW END,"
                   + " PERIOD FOR SYSTEM_TIME(s, e)) WITH SYSTEM VERSIONING");
        st.execute("INSERT INTO b(id, x) VALUES (1, 1), (7, 7), (8, 8)");

        String begin = query(st, "SELECT CAST(CURRENT_TIMESTAMP AS VARCHAR(40))"
                             + " FROM (VALUES (0))").get(0);

        begin = begin.substring(1, begin.length() - 1);

        Thread.sleep(20);
        st.execute("DELETE FROM b WHERE id = 7");
        st.execute("UPDATE b SET x = 9 WHERE id = 8");

        String join = "SELECT a.id, b.id, b.x FROM a RIGHT JOIN b # b"
                      + " ON a.id = b.id";
        String full = join.replace("RIGHT", "FULL");

        check("[[1, 1, 1], [null, 8, 9]]", join.replace("# b", ""));
        check("[[1, 1, 1], [2, null, null], [null, 8, 9]]",
              full.replace("# b", ""));
        check("[[1, 1, 1], [2, null, null], [null, 7, 7], [null, 8, 8]]",
              full.replace("#", "FOR SYSTEM_TIME AS OF TIMESTAMP '" + begin
                           + "'"));
        check("[[1, 1, 1], [null, 7, 7], [null, 8, 8], [null, 8, 9]]",
              join.replace("#", "FOR SYSTEM_TIME FROM TIMESTAMP '" + begin
                           + "' TO CURRENT_TIMESTAMP + 1 HOUR"));
        check("[[null, 8, 9]]", join.replace("# b", "") + " WHERE b.id > 5");
        check("[[1, 1, 1], [null, 8, 9]]",
              "SELECT a.id, b.id, b.x FROM b LEFT JOIN a ON a.id = b.id");
    }

    /** a condition, with its value for the rows of the tables */
    private interface Condition {
        Boolean test(Integer[][] rows);
    }

    private static final class Sql {

        final String    text;
        final Condition condition;

        Sql(String text, Condition condition) {
            this.text      = text;
            this.condition = condition;
        }
    }

    private void testRandom(int seed, int count, String source)
    throws SQLException {

        Random        random = new Random(seed);
        List<String>  errors = new ArrayList<>();
        Integer[][][] all    = null;
        int           wrong  = 0;
        boolean       outer  = source.contains("o.k");

        for (int i = 0; i < count; i++) {
            if (i % 100 == 0) {
                all = createTables(random);
            }

            int               size   = 2 + random.nextInt(2);
            StringBuilder     sql    = new StringBuilder("SELECT * FROM ");
            List<Integer[][]> rows   = new ArrayList<>();
            Integer[][][]     tables = all;
            int               key    = 1 + random.nextInt(5);

            // the outer query has two rows before the one to compare
            if (outer) {
                tables = without(all, key);

                sql.append("(VALUES (7), (8), (").append(key);
                sql.append(")) o(k), LATERAL(SELECT ");

                for (int k = 0; k < size * 3; k++) {
                    sql.append(k == 0 ? "" : ", ").append('t').append(k / 3);
                    sql.append('.').append(COLUMNS[k % 3]);
                }

                sql.append(" FROM ");
            }

            for (Integer[] row : tables[0]) {
                rows.add(new Integer[][]{ row, null, null });
            }

            sql.append(source.replace("#", "t0")).append(" t0");

            for (int t = 1; t < size; t++) {
                String type = new String[] {
                    "INNER", "LEFT", "RIGHT", "FULL", "RIGHT", "FULL"
                }[random.nextInt(6)];
                Sql on = condition(random, t + 1, 2);

                sql.append(' ').append(type).append(" JOIN ");
                sql.append(source.replace("#", "t" + t)).append(" t").append(t);
                sql.append(" ON ").append(on.text);

                rows = join(rows, tables[t], t, type, on.condition);
            }

            if (random.nextInt(3) > 0) {
                Sql where = condition(random, size, 2);

                sql.append(" WHERE ").append(where.text);

                List<Integer[][]> accepted = new ArrayList<>();

                for (Integer[][] row : rows) {
                    if (Boolean.TRUE.equals(where.condition.test(row))) {
                        accepted.add(row);
                    }
                }

                rows = accepted;
            }

            if (outer) {
                sql.append(") j");
            }

            List<String> expected = new ArrayList<>();

            for (Integer[][] row : rows) {
                List<Integer> values = new ArrayList<>();

                if (outer) {
                    values.add(key);
                }

                for (int t = 0; t < size; t++) {
                    for (int k = 0; k < 3; k++) {
                        values.add(row[t] == null ? null : row[t][k]);
                    }
                }

                expected.add(values.toString());
            }

            Collections.sort(expected);

            List<String> result = query(st, sql.toString());

            result.removeIf(row -> row.startsWith("[7,")
                                   || row.startsWith("[8,"));

            if (!result.equals(expected)) {
                wrong++;

                if (errors.isEmpty()
                        || sql.length() + expected.toString().length()
                           < errors.get(0).length()
                             + errors.get(1).length()) {
                    errors.clear();
                    errors.add(sql.toString());
                    errors.add("expected " + expected);
                    errors.add("but was " + result);
                    errors.add("tables " + Arrays.deepToString(tables));
                }
            }
        }

        assertTrue(wrong + " of " + count + " wrong, such as " + errors,
                   wrong == 0);
    }

    /** returns the tables without the rows that have the id */
    private static Integer[][][] without(Integer[][][] tables, int id) {

        Integer[][][] result = new Integer[tables.length][][];

        for (int t = 0; t < tables.length; t++) {
            List<Integer[]> rows = new ArrayList<>();

            for (Integer[] row : tables[t]) {
                if (row[0] != id) {
                    rows.add(row);
                }
            }

            result[t] = rows.toArray(new Integer[0][]);
        }

        return result;
    }

    private void check(String expected, String sql) {
        assertEquals(sql, expected, query(st, sql).toString());
    }

    private Integer[][][] createTables(Random random) throws SQLException {

        Integer[][][] tables = new Integer[3][][];

        for (int t = 0; t < 3; t++) {
            String    name = "t" + t;
            Integer[][] rows = new Integer[random.nextInt(6)][];

            st.execute("DROP TABLE " + name + " IF EXISTS CASCADE");
            st.execute("CREATE TABLE " + name + "(id INT PRIMARY KEY, x INT,"
                       + " y INT)");

            if (random.nextInt(4) > 0) {
                st.execute("CREATE INDEX i" + t + " ON " + name
                           + (random.nextBoolean() ? "(x)" : "(x, y)"));
            }

            for (int i = 0; i < rows.length; i++) {
                rows[i] = new Integer[] {
                    i + 1, value(random), value(random)
                };

                st.execute("INSERT INTO " + name + " VALUES (" + rows[i][0]
                           + ", " + rows[i][1] + ", " + rows[i][2] + ")");
            }

            tables[t] = rows;
        }

        return tables;
    }

    private static Integer value(Random random) {
        return random.nextInt(5) == 0
               ? null
               : Integer.valueOf(random.nextInt(5));
    }

    private static List<Integer[][]> join(List<Integer[][]> left,
                                          Integer[][] table, int t,
                                          String type, Condition on) {

        List<Integer[][]> result = new ArrayList<>();
        boolean[]         found  = new boolean[table.length];

        for (Integer[][] row : left) {
            boolean match = false;

            for (int i = 0; i < table.length; i++) {
                Integer[][] joined = row.clone();

                joined[t] = table[i];

                if (Boolean.TRUE.equals(on.test(joined))) {
                    match    = true;
                    found[i] = true;

                    result.add(joined);
                }
            }

            if (!match && (type.equals("LEFT") || type.equals("FULL"))) {
                result.add(row);
            }
        }

        if (type.equals("RIGHT") || type.equals("FULL")) {
            for (int i = 0; i < table.length; i++) {
                if (!found[i]) {
                    Integer[][] joined = new Integer[3][];

                    joined[t] = table[i];

                    result.add(joined);
                }
            }
        }

        return result;
    }

    /** a condition on the first tables */
    private static Sql condition(Random random, int tables, int depth) {

        int kind = random.nextInt(depth > 0 ? 14 : 8);

        if (kind >= 12) {
            Sql e = condition(random, tables, depth - 1);

            return new Sql("NOT (" + e.text + ")", rows -> {
                Boolean b = e.condition.test(rows);

                return b == null ? null : Boolean.valueOf(!b);
            });
        }

        if (kind >= 8) {
            Sql     e  = condition(random, tables, depth - 1);
            Sql     f  = condition(random, tables, depth - 1);
            boolean or = kind >= 10;

            return new Sql("(" + e.text + (or ? " OR " : " AND ") + f.text + ")",
                           rows -> {
                Boolean a = e.condition.test(rows);
                Boolean b = f.condition.test(rows);

                if (a != null && a == or || b != null && b == or) {
                    return or;
                }

                return a == null || b == null ? null : Boolean.valueOf(!or);
            });
        }

        int    table  = random.nextInt(tables);
        int    column = random.nextInt(3);
        String name   = "t" + table + "." + COLUMNS[column];

        if (kind == 7) {
            boolean isNull = random.nextBoolean();

            return new Sql(name + (isNull ? " IS NULL" : " IS NOT NULL"),
                           rows -> (get(rows, table, column) == null)
                                   == isNull);
        }

        if (kind == 6) {
            int a = random.nextInt(6);
            int b = random.nextInt(6);

            return new Sql(name + " IN (" + a + ", " + b + ")", rows -> {
                Integer value = get(rows, table, column);

                return value == null
                       ? null
                       : Boolean.valueOf(value == a || value == b);
            });
        }

        String  operator = OPERATORS[random.nextInt(OPERATORS.length)];
        boolean constant = random.nextInt(3) == 0;
        int     number   = random.nextInt(6);
        int     other    = random.nextInt(tables);
        int     with     = random.nextInt(3);

        return new Sql(name + ' ' + operator + ' '
                       + (constant ? "" + number
                          : "t" + other + "." + COLUMNS[with]), rows -> {
            Integer a = get(rows, table, column);
            Integer b = constant ? Integer.valueOf(number)
                                 : get(rows, other, with);

            if (a == null || b == null) {
                return null;
            }

            int result = a.compareTo(b);

            switch (operator) {

                case "=" :
                    return result == 0;

                case "<" :
                    return result < 0;

                case "<=" :
                    return result <= 0;

                case ">" :
                    return result > 0;

                case ">=" :
                    return result >= 0;

                default :
                    return result != 0;
            }
        });
    }

    private static Integer get(Integer[][] rows, int table, int column) {
        return rows[table] == null
               ? null
               : rows[table][column];
    }

    /** returns the sorted rows, or the error */
    private static List<String> query(Statement st, String sql) {

        List<String> rows = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                List<Object> row = new ArrayList<>();

                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    row.add(rs.getObject(i));
                }

                rows.add(row.toString());
            }
        } catch (SQLException e) {
            rows.clear();
            rows.add(e.toString());
        }

        Collections.sort(rows);

        return rows;
    }
}
