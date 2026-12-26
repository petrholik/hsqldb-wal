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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * After ALTER COLUMN with another type the table behaves as a new table with
 * the new type into which the rows are inserted.
 */
@ForSubject(TableWorks.class)
public class AlterColumnTypeTest extends TestCase {

    // the types and the values of columns
    private static final String[][] types = {
        {
            "VARCHAR(10)", "VARCHAR(4)", "CHAR(4)", "CHAR(10)",
            "VARCHAR(10) COLLATE SQL_TEXT_UCC", "VARCHAR(10) COLLATE no_pad",
            "VARCHAR(4) COLLATE \"Czech\"", "CHAR(10) COLLATE SQL_TEXT_UCC",
            "VARCHAR_IGNORECASE(4)", "CLOB", "CLOB(4)"
        }, {
            "BINARY(4)", "VARBINARY(4)", "VARBINARY(10)", "BINARY(6)",
            "BLOB", "BLOB(4)"
        }, {
            "UUID", "BINARY(16)", "VARBINARY(20)", "BINARY(20)"
        }, {
            "BIT(4)", "BIT VARYING(4)", "BIT VARYING(10)", "BIT(6)"
        }, {
            "TINYINT", "SMALLINT", "INT", "BIGINT", "DOUBLE", "DECIMAL(5)",
            "DECIMAL(5,2)", "DECIMAL(10,1)", "NUMERIC(12,2)"
        }, {
            "DATE", "TIMESTAMP(0)", "TIMESTAMP(3)", "TIMESTAMP(6)"
        }, {
            "TIME(0)", "TIME(3)", "TIME(6)"
        }, {
            "INTERVAL DAY(5)", "INTERVAL DAY(2)", "INTERVAL DAY(2) TO HOUR",
            "INTERVAL DAY(5) TO SECOND(3)", "INTERVAL DAY(2) TO SECOND(0)",
            "INTERVAL HOUR(4)", "INTERVAL HOUR(2) TO MINUTE"
        }, {
            "INTERVAL YEAR(4)", "INTERVAL YEAR(2)",
            "INTERVAL YEAR(2) TO MONTH", "INTERVAL MONTH(5)"
        }
    };
    private static final String[][] values = {
        { "'abc'", "'ABC'", "'abc '", "'Abc'", "'abc      '", "''", "'b'",
          "'B'", "'Abd'", "'abcdefg'" },
        { "X'0102'", "X'010200'", "X'01020000'", "X'01020000000'", "X''",
          "X'FF'", "X'010203040506'" },
        { "X'000102030405060708090a0b0c0d0e0f'",
          "X'f00102030405060708090a0b0c0d0e0f'", "X'01'",
          "X'000102030405060708090a0b0c0d0e0f00000000'",
          "X'000102030405060708090a0b0c0d0e0f01'" },
        { "B'1'", "B'10'", "B'1000'", "B'100000'", "B''", "B'0110'",
          "B'10000001'" },
        { "0", "1", "-1", "100", "200", "40000", "1.5", "1.55", "1.549",
          "99999", "100000", "3000000000", "-0.5" },
        { "TIMESTAMP '2020-01-01 00:00:00'",
          "TIMESTAMP '2020-01-01 10:00:00'",
          "TIMESTAMP '2020-01-01 10:00:00.5'",
          "TIMESTAMP '2020-01-01 10:00:00.123456'",
          "TIMESTAMP '1500-12-31 23:59:59.999999'",
          "TIMESTAMP '2020-01-02 00:00:00'" },
        { "TIME '00:00:00'", "TIME '10:00:00.5'", "TIME '10:00:00.123456'",
          "TIME '23:59:59.999999'" },
        { "INTERVAL '1' DAY", "INTERVAL '99' DAY", "INTERVAL '100' DAY",
          "INTERVAL '1 01:01:01.234' DAY TO SECOND",
          "INTERVAL '-1 23:59:59.999' DAY TO SECOND",
          "INTERVAL '24:00' HOUR TO MINUTE", "INTERVAL '12345' DAY(5)" },
        { "INTERVAL '1' YEAR", "INTERVAL '99' YEAR", "INTERVAL '100' YEAR(3)",
          "INTERVAL '1-1' YEAR TO MONTH", "INTERVAL '-13' MONTH",
          "INTERVAL '1200' MONTH(4)" }
    };
    private static final String[] keys = {
        "", " PRIMARY KEY", " UNIQUE", null
    };
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + getName(), "SA", "");
        st         = connection.createStatement();

        st.execute("CREATE COLLATION no_pad FOR INFORMATION_SCHEMA.SQL_TEXT"
                   + " FROM INFORMATION_SCHEMA.SQL_TEXT NO PAD");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
        connection.close();
    }

    private String getState(String sql) {

        try {
            st.execute(sql);

            return "00000";
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    private List<String> getRows(String sql) {

        List<String> rows = new ArrayList<>();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                rows.add(rs.getString(1) + " " + rs.getString(2));
            }
        } catch (SQLException e) {
            rows.add(e.getSQLState());
        }

        return rows;
    }

    private static boolean isLob(String type) {
        return type.contains("LOB");
    }

    public void testStrings() throws Exception {
        checkTypes(0);
    }

    public void testBinary() throws Exception {
        checkTypes(1);
    }

    public void testUuid() throws Exception {
        checkTypes(2);
    }

    public void testBits() throws Exception {
        checkTypes(3);
    }

    public void testNumbers() throws Exception {
        checkTypes(4);
    }

    public void testDates() throws Exception {
        checkTypes(5);
    }

    public void testTimes() throws Exception {
        checkTypes(6);
    }

    public void testDayIntervals() throws Exception {
        checkTypes(7);
    }

    public void testYearIntervals() throws Exception {
        checkTypes(8);
    }

    private void checkTypes(int group) throws SQLException {

        for (String from : types[group]) {
            for (String to : types[group]) {
                for (String key : keys) {
                    if ((isLob(from) || isLob(to)) && !"".equals(key)) {
                        continue;
                    }

                    checkType(from, to, key, values[group], -1);
                }

                for (int i = 0; i < values[group].length; i++) {
                    checkType(from, to, "", values[group], i);
                }
            }
        }
    }

    /** a null key stands for an index */
    private void checkType(String from, String to, String key, String[] list,
                           int only) throws SQLException {

        String message    = from + " to " + to + " key " + key + " value "
                            + (only < 0 ? "all" : list[only]);
        String definition = key == null
                            ? ""
                            : key;

        st.execute("CREATE TABLE t (id INT, a " + from + definition + ")");
        st.execute("CREATE TABLE n (id INT, a " + to + definition + ")");

        if (key == null) {
            st.execute("CREATE INDEX it ON t (a)");
            st.execute("CREATE INDEX i2 ON n (a)");
        }

        for (int i = 0; i < list.length; i++) {
            if (only < 0 || only == i) {
                getState("INSERT INTO t VALUES (" + i + ", " + list[i] + ")");
            }
        }

        List<String> before = getRows("SELECT id, a FROM t ORDER BY id");
        String       copied = getState("INSERT INTO n SELECT * FROM t");
        String       state  = getState("ALTER TABLE t ALTER COLUMN a SET DATA"
                                       + " TYPE " + to);

        if (!state.equals("00000")) {

            // the table is not changed
            assertFalse(message + " " + state, copied.equals("00000"));
            assertEquals(message, before,
                         getRows("SELECT id, a FROM t ORDER BY id"));
        } else {
            assertEquals(message, "00000", copied);
            checkSameTables(message);

            // the index and the constraints are those of the new type
            for (int i = 0; i < list.length; i++) {
                String row = " VALUES (" + (100 + i) + ", " + list[i] + ")";

                assertEquals(message + row, getState("INSERT INTO n" + row),
                             getState("INSERT INTO t" + row));
            }

            checkSameTables(message);

            if (!isLob(to)) {
                String condition = " (SELECT a FROM n) AND a = ANY (SELECT a"
                                   + " FROM n)";

                assertEquals(message, getRows(
                    "SELECT id, a FROM n WHERE a IN" + condition
                    + " ORDER BY id"), getRows("SELECT id, a FROM t WHERE a IN"
                        + condition + " ORDER BY id"));

                for (String value : list) {
                    for (String operator : new String[] { "=", ">=", "<" }) {
                        String where = " WHERE a " + operator + " " + value
                                       + " ORDER BY id";

                        assertEquals(message + where,
                                     getRows("SELECT id, a FROM n" + where),
                                     getRows("SELECT id, a FROM t" + where));
                    }
                }

                List<String> order = getRows("SELECT a, 1 FROM t ORDER BY a");

                assertEquals(message, order,
                             getRows("SELECT a, 1 FROM n ORDER BY a"));
            }
        }

        st.execute("DROP TABLE t");
        st.execute("DROP TABLE n");
    }

    /** the new order is kept after a restart, also without a checkpoint */
    public void testReopened() throws Exception {

        String[][] changes = {
            // old type, new type, values
            { "VARCHAR(10)", "VARCHAR(10) COLLATE SQL_TEXT_UCC", "'b'", "'C'",
              "'a'", "'D'" },
            { "VARCHAR(10) COLLATE SQL_TEXT_UCC", "VARCHAR(12)", "'b'", "'C'",
              "'a'", "'D'" },
            { "VARCHAR(10)", "VARCHAR(3)", "'b      '", "'C'", "'a  '",
              "''" },
            { "BINARY(4)", "VARBINARY(4)", "X'01'", "X'0101'", "X'00'",
              "X'FF'" },
            { "VARCHAR(10)", "VARCHAR(10) COLLATE \"Czech\"", "'ch'", "'c'",
              "'i'", "'h'" }
        };
        File dir = Files.createTempDirectory("altercolumntype").toFile();

        try {
            for (int i = 0; i < changes.length; i++) {
                for (String table : new String[] { "MEMORY", "CACHED" }) {
                    for (String shutdown : new String[] {
                        "SHUTDOWN IMMEDIATELY", "SHUTDOWN", "SHUTDOWN SCRIPT"
                    }) {
                        checkReopened(new File(dir, "db" + i + table
                                               + shutdown.length()), table,
                                      shutdown, changes[i]);
                    }
                }
            }
        } finally {
            for (File file : dir.listFiles()) {
                file.delete();
            }

            dir.delete();
        }
    }

    private void checkReopened(File file, String table, String shutdown,
                               String[] change) throws SQLException {

        String       message = table + " " + shutdown + " " + change[1];
        String       url     = "jdbc:hsqldb:file:" + file.getPath();
        List<String> rows    = new ArrayList<>();
        List<String> found   = new ArrayList<>();

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement s = c.createStatement()) {
            s.execute("SET FILES WRITE DELAY FALSE");
            s.execute("CREATE " + table + " TABLE t (a " + change[0]
                      + " PRIMARY KEY, b INT)");

            for (int i = 2; i < change.length; i++) {
                s.execute("INSERT INTO t VALUES (" + change[i] + ", " + i
                          + ")");
            }

            s.execute("ALTER TABLE t ALTER COLUMN a SET DATA TYPE "
                      + change[1]);
        }

        for (int open = 0; open < 2; open++) {
            try (Connection c = DriverManager.getConnection(url, "SA", "");
                    Statement s = c.createStatement()) {
                List<String> current = new ArrayList<>();
                List<String> index   = new ArrayList<>();

                try (ResultSet rs = s.executeQuery(
                        "SELECT a, b FROM t ORDER BY a")) {
                    while (rs.next()) {
                        current.add(rs.getString(1) + "|" + rs.getInt(2));
                    }
                }

                for (int i = 2; i < change.length; i++) {
                    try (ResultSet rs = s.executeQuery(
                            "SELECT COUNT(*), MAX(b) FROM t WHERE a >= "
                            + change[i])) {
                        rs.next();
                        index.add(rs.getInt(1) + " " + rs.getInt(2));
                    }
                }

                if (open == 0) {
                    rows  = current;
                    found = index;
                }

                assertEquals(message, change.length - 2, current.size());
                assertEquals(message, rows, current);
                assertEquals(message, found, index);
                s.execute(open == 0
                          ? shutdown
                          : "SHUTDOWN");
            }
        }
    }

    /** the values are changed first, then checked */
    public void testDomain() throws Exception {

        st.execute("CREATE DOMAIN short AS VARCHAR(3)"
                   + " CHECK (CHAR_LENGTH(VALUE) < 3)");
        st.execute("CREATE TABLE t (id INT, a VARCHAR(10) PRIMARY KEY)");
        st.execute("INSERT INTO t VALUES (1, 'ab')");
        st.execute("ALTER TABLE t ALTER COLUMN a SET DATA TYPE short");
        assertEquals("23513", getState("INSERT INTO t VALUES (2, 'abc')"));
        assertEquals("00000", getState("INSERT INTO t VALUES (2, 'cd')"));
        assertEquals("[1 ab, 2 cd]",
                     getRows("SELECT id, a FROM t ORDER BY id").toString());
        st.execute("DROP TABLE t");
        st.execute("CREATE TABLE t (id INT, a VARCHAR(10))");
        st.execute("INSERT INTO t VALUES (1, 'abc')");
        assertEquals("23513", getState("ALTER TABLE t ALTER COLUMN a SET DATA"
                                       + " TYPE short"));
        st.execute("DROP TABLE t");
        st.execute("CREATE DOMAIN small AS DECIMAL(3,1) CHECK (VALUE <= 2)");

        // value, state, value in the table
        String[][] numbers = {
            { "1.99", "00000", "2.0" }, { "2.04", "00000", "2.0" },
            { "2.06", "23513", "2.06" }, { "NULL", "00000", "null" }
        };

        for (String[] number : numbers) {
            st.execute("CREATE TABLE t (id INT, a DECIMAL(5,2))");
            st.execute("INSERT INTO t VALUES (1, " + number[0] + ")");
            assertEquals(number[0], number[1],
                         getState("ALTER TABLE t ALTER COLUMN a SET DATA TYPE"
                                  + " small"));
            assertEquals("[1 " + number[2] + "]",
                         getRows("SELECT id, a FROM t").toString());
            st.execute("DROP TABLE t");
        }
    }

    private void checkSameTables(String message) {
        assertEquals(message, getRows("SELECT id, a FROM n ORDER BY id"),
                     getRows("SELECT id, a FROM t ORDER BY id"));
    }
}
