# Contention: selling the last seat

> Status: 🧪 all 9 episodes have code and tests. Not yet run end to end: run
> `./gradlew build` and `./gradlew knownBroken`, then fill in the results table.

## The problem

An event has 100 seats. 1,000 people press **Buy** within the same second.
We must sell **exactly** 100 tickets: not 101 (overselling), and not 97
because some updates went missing (lost updates).

## The naive version

[`NaiveBookingStrategy`](src/main/java/com/engineeringwithspringboot/contention/strategy/NaiveBookingStrategy.java)
reads the event, checks `availableSeats > 0`, decrements, and inserts a booking,
all inside a `@Transactional` method. It looks fine in a code review.

### Why it breaks

PostgreSQL's default isolation level is READ COMMITTED. Two transactions can
interleave like this:

| Time | Transaction A | Transaction B |
|---|---|---|
| t1 | `SELECT … available_seats = 1` | |
| t2 | | `SELECT … available_seats = 1` |
| t3 | check passes, `UPDATE … SET available_seats = 0` | |
| t4 | `INSERT booking`, COMMIT | |
| t5 | | check passes (it still believes 1), `UPDATE … SET available_seats = 0` |
| t6 | | `INSERT booking`, COMMIT |

Two bookings, one seat decremented. Repeat that hundreds of times a second and
the event oversells.

## See it fail

```bash
# Every test tagged known-broken: the naive versions, all expected to fail.
./gradlew :engineering-patterns:contention:knownBroken

# Everything else: the fixes, all expected to pass.
./gradlew :engineering-patterns:contention:test
```

Concurrency tests print a one-line summary such as
`[naive] capacity=100 sold=… availableSeats=… reportedBooked=…`,
and their soft assertions list every rule that was broken.

Under real HTTP load:

```bash
./gradlew :engineering-patterns:contention:bootRun   # terminal 1 (starts Postgres + Redis via compose)
k6 run -e STRATEGY=naive load-tests/contention/book-tickets.js            # counter strategies
k6 run load-tests/contention/reserve-inventory.js                         # capstone
```

## Episode roadmap

Each episode adds one tool, and each tool exists because the previous one has a
gap it cannot close. The series ends with a production-scale design, so every
idea it relies on has been built and broken on screen first.

| # | Episode | What gets built | Strategy key(s) | Tests | Status |
|---|---|---|---|---|---|
| 1 | The naive version | Read, check in Java, write back. Lost updates oversell the event. | `naive` ❌ | count contract | ✅ |
| 2 | The one-line fix | `UPDATE … WHERE … AND available_seats > 0`; the booking insert only happens if a row changed (zero rows is not an error). | `conditional-write` | count contract | 🧪 |
| 3 | The count is right, seat A15 is sold twice | A `seats` table. A counter can say *a* seat is left; only a seat row can say *this* seat is left. | `seat-counter-only` ❌, `seat-conditional-write` | seat contract | 🧪 |
| 4 | Four seats together | Choosing an adjacent block happens in Java, so lock the candidate rows with `FOR UPDATE`. Plus a deliberate deadlock, and the fix: lock in a consistent order. | `block-no-lock` ❌, `pessimistic` | block contract, `DeadlockDemoTest` | 🧪 |
| 5 | Optimistic vs pessimistic | Explicit version column + retry loop, compared with a lock under k6 at low and high contention. ABA problem covered in the write-up. | `optimistic` | count contract | 🧪 |
| 6 | "Max 4 tickets per customer" | The limit spans rows, so row tools miss it (write skew). Fix A: `SERIALIZABLE` + retry. Fix B: give the conflict one row to collide on. | `limit-naive` ❌, `limit-serializable`, `limit-customer-counter` | limit contract | 🧪 |
| 7 | The 10-minute seat hold | A lease stored as data: `reserved_by` / `reserved_until` columns in Postgres, or a Redis `SET NX PX` key. Then a crash between the Redis write and the Postgres write, on camera. | `lease-db`, `lease-redis` (holds ✅, confirm ❌) | hold contract, crash contract | 🧪 |
| 8 | Everyone wants the same row | Measure the throughput ceiling of a single hot row, then serialise requests through one writer per event. In-process for now; a Kafka-partitioned version is a natural follow-up. | `queue` | count contract | 🧪 |
| 9 | **Capstone: interchangeable inventory** | A capped pool of one-row-per-unit, claimed with `FOR UPDATE SKIP LOCKED`, refilled inline when it runs dry; holds count only while `expires_at > now()`; hold and stock change commit in one transaction. | `unit-pool` | inventory contract | 🧪 |

❌ = broken on purpose, tagged `known-broken`. 🧪 = code and tests written, not yet run.

### Results

*Fill in from k6 runs, with hardware noted. Correctness comes from the contract tests.*

| Strategy | Correct? | Throughput (req/s) | p99 | Notes |
|---|---|---|---|---|
| `naive` | ❌ oversells | | | |
| `conditional-write` | | | | |
| `optimistic` | | | | retries under contention |
| `queue` | | | | ceiling = one worker |
| `limit-serializable` | | | | aborts + retries |
| `limit-customer-counter` | | | | |
| `unit-pool` | | | | |

### Contracts

| Contract | Rule | Strategies |
|---|---|---|
| Count (`BookingStrategyContractTest`) | Never exceed capacity; `sold + available == capacity`; every seat sells; users told the truth | naive, conditional-write, optimistic, queue |
| Seat (`SeatBookingContractTest`) | No specific seat sold twice | seat-* |
| Block (`BlockBookingContractTest`) | No seat shared between groups; blocks really adjacent; everything sells | block-no-lock, pessimistic |
| Limit (`TicketLimitContractTest`) | One customer, many tabs, still at most 4 | limit-* |
| Hold (`SeatHoldContractTest`) | One holder at a time; holds expire; only the holder confirms | lease-* |
| Crash (`ConfirmCrashContractTest`) | A crash mid-confirm never frees a seat someone is paying for | lease-* |
| Inventory (`InventoryContractTest`) | Reserve exactly what's in stock; pool never exceeds cap; abandoned holds return capacity; claim at most once | unit-pool |

## How the capstone differs from the article that inspired it

The capstone follows the approach in the Shopify case study (see further reading),
which used MySQL 8. Moving it to PostgreSQL changes three things:

- **`SKIP LOCKED`** exists in PostgreSQL too, and behaves the same way.
- **Gap locks:** under MySQL's default REPEATABLE READ, locking an empty range also
  locks the gap where new rows would be inserted, which blocked the refill job.
  PostgreSQL's default is READ COMMITTED and it doesn't take gap locks, so that
  problem doesn't come up.
- **Clustered primary key:** the MySQL trick of putting the query columns in the
  primary key works because InnoDB stores rows in primary-key order. PostgreSQL
  tables aren't stored that way, so here the composite primary key
  `(item_id, id)` is simply the index the `SKIP LOCKED` query scans.
  How that performs at scale still needs measuring.

Two parts the article leaves open are made explicit here: abandoned checkouts
(a hold stops counting the moment `expires_at` passes; no event has to fire),
and orders bigger than the pool cap (rejected with a clear error).

**Follow-up:** run the same contract against MySQL in Testcontainers and compare.

## Adding a strategy

1. Implement the right interface (`BookingStrategy`, `SeatBookingStrategy`,
   `BlockBookingStrategy`, `SeatHoldStrategy` or `InventoryStrategy`) and annotate
   it `@Component("your-key")`.
2. Add a subclass of the matching contract test that returns `"your-key"`.
   If it's wrong on purpose, tag it `@Tag("known-broken")`.
3. `./gradlew :engineering-patterns:contention:test`
4. Run k6 with `-e STRATEGY=your-key` and record the numbers above.

## API

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/events` | `{name, capacity}` or `{name, rows, seatsPerRow}` |
| GET | `/api/events/{id}/stats` | capacity, available, bookings, oversoldBy |
| POST | `/api/events/{id}/bookings?strategy=` | counter strategies (episodes 1, 2, 5, 6, 8) |
| POST | `/api/events/{id}/seats/{A15}/bookings?strategy=` | one specific seat (episode 3) |
| POST | `/api/events/{id}/blocks?strategy=&size=4` | adjacent block (episode 4) |
| POST | `/api/seats/{seatId}/holds?strategy=&ttlSeconds=` | take a hold (episode 7) |
| POST | `/api/seats/{seatId}/holds/confirm?strategy=` | confirm a hold (episode 7) |
| POST | `/api/items` | `{name, onHand}` (episode 9) |
| POST | `/api/items/{id}/reservations?strategy=&quantity=&ttlSeconds=` | reserve units |
| POST | `/api/holds/{holdId}/claim` · `/release` | pay / abandon |
| GET | `/api/items/{id}/stats` | ledger, pool rows, held, claimed |

All POSTs that act for a buyer take `{"userId": "..."}`.

## Further reading

- PostgreSQL docs: [Transaction Isolation](https://www.postgresql.org/docs/current/transaction-iso.html)
- PostgreSQL docs: [Explicit Locking](https://www.postgresql.org/docs/current/explicit-locking.html)
- PostgreSQL docs: [`SELECT … FOR UPDATE SKIP LOCKED`](https://www.postgresql.org/docs/current/sql-select.html#SQL-FOR-UPDATE-SHARE)
- Hello Interview: [Dealing with Contention](https://www.hellointerview.com/learn/courses/system-design/lesson/contention/dealing-with-contention) — the pattern lesson that shaped episodes 1–8
- Hello Interview: [How Shopify Moved Inventory Reservations from Redis to MySQL](https://www.hellointerview.com/learn/system-design/in-the-wild/shopify-inventory-reservations) — the case study behind the capstone
- Shopify Engineering's original post on the same migration (linked from the article above)
