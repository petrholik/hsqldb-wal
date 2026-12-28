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

import java.security.SecureRandom;

import java.util.TimeZone;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.Session.TimeoutManager;
import org.hsqldb.dbinfo.DatabaseInformation;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;
import org.hsqldb.lib.FrameworkLogger;
import org.hsqldb.lib.HashSet;
import org.hsqldb.lib.HsqlArrayList;
import org.hsqldb.lib.HsqlTimer;
import org.hsqldb.lib.List;
import org.hsqldb.lib.OrderedHashMap;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.map.ValuePool;
import org.hsqldb.persist.HsqlDatabaseProperties;
import org.hsqldb.persist.HsqlProperties;
import org.hsqldb.persist.LobManager;
import org.hsqldb.persist.Logger;
import org.hsqldb.persist.PersistentStoreCollectionDatabase;
import org.hsqldb.result.Result;
import org.hsqldb.rights.GranteeManager;
import org.hsqldb.rights.User;
import org.hsqldb.rights.UserManager;
import org.hsqldb.types.Collation;

// incorporates following contributions
// campbell-burnet@users - javadoc comments

/**
 * Database is the root class for HSQL Database Engine database. <p>
 *
 * It holds the data structures that form an HSQLDB database instance.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.5
 * @since 1.9.0
 */
public class Database {

    int                        databaseID;
    HsqlName                   databaseUniqueName;
    DatabaseType               databaseType;
    private final String       canonicalPath;
    public HsqlProperties      urlProperties;
    private final String       path;
    public Collation           collation;
    public DatabaseInformation dbInfo;

    /** indicates the state of the database */
    private volatile int dbState;

    /** true if the last session has closed the database (shutdown=true) */
    private boolean isClosedByLast;

    /** true after the first successful connection */
    private boolean isConnected;
    public Logger        logger;

    /** true means that all tables are readonly. */
    boolean databaseReadOnly;

    /**
     * true means that all CACHED and TEXT tables are readonly.
     *  MEMORY tables are updatable but updates are not persisted.
     */
    private boolean filesReadOnly;

    /** true means filesReadOnly */
    private boolean filesInJar;

    /**
     * Defaults are used in version upgrades, but overridden by
     *  databaseProperties or URL properties for new databases.
     */
    public int                    sqlAvgScale            = 0;
    public boolean                sqlRestrictExec        = false;
    public boolean                sqlCharLiteral         = true;
    public boolean                sqlConcatNulls         = true;
    public boolean                sqlConvertTruncate     = true;
    public boolean                sqlDoubleNaN           = true;
    public boolean                sqlEnforceTypes        = false;
    public boolean                sqlEnforceRefs         = false;
    public boolean                sqlEnforceSize         = true;
    public boolean                sqlEnforceNames        = false;
    public boolean                sqlEnforceTDCD         = true;
    public boolean                sqlEnforceTDCU         = true;
    public boolean                sqlIgnoreCase          = false;
    public boolean                sqlLiveObject          = false;
    public boolean                sqlLongvarIsLob        = false;
    public boolean                sqlLowerCaseIdentifier = false;
    public boolean                sqlNullsFirst          = true;
    public boolean                sqlNullsOrder          = true;
    public int                    sqlMaxRecursive        = 256;
    public boolean                sqlRegularNames        = true;
    public boolean                sqlSyntaxDb2           = false;
    public boolean                sqlSyntaxMss           = false;
    public boolean                sqlSyntaxMys           = false;
    public boolean                sqlSyntaxOra           = false;
    public boolean                sqlSyntaxPgs           = false;
    public boolean                sqlSysIndexNames       = false;
    public boolean                sqlTranslateTTI        = true;
    public boolean                sqlTruncateTrailing    = true;
    public boolean                sqlUniqueNulls         = true;
    public int                    recoveryMode           = 0;
    private boolean               isReferentialIntegrity = true;
    public HsqlDatabaseProperties databaseProperties;
    private final boolean         shutdownOnNoConnection;
    int                           resultMaxMemoryRows;

    // schema invariant objects
    public UserManager     userManager;
    public GranteeManager  granteeManager;
    public HsqlNameManager nameManager;

    // session related objects
    public SessionManager     sessionManager;
    public TransactionManager txManager;
    public int defaultIsolationLevel = SessionInterface.TX_READ_COMMITTED;
    public boolean            txConflictRollback  = true;
    public boolean            txInterruptRollback = false;

    // schema objects
    public SchemaManager schemaManager;

    //
    public PersistentStoreCollectionDatabase persistentStoreCollection;

    //
    public LobManager lobManager;

    //
    public CheckpointRunner checkpointRunner;
    public TimeoutRunner    timeoutRunner;
    public SecureRandom     secureRandomGen = new SecureRandom();

    //
    public static final int DATABASE_ONLINE       = 1;
    public static final int DATABASE_OPENING      = 2;
    public static final int DATABASE_CLOSING      = 3;
    public static final int DATABASE_SHUTDOWN     = 4;
    public static final int CLOSEMODE_IMMEDIATELY = 1;
    public static final int CLOSEMODE_NORMAL      = 2;
    public static final int CLOSEMODE_COMPACT     = 3;
    public static final int CLOSEMODE_SCRIPT      = 4;

    /**
     *  Constructs a new Database object.
     *
     * @param type is the type of the database: "mem:", "file:", "res:"
     * @param path is the given path to the database files
     * @param canonicalPath is the canonical path
     * @param props property overrides placed on the connect URL
     * @exception HsqlException if the specified name and path
     *      combination is illegal or unavailable, or the database files the
     *      name and path resolves to are in use by another process
     */
    Database(
            DatabaseType type,
            String path,
            String canonicalPath,
            HsqlProperties props) {

        setState(Database.DATABASE_SHUTDOWN);

        this.databaseType  = type;
        this.path          = path;
        this.canonicalPath = canonicalPath;
        this.urlProperties = props;

        if (databaseType == DatabaseType.DB_RES) {
            filesInJar    = true;
            filesReadOnly = true;
        }

        logger = new Logger(this);
        shutdownOnNoConnection = urlProperties.isPropertyTrue(
            HsqlDatabaseProperties.url_shutdown);
        recoveryMode = urlProperties.getIntegerProperty(
            HsqlDatabaseProperties.url_recover,
            0);
    }

    /**
     * Opens this database.  The database should be opened after construction.
     */
    synchronized void open() {

        if (!isShutdown()) {
            return;
        }

        reopen();
        setState(DATABASE_ONLINE);
    }

    /**
     * Opens this database.  The database should be opened after construction.
     * or reopened by the close(int closemode) method during a
     * "shutdown compact". Closes the log if there is an error.
     */
    void reopen() {

        boolean isNew;

        setState(DATABASE_OPENING);

        try {
            createObjectStructures();

            // completed metadata
            logger.open();

            isNew = logger.isNewDatabase;

            if (isNew) {
                String username = urlProperties.getProperty("user", "SA");
                String password = urlProperties.getProperty("password", "");

                userManager.createFirstUser(username, password);
                schemaManager.createPublicSchema();
                logger.checkpoint(null, false, false);
            }

            lobManager.open();
            dbInfo.setWithContent(true);
            recompileOpenedObjects();

            checkpointRunner = new CheckpointRunner();
            timeoutRunner    = new TimeoutRunner();
        } catch (Throwable e) {
            logger.logSevereEvent("could not reopen database", e);
            logger.close(Database.CLOSEMODE_IMMEDIATELY);
            release();

            if (e instanceof HsqlException) {
                throw(e);
            } else {
                throw(Error.error(ErrorCode.GENERAL_ERROR, e));
            }
        }
    }

    /**
     * Ends the use of this object. Another thread may open a database with the
     * same path as soon as the state has changed. It uses another object, and
     * this one must have released the files and the structures before.
     */
    private void release() {

        synchronized (this) {
            logger.releaseLock();
            clearStructures();
            DatabaseManager.removeDatabase(this);
            setState(DATABASE_SHUTDOWN);
            notifyAll();
        }

        DatabaseManager.notifyServers(this);
    }

    /**
     * A definition of an older version that is not valid doesn't prevent
     * opening the database.
     */
    private void recompileOpenedObjects() {

        schemaManager.recompileOpenedObjects();

        OrderedHashSet<HsqlName> names = schemaManager.getInvalidObjectNames();

        for (int i = 0; i < names.size(); i++) {
            HsqlName name = names.get(i);
            Routine routine = SchemaManager.getSQLRoutine(
                schemaManager.findSchemaObject(name));

            logger.logWarningEvent(
                "definition is not valid: "
                + name.getSchemaQualifiedStatementName(),
                routine.getInvalidError());
        }
    }

    /**
     * Clears the data structures, making them elligible for garbage collection.
     */
    void clearStructures() {

        if (schemaManager != null) {
            schemaManager.release();
        }

        if (checkpointRunner != null) {
            checkpointRunner.stop();
        }

        if (timeoutRunner != null) {
            timeoutRunner.stop();
        }

        lobManager       = null;
        granteeManager   = null;
        userManager      = null;
        nameManager      = null;
        schemaManager    = null;
        sessionManager   = null;
        dbInfo           = null;
        checkpointRunner = null;
        timeoutRunner    = null;
    }

    public void createObjectStructures() {

        nameManager               = new HsqlNameManager(this);
        databaseUniqueName = nameManager.newHsqlName(
            "",
            false,
            SchemaObject.DATABASE);
        lobManager                = new LobManager(this);
        granteeManager            = new GranteeManager(this);
        userManager               = new UserManager(this);
        schemaManager             = new SchemaManager(this);
        persistentStoreCollection = new PersistentStoreCollectionDatabase(this);
        isReferentialIntegrity    = true;
        sessionManager            = new SessionManager(this);
        collation                 = Collation.newDatabaseInstance();
        dbInfo = DatabaseInformation.newDatabaseInformation(this);
        txManager                 = new TransactionManager2PL(this);

        lobManager.createSchema();
        sessionManager.getSysLobSession().setSchema(SqlInvariants.LOBS_SCHEMA);
        schemaManager.setSchemaChangeTimestamp();
        schemaManager.createSystemTables();
    }

    /**
     *  Returns the database ID.
     */
    public int getDatabaseID() {
        return this.databaseID;
    }

    public HsqlName getName() {
        return databaseUniqueName;
    }

    /**
     * Returns a unique String identifier for the database.
     */
    public String getNameString() {
        return databaseUniqueName.name;
    }

    public void setDatabaseName(String name) {
        databaseUniqueName.rename(name, false);
    }

    /**
     *  Returns the type of the database: "mem", "file", "res"
     */
    public DatabaseType getType() {
        return databaseType;
    }

    /**
     *  Returns the path of the database
     */
    public String getPath() {
        return path;
    }

    public HsqlName getCatalogName() {
        return nameManager.getCatalogName();
    }

    /**
     *  Returns the database properties.
     */
    public HsqlDatabaseProperties getProperties() {
        return databaseProperties;
    }

    /**
     * Returns the SessionManager for the database.
     */
    public SessionManager getSessionManager() {
        return sessionManager;
    }

    public boolean isReadOnly() {
        return databaseReadOnly;
    }

    boolean isOnline() {
        return dbState == DATABASE_ONLINE;
    }

    /**
     *  Returns true if database has been shut down, false otherwise
     */
    boolean isShutdown() {
        return dbState == DATABASE_SHUTDOWN;
    }

    /**
     *  Constructs a new Session that operates within (is connected to) the
     *  context of this Database object. <p>
     *
     *  If successful, the new Session object initially operates on behalf of
     *  the user specified by the supplied user name.
     *
     * Throws if username or password is invalid.
     */
    synchronized Session connect(
            String username,
            String password,
            TimeZone zone) {

        if (getState() != DATABASE_ONLINE) {
            throw Error.error(ErrorCode.X_08001);
        }

        if (username.equalsIgnoreCase("SA")) {
            username = "SA";
        }

        User user = userManager.getUser(username, password);
        Session session = sessionManager.newSession(
            this,
            user,
            databaseReadOnly,
            true,
            zone);

        isConnected = true;

        return session;
    }

    /**
     * Called when a connection has been refused. If it has opened the database
     * no other one may ever close it.
     */
    void closeIfNotConnected() {

        if (shutdownOnNoConnection && !isConnected) {
            closeIfLast();
        }
    }

    /**
     *  Puts this Database object in global read-only mode. After
     *  this call, all existing and future sessions are limited to read-only
     *  transactions. Any following attempts to update the state of the
     *  database will result in throwing an HsqlException.
     */
    public void setReadOnly() {
        databaseReadOnly = true;
        filesReadOnly    = true;
    }

    /**
     * After this call all CACHED and TEXT tables will be set to read-only
     * mode. Changes to MEMORY tables will NOT
     * be stored or updated in the script file. This mode is intended for
     * use with read-only media where data should not be persisted.
     */
    public void setFilesReadOnly() {
        filesReadOnly = true;
    }

    /**
     * Is this in filesReadOnly mode?
     */
    public boolean isFilesReadOnly() {
        return filesReadOnly;
    }

    /**
     * Is this in filesInJar mode?
     */
    public boolean isFilesInJar() {
        return filesInJar;
    }

    /**
     *  Returns the UserManager for this Database.
     */
    public UserManager getUserManager() {
        return userManager;
    }

    /**
     *  Returns the GranteeManager for this Database.
     */
    public GranteeManager getGranteeManager() {
        return granteeManager;
    }

    public void setLiveObject(boolean mode) {
        sqlLiveObject = mode;
    }

    /**
     *  Sets the isReferentialIntegrity attribute.
     */
    public void setReferentialIntegrity(boolean ref) {
        isReferentialIntegrity = ref;
    }

    /**
     *  Is referential integrity currently enforced?
     */
    public boolean isReferentialIntegrity() {
        return isReferentialIntegrity;
    }

    public int getResultMaxMemoryRows() {
        return resultMaxMemoryRows;
    }

    public void setResultMaxMemoryRows(int size) {
        resultMaxMemoryRows = size;
    }

    public void setRestrictExec(boolean mode) {
        sqlRestrictExec = mode;
    }

    public void setStrictNames(boolean mode) {
        sqlEnforceNames = mode;
    }

    public void setRegularNames(boolean mode) {
        sqlRegularNames = mode;

        nameManager.setSqlRegularNames(mode);
    }

    public void setStrictColumnSize(boolean mode) {
        sqlEnforceSize = mode;
    }

    public void setStrictReferences(boolean mode) {
        sqlEnforceRefs = mode;
    }

    public void setStrictTypes(boolean mode) {
        sqlEnforceTypes = mode;
    }

    public void setStrictTDCD(boolean mode) {
        sqlEnforceTDCD = mode;
    }

    public void setStrictTDCU(boolean mode) {
        sqlEnforceTDCU = mode;
    }

    public void setTranslateTTI(boolean mode) {
        sqlTranslateTTI = mode;
    }

    public void setNullsFirst(boolean mode) {
        sqlNullsFirst = mode;
    }

    public void setNullsOrder(boolean mode) {
        sqlNullsOrder = mode;
    }

    public void setCharacterLiteral(boolean mode) {
        sqlCharLiteral = mode;
    }

    public void setConcatNulls(boolean mode) {
        sqlConcatNulls = mode;
    }

    /**
     * Changes a setting of the SQL that is accepted. The change is refused if
     * the database could not be opened again with the new value, because its
     * objects or rows are not valid with it.
     */
    void setSQLProperty(
            Session session,
            String property,
            boolean mode,
            int value) {

        String oldValue = logger.getPropertyValueMap().get(property);

        setSQLProperty(property, mode, value);

        if (getState() != DATABASE_ONLINE
                || session.isProcessingLog()
                || session.isProcessingScript()
                || logger.getPropertyValueMap()
                         .get(property)
                         .equals(oldValue)) {
            return;
        }

        HsqlException error = getDefinitionError();

        if (error == null
                && !mode
                && HsqlDatabaseProperties.sql_unique_nulls.equals(property)) {
            error = schemaManager.getUniqueNullsError(session);
        }

        if (error == null) {

            // statements that were compiled before are compiled again
            schemaManager.setSchemaChangeTimestamp();

            return;
        }

        boolean isNumber = HsqlDatabaseProperties.sql_avg_scale.equals(property)
                           || HsqlDatabaseProperties.sql_max_recursive.equals(
                               property);

        setSQLProperty(
            property,
            Boolean.parseBoolean(oldValue),
            isNumber
            ? Integer.parseInt(oldValue)
            : 0);

        if (getDefinitionError() == null) {
            throw error;
        }

        // there is an object that is not valid with the old value either
        setSQLProperty(property, mode, value);
        schemaManager.setSchemaChangeTimestamp();
    }

    private void setSQLProperty(String property, boolean mode, int value) {

        if (HsqlDatabaseProperties.sql_live_object.equals(property)) {
            setLiveObject(mode);
        } else if (HsqlDatabaseProperties.sql_restrict_exec.equals(
                property)) {
            setRestrictExec(mode);
        } else if (HsqlDatabaseProperties.sql_enforce_names.equals(
                property)) {
            setStrictNames(mode);
        } else if (HsqlDatabaseProperties.sql_regular_names.equals(
                property)) {
            setRegularNames(mode);
        } else if (HsqlDatabaseProperties.sql_enforce_size.equals(
                property)) {
            setStrictColumnSize(mode);
        } else if (HsqlDatabaseProperties.sql_enforce_types.equals(
                property)) {
            setStrictTypes(mode);
        } else if (HsqlDatabaseProperties.sql_enforce_refs.equals(
                property)) {
            setStrictReferences(mode);
        } else if (HsqlDatabaseProperties.sql_enforce_tdcd.equals(
                property)) {
            setStrictTDCD(mode);
        } else if (HsqlDatabaseProperties.sql_enforce_tdcu.equals(
                property)) {
            setStrictTDCU(mode);
        } else if (HsqlDatabaseProperties.jdbc_translate_tti_types.equals(
                property)) {
            setTranslateTTI(mode);
        } else if (HsqlDatabaseProperties.sql_char_literal.equals(
                property)) {
            setCharacterLiteral(mode);
        } else if (HsqlDatabaseProperties.sql_concat_nulls.equals(
                property)) {
            setConcatNulls(mode);
        } else if (HsqlDatabaseProperties.sql_nulls_first.equals(
                property)) {
            setNullsFirst(mode);
        } else if (HsqlDatabaseProperties.sql_nulls_order.equals(
                property)) {
            setNullsOrder(mode);
        } else if (HsqlDatabaseProperties.sql_unique_nulls.equals(
                property)) {
            setUniqueNulls(mode);
        } else if (HsqlDatabaseProperties.sql_convert_trunc.equals(
                property)) {
            setConvertTrunc(mode);
        } else if (HsqlDatabaseProperties.sql_trunc_trailing.equals(
                property)) {
            setTruncateTrailing(mode);
        } else if (HsqlDatabaseProperties.sql_avg_scale.equals(
                property)) {
            value = HsqlDatabaseProperties.getPropertyWithinRange(
                HsqlDatabaseProperties.sql_avg_scale,
                value);

            setAvgScale(value);
        } else if (HsqlDatabaseProperties.sql_max_recursive.equals(
                property)) {
            value = HsqlDatabaseProperties.getPropertyWithinRange(
                HsqlDatabaseProperties.sql_max_recursive,
                value);

            setMaxRecursive(value);
        } else if (HsqlDatabaseProperties.sql_double_nan.equals(
                property)) {
            setDoubleNaN(mode);
        } else if (HsqlDatabaseProperties.sql_longvar_is_lob.equals(
                property)) {
            setLongVarIsLob(mode);
        } else if (HsqlDatabaseProperties.sql_ignore_case.equals(
                property)) {
            setIgnoreCase(mode);
        } else if (HsqlDatabaseProperties.sql_syntax_db2.equals(
                property)) {
            setSyntaxDb2(mode);
        } else if (HsqlDatabaseProperties.sql_syntax_mss.equals(
                property)) {
            setSyntaxMss(mode);
        } else if (HsqlDatabaseProperties.sql_syntax_mys.equals(
                property)) {
            setSyntaxMys(mode);
        } else if (HsqlDatabaseProperties.sql_syntax_ora.equals(
                property)) {
            setSyntaxOra(mode);
        } else if (HsqlDatabaseProperties.sql_syntax_pgs.equals(
                property)) {
            setSyntaxPgs(mode);
        } else if (HsqlDatabaseProperties.sql_sys_index_names.equals(
                property)) {
            setSysIndexNames(mode);
        } else if (HsqlDatabaseProperties.sql_lowercase_ident.equals(
                property)) {
            setLowerCaseIndentifer(mode);
        }
    }

    /**
     * Creates the objects of this database in an empty temporary database, as
     * it is done when it is opened. Returns the error or null.
     */
    private HsqlException getDefinitionError() {

        if (!schemaManager.hasUserObjects()) {
            return null;
        }

        HsqlArrayList<String> list     = new HsqlArrayList<>();
        List<String>          rights   = granteeManager.getRightsSQLArray();
        List<String>          triggers = schemaManager.getJavaTriggerSQLArray();
        List<String>          settings = logger.getPropertiesSQLArray(false);

        for (int i = 0; i < settings.size(); i++) {
            if (settings.get(i).startsWith("SET DATABASE SQL ")) {
                list.add(settings.get(i));
            }
        }

        settings = getSettingsSQLArray();

        for (int i = 0; i < settings.size(); i++) {
            if (!settings.get(i).startsWith("SET TABLE ")) {
                list.add(settings.get(i));
            }
        }

        list.addAll(granteeManager.getSQLArray());
        list.addAll(schemaManager.getSQLArray());

        // an object of the Java class of a trigger is not created
        for (int i = 0; i < triggers.size(); i++) {
            list.remove(list.indexOf(triggers.get(i)));
        }

        Database db = new Database(
            DatabaseType.DB_MEM,
            path,
            canonicalPath,
            new HsqlProperties());

        db.setState(DATABASE_OPENING);

        String sql = null;

        try {
            db.createObjectStructures();
            db.logger.open();

            Session session = db.sessionManager.getSysSessionForScript(db);

            for (int i = 0; i < list.size() + rights.size(); i++) {
                if (i < list.size()) {
                    sql = list.get(i);
                } else {
                    sql = rights.get(i - list.size());

                    // the FILTER of a right is compiled when it is used
                    session.isProcessingScript = false;
                }

                // a database in memory has no text tables
                if (sql.startsWith("CREATE TEXT TABLE ")) {
                    sql = "CREATE MEMORY TABLE " + sql.substring(18);
                }

                Result result = session.executeCompiledStatement(
                    session.compileStatement(sql),
                    ValuePool.emptyObjectArray,
                    0);

                if (result.isError()) {
                    throw result.getException();
                }
            }

            // some names are found only while the script is read
            sql = null;

            db.schemaManager.recompileOpenedObjects();
            db.schemaManager.recompileObjects();

            return getInvalidObjectError(db.schemaManager);
        } catch (HsqlException e) {
            if (sql == null) {
                return e;
            }

            int end = sql.startsWith("CREATE ")
                      ? sql.indexOf('(')
                      : -1;

            return Error.error(
                e,
                ErrorCode.X_42502,
                (end == -1
                 ? sql
                 : sql.substring(0, end).trim()) + " (" + e.getMessage()
                         + ')');
        } finally {
            db.setState(DATABASE_SHUTDOWN);
            db.clearStructures();
        }
    }

    /**
     * Returns the error of a routine or trigger that is valid in this database
     * but not with the other settings, or null.
     */
    private HsqlException getInvalidObjectError(SchemaManager other) {

        OrderedHashSet<HsqlName> names  = schemaManager.getInvalidObjectNames();
        OrderedHashSet<HsqlName> others = other.getInvalidObjectNames();
        HashSet<String>          set    = new HashSet<>();

        for (int i = 0; i < names.size(); i++) {
            set.add(names.get(i).getSchemaQualifiedStatementName());
        }

        for (int i = 0; i < others.size(); i++) {
            String name = others.get(i).getSchemaQualifiedStatementName();

            if (!set.contains(name)) {
                HsqlException e = SchemaManager.getSQLRoutine(
                    other.findSchemaObject(others.get(i))).getInvalidError();

                return Error.error(
                    e,
                    ErrorCode.X_42502,
                    name + " (" + e.getMessage() + ')');
            }
        }

        return null;
    }

    public void setUniqueNulls(boolean mode) {
        sqlUniqueNulls = mode;
    }

    public void setConvertTrunc(boolean mode) {
        sqlConvertTruncate = mode;
    }

    public void setTruncateTrailing(boolean mode) {
        sqlTruncateTrailing = mode;
    }

    public void setDoubleNaN(boolean mode) {
        sqlDoubleNaN = mode;
    }

    public void setAvgScale(int scale) {
        sqlAvgScale = scale;
    }

    public void setMaxRecursive(int value) {
        sqlMaxRecursive = value;
    }

    public void setLongVarIsLob(boolean mode) {
        sqlLongvarIsLob = mode;
    }

    public void setIgnoreCase(boolean mode) {
        sqlIgnoreCase = mode;
    }

    public void setSysIndexNames(boolean mode) {
        sqlSysIndexNames = mode;
    }

    public void setLowerCaseIndentifer(boolean mode) {
        this.sqlLowerCaseIdentifier = mode;
    }

    public void setSyntaxDb2(boolean mode) {
        sqlSyntaxDb2 = mode;
    }

    public void setSyntaxMss(boolean mode) {
        sqlSyntaxMss = mode;
    }

    public void setSyntaxMys(boolean mode) {
        sqlSyntaxMys = mode;
    }

    public void setSyntaxOra(boolean mode) {
        sqlSyntaxOra = mode;
    }

    public void setSyntaxPgs(boolean mode) {
        sqlSyntaxPgs = mode;
    }

    void closeIfLast() {

        synchronized (this) {
            if (getState() != DATABASE_ONLINE || !sessionManager.isEmpty()) {
                return;
            }

            if (!shutdownOnNoConnection) {
                logger.synchLog();

                return;
            }

            // no session can be added from now on
            isClosedByLast = true;

            setState(DATABASE_CLOSING);
        }

        try {
            closeOnce(CLOSEMODE_NORMAL);
        } catch (HsqlException e) {}
    }

    /**
     * Returns true when the database has been closed together with its last
     * session, and waits for the end if this is not finished yet. A new
     * connection must not fail because of it, and opens the database again.
     * SHUTDOWN is not waited for, because it may wait for a statement that
     * opens the connection.
     */
    synchronized boolean awaitLastClose() {

        if (!isClosedByLast) {
            return false;
        }

        while (!isShutdown()) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();

                return false;
            }
        }

        return true;
    }

    /**
     *  Closes this Database using the specified mode.
     *
     * <ol>
     *  <LI> closemode -1 performs SHUTDOWN IMMEDIATELY, equivalent
     *       to a poweroff or crash.
     *
     *  <LI> closemode 0 performs a normal SHUTDOWN that
     *      checkpoints the database normally.
     *
     *  <LI> closemode 1 performs a shutdown compact that scripts
     *       out the contents of any CACHED tables to the log then
     *       deletes the existing *.data file that contains the data
     *       for all CACHED table before the normal checkpoint process
     *       which in turn creates a new, compact *.data file.
     * </ol>
     */
    public void close(int closemode) {

        // multiple simultaneous close
        synchronized (this) {
            if (getState() != DATABASE_ONLINE) {
                return;
            }

            setState(DATABASE_CLOSING);
        }

        closeOnce(closemode);
    }

    private void closeOnce(int closemode) {

        HsqlException he;

        try {
            he = closeAll(closemode);
        } finally {
            release();
        }

        // todo - when hsqldb.sql. framework logging is supported, add another call
        FrameworkLogger.clearLoggers("hsqldb.db." + getNameString());

        if (he != null) {
            throw he;
        }
    }

    /**
     * Closes the sessions and the files. Returns the error that is reported
     * when the database has been released.
     */
    private HsqlException closeAll(int closemode) {

        HsqlException he = null;

        try {
            sessionManager.closeAllSessions(
                closemode == CLOSEMODE_IMMEDIATELY);
        } catch (Throwable t) {

            // the rollback of an open transaction failed, for example after
            // an I/O error, and the data in memory may be inconsistent; the
            // files are closed without a checkpoint and the next open
            // recovers from the log
            logger.logSevereEvent("closing sessions failed", t);

            he = t instanceof HsqlException
                 ? (HsqlException) t
                 : Error.error(ErrorCode.GENERAL_ERROR, t);
            closemode = CLOSEMODE_IMMEDIATELY;
        }

        checkpointRunner.stop();

        if (filesReadOnly) {
            closemode = CLOSEMODE_IMMEDIATELY;
        }

        /*
         * impact of possible error conditions in closing the log
         * for the CLOSEMODE_COMPACT mode
         */
        boolean result = logger.close(closemode);

        // the database is closed also when closing the .lobs file fails
        try {
            lobManager.close();
        } catch (Throwable t) {
            logger.logSevereEvent("closing the lob file failed", t);

            if (he == null) {
                he = t instanceof HsqlException
                     ? (HsqlException) t
                     : Error.error(ErrorCode.GENERAL_ERROR, t);
            }

            result = false;
        }

        sessionManager.close();

        try {
            if (result && closemode == CLOSEMODE_COMPACT) {
                clearStructures();
                reopen();
                txManager.setSystemChangeNumber(
                    txManager.getSystemChangeNumber() + 1);
                setState(DATABASE_CLOSING);
                sessionManager.closeAllSessions(true);
                logger.close(CLOSEMODE_NORMAL);
                lobManager.close();
                sessionManager.close();
            }
        } catch (Throwable t) {
            if (t instanceof HsqlException) {
                he = (HsqlException) t;
            } else {
                he = Error.error(ErrorCode.GENERAL_ERROR, t);
            }
        }

        return he;
    }

    private void setState(int state) {
        dbState = state;
    }

    int getState() {
        return dbState;
    }

    String getStateString() {

        int state = getState();

        switch (state) {

            case DATABASE_CLOSING :
                return "DATABASE_CLOSING";

            case DATABASE_ONLINE :
                return "DATABASE_ONLINE";

            case DATABASE_OPENING :
                return "DATABASE_OPENING";

            case DATABASE_SHUTDOWN :
                return "DATABASE_SHUTDOWN";

            default :
                return "UNKNOWN";
        }
    }

    public List<String> getSettingsSQLArray() {

        HsqlArrayList<String> list = new HsqlArrayList<>();
        StringBuilder         sb   = new StringBuilder();

        if (!getCatalogName().name.equals(SqlInvariants.DEFAULT_CATALOG_NAME)) {
            String name = getCatalogName().statementName;

            sb.append("ALTER CATALOG PUBLIC RENAME TO ").append(name);
            list.add(sb.toString());
            sb.setLength(0);
        }

        list.add(collation.getDatabaseCollationSQL());

        OrderedHashMap<String, Table> lobTables = schemaManager.getTables(
            SqlInvariants.LOBS_SCHEMA);

        for (int i = 0; i < lobTables.size(); i++) {
            Table table = lobTables.get(i);

            if (table.isCached()) {
                sb.append(Tokens.T_SET)
                  .append(' ')
                  .append(Tokens.T_TABLE)
                  .append(' ')
                  .append(table.getName().getSchemaQualifiedStatementName())
                  .append(' ')
                  .append(Tokens.T_TYPE)
                  .append(' ')
                  .append(Tokens.T_CACHED);
                list.add(sb.toString());
                sb.setLength(0);
            }
        }

        return list;
    }

    /**
     * Returns the schema and authorisation statements for the database.
     */
    public Result getScript(boolean indexRoots) {

        Result r = Result.newSingleColumnResult("COMMAND");

        // properties
        List<String> list = logger.getPropertiesSQLArray(indexRoots);

        r.addRows(list);

        list = getSettingsSQLArray();

        r.addRows(list);

        list = granteeManager.getSQLArray();

        r.addRows(list);

        // schemas and schema objects such as tables, sequences, etc.
        list = schemaManager.getSQLArray();

        r.addRows(list);

        // table spaces
        list = schemaManager.getTableSpaceSQLArray();

        r.addRows(list);

        // index roots
        if (indexRoots) {
            list = schemaManager.getIndexRootsSQLArray();

            r.addRows(list);
        }

        // text headers - readonly - clustered
        list = schemaManager.getTablePropsSQLArray(!indexRoots);

        r.addRows(list);

        // password complexity
        list = userManager.getAuthenticationSQLArray();

        r.addRows(list);

        // user session start schema names
        list = userManager.getInitialSchemaSQLArray();

        r.addRows(list);

        // grantee rights
        list = granteeManager.getRightsSQLArray();

        r.addRows(list);

        return r;
    }

    public String getURI() {
        return databaseType.value() + canonicalPath;
    }

    public String getCanonicalPath() {
        return canonicalPath;
    }

    public HsqlProperties getURLProperties() {
        return urlProperties;
    }

    public TimeoutRunner getTimeoutRunner() {
        return timeoutRunner;
    }

    /**
     * Starts a CHECKPOINT in the background if the database is online.
     */
    public void requestCheckpoint() {

        CheckpointRunner runner = checkpointRunner;

        if (runner != null && dbState == DATABASE_ONLINE) {
            runner.start();
        }
    }

    class CheckpointRunner implements Runnable {

        private boolean waiting;
        private boolean isStopped;
        private Thread  runThread;
        private Object  timerTask;

        public void run() {

            synchronized (this) {
                if (isStopped) {
                    return;
                }

                runThread = Thread.currentThread();
            }

            Session sysSession = null;

            try {
                Statement checkpoint =
                    ParserCommand.getAutoCheckpointStatement(
                        Database.this);

                sysSession = sessionManager.newSysSession();

                sysSession.executeSystemRequest(checkpoint);
            } catch (Throwable e) {

                // ignore exceptions
                // may be InterruptedException or IOException
            } finally {
                try {
                    sysSession.commit(false);
                    sysSession.close();
                } catch (Throwable t) {}

                synchronized (this) {
                    waiting   = false;
                    runThread = null;

                    notifyAll();
                }
            }
        }

        public synchronized void start() {

            // started only when maxLogSize is reached in file: or when deleted lobs exceed maxLogSize in mem:
            if (waiting || isStopped) {
                return;
            }

            waiting   = true;
            timerTask = DatabaseManager.getTimer().scheduleAfter(0, this);
        }

        /**
         * No checkpoint is started from now on, and the one that runs has
         * ended when this returns. It writes the same files as the close of
         * the database, so the two must not run at the same time. The locks
         * that it may wait for are released before, when the sessions are
         * closed.
         */
        public synchronized void stop() {

            boolean isInterrupted = false;

            isStopped = true;

            HsqlTimer.cancel(timerTask);

            timerTask = null;

            // the end of its session can close the database in its own thread
            while (runThread != null
                    && runThread != Thread.currentThread()) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    isInterrupted = true;
                }
            }

            if (isInterrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Sessions running a statement with timeout are added to the list. The first
     * session starts the runner. Sessions are not removed until closed.<p>
     *
     * The runner is called at second intervals. It handles the countdown for
     * each session currently running a statement with timeout. If timeout
     * is reached, the runner aborts the statement.
     */
    static class TimeoutRunner implements Runnable {

        private Object                        timerTask;
        private HsqlArrayList<TimeoutManager> timeoutList;
        int                                   abortCount;

        public void run() {

            try {
                synchronized (this) {
                    long systemMillis = System.currentTimeMillis();

                    for (int i = 0; i < timeoutList.size(); i++) {
                        TimeoutManager timeOut = timeoutList.get(i);

                        if (timeOut.isClosed()) {
                            timeoutList.remove(i);

                            i--;
                            continue;
                        }

                        boolean result = timeOut.checkTimeout(systemMillis);

                        if (result) {
                            abortCount++;
                        }
                    }
                }
            } catch (Throwable e) {

                // ignore exceptions
                // may be InterruptedException or IOException
            }
        }

        public void stop() {

            synchronized (this) {
                if (timerTask == null) {
                    return;
                }

                HsqlTimer.cancel(timerTask);

                timerTask   = null;
                timeoutList = null;
            }
        }

        public void addSession(TimeoutManager timeout) {

            synchronized (this) {
                if (timerTask == null) {
                    start();
                }

                timeoutList.add(timeout);
            }
        }

        private void start() {

            timeoutList = new HsqlArrayList<>();
            timerTask = DatabaseManager.getTimer()
                                       .schedulePeriodicallyAfter(
                                           1000,
                                           1000,
                                           this,
                                           true);
        }
    }
}
