# Plan: contention

Source: `engineering-patterns/contention` (episodes 1–9, all ✅; last changed in `02e0afa`, 2026-12-11). Status:
approved 2026-12-18 (see Decisions).

## Product

**Frontrow**, a small ticketing site for concerts and talks. An organiser creates an event with a seat map (rows of
numbered seats) and, optionally, a standing tier sold as interchangeable tickets. Buyers pick seats on the map, or
ask for "best available N together", or take standing tickets. Their choice is **held for them for a few minutes**
while they pay, and the map shows everyone else which seats are held or sold, as it happens. When a popular event
goes on sale, hundreds of people press Buy in the same second: the site must sell every ticket exactly once, never
two people the same seat, never more than the standing tier holds, and never more than 4 tickets to one customer.
A **crowd simulator**, clearly labelled as outside the product, plays the rush on demand so you can watch it.

## Choices

The scenario: one Postgres database, events of up to a few thousand seats, flash sales where hundreds of buyers
compete for the same event (and the same seats) within a second, checkout that takes minutes (holds), several app
instances behind a load balancer. Correctness beats raw throughput; throughput must not collapse under contention.

| Concern | Options in the lesson | Kept | Why (episode / contract / measurement) | Assumptions | Switch to … if |
|---|---|---|---|---|---|
| Taking a specific seat | `seat-counter-only` ❌ / `seat-conditional-write` | **conditional write on the seat row** (`… WHERE id = ? AND status = 'available' AND hold has lapsed`); zero rows changed = "taken", not an error | ep 3 `SeatBookingContractTest`: 500 buyers for A5 → exactly 1; 1,000 buyers over 100 seats → 0 sold twice (`seat-counter-only`: 7–10 sold twice) | the seat row is the source of truth | – |
| Several seats in one hold | (lesson holds one seat at a time) | **all-or-nothing in one transaction:** `SELECT … WHERE id IN (…) ORDER BY id FOR UPDATE`, check every one is free, then claim them all | composition of ep 3 (seat row as truth) and ep 4 (lock in one consistent order: `DeadlockDemoTest`) | a buyer takes ≤ 4 seats at once (the per-customer limit) | – |
| "Best available N together" | `block-no-lock` ❌ / `pessimistic` | **lock the event's open seats in seat order (`ORDER BY row, number FOR UPDATE`), choose the block in Java, hold it** | ep 4 `BlockBookingContractTest`: no seat shared, blocks adjacent, all sell; `block-no-lock`: 128–144 seats sold twice, deadlocks; ordered locking: none | events of a few thousand seats; best-available requests for one event take turns | arenas with tens of thousands of seats: lock per section, not per event |
| Read-decide-write with logic in between | `naive` ❌ / `optimistic` / `for-update` | **`FOR UPDATE`** wherever Java decides between the read and the write (best-available, the limit) | ep 5 sweep: `for-update` 0.67–0.87× of `conditional-write` at 5–200 VUs; `optimistic` 0.25–0.41× with 4–7 retries per booking on a hot row; no crossover above 1 VU | contended rows | low contention and long think time between read and write: version column + retry |
| The event's seat counter | a cached `available_seats` updated with each sale (eps 2–4) | **no counter for seated events:** availability is counted from the seat rows (indexed) | ep 8: one hot row caps throughput (~520–800 bookings/s on one row, this laptop); every confirm would queue on it | ≤ a few thousand seats per event: the count is cheap | a much larger venue: a counter per section, updated in the confirm transaction |
| Standing tier (interchangeable tickets) | `naive` ❌, `conditional-write`, `optimistic`, `for-update`, `queue`, `unit-pool` | **unit pool:** a capped pool of one row per unit, claimed with `FOR UPDATE SKIP LOCKED`, refilled inline from the ledger; holds count while `expires_at > now()` | ep 9 `InventoryContractTest`: reserves exactly the stock, pool ≤ cap, abandoned holds return capacity, a hold claims once; Shopify case study | holds are needed (checkout takes minutes), so a plain decrement isn't enough | no holds (instant purchase): the episode-2 conditional write on the tier's counter |
| Serialising one hot row | `queue` (one writer per event, in-process) | **dropped** | ep 8: in one JVM only; measured 0.54–0.86× of `conditional-write`; the app runs several instances | – | one writer per event across instances: a queue partitioned by event (Kafka keyed by event id), the lesson's noted follow-up |
| Holds during checkout | `lease-db` / `lease-redis` ❌ | **lease as data in Postgres:** `reserved_until` + the order it belongs to, on the seat row; expiry is a `WHERE` clause, no cleanup needed for correctness | ep 7 `SeatHoldContractTest` (one holder, expiry, only the holder confirms); `ConfirmCrashContractTest`: Redis + Postgres disagree after a crash between the writes, one database can't | the hold and the sale live in the same database | – (never split the hold and the sale across two stores) |
| Paying | – | **one transaction:** confirm every held seat (`… AND reserved_until > now()` must match all of them) and claim the standing hold, issue tickets; anything less rolls back and says "hold expired" | ep 7 crash contract; ep 9 claim | the payment itself is a demo step (no card processor) | a real processor: authorise first, then confirm; on a lapsed hold, void the authorisation |
| Max 4 tickets per customer | `limit-naive` ❌ / `limit-serializable` / `limit-customer-counter` | **one row per (event, customer) to collide on:** lock it (`INSERT … ON CONFLICT DO NOTHING`, then `SELECT … FOR UPDATE`), then count the customer's tickets + live holds | ep 6: `limit-naive` 50 tabs → 22–23 tickets; sweep: counter 0.60–0.98×, `SERIALIZABLE` 0.20–0.36× and gives up 65–87 of 2,000 at 200 VUs | the limit counts holds too (so nobody hoards seats in 20 tabs), and lapsed holds stop counting | – |
| Retries | `TransactionRetrier` (40001, 40P01, version conflicts) | **kept, small:** at most 3 attempts on 40001/40P01 only, counted as `frontrow.retries{reason}` | none of the kept paths should hit them (ordered locks, no SERIALIZABLE); a retry is a signal to look at | – | – |
| A seat sold twice, whatever the code does | (deliberately absent in the lesson, "a fix we add later") | **database constraints:** a unique index on `tickets(seat_id)`, `on_hand >= 0`, status checks | belt and braces under the conditional writes | – | – |

**Dropped:**
- every ❌ strategy: `NaiveBookingStrategy`, `SeatCounterOnlyStrategy`, `BlockNoLockStrategy`, `LimitNaiveStrategy`,
  `RedisLeaseStrategy`;
- the alternatives not kept: `OptimisticBookingStrategy`, `QueueBookingStrategy`, `LimitSerializableStrategy`, the
  plain `conditional-write` event counter, and the `version` column;
- the strategy interfaces and `?strategy=`;
- `FailureInjector`, `FailurePoint` and `SimulatedCrashException` (QA kills the container instead);
- `DeadlockDemoTest`, `SerializableWriteSkewDemoTest` and the k6 measurement scripts (lesson material);
- **Redis:** the lesson needs it only for `lease-redis` ❌.

## App shape

| Module | From the lesson | Owns | Notes |
|---|---|---|---|
| **app** | the whole module, reshaped | Postgres `frontrow` | Entry point at 31100: UI from its jar + `/api`. Packages by product area: `events` (organiser: create events, seat maps, standing tiers), `seats` (map, hold by seat, best available), `standing` (unit pool), `orders` (an order = one checkout: its seat holds and standing hold, one expiry; pay, release), `limits` (per-customer rule), `support` (retrier, SQL helpers). |
| **crowd** | new; plays the role of k6 in the lesson | – | **Not part of the product.** A small Spring Boot service that sends N concurrent buyers (virtual threads) at the app's public API: "50 buyers for seat A5", "200 buyers for the standing tier", "20 groups of 4 together". Reports what each buyer was told. The UI reaches it through the app's `/api/demo-crowd/**` route, labelled as demo and off in production values, like webhooks' demo merchant. |

**Data model** (Flyway, `ddl-auto` none; JdbcClient with explicit SQL, the SQL is the point):
`events`, `seats` (`status available|sold`, `order_id`, `reserved_until`), `standing_tiers` (the ledger: `on_hand`),
`reservation_units` (the pool, PK `(tier_id, id)`), `orders` (`buyer`, `event_id`, `status held|paid|released|expired`,
`expires_at`, standing quantity), `tickets` (one per seat or standing unit; unique `seat_id`), `customer_limits`
(one row per (event, buyer), the row to collide on).

**Datastores:** Postgres 18 only. Jaeger for traces.

## Production defaults

- **Config from the environment only:** `.env.example`; `run.sh` generates the DB password; no
  `spring-boot-docker-compose`.
- **Validation:**
  - seat labels match `[A-Z]{1,2}[0-9]{1,3}`;
  - 1–4 seats per hold, and a quantity of 1–4 (the per-customer limit);
  - event sizes bounded (rows ≤ 50, seats per row ≤ 60, standing ≤ 100,000);
  - buyer ids match a pattern;
  - JSON numbers taken exactly as sent (webhooks' E1 lesson).
- **Errors as `ProblemDetail`,** with an `errors` array for validation, and a domain error code the UI can act on:
  - `seat-taken` (409, naming the seats);
  - `sold-out` (409);
  - `limit-reached` (422, "you have 3 of 4");
  - `hold-expired` (409);
  - `not-yours` (403).
- **OpenAPI** (springdoc) with Swagger UI.
- **Actuator** on its own management port (31150), with liveness and readiness (readiness includes the DB) and
  `/actuator/prometheus`.
- **The plain-path filter** (dot segments, `;` parameters, encoded dots → 400).
- **Request bodies** capped at 64 KB, answered with 413.
- **Structured JSON logs** with the trace id. INFO lines:
  - hold taken or refused, with the reason;
  - order paid;
  - hold expired, when the sweeper marks it;
  - pool refilled.
- **OpenTelemetry to Jaeger.** Scheduled jobs and actuator requests aren't traced (webhooks' O3 lesson).
- **The `X-Trace-Id` filter.**
- **Timeouts:**
  - `statement_timeout` 5 s and `lock_timeout` 3 s (Hikari `connection-init-sql`), so a stuck lock answers 503
    instead of hanging a request;
  - crowd → app calls: connect 2 s, read 10 s.
- **Hikari pool** 20, as measured in the lesson. A pool bigger than the database can serve makes contention worse
  (the lesson's pool-size table).
- **Graceful shutdown.**
- **Jobs:**
  - a sweeper marks lapsed orders `expired` (housekeeping only: correctness never waits for it);
  - retention deletes released and expired orders after 30 days.
- **Images** via `bootBuildImage`; every JVM sized as in the pilot.

**Known limits:**
- no buyer authentication (Open question 1);
- the payment is a demo step;
- best-available locks the whole event's open seats, so one event's best-available requests take turns.

## Screens

The top bar has a buyer switcher (`alice`, `bob`, `carol`, … or type a name), the environment badge, the theme
toggle and a link to the lesson.

1. **Events:** the list of events with availability (seats left, standing left), plus "Create event" for organisers.
2. **Event:** the seat map, live, with the standing tier panel and the buy panel.
3. **Checkout:** the order being held, its countdown, Pay and Release.
4. **My tickets:** the buyer's paid orders and their tickets.
5. **Crowd:** the demo crowd simulator, with what each simulated buyer was told and what the database holds afterwards.

Detail:

- **Event.**
  - The seat map is a grid by row. Each seat is `available`, `held by you`, `held` (someone else's) or `sold`, by
    colour **and** pattern/label, never colour alone. It is refreshed every 2 s and after every action; changed seats
    flash.
  - Click seats to select up to 4, then "Hold seats". Or use "Best available [N] together".
  - The standing tier panel shows "left: 412 of 500" and a quantity, then "Hold".
  - Refusals appear inline with the server's reason: "A14 was just taken", "You have 3 of 4 tickets for this event",
    "Sold out".
- **Checkout.**
  - The held seats and standing quantity, and a countdown to `expires_at`. The time comes from the server, so the
    countdown is honest after a reload.
  - Pay: tickets are issued and you go to My tickets. Release: everything returns at once.
  - An expired hold shows "Your hold expired at 14:32:10, the seats are back on sale" and Pay is disabled.
- **Crowd.**
  - Scenarios with parameters: same seat (buyers), whole event (buyers per seat), groups of N together, standing
    rush (buyers, quantity), one customer in many tabs (tabs).
  - Run shows a live tally of what buyers were told (held / taken / sold out / limit reached / error).
  - Then the **database's** answer: seats sold once, seats sold twice (must be 0), standing tickets vs stock, the
    pool size vs its cap, and the customer's tickets.
  - Labelled: "simulated buyers, outside the product".

**Behind the scenes panel:**
- the last 20 API calls (method, path, status, duration, trace id → Jaeger at 31130);
- facts returned on purpose:
  - "conditional write: 1 row changed" or "0 rows changed: A14 is held by someone else";
  - "locked 137 open seats in seat order to choose 4 together; waited 12 ms for the lock";
  - "standing: 3 units taken from the pool, 2 locked rows skipped (other buyers), pool refilled +200 from the
    ledger";
  - "your limit: 3 of 4 (2 tickets, 1 live hold)";
  - "hold expires 14:32:10, database clock";
  - "retried 0×".

  No other buyer's identity is shown: held seats show "held", not by whom.

## ACCEPTANCE.md draft

Shared setup: `run.sh up` (local hold time, see Open question 2: **2 min**). "Within N s" is measured from the
step's action. Each journey creates its own event with a unique name, so journeys don't interfere, and checks state
through the API (`/api/events/{id}/stats`, `/api/orders/{id}`) as well as the UI. Invariant checked at the end of
every journey (the **ledger check**, `GET /api/events/{id}/stats`): no seat has more than one ticket, sold seats =
seat tickets, standing tickets ≤ stock, pool rows ≤ cap.

**J1. Organiser creates an event.**
1. On Events, "Create event": name "J1 Quartet", 10 rows × 20 seats, standing tier 500.
   - The event is listed with "200 seats, 500 standing".
   - Its page shows a 10 × 20 map, all `available`, and "left: 500 of 500".
2. Create an event with 0 rows and no standing tier.
   - A 400 ProblemDetail names the field. No event is created.

**J2. Hold seats, pay, and everyone else sees it.**
1. As alice, on a new event, select A1, A2, A3 and click "Hold seats".
   - Checkout shows 3 seats and a countdown starting at 2:00 (±2 s).
   - On the map, the 3 seats show `held by you`.
2. In a second browser context as bob, open the same event.
   - Within 3 s, A1–A3 show `held`. Holding A2 answers 409 `seat-taken` naming A2, and the UI shows "A2 was just
     taken".
3. As alice, click Pay.
   - My tickets lists 3 tickets: A1, A2, A3.
   - Within 3 s, bob's map shows them `sold`.
   - Stats: 3 seats sold, 3 tickets; the order is `paid`.
4. Click Pay again (a replayed request to the same order).
   - The answer is 200 with the same 3 tickets. No new tickets are issued.

**J3. Fifty buyers, one seat.**
1. On Crowd, run "same seat": 50 buyers, seat A5, of a new event.
   - Exactly 1 buyer is told `held`, and 49 are told `taken`. 0 errors (no 5xx).
   - The database view shows A5 held by exactly one order.
2. Run "whole event": 1,000 buyers over the event's 200 seats, each buyer one seat at random, and each successful
   buyer pays.
   - Seats sold twice: 0. Every ticket's seat is unique. Tickets = held-then-paid answers.
   - The ledger check passes.

**J4. Best available together.**
1. On Crowd, run "groups together": 60 groups of 4 for a new event of 10 rows × 20 seats.
   - Exactly 50 groups get a hold (each row splits into 5 blocks of 4), and 10 are told `sold out`.
   - Every held block is 4 adjacent seats in one row, and no seat is in two orders.
   - No deadlock (`40P01`) in the app log during the run, and `frontrow.retries` didn't grow.
2. In the UI, alice asks for "best available 2" on a fully held event.
   - "No 2 seats together are free" is shown, and nothing is held.

**J5. The standing-tier rush.**
1. Create an event with only a standing tier of 10.
2. On Crowd, run "standing rush": 50 buyers × 1 ticket, all paying at once.
   - Exactly 10 are told `held` and 40 `sold out`. 0 errors.
   - After paying: 10 tickets, the ledger's `on_hand` is 0, and the pool never exceeded its cap.
3. As alice, try to hold 1.
   - `sold out`, and the UI says so.

**J6. Four per customer, however many tabs.**
1. On Crowd, run "one customer, many tabs": customer carol, 20 tabs, each holding one different seat of a new event,
   all at once.
   - Exactly 4 are told `held`, and 16 are told `limit reached`.
   - Stats: carol has 4 live held seats.
2. As carol in the UI, try to hold a fifth seat.
   - 422 `limit-reached` with "You have 4 of 4 tickets for this event".
3. As bob, hold 1 seat.
   - `held`. The limit is per customer.

**J7. A hold runs out.**
1. As alice, hold B1, B2 and 2 standing tickets on a new event (standing 5).
   - Checkout counts down from 2:00.
2. Wait until the countdown ends, plus 5 s.
   - Checkout says the hold expired, and Pay is disabled. Pay through the API answers 409 `hold-expired`.
   - No ticket was issued.
3. As bob, hold B1 and B2. As carol, hold 4 standing tickets. As dave, hold 1 standing ticket.
   - All are `held`. The lapsed hold freed the seats, and all 5 standing tickets can be held again.
4. As alice, hold 4 other seats (D1–D4).
   - `held`. Her lapsed hold no longer counts toward her limit of 4.

**J8. The app dies mid-checkout, and the database goes away.** Failures are triggered from outside.
1. As alice, hold C1 and C2. Note `expires_at`.
2. `docker kill showcase-contention-app-1`, then `docker start` it.
   - Within 60 s the app is healthy.
   - Checkout (after a reload) shows the same order with the **same** `expires_at`.
   - bob still can't hold C1.
   - alice pays: 2 tickets.
3. `docker stop showcase-contention-postgres-1`.
   - Within 10 s the Event page shows a banner from a 503 ProblemDetail ("the database is unavailable"), and doesn't
     crash.
   - `/actuator/health/readiness` on 31150 is DOWN.
   - The request log shows the failed calls with trace ids.
4. `docker start` it.
   - Within 60 s pages load again, and readiness is UP.
   - The ledger check passes: no half-sold seats, and C1/C2 are sold to alice once.

## Ports and memory

All ports are bound to `127.0.0.1`.

| Slot | Port | Use |
|---|---|---|
| +00 | 31100 | app: UI + `/api` |
| +01 | 31101 | crowd (`bootRun` only; inside the compose network otherwise) |
| +20 | 31120 | Postgres |
| +30 / +31 | 31130 / 31131 | Jaeger UI / OTLP HTTP |
| +50 / +51 | 31150 / 31151 | app / crowd management ports (actuator) |
| +90 | 31190 | Vite dev server |

| Container | `mem_limit` | JVM heap | Note |
|---|---|---|---|
| app (+ UI) | 512m | `-Xmx256m` | Hikari 20; the lesson's app is one JVM like this one (not measured there; estimate) |
| crowd | 320m | `-Xmx128m` | up to 1,000 virtual-thread buyers |
| postgres | 512m | – | `max_connections` 50 |
| jaeger | 384m | – | as in the pilot |
| **Total** | **1.7 GB of limits** | | expect about 0.8 GiB in use; measured at build time |

Every JVM sets `MaxMetaspaceSize`, `ReservedCodeCacheSize` and `-Xss` as in the pilot.

## Deployment shape

- **Stateful:** CloudNativePG `Cluster` (one database `frontrow`, one role). Production: managed Postgres. There is no
  Redis, Kafka or object storage.
- **Scaling:**
  - **app**: stateless (every hold, lock and limit lives in Postgres), so it scales out. HPA on CPU, 2–6 replicas.
  - The ceiling is the database: replicas × Hikari pool must stay under `max_connections` (or put PgBouncer in
    transaction mode in front; nothing here needs session state).
  - `DEPLOYMENT.md` states the measured hot-row ceiling from the lesson as the reason the seat counter is gone.
- **crowd:** demo only: `crowd.enabled` is on in `values-local.yaml`, off in production, together with the app's demo
  route.
- **PDB** `minAvailable: 1`. Probes on the management port. NetworkPolicy: app → Postgres, crowd → app, app → Jaeger.
- **The sweeper and retention jobs** run in every replica and are safe to run concurrently: each is a single
  conditional `UPDATE` or `DELETE`. A `pg_try_advisory_xact_lock` keeps them from doing the same work twice.

## Open questions

1. **Buyer identity.** The lesson takes `userId` from the request.
   - *Recommended:* the same as webhooks: a buyer switcher, no authentication, and a stated known limit. The 4-per-
     customer rule then means "per buyer name". Real accounts would be a separate lesson (api-design ep 8).
2. **Hold time.**
   - *Recommended:* configurable (`HOLD_TTL`). Production values use 10 min. Local `run.sh` uses 2 min, so J7 (expiry)
     runs in about 2 minutes. The UI always shows the server's own expiry.
   - Alternative: 10 min everywhere, with J7 taking 10 minutes.
3. **How the rush is played.**
   - *Recommended:* the **crowd** demo container. Real concurrency comes from virtual threads on the server side,
     and the UI shows the database's verdict.
   - A browser-side generator can't do it: browsers open about 6 connections per host, so 50 "simultaneous" buyers
     would arrive 6 at a time and the contention would be weak.
   - Alternative: no simulator; QA drives concurrency from Playwright's API client only.

## Decisions (orchestrator, 2026-12-18, under the user's delegation)

Approved with the recommended answers: (1) a buyer switcher, no authentication, a stated known limit and a
production blocker in DEPLOYMENT.md, as webhooks; (2) `HOLD_TTL` configurable, 10 min in production values, 2 min
locally; (3) the crowd simulator as a demo container behind `/api/demo-crowd`, off in production values.
Checked against the lesson README: optimistic 0.25–0.41× of conditional-write; limit-customer-counter over
limit-serializable (1.4–15 retries per booking, up to 87 of 2,000 given up).

Corrected before the build (the draft contradicted the 4-per-customer limit): J7 step 3 had bob holding 7 tickets,
now bob, carol and dave share them and step 4 checks alice's limit; a hold takes at most 4 seats, not 8.
