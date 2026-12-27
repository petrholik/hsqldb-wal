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
package org.hsqldb.map;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The pools are common to all sessions of all databases in the program.
 */
@ForSubject(ValuePool.class)
public class ValuePoolTest extends TestCase {

    private interface Action {
        void run() throws Exception;
    }

    /**
     * Repeats each action in its own thread for the given time. No error is
     * allowed and all threads must end.
     */
    private static void runThreads(int millis, Action... actions)
            throws Exception {

        AtomicBoolean              isEnded = new AtomicBoolean();
        AtomicReference<Throwable> error   = new AtomicReference<>();
        List<Thread>               threads = new ArrayList<>();

        for (Action action : actions) {
            Thread thread = new Thread(() -> {
                try {
                    while (!isEnded.get()) {
                        action.run();
                    }
                } catch (Throwable e) {
                    error.compareAndSet(null, e);
                }
            });

            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        }

        Thread.sleep(millis);
        isEnded.set(true);

        for (Thread thread : threads) {
            thread.join(10000);

            if (thread.isAlive()) {
                fail("runs for ever: " + thread.getStackTrace()[0]);
            }
        }

        if (error.get() != null) {
            throw new AssertionError(error.get().toString(), error.get());
        }
    }

    private static void checkAll(long value) {

        int number = (int) value;

        assertEquals(number, ValuePool.getInt(number).intValue());
        assertEquals(value, ValuePool.getLong(value).longValue());

        String text = String.valueOf(value);

        assertEquals(text, ValuePool.getString(text));
        assertEquals(text, ValuePool.getSubString("x" + text + "y", 1,
                                                  text.length() + 1));

        // the bits are the same, also for NaN and -0.0
        double real = Double.longBitsToDouble(value);
        long   bits = Double.doubleToLongBits(real);

        assertEquals(bits,
                     Double.doubleToLongBits(ValuePool.getDouble(bits)));

        // and the scale
        for (int scale = 0; scale < 3; scale++) {
            BigDecimal decimal = BigDecimal.valueOf(value, scale);

            assertEquals(decimal, ValuePool.getBigDecimal(decimal));
        }
    }

    public void testValues() {

        for (int i = 0; i < 2; i++) {
            for (long value : new long[] {
                0, 1, -1, 127, 128, -128, -129, 8191, 8192, 8193, -8192,
                Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE + 1L,
                Integer.MIN_VALUE - 1L, 1L << 32, (1L << 32) + 1,
                Long.MAX_VALUE, Long.MIN_VALUE, Long.MAX_VALUE - 1
            }) {
                checkAll(value);
            }

            for (double value : new double[] {
                0.0, -0.0, 1.0, -1.0, 0.1, Double.NaN, Double.MIN_VALUE,
                Double.MAX_VALUE, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY
            }) {
                checkAll(Double.doubleToLongBits(value));
            }

            // many values use the same places
            for (int j = 0; j < 100000; j++) {
                checkAll(j * 37L - 1000000);
            }

            Random random = new Random(1);

            for (int j = 0; j < 100000; j++) {
                checkAll(random.nextLong() >> random.nextInt(64));
            }

            ValuePool.resetPool();
        }
    }

    public void testTexts() {

        assertNull(ValuePool.getString(null));
        assertNull(ValuePool.getBigDecimal(null));

        for (String text : new String[] {
            "", " ", "a", "A", "a ", "Aa", "BB", "\u017elu\u0165", "\u0000",
            "1234567890123456", "12345678901234567", "long text of a column"
        }) {
            assertEquals(text, ValuePool.getString(new String(text)));
            assertEquals(text, ValuePool.getSubString(text, 0, text.length()));
        }

        // these have the same hash code
        assertEquals("Aa".hashCode(), "BB".hashCode());

        for (int i = 0; i < 3; i++) {
            assertEquals("Aa", ValuePool.getString("Aa"));
            assertEquals("BB", ValuePool.getString("BB"));
        }

        // longer texts are not kept
        String text = new String("12345678901234567");

        assertSame(text, ValuePool.getString(text));
        assertEquals(16, ValuePool.getMaxStringLength());
        assertEquals(64, ValuePool.spaceString.length());
        assertEquals("", ValuePool.spaceString.trim());
    }

    /**
     * The purpose of the pools: equal values use one object.
     */
    public void testSharing() {

        ValuePool.resetPool();

        Object[][] values = new Object[4000][];

        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < values.length; i++) {
                Object[] row = {
                    ValuePool.getInt(1000 + i), ValuePool.getLong(1000 + i)
                };

                if (round == 0) {
                    values[i] = row;
                } else {
                    assertSame(values[i][0], row[0]);
                    assertSame(values[i][1], row[1]);
                }
            }
        }

        // the last used value is always there
        for (int i = 0; i < 10000; i++) {
            String     text    = "t" + i;
            BigDecimal decimal = new BigDecimal(i + ".50");
            long       bits    = Double.doubleToLongBits(i / 7.0);

            ValuePool.getString(text);
            ValuePool.getBigDecimal(decimal);
            assertSame(text, ValuePool.getString("t" + i));
            assertSame(decimal,
                       ValuePool.getBigDecimal(new BigDecimal(i + ".50")));
            assertSame(ValuePool.getDouble(bits), ValuePool.getDouble(bits));
        }

        assertSame(ValuePool.INTEGER_0, ValuePool.getInt(0));
        assertSame(ValuePool.INTEGER_1, ValuePool.getInt(1));
        assertEquals(BigDecimal.ZERO, ValuePool.BIG_DECIMAL_0);
        assertEquals(BigDecimal.ONE, ValuePool.BIG_DECIMAL_1);
    }

    /**
     * The pools are cleared when the last database is closed, while other
     * threads may use them.
     */
    public void testResetWithThreads() throws Exception {

        int[]    count   = new int[4];
        Action[] actions = new Action[6];

        for (int i = 0; i < 4; i++) {
            final int index = i;

            actions[i] = () -> {
                for (int j = 0; j < 100; j++) {
                    checkAll(count[index]++ * 7L);
                }
            };
        }

        actions[4] = () -> ValuePool.resetPool();
        actions[5] = () -> ValuePool.clearPool();

        runThreads(3000, actions);
    }

    /**
     * Databases are opened, used and closed by several threads.
     */
    public void testDatabasesWithThreads() throws Exception {

        Action[] actions = new Action[6];

        for (int i = 0; i < actions.length; i++) {
            final String url    = "jdbc:hsqldb:mem:valuepool" + i;
            final Random random = new Random(i);

            actions[i] = () -> {
                try (Connection c = DriverManager.getConnection(url, "SA", "");
                        Statement s = c.createStatement()) {
                    int start = random.nextInt(1000000);

                    s.execute("DROP TABLE t IF EXISTS");
                    s.execute("CREATE TABLE t(i INT, l BIGINT, d DOUBLE,"
                              + " n DECIMAL(12,2), v VARCHAR(20))");
                    s.execute("INSERT INTO t SELECT x + " + start + ","
                              + " x * 1000 + " + start + ", x / 2e0, x + 0.25,"
                              + " x FROM UNNEST(SEQUENCE_ARRAY(1, 200, 1))"
                              + " AS a(x)");

                    ResultSet r = s.executeQuery("SELECT * FROM t ORDER BY i");

                    for (int x = 1; r.next(); x++) {
                        assertEquals(x + start, r.getInt(1));
                        assertEquals(x * 1000L + start, r.getLong(2));
                        assertEquals(x / 2.0, r.getDouble(3), 0);
                        assertEquals(x + ".25", r.getString(4));
                        assertEquals(String.valueOf(x), r.getString(5));
                    }

                    s.execute("SHUTDOWN");
                }
            };
        }

        runThreads(3000, actions);
    }
}
