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


package org.hsqldb.scriptio;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import java.util.Arrays;
import java.util.zip.CRC32;

import org.hsqldb.Database;
import org.hsqldb.Scanner;
import org.hsqldb.Session;
import org.hsqldb.Tokens;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.lib.FileAccess;
import org.hsqldb.rowio.RowInputBinary;
import org.hsqldb.types.Type;

/**
 * Reads the .log file written by {@link ScriptWriterWal} and returns its
 * records as logged statements for ScriptRunner.<p>
 *
 * Each record is checked: its length, its LSN, which must be its position,
 * and its CRC. The first invalid record ends the log. After a crash it was
 * written only in part and never synced, so its transaction was not
 * acknowledged. The writes since the last sync may also be torn so that
 * complete records follow the invalid one; they were not synced either.
 * Valid records after an invalid one can also mean that the file was
 * damaged after it was synced. The reader cannot tell the two apart, so
 * this is reported as a severe event, and with hsqldb.full_log_replay=true
 * reading fails instead.<p>
 *
 * A log whose epoch is not the files timestamp of the .script file belongs
 * to another checkpoint and has no records to replay.
 *
 * @since 2.7.5
 */
public class ScriptReaderWal extends ScriptReaderBase {

    private final InputStream       in;
    private final long              expectedEpoch;
    private final boolean           fullReplay;
    private long                    position;
    private boolean                 ended;
    private final CRC32             crc        = new CRC32();
    private final byte[]            header     =
        new byte[ScriptWriterWal.recordHeaderSize];
    private final Scanner           scanner    = new Scanner();
    private byte[]                  pending;
    private String                  invalidity;

    /**
     * @param fullReplay true to fail when valid records follow an invalid
     *   one, false to end the log at the invalid record
     */
    public ScriptReaderWal(Database db, String fileName,
                           boolean fullReplay) throws IOException {

        super(db, fileName);

        this.fullReplay = fullReplay;

        FileAccess fa = db.logger.getFileAccess();

        in = new BufferedInputStream(fa.openInputStreamElement(fileName),
                                     1 << 16);
        expectedEpoch = db.logger.getFilesTimestamp();

        readFileHeader();
    }

    /**
     * Returns true if the file starts with the magic bytes of the format.
     */
    public static boolean isWal(Database db, String fileName) {

        FileAccess fa    = db.logger.getFileAccess();
        byte[]     magic = new byte[ScriptWriterWal.MAGIC.length];

        try (InputStream is = fa.openInputStreamElement(fileName)) {
            int count = readFully(is, magic, 0, magic.length);

            return count == magic.length
                   && Arrays.equals(magic, ScriptWriterWal.MAGIC);
        } catch (IOException e) {
            return false;
        }
    }

    private void readFileHeader() throws IOException {

        byte[] fileHeader = new byte[ScriptWriterWal.headerSize];
        int    count      = readFully(in, fileHeader, 0, fileHeader.length);

        position = count;

        if (count < fileHeader.length) {
            endAt(0, fileHeader, count, "incomplete header");

            return;
        }

        crc.reset();
        crc.update(fileHeader, 0, fileHeader.length - 4);

        boolean valid =
            Arrays.equals(Arrays.copyOf(fileHeader,
                                        ScriptWriterWal.MAGIC.length),
                          ScriptWriterWal.MAGIC)
            && (int) crc.getValue() == getInt(fileHeader,
                                              fileHeader.length - 4);

        if (!valid) {
            endAt(0, fileHeader, count, "invalid header");

            return;
        }

        int  version = getInt(fileHeader, 8);
        long epoch   = getLong(fileHeader, 12);

        if (version != ScriptWriterWal.VERSION) {
            throw Error.error(ErrorCode.ERROR_IN_LOG_FILE,
                              "log format version " + version);
        }

        if (epoch != expectedEpoch) {
            database.logger.logWarningEvent(
                "log of another checkpoint ignored: " + epoch + " "
                + expectedEpoch,
                null);

            ended = true;
        }
    }

    public boolean readLoggedStatement(Session session) {

        if (pending != null) {
            byte[] body = pending;

            pending = null;

            decodeBody(body, true);

            return true;
        }

        if (ended) {
            return false;
        }

        try {
            long recordPosition = position;
            int  count = readFully(in, header, 0, header.length);

            position += count;

            if (count == 0) {
                ended = true;

                return false;
            }

            if (count < header.length) {
                endAt(recordPosition, header, count, "incomplete record");

                return false;
            }

            int  length = getInt(header, 0);
            int  sum    = getInt(header, 4);
            long lsn    = getLong(header, 8);

            if (length < 9 || length > ScriptWriterWal.maxRecordSize
                    || lsn != recordPosition) {
                endAt(recordPosition, header, count, "invalid record header");

                return false;
            }

            byte[] body = new byte[length];

            count    = readFully(in, body, 0, length);
            position += count;

            crc.reset();
            crc.update(header, 8, 8);
            crc.update(body, 0, count);

            if (count < length || (int) crc.getValue() != sum) {
                byte[] read = Arrays.copyOf(header, header.length + count);

                System.arraycopy(body, 0, read, header.length, count);
                endAt(recordPosition, read, read.length,
                      count < length ? "incomplete record"
                                     : "CRC mismatch");

                return false;
            }

            lineCount++;

            decodeBody(body, false);

            return true;
        } catch (IOException e) {
            throw Error.error(e, ErrorCode.FILE_IO_ERROR, fileNamePath);
        }
    }

    private boolean isSetSchema(String sql) {

        scanner.reset(sql);
        scanner.scanNext();

        if (scanner.getTokenType() != Tokens.SET) {
            return false;
        }

        scanner.scanNext();

        return scanner.getTokenType() == Tokens.SCHEMA;
    }

    /**
     * Sets the statement from the record body. A statement is preceded by a
     * change to its schema, as DROP SCHEMA can have changed the schema of the
     * session since its last statement.
     */
    private void decodeBody(byte[] body, boolean isSchemaSet) {

        RowInputBinary rowIn     = new RowInputBinary(body);
        byte           type      = rowIn.readByte();
        long           sessionId = rowIn.readLong();

        sessionNumber = (int) sessionId;
        rowData       = null;
        currentTable  = null;
        statement     = null;

        switch (type) {

            case ScriptWriterWal.STATEMENT : {
                String schema = rowIn.readString();

                rowIn.readString();    // user, not used yet

                String sql = rowIn.readString();

                // the schema of the record is the one that was set; when the
                // statement was written after DROP SCHEMA of another session,
                // it would end the replay
                boolean isSetSchema = isSetSchema(sql);

                if (isSetSchema || !isSchemaSet) {
                    pending       = isSetSchema
                                    ? null
                                    : body;
                    statementType = StatementLineTypes.SET_SCHEMA_STATEMENT;
                    currentSchema = schema;

                    return;
                }

                statementType = StatementLineTypes.ANY_STATEMENT;
                statement     = sql;

                return;
            }
            case ScriptWriterWal.INSERT :
            case ScriptWriterWal.DELETE : {
                String schema = rowIn.readString();
                String name   = rowIn.readString();

                currentTable = database.schemaManager.getUserTable(name,
                        schema);
                currentStore =
                    database.persistentStoreCollection.getStore(currentTable);

                Type[] types;

                if (type == ScriptWriterWal.INSERT) {
                    statementType = StatementLineTypes.INSERT_STATEMENT;
                    types         = currentTable.getColumnTypes();
                } else {
                    statementType = StatementLineTypes.DELETE_STATEMENT;
                    types         = currentTable.hasPrimaryKey()
                                    ? currentTable.getPrimaryKeyTypes()
                                    : currentTable.getColumnTypes();
                }

                rowData = rowIn.readData(types);

                return;
            }
            case ScriptWriterWal.COMMIT :
                statementType = StatementLineTypes.COMMIT_STATEMENT;

                return;

            case ScriptWriterWal.STATEMENT_ROW :
                if (statementRowTypes != null) {
                    statementType = StatementLineTypes.INSERT_STATEMENT;
                    rowData       = rowIn.readData(statementRowTypes);

                    return;
                }

            // fall through
            default :
                throw Error.error(ErrorCode.ERROR_IN_LOG_FILE,
                                  "record type " + type + " at record "
                                  + lineCount);
        }
    }

    /**
     * Handles an invalid record at the given position. The log ends there
     * unless a valid record follows, which means the file is damaged.
     *
     * @param read the bytes of the invalid record read so far
     */
    private void endAt(long recordPosition, byte[] read, int count,
                       String reason) throws IOException {

        ByteArrayOutputStream rest = new ByteArrayOutputStream();

        rest.write(read, 0, count);

        byte[] buffer = new byte[1 << 16];

        for (int n; (n = in.read(buffer)) > 0; ) {
            rest.write(buffer, 0, n);
        }

        byte[] tail = rest.toByteArray();

        ended      = true;
        invalidity = reason + " at " + recordPosition;

        for (int offset = 1;
                offset + ScriptWriterWal.recordHeaderSize <= tail.length;
                offset++) {
            if (isValidRecord(tail, offset, recordPosition + offset)) {
                String message = "log ends at " + invalidity
                                 + ", a valid record follows at "
                                 + (recordPosition + offset)
                                 + ": torn writes after the last sync, or"
                                 + " a damaged file";

                if (fullReplay) {
                    throw Error.error(ErrorCode.ERROR_IN_LOG_FILE,
                                      "log damaged: " + message);
                }

                database.logger.logSevereEvent(message, null);

                return;
            }
        }

        if (tail.length > 0) {
            database.logger.logInfoEvent("log ends with " + invalidity
                                         + ", ignored bytes: "
                                         + tail.length);
        }
    }

    private boolean isValidRecord(byte[] b, int offset, long lsn) {

        int  length = getInt(b, offset);
        long stored = getLong(b, offset + 8);

        if (stored != lsn || length < 9
                || length > b.length - offset
                            - ScriptWriterWal.recordHeaderSize) {
            return false;
        }

        crc.reset();
        crc.update(b, offset + 8, 8 + length);

        return (int) crc.getValue() == getInt(b, offset + 4);
    }

    /**
     * Returns the reason the log ended before the end of the file, or null.
     */
    public String getInvalidity() {
        return invalidity;
    }

    private static int readFully(InputStream is, byte[] b, int offset,
                                 int length) throws IOException {

        int count = 0;

        while (count < length) {
            int n = is.read(b, offset + count, length - count);

            if (n < 0) {
                break;
            }

            count += n;
        }

        return count;
    }

    private static int getInt(byte[] b, int offset) {
        return ((b[offset] & 0xff) << 24) | ((b[offset + 1] & 0xff) << 16)
               | ((b[offset + 2] & 0xff) << 8) | (b[offset + 3] & 0xff);
    }

    private static long getLong(byte[] b, int offset) {
        return ((long) getInt(b, offset) << 32)
               | (getInt(b, offset + 4) & 0xffffffffL);
    }

    public void readAll(Session session) {
        throw Error.runtimeError(ErrorCode.U_S0500, "ScriptReaderWal");
    }

    protected void readDDL(Session session) {
        throw Error.runtimeError(ErrorCode.U_S0500, "ScriptReaderWal");
    }

    protected void readExistingData(Session session) {
        throw Error.runtimeError(ErrorCode.U_S0500, "ScriptReaderWal");
    }

    public void close() {

        try {
            in.close();
        } catch (IOException e) {}
    }
}
