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



package org.hsqldb.persist;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.hsqldb.Database;
import org.hsqldb.Row;
import org.hsqldb.RowAVL;
import org.hsqldb.Session;
import org.hsqldb.Table;
import org.hsqldb.index.Index;
import org.hsqldb.index.IndexTreeCheck;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.navigator.RowIterator;
import org.hsqldb.persist.PowerLossRecorder.Op;
import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.Type;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * Tests the statements that write a CACHED table again with other columns or
 * indexes: ALTER TABLE ADD, DROP and ALTER COLUMN, ADD CONSTRAINT, CREATE and
 * DROP INDEX. They copy the rows together with the nodes of the indexes that
 * stay the same, and build only the other indexes.<p>
 *
 * The same statements are executed on a MEMORY table, whose rows are always
 * inserted into all the indexes one by one. Both tables must have the same
 * rows, and all rows must be in each index in the right order.
 */
@ForSubject(RowStoreAVLDisk.class)
public class TableRewriteTest extends TestCase {

    static final String small =
        ";hsqldb.cache_rows=100;hsqldb.cache_size=100";
    static final String[] indexes = {
        "N", "S", "N, S", "D", "S, N", "L", "B, N"
    };
    private final long    maxKeyMemory = RowStoreAVLDisk.maxKeyMemory;
    private File          dir;
    private int           databases;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-rewrite").toFile();
    }

    protected void tearDown() throws Exception {

        RowStoreAVLDisk.maxKeyMemory = maxKeyMemory;

        StorageHook.set(null);
        deleteRecursively(dir);
    }

    public void testRandomLocks() throws Exception {
        randomChanges(";hsqldb.tx=locks" + small, 1, 40);
    }

    public void testRandomMvlocks() throws Exception {
        randomChanges(";hsqldb.tx=mvlocks" + small, 2, 40);
    }

    public void testRandomMvcc() throws Exception {
        randomChanges(";hsqldb.tx=mvcc" + small, 3, 40);
    }

    /** row pointers of more than 32 bits have another format */
    public void testRandomLargeData() throws Exception {
        randomChanges(";hsqldb.large_data=true" + small, 4, 40);
    }

    /** each table has its own blocks of the .data file */
    public void testRandomTableSpaces() throws Exception {
        randomChanges(";hsqldb.files_space=true" + small, 5, 40);
    }

    public void testRandomEncrypted() throws Exception {
        randomChanges(";crypt_key=604a6105889da65326bf35790a923932"
                      + ";crypt_type=AES" + small, 6, 40);
    }

    public void testRandomDefaultCache() throws Exception {
        randomChanges("", 7, 40);
    }

    /**
     * Executes the same random statements on a CACHED and on a MEMORY table
     * and compares the tables after each change of the table definition.
     */
    private void randomChanges(String properties, long seed,
                               int count) throws Exception {

        Random       random  = new Random(seed);
        Random       memory  = new Random(seed);
        String       url     = newUrl(properties);
        List<String> log     = new ArrayList<>();
        List<String> added   = new ArrayList<>();
        List<String> indexed = new ArrayList<>();
        int          copied  = 0;
        int          built   = 0;
        int          insert  = 0;
        int          nextId  = 0;
        int          names   = 0;
        Connection   c       = DriverManager.getConnection(url, "SA", "");

        try {
            for (String table : new String[] {
                "C", "M"
            }) {
                execute(c, "CREATE " + (table.equals("C") ? "CACHED"
                                                          : "MEMORY") + " TABLE "
                           + table + "(ID INT GENERATED BY DEFAULT AS IDENTITY"
                           + " PRIMARY KEY, N INT, S VARCHAR(30),"
                           + " D DECIMAL(12,4), B BOOLEAN, L VARCHAR(5000),"
                           + " X INT)");

                for (int i = 0; i < indexes.length; i++) {
                    execute(c, "CREATE INDEX " + table + "_I" + i + " ON "
                               + table + "(" + indexes[i] + ")");
                }
            }

            nextId = insertRows(c, random, nextId, 400);

            for (int i = 0; i < count; i++) {
                String  sql   = null;
                boolean fails = false;

                switch (random.nextInt(12)) {

                    case 0 :
                    case 1 : {
                        String name = "A" + names++;
                        String[] types = {
                            "INT", "INT DEFAULT -7", "BIGINT DEFAULT 5 NOT NULL",
                            "VARCHAR(100) DEFAULT 'a longer default value'",
                            "BOOLEAN DEFAULT FALSE", "DECIMAL(10,2) DEFAULT 1.5",
                            "DATE DEFAULT DATE '2026-12-25'",
                            "INT GENERATED ALWAYS AS (N * 2)"
                        };
                        String before = random.nextBoolean() ? " BEFORE X"
                                                             : "";

                        sql = "ALTER TABLE $ ADD COLUMN " + name + " "
                              + types[random.nextInt(types.length)] + before;

                        added.add(name);
                        break;
                    }
                    case 2 : {
                        String first  = "A" + names++;
                        String second = "A" + names++;

                        sql = "ALTER TABLE $ ADD (" + first + " INT, " + second
                              + " VARCHAR(10) DEFAULT 'x' NOT NULL)";

                        added.add(first);
                        added.add(second);
                        break;
                    }
                    case 3 :
                        if (!added.isEmpty()) {
                            sql = "ALTER TABLE $ DROP COLUMN "
                                  + added.remove(random.nextInt(added.size()))
                                  + " CASCADE";
                        }
                        break;

                    case 4 :
                    case 5 : {
                        String name   = "J" + names++;
                        String column = added.isEmpty() || random.nextBoolean()
                                        ? "X"
                                        : added.get(
                                            random.nextInt(added.size()));

                        sql = "CREATE INDEX $_" + name + " ON $(" + column
                              + (random.nextBoolean() ? ", ID)"
                                                      : ")");

                        indexed.add(name);
                        break;
                    }
                    case 6 :
                        if (!indexed.isEmpty()) {
                            sql = "DROP INDEX $_"
                                  + indexed.remove(
                                      random.nextInt(indexed.size()))
                                  + " IF EXISTS";
                        }
                        break;

                    case 7 :
                        sql = "ALTER TABLE $ ALTER COLUMN X SET DATA TYPE "
                              + (random.nextBoolean() ? "BIGINT"
                                                      : "VARCHAR(20)");
                        break;

                    case 8 :

                        // N has equal values
                        sql   = "ALTER TABLE $ ADD CONSTRAINT $_U" + names++
                                + " UNIQUE(N)";
                        fails = true;
                        break;

                    case 9 :
                        execute(c, "CHECKPOINT"
                                   + (random.nextBoolean() ? " DEFRAG"
                                                           : ""));
                        break;

                    case 10 : {

                        // the log is replayed, or the .data file is read
                        execute(c, random.nextBoolean()
                                   ? "SHUTDOWN IMMEDIATELY"
                                   : "SHUTDOWN");
                        c.close();

                        c = DriverManager.getConnection(url, "SA", "");

                        log.add("reopened");
                        compareTables(c, log);
                        break;
                    }
                    default :
                        sql = "ALTER TABLE $ ADD CONSTRAINT $_K" + names++
                              + " UNIQUE(ID, N)";
                }

                if (sql != null) {
                    log.add(sql);

                    // enough memory for the keys of new indexes, enough for
                    // keys sorted in several runs, or not enough
                    long[] sizes = {
                        maxKeyMemory, 80000, 5000
                    };

                    RowStoreAVLDisk.maxKeyMemory =
                        sizes[memory.nextInt(sizes.length)];

                    // a statement can fail, but then for both tables
                    RowStoreAVLDisk before = store(c, "C");
                    String cached = tryExecute(c, sql.replace("$", "C"));
                    String other = tryExecute(c, sql.replace("$", "M"));

                    assertEquals(log.toString(), other, cached);

                    if (fails) {
                        assertFalse(log.toString(), cached.isEmpty());
                    }

                    compareTables(c, log);

                    RowStoreAVLDisk store = store(c, "C");

                    if (store != before && store.copiedIndexCount > 0) {
                        copied += store.copiedIndexCount;
                        built  += store.builtIndexCount;
                        insert += store.indexList.length
                                  - store.copiedIndexCount
                                  - store.builtIndexCount;
                    }
                }

                nextId = insertRows(c, random, nextId, random.nextInt(30));

                changeRows(c, random, nextId);
            }

            compareTables(c, log);
            execute(c, "SHUTDOWN");
        } finally {
            c.close();
        }

        c = DriverManager.getConnection(url, "SA", "");

        try {
            log.add("reopened at the end");
            compareTables(c, log);
            execute(c, "SHUTDOWN");
        } finally {
            c.close();
        }

        assertTrue("indexes copied: " + copied + " built: " + built
                   + " inserted: " + insert,
                   copied > 40 && built > 0 && insert > 0);
    }

    private static int insertRows(Connection c, Random random, int nextId,
                                  int count) throws SQLException {

        c.setAutoCommit(false);

        for (int i = 0; i < count; i++) {
            int    id     = nextId++;
            String n      = random.nextInt(5) == 0 ? "NULL"
                                                   : "" + random.nextInt(20);
            String s      = random.nextInt(5) == 0 ? "NULL"
                                                   : "'s" + random.nextInt(30)
                                                     + "'";
            String d      = random.nextInt(50) + "." + random.nextInt(9999);
            String b      = random.nextInt(3) == 0 ? "NULL"
                                                   : "" + random.nextBoolean();
            int    length = random.nextInt(20) == 0 ? 4000
                                                    : random.nextInt(60);
            String l      = "REPEAT('" + (char) ('a' + random.nextInt(3))
                            + "', " + length + ")";
            String x      = random.nextInt(3) == 0 ? "NULL"
                                                   : "" + random.nextInt(100);

            for (String table : new String[] {
                "C", "M"
            }) {
                execute(c, "INSERT INTO " + table
                           + " (ID, N, S, D, B, L, X) VALUES (" + id + ", " + n
                           + ", " + s + ", " + d + ", " + b + ", " + l + ", "
                           + x + ")");
            }
        }

        c.commit();
        c.setAutoCommit(true);

        return nextId;
    }

    /**
     * Leaves holes in the .data file and rows in it in another order than in
     * the primary key. Only the space of rows deleted from the end of the file
     * is used again before the next checkpoint, so some of the last rows are
     * deleted.
     */
    private static void changeRows(Connection c, Random random,
                                   int nextId) throws SQLException {

        int from = random.nextInt(nextId);
        int to   = from + random.nextInt(15);
        int id   = random.nextInt(nextId);
        int last = nextId - 1 - random.nextInt(8);

        for (String table : new String[] {
            "C", "M"
        }) {
            execute(c, "DELETE FROM " + table + " WHERE ID BETWEEN " + from
                       + " AND " + to + " OR ID BETWEEN " + (last - 5)
                       + " AND " + last);
            execute(c, "UPDATE " + table + " SET N = N + 1, S = S || 'u'"
                       + " WHERE ID BETWEEN " + id + " AND " + (id + 10)
                       + " AND CHAR_LENGTH(S) < 25");
        }
    }

    private static void compareTables(Connection c,
                                      List<String> log) throws SQLException {

        try {
            assertEquals(dump(c, "M"), dump(c, "C"));
            checkIndexes(c, "C");
        } catch (Throwable t) {
            throw new AssertionError(t.getMessage() + "\nafter " + log, t);
        }
    }

    /**
     * The indexes that must be built, all the others being copied.
     */
    public void testOnlyNewIndexesAreBuilt() throws Exception {

        try (Connection c = DriverManager.getConnection(newUrl(small), "SA",
                "")) {
            execute(c, "CREATE TABLE P(ID INT PRIMARY KEY)");
            execute(c, "INSERT INTO P VALUES 1");
            execute(c, "CREATE CACHED TABLE C(ID INT PRIMARY KEY, A INT, B INT,"
                       + " P INT, V VARCHAR(20))");
            execute(c, "CREATE INDEX C_A ON C(A)");
            execute(c, "CREATE INDEX C_B ON C(B)");
            execute(c, "CREATE UNIQUE INDEX C_V ON C(V)");
            execute(c, "INSERT INTO C SELECT X, MOD(X, 7), MOD(X, 5), 1,"
                       + " CASE WHEN MOD(X, 3) = 0 THEN NULL ELSE 'v' || X END"
                       + " FROM UNNEST(SEQUENCE_ARRAY(1, 500, 1)) AS S(X)");
            rewrite(c, "ALTER TABLE C ADD COLUMN N1 INT", 4, 4);
            rewrite(c, "ALTER TABLE C ADD COLUMN N2 TIMESTAMP"
                       + " DEFAULT CURRENT_TIMESTAMP NOT NULL BEFORE A", 4, 4);
            rewrite(c, "ALTER TABLE C ADD COLUMN N3 CLOB DEFAULT 'text'", 4,
                    4);
            rewrite(c, "CREATE INDEX C_N1 ON C(N1, A)", 4, 5);

            // the same column as C_A
            rewrite(c, "CREATE INDEX C_A2 ON C(A)", 6, 6);
            rewrite(c, "ALTER TABLE C ADD CONSTRAINT C_P FOREIGN KEY (P)"
                       + " REFERENCES P", 6, 7);
            rewrite(c, "ALTER TABLE C ADD CONSTRAINT C_U UNIQUE (ID, A)", 7,
                    8);
            rewrite(c, "ALTER TABLE C DROP CONSTRAINT C_U", 7, 7);
            rewrite(c, "DROP INDEX C_A2", 6, 6);

            // the index C_B on a column of the same type takes the place of
            // the dropped C_A
            rewrite(c, "DROP INDEX C_N1", 5, 5);
            rewrite(c, "ALTER TABLE C DROP COLUMN A CASCADE", 4, 4);
            rewrite(c, "ALTER TABLE C DROP (N1, N3)", 4, 4);

            // the index on the changed column is built
            rewrite(c, "ALTER TABLE C ALTER COLUMN B SET DATA TYPE BIGINT", 3,
                    4);
            rewrite(c, "ALTER TABLE C ALTER COLUMN B SET DATA TYPE VARCHAR(9)",
                    3, 4);

            // different values in each row
            rewrite(c, "ALTER TABLE C ADD COLUMN G INT GENERATED ALWAYS AS"
                       + " (ID * 3)", 0, 4);
            assertEquals("500", query(c, "SELECT COUNT(*) FROM C WHERE G = ID * 3"));

            // rows are in the order of the .data file without a primary key
            rewrite(c, "ALTER TABLE C DROP PRIMARY KEY", 3, 4);
            rewrite(c, "ALTER TABLE C ADD COLUMN N4 INT", 4, 4);
            rewrite(c, "ALTER TABLE C ADD PRIMARY KEY (ID)", 3, 4);

            // a failed statement leaves the table as it was
            String before = dump(c, "C");

            try {
                execute(c, "CREATE UNIQUE INDEX C_X ON C(B)");
                fail("unique index on equal values");
            } catch (SQLException e) {
                assertEquals("23505", e.getSQLState());
            }

            try {
                execute(c, "ALTER TABLE C ADD CHECK (ID < 400)");
                fail("check constraint");
            } catch (SQLException e) {
                assertEquals("23513", e.getSQLState());
            }

            assertEquals(before, dump(c, "C"));
            checkIndexes(c, "C");
            execute(c, "SHUTDOWN");
        }
    }

    private static void rewrite(Connection c, String sql, int copied,
                                int indexCount) throws SQLException {

        execute(c, sql);
        checkIndexes(c, "C");

        RowStoreAVLDisk store = store(c, "C");

        assertEquals(sql, indexCount, store.indexList.length);
        assertEquals("indexes copied, " + sql, copied, store.copiedIndexCount);

        if (copied > 0) {
            assertEquals("indexes built, " + sql, indexCount - copied,
                         store.builtIndexCount);
        }

        assertEquals(sql, "500", query(c, "SELECT COUNT(*) FROM C"));
    }

    /**
     * A damaged index is not copied but built again, as it was when all the
     * indexes were built.
     */
    public void testDamagedIndexIsBuilt() throws Exception {

        try (Connection c = DriverManager.getConnection(newUrl(""), "SA",
                "")) {
            execute(c, "CREATE CACHED TABLE C(ID INT PRIMARY KEY, A INT, B INT)");
            execute(c, "CREATE INDEX C_A ON C(A)");
            execute(c, "CREATE INDEX C_B ON C(B)");
            execute(c, "INSERT INTO C SELECT X, MOD(X, 50), MOD(X, 9)"
                       + " FROM UNNEST(SEQUENCE_ARRAY(1, 300, 1)) AS S(X)");

            // the node of a row in the index C_A has lost its pointers
            RowStoreAVLDisk store = store(c, "C");
            RowIterator     it    = store.indexList[1].firstRow(store);

            assertTrue(it.next());
            ((RowAVL) it.getCurrentRow()).getNode(1).delete();
            execute(c, "ALTER TABLE C ADD COLUMN N INT");
            checkIndexes(c, "C");

            store = store(c, "C");

            assertEquals(2, store.copiedIndexCount);
            assertEquals("300", query(c, "SELECT COUNT(*) FROM C WHERE A >= 0"));

            // C_A and C_B point to a row that the primary key does not have
            it = store.indexList[0].firstRow(store);

            assertTrue(it.next());
            store.indexList[0].delete(session(c), store, it.getCurrentRow());
            execute(c, "ALTER TABLE C DROP COLUMN N");
            checkIndexes(c, "C");

            store = store(c, "C");

            assertEquals(1, store.copiedIndexCount);
            assertEquals("299", query(c, "SELECT COUNT(*) FROM C WHERE A >= 0"));
            execute(c, "SHUTDOWN");
        }
    }

    /**
     * The tree of a new index for each number of rows, with the least possible
     * height, to which rows can be added and removed.
     */
    public void testBuiltTree() throws Exception {

        try (Connection c = DriverManager.getConnection(newUrl(small), "SA",
                "")) {
            execute(c, "SET FILES WRITE DELAY TRUE");

            for (int rows = 1; rows <= 300; rows += rows < 70 ? 1
                                                              : 46) {
                execute(c, "DROP TABLE C IF EXISTS");
                execute(c, "CREATE CACHED TABLE C(ID INT PRIMARY KEY, N INT)");
                execute(c, "INSERT INTO C SELECT X, MOD(X * 7919, 1009)"
                           + " FROM UNNEST(SEQUENCE_ARRAY(1, " + rows
                           + ", 1)) AS S(X)");
                execute(c, "CREATE INDEX C_N ON C(N)");
                checkIndexes(c, "C");

                RowStoreAVLDisk store  = store(c, "C");
                Index           index  = store.indexList[1];
                int             height = 32 - Integer.numberOfLeadingZeros(rows);

                assertEquals(1, store.copiedIndexCount);
                assertEquals(1, store.builtIndexCount);
                assertEquals("height of " + rows, height,
                             IndexTreeCheck.check(store, index));
                execute(c, "INSERT INTO C SELECT ID + 1000, N - 3 FROM C"
                           + " WHERE MOD(ID, 3) = 0");
                execute(c, "DELETE FROM C WHERE MOD(ID, 4) = 1");
                checkIndexes(c, "C");
            }

            execute(c, "SHUTDOWN");
        }
    }

    /**
     * The keys are sorted in several runs, which are then merged, or the rows
     * are inserted into the index when there is no memory for the keys. The
     * errors for equal values are the same.
     */
    public void testMemoryForKeys() throws Exception {

        String[] keys = {
            "N", "N, ID", "S", "S, D", "D, N", "T, N", "V", "B, S"
        };
        String   text = null;

        for (long size : new long[] {
            maxKeyMemory, 100000, 0
        }) {
            RowStoreAVLDisk.maxKeyMemory = size;

            try (Connection c = DriverManager.getConnection(newUrl(small),
                    "SA", "")) {
                execute(c, "CREATE CACHED TABLE C(ID INT PRIMARY KEY, N INT,"
                           + " S VARCHAR(100) COLLATE SQL_TEXT_UCC, D DOUBLE,"
                           + " T TIMESTAMP WITH TIME ZONE, V VARBINARY(9),"
                           + " B BOOLEAN, U INT)");
                execute(c, "INSERT INTO C SELECT X, NULLIF(MOD(X * 31, 17), 3),"
                           + " CASE MOD(X, 5) WHEN 0 THEN NULL WHEN 1 THEN"
                           + " 'abC' || MOD(X, 40) ELSE 'ABc\u017e'"
                           + " || MOD(X, 30) END, MOD(X, 13) / 3.0E0 - 2,"
                           + " TIMESTAMP '2026-01-01 00:00:00+1:00'"
                           + " + MOD(X * 37, 91) DAY, CAST(CASE MOD(X, 3)"
                           + " WHEN 0 THEN X'80' WHEN 1 THEN X'7f01' END"
                           + " AS VARBINARY(9)), CASE MOD(X, 3) WHEN 0 THEN"
                           + " TRUE WHEN 1 THEN FALSE END, X + 5 FROM"
                           + " UNNEST(SEQUENCE_ARRAY(1, 800, 1)) AS S(X)");

                for (int i = 0; i < keys.length; i++) {
                    execute(c, "CREATE INDEX C_I" + i + " ON C(" + keys[i]
                               + ")");
                    checkIndexes(c, "C");

                    RowStoreAVLDisk store = store(c, "C");

                    assertEquals(i + 1, store.copiedIndexCount);
                    assertEquals(size == 0 ? 0
                                           : 1, store.builtIndexCount);
                }

                execute(c, "ALTER TABLE C ADD CONSTRAINT C_U1 UNIQUE (U)");
                checkIndexes(c, "C");
                execute(c, "ALTER TABLE C DROP CONSTRAINT C_U1");
                execute(c, "UPDATE C SET U = NULL WHERE ID IN (5, 6, 799)");
                execute(c, "ALTER TABLE C ADD CONSTRAINT C_U2 UNIQUE (U)");
                checkIndexes(c, "C");
                execute(c, "ALTER TABLE C DROP CONSTRAINT C_U2");
                execute(c, "UPDATE C SET U = 377 WHERE ID = 750");

                StringBuilder sb = new StringBuilder(dump(c, "C"));

                for (String sql : new String[] {
                    "ALTER TABLE C ADD CONSTRAINT C_U3 UNIQUE (U)",
                    "CREATE UNIQUE INDEX C_U4 ON C(U)",
                    "ALTER TABLE C ADD CONSTRAINT C_U5 UNIQUE (N, S, D, U)"
                }) {
                    try {
                        execute(c, sql);
                        sb.append("no error\n");
                    } catch (SQLException e) {
                        sb.append(e.getSQLState()).append(' ').append(
                            e.getMessage()).append('\n');
                    }
                }

                String result = sb.toString();

                assertTrue(result, result.contains("23505"));
                assertEquals(text == null ? result
                                          : text, result);

                text = result;

                checkIndexes(c, "C");
                execute(c, "SHUTDOWN");
            }
        }
    }

    /**
     * The rows with the history of a system-versioned table have the same
     * primary key as the current ones, and are in the order of time.
     */
    public void testSystemVersionedTable() throws Exception {

        // a count without a condition includes the history, see BACKLOG.md
        String current = "SELECT COUNT(*) FROM C WHERE ID > 0";
        String history = "SELECT COUNT(*) FROM C FOR SYSTEM_TIME FROM"
                         + " TIMESTAMP '2000-01-01 00:00:00+0:00' TO"
                         + " TIMESTAMP '9000-01-01 00:00:00+0:00'";

        try (Connection c = DriverManager.getConnection(newUrl(small), "SA",
                "")) {
            execute(c, "CREATE CACHED TABLE C(ID INT PRIMARY KEY, N INT,"
                       + " F TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS"
                       + " ROW START, E TIMESTAMP(6) WITH TIME ZONE GENERATED"
                       + " ALWAYS AS ROW END, PERIOD FOR SYSTEM_TIME(F, E))");
            execute(c, "INSERT INTO C(ID, N) SELECT X, X"
                       + " FROM UNNEST(SEQUENCE_ARRAY(1, 200, 1)) AS S(X)");
            execute(c, "ALTER TABLE C ADD SYSTEM VERSIONING");

            for (int i = 0; i < 3; i++) {
                Thread.sleep(5);
                execute(c, "UPDATE C SET N = N + 1 WHERE ID <= 50");
            }

            execute(c, "DELETE FROM C WHERE ID > 190");
            assertEquals("350", query(c, history));

            for (String sql : new String[] {
                "CREATE INDEX C_N ON C(N)", "ALTER TABLE C ADD COLUMN A INT",
                "ALTER TABLE C ADD CONSTRAINT C_U UNIQUE (ID, N)",
                "ALTER TABLE C DROP COLUMN A", "DROP INDEX C_N"
            }) {
                execute(c, sql);
                assertEquals(sql, "350", query(c, history));
                assertEquals(sql, "190", query(c, current));
                assertEquals(sql, 0, store(c, "C").copiedIndexCount
                                     + store(c, "C").builtIndexCount);
            }

            execute(c, "ALTER TABLE C DROP SYSTEM VERSIONING");
            assertEquals("190", query(c, current));
            checkIndexes(c, "C");
            execute(c, "SHUTDOWN");
        }
    }

    /**
     * With table spaces, the rows of a table that has no space of its own can
     * continue in a lower part of the .data file, which another table has
     * left. The rows are then not in the order of their old positions, so the
     * index nodes cannot be copied.
     */
    public void testSpaceLeftByAnotherTable() throws Exception {

        String url = newUrl(small);

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            execute(c, "SET FILES SPACE TRUE");
            execute(c, "CREATE CACHED TABLE C(ID INT PRIMARY KEY, N INT,"
                       + " L VARCHAR(5000))");
            execute(c, "CREATE INDEX C_N ON C(N)");
            execute(c, "INSERT INTO C VALUES 0, 0, 'x'");
            execute(c, "CREATE CACHED TABLE O(ID INT PRIMARY KEY,"
                       + " L VARCHAR(5000))");
            execute(c, "SET TABLE O NEW SPACE");
            execute(c, "INSERT INTO O SELECT X, REPEAT('o', 4000)"
                       + " FROM UNNEST(SEQUENCE_ARRAY(1, 1500, 1)) AS S(X)");
            execute(c, "INSERT INTO C SELECT X, MOD(X, 5), REPEAT('c', 1000)"
                       + " FROM UNNEST(SEQUENCE_ARRAY(1, 3000, 1)) AS S(X)");
            assertTrue(store(c, "C").getSpaceManager().isDefaultSpace());
            assertFalse(store(c, "O").getSpaceManager().isDefaultSpace());

            execute(c, "DROP TABLE O");
            execute(c, "ALTER TABLE C ADD COLUMN A INT");
            assertEquals(0, store(c, "C").copiedIndexCount);
            checkIndexes(c, "C");
            assertEquals("3001",
                         query(c, "SELECT COUNT(*) FROM C WHERE N >= 0"));

            // no space is left below the table
            execute(c, "ALTER TABLE C ADD COLUMN B INT");
            checkIndexes(c, "C");
            assertEquals("3001",
                         query(c, "SELECT COUNT(*) FROM C WHERE N >= 0"));
            execute(c, "SHUTDOWN");
        }

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            checkIndexes(c, "C");
            assertEquals("3001",
                         query(c, "SELECT COUNT(*) FROM C WHERE N >= 0"));
            execute(c, "SHUTDOWN");
        }
    }

    /**
     * With MVLOCKS, ALTER TABLE does not wait for other transactions that did
     * not use the table. The rows deleted since the start of such a
     * transaction are still in the table, and were undeleted. The old
     * versions of updated rows violated the primary key.
     */
    public void testDeletedRowsStayDeleted() throws Exception {

        String url = newUrl(";hsqldb.tx=mvlocks" + small);

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Connection other = DriverManager.getConnection(url, "SA",
                    "")) {
            execute(c, "CREATE TABLE O(ID INT)");
            execute(c, "INSERT INTO O VALUES 1");
            other.setAutoCommit(false);

            for (String type : new String[] {
                "CACHED", "MEMORY"
            }) {
                execute(c, "CREATE " + type + " TABLE T(ID INT PRIMARY KEY,"
                           + " A INT, R CLOB)");
                execute(c, "CREATE INDEX T_A ON T(A)");
                execute(c, "INSERT INTO T SELECT X, MOD(X, 7), 'clob ' || X"
                           + " FROM UNNEST(SEQUENCE_ARRAY(1, 100, 1)) AS S(X)");
                query(other, "SELECT COUNT(*) FROM O");
                execute(c, "DELETE FROM T WHERE ID <= 30");
                execute(c, "UPDATE T SET A = 100 WHERE ID > 90");

                String before = dump(c, "T");

                execute(c, "ALTER TABLE T ADD COLUMN N INT BEFORE A");
                execute(c, "ALTER TABLE T DROP COLUMN N");
                execute(c, "CREATE INDEX T_AI ON T(A, ID)");
                assertEquals(type, before, dump(c, "T"));

                // removes the deleted rows from the replaced table
                other.commit();
                assertEquals(type, before, dump(c, "T"));
                assertEquals(type, "70", query(c, "SELECT COUNT(*) FROM T"));
                checkIndexCounts(c);

                // the LOBs of the deleted rows were released only once
                query(other, "SELECT COUNT(*) FROM O");
                execute(c, "DELETE FROM T WHERE ID <= 40");
                execute(c, "ALTER TABLE T DROP COLUMN R");
                assertEquals(type, "60", query(c, "SELECT COUNT(*) FROM T"));
                other.commit();
                execute(c, "CHECKPOINT");
                assertEquals(type, "0",
                             query(c, "SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS"
                                      + " WHERE LOB_USAGE_COUNT <> 0"));
                execute(c, "DROP TABLE T");
            }

            execute(c, "SHUTDOWN");
        }
    }

    /**
     * Simulates a power loss after file operations of the statements that
     * write the table again. The database opened afterwards must have the
     * table as after the last acknowledged statement or the next one.
     */
    public void testPowerLossLocks() throws Exception {
        powerLoss(";hsqldb.script_format=3");
    }

    public void testPowerLossMvlocks() throws Exception {
        powerLoss(";hsqldb.tx=mvlocks");
    }

    static final String[] powerLossSteps = {
        "CREATE CACHED TABLE T(ID INT PRIMARY KEY, A INT, B INT, X INT,"
        + " V VARCHAR(3000))",
        "CREATE INDEX T_A ON T(A)",
        "CREATE INDEX T_B ON T(B, A)",
        "INSERT INTO T SELECT X, MOD(X, 7), MOD(X, 11), X, REPEAT('v' || X, 90)"
        + " FROM UNNEST(SEQUENCE_ARRAY(1, 120, 1)) AS S(X)",
        "CHECKPOINT",
        "DELETE FROM T WHERE MOD(ID, 4) = 0",
        "ALTER TABLE T ADD COLUMN N INT DEFAULT 3 BEFORE X",
        "INSERT INTO T SELECT X, MOD(X, 7), NULL, X, X, REPEAT('w' || X, 90)"
        + " FROM UNNEST(SEQUENCE_ARRAY(201, 240, 1)) AS S(X)",
        "CREATE INDEX T_X ON T(X)",
        "UPDATE T SET A = A + 1 WHERE MOD(ID, 5) = 0",
        "ALTER TABLE T DROP COLUMN B CASCADE",
        "CHECKPOINT",
        "ALTER TABLE T ALTER COLUMN X SET DATA TYPE VARCHAR(12)",
        "DELETE FROM T WHERE A = 3",
        "DROP INDEX T_A",
        "ALTER TABLE T ADD (C1 BIGINT, C2 VARCHAR(20) DEFAULT 'x' NOT NULL)",
        "CHECKPOINT DEFRAG",
        "ALTER TABLE T DROP COLUMN N"
    };

    private void powerLoss(String variant) throws Exception {

        // the contents after each step
        String[] expected = new String[powerLossSteps.length + 1];

        expected[0] = "";

        try (Connection c = DriverManager.getConnection(
                newUrl(powerLossProperties + variant), "SA", "")) {
            for (int i = 0; i < powerLossSteps.length; i++) {
                execute(c, powerLossSteps[i]);

                expected[i + 1] = dump(c, "T");
            }

            execute(c, "SHUTDOWN");
        }

        int[]             acknowledgedAt = new int[powerLossSteps.length + 1];
        File              runDir         = new File(dir, "run");
        PowerLossRecorder recorder = new PowerLossRecorder(runDir,
            Long.MAX_VALUE);

        StorageHook.set(recorder);

        try (Connection c = DriverManager.getConnection(
                url(runDir) + powerLossProperties + variant, "SA", "")) {
            acknowledgedAt[0] = recorder.size();

            for (int i = 0; i < powerLossSteps.length; i++) {
                execute(c, powerLossSteps[i]);

                acknowledgedAt[i + 1] = recorder.size();
            }

            execute(c, "SHUTDOWN");
        } finally {
            StorageHook.set(null);
        }

        List<Op>     ops      = recorder.getOps();
        boolean      full = "full".equals(System.getProperty("hsqldb.test.powerloss"));
        int          points   = full ? ops.size() + 1
                                     : Math.min(ops.size() + 1, 150);
        List<String> failures = new ArrayList<>();

        for (int p = 0; p < points && failures.size() < 10; p++) {
            int powerLossAt = (int) ((long) p * ops.size() / (points - 1));
            int step        = -1;

            for (int i = 0; i < acknowledgedAt.length; i++) {
                if (acknowledgedAt[i] <= powerLossAt) {
                    step = i;
                }
            }

            File imageDir = new File(dir, "image" + p);

            imageDir.mkdirs();
            new PowerLossImage(ops.subList(0, powerLossAt), powerLossAt * 31L,
                               p % 2 == 1).write(imageDir);

            String failure = checkImage(imageDir, variant, expected, step);

            if (failure != null) {
                failures.add("power loss after " + powerLossAt + " of "
                             + ops.size() + " operations, "
                             + (step < 1 ? "at the start"
                                         : "after "
                                           + powerLossSteps[step - 1]) + ": "
                                           + failure);
            }

            deleteRecursively(imageDir);
        }

        if (!failures.isEmpty()) {
            fail(String.join("\n\n", failures));
        }
    }

    static final String powerLossProperties =
        small + ";hsqldb.checkpoint_interval=0;hsqldb.lock_file=false";

    private static String checkImage(File imageDir, String variant,
                                     String[] expected, int step) {

        try (Connection c = DriverManager.getConnection(
                url(imageDir) + powerLossProperties + variant, "SA", "")) {
            Table table = session(c).getDatabase().schemaManager.findUserTable(
                "T", "PUBLIC");
            String actual = table == null ? ""
                                          : dump(c, "T");
            String next   = expected[Math.min(step + 1, expected.length - 1)];

            if (!actual.equals(expected[Math.max(step, 0)])
                    && !actual.equals(next)) {
                return "contents differ, " + actual.split("\n").length
                       + " lines: " + actual.split("\n")[0];
            }

            if (table != null) {
                checkIndexes(c, "T");
            }

            execute(c, "SHUTDOWN");

            return null;
        } catch (Throwable t) {
            return t.toString();
        }
    }

    // utilities

    private String newUrl(String properties) {
        return url(new File(dir, "db" + databases++)) + properties;
    }

    private static String url(File dbDir) {
        return "jdbc:hsqldb:file:"
               + new File(dbDir, "test").getAbsolutePath().replace('\\', '/');
    }

    private static Session session(Connection c) throws SQLException {
        return (Session) ((JDBCConnection) c).getSession();
    }

    private static PersistentStore anyStore(Connection c,
            String table) throws SQLException {

        Database database = session(c).getDatabase();
        Table t = database.schemaManager.findUserTable(table, "PUBLIC");

        return database.persistentStoreCollection.getStore(t);
    }

    private static RowStoreAVLDisk store(Connection c,
                                         String table) throws SQLException {
        return (RowStoreAVLDisk) anyStore(c, table);
    }

    /**
     * The names and types of the columns and the rows by primary key.
     */
    private static String dump(Connection c,
                               String table) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT * FROM " + table
                                               + " ORDER BY ID")) {
            int columns = rs.getMetaData().getColumnCount();

            for (int i = 1; i <= columns; i++) {
                sb.append(rs.getMetaData().getColumnName(i)).append(' ')
                  .append(rs.getMetaData().getColumnTypeName(i)).append('|');
            }

            while (rs.next()) {
                sb.append('\n');

                for (int i = 1; i <= columns; i++) {
                    sb.append(rs.getString(i)).append('|');
                }
            }
        }

        return sb.toString();
    }

    /**
     * Checks that each index of the CACHED table has all the rows, in the
     * order of the columns and then of the positions of the rows, and that
     * the structure of the index is right.
     */
    private static void checkIndexes(Connection c,
                                     String table) throws SQLException {

        checkIndexCounts(c);

        Session         session = session(c);
        RowStoreAVLDisk store   = store(c, table);

        for (int i = 0; i < store.indexList.length; i++) {
            Index       index    = store.indexList[i];
            String      name     = index.getName().name;
            int[]       columns  = index.getColumns();
            Type[]      types    = index.getColumnTypes();
            RowIterator it       = index.firstRow(store);
            Row         previous = null;
            long        count    = 0;

            while (it.next()) {
                Row row   = it.getCurrentRow();
                int order = 0;

                for (int j = 0; previous != null && order == 0
                        && j < columns.length; j++) {
                    order = types[j].compare(
                        session,
                        previous.getData()[columns[j]],
                        row.getData()[columns[j]]);
                }

                if (previous != null && order == 0) {
                    order = Long.compare(previous.getPos(), row.getPos());
                }

                assertTrue("order of the index " + name,
                           previous == null || order < 0);

                previous = row;

                count++;
            }

            assertEquals("rows in the index " + name, store.elementCount(),
                         count);
            IndexTreeCheck.check(store, index);
        }
    }

    private static void checkIndexCounts(Connection c) throws SQLException {

        // the statement does not work with this setting
        if (session(c).getDatabase().logger.propLargeData) {
            return;
        }

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "PERFORM CHECK ALL TABLE INDEX")) {
            String rows = null;

            while (rs.next()) {
                String index = rs.getString(2);
                String info  = rs.getString(3);

                assertFalse("index check: " + info, rs.getString(1).isEmpty());

                if (index.isEmpty()) {
                    rows = info.substring("rows ".length());
                } else {
                    assertEquals("index check of " + index,
                                 "readable rows " + rows, info);
                }
            }
        }
    }

    private static String query(Connection c, String sql) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());

            return rs.getString(1);
        }
    }

    /**
     * Returns the SQL state of the error, or an empty string.
     */
    private static String tryExecute(Connection c, String sql) {

        try {
            execute(c, sql);

            return "";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private static void execute(Connection c, String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static void deleteRecursively(File file) throws IOException {

        File[] files = file.listFiles();

        if (files != null) {
            for (File child : files) {
                deleteRecursively(child);
            }
        }

        Files.deleteIfExists(file.toPath());
    }

    public static Test suite() {
        return new TestSuite(TableRewriteTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
