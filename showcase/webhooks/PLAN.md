# Plan: webhooks (pilot)

Source: `system-designs/webhooks` (episodes 1–10 + 9b, all ✅). Status: approved 2026-12-17, with the recommended answer to every open question (see Decisions).

## Product

**Hookline**, the outbound-webhooks part of a small commerce platform. Merchants run shops on the platform. When an
order is created, paid or shipped, the platform notifies the merchant's own server by webhook. Each event is
signed, retried until it gets through, and kept in a delivery log the merchant can search and replay from. The
people who use it are a merchant's developers: they register endpoints, choose event types, rotate signing secrets,
watch deliveries arrive and replay dead ones. A **demo merchant app** stands in for a merchant's server. It
verifies and applies webhooks, and you can make it fail, slow down or refuse on purpose. It is clearly labelled as
outside the platform. The UI also has a small **store admin** screen (create, pay, ship orders) that produces the
events.

## Choices

The scenario: a multi-tenant SaaS platform with many merchants. Their endpoints are unreliable and sometimes
malicious. Events carry money (`order.paid`). Delivery is at-least-once, and receivers deduplicate.

| Concern | Options in the lesson | Kept | Why (episode / contract / measurement) | Assumptions | Switch to … if |
|---|---|---|---|---|---|
| Who gets an event | fan-out by event type only (the source's cache key) vs **(account, type)** | (account, type) | ep 1 `BaselineTest`: another account's endpoint gets nothing | multi-tenant | – (never by type alone) |
| Verifying the URL | challenge handshake | handshake on register and on "Verify" | ep 1: an endpoint that doesn't echo stays `PENDING_VERIFICATION` and gets nothing | anyone can type a URL | ownership proven another way (e.g. a DNS TXT record): drop the handshake |
| Publishing events | `dual-write` ❌ / `outbox` | **outbox** + relay (one at a time, advisory lock) | ep 2 `OutboxPublishTest`: orders "crashed" after commit are still delivered | orders are in Postgres | CDC already in place: Debezium on the outbox table ([change-data-capture](../../key-technologies/change-data-capture)) |
| Who subscribed? | `sync-lookup` ❌ / `replica` | **replica**: compacted topic → upsert by version | ep 3 `ReplicaLookupTest`: subscription-service down, 20 orders delivered; disabling an endpoint still stops it | a copy that is under 1 s stale is fine | a merchant must never get one event after disabling: check the source on each attempt (and accept the coupling) |
| Pipeline | `inline` ❌ / `staged` | **staged**: consumer records deliveries, workers attempt them, ≤ 4 in flight per endpoint | ep 4 `StagedPipelineTest`; measured: 3 slow endpoints don't move healthy lag (p99 0.15 s), inline drops to 0.5 events/s | endpoints vary wildly in speed | – |
| Retries | `immediate` ❌ / `backoff` ❌ / `backoff-jitter` | **capped exponential backoff, full jitter**, `Retry-After` (seconds) honoured, 410 = gone | ep 5 `JitteredBackoffTest`: 100 retries spread over ≥ half the window; dead after max attempts, replayable; 410 never called again | many endpoints fail together | – (the schedule itself is config: Open question 2) |
| Dead endpoints | `none` ❌ / `per-endpoint` breaker | **per-endpoint circuit**: threshold 5, cooldown 30 s, one probe | ep 6 `EndpointBreakerTest`; measured: 5 requests during a 30 s outage instead of 1,563, 0 dead | waiting deliveries spend no attempts | recovery must be faster than a cooldown: shorten the cooldown, not remove the breaker |
| Duplicates | at-least-once is unavoidable; claim counter | **claim number per delivery** (only the current claim writes); same `webhook-id` on every attempt | ep 7 `LateWorkerTest`, `WebhookIdDedupeTest` | workers can die after the 2xx | – |
| Ordering | `arrival-order` ❌ / `version-check` (receiver) | **version in every event**; the demo merchant applies newer only | ep 8 `VersionCheckTest`; Stripe documents no ordering guarantee | retries reorder anyway | – |
| Signing | `body-hmac` ❌ / `standard-webhooks` | **Standard Webhooks 1.0** (`id.timestamp.body`, `whsec_`, 5 min tolerance at the receiver) | ep 9 `StandardWebhooksTest`: resent with new id, late, or altered → revenue unchanged | symmetric keys | merchants need to verify without a shared secret: Standard Webhooks' asymmetric `v1a` |
| Secret rotation | `immediate` ❌ / `overlap` | **overlap 24 h**: both secrets sign, expiry is data in the copy | ep 9b `OverlapRotationTest`: no delivery rejected while the merchant deploys | merchants deploy within a day | – (Stripe allows up to 7 days: config) |
| SSRF | `registration-check` ❌ / `connect-time` | **connect-time** check of every resolved address (HttpClient `DnsResolver`), no redirects, handshake body never shown | ep 10 `ConnectTimeTest`: metadata address and DNS rebinding never called | the service sits inside a private network | production: also route all webhook traffic through an egress proxy on an isolated subnet (README known limit) |
| Attempt timeout | 5–30 s in primary sources | 10 s | GitHub 10 s, Shopify 5 s, Standard Webhooks 15–30 s | – | config |

**Dropped:**
- every ❌ class: `DualWritePublisher`, `SyncLookup`, `InlinePipeline`, `ImmediateRetry`, `BackoffRetry`, `NoBreaker`,
  `BodyHmacSigner`, and the receiver's `none`/`arrival-order` branches;
- the option properties and the `@ConditionalOnProperty` switches. Each interface with one implementation left
  (`EventPublisher`, `SubscriptionLookup`, `DeliveryPipeline`, `RetryPolicy`, `Breaker`, `Signer`) becomes a plain
  class;
- the `Egress` enum and `checkAtConnect`;
- the seams: `CommitHook`, `AttemptHook`, `OutboundHttp`'s `DetachedSocketFactory` parameter (`TestInternet`);
- `/internal/subscriptions` (only `sync-lookup` called it);
- the receiver's body-only `x-webhook-signature` path;
- load-test code (`measure.py`).

## Services

| Service | From the lesson | Owns (database) | Notes |
|---|---|---|---|
| **gateway** | gateway | – | Entry point at 31100. Serves the built UI from its jar, routes `/api/**` (prefix stripped), adds `X-Trace-Id`, and serves Swagger UI over the three APIs. It routes nothing to `/internal/**` or actuator. |
| **orders-service** | same | `orders` | The store: create, pay, ship. It emits versioned events through the outbox to `orders.events` (3 partitions, key = order id). |
| **subscription-service** | same | `subscriptions` | Control plane: endpoints, handshake, secrets, rotation. Outbox to the compacted topic `webhook.subscriptions`. |
| **delivery-service** | same (dispatcher + workers already merged) | `delivery` | Data plane: replica, fan-out, deliveries, attempts, breaker, signing, egress guard, replay. **New:** a read-only endpoint-health API (breaker state, gone, replica version) and a retention job. |
| **merchant-app** | `receiver`, renamed | `merchant` | **Not part of the platform**: the demo merchant's server. Verifies (Standard Webhooks), deduplicates by `webhook-id`, applies newer versions only, books revenue. Has a fault panel API (fail N times, hold, refuse the challenge, set secrets). **Change:** hook settings are stored in its database, not in memory, so a restart doesn't drop the secrets. The UI reaches its admin API through the gateway's `/api/demo-merchant/**` route, which is labelled as a demo route and is off in production values. |

No merges or splits beyond the lesson's: each split still has its reason (orders work while webhooks don't; the
control plane is down without stopping deliveries, as journey 8 shows; the data plane scales with fan-out). One
Postgres instance, with a database and a user per service and `CONNECT` revoked from PUBLIC (the lesson's
`init.sql`). Kafka runs in KRaft mode with one node. Jaeger stores traces.

## Production defaults

What the lesson code lacks and `showcase/CLAUDE.md` requires:

- **Config from environment only:** remove the hard-coded `localhost:5455` URLs and passwords. `.env.example`
  lists every variable, `run.sh` generates DB passwords on first `up`, and `spring-boot-docker-compose` is
  dropped.
- **Validation:** `@Valid` request records. URLs must be http(s) and at most 2,048 characters. Event types come
  from the known set. The amount must be ≥ 0 and the account id must match `acct_[a-z0-9_]{1,40}`.
- **Errors as `ProblemDetail`** everywhere: today they are `ResponseStatusException` with `include-message: always`.
  The gateway maps an unreachable upstream to 502 and a timeout to 504, both as ProblemDetail.
- **OpenAPI:** springdoc per service, with the gateway aggregating them in Swagger UI. Check that springdoc
  supports Boot 4.2 at build time; if it doesn't, serve the lesson's hand-written `contracts/openapi/*.yaml`.
- **Actuator:** liveness and readiness groups (readiness includes DB and Kafka), plus `/actuator/prometheus`
  (`micrometer-registry-prometheus`). The management port stays off the gateway's routes.
- **Structured JSON logs** (`logging.structured.format.console: ecs`) carrying the trace id. Tracing as in the
  lesson (OTLP → Jaeger, `traceparent` stored on outbox and delivery rows).
- **`X-Trace-Id` filter** in the gateway.
- **Timeouts:** every outbound call already has one (gateway connect 1 s / read 10 s, handshake 5 s, attempt 10 s,
  Kafka send 5 s). Keep all of them.
- **Graceful shutdown:** `server.shutdown: graceful`. On shutdown, workers stop claiming and in-flight attempts
  finish within 15 s; anything left is recovered by its lease.
- **Retention:** a new nightly job. delivery-service deletes finished deliveries, their attempts and orphaned
  events after `DELIVERY_RETENTION` (30 days, as Stripe keeps events). The orders and subscriptions outboxes delete
  sent rows after 7 days. merchant-app forgets processed ids after its dedupe window.
- **Delivery log API:** keyset pagination (`?before=<id>&limit=50`) and filters (`status`, `endpointId`), replacing
  "the latest 500".
- **Images:** `bootBuildImage` as `showcase-webhooks/<service>`, with every JVM's regions sized
  (`JAVA_TOOL_OPTIONS`, as in the lesson).

**Known limits carried over** (README):
- no merchant authentication (Open question 1);
- HTTP between the platform and the demo merchant;
- signing secrets are stored in the subscriptions DB, on the topic and in the replica (production: a secrets
  manager, with references published instead);
- the per-endpoint cap and the breaker probe are per claim, not locked across delivery-service instances;
- the egress guard is a resolver deny-list, not an egress proxy.

## Screens

The top bar has the account switcher (`acct_demo`, `acct_other`), the environment badge, the theme toggle and a link
to the lesson.

1. **Endpoints:** a list with details. Register, verify, disable, rotate the secret, and see delivery-side health.
2. **Deliveries:** a live delivery log with a per-attempt timeline.
3. **Dead letters:** dead and cancelled deliveries, with replay.
4. **Store:** create, pay and ship orders. This produces the events.
5. **Demo merchant:** what arrived at the merchant's server, what it booked, and the fault controls.

Detail:

- **Endpoints.** The left list shows URL, status badge (`Pending verification` / `Active` / `Disabled`) and health
  badge (`Healthy` / `Failing (n)` / `Circuit open until hh:mm:ss` / `Gone (answered 410)`). The right side shows the
  event types and the version. The secret is shown **once**, with a copy button, after register or rotate. During
  an overlap, it shows "previous secret signs until …". Actions: Verify, Disable, Rotate secret. "Add endpoint"
  shows the server's 422 reason inline, for example "169.254.169.254 is an internal address". A "Connect demo
  merchant" shortcut fills in the demo merchant's URL, registers the endpoint, and then installs the shown secret
  in the demo merchant. These are two calls to two parties, and both appear in the request log.
- **Deliveries.** Newest first, with filters for endpoint and status, refreshed every second while anything is
  pending. A row shows the event type, `webhook-id`, endpoint, status badge and attempts (`3 of 8`). The detail view
  shows the event payload (JSON viewer) and a timeline of attempts: time, duration, HTTP status or error (`timeout`,
  `connection refused`, `refused: … internal address`), the first 1 KB of the response, and when the next attempt
  is due.
- **Dead letters.** `DEAD` and `CANCELLED` deliveries, each with the reason taken from its last attempt. Replay
  answers 202 and the row moves back to Deliveries. When the endpoint is gone, Replay is disabled with the reason.
  "Replay selected" calls the per-delivery replay once per row; there is no bulk API.
- **Store.** A form for the amount, and an orders table with status, version and Pay/Ship buttons. Each order
  links to its deliveries.
- **Demo merchant** (banner: "This is the merchant's server, not the platform"). Per hook, it shows:
  - the requests received: time, type, `webhook-id`, signature header, and the verdict (`applied`, `duplicate`,
    `applied: status older than stored`, `bad signature`, `timestamp outside tolerance`, `failed on purpose`, `challenge
    echoed`, `challenge refused`);
  - the mirrored orders with their versions;
  - revenue booked (entries and total).

  Fault controls: "fail with [status] for the next [n] requests | always", "fail only [type]", "Retry-After
  [s]", "hold requests (slow endpoint)" with a Release button, "refuse the challenge", and the secrets the
  merchant verifies with (add new, remove old).

**Behind the scenes panel:**
- the last 20 API calls (method, path, status, duration, trace id → Jaeger at 31130);
- facts returned on purpose:
  - "event received by delivery-service 42 ms after the order changed" (the event timestamp vs `received_at`);
  - "fanned out to 2 endpoints";
  - "attempt 3 of 8; next in ≈ 2.7 s (full jitter, ceiling 4 s)";
  - "circuit open: 5 consecutive failures, probe at 12:01:30";
  - "delivery-service's copy of this endpoint: v5 (source v5: current)" or "v4 (source v5: 1 behind)";
  - "replayed: retry budget restarted, claim #7".

  No secrets: signatures are shown, keys are not.

## ACCEPTANCE.md draft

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

## Ports and memory

All ports are bound to `127.0.0.1`. Under `run.sh up`, only the entry point and the infra/observability ports are
published. The services talk over the compose network.

| Slot | Port | Use |
|---|---|---|
| +00 | 31100 | gateway: UI + `/api` |
| +01 | 31101 | orders-service (`bootRun` only) |
| +02 | 31102 | subscription-service (`bootRun` only) |
| +03 | 31103 | delivery-service (`bootRun` only) |
| +04 | 31104 | merchant-app (`bootRun` only) |
| +20 | 31120 | Postgres |
| +22 | 31122 | Kafka (host listener; `kafka:9092` inside) |
| +30 / +31 | 31130 / 31131 | Jaeger UI / OTLP HTTP |
| +90 | 31190 | Vite dev server (proxies `/api` to 31100) |

| Container | `mem_limit` | JVM heap | Lesson measured |
|---|---|---|---|
| gateway (+ UI) | 384m | `-Xmx160m` | 181 MiB |
| orders-service | 384m | `-Xmx160m` | 212 MiB |
| subscription-service | 384m | `-Xmx160m` | 218 MiB |
| delivery-service | 448m | `-Xmx224m` | 227 MiB |
| merchant-app | 384m | `-Xmx160m` | 161 MiB |
| postgres | 512m | – | 120 MiB |
| kafka | 768m | `-Xmx384m` | 390 MiB |
| jaeger | 384m (was 512m) | – | 28 MiB, 195 MiB after load |
| **Total** | **3.6 GB of limits** | | **1.5 GiB in use in the lesson**; expect about 1.6 GiB with Prometheus and springdoc |

Every JVM also sets `MaxMetaspaceSize=112m`, `ReservedCodeCacheSize=40m` and `-Xss512k`. Paketo refuses to start
a JVM whose fixed regions don't fit its limit.

## Deployment shape

- **Stateful, from operators installed by `k3d/platform.sh`:**
  - CloudNativePG `Cluster`, one instance locally, with 3 databases and roles (orders, subscriptions, delivery)
    plus `merchant` for the demo. Production: managed Postgres.
  - Strimzi `Kafka` in KRaft mode, one node locally. Topics come from `KafkaTopic` CRs in the chart:
    `orders.events` with 3 partitions, `webhook.subscriptions` with 3 partitions and compaction. Replication is
    from values (1 locally, 3 with `min.insync.replicas=2` in production). The apps' `NewTopic` beans are turned
    off by config (`*_CREATE_TOPICS=false`) when topics are managed.
  - Jaeger.
- **Scaling:**
  - **delivery-service** can run several replicas. Claims re-check each row in the `UPDATE`, leases recover dead
    workers, and the claim number fences late workers. HPA on CPU, 2–6 replicas. The Kafka consumers are bounded by
    the 3 partitions; the workers are not.
  - **gateway**: HPA 2–4.
  - **orders-service and subscription-service**: 2 replicas each, no HPA. Their relays run one at a time under an
    advisory lock.
  - Caveat, documented: the per-endpoint cap and the probe are per claim, so N replicas can hold up to 4 × N
    requests to one endpoint.
- **PDBs:** `minAvailable: 1` for every service.
- **Probes:** actuator liveness and readiness.
- **Demo merchant:** its own small chart, or `demoMerchant.enabled` (on in `values-local.yaml`, off in
  `values-production.yaml`), together with the gateway's demo route and the egress allow-list entry for its
  service name.
- **Egress:** production `DEPLOYMENT.md` adds a NetworkPolicy and the egress-proxy recommendation for
  delivery-service and subscription-service.

## Pilot extras

What the pilot creates for later apps:

- **`showcase/build-logic/`**, an included build: add `includeBuild("build-logic")` to
  `showcase/settings.gradle.kts`, which already includes `../build-logic` for `ewsb.spring-boot-module` and the
  shared version catalog.
  - `showcase.ui`: builds `ui/` with the system Node (`npm ci`, `npm run build`, with declared inputs and
    outputs, so the result is cached) and adds `dist/` to the entry service's `processResources` under `static/`.
  - `showcase.service`: applied next to `ewsb.spring-boot-module`. It adds the production-default dependencies
    (actuator, Prometheus registry, OpenTelemetry starter, springdoc) and the `bootBuildImage` name
    `showcase-<id>/<service>`.
  - `ewsb.spring-boot-module` brings the lesson test tasks (`knownBroken` and others) with it. They are harmless:
    the showcase has no tagged tests.
  - The plugins are recorded in `showcase/CLAUDE.md`.
- **`showcase/templates/run.sh`:** the shared logic for `up [--replace] | down | status | logs [svc] | reset`.
  - It finds another running app through `docker compose ls` (projects named `showcase-*`) and
    `helm list -A` on the `k3d-showcase` context.
  - It builds images through `./gradlew -p showcase :<id>:…:bootBuildImage`, runs `compose up --wait`, and prints
    the URLs.
  - An app's `run.sh` sets a few variables (id, URLs) and sources it.
- **`showcase/templates/qa/`:** a Playwright TypeScript project.
  - `BASE_URL` and `JAEGER_URL` come from the environment.
  - It has API helpers that capture `X-Trace-Id`, a `docker`/`kubectl` helper for failure steps (journeys 5 and
    8), and a reporter that writes to `qa/reports/<date>-<env>/`.
- **`showcase/k3d/`:**
  - `cluster.yaml` defines k3d cluster `showcase`, with load balancer port 38080 → 80 and k3s's Traefik disabled.
  - `platform.sh` installs the Gateway API CRDs, the Gateway implementation, CloudNativePG and Strimzi. ECK and
    Temporal are installed only with `--with eck,temporal`, so the cluster stays small until an app needs them.
  - The Gateway implementation is proposed in Open question 3.
- **The dashboard** (`showcase/dashboard/`) is planned and built after this pilot reaches `done`, as the
  orchestrator says.

## Decisions (approved 2026-12-17)

1. Merchant authentication: keep the account in the path, with an account switcher; a stated known limit.
2. Retry schedule: two configs. Local: base 1 s, 8 attempts. `values-production.yaml`: base 30 s, cap 6 h, 15 attempts.
3. Gateway API on k3d: Envoy Gateway, with k3s's Traefik disabled.

## Open questions (as asked)

1. **Merchant authentication.** The lesson trusts the account in the URL. Should the showcase keep that, or add
   API keys?
   - *Recommended:* keep it, with an account switcher in the UI and a stated known limit. Adding API keys (hashed,
     checked at the gateway, owned by subscription-service) is a separate lesson
     ([api-design](../../core-concepts/api-design) ep 8) and grows the pilot.
   - Alternative: API keys now.
2. **Retry schedule.** The lesson's schedule (base 1 s, 8 attempts) dead-letters a delivery about 2 minutes into an
   outage when the breaker is off.
   - *Recommended:* the same code with two configs. `values-production.yaml` uses a schedule close to Standard
     Webhooks/Stripe: base 30 s, cap 6 h, 15 attempts, about 3 days. Local `run.sh` uses the lesson's short
     schedule, so dead letters and replay can be shown and tested in minutes (J4).
   - Alternative: one schedule everywhere.
3. **The Gateway API implementation on k3d,** shared by every app.
   - *Recommended:* **Envoy Gateway**, with k3s's bundled Traefik disabled. It is a conformant reference
     implementation installed by its own Helm chart, so it doesn't depend on the Traefik version a k3s release
     happens to bundle, and the HTTPRoutes carry over unchanged to any cluster. It costs about 150–250 MB more than
     reusing Traefik.
   - Alternative: k3s's Traefik with its Gateway API provider turned on, which is lighter and has nothing to install.
