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
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * The type DATE of the Oracle syntax mode is TIMESTAMP(0), also in views,
 * routines and triggers after the database is opened again.
 */
public class OracleDateTest extends TestCase {

    private static final String TIME = "TIMESTAMP '2020-01-02 10:11:12.5'";

    private static final String[] objects = {
        "CREATE TABLE ta(id INT, d DATE, t TIMESTAMP)",
        "CREATE VIEW v1 AS SELECT id, CAST(t AS DATE) AS a, d FROM ta",
        "CREATE VIEW v2 AS SELECT a, CAST(a AS DATE) AS b FROM v1 WHERE CAST(a"
        + " AS DATE) > DATE '2020-01-02'",
        "CREATE VIEW v3 AS SELECT id, x FROM ta, LATERAL (SELECT CAST(ta.t AS"
        + " DATE) AS x FROM (VALUES (1)))",
        "CREATE VIEW v4(y) AS WITH q(x) AS (SELECT CAST(t AS DATE) FROM ta)"
        + " SELECT x FROM q",
        "CREATE TABLE tc(id INT, t TIMESTAMP, g TIMESTAMP GENERATED ALWAYS AS"
        + " (CAST(t AS DATE)), CHECK (CAST(t AS DATE) <> TIMESTAMP"
        + " '2020-01-02 00:00:00'))",
        "CREATE FUNCTION f1(x DATE) RETURNS DATE RETURN x",
        "CREATE FUNCTION f2(x TIMESTAMP) RETURNS TIMESTAMP BEGIN ATOMIC"
        + " DECLARE y DATE; SET y = x; RETURN y; END",
        "CREATE FUNCTION f3(x TIMESTAMP) RETURNS TIMESTAMP RETURN CAST(x AS"
        + " DATE)",
        "CREATE FUNCTION f4() RETURNS TABLE (a DATE) READS SQL DATA RETURN"
        + " TABLE (SELECT CAST(t AS DATE) FROM ta)",
        "CREATE PROCEDURE p1(IN x TIMESTAMP, OUT y TIMESTAMP) BEGIN ATOMIC"
        + " DECLARE z DATE; SET z = x; SET y = z; END",
        "CREATE DOMAIN dm AS DATE CHECK (CAST(VALUE AS DATE) > DATE"
        + " '2000-01-01')",
        "CREATE TABLE td(id INT, a dm)",
        "CREATE TABLE te(id INT, t TIMESTAMP)",
        "CREATE TRIGGER t1 AFTER INSERT ON te REFERENCING NEW ROW AS n FOR"
        + " EACH ROW WHEN (CAST(n.t AS DATE) > DATE '2020-01-02') INSERT INTO"
        + " tc(id, t) VALUES (n.id, CAST(n.t AS DATE))",
        "CREATE TRIGGER t2 BEFORE INSERT ON te REFERENCING NEW ROW AS n FOR"
        + " EACH ROW BEGIN ATOMIC DECLARE x DATE; SET x = n.t; SET n.t = x;"
        + " END"
    };

    private static final String[] queries = {
        "SELECT * FROM v1 ORDER BY id", "SELECT * FROM v2 ORDER BY 1",
        "SELECT * FROM v3 ORDER BY 1", "SELECT * FROM v4 ORDER BY 1",
        "VALUES f1(" + TIME + ")", "VALUES f2(" + TIME + ")",
        "VALUES f3(" + TIME + ")", "SELECT * FROM TABLE(f4())",
        "SELECT table_name, column_name, data_type, datetime_precision FROM"
        + " information_schema.columns WHERE table_schema = 'PUBLIC' AND"
        + " column_name NOT LIKE 'X_%' AND column_name <> 'ID' ORDER BY 1,"
        + " 2",
        "SELECT view_definition FROM information_schema.views WHERE"
        + " table_schema = 'PUBLIC' ORDER BY table_name",
        "SELECT routine_definition FROM information_schema.routines WHERE"
        + " routine_schema = 'PUBLIC' ORDER BY routine_name",
        "SELECT check_clause FROM information_schema.check_constraints WHERE"
        + " constraint_schema = 'PUBLIC' ORDER BY 1"
    };

    private File       dir;
    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        dir = Files.createTempDirectory("oradate").toFile();

        open();
    }

    protected void tearDown() throws Exception {

        s.execute("SHUTDOWN");

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:hsqldb:file:" + dir.getPath()
                                        + "/db", "SA", "");
        s = c.createStatement();
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(' ');
                }

                sb.append('\n');
            }
        }

        // the name of a routine is made by the database
        return sb.toString().replaceAll("SPECIFIC \\w+ ", "");
    }

    private String[] queryAll() throws SQLException {

        String[] results = new String[queries.length];

        for (int i = 0; i < queries.length; i++) {
            results[i] = query(queries[i]);
        }

        return results;
    }

    /** the rows of the triggers, the procedure and the domain */
    private void checkChanges(int id) throws SQLException {

        String message = "phase " + id;

        s.execute("DELETE FROM tc");
        s.execute("DELETE FROM te");
        s.execute("DELETE FROM td");
        s.execute("INSERT INTO te(id, t) VALUES (" + id + ", " + TIME + ')');
        s.execute("INSERT INTO td(id, a) VALUES (" + id + ", " + TIME + ')');
        assertEquals(message, id + " 2020-01-02 10:11:12.000000 \n",
                     query("SELECT id, t FROM te"));
        assertEquals(message,
                     id + " 2020-01-02 10:11:12.000000"
                     + " 2020-01-02 10:11:12.000000 \n",
                     query("SELECT id, t, g FROM tc"));
        assertEquals(message, id + " 2020-01-02 10:11:12 \n",
                     query("SELECT id, a FROM td"));

        try (java.sql.CallableStatement cs = c.prepareCall("CALL p1("
                + TIME + ", ?)")) {
            cs.registerOutParameter(1, java.sql.Types.TIMESTAMP);
            cs.execute();
            assertEquals(message, "2020-01-02 10:11:12.0",
                         cs.getTimestamp(1).toString());
        }

        try {
            s.execute("INSERT INTO tc(t) VALUES (TIMESTAMP"
                      + " '2020-01-02 00:00:00.3')");
            fail(message);
        } catch (SQLException e) {
            assertEquals("23513", e.getSQLState());
        }
    }

    public void testStoredObjects() throws Exception {

        s.execute("SET DATABASE SQL SYNTAX ORA TRUE");

        for (String sql : objects) {
            s.execute(sql);
        }

        s.execute("INSERT INTO ta VALUES (1, " + TIME + ", " + TIME
                  + "), (2, NULL, TIMESTAMP '2020-01-02 00:00:00'), (3, DATE"
                  + " '2020-01-03', DATE '2020-01-03')");

        String[] expected = queryAll();

        assertEquals("1 2020-01-02 10:11:12 2020-01-02 10:11:12 \n"
                     + "2 2020-01-02 00:00:00 null \n"
                     + "3 2020-01-03 00:00:00 2020-01-03 00:00:00 \n",
                     expected[0]);
        assertEquals("2020-01-02 10:11:12.000000 \n", expected[5]);
        checkChanges(0);

        // without a checkpoint, from the log
        String[] ends = {
            "SHUTDOWN IMMEDIATELY", "SHUTDOWN", "ALTER", "SHUTDOWN SCRIPT",
            "ALTER", "SHUTDOWN IMMEDIATELY", "SHUTDOWN COMPACT", "OFF",
            "SHUTDOWN", "ALTER", "SHUTDOWN SCRIPT"
        };

        for (int i = 0; i < ends.length; i++) {
            if (ends[i].equals("OFF")) {
                s.execute("SET DATABASE SQL SYNTAX ORA FALSE");
            } else if (ends[i].equals("ALTER")) {
                for (String table : new String[] { "ta", "tc", "te" }) {
                    s.execute("ALTER TABLE " + table + " ADD COLUMN x" + i
                              + " INT");
                }

                s.execute("ALTER TABLE ta DROP COLUMN x" + i);
            } else {
                s.execute(ends[i]);
                open();
            }

            String[] results = queryAll();

            for (int j = 0; j < queries.length; j++) {
                assertEquals(ends[i] + ' ' + i + ' ' + queries[j],
                             expected[j], results[j]);
            }

            checkChanges(i + 1);
        }
    }

    /** a type of the statement is not changed by the mode */
    public void testEarlierObjects() throws SQLException {

        s.execute("CREATE TABLE ta(id INT, t TIMESTAMP, g TIMESTAMP GENERATED"
                  + " ALWAYS AS (CAST(t AS DATE)), d DATE, CHECK (CAST(t AS"
                  + " DATE) <> DATE '2020-01-05'))");
        s.execute("CREATE VIEW va AS SELECT CAST(t AS DATE) AS x, d FROM ta");
        s.execute("CREATE FUNCTION fa(a TIMESTAMP) RETURNS TIMESTAMP READS SQL"
                  + " DATA BEGIN ATOMIC DECLARE x DATE; SET x = a; RETURN"
                  + " (SELECT MAX(CAST(x AS DATE)) FROM ta); END");
        s.execute("CREATE TABLE tb(t TIMESTAMP)");
        s.execute("CREATE TRIGGER tr AFTER INSERT ON tb REFERENCING NEW ROW AS"
                  + " n FOR EACH ROW WHEN (CAST(n.t AS DATE) < DATE"
                  + " '2020-01-03') INSERT INTO ta(id, t) VALUES (2, CAST(n.t"
                  + " AS DATE))");
        s.execute("INSERT INTO ta(id, t, d) VALUES (1, " + TIME
                  + ", DATE '2020-01-01')");
        s.execute("SET DATABASE SQL SYNTAX ORA TRUE");

        for (int i = 0; i < 6; i++) {
            s.execute("DELETE FROM ta WHERE id = 2");
            s.execute("INSERT INTO tb(t) VALUES (" + TIME + ')');
            assertEquals("2020-01-02 2020-01-01 \n2020-01-02 null \n",
                         query("SELECT * FROM va ORDER BY 2 DESC NULLS LAST"));
            assertEquals("2020-01-02 00:00:00.000000 \n",
                         query("VALUES fa(" + TIME + ')'));
            assertEquals("1 2020-01-02 00:00:00.000000 \n"
                         + "2 2020-01-02 00:00:00.000000 \n",
                         query("SELECT id, g FROM ta ORDER BY id"));

            try {
                s.execute("INSERT INTO ta(t) VALUES (TIMESTAMP"
                          + " '2020-01-05 10:00:00')");
                fail();
            } catch (SQLException e) {
                assertEquals("23513", e.getSQLState());
            }

            switch (i) {

                case 0 :
                case 3 :
                    s.execute("ALTER TABLE ta ADD COLUMN x" + i + " INT");
                    s.execute("ALTER TABLE tb ADD COLUMN x" + i + " INT");
                    break;

                case 1 :
                    s.execute("SHUTDOWN IMMEDIATELY");
                    open();
                    break;

                default :
                    s.execute("SHUTDOWN");
                    open();
            }
        }
    }

    public void testArray() throws SQLException {

        s.execute("SET DATABASE SQL SYNTAX ORA TRUE");
        s.execute("CREATE TABLE t(a DATE ARRAY, b DATE ARRAY[3] DEFAULT"
                  + " ARRAY[])");
        s.execute("CREATE VIEW v AS SELECT CAST(a AS DATE ARRAY) AS x FROM t");
        s.execute("INSERT INTO t(a) VALUES (ARRAY[" + TIME + "])");

        for (int i = 0; i < 2; i++) {
            assertEquals("2020-01-02 10:11:12 2020-01-02 10:11:12 \n",
                         query("SELECT a[1], x[1] FROM t, v"));
            s.execute("SHUTDOWN SCRIPT");
            open();
        }
    }
}
