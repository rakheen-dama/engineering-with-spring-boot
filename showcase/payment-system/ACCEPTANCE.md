# Acceptance: payment-system (Copperbell)

Approved with the plan on 2026-12-18 and frozen: fix agents may not edit this file. The wording is the plan's. How
each limit adds up is in `PLAN.md` ("The journeys against the plan's own timings"), the local timings in "Local-only
timings" there.

**Shared setup:** `run.sh up` with the local timings below. Sign in as `demo` (merchant Demo Mugs), `other` (a second
merchant) or `operator`. Test cards: `4242 4242 4242 4242` approves, `4000 0000 0000 0002` is declined. "Within N s"
runs from the step's action. *Approvals* means what the **card network** recorded for that payment as approved and not
reversed. API steps use a signing helper in `qa/support`, and each journey creates its own payments. Don't start J6
within 5 minutes of midnight UTC, because the settlement day would change under it.

**Checked at the end of every journey:** every currency's ledger total is 0, and no payment of the journey has more than
one approval.

**J1. A customer pays, and the shop hears about it.**
1. In the demo shop, pay with the approving card.
   - Within 5 s the shop says "Paid". Payments shows the payment `succeeded`, one attempt, last four 4242.
   - Approvals: 1.
   - Within 10 s the history shows 5 changes ending in `succeeded`. The shop has received, verified,
     `payment_intent.processing` and `payment_intent.succeeded`, once each.
   - The merchant's balance has grown by exactly the amount.
2. Start a new order, pay with the declining card, then with the approving one.
   - First "Declined"; the payment is back to `awaiting card`. Then "Paid".
   - Two attempts: `failed (card_declined)` and `succeeded`. Approvals: 1.
3. Sign in as `other`.
   - Neither payment is listed, and opening one by its id answers 404.
4. Set the shop's webhooks to answer 503. Pay a new order, wait 20 s, then set them back to normal.
   - The payment succeeded within 5 s regardless.
   - The delivery log showed retries. Within 60 s of the repair both events are delivered, each with one id.

**J2. The card number goes nowhere but the vault.**
1. Pay in the demo shop with a freshly generated valid number, used only here. Wait until its webhooks are delivered.
2. Search for that number, plain and in groups of four:
   - in every request the shop's server received;
   - in every container's log since the journey began;
   - in every row of all six databases, and in both change-stream topics;
   - in the payment's trace in Jaeger.

   Found: 0 times. The same searches find the payment's id in at least the databases, the topics and the trace.
3. Look at the vault's row for the card.
   - The last four digits are there; the encrypted number is gone.
4. Send a charge to the signed API with a `card` object instead of a token, then call `/v1/tokens` with a plain card.
   - Both answer 400, and the network has seen neither.

**J3. The same request, twice.**
1. Through the API, create a payment and charge it with idempotency key K. Send the charge again, newly signed, with K.
   - Both answer 201 with the **same** attempt id. Approvals: 1.
2. Use K to charge a different payment.
   - 422 `idempotency-key-reused`. That payment has no attempts.
3. Resend a captured request byte for byte, then change its body, then change only its `Idempotency-Key`.
   - 401 each time.
4. Send two charges for one new payment at the same moment, without keys.
   - One 201, one 409. Approvals: 1.
5. In the demo shop, let the server answer Pay but drop the answer before the browser gets it. Press Pay again.
   - "Paid", with one attempt. Approvals: 1.

**J4. The network's answer is lost.**
1. On Outside world, "lose the next answer". Pay in the demo shop.
   - Within 12 s the shop says it doesn't know yet and not to pay again. The payment is `processing`, its attempt
     `unknown`.
   - The network already shows 1 approval.
2. While it is unknown, charge the payment again through the API.
   - 409. No second authorization at the network.
3. Wait.
   - Within 40 s of pressing Pay, the payment is `succeeded`, settled by `inquiry`, and the shop's page says "Paid".
   - Approvals: 1. The attempt's trace includes the inquiry.
4. "Lose the next request", and pay a new order.
   - Within 40 s the payment is back to `awaiting card` and the shop offers to try again. Approvals: 0.
   - Pay again: "Paid". Approvals: 1.

**J5. payment-service is killed in the middle of a charge.** Triggered from outside.
1. "Lose the next answer", then press Pay in the demo shop. As soon as the network shows the approval, and no later
   than 5 s after pressing Pay, kill payment-service (SIGKILL).
   - The shop says it doesn't know yet.
2. Start payment-service again at once.
   - Ready within 60 s. The payment is `processing` and its attempt `pending`: nothing recorded the answer.
     (Skip this check if readiness took longer than 55 s after Pay; the sweeper may already have run.)
3. Don't touch anything.
   - Within 3 minutes of pressing Pay, the payment is `succeeded`, settled by `inquiry`.
   - The history shows `pending`, `unknown`, `succeeded`. Approvals: 1. The shop's page says "Paid".
4. Send the shop's original charge again with the same idempotency key.
   - 201 with the same attempt, `succeeded`. Approvals: still 1.

**J6. The settlement file disagrees with us.**
1. Through the API, take three payments: 11.00, 12.00 and 13.00. On Outside world, leave the 12.00 out of the
   settlement file and settle the 13.00 as 12.50.
2. Wait 40 s (the local margin is 30 s). As `operator`, "Run today's file".
   - Within 15 s the run is listed.
   - Discrepancies: the 12.00 as `missing at network`, and the 13.00 as `amount mismatch` (ours 13.00, theirs 12.50).
     Nothing about the 11.00.
   - Ledger open items: +12.00 and +0.50 for those two. The 11.00 has none. Total 0.
3. Run the file again.
   - Still one row per discrepancy; no new journal for any of the three.
4. Put the 12.00 back into the file and run again.
   - Its discrepancy is closed ("found in a later file") and its open item is gone.
   - Mark the 13.00 reviewed with a note. The note and who wrote it are shown, and the +0.50 **stays** open: reviewing
     moves no money.

**J7. The change stream is down; payments aren't.** Triggered from outside.
1. Kill Kafka Connect. Take 5 payments through the API.
   - All 5 `succeeded` within 5 s each.
   - Within 20 s the panel says the change stream is down. The payments' history says "not arrived yet".
2. With Connect still down, kill payment-service and start it again.
   - Ready within 60 s, and a sixth payment succeeds.
3. Start Kafka Connect.
   - Within 3 minutes all 6 histories have their 5 changes in order, and the balance has grown by exactly the
     six amounts. The shop has received each `succeeded` event with one id.
4. In psql, as the database's administrator, cancel a payment that awaits a card.
   - Within 10 s the change is in that payment's history, although no service made it.

**J8. Every change is delivered twice; the ledger doesn't move.** Triggered from outside.
1. Take 3 payments and wait until the balance includes them. Note the balance, the account totals, the number of
   journals and the number of history rows.
2. Stop reconciliation-service. Rewind its consumer group to the start of both topics. Start it again.
   - While it is stopped, Reconciliation shows an error banner and Payments still works.
3. Wait until the group has read everything again (within 2 minutes).
   - Balance, totals, journals and history rows are exactly as noted. The total is 0.
