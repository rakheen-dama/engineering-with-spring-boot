# Acceptance: digital-wallet (Pennywell)

Approved with the plan on 2026-12-18 and frozen: fix agents may not edit this file. The wording is the plan's. How each
limit adds up is in `PLAN.md` ("The journeys against the plan's own limits and timings"), the local timings in
"Local-only timings" there.

**Shared setup:** `run.sh up` with the local timings below. Each journey opens its own people (fresh handles, called Ada,
Ben and so on here) with a linked card and bank, and tops them up as stated. "Within N s" runs from the step's action.
API steps act as the named person. Every fault is switched off at the end.

**The books, checked at the end of every journey.** Wait until nothing of the journey is in progress, then "Check now":
movements out of balance 0; balances that differ 0; total 0; money on hold equals the open cash-outs; unexplained
difference with the network 0.

**J1. Money in, across and out.**
1. As Ada, top up 100.00 with the working card.
   - Shown as pending at first, and the balance hasn't changed. Within 10 s the balance is 100.00.
2. Send Ben 30.00 with a note.
   - Ada has 70.00 and Ben 30.00 at once. The movement shows two entries, −30.00 and +30.00, sum 0.
3. As Ben, cash out 20.00.
   - The balance is 10.00 at once. Within 10 s the cash-out is `paid`.
   - Ben has notifications for the payment, the cash-out and its arrival, once each, within 5 s of each event.
4. As Ada, top up 50.00 with the declined card, then try to send 70.01.
   - The top-up is `declined` within 10 s, and the balance is still 70.00. The transfer: "You have 70.00" (422).
5. As Carol, open Ada's movement by its address, then Books.
   - 404, then 403.

**J2. Two people pay each other at the same moment.**
1. Ada and Ben have 100.00 each. On Outside world, run *Back and forth* for them (1.00, 100 times each way).
   - Within 30 s: 200 paid, 0 refused, 0 errors. Both have 100.00 again. Each of the 200 payments is one movement.
   - Deadlocks reported by Postgres for the wallet database: no more than before.
2. Dan has 50.00. Through the API, send Ada 20 transfers of 10.00 at once, each with its own key.
   - Exactly 5 answer 201 and 15 answer 422 `insufficient-funds`. Dan has 0.00, Ada 50.00 more.
3. Dan has 50.00 again. At the same moment, cash out 50.00 and send Ben 50.00.
   - Exactly one succeeds. Dan's balance is 0.00, never less.

**J3. The same request, twice.**
1. As Ada, double-click Send for 5.00.
   - One movement.
2. Let the server get the next transfer, but drop the answer before the page sees it.
   - The page says it got no answer. Press Send again: "Already paid at hh:mm:ss, not paid twice". One movement.
3. Through the API, send five copies of one transfer at once, with the same key.
   - One 201 and four 200, all with the same movement id. The money moved once.
4. Use that key again for another amount; then as Ben for a transfer of his own; then send a transfer without a key.
   - 422 `idempotency-key-reused`; 201; 400. Only Ben's moved money.
5. Start a top-up and, before it is credited, send a transfer with the key `top-up:<its id>`.
   - Both go through: the transfer at once, the credit within 10 s.

**J4. The bank goes quiet in the middle of a cash-out.**
1. Ada has 50.00. Turn *Quiet* on and cash out 20.00.
   - Within 8 s: `unconfirmed`, "20.00 is on hold, we're asking the bank". Balance 30.00, on hold 20.00.
   - The network already shows one payout.
2. While it is quiet, try to send 40.00, then repeat the cash-out request with the same key.
   - 422: the held money can't be spent. Then the same cash-out again, and still one payout at the network.
3. Turn *Quiet* off, at most 70 s after step 1.
   - Within 60 s the cash-out is `paid`, learned by lookup. One payout, balance 30.00.
   - *Send lost events now* changes nothing.
4. *Fail the next payout*, and cash out 10.00.
   - Within 10 s: `given back`, balance 30.00, with both movements in the activity.
5. Cash out 10.00. When it is `paid`, press *Send this payout back*.
   - Within 10 s: `returned by the bank`, balance 30.00, and Ada is notified. Its three movements are all there.

**J5. funding-service is killed in the middle of a cash-out.** Triggered from outside.
1. Ada has 50.00. Turn *Quiet* on and cash out 20.00. As soon as the network shows the payout, and no later than 3 s after
   pressing the button, kill funding-service (SIGKILL).
   - The page says it got no answer. The balance is 30.00. Sending Ben 5.00 works.
2. Turn *Quiet* off and start funding-service.
   - Ready within 60 s. Without anyone pressing anything, the cash-out is `paid` within 2 minutes of the start.
   - The network shows one payout. The balance is 25.00.
3. Send the original request again with its key.
   - The same cash-out, `paid`. Still one payout.

**J6. wallet-service is killed in the lunch rush.** Triggered from outside.
1. Open a new shop and run *Lunch rush* on it (0.01 per payment).
2. 5 s after the first payment, kill wallet-service (SIGKILL) and start it again at once.
   - Ready within 60 s. The tally shows payments waiting, then going on.
3. Wait for the rush to end.
   - Within 3 minutes of the start every payment has an answer, and none was given up.
   - Payments told "paid" = movements into the shop = the shop's balance in cents. No key has two movements.
   - What the customers lost together is what the shop gained.
4. As the shop, send its whole balance to a supplier.
   - It goes through in one payment, and the shop has 0.00.

**J7. Nobody is listening; money still moves.** Triggered from outside.
1. Stop notification-service. Send 5 transfers from Ada to Ben.
   - Each is done within 2 s. The bell shows that notifications are unavailable; everything else works.
2. Kill Kafka as well. Send 5 more.
   - Each is done within 2 s. wallet-service stays ready. Behind the scenes shows 5 waiting in the outbox.
3. Start Kafka, then notification-service.
   - Within 2 minutes Ben has exactly 10 notifications for these payments, in the order they happened.

**J8. The network repeats itself, forgets, and gets a sum wrong.**
1. *Lose the next event*, and top up Ada 25.00.
   - Pending at first. Within 45 s it is credited, learned by lookup.
   - *Send lost events now*: the event arrives, and the balance stays the same.
2. *Send the next event twice, under two ids*, and top up 10.00.
   - Within 10 s it is credited once. The network shows two events delivered.
3. *Charge the next card 1.00 too much*, and top up 10.00.
   - Within 10 s the top-up says "we're looking into it". Nothing is credited.
   - Books lists it under *needs a person*, 11.00 there against 10.00 here. Unexplained is still 0.
4. Post an event with a wrong signature to the public webhook address.
   - 400, and nothing changes.
