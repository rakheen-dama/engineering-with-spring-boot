# Matching

matching-service has no data: a search is a workflow in Temporal, namespace `kerbline`, task queue `matching`. Its code is the lesson's (`MatchWorkflow`, `BatchWorkflow`, `Hunt`, `Pairing`), without the options and with the changes marked with a gap.

| | A search | A batch |
|---|---|---|
| Workflow type | `MatchWorkflow` | `BatchWorkflow` |
| Id | `ride-<rideId>` | `batch-<region>` |
| Started by | the event on `uber.ride-requests`; the event is committed once Temporal has the workflow | `signalWithStart` from a search; at most one per region is open |
| A second start | `REJECT_DUPLICATE`: ignored, also after the search has ended (Temporal remembers it for 24 h; after that `matchBy` is long over) | joins the open one |
| Signals | `declined(offerId)`, `closed()`, `chosen(round, driverId)` | `join(rider)` |
| Ends | after `matchBy` at the latest; Temporal ends it after 5 min whatever happens | when nobody waits |

**Settings** (a search keeps those it was started with): batch window 2 s, pause 1 s, radius 3,000 m, doubled when nobody is there, 10,000 m at most, 10 candidates, least time for an offer 5 s.

Events from `uber.ride-updates` become signals: `DECLINED` → `declined(offerId)`; `MATCHED`, `CANCELLED`, `NO_DRIVERS` → `closed()`. A workflow that isn't there (any more, or yet) is fine: ride-service refuses the next offer. They only save time.

## A search

A search remembers who was **asked** (never again for this ride), who was **busy** (passed over until nobody else is left) and the radius. `left` = `matchBy` − now.

1. Closed: end. `left` ≤ 0: `giveUp`, end.
2. `left` < 5 s, or ride-service has said `too-late`: ask nobody any more, wait until closed or `matchBy`, then 1 (gap 5).
3. `nearby(place, radius, 10 + asked + busy)`. No answer: that isn't "nobody"; the radius stays, then the pause (7).
4. Nobody new: forget the busy ones, double the radius, then the pause (7). Somebody: join the region's batch and wait for `chosen`, 10 s at most. It says a driver: they are the candidate. It says nobody: as "nobody new". It failed, or doesn't answer: the own nearest ones, one after the other.
5. `offer` to the candidate, under an id from `Workflow.randomUUID()` (the same in a replay).
6. `OFFERED`: they are asked. Wait until closed, declined with **this** offer's id, or the offer's own `expiresAt` (gap 7: not ten seconds from now, so a slow push costs the rider nothing). Then 1.
7. The pause: 1 s, or until closed. Then 1. **Every round that neither asked somebody nor found somebody busy ends with it**, so no failure turns into a tight loop.

| `offer` says | When | The search |
|---|---|---|
| `OFFERED`, with `expiresAt` | ride-service wrote it down, the push provider took it (202) | step 6 |
| `DRIVER_BUSY` | 409 `driver-busy` | busy; at once 1 |
| `NOT_PUSHED` | the push was refused or not answered, twice; or the offer had ended before it could be pushed (after a crash) | `withdraw`, then by its answer: `ACCEPTED`: wait for closed, at most until `expiresAt`. `DECLINED`: asked. `WITHDRAWN`: busy (they may be asked again, the push may be back), but asked if the offer had ended. At once 1 (gap 6) |
| `OFFER_OPEN` | 409 `offer-open` | nobody is noted; 7 |
| `TOO_LATE` | 409 `too-late` | 2 |
| `RIDE_CLOSED` | 409 `ride-closed`, or 404 | end |

`busy` is forgotten in step 4, after a pause: so during a push outage each driver is tried about every 4 s, not in a loop.

## The steps outside

Each may run more than once: ids make that harmless. Local: run by the worker that has the workflow, one try.

| Step | Kind, limit | Calls | If it fails |
|---|---|---|---|
| `nearby` | local, 4 s | `GET /internal/drivers/nearby` | "can't say" (3) |
| `joinBatch` | local, 4 s | Temporal | the own nearest |
| `offer` | activity, 10 s a try; again after 200 ms, doubling to 2 s, until `matchBy` | the offer, then the push, two tries. Already there: `outcome` null and not over: push it again, the phone shows it once; over: `NOT_PUSHED`; `ACCEPTED`, `DECLINED`: `OFFERED`; `WITHDRAWN`: `NOT_PUSHED` | the pause (7) |
| `withdraw` | activity, 4 s a try; as `offer` | `POST …/withdraw` | they are asked; the offer ends by itself |
| `giveUp` | activity, 4 s a try; as `offer`, for 1 min | `POST …/give-up` | end: ride-service closes the ride itself |
| `pair` | activity, 5 s, one try | `nearby` for each rider, 20 at a time; `taken`, 400 ids a call | the batch answers `FAILED` |

Only 5xx, 408 and no answer are tried again. Another 4xx is a mistake of ours: it is logged and counts as failed. Whatever goes wrong here, ride-service closes the ride at `matchBy`.

## A batch

1. Wait 2 s, unless 100 or more are waiting already. Take the first 100.
2. `pair`: for each rider the nearest free drivers, as many as there are riders. Not those who are `taken`, whom the rider passes over (asked and busy), or whom the round just before chose. If that leaves somebody too few, ask for twice as many (1,000 at most).
   Then as many riders as possible get a driver, for the fewest metres in all (`vectors/pairing.json`).
3. Signal every rider: a driver, nobody (null), or `FAILED` (`""`). A rider whose search has ended is skipped: the signal then fails as a `TemporalException`, and nobody else in the batch notices.
4. Somebody has joined meanwhile: again from 1. History getting long: `continueAsNew` with those who wait.

A rider who joins twice (the step ran twice) is in it once: the newer `round` with the same id replaces the older.

## After a crash

Temporal gives the searches to another worker, or to the same one when it is back: the same people asked, the same `expiresAt`. An offer whose step wasn't written down is made again under the same id. New requests wait until Kafka has given the dead instance's partitions away: 10 s at most (gap 15).

A change to the workflows' code must not meet running searches: they live a minute, so stop taking events, wait a minute, then deploy; or use `Workflow.getVersion`.
