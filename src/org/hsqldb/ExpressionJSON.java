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

import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.lib.HsqlArrayList;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.lib.StringConverter;
import org.hsqldb.types.BlobData;
import org.hsqldb.types.ClobData;
import org.hsqldb.types.RowType;
import org.hsqldb.types.Type;

/**
 * JSON functions
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.5
 * @since 2.7.0
 */
public interface ExpressionJSON {

    /**
     * Base of the functions. A value that is the result of another JSON
     * function or has FORMAT JSON is included as it is.
     */
    abstract class ExpressionJSONFunction extends Expression {

        final boolean nullOnNull;

        ExpressionJSONFunction(boolean nullOnNull, Type dataType) {

            super(OpTypes.JSON_FUNCTION);

            this.nullOnNull = nullOnNull;
            this.dataType   = dataType == null
                              ? Type.SQL_VARCHAR_LONG
                              : dataType;
        }

        public void resolveTypes(Session session, Expression parent) {

            for (int i = 0; i < nodes.length; i++) {
                nodes[i].resolveTypes(session, this);

                if (nodes[i].dataType == null
                        && nodes[i].opType == OpTypes.VALUE) {
                    nodes[i].dataType = Type.SQL_VARCHAR_DEFAULT;
                }
            }
        }

        boolean equals(Expression other) {
            return other != null
                   && getClass() == other.getClass()
                   && super.equals(other)
                   && nullOnNull == ((ExpressionJSONFunction) other).nullOnNull;
        }

        static boolean isJSON(Expression e) {
            return e.opType == OpTypes.JSON_FUNCTION;
        }

        /**
         * Appends the JSON value.
         */
        static void append(
                Session session,
                StringBuilder sb,
                Object value,
                Type type,
                boolean isJSON) {

            if (value == null) {
                sb.append("null");
            } else if (isJSON) {
                sb.append(toString(session, value, type));
            } else if (type.isArrayType()) {
                appendArray(session, sb, (Object[]) value, type, false, true);
            } else if (type.isRowType()) {
                Object[] data  = (Object[]) value;
                Type[]   types = ((RowType) type).getTypesArray();

                sb.append('[');

                for (int i = 0; i < data.length; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }

                    append(session, sb, data[i], types[i], false);
                }

                sb.append(']');
            } else if (type.isLobType()) {
                StringConverter.toJSONString(
                    toString(session, value, type),
                    sb);
            } else {
                type.convertToJSON(value, sb);
            }
        }

        static void appendArray(
                Session session,
                StringBuilder sb,
                Object[] values,
                Type arrayType,
                boolean isJSON,
                boolean nullOnNull) {

            Type    type  = arrayType.collectionBaseType();
            boolean added = false;

            sb.append('[');

            for (int i = 0; i < values.length; i++) {
                if (values[i] == null && !nullOnNull) {
                    continue;
                }

                if (added) {
                    sb.append(',');
                }

                append(session, sb, values[i], type, isJSON);

                added = true;
            }

            sb.append(']');
        }

        static String toString(Session session, Object value, Type type) {

            if (value instanceof ClobData) {
                ClobData clob = (ClobData) value;

                return clob.getSubString(
                    session,
                    0,
                    (int) clob.length(session));
            }

            if (value instanceof BlobData && type.isLobType()) {
                BlobData blob = (BlobData) value;

                return StringConverter.byteArrayToHexString(
                    blob.getBytes(session, 0, (int) blob.length(session)));
            }

            return type.convertToString(value);
        }

        /**
         * Appends a member of an object.
         */
        void appendMember(
                Session session,
                StringBuilder sb,
                OrderedHashSet<String> keySet,
                String key,
                Object value,
                Type valueType,
                boolean isJSON) {

            if (keySet != null && !keySet.add(key)) {
                throw Error.error(ErrorCode.X_23505);
            }

            if (value == null && !nullOnNull) {
                return;
            }

            if (sb.length() > 1) {
                sb.append(',');
            }

            StringConverter.toJSONString(key, sb);
            sb.append(':');
            append(session, sb, value, valueType, isJSON);
        }

        /**
         * Returns the optional clauses. The clause for unique keys is null for
         * arrays.
         */
        String getClausesSQL(Boolean uniqueKeys) {

            StringBuilder sb = new StringBuilder();

            sb.append(' ')
              .append(nullOnNull
                      ? Tokens.T_NULL
                      : Tokens.T_ABSENT)
              .append(' ')
              .append(Tokens.T_ON)
              .append(' ')
              .append(Tokens.T_NULL);

            if (Boolean.TRUE.equals(uniqueKeys)) {
                sb.append(' ')
                  .append(Tokens.T_WITH)
                  .append(' ')
                  .append(Tokens.T_UNIQUE)
                  .append(' ')
                  .append(Tokens.T_KEYS);
            }

            if (dataType != Type.SQL_VARCHAR_LONG) {
                sb.append(' ')
                  .append(Tokens.T_RETURNING)
                  .append(' ')
                  .append(dataType.getColumnTypeDefinition());
            }

            return sb.toString();
        }

        Object getResult(Session session, StringBuilder sb) {

            if (sb.length() > dataType.precision) {
                throw Error.error(ErrorCode.X_22001);
            }

            return dataType.isLobType()
                   ? dataType.convertToType(
                       session,
                       sb.toString(),
                       Type.SQL_VARCHAR_LONG)
                   : sb.toString();
        }
    }

    class ExpressionJSONWrapper extends Expression {

        public ExpressionJSONWrapper(Expression expr) {
            super(OpTypes.JSON_FUNCTION);

            nodes = new Expression[]{ expr };
        }

        public void resolveTypes(Session session, Expression parent) {
            nodes[LEFT].resolveTypes(session, this);

            dataType = nodes[LEFT].dataType;
        }

        boolean equals(Expression other) {
            return other instanceof ExpressionJSONWrapper
                   && super.equals(other);
        }

        public Object getValue(Session session) {
            return nodes[LEFT].getValue(session);
        }

        public String getSQL() {
            return nodes[LEFT].getSQL() + ' ' + Tokens.T_FORMAT + ' '
                   + Tokens.T_JSON;
        }

        public String describe(Session session, int blanks) {
            return nodes[LEFT].getSQL();
        }
    }

    class ExpressionJSONArrayFromQuery extends ExpressionJSONFunction {

        final boolean isJSON;

        public ExpressionJSONArrayFromQuery(
                Expression expressionQuery,
                boolean isJSON,
                boolean nullOnNull,
                Type dataType) {

            super(nullOnNull, dataType);

            this.isJSON = isJSON;
            nodes       = new Expression[]{ expressionQuery };
        }

        boolean equals(Expression other) {
            return super.equals(other)
                   && isJSON == ((ExpressionJSONArrayFromQuery) other).isJSON;
        }

        public Object getValue(Session session) {

            StringBuilder sb     = new StringBuilder();
            Object[]      values = (Object[]) nodes[LEFT].getValue(session);

            appendArray(
                session,
                sb,
                values,
                nodes[LEFT].dataType,
                isJSON,
                nullOnNull);

            return getResult(session, sb);
        }

        public String getSQL() {
            return Tokens.T_JSON_ARRAY + "()";
        }

        public String describe(Session session, int blanks) {
            return Tokens.T_JSON_ARRAY + "()";
        }
    }

    class ExpressionJSONArrayFromValues extends ExpressionJSONFunction {

        final boolean[] isJSON;

        public ExpressionJSONArrayFromValues(
                HsqlArrayList<Expression> expressionList,
                boolean nullOnNull,
                Type dataType) {

            super(nullOnNull, dataType);

            nodes  = new Expression[expressionList.size()];
            isJSON = new boolean[nodes.length];

            expressionList.toArray(nodes);

            for (int i = 0; i < nodes.length; i++) {
                isJSON[i] = isJSON(nodes[i]);
            }
        }

        public Object getValue(Session session) {

            StringBuilder sb = new StringBuilder();

            sb.append('[');

            for (int i = 0; i < nodes.length; i++) {
                Object value = nodes[i].getValue(session);

                if (value == null && !nullOnNull) {
                    continue;
                }

                if (sb.length() > 1) {
                    sb.append(',');
                }

                append(session, sb, value, nodes[i].dataType, isJSON[i]);
            }

            sb.append(']');

            return getResult(session, sb);
        }

        public String getSQL() {

            StringBuilder sb = new StringBuilder(64);

            sb.append(Tokens.T_JSON_ARRAY).append('(');

            for (int i = 0; i < nodes.length; i++) {
                if (i > 0) {
                    sb.append(',');
                }

                sb.append(nodes[i].getSQL());
            }

            sb.append(getClausesSQL(null)).append(')');

            return sb.toString();
        }

        public String describe(Session session, int blanks) {
            return Tokens.T_JSON_ARRAY + "()";
        }
    }

    class ExpressionJSONArrayAgg extends ExpressionJSONFunction {

        final boolean isValueJSON;

        public ExpressionJSONArrayAgg(
                ExpressionArrayAggregate valuesAgg,
                boolean nullOnNull,
                Type dataType) {

            super(nullOnNull, dataType);

            this.isValueJSON = valuesAgg.exprOpType == OpTypes.JSON_FUNCTION;
            nodes            = new Expression[]{ valuesAgg };
        }

        public Object getValue(Session session) {

            StringBuilder sb     = new StringBuilder();
            Object[]      values = (Object[]) nodes[LEFT].getValue(session);

            // no rows
            if (values == null) {
                return null;
            }

            appendArray(
                session,
                sb,
                values,
                nodes[LEFT].dataType,
                isValueJSON,
                nullOnNull);

            return getResult(session, sb);
        }

        public String getSQL() {
            return Tokens.T_JSON_ARRAYAGG + "()";
        }

        public String describe(Session session, int blanks) {
            return Tokens.T_JSON_ARRAYAGG + "()";
        }
    }

    class ExpressionJSONObject extends ExpressionJSONFunction {

        final boolean   uniqueKeys;
        final boolean[] isJSON;

        public ExpressionJSONObject(
                HsqlArrayList<Expression> expressionList,
                boolean nullOnNull,
                boolean uniqueKeys,
                Type dataType) {

            super(nullOnNull, dataType);

            this.uniqueKeys = uniqueKeys;
            nodes           = new Expression[expressionList.size()];
            isJSON          = new boolean[nodes.length / 2];

            expressionList.toArray(nodes);

            for (int i = 0; i < isJSON.length; i++) {
                isJSON[i] = isJSON(nodes[i * 2 + 1]);
            }
        }

        boolean equals(Expression other) {
            return super.equals(other)
                   && uniqueKeys == ((ExpressionJSONObject) other).uniqueKeys;
        }

        public Object getValue(Session session) {

            StringBuilder          sb     = new StringBuilder();
            OrderedHashSet<String> keySet = uniqueKeys
                                            ? new OrderedHashSet<>()
                                            : null;

            sb.append('{');

            for (int i = 0; i < nodes.length; i += 2) {
                Object name  = nodes[i].getValue(session);
                Object value = nodes[i + 1].getValue(session);

                if (name == null) {
                    throw Error.error(ErrorCode.X_22004);
                }

                appendMember(
                    session,
                    sb,
                    keySet,
                    toString(session, name, nodes[i].dataType),
                    value,
                    nodes[i + 1].dataType,
                    isJSON[i / 2]);
            }

            sb.append('}');

            return getResult(session, sb);
        }

        public String getSQL() {

            StringBuilder sb = new StringBuilder(64);

            sb.append(Tokens.T_JSON_OBJECT).append('(');

            for (int i = 0; i < nodes.length; i += 2) {
                if (i > 0) {
                    sb.append(',');
                }

                sb.append(nodes[i].getSQL())
                  .append(':')
                  .append(nodes[i + 1].getSQL());
            }

            sb.append(getClausesSQL(uniqueKeys)).append(')');

            return sb.toString();
        }

        public String describe(Session session, int blanks) {
            return Tokens.T_JSON_OBJECT + "()";
        }
    }

    class ExpressionJSONObjectAgg extends ExpressionJSONFunction {

        final boolean uniqueKeys;
        final boolean isValueJSON;

        public ExpressionJSONObjectAgg(
                ExpressionArrayAggregate namesAgg,
                ExpressionArrayAggregate valuesAgg,
                boolean nullOnNull,
                boolean uniqueKeys,
                Type dataType) {

            super(nullOnNull, dataType);

            this.uniqueKeys  = uniqueKeys;
            this.isValueJSON = valuesAgg.exprOpType == OpTypes.JSON_FUNCTION;
            nodes            = new Expression[]{ namesAgg, valuesAgg };
        }

        boolean equals(Expression other) {
            return super.equals(other)
                   && uniqueKeys
                      == ((ExpressionJSONObjectAgg) other).uniqueKeys;
        }

        public Object getValue(Session session) {

            Object[] names  = (Object[]) nodes[LEFT].getValue(session);
            Object[] values = (Object[]) nodes[RIGHT].getValue(session);

            // no rows
            if (names == null) {
                return null;
            }

            Type                   nameType =
                nodes[LEFT].dataType.collectionBaseType();
            Type                   valueType =
                nodes[RIGHT].dataType.collectionBaseType();
            OrderedHashSet<String> keySet    = uniqueKeys
                                               ? new OrderedHashSet<>()
                                               : null;
            StringBuilder          sb        = new StringBuilder();

            sb.append('{');

            for (int i = 0; i < names.length; i++) {
                if (names[i] == null) {
                    continue;
                }

                appendMember(
                    session,
                    sb,
                    keySet,
                    toString(session, names[i], nameType),
                    values[i],
                    valueType,
                    isValueJSON);
            }

            sb.append('}');

            return getResult(session, sb);
        }

        public String getSQL() {
            return Tokens.T_JSON_OBJECTAGG + "()";
        }

        public String describe(Session session, int blanks) {
            return Tokens.T_JSON_OBJECTAGG + "()";
        }
    }
}
