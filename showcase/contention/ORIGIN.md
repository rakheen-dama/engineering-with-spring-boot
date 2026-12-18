# Origin

**Source:** [`engineering-patterns/contention`](../../engineering-patterns/contention/README.md) at commit
`20f4902a5d34cc38b9cc5cbf024b091e279f950b` (the lesson module last changed in `02e0afa`). Planned and approved on
2026-12-18 ([PLAN.md](PLAN.md), with the decisions at its end).

The code started from the lesson's kept strategies and was reshaped. It does not depend on lesson code.

## The scenario these choices assume

One Postgres database; events of up to a few thousand seats; sales where hundreds of buyers compete for the same event,
and the same seats, within a second; checkouts that take minutes; several app instances behind a load balancer.
Correctness comes before raw throughput, and throughput must not collapse under contention.

## Choices kept

| Concern | Kept | From the lesson | Switch to … if |
|---|---|---|---|
| Taking one seat | conditional write on the seat row; zero rows changed means "taken" | ep 3, `SeatBookingContractTest` | – |
| Several seats in one hold | all or nothing in one transaction: lock them in seat order, check, claim | composed of ep 3 and ep 4 (`DeadlockDemoTest`); new contract `SeatsTogetherTest` | – |
| Best available together | lock the event's open seats in seat order, choose in Java, claim | ep 4, `BlockBookingContractTest` | arenas with tens of thousands of seats: lock a section, not the event |
| Read, decide, write | `FOR UPDATE` | ep 5: 0.67–0.87× of the conditional write under concurrency; the version column got 0.25–0.41× with 4–7 retries a booking | little contention and a long think time in between: version column and retry |
| Seats left | counted from the seat rows; no counter | ep 8: one hot row caps throughput | a far larger venue: a counter per section, updated when paid |
| Standing tier | a capped pool of one row per ticket, `FOR UPDATE SKIP LOCKED`, refilled from the ledger | ep 9, `InventoryContractTest` | no holds (instant purchase): ep 2's conditional write on one counter |
| Holds | data in Postgres with a deadline; expiry is a `WHERE` clause | ep 7, `SeatHoldContractTest`, `ConfirmCrashContractTest` | – never split the hold and the sale across two stores |
| Paying | one transaction for seats, ledger, tickets and order | ep 7 and ep 9 | a real processor: authorise first, then confirm; void the authorisation if the hold has lapsed |
| Four per customer | one row per (event, buyer) to lock, then count paid tickets and live holds | ep 6, `TicketLimitContractTest`; counted at hold time here, new contract `CustomerLimitTest` | – |
| Retries | at most 3 attempts on `40001` and `40P01`, counted | ep 4 and ep 5 | – none of the kept paths should need it |
| A seat sold twice | a unique index on `tickets(seat_id)`, `on_hand >= 0` | the lesson leaves them out on purpose | – |

## Dropped

- Every ❌ option (naive, counter-only, unlocked blocks, naive limit, the Redis lease) and the alternatives not kept
  (optimistic, in-process queue, `SERIALIZABLE` limit, the event counter and its `version` column), with the strategy
  interfaces and `?strategy=`.
- `FailureInjector` and its crash points: QA kills the container instead.
- Redis: the lesson needs it only for the ❌ lease.
- The demos and k6 scripts; the lesson's measurements stay in its README.

## Added beyond the lesson

- Orders that hold several things with one deadline, the limit counted over holds, and tickets.
- **The clock is read last when paying.** The lesson's confirm compares the deadline with `now()`, the time its
  transaction began. A payment that began in time but waited for a lock past its deadline could then go through after
  its tickets had been given to somebody else. Here the clock is read after the last lock
  (`support/LockOrder`, `PayTest.aPaymentThatWaitsAcrossItsDeadlineIsRefused`; with the earlier clock that test sells
  two tickets for a stock of one).
- One written lock order for every path (`support/LockOrder`) and a test that runs all of them at once
  (`EveryoneAtOnceTest`).
- A few turns for best-available requests in front of the connection pool (`seats/BestAvailableTurns`). They take turns
  on an event's seat locks anyway; without a bound, a rush of them held every connection and starved everybody else.
- The UI, the demo crowd, the ledger check (`/api/events/{id}/stats`) and the showcase's production defaults.
