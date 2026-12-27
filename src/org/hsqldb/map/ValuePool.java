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


package org.hsqldb.map;

import java.math.BigDecimal;

import java.util.Arrays;

/**
  * Supports pooling of Integer, Long, Double, BigDecimal and String
  * Java Objects. Leads to reduction in memory use when an Object is used more
  * than twice in the database.
  *
  * getXXX methods are used for retrieval of values. If a value is not in
  * the pool, it is added to the pool and returned. It takes the place of
  * another value.<p>
  *
  * The pools are used by all sessions of all databases, so there is no lock.
  * The objects never change, therefore a thread can use an object that was
  * added by another one. When two threads add values to the same place, one of
  * the values is not in the pool, but both threads have the right value.
  *
  * @author Fred Toussi (fredt@users dot sourceforge.net)
  * @version 2.7.5
  * @since 1.7.2
  */
public final class ValuePool {

    /** number of values in each pool, a power of 2 */
    private static final int          POOL_SIZE         = 8192;
    private static final int          SPACE_STRING_SIZE = 64;
    private static final int          MAX_STRING_LENGTH = 16;
    private static final Integer[]    intPool           =
        new Integer[POOL_SIZE];
    private static final Long[]       longPool          = new Long[POOL_SIZE];
    private static final Double[]     doublePool        = new Double[POOL_SIZE];
    private static final BigDecimal[] bigdecimalPool =
        new BigDecimal[POOL_SIZE];
    private static final String[]     stringPool        = new String[POOL_SIZE];

    //
    public static final String spaceString;

    static {
        char[] c = new char[SPACE_STRING_SIZE];

        Arrays.fill(c, ' ');

        spaceString = new String(c);
    }

    public static final Integer INTEGER_0 = ValuePool.getInt(0);
    public static final Integer INTEGER_1 = ValuePool.getInt(1);
    public static final Integer INTEGER_2 = ValuePool.getInt(2);
    public static final Integer INTEGER_MAX = ValuePool.getInt(
        Integer.MAX_VALUE);
    public static final BigDecimal BIG_DECIMAL_0 = ValuePool.getBigDecimal(
        BigDecimal.valueOf(0));
    public static final BigDecimal BIG_DECIMAL_1 = ValuePool.getBigDecimal(
        new BigDecimal(1));

    //
    public static final String[] emptyStringArray = new String[]{};
    public static final Object[] emptyObjectArray = new Object[]{};
    public static final int[]    emptyIntArray    = new int[]{};

    public static int getMaxStringLength() {
        return MAX_STRING_LENGTH;
    }

    /**
     * Releases the memory. Other threads can use the pools at the same time.
     */
    public static void resetPool() {
        Arrays.fill(intPool, null);
        Arrays.fill(longPool, null);
        Arrays.fill(doublePool, null);
        Arrays.fill(bigdecimalPool, null);
        Arrays.fill(stringPool, null);
    }

    public static void clearPool() {
        resetPool();
    }

    /**
     * Returns the place in a pool. All bits of the hash code are used, but
     * small integers that follow each other have different places.
     */
    private static int getIndex(int hash) {
        return (hash ^ (hash >>> 13) ^ (hash >>> 26)) & (POOL_SIZE - 1);
    }

    public static Integer getInt(int val) {

        int     index = getIndex(val);
        Integer value = intPool[index];

        if (value == null || value.intValue() != val) {
            value          = Integer.valueOf(val);
            intPool[index] = value;
        }

        return value;
    }

    public static Long getLong(long val) {

        int  index = getIndex((int) (val ^ (val >>> 32)));
        Long value = longPool[index];

        if (value == null || value.longValue() != val) {
            value           = Long.valueOf(val);
            longPool[index] = value;
        }

        return value;
    }

    /**
     * Returns the value for the bits given by Double.doubleToLongBits().
     *
     * @param val the bits
     * @return the value
     */
    public static Double getDouble(long val) {

        int    index = getIndex((int) (val ^ (val >>> 32)));
        Double value = doublePool[index];

        if (value == null
                || Double.doubleToLongBits(value.doubleValue()) != val) {
            value             = Double.valueOf(Double.longBitsToDouble(val));
            doublePool[index] = value;
        }

        return value;
    }

    public static String getString(String val) {

        if (val == null || val.length() > MAX_STRING_LENGTH) {
            return val;
        }

        int    index = getIndex(val.hashCode());
        String value = stringPool[index];

        if (value == null || !value.equals(val)) {
            value             = val;
            stringPool[index] = value;
        }

        return value;
    }

    public static String getSubString(String val, int start, int limit) {
        return getString(val.substring(start, limit));
    }

    /**
     * Returns an equal value with the same scale.
     *
     * @param val the value or null
     * @return the value from the pool
     */
    public static BigDecimal getBigDecimal(BigDecimal val) {

        if (val == null) {
            return null;
        }

        int        index = getIndex(val.hashCode());
        BigDecimal value = bigdecimalPool[index];

        if (value == null || !value.equals(val)) {
            value                 = val;
            bigdecimalPool[index] = value;
        }

        return value;
    }

    public static Boolean getBoolean(boolean b) {
        return b
               ? Boolean.TRUE
               : Boolean.FALSE;
    }
}
