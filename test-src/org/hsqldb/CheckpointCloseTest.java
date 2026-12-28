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
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.hsqldb.lib.FileAccess;
import org.hsqldb.lib.FileUtil;
import org.hsqldb.persist.RandomAccessInterface;
import org.hsqldb.persist.StorageHook;
import org.hsqldb.testbase.ForSubject;

/**
 * The database is closed while an automatic checkpoint is about to start, waits
 * for a transaction, or runs. The two write the same files: the last committed
 * changes were lost, or the database could not be opened any more.
 */
@ForSubject(Database.class)
public class CheckpointCloseTest extends WaitTestCase {

    /** the last one closes the last connection, with shutdown=true */
    private static final String[] WAYS = {
        "SHUTDOWN", "SHUTDOWN IMMEDIATELY", "SHUTDOWN COMPACT",
        "SHUTDOWN SCRIPT", null
    };

    /** each checkpoint is a defrag with the last two */
    private static final String[][] SETTINGS = {
        {}, { "SET FILES DEFRAG 1" },
        { "SET FILES SPACE TRUE", "SET FILES DEFRAG 1" }
    };

    private static final int PARALLEL = 8;
    private static final int ROUNDS   = 3;

    /** the longest time to wait for a step of another thread */
    private static final int PAUSE = 150;

    /** more than the operations with files that a checkpoint does */
    private static final int OPERATIONS = 28;

    /** Each part of a test has its own database. */
    private static class FileDb {

        final String dir;
        final String url;

        FileDb(String mode, String... settings) throws Exception {

            dir = Files.createTempDirectory("hsqldb-close").toString();
            url = "jdbc:hsqldb:file:" + dir.replace('\\', '/')
                  + "/db;hsqldb.write_delay=true;shutdown=true;hsqldb.tx="
                  + mode.toLowerCase(Locale.ROOT);

            try (Connection c = connect(); Statement st = c.createStatement()) {
                for (String setting : settings) {
                    st.execute(setting);
                }

                st.execute("CREATE CACHED TABLE t(id INT PRIMARY KEY,"
                           + " v INT, s VARCHAR(200))");
                st.execute("CREATE TABLE m(v INT)");
                st.execute("CREATE TABLE lock(v INT)");
                st.execute("INSERT INTO m VALUES 0");
                st.execute("INSERT INTO lock VALUES 0");
                st.execute("INSERT INTO t SELECT x, 0, REPEAT('x', 200)"
                           + " FROM UNNEST(SEQUENCE_ARRAY(1, 300, 1)) a(x)");
            }
        }

        Connection connect() throws SQLException {
            return DriverManager.getConnection(url, "SA", "");
        }

        /** Changes all rows in one transaction, some get a new position. */
        void change(Connection c, int value) throws SQLException {

            try (Statement st = c.createStatement()) {
                c.setAutoCommit(false);
                st.execute("DELETE FROM t WHERE MOD(id, 3) = 0");
                st.execute("UPDATE t SET v = " + value);
                st.execute("INSERT INTO t SELECT x, " + value
                           + ", REPEAT('y', 200) FROM"
                           + " UNNEST(SEQUENCE_ARRAY(3, 300, 3)) a(x)");
                st.execute("UPDATE m SET v = " + value);
                c.commit();
                c.setAutoCommit(true);
            }
        }

        void check(Connection c, String message, int value)
                throws SQLException {

            try (Statement st = c.createStatement()) {
                assertEquals(
                    message,
                    "300 " + value + " " + value + " " + value + " 0",
                    get(
                        st,
                        "SELECT COUNT(*), MIN(v), MAX(v), (SELECT v FROM m),"
                        + " (SELECT v FROM lock) FROM t"));
            }
        }

        void drop() {
            FileUtil.deleteOrRenameDatabaseFiles(dir + "/db");
            new File(dir).delete();
        }
    }

    private static void close(
            Connection c,
            String way)
            throws SQLException {

        if (way != null) {
            try (Statement st = c.createStatement()) {
                st.execute(way);
            }
        }

        c.close();
    }

    private interface Part {
        void run(FileDb file, String message) throws Exception;
    }

    private static void add(
            Map<String, Action> actions,
            String message,
            String mode,
            String[] settings,
            Part part) {

        actions.put(message, () -> {
            FileDb file = new FileDb(mode, settings);

            try {
                part.run(file, message);
            } finally {
                file.drop();
            }
        });
    }

    /** All ways in all modes, and each way with all settings. */
    private static void addAll(Map<String, Action> actions, WayPart part) {

        for (int i = 0; i < MODES.length; i++) {
            for (int k = 0; k < WAYS.length; k++) {
                String way = WAYS[k];
                int    n   = (i + k) % SETTINGS.length;

                add(
                    actions,
                    MODES[i] + ", " + way + ", " + n,
                    MODES[i],
                    SETTINGS[n],
                    (file, message) -> part.run(file, message, way));
            }
        }
    }

    private interface WayPart {
        void run(FileDb file, String message, String way) throws Exception;
    }

    /**
     * The checkpoint waits for the transaction of a session. The transaction
     * is rolled back when the database is closed.
     */
    public void testWaitingCheckpoint() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        addAll(actions, (file, message, way) -> {
            for (int i = 1; i <= ROUNDS; i++) {
                Connection c     = file.connect();
                Connection other = file.connect();

                file.check(c, message + ", " + i, i - 1);
                file.change(c, i);
                other.setAutoCommit(false);
                other.createStatement()
                     .execute("UPDATE lock SET v = " + i);
                findSession(c).database.requestCheckpoint();

                // the checkpoint starts to wait, or not, before the close
                Thread.sleep(i % 3 * 10);

                if (way == null) {
                    c.close();

                    c = other;
                }

                final Connection last = c;

                WaitTestCase.check(
                    message,
                    "ok",
                    new Running(() -> close(last, way)));
            }

            try (Connection c = file.connect()) {
                file.check(c, message, ROUNDS);
            }
        });
        runAll(PARALLEL, actions);
    }

    /**
     * The thread of the checkpoint starts late, when the close has already
     * begun to write its files. The checkpoint gets as far as one of its
     * operations with a file, the close ends, and the checkpoint goes on.
     */
    public void testLateCheckpoint() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();
        LateHook            hook    = new LateHook();

        for (String way : WAYS) {

            // it writes no files
            if ("SHUTDOWN IMMEDIATELY".equals(way)) {
                continue;
            }

            for (int i = 0; i < 2; i++) {
                for (int k = 0; k < 4; k++) {
                    final int first = k + 1;

                    add(
                        actions,
                        way + ", " + i + ", " + k,
                        MODES[(i + k) % MODES.length],
                        SETTINGS[i],
                        (file, message) -> {
                            for (int n = first, v = 1; n <= OPERATIONS;
                                    n += 4, v++) {
                                checkLate(
                                    file, message + ", " + n, way, n, v,
                                    hook);
                            }
                        });
                }
            }
        }

        StorageHook.set(hook);

        try {
            runAll(PARALLEL, actions);
        } finally {
            StorageHook.set(null);
        }
    }

    private static void checkLate(
            FileDb file,
            String message,
            String way,
            int operation,
            int value,
            LateHook hook)
            throws Exception {

        Connection c = file.connect();

        file.check(c, message, value - 1);
        file.change(c, value);

        Database database = findSession(c).database;
        Late     late     = new Late(database, operation);

        hook.threads.put(late.thread, late);

        database.txManager = late.wrap(database.txManager);

        try {
            check(message, "ok", new Running(() -> {
                late.closeThread = Thread.currentThread();

                close(c, way);
            }));
        } finally {
            late.isClosed.countDown();
        }

        assertTrue(message, late.isStarted);
        late.thread.join(LIMIT);
        assertFalse(message, late.thread.isAlive());
        hook.threads.remove(late.thread);

        try (Connection d = file.connect()) {
            file.check(d, message, value);
        }
    }

    /** A thread that starts a checkpoint in the middle of a close. */
    private static class Late {

        final Thread         thread;
        final CountDownLatch isReached = new CountDownLatch(1);
        final CountDownLatch isClosed  = new CountDownLatch(1);
        private int          left;
        volatile Thread      closeThread;
        volatile boolean     isStarted;

        Late(Database database, int operation) {

            Runnable runner = database.checkpointRunner;

            left   = operation;
            thread = new Thread(() -> {
                try {
                    runner.run();
                } finally {
                    isReached.countDown();
                }
            });

            thread.setDaemon(true);
        }

        /**
         * The close asks for this number after it has waited for a checkpoint
         * that runs, and before it closes the log.
         */
        TransactionManager wrap(TransactionManager manager) {

            return proxy(TransactionManager.class, manager, method -> {
                if (method.equals("getSystemChangeNumber")
                        && Thread.currentThread() == closeThread
                        && isLogClosed()) {
                    closeThread = null;
                    isStarted   = true;

                    thread.start();
                    isReached.await(PAUSE, TimeUnit.MILLISECONDS);
                }
            });
        }

        private static boolean isLogClosed() {

            for (StackTraceElement line :
                    Thread.currentThread().getStackTrace()) {
                if (line.getClassName().equals("org.hsqldb.persist.Log")
                        && line.getMethodName().equals("close")) {
                    return true;
                }
            }

            return false;
        }

        /** Before an operation of the checkpoint. */
        void count() throws InterruptedException {

            if (--left == 0) {
                isReached.countDown();

                // the close may wait for the checkpoint
                isClosed.await(PAUSE, TimeUnit.MILLISECONDS);
            }
        }
    }

    private interface Before {
        void call(String method) throws InterruptedException;
    }

    private static <T> T proxy(Class<T> type, T object, Before before) {

        return type.cast(
            Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{ type },
                (proxy, method, args) -> {
                    before.call(method.getName());

                    try {
                        return method.invoke(object, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                }));
    }

    /** Counts the operations with files of the late checkpoints. */
    private static class LateHook implements StorageHook {

        final Map<Thread, Late> threads = new ConcurrentHashMap<>();

        public FileAccess wrap(Database database, FileAccess access) {

            return proxy(FileAccess.class, access, method -> {
                Late late = threads.get(Thread.currentThread());

                if (late != null) {
                    late.count();
                }
            });
        }

        public RandomAccessInterface wrap(
                Database database,
                String fileName,
                RandomAccessInterface file) {
            return file;
        }
    }

    /**
     * The session of the checkpoint gets its locks when the last transaction
     * is rolled back, just before it is closed itself.
     */
    public void testSessionOfCheckpoint() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (int i = 0; i < 2 * PARALLEL; i++) {
            String mode = MODES[i % MODES.length];

            add(actions, mode + " " + i, mode, SETTINGS[0], (file, message) -> {
                for (int k = 0; k < 8; k++) {
                    Connection c     = file.connect();
                    Connection other = file.connect();

                    other.setAutoCommit(false);
                    other.createStatement()
                         .execute("UPDATE lock SET v = 1");
                    findSession(c).database.requestCheckpoint();
                    Thread.sleep(k % 3 * 5);
                    WaitTestCase.check(
                        message + ", " + k,
                        "ok",
                        new Running(() -> close(c, "SHUTDOWN")));
                }

                try (Connection c = file.connect()) {
                    file.check(c, message, 0);
                }
            });
        }

        runAll(PARALLEL, actions);
    }

    /** The checkpoint is started by the size of the log, as in a program. */
    public void testLogSize() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        for (int i = 0; i < MODES.length; i++) {
            add(
                actions,
                MODES[i],
                MODES[i],
                SETTINGS[i],
                CheckpointCloseTest::checkLogSize);
        }

        runAll(PARALLEL, actions);
    }

    private static void checkLogSize(
            FileDb file,
            String message)
            throws SQLException {

        try (Connection c = file.connect()) {
            c.createStatement().execute("SET FILES LOG SIZE 1");
            c.createStatement()
             .execute("CREATE CACHED TABLE big(id INT, s VARCHAR(2000))");
        }

        for (int i = 1; i <= ROUNDS; i++) {
            Connection c = file.connect();

            file.check(c, message + ", " + i, i - 1);
            c.setAutoCommit(false);
            c.createStatement().execute("DELETE FROM big");

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO big VALUES (?, REPEAT('z', 2000))")) {
                for (int k = 0; k < 700; k++) {
                    ps.setInt(1, i);
                    ps.execute();
                }
            }

            file.change(c, i);
            close(c, i % 2 == 0
                     ? null
                     : "SHUTDOWN");

            try (Connection d = file.connect()) {
                assertEquals(
                    message + ", " + i,
                    "700 " + i + " " + i,
                    get(
                        d.createStatement(),
                        "SELECT COUNT(*), MIN(id), MAX(id) FROM big"));
            }
        }
    }

    /**
     * All databases use the same thread for their checkpoints. A checkpoint of
     * another database waits there for a transaction, so that the requested one
     * cannot start; the close does not wait for it.
     */
    public void testCheckpointOfOtherDatabase() throws Exception {

        FileDb     other   = new FileDb("LOCKS");
        Connection writer  = other.connect();
        Connection request = other.connect();

        try {
            other.change(request, 1);
            writer.setAutoCommit(false);
            writer.createStatement().execute("UPDATE lock SET v = 5");
            findSession(request).database.requestCheckpoint();
            Thread.sleep(STARTED);

            for (int i = 0; i < WAYS.length; i++) {
                String way  = WAYS[i];
                FileDb file = new FileDb(MODES[i % MODES.length]);

                try {
                    Connection c = file.connect();

                    file.change(c, 1);
                    findSession(c).database.requestCheckpoint();
                    check(way, "ok", start(() -> close(c, way)));

                    try (Connection d = file.connect()) {
                        file.check(d, way, 1);
                    }
                } finally {
                    file.drop();
                }
            }

            writer.rollback();
            other.change(request, 2);
            writer.close();
            request.close();

            try (Connection c = other.connect()) {
                other.check(c, "other database", 2);
            }
        } finally {
            writer.close();
            request.close();
            other.drop();
        }
    }

    /** Nothing of a closed database writes to its files. */
    public void testFilesAfterClose() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        addAll(actions, (file, message, way) -> {
            Connection c        = file.connect();
            Connection other    = file.connect();
            Database   database = findSession(c).database;

            file.change(c, 1);
            other.setAutoCommit(false);
            other.createStatement().execute("UPDATE lock SET v = 1");
            database.requestCheckpoint();
            Thread.sleep(10);

            if (way == null) {
                other.close();
            }

            close(c, way);

            // the session of the checkpoint can be the last one
            for (int i = 0; i < LIMIT && !database.isShutdown(); i++) {
                Thread.sleep(1);
            }

            String files = getFiles(file);

            database.requestCheckpoint();
            Thread.sleep(300);
            assertEquals(message, files, getFiles(file));

            try (Connection d = file.connect()) {
                file.check(d, message, 1);
            }
        });
        runAll(PARALLEL, actions);
    }

    private static String getFiles(FileDb file) throws IOException {

        StringBuilder sb    = new StringBuilder();
        File[]        files = new File(file.dir).listFiles();

        Arrays.sort(files);

        for (File f : files) {
            sb.append(f.getName()).append(' ').append(f.length()).append(' ');
            sb.append(f.lastModified()).append('\n');
        }

        return sb.toString();
    }

    /**
     * The checkpoint by the size of the log still works after a database was
     * closed and opened again, and after a SHUTDOWN COMPACT, that opens the
     * database itself.
     */
    public void testCheckpointAfterReopen() throws Exception {

        Map<String, Action> actions = new LinkedHashMap<>();

        addAll(actions, (file, message, way) -> {
            Connection c = file.connect();

            file.change(c, 1);
            close(c, way);

            try (Connection d = file.connect()) {
                file.check(d, message, 1);
                file.change(d, 2);

                File log   = new File(file.dir, "db.log");
                long limit = System.currentTimeMillis() + LIMIT;

                assertTrue(message, log.length() > 0);
                findSession(d).database.requestCheckpoint();

                while (log.length() > 0
                        && System.currentTimeMillis() < limit) {
                    Thread.sleep(5);
                }

                assertEquals(message, 0, log.length());
                file.check(d, message, 2);
            }
        });
        runAll(PARALLEL, actions);
    }
}
