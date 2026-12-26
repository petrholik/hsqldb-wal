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
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * MERGE that deletes rows must do the same as a DELETE, an UPDATE and an INSERT
 * of the same rows. Both are run on the same random rows, with each kind of
 * table and foreign key, and must leave the same tables, count the same rows,
 * fire the same triggers and fail with the same error.
 */
@ForSubject(StatementDML.class)
public class MergeDeleteTest extends TestCase {

    // the columns of the table after id and v, and the end of its definition
    private static final String[][] TABLES = {
        { "", "" }, { "", "" }, { ", g INT GENERATED ALWAYS AS (v + 1)", "" },
        { ", u TIMESTAMP DEFAULT NULL ON UPDATE CURRENT_TIMESTAMP", "" },
        { ", s TIMESTAMP(6) GENERATED ALWAYS AS ROW START"
          + ", e TIMESTAMP(6) GENERATED ALWAYS AS ROW END"
          + ", PERIOD FOR SYSTEM_TIME(s, e)", " WITH SYSTEM VERSIONING" }
    };
    private static final int IDENTITY  = 1;
    private static final int GENERATED = 2;
    private static final int ON_UPDATE = 3;
    private static final int VERSIONED = 4;

    //
    private static final String[] ACTIONS = {
        "", "ON DELETE RESTRICT", "ON DELETE SET NULL", "ON DELETE CASCADE",
        "ON DELETE SET DEFAULT"
    };
    private static final String MERGE =
        "MERGE INTO t USING x ON t.id = x.a ";
    private static final String DELETE =
        "DELETE FROM t WHERE id IN (SELECT a FROM x)";
    private static final String UPDATE =
        "UPDATE t SET v = v + (SELECT b FROM x WHERE a = t.id)"
        + " WHERE id IN (SELECT a FROM x)";
    private static final String INSERT =
        "INSERT INTO t(id, v) SELECT a, b FROM x"
        + " WHERE a NOT IN (SELECT id FROM before)";

    // the MERGE and the statements that do the same
    private static final String[][] STATEMENTS = {
        { "WHEN MATCHED THEN DELETE", DELETE },
        { "WHEN MATCHED AND t.v < 5 THEN DELETE", DELETE + " AND v < 5" },
        { "WHEN MATCHED AND t.v < 5 THEN DELETE"
          + " WHEN MATCHED THEN UPDATE SET v = t.v + x.b",
          DELETE + " AND v < 5", UPDATE },
        { "WHEN MATCHED AND t.v >= 5 THEN UPDATE SET v = t.v + x.b"
          + " WHEN MATCHED THEN DELETE", DELETE + " AND v < 5", UPDATE },
        { "WHEN MATCHED AND t.v < 5 THEN DELETE"
          + " WHEN MATCHED THEN UPDATE SET v = t.v + x.b"
          + " WHEN NOT MATCHED THEN INSERT (id, v) VALUES (x.a, x.b)",
          DELETE + " AND v < 5", UPDATE, INSERT },
        { "WHEN NOT MATCHED THEN INSERT (id, v) VALUES (x.a, x.b)"
          + " WHEN MATCHED THEN DELETE", DELETE, INSERT }
    };
    private static final String[]      MODES     = {
        "LOCKS", "MVLOCKS", "MVCC"
    };
    private static final AtomicInteger databases = new AtomicInteger();

    protected void setUp() throws Exception {
        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");
    }

    public void testSameAsStatements() throws Exception {

        List<Callable<Boolean>> cases = new ArrayList<>();

        for (int i = 0; i < TABLES.length * 6; i++) {
            int table = i / 6;
            int seed  = i % 6;

            for (String action : ACTIONS) {
                for (String[] statements : STATEMENTS) {
                    cases.add(() -> compare(table, action, statements, "",
                                            seed));
                }
            }
        }

        int changed = compareAll(cases);

        assertTrue("" + changed, changed > 400);
    }

    /** the rows of the table reference each other as well */
    public void testSameAsStatementsWithSelfReference() throws Exception {

        List<Callable<Boolean>> cases = new ArrayList<>();

        for (int i = 0; i < 24; i++) {
            String[] statements = STATEMENTS[i % 2];
            int      seed       = i / 2;

            for (String self : ACTIONS) {
                String column = ", up INT DEFAULT 0 REFERENCES t(id) " + self;

                for (String action : ACTIONS) {
                    cases.add(() -> compare(0, action, statements, column,
                                            seed));
                }
            }
        }

        int changed = compareAll(cases);

        assertTrue("" + changed, changed > 150);
    }

    private static int compareAll(List<Callable<Boolean>> cases)
            throws Exception {

        ExecutorService threads = Executors.newFixedThreadPool(8);
        int             changed = 0;

        try {
            for (Future<Boolean> result : threads.invokeAll(cases)) {
                changed += result.get() ? 1
                                        : 0;
            }
        } finally {
            threads.shutdownNow();
        }

        return changed;
    }

    /** returns false when the change was refused */
    private boolean compare(int table, String action, String[] statements,
                            String self, int seed) throws Exception {

        String merge = run(table, action, self, seed,
                           new String[]{ MERGE + statements[0] });
        String[] single = new String[statements.length - 1];

        System.arraycopy(statements, 1, single, 0, single.length);

        String expected = run(table, action, self, seed, single);

        assertEquals("table " + table + " [" + action + "] [" + self
                     + "] seed " + seed + ": " + statements[0], expected,
                     merge);

        return !expected.startsWith("error");
    }

    private String run(int table, String action, String self, int seed,
                       String[] statements) throws Exception {

        Random random = new Random(seed);
        String url    = "jdbc:hsqldb:mem:mergedelete" + databases.incrementAndGet();

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement st = c.createStatement()) {
            st.execute("SET DATABASE TRANSACTION CONTROL "
                       + MODES[seed % MODES.length]);
            st.execute("CREATE TABLE t(id INT"
                       + (table == IDENTITY
                          ? " GENERATED BY DEFAULT AS IDENTITY"
                          : "") + " PRIMARY KEY, v INT" + TABLES[table][0]
                       + self + ")" + TABLES[table][1]);
            st.execute("CREATE TABLE k(id INT PRIMARY KEY, f INT DEFAULT 0"
                       + " REFERENCES t(id) " + action + ")");
            st.execute("CREATE TABLE g(id INT PRIMARY KEY, f INT DEFAULT 0"
                       + " REFERENCES k(id) "
                       + (seed % 2 == 0 ? "ON DELETE CASCADE"
                                        : "ON DELETE SET NULL") + ")");
            st.execute("CREATE TABLE x(a INT PRIMARY KEY, b INT)");
            st.execute("CREATE TABLE log(s VARCHAR(40))");
            st.execute("INSERT INTO t(id, v) VALUES (0, 0)");

            for (int id = 1; id < 12; id++) {
                if (random.nextInt(3) > 0) {
                    st.execute("INSERT INTO t(id, v) VALUES (" + id + ", "
                               + random.nextInt(10) + ")");
                }

                if (random.nextInt(2) > 0) {
                    st.execute("INSERT INTO x VALUES (" + id + ", "
                               + random.nextInt(10) + ")");
                }
            }

            if (!self.isEmpty()) {
                st.execute("UPDATE t SET up = NULL");
                st.execute("UPDATE t SET up = (SELECT MIN(id) FROM t o"
                           + " WHERE o.id > t.id) WHERE MOD(id, 3) = "
                           + random.nextInt(3));
            }

            // the seeds with few references are not refused by the actions
            int referenced = seed % 3 == 0 ? 3 : 12;

            for (int id = 1; id < 10; id++) {
                st.execute("INSERT INTO k SELECT " + id + ", id FROM t WHERE id = "
                           + random.nextInt(referenced));
                st.execute("INSERT INTO g SELECT " + id + ", id FROM k WHERE id = "
                           + (1 + random.nextInt(id)));
            }

            st.execute("CREATE TABLE before AS (SELECT id FROM t) WITH DATA");

            for (String name : new String[]{ "t", "k", "g" }) {
                for (String change : new String[]{ "INSERT", "UPDATE",
                                                   "DELETE" }) {
                    st.execute("CREATE TRIGGER " + name + change + " AFTER "
                               + change + " ON " + name + " REFERENCING "
                               + (change.equals("INSERT") ? "NEW" : "OLD")
                               + " AS r FOR EACH ROW INSERT INTO log VALUES ('"
                               + name + " " + change + " ' || r.id)");
                }
            }

            // the history has no row that was deleted at the time of its insert
            if (table == VERSIONED) {
                Thread.sleep(20);
            }

            c.setAutoCommit(false);

            int           count  = 0;
            StringBuilder result = new StringBuilder();

            try {
                for (String sql : statements) {
                    count += st.executeUpdate(sql);
                }

                c.commit();
                result.append(count);
            } catch (SQLException e) {
                c.rollback();
                result.append("error ").append(e.getSQLState());
            }

            result.append(rows(st, "t(id, v)")).append(rows(st, "k(id, f)"));
            result.append(rows(st, "g(id, f)")).append(rows(st, "log(s, s)"));

            if (table == GENERATED) {
                result.append(rows(st, "t(id, g)"));
            } else if (table == ON_UPDATE) {
                result.append(rows(st, "t(id, u IS NULL)"));
            } else if (table == VERSIONED) {
                result.append(rows(st, "t(id, v) FOR SYSTEM_TIME FROM"
                                       + " TIMESTAMP '2000-01-01 00:00:00' TO"
                                       + " TIMESTAMP '9999-01-01 00:00:00'"));
            }

            if (!self.isEmpty()) {
                result.append(rows(st, "t(id, up)"));
            }

            st.execute("SHUTDOWN");

            return result.toString();
        }
    }

    /** the rows of "table(columns) rest" */
    private static String rows(Statement st, String source) throws SQLException {

        int           open  = source.indexOf('(');
        int           close = source.indexOf(')');
        StringBuilder sb    = new StringBuilder("\n" + source + ":");

        try (ResultSet rs = st.executeQuery("SELECT "
                + source.substring(open + 1, close) + " FROM "
                + source.substring(0, open) + source.substring(close + 1)
                + " ORDER BY 1, 2")) {
            while (rs.next()) {
                sb.append(' ').append(rs.getString(1)).append('=').append(
                    rs.getString(2));
            }
        }

        return sb.toString();
    }

    /** the key of a deleted row is free for the updated row */
    public void testKeyOfDeletedRow() throws Exception {

        try (Connection c = DriverManager.getConnection(
                "jdbc:hsqldb:mem:mergedelete" + databases.incrementAndGet(), "SA", "");
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT)");
            st.execute("CREATE TABLE k(f INT REFERENCES t(id))");
            st.execute("INSERT INTO t VALUES (1, 1), (2, 2), (3, 3)");
            st.execute("INSERT INTO k VALUES (3)");

            String merge = "MERGE INTO t USING (VALUES (1), (2)) x(a)"
                           + " ON t.id = x.a WHEN MATCHED AND t.id = 1"
                           + " THEN DELETE WHEN MATCHED THEN UPDATE SET id = ";

            assertEquals(2, st.executeUpdate(merge + "1"));
            assertEquals("\nt(id, v): 1=2 3=3", rows(st, "t(id, v)"));
            st.execute("INSERT INTO t VALUES (2, 20)");
            st.execute("INSERT INTO k VALUES (2)");

            // the key is referenced and moves away, the deleted row has no key
            try {
                st.executeUpdate(merge + "9");
                fail("no key");
            } catch (SQLException e) {
                assertEquals("23504", e.getSQLState());
            }

            assertEquals("\nt(id, v): 1=2 2=20 3=3", rows(st, "t(id, v)"));
        }
    }

    /** each trigger of the statement runs once, for the changes MERGE has */
    public void testStatementTriggers() throws Exception {

        String[][] merges = {
            { "WHEN MATCHED THEN DELETE", " DELETE=DELETE" },
            { "WHEN MATCHED THEN UPDATE SET v = 9", " UPDATE=UPDATE" },
            { "WHEN MATCHED AND v = 1 THEN DELETE"
              + " WHEN MATCHED THEN UPDATE SET v = 9",
              " DELETE=DELETE UPDATE=UPDATE" }
        };

        for (String[] merge : merges) {
            try (Connection c = DriverManager.getConnection(
                    "jdbc:hsqldb:mem:mergedelete" + databases.incrementAndGet(), "SA", "");
                    Statement st = c.createStatement()) {
                st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT)");
                st.execute("CREATE TABLE log(s VARCHAR(40))");
                st.execute("INSERT INTO t VALUES (1, 1), (2, 2), (3, 3)");

                for (String change : new String[]{ "UPDATE", "DELETE" }) {
                    st.execute("CREATE TRIGGER t" + change + " AFTER " + change
                               + " ON t FOR EACH STATEMENT INSERT INTO log"
                               + " VALUES ('" + change + "')");
                }

                st.execute("MERGE INTO t USING (VALUES (1), (2)) x(a)"
                           + " ON t.id = x.a " + merge[0]);
                assertEquals(merge[0], "\nlog(s, s):" + merge[1],
                             rows(st, "log(s, s)"));
            }
        }
    }
}
