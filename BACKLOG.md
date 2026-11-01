# Backlog

## Nice to have

Nothing at the moment. Adding and dropping several columns in one
`ALTER TABLE` statement are done (`TableWorks.addColumns` and
`dropColumns`, `TestSelfAlterTableAddColumns.txt` and
`TestSelfAlterTableDropColumns.txt`).

## Known upstream behaviour

### A CHECK constraint of an added column is not checked on existing rows

`ALTER TABLE t ADD c INT DEFAULT -1 CHECK (c > 0)` succeeds on a table with
rows, which then violate the constraint; a later `UPDATE` of those rows
fails. `ALTER TABLE t ADD CONSTRAINT ... CHECK (...)` does check the
existing rows. Same in HSQLDB 2.7.5 before the multi-column ADD and with
one or several columns. `RowStoreAVL.moveData` calls
`Table.enforceRowConstraints`, which checks NOT NULL and domain
constraints but not the CHECK constraints of the table.

### A column used by a generated column cannot be dropped

When a generated column uses column `b`, `ALTER TABLE t DROP b` fails with
"object not found: B", also with `CASCADE`, instead of reporting the
generated column. The reference of the generated column is not found by
`SchemaManager.getReferencesTo`, so the failure comes later, when the new
table definition is compiled. The table is not changed. Dropping `b` and
the generated column together works.
