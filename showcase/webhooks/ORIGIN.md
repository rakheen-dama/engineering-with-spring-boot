# Origin

**Source:** [`system-designs/webhooks`](../../system-designs/webhooks/README.md) at commit
`851e60b9e49cb439208724c5a861224a1084b598` (the lesson module last changed in `023f674`). Planned and approved on
2026-12-17 ([PLAN.md](PLAN.md), with the decisions at its end).

The code started as a copy of the lesson's services and was reshaped. It does not depend on lesson code.

## The scenario these choices assume

A multi-tenant commerce platform with many merchants. Merchants' endpoints are unreliable (slow, down for minutes,
sometimes gone for good) and some are hostile (a URL pointed at the platform's own network). Events carry money
(`order.paid`). Delivery is at least once; receivers deduplicate. Ordering is not guaranteed (Stripe documents the
same). A delivery-service copy of the endpoints that is under a second stale is acceptable.

## Choices kept

| Concern | Kept | From the lesson | Assumptions | Switch to … if |
|---|---|---|---|---|
| Who gets an event | the endpoints of the event's **account** subscribed to its type | ep 1, `BaselineTest` | multi-tenant | – never by type alone |
| Proving a URL | challenge handshake on register and Verify | ep 1 | anyone can type a URL | ownership proven another way (a DNS TXT record): drop the handshake |
| Publishing events | transactional outbox; one relay at a time (advisory lock), so an order's events keep their order | ep 2, `OutboxPublishTest` | orders live in Postgres | CDC is already running: Debezium on the outbox ([change-data-capture](../../key-technologies/change-data-capture)) |
| Who subscribed | delivery-service's own copy, from a compacted topic, upserted by version | ep 3, `ReplicaLookupTest` | under 1 s staleness is fine | a merchant must never get one event after disabling: look the endpoint up at send time (and accept the coupling) |
| Pipeline | staged: the consumer records deliveries, workers send them, ≤ 4 in flight per endpoint | ep 4, `StagedPipelineTest`; measured: 3 slow endpoints left healthy p99 at 0.15 s, inline fell to 0.5 events/s | endpoint speed varies wildly | – |
| Retries | capped exponential backoff, full jitter; `Retry-After` (seconds) honoured up to the cap; 410 = gone | ep 5, `JitteredBackoffTest` | many endpoints fail together | – (the schedule is config: local 1 s × 8; production 30 s base, 6 h cap, 15 attempts) |
| Dead endpoints | a circuit per endpoint: 5 consecutive failures, 30 s cooldown, one probe | ep 6, `EndpointBreakerTest`; measured: 5 requests during a 30 s outage instead of 1,563 | waiting deliveries spend no attempts | recovery must be faster than the cooldown: shorten it, don't remove the breaker |
| Duplicates | one `webhook-id` per event on every attempt; a claim counter fences late workers | ep 7, `LateWorkerTest`, `WebhookIdDedupeTest` | a worker can die after the 2xx | – |
| Ordering | a version in every event; the receiver keeps the newest status (a payment is still booked once) | ep 8, `VersionCheckTest` | retries reorder anyway | – |
| Signing | Standard Webhooks 1.0, symmetric (`v1,` HMAC-SHA256 over `id.timestamp.body`) | ep 9, `StandardWebhooksTest` | shared secrets are acceptable | merchants must verify without a shared secret: Standard Webhooks' asymmetric `v1a` |
| Rotation | the previous secret keeps signing for 24 h | ep 9b, `OverlapRotationTest` | merchants deploy within a day | Stripe allows up to 7 days: `SUBSCRIPTIONS_ROTATION_OVERLAP` |
| SSRF | every resolved address checked at connect time (HttpClient `DnsResolver`); no redirects; handshake bodies never shown | ep 10, `ConnectTimeTest` | the service runs inside a private network | production: also send webhook traffic through an egress proxy on an isolated subnet |
| Attempt timeout | 10 s | GitHub 10 s, Shopify 5 s, Standard Webhooks 15–30 s | – | config (`DELIVERY_TIMEOUT`) |

## Dropped

- Every ❌ option: dual-write publishing, the per-event sync lookup, the inline pipeline, immediate and unjittered
  retries, no breaker, body-only HMAC, immediate rotation, the registration-time-only egress check, and the
  receiver's no-dedupe and arrival-order modes.
- The option properties and `@ConditionalOnProperty` switches; each interface left with one implementation is a
  plain class (`Outbox`, `Replica`, `JitteredBackoff`, `Breaker`, `StandardWebhooks`).
- The test seams (`CommitHook`, `AttemptHook`, the `DetachedSocketFactory` of the test internet) and the
  `/internal` lookups only the sync lookup used. Failures are injected from outside (QA stops, kills or makes the
  demo merchant fail).
- Load-test code. The lesson's measurements stay in its README.

## Added beyond the lesson

- The React UI with the "Behind the scenes" panel; the gateway serves it and adds `X-Trace-Id`.
- delivery-service: a read-only endpoint-health API (breaker state, gone, the copy's version), a keyset-paged and
  filtered delivery log, a delivery detail whose timeline shows attempts with no recorded result (a worker that
  died), a retention job, and graceful shutdown of the workers.
- merchant-app: settings, rule counters and the request log in its database (a restart keeps them); a verdict
  that says when a late event's status was older than the stored one but its payment was still booked.
- Production defaults (see the README): env-only config, ProblemDetails, validation, health groups, Prometheus,
  ECS logs, springdoc, generated passwords, Kafka consumer session timeout 10 s.

## Departures noticed while building

- The plan estimated the production retry schedule at "about 3 days". With a 30 s base, 6 h cap and 15 attempts,
  the retry ceilings add up to about 32.5 h (full jitter: about 16 h on average). The parameters are as approved;
  the docs give the corrected span. For about 3 days, raise the attempts to about 22 at the same cap.
- The delivery detail's timeline is computed by delivery-service from the attempt numbers (each run, and each
  replay, numbers its attempts from 1), so the API and the UI show the same gaps.
