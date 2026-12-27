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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.lib.FileUtil;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * SET with a query whose number of columns is not known until an asterisk is
 * replaced with the columns of the tables.
 */
@ForSubject(ParserDML.class)
public class SetClauseQueryTest extends TestCase {

    /** queries with one row (5, 6) */
    private static final String[] PAIRS = {
        "(SELECT * FROM u)", "(SELECT u.* FROM u)", "(SELECT x.* FROM u x)",
        "(SELECT o.*, 6 FROM o)", "(SELECT 5, p.* FROM p)",
        "(SELECT o.*, p.* FROM o, p)", "(SELECT * FROM o, p)",
        "(SELECT * FROM o CROSS JOIN p)", "(SELECT * FROM u JOIN o USING (a))",
        "(SELECT * FROM u NATURAL JOIN o)", "(SELECT * FROM (u JOIN o USING"
        + " (a)))", "(SELECT u.* FROM u JOIN w ON u.a = w.a)",
        "(SELECT DISTINCT * FROM u)", "(SELECT * FROM u ORDER BY b LIMIT 1)",
        "(SELECT * FROM u UNION SELECT * FROM u)",
        "(SELECT * FROM u INTERSECT SELECT a, b FROM w)",
        "(WITH q AS (SELECT * FROM u) SELECT * FROM q)",
        "(SELECT * FROM (SELECT * FROM u) q)", "(SELECT * FROM (VALUES (5, 6))"
        + " q)", "(SELECT * FROM v)", "(TABLE u)", "(TABLE v)",
        "(SELECT u.* FROM u WHERE EXISTS (SELECT * FROM w))",
        "(SELECT * FROM u UNION CORRESPONDING BY (a, b) SELECT * FROM w)",
        "SELECT * FROM u", "SELECT u.* FROM u"
    };

    /** queries with one column and with three columns */
    private static final String[] OTHERS = {
        "(SELECT * FROM o)", "(SELECT p.* FROM p)", "(TABLE o)",
        "(SELECT * FROM (SELECT a FROM u) q)",
        "(SELECT * FROM u UNION CORRESPONDING SELECT * FROM o)",
        "(SELECT * FROM w)", "(SELECT u.*, o.* FROM u, o)",
        "(SELECT u.*, 1 FROM u)", "(SELECT * FROM u, p)", "(TABLE w)",
        "(SELECT * FROM w UNION SELECT * FROM w)", "SELECT * FROM w"
    };

    //
    private File       dir;
    private String     url;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("setclausequery").toFile();
        url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        connect();
        s.execute("CREATE TABLE t(i INT, j INT, k INT)");
        s.execute("INSERT INTO t VALUES (1, 2, 1), (3, 4, 2)");
        s.execute("CREATE TABLE u(a INT, b INT)");
        s.execute("INSERT INTO u VALUES (5, 6)");
        s.execute("CREATE TABLE w(a INT, b INT, c INT)");
        s.execute("INSERT INTO w VALUES (5, 6, 7)");
        s.execute("CREATE TABLE o(a INT)");
        s.execute("INSERT INTO o VALUES (5)");
        s.execute("CREATE TABLE p(b INT)");
        s.execute("INSERT INTO p VALUES (6)");
        s.execute("CREATE VIEW v AS SELECT * FROM u");
    }

    protected void tearDown() throws Exception {

        s.execute("SHUTDOWN");
        FileUtil.deleteOrRenameDatabaseFiles(dir.getPath() + "/db");
        dir.delete();
    }

    private void connect() throws SQLException {
        c = DriverManager.getConnection(url, "SA", "");
        s = c.createStatement();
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

        return sb.toString();
    }

    private void refused(String state, String sql) {

        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + ' ' + e, state, e.getSQLState());
        }
    }

    private void check(String sql, String rows) throws SQLException {

        try {
            s.executeUpdate(sql);
        } catch (SQLException e) {
            throw new SQLException(sql + ' ' + e, e);
        }

        assertEquals(sql, rows, get("SELECT * FROM t ORDER BY k, i"));
        c.rollback();
    }

    public void testUpdate() throws SQLException {

        c.setAutoCommit(false);

        for (String pair : PAIRS) {
            check("UPDATE t SET (i, j) = " + pair, "5 6 1 5 6 2 ");

            if (pair.startsWith("(")) {
                check("UPDATE t SET (j, i) = " + pair + " WHERE k = 2",
                      "1 2 1 6 5 2 ");
                check("UPDATE t SET k = k + 2, (i, j) = " + pair,
                      "5 6 3 5 6 4 ");
                check("UPDATE t SET (i, j) = " + pair + ", k = 2 LIMIT 1",
                      "3 4 2 5 6 2 ");
                check("MERGE INTO t USING o ON k = 1 WHEN MATCHED THEN UPDATE"
                      + " SET (i, j) = " + pair, "5 6 1 3 4 2 ");
            }

            refused("42546", "UPDATE t SET i = " + pair);
            refused("42546", "UPDATE t SET (i) = " + pair);
            refused("42546", "UPDATE t SET (i, j, k) = " + pair);
            refused("42546", "MERGE INTO t USING o ON k = 1 WHEN MATCHED THEN"
                             + " UPDATE SET i = " + pair);
        }

        for (String other : OTHERS) {
            refused("42546", "UPDATE t SET (i, j) = " + other);
            refused("42546", "MERGE INTO t USING o ON TRUE WHEN MATCHED THEN"
                             + " UPDATE SET (i, j) = " + other);

            if (other.startsWith("(")) {
                refused("42546", "UPDATE t SET k = 1, (i, j) = " + other);

                // the total number is right
                refused("42546", "UPDATE t SET k = (SELECT * FROM u), (i, j) ="
                                 + " (SELECT * FROM o)");
            }
        }

        check("UPDATE t SET i = (SELECT * FROM o), j = (SELECT p.* FROM p)",
              "5 6 1 5 6 2 ");
        check("UPDATE t SET (i, j, k) = (SELECT * FROM w) WHERE k = 1",
              "3 4 2 5 6 7 ");
        check("UPDATE t SET (i, j) = (SELECT * FROM u WHERE a = t.k)",
              "null null 1 null null 2 ");
        check("UPDATE t SET (i, j) = (SELECT * FROM u WHERE a > t.k)",
              "5 6 1 5 6 2 ");
        check("UPDATE t SET (i, j) = (SELECT * FROM LATERAL (SELECT t.j, t.k"
              + " FROM o) x)", "2 1 1 4 2 2 ");
        check("UPDATE t SET (i, j) = (SELECT x.* FROM t x WHERE x.k = t.k)"
              .replace("x.*", "x.j, x.i"), "2 1 1 4 3 2 ");
        s.execute("INSERT INTO u VALUES (7, 8)");
        refused("21000", "UPDATE t SET (i, j) = (SELECT * FROM u)");
        refused("42501", "UPDATE t SET (i, j) = (SELECT * FROM x)");
        refused("42501", "UPDATE t SET (i, j) = (SELECT x.* FROM u)");
        refused("42561", "UPDATE t SET (i, j) = (SELECT * FROM (VALUES (1,"
                         + " DATE '2020-01-01')) x)");
        c.rollback();
    }

    public void testInsertWithDuplicate() throws SQLException {

        s.execute("SET DATABASE SQL SYNTAX MYS TRUE");
        s.execute("CREATE TABLE z(k INT PRIMARY KEY, i INT, j INT)");
        s.execute("INSERT INTO z VALUES (1, 1, 1)");
        s.execute("INSERT INTO z VALUES (1, 2, 2) ON DUPLICATE KEY UPDATE i ="
                  + " (SELECT * FROM o), j = (SELECT p.* FROM p)");
        assertEquals("1 5 6 ", get("SELECT * FROM z"));

        for (String query : new String[] {
            "SELECT * FROM u", "SELECT u.* FROM u", "SELECT * FROM o, p",
            "SELECT * FROM w UNION SELECT * FROM w", "SELECT z.*, 1 FROM z"
        }) {
            refused("42546", "INSERT INTO z VALUES (1, 2, 2) ON DUPLICATE KEY"
                             + " UPDATE i = (" + query + ")");
        }

        assertEquals("1 5 6 ", get("SELECT * FROM z"));
    }

    public void testPrepared() throws SQLException {

        try (PreparedStatement p = c.prepareStatement(
                "UPDATE t SET (i, j) = (SELECT * FROM u WHERE a < ?) WHERE k ="
                + " ?")) {
            for (int i = 1; i <= 2; i++) {
                p.setInt(1, i * 4);
                p.setInt(2, i);
                assertEquals(1, p.executeUpdate());
            }
        }

        assertEquals("null null 1 5 6 2 ", get("SELECT * FROM t ORDER BY k"));
    }

    /** stored statements keep the columns when another one is added */
    public void testDefinitions() throws SQLException {

        int count = 0;

        for (String pair : PAIRS) {
            if (!pair.startsWith("(")) {
                continue;
            }

            s.execute("CREATE FUNCTION f" + count + "() RETURNS INT READS SQL"
                      + " DATA BEGIN ATOMIC DECLARE x INT; DECLARE y INT; SET"
                      + " (x, y) = " + pair + "; RETURN x * 10 + y; END");
            s.execute("CREATE PROCEDURE p" + count + "(OUT x INT, OUT y INT)"
                      + " MODIFIES SQL DATA BEGIN ATOMIC SET (y, x) = " + pair
                      + "; UPDATE t SET (i, j) = " + pair
                      + " WHERE k = 1; END");
            s.execute("CREATE TABLE r" + count + "(i INT, j INT)");
            s.execute("CREATE TRIGGER r" + count + " BEFORE INSERT ON r" + count
                      + " REFERENCING NEW AS n FOR EACH ROW SET (n.i, n.j) = "
                      + pair);

            for (String target : new String[] {
                "x", "(x)", "(x, y, z)"
            }) {
                refused("42546", "CREATE FUNCTION g() RETURNS INT READS SQL"
                                 + " DATA BEGIN ATOMIC DECLARE x INT; DECLARE"
                                 + " y INT; DECLARE z INT; SET " + target
                                 + " = " + pair + "; RETURN x; END");
            }

            refused("42546", "CREATE TRIGGER g BEFORE INSERT ON t REFERENCING"
                             + " NEW AS n FOR EACH ROW SET n.i = " + pair);

            count++;
        }

        for (String other : OTHERS) {
            refused("42546", "CREATE PROCEDURE g(OUT x INT, OUT y INT) READS"
                             + " SQL DATA BEGIN ATOMIC SET (x, y) = " + other
                             + "; END");
            refused("42546", "CREATE TRIGGER g BEFORE INSERT ON t REFERENCING"
                             + " NEW AS n FOR EACH ROW SET (n.i, n.j) = "
                             + other);
        }

        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < count; i++) {
                assertEquals(PAIRS[i], "56 ", get("VALUES (f" + i + "())"));
                s.execute("UPDATE t SET (i, j) = (0, 0)");

                try (CallableStatement p = c.prepareCall("{call p" + i
                        + "(?, ?)}")) {
                    p.execute();
                    assertEquals(6, p.getInt(1));
                    assertEquals(5, p.getInt(2));
                }

                assertEquals(PAIRS[i], "5 6 ",
                             get("SELECT i, j FROM t WHERE k = 1"));
                s.execute("DELETE FROM r" + i);
                s.execute("INSERT INTO r" + i + " VALUES (0, 0)");
                assertEquals(PAIRS[i], "5 6 ", get("SELECT * FROM r" + i));
            }

            if (k == 0) {
                s.execute("ALTER TABLE u ADD COLUMN c INT");
            } else {
                s.execute("SHUTDOWN");
                connect();
            }
        }
    }

    /**
     * A routine with a wrong number of columns was accepted, its database can
     * be opened.
     */
    public void testOlderVersion() throws Exception {

        s.execute("CREATE FUNCTION f() RETURNS INT READS SQL DATA BEGIN ATOMIC"
                  + " DECLARE x INT; SET x = (SELECT a FROM u); RETURN x; END");
        s.execute("SHUTDOWN");

        File   script = new File(dir, "db.script");
        String text   = new String(Files.readAllBytes(script.toPath()),
                                   "ISO-8859-1");
        String old    = text.replaceAll("SELECT (PUBLIC\\.U\\.)?A FROM",
                                        "SELECT * FROM");

        assertFalse(text, text.equals(old));
        Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

        for (int i = 0; i < 2; i++) {
            connect();
            assertEquals("5 6 ", get("SELECT * FROM u"));
            refused("42546", "CALL f()");

            if (i == 0) {
                s.execute("SHUTDOWN");
            }
        }

        s.execute("DROP FUNCTION f");
    }
}
