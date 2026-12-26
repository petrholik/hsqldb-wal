# Changelog

The changes of HSQLDB-WAL against the original HSQLDB. Each item has its commit and
its test. Unless it says otherwise, a fixed bug is in the original HSQLDB too.

## 2.7.5-wal.11 (2026-12-26)

All the bugs below are in the original HSQLDB too. Version wal.10 has them as well.

Before the update: a database that uses the collation `Serbian_Latin` with `CACHED`
tables needs a `SHUTDOWN SCRIPT` with the old version, as its indexes have the old
order.

### Lost or damaged data

- With `MVLOCKS`, rows deleted while another transaction was open came back after an
  `ALTER TABLE`, or a `CREATE INDEX` on a `CACHED` table, and so did the old versions
  of updated rows. With a primary key or a unique index the statement failed instead.
  On a `CACHED` table the `COMMIT` of the other transaction then failed with an
  internal error, also after a `DROP TABLE`.
  ([4e7f87e](https://github.com/petrholik/hsqldb-wal/commit/4e7f87e), `AlterTableDeletedRowsTest`)
- A database with a system-versioned table that has a primary key did not open after a
  crash when a row was updated twice since the last checkpoint, or it lost all changes
  from the second update on.
  ([fd7dfdd](https://github.com/petrholik/hsqldb-wal/commit/fd7dfdd), `SystemVersionedReplayTest`)
- After a crash, schema statements were executed again and could give other values
  than before: a new time for `DEFAULT CURRENT_TIMESTAMP`, other numbers in a new
  `IDENTITY` column, no rows in a table made from a temporary one. After `ALTER COLUMN
  v CLOB`, a generated LOB column or `CREATE TABLE ... AS` with LOBs, the database did
  not open or lost the rest of the log.
  ([2521af2](https://github.com/petrholik/hsqldb-wal/commit/2521af2), `SchemaStatementReplayTest`)
- With `MVLOCKS`, `TRUNCATE TABLE` could delete LOBs that another table still uses
  when a transaction was open. Other forms of `TRUNCATE` never freed the space of the
  LOBs.
  ([0674e0c](https://github.com/petrholik/hsqldb-wal/commit/0674e0c), `TruncateLobTest`)
- In a table without a primary key, a crash after a `DELETE` of one of several rows
  with equal values and equal LOBs could take the LOB of another one of them.
  ([b2845c2](https://github.com/petrholik/hsqldb-wal/commit/b2845c2), `EqualLobRowsReplayTest`)
- In an encrypted database or with `hsqldb.lob_compressed=true`, a `CAST` of a `CLOB`
  or `BLOB` to a shorter type gave zeros instead of the beginning of the value,
  without an error.
  ([c5890f7](https://github.com/petrholik/hsqldb-wal/commit/c5890f7), `LobCopyTest`)

### Wrong results

- `WHERE id BETWEEN a AND 100` found no rows when `id` has an index and `a` is another
  column of the same table, and so did other pairs of comparisons like this one. An
  `UPDATE` or `DELETE` left the rows as they were. This is [ticket
  1771](https://sourceforge.net/p/hsqldb/bugs/1771/) of HSQLDB.
  ([638f81b](https://github.com/petrholik/hsqldb-wal/commit/638f81b), `RangeConditionTest`)
- `WHERE c = 'text'` on a `CLOB` or `BLOB` column found no rows in an encrypted
  database or with `hsqldb.lob_compressed=true`.
  ([af96643](https://github.com/petrholik/hsqldb-wal/commit/af96643), `LobCompareTest`)
- `SELECT COUNT(*)` without a condition counted the history of a system-versioned
  table too.
  ([2866c9b](https://github.com/petrholik/hsqldb-wal/commit/2866c9b), `SystemVersionedCountTest`)
- `ALTER TABLE t ADD c INT DEFAULT -1 CHECK (c > 0)` did not check the rows that were
  already in the table.
  ([6856f1a](https://github.com/petrholik/hsqldb-wal/commit/6856f1a), `AlterTableAddCheckTest`)
- `CREATE TABLE ... AS (SELECT ...) WITH DATA` left an empty table when the query
  failed.
  ([2521af2](https://github.com/petrholik/hsqldb-wal/commit/2521af2), `SchemaStatementReplayTest`)
- The collation `Serbian_Latin` sorted letters with a caron as if they had none.
  ([47f6b98](https://github.com/petrholik/hsqldb-wal/commit/47f6b98), `CollationNamesTest`)

### Errors

- On Linux, a server could not be started right after a shutdown now and then, as the
  port was still in use. The next connection failed with "Connection refused".
  ([01084e6](https://github.com/petrholik/hsqldb-wal/commit/01084e6), `ServerRestartTest`)
- `POSITION`, `LOCATE` and `INSTR` did not work on a `CLOB` or `BLOB`, and neither did
  `position` of the JDBC `Clob` and `Blob`.
  ([e0b2b68](https://github.com/petrholik/hsqldb-wal/commit/e0b2b68), `LobFunctionsTest`)
- `REPLACE`, `OVERLAY` and the `REGEXP` functions failed with a general error on a
  `CLOB`, `OVERLAY` and `SUBSTRING` on a `BLOB`. In an encrypted database, `||` failed
  on both.
  ([e0b2b68](https://github.com/petrholik/hsqldb-wal/commit/e0b2b68), `LobFunctionsTest`)
- `Blob.setBinaryStream` did not work on a `BLOB` read from the database, and its
  length was wrong after `truncate`.
  ([e0b2b68](https://github.com/petrholik/hsqldb-wal/commit/e0b2b68), `JDBCBlobClientTest`)
- A column used by a generated column could not be dropped, not even with `CASCADE`:
  the error was "object not found".
  ([63331a3](https://github.com/petrholik/hsqldb-wal/commit/63331a3), `AlterTableDropGeneratedTest`)
- `PERFORM CHECK ALL TABLE INDEX` failed with `hsqldb.large_data=true`.
  ([89d3990](https://github.com/petrholik/hsqldb-wal/commit/89d3990), `IndexCheckTest`)
- A `JDBCPool` bound to JNDI came back as a `JDBCDataSource` without a pool, and so
  did the pooled and XA data sources.
  ([e509cbf](https://github.com/petrholik/hsqldb-wal/commit/e509cbf), `JDBCDataSourceFactoryTest`)
- A statement with `TYPE_SCROLL_SENSITIVE` got insensitive results without the warning
  that the documentation promises.
  ([558e4e6](https://github.com/petrholik/hsqldb-wal/commit/558e4e6), `ResultSetTypeWarningTest`)
- `XAResource.getTransactionTimeout` threw an exception instead of returning 0.
  ([4d375a4](https://github.com/petrholik/hsqldb-wal/commit/4d375a4), `JDBCXAResourceTest`)

### New

- `ALTER TABLE`, `CREATE INDEX` and `DROP INDEX` of a large `CACHED` table copy the
  indexes that do not change and build a new one from sorted keys. In my measurement
  they were 3 to 8 times faster.
  ([1e0871b](https://github.com/petrholik/hsqldb-wal/commit/1e0871b), `TableRewriteTest`)

### Tests

- All of HSQLDB's own tests pass now, 66 of them were ignored before and two failed
  now and then. The bugs they found are above, the other tests were wrong themselves
  or were not set up properly.
  ([62cf671](https://github.com/petrholik/hsqldb-wal/commit/62cf671))

## 2.7.5-wal.10 (2026-12-25)

### Lost or damaged data

- A statement sent while another session ran a long `ALTER TABLE` or `CREATE INDEX` on
  the same table could run on the old copy of the table once the DDL finished. An
  `INSERT` reported success and its row was gone, or it failed with a general error on
  a `CACHED` table. An `UPDATE` or `DELETE` changed nothing and a `SELECT` returned no
  rows, all without an error.
  ([f92ca58](https://github.com/petrholik/hsqldb-wal/commit/f92ca58), `StatementDuringAlterTest`)

## 2.7.5-wal.9 (2026-12-23)

### Lost or damaged data

- After `ALTER TABLE t ADD c CLOB DEFAULT 'x'` on a table with rows, a crash before
  the next checkpoint left a database that did not open, or that dropped the rest of
  the log.
  ([b40aae9](https://github.com/petrholik/hsqldb-wal/commit/b40aae9), `AlterTableColumnsTest`)
- Adding or dropping several columns in one statement, which is new in wal.3 and
  wal.4, counted the LOBs of the first column only. This one was a bug of the fork.
  ([b40aae9](https://github.com/petrholik/hsqldb-wal/commit/b40aae9), `AlterTableColumnsTest`)

## 2.7.5-wal.8 (2026-12-20)

Merged with the HSQLDB trunk up to r6863, except the change of r6858 that no longer
unmaps the `.data` file: `CHECKPOINT DEFRAG` lost rows on Windows because of it
([ticket 1770](https://sourceforge.net/p/hsqldb/bugs/1770/)).

### Lost or damaged data

- When `CHECKPOINT DEFRAG` could not replace the `.data` file, for example because
  another program had it open on Windows, HSQLDB went on with the old file and rows
  were lost. The statement now fails, and the next open of the database finishes the
  replacement.
  ([ab6664d](https://github.com/petrholik/hsqldb-wal/commit/ab6664d), `DefragTest`)

### New

- The driver and `JDBCDataSource` load on Android.
  ([2a1cb90](https://github.com/petrholik/hsqldb-wal/commit/2a1cb90))
- The jar contains the metadata for GraalVM native images.
  ([b00de00](https://github.com/petrholik/hsqldb-wal/commit/b00de00))

## 2.7.5-wal.7 (2026-11-07)

### Online backup

- A `NOT BLOCKING` backup started during a checkpoint failed with "backup in
  progress". It now waits for the checkpoint to end.
  ([f490da9](https://github.com/petrholik/hsqldb-wal/commit/f490da9), `HotBackupTest`)

## 2.7.5-wal.6 (2026-11-07)

There is no version wal.5.

### Online backup

- A `NOT BLOCKING` backup could be corrupt, with missing rows and broken indexes, when
  rows were written while it ran. In my test with writes during every backup, 3 of 40
  backups made by HSQLDB 2.7.5 were broken.
  ([b1577ea](https://github.com/petrholik/hsqldb-wal/commit/b1577ea), `HotBackupTest`)
- A backup to a `.tar` or `.tar.gz` failed when LOBs were written while it ran.
  ([7f4f5b8](https://github.com/petrholik/hsqldb-wal/commit/7f4f5b8), `HotBackupTest`)

## 2.7.5-wal.4 (2026-11-01)

### New

- `ALTER TABLE` drops several columns in one statement.
  ([8f7d1ac](https://github.com/petrholik/hsqldb-wal/commit/8f7d1ac), `AlterTableColumnsTest`)

### Errors

- The internal `ArrayUtil.copyAdjustArray` skipped only the first of adjacent slots.
  HSQLDB itself never calls it with such slots.
  ([63fd267](https://github.com/petrholik/hsqldb-wal/commit/63fd267), `ArrayUtilTest`)

## 2.7.5-wal.3 (2026-11-01)

### New

- `ALTER TABLE` adds several columns in one statement.
  ([d7b0b40](https://github.com/petrholik/hsqldb-wal/commit/d7b0b40), `AlterTableColumnsTest`)

## 2.7.5-wal.2 (2026-10-25)

### Lost or damaged data

- A generated column with an `IN` expression was saved in a form the database could
  not read, so it did not open again.
  ([a4c4736](https://github.com/petrholik/hsqldb-wal/commit/a4c4736), `GeneratedColumnScriptTest`)

## 2.7.5-wal.1 (2026-10-20)

The first version.

### Lost or damaged data

- Committed rows were lost after a crash when the log contained `SET INITIAL SCHEMA
  DEFAULT`: its replay failed and the rest of the log was dropped. `SET INITIAL
  SCHEMA` and `SET PASSWORD` also changed the system user instead of the user who ran
  them.
  ([1e8d371](https://github.com/petrholik/hsqldb-wal/commit/1e8d371), `LogReplaySessionUserTest`)
- A `GRANT` that granted nothing did grant the rights after a crash.
  ([1e8d371](https://github.com/petrholik/hsqldb-wal/commit/1e8d371), `LogReplaySessionUserTest`)
- A commit succeeded even when writing or syncing the log failed, for example on a
  full disk. It now reports the error.
  ([2ba868d](https://github.com/petrholik/hsqldb-wal/commit/2ba868d), `LogDurabilityTest`)
- A crash right after the first commit following a checkpoint could lose that commit.
  ([2ba868d](https://github.com/petrholik/hsqldb-wal/commit/2ba868d), `LogDurabilityTest`)
- After a checkpoint that could not open its new log, commits were confirmed without
  being written anywhere.
  ([a4db374](https://github.com/petrholik/hsqldb-wal/commit/a4db374), `PowerLossTest`)
- A power cut while the `.backup` file was being written could leave a database that
  did not open, or overwrite a good page with a damaged one.
  ([d354810](https://github.com/petrholik/hsqldb-wal/commit/d354810), `ShadowFileRestoreTest`)
- A power cut while a database or its first `CACHED` table was being created left
  files that could not be opened.
  ([a4db374](https://github.com/petrholik/hsqldb-wal/commit/a4db374), `PowerLossTest`)

### Errors

- Database files stayed open after I/O errors.
  ([a4db374](https://github.com/petrholik/hsqldb-wal/commit/a4db374), `PowerLossTest`)
- The `.lobs` file stayed open after an I/O error.
  ([09c20d4](https://github.com/petrholik/hsqldb-wal/commit/09c20d4), `PowerLossTest`)
- A failed checkpoint left a second writer open on the log.
  ([a4db374](https://github.com/petrholik/hsqldb-wal/commit/a4db374), `PowerLossTest`)
- A general error lost the original exception. It is now the cause.
  ([a4db374](https://github.com/petrholik/hsqldb-wal/commit/a4db374))
- A connection that only read data still wrote to the log.
  ([d9fb3c9](https://github.com/petrholik/hsqldb-wal/commit/d9fb3c9), `CheckpointIntervalTest`)

### New

- The `.log` file is a binary write-ahead log with a CRC in each record.
  ([46d272b](https://github.com/petrholik/hsqldb-wal/commit/46d272b), `WalTest`)
- Every commit is synced to the disk by default.
  ([2ba868d](https://github.com/petrholik/hsqldb-wal/commit/2ba868d), `LogDurabilityTest`)
- A checkpoint by time, every 10 minutes by default.
  ([d9fb3c9](https://github.com/petrholik/hsqldb-wal/commit/d9fb3c9), `CheckpointIntervalTest`)
