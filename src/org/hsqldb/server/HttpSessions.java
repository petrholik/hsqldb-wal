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

import org.hsqldb.Session;
import org.hsqldb.lib.HashMap;
import org.hsqldb.lib.HsqlArrayList;
import org.hsqldb.lib.Iterator;

/**
 * The sessions of the clients that use HTTP. Such a session is not bound to a
 * network connection. It has to be closed when the server or the servlet is
 * stopped, because its client cannot do it any more.
 */
final class HttpSessions {

    /** sessions with the ids of their databases */
    private final HashMap<Session, Integer> sessions = new HashMap<>();

    /**
     * Adds a new session and forgets the ones closed by others, for example by
     * SHUTDOWN.
     */
    synchronized void add(Session session, int databaseId) {

        Iterator<Session> it = sessions.keySet().iterator();

        while (it.hasNext()) {
            if (it.next().isClosed()) {
                it.remove();
            }
        }

        sessions.put(session, databaseId);
    }

    synchronized void remove(Session session) {
        sessions.remove(session);
    }

    synchronized int size() {
        return sessions.size();
    }

    /**
     * Closes all sessions.
     */
    void close() {
        close(removeAll(false, 0));
    }

    /**
     * Closes the sessions of a database.
     */
    void close(int databaseId) {
        close(removeAll(true, databaseId));
    }

    private synchronized HsqlArrayList<Session> removeAll(
            boolean isDatabase,
            int databaseId) {

        HsqlArrayList<Session> list = new HsqlArrayList<>();
        Iterator<Session>      it   = sessions.keySet().iterator();

        while (it.hasNext()) {
            Session session = it.next();

            if (!isDatabase || sessions.get(session) == databaseId) {
                list.add(session);
                it.remove();
            }
        }

        return list;
    }

    private static void close(HsqlArrayList<Session> list) {

        // a statement may wait for the transaction of any other session
        for (int i = 0; i < list.size(); i++) {
            list.get(i).abort();
        }

        for (int i = 0; i < list.size(); i++) {
            list.get(i).close();
        }
    }
}
