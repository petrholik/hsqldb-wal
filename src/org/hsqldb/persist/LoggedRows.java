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



package org.hsqldb.persist;

import org.hsqldb.Database;
import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.Session;
import org.hsqldb.Table;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.navigator.RowIterator;
import org.hsqldb.scriptio.ScriptReaderBase;
import org.hsqldb.scriptio.ScriptWriterBase;
import org.hsqldb.scriptio.StatementLineTypes;
import org.hsqldb.types.Type;

/**
 * The data that a schema statement has added to a table and that its replay
 * from the .log would not make again: the ids of new LOBs, the current time,
 * random values, or numbers given to rows in no particular order.<p>
 *
 * The data is logged after the statement: either all the rows of the table, or
 * one row with the defaults of the added columns when they are the same for
 * the whole table. A COMMIT ends the rows. The statement has a comment at its
 * end which says that they follow. Nothing is logged between them.<p>
 *
 * In the replay, the statement reads its data from the log. When the log ends
 * before the COMMIT, the statement was not finished and it is not done.
 *
 * @since 2.7.5
 */
public final class LoggedRows {

    private static final String rowsFollow     = "/*ROWS FOLLOW*/";
    private static final String defaultsFollow = "/*DEFAULTS FOLLOW*/";

    //
    private final boolean  isAllRows;
    private final HsqlName tableName;
    private final Type[]   types;
    private final Object[] defaults;

    // for the replay
    private final ScriptReaderBase reader;
    private final Session          session;
    private boolean                isEnded;
    private boolean                isIncomplete;

    private LoggedRows(
            boolean isAllRows,
            HsqlName tableName,
            Type[] types,
            Object[] defaults,
            ScriptReaderBase reader,
            Session session) {

        this.isAllRows = isAllRows;
        this.tableName = tableName;
        this.types     = types;
        this.defaults  = defaults;
        this.reader    = reader;
        this.session   = session;
    }

    /**
     * All the rows that the table has at the end of the statement.
     */
    public static LoggedRows newAllRows(HsqlName tableName) {
        return new LoggedRows(true, tableName, null, null, null, null);
    }

    /**
     * The defaults of the added columns.
     */
    public static LoggedRows newDefaults(
            HsqlName tableName,
            Type[] types,
            Object[] defaults) {
        return new LoggedRows(false, tableName, types, defaults, null, null);
    }

    /**
     * Returns the data to be read by a logged statement, null if it has none.
     */
    static LoggedRows newReplay(
            String sql,
            ScriptReaderBase reader,
            Session session) {

        // the text log of an encrypted database has a line end here
        sql = sql.trim();

        boolean isAllRows = sql.endsWith(rowsFollow);

        if (!isAllRows && !sql.endsWith(defaultsFollow)) {
            return null;
        }

        return new LoggedRows(isAllRows, null, null, null, reader, session);
    }

    /**
     * Returns the text to log for a statement without data. A comment of the
     * user must not be taken for one of those above.
     */
    static String getStatement(String sql) {

        String text = sql.trim();

        return text.endsWith(rowsFollow) || text.endsWith(defaultsFollow)
               ? sql + " /**/"
               : sql;
    }

    public boolean isAllRows() {
        return isAllRows;
    }

    public HsqlName getTableName() {
        return tableName;
    }

    /**
     * Writes the statement and its data.
     */
    void write(
            Database database,
            Session session,
            String sql,
            ScriptWriterBase writer) {

        writer.writeLogStatement(
            session,
            sql + ' ' + (isAllRows
                         ? rowsFollow
                         : defaultsFollow));

        if (isAllRows) {
            Table table = database.schemaManager.getUserTable(tableName);
            RowIterator it = table.rowIterator(table.getRowStore(session));

            while (it.next()) {
                writer.writeStatementRow(
                    session,
                    tableName,
                    table.getColumnTypes(),
                    it.getCurrentRow().getData());
            }
        } else {
            writer.writeStatementRow(session, tableName, types, defaults);
        }

        writer.writeCommitStatement(session);
    }

    /**
     * Returns the next row from the log, null after the last one.
     */
    public Object[] read(Type[] types) {

        if (isEnded) {
            return null;
        }

        int sessionNumber = reader.getSessionNumber();

        if (!reader.readStatementRow(session, types)) {
            isIncomplete = true;

            throw Error.error(
                ErrorCode.ERROR_IN_LOG_FILE,
                "the rows of the statement are not complete");
        }

        if (reader.getSessionNumber() == sessionNumber) {
            switch (reader.getStatementType()) {

                case StatementLineTypes.COMMIT_STATEMENT :
                    isEnded = true;

                    return null;

                case StatementLineTypes.INSERT_STATEMENT :
                    return reader.getData();
            }
        }

        throw Error.error(
            ErrorCode.ERROR_IN_LOG_FILE,
            "no row of the statement at record " + reader.getLineNumber());
    }

    /**
     * Returns the defaults of the added columns from the log.
     */
    public Object[] readDefaults(Type[] types) {

        Object[] row = read(types);

        if (row == null || read(types) != null) {
            throw Error.error(
                ErrorCode.ERROR_IN_LOG_FILE,
                "no defaults at record " + reader.getLineNumber());
        }

        return row;
    }

    /**
     * Returns true if the statement has read all its data.
     */
    boolean isEnded() {
        return isEnded;
    }

    /**
     * Returns true if the log ended before the data of the statement did.
     */
    boolean isIncomplete() {
        return isIncomplete;
    }
}
