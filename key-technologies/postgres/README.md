# PostgreSQL: how a relational database really behaves

PostgreSQL is the default home for an application's data. Its tables, constraints and transactions keep
that data correct, and its indexes (B-tree, GIN, GiST) make the same server a search engine, a document
store and a geo index. Each of those strengths has a natural misuse that still returns the right answer,
just at the wrong cost or in the wrong order. This module shows each one going wrong and then being fixed.

Each episode takes one property of Postgres. It shows the natural way to get it wrong (❌, a test tagged
`known-broken`) and then the way to get it right. The proof is always what Postgres itself reports:
- `EXPLAIN (ANALYZE, BUFFERS)` plan nodes, buffers and heap fetches;
- `pg_relation_size` and `pg_total_relation_size`;
- WAL positions (`pg_current_wal_insert_lsn`, `pg_last_wal_replay_lsn`);
- `pg_stat_activity`, `pg_locks` and `pg_stat_replication`;
- the SQLSTATE of every error it raises.

## The data model

One small social network, built up episode by episode (`src/main/resources/db/migration`).

| Table | What it holds | Episode |
|---|---|---|
| `users`, `dm_threads`, `dm_participants`, `dm_messages` | Direct-message threads. Foreign keys throughout; a message's sender must be one of the thread's participants (composite FK) | 1 |
| `profile_posts_no_index` / `_composite` / `_covering` | The same 200,000 posts three times; only the indexes differ | 2 |
| `members` | 100,000 members, 20% active; an email may be reused once its member is deleted, so uniqueness is a **partial** unique index | 2b |
| `posts` | 100,000 posts with a stored `tsvector` (GIN), a `jsonb` metadata column (GIN), and `lat`/`lon` plus a PostGIS `geography` point (GiST) | 3-5 |
| `auctions`, `bids` | One auction; each accepted bid records the maximum it beat (`outbid`) | 6 |
| `accounts`, `on_call` | Two rows each, for the isolation-level scripts | 6b |
| `events_single`, `events_partitioned` | Six months of events (20,000 a month), in one table and in one partition per month | 8 |
| `profiles`, `payments` | A bio the user edits and reads back; payments that must survive a failover | 9, 9b |

Seed data (`ProfileData`, `PostsData`, `EventsData`) is generated from row numbers. That way a contract
can compute what a query must return, and `VACUUM ANALYZE` runs after seeding so plans are stable.

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Data model and atomic writes | `autocommit` ❌, `transaction` | Starting a DM is three kinds of row. A recipient who isn't a user is refused (SQLSTATE `23503`). Without a transaction, **1 thread and 2 participant rows** stay behind with no message. Inside one, nothing does. | ✅ |
| 2 | B-tree indexes, read through EXPLAIN | `no-index` ❌, `composite`, `covering` | A user's 20 newest posts. `no-index`: Seq Scan + Sort, **1,907 buffers**. `(user_id, created_at DESC)`: Index Scan, no Sort, 23 buffers (20 of them heap pages). `INCLUDE (id, title)`: Index Only Scan, **0 heap fetches, 4 buffers**, but the index is 16 MB against 7.9 MB. | ✅ |
| 2b | Partial index | `partial-predicate-missing` ❌, `partial` | A unique index on active members only. The query says `status <> 'deleted'`, which the CHECK constraint makes equivalent to `status = 'active'`, but the planner doesn't reason from constraints: Seq Scan, **834 buffers**. Repeating the predicate gives an Index Scan, 3 buffers. Built fresh, the partial index is 808 kB against 3.5 MB for a full one. | ✅ |
| 3 | Full-text search | `ilike` ❌, `tsvector-gin` | `ILIKE '%running%'` misses "runs" and "run", while `'%run%'` finds "brunch", "prune" and "runway". It is a Seq Scan (3,803 buffers) with no ranking. A stored `tsvector` + GIN index: stemmed matches ranked by `ts_rank`, 3 buffers. | ✅ |
| 4 | JSONB | `jsonb-arrow` ❌, `jsonb-containment` | Videos tagged #coding: 1,428 rows either way. `metadata ->> 'type'` cannot use the GIN index on `metadata`: Seq Scan, 3,809 buffers. `metadata @> '{...}'` is a Bitmap Index Scan, 1,496 buffers. | ✅ |
| 5 | Geospatial (PostGIS) | `haversine` ❌, `postgis-gist` | Posts within 5 km of San Francisco: the same 10 ids either way. The haversine formula in WHERE is computed for every row: Seq Scan, 3,803 buffers. `ST_DWithin` on a `geography` column with a GiST index: Index Scan, **7 buffers**. | ✅ |
| 6 | The auction race | `read-check-write` ❌, `for-update`, `serializable-retry`, `occ-version` | 100 bids of $1..$100 at once. In a transaction at Read Committed, the race decides the counts: four runs (2026-12-15, Apple M1 Pro) accepted **7–21 bids**, **2–10 of them recorded as beating $0**, and others beat a maximum another accepted bid had already beaten (both read the old maximum, as the lesson describes). Each correct strategy produces one chain, $0 → … → $100. `pg_locks` shows the second `FOR UPDATE` waiting on the first. | ✅ |
| 6b | What each isolation level allows | `read-committed` ❌, `repeatable-read` ❌, `serializable` | Three scripted two-session runs. Read Committed: a re-read balance changes (100 → 200), a re-count changes (2 → 3), and write skew leaves **0 doctors on call**. Repeatable Read stops the first two, including the phantom, which the SQL standard allows at this level and Postgres does not. It still allows write skew. Serializable aborts the second session with `40001`. | ✅ |
| 7 | Each connection is a process | `connection-per-request` ❌, `pooled` | 150 requests at once, each with a 200 ms query, against `max_connections = 30`. One connection per request: **128 and 131 refused** with `53300` in two runs (2026-12-15, Apple M1 Pro; the count depends on timing), and the peak was 29 client processes. A 10-connection Hikari pool: none refused, and at most 10 processes. | ✅ |
| 7b | Many app instances: PgBouncer | `direct` ❌, `pgbouncer` | Four instances, each with episode 7's pool of 10, log in as the non-superuser `app`. Connecting directly, the pools hold **16 of 40** connections (Postgres refuses the rest with `53300`; 3 slots are kept for superusers), and Postgres runs 16 processes for them. Through PgBouncer in transaction mode the pools hold all 40, and Postgres serves them with at most 10. | ✅ |
| 8 | Partitioning and retention | `delete-retention` ❌, `partition-drop` | Removing January (20,000 rows): `DELETE` writes **1.12 MB of WAL** and the table stays at 16.7 MB. `DROP TABLE events_2026_01` writes **4.2 kB** and frees 2.8 MB. A June query reads only `events_2026_06` (pruning). A query without the partition key reads all six partitions. | ✅ |
| 9 | Read replica: read your own writes | `replica-reads` ❌, `lsn-check` | A primary and a streaming hot standby. Replay is paused with `pg_wal_replay_pause()`. The standby has replayed up to `0/52181C8` and the write is at `0/5218278`, so the replica read returns the **old bio**. `lsn-check` compares the standby's `pg_last_wal_replay_lsn()` with the write's LSN. It reads that one request from the primary, and uses the standby again once it has caught up. | ✅ |
| 9b | **Capstone:** async vs sync replication at failover | `async` ❌, `sync` | 3 payments replicate. The standby is cut off, 5 more are sent, the primary is SIGKILLed, and the standby is promoted. With `synchronous_commit = local`, all 5 were acknowledged, and **all 5 are gone**. With `on` (and `synchronous_standby_names = 'replica1'`), the 5 commits wait (`wait_event = SyncRep`) and are never acknowledged; every acknowledged payment survives. | ✅ |

## Contracts

| Contract | Rules (asserted on what Postgres reports) | Strategies |
|---|---|---|
| `DmThreadsContractTest` | A thread has its participants and its message. A refused participant gives SQLSTATE `23503` and leaves 0 rows in all three tables. | autocommit ❌, transaction |
| `LatestPostsContractTest` | The 20 newest posts, in order. The plan has no Seq Scan or Sort node and touches ≤ 30 buffers. | no-index ❌, composite, covering |
| `IndexOnlyScanTest` | Composite: Index Scan, ≥ 20 buffers. Covering: Index Only Scan, 0 heap fetches, < 20 buffers, and a bigger index. | — |
| `ActiveMemberContractTest` | Finds exactly the one active member; the plan reads `members_active_email` and no Seq Scan. | partial-predicate-missing ❌, partial |
| `PartialIndexSizeTest` | Both built fresh in a rolled-back transaction (DDL is transactional): the partial index is < ⅓ of a full one. | — |
| `PostSearchContractTest` | "running" and "run" find exactly the 4 posts about running and none of the 3 that only spell alike. The post with the most occurrences ranks first. The plan reads `posts_search_idx` and no Seq Scan. | ilike ❌, tsvector-gin |
| `TaggedVideosContractTest` | Exactly the posts with `n % 70 == 0`; the plan reads `posts_metadata_idx` and no Seq Scan. | jsonb-arrow ❌, jsonb-containment |
| `NearbyPostsContractTest` | Exactly the 10 planted posts within 5 km (the next are 7.8 km away); the plan reads `posts_location_idx` and no Seq Scan. | haversine ❌, postgis-gist |
| `BiddingContractTest` | After 100 concurrent bids, the accepted bids form one chain (each beat the previous one), and `max_bid` = 100. The message reports the retries. | read-check-write ❌, for-update, serializable-retry, occ-version |
| `RowLockWaitTest` | While A holds `FOR UPDATE`, B's backend shows up in `pg_locks` as not granted (`wait_event_type = Lock`). Once released, B sees A's $100 and is refused. | — |
| `IsolationContractTest` | Re-reading a row gives the same value, re-counting gives the same count, and at least one doctor stays on call. | read-committed ❌, repeatable-read ❌, serializable |
| `ConnectionsContractTest` | 150 concurrent requests: none refused (no SQLSTATE), and the peak client processes in `pg_stat_activity` is between 1 and 10. | connection-per-request ❌, pooled |
| `InstancesContractTest` | Four pools of 10 (role `app`) and a burst of 40 queries of 200 ms each: none refused, the pools hold all 40 connections, and the peak Postgres processes for role `app` is between 1 and 10 | direct ❌, pgbouncer |
| `RetentionContractTest` | January gone and 100,000 rows left. Under 64 kB of WAL (from the `pg_current_wal_insert_lsn` delta). Disk size (table + index, all partitions) drops by at least ⅙. | delete-retention ❌, partition-drop |
| `PartitionPruningTest` | A June query's plan reads only `events_2026_06`; a query without the key reads all 6. | — |
| `ProfileReadsContractTest` | With replay paused (and the standby provably behind the write's LSN), a user reads back the bio they just saved. Once caught up, reads come from the standby (`pg_is_in_recovery()`). | replica-reads ❌, lsn-check |
| `LedgerContractTest` | After cut-off, SIGKILL and promotion, the promoted standby holds every acknowledged payment. The message shows how many commits were waiting on `SyncRep`. | async ❌, sync |

`./gradlew :key-technologies:postgres:knownBroken` fails in exactly these 14 classes:
`AutocommitTest`, `NoIndexTest`, `PartialPredicateMissingTest`, `IlikeTest`, `JsonbArrowTest`, `HaversineTest`,
`ReadCheckWriteTest`, `ReadCommittedTest`, `RepeatableReadTest`, `ConnectionPerRequestTest`, `DirectInstancesTest`,
`DeleteRetentionTest`, `ReplicaReadsTest` and `AsyncReplicationTest`.

Several of their tests pass on purpose. The index misuses return the right rows, because their bug is the cost. `RepeatableReadTest` fails only on write skew.

## Local image fidelity

The image is real PostgreSQL, not an emulator. It is built from [docker/Dockerfile](docker/Dockerfile): the Docker
Official Image `postgres:18.7-trixie`, plus PostGIS (3.7.0 when last built) and PgBouncer 1.26.1, both installed
from the PostgreSQL project's own signed apt repository (apt.postgresql.org), which that image already trusts.
The same image runs the primary, the replica and PgBouncer, and compose and Testcontainers build it from the same
file. It builds natively on arm64 and amd64, with the same package versions on both.

Why build it, rather than pull a ready-made image:
- The PostGIS project's own `postgis/postgis` image is amd64-only, so it would run emulated on an arm64 Mac.
- Multi-arch PostGIS images from individuals can drift apart per architecture. One such tag ran PostgreSQL 18.7
  on arm64 but 18.1 on amd64, so CI and a Mac tested different servers.
- No official or verified PgBouncer image exists.

The cost: the PostGIS and PgBouncer packages are whatever apt.postgresql.org serves on the day of the build (the
repository keeps only recent versions). `PostgresApplicationTests` pins PostgreSQL 18.7 and PostGIS major 3.

What differs is the setup around it, and what managed services change.

| Feature | Locally | Managed services | How the episode stays honest |
|---|---|---|---|
| Planner, indexes, FTS, JSONB, isolation, locks | Same engine and defaults as anywhere ([PG 18 docs](https://www.postgresql.org/docs/18/)) | Same engine (RDS, Cloud SQL, Aurora's query layer) | Contracts assert plan shape, buffers and SQLSTATEs, never timings |
| PostGIS | 3.x from apt.postgresql.org at build time (3.7.0 when last built) | An extension you enable; versions vary by provider | `V1__postgis.sql` runs `CREATE EXTENSION`; the version is checked by `PostgresApplicationTests` |
| Streaming replication | WAL streamed to a hot standby built with `pg_basebackup` ([high availability](https://www.postgresql.org/docs/18/high-availability.html)) | RDS read replicas stream WAL too. Aurora replicas share the primary's storage and don't replay a WAL stream of their own ([Aurora replication](https://docs.aws.amazon.com/AmazonRDS/latest/AuroraUserGuide/Aurora.Replication.html)) | Episode 9's lag mechanics (replay LSN) are vanilla Postgres's. Aurora lags differently. |
| Failover | Manual: `pg_promote()` in the test | RDS Multi-AZ detects failure and fails over by itself ([Multi-AZ](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZSingleStandby.html)) | Episode 9b shows the durability rule (what was acknowledged), not failover timing |
| Cutting the standby off | The standby's `primary_conninfo` is cleared and reloaded, which stops its WAL receiver. Like a partition, the primary sees no standby. | A real network partition | `docker pause` would not do: the paused standby's kernel still buffers the stream and applies it on resume (the Redis module hit the same) |
| WAL flush cost | Docker Desktop on macOS fsyncs through a VM | NVMe or network storage | Contracts count WAL bytes, never commits per second. The lesson's throughput figures are not repeated here as findings. |
| Connection pooling | HikariCP in the app (7); PgBouncer 1.26.1 in transaction mode (7b), from the module's own image ([docker/pgbouncer.ini](docker/pgbouncer.ini)) | RDS Proxy, or PgBouncer run by the provider or yourself ([PgBouncer features](https://www.pgbouncer.org/features.html)) | Episode 7b's instances are four Hikari pools in one test JVM. Postgres can't tell them apart from four machines: it counts connections. |
| `max_connections` | 30 (compose and tests), so one connection per request runs out | Usually hundreds, sized from instance memory | The limit is a demo knob. The refusal (`53300`) is the same at any limit. |
| Generated columns | Postgres 18 makes them **virtual** by default ([generated columns](https://www.postgresql.org/docs/18/ddl-generated-columns.html)) | Same on 18 | `posts.search` and `posts.location` say `STORED` so they can be indexed |

## Things worth knowing that the episodes turned up

- **Key columns vs payload.** An index whose sort column is only `INCLUDE`d can't spare the Sort: payload columns
  are stored, not ordered. Put the `ORDER BY` column in the key, after the equality columns.
- **Index Only Scan needs the visibility map.** Heap fetches are 0 only on pages VACUUM has marked all-visible.
  On a table that is written all the time, an "index only" scan still visits the table.
- **The planner proves things from the WHERE clause alone.** It won't use a CHECK constraint to show a query
  matches a partial index, so repeat the index's predicate word for word.
- **B-tree deduplication.** Since PG 13 a B-tree stores a repeated key once, with a list of row pointers. An
  index on a column that repeats a lot is smaller than you would guess. Compare index sizes built the same way.
- **Read Committed re-checks UPDATE's WHERE.** After waiting for a row lock, Postgres re-evaluates the WHERE
  against the newest row version (EvalPlanQual). That is why `UPDATE ... AND max_bid < ?` never lowers the
  maximum, even in the broken strategy. The bid row is the part that goes wrong.
- **Transaction pooling has rules.** A server connection is lent for one transaction, so session state doesn't
  follow the client: plain `SET`, session advisory locks, `LISTEN`, temporary tables. `SET LOCAL` (episode 9b) is
  fine. pgjdbc prepares statements on the server after a few executions; PgBouncer 1.21+ tracks them per server
  connection when `max_prepared_statements` > 0, which `docker/pgbouncer.ini` sets to 200.
- **`synchronous_commit` is per transaction.** `synchronous_standby_names` names the standbys, and each
  transaction chooses whether to wait for them. A ledger can wait while a page-view counter doesn't, on the
  same server.
- **`pg_partition_tree()` returns nothing for a table that isn't partitioned.** Summing sizes over it reported
  0 bytes for `events_single`, and an early version of the retention contract passed on that 0. Each size
  contract now also checks the size it measured is real.

## Known limits

- Episode 9's `lsn-check` reads from the primary while the standby is behind; it doesn't wait for the standby.
- The token is the primary's WAL position after the write (`pg_current_wal_lsn()`), an upper bound for this
  client's commit, so a busy primary can send a few reads to itself that the standby could have served.
- Episode 7b's instances are pools inside one test JVM. The `pgbouncer` strategy lets one running app go
  through PgBouncer too (`/connections/slow-query?strategy=pgbouncer`), but one instance can't show the problem.
- Sharding is not covered here; `scaling-writes` episodes 6-7 build it (shard key choice, live resharding).
- In the k6 run, `pooled` can serve at most pool size ÷ query time requests a second (10 ÷ 0.1 s = 100/s).
  Above that, requests queue in the app instead of failing. That is the trade-off; it is not a bug.
- Run one strategy per auction. `occ-version` checks only its version column, which the other strategies don't
  bump, so mixing strategies on one auction can lower its maximum. Reopening an auction (`PUT /auctions/{id}`)
  while a bid is in flight can leave that bid behind.
- The `/isolation/*` scripts expect to run one at a time. Two at once can block each other, because each one's
  TRUNCATE waits for the other's open transaction.
- Seeding runs once at startup and isn't crash-safe. If the app dies mid-seed, the next start sees some rows
  and skips the rest. Reseed with `docker compose -f key-technologies/postgres/compose.yaml down -v`.
- The auction contract relies on the race happening (100 bids released at once). It forked on every run so far,
  and CI's known-broken check would flag the day it didn't.

## Run it

```bash
./gradlew :key-technologies:postgres:test          # every passing contract (Testcontainers)
./gradlew :key-technologies:postgres:knownBroken   # watch the fourteen misuses fail
./gradlew :key-technologies:postgres:bootRun       # starts this module's compose project, then the app on :8080
```

Infrastructure is this module's own compose project, `ewsb-postgres`:

```bash
docker compose -f key-technologies/postgres/compose.yaml up -d
docker compose -f key-technologies/postgres/compose.yaml down -v
```

| Service | Image | Host port |
|---|---|---|
| `primary` | `ewsb-postgres:18.7-postgis`, built from [docker/Dockerfile](docker/Dockerfile); `max_connections=30`; [replication/primary-init.sh](replication/primary-init.sh) adds a `replicator` role and `synchronous_standby_names = 'replica1'` | 5446 (5432 is the root compose's, 5442 elasticsearch's, 5443 kafka's, 5444 flink's) |
| `replica` | same image, [replication/replica-start.sh](replication/replica-start.sh): `pg_basebackup -R`, then a hot standby named `replica1` | 5447 |
| `pgbouncer` | the same image, running `pgbouncer` with [docker/pgbouncer.ini](docker/pgbouncer.ini): transaction mode, `default_pool_size` 10, `max_client_conn` 1000, as role `app` | 6432 |

Tests use Testcontainers with the same images. A shared Postgres (`max_connections=30`, no standby) and a
PgBouncer in front of it (on a Docker network) serve episodes 1-8. Episodes 9 and 9b build their own primary + standby on a Docker network
(`ReplicatedPostgres`), using the same two scripts.

Because the compose primary waits for `replica1` by default, stopping the replica makes ordinary commits wait
too. That is episode 9b, live; start it again to release them:

```bash
docker compose -f key-technologies/postgres/compose.yaml stop replica
docker compose -f key-technologies/postgres/compose.yaml start replica
```

A few requests (`?strategy=` picks the bean; every read has a `/plan` twin that returns EXPLAIN ANALYZE):

```bash
curl -XPOST 'localhost:8080/dms?strategy=autocommit' -H 'content-type: application/json' \
     -d '{"senderId":1,"recipientIds":[2,999999],"message":"hi"}'      # 409, sqlState 23503
curl 'localhost:8080/dms/counts'                                        # what stayed behind
curl 'localhost:8080/profiles/42/posts/plan?strategy=no-index'          # Seq Scan, 1,907 buffers
curl 'localhost:8080/members/plan?email=member7@example.com&strategy=partial'
curl 'localhost:8080/posts/search?q=running&strategy=tsvector-gin'
curl 'localhost:8080/posts/videos/plan?hashtag=coding&strategy=jsonb-arrow'
curl 'localhost:8080/posts/nearby?lat=37.7749&lon=-122.4194&meters=5000&strategy=postgis-gist'
curl -XPUT 'localhost:8080/auctions/1?price=90'
curl -XPOST 'localhost:8080/auctions/1/bids?userId=7&amount=100&strategy=for-update'
curl 'localhost:8080/isolation/write-skew?strategy=serializable'        # sessionBError 40001
curl 'localhost:8080/connections/slow-query?ms=200&strategy=pooled'
curl -XPOST 'localhost:8080/events/retention?keepFrom=2026-02&strategy=partition-drop'
curl -XPOST 'localhost:8080/replication/replay/pause'
curl -XPUT 'localhost:8080/profiles/1/bio?strategy=lsn-check' -H 'content-type: text/plain' -d 'hello'
curl 'localhost:8080/profiles/1/bio?strategy=replica-reads&token=<token>'
curl 'localhost:8080/replication'                                       # pg_stat_replication
curl -XPOST 'localhost:8080/payments?amountCents=1000&strategy=sync'
```

| Endpoint | Episode |
|---|---|
| `POST /dms?strategy=`, `GET /dms/counts` | 1 |
| `GET /profiles/{userId}/posts[/plan]?strategy=`, `GET /members[/plan]?email=&strategy=` | 2, 2b |
| `GET /posts/search[/plan]?q=&strategy=`, `GET /posts/videos[/plan]?hashtag=&strategy=`, `GET /posts/nearby[/plan]?lat=&lon=&meters=&strategy=` | 3, 4, 5 |
| `PUT /auctions/{id}?price=`, `POST /auctions/{id}/bids?userId=&amount=&strategy=`, `GET /auctions/{id}/bids` | 6 |
| `GET /isolation/{non-repeatable-read,phantom-read,write-skew}?strategy=` | 6b |
| `GET /connections/slow-query?ms=&strategy=` (`connection-per-request`, `pooled`, `pgbouncer`) | 7, 7b |
| `PUT /events/reset`, `POST /events/retention?keepFrom=&strategy=`, `GET /events/june/plan?strategy=` | 8 |
| `PUT`/`GET /profiles/{userId}/bio?strategy=[&token=]`, `POST /replication/replay/{pause,resume}`, `GET /replication` | 9 |
| `POST /payments?amountCents=&strategy=` | 9b |

## Results

The k6 scripts are in [`load-tests/postgres`](../../load-tests/postgres):
- `reads.js`, with `READ=latest|member|search|videos|nearby`, for episodes 2-5;
- `bids.js` for episode 6; its teardown counts forked bids;
- `connections.js` for episode 7; it counts refused requests.

`measure.sh` runs each strategy and prints throughput, p50/p99 and failures.

Measured 2026-12-09 with `measure.sh` (30 s per strategy) against `bootRun` and the compose project, on an
Apple M1 Pro (10 cores, 32 GB), macOS 26.5.2, Docker Desktop with 10 CPUs and 12.7 GB, JDK 25.0.1, k6 2.4.0.
App, Postgres, PgBouncer and k6 share the one machine. Postgres was 18.7 with PostGIS 3.6.1 (a
prebuilt image the module has since replaced with its own build of 18.7, which carries PostGIS 3.7.0). PgBouncer was 1.26.1. Each strategy ran once, so p99 gaps of a few tens of
milliseconds are within noise. Read runs vary their input on every request (user, email, word, hashtag, point).

| Run | Load | req/s | p50 ms | p99 ms | What it shows |
|---|---|---|---|---|---|
| latest `no-index` ❌ | 200 reads/s, random user | 199.9 | 9.5 | 99.9 | every read is a parallel Seq Scan + Sort of 200,000 rows |
| latest `composite` | same | 200.0 | 2.8 | 13.1 | 3.4× faster at the median |
| latest `covering` | same | 200.0 | 2.9 | 38.2 | no faster than composite here: the 20 heap pages are already cached, so skipping them saves little time |
| member `partial-predicate-missing` ❌ | 200 reads/s, random email | 200.0 | 5.7 | 13.4 | Seq Scan of 100,000 members |
| member `partial` | same | 200.0 | 2.6 | 11.5 | the partial unique index |
| search `ilike` ❌ | 200 searches/s, 8 words | 199.6 | **1.6** | **89.6** | see below: fast for common words, a full scan for rare ones, and wrong results either way |
| search `tsvector-gin` | same | 199.9 | 8.8 | 23.0 | ranks every match; even across words |
| videos `jsonb-arrow` ❌ | 200 reads/s, 3 hashtags | 199.9 | 14.4 | 48.1 | Seq Scan; 769-1,428 rows returned per hashtag |
| videos `jsonb-containment` | same | 199.7 | 4.9 | 12.9 | GIN bitmap scan |
| nearby `haversine` ❌ | 200 reads/s, 5 km radius | 199.8 | 27.8 | 50.1 | the formula on 100,000 rows per read |
| nearby `postgis-gist` | same | 200.0 | 3.4 | 10.7 | 8× faster at the median |
| bids `read-check-write` ❌ | 300 bids/s, random amounts | 299.6 | 2.6 | 9.2 | 10 bids accepted, **1 fork** (two accepted bids beat the same maximum) |
| bids `for-update` | same | 299.9 | 2.8 | 11.7 | 7 accepted, 0 forks |
| bids `serializable-retry` | same | 300.0 | 3.1 | 11.2 | 6 accepted, 0 forks |
| bids `occ-version` | same | 299.9 | 2.7 | 10.0 | 8 accepted, 0 forks |
| connections `connection-per-request` ❌ | 150 req/s, 100 ms query each | 149.5 | 115.8 | 140.0 | **31 of 4,501 refused**, each a 409 carrying `sqlState` `53300`; 0 other failures (re-measured after the refusal mapping was fixed, on the module's own image) |
| connections `pooled` | same | 90.1 | 5,255 | 10,235 | 0 refused, but 10 connections × 10 queries/s = 100/s at most: requests queue for seconds and k6 dropped 870 it couldn't start |
| connections `pgbouncer` | same, one app instance through PgBouncer | 88.5 | 5,510 | 10,546 | the same ceiling (PgBouncer's 10 server connections), plus one hop |

What the numbers say, beyond the contracts:

- **The index pays per read, and grows with the table.** With an index, `latest`, `member`, `videos` and
  `nearby` all run at 2.6-4.9 ms p50. Without one they cost 5.7-27.8 ms, and those runs scan 100,000-200,000 rows.
- **`ilike` looks fast on average, because LIMIT hides the scan.** For a common word ("coffee" is in 18,316
  posts), `ILIKE ... ORDER BY id LIMIT 20` walks the primary key and stops at the 20th match: 7 buffers.
  `tsvector-gin` has to rank all 18,316 matches before its LIMIT: 3,791 buffers. For the rare word ("running"),
  `ilike` reads the whole table (its p99), and it returns the wrong posts. Ranking costs in proportion to the
  matches, so a search on very common words wants a cap or a cheaper order.
- **The auction race is rare at this load, not absent.** Random amounts up to $1 billion mean the maximum
  climbs fast and almost every bid is rejected at the check. Only 10 were accepted, and 1 of those forked.
  The contract makes the overlap certain (100 bids at once, $1 to $100): 7–21 accepted in four runs, 2–10 of them beating $0.
- **A pool trades refusals for waiting.** At 150 requests/s of 100 ms queries, about 15 are in flight at once.
  One connection per request stays under 30 processes most of the time and fails only in bursts. A pool of 10
  can't go beyond 100/s, so it queues. Size the pool from the work (requests/s × query time), and let
  PgBouncer bound the total across instances (episode 7b).

## Used in / links to the pattern modules

- **contention**: episode 6 is its episodes 2, 4, 5 and 6 (conditional write, `FOR UPDATE`, version column,
  `SERIALIZABLE`), seen from Postgres's side: `pg_locks`, SQLSTATE 40001, and the Read Committed re-check.
  Episode 6b's write skew is its `limit-naive` episode, in two sessions.
- **scaling-reads**: episode 2 is its `indexed` strategy, read through EXPLAIN. Episode 9 adds the read
  replica it stops short of, and the read-your-writes problem that comes with it.
- **scaling-writes**: episode 8's WAL accounting is its episode 1 write-cost contract, applied to retention.
  Episode 9b is its `async-commit` episode (4b), one step out: a commit acknowledged before the *standby*
  has it, not before the disk has it.
- **multi-step-processes**: episode 1 is the single-database case of its problem. Inside one Postgres, a
  transaction is all the saga you need.
- **elasticsearch**: episodes 3 and 5 are the Postgres side of its episodes 1-2 and 8. Start with a
  `tsvector` and a GiST index, and move to a search cluster when you need what they can't do (fuzzy
  matching, facets, search-as-you-type, scale-out).
- **kafka** / **redis**: episode 9b is the same durability question as their `acks` and `WAIT` episodes.

## Further reading

- [Hello Interview: PostgreSQL deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/postgres)
  — the lesson this module was planned from (paid study material; nothing here is copied from it).
- PostgreSQL 18 docs: [using EXPLAIN](https://www.postgresql.org/docs/18/using-explain.html),
  [index-only scans and covering indexes](https://www.postgresql.org/docs/18/indexes-index-only-scans.html),
  [partial indexes](https://www.postgresql.org/docs/18/indexes-partial.html),
  [B-tree deduplication](https://www.postgresql.org/docs/18/btree.html#BTREE-DEDUPLICATION),
  [full-text search](https://www.postgresql.org/docs/18/textsearch.html),
  [JSONB indexing](https://www.postgresql.org/docs/18/datatype-json.html#JSON-INDEXING),
  [transaction isolation](https://www.postgresql.org/docs/18/transaction-iso.html),
  [explicit locking](https://www.postgresql.org/docs/18/explicit-locking.html),
  [connections and authentication](https://www.postgresql.org/docs/18/runtime-config-connection.html),
  [table partitioning](https://www.postgresql.org/docs/18/ddl-partitioning.html),
  [WAL](https://www.postgresql.org/docs/18/wal-intro.html),
  [synchronous replication](https://www.postgresql.org/docs/18/warm-standby.html#SYNCHRONOUS-REPLICATION),
  [recovery control functions](https://www.postgresql.org/docs/18/functions-admin.html#FUNCTIONS-RECOVERY-CONTROL),
  [error codes](https://www.postgresql.org/docs/18/errcodes-appendix.html).
- PostGIS: [ST_DWithin](https://postgis.net/docs/ST_DWithin.html), [geography type](https://postgis.net/docs/using_postgis_dbmanagement.html#PostGIS_Geography).
- Dan Ports and Kevin Grittner, [Serializable Snapshot Isolation in PostgreSQL](https://drkp.net/papers/ssi-vldb12.pdf) (VLDB 2012).
