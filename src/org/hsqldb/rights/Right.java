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


package org.hsqldb.rights;

import java.util.Arrays;

import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.SchemaObject;
import org.hsqldb.Table;
import org.hsqldb.Tokens;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.lib.HashSet;
import org.hsqldb.lib.HsqlArrayList;
import org.hsqldb.lib.IntKeyHashMap;
import org.hsqldb.lib.OrderedHashSet;

/**
 * Represents the set of rights on a database object
 *
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 *
 * @version 2.7.3
 * @since 1.9.0
 */
public final class Right {

    boolean                               isFull;
    boolean                               isFullSelect;
    boolean                               isFullInsert;
    boolean                               isFullUpdate;
    boolean                               isFullDelete;
    boolean                               isFullReferences;
    boolean                               isFullTrigger;
    boolean                               isFullExecute;     // in temp object
    boolean                               isFullUsage;       // ditto
    private HsqlArrayList<GrantPart>      grantParts;        // ditto
    OrderedHashSet<HsqlName>              selectColumnSet;
    OrderedHashSet<HsqlName>              insertColumnSet;
    OrderedHashSet<HsqlName>              updateColumnSet;
    OrderedHashSet<HsqlName>              referencesColumnSet;
    OrderedHashSet<HsqlName>              triggerColumnSet;

    // the parts of each right with a FILTER, no value for a right without it
    private IntKeyHashMap<HsqlArrayList<RowRight>> rowRights;

    //
    Right   grantableRights;
    Grantee grantor;
    Grantee grantee;

    //
    static final OrderedHashSet<Right> emptySet   = new OrderedHashSet<>();
    public static final Right          fullRights = new Right(true);
    static final Right                 noRights   = new Right();

    static {
        fullRights.grantor = GranteeManager.systemAuthorisation;
    }

    public static final String[] tablePrivilegeNames = {
        Tokens.T_SELECT, Tokens.T_INSERT, Tokens.T_UPDATE, Tokens.T_DELETE,
        Tokens.T_REFERENCES, Tokens.T_TRIGGER
    };
    public static final int[]    tablePrivilegeTypes = {
        GrantConstants.SELECT, GrantConstants.INSERT, GrantConstants.UPDATE,
        GrantConstants.DELETE, GrantConstants.REFERENCES, GrantConstants.TRIGGER
    };
    private static final int[]   rowPrivilegeTypes = {
        GrantConstants.SELECT, GrantConstants.INSERT, GrantConstants.UPDATE,
        GrantConstants.DELETE
    };

    public Right() {
        this.isFull = false;
    }

    public Right(boolean full) {
        isFull = full;
    }

    /**
     * All the rights to a table, but not as the ALL of the owner, so that the
     * rows can be limited by a FILTER.
     */
    public static Right newAllTableRights() {

        Right right = new Right();

        for (int type : tablePrivilegeTypes) {
            right.addGrantPart(type, null, null);
        }

        return right;
    }

    public boolean isFull() {
        return isFull;
    }

    public Grantee getGrantor() {
        return grantor;
    }

    public Grantee getGrantee() {
        return grantee;
    }

    public Right getGrantableRights() {
        return grantableRights == null
               ? noRights
               : grantableRights;
    }

    Right duplicate() {

        Right right = new Right();

        right.add(this);

        return right;
    }

    /**
     * Sets the same FILTER for all the rights to the rows. The filters are
     * stored as SQL and compiled for each statement that uses them.
     */
    public void setFilterSQL(String sql) {

        for (int i = 0; i < grantParts.size(); i++) {
            grantParts.get(i).filterSQL = sql;
        }
    }

    private boolean isFull(int type) {

        if (isFull) {
            return true;
        }

        switch (type) {

            case GrantConstants.SELECT :
                return isFullSelect;

            case GrantConstants.INSERT :
                return isFullInsert;

            case GrantConstants.UPDATE :
                return isFullUpdate;

            case GrantConstants.DELETE :
                return isFullDelete;

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "Right");
        }
    }

    private OrderedHashSet<HsqlName> getColumnSet(int type) {

        switch (type) {

            case GrantConstants.SELECT :
                return selectColumnSet;

            case GrantConstants.INSERT :
                return insertColumnSet;

            case GrantConstants.UPDATE :
                return updateColumnSet;

            default :
                return null;
        }
    }

    /**
     * The parts of a right with their filters. A right without a FILTER is a
     * single part.
     */
    private HsqlArrayList<RowRight> getRowRights(int type) {

        HsqlArrayList<RowRight> list = rowRights == null
                                       ? null
                                       : rowRights.get(type);

        if (list != null) {
            return list;
        }

        list = new HsqlArrayList<>();

        if (isFull(type)) {
            list.add(new RowRight(null, null));
        } else if (getColumnSet(type) != null) {
            list.add(new RowRight(getColumnSet(type), null));
        }

        return list;
    }

    /**
     * Joins the parts with the same FILTER and leaves out those that another
     * part without a FILTER contains.
     */
    private void setRowRights(int type, HsqlArrayList<RowRight> parts) {

        HsqlArrayList<RowRight>  list       = new HsqlArrayList<>();
        OrderedHashSet<HsqlName> unfiltered = new OrderedHashSet<>();
        boolean                  hasFilter  = false;

        for (int i = 0; i < parts.size(); i++) {
            RowRight part = parts.get(i);

            if (part.filterSQL == null) {
                if (part.columns == null) {
                    parts = new HsqlArrayList<>();
                    break;
                }

                unfiltered.addAll(part.columns);
            }
        }

        partLoop:
        for (int i = 0; i < parts.size(); i++) {
            RowRight                 part    = parts.get(i);
            OrderedHashSet<HsqlName> columns = null;

            if (part.columns != null) {
                columns = new OrderedHashSet<>();

                columns.addAll(part.columns);

                if (part.filterSQL != null) {
                    columns.removeAll(unfiltered);
                }

                if (columns.isEmpty()) {
                    continue;
                }
            }

            hasFilter |= part.filterSQL != null;

            for (int j = 0; j < list.size(); j++) {
                RowRight other = list.get(j);

                if (other.hasFilterSQL(part.filterSQL)) {
                    if (columns != null && other.columns != null) {
                        columns.addAll(other.columns);
                    } else {
                        columns = null;
                    }

                    list.set(j, new RowRight(columns, part.filterSQL));
                    continue partLoop;
                }
            }

            list.add(new RowRight(columns, part.filterSQL));
        }

        if (hasFilter) {
            if (rowRights == null) {
                rowRights = new IntKeyHashMap<>();
            }

            rowRights.put(type, list);
        } else if (rowRights != null) {
            rowRights.remove(type);
        }
    }

    private void addRowRights(Right right) {

        if (rowRights == null && right.rowRights == null) {
            return;
        }

        for (int type : rowPrivilegeTypes) {
            HsqlArrayList<RowRight> list = new HsqlArrayList<>();

            list.addAll(getRowRights(type));
            list.addAll(right.getRowRights(type));
            setRowRights(type, list);
        }
    }

    private void removeRowRights(Table table, Right right) {

        for (int type : rowPrivilegeTypes) {
            OrderedHashSet<HsqlName> removed = right.getColumnSet(type);
            HsqlArrayList<RowRight>  list    = new HsqlArrayList<>();
            HsqlArrayList<RowRight>  parts   = getRowRights(type);

            if (right.isFull(type)) {
                parts = list;
            }

            for (int i = 0; i < parts.size(); i++) {
                RowRight part = parts.get(i);

                if (removed != null) {
                    OrderedHashSet<HsqlName> columns = new OrderedHashSet<>();

                    columns.addAll(part.columns == null
                                   ? table.getColumnNameSet()
                                   : part.columns);
                    columns.removeAll(removed);

                    if (columns.isEmpty()) {
                        continue;
                    }

                    part = new RowRight(columns, part.filterSQL);
                }

                list.add(part);
            }

            setRowRights(type, list);
        }
    }

    private void updateRowRights(Table table) {

        for (int type : rowPrivilegeTypes) {
            HsqlArrayList<RowRight> list  = new HsqlArrayList<>();
            HsqlArrayList<RowRight> parts = getRowRights(type);

            for (int i = 0; i < parts.size(); i++) {
                RowRight                 part    = parts.get(i);
                OrderedHashSet<HsqlName> columns = getCurrentColumns(
                    table,
                    part.columns);

                if (columns != null || part.columns == null) {
                    list.add(new RowRight(columns, part.filterSQL));
                }
            }

            setRowRights(type, list);
        }
    }

    /**
     * Supports column level GRANT
     */
    void add(Right right) {

        if (isFull) {
            return;
        }

        if (right.isFull) {
            clear();

            isFull = true;

            return;
        }

        addRowRights(right);

        isFullSelect     |= right.isFullSelect;
        isFullInsert     |= right.isFullInsert;
        isFullUpdate     |= right.isFullUpdate;
        isFullReferences |= right.isFullReferences;
        isFullTrigger    |= right.isFullTrigger;
        isFullDelete     |= right.isFullDelete;

        if (isFullSelect) {
            selectColumnSet = null;
        } else if (right.selectColumnSet != null) {
            if (selectColumnSet == null) {
                selectColumnSet = new OrderedHashSet<>();
            }

            selectColumnSet.addAll(right.selectColumnSet);
        }

        if (isFullInsert) {
            insertColumnSet = null;
        } else if (right.insertColumnSet != null) {
            if (insertColumnSet == null) {
                insertColumnSet = new OrderedHashSet<>();
            }

            insertColumnSet.addAll(right.insertColumnSet);
        }

        if (isFullUpdate) {
            updateColumnSet = null;
        } else if (right.updateColumnSet != null) {
            if (updateColumnSet == null) {
                updateColumnSet = new OrderedHashSet<>();
            }

            updateColumnSet.addAll(right.updateColumnSet);
        }

        if (isFullReferences) {
            referencesColumnSet = null;
        } else if (right.referencesColumnSet != null) {
            if (referencesColumnSet == null) {
                referencesColumnSet = new OrderedHashSet<>();
            }

            referencesColumnSet.addAll(right.referencesColumnSet);
        }

        if (isFullTrigger) {
            triggerColumnSet = null;
        } else if (right.triggerColumnSet != null) {
            if (triggerColumnSet == null) {
                triggerColumnSet = new OrderedHashSet<>();
            }

            triggerColumnSet.addAll(right.triggerColumnSet);
        }
    }

    /**
     * supports column level REVOKE
     */
    void remove(SchemaObject object, Right right) {

        if (right.isFull) {
            clear();

            return;
        }

        if (isFull) {
            isFull = false;
            isFullSelect = isFullInsert = isFullUpdate = isFullReferences =
                isFullTrigger = isFullDelete = true;
        }

        if (hasFilter()) {
            removeRowRights((Table) object, right);
        }

        if (right.isFullDelete) {
            isFullDelete = false;
        }

        if (!isFullSelect && selectColumnSet == null) {

            //
        } else if (right.isFullSelect) {
            isFullSelect    = false;
            selectColumnSet = null;
        } else if (right.selectColumnSet != null) {
            if (isFullSelect) {
                isFullSelect    = false;
                selectColumnSet = ((Table) object).getColumnNameSet();
            }

            selectColumnSet.removeAll(right.selectColumnSet);

            if (selectColumnSet.isEmpty()) {
                selectColumnSet = null;
            }
        }

        if (!isFullInsert && insertColumnSet == null) {

            //
        } else if (right.isFullInsert) {
            isFullInsert    = false;
            insertColumnSet = null;
        } else if (right.insertColumnSet != null) {
            if (isFullInsert) {
                isFullInsert    = false;
                insertColumnSet = ((Table) object).getColumnNameSet();
            }

            insertColumnSet.removeAll(right.insertColumnSet);

            if (insertColumnSet.isEmpty()) {
                insertColumnSet = null;
            }
        }

        if (!isFullUpdate && updateColumnSet == null) {

            //
        } else if (right.isFullUpdate) {
            isFullUpdate    = false;
            updateColumnSet = null;
        } else if (right.updateColumnSet != null) {
            if (isFullUpdate) {
                isFullUpdate    = false;
                updateColumnSet = ((Table) object).getColumnNameSet();
            }

            updateColumnSet.removeAll(right.updateColumnSet);

            if (updateColumnSet.isEmpty()) {
                updateColumnSet = null;
            }
        }

        if (!isFullReferences && referencesColumnSet == null) {

            //
        } else if (right.isFullReferences) {
            isFullReferences    = false;
            referencesColumnSet = null;
        } else if (right.referencesColumnSet != null) {
            if (isFullReferences) {
                isFullReferences    = false;
                referencesColumnSet = ((Table) object).getColumnNameSet();
            }

            referencesColumnSet.removeAll(right.referencesColumnSet);

            if (referencesColumnSet.isEmpty()) {
                referencesColumnSet = null;
            }
        }

        if (!isFullTrigger && triggerColumnSet == null) {

            //
        } else if (right.isFullTrigger) {
            isFullTrigger    = false;
            triggerColumnSet = null;
        } else if (right.triggerColumnSet != null) {
            if (isFullTrigger) {
                isFullTrigger    = false;
                triggerColumnSet = ((Table) object).getColumnNameSet();
            }

            triggerColumnSet.removeAll(right.triggerColumnSet);

            if (triggerColumnSet.isEmpty()) {
                triggerColumnSet = null;
            }
        }
    }

    void clear() {

        isFull = isFullSelect = isFullInsert = isFullUpdate =
            isFullReferences = isFullTrigger = isFullDelete = false;
        selectColumnSet = insertColumnSet = updateColumnSet =
            referencesColumnSet = triggerColumnSet = null;
        rowRights       = null;
    }

    /**
     * supports column level GRANT / REVOKE
     */
    boolean isEmpty() {

        if (isFull
                || isFullSelect
                || isFullInsert
                || isFullUpdate
                || isFullReferences
                || isFullTrigger
                || isFullDelete) {
            return false;
        }

        if (selectColumnSet != null && !selectColumnSet.isEmpty()) {
            return false;
        }

        if (insertColumnSet != null && !insertColumnSet.isEmpty()) {
            return false;
        }

        if (updateColumnSet != null && !updateColumnSet.isEmpty()) {
            return false;
        }

        if (referencesColumnSet != null && !referencesColumnSet.isEmpty()) {
            return false;
        }

        return triggerColumnSet == null || triggerColumnSet.isEmpty();
    }

    OrderedHashSet<HsqlName> getColumnsForAllRights(Table table) {

        if (isFull) {
            return table.getColumnNameSet();
        }

        if (isFullSelect
                || isFullInsert
                || isFullUpdate
                || isFullReferences
                || isFullTrigger) {
            return table.getColumnNameSet();
        }

        OrderedHashSet<HsqlName> set = new OrderedHashSet<>();

        if (selectColumnSet != null) {
            set.addAll(selectColumnSet);
        }

        if (insertColumnSet != null) {
            set.addAll(insertColumnSet);
        }

        if (updateColumnSet != null) {
            set.addAll(updateColumnSet);
        }

        if (referencesColumnSet != null) {
            set.addAll(referencesColumnSet);
        }

        return set;
    }

    boolean contains(Right right) {

        if (isFull) {
            return true;
        }

        if (right.isFull) {
            return false;
        }

        if (!containsRights(isFullSelect,
                            selectColumnSet,
                            right.selectColumnSet,
                            right.isFullSelect)) {
            return false;
        }

        if (!containsRights(isFullInsert,
                            insertColumnSet,
                            right.insertColumnSet,
                            right.isFullInsert)) {
            return false;
        }

        if (!containsRights(isFullUpdate,
                            updateColumnSet,
                            right.updateColumnSet,
                            right.isFullUpdate)) {
            return false;
        }

        if (!containsRights(isFullReferences,
                            referencesColumnSet,
                            right.referencesColumnSet,
                            right.isFullReferences)) {
            return false;
        }

        if (!containsRights(isFullTrigger,
                            triggerColumnSet,
                            right.triggerColumnSet,
                            right.isFullTrigger)) {
            return false;
        }

        if (right.isFullDelete && !isFullDelete) {
            return false;
        }

        return containsRows(right);
    }

    /**
     * The rights with a FILTER do not contain those to other rows.
     */
    private boolean containsRows(Right right) {

        if (!hasFilter()) {
            return true;
        }

        for (int type : rowPrivilegeTypes) {
            HsqlArrayList<RowRight> parts      = getRowRights(type);
            HsqlArrayList<RowRight> otherParts = right.getRowRights(type);

            for (int i = 0; i < otherParts.size(); i++) {
                RowRight other = otherParts.get(i);

                if (other.columns == null) {
                    if (!containsRows(parts, null, other.filterSQL)) {
                        return false;
                    }

                    continue;
                }

                for (int j = 0; j < other.columns.size(); j++) {
                    if (!containsRows(parts,
                                      other.columns.get(j),
                                      other.filterSQL)) {
                        return false;
                    }
                }
            }
        }

        return true;
    }

    private static boolean containsRows(
            HsqlArrayList<RowRight> parts,
            HsqlName column,
            String filterSQL) {

        for (int i = 0; i < parts.size(); i++) {
            RowRight part = parts.get(i);

            if (part.hasColumn(column)
                    && (part.filterSQL == null
                        || part.filterSQL.equals(filterSQL))) {
                return true;
            }
        }

        return false;
    }

    /**
     * Removes the columns that the changed table or view no longer has. The
     * columns of a changed view have new HsqlName objects.
     */
    void updateColumns(Table table) {

        if (hasFilter()) {
            updateRowRights(table);
        }

        selectColumnSet     = getCurrentColumns(table, selectColumnSet);
        insertColumnSet     = getCurrentColumns(table, insertColumnSet);
        updateColumnSet     = getCurrentColumns(table, updateColumnSet);
        referencesColumnSet = getCurrentColumns(table, referencesColumnSet);
        triggerColumnSet    = getCurrentColumns(table, triggerColumnSet);

        if (grantableRights != null) {
            grantableRights.updateColumns(table);
        }
    }

    private static OrderedHashSet<HsqlName> getCurrentColumns(
            Table table,
            OrderedHashSet<HsqlName> set) {

        if (set == null) {
            return null;
        }

        OrderedHashSet<HsqlName> newSet = new OrderedHashSet<>();

        for (int i = 0; i < set.size(); i++) {
            int index = table.findColumn(set.get(i).name);

            if (index >= 0) {
                newSet.add(table.getColumn(index).getName());
            }
        }

        return newSet.isEmpty()
               ? null
               : newSet;
    }

    public OrderedHashSet<HsqlName> getColumnsForPrivilege(
            Table table,
            int type) {

        if (isFull) {
            return table.getColumnNameSet();
        }

        switch (type) {

            case GrantConstants.SELECT :
                return isFullSelect
                       ? table.getColumnNameSet()
                       : selectColumnSet == null
                         ? new OrderedHashSet<>()
                         : selectColumnSet;

            case GrantConstants.INSERT :
                return isFullInsert
                       ? table.getColumnNameSet()
                       : insertColumnSet == null
                         ? new OrderedHashSet<>()
                         : insertColumnSet;

            case GrantConstants.UPDATE :
                return isFullUpdate
                       ? table.getColumnNameSet()
                       : updateColumnSet == null
                         ? new OrderedHashSet<>()
                         : updateColumnSet;

            case GrantConstants.REFERENCES :
                return isFullReferences
                       ? table.getColumnNameSet()
                       : referencesColumnSet == null
                         ? new OrderedHashSet<>()
                         : referencesColumnSet;

            case GrantConstants.TRIGGER :
                return isFullTrigger
                       ? table.getColumnNameSet()
                       : triggerColumnSet == null
                         ? new OrderedHashSet<>()
                         : triggerColumnSet;
        }

        return new OrderedHashSet<>();
    }

    /**
     * Supports column level checks
     */
    static boolean containsAllColumns(
            OrderedHashSet<HsqlName> columnSet,
            Table table,
            boolean[] columnCheckList) {

        for (int i = 0; i < columnCheckList.length; i++) {
            if (columnCheckList[i]) {
                if (columnSet == null) {
                    return false;
                }

                if (columnSet.contains(table.getColumn(i).getName())) {
                    continue;
                }

                return false;
            }
        }

        return true;
    }

    private static boolean containsRights(
            boolean isFull,
            OrderedHashSet<HsqlName> columnSet,
            OrderedHashSet<HsqlName> otherColumnSet,
            boolean otherIsFull) {

        if (isFull) {
            return true;
        }

        if (otherIsFull) {
            return false;
        }

        return otherColumnSet == null
               || (columnSet != null && columnSet.containsAll(otherColumnSet));
    }

    /**
     * Supports column level rights
     */
    boolean canSelect(Table table, boolean[] columnCheckList) {

        if (isFull || isFullSelect) {
            return true;
        }

        // the rows can be counted with the right to any column
        return canAccess(GrantConstants.SELECT)
               && containsAllColumns(selectColumnSet, table, columnCheckList);
    }

    /**
     * Supports column level rights
     */
    boolean canInsert(Table table, boolean[] columnCheckList) {

        if (isFull || isFullInsert) {
            return true;
        }

        return containsAllColumns(insertColumnSet, table, columnCheckList);
    }

    /**
     * Supports column level rights
     */
    boolean canUpdate(Table table, boolean[] columnCheckList) {

        if (isFull || isFullUpdate) {
            return true;
        }

        return containsAllColumns(updateColumnSet, table, columnCheckList);
    }

    /**
     * Supports column level rights
     */
    boolean canReference(Table table, boolean[] columnCheckList) {

        if (isFull || isFullReferences) {
            return true;
        }

        return containsAllColumns(referencesColumnSet, table, columnCheckList);
    }

    /**
     * Supports column level rights
     */
    boolean canTrigger(Table table, boolean[] columnCheckList) {

        if (isFull || isFullTrigger) {
            return true;
        }

        return containsAllColumns(triggerColumnSet, table, columnCheckList);
    }

    boolean canDelete() {
        return isFull || isFullDelete;
    }

    boolean canAccessNonSelect() {

        if (isFull) {
            return true;
        }

        if (isFullInsert
                || isFullUpdate
                || isFullDelete
                || isFullReferences
                || isFullTrigger) {
            return true;
        }

        boolean result = false;

        result |= (insertColumnSet != null && !insertColumnSet.isEmpty());
        result |= (updateColumnSet != null && !updateColumnSet.isEmpty());
        result |= referencesColumnSet != null && !referencesColumnSet.isEmpty();
        result |= triggerColumnSet != null && !triggerColumnSet.isEmpty();

        return result;
    }

    /**
     * Supports column level rights
     */
    public boolean canAccess(int action) {

        if (isFull) {
            return true;
        }

        switch (action) {

            case GrantConstants.DELETE :
                return isFullDelete;

            case GrantConstants.SELECT :
                if (isFullSelect) {
                    return true;
                }

                return selectColumnSet != null && !selectColumnSet.isEmpty();

            case GrantConstants.INSERT :
                if (isFullInsert) {
                    return true;
                }

                return insertColumnSet != null && !insertColumnSet.isEmpty();

            case GrantConstants.UPDATE :
                if (isFullUpdate) {
                    return true;
                }

                return updateColumnSet != null && !updateColumnSet.isEmpty();

            case GrantConstants.REFERENCES :
                if (isFullReferences) {
                    return true;
                }

                return referencesColumnSet != null
                       && !referencesColumnSet.isEmpty();

            case GrantConstants.TRIGGER :
                if (isFullTrigger) {
                    return true;
                }

                return triggerColumnSet != null && !triggerColumnSet.isEmpty();

            case GrantConstants.EXECUTE :
                return isFull;

            default :
                throw Error.runtimeError(ErrorCode.U_S0500, "Right");
        }
    }

    boolean canAccess(Table table, int[] columnMap) {

        if (isFull) {
            return true;
        }

        if (isFullSelect
                || isFullInsert
                || isFullUpdate
                || isFullDelete
                || isFullReferences
                || isFullTrigger) {
            return true;
        }

        boolean result = false;

        result |= (selectColumnSet != null && !selectColumnSet.isEmpty());
        result |= (insertColumnSet != null && !insertColumnSet.isEmpty());
        result |= (updateColumnSet != null && !updateColumnSet.isEmpty());
        result |= referencesColumnSet != null && !referencesColumnSet.isEmpty();
        result |= triggerColumnSet != null && !triggerColumnSet.isEmpty();

        if (!result) {
            return false;
        }

        HashSet<HsqlName> set = new HashSet<>();

        set.addAll(selectColumnSet);
        set.addAll(insertColumnSet);
        set.addAll(updateColumnSet);
        set.addAll(referencesColumnSet);
        set.addAll(triggerColumnSet);

        for (int i = 0; i < columnMap.length; i++) {
            if (!set.contains(table.getColumn(i).getName())) {
                return false;
            }
        }

        return true;
    }

    /**
     * Returns the filters for the rows that can be accessed. For each of the
     * columns that are used, one of the filters of the rights to the column
     * must be true. The arrays are joined with AND, the filters in an array
     * with OR.
     *
     * @param action the type of the right
     * @param table with the right
     * @param columnCheckList the used columns, null for all rights to the rows
     */
    public String[][] getFilterSQL(
            int action,
            Table table,
            boolean[] columnCheckList) {

        HsqlArrayList<String[]> filters = new HsqlArrayList<>();

        if (rowRights != null && rowRights.get(action) != null) {
            HsqlArrayList<RowRight> parts      = rowRights.get(action);
            boolean                 hasColumns = false;

            for (int i = 0; columnCheckList != null
                            && i < columnCheckList.length; i++) {
                if (columnCheckList[i]) {
                    hasColumns = true;

                    addFilters(filters, parts, table.getColumn(i).getName());
                }
            }

            if (!hasColumns) {
                addFilters(filters, parts, null);
            }
        }

        String[][] array = new String[filters.size()][];

        filters.toArray(array);

        return array;
    }

    private static void addFilters(
            HsqlArrayList<String[]> filters,
            HsqlArrayList<RowRight> parts,
            HsqlName column) {

        HsqlArrayList<String> list = new HsqlArrayList<>();

        for (int i = 0; i < parts.size(); i++) {
            RowRight part = parts.get(i);

            if (column == null || part.hasColumn(column)) {
                if (part.filterSQL == null) {
                    return;
                }

                list.add(part.filterSQL);
            }
        }

        String[] array = new String[list.size()];

        list.toArray(array);

        // the parts are always in the same order
        for (int i = 0; i < filters.size(); i++) {
            if (Arrays.equals(filters.get(i), array)) {
                return;
            }
        }

        filters.add(array);
    }

    public String[] getFiltersArray() {

        HsqlArrayList<String> list = new HsqlArrayList<>();

        for (int type : rowPrivilegeTypes) {
            HsqlArrayList<RowRight> parts = getRowRights(type);

            for (int i = 0; i < parts.size(); i++) {
                if (parts.get(i).filterSQL != null) {
                    list.add(parts.get(i).filterSQL);
                }
            }
        }

        String[] array = new String[list.size()];

        list.toArray(array);

        return array;
    }

    boolean hasFilter() {
        return rowRights != null && !rowRights.isEmpty();
    }

    /**
     * Supports column level GRANT. Returns more than one list of rights when
     * the filters of some rights are not for all the columns.
     */
    String[] getTableRightsSQL(Table table) {

        if (isFull) {
            return new String[]{ Tokens.T_ALL };
        }

        HsqlArrayList<String> list = new HsqlArrayList<>();

        for (int i = 0; ; i++) {
            StringBuilder sb = new StringBuilder();

            for (int type : rowPrivilegeTypes) {
                HsqlArrayList<RowRight> parts = getRowRights(type);

                if (i < parts.size()) {
                    RowRight part = parts.get(i);

                    sb.append(getPrivilegeName(type));

                    if (part.columns != null) {
                        appendColumnList(table, part.columns, sb);
                    }

                    appendFilterSQL(part.filterSQL, sb);
                    sb.append(',');
                }
            }

            if (i == 0) {
                if (isFullReferences) {
                    sb.append(Tokens.T_REFERENCES).append(',');
                } else if (referencesColumnSet != null) {
                    sb.append(Tokens.T_REFERENCES);
                    appendColumnList(table, referencesColumnSet, sb);
                    sb.append(',');
                }

                if (isFullTrigger) {
                    sb.append(Tokens.T_TRIGGER).append(',');
                } else if (triggerColumnSet != null) {
                    sb.append(Tokens.T_TRIGGER).append(',');
                }
            }

            if (sb.length() == 0) {
                break;
            }

            list.add(sb.substring(0, sb.length() - 1));
        }

        String[] array = new String[list.size()];

        list.toArray(array);

        return array;
    }

    private static String getPrivilegeName(int type) {

        for (int i = 0; i < tablePrivilegeTypes.length; i++) {
            if (tablePrivilegeTypes[i] == type) {
                return tablePrivilegeNames[i];
            }
        }

        throw Error.runtimeError(ErrorCode.U_S0500, "Right");
    }

    static void appendFilterSQL(String sql, StringBuilder sb) {

        if (sql == null) {
            return;
        }

        sb.append(' ').append(sql);
    }

    private static void appendColumnList(
            Table t,
            OrderedHashSet<HsqlName> set,
            StringBuilder buf) {

        int       count        = 0;
        boolean[] colCheckList = t.getNewColumnCheckList();

        for (int i = 0; i < set.size(); i++) {
            HsqlName name     = set.get(i);
            int      colIndex = t.findColumn(name.name);

            if (colIndex == -1) {
                continue;
            }

            colCheckList[colIndex] = true;

            count++;
        }

        if (count == 0) {
            throw Error.runtimeError(ErrorCode.U_S0500, "Right");
        }

        buf.append('(');

        for (int i = 0, colCount = 0; i < colCheckList.length; i++) {
            if (colCheckList[i]) {
                colCount++;

                buf.append(t.getColumn(i).getName().statementName);

                if (colCount < count) {
                    buf.append(',');
                }
            }
        }

        buf.append(')');
    }

    void addNewColumn(HsqlName name) {

        if (selectColumnSet != null) {
            selectColumnSet.add(name);
        }

        if (insertColumnSet != null) {
            insertColumnSet.add(name);
        }

        if (updateColumnSet != null) {
            updateColumnSet.add(name);
        }

        if (referencesColumnSet != null) {
            referencesColumnSet.add(name);
        }

        if (triggerColumnSet != null) {
            triggerColumnSet.add(name);
        }
    }

    /**
     * Adds the rights of the parts of a GRANT or REVOKE.
     *
     * @param table with the columns, null for all the tables of a schema
     */
    public void setColumns(Table table) {

        if (grantParts == null) {
            return;
        }

        for (int i = 0; i < grantParts.size(); i++) {
            GrantPart                part    = grantParts.get(i);
            OrderedHashSet<HsqlName> columns = getColumns(
                table,
                part.columnNames);
            Right                    right   = new Right();

            if (columns == null) {
                right.set(part.type);
            } else {
                switch (part.type) {

                    case GrantConstants.SELECT :
                        right.selectColumnSet = columns;
                        break;

                    case GrantConstants.INSERT :
                        right.insertColumnSet = columns;
                        break;

                    case GrantConstants.UPDATE :
                        right.updateColumnSet = columns;
                        break;

                    case GrantConstants.REFERENCES :
                        right.referencesColumnSet = columns;
                        break;

                    default :
                        throw Error.runtimeError(ErrorCode.U_S0500, "Right");
                }
            }

            if (part.filterSQL != null) {
                HsqlArrayList<RowRight> list = new HsqlArrayList<>();

                list.add(new RowRight(columns, part.filterSQL));
                right.setRowRights(part.type, list);
            }

            add(right);
        }

        grantParts = null;
    }

    private static OrderedHashSet<HsqlName> getColumns(
            Table t,
            OrderedHashSet<String> set) {

        if (set == null) {
            return null;
        }

        int       count        = 0;
        boolean[] colCheckList = t.getNewColumnCheckList();

        for (int i = 0; i < set.size(); i++) {
            String name     = set.get(i);
            int    colIndex = t.findColumn(name);

            if (colIndex == -1) {
                throw Error.error(ErrorCode.X_42501, name);
            }

            colCheckList[colIndex] = true;

            count++;
        }

        if (count == 0) {
            throw Error.error(ErrorCode.X_42501);
        }

        OrderedHashSet<HsqlName> newSet = new OrderedHashSet<>();

        for (int i = 0; i < colCheckList.length; i++) {
            if (colCheckList[i]) {
                newSet.add(t.getColumn(i).getName());
            }
        }

        return newSet;
    }

    /**
     * Sets the right to a whole object.
     */
    public void set(int type) {

        switch (type) {

            case GrantConstants.SELECT :
                isFullSelect = true;
                break;

            case GrantConstants.DELETE :
                isFullDelete = true;
                break;

            case GrantConstants.INSERT :
                isFullInsert = true;
                break;

            case GrantConstants.UPDATE :
                isFullUpdate = true;
                break;

            case GrantConstants.REFERENCES :
                isFullReferences = true;
                break;

            case GrantConstants.TRIGGER :
                isFullTrigger = true;
                break;

            case GrantConstants.EXECUTE :
                isFullExecute = true;
                break;

            case GrantConstants.USAGE :
                isFullUsage = true;
                break;

            default :
        }
    }

    /**
     * Adds a part of a GRANT or REVOKE. The rights are set when the statement
     * is executed.
     */
    public void addGrantPart(
            int type,
            OrderedHashSet<String> columnNames,
            String filterSQL) {

        if (grantParts == null) {
            grantParts = new HsqlArrayList<>();
        }

        grantParts.add(new GrantPart(type, columnNames, filterSQL));
    }

    /**
     * A part of the right to select, insert, update or delete the rows.
     */
    private static final class RowRight {

        // null for all the columns
        final OrderedHashSet<HsqlName> columns;

        // null for all the rows
        final String filterSQL;

        RowRight(OrderedHashSet<HsqlName> columns, String filterSQL) {
            this.columns   = columns;
            this.filterSQL = filterSQL;
        }

        boolean hasFilterSQL(String sql) {
            return filterSQL == null
                   ? sql == null
                   : filterSQL.equals(sql);
        }

        boolean hasColumn(HsqlName name) {
            return columns == null || (name != null && columns.contains(name));
        }
    }

    private static final class GrantPart {

        final int                    type;
        final OrderedHashSet<String> columnNames;
        String                       filterSQL;

        GrantPart(
                int type,
                OrderedHashSet<String> columnNames,
                String filterSQL) {
            this.type        = type;
            this.columnNames = columnNames;
            this.filterSQL   = filterSQL;
        }
    }
}
