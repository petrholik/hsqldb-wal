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

import java.util.Arrays;
import java.util.TreeSet;

import junit.framework.TestCase;

/**
 * The rights to tables, views and other objects after a change of the objects
 * and after the database is opened again.
 */
public class GrantTest extends TestCase {

    private File   dir;
    private int    count;
    private String path;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("grant").toFile();
    }

    protected void tearDown() {
        delete(dir);
    }

    /** the rights to a dropped column are removed */
    public void testDropColumn() throws Exception {

        String[] grants = {
            "SELECT(b)", "SELECT(id, b)", "SELECT(b, c)", "SELECT",
            "INSERT(b), UPDATE(b)", "INSERT(id, b), UPDATE(b, c)",
            "SELECT(b), DELETE", "UPDATE(b), SELECT", "SELECT(b), UPDATE(c)",
            "ALL", "REFERENCES(id)", "REFERENCES(b)", "REFERENCES",
            "SELECT(b), REFERENCES(id, c)", "REFERENCES(b, c), DELETE"
        };

        // the changes, then the columns: added, or with the previous name
        String[][] changes = {
            { "ALTER TABLE t DROP COLUMN b", "ID", "C" },
            { "ALTER TABLE t DROP COLUMN c", "ID", "B" },
            { "ALTER TABLE t DROP COLUMN b, DROP COLUMN c", "ID" },
            { "ALTER TABLE t DROP COLUMN b; ALTER TABLE t ADD COLUMN b INT",
              "ID", "+B", "C" },
            { "ALTER TABLE t ALTER COLUMN b RENAME TO d", "ID", "B D", "C" },
            { "ALTER TABLE t ALTER COLUMN b RENAME TO d;"
              + " ALTER TABLE t ALTER COLUMN c RENAME TO b;"
              + " ALTER TABLE t DROP COLUMN d", "ID", "C B" },
            { "ALTER TABLE t ADD COLUMN d INT BEFORE b", "ID", "+D", "B", "C" },
            { "ALTER TABLE t ALTER COLUMN b SET DATA TYPE BIGINT", "ID", "B",
              "C" }
        };

        for (String[] change : changes) {
            path = dir + "/" + count++ + "/db";

            try (Connection c = connect("SA");
                    Statement s = c.createStatement()) {
                create(s, grants.length);

                String[] expected = new String[grants.length];

                for (int i = 0; i < grants.length; i++) {
                    String table = "t" + i;

                    s.execute("GRANT " + grants[i] + " ON " + table + " TO r");

                    expected[i] = change(rights(s, table), grants[i], change);

                    for (String sql : change[0].split("; ")) {
                        s.execute(sql.replace(" t ", " " + table + " "));
                    }
                }

                check(grants, change[0], "t", expected);
            }
        }
    }

    /** the rights to the columns after the change */
    private static String change(String rights, String grant,
                                 String[] columns) {

        TreeSet<String> set = new TreeSet<>();

        for (String type : new String[] {
            "SELECT", "INSERT", "UPDATE", "REFERENCES", "TRIGGER"
        }) {
            boolean full = grant.equals("ALL")
                           || Arrays.asList(grant.split(", ")).contains(type);

            for (int i = 1; i < columns.length; i++) {
                String[] names = columns[i].split(" ");

                if (names[0].startsWith("+")
                        ? full
                        : rights.contains(type + " " + names[0])) {
                    set.add(type + " "
                            + names[names.length - 1].replace("+", ""));
                }
            }
        }

        return set.toString();
    }

    /** the rights to the columns of a changed view */
    public void testAlterView() throws Exception {

        String[][] views = {
            { "SELECT id, b, c FROM t0", "[SELECT B, SELECT ID]" },
            { "SELECT b, id FROM t0", "[SELECT B, SELECT ID]" },
            { "SELECT id, c AS b FROM t0", "[SELECT B, SELECT ID]" },
            { "SELECT id, c FROM t0", "[SELECT ID]" },
            { "SELECT c FROM t0", "[]" },
            { "SELECT b, c AS d FROM t0", "[SELECT B]" }
        };

        path = dir + "/db";

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            String[] messages = new String[views.length];
            String[] expected = new String[views.length];

            create(s, 1);

            for (int i = 0; i < views.length; i++) {
                String view = "v" + i;

                messages[i] = views[i][0];
                expected[i] = views[i][1];

                s.execute("CREATE VIEW " + view + " AS SELECT * FROM t0");
                s.execute("GRANT SELECT(id, b) ON " + view + " TO r");
                s.execute("ALTER VIEW " + view + " AS " + views[i][0]);
            }

            check(messages, "", "v", expected);
        }
    }

    /** a foreign key can reference only the granted columns */
    public void testReferences() throws Exception {

        path = dir + "/db";

        for (int i = 0; i < 3; i++) {
            try (Connection c = connect("SA");
                    Statement s = c.createStatement()) {
                if (i == 0) {
                    create(s, 3);

                    for (int j = 0; j < 3; j++) {
                        s.execute("ALTER TABLE t" + j + " ADD UNIQUE (b)");
                    }

                    s.execute("GRANT REFERENCES(id) ON t0 TO r");
                    s.execute("GRANT REFERENCES(b) ON t1 TO r");
                    s.execute("GRANT REFERENCES ON t2 TO r");
                    s.execute("CREATE SCHEMA su AUTHORIZATION r");
                }

                try (Connection u = connect("U");
                        Statement su = u.createStatement()) {
                    for (int j = 0; j < 3; j++) {
                        for (String name : new String[]{ "ID", "B" }) {
                            assertEquals(
                                i + ", " + name + " of table " + j,
                                j == 2 || (j == 0) == name.equals("ID"),
                                can(su,
                                    "CREATE TABLE su.c" + i + j + name
                                    + "(x INT REFERENCES public.t" + j + "("
                                    + name + "))"));
                        }
                    }
                }

                s.execute(i == 0 ? "SHUTDOWN SCRIPT" : "SHUTDOWN");
            }
        }
    }

    /**
     * A statement that reads the rows and none of the columns needs the right
     * to SELECT at least one of the columns.
     */
    public void testNoColumns() throws Exception {

        path = dir + "/db";

        // the needed rights, S is for any column, C for the column c
        String[][] statements = {
            { "S", "SELECT COUNT(*) FROM #" },
            { "S", "SELECT 1 FROM #" },
            { "S", "SELECT 1 FROM #, f" },
            { "S", "SELECT COUNT(*) FROM f LEFT JOIN # ON TRUE" },
            { "S", "SELECT i FROM f WHERE EXISTS (SELECT 1 FROM #)" },
            { "S", "SELECT i, (SELECT COUNT(*) FROM #) FROM f" },
            { "S", "SELECT * FROM (SELECT COUNT(*) FROM #) q" },
            { "S", "WITH q(a) AS (SELECT 1 FROM #) SELECT * FROM q" },
            { "S", "SELECT i FROM f UNION SELECT 5 FROM #" },
            { "SC", "SELECT c FROM #" },
            { "SC", "SELECT COUNT(c) FROM #" },
            { "SC", "SELECT 1 FROM # ORDER BY c" },
            { "SC", "SELECT 1 FROM # WHERE c = 1" },
            { "D", "DELETE FROM #" },
            { "DSC", "DELETE FROM # WHERE c = 1" },
            { "DS", "DELETE FROM # WHERE EXISTS (SELECT 1 FROM #)" },
            { "D", "DELETE FROM # WHERE EXISTS (SELECT 1 FROM f)" },
            { "U", "UPDATE # SET c = 5" },
            { "USC", "UPDATE # SET c = c + 1" },
            { "US", "UPDATE # SET c = (SELECT COUNT(*) FROM #)" },
            { "U", "UPDATE # SET c = (SELECT MAX(i) FROM f)" },
            { "I", "INSERT INTO # VALUES (5, 5, 5)" },
            { "IS", "INSERT INTO # SELECT 6, 6, 6 FROM # LIMIT 1" },
            { "I", "INSERT INTO # SELECT i, 6, 6 FROM f" },
            { "U", "MERGE INTO # USING (VALUES (1)) s(a) ON TRUE"
                   + " WHEN MATCHED THEN UPDATE SET c = 6" },
            { "I", "MERGE INTO # USING (VALUES (7)) s(a) ON FALSE"
                   + " WHEN NOT MATCHED THEN INSERT VALUES (s.a, 1, 1)" },
            { "US", "MERGE INTO # USING (SELECT COUNT(*) FROM #) s(a) ON TRUE"
                    + " WHEN MATCHED THEN UPDATE SET c = s.a" }
        };
        String[][] rights = {
            { "SELECT", "SC" }, { "SELECT(b)", "S" }, { "SELECT(c)", "SC" },
            { "DELETE", "D" }, { "INSERT", "I" }, { "UPDATE", "U" }
        };

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            create(s, 1);
            s.execute("CREATE TABLE f(i INT)");
            s.execute("INSERT INTO f VALUES (10), (11)");
            s.execute("GRANT SELECT ON f TO r");
            s.execute("CREATE VIEW v AS SELECT * FROM t0");

            for (String table : new String[]{ "t0", "v" }) {
                for (int set = 0; set < 1 << rights.length; set++) {
                    StringBuilder granted = new StringBuilder();
                    StringBuilder sql     = new StringBuilder();

                    for (int i = 0; i < rights.length; i++) {
                        if ((set & 1 << i) != 0) {
                            granted.append(rights[i][1]);
                            sql.append(sql.length() == 0 ? "GRANT " : ", ")
                               .append(rights[i][0]);
                        }
                    }

                    if (set != 0) {
                        s.execute(sql + " ON " + table + " TO r");
                    }

                    try (Connection u = connect("U");
                            Statement su = u.createStatement()) {
                        u.setAutoCommit(false);

                        for (String[] statement : statements) {
                            boolean expected = true;

                            for (char right : statement[0].toCharArray()) {
                                expected &= granted.indexOf("" + right) >= 0;
                            }

                            assertEquals(sql + ": " + statement[1], expected,
                                         can(su, statement[1].replace("#",
                                             table)));
                            u.rollback();
                        }
                    }

                    s.execute("REVOKE ALL ON " + table + " FROM r RESTRICT");
                }
            }

            s.execute("SHUTDOWN IMMEDIATELY");
        }
    }

    /** the rights to all kinds of objects, r is the role */
    private static final String[] grants = {
        "GRANT SELECT ON t0 TO r", "GRANT DELETE, INSERT ON t0 TO r",
        "GRANT SELECT(id) ON t0 TO r; GRANT SELECT(b) ON t0 TO r",
        "GRANT SELECT(id) ON t0 TO r; GRANT SELECT ON t0 TO r",
        "GRANT SELECT ON t0 TO r; REVOKE SELECT(id) ON t0 FROM r RESTRICT",
        "GRANT INSERT(id), UPDATE(b), REFERENCES(id) ON t0 TO r",
        "GRANT TRIGGER ON t0 TO r", "GRANT SELECT, TRIGGER ON TABLE t0 TO r",
        "GRANT SELECT, TRIGGER ON t0 TO r;"
        + " REVOKE SELECT ON t0 FROM r RESTRICT",
        "GRANT SELECT(b), TRIGGER ON t0 TO r;"
        + " REVOKE TRIGGER ON t0 FROM r RESTRICT",
        "GRANT ALL ON t0 TO r", "GRANT ALL PRIVILEGES ON v TO r",
        "GRANT ALL ON t0 TO r; REVOKE TRIGGER ON t0 FROM r RESTRICT",
        "GRANT ALL ON t0 TO r; REVOKE SELECT ON t0 FROM r RESTRICT",
        "GRANT ALL ON t0 TO r;"
        + " REVOKE SELECT(b), UPDATE(id, c) ON t0 FROM r RESTRICT",
        "GRANT ALL ON t0 TO r; REVOKE ALL ON t0 FROM r RESTRICT",
        "GRANT SELECT(b) ON v TO r",
        "GRANT SELECT(\"a\"\"b\") ON \"q\"\"T\" TO r",
        "GRANT USAGE ON SEQUENCE sq TO r", "GRANT USAGE ON DOMAIN dm TO r",
        "GRANT USAGE ON TYPE ty TO r", "GRANT EXECUTE ON FUNCTION fu TO r",
        "GRANT EXECUTE ON PROCEDURE pr TO r", "GRANT ALL ON FUNCTION fu TO r",
        "GRANT EXECUTE ON ALL ROUTINES IN SCHEMA public TO r",
        "GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO r",
        "GRANT SELECT ON ALL TABLES IN SCHEMA public TO r",
        "GRANT ALL ON ALL TABLES IN SCHEMA public TO r",

        // with the grant option, for all or for some of the rights
        "GRANT SELECT ON t0 TO r WITH GRANT OPTION",
        "GRANT SELECT(id, b) ON t0 TO r WITH GRANT OPTION",
        "GRANT ALL ON t0 TO r WITH GRANT OPTION",
        "GRANT ALL ON v TO r WITH GRANT OPTION",
        "GRANT SELECT ON t0 TO r; GRANT DELETE ON t0 TO r WITH GRANT OPTION",
        "GRANT SELECT ON t0 TO r WITH GRANT OPTION; GRANT DELETE ON t0 TO r",
        "GRANT SELECT ON t0 TO r; GRANT SELECT ON t0 TO r WITH GRANT OPTION",
        "GRANT SELECT ON t0 TO r WITH GRANT OPTION; GRANT SELECT ON t0 TO r",
        "GRANT SELECT ON t0 TO r; GRANT SELECT(b) ON t0 TO r WITH GRANT OPTION",
        "GRANT ALL ON t0 TO r; GRANT SELECT, TRIGGER ON t0 TO r"
        + " WITH GRANT OPTION",
        "GRANT ALL ON t0 TO r WITH GRANT OPTION;"
        + " REVOKE GRANT OPTION FOR UPDATE ON t0 FROM r RESTRICT",
        "GRANT ALL ON t0 TO r WITH GRANT OPTION;"
        + " REVOKE GRANT OPTION FOR ALL ON t0 FROM r RESTRICT",
        "GRANT ALL ON t0 TO r WITH GRANT OPTION;"
        + " REVOKE UPDATE(id) ON t0 FROM r RESTRICT",
        "GRANT SELECT, UPDATE ON t0 TO r WITH GRANT OPTION;"
        + " REVOKE ALL ON t0 FROM r RESTRICT",
        "GRANT SELECT(\"a\"\"b\") ON \"q\"\"T\" TO r WITH GRANT OPTION",
        "GRANT REFERENCES(id), TRIGGER ON t0 TO r WITH GRANT OPTION",
        "GRANT USAGE ON SEQUENCE sq TO r WITH GRANT OPTION",
        "GRANT USAGE ON DOMAIN dm TO r WITH GRANT OPTION",
        "GRANT USAGE ON TYPE ty TO r WITH GRANT OPTION",
        "GRANT EXECUTE ON FUNCTION fu TO r WITH GRANT OPTION",
        "GRANT EXECUTE ON PROCEDURE pr TO r WITH GRANT OPTION",
        "GRANT ALL ON ALL TABLES IN SCHEMA public TO r WITH GRANT OPTION",
        "GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO r"
        + " WITH GRANT OPTION",
        "GRANT EXECUTE ON ALL ROUTINES IN SCHEMA public TO r"
        + " WITH GRANT OPTION"
    };

    /** the rights to all the tables, sequences or routines of a schema */
    public void testSchema() throws Exception {

        path = dir + "/db";

        String[][] rights = {
            { "SELECT ON ALL TABLES", "SELECT id FROM t0",
              "SELECT * FROM t1", "SELECT * FROM v" },
            { "UPDATE, DELETE ON ALL TABLES", "UPDATE t0 SET b = 2",
              "DELETE FROM t1", "UPDATE v SET b = 3" },
            { "ALL ON ALL TABLES", "SELECT id FROM t0", "SELECT * FROM v",
              "INSERT INTO t1 VALUES (5, 5, 5)", "UPDATE t0 SET b = 2",
              "DELETE FROM t1", "UPDATE v SET b = 3", "SELECT * FROM t1" },
            { "USAGE ON ALL SEQUENCES", "CALL NEXT VALUE FOR sq",
              "CALL NEXT VALUE FOR sq2" },
            { "ALL ON ALL SEQUENCES", "CALL NEXT VALUE FOR sq",
              "CALL NEXT VALUE FOR sq2" },
            { "EXECUTE ON ALL ROUTINES", "CALL fu(1)", "CALL fu(1, 2)",
              "CALL pr(9)" },
            { "ALL ON ALL ROUTINES", "CALL fu(1)", "CALL fu(1, 2)",
              "CALL pr(9)" }
        };

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            create(s, 2);
            s.execute("CREATE VIEW v AS SELECT * FROM t0");
            s.execute("CREATE SEQUENCE sq");
            s.execute("CREATE SEQUENCE sq2");
            s.execute("CREATE FUNCTION fu(i INT) RETURNS INT RETURN i");
            s.execute("CREATE FUNCTION fu(i INT, j INT) RETURNS INT"
                      + " RETURN i + j");
            s.execute("CREATE PROCEDURE pr(i INT) MODIFIES SQL DATA"
                      + " INSERT INTO t1 VALUES (i, i, i)");

            // in another schema, never granted
            s.execute("CREATE SCHEMA other");
            s.execute("CREATE TABLE other.t(i INT)");
            s.execute("CREATE FUNCTION other.fu(i INT) RETURNS INT RETURN i");

            for (String grantee : new String[]{ "r", "u", "PUBLIC" }) {
                for (String[] right : rights) {
                    String name = right[0] + ", " + grantee;

                    checkOnly(name, null, rights);

                    // not to some of the columns or rows of all tables
                    for (String sql : new String[] {
                        "SELECT(id)", "INSERT, UPDATE(b)", "REFERENCES(id)",
                        "SELECT FILTER (WHERE id > 1)",
                        "UPDATE(b) FILTER (WHERE id > 1), DELETE",
                        "USAGE", "EXECUTE"
                    }) {
                        checkSyntax(s, "GRANT " + sql
                                    + " ON ALL TABLES IN SCHEMA public TO "
                                    + grantee);
                        checkSyntax(s, "REVOKE " + sql
                                    + " ON ALL TABLES IN SCHEMA public FROM "
                                    + grantee + " RESTRICT");
                    }

                    checkSyntax(s, "GRANT SELECT ON ALL TABLES IN SCHEMA"
                                + " public FILTER (WHERE id > 1) TO "
                                + grantee);
                    checkOnly(name, null, rights);
                    s.execute("GRANT " + right[0] + " IN SCHEMA public TO "
                              + grantee);
                    checkOnly(name, right, rights);
                    s.execute("REVOKE " + right[0] + " IN SCHEMA public FROM "
                              + grantee + " RESTRICT");
                    checkOnly(name, null, rights);
                }
            }

            s.execute("SHUTDOWN IMMEDIATELY");
        }
    }

    /** the user can execute only the statements of the granted right */
    private void checkOnly(String message, String[] granted,
                           String[][] rights) throws SQLException {

        try (Connection c = connect("U"); Statement s = c.createStatement()) {
            c.setAutoCommit(false);

            for (String[] right : rights) {
                for (int i = 1; i < right.length; i++) {
                    boolean can = granted != null
                                  && Arrays.asList(granted).indexOf(right[i])
                                     > 0;

                    assertEquals(message + ": " + right[i], can,
                                 can(s, right[i]));
                    c.rollback();
                }
            }

            assertFalse(message, can(s, "SELECT * FROM other.t"));
            assertFalse(message, can(s, "CALL other.fu(1)"));
        }
    }

    /** all the rights are the same after the database is opened again */
    public void testOpen() throws Exception {

        path = dir + "/db";

        String[] expected = new String[grants.length];

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            create(s, 1);
            s.execute("CREATE TABLE \"q\"\"T\"(\"a\"\"b\" INT, c INT)");
            s.execute("CREATE VIEW v AS SELECT * FROM t0");
            s.execute("CREATE SEQUENCE sq");
            s.execute("CREATE DOMAIN dm AS INT");
            s.execute("CREATE TYPE ty AS INT");
            s.execute("CREATE FUNCTION fu(i INT) RETURNS INT RETURN i");
            s.execute("CREATE PROCEDURE pr(OUT i INT) SET i = 1");

            for (int i = 0; i < grants.length; i++) {
                s.execute("CREATE ROLE r" + i);

                for (String sql : grants[i].split("; ")) {
                    s.execute(sql.replaceAll(" r\\b", " r" + i));
                }

                expected[i] = allRights(s, i);

                assertEquals(grants[i] + ": " + expected[i],
                             grants[i].contains("REVOKE ALL"),
                             expected[i].isEmpty());
            }

            // some of the expected values
            assertEquals("DBA, TRIGGER, T0, NO; TRIGGER B; TRIGGER C;"
                         + " TRIGGER ID; ", expected[6]);
            assertEquals(expected[6], expected[8]);
            assertEquals("DBA, SELECT, T0, NO; SELECT B; ", expected[9]);
        }

        for (String end : new String[] {
            "SHUTDOWN IMMEDIATELY", "SHUTDOWN", "SHUTDOWN SCRIPT",
            "SHUTDOWN COMPACT", "SHUTDOWN"
        }) {
            try (Connection c = connect("SA");
                    Statement s = c.createStatement()) {
                for (int i = 0; i < grants.length; i++) {
                    assertEquals(grants[i] + ", before " + end, expected[i],
                                 allRights(s, i));
                }

                s.execute(end);
            }
        }
    }

    /** the rights to one of the functions with the same name */
    public void testSpecificRoutine() throws Exception {

        path = dir + "/db";

        // the statements, then the allowed calls
        String[][] tests = {
            { "GRANT EXECUTE ON SPECIFIC FUNCTION fu_1 TO r", "fu(1)" },
            { "GRANT EXECUTE ON SPECIFIC ROUTINE fu_2 TO r", "fu(1, 2)" },
            { "GRANT ALL ON SPECIFIC FUNCTION fu_2 TO r", "fu(1, 2)" },
            { "GRANT EXECUTE ON SPECIFIC FUNCTION fu_1 TO r;"
              + " GRANT EXECUTE ON SPECIFIC FUNCTION fu_3 TO r", "fu(1)",
              "fu(1, 2, 3)" },
            { "GRANT EXECUTE ON FUNCTION fu TO r", "fu(1)", "fu(1, 2)",
              "fu(1, 2, 3)" },
            { "GRANT EXECUTE ON FUNCTION fu TO r;"
              + " REVOKE EXECUTE ON SPECIFIC FUNCTION fu_2 FROM r RESTRICT",
              "fu(1)", "fu(1, 2, 3)" },
            { "GRANT EXECUTE ON FUNCTION fu TO r;"
              + " REVOKE ALL ON SPECIFIC FUNCTION fu_1 FROM r RESTRICT;"
              + " REVOKE EXECUTE ON SPECIFIC FUNCTION fu_3 FROM r RESTRICT",
              "fu(1, 2)" },
            { "GRANT EXECUTE ON SPECIFIC FUNCTION fu_1 TO r;"
              + " REVOKE EXECUTE ON SPECIFIC FUNCTION fu_2 FROM r RESTRICT",
              "fu(1)" },
            { "GRANT EXECUTE ON SPECIFIC FUNCTION fu_1 TO r;"
              + " REVOKE EXECUTE ON FUNCTION fu FROM r RESTRICT" },
            { "GRANT EXECUTE ON SPECIFIC PROCEDURE pr_1 TO r", "pr(1)" },
            { "GRANT EXECUTE ON SPECIFIC PROCEDURE pr_2 TO r", "pr(1, 2)" },
            { "GRANT EXECUTE ON PROCEDURE pr TO r;"
              + " REVOKE EXECUTE ON SPECIFIC PROCEDURE pr_2 FROM r RESTRICT",
              "pr(1)" },
            { "GRANT EXECUTE ON ALL ROUTINES IN SCHEMA public TO r;"
              + " REVOKE EXECUTE ON SPECIFIC ROUTINE pr_2 FROM r RESTRICT;"
              + " REVOKE EXECUTE ON SPECIFIC FUNCTION fu_1 FROM r RESTRICT",
              "fu(1, 2)", "fu(1, 2, 3)", "pr(1)" },

            // a function created later
            { "DROP SPECIFIC FUNCTION fu_2;"
              + " GRANT EXECUTE ON FUNCTION fu TO r;"
              + " CREATE FUNCTION fu(i INT, j INT) RETURNS INT SPECIFIC fu_2"
              + " RETURN i + j", "fu(1)", "fu(1, 2, 3)" },
            { "GRANT EXECUTE ON FUNCTION fu TO r;"
              + " DROP SPECIFIC FUNCTION fu_2;"
              + " CREATE FUNCTION fu(i INT, j INT) RETURNS INT SPECIFIC fu_2"
              + " RETURN i + j", "fu(1)", "fu(1, 2, 3)" }
        };
        String[] calls = {
            "fu(1)", "fu(1, 2)", "fu(1, 2, 3)", "pr(1)", "pr(1, 2)"
        };

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            create(s, 0);
            s.execute("CREATE TABLE t(i INT)");
            s.execute("CREATE FUNCTION fu(i INT) RETURNS INT SPECIFIC fu_1"
                      + " RETURN i");
            s.execute("CREATE FUNCTION fu(i INT, j INT) RETURNS INT"
                      + " SPECIFIC fu_2 RETURN i + j");
            s.execute("CREATE FUNCTION fu(i INT, j INT, k INT) RETURNS INT"
                      + " SPECIFIC fu_3 RETURN i + j + k");
            s.execute("CREATE PROCEDURE pr(i INT) SPECIFIC pr_1"
                      + " MODIFIES SQL DATA INSERT INTO t VALUES (i)");
            s.execute("CREATE PROCEDURE pr(i INT, j INT) SPECIFIC pr_2"
                      + " MODIFIES SQL DATA INSERT INTO t VALUES (i + j)");
        }

        for (String grantee : new String[]{ "r", "u", "PUBLIC" }) {
            for (String[] test : tests) {
                try (Connection c = connect("SA");
                        Statement s = c.createStatement()) {
                    for (String sql : test[0].split("; ")) {
                        s.execute(sql.replaceAll(" r\\b", ' ' + grantee));
                    }
                }

                for (String end : new String[] {
                    "CHECKPOINT", "SHUTDOWN", "SHUTDOWN IMMEDIATELY"
                }) {
                    try (Connection cu = connect("U");
                            Statement su = cu.createStatement()) {
                        for (String call : calls) {
                            assertEquals(test[0] + ", " + grantee + ", "
                                         + call + ", before " + end,
                                         Arrays.asList(test).indexOf(call) > 0,
                                         can(su, "CALL " + call));
                        }
                    }

                    try (Connection c = connect("SA");
                            Statement s = c.createStatement()) {
                        s.execute(end);
                    }
                }

                try (Connection c = connect("SA");
                        Statement s = c.createStatement()) {
                    s.execute("REVOKE EXECUTE ON ALL ROUTINES IN SCHEMA public"
                              + " FROM " + grantee + " RESTRICT");
                }
            }
        }
    }

    /** the grant option for functions and procedures */
    public void testRoutineGrantOption() throws Exception {

        path = dir + "/db";

        // granted to the role of the user, passed on by the user, allowed
        String[][] rights = {
            { "FUNCTION fu", "FUNCTION fu", "fu(1)", "fu(1, 2)" },
            { "FUNCTION fu", "ROUTINE fu", "fu(1)", "fu(1, 2)" },
            { "SPECIFIC FUNCTION fu_1", "SPECIFIC FUNCTION fu_1", "fu(1)" },
            { "SPECIFIC FUNCTION fu_1", "FUNCTION fu", "fu(1)" },
            { "FUNCTION fu", "SPECIFIC FUNCTION fu_2", "fu(1, 2)" },
            { "SPECIFIC FUNCTION fu_1", "SPECIFIC FUNCTION fu_2" },
            { "SPECIFIC FUNCTION fu_1", "PROCEDURE pr" },
            { "PROCEDURE pr", "PROCEDURE pr", "pr()" },
            { "ALL ROUTINES IN SCHEMA public", "FUNCTION fu", "fu(1)",
              "fu(1, 2)" },
            { "ALL ROUTINES IN SCHEMA public", "SPECIFIC FUNCTION fu_2",
              "fu(1, 2)" },
            { "ALL ROUTINES IN SCHEMA public", "PROCEDURE pr", "pr()" },

            // only by the owner of the schema
            { "ALL ROUTINES IN SCHEMA public",
              "ALL ROUTINES IN SCHEMA public" }
        };
        String[] calls = { "fu(1)", "fu(1, 2)", "pr()" };

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            create(s, 0);
            s.execute("CREATE USER w PASSWORD ''");
            s.execute("CREATE FUNCTION fu(i INT) RETURNS INT SPECIFIC fu_1"
                      + " RETURN i");
            s.execute("CREATE FUNCTION fu(i INT, j INT) RETURNS INT"
                      + " SPECIFIC fu_2 RETURN i + j");
            s.execute("CREATE TABLE t(i INT)");
            s.execute("CREATE PROCEDURE pr() MODIFIES SQL DATA"
                      + " INSERT INTO t VALUES (1)");

            for (String[] right : rights) {
                String message = right[0] + ", " + right[1];

                // without the option, then with the option
                for (int i = 0; i < 2; i++) {
                    s.execute("GRANT EXECUTE ON " + right[0] + " TO r"
                              + (i == 0 ? "" : " WITH GRANT OPTION"));

                    try (Connection cu = connect("U");
                            Statement su = cu.createStatement()) {
                        su.execute("GRANT EXECUTE ON " + right[1] + " TO w");

                        // for one routine there is only a warning
                        assertEquals(message, i == 1 && right.length > 2,
                                     su.getWarnings() == null);
                    } catch (SQLException e) {

                        // no right at all, or no right to pass on
                        assertTrue(message + ' ' + e, i == 0
                                   || right.length == 2);
                        assertTrue(message + ' ' + e,
                                   e.getSQLState().equals("0L000")
                                   || e.getSQLState().equals("42501"));
                    }

                    try (Connection cw = connect("W");
                            Statement sw = cw.createStatement()) {
                        for (String call : calls) {
                            assertEquals(message + ", " + call,
                                         i == 1 && Arrays.asList(right)
                                         .indexOf(call) > 0,
                                         can(sw, "CALL " + call));
                        }
                    }
                }

                s.execute("DROP USER w");
                s.execute("CREATE USER w PASSWORD ''");
                s.execute("REVOKE EXECUTE ON " + right[0]
                          + " FROM r RESTRICT");
            }
        }
    }

    /** a user finds the routines that the user can execute */
    public void testRoutineMetaData() throws Exception {

        path = dir + "/db";

        String[][] tests = {
            { "", "" }, { "SPECIFIC FUNCTION fu_1", "FU_1 A" },
            { "SPECIFIC FUNCTION fu_2", "FU_2 B, FU_2 C" },
            { "FUNCTION fu", "FU_1 A, FU_2 B, FU_2 C" },
            { "PROCEDURE pr", "PR_1 D" },
            { "ALL ROUTINES IN SCHEMA public",
              "FU_1 A, FU_2 B, FU_2 C, PR_1 D" }
        };

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            create(s, 0);
            s.execute("CREATE FUNCTION fu(a INT) RETURNS INT SPECIFIC fu_1"
                      + " RETURN a");
            s.execute("CREATE FUNCTION fu(b INT, c INT) RETURNS INT"
                      + " SPECIFIC fu_2 RETURN b + c");
            s.execute("CREATE PROCEDURE pr(OUT d INT) SPECIFIC pr_1"
                      + " SET d = 1");
            s.execute("COMMENT ON ROUTINE pr IS 'text'");

            for (String[] test : tests) {
                if (!test[0].isEmpty()) {
                    s.execute("GRANT EXECUTE ON " + test[0] + " TO r");
                }

                TreeSet<String> names = new TreeSet<>();

                for (String name : test[1].split(", ")) {
                    names.add(name.split(" ")[0]);
                }

                String routines = String.join(", ", names);

                try (Connection cu = connect("U");
                        Statement su = cu.createStatement()) {
                    DatabaseMetaData meta = cu.getMetaData();

                    assertEquals(test[0], routines.replaceAll("(, )?PR_1", ""),
                                 list(meta.getFunctions(null, null, "%"),
                                      "SPECIFIC_NAME"));
                    assertEquals(test[0], routines.replaceAll("FU_.(, )?", ""),
                                 list(meta.getProcedures(null, null, "%"),
                                      "SPECIFIC_NAME"));
                    assertEquals(test[0], test[1].replaceAll("(, )?PR_1.*", ""),
                                 list(meta.getFunctionColumns(null, null, "%",
                                     "%"), "SPECIFIC_NAME", "COLUMN_NAME"));
                    assertEquals(test[0], test[1],
                                 list(su.executeQuery(
                                     "SELECT * FROM"
                                     + " INFORMATION_SCHEMA.PARAMETERS"),
                                      "SPECIFIC_NAME", "PARAMETER_NAME"));
                    assertEquals(test[0], routines,
                                 list(su.executeQuery(
                                     "SELECT * FROM"
                                     + " INFORMATION_SCHEMA.ROUTINES"),
                                      "SPECIFIC_NAME"));
                    assertEquals(test[0], routines.contains("PR_1") ? "PR" : "",
                                 list(su.executeQuery(
                                     "SELECT * FROM"
                                     + " INFORMATION_SCHEMA.SYSTEM_COMMENTS"),
                                      "OBJECT_NAME"));
                }

                if (!test[0].isEmpty()) {
                    s.execute("REVOKE EXECUTE ON " + test[0]
                              + " FROM r RESTRICT");
                }
            }
        }
    }

    /** a user finds the keys with all columns that the user can access */
    public void testKeyMetaData() throws Exception {

        path = dir + "/db";

        // the rights, then the names of the constraints
        String[][] tests = {
            { "" }, { "SELECT(b)" }, { "SELECT(id)", "PK" },
            { "SELECT(c)", "FK" }, { "SELECT(b, c)", "FK", "UQ" },
            { "SELECT(b), INSERT(c)", "FK", "UQ" },
            { "UPDATE(c), REFERENCES(b), INSERT(id)", "FK", "PK", "UQ" },
            { "REFERENCES(b)" }, { "SELECT", "FK", "PK", "UQ" },
            { "SELECT(b), UPDATE", "FK", "PK", "UQ" },
            { "SELECT(d, b)" }, { "SELECT(d), INSERT(id)", "PK" },
            { "DELETE", "FK", "PK", "UQ" }, { "ALL", "FK", "PK", "UQ" }
        };

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            create(s, 1);
            s.execute("CREATE TABLE k(d INT, id INT CONSTRAINT pk PRIMARY KEY,"
                      + " b INT, c INT, CONSTRAINT uq UNIQUE(b, c),"
                      + " CONSTRAINT fk FOREIGN KEY (c) REFERENCES t0)");

            for (String[] test : tests) {
                if (!test[0].isEmpty()) {
                    s.execute("GRANT " + test[0] + " ON k TO r");
                }

                String expected = String.join(
                    ", ", Arrays.copyOfRange(test, 1, test.length));

                try (Connection cu = connect("U");
                        Statement su = cu.createStatement()) {
                    for (String view : new String[] {
                        "KEY_COLUMN_USAGE", "SYSTEM_KEY_INDEX_USAGE"
                    }) {
                        assertEquals(test[0] + ", " + view, expected,
                                     list(su.executeQuery(
                                         "SELECT * FROM INFORMATION_SCHEMA."
                                         + view), "CONSTRAINT_NAME"));
                    }
                }

                s.execute("REVOKE ALL ON k FROM r RESTRICT");
            }
        }
    }

    private static void checkSyntax(Statement s, String sql) {

        try {
            s.execute(sql);
            fail(sql);
        } catch (SQLException e) {
            assertEquals(sql + ": " + e, "42581", e.getSQLState());
        }
    }

    private static String list(ResultSet rs,
                               String... columns) throws SQLException {

        TreeSet<String> set = new TreeSet<>();

        while (rs.next()) {
            StringBuilder sb = new StringBuilder();

            for (String column : columns) {
                sb.append(' ').append(rs.getString(column));
            }

            set.add(sb.substring(1));
        }

        return String.join(", ", set);
    }

    /** the rights granted by the owner and by other users */
    public void testRevokeByGrantor() throws Exception {

        path = dir + "/db";

        // the steps of the administrator, of the owner and of two users, a
        // minus when refused, then the rights of the role that remain
        String[][] tests = {
            { "U: GRANT SELECT", "U SELECT" },
            { "U: GRANT SELECT; U: REVOKE SELECT", "" },
            { "U: GRANT SELECT; U: REVOKE SELECT; -U: REVOKE SELECT", "" },
            { "-U: REVOKE SELECT", "" }, { "-X: REVOKE SELECT", "" },
            { "O: GRANT SELECT; -U: REVOKE SELECT", "O SELECT" },
            { "O: GRANT SELECT; U: GRANT SELECT; U: REVOKE SELECT",
              "O SELECT" },
            { "U: GRANT SELECT; O: GRANT SELECT; U: REVOKE SELECT",
              "O SELECT" },
            { "U: GRANT SELECT; V: GRANT SELECT; U: REVOKE SELECT",
              "V SELECT" },
            { "U: GRANT SELECT; V: GRANT SELECT; V: REVOKE SELECT",
              "U SELECT" },
            { "U: GRANT SELECT; -X: REVOKE SELECT", "U SELECT" },

            // those of all by the owner
            { "U: GRANT SELECT; O: REVOKE SELECT", "" },
            { "U: GRANT SELECT; SA: REVOKE SELECT", "" },
            { "U: GRANT SELECT; V: GRANT SELECT; O: GRANT SELECT;"
              + " SA: REVOKE SELECT", "" },
            { "O: GRANT SELECT; U: GRANT SELECT; V: GRANT SELECT;"
              + " O: REVOKE SELECT", "" },
            { "V: GRANT SELECT; U: GRANT SELECT; SA: GRANT UPDATE;"
              + " SA: REVOKE SELECT", "O UPDATE" },
            { "SA: GRANT UPDATE; U: GRANT SELECT; SA: REVOKE SELECT",
              "O UPDATE" },
            { "SA: GRANT UPDATE; U: GRANT SELECT; SA: REVOKE UPDATE",
              "U SELECT" },
            { "U: GRANT SELECT, DELETE; SA: GRANT ALL; U: REVOKE DELETE;"
              + " SA: REVOKE ALL", "" },
            { "U: GRANT SELECT, DELETE; V: GRANT DELETE; U: REVOKE DELETE",
              "U SELECT, V DELETE" },
            { "U: GRANT SELECT(b), DELETE; O: GRANT SELECT(id);"
              + " SA: REVOKE SELECT(b)", "O SELECT, U DELETE" },
            { "U: GRANT SELECT, DELETE; U: REVOKE ALL", "" }
        };

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            for (String name : new String[]{ "u", "v", "x", "o", "w" }) {
                s.execute("CREATE USER " + name + " PASSWORD ''");
            }

            s.execute("CREATE SCHEMA sx AUTHORIZATION o");
            s.execute("CREATE TABLE sx.t(id INT, b INT)");
            s.execute("GRANT SELECT, DELETE ON sx.t TO u WITH GRANT OPTION");
            s.execute("GRANT SELECT, DELETE ON sx.t TO v WITH GRANT OPTION");
            s.execute("GRANT SELECT, DELETE ON sx.t TO x");

            for (String[] test : tests) {
                for (String step : test[0].split("; ")) {
                    boolean  refused = step.startsWith("-");
                    String[] parts   = step.substring(refused ? 1 : 0)
                                       .split(": ");
                    String sql = parts[1] + " ON sx.t"
                                 + (parts[1].startsWith("GRANT") ? " TO w"
                                    : " FROM w RESTRICT");

                    try (Connection cu = connect(parts[0]);
                            Statement su = cu.createStatement()) {
                        su.execute(sql);
                        assertFalse(test[0] + ", " + step, refused);
                        assertNull(test[0] + ", " + step, su.getWarnings());
                    } catch (SQLException e) {
                        assertTrue(test[0] + ", " + step + ' ' + e, refused);
                        assertEquals("42501", e.getSQLState());
                    }
                }

                try (Connection cw = connect("W");
                        Statement sw = cw.createStatement()) {
                    assertEquals(test[0], test[1],
                                 list(sw.executeQuery(
                                     "SELECT DISTINCT grantor, privilege_type"
                                     + " FROM"
                                     + " INFORMATION_SCHEMA.TABLE_PRIVILEGES"
                                     + " WHERE grantee = 'W'"), "GRANTOR",
                                     "PRIVILEGE_TYPE"));
                    assertEquals(test[0], test[1].contains("SELECT"),
                                 can(sw, "SELECT id FROM sx.t")
                                 || can(sw, "SELECT b FROM sx.t"));
                    assertEquals(test[0], test[1].contains("DELETE"),
                                 can(sw, "DELETE FROM sx.t"));
                    assertEquals(test[0], test[1].contains("UPDATE"),
                                 can(sw, "UPDATE sx.t SET b = 1"));
                }

                s.execute("REVOKE ALL ON sx.t FROM w RESTRICT");
            }

            // some of the functions with the same name
            s.execute("CREATE FUNCTION sx.fu(i INT) RETURNS INT SPECIFIC fu_1"
                      + " RETURN i");
            s.execute("CREATE FUNCTION sx.fu(i INT, j INT) RETURNS INT"
                      + " SPECIFIC fu_2 RETURN i + j");
            s.execute("GRANT EXECUTE ON SPECIFIC FUNCTION sx.fu_1 TO u"
                      + " WITH GRANT OPTION");
            s.execute("GRANT EXECUTE ON SPECIFIC FUNCTION sx.fu_2 TO w");

            try (Connection cu = connect("U");
                    Statement su = cu.createStatement();
                    Connection cw = connect("W");
                    Statement sw = cw.createStatement()) {
                assertFalse(can(su, "REVOKE EXECUTE ON FUNCTION sx.fu FROM w"
                                    + " RESTRICT"));
                su.execute("GRANT EXECUTE ON FUNCTION sx.fu TO w");
                assertTrue(can(sw, "CALL sx.fu(1)"));
                assertTrue(can(sw, "CALL sx.fu(1, 2)"));
                su.execute("REVOKE EXECUTE ON FUNCTION sx.fu FROM w RESTRICT");
                assertFalse(can(sw, "CALL sx.fu(1)"));
                assertTrue(can(sw, "CALL sx.fu(1, 2)"));
                s.execute("REVOKE EXECUTE ON FUNCTION sx.fu FROM w RESTRICT");
                assertFalse(can(sw, "CALL sx.fu(1, 2)"));
            }
        }
    }

    /** the rights given to a dropped role or user are gone for the grantor */
    public void testDropGrantee() throws Exception {

        path = dir + "/db";

        String[] objects = {
            "SELECT ON t0", "ALL ON t1", "UPDATE(b), DELETE ON t2",
            "USAGE ON SEQUENCE sq", "USAGE ON DOMAIN dm",
            "EXECUTE ON FUNCTION fu"
        };

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            create(s, 3);
            s.execute("CREATE SEQUENCE sq");
            s.execute("CREATE DOMAIN dm AS INT");
            s.execute("CREATE FUNCTION fu(i INT) RETURNS INT RETURN i");

            for (String object : objects) {
                s.execute("GRANT " + object + " TO u WITH GRANT OPTION");
            }

            // the last ones are not dropped
            String[] grantees = {
                "ROLE q", "USER w PASSWORD ''", "ROLE q2",
                "USER w2 PASSWORD ''"
            };

            for (String grantee : grantees) {
                s.execute("CREATE " + grantee);
            }

            try (Connection cu = connect("U");
                    Statement su = cu.createStatement()) {
                assertEquals("", granted(su));

                String other = "";

                for (int i = grantees.length - 1; i >= 0; i--) {
                    String name = grantees[i].split(" ")[1];

                    for (String object : objects) {
                        su.execute("GRANT " + object + " TO " + name);
                        su.execute("GRANT " + object + " TO " + name);
                    }

                    if (i == 2) {
                        other = granted(su);
                    }
                }

                assertEquals(granted(su), 2 * other.split("\n").length,
                             granted(su).split("\n").length);

                for (String grantee : new String[]{ "ROLE q", "USER w" }) {
                    String line = '\n' + grantee.split(" ")[1].toUpperCase()
                                  + ' ';

                    assertTrue(('\n' + granted(su)).contains(line));
                    s.execute("DROP " + grantee);
                    assertFalse(('\n' + granted(su)).contains(line));
                }

                assertEquals(other, granted(su));

                // new ones with the same names have no rights
                s.execute("CREATE ROLE q");
                s.execute("CREATE USER w PASSWORD ''");
                assertEquals(other, granted(su));

                // the objects and the grantor can be dropped
                s.execute("DROP TABLE t0");
                assertFalse(granted(su).contains("T0"));
            }

            s.execute("DROP USER u");
            s.execute("DROP ROLE q2");
            s.execute("DROP USER w2");
            s.execute("DROP TABLE t1");
            s.execute("DROP SEQUENCE sq");
        }
    }

    /** the rights given by the user to others */
    private static String granted(Statement s) throws SQLException {

        TreeSet<String> set = new TreeSet<>();

        try (ResultSet rs = s.executeQuery(
                "SELECT grantee || ' ' || TRIM(privilege_type) || ' '"
                + " || table_name FROM INFORMATION_SCHEMA.TABLE_PRIVILEGES"
                + " WHERE grantor = 'U'"
                + " UNION SELECT grantee || ' ' || object_name"
                + " FROM INFORMATION_SCHEMA.USAGE_PRIVILEGES"
                + " WHERE grantor = 'U'"
                + " UNION SELECT grantee || ' ' || TRIM(privilege_type)"
                + " || ' ' || column_name"
                + " FROM INFORMATION_SCHEMA.COLUMN_PRIVILEGES"
                + " WHERE grantor = 'U'"
                + " UNION SELECT grantee || ' ' || routine_name"
                + " FROM INFORMATION_SCHEMA.ROUTINE_PRIVILEGES"
                + " WHERE grantor = 'U'")) {
            while (rs.next()) {
                set.add(rs.getString(1));
            }
        }

        return String.join("\n", set);
    }

    /** a user can pass on the rights after the database is opened again */
    public void testGrantOption() throws Exception {

        path = dir + "/db";

        // granted to the role of the user, passed on by the user
        String[][] rights = {
            { "SELECT", "SELECT", "SELECT(id)", "-SELECT, DELETE", "-DELETE",
              "-ALL" },
            { "SELECT(id, b), DELETE", "SELECT(b)", "DELETE, SELECT(id)",
              "-SELECT", "-SELECT(c)", "-UPDATE(id)" },
            { "ALL", "ALL", "INSERT", "REFERENCES(b), TRIGGER" },
            { "SELECT FILTER(WHERE id > 1), UPDATE(b) FILTER(WHERE id > 2)",
              "SELECT FILTER(WHERE id > 1)", "SELECT(c) FILTER(WHERE id > 1)",
              "UPDATE(b) FILTER(WHERE id > 2)", "-SELECT",
              "-SELECT FILTER(WHERE id > 0)", "-UPDATE(b)",
              "-UPDATE FILTER(WHERE id > 2)" }
        };

        try (Connection c = connect("SA"); Statement s = c.createStatement()) {
            create(s, rights.length);

            for (int i = 0; i < rights.length; i++) {
                s.execute("GRANT INSERT(c), UPDATE(c), DELETE ON t" + i
                          + " TO r");
                s.execute("GRANT " + rights[i][0] + " ON t" + i
                          + " TO r WITH GRANT OPTION");
            }
        }

        for (String end : new String[] {
            "CHECKPOINT", "SHUTDOWN IMMEDIATELY", "SHUTDOWN",
            "SHUTDOWN SCRIPT", "SHUTDOWN COMPACT", "SHUTDOWN"
        }) {
            for (int i = 0; i < rights.length; i++) {
                for (int j = 1; j < rights[i].length; j++) {
                    String  sql     = rights[i][j];
                    boolean allowed = !sql.startsWith("-");

                    if (!allowed) {
                        sql = sql.substring(1);
                    }

                    String message = sql + " of " + rights[i][0] + ", before "
                                     + end;

                    try (Connection c = connect("SA");
                            Statement s = c.createStatement()) {
                        s.execute("CREATE ROLE q");
                    }

                    try (Connection c = connect("U");
                            Statement s = c.createStatement()) {
                        s.execute("GRANT " + sql + " ON t" + i + " TO q");

                        // a right that cannot be granted is only a warning
                        assertEquals(message, allowed,
                                     s.getWarnings() == null);

                        try (ResultSet rs = s.executeQuery(
                                "SELECT COUNT(*) FROM"
                                + " INFORMATION_SCHEMA.TABLE_PRIVILEGES"
                                + " WHERE grantee = 'Q' AND grantor = 'U'"
                                + " AND is_grantable = 'NO'")) {
                            rs.next();
                            assertEquals(message, allowed, rs.getInt(1) > 0);
                        }
                    }

                    try (Connection c = connect("SA");
                            Statement s = c.createStatement()) {
                        s.execute("DROP ROLE q");
                    }
                }
            }

            try (Connection c = connect("SA");
                    Statement s = c.createStatement()) {
                s.execute(end);
            }
        }
    }

    private static String allRights(Statement s, int i) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery(
                "SELECT a FROM ("
                + "SELECT 1, grantor || ', ' || TRIM(privilege_type) || ', '"
                + " || table_name || ', ' || is_grantable, grantee"
                + " FROM INFORMATION_SCHEMA.TABLE_PRIVILEGES"
                + " UNION SELECT 2, TRIM(privilege_type) || ' ' || column_name"
                + " || RTRIM(CASEWHEN(is_grantable = 'YES', ' OPTION', '')),"
                + " grantee"
                + " FROM INFORMATION_SCHEMA.COLUMN_PRIVILEGES"
                + " UNION SELECT 3, grantor || ', ' || object_type || ', '"
                + " || object_name || ', ' || is_grantable, grantee"
                + " FROM INFORMATION_SCHEMA.USAGE_PRIVILEGES"
                + " UNION SELECT 4, grantor || ', ' || routine_name || ', '"
                + " || is_grantable, grantee"
                + " FROM INFORMATION_SCHEMA.ROUTINE_PRIVILEGES)"
                + " AS p(n, a, b) WHERE b = 'R" + i + "' ORDER BY n, a")) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append("; ");
            }
        }

        return sb.toString();
    }

    /** the rights now and after the database is opened again */
    private void check(String[] messages, String change, String table,
                       String[] expected) throws SQLException {

        for (String end : new String[] {
            "CHECKPOINT", "SHUTDOWN IMMEDIATELY", "SHUTDOWN",
            "SHUTDOWN SCRIPT", "SHUTDOWN IMMEDIATELY"
        }) {
            try (Connection c = connect("SA");
                    Statement s = c.createStatement()) {
                for (int i = 0; i < expected.length; i++) {
                    String message = messages[i] + ", " + change + ", before "
                                     + end;

                    assertEquals(message, expected[i], rights(s, table + i));
                    checkAccess(message, table + i, expected[i]);
                }

                s.execute(end);
            }

            // an error is only logged
            assertFalse(change + ", " + end,
                        new File(path + ".script.new").exists());
        }
    }

    /** the statements of the user with the role */
    private void checkAccess(String message, String table,
                             String expected) throws SQLException {

        try (Connection c = connect("U"); Statement s = c.createStatement()) {
            c.setAutoCommit(false);

            for (String name : new String[]{ "ID", "B", "C", "D" }) {
                assertEquals(message + ", select " + name,
                             expected.contains("SELECT " + name),
                             can(s, "SELECT " + name + " FROM " + table));
                assertEquals(message + ", update " + name,
                             expected.contains("UPDATE " + name),
                             can(s, "UPDATE " + table + " SET " + name
                                 + " = 7"));
                c.rollback();
            }

        }
    }

    private static boolean can(Statement s, String sql) {

        try {
            s.execute(sql);

            return true;
        } catch (SQLException e) {
            assertEquals(sql + ": " + e, "42501", e.getSQLState());

            return false;
        }
    }

    private static void create(Statement s, int tables) throws SQLException {

        for (int i = 0; i < tables; i++) {
            s.execute("CREATE TABLE t" + i
                      + "(id INT PRIMARY KEY, b INT, c INT)");
            s.execute("INSERT INTO t" + i + " VALUES (1, 1, 1)");
        }

        s.execute("CREATE ROLE r");
        s.execute("CREATE USER u PASSWORD ''");
        s.execute("GRANT r TO u");
    }

    /** the rights of the role to each column, DELETE has no columns */
    private static String rights(Statement s,
                                 String table) throws SQLException {

        TreeSet<String> set = new TreeSet<>();

        try (ResultSet rs = s.executeQuery(
                "SELECT privilege_type || ' ' || column_name"
                + " FROM INFORMATION_SCHEMA.COLUMN_PRIVILEGES"
                + " WHERE grantee = 'R' AND privilege_type <> 'DELETE'"
                + " AND table_name = '" + table.toUpperCase() + "'")) {
            while (rs.next()) {
                set.add(rs.getString(1));
            }
        }

        return set.toString();
    }

    private Connection connect(String user) throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:file:" + path, user,
                                           "");
    }

    private static void delete(File file) {

        File[] files = file.listFiles();

        if (files != null) {
            for (File f : files) {
                delete(f);
            }
        }

        file.delete();
    }
}
