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
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A CLOB or BLOB that is the value of a session variable is not deleted by a
 * CHECKPOINT. It was deleted by the second one, or by the first one after the
 * row it came from was deleted.
 */
@ForSubject(SessionContext.class)
public class LobVariableTest extends WaitTestCase {

    private static final String values = "VALUES (CAST(v AS VARCHAR(20)),"
                                         + " CAST(b AS VARBINARY(20)))";

    protected void setUp() throws Exception {
        create("MVLOCKS");
    }

    private void create(String mode) throws Exception {
        open(mode);
        s.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB(1M),"
                  + " b BLOB(1M))");
        s.execute("CREATE PROCEDURE store(x INT, y CLOB(1M), z BLOB(1M))"
                  + " MODIFIES SQL DATA INSERT INTO l VALUES (x, y, z)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /** a checkpoint deletes LOBs only when some have become unused */
    private void checkpoint(int count) throws SQLException {

        for (int i = 0; i < count; i++) {
            s.execute("INSERT INTO l VALUES (-1, 'unused', X'00')");
            s.execute("DELETE FROM l WHERE id = -1");
            s.execute("CHECKPOINT");
        }
    }

    private String getLobCount() throws SQLException {
        return get(s, "SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS");
    }

    private void checkVariables(String message,
                                Connection c) throws Exception {

        try (Statement q = c.createStatement()) {
            q.execute("DECLARE v CLOB(1000);");
            q.execute("DECLARE b BLOB(1000) DEFAULT X'0102';");
            assertEquals(message, "null 0102", get(q, values));
            q.execute("SET v = 'text'");

            for (int i = 0; i < 3; i++) {
                checkpoint(i);
                assertEquals(message + i, "text 0102", get(q, values));
            }

            // a new value and no value
            q.execute("SET v = v || ' 2'");
            q.execute("SET b = NULL");
            checkpoint(2);
            assertEquals(message, "text 2 null", get(q, values));
            assertEquals(message, "1", getLobCount());

            // stored in a row, changed and stored again
            q.execute("CALL store(1, v, b)");
            q.execute("DELETE FROM l");
            checkpoint(2);
            q.execute("SET b = X'03'");
            q.execute("CALL store(2, v, b)");
            checkpoint(2);
            assertEquals(message, "text 2 03", get(q, values));
            assertEquals(message, "2 text 2 03",
                         get(q, "SELECT id, CAST(c AS VARCHAR(20)),"
                                + " CAST(b AS VARBINARY(20)) FROM l"));
        }

        c.close();
        assertEquals(message, "2 text 2 03",
                     get(s, "SELECT id, CAST(c AS VARCHAR(20)),"
                            + " CAST(b AS VARBINARY(20)) FROM l"));
        s.execute("DELETE FROM l");
        checkpoint(1);
        assertEquals(message, "0", getLobCount());
    }

    public void testVariables() throws Exception {

        for (String mode : MODES) {
            s.execute("SHUTDOWN");
            create(mode);
            checkVariables(mode + " ", connect());
        }
    }

    public void testVariablesOverNetwork() throws Exception {

        for (boolean isHttp : new boolean[]{ false, true }) {
            Server server = startServer(db, isHttp);

            try {
                checkVariables("http " + isHttp + " ", connect(server));
            } finally {
                server.stop();
            }
        }
    }

    /** the row is deleted, the variable keeps its value */
    public void testValueOfADeletedRow() throws Exception {

        try (Connection c = connect();
             Statement q = c.createStatement()) {
            q.execute("DECLARE v CLOB(1000);");
            q.execute("DECLARE b BLOB(1000);");
            s.execute("INSERT INTO l VALUES (1, 'row', X'0A')");
            q.execute("SET v = (SELECT c FROM l)");
            q.execute("SET b = (SELECT b FROM l)");
            s.execute("DELETE FROM l");
            checkpoint(3);
            assertEquals("row 0A", get(q, values).toUpperCase()
                                                 .replace("ROW", "row"));
            assertEquals("2", getLobCount());
        }

        checkpoint(1);
        assertEquals("0", getLobCount());
    }

    /** a transaction that is rolled back does not change the variables */
    public void testTransactions() throws Exception {

        try (Connection c = connect();
             Statement q = c.createStatement()) {
            c.setAutoCommit(false);
            q.execute("DECLARE v CLOB(1000);");
            q.execute("DECLARE b BLOB(1000);");
            q.execute("SET v = 'one'");
            q.execute("SET b = X'01'");
            q.execute("CALL store(1, v, b)");
            c.rollback();
            checkpoint(2);
            assertEquals("one 01", get(q, values));
            q.execute("CALL store(1, v, b)");
            q.execute("SET v = 'two'");
            c.commit();
            checkpoint(2);
            assertEquals("two 01", get(q, values));
            assertEquals("1 one 01",
                         get(q, "SELECT id, CAST(c AS VARCHAR(20)),"
                                + " CAST(b AS VARBINARY(20)) FROM l"));
            c.commit();
        }
    }

    /** each session has its own variables, and they end with the session */
    public void testSeveralSessions() throws Exception {

        Connection[] c = { connect(), connect(), connect() };
        Statement[]  q = new Statement[c.length];

        for (int i = 0; i < c.length; i++) {
            q[i] = c[i].createStatement();

            q[i].execute("DECLARE a INT DEFAULT 1;");
            q[i].execute("DECLARE v CLOB(1000) DEFAULT 'v" + i + "';");
            q[i].execute("DECLARE b BLOB(1000) DEFAULT X'0" + i + "';");
            q[i].execute("DECLARE d VARCHAR(10) DEFAULT 'text';");
        }

        checkpoint(3);

        for (int i = 0; i < c.length; i++) {
            assertEquals("v" + i + " 0" + i, get(q[i], values));
        }

        assertEquals("6", getLobCount());
        c[0].close();
        checkpoint(1);
        assertEquals("4", getLobCount());
        q[1].execute("ALTER SESSION RESET ALL");
        checkpoint(1);
        assertEquals("2", getLobCount());
        assertEquals("v2 02", get(q[2], values));
        c[1].close();
        c[2].close();
        checkpoint(1);
        assertEquals("0", getLobCount());
    }
}
