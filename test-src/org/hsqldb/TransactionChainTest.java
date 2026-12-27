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

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * COMMIT and ROLLBACK with AND [NO] CHAIN.
 */
@ForSubject(StatementSession.class)
public class TransactionChainTest extends TestCase {

    private static final String[] MODES   = { "LOCKS", "MVLOCKS", "MVCC" };
    private static final String[] CHAIN   = {
        "COMMIT AND CHAIN", "COMMIT WORK AND CHAIN", "ROLLBACK AND CHAIN",
        "ROLLBACK WORK AND CHAIN"
    };
    private static final String[] NO_CHAIN = {
        "COMMIT", "COMMIT WORK", "COMMIT AND NO CHAIN",
        "COMMIT WORK AND NO CHAIN", "ROLLBACK", "ROLLBACK WORK",
        "ROLLBACK AND NO CHAIN", "ROLLBACK WORK AND NO CHAIN"
    };

    private Connection c;
    private Connection other;
    private Statement  s;
    private Statement  so;

    protected void setUp() throws Exception {

        c     = connect();
        other = connect();
        s     = c.createStatement();
        so    = other.createStatement();

        s.execute("CREATE TABLE t(chain INT)");
        c.setAutoCommit(false);
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:mem:chain", "SA", "");
    }

    protected void tearDown() throws Exception {
        so.execute("SHUTDOWN IMMEDIATELY");
    }

    private static String get(
            Statement statement,
            String sql)
            throws SQLException {

        try (ResultSet rs = statement.executeQuery(sql)) {
            rs.next();

            return rs.getString(1);
        }
    }

    private static void refuse(
            String state,
            Statement statement,
            String sql) {

        try {
            statement.execute(sql);
        } catch (SQLException e) {
            assertEquals(sql, state, e.getSQLState());

            return;
        }

        fail(sql);
    }

    private void checkEnd(String end, boolean isChain) throws Exception {

        String count = get(so, "SELECT COUNT(*) FROM t");

        s.execute("SET TRANSACTION ISOLATION LEVEL SERIALIZABLE");
        s.execute("SAVEPOINT p");
        s.execute("INSERT INTO t VALUES (1)");
        s.execute(end);

        if (end.startsWith("COMMIT")) {
            count = String.valueOf(Integer.parseInt(count) + 1);
        }

        assertEquals(end, count, get(so, "SELECT COUNT(*) FROM t"));
        refuse("3B001", s, "ROLLBACK TO SAVEPOINT p");
        assertEquals(
            end,
            isChain
            ? "SERIALIZABLE"
            : "READ COMMITTED",
            get(s, "VALUES ISOLATION_LEVEL()"));

        // the properties hold for one more transaction
        assertEquals(end, count, get(s, "SELECT COUNT(*) FROM t"));
        s.execute("COMMIT");
        assertEquals(
            end,
            "READ COMMITTED",
            get(s, "VALUES ISOLATION_LEVEL()"));
        s.execute("COMMIT");

        // the access mode
        s.execute("SET TRANSACTION READ ONLY");
        get(s, "SELECT COUNT(*) FROM t");
        s.execute(end);

        if (isChain) {
            refuse("25006", s, "INSERT INTO t VALUES (2)");
            s.execute(end);
            refuse("25006", s, "INSERT INTO t VALUES (2)");
            s.execute("ROLLBACK");
        }

        s.execute("INSERT INTO t VALUES (2)");
        s.execute("ROLLBACK");
        assertEquals(end, count, get(so, "SELECT COUNT(*) FROM t"));
    }

    public void testEndOfTransaction() throws Exception {

        for (String mode : MODES) {
            c.commit();
            so.execute("SET DATABASE TRANSACTION CONTROL " + mode);

            for (String end : CHAIN) {
                checkEnd(end, true);
            }

            for (String end : NO_CHAIN) {
                checkEnd(end, false);
            }
        }
    }

    public void testWithoutTransaction() throws Exception {

        for (boolean autoCommit : new boolean[]{ false, true }) {
            c.setAutoCommit(autoCommit);

            for (String end : CHAIN) {
                s.execute(end);
                s.execute(end);
            }

            for (String end : NO_CHAIN) {
                s.execute(end);
            }
        }

        s.execute("INSERT INTO t VALUES (3)");
        assertEquals("1", get(so, "SELECT COUNT(*) FROM t"));
    }

    /**
     * A prepared statement is compiled again after a change of the schema.
     */
    public void testPrepared() throws Exception {

        int count = 0;

        for (String[] list : new String[][]{ CHAIN, NO_CHAIN }) {
            for (String end : list) {
                PreparedStatement p = c.prepareStatement(end);

                for (int i = 0; i < 3; i++) {
                    s.execute("SET TRANSACTION ISOLATION LEVEL SERIALIZABLE");
                    s.execute("INSERT INTO t VALUES (1)");
                    p.execute();

                    if (end.startsWith("COMMIT")) {
                        count++;
                    }

                    assertEquals(
                        end + " " + i,
                        list == CHAIN
                        ? "SERIALIZABLE"
                        : "READ COMMITTED",
                        get(s, "VALUES ISOLATION_LEVEL()"));
                    c.commit();
                    assertEquals(
                        end + " " + i,
                        String.valueOf(count),
                        get(so, "SELECT COUNT(*) FROM t"));
                    so.execute("CREATE TABLE a(i INT)");
                    so.execute("DROP TABLE a");
                }
            }
        }
    }

    public void testWrongStatements() throws Exception {

        for (String end : new String[]{ "COMMIT", "ROLLBACK" }) {
            refuse("42590", s, end + " AND");
            refuse("42590", s, end + " AND NO");
            refuse("42581", s, end + " CHAIN");
            refuse("42581", s, end + " NO CHAIN");
            refuse("42581", s, end + " AND WORK");
            refuse("42581", s, end + " AND CHAIN 1");
            refuse("42581", s, end + " AND NO NO CHAIN");
            refuse(
                "42581",
                s,
                "CREATE PROCEDURE p() MODIFIES SQL DATA BEGIN ATOMIC " + end
                + " AND CHAIN; END");
        }
    }

    public void testNames() throws Exception {

        s.execute("CREATE TABLE chain(chain INT, path INT)");
        s.execute("INSERT INTO chain(chain) VALUES (1)");
        s.execute("UPDATE chain SET chain = chain + 1 WHERE chain.chain = 1");
        assertEquals(
            "2",
            get(s, "SELECT chain.chain chain FROM chain chain"));
        s.execute("CREATE FUNCTION chain(chain INT) RETURNS INT RETURN chain");
        assertEquals("5", get(s, "VALUES chain(5)"));
    }
}
