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
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.HsqlDateTime;

/**
 * Dates and times used by several threads at the same time, in the same and in
 * different databases.
 */
@ForSubject(HsqlDateTime.class)
public class DateTimeThreadTest extends WaitTestCase {

    private static final int THREADS = 8;
    private static final int TIME    = 1500;

    /** %d is a number that is different in each thread */
    private static final String[] EXPRESSIONS = {
        "DATE '20%d-02-03'", "TIMESTAMP '20%d-02-03 04:05:06.789'",
        "TIME '04:05:%d'", "TIMESTAMP '20%d-02-03 04:05:06+2:00'",
        "TIME '04:05:%d+2:00'", "CAST('20%d-02-03 04:05:06' AS TIMESTAMP)",
        "CAST('20%d-02-03' AS DATE)",
        "CAST(TIMESTAMP '20%d-02-03 04:05:06' AS VARCHAR(30))",
        "CAST(DATE '20%d-02-03' AS VARCHAR(30))",
        "CAST(TIMESTAMP '20%d-02-03 04:05:06' AS DATE)",
        "CAST(TIMESTAMP '20%d-02-03 04:05:06' AS TIME)",
        "CAST(DATE '20%d-02-03' AS TIMESTAMP)",
        "CAST(TIMESTAMP '20%d-02-03 04:05:06' AS TIMESTAMP WITH TIME ZONE)",
        "CAST(TIMESTAMP '20%d-02-03 04:05:06+2:00' AS TIMESTAMP)",
        "TIMESTAMP '20%d-02-03 04:05:06+2:00' AT TIME ZONE INTERVAL '3:00'"
        + " HOUR TO MINUTE",
        "TIMESTAMP '20%d-07-03 04:05:06' AT TIME ZONE 'America/New_York'",
        "TO_CHAR(TIMESTAMP '20%d-02-03 04:05:06', 'YYYY-MM-DD HH24:MI:SS DAY"
        + " MONTH')", "TO_DATE('3.2.20%d', 'DD.MM.YYYY')",
        "TO_TIMESTAMP('3.2.20%d 4:05:06', 'DD.MM.YYYY HH24:MI:SS')",
        "EXTRACT(YEAR FROM TIMESTAMP '20%d-02-03 04:05:06')",
        "EXTRACT(HOUR FROM TIMESTAMP '20%d-02-03 04:05:06')",
        "EXTRACT(DAY_OF_WEEK FROM DATE '20%d-02-03')",
        "EXTRACT(WEEK_OF_YEAR FROM DATE '20%d-02-03')",
        "EXTRACT(DAY_NAME FROM DATE '20%d-02-03')",
        "TRUNC(TIMESTAMP '20%d-02-03 04:05:06', 'MM')",
        "ROUND(TIMESTAMP '20%d-08-03 04:05:06', 'YYYY')",
        "LAST_DAY(DATE '20%d-02-03')", "ADD_MONTHS(DATE '20%d-02-28', 13)",
        "MONTHS_BETWEEN(DATE '20%d-02-03', DATE '2001-05-06')",
        "TIMESTAMP '20%d-02-03 04:05:06' + 5 HOUR",
        "DATE '20%d-01-31' + INTERVAL '1' MONTH",
        "DATE '20%d-02-03' - DATE '2001-01-01'",
        "(TIMESTAMP '20%d-02-03 04:05:06' - TIMESTAMP '2001-01-01 01:01:01')"
        + " DAY TO SECOND",
        "TIMESTAMPDIFF(SQL_TSI_DAY, TIMESTAMP '20%d-02-03 04:05:06',"
        + " TIMESTAMP '2030-01-01 00:00:00')",
        "DATEADD('month', 3, DATE '20%d-02-03')",
        "DATEDIFF('day', DATE '20%d-02-03', DATE '2030-01-01')",
        "UNIX_TIMESTAMP(TIMESTAMP '20%d-02-03 04:05:06')",
        "TIMESTAMP(15%d000000)", "DAYNAME(DATE '20%d-02-03')",
        "NEXT_DAY(DATE '20%d-02-03', 'MONDAY')",
        "FROM_TZ(TIMESTAMP '20%d-02-03 04:05:06', '-3:00')",
        "CAST(DATE '20%d-02-03' AS VARCHAR(20) FORMAT 'DD.MM.YYYY')"
    };

    private interface Values {
        List<String> read() throws SQLException;
    }

    /** the values of a thread that it reads from the database */
    private interface Reader {
        Values open(Connection c, int number) throws Exception;
    }

    /**
     * Compares the values of each thread, read again and again, with those
     * read before by one thread alone.
     */
    private void check(boolean isSameDatabase, Reader reader)
            throws Exception {

        final Map<String, String> errors  = new TreeMap<>();
        List<Values>              values  = new ArrayList<>();
        List<Db>                  dbs     = new ArrayList<>();
        List<Running>             threads = new ArrayList<>();
        final int[]               counts  = new int[THREADS];

        for (int i = 0; i < THREADS; i++) {
            if (i == 0 || !isSameDatabase) {
                dbs.add(new Db("MVLOCKS"));
            }

            values.add(reader.open(dbs.get(dbs.size() - 1).connect(), 10 + i));
        }

        List<List<String>> expected = new ArrayList<>();

        for (Values v : values) {
            expected.add(v.read());
        }

        final long end = System.currentTimeMillis() + TIME;

        for (int i = 0; i < THREADS; i++) {
            final int number = i;

            threads.add(start(() -> {
                while (System.currentTimeMillis() < end) {
                    List<String> list = values.get(number).read();

                    counts[number]++;

                    for (int j = 0; j < list.size(); j++) {
                        String value = expected.get(number).get(j);

                        if (!value.equals(list.get(j))) {
                            synchronized (errors) {
                                errors.put("thread " + number + ", value " + j,
                                           value + " but was " + list.get(j));
                            }
                        }
                    }
                }
            }));
        }

        for (Running thread : threads) {
            assertEquals("ok", thread.getState(LIMIT + TIME));
        }

        for (int count : counts) {
            assertTrue(count > 1);
        }

        assertEquals("{}", errors.toString());

        for (Db db : dbs) {
            db.s.execute("SHUTDOWN");
        }
    }

    private void checkBoth(Reader reader) throws Exception {
        check(true, reader);
        check(false, reader);
    }

    /**
     * All functions, each thread with a different one at the same time.
     */
    public void testExpressions() throws Exception {

        checkBoth((c, number) -> {
            Statement st = c.createStatement();

            return () -> {
                List<String> list = new ArrayList<>();

                // constants are calculated when a statement is compiled
                for (int i = 0; i < EXPRESSIONS.length; i++) {
                    String expression =
                        EXPRESSIONS[(i + number * 5) % EXPRESSIONS.length]
                        .replace("%d", "" + number);

                    list.add(expression + " = "
                             + get(st, "SELECT " + expression
                                       + " FROM (VALUES (1), (2)) v(x)"));
                }

                return list;
            };
        });
    }

    /**
     * Values of a table and literals, compiled each time.
     */
    public void testStatements() throws Exception {

        checkBoth((c, number) -> {
            Statement st = c.createStatement();

            st.execute("CREATE TABLE d" + number
                       + "(id INT PRIMARY KEY, d DATE, ts TIMESTAMP,"
                       + " tz TIMESTAMP WITH TIME ZONE, t TIME)");

            for (int i = 0; i < 20; i++) {
                String date = "20" + number + "-01-" + (10 + i);

                st.execute("INSERT INTO d" + number + " VALUES (" + i + ", '"
                           + date + "', '" + date + " 04:05:06', '" + date
                           + " 04:05:06+3:00', '04:05:" + number + "')");
            }

            return () -> {
                List<String> list = new ArrayList<>();

                for (String condition : new String[] {
                    "d >= DATE '20" + number + "-01-15'",
                    "ts < '20" + number + "-01-15 00:00:00'",
                    "ts = TIMESTAMP '20" + number + "-01-15 04:05:06'",
                    "CAST(d AS VARCHAR(20)) = '20" + number + "-01-16'"
                }) {
                    list.add(get(st, "SELECT * FROM d" + number + " WHERE "
                                     + condition + " ORDER BY id"));
                }

                return list;
            };
        });
    }

    /**
     * Values converted by the driver.
     */
    public void testJavaValues() throws Exception {

        checkBoth((c, number) -> {
            PreparedStatement p = c.prepareStatement(
                "SELECT CAST(? AS DATE), CAST(? AS TIMESTAMP), CAST(? AS TIME),"
                + " CAST(? AS TIMESTAMP WITH TIME ZONE) FROM (VALUES (1))");
            Date      d  = Date.valueOf("20" + number + "-02-03");
            Timestamp ts = Timestamp.valueOf("20" + number
                                             + "-02-03 04:05:06");
            Time      t  = Time.valueOf("04:05:" + number);

            return () -> {
                List<String> list = new ArrayList<>();

                p.setDate(1, d);
                p.setTimestamp(2, ts);
                p.setTime(3, t);
                p.setTimestamp(4, ts);

                try (ResultSet r = p.executeQuery()) {
                    r.next();
                    assertEquals(d, r.getDate(1));
                    assertEquals(ts, r.getTimestamp(2));
                    assertEquals(t, r.getTime(3));
                    assertEquals(ts, r.getTimestamp(4));

                    for (int i = 1; i <= 4; i++) {
                        list.add(r.getString(i));
                        list.add(r.getTimestamp(i == 3
                                                ? 2
                                                : i).toString());
                    }
                }

                return list;
            };
        });
    }

    /**
     * The .script file has the right values when it is written while other
     * threads convert dates.
     */
    public void testScript() throws Exception {

        File   dir = File.createTempFile("datetime", "");
        String url = "jdbc:hsqldb:file:" + dir.getPath()
                     + "dir/db;hsqldb.write_delay=true";

        assertTrue(dir.delete());

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            Statement st = c.createStatement();

            st.execute("CREATE MEMORY TABLE t(id INT PRIMARY KEY,"
                       + " ts TIMESTAMP, d DATE)");
            st.execute("INSERT INTO t (SELECT i, TIMESTAMP '2020-01-01"
                       + " 12:34:56', DATE '2019-12-24' FROM"
                       + " UNNEST(SEQUENCE_ARRAY(1, 10000, 1)) u(i))");

            final boolean[] isEnded = new boolean[1];
            List<Running>   threads = new ArrayList<>();

            for (int i = 0; i < 3; i++) {
                final String type = i == 0
                                    ? "TIMESTAMP '2001-01-01 01:01:01'"
                                    : "DATE '2001-01-01'";

                threads.add(start(() -> {
                    Db                db = new Db("LOCKS");
                    PreparedStatement p  = db.connect().prepareStatement(
                        "SELECT CAST(v AS VARCHAR(30)) FROM (SELECT " + type
                        + " FROM UNNEST(SEQUENCE_ARRAY(1, 100, 1))) x(v)");

                    while (!isEnded[0]) {
                        p.executeQuery().close();
                        Thread.yield();
                    }
                }));
            }

            for (int i = 0; i < 5; i++) {
                st.execute("CHECKPOINT");
            }

            isEnded[0] = true;

            for (Running thread : threads) {
                assertEquals("ok", thread.getState(LIMIT));
            }

            // without writing the .script file again
            st.execute("SHUTDOWN IMMEDIATELY");
        }

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            Statement st = c.createStatement();

            assertEquals("10000 2020-01-01 12:34:56.000000 2020-01-01"
                         + " 12:34:56.000000 2019-12-24 2019-12-24",
                         get(st, "SELECT COUNT(*), MIN(ts), MAX(ts), MIN(d),"
                                 + " MAX(d) FROM t"));
            st.execute("SHUTDOWN");
        } finally {
            FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "dir/db");
            new File(dir.getPath() + "dir").delete();
        }
    }
}
