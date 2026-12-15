# API gateway: what the front door of a microservice system really does

An API gateway is the one address clients call. Behind it sit many services, and the gateway's job is
to send each request to the right one (routing), doing the checks every service would otherwise repeat
on the way: validation, authentication, rate limits, IP rules, timeouts, retries, load balancing and caching.

This module runs [Spring Cloud Gateway](https://docs.spring.io/spring-cloud-gateway/reference/) (Server
Web MVC: servlet stack, virtual threads) in front of small stand-in services, with nginx as the load
balancer in front of the gateways. Each episode pairs a natural misuse (❌) with the right way to do it,
and the contracts read what got past the gateway, not timings.

## The data model

| Term | What it is | Here |
|---|---|---|
| Route | An id, a predicate (path, method, header, query...) and a target | `RouterFunction`s built with `GatewayRouterFunctions.route(id)`; one route table per strategy (`GatewayStrategy`) |
| Route order | The gateway takes the **first** route whose predicate matches | episode 1 |
| Filter | Code that runs before and/or after the proxy call, per route | `HandlerFilterFunction`s: `requestSize`, `rateLimit`, `retry`, `lb`, `localResponseCache`, and this module's own (`BearerToken`, `IpAllowlist`, `EdgeChecks`, `ResponseCaching`) |
| Backend | A service behind the gateway | `Backend`: a JDK HTTP server on its own port that records every request it receives (`GET /backends` shows the counts; `DELETE /backends` empties them, the carts and the catalog's prices) |
| `X-Gateway-Route` | Response header: the id of the route that handled the request | added by `StrategyRoutes`; contracts read it |
| `X-Cache` | Response header: `HIT`, `MISS`, `MISS-NOT-STORED` or `COALESCED` | added by `ResponseCaching` (episodes 9-10) |
| `?strategy=` | Which route table handles the request | `StrategyRoutes` nests each strategy's routes under `param("strategy", name)` |

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | The route table | `catch-all-first` ❌, `specific-first` | `/orders/**` declared first takes `GET /orders/42/invoice` (route `catch-all-first.orders`) and every `X-Api-Version: 2` request; billing and orders-v2 receive **nothing**. Most specific route first fixes both | ✅ |
| 2 | Checking requests at the gateway | `pass-through` ❌, `validate-at-edge` | No API key, broken JSON, a wrong-shaped order and a 4 KB body all reach the orders service through `pass-through`. `requestSize` (413), an API-key check (401), a byte count of the body (413: a chunked body declares no `Content-Length`, so `requestSize` lets it through) and a shape check (400) stop all five at the gateway; the valid order arrives byte for byte | ✅ |
| 3 | Authentication and identity headers | `forward-identity-header` ❌, `jwt` | Both check the JWT (signature, expiry). `forward-identity-header` *adds* `X-User-Id` from the token, and the client's own `X-User-Id: admin` is forwarded first: the users service receives **`["admin", "alice"]`** and answers as admin. `jwt` *sets* the header, replacing the client's | ✅ |
| 4 | Who is the client, behind a load balancer | `leftmost-xff` ❌, `trusted-hops` | `/admin` answers the office network only, behind nginx. An outsider sending `X-Forwarded-For: <office address>` gets **200** from `leftmost-xff`; `trusted-hops` reads the entry nginx appended, and only on a connection from nginx, and answers 403. A workstation on the office Docker network gets in through both | ✅ |
| 5 | Rate limiting across gateway copies | `local-bucket` ❌, `ip-key` ❌, `redis-per-client` | 3 gateways behind nginx, 5 requests per client. In-memory buckets: one client gets **15** through (5 per gateway). Shared Redis buckets keyed by remote address: every client is nginx, so after one client's burst a quiet client gets **429**. Spring Cloud Gateway's `rateLimit` with Redis buckets per API key: exactly 5, and one bucket per client in Redis | ✅ |
| 6 | Timeouts and retries | `retry-everything` ❌, `retry-idempotent` | The payments service charges the card and then answers 503. Retrying every method on 5xx charges it **twice**, and the client sees 201. Retrying only the GET route keeps reads resilient (a 503 then a 200) and charges once. A charge slower than the 2 s read timeout comes back as 504 | ✅ |
| 7 | Load balancing over a service's instances | `static-list` ❌, `health-checked` | Three inventory instances, round robin (Spring Cloud LoadBalancer). After `inventory-3` dies, the fixed list still names it and **every third request is a 502**. The health-checked list drops it at the next check; 30 requests, 30 × 200, all on the two live instances | ✅ |
| 8 | Response caching | `cache-route` ❌, `cache-public` | Both serve 20 catalog reads with **1** request to the catalog service. Caching the cart route too: carts are chosen by `X-Api-Key`, which is not in the gateway's cache key, so **bob is shown alice's cart**, and carol does not see the pen she just added. `cache-public` caches the catalog only | ✅ |
| 9 | One cache for every gateway | `local-cache` ❌, `shared-cache` | 3 gateways behind nginx. A Caffeine cache in each gateway: 30 reads of one item cost the catalog **3** fetches (`MISS, MISS, MISS, HIT...`), and after a price change only the gateway that handled the `PUT` evicts its copy: **two of three** keep serving the old price. The same filter with Redis as its store: 1 fetch, and one `DEL` reaches every gateway | ✅ |
| 9b | A write during a fetch | `shared-cache` ❌, `generation-fill` | A read sees price 1999 and its reply is held; meanwhile a `PUT` sets 2499 and the gateway evicts. The held read then **stores 1999**, and the next reader gets it (`X-Cache: HIT`). `generation-fill` keeps a write generation per item in Redis: the write bumps it, the reader notes it before fetching, and a Lua script stores the fill only if it has not moved (`MISS-NOT-STORED`): the next reader gets 2499 | ✅ |
| 10 | Cache stampede: coalescing misses | `shared-cache` ❌, `coalesced` | 50 readers of an item nobody has read yet, while the catalog is slow. The shared cache sends **all 50** to the catalog: each reader missed before the first fetch came back. With coalescing, the first reader to miss fetches and the other 49 wait for its answer (`X-Cache: COALESCED`): **1** fetch | ✅ |

Expected `knownBroken` failures: **twelve classes**: `CatchAllFirstTest`, `PassThroughTest`, `ForwardIdentityHeaderTest`,
`LeftmostXffTest`, `LocalBucketTest`, `IpKeyTest`, `RetryEverythingTest`, `StaticListTest`, `CacheRouteTest`,
`LocalCacheTest`, `SharedCacheRefillTest`, `SharedCacheStampedeTest`. `shared-cache` is the fix in episode 9 and
the misuse in 9b and 10: `SharedCacheTest` passes, `SharedCacheRefillTest` and `SharedCacheStampedeTest` fail.

## Contracts

| Contract | Rules (asserted on what reached the backends and what the gateway reported) | Strategies |
|---|---|---|
| `RoutingContractTest` | An invoice reaches billing only, a version-2 request reaches orders-v2 only, the rest reaches orders; `X-Gateway-Route` names the route; an unrouted path is a 404 that reaches nobody | catch-all-first ❌, specific-first |
| `ValidationContractTest` | A valid order reaches orders unchanged (201). No key (401), broken JSON (400), wrong shape (400), 4 KB body with or without `Content-Length` (413): orders received **nothing** | pass-through ❌, validate-at-edge |
| `AuthContractTest` | A valid token reaches users with exactly `X-User-Id: alice`, even when the client sent `X-User-Id: admin`; no token, an expired token or a token signed with another key is a 401 that reaches nobody | forward-identity-header ❌, jwt |
| `ClientIpContractTest` | Through nginx: an office workstation gets 200; an outsider gets 403, also when it claims an office address in `X-Forwarded-For`; the admin backend received nothing from outside | leftmost-xff ❌, trusted-hops |
| `RateLimitContractTest` | 3 gateways, 15 requests from one client: orders received 5, the client got ten 429s. After one client's 5, another client's first request is a 200. (`RedisPerClientTest` also reads Redis: one bucket key per client) | local-bucket ❌, ip-key ❌, redis-per-client |
| `RetryContractTest` | A read that meets one 503 ends 200 (payments received 2 GETs). A charge that fails after charging reaches payments once, with its body, and the client gets the 503. A charge slower than the read timeout is a 504 and one charge | retry-everything ❌, retry-idempotent |
| `LoadBalancingContractTest` | 30 requests: all 200, every instance gets 5 to 15 of them. After one instance dies and the load balancer has had several health-check intervals: 30 requests, all 200, all on the two live instances (the message prints the load balancer's own instance list) | static-list ❌, health-checked |
| `CachingContractTest` | 20 reads of a catalog item: 1 reached the catalog service. Bob is never shown alice's cart; carol sees her own change at once | cache-route ❌, cache-public |
| `SharedCacheContractTest` | 3 gateways behind nginx. 30 reads of one item: 1 reached the catalog. After a `PUT` of a new price through nginx (one gateway), one read per gateway: all three serve the new price | local-cache ❌, shared-cache |
| `InvalidationRaceContractTest` | A read that saw the old price is held while a `PUT` changes it; after both finish, the next read serves the new price. Without a write in between, the second read is a `HIT` and the catalog was read once | shared-cache ❌, generation-fill |
| `StampedeContractTest` | 50 readers released together on a cold item while the catalog holds its replies: every reader gets 200 and the item, the catalog received 1 read, exactly one response says `X-Cache: MISS` | shared-cache ❌, coalesced |

## Local fidelity

Nothing here is emulated: Spring Cloud Gateway, nginx and Redis are the real software. What differs is
what a **managed** gateway (AWS API Gateway, Azure API Management, Google Cloud Endpoints) does for you,
or does differently.

| Feature | Locally | Managed gateways | How the episode stays honest |
|---|---|---|---|
| Rate limiting | Bucket4j token buckets ([gateway docs](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webmvc/filters/ratelimiter.html)), in memory or in Redis | AWS API Gateway also uses a token bucket, per account and Region, per stage or method, and per API key in usage plans, and calls its limits "targets rather than guaranteed request ceilings" ([throttling](https://docs.aws.amazon.com/apigateway/latest/developerguide/api-gateway-request-throttling.html)) | Episode 5 asserts exact counts because the Redis buckets are updated with compare-and-swap; a managed service's limits are approximate |
| Response cache key | Route id, URI, `Authorization`, cookies and the response's `Vary` headers ([`ResponseCacheFilterFunctions`](https://github.com/spring-cloud/spring-cloud-gateway/blob/main/spring-cloud-gateway-server-webmvc/src/main/java/org/springframework/cloud/gateway/server/mvc/filter/ResponseCacheFilterFunctions.java)); no `no-store`/`private` responses ([docs](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webmvc/filters/local-cache-response-filter.html)) | AWS caches per stage, keyed by the method and integration parameters you list as cache keys ([caching](https://docs.aws.amazon.com/apigateway/latest/developerguide/api-gateway-caching.html)): a header you leave out is not part of the key either | Episode 8's leak needs only that the cart's selector is not in the key; it is the same mistake in either product |
| Cache placement | Episode 8: Spring Cloud Gateway's Caffeine cache in each instance. Episodes 9-10: `ResponseCaching` with a Caffeine or a Redis store | A cache cluster per stage, shared by the stage | Episode 9 shows why the managed service shares one; the Redis store is the local equivalent |
| Load balancer in front | nginx 1.30, round robin, `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for` ([proxy module](https://nginx.org/en/docs/http/ngx_http_proxy_module.html)) | The provider's own front end, which also appends the address it saw | Episode 4 uses a real nginx and a real second Docker network, so the forged and the real entries come from where they would in production |
| Gateway-to-service load balancing | Spring Cloud LoadBalancer with a fixed instance list and optional health checks ([LoadBalancer docs](https://docs.spring.io/spring-cloud-commons/reference/spring-cloud-commons/loadbalancer.html)) | Usually a service registry, or the platform's own load balancer behind the gateway | The fixed list stands in for a registry. The health checks are the library's own, every 200 ms in tests |
| Identity provider | `IdentityProvider`: an in-process RSA key pair that signs tokens; the gateway trusts its public key | Cognito, Entra ID, Auth0... publish keys at a JWKS URL | Only the gateway's check is the lesson; `NimbusJwtDecoder.withJwkSetUri` is the production switch |
| Global distribution (regional gateways, GeoDNS) | Not reproduced | AWS edge-optimized endpoints sit behind CloudFront ([endpoint types](https://docs.aws.amazon.com/apigateway/latest/developerguide/api-gateway-api-endpoint-types.html)) | No episode; see known limits |
| TLS termination, protocol translation (JSON to gRPC) | Not built | Provider features | No episode; the lesson itself calls translation uncommon |

## Things worth knowing that the episodes turned up

- **The gateway forwards the client's headers.** Spring Cloud Gateway copies every incoming header to the
  backend except a fixed list of hop-by-hop ones (`RemoveHopByHopRequestHeadersFilter`: `connection`, `keep-alive`,
  `te`, `transfer-encoding`, `trailer`, `upgrade`, `proxy-authorization`, `proxy-authenticate`); other headers a
  client names in `Connection` go through. The backends still record `connection: Upgrade, HTTP2-Settings`,
  `upgrade: h2c` and `http2-settings`: the gateway's own proxy client (the JDK `HttpClient`, HTTP/2 by default)
  adds them to offer an h2c upgrade, which the HTTP/1.1 backends ignore. (The tests' client speaks HTTP/1.1 and
  sends none of them.) `ServerRequest.from(request).header(name, value)` *adds* a value:
  the client's forged one stays first. Identity headers must be *set* (or removed first) by the gateway (episode 3).
- **The retry filter does not retry a read timeout.** The proxy client throws `ResourceAccessException`,
  which is not in the retry filter's default exception list (`IOException`, `TimeoutException`). Even
  `retry-everything` charged once when payments was slow. It does retry a 5xx response, and the
  method check applies there (`RetryContractTest`).
- **`cacheBody(true)` needs `adaptCachedBody()`.** Without it the retry filter reads the body into its cache
  and the proxy sends an **empty** body, on the first attempt too (`Content-Length: 0` reached payments).
- **A timeout is a 500 unless you map it.** Out of the box the proxy client's exception becomes a 500, as if
  the gateway had a bug. `UpstreamErrors` turns a timeout into 504 and an unreachable backend into 502. Behind
  the retry filter the exception arrives wrapped in Spring's `RetryException`, so it walks the cause chain.
- **`rateLimit` uses one store per application.** It looks up the single `AsyncProxyManager` bean, so
  in-memory and Redis buckets cannot both be wired through it. `local-bucket` is a hand-rolled filter with
  the same `Bandwidth` (the version people write first).
- **`requestSize` trusts `Content-Length`.** A chunked request declares none, so it passes, and a filter that
  then caches the body (`getOrCacheBody`) buffers all of it. `EdgeChecks.bodyAtMost` reads at most one byte
  past the limit instead (found in review).
- **A health-checked list is not a fixed order.** The load balancer republishes it every interval in the order
  the health checks answered, and the round robin walks whichever list is current: 30 requests over three
  instances came out 11/10/9 in CI. The fixed list gives exact thirds.
- **A plain `ServerResponse` has read-only headers.** A filter that adds a header after the route ran
  (`X-Gateway-Route`) must cope; this module's own rejections use `GatewayServerResponse`.
- **Neither cache coalesces misses.** Spring Cloud Gateway's `localResponseCache` and a plain shared cache
  both send every reader that misses to the backend. In k6 (first run), 50 catalog items cost the catalog 51
  requests through one gateway, and 53 through two gateways with the shared cache: readers that missed the
  same item at once. Episode 10 is that stampede (scaling-reads episode 6, one layer up).
- **Evicting on write is not enough.** A read that fetched before the write can store after the write's
  eviction; delete-then-refill has no notion of order. Episode 9b needs only a counter per item and a
  compare-and-set in Lua; the catalog stays as it is. (Facebook's memcache uses leases for the same race:
  a delete voids the fill tokens handed out before it.) A version from the source (an ETag or row version,
  kept only if newer) would do it too, but needs the backend to send one.
- **Capturing a proxied body.** The gateway streams the backend's body from a request attribute
  (`MvcUtils.CLIENT_RESPONSE_INPUT_STREAM_ATTR`) when it writes the response. `ResponseCaching` reads it once
  to cache it and puts back a stream over the same bytes.

## Run it

```bash
./gradlew :key-technologies:api-gateway:test          # every passing contract (Docker must be running)
./gradlew :key-technologies:api-gateway:knownBroken   # the nine ❌ classes, expected to fail
./gradlew :key-technologies:api-gateway:bootRun       # gateway on 8080; starts compose project ewsb-api-gateway
docker compose -f key-technologies/api-gateway/compose.yaml up -d     # infra only
docker compose -f key-technologies/api-gateway/compose.yaml down -v
```

Try it with curl while `bootRun` runs:

```bash
curl -i 'localhost:8080/orders/42/invoice?strategy=catch-all-first'      # X-Gateway-Route: catch-all-first.orders
TOKEN=$(curl -s -X POST 'localhost:8080/idp/token?user=alice')
curl -H "Authorization: Bearer $TOKEN" -H 'X-User-Id: admin' 'localhost:8080/me/profile?strategy=forward-identity-header'
curl -i -H 'X-Forwarded-For: 10.1.2.3' 'localhost:8090/admin/stats?strategy=leftmost-xff'   # through nginx: 200
curl -i -H 'X-Forwarded-For: 10.1.2.3' 'localhost:8090/admin/stats?strategy=trusted-hops'   # 403
curl -X POST localhost:8080/backends/inventory-3/stop                    # episode 7
curl -i 'localhost:8080/catalog/items/7?strategy=shared-cache'           # X-Cache: MISS, then HIT
curl -X PUT -H 'Content-Type: text/plain' -d 2499 'localhost:8090/catalog/items/7?strategy=local-cache'
curl localhost:8080/backends                                             # what each backend received
```

| Service | Image | Host port |
|---|---|---|
| `redis` (episodes 5, 9, 10) | `redis:8.12.1-alpine` | 6384 (6379 is the root compose's, 6381-6383 other modules') |
| `nginx` (episodes 4-5) | `nginx:1.30.9-alpine`, `nginx/nginx.conf` | 8090 → gateways on host ports 8080 and 8081 |
| the gateway (bootRun) | — | 8080 |
| stand-in backends (bootRun) | — | 18101-18108, 18111-18113 (`ewsb.backends.ports`) |

Tests start Redis and nginx with Testcontainers (same tags). nginx reaches gateways on the host through
`host.testcontainers.internal`; episode 4 puts nginx and a "workstation" container on a Docker network
whose containers get addresses from the upper half of a random `10.77.x.0/24`, and the admin allowlist is
that half. Episode 5 starts two more gateway contexts (`GatewayFleet`) in front of the same backends and Redis.

## Results

`load-tests/api-gateway/measure.sh` (k6 v2.4.0) against `bootRun` plus a second gateway on 8081, 30 s
per run, at the arrival rate shown. Apple M1 Pro (10 cores, 32 GB), macOS 26.5, Docker Desktop; everything
on one machine, so the latencies are mostly local overhead. Second run (2026-12-10, all ten episodes).

| Run | Arrival rate | p50 | p99 | What it shows |
|---|---|---|---|---|
| `hop.js` direct to the orders service | 500/s | 0.37 ms | 3.97 ms | the baseline |
| `hop.js` through the gateway | 500/s | 0.69 ms | 6.82 ms | the extra hop costs ~0.3 ms at the median on localhost |
| `rate-limit.js` `local-bucket` (2 gateways behind nginx, 20 clients) | 200/s | 2.50 ms | 15.0 ms | **280** allowed: 14 per client |
| `rate-limit.js` `redis-per-client` | 200/s | 2.94 ms | 17.2 ms | **140** allowed: 7 per client (5, plus the refill of 5 per minute over 30 s) |
| `cache.js` `cache-public` (50 items, one gateway) | 500/s | 0.50 ms | 4.02 ms | the catalog received **50** of 15,000 requests |
| `cache.js` `cache-public`, `Cache-Control: no-cache` | 500/s | 0.69 ms | 4.78 ms | the catalog received **15,000** |
| `cache.js` `local-cache` (2 gateways behind nginx) | 500/s | 1.12 ms | 9.16 ms | the catalog received **100**: each item once per gateway |
| `cache.js` `shared-cache` (2 gateways) | 500/s | 1.52 ms | 5.75 ms | **53**: once per item, plus 3 stampede misses |
| `cache.js` `coalesced` (2 gateways) | 500/s | 1.50 ms | 8.14 ms | **50** |

The first run (episodes 1-8 only, same machine) measured the hop at 0.59 → 1.31 ms and the same allowed
counts. The Redis round trip costs the shared limiter and the shared cache ~0.4 ms at the median over the
in-memory ones; that is the price of a limit and a cache that hold across gateways. k6 cannot hold the
catalog's replies, so its stampede is small (3 extra fetches over 50 cold items); the contract shows the
50-to-1 case.

## Known limits

- Coalescing is per gateway: with N gateways a cold key costs at most N fetches. One fetch across all of them
  would need a lock in Redis (the redis module's episode 3), traded against the latency of waiting on it.
- `generation-fill`'s counters (`gen:<key>`) never expire: one small key per item ever written. Letting them
  expire would let a counter restart at a value a slow reader noted, and accept its stale fill.
- Episode 9b covers writes through the gateway. A price changed some other way (straight in the catalog's
  database) is neither evicted nor bumped; that is what change data capture is for (the change-data-capture module).
- `ResponseCaching` caches only bodies it can keep as text (the catalog's JSON) and keys by path alone: fine
  for public catalog data, not a general HTTP cache (no `Vary`, no conditional requests).
- Global distribution (regional gateways, GeoDNS, configuration sync across regions) is not reproduced.
- No TLS termination and no protocol translation (JSON to gRPC); the gateway speaks plain HTTP to plain HTTP.
- A rejected POST that a client retries with an idempotency key is the client's job here; the payments
  stand-in does not deduplicate (see contention and multi-step-processes for idempotency keys).
- The identity provider's key pair lives in each app; two gateway processes do not accept each other's
  tokens. Only one gateway runs in episode 3.
- `ewsb.admin.proxy-networks` (default `127.0.0.1/32`) must name where nginx connects from: Docker Desktop and
  Testcontainers' tunnel both arrive from loopback; on Linux add the Docker bridge's gateway. A test client also
  connects from loopback, so `ClientIpTest` (a unit test) is what shows that a direct connection's forged
  `X-Forwarded-For` is ignored.
- The rate-limit routes key buckets by `X-Api-Key` without checking it (episode 2 does that check): on a real
  route, check the key first or key by the authenticated user, or a client can dodge its limit by inventing keys.
- The rate-limit 429 from Spring Cloud Gateway's own filter carries no `X-Gateway-Route` header (read-only headers).

## Used in

- [Contention](../../engineering-patterns/contention) and [multi-step processes](../../engineering-patterns/multi-step-processes):
  why a retried charge needs an idempotency key (episode 6).
- [Scaling reads](../../engineering-patterns/scaling-reads): caching only what is the same for everyone (episode 8),
  a cache shared by every instance (episode 9), and request coalescing against a stampede (episode 10). Its
  `versioned-cache` deletes on update, so it has episode 9b's race too.
- [Redis](../redis): episode 6's rate limiters, here shared by gateway instances (episode 5).
- [Real-time updates](../../engineering-patterns/real-time-updates): several app instances behind one load balancer
  (episodes 4, 5, 7).

## Further reading

- Hello Interview, [API Gateway deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/api-gateway):
  the lesson this module is built from.
- [Spring Cloud Gateway Server Web MVC reference](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webmvc.html)
- [Spring Cloud LoadBalancer](https://docs.spring.io/spring-cloud-commons/reference/spring-cloud-commons/loadbalancer.html)
- [RFC 7239: Forwarded HTTP extension](https://www.rfc-editor.org/rfc/rfc7239), on why proxies append and only
  trusted entries count; the WebFlux gateway's `XForwardedRemoteAddressResolver`
  ([request predicates](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webflux/request-predicates-factories.html)).
- Nishtala et al., [Scaling Memcache at Facebook](https://www.usenix.org/conference/nsdi13/technical-sessions/presentation/nishtala)
  (NSDI 2013), §3.2.1: leases, which stop a stale set after a delete (episode 9b) and calm thundering herds (episode 10).
- [RFC 9110 §9.2.2: idempotent methods](https://datatracker.ietf.org/doc/html/rfc9110#section-9.2.2), on which requests are safe to retry.
- [Bucket4j](https://bucket4j.com/) token buckets, and [nginx's proxy module](https://nginx.org/en/docs/http/ngx_http_proxy_module.html).
