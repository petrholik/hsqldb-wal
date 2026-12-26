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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.IntervalType;

/**
 * The conditions on columns of the interval types find the same rows with an
 * index as without an index.
 */
@ForSubject(IntervalType.class)
public class IntervalIndexTest extends TestCase {

    private static final String[] secondTypes = {
        "SECOND", "SECOND(3,0)", "MINUTE", "MINUTE TO SECOND", "HOUR",
        "HOUR TO MINUTE", "HOUR TO SECOND", "DAY", "DAY TO HOUR",
        "DAY TO MINUTE", "DAY TO SECOND"
    };
    private static final String[] secondValues = {
        "'0' SECOND", "'1' SECOND", "'1.5' SECOND", "'-1.5' SECOND",
        "'59' SECOND", "'1' MINUTE", "'99' SECOND", "'100' SECOND(3)",
        "'101' SECOND(3)", "'-100' SECOND(3)", "'1:30' MINUTE TO SECOND",
        "'2' MINUTE", "'-2' MINUTE", "'1' HOUR", "'1:59' HOUR TO MINUTE",
        "'-1:59' HOUR TO MINUTE", "'2' HOUR", "'-2' HOUR", "'1' DAY",
        "'24' HOUR", "'2 03:04:05.6' DAY TO SECOND", "'99' HOUR",
        "'99' DAY", "'100' DAY(3)", "'-100' DAY(3)", "'9999' DAY(4)"
    };
    private static final String[] monthTypes = {
        "YEAR", "YEAR TO MONTH", "MONTH"
    };
    private static final String[] monthValues = {
        "'0' MONTH", "'1' MONTH", "'-1' MONTH", "'11' MONTH", "'12' MONTH",
        "'1' YEAR", "'-1' YEAR", "'1-06' YEAR TO MONTH",
        "'-1-06' YEAR TO MONTH", "'2' YEAR", "'99' MONTH", "'100' MONTH(3)",
        "'-100' MONTH(3)", "'9' YEAR", "'99' YEAR", "'-99' YEAR",
        "'99-11' YEAR TO MONTH", "'100' YEAR(3)", "'-100' YEAR(3)",
        "'999' YEAR(3)"
    };
    private static final String[] operators = {
        "=", "<>", "<", "<=", ">", ">=", "IS NOT DISTINCT FROM"
    };

    // conditions on column c for each table: without an index, with indexes
    private static final String[][] tables = {
        { "", "" }, { "UNIQUE INDEX i1 ON t1(c)", "" },
        { "INDEX i2 ON t2(k, c)", "k = 1 AND " },
        { "INDEX i3 ON t3(c DESC)", "" }, { "INDEX i4 ON t4(c, k)",
                                            "k = 1 AND " }
    };

    //
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:hsqldb:mem:"
                + "intervalindex", "SA", "");
        st         = connection.createStatement();
    }

    protected void tearDown() throws Exception {
        st.execute("SHUTDOWN");
    }

    private String query(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(' ');
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString();
    }

    private int createTables(String type, String[] values) throws Exception {

        for (int i = 0; i < tables.length; i++) {
            st.execute("CREATE TABLE t" + i + "(id INT, k INT, c INTERVAL "
                       + type + ")");

            if (i > 0) {
                st.execute("CREATE " + tables[i][0]);
            }
        }

        // the values that the type can store, each one once
        st.execute("CREATE TABLE u(c INTERVAL " + type + " UNIQUE)");

        int count = 0;

        for (int i = 0; i < values.length; i++) {
            String value = "CAST(INTERVAL " + values[i] + " AS INTERVAL "
                           + type + ")";

            try {
                st.execute("INSERT INTO u VALUES (" + value + ")");
                st.execute("INSERT INTO t0 VALUES (" + i + ", 1, " + value
                           + ")");

                count++;
            } catch (SQLException e) {
                assertTrue(e.toString(),
                           e.getSQLState().equals("22015")
                           || e.getSQLState().equals("23505"));
            }
        }

        st.execute("DROP TABLE u");
        st.execute("INSERT INTO t0 VALUES (-1, 1, NULL)");

        for (int i = 1; i < tables.length; i++) {
            st.execute("INSERT INTO t" + i + " SELECT * FROM t0");
        }

        return count;
    }

    private void dropTables() throws SQLException {

        for (int i = 0; i < tables.length; i++) {
            st.execute("DROP TABLE t" + i);
        }
    }

    private int check(String from, String condition) throws SQLException {

        String expected = null;

        for (int i = 0; i < tables.length; i++) {
            String sql = "SELECT t.id FROM " + from + "t" + i + " t"
                         + (from.isEmpty()
                            ? " WHERE "
                            : " ON ") + tables[i][1] + condition
                                      + " ORDER BY 1";
            String result = query(sql);

            if (i == 0) {
                expected = result;
            }

            assertEquals(sql, expected, result);
        }

        return expected.isEmpty()
               ? 0
               : 1;
    }

    private void checkTypes(String[] types, String[] values) throws Exception {

        for (String type : types) {
            int count = createTables(type, values);
            int found = 0;

            assertTrue(type + " " + count, count >= 5);

            for (String value : values) {
                for (String operator : operators) {
                    String x = "INTERVAL " + value;

                    found += check("", "c " + operator + " " + x);

                    check("", x + " " + operator + " c");

                    // the value is not known when the statement is compiled
                    check("(VALUES (" + x + ")) v(x) JOIN ",
                          "t.c " + operator + " v.x");
                    check("(VALUES (" + x + ")) v(x) LEFT JOIN ",
                          "t.c " + operator + " v.x");
                }

                check("", "c IN (INTERVAL " + value + ", INTERVAL "
                      + values[1] + ")");
                check("", "c BETWEEN INTERVAL " + value + " AND INTERVAL "
                      + values[values.length - 3]);
                check("", "c BETWEEN INTERVAL " + values[3] + " AND INTERVAL "
                      + value);
                check("", "c > INTERVAL " + value + " AND c < INTERVAL "
                      + values[values.length - 1]);
            }

            assertTrue(type + " " + found, found > values.length * 2);
            dropTables();
        }
    }

    public void testSeconds() throws Exception {
        checkTypes(secondTypes, secondValues);
    }

    public void testMonths() throws Exception {
        checkTypes(monthTypes, monthValues);
    }

    public void testChanges() throws Exception {

        for (String type : secondTypes) {
            st.execute("CREATE TABLE t(id INT, c INTERVAL " + type
                       + " PRIMARY KEY)");

            String two = "CAST(INTERVAL '2' DAY AS INTERVAL " + type + ")";

            if (type.startsWith("SECOND") || type.startsWith("MINUTE")) {
                two = "CAST(INTERVAL '2' MINUTE AS INTERVAL "
                      + type.replace("SECOND(3,0)", "SECOND(3)").replaceFirst(
                          "^SECOND$",
                          "SECOND(3)") + ")";
            }

            if (type.equals("SECOND")) {
                two = "INTERVAL '2' SECOND";
            }

            st.execute("INSERT INTO t VALUES (1, " + two + ")");
            assertEquals(type, 1, st.executeUpdate("UPDATE t SET id = 2 WHERE"
                         + " c = " + two));
            assertEquals(type, 1, st.executeUpdate("MERGE INTO t USING"
                         + " (VALUES (" + two + ")) v(x) ON t.c = v.x WHEN"
                         + " MATCHED THEN UPDATE SET id = 3 WHEN NOT MATCHED"
                         + " THEN INSERT VALUES (4, v.x)"));
            assertEquals(type, "3 ", query("SELECT id FROM t"));

            // a foreign key
            st.execute("CREATE TABLE f(c INTERVAL " + type
                       + " REFERENCES t(c) ON DELETE CASCADE)");
            st.execute("INSERT INTO f VALUES (" + two + ")");
            assertEquals(type, 1, st.executeUpdate("DELETE FROM t WHERE c = "
                         + two));
            assertEquals(type, "0 ", query("SELECT COUNT(*) FROM f"));
            st.execute("DROP TABLE f");
            st.execute("DROP TABLE t");
        }
    }
}
