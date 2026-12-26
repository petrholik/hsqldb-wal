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
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * The expressions of generated columns and CHECK constraints are written into
 * the .script file. When the database is opened again, they must have the same
 * values.
 */
@ForSubject(Expression.class)
public class StoredExpressionTest extends TestCase {

    private static final String columns =
        "id INT, x INT, s VARCHAR(20), d TIMESTAMP, dt DATE, b BOOLEAN,"
        + " n DECIMAL(10,3), r INT ARRAY, bn VARBINARY(10),"
        + " z TIMESTAMP WITH TIME ZONE, tm TIME, db DOUBLE, u UUID,"
        + " iv INTERVAL DAY TO SECOND, bt BIT VARYING(8), c VARCHAR(5),"
        + " \"q\"\"t\" INT";
    private static final String names =
        "id, x, s, d, dt, b, n, r, bn, z, tm, db, u, iv, bt, c, \"q\"\"t\"";
    private static final String[] rows = {
        "1, 4, 'aBcabd  ', TIMESTAMP '2024-03-15 13:45:56',"
        + " DATE '2024-03-15', TRUE, 12.345, ARRAY[1,2,3], X'0102',"
        + " TIMESTAMP '2024-03-15 13:45:56+2:00', TIME '10:11:12', 1.5E0,"
        + " X'00000000000000000000000000000001',"
        + " INTERVAL '1 02:03:04' DAY TO SECOND, B'101', 'ab', 7",
        "2, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL,"
        + " NULL, NULL, NULL, NULL, NULL",
        "3, -5, 'x''y%z', TIMESTAMP '1999-12-31 23:59:59.5',"
        + " DATE '1999-12-31', FALSE, -0.5, ARRAY[3], X'ff',"
        + " TIMESTAMP '1999-12-31 23:59:59-3:00', TIME '23:59:59', -1E10,"
        + " X'ffffffffffffffffffffffffffffffff',"
        + " INTERVAL '0 00:00:01' DAY TO SECOND, B'0', 'zz', 0"
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("storedexpression").toFile();
        open();
    }

    protected void tearDown() throws Exception {

        try {
            st.execute("SHUTDOWN IMMEDIATELY");
        } catch (SQLException e) {}

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
    }

    private void open() throws SQLException {
        connection = DriverManager.getConnection("jdbc:hsqldb:file:"
                + new File(dir, "db").getPath(), "SA", "");
        st         = connection.createStatement();
    }

    private String values(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append(" | ");
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString();
    }

    /** the definitions of the tables */
    private List<String> script() throws SQLException {

        List<String> list = new ArrayList<>();

        try (ResultSet rs = st.executeQuery("SCRIPT")) {
            while (rs.next()) {
                if (rs.getString(1).contains(" TABLE PUBLIC.")) {
                    list.add(rs.getString(1));
                }
            }
        }

        return list;
    }

    private String type(String expression) throws SQLException {

        try (ResultSet rs = st.executeQuery("SELECT " + expression
                                            + " FROM t WHERE 1 = 2")) {
            ResultSetMetaData md    = rs.getMetaData();
            String            type  = md.getColumnTypeName(1);
            int               scale = md.getScale(1);

            if (type.startsWith("CHAR") || type.startsWith("VARCHAR")) {
                return "VARCHAR(600)";
            } else if (type.startsWith("DECIMAL")
                       || type.startsWith("NUMERIC")) {
                return "DECIMAL(" + Math.min(md.getPrecision(1), 60) + ","
                       + scale + ")";
            } else if (type.startsWith("VARBINARY")) {
                return "VARBINARY(100)";
            } else if (type.startsWith("TIME")) {
                return type.contains("(") || !type.contains(" ")
                       ? type.replaceFirst("(TIMESTAMP|TIME)(\\(\\d+\\))?",
                                           "$1(" + scale + ")")
                       : type.replaceFirst(" ", "(" + scale + ") ");
            }

            return type;
        }
    }

    /**
     * Each expression has its own table with a generated column and a CHECK
     * constraint that refuses only the values of the row with the id 4.
     */
    private void check(String... expressions) throws SQLException {

        List<String> expected = new ArrayList<>();
        String[]     types    = new String[expressions.length];

        st.execute("CREATE TABLE t(" + columns + ")");

        for (String row : rows) {
            st.execute("INSERT INTO t VALUES (" + row + ")");
        }

        for (int i = 0; i < expressions.length; i++) {
            int    index = expressions[i].indexOf(" # ");
            String e     = index < 0
                           ? expressions[i]
                           : expressions[i].substring(0, index);

            try {
                types[i] = index < 0
                           ? type(e)
                           : expressions[i].substring(index + 3);

                expected.add(values("SELECT CAST(" + e + " AS " + types[i]
                                    + ") FROM t ORDER BY id"));
                st.execute("CREATE TABLE g" + i + "(" + columns + ", v "
                           + types[i] + " GENERATED ALWAYS AS (" + e
                           + "), CHECK (id < 4 OR " + e + " IS NULL))");

                for (String row : rows) {
                    st.execute("INSERT INTO g" + i + "(" + names
                               + ") VALUES (" + row + ")");
                }

                assertEquals(e, expected.get(i),
                             values("SELECT v FROM g" + i + " ORDER BY id"));
            } catch (SQLException x) {
                throw new SQLException(e + " " + types[i] + " "
                                       + x.getMessage(), x.getSQLState(), x);
            }
        }

        List<String> script = script();

        for (String shutdown : new String[]{ "SHUTDOWN", "SHUTDOWN SCRIPT",
                                             "SHUTDOWN COMPACT" }) {
            st.execute(shutdown);
            open();
            assertEquals(shutdown, String.join("\n", script),
                         String.join("\n", script()));

            for (int i = 0; i < expressions.length; i++) {
                String e     = expressions[i];
                String query = "SELECT v FROM g" + i + " ORDER BY id";

                assertEquals(e, expected.get(i), values(query));

                // calculated again
                st.execute("UPDATE g" + i + " SET id = id");
                assertEquals(e, expected.get(i), values(query));

                // the constraint
                boolean refused = false;

                try {
                    st.execute("INSERT INTO g" + i + "(" + names
                               + ") VALUES (4" + rows[0].substring(1) + ")");
                    st.execute("DELETE FROM g" + i + " WHERE id = 4");
                } catch (SQLException x) {
                    refused = true;

                    assertEquals(e, "23513", x.getSQLState());
                }

                assertEquals(e, !expected.get(i).startsWith("null |"),
                             refused);
            }
        }
    }

    /** two minus signs start a comment */
    public void testMinus() throws Exception {
        check(
            "x - (-5)",
            "x - -5",
            "- (-5) - x",
            "-(-x)",
            "-(x - -3)",
            "x - (-n)",
            "5 - -x",
            "x - CAST(-3 AS DECIMAL(5,2))",
            "db - (-1.5E0)",
            "x - (-3 - -2)",
            "x + -5",
            "x * -5",
            "d - INTERVAL '-1' DAY",
            "d - (-iv)",
            "d - -INTERVAL '1' DAY",
            "CASE WHEN x > -5 THEN -5 ELSE - (-5) END");
    }

    /** the interval type of the difference is a part of the expression */
    public void testDatetimeDifference() throws Exception {
        check(
            "(d - TIMESTAMP '2020-01-01 00:00:00') DAY(5) #"
            + " INTERVAL DAY(5)",
            "(d - TIMESTAMP '2020-01-01 00:00:00') YEAR #"
            + " INTERVAL YEAR",
            "(d - TIMESTAMP '2020-01-01 00:00:00') YEAR TO"
            + " MONTH # INTERVAL YEAR TO MONTH",
            "(d - TIMESTAMP '2020-01-01 00:00:00') MONTH(4) #"
            + " INTERVAL MONTH(4)",
            "(d - TIMESTAMP '2020-01-01 00:00:00') DAY(5) TO"
            + " SECOND(3) # INTERVAL DAY(5) TO SECOND(3)",
            "(d - TIMESTAMP '2020-01-01 00:00:00') DAY(5) TO"
            + " SECOND # INTERVAL DAY(5) TO SECOND",
            "(d - TIMESTAMP '2020-01-01 00:00:00') DAY(5) TO"
            + " SECOND(9) # INTERVAL DAY(5) TO SECOND(9)",
            "(d - TIMESTAMP '2020-01-01 00:00:00')"
            + " SECOND(10,4) # INTERVAL SECOND(10,4)",
            "(d - TIMESTAMP '2020-01-01 00:00:00') HOUR(6) TO"
            + " MINUTE # INTERVAL HOUR(6) TO MINUTE",
            "(d - TIMESTAMP '2020-01-01 00:00:00') MINUTE(8)"
            + " TO SECOND(0) # INTERVAL MINUTE(8) TO SECOND(0)",
            "-((d - TIMESTAMP '2020-01-01 00:00:00') DAY(5)"
            + " TO SECOND(3)) # INTERVAL DAY(5) TO SECOND(3)",
            "(dt - DATE '2020-01-01') DAY(6) # INTERVAL"
            + " DAY(6)",
            "(tm - TIME '01:00:00') MINUTE(5) # INTERVAL"
            + " MINUTE(5)",
            "(z - TIMESTAMP '2020-01-01 00:00:00+1:00')"
            + " DAY(6) # INTERVAL DAY(6)",
            "CAST((d - TIMESTAMP '2020-01-01 00:00:00')"
            + " DAY(5) AS INT)",
            "d + (d - TIMESTAMP '2024-01-01 00:00:00') DAY(5)",
            "TIMESTAMP '2025-01-01 00:00:00' - (d - TIMESTAMP"
            + " '2024-01-01 00:00:00') DAY(5)",
            "CASE WHEN (d - TIMESTAMP '2020-01-01 00:00:00')"
            + " DAY(5) > INTERVAL '100' DAY(5) THEN 1 ELSE 0"
            + " END",
            "EXTRACT(DAY FROM (d - TIMESTAMP '2020-01-01"
            + " 00:00:00') DAY(5) TO SECOND)");
    }

    /** functions with their own syntax */
    public void testFunctions() throws Exception {
        check(
            "OVERLAY(s PLACING 'zz' FROM 1 FOR 2)",
            "OVERLAY(s PLACING 'zz' FROM 2)",
            "OVERLAY(s PLACING c FROM ABS(x) FOR id)",
            "OVERLAY(s PLACING 'zz' FROM 1 FOR 2 USING"
            + " CHARACTERS)",
            "OVERLAY(bn PLACING X'0a' FROM 1 FOR 1)",
            "INSERT(s, 2, 3, c)",
            "INSERT(s, id, 0, 'q')",
            "CONCAT_WS(',', s, 'a', c, 'b''c')",
            "CONCAT_WS('''', s, c)",
            "CONCAT_WS(s, 'a', c)",
            "CONCAT_WS(',', CONCAT_WS(';', s, c), 'a')",
            "CAST(COALESCE(d, TIMESTAMP '2020-02-01 00:00:00') AS"
            + " VARCHAR(30) FORMAT 'YYYY\"it''s\"MM')",
            "CAST('2020-02-01' AS DATE FORMAT 'YYYY-MM-DD')",
            "TIMESTAMP_WITH_ZONE(1000000)",
            "TIMESTAMP_WITH_ZONE(x + 1000)",
            "DATE_ADD(d, INTERVAL '1' DAY)",
            "DATE_SUB(d, INTERVAL '-1' DAY)",
            "DATE_SUB(DATE_ADD(d, INTERVAL '1' MONTH),"
            + " INTERVAL '1' DAY)",
            "CASE WHEN DATE_ADD(d, INTERVAL '1' DAY) > d THEN"
            + " 1 ELSE 0 END");
    }

    /** each function can be written and read again */
    public void testAllFunctions() throws Exception {
        check(
            "ACOS(CAST(x AS DOUBLE) / 10)",
            "ASIN(CAST(x AS DOUBLE) / 10)",
            "ATAN(x)",
            "ATAN2(x, 2)",
            "COS(x)",
            "COSH(x)",
            "COT(x)",
            "SIN(x)",
            "SINH(x)",
            "TAN(x)",
            "TANH(x)",
            "DEGREES(x)",
            "RADIANS(x)",
            "EXP(x)",
            "LN(ABS(x))",
            "LOG(ABS(x))",
            "LOG10(ABS(x))",
            "POWER(x, 2)",
            "SQRT(ABS(x))",
            "SIGN(x)",
            "ABS(x)",
            "MOD(x, 3)",
            "FLOOR(n)",
            "CEIL(n)",
            "CEILING(n)",
            "ROUND(n)",
            "ROUND(n, 1)",
            "ROUND(d, 'YYYY')",
            "ROUNDMAGIC(db)",
            "TRUNC(n)",
            "TRUNC(n, 1)",
            "TRUNC(d)",
            "TRUNC(d, 'MM')",
            "TRUNCATE(n, 1)",
            "WIDTH_BUCKET(x, 1, 10, 3)",
            "NANVL(db, 1)",
            "BITAND(x, 6)",
            "BITANDNOT(x, 6)",
            "BITNOT(x)",
            "BITOR(x, 6)",
            "BITXOR(x, 6)",
            "BITAND(bt, B'11') # BIT VARYING(8)",
            "ASCII(s)",
            "ASCIISTR(s)",
            "CHAR(x + 70)",
            "CHR(x + 70)",
            "BIT_LENGTH(s)",
            "OCTET_LENGTH(s)",
            "CHAR_LENGTH(s)",
            "CHARACTER_LENGTH(s)",
            "LENGTH(s)",
            "CONCAT(s, c)",
            "CONCAT(s, c, 'x')",
            "CONCAT_WS(',', s, c)",
            "DIFFERENCE(s, c)",
            "SOUNDEX(s)",
            "FROM_BASE64(TO_BASE64(bn))",
            "TO_BASE64(bn)",
            "HEX(bn)",
            "HEX(x)",
            "HEXTORAW(RAWTOHEX(bn))",
            "RAWTOHEX(bn)",
            "UNHEX(HEX(bn))",
            "UNISTR(ASCIISTR(s))",
            "INSERT(s, 2, 1, c)",
            "INSTR(s, 'b')",
            "INSTR(s, 'b', 4)",
            "LCASE(s)",
            "UCASE(s)",
            "LOWER(s)",
            "UPPER(s)",
            "LEFT(s, 2)",
            "RIGHT(s, 2)",
            "LOCATE('b', s)",
            "LOCATE('b', s, 4)",
            "POSITION('b' IN s)",
            "POSITION('b' IN s USING OCTETS)",
            "CHAR_LENGTH(s USING OCTETS)",
            "SUBSTRING(s FROM 3 FOR 4 USING OCTETS)",
            "SUBSTRING(s FROM 3 USING OCTETS)",
            "LPAD(s, 9)",
            "LPAD(s, 9, 'xy')",
            "RPAD(s, 9)",
            "RPAD(s, 9, 'xy')",
            "LTRIM(s)",
            "LTRIM(s, 'a')",
            "RTRIM(s)",
            "RTRIM(s, 'z')",
            "TRIM(s)",
            "TRIM(LEADING 'a' FROM s)",
            "TRIM(TRAILING FROM s)",
            "TRIM(X'01' FROM bn)",
            "LTRIM(bn)",
            "LTRIM(bn, X'01')",
            "RTRIM(bn, X'02')",
            "RTRIM(bt) # BIT VARYING(8)",
            "LOCATE(X'02', bn)",
            "LOCATE(X'02', bn, 2)",
            "INSTR(bn, X'02', 2)",
            "INSERT(bn, 1, 1, X'05')",
            "REGEXP_COUNT(s, 'a')",
            "REGEXP_INSTR(s, 'b.')",
            "REGEXP_LIKE(s, 'a.*')",
            "REGEXP_MATCHES(s, 'a.*')",
            "REGEXP_REPLACE(s, 'b')",
            "REGEXP_REPLACE(s, 'b', 'x')",
            "REGEXP_SUBSTR(s, 'b.')",
            "REGEXP_SUBSTRING(s, 'b.')",
            "REPEAT(s, 2)",
            "REPLACE(s, 'b')",
            "REPLACE(s, 'b', 'x')",
            "REVERSE(s)",
            "SPACE(ABS(x))",
            "SUBSTR(s, 2)",
            "SUBSTR(s, 2, 2)",
            "SUBSTRING(s, 2, 2)",
            "SUBSTRING(s FROM 2)",
            "SUBSTRING(s FROM 2 FOR 2)",
            "SUBSTRING(bn FROM 1 FOR 1)",
            "TRANSLATE(s, 'ab', 'xy')",
            "OVERLAY(s PLACING c FROM 2)",
            "ADD_MONTHS(d, 2)",
            "DATEADD('day', 2, d)",
            "DATEADD('mm', x, d)",
            "DATEDIFF('day', d, TIMESTAMP '2024-01-01 00:00:00')",
            "DATEDIFF(d, TIMESTAMP '2024-01-01 00:00:00')",
            "DATE_ADD(d, INTERVAL '1' DAY)",
            "DATE_SUB(d, INTERVAL '1' DAY)",
            "TIMESTAMPADD(SQL_TSI_DAY, 2, d)",
            "TIMESTAMPDIFF(SQL_TSI_DAY, d, TIMESTAMP '2024-01-01 00:00:00')",
            "DAYNAME(d)",
            "MONTHNAME(d)",
            "DAYOFMONTH(d)",
            "DAYOFWEEK(d)",
            "DAYOFYEAR(d)",
            "DAYS(d)",
            "HOUR(d)",
            "MINUTE(d)",
            "MONTH(d)",
            "QUARTER(d)",
            "SECOND(d)",
            "SECONDS_SINCE_MIDNIGHT(d)",
            "WEEK(d)",
            "YEAR(d)",
            "EXTRACT(YEAR FROM d)",
            "EXTRACT(TIMEZONE_HOUR FROM z)",
            "EXTRACT(HOUR FROM iv)",
            "LAST_DAY(d)",
            "MONTHS_BETWEEN(d, TIMESTAMP '2024-01-01 00:00:00')",
            "NEXT_DAY(d, 'Monday')",
            "FROM_TZ(d, '+2:00')",
            "NUMTODSINTERVAL(x, 'HOUR')",
            "NUMTOYMINTERVAL(x, 'MONTH')",
            "SYS_EXTRACT_UTC(z)",
            "TO_CHAR(d, 'YYYY-MM')",
            "TO_CHAR(n, '999.99')",
            "TO_DATE(TO_CHAR(d, 'YYYY-MM-DD'), 'YYYY-MM-DD')",
            "TO_TIMESTAMP(TO_CHAR(d, 'YYYY-MM-DD'), 'YYYY-MM-DD')",
            "TO_NUMBER(CAST(n AS VARCHAR(20)))",
            "TO_DSINTERVAL('1 02:03:04')",
            "TO_YMINTERVAL('1-2')",
            "CARDINALITY(r)",
            "MAX_CARDINALITY(r)",
            "POSITION_ARRAY(3 IN r)",
            "POSITION_ARRAY(3 IN r FROM 2)",
            "SORT_ARRAY(r)",
            "SORT_ARRAY(r DESC NULLS LAST)",
            "SEQUENCE_ARRAY(1, 3, 1)",
            "TRIM_ARRAY(r, 1)",
            "REGEXP_SUBSTRING_ARRAY(s, 'b.') # VARCHAR(20) ARRAY",
            "COALESCE(s, c, 'x')",
            "NULLIF(s, c)",
            "IFNULL(s, c)",
            "ISNULL(s, c)",
            "NVL(s, c)",
            "NVL2(s, c, 'x')",
            "DECODE(x, 4, 'a', 'b')",
            "CASEWHEN(x > 0, s, c)",
            "GREATEST(x, 2, 3)",
            "LEAST(x, 2, 3)",
            "CONVERT(x, VARCHAR(5))",
            "CAST(x AS VARCHAR(5))");
    }

    /** a table with this predicate could not be written */
    public void testOverlaps() throws Exception {
        check(
            "CASE WHEN (d, INTERVAL '1' DAY) OVERLAPS"
            + " (TIMESTAMP '2024-03-15 00:00:00', INTERVAL '20'"
            + " HOUR) THEN 1 ELSE 0 END",
            "CASE WHEN (d, TIMESTAMP '2030-01-01 00:00:00')"
            + " OVERLAPS (TIMESTAMP '2024-03-15 00:00:00',"
            + " TIMESTAMP '2025-01-01 00:00:00') THEN 1 ELSE 0"
            + " END",
            "CASE WHEN NOT ((d, INTERVAL '1' DAY) OVERLAPS"
            + " (d, INTERVAL '1' HOUR)) THEN 1 ELSE 0 END",
            "CASE WHEN (dt, INTERVAL '10' DAY) OVERLAPS (DATE"
            + " '2024-03-20', DATE '2024-03-25') THEN 1 ELSE 0"
            + " END",
            "CASE WHEN (tm, INTERVAL '1' HOUR) OVERLAPS (TIME"
            + " '11:00:00', TIME '12:00:00') AND x > 1 THEN 1"
            + " ELSE 0 END");
    }

    /** a typed NULL is not the literal */
    public void testNull() throws Exception {
        check(
            "CASE WHEN x <> CAST(NULL AS INT) THEN 1 ELSE 0"
            + " END",
            "CASE WHEN NOT x <> CAST(NULL AS INT) THEN 1 ELSE"
            + " 0 END",
            "CASE WHEN x = CAST(NULL AS INT) THEN 1 ELSE 0"
            + " END",
            "CASE WHEN x IS DISTINCT FROM CAST(NULL AS INT)"
            + " THEN 1 ELSE 0 END",
            "CASE WHEN b OR CAST(NULL AS BOOLEAN) THEN 1 ELSE"
            + " 0 END",
            "CASE WHEN NOT (b AND CAST(NULL AS BOOLEAN)) THEN"
            + " 1 ELSE 0 END",
            "CASE WHEN x IN (1, CAST(NULL AS INT), 4) THEN 1"
            + " ELSE 0 END",
            "CASE WHEN (x, s) = (CAST(NULL AS INT), 'a') THEN"
            + " 1 ELSE 0 END",
            "CASE WHEN x BETWEEN CAST(NULL AS INT) AND 4 THEN"
            + " 1 ELSE 0 END",
            "CAST(NULL AS INT) + x",
            "COALESCE(CAST(NULL AS INT), x)",
            "CASE WHEN x > 0 THEN NULL ELSE x END",
            "CASE WHEN x > 0 THEN CAST(NULL AS TIMESTAMP)"
            + " ELSE d END",
            "CASE WHEN x > 0 THEN NULL ELSE X'01' END",
            "CASE WHEN x > 0 THEN NULL ELSE INTERVAL '1' DAY"
            + " END # INTERVAL DAY",
            "CASE WHEN x > 0 THEN NULL ELSE TIME"
            + " '10:00:00+1:00' END",
            "s || CAST(NULL AS VARCHAR(3))",
            "CAST(NULL AS UUID) # UUID",
            "EXTRACT(DAY FROM CAST(NULL AS DATE))",
            "CARDINALITY(CAST(NULL AS INT ARRAY))",
            "UPPER(CAST(NULL AS VARCHAR(5)))",
            "SUBSTRING(s FROM CAST(NULL AS INT))",
            "GREATEST(x, CAST(NULL AS INT))",
            "JSON_ARRAY(CAST(NULL AS INT))");
    }

    /** UUID and VARCHAR constants */
    public void testTypedConstants() throws Exception {
        check(
            "CAST('00000000-0000-0000-0000-000000000001' AS"
            + " UUID) # UUID",
            "COALESCE(u,"
            + " CAST('00000000-0000-0000-0000-000000000001' AS"
            + " UUID)) # UUID",
            "CASE WHEN x > 0 THEN u ELSE"
            + " CAST('00000000-0000-0000-0000-000000000001' AS"
            + " UUID) END # UUID",
            "CASE WHEN x > 0 THEN"
            + " CAST('00000000-0000-0000-0000-000000000002' AS"
            + " UUID) ELSE"
            + " CAST('00000000-0000-0000-0000-000000000001' AS"
            + " UUID) END # UUID",
            "CASE WHEN u ="
            + " CAST('00000000-0000-0000-0000-000000000001' AS"
            + " UUID) THEN 1 ELSE 0 END",
            "CASE WHEN u IN"
            + " (CAST('00000000-0000-0000-0000-000000000001' AS"
            + " UUID), u) THEN 1 ELSE 0 END",
            "CASE WHEN (u, x) ="
            + " (CAST('00000000-0000-0000-0000-000000000001' AS"
            + " UUID), 4) THEN 1 ELSE 0 END",
            "NULLIF(u,"
            + " CAST('00000000-0000-0000-0000-000000000001' AS"
            + " UUID)) # UUID",
            "CAST(COALESCE(u,"
            + " CAST('00000000-0000-0000-0000-000000000001' AS"
            + " UUID)) AS VARCHAR(40))",
            "OCTET_LENGTH(CAST('00000000-0000-0000-0000-00000"
            + "0000001' AS UUID))",
            "CASE WHEN x > 0 THEN CAST('a' AS VARCHAR(5))"
            + " ELSE CAST('abc' AS VARCHAR(5)) END || '|'",
            "CASE WHEN x > 0 THEN 'a' ELSE 'abc' END || '|'",
            "CASE WHEN x > 0 THEN CAST('a' AS CHAR(5)) ELSE s"
            + " END || '|'",
            "(CASE x WHEN 4 THEN CAST('a' AS VARCHAR(5)) WHEN"
            + " -5 THEN CAST('abc' AS VARCHAR(5)) ELSE"
            + " CAST('zzzzz' AS VARCHAR(5)) END) || '|'",
            "CASE WHEN x > 0 THEN CAST('' AS VARCHAR(3)) ELSE"
            + " 'abc' END || '|'",
            "ARRAY[CAST('a' AS VARCHAR(5)), CAST('abc' AS"
            + " VARCHAR(5))][1] || '|'",
            "CAST(1 AS DECIMAL(20,5)) / 3",
            "CAST(1 AS DOUBLE) / 3",
            "CAST('a' AS CHAR(5)) || '|'");
    }

    /** the condition was stored as IS NOT NULL */
    public void testCompareWithNull() throws Exception {

        st.execute("CREATE TABLE a(x INT, CHECK (x <> NULL))");
        st.execute("CREATE TABLE b(x INT, CHECK (x <> CAST(NULL AS INT)))");
        st.execute("CREATE TABLE c(x INT, CHECK (x IS NOT NULL))");

        for (int i = 0; i < 3; i++) {
            st.execute("INSERT INTO a VALUES (1), (NULL)");
            st.execute("INSERT INTO b VALUES (1), (NULL)");
            st.execute("INSERT INTO c VALUES (1)");
            assertFails("23502", "INSERT INTO c VALUES (NULL)");
            st.execute("SHUTDOWN");
            open();
        }
    }

    /** a query was accepted in this form, then each INSERT failed */
    public void testTableRefused() throws Exception {

        for (String e : new String[]{
            "x IN (UNNEST(ARRAY[1, 2]))", "x NOT IN (UNNEST(ARRAY[1, x]))"
        }) {
            assertFails("42512", "CREATE TABLE a(x INT, CHECK (" + e + "))");
            assertFails("42512", "CREATE TABLE a(x INT, v INT GENERATED ALWAYS"
                        + " AS (CASE WHEN " + e + " THEN 1 END))");
        }

        check("CASE WHEN x IN (1, 2, 4) THEN 1 ELSE 0 END",
              "CASE WHEN (x, id) IN ((4, 1), (-5, 2)) THEN 1 ELSE 0 END",
              "CASE WHEN x IN (id, 4) THEN 1 ELSE 0 END");
    }

    public void testJson() throws Exception {
        check(
            "JSON_ARRAY()", "JSON_ARRAY(ABSENT ON NULL)", "JSON_ARRAY(NULL)",
            "JSON_ARRAY(NULL, x)", "JSON_ARRAY(x)",
            "JSON_ARRAY(x, s, d, dt, b, n, bn, z, tm, db, u, iv, bt, c)",
            "JSON_ARRAY(\"q\"\"t\")", "JSON_ARRAY(x, NULL ABSENT ON NULL)",
            "JSON_ARRAY(x + 1, s || 'a', 'x''y\"z')",
            "JSON_ARRAY(x RETURNING VARCHAR(50))",
            "JSON_ARRAY('[1,2]' FORMAT JSON, '[1,2]')",
            "JSON_ARRAY(JSON_ARRAY(x), JSON_OBJECT('a': x ABSENT ON NULL))",
            "JSON_ARRAY(CAST(JSON_ARRAY(x) AS VARCHAR(50)))", "JSON_ARRAY(r)",
            "JSON_ARRAY(ARRAY[x, 1], ARRAY[JSON_ARRAY(x)])",
            "JSON_ARRAY(CASE WHEN x = 4 THEN JSON_ARRAY(1) ELSE s END)",
            "JSON_ARRAY(TRUE, 1.50, 1E3, DATE '2020-01-01')", "JSON_OBJECT()",
            "JSON_OBJECT(ABSENT ON NULL)", "JSON_OBJECT('a': x)",
            "JSON_OBJECT('a': x, 'b': NULL ABSENT ON NULL)",
            "JSON_OBJECT(KEY 'a' VALUE x, KEY 'b' VALUE s NULL ON NULL WITH"
            + " UNIQUE KEYS)",
            "JSON_OBJECT(id: x, id + 1: s WITH UNIQUE KEYS RETURNING"
            + " VARCHAR(80))", "JSON_OBJECT('a': x WITHOUT UNIQUE KEYS)",
            "JSON_OBJECT('a''b\"c': '[1]' FORMAT JSON, 'd': JSON_ARRAY(x))",
            "JSON_OBJECT('k' || id: JSON_OBJECT('a': JSON_ARRAY(x, s ABSENT ON"
            + " NULL)) NULL ON NULL)",
            "JSON_OBJECT(CAST(JSON_ARRAY(id) AS VARCHAR(9)): x)",
            "CHAR_LENGTH(JSON_ARRAY(x, s))", "JSON_ARRAY(x) || JSON_ARRAY(id)",
            "CASE WHEN JSON_ARRAY(x) = '[4]' THEN 1 ELSE 0 END",
            "CASE WHEN JSON_ARRAY(x ABSENT ON NULL) = '[]' THEN 1 ELSE 0 END",
            "UPPER(JSON_OBJECT('a': x))",
            "CAST(JSON_ARRAY(x RETURNING CLOB) AS VARCHAR(20))");
    }

    /** the limits of the clauses are kept */
    public void testJsonClauses() throws Exception {

        st.execute("CREATE TABLE a(x INT, v VARCHAR(50) GENERATED ALWAYS AS"
                   + " (JSON_ARRAY(x RETURNING VARCHAR(4))))");
        st.execute("CREATE TABLE b(x VARCHAR(5), y VARCHAR(5), v VARCHAR(50)"
                   + " GENERATED ALWAYS AS (JSON_OBJECT(x: 1, y: 2 WITH UNIQUE"
                   + " KEYS)))");
        st.execute("CREATE TABLE c(x INT, CHECK (JSON_ARRAY(x ABSENT ON NULL)"
                   + " <> '[]'))");

        for (int i = 0; i < 3; i++) {
            st.execute("INSERT INTO a(x) VALUES (12)");
            assertFails("22001", "INSERT INTO a(x) VALUES (123)");
            st.execute("INSERT INTO b(x, y) VALUES ('a', 'b')");
            assertFails("23505", "INSERT INTO b(x, y) VALUES ('a', 'a')");
            assertFails("22004", "INSERT INTO b(x, y) VALUES ('a', NULL)");
            st.execute("INSERT INTO c VALUES (1)");
            assertFails("23513", "INSERT INTO c VALUES (NULL)");
            st.execute("SHUTDOWN");
            open();
        }

        assertEquals("[12] | [12] | [12] | ", values("SELECT v FROM a"));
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
