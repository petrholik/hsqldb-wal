# Backlog

## Nice to have

Nothing at the moment. Adding and dropping several columns in one
`ALTER TABLE` statement are done (`TableWorks.addColumns` and
`dropColumns`, `TestSelfAlterTableAddColumns.txt` and
`TestSelfAlterTableDropColumns.txt`).

## Upstream bugs fixed here

Candidates to report to HSQLDB, each with its test:

- Since r6858 `JavaSystem.unmap` does nothing on Java 9 and later, so the
  .data file stays mapped until the garbage collector runs. On Windows
  `CHECKPOINT DEFRAG` then cannot replace the file and rows are silently lost
  (32,160 of 40,000 after two rounds of inserts, deletes and a defrag), not
  with `hsqldb.nio_data_file=false`. Not merged here, the fork keeps the
  unmapping of r6855 (`JavaSystemUnmapTest`, `DefragTest`).
- `Log.defrag` ignores that the .data file could not be replaced with the new
  one and goes on with the new index positions and the old file. The defrag
  now fails and the next open replaces the file (`DefragTest`).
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
- `ALTER TABLE t ADD c CLOB DEFAULT 'x'` on a table with rows is not
  replayed after a crash: the replay tries to create the LOBs again, so the
  database does not open or drops the rest of the log. The rows now share
  one LOB for each column and its id is logged with the statement
  (`AlterTableColumnsTest`).
- A statement compiled while DDL of another session rewrites its table gets
  the same system change number as the schema change, so it does not count as
  older and is not compiled again after the wait. It runs on the store of the
  replaced table: an INSERT is lost (MEMORY) or fails with a general error
  (CACHED), UPDATE, DELETE and SELECT find no rows. All three transaction
  modes (`StatementDuringAlterTest`). The schema change now takes a new number
  and a statement the number from before its compilation.
- With MVLOCKS, `RowStoreAVL.moveData` copies all the rows of the store,
  including those that are deleted but kept for another open transaction, for
  which `ALTER TABLE` does not wait unless it used the table. The deleted
  rows and the old versions of updated ones are back, or the statement fails
  with a unique violation. The commit of the other transaction then deletes
  the rows from the store of the replaced table and fails with "RowAVLDisk -
  keep count" or a NullPointerException (CACHED); this happens after `DROP
  TABLE` too. LOCKS has no such rows and MVCC waits for all transactions.
  Same in 2.5.0, 2.7.3 and r6863: 13 of the 17 tests in
  `AlterTableDeletedRowsTest` fail there, and all pass here.
- `LobManager.compare` reads the blocks of the .lobs file as they are. In an
  encrypted database or with `hsqldb.lob_compressed=true`, `WHERE c =
  'text'` on a CLOB or BLOB finds no rows, and two different BLOB values are
  compared with a wrong buffer. In any database, a BLOB of X'01' is greater
  than X'0100'. Same in 2.7.3 (`LobCompareTest`).
- `PERFORM CHECK ALL TABLE INDEX` on a CACHED table fails with a
  ClassCastException when `hsqldb.large_data=true`: `IndexAVLCheck` expected
  `NodeAVLDisk`, but the nodes are `NodeAVLDiskLarge` (`IndexCheckTest`).
- `SELECT COUNT(*) FROM t` and `COUNT(id)` without a condition return the
  number of all the rows in the store, for a system-versioned table also of
  the old versions and deleted rows, and `FOR SYSTEM_TIME AS OF` is ignored.
  Same in 2.7.3 and r6863 (`SystemVersionedCountTest`).
- `ALTER TABLE t ADD c INT DEFAULT -1 CHECK (c > 0)` succeeds on a table
  with rows, which then violate the constraint, and a later `UPDATE` of them
  fails. `RowStoreAVL.moveData` checked NOT NULL and domain constraints
  only. Same in 2.7.3 (`AlterTableAddCheckTest`). The replay of a log does
  not check them, as a log of an older version can have such a statement.
- `ALTER TABLE t DROP b` fails with "object not found: B" when a generated
  column uses `b`, also with `CASCADE`: `TableWorks.dropColumns` did not
  look for generated columns, and the failure came when the new table was
  compiled. It is now reported as a dependent object, and `CASCADE` drops
  the generated column too. Same in 2.7.3 (`AlterTableDropGeneratedTest`).
- The replay of a DELETE from a table without a primary key looks for the
  row by its values, LOBs by their contents. When another row has the same
  values and a LOB with the same contents, it can delete that one. The
  remaining row then has the LOB that is not in use, and the next checkpoint
  deletes it: "lob is no longer valid". Same in 2.7.3 and r6863
  (`EqualLobRowsReplayTest`).
- The log has only the key of a row that is deleted from a table with a
  primary key. In a system-versioned table the old versions of the row have
  the same key, and the replay deleted the first of them, not the current
  row. The INSERT of the new version then failed: after two updates of a row
  and a crash, the database does not open with
  `hsqldb.full_log_replay=true`, and without it the rest of the log is
  dropped. Same in 2.7.3 and r6863 (`SystemVersionedReplayTest`).
- With MVLOCKS, `TRUNCATE TABLE` deletes also the rows that are deleted but
  kept for another open transaction, and takes the usage of their LOBs away
  twice. A LOB that is also in another table then has no usage and the next
  checkpoint deletes it: "lob is no longer valid". `TRUNCATE TABLE ... AND
  COMMIT`, `TRUNCATE SCHEMA`, `TRUNCATE TABLE ... VERSIONING TO` and `DROP
  SYSTEM VERSIONING` never release the LOBs of the removed rows, so the
  .lobs file does not get smaller. Same in r6863 (`TruncateLobTest`).
- Schema statements are logged as text and executed again in the replay.
  This fails when they create a LOB for each row (`ALTER COLUMN v CLOB`, a
  generated LOB column, `CREATE TABLE ... AS (SELECT CAST(v AS CLOB) ...)
  WITH DATA`), as the replay cannot create LOBs: the database does not open
  or drops the rest of the log. It gives other values for `DEFAULT
  CURRENT_TIMESTAMP`, `CURRENT_USER` and `RAND()`, for conversions that use
  the time zone of the session or the current date, and for the numbers of a
  new `IDENTITY` or sequence column in a table without a primary key.
  `CREATE TABLE ... AS` loses the rows of temporary tables, and a query on a
  `SESSION` table stops the replay. `TRUNCATE ... VERSIONING TO TIMESTAMP`
  removes rows up to that time in UTC instead of the time zone of the
  session. The values are now logged with the statement, see `LoggedRows`.
  Same in 2.7.3 and r6863 (`SchemaStatementReplayTest`).
- `CREATE TABLE ... AS (query) WITH DATA` leaves the empty table in the
  schema when the query fails, and it is not in the log. Same in 2.7.3 and
  r6863 (`SchemaStatementReplayTest`).
- On Linux, `Server.shutdown()` returns while the port is still in use: a
  closed server socket keeps it until the server thread has left `accept()`.
  A server started at once on the same port fails with "Address already in
  use", in about 2.5% of the restarts of 40 servers side by side (235 of
  9888 with r6863). This was the reason of the tests of `TestDataCube` and
  `TestStoredProcedure` that failed now and then with "Connection refused".
  The shutdown waits for the thread now, and the thread of an earlier start
  does not stop a server that was started again (`ServerRestartTest`).
- `LobManager.createDuplicateLob` copies the blocks of the .lobs file but
  not the list of their compressed parts. In an encrypted database or with
  `hsqldb.lob_compressed=true`, `CAST(c AS CLOB(4))` of a longer value gives
  four zero characters, without an error. Same in r6863 (`LobCopyTest`).
- `POSITION`, `LOCATE` and `INSTR` on a CLOB or BLOB, and `Clob.position`
  and `Blob.position`, are not implemented. `REPLACE` and the `REGEXP`
  functions on a CLOB fail with a ClassCastException, `OVERLAY` with a
  NullPointerException and `SUBSTRING` of a BLOB that does not start at 1
  with "unsupported internal operation". `||` can not write compressed or
  encrypted LOBs. `Blob.setBinaryStream` is not implemented and
  `Blob.length` keeps the old value after `truncate`; nobody saw it because
  `JDBCBlobClientTest` ran the tests of `JDBCBlobTest`. Same in r6863
  (`LobFunctionsTest`, `JDBCBlobClientTest`).
- `ResultProperties.getValueForJDBC` drops `TYPE_SCROLL_SENSITIVE`, so the
  promised warning about the replaced type is never issued: 19 of HSQLDB's
  own tests failed for this. 12 more failed because they looked for a wrong
  code of the warning about `CONCUR_UPDATABLE`, which is issued
  (`ResultSetTypeWarningTest`).
- `JDBCXAResource.getTransactionTimeout` throws an XAException, although
  `setTransactionTimeout` correctly tells that there is no timeout. It
  returns 0 now (`JDBCXAResourceTest`).
- `JDBCDataSourceFactory` makes a `JDBCDataSource` of every reference, also
  of those of `JDBCPool`, `JDBCPooledDataSource` and `JDBCXADataSource`, and
  ignores the pool size (`JDBCDataSourceFactoryTest`, `JDBCPoolTest`). The 9
  failing tests of `JDBCPoolTest` were unfinished: they expected empty
  strings from all getters.
- Four collations have names of locales that Java does not know:
  `az-cyrillic`, `sr-YU`, `sh-BA` and `ven-ZA`. `Serbian_Latin` is sorted by
  the default rules because of it, with "č" as a variant of "c". The other
  three sort as before. `TestCollation` failed for these names, and for
  three more that are correct but not in every Java version
  (`CollationNamesTest`).
- `RangeVariableResolver.setNonEqualityConditions` starts the search in an
  index with a comparison of the indexed column with another column of the
  same row, when there is another condition on the indexed column: `id
  BETWEEN a AND 100` or `id > a AND id > 3` find no rows. The value of the
  other column is not known before the row is found. This is the ticket 1771
  of HSQLDB, same in 2.7.3 and r6863 (`RangeConditionTest`).

## Known upstream behaviour

No known bugs at the moment.
