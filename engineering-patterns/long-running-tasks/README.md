# Long-running tasks: accept quickly, work later

> Status: 🧪 8 episodes, build green. `knownBroken` fails in exactly eight classes
> (Sync, QueuedNoSweeper, QueuedLiveness, FixedLeaseLiveness, HeartbeatPoison, DlqDuplicate,
> IdempotentBackpressure, BoundedMixedWorkload). k6 measured once (single run, numbers in
> [Results](#results)).

## The problem

A user clicks **Export my account**. Building the export takes seconds to minutes of CPU:
here, `pages × 100 ms`, so a 40-page export costs 4 seconds. Every other request on the site
(a profile page, say) takes a few milliseconds.

If the web server builds the export inside the request:

- the caller gives up first. Load balancers and browsers time out (we use 2 s in the tests),
  but the server doesn't notice and keeps rendering;
- the user saw an error, so they click again, and the same export is built twice and the
  "your export is ready" email goes out twice;
- the export's CPU is taken from every other request on the same machine.

The pattern: **save the job, put its id on a queue, answer `202` with the job id**. A separate
pool of workers does the slow part, and the user polls `GET /jobs/{id}` (or gets a
notification). Then the rest of the module deals with what that split breaks: lost hand-offs,
dead workers, poison jobs, double clicks, bursts, and long jobs blocking short ones.

## The naive version and why it breaks

[`SyncStrategy`](src/main/java/com/engineeringwithspringboot/longrunningtasks/sync/SyncStrategy.java)
renders the export on the request thread. For a 3-second export and a client that gives up after 2 s:

| Time | Client | Server | Database |
|------|--------|--------|----------|
| t0 | `POST /exports` | starts rendering job 1 | job 1 `PROCESSING` |
| t2 | gives up (timeout), clicks again | still rendering job 1; starts job 2 | job 2 `PROCESSING` |
| t3 | | job 1 done, nobody is listening | job 1 `COMPLETED`, notification 1 |
| t4 | gives up again | | |
| t5 | | job 2 done, nobody is listening | job 2 `COMPLETED`, notification 2 |

The user never got an answer, and paid for two renders and two emails.
`SyncAcceptanceTest` shows exactly that: four failed rules (no answer within 2 s, 2 jobs,
2 renders, 2 notifications).

## See it fail

```bash
./gradlew :engineering-patterns:long-running-tasks:knownBroken   # eight classes fail, each for its episode's reason
./gradlew :engineering-patterns:long-running-tasks:test          # every fix passes
```

## The design every queued strategy shares

```
POST /exports ──► Postgres: job row (PENDING) ──► Redis: LPUSH id onto  <strategy>:<queue>:pending
     ◄── 202 {jobId}                                         │
                                                     worker: take (Lua: RPOP pending, ZADD inflight id deadline)
                                                             │
                                          Postgres: claim (PENDING → PROCESSING, attempts + 1)
                                                             │
                                          render ──► Postgres: COMPLETED + notification (one tx) ──► ZREM inflight
```

- **Postgres holds the truth** about a job: status, attempts, idempotency key, result.
  Redis only carries the id to a worker, as the lesson recommends.
- **Redis holds two keys per queue.** `pending` is a list of waiting ids. `inflight` is a sorted
  set of the ids workers hold, scored by when their lease runs out: a visibility timeout,
  like SQS's.
- **Claiming is a conditional `UPDATE`**, so a duplicate id on the queue does nothing.
  Completing is conditional too (`... WHERE status = 'PROCESSING'`), and the notification is
  sent in the same transaction, so only the first worker to finish a job notifies anyone.
- **Workers are platform threads**, one per simulated worker process. `longtasks.workers.enabled=false`
  starts a web-only instance, so the two tiers can run and scale separately.

## Episode roadmap

❌ = broken on purpose, tagged `known-broken`.

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Do it in the request | `sync` ❌ | The client gives up after 2 s and clicks again: 2 jobs, 2 renders, 2 notifications, no answer. | ✅ |
| 2 | Accept, queue, return an id | `queued-no-sweeper` ❌, `queued` | `202` in milliseconds. But "save" and "push" are writes to two systems: a crash in between leaves a `PENDING` job no worker will see. The job row doubles as an **outbox**: the [`Sweeper`](src/main/java/com/engineeringwithspringboot/longrunningtasks/queue/Sweeper.java) re-pushes `PENDING` jobs never marked `enqueued_at`. | ✅ |
| 3 | Did the worker die? | `queued` ❌, `fixed-lease` ❌, `heartbeat` | Without a lease, a dead worker's job stays `PROCESSING` forever. A lease set once hands a healthy 3 s job to **three** workers (1 s lease). A heartbeat renews a short lease while the worker lives: a dead worker's job comes back within one lease, a slow one keeps its job. | ✅ |
| 4 | Poison jobs | `heartbeat` ❌, `dlq` | A job that crashes every worker is handed out forever. Counting attempts **at claim time** (a crash never reports a failure) and burying the job as `DEAD` after 3 is a dead-letter queue. `GET /dlq`, `POST /jobs/{id}/redrive`. | ✅ |
| 5 | Three clicks | `dlq` ❌, `idempotent` | Three simultaneous clicks with one `Idempotency-Key`: three jobs without dedup, one with a unique index and `INSERT … ON CONFLICT DO NOTHING`. | ✅ |
| 6 | Black Friday | `idempotent` ❌, `bounded` | Workers stall, 10,000 exports arrive, Redis may grow 32 KB. Unbounded, Redis fills, refuses pushes **and takes**, and the queue stays stuck after the workers recover. `bounded` refuses with `503 Retry-After` above 300 waiting. | ✅ |
| 7 | 5-second and 5-hour exports | `bounded` ❌, `split-queues` | Three long exports take all three workers; short ones wait 4.4 s behind them. Fast and slow queues with their own workers: 0.84 s. A job whose size lies is stopped after 300 ms and moved to the slow queue. | ✅ |
| 8 | **Capstone: Slack's job queue** | `buffered` | Absorb the burst instead of refusing it: ids go to Kafka, and a relay moves them into Redis only while fewer than 100 wait. 10,000 accepted, 0 refused, 0 OOM, at most 100 in Redis, every job run once. | ✅ |

**Not built:** jobs that depend on other jobs (fetch → render → email). The lesson points to
chaining jobs or using an orchestrator, which [`multi-step-processes`](../multi-step-processes)
covers with checkpoints, sagas, Temporal and DBOS.

### Episode 2: the hand-off is a dual write

| Time | Web process | Postgres | Redis |
|------|-------------|----------|-------|
| t0 | `INSERT` job, commit | job 7 `PENDING`, `enqueued_at` null | |
| t1 | 💥 dies before `LPUSH` | job 7 `PENDING` | nothing |
| later | (no sweeper) | job 7 `PENDING` forever | nothing |
| t0 + 1 s | sweeper: `PENDING`, never enqueued, older than `age` → push, mark | `enqueued_at` set | `7` |

The sweeper can push an id twice (pushed, then crashed before marking it). That is harmless:
the second copy finds the job not claimable, or already held, and is dropped. This is the
transactional outbox from [`multi-step-processes`](../multi-step-processes) episode 6, with
the job table as the outbox.

### Episode 3: how long is a lease?

The queue can't tell a dead worker from a slow one. All it sees is a lease that wasn't
renewed in time. Short leases notice deaths sooner but mistake long pauses (a GC pause, a
frozen VM) for deaths; long leases delay recovery. The heartbeat strategy uses a short lease
and renews it at a third of its length. Even so, a pause longer than the lease still lets a
second worker start the job. That is why completion is conditional, and why the work itself must
be safe to repeat. A stricter fix is a fencing token (complete only `WHERE attempts = :mine`),
not built here. Without it, a worker that lost its lease can also acknowledge (or renew) the
hold of the worker that took the job over, because `ack` and `beat` act on the id, not on the holder.

### Episode 6: why the full queue stays stuck

Redis's default policy is `noeviction`: past `maxmemory` it refuses commands that may allocate
(flagged `denyoom`) and still serves the rest. Moving a job from `pending` to `inflight` is
one of them, even though it frees as much as it takes. So once the backlog fills memory, workers can't take
anything, nothing drains, and memory never frees. The test shows it: 9,198 ids filled 32 KB,
Redis refused 2,138 commands, and 30 s after the workers recovered 13 of 10,000 jobs had run.
Our take is a Lua script that starts with `#!lua`, so Redis refuses it as a whole while memory is
over the limit. Without the shebang, Redis checks only the script's first write: the take script's is
`RPOP`, which needs no memory, so the whole script would run and its `ZADD` would push memory further past
the limit ([low-memory execution](https://redis.io/docs/latest/develop/programmability/eval-intro/#execution-under-low-memory-conditions)). Idle workers check `LLEN` first (a read, always
allowed), so they don't add refusals of their own.

### Episode 8: the capstone, and an honest caveat

Slack's queue lived entirely in Redis. When a slow database let jobs pile up, Redis hit its
memory limit and locked up exactly like episode 6. Slack's fix was to put Kafka in front:
the web tier writes to Kafka, which keeps the backlog on disk, and a relay (JQRelay) moves
jobs into Redis at a pace operators control. [`KafkaRelay`](src/main/java/com/engineeringwithspringboot/longrunningtasks/buffered/KafkaRelay.java)
does the same with two differences:

- it targets a queue depth (`window`) instead of a rate, so it follows the workers by itself;
- it uses a Kafka consumer group with one listener thread, instead of a Consul lock, to have one relay per topic.

The offset is committed only after the Redis push (`ack-mode: record`), and a relay that dies in between
pushes the id twice, which is harmless (tested). The relay waits inside the listener while
Redis is full; a wait longer than `max.poll.interval.ms` (10 minutes) gets it removed from the
consumer group, and the record is delivered again. That also only causes a duplicate push.

The caveat: our job table already keeps every accepted job on disk. At this module's volumes,
the sweeper could feed Redis from Postgres at a controlled pace, with no Kafka. Slack had no
row per job: at 33,000 jobs per second, a log built for that volume is the buffer that scales.

## Contracts

| Contract | Rules (asserted on Postgres and Redis state) | Strategies |
|---|---|---|
| Acceptance (HTTP) | Answered before the 2 s client timeout; 1 job, 1 render, 1 notification per user action | sync ❌, queued, heartbeat, idempotent, bounded, split-queues, buffered |
| Handoff | A job saved before a crash, but never queued, still completes | queued-no-sweeper ❌, queued, buffered |
| Liveness | A killed worker's job completes (attempts = 2); a 3 s job under a 1 s lease is claimed once | queued ❌, fixed-lease ❌, heartbeat, idempotent, buffered |
| Poison | 30 good jobs complete; 3 poison jobs end `DEAD` after exactly 3 attempts; nothing left in Redis | heartbeat ❌, dlq, idempotent |
| Duplicate | 3 simultaneous clicks, one key: 1 job id, 1 job, 1 render, 1 notification | dlq ❌, idempotent, bounded, buffered |
| Backpressure | Burst with stalled workers: 0 Redis OOM refusals (`INFO errorstats`), every accepted job completes, refusals are `503`s | idempotent ❌, bounded |
| Mixed workload | Short exports finish within 3 s despite 3 long ones ahead; a mis-sized job moves to the slow queue | bounded ❌, split-queues |
| Burst | Same burst: 0 refused, 0 OOM, at most `window` ids in Redis, every job run exactly once; relay crash causes no double work | buffered |

Test notes: timings are scaled down (`LongRunningTasksIntegrationTest`): 1 s lease, 250 ms
heartbeat, 200 ms reaper and sweeper. The test Redis runs with `--latency-tracking no`. With
tracking on, Redis allocates a ~25 KB histogram the first time each command type runs, and
that bookkeeping would eat the overload tests' 32 KB headroom.
[`FailureInjector`](src/main/java/com/engineeringwithspringboot/longrunningtasks/demo/FailureInjector.java)
holds the demo knobs: crash after commit, crash while rendering page N, stall the workers,
crash the relay after its push. They are all keyed by account, so a test breaks only its own jobs.

## Known limits

These are real gaps that no episode is about. Each is left as it is on purpose, so the code
on screen stays about the lesson.

- **A one-page export can't be moved to the slow queue** (episode 7). The time limit is
  checked between pages, so a single slow page holds a fast worker for as long as it takes.
  Real work would check the deadline inside the page, or be split into smaller steps.
- **The sweeper ignores `bounded`'s limit** (episodes 2, 6). It re-queues jobs that were
  already accepted, and it doesn't check how many are waiting. After an outage, the queue can
  grow past `max-pending` by the number of jobs that never reached it. The bound is for
  admission, not recovery.
- **`bounded` can overshoot** by about the number of requests arriving at the same moment,
  because checking the depth and pushing the id are separate steps (episode 6).
- **No fencing token** (episode 3). A worker that lost its lease can still complete the job,
  or acknowledge and renew the lease of the worker that took it over.
- **A relay kept waiting for more than 10 minutes is removed from its consumer group**
  (episode 8). The record is delivered again, which only causes a duplicate push.
- **A stalled web request can hide a moved job from the sweeper** (episodes 2, 7). The
  request pushes the id and stalls before marking the job enqueued. Meanwhile a worker moves
  the job to the slow queue (clearing the mark) and crashes before pushing it there. When the
  request resumes, its mark makes the sweeper skip a job that is on no queue. It takes a stall
  and a crash at the same moment. The fix is to mark only while the row still names the queue
  that received the id.
- **Requests are capped, not policed.** `pages` and `pageMillis` are at most 10,000 each, so one
  export can still keep a worker busy for about 28 hours. `pageMillis` is a demo knob that lets
  tests submit a job that lies about its size; a real API would not take it from clients.

## Results

Hardware for every number below: Apple M1 Pro (10 cores, 32 GB), Docker Desktop with 10 CPUs
and 8 GB. The app ran with `bootRun` against `compose.yaml` (Postgres 18, Redis 8, Kafka
4.2.2), as **one process**: web tier and workers shared the same 10 cores. Default settings:
3 workers per queue, 100 ms per page, 10 s lease. One run each, on 2026-12-07, so treat
small differences as noise.

k6 measures the strategies each episode compares: `sync` and `queued` (requests), `idempotent`,
`bounded` and `buffered` (bursts), `bounded` and `split-queues` (mixed jobs). The other queued
strategies (`queued-no-sweeper`, `fixed-lease`, `heartbeat`, `dlq`) answer requests on the same
path as `queued`: save a row, push an id. They differ in how they handle slow jobs, crashes
and failures, which the contract tests measure, so they have no separate k6 run.

### From the contract tests

| Measurement | Before | After |
|---|---|---|
| Healthy 3 s job, 1 s lease: workers that started it (ep 3) | `fixed-lease`: 3 | `heartbeat`: 1 |
| 10,000-job burst with stalled workers, 32 KB Redis headroom (ep 6, 8) | `idempotent`: 2,138 OOM refusals, 13 jobs done 30 s after the workers recovered | `bounded`: 318 accepted, 9,682 refused, 0 OOM; `buffered`: 10,000 accepted, 0 OOM, ≤ 100 in Redis |
| Longest short-export wait behind 3 long ones (ep 7) | `bounded`: 4,373 ms | `split-queues`: 839 ms |

### Episodes 1-2: exports next to cheap requests (k6, `exports.js`)

60 s. Two 40-page exports per second (4 s of CPU each; the client gives up after 2 s and
tries once more), plus 50 profile reads per second.

| Strategy | Profile read p99 | Exports answered | Export requests timed out | Renders (Postgres) | Time to result p50 / p99 |
|---|---|---|---|---|---|
| `sync` | 3,470 ms (max 5,080; 167 reads k6 could not even start) | 0 of 120 | 240 | 240 for 120 user exports | never delivered |
| `queued` | 17.9 ms | 121 of 121 (export p99 21.8 ms) | 0 | 121 | 54 s / 102 s |

Inline, every export timed out, every timeout became a second render, and the CPU those
renders burned made a 2 ms profile read take seconds. Queued, every request was answered in
milliseconds. The cost moved to the result: three workers drain 0.75 exports a second while
2 arrive, so results came up to 102 s later. That is the eventual consistency the lesson
warns about, and the reason to add workers when the queue grows.

### Episodes 6 and 8: a burst (k6, `burst.js`)

30 s at 300 one-page exports a second (9,000; three workers drain about 30 a second, so the
backlog grows about 270 a second). The compose Redis may grow 16 KB, about 4,500 ids.

| Strategy | Accepted / refused | Export p99 | Redis OOM refusals | Last job done, after k6 stopped | Time to result p50 / p99 | Renders |
|---|---|---|---|---|---|---|
| `idempotent` | 9,000 / 0 | 40.3 ms | 1,601 | 419 s | 275 s / 416 s | 9,000 |
| `bounded` | 1,858 / 7,143 (503) | 10.9 ms | 0 | 35 s | | 1,858 |
| `buffered` | 9,000 / 0 | 39.7 ms | 0 | 286 s | 141 s / 284 s | 9,000 |

Unlike the contract test, the workers never stall here (the stall knob is test-only), so
`idempotent` did **not** lock up. It limped: every finished job frees a little memory, so
some takes succeed between the OOM refusals, and jobs whose push was refused wait for the
sweeper. It took 133 s longer than `buffered` to finish the same 9,000 jobs. The permanent
lockup needs what Slack had, and what the contract test reproduces: workers that stop
draining while jobs keep arriving. `bounded` stayed healthy by refusing 79% of the burst;
`buffered` took all of it with no refusals and no OOM.

### Episode 7: short exports among long ones (k6, `mixed.js`)

60 s. One 40-page export (4 s) every 2 s and ten 1-page exports (100 ms) a second: about
three cores of work for three workers.

| Strategy | Short exports (100 ms): p50 / p99 / max | Long exports (4 s): p50 / max |
|---|---|---|
| `bounded` (one queue, 3 workers) | 795 / 1,542 / 1,573 ms | 5 s / 5 s |
| `split-queues` (2 fast + 1 slow) | 119 / 154 / 162 ms | 33 s / 62 s |

Times are created → completed. Behind long exports on a shared queue, the short ones waited
8x their own work at the median and 15x at p99. With their own queue they waited almost
nothing. The long exports paid for it: they need two workers' worth of time and the slow
queue has one, so they queued behind each other. How to split the workers between the
queues is the trade-off, and the queue depths tell you when to change it.

### Reproduce

```bash
./gradlew :engineering-patterns:long-running-tasks:bootRun     # starts compose (Postgres, Redis, Kafka)
load-tests/long-running-tasks/measure.sh exports sync queued
load-tests/long-running-tasks/measure.sh burst idempotent bounded buffered
load-tests/long-running-tasks/measure.sh mixed bounded split-queues
```

`measure.sh` writes k6 summaries and Redis readings to `load-tests/long-running-tasks/results/`.
"Time to result" and render counts come from `export_jobs` for the run's account.

To see the two tiers apart for `exports`, run a worker-less web instance next to the
default one and point k6 at it:
`./gradlew :engineering-patterns:long-running-tasks:bootRun --args='--server.port=8081 --longtasks.workers.enabled=false'`,
then `BASE_URL=http://localhost:8081`. On one laptop both still share the same cores.

## API

| Method | Path | Notes |
|---|---|---|
| `POST` | `/exports?strategy=<key>` | Body `{"accountId": 1, "pages": 40, "pageMillis": 100}` (`pageMillis` optional, a demo knob). Header `Idempotency-Key` (episode 5+). `200` with the result (`sync`), `202` + `Location: /jobs/{id}`, or `503` + `Retry-After` (`bounded`, `split-queues`). |
| `GET` | `/jobs/{id}` | Status, attempts, queue, timestamps, result. |
| `GET` | `/dlq?strategy=<key>` | Buried (`DEAD`) jobs. |
| `POST` | `/jobs/{id}/redrive` | Back to `PENDING` with 0 attempts; the sweeper queues it. |
| `GET` | `/queues?strategy=<key>` | Ids waiting and held, per queue. |
| `GET` | `/accounts/{id}/profile` | The cheap request (one indexed query). |

## Further reading

- [Managing Long Running Tasks - Hello Interview](https://www.hellointerview.com/learn/system-design/patterns/long-running-tasks)
  and [How Slack Put Kafka in Front of Its Redis Job Queue](https://www.hellointerview.com/learn/system-design/in-the-wild/slack-job-queue)
  (paid lessons; this module follows the same progression, in its own scenario and words)
- Slack Engineering, [Scaling Slack's Job Queue](https://slack.engineering/scaling-slacks-job-queue/) (2017): the primary source for episode 8
- Redis: [key eviction and `maxmemory`](https://redis.io/docs/latest/develop/reference/eviction/),
  [`LMOVE` and the reliable-queue pattern](https://redis.io/docs/latest/commands/lmove/),
  [scripting with `EVAL` (script flags)](https://redis.io/docs/latest/develop/programmability/eval-intro/),
  [`INFO` (errorstats, memory)](https://redis.io/docs/latest/commands/info/),
  [`LATENCY HISTOGRAM`](https://redis.io/docs/latest/commands/latency-histogram/)
- Amazon SQS: [visibility timeout](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-visibility-timeout.html),
  [dead-letter queues](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-dead-letter-queues.html)
- PostgreSQL: [`INSERT … ON CONFLICT`](https://www.postgresql.org/docs/current/sql-insert.html#SQL-ON-CONFLICT),
  [`SELECT … FOR UPDATE SKIP LOCKED`](https://www.postgresql.org/docs/current/sql-select.html#SQL-FOR-UPDATE-SHARE)
- Kafka: [consumer configs (`max.poll.interval.ms`)](https://kafka.apache.org/documentation/#consumerconfigs);
  Spring for Apache Kafka: [committing offsets (`AckMode.RECORD`)](https://docs.spring.io/spring-kafka/reference/kafka/receiving-messages/message-listener-container.html#committing-offsets)
