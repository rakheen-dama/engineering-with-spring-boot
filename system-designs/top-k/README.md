# YouTube top K: the most viewed videos

The most viewed videos of the last hour, day, month and all time, in four Spring Boot services, built from Hello
Interview's YouTube Top K breakdown (see "Further reading"). The claims the build relies on are checked against
primary sources. A firehose of view events comes in; readers ask for any window's top K (K ≤ 1,000) and get an
exact answer in milliseconds.

**Requirements.** Windows are tumbling and aligned to UTC calendar boundaries: at 10:06 "the last hour" is
09:00-10:00. Episode 9 adds a sliding "last 60 minutes". Answers are exact (episode 10 relaxes this on purpose). A
view must count within a minute of happening. Reads should take tens of milliseconds. Scale, from the source: about
70 billion views a day (≈ 700k a second) over billions of videos.

**The shape of the answer.** Counting and reading are separate services. counter-service consumes the views topic,
sums views in memory for a second, and adds them to per-window rollup tables in its shard databases. In the same
transaction it records how far it has read. Every few seconds it computes each window's top 1,000 and publishes it.
topk-service keeps the newest copy of each window in Redis, so a read is one `GET`.

## The services

```mermaid
flowchart LR
  P[player / k6] -->|POST /v1/views| GW[gateway :8900]
  R[reader] -->|GET /v1/views/top-k| GW
  GW --> VI[view-ingest]
  GW --> TK[topk-service]
  VI -->|views: key = video, 4 partitions| K[(Kafka)]
  K --> CS[counter-service]
  CS --> PG[(TimescaleDB: 4 shard databases)]
  CS -.->|episode 10: sketches, approx:*| RD[(Redis)]
  CS -->|topk.snapshots: key = window, compacted| K
  K --> TK
  TK --> RD2[(Redis: topk:*)]
  TK -.->|episodes 1-2 only: /internal/top-k| CS
```

| Service | Owns (data) | Exposes | Calls (sync) / consumes (async) | Why it's separate |
|---|---|---|---|---|
| gateway | – | `POST /v1/views`, `GET /v1/views/top-k` | view-ingest, topk-service (2 s connect, 5 s read, no retry; 502/504 when no answer) | one entry point; counter-service and every `/internal/**` stay off the edge |
| view-ingest | nothing: it writes the `views` topic | `POST /v1/views` (one view or a batch) | Kafka (`acks=all`, idempotent producer, 5 s delivery timeout) | the write firehose, scaled by view rate; keeps taking views while counting is behind or down. A stand-in for the playback logging the source assumes |
| counter-service | shard databases `counter_0..3` (counts, offsets, the slide position); Redis keys `approx:*` (episode 10) | `topk.snapshots`; `/internal/top-k`, `/internal/explain`, `/internal/stats` | consumes `views` (its own plain `KafkaConsumer`) | the write path: CPU and database bound, scaled by distinct videos per second. The only service that can compute a top K |
| topk-service | Redis keys `topk:*` (snapshots; episode 2's cache) | `GET /v1/views/top-k` | consumes `topk.snapshots`; counter-service `/internal/top-k` (episodes 1-2's options: 2 s connect, 2 s read, never retried) | the read path, scaled by readers, with a tens-of-milliseconds target; must keep answering while counter-service is down (episode 3) |

**Not a service:** the source's "top-K cron". Computing a top K needs the counts, and no service reads another's
database. So the precomputation runs inside counter-service (`SnapshotPublisher`), and its result is published.

### Data ownership and copies

- **Postgres** (TimescaleDB 2.32 on Postgres 18): one container. counter-service is the only service with a
  database. Its user `counter` owns the four shard databases and may connect to nothing else (`postgres/init.sql`,
  `REVOKE CONNECT ... FROM PUBLIC`). TimescaleDB is created in `template1`, so every shard (and every test system's
  shards) has it, and the `counter` user creates its own hypertables and continuous aggregates.
- **Redis**: one server, two ACL users (`compose.yaml`). `topk` may touch `topk:*` only, `counter` `approx:*` only,
  and the default user is off. Neither may run `@admin` or `@dangerous` commands (`FLUSHALL`, `ACL`, `CONFIG`,
  `KEYS`), which key patterns don't restrict (`RedisOwnershipTest`). Ownership is enforced the same way as in
  Postgres.
- **The copy**: each window's top 1,000 goes from counter-service to topk-service on `topk.snapshots`, a compacted
  topic keyed by window. A new topk-service instance starts from the newest snapshots. How stale a copy is: the
  publish interval (5 s) plus consumer lag. Every answer carries its window's `start`/`end` and its `asOf`.
- **The `views` topic keeps 7 days.** Replaying it rebuilds only what those 7 days cover: the hours and days
  inside them. All time and the month need the counts themselves (database backups); the topic is not a full
  history.

### Calls

| Arrow | Kind | Why | Timeout / retries |
|---|---|---|---|
| gateway → view-ingest, topk-service | sync HTTP | client requests | 2 s connect, 5 s read (more than topk-service's own call below), none retried at the edge; 502 if a service can't be reached, 504 if it's too slow |
| view-ingest → `views` | async | the firehose must not wait for counting | one 2 s deadline for sending and acknowledging, checked before each send; a send started just before it can block up to `max.block.ms` (1 s), and the transaction's commit or abort up to 1 s more, so an answer within 4 s (send-timeout + 2 × `max.block.ms`), under the gateway's 5 s. The first producer starts before the service takes requests; concurrent requests start more. On such a cold start a new producer's `initTransactions()` counts against the deadline; one that fails answers within about 2 s (`max.block.ms`, then 1 s to close that producer, not Spring Kafka's default 30 s); one Kafka transaction per request (episode 11); 202 only once Kafka has every view (`acks=all`), else 503 and the player resends with the same `Idempotency-Key` (required) |
| counter-service → `topk.snapshots` | async | reads keep working when counting is down | idempotent producer; a failed publish is skipped, the next one replaces it |
| topk-service → counter-service `/internal/top-k` | sync HTTP, episodes 1-2's options only | the source's on-demand and cache-aside reads | 2 s connect, 2 s read, never retried (a retry sends a second expensive query to shards already too slow); 503 |

The gateway forwards with Apache HttpClient (`ProxyClient`). With the JDK client, about one body of 30 KB or more in a few
thousand stopped halfway and became a 504: [strava, "A stall in the gateway"](../strava/README.md#a-stall-in-the-gateway).
It passes a batch on as it comes in, so view-ingest still refuses an oversized one while it is read. Sending and
answering together may take 30 s (`ExchangeDeadline`): the read timeout doesn't run while a body is being written. The measurements below
were taken with the JDK client; their batches of 100 views are about 10 KB.

## Episodes

| # | Episode | Services | Options (❌ = broken on purpose) | Status |
|---|---|---|---|---|
| 1 | Baseline: views in, an exact top K for the hour, day, month and all time | all | per-view upsert of (video, hour) rows; every read sums them | ✅ |
| 2 | Serving reads (deep dive 1) | topk | `topk.reads`: on-demand ❌, cache-aside ❌, precomputed | ✅ |
| 3 | counter-service down (cross-service failure) | topk | `topk.on-stale`: expire ❌, serve | ✅ |
| 4 | Write cost: batching (deep dive 2) | counter | `counter.ingest`: per-view ❌, batched | ✅ |
| 5 | A crash between a batch and its offsets (exact counts) | counter | `counter.offsets`: kafka ❌, database | ✅ |
| 6 | Event time vs arrival time (the 1-minute lateness rule) | counter | `counter.time`: arrival ❌, event | ✅ |
| 7 | Sharding and merging the shards' top K (deep dive 2) | view-ingest, counter | `ingest.key`: viewer ❌, video; 4 shards | ✅ |
| 8 | What a window's top K reads (deep dive 3) | counter | `counter.windows`: hour-rows ❌, rollups | ✅ |
| 8b | The database keeps the rollups (deep dive 6: TimescaleDB) | counter | `counter.windows`: continuous-aggregates | ✅ |
| 9 | The sliding last 60 minutes (deep dive 4) | counter | `counter.rolling-hour`: tumbling ❌, minute-sum ❌, running | ✅ |
| 10 | Approximate counts (deep dive 5) | counter, Redis | `counter.mode=cms`, `counter.cms.error`: 1% ❌, 0.01% | ✅ |
| 11 | A resend counts once (a review finding: exact counts across retries) | view-ingest, counter | `ingest.requests` + `counter.dedupe`: independent / none ❌, transactional / request-key | ✅ |

### What each episode shows

**1. Baseline.** The source's first design. A player's view goes through the gateway to view-ingest and onto
`views`. counter-service reads it and adds 1 to its (video, hour) row in one transaction. A read goes through
topk-service to counter-service, which sums the window's hour rows (`GROUP BY video_id ORDER BY views DESC LIMIT k`).
It is correct, and it is the reference for everything after. Its costs are a write per view (episode 4) and a scan
per read (episodes 2 and 8).

**2. Serving reads.** At YouTube's read rate, a computation per read puts readers and writers on the same shards.
- *on-demand* ❌: a hundred readers, a hundred computations.
- *cache-aside* ❌: the source's "good" option, keyed `top-k:{window}:{window start}` with a two-hour TTL.
  - At a window rollover (10:00: a new hour, a new key) every reader misses at once. The contract builds that
    stampede with a gate (`HeldMisses`) instead of hoping for it: a hundred computations.
  - The cached answer also hides a late view until the TTL ends. That breaks the source's own one-minute rule: it
    holds for all-time on every read, and for any window cached before its late views came in.
- *precomputed*: the source's "great" option, here as counter-service's publisher. Readers cause no computation,
  and a late view is in the next snapshot.

**3. counter-service down.** A cross-service failure the design implies. counter-service is stopped for longer
than a snapshot's TTL, and the hour rolls over meanwhile.
- With *expire* ❌, the snapshots run out and readers get 503 for an answer that was minutes old.
- With *serve*, they get the last snapshot, labelled with the window it covers (09:00, not 10:00) and its `asOf`.
- Views sent during the outage are taken (202). After the restart, the next snapshot has them.

**4. Write cost.** The same layout as the baseline (hour rows only), and 10,000 views of 50 videos.
- *per-view* ❌: Postgres reports 10,000 rows written.
- *batched*: 50 rows. Views are summed per (video, minute) for a second, then written as one `INSERT ... SELECT FROM
  unnest(...) ON CONFLICT DO UPDATE` per table per shard.
- Rows written follow distinct videos per flush, not views. A Mr. Beast video's thousand views in a second are
  one row update.

**5. A crash between a batch and its offsets.** The source leaves recovery to Flink's checkpoints; a hand-written
consumer has to store its position itself. A test seam stops the consumer dead right after a batch commits.
- *kafka* ❌: the position is committed to the consumer group after the transaction. The restarted consumer reads
  the batch again and counts it twice (v-1: 1,199 instead of 889).
- *database*: each shard stores its partitions' next offsets in the same transaction as their counts, and the
  consumer seeks to them when partitions are assigned. `DatabaseOutageTest` checks the same path through an outage
  of the shard databases themselves: the consumer goes back to the stored positions and carries on, counting every
  view exactly once. (A code review found the first version's consumer thread died there; that test came first.)

**6. Event time.** counter-service is down from 09:55 to 10:03. The views of 09:55-09:59 are read at 10:03.
- *arrival* ❌: a view is counted when it is read, so they land in the 10:00 hour.
- *event*: they land in 09:00, from the player's `viewedAt`.
- Flink would need a watermark and allowed lateness here. Postgres doesn't: the store is the window's state, and
  an hour's row can be added to after the hour has closed.

**7. Sharding and merging.** Four shards, with partition p counted on shard p. Each window's top K is merged from
the shards' top K lists. The source says the merge is exact. It is, when each video's views are on one shard.
- *viewer* ❌: views keyed by viewer (for per-viewer order, and to spread a hot video). The test builds its views
  against Kafka's own partitioner (`Partitions`): `v-everywhere` has 10 views on each shard (40 in all), and each
  shard has three videos with 11. It is in no shard's top 3, so the merge never sees it.
- *video*: views keyed by video, as the source assumes.

**8 and 8b. What a window's top K reads.** EXPLAIN ANALYZE, through `/internal/explain`.
- *hour-rows* ❌: a month's top 10 sums every (video, hour) row of the month and sorts the sums. No index can hand
  back the largest sums.
- *rollups*: hour, day, month and all-time tables, each written in the flush's transaction and indexed
  `(bucket, views DESC, video_id)`. Any window's top 10 is 10 index entries. Writes go from one row to four per
  (video, minute) batch.
- *continuous-aggregates* (8b): TimescaleDB keeps the day and month rollups from the hour hypertable, day from
  hours and month from days (hierarchical, materialized only). counter-service refreshes them before it reads. A
  refresh recomputes only the buckets whose hours changed; writes go back to hour and all-time rows only. The same
  contract passes: 10 rows.
- **One index per aggregate, not two** (`V3__aggregate_indexes.sql`). TimescaleDB gives each aggregate's internal
  table an index on the bucket alone, which competes with ours for `day = ?`. The contract failed 3 runs in 10.
  - The planner's statistics had been taken while the aggregate held November 1-19. Every one of those days was in
    the list of most common values, so any other day, including Nov 30, the newest, was estimated at 1 row.
  - For 1 row, the bucket index plus a sort looked cheapest, and the day's top 10 read all 782 of its rows.
  - The newest day is the one readers ask for, and the one the statistics are least likely to know yet. Autovacuum
    re-analyzes only after about 10% of a table has changed.
  - Episode 8's rollup tables have the same blind spot but no competing index.
  - With the bucket-only indexes dropped, `NewestDayStatisticsTest` builds that state on purpose and reads 10 rows.
    Our index starts with the bucket too, so it serves every lookup the dropped one did.

**9. The sliding last 60 minutes.** The source's "mature path": the last hour slides, day and month stay tumbling.
At 10:06 the window is 09:06-10:06.
- *tumbling* ❌: the last clock hour, where a video that peaked at 09:01 leads and one rising since 10:00 is absent.
- *minute-sum* ❌: exact, but every refresh sums the window's 12,000 (video, minute) rows.
- *running*: a running count per video, kept in the same transactions as the minute rows (`RunningSum`).
  - Moving the window adds the minute that enters and subtracts the one that leaves: 407 rows read instead of
    13,212.
  - Flushes and slides both lock the slide row, so the running count always equals the sum of the window's minute
    rows.
  - A late view inside the window counts; one outside it changes only its minute row.
  - Minute rows older than three hours go a chunk at a time (`drop_chunks`).
- **Not built: the source's lagged second consumer group** (subtract each view an hour after it was added, instead
  of keeping minute rows). It would save the minute rows, which here are three hours' worth, not the month the
  source worries about, because only the last hour slides. And it needs a rule that both consumers apply identically
  to late views, tied to each record rather than to either consumer's clock: more machinery than lesson.

**10. Approximate counts.** The requirement changes on purpose to "the right videos, each count at most error ×
views too high". Per window bucket: Redis's Count-Min Sketch (`CMS.INITBYPROB`) plus a sorted set of the 1,000
highest estimates, the source's sketch and heap.
- A flush is one Lua script (`sketch-add.lua`): increments, candidates and the partitions' offsets change together,
  and a replay is recognised and skipped. A sketch can't tell a view counted twice from two views.
- Old buckets expire some time after their window.
- *1%* ❌: 200 counters a row, a size copied from an example. Every estimate carries a hundred or so other videos'
  views: v-11 displaces v-10.
- *0.01%*: 20,000 counters a row, 1.6 MB a sketch (10 rows of 8-byte counters) whatever the number of videos.
  Every top-10 estimate is exact here.
- Redis sizes a sketch as width = 2 / error and depth = ⌈log₂(1 / probability)⌉ (seen in `CMS.INFO`). Cormode and
  Muthukrishnan's bounds use e / ε and ln(1 / δ).
- `SketchMechanicsTest`:
  - Candidates are scored with the estimate negated, so trimming keeps the answer's order (most views, then the
    lower video id).
  - Views of buckets past their retention make no sketch, but still count for all time.
  - Every window's counters are 8 bytes (an hour's and all time's are checked). A 4-byte counter refuses an
    increment past 4,294,967,295. A counter sums every video hashed to it, and an even spread is an average, not a
    bound: a few big videos sharing a counter can pass that in any window. A refused increment fails the flush's
    script after earlier increments, with the offsets unrecorded, so the consumer would replay that flush forever.
    8 bytes double the memory (1.6 MB a sketch at 0.01%, not 800 KB).

**11. A resend counts once.** Not in the source; a review of this design found it. A player resends a request
when it got no 202, and exact counts must survive that. Two cases:
- **Partial failure:** a send fails partway, so some views are on the topic and the player is told to send them
  all again.
- **Lost acknowledgement:** the request went through, but the 202 never arrived.

The options:
- *independent / none* ❌: each view is its own record and nothing tells a resend from new views. Both cases count
  views twice: the first resend already doubles every count (v-1: 132 instead of 66).
- *transactional / request-key*: the fix.
  - Every request carries an `Idempotency-Key`; view-ingest refuses one without (400). Without a key, a resend
    after a lost 202 would count twice.
  - view-ingest sends a request as one Kafka transaction, with the request's `Idempotency-Key` and an id for this
    attempt in each record's headers. counter-service reads `read_committed`, so an attempt is seen whole or not
    at all. After a 503 it is usually not at all, but not always: a commit that times out may still have gone
    through at the broker, so an attempt whose commit outcome is unknown may be recorded. Either way the player
    resends with the same key, and the request is counted once.
  - In the flush's transaction, each shard claims a key for the first copy it sees and skips the views of any
    other copy (`counted_requests`). That costs one row per request, not per view, so episode 4's savings stay.
  - The same views under a new key are new views and count again.
  - The key is scoped to the views sent with it. view-ingest scopes it: each record carries `Idempotency-Key` plus
    a fingerprint of the views as sent (each view's video, viewer and `viewedAt`, before `viewedAt` defaults to
    "now") and the attempt's id, and every copy is published, so resends do reach the topic. counter-service
    deduplicates: it counts the first copy of each key and skips the rest.
    - A key reused with other views (another player's key, or a careless reuse) is a new request: it counts.
    - Without the fingerprint, the key was one global namespace: a second request under someone else's key would be
      dropped, and knowing a key would let anyone suppress the request it belonged to.
    - The design has no client identity to scope by; scoping by content needs none. (A security review found it.)
- Why not an id per view? It would close the same gaps, but counter-service would then write a row per view to
  remember them: episode 4's cost again.
- Why not a transaction alone? It closes the partial failure but not the lost acknowledgement, which is what any
  timeout produces.
- A side effect of transactions: commit markers and aborted records take offsets, so counter-service reports its
  consumer's *position* once everything polled is written. Reporting the last record's offset + 1 would never reach
  the topic's end.

## Contracts

| Contract | Asserts | Options |
|---|---|---|
| `ep01/BaselineTest` | every window's top 5 equals the truth (boundaries: 23:00:00 and 23:59:59 in, 00:00:00 out); k and window validated | baseline |
| `ep01/ErrorResponsesTest` | a 503 names no internal host, port or path; a body over 4 MiB is refused while it is read; 10,001 views are refused; a request without an `Idempotency-Key` is refused | on-demand (to make a 503) |
| `ep01/GatewayUpstreamTest` | 504 when topk-service answers after the gateway's read timeout, 502 when it's down; never 500 | cache-aside (to hold a read) |
| `ep02/ReadsContract` | ≤ 1 computation for 100 readers of a new window; a late view counted within a minute | OnDemandReads ❌, CacheAsideReads ❌, PrecomputedReads |
| `ep03/CounterDownContract` | 200 with the last snapshot (labelled 09:00) while counter-service is down; fresh after it is back | ExpiringSnapshot ❌, ServeStale |
| `ep04/WriteCostContract` | exact; rows Postgres reports written ≤ views / 10 | PerViewWrites ❌, BatchedWrites |
| `ep05/CrashContract` | exact after a crash between a commit and the offsets | KafkaCommitCrash ❌, OffsetsInDbCrash |
| `ep05/DatabaseOutageTest` | exact after the shard databases refuse connections for 8 s | batched, database |
| `ep06/EventTimeContract` | an outage's views count in the hour they happened | ArrivalTime ❌, EventTime |
| `ep07/ShardMergeContract` | the merged top 3 of 4 shards equals the truth | ViewerKeyShards ❌, VideoKeyShards |
| `ep08/WindowQueryContract` | exact; a month's, day's and all time's top 10 read ≤ 20 rows | HourRowsQuery ❌, RollupsQuery, ContinuousAggregatesQuery (8b) |
| `ep08b/NewestDayStatisticsTest` | the newest day's top 10 reads ≤ 20 rows with statistics taken before that day was materialized | continuous-aggregates |
| `ep09/RollingHourContract` | exact at 10:06, with late views at 09:06 (in) and 09:05:59 (out); a refresh reads ≤ 1,200 rows | TumblingRollingHour ❌, MinuteSum ❌, RunningSum |
| `ep01/RedisOwnershipTest` | neither service's Redis user may touch the other's keys or run `FLUSHALL`, `ACL SETUSER`, `CONFIG SET` | – |
| `ep10/SketchMechanicsTest` | ties keep the lower video id at the trim; views of expired buckets make no sketch but count for all time; every window's cells are 8 bytes (hour, all time) | cms |
| `ep11/ResendContract` | exact after a resend of a delivered request (once its first copy has been flushed, then again at the end) and of a request that failed partway; the same views under a new key count again; RequestOnce: every record carries the request's trace (`traceparent`) | IndependentSends ❌, RequestOnce |
| `ep11/ProducerReadyTest` | view-ingest's producer is registered with Kafka before any view is sent | transactional |
| `ep10/SketchContract` | the true top 10 found; every estimate in [true, true + error × views] | UndersizedSketch ❌, SizedSketch |

The truth is the test's own: every view it sent (`Truth`), with the window definitions written again on the test's
side (`Windows`). Counts come from what each part reports:
- `pg_stat_user_tables` for rows written (chunks included);
- `EXPLAIN ANALYZE` for rows read;
- counter-service's computations and written positions;
- Kafka's end offsets;
- Redis's `CMS.INFO` and `MEMORY USAGE`.

Time is a `TestClock` handed to view-ingest, counter-service and topk-service, and views carry their own `viewedAt`.
The spec files are in `contracts/` (OpenAPI and JSON Schema).

## Claims checked against primary sources

| Claim (source) | Primary source | Verdict |
|---|---|---|
| Redis can't decrement a Count-Min Sketch (no `CMS.DECRBY`), so sliding windows need Flink or custom code | [Redis 8.12 release notes](https://redis.io/docs/latest/develop/whats-new/8-12/) and [`CMS.INCRBY`](https://redis.io/docs/latest/commands/cms.incrby/): negative increments lower a count; underflow is an error | **Out of date** since 8.12 (this design runs 8.12.1). Not used: only the tumbling windows are sketched. |
| A CMS estimate is an upper bound | Cormode & Muthukrishnan, [An improved data stream summary: the count-min sketch](https://doi.org/10.1016/j.jalgor.2003.12.001) (2005): never below the true count; above it by ≤ ε‖a‖₁ with probability ≥ 1 − δ | Agrees; episode 10 asserts both sides. Redis's own `TOPK` (HeavyKeeper, not in the source) can under-count. |
| Top K from each shard, merged, is the global top K | Holds only if each item's count lives on one shard | Agrees with the source's assumption that views are keyed by video; episode 7 shows it failing otherwise. |
| Cache top K with a TTL of a couple of hours | The source's own requirement: a view counts within a minute | **Conflicts** for all-time and for any window cached before its late views arrived (episode 2). |
| Use unlogged tables to skip the WAL | [PostgreSQL: CREATE TABLE](https://www.postgresql.org/docs/current/sql-createtable.html#SQL-CREATETABLE-UNLOGGED): an unlogged table "is automatically truncated after a crash or unclean shutdown" | **Not used.** With exact counts, a crash would empty them. Since the offsets are in the same transaction, `synchronous_commit = off` would lose only a tail Kafka still holds (not built). |
| Flink sliding windows with a 1-minute slide over a month cost 43,200× | [Flink: sliding windows](https://nightlies.apache.org/flink/flink-docs-stable/docs/dev/datastream/operators/windows/#sliding-windows): an element is assigned to size / slide windows | Agrees. |
| TimescaleDB continuous aggregates as the last hour / day / month tables | [Timescale: continuous aggregates](https://docs.timescale.com/use-timescale/latest/continuous-aggregates/): materialized time buckets, refreshed incrementally; [hierarchical](https://docs.timescale.com/use-timescale/latest/continuous-aggregates/hierarchical-continuous-aggregates/) | Agrees for tumbling windows (buckets); a sliding "last 24 hours" isn't a bucket. Episode 8b. |

## Running it

```bash
# Infra only (TimescaleDB 5461, Kafka 9101, Redis 6398, Jaeger UI 16691 / OTLP 4323), then any service from the
# IDE or bootRun (each one's docker-compose support starts this project):
docker compose -f system-designs/top-k/compose.yaml up -d
./gradlew :system-designs:top-k:counter-service:bootRun

# The whole system: images first, then the app profile. The gateway is http://localhost:8900.
./gradlew -p system-designs/top-k bootBuildImage
docker compose -f system-designs/top-k/compose.yaml --profile app up -d
curl -X POST localhost:8900/v1/views -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d '{"videoId":"v1","viewerId":"u1"}'
curl 'localhost:8900/v1/views/top-k?window=all-time&k=10'

# An episode's options, per run (COUNTER_*, TOPK_*, INGEST_KEY, INGEST_REQUESTS in compose.yaml):
COUNTER_INGEST=per-view TOPK_READS=on-demand docker compose -f system-designs/top-k/compose.yaml --profile app up -d

# Contracts:
./gradlew -p system-designs/top-k build                       # everything that passes
./gradlew :system-designs:top-k:system-tests:knownBroken      # watch the twelve ❌ options fail
load-tests/top-k/measure.sh                                   # the results below
```

## Memory budget

From `docker stats`, with the whole system up (`--profile app`) after a smoke test. Apple M1 Pro (10 cores, 32 GB),
Docker Desktop with 10 CPUs and 12.7 GB:

| Container | `mem_limit` | JVM | Used |
|---|---|---|---:|
| gateway | 384m | `-Xmx128m` | 182 MiB |
| view-ingest | 384m | `-Xmx128m` | 175 MiB |
| counter-service | 640m, `cpus: 1.0` | `-Xmx320m` | 212 MiB |
| topk-service | 384m | `-Xmx128m` | 220 MiB |
| postgres (TimescaleDB) | 512m, `cpus: 1.0` | – | 109 MiB |
| kafka | 768m | `-Xmx384m` | 386 MiB |
| redis | 128m | – | 13 MiB |
| jaeger | 512m | – | 19 MiB |
| **Total** | **3.6 GB** | | **1.3 GiB** |

## A trace

Jaeger (<http://localhost:16691>) shows three kinds of trace:
- **A view:** gateway → view-ingest → `views send`. It ends at Kafka: counter-service's consumer is batched by
  design, and a flush sums thousands of views.
- **A read:** gateway → topk-service, and nothing further with the precomputed option. With on-demand or
  cache-aside, the trace continues into counter-service's `/internal/top-k`.
- **A publish:** counter-service's `task snapshotPublisher.publish` → `topk.snapshots send` → topk-service's
  `topk.snapshots process`, which writes the snapshot to Redis.

## Results

All on the machine above, with counter-service and Postgres on one CPU each (compose.yaml), from
`load-tests/top-k/measure.sh`.

### A month's top 10 (episodes 8 and 8b)

EXPLAIN ANALYZE in a scratch database with the design's migrations. Each video is viewed in about 2% of the month's
720 hours.

| videos | (video, hour) rows in the month | hour rows: rows read | ms | rollups: rows read | ms | continuous aggregates: rows read | ms |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 10,000 | 143,920 | 143,920 | 57.4 | 10 | 0.0 | 10 | 0.0 |
| 50,000 | 719,130 | 719,130 | 377.9 | 10 | 0.1 | 10 | 0.1 |
| 200,000 | 2,877,332 | 2,877,332 | 3,131.0 | 10 | 0.2 | 10 | 0.2 |

The prediction holds:
- **Hour rows** read every (video, hour) row of the month: rows grow with videos, and time a little faster than
  rows (not investigated further).
- **The rollups** read K rows at every size. At YouTube's 3.6 billion videos the left-hand column is what the
  source calls "processing hundreds of gigabytes".

### Count-Min Sketch in Redis (episode 10)

200,000 Zipf views (s = 1.0) of 50,000 videos, probability 0.001, 8-byte counters (as counter-service's), each view
followed by a `ZADD` of its estimate to a candidate set kept at 1,000. Run inside Redis. The views are drawn afresh
each run, so the recall and overestimate columns move a little between runs.

| error | width x depth | sketch bytes | true top 10 found | true top 100 found | largest overestimate (true top 1,000) | bound: error x views |
|---:|---|---:|---:|---:|---:|---:|
| 1.00% | 200 x 10 | 16,080 | 10/10 | 84/100 | 657 | 2,000 |
| 0.10% | 2,000 x 10 | 160,080 | 10/10 | 99/100 | 52 | 200 |
| 0.01% | 20,000 x 10 | 1,600,080 | 10/10 | 100/100 | 2 | 20 |

Every overestimate is far inside its bound, a third of it or less, because the bound is for the worst case over
all items. The head of a Zipf curve is far apart, so even 16 KB finds the top 10. The top 100's tail is close
together, and there the error shows. The sketch's size is set by its error and probability alone; an exact table
grows with every new video.

### Write cost (episode 4)

k6 players through the gateway (one Kafka transaction per request, episode 11; measured before the
`Idempotency-Key` became required, so no dedupe rows; `views.js` now sends a key per request, which adds one
`counted_requests` row per request per shard to the WAL, not to the rows counted here): batches of 100 views,
20 s per run, 10,000 videos chosen by Zipf popularity,
with the final layout (hour, day, month, all-time, minute and running rows: up to six rows per (video, minute)).
Rows written come from `pg_stat_user_tables`, WAL from `pg_current_wal_lsn()` (server-wide), and lag from the
consumer group (counter-service commits its positions there too, for monitoring).

| ingest | Zipf s | views/s offered | views taken | rows written / view | WAL bytes / view | lag at the end | drained in |
|---|---:|---:|---:|---:|---:|---:|---:|
| per-view | 0.8 | 1,000 | 20,100 | 5.440 | 2,227 | 4,160 | 5 s |
| per-view | 0.8 | 4,000 | 80,100 | 5.775 | 2,242 | 65,540 | 68 s |
| per-view | 0.8 | 16,000 | 320,000 | 5.932 | 2,234 | 318,700 | 360 s |
| per-view | 1.2 | 1,000 | 20,000 | 5.000 | 2,216 | 0 | 2 s |
| per-view | 1.2 | 4,000 | 80,100 | 5.486 | 2,040 | 68,975 | 72 s |
| per-view | 1.2 | 16,000 | 320,100 | 5.890 | 2,128 | 319,576 | 365 s |
| batched | 0.8 | 1,000 | 20,100 | 3.630 | 1,811 | 0 | 1 s |
| batched | 0.8 | 4,000 | 80,000 | 2.888 | 930 | 0 | 2 s |
| batched | 0.8 | 16,000 | 320,000 | 1.746 | 567 | 0 | 2 s |
| batched | 1.2 | 1,000 | 20,000 | 1.546 | 496 | 0 | 2 s |
| batched | 1.2 | 4,000 | 80,100 | 1.079 | 334 | 0 | 1 s |
| batched | 1.2 | 16,000 | 320,100 | 0.701 | 210 | 0 | 2 s |

Per-view over batched, for the same skew and rate (computed from the table above, not a new run):

| Zipf s | views/s offered | rows written / view | WAL bytes / view |
|---:|---:|---:|---:|
| 0.8 | 1,000 | 1.5× | 1.2× |
| 0.8 | 4,000 | 2.0× | 2.4× |
| 0.8 | 16,000 | 3.4× | 3.9× |
| 1.2 | 1,000 | 3.2× | 4.5× |
| 1.2 | 4,000 | 5.1× | 6.1× |
| 1.2 | 16,000 | 8.4× | 10.1× |

- **Per-view** writes five to six rows per view: one per table, except the running count's when the view's minute
  hasn't entered the rolling window yet. That's the current minute, until the next slide. Behind a backlog, views
  are read after their minute has entered, so the number rises toward six. It is a transaction per view, and one CPU sustains about 850 views a second
  (320,000 views drained in 20 + 360 s). Past that, the lag grows by the difference.
- **Batched** kept up at 16,000 views a second, with no lag at the end of any run. Its rows per view fall as the rate and the skew rise,
  as predicted (rows ≤ 6 × distinct (video, minute) per flush): more views per flush land on rows already in the
  batch. At s = 1.2 and 16,000 views/s it writes fewer rows than there are views, while per-view writes six per view.

### Reads (episode 2)

k6 readers of the all-time top 10 through the gateway. Every run starts the same way: a new topk-service (no open
connections, cold JIT) and no cached answers. Then a 5 s warm-up in which every reader connects at once, and 20 s
measured. Shard transactions are counted from `pg_stat_database`, less those of an idle 20 s (the publisher's own).

| reads | VUs | warm-up errors | warm-up p99 ms | req/s | p50 ms | p99 ms | errors | shard transactions beyond idle |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| on-demand | 8 | 0 | 127.7 | 405 | 17.4 | 63.3 | 0 | 64,937 |
| on-demand | 64 | 0 | 436.6 | 431 | 140.2 | 263.3 | 0 | 69,310 |
| on-demand | 256 | 0 | 799.8 | 472 | 517.9 | 763.4 | 0 | 77,693 |
| cache-aside | 8 | 0 | 32.7 | 2,110 | 3.0 | 10.7 | 0 | 0 |
| cache-aside | 64 | 0 | 178.1 | 2,640 | 20.1 | 86.5 | 0 | 0 |
| cache-aside | 256 | 0 | 530.3 | 1,930 | 135.4 | 236.6 | 0 | 16 |
| precomputed | 8 | 0 | 20.2 | 2,184 | 2.8 | 10.8 | 0 | 18 |
| precomputed | 64 | 0 | 126.5 | 2,885 | 18.5 | 81.9 | 0 | 0 |
| precomputed | 256 | 0 | 486.9 | 1,905 | 138.4 | 232.9 | 0 | 0 |

- **On-demand** costs 8 shard transactions per read at every concurrency (64,937 / (405 × 20) = 8.0), as predicted:
  four shards × (the slide's transaction + the top-K query). Throughput stops below 500 reads a second, with
  Postgres on one CPU.
- **Cache-aside and precomputed** cost the same in steady state: almost nothing on the shards, five to six times the
  throughput, and a p50 of 3 ms at 8 users. At 256 users both level off near 1,900 req/s: the bottleneck moves to
  the gateway and topk-service on a laptop.
- **What tells them apart is not in a steady-state sweep.** It is the rollover stampede and the late view, which
  the contracts build on purpose (episode 2).

### A burst of new connections

The first version of this sweep found 90 errors with cache-aside at 256 users and none with precomputed. They had
nothing to do with the cache.
- All were 500s from the gateway: `ConnectException: HTTP connect timed out` to topk-service, in the first second
  of a run.
- 256 readers opening connections at once overflowed topk-service's accept queue: Tomcat's `accept-count`,
  default 100.
- The kernel dropped the excess SYNs. TCP retransmits a SYN only after its initial timeout, 1 s
  ([RFC 6298](https://www.rfc-editor.org/rfc/rfc6298)). The gateway's connect timeout was then 500 ms, so it gave
  up first, and it reported an unreachable service as its own failure (500).
- Precomputed failed the same way on a cold start. Its zero was the luck of the earlier runs having left
  connections open.

Measured with the kernel's own counters (`ListenDrops` in topk-service's network namespace), one cold burst of 256
readers each:

| setting | bursts | failed requests | SYNs dropped |
|---|---:|---|---|
| connect timeout 500 ms, accept-count 100 | 8 | 19, 118, 15 and 139, in four of them | counted in 4 bursts: 139 in the one with 139 failures, 0 in the others |
| connect timeout 500 ms, accept-count 1,024 | 6 | 0 | 0 (counted in 4) |
| connect timeout 2 s, accept-count 100 | 6 | 0 | 26 and 58, in two of them |

So now:
- The connect timeouts are 2 s, longer than the retransmission: a dropped SYN costs a second instead of the request.
- topk-service's `accept-count` is 1,024, so this burst drops nothing.
- So is the gateway's: every reader connects there first.
  - k6 reaches the gateway through Docker Desktop's port forwarder, which accepts at once and then opens its own
    connection. So a dropped SYN at the gateway cost latency here, not a failed request.
  - Bursts of 256 at `accept-count` 100: SYNs dropped in 3 of 11 (43, 14 and 26). The burst with 26 had a slowest
    request of 1,190 ms, the 1 s retransmission plus the response; the warm bursts without drops stayed under 650 ms.
  - At 1,024: no drops in 8 of 8. The first of those, right after the gateway restarted, still had a 1.4 s slowest
    request (a cold start). Request time alone doesn't tell the two apart; the kernel's drop counter does.
- The gateway answers 502 or 504 when the service behind it can't be reached or is too slow
  (`UpstreamErrors`, `GatewayUpstreamTest`).

## Known limits

- **One counter-service instance.** It consumes all four partitions on one thread. More instances would share them
  through the consumer group: each flush stays per shard and the positions per partition, so this is a deployment
  change, not a code change. It is not measured here.
- **Shards are databases on one server**, to show the merge and the per-shard positions; real shards are separate
  machines.
- **Late views are counted whenever they come.** An hour's row is amended even days later (good for precision). A
  published snapshot is "final" only a minute after its window ends.
- **The sketch keeps no rolling hour,** though Redis 8.12 could now decrement one (see the claims table).
- **Deduplication is per request, within an hour.** Episode 11 skips a resent request (same key) for
  `counter.dedupe-window` (1 h). A player that sends the same view in two requests is counted twice. YouTube's view
  validation (spam, bots) is out of scope, as in the source.
  - Two copies of one request sent *at the same time* (not one after the other) could be counted on different
    shards under different copies.
  - Episode 10's sketches add every copy.
- **Snapshots hold the top 1,000;** K up to 1,000, as the requirements say.
- **Sketches made before 8-byte cells keep 4-byte cells.** counter-service creates a sketch only when its key is
  missing. An hour's, day's or month's sketch expires with its bucket, but the all-time key never expires. To move to
  8-byte cells, delete the `approx:*` keys, losing the approximate counts. Upgrades from such sketches are not
  supported.

## Built in more depth in

- `engineering-patterns/scaling-reads`: caches, precomputation, stampedes.
- `engineering-patterns/scaling-writes`: batching, offsets in the same transaction, placement by key, hot keys.
- `key-technologies/kafka`: keys and partitions, commit timing, exactly-once.
- `key-technologies/flink`: event time, watermarks, tumbling and sliding windows, the same counts in a stream
  processor.
- `key-technologies/timescaledb`: hypertables, continuous aggregates, retention by chunk.
- `key-technologies/redis`: sorted-set leaderboards, Lua scripts, ACLs.
- `system-designs/news-aggregator`: precomputed reads behind a compacted topic.

## Further reading

- Hello Interview, [Design YouTube's Top K Videos Feature](https://www.hellointerview.com/learn/system-design/problem-breakdowns/top-k)
  (Stefan Mai): the breakdown this design follows.
- G. Cormode and S. Muthukrishnan, [An improved data stream summary: the count-min sketch and its
  applications](https://doi.org/10.1016/j.jalgor.2003.12.001), Journal of Algorithms 55(1), 2005.
- Redis, [Count-min sketch](https://redis.io/docs/latest/develop/data-types/probabilistic/count-min-sketch/) and
  [Top-K](https://redis.io/docs/latest/develop/data-types/probabilistic/top-k/).
- Timescale, [Continuous aggregates](https://docs.timescale.com/use-timescale/latest/continuous-aggregates/).
- Apache Flink, [Windows](https://nightlies.apache.org/flink/flink-docs-stable/docs/dev/datastream/operators/windows/).
