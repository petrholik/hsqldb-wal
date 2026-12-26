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
package org.hsqldb;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * A strict parser of JSON (RFC 8259) for the tests. An array is a List and an
 * object is a Members list, which keeps the order and the repeated keys.
 */
final class JsonParser {

    static final class Members {

        final List<String> keys   = new ArrayList<>();
        final List<Object> values = new ArrayList<>();

        public boolean equals(Object other) {
            return other instanceof Members
                   && keys.equals(((Members) other).keys)
                   && values.equals(((Members) other).values);
        }

        public int hashCode() {
            return keys.hashCode();
        }

        public String toString() {
            return keys + "=" + values;
        }
    }

    private final String text;
    private int          pos;

    private JsonParser(String text) {
        this.text = text;
    }

    static Object parse(String text) {

        JsonParser parser = new JsonParser(text);
        Object     value  = parser.value();

        if (parser.pos != text.length()) {
            throw parser.error();
        }

        return value;
    }

    private IllegalArgumentException error() {
        return new IllegalArgumentException("not JSON at " + pos + ": " + text);
    }

    private char next() {

        if (pos == text.length()) {
            throw error();
        }

        return text.charAt(pos++);
    }

    private boolean readIf(String s) {

        if (text.startsWith(s, pos)) {
            pos += s.length();

            return true;
        }

        return false;
    }

    private Object value() {

        if (readIf("null")) {
            return null;
        }

        if (readIf("true")) {
            return Boolean.TRUE;
        }

        if (readIf("false")) {
            return Boolean.FALSE;
        }

        if (readIf("\"")) {
            return string();
        }

        if (readIf("[")) {
            List<Object> list = new ArrayList<>();

            if (readIf("]")) {
                return list;
            }

            do {
                list.add(value());
            } while (readIf(","));

            if (readIf("]")) {
                return list;
            }

            throw error();
        }

        if (readIf("{")) {
            Members members = new Members();

            if (readIf("}")) {
                return members;
            }

            do {
                if (!readIf("\"")) {
                    throw error();
                }

                members.keys.add(string());

                if (!readIf(":")) {
                    throw error();
                }

                members.values.add(value());
            } while (readIf(","));

            if (readIf("}")) {
                return members;
            }

            throw error();
        }

        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
            "-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][-+]?[0-9]+)?").matcher(text);

        if (m.find(pos) && m.start() == pos) {
            pos = m.end();

            return new BigDecimal(m.group());
        }

        throw error();
    }

    private String string() {

        StringBuilder sb = new StringBuilder();

        while (true) {
            char c = next();

            if (c == '"') {
                return sb.toString();
            }

            if (c < 32) {
                throw error();
            }

            if (Character.isLowSurrogate(c)) {
                throw error();
            }

            if (Character.isHighSurrogate(c)) {
                sb.append(c);

                c = next();

                if (!Character.isLowSurrogate(c)) {
                    throw error();
                }
            } else if (c == '\\') {
                c = next();

                int index = "\"\\/bfnrt".indexOf(c);

                if (index >= 0) {
                    c = "\"\\/\b\f\n\r\t".charAt(index);
                } else if (c == 'u') {
                    String hex = "" + next() + next() + next() + next();

                    if (!hex.matches("[0-9a-fA-F]{4}")) {
                        throw error();
                    }

                    c = (char) Integer.parseInt(hex, 16);
                } else {
                    throw error();
                }
            }

            sb.append(c);
        }
    }
}
