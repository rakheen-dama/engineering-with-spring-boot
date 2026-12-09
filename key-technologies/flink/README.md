# Flink: what a stateful stream processor really does

Apache Flink runs a dataflow graph (sources, operators, sinks) over unbounded streams, and keeps each
operator's state for you: partitioned by key, stored in a state backend, and snapshotted with the source
offsets in checkpoints. That is what lets a job count, join and detect patterns by **event time** and come
back from a crash as if nothing had happened, which is hard to get right in a hand-written Kafka consumer.

Each episode below takes one property of Flink, shows the natural way to get it wrong (❌, a test tagged
`known-broken`), and the way to get it right. The proof is always what Flink itself reports through its REST
API (the one the dashboard uses): checkpoint statistics (`state_size`, the checkpoint a job restored),
`numRestarts`, per-subtask `numRecordsIn`, the window operator's `currentInputWatermark` and
`numLateRecordsDropped`, RocksDB's `estimate-num-keys` per state, plus Kafka (end offsets, consumer lag,
`read_committed` vs `read_uncommitted`) and the rows the sinks left in Postgres.

## The data model

| Term | What it is | Here |
|---|---|---|
| Dataflow graph | A directed graph: sources → operators → sinks, joined by streams | every job; `GET /jobs/{id}` lists its vertices |
| Source / sink | Where records enter / leave the graph | Kafka `clicks` topic in; Postgres `window_counts` or a Kafka topic out |
| Stream | An unbounded sequence of records between two operators (no offsets, no persistence of its own) | `DataStream<Click>` |
| Operator, subtask | A transformation, run as `parallelism` parallel subtasks; chained operators share a vertex | `count per user -> postgres: Writer` |
| `keyBy` | Repartitions the stream so every record with one key reaches the same subtask, which owns that key's state | by user (1–7), by click id (6), by ad (8), by account and card (9) |
| Keyed state | `ValueState`, `ListState`, ... scoped to the current key, kept by the state backend | a running count (2), `seen` click ids (6) |
| State backend | Where state lives: JVM heap, or RocksDB on local disk (larger than memory) | RocksDB, incremental checkpoints |
| Event time / watermark | Time from the record itself; a watermark W says "nothing older than W is still coming" | `Click.eventTime`; bounded out-of-orderness, 10 s |
| Window | Groups a keyed stream by time: tumbling, sliding, session, global | 5-minute tumbling counts; sessions with a 10-minute gap (5b); 30-minute sliding velocity (9) |
| Broadcast state | State every parallel subtask holds the same copy of, written only from a broadcast stream | the fraud rule (9b) |
| Checkpoint | A consistent snapshot of every operator's state plus the source offsets, taken with barriers that flow through the graph (Chandy-Lamport style) | `POST /jobs/{id}/checkpoint`; restored after a crash |
| Savepoint | A checkpoint you trigger to stop, upgrade or rescale a job, and start a new one from | episode 8 |
| JobManager / TaskManager / slot | The coordinator, the workers, and a worker's unit of parallelism | an embedded MiniCluster: 1 JobManager, 2 TaskManagers × 4 slots |

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Dataflow graph: clicks per user per 5 minutes | `tumbling` | Kafka → `keyBy(user)` → tumbling event-time window → `AggregateFunction` → Postgres upsert. Flink reports two vertices (`Source: clicks`, `count per user -> postgres: Writer`) and the window vertex's `numRecordsIn` equals every record produced | ✅ |
| 2 | State Flink can see | `field-state` ❌, `keyed-state` | A running total per user. Checkpoint, 6 more clicks, every TaskManager killed, Flink restores the checkpoint (it reports which). A `HashMap` field comes back empty: alice ends at **5** instead of 10, and Flink reports **0 keys** in state `count` (the state does not exist for it). `ValueState` comes back with the checkpoint: 10 | ✅ |
| 3 | Event time vs processing time | `processing-time` ❌, `event-time` | A backlog from hours ago waits in Kafka; the job starts. Processing-time windows put all 7 of alice's clicks into **one window: the moment they were read**; event-time windows rebuild the three it happened in, and the window operator's watermark follows the clicks' timestamps | ✅ |
| 4 | Watermarks, late data, idle partitions | `monotonous` ❌, `bounded`, `bounded-late-output`, `idleness` | Clicks a few seconds out of order around 10:05: monotonous watermarks close 10:00 early and Flink drops **3** (`numLateRecordsDropped`), counting 1 of 4. A 10 s bound counts all. Stragglers after the window closed: `bounded` drops **2**; `bounded-late-output` updates the window (allowed lateness 1 min) and sends the later one to `late_clicks`. One quiet partition: `bounded` reports its watermark at **`Long.MIN_VALUE`** and no window ever fires; `idleness` (2 s) closes them | ✅ |
| 5 | What a window keeps | `process-window` ❌, `aggregate` | 20 users, an open window. A `ProcessWindowFunction` buffers every click: window state in the checkpoint goes from **151 KB at 2,000 clicks to 1.03 MB at 20,000**. An `AggregateFunction` keeps one number per user: under 2× | ✅ |
| 5b | Session windows | `fixed-sessions` ❌, `session-gap` | Clicks per visit, a visit ending after 10 minutes without a click. Fixed 30-minute windows cut alice's 10:25–10:35 visit at 10:30 and merge its second half with her 10:50 return (**3 + 5** clicks); `EventTimeSessionWindows.withGap(10 min)` counts the two visits as **6 and 2**, the first ending at 10:45 (10 minutes after its last click) | ✅ |
| 6 | State growth | `dedup-forever` ❌, `dedup-expiring` | An hour of clicks (6,000, every tenth sent twice). Both drop the duplicates. Remembering every id leaves **6,002** keys in RocksDB (`estimate-num-keys` of state `seen`); an event-time timer that clears each id 10 minutes later keeps under 2,000 | ✅ |
| 7 | End-to-end exactly-once | `increment-sink` ❌, `upsert-sink`, `kafka-2pc` | Checkpoint after window 1; window 2 reaches the sink; every TaskManager dies; Flink restores and replays window 2. `clicks = clicks + n` leaves alice's 10:05 window at **8** instead of 4; `clicks = excluded.clicks` at 4. A transactional Kafka sink shows nothing to `read_committed` until a checkpoint commits, then each window exactly once (5 records), while `read_uncommitted` also sees the aborted attempt (6) | ✅ |
| 8 | Scaling: rescale and hot keys | `restart-fresh` ❌, `savepoint-rescale`; `hot-key` ❌, `salted` | 2 → 4 subtasks while a window is open: cancelling and starting fresh resumes from the committed Kafka offsets with empty state, every user ends at **1** click instead of 3; stop-with-savepoint and restore keeps all 3 (Flink reports the restored savepoint and parallelism 4). A viral ad with 90% of the clicks: per-subtask `numRecordsIn` **3,850 / 50 / 54 / 50**; salting the key and adding a second stage spreads it, under half on any subtask | ✅ |
| 9 | **Capstone:** fraud detection | `velocity-tumbling` ❌, `velocity-sliding` | One job: transactions joined with account owners (`connect`), "3 payments over $1000 within 30 minutes" over a window, "a tiny payment then a large one within 5 minutes" with CEP, alerts de-duplicated and written to Kafka exactly once. Payments at 10:28, 10:31, 10:33 straddle 10:30: tumbling windows **never raise the velocity alert**; sliding windows (30 min every 5) raise exactly one. Both raise exactly one pattern alert | ✅ |
| 9b | Fraud rules that change while the job runs | `rules-connect` ❌, `rules-broadcast` | The "large payment" threshold becomes a rule on a `rules` topic; the team lowers it from $1000 to $500. Two accounts, handled by different subtasks, each pay $700 three times. A plain `connect` delivers the rule to one subtask (Flink: per-subtask `numRecordsIn` **[1, 0]**), so only one account's alert appears. `broadcast()` puts it in broadcast state on every subtask: both alerts | ✅ |

## Contracts

| Contract | Rules (asserted on what Flink, Kafka and Postgres report) | Strategies |
|---|---|---|
| `ClickCountContractTest` | Counts per user and window equal the clicks sent; the job graph has the source and the window-to-sink chain; the window vertex's `numRecordsIn` equals records produced | tumbling |
| `CrashRecoveryContractTest` | After killing every TaskManager, Flink reports the restored checkpoint is the test's, running totals are exact, and RocksDB holds keys for state `count` | field-state ❌, keyed-state |
| `BacklogReplayContractTest` | A backlog started after the fact lands in the windows its clicks happened in; the window operator's watermark is past the backlog | processing-time ❌, event-time |
| `OutOfOrderContractTest` | Clicks a few seconds out of order are all counted; `numLateRecordsDropped` is 0 | monotonous ❌, bounded, bounded-late-output |
| `StragglerContractTest` | A click 1 s after its window closed is counted; one 90 s after is in `late_clicks`; nothing vanishes | bounded ❌, bounded-late-output |
| `IdlePartitionContractTest` | With all traffic on one of two partitions, windows still fire | bounded ❌, idleness |
| `WindowStateContractTest` | Window state (checkpoint `state_size` of the window vertex) after 20,000 clicks is under twice the size after 2,000 | process-window ❌, aggregate |
| `SessionContractTest` | Clicks per session equal each visit's clicks (key@session start); alice's first session ends 10 minutes after her last click | fixed-sessions ❌, session-gap |
| `DedupStateContractTest` | Duplicates do not count; RocksDB's `estimate-num-keys` for `seen` is positive and under a third of the ids seen | dedup-forever ❌, dedup-expiring |
| `PostgresReplayContractTest` | After a crash and replay, `window_counts` holds each window's true count | increment-sink ❌, upsert-sink |
| `KafkaTransactionContractTest` | Nothing visible to `read_committed` before the checkpoint; afterwards each window exactly once; `read_uncommitted` has one record more (the aborted attempt) | kafka-2pc |
| `RescaleContractTest` | Going from 2 to 4 subtasks with a window open, the window's counts are whole; Flink reports parallelism 4 | restart-fresh ❌, savepoint-rescale |
| `HotKeyContractTest` | Counts per ad are right; no `count per ad` subtask receives half the records or more | hot-key ❌, salted |
| `FraudContractTest` | `read_committed` sees exactly one velocity alert for Ada and one pattern alert for Grace, with the owners from the accounts topic | velocity-tumbling ❌, velocity-sliding |
| `RulesContractTest` | After the threshold drops to $500, both accounts' three $700 payments raise a velocity alert (the accounts are picked so their keys land on different subtasks) | rules-connect ❌, rules-broadcast |

`./gradlew :key-technologies:flink:knownBroken` fails in exactly these thirteen classes: `FieldStateTest`,
`ProcessingTimeTest`, `MonotonousOutOfOrderTest`, `BoundedStragglerTest`, `BoundedIdlePartitionTest`,
`ProcessWindowTest`, `FixedSessionsTest`, `DedupForeverTest`, `IncrementSinkTest`, `RestartFreshTest`,
`HotKeyTest`, `VelocityTumblingTest`, `RulesConnectTest`. (`bounded` is right for out-of-order clicks and wrong for stragglers and quiet
partitions, so it has one passing subclass and two known-broken ones.)

## Local fidelity: an embedded MiniCluster

Flink is open source, so nothing here is an emulator. The app starts a `MiniCluster`: the real JobManager,
TaskManagers, scheduler, checkpoint coordinator and REST API, all in the app's JVM. Jobs are dataflow graphs
submitted to it, as `flink run` submits them to a cluster.

| Feature | Locally | A production cluster | How the episodes stay honest |
|---|---|---|---|
| Losing a TaskManager | `MiniCluster.terminateTaskManager(i)` closes it; the JobManager sees it go at once | A dead machine is noticed when heartbeats stop (`heartbeat.timeout`, 50 s by default, [config](https://nightlies.apache.org/flink/flink-docs-stable/docs/deployment/config/)) | Recovery is the same: the whole job restarts from the latest completed checkpoint ([checkpointing](https://nightlies.apache.org/flink/flink-docs-stable/docs/dev/datastream/fault-tolerance/checkpointing/)). Only the detection delay differs |
| Checkpoint storage | Local `file://` under `build/flink` | S3, GCS, HDFS | Same `filesystem` checkpoint storage code path ([checkpoint storage](https://nightlies.apache.org/flink/flink-docs-stable/docs/ops/state/checkpoints/)) |
| State backend | RocksDB (FRocksDB 8.10, native) on macOS arm64 / Linux | RocksDB or heap ([state backends](https://nightlies.apache.org/flink/flink-docs-stable/docs/ops/state/state_backends/)) | Contracts read RocksDB's own `estimate-num-keys` ([RocksDB native metrics](https://nightlies.apache.org/flink/flink-docs-stable/docs/deployment/config/#rocksdb-native-metrics)) |
| JobManager HA | One JobManager, no leader election | Standby JobManagers, leader elected through ZooKeeper or Kubernetes ([HA](https://nightlies.apache.org/flink/flink-docs-stable/docs/deployment/ha/overview/)) | Not demonstrated; the ZooKeeper module is the place for leader election |
| Network between subtasks | Subtasks on different TaskManagers still talk through Flink's Netty shuffle, on localhost | Across machines | No episode depends on network behaviour |
| Java | Java 25 (the repo's toolchain). Flink 2.x supports 17 (default) and 21 ([Java compatibility](https://nightlies.apache.org/flink/flink-docs-stable/docs/deployment/java_compatibility/)) | Java 17/21 images | Every contract passes on 25; RocksDB needs `--enable-native-access=ALL-UNNAMED` (set in `build.gradle.kts`) to load without a warning |
| Kafka exactly-once sink | `flink-connector-kafka` 5.1.0-2.3 with **kafka-clients 4.2.0**, pinned for this module | Same constraint | The connector's transactional producer calls Kafka internals that changed after 4.2: on Boot's 4.4.0 it fails with `NoSuchMethodError: TransactionalRequestResult.await()` (checked in a spike before the module started) |
| Processing time | The machine's clock | The machine's clock | Episode 3's ❌ windows by it (its test uses 5-second windows and asserts which window each click landed in), and episode 4's `idleness` marks a partition idle after 2 s of wall-clock silence (its test waits up to 30 s for the windows) |

Sources for the concepts: [Flink architecture](https://nightlies.apache.org/flink/flink-docs-stable/docs/concepts/flink-architecture/),
[timely stream processing](https://nightlies.apache.org/flink/flink-docs-stable/docs/concepts/time/),
[generating watermarks](https://nightlies.apache.org/flink/flink-docs-stable/docs/dev/datastream/event-time/generating_watermarks/),
[windows and allowed lateness](https://nightlies.apache.org/flink/flink-docs-stable/docs/dev/datastream/operators/windows/),
[working with state](https://nightlies.apache.org/flink/flink-docs-stable/docs/dev/datastream/fault-tolerance/state/),
[savepoints](https://nightlies.apache.org/flink/flink-docs-stable/docs/ops/state/savepoints/),
[metrics](https://nightlies.apache.org/flink/flink-docs-stable/docs/ops/metrics/),
[REST API](https://nightlies.apache.org/flink/flink-docs-stable/docs/ops/rest_api/),
[Kafka connector](https://nightlies.apache.org/flink/flink-docs-stable/docs/connectors/datastream/kafka/),
[CEP](https://nightlies.apache.org/flink/flink-docs-stable/docs/libs/cep/).

## Things worth knowing that the episodes turned up

- **Flink can start a checkpoint you did not ask for.** The first periodic checkpoint is scheduled at a random
  point between the minimum pause and the interval, and the scheduler restarts after the minimum pause. With a
  1-hour interval and the default pause of 0, a checkpoint can still come within seconds. The tests set the
  minimum pause equal to the interval, so "1 hour" really means "only when the test triggers one".
- **"0 bytes of state" is not what you see.** With RocksDB, the checkpoint of an operator that registered no
  state still holds RocksDB's own files (about 35 KB here). What shows the difference is per-state: the
  `count` state's key metric exists for `keyed-state` and not at all for `field-state`.
- **RocksDB's `estimate-num-keys` reads SST files.** Keys still in the memtable are not counted, so the
  estimate is 0 until something flushes. A checkpoint flushes, so episode 6 checkpoints every 10 minutes of event time, as a running job would.
- **A bounded watermark is newest timestamp − bound − 1 ms.** A window ending at 10:05 needs a click at
  10:05:10.001 to fire.
- **Every partition must move event time.** The watermark is the minimum over all source partitions, and in a
  two-input operator over both inputs. Episode 4 shows one quiet partition stopping every window; episode 9's
  accounts topic (reference data, not events) has to declare the maximum watermark, or it would do the same to
  the join.
- **A transactional sink commits just after the checkpoint.** The checkpoint completes, then Flink notifies the
  sink, then it commits: a `read_committed` reader polls for a moment. On recovery the committer re-commits
  the restored checkpoint's transaction; when that transaction was already committed it logs
  `ProducerFencedException` (and warns of possible data loss), but nothing is lost.
- **A Kafka sink stamps records with their event time, and Kafka's retention reads that stamp.** The tests
  first used event time from 8 days back. Window results then vanished from the output topic now and then,
  committed or not: a commit marker stamped "now" rolled the segment (its timestamps spanned more than
  `segment.ms`, 7 days), and the next retention check deleted it, its newest record being older than
  `retention.ms` (7 days). `kafka-dump-log.sh` showed the `.deleted` segment and the log start offset moved
  past window 1. Replaying old data into Kafka meets the same rule: set the topic's
  `message.timestamp.type=LogAppendTime`, or a retention longer than the oldest event time, on purpose
  ([topic configs](https://kafka.apache.org/documentation/#topicconfigs)). The tests now start event time three hours ago.
- **Kafka transactions need the broker to reach itself.** Transaction verification goes over the inter-broker
  listener; a single-listener broker that advertises a host port it cannot reach from inside the container
  rejects transactional writes (`NOT_ENOUGH_REPLICAS ... NETWORK_EXCEPTION`). `compose.yaml` listens on 9095
  inside the container too.
- **`connect` is not broadcast.** A connected stream is partitioned like any other, so a rule record lands on
  one subtask. A plain `connect` with a rules topic of one partition looks fine in a test with one account;
  with two accounts on different subtasks, one never sees the rule (episode 9b). The rules source, like the
  accounts source, declares the maximum watermark so it does not hold event time back.
- **The REST API caches.** Checkpoint statistics and the job graph are cached for seconds by default, and
  metrics are fetched every 10 s. The cluster here shortens all three; contracts still await Flink's numbers
  rather than reading them once.

## Run it

```bash
./gradlew :key-technologies:flink:test          # every passing contract (Testcontainers: Kafka, Postgres)
./gradlew :key-technologies:flink:knownBroken   # watch the thirteen misuses fail
./gradlew :key-technologies:flink:bootRun       # starts this module's compose project, then the app on :8080
```

The Flink dashboard runs inside the app: [http://localhost:8081](http://localhost:8081). Its REST API has no
authentication, so it listens on 127.0.0.1 only and jar upload is switched off (`web.submit.enable: false`):
jobs are submitted by the app. The app itself (`:8080`, which can crash and cancel jobs) also listens on 127.0.0.1 only.
Infrastructure is this module's own compose project, `ewsb-flink`:

```bash
docker compose -f key-technologies/flink/compose.yaml up -d
docker compose -f key-technologies/flink/compose.yaml down -v
```

| Service | Image | Host port |
|---|---|---|
| `kafka` | `apache/kafka:4.2.2` | 9095 (9092 is the root compose's) |
| `postgres` | `postgres:18-alpine` | 5444 (5432 is the root compose's, 5442 elasticsearch's, 5443 kafka's) |
| Flink (in the app) | MiniCluster, Flink 2.3.1 | 8081 (dashboard and REST API) |

Tests use Testcontainers with the same images, and the same MiniCluster on a random port. Checkpoints in tests
happen only when a test triggers one (`ewsb.flink.checkpoint-interval=1h`); under `bootRun` every 10 s.

A few requests (`?strategy=` picks the bean):

```bash
curl -X POST "localhost:8080/jobs?strategy=tumbling"                          # {"jobId":..., "run":...}
T=$(( $(date +%s) / 3600 * 3600 * 1000 - 3600000 ))                           # an hour ago, on the hour
curl -X POST localhost:8080/clicks -H 'Content-Type: application/json' \
  -d "[{\"clickId\":\"c1\",\"userId\":\"alice\",\"adId\":\"ad-1\",\"eventTime\":$((T + 60000))}]"
# The window closes only when event time moves past it on every partition: send later clicks from
# a few users (their keys spread over both partitions).
for u in t1 t2 t3 t4; do
  curl -s -X POST localhost:8080/clicks -H 'Content-Type: application/json' \
    -d "[{\"clickId\":\"tick-$u\",\"userId\":\"~$u\",\"adId\":\"~\",\"eventTime\":$((T + 600000))}]"
done
curl "localhost:8080/counts?run=<run>"                                        # alice: 1 click in the first window
curl "localhost:8080/jobs/<jobId>"                                            # vertices, checkpoints, restarts
curl -X POST "localhost:8080/jobs/<jobId>/checkpoint"
curl -X POST localhost:8080/cluster/crash                                     # kill every TaskManager
curl -X POST "localhost:8080/jobs/<jobId>/rescale?strategy=savepoint-rescale&parallelism=4"
curl -X POST "localhost:8080/fraud/jobs?strategy=velocity-sliding"          # {"jobId":..., "alerts": "<its own topic>"}
```

| Endpoint | Episode |
|---|---|
| `POST /clicks?topic=` (JSON array of clicks), `GET /counts?run=` | all click episodes |
| `POST /jobs?strategy=&topic=`, `GET /jobs/{id}`, `POST /jobs/{id}/checkpoint`, `DELETE /jobs/{id}` | 1–8, 5b |
| `POST /cluster/crash` | 2, 7 |
| `POST /jobs/{id}/rescale?strategy=&parallelism=` | 8 |
| `POST /fraud/jobs?strategy=`, `POST /fraud/transactions`, `POST /fraud/accounts` (each run writes its own alerts topic, named in the response; read it with `--isolation-level read_committed`) | 9 |
| `POST /fraud/rules` (`{"largePayment": 500}`), with `POST /fraud/jobs?strategy=rules-broadcast` | 9b |

## Results

The k6 script is in [`load-tests/flink`](../../load-tests/flink): `ingest.js` posts batches of clicks;
`measure.sh` starts one job per strategy on a fresh topic, runs the ingest, waits until Flink's source has
read every click, checkpoints, and prints what Flink reports (records, checkpoint state and duration, the
busiest window subtask). Event time runs `SPEED` times faster than the clock (60 by default: a 30 s run covers
30 minutes), so 5-minute windows close and episode 6's 10-minute dedup timers fire during a run. The state
column is the checkpoint's `state_size` for the whole job (it includes source offsets and RocksDB's own files).

Measured 2026-12-09 with `measure.sh` (30 s per strategy, 2,000 clicks/s, `SPEED=60`) against `bootRun` and the
compose project, jobs at parallelism 2, on an Apple M1 Pro (10 cores, 32 GB), macOS 26.5.2, Docker Desktop with
10 CPUs and 12.7 GB, JDK 25.0.1, k6 2.4.0. App, Flink, Kafka, Postgres and k6 share the one machine. Every k6
check passed; "busiest subtask" is the share of records into the first `count per ...` / `dedup` vertex.

| Run | clicks/s | p99 ms (ingest) | records read by Flink | job state KB (checkpoint) | checkpointed KB | checkpoint ms | busiest subtask |
|---|---|---|---|---|---|---|---|
| `tumbling` | 2,000 | 15.3 | 60,000 | 102 | 47 | 28 | 51% |
| `process-window` ❌ | 2,000 | 19.6 | 60,000 | **243** | 49 | 41 | 51% |
| `aggregate` | 2,000 | 14.9 | 60,000 | 102 | 47 | 40 | 51% |
| `dedup-forever` ❌ (10% duplicates) | 2,204 | 20.7 | 66,129 | 808 | 92 | 62 | 50% |
| `dedup-expiring` (10% duplicates) | 2,203 | 21.8 | 66,091 | **2,859** | 93 | 71 | 50% |
| `hot-key` ❌ (90% one ad) | 1,997 | **342.0** | 59,900 | 65 | 47 | 26 | **95%** |
| `salted` (90% one ad) | 2,002 | 15.8 | 60,050 | 190 | 95 | 61 | 67% |
| `kafka-2pc` | 2,002 | 14.4 | 60,050 | 104 | 48 | 38 | 51% |

Read with care:
- `process-window` holds every click of the open windows: 2.4× the state of `aggregate` after 30 s. The gap
  grows with traffic per window (episode 5's contract: 151 KB → 1.03 MB).
- `dedup-expiring` is **bigger** than `dedup-forever` over this run: it also stores one timer per id, and RocksDB
  keeps cleared entries as tombstones until compaction rewrites the files. Its win is the live key count
  (episode 6's contract reads RocksDB's `estimate-num-keys`), which over a 30-minute run has not yet turned into
  fewer bytes. Not measured over a longer run.
- `salted` spreads the viral ad's 16 salted keys over the two subtasks by key-group hash: 67/33 here, against
  95/5 for `hot-key`. More salts, or more subtasks (the contract runs at 4), even it out further.
- The hot-key run's ingest p99 (342 ms, and k6 dropped 3 of 1,200 batches) is the app's `POST /clicks`, not
  Flink. With everything on one machine, the one saturated subtask competes with the app for CPU; this was not
  investigated further.

## Used in / links to the pattern modules

- **scaling-writes**: episode 1 is its live aggregation (episode 9) with the state, windows and checkpoints
  handled by Flink; episode 7's `kafka-2pc` is its `live-exactly-once` (9b) transactional processor, with
  the transaction tied to Flink's checkpoint; episode 8's salting is its hot-split.
- **multi-step-processes**: episode 2 is its checkpointed state, and episode 7's upsert its idempotent step:
  a replay must not double the effect.
- **real-time-updates**: episode 3's processing-time window is the right tool for a live "what is arriving
  now" dashboard, and the wrong one for counts by when things happened.
- **long-running-tasks / redis**: episode 6's expiring dedup is the same bounded-memory idea as an
  idempotency key with a TTL; redis episode 6's fixed vs sliding windows return in episode 9.
- **key-technologies/elasticsearch**: episode 7's idempotent sink is the external-version write of its episode 9.

## Known limits

- The Postgres sink writes each record as it arrives, one statement, autocommit. A production JDBC sink batches;
  the replay behaviour, which is the lesson, is the same.
- Episode 9's enrichment does not wait for an account: a transaction that arrives first gets owner "unknown".
  Holding it back would emit it later with the account record's timestamp, behind the watermark, where the
  windows drop it; waiting correctly needs event-time timers, which is beyond this episode.
- Episode 9b has one rule (the large-payment threshold), kept under one broadcast-state key; a real rules
  engine keys rules by id and evaluates each. `rules-connect` keeps its threshold in a field, which a restart
  also loses (episode 2); the episode is about delivery, not that.
- Episodes 5b and 9b are not in the k6 measurements; their contracts are the proof.
- Episode 9 raises at most one velocity alert per account per hour (the alert id is the account's), so a
  second burst within the hour is not reported again.
- Episode 6's dedup forgets an id after 10 minutes of event time: a retry later than that counts twice.
- The contract tests kill every TaskManager at once. With one `keyBy` the whole job is one failover region, so
  losing one TaskManager restarts the same set of tasks.
- No JobManager high availability (see fidelity).
- Episode 3's ❌ test waits for a 5-second processing-time window; the known-broken run takes a few minutes in
  all because the ❌ contracts wait out their timeouts.

## Further reading

- [Hello Interview: Flink deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/flink)
  — the lesson this module was planned from (paid study material; nothing here is copied from it).
- Carbone et al., [Lightweight Asynchronous Snapshots for Distributed Dataflows](https://arxiv.org/abs/1506.08603)
  (2015) — Flink's checkpoint algorithm, after Chandy and Lamport.
- Carbone et al., [State Management in Apache Flink](https://www.vldb.org/pvldb/vol10/p1718-carbone.pdf)
  (VLDB 2017) — key groups, rescaling and incremental checkpoints.
- Tyler Akidau et al., [The Dataflow Model](https://research.google/pubs/the-dataflow-model-a-practical-approach-to-balancing-correctness-latency-and-cost-in-massive-scale-unbounded-out-of-order-data-processing/)
  (VLDB 2015) — event time, watermarks and lateness.
- The Flink documentation pages linked in the fidelity section.
