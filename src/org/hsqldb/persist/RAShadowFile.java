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


package org.hsqldb.persist;

import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;

import java.util.zip.CRC32;

import org.hsqldb.Database;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.lib.EventLogInterface;
import org.hsqldb.lib.HsqlByteArrayOutputStream;
import org.hsqldb.lib.InputStreamInterface;
import org.hsqldb.lib.java.JavaSystem;
import org.hsqldb.map.BitMap;

/**
 * Wrapper for random access file for incremental backup of the .data file.<p>
 *
 * Before a page of the .data file is changed for the first time after a
 * checkpoint, the page is copied to the .backup file and the copy is synced.
 * After a crash the copies restore the .data file to its state at the
 * checkpoint.<p>
 *
 * File format: a header (magic, version, page size, epoch, CRC-32 of the
 * header) followed by records (page size, position, page bytes, CRC-32 of
 * the record). The epoch identifies the checkpoint the copies belong to.
 * A record at the end of the file that is incomplete or has a wrong CRC was
 * not synced, so its page was not changed and the record is ignored. Files
 * written by older versions have records without the header and the CRC.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version  2.7.0
 * @since 1.9.0
 */
public class RAShadowFile {

    private static final int    headerSize     = 12;
    private static final int    checksumSize   = 4;
    static final int            FILE_MAGIC     = 0xB5C4D3E2;
    static final int            FILE_VERSION   = 1;
    static final int            fileHeaderSize = 4 + 4 + 4 + 8 + 4;
    final Database              database;
    final EventLogInterface     logger;
    final String                pathName;
    final RandomAccessInterface source;
    RandomAccessInterface       dest;
    final int                   pageSize;
    final long                  maxSize;
    final long                  epoch;
    final BitMap                bitMap;
    boolean                     zeroPageSet;
    long                        savedLength;
    long                        synchLength;
    byte[]                      buffer;
    HsqlByteArrayOutputStream   byteArrayOutputStream;
    final CRC32                 crc = new CRC32();

    /**
     * @param epoch the files timestamp of the checkpoint that the .data file
     *   is restored to
     */
    RAShadowFile(
            Database database,
            RandomAccessInterface source,
            String pathName,
            long maxSize,
            int pageSize,
            long epoch) {

        this.database = database;
        this.logger   = database.logger;
        this.pathName = pathName;
        this.source   = source;
        this.pageSize = pageSize;
        this.maxSize  = maxSize;
        this.epoch    = epoch;

        int bitSize = (int) (maxSize / pageSize);

        if (maxSize % pageSize != 0) {
            bitSize++;
        }

        bitMap                = new BitMap(bitSize, false);
        buffer                = new byte[headerSize + pageSize + checksumSize];
        byteArrayOutputStream = new HsqlByteArrayOutputStream(buffer);
    }

    int copy(long fileOffset, int size) throws IOException {

        // always copy the first page
        int pageCount = 0;

        if (!zeroPageSet) {
            pageCount += copy(0);

            bitMap.set(0);

            zeroPageSet = true;
        }

        if (fileOffset >= maxSize) {
            return pageCount;
        }

        long endOffset = fileOffset + size;

        if (endOffset > maxSize) {
            endOffset = maxSize;
        }

        int startPageOffset = (int) (fileOffset / pageSize);
        int endPageOffset   = (int) (endOffset / pageSize);

        if (endOffset % pageSize == 0) {
            endPageOffset--;
        }

        for (; startPageOffset <= endPageOffset; startPageOffset++) {
            pageCount += copy(startPageOffset);
        }

        return pageCount;
    }

    private int copy(int pageOffset) throws IOException {

        if (bitMap.set(pageOffset) == 1) {
            return 0;
        }

        long position  = (long) pageOffset * pageSize;
        int  readSize  = pageSize;
        int  writeSize = buffer.length;

        if (maxSize - position < pageSize) {
            readSize = (int) (maxSize - position);
        }

        if (dest == null) {
            open();
        }

        long writePos = dest.length();

        try {
            byteArrayOutputStream.reset();

            if (readSize < pageSize) {
                byteArrayOutputStream.fill(0, buffer.length);
                byteArrayOutputStream.reset();
            }

            byteArrayOutputStream.writeInt(pageSize);
            byteArrayOutputStream.writeLong(position);
            source.seek(position);
            source.read(buffer, headerSize, readSize);
            crc.reset();
            crc.update(buffer, 0, headerSize + pageSize);
            byteArrayOutputStream.setPosition(headerSize + pageSize);
            byteArrayOutputStream.writeInt((int) crc.getValue());
            dest.seek(writePos);
            dest.write(buffer, 0, writeSize);

            savedLength = writePos + writeSize;

            return 1;
        } catch (Throwable t) {
            bitMap.unset(pageOffset);
            dest.seek(0);
            dest.setLength(writePos);
            close();
            logger.logSevereEvent(
                "shadow backup failure pos " + position + " " + readSize,
                t);

            throw JavaSystem.toIOException(t);
        }
    }

    /**
     * Opens the file, writing the header to a new file. The header is synced
     * with the first record.
     */
    private void open() throws IOException {

        dest = getStorage(database, pathName, "rw");

        if (dest.length() == 0) {
            byte[] header = new byte[fileHeaderSize];
            HsqlByteArrayOutputStream out =
                new HsqlByteArrayOutputStream(header);

            out.writeInt(FILE_MAGIC);
            out.writeInt(FILE_VERSION);
            out.writeInt(pageSize);
            out.writeLong(epoch);
            crc.reset();
            crc.update(header, 0, fileHeaderSize - checksumSize);
            out.writeInt((int) crc.getValue());
            dest.seek(0);
            dest.write(header, 0, fileHeaderSize);
        }
    }

    /**
     * Called externally after a series of copy() calls.
     * Called internally after a restore or when error in writing
     */
    void close() throws IOException {

        if (dest != null) {
            try {
                dest.synch();
            } finally {
                RandomAccessInterface file = dest;

                dest = null;

                file.close();
            }
        }
    }

    public void synch() {

        if (dest != null) {
            dest.synch();

            synchLength = savedLength;
        }
    }

    public long getSavedLength() {
        return savedLength;
    }

    public InputStreamInterface getInputStream() {
        return new InputStreamShadow();
    }

    private static RandomAccessInterface getStorage(
            Database database,
            String pathName,
            String openMode)
            throws IOException {
        return StorageHook.apply(
            database,
            pathName,
            new RAFileSimple(database.logger, pathName, openMode));
    }

    /**
     * Copies the saved pages back to the .data file.<p>
     *
     * Records are applied up to the first incomplete record or record with
     * a wrong CRC. A page is changed in the .data file only after its record
     * has been synced, so such a record and anything after it belong to
     * pages that were not changed.
     *
     * @param expectedEpoch the files timestamp of the checkpoint to restore
     * @throws org.hsqldb.error.HsqlException if the file belongs to a
     *   different checkpoint
     */
    public static void restoreFile(
            Database database,
            String sourceName,
            String destName,
            long expectedEpoch)
            throws IOException {

        RandomAccessInterface source = getStorage(database, sourceName, "r");
        RandomAccessInterface dest   = getStorage(database, destName, "rw");

        try {
            long length = source.length();
            int  first  = length >= 4
                          ? source.readInt()
                          : 0;

            source.seek(0);

            if (first == FILE_MAGIC) {
                restoreRecords(database, source, dest, length, expectedEpoch);
            } else {
                restoreOldRecords(database, source, dest, length);
            }

            dest.synch();
        } finally {
            source.close();
            dest.close();
        }
    }

    private static void restoreRecords(
            Database database,
            RandomAccessInterface source,
            RandomAccessInterface dest,
            long length,
            long expectedEpoch)
            throws IOException {

        CRC32 crc = new CRC32();

        if (length < fileHeaderSize) {

            // the header is synced with the first record
            database.logger.logInfoEvent("backup file has no complete header");

            return;
        }

        byte[] header = new byte[fileHeaderSize];

        source.read(header, 0, fileHeaderSize);
        crc.update(header, 0, fileHeaderSize - checksumSize);

        if ((int) crc.getValue() != getInt(header, fileHeaderSize - 4)) {
            database.logger.logInfoEvent("backup file header CRC mismatch");

            return;
        }

        int  version  = getInt(header, 4);
        int  pageSize = getInt(header, 8);
        long epoch    = getLong(header, 12);

        if (version != FILE_VERSION || pageSize <= 0) {
            throw Error.error(
                ErrorCode.DATA_FILE_BACKUP_MISMATCH,
                "backup file version " + version);
        }

        if (epoch != expectedEpoch) {
            throw Error.error(
                ErrorCode.DATA_FILE_BACKUP_MISMATCH,
                "backup file belongs to a different checkpoint " + epoch
                + " " + expectedEpoch);
        }

        int    recordSize = headerSize + pageSize + checksumSize;
        byte[] record     = new byte[recordSize];
        long   position   = fileHeaderSize;
        int    count      = 0;

        for (; position + recordSize <= length; position += recordSize) {
            source.seek(position);
            source.read(record, 0, recordSize);
            crc.reset();
            crc.update(record, 0, headerSize + pageSize);

            long pagePosition = getLong(record, 4);

            if (getInt(record, 0) != pageSize
                    || (int) crc.getValue()
                       != getInt(record, headerSize + pageSize)
                    || pagePosition < 0 || pagePosition % pageSize != 0) {
                break;
            }

            dest.seek(pagePosition);
            dest.write(record, headerSize, pageSize);

            count++;
        }

        database.logger.logInfoEvent(
            "backup file pages restored: " + count + ", ignored bytes: "
            + (length - position));
    }

    /**
     * Restores a file written by an older version, which has no header and
     * no CRC. An incomplete record at the end is ignored.
     */
    private static void restoreOldRecords(
            Database database,
            RandomAccessInterface source,
            RandomAccessInterface dest,
            long length)
            throws IOException {

        long position = 0;

        // buggy database files had size == position == 0 at the end
        while (position + headerSize <= length) {
            source.seek(position);

            int  size         = source.readInt();
            long pagePosition = source.readLong();

            if (size < 0 || position + headerSize + size > length
                    || pagePosition < 0) {
                database.logger.logInfoEvent(
                    "incomplete backup file record ignored at " + position);

                break;
            }

            byte[] buffer = new byte[size];

            source.read(buffer, 0, size);
            dest.seek(pagePosition);
            dest.write(buffer, 0, size);

            position += headerSize + size;
        }
    }

    private static int getInt(byte[] b, int offset) {
        return ((b[offset] & 0xff) << 24) | ((b[offset + 1] & 0xff) << 16)
               | ((b[offset + 2] & 0xff) << 8) | (b[offset + 3] & 0xff);
    }

    private static long getLong(byte[] b, int offset) {
        return ((long) getInt(b, offset) << 32)
               | (getInt(b, offset + 4) & 0xffffffffL);
    }

    class InputStreamShadow implements InputStreamInterface {

        FileInputStream is;
        long            limitSize   = 0;
        long            fetchedSize = 0;
        boolean         initialised = false;

        public int read() throws IOException {

            if (!initialised) {
                initialise();
            }

            if (fetchedSize == limitSize) {
                return -1;
            }

            int byteread = is.read();

            if (byteread < 0) {
                throw new IOException(
                    "backup file not complete " + fetchedSize + " "
                    + limitSize);
            }

            fetchedSize++;

            return byteread;
        }

        public int read(byte[] bytes) throws IOException {
            return read(bytes, 0, bytes.length);
        }

        public int read(
                byte[] bytes,
                int offset,
                int length)
                throws IOException {

            if (!initialised) {
                initialise();
            }

            if (fetchedSize == limitSize) {
                return -1;
            }

            if (limitSize >= 0 && limitSize - fetchedSize < length) {
                length = (int) (limitSize - fetchedSize);
            }

            int count = is.read(bytes, offset, length);

            if (count < 0) {
                throw new IOException(
                    "backup file not complete " + fetchedSize + " "
                    + limitSize);
            }

            fetchedSize += count;

            return count;
        }

        public long skip(long count) {
            return 0;
        }

        public int available() {
            return 0;
        }

        public void close() throws IOException {
            if (is != null) {
                is.close();
            }
        }

        public void setSizeLimit(long count) {
            limitSize = count;
        }

        public long getSizeLimit() {

            if (!initialised) {
                initialise();
            }

            return limitSize;
        }

        private void initialise() {

            limitSize = synchLength;

            logger.logDetailEvent("shadow file size for backup: " + limitSize);

            if (limitSize > 0) {
                try {
                    is = new FileInputStream(pathName);
                } catch (FileNotFoundException e) {}
            }

            initialised = true;
        }
    }
}
