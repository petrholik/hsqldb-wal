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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * A foreign key is refused when the values of its columns are compared in
 * another way than the values of the referenced columns. With all other types
 * each row has a parent after all changes.
 */
@ForSubject(TableWorks.class)
public class ForeignKeyTypesTest extends TestCase {

    // types with the same first element can reference each other
    private static final String[][] types = {
        { "text", "VARCHAR(10)" }, { "text", "VARCHAR(20)" },
        { "text", "CHAR(5)" }, { "ucc", "VARCHAR(10) COLLATE SQL_TEXT_UCC" },
        { "ucc", "VARCHAR_IGNORECASE(20)" },
        { "no pad", "VARCHAR(10) COLLATE no_pad" },
        { "czech", "VARCHAR(10) COLLATE \"Czech\"" },
        { "czech", "CHAR(5) COLLATE \"Czech\"" },
        { "english", "VARCHAR(10) COLLATE \"English 0\"" },
        { "binary", "BINARY(4)" }, { "binary", "BINARY(6)" },
        { "varbinary", "VARBINARY(4)" }, { "varbinary", "VARBINARY(6)" },
        { "small double", "INT" }, { "small double", "SMALLINT" },
        { "small double", "DECIMAL(8,2)" }, { "small", "BIGINT" },
        { "small", "DECIMAL(20)" }, { "double", "DOUBLE" },
        { "date", "DATE" }, { "timestamp", "TIMESTAMP(0)" },
        { "timestamp", "TIMESTAMP(6)" },
        { "zone", "TIMESTAMP(3) WITH TIME ZONE" }, { "boolean", "BOOLEAN" },
        { "interval", "INTERVAL DAY(3)" },
        { "interval", "INTERVAL HOUR(4) TO SECOND" },
        { "month", "INTERVAL YEAR(2) TO MONTH" }
    };
    private static final String[][] values = {
        { "'a'", "'A'", "'a '", "'b'", "'\u00e1'", "''" },
        { "X'01'", "X'0100'", "X'01000000'", "X'02'", "X''" },
        { "1", "1.5", "9007199254740993", "9007199254740992", "0" },
        { "TIMESTAMP '2020-01-01 00:00:00'",
          "TIMESTAMP '2020-01-01 10:00:00'",
          "TIMESTAMP '2020-01-01 10:00:00.5'" },
        { "TRUE", "FALSE" },
        { "INTERVAL '24' HOUR", "INTERVAL '1' DAY", "INTERVAL '25' HOUR" },
        { "INTERVAL '12' MONTH", "INTERVAL '1' YEAR", "INTERVAL '1' MONTH" }
    };
    private static final String[] actions = {
        "", " ON DELETE CASCADE ON UPDATE CASCADE",
        " ON DELETE SET NULL ON UPDATE SET NULL"
    };
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        open("jdbc:hsqldb:mem:" + getName());
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    private void open(String url) throws SQLException {
        connection = DriverManager.getConnection(url, "SA", "");
        st         = connection.createStatement();
    }

    private String getState(String sql) {

        try {
            st.execute(sql);

            return "00000";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private int getInt(String sql) throws SQLException {

        try (ResultSet rs = st.executeQuery(sql)) {
            rs.next();

            return rs.getInt(1);
        }
    }

    private static boolean isAllowed(String[] a, String[] b) {
        return a[0].contains(b[0]) || b[0].contains(a[0]);
    }

    public void testTypes() throws Exception {

        st.execute("CREATE COLLATION no_pad FOR INFORMATION_SCHEMA.SQL_TEXT"
                   + " FROM INFORMATION_SCHEMA.SQL_TEXT NO PAD");

        for (String[] parent : types) {
            for (String[] child : types) {
                String message = parent[1] + " <- " + child[1];

                for (String action : actions) {
                    checkTypes(message + action, parent[1], child[1], action,
                               isParent(parent, child));
                }
            }
        }
    }

    private static boolean isParent(String[] parent, String[] child) {

        Set<String> groups = new HashSet<>(Arrays.asList("text", "ucc",
            "no pad", "czech", "english", "binary", "varbinary", "date",
            "timestamp", "zone", "boolean", "interval", "month"));

        return groups.contains(parent[0])
               ? parent[0].equals(child[0])
               : !groups.contains(child[0]) && isAllowed(parent, child);
    }

    private void checkTypes(String message, String parent, String child,
                            String action,
                            boolean isAllowed) throws SQLException {

        st.execute("CREATE TABLE p (a " + parent + " PRIMARY KEY)");
        st.execute("CREATE TABLE c (n INT, a " + child + ")");

        String expected = isAllowed
                          ? "00000"
                          : "42562";
        String key      = "FOREIGN KEY (a) REFERENCES p" + action;

        assertEquals(message, expected, getState("ALTER TABLE c ADD " + key));
        assertEquals(message, expected,
                     getState("CREATE TABLE d (n INT, a " + child + ", " + key
                              + ")"));
        assertEquals(message, expected,
                     getState("CREATE TABLE e (n INT, a " + child
                              + " REFERENCES p" + action + ")"));
        st.execute("CREATE TABLE f (n INT)");
        assertEquals(message, expected,
                     getState("ALTER TABLE f ADD COLUMN a " + child
                              + " REFERENCES p" + action));

        if (isAllowed) {
            for (String[] list : values) {
                checkValues(message, list);
            }
        }

        st.execute("DROP TABLE f");
        st.execute("DROP TABLE e IF EXISTS");
        st.execute("DROP TABLE d IF EXISTS");
        st.execute("DROP TABLE c");
        st.execute("DROP TABLE p");
    }

    private void checkValues(String message,
                             String[] list) throws SQLException {

        for (String value : list) {
            getState("INSERT INTO p VALUES (" + value + ")");
        }

        int parents = getInt("SELECT COUNT(*) FROM p");

        if (parents == 0) {
            return;
        }

        for (int i = 0; i < list.length; i++) {
            String state = getState("INSERT INTO c VALUES (" + i + ", "
                                    + list[i] + ")");

            assertTrue(message + state, state.equals("00000")
                       || state.equals("23503") || state.startsWith("22"));
        }

        checkParents(message);

        // one parent after another is changed or deleted
        for (int i = 0; i < parents; i++) {
            int    rows      = getInt("SELECT COUNT(*) FROM c");
            int    used      = getInt("SELECT COUNT(*) FROM c WHERE a ="
                                      + " (SELECT MIN(a) FROM p)");
            String state     = getState("DELETE FROM p WHERE a ="
                                        + " (SELECT MIN(a) FROM p)");
            int    remaining = getInt("SELECT COUNT(*) FROM c WHERE a IS NOT"
                                      + " NULL");

            checkParents(message);

            if (state.equals("00000")) {
                if (!message.contains(" ON ")) {
                    assertEquals(message, 0, used);
                }

                if (message.contains("CASCADE")) {
                    assertEquals(message, rows - used, remaining);
                }
            } else {
                assertFalse(message, message.contains(" ON "));
                assertEquals(message, "23504", state);
                assertTrue(message, used > 0);
                assertEquals(rows, remaining);
                st.execute("DELETE FROM c WHERE a = (SELECT MIN(a) FROM p)");
                st.execute("DELETE FROM p WHERE a = (SELECT MIN(a) FROM p)");
            }
        }

        assertEquals(message, 0, getInt("SELECT COUNT(*) FROM p"));
        st.execute("DELETE FROM c");
    }

    private void checkParents(String message) throws SQLException {
        assertEquals(message, 0, getInt(
            "SELECT COUNT(*) FROM c WHERE a IS NOT NULL AND NOT EXISTS"
            + " (SELECT * FROM p WHERE CASE WHEN c.a = p.a THEN TRUE ELSE"
            + " FALSE END)"));
    }

    /** the type of a referenced or referencing column */
    public void testAlterColumn() throws Exception {

        st.execute("CREATE TABLE p (a VARCHAR(10) PRIMARY KEY)");
        st.execute("CREATE TABLE c (a VARCHAR(10) REFERENCES p)");

        for (String table : new String[] { "p", "c" }) {
            String alter = "ALTER TABLE " + table + " ALTER COLUMN a SET DATA"
                           + " TYPE ";

            assertEquals("00000", getState(alter + "VARCHAR(20)"));
            assertEquals("42533", getState(alter + "VARCHAR(20) COLLATE"
                                           + " SQL_TEXT_UCC"));
            assertEquals("42533", getState(alter + "VARCHAR_IGNORECASE(20)"));
        }
    }

    /** a database that was created by an older version can be opened */
    public void testOldDatabase() throws Exception {

        st.execute("SHUTDOWN");

        File   dir = Files.createTempDirectory("foreignkeytypes").toFile();
        String url = "jdbc:hsqldb:file:" + new File(dir, "db").getPath();

        try {
            open(url);
            st.execute("CREATE TABLE p (a VARCHAR(10) PRIMARY KEY)");
            st.execute("CREATE TABLE c (a VARCHAR(11) REFERENCES p)");
            st.execute("INSERT INTO p VALUES ('a')");
            st.execute("INSERT INTO c VALUES ('a')");
            st.execute("SHUTDOWN SCRIPT");

            Path   script = new File(dir, "db.script").toPath();
            String text   = new String(Files.readAllBytes(script),
                                       StandardCharsets.ISO_8859_1);

            assertTrue(text.contains("VARCHAR(11)"));
            Files.write(script, text.replace(
                "VARCHAR(11)", "VARCHAR(11) COLLATE SQL_TEXT_UCC").getBytes(
                    StandardCharsets.ISO_8859_1));
            open(url);
            assertEquals(1, getInt("SELECT COUNT(*) FROM p, c WHERE p.a ="
                                   + " c.a"));
            assertEquals("23504", getState("DELETE FROM p"));
            assertEquals("23503", getState("INSERT INTO c VALUES ('b')"));
            st.execute("SHUTDOWN");
            open(url);
            assertEquals(1, getInt("SELECT COUNT(*) FROM c"));
        } finally {
            st.execute("SHUTDOWN");

            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
            open("jdbc:hsqldb:mem:" + getName());
        }
    }
}
