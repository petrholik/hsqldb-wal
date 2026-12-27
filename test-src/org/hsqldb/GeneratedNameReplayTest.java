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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * Statements with generated names of constraints, such as SYS_FK_10094: after
 * a crash, the replay of the log has other numbers in these names, but it must
 * change the same constraint and go on with the rest of the log.
 */
@ForSubject(LoggedNames.class)
public class GeneratedNameReplayTest extends TestCase {

    private static final String key =
        ";crypt_key=604a6105889da65326bf35790a923932;crypt_type=AES";

    /** All kinds of constraints, some of them twice, two with own names */
    private static final String definition =
        "(ID INT PRIMARY KEY, U INT UNIQUE,"
        + " N INT NOT NULL CHECK (N IS NOT NULL), A INT, B INT,"
        + " C INT CHECK (C > 0) CHECK (C > 0) CHECK (C < 100),"
        + " D INT CONSTRAINT OWN_@ CHECK (D <> 5), E INT NOT NULL,"
        + " R INT REFERENCES M1, S INT, UNIQUE (A, B), UNIQUE (C, A),"
        + " FOREIGN KEY (R) REFERENCES M2, FOREIGN KEY (S) REFERENCES @,"
        + " CONSTRAINT NN_@ CHECK (E IS NOT NULL),"
        + " FOREIGN KEY (A, B) REFERENCES M3, CHECK (A < B OR A > B + 10))";
    private static final int constraintCount = 17;

    private File       dir;
    private String     properties = "";
    private Connection c;
    private Connection other;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-names").toFile();
    }

    protected void tearDown() throws Exception {

        try (Statement s = c.createStatement()) {
            s.execute("SHUTDOWN");
        } catch (SQLException e) {}

        for (File file : dir.listFiles()) {
            file.delete();
        }

        dir.delete();
        super.tearDown();
    }

    public void testDropMemory() throws Exception {
        checkEveryConstraint("MEMORY",
                             "ALTER TABLE @ DROP CONSTRAINT # CASCADE");
    }

    public void testDropCached() throws Exception {
        checkEveryConstraint("CACHED",
                             "ALTER TABLE @ DROP CONSTRAINT # CASCADE");
    }

    public void testDropTemporary() throws Exception {
        checkEveryConstraint("GLOBAL TEMPORARY",
                             "ALTER TABLE @ DROP CONSTRAINT # RESTRICT");
    }

    public void testRename() throws Exception {
        checkEveryConstraint("MEMORY", "ALTER CONSTRAINT # RENAME TO NEW_@");
    }

    public void testDropEncrypted() throws Exception {

        properties = key;

        checkEveryConstraint("CACHED",
                             "ALTER TABLE @ DROP CONSTRAINT # CASCADE");
    }

    public void testRenameEncrypted() throws Exception {

        properties = key;

        checkEveryConstraint("MEMORY", "ALTER CONSTRAINT # RENAME TO NEW_@");
    }

    /**
     * Each constraint is changed in a table of its own: in tables of the
     * .script, of a closed database, and of the log.
     */
    private void checkEveryConstraint(String type, String sql)
    throws Exception {

        boolean isTemp = type.contains("TEMP");

        open();
        createMainTables();

        for (int i = 0; i < constraintCount; i++) {
            create(type, "CLOSED" + i);
        }

        execute("DROP TABLE JUNK");
        execute("SHUTDOWN");
        open();

        for (int i = 0; i < constraintCount; i++) {
            create(type, "SAVED" + i);
        }

        execute("CREATE TABLE JUNK(ID INT PRIMARY KEY, A INT UNIQUE)");
        execute("DROP TABLE JUNK");
        execute("CHECKPOINT");

        for (int i = 0; i < constraintCount; i++) {
            refuse("CREATE TABLE NOT_CREATED(A INT UNIQUE, B INT UNIQUE,"
                 + " C INT REFERENCES NO_TABLE)");
            create(type, "LOGGED" + i);
        }

        assertEquals(constraintCount, getNames("CLOSED0").size());

        for (int i = 0; i < constraintCount; i++) {
            for (String prefix : new String[]{ "LOGGED", "CLOSED", "SAVED" }) {
                String table = prefix + i;

                try (PreparedStatement ps = other.prepareStatement(
                        "CREATE TABLE NOT_EXECUTED(A INT UNIQUE)")) {
                    execute(sql.replace("@", table)
                               .replace("#", getName(table, i)));
                }

                if (!isTemp) {
                    execute("INSERT INTO " + table + "(ID, N, E) VALUES (1, 1, "
                            + i + ")");
                }
            }
        }

        crash();

        // once more, the next one
        for (int i = 0; i < constraintCount; i++) {
            String table = "SAVED" + i;
            String name  = getName(table, (i + 1) % (constraintCount - 1));

            if (name.startsWith("SYS_")) {
                execute("ALTER TABLE " + table + " DROP CONSTRAINT " + name
                        + " CASCADE");
            }
        }

        crash();
        execute("SHUTDOWN");
        open();
    }

    /**
     * The constraints that are left still work, and only they.
     */
    public void testOnlyTheDroppedConstraint() throws Exception {

        open();
        execute("CREATE TABLE JUNK(ID INT PRIMARY KEY, A INT UNIQUE)");
        execute("CREATE TABLE T(ID INT PRIMARY KEY, A INT CHECK (A > 0),"
                + " B INT CHECK (B > 0), C INT CHECK (C > 0))");
        execute("DROP TABLE JUNK");
        execute("CHECKPOINT");

        // with the numbers of the replay, this would be another one
        execute("ALTER TABLE T DROP CONSTRAINT " + getName("T", 2));
        crash();
        execute("INSERT INTO T VALUES (1, 1, -1, 1)");
        refuse("INSERT INTO T VALUES (2, -1, 1, 1)");
        refuse("INSERT INTO T VALUES (2, 1, 1, -1)");
        refuse("INSERT INTO T VALUES (1, 1, 1, 1)");
    }

    /**
     * NOT NULL twice: the column is nullable after both are dropped.
     */
    public void testNotNullTwice() throws Exception {

        open();
        execute("CREATE TABLE T(ID INT, N INT NOT NULL CHECK (N IS NOT NULL),"
                + " CHECK (N IS NOT NULL))");
        execute("SHUTDOWN");
        open();
        assertEquals(3, getNames("T").size());
        execute("ALTER TABLE T DROP CONSTRAINT " + getName("T", 1));
        crash();
        refuse("INSERT INTO T VALUES (1, NULL)");
        execute("ALTER TABLE T DROP CONSTRAINT " + getName("T", 0));
        crash();
        refuse("INSERT INTO T VALUES (1, NULL)");
        execute("ALTER TABLE T DROP CONSTRAINT " + getName("T", 0));
        execute("INSERT INTO T VALUES (1, NULL)");
        crash();
        execute("INSERT INTO T VALUES (2, NULL)");
    }

    /**
     * The .script has the foreign keys to later tables after the others.
     */
    public void testForeignKeysToLaterTables() throws Exception {

        for (int i = 0; i < 6; i++) {
            open();
            execute("DROP SCHEMA PUBLIC CASCADE");
            execute("CREATE TABLE JUNK(ID INT PRIMARY KEY, A INT UNIQUE)");
            execute("CREATE TABLE M1(ID INT PRIMARY KEY, X INT UNIQUE)");
            execute("CREATE TABLE T(A INT, B INT, X INT)");
            execute("CREATE TABLE M2(ID INT PRIMARY KEY, X INT UNIQUE)");
            execute("CREATE TABLE M3(ID INT PRIMARY KEY)");
            execute("ALTER TABLE T ADD FOREIGN KEY (A) REFERENCES M3");
            execute("ALTER TABLE T ADD FOREIGN KEY (A) REFERENCES M1");
            execute("ALTER TABLE T ADD FOREIGN KEY (A) REFERENCES M2");
            execute("ALTER TABLE T ADD FOREIGN KEY (A) REFERENCES M1(X)");
            execute("ALTER TABLE T ADD FOREIGN KEY (A) REFERENCES M2(X)");
            execute("ALTER TABLE T ADD FOREIGN KEY (B) REFERENCES M2");
            execute("DROP TABLE JUNK");
            execute(i % 2 == 0
                    ? "CHECKPOINT"
                    : "SHUTDOWN");
            open();
            execute("ALTER TABLE T DROP CONSTRAINT " + getName("T", i));
            execute("ALTER TABLE T DROP CONSTRAINT " + getName("T", i % 5));
            crash();
            assertEquals(4, getNames("T").size());
        }
    }

    /**
     * The keys that are used by foreign keys, with and without CASCADE.
     */
    public void testReferencedKeys() throws Exception {

        open();
        execute("CREATE TABLE JUNK(ID INT PRIMARY KEY, A INT UNIQUE)");
        execute("CREATE TABLE M(ID INT PRIMARY KEY, U INT UNIQUE)");
        execute("CREATE TABLE T(ID INT PRIMARY KEY, A INT REFERENCES M,"
                + " B INT REFERENCES M(U), C INT REFERENCES T)");
        execute("DROP TABLE JUNK");
        execute("CHECKPOINT");
        refuse("ALTER TABLE M DROP CONSTRAINT " + getName("M", 1));
        execute("ALTER TABLE M DROP CONSTRAINT " + getName("M", 1)
                + " CASCADE");
        crash();
        assertEquals(1, getNames("M").size());
        assertEquals(3, getNames("T").size());
        execute("ALTER TABLE T DROP CONSTRAINT " + getName("T", 0)
                + " CASCADE");
        execute("ALTER TABLE M DROP PRIMARY KEY CASCADE");
        crash();
        assertEquals(0, getNames("M").size());
        assertEquals(0, getNames("T").size());
    }

    public void testDomains() throws Exception {

        open();
        createDomain("CREATE DOMAIN D@ AS INT CHECK (VALUE > 0)"
                     + " CHECK (VALUE > 0) CHECK (VALUE <> 5)", "SAVED");
        execute("CREATE TABLE T(A DSAVED0, B DSAVED1 CHECK (B > 1))");
        execute("CHECKPOINT");
        refuse("CREATE TABLE NOT_CREATED(A INT UNIQUE, B INT REFERENCES NO)");
        createDomain("CREATE DOMAIN D@ AS INT CHECK (VALUE > 0)"
                     + " CHECK (VALUE > 0) CHECK (VALUE <> 5)", "LOGGED");

        for (int i = 0; i < 4; i++) {
            for (String prefix : new String[]{ "SAVED", "LOGGED" }) {
                execute("ALTER DOMAIN D" + prefix + i + " DROP CONSTRAINT "
                        + getDomainNames("D" + prefix + i).get(i));
                execute("ALTER CONSTRAINT "
                        + getDomainNames("D" + prefix + i).get(2 - i / 2)
                        + " RENAME TO R" + prefix + i);
            }
        }

        execute("ALTER TABLE T DROP CONSTRAINT " + getName("T", 0));
        execute("INSERT INTO T VALUES (3, 1)");
        crash();

        for (int i = 0; i < 4; i++) {
            assertEquals(3, getDomainNames("DSAVED" + i).size());
            assertEquals(3, getDomainNames("DLOGGED" + i).size());
        }

        refuse("INSERT INTO T VALUES (11, 11)");
    }

    private void createDomain(String sql, String prefix) throws Exception {

        for (int i = 0; i < 4; i++) {
            execute(sql.replace("@", prefix + i));
            execute("ALTER DOMAIN D" + prefix + i + " ADD CHECK (VALUE < 10)");
        }
    }

    /**
     * Names of a user which are like generated ones: in the replay, another
     * constraint may have been given that name.
     */
    public void testNamesLikeGeneratedOnes() throws Exception {

        String[] prefixes = { "SYS_PK_", "SYS_CT_", "SYS_FK_" };

        open();

        for (int i = 0; i < 10; i++) {
            execute("CREATE TABLE M" + i + "(ID INT PRIMARY KEY,"
                    + " A INT UNIQUE, B INT CHECK (B > 0), C INT REFERENCES M"
                    + i + ", D INT CONSTRAINT OWN" + i + " UNIQUE, E INT)");
        }

        execute("SHUTDOWN");

        // the log has names that the other tables have after the .script
        for (int round = 0; round < 3; round++) {
            open();

            int count = 0;

            for (int i = 10080; i < 10180; i++) {
                String name = prefixes[i % 3] + i;

                switch (i % 7) {

                    case 0 :
                        count += tryStatement("CREATE TABLE T" + i + "(ID INT"
                                              + " CONSTRAINT " + name
                                              + " PRIMARY KEY, A INT UNIQUE)");
                        break;

                    case 1 :
                        count += tryStatement("CREATE TABLE T" + i
                                              + "(ID INT PRIMARY KEY, A INT"
                                              + " UNIQUE, B INT CONSTRAINT "
                                              + name + " CHECK (B > 5),"
                                              + " C INT NOT NULL)");
                        break;

                    case 2 :
                        count += tryStatement("ALTER TABLE M" + i % 10
                                              + " ADD CONSTRAINT " + name
                                              + " CHECK (E > " + i + ")");
                        break;

                    case 3 :
                        count += tryStatement("ALTER CONSTRAINT OWN" + i % 10
                                              + " RENAME TO " + name);
                        break;

                    case 4 :
                        count += tryStatement("CREATE DOMAIN D" + i
                                              + " AS INT CONSTRAINT " + name
                                              + " CHECK (VALUE > 5)");
                        break;

                    case 5 :
                        count += tryStatement("ALTER TABLE M" + i % 10
                                              + " ADD CONSTRAINT " + name
                                              + " FOREIGN KEY (E) REFERENCES M"
                                              + (i / 10) % 10);
                        break;

                    default :
                        count += tryStatement("ALTER TABLE M" + i % 10
                                              + " ADD F" + i
                                              + " INT CONSTRAINT " + name
                                              + " UNIQUE");
                }
            }

            assertTrue("" + count, count > 5);

            for (int i = 0; i < 10; i++) {
                execute("ALTER TABLE M" + i + " DROP CONSTRAINT "
                        + getName("M" + i, i % 5) + " CASCADE");
            }

            crash();
            execute(round == 0
                    ? "CHECKPOINT"
                    : "SHUTDOWN");
        }

        open();
    }

    /**
     * A statement that found the constraint is not done in the replay, one that
     * did not find it is.
     */
    public void testIfNotExists() throws Exception {

        open();
        execute("CREATE TABLE JUNK(ID INT PRIMARY KEY, A INT UNIQUE)");
        execute("CREATE TABLE T(ID INT PRIMARY KEY, A INT CHECK (A > 0),"
                + " B INT, C INT UNIQUE, D INT CONSTRAINT OWN CHECK (D > 0))");
        execute("DROP TABLE JUNK");
        execute("CHECKPOINT");

        List<String> names = getNames("T");
        int number = Integer.parseInt(names.get(0).substring(7));

        for (int i = 0; i < names.size(); i++) {
            execute("ALTER TABLE T ADD CONSTRAINT IF NOT EXISTS "
                    + names.get(i) + " CHECK (B <> " + i + ")");
        }

        assertEquals(names, getNames("T"));

        for (int i = number - 6; i < number; i++) {
            execute("ALTER TABLE T ADD CONSTRAINT IF NOT EXISTS SYS_CT_" + i
                    + " CHECK (B > " + i + ")");
        }

        assertEquals(names.size() + 6, getNames("T").size());
        crash();
    }

    public void testNamesOfTables() throws Exception {

        String[] names = {
            "A*/B", "X Y", "$0041", "\u017elu\u0165", "Q\"\"Q", "A'B", "/*",
            "--", "N/*ROWS FOLLOW*/", "T", "t"
        };

        open();

        for (int i = 0; i < names.length; i++) {
            String schema = "\"S" + names[i] + "\"";
            String table  = schema + ".\"" + names[i] + "\"";

            execute("CREATE SCHEMA " + schema + " AUTHORIZATION DBA");
            execute("CREATE TABLE " + schema + ".JUNK(ID INT PRIMARY KEY)");
            execute("CREATE TABLE " + table + "(\"" + names[i]
                    + "\" INT PRIMARY KEY, A INT REFERENCES " + table
                    + ", B INT UNIQUE)");
            execute("DROP TABLE " + schema + ".JUNK");
        }

        execute("CHECKPOINT");

        for (int i = 0; i < names.length; i++) {
            String name   = names[i].replace("\"\"", "\"");
            String schema = "\"S" + names[i] + "\"";
            String table  = schema + ".\"" + names[i] + "\"";

            execute("ALTER TABLE " + table + " DROP CONSTRAINT "
                    + getNames(name).get(1));
            execute("ALTER CONSTRAINT " + schema + "." + getNames(name).get(1)
                    + " RENAME TO \"" + names[i] + "\"");
        }

        crash();
    }

    /**
     * The table, its schema and its columns are changed before the statement.
     */
    public void testChangesOfTheTable() throws Exception {

        open();
        createMainTables();
        execute("CREATE SCHEMA S1");
        execute("CREATE TABLE S1.T(X INT, ID INT PRIMARY KEY, U INT UNIQUE,"
                + " A INT, B INT NOT NULL, C INT CHECK (C > 0), Y INT,"
                + " R INT, UNIQUE (A, B), CHECK (A < B),"
                + " FOREIGN KEY (R) REFERENCES PUBLIC.M1)");
        execute("CREATE TABLE T(ID INT PRIMARY KEY, U INT UNIQUE)");
        execute("DROP TABLE JUNK");
        execute("CHECKPOINT");
        execute("ALTER TABLE S1.T DROP X");
        execute("ALTER TABLE S1.T ADD Z INT UNIQUE BEFORE U");
        execute("ALTER TABLE S1.T ADD (V INT CHECK (V > 0), W INT NOT NULL)");
        execute("ALTER TABLE S1.T ALTER COLUMN Y SET NOT NULL");
        execute("ALTER TABLE S1.T ALTER COLUMN A RENAME TO AA");
        execute("ALTER TABLE S1.T RENAME TO TT");
        execute("ALTER TABLE M1 RENAME TO MM");
        execute("ALTER SCHEMA S1 RENAME TO S2");

        for (int i = 0; i < 6; i++) {
            execute("ALTER TABLE S2.TT DROP CONSTRAINT " + getName("TT", i));
        }

        assertEquals(5, getNames("TT").size());
        crash();
        assertEquals(5, getNames("TT").size());
    }

    public void testSchemaDefinition() throws Exception {

        open();
        refuse("CREATE TABLE NOT_CREATED(A INT UNIQUE, B INT REFERENCES NO)");
        execute("CREATE SCHEMA S1 CREATE TABLE T1(ID INT PRIMARY KEY, A INT,"
                + " B INT CHECK (B > 0), FOREIGN KEY (A) REFERENCES T2)"
                + " CREATE TABLE T2(ID INT PRIMARY KEY, A INT UNIQUE,"
                + " FOREIGN KEY (A) REFERENCES T1)");
        execute("ALTER TABLE S1.T1 DROP CONSTRAINT " + getName("T1", 1));
        execute("ALTER TABLE S1.T2 DROP CONSTRAINT " + getName("T2", 2));
        crash();
        execute("ALTER TABLE S1.T1 DROP CONSTRAINT " + getName("T1", 1));
        execute("ALTER TABLE S1.T2 DROP CONSTRAINT " + getName("T2", 1));
        crash();
        assertEquals(1, getNames("T1").size());
        assertEquals(1, getNames("T2").size());
    }

    /**
     * Comments of the user, also those that look like the one in the log.
     */
    public void testComments() throws Exception {

        String[] comments = {
            " /* drop it */", " -- drop it", " -- drop it\n",
            " /*ROWS FOLLOW*/",
            " /*CONSTRAINT SYS_CT_77777 PUBLIC 3 T CHECK 0 7*/",
            " /*CONSTRAINT SYS_CT_77777 PUBLIC 3 T CHECK 0 7*/ ",
            " /*CONSTRAINT $ PUBLIC 3 T CHECK 0 1*/"
        };

        open();

        StringBuilder sb = new StringBuilder(
            "CREATE TABLE T(ID INT PRIMARY KEY");

        for (int i = 0; i < comments.length; i++) {
            sb.append(", A").append(i).append(" INT CHECK (A").append(i)
              .append(" > 0), O").append(i).append(" INT CONSTRAINT OWN")
              .append(i).append(" UNIQUE");
        }

        execute("CREATE TABLE JUNK(ID INT PRIMARY KEY)");
        execute(sb + ")");
        execute("DROP TABLE JUNK");
        execute("CHECKPOINT");

        for (int i = 0; i < comments.length; i++) {
            execute("ALTER TABLE T DROP CONSTRAINT OWN" + i + comments[i]);
            execute("CREATE USER U" + i + " PASSWORD ''" + comments[i]);
        }

        for (int i = 0; i < comments.length; i++) {
            if (i % 2 == 0) {
                execute("ALTER TABLE T DROP CONSTRAINT "
                        + getName("T", 1 + i / 2) + comments[i]);
            }
        }

        crash();
        assertFalse(getNames("T").toString(),
                    getNames("T").toString().contains("77777"));
        assertEquals(1 + comments.length / 2, getNames("T").size());
    }

    /**
     * Random statements, with errors, checkpoints and restarts between them.
     */
    public void testRandomStatements() throws Exception {

        for (int seed = 0; seed < 8; seed++) {
            Random random = new Random(seed);

            open();
            execute("DROP SCHEMA PUBLIC CASCADE");
            execute("CREATE TABLE T0(ID INT PRIMARY KEY, A INT, B INT, C INT)");

            for (int i = 1; i < 150; i++) {
                String table = "T" + random.nextInt(1 + i / 20);
                List<String> names = getNames(table);

                tryStatement(getRandomStatement(random, i, table, names));

                switch (random.nextInt(40)) {

                    case 0 :
                        execute("CHECKPOINT");
                        break;

                    case 1 :
                        execute("SHUTDOWN");
                        open();
                        break;

                    case 2 :
                    case 3 :
                        crash();
                        break;

                    default :
                }
            }

            crash();
            execute("SHUTDOWN");
        }

        open();
    }

    private String getRandomStatement(Random random, int i, String table,
                                      List<String> names) {

        String main     = "T" + random.nextInt(1 + i / 20);
        String column   = "ABC".substring(i % 3, i % 3 + 1);
        String check    = " CHECK (" + column + " > " + random.nextInt(5) + ")";
        String existing = names.isEmpty()
                          ? "NONE"
                          : names.get(random.nextInt(names.size()));

        switch (random.nextInt(16)) {

            case 0 :
            case 1 :
                return "CREATE TABLE T" + i / 20 + "(ID INT PRIMARY KEY, A INT"
                       + " UNIQUE CHECK (A > 0), B INT NOT NULL REFERENCES "
                       + main + ", C INT, UNIQUE (B, C)," + check
                       + ", CHECK (B IS NOT NULL))";

            case 2 :
                return "ALTER TABLE " + table + " ADD" + check;

            case 3 :
                return "ALTER TABLE " + table + " ADD UNIQUE (" + column
                       + ", ID)";

            case 4 :
                return "ALTER TABLE " + table + " ADD FOREIGN KEY (" + column
                       + ") REFERENCES " + main;

            case 5 :
                return "ALTER TABLE " + table + " ALTER COLUMN " + column
                       + " SET " + (random.nextBoolean() ? "NOT " : "")
                       + "NULL";

            case 6 :
                return "ALTER TABLE " + table + " ADD D" + i
                       + " INT CHECK (D" + i + " > 0) UNIQUE BEFORE A";

            case 7 :
                return "ALTER TABLE " + table + " ADD CONSTRAINT SYS_CT_"
                       + (10080 + random.nextInt(200)) + check;

            case 8 :
                return "ALTER CONSTRAINT " + existing + " RENAME TO "
                       + (random.nextBoolean()
                          ? "OWN" + i
                          : "SYS_FK_" + (10080 + random.nextInt(200)));

            case 9 :
                return "ALTER TABLE " + table + " DROP PRIMARY KEY CASCADE";

            case 10 :
                return "DROP TABLE " + table + " CASCADE";

            case 11 :
                return "CREATE FUNCTION F(X VARCHAR(" + i
                       + ") ARRAY) RETURNS INT RETURN " + i;

            default :
                return "ALTER TABLE " + table + " DROP CONSTRAINT " + existing
                       + " CASCADE";
        }
    }

    private void createMainTables() throws SQLException {

        execute("CREATE TABLE JUNK(ID INT PRIMARY KEY, A INT UNIQUE)");
        execute("CREATE TABLE M1(ID INT PRIMARY KEY)");
        execute("CREATE TABLE M2(ID INT PRIMARY KEY)");
        execute("CREATE TABLE M3(A INT, B INT, PRIMARY KEY (A, B))");
    }

    private void create(String type, String table) throws SQLException {

        String sql = definition;

        // no foreign keys in temporary tables
        if (type.contains("TEMP")) {
            sql = sql.replace(" REFERENCES M1", " CHECK (R > 1)")
                     .replace("FOREIGN KEY (R) REFERENCES M2", "CHECK (R > 2)")
                     .replace("FOREIGN KEY (S) REFERENCES @", "UNIQUE (S)")
                     .replace("FOREIGN KEY (A, B) REFERENCES M3",
                              "CHECK (R <> A)");
        }

        execute("CREATE " + type + " TABLE " + table
                + sql.replace("@", table));
    }

    /**
     * Compares the database after a crash with that before.
     */
    private void crash() throws SQLException {

        execute("DROP TABLE LAST_ONE IF EXISTS");
        execute("CREATE TABLE LAST_ONE(A INT UNIQUE)");
        execute("INSERT INTO LAST_ONE VALUES (7)");

        List<String> expected = getContents();

        execute("SHUTDOWN IMMEDIATELY");
        open();

        List<String> contents = getContents();

        for (int i = 0; i < Math.min(expected.size(), contents.size()); i++) {
            assertEquals(expected.get(i), contents.get(i));
        }

        assertEquals(expected.size(), contents.size());
    }

    private List<String> getContents() throws SQLException {

        List<String> list = new ArrayList<>();

        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SCRIPT")) {
            while (rs.next()) {
                String line = rs.getString(1);

                if (!line.startsWith("SET FILES")
                        && !line.startsWith("SET DATABASE")) {
                    list.add(line.replaceAll("SYS_[A-Z]+_[0-9]+", "SYS_X"));
                }
            }
        }

        return list;
    }

    private String getName(String table, int i) throws SQLException {
        return getNames(table).get(i);
    }

    /**
     * The names of the constraints in the order of the table.
     */
    private List<String> getNames(String table) throws SQLException {
        return getList("SELECT CONSTRAINT_NAME FROM"
                       + " INFORMATION_SCHEMA.TABLE_CONSTRAINTS"
                       + " WHERE TABLE_NAME = '" + table.replace("'", "''")
                       + "' AND TABLE_SCHEMA <> 'INFORMATION_SCHEMA'");
    }

    private List<String> getDomainNames(String domain) throws SQLException {
        return getList("SELECT CONSTRAINT_NAME FROM"
                       + " INFORMATION_SCHEMA.DOMAIN_CONSTRAINTS"
                       + " WHERE DOMAIN_NAME = '" + domain + "'");
    }

    private List<String> getList(String sql) throws SQLException {

        List<String> list = new ArrayList<>();

        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                list.add(rs.getString(1));
            }
        }

        return list;
    }

    private void open() throws SQLException {

        String url = "jdbc:hsqldb:file:" + new File(dir, "db").getPath()
                     + properties;

        c     = DriverManager.getConnection(url, "SA", "");
        other = DriverManager.getConnection(url, "SA", "");
    }

    private void execute(String sql) throws SQLException {

        try (Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new SQLException(e.getMessage() + " in " + sql, e);
        }
    }

    private int tryStatement(String sql) {

        try {
            execute(sql);

            return 1;
        } catch (SQLException e) {
            return 0;
        }
    }

    private void refuse(String sql) {
        assertEquals(sql, 0, tryStatement(sql));
    }
}
