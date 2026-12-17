# Acceptance: Hookline (webhooks showcase)

The user journeys QA runs (`qa/journeys/`), approved with `PLAN.md` on 2026-12-17. Fix agents may not edit this
file, and no journey or criterion may be weakened to make it pass.

Shared setup: `run.sh up` (local demo retry schedule, see Open question 2). Accounts are `acct_demo` and
`acct_other`, and the demo merchant hooks are `shop` and `other`. "Within N s" is measured from the step's
action. Most checks go through the UI, and each journey also checks state through the APIs
(`/api/accounts/{a}/deliveries`, `/api/demo-merchant/...`).

**J1. Register an endpoint, safely.**
1. On Endpoints (`acct_demo`), click "Connect demo merchant" with types `order.created`, `order.paid`,
   `order.shipped`.
   - The endpoint shows `Active`.
   - A `whsec_` secret is shown once. After a reload, it is not shown again.
   - The demo merchant's `shop` hook lists one request with verdict `challenge echoed`.
2. Add an endpoint with URL `http://169.254.169.254/latest/meta-data`.
   - A 422 message is shown inline and mentions "internal address".
   - The list has no new endpoint, and `GET …/endpoints` returns 1 endpoint.
3. Set hook `other` to refuse the challenge. Register `…/hooks/other` for `order.created`.
   - The endpoint shows `Pending verification`.
4. Create an order.
   - Hook `other` gets no `order.created` request within 5 s, and no delivery to it exists.
5. Clear "refuse the challenge" on `other` and click Verify.
   - The endpoint shows `Active`.
   - Its health shows the replica version equal to the source's within 2 s.

**J2. Happy path, and tenants stay apart.**
1. Set up `acct_demo` → `shop` (J1 step 1). Set up `acct_other` with its own endpoint to hook `other` for all
   three types.
2. On Store (`acct_demo`), create an order of 4200, then pay it, then ship it.
   - Within 5 s, Deliveries shows 3 rows (`order.created`, `order.paid`, `order.shipped`), each `Delivered` after
     1 attempt with HTTP 200.
   - Hook `shop` lists 3 requests, all `applied`, each with a `webhook-id` equal to its event id.
   - The mirror shows the order `SHIPPED`, version 3.
   - Revenue shows 1 entry of 4200.
3. Switch to `acct_other`.
   - Its delivery log is empty.
   - Hook `other` has received no `order.*` request.
4. Open a delivery's trace link from the panel.
   - Jaeger shows one trace that spans gateway → orders-service (outbox relay) → delivery-service (webhook
     attempt).

**J3. The merchant's server goes down: retries, then the circuit, then recovery.**
1. Set hook `shop` to "fail with 503, always".
2. Create 10 orders, one per second.
   - Deliveries show `Pending` with attempts > 1 and a "next attempt" time.
   - Within 30 s, the endpoint's health shows `Circuit open` after 5 consecutive failures.
3. Keep the outage up for 60 s.
   - From the first failure to the moment the rule is cleared, hook `shop` received at most 12 requests:
     threshold 5, plus 4 in flight when the circuit opened, plus one probe per 30 s cooldown (at most 3 in this
     window).
   - No delivery is `Dead`.
4. Clear the failure rule.
   - Within 40 s (the cooldown plus 10 s), all 10 `order.created` deliveries are `Delivered`.
   - The health shows `Healthy`.
   - Revenue is unchanged: these orders aren't paid.

**J4. A dead letter, replayed.**
1. Create an order. Wait until its `order.created` delivery shows `Delivered`. Then set hook `shop` to "fail with
   500, always" and pay the order. Only one delivery fails, so the circuit's probes all go to it.
2. Wait.
   - Within 4 min, the `order.paid` delivery is `Dead` after exactly 8 attempts (the local schedule's maximum).
     The first 5 attempts come within seconds; once the circuit opens, each probe spends one attempt, every 30 s.
   - It appears on Dead letters with the reason "HTTP 500".
   - Hook `shop` has 8 `order.paid` requests, all `failed on purpose`.
3. Clear the rule and click Replay.
   - The response is 202.
   - Within 35 s, the delivery is `Delivered`.
   - Its timeline keeps the 8 old attempts and adds a new attempt 1 with HTTP 200.
   - Revenue shows the order exactly once.
4. Set hook `shop` to "fail with 410 once" and create an order.
   - The delivery is `Dead` and the endpoint shows `Gone`.
   - Replay is disabled, and the API answers 409.
   - The next order creates no delivery to this endpoint.

**J5. delivery-service dies mid-delivery: delivered twice, booked once.** The failure is triggered from outside.
1. Set hook `shop` to "hold requests" for `order.paid`. Create an order (2500) and pay it.
   - Within 5 s, the demo merchant shows 1 held request.
2. `docker kill showcase-webhooks-delivery-service-1`, then release the held request.
3. Start delivery-service again (`docker start …`).
   - Within 45 s (the 30 s lease plus margin), hook `shop` lists a second `order.paid` request with the **same
     `webhook-id`** and verdict `duplicate`.
   - Revenue shows 1 entry of 2500.
   - The delivery shows `Delivered`, attempts `2 of 8`. Its timeline shows attempt 1 as "no result recorded (the
     worker stopped; its lease expired)" and attempt 2 as HTTP 200. A worker records an attempt only after its
     outcome, so the killed worker left no row; the UI fills the gap from the attempt numbers.

**J6. Events arrive out of order: the merchant's copy stays right.**
1. Set hook `shop` to "fail `order.paid` with 503 once, Retry-After 5".
2. Create an order, pay it, and ship it within 3 s.
   - `order.shipped` arrives before the `order.paid` retry. The demo merchant's request list shows it earlier.
   - The `order.paid` retry's verdict is `applied: payment booked, status older than stored (kept v3)`. A payment
     is an event, booked whatever the order's version; only the mirrored status is newer-only.
   - The mirror shows `SHIPPED`, version 3. Revenue shows the order once (the 503 attempt booked nothing).
   - The `order.paid` delivery shows attempt 1 = 503 and attempt 2 = 200, about 5 s or more apart.

**J7. Rotating a secret without breaking the merchant.**
1. On the endpoint, click Rotate secret.
   - The new secret is shown once.
   - The details say "previous secret signs until <now + 24 h>".
2. Without changing the demo merchant's secrets, create an order.
   - It is delivered with verdict `applied`.
   - Its `webhook-signature` header contains two `v1,` signatures.
3. In the demo merchant, replace the old secret with the new one only. Create an order.
   - It is delivered with verdict `applied`.

**J8. The control plane is down: deliveries continue.** The failure is triggered from outside.
1. `docker stop showcase-webhooks-subscription-service-1`.
2. Open Endpoints.
   - An error banner shows a 502 ProblemDetail ("subscription-service unavailable"). The page does not crash, and
     the request log shows the call with its trace id.
3. Create 5 orders on Store.
   - Within 10 s, all 5 `order.created` deliveries are `Delivered` (from delivery-service's replica).
4. `docker start` it again.
   - Within 60 s, Endpoints loads with the same endpoints and statuses as before.
