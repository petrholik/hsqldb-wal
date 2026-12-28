# Changelog

The changes of HSQLDB-WAL against the original HSQLDB. Each item has its commit and
its test. Unless it says otherwise, a fixed bug is in the original HSQLDB too.

## Next version (not released yet)

### Lost or damaged data

- **A close of the database at the same time as an automatic checkpoint.** The automatic
  checkpoint starts in the background after a commit, when the log has reached its size
  limit. When the database was closed at that moment, by `SHUTDOWN` or by the last
  connection with `shutdown=true`, the last committed transaction was lost, or the
  `.script` file was deleted and the database could not be opened any more. With
  `SET FILES DEFRAG` the `.data` file could be damaged too. The close now waits for the
  checkpoint.
  ([503b073](https://github.com/petrholik/hsqldb-wal/commit/503b073), `CheckpointCloseTest`)

### Other bugs

- `SHUTDOWN` during an automatic checkpoint sometimes failed with the error 25001. No data
  was lost. (the same commit and test)

## 2.7.5-wal.13 (2026-12-27)

### Lost or damaged data

- **The replay of the log stopped when a schema had been dropped while another session
  used it.** This bug is not in the original HSQLDB, only in this fork from wal.1 to
  wal.12. After a crash, all that was written later was lost in two cases: `SET SCHEMA`
  of one session and `DROP SCHEMA` or `ALTER SCHEMA ... RENAME` of another one ran at
  the same time, or a schema was dropped and created again and a session that had used
  it set it again with `SET SCHEMA 'N'`. This version replays the log of an older
  one correctly.
  ([d806d57](https://github.com/petrholik/hsqldb-wal/commit/d806d57), `SessionSchemaReplayTest`)
- **`DROP SCHEMA` failed when another connection was closed at that moment.** The schema
  was dropped, but the statement was not written to the log. After a crash, the replay
  stopped when the schema was created again, and all that was written later was lost.
  A query on `INFORMATION_SCHEMA.SYSTEM_SESSIONS` and `DROP USER` could fail in the
  same way, without a loss of data.
  ([96b9e54](https://github.com/petrholik/hsqldb-wal/commit/96b9e54), `SessionListTest`)
- **`ALTER USER ... SET` or `DECLARE` at the same time as a `DROP` in another session.**
  The statement was written to the log after the one that dropped the user, the schema
  or the type. Its replay after a crash failed, and all that was written later was lost.
  ([369cbcf](https://github.com/petrholik/hsqldb-wal/commit/369cbcf), `StatementAfterDropTest`)

### Tests

- Some tests expected that a statement of another thread starts within 150 ms, so they
  failed on a computer with few processor cores.

## 2.7.5-wal.12 (2026-12-27)

Most of the bugs below are in the original HSQLDB too, and wal.11 has them as well. A few
of them came with the code of HSQLDB 2.7.5 and are not in 2.7.3.

Some statements now give another result, or an error where they used to give a wrong
result. They are listed in [Changes to check in your SQL](#changes-to-check-in-your-sql).
Run the tests of your application with this version before you use it.

### The most serious ones

- **Find the constraints with generated names in the replay of the log.** Statements such
  as ALTER TABLE ... DROP CONSTRAINT SYS_FK_10094 were logged with the generated name, but
  the constraint has another number in it after a restart or a crash. The statement did
  not find it and everything logged after it was lost, without an error, or it dropped
  another constraint of the table. This is the ticket 1524 of HSQLDB.
  ([a8ce694](https://github.com/petrholik/hsqldb-wal/commit/a8ce694), `GeneratedNameReplayTest`)
- **Give a new version of a routine a specific name that no routine has.** After a
  restart, another version of a function, with other types of parameters, could get the
  generated name of an existing one and was refused. When this happened only in the
  replay of the log after a crash, the function and everything logged after it were lost,
  without an error.
  ([47fea46](https://github.com/petrholik/hsqldb-wal/commit/47fea46), `RoutineNameTest`)
- **Keep the column of a NOT NULL constraint when others are added or dropped.** After a
  column before it was added with BEFORE or dropped, the constraint lost its name in the
  .script. DROP CONSTRAINT then failed after a restart, and in the replay of the log after
  a crash, everything logged after it was lost, without an error. DROP CONSTRAINT also
  left the column NOT NULL, and ALTER COLUMN ... SET NULL could remove the constraint of
  another column.
  ([466794c](https://github.com/petrholik/hsqldb-wal/commit/466794c), `NotNullColumnTest`)
- **Do not mix the dates and times of different threads.** The conversions of DATE and
  TIMESTAMP values to texts used one Date object under two different locks. When two
  threads converted a date and a timestamp at the same time, one of them could get the
  value of the other, in any database of the JVM. getString(), casts and comparisons
  with texts returned wrong values, and wrong values were written to the .script file.
  ([758210e](https://github.com/petrholik/hsqldb-wal/commit/758210e), `DateTimeThreadTest`)
- **Refuse a number out of the range of TINYINT or SMALLINT.** A number given with
  setInt, setLong, setObject, setBigDecimal, updateInt and the similar methods was
  only checked against the range of INTEGER. The value 123456 for a SMALLINT column
  was stored as 123456 in a memory table and as -7616 in a cached table, over the
  network and after a crash, without an error.
  ([8f83709](https://github.com/petrholik/hsqldb-wal/commit/8f83709), `SmallNumberParameterTest`)
- **Copy the array of bytes given for a parameter.** Over the network the bytes given
  with setBytes, setObject or updateBytes were used only when the statement was
  executed. A program that fills the same array for each row of a batch stored the
  contents of the last row in all rows, without an error.
  ([8390e10](https://github.com/petrholik/hsqldb-wal/commit/8390e10), `ReusedBufferTest`)
- **Send CLOB and BLOB parameters again for each execution.** When a prepared
  statement was executed again with the same CLOB or BLOB parameters, the driver sent
  only the id of the value of the first execution. Over a network the id was not known
  any more: an INSERT of a BLOB reported success and stored a row whose value could
  not be read, other statements failed.
  ([d57d68f](https://github.com/petrholik/hsqldb-wal/commit/d57d68f), `LobParameterReuseTest`)
- **Report an error when the contents of a CLOB or BLOB cannot be stored.** When the
  program's Blob, Clob or stream failed or was shorter than its length, the client of
  a network connection waited for ever, because the server waited for the rest of the
  contents.
  ([bc62fcd](https://github.com/petrholik/hsqldb-wal/commit/bc62fcd), `LobContentsTest`)
- **Keep the CLOBs and BLOBs of a batch until it is executed.** A CHECKPOINT of
  another session deletes the LOBs that no row uses. The LOBs created since the
  previous CHECKPOINT were protected once only, and not at all after a commit or
  rollback of their session.
  ([66dad81](https://github.com/petrholik/hsqldb-wal/commit/66dad81), `LobCheckpointTest`, `LobParameterReuseTest`)
- **Commit all connections of a global transaction.** isSameRM() of a JDBCXAResource
  returned true for two connections made by the same data source. A transaction
  manager then uses one branch for both, but each connection has its own session: only
  the changes of the last one were committed or rolled back.
  ([7a7010c](https://github.com/petrholik/hsqldb-wal/commit/7a7010c), `XABranchTest`)
- **Keep a global transaction when its connection is closed.** An application closes
  its connection when its work is done, and the transaction manager commits the global
  transaction later. JDBCXAConnection reset the session when the connection was
  closed: the changes were rolled back, the commit failed and the XAResource could not
  be used again.
  ([36d6198](https://github.com/petrholik/hsqldb-wal/commit/36d6198), `XACloseTest`, `JDBCXAConnectionWrapperTest`)
- **Do not execute a statement twice when an HTTP answer is lost.** When the network
  connection was broken before the answer of a web server arrived, the HTTP client of
  Java sent the request again without telling anybody. An INSERT or UPDATE was then
  executed twice, and the application was told that it had been executed once.
  ([0a99296](https://github.com/petrholik/hsqldb-wal/commit/0a99296), `ConnectionAbortTest`, `LostAnswerTest`)
- **See all committed changes in a transaction that locks its tables.** With MVLOCKS,
  a REPEATABLE READ or SERIALIZABLE transaction that changes data locks each table it
  uses until it ends, but it read the rows as they were when the transaction began,
  not when it got the lock.
  ([a21588a](https://github.com/petrholik/hsqldb-wal/commit/a21588a), `RepeatableReadTest`)
- **Do not report the commit of a transaction lost by a shutdown.** When a session was
  closed by SHUTDOWN or by another session, its uncommitted changes were rolled back,
  but a following commit() or setAutoCommit(true) of the connection returned without
  an error, as if they were stored.
  ([f58f24e](https://github.com/petrholik/hsqldb-wal/commit/f58f24e), `ClosedSessionTest`)
- **Do not open a database twice while it is being closed.** A database was marked as
  closed before its structures were released and it was removed from the registry. A
  connection made at this time opened the same object again, and the closing thread
  then removed the structures of the open database, or removed it from the registry,
  so that the next connection opened the files a second time.
  ([229da4a](https://github.com/petrholik/hsqldb-wal/commit/229da4a), `DatabaseReopenTest`)
- **Do not return a value of a sequence again after a crash.** A statement that reads
  no table, such as CALL NEXT VALUE FOR, did not write the state of the sequence to
  the log in autocommit mode, so the same values were returned again after a crash.
  ([8ad9658](https://github.com/petrholik/hsqldb-wal/commit/8ad9658), `SequenceDurabilityTest`)
- **Keep the table when its sequence is dropped with CASCADE.** DROP SEQUENCE ...
  CASCADE dropped each table with a column generated from the sequence, with all the
  rows of the table. The guide mentions only views, routines and triggers.
  ([a5271c4](https://github.com/petrholik/hsqldb-wal/commit/a5271c4), `DropCascadeTest`)
- **Store all bits of bytes given for a BIT column.** When the value of a BIT VARYING
  column or parameter was given as bytes, with setBytes, setObject or updateBytes or
  as the result of a Java function, the number of the bytes was taken as the number of
  the bits, so two bytes were stored as two bits.
  ([171d538](https://github.com/petrholik/hsqldb-wal/commit/171d538), `BitParameterTest`)
- **Keep a length with a letter in the statements of views and routines.** A length
  such as 1K was left out when the statement of a view, a routine or a trigger was
  stored, so CLOB(1K) became CLOB(). A view with it was refused, and a database with
  such a procedure, function or trigger could not be opened again after it was closed.
  ([c7f0ae6](https://github.com/petrholik/hsqldb-wal/commit/c7f0ae6), `StoredLengthTest`)
- **Keep the values of sequences and identity columns in their limits.** After the
  largest value of its type was inserted into an identity column, the next generated
  value was outside the limits: an INTEGER column continued with -2147483648, a
  SMALLINT column with 32768, and a database closed in this state could not be opened,
  as the script had RESTART WITH 2147483648.
  ([942a625](https://github.com/petrholik/hsqldb-wal/commit/942a625), `SequenceLimitTest`)
- **Refuse an SQL setting that the stored definitions cannot be read with.** SET
  DATABASE SQL REFERENCES, TYPES, NAMES, REGULAR NAMES, SYNTAX or UNIQUE NULLS could
  be changed when a view, routine, trigger, table, right or row was not valid with the
  new value.
  ([10045d5](https://github.com/petrholik/hsqldb-wal/commit/10045d5), `SettingsChangeTest`)
- **Keep the columns when their type is dropped with its schema.** After DROP SCHEMA
  ... CASCADE, the columns of tables in other schemas kept the dropped domain or
  distinct type, and the database could not be opened again. They now get the base
  type, as with DROP DOMAIN and DROP TYPE.
  ([d6ddf9a](https://github.com/petrholik/hsqldb-wal/commit/d6ddf9a), `DropCascadeTest`)
- **Do not drop a collation that is used.** DROP COLLATION dropped a collation used by
  a column, DROP SCHEMA ... CASCADE one used by a column, a domain or a type of
  another schema, and DROP CHARACTER SET one used by a collation.
  ([0e9323c](https://github.com/petrholik/hsqldb-wal/commit/0e9323c), `CollationReferenceTest`)
- **Keep the schema of a collation in stored statements.** A view that used a
  collation of the user (COLLATE c1) was stored without the schema of the collation.
  After a restart the database could not be opened: "user lacks privilege or object
  not found: C1".
  ([4f09c7d](https://github.com/petrholik/hsqldb-wal/commit/4f09c7d), `StoredCollationNameTest`)
- **Give the columns of CREATE TABLE AS a type that can be stored.** A column made
  from an empty array, from an array of arrays, of LOBs or of intervals got a type
  that could not be read, so the database could not be opened again. The elements
  stored in a column made from an empty array became NULL.
  ([4211ed0](https://github.com/petrholik/hsqldb-wal/commit/4211ed0), `CreateTableAsTypeTest`)
- **Keep the text of procedures with a single SET, SELECT INTO or SIGNAL.** The text
  of such a body was put together from the compiled statement instead of the recorded
  text. SELECT ... INTO was stored as an empty body and SET o = (SELECT ...) as SET O
  = (), so that the database could not be opened again, and no table used by the
  procedure could be altered.
  ([b874fc5](https://github.com/petrholik/hsqldb-wal/commit/b874fc5), `RoutineTextTest`)
- **Open a database with a row filter that is no longer valid.** An object that is
  used in the filter of a GRANT, such as a table, view, function, sequence or schema,
  can be dropped or renamed. The GRANT statement in the script file then failed and
  the database could not be opened again.
  ([f7488e7](https://github.com/petrholik/hsqldb-wal/commit/f7488e7), `RowFilterTest`)
- **Read QUEUE and NOWAIT after WHEN in CREATE TRIGGER.** A trigger with a Java class,
  a condition and a queue was written to the script as WHEN (...) QUEUE n, as
  documented, but only QUEUE n WHEN (...) was read. A database with such a trigger
  could not be opened again.
  ([4eec063](https://github.com/petrholik/hsqldb-wal/commit/4eec063), `TriggerConditionTest`)
- **Keep the references of the columns after ALTER TABLE.** The sequence of an
  identity column added by ALTER TABLE could be dropped, and the database could not be
  opened afterwards. A sequence, a domain or a type no longer used by a column after
  ALTER TABLE could not be dropped until the database was opened again, and DROP
  SEQUENCE ... CASCADE dropped the table with all its rows, although it did not use
  the sequence.
  ([5850b8b](https://github.com/petrholik/hsqldb-wal/commit/5850b8b), `ColumnReferenceTest`)
- **Compare the values of a subquery with a row on the left side.** (SELECT a, b FROM
  t) = (1, 2) was true for any values, because the number of the columns of a subquery
  on the left was taken from its list of expressions, which is empty.
  ([036776d](https://github.com/petrholik/hsqldb-wal/commit/036776d), `RowSubqueryTest`)
- **Divide integers by decimals and by larger integers correctly.** An integer divided
  by a DECIMAL had the type of the integer, and the divisor was cut to an integer too:
  10 / 2.5 returned 5, 100 / 1.21 returned 100, and 10 / 0.4 failed with a division by
  zero.
  ([5ee7e96](https://github.com/petrholik/hsqldb-wal/commit/5ee7e96), `NumberDivisionTest`)
- **Do not return a wrong difference of large numbers.** The difference of two INTEGER
  or BIGINT values that is out of the range of the type was returned with the opposite
  sign, for example 2147483647 for -2147483648 - 1. Conditions such as i - 1 \> 0 were
  true for such rows, and UPDATE stored the wrong value.
  ([fdd37d6](https://github.com/petrholik/hsqldb-wal/commit/fdd37d6), `NumberSubtractionTest`)
- **Do not search an index by a subquery of the same row.** A condition such as
  `SELECT * FROM t WHERE t.i = (SELECT q.j FROM t q WHERE q.i = t.i) + 0` returned no
  rows when the column i had an index or was the primary key. An expression that
  contains a subquery was treated as independent of the row of t, so its value was
  calculated before the first row was read and only the rows with this value were
  searched.
  ([9bf517b](https://github.com/petrholik/hsqldb-wal/commit/9bf517b), `CorrelatedIndexTest`)
- **Find the columns of joins in parentheses with USING.** The columns joined with
  USING or NATURAL JOIN come first in a joined table and are left out of its tables,
  but the position of the other columns was counted as if this was not so.
  ([30f1a7e](https://github.com/petrholik/hsqldb-wal/commit/30f1a7e), `NestedJoinTest`, `StoredStatementsTest`)
- **Convert the values of a UNION to the common type.** When the queries of a UNION,
  EXCEPT or INTERSECT had columns of different types, only the type of the expression
  was changed. The type of a CAST was replaced, so CAST(v AS VARCHAR(2)) returned the
  whole text, and id / 2 was calculated as a decimal number.
  ([8f24d78](https://github.com/petrholik/hsqldb-wal/commit/8f24d78), `UnionTypeTest`)
- **Do not ignore the errors of statements in loops.** An error of a statement in a
  WHILE, REPEAT or LOOP statement was ignored unless the statement was the last one in
  the loop. The routine went on and its other changes were committed.
  ([cbb3a90](https://github.com/petrholik/hsqldb-wal/commit/cbb3a90), `LoopErrorTest`)
- **Compile the statements of a string in the context left by the previous ones.** All
  statements of a string are compiled before the first is executed, and they were
  executed as compiled. After SET SCHEMA, the next statements in the string used the
  tables of the previous schema: SET SCHEMA s2; DROP TABLE t dropped the table t of
  the previous schema, and an INSERT or UPDATE changed it.
  ([9005e2f](https://github.com/petrholik/hsqldb-wal/commit/9005e2f), `StatementListContextTest`)
- **Correct LIMIT in DELETE and UPDATE.** DELETE FROM t WHERE ... LIMIT 1 OFFSET 1
  ignored the OFFSET and deleted another row. An OFFSET, which is not documented for
  these statements, is refused now. In the PostgreSQL and MySQL modes, LIMIT 0 means
  no rows, but it deleted or updated all of them.
  ([285ccfe](https://github.com/petrholik/hsqldb-wal/commit/285ccfe), `LimitDataChangeTest`)
- **Check the rights for changes through a ResultSet.** A row could be updated,
  deleted and inserted through an updatable ResultSet with only the right to select,
  and also in a session that is read only. The check was there, but for types of
  statements that are never set.
  ([8bab32f](https://github.com/petrholik/hsqldb-wal/commit/8bab32f), `ResultSetRightsTest`)
- **Combine the row filters of several grants.** When a right with a FILTER was
  granted twice to a role, or to two roles of a user, the filters were lost and all
  the rows were accessible. The filters were also lost in the script file of the
  database, so the rights changed when the database was opened again.
  ([622da07](https://github.com/petrholik/hsqldb-wal/commit/622da07), `RowFilterTest`)
- **Grant and revoke the right to one routine only.** GRANT EXECUTE ON SPECIFIC
  FUNCTION gave the right to all the functions with the same name, REVOKE took it from
  all of them. The rights are stored with the same statement, so a user with the right
  to a function also had the right to a function with this name that was created
  later, but only after the database was opened again.
  ([6288cc2](https://github.com/petrholik/hsqldb-wal/commit/6288cc2), `GrantTest`)
- **Require the SELECT right for the returned columns of existing rows.** A user with
  the right to UPDATE or DELETE rows of a table, but not to SELECT them, could read
  any column of the rows by asking for it as a generated key, for example with
  executeUpdate("UPDATE t SET a = 5", new String\[\]{"SECRET"}).
  ([d3e559d](https://github.com/petrholik/hsqldb-wal/commit/d3e559d), `GeneratedKeysRightsTest`)
- **Do not freeze when the last database is closed.** The pools of common values were
  cleared under another lock than the one used for adding values. When the last
  database was closed while other threads used values, for example of a database being
  opened, a thread could go into an endless loop that kept the lock: all threads of
  the program that used HyperSQL stopped for ever.
  ([cbec000](https://github.com/petrholik/hsqldb-wal/commit/cbec000), `ValuePoolHashMapTest`, `ValuePoolTest`)
- **End other sessions without stopping the whole database.** ALTER SESSION ...
  RELEASE rolled back the transaction of the other session while it held the lock of
  the transaction manager. When that session was executing a statement, it waited for
  its end, and the statement waited for the lock.
  ([ca98ef1](https://github.com/petrholik/hsqldb-wal/commit/ca98ef1), `AlterSessionTest`)
- **Close the database when its sessions wait for each other.** SHUTDOWN closed the
  sessions one after another in the order of their connections and waited for the end
  of the statement of each one. When a session waited for the transaction of a later
  one, or of the session that executed SHUTDOWN, the shutdown never ended, and nobody
  could connect to end it.
  ([b3598aa](https://github.com/petrholik/hsqldb-wal/commit/b3598aa), `AlterSessionTest`, `ShutdownWaitTest`)
- **Read the contents of a CLOB or BLOB before the LOBs are locked.** The contents of
  a new CLOB or BLOB were read from the program or from the network while all LOBs of
  the database were locked. When the contents came slowly, every other session that
  used a LOB waited, a lost client blocked them until the connection timed out, and
  two databases that copied LOBs from each other waited for ever.
  ([ca3a7ab](https://github.com/petrholik/hsqldb-wal/commit/ca3a7ab), `LobSlowContentsTest`)

### Queries

- **Do not mix the tables of views with those of the statement.** The parser kept the
  tables of a statement by their position in its text. A table inside a view got the
  position of the view plus the position in the text of the view, which can be the
  same as, or after, that of a later part of the statement.
  ([924964c](https://github.com/petrholik/hsqldb-wal/commit/924964c), `ViewNameLengthTest`)
- **Use a query named in WITH more than once.** All uses of a query named in WITH
  share one table, but each use changed it for itself: it took its range over into the
  query that uses it, or moved its own conditions into it.
  ([3e084e3](https://github.com/petrholik/hsqldb-wal/commit/3e084e3), `NamedSubqueryTest`)
- **Return all rows of a RIGHT or FULL JOIN with OR in WHERE.** When each part of an
  OR in WHERE can use an index, each part is searched on its own. The rows of the
  right table that have no match in the left one were searched only for the first
  part, so that `SELECT * FROM a RIGHT JOIN b ON a.x = b.x WHERE b.id = 5 OR b.id = 6`
  returned only the row with 5.
  ([22fefb6](https://github.com/petrholik/hsqldb-wal/commit/22fefb6), `OuterJoinTest`)
- **Evaluate the right table of a RIGHT or FULL JOIN once.** A subquery in FROM that
  depends on the outer query was evaluated for each row of the left table and once
  more to find the rows of the right table that have no match. The rows got new ids
  each time, so that the rows with a match were returned again as if they had none.
  ([298d45d](https://github.com/petrholik/hsqldb-wal/commit/298d45d), `OuterJoinTest`, [ticket 1677](https://sourceforge.net/p/hsqldb/bugs/1677/))
- **Do not join the rows without a key in chained joins with USING.** When a FULL JOIN
  with USING or a NATURAL FULL JOIN was followed by another one, the value of the key
  was compared with a list of columns that already contained the column of the table
  being joined.
  ([cfe50ab](https://github.com/petrholik/hsqldb-wal/commit/cfe50ab), `OuterJoinTest`)
- **Join by the names of a column list in USING and NATURAL JOIN.** SELECT \* FROM a
  JOIN b b(x, id, n) USING (id) joined by the column of b that is called ID in the
  table instead of the one called ID in the list, or failed with "object not found" or
  an exception.
  ([428d2ac](https://github.com/petrholik/hsqldb-wal/commit/428d2ac), `OuterJoinTest`)
- **Do not change the query of a view for the conditions of a statement.** When a view
  was used in WITH or in a derived table, the conditions of the statement could be
  added to the compiled query of the view itself, not to the copy for the statement.
  ([c749eee](https://github.com/petrholik/hsqldb-wal/commit/c749eee), `ViewConditionTest`)
- **Return TRUE or FALSE for IS \[NOT\] TRUE and IS \[NOT\] FALSE of NULL.** The
  result was NULL, so that WHERE b IS NOT TRUE did not find the rows with NULL. NULL
  IS NOT TRUE failed with an internal error, and a value of another type was returned
  itself in the select list.
  ([a971491](https://github.com/petrholik/hsqldb-wal/commit/a971491), `BooleanTestTest`)
- **Allow VALUES as the subquery of IN, ANY, ALL and MATCH.** The index of the table
  of the values was created after the table, so that the first execution of each
  statement failed with an internal error. Duplicate values are removed for IN and =
  ANY, as each of them would return the row again when the values are joined.
  ([2c522c3](https://github.com/petrholik/hsqldb-wal/commit/2c522c3), `ValuesPredicateTest`)
- **Use ORDER BY, LIMIT and FETCH after VALUES in a subquery.** They were ignored
  without an error, and all the rows were returned, also for WITH, INSERT ... SELECT
  and MERGE. VALUES can also be used now as a scalar subquery, a row subquery and in
  ARRAY(...) and JSON\_ARRAY(...), which failed with an internal error.
  ([c4d917b](https://github.com/petrholik/hsqldb-wal/commit/c4d917b), `ValuesLimitTest`)
- **Apply ORDER BY and LIMIT after a query in parentheses to its result.** (SELECT a
  FROM t LIMIT 2) ORDER BY a sorted the table first, so that other rows were returned.
  ORDER BY after an ordered and limited query had no effect, LIMIT after an ordered
  query removed its order, and a second LIMIT was refused.
  ([e07d12a](https://github.com/petrholik/hsqldb-wal/commit/e07d12a), `NestedOrderByTest`)
- **Accept a parameter that does not fit in the column in IN.** A parameter in the
  list of IN was converted to the type of the column, so that WHERE c IN (?) was
  refused with 22001 or 22003 when the value was longer than a VARBINARY(n) column or
  out of the range of a DECIMAL(p, s) column, while WHERE c = ? finds no row.
  ([417f9c6](https://github.com/petrholik/hsqldb-wal/commit/417f9c6), `InParameterTest`)
- **Compare all columns of a row in IN when a column is repeated.** With an index on
  a, (a, a) IN ((1, 2), (2, 1)) was true for all rows with 1 or 2 in a, because only
  the first of the two conditions was used. The statement returned, updated or deleted
  wrong rows, some of them twice.
  ([cec5dd8](https://github.com/petrholik/hsqldb-wal/commit/cec5dd8), `RowInSubqueryTest`)
- **Accept a list of values and columns without a name in WITH.** WITH q(a, b) AS
  (VALUES (1, 2)) SELECT q.a FROM q failed because the column was not found, and
  without the list of names there was an internal error. The values were read from
  their own table, which has another name.
  ([4c87b5d](https://github.com/petrholik/hsqldb-wal/commit/4c87b5d), `NamedSubqueryColumnsTest`)
- **Select all columns of a table that is not joined by their names.** The columns of
  a USING clause were left out of every asterisk with the name of a table, also of
  those of the tables that do not take part in the join or are joined with ON.
  ([89ed78e](https://github.com/petrholik/hsqldb-wal/commit/89ed78e), `JoinAsteriskTest`)
- **Give the parameters in all row comparisons a type.** Parameters in (a, b) \< (?,
  ?), (a, b) BETWEEN (?, ?) AND (?, ?), a IS DISTINCT FROM ?, or a comparison of a row
  with a subquery were refused with an error that a cast is needed, although (a, b) =
  (?, ?) worked.
  ([e43356d](https://github.com/petrholik/hsqldb-wal/commit/e43356d), `RowParameterTest`)
- **Evaluate the arguments of GREATEST, LEAST and COALESCE only once.** GREATEST and
  LEAST compared copies of their arguments, so the time doubled with each argument and
  20 of them took a minute. The value that was returned was not the one that was
  compared, so GREATEST(RAND(), 0.5) could return less than 0.5.
  ([ed94576](https://github.com/petrholik/hsqldb-wal/commit/ed94576), `SingleEvaluationTest`)
- **Refuse a subquery with several columns as one value.** A subquery with two columns
  was accepted where one value is needed. INSERT INTO t(a) VALUES ((SELECT a, b FROM
  t)) stored a Java array in the column, operators and functions failed with a
  ClassCastException, and UPDATE or DELETE with such a condition found no rows.
  ([82a7faa](https://github.com/petrholik/hsqldb-wal/commit/82a7faa), `ScalarSubqueryTest`)
- **Refuse conditions that are not boolean.** IF, WHILE, REPEAT and CASE statements
  accepted a condition of any type, and a number, a text or two values were never
  true. In a CASE expression it failed with a ClassCastException when it was
  evaluated.
  ([7b6c1b7](https://github.com/petrholik/hsqldb-wal/commit/7b6c1b7), `BooleanConditionTest`)
- **Resolve variables and outer columns in every LIMIT.** A parameter of a routine, a
  column of a trigger row or a column of an outer query in the LIMIT of a DELETE, an
  UPDATE or a UNION failed with a NullPointerException when the statement was
  executed.
  ([76532f6](https://github.com/petrholik/hsqldb-wal/commit/76532f6), `LimitVariableTest`)
- **Read the subqueries in the VALUES of IN, ANY and ALL.** A subquery in a list of
  values that is used by a predicate, such as x IN (VALUES (0 + (SELECT a FROM o)),
  (5)), was not in the list of the subqueries of the statement and was never executed.
  ([9a4a1f2](https://github.com/petrholik/hsqldb-wal/commit/9a4a1f2), `ValuesPredicateTest`)
- **Describe all conditions and values in EXPLAIN PLAN.** The plan of a statement with
  a list of values as the subquery, such as x IN (VALUES (1), (5)), with a literal
  NULL without a type or with IS NOT NULL for a row was only the text of a
  NullPointerException or of an internal error.
  ([f54721b](https://github.com/petrholik/hsqldb-wal/commit/f54721b), `ExplainPlanTest`)
- **Tell a value that begins with a subquery from a query.** In the SET clause of
  UPDATE and MERGE and in the lists of VALUES and IN, brackets followed by SELECT were
  always read as a query. A LIMIT after such a value became a part of the subquery, so
  UPDATE t SET a = (SELECT b FROM u) LIMIT 1 changed all rows.
  ([b0d9c9a](https://github.com/petrholik/hsqldb-wal/commit/b0d9c9a), `SubqueryValueTest`)
- **Handle NULL without a type in NOT, aggregates, UNNEST and OVERLAPS.** NOT NULL,
  MAX(NULL) and the other aggregates, COUNT(DISTINCT NULL), UNNEST(NULL), v LIKE 'a'
  ESCAPE NULL and (d, NULL) OVERLAPS (d, NULL) failed with an internal error
  (NullPointerException).
  ([5d5f139](https://github.com/petrholik/hsqldb-wal/commit/5d5f139), `LiteralNullTest`)
- **Do not change the constant of BETWEEN for the second comparison.** A constant text
  that is compared with a date is converted once. In BETWEEN the converted constant
  was then also used by the other comparison, which had been prepared for a text, and
  '2020-01-15' BETWEEN text\_column AND date\_column failed with a ClassCastException.
  ([4dafe74](https://github.com/petrholik/hsqldb-wal/commit/4dafe74), `BetweenTest`)
- **Give each word of SQL its own number.** 64 pairs of words had the same number and
  were taken for each other. A function named MATCHED was executed as SPACE, one named
  SERVER as LENGTH, and statements with a wrong word, such as CREATE OBJECT for CREATE
  TYPE or TIME ZONE written as TIME PARTIAL, were accepted.
  ([96782d6](https://github.com/petrholik/hsqldb-wal/commit/96782d6), `TokensTest`)

### Aggregates and GROUP BY

- **Evaluate the condition in the FILTER of aggregate functions correctly.** The
  condition was left out when a query is resolved. A value list or a subquery in it
  was never filled, so that COUNT(\*) FILTER (WHERE a IN (1, 2)) returned 0 or failed.
  A condition on the columns of a view or of a derived table failed or used other
  columns.
  ([4a42eed](https://github.com/petrholik/hsqldb-wal/commit/4a42eed), `AggregateFilterTest`)
- **Compare all the parts of two subqueries in an aggregate function.** An aggregate
  function that is used several times in a query is calculated once. Subqueries were
  taken as the same when they had the same tables and equal columns and conditions,
  but DISTINCT, the kind and the condition of a join, ORDER BY, LIMIT and OFFSET were
  ignored.
  ([35c6322](https://github.com/petrholik/hsqldb-wal/commit/35c6322), `SimilarSubqueriesTest`)
- **Accept groups without values in ROLLUP and CUBE.** SUM or AVG of a DECIMAL column
  in a query with GROUP BY ROLLUP, CUBE or GROUPING SETS failed with a
  NullPointerException when all the values of a group were NULL. An aggregate function
  with FILTER failed the same way when no row of a group matched the condition.
  ([826b0ff](https://github.com/petrholik/hsqldb-wal/commit/826b0ff), `GroupingSetsTest`)
- **Accept a constant part in a condition with aggregates.** HAVING 1 = 1 AND
  COUNT(\*) \> 2 failed with an internal error, also with COUNT(\*) \> 2 AND TRUE or
  COUNT(\*) \> 2 OR 1 = 0. The constant part is removed from the condition and the
  rest was not known as an expression with an aggregate.
  ([7f8a3f8](https://github.com/petrholik/hsqldb-wal/commit/7f8a3f8), `ConstantConditionTest`)
- **Return the value of GROUPING for the group of the row.** GROUPING in HAVING, or in
  an expression with an aggregate, was calculated for the last grouping set instead of
  the set of the row: a query with HAVING GROUPING(a) = 1 returned no rows.
  ([d029f55](https://github.com/petrholik/hsqldb-wal/commit/d029f55), `GroupingSetsTest`)
- **Sort by the value of the expression with ROLLUP and CUBE.** ORDER BY with an
  expression of the grouped columns was calculated for the rows before the grouping
  sets, so the rows of ROLLUP, CUBE and GROUPING SETS were not sorted by it, and ORDER
  BY 1 failed with an internal error when the column was an expression such as a + 1.
  ([f9b51b6](https://github.com/petrholik/hsqldb-wal/commit/f9b51b6), `GroupingSetsTest`)
- **Return one row for GROUP BY ().** SELECT 1 FROM t GROUP BY () returned a row for
  each row of the table and no row for an empty table, and columns of the table were
  accepted in the select list. The empty grouping set is a single group.
  ([044a591](https://github.com/petrholik/hsqldb-wal/commit/044a591), `GroupingSetsTest`)
- **Call user-defined aggregate functions with ROLLUP and CUBE.** A query with
  grouping sets and an aggregate function defined by CREATE AGGREGATE FUNCTION failed
  with an internal error. The function keeps its own state, which cannot be combined
  for several groups, so the values of the argument are collected and the function is
  called for each set.
  ([41818b3](https://github.com/petrholik/hsqldb-wal/commit/41818b3), `GroupingSetsTest`)
- **Group by an expression beside ROLLUP or inside parentheses.** GROUP BY a + 1,
  ROLLUP(b) grouped the rows by b only and returned NULL for a + 1. The same happened
  with an expression in parentheses, such as GROUPING SETS((a + 1, b), b), because the
  columns of the expression were used in place of the expression.
  ([0a76596](https://github.com/petrholik/hsqldb-wal/commit/0a76596), `GroupingSetsTest`)
- **Keep a single element of ROLLUP and CUBE together.** ROLLUP((a, b)) was the same
  as ROLLUP(a, b) and CUBE((a, b)) as CUBE(a, b), so rows for the sets with a or b
  only were returned. ROLLUP(x) and CUBE(x) with the alias of a column of the select
  list was a simple GROUP BY without the row of the total.
  ([bd1cb7d](https://github.com/petrholik/hsqldb-wal/commit/bd1cb7d), `GroupingSetsTest`)
- **Refuse columns that depend on the key with ROLLUP and CUBE.** SELECT id, name FROM
  t GROUP BY id is accepted when id is the key of the table. With ROLLUP, CUBE or
  GROUPING SETS the name was always NULL. It must be in the grouping set, for example
  ROLLUP((id, name)).
  ([0ee0897](https://github.com/petrholik/hsqldb-wal/commit/0ee0897), `GroupingSetsTest`)
- **Return the values of other columns with GROUP BY the key.** With GROUP BY the key
  of a table, other columns of the table can be in the select list. HAVING with such a
  column compared NULL, for example SELECT id, n FROM t GROUP BY id HAVING n = 20
  returned no rows and HAVING n IS NULL returned all of them.
  ([b054d69](https://github.com/petrholik/hsqldb-wal/commit/b054d69), `GroupByKeyTest`)
- **Use columns of the outer query in the aggregates of a subquery.** In a subquery
  such as (SELECT SUM(d.v \* t.n) FROM d WHERE d.id = t.id), the aggregate was
  assigned to the outer query because of the column t.n. The query was refused, or
  failed with an internal error when the outer query had GROUP BY.
  ([3ca7b96](https://github.com/petrholik/hsqldb-wal/commit/3ca7b96), `OuterColumnAggregateTest`)
- **Check the columns in the subqueries of grouped queries.** A subquery in HAVING
  could use a column that is not in GROUP BY. It was NULL there, so for example SELECT
  s FROM t GROUP BY s HAVING EXISTS (SELECT 1 FROM u WHERE u.v \< t.n) returned no
  rows, and with NOT EXISTS all of them.
  ([546aba3](https://github.com/petrholik/hsqldb-wal/commit/546aba3), `GroupedColumnsTest`)
- **Refuse aggregates in the conditions of an aggregated query.** SELECT MAX(v) FROM t
  WHERE id \< COUNT(\*) failed with an internal error when it was executed. An
  aggregate in WHERE or ON is now refused with the error that was used for a query
  without other aggregates.
  ([1897af4](https://github.com/petrholik/hsqldb-wal/commit/1897af4), `GroupedColumnsTest`)
- **Return an INTEGER for the average of integers.** AVG and MEDIAN of an INTEGER,
  SMALLINT or TINYINT column have the type of the column, but the value was a Long.
  SUBSTRING(s FROM AVG(id)), LEFT(s, AVG(id)) and similar functions failed with a
  ClassCastException, a function in Java could not be called with it, and getObject()
  returned a Long.
  ([69a7edb](https://github.com/petrholik/hsqldb-wal/commit/69a7edb), `UnionTypeTest`, `ValueTypeTest`)
- **Use the columns of the table for a view in aggregates of subqueries.** UPDATE v
  SET a = (SELECT MAX(v.b + n) FROM o), where v is a view, failed with an internal
  error, and so did DELETE, MERGE and other views with such a subquery. In INSERT ...
  ON DUPLICATE KEY UPDATE the function got the value of another column when the view
  has the columns in another order.
  ([e3310e9](https://github.com/petrholik/hsqldb-wal/commit/e3310e9), `ViewAggregateTest`)
- **Open a database with a grouped query that is not valid now.** A column that is not
  grouped in a subquery of HAVING was accepted by older versions, with a wrong result
  or a NullPointerException. It is refused now, which prevented opening a database
  with such a view, routine or trigger.
  ([a7ba903](https://github.com/petrholik/hsqldb-wal/commit/a7ba903), `GroupedColumnsTest`)

### MERGE, INSERT, UPDATE and DELETE

- **Delete the rows in MERGE as DELETE does.** The rows of WHEN MATCHED THEN DELETE
  were handled as updated rows without new data. The rows that reference them stayed
  with ON DELETE CASCADE, the triggers of UPDATE were fired instead of those of
  DELETE, and the statement failed with a NullPointerException on a table with an
  identity or generated column, with ON UPDATE or with system versioning, and when it
  also updated a referenced key.
  ([f374dfb](https://github.com/petrholik/hsqldb-wal/commit/f374dfb), `MergeDeleteTest`)
- **Insert all rows of MERGE that do not match.** A row of the source that did not
  satisfy a condition on the source alone, or a condition that is always false, was
  skipped, so WHEN NOT MATCHED did not insert it. MERGE ... ON t.id = x.a AND x.b \>
  10 lost the rows with a lower b, and ON FALSE inserted nothing.
  ([1327c24](https://github.com/petrholik/hsqldb-wal/commit/1327c24), `MergeConditionTest`, `MergeRightsTest`, [ticket 1727](https://sourceforge.net/p/hsqldb/bugs/1727/))
- **Evaluate the values of MERGE only for the inserted rows.** The values of WHEN NOT
  MATCHED AND ... THEN INSERT were evaluated before the condition, so an error in the
  values of a row that is not inserted, such as a division by zero that the condition
  excludes, ended the whole statement.
  ([4e71212](https://github.com/petrholik/hsqldb-wal/commit/4e71212), `MergeValuesTest`)
- **Report the error of a value in MERGE.** Any error in the values or conditions of
  WHEN MATCHED was reported as a cardinality violation, SQLSTATE 21000: a division by
  zero, a wrong number, a signal from a function, and also a timeout or a transaction
  that has to be repeated.
  ([e01d0ce](https://github.com/petrholik/hsqldb-wal/commit/e01d0ce), `MergeValuesTest`)
- **Change the table in MERGE through a view.** MERGE into an updatable view found the
  rows of the view, not those of its table. UPDATE and DELETE returned the number of
  rows but changed nothing, and INSERT put the values into the wrong columns when the
  view has its columns in another order.
  ([9a87c4e](https://github.com/petrholik/hsqldb-wal/commit/9a87c4e), `MergeViewTest`)
- **Execute the subqueries in the WHEN conditions of MERGE.** The values of IN, ANY
  and ALL and the scalar subqueries in the condition of WHEN MATCHED AND ... or WHEN
  NOT MATCHED AND ... were never read. Such a condition was never true, so WHEN
  MATCHED AND t.id IN (1, 2) THEN DELETE deleted nothing, without an error.
  ([7aea1c1](https://github.com/petrholik/hsqldb-wal/commit/7aea1c1), `MergeConditionTest`)
- **Ignore the historic rows when an inserted row has a duplicate key.** REPLACE,
  INSERT IGNORE and INSERT ... ON DUPLICATE KEY UPDATE also found the historic rows of
  a system versioned table. A row with the key of a deleted row was not inserted, and
  a row that had been updated could not be replaced: the statement failed with a
  unique constraint violation.
  ([e7edf46](https://github.com/petrholik/hsqldb-wal/commit/e7edf46), `InsertDuplicateKeyTest`)
- **Find out which views can be updated from their definition.** An UPDATE or DELETE
  on a view with a UNION failed with a NullPointerException and an UPDATE of a column
  with an expression with an ArrayIndexOutOfBoundsException. Both are now refused with
  the error 42545.
  ([3eeee49](https://github.com/petrholik/hsqldb-wal/commit/3eeee49), `ViewUpdatabilityTest`)
- **Change the rows of views that are based on a view with a subquery.** An UPDATE or
  DELETE on a view was silently lost if the view selected from another view with a
  subquery in its select list: the statement returned the number of the rows, but the
  table stayed as it was.
  ([4b88e2d](https://github.com/petrholik/hsqldb-wal/commit/4b88e2d), `ViewUpdatabilityTest`)
- **Accept a subquery in ON DUPLICATE KEY UPDATE.** A subquery that used the existing
  row, as in x = VALUES(x) + (SELECT COUNT(\*) FROM t z WHERE z.id \< t.id), threw a
  NullPointerException: its table had the same position as the new row, which was then
  lost.
  ([51611da](https://github.com/petrholik/hsqldb-wal/commit/51611da), `InsertDuplicateKeyTest`)
- **Update the columns of the table in ON DUPLICATE KEY UPDATE on a view.** INSERT
  INTO v ... ON DUPLICATE KEY UPDATE x = 1 changed the column of the table that has
  the position of x in the view, such as the primary key instead of x. An expression
  with a column of the view or with VALUES() threw a NullPointerException.
  ([2b2ad3d](https://github.com/petrholik/hsqldb-wal/commit/2b2ad3d), `InsertDuplicateKeyTest`)
- **Set the ON UPDATE columns in ON DUPLICATE KEY UPDATE and REPLACE.** A column with
  ON UPDATE CURRENT\_TIMESTAMP kept its value in the rows that were updated by INSERT
  ... ON DUPLICATE KEY UPDATE, because the rows had already been read once.
  ([938f68d](https://github.com/petrholik/hsqldb-wal/commit/938f68d), `UpdatedColumnTest`)
- **Count the columns of SELECT \* in a SET clause.** UPDATE t SET (i, j) = (SELECT \*
  FROM u) was refused, although u has two columns, and UPDATE t SET i = (SELECT \*
  FROM u) failed with an internal error. The number of the columns was compared before
  the asterisk was replaced with the columns of the table.
  ([d804df0](https://github.com/petrholik/hsqldb-wal/commit/d804df0), `SetClauseQueryTest`)
- **Accept VALUES(column) in subqueries of ON DUPLICATE KEY UPDATE.** INSERT ... ON
  DUPLICATE KEY UPDATE a = (SELECT n + VALUES(b) FROM o) was refused because b was not
  found. (SELECT n + VALUES(b) FROM o) + 0 failed with an internal error, unless
  another column of the row was used in the subquery.
  ([9822f26](https://github.com/petrholik/hsqldb-wal/commit/9822f26), `InsertDuplicateKeyTest`)

### Foreign keys and triggers

- **Lock the tables of foreign keys when their key is removed.** With LOCKS and
  MVLOCKS, a statement that deletes or changes a key locked the referencing tables
  only if the foreign key has an action such as ON DELETE CASCADE. Without one, a row
  that another transaction had just added was not seen or was seen too soon: the key
  was removed and the row was left without it, or the statement failed because of a
  row that was then rolled back.
  ([ffb0691](https://github.com/petrholik/hsqldb-wal/commit/ffb0691), `ForeignKeyTransactionsTest`, [ticket 1687](https://sourceforge.net/p/hsqldb/bugs/1687/))
- **Check foreign keys against the changes of other transactions in MVCC.** In MVCC
  the tables are not locked and a session reads its snapshot. A row that references a
  key was refused as soon as another transaction had deleted the key, also when that
  one was rolled back later.
  ([a50b9ad](https://github.com/petrholik/hsqldb-wal/commit/a50b9ad), `ForeignKeyMvccSequenceTest`, `ForeignKeyMvccTest`, `ForeignKeyTransactionsTest`, [ticket 1687](https://sourceforge.net/p/hsqldb/bugs/1687/), [ticket 1696](https://sourceforge.net/p/hsqldb/bugs/1696/))
- **Execute the subqueries in the WHEN condition of a trigger.** The subqueries and
  the lists of IN in the condition were not executed, so that conditions such as n.x
  IN (1, 3) or n.x IN (SELECT ...) were never true and the trigger never fired, or NOT
  IN and NOT EXISTS were always true.
  ([4bc465f](https://github.com/petrholik/hsqldb-wal/commit/4bc465f), `TriggerConditionTest`)
- **Use the new columns in the triggers after ALTER TABLE.** A trigger kept the old
  definition of its table. After ADD COLUMN ... BEFORE, the row variables read other
  columns, UPDATE OF fired for other columns, and Java triggers got the old column
  names with the new rows.
  ([af9d435](https://github.com/petrholik/hsqldb-wal/commit/af9d435), `TriggerAlterTableTest`)
- **Fire the UPDATE triggers for the updated columns only.** A statement trigger with
  UPDATE OF was fired by each UPDATE and MERGE and by the referential actions,
  whatever columns they updated. So was a row trigger when the row was updated by ON
  DELETE SET NULL or SET DEFAULT.
  ([436c6bd](https://github.com/petrholik/hsqldb-wal/commit/436c6bd), `TriggerActivationTest`)
- **Cascade updates and deletes over any number of levels.** ON UPDATE CASCADE of a
  table that references itself, or of tables that reference each other, stopped after
  the second level, because each foreign key was followed only once.
  ([7656f7f](https://github.com/petrholik/hsqldb-wal/commit/7656f7f), `ReferentialActionTest`)
- **Follow the keys changed by BEFORE triggers and generated columns.** The
  referential actions used only the columns of the SET clause. When a BEFORE UPDATE
  trigger changed another key, or the key was a generated column, the rows that
  referenced it kept the old value and had no parent.
  ([7b8ddad](https://github.com/petrholik/hsqldb-wal/commit/7b8ddad), `TriggerActivationTest`, `TriggerForeignKeyTest`)
- **Check the foreign keys without an action after all the changes.** NO ACTION was
  checked while the changes of the statement were collected. A reference was accepted
  when its row was updated by the same statement, even if the reference was not:
  UPDATE t SET id = id + 1 on a table that references itself left rows without a
  parent.
  ([2860735](https://github.com/petrholik/hsqldb-wal/commit/2860735), `ForeignKeyNoActionTest`, `TriggerForeignKeyTest`)
- **Do not reference the historic rows of system versioned tables.** A row could
  reference a key that was deleted or changed in a system versioned table, because the
  historic rows still have the key. The new row had no parent. The historic rows of
  the referencing table were checked by ALTER TABLE ... ADD FOREIGN KEY, which failed
  if their parents had been deleted.
  ([9b1a51e](https://github.com/petrholik/hsqldb-wal/commit/9b1a51e), `SystemVersionedForeignKeyTest`)
- **Keep the names of the tables with the old and new rows of a trigger.** The script
  of a trigger had OLD TABLE for its NEW TABLE, and the name of an OLD TABLE was the
  word after it, so the database could not be opened again. A column of such a table
  was accepted in the action and in the condition of the trigger, and each change of
  the table then failed with an internal error.
  ([0a3b47a](https://github.com/petrholik/hsqldb-wal/commit/0a3b47a), `TriggerTransitionTableTest`)
- **Refuse a foreign key when its columns are compared in different ways.** A foreign
  key was accepted between strings with different collations, between BINARY and
  VARBINARY, and between BIGINT and DOUBLE. A row was accepted when its value was
  equal to that of a parent for one of the types, but a change of the parent used the
  comparison of the other one.
  ([8e4923f](https://github.com/petrholik/hsqldb-wal/commit/8e4923f), `ForeignKeyTypesTest`)
- **Drop a column of a foreign key that references its own table.** DROP COLUMN
  reported success, but kept the column when it was a part of a FOREIGN KEY that
  references its own table: the table was replaced once more with a copy that had only
  lost the constraint.
  ([1ba3ef5](https://github.com/petrholik/hsqldb-wal/commit/1ba3ef5), `DropSelfReferenceTest`)
- **Check the rows for the foreign key of an added column.** ALTER TABLE ADD COLUMN
  with a FOREIGN KEY and a DEFAULT value, a generated or an identity column did not
  check the rows that were already in the table, so they could reference rows that do
  not exist.
  ([b31edf1](https://github.com/petrholik/hsqldb-wal/commit/b31edf1), `AlterTableAddForeignKeyTest`)
- **Check ON DELETE SET NULL when a column is made NOT NULL.** The check was made for
  the opposite change: ALTER COLUMN SET NOT NULL was accepted for the column of a
  FOREIGN KEY with a SET NULL action, although such a key can't be created on a NOT
  NULL column, and SET NULL was then refused, so the change could not be undone.
  ([4ea0f8a](https://github.com/petrholik/hsqldb-wal/commit/4ea0f8a), `NotNullConstraintTest`)
- **Lock the tables of triggers that are fired by other triggers.** In the transaction
  models LOCKS and MVLOCKS a statement locks the tables it uses before it is executed.
  Only the tables of the triggers of the changed table were included.
  ([aafe374](https://github.com/petrholik/hsqldb-wal/commit/aafe374), `NestedTriggerLockTest`)

### Transactions and sessions

- **Lock the referencing tables for a REPLACE that changes a key.** REPLACE updates
  the row that has the same key, but only the locks of an INSERT were taken. In the
  LOCKS and MVLOCKS modes another transaction could add a reference to a key at the
  time REPLACE changed it, and the row was left without its key.
  ([8bd06b2](https://github.com/petrholik/hsqldb-wal/commit/8bd06b2), `ForeignKeyTransactionsTest`)
- **Do not wait for a transaction that has already ended in MVCC.** A statement that
  finds a row changed by another transaction waits for the end of that transaction.
  When it was rolled back just before the statement started to wait, nobody woke the
  statement up.
  ([a59cbb7](https://github.com/petrholik/hsqldb-wal/commit/a59cbb7), `MvccWaitTest`)
- **Do not wait for idle sessions in schema changes in MVCC.** A session that waited
  for a schema change and whose statement was no longer valid after it, or one that
  had used several statements in a transaction before the database was changed from
  MVLOCKS to MVCC, was considered to be starting a transaction for ever.
  ([0e67df8](https://github.com/petrholik/hsqldb-wal/commit/0e67df8), `SchemaChangeWaitTest`)
- **Support COMMIT AND CHAIN and ROLLBACK AND CHAIN.** The statements with AND \[NO\]
  CHAIN are described in the guide, but the word CHAIN was not known and they were
  always refused.
  ([03d13f5](https://github.com/petrholik/hsqldb-wal/commit/03d13f5), `TransactionChainTest`)
- **End a waiting statement and a loop with the time limit and cancel.**
  setQueryTimeout(), Statement.cancel() and ALTER SESSION ... END STATEMENT had no
  effect on a statement that waited for a lock as the first one of its transaction or
  in autocommit, on a schema change that waited, on the loops of a routine and on its
  functions that call themselves.
  ([a85a656](https://github.com/petrholik/hsqldb-wal/commit/a85a656), `StatementCancelTest`)
- **Commit the changes that Java routines make in autocommit.** The CALL of an SQL
  procedure that uses no table itself was not a statement of a transaction. When it
  called Java routines, their statements started a transaction that was not committed
  in autocommit.
  ([9bb1bd4](https://github.com/petrholik/hsqldb-wal/commit/9bb1bd4), `JavaRoutineChangesTest`)
- **End an aborted transaction with the statement that called the Java routine.** When
  the transaction of a session was aborted by a deadlock or a conflict while a Java
  routine executed a statement, the transaction was rolled back at once, in the middle
  of the outer statement.
  ([aded1e9](https://github.com/petrholik/hsqldb-wal/commit/aded1e9), `JavaRoutineChangesTest`)
- **Tell a session that its transaction was rolled back by another one.** ALTER
  SESSION ... RELEASE rolled back the transaction of an idle session, but the session
  was not told. Its next statements and COMMIT succeeded, and only the changes made
  after the rollback were stored, a part of the transaction.
  ([c77545f](https://github.com/petrholik/hsqldb-wal/commit/c77545f), `AlterSessionTest`, `ClosedSessionTest`)
- **Allow changes after a READ UNCOMMITTED transaction.** SET TRANSACTION ISOLATION
  LEVEL READ UNCOMMITTED makes the next transaction read only. The connection remained
  read only for ever after this transaction: each INSERT, UPDATE and DELETE was
  refused with 25006, although isReadOnly() returned false.
  ([198c56f](https://github.com/petrholik/hsqldb-wal/commit/198c56f), `TransactionCharacteristicsTest`)
- **Compile statements again after a session table is dropped.** A prepared statement
  that used a table declared in the session went on using it after DROP TABLE: it
  returned its rows and inserted new ones. When another table with the same name was
  declared, the statement still worked with the dropped one, and so did a statement
  that was prepared later with the same text.
  ([71cff5a](https://github.com/petrholik/hsqldb-wal/commit/71cff5a), `SessionTableStatementTest`)
- **Leave no session table when its declaration is refused.** When DECLARE LOCAL
  TEMPORARY TABLE was refused because of a CLOB or BLOB column, or because its query
  failed, the table was declared nevertheless. The next correct declaration was then
  refused because the name already existed.
  ([34dc06b](https://github.com/petrholik/hsqldb-wal/commit/34dc06b), `SessionTableDeclareTest`)
- **Allow prepared statements that set session variables.** A prepared SET of a
  session variable failed with an internal error ("unsupported internal operation:
  StatementDMQL"), in process as a RuntimeException. SET v = ? was refused with 42567.
  ([5ae8881](https://github.com/petrholik/hsqldb-wal/commit/5ae8881), `SessionVariableTest`)

### Opening and closing a database

- **Let a connection wait for the automatic close of the database.** With
  shutdown=true, a connection that was made while the last one was being closed failed
  with "attempt to connect while db opening /closing", or it was closed at once
  together with the database.
  ([2ad765b](https://github.com/petrholik/hsqldb-wal/commit/2ad765b), `DatabaseReopenTest`)
- **Close the database after a refused connection with shutdown=true.** When the
  connection that opened a database with shutdown=true was refused, for example
  because of a wrong password, the database stayed open and locked although nobody was
  connected to it.
  ([3e295b8](https://github.com/petrholik/hsqldb-wal/commit/3e295b8), `DatabaseReopenTest`)

### Rights

- **Check the rights for each part of a MERGE.** The right to delete was not checked
  at all, and the right to insert only when the statement had a list of columns. A
  user with only the right to update could delete all rows and insert new ones.
  ([66fbbea](https://github.com/petrholik/hsqldb-wal/commit/66fbbea), `MergeRightsTest`)
- **Apply row filters and periods to all rows of a RIGHT or FULL JOIN.** A right to
  read some rows only, given by GRANT SELECT ON ... FILTER, was not checked for the
  rows of the right table that have no match in the left one. A user could read the
  other rows with SELECT \* FROM a RIGHT JOIN t ON FALSE.
  ([9404c61](https://github.com/petrholik/hsqldb-wal/commit/9404c61), `OuterJoinTest`)
- **Look up the names of a row filter in the table only.** The filter of GRANT SELECT
  ON t FILTER (WHERE x = 1) was resolved with the names used by the query. A user who
  may read only some of the rows could get other rows by giving the columns of the
  table other names: SELECT \* FROM t q(x, id) compared the column ID with 1.
  ([007331f](https://github.com/petrholik/hsqldb-wal/commit/007331f), `RowFilterTest`)
- **Count only the rows of the row filter in SELECT COUNT(\*).** COUNT(\*) of a table
  without a condition returns the number of rows in the store of the table. This was
  used also for a user with a filter in GRANT, who got the number of all rows of the
  table.
  ([8f986e2](https://github.com/petrholik/hsqldb-wal/commit/8f986e2), `RowFilterTest`)
- **Compile a row filter for each statement that uses it.** The filter of a GRANT was
  compiled once and its subqueries were shared by all statements of all users. This
  had several consequences: The tables of the subqueries used the same range positions
  as those of `the statement.`
  ([02f2d43](https://github.com/petrholik/hsqldb-wal/commit/02f2d43), `RowFilterTest`)
- **Remove the rights to the dropped columns.** ALTER TABLE ... DROP COLUMN kept the
  rights that were granted to the column. When no other column was left in the right,
  the script of the database could not be written: CHECKPOINT and SHUTDOWN only logged
  an error, and the .log file was kept and grew.
  ([bcc601a](https://github.com/petrholik/hsqldb-wal/commit/bcc601a), `GrantTest`)
- **Keep the columns of GRANT REFERENCES in the script.** GRANT REFERENCES
  (\<columns\>) was written to the script of the database without the columns. After
  the database was opened again, the right was valid for all the columns of the table.
  ([1a00b64](https://github.com/petrholik/hsqldb-wal/commit/1a00b64), `GrantTest`)
- **Keep the TRIGGER right.** GRANT TRIGGER ON \<table\> was refused unless another
  right was listed before TRIGGER, and then the TRIGGER right was lost. It was also
  not taken into account when a part of the rights was revoked.
  ([8ce761a](https://github.com/petrholik/hsqldb-wal/commit/8ce761a), `GrantTest`)
- **Grant EXECUTE on all the routines of a schema.** GRANT EXECUTE ON ALL ROUTINES IN
  SCHEMA stored the right under the name of each routine instead of its specific name,
  so nothing was granted.
  ([1047040](https://github.com/petrholik/hsqldb-wal/commit/1047040), `GrantTest`)
- **Limit GRANT ALL with a row filter to the rows of the filter.** GRANT ALL ON
  \<table\> FILTER (WHERE ...) gave the rights to all the rows. Its filter was set on
  the object that is shared by the owners of all tables, so the owner of another
  schema did not see the rows of his own tables that did not satisfy the filter, in
  all the databases of the process.
  ([3d23462](https://github.com/petrholik/hsqldb-wal/commit/3d23462), `RowFilterTest`)
- **Check the SELECT right of statements that use no column.** A user with any other
  right to a table, such as INSERT, could count its rows with SELECT COUNT(\*), SELECT
  1 or EXISTS. The right to SELECT at least one of the columns is now needed.
  ([1e4ac59](https://github.com/petrholik/hsqldb-wal/commit/1e4ac59), `GrantTest`)
- **Use the row filter in changes with IN conditions.** An UPDATE or DELETE with a
  condition such as id IN (1, 2) failed with an IndexOutOfBoundsException for a user
  whose right has a FILTER, and changed rows outside the filter in HSQLDB 2.7.3.
  ([d968b1f](https://github.com/petrholik/hsqldb-wal/commit/d968b1f), `RowFilterChangeTest`)
- **Apply the SELECT filter to changes with an own row filter.** When both the SELECT
  right and the UPDATE or DELETE right of a user had a FILTER, only the second one was
  used. The user updated and deleted rows that the SELECT right hides.
  ([0e8d918](https://github.com/petrholik/hsqldb-wal/commit/0e8d918), `ResultSetRightsTest`, `RowFilterChangeTest`)
- **Refuse TRUNCATE when the right to delete has a row filter.** TRUNCATE TABLE
  removed all the rows of a table, also those that the FILTER of the DELETE or SELECT
  right of the user hides. The same was possible with the options AND COMMIT and
  VERSIONING TO.
  ([90b51ac](https://github.com/petrholik/hsqldb-wal/commit/90b51ac), `TruncateRightsTest`)
- **Do not change the rows of read only tables.** After SET TABLE ... READ ONLY the
  rows could still be changed or removed by TRUNCATE TABLE ... AND COMMIT, TRUNCATE
  TABLE ... VERSIONING TO, TRUNCATE SCHEMA, by the referential actions of a foreign
  key and by triggers that were created before.
  ([5f5d419](https://github.com/petrholik/hsqldb-wal/commit/5f5d419), `ReadOnlyTableTest`)
- **Require the UPDATE right for REPLACE and ON DUPLICATE KEY UPDATE.** A user with
  only the INSERT right to a table could change any of its rows with REPLACE or INSERT
  ... ON DUPLICATE KEY UPDATE. The statements now need the UPDATE right to the columns
  that are set, and to all columns for REPLACE.
  ([2009fb6](https://github.com/petrholik/hsqldb-wal/commit/2009fb6), `InsertDuplicateKeyRightsTest`)
- **Use the FILTER of the rights to a view.** The FILTER was ignored when the query of
  the view was merged into the statement, so the user could read and change all the
  rows of the view, and UPDATE, DELETE and MERGE failed when the columns of the view
  had other names than those of the table.
  ([ac2329a](https://github.com/petrholik/hsqldb-wal/commit/ac2329a), `RowFilterChangeTest`, `ViewFilterTest`)
- **Find the rights to a routine by its specific name.** A user with EXECUTE on a
  function WITH GRANT OPTION could not grant it to others (0L000), because the right
  was searched with the name of the function, but it is stored with its specific name.
  ([2170f4a](https://github.com/petrholik/hsqldb-wal/commit/2170f4a), `GrantTest`)
- **Revoke the rights granted by any user.** When a right was granted by several
  users, REVOKE by the owner or by an administrator changed only the last of the
  grants, so the right could remain although the statement was successful.
  ([28e7f01](https://github.com/petrholik/hsqldb-wal/commit/28e7f01), `GrantTest`)
- **Remove the rights of a dropped role or user from the grantor.** The rights that a
  user had granted to a role or to another user stayed in the TABLE\_PRIVILEGES and
  the other views of the INFORMATION\_SCHEMA after the role or the user was dropped,
  also as rights of a new one with the same name.
  ([2e45890](https://github.com/petrholik/hsqldb-wal/commit/2e45890), `GrantTest`)
- **Keep WITH GRANT OPTION when the database is opened again.** The option was not
  written to the script and the log, so users who could grant their rights to others
  lost this after a restart. The rights that were granted several times by different
  users were written repeatedly.
  ([79c6411](https://github.com/petrholik/hsqldb-wal/commit/79c6411), `GrantTest`)
- **Show the keys of a table to a user with rights to columns.** Selecting from
  KEY\_COLUMN\_USAGE or SYSTEM\_KEY\_INDEX\_USAGE of the INFORMATION\_SCHEMA failed
  with an internal error when the user had rights to some of the columns of any table
  with a key.
  ([df288ab](https://github.com/petrholik/hsqldb-wal/commit/df288ab), `GrantTest`)
- **Refuse columns and filters in a GRANT for all tables of a schema.** GRANT and
  REVOKE with a list of columns ON ALL TABLES IN SCHEMA failed with an internal error.
  A FILTER was accepted for a role without a check, also for tables without the
  columns of the filter, which then could not be read by the role.
  ([9c8f370](https://github.com/petrholik/hsqldb-wal/commit/9c8f370), `GrantTest`)
- **Allow all subqueries in the FILTER of a right.** A FILTER with a subquery that
  uses the columns of the filtered row was refused with 42501 and no name, but only
  when it was the first subquery of the condition. As the second one it was accepted
  and gave the right rows.
  ([599bca6](https://github.com/petrholik/hsqldb-wal/commit/599bca6), `RowFilterTest`)

### Tables, views and stored definitions

- **Use the new size of a column in the views and routines.** When the type of a
  column was only extended, for example from VARCHAR(5) to VARCHAR(50), the views and
  the routines with the column kept the old size. SELECT \* FROM the view then failed
  with "string data, right truncation" as soon as the table had a longer value, until
  the database was opened again.
  ([741dc5e](https://github.com/petrholik/hsqldb-wal/commit/741dc5e), `AlterTableWidenTest`)
- **Use the new table after a system period is added or dropped.** ALTER TABLE ... ADD
  PERIOD FOR SYSTEM\_TIME makes a new table, but the foreign keys, the views, the
  routines and the triggers still used the old one. The keys of new rows were not
  found, rows with references could be deleted, and the views returned no rows until
  the database was opened again.
  ([93b7977](https://github.com/petrholik/hsqldb-wal/commit/93b7977), `AlterTablePeriodTest`)
- **Calculate the generated columns from the stored values.** A generated column was
  calculated from the values of INSERT and MERGE before they were rounded, truncated
  or padded according to the types of the columns. With n DECIMAL(5,2) and m GENERATED
  ALWAYS AS (n \* 10), the insertion of 1.239 stored 1.24 in n and 12.39 in m, and any
  later UPDATE of the row changed m to 12.40.
  ([ac716b8](https://github.com/petrholik/hsqldb-wal/commit/ac716b8), `GeneratedColumnValuesTest`)
- **Store the text of expressions so that it can be read again.** These expressions in
  a CHECK constraint or a generated column were written to the .script file in a form
  that could not be read, or that had another meaning after the database was opened
  again: x - (-5) was written as x--5, which starts a comment the difference of two
  datetimes lost its interval type a NULL with CAST was written without its type, and
  x \<\> NULL as `x IS NOT NULL` a UUID constant and a VARCHAR constant in CASE lost
  their types CONCAT\_WS repeated the separator and had numbers in place of the
  `parentheses` a quote in the template of CAST ... FORMAT was not doubled DATE\_ADD
  and DATE\_SUB were written without parentheses A checkpoint, SCRIPT and SHUTDOWN
  failed with OVERLAPS, OVERLAY, INSERT and TIMESTAMP\_WITH\_ZONE.
  ([e448198](https://github.com/petrholik/hsqldb-wal/commit/e448198), `StoredExpressionTest`)
- **Convert the values and the indexes when ALTER COLUMN changes the comparison.**
  ALTER COLUMN ... SET DATA TYPE changed only the definition of the column when the
  type of the values stayed the same. The indexes kept the old order with a new
  collation and when BINARY, UUID or BIT was changed to VARBINARY, BINARY or BIT
  VARYING.
  ([663d002](https://github.com/petrholik/hsqldb-wal/commit/663d002), `AlterColumnTypeTest`)
- **Store the asterisk of a view or a routine with names that can be read again.** The
  statement of a view, a routine or a trigger is stored with the list of the columns
  in place of an asterisk (HSQLDB ticket 1765). The list had the names of the columns
  of the table and not those of the statement, so a list of names after the table, a
  subquery with columns without a name, VALUES, UNNEST or a table function could not
  be used in a view.
  ([891ec2d](https://github.com/petrholik/hsqldb-wal/commit/891ec2d), `StoredStatementsTest`, [ticket 1765](https://sourceforge.net/p/hsqldb/bugs/1765/))
- **Keep the columns of a NATURAL JOIN in views and routines.** A NATURAL JOIN in the
  statement of a view, a routine or a trigger was stored as it was written. When a
  column was added to one of the tables and the other one had a column with this name,
  the tables were joined on it too, and the rows of the view disappeared without an
  error.
  ([f2480c3](https://github.com/petrholik/hsqldb-wal/commit/f2480c3), `NaturalJoinTest`)
- **Do not change a table when a dependent object can't be compiled with it.** ALTER
  TABLE compiled the views, routines and triggers after it had replaced the table.
  When one of them was no longer valid, for example because of an ambiguous column
  name, or because the query needs a dropped unique constraint, the statement failed,
  but the table was changed and the database could not be opened again.
  ([bd359a7](https://github.com/petrholik/hsqldb-wal/commit/bd359a7), `DependentObjectsTest`)
- **Allow null values after a NOT NULL constraint is dropped.** ALTER TABLE DROP
  CONSTRAINT with the name of a NOT NULL constraint reported success, but the column
  still refused null values, and the name of the constraint was lost. The column stays
  NOT NULL only when it has another such constraint.
  ([ddfc540](https://github.com/petrholik/hsqldb-wal/commit/ddfc540), `NotNullConstraintTest`)
- **Keep all the named NOT NULL constraints of a column.** Only the first NOT NULL
  constraint of a column was written to the script. Another one, added with ADD
  CONSTRAINT ... CHECK (a IS NOT NULL), was lost when the database was opened again,
  and the column accepted null values after the first one was dropped.
  ([687a045](https://github.com/petrholik/hsqldb-wal/commit/687a045), `NotNullConstraintTest`)
- **Reference the columns used as arguments of SQL functions.** A generated column or
  a trigger condition with a call of an SQL or Java function did not reference the
  columns in the arguments. DROP COLUMN of such a column failed with an unrelated
  error, and after that every INSERT into the table failed with a
  NullPointerException.
  ([cb2ee0f](https://github.com/petrholik/hsqldb-wal/commit/cb2ee0f), `FunctionArgumentReferenceTest`)
- **Compute the generated columns from the right column after a failed ALTER.** ALTER
  TABLE makes a new table and resolves the expressions of the generated columns with
  its columns. The old table used the same expressions. When the statement failed
  later, for example because of a duplicate value, and it had added a column BEFORE
  another one, the old table computed its generated columns from the wrong column, or
  failed with an exception.
  ([b1af9a3](https://github.com/petrholik/hsqldb-wal/commit/b1af9a3), `GeneratedColumnAlterTest`)
- **Compile the expressions again after a column is made longer.** After ALTER COLUMN
  SET DATA TYPE that keeps the values, such as VARCHAR(3) to VARCHAR(8), the generated
  columns and CHECK constraints that use the column still had the old type.
  ([ef4bfb9](https://github.com/petrholik/hsqldb-wal/commit/ef4bfb9), `AlterColumnTypeExpressionTest`)
- **Compute the generated columns again when the type of a column is changed.** ALTER
  COLUMN SET DATA TYPE converted the values of the column, but the generated columns
  that use it kept the old ones. For example, after DECIMAL(10, 2) was changed to
  DECIMAL(10, 1), a column AS (x \* 2) had twice the value before the rounding.
  ([b531d7c](https://github.com/petrholik/hsqldb-wal/commit/b531d7c), `AlterColumnTypeExpressionTest`, `AlterColumnTypeGeneratedTest`)
- **Refuse parameters in the definitions of schema objects.** A question mark or a
  named parameter was accepted in a CHECK constraint, a generated column, a view, a
  routine, a trigger or the FILTER of a GRANT. These have no values for it, so
  inserting into the table, calling the routine or reading the table by the role
  failed with an internal error, a view returned nothing.
  ([ae74bd9](https://github.com/petrholik/hsqldb-wal/commit/ae74bd9), `ParameterInDefinitionTest`)
- **Change all parts of ALTER TABLE ... MODIFY, or none.** MODIFY in the Oracle syntax
  mode changed the type, the default, the identity and the nullability of a column one
  by one. After a change of the type that converts the values, the others were lost,
  for example NOT NULL.
  ([457cf99](https://github.com/petrholik/hsqldb-wal/commit/457cf99), `ModifyColumnTest`)
- **Keep the old view when ALTER VIEW is refused, and its triggers.** ALTER VIEW
  compiled only the views that use the view directly. The others, routines and
  triggers used the old view until the database was opened again. When a dependent
  object could not be used with the new view, there was a General error, or the
  statement did nothing without an error, and the view or the other object could not
  be used any longer.
  ([ec07ae4](https://github.com/petrholik/hsqldb-wal/commit/ec07ae4), `AlterViewTest`)
- **Keep the comments on triggers and on the columns of views.** The comments set with
  COMMENT ON TRIGGER, and COMMENT ON COLUMN for a view, were not written to the
  script. They were lost when the database was closed.
  ([7e1c883](https://github.com/petrholik/hsqldb-wal/commit/7e1c883), `CommentTest`)
- **Keep the type DATE of the Oracle syntax mode in stored statements.** In the ORA
  syntax mode DATE is TIMESTAMP(0), but the views, routines and triggers were stored
  with the word DATE. When the database was opened again they were read with the SQL
  type DATE, so CAST(t AS DATE) in a view or a variable DECLARE d DATE in a function
  lost the time of the values, and after an ALTER TABLE they were TIMESTAMP(0) once
  more.
  ([d5c286a](https://github.com/petrholik/hsqldb-wal/commit/d5c286a), `OracleDateTest`)
- **Name the trigger that prevents ALTER TABLE.** A change of a column that a trigger
  could not use was refused with the error of the statement in the trigger, without
  its name. The error is now 42502 with the name of the trigger and the reason, as for
  a view.
  ([11e642a](https://github.com/petrholik/hsqldb-wal/commit/11e642a), `TriggerAlterTableTest`)
- **Open a database with routines that change a view with triggers.** A database with
  a routine or trigger that changes a view with INSTEAD OF triggers could not be
  opened again: the script has the routines before the triggers, and at that point the
  view cannot be changed.
  ([839a482](https://github.com/petrholik/hsqldb-wal/commit/839a482), `InsteadOfTriggerRoutineTest`)
- **Remove the references of a dropped schema.** After DROP SCHEMA ... CASCADE the
  objects of other schemas that were used by the schema could not be dropped or
  changed: "dependent objects exist: S2.V", although the view did not exist any more.
  ([cf133bb](https://github.com/petrholik/hsqldb-wal/commit/cf133bb), `DropSchemaReferenceTest`)

### Sequences and identity columns

- **Accept SET as the first option of an identity column.** ALTER TABLE ... ALTER
  COLUMN id SET INCREMENT BY 5, which is an example in the guide, was refused with
  "type not found: INCREMENT", as were the other options with SET. They worked only
  after RESTART.
  ([a5ad549](https://github.com/petrholik/hsqldb-wal/commit/a5ad549), `IdentityOptionsTest`)
- **Return a new value of a sequence for each statement and row.** NEXT VALUE FOR in
  SET, RETURN, IF and other statements without rows returned the value of the previous
  statement again, so two assignments in a procedure got the same number and a number
  already returned by CALL NEXT VALUE FOR was returned by the next SET.
  ([38679eb](https://github.com/petrholik/hsqldb-wal/commit/38679eb), `NextValueTest`)
- **Change the sequence of an identity column with its type.** After ALTER COLUMN, the
  sequence of an identity column kept the old type and its limits: a column changed
  from SMALLINT to BIGINT still ended at 32767 and RESTART WITH 50000 was refused, and
  each INSERT without a value failed with an internal error after a change to DECIMAL.
  ([65f67f5](https://github.com/petrholik/hsqldb-wal/commit/65f67f5), `IdentityTypeTest`)
- **Use the sequence instead of the default of an identity column.** An identity
  column with a DEFAULT clause always had the default value, and the database could
  not be opened again. Such a column could be made with CREATE TABLE or by adding the
  sequence or the default with ALTER TABLE.
  ([db3e99f](https://github.com/petrholik/hsqldb-wal/commit/db3e99f), `IdentityDefinitionTest`)
- **Keep the values used while the options of a sequence are changed.** ALTER SEQUENCE
  and ALTER COLUMN ... SET set the sequence back to the value it had when the
  statement was compiled. The values used after a statement was prepared, or while it
  waited for another transaction, were returned again.
  ([2a17946](https://github.com/petrholik/hsqldb-wal/commit/2a17946), `SequenceAlterTest`)
- **Start the sequence of RAND(-1) from its seed.** -1 was the mark for "no seed used
  yet", so the first RAND(-1) of a session returned an arbitrary number instead of the
  sequence of this seed.
  ([0da0de7](https://github.com/petrholik/hsqldb-wal/commit/0da0de7), `RandomSeedTest`)

### Procedures and functions

- **Convert the return value of a function to the declared type.** The value of RETURN
  and of a function in Java kept its own type. A function RETURNS DECIMAL(5,2) that
  returned an INTEGER failed with a ClassCastException when its value was read or
  stored, RETURNS SMALLINT returned 100000, RETURNS DATE returned a value with a time
  that was not equal to the date, and RETURNS CHAR(4) was not padded.
  ([80f8012](https://github.com/petrholik/hsqldb-wal/commit/80f8012), `FunctionReturnTest`)
- **Return an array from a function.** RETURN ARRAY\[1, 2\] failed with a
  NullPointerException, and RETURN ARRAY(SELECT ...) was refused in a function that
  returns an array but accepted in one that returns a single value.
  ([b04dd90](https://github.com/petrholik/hsqldb-wal/commit/b04dd90), `ArrayRoutineTest`)
- **Do not use condition handlers for transaction conflicts.** In MVCC a statement
  that changes a row of an uncommitted transaction waits for the other transaction and
  is then repeated as a whole. In a routine with a handler for SQLEXCEPTION the
  internal error for this was handled as an error of the routine: it went on after its
  changes had been undone and then the statement was repeated, so some changes were
  made twice and COMMIT failed with a NullPointerException, which lost the
  transaction.
  ([83a5849](https://github.com/petrholik/hsqldb-wal/commit/83a5849), `HandlerConflictTest`)
- **Execute one condition handler for an error.** When a block had a handler for a
  SQLSTATE and another one for SQLEXCEPTION, both were executed, and the result of the
  last one was used. An EXIT handler followed by a CONTINUE handler did not leave the
  block.
  ([dcf5ec6](https://github.com/petrholik/hsqldb-wal/commit/dcf5ec6), `HandlerChoiceTest`)
- **Handle not found conditions and warnings where they are raised.** A handler for
  NOT FOUND, SQLWARNING or the SQLSTATE of a warning was only executed by its own
  block, after the whole IF statement, loop or inner block with the condition had
  ended.
  ([b88905b](https://github.com/petrholik/hsqldb-wal/commit/b88905b), `HandlerWarningTest`)
- **Undo all the changes of the block of an UNDO handler.** When the error was raised
  in an inner block, an IF statement or a loop, the UNDO handler of the enclosing
  block kept the changes. In triggers it never undid any. The changes are now rolled
  back to the start of the block with the handler, as documented.
  ([57ddb37](https://github.com/petrholik/hsqldb-wal/commit/57ddb37), `UndoHandlerTest`)
- **Correct LEAVE and ITERATE in routines.** LEAVE of a FOR statement also ended the
  enclosing block or loop. ITERATE in the last row of a FOR statement ended the
  enclosing ones. ITERATE of a REPEAT statement did not check the condition, so the
  loop `went on, possibly for ever.`
  ([2b616cb](https://github.com/petrholik/hsqldb-wal/commit/2b616cb), `LeaveIterateTest`)
- **Let handlers and cursors use the variables of their block.** The variables
  declared in a block were not found in the condition handlers and cursors declared
  after them. Worse, the variables declared in the statement of a handler took the
  place of those of the block with the handler and changed their values.
  ([5f33e3b](https://github.com/petrholik/hsqldb-wal/commit/5f33e3b), `HandlerVariableTest`)
- **Keep the variables of an inner block when a handler is executed.** When an error
  in an inner block or in a FOR statement was handled by a handler of an enclosing
  block and the statement of the handler had variables, they took the place of the
  variables of the inner block, which went on with wrong values after a CONTINUE
  handler.
  ([4bf82a3](https://github.com/petrholik/hsqldb-wal/commit/4bf82a3), `HandlerVariableTest`)
- **Allow WHILE statements and labels in triggers.** The action of a trigger can be a
  routine statement with loops, but WHILE and all labels were refused. Without a label
  a LOOP statement could not be left.
  ([0d330b0](https://github.com/petrholik/hsqldb-wal/commit/0d330b0), `LeaveIterateTest`, `LoopErrorTest`)
- **Undo all changes of a statement that called a Java routine.** A Java routine
  executes its statements in the same session. Each of them moved the start of the
  changes that belong to the outer statement. When the outer statement failed after
  it, the changes made before the last statement of the routine stayed in the
  transaction, and were committed with it.
  ([ddda87c](https://github.com/petrholik/hsqldb-wal/commit/ddda87c), `JavaRoutineChangesTest`, `StatementCancelTest`)
- **Keep a NOT FOUND condition inside its trigger or routine.** When a trigger or a
  called routine executed a statement that found no rows, the statement that had
  started it was reported as NOT FOUND, although it had changed rows itself.
  ([57a7441](https://github.com/petrholik/hsqldb-wal/commit/57a7441), `NestedConditionTest`)
- **Set the OUT parameters of a procedure to null when it begins.** When a
  CallableStatement was executed again and the procedure did not set an OUT parameter,
  for example because no row was found, the program got the value that the previous
  call had returned.
  ([4028403](https://github.com/petrholik/hsqldb-wal/commit/4028403), `OutParameterTest`)

### Numbers and conversions

- **Compare exact numbers with DOUBLE in the same way on both sides.** A DOUBLE was
  compared with a BIGINT or DECIMAL as a DOUBLE when it was on the left side and as a
  DECIMAL when it was on the right side. For numbers with more than 15 digits, a = b
  and b = a gave different results, and the rows of joins and of IN depended on the
  order of the tables and on the indexes.
  ([2a94c03](https://github.com/petrholik/hsqldb-wal/commit/2a94c03), `NumberComparisonTest`)
- **Refuse arithmetic on strings, binary values and arrays.** Operations such as
  VARCHAR \* VARCHAR or VARBINARY - VARBINARY were accepted because the types have a
  common type, and then failed with an internal error when a row was read or inserted.
  ([123a060](https://github.com/petrholik/hsqldb-wal/commit/123a060), `ExpressionArithmeticTypesTest`)
- **Compute WIDTH\_BUCKET for large ranges.** The function failed with 22003 when the
  difference of the limits was out of the range of their type, such as INTEGER columns
  with the smallest and the largest value. A number of buckets of 0 was accepted,
  although the guide says it is an error, and the index after the last of 2147483647
  buckets was returned as -2147483648.
  ([c583e05](https://github.com/petrholik/hsqldb-wal/commit/c583e05), `WidthBucketTest`)
- **Accept the types MONEY, UNIQUEIDENTIFIER and TINYBLOB.** The types MONEY and
  UNIQUEIDENTIFIER of the MSS syntax mode were refused with "unexpected token", as the
  parser did not read the name, and TINYBLOB of the MYS syntax mode failed with an
  exception.
  ([0a565e2](https://github.com/petrholik/hsqldb-wal/commit/0a565e2), `CompatibilityTypesTest`)
- **Accept BIGINT and larger numbers in LIMIT, OFFSET, FETCH and TOP.** LIMIT
  9223372036854775807, often used for "no limit", and a LIMIT with a column of the
  type BIGINT failed with a ClassCastException. TOP and LIMIT after SELECT refused
  these numbers.
  ([7861745](https://github.com/petrholik/hsqldb-wal/commit/7861745), `LimitValueTest`)
- **Declare the type of bit functions of DECIMAL values.** The result of BITAND,
  BITOR, BITXOR, BITANDNOT and BITNOT of DECIMAL values is a whole number, which can
  have more digits than the arguments. It was declared with the type of the arguments,
  so CREATE TABLE ... AS, a UNION or CASE refused BITOR(9, 6) of DECIMAL(1) values,
  and the scale did not match the value.
  ([89c114e](https://github.com/petrholik/hsqldb-wal/commit/89c114e), `BitFunctionTypeTest`)
- **Apply CAST and CONVERT to a parameter.** CAST(? AS type) only gave the type to the
  parameter, the value itself was not cast. CAST(? AS VARCHAR(3)) returned 'abcdef'
  although the column of the result is a VARCHAR(3), CHAR(n) values were not padded,
  DECIMAL and TIMESTAMP values kept or lost other digits than a constant and the
  constraints of a domain were not checked.
  ([aa2151d](https://github.com/petrholik/hsqldb-wal/commit/aa2151d), `CastParameterTest`)
- **Use the fraction of a parameter of ROUND, TRUNC and POWER.** ROUND(?, 1) and
  TRUNC(?, 1) had a parameter of the type DECIMAL without a fraction, so 2.55 was
  rounded to 3 before the function was called, and ROUND(?) of 0.5 returned 0 instead
  of 1.
  ([95c7be6](https://github.com/petrholik/hsqldb-wal/commit/95c7be6), `FractionParameterTest`, `ParameterPositionTest`)
- **Return the fraction from MOD in the Oracle mode.** In the Oracle mode the
  arguments of MOD keep their fractions, but the result had the type of the divisor:
  MOD(5.75, 2) was 1 instead of 1.75. DOUBLE arguments were cut to integers, so MOD(5,
  2.25E0) was 1 instead of 0.5 and MOD(5, 0.5E0) was a division by zero.
  ([2e3099d](https://github.com/petrholik/hsqldb-wal/commit/2e3099d), `ModuloTest`)

### Strings

- **Return UNKNOWN from LIKE for all NULL values.** A constant NULL as the pattern or
  the escape, such as s LIKE CAST(NULL AS VARCHAR(5)), was evaluated together with the
  column when no row was read yet and failed with a NullPointerException. s LIKE '%'
  was replaced by s IS NOT NULL, which is FALSE and not UNKNOWN for a NULL, so NOT s
  LIKE '%' and s NOT LIKE '%' returned the rows with a NULL.
  ([56ecba9](https://github.com/petrholik/hsqldb-wal/commit/56ecba9), `LikeTest`)
- **Match patterns with many % in LIKE without trying again and again.** When the
  characters after a % were not found, all the earlier % of the pattern were tried
  again with more characters. The time grew about nine times with each % for a string
  of 60 characters: seconds with six %, hours with ten.
  ([066d738](https://github.com/petrholik/hsqldb-wal/commit/066d738), `LikeTest`)
- **Compare the characters in LIKE the same way for all patterns.** A constant pattern
  without % and \_ was replaced by the = operator, which ignores the spaces at the
  end: s LIKE 'a' found also 'a ', but with a parameter or a column as the pattern it
  did not.
  ([6bf5ba3](https://github.com/petrholik/hsqldb-wal/commit/6bf5ba3), `LikeTest`)
- **Find all strings with the same start in an index with LIKE.** LIKE 'ab%' reads an
  index from the first string that is not smaller than ab, as long as the strings
  start with ab. This comparison did not pad the strings with spaces, but the index
  does: 'a' and 'a ' have the same place there and 'a' followed by a tab or a line end
  is before them.
  ([5449c40](https://github.com/petrholik/hsqldb-wal/commit/5449c40), `LikeTest`)
- **Keep the last parameter of SUBSTR without a length.** A prepared statement with
  SUBSTR(s, ?) had no parameter for the position: setInt was refused, and with other
  parameters after it these had wrong numbers. The parameter was registered with the
  position of the next token.
  ([bd7f45c](https://github.com/petrholik/hsqldb-wal/commit/bd7f45c), `ParameterPositionTest`)
- **Accept all numbers as positions and lengths of strings.** The sum of the position
  and the length could exceed the range of a BIGINT: SUBSTRING(s FROM 2 FOR
  9223372036854775807) was empty and OVERLAY and INSERT with such a length repeated
  the string.
  ([e7795a5](https://github.com/petrholik/hsqldb-wal/commit/e7795a5), `StringFunctionRangeTest`)
- **Correct SUBSTRING, TRIM and OVERLAY of BIT, BINARY(n) and UUID values.** OVERLAY
  of BIT strings replaced whole bytes with the bytes of the other `string:
  OVERLAY(B'10110' PLACING B'0' FROM 3) returned b000. With a BIT string and a binary
  string it is now refused, as in POSITION`
  ([e7c2d5e](https://github.com/petrholik/hsqldb-wal/commit/e7c2d5e), `BitStringTest`)
- **Return a VARCHAR from LEFT, RIGHT, TRANSLATE and UNISTR.** For a CHAR(n) argument,
  which includes the constants, the result had the type of the argument and was filled
  up with spaces to its length when it was stored or used in a UNION, CASE, VALUES
  list or array.
  ([13e72e8](https://github.com/petrholik/hsqldb-wal/commit/13e72e8), `StringFunctionTypeTest`)
- **Accept negative lengths and binary strings in REPEAT, SPACE and LPAD.** These
  calls failed with an internal error: REPEAT, SPACE, LPAD and RPAD with a negative
  number, they now return an `empty string` LPAD and RPAD with NULL as the string for
  padding, they now return NULL REPEAT of a CLOB and of a binary string, and REPEAT
  with parameters for `both arguments`
  ([91662e7](https://github.com/petrholik/hsqldb-wal/commit/91662e7), `RepeatedStringTest`)
- **Write REGEXP\_SUBSTR into the script of the database.** A table with
  REGEXP\_SUBSTR in a generated column or a CHECK constraint could be created, but
  every CHECKPOINT, SHUTDOWN and SCRIPT then failed with an internal error. The test
  stores and reads all functions.
  ([b42e556](https://github.com/petrholik/hsqldb-wal/commit/b42e556), `StoredExpressionTest`)
- **Use the unit OCTETS in POSITION, SUBSTRING and CHAR\_LENGTH.** CHAR\_LENGTH(s
  USING OCTETS) returned the number of characters POSITION(... USING OCTETS) returned
  the position after the first octet of `the character, and twice the position in a
  binary string`
  ([a485982](https://github.com/petrholik/hsqldb-wal/commit/a485982), `OctetsTest`, `StoredExpressionTest`)
- **Accept binary strings in LOCATE, INSTR, INSERT, LTRIM and RTRIM.** These functions
  accepted binary strings but failed with an internal error when they were used. TRIM,
  LTRIM and RTRIM also failed with an internal error when the character to remove had
  another type, they now refuse it with 42563.
  ([6f1fd32](https://github.com/petrholik/hsqldb-wal/commit/6f1fd32), `BinaryStringFunctionTest`, `StoredExpressionTest`)
- **Refuse invalid characters in the argument of UUID.**
  UUID('00abcdef-0000-0000-0000-00000000000g') returned another UUID, with the digits
  of the wrong character replaced by f. It is now refused with 22026, as strings with
  a wrong length already were.
  ([07d0513](https://github.com/petrholik/hsqldb-wal/commit/07d0513), `UuidTest`)
- **Check the types of the arguments of the string functions.** DIFFERENCE, HEX,
  SOUNDEX, UNISTR, UUID, LOB\_ID, FROM\_BASE64, TO\_BASE64, CRYPT\_KEY and LOAD\_FILE
  failed with an internal error when an argument was a LOB, had another type or was
  NULL.
  ([f1c2099](https://github.com/petrholik/hsqldb-wal/commit/f1c2099), `StringFunctionArgumentTest`)
- **Concatenate a string with any DOUBLE value.** The text of a DOUBLE has up to 24
  characters, for example -1.2345678901234567E-300, but it was converted to
  VARCHAR(23) when it was used together with a string. The statement failed with
  22001.
  ([f244991](https://github.com/petrholik/hsqldb-wal/commit/f244991), `DisplaySizeTest`)
- **Correct the concatenation of NULL and of values that are no strings.** CONCAT\_WS
  failed with an internal error for all values that are not `character strings. They
  are now converted, the same as with the operator ||. Binary strings and arrays are
  refused with 42563.`
  ([5478a76](https://github.com/petrholik/hsqldb-wal/commit/5478a76), `ConcatenationTest`)
- **Return strings longer than 32768 characters from IFNULL and NVL.** IFNULL, ISNULL,
  NVL and NVL2 with two strings of different types convert the values to
  VARCHAR(32768). A longer first value was refused with 22001 and a longer second
  value was cut without an error.
  ([0fa960d](https://github.com/petrholik/hsqldb-wal/commit/0fa960d), `IfNullTest`)
- **Use the real length of the results of REPLACE, REPEAT and similar functions.** The
  type of the result of REPLACE, REPEAT, SPACE, ASCIISTR, REGEXP\_REPLACE and
  REGEXP\_SUBSTR, and of LPAD and RPAD with a length that is no constant, was always
  VARCHAR(32768).
  ([4bfe724](https://github.com/petrholik/hsqldb-wal/commit/4bfe724), `StringFunctionLengthTest`)
- **Pad binary strings compared with a BINARY value on both sides.** When one of two
  binary strings is BINARY(n), the shorter one is extended with zeros before they are
  compared. This was done only when the first one was BINARY(n) and no index was used.
  ([ac37af2](https://github.com/petrholik/hsqldb-wal/commit/ac37af2), `BinaryComparisonTest`)
- **Use the start position and the options of REGEXP\_REPLACE.** The options argument
  was checked but not used, so 'i' had no effect. With a start position the text
  before it was also replaced, a position in the last character was refused, and a
  position above 2^32 was taken as a small number.
  ([3db1370](https://github.com/petrholik/hsqldb-wal/commit/3db1370), `RegexpFunctionsTest`)
- **Compare a short text column with a longer value.** A comparison of a VARCHAR or
  CHAR column with a UUID, an interval or a binary value whose text is longer than the
  column failed with "string data, right truncation". It is false now.
  ([5faf072](https://github.com/petrholik/hsqldb-wal/commit/5faf072), `TextComparisonTest`)
- **Ignore the spaces around a text that is converted.** A CHAR(n) value is filled
  with spaces, so that it could not be converted to or compared with a date, a time,
  an interval, a UUID, a binary or a bit value, only with a number or BOOLEAN.
  ([ef9700a](https://github.com/petrholik/hsqldb-wal/commit/ef9700a), `TextCastTest`, `UuidTest`)

### Dates, times and intervals

- **Store only the values that an interval column can hold.** The limits of the
  interval types were not checked for negative values and the smallest value that is
  too large (1000 in SECOND(3)) was accepted. The fields and digits that a column does
  not have were kept by INSERT ... VALUES and by CAST to a type with other fields: a
  column of the type SECOND(3,0) stored 1.75, showed 1 and was not found by c =
  INTERVAL '1' SECOND.
  ([ea8fdc4](https://github.com/petrholik/hsqldb-wal/commit/ea8fdc4), `IntervalLimitsTest`)
- **Find the values of interval columns with an index.** A condition on an indexed
  column of an interval type found no rows when the value had more seconds (or months)
  than the largest value of the first field, for example INTERVAL '2' HOUR in a column
  of the type HOUR.
  ([3facbfa](https://github.com/petrholik/hsqldb-wal/commit/3facbfa), `IntervalIndexTest`)
- **Keep the sign of intervals shorter than a second.** The text of a negative
  interval shorter than a second had no minus sign. The .script and .log files contain
  this text, so that the value was positive when the database was opened again.
  ([f287b3a](https://github.com/petrholik/hsqldb-wal/commit/f287b3a), `IntervalFractionTest`)
- **Correct the operators and the aggregates of intervals.** the sum of two intervals
  of seconds had no fraction: INTERVAL '-2.5' `SECOND + INTERVAL '-3.7' SECOND was -6`
  SUM and the difference failed with an overflow when the result had more `digits than
  the operands, SUM of 99 and 99 days for example`
  ([e22f318](https://github.com/petrholik/hsqldb-wal/commit/e22f318), `IntervalArithmeticTest`)
- **Refuse the dates before the year 1.** The text of a date has no era. A date before
  the year 1 could be the result of an expression (DATE '0001-01-01' - 1 DAY) or a
  parameter and was stored, but its text in the .script and .log files was a date of
  the year 1 or later: the value was changed when the database was opened again.
  ([f0f0015](https://github.com/petrholik/hsqldb-wal/commit/f0f0015), `DateRangeTest`)
- **Store the dates and times of Java before 1970 as they are.** A java.util.Date or
  Calendar before 1970 with a fraction of a second was stored with a negative
  fraction: 12:00:00.001 was 12:00:01.999 and could not be read as a LocalDateTime.
  ([9d8babd](https://github.com/petrholik/hsqldb-wal/commit/9d8babd), `JavaDateTimeTest`)
- **Return the day of the text for the dates before 1582.** TO\_DATE('1000-01-01',
  'YYYY-MM-DD') was 0999-12-27 and TO\_CHAR(DATE '1000-01-01', 'YYYY-MM-DD') was
  1000-01-06, as the functions used the Gregorian calendar and the literals use the
  Julian calendar before 15 October 1582.
  ([b0ff2f6](https://github.com/petrholik/hsqldb-wal/commit/b0ff2f6), `DateFormatTest`)
- **Refuse the days that a month does not have in TO\_DATE.** TO\_DATE('2021-02-31',
  'YYYY-MM-DD') and TO\_DATE('29.02.2021', 'DD.MM.YYYY') returned 28 February, while a
  literal with the same date is an error. The same in TO\_TIMESTAMP, TO\_TIMESTAMP\_TZ
  and CAST with FORMAT.
  ([73ddeed](https://github.com/petrholik/hsqldb-wal/commit/73ddeed), `DateFormatTest`)
- **Count the ISO weeks from Monday in a format with MON.** TO\_CHAR(DATE
  '2020-12-31', 'MON IYYY-IW') was Dec 2021-01, while the format with MONTH gave
  2020-53. The short name of the month switched the format to the weeks of the USA,
  which start on Sunday.
  ([bf09181](https://github.com/petrholik/hsqldb-wal/commit/bf09181), `DateFormatTest`)
- **Return the average of dates and times.** AVG(d) and MEDIAN(d) of the dates
  1980-01-01 and 1980-01-02 was 1978-03-20: the average was in seconds and the time
  was cut off as if it was in milliseconds. The average of timestamps before 1970 was
  rounded up or a second later than it should be, and the average of times with a
  fraction was a value with an invalid fraction (10:00:00.10 for 10:00:01).
  ([b9750db](https://github.com/petrholik/hsqldb-wal/commit/b9750db), `AverageDateTest`)
- **Keep no time in the sum of a date and an interval.** DATE + INTERVAL '5' HOUR had
  the type DATE, but its value had the time, which was not visible and was stored in
  the column. The row was not found by the date, GROUP BY and DISTINCT returned the
  same date several times, a primary key accepted a date twice and a foreign key
  refused it.
  ([ec8dd22](https://github.com/petrholik/hsqldb-wal/commit/ec8dd22), `DateIntervalTest`)
- **Accept all names of the units in TIMESTAMPADD and TIMESTAMPDIFF.** A unit has a
  name with SQL\_TSI and a short one, and each part of the code knew only some of
  them: TIMESTAMPDIFF(DAY, date1, date2) was refused, only SQL\_TSI\_DAY worked a
  CHECK constraint or a generated column with a short name was stored `as
  TIMESTAMPDIFF(null, ...) and the database could not be opened` the same happened
  with DATEADD('microsecond', ...), because `SQL_TSI_MICRO_SECOND could be written but
  not read`
  ([a6e8051](https://github.com/petrholik/hsqldb-wal/commit/a6e8051), `DateAddTest`)
- **Refuse too large numbers in DATEADD and ADD\_MONTHS.** The number of units was
  multiplied without a check of the result, so DATEADD('day', 9223372036854775807, d)
  returned the day before d and ADD\_MONTHS(d, 4294967297) the next month.
  ([ef44a39](https://github.com/petrholik/hsqldb-wal/commit/ef44a39), `DateAddTest`)
- **Keep the fraction of the second in TIMESTAMP\_WITH\_ZONE.** The function returned
  the timestamp with the correct time zone but with whole seconds. The type of the
  result has 9 fractional digits if the argument has more than 6.
  ([039636f](https://github.com/petrholik/hsqldb-wal/commit/039636f), `TimestampWithZoneTest`)
- **Use the zone of the session to compare values with and without a time zone.** z =
  t, where z has a time zone and t has none, compared the local time of z in its own
  time zone, although t = z used the time zone of the session. The two conditions
  found different rows.
  ([fbc9845](https://github.com/petrholik/hsqldb-wal/commit/fbc9845), `TimeZoneComparisonTest`)
- **Find the period columns of a table with a list of column names.** SELECT c, d FROM
  s q(c, d, x, y), where s is a system-versioned table, failed with an internal error,
  or used a wrong column as the start or the end of the period when the list had the
  same names in another order.
  ([8c26229](https://github.com/petrholik/hsqldb-wal/commit/8c26229), `SystemVersionedColumnNamesTest`)
- **Check the arguments of the date, interval and format functions.** TO\_CHAR,
  TO\_DATE, TO\_TIMESTAMP, ROUND, TRUNC, NUMTODSINTERVAL and NUMTOYMINTERVAL failed
  with an internal error when an argument was a CLOB. ROUND and TRUNC of a date failed
  when the unit was NULL, RAND when the seed was NULL, DATEDIFF and DATEADD when the
  unit was not a constant, NUMTODSINTERVAL when the unit was not known, and NEXT\_DAY,
  TO\_DSINTERVAL and TO\_YMINTERVAL when an argument was not a text.
  ([3b8b649](https://github.com/petrholik/hsqldb-wal/commit/3b8b649), `DateFunctionArgumentTest`)
- **Keep the fraction of a second in NUMTODSINTERVAL.** NUMTODSINTERVAL(1.5, 'SECOND')
  returned one second and NUMTODSINTERVAL(0.0001, 'DAY') eight seconds. The guide says
  that the function converts the number like CAST, which keeps the fraction.
  ([515eaab](https://github.com/petrholik/hsqldb-wal/commit/515eaab), `NumberToIntervalTest`)
- **Use the time zone of the session in SYS\_EXTRACT\_UTC.** SYS\_EXTRACT\_UTC of a
  TIMESTAMP or DATE without a time zone returned the same time, as if it were UTC,
  also when the time zone of the session was another one. It now returns the same time
  as for the value converted to TIMESTAMP WITH TIME ZONE.
  ([a04dc0d](https://github.com/petrholik/hsqldb-wal/commit/a04dc0d), `SysExtractUtcTest`)
- **Correct NULL, CLOB, parameters and length in CAST with a FORMAT.** CAST(x AS type
  FORMAT 'format') failed with 22007 or an internal error for NULL. A CLOB could not
  be converted, and a conversion to CLOB returned a value that could not be read.
  ([82369f4](https://github.com/petrholik/hsqldb-wal/commit/82369f4), `CastFormatTest`)
- **Format a TIME WITH TIME ZONE that is on another day in UTC.** TO\_CHAR(TIME
  '01:00:00+2:00', 'HH24:MI') and CAST with a FORMAT failed with 22007, as for all
  times of day that belong to the day before or after in UTC.
  ([abc4c4c](https://github.com/petrholik/hsqldb-wal/commit/abc4c4c), `TimeZoneFormatTest`)
- **Read formatted times without a zone in the time zone of the session.**
  TO\_TIMESTAMP\_TZ('2020-01-31 10:20', 'YYYY-MM-DD HH24:MI') and CAST to TIMESTAMP
  WITH TIME ZONE with a FORMAT returned the time in UTC. The same conversion without a
  format, and TO\_TIMESTAMP\_TZ of a TIMESTAMP, use the time zone of the session.
  ([8288e77](https://github.com/petrholik/hsqldb-wal/commit/8288e77), `TimeZoneFormatTest`)
- **Convert formatted strings to TIME.** CAST('10:20' AS TIME FORMAT 'HH24:MI') was
  accepted when it was compiled, but always failed with 22007 when it was executed.
  The same for TIME WITH TIME ZONE. The opposite conversion worked.
  ([b8f9126](https://github.com/petrholik/hsqldb-wal/commit/b8f9126), `CastFormatTest`)
- **Refuse incomplete elements in date formats and support TZH and TZM.** The first
  letters of an element were ignored when no element followed: TO\_CHAR(t, 'HH24:M')
  returned '10:' and TO\_CHAR(t, 'TZH:TZM') returned '+05:30:+05:30'. Such a format is
  refused now with 22007, like other unknown letters.
  ([5f4cc6b](https://github.com/petrholik/hsqldb-wal/commit/5f4cc6b), `DateFormatElementTest`)
- **Allow periods in CHECK, in MERGE and in the WHEN of a trigger.** A predicate such
  as PERIOD (a, b) CONTAINS x failed with an internal error in a CHECK constraint, in
  the ON condition of MERGE and in the WHEN clause of a trigger. SYSTEM\_TIME was
  refused after CONTAINS.
  ([b4a2822](https://github.com/petrholik/hsqldb-wal/commit/b4a2822), `ExplainPlanTest`, `PeriodPredicateTest`)
- **Let periods that begin at the same time overlap.** (DATE '2020-01-01', DATE
  '2020-01-01') OVERLAPS (DATE '2020-01-01', DATE '2020-01-10') was false, but true
  when the two periods were exchanged. A period without a length was not found when it
  was the first one.
  ([b5883b3](https://github.com/petrholik/hsqldb-wal/commit/b5883b3), `OverlapsPredicateTest`)
- **Return the current offset of the database time zone.** DATABASE\_TIMEZONE() and
  DBTIMEZONE returned the offset of the moment when the program was started, so they
  were wrong after the change to summer time and back.
  ([2bb1b5e](https://github.com/petrholik/hsqldb-wal/commit/2bb1b5e), `DatabaseTimeZoneTest`)
- **Declare a length for DAYNAME and MONTHNAME.** The text returned by DAYNAME,
  MONTHNAME and EXTRACT(DAY\_NAME ...) was declared with a length of 0. In a UNION,
  CASE or COALESCE with another text, and in CREATE TABLE ... AS, longer names were
  refused with "string data, right truncation".
  ([0cccc33](https://github.com/petrholik/hsqldb-wal/commit/0cccc33), `ExtractTypeTest`)
- **Compare a text with an interval by value in both orders.** The value on the left
  decided how a text was compared with an interval. With the text on the left the
  texts were compared, so '10' \> INTERVAL '9' HOUR was false although INTERVAL '9'
  HOUR \< '10' is true.
  ([c0534f0](https://github.com/petrholik/hsqldb-wal/commit/c0534f0), `IntervalTextComparisonTest`, `TextComparisonTest`)

### JSON

- **Escape the strings in the JSON functions correctly.** A string with a backslash
  and without a quote failed with an IndexOutOfBoundsException. Control characters
  were written as \000A instead of \u000A when they were after a quote, and without
  any escape in other strings, which is not valid JSON.
  ([c518cd0](https://github.com/petrholik/hsqldb-wal/commit/c518cd0), `JsonStringTest`)
- **Return valid JSON for the values of all types and for NULL.** JSON\_OBJECTAGG
  failed with a ClassCastException for all types but character strings and integers,
  and with a NullPointerException without rows. A NULL literal and values of CLOB
  columns failed too, and BLOB columns returned the id of the LOB.
  ([d274121](https://github.com/petrholik/hsqldb-wal/commit/d274121), `JsonValuesTest`)
- **Keep all the members of JSON\_OBJECT.** The names were compared before they were
  resolved, so that any two columns, and functions with columns, were taken as the
  same name. Of JSON\_OBJECT(a: 1, b: 2) only {"x":2} was left, and WITH UNIQUE KEYS
  always failed.
  ([f126257](https://github.com/petrholik/hsqldb-wal/commit/f126257), `JsonObjectKeysTest`)
- **Accept the documented syntax of the JSON functions.** FORMAT JSON was accepted
  only in JSON\_OBJECT, and RETURNING only after another optional clause. NULL could
  not be the first value of JSON\_ARRAY, nor the first name, as it was read as NULL ON
  NULL.
  ([4a02947](https://github.com/petrholik/hsqldb-wal/commit/4a02947), `JsonSyntaxTest`)
- **Store the arguments of JSON functions in definitions.** JSON\_ARRAY and
  JSON\_OBJECT in a generated column or a CHECK constraint were written to the .script
  file without their arguments, for example as JSON\_ARRAY(). After the database was
  opened again, the generated values were empty arrays and objects and the constraints
  accepted or refused other rows.
  ([1a3859e](https://github.com/petrholik/hsqldb-wal/commit/1a3859e), `StoredExpressionTest`)

### Arrays

- **Accept any index of an array element that is changed.** The index of the element
  in UPDATE t SET r\[...\] = x was NULL when it was a subquery, which was refused with
  "array element error", because the subquery was not executed. A column of a view in
  the index threw a NullPointerException.
  ([cfd02f7](https://github.com/petrholik/hsqldb-wal/commit/cfd02f7), `ArrayElementUpdateTest`)
- **Refuse array indexes that are too large or no numbers.** Only a part of the number
  was used: ARRAY\[1, 2, 3\]\[4294967297\] returned the first element, UPDATE t SET
  a\[4294967297\] = 5 changed it and TRIM\_ARRAY(a, 4294967297) removed one element.
  ([6199e18](https://github.com/petrholik/hsqldb-wal/commit/6199e18), `ArrayIndexTest`)
- **Use one type for all values of SEQUENCE\_ARRAY.** SEQUENCE\_ARRAY(1, 3, 0.5)
  returned only the first value, because the sums were cut to integers, and (1.5, 3,
  0.5) failed with a ClassCastException. An upper bound greater than the type of the
  first value gave an empty array, a sequence that ends with the greatest value of its
  type was refused, and the fractions of a second were lost.
  ([9663cd1](https://github.com/petrholik/hsqldb-wal/commit/9663cd1), `SequenceArrayTest`)
- **Convert the elements of ARRAY\[...\] to the common type.** The elements took over
  the type of the array before they were calculated. ARRAY\[i / 2, 2.5\] divided
  decimals, ARRAY\[CAST(d AS INT), 2.5\] ignored the cast, and a function, an
  aggregate or a subquery with another type than the array gave an array that could
  not be read.
  ([da34368](https://github.com/petrholik/hsqldb-wal/commit/da34368), `ArrayElementTypeTest`)
- **Accept an element of an array in brackets everywhere.** (r)\[1\] and (r || s)\[1\]
  were accepted only as a column of a select list. In conditions, in arithmetic and in
  CHECK constraints or generated columns the statement was refused with a syntax error
  or because the condition was not boolean, while the same with a subquery, (SELECT r
  FROM t)\[1\], was accepted.
  ([0d37680](https://github.com/petrholik/hsqldb-wal/commit/0d37680), `ArrayReferenceTest`, `SubqueryValueTest`)
- **Read an array with a null array as an element.** Array.getArray() failed with
  "incompatible data type in conversion" when an array of arrays had a null element.
  ([86a46a1](https://github.com/petrholik/hsqldb-wal/commit/86a46a1), `ArrayElementTypeTest`)
- **Convert the elements of concatenated arrays.** The type of a || b was that of the
  first array, and the elements of the second one were not converted. ARRAY\[1\] ||
  ARRAY\[2.5\] was an array of integers with a decimal element, the sum of its
  elements was 3, using an element could fail with an internal error, and ARRAY\[\] ||
  a returned an array of nulls.
  ([f6e8de1](https://github.com/petrholik/hsqldb-wal/commit/f6e8de1), `ArrayConcatenationTest`)
- **Compare arrays whose elements have different types.** ARRAY\[1\] = ARRAY\['1'\]
  and similar comparisons with =, \<\>, IN, ANY, CASE, NULLIF or a join failed with a
  ClassCastException. The elements are now converted or refused the same way as single
  values are.
  ([31c4489](https://github.com/petrholik/hsqldb-wal/commit/31c4489), `ArrayComparisonTest`)
- **Find the exact value with POSITION\_ARRAY.** POSITION\_ARRAY(2.5 IN ARRAY\[1, 2\])
  returned 2, because the elements were converted to the type of the value in the
  wrong direction. With an integer in an array of decimal numbers it failed with a
  ClassCastException.
  ([80eb077](https://github.com/petrholik/hsqldb-wal/commit/80eb077), `ArrayFunctionTest`)
- **Concatenate an element of an array of arrays.** a || n\[1\] was always read as (a
  || n)\[1\] and refused when n is an array of arrays such as a. The index now belongs
  to n in this case.
  ([98e9feb](https://github.com/petrholik/hsqldb-wal/commit/98e9feb), `ArrayConcatenationTest`)
- **Return a valid display size of large arrays.**
  ResultSetMetaData.getColumnDisplaySize() overflowed and returned a negative number
  for arrays of long texts.
  ([817d721](https://github.com/petrholik/hsqldb-wal/commit/817d721), `ArrayElementTypeTest`)
- **Use an element of a nested array in all expressions.** An element of an array of
  arrays such as a\[2\]\[1\] was accepted only on its own in a select list. In a
  condition, a calculation, a CHECK constraint, a generated column or a routine it was
  refused ("data type of expression is not boolean" or an unexpected token) unless
  written as (a\[2\])\[1\].
  ([11c0f84](https://github.com/petrholik/hsqldb-wal/commit/11c0f84), `NestedArrayElementTest`)
- **Send the element type of an array over the network.** A client got the type of the
  elements of an array without its length, precision and scale. The elements given for
  a parameter of the type DECIMAL ARRAY were rounded to integers, so 1.5 was stored as
  1.00, and the metadata of arrays were different from those of an embedded database.
  ([f1be998](https://github.com/petrholik/hsqldb-wal/commit/f1be998), `ArrayNetworkTypeTest`)
- **Convert the elements of an array like other parameters.** The elements of an array
  given with setArray, setObject or updateArray were converted by other rules than a
  parameter of the same type. A text for a DATE, TIME, TIMESTAMP, UUID or INTERVAL, a
  BOOLEAN for a number and any object for OTHER were refused, and an element that
  could not be converted ended with an internal exception instead of an SQLException.
  ([bcc5df5](https://github.com/petrholik/hsqldb-wal/commit/bcc5df5), `ArrayParameterTest`)
- **Keep the values of the elements given to createArrayOf.** Connection.createArrayOf
  used the default type of the name, which has no fraction: elements of DECIMAL and
  NUMERIC arrays were rounded to integers and TIME and TIMESTAMP values, also those
  WITH TIME ZONE, lost the fraction of a second without an error.
  ([726c08d](https://github.com/petrholik/hsqldb-wal/commit/726c08d), `CreateArrayTest`)

### CLOB and BLOB

- **Read the LOBs in LIKE and compare binary strings with an index.** LIKE of a BLOB
  failed with a NullPointerException, as its bytes are only available through the
  session, and a BLOB as the pattern with a ClassCastException. Each character of a
  CLOB was read with its own statement; the LOBs are now read in blocks.
  ([1971db7](https://github.com/petrholik/hsqldb-wal/commit/1971db7), `LikeTest`)
- **Correct the length of the CLOB returned by LOAD\_FILE.** The CLOB had as many
  characters as the file has bytes. The text of a file with characters of more than
  one byte was followed by characters with the code zero, and comparing such a CLOB
  failed because its blocks did not exist.
  ([fe2c204](https://github.com/petrholik/hsqldb-wal/commit/fe2c204), `LoadFileTest`)
- **Convert all characters of a CLOB in ASCIISTR.** ASCIISTR returned only the first
  character when its argument was a CLOB.
  ([7b85242](https://github.com/petrholik/hsqldb-wal/commit/7b85242), `AsciiStringTest`)
- **Convert values to and from CLOB and BLOB as VARCHAR and VARBINARY.** A number, a
  date or a boolean stored in a CLOB column or cast to a CLOB, and a CLOB cast to a
  BOOLEAN, failed with a ClassCastException. A text could be stored in a BLOB column
  but not cast to a BLOB.
  ([c07578b](https://github.com/petrholik/hsqldb-wal/commit/c07578b), `LobCastTest`)
- **Accept DEFAULT for a CLOB or BLOB column with a default value.** INSERT ... VALUES
  (DEFAULT), UPDATE ... SET c = DEFAULT and MERGE stored the text or the bytes of the
  default clause instead of a LOB and failed with a ClassCastException.
  ([f166cf2](https://github.com/petrholik/hsqldb-wal/commit/f166cf2), `LobDefaultTest`)
- **Create the LOB of a constant when the statement is executed.** CAST('a' AS CLOB)
  created the CLOB when the statement was compiled. A database with such a constant in
  a view, function or trigger could not be opened again, because no LOB can be created
  at that time.
  ([af84dab](https://github.com/petrholik/hsqldb-wal/commit/af84dab), `LobConstantTest`)
- **Pad the contents of a BLOB, not its id.** LPAD and RPAD of a BLOB returned the
  internal id of the BLOB with spaces. They now use its hexadecimal text, as for the
  other binary types.
  ([4832092](https://github.com/petrholik/hsqldb-wal/commit/4832092), `RepeatedStringTest`)
- **Do not store a row with a LOB that does not exist.** The Clob or Blob of a row
  that was deleted is removed by the next CHECKPOINT. An INSERT, UPDATE or MERGE with
  it, or with the same parameters of a prepared statement executed again after the row
  was deleted, reported success, but the value of the new row could never be read.
  ([ed3b1dc](https://github.com/petrholik/hsqldb-wal/commit/ed3b1dc), `MissingLobTest`)
- **Keep the network connection after an error in a LOB operation.** When an operation
  with a Clob or Blob failed in the server, for example position() of a value that had
  been deleted, the server closed the connection with its transaction and the program
  got 08006.
  ([d9cdd92](https://github.com/petrholik/hsqldb-wal/commit/d9cdd92), `LobNetworkErrorTest`)
- **Throw an SQLException when a CLOB or BLOB does not exist any more.** getString(),
  getBytes() and the getters of streams of a ResultSet, and getCharacterStream() of a
  CallableStatement, threw an internal exception that is not an SQLException when the
  value had been deleted.
  ([36a40a8](https://github.com/petrholik/hsqldb-wal/commit/36a40a8), `LobGetterTest`)
- **Send the characters of a CLOB in larger parts.** Only four characters were written
  to the network at a time, so reading a CLOB with a million characters from a server
  took many seconds, about two hundred times longer than now.
  ([b73174d](https://github.com/petrholik/hsqldb-wal/commit/b73174d), `DataOutputStreamCharsTest`)
- **Keep the CLOBs and BLOBs of session variables at a CHECKPOINT.** The value of a
  session variable of type CLOB or BLOB was deleted by the second CHECKPOINT after it
  was set, or by the first one after its row was deleted. The variable then failed
  with "lob is no longer valid" (0F502).
  ([9032155](https://github.com/petrholik/hsqldb-wal/commit/9032155), `LobVariableTest`)
- **Delete also the CLOBs and BLOBs that no row has ever used.** A CHECKPOINT looked
  for unused LOBs only after a row with a LOB was deleted or updated. The values in
  the conditions of queries and those of refused and rolled back rows stayed in the
  .lobs file until then, and the file grew.
  ([6e54855](https://github.com/petrholik/hsqldb-wal/commit/6e54855), `UnusedLobTest`)

### Collations

- **Compare strings with different collations in the same way in any order.** A
  comparison used the collation of the value on the left side. The sides are exchanged
  when a table is searched with an index and when tables are joined in another order,
  so the rows returned by a join, IN, MERGE or a subquery depended on the indexes and
  on the order of the tables.
  ([d971efc](https://github.com/petrholik/hsqldb-wal/commit/d971efc), `CollationComparisonTest`)
- **Compare all values with ALL when they have another collation.** a \> ALL (SELECT x
  FROM t) compared a only with the last value of the subquery in its own order, and a
  \< ALL with the first one. When a has another collation, a different value can be
  the largest or the smallest one, and the condition could be true although a \> x was
  false for some of the values.
  ([005cd93](https://github.com/petrholik/hsqldb-wal/commit/005cd93), `QuantifiedComparisonTest`)
- **Accept any name for a collation.** A name with a space that is not the name of a
  language collation was an internal error (NumberFormatException), also for a
  collation made with CREATE COLLATION: it could not be used at all.
  ([bd4f041](https://github.com/petrholik/hsqldb-wal/commit/bd4f041), `CollationOptionTest`)
- **Keep the collation of the elements of an array.** The COLLATE clause of an array
  column, and the ignored case of a VARCHAR\_IGNORECASE array, were not written to the
  script. After the database was opened again the elements were compared as SQL\_TEXT,
  so conditions found other rows than before and an index of the column had another
  order.
  ([8fc8653](https://github.com/petrholik/hsqldb-wal/commit/8fc8653), `ArrayCollationTest`)
- **Accept a collation for LONGVARCHAR and TEXT columns.** COLLATE and CHARACTER SET
  were refused after LONGVARCHAR and after the TEXT types of the other syntax modes,
  although the same type written as VARCHAR(16M) or CLOB accepts them.
  ([588f4c7](https://github.com/petrholik/hsqldb-wal/commit/588f4c7), `LongTextCollationTest`)
- **Use the COLLATE clause of an expression everywhere.** The COLLATE clause worked
  only in ORDER BY and GROUP BY. In all other places it was accepted and silently
  ignored: v COLLATE "English 0" = 'a' did not find 'A', and the same for IN, LIKE,
  BETWEEN, joins, DISTINCT, MAX, COUNT DISTINCT, UNION, LISTAGG ... ORDER BY, CHECK
  constraints, views and routines.
  ([fe6a83c](https://github.com/petrholik/hsqldb-wal/commit/fe6a83c), `ExplicitCollationTest`)
- **Use the collation of a type in casts and routines.** VARCHAR\_IGNORECASE was
  accepted as the type of a CAST and of parameters, variables and results of routines,
  but ignored the case only in table columns: CAST(v AS VARCHAR\_IGNORECASE(20)) = 'A'
  did not find 'a'.
  ([fc8a644](https://github.com/petrholik/hsqldb-wal/commit/fc8a644), `CollatedTypeTest`)

### JDBC

- **Read the updated values from a ResultSet.** After updateRow() of a ResultSet that
  did not have all the columns of the table in their order, the values of the row were
  the old ones or those of other columns. The table had the right values.
  ([1329ab2](https://github.com/petrholik/hsqldb-wal/commit/1329ab2), `ResultSetUpdatedRowTest`)
- **Update the columns of views in a ResultSet.** An updatable ResultSet of a view
  refused every updateXXX() with "attempt to assign to non-updatable column", although
  it was reported as updatable and the guide describes it so.
  ([c6974a6](https://github.com/petrholik/hsqldb-wal/commit/c6974a6), `ViewUpdatabilityTest`)
- **Return the first rows of a set operation for Statement.setMaxRows.** The parts of
  UNION ALL were limited before they were sorted, so that wrong rows were returned
  with ORDER BY and OFFSET, and up to twice as many without it. The result of the
  other set operations was not limited at all.
  ([97989c8](https://github.com/petrholik/hsqldb-wal/commit/97989c8), `MaxRowsTest`)
- **Report java.util.UUID as the class of a UUID column.** getObject() returns a
  java.util.UUID for a UUID column, but getColumnClassName() and
  getParameterClassName() said a byte array.
  ([d25908a](https://github.com/petrholik/hsqldb-wal/commit/d25908a), `ValueTypeTest`)
- **Never execute another prepared statement after a reset.** ALTER SESSION RESET ALL
  and the return of a connection to a pool removed the prepared statements of the
  session and started to number them from 1 again. A statement that had been prepared
  before then executed the text of a new one with the same number: over the network
  always, for example a DELETE instead of an INSERT, and in process after the next
  change of the schema.
  ([96e579a](https://github.com/petrholik/hsqldb-wal/commit/96e579a), `StatementAfterResetTest`)
- **Return false for a move of a ResultSet out of its rows.** ResultSet.absolute(0)
  moved before the first row and returned true, although there is no current row.
  relative() with a very large number moved before the first row instead of after the
  last one.
  ([3f05fa2](https://github.com/petrholik/hsqldb-wal/commit/3f05fa2), `ResultSetPositionTest`)
- **Return the generated keys together with a warning.** When a statement returned
  generated keys and also had a warning, for example because a value was cut by a
  CAST, getGeneratedKeys() was empty. The result with the keys was replaced by a new
  one with the update count only.
  ([c26954a](https://github.com/petrholik/hsqldb-wal/commit/c26954a), `GeneratedKeysWarningTest`)
- **Return a copy of the bytes of a row.** In an embedded database ResultSet.getBytes
  and getObject, the elements of Array.getArray and the arguments of a Java function
  gave the array of bytes of the row itself. A program that changed the array changed
  the row and the entries of the indexes without an UPDATE, or a constant of a
  prepared statement for the next executions.
  ([7898cf2](https://github.com/petrholik/hsqldb-wal/commit/7898cf2), `ReturnedBytesTest`)
- **Read an OUT parameter as the same Java objects as a column.**
  CallableStatement.getObject returned internal objects of HSQLDB for UUID, BIT
  VARYING and INTERVAL parameters and failed for BIT(n). getBytes was refused for a
  BLOB, getBlob for binary and getClob for character values. getNString, getNClob,
  getNCharacterStream and getObject with a map, a BitSet or an Array were not
  supported, and wasNull was wrong after an array. getArray of a ResultSet for a
  column that is not an array and getObject with UUID.class for a value that is not a
  UUID ended with internal exceptions instead of an SQLException.
  ([f0f784e](https://github.com/petrholik/hsqldb-wal/commit/f0f784e), `OutParameterTypeTest`)
- **Accept numbers in the range of BIGINT and INTEGER.** The smallest BIGINT was
  refused with 22003 when it came from a DOUBLE, although a DOUBLE can hold it
  exactly. A DECIMAL such as 2147483647.9 was refused for INTEGER, and its
  counterparts for BIGINT, although 127.9 is accepted for TINYINT, 32767.9 for
  SMALLINT and the same number as a DOUBLE for INTEGER: the fraction is removed when a
  number is converted.
  ([a4538e6](https://github.com/petrholik/hsqldb-wal/commit/a4538e6), `ArrayIndexTest`, `NumberLimitTest`, `SmallNumberParameterTest`)
- **Execute batches that return keys and change no row.** An INSERT ... SELECT without
  rows, or an INSERT IGNORE of existing rows, had no result for the returned columns.
  In a batch with these columns this ended the whole batch with a
  NullPointerException, or broke the connection to a server, although some of its
  statements had already been executed.
  ([59f777b](https://github.com/petrholik/hsqldb-wal/commit/59f777b), `GeneratedKeysBatchTest`)
- **Keep the connection after an unknown returned column.** When a column that a
  program asks to be returned from an INSERT, UPDATE, DELETE or MERGE does not exist,
  execute(sql, names) over the network broke the connection instead of returning the
  error 42501, and the open transaction was lost.
  ([db82e6d](https://github.com/petrholik/hsqldb-wal/commit/db82e6d), `StatementListErrorTest`)
- **Name the returned column that is not found.** The error for the columns to be
  returned by getGeneratedKeys() always named the first column of the list, also when
  this one exists and another does not. A null name gave a NullPointerException.
  ([0b25d71](https://github.com/petrholik/hsqldb-wal/commit/0b25d71), `GeneratedKeysColumnTest`)
- **Return the columns of the view that was changed.** The names and positions of the
  columns to be returned by getGeneratedKeys() were looked up in the table of an
  updatable view. A column with another name in the view could not be named, and when
  the view uses the name of one column of the table for another one, the value of the
  wrong column was returned.
  ([83a297f](https://github.com/petrholik/hsqldb-wal/commit/83a297f), `GeneratedKeysRightsTest`, `GeneratedKeysViewTest`)
- **Accept a parameter as the first argument of NULLIF.** NULLIF(?, x) was refused
  with "data type cast needed", although CASE ? WHEN x and COALESCE(?, x) were
  accepted. The parameter has the type of the second argument now.
  ([f2d26dc](https://github.com/petrholik/hsqldb-wal/commit/f2d26dc), `NullIfParameterTest`)
- **Allow a prepared statement to be executed after clearBatch().** After addBatch()
  and clearBatch(), executeUpdate(), executeQuery() and execute() of a prepared
  statement were refused with 07505 (statement is in batch mode) until an empty batch
  was executed.
  ([4a10930](https://github.com/petrholik/hsqldb-wal/commit/4a10930), `ClearBatchTest`)
- **Return an error when the next rows of a closed result are read.** With a fetch
  size, the rows of a result are read from the server in parts. When the result had
  been closed there, at the end of its transaction or by ALTER SESSION RESET, reading
  the next part closed the network connection, and the getter threw an exception that
  is not an SQLException.
  ([c513994](https://github.com/petrholik/hsqldb-wal/commit/c513994), `PartialResultTest`)

### Server, network, pools and XA

- **Keep the session when a statement is cancelled over the network.**
  Statement.cancel() of a connection to a Server is sent through a second connection.
  The server put the session of the first one into the handler of the second
  connection, and closed it when this connection ended.
  ([55b3ce4](https://github.com/petrholik/hsqldb-wal/commit/55b3ce4), `ServerCancelTest`)
- **Stop a server whose sessions wait for each other.** Server.stop(), shutdown() and
  signalCloseAllServerConnections() closed the connections one after the other.
  Closing a connection waits for the end of its statement. When this statement was
  waiting for a transaction of another connection of the server, or it was an endless
  loop, the server was never stopped and its state remained CLOSING.
  ([8931aa2](https://github.com/petrholik/hsqldb-wal/commit/8931aa2), `ServerStopTest`)
- **Close the sessions of HTTP clients when the server stops.** A session of a client
  that uses HTTP is not bound to a network connection. When a WebServer was stopped,
  or a Servlet was destroyed, the sessions stayed in the database for ever, with their
  open transactions and locks.
  ([9aeae90](https://github.com/petrholik/hsqldb-wal/commit/9aeae90), `ServerStopTest`, `WebServerStopTest`)
- **Return files without an extension from the web server.** A GET request for a file
  whose name has no extension ended with a NullPointerException on the server, and the
  client got no answer at all. Such a file is now returned with the default type.
  ([dddc5be](https://github.com/petrholik/hsqldb-wal/commit/dddc5be), `WebServerPageTest`)
- **Answer invalid HTTP requests with 400.** The web server answered a request with an
  unknown method, or an incomplete request, with "404 Not Found" instead of "400 Bad
  Request".
  ([f772b62](https://github.com/petrholik/hsqldb-wal/commit/f772b62), `WebServerPageTest`)
- **Let Connection.abort() end the running statement.** Connection.abort() is called
  by another thread to get rid of a connection that does not respond. It only called
  close(), which waits for the end of the running statement, so that it waited for
  ever together with the statement that was waiting for a lock, was in an endless
  loop, or was waiting for a server that could not be reached any more.
  ([05890b8](https://github.com/petrholik/hsqldb-wal/commit/05890b8), `ConnectionAbortTest`)
- **Let a pooled connection know that it uses the network.** The connections of
  JDBCPool, JDBCPooledDataSource and JDBCXADataSource did not know that they were
  connected to a server. Therefore isValid() returned true although the server had
  been stopped, and a ResultSet showed the old values after updateRow() and
  deleteRow().
  ([a7b2c11](https://github.com/petrholik/hsqldb-wal/commit/a7b2c11), `PooledNetworkConnectionTest`)
- **Report an invalid prepared statement in the same way over HTTP.** When a prepared
  statement could not be used any more, for example after DROP TABLE, a client that
  uses HTTP got an internal error (S1000, "unsupported internal operation") instead of
  07502.
  ([c779ef5](https://github.com/petrholik/hsqldb-wal/commit/c779ef5), `InvalidStatementTest`)
- **Send setAutoCommit() and setReadOnly() always to the server.** A network client
  remembered both modes and did not send a call that seemed to change nothing. The
  remembered mode was wrong after SET AUTOCOMMIT together with other statements, SET
  SESSION CHARACTERISTICS, ALTER SESSION RESET ALL, and when a pool gave the
  connection to another user.
  ([08516ea](https://github.com/petrholik/hsqldb-wal/commit/08516ea), `NetworkSettingsTest`)
- **Reset a pooled network connection without losing its session.** When a connection
  was returned to a pool, the network client replaced the ID of its session with 0.
  Later, Statement.cancel(), the time limit of the driver and Connection.abort() had
  no effect on the server.
  ([27332ac](https://github.com/petrholik/hsqldb-wal/commit/27332ac), `PooledSessionTest`, `WebServerStopTest`)
- **Give a pooled connection to the next user in the state of a new one.** When a
  connection was returned to a pool, or after ALTER SESSION RESET ALL, some of the
  changes of the previous user stayed: the read only mode, the default isolation
  level, the role, session variables with their values, the definitions of session
  tables, the last values of sequences, the number of changed rows, the sequence of
  RAND(seed) and the optimization setting.
  ([8a03208](https://github.com/petrholik/hsqldb-wal/commit/8a03208), `SessionResetTest`)
- **Return updated rows to the clients of the servlet.** The sessions of the clients
  of the servlet were not marked as network sessions. updateRow(), deleteRow() and
  insertRow() of an updatable ResultSet changed the row, but failed with a
  NullPointerException in the client, and the fetch size was ignored.
  ([c7f72c4](https://github.com/petrholik/hsqldb-wal/commit/c7f72c4), `ProtocolResultTest`)
- **Tell network clients each change of the time zone.** After SET TIME ZONE a network
  client converted timestamps with the new zone or with the old one, depending on
  whether it had already read a time. After ALTER SESSION RESET ALL and after the
  return of a connection to a pool it kept the changed zone while the session had its
  original one, so times were stored and read shifted.
  ([f0fee6f](https://github.com/petrholik/hsqldb-wal/commit/f0fee6f), `ProtocolResultTest`)
- **Replace the lost connections of a JDBCPool.** After a restart of the server or of
  the database, or after ALTER SESSION CLOSE, a JDBCPool gave out the closed
  connections again and again, until the program was restarted.
  ([5c3c9a2](https://github.com/petrholik/hsqldb-wal/commit/5c3c9a2), `PoolLostConnectionTest`)
- **Check the URL in all data sources.** JDBCPooledDataSource, JDBCXADataSource and
  JDBCPool threw a NullPointerException when the URL was missing or not one of
  HyperSQL, or when it was written without "jdbc:hsqldb:", which JDBCDataSource
  accepts.
  ([85a4670](https://github.com/petrholik/hsqldb-wal/commit/85a4670), `DataSourceUrlTest`)
- **Use all properties of a data source for each user.** getConnection(user, password)
  of JDBCDataSource and getPooledConnection(user, password) of JDBCPooledDataSource
  ignored the properties set with setProperties(). With ifexists=true they created a
  new empty database instead of an error.
  ([dc4dc53](https://github.com/petrholik/hsqldb-wal/commit/dc4dc53), `DataSourcePropertiesTest`)
- **Report the errors of a JDBCPool.** getConnection() of a JDBCPool hid all errors:
  after a wrong password, for a database that does not exist or a server that does not
  run, it tried again for 30 seconds and then threw "Invalid argument in JDBC call".
  ([3617a2c](https://github.com/petrholik/hsqldb-wal/commit/3617a2c), `PoolErrorTest`)
- **Close a JDBCPool without waiting for ever.** close() of a JDBCPool waited for ever
  when its connections waited for each other, and there was a deadlock when a user
  returned a connection at the same time. A thread waiting for a connection got a
  NullPointerException or went on waiting, and a connection made during the closing
  stayed open.
  ([64c4386](https://github.com/petrholik/hsqldb-wal/commit/64c4386), `PoolCloseTest`)
- **Report the state of a global transaction with error codes.** A transaction manager
  decides by the error code of an XAException if it has to call commit or rollback
  again, but the code was always 0. A transaction whose prepare failed was marked as
  prepared, one marked for rollback with TMFAIL could be committed, and forget()
  committed a prepared transaction.
  ([c2023a4](https://github.com/petrholik/hsqldb-wal/commit/c2023a4), `XAErrorTest`)

### Other

- **Do not depend on the language of the operating system.** Names were converted to
  upper or lower case with the rules of the default locale. On a Turkish system, where
  the upper case of i is not I, generated keys could not be requested by a column name
  such as "id", the database of a server could not be found when its name was given
  with a capital I, and createArrayOf refused "integer".
  ([a5fbb3a](https://github.com/petrholik/hsqldb-wal/commit/a5fbb3a), `SystemLanguageTest`)
- **Keep the key 0 of an ordered set or map when a key before it changes.** The
  position of the key 0 was not changed when a key before it was removed or inserted.
  An iterator then skipped it or failed, and the key was lost when the set or the map
  grew.
  ([701dc54](https://github.com/petrholik/hsqldb-wal/commit/701dc54), `OrderedZeroKeyTest`)
- **Read the right table in toArray() and addAll() of OrderedLongHashSet.** Both
  methods read the tables of another type of map and always failed with a
  NullPointerException.
  ([3143096](https://github.com/petrholik/hsqldb-wal/commit/3143096), `OrderedLongHashSetTest`)

### Changes to check in your SQL

Comparisons and conditions:

- `LIKE` on a `VARCHAR` no longer ignores trailing spaces when the pattern is a constant.
  `CHAR(n) LIKE 'abc'` still matches.
- `BINARY` and `VARBINARY` values are padded on both sides of a comparison, and exact
  numbers are compared with a `DOUBLE` as `DOUBLE` on both sides.
- A value `WITH TIME ZONE` compared with one without a zone uses the time zone of the
  session, in any order. A text compared with an interval is converted to an interval, and
  an invalid text is an error (22006) on both sides.
- A collation that is not the default one has precedence on any side of a comparison.
  `COLLATE` has an effect everywhere. Two different `COLLATE` clauses in one comparison
  (42562), and `COLLATE` after a value that is no string (2H000), are refused.
- Conditions must be boolean, also those of a `FILTER`.
- A subquery with several columns is refused where one value is expected.
- Untyped `NULL` is refused as the argument of `NOT`, aggregates, `UNNEST` and `ESCAPE`.
- An ungrouped column in a subquery of `HAVING`, and an ambiguous column of a join in
  parentheses with `SET DATABASE SQL REFERENCES TRUE`, are refused.

Numbers, strings and dates:

- `INTEGER / DECIMAL` returns a `DECIMAL`. A difference or a quotient out of the range of
  its type is an error (22003) instead of a wrong number, and `SMALLINT - SMALLINT` is an
  `INTEGER`.
- A parameter out of the range of a `TINYINT` or `SMALLINT` column is an error (22003).
- `ROUND`, `TRUNC` and `POWER` use the fraction of a parameter, and `MOD` that of its
  arguments in the Oracle mode.
- `CAST(? AS type)` cuts, pads and checks a parameter as it does with a constant.
- The bytes given for a `BIT VARYING(n)` value count 8 bits each. More than `n` bits
  (22001), and bytes with a wrong length for a `UUID` (22001), are refused.
- `LEFT`, `RIGHT`, `TRANSLATE`, `UNISTR` and `SUBSTRING` return the varying type. `HEX` of a
  `BIT` string returns hexadecimal digits. `USING OCTETS` counts octets.
- Each part of a `UNION`, `EXCEPT` or `INTERSECT` and each element of `ARRAY[...]` is
  calculated with its own type and converted then.
- `REGEXP_REPLACE` keeps the text before its start position.
- Columns of the type `UUID` report `java.util.UUID` as their class.
- Incomplete elements of date formats are refused, and `TZH` prints the hours only.

Changes of data:

- A foreign key without an action is checked after all changes of the statement, and its
  error is 23504 also in an `UPDATE`.
- An error in a loop of a routine ends the routine. One handler is executed for one error.
  `UNDO` undoes the whole block. Handlers for `SQLEXCEPTION` do not catch transaction
  conflicts.
- A value returned by a function that does not fit its declared type is an error.
- An `OUT` parameter that the procedure does not set is `NULL`.
- `LIMIT` after a subquery in brackets in `SET` belongs to the `UPDATE`. `OFFSET` in `DELETE`
  and `UPDATE`, and columns of the query in its own `LIMIT`, are refused.
- Statements after DDL or `SET` in the same string use the new schema, role and time zone.

Sequences:

- Each statement in a routine and each call of a function takes its own value of a
  sequence.
- Explicit values of an identity column outside of its limits do not move the sequence.
- `DROP SEQUENCE ... CASCADE` keeps the tables, `DROP TYPE ... CASCADE` keeps the views.
- `INCREMENT BY 0`, a sequence on a column that is no number, and a second identity column
  are refused.

Schema:

- An `ALTER` that would make a view, routine, trigger, generated column or `CHECK`
  constraint invalid is refused (42502) with the name of the object. So is a `SET DATABASE
  SQL ...` that the stored definitions are not valid with, and `DROP` of a collation,
  character set or schema that something else uses.
- Foreign keys between columns that are compared in different ways are refused (42562):
  another collation, `BINARY` and `VARBINARY`, `BIGINT` and `DOUBLE`.
- `SET NOT NULL` is refused for a column with `ON DELETE SET NULL` or `ON UPDATE SET NULL`,
  and `ADD COLUMN` with a foreign key checks the existing rows.
- Parameters in the definition of a view, routine or constraint are refused (42575).
- `VIEW_DEFINITION` and `ROUTINE_DEFINITION` can show a statement in another form, for
  example `NATURAL JOIN` as `USING`, and lengths with their letter, `CLOB(1K)`.

Rights:

- Changes through a `ResultSet` need the same rights as the statements. The columns returned
  by `getGeneratedKeys()` for existing rows need the right to `SELECT`.
- `SELECT COUNT(*)` needs the right to at least one column.
- `TRUNCATE` needs the right to delete all rows, without a `FILTER`.
- `GRANT` and `REVOKE ... ON SPECIFIC` change the right to that routine only, and the owner's
  `REVOKE` also removes the grants made by other users.

Sessions and closing:

- `commit()` and `setAutoCommit(true)` fail with 08503 when the session was closed and its
  changes were lost.
- `SHUTDOWN` waits for the running statements, `SHUTDOWN IMMEDIATELY` ends them.
- With `shutdown=true`, a new connection waits until the automatic close is finished.
- A cancel ends the whole request and does nothing when no statement is executed.
- Prepared statements that use a session table are compiled again, or refused (07502),
  after the table was changed or the session was reset.
- `ALTER SESSION RESET ALL` rolls back an open transaction.
- A lost answer of an HTTP server is the error 08006, the statement is not repeated.
- `setAutoCommit()` and `setReadOnly()` of a network connection always make a request.
- The driver converts dates and times with the time zone of the session also over the
  network.
- `JDBCPool` replaces lost connections, reports its errors with their codes, and `close()`
  does not wait for ever.

`CLOB` and `BLOB`:

- A `Blob`, `Clob` or stream whose contents cannot be read is an error (S1000), and nothing
  is stored. Contents shorter than the declared length are stored with their real length.
- A row with a LOB that does not exist any more cannot be stored, and reading such a LOB is
  an `SQLException` (0F502).
- A stream given as a parameter over the network must be set again for the next execution.
- The LOBs of a batch that is never executed, cleared or closed stay until the connection
  is closed.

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
