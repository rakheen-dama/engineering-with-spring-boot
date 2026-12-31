# Origin

**Source:** [`system-designs/uber`](../../system-designs/uber/README.md), last changed in commit `f33bf034`, read at the same. Planned and approved on
2026-12-30 ([PLAN.md](PLAN.md), with the decisions and the risk checks at its end).

The code started from the lesson's services and was reshaped. It does not depend on lesson code.

## The scenario these choices assume

Very many drivers' phones say where they are, all the time, and none of it matters a few seconds later. Few rides are requested in comparison, and nothing
about them may be wrong: one driver for a rider, one rider for a driver, one offer at a time. A search lasts a minute, and most of that is waiting for people to
look at their phones. Sometimes a concert ends, and a hundred people ask from the same place.

## Choices kept

| Concern | Kept | From the lesson | Switch to … if |
|---|---|---|---|
| "Request" pressed twice | a fare buys one ride | ep 2, `FareOnceTest` | – |
| Positions | Redis GEO, overwritten in memory | ep 3; measured: 0 bytes of write-ahead log for a ping, against 329 in a table | few drivers whose way must be kept: PostGIS |
| Phones that went silent | a second sorted set by time; forgotten after 30 s, inside the search's own script | ep 3b, `LastSeenTest` | – |
| When a phone says where it is | after 100 m, or after 20 s | ep 4; measured: 334 pings in an hour, against 721 every 5 s | other distances: the 20 s must stay well below the 30 s |
| One offer for a driver | a lease in the driver's row, by the database's clock | ep 5, `LeaseTest` | offers and rides in different databases: a key in Redis with an end |
| Saying yes | one transaction looks at the ride, the offer and the driver | ep 5b, `ConditionalTest` | – |
| From the request to the search | an outbox, Kafka, and the position committed once the search has *started* | ep 6; measured: 24 of 24 riders matched behind eight silent searches, against 0 | – |
| Running a search | a workflow in Temporal | ep 7, `WorkflowEngineTest` | Temporal is too much to run: the lesson's `delay-queue` in Redis |
| Drivers who don't answer | left alone for two minutes | ep 7b; measured: 498 of 500 riders matched, against 398 | – |
| Drivers on a ride | location-service keeps a copy, from ride-service's events | ep 8, `AvailabilityEventsTest` | – |
| Nobody there | look again every second, up to 10 km | ep 9, `KeepLookingTest` | – |
| Shards | H3 cells on three Redis servers; every cell that the circle touches is asked | ep 10; measured: 1.47 servers asked in a search | a very dense city: smaller cells |
| Who gets whom | everybody in a region who asks within 2 s is one decision | ep 11; measured: 700 m driven for two pickups, against 1,500 | thin demand: the nearest first saves the 2 s |

The measurements are the lesson's; its README has their setup. This app's own are in [README.md](README.md).

## Dropped

- Every ❌ option: a ride per press, positions in a table or in batches, no expiry, fixed or distance-only pings, locks in memory or as a status, trusting the lock, calling
  matching-service directly, committing after the match, a search on a thread, the naive delay queue, asking silent drivers again, ignoring who is on a ride, giving up at the first
  "nobody", sharding by driver, asking one cell only, everybody for themselves.
- The working alternatives that are off by default: the lock in Redis (`redis-ttl`) and the delay queue, and with them matching-service's Redis user.
- The option properties, the interfaces left with one implementation, the test seams, and the `locations` database. QA kills containers instead.

## Changed on purpose

- **The browser is the phone,** for riders and for drivers. A driver's phone runs in a web worker: in a hidden tab the page's own timers stood still for 40 s, and a
  driver is forgotten after 30. The lesson's city stays, as the other drivers, the push provider and the maps.
- **Temporal is a real server that keeps everything in Postgres,** not the dev server in memory. A search goes on after `down` and `up`.
- **A cancellation says what it is meant for:** the search, or the match. Without that, "stop looking" just after a driver's yes would cancel the match.
- **A push only says "look".** The offer itself comes from ride-service, so the push provider learns nothing about the rider, and a push that comes late shows nothing.
- **Nobody is rider and driver.** The first time somebody introduces themselves settles it.

## Gaps in the lesson's code, closed here

Each has a test. PLAN.md numbers them the same way; [`contracts/README.md`](contracts/README.md) says where each rule stands.

1. A ride could stay "finding a driver" for ever if the search got lost. ride-service closes it when its minute is over, whatever happened to the search.
2. Searches and rides didn't survive a restart. Volumes, and Temporal in Postgres.
3. Two prices gave one person two drivers. One active ride for a rider, by a unique index.
4. After a match only the driver could end the ride. Either side can cancel before the pickup.
5. An offer in the last second counted as "didn't answer". None is made with less than 5 s left.
6. A push that failed put the driver to rest. The offer is withdrawn, and the search goes on.
7. The ten seconds began after the push. The search waits until the offer's own end.
8. One lost ping hid a parked driver for ten seconds. It is repeated after 2 s.
9. Postgres away was a 500. It is a 503.
10. location-service couldn't start while a Redis server was away. It starts, and isn't ready.
11. The relay wrote to topics that had just been made. It waits until every partition answers.
12. `X-User-Id` was believed from outside, and `/internal` had no check. Only the gateway sets it, and every service asks for its caller's token.
13. Prices nobody used were kept for ever, with where people are and where they go. They are deleted after a day.
14. matching-service stopped as if it had crashed. It finishes what it has begun.
15. After a crash of matching-service new requests waited up to 45 s of their 60. Now 12 to 12.5 s.

## Decided while building

- **"I can't say" is never "nobody is there".** If a Redis server that a search needs is away, the answer is a 503 and the search waits. It is an answer all the same: only the service
  that lost its Redis logs the outage. Before, matching-service logged a line for every search that did or didn't need the lost server.
- **ride-service refuses a second open offer for a ride,** so "never two at once" holds even if a search goes wrong.
- **Going off duty leaves a mark** that stops a ping which is still on its way.
- **Workers ask Temporal again after a second.** Its client doubles its pause up to a minute, and after an outage of a minute a new search began 40 s late.
- **Temporal's four services find each other at 127.0.0.1.** They keep their addresses in Postgres. After `down` and `up` with a new address each looked for its old self
  first, and nobody was matched for up to 55 s while everything said that it was up (found by integration). They share one container here; with several, each needs its own address.
- **Addresses are looked up again after a second.** Java remembers them for 30 s, and gRPC does so once more by itself. Postgres back at another address meant 33 s without rides;
  now 4 (found by integration).
- **matching-service has two CPUs, and Kafka waits 0.5 s for an empty group to fill, not 3.** With one CPU the service took 9 s to start, and found its group empty; Kafka
  then waited 6 s more. A request at the moment of a crash took 19 s to reach a driver, and now takes 12 to 12.5 (found by integration).

## Added beyond the lesson

- The React UI: ride, trips, drive, and a read-only dispatch view with the searches, the regions and the shards.
- "My current ride", "my current offer", trip history; a driver's name, car and plate; going off duty at once; the car's position for its rider.
- What the backend did, as facts next to its answers, with links to the trace and to the search in Temporal.
- The showcase's production defaults (README).
