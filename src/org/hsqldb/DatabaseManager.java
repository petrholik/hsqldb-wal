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


package org.hsqldb;

import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicInteger;

import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;
import org.hsqldb.lib.FileUtil;
import org.hsqldb.lib.HashMap;
import org.hsqldb.lib.HashSet;
import org.hsqldb.lib.HsqlArrayList;
import org.hsqldb.lib.HsqlTimer;
import org.hsqldb.lib.IntKeyHashMap;
import org.hsqldb.lib.Iterator;
import org.hsqldb.lib.Notified;
import org.hsqldb.map.ValuePool;
import org.hsqldb.persist.HsqlProperties;

/**
 * Handles initial attempts to connect to HSQLDB databases within the JVM
 * (or a classloader within the JVM). Opens the database if it is not open
 * or connects to it if it is already open. This allows the same database to
 * be used by different instances of Server and by direct connections.<p>
 *
 * Maintains a map of Server instances and notifies each server when its
 * database has shut down.<p>
 *
 * Maintains a reference to the timer used for file locks and logging.<p>
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.3
 * @since 1.7.2
 */
public class DatabaseManager {

    // Database and Server registry

    /** provides unique ID's for the Databases currently in registry */
    private static AtomicInteger dbIDCounter = new AtomicInteger();

    /** name to Database mapping for mem: databases */
    static final HashMap<String, Database> memDatabaseMap = new HashMap<>();

    /** File to Database mapping for file: databases */
    static final HashMap<String, Database> fileDatabaseMap = new HashMap<>();

    /** File to Database mapping for res: databases */
    static final HashMap<String, Database> resDatabaseMap = new HashMap<>();

    /** id number to Database for Databases currently in registry */
    static final IntKeyHashMap<Database> databaseIDMap = new IntKeyHashMap<>();

    /**
     * Returns a list containing the URI (type + path) for all the databases.
     */
    public static HsqlArrayList<String> getDatabaseURIs() {

        HsqlArrayList<String> list = new HsqlArrayList<>();

        synchronized (databaseIDMap) {
            Iterator<Database> it = databaseIDMap.values().iterator();

            while (it.hasNext()) {
                Database db = it.next();

                list.add(db.getURI());
            }
        }

        return list;
    }

    /**
     * Closes all the databases using the given mode.<p>
     *
     * CLOSEMODE_IMMEDIATELY = 1;
     * CLOSEMODE_NORMAL      = 2;
     * CLOSEMODE_COMPACT     = 3;
     * CLOSEMODE_SCRIPT      = 4;
     */
    public static void closeDatabases(int mode) {

        synchronized (databaseIDMap) {
            Iterator<Database> it = databaseIDMap.values().iterator();

            while (it.hasNext()) {
                Database db = it.next();

                try {
                    db.close(mode);
                } catch (HsqlException e) {}
            }
        }
    }

    /**
     * Used by server to open a new session
     */
    public static Session newSession(
            int dbID,
            String user,
            String password,
            String zoneString) {

        Database db;

        synchronized (databaseIDMap) {
            db = databaseIDMap.get(dbID);
        }

        if (db == null) {
            return null;
        }

        Session session = db.connect(
            user,
            password,
            TimeZone.getTimeZone(zoneString));

        session.isNetwork = true;

        return session;
    }

    /**
     * Used by Servlet, whose clients get the results over the network
     */
    public static Session newNetworkSession(
            String type,
            String path,
            String user,
            String password,
            HsqlProperties props,
            TimeZone zone) {

        Session session = newSession(type, path, user, password, props, zone);

        session.isNetwork = true;

        return session;
    }

    /**
     * Used by in-process connections
     */
    public static Session newSession(
            String type,
            String path,
            String user,
            String password,
            HsqlProperties props,
            TimeZone zone) {

        while (true) {
            Database db = getDatabase(type, path, props);

            try {
                synchronized (db) {
                    if (db.isOnline() || !db.awaitLastClose()) {
                        return db.connect(user, password, zone);
                    }
                }
            } catch (HsqlException e) {
                if (!isServerDB(db)) {
                    db.closeIfNotConnected();
                }

                throw e;
            }
        }
    }

    /**
     * Returns an existing session. Used with repeat HTTP connections
     * belonging to the same JDBC Connection / HSQL Session pair.
     */
    public static Session getSession(int dbId, long sessionId) {

        Database db;

        synchronized (databaseIDMap) {
            db = databaseIDMap.get(dbId);
        }

        return db == null
               ? null
               : db.sessionManager.getSession(sessionId);
    }

    /**
     * Used by server to open or create a database
     */
    public static int getDatabase(
            String type,
            String path,
            Notified server,
            HsqlProperties props) {

        Database db = getDatabase(type, path, props);

        registerServer(server, db);

        return db.databaseID;
    }

    public static Database getDatabase(int id) {
        synchronized (databaseIDMap) {
            return databaseIDMap.get(id);
        }
    }

    public static void shutdownDatabases(Notified server, int shutdownMode) {

        Database[] dbArray;

        synchronized (serverMap) {
            HashSet<Database> databases = serverMap.get(server);

            if (databases == null) {
                dbArray = new Database[0];
            } else {
                dbArray = new Database[databases.size()];

                databases.toArray(dbArray);
            }
        }

        for (int i = 0; i < dbArray.length; i++) {
            dbArray[i].close(shutdownMode);
        }
    }

    /**
     * This has to be improved once a threading model is in place.
     * Current behaviour:
     *
     * Attempts to connect to different databases do not block. Two db's can
     * open simultaneously.
     *
     * Attempts to connect to a db while it is opening, or while it is closed
     * together with its last connection, will block until the db is open or
     * closed. At this point the db state is either DATABASE_ONLINE (after
     * db.open() has returned) which allows a new connection to be made, or the
     * state is DATABASE_SHUTDOWN which means the db can be opened again for
     * the new connection. Attempts to connect during SHUTDOWN fail.
     */
    public static Database getDatabase(
            String dbtype,
            String path,
            HsqlProperties props) {

        // If the (type, path) pair does not correspond to a registered
        // instance, then getDatabaseObject() returns a newly constructed
        // and registered Database instance.
        // The database state will be DATABASE_SHUTDOWN,
        // which means that the switch below will attempt to
        // open the database instance.
        DatabaseType type = DatabaseType.get(dbtype);

        while (true) {
            Database db = getDatabaseObject(type, path, props);

            if (openDatabase(db)) {
                return db;
            }
        }
    }

    /**
     * Opens the database if it is not open. Returns false if it was closed
     * while this attempt was waiting. That object is not used again, because
     * another thread may already open a new one.
     */
    private static boolean openDatabase(Database db) {

        synchronized (db) {
            switch (db.getState()) {

                case Database.DATABASE_ONLINE :
                    break;

                case Database.DATABASE_SHUTDOWN :
                    if (getDatabase(db.databaseID) != db) {
                        return false;
                    }

                    db.open();
                    break;

                // Database.close() does not hold the lock on the database
                case Database.DATABASE_CLOSING :
                    if (db.awaitLastClose()) {
                        return false;
                    }

                // SHUTDOWN COMPACT opens the database again, and db.open()
                // is called only from this block
                case Database.DATABASE_OPENING :
                    throw Error.error(
                        ErrorCode.LOCK_FILE_ACQUISITION_FAILURE,
                        ErrorCode.M_DatabaseManager_getDatabase);
            }
        }

        return true;
    }

    private static synchronized Database getDatabaseObject(
            DatabaseType type,
            String path,
            HsqlProperties props) {

        Database                  db;
        String                    key = path;
        HashMap<String, Database> databaseMap;

        switch (type) {

            case DB_FILE : {
                databaseMap = fileDatabaseMap;
                key         = filePathToKey(path);

                synchronized (databaseMap) {
                    db = databaseMap.get(key);

                    if (db == null) {
                        if (databaseMap.size() > 0) {
                            Iterator<String> it = databaseMap.keySet()
                                                             .iterator();

                            while (it.hasNext()) {
                                String current = it.next();

                                if (key.equalsIgnoreCase(current)) {
                                    key = current;
                                    break;
                                }
                            }
                        }
                    }
                }

                break;
            }

            case DB_RES : {
                databaseMap = resDatabaseMap;
                break;
            }

            case DB_MEM : {
                databaseMap = memDatabaseMap;
                break;
            }

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "DatabaseManager");
        }

        synchronized (databaseMap) {
            db = databaseMap.get(key);
        }

        if (db == null) {
            db            = new Database(type, path, key, props);
            db.databaseID = dbIDCounter.getAndIncrement();

            synchronized (databaseIDMap) {
                databaseIDMap.put(db.databaseID, db);
            }

            synchronized (databaseMap) {
                databaseMap.put(key, db);
            }
        }

        return db;
    }

    /**
     * Looks up database of a given type and path in the registry. Returns
     * null if there is none.
     */
    public static synchronized Database lookupDatabaseObject(
            DatabaseType type,
            String path) {

        String                    key = path;
        HashMap<String, Database> databaseMap;

        switch (type) {

            case DB_FILE :
                databaseMap = fileDatabaseMap;
                key         = filePathToKey(path);
                break;

            case DB_RES :
                databaseMap = resDatabaseMap;
                break;

            case DB_MEM :
                databaseMap = memDatabaseMap;
                break;

            default :
                throw(Error.runtimeError(ErrorCode.U_S0500, "DatabaseManager"));
        }

        synchronized (databaseMap) {
            return databaseMap.get(key);
        }
    }

    /**
     * Removes the database from registry.
     */
    static void removeDatabase(Database database) {

        int                       dbID = database.databaseID;
        DatabaseType              type = database.getType();
        String                    key  = database.getCanonicalPath();
        HashMap<String, Database> databaseMap;

        if (type == DatabaseType.DB_FILE) {
            databaseMap = fileDatabaseMap;
        } else if (type == DatabaseType.DB_RES) {
            databaseMap = resDatabaseMap;
        } else if (type == DatabaseType.DB_MEM) {
            databaseMap = memDatabaseMap;
        } else {
            throw(Error.runtimeError(ErrorCode.U_S0500, "DatabaseManager"));
        }

        boolean isEmpty;

        synchronized (databaseIDMap) {
            databaseIDMap.remove(dbID);

            isEmpty = databaseIDMap.isEmpty();
        }

        synchronized (databaseMap) {
            if (databaseMap.get(key) == database) {
                databaseMap.remove(key);
            }
        }

        if (isEmpty) {
            ValuePool.resetPool();
        }
    }

    /**
     * Maintains a map of servers to sets of databases.
     * Servers register each of their databases.
     * When a database is shutdown, all the servers accessing it are notified.
     * The database is then removed form the sets for all servers and the
     * servers that have no other database are removed from the map.
     */
    static final HashMap<Notified, HashSet<Database>> serverMap =
        new HashMap<>();

    /**
     * Deregisters a server completely.
     */
    public static void deRegisterServer(Notified server) {
        synchronized (serverMap) {
            serverMap.remove(server);
        }
    }

    /**
     * Registers a server as serving a given database.
     */
    private static void registerServer(Notified server, Database db) {

        synchronized (serverMap) {
            if (!serverMap.containsKey(server)) {
                serverMap.put(server, new HashSet<>());
            }

            HashSet<Database> databases = serverMap.get(server);

            databases.add(db);
        }
    }

    /**
     * Notifies all servers that serve the database that the database has been
     * shutdown.
     */
    static void notifyServers(Database db) {

        Notified[] servers;

        synchronized (serverMap) {
            servers = new Notified[serverMap.size()];

            serverMap.keysToArray(servers);
        }

        for (int i = 0; i < servers.length; i++) {
            Notified          server = servers[i];
            HashSet<Database> databases;
            boolean           removed = false;

            synchronized (serverMap) {
                databases = serverMap.get(server);
            }

            if (databases != null) {
                synchronized (databases) {
                    removed = databases.remove(db);
                }
            }

            if (removed) {
                server.notify(db.databaseID);
            }
        }
    }

    static boolean isServerDB(Database db) {

        synchronized (serverMap) {
            Iterator<Notified> it = serverMap.keySet().iterator();

            while (it.hasNext()) {
                Notified          server    = it.next();
                HashSet<Database> databases = serverMap.get(server);

                if (databases.contains(db)) {
                    return true;
                }
            }
        }

        return false;
    }

    // Timer
    private static final HsqlTimer timer = new HsqlTimer();

    public static HsqlTimer getTimer() {
        return timer;
    }

    // converts file path to database lookup key, converting any
    // thrown exception to an HsqlException in the process
    private static String filePathToKey(String path) {

        try {
            return FileUtil.getFileUtil().canonicalPath(path);
        } catch (Exception e) {
            return path;
        }
    }
}
