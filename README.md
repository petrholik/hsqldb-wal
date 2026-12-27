# HSQLDB-WAL

A fork of [HSQLDB](https://hsqldb.org) 2.7.5 that survives a power cut. It has a
binary write-ahead log with checksums, syncs every commit to disk by default,
fixes a number of bugs that could lose committed data or break a backup, and
runs in a GraalVM native image and on Android.

I use it in dozens of production systems. I came to HSQLDB from H2, which was
brutally unreliable: dozens of broken H2 databases have gone through my hands.

## Why a fork

HSQLDB is a fundamentally good database. It is pure Java, it is one jar, it
speaks real SQL and it has proper transactions. It would be a shame to let it
rot in an SVN repository.

And that is where it lives: in Subversion, a tool from more than twenty years
ago, on SourceForge. I don't like SourceForge. It used to
[bundle adware with other people's installers](https://www.gimp.org/news/2015/05/27/sourceforge-what-the/),
and although new owners
[stopped that in 2016](https://www.ghacks.net/2016/02/10/good-news-sourceforge-stops-bundling-adware-with-installers/),
I don't want to depend on it.

Fred Toussi, who maintains HSQLDB, is conservative about this and does not want
to move the project to Git. That is the maintainer's decision to make, so I
forked it.

The fork does not cut itself off. Changes from the original HSQLDB are merged into
it, see [Changes from the original HSQLDB](#changes-from-the-original-hsqldb).

## What is new

### Write-ahead log

- **Binary log with checksums.** The `.log` file was a text file of SQL
  statements. It is now a binary log in which every record has a length, a
  CRC-32 and a sequence number. After a crash the replay stops exactly where the
  valid records end, and rows are put back directly instead of being compiled
  from SQL again. Encrypted databases keep the text log.
- **A commit is on the disk when it returns.** `hsqldb.write_delay` is `false`
  by default. In plain HSQLDB up to half a second of commits can be lost.
- **Checksums in the `.backup` file** too, so a half-written record at its end is
  recognised and ignored.
- **Files are replaced atomically**, with a rename followed by a sync of the
  directory where the platform supports it.

### Checkpoint by time

`SET FILES CHECKPOINT INTERVAL <seconds>`, or the property
`hsqldb.checkpoint_interval`, runs a checkpoint in the background when something
was written since the last one. The default is 10 minutes, 0 turns it off. A
database that writes little no longer collects a log for weeks and then replays
all of it after a crash.

### Several columns in one ALTER TABLE

```sql
ALTER TABLE t ADD (a INT DEFAULT 0, b VARCHAR(20));
ALTER TABLE t ADD COLUMN a INT, ADD COLUMN b VARCHAR(20);
ALTER TABLE t DROP (a, b) CASCADE;
ALTER TABLE t DROP COLUMN IF EXISTS a;
```

The rows are rewritten once for all the columns, not once for each, and either
all the columns change or none does.

### Faster changes of large CACHED tables

`ALTER TABLE`, `CREATE INDEX` and `DROP INDEX` write the whole table again. HSQLDB
inserts every row into every index of the new table one by one, and once the table is
larger than the cache, that reads and writes rows all over the disk.

Here the rows are copied together with the indexes that do not change. A new index is
built from sorted keys, in at most an eighth of the memory; when the keys do not fit,
the rows are inserted into it as before. The file format is the same.

I measured a table of 200,000 rows with 12 indexes, with half a CPU core and a disk
limited to 10 MB and 300 writes per second:

| Statement | Row by row | Now |
| --- | --- | --- |
| `ADD COLUMN` | 68 s | 19 s |
| `CREATE INDEX` | 185 s | 22 s |
| `DROP COLUMN` | 155 s | 19 s |

The table is still locked meanwhile and the `.data` file still grows by a copy of it.
Adding an identity or generated column, converting a column to a LOB and any change of
a system-versioned table work the old way.

### GraalVM native image

The jar contains the metadata `native-image` needs, so an application with an
embedded database builds into a native binary without any HSQLDB configuration
of its own. Java classes you use as triggers or routines have to be registered by
your application. The server mode has not been tried in a native image.

### Android

The driver and `JDBCDataSource` load on Android, which has no `javax.naming` and no
`java.sql.DriverAction`. I have run an embedded database inside an app on Android 13,
with `hsqldb.nio_data_file=false`.

## Bugs fixed

The [changelog](CHANGELOG.md) has the same list by version, with the commit and the test
of each bug. The next version, which is not released yet, fixes 334 more bugs. They are
only in the changelog, the most serious ones first, together with the changes to check
in your SQL before you use it.

### Lost or damaged data

- Committed rows were lost after a crash when the log contained
  `SET INITIAL SCHEMA DEFAULT`: its replay failed and the rest of the log was
  dropped. `SET INITIAL SCHEMA` and `SET PASSWORD` also changed the system user
  instead of the user who ran them.
- A `GRANT` that granted nothing did grant the rights after a crash.
- A commit succeeded even when writing or syncing the log failed, for example on
  a full disk. It now reports the error.
- A crash right after the first commit following a checkpoint could lose that
  commit.
- After a checkpoint that could not open its new log, commits were confirmed
  without being written anywhere.
- A power cut while the `.backup` file was being written could leave a database
  that did not open, or overwrite a good page with a damaged one.
- A power cut while a database or its first `CACHED` table was being created left
  files that could not be opened.
- When `CHECKPOINT DEFRAG` could not replace the `.data` file, for example because
  another program had it open on Windows, HSQLDB went on with the old file and
  rows were lost. The statement now fails, and the next open of the database
  finishes the replacement.
- After `ALTER TABLE t ADD c CLOB DEFAULT 'x'` on a table with rows, a crash before
  the next checkpoint left a database that did not open, or that dropped the rest of
  the log. The rows now share one LOB for the default. `ALTER COLUMN v CLOB`,
  generated LOB columns and `CREATE TABLE ... AS (SELECT ...) WITH DATA` had the same
  problem.
- After a crash, schema statements in the log were executed again and could give other
  values than before: a new time for `ADD c TIMESTAMP DEFAULT CURRENT_TIMESTAMP`, other
  numbers for the rows of a new `IDENTITY` column, and no rows for a table made from a
  query on a temporary table. The log now has these values.
- A statement sent while another session ran a long `ALTER TABLE` or
  `CREATE INDEX` on the same table could run on the old copy of the table once the
  DDL finished. An `INSERT` reported success and its row was gone, or it failed with
  a general error on a `CACHED` table. An `UPDATE` or `DELETE` changed nothing and a
  `SELECT` returned no rows, all without an error. It happened in every transaction
  mode. Such statements are now compiled again before they run.
- In the `MVLOCKS` mode, rows deleted while another transaction was open came back
  after an `ALTER TABLE`, or a `CREATE INDEX` on a `CACHED` table, and so did the old
  versions of updated rows. With a primary key or a unique index the statement failed
  instead. On a `CACHED` table the `COMMIT` of the other transaction then failed with
  an internal error, also after a `DROP TABLE`.
- A generated column with an `IN` expression was saved in a form the database
  could not read, so it did not open again.
- In a table without a primary key, a crash after a `DELETE` of one of several rows with
  equal values and equal LOBs could take the LOB of another one of them.
- A database with a system-versioned table that has a primary key did not open after a
  crash when a row was updated twice since the last checkpoint, or lost all changes from
  the second update on.
- With MVLOCKS, `TRUNCATE TABLE` could delete LOBs that another table still uses when a
  transaction was open. Other forms of `TRUNCATE` never freed the space of the LOBs.
- In an encrypted database or with `hsqldb.lob_compressed=true`, a `CAST` of a `CLOB` or
  `BLOB` to a shorter type gave zeros instead of the beginning of the value.

### Wrong results

- `WHERE c = 'text'` on a `CLOB` or `BLOB` column found no rows in an encrypted
  database or with `hsqldb.lob_compressed=true`.
- `WHERE id BETWEEN a AND 100` found no rows when `id` has an index and `a` is another
  column of the same table, and so did other pairs of comparisons like this one. An
  `UPDATE` or `DELETE` left the rows as they were.
- `SELECT COUNT(*)` without a condition counted the history of a system-versioned
  table too.
- `ALTER TABLE t ADD c INT DEFAULT -1 CHECK (c > 0)` did not check the rows that were
  already in the table.
- A column used by a generated column could not be dropped, not even with `CASCADE`:
  the error was "object not found".
- `CREATE TABLE ... AS (SELECT ...) WITH DATA` left an empty table when the query
  failed.
- The collation `Serbian_Latin` sorted letters with a caron as if they had none. A database
  that uses it with `CACHED` tables needs a `SHUTDOWN SCRIPT` with the old version first,
  as its indexes have the old order.

### Online backup (`BACKUP DATABASE ... NOT BLOCKING`)

- A backup could be corrupt, with missing rows and broken indexes, when rows were
  written while it ran. In my test with writes during every backup, 3 of 40
  backups made by HSQLDB 2.7.5 were broken.
- A backup to a `.tar` or `.tar.gz` failed when LOBs were written while it ran.
- A backup started during a checkpoint failed with "backup in progress". It now
  waits for the checkpoint to end.

### Errors and open files

- Database files stayed open after I/O errors.
- A failed checkpoint left a second writer open on the log.
- A general error lost the original exception. It is now the cause.
- `PERFORM CHECK ALL TABLE INDEX` failed with `hsqldb.large_data=true`.
- A connection that only read data still wrote to the log.
- On Linux, a server could not be started right after a shutdown now and then, the port
  was still in use. The next connection failed with "Connection refused".
- `POSITION`, `LOCATE` and `INSTR` did not work on a `CLOB` or `BLOB`, and neither did
  `position` of the JDBC `Clob` and `Blob`.
- `REPLACE`, `OVERLAY` and the `REGEXP` functions failed with a general error on a `CLOB`,
  `OVERLAY` and `SUBSTRING` on a `BLOB`. In an encrypted database, `||` failed on both.
- `Blob.setBinaryStream` did not work on a `BLOB` read from the database, and its length
  was wrong after `truncate`.
- A statement with `TYPE_SCROLL_SENSITIVE` got insensitive results without the warning
  that the documentation promises.
- `XAResource.getTransactionTimeout` threw an exception instead of returning 0.
- A `JDBCPool` bound to JNDI came back as a `JDBCDataSource` without a pool, and so did
  the pooled and XA data sources.

## Changes from the original HSQLDB

The branch `upstream` follows the SVN trunk of HSQLDB and is merged into this
fork. The last merged revision is r6863 of 9 December 2026, which is the 2.7.5
under development; the last released HSQLDB is 2.7.4.

One change is left out on purpose. Since r6858 HSQLDB no longer unmaps the `.data`
file on Java 9 and later, as it stopped using `sun.misc.Unsafe`. Windows does not
replace a file that is still mapped, so `CHECKPOINT DEFRAG` silently lost rows there:
in my test 32,160 of 40,000 were gone after two rounds. This fork still unmaps the
file. The price is a warning about `sun.misc.Unsafe` on recent Java versions.

## How it is tested

I added a lot of tests: 158 JUnit tests of the log, crash recovery, checkpoints,
defragmentation, backups and `ALTER TABLE`, and a round trip that runs all of
HSQLDB's own SQL scripts, stops the database without a checkpoint, opens it again
from the log and compares the content. More than 1400 other JUnit tests check the bugs
fixed in the next version. Some of them compare the results of thousands of random
statements with a simple calculation in Java.

The most thorough one records every write, sync, rename and delete of the database
files, simulates a power cut after an operation, and builds the files as they could
really look on the disk: with unsynced writes applied, lost or torn. It then opens
the database and checks that every confirmed transaction is there, indexes and
LOBs included. The default run tries 250 such moments, a full run tries all of
them.

All these tests and HSQLDB's own tests run before each release. 71 of HSQLDB's own
tests already failed before this fork changed anything. All of them pass now: some
found bugs that are fixed here, the others were wrong themselves or were not set up
properly.

## Moving from plain HSQLDB

It is the same database, with the same `org.hsqldb` classes and the same JDBC URL.
Replace the jar and open your database, including one that was not shut down
properly.

- An existing database keeps its stored `WRITE DELAY`. To sync every commit there
  too, run `SET FILES WRITE DELAY FALSE`.
- `JDBCDataSource` is no longer `javax.naming.Referenceable`, so your own code cannot
  bind it to JNDI.
- **Run `SHUTDOWN` before you go back to plain HSQLDB**, or to an older version of this
  fork. HSQLDB does not understand the new log: it opens the database without any
  error, but everything written since the last checkpoint is missing. After a
  `SHUTDOWN` there is no log and plain HSQLDB opens the database as it is.

## Building

You need JDK 17 or later, Maven, and bash for the tests. The jar itself runs on
Java 8 and later.

```sh
git clone https://github.com/petrholik/hsqldb-wal.git
cd hsqldb-wal
mvn -DskipTests install
```

```xml
<dependency>
    <groupId>com.holiklabs.lib</groupId>
    <artifactId>hsqldb-wal</artifactId>
    <version>2.7.5-wal.2-SNAPSHOT</version>
</dependency>
```

Released versions are the tags `v2.7.5-wal.N`. The version in the pom is always a
snapshot, so after the checkout of a tag set it first with
`mvn versions:set -DnewVersion=2.7.5-wal.N`.

Without `-DskipTests` all the tests run, which takes about ten minutes. The jar is
not on Maven Central.

## License

BSD, as HSQLDB. See [hsqldb_lic.txt](doc-src/hsqldb_lic.txt) and
[hypersonic_lic.txt](doc-src/hypersonic_lic.txt). HSQLDB is the work of the HSQL
Development Group, which neither makes nor endorses this fork. The files added
here are copyright Holik Labs s.r.o., under the same license.
