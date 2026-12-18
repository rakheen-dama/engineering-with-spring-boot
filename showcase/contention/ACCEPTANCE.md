# Acceptance: Frontrow (contention showcase)

The user journeys approved with [PLAN.md](PLAN.md) on 2026-12-18. QA runs them as they are written; a journey that
fails is a finding about the app, so fix agents never edit this file.

Shared setup: `run.sh up` (local hold time **2 min**, PLAN.md decision 2). "Within N s" is measured from the
step's action. Each journey creates its own event with a unique name, so journeys don't interfere, and checks state
through the API (`/api/events/{id}/stats`, `/api/orders/{id}`) as well as the UI. Invariant checked at the end of
every journey (the **ledger check**, `GET /api/events/{id}/stats`): no seat has more than one ticket, sold seats =
seat tickets, standing tickets ≤ stock, pool rows ≤ cap.

## J1. Organiser creates an event
1. On Events, "Create event": name "J1 Quartet", 10 rows × 20 seats, standing tier 500.
   - The event is listed with "200 seats, 500 standing".
   - Its page shows a 10 × 20 map, all `available`, and "left: 500 of 500".
2. Create an event with 0 rows and no standing tier.
   - A 400 ProblemDetail names the field. No event is created.

## J2. Hold seats, pay, and everyone else sees it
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

## J3. Fifty buyers, one seat
1. On Crowd, run "same seat": 50 buyers, seat A5, of a new event.
   - Exactly 1 buyer is told `held`, and 49 are told `taken`. 0 errors (no 5xx).
   - The database view shows A5 held by exactly one order.
2. Run "whole event": 1,000 buyers over the event's 200 seats, each buyer one seat at random, and each successful
   buyer pays.
   - Seats sold twice: 0. Every ticket's seat is unique. Tickets = held-then-paid answers.
   - The ledger check passes.

## J4. Best available together
1. On Crowd, run "groups together": 60 groups of 4 for a new event of 10 rows × 20 seats.
   - Exactly 50 groups get a hold (each row splits into 5 blocks of 4), and 10 are told `sold out`.
   - Every held block is 4 adjacent seats in one row, and no seat is in two orders.
   - No deadlock (`40P01`) in the app log during the run, and `frontrow.retries` didn't grow.
2. In the UI, alice asks for "best available 2" on a fully held event.
   - "No 2 seats together are free" is shown, and nothing is held.

## J5. The standing-tier rush
1. Create an event with only a standing tier of 10.
2. On Crowd, run "standing rush": 50 buyers × 1 ticket, all paying at once.
   - Exactly 10 are told `held` and 40 `sold out`. 0 errors.
   - After paying: 10 tickets, the ledger's `on_hand` is 0, and the pool never exceeded its cap.
3. As alice, try to hold 1.
   - `sold out`, and the UI says so.

## J6. Four per customer, however many tabs
1. On Crowd, run "one customer, many tabs": customer carol, 20 tabs, each holding one different seat of a new event,
   all at once.
   - Exactly 4 are told `held`, and 16 are told `limit reached`.
   - Stats: carol has 4 live held seats.
2. As carol in the UI, try to hold a fifth seat.
   - 422 `limit-reached` with "You have 4 of 4 tickets for this event".
3. As bob, hold 1 seat.
   - `held`. The limit is per customer.

## J7. A hold runs out
1. As alice, hold B1, B2 and 2 standing tickets on a new event (standing 5).
   - Checkout counts down from 2:00.
2. Wait until the countdown ends, plus 5 s.
   - Checkout says the hold expired, and Pay is disabled. Pay through the API answers 409 `hold-expired`.
   - No ticket was issued.
3. As bob, hold B1 and B2. As carol, hold 4 standing tickets. As dave, hold 1 standing ticket.
   - All are `held`. The lapsed hold freed the seats, and all 5 standing tickets can be held again.
4. As alice, hold 4 other seats (D1–D4).
   - `held`. Her lapsed hold no longer counts toward her limit of 4.

## J8. The app dies mid-checkout, and the database goes away

Failures are triggered from outside.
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
