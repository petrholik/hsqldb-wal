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
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

/**
 * The values of functions, operators and aggregates have the class that the
 * type of the column says, and can be used as an argument of this type.
 */
public class ValueTypeTest extends TestCase {

    private static final String[] numbers = { "ti", "si", "i", "bi", "d0",
                                              "d2", "n", "r", "e" };
    private static final String[] others = { "v", "ch", "bo", "dt", "ts0",
                                             "ts3", "tz", "tm0", "tm3", "tmz",
                                             "iv", "im", "u", "b", "a" };
    private static final String[] aggregates = {
        "AVG(#)", "MEDIAN(#)", "SUM(#)", "MIN(#)", "MAX(#)", "ANY_VALUE(#)",
        "COUNT(#)", "COUNT(DISTINCT #)", "AVG(DISTINCT #)", "SUM(DISTINCT #)",
        "STDDEV_POP(#)", "VAR_SAMP(#)", "ARRAY_AGG(#)", "GROUP_CONCAT(#)",
        "EVERY(#)", "SOME(#)", "AVG(#) FILTER (WHERE i > 1)"
    };
    private static final String[] functions = {
        "#", "-#", "# + #", "# - #", "# * #", "# / #", "# + 1", "1 - #",
        "2 * #", "# / 2", "# * 1.5", "# / 1E0", "ABS(#)", "MOD(#, 3)",
        "SIGN(#)", "FLOOR(#)", "CEILING(#)", "ROUND(#)", "ROUND(#, 1)",
        "TRUNC(#)", "TRUNCATE(#, 1)", "SQRT(#)", "POWER(#, 2)", "EXP(#)",
        "BITAND(#, 1)", "BITOR(#, 1)", "BITNOT(#)", "GREATEST(#, 2)",
        "LEAST(#, #)", "COALESCE(#, 1)", "COALESCE(#, #)", "NULLIF(#, #)",
        "NULLIF(#, 0)", "IFNULL(#, 0)", "CASE WHEN i > 1 THEN # END",
        "WIDTH_BUCKET(#, 0, 10, 3)", "CAST(# AS TINYINT)",
        "CAST(# AS SMALLINT)", "CAST(# AS INTEGER)", "CAST(# AS BIGINT)",
        "CAST(# AS DECIMAL(5))", "CAST(# AS DECIMAL(9,3))",
        "CAST(# AS DOUBLE)", "CAST(# AS REAL)", "CAST(# AS VARCHAR(30))",
        "CAST(# AS DATE)", "CAST(# AS TIMESTAMP)", "CAST(# AS TIME)",
        "ARRAY[#]", "ARRAY[#, #][1]", "CHAR_LENGTH(#)", "OCTET_LENGTH(#)",
        "BIT_LENGTH(#)", "POSITION('a' IN #)", "ASCII(#)", "UPPER(#)",
        "SUBSTRING(#, 2)", "# || #", "LOCATE('a', #)", "INSTR(#, 'a')",
        "SOUNDEX(#)", "DIFFERENCE(#, 'a')", "HEX(#)", "EXTRACT(YEAR FROM #)",
        "EXTRACT(MONTH FROM #)", "EXTRACT(DAY FROM #)",
        "EXTRACT(HOUR FROM #)", "EXTRACT(MINUTE FROM #)",
        "EXTRACT(SECOND FROM #)", "EXTRACT(QUARTER FROM #)",
        "EXTRACT(DAY_OF_WEEK FROM #)", "EXTRACT(DAY_OF_YEAR FROM #)",
        "EXTRACT(WEEK_OF_YEAR FROM #)", "EXTRACT(SECONDS_MIDNIGHT FROM #)",
        "EXTRACT(TIMEZONE_HOUR FROM #)", "EXTRACT(MONTH_NAME FROM #)",
        "YEAR(#)", "SECOND(#)", "HOUR(#)", "DAYNAME(#)", "LAST_DAY(#)",
        "DATEDIFF('day', #, #)", "DATEADD('day', 1, #)", "ADD_MONTHS(#, 1)",
        "UNIX_TIMESTAMP(#)", "UNIX_MILLIS(#)", "TO_CHAR(#, 'YYYY')",
        "# DAY", "(# - #) DAY", "# + 1 DAY", "# * 2", "CARDINALITY(#)",
        "MAX_CARDINALITY(#)", "JSON_ARRAY(#)", "UUID(#)", "# IS NULL",
        "# = #", "NOT #", "# AND #", "(SELECT MAX(#) FROM t x)",
        "(SELECT AVG(x.#) FROM t x)", "ROW_NUMBER() OVER ()", "ROWNUM()"
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:valuetype", "SA", "");
        s = c.createStatement();

        s.execute("CREATE TABLE t(ti TINYINT, si SMALLINT, i INT, bi BIGINT, d0"
                  + " DECIMAL(5), d2 DECIMAL(5,2), n NUMERIC(5,1), r REAL, e"
                  + " DOUBLE, v VARCHAR(5), ch CHAR(5), bo BOOLEAN, dt DATE,"
                  + " ts0 TIMESTAMP(0), ts3 TIMESTAMP(3), tz TIMESTAMP(3) WITH"
                  + " TIME ZONE, tm0 TIME(0), tm3 TIME(3), tmz TIME(0) WITH"
                  + " TIME ZONE, iv INTERVAL DAY TO SECOND, im INTERVAL MONTH,"
                  + " u UUID, b VARBINARY(5), a INT ARRAY)");

        String row = ", 'abc', 'ab', TRUE, '2020-01-31', '2020-02-29 10:20:30',"
                     + " '2020-02-29 10:20:30.123', '2020-02-29"
                     + " 10:20:30.123+2:00', '10:20:30', '10:20:30.123',"
                     + " '10:20:30+2:00', INTERVAL '1 02:03:04.5' DAY TO"
                     + " SECOND, INTERVAL '14' MONTH, CAST(X'010203040506070809"
                     + "0A0B0C0D0E0F10' AS UUID), X'0102', ARRAY[1, 2])";

        for (int i = 1; i <= 4; i++) {
            s.execute("INSERT INTO t VALUES (" + i + ',' + i + ',' + i + ',' + i
                      + ',' + i + ',' + i + ".25," + i + ".5," + i + ',' + i
                      + row);
        }
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    /** returns false if the expression is not allowed */
    private boolean check(String expression) throws Exception {

        String sql = "SELECT " + expression + " FROM t";

        try (ResultSet rs = s.executeQuery(sql)) {
            ResultSetMetaData md   = rs.getMetaData();
            String            name = md.getColumnClassName(1);
            Class<?>          type = name.equals("[B") || name.equals("byte[]")
                                     ? byte[].class
                                     : Class.forName(name);

            while (rs.next()) {
                Object o = rs.getObject(1);

                if (o != null && !type.isInstance(o)) {
                    fail(sql + ' ' + md.getColumnTypeName(1) + ' ' + type
                         + " is " + o.getClass());
                }

                if (o != null) {
                    rs.getObject(1, type);
                }
            }

            return true;
        } catch (SQLException e) {
            String state = e.getSQLState();

            assertTrue(sql + ' ' + e,
                       state.startsWith("42") || state.startsWith("22")
                       || state.equals("0A000"));

            return false;
        }
    }

    public void testClassOfValues() throws Exception {

        int count = 0;

        for (String[] columns : new String[][] { numbers, others }) {
            for (String column : columns) {
                for (String[] list : new String[][] { functions, aggregates }) {
                    for (String function : list) {
                        String expression = function.replace("#", column);

                        if (check(expression)) {
                            count++;
                        } else if (columns == numbers && list == aggregates) {
                            assertTrue(expression,
                                       function.startsWith("EVERY")
                                       || function.startsWith("SOME"));
                        }
                    }
                }
            }
        }

        assertTrue(String.valueOf(count), count > 1100);
    }

    /** a value of an aggregate as the argument of other functions */
    public void testAverageAsArgument() throws SQLException {

        s.execute("DELETE FROM t WHERE i = 4");
        s.execute("CREATE FUNCTION jabs(x INT) RETURNS INT LANGUAGE JAVA NO SQL"
                  + " EXTERNAL NAME 'CLASSPATH:java.lang.Math.abs'");

        String[][] rows = {
            { "SUBSTRING('abcdef' FROM #)", "bcdef" },
            { "SUBSTRING('abcdef' FROM 1 FOR #)", "ab" },
            { "LEFT('abcdef', #)", "ab" }, { "RIGHT('abcdef', #)", "ef" },
            { "REPEAT('ab', #)", "abab" }, { "LPAD('a', #)", " a" },
            { "SPACE(#) || '|'", "  |" }, { "ROUND(2.4567, #)", "2.4600" },
            { "TRUNCATE(2.4567, #)", "2.4500" },
            { "ARRAY['a', 'b', 'c'][#]", "b" },
            { "DATEADD('day', #, DATE '2020-01-01')", "2020-01-03" },
            { "DATE '2020-01-01' + # DAY", "2020-01-03" },
            { "ADD_MONTHS(DATE '2020-01-01', #)", "2020-03-01 00:00:00" },
            { "INSERT('abcdef', #, 1, 'x')", "axcdef" },
            { "POSITION('a' IN 'abca' ) + #", "3" },
            { "LOCATE('a', 'abca', #)", "4" }, { "jabs(#)", "2" },
            { "JSON_ARRAY(#)", "[2]" },
            { "CAST(# AS VARCHAR(2)) || 'x'", "2x" },
            { "# = 2", "TRUE" }, { "# IN (1, 2)", "TRUE" },
            { "ARRAY[#] = ARRAY[2]", "TRUE" }
        };

        for (String type : new String[] { "ti", "si", "i" }) {
            for (String function : new String[] { "AVG", "MEDIAN" }) {
                for (String[] row : rows) {
                    for (String where : new String[] { "", " WHERE i <> 2",
                                                       " GROUP BY v" }) {
                        String sql = "SELECT "
                                     + row[0].replace("#", function + '(' + type
                                                           + ')') + " FROM t"
                                     + where;

                        try (ResultSet rs = s.executeQuery(sql)) {
                            rs.next();
                            assertEquals(sql, row[1], rs.getString(1));
                        } catch (SQLException e) {
                            fail(sql + ' ' + e);
                        }
                    }
                }
            }
        }
    }

    /** negative and large values, and the scale of the average */
    public void testAverage() throws SQLException {

        s.execute("DELETE FROM t");
        assertEquals(null, average("i"));
        s.execute("INSERT INTO t(ti, si, i, bi) VALUES (-128, -32768,"
                  + " -2147483648, -9223372036854775807)");
        assertEquals(Integer.valueOf(-128), average("ti"));
        assertEquals(Integer.valueOf(-32768), average("si"));
        assertEquals(Integer.valueOf(Integer.MIN_VALUE), average("i"));
        assertEquals(Long.valueOf(-Long.MAX_VALUE), average("bi"));
        s.execute("INSERT INTO t(ti, si, i, bi) VALUES (-127, -32767,"
                  + " -2147483647, -9223372036854775806)");
        assertEquals(Integer.valueOf(-127), average("ti"));
        assertEquals(Integer.valueOf(-32767), average("si"));
        assertEquals(Integer.valueOf(-2147483647), average("i"));
        assertEquals(Long.valueOf(-9223372036854775806L), average("bi"));
        s.execute("UPDATE t SET i = 2147483647");
        assertEquals(Integer.valueOf(Integer.MAX_VALUE), average("i"));
        s.execute("SET DATABASE SQL AVG SCALE 2");
        s.execute("UPDATE t SET i = 2147483646 WHERE ti = -127");
        assertEquals(new BigDecimal("2147483646.50"), average("i"));
        s.execute("SET DATABASE SQL AVG SCALE 0");
        assertEquals(Integer.valueOf(2147483646), average("i"));
    }

    private Object average(String column) throws SQLException {

        Object average;

        try (ResultSet rs = s.executeQuery("SELECT AVG(" + column + "), MEDIAN("
                                           + column + ") FROM t")) {
            rs.next();

            average = rs.getObject(1);

            assertEquals(average, rs.getObject(2));
        }

        return average;
    }

    public void testSeconds() throws SQLException {

        String[][] rows = {
            { "TIME '10:20:30'", "30", "Long" },
            { "TIME '10:20:30.5'", "30.5", "BigDecimal" },
            { "TIMESTAMP '2020-01-01 10:20:59'", "59", "Long" },
            { "TIMESTAMP '1950-01-01 10:20:59'", "59", "Long" },
            { "TIMESTAMP '2020-01-01 10:20:59.123456789'", "59.123456789",
              "BigDecimal" },
            { "TIMESTAMP '2020-01-01 10:20:07+2:00'", "7", "Long" },
            { "INTERVAL '90' SECOND(2,0)", "90", "Long" },
            { "INTERVAL '-1:30' MINUTE TO SECOND(0)", "-30", "Long" },
            { "INTERVAL '1:30.25' MINUTE TO SECOND(2)", "30.25", "BigDecimal" },
            { "CAST(NULL AS TIME)", null, null }
        };

        for (String[] row : rows) {
            for (String function : new String[] { "SECOND(",
                                                  "EXTRACT(SECOND FROM " }) {
                String sql = "VALUES " + function + row[0] + ')';

                try (ResultSet rs = s.executeQuery(sql)) {
                    rs.next();
                    assertEquals(sql, row[1], rs.getString(1));

                    if (row[1] != null) {
                        assertEquals(sql, row[2],
                                     rs.getObject(1).getClass()
                                       .getSimpleName());
                    }
                }
            }
        }
    }
}
