# Contention: selling the last seat

> Status: ✅ all 9 episodes built and verified (2026-12-11): `test` green, `knownBroken` fails in exactly
> five classes. Results below come from the contract tests and `load-tests/contention/measure.sh`.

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
`[naive] capacity=100 sold=… availableSeats=… reportedBooked=…`
(plus `[optimistic] retries: version-conflict=…` for strategies that retry),
and their soft assertions list every rule that was broken. Retries are also exposed as the
`contention.retries` metric (tags `strategy`, `reason`) under `/actuator/metrics`.

Under real HTTP load:

```bash
./gradlew :engineering-patterns:contention:bootRun   # terminal 1 (starts Postgres + Redis via compose)
k6 run -e STRATEGY=naive load-tests/contention/book-tickets.js            # counter strategies
k6 run load-tests/contention/reserve-inventory.js                         # capstone
load-tests/contention/measure.sh                                          # concurrency sweep for the results table
```

## Episode roadmap

Each episode adds one tool, and each tool exists because the previous one has a
gap it cannot close. The series ends with a production-scale design, so every
idea it relies on has been built and broken on screen first.

| # | Episode | What gets built | Strategy key(s) | Tests | Status |
|---|---|---|---|---|---|
| 1 | The naive version | Read, check in Java, write back. Lost updates oversell the event. | `naive` ❌ | count contract | ✅ |
| 2 | The one-line fix | `UPDATE … WHERE … AND available_seats > 0`; the booking insert only happens if a row changed (zero rows is not an error). | `conditional-write` | count contract | ✅ |
| 3 | The count is right, seat A15 is sold twice | A `seats` table. A counter can say *a* seat is left; only a seat row can say *this* seat is left. | `seat-counter-only` ❌, `seat-conditional-write` | seat contract | ✅ |
| 4 | Four seats together | Choosing an adjacent block happens in Java, so lock the candidate rows with `FOR UPDATE`. Plus a deliberate deadlock, and the fix: lock in a consistent order. | `block-no-lock` ❌, `pessimistic` | block contract, `DeadlockDemoTest` | ✅ |
| 5 | Optimistic vs pessimistic | Explicit version column + retry loop, compared under k6 with the same read-decide-write under `SELECT … FOR UPDATE`. ABA problem covered in the write-up. | `optimistic`, `for-update` | count contract | ✅ |
| 6 | "Max 4 tickets per customer" | The limit spans rows, so row tools miss it (write skew). Fix A: `SERIALIZABLE` + retry. Fix B: give the conflict one row to collide on. `SerializableWriteSkewDemoTest` shows SSI catching write skew with no shared row. | `limit-naive` ❌, `limit-serializable`, `limit-customer-counter` | limit contract, write-skew demo | ✅ |
| 7 | The 10-minute seat hold | A lease stored as data: `reserved_by` / `reserved_until` columns in Postgres, or a Redis `SET NX PX` key. Then a crash between the Redis write and the Postgres write, on camera. | `lease-db`, `lease-redis` (holds ✅, confirm ❌) | hold contract, crash contract | ✅ |
| 8 | Everyone wants the same row | Measure the throughput ceiling of a single hot row, then serialise requests through one writer per event. In-process for now; a Kafka-partitioned version is a natural follow-up. | `queue` | count contract | ✅ |
| 9 | **Capstone: interchangeable inventory** | A capped pool of one-row-per-unit, claimed with `FOR UPDATE SKIP LOCKED`, refilled inline when it runs dry; holds count only while `expires_at > now()`; hold and stock change commit in one transaction. | `unit-pool` | inventory contract | ✅ |

❌ = broken on purpose, tagged `known-broken`.

### Results

Measured 2026-12-11 on an Apple M1 Pro (10 cores, 32 GB). Correctness comes from the contract tests
(Testcontainers Postgres 18, Hikari pool 20, all buyers released by one latch); ranges are over repeated runs.

**Broken on purpose (counts, `knownBroken`, 5+ runs):**

| Strategy | Result |
|---|---|
| `naive` | 1,000 buyers, 100 seats: 1,000 sold every run; counter left at 43–53 |
| `seat-counter-only` | 500 buyers for seat A5: A5 sold 100 times; 1,000 buyers spread over 100 seats: 7–10 seats sold twice, 89–93 sold |
| `block-no-lock` | 200 groups, 50 blocks: 196–200 blocks "sold", 128–144 seats sold twice, 0–4 deadlocks (`40P01`) per full-suite run |
| `limit-naive` | one customer, 50 tabs, limit 4: owns 22–23 |
| `lease-redis` | crash between the two writes: another buyer takes the seat being paid for |

**Pool size drives the naive oversell** (`SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE`, 2 runs each): pool 5 → 432–444
sold; 10 → 939–981; 20 → 1,000 sold, 43–53 left; 40 → 1,000 sold, 68–76 left. Rough model: the counter falls once per
pool-size buyers.

**Concurrency sweep** (`load-tests/contention/measure.sh`): one event, capacity = buyers, 2,000 bookings per run,
distinct customers; app (`bootRun`, pool 20), compose Postgres (no CPU/memory limits) and k6 on the same laptop.
Retries per successful booking depends less on the machine than throughput does, but it isn't hardware-independent:
it depends on how transactions overlap in time and on the retrier's millisecond back-off, so read it as a count for this
setup. Throughput is successful bookings/s as a ratio to `conditional-write` at the same VUs.
Ranges over 3 sweeps (2 for `for-update`).

| Strategy | VUs 1 | 5 | 20 | 50 | 200 |
|---|---|---|---|---|---|
| `for-update` throughput | 0.93–0.99× | 0.67–0.70× | 0.68–0.80× | 0.69–0.87× | 0.74–0.85× |
| `optimistic` throughput | 0.78–0.92× | 0.36–0.41× | 0.34–0.37× | 0.25–0.32× | 0.27–0.32× |
| `optimistic` retries/booking | 0 | 1.30–1.37 | 4.13–4.20 | 6.67–6.81 | 6.64–6.70 |
| `queue` throughput | 0.82–0.97× | 0.51–0.55× | 0.54–0.66× | 0.70–0.82× | 0.67–0.86× |
| `limit-customer-counter` throughput | 0.76–0.98× | 0.82–0.91× | 0.60–0.70× | 0.70–0.84× | 0.71–0.89× |
| `limit-serializable` throughput | 0.62–0.90× | 0.27–0.32× | 0.32–0.35× | 0.31–0.36× | 0.20–0.26× |
| `limit-serializable` retries/booking | 0 | 1.38–1.44 | 4.16–4.24 | 8.90–9.12 | 14.92–15.81 |
| `limit-serializable` gave up (of 2,000) | 0 | 0 | 0–1 | 12–15 | 65–87 |

- No crossover: on one hot row the lock beat the version check at every concurrency above 1.
- Every `limit-serializable` failure in the server log was "could not serialize access due to concurrent update"
  (the shared event row), not the limit. `SerializableWriteSkewDemoTest` shows the read/write-dependency kind.
- Absolute, this machine only: `conditional-write` ran at ~220–250 bookings/s with 1 VU, ~520–800 under concurrency.
- `optimistic` retries level off between 50 and 200 VUs (6.6–6.8 per booking). The 20-connection pool, which caps
  database concurrency, is a likely reason; that wasn't tested. `limit-serializable` keeps rising.
- These sweeps ran before a fix that stopped counting a booking's final, abandoned attempt as a retry. Only
  `limit-serializable` at 50 and 200 VUs had abandoned bookings, so its retries/booking there read high by at most 0.05.

### Contracts

| Contract | Rule | Strategies |
|---|---|---|
| Count (`BookingStrategyContractTest`) | Never exceed capacity; `sold + available == capacity`; every seat sells; users told the truth | naive, conditional-write, for-update, optimistic, queue |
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
- Hello Interview: [Dealing with Contention](https://www.hellointerview.com/learn/system-design/patterns/dealing-with-contention) — the pattern lesson that shaped episodes 1–8
- Hello Interview: [How Shopify Moved Inventory Reservations from Redis to MySQL](https://www.hellointerview.com/learn/system-design/in-the-wild/shopify-inventory-reservations) — the case study behind the capstone
- Shopify Engineering's original post on the same migration (linked from the article above)
