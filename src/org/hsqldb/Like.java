/*
 * For work developed by the HSQL Development Group:
 *
 * Copyright (c) 2001-2024, The HSQL Development Group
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
 *
 *
 *
 * For work originally developed by the Hypersonic SQL Group:
 *
 * Copyright (c) 1995-2000, The Hypersonic SQL Group.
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
 * Neither the name of the Hypersonic SQL Group nor the names of its
 * contributors may be used to endorse or promote products derived from this
 * software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE HYPERSONIC SQL GROUP,
 * OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 *
 * This software consists of voluntary contributions made by many individuals
 * on behalf of the Hypersonic SQL Group.
 */


package org.hsqldb;

import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.lib.StringUtil;
import org.hsqldb.types.BinaryData;
import org.hsqldb.types.BlobData;
import org.hsqldb.types.ClobData;
import org.hsqldb.types.Collation;
import org.hsqldb.types.LobData;

/**
 * Reusable object for processing LIKE queries.
 *
 * Rewritten in HSQLDB based on original Hypersonic code.<p>
 *
 * @author Fred Toussi (fredt@users dot sourceforge dot net)
 * @author Thomas Mueller (Hypersonic SQL Group)
 * @version 2.7.3
 * @since 1.6.2
 */

// campbell-burnet@users 20030930 - patch 1.7.2 - optimize into joins if possible
// fredt@users 20031006 - patch 1.7.2 - reuse Like objects for all rows
// fredt@users 1.9.0 - LIKE for binary strings
// fredt@users 1.9.0 - CompareAt() changes for performance suggested by Gary Frost
class Like implements Cloneable {

    private char[]   cLike;
    private int[]    wildCardType;
    private int      iLen;
    private int      iFirstWildCard;
    private boolean  isNull;
    int              escapeChar;
    static final int NORMAL_CHAR     = 0;
    static final int UNDERSCORE_CHAR = 1;
    static final int PERCENT_CHAR    = 2;
    boolean          isVariable      = true;
    boolean          isBinary        = false;

    // for character strings
    Collation collation;

    // the values are padded with spaces to the length of CHAR(n)
    boolean isPadded;

    Like() {}

    /**
     * Returns the characters of a pattern without wild cards
     */
    Object getPattern() {

        if (!isBinary) {
            return String.valueOf(cLike, 0, iLen);
        }

        byte[] bytes = new byte[iLen];

        for (int i = 0; i < iLen; i++) {
            bytes[i] = (byte) cLike[i];
        }

        return new BinaryData(bytes, false);
    }

    Boolean compare(Session session, Object o) {

        if (o == null) {
            return null;
        }

        if (isNull) {
            return null;
        }

        return matches(new Source(session, o, collation));
    }

    /**
     * The characters of a string or the bytes of a binary string. A LOB is
     * read in blocks. The last two are kept, as the characters after a % are
     * compared again from the next position. The case of the characters is
     * folded if there is a collation that ignores it.
     */
    private static final class Source {

        private static final int blockSize = 4096;

        //
        private final SessionInterface session;
        private final Object           data;
        private final Collation        collation;
        private final long             length;
        private String                 chars;
        private String                 otherChars;
        private byte[]                 bytes;
        private byte[]                 otherBytes;
        private long                   start;
        private long                   otherStart;
        private long                   end;
        private long                   otherEnd;

        Source(SessionInterface session, Object data, Collation collation) {

            this.session   = session;
            this.data      = data;
            this.collation = collation;

            if (data instanceof LobData) {
                length = ((LobData) data).length(session);

                if (data instanceof BinaryData) {
                    bytes = ((BinaryData) data).getBytes();
                    end   = length;
                }
            } else {
                chars  = foldCase((String) data);
                length = chars.length();
                end    = length;
            }
        }

        char getChar(long position) {

            if (position < start || position >= end) {
                swapBlocks();

                if (position < start || position >= end) {
                    readBlock(position);
                }
            }

            int index = (int) (position - start);

            return bytes == null
                   ? chars.charAt(index)
                   : (char) bytes[index];
        }

        private String foldCase(String s) {
            return collation == null
                   ? s
                   : collation.foldCase(s);
        }

        private void swapBlocks() {

            String chars = otherChars;
            byte[] bytes = otherBytes;
            long   start = otherStart;
            long   end   = otherEnd;

            otherChars = this.chars;
            otherBytes = this.bytes;
            otherStart = this.start;
            otherEnd   = this.end;
            this.chars = chars;
            this.bytes = bytes;
            this.start = start;
            this.end   = end;
        }

        private void readBlock(long position) {

            int size = (int) Math.min(blockSize, length - position);

            if (data instanceof ClobData) {
                chars = foldCase(
                    ((ClobData) data).getSubString(session, position, size));
            } else {
                bytes = ((BlobData) data).getBytes(session, position, size);
            }

            start = position;
            end   = position + size;
        }
    }

    /**
     * If the characters after a % do not match, only the last % is tried with
     * more characters. Trying the earlier ones again cannot find a match that
     * was not found, but takes a time that grows with each %.
     */
    private boolean matches(Source source) {

        long length          = source.length;
        int  iLen            = this.iLen;
        int  i               = 0;
        long j               = 0;
        int  percentIndex    = -1;
        long percentPosition = 0;

        // CHAR(n) and a pattern without wild cards are compared as with =
        if (isPadded && iFirstWildCard == -1) {
            while (length > 0 && source.getChar(length - 1) == ' ') {
                length--;
            }

            while (iLen > 0 && cLike[iLen - 1] == ' ') {
                iLen--;
            }
        }

        while (j < length) {
            if (i < iLen && wildCardType[i] == PERCENT_CHAR) {
                if (i + 1 == iLen) {
                    return true;
                }

                percentIndex    = i;
                percentPosition = j;

                i++;
            } else if (i < iLen
                       && (wildCardType[i] == UNDERSCORE_CHAR
                           || isEqual(cLike[i], source.getChar(j)))) {
                i++;
                j++;
            } else if (percentIndex >= 0) {
                percentPosition++;

                i = percentIndex + 1;
                j = percentPosition;
            } else {
                return false;
            }
        }

        // the rest of the pattern must match no characters
        while (i < iLen && wildCardType[i] == PERCENT_CHAR) {
            i++;
        }

        return i == iLen;
    }

    private boolean isEqual(char a, char b) {
        return a == b
               || (collation != null && collation.isEqualCharacter(a, b));
    }

    void setPattern(
            Session session,
            Object pattern,
            Object escape,
            boolean hasEscape) {

        isNull = pattern == null;

        if (!hasEscape) {
            escapeChar = -1;
        } else {
            if (escape == null) {
                isNull = true;

                return;
            } else {
                Source source = new Source(session, escape, null);

                if (source.length != 1) {
                    if (isBinary) {
                        throw Error.error(ErrorCode.X_2200D);
                    } else {
                        throw Error.error(ErrorCode.X_22019);
                    }
                }

                escapeChar = source.getChar(0);
            }
        }

        if (isNull) {
            return;
        }

        iLen           = 0;
        iFirstWildCard = -1;

        // the case of the escape character and of the character after it is kept
        Source source = new Source(session, pattern, null);
        Source folded = new Source(session, pattern, collation);
        int    l      = (int) source.length;

        cLike        = new char[l];
        wildCardType = new int[l];

        boolean bEscaping = false,
                bPercent  = false;

        for (int i = 0; i < l; i++) {
            char c = source.getChar(i);

            if (!bEscaping) {
                if (escapeChar == c) {
                    bEscaping = true;
                    continue;
                } else if (c == '_') {
                    wildCardType[iLen] = UNDERSCORE_CHAR;

                    if (iFirstWildCard == -1) {
                        iFirstWildCard = iLen;
                    }
                } else if (c == '%') {
                    if (bPercent) {
                        continue;
                    }

                    bPercent           = true;
                    wildCardType[iLen] = PERCENT_CHAR;

                    if (iFirstWildCard == -1) {
                        iFirstWildCard = iLen;
                    }
                } else {
                    bPercent = false;
                }
            } else {
                if (c == escapeChar || c == '_' || c == '%') {
                    bPercent  = false;
                    bEscaping = false;
                } else {
                    throw Error.error(ErrorCode.X_22025);
                }
            }

            cLike[iLen++] = folded.getChar(i);
        }

        if (bEscaping) {
            throw Error.error(ErrorCode.X_22025);
        }

        for (int i = 0; i < iLen - 1; i++) {
            if ((wildCardType[i] == PERCENT_CHAR)
                    && (wildCardType[i + 1] == UNDERSCORE_CHAR)) {
                wildCardType[i]     = UNDERSCORE_CHAR;
                wildCardType[i + 1] = PERCENT_CHAR;
            }
        }

    }

    boolean isEquivalentToUnknownPredicate() {
        return !isVariable && isNull;
    }

    boolean isEquivalentToEqualsPredicate() {
        return !isVariable && iFirstWildCard == -1;
    }

    boolean isEquivalentToNotNullPredicate() {

        if (isVariable || isNull || iFirstWildCard == -1) {
            return false;
        }

        for (int i = 0; i < wildCardType.length; i++) {
            if (wildCardType[i] != PERCENT_CHAR) {
                return false;
            }
        }

        return true;
    }

    public String describe(Session session) {

        StringBuilder sb = new StringBuilder();

        sb.append(super.toString())
          .append("[\n")
          .append("escapeChar=")
          .append(escapeChar)
          .append('\n')
          .append("isNull=")
          .append(isNull)
          .append('\n')
          .append("isIgnoreCase=")
          .append(collation != null && !collation.isCaseSensitive())
          .append('\n')
          .append("iLen=")
          .append(iLen)
          .append('\n')
          .append("iFirstWildCard=")
          .append(iFirstWildCard)
          .append('\n')
          .append("cLike=");

        if (cLike != null) {
            sb.append(StringUtil.arrayToString(cLike));
        }

        sb.append('\n').append("wildCardType=");

        if (wildCardType != null) {
            sb.append(StringUtil.arrayToString(wildCardType));
        }

        sb.append(']');

        return sb.toString();
    }

    public Like duplicate() {

        try {
            return (Like) super.clone();
        } catch (CloneNotSupportedException ex) {
            throw Error.runtimeError(ErrorCode.U_S0500, "Expression");
        }
    }
}
