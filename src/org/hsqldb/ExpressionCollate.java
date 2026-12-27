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

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.HsqlNameManager.SimpleName;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.lib.Set;
import org.hsqldb.types.CharacterType;
import org.hsqldb.types.Collation;
import org.hsqldb.types.Type;
import org.hsqldb.types.Types;

/**
 * A value with a COLLATE clause. The value is the same, only its type has
 * another collation. The collation is explicit, so it has precedence over the
 * collations of columns.<p>
 *
 * The clause of a sort specification or of a grouping column is not used as an
 * expression, the collation is an attribute of the ordering and grouping.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.5
 * @since 2.7.5
 */
public class ExpressionCollate extends Expression {

    ExpressionCollate(Expression e, Collation collation) {

        super(OpTypes.COLLATE);

        nodes          = new Expression[]{ e };
        this.collation = collation;
    }

    public String getSQL() {

        StringBuilder sb = new StringBuilder(64);

        sb.append('(')
          .append(getContextSQL(nodes[LEFT]))
          .append(' ')
          .append(collation.getCollateSQL())
          .append(')');

        return sb.toString();
    }

    protected String describe(Session session, int blanks) {

        StringBuilder sb = new StringBuilder(64);

        sb.append('\n');

        for (int i = 0; i < blanks; i++) {
            sb.append(' ');
        }

        sb.append(collation.getCollateSQL())
          .append(" arg=[")
          .append(nodes[LEFT].describe(session, blanks + 1))
          .append(']');

        return sb.toString();
    }

    /**
     * The column of the result has the name of the column.
     */
    String getAlias() {

        return alias == null
               ? nodes[LEFT].getAlias()
               : alias.name;
    }

    SimpleName getSimpleName() {

        return alias == null
               ? nodes[LEFT].getSimpleName()
               : alias;
    }

    void collectObjectNames(Set<HsqlName> set) {

        super.collectObjectNames(set);

        if (!SqlInvariants.isSchemaNameSystem(collation.getName())) {
            set.add(collation.getName());
        }
    }

    boolean equals(Expression other) {
        return super.equals(other)
               && collation.getName()
                  == ((ExpressionCollate) other).collation.getName();
    }

    public void resolveTypes(Session session, Expression parent) {

        Expression e = nodes[LEFT];

        e.resolveTypes(session, this);

        if (e.dataType == null) {
            e.dataType = e.isUnresolvedParam()
                         ? CharacterType.getCharacterType(
                             Types.SQL_VARCHAR,
                             Integer.MAX_VALUE)
                         : Type.SQL_VARCHAR_DEFAULT;
        }

        if (e.dataType.isCharacterType()) {
            dataType = Type.getType(e.dataType, collation);
        } else if (isOpening(session)) {

            // the clause was ignored by the older versions
            dataType = e.dataType;
        } else {
            throw Error.error(
                ErrorCode.X_2H000,
                collation.getName().statementName);
        }
    }

    public Object getValue(Session session) {
        return nodes[LEFT].getValue(session);
    }
}
