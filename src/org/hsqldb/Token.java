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

import org.hsqldb.lib.StringConverter;
import org.hsqldb.types.Type;

/**
 * Token created by Scanner.<p>
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.3
 * @since 1.9.0
 */
public class Token {

    String  tokenString = "";
    int     tokenType   = Tokens.X_UNKNOWN_TOKEN;
    Type    dataType;
    Object  tokenValue;
    String  namePrefix;
    String  namePrePrefix;
    String  namePrePrePrefix;
    String  charsetSchema;
    String  charsetName;
    String  fullString;
    int     lobMultiplierType = Tokens.X_UNKNOWN_TOKEN;
    boolean isDelimiter;
    boolean isDelimitedIdentifier;
    boolean isDelimitedPrefix;
    boolean isDelimitedPrePrefix;
    boolean isDelimitedPrePrePrefix;
    boolean isUndelimitedIdentifier;
    boolean hasIrregularChar;
    boolean isReservedIdentifier;
    boolean isCoreReservedIdentifier;
    boolean isHostParameter;
    boolean isMalformed;

    //
    int     position;
    Object  expression;
    boolean hasColumnList;
    boolean isOmitted;
    String  alias;
    String  suffix;

    void reset() {

        tokenString              = "";
        tokenType                = Tokens.X_UNKNOWN_TOKEN;
        dataType                 = null;
        tokenValue               = null;
        namePrefix               = null;
        namePrePrefix            = null;
        namePrePrePrefix         = null;
        charsetSchema            = null;
        charsetName              = null;
        fullString               = null;
        lobMultiplierType        = Tokens.X_UNKNOWN_TOKEN;
        isDelimiter              = false;
        isDelimitedIdentifier    = false;
        isDelimitedPrefix        = false;
        isDelimitedPrePrefix     = false;
        isDelimitedPrePrePrefix  = false;
        isUndelimitedIdentifier  = false;
        hasIrregularChar         = false;
        isReservedIdentifier     = false;
        isCoreReservedIdentifier = false;
        isHostParameter          = false;
        isMalformed              = false;

        //
        expression    = null;
        hasColumnList = false;
        isOmitted     = false;
        alias         = null;
        suffix        = null;
    }

    Token duplicate() {

        Token token = new Token();

        copyTo(token);

        return token;
    }

    private void copyTo(Token token) {

        token.tokenString              = tokenString;
        token.tokenType                = tokenType;
        token.dataType                 = dataType;
        token.tokenValue               = tokenValue;
        token.namePrefix               = namePrefix;
        token.namePrePrefix            = namePrePrefix;
        token.namePrePrePrefix         = namePrePrePrefix;
        token.charsetSchema            = charsetSchema;
        token.charsetName              = charsetName;
        token.fullString               = fullString;
        token.lobMultiplierType        = lobMultiplierType;
        token.isDelimiter              = isDelimiter;
        token.isDelimitedIdentifier    = isDelimitedIdentifier;
        token.isDelimitedPrefix        = isDelimitedPrefix;
        token.isDelimitedPrePrefix     = isDelimitedPrePrefix;
        token.isDelimitedPrePrePrefix  = isDelimitedPrePrePrefix;
        token.isUndelimitedIdentifier  = isUndelimitedIdentifier;
        token.hasIrregularChar         = hasIrregularChar;
        token.isReservedIdentifier     = isReservedIdentifier;
        token.isCoreReservedIdentifier = isCoreReservedIdentifier;
        token.isHostParameter          = isHostParameter;
        token.isMalformed              = isMalformed;
    }

    public String getFullString() {
        return fullString;
    }

    public void setExpression(SchemaObject expression) {
        this.expression = expression;
    }

    public void setExpression(Expression expression) {
        this.expression = expression;
    }

    public void setWithColumnList() {
        hasColumnList = true;
    }

    /**
     * Sets the name of the subquery that ends with this token.
     */
    void setAlias(String name) {
        alias = name;
    }

    /**
     * Sets SQL that is written after this token and the name of a subquery.
     */
    void setSuffix(String sql) {
        suffix = sql;
    }

    void setOmitted() {
        isOmitted = true;
    }

    String getSQL() {

        String sql = getTokenSQL();

        if (alias != null) {
            sql += (isDelimiter
                    ? ""
                    : " ") + Tokens.T_AS + ' ' + alias;
        }

        if (suffix != null) {
            sql += (isDelimiter && alias == null
                    ? ""
                    : " ") + suffix;
        }

        return sql;
    }

    /**
     * Returns true if no space is needed after the text of getSQL().
     */
    private boolean endsWithDelimiter() {

        if (suffix != null) {
            return suffix.endsWith(Tokens.T_CLOSEBRACKET);
        }

        return isDelimiter && alias == null;
    }

    private String getTokenSQL() {

        if (expression instanceof ExpressionColumn) {
            String columns = ((ExpressionColumn) expression).getColumnListSQL();

            if (columns == null) {
                columns = Tokens.T_ASTERISK;
            }

            switch (tokenType) {

                case Tokens.ASTERISK :
                    return ' ' + columns + ' ';

                case Tokens.TABLE :
                    isDelimiter = false;

                    return Tokens.T_SELECT + ' ' + columns + ' '
                           + Tokens.T_FROM;

                case Tokens.OPENBRACKET :

                    // a joined table with a name
                    return Tokens.T_OPENBRACKET + Tokens.T_SELECT + ' '
                           + columns + ' ' + Tokens.T_FROM + ' ';

                default :
            }
        } else if (expression instanceof Type) {
            isDelimiter = false;

            Type type = (Type) expression;

            if (type.isDistinctType() || type.isDomainType()) {
                return type.getName().getSchemaQualifiedStatementName();
            }

            return type.getTypeDefinition();
        } else if (expression instanceof ColumnSchema) {
            isDelimiter = false;

            ColumnSchema column = (ColumnSchema) expression;

            return column.getName().getSchemaQualifiedStatementName();
        } else if (expression instanceof SchemaObject) {
            isDelimiter = false;

            // INSERT in a MERGE statement has no name of the table
            String nameString = tokenType == Tokens.INSERT
                                ? Tokens.T_INSERT
                                : ((SchemaObject) expression).getName()
                                        .getSchemaQualifiedStatementName();

            if (hasColumnList) {
                Table table = ((Table) expression);

                nameString += table.getColumnListSQL(
                    table.defaultColumnMap,
                    table.defaultColumnMap.length);
            }

            return nameString;
        }

        if (namePrefix == null && isUndelimitedIdentifier) {
            return tokenString;
        }

        if (tokenType == Tokens.X_VALUE) {
            return dataType.convertToSQLString(tokenValue);
        }

        // a length with a letter, such as 1K, has no tokenString
        if (tokenType == Tokens.X_LOB_SIZE) {
            return fullString;
        }

        StringBuilder sb = new StringBuilder();

        if (namePrePrefix != null) {
            if (isDelimitedPrePrefix) {
                sb.append(getQuoted(namePrePrefix));
            } else {
                sb.append(namePrePrefix);
            }

            sb.append('.');
        }

        if (namePrefix != null) {
            if (isDelimitedPrefix) {
                sb.append(getQuoted(namePrefix));
            } else {
                sb.append(namePrefix);
            }

            sb.append('.');
        }

        if (isDelimitedIdentifier) {
            sb.append(getQuoted(tokenString));

            isDelimiter = false;
        } else {
            sb.append(tokenString);
        }

        return sb.toString();
    }

    private static String getQuoted(String name) {
        return StringConverter.toQuotedString(name, '"', true);
    }

    static String getSQL(Token[] tokens) {

        boolean       wasDelimiter = true;
        StringBuilder sb           = new StringBuilder();

        for (int i = 0; i < tokens.length; i++) {
            if (tokens[i].isOmitted) {
                continue;
            }

            String sql = tokens[i].getSQL();

            if (!tokens[i].isDelimiter && !wasDelimiter) {
                sb.append(' ');
            }

            sb.append(sql);

            wasDelimiter = tokens[i].endsWithDelimiter();
        }

        return sb.toString();
    }

    static Object[] getSimplifiedTokens(Token[] tokens) {

        Object[] array = new Object[tokens.length];

        for (int i = 0; i < tokens.length; i++) {
            if (tokens[i].expression == null) {
                array[i] = tokens[i].getSQL();
            } else {
                array[i] = tokens[i].expression;
            }
        }

        return array;
    }
}
