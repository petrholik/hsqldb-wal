/* Copyright (c) 2001-2024, The HSQL Development Group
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
 * Neither the name of the HSQL Development Group nor the names of its
 * contributors may be used to endorse or promote products derived from this
 * software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL HSQL DEVELOPMENT GROUP, HSQLDB.ORG,
 * OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */


package org.hsqldb.jdbc.pool;

import java.sql.Connection;
import java.sql.SQLException;

import java.util.concurrent.Executor;

import javax.sql.ConnectionEvent;
import javax.sql.ConnectionEventListener;
import javax.sql.PooledConnection;
import javax.sql.StatementEventListener;

import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.jdbc.JDBCConnectionEventListener;
import org.hsqldb.jdbc.JDBCUtil;
import org.hsqldb.lib.OrderedHashSet;

/**
 * An implementations of {@link javax.sql.PooledConnection PooledConnection}
 * for use by connection pooling software.<p>
 * The class maintains a lifetime connection to the database. The
 * getConnection() method establishes a lease on the lifetime connection
 * and returns a special JDBCConnection (userConnection) that is
 * valid until it is closed.<p>
 *
 * This class uses a dedicated HyperSQL method to guarantee each lease on the
 * connection starts with the original state of the connection.<p>
 *
 * The ConnectionEventLister objects that have been registered with this
 * PooledConnection are notified when each lease expires, or an unrecoverable
 * error occurs on the connection to the database.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.0.1
 * @since JDK 1.2, HSQLDB 2.0
 */
public class JDBCPooledConnection
        implements PooledConnection, JDBCConnectionEventListener {

    synchronized public Connection getConnection() throws SQLException {

        if (connection == null) {
            throw JDBCUtil.connectionClosedException();
        }

        if (isInUse) {
            throw new SQLException("Connection in use");
        }

        isInUse        = true;
        userConnection = new JDBCConnection(connection, this);

        return userConnection;
    }

    public void close() throws SQLException {
        release();
    }

    public void addConnectionEventListener(ConnectionEventListener listener) {

        synchronized (listeners) {
            listeners.add(listener);
        }
    }

    public void removeConnectionEventListener(
            ConnectionEventListener listener) {

        synchronized (listeners) {
            listeners.remove(listener);
        }
    }

    public void addStatementEventListener(StatementEventListener listener) {}

    public void removeStatementEventListener(StatementEventListener listener) {}

    // ------------------------ internal implementation ------------------------
    // the lock of this object is never held while the session, the listeners or
    // the connection object of the user are called, as these have own locks
    public void connectionClosed() {

        JDBCConnection physical;

        synchronized (this) {
            userConnection = null;
            physical       = connection;

            // already closed by the user of this object
            if (physical == null) {
                isInUse = false;

                return;
            }
        }

        try {
            resetSession(physical);
        } catch (SQLException e) {

            // it is lost and cannot be used again
            connectionErrorOccurred(e);

            return;
        }

        synchronized (this) {
            isInUse   = false;
            idleStart = System.nanoTime();
        }

        ConnectionEvent event = new ConnectionEvent(this);

        for (ConnectionEventListener listener : getListeners()) {
            listener.connectionClosed(event);
        }
    }

    public void connectionErrorOccurred(SQLException e) {

        reset();

        ConnectionEvent event = new ConnectionEvent(this, e);

        for (ConnectionEventListener listener : getListeners()) {
            listener.connectionErrorOccurred(event);
        }
    }

    /**
     * Called after the user has closed the connection.
     *
     * @param physical the connection to the database
     * @throws SQLException if the connection cannot be used again
     */
    void resetSession(JDBCConnection physical) throws SQLException {
        physical.reset();
    }

    /**
     * Called when this object is closed.
     *
     * @param physical the connection to the database
     */
    void closeSession(JDBCConnection physical) {
        physical.closeFully();
    }

    private ConnectionEventListener[] getListeners() {

        synchronized (listeners) {
            return listeners.toArray(
                new ConnectionEventListener[listeners.size()]);
        }
    }

    /**
     * Closes the connection object of the user and returns the physical
     * connection.
     */
    private JDBCConnection closeUserConnection(boolean isLast) {

        JDBCConnection physical;
        JDBCConnection user;

        synchronized (this) {
            physical       = connection;
            user           = userConnection;
            userConnection = null;

            if (isLast) {
                connection = null;
            }
        }

        if (user != null) {
            user.closeUserConnection();
        }

        return physical;
    }

    /**
     * Returns true if getConnection() has been called and a leas has been
     * given.
     *
     * @return boolean
     */
    synchronized public boolean isInUse() {
        return isInUse;
    }

    /**
     * Force close the userConnection, no close event is fired.
     */
    public void reset() {

        JDBCConnection physical = closeUserConnection(false);

        if (physical != null) {
            try {
                physical.reset();
            } catch (SQLException e) {

                // check connection problems
            }
        }

        synchronized (this) {
            isInUse = false;
        }
    }

    /**
     * Force close the userConnection, and connection, no close event is fired.
     */
    public void release() {

        JDBCConnection physical = closeUserConnection(true);

        if (physical != null) {
            closeSession(physical);
        }

        synchronized (this) {
            isInUse = false;
        }
    }

    /**
     * Returns false if the physical connection was lost while it was not in
     * use. A server is asked only when the connection was last used more than a
     * moment ago.
     *
     * @return whether the connection can be used again
     */
    public boolean isUsable() {

        JDBCConnection physical;
        long           idleTime;

        synchronized (this) {
            physical = connection;
            idleTime = System.nanoTime() - idleStart;
        }

        if (physical == null) {
            return false;
        }

        try {
            return physical.isNetwork() && idleTime < IDLE_LIMIT
                   || physical.isValid(VALIDATION_TIMEOUT);
        } catch (SQLException e) {
            return false;
        }
    }

    /**
     * Closes the physical connection without waiting for the server. No event
     * is fired.
     */
    public void abort() {

        JDBCConnection physical = closeUserConnection(true);

        if (physical == null) {
            return;
        }

        try {
            physical.abort(new Executor() {

                public void execute(Runnable command) {
                    command.run();
                }
            });
        } catch (SQLException e) {

            // it is closed in any case
        }
    }

    // in nanoseconds
    private static final long IDLE_LIMIT = 500000000L;

    // in seconds
    private static final int VALIDATION_TIMEOUT = 5;

    // when it was returned by the last user
    private long idleStart = System.nanoTime();

    //
    protected OrderedHashSet<ConnectionEventListener> listeners =
        new OrderedHashSet<>();
    protected JDBCConnection connection;
    protected JDBCConnection userConnection;
    protected boolean        isInUse;

    public JDBCPooledConnection(JDBCConnection connection) {
        this.connection = connection;
    }
}
