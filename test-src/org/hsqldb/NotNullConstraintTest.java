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
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;

/**
 * Adds and drops NOT NULL constraints.
 */
@ForSubject(TableWorks.class)
public class NotNullConstraintTest extends TestCase {

    private static final String[] types = {
        "MEMORY", "CACHED", "GLOBAL TEMPORARY"
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("notnull").toFile();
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

    private void execute(String... statements) throws SQLException {

        for (String sql : statements) {
            try {
                st.execute(sql);
            } catch (SQLException e) {
                throw new SQLException(sql + " " + e.getMessage(),
                                       e.getSQLState(), e);
            }
        }
    }

    private String rows(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = st.executeQuery(sql)) {
            int count = rs.getMetaData().getColumnCount();

            while (rs.next()) {
                for (int i = 1; i <= count; i++) {
                    sb.append(rs.getString(i)).append(i == count ? "|" : " ");
                }
            }
        } catch (SQLException e) {
            throw new SQLException(sql + " " + e.getMessage(),
                                   e.getSQLState(), e);
        }

        return sb.toString();
    }

    private void checkState(String state, String sql) {

        String result = "00000";

        try {
            st.execute(sql);
        } catch (SQLException e) {
            result = e.getSQLState();
        }

        assertEquals(sql, state, result);
    }

    /** the column in all the metadata, and in fact */
    private void checkNullable(String message, boolean nullable,
                               String column) throws SQLException {

        String expected = nullable ? "YES|" : "NO|";

        assertEquals(message, expected,
                     rows("SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS"
                          + " WHERE TABLE_NAME = 'T' AND COLUMN_NAME = '"
                          + column.toUpperCase() + "'"));

        try (ResultSet rs = connection.getMetaData().getColumns(null, null,
                "T", column.toUpperCase())) {
            assertTrue(rs.next());
            assertEquals(message, nullable ? DatabaseMetaData.columnNullable
                                           : DatabaseMetaData.columnNoNulls,
                         rs.getInt("NULLABLE"));
        }

        try (ResultSet rs = st.executeQuery("SELECT " + column + " FROM t")) {
            assertEquals(message, nullable ? DatabaseMetaData.columnNullable
                                           : DatabaseMetaData.columnNoNulls,
                         rs.getMetaData().isNullable(1));
        }

        String state = nullable ? "00000" : "23502";

        checkState(state,
                   "INSERT INTO t(id, " + column + ") VALUES (99, NULL)");
        checkState(state, "INSERT INTO t(id) VALUES (98)");
        assertEquals(message, nullable ? "2|" : "0|",
                     rows("SELECT COUNT(*) FROM t WHERE " + column
                          + " IS NULL"));
        execute("DELETE FROM t WHERE id > 90");
        checkState(state, "UPDATE t SET " + column + " = NULL WHERE id = 1");
        execute("UPDATE t SET " + column + " = 10 WHERE id = 1");
    }

    private void create(String type, String columns) throws SQLException {

        execute("CREATE " + type + " TABLE t(id INT PRIMARY KEY, " + columns
                + ')' + (type.contains("TEMP")
                         ? " ON COMMIT PRESERVE ROWS"
                         : ""));
    }

    public void testDropConstraint() throws SQLException {

        for (String type : types) {
            for (String columns : new String[] {
                "a INT CONSTRAINT nn NOT NULL, b INT",
                "a INT CONSTRAINT nn CHECK (a IS NOT NULL), b INT",
                "a INT, b INT, CONSTRAINT nn CHECK (a IS NOT NULL)",
                "a INT CONSTRAINT nn NOT NULL CHECK (a > 0), b INT",
                "a INT CONSTRAINT nn NOT NULL CONSTRAINT u UNIQUE, b INT",
                "a INT CONSTRAINT nn NOT NULL REFERENCES p, b INT"
            }) {
                String message = type + ' ' + columns;
                String kind    = type.contains("TEMP") ? type + ' ' : "";

                execute("CREATE " + kind + "TABLE p(k INT PRIMARY KEY)"
                        + (kind.isEmpty() ? "" : " ON COMMIT PRESERVE ROWS"),
                        "INSERT INTO p VALUES (10), (20)");
                create(type, columns);
                execute("INSERT INTO t VALUES (1, 10, 1), (2, 20, 2)");
                checkNullable(message, false, "a");
                execute("ALTER TABLE t DROP CONSTRAINT nn");
                checkNullable(message, true, "a");
                assertEquals(message, "0|",
                             rows("SELECT COUNT(*) FROM INFORMATION_SCHEMA"
                                  + ".CHECK_CONSTRAINTS WHERE CONSTRAINT_NAME"
                                  + " = 'NN'"));

                // and back
                execute("ALTER TABLE t ADD CONSTRAINT nn CHECK"
                        + " (a IS NOT NULL)");
                checkNullable(message, false, "a");
                execute("ALTER TABLE t DROP CONSTRAINT nn",
                        "ALTER TABLE t ALTER COLUMN a SET NOT NULL");
                checkNullable(message, false, "a");
                execute("ALTER TABLE t ALTER COLUMN a SET NULL");
                checkNullable(message, true, "a");
                execute("DROP TABLE t", "DROP TABLE p");
            }
        }
    }

    /** the column stays NOT NULL until the last constraint is dropped */
    public void testMoreConstraints() throws SQLException {

        for (String type : types) {
            create(type, "a INT NOT NULL, b INT");
            execute("ALTER TABLE t ADD CONSTRAINT n1 CHECK (a IS NOT NULL)",
                    "ALTER TABLE t ADD CONSTRAINT n2 CHECK (a IS NOT NULL)",
                    "ALTER TABLE t ADD CONSTRAINT nb CHECK (b IS NOT NULL)",
                    "INSERT INTO t VALUES (1, 10, 1), (2, 20, 2)",
                    "ALTER TABLE t DROP CONSTRAINT n1");
            assertEquals("NO|NO|",
                         rows("SELECT IS_NULLABLE FROM INFORMATION_SCHEMA"
                              + ".COLUMNS WHERE TABLE_NAME = 'T'"
                              + " AND COLUMN_NAME IN ('A', 'B')"));
            execute("ALTER TABLE t DROP CONSTRAINT nb");
            checkNullable(type, false, "a");
            execute("ALTER TABLE t DROP CONSTRAINT n2");
            checkNullable(type, false, "a");

            // the constraint without a name, and the others with it
            execute("ALTER TABLE t ADD CONSTRAINT n3 CHECK (a IS NOT NULL)",
                    "ALTER TABLE t ALTER COLUMN a SET NULL");
            checkNullable(type, true, "a");
            checkState("42501", "ALTER TABLE t DROP CONSTRAINT n3");
            execute("DROP TABLE t");
        }
    }

    /** a PRIMARY KEY does not allow null values */
    public void testPrimaryKey() throws SQLException {

        for (String type : types) {
            String options = type.contains("TEMP")
                             ? " ON COMMIT PRESERVE ROWS"
                             : "";

            execute("CREATE " + type + " TABLE t(id INT CONSTRAINT nn NOT NULL"
                    + " CONSTRAINT pt PRIMARY KEY, x INT)" + options,
                    "INSERT INTO t VALUES (1, 1)",
                    "ALTER TABLE t DROP CONSTRAINT nn");
            checkState("23502", "INSERT INTO t VALUES (NULL, 1)");
            checkState("23502", "UPDATE t SET id = NULL");
            checkState("23505", "INSERT INTO t VALUES (1, 1)");
            execute("ALTER TABLE t DROP CONSTRAINT pt",
                    "INSERT INTO t VALUES (NULL, 1)",
                    "INSERT INTO t VALUES (1, 1)");
            assertEquals(type, "3 1|", rows("SELECT COUNT(*), COUNT(*)"
                                            + " - COUNT(id) FROM t"));
            execute("DROP TABLE t");
        }
    }

    /** other constraints of the column */
    public void testOtherConstraints() throws SQLException {

        create("MEMORY",
               "a INT CONSTRAINT nn NOT NULL CONSTRAINT ca CHECK (a > 0),"
               + " b INT, CONSTRAINT cab CHECK (a IS NOT NULL AND b > 0)");
        execute("INSERT INTO t VALUES (1, 1, 1)",
                "ALTER TABLE t DROP CONSTRAINT ca");
        checkState("23502", "INSERT INTO t VALUES (2, NULL, 1)");
        execute("ALTER TABLE t DROP CONSTRAINT nn");
        checkState("23513", "INSERT INTO t VALUES (2, NULL, 1)");
        execute("ALTER TABLE t DROP CONSTRAINT cab",
                "INSERT INTO t VALUES (2, NULL, 1)",
                "CREATE DOMAIN dn AS INT CONSTRAINT cd"
                + " CHECK (VALUE IS NOT NULL)",
                "CREATE TABLE td(a dn CONSTRAINT nd NOT NULL)",
                "ALTER TABLE td DROP CONSTRAINT nd");
        checkState("23513", "INSERT INTO td VALUES (NULL)");
    }

    /** a view that needs the constraint, and statements prepared before */
    public void testDependentObjects() throws SQLException {

        create("MEMORY",
               "u INT CONSTRAINT nn NOT NULL CONSTRAINT cu UNIQUE, x INT");
        execute("INSERT INTO t VALUES (1, 1, 1), (2, 2, 2)",
                "CREATE VIEW v AS SELECT u, x, COUNT(*) AS c FROM t GROUP BY u",
                "CREATE VIEW w AS SELECT * FROM t WHERE u IS NULL");
        checkState("42502", "ALTER TABLE t DROP CONSTRAINT nn");
        checkState("23502", "INSERT INTO t VALUES (3, NULL, 3)");
        assertEquals("1 1 1|2 2 1|", rows("SELECT * FROM v ORDER BY u"));
        execute("DROP VIEW v");
        assertEquals("", rows("SELECT * FROM w"));

        try (java.sql.PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO t VALUES (?, ?, 5)");
                java.sql.PreparedStatement select =
                    connection.prepareStatement(
                        "SELECT COUNT(*) FROM t WHERE u IS NULL")) {
            for (int i = 0; i < 2; i++) {
                insert.setInt(1, 3);
                insert.setNull(2, java.sql.Types.INTEGER);

                try {
                    insert.execute();
                    assertEquals(1, i);
                } catch (SQLException e) {
                    assertEquals("23502", e.getSQLState());
                    assertEquals(0, i);
                }

                ResultSet rs = select.executeQuery();

                rs.next();
                assertEquals(i, rs.getInt(1));

                if (i == 0) {
                    execute("ALTER TABLE t DROP CONSTRAINT nn");
                }
            }
        }

        assertEquals("3 null 5|", rows("SELECT * FROM w"));
    }

    /** a column that a FOREIGN KEY sets to null must be nullable */
    public void testSetNullAction() throws SQLException {

        execute("CREATE TABLE p(k INT PRIMARY KEY, m INT, CONSTRAINT up"
                + " UNIQUE (k, m))", "INSERT INTO p VALUES (1, 1), (2, 2)");

        for (String action : new String[] {
            "ON DELETE SET NULL", "ON UPDATE SET NULL",
            "ON DELETE CASCADE ON UPDATE SET NULL",
            "ON DELETE SET NULL ON UPDATE SET DEFAULT"
        }) {
            for (String columns : new String[] {
                "a INT DEFAULT 1 REFERENCES p " + action + ", b INT",
                "a INT DEFAULT 1, b INT DEFAULT 1,"
                + " FOREIGN KEY (b, a) REFERENCES p(k, m) " + action
            }) {
                String message = columns;

                create("MEMORY", columns);
                execute("INSERT INTO t VALUES (1, 1, 1), (2, 2, 2)");
                checkState("42533",
                           "ALTER TABLE t ALTER COLUMN a SET NOT NULL");
                assertEquals(message, "YES|",
                             rows("SELECT IS_NULLABLE FROM INFORMATION_SCHEMA"
                                  + ".COLUMNS WHERE TABLE_NAME = 'T'"
                                  + " AND COLUMN_NAME = 'A'"));

                // the action works
                connection.setAutoCommit(false);

                if (action.contains("DELETE SET NULL")) {
                    execute("DELETE FROM p WHERE k = 2");
                } else {
                    execute("UPDATE p SET k = 3 WHERE k = 2");
                }

                assertEquals(message, "2|",
                             rows("SELECT id FROM t WHERE a IS NULL"));
                connection.rollback();
                connection.setAutoCommit(true);
                execute("DROP TABLE t");
            }
        }

        // constraints with other actions, or added before the column is changed
        for (String action : new String[] {
            "", "ON DELETE CASCADE", "ON DELETE SET DEFAULT ON UPDATE CASCADE"
        }) {
            create("MEMORY", "a INT DEFAULT 1 REFERENCES p " + action);
            execute("INSERT INTO t VALUES (1, 1), (2, 2)",
                    "ALTER TABLE t ALTER COLUMN a SET NOT NULL");
            checkState("23502", "INSERT INTO t VALUES (3, NULL)");
            execute("ALTER TABLE t ALTER COLUMN a SET NULL",
                    "INSERT INTO t VALUES (3, NULL)", "DROP TABLE t");
        }

        // the column can be made nullable when the action was added first
        create("MEMORY",
               "a INT CONSTRAINT f REFERENCES p ON DELETE SET NULL");
        execute("ALTER TABLE t ADD CONSTRAINT nn CHECK (a IS NOT NULL)",
                "INSERT INTO t VALUES (1, 1)");
        checkState("23502", "DELETE FROM p WHERE k = 1");
        execute("ALTER TABLE t ALTER COLUMN a SET NULL",
                "DELETE FROM p WHERE k = 1");
        assertEquals("1 null|", rows("SELECT * FROM t"));
    }

    /** all the named constraints of a column are kept */
    public void testReopenMoreConstraints() throws SQLException {

        String names = "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA"
                       + ".CHECK_CONSTRAINTS WHERE CONSTRAINT_SCHEMA"
                       + " = 'PUBLIC' AND CONSTRAINT_NAME NOT LIKE 'SYS%'"
                       + " ORDER BY 1";

        create("CACHED", "a INT CONSTRAINT n1 NOT NULL, b INT NOT NULL,"
               + " \"c d\" INT, CONSTRAINT \"n 5\" CHECK"
               + " (\"c d\" IS NOT NULL)");
        execute("ALTER TABLE t ADD CONSTRAINT n2 CHECK (a IS NOT NULL)",
                "ALTER TABLE t ADD CONSTRAINT n3 CHECK (b IS NOT NULL)",
                "ALTER TABLE t ADD CONSTRAINT \"n 4\" CHECK (b IS NOT NULL)",
                "ALTER TABLE t ADD CONSTRAINT n6 CHECK"
                + " (\"c d\" IS NOT NULL)",
                "INSERT INTO t VALUES (1, 1, 1, 1)");

        for (String mode : new String[] {
            "SHUTDOWN IMMEDIATELY", "SHUTDOWN SCRIPT", "SHUTDOWN", "SHUTDOWN"
        }) {
            execute(mode);
            open();
            assertEquals(mode, "N1|N2|N3|N6|n 4|n 5|", rows(names));

            for (String column : new String[]{ "a", "b", "\"c d\"" }) {
                checkState("23502",
                           "UPDATE t SET " + column + " = NULL");
            }
        }

        execute("ALTER TABLE t DROP CONSTRAINT n1");
        checkState("23502", "UPDATE t SET a = NULL");
        execute("SHUTDOWN");
        open();
        checkState("23502", "UPDATE t SET a = NULL");
        execute("ALTER TABLE t DROP CONSTRAINT n2", "UPDATE t SET a = NULL",
                "ALTER TABLE t DROP CONSTRAINT n3");
        checkState("23502", "UPDATE t SET b = NULL");
        execute("ALTER TABLE t ALTER COLUMN b SET NULL",
                "UPDATE t SET b = NULL",
                "ALTER TABLE t DROP COLUMN \"c d\"");
        assertEquals("", rows(names));
        execute("SHUTDOWN");
        open();
        assertEquals("", rows(names));
        assertEquals("1 null null|", rows("SELECT * FROM t"));
    }

    public void testReopen() throws SQLException {

        for (String mode : new String[] {
            "SHUTDOWN IMMEDIATELY", "SHUTDOWN SCRIPT", "SHUTDOWN"
        }) {
            create("CACHED", "a INT CONSTRAINT nn NOT NULL, b INT CONSTRAINT nb"
                   + " NOT NULL");
            execute("INSERT INTO t VALUES (1, 10, 1)", "CHECKPOINT",
                    "ALTER TABLE t DROP CONSTRAINT nn",
                    "INSERT INTO t VALUES (2, NULL, 2)", mode);
            open();
            assertEquals(mode, "1 10 1|2 null 2|",
                         rows("SELECT * FROM t ORDER BY id"));
            execute("INSERT INTO t VALUES (3, NULL, 3)");
            checkState("23502", "INSERT INTO t VALUES (4, 1, NULL)");
            execute("ALTER TABLE t DROP CONSTRAINT nb",
                    "INSERT INTO t VALUES (4, 1, NULL)", "DROP TABLE t");
        }
    }
}
