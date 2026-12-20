# Plan: payment-system

Source: `system-designs/payment-system` (episodes 1–10, all ✅), read at `e45821e`. Status: approved
2026-12-18 (see Decisions).

**Scope of this pass:** code, running on Docker Compose, and QA on Compose. Kubernetes, Helm, `DEPLOYMENT.md` and the
cost estimate come in a second pass ("Deferred to the second pass"); nothing about them weighed for or against a
choice below.

Claims about external software marked **[docs]** were checked against the official documentation on 2026-12-18; any
weaker source is named in the mark. Two things stay unchecked: whether Connect really shrinks with only one plugin
loaded, and whether a failed connector task recovers after Postgres restarts (risk 1).

## Product

**Copperbell**, a card processor for small online shops. A shop's server asks Copperbell to collect an amount (a
payment intent) and puts Copperbell's card fields in its checkout page. The customer types the card into those
fields, and the shop never sees the number. Copperbell charges the card through the card network, tells the shop the
outcome by signed webhook, and proves afterwards that every cent it booked was paid. Two kinds of people use the
dashboard: a **merchant's** staff (payments, webhook deliveries, balance) and Copperbell's own **finance operator**
(settlement files, discrepancies, the ledger).

Two stand-ins play the outside world and are labelled so everywhere: the **card network** and a **demo shop** (Demo
Mugs) with its checkout page. (A quick search found no payments company called Copperbell; it's a working name.)

## Choices

The scenario: many small merchants, card payments only, and a card network that is slow, sometimes loses answers, and
has the last word on what was charged. Never charging twice matters more than answering fast. A few dozen payments per
second on this setup (the lesson measured up to 100/s of charges through the change stream).

| Concern | Options in the lesson | Kept | Why (episode / contract / measurement) | Assumptions | Switch to … if |
|---|---|---|---|---|---|
| Merchant authentication (API) | `api-key` ❌ / `signed` | **signed requests**: HMAC over time, nonce, method, path and body hash; 5 min window; a nonce works once. **Change:** `Idempotency-Key` is signed too | ep 2 `SignedRequestsTest`: a captured request can't be replayed, altered or sent late. The unsigned key header is a known limit in the lesson README | merchants can run signing code (our client snippet) | merchants expect Stripe's style: a secret key as bearer token over TLS, hashed at rest, plus key rotation |
| Who sees the card number | `merchant-server` ❌ / `hosted-fields` ❌ / `encrypted-fields` | **encrypted fields**: our iframe encrypts with the vault's public key. **Change:** the plain `card` forms of `/v1/tokens` and of the charge call are removed, so nothing but the vault can receive a number | ep 3 `EncryptedFieldsTest`: not in the shop, the gateway, another database or the stream | browsers with WebCrypto, which needs a secure context; `localhost` and `*.localhost` count as one **[docs: MDN]** | – |
| How long the vault keeps a number | kept for good (the lesson doesn't discuss it) | **minutes**: a token works for one charge. The ciphertext is erased when the charge's network call ends, or after 15 min if never used | saved cards are out of scope, so nothing needs the number later. PCI DSS 3.2.1 asks for minimal storage **[read second-hand, not in the standard itself]**. Stripe's tokens are single-use too **[docs]** | no saved cards | saved cards: keep the ciphertext under a customer, with KMS keys and key rotation |
| Retries, double clicks | `check-then-act` ❌ / `key` | **conditional claim of the intent + idempotency key in the same transaction** | ep 4 `IdempotencyKeyTest`: one approval under a forced race; a retry gets the first result; another request with the key gets 422 | – | – |
| Where the network call sits | `in-transaction` ❌ / `record-then-call` | **record, commit, call with no connection held, record the outcome** | ep 5 `RecordThenCallTest`; measured: charges flat at 30/s from 0 to 1,000 ms latency; `in-transaction` falls to 11.4/s and fails 61 of 381 status reads | – | – |
| No answer from the network | `fail` ❌ / `inquire` / `reverse` | **inquire**: the payment stays `processing`, and the network is asked by our reference. Never received → reverse first, then fail | ep 7 `InquireTest`; measured at 5% lost answers: `fail` double-charged 16 of 300, `inquire` and `reverse` 0 | the customer can wait about 20 s for "processing" to settle | the checkout must answer at once: `reverse` (11 extra attempts per 300 at 5% lost) |
| We die mid-charge | `inquiry-only` ❌ / `settlement-file` | **both, joined up.** A sweeper turns a charge left `pending` for 60 s into `unknown`, so it is inquired about like a timeout (new). The settlement file stays the backstop | ep 8 `SettlementFileTest`. The lesson leaves the customer on "processing" until the next day's file; the sweep reuses ep 7's path. It's safe because a live charge ends within 11 s and outcomes are recorded only while the row is still open | the network answers inquiries | the network has no inquiry: settlement file only |
| History and audit | `audit-table` ❌ / `cdc` | **Debezium reads the write-ahead log** → Kafka → append-only history | ep 6 `ChangeDataCaptureTest` (an operator's `UPDATE` in psql is recorded), `ConnectorOutageTest`, `QuietDatabaseTest`; measured: Connect down 60 s at 25/s, 1,500 of 1,500 histories complete | auditors want every change, not only those our code made | changes only ever come from the app: an outbox (see "Do Debezium and Redis earn their place?") |
| Telling merchants | `in-request` ❌ / `stream` | **stored deliveries from the change stream**, signed, retried with backoff. **Change:** deliveries are claimed with a lease, so two instances don't both send; endpoint addresses are checked at connect time | ep 9 `StreamNotifyTest`. The lease and the connect-time check come from the webhooks showcase, which the lesson names as the deeper version | merchants drop repeats by event id | – |
| Accounting for the money | `balance-table` ❌ / `double-entry` | **double entry**, append-only, one journal per event, checked at commit by the database | ep 10 `DoubleEntryTest`, `LedgerConstraintTest`: replaying the stream changes nothing; stuck money shows in the clearing account | one step "sale"; no refunds or fees | refunds, fees or payouts: new journal kinds, same tables |

**Dropped:**
- every ❌ class: `CheckThenAct`, `InTransaction`, `TimeoutPolicy.Fail`, `AuditTable`, `InRequestNotifier`,
  `DeliverNow`, `BalanceTable`, the API-key login, and the shop's `merchant-server` and `hosted-fields` modes;
- `TimeoutPolicy.Reverse` as a policy (reversal itself stays: inquiry and settlement use it);
- the interfaces left with one implementation, the option properties, and the tables `audit_log` and
  `merchant_balances`;
- the seams: `ChargeHooks`, `ExchangeObserver`, and the test clocks' extra constructors;
- `requestHashKey`: a charge body holds only a token now, so a plain hash of it reveals nothing;
- load-test code, and `spring-boot-docker-compose`.

### Gaps in the lesson code the product must close

Found by reading the code, not by running it. Each gets a test that fails first.

1. **Settlement skips the last minutes of every day.** `Settlement.run(date)` looks at payments created from midnight
   to the cutoff minus the 10-minute margin. A charge left open at 23:55 is "left for the next file", but the next run
   starts at its own midnight, so no run ever looks at it. Fix: start the window one margin earlier, and compare
   with every stored settlement line, not only the current file's.
2. **Running a settlement date twice records every discrepancy twice.** Fix: one row per (reference, kind), with
   first and last seen; it closes itself when a later run finds the line.
3. **payment-service can't start while Kafka Connect is down.** It registers the connector before it is ready and
   exits if that fails. Payments don't need Connect, so a crash during a Connect outage would become a payments
   outage. Fix: register in the background. Only the very first start waits for a saved position, because a connector
   that dies before that snapshots again and loses intermediate changes.
4. **The change-stream password is stored in plain text** in Connect's config topic and returned by its REST API.
   Fix: a config provider placeholder.
5. **An unlisted open payment is failed without a reversal,** unlike in the inquiry path. Fix: reverse first.
6. **A failed connector task stays failed.** Fix: the same background loop restarts failed tasks.
7. **The stand-ins keep their state in memory.** After `run.sh down` and `up`, the network would have forgotten the
   day's approvals and the next settlement run would report all of them as missing. Fix: a small database for each.

## Services

| Service | From the lesson | Owns (database) | Verdict and reason |
|---|---|---|---|
| **gateway** | gateway | nonces, dashboard sessions (Redis) | **Keep.** The one entry point: UI from its jar, the signed merchant API (`/v1`), the dashboard API (`/api`), both authenticated here once for four services |
| **payment-service** | payment-service | `payments` | **Keep.** Intents and charges change together in one transaction. New: the abandoned-charge sweeper, a payments list (keyset pages), cancel, background connector registration |
| **card-vault** | card-vault | `vault` | **Keep, never merge.** The PCI boundary: the only process that holds a card number and the only one that sends one to the network. Merged with anything, that thing joins the audit scope. New: single-use tokens, erasure, key ids |
| **reconciliation-service** | reconciliation-service | `reconciliation` | **Keep.** Slow, after-the-fact work (history, inquiries, files, ledger) kept off the payments database. Already two of the source's services in one |
| **webhook-service** | webhook-service | `webhooks` | **Keep, with a smaller version offered** (Scope options). It calls addresses merchants choose, so it is the only service with internet egress; merged into reconciliation, that egress would sit next to the ledger |
| **card-network** *(stand-in)* | network | `cardnetwork` | **Outside the product.** Stores the last four digits only. Fault controls below |
| **demo-shop** *(stand-in)* | merchant | `shop` | **Outside the product.** A plain HTML checkout on its own origin, its server, its webhook receiver |

Merging the two stand-ins would save about 160 MiB, but the process that receives card numbers for the network would
then also be the shop, and journey J2 ("the shop never received the number") would prove nothing. They stay apart.

**Fault controls** (the stand-ins' own API, reached through the gateway's `/api/demo/**`, off in production):
- *card network:* lose the next answer (it approves, the answer is held 30 s), lose the next request (never arrives),
  answer slowly; per payment: leave it out of the settlement file or put it back, settle a different amount;
- *demo shop:* answer webhooks with 503, or normally.

**Data ownership:** one Postgres instance with a database and a user per service, and `CONNECT` revoked from everyone
else (`init.sh`, as in the pilot). The role `payments_cdc` has `REPLICATION`, `SELECT` on the two captured tables and
`UPDATE` on the heartbeat row. Each service takes its own database URL, so production can put `vault` on an
instance of its own.

### Do Debezium and Redis earn their place?

**Debezium on Kafka Connect: yes, and it is the most expensive part.** The lesson measured 758 MiB in use (limit 1 GiB),
more than three services together. What it buys is the audit trail: every committed change, whoever made it, with no
code to forget. The simpler choices:

| Instead | Saves (in use) | Costs |
|---|---|---|
| An outbox table written by payment-service, relayed to Kafka | about 760 MiB | a change made outside the code (a support fix in psql) is missing from the history and from webhooks: exactly what ep 6 marks ❌ for the audit trail |
| Debezium embedded in a JVM of ours (as `multi-step-processes` ep 11 does) | perhaps 500 MiB **[estimate]** | a slot has one reader, so that service can't simply scale; extra Kafka version pinning; never built for this design |

Keep Connect. One cheap thing to try first: load only the Postgres connector (the image's `CONNECT_PLUGIN_PATH`). The
lesson found that loaded plugins and metaspace, not heap, fill the container.

**Redis: yes, and it costs almost nothing** (13 MiB in use, 64 MB limit). A nonce must be seen by every gateway
instance. Without it the signature window alone allows replays for 5 minutes, as AWS's scheme does, and ep 2's contract
fails. Keeping nonces in Postgres would give the gateway a database. It also holds dashboard sessions, so those survive
a gateway restart. Keep the image the lesson proved (`redis:8.12.1-alpine`) and use only commands Valkey has too, so a
later switch is a change of image. Policy `noeviction`: when it is full or down, signed requests are refused (503),
never let through. It keeps nothing on disk: a restart signs people out and forgets nonces, so a captured request could
be replayed for up to 5 minutes; a charge still can't happen twice.

## Production defaults

Everything the pilot and Frontrow have: config from the environment, `ProblemDetail` errors with a `code` the UI can
act on, OpenAPI, JSON logs with the trace id, `X-Trace-Id`, liveness and readiness groups, Prometheus, graceful
shutdown, Flyway, and images from `bootBuildImage`. Copied from them: the **plain-path filter** (dot segments, `;`
parameters, encoded dots → 400), the **body limit** (64 KB → 413, also in each service), the Tomcat error valve, and
**actuator on its own port** in all seven services, never on a routed port, with the liveness and readiness groups
there. On `/v1`, signed paths stay stricter: any
`%`, `;`, `//` or dot segment is refused.

**Ready for more than one laptop** (cheap now, expensive to add later)
- Every address, credential, pool size and timing comes from the environment. Service code knows no `localhost`, no
  compose service name and no "demo" branch: the stand-ins are only URLs in the configuration.
- Images run as a non-root user (Paketo's default) and write only to `/tmp`.
- Nothing assumes a single instance: see "Jobs with more than one instance".
- Topic creation and connector registration can each be switched off by configuration.

**Secrets**
- `run.sh` generates them into `.env`; production uses an external secrets manager. Nothing secret has a default
  value.
- They are: eight database passwords (superuser, six services, the CDC role), `VAULT_DATA_KEY`,
  `PAYMENTS_SECRETS_KEY`, `WEBHOOKS_SECRETS_KEY`, the caller tokens, the demo shop's secret key, the Redis password,
  and the dashboard passwords.
- The template generates 16 random bytes as hex. The services accept a 16- or 32-byte AES key in hex, so the template
  stays as it is; production supplies 32 bytes from a KMS.
- Merchants' signing keys and webhook secrets are **encrypted in their tables** (AES-GCM). Both were plain columns in
  the lesson, and neither can be hashed, since both are needed to compute signatures.
- Connect reads its database password from its own environment (`EnvVarConfigProvider` **[docs]**); the connector
  config holds only the placeholder.

**Card data** may exist in three places: the iframe, the vault's memory, and the vault's table as ciphertext, for
minutes.
- payment-service no longer has a type that can hold a card number.
- The ciphertext carries a key id and the vault's own timestamp, and is refused after 15 minutes, so a captured one
  can't be turned into new tokens later.
- The vault never logs a request body, a parser message or a decryption error's text. Its log encoder also masks any
  13–19 digit number that passes the Luhn check, as a second wall.
- An integration test and J2 search logs, traces, topics and every database for a card number used only once. Each
  search must also find something it is known to contain, so an empty search can't pass by accident.

**Trust between services**
- Every service requires a caller token on everything but its management port, compared in constant time. The vault has
  two: the gateway's opens tokens and card fields only; payment-service's opens authorize and reverse only.
- `X-Merchant-Id` is believed only together with the gateway's token.
- Connect's REST API has no login, so it is never published and only payment-service can reach it.
- Under compose, separate networks keep the shop and Connect away from the vault.

**Browser side**
- The card page allows only the shop's configured origin as `frame-ancestors` (the lesson allows any page). The
  dashboard allows none.
- The shop runs on **`127.0.0.1:31140`**, not `localhost:31140`: cookies ignore ports, so on `localhost` the
  dashboard's session cookie would be sent to the shop's server.

**Validation:** amounts 1 to 99,999,999 minor units, taken as sent (no rounding, no strings); currencies from a list
(usd, eur, gbp); descriptions up to 200 characters without NUL; idempotency keys up to 255 printable characters;
webhook URLs http(s), up to 2,048 characters.

**Timeouts** (each layer longer than the one inside it; the whole call, not per read):

| Call | Connect | Deadline | Retries |
|---|---|---|---|
| card-vault → card network | 1 s | **8 s** (lesson: 3 s) | none |
| payment-service → card-vault | 1 s | 10 s | none |
| gateway → services | 1 s | 15 s | none; credentials lookup 500 ms, one retry |
| demo shop → gateway | 2 s | 20 s | the page resends with the same key |
| reconciliation → network, payment-service | 1 s | 2 s | inquiries: 8 tries, 5 s doubling (about 10 min) |
| webhook-service → merchant | 2 s | 5 s | see "Local-only timings" |

Why 8 s: giving up at 3 s turns a slow approval into an unknown one, and 8 s also leaves room to kill a service
mid-charge from outside (J5). The cost: after a lost answer the customer waits 8 s before seeing "processing".

**Jobs with more than one instance:** the sweeper is one conditional `UPDATE`. Inquiries and deliveries are claimed
with `FOR UPDATE SKIP LOCKED` and a lease. A settlement date is claimed by its run row. Unlisted or unknown items are
checked at payment-service before they're called discrepancies, so a lagging stream can't create false ones.

**Database connections:** pools of 10 (payment-service), 8 (reconciliation, webhooks), 5 (vault) and 3 (each
stand-in), plus 3 for Debezium: 40. Postgres gets `max_connections` 60. The replication connection itself doesn't count
since Postgres 12 **[docs]**.

**Retention:** idempotency keys 7 days, finished deliveries 30 days, used tokens (no number left) 90 days. History and
ledger are never deleted.

**Change stream limits:** `max_slot_wal_keep_size` is set, since the default keeps WAL without limit **[docs]**. From
the lesson's numbers (10.5 MiB for 1,500 payments), 512 MB is about 48 minutes of outage at 25 payments/s; past that the
slot is lost and the history has a gap. Production sets it from its own volume, with an alert well before.

**Known limits** (README): no refunds, disputes, fees, payouts or saved cards; plain HTTP between services locally;
keys in the environment rather than an HSM; dashboard users come from configuration; merchants are onboarded by an
operator API call without a screen; no key rotation for merchants; while the change stream is down, unknown payments
wait for it (or for the settlement file); erased ciphertext can linger in WAL and dead rows until Postgres recycles
them; the stand-in speaks JSON, not ISO 8583.

## Screens

The top bar has the environment badge, the theme toggle, the lesson link, who is signed in, and "Open the demo shop".

1. **Payments** (merchant). A list by status with amount, card brand and last four, and time; filters; refreshed while
   anything is processing. The detail shows:
   - the state machine as a strip (`awaiting card → processing → succeeded`, or back to `awaiting card`), with the
     current state marked by colour and word;
   - every attempt with its outcome and **who settled it** (network, inquiry, settlement file);
   - the history from the write-ahead log, in order, or "not arrived yet" when the stream is behind;
   - the webhooks sent about it; Cancel, while it awaits a card.
2. **Developers** (merchant). The publishable key, a signing example, webhook endpoints (the secret is shown once), and
   the delivery log with attempts and next retry.
3. **Reconciliation** (operator). Payments waiting for an answer (open inquiries); settlement runs with lines, matched
   and resolved counts; discrepancies with ours against theirs; "Run today's file"; "Mark reviewed" with a note.
4. **Ledger** (operator). Balance per account and currency with the total, which must be zero; open items in the clearing
   account, with the payment each belongs to; a journal's two legs. A merchant sees only their own balance, on Payments.
5. **Outside world** (operator, demo only). Banner: "This is not Copperbell." The fault controls above, what the
   network recorded per payment, and what the shop's server received.

The **demo shop** is a separate page on its own address: a mug, the card fields and Pay. Its messages are "Paid",
"Declined, try another card", and "We don't know yet; don't pay again, we'll update this page".

**Behind the scenes:** the last 20 calls with trace links, and facts the backend returns on purpose:
- "answered from idempotency key: first used 12 s ago";
- "attempt recorded before the network was asked; no database connection held for 1,240 ms";
- "no answer after 8 s: asking the network at 14:03:22 (try 1 of 8)";
- "found abandoned after 60 s: the process that started this charge stopped";
- "history arrived 180 ms after the commit" or "change stream behind: connector down, 1.2 MB waiting";
- "card number erased from the vault 40 ms after the answer";
- "journal 812: +24.99 network receivable, −24.99 merchant payable, sum 0".

Never a card number, a signature key, a token secret, or another merchant's data.

## ACCEPTANCE.md draft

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

### The journeys against the plan's own timings

| Journey | Adds up as | Allowed |
|---|---|---|
| J1.4 | retries after a failed delivery start at most 5, 10, 20, then 40 s apart; down for 20–30 s, the next try comes within 35 s of the start (within 75 s if the outage runs to 40 s) | 60 s after the repair |
| J4.1 | the vault gives up at 8 s, recording takes milliseconds | 12 s |
| J4.3 | 8 s + under 1 s of stream + 10 s inquiry delay + 1 s poll + up to 4 s of calls = 24 s | 40 s |
| J5.1 | the kill must land before 8 s, when the vault reports "no answer". The network approves in under 1 s, and the kill is one `docker kill` | 5 s |
| J5.1 | the attempt really is `pending`: the approval is recorded at the network, the answer is held 30 s, and its receiver is dead | – |
| J5.3 | 60 s abandoned + 5 s sweep + 1 s + 10 s + 1 s + 4 s = 81 s after Pay. A 60 s restart ends before the 60 s are up or just after, so it adds only seconds | 3 min |
| J6.2 | payments younger than 30 s at the cutoff are left for a later file; the journey waits 40 s | – |
| J7.3 | the lesson measured 67 s from starting Connect to caught up; allow double | 3 min |
| J7.2 | possible only because of gap 3's fix; with the lesson's code it fails | – |
| J8.2 | a clean stop leaves the group at once. After a kill it would stay "active" until its session times out, and the rewind would be refused: so stop, not kill | – |

Template notes: J5 and J7 need a longer test timeout than the default 5 minutes. J8 runs Kafka's tool **inside** the
Kafka container, which would inherit its 384 MB heap setting and could push it over its limit: pass a 128 MB heap.
Kafka down, Postgres down and Redis down are exploratory checks for QA.

### Local-only timings

| Setting | Local (Compose) | Production | Why |
|---|---|---|---|
| `SETTLEMENT_MARGIN` | 30 s | 10 min | J6 in one minute. 30 s is still well over the longest charge (11 s) |
| Settlement schedule | daily 00:15 UTC, plus "Run today's file" | daily 00:15 UTC; the button reruns a past day | – |
| Webhook retries | 12 tries from 5 s, cap 1 h | 15 tries from 30 s, cap 6 h (as Hookline) | J1.4 |
| `WEBHOOKS_ALLOWED_HOSTS` | the demo shop | empty | the shop has a private address |
| Session cookie `Secure` flag | off | on | plain HTTP locally |
| Trace sampling | 100% | 10% | – |
| Stand-ins and `/api/demo/**` | on | off | – |

The same everywhere: the 8/10/15 s timeouts, abandoned after 60 s, inquiry after 10 s with 8 tries, 15-minute tokens.

## Ports and memory

All ports are bound to `127.0.0.1`. Published: the entry point, the shop, and the infra ports.

| Slot | Port | Use |
|---|---|---|
| +00 | 31100 | gateway: UI, `/api`, `/v1` |
| +01 … +04 | 31101–31104 | payment-service, card-vault, reconciliation-service, webhook-service (`bootRun` only) |
| +20 | 31120 | Postgres |
| +21 | 31121 | Redis |
| +22 | 31122 | Kafka (host listener) |
| +30 / +31 | 31130 / 31131 | Jaeger UI / OTLP HTTP |
| +40 | 31140 | demo shop (stand-in): `http://127.0.0.1:31140` |
| +41 | 31141 | card network (stand-in; `bootRun` only) |
| +42 | 31142 | Kafka Connect REST (`run.sh infra` only, for `bootRun`) |
| +50 … +56 | 31150–31156 | management ports: gateway, payment, vault, reconciliation, webhook, network, shop |
| +90 | 31190 | Vite dev server |

| Container | `mem_limit` | JVM heap | Lesson measured (in use) |
|---|---|---|---|
| gateway (+ UI, sessions) | 448m | 192m | 215 MiB |
| payment-service | 448m | 224m | 203 MiB |
| card-vault | 384m | 160m | 192 MiB |
| reconciliation-service | 384m | 160m | 223 MiB |
| webhook-service | 384m | 160m | 212 MiB |
| card-network (stand-in) | 352m | 128m | 155 MiB (without a database) |
| demo-shop (stand-in) | 352m | 128m | 165 MiB (without a database) |
| postgres | 512m | – | 132 MiB |
| kafka | 768m | 384m | 408 MiB |
| connect (Debezium) | 1024m | 384m | 758 MiB |
| redis | 64m | – | 13 MiB |
| jaeger | 384m | – | 23 MiB |
| **Total** | **5.4 GB of limits** | | **2.6 GiB; expect about 2.9 GiB** |

Docker Desktop has 13.5 GB, so it fits next to an IDE and the showcase dashboard (a stopped k3d cluster uses none of
it). The in-use total is an estimate until measured.

## Deferred to the second pass

Nothing here was researched or decided; it is the list to start from.

- **Debezium on Kubernetes:** how Connect runs there, where its image comes from without a registry, and who registers
  the connector.
- **The replication slot under the Postgres operator:** the CDC role, its access rule, WAL limits against the volume
  size, and what happens to the slot after a failover.
- **Network policies:** the vault alone with its callers, its database and the card network; internet egress for
  webhook-service only; rendering must fail when a list of allowed peers is empty.
- **The vault's own Postgres instance,** and keys from a KMS instead of the environment.
- **Replica counts and autoscaling** per service, and connections × replicas against `max_connections`.
- **Two public addresses,** one for the app and one for the demo shop, both secure contexts for the browser.
- **Redis or Valkey,** Kafka topics as resources, and where the sign-in moves (an identity provider).
- **QA there:** kill and restart timings of J5 and J7 need measuring again before the journeys are reused.
- `DEPLOYMENT.md`, SLOs, the runbook and the cost estimate.

## Risks and build order

| # | Risk | Cheapest early check |
|---|---|---|
| 1 | **The change stream's new wiring.** The lesson proved these versions together (Debezium 3.7.1, Kafka 4.4.0, Postgres 18.7), but not a password from Connect's environment, registration in the background, or restarting a failed task | Infra only, a hand-made table and publication, the connector by `curl`: one `UPDATE` in psql reaches the topic, and the password appears nowhere in Connect's REST API or config topic. Then restart Postgres and see whether the task recovers |
| 2 | **Dashboard sign-in** next to signed requests: Spring Security, Spring Session on Redis and the gateway's filters have not been used together in this repo. The Boot 4.2 session starter exists **[checked on Maven Central]** | A gateway with one signed and one session route, and a test that neither login opens the other's paths |
| 3 | **The card iframe across two origins** (`localhost:31100` inside `127.0.0.1:31140`): secure context, `frame-ancestors`, messages between frames | One static page per origin and a Playwright test that gets a token, before the real UI |
| 4 | **The first start.** payment-service waits for Connect once, Connect waits for Kafka and Postgres, and `run.sh` gives up after 240 s | Measure it as soon as Compose runs; raise this app's `HEALTH_TIMEOUT` to 360 |

Also new here, lower risk: gaps 1–7 above (each is small and tested).

**Build order** (→ = waits for; ∥ = can run in parallel)
1. Skeleton, `.env.example`, compose infra, `init.sh`. ∥ Risk checks 1 and 3.
2. Contracts: the API (payments, dashboard, operator), the change event, the caller-token rule.
3. → ∥ payment-service; ∥ card-vault with the card fields; ∥ the two stand-ins; ∥ the gateway with both logins (risk 2).
4. → reconciliation-service (needs the change stream and the network stand-in) ∥ webhook-service.
5. ∥ from step 2 on, the UI against the contracts with canned answers; the QA specs written next to it.
6. → `run.sh up`, the end-to-end test, the J2 search, memory measured. Then QA on Compose.

Parallel steps write in separate folders, but Docker-heavy tests run one at a time.

## Scope options

Compared on this pass only: code, Compose and QA.

| | Leaves out | Saves | The product loses |
|---|---|---|---|
| **A. As planned** (recommended) | – | – | – |
| **B. No webhook-service** (the smaller version) | one service, its database, the delivery log, J1 step 4 | 384 MB of limits, about 210 MiB in use; one screen half the size | shops must ask for the outcome. After a lost answer that means polling, which is where a webhook matters most. Episode 9 isn't shown, but Hookline already shows it in more depth |
| **C. Outbox instead of Debezium** | Connect, the replication slot, the CDC role, J7 | 1 GB of limits, about 760 MiB in use; risk 1 disappears and the first start gets faster | changes made outside the code leave no trace: the audit trail is no longer complete, and the lesson's main argument for this design is gone |

If it must shrink, take **B**. Don't take C: it removes the part of this design no other showcase app has.

## Open questions (as asked)

1. **Should the dashboard have a sign-in?** The earlier apps have none, as a stated limit.
   - *Recommended:* yes, a small one: three seeded accounts (two merchants, one operator), sessions in Redis, passwords
     generated by `run.sh` and printed by `up`. The merchant API is strictly signed; an open dashboard beside it would
     let anyone read payments and close discrepancies. Production replaces it with the company's identity provider.
   - Alternative: an account switcher and a stated production blocker, as in Hookline. Saves risk 2.
2. **Full version, or B (without webhook-service)?**
   - *Recommended:* the full version. It fits in memory with room to spare, and J4 and J5 end better when the shop is
     told instead of asking.
3. **What may the operator do about a discrepancy?**
   - *Recommended:* review it with a note, nothing that moves money. The clearing account keeps showing the open amount
     until the network settles it. Refunds and correcting journals are outside the lesson and would need their own
     rules (who may, up to how much, a second approver).
   - Alternative: a "write off" journal with a reason, as a first money-moving action.

## Decisions (orchestrator, 2026-12-18, under the user's delegation)

Approved with the recommended answers: (1) a small dashboard sign-in with three seeded accounts; (2) the full version,
scope option A, with webhook-service and Debezium; (3) the operator reviews a discrepancy with a note, and nothing in
the dashboard moves money. First pass only: code, Compose and QA on Compose (the user's decision of the same day).

## Second pass: Kubernetes (approved by the user on 2026-12-20)

What "Deferred to the second pass" left open, and what was decided. Details and measurements: `deploy/DEPLOYMENT.md`.

| Question | Decision |
|---|---|
| Debezium on Kubernetes | A plain Deployment with the image compose runs, in the app chart. payment-service goes on registering the connector over Connect's REST API. Strimzi's `KafkaConnect` was considered: it needs the plugin as an image of its own and would be a second way to register |
| The vault's own Postgres | Yes, locally too: `vault-pg`, which only card-vault can reach |
| Redis or Valkey | Valkey, the official chart. The gateway uses nothing that only Redis has; the frozen-cache test was repeated |
| The slot under the operator | `payments_cdc` as a managed role with `REPLICATION`, `CONNECT` granted on `payments` alone, 512 MB of WAL kept on a 4 GiB volume. After a failover: open, a drill before production (runbook) |
| Network policies | Both ends of every call made from one list; an empty list of peers stops the rendering |
| Keys from a KMS, an identity provider | Not built; stated as production blockers |
| Replicas and autoscaling | 1 pod each locally; production 2-4 by CPU for four services, 2 for reconciliation, 1 for Connect. Checked once with two pods of everything |
| Two public addresses | `payment-system.localhost` and `demo-mugs.localhost` |
| Readiness | Without the database and the cache, as in contention, so that an outage is answered by the app |
