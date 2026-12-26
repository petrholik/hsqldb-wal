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

import java.io.File;
import java.io.IOException;

import java.util.zip.CRC32;

import org.hsqldb.Database;
import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.NumberSequence;
import org.hsqldb.Row;
import org.hsqldb.Session;
import org.hsqldb.Table;
import org.hsqldb.lib.HsqlByteArrayOutputStream;
import org.hsqldb.rowio.RowOutputBinary;
import org.hsqldb.types.Type;

/**
 * Writes the .log file of a database in the binary write-ahead log format.<p>
 *
 * The file starts with a header: the magic bytes, the format version, the
 * epoch, which is the files timestamp of the checkpoint the log follows,
 * and a CRC-32 of the header. The header is written with the first record,
 * so a log without records is empty.<p>
 *
 * Each record has the length of its body, a CRC-32 of the LSN and the body,
 * and the LSN, which is the position of the record in the file. The body
 * has the record type and the session id, then:
 * <ul>
 * <li>STATEMENT: schema, user and SQL of a statement other than a row
 *   change, for example DDL, a sequence update or DISCONNECT
 * <li>INSERT: schema and name of the table, and the row
 * <li>DELETE: schema and name of the table, and the primary key columns of
 *   the row, or all columns when the table has no primary key
 * <li>COMMIT
 * <li>STATEMENT_ROW: a row that belongs to the STATEMENT before it, whose last
 *   row is followed by a COMMIT, see {@link org.hsqldb.persist.LoggedRows}
 * </ul>
 * The rows of a transaction are written at commit, followed by its COMMIT
 * record. The row data uses the binary encoding of the .data file.<p>
 *
 * Records are read by {@link ScriptReaderWal}.
 *
 * @since 2.7.5
 */
public class ScriptWriterWal extends ScriptWriterBase {

    static final byte[] MAGIC = new byte[] {
        'H', 'S', 'Q', 'L', 'W', 'A', 'L', 0
    };
    static final int    VERSION          = 1;
    static final int    headerSize       = 8 + 4 + 8 + 8 + 4;
    static final int    recordHeaderSize = 4 + 4 + 8;
    static final int    maxRecordSize    = 256 * 1024 * 1024;

    //
    static final byte STATEMENT = 1;
    static final byte INSERT    = 2;
    static final byte DELETE    = 3;
    static final byte COMMIT    = 4;

    // not known to versions before 2.7.5-wal.11
    static final byte STATEMENT_ROW = 5;

    //
    private final long                epoch;
    private long                      position;
    private RowOutputBinary           body;
    private HsqlByteArrayOutputStream record;
    private final CRC32               crc = new CRC32();

    /**
     * Opens the log file for appending.
     *
     * @param epoch the files timestamp of the checkpoint the log follows
     */
    public ScriptWriterWal(Database db, String file, long epoch) {

        super(db, file, false, false, false);

        this.epoch    = epoch;
        this.position = new File(file).length();
    }

    protected void initBuffers() {
        body   = new RowOutputBinary(256, 1);
        record = new HsqlByteArrayOutputStream(256);
    }

    protected void writeDataTerm() {}

    protected void writeSessionIdAndSchema(Session session) {}

    public void writeRow(Session session, Row row, Table table) {
        writeInsertStatement(session, row, table);
    }

    public void writeLogStatement(Session session, String s) {

        HsqlName schema = session == null
                          ? null
                          : session.getCurrentSchemaHsqlName();
        String user = session == null || session.getUser() == null
                      ? ""
                      : session.getUser().getName().getNameString();

        startRecord(STATEMENT, session);
        body.writeString(schema == null
                         ? ""
                         : schema.name);
        body.writeString(user);
        body.writeString(s);
        writeRecord();

        needsSync = true;
    }

    public void writeOtherStatement(Session session, String s) {

        writeLogStatement(session, s);

        if (writeDelay == 0) {
            sync();
        }
    }

    public void writeInsertStatement(Session session, Row row, Table table) {

        startRecord(INSERT, session);
        writeTableName(table);
        body.writeData(row, table.getColumnTypes());
        writeRecord();
    }

    public void writeDeleteStatement(
            Session session,
            Table table,
            Object[] data) {

        startRecord(DELETE, session);
        writeTableName(table);
        body.writeData(
            table.getColumnCount(),
            table.getColumnTypes(),
            data,
            null,
            table.getPrimaryKey());
        writeRecord();
    }

    public void writeSequenceStatement(Session session, NumberSequence seq) {

        String sql = "ALTER SEQUENCE " + seq.getSchemaName().statementName
                     + '.' + seq.getName().statementName + " RESTART WITH "
                     + seq.getNextValueSQL();

        startRecord(STATEMENT, session);
        body.writeString(seq.getSchemaName().name);
        body.writeString("");
        body.writeString(sql);
        writeRecord();

        needsSync = true;
    }

    public void writeCommitStatement(Session session) {

        startRecord(COMMIT, session);
        writeRecord();

        needsSync = true;

        if (writeDelay == 0) {
            sync();
        }
    }

    public void writeStatementRow(
            Session session,
            HsqlName table,
            Type[] types,
            Object[] data) {

        startRecord(STATEMENT_ROW, session);
        body.writeData(types.length, types, data, null, null);
        writeRecord();
    }

    private void startRecord(byte type, Session session) {

        body.reset();
        body.writeByte(type);
        body.writeLong(session == null
                       ? 0
                       : session.getId());
    }

    private void writeTableName(Table table) {
        body.writeString(table.getName().schema.name);
        body.writeString(table.getName().name);
    }

    /**
     * Writes the record in the body buffer, preceded by the header of the
     * file if the file is empty.
     */
    private void writeRecord() {

        if (fileStreamOut == null) {
            return;
        }

        checkFailure();

        synchronized (fileStreamOut) {
            record.reset();

            if (position == 0) {
                writeFileHeader();
            }

            long lsn    = position + record.size();
            int  length = body.size();

            crc.reset();
            crc.update(toBytes(lsn), 0, 8);
            crc.update(body.getBuffer(), 0, length);
            record.writeInt(length);
            record.writeInt((int) crc.getValue());
            record.writeLong(lsn);
            record.write(body.getBuffer(), 0, length);

            try {
                fileStreamOut.write(record.getBuffer(), 0, record.size());
            } catch (IOException e) {
                throw setFailure(e);
            }

            position  += record.size();
            byteCount += record.size();

            lineCount++;
        }
    }

    private void writeFileHeader() {

        int start = record.size();

        record.write(MAGIC, 0, MAGIC.length);
        record.writeInt(VERSION);
        record.writeLong(epoch);
        record.writeLong(0);
        crc.reset();
        crc.update(record.getBuffer(), start, headerSize - 4);
        record.writeInt((int) crc.getValue());
    }

    static byte[] toBytes(long v) {

        byte[] b = new byte[8];

        for (int i = 0; i < 8; i++) {
            b[i] = (byte) (v >>> (56 - i * 8));
        }

        return b;
    }
}
