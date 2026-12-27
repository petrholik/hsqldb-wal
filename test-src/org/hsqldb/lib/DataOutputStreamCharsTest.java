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
package org.hsqldb.lib;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import junit.framework.TestCase;

import org.hsqldb.server.Server;
import org.hsqldb.testbase.ForSubject;

/**
 * Only four characters of a CLOB were written at a time. Over a network a CLOB
 * of a million characters was read in many seconds, a BLOB in milliseconds.
 */
@ForSubject(DataOutputStream.class)
public class DataOutputStreamCharsTest extends TestCase {

    private static final int[] LENGTHS = {
        0, 1, 2, 3, 4, 5, 8, 100, 8191, 8192, 8193, 16384, 16385, 100000
    };

    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private static char[] newChars(int length) {

        char[] chars = new char[length];

        // all values, also those that are only a half of a character
        for (int i = 0; i < length; i++) {
            chars[i] = (char) (i * 31 + 7);
        }

        return chars;
    }

    private static void check(String message, char[] chars, int length,
                              Writer writer) throws IOException {

        final int[]           writes = new int[1];
        ByteArrayOutputStream bytes  = new ByteArrayOutputStream() {

            public synchronized void write(int b) {
                writes[0]++;
                super.write(b);
            }

            public synchronized void write(byte[] b, int offset, int size) {
                writes[0]++;
                super.write(b, offset, size);
            }
        };
        DataOutputStream out = new DataOutputStream(bytes);

        // the values before and after stay at their places
        out.writeByte(5);
        writer.write(out);
        out.writeInt(123456789);
        out.flush();

        DataInputStream in = new DataInputStream(
            new ByteArrayInputStream(bytes.toByteArray()));

        assertEquals(message, 5, in.readByte());

        for (int i = 0; i < length; i++) {
            assertEquals(message + " position " + i, chars[i], in.readChar());
        }

        assertEquals(message, 123456789, in.readInt());
        assertEquals(message, -1, in.read());
        assertTrue(message + " writes: " + writes[0],
                   writes[0] <= length / 4096 + 5);
    }

    public void testChars() throws Exception {

        for (int length : LENGTHS) {
            char[] chars = newChars(length);

            check("array " + length, chars, length,
                  out -> out.writeChars(chars));
            check("string " + length, chars, length,
                  out -> out.writeChars(new String(chars)));
            check("part " + length, chars, length / 2,
                  out -> out.writeChars(chars, length / 2));
            check("twice " + length, newChars(length), length, out -> {
                out.writeChars(chars, length / 2);
                out.writeChars(new String(chars).substring(length / 2));
            });
        }
    }

    /** CLOBs that are read and written over a network */
    public void testClob() throws Exception {

        Server server = new Server();

        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            server.setPort(socket.getLocalPort());
        }

        server.setLogWriter(null);
        server.setErrWriter(null);
        server.setDatabaseName(0, "chars");
        server.setDatabasePath(0, "mem:chars");
        server.start();

        try (Connection c = DriverManager.getConnection(
                "jdbc:hsqldb:hsql://localhost:" + server.getPort()
                + "/chars", "SA", "");
             Statement s = c.createStatement()) {
            s.execute("CREATE TABLE l(id INT PRIMARY KEY, c CLOB(1M))");

            for (int length : LENGTHS) {
                String text = new String(newChars(length));

                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO l VALUES (?, ?)")) {
                    p.setInt(1, length);
                    p.setString(2, text);
                    p.execute();
                }

                try (ResultSet rs = s.executeQuery(
                        "SELECT c, c FROM l WHERE id = " + length)) {
                    rs.next();
                    assertEquals(text, rs.getString(1));
                    assertEquals(length, rs.getClob(2).length());

                    if (length > 0) {
                        assertEquals(1, rs.getClob(2).position(text, 1));
                    }
                }
            }

            s.execute("SHUTDOWN");
        } finally {
            server.stop();
        }
    }
}
