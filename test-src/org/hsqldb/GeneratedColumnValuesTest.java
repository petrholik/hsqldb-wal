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

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.trigger.Trigger;

/**
 * The generated columns are calculated from the values that are stored in the
 * row, after they are rounded, truncated or padded according to the types of
 * the columns.
 */
@ForSubject(Table.class)
public class GeneratedColumnValuesTest extends TestCase {

    // type, value, expression, type of the generated column, result
    private static final String[][] types = {
        { "DECIMAL(5,2)", "1.239", "c * 10", "DECIMAL(10,4)", "12.4000" },
        { "DECIMAL(5,2)", "-1.239", "c * 10", "DECIMAL(10,4)", "-12.4000" },
        { "DECIMAL(5,2)", "1.239", "CAST(c AS VARCHAR(9))", "VARCHAR(9)",
          "1.24" }, { "NUMERIC(4,0)", "7.4", "c * 2", "DOUBLE", "14.0E0" },
        { "INT", "7.4", "c * 2", "DOUBLE", "14.0E0" },
        { "INT", "7.4E0", "c * 2", "DOUBLE", "14.0E0" },
        { "BIGINT", "'12'", "c + 1", "INT", "13" },
        { "CHAR(5)", "'ab'", "'<' || c || '>'", "VARCHAR(9)", "<ab   >" },
        { "CHAR(5)", "'ab'", "CHAR_LENGTH(c)", "INT", "5" },
        { "CHAR(5)", "'abcde  '", "CHAR_LENGTH(c)", "INT", "5" },
        { "VARCHAR(3)", "'abc   '", "CHAR_LENGTH(c)", "INT", "3" },
        { "VARCHAR(3)", "'abc   '", "'<' || c || '>'", "VARCHAR(9)",
          "<abc>" }, { "VARCHAR(5)", "'ab '", "CHAR_LENGTH(c)", "INT", "3" },
        { "BINARY(4)", "X'0102'", "OCTET_LENGTH(c)", "INT", "4" },
        { "VARBINARY(4)", "X'0102'", "OCTET_LENGTH(c)", "INT", "2" },
        { "BIT(8)", "B'101'", "BIT_LENGTH(c)", "INT", "8" },
        { "TIMESTAMP(0)", "TIMESTAMP '2020-01-01 10:00:00.75'", "c",
          "TIMESTAMP(3)", "2020-01-01 10:00:00.000" },
        { "TIMESTAMP(1)", "TIMESTAMP '2020-01-01 10:00:00.77'",
          "EXTRACT(SECOND FROM c)", "DECIMAL(9,3)", "0.700" },
        { "TIME(0)", "TIME '10:00:00.75'", "c", "TIME(3)", "10:00:00.000" },
        { "DATE", "TIMESTAMP '2020-01-01 10:00:00'", "c", "TIMESTAMP(0)",
          "2020-01-01 00:00:00" },
        { "INTERVAL HOUR", "INTERVAL '1:59' HOUR TO MINUTE", "c",
          "INTERVAL HOUR TO MINUTE", "1:00" },
        { "DECIMAL(5,2) ARRAY", "ARRAY[1.239]", "c[1] * 10", "DECIMAL(10,4)",
          "12.4000" },
        { "CHAR(3) ARRAY", "ARRAY['a']", "CHAR_LENGTH(c[1])", "INT", "3" },
        { "dom", "1.239", "c * 10", "DECIMAL(10,4)", "12.4000" },
        { "DOUBLE", "1.239", "c * 10", "DECIMAL(10,4)", "12.3900" },
        { "DECIMAL(5,2)", "NULL", "COALESCE(c, 1.239) * 10", "DECIMAL(10,4)",
          "12.3900" }
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {

        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:generatedcolumnvalues",
            "SA",
            "");
        st         = connection.createStatement();

        st.execute("CREATE DOMAIN dom AS DECIMAL(5,2)");
        st.execute("CREATE TABLE one(i INT)");
        st.execute("INSERT INTO one VALUES (1)");
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN IMMEDIATELY");
        connection.close();
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        }

        return sb.toString().trim();
    }

    /** the values are the same as those calculated by a query */
    private void assertValues(String[] type, String expected, int rows)
    throws SQLException {

        String message = String.join(", ", type);

        assertEquals(message, String.valueOf(rows),
                     query("SELECT COUNT(*) FROM t"));
        assertEquals(message, expected, query("SELECT DISTINCT v FROM t"));
        assertEquals(message, "0",
                     query("SELECT COUNT(*) FROM t WHERE v IS DISTINCT FROM"
                           + " CAST(" + type[2] + " AS " + type[3] + ")"));
    }

    public void testTypes() throws Exception {

        for (String[] type : types) {
            String definition = "(id INT GENERATED BY DEFAULT AS IDENTITY, v "
                                + type[3] + " GENERATED ALWAYS AS (" + type[2]
                                + "), c " + type[0] + ", w " + type[3]
                                + " GENERATED ALWAYS AS (" + type[2] + "))";

            for (String kind : new String[]{ "MEMORY", "CACHED", "TEMP" }) {
                String message = kind + " " + String.join(", ", type);

                try {
                    st.execute("CREATE " + kind + " TABLE t" + definition
                               + (kind.equals("TEMP")
                                  ? " ON COMMIT PRESERVE ROWS"
                                  : ""));

                    // all the statements that insert rows
                    st.execute("INSERT INTO t(c) VALUES (" + type[1] + ")");
                    st.execute("INSERT INTO t(c) VALUES (" + type[1] + "), ("
                               + type[1] + ")");
                    st.execute("INSERT INTO t(c) SELECT " + type[1]
                               + " FROM one");
                    st.execute("MERGE INTO t USING one ON t.id = -i WHEN NOT"
                               + " MATCHED THEN INSERT (c) VALUES (" + type[1]
                               + ")");
                    st.execute("INSERT INTO t(id, v, c, w) VALUES (DEFAULT,"
                               + " DEFAULT, " + type[1] + ", DEFAULT)");
                    assertValues(type, type[4], 6);

                    // nothing changes with the row
                    st.execute("UPDATE t SET id = id + 10");
                    assertValues(type, type[4], 6);
                    st.execute("UPDATE t SET c = NULL");
                    st.execute("UPDATE t SET c = " + type[1]);
                    assertValues(type, type[4], 6);
                    st.execute("UPDATE t SET c = NULL");
                    st.execute("MERGE INTO t USING one ON i = 1 WHEN MATCHED"
                               + " THEN UPDATE SET c = " + type[1]);
                    assertValues(type, type[4], 6);
                    st.execute("UPDATE t SET (c) = (SELECT " + type[1]
                               + " FROM one)");
                    assertValues(type, type[4], 6);
                    assertEquals(message, query("SELECT v FROM t"),
                                 query("SELECT w FROM t"));
                } catch (SQLException e) {
                    throw new SQLException(message + " " + e.getMessage(),
                                           e.getSQLState(), e);
                }

                st.execute("DROP TABLE t");
            }
        }
    }

    public void testDefaults() throws Exception {

        st.execute("CREATE TABLE t(id INT, c CHAR(4) DEFAULT 'a', n"
                   + " DECIMAL(5,2) DEFAULT 1.5, l INT GENERATED ALWAYS AS"
                   + " (CHAR_LENGTH(c)), m VARCHAR(9) GENERATED ALWAYS AS"
                   + " (CAST(n AS VARCHAR(9))))");
        st.execute("INSERT INTO t(id) VALUES (1)");
        st.execute("INSERT INTO t(id, c, n) VALUES (2, DEFAULT, DEFAULT)");
        st.execute("INSERT INTO t(id, c, n) VALUES (3, 'b', 1)");
        st.execute("UPDATE t SET c = DEFAULT, n = DEFAULT WHERE id = 3");
        assertEquals("4 4 4", query("SELECT l FROM t"));
        assertEquals("1.50 1.50 1.50", query("SELECT m FROM t"));
    }

    public void testPreparedStatementAndResultSet() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, n DECIMAL(5,2), c"
                   + " CHAR(4), m DECIMAL(10,4) GENERATED ALWAYS AS (n * 10),"
                   + " l INT GENERATED ALWAYS AS (CHAR_LENGTH(c)))");

        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO t(id, n, c) VALUES (?, ?, ?)")) {
            for (int i = 0; i < 3; i++) {
                ps.setInt(1, i);
                ps.setBigDecimal(2, new BigDecimal("1.239"));
                ps.setString(3, "a");
                ps.addBatch();
            }

            ps.executeBatch();
        }

        try (Statement rst = connection.createStatement(
                    ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE);
                ResultSet rs = rst.executeQuery("SELECT id, n, c FROM t")) {
            rs.next();
            rs.updateBigDecimal(2, new BigDecimal("2.239"));
            rs.updateString(3, "b");
            rs.updateRow();
            rs.moveToInsertRow();
            rs.updateInt(1, 7);
            rs.updateBigDecimal(2, new BigDecimal("3.239"));
            rs.updateString(3, "c");
            rs.insertRow();
        }

        assertEquals("22.4000 12.4000 12.4000 32.4000",
                     query("SELECT m FROM t ORDER BY id"));
        assertEquals("4 4 4 4", query("SELECT l FROM t"));
    }

    /** the values that are changed by the triggers */
    public void testTriggers() throws Exception {

        for (String trigger : new String[] {
            " REFERENCING NEW AS nw FOR EACH ROW SET nw.n = nw.n + 0.004,"
            + " nw.c = 'ab', nw.s = SUBSTRING(nw.s FROM 1 FOR 3)",
            " FOR EACH ROW CALL \"" + JavaTrigger.class.getName() + "\""
        }) {
            st.execute("CREATE TABLE t(id INT PRIMARY KEY, n DECIMAL(5,2), c"
                       + " CHAR(4), s VARCHAR(3), m DECIMAL(10,4) GENERATED"
                       + " ALWAYS AS (n * 10), l INT GENERATED ALWAYS AS"
                       + " (CHAR_LENGTH(c)), k INT GENERATED ALWAYS AS"
                       + " (CHAR_LENGTH(s)))");
            st.execute("CREATE TRIGGER tri BEFORE INSERT ON t" + trigger);
            st.execute("CREATE TRIGGER tru BEFORE UPDATE ON t" + trigger);
            st.execute("INSERT INTO t(id, n, c, s) VALUES (1, 1.23, 'x',"
                       + " 'abc')");
            assertEquals(trigger, "1.23", query("SELECT n FROM t"));
            assertEquals(trigger, "12.3000", query("SELECT m FROM t"));
            assertEquals(trigger, "4", query("SELECT l FROM t"));
            assertEquals(trigger, "3", query("SELECT k FROM t"));
            st.execute("UPDATE t SET n = 2.23, s = 'a'");
            assertEquals(trigger, "2.23", query("SELECT n FROM t"));
            assertEquals(trigger, "22.3000", query("SELECT m FROM t"));
            assertEquals(trigger, "4", query("SELECT l FROM t"));
            assertEquals(trigger, "1", query("SELECT k FROM t"));
            st.execute("DROP TABLE t");
        }
    }

    public static class JavaTrigger implements Trigger {

        public void fire(int type, String trigName, String tabName,
                         Object[] oldRow, Object[] newRow) {
            newRow[1] = ((BigDecimal) newRow[1]).add(new BigDecimal("0.004"));
            newRow[2] = "ab";
        }
    }

    /** the constraints and the indexes use the same value */
    public void testConstraints() throws Exception {

        st.execute("CREATE TABLE t(id INT, n DECIMAL(5,2), m DECIMAL(10,4)"
                   + " GENERATED ALWAYS AS (n * 10), UNIQUE (m), CHECK (m <"
                   + " 90))");
        st.execute("CREATE TABLE c(m DECIMAL(10,4) REFERENCES t(m), n"
                   + " DECIMAL(5,2), g DECIMAL(10,4) GENERATED ALWAYS AS (n *"
                   + " 10))");
        st.execute("ALTER TABLE c ADD FOREIGN KEY (g) REFERENCES t(m)");
        st.execute("INSERT INTO t(id, n) VALUES (1, 1.239)");
        assertFails("23505", "INSERT INTO t(id, n) VALUES (2, 1.24)");
        assertFails("23505", "INSERT INTO t(id, n) VALUES (2, 1.241)");
        assertFails("23513", "INSERT INTO t(id, n) VALUES (2, 8.999)");
        st.execute("INSERT INTO c(m, n) VALUES (12.4, 1.238)");
        assertFails("23503", "INSERT INTO c(m) VALUES (12.39)");
        assertFails("23503", "INSERT INTO c(n) VALUES (1.23)");
        assertEquals("1", query("SELECT id FROM t WHERE m = 12.4"));
        assertEquals("1", query("SELECT t.id FROM t JOIN c ON t.m = c.g"));
    }

    /** the values that are too long are refused as before */
    public void testRefused() throws Exception {

        st.execute("CREATE TABLE t(id INT, s VARCHAR(3), l INT GENERATED"
                   + " ALWAYS AS (CHAR_LENGTH(s)), n DECIMAL(3,1), m"
                   + " DECIMAL(3,1) GENERATED ALWAYS AS (n * 5), k INT"
                   + " GENERATED ALWAYS AS (10 / id))");
        st.execute("INSERT INTO t(id, s, n) VALUES (1, 'abc', 1)");
        assertFails("22001", "INSERT INTO t(id, s) VALUES (2, 'abcd')");
        assertFails("22001", "UPDATE t SET s = 'abcd'");
        assertFails("22003", "INSERT INTO t(id, n) VALUES (2, 100)");
        assertFails("22003", "UPDATE t SET n = 100");
        assertFails("22003", "INSERT INTO t(id, n) VALUES (2, 50)");
        assertFails("22003", "UPDATE t SET n = 50");
        assertFails("22012", "INSERT INTO t(id) VALUES (0)");
        assertFails("22012", "UPDATE t SET id = 0");
        assertEquals("1", query("SELECT id FROM t"));
        assertEquals("5.0", query("SELECT m FROM t"));
    }

    /** the start of the system period */
    public void testSystemPeriod() throws Exception {

        st.execute("CREATE TABLE t(id INT PRIMARY KEY, s TIMESTAMP(6) WITH"
                   + " TIME ZONE GENERATED ALWAYS AS ROW START, e TIMESTAMP(6)"
                   + " WITH TIME ZONE GENERATED ALWAYS AS ROW END, y INT"
                   + " GENERATED ALWAYS AS (EXTRACT(YEAR FROM s)), PERIOD FOR"
                   + " SYSTEM_TIME (s, e)) WITH SYSTEM VERSIONING");
        st.execute("INSERT INTO t(id) VALUES (1)");
        assertEquals(query("SELECT EXTRACT(YEAR FROM s) FROM t"),
                     query("SELECT y FROM t"));
        st.execute("UPDATE t SET id = 2");
        assertEquals(query("SELECT EXTRACT(YEAR FROM s) FROM t"),
                     query("SELECT y FROM t"));
    }

    private void assertFails(String state, String sql) {

        try {
            st.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + " " + e, state, e.getSQLState());
        }
    }
}
