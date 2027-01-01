# Plan: uber

Source: `system-designs/uber` (episodes 1-11 + 3b, 5b, 7b, all ✅), read at `f33bf034`.
Status: approved by the user on 2026-12-30, with the recommended answers (see Decisions).

**Scope of this pass:** code, Docker Compose, and QA on Compose. Kubernetes, Helm and `DEPLOYMENT.md` come in a second pass.
The gaps below were found by reading the lesson's code, not by running it.

## Product

**Kerbline** (a working name, not checked for clashes) is ride hailing for one city. Riders get a fixed price and, within a minute, either a
driver or a clear "nobody is free". Drivers get one offer at a time and ten seconds to answer. A dispatcher can watch the searches.

**The browser is the phone for both riders and drivers**, as in Fellmark. The lesson's `city` stays as the outside world: the other drivers, the
push provider and the maps API.

## Choices

Everything the lesson runs by default stays; its README has the measurements.

| Concern | Options in the lesson | Kept | Why | Switch to … if |
|---|---|---|---|---|
| Repeated request | insert ❌ / fare-once | a fare buys one ride | ep 2 `FareOnceTest` | – |
| Positions | table ❌ / gist-batched ❌ / redis-geo | Redis GEO | ep 3: 0 WAL bytes per ping, against 329 | few drivers, history needed: PostGIS |
| Silent phones | none ❌ / last-seen | forgotten after 30 s | ep 3b `LastSeenTest` | – |
| When to ping | fixed ❌ / distance-only ❌ / adaptive | 100 m or 20 s | ep 4: 334 pings an hour, against 721 | the heartbeat must stay below 30 s |
| One offer per driver | memory ❌ / status ❌ / redis-ttl / lease | lease in the driver's row | ep 5 `LeaseTest` | offers and rides in different databases: redis-ttl |
| Accepting | trust-lock ❌ / conditional | one transaction decides | ep 5b `ConditionalTest` | – |
| Handing over requests | direct ❌ / outbox; commit-after-match ❌ / after-start | outbox, commit after start | ep 6: 24 of 24 matched, against 0 | – |
| Running a search | thread ❌ / delay-queue-naive ❌ / delay-queue / workflow | Temporal workflow | ep 7 `WorkflowEngineTest` | no Temporal: delay-queue |
| Drivers who don't answer | ask-again ❌ / rest | left alone for 2 min | ep 7b: 498 of 500 matched, against 398 | – |
| Busy drivers | ignore ❌ / events | copied from ride events | ep 8 `AvailabilityEventsTest` | – |
| Nobody there | give-up ❌ / keep-looking | look every second, up to 10 km | ep 9 `KeepLookingTest` | – |
| Shards | by-driver ❌ / home-cell ❌ / cell-and-neighbours | H3 cells on three Redis servers | ep 10: 1.47 shards asked per search | very dense city: smaller cells |
| Who gets whom | greedy ❌ / batched | 2 s batches per region | ep 11: 700 m driven, against 1,500 | thin demand: greedy saves the 2 s |

**Dropped:** every ❌ class, option property and one-implementation interface; the `locations` database; matching-service's Redis user, which only
off-by-default options used.

### Gaps to close (each with a test that fails first)

1. **A ride can stay "finding a driver" for ever** if matching-service or Temporal loses the search. Ride-service closes overdue rides itself.
2. **Searches and rides don't survive a restart.** Temporal keeps its state in memory, and there are no named volumes.
3. **Two estimates give one person two drivers.** Fix: one active ride per rider, enforced by the database.
4. **After a match, only the driver can end the ride.** If their phone breaks, both are stuck. Fix: either side can cancel before pickup.
5. **An offer in the last second still counts as "didn't answer"**, so the driver is rested for 2 minutes. Fix: no offers with less than 5 s left.
6. **A failed push also rests the driver.** During a push outage that hits every driver who is tried. Fix: withdraw the offer and move on.
7. **The 10 s wait starts after the push.** A slow push provider can cost the rider about 16 s. Fix: wait until the offer's own expiry.
8. **One lost heartbeat hides a parked driver** for about 10 s, because a failed ping counts as sent. Fix: repeat it after 2 s.
9. **Postgres being down answers 500** instead of 503.
10. **Location-service can't start** while any Redis server is down.
11. **Ride-service sends batches to topics it has just created** without waiting for their leaders (the problem #86 fixed in other modules).
12. **`X-User-Id` is believed from outside**, and `/internal/**` has no check. Fix: only the gateway sets the identity; services want a caller token.
13. **Unused estimates are kept for ever**, including where people are and where they go. Fix: delete them after a day.
14. **Matching-service stops as if it had crashed.** Fix: a graceful stop.
15. **After a crash of matching-service, new requests wait up to 45 s of their 60.** Kafka keeps the dead instance's partitions until its session ends.
    Found by the risk checks (measured, below), not by reading. Fix: a session of 10 s, a heartbeat every 3 s; the same for location-service.

## Shape

No merges, no splits.

| Part | Owns | Why it is separate |
|---|---|---|
| **gateway** | – | UI, `/api/**`, identity, request limits per service |
| **ride-service** | database `rides` | few writes, none may be wrong |
| **location-service** | Redis x3, `geo:*` | very many writes, all disposable |
| **matching-service** | its searches in Temporal | long waits, grows with a surge |
| **city** (stand-in) | simulated drivers | push, maps, demo controls |

Postgres 18, Kafka 4.4, Redis 8.12 x3, Temporal, Jaeger.

**New, because the screens need it:** "my current ride", "my current offer" and trip history; a driver's name, car and plate; going off duty at once;
the car's position for its rider; a read-only dispatch view.

## Production defaults

As in the finished apps: OpenAPI, validation, `ProblemDetail` with a `code`; JSON logs, `X-Trace-Id`, Prometheus, health groups on a management port of
its own; plain-path filter, generated secrets, bounded Jaeger. Timeouts stay as in the lesson. The new car-position call gets 1 s to connect and 1 s to
read, no retry; if it fails, the ride page still works. A person switcher stands in for a sign-in, off outside `run.sh`: a production blocker, and said so.

## Screens

1. **Ride:** map, pickup and destination, price with its expiry, search countdown ("2 drivers asked"), driver and car approaching, cancel.
2. **Trips:** past rides and prices.
3. **Drive:** on or off duty, offer card with countdown, pickup, finish, and "I'm back" after a missed offer.
4. **Dispatch:** drivers and H3 regions on the map, each search with its offers in order. In the demo also "send drivers", "the concert is over",
   "maps down", "push down".

**Behind the scenes:** the last 20 calls with trace links, and facts such as "Same fare again: this ride already existed", "Region 85…, shard 2; 1 region
asked", "14 pings instead of 60", "Driver reserved until 14:02:10", and a link to the search in Temporal.

## ACCEPTANCE.md draft

Each journey runs in its own area, away from the others and from the simulated drivers. "Matched" means the rider's screen shows it.

**J1. A ride.** 1. Dee is on duty 400 m away. Ada gets a price and requests. Dee sees the offer within 6 s. 2. Dee accepts. Within 4 s Ada sees Dee's name,
car and plate, and the car moves as Dee drives. 3. Dee picks up and finishes. Both see the same trip at the estimated price; Dee can be offered another ride.

**J2. The double tap.** 1. Lose the answer to Ada's request; the app asks again. One ride, one driver asked. 2. Ten requests at once for one fare. One 201, nine
200, one ride. 3. Request with a second estimate in another tab. 409, and the tab shows the existing ride. 4. Close and reopen the page. The ride is still there.

**J3. Silence isn't a no.** Eli (100 m) is silent, Dee (300 m) declines, Finn (500 m) accepts. 1. Ada requests. They are asked in that order, never two at once;
Ada is matched within 30 s. 2. Ben requests within 2 minutes. Dee is asked, Eli isn't. 3. Ben cancels, Eli presses "I'm back", Cas requests. Eli is asked.

**J4. Too late, and not yours.** 1. Ada cancels while Dee has the offer. It leaves Dee's screen within 4 s; Dee can be asked at once. 2. Dee accepts after the
window has ended. "Too late"; the ride isn't Dee's. 3. Ada cancels after a match. Dee is told within 4 s and is free. 4. Race an acceptance against a
cancellation 12 times. Exactly one wins each time. 5. Read or change Ada's ride as Ben, with and without a forged identity header. 404, nothing changes.

**J5. Matching-service dies** (from outside). 1. Kill it while Eli is being asked, start it again at once. Eli isn't asked twice; Dee gets the ride within Ada's
minute. 2. Kill it, then request. Within 65 s Ada reads that nobody was found. 3. Start it again. Nobody is offered that old ride.

**J6. Redis forgets everybody** (from outside). 1. Kill all three servers during a trip. Pickup and finish still work. 2. Ada requests, and after 10 s Redis starts
empty. Ada is matched within 20 s of that start.

**J7. Partners fail** (from outside). 1. Maps goes down. "We can't price this right now"; rides under way continue. 2. Push refuses everything while Ada
searches, then recovers. No driver was put to rest; Ada is matched within 12 s.

**J8. The concert is over.** 100 riders request at once, 150 drivers nearby, a fifth of them silent. Every ride is settled within 65 s, at least 90 matched. No driver
ever has two rides or two open offers.

QA also explores: Postgres, Kafka and Temporal down, one Redis server down, `down` and `up` mid-search, two copies of each service.

## Ports and memory

All on 127.0.0.1. 31100 gateway; 31101-31104 ride, location, matching, city (`bootRun`); 31120 Postgres; 31122 Kafka; 31121, 31140, 31141 Redis; 31126 / 31127
Temporal / its UI; 31130 / 31131 Jaeger UI / OTLP; 31150-31154 management; 31190 Vite.

| Container | Limit (MiB) | Heap | | Container | Limit (MiB) |
|---|---:|---:|---|---|---:|
| gateway | 512 | 256 | | Postgres | 512 |
| ride-service | 512 | 224 | | Kafka (heap 384) | 768 |
| location-service | 448 | 192 | | Redis x3 | 288 |
| matching-service | 576 | 256 | | Temporal + UI | 640 |
| city | 448 | 160 | | Jaeger | 384 |

5.0 GiB of limits; the lesson's are 4.3 GiB, and it used 1.7 to 2.7 GiB.

## For the second pass

Stateful: Postgres (also Temporal's store) and Kafka; Redis refills from pings. location-service scales by request rate, matching-service by open searches,
ride-service by CPU. The first app that needs Temporal on k3d.

## Decisions (2026-12-30)

The user approved the plan with its recommendations: (1) Temporal runs as a real server on Postgres, not the dev server; (2) the car approaching on the rider's
map and cancelling after a match are in; (3) a plain drawn map, no streets and no outside calls. Uber goes ahead of top-k.

**Risk checks, before any app code.** If one fails, it goes back to the user before `ACCEPTANCE.md` is frozen:
1. whether Temporal on Postgres keeps up with J8;
2. whether J5's restart fits inside the minute;
3. whether a driver's page keeps pinging in a background tab.

### What the risk checks said (2026-12-30)

Run with the lesson's own images and options, Temporal replaced by `temporalio/server:1.32.3` on Postgres (16 history shards), on the laptop.

1. **Temporal on Postgres keeps up with J8: yes.** Two bursts of 100 riders, 150 drivers, a fifth silent: 100 matched both times, median 6.7 and 8.0 s, the last after 30.6 and 31.6 s; first
   offers after 3.5 and 4.9 s (median), 4.5 and 5.7 s (last); no driver with two offers at once. Temporal used up to 168 MiB of its 512.
2. **J5's restart fits: yes.** Killed while the silent driver was being asked and started at once: matched 16.7 s after the request, the silent driver asked once. The service starts in
   about 4 to 5 s.
   A request made shortly after a crash is another matter: its first offer came after 29.8 s, because the partitions came back about 42 s after the restart. With a session of 10 s
   they were back 9 s after the kill, twice out of two: gap 15.
3. **A hidden tab keeps pinging: only from a web worker.** In 68 s hidden, a timer in the page fired 7 times with a pause of 40 s, longer than the 30 s after which a driver is forgotten; one in a
   dedicated worker fired every second (Chrome 160, one run, its throttling set to begin after 5 s instead of minutes). So the driver's phone runs in a worker.

All three passed; the plan stands.

## Kubernetes (second pass)

Planned, built and installed on 2027-01-01. [`deploy/DEPLOYMENT.md`](deploy/DEPLOYMENT.md) is the guide; this is what was decided, and why.

**Scope.** The user, 2027-01-01: on k3d it is enough to show that the app can be deployed. So there: a fresh install with one pod of each, the journeys that break nothing, the audit of the rows, a check of the network policies,
one upgrade and rollback, a clean uninstall. Kills (J5, J6), the crowd (J8) and pairs of services stay on Compose, where they passed. Dropped from the first plan with that: freeze and kill helpers, pairs and
rollouts under load on k3d, and a second judge made from people's own records.

| Need | On k3d | Why |
|---|---|---|
| Postgres | CloudNativePG, one instance, databases `rides`, `temporal`, `temporal_visibility` | As on Compose. No extension of ours: `earthdistance` was the lesson's. Temporal's `btree_gin` is trusted, so its owner can create it |
| Kafka | Strimzi, one node, 4.4.0, three topics as resources | As on Compose, with its 500 ms of `group.initial.rebalance.delay.ms`. The services keep off creating topics. Nothing here uses transactions, so KAFKA-20734 can't touch it |
| Three caches | The official Valkey chart, three releases | Shards, in this order for ever. The scripts use nothing that only Redis has |
| Temporal | Its own chart, 1.9.0 with server 1.32.3 | What Compose, the lesson and every measurement ran; 1.33.0 needs newer tables |

**Decisions**
- **A. One Temporal for each app that needs it, installed by a shared script** (`showcase/k3d/temporal.sh`, `temporal-values.yaml`), with its databases in the app's own Postgres. The user's note said that uber brings Temporal "to the
  platform": the recipe is shared there, the server isn't. `down` must forget the searches with their rides, the other apps shouldn't pay its memory, and only one app runs at a time. youtube uses the same script with its own values.
- **B. Chart 1.9.0, not the newest.** See the table.
- **C. Two rules in the route.** The push stream has no time limit; everything else 45 s, above the gateway's own 30 s. Envoy drops unused connections after 30 s, before the gateway does.
- **D. One pod of each on k3d,** Temporal's four included. Production values have two or more.
- **E. matching-service has 640 MiB,** not Compose's 576: under load it stood at 94% once, and here what goes over the limit is killed.
- **F. No TLS and key for Temporal Cloud in matching-service now:** product code that nothing here could try.

**Details worth keeping**
- **Readiness without the stores,** so an outage is the app's own 503. matching-service alone is ready only with Temporal: nobody calls it, and a rollout should wait for its workers.
- **No CPU limit:** matching-service needs two to start in 5 s and not 9 (gap 15). H3 and Netty unpack native libraries into `/tmp`, an emptyDir.
- **Temporal's chart** knows neither Gateway API nor NetworkPolicy, and can't switch the service-account token off: the first two are its `extraObjects`, the account is the data chart's. A change of `dynamicConfig` restarts nothing.
- **Its four servers race on an empty database:** each wants to write the cluster's record, and the losers end and start again. Seen at both fresh installs, harmless, left alone.
- **Production's gateway pods stop at 3,** with at least 3 of ride- and of location-service: a gateway pod may have 150 requests at one service, and a pod there takes 200.
- **A restore of `rides`** also needs empty caches: location-service keeps each driver's version for a day, and a restored database is behind it.

**What came out** (each once): `up` from nothing 95 s, `down` 22 s; J1, J2, J3, J4 and J7 in one run of 3.2 min; 27 rides and 31 offers, nobody with two at once; 157 connections as the policies say; the push stream open for 135 s;
upgrade 14 s, rollback 13 s, a restart of Temporal's history 3 s, each followed by a ride with a driver after 3 to 4 s; 2.5 GiB in use. No product code was changed.

**Not tried:** production values, more than one pod on Kubernetes, failovers, kills and load there. Temporal with two pods of each service and a Postgres of its own isn't even written down as a values file.
