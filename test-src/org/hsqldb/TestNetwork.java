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

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A network between the clients and a server. It passes everything until it
 * is told to become silent or to lose something.
 */
class TestNetwork implements AutoCloseable {

    private interface Action {
        void run() throws IOException;
    }

    /** nothing arrives any more, and the connections stay open */
    volatile boolean isSilent;

    /** the number of the next requests that do not arrive at the server */
    final AtomicInteger lostRequests = new AtomicInteger();

    /** the number of the next answers that are lost */
    final AtomicInteger lostAnswers = new AtomicInteger();

    /** the number of bytes of the lost answers that arrive */
    volatile int arrivedBytes;

    private final ServerSocket socket = new ServerSocket(
        0,
        50,
        InetAddress.getByName("localhost"));
    private final List<Socket> sockets = new ArrayList<>();

    TestNetwork(int port) throws IOException {
        run(() -> {
            while (true) {
                Socket client = socket.accept();
                Socket server = new Socket("localhost", port);

                synchronized (sockets) {
                    sockets.add(client);
                    sockets.add(server);
                }

                run(() -> copy(client, server, lostRequests, false));
                run(() -> copy(server, client, lostAnswers, true));
            }
        });
    }

    int getPort() {
        return socket.getLocalPort();
    }

    private static void run(Action action) {

        Thread t = new Thread(() -> {
            try {
                action.run();
            } catch (IOException e) {}
        });

        t.setDaemon(true);
        t.start();
    }

    private void copy(
            Socket from,
            Socket to,
            AtomicInteger lost,
            boolean isAnswer)
            throws IOException {

        byte[] buffer = new byte[4096];
        int    count;

        while ((count = from.getInputStream().read(buffer)) > 0) {
            if (isSilent) {
                continue;
            }

            if (lost.get() > 0) {
                lost.decrementAndGet();

                if (isAnswer) {
                    to.getOutputStream().write(
                        buffer,
                        0,
                        Math.min(count, arrivedBytes));
                }

                from.close();
                to.close();

                return;
            }

            to.getOutputStream().write(buffer, 0, count);
        }

        if (!isSilent) {
            to.shutdownOutput();
        }
    }

    public void close() throws IOException {

        socket.close();

        synchronized (sockets) {
            for (Socket s : sockets) {
                s.close();
            }
        }
    }
}
