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

/**
 * The names of data types of other databases in the syntax modes.
 */
public class CompatibilityTypesTest extends TestCase {

    /** for each mode the names and the same types of the SQL Standard */
    static final String[][] types = {
        {
            "MSS", "MONEY", "DECIMAL(18, 4)", "UNIQUEIDENTIFIER", "UUID",
            "DATETIME2", "TIMESTAMP(6)", "DATETIME2(3)", "TIMESTAMP(3)",
            "DATETIME", "TIMESTAMP(6)", "DATETIMEOFFSET",
            "TIMESTAMP(6) WITH TIME ZONE", "DATETIMEOFFSET(3)",
            "TIMESTAMP(3) WITH TIME ZONE", "IMAGE", "VARBINARY(16777216)",
            "TEXT", "VARCHAR(16777216)", "NTEXT", "VARCHAR(16777216)",
            "VARCHAR(MAX)", "VARCHAR(2147483647)", "VARBINARY(MAX)",
            "VARBINARY(2147483647)", "NVARCHAR(20)", "VARCHAR(20)"
        }, {
            "ORA", "DATE", "TIMESTAMP(0)", "NUMBER", "DECIMAL(128, 32)",
            "NUMBER(5)", "DECIMAL(5)", "NUMBER(7, 2)", "DECIMAL(7, 2)",
            "NUMBER(*)", "DECIMAL(40)", "BINARY_DOUBLE", "DOUBLE",
            "BINARY_FLOAT", "DOUBLE", "LONG", "VARCHAR(1073741824)",
            "LONG VARCHAR", "VARCHAR(1073741824)", "LONG RAW",
            "VARBINARY(1073741824)", "RAW(20)", "VARBINARY(20)",
            "VARCHAR2(20)", "VARCHAR(20)", "VARCHAR2(20 CHAR)", "VARCHAR(20)",
            "VARCHAR2(20 BYTE)", "VARCHAR(20)", "NVARCHAR2(20)",
            "VARCHAR(20)", "NCHAR(5)", "CHAR(5)", "CHAR(5 BYTE)", "CHAR(5)"
        }, {
            "PGS", "TEXT", "VARCHAR(16777216)", "BYTEA",
            "VARBINARY(16777216)", "INT2", "SMALLINT", "INT4", "INTEGER",
            "INT8", "BIGINT", "REAL", "DOUBLE", "TIMESTAMPTZ",
            "TIMESTAMP(6) WITH TIME ZONE", "TIMESTAMPTZ(3)",
            "TIMESTAMP(3) WITH TIME ZONE", "UUID", "UUID"
        }, {
            "MYS", "TEXT", "VARCHAR(16777216)", "TINYTEXT", "VARCHAR(32768)",
            "MEDIUMTEXT", "VARCHAR(16777216)", "LONGTEXT",
            "VARCHAR(16777216)", "TINYBLOB", "VARBINARY(32768)", "MEDIUMBLOB",
            "VARBINARY(16777216)", "LONGBLOB", "VARBINARY(16777216)",
            "TINYINT(1)", "TINYINT", "INT(11)", "INTEGER", "BIGINT(20)",
            "BIGINT", "SMALLINT(5)", "SMALLINT", "DATETIME", "TIMESTAMP(6)"
        }, {
            "DB2", "CHAR(5) FOR BIT DATA", "BINARY(5)",
            "VARCHAR(20) FOR BIT DATA", "VARBINARY(20)"
        }
    };

    private Connection c;
    private Statement  s;

    protected void setUp() throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:mem:compattypes", "SA",
                                        "");
        s = c.createStatement();
    }

    protected void tearDown() throws Exception {
        s.execute("SHUTDOWN");
    }

    private String getType(String table, String column) throws SQLException {

        try (ResultSet rs = s.executeQuery(
                "SELECT data_type, character_maximum_length,"
                + " numeric_precision, numeric_scale, datetime_precision,"
                + " collation_name FROM information_schema.columns WHERE"
                + " table_name = '" + table + "' AND column_name = '"
                + column + "'")) {
            StringBuilder sb = new StringBuilder();

            assertTrue(rs.next());

            for (int i = 1; i <= 6; i++) {
                sb.append(rs.getString(i)).append(' ');
            }

            return sb.toString();
        }
    }

    public void testTypes() throws SQLException {

        for (String[] mode : types) {
            for (int i = 1; i < mode.length; i += 2) {
                String message = mode[0] + ' ' + mode[i];
                String name    = mode[i];

                s.execute("SET DATABASE SQL SYNTAX " + mode[0] + " FALSE");
                s.execute("CREATE TABLE t(a " + mode[i + 1] + ')');

                String type = getType("T", "A");

                s.execute("SET DATABASE SQL SYNTAX " + mode[0] + " TRUE");

                // before a comma, a constraint, a default and the end
                try {
                    s.execute("CREATE TABLE u(a " + name + ", b " + name
                              + " NOT NULL, c " + name + " DEFAULT NULL, d "
                              + name + ')');
                    s.execute("ALTER TABLE u ADD COLUMN e " + name);
                    s.execute("ALTER TABLE u ADD (f " + name + " NULL, g "
                              + name + ')');
                    s.execute("CREATE DOMAIN dm AS " + name);
                    s.execute("CREATE TABLE w(a dm)");
                    s.execute("CREATE VIEW v AS SELECT CAST(a AS " + name
                              + ") AS a, CAST(NULL AS " + name
                              + ") AS b FROM u");
                    s.execute("CREATE FUNCTION f(a " + name + ", b " + name
                              + ") RETURNS " + name + " BEGIN ATOMIC DECLARE c "
                              + name + "; DECLARE d " + name
                              + " DEFAULT NULL; SET c = a; RETURN c; END");
                    s.execute("CREATE VIEW x AS SELECT f(a, a) AS a FROM u");
                } catch (SQLException e) {
                    fail(message + ": " + e);
                }

                for (char ch = 'A'; ch <= 'G'; ch++) {
                    assertEquals(message, type,
                                 getType("U", String.valueOf(ch)));
                }

                assertEquals(message, type, getType("W", "A"));
                assertEquals(message, type, getType("V", "A"));
                assertEquals(message, type, getType("V", "B"));
                assertEquals(message, type, getType("X", "A"));
                s.execute("DROP VIEW x");
                s.execute("DROP VIEW v");
                s.execute("DROP FUNCTION f");
                s.execute("DROP TABLE w");
                s.execute("DROP TABLE t");
                s.execute("DROP TABLE u");
                s.execute("DROP DOMAIN dm");
            }
        }
    }

    public void testValues() throws SQLException {

        s.execute("SET DATABASE SQL SYNTAX MSS TRUE");
        s.execute("CREATE TABLE t(m MONEY DEFAULT 5, u UNIQUEIDENTIFIER PRIMARY"
                  + " KEY, n MONEY CHECK (n > 0))");
        s.execute("INSERT INTO t VALUES (12.34567,"
                  + " '00000000-0000-0001-0000-000000000002', 1),"
                  + " (DEFAULT, UUID(), 2.5)");

        try (ResultSet rs = s.executeQuery(
                "SELECT m, u, n, CONVERT(MONEY, n) + CAST('1.5' AS MONEY) FROM"
                + " t ORDER BY n")) {
            assertTrue(rs.next());
            assertEquals("12.3457", rs.getString(1));
            assertEquals("00000000-0000-0001-0000-000000000002",
                         rs.getString(2));
            assertEquals("1.0000", rs.getString(3));
            assertEquals("2.5000", rs.getString(4));
            assertTrue(rs.next());
            assertEquals("5.0000", rs.getString(1));
            assertEquals("2.5000", rs.getString(3));
            assertEquals("4.0000", rs.getString(4));
            assertFalse(rs.next());
        }

        // the fraction is kept
        s.execute("CREATE TABLE o(a DATETIMEOFFSET, b DATETIMEOFFSET(3))");
        s.execute("INSERT INTO o VALUES (TIMESTAMP"
                  + " '2020-01-02 03:04:05.123456+1:00', TIMESTAMP"
                  + " '2020-01-02 03:04:05.123456+1:00')");

        try (ResultSet rs = s.executeQuery("SELECT * FROM o")) {
            assertTrue(rs.next());
            assertEquals("2020-01-02 03:04:05.123456+1:00", rs.getString(1));
            assertEquals("2020-01-02 03:04:05.123+1:00", rs.getString(2));
        }

        // the names are those of MSS only
        s.execute("SET DATABASE SQL SYNTAX MSS FALSE");

        for (String name : new String[] { "MONEY", "UNIQUEIDENTIFIER",
                "DATETIMEOFFSET" }) {
            try {
                s.execute("CREATE TABLE x(a " + name + ')');
                fail();
            } catch (SQLException e) {
                assertEquals("42509", e.getSQLState());
            }
        }
    }
}
