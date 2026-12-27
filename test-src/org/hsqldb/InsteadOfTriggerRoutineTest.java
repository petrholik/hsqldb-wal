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
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Routines and triggers that change a view with INSTEAD OF triggers. They are
 * created before the triggers when the database is opened, and they must use
 * the triggers that the view has at the time they are executed.
 */
@ForSubject(SchemaManager.class)
public class InsteadOfTriggerRoutineTest extends TestCase {

    /** a view that can be changed and one that needs the triggers */
    private static final String[] VIEWS = {
        "SELECT a, b FROM t", "SELECT a, SUM(b) FROM t GROUP BY a"
    };

    /** the statements in a routine and the calls of the triggers */
    private static final String[][] STATEMENTS = {
        { "INSERT INTO v VALUES (7, 8)", "i 7 8 " },
        { "INSERT INTO v(b, a) SELECT a, b FROM t WHERE a = 1", "i 5 1 " },
        { "INSERT INTO v DEFAULT VALUES", "i null null " },
        { "UPDATE v SET b = 9 WHERE a = 1", "u 1 9 " },
        { "UPDATE v SET (a, b) = (SELECT 3, 4 FROM t LIMIT 1)",
          "u 1 4 u 2 4 " },
        { "DELETE FROM v WHERE a = 2", "d 2 6 " },
        { "DELETE FROM v", "d 1 5 d 2 6 " },
        { "MERGE INTO v USING (VALUES (1, 5), (3, 6)) AS s(p, q) ON v.a = s.p"
          + " WHEN MATCHED THEN UPDATE SET b = s.q WHEN NOT MATCHED THEN"
          + " INSERT VALUES (s.p, s.q)", "i 3 6 u 1 5 " },
        { "BEGIN ATOMIC INSERT INTO v VALUES (3, 4); UPDATE v SET b = 0 WHERE"
          + " a = 2; DELETE FROM v WHERE a = 1; END", "d 1 5 i 3 4 u 2 0 " },
        { "FOR SELECT a FROM t DO INSERT INTO v VALUES (a, 0); END FOR",
          "i 1 0 i 2 0 " },
        { "IF EXISTS (SELECT * FROM t) THEN DELETE FROM v WHERE a = 2; ELSE"
          + " DELETE FROM v; END IF", "d 2 6 " }
    };

    //
    private static final String[] TRIGGERS = {
        "CREATE TRIGGER ti INSTEAD OF INSERT ON v REFERENCING NEW ROW AS n FOR"
        + " EACH ROW INSERT INTO l VALUES ('i', n.a, n.b)",
        "CREATE TRIGGER tu INSTEAD OF UPDATE ON v REFERENCING OLD ROW AS o NEW"
        + " ROW AS n FOR EACH ROW INSERT INTO l VALUES ('u', o.a, n.b)",
        "CREATE TRIGGER td INSTEAD OF DELETE ON v REFERENCING OLD ROW AS o FOR"
        + " EACH ROW INSERT INTO l VALUES ('d', o.a, o.b)"
    };

    //
    private File       dir;
    private String     url;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("insteadof").toFile();
        url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        connect();
        s.execute("CREATE TABLE t(a INT, b INT)");
        s.execute("INSERT INTO t VALUES (1, 5), (2, 6)");
        s.execute("CREATE TABLE l(op CHAR(1), a INT, b INT)");
    }

    protected void tearDown() throws Exception {

        if (s != null) {
            s.execute("SHUTDOWN");
        }

        FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "/db");
        dir.delete();
    }

    private void connect() throws SQLException {

        s = null;
        c = DriverManager.getConnection(url, "SA", "");
        s = c.createStatement();
    }

    private void reopen(boolean crash) throws SQLException {

        s.execute(crash
                  ? "SHUTDOWN IMMEDIATELY"
                  : "SHUTDOWN");
        connect();
    }

    private String get(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(' ');
                }
            }
        }

        return sb.toString();
    }

    /** the calls of the triggers since the last time */
    private String getCalls() throws SQLException {

        String calls = get("SELECT * FROM l ORDER BY op, a, b");

        s.execute("DELETE FROM l");

        return calls;
    }

    private void refused(String state, String sql) {

        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + " " + e, state, e.getSQLState());
        }
    }

    private void createTriggers() throws SQLException {

        for (String trigger : TRIGGERS) {
            s.execute(trigger);
        }
    }

    /** the same calls of the triggers after the database is opened */
    public void testReopened() throws SQLException {

        for (String view : VIEWS) {
            s.execute("CREATE VIEW v(a, b) AS " + view);
            createTriggers();

            for (int i = 0; i < STATEMENTS.length; i++) {
                s.execute("CREATE PROCEDURE p" + i + "() MODIFIES SQL DATA "
                          + STATEMENTS[i][0]);
                s.execute("CREATE TABLE f" + i + "(a INT)");
                s.execute("CREATE TRIGGER r" + i + " AFTER INSERT ON f" + i
                          + " FOR EACH ROW " + STATEMENTS[i][0]);
            }

            s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA BEGIN ATOMIC"
                      + " CALL p0(); CALL p5(); END");

            for (int j = 0; j < 5; j++) {
                for (int i = 0; i < STATEMENTS.length; i++) {
                    String message = view + j + STATEMENTS[i][0];

                    s.execute(STATEMENTS[i][0].matches("(BEGIN|FOR|IF).*")
                              ? "CALL p" + i + "()"
                              : STATEMENTS[i][0]);
                    assertEquals(message, STATEMENTS[i][1], getCalls());
                    s.execute("CALL p" + i + "()");
                    assertEquals(message, STATEMENTS[i][1], getCalls());
                    s.execute("INSERT INTO f" + i + " VALUES (1)");
                    assertEquals(message, STATEMENTS[i][1], getCalls());
                }

                s.execute("CALL p()");
                assertEquals("d 2 6 i 7 8 ", getCalls());
                assertEquals("1 5 2 6 ", get("SELECT * FROM t ORDER BY a"));

                // the definitions from the log and from the script
                reopen(j < 2);
            }

            s.execute("DROP VIEW v CASCADE");
            assertEquals("", get("SELECT ROUTINE_NAME FROM"
                                 + " INFORMATION_SCHEMA.ROUTINES WHERE"
                                 + " ROUTINE_SCHEMA = 'PUBLIC'"));

            for (int i = 0; i < STATEMENTS.length; i++) {
                s.execute("DROP TABLE f" + i);
            }
        }
    }

    /** triggers that are created and dropped after the routine */
    public void testTriggersOfUpdatableView() throws SQLException {

        s.execute("CREATE VIEW v(a, b) AS " + VIEWS[0]);
        s.execute("CREATE PROCEDURE i() MODIFIES SQL DATA INSERT INTO v VALUES"
                  + " (7, 8)");
        s.execute("CREATE PROCEDURE u() MODIFIES SQL DATA UPDATE v SET b = 0");
        s.execute("CREATE PROCEDURE d() MODIFIES SQL DATA DELETE FROM v");
        s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA CALL i()");

        CallableStatement cs = c.prepareCall("{call i()}");

        for (int j = 0; j < 3; j++) {
            createTriggers();
            cs.execute();
            s.execute("CALL p()");
            s.execute("CALL u()");
            s.execute("CALL d()");
            assertEquals("d 1 5 d 2 6 i 7 8 i 7 8 u 1 0 u 2 0 ", getCalls());
            assertEquals("1 5 2 6 ", get("SELECT * FROM t ORDER BY a"));

            // no trigger: the table is changed
            s.execute("DROP TRIGGER ti");
            cs.execute();
            assertEquals("", getCalls());
            assertEquals("1 5 2 6 7 8 ", get("SELECT * FROM t ORDER BY a"));
            s.execute("CALL u()");
            assertEquals("u 1 0 u 2 0 u 7 0 ", getCalls());
            s.execute("DROP TRIGGER tu");
            s.execute("CALL u()");
            assertEquals("1 0 2 0 7 0 ", get("SELECT * FROM t ORDER BY a"));
            s.execute("CALL d()");
            assertEquals("d 1 0 d 2 0 d 7 0 ", getCalls());
            s.execute("DROP TRIGGER td");
            s.execute("CALL d()");
            assertEquals("", getCalls() + get("SELECT * FROM t"));
            s.execute("INSERT INTO t VALUES (1, 5), (2, 6)");
            reopen(j == 0);

            cs = c.prepareCall("{call i()}");
        }
    }

    /** without a trigger the routine fails, it doesn't do nothing */
    public void testTriggersOfOtherView() throws SQLException {

        s.execute("CREATE VIEW v(a, b) AS " + VIEWS[1]);
        createTriggers();
        s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA " + STATEMENTS[7][0]);
        s.execute("CREATE PROCEDURE q() MODIFIES SQL DATA BEGIN ATOMIC INSERT"
                  + " INTO t VALUES (3, 3); DELETE FROM v WHERE a = 2; END");
        s.execute("CREATE TRIGGER r AFTER DELETE ON t FOR EACH ROW INSERT INTO"
                  + " v VALUES (7, 8)");

        for (int j = 0; j < 6; j++) {
            s.execute("CALL p()");
            assertEquals(STATEMENTS[7][1], getCalls());
            s.execute("DROP TRIGGER ti");
            refused("42545", "CALL p()");
            refused("42545", "DELETE FROM t");
            refused("42545", "INSERT INTO v VALUES (1, 1)");
            s.execute("CALL q()");
            assertEquals("d 2 6 ", getCalls());

            // the table that an invalid routine uses can be changed
            s.execute("ALTER TABLE t ADD COLUMN c INT");
            s.execute("ALTER TABLE l ALTER COLUMN op SET DATA TYPE CHAR(1)");

            if (j % 3 > 0) {
                reopen(j % 3 == 1);
                refused("42545", "CALL p()");
                refused("42545", "DELETE FROM t");
                reopen(j % 3 == 1);
            }

            s.execute("DROP TRIGGER td");
            refused("42545", "CALL q()");
            assertEquals("1 2 3 ", get("SELECT a FROM t ORDER BY a"));
            s.execute(TRIGGERS[0]);
            s.execute("DELETE FROM t WHERE a = 3");
            assertEquals("i 7 8 ", getCalls());
            s.execute("CALL p()");
            assertEquals(STATEMENTS[7][1], getCalls());
            refused("42545", "CALL q()");
            s.execute(TRIGGERS[2]);

            if (j == 5) {
                break;
            }

            // the procedure uses the table, also when it was not valid
            refused("42502", "DROP TABLE l");
            s.execute("DROP TRIGGER r");
            s.execute("ALTER TABLE t DROP COLUMN c");
            s.execute("CREATE TRIGGER r AFTER DELETE ON t FOR EACH ROW INSERT"
                      + " INTO v VALUES (7, 8)");
        }
    }

    /** a trigger that is dropped with another object */
    public void testDropCascade() throws SQLException {

        for (String view : VIEWS) {
            s.execute("CREATE VIEW v(a, b) AS " + view);
            s.execute("CREATE TABLE m(a INT)");
            s.execute("CREATE TRIGGER ti INSTEAD OF INSERT ON v REFERENCING NEW"
                      + " ROW AS n FOR EACH ROW INSERT INTO m VALUES (n.a)");
            s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA INSERT INTO v"
                      + " VALUES (7, 8)");
            s.execute("CALL p()");
            assertEquals("7 ", get("SELECT * FROM m"));
            s.execute("DROP TABLE m CASCADE");

            for (int i = 0; i < 2; i++) {
                if (view == VIEWS[0]) {
                    s.execute("CALL p()");
                } else {
                    refused("42545", "CALL p()");
                }

                reopen(i == 0);
            }

            s.execute(TRIGGERS[0]);
            s.execute("CALL p()");
            assertEquals("i 7 8 ", getCalls());
            s.execute("DROP VIEW v CASCADE");
        }

        assertEquals("1 5 2 6 7 8 7 8 ", get("SELECT * FROM t ORDER BY a"));
    }

    /** a view cannot be used to go round the triggers of its view */
    public void testViewOverView() throws SQLException {

        s.execute("CREATE VIEW v(a, b) AS " + VIEWS[0]);
        s.execute("CREATE VIEW w1 AS SELECT * FROM v WHERE a < 100");
        s.execute("INSERT INTO w1 VALUES (3, 3)");
        s.execute(TRIGGERS[0]);
        s.execute("CREATE VIEW w2 AS SELECT * FROM v WHERE a < 100");

        for (int i = 0; i < 3; i++) {
            for (int j = 1; j <= 2; j++) {
                refused("42545", "INSERT INTO w" + j + " VALUES (4, 4)");
                s.execute("UPDATE w" + j + " SET b = b + 1 WHERE a = 3");
            }

            assertEquals("V YES NO YES W1 YES NO NO W2 YES NO NO ",
                         get("SELECT TABLE_NAME, IS_UPDATABLE, INSERTABLE_INTO,"
                             + " IS_TRIGGER_INSERTABLE_INTO FROM"
                             + " INFORMATION_SCHEMA.VIEWS WHERE TABLE_SCHEMA ="
                             + " 'PUBLIC' ORDER BY TABLE_NAME"));
            reopen(i == 0);
        }

        s.execute("DROP TRIGGER ti");
        s.execute("INSERT INTO w1 VALUES (4, 4)");
        s.execute("INSERT INTO w2 VALUES (5, 5)");
        assertEquals("1 5 2 6 3 9 4 4 5 5 ",
                     get("SELECT * FROM t ORDER BY a"));
    }

    /** a trigger that changes its own view changes the table */
    public void testOwnView() throws SQLException {

        s.execute("CREATE VIEW v(a, b) AS " + VIEWS[0]);
        s.execute("CREATE TRIGGER ti INSTEAD OF INSERT ON v REFERENCING NEW ROW"
                  + " AS n FOR EACH ROW INSERT INTO v VALUES (n.a, n.b * 10)");
        s.execute("CREATE TRIGGER td INSTEAD OF DELETE ON v REFERENCING OLD ROW"
                  + " AS o FOR EACH ROW BEGIN ATOMIC DELETE FROM v WHERE a ="
                  + " o.a; INSERT INTO v VALUES (-o.a, o.b); END");
        s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA INSERT INTO v VALUES"
                  + " (3, 3)");

        for (int i = 0; i < 4; i++) {
            s.execute("INSERT INTO v VALUES (3, 1)");
            s.execute("CALL p()");
            assertEquals("1 5 2 6 3 10 3 30 ",
                         get("SELECT a, b FROM t ORDER BY a, b"));
            s.execute("DELETE FROM v WHERE a = 2");
            assertEquals("-2 60 1 5 3 10 3 30 ",
                         get("SELECT a, b FROM t ORDER BY a, b"));
            s.execute("DELETE FROM t WHERE a NOT IN (1, 2)");
            s.execute("INSERT INTO t(a, b) VALUES (2, 6)");

            switch (i) {

                case 0 :
                    s.execute("ALTER TABLE t ADD COLUMN c INT");
                    break;

                case 1 :
                    s.execute("ALTER VIEW v AS SELECT a, b FROM t WHERE a IS"
                              + " NOT NULL");
                    break;

                case 2 :
                    reopen(false);
                    break;

                default :
            }
        }

        // the view needs a trigger, which is not the same one
        s.execute("CREATE VIEW x(a, b) AS " + VIEWS[1]);
        refused("42545", "CREATE TRIGGER xi INSTEAD OF INSERT ON x REFERENCING"
                + " NEW ROW AS n FOR EACH ROW INSERT INTO x VALUES (n.a, 1)");
    }

    /**
     * A body that is not valid doesn't prevent opening the database, for
     * example one of an older version.
     */
    public void testInvalidBody() throws Exception {

        s.execute("CREATE TABLE u(a INT, x INT)");
        s.execute("INSERT INTO u VALUES (1, 5)");
        s.execute("CREATE FUNCTION f(i INT) RETURNS INT READS SQL DATA RETURN"
                  + " (SELECT x FROM u WHERE a = i)");
        s.execute("CREATE PROCEDURE p(OUT i INT) MODIFIES SQL DATA BEGIN ATOMIC"
                  + " UPDATE u SET x = x + 1; SET i = 3; END");
        s.execute("CREATE FUNCTION g() RETURNS INT READS SQL DATA RETURN f(1)");
        s.execute("CREATE TRIGGER r AFTER INSERT ON u REFERENCING NEW ROW AS n"
                  + " FOR EACH ROW WHEN (n.a > 5) UPDATE t SET b = (SELECT"
                  + " MAX(x) FROM u)");
        s.execute("CREATE VIEW w AS SELECT f(a) AS a FROM t");
        assertEquals("5 ", get("CALL g()"));
        s.execute("SHUTDOWN");

        File   script = new File(dir, "db.script");
        String text   = new String(Files.readAllBytes(script.toPath()),
                                   "ISO-8859-1");
        String old    = text.replaceAll("(SELECT |SET |MAX\\()X\\b", "$1Y")
                            .replace("=X+1", "=Y+1");

        assertFalse(text, text.equals(old));
        Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

        for (int i = 0; i < 3; i++) {
            connect();
            refused("42501", "CALL f(1)");
            refused("42501", "CALL g()");

            try {
                c.prepareCall("CALL p(?)").execute();
                fail();
            } catch (SQLException e) {
                assertEquals("42501", e.getSQLState());
            }

            refused("42501", "SELECT * FROM w");
            refused("42501", "INSERT INTO u VALUES (6, 1)");
            s.execute("INSERT INTO u VALUES (2, 1)");
            s.execute("DELETE FROM u WHERE a = 2");
            assertEquals("1 5 ", get("SELECT * FROM u"));

            // the other objects can be changed
            s.execute("CREATE TABLE z(a INT)");
            s.execute("DROP TABLE z");

            if (i == 2) {
                break;
            }

            s.execute(i == 0
                      ? "SHUTDOWN"
                      : "SHUTDOWN SCRIPT");
        }

        text = new String(Files.readAllBytes(script.toPath()), "ISO-8859-1");

        assertTrue(text, text.contains("SELECT Y FROM PUBLIC.U"));

        // the definitions are valid with the column
        s.execute("ALTER TABLE u ADD COLUMN y INT");
        s.execute("UPDATE u SET y = x");
        assertEquals("5 ", get("CALL g()"));
        reopen(false);
        assertEquals("5 ", get("CALL g()"));
        assertEquals("5 null ", get("SELECT * FROM w"));
        s.execute("INSERT INTO u VALUES (6, 6, 9)");
        assertEquals("1 9 2 9 ", get("SELECT * FROM t ORDER BY a"));

        CallableStatement cs = c.prepareCall("CALL p(?)");

        cs.execute();
        assertEquals(3, cs.getInt(1));
        assertEquals("1 5 6 6 6 10 ", get("SELECT * FROM u ORDER BY a"));
        s.execute("DROP TRIGGER r");
        s.execute("DROP PROCEDURE p");
        s.execute("DROP VIEW w");
        s.execute("DROP FUNCTION g");
        s.execute("DROP FUNCTION f");

        // a statement of a user must be valid
        refused("42501", "CREATE FUNCTION f(i INT) RETURNS INT READS SQL DATA"
                + " RETURN (SELECT z FROM u WHERE a = i)");
    }

    /** a setting is still refused when a valid body is not valid with it */
    public void testSettings() throws SQLException {

        s.execute("CREATE VIEW v(a, b) AS " + VIEWS[1]);
        createTriggers();
        s.execute("CREATE PROCEDURE p() MODIFIES SQL DATA INSERT INTO v VALUES"
                  + " (7, 8)");
        s.execute("SET DATABASE SQL REFERENCES TRUE");
        s.execute("CALL p()");
        assertEquals("i 7 8 ", getCalls());
        s.execute("SET DATABASE SQL REFERENCES FALSE");
        s.execute("CREATE TABLE u(a INT)");
        s.execute("CREATE PROCEDURE q() MODIFIES SQL DATA INSERT INTO v SELECT"
                  + " a, 1 FROM t, u");
        refused("42502", "SET DATABASE SQL REFERENCES TRUE");
        s.execute("DROP PROCEDURE q");
        s.execute("DROP TRIGGER ti");

        // the procedure is not valid with both
        s.execute("SET DATABASE SQL REFERENCES TRUE");
        refused("42545", "CALL p()");
        s.execute(TRIGGERS[0]);
        s.execute("CALL p()");
        assertEquals("i 7 8 ", getCalls());
    }
}
