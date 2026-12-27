/* Copyright (c) 2001-2025, The HSQL Development Group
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

import javax.transaction.xa.XAResource;
import javax.transaction.xa.XAException;
import javax.transaction.xa.Xid;

// These require a global transaction API:
//import javax.transaction.HeuristicMixedException;
//import javax.transaction.HeuristicCommitException;
//import javax.transaction.HeuristicRollbackException;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.jdbc.JDBCUtil;

import java.sql.SQLException;

import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;

/**
 * Used by a global transaction service to control HSQLDB transactions.
 * Not for use by end-users.
 * End manage global transactions using transaction APIs such as JTA.
 * <P>
 * According to section 12.3 of the JDBC 3.0 spec, there is a
 * 1:1 correspondence between XAConnection and XAResource, and
 * <I>A given XAConnection object may be associated with at most one
 * transaction at a time</I>.
 * Therefore, there may be at any time at most one transaction
 * managed by a XAResource object.
 * One implication is, the XAResource can track the current transaction
 * state with a scalar.
 * Another implication is, the Xids for most of the XAResource interface
 * methods just introduce unnecessary complexity and an unnecessary point
 * of failure-- there can be only one transaction for this object, so
 * why track another identifier for it.
 * My strategy is to just "validate" that the Xid does not change
 * within a transaction.
 * Exceptions to this are the commit and rollback methods, which the
 * JDBC spec says can operate against any XAResource instance from
 * the same XADataSource.
 * N.b. The JDBC Spec does not state whether the prepare and forget
 * methods are XAResource-specific or XADataSource-specific.
 *
 * @version 2.3.3
 * @since HSQLDB 2.0.0
 * @author Blaine Simpson (blaine dot simpson at admc dot com)
 * @see javax.transaction.xa.XAResource
 */
public class JDBCXAResource implements XAResource {

    private JDBCConnection   connection;
    private boolean          originalAutoCommitMode;

    // the user has closed the connection during the global transaction
    private boolean          isResetPending;
    private boolean          isClosePending;
    static int               XA_STATE_INITIAL  = 0;
    static int               XA_STATE_STARTED  = 1;
    static int               XA_STATE_ENDED    = 2;
    static int               XA_STATE_PREPARED = 3;
    static int               XA_STATE_DISPOSED = 4;

    // a prepared transaction was rolled back because the session was lost
    static int               XA_STATE_ROLLED_BACK = 5;
    volatile int             state                = XA_STATE_INITIAL;
    private JDBCXADataSource xaDataSource;
    JDBCXID                  xid = null;

    // the transaction manager has called end() with TMFAIL or TMSUSPEND
    private boolean          isRollbackOnly;
    private boolean          isSuspended;

    /**
     * Returns true from the start of a global transaction until it is
     * committed or rolled back. The user of the connection must not end it.
     *
     * @return whether the connection is used by a global transaction
     */
    public synchronized boolean withinGlobalTransaction() {
        return xid != null;
    }

    /**
     * Called before the connection is given to a user.
     *
     * @throws SQLException if the changes of the user would become part of a
     *         transaction that has already ended
     */
    synchronized void useConnection() throws SQLException {

        forgetRolledBack();

        if (xid != null && state != XA_STATE_STARTED) {
            throw new SQLException(
                "Connection is used by a global transaction");
        }

        isResetPending = false;
    }

    /**
     * The work has been rolled back, but the transaction manager has not
     * called forget().
     */
    private void forgetRolledBack() {

        if (state == XA_STATE_ROLLED_BACK) {
            dispose();
        }
    }
    /**
     * Returns true if the session is reset at the end of the global
     * transaction, false if there is none.
     */
    synchronized boolean resetLater() {

        isResetPending = xid != null;

        return isResetPending;
    }

    /**
     * Returns true if the session is closed at the end of the global
     * transaction, false if it can be closed at once.
     */
    synchronized boolean closeLater() {

        isClosePending = xid != null && state != XA_STATE_STARTED;

        return isClosePending;
    }

    /**
     *
     * @throws XAException if the given Xid is not the Xid of the current
     *   transaction for this XAResource object.
     * @param xid Xid
     */
    private void validateXid(Xid xid) throws XAException {

        JDBCXID id = getId(xid);

        if (!id.equals(this.xid)) {
            throw newException(
                XAException.XAER_NOTA,
                "Given Xid is not that associated with this XAResource object");
        }
    }

    /**
     * The transaction manager may use other objects for the same identifier,
     * and their classes may have no equals().
     */
    private static JDBCXID getId(Xid xid) throws XAException {

        if (xid == null) {
            throw newException(XAException.XAER_INVAL, "Null Xid");
        }

        return JDBCXID.copyOf(xid);
    }

    /**
     * Returns the resource that has the transaction.
     */
    private JDBCXAResource getResource(Xid xid) throws XAException {

        JDBCXAResource resource = xaDataSource.getResource(getId(xid));

        if (resource == null) {
            throw newException(
                XAException.XAER_NOTA,
                "The XADataSource has no such Xid:  " + xid);
        }

        return resource;
    }

    /**
     * Returns true if the session has ended or has rolled the transaction
     * back, false if this is not known.
     */
    private static boolean isRolledBack(SQLException e) {

        String state = e.getSQLState();

        return state != null
               && (state.startsWith("40") || state.equals("08003")
                   || state.equals("08503") || state.equals("S0504"));
    }

    private static int getErrorCode(SQLException e) {

        String state = e.getSQLState();

        return state != null && state.startsWith("08")
               || e.getErrorCode() == -ErrorCode.FILE_IO_ERROR
               ? XAException.XAER_RMFAIL
               : XAException.XAER_RMERR;
    }

    private static XAException newException(int code, SQLException cause) {

        XAException e = newException(code, cause.toString());

        e.initCause(cause);

        return e;
    }
    /**
     * Constructs a resource using the given data source and connection.
     *
     * @param xaDataSource JDBCXADataSource
     * @param connection A non-wrapped JDBCConnection which we need in order to
     *   do real (non-wrapped) commits, rollbacks, etc. This is not for the end
     *   user. We need the real thing.
     */
    public JDBCXAResource(
            JDBCXADataSource xaDataSource,
            JDBCConnection connection) {
        this.connection   = connection;
        this.xaDataSource = xaDataSource;
    }

    private static XAException newException(int code, String message) {

        XAException e = new XAException(message);

        e.errorCode = code;

        return e;
    }

    JDBCXADataSource getXADataSource() {
        return xaDataSource;
    }

    /**
     * Per the JDBC 3.0 spec, this commits the transaction for the specified
     * Xid, not necessarily for the transaction associated with this XAResource
     * object.
     *
     * @param xid Xid
     * @param onePhase boolean
     * @throws XAException on error
     */
    public void commit(Xid xid, boolean onePhase) throws XAException {
        getResource(xid).commitThis(onePhase);
    }
    /**
     * This commits the connection associated with <i>this</i> XAResource.
     *
     * @throws XAException generically, since the more specific exceptions
     *   require a JTA API to compile.
     * @param onePhase boolean
     */
    public synchronized void commitThis(boolean onePhase) throws XAException {

        if (state == XA_STATE_ROLLED_BACK) {
            throw newException(
                XAException.XA_HEURRB,
                "Transaction has been rolled back");
        }

        if (onePhase && state == XA_STATE_PREPARED) {
            throw newException(
                XAException.XAER_PROTO,
                "Transaction is in a 2-phase state when 1-phase is requested");
        }

        if ((!onePhase) && state != XA_STATE_PREPARED) {
            throw newException(
                XAException.XAER_PROTO,
                "Attempt to do a 2-phase commit when "
                + "transaction is not prepared");
        }

        // there is nothing to commit
        if (xid == null) {
            return;
        }

        if (isRollbackOnly) {
            rollbackThis();

            throw newException(
                XAException.XA_RBROLLBACK,
                "Transaction has been marked for rollback");
        }

        try {
            connection.commit();    // real/phys.
        } catch (SQLException se) {
            if (!onePhase && isRolledBack(se)) {

                // other branches may be committed, forget() is called later
                state = XA_STATE_ROLLED_BACK;

                throw newException(XAException.XA_HEURRB, se);
            }

            dispose();

            throw newException(
                isRolledBack(se)
                ? XAException.XA_RBROLLBACK
                : getErrorCode(se),
                se);
        }

        dispose();
    }
    private void dispose() {

        state = XA_STATE_DISPOSED;

        xaDataSource.removeResource(xid);

        xid            = null;
        isRollbackOnly = false;
        isSuspended    = false;

        try {
            if (isClosePending) {
                connection.closeFully();
            } else if (isResetPending) {
                isResetPending = false;

                connection.reset();
            } else {
                connection.setAutoCommit(
                    originalAutoCommitMode);    // real/phys.
            }
        } catch (SQLException se) {

            // the connection is lost, which has no effect on the transaction
        }
    }
    public synchronized void end(Xid xid, int flags) throws XAException {

        validateXid(xid);

        switch (flags) {

            case XAResource.TMNOFLAGS :
            case XAResource.TMSUCCESS :
            case XAResource.TMSUSPEND :
            case XAResource.TMFAIL :
                break;

            default :
                throw newException(XAException.XAER_INVAL, "Invalid flags");
        }

        // a suspended transaction can end without start()
        if (state != XA_STATE_STARTED
                && !(isSuspended && flags != XAResource.TMSUSPEND)) {
            throw newException(
                XAException.XAER_PROTO,
                "Invalid XAResource state");
        }

        if (flags == XAResource.TMFAIL) {
            isRollbackOnly = true;
        }

        isSuspended = flags == XAResource.TMSUSPEND;
        state       = XA_STATE_ENDED;
    }
    /**
     * The XAResource API spec indicates implies that this is only for 2-phase
     * transactions. I guess that one-phase transactions need to call rollback()
     * to abort. I think we want this JDBCXAResource instance to be
     * garbage-collectable after (a) this method is called, and (b) the tx
     * manager releases its handle to it.
     *
     * @param xid Xid
     * @throws XAException on error
     */
    public void forget(Xid xid) throws XAException {
        getResource(xid).forgetThis();
    }

    private synchronized void forgetThis() throws XAException {

        if (state != XA_STATE_ROLLED_BACK) {
            throw newException(
                XAException.XAER_PROTO,
                "Attempted to forget a XAResource that "
                + "is not in a heuristically completed state");
        }

        dispose();
    }
    /**
     * Transactions have no time limit, setTransactionTimeout returns false.
     *
     * @throws XAException on error
     * @return 0, no limit
     */
    public int getTransactionTimeout() throws XAException {
        return 0;
    }

    /**
     * Returns true only for the resource of the same connection. The sessions
     * of two connections to the same database cannot share a transaction, so
     * the transaction manager must use a branch for each of them.
     *
     * @param xares XAResource
     * @return whether both have the same connection
     * @throws XAException on error
     */
    public boolean isSameRM(XAResource xares) throws XAException {

        if (!(xares instanceof JDBCXAResource)) {
            return false;
        }

        return connection == ((JDBCXAResource) xares).getConnection();
    }

    /**
     * Vote on whether to commit the global transaction. We assume Xid may be
     * different from this, as in commit() method.
     *
     * @throws XAException to vote negative.
     * @return commitType of XA_RDONLY or XA_OK. (Actually only XA_OK now).
     * @param xid Xid
     */
    public int prepare(Xid xid) throws XAException {
        return getResource(xid).prepareThis();
    }
    public synchronized int prepareThis() throws XAException {

        /*
         * @todo:  May improve performance to return XA_RDONLY whenever
         * possible, but I don't know.
         * Could determine this by checking if DB instance is in RO mode,
         * or perhaps (with much difficulty) to determine if there have
         * been any modifications performed.
         */
        if (state != XA_STATE_ENDED) {
            throw newException(
                XAException.XAER_PROTO,
                "Invalid XAResource state");
        }

        SQLException error = null;

        try {
            if (connection.isClosed()) {
                error = JDBCUtil.connectionClosedException();
            } else {
                connection.getSession().prepareCommit();
            }
        } catch (HsqlException e) {
            error = JDBCUtil.sqlException(e);
        } catch (SQLException e) {
            error = e;
        }

        if (isRollbackOnly || error != null) {

            // the transaction manager does not call rollback() after this
            try {
                rollbackThis();
            } catch (XAException e) {

                // the session does not work any more
            }

            XAException e = newException(
                XAException.XA_RBROLLBACK,
                "Transaction has been rolled back");

            if (error != null) {
                e.initCause(error);
            }

            throw e;
        }

        state = XA_STATE_PREPARED;

        return XA_OK;
    }
    /**
     * Obtain a list of Xids of the current <i>resource manager</i> for
     * XAResources currently in the 'prepared' * state. According to the JDBC
     * 3.0 spec, the Xids of a specific resource manager are those of the same
     * XADataSource.
     *
     * @param flag int
     * @throws XAException on error
     * @return Xid[]
     */
    public Xid[] recover(int flag) throws XAException {

        if ((flag & ~(XAResource.TMSTARTRSCAN | XAResource.TMENDRSCAN)) != 0) {
            throw newException(XAException.XAER_INVAL, "Invalid flags");
        }

        // all are returned by the first call of a scan
        if ((flag & XAResource.TMSTARTRSCAN) == 0) {
            return new Xid[0];
        }

        return xaDataSource.getPreparedXids();
    }
    /**
     * Per the JDBC 3.0 spec, this rolls back the transaction for the specified
     * Xid, not necessarily for the transaction associated with this XAResource
     * object.
     *
     * @param xid Xid
     * @throws XAException on error
     */
    public void rollback(Xid xid) throws XAException {
        getResource(xid).rollbackThis();
    }
    /**
     * This rolls back the connection associated with <i>this</i> XAResource.
     *
     * @throws javax.transaction.xa.XAException generically, since the more
     * specific exceptions require a JTA API to compile.
     */

    /* @throws javax.transaction.HeuristicCommitException
     *         if work was committed.
     * @throws javax.transaction.HeuristicMixedException
     *         if some work was committed and some work was rolled back
     */
    public synchronized void rollbackThis() throws XAException {

        if (state == XA_STATE_ROLLED_BACK) {
            dispose();

            return;
        }

        if (state != XA_STATE_PREPARED && state != XA_STATE_ENDED) {
            throw newException(
                XAException.XAER_PROTO,
                "Invalid XAResource state");
        }

        XAException error = null;

        try {
            connection.rollback();    // real/phys.
        } catch (SQLException se) {

            // a session that has ended has rolled the transaction back
            String state = se.getSQLState();

            if (!isRolledBack(se) && !state.startsWith("08")) {
                error = newException(XAException.XAER_RMERR, se);
            }
        }

        dispose();

        if (error != null) {
            throw error;
        }
    }
    /**
     *
     * @param seconds int
     * @throws XAException on error
     * @return boolean
     */
    public boolean setTransactionTimeout(int seconds) throws XAException {
        return false;
    }

    public synchronized void start(Xid xid, int flags) throws XAException {

        JDBCXID id = getId(xid);

        if (flags != XAResource.TMNOFLAGS && flags != XAResource.TMJOIN
                && flags != XAResource.TMRESUME) {
            throw newException(XAException.XAER_INVAL, "Invalid flags");
        }

        if (xaDataSource == null) {
            throw newException(
                XAException.XAER_RMERR,
                "JDBCXAResource has not been associated with a XADataSource");
        }

        forgetRolledBack();

        JDBCXAResource other = xaDataSource.getResource(id);

        if (other != null && flags == XAResource.TMNOFLAGS) {
            throw newException(
                XAException.XAER_DUPID,
                "The Xid is already used");
        }

        if (state != XA_STATE_INITIAL
                && state != XA_STATE_DISPOSED
                && state != XA_STATE_ENDED) {
            throw newException(
                XAException.XAER_PROTO,
                "Invalid XAResource state");
        }

        // each connection has its own session, and each session has only one
        // transaction
        if (this.xid != null && !this.xid.equals(id)) {
            throw newException(
                XAException.XAER_RMERR,
                "Another transaction of the connection has not been committed "
                + "or rolled back");
        }

        if (other != null && other != this) {
            throw newException(
                XAException.XAER_RMERR,
                "The transaction uses another connection");
        }

        if (flags == XAResource.TMRESUME && !isSuspended) {
            throw newException(
                this.xid == null
                ? XAException.XAER_NOTA
                : XAException.XAER_PROTO,
                "The transaction is not suspended");
        }

        // the same transaction goes on
        if (this.xid != null) {
            isSuspended = false;
            state       = XA_STATE_STARTED;

            return;
        }

        try {
            if (connection.isClosed() || connection.getSession().isClosed()) {
                throw JDBCUtil.connectionClosedException();
            }

            originalAutoCommitMode = connection.getAutoCommit();

            // real/phys.
            if (originalAutoCommitMode) {
                connection.setAutoCommit(false);
            }
        } catch (SQLException se) {
            throw newException(getErrorCode(se), se);
        }

        // another thread may use the same one at the same time
        if (!xaDataSource.addNewResource(id, this)) {
            try {
                connection.setAutoCommit(originalAutoCommitMode);
            } catch (SQLException se) {

                // the connection is lost
            }

            throw newException(
                XAException.XAER_DUPID,
                "The Xid is already used");
        }

        this.xid = id;
        state    = XA_STATE_STARTED;
    }
    JDBCConnection getConnection() {
        return this.connection;
    }
}
