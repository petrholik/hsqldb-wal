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

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;
import org.hsqldb.lib.ArrayUtil;
import org.hsqldb.lib.CharArrayWriter;
import org.hsqldb.lib.HashMap;
import org.hsqldb.lib.HsqlByteArrayInputStream;
import org.hsqldb.lib.HsqlByteArrayOutputStream;
import org.hsqldb.lib.Iterator;
import org.hsqldb.lib.LongKeyHashMap;
import org.hsqldb.lib.LongKeyLongValueHashMap;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.lib.OrderedLongHashSet;
import org.hsqldb.navigator.RowSetNavigator;
import org.hsqldb.navigator.RowSetNavigatorClient;
import org.hsqldb.persist.LoggedRows;
import org.hsqldb.persist.PersistentStore;
import org.hsqldb.persist.PersistentStoreCollectionSession;
import org.hsqldb.result.Result;
import org.hsqldb.result.ResultLob;
import org.hsqldb.result.ResultProperties;
import org.hsqldb.types.BlobData;
import org.hsqldb.types.BlobDataID;
import org.hsqldb.types.ClobData;
import org.hsqldb.types.ClobDataID;
import org.hsqldb.types.LobData;

/**
 * Session semi-persistent data structures.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.3
 * @since 1.9.0
 */
public class SessionData {

    private final Database                  database;
    private final Session                   session;
    public PersistentStoreCollectionSession persistentStoreCollection;

    // large results
    LongKeyHashMap<Result> resultMap;

    // VALUE
    Object currentValue;

    // SEQUENCE
    HashMap<NumberSequence, Number> sequenceCurrentMap;

    // the sequences used after the last commit
    OrderedHashSet<NumberSequence> updatedSequences;

    // lobs in results
    LongKeyLongValueHashMap resultLobs = new LongKeyLongValueHashMap();

    // new lob tracking
    static final long noLobFloor  = -1;
    long              newLobFloor = noLobFloor;

    // the new LOBs that no row uses, but the driver or the request of a client
    // still needs them: a CHECKPOINT does not delete them
    private final Set<Long> heldLobs    = ConcurrentHashMap.newKeySet();
    private final List<Long> requestLobs = new ArrayList<>();

    // the data that a schema statement has added to a table and its replay
    // would not make again: set by the statement to be logged, and for the
    // replay, or null
    public LoggedRows loggedRows;

    // the specific name of a new routine for the replay, or null
    String loggedRoutineName;

    // ids of the LOBs an ALTER TABLE ADD uses as defaults, 0 for a null
    // default, or null: only in the logs of 2.7.5-wal.9 and wal.10
    private static final String defaultLobsStart = " /*LOB_IDS";
    private static final String defaultLobsEnd   = "*/";
    public long[]               defaultLobIds;

    public SessionData(Database database, Session session) {

        this.database = database;
        this.session  = session;
        persistentStoreCollection = new PersistentStoreCollectionSession(
            session);
    }

    public PersistentStore getSubqueryRowStore(TableBase table) {

        PersistentStore store = persistentStoreCollection.getStore(table);

        store.removeAll();

        return store;
    }

    public PersistentStore getNewResultRowStore(
            TableBase table,
            boolean isCached) {

        try {
            PersistentStore store = persistentStoreCollection.getStore(table);

            if (!isCached) {
                store.setMemory(true);
            }

            return store;
        } catch (HsqlException e) {}

        throw Error.runtimeError(ErrorCode.U_S0500, "SessionData");
    }

    // result
    void setResultSetProperties(Result command, Result result) {

        int required = command.rsProperties;
        int returned = result.getStatement().getResultProperties();

        if (required != returned) {
            if (ResultProperties.isUpdatable(required)) {
                if (ResultProperties.isReadOnly(returned)) {
                    session.addWarning(Error.error(ErrorCode.W_36502));
                }
            }

            if (ResultProperties.isSensitive(required)) {
                session.addWarning(Error.error(ErrorCode.W_36501));
            }

            returned = ResultProperties.addScrollable(
                returned,
                ResultProperties.isScrollable(required));
            returned = ResultProperties.addHoldable(
                returned,
                ResultProperties.isHoldable(required));
            result.rsProperties = returned;
        }
    }

    Result getDataResultHead(Result command, Result result, boolean isNetwork) {

        int fetchSize = command.getFetchSize();

        result.setResultId(session.actionSCN);

        int required = command.rsProperties;
        int returned = result.rsProperties;

        if (required != returned) {
            if (ResultProperties.isReadOnly(required)) {
                returned = ResultProperties.addHoldable(
                    returned,
                    ResultProperties.isHoldable(required));
            } else {
                if (ResultProperties.isReadOnly(returned)) {
                    returned = ResultProperties.addHoldable(
                        returned,
                        ResultProperties.isHoldable(required));

                    // add warning for concurrency conflict
                } else {
                    if (session.isAutoCommit()) {
                        returned = ResultProperties.addHoldable(
                            returned,
                            ResultProperties.isHoldable(required));
                    } else {
                        returned = ResultProperties.addHoldable(
                            returned,
                            false);
                    }
                }
            }

            returned = ResultProperties.addScrollable(
                returned,
                ResultProperties.isScrollable(required));
            result.rsProperties = returned;
        }

        boolean hold = false;
        boolean copy = false;

        if (ResultProperties.isUpdatable(result.rsProperties)) {
            hold = true;
        }

        if (isNetwork) {
            if (fetchSize != 0 && result.getNavigator().getSize() > fetchSize) {
                copy = true;
                hold = true;
            }
        } else {
            if (!result.getNavigator().isMemory()) {
                hold = true;
            }
        }

        if (hold) {
            if (resultMap == null) {
                resultMap = new LongKeyHashMap<>();
            }

            resultMap.put(result.getResultId(), result);

            result.rsProperties = ResultProperties.addIsHeld(
                result.rsProperties,
                true);
        }

        if (copy) {
            result = Result.newDataHeadResult(session, result, 0, fetchSize);
        }

        return result;
    }

    Result getDataResultSlice(long id, int offset, int count) {

        Result result = resultMap == null
                        ? null
                        : resultMap.get(id);

        // closed at the end of the transaction or by a reset of the session
        if (result == null) {
            return Result.newErrorResult(Error.error(ErrorCode.X_24501));
        }

        RowSetNavigator source = result.getNavigator();

        if (offset + count > source.getSize()) {
            count = source.getSize() - offset;
        }

        return Result.newDataRowsResult(result, offset, count);
    }

    Result getDataResult(long id) {
        Result result = resultMap.get(id);

        return result;
    }

    RowSetNavigatorClient getRowSetSlice(long id, int offset, int count) {

        Result          result = resultMap.get(id);
        RowSetNavigator source = result.getNavigator();

        if (offset + count > source.getSize()) {
            count = source.getSize() - offset;
        }

        return new RowSetNavigatorClient(source, offset, count);
    }

    public void closeNavigator(long id) {

        Result result = resultMap.remove(id);

        if (result != null) {
            result.getNavigator().release();
        }
    }

    public void closeAllNavigators() {

        if (resultMap == null) {
            return;
        }

        Iterator<Result> it = resultMap.values().iterator();

        while (it.hasNext()) {
            Result result = it.next();

            result.getNavigator().release();
        }

        resultMap.clear();
    }

    public void closeAllTransactionNavigators() {

        if (resultMap == null) {
            return;
        }

        Iterator<Result> it = resultMap.values().iterator();

        while (it.hasNext()) {
            Result result = it.next();

            if (!ResultProperties.isHoldable(result.rsProperties)) {
                result.getNavigator().release();
                it.remove();
            }
        }
    }

    /**
     * Sets the LOB ids for the replay of a logged statement.
     */
    public void readDefaultLobIds(String sql) {

        defaultLobIds = null;

        // the text log of an encrypted database has a line end here
        sql = sql.trim();

        int start = sql.lastIndexOf(defaultLobsStart);

        if (start == -1 || !sql.endsWith(defaultLobsEnd)) {
            return;
        }

        String[] list = sql.substring(
            start + defaultLobsStart.length(),
            sql.length() - defaultLobsEnd.length()).trim().split(" ");
        long[] ids = new long[list.length];

        try {
            for (int i = 0; i < ids.length; i++) {
                ids[i] = Long.parseLong(list[i]);
            }
        } catch (NumberFormatException e) {

            // a comment of the user
            return;
        }

        defaultLobIds = ids;
    }

    // lobs in transaction
    public void adjustLobUsageCount(LobData value, int adjust) {

        if (session.isProcessingLog() || session.isProcessingScript()) {
            return;
        }

        if (value == null) {
            return;
        }

        database.lobManager.adjustUsageCount(session, value.getId(), adjust);
    }

    public void adjustLobUsageCount(
            TableBase table,
            Object[] data,
            int adjust) {

        if (!table.hasLobColumn) {
            return;
        }

        if (table.isTemp) {
            return;
        }

        if (session.isProcessingLog() || session.isProcessingScript()) {
            return;
        }

        for (int j = 0; j < table.columnCount; j++) {
            if (table.colTypes[j].isLobType()) {
                Object value = data[j];

                if (value == null) {
                    continue;
                }

                database.lobManager.adjustUsageCount(
                    session,
                    ((LobData) value).getId(),
                    adjust);
            }
        }
    }

    /**
     * allocate storage for a new LOB
     */
    public Result allocateLobForResult(ResultLob result) {

        Result      actionResult = Result.updateZeroResult;
        InputStream inputStream  = result.getInputStream();
        long        lobId        = result.getLobID();
        long        dataLength   = result.getBlockLength();

        try {
            switch (result.getSubType()) {

                case ResultLob.LobResultTypes.REQUEST_CREATE_BYTES : {
                    if (lobId < 0) {

                        // server session
                        BlobData blob = session.createBlob(dataLength);

                        resultLobs.put(lobId, blob.getId());

                        lobId = blob.getId();

                        requestLobs.add(lobId);
                    }

                    heldLobs.add(lobId);

                    actionResult = storeBlob(lobId, inputStream, dataLength);
                    break;
                }

                case ResultLob.LobResultTypes.REQUEST_CREATE_CHARS : {
                    if (lobId < 0) {

                        // server session
                        ClobData clob = session.createClob(dataLength);

                        resultLobs.put(lobId, clob.getId());

                        lobId = clob.getId();

                        requestLobs.add(lobId);
                    }

                    heldLobs.add(lobId);

                    actionResult = storeClob(
                        lobId,
                        result.getReader(),
                        inputStream,
                        dataLength);
                    break;
                }

                case ResultLob.LobResultTypes.REQUEST_SET_BYTES : {

                    // server session + unknown lob length
                    if (lobId < 0) {
                        lobId = resultLobs.get(lobId);
                    }

                    byte[] byteArray = result.getByteArray();

                    actionResult = database.lobManager.setBytes(
                        lobId,
                        result.getOffset(),
                        byteArray,
                        (int) dataLength);
                    break;
                }

                case ResultLob.LobResultTypes.REQUEST_SET_CHARS : {

                    // server session + unknown lob length
                    if (lobId < 0) {
                        lobId = resultLobs.get(lobId);
                    }

                    char[] charArray = result.getCharArray();

                    actionResult = database.lobManager.setChars(
                        lobId,
                        result.getOffset(),
                        charArray,
                        (int) dataLength);
                    break;
                }
            }
        } catch (HsqlException e) {
            actionResult = Result.newErrorResult(e);
        } catch (Throwable e) {
            resultLobs.clear();
            heldLobs.remove(lobId);

            throw Error.error(ErrorCode.GENERAL_ERROR, e);
        }

        if (actionResult.isError()) {
            resultLobs.clear();
            heldLobs.remove(lobId);
        }

        return actionResult;
    }

    /**
     * Called for each new LOB. The LOBs with this and higher ids are not
     * deleted by the next CHECKPOINT.
     */
    public synchronized void setNewLobFloor(long lobID) {

        if (newLobFloor == noLobFloor || lobID < newLobFloor) {
            newLobFloor = lobID;
        }
    }

    /**
     * Ends the use of a LOB that was stored for the driver.
     */
    void releaseLob(long lobID) {

        // the rows of an open transaction are counted when it is committed
        if (session.isInMidTransaction()) {
            setNewLobFloor(lobID);
        }

        heldLobs.remove(lobID);
    }

    /**
     * Ends the use of the LOBs that were sent with the request of a client.
     */
    void releaseRequestLobs() {

        for (int i = 0; i < requestLobs.size(); i++) {
            releaseLob(requestLobs.get(i));
        }

        requestLobs.clear();
    }

    void releaseAllLobs() {
        requestLobs.clear();
        heldLobs.clear();
    }

    /**
     * Called by the session that performs a CHECKPOINT.
     */
    void collectHeldLobs(OrderedLongHashSet set) {

        for (Long id : heldLobs) {
            set.add(id);
        }

        for (Object value : session.sessionContext.getSessionVariableValues()) {
            if (value instanceof LobData) {
                set.add(((LobData) value).getId());
            }
        }
    }

    /**
     * Stores the contents of a new BLOB. Each part is read before the LOBs are
     * locked: a program or a network that supplies the contents slowly must
     * not block the other sessions.
     *
     * @param length the declared length, or less than 0 when it is not known
     */
    private Result storeBlob(
            long lobID,
            InputStream stream,
            long length)
            throws IOException {

        int  partLimit = session.getStreamBlockSize();
        long remaining = length < 0
                         ? Long.MAX_VALUE
                         : length;
        long offset    = 0;
        HsqlByteArrayOutputStream byteArrayOS = new HsqlByteArrayOutputStream(
            (int) Math.min(partLimit, remaining));

        while (remaining > 0) {
            int limit = (int) Math.min(partLimit, remaining);

            byteArrayOS.reset();

            int size = byteArrayOS.write(stream, limit);

            if (size == length) {

                // the whole contents are stored in a faster way
                return database.lobManager.setBytesForNewBlob(
                    lobID,
                    new HsqlByteArrayInputStream(
                        byteArrayOS.getBuffer(),
                        0,
                        size),
                    length);
            }

            if (size > 0) {
                Result actionResult = database.lobManager.setBytes(
                    lobID,
                    offset,
                    byteArrayOS.getBuffer(),
                    size);

                if (actionResult.isError()) {
                    return actionResult;
                }
            }

            offset    += size;
            remaining -= size;

            if (size < limit) {
                break;
            }
        }

        return endNewLob(lobID, offset, length);
    }

    /**
     * Stores the contents of a new CLOB in the same way.
     *
     * @param reader the characters, or null
     * @param stream used when the reader is null, two bytes for each character
     * @param length the declared length, or less than 0 when it is not known
     */
    private Result storeClob(
            long lobID,
            Reader reader,
            InputStream stream,
            long length)
            throws IOException {

        int                       partLimit   = session.getStreamBlockSize();
        long                      remaining   = length < 0
                ? Long.MAX_VALUE
                : length;
        long                      offset      = 0;
        CharArrayWriter           charWriter  = null;
        HsqlByteArrayOutputStream byteArrayOS = null;
        int bufferSize = (int) Math.min(partLimit, remaining);

        if (reader == null) {
            byteArrayOS = new HsqlByteArrayOutputStream(bufferSize * 2);
        } else {
            charWriter = new CharArrayWriter(bufferSize);
        }

        while (remaining > 0) {
            int    limit = (int) Math.min(partLimit, remaining);
            int    size;
            byte[] bytes = null;
            char[] chars = null;

            if (reader == null) {
                byteArrayOS.reset();

                size  = byteArrayOS.write(stream, limit * 2) / 2;
                bytes = byteArrayOS.getBuffer();
            } else {
                charWriter.reset();

                size  = charWriter.write(reader, limit);
                chars = charWriter.getBuffer();
            }

            if (size == length) {
                if (bytes == null) {
                    bytes = ArrayUtil.charArrayToBytes(chars, size);
                }

                // the whole contents are stored in a faster way
                return database.lobManager.setCharsForNewClob(
                    lobID,
                    new HsqlByteArrayInputStream(bytes, 0, size * 2),
                    length);
            }

            if (size > 0) {
                if (chars == null) {
                    chars = ArrayUtil.byteArrayToChars(bytes, size * 2);
                }

                Result actionResult = database.lobManager.setChars(
                    lobID,
                    offset,
                    chars,
                    size);

                if (actionResult.isError()) {
                    return actionResult;
                }
            }

            offset    += size;
            remaining -= size;

            if (size < limit) {
                break;
            }
        }

        return endNewLob(lobID, offset, length);
    }

    /**
     * The contents can be shorter than their declared length.
     */
    private Result endNewLob(long lobID, long length, long declaredLength) {

        if (length < declaredLength) {
            return database.lobManager.setNewLobLength(lobID, length);
        }

        return ResultLob.newLobSetResponse(lobID, length);
    }

    public void registerLobForResult(Result result) {

        RowSetNavigator navigator = result.getNavigator();

        if (navigator == null) {
            registerLobsForRow((Object[]) result.valueData);
        } else {
            while (navigator.next()) {
                Object[] data = navigator.getCurrent();

                registerLobsForRow(data);
            }

            navigator.reset();
        }

        resultLobs.clear();
    }

    private void registerLobsForRow(Object[] data) {

        for (int i = 0; i < data.length; i++) {
            if (data[i] instanceof BlobDataID) {
                BlobData blob = (BlobDataID) data[i];
                long     id   = blob.getId();

                if (id < 0) {
                    id = resultLobs.get(id);
                }

                data[i] = database.lobManager.getBlob(id);

                // handle invalid id;
            } else if (data[i] instanceof ClobDataID) {
                ClobData clob = (ClobDataID) data[i];
                long     id   = clob.getId();

                if (id < 0) {
                    id = resultLobs.get(id);
                }

                data[i] = database.lobManager.getClob(id);

                // handle invalid id;
            }
        }
    }

    ClobData createClobFromFile(String filename, String encoding) {

        File        file = getFile(filename);
        InputStream is   = null;

        try {
            is = new FileInputStream(file);

            Reader reader = new InputStreamReader(is, encoding);

            // the number of characters is not known before the file is read
            ClobData clob   = session.createClob(0);
            Result   result = storeClob(clob.getId(), reader, null, -1);

            if (result.isError()) {
                throw result.getException();
            }

            return clob;
        } catch (IOException e) {
            throw Error.error(e, ErrorCode.FILE_IO_ERROR, e.toString());
        } finally {
            try {
                if (is != null) {
                    is.close();
                }
            } catch (Exception e) {}
        }
    }

    BlobData createBlobFromFile(String filename) {

        File        file       = getFile(filename);
        long        fileLength = file.length();
        InputStream is         = null;

        try {
            BlobData blob = session.createBlob(fileLength);

            is = new FileInputStream(file);

            Result result = storeBlob(blob.getId(), is, fileLength);

            if (result.isError()) {
                throw result.getException();
            }

            return blob;
        } catch (IOException e) {
            throw Error.error(ErrorCode.FILE_IO_ERROR, e);
        } finally {
            try {
                if (is != null) {
                    is.close();
                }
            } catch (Exception e) {}
        }
    }

    private File getFile(String name) {

        session.checkAdmin();

        String fileName = database.logger.getSecurePath(name, false, false);

        if (fileName == null) {
            throw Error.error(ErrorCode.ACCESS_IS_DENIED, name);
        }

        File    file   = new File(fileName);
        boolean exists = file.exists();

        if (!exists) {
            throw Error.error(ErrorCode.FILE_IO_ERROR);
        }

        return file;
    }

    // sequences
    /**
     * Called before a row or a statement that is not a query is evaluated.
     * All its expressions NEXT VALUE FOR a sequence return the same value.
     */
    public void startRowProcessing() {
        if (session.sessionContext.sequenceMap != null) {
            session.sessionContext.sequenceMap.clear();
        }
    }

    public Number getSequenceValue(NumberSequence sequence) {

        HashMap<HsqlName, Number> sequenceMap =
            session.sessionContext.sequenceMap;

        if (sequenceMap == null) {
            sequenceMap                        = new HashMap<>();
            session.sessionContext.sequenceMap = sequenceMap;
        }

        if (sequenceCurrentMap == null) {
            sequenceCurrentMap = new HashMap<>();
            updatedSequences   = new OrderedHashSet<>();
        }

        HsqlName key   = sequence.getName();
        Number   value = sequenceMap.get(key);

        if (value == null) {
            value = sequence.getValueObject();

            sequenceMap.put(key, value);
            sequenceCurrentMap.put(sequence, value);
            updatedSequences.add(sequence);
        }

        return value;
    }

    /**
     * The values are not visible after a reset of the session, but the use of
     * the sequences is still written to the log.
     */
    void clearCurrentValues() {

        currentValue = null;

        if (sequenceCurrentMap != null) {
            sequenceCurrentMap.clear();
        }
    }

    public Number getSequenceCurrent(NumberSequence sequence) {
        return sequenceCurrentMap == null
               ? null
               : sequenceCurrentMap.get(sequence);
    }
}
