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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;

import org.hsqldb.jdbc.JDBCPreparedStatement;
import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * A program can use the same array of bytes for several rows of a batch, or
 * change it before the statement is executed.
 */
@ForSubject(JDBCPreparedStatement.class)
public class ReusedBufferTest extends WaitTestCase {

    private static final String[] COLUMNS = {
        "BINARY(16)", "VARBINARY(20)", "LONGVARBINARY", "UUID", "BIT(128)",
        "BIT VARYING(200)", "BLOB", "VARBINARY(20) ARRAY", "UUID ARRAY",
        "OTHER"
    };
    private static final int ROWS = 5;

    private static void set(PreparedStatement p, int way, boolean isArray,
                            byte[] bytes) throws SQLException {
        switch (way) {
            case 0 :
                if (isArray) {
                    p.setObject(1, new ArrayList<>(Arrays.asList(
                        new Object[]{ bytes })));
                } else {
                    p.setBytes(1, bytes);
                }

                break;

            case 1 :
                p.setObject(1, isArray ? new Object[]{ bytes } : bytes);
                break;

            default :
                if (isArray) {
                    p.setObject(1, new byte[][]{ bytes });
                } else {
                    p.setObject(1, bytes, Types.VARBINARY);
                }
        }
    }

    private static byte[] getExpected(int row) {
        byte[] bytes = new byte[16];

        Arrays.fill(bytes, (byte) (row + 1));

        return bytes;
    }

    private void checkAll(Connection c) throws SQLException {
        for (String type : COLUMNS) {
            boolean isArray = type.endsWith("ARRAY");
            boolean isObject = type.equals("OTHER");

            try (Statement q = c.createStatement()) {
                q.execute("CREATE TABLE a(id INT IDENTITY, a " + type + ")");

                for (int way = 0; way < 3; way++) {
                    if (isObject && way != 1) {
                        continue;
                    }

                    for (int kind = 0; kind < 3; kind++) {
                        String message = type + " " + way + " " + kind;

                        q.execute("TRUNCATE TABLE a RESTART IDENTITY");

                        if (kind == 2) {
                            update(c, isArray, way);
                        } else {
                            insert(c, isArray, way, kind == 0);
                        }

                        String column = isArray ? "a[1]"
                                      : type.equals("UUID")
                                        ? "CAST(a AS BINARY(16))"
                                        : "a";

                        if (type.equals("UUID ARRAY")) {
                            column = "CAST(a[1] AS BINARY(16))";
                        }

                        try (ResultSet r = q.executeQuery("SELECT " + column
                                + " FROM a ORDER BY id")) {
                            for (int i = 0; i < ROWS; i++) {
                                assertTrue(message, r.next());

                                byte[] bytes = isObject
                                               ? (byte[]) r.getObject(1)
                                               : r.getBytes(1);

                                assertEquals(message + " row " + i,
                                    Arrays.toString(getExpected(i)),
                                    Arrays.toString(bytes));
                            }

                            assertFalse(r.next());
                        }
                    }
                }

                q.execute("DROP TABLE a");
            }
        }
    }

    private void insert(Connection c, boolean isArray, int way,
                        boolean batch) throws SQLException {
        byte[] buffer = new byte[16];

        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO a(a) VALUES (?)")) {
            for (int i = 0; i < ROWS; i++) {
                System.arraycopy(getExpected(i), 0, buffer, 0, 16);
                set(p, way, isArray, buffer);

                if (batch) {
                    p.addBatch();
                } else {
                    Arrays.fill(buffer, (byte) 77);
                    p.executeUpdate();
                }
            }

            Arrays.fill(buffer, (byte) 78);

            if (batch) {
                assertEquals(ROWS, p.executeBatch().length);
            }
        }
    }

    private void update(Connection c, boolean isArray,
                        int way) throws SQLException {
        byte[] buffer = new byte[16];

        try (Statement u = c.createStatement(ResultSet.TYPE_SCROLL_SENSITIVE,
                                             ResultSet.CONCUR_UPDATABLE);
                ResultSet r = u.executeQuery("SELECT id, a FROM a")) {
            for (int i = 0; i < ROWS; i++) {
                System.arraycopy(getExpected(i), 0, buffer, 0, 16);
                r.moveToInsertRow();
                r.updateInt(1, i);

                if (isArray) {
                    r.updateObject(2, new Object[]{ buffer });
                } else if (way == 0) {
                    r.updateBytes(2, buffer);
                } else {
                    r.updateObject(2, buffer);
                }

                Arrays.fill(buffer, (byte) 77);
                r.insertRow();
                Arrays.fill(buffer, (byte) 78);
            }
        }
    }

    public void testEmbedded() throws Exception {
        open("LOCKS");
        checkAll(admin);
    }

    public void testServer() throws Exception {
        open("LOCKS");

        Server server = startServer(db, false);

        try (Connection c = connect(server)) {
            checkAll(c);
        } finally {
            server.stop();
        }
    }
}
