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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * NOT NULL constraints of columns that get another position, because a column
 * before them is added or dropped: each still belongs to its column, keeps its
 * name in the .script, and allows null values when it is dropped.
 */
@ForSubject(Constraint.class)
public class NotNullColumnTest extends TestCase {

    private static final String columns =
        "(ID INT, X INT, A INT CONSTRAINT NN_A NOT NULL, Y INT,"
        + " B INT CONSTRAINT NN_B NOT NULL, Z INT,"
        + " CONSTRAINT NN_B2 CHECK (B IS NOT NULL))";

    /** Changes of the table @ */
    private static final String[] changes = {
        "ALTER TABLE @ ADD N INT BEFORE X",
        "ALTER TABLE @ ADD N INT BEFORE A",
        "ALTER TABLE @ ADD N INT BEFORE B",
        "ALTER TABLE @ ADD N INT",
        "ALTER TABLE @ ADD N INT DEFAULT 1 CONSTRAINT NN_N NOT NULL BEFORE A",
        "ALTER TABLE @ ADD N INT BEFORE ID",
        "ALTER TABLE @ ADD (N INT, M INT DEFAULT 5)",
        "ALTER TABLE @ DROP COLUMN ID",
        "ALTER TABLE @ DROP COLUMN Y",
        "ALTER TABLE @ DROP COLUMN Z",
        "ALTER TABLE @ DROP (X, Y)",
        "ALTER TABLE @ DROP COLUMN ID, DROP COLUMN X, DROP COLUMN Y",
        "ALTER TABLE @ ALTER COLUMN X BIGINT",
        "ALTER TABLE @ ALTER COLUMN A BIGINT",
        "ALTER TABLE @ ALTER COLUMN X SET NOT NULL",
        "ALTER TABLE @ ADD UNIQUE (X)"
    };

    /** Statements for the constraints of the table @ */
    private static final String[] statements = {
        "ALTER TABLE @ DROP CONSTRAINT NN_A",
        "ALTER TABLE @ DROP CONSTRAINT NN_B",
        "ALTER TABLE @ DROP CONSTRAINT NN_B2",
        "ALTER TABLE @ ALTER COLUMN A SET NULL",
        "ALTER TABLE @ ALTER COLUMN B SET NULL",
        "ALTER CONSTRAINT NN_A RENAME TO NN_C",
        "ALTER TABLE @ DROP COLUMN X"
    };

    private final Map<String, Map<String, String>> constraints =
        new TreeMap<>();
    private final Map<String, Map<String, String>> tableColumns =
        new TreeMap<>();
    private File       dir;
    private Connection c;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-notnull").toFile();

        open();
    }

    protected void tearDown() throws Exception {

        try (Statement s = c.createStatement()) {
            s.execute("SHUTDOWN");
        } catch (SQLException e) {}

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
        super.tearDown();
    }

    public void testMemory() throws Exception {
        check("MEMORY", true, "");
    }

    public void testMemoryEmpty() throws Exception {
        check("MEMORY", false, "");
    }

    public void testCached() throws Exception {
        check("CACHED", true, "");
    }

    public void testTemporary() throws Exception {
        check("GLOBAL TEMPORARY", false, "");
    }

    public void testCheckpoint() throws Exception {
        check("MEMORY", true, "CHECKPOINT");
    }

    public void testCheckpointCached() throws Exception {
        check("CACHED", true, "CHECKPOINT");
    }

    public void testShutdown() throws Exception {
        check("MEMORY", false, "SHUTDOWN");
    }

    /**
     * Each statement after each change, in a schema of its own because of the
     * names of the constraints.
     */
    private void check(String type, boolean hasRows, String between)
    throws Exception {

        int count = 0;

        for (int i = 0; i < changes.length; i++) {
            for (int j = 0; j < statements.length; j++) {
                String table = getTable(i, j);

                execute("CREATE SCHEMA " + table);
                execute("SET SCHEMA " + table);
                execute("CREATE " + type + " TABLE T" + columns);

                if (hasRows) {
                    execute("INSERT INTO T VALUES (1, 2, 3, 4, 5, 6)");
                }

                execute(changes[i].replace("@", "T"));
            }
        }

        if (!between.isEmpty()) {
            execute(between);

            if (between.equals("SHUTDOWN")) {
                open();
            }
        }

        for (int i = 0; i < changes.length; i++) {
            for (int j = 0; j < statements.length; j++) {
                String table = getTable(i, j);

                execute("SET SCHEMA " + table);

                if (hasColumn(i, statements[j])) {
                    execute(statements[j].replace("@", "T"));
                    count++;
                }
            }
        }

        assertTrue("" + count, count > 100);
        checkTables();
        execute("SHUTDOWN IMMEDIATELY");
        open();
        checkTables();
        execute("SHUTDOWN");
        open();
        checkTables();
    }

    private static String getTable(int i, int j) {
        return "S" + i + "_" + j;
    }

    private static boolean hasColumn(int i, String statement) {
        return !statement.endsWith("COLUMN X")
               || !(changes[i].contains("(X") || changes[i].contains("N X"))
               || changes[i].contains("ALTER COLUMN");
    }

    /**
     * Compares the constraints and tries null values.
     */
    private void checkTable(int i, int j) throws SQLException {

        String message = changes[i] + ", " + statements[j];
        String schema  = getTable(i, j);
        Map<String, String> expected = getExpected(i, j);
        Map<String, String> list     = tableColumns.get(schema);

        assertEquals(message, expected,
                     constraints.getOrDefault(schema, new TreeMap<>()));

        for (String column : list.keySet()) {
            boolean isNotNull = expected.containsValue(column);
            String  sql       = "INSERT INTO " + schema + ".T VALUES (";

            for (String name : list.keySet()) {
                sql += (name.equals(column) ? "NULL" : "7") + ",";
            }

            execute("DELETE FROM " + schema + ".T");
            assertEquals(message + ", " + column, isNotNull ? 0 : 1,
                         tryStatement(sql.substring(0, sql.length() - 1)
                                      + ")"));
            assertEquals(message + ", " + column, isNotNull ? "NO" : "YES",
                         list.get(column));
        }
    }

    /**
     * The columns by the names of their constraints.
     */
    private static Map<String, String> getExpected(int i, int j) {

        Map<String, String> map = new TreeMap<>();

        map.put("NN_A", "A");
        map.put("NN_B", "B");
        map.put("NN_B2", "B");

        if (changes[i].contains("NN_N")) {
            map.put("NN_N", "N");
        }

        if (changes[i].contains("X SET NOT NULL")) {
            map.put("SYS_CT", "X");
        }

        switch (j) {

            case 0 :
            case 3 :
                map.remove("NN_A");
                break;

            case 1 :
                map.remove("NN_B");
                break;

            case 2 :
                map.remove("NN_B2");
                break;

            case 4 :
                map.remove("NN_B");
                map.remove("NN_B2");
                break;

            case 5 :
                map.remove("NN_A");
                map.put("NN_C", "A");
                break;

            case 6 :
                map.remove("SYS_CT");
                break;

            default :
        }

        return map;
    }

    /**
     * Reads the constraints and the columns of all the tables, by the schema.
     */
    private void readTables() throws SQLException {

        constraints.clear();
        tableColumns.clear();

        try (Statement s = c.createStatement()) {
            ResultSet rs = s.executeQuery(
                "SELECT CONSTRAINT_SCHEMA, CONSTRAINT_NAME, CHECK_CLAUSE FROM"
                + " INFORMATION_SCHEMA.CHECK_CONSTRAINTS");

            while (rs.next()) {
                constraints.computeIfAbsent(
                    rs.getString(1),
                    k -> new TreeMap<>()).put(
                        rs.getString(2).replaceAll("_[0-9]+$", ""),
                        rs.getString(3).replaceAll(".*[.]| IS NOT NULL", ""));
            }

            rs = s.executeQuery(
                "SELECT TABLE_SCHEMA, COLUMN_NAME, IS_NULLABLE FROM"
                + " INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = 'T'"
                + " ORDER BY TABLE_SCHEMA, ORDINAL_POSITION");

            while (rs.next()) {
                tableColumns.computeIfAbsent(
                    rs.getString(1),
                    k -> new LinkedHashMap<>()).put(rs.getString(2),
                                                    rs.getString(3));
            }
        }
    }

    /**
     * Checks all the tables after their statements.
     */
    private void checkTables() throws SQLException {

        readTables();
        c.setAutoCommit(false);

        for (int i = 0; i < changes.length; i++) {
            for (int j = 0; j < statements.length; j++) {
                checkTable(i, j);
            }
        }

        c.rollback();
        c.setAutoCommit(true);
    }

    private void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:"
                                        + new File(dir, "db").getPath(),
                                        "SA", "");
    }

    private void execute(String sql) throws SQLException {

        try (Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new SQLException(e.getMessage() + " in " + sql, e);
        }
    }

    private int tryStatement(String sql) {

        try {
            execute(sql);

            return 1;
        } catch (SQLException e) {
            return 0;
        }
    }
}
