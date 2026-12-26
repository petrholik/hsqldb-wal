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

import org.hsqldb.testbase.ForSubject;

/**
 * Drops the columns of a FOREIGN KEY that references its own table.
 */
@ForSubject(TableWorks.class)
public class DropSelfReferenceTest extends TestCase {

    private static final String[] types = {
        "MEMORY", "CACHED", "GLOBAL TEMPORARY"
    };

    //
    private File       dir;
    private Connection connection;
    private Statement  st;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("dropselfreference").toFile();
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

    /** the names and the types of the constraints */
    private String constraints(String table) throws SQLException {
        return rows("SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA"
                    + ".TABLE_CONSTRAINTS WHERE TABLE_NAME = '" + table
                    + "' ORDER BY 1");
    }

    private String columns(String table) throws SQLException {
        return rows("SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS"
                    + " WHERE TABLE_NAME = '" + table
                    + "' ORDER BY ORDINAL_POSITION");
    }

    /**
     * @param type table type
     * @param columns the other columns, after the primary key
     */
    private void create(String type, String columns) throws SQLException {

        execute("CREATE " + type + " TABLE t(id INT CONSTRAINT pt PRIMARY KEY,"
                + " x INT, " + columns + ")"
                + (type.contains("TEMP") ? " ON COMMIT PRESERVE ROWS" : ""),
                "CREATE INDEX ix ON t(x)");
    }

    /** the referencing column */
    public void testReferencingColumn() throws SQLException {

        for (String type : types) {
            create(type, "p INT CONSTRAINT fp REFERENCES t, y INT");
            execute("INSERT INTO t VALUES (1, 10, NULL, 5), (2, 20, 1, 6),"
                    + " (3, 30, 3, 7)");
            checkState("23504", "DELETE FROM t WHERE id = 1");
            execute("ALTER TABLE t DROP COLUMN p");
            assertEquals(type, "ID|X|Y|", columns("T"));
            assertEquals(type, "PT|", constraints("T"));
            assertEquals(type, "1 10 5|2 20 6|3 30 7|",
                         rows("SELECT * FROM t ORDER BY id"));
            assertEquals(type, "2 20 6|3 30 7|",
                         rows("SELECT * FROM t WHERE x > 10 ORDER BY x"));
            checkState("42501", "SELECT p FROM t");
            execute("INSERT INTO t VALUES (4, 40, 8)",
                    "DELETE FROM t WHERE id = 1",
                    "UPDATE t SET id = 5 WHERE id = 2");
            assertEquals(type, "3 30 7|4 40 8|5 20 6|",
                         rows("SELECT * FROM t ORDER BY id"));
            checkState("23505", "INSERT INTO t VALUES (3, 1, 1)");

            // the names can be used again, any number of times
            for (int i = 0; i < 3; i++) {
                execute("ALTER TABLE t ADD COLUMN p INT CONSTRAINT fp"
                        + " REFERENCES t ON DELETE CASCADE",
                        "UPDATE t SET p = 3");
                checkState("23503", "UPDATE t SET p = 1");
                execute("ALTER TABLE t DROP COLUMN p");
            }

            assertEquals(type, "3 30 7|4 40 8|5 20 6|",
                         rows("SELECT * FROM t ORDER BY id"));
            execute("DROP TABLE t");
        }
    }

    /** the referenced column with CASCADE, or both of them */
    public void testReferencedColumn() throws SQLException {

        for (String type : types) {
            for (String drop : new String[] {
                "DROP COLUMN q CASCADE", "DROP (q, y)", "DROP (y, q)",
                "DROP COLUMN y, DROP COLUMN q"
            }) {
                String message = type + ' ' + drop;

                create(type, "y INT, q INT, CONSTRAINT uq UNIQUE (q),"
                       + " CONSTRAINT fy FOREIGN KEY (y) REFERENCES t(q)");
                execute("INSERT INTO t VALUES (1, 10, 5, 5), (2, 20, 5, 6),"
                        + " (3, 30, NULL, 7)");
                checkState("42536", "ALTER TABLE t DROP COLUMN q");
                assertEquals(message, "FY|PT|UQ|", constraints("T"));
                execute("ALTER TABLE t " + drop);
                assertEquals(message, "PT|", constraints("T"));

                if (drop.contains("CASCADE")) {
                    assertEquals(message, "1 10 5|2 20 5|3 30 null|",
                                 rows("SELECT * FROM t ORDER BY id"));
                    execute("INSERT INTO t VALUES (4, 40, 99)");
                } else {
                    assertEquals(message, "1 10|2 20|3 30|",
                                 rows("SELECT * FROM t ORDER BY id"));
                    execute("INSERT INTO t VALUES (4, 40)");
                }

                assertEquals(message, "4|", rows("SELECT COUNT(*) FROM t"));
                assertEquals(message, "3|4|",
                             rows("SELECT id FROM t WHERE x > 20 ORDER BY x"));
                execute("DROP TABLE t");
            }
        }
    }

    /** a key of more columns, and a column that references itself */
    public void testMoreColumns() throws SQLException {

        for (String type : types) {
            for (String drop : new String[] {
                "DROP (a, b)", "DROP COLUMN a CASCADE",
                "DROP COLUMN c CASCADE", "DROP (a, b, c, d)", "DROP (c, d)"
            }) {
                String message = type + ' ' + drop;

                create(type, "a INT, b INT, c INT, d INT, e INT, CONSTRAINT"
                       + " ue UNIQUE (e), CONSTRAINT fe FOREIGN KEY (e)"
                       + " REFERENCES t(e),"
                       + " CONSTRAINT ucd UNIQUE (c, d),"
                       + " CONSTRAINT fab FOREIGN KEY (a, b)"
                       + " REFERENCES t(c, d)");
                execute("INSERT INTO t VALUES (1, 10, 1, 2, 1, 2, 8),"
                        + " (2, 20, 1, 2, 3, 4, 9)");
                checkState("42536", "ALTER TABLE t DROP COLUMN a");
                checkState("42536", "ALTER TABLE t DROP COLUMN c");
                checkState("42536", "ALTER TABLE t DROP (a, c)");

                if (drop.equals("DROP (c, d)")) {
                    checkState("42536", "ALTER TABLE t " + drop);

                    drop = "DROP COLUMN c CASCADE, DROP COLUMN d CASCADE";
                }

                execute("ALTER TABLE t " + drop);
                assertEquals(message, "2|", rows("SELECT COUNT(*) FROM t"));
                assertEquals(message, "8|9|",
                             rows("SELECT e FROM t ORDER BY x"));

                String constraints = constraints("T");

                assertFalse(message, constraints.contains("FAB"));
                assertEquals(message,
                             drop.contains("(a, b)") || drop.contains(" a CAS"),
                             constraints.contains("UCD"));

                // dropped with its own key
                assertTrue(message, constraints.contains("FE|"));
                execute("ALTER TABLE t DROP COLUMN e");
                checkState("42501", "SELECT e FROM t");
                execute("DROP TABLE t");
            }
        }
    }

    /** other tables are changed by the same statement */
    public void testOtherTables() throws SQLException {

        for (String type : new String[]{ "MEMORY", "CACHED" }) {
            create(type, "p INT, q INT, CONSTRAINT uq UNIQUE (q),"
                   + " CONSTRAINT fp FOREIGN KEY (p) REFERENCES t(q)");
            execute("CREATE " + type + " TABLE o(id INT CONSTRAINT po PRIMARY"
                    + " KEY, r INT CONSTRAINT fr REFERENCES t,"
                    + " s INT CONSTRAINT fs REFERENCES t(q))",
                    "ALTER TABLE t ADD COLUMN z INT CONSTRAINT fz"
                    + " REFERENCES o",
                    "INSERT INTO t VALUES (1, 10, 5, 5, NULL),"
                    + " (2, 20, 5, 6, NULL)",
                    "INSERT INTO o VALUES (1, 1, 5), (2, 2, 6)",
                    "UPDATE t SET z = 2");
            checkState("42536", "ALTER TABLE t DROP (p, q)");
            execute("ALTER TABLE t DROP COLUMN q CASCADE");
            assertEquals(type, "ID|X|P|Z|", columns("T"));
            assertEquals(type, "FZ|PT|", constraints("T"));
            assertEquals(type, "FR|PO|", constraints("O"));
            assertEquals(type, "1 1 5|2 2 6|",
                         rows("SELECT * FROM o ORDER BY id"));
            execute("INSERT INTO o VALUES (3, 1, 99)",
                    "INSERT INTO t VALUES (3, 30, 99, 3)");

            // the other keys are used
            checkState("23503", "INSERT INTO o VALUES (4, 9, 5)");
            checkState("23503", "INSERT INTO t VALUES (4, 1, 1, 9)");
            checkState("23504", "DELETE FROM t WHERE id = 1");
            checkState("23504", "DELETE FROM o WHERE id = 2");
            execute("ALTER TABLE t DROP COLUMN z");
            assertEquals(type, "PT|", constraints("T"));
            execute("DELETE FROM o WHERE id = 2", "DELETE FROM t WHERE id = 2");
            assertEquals(type, "1 10 5|3 30 99|",
                         rows("SELECT * FROM t ORDER BY id"));
            execute("DROP TABLE o", "DROP TABLE t");
        }
    }

    public void testReopen() throws SQLException {

        for (String space : new String[]{ "FALSE", "TRUE" }) {
            if (space.equals("TRUE")) {
                execute("SET FILES SPACE TRUE", "CHECKPOINT DEFRAG");
            }

            for (String mode : new String[] {
                "SHUTDOWN IMMEDIATELY", "SHUTDOWN SCRIPT", "SHUTDOWN",
                "SHUTDOWN COMPACT"
            }) {
                String message = space + ' ' + mode;

                create("CACHED", "p INT CONSTRAINT fp REFERENCES t, y INT");

                if (space.equals("TRUE")) {
                    execute("SET TABLE t NEW SPACE");
                }

                execute("INSERT INTO t VALUES (1, 10, NULL, 5), (2, 20, 1, 6)",
                        "CREATE VIEW v AS SELECT id, y FROM t",
                        "CHECKPOINT", "ALTER TABLE t DROP COLUMN p",
                        "INSERT INTO t VALUES (3, 30, 7)");
                execute(mode);
                open();
                assertEquals(message, "1 10 5|2 20 6|3 30 7|",
                             rows("SELECT * FROM t ORDER BY id"));
                assertEquals(message, "1 5|2 6|3 7|",
                             rows("SELECT * FROM v ORDER BY id"));
                assertEquals(message, "PT|", constraints("T"));
                execute("DELETE FROM t WHERE id = 1",
                        "INSERT INTO t VALUES (4, 40, 8)", "DROP VIEW v",
                        "DROP TABLE t", "CHECKPOINT DEFRAG");
            }
        }
    }

    public void testTransactionModels() throws SQLException {

        for (String model : new String[]{ "LOCKS", "MVLOCKS", "MVCC" }) {
            execute("SET DATABASE TRANSACTION CONTROL " + model);
            create("CACHED", "p INT CONSTRAINT fp REFERENCES t, y INT");
            connection.setAutoCommit(false);
            execute("INSERT INTO t VALUES (1, 10, NULL, 5), (2, 20, 1, 6)",
                    "ALTER TABLE t DROP COLUMN p",
                    "INSERT INTO t VALUES (3, 30, 7)");
            connection.rollback();
            connection.setAutoCommit(true);
            assertEquals(model, "1 10 5|2 20 6|",
                         rows("SELECT * FROM t ORDER BY id"));
            execute("DROP TABLE t");
        }
    }

    /** the constraint is dropped, not the columns */
    public void testDropConstraint() throws SQLException {

        for (String type : types) {
            for (String drop : new String[] {
                "DROP CONSTRAINT fp", "DROP CONSTRAINT pt CASCADE",
                "DROP PRIMARY KEY CASCADE"
            }) {
                String message = type + ' ' + drop;

                create(type, "p INT CONSTRAINT fp REFERENCES t");
                execute("INSERT INTO t VALUES (1, 10, NULL), (2, 20, 1)",
                        "ALTER TABLE t " + drop,
                        "INSERT INTO t VALUES (3, 30, 99)",
                        "DELETE FROM t WHERE id = 1");
                assertEquals(message, drop.endsWith("fp") ? "PT|" : "",
                             constraints("T"));
                assertEquals(message, "2 20 1|3 30 99|",
                             rows("SELECT * FROM t ORDER BY id"));
                execute("ALTER TABLE t DROP COLUMN p");
                assertEquals(message, "2 20|3 30|",
                             rows("SELECT * FROM t ORDER BY id"));
                execute("DROP TABLE t");
            }
        }
    }
}
