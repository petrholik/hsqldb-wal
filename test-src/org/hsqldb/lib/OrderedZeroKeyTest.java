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
import java.util.List;
import java.util.Random;

import org.hsqldb.map.BaseHashMap;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The key 0 of an ordered set or map moves when a key before it is removed or
 * inserted. Its old position was used, so an iterator returned other keys, and
 * the key was lost when the set or the map grew.
 */
@ForSubject(BaseHashMap.class)
public class OrderedZeroKeyTest extends TestCase {

    /** the methods that the tested classes have in common */
    private interface Keys {
        boolean add(int key);
        boolean insert(int index, int key);
        boolean remove(int key);
        void    removeEntry(int index);
        boolean contains(int key);
        int     getIndex(int key);
        int     size();
        Iterator<?> iterator();
    }

    private static long next(Iterator<?> it) {
        return ((Number) it.next()).longValue();
    }

    private static Keys intSet() {

        OrderedIntHashSet set = new OrderedIntHashSet();

        return new Keys() {
            public boolean add(int key) {
                return set.add(key);
            }
            public boolean insert(int index, int key) {
                return set.insert(index, key);
            }
            public boolean remove(int key) {
                return set.remove(key);
            }
            public void removeEntry(int index) {
                set.removeEntry(index);
            }
            public boolean contains(int key) {
                return set.contains(key);
            }
            public int getIndex(int key) {
                return set.getIndex(key);
            }
            public int size() {
                return set.size();
            }
            public Iterator<?> iterator() {
                return set.iterator();
            }
        };
    }

    private static Keys longSet() {

        OrderedLongHashSet set = new OrderedLongHashSet();

        return new Keys() {
            public boolean add(int key) {
                return set.add(key);
            }
            public boolean insert(int index, int key) {
                return set.insert(index, key);
            }
            public boolean remove(int key) {
                return set.remove(key);
            }
            public void removeEntry(int index) {
                set.removeEntry(index);
            }
            public boolean contains(int key) {
                return set.contains(key);
            }
            public int getIndex(int key) {
                return set.getIndex(key);
            }
            public int size() {
                return set.size();
            }
            public Iterator<?> iterator() {
                return set.iterator();
            }
        };
    }

    private static Keys intMap() {

        OrderedIntKeyHashMap<String> map = new OrderedIntKeyHashMap<>();

        return new Keys() {
            public boolean add(int key) {
                return map.put(key, "v" + key) == null;
            }
            public boolean insert(int index, int key) {
                return map.insert(index, key, "v" + key);
            }
            public boolean remove(int key) {

                String value = map.remove(key);

                assertTrue(value == null || value.equals("v" + key));

                return value != null;
            }
            public void removeEntry(int index) {
                map.removeEntry(index);
            }
            public boolean contains(int key) {
                return ("v" + key).equals(map.get(key));
            }
            public int getIndex(int key) {
                return map.getIndex(key);
            }
            public int size() {
                return map.size();
            }
            public Iterator<?> iterator() {
                return map.keySet().iterator();
            }
        };
    }

    private static Keys longMap() {

        OrderedLongKeyHashMap<String> map = new OrderedLongKeyHashMap<>();

        return new Keys() {
            public boolean add(int key) {
                return map.put(key, "v" + key) == null;
            }
            public boolean insert(int index, int key) {
                return map.insert(index, key, "v" + key);
            }
            public boolean remove(int key) {

                String value = map.remove((long) key);

                assertTrue(value == null || value.equals("v" + key));

                return value != null;
            }
            public void removeEntry(int index) {
                map.removeEntry(index);
            }
            public boolean contains(int key) {
                return ("v" + key).equals(map.get((long) key));
            }
            public int getIndex(int key) {
                return map.getIndex(key);
            }
            public int size() {
                return map.size();
            }
            public Iterator<?> iterator() {
                return map.keySet().iterator();
            }
        };
    }

    private static Keys[] all() {
        return new Keys[]{ intSet(), longSet(), intMap(), longMap() };
    }

    private static void check(String message, Keys keys, int... expected) {

        assertEquals(message, expected.length, keys.size());

        for (int i = 0; i < expected.length; i++) {
            assertTrue(message, keys.contains(expected[i]));
            assertEquals(message, i, keys.getIndex(expected[i]));
        }

        Iterator<?> it = keys.iterator();

        for (int key : expected) {
            assertTrue(message, it.hasNext());
            assertEquals(message, key, next(it));
        }

        assertFalse(message, it.hasNext());
    }

    public void testRemoveBeforeZero() {

        for (Keys keys : all()) {
            for (int key : new int[]{ 5, 6, 0, 7 }) {
                assertTrue(keys.add(key));
            }

            assertTrue(keys.remove(5));
            check("removed", keys, 6, 0, 7);
            keys.removeEntry(0);
            check("zero is the first", keys, 0, 7);
            assertTrue(keys.remove(7));
            check("only zero", keys, 0);
            assertTrue(keys.remove(0));
            assertFalse(keys.contains(0));
            check("empty", keys);
        }
    }

    public void testZeroIsLast() {

        for (Keys keys : all()) {
            keys.add(1);
            keys.add(2);
            keys.add(0);
            keys.remove(1);
            check("last", keys, 2, 0);
        }
    }

    public void testInsertBeforeZero() {

        for (Keys keys : all()) {
            keys.add(0);
            keys.add(1);
            assertTrue(keys.insert(0, 8));
            check("before", keys, 8, 0, 1);
            assertTrue(keys.insert(2, 9));
            check("after", keys, 8, 0, 9, 1);
            assertFalse(keys.insert(0, 0));
            keys.remove(0);
            assertTrue(keys.insert(1, 0));
            check("zero inserted", keys, 8, 0, 9, 1);
        }
    }

    /** the key 0 was lost when the tables were made larger */
    public void testGrow() {

        for (Keys keys : all()) {
            keys.add(-1);
            keys.add(0);
            keys.remove(-1);

            int[] expected = new int[1000];

            for (int i = 1; i < expected.length; i++) {
                assertTrue(keys.add(i));

                expected[i] = i;
            }

            check("large", keys, expected);
        }
    }

    /** each set and map must do the same as a list */
    public void testRandomChanges() {

        for (Keys keys : all()) {
            Random        random = new Random(7);
            List<Integer> list   = new ArrayList<>();

            for (int i = 0; i < 20000; i++) {
                Integer key   = random.nextInt(40) - 10;
                boolean isNew = !list.contains(key);

                switch (random.nextInt(4)) {

                    case 0 :
                        if (isNew) {
                            assertTrue(keys.add(key));
                            list.add(key);
                        }
                        break;

                    case 1 : {
                        int index = random.nextInt(list.size() + 1);

                        assertEquals(isNew, keys.insert(index, key));

                        if (isNew) {
                            list.add(index, key);
                        }

                        break;
                    }
                    case 2 :
                        assertEquals(!isNew, keys.remove(key));
                        list.remove(key);
                        break;

                    default :
                        if (list.size() > 20) {
                            int index = random.nextInt(list.size());

                            keys.removeEntry(index);
                            list.remove(index);
                        }
                }

                int[] expected = new int[list.size()];

                for (int j = 0; j < expected.length; j++) {
                    expected[j] = list.get(j);
                }

                check("step " + i, keys, expected);
            }
        }
    }
}
