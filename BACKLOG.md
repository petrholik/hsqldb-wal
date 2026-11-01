# Backlog

## Nice to have

### Drop several columns in one ALTER TABLE statement

Today `ALTER TABLE` drops one column per statement, and each statement
rewrites the whole table. Dropping several columns of a large CACHED table
rewrites it once per column. Adding several columns in one statement is
already done (`TableWorks.addColumns`, `TestSelfAlterTableAddColumns.txt`).

Syntax, the two common forms:

```sql
ALTER TABLE t DROP [COLUMN] a, DROP [COLUMN] b   -- PostgreSQL, MySQL
ALTER TABLE t DROP (a, b)                        -- Oracle
```

Proposed rules, like Oracle and close to today's single column drop:

- Constraints and indexes on the dropped columns only (also on several of
  them, for example `UNIQUE(a, b)` with `DROP (a, b)`) are dropped without
  `CASCADE`, as single column constraints are today.
- A constraint or index that also contains a remaining column, a foreign key
  from another table, a view or a routine that uses a dropped column needs
  `CASCADE`, as today.
- All the columns are checked first: either all are dropped or none, and the
  table and its rows are changed once.
- `RESTRICT` / `CASCADE` applies to the whole statement. Dropping all the
  columns of the table is not allowed.

How other databases do it:

| Database | Syntax | Constraints and indexes on a dropped column |
|---|---|---|
| PostgreSQL | `DROP COLUMN a, DROP COLUMN b` | dropped automatically, even with other columns; `CASCADE` for objects outside the table |
| MySQL | `DROP COLUMN a, DROP COLUMN b` | the column is removed from its indexes; an index is dropped when no column is left |
| Oracle | `DROP (a, b)` | dropped when on dropped columns only; otherwise `CASCADE CONSTRAINTS` |
| SQL Server | `DROP COLUMN a, b` | not allowed; drop them first |
| H2 | `DROP COLUMN a, b`, `DROP COLUMN (a, b)` | |
| SQLite | one column per statement | not allowed |

Implementation notes:

- The engine supports dropping several columns anywhere:
  `Table.moveDefinition` skips every index in `colIndex` when `adjust < 0`,
  and `ArrayUtil.copyAdjustArray` and `toAdjustedColumnArray` handle
  several indexes.
- The work is in `TableWorks.dropColumn`, which computes the dependencies
  for one column (`getDependentConstraints`, `getContainingConstraints`,
  `getContainingIndexNames`, `SchemaManager.getReferencesTo`). For several
  columns they are united, and a containing constraint or index whose
  columns are all dropped moves to the dependent ones.
- Parser: `ParserDDL.compileAlterTableDropColumn`, with a new statement type
  next to `StatementTypes.ADD_COLUMNS`.
- Tests: a TestSelf script (it also runs in the round trip suite, which
  replays it from the log) and a JUnit test on a CACHED table with a crash.

Estimate: about a day with the tests.

## Known upstream behaviour

### A CHECK constraint of an added column is not checked on existing rows

`ALTER TABLE t ADD c INT DEFAULT -1 CHECK (c > 0)` succeeds on a table with
rows, which then violate the constraint; a later `UPDATE` of those rows
fails. `ALTER TABLE t ADD CONSTRAINT ... CHECK (...)` does check the
existing rows. Same in HSQLDB 2.7.5 before the multi-column ADD and with
one or several columns. `RowStoreAVL.moveData` calls
`Table.enforceRowConstraints`, which checks NOT NULL and domain
constraints but not the CHECK constraints of the table.
