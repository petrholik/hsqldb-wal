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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The parser reads some parts of a statement again when they are not what it
 * tried first. The parameters must stay the same.
 */
@ForSubject(ParserDQL.class)
public class ParameterPositionTest extends TestCase {

    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE TABLE t (id INT PRIMARY KEY, a INT, s VARCHAR(9), "
                   + "d DATE)");
        st.execute("INSERT INTO t VALUES (1, 10, 'abcdef', DATE '2020-01-31'), "
                   + "(2, 20, 'bcdefg', DATE '2020-02-29'), "
                   + "(3, 30, 'cdefgh', DATE '2021-03-01')");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    /** the values in braces are given as parameters and as constants */
    private static final String[] queries = {

        // functions with optional arguments
        "SELECT SUBSTR(s, {2}) FROM t",
        "SELECT SUBSTR(s, {2}, {3}) FROM t",
        "SELECT SUBSTR(s, 2, {3}) FROM t",
        "SELECT SUBSTR({'xyz'}, 2) FROM t",
        "SELECT SUBSTR({'xyz'}, {2}) FROM t",
        "SELECT SUBSTR({'xyz'}, {2}, {1}) FROM t",
        "SELECT SUBSTR(SUBSTR(s, {2}), {2}) FROM t",
        "SELECT SUBSTR(SUBSTR(s, {2}, {3}), {2}) || {'x'} FROM t",
        "SELECT SUBSTR(SUBSTR(s, {2}), {1}, {2}) FROM t WHERE id > {1}",
        "SELECT SUBSTR(s, a / {10}) FROM t",
        "SELECT SUBSTR(s, ({2})) FROM t",
        "SELECT SUBSTRING(s, {2}) FROM t",
        "SELECT SUBSTRING(s, {2}, {2}) FROM t",
        "SELECT SUBSTRING(s FROM {2}) FROM t",
        "SELECT SUBSTRING(s FROM {2} FOR {2}) FROM t",
        "SELECT SUBSTRING(s FROM MOD(id, {3}) + {1}) FROM t",
        "SELECT LEFT(s, {2}), RIGHT(s, {3}) FROM t",
        "SELECT LOCATE({'e'}, s), LOCATE({'e'}, s, {5}) FROM t",
        "SELECT INSTR(s, {'e'}), INSTR(s, {'e'}, {5}) FROM t",
        "SELECT LPAD(s, {8}), LPAD(s, {8}, {'x'}) FROM t",
        "SELECT RPAD(s, {8}), RPAD(s, {8}, {'x'}) FROM t",
        "SELECT LTRIM(s), RTRIM(s) FROM t",
        "SELECT TRIM(LEADING CAST({'x'} AS CHAR(1)) FROM s || {'x'}), LTRIM(s) FROM t",
        "SELECT TRIM(CAST({'a'} AS CHAR(1)) FROM s) FROM t",
        "SELECT REPLACE(s, {'c'}), REPLACE(s, {'c'}, {'x'}) FROM t",
        "SELECT INSERT(s, {2}, {1}, {'x'}) FROM t",
        "SELECT OVERLAY(s PLACING {'x'} FROM {2}) FROM t",
        "SELECT OVERLAY(s PLACING {'x'} FROM {2} FOR {3}) FROM t",
        "SELECT POSITION({'c'} IN s) FROM t",
        "SELECT ROUND(a, {-1}), TRUNC(a, {-1}) FROM t",
        "SELECT CAST(ROUND({12.5}, {-1}) AS DECIMAL(5,1)) FROM t",
        "SELECT REGEXP_REPLACE(s, {'c'}), REGEXP_REPLACE(s, {'c'}, 'x') FROM t",
        "SELECT TO_CHAR(d, {'YYYY'}) FROM t",
        "SELECT ADD_MONTHS(d, {1}) FROM t",
        "SELECT DATEDIFF('day', d, {DATE '2020-02-03'}) FROM t",
        "SELECT DATEADD('day', {5}, d) FROM t",
        "SELECT EXTRACT(YEAR FROM d + {1} YEAR) FROM t",
        "SELECT CONCAT(s, {'x'}, {'y'}), CONCAT_WS({','}, s, {'x'}) FROM t",
        "SELECT COALESCE({'x'}, s), NULLIF(s, {'abcdef'}) FROM t",
        "SELECT CAST({'5'} AS INT), CONVERT({'5'}, INTEGER) FROM t",
        "SELECT DECODE(id, 1, {'a'}, 2, {'b'}, s) FROM t",
        "SELECT NVL({'a'}, {'b'}), NVL2({'a'}, {'b'}, {'c'}) FROM t",
        "SELECT GREATEST(a, {15}, {5}), LEAST(a, {15}) FROM t",
        "SELECT CASEWHEN(id = {1}, s, {'b'}) FROM t",
        "SELECT POWER(a, {2}), MOD(a, {7}) FROM t",
        "SELECT TIMESTAMPADD(SQL_TSI_DAY, {5}, d) FROM t",
        "SELECT NUMTODSINTERVAL({5}, 'DAY') FROM t",

        // conditions, rows and parentheses
        "SELECT id FROM t WHERE id = {2}",
        "SELECT id FROM t WHERE (id = {2})",
        "SELECT id FROM t WHERE ((id) = ({2}))",
        "SELECT id FROM t WHERE (((id = {2} OR (a = {10}))))",
        "SELECT id FROM t WHERE ({1} < id AND {30} > a)",
        "SELECT id FROM t WHERE (id, a) = ({1}, {10})",
        "SELECT id FROM t WHERE ({1}, {10}) = (id, a)",
        "SELECT id FROM t WHERE (id, a) IN (({1}, {10}), ({2}, {20}))",
        "SELECT id FROM t WHERE id IN ({1}, {3})",
        "SELECT id FROM t WHERE id IN ({1})",
        "SELECT id FROM t WHERE id IN (SELECT id FROM t WHERE a > {10})",
        "SELECT id FROM t WHERE id NOT IN ({1}, {3}) AND a < {50}",
        "SELECT id FROM t WHERE id BETWEEN {2} AND {3}",
        "SELECT id FROM t WHERE id BETWEEN {1} + {1} AND {3} - 1",
        "SELECT id FROM t WHERE {2} BETWEEN id AND a",
        "SELECT id FROM t WHERE s LIKE {'b%'}",
        "SELECT id FROM t WHERE s LIKE {'b!%'} ESCAPE {'!'}",
        "SELECT id FROM t WHERE s LIKE {'b'} || {'%'}",
        "SELECT id FROM t WHERE NOT (s LIKE {'b%'} OR id = {3})",
        "SELECT id FROM t WHERE EXISTS (SELECT 1 FROM t u WHERE u.id = t.id"
            + " + {1})",
        "SELECT id FROM t WHERE id = ANY (SELECT id FROM t WHERE a = {20})",
        "SELECT id FROM t WHERE id > ALL (VALUES (1), ({2} + 0))",
        "SELECT id FROM t WHERE (SELECT MAX(a) FROM t WHERE id < {3}) = a",
        "SELECT id FROM t WHERE (d, DATE '2020-03-01') OVERLAPS "
            + "({DATE '2020-02-15'}, {DATE '2020-02-20'})",
        "SELECT id FROM t WHERE d + {1} DAY > {DATE '2020-02-29'}",
        "SELECT CASE WHEN id = {1} THEN s WHEN (id = {2}) THEN {'b'} "
            + "ELSE {'c'} END FROM t",
        "SELECT CASE id WHEN {1} THEN s ELSE {'c'} END FROM t",
        "SELECT (a + {1}) * {2}, -({5} + a) FROM t",
        "SELECT ((a + {1})), ({1} + a) FROM t",

        // queries
        "SELECT id FROM t ORDER BY id LIMIT {2}",
        "SELECT id FROM t ORDER BY id LIMIT {2} OFFSET {1}",
        "SELECT id FROM t ORDER BY id OFFSET {1} ROWS FETCH {1} ROWS ONLY",
        "(SELECT id FROM t WHERE id > {1}) UNION (SELECT a FROM t WHERE "
            + "a = {10}) ORDER BY 1",
        "((SELECT id FROM t WHERE id > {1}))",
        "SELECT * FROM (SELECT id FROM t WHERE id > {1}) x WHERE id < {3}",
        "SELECT * FROM ((SELECT id FROM t WHERE id > {1})) x",
        "SELECT x.id FROM t x JOIN t y ON (x.id = y.id + {1}) WHERE "
            + "y.a >= {10}",
        "SELECT x.id FROM (t x JOIN t y ON x.id = y.id + {1}) WHERE y.a > {10}",
        "SELECT x.id FROM t x LEFT JOIN t y ON x.id = y.id + {1} AND "
            + "y.a > {10} WHERE y.id IS NULL ORDER BY 1",
        "SELECT c FROM (VALUES ({1}, {'x'}), ({2}, {'y'})) v (b, c) "
            + "WHERE b = {2}",
        "VALUES ({1}, {'x'}), ({2}, {'y'})",
        "WITH q (c) AS (SELECT id FROM t WHERE id > {1}) SELECT c + {1} FROM q",
        "WITH RECURSIVE q (c) AS (VALUES ({1} + 0) UNION ALL SELECT c + 1 FROM q "
            + "WHERE c < {4}) SELECT c FROM q",
        "SELECT SUM(a + {1}), COUNT(*) FROM t WHERE id > {1} HAVING "
            + "SUM(a) > {5}",
        "SELECT MOD(id, {2}) m, COUNT(*) FROM t GROUP BY m HAVING "
            + "COUNT(*) > {1}",
        "SELECT SUM(a) FILTER (WHERE id > {1}) FROM t",
        "SELECT GROUP_CONCAT(s ORDER BY id SEPARATOR ',') FROM t "
            + "WHERE id < {3}",
        "SELECT ARRAY[a, {2}][{2}] FROM t",
        "SELECT x FROM UNNEST(ARRAY[5, {6}]) u (x) WHERE x > {5}",
        "SELECT x FROM t, LATERAL (SELECT a + {1} FROM t u WHERE "
            + "u.id = t.id + {1}) v (x)",
    };

    public void testQueries() throws Exception {

        for (String query : queries) {
            compare(query, false);
        }
    }

    /** a statement in a view of parentheses and as a part of others */
    public void testNestedQueries() throws Exception {

        for (String query : queries) {
            if (query.startsWith("SELECT") && !query.contains("FETCH")) {
                compare("SELECT COUNT(*) + {7} FROM (" + query + ")", false);
                compare("SELECT id + {7} FROM t WHERE id < {9} AND EXISTS ("
                        + query + ") AND id = {2}", false);
            }
        }
    }

    /** the names :a, :b are parameters too */
    public void testNamedParameters() throws Exception {

        for (String query : queries) {
            compare(query, true);
        }
    }

    public void testOtherStatements() throws Exception {

        String[] statements = {
            "INSERT INTO t (id, s) VALUES ({4}, SUBSTR({'xyz'}, {2}))",
            "INSERT INTO t (id, s) VALUES ({4}, {'a'}), ({5}, {'b'})",
            "INSERT INTO t (id, s) SELECT id + {10}, SUBSTR(s, {3}) FROM t "
                + "WHERE id > {1}",
            "INSERT INTO t (id, s) (SELECT id + {10}, SUBSTR(s, {3}) FROM t)",
            "UPDATE t SET s = SUBSTR(s, {2}), a = {5} WHERE id = {2}",
            "UPDATE t SET (s, a) = (SUBSTR({'xyz'}, {2}), {5}) WHERE id = {2}",
            "UPDATE t SET (s, a) = (SELECT SUBSTR(s, {2}), a + {1} FROM t u "
                + "WHERE u.id = {1}) WHERE id = {2}",
            "DELETE FROM t WHERE SUBSTR(s, {2}) = {'cdefg'}",
            "DELETE FROM t WHERE id > {1} LIMIT {1}",
            "MERGE INTO t USING (VALUES ({1}, {'abc'}), ({7}, {'xyz'})) v (i, r)"
                + " ON id = i WHEN MATCHED THEN UPDATE SET s = SUBSTR(r, {1}),"
                + " a = {3} WHEN NOT MATCHED THEN INSERT (id, s) VALUES (i, "
                + "SUBSTR(r, {2}))",
        };

        for (String statement : statements) {
            List<String> values = new ArrayList<String>();
            String       result = null;

            for (int i = 0; i < 2; i++) {
                connection.setAutoCommit(false);

                int count;

                if (i == 0) {
                    count = st.executeUpdate(getConstants(statement));
                } else {
                    PreparedStatement ps = prepare(statement, false, values);

                    count = ps.executeUpdate();
                }

                String rows = count + " "
                              + list(st.executeQuery("SELECT * FROM t"));

                connection.rollback();
                connection.setAutoCommit(true);

                if (i == 0) {
                    result = rows;
                } else {
                    assertEquals(statement, result, rows);
                }
            }
        }
    }

    private void compare(String query, boolean named) throws SQLException {

        List<String>      values = new ArrayList<String>();
        PreparedStatement ps     = prepare(query, named, values);

        assertEquals(query, list(st.executeQuery(getConstants(query))),
                     list(ps.executeQuery()));
        ps.close();
    }

    private static String getConstants(String query) {
        return query.replace("{", "").replace("}", "");
    }

    /** the parameters have the types of the constants */
    private PreparedStatement prepare(String query, boolean named,
                                      List<String> values)
                                      throws SQLException {

        StringBuilder sql   = new StringBuilder();
        int           start = 0;

        while (true) {
            int open = query.indexOf('{', start);

            if (open < 0) {
                sql.append(query.substring(start));
                break;
            }

            int close = query.indexOf('}', open);

            sql.append(query, start, open);

            if (named) {
                sql.append(":p").append(values.size());
            } else {
                sql.append('?');
            }

            values.add(query.substring(open + 1, close));

            start = close + 1;
        }

        PreparedStatement ps;

        try {
            ps = connection.prepareStatement(sql.toString());
        } catch (SQLException e) {
            throw new SQLException(sql + ": " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        assertEquals(sql.toString(), values.size(),
                     ps.getParameterMetaData().getParameterCount());

        for (int i = 0; i < values.size(); i++) {
            ResultSet rs = st.executeQuery("VALUES (" + values.get(i) + ")");

            rs.next();
            ps.setObject(i + 1, rs.getObject(1));
        }

        return ps;
    }

    private static String list(ResultSet rs) throws SQLException {

        List<String> rows    = new ArrayList<String>();
        int          columns = rs.getMetaData().getColumnCount();

        while (rs.next()) {
            StringBuilder row = new StringBuilder();

            for (int i = 1; i <= columns; i++) {
                row.append(rs.getString(i)).append(' ');
            }

            rows.add(row.toString());
        }

        rs.close();

        return rows.toString();
    }
}
