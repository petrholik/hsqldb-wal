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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.hsqldb.Database;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.lib.EventLogInterface;
import org.hsqldb.lib.FileAccess;

/**
 * Records the operations on the files of databases under a directory: file
 * creation, writes, length changes, syncs, renames and deletes. The files
 * are written as usual. {@link PowerLossImage} builds from the recorded
 * operations the files as they could be on the device after a power loss.<p>
 *
 * After the given number of operations the power is lost: the operation and
 * all later ones fail with an I/O error and are not performed.
 */
final class PowerLossRecorder implements StorageHook {

    enum Kind {
        CREATE, TRUNCATE, WRITE, SET_LENGTH, SYNC, RENAME, DELETE
    }

    static final class Op {

        final Kind   kind;
        final String file;
        final String target;
        final long   position;
        final byte[] data;

        Op(Kind kind, String file, String target, long position, byte[] data) {

            this.kind     = kind;
            this.file     = file;
            this.target   = target;
            this.position = position;
            this.data     = data;
        }

        public String toString() {

            switch (kind) {

                case WRITE :
                    return kind + " " + file + " @" + position + " +"
                           + data.length;

                case SET_LENGTH :
                    return kind + " " + file + " " + position;

                case RENAME :
                    return kind + " " + file + " -> " + target;

                default :
                    return kind + " " + file;
            }
        }
    }

    private final File        root;
    private final long        powerLossAt;
    private final List<Op>    ops   = new ArrayList<>();
    private final Set<String> known = new HashSet<>();
    private volatile boolean  powerLost;

    /**
     * @param root the directory of the recorded files
     * @param powerLossAt the number of operations performed before the power
     *   is lost, Long.MAX_VALUE for no power loss
     */
    PowerLossRecorder(File root, long powerLossAt) {

        this.root        = root.getAbsoluteFile();
        this.powerLossAt = powerLossAt;
    }

    synchronized List<Op> getOps() {
        return new ArrayList<>(ops);
    }

    synchronized int size() {
        return ops.size();
    }

    boolean isPowerLost() {
        return powerLost;
    }

    /**
     * Records the operation before it is performed. Throws if the power is
     * lost before the operation.
     */
    private synchronized void record(Op op) throws IOException {

        if (!powerLost && ops.size() >= powerLossAt) {
            powerLost = true;
        }

        if (powerLost) {
            throw new IOException("simulated power loss");
        }

        ops.add(op);

        switch (op.kind) {

            case CREATE :
            case TRUNCATE :
                known.add(op.file);
                break;

            case RENAME :
                known.remove(op.file);
                known.add(op.target);
                break;

            case DELETE :
                known.remove(op.file);
                break;

            default :
        }
    }

    private void recordOrThrow(Op op) {

        try {
            record(op);
        } catch (IOException e) {
            throw Error.error(ErrorCode.FILE_IO_ERROR, e);
        }
    }

    private synchronized boolean isKnown(String name) {
        return known.contains(name);
    }

    /**
     * Returns the name relative to the root directory, or null for a file
     * outside it.
     */
    String relative(String fileName) {

        File   file = new File(fileName).getAbsoluteFile();
        String path = file.getPath();
        String base = root.getPath() + File.separator;

        if (!path.startsWith(base)) {
            return null;
        }

        return path.substring(base.length()).replace('\\', '/');
    }

    public FileAccess wrap(Database database, FileAccess fileAccess) {
        return new RecordingFileAccess(fileAccess);
    }

    public RandomAccessInterface wrap(
            Database database,
            String fileName,
            RandomAccessInterface file) {

        String name = relative(fileName);

        if (name == null || file.isReadOnly()) {
            return file;
        }

        if (!isKnown(name)) {
            try {
                record(new Op(Kind.CREATE, name, null, 0, null));
            } catch (IOException e) {

                // the caller does not get the open file to close
                try {
                    file.close();
                } catch (IOException ignored) {}

                throw Error.error(ErrorCode.FILE_IO_ERROR, e);
            }
        }

        // the .lobs file is opened with "rws", each write is synced
        return new RecordingRandomAccess(file, name, name.endsWith(".lobs"));
    }

    private static byte[] copy(byte[] b, int offset, int length) {

        byte[] data = new byte[length];

        System.arraycopy(b, offset, data, 0, length);

        return data;
    }

    final class RecordingRandomAccess implements RandomAccessInterface {

        final RandomAccessInterface file;
        final String                name;
        final boolean               syncWrites;

        RecordingRandomAccess(RandomAccessInterface file, String name,
                              boolean syncWrites) {

            this.file       = file;
            this.name       = name;
            this.syncWrites = syncWrites;
        }

        private void recordWrite(byte[] data) throws IOException {

            record(new Op(Kind.WRITE, name, null, file.getFilePointer(), data));

            if (syncWrites) {
                record(new Op(Kind.SYNC, name, null, 0, null));
            }
        }

        public long length() throws IOException {
            return file.length();
        }

        public void seek(long position) throws IOException {
            file.seek(position);
        }

        public long getFilePointer() throws IOException {
            return file.getFilePointer();
        }

        public int read() throws IOException {
            return file.read();
        }

        public void read(byte[] b, int offset,
                         int length) throws IOException {
            file.read(b, offset, length);
        }

        public void write(byte[] b, int offset,
                          int length) throws IOException {

            recordWrite(copy(b, offset, length));
            file.write(b, offset, length);
        }

        public int readInt() throws IOException {
            return file.readInt();
        }

        public void writeInt(int i) throws IOException {

            recordWrite(new byte[] {
                (byte) (i >>> 24), (byte) (i >>> 16), (byte) (i >>> 8),
                (byte) i
            });
            file.writeInt(i);
        }

        public long readLong() throws IOException {
            return file.readLong();
        }

        public void writeLong(long i) throws IOException {

            byte[] data = new byte[8];

            for (int j = 0; j < 8; j++) {
                data[j] = (byte) (i >>> (56 - j * 8));
            }

            recordWrite(data);
            file.writeLong(i);
        }

        public void close() throws IOException {
            file.close();
        }

        public boolean isReadOnly() {
            return file.isReadOnly();
        }

        public void synch() {
            recordOrThrow(new Op(Kind.SYNC, name, null, 0, null));
            file.synch();
        }

        public boolean ensureLength(long newLength) {

            try {
                if (newLength > file.length()) {
                    record(new Op(Kind.SET_LENGTH, name, null, newLength,
                                  null));
                }
            } catch (IOException e) {
                return false;
            }

            return file.ensureLength(newLength);
        }

        public boolean setLength(long newLength) {

            try {
                record(new Op(Kind.SET_LENGTH, name, null, newLength, null));
            } catch (IOException e) {
                return false;
            }

            return file.setLength(newLength);
        }
    }

    final class RecordingOutputStream extends OutputStream {

        final OutputStream out;
        final String       name;
        long               position;

        RecordingOutputStream(OutputStream out, String name, long position) {

            this.out      = out;
            this.name     = name;
            this.position = position;
        }

        public void write(int b) throws IOException {
            write(new byte[]{ (byte) b }, 0, 1);
        }

        public void write(byte[] b, int offset,
                          int length) throws IOException {

            record(new Op(Kind.WRITE, name, null, position,
                          copy(b, offset, length)));
            out.write(b, offset, length);

            position += length;
        }

        public void flush() throws IOException {
            out.flush();
        }

        public void close() throws IOException {
            out.close();
        }
    }

    final class RecordingFileAccess implements FileAccess {

        final FileAccess fa;

        RecordingFileAccess(FileAccess fa) {
            this.fa = fa;
        }

        public InputStream openInputStreamElement(
                String streamName)
                throws IOException {
            return fa.openInputStreamElement(streamName);
        }

        public OutputStream openOutputStreamElement(
                String streamName)
                throws IOException {

            String name = relative(streamName);

            if (name == null) {
                return fa.openOutputStreamElement(streamName);
            }

            record(new Op(Kind.TRUNCATE, name, null, 0, null));

            return new RecordingOutputStream(
                fa.openOutputStreamElement(streamName),
                name,
                0);
        }

        public OutputStream openOutputStreamElementAppend(
                String streamName)
                throws IOException {

            String name = relative(streamName);

            if (name == null) {
                return fa.openOutputStreamElementAppend(streamName);
            }

            if (!isKnown(name)) {
                record(new Op(Kind.CREATE, name, null, 0, null));
            }

            return new RecordingOutputStream(
                fa.openOutputStreamElementAppend(streamName),
                name,
                new File(streamName).length());
        }

        public boolean isStreamElement(String elementName) {
            return fa.isStreamElement(elementName);
        }

        public void createParentDirs(String filename) {
            fa.createParentDirs(filename);
        }

        public boolean removeElement(String filename) {

            String name = relative(filename);

            if (name != null && isKnown(name)) {
                try {
                    record(new Op(Kind.DELETE, name, null, 0, null));
                } catch (IOException e) {
                    return false;
                }
            }

            return fa.removeElement(filename);
        }

        public boolean renameElement(String oldName, String newName) {
            return recordRename(oldName, newName)
                   && fa.renameElement(oldName, newName);
        }

        public boolean renameElementOrCopy(
                String oldName,
                String newName,
                EventLogInterface logger) {
            return recordRename(oldName, newName)
                   && fa.renameElementOrCopy(oldName, newName, logger);
        }

        private boolean recordRename(String oldName, String newName) {

            String from = relative(oldName);
            String to   = relative(newName);

            if (from == null || to == null || !isKnown(from)) {
                return true;
            }

            try {
                record(new Op(Kind.RENAME, from, to, 0, null));
            } catch (IOException e) {
                return false;
            }

            return true;
        }

        public FileSync getFileSync(OutputStream os) throws IOException {

            if (!(os instanceof RecordingOutputStream)) {
                return fa.getFileSync(os);
            }

            RecordingOutputStream out  = (RecordingOutputStream) os;
            FileSync              sync = fa.getFileSync(out.out);

            return () -> {
                record(new Op(Kind.SYNC, out.name, null, 0, null));
                sync.sync();
            };
        }
    }
}
