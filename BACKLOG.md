# Backlog

## Nice to have

Nothing at the moment. Adding and dropping several columns in one
`ALTER TABLE` statement are done (`TableWorks.addColumns` and
`dropColumns`, `TestSelfAlterTableAddColumns.txt` and
`TestSelfAlterTableDropColumns.txt`).

## Upstream bugs fixed here

Candidates to report to HSQLDB, each with its test:

- A NOT BLOCKING backup made when no row was written to the .data file
  since the last checkpoint can be corrupt: rows written during the copy
  end up in a copy whose header says it is saved, so the restored database
  ignores the .backup file (`HotBackupTest`; with HSQLDB 2.7.5, 3 of 40
  backups were broken in a run with writes during each backup).
- A NOT BLOCKING backup to a .tar or .tar.gz archive fails with "Seems that
  the input data changed" when LOBs are written during the backup, as the
  .lobs file grows while it is copied (`HotBackupTest`).
- A NOT BLOCKING backup started while a checkpoint runs, such as the
  automatic one when the .log passes its size, fails with "backup in
  progress" in the LOCKS and MVLOCKS modes: the backup takes no locks, so
  it is not held back until the checkpoint ends. It now waits for the end
  of the checkpoint (`HotBackupTest`). In the MVCC mode the transaction
  manager holds it back.
- `ArrayUtil.copyAdjustArray` skips only the first of adjacent slots that
  are removed or added (`ArrayUtilTest`); HSQLDB itself does not call it
  with adjacent slots.
- Statements in the .log are replayed as the system user, so a logged
  `SET INITIAL SCHEMA DEFAULT` stops the replay and the rest of the log is
  dropped (`LogReplaySessionUserTest`).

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
