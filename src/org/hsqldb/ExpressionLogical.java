/* Copyright (c) 2001-2025, The HSQL Development Group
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
import org.hsqldb.error.HsqlException;
import org.hsqldb.index.Index;
import org.hsqldb.lib.List;
import org.hsqldb.lib.OrderedIntHashSet;
import org.hsqldb.navigator.RowIterator;
import org.hsqldb.persist.PersistentStore;
import org.hsqldb.types.ArrayType;
import org.hsqldb.types.CharacterType;
import org.hsqldb.types.Collation;
import org.hsqldb.types.DTIType;
import org.hsqldb.types.DateTimeType;
import org.hsqldb.types.IntervalType;
import org.hsqldb.types.NumberType;
import org.hsqldb.types.Type;
import org.hsqldb.types.Types;

/**
 * @author Campbell Burnet (campbell-burnet@users dot sourceforge.net)
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.4
 * @since 1.9.0
 */
public class ExpressionLogical extends Expression {

    boolean isQuantified;
    boolean isTerminal;

    // the truth value of IS TRUE or IS FALSE, which is an EQUAL that is not
    // NULL when the tested value is NULL
    private Boolean truthValue;

    /**
     * For LIKE
     */
    ExpressionLogical(int type) {
        super(type);

        dataType = Type.SQL_BOOLEAN;
    }

    /**
     * For boolean constants
     */
    ExpressionLogical(boolean b) {

        super(OpTypes.VALUE);

        dataType  = Type.SQL_BOOLEAN;
        valueData = b
                    ? Boolean.TRUE
                    : Boolean.FALSE;
    }

    /*
     * Create an equality expressions using existing columns and
     * range variables. The expression is fully resolved in constructor.
     */
    ExpressionLogical(
            RangeVariable leftRangeVar,
            int colIndexLeft,
            RangeVariable rightRangeVar,
            int colIndexRight) {

        super(OpTypes.EQUAL);

        ExpressionColumn leftExpression = new ExpressionColumn(
            leftRangeVar,
            colIndexLeft);
        ExpressionColumn rightExpression = new ExpressionColumn(
            rightRangeVar,
            colIndexRight);

        nodes        = new Expression[BINARY];
        nodes[LEFT]  = leftExpression;
        nodes[RIGHT] = rightExpression;

        setEqualityMode();

        dataType = Type.SQL_BOOLEAN;
    }

    /**
     * Creates an equality expression
     */
    ExpressionLogical(Expression left, Expression right) {

        super(OpTypes.EQUAL);

        nodes        = new Expression[BINARY];
        nodes[LEFT]  = left;
        nodes[RIGHT] = right;

        setEqualityMode();

        dataType = Type.SQL_BOOLEAN;
    }

    /**
     * Creates a boolean test, value IS TRUE or value IS FALSE
     */
    ExpressionLogical(Expression value, boolean truthValue) {

        this(value, new ExpressionBoolean(truthValue));

        this.truthValue = Boolean.valueOf(truthValue);
    }

    /**
     * Creates a binary operation expression
     */
    ExpressionLogical(int type, Expression left, Expression right) {

        super(type);

        nodes        = new Expression[BINARY];
        nodes[LEFT]  = left;
        nodes[RIGHT] = right;

        switch (opType) {

            case OpTypes.EQUAL :
            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
            case OpTypes.GREATER :
            case OpTypes.SMALLER :
            case OpTypes.SMALLER_EQUAL :
                setEqualityMode();
                break;

            case OpTypes.NOT_EQUAL :
            case OpTypes.OVERLAPS :
            case OpTypes.RANGE_CONTAINS :
            case OpTypes.RANGE_EQUALS :
            case OpTypes.RANGE_OVERLAPS :
            case OpTypes.RANGE_IMMEDIATELY_PRECEDES :
            case OpTypes.RANGE_IMMEDIATELY_SUCCEEDS :
            case OpTypes.RANGE_PRECEDES :
            case OpTypes.RANGE_SUCCEEDS :
            case OpTypes.NOT_DISTINCT :
            case OpTypes.IN :
            case OpTypes.MATCH_SIMPLE :
            case OpTypes.MATCH_PARTIAL :
            case OpTypes.MATCH_FULL :
            case OpTypes.MATCH_UNIQUE_SIMPLE :
            case OpTypes.MATCH_UNIQUE_PARTIAL :
            case OpTypes.MATCH_UNIQUE_FULL :
            case OpTypes.AND :
            case OpTypes.OR :
                break;

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }

        dataType = Type.SQL_BOOLEAN;
    }

    /**
     * Creates a modified LIKE comparison
     */
    ExpressionLogical(
            int type,
            Expression left,
            Expression right,
            Expression end) {

        super(type);

        nodes        = new Expression[TERNARY];
        nodes[LEFT]  = left;
        nodes[RIGHT] = right;
        nodes[2]     = end;
    }

    /**
     * Creates a unary operation expression
     */
    ExpressionLogical(int type, Expression e) {

        super(type);

        nodes       = new Expression[UNARY];
        nodes[LEFT] = e;

        switch (opType) {

            case OpTypes.UNIQUE :
            case OpTypes.EXISTS :
            case OpTypes.IS_NULL :
            case OpTypes.IS_NOT_NULL :
            case OpTypes.NOT :
                dataType = Type.SQL_BOOLEAN;
                break;

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }

        if (opType == OpTypes.IS_NULL && nodes[LEFT].opType == OpTypes.COLUMN) {
            isSingleColumnNull = true;
        }

        if (opType == OpTypes.NOT && nodes[LEFT].isSingleColumnNull) {
            isSingleColumnNotNull = true;
        }
    }

    /**
     * Creates a column not null expression for check constraints
     */
    ExpressionLogical(ColumnSchema column) {

        super(OpTypes.NOT);

        nodes    = new Expression[UNARY];
        dataType = Type.SQL_BOOLEAN;

        Expression e = new ExpressionColumn(column);

        e           = new ExpressionLogical(OpTypes.IS_NULL, e);
        nodes[LEFT] = e;
    }

    void setEqualityMode() {

        if (nodes[LEFT].opType == OpTypes.COLUMN) {
            nodes[LEFT].nullability = SchemaObject.Nullability.NO_NULLS;

            switch (nodes[RIGHT].opType) {

                case OpTypes.COLUMN :
                    isColumnCondition = true;

                    if (opType == OpTypes.EQUAL) {
                        isColumnEqual = true;
                    }

                    nodes[RIGHT].nullability =
                        SchemaObject.Nullability.NO_NULLS;
                    break;

                case OpTypes.VALUE :
                case OpTypes.DYNAMIC_PARAM :
                case OpTypes.PARAMETER :
                case OpTypes.VARIABLE :
                    isSingleColumnCondition = true;

                    if (opType == OpTypes.EQUAL) {
                        isSingleColumnEqual = true;
                    }

                    break;

                default :
            }
        } else if (nodes[RIGHT].opType == OpTypes.COLUMN) {
            nodes[RIGHT].nullability = SchemaObject.Nullability.NO_NULLS;

            switch (nodes[LEFT].opType) {

                case OpTypes.VALUE :
                case OpTypes.DYNAMIC_PARAM :
                case OpTypes.PARAMETER :
                case OpTypes.VARIABLE :
                    isSingleColumnCondition = true;

                    if (opType == OpTypes.EQUAL) {
                        isSingleColumnEqual = true;
                    }

                    break;

                default :
            }
        }
    }

    /**
     * Creates a NOT NULL condition
     */
    static ExpressionLogical newNotNullCondition(Expression e) {
        e = new ExpressionLogical(OpTypes.IS_NULL, e);

        return new ExpressionLogical(OpTypes.NOT, e);
    }

    // logical ops
    static Expression andExpressions(Expression e1, Expression e2) {

        if (e1 == null) {
            return e2;
        }

        if (e2 == null) {
            return e1;
        }

        if (ExpressionLogical.EXPR_FALSE.equals(e1)
                || ExpressionLogical.EXPR_FALSE.equals(e2)) {
            return new ExpressionBoolean(false);
        }

        if (e1 == e2) {
            return e1;
        }

        return new ExpressionLogical(OpTypes.AND, e1, e2);
    }

    static Expression orExpressions(Expression e1, Expression e2) {

        if (e1 == null) {
            return e2;
        }

        if (e2 == null) {
            return e1;
        }

        if (e1 == e2) {
            return e1;
        }

        return new ExpressionLogical(OpTypes.OR, e1, e2);
    }

    public void addLeftColumnsForAllAny(
            RangeVariable range,
            OrderedIntHashSet set) {

        if (nodes.length == 0) {
            return;
        }

        for (int j = 0; j < nodes[LEFT].nodes.length; j++) {
            int index = nodes[LEFT].nodes[j].getColumnIndex();

            if (index < 0
                    || nodes[LEFT].nodes[j].getRangeVariable() != range
                    || set.contains(index)
                    || !isIndexedInSubquery(j)) {
                set.clear();

                return;
            }

            set.add(index);
        }
    }

    public void setSubType(int type) {

        exprSubType = type;

        if (exprSubType == OpTypes.ALL_QUANTIFIED
                || exprSubType == OpTypes.ANY_QUANTIFIED) {
            isQuantified = true;
        }
    }

    boolean equals(Expression other) {
        return super.equals(other)
               && (!(other instanceof ExpressionLogical)
                   || truthValue == ((ExpressionLogical) other).truthValue);
    }

    public String getSQL() {

        StringBuilder sb = new StringBuilder(64);

        if (opType == OpTypes.VALUE) {
            return super.getSQL();
        }

        String left  = getContextSQL(nodes[LEFT]);
        String right = getContextSQL(nodes.length > 1
                                     ? nodes[RIGHT]
                                     : null);

        switch (opType) {

            case OpTypes.NOT :
                if (nodes[LEFT].opType == OpTypes.IS_NULL) {
                    sb.append(getContextSQL(nodes[LEFT].nodes[LEFT]))
                      .append(' ')
                      .append(Tokens.T_IS)
                      .append(' ')
                      .append(Tokens.T_NOT)
                      .append(' ')
                      .append(Tokens.T_NULL);

                    return sb.toString();
                }

                if (nodes[LEFT].opType == OpTypes.NOT_DISTINCT) {
                    sb.append(getContextSQL(nodes[LEFT].nodes[LEFT]))
                      .append(' ')
                      .append(Tokens.T_IS)
                      .append(' ')
                      .append(Tokens.T_DISTINCT)
                      .append(' ')
                      .append(Tokens.T_FROM)
                      .append(' ')
                      .append(getContextSQL(nodes[LEFT].nodes[RIGHT]));

                    return sb.toString();
                }

                sb.append(Tokens.T_NOT).append(' ').append(left);

                return sb.toString();

            case OpTypes.NOT_DISTINCT :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_IS)
                  .append(' ')
                  .append(Tokens.T_NOT)
                  .append(' ')
                  .append(Tokens.T_DISTINCT)
                  .append(' ')
                  .append(Tokens.T_FROM)
                  .append(' ')
                  .append(right);

                return sb.toString();

            case OpTypes.IS_NULL :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_IS)
                  .append(' ')
                  .append(Tokens.T_NULL);

                return sb.toString();

            case OpTypes.UNIQUE :
                sb.append(' ').append(Tokens.T_UNIQUE).append(' ');
                break;

            case OpTypes.EXISTS :
                sb.append(' ').append(Tokens.T_EXISTS).append(' ');
                break;

            case OpTypes.EQUAL :
                if (truthValue != null) {
                    sb.append(left)
                      .append(' ')
                      .append(Tokens.T_IS)
                      .append(' ')
                      .append(truthValue
                              ? Tokens.T_TRUE
                              : Tokens.T_FALSE);

                    return sb.toString();
                }

                sb.append(left).append('=').append(right);

                return sb.toString();

            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
                sb.append(left).append(">=").append(right);

                return sb.toString();

            case OpTypes.GREATER :
                sb.append(left).append('>').append(right);

                return sb.toString();

            case OpTypes.SMALLER :
                sb.append(left).append('<').append(right);

                return sb.toString();

            case OpTypes.SMALLER_EQUAL :
                sb.append(left).append("<=").append(right);

                return sb.toString();

            case OpTypes.NOT_EQUAL :
                sb.append(left).append("!=").append(right);

                return sb.toString();

            case OpTypes.AND :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_AND)
                  .append(' ')
                  .append(right);

                return sb.toString();

            case OpTypes.OR :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_OR)
                  .append(' ')
                  .append(right);

                return sb.toString();

            case OpTypes.IN :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_IN)
                  .append(' ')
                  .append(right);

                return sb.toString();

            case OpTypes.MATCH_SIMPLE :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_MATCH)
                  .append(' ')
                  .append(right);

                return sb.toString();

            case OpTypes.MATCH_PARTIAL :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_MATCH)
                  .append(' ')
                  .append(Tokens.PARTIAL)
                  .append(right);

                return sb.toString();

            case OpTypes.MATCH_FULL :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_MATCH)
                  .append(' ')
                  .append(Tokens.FULL)
                  .append(right);

                return sb.toString();

            case OpTypes.MATCH_UNIQUE_SIMPLE :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_MATCH)
                  .append(' ')
                  .append(Tokens.UNIQUE)
                  .append(right);

                return sb.toString();

            case OpTypes.MATCH_UNIQUE_PARTIAL :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_MATCH)
                  .append(' ')
                  .append(Tokens.UNIQUE)
                  .append(' ')
                  .append(Tokens.PARTIAL)
                  .append(right);

                return sb.toString();

            case OpTypes.MATCH_UNIQUE_FULL :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_MATCH)
                  .append(' ')
                  .append(Tokens.UNIQUE)
                  .append(' ')
                  .append(Tokens.FULL)
                  .append(right);

                return sb.toString();

            case OpTypes.OVERLAPS :
                sb.append(left)
                  .append(' ')
                  .append(Tokens.T_OVERLAPS)
                  .append(' ')
                  .append(right);

                return sb.toString();

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }

        return sb.toString();
    }

    protected String describe(Session session, int blanks) {

        StringBuilder sb = new StringBuilder(64);

        sb.append('\n');

        for (int i = 0; i < blanks; i++) {
            sb.append(' ');
        }

        switch (opType) {

            case OpTypes.VALUE :
                describeValue(sb);

                return sb.toString();

            case OpTypes.NOT :
                if (nodes[LEFT].opType == OpTypes.NOT_DISTINCT) {
                    sb.append(Tokens.T_DISTINCT);

                    return sb.toString();
                }

                sb.append(Tokens.T_NOT);
                break;

            case OpTypes.NOT_DISTINCT :
                sb.append(Tokens.T_NOT).append(' ').append(Tokens.T_DISTINCT);
                break;

            case OpTypes.EQUAL :
                sb.append("EQUAL");
                break;

            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
                sb.append("GREATER_EQUAL");
                break;

            case OpTypes.GREATER :
                sb.append("GREATER");
                break;

            case OpTypes.SMALLER :
                sb.append("SMALLER");
                break;

            case OpTypes.SMALLER_EQUAL :
                sb.append("SMALLER_EQUAL");
                break;

            case OpTypes.NOT_EQUAL :
                sb.append("NOT_EQUAL");
                break;

            case OpTypes.AND :
                sb.append(Tokens.T_AND);
                break;

            case OpTypes.OR :
                sb.append(Tokens.T_OR);
                break;

            case OpTypes.MATCH_SIMPLE :
            case OpTypes.MATCH_PARTIAL :
            case OpTypes.MATCH_FULL :
            case OpTypes.MATCH_UNIQUE_SIMPLE :
            case OpTypes.MATCH_UNIQUE_PARTIAL :
            case OpTypes.MATCH_UNIQUE_FULL :
                sb.append(Tokens.T_MATCH);
                break;

            case OpTypes.IS_NULL :
                sb.append(Tokens.T_IS).append(' ').append(Tokens.T_NULL);
                break;

            case OpTypes.IS_NOT_NULL :
                sb.append(Tokens.T_IS)
                  .append(' ')
                  .append(Tokens.T_NOT)
                  .append(' ')
                  .append(Tokens.T_NULL);
                break;

            case OpTypes.UNIQUE :
                sb.append(Tokens.T_UNIQUE);
                break;

            case OpTypes.EXISTS :
                sb.append(Tokens.T_EXISTS);
                break;

            case OpTypes.OVERLAPS :
                sb.append(Tokens.T_OVERLAPS);
                break;

            case OpTypes.RANGE_CONTAINS :
                sb.append(Tokens.T_CONTAINS);
                break;

            case OpTypes.RANGE_EQUALS :
                sb.append(Tokens.T_EQUALS);
                break;

            case OpTypes.RANGE_OVERLAPS :
                sb.append(Tokens.T_OVERLAPS);
                break;

            case OpTypes.RANGE_PRECEDES :
                sb.append(Tokens.T_PRECEDES);
                break;

            case OpTypes.RANGE_SUCCEEDS :
                sb.append(Tokens.T_SUCCEEDS);
                break;

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }

        if (getLeftNode() != null) {
            sb.append(" arg_left=[")
              .append(nodes[LEFT].describe(session, blanks + 1))
              .append(']');
        }

        if (getRightNode() != null) {
            sb.append(" arg_right=[")
              .append(nodes[RIGHT].describe(session, blanks + 1))
              .append(']');
        }

        return sb.toString();
    }

    public void resolveTypes(Session session, Expression parent) {

        // parametric ALL / ANY
        if (isQuantified) {
            if (nodes[RIGHT].opType == OpTypes.TABLE) {
                if (nodes[RIGHT] instanceof ExpressionTable) {
                    if (nodes[RIGHT].nodes[LEFT].opType
                            == OpTypes.DYNAMIC_PARAM) {
                        nodes[LEFT].resolveTypes(session, this);

                        nodes[RIGHT].nodes[LEFT].dataType = new ArrayType(
                            nodes[LEFT].dataType,
                            ArrayType.defaultLargeArrayCardinality);
                    }
                }
            }
        }

        for (int i = 0; i < nodes.length; i++) {
            if (nodes[i] != null) {
                nodes[i].resolveTypes(session, this);
            }
        }

        switch (opType) {

            case OpTypes.VALUE :
                break;

            case OpTypes.NOT_DISTINCT :
                changeToRowExpression(LEFT);
                changeToRowExpression(RIGHT);
                resolveRowTypes(session);
                checkRowComparison();
                break;

            case OpTypes.EQUAL :
            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
            case OpTypes.GREATER :
            case OpTypes.SMALLER :
            case OpTypes.SMALLER_EQUAL :
            case OpTypes.NOT_EQUAL :
                resolveTypesForComparison(session, parent);
                break;

            case OpTypes.AND : {
                resolveTypesForLogicalOp();

                if (nodes[LEFT].opType == OpTypes.VALUE) {
                    if (nodes[RIGHT].opType == OpTypes.VALUE) {
                        setAsConstantValue(session, parent);
                    } else {
                        Object value = nodes[LEFT].getValue(session);

                        if (Boolean.FALSE.equals(value)) {
                            setAsConstantValue(Boolean.FALSE, parent);
                        } else if (Boolean.TRUE.equals(value)) {
                            if (parent != null) {
                                parent.replaceNode(this, nodes[RIGHT]);
                            }
                        }
                    }
                } else if (nodes[RIGHT].opType == OpTypes.VALUE) {
                    Object value = nodes[RIGHT].getValue(session);

                    if (Boolean.FALSE.equals(value)) {
                        setAsConstantValue(Boolean.FALSE, parent);
                    } else if (Boolean.TRUE.equals(value)) {
                        if (parent != null) {
                            parent.replaceNode(this, nodes[LEFT]);
                        }
                    }
                }

                break;
            }

            case OpTypes.OR : {
                resolveTypesForLogicalOp();

                if (nodes[LEFT].opType == OpTypes.VALUE) {
                    if (nodes[RIGHT].opType == OpTypes.VALUE) {
                        setAsConstantValue(session, parent);
                    } else {
                        Object value = nodes[LEFT].getValue(session);

                        if (Boolean.TRUE.equals(value)) {
                            setAsConstantValue(Boolean.TRUE, parent);
                        } else if (Boolean.FALSE.equals(value)) {
                            if (parent != null) {
                                parent.replaceNode(this, nodes[RIGHT]);
                            }
                        }
                    }
                } else if (nodes[RIGHT].opType == OpTypes.VALUE) {
                    Object value = nodes[RIGHT].getValue(session);

                    if (Boolean.TRUE.equals(value)) {
                        setAsConstantValue(Boolean.TRUE, parent);
                    } else if (Boolean.FALSE.equals(value)) {
                        if (parent != null) {
                            parent.replaceNode(this, nodes[LEFT]);
                        }
                    }
                }

                break;
            }

            case OpTypes.IS_NOT_NULL :
            case OpTypes.IS_NULL : {
                switch (nodes[LEFT].opType) {

                    case OpTypes.ROW : {
                        Expression[] sourceNodes = nodes[LEFT].nodes;
                        Expression   result      = null;

                        for (int i = 0; i < sourceNodes.length; i++) {
                            Expression node;

                            node = new ExpressionLogical(
                                OpTypes.IS_NULL,
                                sourceNodes[i]);

                            if (opType == OpTypes.IS_NOT_NULL) {
                                node = new ExpressionLogical(OpTypes.NOT, node);
                            }

                            result = andExpressions(result, node);
                        }

                        opType = OpTypes.AND;
                        nodes  = result.nodes;

                        resolveTypes(session, parent);
                        break;
                    }

                    case OpTypes.ROW_SUBQUERY :
                    case OpTypes.TABLE_SUBQUERY : {
                        break;
                    }

                    default : {
                        if (nodes[LEFT].isUnresolvedParam()) {
                            if (session.database.sqlEnforceTypes) {
                                throw Error.error(ErrorCode.X_42563);
                            }

                            nodes[LEFT].dataType = Type.SQL_VARCHAR_DEFAULT;
                        }

                        if (opType == OpTypes.IS_NOT_NULL) {
                            Expression node;

                            node = new ExpressionLogical(
                                OpTypes.IS_NULL,
                                nodes[LEFT]);
                            nodes[LEFT] = node;
                            opType      = OpTypes.NOT;

                            if (noOptimisation) {
                                nodes[LEFT].setNoOptimisation();
                            }

                            resolveTypes(session, parent);
                            break;
                        }

                        if (nodes[LEFT].opType == OpTypes.VALUE) {
                            setAsConstantValue(session, parent);
                        }

                        break;
                    }
                }

                break;
            }

            case OpTypes.NOT : {
                if (nodes[LEFT].isUnresolvedParam()) {
                    nodes[LEFT].dataType = Type.SQL_BOOLEAN;
                    break;
                }

                if (nodes[LEFT].opType == OpTypes.VALUE) {
                    if (nodes[LEFT].dataType == null) {
                        throw Error.error(ErrorCode.X_42571);
                    }

                    if (nodes[LEFT].dataType.isBooleanType()) {
                        setAsConstantValue(session, parent);
                        break;
                    } else {
                        throw Error.error(ErrorCode.X_42563);
                    }
                }

                if (nodes[LEFT].dataType == null
                        || !nodes[LEFT].dataType.isBooleanType()) {
                    throw Error.error(ErrorCode.X_42563);
                }

                dataType = Type.SQL_BOOLEAN;
                break;
            }

            case OpTypes.OVERLAPS :
                resolveTypesForOverlaps();
                break;

            case OpTypes.IN :
                resolveTypesForAllAny(session);
                break;

            case OpTypes.MATCH_SIMPLE :
            case OpTypes.MATCH_PARTIAL :
            case OpTypes.MATCH_FULL :
            case OpTypes.MATCH_UNIQUE_SIMPLE :
            case OpTypes.MATCH_UNIQUE_PARTIAL :
            case OpTypes.MATCH_UNIQUE_FULL :
                resolveTypesForAllAny(session);
                break;

            case OpTypes.UNIQUE :

                // create the full index before meterialization
                // needed for VALUES expression
                nodes[LEFT].table.getFullIndex(session);
                break;

            case OpTypes.EXISTS :
                break;

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }
    }

    private void resolveTypesForLogicalOp() {

        if (nodes[LEFT].isUnresolvedParam()) {
            nodes[LEFT].dataType = Type.SQL_BOOLEAN;
        }

        if (nodes[RIGHT].isUnresolvedParam()) {
            nodes[RIGHT].dataType = Type.SQL_BOOLEAN;
        }

        if (nodes[LEFT].dataType == null || nodes[RIGHT].dataType == null) {
            throw Error.error(ErrorCode.X_42571);
        }

        if (nodes[LEFT].opType == OpTypes.ROW
                || nodes[RIGHT].opType == OpTypes.ROW) {
            throw Error.error(ErrorCode.X_42565);
        }

        if (Type.SQL_BOOLEAN != nodes[LEFT].dataType
                || Type.SQL_BOOLEAN != nodes[RIGHT].dataType) {
            throw Error.error(ErrorCode.X_42568);
        }
    }

    private void resolveTypesForComparison(Session session, Expression parent) {

        if (exprSubType == OpTypes.ALL_QUANTIFIED
                || exprSubType == OpTypes.ANY_QUANTIFIED) {
            resolveTypesForAllAny(session);
            checkRowComparison();

            return;
        }

        int leftDegree  = nodes[LEFT].getDegree();
        int rightDegree = nodes[RIGHT].getDegree();

        if (leftDegree > 1 || rightDegree > 1) {
            if (leftDegree != rightDegree) {
                throw Error.error(ErrorCode.X_42564);
            }

            resolveRowTypes(session);
            checkRowComparison();

            return;
        } else {
            if (nodes[LEFT].isUnresolvedParam()) {
                nodes[LEFT].dataType = getIntegerType(nodes[RIGHT].dataType);
            } else if (nodes[RIGHT].isUnresolvedParam()) {
                nodes[RIGHT].dataType = getIntegerType(nodes[LEFT].dataType);
            }

            if (nodes[LEFT].dataType == null) {
                nodes[LEFT].dataType = nodes[RIGHT].dataType;
            } else if (nodes[RIGHT].dataType == null) {
                nodes[RIGHT].dataType = nodes[LEFT].dataType;
            }

            if (nodes[LEFT].dataType == null || nodes[RIGHT].dataType == null) {
                throw Error.error(ErrorCode.X_42567);
            }

            // a value without a time zone has the time zone of the session
            if (DateTimeType.isWithoutZone(
                    nodes[LEFT].dataType,
                    nodes[RIGHT].dataType)) {
                nodes[LEFT] = new ExpressionOp(nodes[LEFT]);
            } else if (DateTimeType.isWithoutZone(
                    nodes[RIGHT].dataType,
                    nodes[LEFT].dataType)) {
                nodes[RIGHT] = new ExpressionOp(nodes[RIGHT]);
            }

            convertArray(session);

            if (!nodes[LEFT].dataType.canCompareDirect(nodes[RIGHT].dataType)) {
                if (convertDateTime(session) || convertInterval(session)) {

                    // compatibility for BIT with number and BOOLEAN - convert bit to other type
                } else if (nodes[LEFT].dataType.isBitType()
                           || nodes[LEFT].dataType.isBooleanType()) {
                    if (session.database.sqlEnforceTypes) {
                        throw Error.error(ErrorCode.X_42562);
                    }

                    if (nodes[LEFT].dataType.canConvertFrom(
                            nodes[RIGHT].dataType)) {
                        nodes[RIGHT] = ExpressionOp.getCastExpression(
                            session,
                            nodes[RIGHT],
                            nodes[LEFT].dataType);
                    }
                } else if (nodes[RIGHT].dataType.isBitType()
                           || nodes[RIGHT].dataType.isBooleanType()) {
                    if (session.database.sqlEnforceTypes) {
                        throw Error.error(ErrorCode.X_42562);
                    }

                    if (nodes[RIGHT].dataType.canConvertFrom(
                            nodes[LEFT].dataType)) {
                        nodes[LEFT] = ExpressionOp.getCastExpression(
                            session,
                            nodes[LEFT],
                            nodes[RIGHT].dataType);
                    }
                } else if (nodes[LEFT].dataType.isNumberType()) {
                    if (session.database.sqlEnforceTypes) {
                        throw Error.error(ErrorCode.X_42562);
                    }

                    if (nodes[LEFT].dataType.canConvertFrom(
                            nodes[RIGHT].dataType)) {
                        nodes[RIGHT] = ExpressionOp.getCastExpression(
                            session,
                            nodes[RIGHT],
                            nodes[LEFT].dataType);
                    }
                } else if (nodes[RIGHT].dataType.isNumberType()) {
                    if (session.database.sqlEnforceTypes) {
                        throw Error.error(ErrorCode.X_42562);
                    }

                    if (nodes[RIGHT].dataType.canConvertFrom(
                            nodes[LEFT].dataType)) {
                        nodes[LEFT] = ExpressionOp.getCastExpression(
                            session,
                            nodes[LEFT],
                            nodes[RIGHT].dataType);
                    }
                } else if (nodes[LEFT].dataType.isDateTimeType()) {

                    // DATE and TIMESTAMP
                } else if (nodes[LEFT].dataType.canConvertFrom(
                        nodes[RIGHT].dataType)) {
                    nodes[RIGHT] = ExpressionOp.getCastExpression(
                        session,
                        nodes[RIGHT],
                        getTypeForText(
                            nodes[LEFT].dataType,
                            nodes[RIGHT].dataType));
                } else {
                    throw Error.error(ErrorCode.X_42562);
                }
            }

            if (opType == OpTypes.EQUAL || opType == OpTypes.NOT_EQUAL) {

                //
            } else {
                if (nodes[LEFT].dataType.isArrayType()
                        || nodes[LEFT].dataType.isLobType()
                        || nodes[RIGHT].dataType.isLobType()) {
                    throw Error.error(ErrorCode.X_42534);
                }
            }

            if (nodes[LEFT].opType == OpTypes.ROWNUM
                    && nodes[RIGHT].opType == OpTypes.VALUE) {
                isTerminal = true;
            }

            if (nodes[LEFT].dataType.typeComparisonGroup
                    != nodes[RIGHT].dataType.typeComparisonGroup) {
                throw Error.error(ErrorCode.X_42562);
            }

            checkCollations(nodes[LEFT].dataType, nodes[RIGHT].dataType);

            if (nodes[LEFT].opType == OpTypes.VALUE
                    && nodes[RIGHT].opType == OpTypes.VALUE) {
                setAsConstantValue(session, parent);
            } else if (session.database.sqlSyntaxDb2) {
                if (nodes[LEFT].dataType.typeComparisonGroup
                        == Types.SQL_VARCHAR) {
                    if (nodes[LEFT].opType == OpTypes.VALUE) {
                        nodes[RIGHT].dataType.convertToTypeLimits(
                            session,
                            nodes[LEFT].valueData);
                    }

                    if (nodes[RIGHT].opType == OpTypes.VALUE) {
                        nodes[LEFT].dataType.convertToTypeLimits(
                            session,
                            nodes[RIGHT].valueData);
                    }
                }
            }
        }
    }

    private void changeToRowExpression(int nodeIndex) {

        switch (nodes[nodeIndex].opType) {

            case OpTypes.ROW :
            case OpTypes.ROW_SUBQUERY :
                break;

            default :
                nodes[nodeIndex] = new Expression(
                    OpTypes.ROW,
                    new Expression[]{ nodes[nodeIndex] });
                nodes[nodeIndex].nodeDataTypes = new Type[]{
                    nodes[nodeIndex].nodes[0].dataType };
        }
    }

    private void resolveRowTypes(Session session) {

        if (nodes[LEFT].getDegree() != nodes[RIGHT].getDegree()) {
            throw Error.error(ErrorCode.X_42564);
        }

        for (int i = 0; i < nodes[LEFT].nodeDataTypes.length; i++) {
            Type leftType  = nodes[LEFT].nodeDataTypes[i];
            Type rightType = nodes[RIGHT].nodeDataTypes[i];

            if (leftType == null) {
                leftType = getIntegerType(rightType);

                setRowElementType(nodes[LEFT], i, leftType);
            } else if (rightType == null) {
                rightType = getIntegerType(leftType);

                setRowElementType(nodes[RIGHT], i, rightType);
            }

            if (leftType == null || rightType == null) {
                throw Error.error(ErrorCode.X_42567);
            }

            if (!canCompare(session, leftType, rightType)) {
                throw Error.error(ErrorCode.X_42562);
            }
        }
    }

    /**
     * The elements of arrays are not checked while a database is opened,
     * because older versions accepted all arrays. The definition is then
     * refused when it is used.
     */
    private static boolean canCompare(Session session, Type type,
                                      Type otherType) {

        checkCollations(type, otherType);

        return type.isSameComparisonGroup(otherType)
               || (isOpening(session)
                   && type.isArrayType()
                   && otherType.isArrayType());
    }

    /**
     * Two different COLLATE clauses are an error also when no rows are
     * compared.
     */
    private static void checkCollations(Type type, Type otherType) {

        while (type.isArrayType() && otherType.isArrayType()) {
            type      = type.collectionBaseType();
            otherType = otherType.collectionBaseType();
        }

        if (type.isCharacterType() && otherType.isCharacterType()) {
            getComparisonCollation(type, otherType);
        }
    }

    /**
     * Sets the type of a parameter or a null in a row.
     */
    private static void setRowElementType(Expression row, int i, Type type) {

        row.nodeDataTypes[i] = type;

        if (row.opType == OpTypes.ROW) {
            row.nodes[i].dataType = type;
        }
    }

    void checkRowComparison() {

        if (opType == OpTypes.EQUAL || opType == OpTypes.NOT_EQUAL) {
            return;
        }

        for (int i = 0; i < nodes[LEFT].nodeDataTypes.length; i++) {
            Type leftType  = nodes[LEFT].nodeDataTypes[i];
            Type rightType = nodes[RIGHT].nodeDataTypes[i];

            if (leftType.isArrayType()
                    || leftType.isLobType()
                    || rightType.isLobType()) {
                throw Error.error(ErrorCode.X_42534);
            }
        }
    }

    /**
     * Converts the elements of an array that cannot be compared with those of
     * the other array, the same as single values are converted.
     */
    private void convertArray(Session session) {

        Type left  = nodes[LEFT].dataType;
        Type right = nodes[RIGHT].dataType;

        if (!left.isArrayType()
                || !right.isArrayType()
                || left.isSameComparisonGroup(right)) {
            return;
        }

        while (left.isArrayType() && right.isArrayType()) {
            left  = left.collectionBaseType();
            right = right.collectionBaseType();
        }

        if (session.database.sqlEnforceTypes
                || left.isArrayType()
                || right.isArrayType()) {
            if (isOpening(session)) {
                return;
            }

            throw Error.error(ErrorCode.X_42562);
        }

        boolean convertLeft = !left.isBitType()
                              && !left.isBooleanType()
                              && (right.isBitType()
                                  || right.isBooleanType()
                                  || (left.isCharacterType()
                                      && right.isIntervalType())
                                  || (!left.isNumberType()
                                      && (right.isNumberType()
                                          || (!left.isDateTimeType()
                                              && right.isDateTimeType()))));
        int  index = convertLeft
                     ? LEFT
                     : RIGHT;
        Type from  = convertLeft
                     ? left
                     : right;
        Type to    = convertLeft
                     ? right
                     : left;

        if (from.isDateTimeType() || !to.canConvertFrom(from)) {
            if (isOpening(session)) {
                return;
            }

            throw Error.error(ErrorCode.X_42562);
        }

        nodes[index] = ExpressionOp.getCastExpression(
            session,
            nodes[index],
            ((ArrayType) nodes[index].dataType).getTypeWithElement(
                getTypeForText(to, from)));
    }

    /**
     * Returns the type for a value that is converted to the type of the other
     * side. A text can be longer than the values of the other side, and an
     * interval can be larger or have more fraction digits, which are then not
     * equal to it.
     */
    private static Type getTypeForText(Type textType, Type valueType) {

        if (textType.isIntervalType()) {
            IntervalType type = (IntervalType) textType;

            return IntervalType.getIntervalType(
                type,
                type.startIntervalType == Types.SQL_INTERVAL_SECOND
                ? DTIType.maxIntervalSecondPrecision
                : DTIType.maxIntervalPrecision,
                type.endIntervalType == Types.SQL_INTERVAL_SECOND
                ? DTIType.maxFractionPrecision
                : 0);
        }

        if (!textType.isCharacterType()) {
            return textType;
        }

        // a byte has two digits
        long length = Math.max(
            textType.precision,
            2L * valueType.displaySize());

        return CharacterType.getCharacterType(
            Types.SQL_VARCHAR,
            Math.min(length, CharacterType.maxCharPrecision),
            textType.getCollation());
    }

    /**
     * for compatibility, convert a datetime character string to a datetime
     * value for comparison
     */
    private boolean convertDateTime(Session session) {

        int a = LEFT;
        int b = RIGHT;

        if (nodes[a].dataType.isDateTimeType()) {

            //
        } else if (nodes[b].dataType.isDateTimeType()) {
            a = RIGHT;
            b = LEFT;
        } else {
            return false;
        }

        if (nodes[b].dataType.isCharacterType()) {
            if (nodes[b].opType == OpTypes.VALUE) {
                Object value = nodes[b].valueData;
                Type   type  = nodes[a].dataType;

                try {
                    value = type.castToType(session, value, nodes[b].dataType);
                } catch (HsqlException e) {
                    if (type != Type.SQL_DATE) {
                        return true;
                    }

                    type  = Type.SQL_TIMESTAMP;
                    value = type.castToType(session, value, nodes[b].dataType);
                }

                // BETWEEN uses the same constant in another comparison
                nodes[b] = new ExpressionValue(value, type);

                return true;
            } else {
                nodes[b] = new ExpressionOp(nodes[b], nodes[a].dataType);

                nodes[b].resolveTypes(session, this);

                return true;
            }
        }

        return false;
    }

    /**
     * A text that is compared with an interval is converted to an interval,
     * the same as for datetime values and numbers. An invalid constant in a
     * view of an older version is refused when it is used.
     */
    private boolean convertInterval(Session session) {

        for (int i = LEFT; i <= RIGHT; i++) {
            Type type = nodes[i].dataType;

            if (nodes[1 - i].dataType.isIntervalType()
                    && type.isCharacterType()) {
                type     = getTypeForText(nodes[1 - i].dataType, type);
                nodes[i] = isOpening(session)
                           ? new ExpressionOp(nodes[i], type)
                           : ExpressionOp.getCastExpression(
                               session,
                               nodes[i],
                               type);

                return true;
            }
        }

        return false;
    }

    void resolveTypesForOverlaps() {

        Expression[] left  = nodes[LEFT].nodes;
        Expression[] right = nodes[RIGHT].nodes;

        // the type is unknown for a parameter and for NULL
        if (left[0].dataType == null) {
            left[0].dataType = right[0].dataType == null
                               ? Type.SQL_TIMESTAMP
                               : right[0].dataType;
        }

        if (right[0].dataType == null) {
            right[0].dataType = left[0].dataType;
        }

        if (left[1].dataType == null) {
            left[1].dataType = left[1].isUnresolvedParam()
                               ? right[0].dataType
                               : left[0].dataType;
        }

        if (right[1].dataType == null) {
            right[1].dataType = right[1].isUnresolvedParam()
                                ? left[0].dataType
                                : right[0].dataType;
        }

        if (!DTIType.isValidDatetimeRange(nodes[LEFT].nodes[0].dataType,
                                          nodes[LEFT].nodes[1].dataType)) {
            throw Error.error(ErrorCode.X_42563);
        }

        if (!DTIType.isValidDatetimeRange(nodes[RIGHT].nodes[0].dataType,
                                          nodes[RIGHT].nodes[1].dataType)) {
            throw Error.error(ErrorCode.X_42563);
        }

        nodes[LEFT].nodeDataTypes[0]  = nodes[LEFT].nodes[0].dataType;
        nodes[LEFT].nodeDataTypes[1]  = nodes[LEFT].nodes[1].dataType;
        nodes[RIGHT].nodeDataTypes[0] = nodes[RIGHT].nodes[0].dataType;
        nodes[RIGHT].nodeDataTypes[1] = nodes[RIGHT].nodes[1].dataType;
    }

    void resolveTypesForAllAny(Session session) {

        int degree = nodes[LEFT].getDegree();

        if (degree == 1 && nodes[LEFT].opType != OpTypes.ROW) {
            nodes[LEFT] = new Expression(
                OpTypes.ROW,
                new Expression[]{ nodes[LEFT] });
        }

        if (nodes[RIGHT].opType == OpTypes.VALUELIST) {
            nodes[RIGHT].prepareTable(session, nodes[LEFT], degree);
            nodes[RIGHT].table.prepareTable(session);
        }

        // encounterd in system generated MATCH predicates
        if (nodes[RIGHT].nodeDataTypes == null) {
            nodes[RIGHT].prepareTable(session, nodes[LEFT], degree);
        }

        if (degree != nodes[RIGHT].nodeDataTypes.length) {
            throw Error.error(ErrorCode.X_42564);
        }

        // create the full index before the table is filled, needed for VALUES
        if (nodes[RIGHT].table != null) {
            nodes[RIGHT].table.getFullIndex(session);
        }

        if (nodes[LEFT].nodeDataTypes == null) {
            nodes[LEFT].nodeDataTypes = new Type[nodes[LEFT].nodes.length];
        }

        boolean isRow = nodes[LEFT].opType == OpTypes.ROW;

        for (int i = 0; i < nodes[LEFT].nodeDataTypes.length; i++) {
            Type type = isRow
                        ? nodes[LEFT].nodes[i].dataType
                        : nodes[LEFT].nodeDataTypes[i];

            if (type == null) {
                type = nodes[RIGHT].nodeDataTypes[i];
            }

            if (type == null) {
                throw Error.error(ErrorCode.X_42567);
            }

            if (!canCompare(session, type, nodes[RIGHT].nodeDataTypes[i])) {
                throw Error.error(ErrorCode.X_42563);
            }

            nodes[LEFT].nodeDataTypes[i] = type;

            if (isRow) {
                nodes[LEFT].nodes[i].dataType = type;
            }

            if (nodes[RIGHT].table != null
                    && hasOtherComparison(
                        nodes[RIGHT].nodeDataTypes[i],
                        type)) {
                nodes[RIGHT].table.setNotUniqueRows(session);
            }
        }
    }

    public Object getValue(Session session) {

        switch (opType) {

            case OpTypes.VALUE :
                return valueData;

            case OpTypes.NEGATE :
                return dataType.negate(
                    nodes[LEFT].getValue(session, nodes[LEFT].dataType));

            case OpTypes.IS_NOT_NULL :
            case OpTypes.IS_NULL : {
                switch (nodes[LEFT].opType) {

                    case OpTypes.ROW :
                    case OpTypes.ROW_SUBQUERY :
                    case OpTypes.TABLE_SUBQUERY : {
                        Object[] values = nodes[LEFT].getRowValue(session);

                        for (int i = 0; i < values.length; i++) {
                            if (values[i] == null) {
                                if (opType == OpTypes.IS_NOT_NULL) {
                                    return Boolean.FALSE;
                                }
                            } else {
                                if (opType == OpTypes.IS_NULL) {
                                    return Boolean.FALSE;
                                }
                            }
                        }

                        return Boolean.TRUE;
                    }
                }

                return nodes[LEFT].getValue(session) == null
                       ? Boolean.TRUE
                       : Boolean.FALSE;
            }

            case OpTypes.OVERLAPS : {
                Object[] left  = nodes[LEFT].getRowValue(session);
                Object[] right = nodes[RIGHT].getRowValue(session);

                return DateTimeType.overlaps(
                    session,
                    left,
                    nodes[LEFT].nodeDataTypes,
                    right,
                    nodes[RIGHT].nodeDataTypes);
            }

            case OpTypes.IN : {
                return testInCondition(session);
            }

            case OpTypes.MATCH_SIMPLE :
            case OpTypes.MATCH_PARTIAL :
            case OpTypes.MATCH_FULL :
            case OpTypes.MATCH_UNIQUE_SIMPLE :
            case OpTypes.MATCH_UNIQUE_PARTIAL :
            case OpTypes.MATCH_UNIQUE_FULL : {
                return testMatchCondition(session);
            }

            case OpTypes.NOT_DISTINCT :
                return testNotDistinctCondition(
                    session,
                    nodes[LEFT].getRowValue(session));

            case OpTypes.UNIQUE : {
                nodes[LEFT].materialise(session);

                return nodes[LEFT].table.hasUniqueNotNullRows(session)
                       ? Boolean.TRUE
                       : Boolean.FALSE;
            }

            case OpTypes.EXISTS : {
                return testExistsCondition(session);
            }

            case OpTypes.NOT : {
                Boolean result = (Boolean) nodes[LEFT].getValue(session);

                return result == null
                       ? null
                       : result.booleanValue()
                         ? Boolean.FALSE
                         : Boolean.TRUE;
            }

            case OpTypes.AND : {
                Boolean r1 = (Boolean) nodes[LEFT].getValue(session);

                if (Boolean.FALSE.equals(r1)) {
                    return Boolean.FALSE;
                }

                Boolean r2 = (Boolean) nodes[RIGHT].getValue(session);

                if (Boolean.FALSE.equals(r2)) {
                    return Boolean.FALSE;
                }

                if (r1 == null || r2 == null) {
                    return null;
                }

                return Boolean.TRUE;
            }

            case OpTypes.OR : {
                Boolean r1 = (Boolean) nodes[LEFT].getValue(session);

                if (Boolean.TRUE.equals(r1)) {
                    return Boolean.TRUE;
                }

                Boolean r2 = (Boolean) nodes[RIGHT].getValue(session);

                if (Boolean.TRUE.equals(r2)) {
                    return Boolean.TRUE;
                }

                if (r1 == null || r2 == null) {
                    return null;
                }

                return Boolean.FALSE;
            }

            case OpTypes.EQUAL :
            case OpTypes.GREATER :
            case OpTypes.GREATER_EQUAL :
            case OpTypes.SMALLER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
            case OpTypes.SMALLER :
            case OpTypes.NOT_EQUAL : {
                if (exprSubType == OpTypes.ANY_QUANTIFIED
                        || exprSubType == OpTypes.ALL_QUANTIFIED) {
                    return testAllAnyCondition(session);
                }

                return compareRightValue(
                    session,
                    nodes[LEFT].getValue(session));
            }

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }
    }

    /**
     * Evaluates the right side and compares the value of the left side with
     * it.
     */
    private Boolean compareRightValue(Session session, Object o1) {

        Object o2 = nodes[RIGHT].getValue(session);

        if (nodes[LEFT].dataType != null
                && nodes[LEFT].dataType.isArrayType()) {
            return compareValues(session, o1, o2);
        }

        if (o1 instanceof Object[]) {
            if (o2 != null && !(o2 instanceof Object[])) {
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
            }

            return compareValues(session, (Object[]) o1, (Object[]) o2);
        } else {
            if (o2 instanceof Object[]) {
                o2 = ((Object[]) o2)[0];
            }

            return compareValues(session, o1, o2);
        }
    }

    /**
     * Returns the single value that is compared first by a condition of a
     * CASE, or null if there is none or it can be read again at no cost.
     */
    static Expression getCaseOperand(Expression condition) {

        Expression operand;

        switch (condition.opType) {

            case OpTypes.OR :
                return getCaseOperand(condition.nodes[LEFT]);

            case OpTypes.IS_NULL :
                operand = condition.nodes[LEFT];
                break;

            case OpTypes.EQUAL :
                if (condition.exprSubType == OpTypes.ANY_QUANTIFIED
                        || condition.exprSubType == OpTypes.ALL_QUANTIFIED) {
                    return null;
                }

                operand = condition.nodes[LEFT];
                break;

            case OpTypes.NOT_DISTINCT :
                operand = getSingleValue(condition.nodes[LEFT]);
                break;

            default :
                return null;
        }

        switch (operand.opType) {

            case OpTypes.VALUE :
            case OpTypes.COLUMN :
            case OpTypes.VARIABLE :
            case OpTypes.PARAMETER :
            case OpTypes.DYNAMIC_PARAM :
            case OpTypes.ROW :
            case OpTypes.TABLE :
            case OpTypes.TABLE_SUBQUERY :
                return null;

            case OpTypes.ROW_SUBQUERY :
                return operand.getDegree() == 1
                       ? operand
                       : null;

            default :
                return operand;
        }
    }

    private static Expression getSingleValue(Expression e) {
        return e.opType == OpTypes.ROW && e.nodes.length == 1
               ? e.nodes[0]
               : e;
    }

    /**
     * Evaluates a condition of a CASE with the value of the operand returned
     * by getCaseOperand().
     */
    static Boolean getCaseCondition(
            Session session,
            Expression condition,
            Expression operand,
            Object value) {

        switch (condition.opType) {

            case OpTypes.OR : {
                Boolean r1 = getCaseCondition(
                    session,
                    condition.nodes[LEFT],
                    operand,
                    value);

                if (Boolean.TRUE.equals(r1)) {
                    return Boolean.TRUE;
                }

                Boolean r2 = getCaseCondition(
                    session,
                    condition.nodes[RIGHT],
                    operand,
                    value);

                return r1 == null && !Boolean.TRUE.equals(r2)
                       ? null
                       : r2;
            }

            case OpTypes.IS_NULL :
                if (condition.nodes[LEFT] == operand) {
                    return Boolean.valueOf(value == null);
                }

                break;

            case OpTypes.EQUAL :
                if (condition.nodes[LEFT] == operand
                        && getCaseOperand(condition) == operand) {
                    return ((ExpressionLogical) condition).compareRightValue(
                        session,
                        value);
                }

                break;

            case OpTypes.NOT_DISTINCT :
                if (getSingleValue(condition.nodes[LEFT]) == operand
                        && condition.nodes[LEFT] != operand) {
                    ExpressionLogical e = (ExpressionLogical) condition;

                    return e.testNotDistinctCondition(
                        session,
                        new Object[]{ value });
                }

                break;

            default :
        }

        return (Boolean) condition.getValue(session);
    }

    /**
     * For MATCH SIMPLE and FULL expressions, nulls in left are handled
     * prior to calling this method
     */
    private Boolean compareValues(Session session, Object left, Object right) {

        int result;

        if (left == null || right == null) {
            return truthValue == null
                   ? null
                   : Boolean.FALSE;
        }

        Type type = getComparisonType(
            nodes[LEFT].dataType,
            nodes[RIGHT].dataType);

        result = type.compare(session, left, right, opType);

        switch (opType) {

            case OpTypes.EQUAL :
                return result == 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            case OpTypes.NOT_EQUAL :
                return result != 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            case OpTypes.GREATER :
                return result > 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
                return result >= 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            case OpTypes.SMALLER_EQUAL :
                return result <= 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            case OpTypes.SMALLER :
                return result < 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }
    }

    /**
     * Returns the type that compares two values. When one of the binary strings
     * is BINARY, the shorter one is extended with zeros. Strings with different
     * collations are compared in the same way in any order.
     */
    static Type getComparisonType(Type left, Type right) {
        return hasOtherComparison(left, right)
               ? right
               : left;
    }

    /**
     * Compares the values of a column of the two rows.
     */
    private int compareColumn(
            Session session,
            int index,
            Object leftValue,
            Object rightValue) {

        Type left  = nodes[LEFT].nodeDataTypes[index];
        Type right = nodes[RIGHT].nodeDataTypes == null
                     ? left
                     : nodes[RIGHT].nodeDataTypes[index];

        return getComparisonType(left, right).compare(
            session,
            convertToZone(session, leftValue, left, right),
            convertToZone(session, rightValue, right, left));
    }

    /**
     * Converts a value without a time zone that is compared with a value of a
     * type WITH TIME ZONE.
     */
    private static Object convertToZone(
            Session session,
            Object value,
            Type type,
            Type other) {

        return DateTimeType.isWithoutZone(type, other)
               ? DateTimeType.getTypeWithZone(type)
                             .convertToType(session, value, type)
               : value;
    }

    /**
     * Returns the row on the left side as it is stored in an index of the
     * right side.
     */
    private Object[] getIndexData(Session session, Object[] data) {

        Object[] indexData = new Object[data.length];

        for (int i = 0; i < data.length; i++) {
            indexData[i] = convertToZone(
                session,
                data[i],
                nodes[LEFT].nodeDataTypes[i],
                nodes[RIGHT].nodeDataTypes[i]);
        }

        return indexData;
    }

    /**
     * Returns false if the full index of the right side does not find all rows
     * that are equal to the row on the left side.
     */
    private boolean isIndexUsed() {

        for (int i = 0; i < nodes[RIGHT].nodeDataTypes.length; i++) {
            if (hasOtherComparison(
                    nodes[RIGHT].nodeDataTypes[i],
                    nodes[LEFT].nodeDataTypes[i])) {
                return false;
            }
        }

        return true;
    }

    /**
     * Returns true if the values of the first type are compared in another way
     * with a value of the other type than with each other. They are extended
     * with zeros when the other one is BINARY, the other type has a collation
     * with precedence or has a time zone. An index on the first type does not find all
     * values that are equal in this case.
     */
    private static boolean hasOtherComparison(Type type, Type other) {

        if (type == other || type == null || other == null) {
            return false;
        }

        switch (type.typeCode) {

            case Types.SQL_CHAR :
            case Types.SQL_VARCHAR :
            case Types.SQL_CLOB :
                if (!other.isCharacterType()) {
                    return false;
                }

                Collation collation = type.getCollation();

                return collation != other.getCollation()
                       && !getComparisonCollation(
                           type,
                           other).isSameComparison(
                               collation);

            case Types.SQL_VARBINARY :
            case Types.SQL_BLOB :
                return other.typeCode == Types.SQL_BINARY;

            case Types.SQL_ARRAY :
                return other.isArrayType()
                       && hasOtherComparison(
                           type.collectionBaseType(),
                           other.collectionBaseType());

            default :
                return DateTimeType.isWithoutZone(type, other);
        }
    }

    private static Collation getComparisonCollation(Type a, Type b) {
        return a.getCollation().getComparisonCollation(b.getCollation());
    }

    /**
     * Returns false if several different values of the subquery can be equal to
     * the value of a column, or if an index on the column does not find it.
     */
    private boolean isIndexedInSubquery(int index) {

        Type left  = nodes[LEFT].nodeDataTypes[index];
        Type right = nodes[RIGHT].nodeDataTypes[index];

        return !hasOtherComparison(left, right)
               && !hasEqualValues(right, left);
    }

    /**
     * Returns true if two values a and b that are equal to a value of the given
     * type are also equal to each other.
     */
    static boolean isTransitive(Type type, Type a, Type b) {

        if (a == null || b == null) {
            return true;
        }

        if (type.isCharacterType()
                && a.isCharacterType()
                && b.isCharacterType()) {
            Collation collation = getComparisonCollation(a, type);

            return collation.isSameComparison(getComparisonCollation(b, type))
                   && collation.isSameComparison(getComparisonCollation(a, b));
        }

        return a.typeCode == type.typeCode
               || b.typeCode == type.typeCode
               || !hasEqualValues(a, type) && !hasEqualValues(b, type);
    }

    /**
     * Returns true if each value of one type is equal to one value of the other
     * type at most, so that it can be found in an index of both.
     */
    static boolean isSameComparison(Type a, Type b) {
        return !hasEqualValues(a, b) && !hasEqualValues(b, a);
    }

    /**
     * Returns true if different values of the first type can be equal to the
     * same value of the other type.
     */
    private static boolean hasEqualValues(Type type, Type other) {

        if (hasOtherComparison(type, other)) {
            return true;
        }

        return other != null
               && other.typeCode == Types.SQL_DOUBLE
               && type.isNumberType()
               && ((NumberType) type).isWiderThanDouble();
    }

    /**
     * For MATCH SIMPLE and FULL expressions, nulls in left are handled
     * prior to calling this method
     */
    private Boolean matchValues(
            Session session,
            Object[] leftData,
            Object[] rightData) {

        int result = 0;
        int degree = nodes[LEFT].getDegree();

        switch (opType) {

            case OpTypes.MATCH_SIMPLE :
            case OpTypes.MATCH_UNIQUE_SIMPLE :
            case OpTypes.MATCH_PARTIAL :
            case OpTypes.MATCH_UNIQUE_PARTIAL :
            case OpTypes.MATCH_FULL :
            case OpTypes.MATCH_UNIQUE_FULL :
            case OpTypes.NOT_DISTINCT :
                for (int i = 0; i < degree; i++) {
                    Object leftValue  = leftData[i];
                    Object rightValue = rightData[i];

                    if (leftValue == null) {
                        if (opType == OpTypes.MATCH_PARTIAL
                                || opType == OpTypes.MATCH_UNIQUE_PARTIAL) {
                            continue;
                        }
                    }

                    result = compareColumn(session, i, leftValue, rightValue);

                    if (result != 0) {
                        break;
                    }
                }

                return result == 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }
    }

    private Boolean compareValues(
            Session session,
            Object[] leftData,
            Object[] rightData) {

        int     result  = 0;
        boolean hasNull = false;

        if (leftData == null || rightData == null) {
            return null;
        }

        // a subquery has no nodes
        int degree = nodes[LEFT].getDegree();

        for (int i = 0; i < degree; i++) {
            Object leftValue  = leftData[i];
            Object rightValue = rightData[i];

            if (leftValue == null || rightValue == null) {
                hasNull = true;
                continue;
            }

            result = compareColumn(session, i, leftValue, rightValue);

            if (result != 0) {
                break;
            }
        }

        switch (opType) {

            case OpTypes.IN :
            case OpTypes.EQUAL :
                if (result == 0) {
                    if (hasNull) {
                        return null;
                    }

                    return Boolean.TRUE;
                } else {
                    return Boolean.FALSE;
                }
            case OpTypes.NOT_EQUAL :
                if (result == 0) {
                    if (hasNull) {
                        return null;
                    }

                    return Boolean.FALSE;
                } else {
                    return Boolean.TRUE;
                }
            case OpTypes.GREATER :
                if (hasNull) {
                    return null;
                }

                return result > 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
                if (hasNull) {
                    return null;
                }

                return result >= 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            case OpTypes.SMALLER_EQUAL :
                if (hasNull) {
                    return null;
                }

                return result <= 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            case OpTypes.SMALLER :
                if (hasNull) {
                    return null;
                }

                return result < 0
                       ? Boolean.TRUE
                       : Boolean.FALSE;

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }
    }

    /**
     * Returns the result of testing a VALUE_LIST expression
     */
    private Boolean testInCondition(Session session) {

        Object[] data = nodes[LEFT].getRowValue(session);

        if (data == null) {
            return null;
        }

        if (Expression.countNulls(data) != 0) {
            return null;
        }

        if (nodes[RIGHT].opType == OpTypes.VALUELIST) {
            final int length = nodes[RIGHT].nodes.length;

            for (int i = 0; i < length; i++) {
                Object[] rowData = nodes[RIGHT].nodes[i].getRowValue(session);

                if (Boolean.TRUE.equals(compareValues(session,
                        data,
                        rowData))) {
                    return Boolean.TRUE;
                }
            }

            return Boolean.FALSE;
        }

        throw Error.runtimeError(ErrorCode.U_S0500, "ExpressionLogical");
    }

    private Boolean testNotDistinctCondition(
            Session session,
            Object[] leftData) {

        Object[] rightData = nodes[RIGHT].getRowValue(session);

        if (leftData == null || rightData == null) {
            return leftData == rightData;
        }

        return matchValues(session, leftData, rightData);
    }

    private Boolean testMatchCondition(Session session) {

        Object[] data = nodes[LEFT].getRowValue(session);

        if (data == null) {
            return Boolean.TRUE;
        }

        final int nulls = countNulls(data);

        if (nulls != 0) {
            switch (opType) {

                case OpTypes.MATCH_SIMPLE :
                case OpTypes.MATCH_UNIQUE_SIMPLE :
                    return Boolean.TRUE;

                case OpTypes.MATCH_PARTIAL :
                case OpTypes.MATCH_UNIQUE_PARTIAL :
                    if (nulls == data.length) {
                        return Boolean.TRUE;
                    }

                    break;

                case OpTypes.MATCH_FULL :
                case OpTypes.MATCH_UNIQUE_FULL :
                    return nulls == data.length
                           ? Boolean.TRUE
                           : Boolean.FALSE;
            }
        }

        switch (nodes[RIGHT].opType) {

            case OpTypes.VALUELIST : {
                final int length   = nodes[RIGHT].nodes.length;
                boolean   hasMatch = false;

                for (int i = 0; i < length; i++) {
                    Object[] rowData = nodes[RIGHT].nodes[i].getRowValue(
                        session);
                    Boolean result = matchValues(session, data, rowData);

                    if (!result.booleanValue()) {
                        continue;
                    }

                    switch (opType) {

                        case OpTypes.MATCH_SIMPLE :
                        case OpTypes.MATCH_PARTIAL :
                        case OpTypes.MATCH_FULL :
                            return Boolean.TRUE;

                        case OpTypes.MATCH_UNIQUE_SIMPLE :
                        case OpTypes.MATCH_UNIQUE_PARTIAL :
                        case OpTypes.MATCH_UNIQUE_FULL :
                            if (hasMatch) {
                                return Boolean.FALSE;
                            }

                            hasMatch = true;
                            break;

                        default :
                    }
                }

                return hasMatch
                       ? Boolean.TRUE
                       : Boolean.FALSE;
            }

            case OpTypes.TABLE_SUBQUERY : {
                PersistentStore store = nodes[RIGHT].getTable()
                        .getRowStore(session);

                nodes[RIGHT].materialise(session);
                convertToType(
                    session,
                    data,
                    nodes[LEFT].nodeDataTypes,
                    nodes[RIGHT].nodeDataTypes);

                if (nulls != 0 || !isIndexUsed()) {
                    boolean isUnique = opType == OpTypes.MATCH_UNIQUE_SIMPLE
                                       || opType
                                          == OpTypes.MATCH_UNIQUE_PARTIAL
                                       || opType
                                          == OpTypes.MATCH_UNIQUE_FULL;
                    boolean hasMatch = false;
                    RowIterator it = nodes[RIGHT].getTable()
                                                 .rowIterator(session);

                    while (it.next()) {
                        Object[] rowData = it.getCurrent();
                        Boolean  result  = matchValues(session, data, rowData);

                        if (result == null) {
                            continue;
                        }

                        if (result.booleanValue()) {
                            if (!isUnique) {
                                return Boolean.TRUE;
                            }

                            if (hasMatch) {
                                return Boolean.FALSE;
                            }

                            hasMatch = true;
                        }
                    }

                    return hasMatch
                           ? Boolean.TRUE
                           : Boolean.FALSE;
                }

                // now nulls == 0;
                RowIterator it = nodes[RIGHT].getTable()
                                             .getFullIndex(session)
                                             .findFirstRow(
                                                 session,
                                                 store,
                                                 getIndexData(session, data));
                boolean result = it.next();

                if (!result) {
                    return Boolean.FALSE;
                }

                switch (opType) {
                    case OpTypes.MATCH_SIMPLE :
                    case OpTypes.MATCH_PARTIAL :
                    case OpTypes.MATCH_FULL :
                        return Boolean.TRUE;
                }

                // only one match allowed for MATCH UNIQUE xxxx
                while (true) {
                    result = it.next();

                    if (!result) {
                        break;
                    }

                    Object[] rowData = it.getCurrent();

                    if (Boolean.TRUE.equals(matchValues(session,
                            data,
                            rowData))) {
                        return Boolean.FALSE;
                    }
                }

                return Boolean.TRUE;
            }

            default : {
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
            }
        }
    }

    private Boolean testExistsCondition(Session session) {

        nodes[LEFT].materialise(session);

        return nodes[LEFT].getTable().isEmpty(session)
               ? Boolean.FALSE
               : Boolean.TRUE;
    }

    private Boolean testAllAnyCondition(Session session) {

        Object[]     rowData = nodes[LEFT].getRowValue(session);
        TableDerived td      = nodes[RIGHT].table;

        td.materialiseCorrelated(session);

        Boolean result = getAllAnyValue(session, rowData, td);

        return result;
    }

    private Boolean getAllAnyValue(
            Session session,
            Object[] data,
            TableDerived td) {

        boolean         empty     = td.isEmpty(session);
        Index           index     = td.getFullIndex(session);
        PersistentStore store     = td.getRowStore(session);
        int             nullCount = countNulls(data);
        boolean         hasNulls  = false;
        boolean         comparedNull;
        boolean         isIndexed = isIndexUsed();
        RowIterator     it;

        for (int i = 0; i < td.columnCount; i++) {
            hasNulls |= store.hasNull(i);
        }

        convertToType(
            session,
            data,
            nodes[LEFT].nodeDataTypes,
            nodes[RIGHT].nodeDataTypes);

        switch (exprSubType) {

            case OpTypes.ANY_QUANTIFIED : {
                if (empty) {
                    return Boolean.FALSE;
                }

                if (nullCount == data.length) {
                    return null;
                }

                switch (opType) {

                    case OpTypes.EQUAL :
                        if (!isIndexed) {
                            break;
                        }

                        it = index.findFirstRow(
                            session,
                            store,
                            getIndexData(session, data),
                            data.length,
                            0,
                            opType,
                            false,
                            null);

                        if (it.next()) {
                            if (nullCount == 0) {
                                return Boolean.TRUE;
                            } else {
                                return null;
                            }
                        } else {
                            if (nullCount == 0) {
                                if (!hasNulls) {
                                    return Boolean.FALSE;
                                }
                            } else {
                                return null;
                            }
                        }

                        break;

                    case OpTypes.NOT_EQUAL :
                        break;
                }

                it           = index.firstRow(store);
                comparedNull = false;

                while (it.next()) {
                    Object[] currdata = it.getCurrent();
                    Boolean  result   = compareValues(session, data, currdata);

                    if (result == null) {
                        comparedNull = true;
                        continue;
                    }

                    if (result.booleanValue()) {
                        it.release();

                        return Boolean.TRUE;
                    }
                }

                if (comparedNull) {
                    return null;
                }

                return Boolean.FALSE;
            }

            case OpTypes.ALL_QUANTIFIED : {
                if (empty) {
                    return Boolean.TRUE;
                }

                if (nullCount == data.length) {
                    return null;
                }

                switch (opType) {

                    case OpTypes.EQUAL :
                        break;

                    case OpTypes.NOT_EQUAL :
                        if (!hasNulls && isIndexed) {
                            it = index.findFirstRow(
                                session,
                                store,
                                getIndexData(session, data));

                            if (it.next()) {
                                return Boolean.FALSE;
                            } else {
                                if (nullCount == 0) {
                                    return Boolean.TRUE;
                                }
                            }
                        }

                        break;

                    case OpTypes.GREATER :
                    case OpTypes.GREATER_EQUAL :
                    case OpTypes.GREATER_EQUAL_PRE :

                        // the last row in another order is not the largest
                        if (!hasNulls && isIndexed) {
                            it = index.lastRow(session, store, 0, null);

                            it.next();

                            Object[] lastdata = it.getCurrent();

                            return compareValues(session, data, lastdata);
                        }

                        break;

                    case OpTypes.SMALLER :
                    case OpTypes.SMALLER_EQUAL :
                        if (!hasNulls && isIndexed) {
                            it = index.firstRow(store);

                            it.next();

                            Object[] firstdata = it.getCurrent();

                            return compareValues(session, data, firstdata);
                        }
                }

                it           = index.firstRow(store);
                comparedNull = false;

                while (it.next()) {
                    Object[] currdata = it.getCurrent();
                    Boolean  result   = compareValues(session, data, currdata);

                    if (result == null) {
                        comparedNull = true;
                        continue;
                    }

                    if (!result.booleanValue()) {
                        it.release();

                        return Boolean.FALSE;
                    }
                }

                if (comparedNull) {
                    return null;
                }

                return Boolean.TRUE;
            }

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }
    }

    /**
     * Converts an OR containing an AND to an AND
     */
    void distributeOr() {

        if (opType != OpTypes.OR) {
            return;
        }

        if (nodes[LEFT].opType == OpTypes.AND) {
            opType = OpTypes.AND;

            Expression temp = new ExpressionLogical(
                OpTypes.OR,
                nodes[LEFT].nodes[RIGHT],
                nodes[RIGHT]);

            nodes[LEFT].opType       = OpTypes.OR;
            nodes[LEFT].nodes[RIGHT] = nodes[RIGHT];
            nodes[RIGHT]             = temp;
        } else if (nodes[RIGHT].opType == OpTypes.AND) {
            Expression temp = nodes[LEFT];

            nodes[LEFT]  = nodes[RIGHT];
            nodes[RIGHT] = temp;

            distributeOr();

            return;
        }

        ((ExpressionLogical) nodes[LEFT]).distributeOr();
        ((ExpressionLogical) nodes[RIGHT]).distributeOr();
    }

    /**
     *
     */
    public boolean isIndexable(RangeVariable rangeVar) {

        boolean result;

        switch (opType) {

            case OpTypes.AND : {
                result = nodes[LEFT].isIndexable(rangeVar)
                         || nodes[RIGHT].isIndexable(rangeVar);

                return result;
            }

            case OpTypes.OR : {
                result = nodes[LEFT].isIndexable(rangeVar)
                         && nodes[RIGHT].isIndexable(rangeVar);

                return result;
            }

            default : {
                Expression temp = getIndexableExpression(rangeVar);

                return temp != null;
            }
        }
    }

    Expression getIndexableExpression(RangeVariable rangeVar) {

        switch (opType) {

            case OpTypes.IS_NULL :
                return nodes[LEFT].opType == OpTypes.COLUMN
                       && nodes[LEFT].isIndexable(rangeVar)
                       ? this
                       : null;

            case OpTypes.NOT :
                return nodes[LEFT].opType == OpTypes.IS_NULL
                       && nodes[LEFT].nodes[LEFT].opType == OpTypes.COLUMN
                       && nodes[LEFT].nodes[LEFT].isIndexable(rangeVar)
                       ? this
                       : null;

            case OpTypes.EQUAL :
                if (exprSubType == OpTypes.ANY_QUANTIFIED) {
                    if (nodes[RIGHT].isCorrelated()) {
                        return null;
                    }

                    boolean hasColumn = false;

                    for (int node = 0; node < nodes[LEFT].nodes.length;
                            node++) {
                        if (nodes[LEFT].nodes[node].opType == OpTypes.COLUMN
                                && nodes[LEFT].nodes[node].isIndexable(
                                    rangeVar)) {
                            hasColumn = true;
                        }

                        if (!isIndexedInSubquery(node)) {
                            return null;
                        }
                    }

                    return hasColumn
                           ? this
                           : null;
                }

            // fall through
            case OpTypes.GREATER :
            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
            case OpTypes.SMALLER :
            case OpTypes.SMALLER_EQUAL :
                if (exprSubType != 0) {
                    return null;
                }

                if (nodes[RIGHT].isCorrelated()) {
                    return null;
                }

                if (nodes[LEFT].opType == OpTypes.COLUMN
                        && nodes[LEFT].isIndexable(rangeVar)) {
                    if (nodes[RIGHT].hasReference(rangeVar)
                            || hasOtherComparison(
                                nodes[LEFT].dataType,
                                nodes[RIGHT].dataType)) {
                        return null;
                    }

                    return this;
                }

                if (nodes[LEFT].hasReference(rangeVar)) {
                    return null;
                }

                if (nodes[RIGHT].opType == OpTypes.COLUMN
                        && nodes[RIGHT].isIndexable(rangeVar)) {
                    if (hasOtherComparison(
                            nodes[RIGHT].dataType,
                            nodes[LEFT].dataType)) {
                        return null;
                    }

                    swapCondition();

                    return this;
                }

                return null;

            case OpTypes.OR :
                if (isIndexable(rangeVar)) {
                    return this;
                }

                return null;

            default :
                return null;
        }
    }

    /**
     * Called only on comparison expressions after reordering which have
     * a COLUMN left leaf
     */
    boolean isSimpleBound() {

        if (opType == OpTypes.IS_NULL) {
            return true;
        }

        if (nodes[RIGHT] != null) {
            if (nodes[RIGHT].opType == OpTypes.VALUE) {

                // also true for all parameters
                return true;
            }

            if (nodes[RIGHT].opType == OpTypes.SQL_FUNCTION) {
                if (((FunctionSQL) nodes[RIGHT]).isValueFunction()) {
                    return true;
                }
            }
        }

        return false;
    }

    boolean convertToSmaller() {

        switch (opType) {

            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER :
                swapCondition();

                return true;

            case OpTypes.SMALLER_EQUAL :
            case OpTypes.SMALLER :
                return true;

            default :
                return false;
        }
    }

    /**
     * Swap the condition with its complement
     */
    void swapCondition() {

        int i = OpTypes.EQUAL;

        switch (opType) {

            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
                i = OpTypes.SMALLER_EQUAL;
                break;

            case OpTypes.SMALLER_EQUAL :
                i = OpTypes.GREATER_EQUAL;
                break;

            case OpTypes.SMALLER :
                i = OpTypes.GREATER;
                break;

            case OpTypes.GREATER :
                i = OpTypes.SMALLER;
                break;

            case OpTypes.NOT_DISTINCT :
                i = OpTypes.NOT_DISTINCT;
                break;

            case OpTypes.EQUAL :
                break;

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }

        opType = i;

        Expression e = nodes[LEFT];

        nodes[LEFT]  = nodes[RIGHT];
        nodes[RIGHT] = e;
    }

    boolean reorderComparison(Session session, Expression parent) {

        Expression colExpression    = null;
        Expression nonColExpression = null;
        boolean    left             = false;
        boolean    replaceColumn    = false;
        int        operation        = 0;

        if (nodes[LEFT].opType == OpTypes.ADD) {
            operation = OpTypes.SUBTRACT;
            left      = true;
        } else if (nodes[LEFT].opType == OpTypes.SUBTRACT) {
            operation = OpTypes.ADD;
            left      = true;
        } else if (nodes[RIGHT].opType == OpTypes.ADD) {
            operation = OpTypes.SUBTRACT;
        } else if (nodes[RIGHT].opType == OpTypes.SUBTRACT) {
            operation = OpTypes.ADD;
        }

        if (operation == 0) {
            return false;
        }

        if (left) {
            if (nodes[LEFT].nodes[LEFT].opType == OpTypes.COLUMN) {
                colExpression    = nodes[LEFT].nodes[LEFT];
                nonColExpression = nodes[LEFT].nodes[RIGHT];
            } else if (nodes[LEFT].nodes[RIGHT].opType == OpTypes.COLUMN) {
                replaceColumn    = operation == OpTypes.ADD;
                colExpression    = nodes[LEFT].nodes[RIGHT];
                nonColExpression = nodes[LEFT].nodes[LEFT];
            }
        } else {
            if (nodes[RIGHT].nodes[LEFT].opType == OpTypes.COLUMN) {
                colExpression    = nodes[RIGHT].nodes[LEFT];
                nonColExpression = nodes[RIGHT].nodes[RIGHT];
            } else if (nodes[RIGHT].nodes[RIGHT].opType == OpTypes.COLUMN) {
                replaceColumn    = operation == OpTypes.ADD;
                colExpression    = nodes[RIGHT].nodes[RIGHT];
                nonColExpression = nodes[RIGHT].nodes[LEFT];
            }
        }

        if (colExpression == null) {
            return false;
        }

        Expression           otherExpression = left
                ? nodes[RIGHT]
                : nodes[LEFT];
        ExpressionArithmetic newArg          = null;

        if (!replaceColumn) {
            newArg = new ExpressionArithmetic(
                operation,
                otherExpression,
                nonColExpression);

            newArg.resolveTypesForArithmetic(session, parent);
        }

        if (left) {
            if (replaceColumn) {
                nodes[RIGHT]             = colExpression;
                nodes[LEFT].nodes[RIGHT] = otherExpression;

                ((ExpressionArithmetic) nodes[LEFT]).resolveTypesForArithmetic(
                    session,
                    parent);
            } else {
                nodes[LEFT]  = colExpression;
                nodes[RIGHT] = newArg;
            }
        } else {
            if (replaceColumn) {
                nodes[LEFT]               = colExpression;
                nodes[RIGHT].nodes[RIGHT] = otherExpression;

                ((ExpressionArithmetic) nodes[RIGHT]).resolveTypesForArithmetic(
                    session,
                    parent);
            } else {
                nodes[RIGHT] = colExpression;
                nodes[LEFT]  = newArg;
            }
        }

        return true;
    }

    boolean isConditionRangeVariable(RangeVariable range) {

        if (nodes[LEFT].getRangeVariable() == range) {
            return true;
        }

        return nodes[RIGHT].getRangeVariable() == range;
    }

    void getJoinRangeVariables(
            RangeVariable[] ranges,
            List<RangeVariable> list) {
        for (int i = 0; i < nodes.length; i++) {
            nodes[i].getJoinRangeVariables(ranges, list);
        }
    }

    double costFactor(Session session, RangeVariable rangeVar, int operation) {

        double cost;

        switch (opType) {

            case OpTypes.OR : {
                double leftFactor = nodes[LEFT].costFactor(
                    session,
                    rangeVar,
                    opType);
                double rightFactor = nodes[RIGHT].costFactor(
                    session,
                    rangeVar,
                    opType);

                return leftFactor + rightFactor;
            }

            case OpTypes.OVERLAPS :
            case OpTypes.IN :
            case OpTypes.MATCH_SIMPLE :
            case OpTypes.MATCH_PARTIAL :
            case OpTypes.MATCH_FULL :
            case OpTypes.MATCH_UNIQUE_SIMPLE :
            case OpTypes.MATCH_UNIQUE_PARTIAL :
            case OpTypes.MATCH_UNIQUE_FULL :
            case OpTypes.NOT_DISTINCT : {
                PersistentStore store = rangeVar.rangeTable.getRowStore(
                    session);

                cost = store.elementCount();

                if (cost < Index.minimumSelectivity) {
                    cost = Index.minimumSelectivity;
                }

                break;
            }

            case OpTypes.IS_NULL :
            case OpTypes.NOT : {
                cost = costFactorUnaryColumn(session, rangeVar);
                break;
            }

            case OpTypes.EQUAL : {
                switch (exprSubType) {

                    case OpTypes.ANY_QUANTIFIED : {
                        if (nodes[LEFT].opType == OpTypes.COLUMN
                                && nodes[LEFT].getRangeVariable() == rangeVar) {
                            cost = costFactorColumns(session, rangeVar);
                            cost *= 1024;
                            break;
                        }
                    }

                    // fall through
                    case OpTypes.ALL_QUANTIFIED : {
                        PersistentStore store = rangeVar.rangeTable.getRowStore(
                            session);

                        cost = store.elementCount();

                        if (cost < Index.minimumSelectivity) {
                            cost = Index.minimumSelectivity;
                        }

                        cost *= 1024;
                        break;
                    }

                    default :
                        cost = costFactorColumns(session, rangeVar);
                }

                break;
            }

            case OpTypes.GREATER :
            case OpTypes.GREATER_EQUAL :
            case OpTypes.GREATER_EQUAL_PRE :
            case OpTypes.SMALLER :
            case OpTypes.SMALLER_EQUAL : {
                cost = costFactorColumns(session, rangeVar);
                break;
            }

            default :
                throw Error.runtimeError(
                    ErrorCode.U_S0500,
                    "ExpressionLogical");
        }

        return cost;
    }

    double costFactorUnaryColumn(Session session, RangeVariable rangeVar) {

        if (nodes[LEFT].opType == OpTypes.COLUMN
                && nodes[LEFT].getRangeVariable() == rangeVar) {
            return nodes[LEFT].costFactor(session, rangeVar, opType);
        } else {
            PersistentStore store = rangeVar.rangeTable.getRowStore(session);
            double          cost  = store.elementCount();

            return Math.max(cost, Index.minimumSelectivity);
        }
    }

    double costFactorColumns(Session session, RangeVariable rangeVar) {

        double cost = 0;

        if (nodes[LEFT].opType == OpTypes.COLUMN
                && nodes[LEFT].getRangeVariable() == rangeVar) {
            if (!nodes[RIGHT].hasReference(rangeVar)) {
                cost = nodes[LEFT].costFactor(session, rangeVar, opType);
            }
        } else if (nodes[RIGHT].opType == OpTypes.COLUMN
                   && nodes[RIGHT].getRangeVariable() == rangeVar) {
            if (!nodes[LEFT].hasReference(rangeVar)) {
                cost = nodes[RIGHT].costFactor(session, rangeVar, opType);
            }
        } else {
            PersistentStore store = rangeVar.rangeTable.getRowStore(session);

            cost = store.elementCount();
        }

        if (cost == 0) {
            PersistentStore store = rangeVar.rangeTable.getRowStore(session);

            cost = store.elementCount();
        }

        if (cost < Index.minimumSelectivity) {
            cost = Index.minimumSelectivity;
        }

        return cost;
    }

    public void setNoOptimisation() {

        super.setNoOptimisation();

        if (opType == OpTypes.EQUAL) {
            if (exprSubType == OpTypes.ANY_QUANTIFIED) {
                exprSubType  = 0;
                opType       = OpTypes.IN;
                isQuantified = false;
            }
        }
    }
}
