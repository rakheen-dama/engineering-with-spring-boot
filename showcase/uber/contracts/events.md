# Events

All three topics are ride-service's: a row in `outbox (id, topic, key, payload, traceparent)`, written in the transaction of the change, then Kafka. JSON as in `events/*.schema.json`, header `traceparent` (the trace of the request that made the change).

| | `uber.ride-requests` | `uber.ride-updates` | `uber.drivers` |
|---|---|---|---|
| Read by | matching-service, group `matching-service` | matching-service, group `matching-service-updates` | location-service, group `location-service` |
| Partitions | 4 | 4 | 4 |
| Key | `rideId` | `rideId` | `driverId` |
| Kept | 1 h | 1 h | 24 h |
| Sent when | a ride is requested | an offer is declined, or a search has ended: `MATCHED`, `CANCELLED`, `NO_DRIVERS` | a driver gets onto a ride or off it; the same state again on `back` |
| Not sent when | the same fare is requested again | an offer runs out or is withdrawn because of a failed push; a match is cancelled (its search is over) | an offer is made: ride-service refuses a second one itself |

**Declared by** ride-service and the reader, both with these settings, in the background and again every 5 s until Kafka answers (`*_CREATE_TOPICS`): whoever comes first. No service waits for Kafka to start.

## The relay

Every 200 ms, on one instance at a time (`pg_try_advisory_xact_lock(hashtext('ride-outbox-relay'))`): at most 500 rows in id order, sent, and deleted once Kafka has taken all of them; a full batch is followed by the next at once. A send gives up after 5 s, and the rows stay. So events come **at least once**, and after a
failure perhaps not in order: a driver's state has a version, and the rest may be repeated.

**It sends nothing until every partition of the three topics has a leader that answers** `ListOffsets` (gap 11). It asks at the start, and again after any failed batch: sending to a topic that has just been made can wedge the idempotent producer. While Kafka is away: one log line, and one when it is back.

## The readers

`session.timeout.ms` 10,000, `heartbeat.interval.ms` 3,000 (gap 15): after a crash the partitions are back within 10 s, not 45. `auto.offset.reset` `earliest`, no auto-commit, a position is committed after each event; one thread per partition in matching-service.

An event that can't be applied now (Temporal or Redis is away) is tried every second until it can, and its partition waits. One that can't be read (no JSON, not the schema) is logged without its content and skipped.

A request whose `matchBy` is over starts its search all the same: it ends at its first look, without asking anybody.
