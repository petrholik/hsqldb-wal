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

import junit.framework.TestCase;

/**
 * The word DEFAULT in INSERT, UPDATE and MERGE for CLOB and BLOB columns. Each
 * row has its own LOB with the same content as when the column is left out.
 */
public class LobDefaultTest extends TestCase {

    private static final String[] all = { "abc", "0102", "dom", "0a", "SA",
                                          null, "12", "x" };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:lobdefault", "SA", "");
        s = c.createStatement();

        s.execute("CREATE DOMAIN dc AS CLOB(20) DEFAULT 'dom'");
        s.execute("CREATE DOMAIN db AS BLOB DEFAULT X'0A'");
        s.execute("CREATE TABLE t(id INT PRIMARY KEY, c CLOB DEFAULT 'abc', b"
                  + " BLOB(9) DEFAULT X'0102', d dc, e db, u CLOB DEFAULT USER,"
                  + " n CLOB, i CLOB DEFAULT 12, v VARCHAR(5) DEFAULT 'x')");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private void check(int id, String... expected) throws SQLException {

        try (ResultSet rs = s.executeQuery(
                "SELECT c, CAST(b AS VARBINARY(9)), d, CAST(e AS VARBINARY(9)),"
                + " u, n, i, v FROM t WHERE id = " + id)) {
            assertTrue(rs.next());

            for (int i = 0; i < expected.length; i++) {
                assertEquals(id + ": " + (i + 1), expected[i],
                             rs.getString(i + 1));
            }
        }
    }

    public void testInsert() throws SQLException {

        s.execute("INSERT INTO t(id) VALUES (1)");
        check(1, all);
        s.execute("INSERT INTO t VALUES (2, DEFAULT, DEFAULT, DEFAULT, DEFAULT,"
                  + " DEFAULT, DEFAULT, DEFAULT, DEFAULT)");
        check(2, all);
        s.execute("INSERT INTO t(id, c, b) VALUES (3, DEFAULT, X'05'), (4,"
                  + " 'own', DEFAULT), (5, NULL, NULL), (6, DEFAULT, DEFAULT)");
        check(3, "abc", "05", "dom");
        check(4, "own", "0102", "dom");
        check(5, null, null, "dom");
        check(6, all);
        s.execute("INSERT INTO t(id) SELECT id + 10 FROM t WHERE id < 3");
        check(11, all);
        check(12, all);

        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO t(id, c, b, e) VALUES (?, DEFAULT, DEFAULT, ?)")) {
            for (int i = 20; i < 23; i++) {
                p.setInt(1, i);
                p.setBytes(2, new byte[]{ (byte) i });
                p.executeUpdate();
                check(i, "abc", "0102", "dom", Integer.toHexString(i), "SA",
                      null, "12", "x");
            }
        }
    }

    public void testUpdate() throws SQLException {

        String[] own = { "1", "01", "2", "02", "3", "4", "5", "6" };

        s.execute("INSERT INTO t VALUES (1, '1', X'01', '2', X'02', '3', '4',"
                  + " '5', '6')");
        s.execute("INSERT INTO t VALUES (2, '1', X'01', '2', X'02', '3', '4',"
                  + " '5', '6')");
        s.execute("UPDATE t SET c = DEFAULT WHERE id = 1");
        check(1, "abc", "01", "2", "02", "3", "4", "5", "6");
        s.execute("UPDATE t SET (b, d, e) = (DEFAULT, DEFAULT, DEFAULT) WHERE"
                  + " id = 1");
        check(1, "abc", "0102", "dom", "0a", "3", "4", "5", "6");
        s.execute("UPDATE t SET u = DEFAULT, n = DEFAULT, i = DEFAULT, v ="
                  + " DEFAULT WHERE id = 1");
        check(1, all);
        check(2, own);
        s.execute("UPDATE t SET c = DEFAULT, b = DEFAULT, d = DEFAULT, e ="
                  + " DEFAULT, u = DEFAULT, n = DEFAULT, i = DEFAULT, v ="
                  + " DEFAULT");
        check(1, all);
        check(2, all);
    }

    public void testMerge() throws SQLException {

        s.execute("INSERT INTO t(id, c, b) VALUES (1, 'x', X'01')");
        s.execute("MERGE INTO t USING (VALUES (1), (2)) x(i) ON t.id = x.i WHEN"
                  + " NOT MATCHED THEN INSERT (id, c, b, d, e, u, i) VALUES (x.i,"
                  + " DEFAULT, DEFAULT, DEFAULT, DEFAULT, DEFAULT, DEFAULT)"
                  + " WHEN MATCHED THEN UPDATE SET c = DEFAULT, b = DEFAULT");
        check(1, all);
        check(2, all);
    }

    /** a LOB of a deleted or changed row does not touch the other rows */
    public void testOwnLobOfEachRow() throws SQLException {

        s.execute("INSERT INTO t(id, c, b) VALUES (1, DEFAULT, DEFAULT), (2,"
                  + " DEFAULT, DEFAULT), (3, DEFAULT, DEFAULT)");
        s.execute("DELETE FROM t WHERE id = 1");
        s.execute("UPDATE t SET c = 'other', b = NULL WHERE id = 2");
        s.execute("CHECKPOINT");
        check(2, "other", null);
        check(3, all);
        c.setAutoCommit(false);
        s.execute("UPDATE t SET c = DEFAULT, b = DEFAULT WHERE id = 2");
        check(2, all);
        c.rollback();
        check(2, "other", null);
        c.commit();
        c.setAutoCommit(true);
        s.execute("CHECKPOINT");
        check(3, all);
    }

    /** other places where the default of a LOB is used */
    public void testDefinitions() throws SQLException {

        s.execute("INSERT INTO t(id) VALUES (1)");
        s.execute("ALTER TABLE t ADD COLUMN z CLOB DEFAULT 'new' NOT NULL");
        s.execute("ALTER TABLE t ALTER COLUMN n SET DEFAULT 'nn'");
        s.execute("ALTER TABLE t ALTER COLUMN c DROP DEFAULT");
        s.execute("INSERT INTO t(id, c, n, z) VALUES (2, DEFAULT, DEFAULT,"
                  + " DEFAULT)");

        try (ResultSet rs = s.executeQuery("SELECT c, n, z FROM t ORDER BY id"
                                           )) {
            assertTrue(rs.next());
            assertEquals("abc", rs.getString(1));
            assertEquals(null, rs.getString(2));
            assertEquals("new", rs.getString(3));
            assertTrue(rs.next());
            assertEquals(null, rs.getString(1));
            assertEquals("nn", rs.getString(2));
            assertEquals("new", rs.getString(3));
        }

        try {
            s.execute("CREATE TABLE w(c CLOB(2) DEFAULT 'abc')");
            fail();
        } catch (SQLException e) {
            assertEquals("22001", e.getSQLState());
        }

        s.execute("CREATE TABLE w(id INT, c CLOB DEFAULT 'a' CHECK (CHAR_LENGTH"
                  + "(c) < 3))");
        s.execute("INSERT INTO w VALUES (1, DEFAULT)");
        s.execute("CREATE TRIGGER g BEFORE UPDATE ON w REFERENCING NEW AS n FOR"
                  + " EACH ROW SET n.c = n.c || 'z'");
        s.execute("UPDATE w SET c = DEFAULT");

        try (ResultSet rs = s.executeQuery("SELECT c FROM w")) {
            rs.next();
            assertEquals("az", rs.getString(1));
        }
    }
}
