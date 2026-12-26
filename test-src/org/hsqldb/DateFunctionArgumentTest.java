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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * Arguments of all types, constants, columns, parameters and NULL in the
 * functions for dates, intervals and formats.
 */
public class DateFunctionArgumentTest extends TestCase {

    /** the columns of the table, with a value */
    private static final String[][] COLUMNS = {
        { "i INT", "3" }, { "l BIGINT", "4294967297" },
        { "n DECIMAL(5,2)", "2.55" }, { "e DOUBLE", "1.5E0" },
        { "v VARCHAR(20)", "'2020-01-31'" }, { "c CHAR(12)", "'2020-01-31'" },
        { "cl CLOB", "'2020-01-31'" }, { "d DATE", "DATE '2020-01-31'" },
        { "ts TIMESTAMP", "TIMESTAMP '2020-01-31 10:20:30'" },
        { "tz TIMESTAMP WITH TIME ZONE",
          "TIMESTAMP '2020-01-31 10:20:30+2:00'" },
        { "tm TIME", "TIME '10:20:30'" }, { "iv INTERVAL DAY",
                                            "INTERVAL '5' DAY" },
        { "im INTERVAL MONTH", "INTERVAL '5' MONTH" },
        { "vb VARBINARY(3)", "X'FA01'" }, { "bt BIT(3)", "B'101'" },
        { "u UUID", "UUID()" }, { "bl BLOB", "X'FA01'" },
        { "b BOOLEAN", "TRUE" }, { "a INT ARRAY", "ARRAY[1, 2]" }
    };

    private static final String[] FUNCTIONS = {
        "NEXT_DAY($, #)", "NUMTODSINTERVAL($, #)", "NUMTOYMINTERVAL($, #)",
        "RAND($)", "ROUND($)", "ROUND($, #)", "TRUNC($)", "TRUNC($, #)",
        "TRUNCATE($, #)", "TO_CHAR($)", "TO_CHAR($, #)", "TO_DATE($, #)",
        "TO_TIMESTAMP($, #)", "TO_TIMESTAMP_TZ($, #)", "TO_NUMBER($)",
        "TO_DSINTERVAL($)", "TO_YMINTERVAL($)", "DATEDIFF($, #)",
        "DATEDIFF($, #, #)", "DATEADD($, #, $)", "DATEADD('day', $, #)",
        "TIMESTAMPADD(SQL_TSI_DAY, $, #)", "TIMESTAMPDIFF(HOUR, $, #)",
        "ADD_MONTHS($, #)", "LAST_DAY($)", "MONTHS_BETWEEN($, #)"
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:datefunction", "SA",
                                        "");
        s = c.createStatement();

        StringBuilder columns = new StringBuilder("k INT");
        StringBuilder values  = new StringBuilder("1");

        for (String[] column : COLUMNS) {
            columns.append(", ").append(column[0]);
            values.append(", ").append(column[1]);
        }

        s.execute("CREATE TABLE t(" + columns + ')');
        s.execute("INSERT INTO t VALUES (" + values + ')');
        s.execute("INSERT INTO t(k) VALUES (2)");
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String get(String expression) throws SQLException {

        try (ResultSet rs = s.executeQuery("SELECT " + expression
                                           + " FROM t WHERE k = 1")) {
            rs.next();

            return String.valueOf(rs.getObject(1));
        }
    }

    private String getOrState(String expression) {

        try {
            return get(expression);
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** no combination of types ends with an internal error */
    public void testAllTypes() {

        String[] arguments = new String[COLUMNS.length * 3 + 1];

        for (int i = 0; i < COLUMNS.length; i++) {
            String column = COLUMNS[i][0];
            int    index  = column.indexOf(' ');

            arguments[i * 3]     = COLUMNS[i][1];
            arguments[i * 3 + 1] = column.substring(0, index);
            arguments[i * 3 + 2] = "CAST(NULL AS " + column.substring(index)
                                   + ')';
        }

        arguments[arguments.length - 1] = "NULL";

        for (String function : FUNCTIONS) {
            int count = 0;

            for (String first : arguments) {
                for (String second : arguments) {
                    String sql = function.replace("$", first)
                                         .replace("#", second);

                    for (int row = 1; row <= 2; row++) {
                        try (ResultSet rs = s.executeQuery(
                                "SELECT " + sql + " FROM t WHERE k = "
                                + row)) {
                            rs.next();
                            rs.getObject(1);
                            count++;
                        } catch (SQLException e) {
                            assertFalse(sql + ' ' + e,
                                        "S1000".equals(e.getSQLState()));
                        }
                    }

                    if (function.indexOf('#') < 0) {
                        break;
                    }
                }
            }

            // the unit is refused when it is not one of the names
            assertEquals(function, function.matches("DATE(DIFF|ADD).., #, .."),
                         count == 0);
        }
    }

    /** a text gives the same value or error in all character types */
    public void testCharacterTypes() throws SQLException {

        String[][] calls = {
            { "NEXT_DAY(d, $)", "MONDAY", "2020-02-03 00:00:00.0" },
            { "NEXT_DAY(d, $)", "fri", "2020-02-07 00:00:00.0" },
            { "NEXT_DAY(ts, $)", "Thu", "2020-02-06 00:00:00.0" },
            { "NEXT_DAY(d, $)", "x", "22007" },
            { "NEXT_DAY(d, $)", "", "22007" },
            { "NEXT_DAY($, 'MONDAY')", "2020-01-31", "2020-02-03 00:00:00.0" },
            { "NEXT_DAY($, 'MONDAY')", "x", "22007" },
            { "NUMTODSINTERVAL(1.5, $)", "DAY", "1 12:00:00.000000000" },
            { "NUMTODSINTERVAL(1.5, $)", " hour ", "0 01:30:00.000000000" },
            { "NUMTODSINTERVAL(1.5, $)", "Minute", "0 00:01:30.000000000" },
            { "NUMTODSINTERVAL(2, $)", "SECOND", "0 00:00:02.000000000" },
            { "NUMTODSINTERVAL(1.5, $)", "MONTH", "42566" },
            { "NUMTODSINTERVAL(1.5, $)", "MILLISECOND", "42566" },
            { "NUMTODSINTERVAL(1.5, $)", "SELECT", "42566" },
            { "NUMTODSINTERVAL(1.5, $)", "x", "42566" },
            { "NUMTODSINTERVAL(1.5, $)", "", "42566" },
            { "NUMTOYMINTERVAL(1.5, $)", "year", "1-06" },
            { "NUMTOYMINTERVAL(3, $)", " MONTH", "0-03" },
            { "NUMTOYMINTERVAL(3, $)", "DAY", "42566" },
            { "NUMTOYMINTERVAL(3, $)", "x", "42566" },
            { "NUMTOYMINTERVAL(3, $)", "", "42566" },
            { "ROUND(d, $)", "YYYY", "2020-01-01" },
            { "ROUND(ts, $)", "HH24", "2020-01-31 10:00:00.0" },
            { "ROUND(d, $)", "x", "42566" }, { "ROUND(d, $)", "", "42566" },
            { "TRUNC(d, $)", "MM", "2020-01-01" },
            { "TRUNC(ts, $)", "MI", "2020-01-31 10:20:00.0" },
            { "TRUNC(d, $)", "x", "42566" }, { "TRUNC(d, $)", "", "42566" },
            { "TO_CHAR(d, $)", "YYYY/MM", "2020/01" },
            { "TO_CHAR(i, $)", "99", "  3" },
            { "TO_CHAR(n, $)", "9.9", " 2.6" },
            { "TO_DATE(v, $)", "YYYY-MM-DD", "2020-01-31 00:00:00.0" },
            { "TO_DATE(cl, $)", "YYYY-MM-DD", "2020-01-31 00:00:00.0" },
            { "TO_DATE(cl, $)", "MM-YYYY", "22007" },
            { "TO_DATE($, 'DD.MM.YYYY')", "31.1.2020",
              "2020-01-31 00:00:00.0" },
            { "TO_TIMESTAMP($, 'DD.MM.YYYY HH24')", "31.01.2020 10",
              "2020-01-31 10:00:00.0" },
            { "TO_TIMESTAMP(cl, $)", "YYYY-MM-DD", "2020-01-31 00:00:00.0" },
            { "TO_NUMBER($)", " 12.5 ", "12.5" },
            { "TO_NUMBER($)", "x", "22018" },
            { "TO_DSINTERVAL($)", "1 2:3:4", "1 02:03:04.000000000" },
            { "TO_DSINTERVAL($)", "x", "22006" },
            { "TO_DSINTERVAL($)", "", "22006" },
            { "TO_YMINTERVAL($)", "1-2", "1-02" },
            { "TO_YMINTERVAL($)", "x", "22006" },
            { "DATEDIFF('day', $, d)", "2020-01-30", "1" },
            { "DATEDIFF('day', d, $)", "2020-01-30", "-1" },
            { "DATEADD('day', 1, CAST($ AS DATE))", "2020-01-30",
              "2020-01-31" }
        };

        s.execute("CREATE TABLE x(v VARCHAR(20), c CLOB)");

        for (String[] call : calls) {
            String text = '\'' + call[1] + '\'';

            s.execute("DELETE FROM x");
            s.execute("INSERT INTO x VALUES (" + text + ", " + text + ')');

            for (String argument : new String[] {
                text, "CAST(" + text + " AS CLOB)",
                "CAST(" + text + " AS VARCHAR(20))",
                "(SELECT v FROM x)", "(SELECT c FROM x)"
            }) {
                String sql    = call[0].replace("$", argument);
                String actual = getOrState(sql);

                if (call[0].startsWith("TO_NUMBER")
                        && actual.startsWith(call[2])) {
                    continue;
                }

                assertEquals(sql, call[2], actual);
            }

            if (!call[0].contains("CAST")) {
                try (PreparedStatement p = c.prepareStatement(
                        "SELECT " + call[0].replace("$", "?")
                        + " FROM t WHERE k = 1")) {
                    p.setString(1, call[1]);

                    String actual;

                    try (ResultSet rs = p.executeQuery()) {
                        rs.next();

                        actual = String.valueOf(rs.getObject(1));
                    } catch (SQLException e) {
                        actual = e.getSQLState();
                    }

                    if (!actual.startsWith(call[2])) {
                        assertEquals(call[0] + ' ' + call[1] + ' ' + actual,
                                     "22", actual.substring(0, 2));
                    }
                } catch (SQLException e) {
                    assertFalse(call[0] + ' ' + e,
                                "S1000".equals(e.getSQLState()));
                }
            }
        }
    }

    public void testNull() throws SQLException {

        for (String call : new String[] {
            "NEXT_DAY(d, $)", "NEXT_DAY($, 'MONDAY')", "NUMTODSINTERVAL(2, $)",
            "NUMTOYMINTERVAL(2, $)", "ROUND(d, $)", "ROUND(ts, $)",
            "ROUND($, 'MM')", "TRUNC(d, $)", "TRUNC(tz, $)", "TRUNC($, 'MM')",
            "TO_CHAR(d, $)", "TO_CHAR(i, $)", "TO_DATE(v, $)",
            "TO_DATE($, 'YYYY')", "TO_TIMESTAMP(cl, $)", "TO_DSINTERVAL($)",
            "TO_YMINTERVAL($)", "TO_NUMBER($)", "DATEDIFF('day', $, d)",
            "DATEDIFF('day', d, $)"
        }) {
            for (String argument : new String[] {
                "NULL", "CAST(NULL AS VARCHAR(4))", "CAST(NULL AS CLOB)",
                "(SELECT v FROM t WHERE k = 2)",
                "(SELECT cl FROM t WHERE k = 2)"
            }) {
                String sql = call.replace("$", argument);

                if (call.startsWith("ROUND($") || call.startsWith("TRUNC($")) {
                    if (!argument.equals("NULL")) {
                        assertEquals(sql, "42561", getOrState(sql));
                        continue;
                    }
                }

                assertEquals(sql, "null", get(sql));
            }
        }

        assertEquals("null", get("RAND(NULL)"));
        assertEquals("null", get("RAND(CAST(NULL AS INT))"));
        assertEquals("null", get("(SELECT RAND(i) FROM t WHERE k = 2)"));
        assertEquals("null", get("ROUND(NULL, NULL)"));
        assertEquals("null", get("ROUND(n, NULL)"));
        assertEquals("null", get("TRUNC(NULL, CAST(NULL AS VARCHAR(4)))"));
    }

    /** an argument of a wrong type is refused before the statement is run */
    public void testWrongTypes() {

        for (String call : new String[] {
            "NEXT_DAY(d, $)", "NEXT_DAY($, 'MONDAY')", "TO_DSINTERVAL($)",
            "TO_YMINTERVAL($)"
        }) {
            for (String[] column : COLUMNS) {
                String name = column[0].substring(0, column[0].indexOf(' '));

                if (name.matches("v|c|cl")) {
                    continue;
                }

                if (call.startsWith("NEXT_DAY($") && name.matches("d|t.")) {
                    continue;
                }

                String sql = call.replace("$", name);

                try {
                    c.prepareStatement("SELECT " + sql + " FROM t");
                    fail(sql);
                } catch (SQLException e) {
                    assertEquals(sql, "42563", e.getSQLState());
                }
            }
        }

        // the unit is a constant
        for (String unit : new String[] {
            "v || ''", "CAST('day' AS CLOB)", "LOWER(v)", "(SELECT v FROM t)",
            "CAST(NULL AS VARCHAR(5))", "''", "'x'", "v", "NULL"
        }) {
            assertEquals(unit, "42566",
                         getOrState("DATEDIFF(" + unit + ", d, d)"));
            assertEquals(unit, "42566",
                         getOrState("DATEADD(" + unit + ", 1, d)"));
        }
    }

    /**
     * A database of an older version with a view that is not valid now can be
     * opened. The function in the view failed also before.
     */
    public void testOlderVersion() throws Exception {

        File   dir = Files.createTempDirectory("datefunction").toFile();
        String url = "jdbc:hsqldb:file:" + dir.getPath() + "/db";

        try {
            try (Connection con = DriverManager.getConnection(url, "SA", "");
                    Statement st = con.createStatement()) {
                st.execute("CREATE TABLE r(d DATE, vv VARCHAR(5), ii INT)");
                st.execute("CREATE VIEW w1 AS SELECT NEXT_DAY(d, vv) AS x FROM"
                           + " r");
                st.execute("CREATE VIEW w2 AS SELECT TO_DSINTERVAL(vv) AS x,"
                           + " TO_YMINTERVAL(vv) AS y FROM r");
                st.execute("SHUTDOWN");
            }

            File   script = new File(dir, "db.script");
            String text   = new String(Files.readAllBytes(script.toPath()),
                                       "ISO-8859-1");
            String old = text.replaceAll("(NEXT_DAY|INTERVAL)(\\([^)]*)VV\\)",
                                         "$1$2II)");

            assertEquals(old, 3, old.split("II\\)", -1).length - 1);
            Files.write(script.toPath(), old.getBytes("ISO-8859-1"));

            for (int i = 0; i < 2; i++) {
                try (Connection con = DriverManager.getConnection(url, "SA",
                                                                  "");
                        Statement st = con.createStatement()) {
                    st.execute("INSERT INTO r VALUES (CURRENT_DATE, 'MON',"
                               + " 5)");

                    for (String view : new String[]{ "w1", "w2" }) {
                        try (ResultSet rs = st.executeQuery("TABLE " + view)) {
                            rs.next();
                            fail(view);
                        } catch (SQLException e) {
                            assertEquals(view, "42563", e.getSQLState());
                        }
                    }

                    st.execute("SHUTDOWN");
                }
            }
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }
}
