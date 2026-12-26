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


package org.hsqldb;

import java.math.BigDecimal;
import java.math.BigInteger;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.rights.Grantee;
import org.hsqldb.types.NumberType;
import org.hsqldb.types.Type;
import org.hsqldb.types.Types;

/**
 * Maintains a sequence of numbers.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version  2.7.3
 * @since 1.7.2
 */
public final class NumberSequence implements SchemaObject {

    public static final NumberSequence[] emptyArray = new NumberSequence[]{};

    //
    private HsqlName name;

    // present value
    private long currValue;

    // last value
    private long lastValue;

    // there is no next value and the present value is the last one returned
    private boolean limitReached;

    // original start value - used in CREATE and ALTER commands
    private long    startValue;
    private long    minValue;
    private long    maxValue;
    private long    increment;
    private Type    dataType;
    private boolean isCycle;
    private boolean isAlways;
    private boolean restartValueDefault;

    // the present value is set by the statement
    private boolean isRestarted;

    public NumberSequence(HsqlName name, Type type) {
        setDefaults(name, type);
    }

    public void setDefaults(HsqlName name, Type type) {

        this.name     = name;
        this.dataType = type;

        long min;
        long max;

        switch (dataType.typeCode) {

            case Types.TINYINT :
                max = Byte.MAX_VALUE;
                min = Byte.MIN_VALUE;
                break;

            case Types.SQL_SMALLINT :
                max = Short.MAX_VALUE;
                min = Short.MIN_VALUE;
                break;

            case Types.SQL_INTEGER :
                max = Integer.MAX_VALUE;
                min = Integer.MIN_VALUE;
                break;

            case Types.SQL_BIGINT :
                max = Long.MAX_VALUE;
                min = Long.MIN_VALUE;
                break;

            case Types.SQL_NUMERIC :
            case Types.SQL_DECIMAL :
                if (type.scale == 0) {
                    max = Long.MAX_VALUE;
                    min = Long.MIN_VALUE;
                    break;
                }

                throw Error.error(ErrorCode.X_42563);

            default :
                throw Error.error(ErrorCode.X_42563);
        }

        minValue  = min;
        maxValue  = max;
        increment = 1;
    }

    /**
     * constructor with initial value and increment;
     */
    public NumberSequence(
            HsqlName name,
            long value,
            long increment,
            Type type) {

        this(name, type);

        setStartValue(value);
        setIncrement(increment);
    }

    public int getType() {
        return SchemaObject.SEQUENCE;
    }

    public HsqlName getName() {
        return name;
    }

    public HsqlName getSchemaName() {
        return name.schema;
    }

    public HsqlName getCatalogName() {
        return name.schema.schema;
    }

    public Grantee getOwner() {
        return name.schema.owner;
    }

    public String getSQL() {

        StringBuilder sb = new StringBuilder(128);

        sb.append(Tokens.T_CREATE)
          .append(' ')
          .append(Tokens.T_SEQUENCE)
          .append(' ')
          .append(getName().getSchemaQualifiedStatementName())
          .append(' ')
          .append(Tokens.T_AS)
          .append(' ')
          .append(getDataType().getNameString())
          .append(' ')
          .append(Tokens.T_START)
          .append(' ')
          .append(Tokens.T_WITH)
          .append(' ')
          .append(startValue);

        if (getIncrement() != 1) {
            sb.append(' ')
              .append(Tokens.T_INCREMENT)
              .append(' ')
              .append(Tokens.T_BY)
              .append(' ')
              .append(getIncrement());
        }

        if (!hasDefaultMinMax()) {
            sb.append(' ')
              .append(Tokens.T_MINVALUE)
              .append(' ')
              .append(getMinValue())
              .append(' ')
              .append(Tokens.T_MAXVALUE)
              .append(' ')
              .append(getMaxValue());
        }

        if (isCycle()) {
            sb.append(' ').append(Tokens.T_CYCLE);
        }

        if (name == null) {
            sb.append(Tokens.T_CLOSEBRACKET);
        }

        return sb.toString();
    }

    public String getSQLColumnDefinition() {

        StringBuilder sb = new StringBuilder(128);

        sb.append(Tokens.T_GENERATED).append(' ');

        if (name == null) {
            if (isAlways()) {
                sb.append(Tokens.T_ALWAYS);
            } else {
                sb.append(Tokens.T_BY).append(' ').append(Tokens.T_DEFAULT);
            }

            sb.append(' ')
              .append(Tokens.T_AS)
              .append(' ')
              .append(Tokens.T_IDENTITY)
              .append(Tokens.T_OPENBRACKET);

            //
            sb.append(Tokens.T_START)
              .append(' ')
              .append(Tokens.T_WITH)
              .append(' ')
              .append(startValue);

            if (getIncrement() != 1) {
                sb.append(' ')
                  .append(Tokens.T_INCREMENT)
                  .append(' ')
                  .append(Tokens.T_BY)
                  .append(' ')
                  .append(getIncrement());
            }

            if (!hasDefaultMinMax()) {
                sb.append(' ')
                  .append(Tokens.T_MINVALUE)
                  .append(' ')
                  .append(getMinValue())
                  .append(' ')
                  .append(Tokens.T_MAXVALUE)
                  .append(' ')
                  .append(getMaxValue());
            }

            if (isCycle()) {
                sb.append(' ').append(Tokens.T_CYCLE);
            }

            sb.append(Tokens.T_CLOSEBRACKET);
        } else {
            sb.append(Tokens.T_BY)
              .append(' ')
              .append(Tokens.T_DEFAULT)
              .append(' ')
              .append(Tokens.T_AS)
              .append(' ')
              .append(Tokens.T_SEQUENCE)
              .append(' ')
              .append(getName().getSchemaQualifiedStatementName());
        }

        return sb.toString();
    }

    public long getChangeTimestamp() {
        return 0;
    }

    public String getRestartSQL() {

        StringBuilder sb = new StringBuilder(128);

        sb.append(Tokens.T_ALTER)
          .append(' ')
          .append(Tokens.T_SEQUENCE)
          .append(' ')
          .append(name.getSchemaQualifiedStatementName())
          .append(' ')
          .append(Tokens.T_RESTART)
          .append(' ')
          .append(Tokens.T_WITH)
          .append(' ')
          .append(getNextValueSQL());

        return sb.toString();
    }

    public static String getRestartSQL(Table t) {

        String colname = t.getColumn(t.identityColumn).getName().statementName;
        NumberSequence seq = t.identitySequence;
        StringBuilder  sb  = new StringBuilder(128);

        sb.append(Tokens.T_ALTER)
          .append(' ')
          .append(Tokens.T_TABLE)
          .append(' ')
          .append(t.getName().getSchemaQualifiedStatementName())
          .append(' ')
          .append(Tokens.T_ALTER)
          .append(' ')
          .append(Tokens.T_COLUMN)
          .append(' ')
          .append(colname)
          .append(' ')
          .append(Tokens.T_RESTART)
          .append(' ')
          .append(Tokens.T_WITH)
          .append(' ')
          .append(seq.getNextValueSQL());

        return sb.toString();
    }

    public Type getDataType() {
        return dataType;
    }

    public long getIncrement() {
        return increment;
    }

    public synchronized long getStartValue() {
        return startValue;
    }

    public synchronized long getMinValue() {
        return minValue;
    }

    public synchronized long getMaxValue() {
        return maxValue;
    }

    public synchronized boolean isCycle() {
        return isCycle;
    }

    public synchronized boolean isAlways() {
        return isAlways;
    }

    public synchronized boolean hasDefaultMinMax() {

        long min;
        long max;

        switch (dataType.typeCode) {

            case Types.TINYINT :
                max = Byte.MAX_VALUE;
                min = Byte.MIN_VALUE;
                break;

            case Types.SQL_SMALLINT :
                max = Short.MAX_VALUE;
                min = Short.MIN_VALUE;
                break;

            case Types.SQL_INTEGER :
                max = Integer.MAX_VALUE;
                min = Integer.MIN_VALUE;
                break;

            case Types.SQL_BIGINT :
            case Types.SQL_NUMERIC :
            case Types.SQL_DECIMAL :
                max = Long.MAX_VALUE;
                min = Long.MIN_VALUE;
                break;

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "NumberSequence");
        }

        return minValue == min && maxValue == max;
    }

    synchronized void setStartValue(long value) {

        if (value < minValue || value > maxValue) {
            throw Error.error(ErrorCode.X_42597);
        }

        startValue   = value;
        currValue    = lastValue = startValue;
        limitReached = false;
    }

    synchronized void setMinValue(long value) {

        checkInTypeRange(value);

        if (value >= maxValue || currValue < value) {
            throw Error.error(ErrorCode.X_42597);
        }

        minValue = value;
    }

    synchronized void setDefaultMinValue() {
        minValue = getDefaultMinOrMax(false);
    }

    synchronized void setMaxValue(long value) {

        checkInTypeRange(value);

        if (value <= minValue || currValue > value) {
            throw Error.error(ErrorCode.X_42597);
        }

        maxValue = value;
    }

    synchronized void setDefaultMaxValue() {
        maxValue = getDefaultMinOrMax(true);
    }

    synchronized void setIncrement(long value) {

        if (value < Short.MIN_VALUE / 2 || value > Short.MAX_VALUE / 2) {
            throw Error.error(ErrorCode.X_42597);
        }

        increment = value;
    }

    synchronized void setCurrentValueNoCheck(long value) {
        checkInTypeRange(value);

        currValue    = lastValue = value;
        limitReached = false;
        isRestarted  = true;
    }

    /**
     * Sets the next value from a stored statement. The value of a sequence
     * that has no next value is after the limit.
     */
    synchronized void setNextValue(BigInteger value) {

        long limit = increment > 0
                     ? maxValue
                     : minValue;

        if (value.compareTo(BigInteger.valueOf(limit))
                * Long.signum(increment) <= 0) {
            setCurrentValueNoCheck(value.longValueExact());

            return;
        }

        value        = value.subtract(BigInteger.valueOf(increment));
        currValue    = lastValue = NumberType.compareToLongLimits(value) == 0
                                   ? value.longValue()
                                   : limit;
        limitReached = true;
        isRestarted  = true;
    }

    /**
     * The next value for a stored statement, see setNextValue(BigInteger).
     */
    public synchronized String getNextValueSQL() {

        return limitReached
               ? BigInteger.valueOf(currValue)
                           .add(BigInteger.valueOf(increment))
                           .toString()
               : String.valueOf(currValue);
    }

    synchronized void setStartValueNoCheck(long value) {

        checkInTypeRange(value);

        startValue   = value;
        currValue    = lastValue = startValue;
        limitReached = false;
        isRestarted  = true;
    }

    synchronized void setStartValueDefault() {
        restartValueDefault = true;
    }

    synchronized void setMinValueNoCheck(long value) {
        checkInTypeRange(value);

        minValue = value;
    }

    synchronized void setMaxValueNoCheck(long value) {
        checkInTypeRange(value);

        maxValue = value;
    }

    synchronized void setCycle(boolean value) {
        isCycle = value;
    }

    synchronized void setAlways(boolean value) {
        isAlways = value;
    }

    private long getDefaultMinOrMax(boolean isMax) {

        long min;
        long max;

        switch (dataType.typeCode) {

            case Types.TINYINT :
                max = Byte.MAX_VALUE;
                min = Byte.MIN_VALUE;
                break;

            case Types.SQL_SMALLINT :
                max = Short.MAX_VALUE;
                min = Short.MIN_VALUE;
                break;

            case Types.SQL_INTEGER :
                max = Integer.MAX_VALUE;
                min = Integer.MIN_VALUE;
                break;

            case Types.SQL_BIGINT :
            case Types.SQL_NUMERIC :
            case Types.SQL_DECIMAL :
                max = Long.MAX_VALUE;
                min = Long.MIN_VALUE;
                break;

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "NumberSequence");
        }

        return isMax
               ? max
               : min;
    }

    private void checkInTypeRange(long value) {

        long min;
        long max;

        switch (dataType.typeCode) {

            case Types.TINYINT :
                max = Byte.MAX_VALUE;
                min = Byte.MIN_VALUE;
                break;

            case Types.SQL_SMALLINT :
                max = Short.MAX_VALUE;
                min = Short.MIN_VALUE;
                break;

            case Types.SQL_INTEGER :
                max = Integer.MAX_VALUE;
                min = Integer.MIN_VALUE;
                break;

            case Types.SQL_BIGINT :
            case Types.SQL_NUMERIC :
            case Types.SQL_DECIMAL :
                max = Long.MAX_VALUE;
                min = Long.MIN_VALUE;
                break;

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "NumberSequence");
        }

        if (value < min || value > max) {
            throw Error.error(ErrorCode.X_42597);
        }
    }

    /**
     * Checks the values after a change of the options.
     *
     * The values used by a transaction that was not finished are not in the
     * log. When a statement is read from the log, the present value may
     * therefore not have reached the new limits, and is moved.
     */
    synchronized void checkValues(boolean isLog) {

        if (restartValueDefault) {
            currValue           = lastValue = startValue;
            restartValueDefault = false;
            limitReached        = false;
            isRestarted         = true;
        }

        if (minValue >= maxValue
                || startValue < minValue
                || startValue > maxValue) {
            throw Error.error(ErrorCode.X_42597);
        }

        if (limitReached) {

            // there can be a next value with the new limits
            moveToNextValue();

            return;
        }

        if (currValue < minValue || currValue > maxValue) {
            if (!isLog) {
                throw Error.error(ErrorCode.X_42597);
            }

            currValue = lastValue = currValue < minValue
                                    ? minValue
                                    : maxValue;
        }
    }

    /**
     * The value after the present value.
     */
    private void moveToNextValue() {

        boolean hasNext;

        // the differences are numbers without a sign
        if (increment > 0) {
            hasNext = currValue <= maxValue
                      && Long.compareUnsigned(maxValue - currValue, increment)
                         >= 0;
        } else {
            hasNext = currValue >= minValue
                      && Long.compareUnsigned(currValue - minValue, -increment)
                         >= 0;
        }

        limitReached = false;

        if (hasNext) {
            currValue += increment;
        } else if (isCycle) {
            currValue = increment > 0
                        ? minValue
                        : maxValue;
        } else {
            limitReached = true;
        }
    }

    synchronized NumberSequence duplicate() {

        NumberSequence copy = new NumberSequence(name, dataType);

        copy.startValue = startValue;
        copy.currValue  = currValue;
        copy.lastValue  = lastValue;
        copy.increment  = increment;
        copy.minValue   = minValue;
        copy.maxValue   = maxValue;
        copy.isCycle    = isCycle;
        copy.isAlways   = isAlways;

        copy.limitReached = limitReached;

        return copy;
    }

    /**
     * A copy for a column that is changed to the type. The limits are changed
     * if they are those of the old type.
     */
    synchronized NumberSequence duplicate(Type type) {

        NumberSequence copy = duplicate();

        copy.dataType = type;

        if (minValue == getDefaultMinOrMax(false)) {
            copy.minValue = copy.getDefaultMinOrMax(false);
        }

        if (maxValue == getDefaultMinOrMax(true)) {
            copy.maxValue = copy.getDefaultMinOrMax(true);
        }

        copy.checkInTypeRange(copy.minValue);
        copy.checkInTypeRange(copy.maxValue);

        // the last value can be the largest one of the smaller type
        if (!limitReached
                && (increment > 0
                    ? currValue > copy.maxValue
                    : currValue < copy.minValue)) {
            copy.currValue    -= increment;
            copy.limitReached = true;
        }

        copy.checkValues(false);

        return copy;
    }

    /**
     * Changes the options to those of a copy made when the statement was
     * compiled. The present value is kept unless the statement sets it, as
     * other sessions can use the sequence before the statement is executed.
     */
    synchronized void alter(NumberSequence settings, boolean isLog) {

        NumberSequence copy = settings.duplicate();

        if (!settings.isRestarted) {
            copy.currValue    = currValue;
            copy.lastValue    = lastValue;
            copy.limitReached = limitReached;

            copy.checkValues(isLog);
        }

        startValue   = copy.startValue;
        currValue    = copy.currValue;
        lastValue    = copy.lastValue;
        increment    = copy.increment;
        minValue     = copy.minValue;
        maxValue     = copy.maxValue;
        isCycle      = copy.isCycle;
        limitReached = copy.limitReached;
    }

    /**
     * Moves the sequence after the given value of an identity column. The
     * sequence is not changed by a value outside its limits, as it does not
     * generate it. This is used for the rows inserted by a user and for the
     * rows read from the log or the source of a text table, with the same
     * result.
     */
    synchronized void update(Number number) {

        if (number instanceof BigDecimal
                && NumberType.compareToLongLimits((BigDecimal) number) != 0) {
            return;
        }

        long value = number.longValue();

        if (limitReached || value < minValue || value > maxValue) {
            return;
        }

        // to the last value of the sequence that is not after the given value
        if (increment > 0) {
            if (value < currValue) {
                return;
            }

            currValue = value
                        - Long.remainderUnsigned(value - currValue, increment);
        } else {
            if (increment == 0 || value > currValue) {
                return;
            }

            currValue = value
                        + Long.remainderUnsigned(currValue - value, -increment);
        }

        moveToNextValue();
    }

    synchronized Number getValueObject() {

        long   value = getValue();
        Number result;

        switch (dataType.typeCode) {

            default :
            case Types.SQL_SMALLINT :
            case Types.SQL_INTEGER :
                result = Integer.valueOf((int) value);
                break;

            case Types.SQL_BIGINT :
                result = Long.valueOf(value);
                break;

            case Types.SQL_NUMERIC :
            case Types.SQL_DECIMAL :
                result = BigDecimal.valueOf(value);
                break;
        }

        return result;
    }

    /**
     * principal getter for the next sequence value
     */
    synchronized public long getValue() {

        if (limitReached) {
            throw Error.error(ErrorCode.X_2200H);
        }

        long result = currValue;

        moveToNextValue();

        return result;
    }

    /**
     * reset to start value
     */
    synchronized void reset() {

        // no change if called before getValue() or called twice
        lastValue    = currValue = startValue;
        limitReached = false;
        isRestarted  = true;
    }

    /**
     * get next value without incrementing, null when there is no next value
     */
    synchronized public Long peek() {
        return limitReached
               ? null
               : Long.valueOf(currValue);
    }

    /**
     * reset the wasUsed flag
     */
    synchronized boolean resetWasUsed() {

        boolean result = lastValue != currValue;

        lastValue = currValue;

        return result;
    }

    /**
     * reset to new initial value
     */
    synchronized public void reset(long value) {

        if (value < minValue || value > maxValue) {
            throw Error.error(ErrorCode.X_42597);
        }

        startValue   = currValue = lastValue = value;
        limitReached = false;
    }
}
