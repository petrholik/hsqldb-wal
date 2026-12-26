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

import java.io.IOException;
import java.net.BindException;
import java.net.ServerSocket;
import java.util.concurrent.atomic.AtomicInteger;

import junit.framework.TestCase;

/**
 * The port of a server is free when shutdown() returns, so that another server
 * can be started at once. On Linux, a closed server socket keeps its port until
 * the thread that waits for connections has left accept(). It is free a moment
 * later. A port that stays in use was taken by another program, as the free
 * ports are given to all of them, and the test goes on with another port.
 */
public class ServerRestartTest extends TestCase {

    static final int  SERVERS = 40;
    static final long SECONDS = 5;

    public void testPortIsFreeAfterShutdown() throws Exception {

        final AtomicInteger starts = new AtomicInteger();
        final AtomicInteger inUse  = new AtomicInteger();
        final AtomicInteger failed = new AtomicInteger();
        final long          end = System.nanoTime() + SECONDS * 1000000000L;
        Thread[]            threads = new Thread[SERVERS];

        for (int i = 0; i < SERVERS; i++) {
            final int    firstPort = freePort();
            final String name      = "restart" + i;

            threads[i] = new Thread(() -> {
                int port = firstPort;

                try {
                    while (System.nanoTime() < end) {
                        Server server = newServer(port, name);

                        server.start();
                        starts.incrementAndGet();

                        boolean online =
                            server.getState()
                            == ServerConstants.SERVER_STATE_ONLINE;

                        server.shutdown();

                        if (isFree(port)) {
                            if (!online) {
                                failed.incrementAndGet();
                            }
                        } else {
                            Thread.sleep(500);

                            if (isFree(port)) {
                                inUse.incrementAndGet();
                            }

                            port = freePort();
                        }
                    }
                } catch (Exception e) {
                    failed.incrementAndGet();
                }
            });

            threads[i].start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        assertTrue(starts.get() >= SERVERS);
        assertEquals("port in use after shutdown, of " + starts + " starts",
                     0, inUse.get());
        assertEquals("not started, of " + starts, 0, failed.get());
    }

    public void testSameServerStartsAgain() throws Exception {

        Server server = newServer(freePort(), "restart");

        for (int i = 0; i < 30; i++) {
            server.start();

            for (int n = 0; n < 20; n++) {
                if (server.getState() == ServerConstants.SERVER_STATE_ONLINE) {
                    break;
                }

                Thread.sleep(500);

                if (isFree(server.getPort())) {
                    break;
                }

                server.setPort(freePort());
                server.start();
            }

            assertEquals("start " + i, ServerConstants.SERVER_STATE_ONLINE,
                         server.getState());

            // the thread of the previous start must not stop the server
            Thread.sleep(5);
            assertEquals("after start " + i,
                         ServerConstants.SERVER_STATE_ONLINE,
                         server.getState());
            server.shutdown();
            assertEquals(ServerConstants.SERVER_STATE_SHUTDOWN,
                         server.getState());
        }
    }

    static Server newServer(int port, String name) {

        Server server = new Server();

        server.setLogWriter(null);
        server.setErrWriter(null);
        server.setSilent(true);
        server.setPort(port);
        server.setDatabaseName(0, name);
        server.setDatabasePath(0, "mem:" + name);

        return server;
    }

    static boolean isFree(int port) throws IOException {

        try (ServerSocket socket = new ServerSocket(port)) {
            return true;
        } catch (BindException e) {
            return false;
        }
    }

    static int freePort() throws IOException {

        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
