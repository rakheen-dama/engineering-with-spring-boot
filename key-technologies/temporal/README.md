# Temporal: what a durable execution engine really does

Temporal runs long, multi-step processes (an order, a ride, a video upload) as ordinary-looking code
that survives crashes, deploys and waits of days. It writes every step's result to an event history,
and when a worker dies another one replays that history to get back to where the first one was.

Each episode below takes one property of Temporal, shows the natural way to get it wrong (❌, a test
tagged `known-broken`), and the way to get it right. The proof is always what Temporal itself reports:
the event history (`GetWorkflowExecutionHistory`), the server's description of a run
(`DescribeWorkflowExecution`: status, history length, pending activities), a task queue's backlog
(`DescribeTaskQueue`), a deployment's versions (`DescribeWorkerDeployment`), the SDK's own counters, and the rows the server keeps in its Postgres database.

## The data model

| Term | What it is | Here |
|---|---|---|
| Workflow | Deterministic code that decides what happens next. Identified by a workflow id you choose; one id has at most one open run | `order-{id}`, `ride-{id}`, `dispatcher-{city}` |
| Activity | Code that touches the outside world (payments, the database, a carrier's API). Its result is recorded; it may run more than once | charge, reserve, ship, offer |
| Event history | The append-only list of what happened to one run: started, activity scheduled/started/completed, timer started/fired, signal received... | every contract reads it |
| Workflow task | One turn of the worker's decision loop: replay new events, run the code until it blocks, send the resulting commands | 4 per three-step order (episode 1) |
| Task queue | A named queue that workers poll. Matching holds the tasks; a worker serves the queues it was told to | one per strategy, plus `transcode` |
| Timer | A durable `sleep`/`await` timeout: a row in the cluster's database, not a thread | holds (4), offers (9) |
| Signal / Query / Update | Messages into a running workflow: a signal is fire-and-forget and recorded; a query reads state and is not recorded; an update is a recorded request that returns a result, with a validator that can refuse it unrecorded | carrier webhook (5), address change (6), driver answers (9) |
| History shard | The unit the History service partitions workflows by. `shard = hash(namespace, workflow id) % N`, N fixed when the cluster is created | 16 here (episode 9) |

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | The event history | `workflow` | A three-step order is 4 workflow tasks and 3 × (scheduled, started, completed) activity events. Temporal keeps the run as one row in `executions` on one of 16 shards, and the events in `history_node` rows written per transaction. The worker is killed with `ship` in flight: a fresh worker replays, `charge` and `reserve` stay at one run each, `ship` is retried (the history records **attempt > 1**) | ✅ |
| 2 | Determinism | `wall-clock` ❌, `workflow-clock` | An apology branch decided on `Instant.now()`. After a deploy the replay sees no time pass, skips the apology, and the worker reports `WORKFLOW_TASK_FAILED_CAUSE_NON_DETERMINISTIC_ERROR` ("expected `Dispatch`, history has `Apologise`"). The workflow stays RUNNING, retrying forever. `Workflow.currentTimeMillis()` replays to the same decision; the SDK's `WorkflowReplayer` checks it offline | ✅ |
| 3 | Activities run at least once | `charge-naive` ❌, `charge-idempotent` | The charge commits, then stalls past its 2 s start-to-close timeout. Temporal retries (the history's `ActivityTaskStarted` says attempt **2**): the naive charge takes the money **twice**. A key shared by every attempt (workflow id + activity id) and `ON CONFLICT DO NOTHING` takes it once | ✅ |
| 4 | Waiting costs a database row, not a worker | `hold-in-activity` ❌, `durable-timer` | Flash-sale holds, 8 of them, on a worker with 4 activity slots. Waiting in an activity: 4 `WaitForPayment` STARTED, the other 4 holds stuck SCHEDULED (even their `Reserve`), and Matching reports a backlog. Waiting with `Workflow.await(timeout, ...)`: each hold is **one row in `timer_info_maps`**, no pending activity, backlog 0 | ✅ |
| 5 | The outside world wakes the workflow | `poll-carrier` ❌, `signal` | A parcel in transit for 5 s. Polling the carrier every second leaves **72** events in the history and keeps growing with the wait. The carrier's webhook as a signal leaves 15 however long the wait. Reading the status with a query adds no events | ✅ |
| 6 | Asking a running workflow for a change | `signal-address` ❌, `update-address` | A new delivery address after dispatch. As a signal the customer is told "accepted" and the parcel goes to the old address anyway; the history records the request. As an update, the validator refuses it, the caller gets `already dispatched to 1 Old Road`, and **nothing is written to the history** | ✅ |
| 7 | Fan-out / fan-in (the YouTube DAG) | `sequential` ❌, `parallel` | 8 segments transcoded on their own `transcode` task queue and worker pool. Each `ActivityTaskScheduled` names the workflow task that scheduled it: sequential uses **8** (ids 4, 10, ... 46), `Async.function` + `Promise.allOf` schedules all 8 from **one**, and the join keeps them in order | ✅ |
| 8 | Sticky execution | `cache-tiny` ❌, `cache-default` | 6 runs of 10 steps each. In both, the history shows every task after the first sent to the worker's STICKY queue: the server can't see a worker's cache. The SDK's own counters can: with room for one run, **58 misses / 2 hits** (each miss fetched and replayed the whole history); with the default 600, 0 misses | ✅ |
| 9 | **Capstone:** Uber dispatch, and how the cluster scales | `dispatcher-singleton` ❌, `ride-per-workflow` | Offer the ride to one driver at a time, 10 s each (a durable timer), next driver on decline or timeout; drivers answer with updates, so a late accept is refused. 16 rides through one dispatcher workflow per city sit on **1** of the 16 shards in one ever-growing history. One workflow per ride spreads them over the shards (Temporal's `executions` table), each with a ~25-event history | ✅ |
| 10 | Deploying new workflow code | `rolling-deploy` ❌, `pinned-deploy` | Release 2 adds a fraud check before reserving stock, while an order waits for dispatch. A rolling deploy (release 2's workers replace release 1's on the same queue) replays the old order on new code: `NON_DETERMINISTIC_ERROR`, "expected `FraudCheck`, history has `Reserve`". A Worker Deployment runs both releases side by side, `PINNED`: the old order finishes on v1 (reserve → send), new ones run v2. `DescribeWorkflowExecution` says `PINNED v1` / `PINNED v2`, and `DescribeWorkerDeployment` shows v1 **DRAINING** until its last order finishes, then **DRAINED**: the moment v1's workers can go | ✅ |

## Contracts

| Contract | Rules (asserted on what Temporal reports) | Strategies |
|---|---|---|
| `OrderHistoryTest` | Event types and counts of a completed order; `historyLength` equals the events; the run has an `executions` row on a shard in 1..16 and fewer `history_node` rows than events. After a worker kill, `Charge`/`Reserve` scheduled once and run once, the last `ActivityTaskStarted` has attempt > 1 | workflow |
| `DeliveryPromiseContractTest` | After a worker restart mid-run: no `WorkflowTaskFailed` events, status COMPLETED, steps apologise → dispatch → delivered. `WorkflowReplayer` replays the recorded history | wall-clock ❌, workflow-clock |
| `ChargeContractTest` | The history's only `ActivityTaskStarted` has attempt 2, and `payments` has one row for the order | charge-naive ❌, charge-idempotent |
| `HoldContractTest` | With 8 holds and 4 slots, each open hold has 1 pending timer (`timer_info_maps`) and no pending activity, and the activity backlog is 0. A paid hold ends PAID, an unpaid one RELEASED | hold-in-activity ❌, durable-timer |
| `DeliveryContractTest` | A delivery that waited 5 s has a history of ≤ 20 events. Ten queries leave `historyLength` unchanged | poll-carrier ❌, signal |
| `AddressChangeContractTest` | A change before dispatch is where the parcel goes. A change after dispatch is answered `Rejected` with the reason, and adds no `changeAddress` signal or update event | signal-address ❌, update-address |
| `TranscodeContractTest` | Renditions in segment order, all scheduled on `transcode`. All 8 `ActivityTaskScheduled` events share one `workflowTaskCompletedEventId` | sequential ❌, parallel |
| `WorkflowCacheContractTest` | Every workflow task after the first is scheduled on the STICKY queue (history), and `temporal_sticky_cache_miss` stays 0 (SDK) | cache-tiny ❌, cache-default |
| `DispatchContractTest` | d1 declines, d2 times out, d3 accepts: the ride goes to d3 and d2's late accept is refused. 16 rides: their state is on ≥ 4 distinct shards (`executions`), and no history is longer than 60 events | dispatcher-singleton ❌, ride-per-workflow |
| `DeployContractTest` | After a deploy, the in-flight order has no `WorkflowTaskFailed` events and ran reserve → send; an order started after the deploy ran fraud-check → reserve → send. Pinned only: each run's `versioning_info`, and v1's drainage going DRAINING → DRAINED | rolling-deploy ❌, pinned-deploy |
| `TemporalApplicationTests` | The test cluster runs server 1.32.3 with 16 shards on Postgres 18, like compose | — |

`./gradlew :key-technologies:temporal:knownBroken` fails in exactly these classes: `WallClockTest`,
`ChargeNaiveTest`, `HoldInActivityTest`, `PollCarrierTest`, `SignalAddressTest`, `SequentialTest`,
`CacheTinyTest`, `DispatcherSingletonTest`, `RollingDeployTest`. Some of their tests pass: every ❌ strategy
still gets the outcome right in the easy case (a hold is released, the renditions are in order, the ride is
assigned, an order started after the deploy runs the new code).
The misuse shows in what it costs, or in the case the episode is about.

## Local image fidelity

The module runs a real self-hosted cluster: `temporalio/server:1.32.3` (frontend, history, matching
and the internal worker in one process) on `postgres:18-alpine`, with 16 history shards. It is not the
dev server (`temporal server start-dev`), which `multi-step-processes` uses.

| Feature | Locally | Dev server / Temporal Cloud | How the episode stays honest |
|---|---|---|---|
| History shards | 16, set with `NUM_HISTORY_SHARDS` and fixed for the cluster's life. Temporal calls the default of 4 a development value and suggests 512 for production ([small deployment guide](https://docs.temporal.io/self-hosted-guide/small-deployment)) | The dev server hard-codes **1** shard and SQLite ([cli `devserver/server.go`](https://github.com/temporalio/cli/blob/main/internal/devserver/server.go)); on Temporal Cloud you set neither | Episode 9 needs more than one shard, which is why this module runs a self-hosted server |
| Persistence you can read | Postgres tables `executions`, `current_executions`, `history_node`, `timer_info_maps` ([schema.sql](https://github.com/temporalio/temporal/blob/main/schema/postgresql/v12/temporal/schema.sql)); the shard is `farm.Fingerprint32(namespaceID + "_" + workflowID) % N + 1` ([`common/util.go`](https://github.com/temporalio/temporal/blob/main/common/util.go)) | Cloud's persistence is not exposed | Contracts read the tables only to show *where* state lives (row counts, `shard_id`), never to decide an outcome. The schema is internal and can change between server versions |
| Postgres version | 18 runs (schema tool and server, checked here) | Temporal's docs list 13–16 as tested ([persistence](https://docs.temporal.io/temporal-service/persistence)) | `TemporalApplicationTests` pins the versions; fall back to 16 if a future schema update breaks on 18 |
| Image layout | `admin-tools` runs the schema setup once, then `server` starts; the app registers the `default` namespace | `temporalio/auto-setup` did both and is deprecated ([docker-builds](https://github.com/temporalio/docker-builds)); Temporal's compose examples moved to [samples-server](https://github.com/temporalio/samples-server/tree/main/compose) | [`temporal/setup-schema.sh`](temporal/setup-schema.sh) is our own, modelled on samples-server's |
| Single process | All four services in one container, so no network between History and Matching | Production runs each as its own fleet ([Temporal Server](https://docs.temporal.io/temporal-service/temporal-server)) | No episode depends on the services being apart; episode 9's point is shard ownership, which is the same in one process |
| Time | Real time: timers in tests are 1–10 s long | The SDK's test server can skip time (`multi-step-processes` uses it) | Tests wait for real durations, kept short |
| Worker Deployments | GA in server 1.31 ([release notes](https://github.com/temporalio/temporal/releases/tag/v1.31.0)) and stable in the Java SDK since 1.33; on by default (`system.enableDeploymentVersions`). Drainage is re-checked every **5 s** here (`matching.wv.VersionDrainageStatusRefreshInterval` and `...VisibilityGracePeriod` in [dynamicconfig.yaml](temporal/dynamicconfig.yaml)) | The defaults are 3 minutes each ([`constants.go`](https://github.com/temporalio/temporal/blob/v1.32.3/common/dynamicconfig/constants.go)), so in production DRAINED shows up minutes after the last pinned workflow closes | Episode 10 asserts the status Temporal reports, not when; only the interval is shorter |
| Update | On by default (`frontend.enableUpdateWorkflowExecution`); a rejected update is never written to the history ([message passing](https://docs.temporal.io/handling-messages)) | Same | Episode 6 asserts the missing events |
| Backlog count | `DescribeTaskQueue` with `report_stats` returns `approximate_backlog_count`; it excludes sticky queues | Same | Episode 4 reads the activity queue only |

## Things worth knowing that the episodes turned up

- A signal or update sent right after a workflow starts can reach its handler **before** the first line
  of the workflow method runs. Setting initial state there (`this.address = address`) overwrites the change.
  A `@WorkflowInit` constructor runs before any handler. Episode 6 hit this in both strategies.
- A non-deterministic workflow doesn't fail: the workflow task fails and retries for ever, and the run
  stays RUNNING. Unless `NonDeterministicException` is in `setFailWorkflowExceptionTypes`, the only sign is
  `WorkflowTaskFailed` events and worker logs.
- The history keeps only the **last** attempt's `ActivityTaskStarted`. Earlier attempts show only as its
  `attempt` field, which is how episodes 1 and 3 can tell an activity ran twice.
- The server records a task as sticky whether or not the worker still has the run cached. Cache misses
  show only in the SDK's `temporal_sticky_cache_miss` (published through Tally; production apps plug in
  Micrometer or Prometheus). `setWorkflowCacheSize(0)` does not turn the cache off: 0 means the default, 600.
- A self-hosted cluster has no `default` namespace until you register one; the dev server makes it for you.
- The Java SDK has no client API for Worker Deployments: setting the current version is raw gRPC
  (`SetWorkerDeploymentCurrentVersion`) or the CLI. A version appears as soon as one of its pollers is seen,
  but a worker's workflow and activity pollers register separately, and the server refuses a new current
  version that lacks a task queue the old one served (`FAILED_PRECONDITION: ... missing active task queues`;
  CI hit this on a slower runner). `Deployments.makeCurrent` waits until the version serves both kinds of task
  (`DescribeWorkerDeploymentVersion`), then until the routing change has reached the task queues. Versioned workers with no default behaviour and no `@WorkflowVersioningBehavior`
  fail at registration; episode 10 sets `PINNED` as the worker's default.
- A late answer to a ride whose workflow has already finished comes back as `WorkflowNotFoundException`
  ("workflow execution already completed"), not as a validator rejection. Both mean "offer not open".

## Run it

```bash
./gradlew :key-technologies:temporal:test          # every passing contract (Testcontainers, about a minute)
./gradlew :key-technologies:temporal:knownBroken   # watch the nine misuses fail
./gradlew :key-technologies:temporal:bootRun       # starts this module's compose project, then the app on :8080
```

Infrastructure is this module's own compose project, `ewsb-temporal`:

```bash
docker compose -f key-technologies/temporal/compose.yaml up -d
docker compose -f key-technologies/temporal/compose.yaml down -v
```

| Service | Image | Host port |
|---|---|---|
| `postgres` | `postgres:18-alpine` (databases `shop`, `temporal`, `temporal_visibility`) | 5448 |
| `temporal-schema` | `temporalio/admin-tools:1.32.3`, runs [setup-schema.sh](temporal/setup-schema.sh) and exits | — |
| `temporal` | `temporalio/server:1.32.3`, `NUM_HISTORY_SHARDS=16`, [dynamicconfig.yaml](temporal/dynamicconfig.yaml) | 7243 (gRPC; 7233 is the root compose's dev server) |
| `temporal-ui` | `temporalio/ui:2.60.0` | 8243 → http://localhost:8243 (8233 is the root compose's) |

Tests start the same images with Testcontainers on one Docker network: Postgres, the schema job (run to
completion), then the server. One cluster per test JVM; it takes about 20 s.

A few requests (`?strategy=` picks the bean):

```bash
curl -X POST localhost:8080/orders -H 'Content-Type: application/json' -d '{"orderId":"o1","sku":"SKU-1","amountCents":4999}'
curl localhost:8080/workflows/order-o1/history                       # event ids and types
curl localhost:8080/workflows/order-o1                               # status, historyLength, shard
curl -X POST "localhost:8080/holds/h1?strategy=durable-timer&seconds=60"
curl -X POST "localhost:8080/holds/h1/payment?strategy=durable-timer"
curl -X POST "localhost:8080/shipments/o2?strategy=update-address&address=1%20Old%20Road"
curl -X POST "localhost:8080/shipments/o2/dispatched?strategy=update-address"
curl -i -X PUT "localhost:8080/shipments/o2/address?strategy=update-address&address=2%20New%20Street"   # 409
curl -X POST "localhost:8080/rides?strategy=ride-per-workflow" -H 'Content-Type: application/json' \
     -d '{"rideId":"r1","city":"cpt","candidates":["d1","d2"],"offerFor":"PT10S"}'
curl -X POST "localhost:8080/rides/r1/answers?strategy=ride-per-workflow&city=cpt&driverId=d1&accept=true"
```

| Endpoint | Episode |
|---|---|
| `POST /orders` (JSON `orderId`, `sku`, `amountCents`) | 1 |
| `POST /promises/{orderId}?strategy=` | 2 (the deploy is in the test) |
| `POST /payments/{orderId}?strategy=&amountCents=` | 3 (the stall is a test-only hook) |
| `POST /holds/{holdId}?strategy=&seconds=`, `POST /holds/{holdId}/payment?strategy=` | 4 |
| `POST /deliveries/{orderId}?strategy=`, `POST /carrier-events/{orderId}/delivered?strategy=`, `GET /deliveries/{orderId}?strategy=` | 5 |
| `POST /shipments/{orderId}?strategy=&address=`, `PUT /shipments/{orderId}/address?strategy=&address=`, `POST .../dispatched`, `POST .../delivered` | 6 |
| `POST /videos/{videoId}/transcode?strategy=&segments=` | 7 |
| `POST /steps?strategy=&steps=`, `GET /steps/sdk-counters?strategy=` | 8 |
| `POST /rides?strategy=` (JSON `rideId`, `city`, `candidates`, `offerFor`), `POST /rides/{rideId}/answers?strategy=&city=&driverId=&accept=`, `GET /rides/settled?prefix=` | 9 |
| `POST /releases/{name}?strategy=` (launches release 1), `POST /releases/{name}/orders/{orderId}`, `POST .../orders/{orderId}/dispatched`, `POST /releases/{name}/deploy`, `GET /releases/{name}` (each version's status and drainage), `DELETE /releases/{name}` | 10 |
| `GET /workflows/{id}`, `GET /workflows/{id}/history`, `GET /task-queues/{name}/backlog?type=` | what Temporal reports, for curl and k6 |

## Results

k6 scripts are in [`load-tests/temporal`](../../load-tests/temporal): `orders.js` (1), `holds.js` (4),
`rides.js` (9). `measure.sh` runs each strategy and prints throughput and p50/p99, plus what Temporal
reported (a sample order's history and shard, the activity backlog, rides settled and the dispatcher's
history length).

Measured 2026-12-09 with `measure.sh` (30 s per rate-based run) against `bootRun` and the compose project,
on an Apple M1 Pro (10 cores, 32 GB), macOS 26.5.2, Docker Desktop 28.5.1 with 10 CPUs and 12.7 GB, JDK 25.0.1,
k6 2.4.0. App, Temporal, Postgres and k6 share the one machine. Every k6 check passed in every run.

| Run | Load | req/s | p50 ms | p99 ms | What Temporal reported |
|---|---|---|---|---|---|
| orders `workflow` | 100 order starts/s | 99.8 | 13.4 | 89.4 | a sample order: COMPLETED, 23 events, shard 16 of 16 |
| holds `hold-in-activity` ❌ | 200 holds of 60 s at once, 4 activity slots | — | 66.6 | 240.2 | activity backlog **197**: every hold beyond the slots waits for a free worker |
| holds `durable-timer` | same | — | 79.9 | 206.8 | activity backlog 0: 200 timers in the database, no worker busy |
| rides `dispatcher-singleton` ❌ | 50 ride requests/s for one city (no driver answers) | 50.0 | 8.5 | 47.1 | **604** of 1,500 rides settled when the requests stopped; the dispatcher's one history held **5,169** events. It worked off the rest over the next minute |
| rides `ride-per-workflow` | same | 50.0 | 6.4 | 37.2 | 1,499 of 1,500 settled when the requests stopped (the last was still running) |

Read with care:
- The request latencies are what the *app* takes to hand the work to Temporal (start a workflow, or
  signal-with-start), which is about the same for both strategies. The difference is what happens after:
  the holds run shows it in Matching's backlog, the rides run in how far behind the city's one dispatcher falls.
- holds.js sends its 200 requests in under a second, so its req/s is not a rate; it is left out.
- In the singleton's history every request is a signal event and every settled ride about six more
  ((5,169 − 1,500) / 604). About 7 events a ride: it passes Temporal's Continue-As-New suggestion
  (4,096 events) within 600 rides and would hit the hard limit (51,200) after roughly 7,000.

## Used in / links to the pattern modules

- **multi-step-processes**: its episodes 7–9 use Temporal (on the dev server) for the order saga:
  replay after a worker restart, `Workflow.getVersion` for changing running code, and Continue-As-New for a
  workflow that never ends. This module is the layer underneath: episode 2 is the other way to break replay,
  episode 1 is its worker restart read from the history and the database, and episode 9's singleton is the
  workflow that would need Continue-As-New (and still be stuck on one shard). Its episode 8 changes running
  code with `Workflow.getVersion` patches, so one fleet carries both code paths; episode 10 here is the other
  way: no patch, each workflow stays on the workers of the release it started on.
- **contention**: episode 3's idempotency key is contention's unique-constraint guard against a double
  write. Episode 9's singleton dispatcher is a hot row: every ride for the city serialised through one owner.
- **long-running-tasks**: episode 4 is its worker-slot lesson (a slow job holding a worker), solved by not
  holding the worker at all; episode 7's `transcode` queue is its split queues.
- **real-time-updates**: episode 5 is its poll-vs-push lesson, measured in history events instead of requests.
- **scaling-writes**: episode 9's shards are its placement: spread by a well-chosen key (one workflow id per ride).

## Known limits

- One server process: History, Matching and Frontend are not separate fleets, and there is one Postgres.
  Nothing here measures how a real cluster scales; episode 9 shows only where state lands.
- The contracts read Temporal's internal tables. They are not an API and may change in a server upgrade.
- Episode 3's stall is a `Thread.sleep` in a test-only hook (`StallFirstCharge`), not in production code.
- Episode 5's test sleeps 5 s on the test's own clock to simulate the parcel in transit.
- The singleton dispatcher in episode 9 never ends; tests terminate it. A real one would also need
  Continue-As-New before Temporal's history limit (51,200 events by default) terminates it.
- No mTLS, auth or archival on the cluster; it is a local teaching cluster.
- Episode 10's two releases run in one app process, each as its own `WorkerFactory`. Releases are kept in
  memory by the controller (`/releases/{name}`), so restarting the app forgets them; their workflows don't.
- Not built: Nexus (calling another team's namespace through an endpoint). It needs no extra infrastructure
  on server 1.32 and would be the next episode.

## Further reading

- [Hello Interview: Temporal deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/temporal)
  — the lesson this module was planned from (paid study material; nothing here is copied from it).
- Temporal docs: [workflow definitions and determinism](https://docs.temporal.io/workflow-definition#deterministic-constraints),
  [activity idempotency](https://docs.temporal.io/activity-definition),
  [message passing: signals, queries, updates](https://docs.temporal.io/handling-messages),
  [Java message passing and `@WorkflowInit`](https://docs.temporal.io/develop/java/workflows/message-passing),
  [Continue-As-New and history limits](https://docs.temporal.io/develop/java/workflows/continue-as-new),
  [Worker Versioning](https://docs.temporal.io/production-deployment/worker-deployments/worker-versioning),
  [self-hosted deployment](https://docs.temporal.io/self-hosted-guide/small-deployment),
  [persistence](https://docs.temporal.io/temporal-service/persistence),
  [Temporal Server services](https://docs.temporal.io/temporal-service/temporal-server).
- Source: [temporalio/temporal](https://github.com/temporalio/temporal) (schema, shard mapping),
  [temporalio/sdk-java](https://github.com/temporalio/sdk-java) (`WorkerFactoryOptions`, `MetricsType`).
