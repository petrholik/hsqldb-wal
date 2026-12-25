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


package org.hsqldb.persist;

import java.util.NoSuchElementException;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import org.hsqldb.ColumnSchema;
import org.hsqldb.Row;
import org.hsqldb.RowAVL;
import org.hsqldb.RowAVLDisk;
import org.hsqldb.RowAVLDiskLarge;
import org.hsqldb.RowAction;
import org.hsqldb.RowActionBase;
import org.hsqldb.Session;
import org.hsqldb.Table;
import org.hsqldb.TransactionManager;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.index.Index;
import org.hsqldb.index.IndexAVL;
import org.hsqldb.index.NodeAVL;
import org.hsqldb.index.NodeAVLDisk;
import org.hsqldb.lib.ArrayUtil;
import org.hsqldb.lib.DoubleIntIndex;
import org.hsqldb.lib.DoubleLongIndex;
import org.hsqldb.lib.LongKeyHashMap;
import org.hsqldb.lib.LongLookup;
import org.hsqldb.navigator.RowIterator;
import org.hsqldb.rowio.RowInputInterface;
import org.hsqldb.rowio.RowOutputInterface;
import org.hsqldb.types.Type;

/*
 * Implementation of PersistentStore for CACHED tables.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.5
 * @since 1.9.0
 */
public class RowStoreAVLDisk extends RowStoreAVL {

    private static final int copyBufferSize = 128 * 1024;

    // the memory for the keys of new indexes, set only by tests; -1 is for an
    // eighth of the memory
    static long maxKeyMemory = -1;

    DataFileCache      cache;
    RowOutputInterface rowOut;
    boolean            largeData;

    // the number of indexes copied with the rows by moveData(), and of those
    // built before the rows were written
    int copiedIndexCount;
    int builtIndexCount;

    public RowStoreAVLDisk(DataFileCache cache, Table table) {

        this.table        = table;
        this.database     = table.database;
        this.indexList    = table.getIndexList();
        this.accessorList = new CachedObject[indexList.length];
        this.cache        = cache;
        rowOut            = cache.rowOut.duplicate();
        largeData         = database.logger.getDataFileFactor() > 1;

        cache.adjustStoreCount(1);

        rowActionMap = new LongKeyHashMap<>(
            8,
            database.logger.propRowStoreFairLocks);
        largeData  = database.logger.propLargeData;
        tableSpace = cache.spaceManager.getTableSpace(table.getSpaceID());
        lock = new ReentrantReadWriteLock(
            database.logger.propRowStoreFairLocks);
        readLock   = lock.readLock();
        writeLock  = lock.writeLock();
    }

    public boolean isMemory() {
        return false;
    }

    private void set(CachedObject object) {

        if (database.txManager.isMVRows()) {
            RowAction action = rowActionMap.get(object.getPos());

            if (action != null) {
                ((Row) object).rowAction = action;
            }
        }
    }

    public CachedObject get(long key, boolean keep) {
        CachedObject object = cache.get(key, this, keep);

        return object;
    }

    public CachedObject get(long key) {
        CachedObject object = cache.get(key, this, false);

        return object;
    }

    public CachedObject get(CachedObject object, boolean keep) {
        object = cache.get(object, this, keep);

        return object;
    }

    public void add(Session session, CachedObject object, boolean tx) {

        int size = object.getRealSize(rowOut);

        size += indexList.length * NodeAVLDisk.SIZE_IN_BYTE;
        size = rowOut.getStorageSize(size);

        object.setStorageSize(size);

        long pos = tableSpace.getFilePosition(size);

        object.setPos(pos);

        if (tx) {
            RowAction action = RowAction.addInsertAction(
                session,
                table,
                this,
                (Row) object);

            if (database.txManager.isMVRows()) {
                rowActionMap.put(object.getPos(), action);
            }
        }

        cache.add(object, false);

        storageSize += size;
    }

    public boolean canRead(Session session, long pos, int mode, int[] colMap) {

        if (database.txManager.isMVRows()) {
            RowAction action = rowActionMap.get(pos);

            if (action == null) {
                return true;
            }

            return action.canRead(session, mode, colMap);
        }

        return true;
    }

    public boolean canRead(
            Session session,
            CachedObject object,
            int mode,
            int[] colMap) {

        RowAction action = ((Row) object).rowAction;

        if (action == null) {
            return true;
        }

        return action.canRead(session, mode, colMap);
    }

    public CachedObject get(RowInputInterface in) {

        Row row;

        if (largeData) {
            row = new RowAVLDiskLarge(this, in);
        } else {
            row = new RowAVLDisk(this, in);
        }

        set(row);

        return row;
    }

    public CachedObject getNewCachedObject(
            Session session,
            Object object,
            boolean tx) {

        Row row;

        if (largeData) {
            row = new RowAVLDiskLarge(table, (Object[]) object, this);
        } else {
            row = new RowAVLDisk(table, (Object[]) object, this);
        }

        add(session, row, tx);

        return row;
    }

    public void delete(Session session, Row row) {

        try {
            row = (Row) get(row, true);

            super.delete(session, row);
        } finally {
            row.keepInMemory(false);
        }
    }

    public void indexRow(Session session, Row row) {

        try {
            row = (Row) get(row, true);

            super.indexRow(session, row);
        } finally {
            row.keepInMemory(false);
        }
    }

    public void removeAll() {

        writeLock();

        try {
            if (cache.spaceManager.isMultiSpace()) {
                if (tableSpace.isDefaultSpace()) {
                    LongLookup pointerLookup = getPointerList();

                    removeDefaultSpaces(pointerLookup);
                } else {
                    cache.spaceManager.freeTableSpace(tableSpace.getSpaceID());
                }
            }

            elementCount.set(0);
            ArrayUtil.fillArray(accessorList, null);
        } finally {
            writeUnlock();
        }
    }

    public void remove(CachedObject object) {

        cache.remove(object);
        tableSpace.release(object.getPos(), object.getStorageSize());

        storageSize -= object.getStorageSize();
    }

    public void commitPersistence(CachedObject row) {}

    public void postCommitAction(Session session, RowAction action) {

        if (action.getType() == RowAction.ACTION_NONE) {
            Lock mapLock = rowActionMap.getWriteLock();

            mapLock.lock();

            try {

                // remove only if not changed
                if (action.getType() == RowActionBase.ACTION_NONE) {
                    rowActionMap.remove(action.getPos());
                }
            } finally {
                mapLock.unlock();
            }
        } else if (action.getType() == RowAction.ACTION_DELETE_FINAL
                   && !action.isDeleteComplete()) {
            writeLock();

            try {

                // the table was replaced or dropped after the row was deleted
                if (cache == null) {
                    return;
                }

                action.setDeleteComplete();

                Row row = action.getRow();

                delete(session, row);

                // remove info after delete but before removing persistence
                rowActionMap.remove(row.getPos());
                remove(row);
            } finally {
                writeUnlock();
            }
        }
    }

    public void commitRow(
            Session session,
            Row row,
            int changeAction,
            int txModel) {

        Object[] data = row.getData();

        switch (changeAction) {

            case RowAction.ACTION_DELETE :
                database.logger.writeDeleteStatement(
                    session,
                    (Table) table,
                    data);

                if (txModel == TransactionManager.LOCKS) {
                    remove(row);
                }

                break;

            case RowAction.ACTION_INSERT :
                database.logger.writeInsertStatement(
                    session,
                    row,
                    (Table) table);
                break;

            case RowAction.ACTION_INSERT_DELETE :

                // INSERT + DELETE
                if (txModel == TransactionManager.LOCKS) {
                    remove(row);
                }

                break;

            case RowAction.ACTION_DELETE_FINAL :
                delete(session, row);

                // remove info after delete but before removing persistence
                if (database.txManager.isMVRows()) {
                    rowActionMap.remove(row.getPos());
                }

                remove(row);
                break;
        }
    }

    public void rollbackRow(
            Session session,
            Row row,
            int changeAction,
            int txModel) {

        switch (changeAction) {

            case RowAction.ACTION_DELETE :
                if (txModel == TransactionManager.LOCKS) {
                    row = (Row) get(row, true);

                    ((RowAVL) row).setNewNodes(this);
                    row.keepInMemory(false);
                    indexRow(session, row);
                } else {
                    RowAction ra = row.getAction();

                    if (ra.getType() == RowAction.ACTION_NONE) {
                        rowActionMap.remove(row.getPos());
                    }
                }

                break;

            case RowAction.ACTION_INSERT :
                delete(session, row);

                // remove info after delete but before removing persistence
                if (database.txManager.isMVRows()) {
                    rowActionMap.remove(row.getPos());
                }

                remove(row);
                break;

            case RowAction.ACTION_INSERT_DELETE :
                if (txModel == TransactionManager.LOCKS) {
                    remove(row);
                } else {

                    // INSERT + DELETE
                    delete(session, row);

                    // remove info after delete but before removing persistence
                    rowActionMap.remove(row.getPos());
                    remove(row);
                }

                break;
        }
    }

    public RowAction addDeleteActionToRow(
            Session session,
            Row row,
            int[] colMap,
            boolean isMV) {

        RowAction action = null;

        if (!isMV) {
            synchronized (row) {
                return RowAction.addDeleteAction(
                    session,
                    table,
                    this,
                    row,
                    colMap);
            }
        }

        row = (Row) cache.get(row, this, true);

        Lock mapLock = rowActionMap.getWriteLock();

        mapLock.lock();

        try {
            action = RowAction.addDeleteAction(
                session,
                table,
                this,
                row,
                colMap);

            if (action != null) {
                rowActionMap.put(action.getPos(), action);
            }
        } finally {
            mapLock.unlock();
            row.keepInMemory(false);
        }

        return action;
    }

    public DataFileCache getCache() {
        return cache;
    }

    /**
     * Works only for TEXT TABLE as others need specific spaceManager
     */
    public void setCache(DataFileCache cache) {
        throw Error.runtimeError(ErrorCode.U_S0500, "RowStoreAVLDisk");
    }

    public void release() {

        writeLock();

        try {
            cache.adjustStoreCount(-1);

            cache = null;

            elementCount.set(0);
            ArrayUtil.fillArray(accessorList, null);
        } finally {
            writeUnlock();
        }
    }

    public CachedObject getAccessor(Index key) {

        int position = key.getPosition();

        if (position >= accessorList.length) {
            throw Error.runtimeError(ErrorCode.U_S0500, "RowStoreAVLDisk");
        }

        NodeAVL node = (NodeAVL) accessorList[position];

        if (node == null) {
            return null;
        }

        RowAVL row = (RowAVL) get(node.getRow(this), false);

        node                            = row.getNode(key.getPosition());
        accessorList[key.getPosition()] = node;

        return node;
    }

    /**
     *  Sets the index roots of a cached table to specified file pointers.
     *  If a file pointer is -1 then the particular index root is null. A null
     *  index root signifies an empty table. Accordingly, all index roots should
     *  be null or all should be a valid file pointer/reference.
     */
    public void setAccessors(long base, long[] accessors, long cardinality) {

        for (int index = 0; index < indexList.length; index++) {
            setAccessor(indexList[index], accessors[index]);
        }

        setElementCount(cardinality);
    }

    public void setAccessor(Index key, long accessor) {

        CachedObject object = get(accessor, false);

        if (object != null) {
            NodeAVL node = ((RowAVL) object).getNode(key.getPosition());

            object = node;
        }

        setAccessor(key, object);
    }

    public void resetAccessorKeys(Session session, Index[] keys) {

        if (indexList.length == 0 || accessorList[0] == null) {
            indexList    = keys;
            accessorList = new CachedObject[indexList.length];

            return;
        }

        throw Error.runtimeError(ErrorCode.U_S0500, "RowStoreAVLDisk");
    }

    public void setReadOnly(boolean readOnly) {}

    public void setSpaceManager(Session session) {

        if (table.getSpaceID() == DataSpaceManager.tableIdDefault) {
            return;
        }

        TableSpaceManager tableSpace = cache.spaceManager.getTableSpace(
            table.getSpaceID());

        setSpaceManager(tableSpace);
        moveDataToSpace(session);
    }

    public void moveDataToSpace(Session session) {

        Table table    = (Table) this.table;
        long  rowCount = elementCount();

        if (rowCount == 0) {
            return;
        }

        if (rowCount > Integer.MAX_VALUE) {

            // error too big
            return;
        }

        writeLock();

        try {
            LongLookup pointerLookup = getPointerList();
            LongLookup removeList    = pointerLookup.duplicate();

            moveDataToNewSpace(cache, pointerLookup);

            CachedObject[] newAccessorList =
                new CachedObject[accessorList.length];

            for (int i = 0; i < accessorList.length; i++) {
                Index   key  = indexList[i];
                long    pos  = pointerLookup.lookup(accessorList[i].getPos());
                RowAVL  row  = (RowAVL) cache.get(pos, this, false);
                NodeAVL node = row.getNode(key.getPosition());

                newAccessorList[key.getPosition()] = node;
            }

            removeDefaultSpaces(removeList);

            accessorList = newAccessorList;
        } finally {
            writeUnlock();
        }

        database.logger.logDetailEvent("table written " + table.getName().name);
    }

    /**
     * Copies the rows together with their index nodes. The indexes that the
     * old table has too are not built again: only the pointers in the nodes
     * are changed to the new positions of the rows, as in a defrag. The nodes
     * of the other indexes are made from the sorted keys of the rows. If there
     * is not enough memory for the keys, the rows are inserted into the index
     * after all of them are copied.<p>
     *
     * Rows with equal values in an index are ordered by position, so the new
     * positions must be in the same order as the old ones.<p>
     *
     * Each row is read twice, first to find out its new size and position,
     * then to write it with the pointers to the other rows, so this is used
     * only when both reads give the same data.<p>
     *
     * The indexes of a system-versioned table have also the time of each row
     * in their order. Such a table is not copied in this way.
     */
    boolean copyRows(
            Session session,
            PersistentStore other,
            int[] colIndex,
            int adjust,
            Object[] defaultLobs) {

        if (!(other instanceof RowStoreAVLDisk)) {
            return false;
        }

        RowStoreAVLDisk source = (RowStoreAVLDisk) other;

        if (source.cache != cache
                || table.isSystemVersioned
                || source.table.isSystemVersioned
                || source.elementCount() > Integer.MAX_VALUE
                || !isDataStable(source, colIndex, adjust)
                || source.hasDeletedRows(session)) {
            return false;
        }

        // for each index, the position of the old index to copy, or -1
        int[] sourceIndex = new int[indexList.length];

        setSourceIndexes(source, sourceIndex, colIndex, adjust);

        IndexTreeBuilder[] builders = getIndexBuilders(session, sourceIndex);
        LongLookup         pointerLookup;

        try {
            int capacity = Math.max((int) source.elementCount(), 16);

            pointerLookup = largeData
                            ? (LongLookup) new DoubleLongIndex(capacity)
                            : new DoubleIntIndex(capacity);
        } catch (OutOfMemoryError e) {
            return false;
        }

        Table       table = (Table) this.table;
        RowIterator it    = source.rowIterator();

        while (it.next()) {
            Row row = it.getCurrentRow();
            Object[] data = getMovedData(
                session,
                source,
                row,
                colIndex,
                adjust,
                defaultLobs);

            table.enforceRowConstraints(session, data);
            pointerLookup.addUnsorted(
                row.getPos(),
                getNewStorageSize(new Row(table, data)));

            for (int i = 0; i < builders.length; i++) {
                if (builders[i] != null) {
                    builders[i].add(data, row.getPos());
                }
            }
        }

        pointerLookup.sort();

        for (int i = 0; i < builders.length; i++) {
            if (builders[i] == null) {
                continue;
            }

            int duplicate = builders[i].sort(pointerLookup);

            if (duplicate >= 0) {
                Row row = (Row) source.get(
                    pointerLookup.getLongKey(duplicate),
                    false);

                throw ((IndexAVL) indexList[i]).getDuplicateException(
                    getMovedData(
                        session,
                        source,
                        row,
                        colIndex,
                        adjust,
                        defaultLobs));
            }

            if (!builders[i].isUsable()) {
                builders[i] = null;
            }
        }

        long lastLimit = allocateRows(pointerLookup);

        if (lastLimit < 0) {
            return false;
        }

        writeRows(
            session,
            source,
            sourceIndex,
            builders,
            pointerLookup,
            lastLimit,
            colIndex,
            adjust,
            defaultLobs);
        elementCount.set(pointerLookup.size());

        if (pointerLookup.size() > 16 * 1024) {
            baseElementCount = pointerLookup.size();
        }

        for (int i = 0; i < indexList.length; i++) {
            if (sourceIndex[i] >= 0) {
                CachedObject root =
                    source.getAccessor(source.indexList[sourceIndex[i]]);

                setAccessor(
                    indexList[i],
                    pointerLookup.lookup(root.getPos()));

                copiedIndexCount++;
            } else if (builders[i] != null) {
                setAccessor(
                    indexList[i],
                    builders[i].getRootPosition(pointerLookup));

                builtIndexCount++;
            }
        }

        int insertCount = indexList.length - copiedIndexCount
                          - builtIndexCount;

        if (insertCount > 0) {
            insertIntoIndexes(session, sourceIndex, builders, pointerLookup);
        }

        database.logger.logDetailEvent(
            "table copied " + table.getName().name + " rows: "
            + pointerLookup.size() + " indexes copied: " + copiedIndexCount
            + " built: " + builtIndexCount + " inserted: " + insertCount);

        return true;
    }

    /**
     * Returns a builder for each index that cannot be copied. Their keys take
     * at most an eighth of the memory.
     */
    private IndexTreeBuilder[] getIndexBuilders(
            Session session,
            int[] sourceIndex) {

        IndexTreeBuilder[] builders = new IndexTreeBuilder[indexList.length];
        int                count    = 0;
        long               maxSize  = maxKeyMemory < 0
                                      ? Runtime.getRuntime().maxMemory() / 8
                                      : maxKeyMemory;

        for (int i = 0; i < indexList.length; i++) {
            if (sourceIndex[i] < 0) {
                count++;
            }
        }

        for (int i = 0; i < indexList.length; i++) {
            if (sourceIndex[i] < 0) {
                builders[i] = new IndexTreeBuilder(
                    session,
                    (IndexAVL) indexList[i],
                    largeData,
                    maxSize / count);
            }
        }

        return builders;
    }

    /**
     * Returns true if getMovedData() returns the same data each time it is
     * called for a row, and has no effects.
     */
    private boolean isDataStable(
            RowStoreAVLDisk source,
            int[] colIndex,
            int adjust) {

        Table table = (Table) this.table;

        for (int i = 0; i < colIndex.length; i++) {
            if (adjust > 0) {
                ColumnSchema column = table.getColumn(colIndex[i]);

                if (column.isIdentity()
                        || column.isGenerated()
                        || column.isSystemPeriod()) {
                    return false;
                }

                if (!isDefaultLob(column) && !column.isDefaultStable()) {
                    return false;
                }
            } else if (adjust == 0) {
                Type oldType = source.table.getColumnTypes()[colIndex[i]];
                Type newType = table.getColumnTypes()[colIndex[i]];

                // the conversion can create LOBs
                if (table.getColumn(colIndex[i]).isIdentity()
                        || oldType.isLobType()
                        || newType.isLobType()
                        || oldType.isArrayType()
                        || newType.isArrayType()) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Returns true if the store still has rows that are deleted, or were
     * updated, for the session. They are in the indexes too.
     */
    private boolean hasDeletedRows(Session session) {

        Object[] actions = rowActionMap.valuesToArray();

        for (int i = 0; i < actions.length; i++) {
            RowAction action = (RowAction) actions[i];

            if (action != null
                    && !action.canRead(session,
                                       TransactionManager.ACTION_READ,
                                       null)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Finds the old index with the same order of rows for each index. An old
     * index on a removed or converted column is not used.
     */
    private void setSourceIndexes(
            RowStoreAVLDisk source,
            int[] sourceIndex,
            int[] colIndex,
            int adjust) {

        ArrayUtil.fillArray(sourceIndex, -1);

        for (int j = 0; j < source.indexList.length; j++) {
            Index index   = source.indexList[j];
            int[] columns = index.getColumns();

            if (adjust <= 0
                    && ArrayUtil.countCommonElements(columns, colIndex) > 0) {
                continue;
            }

            columns = ArrayUtil.toAdjustedColumnArray(
                columns,
                colIndex,
                adjust);

            for (int i = 0; i < indexList.length; i++) {
                if (sourceIndex[i] < 0
                        && ((IndexAVL) indexList[i]).hasSameOrder(
                            index,
                            columns)) {
                    sourceIndex[i] = j;
                }
            }
        }
    }

    private int getNewStorageSize(Row row) {

        int size = rowOut.getSize(row);

        size += indexList.length * NodeAVLDisk.SIZE_IN_BYTE;

        return rowOut.getStorageSize(size);
    }

    /**
     * Replaces the sizes in the list with the new positions of the rows.
     * Returns the end of the last row, or -1 if a position is lower than the
     * previous one. This can happen when the database has table spaces and
     * the table has none of its own. The space allocated until then, less
     * than one file block, is lost until the next defrag.
     */
    private long allocateRows(LongLookup pointerLookup) {

        int  scale = cache.getDataFileScale();
        long limit = 0;
        long total = 0;

        for (int i = 0; i < pointerLookup.size(); i++) {
            int  size = (int) pointerLookup.getLongValue(i);
            long pos  = tableSpace.getNewFilePosition(size);

            if (pos < limit) {
                return -1;
            }

            limit = pos + size / scale;
            total += size;

            pointerLookup.setLongValue(i, pos);
        }

        storageSize += total;

        return limit;
    }

    /**
     * Writes the rows to their new positions, in the order of positions. The
     * nodes of the indexes that are neither copied nor built are empty. An
     * index with nodes that do not make up one tree with all the rows, which
     * can only be damaged, is marked as not copied.
     */
    private void writeRows(
            Session session,
            RowStoreAVLDisk source,
            int[] sourceIndex,
            IndexTreeBuilder[] builders,
            LongLookup pointerLookup,
            long lastLimit,
            int[] colIndex,
            int adjust,
            Object[] defaultLobs) {

        Table  table      = (Table) this.table;
        Type[] types      = table.getColumnTypes();
        int    scale      = cache.getDataFileScale();
        int    count      = pointerLookup.size();
        int[]  rootCount  = new int[indexList.length];
        long[] childCount = new long[indexList.length];
        byte[] buffer     = new byte[copyBufferSize];
        long   bufferPos  = 0;
        int    length     = 0;

        for (int i = 0; i < count; i++) {
            RowAVL oldRow = (RowAVL) source.get(
                pointerLookup.getLongKey(i),
                false);
            Row row = new Row(
                table,
                getMovedData(
                    session,
                    source,
                    oldRow,
                    colIndex,
                    adjust,
                    defaultLobs));
            int  size  = getNewStorageSize(row);
            long pos   = pointerLookup.getLongValue(i);
            long limit = i + 1 < count
                         ? pointerLookup.getLongValue(i + 1)
                         : lastLimit;

            if (pos + size / scale > limit) {
                throw Error.error(
                    ErrorCode.GENERAL_ERROR,
                    "row size " + table.getName().name);
            }

            rowOut.reset(size);
            rowOut.writeSize(size);

            for (int j = 0; j < indexList.length; j++) {
                int start = rowOut.size();

                if (sourceIndex[j] >= 0) {
                    NodeAVL node = oldRow.getNode(sourceIndex[j]);

                    try {
                        node.write(rowOut, pointerLookup);

                        childCount[j] += node.getChildCount();

                        if (!node.hasParent()) {
                            rootCount[j]++;
                        }

                        continue;
                    } catch (NoSuchElementException e) {
                        sourceIndex[j] = -1;

                        rowOut.getOutputStream().setPosition(start);
                    }
                } else if (builders[j] != null) {
                    builders[j].writeNode(rowOut, i, pointerLookup);

                    continue;
                }

                rowOut.getOutputStream().fill(0, NodeAVLDisk.SIZE_IN_BYTE);
            }

            rowOut.writeData(row, types);
            rowOut.writeEnd();

            if (length > 0
                    && (pos != bufferPos + length / scale
                        || length + size > buffer.length)) {
                cache.saveNewRows(bufferPos, buffer, length);

                length = 0;
            }

            if (length == 0) {
                bufferPos = pos;

                if (size > buffer.length) {
                    buffer = new byte[size];
                }
            }

            System.arraycopy(
                rowOut.getOutputStream().getBuffer(),
                0,
                buffer,
                length,
                size);

            length += size;
        }

        cache.saveNewRows(bufferPos, buffer, length);

        for (int j = 0; j < indexList.length; j++) {
            if (sourceIndex[j] < 0) {
                continue;
            }

            NodeAVL root = (NodeAVL) source.getAccessor(
                source.indexList[sourceIndex[j]]);

            if (rootCount[j] != 1
                    || childCount[j] != count - 1
                    || root == null
                    || root.hasParent()
                    || pointerLookup.lookup(root.getPos(), -1) < 0) {
                sourceIndex[j] = -1;
            }
        }
    }

    /**
     * Inserts the rows into the indexes that were neither copied nor built.
     */
    private void insertIntoIndexes(
            Session session,
            int[] sourceIndex,
            IndexTreeBuilder[] builders,
            LongLookup pointerLookup) {

        for (int i = 0; i < pointerLookup.size(); i++) {
            RowAVL row = (RowAVL) get(pointerLookup.getLongValue(i), true);

            try {
                for (int j = 0; j < indexList.length; j++) {
                    if (sourceIndex[j] < 0 && builders[j] == null) {
                        NodeAVL node = row.getNode(j);

                        // written before the index was found damaged
                        if (node.hasParent() || node.getChildCount() > 0) {
                            node.delete();
                        }

                        indexList[j].insert(session, this, row);
                    }
                }
            } finally {
                row.keepInMemory(false);
            }
        }
    }

    public void moveDataToSpace(
            DataFileCache targetCache,
            LongLookup pointerLookup) {
        populatePointerList(pointerLookup);
        moveDataToNewSpace(targetCache, pointerLookup);
    }

    private DoubleLongIndex getPointerList() {

        DoubleLongIndex pointerLookup = new DoubleLongIndex(
            (int) elementCount());

        populatePointerList(pointerLookup);

        return pointerLookup;
    }

    private void populatePointerList(LongLookup pointerLookup) {

        RowIterator it = indexList[0].firstRow(this);

        while (it.next()) {
            CachedObject row = it.getCurrentRow();

            pointerLookup.addUnsorted(row.getPos(), row.getStorageSize());
        }

        pointerLookup.sort();
    }

    private void moveDataToNewSpace(
            DataFileCache targetCache,
            LongLookup pointerLookup) {

        int spaceId = table.getSpaceID();
        TableSpaceManager targetSpace = targetCache.spaceManager.getTableSpace(
            spaceId);

        for (int i = 0; i < pointerLookup.size(); i++) {
            long newPos = targetSpace.getFilePosition(
                (int) pointerLookup.getLongValue(i));

            pointerLookup.setLongValue(i, newPos);
        }

        RowIterator it = indexList[0].firstRow(this);

        while (it.next()) {
            CachedObject row    = it.getCurrentRow();
            long         newPos = pointerLookup.lookup(row.getPos());

            // write
            targetCache.rowOut.reset();
            row.write(targetCache.rowOut, pointerLookup);
            targetCache.saveRowOutput(newPos);
        }
    }

    private void removeDefaultSpaces(LongLookup removeList) {

        DataSpaceManager manager = cache.spaceManager;
        int              scale   = cache.getDataFileScale();

        for (int i = 0; i < removeList.size(); i++) {
            long pos  = removeList.getLongKey(i);
            long size = removeList.getLongValue(i) / scale;

            removeList.setLongValue(i, size);
            cache.release(pos);
        }

        removeList.compactLookupAsIntervals();
        manager.freeTableSpace(
            DataSpaceManager.tableIdDefault,
            removeList,
            0,
            0);
    }

    long getStorageSizeEstimate() {

        if (elementCount.get() == 0) {
            return 0;
        }

        CachedObject accessor = getAccessor(indexList[0]);
        CachedObject row      = get(accessor.getPos(), false);

        return row.getStorageSize() * elementCount.get();
    }

    public void readLock() {
        readLock.lock();
    }

    public void readUnlock() {
        readLock.unlock();
    }

    public void writeLock() {
        writeLock.lock();
    }

    public void writeUnlock() {
        writeLock.unlock();
    }
}
