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
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

/**
 * SET TRANSACTION and START TRANSACTION change the settings of one
 * transaction. The next one has the settings of the session again.
 */
@ForSubject(Session.class)
public class TransactionCharacteristicsTest extends WaitTestCase {

    /** the settings, the level, and true when nothing can be changed */
    private static final Object[][] SETTINGS = {
        { "ISOLATION LEVEL READ UNCOMMITTED", "READ COMMITTED", true },
        { "ISOLATION LEVEL READ COMMITTED", "READ COMMITTED", false },
        { "ISOLATION LEVEL REPEATABLE READ", "SERIALIZABLE", false },
        { "ISOLATION LEVEL SERIALIZABLE", "SERIALIZABLE", false },
        { "READ ONLY", "READ COMMITTED", true },
        { "READ WRITE", "READ COMMITTED", false },
        { "READ ONLY, ISOLATION LEVEL SERIALIZABLE", "SERIALIZABLE", true },
        { "READ WRITE, ISOLATION LEVEL SERIALIZABLE", "SERIALIZABLE", false },
        { "READ ONLY, ISOLATION LEVEL READ UNCOMMITTED", "READ COMMITTED",
          true }
    };

    private static String getLevel(Statement s) throws SQLException {
        return get(s, "VALUES ISOLATION_LEVEL()");
    }

    private static String run(Action action) {

        try {
            action.run();

            return "ok";
        } catch (SQLException e) {
            return e.getSQLState();
        } catch (Exception e) {
            return e.toString();
        }
    }

    /** Tries to change data in several ways. */
    private static void checkWrite(
            String message,
            boolean isReadOnly,
            Statement s,
            PreparedStatement prepared)
            throws SQLException {

        String expected = isReadOnly
                          ? "25006"
                          : "ok";

        for (String sql : new String[] {
            "INSERT INTO t VALUES (10, 1)", "UPDATE t SET v = 7 WHERE id = 10",
            "DELETE FROM t WHERE id = 10",
            "MERGE INTO t USING (VALUES (1)) x(i) ON id = i"
            + " WHEN MATCHED THEN UPDATE SET v = 0"
        }) {
            assertEquals(message + ": " + sql, expected,
                         run(() -> s.execute(sql)));
        }

        assertEquals(message + ": prepared", expected,
                     run(() -> prepared.execute()));

        // reading is always possible
        assertEquals(message, "2", get(s, "SELECT COUNT(*) FROM t"));
    }

    /** Creates the settings in the present transaction model. */
    private void checkSettings(String mode, String start) throws Exception {

        open(mode);

        Connection        c        = connect();
        Statement         sc       = c.createStatement();
        PreparedStatement prepared = c.prepareStatement(
            "UPDATE t SET v = 0 WHERE id = 2");

        c.setAutoCommit(false);
        checkWrite(mode, false, sc, prepared);
        c.commit();

        for (Object[] setting : SETTINGS) {
            boolean isReadOnly = (Boolean) setting[2];

            for (String end : new String[] {
                "COMMIT", "ROLLBACK", "COMMIT AND NO CHAIN"
            }) {
                String message = mode + ", " + start + " " + setting[0]
                                 + ", " + end;

                sc.execute(start + " " + setting[0]);
                checkWrite(message, isReadOnly, sc, prepared);
                sc.execute(end);

                // the next transaction
                assertEquals(message, "READ COMMITTED", getLevel(sc));
                assertFalse(message, c.isReadOnly());
                checkWrite(message, false, sc, prepared);
                c.commit();
            }

            // the same settings are used
            String message = mode + ", " + start + " " + setting[0]
                             + ", chain";

            sc.execute(start + " " + setting[0]);
            checkWrite(message, isReadOnly, sc, prepared);
            sc.execute("COMMIT AND CHAIN");
            checkWrite(message, isReadOnly, sc, prepared);
            sc.execute("ROLLBACK AND CHAIN");
            checkWrite(message, isReadOnly, sc, prepared);
            c.rollback();
            checkWrite(message, false, sc, prepared);
            c.commit();

            // set twice before the transaction, the last one is used
            if (start.startsWith("SET")) {
                sc.execute(start + " ISOLATION LEVEL READ UNCOMMITTED");
                sc.execute(start + " ISOLATION LEVEL SERIALIZABLE");
                checkWrite(message, false, sc, prepared);
                c.commit();
            }
        }

        admin.createStatement().execute("SHUTDOWN");
    }

    public void testSetTransaction() throws Exception {
        for (String mode : MODES) {
            checkSettings(mode, "SET TRANSACTION");
        }
    }

    public void testStartTransaction() throws Exception {
        for (String mode : MODES) {
            checkSettings(mode, "START TRANSACTION");
        }
    }

    /**
     * In autocommit mode the settings are those of the next statement.
     */
    public void testAutoCommit() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Connection c  = connect();
            Statement  sc = c.createStatement();

            for (Object[] setting : SETTINGS) {
                String message = mode + ", " + setting[0];

                sc.execute("SET TRANSACTION " + setting[0]);
                assertEquals(message,
                             (Boolean) setting[2]
                             ? "25006"
                             : "ok",
                             run(() -> sc.execute(
                                 "INSERT INTO o VALUES (1)")));

                // a refused statement has not started a transaction
                c.rollback();
                assertEquals(message, "READ COMMITTED", getLevel(sc));
                sc.execute("INSERT INTO o VALUES (2)");
                sc.execute("DELETE FROM o");
            }

            admin.createStatement().execute("SHUTDOWN");
        }
    }

    /**
     * The settings of the session are used after those of a transaction.
     */
    public void testSessionCharacteristics() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Connection        c        = connect();
            Statement         sc       = c.createStatement();
            PreparedStatement prepared = c.prepareStatement(
                "UPDATE t SET v = 0 WHERE id = 2");

            c.setAutoCommit(false);
            sc.execute("SET SESSION CHARACTERISTICS AS TRANSACTION"
                       + " ISOLATION LEVEL SERIALIZABLE");
            sc.execute("SET TRANSACTION ISOLATION LEVEL READ UNCOMMITTED");
            checkWrite(mode, true, sc, prepared);
            c.commit();
            assertEquals(mode, "SERIALIZABLE", getLevel(sc));
            checkWrite(mode, false, sc, prepared);
            c.commit();

            // read only by default
            sc.execute("SET SESSION CHARACTERISTICS AS TRANSACTION READ ONLY");
            checkWrite(mode, true, sc, prepared);
            c.commit();
            sc.execute("SET TRANSACTION READ WRITE");
            checkWrite(mode, false, sc, prepared);
            c.commit();
            checkWrite(mode, true, sc, prepared);
            c.commit();
            assertTrue(mode, c.isReadOnly());
            c.setReadOnly(false);
            checkWrite(mode, false, sc, prepared);
            c.commit();

            // the methods of JDBC
            for (int level : new int[] {
                Connection.TRANSACTION_READ_UNCOMMITTED,
                Connection.TRANSACTION_READ_COMMITTED,
                Connection.TRANSACTION_REPEATABLE_READ,
                Connection.TRANSACTION_SERIALIZABLE
            }) {
                c.setTransactionIsolation(level);
                checkWrite(mode + ", " + level, false, sc, prepared);
                c.rollback();
                sc.execute("SET TRANSACTION ISOLATION LEVEL READ UNCOMMITTED");
                checkWrite(mode + ", " + level, true, sc, prepared);
                c.rollback();
                checkWrite(mode + ", " + level, false, sc, prepared);
                c.rollback();
            }

            admin.createStatement().execute("SHUTDOWN");
        }
    }

    /**
     * The settings cannot be changed in a transaction.
     */
    public void testActiveTransaction() throws Exception {

        for (String mode : MODES) {
            open(mode);

            Connection c  = connect();
            Statement  sc = c.createStatement();

            c.setAutoCommit(false);
            sc.execute("INSERT INTO o VALUES (1)");

            for (Object[] setting : SETTINGS) {
                assertEquals(mode + ", " + setting[0], "25001",
                             run(() -> sc.execute("SET TRANSACTION "
                                                  + setting[0])));
            }

            sc.execute("INSERT INTO o VALUES (2)");
            c.commit();
            assertEquals(mode, "1 2", get(s, "SELECT id FROM o ORDER BY id"));
            admin.createStatement().execute("SHUTDOWN");
        }
    }
}
