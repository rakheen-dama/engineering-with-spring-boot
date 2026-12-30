# Uber: a driver for every rider, one offer at a time

Ride hailing in three Spring Boot services behind a gateway, plus the city around them, built from Hello Interview's Uber
breakdown (see "Further reading"). The claims the build relies on are checked against primary sources, Uber's own
engineering blog among them.

**Requirements.** A rider asks what a trip would cost and requests it; a driver nearby is offered the ride, has ten
seconds to answer, and if it is a yes drives to the pickup. A match, or "no drivers", within a minute. Never two
offers at once for one driver, never two drivers for one ride. Scale, from the source: 10 million drivers whose phones
report every 5 seconds (2 million writes a second), and 100,000 requests from one place when a concert ends.

**The shape of the answer.** Three very different kinds of data. Where drivers are: an enormous number of writes, none
of which matters five seconds later. Who is on which ride: few writes, and none may be wrong. And how far each search
has got: a program that mostly waits for people to look at their phones, and must not be forgotten meanwhile. Each gets
its own service and its own kind of store.

A minute and ten seconds an answer make **six drivers who don't react the most a ride can afford**. Nearly every episode
is about not wasting one of those six.

## The services

```mermaid
flowchart LR
  R[rider] --> GW[gateway :8200]
  C["city (stand-in) :8204<br/>driver phones, push, maps"] -->|"pings, answers"| GW
  GW --> RS[ride-service]
  GW --> LS[location-service]
  RS -->|"distance, time"| C
  RS --> PG[("Postgres: rides")]
  RS -->|"outbox: uber.ride-requests,<br/>uber.ride-updates, uber.drivers"| K[("Kafka")]
  K -->|"requests, updates"| MS[matching-service]
  K -->|"who is on a ride"| LS
  MS <--> T[("Temporal")]
  MS -->|"who is near?"| LS
  MS -->|"offer it to X"| RS
  MS -->|push| C
  LS --> G[("Redis x3: geo:*")]
```

| Service | Owns (data) | Exposes | Calls (sync) / consumes (async) | Why it's separate |
|---|---|---|---|---|
| gateway | – | `/v1/**` | ride-service, location-service | one entry point; `/internal/**` stays off the edge |
| ride-service | fares, rides, offers, what each driver is doing (database `rides`) | estimate, request, look, cancel; a driver's answer, pickup, arrival; three topics | the maps API | everything that must never be wrong, in one database. A driver can accept while matching-service is down (`WholeSystemTest`) |
| location-service | the latest position of every driver (Redis keys `geo:*`) | a phone's ping; who is near | consumes `uber.drivers` | millions of writes a second, all disposable. It may lose everything and is right again within a heartbeat (episode 9) |
| matching-service | nothing: a search's progress is in Temporal | – | location-service, ride-service, push; consumes `uber.ride-requests`, `uber.ride-updates` | long waits for people, and it grows with a surge while the others don't |
| city (stand-in) | simulated drivers and their phones | the push provider, the maps API, and buttons: silent, offline | the gateway | not part of the system, but where most of the trouble comes from |

**Merged:** the source has a notification service. It would be one call to a push provider, without data or a load of its
own, so matching-service makes that call.

### Data ownership and copies

- **Postgres:** one container, two users. `ride` owns `rides`; `location` owns `locations`, which only episode 3's two ❌
  options use. Neither may connect to the other's (`postgres/init.sql`, `WholeSystemTest`).
- **Redis:** three independent servers. The user `location` may touch `geo:*` only, `matching` `match:*` only (the lock
  of episode 5 and the delay queue of episode 7, both off by default). Nothing is persisted.
- **Copies:**

| Copy | How it gets there | How old it may be, and what that costs |
|---|---|---|
| who is on a ride → location-service | outbox in the ride's transaction → `uber.drivers`, keyed by driver | a relay run (200 ms) plus consumer lag. An offer that is refused, never a second ride (episode 8). If Redis loses it, a driver on a ride looks free until their next event, at the same price |
| new rides → matching-service | outbox → `uber.ride-requests` | the same |
| answers and cancellations → matching-service | outbox → `uber.ride-updates` | the same. Only saves time: without it a decline is noticed when the window ends |
| drivers' positions → Redis | pings | at most 100 m or 20 s (episode 4); a phone that has been silent for 30 s is forgotten |

### Calls

| Arrow | Kind | Timeout / retries |
|---|---|---|
| gateway → services | sync: a person is waiting | 2 s connect, 5 s read, no retry; 502 if the service can't be reached, 504 if it is too slow. At most 200 requests at once; more wait up to 5 s, then 503. A request's body is read before it gets a place, so a slow sender holds none (`SlowSenderTest`) |
| ride-service → maps | sync: without it there is no price | 1 s connect, 2 s read, asked twice at most, then 503 |
| matching-service → location-service, ride-service | sync: the next step needs the answer | 1 s connect, 2 s read. A search that fails is looked at again after a second; an offer is repeated under the same id until the ride's minute is over |
| matching-service → push | sync, best effort | the same timeouts, two attempts. A lost push looks like a driver who doesn't answer |
| ride-service → matching-service, location-service | async, from the outbox: a request must not depend on them | the relay tries again until Kafka takes it; a consumer tries an event again every second until it can apply it |
| phone → location-service | sync, disposable | not repeated: the next ping is newer |

## Where the source was checked, and what came of it

| The source says | What we found | Effect here |
|---|---|---|
| A Redis lock with a TTL of 10 s keeps a driver from being assigned twice | Redis's own page: exclusive only if the work ends within the lock's validity time, and a failover can lose the lock | episode 5b: the database has the last word |
| A status in the database needs an in-memory timeout or a cron job to release it | not if the row says until when it is taken, and the next `UPDATE` looks at that | episode 5's `lease`, the default |
| Commit the Kafka offset once a match is found | a partition has one committed position, so everybody behind waits for one person's phone | ❌ in episode 6 |
| When the delayed message comes, move on if the ride is still unassigned | after a decline the ride is unassigned *and* the next driver is looking at it | ❌ in episode 7 |
| Lost positions are back within 5 seconds | only while everybody pings every 5 seconds, which the source's next deep dive ends | episodes 4 and 9 |
| PostGIS as an example of quad-trees | its default index is an R-tree on GiST | wording |
| $200k a day for 2 million writes a second in DynamoDB | AWS halved on-demand prices in November 2024: about half of that | wording |

Uber's own history is on the side of episode 5b. A driver's yes changes the trip and the driver; they used to coordinate
the two with a saga that could leave them disagreeing until somebody repaired it by hand, and moved to transactions on
Spanner.

## Episodes

| # | Episode | Services | Options (❌ = broken on purpose) | Status |
|---|---|---|---|---|
| 1 | Baseline: estimate, request, offer, accept, arrive | all | the source's first design | ✅ |
| 2 | The double tap | ride | `rides.request`: insert ❌, fare-once | ✅ |
| 3 | Who is nearby? (deep dive 1) | location | `location.store`: table ❌, gist-batched ❌, redis-geo | ✅ |
| 3b | Ghost drivers (deep dive 1) | location | `location.expiry`: none ❌, last-seen | ✅ |
| 4 | Fewer pings (deep dive 2) | the phones, location | `city.pings`: fixed ❌, distance-only ❌, adaptive | ✅ |
| 5 | One driver, one offer (deep dive 3) | matching, ride | `matching.offer-lock`: memory ❌, status ❌, redis-ttl, lease | ✅ |
| 5b | The late yes (deep dive 3) | ride | `rides.assign`: trust-lock ❌, conditional | ✅ |
| 6 | The surge (deep dive 4) | ride, matching | `rides.handoff`: direct ❌, outbox; `matching.intake`: commit-after-match ❌, commit-after-start | ✅ |
| 7 | The silent driver (deep dive 5) | matching | `matching.engine`: thread ❌, delay-queue-naive ❌, delay-queue, workflow | ✅ |
| 7b | The same silence for everybody (not in the source) | ride | `rides.no-answer`: ask-again ❌, rest | ✅ |
| 8 | Busy drivers in the way (a stale copy) | location, ride | `location.availability`: ignore ❌, events | ✅ |
| 9 | Nobody there, yet (cross-service failure) | matching, location | `matching.on-empty`: give-up ❌, keep-looking | ✅ |
| 10 | Sharding by place (deep dive 6) | location | `location.sharding`: by-driver ❌, home-cell ❌, cell-and-neighbours | ✅ |
| 11 | Everybody together (not in the source) | matching | `matching.assignment`: greedy ❌, batched | ✅ |

Left out: vertical scaling (the source dismisses it too), read replicas for positions (each has to apply every write, and
the writes are the load), and following the driver on the map (system-designs/strava has it).

### What each episode shows

**1. Baseline.** One rider, one driver, nothing going wrong: positions in a table, ride-service calling
matching-service, a loop in a thread that asks the nearest driver and waits. All of it works. `WholeSystemTest` runs the
finished system the same way, and checks its borders.

**2. The double tap.** "Request" was pressed and no answer came.
- *insert* ❌: pressed again, a second driver sets off for the same person; ten presses at once are ten rides.
- *fare-once*: a fare buys one ride, and a unique column says so. The app needs no idempotency key of its own: it
  already has a name for what it wants to buy.

**3. Who is nearby?** 40 drivers around the rider, 5,000 more at the same latitude all across the country.
- *table* ❌: the index narrows down one direction. 4,040 rows read to find 40 drivers, and about 400 bytes of write-ahead log
  for a ping that nobody will want in five seconds.
- *gist-batched* ❌: an index that knows two directions reads 40 rows. The pings are still written to disk, and until the
  next batch a driver who has driven 1,500 m is found where they were.
- *redis-geo*: overwritten in memory; nothing on disk, and the search sees the last ping.

**3b. Ghost drivers.** A GEO key is a sorted set of places, and Redis can't expire one member of it.
- *none* ❌: the nearest "driver" has gone home. Asking them costs the rider one of the six.
- *last-seen*: a second sorted set by time; whoever has been silent for 30 s is taken out inside the search's own script.
- `LastSeenTest` also has pings overtake each other. The phone counts them, so a late one changes nothing; an app that was
  started again gets a new session and may count from 1.

**4. Fewer pings.** An hour of a shift: 36 minutes parked, 15 in town, 9 on the motorway.
- *fixed* ❌, every 5 s: 721 pings, most of them from a parked car, and on the motorway the driver is up to 120 m from
  where they were said to be.
- *distance-only* ❌: 226 pings, never more than 95 m off. And 211 of 360 searches right next to the driver don't find
  them: to location-service, parked and switched off look the same.
- *adaptive*, 100 m or 20 s: 334 pings, 95 m, always found. The 20 s only work because they are less than episode 3b's 30:
  two settings in two services that belong together.

**5. One driver, one offer.** Twenty riders, five drivers who don't answer, two instances of matching-service.
- *memory* ❌: each instance has a lock of its own; drivers look at two offers at once.
- *status* ❌: "has an offer", written in the database, is seen by both. The timer that would erase it is in one of them. Restart
  them, and that driver never hears of a ride again.
- *redis-ttl*, the source's choice: a key that Redis deletes when the window ends. Works.
- *lease*, the default: the driver's row says *until when* it is taken, by the database's clock. Nobody has to release it:
  whoever comes later finds that the time has passed. The offer, the driver and the ride are in one database, and so is
  the answer. The deep treatment is in engineering-patterns/contention.

**5b. The late yes.** With the Redis lock, whose limits these are.
- *trust-lock* ❌: whoever answers must hold the lock, so write it down. Dee's yes to Ada was in a tunnel for longer than
  the window; meanwhile Ben's ride was offered to Dee, who said yes. Now Dee has two rides. The same when the lock got lost, and
  when Ada cancels in the same moment.
- *conditional*: one transaction checks the ride, the offer and the driver. The second one gets a 409. **A lock in front of it
  saves people from being asked for nothing; it isn't what keeps the books right.**

**6. The surge.** Eight people at the back exit, where the only drivers don't answer; 24 at the main gate, with 24
drivers. In the middle of it matching-service is restarted.
- *direct* ❌: ride-service calls, matching-service remembers in its threads. After the restart 27 to 29 of 32 riders look at
  "finding a driver" for ever.
- *commit-after-match* ❌, the source's choice: nothing is forgotten. But a partition has one position, and the eight silent
  searches stand in front of all four partitions: **0 of 24** riders at the main gate get one of the 24 waiting drivers.
- *commit-after-start*: the queue's work ends when somebody durable has taken over, a few milliseconds. 24 of 24.

**7. The silent driver.** Four drivers: one doesn't look, one says no, one says yes, the last is never needed. A restart
while the first is being asked.
- *thread* ❌: the search was on a stack.
- *delay-queue-naive* ❌: with each offer goes a message that comes back after the window. A decline can't call it back, so
  the message of the second offer arrives while the third driver is thinking, finds the ride unassigned, and asks the fourth.
- *delay-queue*: the message says which turn it is about.
- *workflow*, the default: the loop of the thread again, line by line, and Temporal writes down where it is. The two
  differ in who has to think of all this: here nobody does.

**7b. The same silence for everybody.** Two drivers nearest to the station have left their phones in the car; ten willing ones
stand a little further off. Five riders come out, one after the other.
- *ask-again* ❌: the window has ended, so the driver is free, and the nearest. Willing drivers leave with their riders, silent ones
  stay in front: ten offers into the void, ten windows waited, two for each rider. Our first bursts showed it before we
  understood it ("The concert is over").
- *rest*: left alone for two minutes, longer than any rider waits. Two offers, once each. It needs no new state: an answer
  empties the driver's row (episode 5's lease), so an offer that is still in it after its time is one nobody answered.
- Saying no isn't silence, and a late answer ends the rest: the ride is gone, but there is somebody at the phone
  (`RestTest`).

**8. Busy drivers in the way.** Twelve drivers loading suitcases at arrivals, one free a little further off.
- *ignore* ❌: the nearest ten are all on a ride and each has to say so: 12 refused offers.
- *events*: a copy of who is on a ride, from ride-service's outbox. None refused. With the copy stopped it is
  slower and never wrong: ride-service refuses, and the search goes on down the list.

**9. Nobody there, yet.** location-service restarts, or Redis loses every position.
- *give-up* ❌: "I found nobody" becomes "there is nobody", for everybody who asks in those seconds.
- *keep-looking*: there is a minute; look again each second, twice as far when nobody is there. After a lost Redis,
  parked drivers are back with their next heartbeat, within 20 s. Not 5: that is episode 4's price.

**10. Sharding by place.** 3,000 drivers in 60 by 60 km on three Redis servers, 150 riders.
- *by-driver* ❌: even, and every search asks all three.
- *home-cell* ❌: the world in Uber's H3 cells, each on one shard, and the rider's cell is asked. 10 of 150 aren't told of
  their nearest driver, who is across the border.
- *cell-and-neighbours*: every cell the circle touches. All 150 right, 1.47 shards a search.
- The cells' size is the whole design: see "Results". The hash picks a server for a *cell*, never for a driver.

**11. Everybody together.** Uber found that "closest" isn't "quickest" for everybody: they wait a few seconds and match a
group. Ada stands at 0 m, Ben at 600 m, drivers at 400 m and at -500 m.
- *greedy* ❌: Ada asks first and gets hers, the one Ben needs. 1,500 m of driving for the two.
- *batched*: riders of one region who ask within 2 s are one decision, made by one workflow per region (the Hungarian
  algorithm, `Pairing`). 700 m, the least there is. It costs every rider up to those 2 s.
- **A crowd** is where our first version failed. Each rider brought their ten nearest drivers, and in a crowd those are
  the same ten: ten people served per window, with 70 drivers standing there. Now the batch searches itself, for as many
  drivers as it has riders, and leaves out those who ride-service says are taken. The second version died of a single
  rider who cancelled, and took everybody behind them along. `BatchedTest` has both.

## Contracts

API and event specs are in [`contracts/`](contracts/README.md). The tests are in `system-tests/`: every service in its
own Spring context, on its own port, in one JVM, with Postgres, Kafka, three Redis servers and Temporal in
Testcontainers. Offers last 2 to 3 s there instead of 10, and `OfferLockContract` has its silent drivers asked again at once
(`ask-again`): it is about the lock alone. location-service's clock moves only when a test moves it.

| Contract | Asserts |
|---|---|
| `DoubleTapContract` | one ride and one driver after a repeated request, and after ten at once |
| `NearbyContract` | rows Postgres read per search, WAL bytes per ping, the last ping is found |
| `GhostContract` | who was asked, after a phone went silent |
| `PingContract` | pings in an hour, the worst distance from the last one, searches that miss the driver |
| `OfferLockContract` | no two offers open at once for a driver, by the database's clock; a driver is asked again after a restart |
| `LateYesContract` | one ride per driver and one answer per person: after the window, with the lock lost, against a cancellation (12 races) |
| `SurgeContract` | every ride ends; everybody at the main gate is matched |
| `SilentDriverContract` | who was asked, in which order, and never two at once |
| `SameSilenceContract` | offers to drivers who don't answer, over five riders |
| `BusyDriversContract` | offers refused before the free driver was asked |
| `NobodyYetContract` | matched after an outage of location-service, and after a Redis that forgot |
| `ShardingContract` | the nearest driver, against the test's own search; shards asked per search |
| `BatchContract` | metres driven to a street's two pickups, against the best possible |

```bash
./gradlew -p system-designs/uber build                          # everything that must pass
./gradlew :system-designs:uber:system-tests:knownBroken         # watch the 19 ❌ options fail
```

## Run it

```bash
# Infra only (Postgres, Kafka, Redis x3, Temporal, Jaeger); then run the service you're working on from the IDE or bootRun
docker compose -f system-designs/uber/compose.yaml up -d
./gradlew :system-designs:uber:ride-service:bootRun

# The whole system
./gradlew -p system-designs/uber bootBuildImage
docker compose -f system-designs/uber/compose.yaml --profile app up -d
docker compose -f system-designs/uber/compose.yaml --profile app down -v
```

A ride by hand. Who is asking is the `X-User-Id` header, trusted as it is (authentication is out of scope).

```bash
G=http://localhost:8200; C=http://localhost:8204; J='Content-Type: application/json'
curl -X POST "$C/drivers?count=40&silentPercent=25&rideSeconds=15"         # 40 drivers in Johannesburg, a quarter don't answer
FARE=$(curl -s -X POST $G/v1/fares -H 'X-User-Id: ada' -H "$J" \
  -d '{"pickup":{"lat":-26.2041,"lng":28.0473},"destination":{"lat":-26.1076,"lng":28.0567}}' | jq -r .fareId)
RIDE=$(curl -s -X POST $G/v1/rides -H 'X-User-Id: ada' -H "$J" -d "{\"fareId\":\"$FARE\"}" | jq -r .rideId)   # twice is fine
watch -n1 "curl -s $G/v1/rides/$RIDE -H 'X-User-Id: ada'"
curl -X POST "$C/drivers/driver-3?online=false"                            # a phone goes off; behaviour=SILENT also works
```

Every option can be chosen per run, e.g. `MATCHING_ENGINE=thread docker compose ... up -d` (`compose.yaml` lists them), and
`docker compose ... restart matching-service` in the middle of a search shows episode 7.

| What | Where |
|---|---|
| gateway | 8200 (published) |
| ride / location / matching-service | 8201 / 8202 / 8203 (bootRun only) |
| the city | 8204 (published) |
| Postgres, Kafka, Redis | 5463, 9103, 6403–6405 |
| Temporal | 7263; every search and its history: http://localhost:8263 |
| Jaeger | http://localhost:16694 (OTLP/HTTP 4326) |

**A trace** goes through all of it: the outbox row carries the request's `traceparent`, Temporal's interceptor the
workflow's. A ride whose first driver says yes: 29 spans in five processes, from `http post /v1/rides` over the relay, Kafka,
`RunWorkflow:MatchWorkflow`, the search, the batch and the offer to `http post /push/{driverId}`. When a driver doesn't
answer, there are ten quiet seconds and then the search, the batch and the offer once more.

## Results

Apple M1 Pro (10 cores, 32 GB), Docker Desktop. Everything below comes from `load-tests/uber/measure.sh`.

### Counts

No load, so these come out the same on any machine (random places and silences apart). Predictions stand next to them.

**What a ping costs (episode 3).**

| Store | Drivers | WAL bytes per ping | Redis scripts per ping |
|---|---:|---:|---:|
| table ❌ | 8,000 | 329 | – |
| gist-batched ❌, a batch per second | 8,000 | 197 | – |
| redis-geo | 8,000 | 0 | 1.8 |

At the source's 2 million pings a second the first line is about 650 MB of log every second. Batching saves commits, not rows. The
Redis store runs one script for the driver and one for the region, and a third when a border is crossed.

**What a search costs (episode 3)**, for the nearest ten, by Redis's own account:

| Drivers in the circle | `COUNT 10` (µs) | `COUNT 10 ANY` (µs) |
|---:|---:|---:|
| 100 | 21 | 9 |
| 1,000 | 94 | 7 |
| 10,000 | 958 | 7 |
| 100,000 | 9,321 | 7 |

`COUNT` limits the answer, not the work: Redis computes the distance to everybody in the circle and sorts them. `ANY` stops
early and gives ten drivers, not the nearest ten. Drivers outside the circle hardly matter: 13 µs with nobody else in the key,
23 µs with 100,000 others. So the radius starts at 3 km and grows only when nobody is there.

**Fewer pings (episode 4).** The same hour, with other settings.

| Policy | Pings | Worst error (m) | Longest silence (s) |
|---|---:|---:|---:|
| every 2 s | 1,801 | 30 | 1 |
| every 5 s ❌ | 721 | 120 | 4 |
| every 30 s | 121 | 870 | 29 |
| 50 m or 20 s | 739 | 45 | 19 |
| **100 m or 20 s** | **334** | **95** | **19** |
| 200 m or 20 s | 244 | 150 | 19 |
| 400 m or 20 s | 195 | 360 | 19 |

Below 100 m the motorway eats the savings; above 200 m the heartbeats are most of what is left.

**Drivers who don't answer (episode 7).** 200 rides with eight drivers each, a share *p* of them silent; six offers fit into
a ride's time.

| Silent | Offers per ride | predicted (1 − p⁶) / (1 − p) | Without a driver | predicted p⁶ |
|---:|---:|---:|---:|---:|
| 0% | 1.00 | 1.00 | 0.0% | 0.0% |
| 25% | 1.33 | 1.33 | 0.5% | 0.0% |
| 50% | 1.87 | 1.97 | 3.0% | 1.6% |
| 75% | 2.89 | 3.29 | 20.5% | 17.8% |

**How big is a region? (episode 10).** 20,000 drivers in 60 by 60 km, a radius of 3 km.

| Shard key | Regions per search | Shards asked, of 3 | of 16 | Fullest of 16 shards, against the average |
|---|---:|---:|---:|---:|
| driver ❌ | 1.0 | 3.00 | 16.00 | 1.1x |
| H3 resolution 4 | 1.3 | 1.19 | 1.31 | 5.9x |
| **H3 resolution 5** | **1.8** | **1.47** | **1.65** | **4.1x** |
| H3 resolution 6 | 3.5 | 2.27 | 3.36 | 2.1x |
| H3 resolution 7 | 11.0 | 2.97 | 8.05 | 1.3x |

Hashing small cells spreads neighbours over all servers, and the search is back to asking everybody. Large cells keep them
together, and a city becomes one server's problem. "The only time we ask several shards is at a boundary" depends on how much
of the map is boundary: with a radius of 10 km, resolution 7 touches 73 cells a search.

### The concert is over (episodes 6 and 11)

Everybody at one place asks in the same moment; one and a half drivers per rider within 1.5 km, a fifth of whom never
answer; offers last 10 s. One CPU each for ride-service and location-service, four partitions.

| Riders | `commit-after-match` ❌ (thread, greedy) | `commit-after-start` (workflow, batched), `ask-again` ❌ | the same, `rest` |
|---:|---:|---:|---:|
| 100 | 43 matched, median wait 25 s | 83, 6.3 s | **100**, 7.5 s |
| 500 | 49 matched, median wait 23 s | 398, 13 s | **498**, 20 s |

- **On the left the crowd doesn't matter:** 40 to 50 rides in a minute, whoever asks. Four partitions are four searches at a time.
  The prediction, partitions × 60 s ÷ time per match, makes that about 5 s a match: 2 s of thinking, and now and then ten
  seconds of silence. (With `ask-again` it was 27 rides, at 100 riders and at 500.)
- **In the middle, episode 7b's ❌.** With 100 riders the first offers go out after 3.4 s, 2 s of them the batch's window, and 80 people
  say yes. The other 20 riders are then asked to wait for silent drivers four times more, with willing ones a little further
  back. 17 of them end without a ride.
- **On the right** the second round goes to people who are awake: 78, then 17 of 22, then the last 5. The median is higher than in
  the middle because riders who got nobody there are not in it.
- 1,000 riders at once were tried before the last changes, not since: no claim.

The same bursts found what the contracts hadn't: a batch that could match ten riders at a time, one that died of a single
cancellation, and a gateway with 128 MB of heap that nothing kept from taking 500 requests at once (`InFlight`).

### Memory budget

| | Limit | Just started, a few rides | After the bursts |
|---|---:|---:|---:|
| gateway | 512 MB | 209 | 426 |
| ride-service | 448 MB | 213 | 310 |
| location-service | 448 MB | 219 | 323 |
| matching-service | 512 MB | 299 | 448 |
| city | 384 MB | 184 | 306 |
| Kafka | 768 MB | 383 | 454 |
| Temporal | 384 MB | 91 | 257 |
| Postgres | 256 MB | 50 | 128 |
| Redis x3 | 3 × 64 MB | 41 | 43 |
| Jaeger | 512 MB | 20 | 29 |
| **Total** | **4.3 GiB** | **1.7 GiB** | **2.7 GiB** |

## Known limits

- **The rest belongs to the lease.** With episode 5's `redis-ttl` nobody remembers who didn't answer.
- **A batch is one workflow per region**, so it takes riders only as fast as Temporal takes signals for one workflow. For
  the source's 100,000 in one place, a region's riders would have to be split over several batches.
- **Temporal is its dev server:** one process, one shard, state in memory. It outlives matching-service (episode 7), not itself.
  With its state in a file on a Docker volume it took 5 to 10 signals a second at the start of a burst. A real cluster is in
  key-technologies/temporal.
- **A Redis that forgets** also forgets who is on a ride. Until their next event those drivers look free, and offers to them
  are refused (episode 8's price).
- **Nearest is by straight line.** Uber ranks by travel time; the maps stand-in is asked for the price only.
- **Riders look, nobody tells them:** a rider's app polls. engineering-patterns/real-time-updates has the alternatives.

## Built in more depth in

| Idea | Where |
|---|---|
| Locks, leases, conditional updates | engineering-patterns/contention |
| GEO keys, TTL locks, what a failover loses | key-technologies/redis |
| Spatial indexes in Postgres | key-technologies/postgres |
| Partitions, commits, poison messages | key-technologies/kafka |
| Workflows, signals, timers, versioning | key-technologies/temporal |
| Outbox, change streams | engineering-patterns/multi-step-processes, key-technologies/change-data-capture |
| Delay queues with visibility timeouts | engineering-patterns/long-running-tasks |
| Hash rings and slots | core-concepts/consistent-hashing |
| Following somebody live | system-designs/strava |

## Further reading

- Hello Interview, [Uber](https://www.hellointerview.com/learn/system-design/problem-breakdowns/uber): the breakdown this is
  built from. Requirements, scale figures and the six deep dives are theirs; words, code and diagrams here are ours.
- Uber Engineering: [Uber's Fulfillment Platform](https://www.uber.com/en-GB/blog/fulfillment-platform-rearchitecture/),
  [Building it on Spanner](https://www.uber.com/en-US/blog/building-ubers-fulfillment-platform/),
  [H3](https://www.uber.com/en/blog/h3/), and how [matching](https://www.uber.com/us/en/marketplace/matching/) works.
- Redis: [distributed locks](https://redis.io/docs/latest/develop/clients/patterns/distributed-locks/),
  [GEOSEARCH](https://redis.io/docs/latest/commands/geosearch/).
- Kafka: [`KafkaConsumer`](https://kafka.apache.org/43/javadoc/org/apache/kafka/clients/consumer/KafkaConsumer.html), offsets and
  the committed position.
- PostGIS: [spatial indexes](https://postgis.net/docs/using_postgis_dbmanagement.html).
- Temporal: [timers](https://docs.temporal.io/workflow-execution/timers-delays),
  [workflow ids](https://docs.temporal.io/workflow-execution/workflowid-runid),
  [limits](https://docs.temporal.io/workflow-execution/limits). Its founders built its predecessor, Cadence, at Uber.
- AWS: [DynamoDB's price cut of November 2024](https://aws.amazon.com/about-aws/whats-new/2024/11/amazon-dynamo-db-reduces-prices-on-demand-throughput-global-tables).
