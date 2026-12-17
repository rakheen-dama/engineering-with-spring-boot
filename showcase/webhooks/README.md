# Hookline: outbound webhooks for a commerce platform

The final version of the [webhooks lesson](../../system-designs/webhooks/README.md): only the approaches the
lesson concluded are right, built as a product, with a UI, one-command startup and a deployment plan.

Merchants run shops on a small commerce platform. When an order is created, paid or shipped, the platform tells
the merchant's own server by webhook: signed, retried until it gets through, and kept in a delivery log the
merchant can search and replay from. The UI is for a merchant's developers: they register endpoints, rotate
signing secrets, watch deliveries arrive and replay dead ones. A **demo merchant app** stands in for a merchant's
server. It verifies and applies webhooks, and you can make it fail, slow down or refuse the handshake on purpose.
It is clearly labelled as outside the platform.

Screenshots are taken during QA and kept with its report (`qa/reports/`, summary in `qa/QA.md`).

## Run it

```bash
cd showcase/webhooks
./run.sh up          # builds the images, starts everything, waits until ready (about 2 minutes the first time)
./run.sh down        # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| UI | http://localhost:31100 |
| API docs (every service) | http://localhost:31100/swagger-ui.html |
| Jaeger (traces) | http://localhost:31130 |
| Postgres / Kafka | localhost:31120 / localhost:31122 (passwords in `.env`, generated on the first `up`) |

Needs Docker, a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`; the build
finds nvm's install, or set `-Pshowcase.nodeDir`). Only one showcase app runs at a time: `up` refuses while
another is running and names it; `./run.sh up --replace` stops it first.

**Try it:** Endpoints → *Connect demo merchant*. Store → create, pay and ship an order. Deliveries shows the three
webhooks and every attempt. Demo merchant → add a rule *fail with 503, always*, create orders, and watch the
retries, then the circuit open (Endpoints) and the merchant's server get only a probe every 30 seconds. Open
*Behind the scenes* at the bottom of any screen for the API calls and their traces.

**On Kubernetes:** `showcase/k3d/platform.sh up` once, then `deploy/k3d.sh up`: the same app on the local k3d
cluster at http://webhooks.localhost:38080 (Jaeger at http://jaeger.localhost:38080). The Helm charts, the
production values and the plan (environments, secrets, scaling, SLOs, runbook, cost) are in
[deploy/DEPLOYMENT.md](deploy/DEPLOYMENT.md).

## Architecture

```mermaid
flowchart LR
  B[Browser] --> GW[gateway :31100<br/>UI + /api]
  GW --> O[orders-service]
  GW --> S[subscription-service]
  GW --> D[delivery-service]
  GW -. demo route, local only .-> M
  O -- outbox relay --> K1[(Kafka: orders.events<br/>key = order id)]
  S -- outbox relay --> K2[(Kafka: webhook.subscriptions<br/>compacted, key = endpoint id)]
  S -. challenge handshake .-> M
  K1 --> D
  K2 --> D
  D -- signed POST, retried --> M[merchant-app<br/>the demo merchant's server,<br/>not the platform]
  O --- PO[(pg: orders)]
  S --- PS[(pg: subscriptions)]
  D --- PD[(pg: delivery)]
  M --- PM[(pg: merchant)]
```

| Service | Owns | Does |
|---|---|---|
| **gateway** | – | Serves the UI from its jar; routes `/api/accounts/{a}/orders`, `/endpoints`, `/deliveries`, `/endpoint-health`; adds `X-Trace-Id`; answers 502/504 ProblemDetails naming the service that didn't answer; refuses paths with dot segments, path parameters or encoded dots (400) before routing, since it forwards the raw path; one Swagger UI for all services. Actuator on its own port (31150), never on the public one. |
| **orders-service** | `orders` | The store: create, pay, ship. Each change writes a versioned event to the outbox in the same transaction; a relay sends it to `orders.events`. |
| **subscription-service** | `subscriptions` | Control plane: endpoints, the challenge handshake, `whsec_` secrets and their rotation. Every change goes through the outbox to the compacted `webhook.subscriptions`. |
| **delivery-service** | `delivery` | Data plane: its own copy of the endpoints, fan-out, deliveries, signed attempts, retries, the circuit breaker, the egress guard, replay, the delivery log and endpoint health. |
| **merchant-app** | `merchant` | Not the platform: the demo merchant's server. Verifies, deduplicates by `webhook-id`, keeps the newest version of each order, books revenue; fault controls. |

One Postgres server, one database and one user per service (`postgres/init.sh`); no service can connect to
another's database. The services split where the lesson split them, for its reasons: orders keep working while
webhooks don't, the control plane can be down without stopping deliveries (journey J8), and the data plane scales
with fan-out.

## The choices (in short)

Every choice is the lesson's tested answer; [ORIGIN.md](ORIGIN.md) has the assumptions and when to switch.

| Concern | Kept | Lesson |
|---|---|---|
| Publishing events | transactional outbox + one relay at a time | [episode 2](../../system-designs/webhooks/README.md#episodes) |
| Who subscribed | delivery-service's own replica from a compacted topic | episode 3 |
| Slow endpoints | staged: the consumer records deliveries, workers send them, ≤ 4 in flight per endpoint | episode 4 |
| Retries | capped exponential backoff with full jitter; `Retry-After` honoured; 410 means gone | episode 5 |
| Dead endpoints | a circuit per endpoint: 5 failures, 30 s cooldown, one probe | episode 6 |
| Duplicates | same `webhook-id` on every attempt; a claim number fences late workers; the receiver dedupes | episode 7 |
| Ordering | a version in every event; the receiver applies newer status only | episode 8 |
| Signing | Standard Webhooks 1.0 (`id.timestamp.body`, HMAC-SHA256, 5 min tolerance) | episode 9 |
| Secret rotation | the old secret keeps signing for 24 h | episode 9b |
| SSRF | every resolved address checked at connect time; no redirects | episode 10 |

**Retry schedule** (two configs, one code path): locally 8 attempts from a 1 s base, so a dead letter shows in
about 2 minutes; the production default is 15 attempts, 30 s base, 6 h cap (retry ceilings adding up to about
32 h; with full jitter about 16 h on average).

## Production defaults

- Config from environment variables only; [`.env.example`](.env.example) lists them. `run.sh` generates the
  database passwords into `.env` (git-ignored).
- Errors are RFC 9457 ProblemDetails; inputs validated (account ids, URLs ≤ 2,048 characters, known event types).
- Actuator liveness and readiness probes (readiness includes the database) and `/actuator/prometheus`, on each
  service's own management port (31150-31154), never on the port the gateway forwards to.
- JSON logs (ECS) with the trace id; OpenTelemetry traces to Jaeger. One trace runs from the browser's request
  through the outbox relay and Kafka to the webhook attempt (the trace id travels in the outbox and deliveries rows).
- Timeouts on every outbound call: gateway 1 s connect / 10 s read, handshake 5 s, webhook attempt 10 s, Kafka
  send 5 s. A webhook attempt's 10 s is a deadline for the whole call, not per read: an endpoint that answers a byte
  at a time is cut off. No automatic retries outside the delivery schedule.
- Graceful shutdown: delivery workers stop claiming and give attempts in flight 15 s; leases bring back the rest.
- Retention: finished deliveries 30 days, sent outbox rows 7 days, the merchant's processed ids 7 days.
- Delivery log by keyset pages (`?before=&limit=`), with filters (status, endpoint, order, type).
- Images from `bootBuildImage`; every JVM sized to its `mem_limit`.

## Ports and memory

| Port | |
|---|---|
| 31100 | gateway: UI and `/api` (the only app port published) |
| 31101–31104 | orders, subscription, delivery, merchant-app (`bootRun` only; not published by compose) |
| 31120 | Postgres |
| 31122 | Kafka (host listener) |
| 31130 / 31131 | Jaeger UI / OTLP HTTP |
| 31150–31154 | actuator of the gateway, orders, subscription, delivery, merchant-app (inside the compose network only) |
| 31190 | Vite dev server (`cd ui && npm run dev`; proxies `/api` to 31100) |

| Container | mem_limit | JVM heap | In use (measured) |
|---|---|---|---|
| gateway | 384m | 160m | 195 MiB |
| orders-service | 384m | 160m | 219 MiB |
| subscription-service | 384m | 160m | 225 MiB |
| delivery-service | 448m | 224m | 252 MiB |
| merchant-app | 384m | 160m | 198 MiB |
| postgres | 512m | – | 133 MiB |
| kafka | 768m | 384m | 380 MiB |
| jaeger | 384m | – | 18 MiB |
| **Total** | **3.6 GB of limits** | | **1.58 GiB in use** |

Measured with `docker stats` after a smoke run on 2026-12-17 (Apple M1 Pro laptop, Docker Desktop with 10 CPUs and
13.5 GB). The lesson measured 1.5 GiB for the same services without Prometheus and springdoc.

## Development

```bash
./run.sh infra                                    # Postgres, Kafka and Jaeger only
set -a; . ./.env; set +a                          # the generated passwords
export SUBSCRIPTIONS_EGRESS_ALLOWED_HOSTS=localhost DELIVERY_EGRESS_ALLOWED_HOSTS=localhost \
       DEMO_MERCHANT_URL=http://localhost:31104 DELIVERY_MAX_ATTEMPTS=8 DELIVERY_RETRY_BASE=1s
./gradlew -p showcase :webhooks:merchant-app:bootRun   # and the other services, each in its own terminal
cd ui && npm run dev                              # http://localhost:31190
```

Tests: `./gradlew -p showcase build` runs unit tests, Testcontainers integration tests per service, and an
end-to-end test that starts all five services in one JVM. The user journeys are Playwright specs in `qa/`
(see [ACCEPTANCE.md](ACCEPTANCE.md)); J1 needs a fresh system (`./run.sh reset` first).

## Known limits

- **No merchant authentication.** The account is in the URL and the UI has an account switcher (PLAN.md
  decision 1): anyone who reaches the gateway can act on any account. A real platform authenticates merchants at the
  gateway and checks the account in every service; `DEPLOYMENT.md` makes it a blocker before production.
- **HTTP between the platform and the demo merchant.** Both run on the same compose network; the egress guard
  allows only the demo merchant's host name (`*_EGRESS_ALLOWED_HOSTS`). Production allows none.
- **Signing secrets** are stored in the subscriptions database, on the topic and in delivery-service's copy. In
  production they belong in a secrets manager, with references published instead.
- **Per-endpoint limits are per instance:** with N delivery-service replicas, an endpoint can see up to 4 × N
  requests at once, and each replica may send a probe.
- **The egress guard is a resolver check,** not an egress proxy on an isolated subnet (which production should add).
- After a delivery-service crash, its Kafka partitions move after the consumer's 10 s session timeout, so new
  events wait up to about 10 s plus a rebalance; claimed deliveries come back after their 30 s lease.
- **Events delivery-service can never process** (they don't parse, or the database refuses them as data) go to
  `orders.events.dlt` (and `webhook.subscriptions.dlt`) so the partition moves on; nothing replays them
  automatically: an operator reads, fixes and re-publishes them (`DEPLOYMENT.md`, runbook).
- **Five plain-text lines at each JVM start.** The Paketo launcher prints its memory calculation before the app's
  JSON logging starts; a log pipeline should accept or drop them.
- **Tomcat-level 400s and 431s carry no `X-Trace-Id`.** A request Tomcat refuses before Spring (an encoded slash
  in the path, headers over 8 KB) gets a ProblemDetail from the gateway's error valve, but no trace was started for it.
- **On k3d, headers over 60 KiB get Envoy's own plain-text 431,** not a ProblemDetail: the edge refuses them before
  the gateway sees them. Between 8 KB and 60 KiB the gateway answers its 431 ProblemDetail.

## Lesson and sources

- Lesson module: [`system-designs/webhooks`](../../system-designs/webhooks/README.md), its episodes, contracts
  and the primary sources it checked (Standard Webhooks 1.0, Stripe, GitHub, Shopify, AWS).
- [ORIGIN.md](ORIGIN.md): the lesson commit this was built from, every choice, and when to switch.
