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
import java.io.StringReader;
import java.nio.file.Files;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import org.hsqldb.persist.LobManager;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A CHECKPOINT deletes also the LOBs that no row has ever used: the values in
 * the conditions of queries and those of refused and rolled back rows. They
 * stayed until a row with a LOB was deleted or updated.
 */
@ForSubject(LobManager.class)
public class UnusedLobTest extends WaitTestCase {

    private interface Use {
        void run(Connection c) throws Exception;
    }

    private static final Use[] uses = {

        // the condition of a query
        c -> {
            try (PreparedStatement p = c.prepareStatement(
                    "SELECT COUNT(*) FROM l WHERE c = ?")) {
                for (int i = 0; i < 20; i++) {
                    p.setString(1, "text " + i);
                    p.executeQuery().close();
                }
            }
        },

        // no row for the UPDATE and the DELETE
        c -> {
            try (PreparedStatement p = c.prepareStatement(
                    "UPDATE l SET c = ? WHERE id = -5")) {
                p.setString(1, "text");
                assertEquals(0, p.executeUpdate());
                p.setCharacterStream(1, new StringReader("text"));
                assertEquals(0, p.executeUpdate());
            }

            try (PreparedStatement p = c.prepareStatement(
                    "DELETE FROM l WHERE c = ?")) {
                p.setString(1, "no such text");
                assertEquals(0, p.executeUpdate());
            }
        },

        // a refused row
        c -> {
            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO l VALUES (1, ?)")) {
                p.setString(1, "text");
                p.executeUpdate();
                fail();
            } catch (SQLException e) {
                assertEquals("23505", e.getSQLState());
            }

            try (Statement q = c.createStatement()) {
                q.execute("INSERT INTO l VALUES (1, 'text')");
                fail();
            } catch (SQLException e) {
                assertEquals("23505", e.getSQLState());
            }
        },

        // rolled back rows
        c -> {
            c.setAutoCommit(false);

            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO l VALUES (?, ?)");
                 Statement q = c.createStatement()) {
                for (int i = 0; i < 5; i++) {
                    p.setInt(1, i + 10);
                    p.setString(2, "text");
                    p.execute();
                    q.execute("INSERT INTO l VALUES (" + (i + 20)
                              + ", 'text')");
                }
            }

            c.rollback();
            c.setAutoCommit(true);
        },

        // a row inserted and deleted by the same transaction
        c -> {
            c.setAutoCommit(false);

            try (Statement q = c.createStatement()) {
                q.execute("INSERT INTO l VALUES (10, 'text')");
                q.execute("DELETE FROM l WHERE id = 10");
            }

            c.commit();
            c.setAutoCommit(true);
        },

        // a Clob of the program
        c -> {
            Clob clob = c.createClob();

            clob.setString(1, "text");
            clob.free();
        },

        // calculated values
        c -> {
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery(
                     "SELECT c || 'x', CAST('a' AS CLOB(10)) FROM l")) {
                while (r.next()) {
                    assertEquals("firstx", r.getString(1));
                    assertEquals("a", r.getString(2));
                }
            }
        }
    };

    protected void setUp() throws Exception {
        create("MVLOCKS");
    }

    private void create(String mode) throws Exception {
        open(mode);
        s.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB(1M))");
        s.execute("INSERT INTO l VALUES (1, 'first')");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private static int getLobCount(Statement q) throws SQLException {
        return Integer.parseInt(
            get(q, "SELECT COUNT(*) FROM SYSTEM_LOBS.LOB_IDS"));
    }

    private void checkUse(String message, Connection c,
                          Use use) throws Exception {

        // a third run finds the state of the first two
        for (int i = 0; i < 3; i++) {
            use.run(c);

            // the first one keeps the values that are possibly still read
            s.execute("CHECKPOINT");
            s.execute("CHECKPOINT");
            assertEquals(message + i, 1, getLobCount(s));
            assertEquals(message + i, "1 first",
                         get(s, "SELECT id, CAST(c AS VARCHAR(9)) FROM l"));
        }
    }

    public void testUses() throws Exception {

        for (String mode : MODES) {
            s.execute("SHUTDOWN");
            create(mode);

            try (Connection c = connect()) {
                for (int i = 0; i < uses.length; i++) {
                    checkUse(mode + " " + i + " ", c, uses[i]);
                }
            }
        }
    }

    public void testUsesOverNetwork() throws Exception {

        for (boolean isHttp : new boolean[]{ false, true }) {
            Server server = startServer(db, isHttp);

            try (Connection c = connect(server)) {
                for (int i = 0; i < uses.length; i++) {
                    if (isHttp && i != 1 && i != 2) {
                        continue;
                    }

                    checkUse("http " + isHttp + " " + i + " ", c, uses[i]);
                }
            } finally {
                server.stop();
            }
        }
    }

    /**
     * When only new LOBs were created, the first CHECKPOINT does not delete the
     * values of a result that a program still reads.
     */
    public void testResultIsReadAfterCheckpoint() throws Exception {

        s.execute("INSERT INTO l VALUES (2, 'second')");
        s.execute("CHECKPOINT");

        try (Connection c = connect();
             Statement q = c.createStatement();
             ResultSet r = q.executeQuery(
                 "SELECT c || 'x' FROM l ORDER BY id")) {
            assertTrue(r.next());

            Clob clob = r.getClob(1);

            s.execute("INSERT INTO l VALUES (3, 'third')");
            s.execute("CHECKPOINT");
            assertEquals("firstx", clob.getSubString(1, 6));
            assertTrue(r.next());
            assertEquals("secondx", r.getString(1));
        }

        s.execute("CHECKPOINT");
        assertEquals(3, getLobCount(s));
    }

    /** a transaction that is still open keeps its LOBs */
    public void testOpenTransaction() throws Exception {

        for (String mode : MODES) {
            s.execute("SHUTDOWN");
            create(mode);

            try (Connection c = connect();
                 Statement q = c.createStatement();
                 PreparedStatement p = c.prepareStatement(
                     "INSERT INTO l VALUES (?, ?)")) {
                c.setAutoCommit(false);

                for (int i = 2; i < 6; i++) {
                    p.setInt(1, i);
                    p.setString(2, "text " + i);
                    p.execute();

                    if (i % 2 == 0) {

                        // waits for the end of the transaction
                        Running r = start(s, "CHECKPOINT");

                        assertTrue(mode, r.runs());
                        c.commit();
                        check(mode, "ok", r);
                    } else {
                        c.commit();
                        s.execute("CHECKPOINT");
                    }
                }

                assertEquals(mode, "text 2 text 3 text 4 text 5",
                             get(q, "SELECT CAST(c AS VARCHAR(9)) FROM l"
                                    + " WHERE id > 1 ORDER BY id"));
                c.commit();
            }

            s.execute("CHECKPOINT");
            s.execute("CHECKPOINT");
            assertEquals(mode, 5, getLobCount(s));
        }
    }

    /** the space is used again, also after the database was opened again */
    public void testFile() throws Exception {

        File   dir = Files.createTempDirectory("lobs").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";
        File   lobs = new File(dir, "db.lobs");
        char[] text = new char[100000];

        Arrays.fill(text, 'x');

        try {
            for (int i = 0; i < 3; i++) {
                try (Connection c = DriverManager.getConnection(url, "SA", "");
                     Statement q = c.createStatement()) {
                    if (i == 0) {
                        q.execute("CREATE TABLE l(id INT, c CLOB(1M))");
                        q.execute("INSERT INTO l VALUES (0, 'first')");
                    } else {

                        // the values that were left before the SHUTDOWN
                        assertTrue(getLobCount(q) > 1);
                        q.execute("CHECKPOINT");
                        assertEquals("open " + i, 1, getLobCount(q));
                        assertTrue(lobs.length() < 100000);
                    }

                    for (int j = 0; j < 5; j++) {
                        find(c, new String(text));
                        q.execute("CHECKPOINT");
                        q.execute("CHECKPOINT");
                        assertEquals(i + " " + j, 1, getLobCount(q));
                        assertTrue("length " + lobs.length(),
                                   lobs.length() < 100000);
                    }

                    find(c, new String(text));
                    assertTrue(lobs.length() > 200000);
                    assertEquals("first",
                                 get(q, "SELECT CAST(c AS VARCHAR(9)) FROM l"));

                    // the second time without writing the .script
                    q.execute(i == 1 ? "SHUTDOWN IMMEDIATELY"
                                     : "SHUTDOWN");
                }
            }
        } finally {

            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }

    private static void find(Connection c, String text) throws SQLException {

        try (PreparedStatement p = c.prepareStatement(
                "SELECT COUNT(*) FROM l WHERE c = ?")) {
            p.setString(1, text);
            p.executeQuery().close();
        }
    }

    /** the LOBs that are used stay in all cases */
    public void testUsedLobs() throws Exception {

        try (Connection c = connect();
             PreparedStatement p = c.prepareStatement(
                 "INSERT INTO l VALUES (?, ?)")) {
            for (int i = 2; i < 100; i++) {
                p.setInt(1, i);
                p.setString(2, "text " + i);
                p.execute();
                find(c, "unused " + i);

                if (i % 7 == 0) {
                    s.execute("DELETE FROM l WHERE id = " + (i - 3));
                }

                if (i % 5 == 0) {
                    s.execute("UPDATE l SET id = id WHERE id = " + (i - 1));
                }

                if (i % 3 == 0) {
                    s.execute("CHECKPOINT");
                }

                assertEquals("", get(s, "SELECT id FROM l WHERE id > 1 AND"
                    + " CAST(c AS VARCHAR(20)) <> 'text ' || id"));
            }
        }

        s.execute("CHECKPOINT");
        s.execute("CHECKPOINT");
        assertEquals(get(s, "SELECT COUNT(*) FROM l"),
                     String.valueOf(getLobCount(s)));
    }

    /** the changes are counted from zero when nothing could be deleted */
    public void testCountOfChanges() throws Exception {

        LobManager manager = getSession(admin).getDatabase().lobManager;

        s.execute("UPDATE l SET id = id");
        assertTrue(manager.getUsageChanged() > 0);
        s.execute("CHECKPOINT");
        assertEquals(0, manager.getUsageChanged());
        s.execute("DELETE FROM l");
        assertTrue(manager.getUsageChanged() > 0);
        s.execute("CHECKPOINT");
        assertEquals(0, manager.getUsageChanged());
        assertEquals(0, getLobCount(s));
    }
}
