/* Copyright (c) 2001-2026, The HSQL Development Group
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
 * Neither the name of the HSQL Development Group nor the names of its
 * contributors may be used to endorse or promote products derived from this
 * software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL HSQL DEVELOPMENT GROUP, HSQLDB.ORG,
 * OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */


package org.hsqldb.persist;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.Session;
import org.hsqldb.SqlInvariants;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.rights.GranteeManager;
import org.hsqldb.rights.User;
import org.hsqldb.testbase.ForSubject;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

/**
 * Replay of the .log after SHUTDOWN IMMEDIATELY of statements that act on
 * the session user. The log does not record the session user and is
 * replayed as the system user, which is shared by all databases in the JVM.
 * Each test reopens the database in the same JVM, so the log is replayed.
 */
@ForSubject(ScriptRunner.class)
public class LogReplaySessionUserTest extends TestCase {

    private File   dir;
    private File   dbFile;
    private String url;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir    = Files.createTempDirectory("hsqldb-log-replay").toFile();
        dbFile = new File(dir, "test");
        url = "jdbc:hsqldb:file:" + dbFile.getPath().replace('\\', '/');
    }

    protected void tearDown() throws Exception {

        try (Connection sa = connect("SA", "")) {
            execute(sa, "SHUTDOWN");
        } catch (SQLException e) {}

        File[] files = dir.listFiles();

        if (files != null) {
            for (File file : files) {
                deleteRecursively(file);
            }
        }

        dir.delete();
    }

    /**
     * Before the fix the replay set the initial schema of the system user
     * to null, the next log session failed with an NPE, the rest of the log
     * was skipped and the committed rows were lost. Every later replay in
     * the JVM failed in the same way.
     */
    public void testSetInitialSchemaDefault() throws Exception {

        createDatabase();

        try (Connection u = connect("U", "u")) {
            execute(u, "SET INITIAL SCHEMA DEFAULT");
        }

        insertAndCrash(1, 2);
        assertEquals(2, countRows());
        assertNull(initialSchema("U"));
        assertSystemUserUnchanged();

        // a second replay in the same JVM
        insertAndCrash(3);
        assertEquals(3, countRows());
    }

    public void testSetInitialSchema() throws Exception {

        createDatabase();

        try (Connection u = connect("U", "u")) {
            execute(u, "SET INITIAL SCHEMA S");
        }

        insertAndCrash(1, 2);
        assertEquals(2, countRows());
        assertEquals("S", initialSchema("U"));
        assertSystemUserUnchanged();

        try (Connection u = connect("U", "u")) {
            assertEquals("S", queryString(u, "VALUES CURRENT_SCHEMA"));
        }
    }

    public void testSetPassword() throws Exception {

        createDatabase();

        try (Connection u = connect("U", "u")) {
            execute(u, "SET PASSWORD 'u2'");
        }

        insertAndCrash(1, 2);
        assertEquals(2, countRows());
        assertSystemUserUnchanged();
        connect("U", "u2").close();

        try {
            connect("U", "u").close();
            fail("old password accepted after replay");
        } catch (SQLException e) {}
    }

    /**
     * A GRANT that the session user cannot make only issues a warning. When
     * logged, the replay as the system user granted the rights.
     */
    public void testGrantWithoutGrantOption() throws Exception {

        createDatabase();

        try (Connection u = connect("U", "u");
                Statement st = u.createStatement()) {
            st.execute("GRANT ALL ON PUBLIC.T TO X");
            assertNotNull(st.getWarnings());
        }

        insertAndCrash(1, 2);
        assertEquals(2, countRows());

        try (Connection sa = connect("SA", "")) {
            assertEquals(
                "0",
                queryString(
                    sa,
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLE_PRIVILEGES"
                    + " WHERE GRANTEE = 'X'"));
        }
    }

    /**
     * Users created by an external authentication function are not
     * persisted. ALTER USER for such a user in the log fails on replay, as
     * the user does not exist yet, and stops the replay.
     */
    public void testExternalUser() throws Exception {

        createDatabase();

        try (Connection sa = connect("SA", "");
                Connection u = connect("U", "u")) {

            // external authentication needs a Java function, which may be
            // disallowed by hsqldb.method_class_names; mark the user instead
            Session session = (Session) ((JDBCConnection) u).getSession();

            session.getUser().isExternalOnly = true;

            execute(sa, "CHECKPOINT");
            execute(u, "SET INITIAL SCHEMA S");
            execute(u, "SET PASSWORD 'u2'");
            execute(sa, "ALTER USER U SET INITIAL SCHEMA DEFAULT");
        }

        insertAndCrash(1, 2);
        assertEquals(2, countRows());
        assertSystemUserUnchanged();
    }

    /**
     * A log written before the fix, in the text format of older versions,
     * contains SET INITIAL SCHEMA and SET PASSWORD without the user name.
     * The user is unknown, so the statements are skipped and the rest of
     * the log is replayed.
     */
    public void testLogWithoutUserName() throws Exception {

        createDatabase();

        try (Connection sa = connect("SA", "")) {
            execute(sa, "CREATE TABLE T2(I INT)");
            execute(sa, "SHUTDOWN IMMEDIATELY");
        }

        // replace the log with one in the old text format
        Files.delete(new File(dir, "test.log").toPath());

        String eol = System.lineSeparator();
        String log = "/*C100*/SET SCHEMA PUBLIC" + eol
                     + "SET INITIAL SCHEMA DEFAULT" + eol
                     + "SET INITIAL SCHEMA S" + eol
                     + "SET PASSWORD DIGEST '0123456789abcdef0123456789abcdef'"
                     + eol + "DISCONNECT" + eol
                     + "/*C101*/SET SCHEMA PUBLIC" + eol
                     + "INSERT INTO T VALUES(1)" + eol
                     + "INSERT INTO T VALUES(2)" + eol + "COMMIT" + eol
                     + "DISCONNECT" + eol;

        Files.write(
            new File(dir, "test.log").toPath(),
            log.getBytes(StandardCharsets.ISO_8859_1),
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND);
        assertEquals(2, countRows());
        assertNull(initialSchema("U"));
        assertSystemUserUnchanged();
        connect("U", "u").close();

        // a second replay in the same JVM
        insertAndCrash(3);
        assertEquals(3, countRows());
    }

    /**
     * Creates table T, schema S and users U and X. U has SELECT on T
     * without grant option. Ends with a CHECKPOINT, so that the following
     * statements are only in the .log.
     */
    private void createDatabase() throws SQLException {

        try (Connection sa = connect("SA", "")) {
            execute(sa, "CREATE TABLE T(I INT)");
            execute(sa, "CREATE SCHEMA S AUTHORIZATION DBA");
            execute(sa, "CREATE USER U PASSWORD 'u'");
            execute(sa, "CREATE USER X PASSWORD 'x'");
            execute(sa, "GRANT SELECT ON T TO U");
            execute(sa, "CHECKPOINT");
        }
    }

    /**
     * Inserts committed rows and stops the database without a checkpoint.
     * The next connection reopens the database and replays the .log.
     */
    private void insertAndCrash(int... values) throws SQLException {

        try (Connection sa = connect("SA", "")) {
            for (int value : values) {
                execute(sa, "INSERT INTO T VALUES " + value);
            }

            execute(sa, "SHUTDOWN IMMEDIATELY");
        }
    }

    private int countRows() throws SQLException {

        try (Connection sa = connect("SA", "")) {
            return Integer.parseInt(queryString(sa, "SELECT COUNT(*) FROM T"));
        }
    }

    private String initialSchema(String user) throws SQLException {

        try (Connection sa = connect("SA", "")) {
            return queryString(
                sa,
                "SELECT INITIAL_SCHEMA FROM INFORMATION_SCHEMA.SYSTEM_USERS"
                + " WHERE USER_NAME = '" + user + "'");
        }
    }

    private static void assertSystemUserUnchanged() {

        User system = (User) GranteeManager.getSystemRole();

        assertSame(
            SqlInvariants.SYSTEM_SCHEMA_HSQLNAME,
            system.getInitialSchema());
        assertNull(system.getPasswordDigest());
    }

    private Connection connect(String user,
                               String password) throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    private static void execute(Connection c,
                                String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static String queryString(Connection c,
                                      String sql) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());

            return rs.getString(1);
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
        return new TestSuite(LogReplaySessionUserTest.class);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.run(suite());
    }
}
