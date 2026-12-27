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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * EXPLAIN PLAN describes all statements and conditions. It doesn't return the
 * text of an internal error or the names of Java objects.
 */
@ForSubject(StatementDMQL.class)
public class ExplainPlanTest extends TestCase {

    private static final String[] CONDITIONS = {
        "i IN (VALUES (1), (5))", "i NOT IN (VALUES (1), (5))",
        "(i, j) IN (VALUES (1, 2))", "i > ALL (VALUES (1), (5))",
        "i = ANY (VALUES (0 + (SELECT a FROM o)), (5))",
        "i IN (1, 5)", "(i, j) IN ((1, 2), (3, 4))", "i IN (SELECT a FROM o)",
        "i IN (SELECT a FROM o UNION SELECT 1 FROM o)",
        "i IN (UNNEST(ARRAY[1, 2]))", "i <> ALL (SELECT a FROM o)",
        "EXISTS (VALUES (1))", "EXISTS (SELECT * FROM o WHERE a = t.i)",
        "UNIQUE (VALUES (1), (2))", "UNIQUE (SELECT a FROM o)",
        "i = (VALUES (1))", "i = (SELECT MAX(a) FROM o)",
        "(i, j) = (SELECT a, 1 FROM o)", "i MATCH (VALUES (1), (2))",
        "(i, j) MATCH UNIQUE FULL (VALUES (1, 2))",
        "(i, j) IS NULL", "(i, j) IS NOT NULL", "i IS NULL", "i IS NOT NULL",
        "(SELECT a, a FROM o) IS NOT NULL", "NOT (SELECT a, a FROM o) IS NULL",
        "(i, j) < (1, 2)", "i BETWEEN 1 AND 3", "i NOT BETWEEN 3 AND 1",
        "i BETWEEN SYMMETRIC 3 AND 1", "i IS DISTINCT FROM NULL",
        "i IS NOT DISTINCT FROM j", "(i = 1) IS TRUE", "(i = 1) IS NOT UNKNOWN",
        "v LIKE 'a%'", "v NOT LIKE '%a_' ESCAPE '#'", "v LIKE v || '%'",
        "v LIKE ?", "i = ?", "REGEXP_MATCHES(v, 'a.*')",
        "CASE WHEN NULL THEN FALSE ELSE i = 1 END", "COALESCE(NULL, i) = 1",
        "CASE i WHEN 1 THEN NULL ELSE 2 END IS NULL", "NULLIF(i, 1) = 2",
        "CAST(NULL AS INT) IS NULL", "GREATEST(i, j, NULL) = 2",
        "-i + j * 2 / 3 - 1 = 0", "v || i || NULL = 'a'",
        "(d, d) OVERLAPS (d, INTERVAL '1' DAY)",
        "PERIOD (d, d + 1 DAY) CONTAINS d",
        "PERIOD (d, d + 1 DAY) EQUALS PERIOD (d, d + 1 DAY)",
        "PERIOD (d, d + 1 DAY) IMMEDIATELY PRECEDES PERIOD (d, d + 1 DAY)",
        "PERIOD (d, d + 1 DAY) SUCCEEDS PERIOD (d, d + 1 DAY)",
        "r[1] = 1", "CARDINALITY(r || ARRAY[1]) = 2", "r = ARRAY[1, 2]",
        "r = ARRAY(SELECT a FROM o)", "CONCAT_WS(',', v, i) = 'a,1'",
        "f(i) = 1", "ROWNUM() < 5", "b", "NOT b", "b AND (i = 1 OR j = 2)"
    };

    //
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:explainplan", "SA",
                                        "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(i INT PRIMARY KEY, j INT, v VARCHAR(10), d"
                  + " DATE, r INT ARRAY, b BOOLEAN DEFAULT TRUE)");
        s.execute("CREATE INDEX x ON t(j, i)");
        s.execute("CREATE TABLE o(a INT)");
        s.execute("CREATE SEQUENCE q");
        s.execute("CREATE FUNCTION f(n INT) RETURNS INT RETURN n + 1");
        s.execute("CREATE VIEW w AS SELECT i, v FROM t WHERE j IN (VALUES (1),"
                  + " (2))");
        s.execute("INSERT INTO t VALUES (1, 2, 'a', DATE '2020-01-01',"
                  + " ARRAY[1], TRUE)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String plan(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("EXPLAIN PLAN FOR " + sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1).trim()).append('\n');
            }
        } catch (SQLException e) {
            throw new SQLException(sql + ' ' + e, e);
        }

        String plan = sb.toString();

        assertFalse(sql + plan, plan.contains("Exception"));
        assertFalse(sql + plan, plan.contains("org.hsqldb"));
        assertFalse(sql + plan, plan.contains("java."));
        assertTrue(sql + plan, plan.length() > 5);

        // the same text without the numbers of the system indexes
        return plan.replaceAll("SYS_IDX_\\w+", "SYS_IDX");
    }

    public void testConditions() throws SQLException {

        for (String condition : CONDITIONS) {
            for (String sql : new String[] {
                "SELECT i FROM t WHERE @",
                "SELECT i FROM t WHERE @ OR j = 3 ORDER BY v DESC LIMIT 2",
                "SELECT COUNT(*) FILTER (WHERE @) FROM t",
                "SELECT CASE WHEN @ THEN 1 ELSE i END FROM t",
                "SELECT v FROM t WHERE i > 0 UNION SELECT v FROM t WHERE @",
                "SELECT * FROM o LEFT JOIN t ON a = i AND @",
                "SELECT * FROM (SELECT v FROM t WHERE @) y",
                "DELETE FROM t WHERE @", "UPDATE t SET j = 1, v = 'b' WHERE @",
                "UPDATE t SET j = CASE WHEN @ THEN 1 END",
                "INSERT INTO o SELECT i FROM t WHERE @",
                "MERGE INTO t USING o ON a = i AND @ WHEN MATCHED THEN UPDATE"
                + " SET v = 'c' WHEN NOT MATCHED THEN INSERT (i) VALUES (a)"
            }) {
                if (condition.contains("ROWNUM") && !sql.contains("WHERE @")) {
                    continue;
                }

                // not possible yet
                if (condition.contains("PERIOD") && sql.startsWith("MERGE")) {
                    continue;
                }

                String plan = plan(sql.replace("@", condition));

                if (condition.contains("VALUES")) {
                    assertTrue(sql + condition + plan, plan.contains("VALUE"));
                }
            }
        }
    }

    public void testStatements() throws SQLException {

        for (String sql : new String[] {
            "SELECT * FROM t", "SELECT * FROM w WHERE i IN (VALUES (1))",
            "VALUES (1), (2)", "SELECT * FROM (VALUES (1, NULL), (2, 3)) y",
            "SELECT * FROM t, UNNEST(ARRAY[1, 2]) y(a)",
            "SELECT * FROM t, UNNEST(t.r) WITH ORDINALITY y(a, n)",
            "SELECT * FROM t, LATERAL (SELECT a FROM o WHERE a = i) y",
            "SELECT ARRAY(SELECT a FROM o), ARRAY[1, NULL], NULL FROM t",
            "SELECT j, MAX(i), SUM(DISTINCT i), ARRAY_AGG(v), MEDIAN(i),"
            + " LISTAGG(v) WITHIN GROUP (ORDER BY v) FROM t GROUP BY j HAVING COUNT(*) > 1",
            "SELECT j, i, GROUPING(j) FROM t GROUP BY ROLLUP (j, i)",
            "SELECT NEXT VALUE FOR q FROM t", "CALL f(1)", "CALL 1 + 2",
            "WITH y AS (SELECT a FROM o) SELECT * FROM y",
            "WITH RECURSIVE y(n) AS (VALUES (1) UNION SELECT n + 1 FROM y WHERE"
            + " n < 5) SELECT * FROM y",
            "INSERT INTO o VALUES (1), (2)", "INSERT INTO o VALUES (NULL)",
            "INSERT INTO o VALUES ((SELECT i FROM t))",
            "INSERT INTO t (i, b) VALUES (?, DEFAULT)",
            "INSERT INTO o SELECT i FROM t", "UPDATE t SET b = DEFAULT",
            "UPDATE t SET (i, j) = (SELECT a, a FROM o)",
            "UPDATE t SET (i, j) = (3, f(j)), v = ? WHERE CURRENT_USER = ?",
            "UPDATE t SET j = NULL, r = ARRAY[i, 2] LIMIT 1",
            "UPDATE t SET r[1] = 5", "TRUNCATE TABLE t", "DELETE FROM t LIMIT 1"
        }) {
            plan(sql);
        }
    }

    /** the values are described in the plan */
    public void testText() throws SQLException {

        String plan = plan("SELECT i FROM t WHERE j > ALL (VALUES (17), (5))");

        assertTrue(plan, plan.contains("VALUE = 17, TYPE = INTEGER"));

        plan = plan("UPDATE t SET j = i + 17, v = NULL");

        assertFalse(plan, plan.contains("0: I"));
        assertTrue(plan, plan.contains("1: J"));
        assertTrue(plan, plan.contains("ADD"));
        assertTrue(plan, plan.contains("VALUE = 17, TYPE = INTEGER"));
        assertTrue(plan, plan.contains("VALUE = NULL, TYPE = "));

        plan = plan("SELECT i FROM t WHERE (SELECT a, a FROM o) IS NOT NULL");

        assertTrue(plan, plan.contains("IS NOT NULL"));
        assertEquals(plan("SELECT i FROM t WHERE v LIKE '%a_'"),
                     plan("SELECT i FROM t WHERE v LIKE '%a_'"));
        assertTrue(plan("SELECT i FROM t WHERE i = ?").contains(
            "@0[DYNAMIC PARAM: , TYPE = INTEGER"));
    }
}
