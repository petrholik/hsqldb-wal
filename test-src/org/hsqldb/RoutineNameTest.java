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
import java.util.Collections;
import java.util.List;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The generated specific names of routines, such as F_10106: another version
 * of a function gets a name that no routine has, also after a restart, and it
 * has the same name after a crash.
 */
@ForSubject(RoutineSchema.class)
public class RoutineNameTest extends TestCase {

    private static final String key =
        ";crypt_key=604a6105889da65326bf35790a923932;crypt_type=AES";
    private static final String[] types = {
        "INT", "DATE", "TIME", "TIMESTAMP", "BOOLEAN", "DOUBLE", "UUID",
        "VARCHAR(10)", "VARBINARY(10)", "INT ARRAY", "CLOB", "BLOB",
        "DECIMAL(10,2)", "TIMESTAMP WITH TIME ZONE", "TIME WITH TIME ZONE",
        "INTERVAL DAY", "INTERVAL MONTH", "BIT(3)"
    };

    private File       dir;
    private String     properties = "";
    private Connection c;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-routines").toFile();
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

    /**
     * The next session adds other versions of the functions: before the fix,
     * this failed with "object name already exists", or it was not possible to
     * do it again after a crash, and the rest of the log was lost.
     */
    public void testOverloadsAfterRestart() throws Exception {
        checkOverloads("SHUTDOWN");
    }

    public void testOverloadsAfterCheckpoint() throws Exception {
        checkOverloads("CHECKPOINT");
    }

    public void testOverloadsAfterCrash() throws Exception {
        checkOverloads("SHUTDOWN IMMEDIATELY");
    }

    public void testOverloadsEncrypted() throws Exception {

        properties = key;

        checkOverloads("SHUTDOWN");
    }

    private void checkOverloads(String restart) throws Exception {

        for (int count = 1; count < types.length; count += 4) {
            open();
            execute("DROP SCHEMA PUBLIC CASCADE");

            for (int i = 0; i < types.length; i++) {
                if (i == count) {
                    execute(restart);
                    open();
                }

                execute("CREATE FUNCTION F(X " + types[i]
                        + ") RETURNS INT RETURN " + i);
            }

            crash();

            for (int i = 0; i < types.length; i++) {
                assertEquals("[" + i + "]",
                             getList("CALL F(CAST(NULL AS " + types[i]
                                     + "))").toString());
            }

            execute("SHUTDOWN");
        }

        open();
    }

    /**
     * Statements with the generated names, after a restart and after a crash.
     */
    public void testStatementsWithNames() throws Exception {

        open();
        execute("CREATE TABLE T(A INT)");
        execute("CREATE USER U1 PASSWORD ''");
        createRoutines("A");
        execute("CREATE TABLE JUNK(ID INT PRIMARY KEY, A INT UNIQUE)");
        execute("DROP TABLE JUNK");
        execute("CHECKPOINT");
        createRoutines("B");

        for (int round = 0; round < 2; round++) {
            for (String prefix : new String[]{ "A", "B" }) {
                List<String> names = getNames(prefix + "F");

                assertEquals(6 - 2 * round, names.size());
                execute("DROP SPECIFIC ROUTINE " + names.get(1));
                execute("ALTER SPECIFIC ROUTINE " + names.get(2)
                        + " RENAME TO " + prefix + "N" + round);
                execute((round == 0
                         ? "GRANT EXECUTE ON SPECIFIC ROUTINE "
                           + names.get(0) + " TO U1"
                         : "REVOKE EXECUTE ON SPECIFIC ROUTINE "
                           + names.get(0) + " FROM U1 RESTRICT"));
                execute("ALTER SPECIFIC ROUTINE " + names.get(3)
                        + " BODY RETURN 100");
                execute("DROP SPECIFIC ROUTINE " + prefix + "N" + round);

                names = getNames(prefix + "P");

                execute("DROP SPECIFIC ROUTINE " + names.get(0));
                execute("DROP SPECIFIC ROUTINE "
                        + getNames(prefix + "J").get(0));
                execute("DROP SPECIFIC ROUTINE "
                        + getNames(prefix + "G").get(0));
                refuse("CREATE TABLE NOT_CREATED(A INT UNIQUE,"
                       + " B INT REFERENCES NO_TABLE)");
                createOthers(prefix);
            }

            crash();
        }
    }

    private void createRoutines(String prefix) throws SQLException {

        for (int i = 0; i < 6; i++) {
            execute("CREATE FUNCTION " + prefix + "F(X " + types[i]
                    + ") RETURNS INT RETURN " + i);
        }

        createOthers(prefix);
    }

    private void createOthers(String prefix) throws SQLException {

        execute("CREATE PROCEDURE " + prefix + "P(IN X INT, OUT Y INT)"
                + " BEGIN ATOMIC SET Y = X; END");
        execute("CREATE FUNCTION " + prefix + "J(X INT) RETURNS INT"
                + " LANGUAGE JAVA DETERMINISTIC NO SQL EXTERNAL NAME"
                + " 'CLASSPATH:java.lang.Math.abs'");
        execute("CREATE AGGREGATE FUNCTION " + prefix + "G(IN X INT,"
                + " IN FLAG BOOLEAN, INOUT A INT, INOUT B INT)"
                + " RETURNS INT CONTAINS SQL BEGIN ATOMIC IF FLAG THEN"
                + " RETURN A; ELSE SET A = COALESCE(A, 0) + X;"
                + " RETURN NULL; END IF; END");
    }

    /**
     * Names of a user which are like the next generated ones.
     */
    public void testNamesOfUser() throws Exception {

        for (int round = 0; round < 2; round++) {
            open();
            execute("DROP SCHEMA PUBLIC CASCADE");
            execute("CREATE FUNCTION F(X INT) RETURNS INT RETURN 0");

            int next = Integer.parseInt(getNames("F").get(0).substring(2));

            for (int i = 1; i < types.length; i++) {
                String name = i % 3 == 0
                              ? ""
                              : " SPECIFIC F_" + (next + 2 * i);

                execute("CREATE FUNCTION F(X " + types[i]
                        + ") RETURNS INT" + name + " RETURN " + i);

                if (i == 8) {
                    execute(round == 0
                            ? "CHECKPOINT"
                            : "SHUTDOWN");
                    open();
                }
            }

            assertEquals(types.length, getNames("F").size());
            refuse("CREATE FUNCTION G(X INT) RETURNS INT SPECIFIC "
                   + getNames("F").get(3) + " RETURN 1");
            crash();
        }
    }

    public void testNamesOfRoutines() throws Exception {

        String[] names = {
            "F", "f", "a*/b", "X Y", "\u017elu\u0165", "Q\"\"Q", "$0041", "/*",
            "SYS_F", "SELECT", "F_1"
        };

        open();

        for (int i = 0; i < names.length; i++) {
            refuse("CREATE TABLE NOT_CREATED(A INT UNIQUE, B INT NO)");
            execute("CREATE FUNCTION \"" + names[i]
                    + "\"(X INT) RETURNS INT RETURN " + i);
            execute("CREATE FUNCTION \"" + names[i]
                    + "\"(X DATE) RETURNS INT RETURN " + i);
        }

        crash();

        for (int i = 0; i < names.length; i++) {
            List<String> list = getNames(names[i].replace("\"\"", "\""));

            assertEquals(2, list.size());
            execute("DROP SPECIFIC ROUTINE \""
                    + list.get(i % 2).replace("\"", "\"\"") + "\"");
        }

        crash();

        for (int i = 0; i < names.length; i++) {
            assertEquals("[" + i + "]",
                         getList("CALL \"" + names[i] + "\"(NULL)").toString());
        }
    }

    /**
     * Comments of the user are not taken for the name, and the one in the log
     * is not a part of the routine.
     */
    public void testComments() throws Exception {

        String[] comments = {
            " /* a comment */", " -- a comment", " -- a comment\n",
            " /*SPECIFIC F_77777*/", " /*SPECIFIC F_77777*/ ",
            " /*SPECIFIC $*/", " /*ROWS FOLLOW*/"
        };

        open();
        execute("CREATE TABLE T(A INT)");
        refuse("CREATE TABLE NOT_CREATED(A INT UNIQUE, B INT NO)");

        for (int i = 0; i < comments.length; i++) {
            execute("CREATE FUNCTION F(X " + types[i]
                    + ") RETURNS INT RETURN " + i + comments[i]);
            execute("CREATE PROCEDURE P" + i + "() MODIFIES SQL DATA"
                    + " INSERT INTO T VALUES (" + i + ")" + comments[i]);
            execute("CREATE FUNCTION G(X " + types[i]
                    + ") RETURNS INT SPECIFIC G" + i + " RETURN " + i
                    + comments[i]);
        }

        crash();
        assertFalse(getNames("F").contains("F_77777"));
        assertEquals("[G0, G1, G2, G3, G4, G5, G6]", getNames("G").toString());

        for (String line : getContents()) {
            assertFalse(line, line.contains("/*SPECIFIC P"));
        }
    }

    public void testSchemaDefinition() throws Exception {

        open();
        refuse("CREATE TABLE NOT_CREATED(A INT UNIQUE, B INT NO)");
        execute("CREATE SCHEMA S1"
                + " CREATE FUNCTION F(X INT) RETURNS INT RETURN 1"
                + " CREATE TABLE T(ID INT PRIMARY KEY)"
                + " CREATE FUNCTION F(X DATE) RETURNS INT RETURN 2"
                + " CREATE FUNCTION F(X TIME) RETURNS INT SPECIFIC F_1"
                + " RETURN 3 CREATE FUNCTION G(X INT) RETURNS INT RETURN 4");
        crash();
        execute("DROP SPECIFIC ROUTINE S1." + getNames("F").get(0));
        execute("ALTER SPECIFIC ROUTINE S1." + getNames("G").get(0)
                + " RENAME TO G_2");
        crash();
        assertEquals(2, getNames("F").size());
    }

    public void testStatementExecutedTwice() throws Exception {

        open();
        execute("CREATE TABLE T(A INT)");

        try (PreparedStatement ps = c.prepareStatement(
                "CREATE FUNCTION F(X INT) RETURNS INT RETURN 1");
                PreparedStatement drop = c.prepareStatement(
                    "DROP FUNCTION F")) {
            for (int i = 0; i < 3; i++) {
                ps.execute();
                drop.execute();
                refuse("CREATE TABLE NOT_CREATED(A INT UNIQUE, B INT NO)");
            }

            ps.execute();
        }

        execute("CREATE FUNCTION F(X DATE) RETURNS INT RETURN 2");
        execute("CREATE FUNCTION F(X TIME) RETURNS INT RETURN 3");
        execute("DROP SPECIFIC ROUTINE " + getNames("F").get(1));
        crash();
        assertEquals(2, getNames("F").size());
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

        for (String line : getList("SCRIPT")) {
            if (!line.startsWith("SET FILES")
                    && !line.startsWith("SET DATABASE")) {
                list.add(line);
            }
        }

        // the script has the versions of a function in the order of a map
        Collections.sort(list);

        return list;
    }

    private List<String> getNames(String routine) throws SQLException {
        return getList("SELECT SPECIFIC_NAME FROM"
                       + " INFORMATION_SCHEMA.ROUTINES WHERE ROUTINE_NAME = '"
                       + routine + "' ORDER BY SPECIFIC_NAME");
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
        c = DriverManager.getConnection("jdbc:hsqldb:file:"
                                        + new File(dir, "db").getPath()
                                        + properties, "SA", "");
    }

    private void execute(String sql) throws SQLException {

        try (Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new SQLException(e.getMessage() + " in " + sql, e);
        }
    }

    private void refuse(String sql) {

        try {
            execute(sql);
        } catch (SQLException e) {
            return;
        }

        fail(sql);
    }
}
