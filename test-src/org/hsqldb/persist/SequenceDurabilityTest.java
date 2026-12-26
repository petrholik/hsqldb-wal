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
package org.hsqldb.persist;

import java.io.File;
import java.nio.file.Files;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;

/**
 * A committed value of a sequence is not returned again after a power loss.
 */
public class SequenceDurabilityTest extends TestCase {

    private static final String[] models = { "LOCKS", "MVLOCKS", "MVCC" };

    private File dir;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("sequencedurability").toFile();
    }

    protected void tearDown() {
        StorageHook.set(null);
        delete(dir);
    }

    private static void delete(File file) {

        File[] files = file.listFiles();

        if (files != null) {
            for (File child : files) {
                delete(child);
            }
        }

        file.delete();
    }

    private Connection connect(String name) throws SQLException {
        return DriverManager.getConnection("jdbc:hsqldb:file:" + dir + '/'
                                           + name + "/db;"
                                           + "hsqldb.write_delay=false", "SA",
                                               "");
    }

    /** takes one value of the sequence q */
    private interface Use {
        int next(Connection c) throws SQLException;
    }

    private static int query(Connection c, String sql) throws SQLException {

        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            assertTrue(rs.next());

            return rs.getInt(1);
        }
    }

    private static int update(Connection c, String sql) throws SQLException {

        try (Statement s = c.createStatement()) {
            s.executeUpdate(sql);
        }

        return query(c, "SELECT MAX(id) FROM t");
    }

    private static final Object[][] uses = {
        { "CALL", (Use) c -> query(c, "CALL NEXT VALUE FOR q") },
        { "CALL of an expression",
          (Use) c -> query(c, "CALL 1 * NEXT VALUE FOR q") },
        { "SELECT without a table",
          (Use) c -> query(c, "SELECT NEXT VALUE FOR q FROM (VALUES (1))") },
        { "SELECT from a table",
          (Use) c -> query(c, "SELECT NEXT VALUE FOR q FROM one") },
        { "PreparedStatement", (Use) c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "CALL NEXT VALUE FOR q")) {
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                }

                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();

                    return rs.getInt(1);
                }
            }
        } }, { "session variable", (Use) c -> {
            try (Statement s = c.createStatement()) {
                s.execute("SET v = NEXT VALUE FOR q");
            }

            return query(c, "CALL v");
        } }, { "function", (Use) c -> query(c, "CALL f()") },
        { "procedure", (Use) c -> {
            try (CallableStatement cs = c.prepareCall("CALL p(?)")) {
                cs.registerOutParameter(1, Types.INTEGER);
                cs.execute();

                return cs.getInt(1);
            }
        } }, { "INSERT",
               (Use) c -> update(c, "INSERT INTO t VALUES"
                                 + " (NEXT VALUE FOR q)") },
        { "INSERT with a value of the sequence",
          (Use) c -> update(c, "INSERT INTO i(v) VALUES (1)") },
        { "UPDATE", (Use) c -> update(c, "UPDATE t SET id ="
                                      + " NEXT VALUE FOR q") },
        { "temporary table", (Use) c -> {
            try (Statement s = c.createStatement()) {
                s.execute("INSERT INTO tmp VALUES (NEXT VALUE FOR q)");
            }

            return query(c, "SELECT CAST(next_value AS INT) - 1 FROM"
                         + " information_schema.sequences WHERE"
                         + " sequence_name = 'Q'");
        } }, { "all rows deleted", (Use) c -> {
            int value = update(c, "INSERT INTO t VALUES (NEXT VALUE FOR q)");

            try (Statement s = c.createStatement()) {
                s.execute("DELETE FROM t WHERE id = " + value);
            }

            return value;
        } }
    };

    private static void create(Statement s, String model) throws SQLException {

        s.execute("SET DATABASE TRANSACTION CONTROL " + model);
        s.execute("CREATE SEQUENCE q START WITH 1");
        s.execute("CREATE TABLE one(id INT)");
        s.execute("INSERT INTO one VALUES (1)");
        s.execute("CREATE TABLE t(id INT)");
        s.execute("INSERT INTO t VALUES (0)");
        s.execute("CREATE TABLE i(id INT GENERATED BY DEFAULT AS SEQUENCE q,"
                  + " v INT)");
        s.execute("CREATE TRIGGER r AFTER INSERT ON i REFERENCING NEW ROW AS n"
                  + " FOR EACH ROW INSERT INTO t VALUES (n.id)");
        s.execute("CREATE GLOBAL TEMPORARY TABLE tmp(id INT)");
        s.execute("CREATE FUNCTION f() RETURNS INT CONTAINS SQL"
                  + " RETURN NEXT VALUE FOR q");
        s.execute("CREATE PROCEDURE p(OUT v INT) CONTAINS SQL"
                  + " SET v = NEXT VALUE FOR q");
    }

    /** the power is lost after each value was returned and committed */
    public void testPowerLoss() throws Exception {

        for (String model : models) {
            for (boolean isAutoCommit : new boolean[]{ true, false }) {
                String            name = model + isAutoCommit;
                PowerLossRecorder recorder = new PowerLossRecorder(
                    new File(dir, name), Long.MAX_VALUE);
                int[]             values   = new int[uses.length];
                int[]             counts   = new int[uses.length];

                StorageHook.set(recorder);

                try (Connection c = connect(name);
                        Statement s = c.createStatement()) {
                    create(s, model);
                    s.execute("DECLARE v INT;");
                    c.setAutoCommit(isAutoCommit);

                    for (int i = 0; i < uses.length; i++) {
                        values[i] = ((Use) uses[i][1]).next(c);

                        if (!isAutoCommit) {
                            c.commit();
                        }

                        counts[i] = recorder.size();

                        assertTrue(name + ' ' + uses[i][0],
                                   i == 0 || values[i] > values[i - 1]);
                    }
                }

                StorageHook.set(null);

                List<PowerLossRecorder.Op> ops = recorder.getOps();

                for (int i = 0; i < uses.length; i++) {
                    String image = name + "image" + i;

                    new File(dir, image).mkdir();
                    new PowerLossImage(ops.subList(0, counts[i]), i,
                                       false).write(new File(dir, image));

                    try (Connection c = connect(image);
                            Statement s = c.createStatement()) {
                        int next = query(c, "CALL NEXT VALUE FOR q");

                        assertTrue(name + ' ' + uses[i][0] + ": " + values[i]
                                   + " and then " + next, next > values[i]);
                        s.execute("SHUTDOWN");
                    }
                }

                try (Connection c = connect(name);
                        Statement s = c.createStatement()) {
                    s.execute("SHUTDOWN");
                }
            }
        }
    }

    /** the last value of the session, also after a commit or a rollback */
    public void testCurrentValue() throws SQLException {

        for (String model : models) {
            for (boolean isAutoCommit : new boolean[]{ true, false }) {
                try (Connection c = connect("c" + model + isAutoCommit);
                        Connection c2 = connect("c" + model + isAutoCommit);
                        Statement s = c.createStatement()) {
                    create(s, model);
                    s.execute("DECLARE v INT;");
                    s.execute("CREATE SEQUENCE q2");
                    c.setAutoCommit(isAutoCommit);

                    List<Integer> values  = new ArrayList<>();
                    String        current = "CALL CURRENT VALUE FOR q";

                    assertEquals(0, query(c, current));

                    for (Object[] use : uses) {
                        int value = ((Use) use[1]).next(c);

                        assertEquals(use[0].toString(), value,
                                     query(c, current));

                        if (!isAutoCommit) {
                            if (values.size() % 2 == 0) {
                                c.commit();
                            } else {
                                c.rollback();
                            }
                        }

                        values.add(value);
                        assertEquals(use[0].toString(), value,
                                     query(c, current));
                    }

                    // the example in the guide
                    int value = update(c, "INSERT INTO t VALUES"
                                       + " (NEXT VALUE FOR q)");

                    s.execute("INSERT INTO one VALUES"
                              + " (CURRENT VALUE FOR q)");
                    assertEquals(value, query(c, "SELECT MAX(id) FROM one"));
                    c.commit();

                    // the values of other sequences and sessions
                    query(c2, "CALL NEXT VALUE FOR q");
                    query(c, "CALL NEXT VALUE FOR q2");
                    assertEquals(value, query(c, current));
                    assertEquals(value + 1, query(c2, current));
                    c.commit();
                    s.execute("SHUTDOWN");
                }
            }
        }
    }
}
