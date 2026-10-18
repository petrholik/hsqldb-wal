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
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.hsqldb.persist.PowerLossRecorder.Kind;
import org.hsqldb.persist.PowerLossRecorder.Op;

/**
 * Builds the files as they could be on the storage device after a power
 * loss, from the operations recorded by {@link PowerLossRecorder}.<p>
 *
 * The model is a journaling file system such as ext4 or NTFS:
 * <ul>
 * <li>A sync of a file makes its earlier writes and length changes durable.
 * <li>Creating, truncating, renaming and deleting files is journaled in
 *   order. Such operations before the last sync of any file are durable;
 *   of the later ones, a random number of the first ones are durable.
 * <li>Each write or length change that was not synced is, at random,
 *   applied, lost, or torn. A torn write changes only some of the 512 byte
 *   sectors it covers. Sectors are written atomically, a sector within the
 *   old length of the file has either the old or the new bytes; a sector
 *   beyond it may also have zeros.
 * </ul>
 */
final class PowerLossImage {

    static final int sectorSize = 512;

    /** contents of one file, followed through renames */
    static final class FileState {

        byte[]   durable = new byte[0];
        List<Op> pending = new ArrayList<>();
    }

    private final List<Op> ops;
    private final Random   random;
    private final boolean  torn;

    /**
     * @param torn true to also tear writes, false to only apply or lose
     *   whole writes
     */
    PowerLossImage(List<Op> ops, long seed, boolean torn) {

        this.ops    = ops;
        this.random = new Random(seed);
        this.torn   = torn;
    }

    /**
     * Writes the files into the empty directory.
     *
     * @return the names of the files
     */
    List<String> write(File dir) throws IOException {

        int lastSync = -1;

        for (int i = 0; i < ops.size(); i++) {
            if (ops.get(i).kind == Kind.SYNC) {
                lastSync = i;
            }
        }

        int metadataAfterSync = 0;

        for (int i = lastSync + 1; i < ops.size(); i++) {
            if (isMetadata(ops.get(i).kind)) {
                metadataAfterSync++;
            }
        }

        int durableAfterSync = random.nextInt(metadataAfterSync + 1);

        // the volatile namespace sees every operation, the durable one only
        // the durable metadata operations; both share the FileState objects
        Map<String, FileState> current = new HashMap<>();
        Map<String, FileState> durable = new HashMap<>();

        for (int i = 0; i < ops.size(); i++) {
            Op      op        = ops.get(i);
            boolean isDurable = true;

            if (isMetadata(op.kind) && i > lastSync) {
                isDurable = durableAfterSync > 0;

                if (isDurable) {
                    durableAfterSync--;
                } else {
                    durableAfterSync = 0;
                }
            }

            switch (op.kind) {

                case CREATE : {
                    if (!current.containsKey(op.file)) {
                        FileState state = new FileState();

                        current.put(op.file, state);

                        if (isDurable) {
                            durable.put(op.file, state);
                        }
                    }

                    break;
                }
                case TRUNCATE : {
                    FileState state = new FileState();

                    current.put(op.file, state);

                    if (isDurable) {
                        durable.put(op.file, state);
                    }

                    break;
                }
                case RENAME : {
                    FileState state = current.remove(op.file);

                    current.put(op.target, state);

                    if (isDurable) {
                        durable.remove(op.file);
                        durable.put(op.target, state);
                    }

                    break;
                }
                case DELETE : {
                    current.remove(op.file);

                    if (isDurable) {
                        durable.remove(op.file);
                    }

                    break;
                }
                case WRITE :
                case SET_LENGTH : {
                    FileState state = current.get(op.file);

                    if (state != null) {
                        state.pending.add(op);
                    }

                    break;
                }
                case SYNC : {
                    FileState state = current.get(op.file);

                    if (state != null) {
                        for (Op pending : state.pending) {
                            state.durable = apply(state.durable, pending);
                        }

                        state.pending.clear();
                    }

                    break;
                }
            }
        }

        List<String> names = new ArrayList<>(durable.keySet());

        names.sort(null);

        for (String name : names) {
            FileState state = durable.get(name);
            byte[]    data  = state.durable;

            for (Op pending : state.pending) {
                data = applyAtPowerLoss(data, pending);
            }

            File file = new File(dir, name);

            file.getParentFile().mkdirs();
            Files.write(file.toPath(), data);
        }

        return names;
    }

    private static boolean isMetadata(Kind kind) {

        switch (kind) {

            case CREATE :
            case TRUNCATE :
            case RENAME :
            case DELETE :
                return true;

            default :
                return false;
        }
    }

    /**
     * Applies the write or length change completely, loses it, or tears it.
     * Probabilities: 3/8 applied, 3/8 lost, 1/4 torn (lost or applied when
     * tearing is off).
     */
    private byte[] applyAtPowerLoss(byte[] data, Op op) {

        int choice = random.nextInt(8);

        if (choice < 3) {
            return apply(data, op);
        }

        if (choice < 6 || op.kind != Kind.WRITE) {
            return data;
        }

        if (!torn) {
            return random.nextBoolean()
                   ? apply(data, op)
                   : data;
        }

        // each sector the write covers keeps the old bytes or gets the new
        // bytes; sectors are written atomically. A sector beyond the old end
        // of the file may also get zeros: the new length was recorded but
        // not the data
        long   start     = op.position;
        long   end       = op.position + op.data.length;
        long   oldLength = data.length;
        byte[] result    = data;

        for (long sector = start / sectorSize * sectorSize; sector < end;
                sector += sectorSize) {
            long from = Math.max(sector, start);
            long to   = Math.min(sector + sectorSize, end);
            int  kind = sector + sectorSize <= oldLength
                        ? random.nextInt(2)
                        : random.nextInt(3);

            if (kind == 0) {
                continue;
            }

            byte[] part = new byte[(int) (to - from)];

            if (kind == 1) {
                System.arraycopy(op.data, (int) (from - start), part, 0,
                                 part.length);
            }

            result = apply(result, new Op(Kind.WRITE, op.file, null, from,
                                          part));
        }

        return result;
    }

    private static byte[] apply(byte[] data, Op op) {

        if (op.kind == Kind.SET_LENGTH) {
            return Arrays.copyOf(data, (int) op.position);
        }

        long end = op.position + op.data.length;

        if (end > data.length) {
            data = Arrays.copyOf(data, (int) end);
        }

        System.arraycopy(op.data, 0, data, (int) op.position, op.data.length);

        return data;
    }
}
