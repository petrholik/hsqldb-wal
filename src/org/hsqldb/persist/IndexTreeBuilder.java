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



package org.hsqldb.persist;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

import org.hsqldb.Session;
import org.hsqldb.index.IndexAVL;
import org.hsqldb.index.NodeAVLDisk;
import org.hsqldb.index.NodeAVLDiskLarge;
import org.hsqldb.lib.LongLookup;
import org.hsqldb.rowio.RowInputBinary;
import org.hsqldb.rowio.RowOutputBinary;
import org.hsqldb.rowio.RowOutputInterface;
import org.hsqldb.types.BinaryData;
import org.hsqldb.types.Type;

/**
 * Builds a new index for all the rows of a CACHED table while the table is
 * written, instead of inserting the rows into the index one by one. In a table
 * larger than the cache, each such insert reads and later writes rows all over
 * the .data file.<p>
 *
 * The keys of all the rows are collected first and sorted in runs, which are
 * kept in the binary format of the rows, then the runs are merged. This gives
 * the order of the rows, from which the nodes of a balanced tree follow. The
 * nodes are written together with the rows.<p>
 *
 * The keys must fit in a part of the memory. If they do not, isUsable() returns
 * false and the rows have to be inserted into the index.
 */
final class IndexTreeBuilder {

    private static final int maxRunRows = 32 * 1024;

    // the memory for the order of the rows, for each row
    private static final int orderSize = 2 * 4;

    private static final class Key {

        final Object[] data;
        final long     pos;

        Key(Object[] data, long pos) {
            this.data = data;
            this.pos  = pos;
        }
    }

    /**
     * The keys of a run in the order of the index, read one after another
     */
    private final class Run {

        final RowInputBinary in;
        int                  rest;
        Key                  key;

        Run(byte[] keys, int count) {

            in   = new RowInputBinary(keys);
            rest = count;
        }

        boolean next() {

            if (rest == 0) {
                return false;
            }

            rest--;

            long pos = in.readLong();

            key = new Key(in.readData(types), pos);

            return true;
        }
    }

    private final Session         session;
    private final IndexAVL        index;
    private final int[]           columns;
    private final Type[]          types;
    private final boolean         largeData;
    private final long            maxSize;
    private final Comparator<Key> keyOrder;

    // the keys of the run that is being collected
    private Key[] keys      = new Key[1024];
    private int   keyCount  = 0;
    private long  keyMemory = 0;

    // the sorted runs
    private List<Run> runs     = new ArrayList<>();
    private long      size     = 0;
    private int       rowCount = 0;
    private boolean   isUsable = true;

    // row numbers in the order of the index, and the place of each row in it
    private int[] rows;
    private int[] places;

    /**
     * @param session Session
     * @param index the new index
     * @param largeData whether the pointers can have more than 32 bits
     * @param maxSize the memory for the keys, in bytes
     */
    IndexTreeBuilder(
            Session session,
            IndexAVL index,
            boolean largeData,
            long maxSize) {

        this.session   = session;
        this.index     = index;
        this.columns   = index.getColumns();
        this.types     = index.getColumnTypes();
        this.largeData = largeData;
        this.maxSize   = maxSize;

        // rows with equal values are in the order of their positions
        keyOrder = (a, b) -> {
            int i = index.compareKeys(session, a.data, b.data);

            return i == 0
                   ? Long.compare(a.pos, b.pos)
                   : i;
        };
    }

    boolean isUsable() {
        return isUsable;
    }

    /**
     * Adds the key of a row.
     *
     * @param data all the columns of the new row
     * @param pos a position with the same order as the new positions of rows
     */
    void add(Object[] data, long pos) {

        if (!isUsable) {
            return;
        }

        Object[] key = new Object[columns.length];

        keyMemory += 64;

        for (int i = 0; i < columns.length; i++) {
            Object value = data[columns[i]];

            key[i]    = value;
            keyMemory += value instanceof String
                         ? 64 + 2L * ((String) value).length()
                         : value instanceof BinaryData
                           ? 64 + ((BinaryData) value).length(session)
                           : 64;
        }

        if (keyCount == keys.length) {
            keys = Arrays.copyOf(keys, keyCount * 2);
        }

        keys[keyCount++] = new Key(key, pos);

        rowCount++;

        if (keyCount == maxRunRows || keyMemory > maxSize / 4) {
            endRun();
        }
    }

    private void endRun() {

        Arrays.sort(keys, 0, keyCount, keyOrder);

        RowOutputBinary out = new RowOutputBinary(keyCount * 32, 1);

        for (int i = 0; i < keyCount; i++) {
            out.writeLong(keys[i].pos);
            out.writeData(types.length, types, keys[i].data, null, null);

            keys[i] = null;

            if (size + out.size() + (long) orderSize * rowCount > maxSize) {
                setNotUsable();

                return;
            }
        }

        size += out.size();

        runs.add(new Run(out.toByteArray(), keyCount));

        keyCount  = 0;
        keyMemory = 0;
    }

    private void setNotUsable() {

        isUsable = false;
        keys     = null;
        runs     = null;
    }

    /**
     * Sorts the keys after those of all the rows were added. Returns the number
     * of a row with the same values as another one if the index is unique, -1
     * otherwise.
     *
     * @param pointerLookup the positions given to add(), sorted; the place in
     *   this list is the number of the row
     */
    int sort(LongLookup pointerLookup) {

        if (isUsable && keyCount > 0) {
            endRun();
        }

        if (!isUsable) {
            return -1;
        }

        PriorityQueue<Run> queue = new PriorityQueue<>(
            runs.size(),
            (a, b) -> keyOrder.compare(a.key, b.key));

        for (Run run : runs) {
            if (run.next()) {
                queue.add(run);
            }
        }

        Key previous = null;

        keys   = null;
        runs   = null;
        rows   = new int[rowCount];
        places = new int[rowCount];

        for (int i = 0; i < rowCount; i++) {
            Run run = queue.poll();
            Key key = run.key;
            int row = pointerLookup.findFirstEqualKeyIndex(key.pos);

            if (previous != null
                    && index.isDuplicateKey(session, previous.data, key.data)) {
                return row;
            }

            rows[i]     = row;
            places[row] = i;
            previous    = key;

            if (run.next()) {
                queue.add(run);
            }
        }

        return -1;
    }

    /**
     * Writes the node of a row. The root of the tree is the middle row in the
     * order of the index, its children are the middle ones of both halves, and
     * so on.
     *
     * @param out target
     * @param row the number of the row
     * @param pointerLookup has the new positions as the values
     */
    void writeNode(RowOutputInterface out, int row, LongLookup pointerLookup) {

        int place  = places[row];
        int first  = 0;
        int last   = rowCount - 1;
        int middle = last >>> 1;
        int parent = -1;

        while (middle != place) {
            parent = middle;

            if (place < middle) {
                last = middle - 1;
            } else {
                first = middle + 1;
            }

            middle = (first + last) >>> 1;
        }

        long left = middle == first
                    ? 0
                    : getPosition((first + middle - 1) >>> 1, pointerLookup);
        long right = middle == last
                     ? 0
                     : getPosition((middle + 1 + last) >>> 1, pointerLookup);
        long parentPos = parent == -1
                         ? 0
                         : getPosition(parent, pointerLookup);
        int balance = getHeight(last - middle) - getHeight(middle - first);

        if (largeData) {
            NodeAVLDiskLarge.write(out, balance, left, right, parentPos);
        } else {
            NodeAVLDisk.write(
                out,
                balance,
                (int) left,
                (int) right,
                (int) parentPos);
        }
    }

    long getRootPosition(LongLookup pointerLookup) {
        return getPosition((rowCount - 1) >>> 1, pointerLookup);
    }

    private long getPosition(int place, LongLookup pointerLookup) {
        return pointerLookup.getLongValue(rows[place]);
    }

    /**
     * The height of a tree of the given number of nodes
     */
    private static int getHeight(int count) {
        return 32 - Integer.numberOfLeadingZeros(count);
    }
}
