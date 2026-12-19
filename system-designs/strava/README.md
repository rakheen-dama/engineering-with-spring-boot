# Strava: record a run anywhere, follow a friend live, see who went furthest

A fitness tracker in three Spring Boot services behind a gateway, plus the phones, built from Hello Interview's Strava
breakdown (see "Further reading"). The claims the build relies on are checked against primary sources, Strava's own
engineering blog first.

**Requirements.** Athletes start, pause, stop and save runs and rides; they see route, distance and time while moving;
they and their friends look at finished activities later. It must work where there is no network, show the athlete
figures that are right up to the second, and stay available rather than consistent. Scale, from the source: 10 million
activities going on at once, 100 million a day. Extensions: friends follow live, and leaderboards by country and time.

**The shape of the answer.** The phone does the work. It records, keeps its own copy safe, and shows the athlete their
figures without asking anybody; when the run is over it sends everything at once. What is left for the servers is
small in requests and large in bytes. Live sharing is the opposite (a write every few seconds per athlete, none worth
keeping), so it lives apart, and so does the leaderboard, which can always be computed again.

## The services

```mermaid
flowchart LR
  PH["phones (stand-in) :8304<br/>recorder, journal, sync"] -->|"finished activity, in chunks"| GW[gateway :8300]
  PH -.->|"live points, best effort"| GW
  FR[friend] -->|"feed, activity, live poll, leaderboard"| GW
  GW --> AC[activity-service]
  GW --> LV[live-service]
  GW --> LB[leaderboard-service]
  AC --> PG[("Postgres: 4 activity shards")]
  AC -->|"routes older than 3 months"| S3[("RustFS")]
  AC -->|"outbox: strava.activities, strava.friendships"| K[("Kafka")]
  K -->|activities| LB
  K -->|friendships| LV
  LV --> R1[("Redis live:*")]
  LB --> PG2[("Postgres: leaderboard")]
  LB --> R2[("Redis board:*")]
```

| Service | Owns (data) | Exposes | Calls (sync) / consumes (async) | Why it's separate |
|---|---|---|---|---|
| gateway | – | all `/v1/**`, `/demo/` | the three services | one entry point; `/internal/**` stays off the edge |
| activity-service | activities, routes, athletes, friendships: shard databases `activity_0..3`, RustFS bucket `routes` | save, feed, an activity with its route; `strava.activities`, `strava.friendships` | nothing (the ❌ options of episodes 9 and 10 call the others) | the durable record: about 1,160 saves a second at the source's scale, and nearly all of the bytes |
| live-service | live sessions and its copy of friendships: Redis keys `live:*`, expiring | a phone's update, a friend's poll | consumes `strava.friendships` | 10 million athletes every 5 s are 2 million writes a second, all disposable. It can be down without an activity losing a point (episode 9) |
| leaderboard-service | a small copy of every activity (database `leaderboard`) and the boards (Redis keys `board:*`) | top K, an athlete's place | consumes `strava.activities` | a read model that can be behind, or gone, without stopping a save (episode 10). Strava moved its challenge leaderboards into their own service too |
| phone (stand-in) | a journal file per recording | the buttons: start, pause, stop, network, crash | the gateway | not part of the system but its most important client: the source's "client as an active participant" is code here, and can be crashed |

**The source argues for a single service,** and up to its second deep dive that is right: once the phone does the
recording, one Activity Service has little to do. The split here follows the two extensions. Live points are saved to
the database in the source; that brings back exactly the write load that recording on the phone removed.

### Data ownership and copies

- **Postgres:** one container, two users. `activity` owns the shard databases, `leaderboard` its own; neither may
  connect to the other's (`postgres/init.sql`, `WholeSystemTest`).
- **Redis:** one server, two ACL users. `live` may touch `live:*` only, `leaderboard` `board:*` only; neither may run
  `@admin` or `@dangerous` commands. Nothing is persisted: live sessions are disposable, and the boards are computed
  again from leaderboard-service's database (episode 11b).
- **Copies:**

| Copy | How it gets there | How old it may be |
|---|---|---|
| each activity's distance, type and day → leaderboard-service | outbox in the save's transaction → `strava.activities`, keyed by athlete | a relay run (200 ms) plus consumer lag; an outage is caught up on |
| friendships → live-service | outbox → `strava.friendships`, compacted | the same. A friend who was just removed can watch for that long. If Redis loses the copy, it is made again from the topic, and until it is whole nobody can follow anybody else |
| live points → friends' screens | polling | a poll interval, plus the 10 s the screen plays behind (episode 8b) |
| routes older than 3 months → RustFS | nightly job | moved, not copied (episode 7b) |

### Calls

| Arrow | Kind | Timeout / retries |
|---|---|---|
| phone → gateway, saving | sync | 2 s connect, 10 s read; 4 attempts per request with growing, jittered pauses, then the background sync goes on every 5 s. Safe because every request may be repeated (episode 5) |
| phone → gateway, live points | sync, best effort | 1 s connect, 2 s read, never repeated; sent from threads of their own, so recording never waits |
| gateway → services | sync | 2 s connect, 5 s read, 30 s for sending and answering together, no retry; 502 if the service can't be reached, 504 if it is too slow |
| friend → live-service | polling | the next poll is the retry |
| activity-service → Kafka | async, from the outbox | the relay tries again until Kafka takes it; a save waits for neither Kafka nor the consumers (`KafkaDownTest`) |
| leaderboard-service, live-service ← Kafka | async | an event that can't be applied is tried every second until it can (Spring Kafka's default gives up after ten attempts) |
| activity-service → live-service, leaderboard-service | sync, only the ❌ options of episodes 9 and 10 | 1 s connect, 2 s read, no retry |

## Episodes

| # | Episode | Services | Options (❌ = broken on purpose) | Status |
|---|---|---|---|---|
| 1 | Baseline: record online, save, a friend opens it | all | the source's first design: a request per point | ✅ |
| 2 | Pauses | activity | `activity.stats`: endpoints ❌, segments | ✅ |
| 3 | The friends feed | activity | `activity.feed`: offset ❌, keyset | ✅ |
| 4 | No signal, dead battery (deep dive 1) | phone | `phone.recording`: online ❌, memory ❌, journal | ✅ |
| 5 | The lost reply (deep dive 1) | phone, activity | `phone.sync`: append ❌, idempotent | ✅ |
| 6 | What a route costs (deep dive 2) | activity | `activity.routes`: rows ❌, packed | ✅ |
| 7 | The shard key (deep dive 2) | activity | `activity.sharding`: day ❌, athlete | ✅ |
| 7b | Archiving old routes (deep dive 2) | activity, RustFS | `activity.archive`: delete-first ❌, copy-then-switch | ✅ |
| 8 | Following live (deep dive 3) | live | `live.poll`: full-route ❌, since-cursor | ✅ |
| 8b | A runner who doesn't jump (deep dive 3) | phone (the viewer) | `phone.playback`: latest ❌, buffered | ✅ |
| 9 | live-service down (cross-service failure) | activity, phone, live | `activity.route-source` + `phone.upload-route`: live + false ❌, device + true | ✅ |
| 10 | Getting a save to the leaderboard (cross-service failure) | activity, leaderboard | `activity.publish`: direct ❌, outbox | ✅ |
| 11 | Reading a leaderboard (deep dive 4) | leaderboard | `leaderboard.read`: query ❌, nightly ❌, sorted-set | ✅ |
| 11b | Duplicates, edits, deletes, a Redis that forgot (deep dive 4) | leaderboard | `leaderboard.apply`: increment ❌, recompute | ✅ |
| 12 | The last 7 days, by country (deep dive 4) | leaderboard | `leaderboard.window`: activity-scan ❌, day-buckets | ✅ |

### What each episode shows

**1. Baseline.** The phone creates the activity, sends every GPS point as it comes, and sets the state to COMPLETE. A
friend finds the run in the feed and opens it; a stranger gets a 404. With a good network and no pauses, all of it is
right. Half an hour costs 363 requests. (`WholeSystemTest` runs the finished system the same way.)

**2. Pauses.** Ten minutes' run, a pause in which the athlete takes a bus for two kilometres, ten more minutes.
- *endpoints* ❌: end minus start, and every two neighbouring points joined. 35 minutes instead of 20, and 2,000 m too
  many.
- *segments*: the log of STARTED and PAUSED cuts the run into pieces; only time and distance inside a piece count. The
  source does this for time. The distance across the pause needs the same cut.
- The times in the log are the phone's. A run recorded offline on Monday may arrive on Thursday, so the time a request
  arrives says nothing. (A real phone takes one wall-clock reading at the start and counts on with its monotonic clock:
  the wall clock can be corrected mid-run.)

**3. The friends feed.** Ben scrolls through a hundred activities while his friends keep saving more.
- *offset* ❌: each new activity pushes one he has seen onto the next page: 110 rows shown, 100 different ones. The last
  page read 110 rows to show 10.
- *keyset*: "what comes after this activity", `(ended_at, id) < (…, …)`. Each once, and a deep page costs what the first
  one does. (Rows read are the rows the shards return to the service.)
- The source's SQL pages without any `ORDER BY`; PostgreSQL then promises no order at all between pages. Both options
  here have one.
- Friends live on different shards (episode 7): each shard is asked for its newest few and the answers are merged. Inside
  a shard, `CROSS JOIN LATERAL` takes a few index entries per friend instead of sorting all their activities.

**4. No signal, dead battery.** Half an hour's run, once with ten minutes out of reach, once with a phone that dies.
- *online* ❌: 120 of 361 points are missing after the dead zone.
- *memory* ❌: record on the phone and upload at the end. The dead zone costs nothing, the dead battery costs the run.
- *journal*: memory, plus a file that is added to every 10 s. A crash loses at most the last 10 s. `JournalRecordingTest`
  also cuts a line in half (the power went during a write) and finishes a run in a valley, dead before it was saved.
- Two requests instead of 363. And the athlete's screen never asked the server anything.

**5. The lost reply.** The server saved the points; its answer got lost; the phone can't tell. The contract loses the
first reply to every kind of request.
- *append* ❌, the source's API: "create" and "add" happen again when they are sent again. 8,249 m for a run of 5,403 m,
  and an empty twin of the activity left behind.
- *idempotent*: the phone names everything. The activity's id is made on the phone (a UUIDv7), points have positions, and
  completing says how many there must be. A gap is answered with 409 and the first missing position, not saved as a
  shorter run. The phone deletes its copy only after a 200.
- A deleted activity stays as a row, so a phone that never heard of its success can't bring it back.
- An upload that nobody goes on with is forgotten after 30 days (`UploadSweep`). Nothing is lost if the phone does come back:
  it still has its copy, is told that everything from point 0 is missing, and starts again (`UploadSweepTest`).

**6. What a route costs.** The source counts 24 bytes a point (two coordinates and a time) and gets 547 TB a year.
- *rows* ❌: 120 bytes a point. The prediction: a 24-byte row header, a 4-byte line pointer and 48 bytes of columns
  (athlete, activity id, position, three numbers; `ada` is four bytes, a longer id costs more) make 76, and the primary key's entry another 40.
- *packed*: 5.5 bytes (about 4 once there are more than a few routes). One value per route, column by column, each number as the difference from what the last ones
  predict (`RouteCodec`). Nobody ever reads a single point. Strava keeps its streams on S3, one gzipped file each, and
  got about 15 times smaller files from a columnar format for its analysts.
- Positions keep six decimals (11 cm), times milliseconds.

**7. The shard key.** Two hundred athletes save a run on the same morning; four shards.
- *day* ❌: the source shards by completion time, "since the majority of our queries will want to see recent activities".
  That is the problem: 200 of 200 uploads, and nearly every read, go to one shard. (The option uses the day in the
  activity's UUIDv7, its start, so that a point and a read know the shard from the id alone.)
- *athlete*: 43, 47, 56 and 54. An athlete's own list reads one shard; the friends feed asks each shard that holds a
  friend, at most all of them.
- Time is still the right key for something: the partitions inside a shard (7b).

**7b. Archiving old routes.** `routes` is partitioned by month; a nightly job moves months older than three to object
storage and drops the partition. The contract crashes the job after each of its steps in turn.
- *delete-first* ❌: take a batch out, then upload it. The first crash loses six routes.
- *copy-then-switch*: upload, read back, point the activity at the copy, and drop the month at the end. At every step the
  row points at a whole route, and every step can be repeated. A run that was in a drawer since June gets its partition
  back for a night.
- `CopyThenSwitchArchiveTest` also drops a month under a save that is about to write to it (the save makes the partition
  again), and deletes an activity while storage is away (the next night's job removes the object).
- The source's third tier (slower disks for months 3 to 12) is left out: it would be the same move twice.

**8. Following live.** Ben polls as often as Ada's phone reports, the source's choice over WebSockets: the next point is
due in a few seconds, so there is nothing a push would tell him earlier.
- *full-route* ❌: each poll brings the route so far. 361 points recorded, 65,341 sent: n(n + 1) / 2.
- *since-cursor*: each poll says what it has seen. 361 sent. The cursor counts *arrivals*, not positions: a point
  overtaken on its way would otherwise be "before" a cursor that has passed it, and never come.
- Who may follow whom is a copy in a Redis without persistence. `SinceCursorPollTest` empties it: friends can
  follow again within seconds, and somebody who was turned away never can, although the topic still has their old yes.
- Strava's own live sharing (Beacon) updates about every 15 s.

**8b. A runner who doesn't jump.** The demo page shows both side by side (below).
- *latest* ❌: still for 4.9 s, then 15 m in one frame.
- *buffered*: drawn where the runner was 10 s ago, between two points that are both here. Never still.
- How far behind is enough? The time between two points plus how long one takes to be fetched. The source's 5 to 10 s
  holds while polls are timed to come just after the points do; see "Results" for where it stops holding.

**9. live-service down.** Minutes 10 to 15 of a shared run.
- *live* ❌: the server has the points already, so the phone doesn't upload them again. 301 of 361 are saved.
- *device*: the phone's copy is the record. Friends miss five minutes, the saved run misses nothing.

**10. Getting a save to the leaderboard.** leaderboard-service is down while somebody saves a run.
- *direct* ❌: save, then call. The save works, the call fails, and the run is never counted.
- *outbox*: the event is a row in the save's own transaction. It is delivered late, at least once.

**11. Reading a leaderboard.** The all-time top ten of 300 activities, read 20 times.
- *query* ❌: 6,000 rows read: everybody's activities, for every reader.
- *nightly* ❌: 200 rows, the ones shown. This morning's run is missing until tomorrow.
- *sorted-set*: no rows at all, and a new run shows within seconds.

**11b. Duplicates, edits, deletes.** The source adds each activity with `ZINCRBY` and names keeping Redis right as the
open challenge.
- *increment* ❌: an event that comes twice counts twice. A run corrected to a ride is added to the rides and stays in the
  runs. A Redis that restarts empty has nothing to be filled from.
- *recompute*: an event only says that something about an athlete changed, as in Strava's segment leaderboards. Their
  total is added up again from leaderboard-service's own table and written as it is. Any event can come again.
- The boards are written before the transaction commits. After it, a crash in between would leave the old board of a
  corrected run wrong for good: the repeated event would find the correction already saved.

**12. The last 7 days, by country.**
- *activity-scan* ❌, the source's option: activities by time in a sorted set, each with a hash, added up in the service.
  Right, with one `HGETALL` per activity of the week: 211 commands and 24 KB a read, for 300 activities.
- *day-buckets*: one board per day, merged inside Redis (`ZUNIONSTORE`) and kept for 5 s. One script call, 0.5 KB.
- Strava's challenge leaderboard had an O(N) `HGETALL` in one of its paths, and on good Saturdays it took Redis down. They
  moved to MySQL, partly because a board of a million athletes took a day to rebuild. `ZUNIONSTORE` is O(N) as well,
  over athletes: once every 5 s here, not once per reader.
- A run counts on the day it was run, not the day it arrived.

## Contracts

API and event specs are in [`contracts/`](contracts/README.md). The tests are in `system-tests/`: every service in its
own Spring context, on its own port, in one JVM, with Postgres, Kafka, Redis and RustFS in Testcontainers. The phones'
GPS and buttons carry simulated times, so an hour's run takes as long as its requests.

| Contract | Asserts |
|---|---|
| `PauseContract` | seconds in motion, and metres, with a bus ride in the pause |
| `FeedContract` | each of 100 activities shown once while friends keep saving; rows read for a deep page |
| `RecordingContract` | points saved after a dead zone; points lost to a dead battery, and from when |
| `LostReplyContract` | one activity, the recorded route, the leaderboard's metres, and an empty journal folder |
| `RouteStorageContract` | `pg_total_relation_size` per point ≤ 24 |
| `ShardKeyContract` | no shard holds more than 40% of a day's uploads; the feed still finds everything |
| `ArchiveContract` | every route opens after a crash at each step; the old month has left Postgres |
| `LivePollContract` | points sent ≤ 110% of points recorded; a stranger sees nothing |
| `PlaybackContract` | no freeze of a second, no jump of three steps, in 100 ms frames |
| `LiveDownContract` | the saved route is the recorded one |
| `LeaderboardDownContract` | a run saved during the outage is counted after it |
| `LeaderboardReadContract` | rows Postgres read per answer; a new run within seconds |
| `BoardUpdatesContract` | an athlete's metres after a duplicate, an edit, a delete, a lost Redis |
| `WindowContract` | every window right against the test's own sum; commands Redis ran per read |

```bash
./gradlew -p system-designs/strava build                          # everything that must pass
./gradlew :system-designs:strava:system-tests:knownBroken         # watch the 16 ❌ options fail
```

## Run it

```bash
# Infra only (Postgres, Kafka, Redis, RustFS, Jaeger); then run the service you're working on from the IDE or bootRun
docker compose -f system-designs/strava/compose.yaml up -d
./gradlew :system-designs:strava:activity-service:bootRun

# The whole system
./gradlew -p system-designs/strava bootBuildImage
docker compose -f system-designs/strava/compose.yaml --profile app up -d
docker compose -f system-designs/strava/compose.yaml --profile app down -v
```

**The demo page:** http://localhost:8300/demo/. Start a ride on Ada's phone and watch Ben's two screens; drag the delay
down; cut the network, pull the battery, stop and save.

The same by hand. Who is asking is the `X-Athlete-Id` header, trusted as it is (authentication is out of scope); what that
athlete may write is checked: only their own. Activity ids are made on phones and friends see them, so everything is stored
under the athlete *and* the id; and nobody can make themselves somebody's friend (`OthersDataTest`).

```bash
G=http://localhost:8300; P=http://localhost:8304/phones/ada
for a in ada ben; do curl -X PUT $G/v1/athletes/$a -H "X-Athlete-Id: $a" -H 'Content-Type: application/json' -d '{"country":"ZA"}'; done
curl -X PUT -H 'X-Athlete-Id: ada' $G/v1/friendships/ada/ben     # each accepts the other
curl -X PUT -H 'X-Athlete-Id: ben' $G/v1/friendships/ben/ada
curl -X POST "$P/start?type=RIDE"                      # the simulated athlete sets off, a point every 2 s
curl -H 'X-Athlete-Id: ben' $G/v1/athletes/ada/live    # Ben follows
curl -X POST "$P/network?online=false"                 # into the valley: the phone goes on recording
curl -X POST "$P/crash"                                # battery out, and in again
curl -X POST "$P/network?online=true"
curl -X POST "$P/stop"                                 # saved by the background sync within 5 s
curl -H 'X-Athlete-Id: ben' $G/v1/feed
curl "$G/v1/leaderboards/RIDE?region=ZA&window=week"
```

| What | Where |
|---|---|
| gateway, demo page | 8300 (published) |
| activity / live / leaderboard-service | 8301 / 8302 / 8303 (bootRun only) |
| phones | 8304 (published) |
| Postgres, Kafka, Redis, RustFS | 5462, 9102, 6399, 9030 |
| Jaeger | http://localhost:16692 (OTLP/HTTP 4324) |

## Results

Apple M1 Pro (10 cores, 32 GB), Docker Desktop. Everything below comes from `load-tests/strava/measure.sh`.

### Counts and simulated times

No load and no clock: these come out the same on any machine, apart from random ids. Predictions stand next to them.

**What a dead zone costs (episode 4).** An hour's run, 721 points.

| Out of reach | online ❌: points lost | requests | journal: points lost | requests |
|---:|---:|---:|---:|---:|
| 0% | 0 | 723 | 0 | 2 |
| 10% | 72 | 651 | 0 | 2 |
| 50% | 360 | 363 | 0 | 2 |
| 90% | 648 | 75 | 0 | 2 |

**What a dead battery costs (episode 4).** Fifty rides (a point every 2 s), each phone dying at a random moment. On
average half an interval is lost; what saves the battery is the number of writes.

| Journal written every | Writes in an hour | Lost: mean | most |
|---:|---:|---:|---:|
| 5 s | 720 | 2.2 s | 4 s |
| 10 s | 360 | 4.5 s | 8 s |
| 30 s | 120 | 14.3 s | 28 s |
| 60 s | 60 | 28.7 s | 58 s |

**Bytes per point (episode 6).** 60,000 points in all. At about 4 bytes a point instead of 24, the source's 547 TB a
year would be about 90 (an estimate from simulated routes: real GPS is noisier in ways a simulation isn't).

| Points per route | rows ❌ (predicted: 116) | packed |
|---:|---:|---:|
| 300 | 119 | 4.1 |
| 600 | 119 | 4.2 |
| 3,000 | 118 | 3.8 |

**One day's uploads over the shards (episode 7).** 1,000 athletes, one run each.

| Shards | day ❌: busiest shard | athlete: busiest shard | an even share |
|---:|---:|---:|---:|
| 2 | 100% | 53% | 50% |
| 4 | 100% | 27% | 25% |
| 8 | 100% | 14% | 12.5% |

**Points sent to one friend who polls as often as points come (episode 8).** The prediction for full-route,
n(n + 1) / 2, is exact.

| Run | Points | full-route ❌ | since-cursor |
|---:|---:|---:|---:|
| 10 min | 120 | 7,260 | 120 |
| 30 min | 360 | 64,980 | 360 |
| 60 min | 720 | 259,560 | 720 |
| 120 min | 1,440 | 1,037,520 | 1,440 |

**How far behind is enough (episode 8b).** The longest the runner stands still on the friend's screen. Points come every
5 s, polls 2 s after a point is due. A point that takes longer than those 2 s has missed its poll and waits for the next,
7 s after it was recorded. The delay needed is 5 s between points plus 2 or 7 s until the fetch; a shorter one freezes
for the difference.

| A point arrives after up to | Needed | 0 s behind | 4 s | 6 s | 8 s | 10 s | 12 s |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 2 s | 7 s | 4.9 s | 2.9 s | 0.9 s | – | – | – |
| 4 s | 12 s | 9.9 s | 7.9 s | 5.9 s | 3.9 s | 1.9 s | – |

So the source's "one or two intervals" (5 to 10 s) is enough on a good network with polls timed to the points, and not on
a bad one.

**What one read of a leaderboard costs (episodes 11 and 12).** Activities of 10 days by 2,000 athletes; the merged week is
never reused here, the worst case for day-buckets.

| Activities | all time, query ❌: rows read | this week, activity-scan ❌: Redis commands | KB from Redis | day-buckets: commands | KB |
|---:|---:|---:|---:|---:|---:|
| 1,000 | 1,000 | 642 | 84 | 4 | 0.8 |
| 5,000 | 5,000 | 3,116 | 408 | 4 | 0.8 |
| 20,000 | 20,000 | 12,401 | 1,625 | 4 | 0.8 |

### Under load

k6 against the whole system in compose, each client waiting for its answer. activity-service and Postgres have one CPU
each (`compose.yaml`), one request in a hundred is traced. Single runs of 15 or 20 s: read the ratios, not the last digit.

**Saving half-hour runs (episode 4).** A request per point against one upload. The per-point column is requests divided
by the 363 a run takes.

| Phones at once | per-point ❌: runs/s | requests/s | one upload: runs/s | requests/s | runs/s, ratio |
|---:|---:|---:|---:|---:|---:|
| 4 | 2.3 | 819 | 195 | 390 | 86× |
| 16 | 5.8 | 2,117 | 332 | 665 | 57× |
| 64 | 4.6 | 1,653 | 312 | 624 | 68× |

An upload carries 181 times fewer requests and saves 60 to 90 times as many runs: each of its requests does more work.

**Friends polling a live ride (episode 8).** 32 at a time, each up to date but for the newest point.

| Points so far | full-route ❌: polls/s | KB per poll | p99 | since-cursor: polls/s | KB per poll | p99 |
|---:|---:|---:|---:|---:|---:|---:|
| 100 | 2,989 | 7.3 | 33 ms | 5,342 | 0.3 | 17 ms |
| 1,000 | 625 | 71.6 | 124 ms | 5,817 | 0.4 | 14 ms |
| 4,000 | 191 | 288 | 270 ms | 6,430 | 0.4 | 12 ms |

**Reading the all-time top ten (episode 11).** 32 readers at a time.

| Activities | query ❌: reads/s | p50 | sorted-set: reads/s | p50 |
|---:|---:|---:|---:|---:|
| 1,000 | 595 | 83 ms | 5,705 | 5 ms |
| 20,000 | 151 | 201 ms | 5,816 | 5 ms |
| 100,000 | 32 | 996 ms | 6,101 | 4 ms |

From 20,000 on, reads × activities stays at about 3 million: so many rows a second this one Postgres core adds up,
however they are shared out among readers. The sorted set's readers are held back by the gateway and HTTP, not by its size.


### A stall in the gateway

The first load runs had a 504 in every few thousand uploads, with no slow query and no lock behind it. Sent straight to
activity-service, 29,852 requests had none. Thread dumps of the gateway during a stall showed why: the thread passing the
request body on was parked in Spring's `OutputStreamPublisher`, waiting for the JDK's `HttpClient` to ask for more, and
nobody was going to. It is a missed wake-up, reported to Spring by somebody else in the same week
([#37905](https://github.com/spring-projects/spring-framework/issues/37905), open as of 7.1.1). A body that goes out in one
piece can't meet it, and the gateway passes bodies on in pieces of 8 KB, so size decides. With a stub behind the gateway:

| Body | Requests | Stalled |
|---:|---:|---:|
| 1, 2 and 8 KB | 200,000 each | 0 |
| 30 KB | 200,000 | 75 |
| 100 KB | 20,000 | 2 |
| 1 MB | 20,000 | 6 |

**The first cure was worse than the illness.** Taking each body into memory and sending it in one piece ended the stalls.
Then 64 clients sent 1 MB each to a gateway with a 128 MB heap, as it has in `compose.yaml`: 811 of 873 requests failed, the
gateway out of memory. The stall would have cost a phone one retry (episode 5).

The gateway now uses Apache HttpClient, which writes a body on the request's own thread as it comes in (`ProxyClient`): no
stall in 200,000 requests of 30 KB, and no failure in 4,000 of 1 MB from 64 clients on the same heap. Its defaults are a
browser's, and five had to go: a cookie store shared by all callers, automatic retries, unpacking compressed answers, five
connections per service, and trusting a pooled connection that was used in the last 2 s. That one showed when
news-aggregator's suite restarted a service: the gateway sent the next requests into connections to the old instance, and
each came back as an error (`GatewayRestartTest`). The JDK's client had been sending such requests again without a word. Looking
before each use costs about a millisecond: with 4 phones sending point by point, the median request went from 2.8 to 4.4 ms.

And a read timeout isn't enough with this client: it doesn't run while a body is being written. A service that takes the
connection and then reads nothing kept the gateway writing, and the caller waiting, for ever. `ExchangeDeadline` ends the
whole exchange after 30 s with a 504 (`StuckServiceTest`; a review found it).

- There is no automated test of the stall. One that sent 8,000 uploads passed with and without the first cure, so it was
  thrown away; the load run counts failures and says why each failed.
- [top-k](../top-k) and [news-aggregator](../news-aggregator) take bodies of this size too, and have the same client now. The
  other gateways see small JSON only and keep the JDK's.

## Memory budget

Every container has a limit and every JVM an `-Xmx` (`compose.yaml`). In use: `docker stats` after a ride, and after
the load runs.

| Container | Limit | After a ride | After load |
|---|---:|---:|---:|
| activity-service | 512 MiB | 231 | 219 |
| live-service | 384 MiB | 218 | 214 |
| leaderboard-service | 448 MiB | 249 | 246 |
| gateway | 384 MiB | 187 | 185 |
| phone | 384 MiB | 168 | 155 |
| Postgres | 512 MiB | 122 | 190 |
| Kafka | 768 MiB | 357 | 414 |
| Redis | 128 MiB | 13 | 16 |
| RustFS | 256 MiB | 22 | 21 |
| Jaeger | 512 MiB | 21 | 87 |
| **Total** | **4.2 GiB** | **1.6 GiB** | **1.7 GiB** |

## A trace

Jaeger (http://localhost:16692) shows a save as one trace: the phone's background sync → gateway → activity-service (two
`PUT`s: points, then complete) → the outbox relay → Kafka → leaderboard-service. The outbox row carries the
`traceparent`. Following live is one short trace per update and one per poll; nothing connects them, as nothing calls.

## Known limits

- The archive job assumes one instance at a time is worth having; two would do the same work twice, harmlessly.
- Days are UTC. A real leaderboard would use the athlete's own day.
- An athlete who moves keeps their old activities on the old country's board.
- The source's "recent activities" cache is left out: it calls it no priority itself, and
  [scaling-reads](../../engineering-patterns/scaling-reads) is about nothing else.

## Built in more depth in

| Here | There |
|---|---|
| keyset paging (3) | [news-aggregator](../news-aggregator), [api-design](../../core-concepts/api-design) |
| requests that can be repeated (5) | [api-design](../../core-concepts/api-design), [youtube](../youtube) (multipart uploads) |
| shard keys, resharding (7) | [data-modeling](../../core-concepts/data-modeling), [consistent-hashing](../../core-concepts/consistent-hashing) |
| tiers, dropping partitions (7b) | [timescaledb](../../key-technologies/timescaledb), [postgres](../../key-technologies/postgres) |
| polling, SSE, WebSockets (8) | [real-time-updates](../../engineering-patterns/real-time-updates) |
| the outbox (10) | [webhooks](../webhooks), [multi-step-processes](../../engineering-patterns/multi-step-processes) |
| top K over windows (11, 12) | [top-k](../top-k), [redis](../../key-technologies/redis) |

## Further reading

- Hello Interview, [Design a Fitness Tracking App Like Strava](https://www.hellointerview.com/learn/system-design/problem-breakdowns/strava):
  the breakdown this design follows.
- Strava Engineering:
  [Rebuilding the Segment Leaderboards Infrastructure, part 3](https://medium.com/strava-engineering/rebuilding-the-segment-leaderboards-infrastructure-part-3-design-of-the-new-system-39fdcf0d5eb4)
  (events as notifications, episode 11b),
  [Scaling Challenge Leaderboards for Millions of Athletes](https://medium.com/strava-engineering/scaling-challenge-leaderboards-for-millions-of-athletes-9ab09ef01381)
  (the `HGETALL` outages, episode 12),
  [From data streams to a data lake](https://medium.com/strava-engineering/from-data-streams-to-a-data-lake-b6ca17c00a23)
  (how routes are stored, episode 6).
- Strava's [upload API](https://developers.strava.com/docs/uploads/) (asynchronous, with duplicate detection),
  [moving time](https://support.strava.com/en-us/articles/15401804-moving-time-speed-and-pace-calculations) and
  [Beacon](https://support.strava.com/en-us/articles/15401829-strava-beacon).
- PostgreSQL: [LIMIT and OFFSET](https://www.postgresql.org/docs/18/queries-limit.html),
  [partitioning](https://www.postgresql.org/docs/18/ddl-partitioning.html),
  [page layout](https://www.postgresql.org/docs/18/storage-page-layout.html) (the 24 bytes in front of every row).
- Redis: [ZINCRBY](https://redis.io/docs/latest/commands/zincrby/),
  [ZUNIONSTORE](https://redis.io/docs/latest/commands/zunionstore/).
- [RFC 9562](https://www.rfc-editor.org/rfc/rfc9562) (UUIDv7).
