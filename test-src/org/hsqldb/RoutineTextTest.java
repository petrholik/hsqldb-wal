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
import java.sql.Types;

import java.util.TreeMap;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The body of a routine is kept as text. The routine must do the same after it
 * is compiled again, because its table was changed or the database opened.
 */
@ForSubject(Routine.class)
public class RoutineTextTest extends TestCase {

    /** procedures with the parameters (IN p INT, OUT o VARCHAR(50)) */
    private static final String[] procedures = {

        // a single statement
        "SET x = p", "SET x = p + 1", "SET o = 'it''s ' || p",
        "SET o = (SELECT y FROM t WHERE id = p)",
        "SET o = SELECT y FROM t WHERE id = p",
        "SET (o) = (SELECT y FROM t WHERE id = p)",
        "SET (o, x) = (SELECT y, id FROM t WHERE id = p)",
        "SET o = CASE WHEN EXISTS (SELECT 1 FROM t WHERE id = p) THEN 'a'"
        + " ELSE 'b' END",
        "SET o = CASE WHEN p IN (SELECT id FROM t) THEN (SELECT MAX(y) FROM t)"
        + " ELSE NULL END",
        "SET o = CASE WHEN p IN (1, 5) THEN 'x' ELSE 'y' END",
        "SELECT y INTO o FROM t WHERE id = p",
        "SELECT y, id INTO o, x FROM t WHERE id = p",
        "SELECT MAX(y) INTO o FROM t WHERE id IN (SELECT id FROM t)",
        "INSERT INTO t VALUES (p + 10, 'new')",
        "INSERT INTO t SELECT id + 10, y FROM t WHERE id = p",
        "UPDATE t SET y = (SELECT MAX(y) FROM t) WHERE id = p",
        "DELETE FROM t WHERE id IN (SELECT id FROM t WHERE id >= p)",
        "MERGE INTO t USING (VALUES (1, 'm'), (9, 'n')) v(a, b) ON id = a"
        + " WHEN MATCHED THEN UPDATE SET y = b"
        + " WHEN NOT MATCHED THEN INSERT VALUES a, b",
        "CALL inner_f((SELECT MAX(id) FROM t))", "SIGNAL SQLSTATE '45000'",
        "SIGNAL SQLSTATE '45001' SET MESSAGE_TEXT = 'it''s wrong'",
        "IF (SELECT COUNT(*) FROM t) > p THEN SET o = (SELECT MIN(y) FROM t);"
        + " ELSEIF p = 3 THEN SET o = 'three'; ELSE SET o = 'more'; END IF",
        "CASE p WHEN (SELECT MIN(id) FROM t) THEN SET o = 'min';"
        + " ELSE SELECT y INTO o FROM t WHERE id = p; END CASE",
        "FOR SELECT id, y FROM t ORDER BY id DO SET x = x * 10 + id;"
        + " SET o = y; END FOR",
        "WHILE x < (SELECT COUNT(*) FROM t) DO SET x = x + 1;"
        + " SET o = 'w' || x; END WHILE",
        "REPEAT SET x = x + 1; SET o = 'r' || x; UNTIL x > p END REPEAT",
        "l: LOOP SET x = x + 1; IF x = 5 THEN LEAVE l; END IF;"
        + " IF x < p THEN ITERATE l; END IF; SET o = 'l' || x; END LOOP l",

        // compound ones
        "BEGIN ATOMIC SET o = (SELECT y FROM t WHERE id = p); END",
        "BEGIN ATOMIC SELECT y INTO o FROM t WHERE id = p; END",
        "BEGIN ATOMIC DECLARE a, b INT DEFAULT 1; DECLARE c VARCHAR(9);"
        + " SET (a, c) = (SELECT id, y FROM t WHERE id = p);"
        + " SET o = a || c || b; END",
        "BEGIN ATOMIC DECLARE EXIT HANDLER FOR SQLSTATE '45000'"
        + " SET o = 'handled'; SIGNAL SQLSTATE '45000'; END",
        "BEGIN ATOMIC DECLARE CONTINUE HANDLER FOR NOT FOUND"
        + " SET o = 'none'; SELECT y INTO o FROM t WHERE id = p + 50; END",
        "BEGIN ATOMIC DECLARE EXIT HANDLER FOR SQLEXCEPTION"
        + " RESIGNAL SQLSTATE '45002'; INSERT INTO t VALUES (1, 'x'); END",
        "BEGIN ATOMIC DECLARE TABLE n (i INT); INSERT INTO n VALUES (p), (7);"
        + " SELECT SUM(i) INTO x FROM n; END",
        "BEGIN ATOMIC DECLARE n INT; UPDATE t SET y = 'z' WHERE id >= p;"
        + " GET DIAGNOSTICS n = ROW_COUNT; SET x = n; END",
        "BEGIN ATOMIC DECLARE v VARCHAR(50); CALL inner_p(p, v);"
        + " SET o = v || v; END",
        "BEGIN ATOMIC /* a comment */ SET x = 1; -- another\n"
        + " SET o = '/* no comment */ -- '; END"
    };

    /** functions with the parameter (p INT) */
    private static final String[] functions = {
        "RETURN 'p' || p", "RETURN (SELECT y FROM t WHERE id = p)",
        "RETURN ((SELECT y FROM t WHERE id = p))",
        "RETURN (SELECT y FROM t WHERE id = p) || 'a'",
        "RETURN CASE WHEN p IN (SELECT id FROM t) THEN 'in' ELSE 'out' END",
        "RETURN CASE WHEN p IN (1, 7) THEN 'in' ELSE 'out' END",
        "IF p = 1 THEN RETURN (SELECT y FROM t WHERE id = p);"
        + " ELSE RETURN '-'; END IF",
        "CASE WHEN p = 1 THEN RETURN 'one'; ELSE RETURN 'other'; END CASE",
        "BEGIN ATOMIC DECLARE v VARCHAR(50); SET v = (SELECT y FROM t"
        + " WHERE id = p); RETURN v; END",
        "BEGIN ATOMIC FOR SELECT y FROM t WHERE id = p DO RETURN y; END FOR;"
        + " RETURN NULL; END"
    };

    private File   dir;
    private String url;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("routine").toFile();
        url = "jdbc:hsqldb:file:" + dir + "/db";
    }

    protected void tearDown() {
        delete(dir);
    }

    private static void delete(File file) {

        File[] files = file.listFiles();

        if (files != null) {
            for (File f : files) {
                delete(f);
            }
        }

        file.delete();
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url, "SA", "");
    }

    public void testRoutines() throws Exception {

        String[] shutdowns = {
            "SHUTDOWN", "SHUTDOWN IMMEDIATELY", "SHUTDOWN SCRIPT",
            "SHUTDOWN COMPACT", "SHUTDOWN"
        };
        TreeMap<String, String> results = null;

        try (Connection c = open(); Statement s = c.createStatement()) {
            s.execute("SET FILES WRITE DELAY FALSE");
            s.execute("CREATE TABLE t(id INT PRIMARY KEY, y VARCHAR(50))");
            s.execute("INSERT INTO t VALUES (1, 'a'), (2, 'b'), (3, 'c')");
            s.execute("CREATE PROCEDURE inner_f(IN p INT) MODIFIES SQL DATA"
                      + " INSERT INTO t VALUES (p + 20, 'inner')");
            s.execute("CREATE PROCEDURE inner_p(IN p INT, OUT o VARCHAR(50))"
                      + " READS SQL DATA SET o = (SELECT y FROM t WHERE id ="
                      + " p)");

            for (int i = 0; i < procedures.length; i++) {
                s.execute("CREATE PROCEDURE p" + i + "(IN p INT,"
                          + " OUT o VARCHAR(50), INOUT x INT)"
                          + " MODIFIES SQL DATA " + procedures[i]);
            }

            for (int i = 0; i < functions.length; i++) {
                s.execute("CREATE FUNCTION f" + i + "(p INT)"
                          + " RETURNS VARCHAR(50) READS SQL DATA "
                          + functions[i]);
            }

            // compiled again after each change of the table
            results = results(c);

            s.execute("ALTER TABLE t ADD CONSTRAINT u UNIQUE (id, y)");
            s.execute("ALTER TABLE t DROP CONSTRAINT u");
            assertResults(results, results(c));
            s.execute("SHUTDOWN IMMEDIATELY");
        }

        for (String shutdown : shutdowns) {
            try (Connection c = open(); Statement s = c.createStatement()) {
                assertResults(results, results(c));

                // written to the log
                s.execute("ALTER TABLE t ADD CONSTRAINT u UNIQUE (id, y)");
                s.execute("ALTER TABLE t DROP CONSTRAINT u");
                assertResults(results, results(c));
                s.execute(shutdown);
            }
        }

        assertEquals("a", results.get(procedures[3] + " 1").substring(0, 1));
        assertEquals("a", results.get(procedures[10] + " 1").substring(0, 1));
        assertEquals("a", results.get(functions[1] + " 1").substring(0, 1));
        assertTrue(results.get(procedures[20] + " 1").contains("it's wrong"));
    }

    private static void assertResults(
            TreeMap<String, String> expected,
            TreeMap<String, String> results) {

        for (String key : expected.keySet()) {
            assertEquals(key, expected.get(key), results.get(key));
        }

        assertEquals(expected.size(), results.size());
    }

    private static TreeMap<String, String> results(
            Connection c)
            throws SQLException {

        TreeMap<String, String> results = new TreeMap<>();

        c.setAutoCommit(false);

        for (int p = 1; p < 5; p++) {
            for (int i = 0; i < procedures.length; i++) {
                String result;

                try (CallableStatement s = c.prepareCall("CALL p" + i
                        + "(?, ?, ?)")) {
                    s.setInt(1, p);
                    s.registerOutParameter(2, Types.VARCHAR);
                    s.setInt(3, 0);
                    s.registerOutParameter(3, Types.INTEGER);
                    s.execute();

                    result = s.getString(2) + ' ' + s.getString(3);
                } catch (SQLException e) {
                    result = error(e);
                }

                results.put(procedures[i] + ' ' + p,
                            result + ' ' + query(c, "SELECT * FROM t"));
                c.rollback();
            }

            for (int i = 0; i < functions.length; i++) {
                results.put(functions[i] + ' ' + p,
                            query(c, "SELECT f" + i + "(" + p
                                     + ") FROM (VALUES (0))"));
            }
        }

        // the text itself
        results.put("text", query(c, "SELECT ROUTINE_NAME, ROUTINE_DEFINITION"
                                     + " FROM INFORMATION_SCHEMA.ROUTINES"
                                     + " WHERE ROUTINE_SCHEMA = 'PUBLIC'"
                                     + " ORDER BY 1").replace(") ", ")")
                                         .replaceAll("_[0-9]+ ", " "));
        c.setAutoCommit(true);

        return results;
    }

    private static String error(SQLException e) {
        return e.getSQLState() + ' '
               + e.getMessage().replaceAll("SYS_[A-Z]+_[0-9]+", "SYS");
    }

    private static String query(
            Connection c,
            String sql)
            throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1));

                if (rs.getMetaData().getColumnCount() > 1) {
                    sb.append(' ').append(rs.getString(2));
                }

                sb.append(';');
            }
        } catch (SQLException e) {
            sb.append(error(e));
        }

        return sb.toString();
    }
}
