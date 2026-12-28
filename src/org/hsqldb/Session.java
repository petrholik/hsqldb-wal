/* Copyright (c) 2001-2026, The HSQL Development Group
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


package org.hsqldb;

import java.text.SimpleDateFormat;

import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Random;
import java.util.TimeZone;
import java.util.concurrent.locks.ReentrantLock;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.jdbc.JDBCDriver;
import org.hsqldb.lib.ArrayUtil;
import org.hsqldb.lib.CountUpDownLatch;
import org.hsqldb.lib.HsqlArrayList;
import org.hsqldb.lib.HsqlDeque;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.lib.SimpleLog;
import org.hsqldb.map.ValuePool;
import org.hsqldb.navigator.RowSetNavigator;
import org.hsqldb.navigator.RowSetNavigatorClient;
import org.hsqldb.persist.HsqlDatabaseProperties;
import org.hsqldb.persist.HsqlProperties;
import org.hsqldb.persist.PersistentStore;
import org.hsqldb.result.Result;
import org.hsqldb.result.ResultConstants;
import org.hsqldb.result.ResultLob;
import org.hsqldb.result.ResultProperties;
import org.hsqldb.rights.Grantee;
import org.hsqldb.rights.User;
import org.hsqldb.types.BlobDataID;
import org.hsqldb.types.ClobDataID;
import org.hsqldb.types.DateTimeType;
import org.hsqldb.types.HsqlDateTime;
import org.hsqldb.types.TimeData;
import org.hsqldb.types.TimestampData;
import org.hsqldb.types.Type;
import org.hsqldb.types.TypedComparator;

/**
 * Implementation of SQL sessions.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.5
 * @since 1.7.0
 */
public class Session implements SessionInterface {

    //
    private volatile boolean isClosed;
    private boolean          isTransactionLost;

    //
    public Database       database;
    private final User    sessionUser;
    private volatile User user;
    private Grantee       role;

    // transaction support
    public boolean                 isReadOnlyDefault;
    int isolationLevelDefault = SessionInterface.TX_READ_COMMITTED;
    int isolationLevel        = SessionInterface.TX_READ_COMMITTED;
    boolean                        isReadOnlyIsolation;
    int                            actionIndex;
    long                           actionStartSCN;
    long                           actionSCN;
    long                           transactionSCN;
    boolean                        isReadOnlyTransaction;
    long                           transactionEndSCN;
    boolean                        txConflictRollback;
    boolean                        txInterruptRollback;
    volatile boolean               isPreTransaction;
    volatile boolean               isTransaction;
    boolean                        isBatch;
    volatile boolean               abortAction;
    volatile boolean               abortTransaction;
    volatile boolean               redoAction;

    /** held while a request is executed or an idle session is ended */
    private final ReentrantLock    requestLock = new ReentrantLock();

    /** guards the fields that other threads use to end the statement */
    private final Object           statementLock = new Object();

    /** true while a request of the connection is executed */
    private boolean                isExecuting;

    /** what other sessions want to happen when the request ends */
    private boolean                isRollbackRequested;
    private boolean                isCloseRequested;
    private boolean                isSchemaChanged;

    /** set when a statement of a Java routine has used the transaction */
    private boolean                isRoutineTransaction;

    /** set when the last commit could not be written to the log */
    HsqlException                  commitLogFailure;

    /** set when a statement of this session is written to the log */
    public boolean                 writtenToLog;
    HsqlArrayList<RowAction>       rowActionList;

    /** statements compiled before this point may use other session tables */
    private long                   sessionTablesTimestamp;
    volatile boolean               tempUnlocked;
    public OrderedHashSet<Session> waitedSessions;
    public OrderedHashSet<Session> waitingSessions;
    OrderedHashSet<Session>        tempSet;
    OrderedHashSet<RowActionBase>  actionSet;
    public CountUpDownLatch        latch = new CountUpDownLatch();
    TimeoutManager                 timeoutManager;

    // current settings
    final TimeZone              timeZone;
    TimeZone                    currentTimeZone;

    /** the time zone that a client over the network knows */
    private TimeZone            clientTimeZone;
    final String                zoneString;
    boolean                     isNetwork;
    private int                 sessionMaxRows;
    static final int            DEFAULT_OPTIMIZATION = 8;
    int                         sessionOptimization;
    private final long          sessionId;
    private final long          randomId;
    private boolean             ignoreCase;
    private final TimestampData connectTimestamp;

    // internal connection
    private JDBCConnection intConnection;

    // external connection
    private JDBCConnection extConnection;

    // schema
    public HsqlName currentSchema;
    public HsqlName loggedSchema;

    // query processing
    ParserCommand         parser;
    boolean               isProcessingScript;
    boolean               isProcessingLog;
    public SessionContext sessionContext;
    int                   resultMaxMemoryRows;

    //
    public SessionData sessionData;

    //
    public StatementManager statementManager;

    //
    public Object special;
    public int    sessionTxId;

    /**
     * Constructs a new Session object.
     * @param  db the database to which this represents a connection
     * @param  user the initial user
     * @param  autocommit the initial autocommit value
     * @param  readonly the initial readonly value
     * @param  id the session identifier, as known to the database
     * @param  zone the TimeZone
     */
    Session(
            Database db,
            User user,
            boolean autocommit,
            boolean readonly,
            long id,
            TimeZone zone) {

        this.database    = db;
        this.sessionUser = user;
        this.sessionId   = id;
        this.timeZone    = zone;
        clientTimeZone   = zone;
        this.zoneString  = zone.getID();
        randomId         = database.secureRandomGen.nextLong();
        rowActionList    = new HsqlArrayList<>(new RowAction[128], 0, true);
        waitedSessions   = new OrderedHashSet<>();
        waitingSessions  = new OrderedHashSet<>();
        tempSet          = new OrderedHashSet<>();
        actionSet        = new OrderedHashSet<>();
        parser           = new ParserCommand(this, new Scanner());
        sessionData      = new SessionData(database, this);
        statementManager = new StatementManager(this);
        timeoutManager   = new TimeoutManager();

        initialiseSettings(autocommit, readonly);

        connectTimestamp = getCurrentTimestamp();
    }

    /**
     * All that a user of the session can change, for a new session and for one
     * that is reset. It includes the session variables and tables.
     */
    private void initialiseSettings(boolean autocommit, boolean readonly) {

        user                        = sessionUser;
        role                        = null;
        isolationLevelDefault       = database.defaultIsolationLevel;
        isolationLevel              = isolationLevelDefault;
        isReadOnlyIsolation = isolationLevel
                              == SessionInterface.TX_READ_UNCOMMITTED;
        isReadOnlyDefault           = readonly;
        txConflictRollback          = database.txConflictRollback;
        txInterruptRollback         = database.txInterruptRollback;
        ignoreCase                  = database.sqlIgnoreCase;
        sessionMaxRows              = 0;
        sessionOptimization         = DEFAULT_OPTIMIZATION;
        randomGenerator             = new Random();
        seed                        = null;
        sessionContext              = new SessionContext(this);
        sessionContext.isAutoCommit = autocommit;
        sessionContext.isReadOnly   = isReadOnlyDefault;

        setResultMemoryRowCount(database.getResultMaxMemoryRows());
        resetSchema();
        resetTimeZone();
    }

    void resetSchema() {

        // another session may close this one at any time
        User current = user;

        loggedSchema = null;

        if (current != null) {
            currentSchema = current.getInitialOrDefaultSchema();
        }
    }

    /**
     *  Retrieves the session identifier for this Session.
     *
     * @return the session identifier for this Session
     */
    public long getId() {
        return sessionId;
    }

    public long getRandomId() {
        return randomId;
    }

    /**
     * Closes this Session.
     */
    public synchronized void close() {

        if (isClosed) {
            return;
        }

        isTransactionLost = rowActionList.size() > 0 || abortTransaction;

        rollback(false);

        // a session that wrote nothing to the log has nothing to end there;
        // logging it would also mark the log as modified
        if (writtenToLog) {
            try {
                database.logger.writeOtherStatement(
                    this,
                    Tokens.T_DISCONNECT);
            } catch (HsqlException e) {}
        }

        sessionData.closeAllNavigators();
        sessionData.persistentStoreCollection.release();
        statementManager.reset();

        // keep sessionContext and sessionData
        rowActionList.clear();

        isClosed                    = true;
        user                        = null;
        sessionContext.savepoints   = null;
        sessionContext.lastIdentity = null;
        intConnection               = null;

        database.sessionManager.removeSession(this);
        database.closeIfLast();

        database = null;
    }

    private void checkOpen() {

        if (isClosed) {
            throw Error.error(ErrorCode.X_08503);
        }
    }

    /**
     * The changes that were not committed when another session or the database
     * closed this session cannot be committed any more.
     */
    private void checkTransactionLost() {

        if (isTransactionLost) {
            throw Error.error(ErrorCode.X_08503);
        }
    }

    /**
     * Retrieves whether this Session is closed.
     *
     * @return true if this Session is closed
     */
    public boolean isClosed() {
        return isClosed;
    }

    public synchronized void setIsolationDefault(int level) {

        if (level == SessionInterface.TX_READ_UNCOMMITTED) {
            level = SessionInterface.TX_READ_COMMITTED;
        }

        if (level == isolationLevelDefault) {
            return;
        }

        isolationLevelDefault = level;

        if (!isInMidTransaction()) {
            isolationLevel      = isolationLevelDefault;
            isReadOnlyIsolation = false;
        }
    }

    /**
     * sets ISOLATION for the next transaction only
     */
    public void setIsolation(int level) {

        if (isInMidTransaction()) {
            throw Error.error(ErrorCode.X_25001);
        }

        isReadOnlyIsolation = level == SessionInterface.TX_READ_UNCOMMITTED;

        if (isReadOnlyIsolation) {
            level = SessionInterface.TX_READ_COMMITTED;
        }

        isolationLevel = level;
    }

    public synchronized int getIsolation() {
        return isolationLevel;
    }

    /**
     * Setter for iLastIdentity attribute.
     *
     * @param  i the new value
     */
    void setLastIdentity(Number i) {
        sessionContext.lastIdentity = i;
    }

    /**
     * Getter for iLastIdentity attribute.
     *
     * @return the current value
     */
    public Number getLastIdentity() {
        return sessionContext.lastIdentity;
    }

    /**
     * Retrieves the Database instance to which this
     * Session represents a connection.
     *
     * @return the Database object to which this Session is connected
     */
    public Database getDatabase() {
        return database;
    }

    /**
     * Retrieves the name, as known to the database, of the
     * user currently controlling this Session.
     *
     * @return the name of the user currently connected within this Session
     */
    public String getUsername() {
        return user.getName().getNameString();
    }

    /**
     * Retrieves the User object representing the user currently controlling
     * this Session.
     *
     * @return this Session's User object
     */
    public User getUser() {
        return user;
    }

    public Grantee getGrantee() {
        return user;
    }

    public Grantee getRole() {
        return role;
    }

    /**
     * Sets this Session's User object to the one specified by the
     * user argument.
     *
     * @param  user the new User object for this session
     */
    public void setUser(User user) {
        this.user = user;
    }

    public void setRole(Grantee role) {
        this.role = role;
    }

    int getMaxRows() {
        return sessionContext.currentMaxRows;
    }

    /**
     * The SQL command SET MAXROWS n will override the Statement.setMaxRows(n)
     * for the next direct statement only
     *
     * NB this is dedicated to the SET MAXROWS sql statement and should not
     * otherwise be called. (fredt@users)
     */
    void setSQLMaxRows(int rows) {
        sessionMaxRows = rows;
    }

    void setFeature(String feature, boolean value) {

        int number = 8;

        if (value) {
            sessionOptimization |= number;
        } else {
            sessionOptimization &= ~number;
        }
    }

    /**
     * Checks whether this Session's current User has the privileges of
     * the ADMIN role.
     */
    void checkAdmin() {
        user.checkAdmin();
    }

    /**
     * This is used for reading - writing to existing tables.
     */
    void checkReadWrite() {
        if (sessionContext.isReadOnly || isReadOnlyIsolation) {
            throw Error.error(ErrorCode.X_25006);
        }
    }

    /**
     * This is used for creating new database objects such as tables.
     */
    void checkDDLWrite() {

        if (isProcessingScript || isProcessingLog) {
            return;
        }

        checkReadWrite();
    }

    public long getActionSCN() {
        return actionSCN;
    }

    /**
     *  Adds a delete action to the row and the transaction manager.
     *
     * @param  table the table of the row
     * @param  row the deleted row
     */
    public void addDeleteAction(
            Table table,
            PersistentStore store,
            Row row,
            int[] changedColumns) {

//        tempActionHistory.add("add delete action " + actionTimestamp);
        if (abortTransaction) {
            throw Error.error(ErrorCode.X_40001);
        }

        if (abortAction) {
            throw Error.error(ErrorCode.X_40502);
        }

        database.txManager.addDeleteAction(
            this,
            table,
            store,
            row,
            changedColumns);
    }

    void addInsertAction(
            Table table,
            PersistentStore store,
            Row row,
            int[] changedColumns) {

//        tempActionHistory.add("add insert to transaction " + actionTimestamp);
        database.txManager.addInsertAction(
            this,
            table,
            store,
            row,
            changedColumns);

        // abort only after adding so that the new row gets removed from indexes
        if (abortTransaction) {
            throw Error.error(ErrorCode.X_40001);
        }

        if (abortAction) {
            throw Error.error(ErrorCode.X_40502);
        }
    }

    public HsqlArrayList<RowAction> getRowActionList() {
        return rowActionList;
    }

    /**
     *  Setter for the autocommit attribute.
     *
     * @param  autocommit the new value
     */
    public synchronized void setAutoCommit(boolean autocommit) {

        if (isClosed) {
            checkTransactionLost();

            return;
        }

        if (sessionContext.depth > 0) {
            return;
        }

        if (sessionContext.isAutoCommit != autocommit) {
            commit(false);

            sessionContext.isAutoCommit = autocommit;
        }
    }

    public void setAutoCommitRows(int rows) {

        if (isClosed) {
            return;
        }

        if (sessionContext.depth > 0) {
            return;
        }

        sessionContext.autoCommitRows = rows;
    }

    public void beginAction(Statement cs) {

        actionIndex = rowActionList.size();

        database.txManager.beginAction(this, cs);
        database.txManager.beginActionResume(this);
    }

    public void endAction(Result result) {

//        tempActionHistory.add("endAction " + actionTimestamp);
        sessionData.persistentStoreCollection.clearStatementTables();

        if (result.mode == ResultConstants.ERROR) {
            sessionData.persistentStoreCollection.clearResultTables(actionSCN);
            database.txManager.rollbackAction(this);
        } else {
            sessionContext.diagnosticsVariables[ExpressionColumn.idx_row_count] =
                result.mode == ResultConstants.UPDATECOUNT
                ? Integer.valueOf(result.getUpdateCount())
                : ValuePool.INTEGER_0;

            database.txManager.completeActions(this);
        }

//        tempActionHistory.add("endAction ends " + actionTimestamp);
    }

    /**
     * Explicit start of transaction by user
     */
    public void startTransaction() {

        if (isInMidTransaction()) {
            throw Error.error(ErrorCode.X_25001);
        }

        database.txManager.beginTransaction(this);
    }

    public synchronized void startPhasedTransaction() {}

    /*
     * @todo - fredt - for two phased pre-commit - after this call, further
     * state changing calls should fail
     */
    public synchronized void prepareCommit() {

        if (isClosed) {
            throw Error.error(ErrorCode.X_08003);
        }

        if (!database.txManager.prepareCommitActions(this)) {

//            tempActionHistory.add("commit aborts " + actionTimestamp);
            rollbackNoCheck(false);

            throw Error.error(ErrorCode.X_40001);
        }
    }

    /**
     * Commits any uncommitted transaction this Session may have open
     */
    public synchronized void commit(boolean chain) {

//        tempActionHistory.add("commit " + actionTimestamp);
        if (isClosed) {
            checkTransactionLost();

            return;
        }

        if (sessionContext.depth > 0) {
            return;
        }

        if (isTransaction || abortTransaction) {
            if (!database.txManager.commitTransaction(this)) {

                // tempActionHistory.add("commit aborts " + actionTimestamp);
                rollbackNoCheck(chain);

                throw Error.error(ErrorCode.X_40001);
            }
        } else if (logSequences()) {
            database.logger.writeCommitStatement(this);

            commitLogFailure = database.logger.getLogFailure();
        }

        endTransaction(true, chain);

        if (commitLogFailure != null) {
            HsqlException e = commitLogFailure;

            commitLogFailure = null;

            // the changes are committed in memory but may not be durable
            throw Error.error(
                e,
                ErrorCode.FILE_IO_ERROR,
                "commit not written to the log, restart the database");
        }

        if (database != null
                && !sessionUser.isSystem()
                && database.logger.needsCheckpointReset()) {
            database.checkpointRunner.start();
        }
    }

    /**
     * Rolls back any uncommitted transaction this Session may have open.
     */
    public synchronized void rollback(boolean chain) {

        //        tempActionHistory.add("rollback " + actionTimestamp);
        if (sessionContext.depth > 0) {
            return;
        }

        rollbackNoCheck(chain);
    }

    synchronized void rollbackNoCheck(boolean chain) {

        if (isClosed) {
            return;
        }

        if (isTransaction || isPreTransaction) {
            database.txManager.rollback(this);
        }

        endTransaction(false, chain);
    }

    private void endTransaction(boolean commit, boolean chain) {

        synchronized (statementLock) {

            // no other statement of the current request is executed
            abortTransaction = isRollbackRequested;
        }

        transactionUTCSet = false;

        sessionContext.resetStack();
        sessionContext.savepoints.clear();
        sessionContext.savepointTimestamps.clear();
        rowActionList.clear();
        sessionData.persistentStoreCollection.clearTransactionTables();
        sessionData.closeAllTransactionNavigators();

        if (!chain) {
            sessionContext.isReadOnly = isReadOnlyDefault;

            setIsolation(isolationLevelDefault);
        }

        if (database.logger.getSqlEventLogLevel() > SimpleLog.LOG_NONE) {
            Statement endTX = commit
                              ? StatementSession.commitNoChainStatement
                              : StatementSession.rollbackNoChainStatement;

            database.logger.logStatementEvent(
                this,
                endTX,
                null,
                Result.updateZeroResult,
                SimpleLog.LOG_SQL_BASIC);
        }

/* debug 190
        tempActionHistory.add("transaction ends " + actionTimestamp);
        tempActionHistory.clear();
*/
    }

    /**
     * Rolls back the transaction, clears all structures and resets all
     * settings to those of a new session. Used when a connection is returned
     * to a pool and by ALTER SESSION RESET ALL.
     */
    public synchronized void resetSession() {

        checkOpen();

        rollbackNoCheck(false);
        sessionData.closeAllNavigators();
        sessionData.persistentStoreCollection.clearAllTables();
        sessionData.clearCurrentValues();
        sessionData.releaseAllLobs();
        statementManager.reset();

        // an old statement must not use the removed variables and tables
        if (sessionContext.hasDefinitions()) {
            setSessionTablesTimestamp();
        }

        int currentMaxRows = sessionContext.currentMaxRows;

        initialiseSettings(true, database.databaseReadOnly);

        // the limit of the request in which the session is reset
        sessionContext.currentMaxRows = currentMaxRows;

        // unknown, because only new clients reset it too
        clientTimeZone = null;
    }

    /**
     *  Registers a transaction SAVEPOINT. A new SAVEPOINT with the
     *  name of an existing one replaces the old SAVEPOINT.
     *
     * @param  name name of the savepoint
     */
    public synchronized void savepoint(String name) {

        checkOpen();

        int index = sessionContext.savepoints.getIndex(name);

        if (index != -1) {
            sessionContext.savepoints.remove(name);
            sessionContext.savepointTimestamps.remove(index);
        }

        actionSCN = database.txManager.getNextSystemChangeNumber();

        sessionContext.savepoints.add(
            name,
            ValuePool.getInt(rowActionList.size()));
        sessionContext.savepointTimestamps.addLast(actionSCN);
    }

    /**
     *  Performs a partial transaction ROLLBACK to savepoint.
     *
     * @param  name name of savepoint
     */
    public synchronized void rollbackToSavepoint(String name) {

        checkOpen();

        int index = sessionContext.savepoints.getIndex(name);

        if (index < 0) {
            throw Error.error(ErrorCode.X_3B001, name);
        }

        database.txManager.rollbackSavepoint(this, index);
    }

    /**
     * Performs a partial transaction ROLLBACK of current savepoint level.
     */
    public synchronized void rollbackToSavepoint() {

        checkOpen();

        database.txManager.rollbackSavepoint(this, 0);
    }

    public synchronized void rollbackAction(int start, long timestamp) {

        if (isClosed) {
            return;
        }

        database.txManager.rollbackPartial(this, start, timestamp);
    }

    /**
     * Releases a savepoint
     *
     * @param  name name of savepoint
     */
    public synchronized void releaseSavepoint(String name) {

        checkOpen();

        // remove this and all later savepoints
        int index = sessionContext.savepoints.getIndex(name);

        if (index < 0) {
            throw Error.error(ErrorCode.X_3B001, name);
        }

        while (sessionContext.savepoints.size() > index) {
            sessionContext.savepoints.removeEntry(
                sessionContext.savepoints.size() - 1);
            sessionContext.savepointTimestamps.removeLast();
        }
    }

    public boolean isInMidTransaction() {
        return isTransaction;
    }

    public void setNoSQL() {
        sessionContext.noSQL = true;
    }

    public void setIgnoreCase(boolean mode) {
        ignoreCase = mode;
    }

    public boolean isIgnorecase() {
        return ignoreCase;
    }

    /**
     * sets READ ONLY for next transaction / subtransaction only
     *
     * @param  readonly the new value
     */
    public void setReadOnly(boolean readonly) {

        if (!readonly && database.databaseReadOnly) {
            throw Error.error(ErrorCode.DATABASE_IS_READONLY);
        }

        if (isInMidTransaction()) {
            throw Error.error(ErrorCode.X_25001);
        }

        sessionContext.isReadOnly = readonly;
    }

    public synchronized void setReadOnlyDefault(boolean readonly) {

        if (!readonly && database.databaseReadOnly) {
            throw Error.error(ErrorCode.DATABASE_IS_READONLY);
        }

        isReadOnlyDefault = readonly;

        if (!isInMidTransaction()) {
            sessionContext.isReadOnly = isReadOnlyDefault;
        }
    }

    /**
     *  Getter for readonly attribute.
     *
     * @return the current value
     */
    public boolean isReadOnly() {
        return sessionContext.isReadOnly || isReadOnlyIsolation;
    }

    /**
     * Returns the change number up to which a REPEATABLE READ or SERIALIZABLE
     * transaction sees the changes of the others. With MVLOCKS, only the
     * read-only transactions use the snapshot of their start. The others lock
     * the tables they read until they end, and must see all that was committed
     * before they got the lock.
     */
    long getSnapshotSCN() {

        if (database.txManager.getTransactionControl()
                == TransactionManager.MVLOCKS && !isReadOnlyTransaction) {
            return actionSCN;
        }

        return transactionSCN;
    }

    public synchronized boolean isReadOnlyDefault() {
        return isReadOnlyDefault;
    }

    /**
     *  Getter for autoCommit attribute.
     *
     * @return the current value
     */
    public synchronized boolean isAutoCommit() {
        return sessionContext.isAutoCommit;
    }

    public synchronized int getStreamBlockSize() {
        return lobStreamBlockSize;
    }

    /**
     * Retrieves an internal Connection object equivalent to the one
     * that created this Session.
     *
     * @return  internal connection.
     */
    JDBCConnection getInternalConnection() {

        if (intConnection == null) {
            intConnection = new JDBCConnection(this);
        }

        JDBCDriver.driverInstance.threadConnection.set(intConnection);

        return intConnection;
    }

    void releaseInternalConnection() {
        if (sessionContext.depth == 0) {
            JDBCDriver.driverInstance.threadConnection.set(null);
        }
    }

    /**
     * Retrieves the external JDBC connection
     */
    public JDBCConnection getJDBCConnection() {
        return extConnection;
    }

    public void setJDBCConnection(JDBCConnection connection) {
        extConnection = connection;
    }

    public String getDatabaseUniqueName() {
        return database.getNameString();
    }

// campbell-burnet@users 20020810 metadata 1.7.2
//----------------------------------------------------------------
// more efficient for MetaData concerns than checkAdmin

    /**
     * Getter for admin attribute.
     *
     * @return the current value
     */
    public boolean isAdmin() {
        return user.isAdmin();
    }

    /**
     * Getter for connectTime attribute.
     *
     * @return the value
     */
    public TimestampData getConnectTimestamp() {
        return connectTimestamp;
    }

    /**
     * Count of actions in current transaction.
     *
     * @return the current value
     */
    public int getTransactionSize() {
        return rowActionList.size();
    }

    /**
     * Returns the time of the last change of the schemas or of the tables of
     * this session. The statements compiled before must be compiled again.
     */
    long getSchemaChangeTimestamp() {
        return Math.max(
            database.schemaManager.getSchemaChangeTimestamp(),
            sessionTablesTimestamp);
    }

    /**
     * Sets the timestamp after a table of this session is declared or dropped.
     */
    void setSessionTablesTimestamp() {
        sessionTablesTimestamp =
            database.txManager.getNextSystemChangeNumber();
    }

    public long getTransactionSCN() {
        return transactionSCN;
    }

    public Statement compileStatement(String sql, int props) {

        // taken before the schema objects are looked up, as the schema may
        // change while the statement is compiled
        long timestamp = database.txManager.getSystemChangeNumber();

        parser.reset(this, sql);

        Statement cs = parser.compileStatement(props);

        cs.setCompileTimestamp(timestamp);

        return cs;
    }

    public Statement compileStatement(String sql) {

        parser.reset(this, sql);

        Statement cs = parser.compileStatement(
            ResultProperties.defaultPropsValue);

        cs.setCompileTimestamp(Long.MAX_VALUE);

        return cs;
    }

    /**
     * Executes the command encapsulated by the cmd argument.
     *
     * @param cmd the command to execute
     * @return the result of executing the command
     */
    public Result execute(Result cmd) {

        // a routine uses the session of the statement that executes it
        if (requestLock.isHeldByCurrentThread()) {
            return executeRequest(cmd);
        }

        requestLock.lock();

        try {
            synchronized (statementLock) {
                isExecuting = true;
            }

            synchronized (this) {
                try {
                    return executeRequest(cmd);
                } finally {
                    sessionData.releaseRequestLobs();
                    endRequest();
                }
            }
        } finally {
            requestLock.unlock();
        }
    }

    /**
     * Executes a statement of the database itself in the same way as a request
     * of a user. The shutdown of the database then waits for its end before it
     * closes the session.
     */
    Result executeSystemRequest(Statement cs) {

        requestLock.lock();

        try {
            synchronized (statementLock) {
                isExecuting = true;
            }

            synchronized (this) {
                try {
                    if (isClosed) {
                        return Result.newErrorResult(
                            Error.error(ErrorCode.X_08503));
                    }

                    return executeCompiledStatement(
                        cs,
                        ValuePool.emptyObjectArray,
                        0);
                } finally {
                    endRequest();
                }
            }
        } finally {
            requestLock.unlock();
        }
    }

    /**
     * Ends the transaction or the session when another session has requested
     * this while the request was executed.
     */
    private void endRequest() {

        boolean isRollback;
        boolean isClose;

        synchronized (statementLock) {
            isRollback          = isRollbackRequested;
            isClose             = isCloseRequested;
            isRollbackRequested = false;
            isCloseRequested    = false;
            isExecuting         = false;
            abortAction         = false;

            // its transaction has been rolled back and it has failed
            if (isRollback && !isTransaction) {
                abortTransaction = false;
            }
        }

        if (isClosed) {
            return;
        }

        if (isClose) {
            close();
        } else if (isRollback) {
            rollbackByOther();
        }
    }

    /**
     * Rolls back the transaction on the request of another session. The next
     * statement or commit fails, otherwise only the changes that are made
     * after the rollback would be committed.
     */
    private void rollbackByOther() {

        boolean isLost = isInMidTransaction();

        rollbackNoCheck(true);

        abortTransaction = isLost;
    }

    /**
     * Called by another session to roll back the transaction of this session,
     * or to close it if it has no transaction. Returns false if a request is
     * executed. This method does not wait for its end, because the request may
     * wait for the other session.
     */
    boolean endIdleSession(boolean isClose) {

        if (!requestLock.tryLock()) {
            return false;
        }

        try {
            synchronized (this) {
                if (isClose) {
                    if (!isInMidTransaction()) {
                        close();
                    }
                } else if (isInMidTransaction()) {
                    if (isExecuting) {

                        // the session has ended its own transaction
                        rollbackNoCheck(true);
                    } else {
                        rollbackByOther();
                    }
                }
            }
        } finally {
            requestLock.unlock();
        }

        return true;
    }

    /**
     * If a statement is executed, the session is closed at its end.
     */
    public void abort() {

        Database db = database;

        // null when the session has been closed
        if (db != null) {
            db.txManager.closeSession(this, true);
        }
    }

    /**
     * Called at the shutdown of the database. Closes the session, together
     * with its transaction. Returns false if another thread executes a
     * request.
     */
    boolean closeIdleSession() {

        if (!requestLock.tryLock()) {
            return false;
        }

        try {
            close();
        } finally {
            requestLock.unlock();
        }

        return true;
    }

    /**
     * Called at the shutdown of the database. The session is closed at the end
     * of the request. Returns false if no request is executed.
     */
    boolean requestClose(boolean isAbort) {

        synchronized (statementLock) {
            if (!isExecuting) {
                return false;
            }

            isCloseRequested = true;

            if (isAbort) {
                isRollbackRequested = true;
                abortTransaction    = !isSchemaChanged;
                abortAction         = true;
            }

            return true;
        }
    }

    /**
     * Called by another session to end the request that is executed together
     * with its transaction. A session with a transaction is closed only after
     * a request to roll it back. Returns false if no request is executed.
     */
    boolean abortRequest(boolean isClose) {

        synchronized (statementLock) {
            if (!isExecuting) {
                return false;
            }

            if (isClose) {
                if (isInMidTransaction() && !isRollbackRequested) {
                    return true;
                }

                isCloseRequested = true;
            }

            isRollbackRequested = true;
            abortTransaction    = !isSchemaChanged;
            abortAction         = true;

            return true;
        }
    }

    /**
     * A schema definition statement that has succeeded cannot be rolled back.
     * A request to end its transaction holds for the time after its commit.
     */
    private void setSchemaChanged(boolean isChanged) {

        synchronized (statementLock) {
            isSchemaChanged  = isChanged;
            abortTransaction = !isChanged && isRollbackRequested;
        }
    }

    /**
     * Called by another thread to end the statement that is executed or waits.
     * Returns false if there is none.
     */
    boolean abortStatement() {

        synchronized (statementLock) {
            if (!isExecuting) {
                return false;
            }

            abortAction = true;

            return true;
        }
    }

    /**
     * Returns the error for the statement if it has been cancelled or if its
     * transaction must be rolled back, or null.
     */
    Result getAbortResult() {

        if (abortTransaction) {
            return Result.newErrorResult(Error.error(ErrorCode.X_40001));
        }

        if (abortAction) {
            return Result.newErrorResult(Error.error(ErrorCode.X_40502));
        }

        return null;
    }

    /**
     * Returns an error of any request as its result. A server closes the
     * connection of the client when it gets an exception.
     */
    private Result executeRequest(Result cmd) {

        try {
            return performRequest(cmd);
        } catch (Throwable t) {
            return Result.newErrorResult(t);
        }
    }

    private Result performRequest(Result cmd) {

        if (isClosed) {
            return Result.newErrorResult(Error.error(ErrorCode.X_08503));
        }

        sessionContext.currentMaxRows = 0;
        isBatch                       = false;

        switch (cmd.mode) {

            case ResultConstants.LARGE_OBJECT_OP : {
                return performLOBOperation((ResultLob) cmd);
            }

            case ResultConstants.EXECUTE : {
                int maxRows = cmd.getUpdateCount();

                if (maxRows == -1) {
                    sessionContext.currentMaxRows = 0;
                } else {
                    sessionContext.currentMaxRows = maxRows;
                }

                Statement cs = cmd.statement;

                if (cs == null
                        || cs.compileTimestamp
                           < getSchemaChangeTimestamp()) {
                    long csid = cmd.getStatementID();

                    cs = statementManager.getStatement(csid);

                    cmd.setStatement(cs);

                    if (cs == null) {

                        // invalid sql has been removed already
                        return Result.newErrorResult(
                            Error.error(ErrorCode.X_07502));
                    }
                }

                Object[] pvals = (Object[]) cmd.valueData;
                Result result = executeCompiledStatement(
                    cs,
                    pvals,
                    cmd.queryTimeout);

                result = performPostExecute(cmd, result);

                return result;
            }

            // over the network, the statement does not exist any more
            case ResultConstants.EXECUTE_INVALID :
                return Result.newErrorResult(Error.error(ErrorCode.X_07502));

            case ResultConstants.BATCHEXECUTE : {
                isBatch = true;

                Result result = executeCompiledBatchStatement(cmd);

                result = performPostExecute(cmd, result);

                return result;
            }

            case ResultConstants.EXECDIRECT : {
                Result result = executeDirectStatement(cmd);

                result = performPostExecute(cmd, result);

                return result;
            }

            case ResultConstants.BATCHEXECDIRECT : {
                isBatch = true;

                Result result = executeDirectBatchStatement(cmd);

                result = performPostExecute(cmd, result);

                return result;
            }

            case ResultConstants.PREPARE : {
                Statement cs;

                try {
                    cs = statementManager.compile(cmd);
                } catch (Throwable t) {
                    String errorString = cmd.getMainString();

                    return Result.newErrorResult(t, errorString);
                }

                Result result = Result.newPrepareResponse(cs);

                if (cs.getType() == StatementTypes.SELECT_CURSOR
                        || cs.getType() == StatementTypes.CALL) {
                    sessionData.setResultSetProperties(cmd, result);
                }

                result = performPostExecute(cmd, result);

                return result;
            }

            case ResultConstants.RESETSESSION : {
                resetSession();

                return Result.updateZeroResult;
            }

            case ResultConstants.CLOSE_RESULT : {
                closeNavigator(cmd.getResultId());

                return Result.updateZeroResult;
            }

            case ResultConstants.UPDATE_RESULT : {
                Result result = this.executeResultUpdate(cmd);

                result = performPostExecute(cmd, result);

                return result;
            }

            case ResultConstants.FREESTMT : {
                statementManager.freeStatement(cmd.getStatementID());

                return Result.updateZeroResult;
            }

            case ResultConstants.GETSESSIONATTR : {
                int id = cmd.getStatementType();

                return getAttributesResult(id);
            }

            case ResultConstants.SETSESSIONATTR : {
                return setAttributes(cmd);
            }

            case ResultConstants.ENDTRAN : {
                switch (cmd.getActionType()) {

                    case ResultConstants.TX_COMMIT :
                        try {
                            commit(false);
                        } catch (Throwable t) {
                            return Result.newErrorResult(t);
                        }

                        break;

                    case ResultConstants.TX_COMMIT_AND_CHAIN :
                        try {
                            commit(true);
                        } catch (Throwable t) {
                            return Result.newErrorResult(t);
                        }

                        break;

                    case ResultConstants.TX_ROLLBACK :
                        rollback(false);
                        break;

                    case ResultConstants.TX_ROLLBACK_AND_CHAIN :
                        rollback(true);
                        break;

                    case ResultConstants.TX_SAVEPOINT_NAME_RELEASE :
                        try {
                            String name = cmd.getMainString();

                            releaseSavepoint(name);
                        } catch (Throwable t) {
                            return Result.newErrorResult(t);
                        }

                        break;

                    case ResultConstants.TX_SAVEPOINT_NAME_ROLLBACK :
                        try {
                            rollbackToSavepoint(cmd.getMainString());
                        } catch (Throwable t) {
                            return Result.newErrorResult(t);
                        }

                        break;

                    case ResultConstants.PREPARECOMMIT :
                        try {
                            prepareCommit();
                        } catch (Throwable t) {
                            return Result.newErrorResult(t);
                        }

                        break;
                }

                return Result.updateZeroResult;
            }

            case ResultConstants.SETCONNECTATTR : {
                switch (cmd.getConnectionAttrType()) {

                    case ResultConstants.SQL_ATTR_SAVEPOINT_NAME :
                        try {
                            savepoint(cmd.getMainString());
                        } catch (Throwable t) {
                            return Result.newErrorResult(t);
                        }

                    // case ResultConstants.SQL_ATTR_AUTO_IPD
                    //   - always true
                    // default: throw - case never happens
                }

                return Result.updateZeroResult;
            }

            case ResultConstants.REQUESTDATA : {
                return sessionData.getDataResultSlice(
                    cmd.getResultId(),
                    cmd.getUpdateCount(),
                    cmd.getFetchSize());
            }

            case ResultConstants.DISCONNECT : {
                close();

                return Result.updateZeroResult;
            }

            default : {
                return Result.newErrorResult(
                    Error.runtimeError(ErrorCode.U_S0500, "Session"));
            }
        }
    }

    private Result performPostExecute(Result command, Result result) {

        if (result.mode == ResultConstants.DATA) {
            result = sessionData.getDataResultHead(command, result, isNetwork);
        }

/*
        else if (result.mode == ResultConstants.ERROR) {
            while (sessionContext.depth > 0) {
                sessionContext.pop();
            }
        }
*/
        boolean isZoneChanged = isNetwork
                                && !currentTimeZone.equals(clientTimeZone);
        boolean hasWarnings   = sqlWarnings != null && sqlWarnings.size() > 0;

        // the results without generated keys can be shared constants
        if ((isZoneChanged || hasWarnings)
                && result.mode == ResultConstants.UPDATECOUNT
                && result.getChainedResult() == null) {
            result = new Result(
                ResultConstants.UPDATECOUNT,
                result.getUpdateCount());
        }

        if (hasWarnings) {
            HsqlException[] warnings = getAndClearWarnings();

            result.addWarnings(warnings);
        }

        if (isZoneChanged) {
            result.addChainedResult(
                getSetAttributeResult(Attributes.INFO_TIMEZONE));

            clientTimeZone = currentTimeZone;
        }

        return result;
    }

    public RowSetNavigatorClient getRows(
            long navigatorId,
            int offset,
            int blockSize) {
        return sessionData.getRowSetSlice(navigatorId, offset, blockSize);
    }

    public synchronized void closeNavigator(long id) {
        sessionData.closeNavigator(id);
    }

    public Result executeDirectStatement(Result cmd) {

        String                   sql = cmd.getMainString();
        HsqlArrayList<Statement> list;
        HsqlArrayList<String>    parts   = new HsqlArrayList<>();
        int                      maxRows = cmd.getUpdateCount();

        if (maxRows == -1) {
            sessionContext.currentMaxRows = 0;
        } else if (sessionMaxRows == 0) {
            sessionContext.currentMaxRows = maxRows;
        } else {
            sessionContext.currentMaxRows = sessionMaxRows;
            sessionMaxRows                = 0;
        }

        try {
            list = parser.compileStatements(sql, cmd, parts);
        } catch (Throwable e) {
            return Result.newErrorResult(e);
        }

        Result  result    = null;
        boolean recompile = false;

        for (int i = 0; i < list.size(); i++) {
            Statement cs = list.get(i);

            if (isClosed) {
                result = Result.newErrorResult(Error.error(ErrorCode.X_08503));
                break;
            }

            try {
                if (recompile
                        || cs.getCompileTimestamp()
                           < getSchemaChangeTimestamp()) {
                    cs = compileStatement(
                        parts.get(i),
                        cmd.getExecuteProperties());
                }

                cs.setGeneratedColumnInfo(
                    this,
                    cmd.getGeneratedResultType(),
                    cmd.getGeneratedResultMetaData());
            } catch (Throwable e) {
                result = Result.newErrorResult(e);
                break;
            }

            result = executeCompiledStatement(
                cs,
                ValuePool.emptyObjectArray,
                cmd.queryTimeout);

            if (result.mode == ResultConstants.ERROR) {
                break;
            }

            // the current schema, the role, the time zone and other settings
            // that may have changed are used to compile the next statements
            recompile |= !isDataStatement(cs);
        }

        return result;
    }

    private static boolean isDataStatement(Statement cs) {

        switch (cs.getGroup()) {

            case StatementTypes.X_SQL_DATA :
            case StatementTypes.X_SQL_DATA_CHANGE :
            case StatementTypes.X_SQL_TRANSACTION :
            case StatementTypes.X_HSQLDB_TRANSACTION :
                return true;

            default :
                return false;
        }
    }

    public Result executeDirectStatement(String sql) {

        try {
            Statement cs = compileStatement(sql);
            Result result = executeCompiledStatement(
                cs,
                ValuePool.emptyObjectArray,
                0);

            return result;
        } catch (HsqlException e) {
            return Result.newErrorResult(e);
        }
    }

    public Result executeCompiledStatement(
            Statement cs,
            Object[] pvals,
            int timeout) {

        if (sessionContext.depth > 0) {

            // a part of the statement that executes the routine; when that
            // statement fails or is repeated, all its changes are undone
            int  outerActionIndex    = actionIndex;
            long outerActionStartSCN = actionStartSCN;
            long outerTimeout = timeoutManager.startNestedTimeout(timeout);

            try {
                return executeStatement(cs, pvals);
            } finally {
                actionIndex    = outerActionIndex;
                actionStartSCN = outerActionStartSCN;

                if (isTransaction) {
                    isRoutineTransaction = true;
                }

                timeoutManager.endNestedTimeout(outerTimeout);
            }
        }

        // the statements that follow in a cancelled request
        if (abortAction && !abortTransaction) {
            abortAction = false;

            return Result.newErrorResult(Error.error(ErrorCode.X_40502));
        }

        timeoutManager.startTimeout(timeout);

        boolean isError = true;

        try {
            Result result = executeStatement(cs, pvals);

            isError = result.isError();

            return result;
        } finally {
            timeoutManager.endTimeout();

            // when it was set too late, the next statement in the request ends
            if (isError) {
                abortAction = false;
            }
        }
    }

    private Result executeStatement(Statement cs, Object[] pvals) {

        Result r;

        // the application may have found out in another way
        boolean isRollback = sessionContext.depth == 0
                             && cs.getType() == StatementTypes.ROLLBACK_WORK;

        if (abortTransaction && !isRollback) {
            return handleAbortTransaction();
        }

        if (sessionContext.depth > 0) {
            if (sessionContext.noSQL || cs.isAutoCommitStatement()) {
                return Result.newErrorResult(Error.error(ErrorCode.X_46000));
            }
        }

        if (cs.isAutoCommitStatement()) {
            if (isReadOnly()) {
                return Result.newErrorResult(Error.error(ErrorCode.X_25006));
            }

            try {

                /* special autocommit for backward compatibility */
                commit(false);
            } catch (HsqlException e) {
                database.logger.logInfoEvent("Exception at commit");
            }

            if (abortTransaction) {
                return handleAbortTransaction();
            }
        }

        sessionContext.currentStatement = cs;
        sessionContext.invalidStatement = false;

        boolean isTX = cs.isTransactionStatement();

        if (!isTX) {
            actionSCN = database.txManager.getNextSystemChangeNumber();

            sessionContext.setDynamicArguments(pvals);

            // statements such as DISCONNECT may close the session
            if (database.logger.getSqlEventLogLevel()
                    >= SimpleLog.LOG_SQL_NORMAL) {
                database.logger.logStatementEvent(
                    this,
                    cs,
                    pvals,
                    Result.updateZeroResult,
                    SimpleLog.LOG_SQL_NORMAL);
            }

            int  startIndex = rowActionList.size();
            long startSCN   = actionSCN;

            if (sessionContext.depth == 0) {
                isRoutineTransaction = false;
            }

            r                               = cs.execute(this);
            sessionContext.currentStatement = null;
            sessionContext.invalidStatement = false;

            sessionData.persistentStoreCollection.clearStatementTables();

            // the transaction ended by another session
            if (abortTransaction
                    && sessionContext.depth == 0
                    && (isTransaction || r.isError())) {
                return handleAbortTransaction();
            }

            // the changes made by the Java routines that were called
            if (r.isError() && rowActionList.size() > startIndex) {
                rollbackAction(startIndex, startSCN);
            }

            if (sessionContext.depth == 0
                    && sessionContext.isAutoCommit
                    && !isClosed) {

                // the returned values of sequences must not be returned again
                boolean isSequence = sessionData.updatedSequences != null
                                     && !sessionData.updatedSequences.isEmpty();

                try {
                    if (r.isError()) {
                        if (isRoutineTransaction) {
                            rollbackNoCheck(false);
                        }
                    } else if (isRoutineTransaction || isSequence) {
                        commit(false);
                    }
                } catch (Exception e) {
                    return autoCommitErrorResult(e);
                }
            }

            return r;
        }

        repeatLoop:
        while (true) {
            actionIndex = rowActionList.size();

            database.txManager.beginAction(this, cs);

            if (redoAction) {
                redoAction = false;
                continue;
            }

            if (abortTransaction) {
                return handleAbortTransaction();
            }

            awaitLatch();

            // abortTransaction is set before abortAction by other sessions
            if (abortAction && !abortTransaction) {
                r = Result.newErrorResult(Error.error(ErrorCode.X_40502));

                endAction(r);

                // locks may have been given to it before it was cancelled
                if (!isTransaction) {
                    database.txManager.rollback(this);
                }

                break repeatLoop;
            }

            if (abortTransaction) {
                return handleAbortTransaction();
            }

            database.txManager.beginActionResume(this);

            // expiration check
            cs = sessionContext.currentStatement;

            if (sessionContext.invalidStatement) {
                r = Result.newErrorResult(Error.error(ErrorCode.X_07502));
                abortTransaction = true;
            } else {

                // tempActionHistory.add("sql execute " + cs.sql + " " + actionTimestamp + " " + rowActionList.size());
                sessionContext.setDynamicArguments(pvals);

                r = cs.execute(this);

                // tempActionHistory.add("sql execute end " + actionTimestamp + " " + rowActionList.size());
                if (database.logger.getSqlEventLogLevel()
                        >= SimpleLog.LOG_SQL_NORMAL) {
                    database.logger.logStatementEvent(
                        this,
                        cs,
                        pvals,
                        r,
                        SimpleLog.LOG_SQL_NORMAL);
                }
            }

            endAction(r);

            if (cs.isAutoCommitStatement() && !r.isError()) {
                setSchemaChanged(true);

                break repeatLoop;
            }

            if (abortTransaction) {
                break repeatLoop;
            }

            if (redoAction) {
                redoAction = false;

                awaitLatch();

                if (abortTransaction) {
                    break repeatLoop;
                }
            } else {
                break repeatLoop;
            }
        }

        if (abortTransaction) {
            return handleAbortTransaction();
        }

        if (sessionContext.depth == 0) {
            if (sessionContext.isAutoCommit || cs.isAutoCommitStatement()) {
                try {
                    if (r.mode == ResultConstants.ERROR) {
                        rollbackNoCheck(false);
                    } else {
                        commit(false);
                    }
                } catch (Exception e) {
                    return autoCommitErrorResult(e);
                } finally {
                    if (isSchemaChanged) {
                        setSchemaChanged(false);
                    }
                }
            } else if (sessionContext.autoCommitRows > 0) {
                if (rowActionList.size() > sessionContext.autoCommitRows) {
                    try {
                        commit(false);
                    } catch (Exception e) {
                        return autoCommitErrorResult(e);
                    }
                }
            }
        }

        sessionContext.currentStatement = null;
        sessionContext.invalidStatement = false;

        return r;
    }

    /**
     * Waits until the other sessions have released their locks or ended their
     * transactions, or until the statement is cancelled.
     */
    private void awaitLatch() {

        // it was cancelled before the other sessions were known
        if (abortAction) {
            database.txManager.resetSession(
                this,
                this,
                TransactionManager.resetSessionStatement);
        }

        while (true) {
            try {
                latch.await();

                return;
            } catch (InterruptedException e) {
                if (txInterruptRollback) {
                    database.txManager.resetSession(
                        this,
                        this,
                        TransactionManager.resetSessionStatement);

                    abortTransaction = true;

                    return;
                }
            }
        }
    }

    /**
     * Error result for a failed autocommit. A commit that was not written
     * to the log reports the I/O error, other failures a serialization
     * failure.
     */
    private Result autoCommitErrorResult(Exception e) {

        sessionContext.currentStatement = null;
        sessionContext.invalidStatement = false;

        if (e instanceof HsqlException
                && ((HsqlException) e).getErrorCode()
                   == -ErrorCode.FILE_IO_ERROR) {
            return Result.newErrorResult(e);
        }

        return Result.newErrorResult(Error.error(ErrorCode.X_40001, e));
    }

    private Result handleAbortTransaction() {

        // in a routine, all other statements fail too until the statement
        // that has called it ends the transaction
        if (sessionContext.depth == 0) {
            rollbackNoCheck(false);
        }

        sessionContext.currentStatement = null;
        sessionContext.invalidStatement = false;

        return Result.newErrorResult(Error.error(ErrorCode.X_40001));
    }

    private Result executeCompiledBatchStatement(Result cmd) {

        long      csid;
        Statement cs;
        int[]     updateCounts;
        int       count;

        cs = cmd.statement;

        if (cs == null
                || cs.compileTimestamp
                   < getSchemaChangeTimestamp()) {
            csid = cmd.getStatementID();
            cs   = statementManager.getStatement(csid);

            if (cs == null) {

                // invalid sql has been removed already
                return Result.newErrorResult(Error.error(ErrorCode.X_07502));
            }
        }

        count = 0;

        RowSetNavigator nav = cmd.initialiseNavigator();

        updateCounts = new int[nav.getSize()];

        Result generatedResult = null;

        if (cs.hasGeneratedColumns()) {
            generatedResult = Result.newGeneratedDataResult(
                cs.generatedResultMetaData());
        }

        Result error = null;

        while (nav.next()) {
            Object[] pvals = nav.getCurrent();
            Result   in = executeCompiledStatement(cs, pvals, cmd.queryTimeout);

            // On the client side, iterate over the values and throw
            // a BatchUpdateException if a batch status value of
            // ResultConstants.EXECUTE_FAILED is encountered in the result
            if (in.isUpdateCount()) {

                // TRUNCATE returns no rows
                if (generatedResult != null && in.getChainedResult() != null) {
                    RowSetNavigator navgen = in.getChainedResult()
                                               .getNavigator();

                    while (navgen.next()) {
                        Object[] generatedRow = navgen.getCurrent();

                        generatedResult.getNavigator().add(generatedRow);
                    }
                }

                updateCounts[count++] = in.getUpdateCount();
            } else if (in.isData()) {

                // FIXME:  we don't have what it takes yet
                // to differentiate between things like
                // stored procedure calls to methods with
                // void return type and select statements with
                // a single row/column containing null
                updateCounts[count++] = ResultConstants.SUCCESS_NO_INFO;
            } else if (in.mode == ResultConstants.CALL_RESPONSE) {
                updateCounts[count++] = ResultConstants.SUCCESS_NO_INFO;
            } else if (in.mode == ResultConstants.ERROR) {
                updateCounts = ArrayUtil.arraySlice(updateCounts, 0, count);
                error        = in;
                break;
            } else {
                throw Error.runtimeError(ErrorCode.U_S0500, "Session");
            }
        }

        return Result.newBatchedExecuteResponse(
            updateCounts,
            generatedResult,
            error);
    }

    private Result executeDirectBatchStatement(Result cmd) {

        int[] updateCounts;
        int   count;

        count = 0;

        RowSetNavigator nav = cmd.initialiseNavigator();

        updateCounts = new int[nav.getSize()];

        Result error = null;

        while (nav.next()) {
            Result   in;
            Object[] data = nav.getCurrent();
            String   sql  = (String) data[0];

            try {
                Statement cs = compileStatement(sql);

                in = executeCompiledStatement(
                    cs,
                    ValuePool.emptyObjectArray,
                    cmd.queryTimeout);
            } catch (Throwable t) {
                in = Result.newErrorResult(t);

                // if (t instanceof OutOfMemoryError) {
                // System.gc();
                // }
                // "in" already equals "err"
                // maybe test for OOME and do a gc() ?
                // t.printStackTrace();
            }

            if (in.isUpdateCount()) {
                updateCounts[count++] = in.getUpdateCount();
            } else if (in.isData()) {

                // FIXME:  we don't have what it takes yet
                // to differentiate between things like
                // stored procedure calls to methods with
                // void return type and select statements with
                // a single row/column containing null
                updateCounts[count++] = ResultConstants.SUCCESS_NO_INFO;
            } else if (in.mode == ResultConstants.CALL_RESPONSE) {
                updateCounts[count++] = ResultConstants.SUCCESS_NO_INFO;
            } else if (in.mode == ResultConstants.ERROR) {
                updateCounts = ArrayUtil.arraySlice(updateCounts, 0, count);
                error        = in;
                break;
            } else {
                throw Error.runtimeError(ErrorCode.U_S0500, "Session");
            }
        }

        return Result.newBatchedExecuteResponse(updateCounts, null, error);
    }

    /**
     * Retrieves the result of inserting, updating or deleting a row
     * from an updatable result.
     *
     * @return the result of executing the statement
     */
    private Result executeResultUpdate(Result cmd) {

        long   id         = cmd.getResultId();
        int    actionType = cmd.getActionType();
        Result result     = sessionData.getDataResult(id);

        if (result == null) {
            return Result.newErrorResult(Error.error(ErrorCode.X_24501));
        }

        Object[]       pvals     = (Object[]) cmd.valueData;
        Type[]         types     = cmd.metaData.columnTypes;
        StatementQuery statement = (StatementQuery) result.getStatement();

        sessionContext.rowUpdateStatement.setRowActionProperties(
            this,
            result,
            actionType,
            statement,
            types);

        Result resultOut = executeCompiledStatement(
            sessionContext.rowUpdateStatement,
            pvals,
            cmd.queryTimeout);

        return resultOut;
    }

// session DATETIME functions
    long                  currentTimestampSCN = -1;    // initialise to invalid val
    private TimestampData transactionUTC;
    boolean               transactionUTCSet;
    private TimestampData currentDate;
    private TimestampData currentTimestamp;
    private TimestampData localTimestamp;
    private TimeData      currentTime;
    private TimeData      localTime;

    /**
     * Returns the current date/time, unchanged for the duration of the current
     * execution unit (statement).<p>
     *
     * SQL standards require that CURRENT_DATE, CURRENT_TIME,
     * CURRENT_TIMESTAMP, LOCALTIME, and LOCALTIMESTAMP are all evaluated at
     * the same point of time in the duration of each SQL statement, no matter
     * how long the SQL statement takes to complete.<p>
     *
     * When this method or a corresponding method for CURRENT_TIME or
     * CURRENT_TIMESTAMP is first called in the scope of a system change
     * number, currentTimestamp is set to the current system time. All further
     * CURRENT_XXXX and LOCALXXXX calls in this scope will use this base point
     * of time.
     *
     * (fredt@users)
     */
    synchronized TimestampData getCurrentTimestamp() {
        resetCurrentTimestamp();

        return currentTimestamp;
    }

    synchronized TimestampData getLocalTimestamp() {

        resetCurrentTimestamp();

        if (localTimestamp == null) {
            localTimestamp = DateTimeType.toLocalTimestampValue(
                currentTimestamp);
        }

        return localTimestamp;
    }

    public synchronized TimestampData getCurrentDate() {

        resetCurrentTimestamp();

        if (currentDate == null) {
            currentDate = DateTimeType.toCurrentDateValue(currentTimestamp);
        }

        return currentDate;
    }

    /**
     * Returns the current time, unchanged for the duration of the current
     * execution unit (statement)
     */
    synchronized TimeData getCurrentTime() {

        resetCurrentTimestamp();

        if (currentTime == null) {
            currentTime = DateTimeType.toCurrentTimeWithZoneValue(
                currentTimestamp);
        }

        return currentTime;
    }

    synchronized TimeData getLocalTime() {

        resetCurrentTimestamp();

        if (localTime == null) {
            localTime = DateTimeType.toCurrentTimeValue(currentTimestamp);
        }

        return localTime;
    }

    private void resetCurrentTimestamp() {

        if (currentTimestampSCN != actionSCN) {
            currentTimestampSCN = actionSCN;
            currentTimestamp = DateTimeType.newCurrentTimestamp(
                currentTimeZone);
            currentDate         = null;
            localTimestamp      = null;
            currentTime         = null;
            localTime           = null;
        }
    }

    TimestampData getTransactionUTC() {

        if (!transactionUTCSet) {
            transactionUTC    = DateTimeType.newSystemTimestampUTC();
            transactionUTCSet = true;
        }

        return transactionUTC;
    }

    // session calendars
    private Calendar          calendar;
    private GregorianCalendar calendarGMT;

    public TimeZone getTimeZone() {
        return currentTimeZone;
    }

    public int getZoneSeconds() {
        return getCurrentTimestamp().getZone();
    }

    public void resetTimeZone() {

        currentTimeZone = timeZone;

        if (calendar != null) {
            calendar.setTimeZone(currentTimeZone);
        }
    }

    public void setTimeZone(TimeZone zone) {

        currentTimeZone = zone;

        if (calendar != null) {
            calendar.setTimeZone(currentTimeZone);
        }

        resetCurrentTimestamp();
    }

    public Calendar getCalendar() {

        if (calendar == null) {
            calendar = new GregorianCalendar(currentTimeZone);
        }

        return calendar;
    }

    public Calendar getCalendarGMT() {

        if (calendarGMT == null) {
            calendarGMT = new GregorianCalendar(TimeZone.getTimeZone("GMT"));

            calendarGMT.setFirstDayOfWeek(Calendar.MONDAY);
            calendarGMT.setMinimalDaysInFirstWeek(4);
        }

        return calendarGMT;
    }

    public SimpleDateFormat getSimpleDateFormatGMT() {

        if (simpleDateFormatGMT == null) {
            simpleDateFormatGMT = new SimpleDateFormat(
                "MMMM",
                HsqlDateTime.defaultLocale);

            simpleDateFormatGMT.setCalendar(getCalendarGMT());
        }

        return simpleDateFormatGMT;
    }

    public Result getSetAttributeResult(int id) {

        Result result = getAttributesResult(id);

        result.setResultType(ResultConstants.SETSESSIONATTR);

        return result;
    }

    public Result getAttributesResult(int id) {

        Result   r    = Result.newSessionAttributesResult();
        Object[] data = r.getSingleRowData();

        data[AttributePos.INFO_ID] = ValuePool.getInt(id);

        switch (id) {

            case Attributes.INFO_ISOLATION :
                data[AttributePos.INFO_INTEGER] = ValuePool.getInt(
                    isolationLevel);
                break;

            case Attributes.INFO_AUTOCOMMIT :
                data[AttributePos.INFO_BOOLEAN] = sessionContext.isAutoCommit;
                break;

            case Attributes.INFO_CONNECTION_READONLY :
                data[AttributePos.INFO_BOOLEAN] = isReadOnlyDefault;
                break;

            case Attributes.INFO_CATALOG :
                data[AttributePos.INFO_VARCHAR] =
                    database.getCatalogName().name;
                break;

            case Attributes.INFO_TIMEZONE :
                data[AttributePos.INFO_VARCHAR] = currentTimeZone.getID();
                break;
        }

        return r;
    }

    private Result setAttributes(Result r) {

        Object[] row = r.getSessionAttributes();
        int      id  = ((Integer) row[AttributePos.INFO_ID]).intValue();

        try {
            switch (id) {

                case Attributes.INFO_AUTOCOMMIT : {
                    boolean value =
                        ((Boolean) row[AttributePos.INFO_BOOLEAN]).booleanValue();

                    this.setAutoCommit(value);
                    break;
                }

                case Attributes.INFO_CONNECTION_READONLY : {
                    boolean value =
                        ((Boolean) row[AttributePos.INFO_BOOLEAN]).booleanValue();

                    this.setReadOnlyDefault(value);
                    break;
                }

                case Attributes.INFO_ISOLATION : {
                    int value =
                        ((Integer) row[AttributePos.INFO_INTEGER]).intValue();

                    this.setIsolationDefault(value);
                    break;
                }

                case Attributes.INFO_CATALOG : {
                    String value = ((String) row[AttributePos.INFO_VARCHAR]);

                    this.setCatalog(value);
                }
            }
        } catch (HsqlException e) {
            return Result.newErrorResult(e);
        }

        return Result.updateZeroResult;
    }

    public synchronized Object getAttribute(int id) {

        if (id == Attributes.INFO_CATALOG) {
            checkOpen();
        }

        switch (id) {

            case Attributes.INFO_ISOLATION :
                return ValuePool.getInt(isolationLevel);

            case Attributes.INFO_AUTOCOMMIT :
                return sessionContext.isAutoCommit;

            case Attributes.INFO_CONNECTION_READONLY :
                return isReadOnlyDefault;

            case Attributes.INFO_CATALOG :
                return database.getCatalogName().name;
        }

        return null;
    }

    /**
     * no-op, only for ClientConnection
     */
    public void setAttributeFromResult(Result result) {}

    public synchronized void setAttribute(int id, Object object) {

        switch (id) {

            case Attributes.INFO_AUTOCOMMIT : {
                boolean value = ((Boolean) object).booleanValue();

                this.setAutoCommit(value);
                break;
            }

            case Attributes.INFO_CONNECTION_READONLY : {
                boolean value = ((Boolean) object).booleanValue();

                this.setReadOnlyDefault(value);
                break;
            }

            case Attributes.INFO_ISOLATION : {
                int value = ((Integer) object).intValue();

                this.setIsolationDefault(value);
                break;
            }

            case Attributes.INFO_CATALOG : {
                String value = ((String) object);

                this.setCatalog(value);
            }
        }
    }

    // lobs
    public BlobDataID createBlob(long length) {

        long lobID = database.lobManager.createBlob(this, length);

        if (lobID == 0) {
            throw Error.error(ErrorCode.X_0F502);
        }

        return new BlobDataID(lobID);
    }

    public ClobDataID createClob(long length) {

        long lobID = database.lobManager.createClob(this, length);

        if (lobID == 0) {
            throw Error.error(ErrorCode.X_0F502);
        }

        return new ClobDataID(lobID);
    }

    public void registerResultLobs(Result result) {
        sessionData.registerLobForResult(result);
    }

    public Result allocateResultLob(ResultLob result) {
        return sessionData.allocateLobForResult(result);
    }

    public void releaseLob(long lobID) {
        sessionData.releaseLob(lobID);
    }

    Result performLOBOperation(ResultLob cmd) {

        long id        = cmd.getLobID();
        int  operation = cmd.getSubType();

        switch (operation) {

            case ResultLob.LobResultTypes.REQUEST_GET_LOB : {
                return database.lobManager.getLob(
                    id,
                    cmd.getOffset(),
                    cmd.getBlockLength());
            }

            case ResultLob.LobResultTypes.REQUEST_GET_LENGTH : {
                return database.lobManager.getLength(id);
            }

            case ResultLob.LobResultTypes.REQUEST_GET_BYTES : {
                return database.lobManager.getBytes(
                    id,
                    cmd.getOffset(),
                    (int) cmd.getBlockLength());
            }

            case ResultLob.LobResultTypes.REQUEST_SET_BYTES : {
                return database.lobManager.setBytes(
                    id,
                    cmd.getOffset(),
                    cmd.getByteArray(),
                    (int) cmd.getBlockLength());
            }

            case ResultLob.LobResultTypes.REQUEST_GET_CHARS : {
                return database.lobManager.getChars(
                    id,
                    cmd.getOffset(),
                    (int) cmd.getBlockLength());
            }

            case ResultLob.LobResultTypes.REQUEST_SET_CHARS : {
                return database.lobManager.setChars(
                    id,
                    cmd.getOffset(),
                    cmd.getCharArray(),
                    (int) cmd.getBlockLength());
            }

            case ResultLob.LobResultTypes.REQUEST_TRUNCATE : {
                return database.lobManager.truncate(id, cmd.getOffset());
            }

            case ResultLob.LobResultTypes.REQUEST_DUPLICATE_LOB : {
                Result result = database.lobManager.createDuplicateLob(id);

                if (!result.isError()) {
                    sessionData.setNewLobFloor(
                        ((ResultLob) result).getLobID());
                }

                return result;
            }

            case ResultLob.LobResultTypes.REQUEST_GET_BYTE_PATTERN_POSITION : {
                return database.lobManager.getPosition(
                    id,
                    cmd.getByteArray(),
                    cmd.getOffset());
            }

            case ResultLob.LobResultTypes.REQUEST_GET_CHAR_PATTERN_POSITION : {
                return database.lobManager.getPosition(
                    id,
                    cmd.getCharArray(),
                    cmd.getOffset());
            }

            case ResultLob.LobResultTypes.REQUEST_CREATE_BYTES :
            case ResultLob.LobResultTypes.REQUEST_CREATE_CHARS : {
                throw Error.error(ErrorCode.X_0A501);
            }

            default : {
                throw Error.runtimeError(ErrorCode.U_S0500, "Session");
            }
        }
    }

    // DatabaseMetaData.getURL should work as specified for
    // internal connections too.
    public String getInternalConnectionURL() {
        return DatabaseURL.S_URL_PREFIX + database.getURI();
    }

    public Result cancel(Result result) {

        Database db = database;

        // null when the session has been closed
        if (db != null && result.getType() == ResultConstants.SQLCANCEL) {
            if (result.getSessionRandomID() == randomId) {
                db.txManager.resetSession(
                    this,
                    this,
                    TransactionManager.resetSessionStatement);
            }
        }

        return Result.updateZeroResult;
    }

    public boolean isProcessingScript() {
        return isProcessingScript;
    }

    public boolean isProcessingLog() {
        return isProcessingLog;
    }

    // schema object methods
    public void setSchema(String schema) {
        currentSchema = database.schemaManager.getSchemaHsqlName(schema);
    }

    public void setCatalog(String catalog) {

        if (database.getCatalogName().name.equals(catalog)) {
            return;
        }

        throw Error.error(ErrorCode.X_3D000);
    }

    /**
     * If schemaName is null, return the current schema name, else return
     * the HsqlName object for the schema. If schemaName does not exist,
     * throw.
     */
    HsqlName getSchemaHsqlName(String name) {
        return name == null
               ? currentSchema
               : database.schemaManager.getSchemaHsqlName(name);
    }

    /**
     * Same as above, but return string
     */
    public String getSchemaName(String name) {
        return name == null
               ? currentSchema.name
               : database.schemaManager.getSchemaName(name);
    }

    public void setCurrentSchemaHsqlName(HsqlName name) {
        currentSchema = name;
    }

    public HsqlName getCurrentSchemaHsqlName() {
        return currentSchema;
    }

    public int getResultMemoryRowCount() {
        return resultMaxMemoryRows;
    }

    public void setResultMemoryRowCount(int count) {

        if (database.logger.getTempDirectoryPath() != null) {
            if (count < 0) {
                count = 0;
            }

            resultMaxMemoryRows = count;
        }
    }

    // warnings
    HsqlDeque<HsqlException> sqlWarnings;

    // the number of the warnings raised in the session
    long warningCount;

    // the number of the NOT FOUND conditions among them
    private long noDataCount;

    public void addWarning(HsqlException warning) {

        warningCount++;

        if (warning == HsqlException.noDataCondition) {
            noDataCount++;
        }

        if (sqlWarnings == null) {
            sqlWarnings = new HsqlDeque<>();
        }

        if (sqlWarnings.size() > 9) {
            sqlWarnings.removeFirst();
        }

        int index = sqlWarnings.indexOf(warning);

        if (index >= 0) {
            sqlWarnings.remove(index);
        }

        sqlWarnings.add(warning);
    }

    public HsqlException[] getAndClearWarnings() {

        if (sqlWarnings == null) {
            return HsqlException.emptyArray;
        }

        HsqlException[] array = new HsqlException[sqlWarnings.size()];

        sqlWarnings.toArray(array);
        sqlWarnings.clear();

        return array;
    }

    public HsqlException getLastWarning() {

        if (sqlWarnings == null || sqlWarnings.isEmpty()) {
            return null;
        }

        return sqlWarnings.getLast();
    }

    public void clearWarnings() {
        if (sqlWarnings != null) {
            sqlWarnings.clear();
        }
    }

    /**
     * Returns the state of the NOT FOUND conditions before a trigger or a
     * routine is executed.
     */
    long getNoDataState() {

        return sqlWarnings != null
               && sqlWarnings.contains(HsqlException.noDataCondition)
               ? -noDataCount
               : noDataCount;
    }

    /**
     * Removes the NOT FOUND conditions raised by the statements of a trigger
     * or a routine. They are not conditions of the statement that has executed
     * it. Other warnings remain.
     */
    void removeNoDataConditions(long state) {

        long count = noDataCount - Math.abs(state);

        if (count == 0) {
            return;
        }

        warningCount -= count;
        noDataCount  -= count;

        if (sqlWarnings != null
                && sqlWarnings.remove(HsqlException.noDataCondition)
                && state < 0) {
            sqlWarnings.addFirst(HsqlException.noDataCondition);
        }
    }

    // services
    TypedComparator  typedComparator = new TypedComparator(this);
    Scanner          secondaryScanner;
    SimpleDateFormat simpleDateFormatGMT;
    Random           randomGenerator;
    Long             seed;            // null before the first RAND(seed)

    //
    public TypedComparator getComparator() {
        return typedComparator;
    }

    public double random(long seed) {

        if (this.seed == null || this.seed != seed) {
            randomGenerator.setSeed(seed);

            this.seed = seed;
        }

        return randomGenerator.nextDouble();
    }

    public double random() {
        return randomGenerator.nextDouble();
    }

    public Scanner getScanner() {

        if (secondaryScanner == null) {
            secondaryScanner = new Scanner();
        }

        return secondaryScanner;
    }

    // properties
    HsqlProperties clientProperties;

    public HsqlProperties getClientProperties() {

        if (clientProperties == null) {
            clientProperties = new HsqlProperties();

            clientProperties.setProperty(
                HsqlDatabaseProperties.jdbc_translate_tti_types,
                database.sqlTranslateTTI);
            clientProperties.setProperty(
                HsqlDatabaseProperties.sql_live_object,
                database.sqlLiveObject);
        }

        return clientProperties;
    }

    /**
     * Logs the state of the sequences used after the last commit.
     *
     * @return true if there are any
     */
    boolean logSequences() {

        OrderedHashSet<NumberSequence> set = sessionData.updatedSequences;

        if (set == null || set.isEmpty()) {
            return false;
        }

        for (int i = 0; i < set.size(); i++) {
            database.logger.writeSequenceStatement(this, set.get(i));
        }

        set.clear();

        return true;
    }

    String getStartTransactionSQL() {

        StringBuilder sb = new StringBuilder();

        sb.append(Tokens.T_START).append(' ').append(Tokens.T_TRANSACTION);

        if (isolationLevel != isolationLevelDefault) {
            sb.append(' ');
            appendIsolationSQL(sb, isolationLevel);
        }

        return sb.toString();
    }

    String getTransactionIsolationSQL() {

        StringBuilder sb = new StringBuilder();

        sb.append(Tokens.T_SET)
          .append(' ')
          .append(Tokens.T_TRANSACTION)
          .append(' ');
        appendIsolationSQL(sb, isolationLevel);

        return sb.toString();
    }

    String getSessionIsolationSQL() {

        StringBuilder sb = new StringBuilder();

        sb.append(Tokens.T_SET)
          .append(' ')
          .append(Tokens.T_SESSION)
          .append(' ')
          .append(Tokens.T_CHARACTERISTICS)
          .append(' ')
          .append(Tokens.T_AS)
          .append(' ')
          .append(Tokens.T_TRANSACTION)
          .append(' ');
        appendIsolationSQL(sb, isolationLevelDefault);

        return sb.toString();
    }

    static void appendIsolationSQL(StringBuilder sb, int isolationLevel) {

        sb.append(Tokens.T_ISOLATION)
          .append(' ')
          .append(Tokens.T_LEVEL)
          .append(' ')
          .append(getIsolationString(isolationLevel));
    }

    static String getIsolationString(int isolationLevel) {

        switch (isolationLevel) {

            case SessionInterface.TX_READ_UNCOMMITTED :
            case SessionInterface.TX_READ_COMMITTED :
                StringBuilder sb = new StringBuilder();

                sb.append(Tokens.T_READ).append(' ').append(Tokens.T_COMMITTED);

                return sb.toString();

            case SessionInterface.TX_REPEATABLE_READ :
            case SessionInterface.TX_SERIALIZABLE :
            default :
                return Tokens.T_SERIALIZABLE;
        }
    }

    String getSetSchemaStatement() {
        return "SET SCHEMA " + currentSchema.statementName;
    }

    // timeouts
    class TimeoutManager {

        /** the time when the statement is ended, or 0 without a limit */
        private long    endTime;
        private boolean isAdded;
        private boolean isExpired;

        synchronized void startTimeout(int timeout) {

            endTime   = 0;
            isExpired = false;

            setTimeout(timeout);
        }

        private void setTimeout(int timeout) {

            if (timeout == 0) {
                return;
            }

            long time = System.currentTimeMillis() + timeout * 1000L;

            if (endTime == 0 || time < endTime) {
                endTime = time;
            }

            if (!isAdded) {
                database.timeoutRunner.addSession(this);

                isAdded = true;
            }
        }

        synchronized void endTimeout() {
            endTime = 0;
        }

        /**
         * A routine executes a statement with its own limit. The limit of the
         * outer statement is still valid and is returned.
         */
        synchronized long startNestedTimeout(int timeout) {

            long outerEndTime = endTime;

            setTimeout(timeout);

            return outerEndTime;
        }

        synchronized void endNestedTimeout(long outerEndTime) {

            if (isExpired
                    && (outerEndTime == 0
                        || outerEndTime > System.currentTimeMillis())) {

                // only the nested statement has ended
                isExpired   = false;
                abortAction = false;
            }

            endTime = outerEndTime;
        }

        synchronized public boolean checkTimeout(long systemMillis) {

            if (endTime == 0 || endTime >= systemMillis) {
                return false;
            }

            endTime   = 0;
            isExpired = true;

            database.txManager.resetSession(
                Session.this,
                Session.this,
                TransactionManager.resetSessionStatement);

            return true;
        }

        synchronized public boolean isClosed() {
            return Session.this.isClosed;
        }
    }
}
