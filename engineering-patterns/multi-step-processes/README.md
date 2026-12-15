# Multi-step processes: an order that has to survive crashes

> Status: 🧪 11 episodes written, build green. `knownBroken` fails in exactly eight
> classes (see [Contracts](#contracts)). Measured with k6 on one laptop; see [Results](#results).

## The problem

Placing an order is five jobs, and four of them belong to someone else:

1. **charge** the card (payment gateway)
2. **reserve** the stock (warehouse system)
3. **buy a shipping label** (courier API)
4. *(some orders)* **wait for a warehouse worker to pick the item**, which can take hours
5. **send the confirmation email** (email provider)

Each call can fail, time out, or succeed without us hearing the answer. Our own
process can crash, or be redeployed, between any two lines. A step can fail for
good (out of stock), and then the steps that already happened have to be undone.
There is no transaction that spans the card network, the courier and our database,
so "all or nothing" isn't available. What we can get is "everything that happened
can be finished or undone".

This module runs the same order through nine implementations, from a plain
function to a durable workflow engine, and lets each one fail in front of you.

## The naive version

[`NaiveStrategy`](src/main/java/com/engineeringwithspringboot/multistep/naive/NaiveStrategy.java)
calls the five steps in order inside the HTTP request, with a `try/catch` around them.

### Why it breaks

| Time | Request thread | Outside world | Our database |
|------|----------------|---------------|--------------|
| t0 | `POST /orders` | | order `IN_PROGRESS` |
| t1 | `gateway.charge(...)` | card charged €49.99 | `IN_PROGRESS` |
| t2 | 💥 process killed (deploy, OOM, node lost) | card charged | `IN_PROGRESS` |
| t3 | process restarts | card charged | `IN_PROGRESS`, forever |

Everything the thread knew about the order died with it. Nothing records that the
charge happened, so nothing finishes the order and nothing refunds it.

The other failure needs no crash at all. Stock runs out at step 2, the `catch`
block marks the order `FAILED` and returns an error, and the €49.99 stays with us.

## See it fail

Docker must be running (Testcontainers starts Postgres, Kafka and a Temporal dev server).

```bash
# The eight known-broken classes, all expected to fail, each for its own reason.
./gradlew :engineering-patterns:multi-step-processes:knownBroken

# Everything else, all expected to pass.
./gradlew :engineering-patterns:multi-step-processes:test

# Just one episode's demo, e.g. the dual write losing an event:
./gradlew :engineering-patterns:multi-step-processes:knownBroken --tests '*DualWrite*'
```

How a crash is simulated: tests arm
[`FailureInjector`](src/main/java/com/engineeringwithspringboot/multistep/support/FailureInjector.java)
for one order at one named moment. When the code reaches it, it throws
`SimulatedCrashException`: whatever the thread held in memory is lost, and only what
was already written down, or already done to the outside world, survives. The
two moments are:

- `SIDE_EFFECT_DONE`: the outside world changed (the card was charged), but we
  haven't recorded it;
- `STEP_RECORDED`: the step was recorded, and we died before starting the next one.

The same class can make the courier refuse an order, take the courier API down for
a few calls, or make refunds time out. It does nothing unless a test arms it.

## Episode roadmap

| # | Episode | Strategy key(s) | What it proves | Status |
|---|---------|-----------------|----------------|--------|
| 1 | Six lines in a row | `naive` ❌ | A crash after the charge leaves the order stuck and paid for. An out-of-stock order is marked `FAILED` and never refunded. | ✅ |
| 2 | Write down where you are | `checkpointed` ❌ (crash ✅, exactly-once ❌) | `next_step` is saved after every step. A [`RecoveryPoller`](src/main/java/com/engineeringwithspringboot/multistep/checkpointed/RecoveryPoller.java) claims orders whose lease ran out (`FOR UPDATE SKIP LOCKED`) and carries on. Crashes between steps are fixed. A crash after the charge but before the checkpoint runs the charge again: **two charges**. | ✅ |
| 3 | Safe to run twice | `idempotent` | Every step sends a stable idempotency key (`order:42:charge`). The email provider has no keys, so we record `IN_PROGRESS` before sending and `COMPLETED` after. A retry that finds `IN_PROGRESS` asks the provider's log instead of sending again. Still no undo. | ✅ |
| 4 | A hand-rolled saga | `saga` | When a step fails for good, the order switches to `COMPENSATING` and `undo_step` walks backwards (void the label, release the stock, refund), checkpointing each undo. Undos are idempotent and retried. One that keeps failing ends as `NEEDS_ATTENTION` for a person. | ✅ |
| 5 | Waiting on a person | `in-memory-wait` ❌, `saga` | The order waits for the warehouse's `POST /orders/{id}/picked`, with a deadline. Kept in a `CompletableFuture` on one instance, a pick that lands on instance B is lost, and the order is refunded although it was picked. Kept as `AWAITING_PICK` + `wake_at` in Postgres, any instance can take the pick. | ✅ |
| 6 | Choreography on Kafka | `choreography-dual-write` ❌, `choreography` | No coordinator: payment, inventory, shipping, email and status workers react to each other's events, and compensations are workers that react to failure events. Writing "handled" to Postgres and then publishing to Kafka loses the event if we die in between. A **transactional outbox** fixes it. | ✅ |
| 7 | Durable execution | `temporal` | [`OrderWorkflowImpl`](src/main/java/com/engineeringwithspringboot/multistep/temporal/OrderWorkflowImpl.java) reads almost like episode 1. Temporal records each activity result. A fresh worker replays the history and carries on without repeating any step. The pick is a signal and the deadline a durable timer: a 30-day wait runs in milliseconds in the time-skipping test server. | ✅ |
| 8 | Changing a running workflow | `UnversionedOrderWorkflow` ❌, `temporal` | A fraud check is added while orders are in flight. Added unconditionally, replaying an old history fails with `NonDeterministicException`. Behind `Workflow.getVersion`, old histories take the old path and new orders get the check. | ✅ |
| 9 | A workflow that never ends | `UnboundedLoyaltyWorkflow` ❌, `LoyaltyWorkflowImpl` | Each customer has one loyalty workflow, signalled by every completed `temporal` order. A plain loop grows one history until the server terminates it, and the orders still queued in it are lost. **Continue-As-New** hands a small snapshot (balance, tier, uncredited orders) to a fresh run. Points expire after a year without orders, on a durable timer. | ✅ |
| 10 | Durable execution without another server | `UnpatchedDbosOrderWorkflow` ❌, `dbos` | The same order as a [DBOS](https://docs.dbos.dev/) workflow. DBOS saves each step's result in a `dbos` schema in our own Postgres, and a restarted instance resumes its unfinished workflows. The pick is a durable message (`send`/`recv`) whose deadline survives restarts. Episode 8 again: a new step without `dbos.patch` fails recovery of in-flight orders with `DBOSUnexpectedStepException`. | ✅ |
| 11 | The outbox without a poller | `choreography-cdc` | Episode 6's choreography, but the outbox is read by [Debezium](https://debezium.io/), embedded in the app, from Postgres's write-ahead log. Nothing polls the table, and it stays empty: rows are deleted in the transaction that inserts them, and the insert is still in the WAL. | ✅ |

### Episode 2 → 3: why "exactly once" means "safe to repeat"

The recovery poller cannot tell "died before charging" from "charged, died before
writing it down". Both look like `next_step = CHARGE`. So it has to try again, and
the only way that's safe is if trying again changes nothing. Attempts are
at-least-once; with idempotent steps, the *effect* is exactly once. Postgres can't
close the gap for us, because the charge happens in someone else's system.

### Episode 6: the dual write

| Time | Inventory worker | Postgres | Kafka |
|------|------------------|----------|-------|
| t0 | receives `PAYMENT_CHARGED` | | |
| t1 | reserves the stock | | |
| t2 | commits "handled `PAYMENT_CHARGED`" | inbox row ✅ | |
| t3 | 💥 dies before `send(INVENTORY_RESERVED)` | | nothing |
| t4 | Kafka redelivers `PAYMENT_CHARGED` | inbox says "already handled" → skip | still nothing |

With the outbox, step t2 writes the inbox row **and** the `INVENTORY_RESERVED` row in
one Postgres transaction. [`OutboxRelay`](src/main/java/com/engineeringwithspringboot/multistep/choreography/OutboxRelay.java)
publishes pending rows and marks them sent only after Kafka acknowledges. It can
publish a row twice; the inbox makes the second copy a no-op.

### The first hop is a dual write too

Saving the order row and handing the order to Kafka (an outbox row) or to Temporal
(starting a workflow) are separate writes. The order is created with a lease. The
hand-off clears it: in the same transaction as the outbox row, or right after the
workflow starts. If the process dies before that, the recovery poller repeats the
hand-off. Repeating it is safe: an extra `ORDER_PLACED` event is absorbed by the
inbox, and Temporal refuses a second workflow with the same id.

The choreography workers retry a failing event with exponential backoff and no
attempt limit. Giving up would commit the offset and drop the event, and nothing else
would ever move the order on. The cost is that an event which can never succeed
blocks its partition. A real system would send it to a dead-letter topic and alert someone.

### Episode 7: what Temporal replaces

Compare [`SagaStrategy`](src/main/java/com/engineeringwithspringboot/multistep/saga/SagaStrategy.java)
plus `OrderStore`, `RecoveryPoller` and `PickDeadlinePoller` with
`OrderWorkflowImpl`. The lease, the poller, the forward and backward checkpoints and
the timer rows are all gone. Temporal's history holds that state. Two things did
**not** go away:

- Activities still have to be idempotent. Temporal retries an attempt whose result
  it never heard about, so they reuse episode 3's steps unchanged.
- Workflow code has to be deterministic, because recovery works by replaying it.

The cost is another distributed system to run (the Temporal server and its database).

In the tests, an injected crash inside an activity makes that attempt fail, and
Temporal retries it. A real worker death is shown separately by
[`TemporalWorkerRestartTest`](src/test/java/com/engineeringwithspringboot/multistep/temporal/TemporalWorkerRestartTest.java):
it stops the worker mid-order and starts a new one with an empty cache.

### Episode 8: replay testing

[`WorkflowReplayContractTest`](src/test/java/com/engineeringwithspringboot/multistep/temporal/WorkflowReplayContractTest.java)
runs the episode-7 workflow until it is waiting for the warehouse and fetches its
history. It then replays that history against the code we're about to deploy with
`WorkflowReplayer`. This is the check to run in CI before any workflow change.

### Episode 9: history is not free

Every signal, activity, timer and workflow task is an event in a workflow's history.
The history is what replay works from, so Temporal caps it. With the defaults,
Temporal suggests Continue-As-New at 4,096 events, warns at 10,240, and terminates
the workflow at 51,200. Size has a matching set of limits: 4 MiB / 10 MiB / 50 MiB.
An order workflow is about 40–60 events and finishes. A loyalty account that lasts
for years does not.

| | `UnboundedLoyaltyWorkflow` | `LoyaltyWorkflowImpl` |
|---|---|---|
| Loop | `while (true)`: wait for an order, award points | the same, but it also wakes when `isContinueAsNewSuggested()` |
| History | grows forever | each run starts empty |
| At the limit | the server **terminates** it. Signals already in its history are never handled | `await(isEveryHandlerFinished)`, then `continueAsNew(snapshot)` |
| Test (limits lowered to suggest 100 / error 300) | terminated after about 300 events, about 1,250 of 5,050 points credited | 100 of 100 orders credited, several runs, every run under 300 events |

Three details make Continue-As-New safe:
- **Signal handlers only queue.** If a handler did the work itself (called the
  activity), a burst of signals would put dozens of handlers in flight. "Every handler
  finished" would then never become true before the limit, and the workflow would
  still be terminated. We saw exactly that in a spike.
- **The snapshot carries the queue.** Orders received but not yet credited go to the
  next run. `@WorkflowInit` loads them before any new signal is handled.
- **The snapshot is small.** Order ids and amounts, never order bodies. Payloads have
  their own limits (warn at 512 KiB, error at 2 MiB per payload).

The test uses its own Temporal container started with
`--dynamic-config-value limit.historyCount.error=300` (plus `warn=150` and
`suggestContinueAsNew=100`), so the order tests keep the defaults. The in-process
time-skipping server never terminates on history size, so it can't show the
failure. It is used instead for the 366-day expiry timer, which runs in milliseconds.

Adding `creditLoyalty` to the order workflow is itself a change to a running
workflow, so it sits behind `Workflow.getVersion("loyalty", …)`. The replay contract
now also replays a *completed* episode-7 order, which goes past that change point.

Smaller choices:
- **Guest orders earn nothing.** Orders without a `customerId` would otherwise all
  signal one shared `loyalty-guest` workflow.
- **Crediting points comes before marking the order `COMPLETED`, and retries until it
  succeeds.** If Temporal can't be reached from the activity, the order stays
  `IN_PROGRESS` rather than completing without its points.
- **"Expire after a year" means a year since the workflow last woke up:** an order, or
  a continue-as-new, which only happens just after a burst of orders.

### Episode 10: the same guarantees, one less system

[`DbosOrderWorkflowImpl`](src/main/java/com/engineeringwithspringboot/multistep/dbos/DbosOrderWorkflowImpl.java)
has the same shape as the Temporal workflow and passes the same four contracts. The
difference is where the bookkeeping lives and who acts on it.

| | `saga` (episodes 4–5) | `temporal` (episodes 7–9) | `dbos` (episode 10) |
|---|---|---|---|
| Extra infrastructure | none | a Temporal server and its database | none: a library, plus a `dbos` schema in our Postgres |
| What's saved | `next_step` / `undo_step` columns you design | every event (history) | each step's result |
| Recovery | the poller claims orders whose lease expired | any worker replays the history | on `launch()`, an instance resumes the pending workflows recorded under **its own executor id** |
| Another instance's dead work | any instance's poller | any worker | not automatic: `resumeWorkflow(id)`, or DBOS's paid Conductor |
| Waiting for the warehouse | a row with `wake_at` | a timer, holding no thread | `recv` with a timeout, holding a (virtual) thread while it waits |
| Retries | the lease expiring | per-activity policy, durable | per step, in-memory loop. The default is **one attempt**; the backoff has no ceiling |
| Undo | a hand-written `undo_step` walk | the `Saga` helper | a hand-written undo list |
| Changing running code | not an issue (data, not code) | `Workflow.getVersion` | `dbos.patch(...)` |
| Testing long waits | short test timings | time-skipping test server | short test timings (no simulated time) |

Things to know before using it:
- **Turn patching on from the first deploy** (`withEnablePatching()`). Without it, DBOS
  labels workflows with a hash of their code. Recovery only picks up workflows from the
  same version, so a deploy silently leaves every running order stuck.
- **The executor id is the instance's identity.** Keep it stable across restarts of one
  instance, and different between instances. Instance B in the tests uses `instance-b`,
  otherwise its `launch()` would also resume A's work while A is still running it.
- It runs on the app's own `DataSource` (Spring's Hikari pool) and keeps its tables in
  the `dbos` schema, which it creates and migrates itself, outside Flyway.
- **It raises a library version** above Spring Boot 4.2.0's: Jackson 3 from 3.1.8 to
  3.2.3. The whole module's tests run on that version.

The versioning test
([`DbosVersioningContractTest`](src/test/java/com/engineeringwithspringboot/multistep/dbos/DbosVersioningContractTest.java))
uses no Spring. It leaves an order waiting on the episode-10 code, shuts that DBOS
down, and launches the new code with the same executor id. With the patch, the old
order finishes on the old path, and the new code runs only what was left
(`sendConfirmation`, `finish`). Without the patch:

```
DBOSUnexpectedStepException: During reexecution of workflow order-… step 1, function
screenForFraud was attempted but reserve was executed in the original execution.
```

### Episode 11: reading the outbox from the WAL

Episode 6's relay asks Postgres "anything new?" every `outbox-interval` (200 ms under `bootRun`,
100 ms in the tests), marks each row
`published_at`, and adds up to one polling interval of delay to every hop. An order
makes five hops, so it pays that five times. Change data capture turns it around: Postgres already
writes every committed change to its write-ahead log, and a **logical replication slot**
lets a reader stream the changes to one table, in commit order.

| | `choreography` (episode 6) | `choreography-cdc` (episode 11) |
|---|---|---|
| Worker writes | inbox row + `outbox` row, one transaction | inbox row + `cdc_outbox` insert **and delete**, one transaction |
| Who notices | `OutboxRelay` polls `where published_at is null … for update skip locked` | [`CdcRelay`](src/main/java/com/engineeringwithspringboot/multistep/cdc/CdcRelay.java): embedded Debezium reads the WAL through slot `multistep_outbox` |
| Marks it done | `update outbox set published_at = now()` | saves its WAL position (LSN) in `debezium_offsets` |
| Duplicates after a crash | an event can be published again | an event can be published again |
| Who can run the relay | every instance (`SKIP LOCKED` shares the work) | **one** instance: a slot has one reader (`multistep.cdc.enabled`) |
| Cost when it's down | the outbox table grows | Postgres **keeps the WAL** the slot hasn't confirmed |

How it's wired:
- **Postgres:** `wal_level=logical`, set in `compose.yaml` and in the Testcontainers setup.
  Debezium creates the publication (`filtered` to `public.cdc_outbox`) and the slot itself,
  using Postgres's built-in `pgoutput` decoder.
- **The [outbox event router](https://debezium.io/documentation/reference/stable/transformations/outbox-event-router.html)**
  turns each insert into a message on `order-events`:
  - key = `aggregateid` (the order id, so one order's events stay in order);
  - value = `payload`;
  - headers `id` and `eventType`.
- **Publishing:** `CdcRelay` publishes each message through the same `OrderEvents` producer
  and waits for Kafka's acknowledgement before marking the record processed. If Kafka is
  down, it keeps retrying rather than skipping.
- **Startup:** the relay blocks app startup until Debezium reports `pollingStarted`.
  An outbox insert made before the slot exists would never be seen. If Debezium fails
  first (credentials, `wal_level`, slot already in use), startup fails at once with
  that reason.
- **After startup:** if the relay dies, it logs an ERROR and stops reporting itself as
  running. A relay that stops quietly means stalled orders and a growing WAL.
- **Kafka version:** Debezium 3.7.1 is built against Kafka 4.3.1. `build.gradle.kts` pins
  every `org.apache.kafka` jar to Spring Boot 4.2.0's Kafka, 4.4.0, so Spring Kafka runs on the
  version Boot tested. A spike ran Debezium against Kafka 4.2.2, and the module's CDC tests run it on 4.4.0.

Things to know before using it:
- **One reader per slot.** A second instance must not run the relay (instance B in the
  tests sets `multistep.cdc.enabled=false`). In production that means a single relay
  instance, or leader election.
- **A slot nobody reads holds WAL.** If the relay is down, Postgres keeps every WAL
  segment since the slot's last confirmed position, for *all* tables. `compose.yaml` caps
  it with `max_slot_wal_keep_size=1GB`; past that, Postgres invalidates the slot and the
  relay has to start over. Drop the slot (`pg_drop_replication_slot('multistep_outbox')`)
  when you retire the relay. `heartbeat.interval.ms` keeps the confirmed position moving
  when the outbox is quiet. If the outbox is quiet while other tables are busy, Debezium
  also recommends `heartbeat.action.query`.
- **At-least-once, as before.** After a restart, Debezium resumes from its last saved
  position, so a few events may go out again. The workers' inbox makes repeats no-ops.
- **Tune `poll.interval.ms`.** Its default of 500 ms made CDC *slower* than the 200 ms
  poller in our measurements (`bootRun`'s `outbox-interval`) (see [Results](#results)). The relay uses 50 ms.

## Contracts

All of these check database state: the fakes' tables of charges, refunds,
reservations, labels and emails sent. None of them only check return values.

| Contract | Rules |
|----------|-------|
| [`CrashContractTest`](src/test/java/com/engineeringwithspringboot/multistep/crash/CrashContractTest.java) | With no faults, the order completes. If the process dies after saving the order and before starting it, or after CHARGE, RESERVE or LABEL is recorded, the order still ends `COMPLETED` with exactly one charge, one reservation, one live label and one email, and the stock is down by the quantity. |
| [`ExactlyOnceContractTest`](src/test/java/com/engineeringwithspringboot/multistep/exactlyonce/ExactlyOnceContractTest.java) | If the process dies after the side effect of CHARGE, RESERVE, LABEL or EMAIL but before it is recorded, there is still one charge, one reservation, one label and one email. 50 concurrent orders, each crashing at a random step, are each fulfilled exactly once. |
| [`CompensationContractTest`](src/test/java/com/engineeringwithspringboot/multistep/compensation/CompensationContractTest.java) | When stock runs out or the courier refuses, the order ends `COMPENSATED`: refunds equal charges, nothing stays reserved, no label stays live, and no confirmation is sent. A crash mid-refund still refunds once. A refund that fails three times is retried until it succeeds. |
| [`ExternalEventContractTest`](src/test/java/com/engineeringwithspringboot/multistep/external/ExternalEventContractTest.java) | A pick on the same instance completes the order. So does a pick posted over HTTP to a second, independently booted instance of the app. A pick that arrives while the order is still on its way to waiting is kept. Five concurrent duplicate picks send one email. No pick before the deadline cancels the order and refunds it. A pick after the cancellation changes nothing. |
| [`WorkflowReplayContractTest`](src/test/java/com/engineeringwithspringboot/multistep/temporal/WorkflowReplayContractTest.java) | A history recorded mid-flight by the old workflow code replays against the new code without errors. |
| [`LoyaltyContractTest`](src/test/java/com/engineeringwithspringboot/multistep/loyalty/LoyaltyContractTest.java) | 100 orders signalled at once to one customer's loyalty workflow, on a server with lowered history limits. Every order is credited once: points equal the sum, 100 awards, tier GOLD. No signal is rejected, no run is terminated, the latest run is still running, there is more than one run, and every run is under the limit. |

| Strategy | Crash | Exactly-once | Compensation | External event | Replay |
|----------|:-----:|:------------:|:------------:|:--------------:|:------:|
| `naive` | ❌ | | ❌ | | |
| `checkpointed` | ✅ | ❌ | | | |
| `idempotent` | ✅ | ✅ | | | |
| `saga` | ✅ | ✅ | ✅ | ✅ | |
| `in-memory-wait` | | | | ❌ (other instance) | |
| `choreography-dual-write` | ❌ | | | | |
| `choreography` | ✅ | ✅ | ✅ | | |
| `choreography-cdc` | ✅ | ✅ | ✅ | | |
| `temporal` | ✅ | ✅ | ✅ | ✅ | ✅ |
| `dbos` | ✅ | ✅ | ✅ | ✅ | ✅ (patch) |
| `UnversionedOrderWorkflow` | | | | | ❌ |
| `UnpatchedDbosOrderWorkflow` | | | | | ❌ |

| Loyalty workflow | Loyalty contract |
|------------------|:----------------:|
| `UnboundedLoyaltyWorkflow` | ❌ terminated by the history limit |
| `LoyaltyWorkflowImpl` | ✅ |

The eight known-broken classes are:
- `NaiveCrashTest`
- `NaiveCompensationTest`
- `CheckpointedExactlyOnceTest`
- `InMemoryWaitExternalEventTest`
- `ChoreographyDualWriteCrashTest`
- `UnversionedWorkflowReplayTest`
- `UnboundedLoyaltyWorkflowTest`
- `UnpatchedDbosVersioningTest`

`naive` and `choreography-dual-write` pass the happy-path test in the crash
contract. `in-memory-wait` passes everything except the pick on the other instance.

Other Temporal tests:
- `TemporalWorkerRestartTest` replays an order on a fresh worker.
- `PickDeadlineTimeSkippingTest` runs the 30-day deadline in milliseconds.
- `TemporalFraudCheckTest` shows that new orders run the episode-8 step.
- `TemporalLoyaltyTest` shows that a completed order earns points and a refunded one doesn't.
- `PointsExpiryTimeSkippingTest` expires points after 366 days, in milliseconds.

Other DBOS tests:
- `DbosRestartTest` stops DBOS while an order waits and launches a new instance. The
  order completes, and each step appears once in DBOS's step log.

Other CDC tests:
- `CdcRelayRestartTest` restarts the relay three times while 30 orders arrive. All 30
  complete, each charged and emailed once, and the relay is still streaming afterwards.
  Tests use a 1 s heartbeat, so heartbeats pass through the outbox router throughout.
- `CdcRelayStartupTest` points a relay at the right database with the wrong password.
  It fails within seconds, with Postgres's reason, and is not left half-started.

### Test timings

`src/test/resources/application-test.yaml` shortens the timings:

| Setting | Test value |
|---------|------------|
| Lease | 2 s |
| Recovery poll | 200 ms |
| Pick deadline | 4 s |
| Outbox relay | 100 ms |

The concurrency test therefore exercises the case where a slow driver loses its
lease while another instance claims the order. That is why every checkpoint is a
conditional `UPDATE … WHERE next_step = :expected`, and why the steps must be
idempotent even with a single driver.

One known gap remains. Two drivers that overlap inside the EMAIL step can both find
the confirmation `IN_PROGRESS` but not yet in the provider's log, and both send.
That needs a lease to expire mid-step, and it is the residual risk the email marker
can shrink but not remove. Closing it would take a heartbeat on the lease, or a
provider that accepts idempotency keys.

## Results

Measured on 2026-12-06/07, everything on one machine:
- Apple M1 Pro (10 cores, 32 GB), macOS 26.5.2.
- The app ran under `bootRun` on Java 25.
- Postgres 18, Kafka 4.2.2 and the Temporal dev server 1.10.1 ran in Docker Desktop 28.5.1
  (10 CPUs, 8 GB).
- k6 2.4.0.

The app, its infrastructure and the load generator share the machine, so treat the
numbers as a comparison between strategies, not as capacity figures. Every order is
one unit of a fresh SKU, €49.99, with no pick step. The scripts write raw JSON to
`load-tests/multi-step-processes/results/`, which is gitignored like every load-test result. Reproduce with:

```bash
./gradlew :engineering-patterns:multi-step-processes:bootRun     # then, in another terminal:
load-tests/multi-step-processes/measure.sh                       # normal runs, all strategies
# stop the app, then, per strategy:
load-tests/multi-step-processes/chaos.sh saga                    # starts, kill -9s and restarts the app itself
```

### Under load: 1,000 orders, 50 virtual users

Each strategy got a 200-order warm-up, then 3 measured runs. The table shows the median
of the 3 runs. *Place* is `POST /orders`. *Completion* runs from the POST until
`GET /orders/{id}` says `COMPLETED`. Every order of every run completed.

| Strategy | Place p99 | Completion p50 | Completion p99 | Completed / s | Where the time goes |
|----------|-----------|----------------|----------------|---------------|---------------------|
| `naive` | 285 ms | 100 ms | 299 ms | 439 | all inside the request, no bookkeeping |
| `idempotent` | 295 ms | 118 ms | 305 ms | 353 | + a checkpoint `UPDATE` per step, email markers |
| `saga` | 288 ms | 128 ms | 301 ms | 362 | about the same as `idempotent` when nothing fails |
| `choreography` | 45 ms | 3,041 ms | 3,511 ms | 16 | 5 events through Kafka, each waiting for the outbox poll (200 ms, `bootRun`'s `outbox-interval`) |
| `choreography-cdc` | 64 ms | 2,053 ms | 2,886 ms | 23 | the same events, read from the WAL (poll interval 50 ms) |
| `temporal` | 195 ms | 1,074 ms | 3,144 ms | 38 | a round trip through the Temporal server per activity |
| `dbos` | 863 ms | 1,227 ms | 2,527 ms | 39 | a Postgres write per step; `startWorkflow` is in the POST |

`naive`, `idempotent` and `saga` finish inside the request, so the client waits for
every step. The others answer as soon as the order is handed off, then finish in the
background. That is why their place times are lower and their completion times higher.

`naive`, `idempotent` and `saga` were measured while the compose Kafka broker
(4.1.0 at the time) had a group-coordinator fault, explained below. None of the three
uses Kafka. The other four were measured on Kafka 4.2.2.

### One order at a time: 100 orders, 1 virtual user

With 50 users, completion time is mostly queueing. One order at a time shows what each
hand-off costs.

| Strategy | Completion p50 | Completion p99 |
|----------|----------------|----------------|
| `saga` | 12 ms | 22 ms |
| `dbos` | 62 ms | 225 ms |
| `choreography-cdc` | 356 ms | 514 ms |
| `temporal` | 386 ms | 409 ms |
| `choreography` | 1,109 ms | 1,525 ms |

**Debezium's default poll interval.** The first CDC measurement was *slower* than
polling: 2,574 ms one at a time, and a 4,287 ms median under load at 11 orders/s. Debezium's
Postgres connector waits `poll.interval.ms` (500 ms by default) for changes to collect
before handing over a batch, and a choreography pays that on every hop. With 50 ms,
CDC came out ahead: 356 ms one at a time, and 23 against 16 orders/s under load. The
500 ms runs were kept locally in `results/cdc-poll-500ms/`.

### Chaos: `kill -9` halfway through 5,000 orders

[`chaos.sh`](../../load-tests/multi-step-processes/chaos.sh) starts the app and places
5,000 orders. When about half exist, it kills the JVM with `kill -9` and starts it again.
After k6 finishes, it allows up to 3 minutes for recovery, then reads `/audit` for that
run's orders.

| Strategy | Orders created | Completed | Unfinished | **Unfinished and charged** | Charged twice | Duplicate emails |
|----------|----------------|-----------|------------|----------------------------|---------------|------------------|
| `naive` | 3,014 | 2,973 | 41 | **35** | 0 | 0 |
| `idempotent` | 2,970 | 2,970 | 0 | 0 | 0 | 0 |
| `saga` | 3,007 | 3,007 | 0 | 0 | 0 | 0 |
| `choreography` | 5,000 | 5,000 | 0 | 0 | 0 | 0 |
| `choreography-cdc` | 2,513 | 2,513 | 0 | 0 | 0 | 0 |
| `temporal` | 2,549 | 2,549 | 0 | 0 | 0 | 0 |
| `dbos` | 2,778 | 2,778 | 0 | 0 | 0 | 0 |

- **`naive` lost every order that was mid-request when the process died.** 35
  customers were charged for orders that will never ship or be refunded. That is episode 1's
  failure without any injected crash.
- **Every other strategy finished every order it had saved.** That includes about 40
  per run that k6 saw fail: the order was saved, but the response was lost in the crash,
  and recovery finished it anyway. A client that retries those must not create a second
  order, which is a case for an idempotency key on `POST /orders` too.
- **"Orders created" is below 5,000 for most strategies.** While the app is down,
  `POST /orders` fails at once (connection refused), so the waiting k6 users burn through
  their remaining iterations as rejections. `choreography` was killed while its users
  were polling rather than placing, so it lost none.
- **Restarts show up in the tail.** After a `kill -9`, the new instance's Kafka consumers
  wait about 45 s for the dead instance's consumers to time out of their groups.
  `choreography-cdc`'s p99 in its chaos run was 47 s, `temporal`'s 10 s and `dbos`'s 9 s.

### What went wrong on the way

The first `choreography` runs stalled: 400 of 1,000 orders never finished. The compose
broker was `apache/kafka:4.1.0`. Its group coordinator had started failing with
`Histogram recorded value cannot be negative`, so the inventory worker's group could
not commit offsets. That is [KAFKA-19888](https://go.mail-archive.com/dev@kafka.apache.org/msg152836.html),
reportedly triggered by the system clock stepping backwards (laptop sleep under Docker
Desktop is a likely cause here). Only a broker restart clears it. The fix
([apache/kafka#20986](https://github.com/apache/kafka/pull/20986)) is in 4.1.2 and
4.2.0, so `compose.yaml` and the tests now use `apache/kafka:4.2.2`.

## API

| Method | Path | What it does |
|--------|------|--------------|
| `POST` | `/orders?strategy=saga` | Body: `{"sku":"…","quantity":1,"amountCents":4999,"pickRequired":false,"customerId":"ada"}` (`pickRequired` and `customerId` are optional). Returns `202 {"id":…}`. |
| `GET` | `/orders/{id}` | Status plus what the outside world saw: charges, refunds, reservations, labels and emails. |
| `POST` | `/orders/{id}/picked` | The warehouse scanner. Any instance. |
| `PUT` | `/stock/{sku}` | Body: `{"available":100}`. |
| `GET` | `/customers/{customerId}/loyalty` | Episode 9: points, tier and orders credited. Fed by `temporal` orders; send `"customerId"` in the order body. |
| `GET` | `/audit` | Per strategy: double charges, orders charged but not fulfilled, duplicate emails, unfinished orders. |

Strategies: `naive`, `checkpointed`, `idempotent`, `saga`, `in-memory-wait`,
`choreography-dual-write`, `choreography`, `choreography-cdc`, `temporal`, `dbos`.

`bootRun` starts the root `compose.yaml` with the `kafka` and `temporal` profiles.
Episode 11 needs Postgres with `wal_level=logical`. If your compose Postgres was created
before that line was added to `compose.yaml`, recreate it with
`docker compose up -d --force-recreate postgres`. It has no volume, so this wipes its data.
`./gradlew :engineering-patterns:multi-step-processes:bootTestRun` runs the app against
fresh Testcontainers instead.
The Temporal UI is at http://localhost:8233, where you can browse each order's workflow history.

## Further reading

- Hector Garcia-Molina and Kenneth Salem, [*Sagas*](https://dl.acm.org/doi/10.1145/38713.38742), SIGMOD 1987.
  This is the paper that introduced compensating transactions for long-lived transactions.
- Temporal docs:
  - [workflow definitions and determinism](https://docs.temporal.io/workflow-definition#deterministic-constraints)
  - [versioning in Java (`Workflow.getVersion`)](https://docs.temporal.io/develop/java/versioning)
  - [testing suite: time skipping and replay](https://docs.temporal.io/develop/java/testing-suite)
  - [Continue-As-New in Java](https://docs.temporal.io/develop/java/continue-as-new)
    and [message handlers (`isEveryHandlerFinished`)](https://docs.temporal.io/develop/java/message-passing)
  - [workflow execution limits](https://docs.temporal.io/workflow-execution/limits)
  - [`temporal server start-dev --dynamic-config-value`](https://docs.temporal.io/cli/server)
- DBOS docs: [architecture](https://docs.dbos.dev/architecture),
  [Java workflows](https://docs.dbos.dev/java/tutorials/workflow-tutorial),
  [steps and retries](https://docs.dbos.dev/java/tutorials/step-tutorial),
  [upgrading workflows (patching)](https://docs.dbos.dev/java/tutorials/upgrading-workflows),
  [testing](https://docs.dbos.dev/java/tutorials/testing)
- [PostgreSQL: `SELECT … FOR UPDATE SKIP LOCKED`](https://www.postgresql.org/docs/18/sql-select.html#SQL-FOR-UPDATE-SHARE)
- [Apache Kafka: message delivery semantics](https://kafka.apache.org/documentation/#semantics)
- [Spring for Apache Kafka: `DefaultErrorHandler`](https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html)
- [Stripe: idempotent requests](https://docs.stripe.com/api/idempotent_requests) and the IETF draft
  [*The Idempotency-Key HTTP Header Field*](https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/)
- Debezium docs:
  - [PostgreSQL connector](https://debezium.io/documentation/reference/stable/connectors/postgresql.html)
  - [outbox event router](https://debezium.io/documentation/reference/stable/transformations/outbox-event-router.html)
  - [embedded engine](https://debezium.io/documentation/reference/stable/development/engine.html)
- PostgreSQL docs:
  - [logical decoding and replication slots](https://www.postgresql.org/docs/18/logicaldecoding-explanation.html)
  - [`max_slot_wal_keep_size`](https://www.postgresql.org/docs/18/runtime-config-replication.html)
- [Hello Interview: Multi-step Processes](https://www.hellointerview.com/learn/system-design/patterns/multi-step-processes).
  This is the lesson this module was built from (paid study material; nothing here is copied from it).
- Related modules: [contention](../contention) (episode 7 leases, episode 9
  `SKIP LOCKED`) and [blob-storage](../blob-storage) (a reconciliation sweep and
  conditional status updates).
