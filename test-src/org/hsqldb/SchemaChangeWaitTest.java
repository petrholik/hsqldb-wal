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
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

/**
 * A schema change in MVCC waits for the transactions of the other sessions,
 * not for the sessions that have none.
 */
@ForSubject(TransactionManagerMVCC.class)
public class SchemaChangeWaitTest extends WaitTestCase {

    private static final String[] USES = {
        "INSERT INTO t(id, v) VALUES (5, 5)", "UPDATE t SET v = v + 1",
        "DELETE FROM t WHERE v = 0", "SELECT v FROM t",
        "MERGE INTO t USING (VALUES (1)) AS x(i) ON t.id = x.i"
        + " WHEN MATCHED THEN UPDATE SET v = 3"
    };

    /**
     * The statement waits for a schema change and is not valid after it.
     */
    public void testStatementInvalidatedWhileWaiting() throws Exception {

        for (String change : new String[]{ "DROP TABLE t",
                                           "ALTER TABLE t DROP COLUMN v",
                                           "DROP SCHEMA PUBLIC CASCADE" }) {
            for (String use : USES) {
                for (boolean autoCommit : new boolean[]{ true, false }) {
                    String message = change + ", " + use + ", " + autoCommit;

                    open("MVCC");

                    Connection b     = connect();
                    Connection other = connect();
                    PreparedStatement p = b.prepareStatement(use);

                    b.setAutoCommit(autoCommit);
                    other.setAutoCommit(false);
                    other.createStatement()
                         .execute("INSERT INTO o VALUES (1)");

                    Running ddl = start(s, change);

                    assertTrue(message, ddl.runs());

                    Running statement = start(p);

                    assertTrue(message, statement.runs());
                    other.commit();
                    check(message, "ok", ddl);
                    check(message, "40001", statement);

                    // b has no transaction
                    check(
                        message,
                        "ok",
                        start(s, "CREATE TABLE PUBLIC.n(id INT)"));

                    // and goes on
                    Statement sb = b.createStatement();

                    check(
                        message,
                        "ok",
                        start(sb, "INSERT INTO n VALUES (7)"));

                    Running next = start(
                        s,
                        "ALTER TABLE n ADD COLUMN x INT");

                    if (autoCommit) {
                        check(message, "ok", next);
                    } else {
                        assertTrue(message, next.runs());
                        b.commit();
                        check(message, "ok", next);
                    }

                    assertEquals(message, "7", get(sb, "SELECT id FROM n"));
                    b.rollback();
                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    /**
     * The sessions had transactions before the mode was changed to MVCC.
     */
    public void testChangeToMvcc() throws Exception {

        for (String mode : MODES) {
            for (String end : new String[]{ "COMMIT", "ROLLBACK" }) {
                String message = mode + ", " + end;

                open(mode);

                Connection b  = connect();
                Statement  sb = b.createStatement();

                b.setAutoCommit(false);
                sb.execute("INSERT INTO o VALUES (1)");
                sb.execute("INSERT INTO o VALUES (2)");
                assertEquals(message, "2", get(sb, "SELECT COUNT(*) FROM o"));
                sb.execute(end);
                check(
                    message,
                    "ok",
                    start(s, "SET DATABASE TRANSACTION CONTROL MVCC"));
                check(message, "ok", start(s, "CREATE TABLE n(id INT)"));
                sb.execute("INSERT INTO n VALUES (7)");

                Running drop = start(s, "DROP TABLE n");

                assertTrue(message, drop.runs());
                b.commit();
                check(message, "ok", drop);
                assertEquals(
                    message,
                    end.equals("COMMIT")
                    ? "1 2"
                    : "",
                    get(s, "SELECT id FROM o ORDER BY id"));
                s.execute("SHUTDOWN");
            }
        }
    }

    /**
     * Sessions that only opened, or whose transactions ended in different
     * ways.
     */
    public void testIdleSessions() throws Exception {

        open("MVCC");

        Connection[] idle = new Connection[7];

        for (int i = 0; i < idle.length; i++) {
            idle[i] = connect();

            if (i > 0) {
                idle[i].setAutoCommit(i == 1);
            }
        }

        idle[1].createStatement().execute("UPDATE t SET v = 1 WHERE id = 1");

        for (int i = 2; i < idle.length; i++) {
            Statement statement = idle[i].createStatement();

            statement.execute("INSERT INTO o VALUES (" + i + ")");

            if (i == 4) {
                try {
                    statement.execute("INSERT INTO t VALUES (1, 1)");
                    fail();
                } catch (java.sql.SQLException e) {
                    assertEquals("23505", e.getSQLState());
                }
            }

            switch (i % 3) {

                case 0 :
                    idle[i].commit();
                    break;

                case 1 :
                    idle[i].rollback();
                    break;

                default :
                    statement.execute("SAVEPOINT p");
                    statement.execute("DELETE FROM o");
                    statement.execute("ROLLBACK TO SAVEPOINT p");
                    idle[i].commit();
            }
        }

        check("create", "ok", start(s, "CREATE TABLE n(id INT)"));
        check("alter", "ok", start(s, "ALTER TABLE o ADD COLUMN x INT"));
        check("drop", "ok", start(s, "DROP TABLE t"));
        assertEquals("2 3 5 6", get(s, "SELECT id FROM o ORDER BY id"));
        s.execute("SHUTDOWN");
    }
}
