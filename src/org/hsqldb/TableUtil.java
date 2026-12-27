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
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.types.ArrayType;
import org.hsqldb.types.CharacterType;
import org.hsqldb.types.Type;
import org.hsqldb.types.Types;

/*
 * Utility functions to set up special tables.
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.3.3
 * @since 1.9.0
 */
public class TableUtil {

    static Table newSingleColumnTable(
            Database database,
            HsqlName tableName,
            int tableType,
            HsqlName colName,
            Type colType) {

        TableDerived table;

        table = new TableDerived(database, tableName, tableType);

        ColumnSchema column = new ColumnSchema(
            colName,
            colType,
            false,
            true,
            null);

        table.addColumn(column);
        table.createPrimaryKeyConstraint(table.getName(), new int[]{ 0 }, true);

        return table;
    }

    public static void addAutoColumns(Table table, Type[] colTypes) {

        for (int i = 0; i < colTypes.length; i++) {
            ColumnSchema column = new ColumnSchema(
                HsqlNameManager.getAutoColumnName(i),
                colTypes[i],
                true,
                false,
                null);

            table.addColumnNoCheck(column);
        }
    }

    public static void setColumnsInSchemaTable(
            Table table,
            HsqlName[] columnNames,
            Type[] columnTypes) {

        for (int i = 0; i < columnNames.length; i++) {
            HsqlName columnName = columnNames[i];

            columnName = table.database.nameManager.newColumnSchemaHsqlName(
                table.getName(),
                columnName);

            ColumnSchema column = new ColumnSchema(
                columnName,
                columnTypes[i],
                true,
                false,
                null);

            table.addColumn(column);
        }

        table.setColumnStructures();
    }

    /**
     * Returns the type for a column of a table that is made from the type of
     * an expression, which can also be a column of a view. An empty string has
     * the length 0 and an empty array has no type of its elements. A column
     * cannot be defined with such types, nor with an array of LOBs.
     */
    static Type getColumnType(Database database, Type type) {

        switch (type.typeCode) {

            case Types.SQL_CHAR :
            case Types.SQL_VARCHAR :
                if (type.precision == 0) {
                    return CharacterType.getCharacterType(
                        Types.SQL_VARCHAR,
                        Type.SQL_VARCHAR_DEFAULT.precision,
                        type.getCollation());
                }

                return type;

            case Types.SQL_BINARY :
            case Types.SQL_VARBINARY :
                return type.precision == 0
                       ? Type.SQL_VARBINARY_DEFAULT
                       : type;

            case Types.SQL_BIT :
            case Types.SQL_BIT_VARYING :
                return type.precision == 0
                       ? Type.SQL_BIT_VARYING_MAX_LENGTH
                       : type;

            case Types.SQL_ARRAY :
                Type elementType = type.collectionBaseType();
                Type newType;

                if (elementType == null
                        || elementType.typeCode == Types.SQL_ALL_TYPES) {
                    if (database.sqlEnforceTypes) {
                        throw Error.error(ErrorCode.X_42567);
                    }

                    newType = Type.SQL_VARCHAR_DEFAULT;
                } else if (elementType.isLobType()) {
                    throw Error.error(ErrorCode.X_42534);
                } else {
                    newType = getColumnType(database, elementType);

                    if (newType.userTypeModifier != null) {
                        newType                  = newType.duplicate();
                        newType.userTypeModifier = null;
                    }
                }

                return newType == elementType
                       ? type
                       : new ArrayType(newType, type.arrayLimitCardinality());

            default :
                return type;
        }
    }
}
