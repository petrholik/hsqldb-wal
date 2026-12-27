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
package org.hsqldb.lib;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * toArray() and addAll() failed with a NullPointerException, because they read
 * the tables of another type of map.
 */
@ForSubject(OrderedLongHashSet.class)
public class OrderedLongHashSetTest extends TestCase {

    private static OrderedLongHashSet set(long... values) {

        OrderedLongHashSet set = new OrderedLongHashSet();

        for (long value : values) {
            set.add(value);
        }

        return set;
    }

    private static void check(String message, OrderedLongHashSet set,
                              long... expected) {

        assertEquals(message, expected.length, set.size());
        assertEquals(message, Arrays.toString(expected),
                     Arrays.toString(set.toArray()));

        PrimitiveIterator<Long> it = set.iterator();

        for (int i = 0; i < expected.length; i++) {
            assertEquals(message, expected[i], set.get(i));
            assertEquals(message, i, set.getIndex(expected[i]));
            assertTrue(message, set.contains(expected[i]));
            assertTrue(message, it.hasNext());
            assertEquals(message, expected[i], it.nextLong());
        }

        assertFalse(message, it.hasNext());
    }

    public void testToArray() {

        check("empty", set());
        check("one", set(5), 5);
        check("order", set(3, 1, 2, 1, 3), 3, 1, 2);
        check("large", set(Long.MAX_VALUE, Long.MIN_VALUE, 0, -1, 1L << 32),
              Long.MAX_VALUE, Long.MIN_VALUE, 0, -1, 1L << 32);
    }

    public void testAddAll() {

        OrderedLongHashSet set = set(1, 2);

        assertTrue(set.addAll(set(2, 9, 8, 7, 1L << 40)));
        check("added", set, 1, 2, 9, 8, 7, 1L << 40);
        assertFalse(set.addAll(set(7, 1)));
        assertFalse(set.addAll(set()));
        check("nothing added", set, 1, 2, 9, 8, 7, 1L << 40);

        OrderedLongHashSet empty = set();

        assertTrue(empty.addAll(set));
        check("to an empty set", empty, 1, 2, 9, 8, 7, 1L << 40);
    }

    public void testRemove() {

        OrderedLongHashSet set = set(5, 6, 7, 8);

        assertTrue(set.remove(6));
        assertFalse(set.remove(6));
        check("first", set, 5, 7, 8);
        set.removeEntry(0);
        check("by position", set, 7, 8);
        assertTrue(set.insert(1, 9));
        assertFalse(set.insert(0, 9));
        check("inserted", set, 7, 9, 8);
        set.clear();
        check("cleared", set);
        set.add(4);
        check("added again", set, 4);
    }

    /** the set must do the same as a list without equal values */
    public void testRandomChanges() {

        Random             random = new Random(3);
        OrderedLongHashSet set    = new OrderedLongHashSet();
        List<Long>         list   = new ArrayList<>();

        for (int i = 0; i < 20000; i++) {
            long    value = (random.nextInt(300) + 1) * 5000000000L;
            boolean isNew = !list.contains(value);

            if (random.nextInt(5) < 3) {
                assertEquals(isNew, set.add(value));

                if (isNew) {
                    list.add(value);
                }
            } else {
                assertEquals(!isNew, set.remove(value));
                list.remove(value);
            }

            if (i % 100 == 0) {
                long[] expected = new long[list.size()];

                for (int j = 0; j < expected.length; j++) {
                    expected[j] = list.get(j);
                }

                check("step " + i, set, expected);
            }
        }
    }
}
