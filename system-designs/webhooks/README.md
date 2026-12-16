# Webhooks: a delivery system, service by service

A shop platform (think Shopify or Stripe) lets merchants register HTTPS endpoints for events such as
`order.paid`. When an order changes, the platform has to tell the merchant's server: once, signed, soon, and
without letting one slow or broken endpoint hurt anyone else. This design builds that system as five Spring Boot
services, and then breaks it on purpose, one deep dive at a time.

**Requirements** (from the source, checked against primary sources below):

- Merchants register, verify, disable endpoints and rotate their secrets; each endpoint subscribes to event types.
- Every event reaches every subscribed endpoint of **its own account**: at least once, signed, retried on failure,
  then dead-lettered and replayable. Merchants can read every attempt.
- No event is lost when a service crashes. One slow or failing endpoint doesn't delay the others.
- Source's scale targets (not reproduced on a laptop): 100k+ events/s, millions of endpoints, first attempt in
  under 1 s, 99.99 % delivered.

## The services

```mermaid
flowchart LR
  C[Merchant / curl] --> GW[gateway :8400]
  GW --> O[orders-service]
  GW --> S[subscription-service]
  GW --> D[delivery-service]
  O -- outbox relay --> K1[(Kafka: orders.events<br/>key = order id)]
  S -- outbox relay --> K2[(Kafka: webhook.subscriptions<br/>compacted, key = endpoint id)]
  S -. challenge handshake .-> R
  K1 --> D
  K2 --> D
  D -- signed POST --> R[receiver<br/>the customer's app]
  O --- PO[(pg: orders)]
  S --- PS[(pg: subscriptions)]
  D --- PD[(pg: delivery)]
  R --- PR[(pg: receiver)]
```

| Service | Owns | Exposes | Calls / consumes | Why it is its own service |
|---|---|---|---|---|
| **gateway** | nothing | `/accounts/{a}/orders/**`, `/endpoints/**`, `/deliveries/**` | the three below (connect 1 s, read 10 s) | the only published port; nothing `/internal` is routed |
| **orders-service** | orders, outbox | orders API; topic `orders.events` | – | the product domain: orders must work while webhooks don't, and another team owns it |
| **subscription-service** | endpoints, secrets, outbox | endpoints API; topic `webhook.subscriptions`; `/internal` lookups | challenge POST to the customer URL (5 s, no retry) | control plane: low-rate CRUD by merchants. Its outage must not stop deliveries |
| **delivery-service** | endpoint replica, events, deliveries, attempts, endpoint health | delivery log, replay | consumes both topics; POSTs to customer URLs (10 s) | data plane: scales with events × fan-out and with slow endpoints |
| **receiver** | its own order mirror, ledger, processed ids | `/hooks/{name}`, admin API | – | **not part of the system**: the customer's application, where two of the lessons live |

Merged: the source's *dispatcher* and *delivery workers* are one service. Both stages read the same data (the
replica, the deliveries); the two-stage queue stays, as a table between the Kafka consumer and the workers
(episode 4). No Redis: the source's subscription cache became delivery-service's own replica (episode 3).

**One database per service, enforced.** One Postgres container; `postgres/init.sql` creates a user and a database
per service and revokes `CONNECT` from everyone else. Copies:

| Copy | From → to | How | How stale |
|---|---|---|---|
| endpoint replica | subscription-service → delivery-service | outbox → compacted topic → upsert by version | the relay's poll (100 ms) plus the consumer; under a second here. An endpoint registered a moment before an event may miss it |
| events | orders-service → delivery-service | outbox → `orders.events` | the relay's poll; fan-out is idempotent (`UNIQUE (event_id, endpoint_id)`) |

## Episodes

| # | Episode | Service | Options (❌ = broken on purpose) | System contract | Status |
|---|---|---|---|---|---|
| 1 | Baseline | all | – | events reach the merchant's endpoint signed and in full; **another account's endpoint gets nothing**; an endpoint that doesn't echo the challenge stays pending and gets nothing | ✅ |
| 2 | Losing events at the source | orders | `orders.publish`: `dual-write` ❌ / `outbox` | three orders "crash" right after their commit; after a restart, every committed order's event is delivered | ✅ |
| 3 | Who subscribed? | delivery | `delivery.subscriptions`: `sync-lookup` ❌ / `replica` | subscription-service stopped: 20 orders are all delivered while it is down; a disabled endpoint stops receiving | ✅ |
| 4 | One slow endpoint stalls everyone | delivery | `delivery.pipeline`: `inline` ❌ / `staged` | a slow endpoint holds every request: the fast one gets all 20 events within 8 s; at most 4 requests held open at the slow one | ✅ |
| 5 | Retries that help | delivery | `delivery.retry`: `immediate` ❌ / `backoff` ❌ / `backoff-jitter` | an outage is ridden out; 100 deliveries that failed together have their first retries spread over ≥ half the backoff window; a delivery that never succeeds is dead after exactly its 10 attempts (the test's `max-attempts`) and replayable; a 410 is never called again | ✅ |
| 6 | Stop hammering a dead endpoint | delivery | `delivery.breaker`: `none` ❌ / `per-endpoint` | 100 pending deliveries to a down endpoint: it gets at most threshold + in-flight + one probe per second; all 100 delivered after | ✅ |
| 7 | At-least-once means duplicates | receiver (crash seam in delivery) | `receiver.dedupe`: `none` ❌ / `webhook-id` | a worker dies after the 2xx: the payment arrives twice with one `webhook-id` and is booked once; a worker that wakes up after its lease (with a 410) changes nothing (`LateWorkerTest`) | ✅ |
| 8 | Events arrive out of order | receiver (version in orders' events) | `receiver.apply`: `arrival-order` ❌ / `version-check` | `order.paid` fails once and its retry lands after `order.shipped`: the mirror ends SHIPPED, version 3 | ✅ |
| 9 | Signatures and replay | delivery | `delivery.signing`: `body-hmac` ❌ / `standard-webhooks` | a captured payment resent with a fresh id, resent after the tolerance, or with a changed amount: revenue unchanged | ✅ |
| 9b | Rotating a secret | subscription | `subscriptions.rotation`: `immediate` ❌ / `overlap` | rotate, deploy the new secret later: no delivery rejected; after the overlap, one signature | ✅ |
| 10 | SSRF | subscription + delivery | `subscriptions.egress` / `delivery.egress`: `registration-check` ❌ / `connect-time` | an internal IP is refused; a name resolving to the metadata address is never called; a name re-pointed inside after registration (DNS rebinding) is never called, and its answer never reaches the delivery log | ✅ |

`./gradlew :system-designs:webhooks:system-tests:test` runs 23 passing contracts;
`./gradlew :system-designs:webhooks:system-tests:knownBroken` fails in exactly eleven classes: DualWritePublish,
SyncLookup, InlinePipeline, ImmediateRetry, UnjitteredBackoff, NoBreaker, NoDedupe, ArrivalOrder, BodyHmac,
ImmediateRotation, RegistrationCheck, each for its episode's reason (the assertion messages above).

### What each episode shows

1. **Baseline.** The happy path across every service, plus two things that are easy to get wrong from the start:
   fan-out matches **(account, event type)** (the source's cache key `subscriptions:event_type:...` would send every
   tenant's events to every subscriber of the type), and the challenge handshake keeps an unverified URL out.
2. **Dual write.** Commit the order, then send to Kafka: a crash in between leaves an order whose event never
   exists. The outbox row is written in the order's transaction; the relay sends it at least once.
3. **Data ownership.** Asking subscription-service per event is always current, but couples the data plane to the
   control plane: stop it and nothing is delivered (the Kafka consumer retries the event in place; Spring Kafka's
   default would instead skip it after ten tries and lose it). The replica keeps delivering, a little stale.
4. **Head-of-line blocking.** With the consumer making the attempts, a 15 s endpoint blocks its partition for every
   endpoint. Staged: the consumer only records deliveries; workers attempt them, at most 4 per endpoint in flight.
5. **Retries.** Immediate retries spend all their attempts in milliseconds. Backoff without jitter rides out the outage
   but sends back every failed delivery as one wave (first retries of 100 deliveries spread over 25–30 ms of a 1 s
   window). Full jitter (AWS Builders' Library) spreads them over the window. Dead letters are replayable; 410 marks
   the endpoint gone; `Retry-After` is honoured.
6. **Circuit breaker.** Without one, a down endpoint with 100 pending deliveries got 620–647 requests in a 3.3–3.7 s
   outage; with one, at most 15 (threshold, then one probe per cooldown). Deliveries wait while it is open and spend
   no attempts. AWS warns that breakers add modal behaviour; the measurements below show the cost: recovery waits
   for the next probe.
7. **Duplicates.** The worker dies after the receiver's 2xx and before recording it; after the lease the delivery
   is sent again. The provider can't avoid that; it sends the same `webhook-id`, and the receiver stores it in the
   transaction that books the revenue (booked twice without it: 8400 for one 4200 payment). Per hook: each of the
   stand-in's hooks is a separate customer application, and an event fanned out to several endpoints carries one id
   to all of them (as Stripe's event id does). The other side of a lease: the worker that lost it may still wake up
   and record what it saw. Every claim gets a number that only grows (a replay resets the retry budget, not the
   claim), and only the current claim may change the delivery, or the endpoint's health: a late 410 doesn't cut off
   an endpoint that a newer attempt has just delivered to.
8. **Ordering.** Kafka keeps one order's events in order, but a retry reorders them anyway; Stripe says outright
   that it doesn't guarantee order. Each event carries the order's version; the receiver applies newer news only.
9. **Replay.** A body-only HMAC verifies a captured request with a new `webhook-id` (dodging the duplicate check)
   or a week later (revenue doubled both ways). Standard Webhooks signs `id.timestamp.body`; the receiver rejects
   timestamps outside its tolerance and remembers ids for as long.
   **9b.** An immediate rotation rejects every delivery until the merchant deploys the new secret. With an overlap
   both secrets sign (space-separated `v1,` signatures), and delivery-service drops the old one at its `expiresAt`
   by its own clock: expiry is data in the copy, not a second event that could lag.
10. **SSRF** (not in the source; Standard Webhooks puts it in its security section). The URL is the customer's and
    the request comes from inside the provider's network. Checking the text once at registration misses a name that
    resolves inside, and a name re-pointed after registration. The fix checks every resolved address at connect time
    (an HttpClient `DnsResolver`), never follows redirects, and never shows a handshake's response body.

## Contracts

`system-tests/` (`ewsb.java-library`): `SystemUnderTest` starts every service as its own Spring context on a random
port in one JVM (each with its own `spring.config.name`, fresh databases and topics), with Postgres and Kafka in
Testcontainers, and can stop and restart one service mid-test. Each episode is an abstract contract plus one
subclass per option. Test seams are beans handed to one service: `CommitHook` (orders), `AttemptHook` (delivery),
and for episode 10 the network itself: `TestInternet` maps names to the addresses they would have (a documentation
range, the metadata address, a private range) and routes each address to a local stand-in, because every server in
the test is 127.0.0.1. The guard under test sees exactly the addresses a real resolver would return.

Spec files, not shared Java: [`contracts/`](contracts) (OpenAPI for the three APIs, JSON Schema for both topics,
[`webhook.md`](contracts/webhook.md) for the request itself).

## Claims checked against primary sources

The source is a blog guide, so the claims the build relies on were checked; where they disagree, the build follows
the primary source.

| Topic | Source | Primary source | Build |
|---|---|---|---|
| Ordering | partition by entity id for per-entity order | [Stripe](https://docs.stripe.com/webhooks#event-ordering): no ordering guarantee; retries reorder anyway | version per order, receiver checks it (ep 8) |
| Signature | HMAC over body + timestamp | [Standard Webhooks 1.0](https://github.com/standard-webhooks/standard-webhooks/blob/main/spec/standard-webhooks.md): HMAC-SHA256 over `id.timestamp.body`, `webhook-*` headers, several signatures for rotation | Standard Webhooks (ep 9, 9b) |
| Status codes | any non-2xx is retried | Standard Webhooks, Stripe: 3xx is a failure (no redirects); 410 disables; `Retry-After` | as the spec says |
| Timeout | 30 s | Standard Webhooks 15–30 s; [GitHub](https://docs.github.com/en/webhooks/using-webhooks/best-practices-for-using-webhooks) 10 s; [Shopify](https://shopify.dev/docs/apps/build/webhooks/troubleshooting-webhooks) 5 s | 10 s |
| Retries | backoff with ±30 % jitter, then DLQ | [AWS](https://aws.amazon.com/builders-library/timeouts-retries-and-backoff-with-jitter/): capped backoff, jitter, few retries; Stripe retries 3 days, Shopify 8 times in 4 h then removes the subscription, GitHub never retries automatically | full jitter, 8 attempts, dead letter + replay |
| SSRF | not mentioned | Standard Webhooks; OWASP API7:2023 | episode 10 |
| Verification handshake | prevents DDoS amplification (an unsourced "historical note") | Slack `url_verification`, Meta `hub.challenge` | handshake kept, history not repeated |

## Running it

```bash
# Infra only (Postgres 5455, Kafka 9097, Jaeger UI 16686 / OTLP 4318), then any service from the IDE or bootRun:
docker compose -f system-designs/webhooks/compose.yaml up -d
./gradlew :system-designs:webhooks:delivery-service:bootRun      # 8403 (orders 8401, subscriptions 8402,
                                                                  # receiver 8404, gateway 8400)
# The whole system:
./gradlew -p system-designs/webhooks bootBuildImage
docker compose -f system-designs/webhooks/compose.yaml --profile app up -d
DELIVERY_PIPELINE=inline docker compose -f system-designs/webhooks/compose.yaml --profile app up -d   # an option
# Contracts:
./gradlew :system-designs:webhooks:system-tests:test           # passing options
./gradlew :system-designs:webhooks:system-tests:knownBroken    # the ❌ ones, expected to fail
```

A walk through the gateway (the receiver is published on 8404 so that you can see what the customer got):

```bash
curl -s -X POST localhost:8400/accounts/acct_demo/endpoints -H 'Content-Type: application/json' \
  -d '{"url":"http://receiver:8404/hooks/shop","eventTypes":["order.created","order.paid","order.shipped"]}'
curl -s -X PUT localhost:8404/admin/hooks/shop -H 'Content-Type: application/json' \
  -d '{"secrets":["<the secret from above>"],"rules":[]}'
curl -s -X POST localhost:8400/accounts/acct_demo/orders -H 'Content-Type: application/json' -d '{"amountCents":1250}'
curl -s localhost:8404/admin/hooks/shop/requests        # what arrived, verified or not
curl -s localhost:8400/accounts/acct_demo/deliveries    # the merchant's delivery log, every attempt
```

Configuring the hook second is itself a demo: the first deliveries fail verification (401), five failures open the
endpoint's circuit, and 30 s later the probe succeeds and the rest follow (log: `[401, 401, 200]`).

The SSRF guard (episode 10) exempts no host by default. Compose exempts `receiver` (`*_ALLOWED_HOSTS`), because the
stand-in customer lives on the provider's own network there; with bootRun, start subscription-service and
delivery-service with `--subscriptions.allowed-hosts=localhost` / `--delivery.allowed-hosts=localhost` to reach a
receiver on this machine. Never exempt `localhost` anywhere real: it is the service's own actuator.

## Memory budget

Measured with `docker stats` on the whole system after the smoke test (Apple M1 Pro, 10 cores, 32 GB; Docker
Desktop 28.5.1, VM 10 CPUs / 12.7 GB):

| Container | `mem_limit` | JVM | Used |
|---|---|---|---|
| gateway | 384m | `-Xmx160m` | 181 MiB |
| orders-service | 384m | `-Xmx160m` | 212 MiB |
| subscription-service | 384m | `-Xmx160m` | 218 MiB |
| delivery-service | 448m | `-Xmx224m` | 227 MiB |
| receiver | 384m | `-Xmx160m` | 161 MiB |
| postgres | 512m | – | 120 MiB |
| kafka | 768m | heap 384m | 390 MiB |
| jaeger | 512m | – | 28 MiB |
| **Total** | **3.7 GB** | | **1.5 GiB** |

After the load sweeps: 1.9 GiB, most of the growth in Jaeger (195 MiB), which keeps traces in memory;
`docker compose restart jaeger` empties it.

Every JVM sets metaspace (112 MB), code cache (40 MB) and stack size (512 KB) as well as the heap: Paketo's memory
calculator refuses to start a JVM whose fixed regions (240 MB code cache by default) don't fit the container.

## A trace

One `POST /accounts/acct_demo/orders/{id}/ship` in Jaeger (`http://localhost:16686`), nine spans in three services:

```
+     0.0 ms  gateway           http post /accounts/{accountId}/orders/**          9.4 ms
+     2.6 ms  orders-service    http post /accounts/{accountId}/orders/{id}/ship   4.8 ms
+    18.8 ms  orders-service    outbox relay                                        9.4 ms
+    18.9 ms  orders-service    orders.events send                                  9.4 ms
+    29.1 ms  delivery-service  orders.events process                               5.6 ms
+    37.4 ms  delivery-service  webhook attempt   (401: the hook had no secret yet)  3.1 ms
+   145.3 ms  delivery-service  webhook attempt   (401)                              3.6 ms
+ 30257.9 ms  delivery-service  webhook attempt   (200, the breaker's probe)         8.8 ms
```

The outbox row and each delivery row store the W3C `traceparent`, so the relay's send and every attempt, retries
included, continue the request's trace. Spring Boot 4.2: `spring-boot-starter-opentelemetry`, with
`management.opentelemetry.tracing.export.otlp.endpoint`; Kafka `template.observation-enabled` and
`listener.observation-enabled`; OTLP metrics export off (Jaeger takes traces only). Webhook requests carry no
trace headers: the provider's trace ids stay inside.

## Results

`load-tests/webhooks/measure.sh` against the whole system in compose (Apple M1 Pro, Docker Desktop VM with 10 CPUs;
delivery-service limited to **one CPU**). k6 creates orders through the gateway at 10/s; every number below is read
from the system: event timestamps, arrival times and request counts at the receiver, dead deliveries in the log.
Each run starts after delivery-service has consumed every earlier event and delivered one warm-up event.

**1. Slow endpoints** (episode 4). 10 endpoints per event; the slow ones hold every request until the 2 s timeout.
Lag = event timestamp to arrival at a *healthy* endpoint; runs stop waiting 60 s after the last order.

| pipeline | slow | healthy deliveries | lag p50 | lag p99 |
|---|---|---|---|---|
| staged | 0 | 2010 / 2010 | 0.09 s | 0.17 s |
| staged | 1 | 1809 / 1809 | 0.08 s | 0.14 s |
| staged | 3 | 1400 / 1400 | 0.08 s | 0.15 s |
| inline | 0 | 2010 / 2010 | 0.09 s | 0.15 s |
| inline | 1 | 1053 / 1809 | 35 s | 69 s |
| inline | 3 | 273 / 1400 | 40 s | 75 s |

Prediction for inline: each partition's consumer spends `slow × timeout` per event, so the system moves
`partitions / (slow × timeout)` events per second: 3 / (1 × 2 s) = 1.5/s and 3 / (3 × 2 s) = 0.5/s, against 10/s
offered. Measured over the ≈ 78 s a run lasts: 1053 / 9 = 117 events (1.5/s) and 273 / 7 = 39 events (0.5/s).
Staged doesn't notice the slow endpoints at all.

**2. An outage** (episodes 5 and 6). One endpoint answers 503 while orders arrive at 10/s, then recovers.
Requests = what the endpoint received during the outage; drain = from recovery until every delivery has arrived
or died. Default timings: retry base 1 s, cap 1 h, 8 attempts; breaker threshold 5, cooldown 30 s.

| retry | breaker | outage | events | requests in outage | drain | dead |
|---|---|---|---|---|---|---|
| backoff | none | 10 s | 101 | 300 | 8.4 s | 0 |
| backoff-jitter | none | 10 s | 101 | 404 | 56.3 s | 0 |
| backoff-jitter | per-endpoint | 10 s | 101 | **5** | 21.9 s | 0 |
| backoff | none | 30 s | 300 | 1255 | 16.2 s | 0 |
| backoff-jitter | none | 30 s | 301 | 1563 | > 300 s | **5** |
| backoff-jitter | per-endpoint | 30 s | 300 | **5** | 4.4 s | 0 |

Predictions. Without a breaker, an event that arrives `r` seconds before the outage ends is attempted
⌊log₂(r + 1)⌋ + 1 times at most before it (delays 1, 2, 4, ... s); summed over events spread evenly, that is ≈ 300
for 10 s and ≈ 1260 for 30 s, measured 300 and 1255 for plain backoff. Full jitter draws each delay from [0, ceiling],
half the ceiling on average, so it attempts *more* often inside the outage (404, 1563) and has a long tail after it:
some deliveries drew long delays (drain 56 s), and in the 30 s outage five spent all eight attempts and died. Jitter
spreads the retries (the episode 5 contract); it is the breaker that stops them: threshold 5, then one probe per
30 s cooldown, so 5 requests in either outage, nothing dead, and a drain bounded by the cooldown (4–22 s, depending
on where the probe falls).

**3. Fan-out width.** Healthy endpoints, 10 orders/s for 20 s.

| endpoints per event | deliveries | deliveries/s | lag p50 | lag p99 |
|---|---|---|---|---|
| 1 | 200 | 9.8 | 0.08 s | 0.14 s |
| 10 | 2000 | 97.7 | 0.08 s | 0.15 s |
| 50 | 10050 | 482 | 0.10 s | 0.16 s |

On one CPU, delivery-service keeps up with 482 signed, logged deliveries a second without the lag moving: one
event, fifty rows, fifty attempts. These are laptop numbers for comparing options, not capacity claims.

## Known limits

- **No authentication.** The gateway trusts the account in the path, so anyone who can reach it can act for any
  account; the services' `/internal/**` lookups (which return signing secrets) trust the network, reachable only
  inside compose. A real system authenticates merchants at the edge (an API key or a JWT whose account the services
  check: [api-design](../../core-concepts/api-design) ep 8, [api-gateway](../../key-technologies/api-gateway) ep 3)
  and services to each other (mTLS or service tokens).
- **HTTP, not HTTPS**, between delivery-service and the receiver. Real webhooks must be HTTPS (Stripe requires it).
- **Secrets in a Kafka topic and two databases.** A real system would keep them in a secrets manager and publish
  references.
- **The SSRF guard is a resolver plus a deny-list.** Production systems send every webhook through an egress proxy
  on a subnet that can't reach internal services (Stripe's Smokescreen, as Standard Webhooks recommends).
- **The egress guard is copied** into subscription-service and delivery-service (no shared Java between services).
- **No HTTP-date `Retry-After`**, no per-endpoint rate limits, no priority lanes, no schema versioning, no tenant
  quotas (the source's "advanced features"); versioning is api-design episode 7.
- **Per instance:** the per-endpoint cap and the breaker's single probe are counted per claim, not under a lock;
  two delivery-service instances can each fill the cap. **Per read:** the attempt timeout bounds each read, so an
  endpoint that trickles its answer can outlast the lease and get the delivery twice (deduplicated by `webhook-id`).
- **Outbox relays are at least once, one at a time.** A failed send rolls back its batch and re-sends it, in order;
  an advisory lock lets one instance's relay run at a time. Without it, two relays could interleave batches, and on
  the compacted endpoint topic an older snapshot could end up last and come back in a rebuilt replica.
- One run of `NoDedupeTest` (the ❌ class) once failed with an HTTP 404 from `createOrder` instead of its assertion;
  not reproduced in four runs since. `Api` failures now print the request and the response headers, so a repeat
  names the source. A likely cause, seen for real in the news-aggregator design's tests: services listened on every
  address and were called as `localhost`, so another process on the machine that bound 127.0.0.1 on the same port
  answered instead (there, a 503 "Proxy key is incorrect"). The system tests now bind every service to 127.0.0.1
  and call it there; a port taken by someone else then fails to bind instead of answering for us.

## Built in more depth in

| Here | There |
|---|---|
| outbox, dual write (ep 2) | [multi-step-processes](../../engineering-patterns/multi-step-processes) ep 6–7, [change-data-capture](../../key-technologies/change-data-capture) |
| a copy fed by events (ep 3, 9b) | [change-data-capture](../../key-technologies/change-data-capture), [scaling-reads](../../engineering-patterns/scaling-reads) |
| queue of jobs with leases, per-key concurrency (ep 4) | [long-running-tasks](../../engineering-patterns/long-running-tasks) |
| retries, dead letters (ep 5) | [long-running-tasks](../../engineering-patterns/long-running-tasks) ep 5, [kafka](../../key-technologies/kafka) ep 7 |
| retries and timeouts at a gateway (ep 6) | [api-gateway](../../key-technologies/api-gateway) ep 6 |
| idempotency keys (ep 7) | [api-design](../../core-concepts/api-design) ep 5, [long-running-tasks](../../engineering-patterns/long-running-tasks) ep 5 |
| sequence numbers and reordering (ep 8) | [real-time-updates](../../engineering-patterns/real-time-updates) |

## Further reading

- Fahim Ul Haq, [Design a Webhook System (Step-by-Step Guide)](https://www.systemdesignhandbook.com/guides/design-a-webhook-system/),
  System Design Handbook: the design this module builds, summarised and re-derived here in our own words.
- [Standard Webhooks 1.0](https://github.com/standard-webhooks/standard-webhooks/blob/main/spec/standard-webhooks.md):
  payloads, signatures, retries, status codes, SSRF.
- Stripe, [Receive events in your webhook endpoint](https://docs.stripe.com/webhooks): retries, ordering,
  duplicates, secret rolling.
- GitHub, [Best practices for using webhooks](https://docs.github.com/en/webhooks/using-webhooks/best-practices-for-using-webhooks)
  and [Redelivering webhooks](https://docs.github.com/en/webhooks/testing-and-troubleshooting-webhooks/redelivering-webhooks).
- Shopify, [Troubleshoot webhooks](https://shopify.dev/docs/apps/build/webhooks/troubleshooting-webhooks).
- Marc Brooker, [Timeouts, retries and backoff with jitter](https://aws.amazon.com/builders-library/timeouts-retries-and-backoff-with-jitter/),
  Amazon Builders' Library.
- OWASP, [API7:2023 Server Side Request Forgery](https://owasp.org/API-Security/editions/2023/en/0xa7-server-side-request-forgery/).
