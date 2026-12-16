# Payment system: a Stripe-like processor, service by service

A payment processor lets businesses (merchants) take card payments without building the plumbing themselves. The
merchant says how much it wants to collect (a **PaymentIntent**); the customer's card is charged against it; the
merchant learns the outcome by asking, or by a webhook. Behind it sits a partner nobody controls: the card network,
which answers late, loses answers, and settles the day in a file of its own. This design builds the processor as
four Spring Boot services and a gateway, then breaks it on purpose, one deep dive at a time.

**Requirements** (from the source, checked against primary sources below):

- Merchants create payment requests, customers pay them with credit or debit cards, merchants see each payment's
  status (and are told of changes).
- Secure: merchants prove who they are, and card numbers reach as few systems as possible.
- Durable and auditable: no payment record is ever lost, and every change can be accounted for.
- Financially correct despite an asynchronous network: never charge twice, never tell a merchant "failed" for money
  that moved.
- Source's scale target (not reproduced on a laptop): 10,000 transactions per second at peak.

Out of scope, as in the source: saved cards, refunds, reports, other payment methods, subscriptions, payouts.

## The services

```mermaid
flowchart LR
  B((customer's<br/>browser)) -- card iframe --> GW
  M[[merchant stand-in<br/>shop · server · webhooks]] -- signed API calls --> GW[gateway :8600]
  B -- checkout page --> M
  GW -- /v1/payment-intents --> P[payment-service]
  GW -- /v1/tokens, /v1/elements --> V[card-vault<br/>PCI zone]
  GW -- /v1/.../history, /v1/balance --> R[reconciliation-service]
  GW -- /v1/webhook-endpoints --> W[webhook-service]
  GW -. credentials, cached 30 s .-> P
  GW --- RD[(Redis: nonces)]
  P -- authorize, reverse --> V
  V -- authorize, reverse --> N[[network stand-in<br/>card network · issuers]]
  P --- PDB[(pg: payments)]
  V --- VDB[(pg: vault)]
  PDB -- WAL, slot payments --> C[Debezium on<br/>Kafka Connect]
  C --> K[(Kafka: payments.public.*<br/>key = PaymentIntent id)]
  K --> R
  K --> W
  R -- inquiry, settlement file --> N
  R -- resolve --> P
  R --- RDB[(pg: reconciliation)]
  W --- WDB[(pg: webhooks)]
  W -- signed POST --> M
```

| Service | Owns (data) | Exposes | Calls (sync) / consumes (async) | Why it's a separate service |
|---|---|---|---|---|
| **gateway** | nonces (Redis) | the public API, `/v1/**` | payment-service (credentials) | The edge: every request is authenticated (episode 2) before any service sees it, and only `/v1` is routed |
| **payment-service** | merchants and their keys, `payment_intents`, `transactions`, idempotency keys | intents, charges, status; `/internal` credentials and resolve | card-vault | **The source's PaymentIntent and Transaction services, merged:** an intent's status and its transactions change together in one database transaction; split, each would have to write the other's data |
| **card-vault** | tokens, card numbers (AES-GCM), the key pair browsers encrypt with | card fields (an iframe), tokens; `/internal` authorize, reverse | the network | The PCI zone: the only service that holds a card number, and the only one connected to the network. Stripe runs its card vault the same way, on separate infrastructure ([security](https://docs.stripe.com/security)) |
| **reconciliation-service** | the audit history, a copy of the transactions, inquiries, settlement lines, discrepancies, the ledger | history, balance; `/internal` settlement runs, clearing | the change stream; the network (inquiries, files); payment-service (resolve) | Batch and after-the-fact work, kept off the operational database. **The source's Audit and Reconciliation consumers, merged:** both read the same stream and scale the same way |
| **webhook-service** | webhook endpoints and their secrets, deliveries | endpoints | the change stream; merchants' URLs | It calls URLs merchants control: a slow or down merchant holds up its own deliveries, nobody's payments. It owns the endpoints, as Stripe does |
| network *(stand-in)* | in memory: authorizations, faults | authorize, inquire, reverse, settlement files; admin | none | The outside world: the card network and its issuers |
| merchant *(stand-in)* | in memory: what it received | checkout page, `/pay`, `/webhooks`; admin | the gateway | The outside world: a shop, its server and its webhook endpoint |

### Data ownership and copies

One Postgres container with a database and a user per service (`postgres/init.sql`); each user may connect to its own
database only. Debezium connects as `payments_cdc`: `REPLICATION`, `SELECT` on the two captured tables, nothing else.

| Copy | Of | Kept by | How | Stale by |
|---|---|---|---|---|
| History, transactions copy | `payment_intents`, `transactions` | reconciliation-service | Debezium reads the WAL through slot `payments` → Kafka → consumer | the stream's lag (sub-second; while Connect is down, until it is back: nothing is lost, see episode 6) |
| Events to deliver | `payment_intents` status changes | webhook-service | the same stream | the same |
| Merchant credentials | `merchants` | the gateway | `GET /internal/signing-keys/{pk}`, cached | up to 30 s (a revoked key works for 30 s more) |

The topics carry the tables' rows as they are: their schema is the migration's, so renaming a column is a breaking
change for both consumers. An outbox would let payment-service shape its events instead; capturing the tables keeps
every change, including ones made outside the application (episode 6), which is the point here.

### Calls

| From → to | Kind | Timeout | Retries |
|---|---|---|---|
| merchant / browser → gateway → service | sync HTTP | gateway 15 s read | none (a POST isn't blindly safe to retry: idempotency keys, episode 4) |
| gateway → payment-service credentials | sync | 500 ms | 1 |
| payment-service → card-vault authorize | sync | 5 s | **none**: a lost answer goes to the timeout policy (episode 7) |
| card-vault → network | sync | 3 s (shorter, so the vault reports "no answer" first) | none |
| payment DB → Connect → Kafka | async (WAL) | n/a | Connect restarts the task; the slot keeps the WAL |
| reconciliation → network inquiry, settlement file | sync | 2 s | inquiries back off from 5 s, doubling, 5 tries, then flagged |
| reconciliation → payment-service resolve | sync | 2 s | next inquiry or next run; idempotent (`WHERE status IN ('pending', 'unknown')`) |
| webhook-service → merchant | sync | 5 s | backoff from 5 s, doubling to 1 h, jittered, 12 tries |
| Kafka consumers | async | n/a | a change that can't be stored is retried every second, never skipped |

## Episodes

| # | Episode | Services | Options (❌ = broken on purpose) | Status |
|---|---|---|---|---|
| 1 | Baseline: pay, decline, pay again | all | none | ✅ |
| 2 | Merchant authentication | gateway | `gateway.auth`: `api-key` ❌ \| `signed` | ✅ |
| 3 | Who sees the card number | merchant, gateway, card-vault | `merchant.checkout`: `merchant-server` ❌ \| `hosted-fields` ❌ \| `encrypted-fields` | ✅ |
| 4 | Retries and double submits | payment-service | `payments.idempotency`: `check-then-act` ❌ \| `key` | ✅ |
| 5 | A slow network holds the database | payment-service | `payments.network-call`: `in-transaction` ❌ \| `record-then-call` | ✅ |
| 6 | The audit trail | payment-service, Connect, reconciliation | `payments.audit`: `audit-table` ❌ \| `cdc` (+ Connect killed and replaced) | ✅ |
| 7 | Network timeouts | payment-service, card-vault, reconciliation | `payments.on-timeout`: `fail` ❌ \| `inquire` \| `reverse` | ✅ |
| 8 | A crash mid-charge, and the settlement file | payment-service, reconciliation | `reconciliation.sources`: `inquiry-only` ❌ \| `settlement-file` | ✅ |
| 9 | Webhooks | payment-service, webhook-service | `payments.notifications` + `webhooks.source`: `in-request` ❌ \| `stream` | ✅ |
| 10 | The ledger | reconciliation-service, gateway | `reconciliation.ledger`: `balance-table` ❌ \| `double-entry` | ✅ |

### What each episode shows

**1. Baseline.** A merchant creates an intent; its server sends the card with the charge (the source's API); the
vault tokenizes it and asks the network; the transaction is `succeeded` and so is the intent. A declined card sends
the intent back to `requires_payment_method`, and the next card pays it. A paid intent can't be charged again (409);
another merchant's intent is a 404. The network knows the authorization by our transaction id: that reference is
what makes everything after episode 6 possible.

**2. Merchant authentication.** The source's "good" option is Stripe's: the secret key as a bearer token on every
request. Anyone who sees one request (a proxy log, a debugging dump, a leaked trace) holds the key, and can replay that
request, change its body, or send it next week. The source's "great" option signs each request (HMAC-SHA256 over a
timestamp, a nonce, the method, the path and the body's hash; `contracts/request-signing.md`): the key never travels,
a changed body breaks the signature, a stale timestamp is refused, and a nonce is good once (Redis `SET NX PX`, so
every gateway instance sees it). This is AWS Signature Version 4's model plus a nonce, **not what Stripe does**:
Stripe relies on TLS and signs only its webhooks. The contract plays the attacker with one captured request.

**3. Who sees the card number.** The customer pays through the shop's real checkout page (`http://localhost:8606`).
The contract searches every place the number could reach: what the shop's server received, every body that passed
through the gateway (where TLS ends, so where a load balancer's log would be), each service's database, the change
stream.
- `merchant-server` ❌: the page posts the card to the shop, which forwards it (the source's API, PCI SAQ D for the
  merchant).
- `hosted-fields` ❌ (for the second check): the card fields are an iframe from the payment system's origin; the
  browser's same-origin policy keeps the shop's scripts out, and the shop gets a token (Stripe Elements; SAQ A). The
  number still crosses the gateway in plain text.
- `encrypted-fields`: the iframe encrypts the fields with card-vault's public key (WebCrypto RSA-OAEP, SHA-256)
  before sending, so every hop before the vault carries ciphertext (Adyen's client-side encryption).
  Java needs `OAEPParameterSpec` spelled out: `OAEPWithSHA-256AndMGF1Padding` alone uses SHA-1 for MGF1 and can't
  decrypt what WebCrypto encrypted.

**4. Retries and double submits.** The merchant's server retries a charge whose response it lost, or the customer
clicks Pay twice. A gate in payment-service holds each request after it read the intent until both have: the race a
double click can hit, built every time. `check-then-act` ❌ reads `requires_payment_method`, then writes: both
requests pass and the network approves two authorizations. `key`: one conditional `UPDATE ... WHERE status =
'requires_payment_method'` claims the intent (the second request waits on the row lock, then finds it taken), and an
`Idempotency-Key`, claimed in the same database transaction as the attempt it creates, answers a retry with that
attempt as it is now (409 while still running, 422 for a different request), as Stripe's API does. Unlike
[Brandur Leach's design](https://brandur.org/idempotency-keys), nothing stores the response: the attempt's row is the
answer, so a crash can't leave a key without one.

**5. A slow network holds the database** (a cross-service failure the design implies). payment-service has 5
connections; the network holds 5 charges. `in-transaction` ❌ wraps the whole charge in one transaction (the natural
`@Transactional`): each waiting charge holds a connection, and every status read times out waiting for one (10 of 10
answered 503 in the contract). `record-then-call` is the source's "record the attempt before calling": commit the
`pending` attempt, call with no connection held, record the outcome in a second transaction. Reads are unaffected.

**6. The audit trail.** A card is declined, then an operator cancels the intent with an `UPDATE` in psql. The history
must list all six changes in order. `audit-table` ❌ (the source's "good"): payment-service inserts an audit row next
to each change it makes; the operator's change isn't its code, so it's missing. `cdc` (the source's "great"): Debezium
reads every committed change from the WAL, whoever made it, and reconciliation-service keeps them (append-only, a
trigger refuses UPDATE and DELETE), ordered by WAL position. `ConnectorOutageTest` answers the source's "isn't CDC a
single point of failure?": Kafka Connect is killed, ten payments go through (the API never depended on it), their
changes wait in the WAL that slot `payments` keeps, and a *new* Connect resumes from the position the old one saved.
Delayed, not lost; the cost is WAL on disk (bound it with `max_slot_wal_keep_size`, at the price of a slot that can
be invalidated). Building it found a real gap: a connector killed before its first change had saved no position (a
snapshot of empty tables makes no records, and Connect saves positions with records), so its replacement
snapshotted again and the history kept only final states. Debezium heartbeats fix it (`heartbeat.interval.ms`), and
payment-service now waits for a saved position before it reports ready. The measurements found a second one (Results):
a quiet payments database on a server whose other databases keep writing never lets its slot confirm, so the slot
holds their WAL; a heartbeat query writing one row in the payments database fixes it (`QuietDatabaseTest`).

**7. Network timeouts.** The network approves, and the answer is lost (or the request never arrives). The customer
pays again whenever the shop says it failed.
- `fail` ❌ (the source's "bad"): a timeout is a decline; the customer pays again; charged twice.
- `inquire` (the source's "great"): the attempt becomes `unknown` and the intent stays `processing` (no new attempt
  until it's settled); the change stream carries it to reconciliation-service, which asks the network by reference
  and has payment-service record the answer (approved → succeeded; never received → reversed first, so an
  authorization still on its way is refused when it lands, then failed: pay again). If payment-service had settled
  it differently meanwhile, the disagreement is recorded as a discrepancy.
- `reverse` (not in the source; what acquirers do over ISO 8583, Worldpay's spec requires it): void the
  authorization at once with a timeout reversal, then treat the attempt as declined. The customer pays again, once.

**8. A crash mid-charge, and the settlement file.** payment-service dies after the network approved and before it
recorded the answer (or before it called). The transaction stays `pending`: no timeout, so no `unknown`, so no
inquiry. `inquiry-only` ❌ never settles it: the customer was charged and the order says "processing" forever.
`settlement-file`: after the network's day closes, reconciliation-service matches the network's settlement file
against every transaction of that day: listed → succeeded; not listed, and older than the cutoff minus a margin →
failed; anything that disagrees otherwise (a charge we called failed, an approval we don't know, a success the network
doesn't list, a different amount) is a discrepancy for a person.

**9. Webhooks** (the source's bonus deep dive; the full treatment is [system-designs/webhooks](../webhooks/README.md)).
The shop's endpoint is down while five customers pay. `in-request` ❌: payment-service asks webhook-service to post at
once, inside the charge; the 503 is logged and the notification is gone. `stream`: webhook-service turns the change
stream into stored deliveries and retries each, backing off, until the shop answers; each is signed like Stripe's
(`Payments-Signature: t=...,v1=HMAC-SHA256(t.body)`) and verified by the shop.

**10. The ledger** (not in the source; Stripe's [Ledger](https://stripe.dev/blog/ledger-stripe-system-for-tracking-and-validating-money-movement)
post shows why). Statuses say what happened to each payment; a ledger accounts for the money. `balance-table` ❌ keeps
one running balance per merchant, `available = available + amount` when a charge succeeds. The change stream delivers
at least once: rewinding reconciliation-service's consumer group (a replay after a bug fix, or what a crash before an
offset commit does to the uncommitted part) counted the contract's 1,500 of charges a second time. And nothing records
the network's side, so a charge it never paid for is invisible. `double-entry` posts each event as a journal, unique
by (kind, transaction), whose entries sum to zero (deferred constraint triggers check at commit that every journal
balances and has entries; journals and entries are append-only):

| Event | Debit | Credit |
|---|---|---|
| a charge succeeds (from the change stream) | `network_receivable` | `merchant_payable` |
| its settlement-file line | `settlement_cash` | `network_receivable` |

`network_receivable` is a clearing account: each settled charge brings it back to zero, so `SUM(amount) ... HAVING
sum <> 0` lists every stuck charge at any time. The contract plants two: an approval the network leaves out of its
settlement file (+1,200: we booked it, it never paid) and a lost answer recorded as a failure (−1,300: it paid, we
never booked it). The merchant's balance (`GET /v1/balance`, as Stripe's) is minus the sum of its `merchant_payable`
entries. Building it, the balance check caught a bug of its own: the settlement run posted outside a database
transaction, so each journal's first entry committed alone and was refused; a journal now always posts in one.

## Contracts

All in `system-tests` (`ewsb.java-library`), one system per test class: seven Spring contexts in one JVM
(`SystemUnderTest`), each on its own port and with its own databases, slot, connector, topics and Redis prefix, on
shared Testcontainers (Postgres with `wal_level=logical`, Kafka, Debezium Connect, Redis). Seams are beans handed to
one service: `Gate` and `Crash` (payment-service's `ChargeHooks`), `WireTap` (the gateway's `ExchangeObserver`),
`TestClock` (the gateway's clock). The network stand-in's admin API switches faults on.

| Episode | Contract | ❌ class (`known-broken`) |
|---|---|---|
| 1 | `BaselineTest` | none |
| 2 | `AuthContract` | `ApiKeyTest` |
| 3 | `CardDataContract` | `MerchantServerTest`, `HostedFieldsTest` |
| 4 | `RetryContract` | `CheckThenActTest` |
| 5 | `SlowNetworkContract` | `InTransactionCallTest` |
| 6 | `AuditContract`, `ConnectorOutageTest`, `QuietDatabaseTest` | `AuditTableTest` |
| 7 | `TimeoutContract` | `TimeoutFailsTest` |
| 8 | `SettlementContract` | `InquiryOnlyTest` |
| 9 | `NotificationContract` | `InRequestNotifyTest` |
| 10 | `LedgerContract`, `LedgerConstraintTest` | `BalanceTableTest` |

Unit tests: the request signature against a vector computed in Python (`SignaturesTest`), the Luhn check
(`LuhnTest`), and a vault error that isn't the vault's JSON still giving the charge an outcome (`VaultClientTest`).

## Claims checked against primary sources

| Source's claim | What the primary sources say |
|---|---|
| Request signing is the "great" merchant authentication | Stripe authenticates API calls with the secret key over TLS ([docs](https://docs.stripe.com/api/authentication)) and signs only webhooks (`Stripe-Signature`, 5-minute tolerance, [docs](https://docs.stripe.com/webhooks)). Signed requests are AWS's model: a request must arrive within 5 minutes of its timestamp, no nonce ([SigV4](https://docs.aws.amazon.com/IAM/latest/UserGuide/reference_sigv.html)). Built as the source describes, labelled as such. |
| An iframe keeps card data off the merchant's servers; encrypting in the browser adds a layer | Confirmed: Elements/Checkout → SAQ A, card form on the merchant's site → SAQ A-EP, direct API → SAQ D ([Stripe](https://stripe.com/guides/pci-compliance), [PCI SSC](https://www.pcisecuritystandards.org/faqs/1292/)). Browser-side encryption with the processor's key: Adyen ([JWE](https://docs.adyen.com/online-payments/card-encryption-with-jwe)); Braintree retired its version. |
| Stripe streams its database into Kafka with CDC as the audit trail, with several CDC instances | No Stripe source found. The closest: DocDB's oplog to Kafka and S3, for migrations ([Stripe](https://stripe.dev/blog/how-stripes-document-databases-supported-99.999-uptime-with-zero-downtime-data-migrations)). Presented here as the source's proposal. |
| CDC down means missed events needing replay | A slot keeps all WAL the consumer hasn't confirmed ([Debezium](https://debezium.io/documentation/reference/stable/connectors/postgresql.html), [Postgres](https://www.postgresql.org/docs/current/warm-standby.html)): delayed, not lost, unless `max_slot_wal_keep_size` invalidates the slot. Shown by `ConnectorOutageTest`. |
| A timeout must not be treated as a failure; reconcile instead | Confirmed, and acquirers also require a timeout reversal ([Worldpay ISO 8583 spec](https://docs.worldpay.com/assets/pdf/Lync_ISO8583_Msg_Spec_V1.3.pdf) §2.12.3); Cybersource: look the status up, then reverse ([docs](https://developer.cybersource.com/docs/cybs/en-us/payments/developer/ctv/rest/payments/payments-intro/timeouts-intro.html)). Episode 7 builds both. |
| PaymentIntent statuses created → processing → succeeded/failed | Stripe's are `requires_payment_method`, `requires_confirmation`, `requires_action`, `processing`, `requires_capture`, `succeeded`, `canceled`; a failed attempt goes back to `requires_payment_method` ([lifecycle](https://docs.stripe.com/payments/paymentintents/lifecycle)). Used here; `processing` also covers a card charge in flight or unknown, which Stripe reserves for asynchronous methods. |
| Idempotency keys on merchant + key | Stripe keeps keys at least 24 h, replays the result, refuses a key reused with other parameters ([docs](https://docs.stripe.com/api/idempotent_requests)). |
| Settlement files are the authoritative record | Visa sends acquirers daily settlement reports ([Visa](https://developer.visa.com/docs/visanet-connect-acceptance)); Stripe reconciles internal records against bank and network reports in its Ledger ([Stripe](https://stripe.dev/blog/ledger-stripe-system-for-tracking-and-validating-money-movement)), an immutable double-entry log in which discrepancies show as clearing accounts that don't return to zero (episode 10). |
| Webhooks are retried with backoff | Stripe retries for up to three days in live mode, and doesn't guarantee order ([docs](https://docs.stripe.com/webhooks)). |
| Key Kafka by PaymentIntent id for per-payment order | Kafka orders records within a partition, and same key → same partition ([docs](https://kafka.apache.org/42/getting-started/introduction/)). Done with Debezium's `message.key.columns`; no episode (no consumer here depends on order across tables, and Stripe doesn't promise webhook order). |

## Running it

```bash
# Infra only (Postgres 5457, Kafka 9099, Kafka Connect 8084, Redis 6389, Jaeger UI 16688 / OTLP 4320), then any
# service from the IDE or bootRun (each one's docker-compose support starts this project if needed):
docker compose -f system-designs/payment-system/compose.yaml up -d
./gradlew :system-designs:payment-system:payment-service:bootRun

# The whole system: images first, then the app profile. Open http://localhost:8606 and pay
# (4242 4242 4242 4242 approves, 4000 0000 0000 0002 is declined).
./gradlew -p system-designs/payment-system bootBuildImage
docker compose -f system-designs/payment-system/compose.yaml --profile app up -d

# An episode's options, per run (compose.yaml): GATEWAY_AUTH, MERCHANT_CHECKOUT, PAYMENTS_IDEMPOTENCY,
# PAYMENTS_NETWORK_CALL, PAYMENTS_AUDIT, PAYMENTS_ON_TIMEOUT, RECONCILIATION_SOURCES, NOTIFICATIONS,
# RECONCILIATION_LEDGER, e.g.
MERCHANT_CHECKOUT=hosted-fields docker compose -f system-designs/payment-system/compose.yaml --profile app up -d merchant

# The network's faults: lose the next answer, then pay in the shop and watch the order settle by inquiry
curl -s -XPOST localhost:8605/admin/faults -H 'Content-Type: application/json' -d '{"mode":"LOST_RESPONSE","count":1}'

# Contracts:
./gradlew -p system-designs/payment-system build                 # passing options
./gradlew -p system-designs/payment-system knownBroken           # watch the ❌ options fail
```

## Memory budget

`docker stats` with the whole system up (`--profile app`), a few minutes after start and a handful of payments, on an
Apple M1 Pro (10 cores, 32 GB; Docker Desktop with 10 CPUs and 12.7 GB):

| Container | `mem_limit` | JVM | Used |
|---|---|---|---:|
| gateway | 384m | `-Xmx160m` | 215 MiB |
| payment-service | 448m | `-Xmx224m` | 203 MiB |
| card-vault | 384m | `-Xmx160m` | 192 MiB |
| reconciliation-service | 384m | `-Xmx160m` | 223 MiB |
| webhook-service | 384m | `-Xmx160m` | 212 MiB |
| network (stand-in) | 320m | `-Xmx128m` | 155 MiB |
| merchant (stand-in) | 320m | `-Xmx128m` | 165 MiB |
| postgres | 512m | n/a | 132 MiB |
| kafka | 768m | heap 384m | 408 MiB |
| connect (Debezium) | 1g | heap 384m | 758 MiB |
| redis | 64m | n/a | 13 MiB |
| jaeger | 512m | n/a | 23 MiB |
| **Total** | **5.3 GB** | | **2.6 GiB** |

Kafka Connect is the largest container, and the one change from the plan: it used 743 MiB of the planned 768 MiB
limit idle (metaspace and Debezium's loaded plugins, not its heap), so its limit is 1 GiB. Infra alone
(`docker compose up`) is about 1.3 GiB.

## A trace

Jaeger (<http://localhost:16688>; its API is `/api/v3`) shows one trace per charge. A charge whose network answer was
lost (`curl -XPOST localhost:8605/admin/faults -d '{"mode":"LOST_RESPONSE","count":1}'`, then pay in the shop) gives
19 spans across all seven processes, the change stream included:

```
merchant                 POST /pay                                          3119 ms
gateway                  POST /v1/payment-intents/**                        3081 ms
payment-service          POST /v1/payment-intents/{id}/transactions         3074 ms
card-vault               POST /internal/authorize                           3033 ms   (gives up on the network at 3 s)
webhook-service          deliver evt_ded2...  (payment_intent.processing)     28 ms
merchant                 POST /webhooks                                        3 ms
reconciliation-service   inquiry tx_QQd3...   (10 s later)                   116 ms
network                  GET /authorizations/{reference}                      13 ms
payment-service          POST /internal/transactions/{id}/resolve             25 ms
webhook-service          deliver evt_94a1...  (payment_intent.succeeded)      10 ms
merchant                 POST /webhooks                                        3 ms
```

The trace crosses the change stream because each row carries the request's `traceparent`
(`payment_intents.traceparent`, `transactions.traceparent`): reconciliation-service continues it for the inquiry and
webhook-service for each delivery. Debezium's records themselves carry no trace headers, so each Kafka consume is a
short trace of its own.

## Results

From `load-tests/payment-system/measure.sh` (2026-12-16), the whole system in compose on the laptop of "Memory
budget"; payment-service on 1 CPU with a pool of 10 connections. Laptop numbers: the ratios and counts are the story,
not the absolute rates (the source's 10,000 TPS is not reproduced here).

### A slow network (episode 5: k6, 30 charges/s offered plus 20 status reads/s, 20 s per row)

| Network call | Network latency | Charges done/s | Predicted ceiling (pool ÷ latency) | Status reads failed | Status read p99 |
|---|---:|---:|---:|---:|---:|
| in-transaction ❌ | 0 ms | 30.1 | n/a | 0 of 401 | 74 ms |
| in-transaction ❌ | 100 ms | 30.1 | 100/s | 0 of 401 | 15 ms |
| in-transaction ❌ | 250 ms | 30.1 | 40/s | 0 of 401 | 11 ms |
| in-transaction ❌ | 500 ms | 21.7 | 20/s | 21 of 394 | 2,016 ms |
| in-transaction ❌ | 1000 ms | 11.4 | 10/s | 61 of 381 | 2,458 ms |
| record-then-call | 0 to 1000 ms | 30.0 to 30.1 | none | 0 of 400 (every row) | 9 to 33 ms |

The prediction holds: holding a connection for the network's latency caps charges at pool size ÷ latency (the measured
rates sit slightly above it because k6 also counts charges that finished after the 20 s window). Past that point the
status reads, which need the network for nothing, wait their 2 s for a connection and fail. With the network call
outside any transaction, nothing changes from 0 to 1000 ms: a slow network costs threads (virtual), not connections.

### Lost network answers (episode 7: 300 purchases, customers pay again whenever the shop says it failed)

| On timeout | Answers lost | Double-charged orders | Orders paid | Extra attempts | p50 s to paid | max s to paid |
|---|---:|---:|---:|---:|---:|---:|
| fail ❌ | 1% | **5** | 300 of 300 | 5 | 0.4 | 4.1 |
| fail ❌ | 5% | **16** | 300 of 300 | 17 | 0.2 | 6.2 |
| inquire | 1% | 0 | 300 of 300 | 0 | 0.5 | 14.3 |
| inquire | 5% | 0 | 300 of 300 | 0 | 0.2 | 14.6 |
| reverse | 1% | 0 | 300 of 300 | 1 | 0.5 | 3.3 |
| reverse | 5% | 0 | 300 of 300 | 11 | 0.2 | 6.2 |

With `fail`, almost every lost answer is a double charge: the issuer approved, we said failed, the customer paid
again. `inquire` and `reverse` charge every customer once, and trade differently: `inquire` keeps the first approval
but the customer waits for the inquiry (here 10 s after the timeout, plus the vault's 3 s timeout: the 14 s maximum);
`reverse` answers within the timeout, at the price of voiding an approval that was fine and asking the customer to pay
again (11 extra attempts at 5%).

### The change stream (episode 6)

| Charges/s for 20 s | p50 slot lag | max slot lag | histories complete 30 s later |
|---:|---:|---:|---:|
| 25 | 732 KiB | 2,845 KiB | 50 of 50 sampled |
| 50 | 364 KiB | 4,314 KiB | 50 of 50 sampled |
| 100 | 953 KiB | 5,073 KiB | 50 of 50 sampled |

Slot lag is WAL written by the server (all four databases) that Debezium hasn't confirmed yet; it confirms after each
offset flush (every second), so up to a second of the server's WAL sits in it at any time.

| Kafka Connect stopped for 60 s, charging at 25/s | |
|---|---:|
| Payments made while it was down | 1,500 (all succeeded: the API never depended on it) |
| WAL the slot kept | 10.5 MiB |
| Seconds from restarting Connect until the lag was under 64 KiB | 67 (most of it Connect's own start) |
| Histories complete afterwards | 1,500 of 1,500 |

The first run of this sweep found a gap: after the outage the lag never dropped below 64 KiB. Debezium confirms a
position only on a change in the database it captures (or a heartbeat that comes with one), and WAL is shared by every
database on the server: while payments were quiet, the slot held the WAL that reconciliation-service and
webhook-service kept writing. `heartbeat.action.query` (an UPDATE of a one-row `cdc_heartbeat` table, in the
publication but in no topic) fixes it, as [Debezium documents](https://debezium.io/documentation/reference/stable/connectors/postgresql.html#postgresql-wal-disk-space);
`QuietDatabaseTest` now writes ~8 MB in another database and checks the slot lets it go (without the fix it held
9.35 MB).

## Known limits

- Authorization and capture in one step (a "sale"); no refunds, disputes, fees or payouts, so the ledger has three
  accounts and two-leg journals. A refund would be a journal back out of `merchant_payable`, a payout one out of
  `settlement_cash`.
- The network stand-in speaks JSON, not ISO 8583, and keeps its state in memory. Its settlement file covers a UTC day
  up to "now"; tests close the day by asking for today's file.
- The vault's data key and the merchants' secret keys sit in config and a table: in production both live in an HSM
  or KMS. The CVC is checked for shape and never stored (PCI DSS 3.3.1.2); the network stand-in doesn't check it.
- webhook-service checks an endpoint's address at registration and before each delivery, not at connect time
  (DNS rebinding): see [system-designs/webhooks](../webhooks/README.md) episode 10.
- A crash between claiming an idempotency key and finishing leaves the key answering 409 until the attempt is
  settled (by inquiry or the settlement file); then retries get the settled attempt.
- The signature covers the method, path, body, timestamp and nonce, not other headers: someone on the path could
  change a signed request's `Idempotency-Key` (TLS and the nonce limit it to the first copy). SigV4 lists the
  headers it signs; adding `Idempotency-Key` to the canonical request would close it.
- Reconciliation's discrepancies are recorded, not acted on: refunding a "charged but failed" customer is a person's
  decision here.

## Built in more depth in

| Idea | Module |
|---|---|
| Idempotency keys, conditional writes | [core-concepts/api-design](../../core-concepts/api-design/README.md) ep 6, [engineering-patterns/contention](../../engineering-patterns/contention/README.md) |
| Authentication at the edge | [core-concepts/api-design](../../core-concepts/api-design/README.md) ep 9, [key-technologies/api-gateway](../../key-technologies/api-gateway/README.md) |
| Connection pools under slow calls | [key-technologies/postgres](../../key-technologies/postgres/README.md) ep 7 |
| Change data capture, slots, snapshots | [key-technologies/change-data-capture](../../key-technologies/change-data-capture/README.md), [engineering-patterns/multi-step-processes](../../engineering-patterns/multi-step-processes/README.md) ep 11 |
| An unknown outcome settled by a read | [key-technologies/cassandra](../../key-technologies/cassandra/README.md) ep 6 (CAS timeout, SERIAL read) |
| Recovering work a crash left behind | [engineering-patterns/multi-step-processes](../../engineering-patterns/multi-step-processes/README.md) (checkpoints, recovery poller) |
| Sending a file around the server | [engineering-patterns/blob-storage](../../engineering-patterns/blob-storage/README.md) (direct uploads) |
| Webhooks | [system-designs/webhooks](../webhooks/README.md) |
| Kafka keys and ordering | [key-technologies/kafka](../../key-technologies/kafka/README.md) ep 1 |

## Further reading

- Hello Interview, [Design a Payment System like Stripe](https://www.hellointerview.com/learn/system-design/problem-breakdowns/payment-system)
  (Evan King): the breakdown this design follows. Study material: its text and diagrams are not reproduced here.
- Stripe: [Designing robust and predictable APIs with idempotency](https://stripe.com/blog/idempotency),
  [Ledger](https://stripe.dev/blog/ledger-stripe-system-for-tracking-and-validating-money-movement),
  [Security at Stripe](https://docs.stripe.com/security).
- Brandur Leach, [Implementing Stripe-like idempotency keys in Postgres](https://brandur.org/idempotency-keys).
