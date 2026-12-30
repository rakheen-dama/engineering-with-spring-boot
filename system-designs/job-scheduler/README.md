# Job scheduler: run this now, on Friday, or every day at ten

A distributed job scheduler, the kind behind reminders, reports and payouts: two Spring Boot services behind a gateway,
and a stand-in for the systems the jobs call. Built from Hello Interview's breakdown (see "Further reading"), with the
claims it relies on checked against the documentation of DynamoDB and SQS, and against what Google, AWS and Kubernetes
say about their own schedulers.

**Requirements.** A user hands in a job: what to do, with what, and when (now, at a time, or by a cron expression), and
can see how it is doing. 10,000 runs a second, each started within two seconds of its time, each at least once.

**The shape of the answer.** A *job* is a definition and never runs. Each time it is due is a *run*, an item of its own,
stored by the hour it is due in. Every five minutes a *watcher* reads the runs of the next six and puts them on a queue
that hides each one until its second has come. The database remembers, the queue is punctual, and neither has to do the
other's work.

What is left is what can go wrong between two systems, and that is most of the episodes: a run that is marked as sent and
wasn't, a watcher that was away for three hours, a worker that dies after sending the email.

## The services

```mermaid
flowchart LR
  U[user] --> GW[gateway :7400]
  GW --> API[schedule-api]
  API --> DB[("DynamoDB<br/>jobs, runs, watcher-shards")]
  API -->|"due within six minutes"| Q[["SQS: runs-fast, runs-slow"]]
  W[schedule-watcher] --> DB
  W -->|"a run, with its delay"| Q
  Q --> WK[worker-service]
  WK -->|"task + run id as idempotency key"| O["outside (stand-in) :7404<br/>mail, payouts, reports"]
  WK -->|"running, retrying, done"| R[["SQS: outcomes"]]
  Q -->|"four attempts used up"| D[["SQS: runs-dead"]]
  R --> W
  D --> W
```

| Service | Owns (data) | Exposes | Calls (sync) / consumes (async) | Why it's separate |
|---|---|---|---|---|
| gateway | – | `/v1/jobs`, `/v1/runs` | schedule-api | one entry point; everything else stays off the edge |
| schedule-service, roles `api` and `watcher` | `jobs`, `runs`, `watcher-shards` | the API; messages on `runs-*` | consumes `outcomes`, `runs-dead` | everything about *when*. One image, two containers: users load the one, the clock loads the other |
| worker-service | `job-locks` (which run of a job is going, episode 3c); `done-runs` (episode 10's ❌ only) | messages on `outcomes` | the outside world; consumes `runs-*` | does what jobs say, which hangs, fails and kills workers; and it grows with how long tasks take, not with how many there are |
| outside (stand-in) | what arrived | buttons: fail, hang, count | – | not part of the system, but the only one who knows how many emails were really sent |

**Merged:** job creation, status queries and the watcher. They work on the same table, and creating a job writes the
definition and its first run in one transaction.

### Data ownership and copies

DynamoDB Local runs without `-sharedDb`, so each service's access key has its own set of tables and can't see the other's
(`WholeSystemTest`).

| Copy | How it gets there | How old it may be, and what that costs |
|---|---|---|
| task and parameters → worker | in the run's message | fixed when it is handed over, up to six minutes ahead |
| a run's status → `runs` | the `outcomes` queue | well under a second; while the watcher is down, as long as that takes. Nothing waits for it |
| runs → the index by user | DynamoDB | [eventually consistent](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GSI.html) on AWS |

### Calls

| Arrow | Kind | Timeout / retries |
|---|---|---|
| gateway → schedule-api | sync: a person waits | 2 s connect, 5 s read, no retry (a job created twice is two jobs); 502 or 504 |
| services → DynamoDB | sync | 2 s an attempt, 8 s in all |
| schedule-service → `runs-*` | async: must not depend on workers | if SQS refuses, the run stays PENDING and the next tick, 5 s later, sends it |
| worker → outside | sync: that is the work | 1 s connect, and what the task may take (5 s to 10 min). Tried again only by the queue |
| worker → `outcomes` | async: must not depend on schedule-service | – |

## Where the source was checked, and what came of it

| The source says | What we found | Effect here |
|---|---|---|
| When a run completes, write the job's next one | a slow run delays the next, and after one that fails for good there is none | ❌ in episode 3 |
| Every five minutes, read the next five | 3 million runs of 200 bytes are 600 MB, and [one partition](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-partition-key-design.html) gives 24 MB a second: 25 s for the reading alone, and the first of those runs are late | look six minutes ahead; 100 shards |
| Read the partition of this hour, perhaps the next | after an outage nobody opens the earlier ones again | ❌ in episode 6 |
| Add a random suffix, such as `#shard_3` | a run costs five write units here, so 10,000 a second need more than 50 keys an hour. A [calculated suffix](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-partition-key-sharding.html) also leads back to the item | episode 7 |
| Send a failed run again with a delay, and count with `ApproximateReceiveCount` | the two don't go together: a message sent again is a new one, and its count is 1 (measured: 1, 1, 1; with a changed visibility 1, 2, 3) | ❌ in episode 9 |
| Several queues are only for functional separation, not for scale | a standard queue has [about 120,000 messages in flight](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-visibility-timeout.html) at most. At 10,000 a second that is an average run of 12 s | known limits |
| Polling every two seconds is too much for the database | true, though not because of the polls: each reads a safety margin again (see "Results") | the sweep below |
| RabbitMQ can delay messages with a TTL and a dead-letter exchange | expired messages are dead-lettered [when they reach the head of the queue](https://www.rabbitmq.com/docs/ttl), so one for later holds up one for now | not built |

What others do: [EventBridge Scheduler](https://docs.aws.amazon.com/scheduler/latest/UserGuide/schedule-types.html) promises
a minute, not two seconds. Kubernetes says of its CronJobs that a run is created
["approximately once"](https://kubernetes.io/docs/concepts/workloads/controllers/cron-jobs/). Google's SRE book describes a
[cron that would rather skip a run than do it twice](https://sre.google/sre-book/distributed-periodic-scheduling/), because a
skipped one is easier to put right. This design chooses the opposite, as the requirement says, and pays for it in episode 10.

## Episodes

| # | Episode | Service | Options (❌ = broken on purpose) | Status |
|---|---|---|---|---|
| 1 | Baseline: now, later, again and again; how is it doing? | all | – | ✅ |
| 2 | A job is not a run | schedule | `schedule.due`: evaluate-all ❌, runs | ✅ |
| 2b | "How are my jobs doing?" | schedule | `schedule.by-user`: scan ❌, index | ✅ |
| 3 | Who writes down the next run? | schedule | `schedule.next-run`: on-completion ❌, on-hand-over | ✅ |
| 3b | Ten o'clock, where? | schedule | `schedule.zone`: utc ❌, job | ✅ |
| 3c | Still running | schedule, worker | `schedule.overlap`: at-hand-over ❌, at-start | ✅ |
| 4 | Within two seconds (deep dive 1) | schedule | `schedule.dispatch`: poll-and-run ❌, look-ahead ❌, look-ahead-and-direct | ✅ |
| 4b | Waiting its turn (deep dive 1) | schedule, worker | `schedule.waiting`: in-worker ❌, delayed | ✅ |
| 5 | The hand-over breaks (cross-service failure) | schedule | `schedule.hand-over`: mark-then-send ❌, ignore-failed ❌, send-then-mark | ✅ |
| 6 | The watcher was away | schedule | `schedule.catch-up`: current-hour ❌, from-cursor | ✅ |
| 7 | One hour, one partition (deep dive 2) | schedule | `schedule.run-key`: hour ❌, hour-and-shard | ✅ |
| 7b | More than one watcher | schedule | `schedule.watchers`: all-read-all ❌, leased-shards | ✅ |
| 8 | The worker dies (deep dive 3) | worker | `worker.visibility`: short ❌, long ❌, heartbeat | ✅ |
| 9 | Giving up (deep dive 3) | worker | `worker.retry`: re-send ❌, visibility | ✅ |
| 10 | Twice, but only one email (deep dive 3) | worker | `worker.effects`: none ❌, check-table ❌, idempotency-key | ✅ |
| 11 | News in the wrong order (cross-service failure) | schedule | `schedule.outcomes`: last-arrival ❌, by-attempt | ✅ |
| 12 | Slow jobs in front | worker | `worker.queues`: shared ❌, by-class | ✅ |
| 12b | Everybody's midnight | schedule | `schedule.spread`: none ❌, random ❌, by-job | ✅ |

Episodes 3b, 3c, 5, 6, 7b, 11 and 12b aren't in the source; they are what its design leads to. Left out: Kafka in front of job creation
(the source advises against it too), moving old runs to S3 ([strava](../strava) does that), and cancelling jobs.

### What each episode shows

**1. Baseline.** The finished system through the gateway: a job for now, one for later, one for every second. With no
worker there the runs wait. What isn't a job is refused, and nobody sees another user's. On a real clock, 60 runs all
start within two seconds (`WithinTwoSecondsTimingTest`).

**2. A job is not a run.** 2,000 recurring jobs, three of which are due.
- *evaluate-all* ❌: there are only definitions, so every poll goes through all of them and asks each whether it is time.
  2,006 items read to find three.
- *runs*: every time a job is due is written down in advance, sorted by that time. Six items: three runs and their jobs.

**2b. "How are my jobs doing?"** The runs are laid out by time, which is no help in finding Ada's.
- *scan* ❌: 3.5 read units with 200 other runs in the table, 36 with 2,200.
- *index*: the same runs once more, by user. Half a unit, however many others there are. The price is a second write with
  every change of a run's status.

**3. Who writes down the next run?** A job for every minute, and a run that doesn't end as it should.
- *on-completion* ❌, the source's way: while the first run takes its time there is no second one. If it fails for good
  there never is.
- *on-hand-over*: the next run is written when this one is handed over, whatever becomes of it. So a recurring job always has
  exactly one run waiting beyond the horizon.
  Two runs of one job can now overlap, which is episode 3c.

**3b. Ten o'clock, where?** "Every day at ten", in Berlin, around the two nights when the clocks change.
- *utc* ❌: ten in Greenwich. In Berlin that is eleven, and twelve in summer.
- *job*: worked out in the job's own zone. That is not quite enough: in the night the clocks go back there are two 02:30s, and
  Spring's `CronExpression` returns both. A job for a fixed hour runs at the first one only; a job for every hour runs in
  both, since an hour has passed. In spring there is no 02:30, and no run, just as with EventBridge Scheduler.

**3c. Still running.** A report for every two seconds that takes five, and a user who wants one at a time (`"overlap": "skip"`;
without it, runs may overlap).
- *at-hand-over* ❌: whoever hands a run over looks whether the last one is still going. But that is minutes ahead: several runs are
  handed over together, before any of them has begun. They start two seconds apart.
- *at-start*: the run looks when it starts, by taking the job's lock. If another run has it, this one ends as SKIPPED.
- The lock belongs to the run's message, not to a worker, and is kept between the attempts: a run that waits to be tried again
  isn't over. It is a lease, kept up by the heartbeat of episode 8, so a run whose every attempt kills its worker blocks the job for
  minutes, not for ever.
- "At least once" gets in here too (`JobLockTest`). If a run is handed over twice, the second message steps aside; were the lock the
  run's, the one that finishes first would end it for both. And a run that has begun and then lost its lock is FAILED, not
  SKIPPED: it did run.
- Kubernetes calls this `concurrencyPolicy`, with a third choice, to replace the run that is going. That would mean stopping a
  task halfway, which the systems a job calls can't do here.

**4. Within two seconds.** Polls every five minutes, and jobs that come in one second after one.
- *poll-and-run* ❌: what is due is sent at the next poll, 300 s late, and the job for every minute runs every five.
- *look-ahead* ❌: the poll sends what will be due before the next one, and the queue holds it back. But a job created
  after the poll and due before the next has to wait for that one: 300 s late again.
- *look-ahead-and-direct*: whoever creates such a job sends it straight away.
- Now two of them send. A poll that comes between writing a run down and sending it would send it as well, and it did: a
  task that should have been tried four times was tried eight. So the one who writes a run to send it claims it
  for ten seconds (`CreatedDuringAPollTest`).
- SQS counts delays in whole seconds. Rounded up, a run is up to a second late and never early.

**4b. Waiting its turn.** A worker with two slots; four runs for later, then one for now.
- *in-worker* ❌: a queue that can't hide messages, Kafka for one. The worker gets a run for later and stands there with it,
  and the one for now waits behind.
- *delayed*: the queue does the waiting. Nobody's hands are full.

**5. The hand-over breaks.** Send the message, mark the run: two systems, and a crash fits between them.
- *mark-then-send* ❌: marked as sent, and never sent.
- *ignore-failed* ❌: the right order. But SQS takes a batch of ten, answers 200, and says in the answer that it
  [didn't take three of them](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/APIReference/API_SendMessageBatch.html).
- *send-then-mark*: only what SQS took is marked, and the rest is sent again. After a crash some are sent twice. That is
  what "at least once" means, and episode 10 deals with it.
- A refused run has to be sent within the minute, not at the next poll in five: by then a job for every minute would have
  moved on and called it missed (`RecurringHandOverTest`).

**6. The watcher was away**, from eight until five past eleven.
- *current-hour* ❌: what was due at half past eight is in a partition that nobody opens again. A recurring job is dead
  from then on: its only run is in there.
- *from-cursor*: each shard remembers until when everything has been handed over. One-off jobs run, late. A job for every
  minute runs once, not 180 times, and the run it missed says MISSED. Kubernetes and
  [Airflow](https://airflow.apache.org/docs/apache-airflow/stable/core-concepts/dag-run.html) (by default) do the same.
- Two watchers may be catching up at once, one of them no longer entitled to. Whatever half-finished run one finds of the other's, it
  sends (`TakenOverTest`).

**7. One hour, one partition.** A run costs five write units: two for the transaction that creates it, then sent, running, done.
- *hour* ❌: 10,000 runs a second would be 50,000 write units a second on one key, and a partition takes 1,000.
- *hour-and-shard*: a hundred keys for each hour. The shard follows from the job's id, so whoever knows a run's id knows
  its key; with a random one, every status change would need the key sent along.

**7b. More than one watcher.** Three of them, so that one may fail.
- *all-read-all* ❌: whoever polls at the same moment sends the same runs. Up to three messages for each.
- *leased-shards*: each shard belongs to one watcher for 30 s at a time, and they share the shards evenly. One dies right
  before its poll: its leases run out, the others take over, and nothing is late, because everybody looks a minute
  further ahead than they need to.

**8. The worker dies.** While a worker has a run, SQS hides it from the others for a while. For how long?
- *short* ❌: 3 s in the test. A run of 8 s is started three times.
- *long* ❌: an hour. A dead worker's run is missing for an hour.
- *heartbeat*: 3 s, and another 3 for as long as the worker says it is still at it. The source also describes asking every
  worker whether it is well, and leases in the database; this is the lease, kept by the queue.

**9. Giving up.** A payout that will never work.
- *re-send* ❌: a new message each time, whose receive count says one. No pause grows, and nobody gives up.
- *visibility*: the same message, hidden for 5, 25 and 125 s. After the fourth attempt SQS moves it to the dead-letter
  queue, schedule-service reads that, and Ada sees FAILED with the last error (in words meant for her: `ErrorsShownTest`). It also works for a task that kills its worker,
  where there is no exception to catch and nobody left to count.

**10. Twice, but only one email.** The worker dies right after sending.
- *none* ❌: two emails.
- *check-table* ❌: a table of what has been done, looked at first. It stops a second message. But sending and writing are
  two systems again, and the worker died between them: two emails.
- *idempotency-key*: every attempt carries the run's id, and whoever sends the emails remembers it along with the email. If
  the other side can't do that, and plain SMTP can't, then "at least once" is the best there is, or "at most once": choose by
  task.

**11. News in the wrong order.** A standard queue doesn't keep the order.
- *last-arrival* ❌: the first attempt's "failed" comes after the second one's "done", and the run says RETRYING for ever.
- *by-attempt*: only news is written: a later attempt, or a later step of the same. Done is final.
- With schedule-service down, the runs that have been handed over still happen, and it hears of them later
  (`ScheduleServiceDownTest`).

**12. Slow jobs in front.** Four slots; reports that take ten seconds each, and then emails.
- *shared* ❌: four reports, and nobody left for the emails.
- *by-class*: slots of their own for quick and for slow tasks, each with its own queue.

**12b. Everybody's midnight.** 1,000 jobs for the full hour, whose users don't mind a quarter of an hour (`"windowMinutes": 15`).
- *none* ❌: 1,000 in one second, whatever they said.
- *random* ❌: at most five or so in a second. Then a watcher dies between sending a run and marking it (episode 5). The next one does it
  again and writes down the next run again, at another random time. Now the job has two next runs, and it runs twice an hour
  from then on.
- *by-job*: the place in the window follows from the job's id. Spread just as well, and always the same for the same job, so doing it
  again changes nothing. It also keeps the runs of a daily job a day apart.
- [EventBridge Scheduler](https://docs.aws.amazon.com/scheduler/latest/UserGuide/schedule-types.html) has such windows; Google's
  cron lets users write `?` for "whenever in this hour", and
  [works the time out from the job](https://sre.google/sre-book/distributed-periodic-scheduling/) as well.

## Contracts

API and message specs are in [`contracts/`](contracts/README.md). The tests are in `system-tests/`: every instance is its own
Spring context, on its own port, in one JVM, with DynamoDB Local and ElasticMQ in Testcontainers. Contracts about minutes
and hours give schedule-service a clock that only the test moves (`SimulatedTime`); when a run starts is then the time on that
clock plus the message's delay.

| Contract | Asserts |
|---|---|
| `DueContract` | at most two items read for each run that is due |
| `UserRunsContract` | read units for one user's runs don't grow with everybody else's |
| `NextRunContract` | the next runs start while one is stuck, and after one has failed |
| `ZoneContract` | local time stays the same across both clock changes; once a night |
| `OverlapContract` | one run of a job at a time, also between its attempts; a dead worker doesn't block the job |
| `DispatchContract` | every run of a quarter of an hour starts within 2 s, none early |
| `WaitingContract` | a run for now starts before four for later |
| `HandOverContract` | every run is sent, after a crash before or after sending, a half-refused batch, and with SQS down |
| `CatchUpContract` | one-off runs of three missed hours are sent; a recurring job runs once and goes on |
| `RunKeyContract` | no partition key above 1,000 write units a second, scaled to 10,000 runs a second |
| `WatchersContract` | one message a run with three watchers; none late after one has died |
| `VisibilityContract` | a dead worker's run is done soon; a long one is started once |
| `RetryContract` | four attempts, growing pauses, then FAILED with its error, also if the worker dies every time |
| `EffectsContract` | one email after a crash, and after a second message |
| `OutcomesContract` | older news changes nothing |
| `QueuesContract` | emails are sent while reports have every slow slot |
| `SpreadContract` | 1,000 runs of one hour, at most ten in a second; one run an hour, also after a crash |

```bash
./gradlew -p system-designs/job-scheduler build                          # everything that must pass
./gradlew :system-designs:job-scheduler:system-tests:knownBroken         # watch the 22 ❌ options fail
```

Use JDK 25.0.3 or newer: before that, virtual threads could lose a timed wait
([news-feed](../news-feed) has the story).

## Run it

```bash
# Infra only (DynamoDB Local, ElasticMQ, Jaeger); then run the service you're working on from the IDE or bootRun
docker compose -f system-designs/job-scheduler/compose.yaml up -d
./gradlew :system-designs:job-scheduler:schedule-service:bootRun

# The whole system
./gradlew -p system-designs/job-scheduler bootBuildImage
docker compose -f system-designs/job-scheduler/compose.yaml --profile app up -d

curl -H 'X-User-Id: ada' -H 'Content-Type: application/json' localhost:7400/v1/jobs \
     -d '{"task":"send-email","parameters":{"to":"ada@example.com"}}'                                    # now
curl -H 'X-User-Id: ada' -H 'Content-Type: application/json' localhost:7400/v1/jobs \
     -d '{"task":"build-report","cron":"0 10 * * *","zone":"Europe/Berlin","overlap":"skip","windowMinutes":15}'
                                                                                                         # every day at ten
curl -H 'X-User-Id: ada' localhost:7400/v1/runs                                                          # how are they?

curl -X PUT localhost:7404/rules/pay-out -H 'Content-Type: application/json' -d '{"status":503,"takesMillis":0}'
curl localhost:7404/calls                                                                                # what arrived

SCHEDULE_DISPATCH=look-ahead docker compose -f system-designs/job-scheduler/compose.yaml --profile app up -d     # an option
docker compose -f system-designs/job-scheduler/compose.yaml --profile app up -d --scale schedule-watcher=3
docker compose -f system-designs/job-scheduler/compose.yaml --profile app down
```

| What | Port on 127.0.0.1 |
|---|---|
| gateway | 7400 |
| schedule-service (7402 for a second one), worker-service, under `bootRun` | 7401, 7403 |
| outside | 7404 |
| DynamoDB Local, ElasticMQ | 8011, 9325 |
| Jaeger UI, OTLP | 16695, 4327 |

### Memory budget

| Container | Limit | JVM `-Xmx` | Idle | After the bursts |
|---|---:|---:|---:|---:|
| DynamoDB Local (data in memory) | 768 MB | 256 MB | 133 MiB | 288 MiB |
| schedule-api | 448 MB | 192 MB | 196 MiB | 269 MiB |
| schedule-watcher | 448 MB | 192 MB | 211 MiB | 228 MiB |
| worker-service | 448 MB | 192 MB | 219 MiB | 202 MiB |
| gateway | 384 MB | 128 MB | 179 MiB | 251 MiB |
| outside | 320 MB | 96 MB | 144 MiB | 192 MiB |
| Jaeger (traces in memory) | 512 MB | – | 19 MiB | 25 MiB |
| ElasticMQ (a native binary) | 128 MB | – | 27 MiB | 38 MiB |
| **Sum** | **3.4 GB** | | **1.1 GiB** | **1.5 GiB** |

Up and answering 7 s after `docker compose up`.

### One run, one trace

A payout for four seconds later, with the payout system answering 503, in [Jaeger](http://localhost:16695). The message
carries the `traceparent`, so all of it is one trace of 20 spans over four services:

```
      0 ms    86 ms  gateway            http post /v1/jobs
     10 ms    72 ms  schedule-service   http post /v1/jobs
     15 ms    15 ms  schedule-service   dynamodb TransactWriteItems      the job and its first run
     53 ms    24 ms  schedule-service   dynamodb UpdateItem              SENT
                     ... four seconds in the queue ...
   4086 ms    23 ms  worker-service     run pay-out                      attempt 1
   4092 ms     9 ms  schedule-service   outcomes                         RUNNING
   4094 ms     1 ms  outside            http post /tasks/{task}          503
   4104 ms     5 ms  schedule-service   outcomes                         RETRYING
                     ... five seconds hidden ...
   9129 ms    15 ms  worker-service     run pay-out                      attempt 2
```

## Results

Counts come from `./gradlew :system-designs:job-scheduler:system-tests:measure`; they don't depend on the machine.

**How often to poll?** 3,000 runs over ten minutes, ten shards, nobody looks ahead. Each poll begins a little before the last
one, for clocks that disagree and requests that were under way (`schedule.slack`).

| poll every | slack | queries | read units | times each run is read | latest start |
|---|---|---|---|---|---|
| 2 s | 60 s | 3320 | 5,553 | 29.6 | 1 s |
| 10 s | 60 s | 680 | 1,143 | 6.7 | 9 s |
| 60 s | 60 s | 130 | 285 | 1.9 | 59 s |
| 300 s | 60 s | 50 | 148 | 1.1 | 299 s |
| 2 s | 20 s | 3120 | 2,998 | 10.9 | 1 s |

Polling often is expensive, but not for the number of queries. Every poll reads the slack again: a minute of runs, every
two seconds, is each run 30 times. A smaller slack makes it cheaper, and the whole scheme more trusting of clocks. Five
minutes and a queue read each run about once and start it within a second.

**How many shards?** 5,000 runs of one hour, scaled to 10,000 a second.

| shards | predicted: 50,000 / shards | measured, busiest key | within 1,000 a second |
|---|---|---|---|
| 1 | 50,000 | 50,000 | no |
| 10 | 5,000 | 5,240 | no |
| 50 | 1,000 | 1,270 | no |
| 100 | 500 | 700 | yes |
| 200 | 250 | 430 | yes |

The busiest key gets more than its share by chance; with more runs that evens out. 50 shards would be the bare minimum
and leave no room at all.

**How many watchers?** 1,000 runs due, 30 shards, all watchers polling at the same moment.

| watchers | option | messages per run | times each run is read | runs sent by each |
|---|---|---|---|---|
| 1 | all-read-all | 1.00 | 1.00 | [1000] |
| 2 | all-read-all | 1.99 | 2.00 | [1000, 988] |
| 3 | all-read-all | 2.96 | 3.00 | [981, 1000, 976] |
| 1 | leased-shards | 1.00 | 1.00 | [1000] |
| 2 | leased-shards | 1.00 | 1.00 | [510, 490] |
| 3 | leased-shards | 1.00 | 1.00 | [341, 331, 328] |

**All at once.** Jobs that are all due at the same moment, as at midnight, and a task of 50 ms
(`load-tests/job-scheduler/measure.sh burst`).

| Slots | Jobs | Due | Predicted: jobs × 50 ms / slots | Started within 2 s | Half by | The last by | Sent twice |
|---:|---:|---|---:|---:|---:|---:|---:|
| 16 | 200 | at once | 0.6 s | 100% | 1.0 s | 1.6 s | 0 |
| 16 | 1,000 | at once | 3.1 s | 39% | 2.6 s | 4.9 s | 0 |
| 16 | 4,000 | at once | 12.5 s | 12% | 8.4 s | 16.3 s | 0 |
| **16** | **4,000** | **within a minute** | 12.5 s | **100%** | 0.5 s | 1.0 s | 0 |
| 64 | 200 | at once | 0.2 s | 100% | 0.8 s | 1.0 s | 0 |
| 64 | 1,000 | at once | 0.8 s | 100% | 1.0 s | 1.9 s | 0 |
| 64 | 4,000 | at once | 3.1 s | 33% | 3.0 s | 5.9 s | 0 |

Up to a second is SQS counting in whole seconds; from there on the slots decide. Scheduling isn't the bottleneck, doing the
work is: to start *n* runs of one moment within two seconds takes about as many slots as *n* × the length of a run / 1 s. Or a window of a
minute (episode 12b), which lets the same 16 slots start 4,000 in time. The prediction is a lower bound, since a slot also fetches, reports and deletes. (One run of the script, on 30 December 2026:
MacBook with 10 cores and 32 GB, Docker Desktop, everything on one machine, and other work going on beside it, with a load
average of 13 to 18. Take the shape from it, not the seconds.)

## Emulator fidelity

| Feature | Here | On AWS | How the episodes stay honest |
|---|---|---|---|
| Delays, visibility timeouts, receive counts, dead-letter queues | ElasticMQ has them (probed: 1.02, 2.02 and 3.03 s for delays of 1, 2 and 3) | [the same](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-message-timers.html), up to 15 minutes; a delay is a minimum | episodes 4b, 8, 9 |
| Part of a batch refused | never happens | [can](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/APIReference/API_SendMessageBatch.html) | episode 5's test takes three entries out of the request and reports them as failed |
| Messages delivered twice or out of order for no reason | no | [now and then](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/standard-queues-at-least-once-delivery.html) | episodes 10 and 11 send them like that themselves |
| Messages in flight | no limit | about 120,000 a queue | a calculation, not a test |
| Capacity units | DynamoDB Local reports them ([dynamodb module](../../key-technologies/dynamodb)) | [the same rules](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/read-write-operations.html) | episodes 2b and 7 count them |
| Throttling | none, and no partitions | 1,000 write units a second per partition | episode 7 scales a count; no test waits for a throttle |
| Consistency | every read is up to date | only if asked for; the index by user follows with a delay | reads that decide something ask for it |

## Known limits

- **"One at a time" is a lease.** A worker that stops for longer than its lease and then goes on, or that can't reach DynamoDB to
  renew it, can still have two runs at work for a while. Nobody can promise more without the other side's help: it would have to
  turn away whoever comes with an older lock.
- **Everybody's midnight** is only spread for jobs that have a window; the others start as fast as there are slots (see "All at once").
- **In flight.** Above an average run of 12 s at 10,000 a second, `runs-slow` would have to become several queues.
- **The number of shards** can't be changed while runs are waiting: a run's key is worked out from it.
- **After a crash while creating a job**, its first run can be up to a poll late, though not lost.
- **A long outage costs a query for every shard and hour**, 24 × 100 for a day.
- Creating a job has no idempotency key: a client that tries again creates two
  ([api-design, episode 5](../../core-concepts/api-design) adds one).
- No sign-in: `X-User-Id` is trusted. The gateway passes on 200 requests at once and reads each body first, so a slow sender
  holds no place, though still a connection. Every error is tried again, also those that will never go away, such as a 400.
- Runs are kept for ever; the source would move them to S3 after a year.

## Built in more depth in

| Idea | Module |
|---|---|
| Leases, heartbeats, poison jobs, queues by class | [long-running-tasks](../../engineering-patterns/long-running-tasks) |
| Partition keys, conditional writes, write sharding | [dynamodb](../../key-technologies/dynamodb), [scaling-writes](../../engineering-patterns/scaling-writes) |
| Two writes to two systems, and the outbox | [change-data-capture](../../key-technologies/change-data-capture), [webhooks](../webhooks) |
| Idempotency keys | [payment-system](../payment-system), [api-design](../../core-concepts/api-design) |
| Commit positions and why a log can't skip ahead | [kafka](../../key-technologies/kafka) |
| Timers that survive a crash, as a service | [temporal](../../key-technologies/temporal) |

## Further reading

- [Hello Interview: Design a Distributed Job Scheduler](https://www.hellointerview.com/learn/system-design/problem-breakdowns/job-scheduler),
  the breakdown this is built from
- [Distributed Periodic Scheduling with Cron](https://sre.google/sre-book/distributed-periodic-scheduling/), Google SRE book
- [Executing Cron Scripts Reliably At Scale](https://slack.engineering/executing-cron-scripts-reliably-at-scale/), Slack: one
  scheduler elected through Kubernetes, and the runs handed to the job queue
- [Dynein](https://github.com/airbnb/dynein), Airbnb's delayed job queue on DynamoDB and SQS (archived), with the same shape:
  schedules by shard and time
