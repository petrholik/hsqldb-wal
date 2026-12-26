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


package org.hsqldb.types;

import org.hsqldb.SessionInterface;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.lib.ArrayUtil;

import java.text.ParsePosition;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;

import java.util.Arrays;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Parses and formats date time objects with the given pattern.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.4
 * @since 2.7.3
 */
public class DateFormat {
    //J-

    private static final char[][] dateTokens     = {
            { 'R', 'R', 'R', 'R' }, { 'I', 'Y', 'Y', 'Y' }, { 'Y', 'Y', 'Y', 'Y' },
            { 'I', 'Y' }, { 'Y', 'Y' },
            { 'B', 'C' }, { 'B', '.', 'C', '.' }, { 'A', 'D' }, { 'A', '.', 'D', '.' },
            { 'M', 'O', 'N' }, { 'M', 'O', 'N', 'T', 'H' },
            { 'M', 'M' },
            { 'D', 'A', 'Y' }, { 'D', 'Y' }, { 'D' },
            { 'W' }, { 'I', 'W' }, { 'D', 'D' }, { 'D', 'D', 'D' },
            { 'H', 'H', '2', '4' }, { 'H', 'H', '1', '2' }, { 'H', 'H' },
            { 'M', 'I' }, { 'S', 'S' },
            { 'A', 'M' }, { 'P', 'M' }, { 'A', '.', 'M', '.' }, { 'P', '.', 'M', '.' },
            { 'F', 'F', '1' }, { 'F', 'F', '2' },  { 'F', 'F', '3' }, { 'F', 'F', '4' },  { 'F', 'F', '5' }, { 'F', 'F', '6' },   { 'F', 'F', '7' }, { 'F', 'F', '8' }, { 'F', 'F', '9' },
            { 'F', 'F' },
            { 'T', 'Z' }, { 'T', 'Z', 'H' }, { 'T', 'Z', 'H', ':', 'T', 'Z', 'M' }, { 'T', 'Z', 'H', 'T', 'Z', 'M' },
    };

    private static final String[] javaDateTokens = {
            "uuuu", "YYYY", "uuuu",
            "YY", "uu",
            "G", "G", "G", "G",
            "MMM", "MMMM",
            "MM",
            "EEEE", "EE", "F",
            "W", "ww", "dd", "D",
            "HH", "KK", "HH",
            "mm", "ss",
            "a", "a", "a", "a",
            "[S]", "[SS]", "[SSS]", "[SSSS]", "[SSSSS]", "[SSSSSS]", "[SSSSSSS]", "[SSSSSSSS]", "[SSSSSSSSS]",
            "SSSSSS",
            "xxxxx", "x", "xxx", "xx"
    };

    private static final char[] fixedFraction = { 'F', 'F' };
    private static final String variableFraction = "[[SSSSSSSSS][SSSSSSSS][SSSSSSS][SSSSSS][SSSSS][SSSS][SSS][SS][S]]";


    //J+

    /**
     * With the weeks of Locale.UK, which start on Monday. The region is used
     * by Java 10 and later.
     */
    private static final Locale shortMonthLocale =
        new Locale.Builder().setLocale(Locale.US)
                            .setUnicodeLocaleKeyword("rg", "gbzzzz")
                            .build();

    /** seconds of 1582-10-15, the first day of the Gregorian calendar */
    private static final long gregorianSeconds = -12219292800L;

    /** seconds of 1583-01-01, the first year with all the days */
    private static final long gregorianYearSeconds = -12212553600L;

    public static DateTimeFormatter toFormatter(String pattern, boolean parse) {
        return toFormatter(pattern, parse, true);
    }

    /**
     * Returns the formatter for a format.
     *
     * @param pattern the format
     * @param parse false for formatting
     * @param strict false for the definitions of a database that may have been
     *   created by an older version, which ignored incomplete elements
     */
    public static DateTimeFormatter toFormatter(
            String pattern,
            boolean parse,
            boolean strict) {

        try {
            String MMM         = "MMM";
            Locale locale      = Locale.UK;
            String javaPattern = toJavaDatePattern(
                pattern,
                parse,
                strict);
            int    monthPos    = javaPattern.indexOf(MMM);

            // workaround for JDK 17 and later, Locale.UK uses Sept instead of Sep for September
            if (monthPos >= 0
                    && (monthPos + MMM.length() == javaPattern.length()
                        || javaPattern.charAt(monthPos + MMM.length())
                           != 'M')) {
                locale = shortMonthLocale;
            }

            DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder();

            builder.parseCaseInsensitive();
            builder.parseLenient();
            builder.appendPattern(javaPattern);

            DateTimeFormatter dtf = builder.toFormatter(locale);

            return dtf;
        } catch (Exception e) {
            throw Error.error(e, ErrorCode.X_22007, e.toString());
        }
    }

    /**
     * Converts a formatted string. A string without a time zone is a time in
     * the time zone of the session.
     */
    public static TimestampData toDate(
            SessionInterface session,
            DateTimeType dataType,
            String string,
            DateTimeFormatter formatter) {

        long    seconds;
        int     nanos   = 0;
        int     zone    = 0;
        boolean hasZone = false;

        try {
            ParsePosition    ppos = new ParsePosition(0);
            TemporalAccessor ta   = formatter.parse(string, ppos);

            checkDayOfMonth(
                ta,
                formatter.parseUnresolved(string, new ParsePosition(0)));

            switch (dataType.typeCode) {

                case Types.SQL_TIMESTAMP_WITH_TIME_ZONE :
                    if (ta.isSupported(ChronoField.OFFSET_SECONDS)) {
                        OffsetDateTime odt = OffsetDateTime.from(ta);

                        zone    = odt.getOffset().getTotalSeconds();
                        seconds = getSeconds(odt.toLocalDateTime()) - zone;
                        nanos   = odt.getNano();
                        hasZone = true;
                        break;
                    }

                // fall through
                case Types.SQL_TIMESTAMP :
                    if (ta.isSupported(ChronoField.SECOND_OF_MINUTE)) {
                        LocalDateTime ldt = LocalDateTime.from(ta);

                        seconds = getSeconds(ldt);
                        nanos   = ldt.getNano();
                        break;
                    }

                // fall through
                case Types.DATE :
                    LocalDate ld = LocalDate.from(ta);

                    seconds = getSeconds(ld.atStartOfDay());
                    break;

                default :
                    throw Error.error(ErrorCode.X_42561);
            }

            nanos = DTIType.normaliseFraction(nanos, dataType.scale);

            TimestampData value = new TimestampData(seconds, nanos, zone);

            if (dataType.isDateTimeTypeWithZone() && !hasZone) {
                value = (TimestampData) dataType.convertToType(
                    session,
                    value,
                    Type.SQL_TIMESTAMP);
            }

            return value;
        } catch (Exception e) {
            throw Error.error(e, ErrorCode.X_22007, e.toString());
        }
    }

    /**
     * Converts a formatted string to a TIME or TIME WITH TIME ZONE. A string
     * without a time zone is a time in the time zone of the session.
     */
    public static TimeData toTime(
            SessionInterface session,
            DateTimeType dataType,
            String string,
            DateTimeFormatter formatter) {

        try {
            TemporalAccessor ta = formatter.parse(string, new ParsePosition(0));
            LocalTime        lt = LocalTime.from(ta);

            // hour 24 is the start of the next day
            if (!ta.query(DateTimeFormatter.parsedExcessDays()).isZero()) {
                throw Error.error(ErrorCode.X_22007);
            }

            int nanos = DTIType.normaliseFraction(
                lt.getNano(),
                dataType.scale);

            if (dataType.isDateTimeTypeWithZone()) {
                if (ta.isSupported(ChronoField.OFFSET_SECONDS)) {
                    int zone = ta.get(ChronoField.OFFSET_SECONDS);

                    return new TimeData(
                        lt.toSecondOfDay() - zone,
                        nanos,
                        zone);
                }

                return (TimeData) dataType.convertToType(
                    session,
                    new TimeData(lt.toSecondOfDay(), nanos),
                    Type.SQL_TIME_MAX);
            }

            return new TimeData(lt.toSecondOfDay(), nanos);
        } catch (Exception e) {
            throw Error.error(e, ErrorCode.X_22007, e.toString());
        }
    }

    /**
     * The formatter returns the last day of the month for the 30 February or
     * the 31 April. Hour 24 of a day is the start of the next day.
     */
    private static void checkDayOfMonth(
            TemporalAccessor ta,
            TemporalAccessor fields) {

        if (fields == null || !fields.isSupported(ChronoField.DAY_OF_MONTH)) {
            return;
        }

        LocalDate date = LocalDate.from(ta);
        long      day  = fields.getLong(ChronoField.DAY_OF_MONTH);

        if (day != date.getDayOfMonth()
                && day != date.minusDays(1).getDayOfMonth()) {
            throw Error.error(ErrorCode.X_22007);
        }
    }

    /**
     * The dates before 1582-10-15 are those of the Julian calendar, as in the
     * literals, while java.time has the Gregorian calendar for all dates.
     */
    private static long getSeconds(LocalDateTime ldt) {

        long seconds = ldt.toEpochSecond(ZoneOffset.UTC);

        if (seconds >= gregorianSeconds) {
            return seconds;
        }

        Calendar calendar = new GregorianCalendar(
            TimeZone.getTimeZone("GMT"));

        // the days between the two calendars are refused, the years before the
        // year 1 are refused by the caller
        calendar.setLenient(ldt.getYear() < 1);
        DateTimeType.setDateTimeComponents(calendar, ldt);

        return calendar.getTimeInMillis() / DTIType.millisInSecond;
    }

    public static TimestampData toDate(
            SessionInterface session,
            DateTimeType dataType,
            String string,
            String pattern) {
        DateTimeFormatter dtf = toFormatter(pattern, true);

        return toDate(session, dataType, string, dtf);
    }

    public static String toFormattedDate(
            DateTimeType dataType,
            Object dateTime,
            DateTimeFormatter formatter) {

        try {
            TemporalAccessor dt;

            switch (dataType.typeCode) {

                case Types.DATE :
                case Types.SQL_TIMESTAMP :
                case Types.SQL_TIMESTAMP_WITH_TIME_ZONE :
                    TimestampData ts = (TimestampData) dateTime;
                    LocalDateTime ldt = LocalDateTime.ofEpochSecond(
                        ts.seconds + ts.zone,
                        ts.nanos,
                        ZoneOffset.UTC);

                    if (dataType.typeCode
                            == Types.SQL_TIMESTAMP_WITH_TIME_ZONE) {
                        dt = OffsetDateTime.of(
                            ldt,
                            ZoneOffset.ofTotalSeconds(ts.zone));
                    } else {
                        dt = ldt;
                    }

                    if (ts.seconds + ts.zone < gregorianYearSeconds) {
                        dt = new CalendarDate(dt, ts.seconds + ts.zone);
                    }

                    break;

                case Types.SQL_TIME :
                case Types.SQL_TIME_WITH_TIME_ZONE :
                    TimeData ti = (TimeData) dateTime;

                    // the time in the zone may be on another day than in UTC
                    LocalTime lt = LocalTime.ofSecondOfDay(
                        Math.floorMod(ti.seconds + ti.zone, 24 * 60 * 60))
                                            .withNano(ti.nanos);

                    if (dataType.typeCode == Types.SQL_TIME_WITH_TIME_ZONE) {
                        dt = OffsetTime.of(
                            lt,
                            ZoneOffset.ofTotalSeconds(ti.zone));
                    } else {
                        dt = lt;
                    }

                    break;

                default :
                    throw Error.error(ErrorCode.X_42561);
            }

            String result = formatter.format(dt);

            return result;
        } catch (Exception e) {
            throw Error.error(e, ErrorCode.X_22007, e.toString());
        }
    }

    public static String toFormattedDate(
            DateTimeType dataType,
            Object dateTime,
            String pattern) {
        DateTimeFormatter dtf = toFormatter(pattern, false);

        return toFormattedDate(dataType, dateTime, dtf);
    }

    /** Indicates end-of-input */
    private static final char   e          = 0xffff;
    private static final String javaPrefix = "JAVA:";

    /**
     * Converts the given format into a pattern accepted by {@code java.time.DateTimeFormatter}
     *
     * @param format date format
     * @param parse false for formatting
     */
    public static String toJavaDatePattern(String format, boolean parse) {
        return toJavaDatePattern(format, parse, true);
    }

    private static String toJavaDatePattern(
            String format,
            boolean parse,
            boolean strict) {

        int           len = format.length();
        char          ch;
        StringBuilder sb        = new StringBuilder(len);
        Tokenizer     tokenizer = new Tokenizer();

        if (format.startsWith(javaPrefix)) {
            return format.substring(javaPrefix.length());
        }

        for (int i = 0; i <= len; i++) {
            ch = (i == len)
                 ? e
                 : format.charAt(i);

            if (tokenizer.isInQuotes()) {
                if (tokenizer.isQuoteChar(ch)) {
                    ch = '\'';
                } else if (ch == '\'') {

                    // double the single quote
                    sb.append(ch);
                }

                sb.append(ch);
                continue;
            }

            if (!tokenizer.next(ch, i)) {
                if (tokenizer.consumed) {
                    int    index = tokenizer.getLastMatch();
                    String s     = javaDateTokens[index];

                    if (Arrays.equals(dateTokens[index], fixedFraction)) {
                        if (parse) {
                            s = variableFraction;
                        }
                    }

                    sb.append(s);

                    i = tokenizer.matchOffset;
                } else if (tokenizer.length() > 0 && strict) {

                    // the first letters of an element are not an element
                    throw Error.error(
                        ErrorCode.X_22007,
                        format.substring(i - tokenizer.length()));
                } else {
                    if (tokenizer.isQuoteChar(ch)) {
                        ch = '\'';

                        sb.append(ch);
                    } else if (tokenizer.isLiteral(ch)) {
                        sb.append(ch);
                    } else if (ch == e) {

                        //
                    } else {
                        throw Error.error(
                            ErrorCode.X_22007,
                            format.substring(i));
                    }
                }

                tokenizer.reset();
            }
        }

        if (tokenizer.isInQuotes()) {
            throw Error.error(ErrorCode.X_22007);
        }

        String javaPattern = sb.toString();

        return javaPattern;
    }

    /**
     * This class can match 64 tokens at maximum.
     */
    static class Tokenizer {

        private int     lastMatched;
        private int     matchOffset;
        private int     offset;
        private long    state;
        private boolean consumed;
        private boolean isInQuotes;
        private boolean matched;

        //
        private final char     quoteChar;
        private final char[]   literalChars;
        private static char[]  defaultLiterals = new char[] {
            ' ', ',', '-', '.', '/', ':', ';'
        };
        private final char[][] tokens;

        public Tokenizer() {

            quoteChar    = '\"';
            literalChars = defaultLiterals;
            tokens       = dateTokens;

            reset();
        }

        /**
         * Resets for next reuse.
         */
        public void reset() {

            lastMatched = -1;
            offset      = -1;
            state       = 0;
            consumed    = false;
            matched     = false;
        }

        /**
         * Returns the length of a token to match.
         */
        public int length() {
            return offset;
        }

        /**
         * Returns an index of the last matched token.
         */
        public int getLastMatch() {
            return lastMatched;
        }

        /**
         * Indicates whether the last character has been consumed by the matcher.
         */
        public boolean isConsumed() {
            return consumed;
        }

        /**
         * Indicates whether the last character has been matched by the matcher.
         */
        public boolean wasMatched() {
            return matched;
        }

        /**
         * Indicates if tokenizing a quoted string
         */
        public boolean isInQuotes() {
            return isInQuotes;
        }

        /**
         * returns true if character is the quote char and sets state
         */
        public boolean isQuoteChar(char ch) {

            if (quoteChar == ch) {
                isInQuotes = !isInQuotes;

                return true;
            }

            return false;
        }

        /**
         * Returns true if ch is in the list of literals
         */
        public boolean isLiteral(char ch) {
            return ArrayUtil.isInSortedArray(ch, literalChars);
        }

        /**
         * Checks whether the specified bit is not set.
         *
         * @param bit numbered from high bit
         */
        private boolean isZeroBit(int bit) {
            return (state & (1L << bit)) == 0;
        }

        /**
         * Sets the specified bit.
         * @param bit numbered from high bit
         */
        private void setBit(int bit) {
            state |= (1L << bit);
        }

        /**
         * Matches the specified character against tokens.
         *
         * @param ch character
         * @param position in the string
         */
        public boolean next(char ch, int position) {

            int index = ++offset;
            int len   = offset + 1;
            int left  = 0;

            matched = false;

            for (int i = tokens.length; --i >= 0; ) {
                if (isZeroBit(i)) {
                    if (tokens[i][index] == Character.toUpperCase(ch)) {
                        if (tokens[i].length == len) {
                            setBit(i);

                            lastMatched = i;
                            consumed    = true;
                            matched     = true;
                            matchOffset = position;
                        } else {
                            ++left;
                        }
                    } else {
                        setBit(i);
                    }
                }
            }

            return left > 0;
        }
    }

    /**
     * Has the fields of a date before the year 1583, with the Julian calendar
     * before 1582-10-15. The day of the week and the time are the same in both
     * calendars.
     */
    private static class CalendarDate implements TemporalAccessor {

        private final TemporalAccessor base;
        private final Calendar         calendar;

        CalendarDate(TemporalAccessor base, long seconds) {

            this.base     = base;
            this.calendar = new GregorianCalendar(TimeZone.getTimeZone("GMT"));

            // ISO weeks
            calendar.setFirstDayOfWeek(Calendar.MONDAY);
            calendar.setMinimalDaysInFirstWeek(4);
            calendar.setTimeInMillis(seconds * DTIType.millisInSecond);
        }

        public boolean isSupported(TemporalField field) {
            return base.isSupported(field);
        }

        public long getLong(TemporalField field) {

            if (field.getBaseUnit() == IsoFields.WEEK_BASED_YEARS) {
                return calendar.getWeekYear();
            }

            if (field.getBaseUnit() == ChronoUnit.WEEKS
                    && field.getRangeUnit() == IsoFields.WEEK_BASED_YEARS) {
                return calendar.get(Calendar.WEEK_OF_YEAR);
            }

            if (!(field instanceof ChronoField)) {
                return field.getFrom(this);
            }

            switch ((ChronoField) field) {

                case YEAR :
                case YEAR_OF_ERA :
                    return calendar.get(Calendar.YEAR);

                case MONTH_OF_YEAR :
                    return calendar.get(Calendar.MONTH) + 1;

                case DAY_OF_MONTH :
                    return calendar.get(Calendar.DAY_OF_MONTH);

                case DAY_OF_YEAR :
                    return calendar.get(Calendar.DAY_OF_YEAR);

                default :
                    return base.getLong(field);
            }
        }
    }
}
