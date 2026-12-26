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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Arithmetic operations and concatenation with all pairs of types. Those that
 * are not possible are refused when the statement is compiled.
 */
@ForSubject(ExpressionArithmetic.class)
public class ExpressionArithmeticTypesTest extends TestCase {

    /** name of the type, a value, and the kind of the type */
    private static final String[][] types = {
        { "INT", "3", "N" }, { "BIGINT", "3", "N" }, { "SMALLINT", "3", "N" },
        { "DECIMAL(8, 2)", "2.5", "N" }, { "DOUBLE", "2.5E0", "N" },
        { "BOOLEAN", "TRUE", "O" }, { "CHAR(3)", "'2'", "S" },
        { "VARCHAR(10)", "'2'", "S" }, { "CLOB", "'2'", "S" },
        { "VARCHAR_IGNORECASE(10)", "'2'", "S" },
        { "BINARY(2)", "X'0102'", "B" }, { "VARBINARY(5)", "X'0102'", "B" },
        { "BLOB", "X'0102'", "B" }, { "BIT(3)", "B'101'", "B" },
        { "BIT VARYING(5)", "B'101'", "B" }, {
            "UUID", "CAST('12345678-1234-1234-1234-123456789012' AS UUID)", "U"
        }, { "DATE", "DATE '2020-01-02'", "D" },
        { "TIME", "TIME '10:11:12'", "T" },
        { "TIME WITH TIME ZONE", "TIME '10:11:12+1:00'", "T" },
        { "TIMESTAMP", "TIMESTAMP '2020-01-02 10:11:12'", "Z" }, {
            "TIMESTAMP WITH TIME ZONE",
            "TIMESTAMP '2020-01-02 10:11:12+1:00'", "Z"
        }, { "INTERVAL MONTH", "INTERVAL '3' MONTH", "M" }, {
            "INTERVAL YEAR TO MONTH", "INTERVAL '1-3' YEAR TO MONTH", "M"
        }, {
            "INTERVAL DAY TO SECOND", "INTERVAL '1 02:03:04' DAY TO SECOND",
            "I"
        }, { "INTERVAL HOUR", "INTERVAL '5' HOUR", "I" },
        { "INT ARRAY", "ARRAY[1, 2]", "A" },
        { "VARCHAR(5) ARRAY", "ARRAY['a']", "A" }, { "OTHER", "NULL", "O" }
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws SQLException {

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:arithtypes",
                "SA", "");
        st = connection.createStatement();

        StringBuilder columns = new StringBuilder("CREATE TABLE t(id INT");
        StringBuilder values  = new StringBuilder("INSERT INTO t VALUES (1");
        StringBuilder nulls   = new StringBuilder("INSERT INTO t VALUES (2");

        for (int i = 0; i < types.length; i++) {
            columns.append(", c").append(i).append(' ').append(types[i][0]);
            values.append(", ").append(types[i][1]);
            nulls.append(", NULL");
        }

        st.execute(columns + ")");
        st.execute(values + ")");
        st.execute(nulls + ")");
    }

    protected void tearDown() throws SQLException {
        st.execute("SHUTDOWN");
    }

    /** the kind of the result, or "" if the operation is not possible */
    private static String getKind(char op, String a, String b) {

        switch (op) {

            case '|' :
                if (a.equals("S") && !b.equals("B") && !b.equals("U")
                        || b.equals("S") && !a.equals("B") && !a.equals("U")) {
                    return a.equals("A") || b.equals("A") ? "?" : "S";
                }

                if (a.equals("A") || b.equals("A")) {
                    return "?";
                }

                return "BU".contains(a) && "BU".contains(b) ? "?" : "";

            case '+' :
                if (a.equals("S") || b.equals("S")) {
                    return getKind('|', a, b);
                }

                if ((a + b).equals("ID") || (a + b).equals("IZ")
                        || (a + b).equals("MD") || (a + b).equals("MZ")) {
                    return b;
                }

                if ((a + b).equals("IT")) {
                    return "T";
                }
            case '-' :
                if ("DZ".contains(a) && "IM".contains(b)) {
                    return a;
                }

                if ((a + b).equals("TI")) {
                    return "T";
                }

                // the difference is an interval
                if (op == '-'
                        && (a.equals("T") && b.equals("T")
                            || "DZ".contains(a) && "DZ".contains(b))) {
                    return "I";
                }

                return a.equals(b) && "NIM".contains(a) ? a : "";

            case '*' :
                if (a.equals("N") && "IM".contains(b)) {
                    return b;
                }
            default :
                if ("IM".contains(a) && b.equals("N")) {
                    return a;
                }

                // intervals divided by intervals
                if ("IM".contains(a) && a.equals(b) && op == '/') {
                    return "?";
                }

                return a.equals(b) && a.equals("N") ? "N" : "";
        }
    }

    /** the number of the results, or -1 if the operation is refused */
    private int getCount(String sql) throws SQLException {

        int count = 0;

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                if (rs.getObject(1) != null) {
                    count++;
                }
            }
        } catch (SQLException e) {
            String state = e.getSQLState();

            assertTrue(sql + ' ' + state + ' ' + e.getMessage(),
                       state.startsWith("4256"));

            return -1;
        }

        return count;
    }

    public void testAllTypes() throws SQLException {

        for (String op : new String[]{ "+", "-", "*", "/", "||" }) {
            for (int i = 0; i < types.length; i++) {
                for (int j = 0; j < types.length; j++) {
                    String kind = getKind(op.charAt(0), types[i][2],
                                          types[j][2]);

                    for (int k = 0; k < 4; k++) {
                        String a = (k & 1) == 0 ? "c" + i : types[i][1];
                        String b = (k & 2) == 0 ? "c" + j : types[j][1];

                        // the literal NULL has no type
                        if ((a + b).contains("NULL")) {
                            continue;
                        }

                        String sql = "SELECT " + a + ' ' + op + ' ' + b
                                     + " FROM t WHERE id > 0";
                        int    count   = getCount(sql);
                        String message = types[i][0] + ' ' + op + ' '
                                         + types[j][0] + ": " + sql;

                        if (kind.isEmpty()) {
                            assertEquals(message, -1, count);
                        } else if (!kind.equals("?")
                                   && !(types[i][0]
                                        + types[j][0]).contains("OTHER")) {
                            assertEquals(message, k == 3 ? 2 : 1, count);
                        }
                    }
                }
            }
        }
    }

    /** a NULL literal gets the type from the other side or is refused */
    public void testNull() throws SQLException {

        for (String op : new String[]{ "+", "-", "*", "/", "||" }) {
            for (int i = 0; i < types.length; i++) {
                getCount("SELECT NULL " + op + " c" + i + " FROM t");
                getCount("SELECT c" + i + ' ' + op + " NULL FROM t");
                getCount("SELECT NULL " + op + ' ' + types[i][1] + " FROM t");
                getCount("SELECT " + types[i][1] + ' ' + op + " NULL FROM t");
                getCount("SELECT SUM(id) " + op + " MAX(c" + i + ") FROM t");
            }
        }
    }

    public void testParameters() throws SQLException {

        for (String op : new String[]{ "+", "-", "*", "/", "||" }) {
            for (int i = 0; i < types.length; i++) {
                for (int k = 0; k < 2; k++) {
                    String sql = "SELECT " + (k == 0 ? "c" + i + op + '?'
                                                     : '?' + op + "c" + i)
                                 + " FROM t";

                    try (PreparedStatement ps =
                            connection.prepareStatement(sql)) {
                        ps.setNull(1, Types.NULL);

                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                assertNull(sql, rs.getObject(1));
                            }
                        }

                        assertFalse(sql + types[i][0], !op.equals("||")
                                    && "BUAO".contains(types[i][2]));
                    } catch (SQLException e) {
                        assertTrue(sql + ' ' + types[i][0] + ' '
                                   + e.getSQLState() + ' ' + e.getMessage(),
                                   e.getSQLState().startsWith("4256"));
                        assertFalse(sql + types[i][0],
                                    types[i][2].equals("N"));
                    }
                }
            }
        }
    }

    /** the operation was accepted and all inserts failed */
    public void testStoredExpressions() throws SQLException {

        for (int i = 0; i < types.length; i++) {
            if ("NMI".contains(types[i][2])) {
                continue;
            }

            for (String op : new String[]{ "-", "*", "/" }) {
                if (op.equals("-") && "DTZ".contains(types[i][2])) {
                    continue;
                }

                String expression = "(x " + op + " x)";

                for (String sql : new String[] {
                    "CREATE TABLE u(x " + types[i][0] + ", CHECK ("
                    + expression + " IS NOT NULL))",
                    "CREATE TABLE u(x " + types[i][0]
                    + ", y VARCHAR(50) GENERATED ALWAYS AS (CAST("
                    + expression + " AS VARCHAR(50))))",
                    "CREATE VIEW w AS SELECT " + expression.replace(
                        "x", "c" + i) + " AS y FROM t",
                    "CREATE FUNCTION f(x " + types[i][0]
                    + ") RETURNS VARCHAR(50) CONTAINS SQL RETURN CAST("
                    + expression + " AS VARCHAR(50))"
                }) {
                    try {
                        st.execute(sql);
                        fail(sql);
                    } catch (SQLException e) {
                        assertTrue(sql + ' ' + e.getSQLState() + ' '
                                   + e.getMessage(),
                                   e.getSQLState().startsWith("425"));
                    }
                }
            }
        }
    }

    public void testOracleSyntax() throws SQLException {

        st.execute("SET DATABASE SQL SYNTAX ORA TRUE");

        for (String op : new String[]{ "+", "-", "*", "/", "||" }) {
            for (int i = 0; i < types.length; i++) {
                for (int j = 0; j < types.length; j++) {

                    // the text of these values is not a number
                    if (types[i][2].equals("N") && types[j][2].equals("S")) {
                        assertEquals(1, getCount("SELECT c" + i + op + 'c'
                                                 + j + " FROM t"));
                    } else {
                        getCount("SELECT c" + i + op + 'c' + j + " FROM t");
                    }
                }
            }
        }
    }
}
