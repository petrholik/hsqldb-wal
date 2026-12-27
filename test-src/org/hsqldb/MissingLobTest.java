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
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * A Clob or Blob of a row that was deleted is removed by the next CHECKPOINT.
 * A program that still has it cannot store it in another row. The statement
 * reported success, and the new row could not be read.
 */
@ForSubject(Table.class)
public class MissingLobTest extends TestCase {

    private static final String missing = "0F502";

    private File       dir;
    private String     url;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("missinglob").toFile();
        url = "jdbc:hsqldb:file:" + dir.getPath() + "/db;hsqldb.tx=mvlocks";

        connect();
    }

    protected void tearDown() throws Exception {

        s.execute("SHUTDOWN");
        c.close();

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void connect() throws SQLException {
        c = DriverManager.getConnection(url, "SA", "");
        s = c.createStatement();
    }

    private void reopen() throws SQLException {

        s.execute("SHUTDOWN");
        c.close();
        connect();
    }

    private String get(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }
        }

        return sb.toString().trim();
    }

    private void createTable(String type) throws SQLException {

        s.execute("DROP TABLE t IF EXISTS");
        s.execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, x INT,"
                  + " c CLOB(100K), b BLOB(100K))");
        s.execute("INSERT INTO t VALUES (1, 1, 'first', X'01'),"
                  + " (2, 2, 'second', X'02'), (3, 3, NULL, NULL)");
    }

    private static final String select =
        "SELECT id, x, c, RAWTOHEX(b) FROM t ORDER BY id";
    private static final String rows   =
        "1 1 first 01 2 2 second 02 3 3 null null";

    /** the Clob or Blob of a new row */
    private Object getLob(boolean isClob) throws SQLException {

        s.execute("INSERT INTO t VALUES (9, 9, 'nine', X'09')");

        try (ResultSet rs = s.executeQuery("SELECT c, b FROM t WHERE id = 9")) {
            rs.next();

            return isClob ? (Object) rs.getClob(1)
                          : rs.getBlob(2);
        }
    }

    private Object getMissingLob(boolean isClob) throws SQLException {

        Object lob = getLob(isClob);

        s.execute("DELETE FROM t WHERE id = 9");
        s.execute("CHECKPOINT");

        return lob;
    }

    private static void set(PreparedStatement p, int index,
                            Object lob) throws SQLException {

        if (lob instanceof Clob) {
            p.setClob(index, (Clob) lob);
        } else {
            p.setBlob(index, (Blob) lob);
        }
    }

    /** # is the name of the column */
    private static final String[] statements = {
        "INSERT INTO t(id, #) VALUES (4, ?)",
        "INSERT INTO t(id, #) VALUES (4, NULL), (5, ?)",
        "INSERT INTO t(id, #) SELECT id + 10, ? FROM t",
        "INSERT INTO t(id, #) SELECT id + 10, CASE WHEN id = 2 THEN ? ELSE #"
        + " END FROM t",
        "UPDATE t SET # = ?", "UPDATE t SET # = ? WHERE id = 1",
        "UPDATE t SET x = 7, # = ? WHERE id = 3",
        "UPDATE t SET # = CASE WHEN id < 3 THEN # ELSE ? END",
        "MERGE INTO t USING (VALUES (1)) AS z(i) ON id = i WHEN MATCHED THEN"
        + " UPDATE SET # = ?",
        "MERGE INTO t USING (VALUES (4)) AS z(i) ON id = i WHEN NOT MATCHED"
        + " THEN INSERT (id, #) VALUES (i, ?)",
        "INSERT INTO w(id, #) VALUES (4, ?)", "UPDATE w SET # = ?"
    };

    public void testStatements() throws Exception {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            createTable(type);
            s.execute("CREATE VIEW w AS SELECT id, c, b FROM t WHERE id > 0");

            for (boolean isClob : new boolean[]{ true, false }) {
                Object lob = getMissingLob(isClob);

                for (String sql : statements) {
                    sql = sql.replace("#", isClob ? "c"
                                                  : "b");

                    try (PreparedStatement p = c.prepareStatement(sql)) {
                        set(p, 1, lob);
                        p.executeUpdate();
                        fail(sql);
                    } catch (SQLException e) {
                        assertEquals(sql + e, missing, e.getSQLState());
                    }

                    assertEquals(sql, rows, get(select));
                }
            }

            reopen();
            assertEquals(rows, get(select));
            s.execute("DROP VIEW w");
        }
    }

    public void testTransaction() throws Exception {

        createTable("CACHED");

        Object lob = getMissingLob(true);

        c.setAutoCommit(false);
        s.execute("INSERT INTO t VALUES (4, 4, 'four', X'04')");

        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO t(id, c) VALUES (?, ?)")) {
            p.setInt(1, 5);
            p.setClob(2, (Clob) lob);

            try {
                p.executeUpdate();
                fail();
            } catch (SQLException e) {
                assertEquals(missing, e.getSQLState());
            }

            // the same statement with a new text
            p.setString(2, "five");
            p.executeUpdate();
        }

        c.commit();
        c.setAutoCommit(true);
        reopen();
        assertEquals(rows + " 4 4 four 04 5 null five null", get(select));
    }

    public void testBatch() throws Exception {

        createTable("CACHED");

        Object lob = getMissingLob(false);

        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO t(id, b) VALUES (?, ?)")) {
            for (int i = 4; i < 7; i++) {
                p.setInt(1, i);

                if (i == 5) {
                    p.setBlob(2, (Blob) lob);
                } else {
                    p.setBytes(2, new byte[]{ (byte) i });
                }

                p.addBatch();
            }

            p.executeBatch();
            fail();
        } catch (SQLException e) {}

        // no row has a missing value
        assertEquals("0", get("SELECT COUNT(*) FROM t WHERE id = 5"));
        assertTrue(get(select), get(select).startsWith(rows));
    }

    public void testResultSet() throws Exception {

        createTable("CACHED");

        Object clob = getMissingLob(true);
        Object blob = getMissingLob(false);

        for (int i = 0; i < 4; i++) {
            try (Statement u = c.createStatement(
                     ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE);
                 ResultSet rs = u.executeQuery("SELECT * FROM t")) {
                rs.next();

                if (i > 1) {
                    rs.moveToInsertRow();
                    rs.updateInt(1, 4);
                    rs.updateInt(2, 4);
                    rs.updateNull(3);
                    rs.updateNull(4);
                }

                if (i % 2 == 0) {
                    rs.updateClob(3, (Clob) clob);
                } else {
                    rs.updateBlob(4, (Blob) blob);
                }

                if (i > 1) {
                    rs.insertRow();
                } else {
                    rs.updateRow();
                }

                fail();
            } catch (SQLException e) {
                assertEquals(i + ": " + e, missing, e.getSQLState());
            }

            assertEquals(rows, get(select));
        }
    }

    /** a Clob or Blob of an existing row can be stored in other rows */
    public void testExistingLob() throws Exception {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            createTable(type);

            for (boolean isClob : new boolean[]{ true, false }) {
                String column = isClob ? "c"
                                       : "b";
                Object lob    = getLob(isClob);

                try (PreparedStatement insert = c.prepareStatement(
                         "INSERT INTO t(id, " + column + ") VALUES (?, ?)");
                     PreparedStatement update = c.prepareStatement(
                         "UPDATE t SET " + column + " = ? WHERE id = 3")) {
                    insert.setInt(1, 10);
                    set(insert, 2, lob);
                    insert.executeUpdate();
                    set(update, 1, lob);
                    update.executeUpdate();
                }

                s.execute("INSERT INTO t(id, " + column + ") SELECT 11, "
                          + column + " FROM t WHERE id = 9");

                // the last row that uses the value keeps it
                for (int id : new int[]{ 9, 10, 3 }) {
                    if (id == 3) {
                        s.execute("UPDATE t SET " + column
                                  + " = NULL WHERE id = 3");
                    } else {
                        s.execute("DELETE FROM t WHERE id = " + id);
                    }

                    s.execute("CHECKPOINT");
                    assertEquals(isClob ? "nine null"
                                        : "null 09",
                                 get("SELECT c, RAWTOHEX(b) FROM t WHERE id ="
                                     + " 11"));
                }

                s.execute("DELETE FROM t WHERE id = 11");
                s.execute("CHECKPOINT");
                assertEquals(rows, get(select));
            }

            reopen();
            assertEquals(rows, get(select));
        }
    }

    /** before the CHECKPOINT the value of a deleted row can be used */
    public void testDeletedRowBeforeCheckpoint() throws Exception {

        createTable("CACHED");

        Object lob = getLob(true);

        s.execute("DELETE FROM t WHERE id = 9");

        try (PreparedStatement p =
                c.prepareStatement("INSERT INTO t(id, c) VALUES (4, ?)")) {
            p.setClob(1, (Clob) lob);
            p.executeUpdate();
        }

        s.execute("CHECKPOINT");
        reopen();
        assertEquals(rows + " 4 null nine null", get(select));
    }

    /**
     * An older version could store a row with a missing value. The other
     * columns can be read, and the row can be repaired and deleted.
     */
    public void testOlderVersion() throws Exception {

        s.execute("CREATE MEMORY TABLE t(id INT PRIMARY KEY, x INT,"
                  + " c CLOB(100K), b BLOB(100K))");
        s.execute("INSERT INTO t VALUES (1, 1, 'first', NULL),"
                  + " (2, 2, 'second', NULL), (3, 3, 'third', NULL)");
        s.execute("SHUTDOWN");
        c.close();

        File   script = new File(dir, "db.script");
        String text   = new String(Files.readAllBytes(script.toPath()),
                                   "ISO-8859-1");
        String old    = text.replaceAll("VALUES\\(([12]),([12]),\\d+,NULL\\)",
                                        "VALUES($1,$2,99$1,NULL)");

        assertFalse(text, text.equals(old));
        Files.write(script.toPath(), old.getBytes("ISO-8859-1"));
        connect();

        try {
            get("SELECT CHAR_LENGTH(c) FROM t WHERE id = 1");
            fail();
        } catch (SQLException e) {
            assertEquals(missing, e.getSQLState());
        }

        assertEquals("1 1 2 2 3 3", get("SELECT id, x FROM t ORDER BY id"));

        // the missing value cannot be copied
        try {
            s.execute("INSERT INTO t SELECT id + 5, x, c, b FROM t");
            fail();
        } catch (SQLException e) {
            assertEquals(missing, e.getSQLState());
        }

        assertEquals(1, s.executeUpdate("UPDATE t SET c = 'new', x = 6"
                                        + " WHERE id = 1"));
        assertEquals(1, s.executeUpdate("DELETE FROM t WHERE id = 2"));
        reopen();
        assertEquals("1 6 new 3 3 third",
                     get("SELECT id, x, c FROM t ORDER BY id"));
    }

    /** the values that the database creates itself */
    public void testOtherValues() throws Exception {

        createTable("CACHED");
        s.execute("CREATE TABLE d(id INT PRIMARY KEY, c CLOB(100) DEFAULT 'q',"
                  + " g CLOB(100) GENERATED ALWAYS AS (c || 'z'))");
        s.execute("CREATE TABLE l(id INT, c CLOB(100))");
        s.execute("CREATE TRIGGER tr BEFORE INSERT ON d REFERENCING NEW AS n"
                  + " FOR EACH ROW BEGIN ATOMIC IF n.id > 5 THEN SET n.c ="
                  + " n.c || 't'; END IF; END");
        s.execute("CREATE TRIGGER ta AFTER INSERT ON d REFERENCING NEW AS n"
                  + " FOR EACH ROW INSERT INTO l VALUES (n.id, n.c)");
        s.execute("INSERT INTO d(id) VALUES (1), (6)");
        s.execute("INSERT INTO d(id, c) VALUES (2, 'x'), (7, 'x'), (8, NULL)");
        s.execute("INSERT INTO d(id, c) SELECT id + 10, c FROM t");
        s.execute("UPDATE d SET c = c || 'u' WHERE id < 7");
        s.execute("CREATE TABLE a AS (SELECT * FROM d) WITH DATA");

        String result = "1 qu quz 2 xu xuz 6 qtu qtuz 7 xt xtz 8 null null"
                        + " 11 firstt firsttz 12 secondt secondtz 13 null"
                        + " null";

        for (int i = 0; i < 2; i++) {
            assertEquals(result, get("SELECT * FROM d ORDER BY id"));
            assertEquals(result, get("SELECT * FROM a ORDER BY id"));
            assertEquals("1 q 2 x 6 qt 7 xt 8 null 11 firstt 12 secondt 13"
                         + " null", get("SELECT * FROM l ORDER BY id"));
            s.execute("CHECKPOINT");
            reopen();
        }
    }
}
