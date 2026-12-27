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

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.lib.StringUtil;

/**
 * Finds the constraints that have generated names, such as SYS_FK_10094, when
 * the statements in the .log are executed again.<p>
 *
 * The .script has these constraints without their names, and the replay of the
 * .log generates other numbers than before. The name in a logged statement,
 * such as ALTER TABLE ... DROP CONSTRAINT SYS_FK_10094, can therefore belong
 * to no constraint, or to another one.<p>
 *
 * So a comment at the end of the logged statement says which constraint it is:
 * its name, schema, table (or domain), definition, and its position among the
 * constraints of the table with the same definition. Before the replay of the
 * statement, that constraint gets the name. Older versions ignore the comment.
 * <p>
 *
 * The .script has the specific names of routines, such as F_10106, and only
 * CREATE FUNCTION and CREATE PROCEDURE are logged with the name.
 *
 * @since 2.7.5
 */
public final class LoggedNames {

    private static final String start = "/*CONSTRAINT ";
    private static final String end   = "*/";

    //
    private static final String routineStart = "/*SPECIFIC ";

    // the names in the comment
    private static final int NAME       = 0;
    private static final int SCHEMA     = 1;
    private static final int TYPE       = 2;
    private static final int PARENT     = 3;
    private static final int DEFINITION = 4;
    private static final int POSITION   = 5;
    private static final int COUNT      = 6;
    private static final int partCount  = 7;

    private LoggedNames() {}

    /**
     * Returns the text to log for a statement with the comment from
     * the methods below, or null. A comment of the user must not be taken for
     * ours.
     */
    public static String getStatement(String sql, String comment) {

        if (comment != null) {
            return sql + ' ' + comment;
        }

        return getParts(sql) == null && getRoutineName(sql) == null
               ? sql
               : sql + " /**/";
    }

    /**
     * Returns the comment for a statement that uses the constraint, null if
     * its name is not a generated one. Must be used before the statement is
     * executed.
     */
    static String getComment(Session session, HsqlName name) {

        if (name.type != SchemaObject.CONSTRAINT
                || name.schema == null
                || !name.isReservedName()) {
            return null;
        }

        SchemaManager manager = session.database.schemaManager;
        Constraint constraint = (Constraint) manager.findSchemaObject(name);

        if (constraint == null) {
            return null;
        }

        HsqlName     parent      = constraint.getName().parent;
        Constraint[] constraints = getConstraints(manager, parent);
        String       definition  = getDefinition(constraint);
        int          position    = 0;
        int          count       = 0;

        for (int i = 0; i < constraints.length; i++) {
            if (constraints[i] == constraint) {
                position = count;
            }

            if (definition.equals(getDefinition(constraints[i]))) {
                count++;
            }
        }

        StringBuilder sb = new StringBuilder(start);

        sb.append(encode(name.name))
          .append(' ')
          .append(encode(name.schema.name))
          .append(' ')
          .append(parent.type)
          .append(' ')
          .append(encode(parent.name))
          .append(' ')
          .append(definition)
          .append(' ')
          .append(position)
          .append(' ')
          .append(count)
          .append(end);

        return sb.toString();
    }

    /**
     * Returns the comment for a statement that has created the routine.
     */
    static String getComment(Routine routine) {
        return routineStart + encode(routine.getSpecificName().name) + end;
    }

    /**
     * Gives the constraint in the comment of a logged statement the name that
     * it had when the statement was logged, and keeps the name in that of a
     * CREATE FUNCTION or PROCEDURE for the execution. Returns the statement
     * without the comment.
     */
    public static String setNames(Session session, String sql) {

        String routineName = getRoutineName(sql);

        session.sessionData.loggedRoutineName = routineName;

        if (routineName != null) {
            return sql.substring(0, sql.lastIndexOf(routineStart));
        }

        String[] parts = getParts(sql);

        if (parts == null) {
            return sql;
        }

        setName(session, parts);

        return sql.substring(0, sql.lastIndexOf(start));
    }

    private static void setName(Session session, String[] parts) {

        SchemaManager manager = session.database.schemaManager;
        HsqlName      schema  = manager.findSchemaHsqlName(
            decode(parts[SCHEMA]));

        if (schema == null) {
            return;
        }

        SchemaObject parent = manager.findSchemaObject(
            decode(parts[PARENT]),
            schema.name,
            Integer.parseInt(parts[TYPE]));

        if (parent == null) {
            return;
        }

        Constraint[] constraints = getConstraints(manager, parent.getName());
        Constraint   constraint  = null;
        int          position    = Integer.parseInt(parts[POSITION]);
        int          count       = 0;

        for (int i = 0; i < constraints.length; i++) {
            if (parts[DEFINITION].equals(getDefinition(constraints[i]))) {
                if (count == position) {
                    constraint = constraints[i];
                }

                count++;
            }
        }

        String name = decode(parts[NAME]);

        // not the wrong one when the table is not the same
        if (constraint == null
                || count != Integer.parseInt(parts[COUNT])
                || constraint.getName().name.equals(name)) {
            return;
        }

        manager.renameSchemaObject(
            constraint.getName(),
            session.database.nameManager.newHsqlName(
                schema,
                name,
                !HsqlName.isRegularIdentifier(name),
                SchemaObject.CONSTRAINT));
    }

    private static Constraint[] getConstraints(
            SchemaManager manager,
            HsqlName parent) {

        SchemaObject object = manager.findSchemaObject(parent);

        return object instanceof Table
               ? ((Table) object).getConstraints()
               : ((org.hsqldb.types.Type) object).userTypeModifier
                       .getConstraints();
    }

    /**
     * Returns what the constraint is, the same after the .script is read. The
     * SQL of a CHECK may not be, but these are always in the same order.
     */
    private static String getDefinition(Constraint c) {

        switch (c.getConstraintType()) {

            case SchemaObject.ConstraintTypes.PRIMARY_KEY :
                return "PRIMARY";

            case SchemaObject.ConstraintTypes.UNIQUE :
                return "UNIQUE:" + StringUtil.getList(
                    c.getMainColumns(),
                    ",",
                    "");

            case SchemaObject.ConstraintTypes.FOREIGN_KEY : {
                HsqlName main = c.getMain().getName();

                return "FOREIGN:" + StringUtil.getList(
                    c.getRefColumns(),
                    ",",
                    "") + ':' + encode(main.schema.name) + '.'
                        + encode(main.name) + ':' + StringUtil.getList(
                            c.getMainColumns(),
                            ",",
                            "");
            }

            case SchemaObject.ConstraintTypes.CHECK :
                return c.isNotNull()
                       ? "NOTNULL:" + c.notNullColumnIndex
                       : "CHECK";

            default :
                return "";
        }
    }

    /**
     * Returns the parts of the comment at the end of the statement, null if
     * there is none.
     */
    private static String[] getParts(String sql) {

        // the text log of an encrypted database has a line end here
        sql = sql.trim();

        int index = sql.lastIndexOf(start);

        if (index == -1 || !sql.endsWith(end)) {
            return null;
        }

        String   text  = sql.substring(index + start.length(),
                                       sql.length() - end.length());
        String[] parts = StringUtil.split(text, " ");

        if (parts.length != partCount) {
            return null;
        }

        return isNumber(parts[TYPE])
               && isNumber(parts[POSITION])
               && isNumber(parts[COUNT])
               ? parts
               : null;
    }

    /**
     * Returns the specific name in the comment at the end of the statement,
     * null if there is none.
     */
    private static String getRoutineName(String sql) {

        sql = sql.trim();

        int index = sql.lastIndexOf(routineStart);

        if (index == -1 || !sql.endsWith(end)) {
            return null;
        }

        String text = sql.substring(index + routineStart.length(),
                                    sql.length() - end.length());

        return text.indexOf(' ') == -1
               ? decode(text)
               : null;
    }

    private static boolean isNumber(String s) {

        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }

        return !s.isEmpty() && s.length() < 10;
    }

    /**
     * Returns the name with $ and four digits for the characters that can't be
     * in the comment.
     */
    private static String encode(String name) {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);

            if (c >= 'A' && c <= 'Z'
                    || c >= 'a' && c <= 'z'
                    || c >= '0' && c <= '9'
                    || c == '_') {
                sb.append(c);
            } else {
                sb.append('$')
                  .append(Integer.toHexString(0x10000 + c).substring(1));
            }
        }

        return sb.toString();
    }

    private static String decode(String text) {

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);

            if (c == '$') {
                c = (char) Integer.parseInt(text.substring(i + 1, i + 5), 16);
                i += 4;
            }

            sb.append(c);
        }

        return sb.toString();
    }
}
