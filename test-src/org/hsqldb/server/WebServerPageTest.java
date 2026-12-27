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
package org.hsqldb.server;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.BindException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The files that the web server returns.
 */
@ForSubject(WebServer.class)
public class WebServerPageTest extends TestCase {

    private static final String DEFAULT = "text/html";
    private File                root;
    private WebServer           server;

    protected void setUp() throws Exception {

        root = Files.createTempDirectory("web").toFile();

        write("index.html", "start");
        write("plain", "without");
        write("readme.txt", "text");
        write("dot.", "dot");
        write("upper.TXT", "upper");
        write("other.unknown", "other");
        write("two.txt.html", "two");
        write(".hidden", "hidden");
        write("empty.txt", "");
        assertTrue(new File(root, "sub").mkdir());
        write("sub/index.html", "sub");
        write("sub/plain", "sub without");
        assertTrue(new File(root, "with.dot").mkdir());
        write("with.dot/plain", "in dot");

        for (int i = 0; i < 20; i++) {
            server = new WebServer();

            try (ServerSocket socket = new ServerSocket(0)) {
                server.setPort(socket.getLocalPort());
            }

            server.setLogWriter(null);
            server.setErrWriter(null);
            server.setWebRoot(root.getPath());
            server.setDatabaseName(0, "pages");
            server.setDatabasePath(0, "mem:pages");
            server.start();

            if (!(server.getServerError() instanceof BindException)) {
                break;
            }
        }
    }

    protected void tearDown() throws Exception {
        server.shutdownWithCatalogs(1);
        delete(root);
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

    private void write(String name, String text) throws Exception {
        Files.write(new File(root, name).toPath(),
                    text.getBytes(StandardCharsets.ISO_8859_1));
    }

    private void check(String path, String type, String text)
            throws Exception {

        for (String method : new String[]{ "GET", "HEAD" }) {
            String[] answer = request(method + " " + path + " HTTP/1.0");

            assertEquals(path, "HTTP/1.0 200 OK", answer[0]);
            assertEquals(path, type, answer[1]);
            assertEquals(path, method.equals("GET")
                               ? text
                               : "", answer[2]);
        }
    }

    public void testFiles() throws Exception {

        check("/", "text/html", "start");
        check("/index.html", "text/html", "start");
        check("/readme.txt", "text/plain", "text");
        check("/upper.TXT", "text/plain", "upper");
        check("/two.txt.html", "text/html", "two");
        check("/empty.txt", "text/plain", "");
        check("/sub/", "text/html", "sub");
    }

    /**
     * A name without an extension, or with an unknown one, has the default
     * type.
     */
    public void testFilesWithoutExtension() throws Exception {

        check("/plain", DEFAULT, "without");
        check("/sub/plain", DEFAULT, "sub without");
        check("/with.dot/plain", DEFAULT, "in dot");
        check("/other.unknown", DEFAULT, "other");
        check("/.hidden", DEFAULT, "hidden");
    }

    public void testMissingFiles() throws Exception {

        for (String path : new String[] {
            "/missing", "/missing.html", "/sub", "/missing/", "/with.dot/"
        }) {
            assertEquals(path, "HTTP/1.0 404 Not Found",
                         request("GET " + path + " HTTP/1.0")[0]);
        }

        for (String path : new String[] {
            "/..", "/../plain", "/sub/../plain", "/..\\plain"
        }) {
            assertEquals(path, "HTTP/1.0 403 Forbidden",
                         request("GET " + path + " HTTP/1.0")[0]);
        }
    }

    /**
     * Returns the status line, the type and the text of an answer.
     */
    /**
     * Requests that are not valid or have a method that is not supported.
     */
    public void testBadRequest() throws Exception {

        for (String line : new String[] {
            "PUT /index.html HTTP/1.0", "DELETE /index.html HTTP/1.0",
            "OPTIONS / HTTP/1.0", "get / HTTP/1.0", "GET", "GET ", "GETS",
            "x", "POST / HTTP/1.0", "HEAD ", "POST "
        }) {
            assertEquals(line, "HTTP/1.0 400 Bad Request", request(line)[0]);
        }

        // without a version
        assertEquals("start", request("GET /")[2]);

        // the server goes on
        assertEquals("start", request("GET / HTTP/1.0")[2]);
        assertTrue(new File(root, "index.html").exists());
    }

    private String[] request(String line) throws Exception {

        ByteArrayOutputStream out = new ByteArrayOutputStream();

        try (Socket socket = new Socket("localhost", server.getPort())) {
            socket.setSoTimeout(10000);
            socket.getOutputStream().write(
                (line + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));

            InputStream in     = socket.getInputStream();
            byte[]      buffer = new byte[4096];
            int         count;

            while ((count = in.read(buffer)) > 0) {
                out.write(buffer, 0, count);
            }
        }

        String text = out.toString("ISO-8859-1");

        assertFalse("no answer: " + line, text.isEmpty());

        int    end  = text.indexOf("\r\n\r\n");
        String type = null;

        for (String header : text.substring(0, end).split("\r\n")) {
            if (header.startsWith("Content-Type: ")) {
                type = header.substring(14);
            }
        }

        return new String[]{ text.substring(0, text.indexOf('\r')), type,
                             text.substring(end + 4) };
    }
}
