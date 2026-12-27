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
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

/**
 * SHUTDOWN while other sessions wait for each other or execute statements. It
 * ends in each case, and each change that was reported as committed is stored.
 */
@ForSubject(SessionManager.class)
public class ShutdownWaitTest extends WaitTestCase {

    private static final String[] WAYS = {
        "SHUTDOWN", "SHUTDOWN IMMEDIATELY", "SHUTDOWN COMPACT",
        "SHUTDOWN SCRIPT"
    };

    private static final String LONG =
        "INSERT INTO o SELECT COUNT(*) FROM big a, big b, big c"
        + " WHERE a.i < b.i AND b.i < c.i";

    private static final int PARALLEL = 8;

    /** Each part of a test has its own database. */
    private static class FileDb {

        final String dir;
        final String url;

        FileDb() throws IOException {
            dir = Files.createTempDirectory("hsqldb-shutdown").toString();
            url = "jdbc:hsqldb:file:" + dir.replace('\\', '/') + "/db";
        }

        Connection connect() throws SQLException {
            return DriverManager.getConnection(url, "SA", "");
        }

        Connection create(String mode) throws SQLException {

            Connection c  = DriverManager.getConnection(
                url + ";hsqldb.write_delay=true;hsqldb.tx="
                + mode.toLowerCase(Locale.ROOT),
                "SA",
                "");
            Statement  st = c.createStatement();

            st.execute("CREATE TABLE t(id INT PRIMARY KEY, v INT)");
            st.execute("INSERT INTO t VALUES (1, 0), (2, 0)");
            st.execute("CREATE CACHED TABLE o(id INT)");
            st.execute("CREATE TABLE big(i INT)");
            st.execute("INSERT INTO big SELECT x FROM"
                       + " UNNEST(SEQUENCE_ARRAY(1, 160, 1)) a(x)");
            st.execute("CREATE PROCEDURE endless() MODIFIES SQL DATA BEGIN"
                       + " ATOMIC DECLARE i INT DEFAULT 1; UPDATE t SET v = v"
                       + " + 1; WHILE i > 0 DO SET i = MOD(i, 9) + 1;"
                       + " END WHILE; END");

            return c;
        }

        void drop() {
            FileUtil.deleteOrRenameDatabaseFiles(dir + "/db");
            new File(dir).delete();
        }
    }

    private static Running run(
            final Statement st,
            final String sql)
            throws SQLException {
        return new Running(st.getConnection(), () -> st.execute(sql));
    }

    private interface Part {
        void run(FileDb file, String message) throws Exception;
    }

    private static void add(
            Map<String, Action> actions,
            String message,
            Part part) {

        actions.put(message, () -> {
            FileDb file = new FileDb();

            try {
                part.run(file, message);
            } finally {
                file.drop();
            }
        });
    }

    private static void checkStored(
            FileDb file,
            String message,
            String values,
            String rows)
            throws SQLException {

        Connection c  = file.connect();
        Statement  st = c.createStatement();

        assertEquals(message, values, get(st, "SELECT v FROM t ORDER BY id"));
        assertEquals(message, rows, get(st, "SELECT id FROM o ORDER BY id"));
        st.execute("UPDATE t SET v = 0");
        st.execute("SHUTDOWN");
    }

    /**
     * A session has changed a table and does nothing, another one waits for
     * it.
     */
    public void testWaiting() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            for (String way : WAYS) {
                for (int who = 0; who < 3; who++) {
                    for (int k = 0; k < 4; k++) {
                        final int whoN = who;
                        final int kN   = k;

                        add(
                            actions,
                            mode + ", " + way + ", " + who + ", " + k,
                            (file, message) -> checkWaiting(
                                file, message, mode, way, whoN, kN));
                    }
                }
            }
        }

        runAll(PARALLEL, actions);
    }

    private static void checkWaiting(
            FileDb file,
            String message,
            String mode,
            String way,
            int who,
            int k)
            throws Exception {

        boolean isAutoCommit = k % 2 == 0;

        // the sessions are closed in this order
        boolean isWaitingFirst = k < 2;

        Connection   first   = file.create(mode);
        Connection   second  = file.connect();
        Connection   waiting = isWaitingFirst
                               ? first
                               : second;
        Connection   idle    = isWaitingFirst
                               ? second
                               : first;
        Statement    sw      = waiting.createStatement();
        Statement    si      = idle.createStatement();
        Connection[] list    = { idle, file.connect(), null };

        idle.setAutoCommit(false);
        si.execute("UPDATE t SET v = 5");
        waiting.setAutoCommit(isAutoCommit);

        if (!isAutoCommit) {
            sw.execute("INSERT INTO o VALUES (1)");
        }

        Running running = run(sw, "UPDATE t SET v = v + 1");

        assertTrue(message, running.runs());

        // a new session, or the one the other waits for
        Connection admin = who == 2
                           ? file.connect()
                           : list[who];

        check(message, "ok", run(admin.createStatement(), way));

        boolean isEnded = checkEnded(message, way, running);

        checkClosed(message, waiting, isAutoCommit);
        checkClosed(message, idle, false);
        checkStored(file, message, isAutoCommit && !isEnded
                                   ? "1 1"
                                   : "0 0", "");
    }

    /** Returns true if the waiting statement was aborted. */
    private static boolean checkEnded(
            String message,
            String way,
            Running running)
            throws Exception {

        // it may end after the lock has been released
        String  state   = running.getState(LIMIT);
        boolean isEnded = way.equals("SHUTDOWN IMMEDIATELY")
                          && "40001".equals(state);

        assertEquals(message, isEnded
                              ? "40001"
                              : "ok", state);

        return isEnded;
    }

    private static void checkClosed(
            String message,
            Connection c,
            boolean isStored)
            throws SQLException {

        String state = "ok";

        try {
            c.commit();
        } catch (SQLException e) {
            state = e.getSQLState();
        }

        // an aborted statement has been reported
        if (isStored) {
            assertEquals(message, "ok", state);
        } else {
            assertTrue(message + " " + state,
                       state.equals("08503") || state.equals("ok"));
        }

        try {
            c.createStatement().execute("VALUES 1");
            fail(message);
        } catch (SQLException e) {
            assertEquals(message, "08503", e.getSQLState());
        }

        c.close();
    }

    /**
     * Each session waits for the next one.
     */
    public void testChain() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            for (String way : WAYS) {
                for (boolean isReversed : new boolean[]{ false, true }) {
                    add(
                        actions,
                        mode + ", " + way + ", " + isReversed,
                        (file, message) -> checkChain(
                            file, message, mode, way, isReversed));
                }
            }
        }

        runAll(PARALLEL, actions);
    }

    private static void checkChain(
            FileDb file,
            String message,
            String mode,
            String way,
            boolean isReversed)
            throws Exception {

        final int    count   = 6;
        Connection   admin   = file.create(mode);
        Connection[] list    = new Connection[count];
        Statement[]  st      = new Statement[count];
        Running[]    running = new Running[count];
        Statement    s       = admin.createStatement();

        for (int i = 0; i < count; i++) {
            list[i] = file.connect();
            st[i]   = list[i].createStatement();

            list[i].setAutoCommit(false);
            s.execute("CREATE TABLE c" + i + "(id INT)");
            s.execute("INSERT INTO c" + i + " VALUES (1)");
        }

        for (int i = 0; i < count; i++) {
            int n = isReversed
                    ? count - 1 - i
                    : i;

            st[n].execute("UPDATE c" + i + " SET id = 2");
        }

        // the last one does not wait
        for (int i = 0; i < count - 1; i++) {
            int n = isReversed
                    ? count - 1 - i
                    : i;

            running[i] = run(st[n], "UPDATE c" + (i + 1) + " SET id = 3");
        }

        for (int i = 0; i < count - 1; i++) {
            assertTrue(message, running[i].runs());
        }

        check(message, "ok", run(s, way));

        for (int i = 0; i < count - 1; i++) {
            checkEnded(message, way, running[i]);
        }

        // no transaction was committed
        Connection c  = file.connect();
        Statement  sc = c.createStatement();

        for (int i = 0; i < count; i++) {
            assertEquals(message, "1",
                         get(sc, "SELECT id FROM c" + i));
        }

        sc.execute("SHUTDOWN");
    }

    /**
     * SHUTDOWN waits for the end of a statement, SHUTDOWN IMMEDIATELY aborts
     * it.
     */
    public void testExecuting() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            for (boolean isAutoCommit : new boolean[]{ true, false }) {
                for (String way : WAYS) {
                    add(
                        actions,
                        mode + ", " + way + ", " + isAutoCommit,
                        (file, message) -> checkExecuting(
                            file, message, mode, way, isAutoCommit));
                }
            }
        }

        runAll(PARALLEL, actions);
    }

    private static void checkExecuting(
            FileDb file,
            String message,
            String mode,
            String way,
            boolean isAutoCommit)
            throws Exception {

        boolean    isEnded = way.equals("SHUTDOWN IMMEDIATELY");
        Connection admin   = file.create(mode);
        Connection b       = file.connect();

        b.setAutoCommit(isAutoCommit);

        Running running = run(b.createStatement(), isEnded
                                                   ? "CALL endless()"
                                                   : LONG);

        assertTrue(message, running.runs());
        check(message, "ok", run(admin.createStatement(), way));
        check(message, isEnded
                       ? "40001"
                       : "ok", running);
        checkStored(file, message, "0 0", isAutoCommit && !isEnded
                                          ? "669920"
                                          : "");
    }

    /**
     * A statement that changes the schema waits for a transaction.
     */
    public void testSchemaChange() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            for (String way : WAYS) {
                add(
                    actions,
                    mode + ", " + way,
                    (file, message) -> checkSchemaChange(
                        file, message, mode, way));
            }
        }

        runAll(PARALLEL, actions);
    }

    private static void checkSchemaChange(
            FileDb file,
            String message,
            String mode,
            String way)
            throws Exception {

        Connection admin = file.create(mode);
        Connection a     = file.connect();
        Connection b     = file.connect();

        a.setAutoCommit(false);
        a.createStatement().execute("INSERT INTO o VALUES (1)");

        Running running = run(b.createStatement(),
                              "ALTER TABLE o ADD COLUMN c INT");

        assertTrue(message, running.runs());
        check(message, "ok", run(admin.createStatement(), way));

        boolean    isEnded = checkEnded(message, way, running);
        Connection c       = file.connect();
        Statement  sc      = c.createStatement();

        assertEquals(
            message,
            isEnded
            ? "1"
            : "2",
            get(sc, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS"
                + " WHERE TABLE_NAME = 'O'"));
        sc.execute("SHUTDOWN");
        checkStored(file, message, "0 0", "");
    }

    /**
     * The database is closed while many sessions change it. A commit that has
     * returned is stored as a whole, one that has failed is not.
     */
    public void testUnderLoad() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (String mode : MODES) {
            for (String way : WAYS) {
                for (int round = 0; round < 3; round++) {
                    final int roundN = round;

                    add(
                        actions,
                        mode + ", " + way + ", " + round,
                        (file, message) -> checkUnderLoad(
                            file, message, mode, way, roundN));
                }
            }
        }

        runAll(PARALLEL, actions);
    }

    private static void checkUnderLoad(
            FileDb file,
            String message,
            String mode,
            String way,
            int round)
            throws Exception {

        final int     sessions = 6;
        Connection    admin    = file.create(mode);
        AtomicInteger commits  = new AtomicInteger();
        AtomicInteger errors   = new AtomicInteger();
        Running[]     workers  = new Running[sessions];

        for (int i = 0; i < sessions; i++) {
            final int  n = i;
            Connection c = file.connect();

            workers[i] = new Running(
                () -> work(c, n, commits, errors));
        }

        Thread.sleep(100 + 50 * round);
        check(message, "ok", run(admin.createStatement(), way));

        for (Running worker : workers) {
            check(message, "ok", worker);
        }

        Connection c  = file.connect();
        Statement  sc = c.createStatement();

        assertEquals(message, "0", get(sc, "SELECT SUM(v) FROM t"));
        assertEquals(message, String.valueOf(commits),
                     get(sc, "SELECT COUNT(*) FROM o"));
        sc.execute("SHUTDOWN");
    }

    private static void work(
            Connection c,
            int n,
            AtomicInteger commits,
            AtomicInteger errors)
            throws Exception {

        Random    random = new Random(n);
        Statement st     = c.createStatement();

        c.setAutoCommit(false);

        while (true) {
            try {
                int id = random.nextInt(2) + 1;

                st.execute("UPDATE t SET v = v - 1 WHERE id = " + id);
                st.execute("INSERT INTO o VALUES (" + n + ")");
                st.execute("UPDATE t SET v = v + 1 WHERE id = " + (3 - id));
                c.commit();
                commits.incrementAndGet();
            } catch (SQLException e) {
                String state = e.getSQLState();

                if (state.equals("08503")) {
                    return;
                }

                // a deadlock in MVCC or an aborted statement
                if (!state.equals("40001")) {
                    throw e;
                }

                c.rollback();
                errors.incrementAndGet();
            }
        }
    }
}
