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
- The bugs fixed in wal.12 are in the [changelog](CHANGELOG.md), each with its
  commit and test. Most of them are in 2.7.3 and r6863 too. The most
  serious ones come first and are the first candidates.
- `RangeVariableResolver.setNonEqualityConditions` starts the search in an
  index with a comparison of the indexed column with another column of the
  same row, when there is another condition on the indexed column: `id
  BETWEEN a AND 100` or `id > a AND id > 3` find no rows. The value of the
  other column is not known before the row is found. This is the ticket 1771
  of HSQLDB, same in 2.7.3 and r6863 (`RangeConditionTest`). HSQLDB fixed it in
  r6866 for two columns of the same table, but a column of another table with the
  same position is still taken for one of the same row, so a join loses rows
  (`RangeConditionTest.testColumnOfAnotherTable`).
- A session that is closed sets its user to null while other sessions look at it:
  `DROP SCHEMA`, `DROP USER` and a query on SYSTEM_SESSIONS fail with a
  NullPointerException. `DROP SCHEMA` has dropped the schema then, but it is not
  in the log, so the replay after a crash can stop. Same in r6863
  (`SessionListTest`).
- `ALTER USER ... SET` and `DECLARE` do not wait for other sessions and can be
  logged after the statement that drops the user, the schema or the type. The
  replay stops there. Same in r6863 (`StatementAfterDropTest`).
- A close of the database at the same time as the automatic checkpoint: the two write
  the same files, the last transaction or the whole .script file is lost. In r6863 the
  last transaction was lost with the default settings in 2 of 2 runs of writes, each
  followed by a SHUTDOWN, at the 3rd and the 4th one (`CheckpointCloseTest`).

## Known upstream behaviour

Found while the bugs of wal.12 were fixed, and left as it is. "Refused" means
that the statement ends with an error. Close a database with `SHUTDOWN` before you open
it with another version, then nothing here loses data.

### To decide

- A parameter that is compared or combined with a column has the type of the column, so a
  fraction is lost: `i = ?` with 1.5 finds 1, `i * ?`, `MOD(?, 2)` and `COALESCE(?, id)`
  calculate with 1, and `i > ?` with 3000000000 is refused (22003).
- `GREATEST` and `LEAST` with `NULL` depend on the order: `GREATEST(NULL, 1)` is 1,
  `GREATEST(1, NULL)` is `NULL`. SQL:2023 returns `NULL` for both.
- A `CASE` statement of a routine without `ELSE` and without a match does nothing. The guide
  and the SQL standard require the error 20000, but `TestSelfStoredProcedure.txt` of HSQLDB
  expects no error, and existing procedures can rely on it.
- `ValuePool.getInt`, `getLong` and others use one lock for the whole JVM. A query with
  arithmetic that takes 0.5 s alone took more than 10 s when 8 of them ran at once.
- A text compared with a `UUID`, a binary value or an array on its right side is compared as
  a text, on its left side it is converted, and an invalid text is an error.

### LOBs

- `DELETE_UNUSED_LOBS` keeps the ids in an `INT` column, so a checkpoint cannot delete LOBs
  after 2^31 of them were created in a database.
- A calculated LOB, as in `SELECT c || 'x'`, that is read after two checkpoints of other
  sessions, or after one when rows with LOBs were deleted, does not exist any more. So does
  a LOB changed through `getBlob()` that is not stored before the second one.
- A `BLOB` or `CLOB` with trailing zero bytes or spaces is refused by a shorter column, a
  `VARBINARY` or `VARCHAR` constant is cut.
- `CLOB(1K)` in a routine was stored as `CLOB()` by older versions. The length is lost.
- LOB parameters in queries on a read only database are refused.

### Statements

- `INSERT`, `UPDATE`, `DELETE`, `MERGE` and `SELECT ... INTO` cannot use session variables,
  only `VALUES`, `SET` and `CALL` can.
- A string with several statements cannot use a table created by an earlier one of them.
- Correlated values are refused in `VALUES` inside a subquery, in `LATERAL (VALUES ...)` and
  in `LATERAL UNNEST(...)`. `WITH` in a correlated subquery cannot use outer columns.
- `FETCH ... WITH TIES`, `TRY_CAST`, `CONVERT` with a format, application periods, the row
  assignment in `ON DUPLICATE KEY UPDATE` and `REVERSE` of a `CLOB` are not supported.
- `NEXT VALUE` is refused in `CASE`, `ORDER BY`, `DISTINCT`, `UNION` and subqueries.
- `GROUP BY` with a subquery is refused, and so are functions at the beginning of a boolean
  value in a select list, `GREATEST`, `BETWEEN` and `MAX` with arrays, `? = ?` and other
  parameters whose type is not known (42567).
- `INSERT IGNORE` and `ON DUPLICATE KEY` fail (23505) when the inserted rows have duplicates
  among themselves, `REPLACE` when a row has two different duplicates.
- `MERGE` does not return deleted rows, `REPLACE` and `ON DUPLICATE KEY UPDATE` do not return
  updated rows as generated keys.
- Values given for generated columns are ignored in `UPDATE ... SET (a, b) = ...`, `INSERT
  ... SELECT`, `MERGE` and `ResultSet.updateXXX`.
- `WITH RECURSIVE` calculates with the types of its first query.
- `a RIGHT JOIN LATERAL (... a.x ...)` is accepted, but its result is arbitrary.
- `VALUES 1, 2` is one row with two columns.
- `REGEXP` functions with an alternation fail on a very long text (StackOverflowError).

### Schema

- A column of a table with a row trigger cannot be dropped or renamed, also when the trigger
  does not use it, and no column of a table can be renamed while a view uses the table.
- An old view or generated column that was valid only by mistake can prevent the opening of
  a database of an older version: `CASE WHEN '' <> <timestamp column> ...`, `CAST(<large
  number> AS INTERVAL DAY)` and an `INTEGER` constant as a `VARCHAR` generated column.
- The log of an older version cannot be replayed after a crash when it has an `ALTER` that
  is refused now. Use `SHUTDOWN` before the update.
- `CREATE COLLATION x FROM "English 2 UCC"` and `SET DATABASE COLLATION "... UCC"` lose the
  comparison in upper case, and `CREATE INDEX ... (v COLLATE x)` is refused.
- An expression that joins a number or a date with a text is stored with the length of the
  type, and it refuses longer values after the column is made larger.
- `CHECK` constraints of a domain are not checked for variables and parameters of routines.
- `CASCADE` and `RESTRICT` of `REVOKE` are ignored, and `GRANT ALL` by a user who can grant
  some of the rights grants nothing. The `TRIGGER` right does not allow to create triggers.
- `SET FILES SPACE TRUE` with rows in `CACHED` tables is forgotten after a `SHUTDOWN`
  without `CHECKPOINT DEFRAG`. `SET FILES TEMP PATH` does nothing.
- `COMMENT ON` for indexes, domains, schemas and constraints is not supported.

### Transactions, network and JDBC

- In MVCC an `INSERT` with a key that another open transaction has deleted fails at once
  (23505) instead of waiting.
- A prepared global transaction does not survive a restart, and SQL `COMMIT` inside a global
  transaction is not refused. After a 40001 inside it, `commit` reports success.
- Parallel queries on one `MEMORY` table are limited by its lock, which is taken for each row.
- `{? = call f(?)}` returns the value as a `ResultSet`, `registerOutParameter` is refused.
- The sessions of HTTP clients that disappear stay until the server stops.
- The maximum size of an array type is not sent to clients.
- A normal `SHUTDOWN` waits for a procedure that never ends, `SHUTDOWN IMMEDIATELY` does not.
- Two `BACKUP DATABASE` to a directory in the same second fail with "file exists".

### Dates and strings

- `UNIX_TIMESTAMP(timestamp)` takes its argument as UTC, `TIMESTAMP(n)` returns local time.
- `SEQUENCE_ARRAY` of dates with an interval below one day returns only the first date.
- `TO_DATE` ignores the text after the format, and `YY` is always 20xx.
- `DATEDIFF` in weeks counts the started weeks, `HH12` goes from 0 to 11, as documented.
- `LPAD` cuts a longer text on the left, and `LPAD` and `RPAD` remove spaces first.
- `_` in `LIKE` matches one UTF-16 unit, not a whole character above U+FFFF.
- `CAST(TIME '01:02:03' AS VARCHAR)` returns `1:02:03`.
- `MONTHS_BETWEEN` returns fewer digits than it declares.
