# Scaling Writes: from one fat row to layered aggregation

> Status: all 9 episodes, plus 4b and 9b, have code and tests. Build green; the
> 12 known-broken classes fail for the reasons described below. k6 results are
> below.

## The problem

A social app stores posts and records two kinds of engagement: **likes** (each
one matters) and **views** (there are lots of them, and losing a few is fine).
Reads are covered in [scaling-reads](../scaling-reads). This module covers the
write side, where load comes in bursts and concentrates on a few rows:

- every like rewrites a row and its indexes;
- Black Friday sends four times the usual traffic, all at once;
- some days the database simply cannot keep up;
- one viral post gets most of the likes;
- one database is no longer enough, and later neither is four.

The module works through the lesson's four tools in order: get more out of one
database, absorb bursts, batch, shed load, then shard, reshard, split hot keys,
and aggregate in layers. Each fix is measured by what Postgres or Kafka report
about their own work: WAL bytes, HOT updates, row writes, table scans, end
offsets and consumer lag. Those numbers are deterministic, so the contracts do
not depend on timing.

## The naive version

[`NaiveEngagementStrategy`](src/main/java/com/engineeringwithspringboot/scalingwrites/naive/NaiveEngagementStrategy.java)
runs `UPDATE posts SET like_count = like_count + 1` against one wide row that
holds both the content and the counters. The increment is atomic, so no likes
are lost. But `like_count` and `view_count` are indexed (for "trending" and
"most viewed"), and that has a cost:

| Step | What Postgres does for one like |
|---|---|
| 1 | Writes a new version of the whole ~1 KB row. Postgres never updates a row in place. |
| 2 | Cannot use a [HOT update](https://www.postgresql.org/docs/current/storage-hot.html), because an indexed column changed. |
| 3 | So it inserts a new entry into **all four** indexes, pointing at the new row version. |
| 4 | Logs all of that to the WAL and flushes the WAL on commit. That is one fsync per like. |

Measured by the write-cost contract: **450 WAL bytes per event and 0% HOT
updates** for `naive`, against **178 bytes and 100% HOT** for `split`.

## See it fail

```bash
# Every test tagged known-broken: the naive versions, all expected to fail.
./gradlew :engineering-patterns:scaling-writes:knownBroken

# Everything else: the fixes, all expected to pass.
./gradlew :engineering-patterns:scaling-writes:test

# Run the app (starts Postgres and Kafka from ../../compose.yaml).
./gradlew :engineering-patterns:scaling-writes:bootRun
```

The compose Postgres is shared by every module, so this one keeps its tables
and Flyway history in its own schema, `scaling_writes`. The shards are separate
databases, `ewsb_shard_0` to `ewsb_shard_7`.

## Episode roadmap

Each episode closes a gap the previous one left. ❌ = broken on purpose,
tagged `known-broken`.

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | One fat row | `naive` ❌ | Correct counts, but each like rewrites the row and four index entries (write-cost contract). | ✅ |
| 2 | Split by access pattern | `split` | Vertical partitioning: a narrow `post_metrics` table with no index on the counter, and `fillfactor = 50`, so updates are HOT; views go to an append-only table with a BRIN index. Gap: still one commit per like. | ✅ |
| 3 | Black Friday burst | `split` ❌, `queued` | 2,000 likes at once against a 4-connection pool: `split` rejects 1,957 of them. `queued` hands each like to Kafka (acks=all) and returns 202, and a consumer applies them. Gap: the consumer still commits once per like. | ✅ |
| 4 | Batching | `queued` ❌, `batch-memory` ❌, `batch-log` | `queued`: 1,000 likes are 1,000 row writes. `batch-memory` adds them up in RAM, but a crash loses all 500 acknowledged likes. `batch-log` takes 100 ms windows from Kafka and writes one UPDATE per post, with the consumer offsets in the **same transaction**: 36 row writes for 1,000 likes, and replays are skipped. Gap: nothing bounds the backlog. | ✅ |
| 4b | Let Postgres batch the commits | `split`, `async-commit` ❌ | `async-commit` is `split` with `SET LOCAL synchronous_commit = off`: COMMIT stops waiting for the WAL fsync, and the WAL writer flushes many commits at once. 1,000 likes cost 0 WAL fsyncs instead of ~320. Then the server is killed with SIGKILL: `split` keeps all 1,001 acknowledged likes, `async-commit` keeps 1. Gap: "stored" no longer means "durable". | ✅ |
| 5 | The queue hides overload | `batch-log` ❌, `shed` | At 3× the drain rate the `batch-log` backlog reaches 4,225 events. `shed` checks lag before accepting a write: above 200 it drops views, above 600 it answers likes with 429. Backlog peak: 645. | ✅ |
| 6 | Sharding: pick the key | `by-country` ❌, `by-post` ❌, `by-user` | 4 shard databases. By country, the busiest shard holds 1.62× the average. By post, the spread is even, but 50 user timelines cost 200 shard reads. By user, both the balance and the reads (1 per timeline) pass. | ✅ |
| 7 | Resharding 4 → 8, live | `modulo` ❌, `slot-migration` | Under constant reads and writes. `modulo` changes the routing first and moves the data afterwards: 2,768 reads miss a post that exists. `slot-migration` moves Redis-Cluster-style hash slots with dual writes, backfill, verify, then flip: 0 misses and no lost likes. | ✅ |
| 8 | Viral post (hot key) | `batch-log` ❌, `hot-split` | 90% of likes on one post: 91.8% of them land on one Kafka partition. `hot-split` notices the hot post from local stats and spreads its likes over 8 partitions and 8 slot rows; readers always add up the slots. Busiest partition: 13.8%. | ✅ |
| 9 | **Capstone: live-stream likes** | `live-flat` ❌, `live-hierarchical` | 20,000 likes on 50 comments, 1,000 viewers. Flat: the single root reads 20,000 messages. Layered: write processors add up per window, the root merges (3 messages in the measured run) and broadcast nodes (consistent hashing) fan the result out. Every viewer ends up seeing the exact totals. Gap: a write processor that dies after sending a window sends it again. | ✅ |
| 9b | Exactly-once into the root | `live-hierarchical` ❌, `live-exactly-once` | A write processor dies right after sending its window to the root. `live-hierarchical` (at-least-once) sends the window again, and the root counts those comments twice (382 instead of 200). `live-exactly-once` reads, sends and commits its input offsets in one **Kafka transaction**; the root reads `read_committed`, so the aborted send is never seen. Exact totals. | ✅ |

### How the episodes build on each other

```
 likes/views ──► [ep 3] Kafka ──► [ep 4] batch consumer ──► Postgres (counts + offsets, one tx)
                    ▲                    │
          [ep 5] admission control       └─ [ep 8] hot posts spread over partitions / slot rows
                  (lag → shed / 429)

 posts ──► [ep 6] placement (shard key) ──► 4 shard DBs ──► [ep 7] slot map, 4 → 8 live

 live likes ──► write processors (per window) ──► root (one tx) ──► snapshots ──► broadcast nodes ──► viewers
                       [ep 9: uses 4 and 8]
```

## Contracts

| Contract | Asserts (measured from system state) | Strategies |
|---|---|---|
| `WriteCostContractTest` | Exact counts; ≤ 300 WAL bytes per like/view (`pg_current_wal_lsn`); ≥ 90% HOT updates (`pg_stat_user_tables`) | naive ❌, split, async-commit |
| `DurabilityContractTest` | 1,001 likes acknowledged as stored, then the Postgres server is killed (SIGKILL) and restarted: counted = acknowledged. Without a crash, counts are exact (and the WAL fsyncs are printed, from `pg_stat_io`) | split, async-commit ❌ |
| `BurstContractTest` | 2,000 concurrent likes on a 4-connection pool (250 ms timeout): none rejected; counted = accepted | split ❌, queued |
| `BatchingContractTest` | 1,000 likes on 20 posts cost ≤ 200 row writes (`n_tup_upd + n_tup_ins`); counts exact | queued ❌, batch-memory, batch-log |
| `CrashContractTest` | The writer dies before committing a batch it has acknowledged: counted = acknowledged, and it stays there. `batch-log` also survives a crash *after* commit (redelivery) with no double counting | batch-memory ❌, batch-log |
| `OverloadContractTest` | 3× the drain rate for 4 s: backlog (Kafka end offsets − Postgres offsets) ≤ 1,000; the only errors are 429s; views shed before any like is refused; counted = accepted | batch-log ❌, shed |
| `PlacementContractTest` | 1,000 users, Zipf-ish countries, 4 shards: busiest ≤ 1.25× the average (row counts); a user's posts all come back, at ≤ 1 shard read per request (`seq_scan + idx_scan` per shard) | by-country ❌, by-post ❌, by-user |
| `ReshardContractTest` | 4 → 8 under 4 writers and 4 readers: no read misses an existing post; every post on exactly one shard, its home; like counts = likes acknowledged | modulo ❌, slot-migration |
| `HotKeyContractTest` | 10,000 likes, 90% on one post: busiest partition ≤ 25% of them (end offsets); counts exact; no slot rows for ordinary posts | batch-log ❌, hot-split |
| `RecreatedTopicTest` | The topic is deleted and created again (a wiped broker) while Postgres keeps its offsets: likes on the new topic are still counted, not skipped as "already applied" | hot-split (the batch consumer) |
| `UnknownPostTest` | A queued strategy acknowledges a like before anything checks the post exists. That like is parked in `unknown_post_events`, never dropped | queued, batch-memory, batch-log, shed, hot-split |
| `LiveAggregationContractTest` | 20,000 likes, 50 comments, 1,000 viewers: exact totals in Postgres and on every viewer; root reads ≤ 2,000 messages; busiest broadcast node ≤ 1.3× the average | live-flat ❌, live-hierarchical, live-exactly-once |
| `LiveCrashContractTest` | 2,000 likes on 10 comments; a write processor dies after sending a window, before its input offsets are recorded: Postgres totals stay exact | live-hierarchical ❌, live-exactly-once |

Rules from [CLAUDE.md](../../CLAUDE.md): the contracts are never weakened to let
a strategy pass, and every demo-only knob is explicit:

- **Small pool** (`BurstContractTest`): 4 connections, give up after 250 ms. It
  makes a laptop show what a production pool shows at a much bigger burst.
- **[`CrashSwitch`](src/main/java/com/engineeringwithspringboot/scalingwrites/support/CrashSwitch.java):**
  makes one writer "die" once, at a named moment.
- **[`DrainThrottle`](src/main/java/com/engineeringwithspringboot/scalingwrites/support/DrainThrottle.java):**
  caps the batch consumer's rate, standing in for a database that can't keep up.
- **Test Postgres** runs with `fsync` on (unlike the other modules), autovacuum
  off and `checkpoint_timeout=1h`, so the only WAL in a measurement is the
  workload's own.
- **[`KillablePostgres`](src/test/java/com/engineeringwithspringboot/scalingwrites/asynccommit/KillablePostgres.java)**
  (`DurabilityContractTest`): a Postgres of its own, since killing the shared
  one would break every other contract. `wal_writer_delay=10000ms` (its maximum;
  the default is 200 ms) widens the window a crash can lose so a test can see it,
  and autovacuum is off so no background commit flushes the WAL early. The test
  waits for one WAL writer run before the burst, so all 1,000 likes fall inside
  one window every time. Docker gives the restarted container a new host port,
  so the test looks it up again.

## What the contracts measured

Measured with Testcontainers (`postgres:18-alpine`, `apache/kafka:4.2.2`) on an
Apple M1 Pro (10 cores, 32 GB), macOS 26.5, Docker 28.5 with 10 CPUs and 8 GB.
These are cost counts, not timings, so they barely move from run to run. The
Kafka batch sizes depend on timing and do move.

| Strategy | Measure | Value |
|---|---|---|
| `naive` | WAL per like/view · HOT updates | 450 B · 0% |
| `split` | WAL per like/view · HOT updates | 178 B · 100% |
| `split` / `queued` | likes rejected in a 2,000-like burst | 1,957 / 0 |
| `queued` / `batch-memory` / `batch-log` | row writes for 1,000 likes on 20 posts | 1,000 / 20 / 36 |
| `split` / `async-commit` | WAL per like/view | 175 B / 176–178 B |
| `split` / `async-commit` | WAL fsyncs for 1,000 concurrent likes (10 connections) | ~320 (291–357 over 16 runs) / 0 |
| `split` / `async-commit` | acknowledged likes counted after kill -9 (of 1,001) | 1,001 / 1 |
| `batch-memory` / `batch-log` | acknowledged likes counted after a crash (of 500) | 0 / 500 |
| `batch-log` / `shed` | backlog peak at 3× drain rate | 4,225 / 645 |
| `by-country` / `by-post` / `by-user` | busiest shard vs mean · shard reads per timeline | 1.62 · 1 / ~1.03 · 4 / 1.04 · 1 |
| `modulo` / `slot-migration` | reads that missed an existing post during 4 → 8 | 2,768 / 0 |
| `batch-log` / `hot-split` | busiest partition's share, viral post | 91.8% / 13.8% |
| `live-flat` / `live-hierarchical` | messages into the root for 20,000 likes | 20,000 / 3 |
| `live-hierarchical` / `live-exactly-once` | likes counted per comment (of 200) after a write processor dies post-send | ~382 on the dead processor's comments / 200 |

The after-commit crash test was checked against a broken writer: with the
offset check removed, it fails with 650 likes counted for 500 acknowledged.

### Results (k6)

Measured on 2026-12-07 against `bootRun` and the compose Postgres 18 and Kafka
4.2.2, with k6 on the same machine: Apple M1 Pro (10 cores, 32 GB), macOS 26.5,
Docker 28.5 with 10 CPUs and 8 GB. The app, the databases and the load
generator share one laptop, so read these as comparisons between strategies,
not as capacity numbers. Every run ended with Postgres holding exactly what was
accepted.

**Steady load** (`measure.sh`): 1,000 events/s for 30 s (half likes, half
views) on 100 posts.

| Strategy | Accepted (of 30,000) | p50 / p99 like (ms) | WAL B / event | Row writes / event |
|---|---|---|---|---|
| `naive` | 29,991 (10 not sent by k6) | 1.0 / 159.1 | 1,472 | 1.01 |
| `split` | 30,000 | 1.0 / 12.0 | 196 | 1.01 |
| `async-commit` | 30,000 | 1.1 / 11.8 | 214 | 1.01 |
| `queued` | 30,001 | 4.4 / 32.9 | 148 | 1.01 |
| `batch-memory` | 30,000 | 0.4 / 5.4 | 84 | 0.85 |
| `batch-log` | 30,000 | 5.4 / 22.9 | 98 | 0.93 |
| `shed` | 30,001 | 5.5 / 21.0 | 96 | 0.94 |
| `hot-split` | 30,000 | 5.3 / 17.9 | 94 | 0.93 |

What the steady numbers say:

- **The fat row costs far more under real load than in the test:** 1,472 WAL
  bytes per event vs 450 in the contract test, and a p99 of 159 ms vs 12 ms.
  The compose Postgres checkpoints every 5 minutes (the test server does not),
  and the first change to a page after a checkpoint logs the whole 8 KB page.
  New row versions that do not fit on their page also go to other pages.
- **WAL and row writes include setup:** the 100 posts k6 creates in setup are
  counted too, and checkpoint timing moves the WAL numbers by tens of bytes
  between runs (`queued` writes the same rows as `split`).
- **Batching barely batched here: 0.93 row writes per event, against 0.04 in the
  contract test.** 500 likes/s over 100 posts is half a like per post per
  100 ms window, so there is almost nothing to fold together, and views stay
  one row each by design. This is the "is batching worth it?" check from the
  lesson, measured: it pays off when likes concentrate (the contract test sends
  1,000 likes on 20 posts within a few windows), not on a long tail.
- **`async-commit` gains nothing at 1,000/s.** Concurrent commits already share
  fsyncs, so the WAL flush is not the bottleneck yet.

**Burst** (`burst.js`): 1,000 likes/s, then 4,000/s for 35 s, then back.

| Strategy | Accepted | Not sent by k6 | Failed | p50 / p99 like (ms) |
|---|---|---|---|---|
| `split` | 184,645 | 348 | 0 | 0.8 / 50.6 |
| `queued` | 184,984 | 0 | 0 | 4.1 / 10.8 |

With the default 20-connection pool, this laptop absorbed 4× without
rejecting a like. `split`'s p99 rose about 4.2× (12.0 → 50.6 ms), and 348 requests were never sent
because k6 ran out of virtual users while requests waited. The contract test
shows the failure mode (pool exhausted, likes rejected) with a 4-connection
pool; here it would need a bigger burst or more expensive writes.

**Sustained overload** (`overload.js`): drain capped at 500 events/s with the
demo throttle, 1,500 events/s offered for 60 s.

| Strategy | Likes accepted | Likes refused (429) | Views accepted | Views shed | Backlog p50 / p99 / max |
|---|---|---|---|---|---|
| `batch-log` | 45,045 | 0 | 44,956 | 0 | 30,744 / 61,662 / 62,558 |
| `shed` | 30,250 | 14,751 | 80 | 44,920 | 566 / 677 / 684 |

`batch-log` accepted everything, and finished the minute two minutes behind.
`shed` kept the backlog flat. It dropped views almost from the start and took
about as many likes as the database could drain (500/s × 60 s = 30,000),
answering the rest with a 429.

**Viral post** (`hot-post.js`): 2,000 likes/s for 30 s, 90% on one post.

| Strategy | Likes per partition (8 partitions) | Busiest partition | p99 like (ms) |
|---|---|---|---|
| `batch-log` | 55,050 · 695 · 241 · 703 · 452 · 883 · 1,382 · 594 | 91.8% | 13.8 |
| `hot-split` | 7,227 · 7,774 · 7,708 · 7,556 · 7,234 · 7,299 · 7,464 · 7,738 | 13.0% | 12.9 |

At this rate one consumer thread still keeps up with 1,835 likes/s, so latency
is the same. The partition spread is what changes: with plain keys, seven of
the eight consumers sit idle while one does 92% of the work.

```bash
load-tests/scaling-writes/measure.sh                                       # steady load, cost per event
k6 run -e STRATEGY=split  -e BASE_RATE=1000 load-tests/scaling-writes/burst.js
k6 run -e STRATEGY=shed   load-tests/scaling-writes/overload.js            # 3x the throttled drain rate
k6 run -e STRATEGY=hot-split load-tests/scaling-writes/hot-post.js         # 90% on one post
```

**What a laptop cannot show:** the shards are databases on **one** Postgres
server, so sharding here proves routing, balance and resharding, not 4× the
throughput. That would take four servers with four disks.

## Trade-offs, in plain words

- **Split tables (ep 2):** "trending" can no longer use an index on
  `like_count`, so it becomes a periodic job. View totals come from a rollup of
  the event log; this module counts the rows directly, which is fine at demo
  size.
- **Queue (ep 3):** the client gets *accepted*, not *stored*. A read made right
  after a like may not include it yet. Nothing checks that the post exists
  before the 202 either, so the writers park likes on unknown posts in
  `unknown_post_events` instead of dropping them.
- **Batching (ep 4):** it only pays off when a post gets several likes within
  one window. If most posts get one like an hour, a 100 ms window saves
  nothing; check the distribution before adding it.
- **Batching in memory (ep 4):** this is only acceptable when the app is *not*
  the source of truth (the events are still in a log somewhere).
- **Async commit (ep 4b):** one setting, no new moving parts, and it can be
  turned off per transaction: keep it on for payments and off for likes. The
  price is that "stored" stops meaning "on disk". A crash loses the commits
  whose WAL had not been flushed yet. The
  [Postgres docs](https://www.postgresql.org/docs/current/wal-async-commit.html)
  bound that window at three times `wal_writer_delay` (about 600 ms at the
  default 200 ms). It never corrupts anything: the lost transactions vanish
  whole, as if they had been rolled back, and recovery brings the database back
  consistent. In the crash test, the WAL writer had not run since the burst
  began, so all of its WAL (about 117 KB) were still in Postgres's memory when it
  was killed. Concurrent synchronous commits already share fsyncs (about 0.3 per
  like here with 10 connections), so the saving shrinks as concurrency grows;
  [`commit_delay`](https://www.postgresql.org/docs/current/runtime-config-wal.html#GUC-COMMIT-DELAY)
  is the durable way to group more of them.
- **Shedding (ep 5):** decide with the business what can be dropped. Here views
  can be dropped and likes cannot; a like is refused with a 429 instead, so the
  client knows.
- **Sharding (ep 6):** the key that spreads writes best (`by-post`) made the
  most common read the most expensive. `by-user` still can't help one user who
  posts far more than everyone else; that takes a rate limit.
- **Resharding (ep 7):**
  - The old shard stays the source of truth until a slot is verified on the new
    one.
  - Copies only ever raise a count (`GREATEST`), so dual writes and the
    backfill can land in any order.
  - The slot map lives in one JVM; with several instances it would live in
    ZooKeeper or etcd.
- **Hot keys (ep 8):** splitting only works for values you can add up (likes,
  views, balances). Readers always sum every slot, so writers can start
  splitting without telling anyone. That costs one extra lookup per read.
- **Layers (ep 9):** each layer adds up to one window of delay. The root is
  exactly-once because it keeps its offsets in Postgres, and its snapshots
  carry absolute totals, so a redelivered batch can safely publish one again.
- **A brand-new topic isn't writable yet when Kafka says it exists.** A burst sent in that gap can
  wedge an idempotent producer: one batch is refused (`NOT_LEADER_OR_FOLLOWER`), a later one accepted,
  and the first is then `OUT_OF_ORDER_SEQUENCE_NUMBER` until it expires after 2 minutes. It failed a CI
  run (570 of 2,000 likes rejected). `TopicsReady` holds the app's start until every partition's leader answers.
- **Offsets in Postgres (ep 4):** they outlive the topic they came from. Each
  row stores the Kafka topic id. When partitions are assigned, offsets from an
  older topic of the same name (deleted and created again) are forgotten, and
  the new topic is read from its start. Without this, a recreated topic loses
  its first events: the test saw 47 of 50 likes skipped.
- **Kafka transactions (ep 9b):** one transaction per window (a few extra broker
  round trips), and the root sees a window only once it commits. The
  transactional producer, template and transaction manager are deliberately
  not Spring beans: a second `KafkaTemplate` bean would make Boot drop its own,
  and a `KafkaTransactionManager` bean would make every other listener
  transactional. On a single broker, transactions need
  `transaction.state.log.replication.factor=1` and `min.isr=1` (set in
  `compose.yaml`; the defaults are 3 and 2).

## API

```
POST /posts                              {"userId": 1, "content": "..."}  → {"id": 42}
POST /posts/{id}/likes?strategy=…         200 STORED | 202 ACCEPTED | 429 + Retry-After
POST /posts/{id}/views?strategy=…         200 STORED | 202 ACCEPTED | 202 SHED
GET  /posts/{id}?strategy=…               {"postId", "likes", "views"}
     strategies: naive, split, async-commit, queued, batch-memory, batch-log, shed, hot-split

POST /sharded/posts?placement=by-user     {"userId", "country", "content"}   (by-country | by-post | by-user)
GET  /sharded/users/{userId}/posts?placement=…&country=…
GET  /sharded/layout                      shards in use, posts per shard database
POST /sharded/routed/posts                {"userId", "country", "content"}   (routed through the slot map)
POST /sharded/routed/posts/{id}/likes
GET  /sharded/routed/posts/{id}
POST /sharded/reshard?strategy=slot-migration&to=8    (or modulo)

POST /live/comments/{id}/likes?strategy=live-hierarchical   (or live-flat, live-exactly-once)
GET  /live/comments/{id}
GET  /live/viewers/{viewerId}/comments/{commentId}     what that viewer's screen shows

PUT    /demo/throttle?eventsPerSecond=500   cap the batch consumer (demo knob)
DELETE /demo/throttle
GET    /demo/lag?topic=engagement.shed
```

## Follow-ups

- **Late viewers** see only snapshots published after they join; a real
  broadcast node would send the current totals on connect.
- **A write-optimised store** (Cassandra / ScyllaDB) compared with Postgres, in
  `key-technologies/`.

## Further reading

- [Scaling Writes - Hello Interview](https://www.hellointerview.com/learn/system-design/patterns/scaling-writes)
  (paid lesson; this module follows the same progression, in its own scenario and words)
- PostgreSQL docs: [HOT updates](https://www.postgresql.org/docs/current/storage-hot.html),
  [fillfactor](https://www.postgresql.org/docs/current/sql-createtable.html#RELOPTION-FILLFACTOR),
  [BRIN indexes](https://www.postgresql.org/docs/current/brin.html),
  [cumulative statistics](https://www.postgresql.org/docs/current/monitoring-stats.html),
  [WAL functions](https://www.postgresql.org/docs/current/functions-admin.html#FUNCTIONS-ADMIN-BACKUP),
  [asynchronous commit](https://www.postgresql.org/docs/current/wal-async-commit.html),
  [`wal_writer_delay` and `commit_delay`](https://www.postgresql.org/docs/current/runtime-config-wal.html),
  [`pg_stat_io`](https://www.postgresql.org/docs/current/monitoring-stats.html#MONITORING-PG-STAT-IO-VIEW)
- Kafka: [consumer configs (`fetch.min.bytes`, `fetch.max.wait.ms`)](https://kafka.apache.org/documentation/#consumerconfigs);
  storing offsets outside Kafka is described in the
  [`KafkaConsumer` javadoc](https://kafka.apache.org/42/javadoc/org/apache/kafka/clients/consumer/KafkaConsumer.html)
- [Redis Cluster specification: hash slots](https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/)
- [Sharding & IDs at Instagram](https://instagram-engineering.com/sharding-ids-at-instagram-1cf5a71e5a5c)
  (the shard is encoded in the id)
- Karger et al., *Consistent Hashing and Random Trees* (STOC 1997)
