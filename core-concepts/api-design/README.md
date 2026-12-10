# API design: the contract you can't take back

An API is the one part of a system that other people's code depends on, so its mistakes outlive the release that
made them. This module takes the choices an API design makes (how lists are cut, how much a client fetches, how
services talk, what retries do, what errors look like, how versions change, who may do what, how limits and sessions
work) and measures where each wrong option breaks a stated requirement.

The scenario is a ticketing API: venues, events, tickets and bookings, in Postgres, with users in Keycloak.

## Episodes

Each episode states a requirement, puts the options behind one interface (selected per request), and checks every
option against the same contract. ❌ options break the requirement on purpose; their tests are tagged `known-broken`.

| # | Episode | Options | Requirement (the contract's bound) | Status |
|---|---|---|---|---|
| 1 | Paginate anything that grows | `unbounded` ❌, `offset` ❌, `cursor` | A client walking 10,000 events while 3 are added and 1 removed per page sees every surviving event **exactly once**. A page deep in the list reads **≤ limit + 1** rows. No request returns more than **100** rows | ✅ |
| 2 | One screen, how many calls? | `rest-fixed` ❌, `rest-expand`, `graphql` | The phone's event card (name, date, venue name, lowest price) loads in **1 request** and **≤ 1 KB** | ✅ |
| 3 | N+1 behind GraphQL | `graphql-naive` ❌, `graphql-batched` | 100 events with their venues cost **≤ 2 SQL statements** (`pg_stat_statements`) | ✅ |
| 4 | Internal calls: JSON or gRPC | `rest-json` ❌, `grpc` | Checking 1,000 seats costs **≤ 16 KB** on the wire per call, both directions, headers included, counted at the socket | ✅ |
| 5 | Make retries safe | `no-key` ❌, `idempotency-key` | One logical booking (one `Idempotency-Key`), retried after a lost reply or sent as 3 concurrent copies, makes **exactly 1** booking and every copy gets the same reply; a key reused for another booking makes **0** and gets 422 | ✅ |
| 6 | Errors a client can act on | `ad-hoc` ❌, `problem-details` | **14 of 14** ways to fail, including Spring's own (unknown route, wrong method, bad JSON, unknown API version, 401...), answer `application/problem+json` with the right status, a stable `code`, and no internals | ✅ |
| 7 | Change without breaking clients | `in-place` ❌, `versioned` | After v2 changes what `price` means, an app written against v1 still reads the right price (**0** broken reads); v1 ticket replies carry `Deprecation` and `Sunset`, endpoints with one version don't | ✅ |
| 8 | Authenticated is not authorized | `authenticated-only` ❌, `role-only` ❌, `role-and-owner` | Over REST and GraphQL: **0** of 12 requests that should be refused are allowed, **0** that should be allowed are refused, **0** rows changed in someone else's booking. Plus a sweep: only the declared public endpoints answer without credentials | ✅ |
| 9 | Rate limits per caller | `per-ip` ❌, `per-caller` | 20 colleagues behind one address, 5 requests each: **0** 429s. A noisy caller gets exactly its 20 and then 429 + `Retry-After`; the next caller is unaffected. Bookings: 3 a minute | ✅ |
| 10 | Keep the API stateless | `memory` ❌, `jdbc`, `jwt` | Two instances, alternating requests after logging in on one: **0** failures | ✅ |

`./gradlew :core-concepts:api-design:knownBroken` fails in exactly twelve classes: `UnboundedPaginationTest`,
`OffsetPaginationTest`, `RestFixedFetchTest`, `GraphqlNaiveNPlusOneTest`, `RestJsonInternalTest`, `NoKeyRetryTest`,
`AdHocErrorsTest`, `InPlaceChangeTest`, `AuthenticatedOnlyTest`, `RoleOnlyTest`, `PerIpLimitTest`, `MemorySessionTest`.

### What each ❌ does, as measured

| Episode | ❌ option | What the contract saw |
|---|---|---|
| 1 | `offset` | **416** events shown twice over 209 pages (3 inserts and 1 delete per page shift every later page). The page after 9,900 events: Postgres read **9,951** rows to return 51 |
| 1 | `unbounded` | `limit=100000` returned all **10,000** rows; "page 1" read 10,000 rows. (It passes the walk: one page cannot shift) |
| 2 | `rest-fixed` | **2** requests and **175,363** bytes for four fields: the event carries all 2,000 seats, and the venue's name needs a second call |
| 3 | `graphql-naive` | **101** statements: 1 for the events, 1 per event for its venue |
| 4 | `rest-json` | **40,552** bytes per check (HTTP/1.1, JSON objects per seat), over the 16 KB budget |
| 5 | `no-key` | **4** bookings after 1 timed-out request and 3 retries; **3** from 3 concurrent copies; **2** when a key was reused |
| 6 | `ad-hoc` | **14 of 14** failures off-shape: our errors as `200 {"success": false}`, Spring's in Boot's default JSON, the 500 carrying the exception's text |
| 7 | `in-place` | The v1 app fails: `Cannot deserialize value of type BigDecimal from Object value` |
| 8 | `authenticated-only` | **12 of 12** refusals missed (a customer creates events, a partner key books, alice cancels bob's booking) |
| 8 | `role-only` | **6 of 12** missed: every one is someone else's object (bob's booking over REST and GraphQL, venue B's sales and events) |
| 9 | `per-ip` | **80** 429s for 20 well-behaved colleagues; after alice's burst bob gets **429**; 5 bookings in a row all go through |
| 10 | `memory` | Every request that lands on instance B: **401** (5 of 10) |

## How it is built

| Piece | Where |
|---|---|
| Strategy selection | `?strategy=` for an episode's own endpoint. Episodes that cut across every endpoint use their own parameter: `?errors=` (6), `?access=` (8), `?limiter=` (9), `?session=` at login (10). Absent, each picks its ✅ option. `?access=` and `?limiter=` work only with the demo knob `ewsb.demo.client-selects-policies=true` (set in this module's `application.yaml`, so tests and curl can compare; it also turns limits off when no `?limiter=` is sent). Without it the app always uses `role-and-owner` and `per-caller`: a real API never lets the client pick its authorization policy or rate limiter |
| Data | Postgres 18 via JdbcClient and Flyway (`V1__schema.sql`, `V2__seed.sql`: 100 venues, 100 events, 2,000 seats each for events 1-10). Tests make their own data on top (a fresh venue with 10,000 events, fresh bookings) |
| Identity | Keycloak 26.8 realm `ewsb` (`keycloak/realm-ewsb.json`): customers `alice`, `bob`, `c01`-`c20`; venue managers `manager-a` (venue 1), `manager-b` (venue 2); `admin`. Every password is `password`. API keys `partner-test-key-1` (role `partner`) and `inventory-test-key-1` (role `service`) are seeded as SHA-256 hashes |
| Security chain | `SecurityConfig`: deny by default, `PublicEndpoints` lists the exceptions. Bearer JWT (Spring Security resource server + `KeycloakRoles`), `X-Api-Key` (`ApiKeyFilter`), session cookie (`SessionFilter`), then the rate limiter |
| GraphQL | Spring for GraphQL on `POST /graphql`, schema in `src/main/resources/graphql/schema.graphqls`. `?strategy=` and `?access=` reach resolvers through `RequestParameters` |
| gRPC | Spring Boot 4.2's own gRPC starters, `src/main/proto/inventory.proto`, server on 9190 (`ServiceKey` checks an API key) |
| Test seams | `StallingObserver` holds one booking reply after commit (episode 5); `BoomController` is a server bug (episode 6); `ByteProxy` counts bytes at the socket (episode 4); `AppInstance` starts a second copy of the app (episode 10) |

### Contracts

| Contract | Measured by | Options |
|---|---|---|
| `PaginationContractTest` | Ids seen per page while writes land; `EXPLAIN (ANALYZE)` rows read by the scan; rows and bytes for `limit=100000` | unbounded ❌, offset ❌, cursor |
| `FetchContractTest` | Requests and response bytes on the phone's `Wire`; the card's four fields against the database | rest-fixed ❌, rest-expand, graphql |
| `NPlusOneContractTest` | `pg_stat_statements` calls reading `events` or `venues` for one GraphQL request (100 new events at 100 new venues) | graphql-naive ❌, graphql-batched |
| `InternalCallContractTest` | Bytes through `ByteProxy` over 100 checks after a warm-up call | rest-json ❌, grpc |
| `RetryContractTest` | Booking rows; status and body of every copy | no-key ❌, idempotency-key |
| `ErrorContractTest` | 14 failure cases: status, content type, `code`, leaks | ad-hoc ❌, problem-details |
| `VersioningContractTest` | A lenient copy of the v1 shape reads the price; v2 shape; `Deprecation`/`Sunset` headers | in-place ❌, versioned |
| `AccessContractTest` | A 21-request matrix (who × what × whose); bob's and alice's booking status afterwards | authenticated-only ❌, role-only ❌, role-and-owner |
| `RateLimitContractTest` | 200/429 counts per caller, `Retry-After` | per-ip ❌, per-caller |
| `StatelessContractTest` | Status of 10 requests alternating between two app instances | memory ❌, jdbc, jwt |

Tests that are not contracts: `DenyByDefaultTest` (reads every route from Spring MVC, calls each without
credentials, compares with `PublicEndpoints`), `KeycloakRolesTest` (Spring's default converter sees only
`SCOPE_email`/`SCOPE_profile` in a Keycloak token, so every role check would fail), `InventoryAuthTest` (both
transports refuse callers without a service key), `SessionTradeOffTest` and `InternalCallBenchmarkTest` (below).

## Results

### Episode 4: bytes and time per internal call

`./gradlew :core-concepts:api-design:benchmark`: one check of 1,000 seats, 500 warm-up calls then 5,000 timed,
one at a time, app and client in one JVM on loopback. Apple M1 Pro, 32 GB, Java 25.0.1, Postgres 18.7 in Docker
Desktop. Both include the same SQL query.

| Strategy | Bytes per check | p50 | p99 |
|---|---|---|---|
| `rest-json` | 40,704 | 2.31 ms | 10.1 ms |
| `grpc` | 9,074 | 1.52 ms | 5.6 ms |

Most of the gap is the reply: `{"ticketId":10042,"available":true}` repeats two field names per seat, protobuf
sends a field number and a varint. **Gzip closes most of it**: the JSON reply gzips to 2,378 bytes, so
`rest-json` with response compression would fit the budget. What gzip does not give JSON is the generated, typed
contract (a renamed field is a compile error, not a `null`), HTTP/2 multiplexing and header compression, and
streaming. The contract measures bytes as JSON is usually shipped between services: uncompressed.

### Episode 10: the trade-off between the two that pass

`SessionTradeOffTest` asserts both sides:

| | Lookups per request | After logout |
|---|---|---|
| `jdbc` session | 1 (`SELECT ... FROM api_sessions`) | the next request is a 401 |
| `jwt` | 0 | still accepted, until the token expires (5 minutes in this realm) |

A JWT is checked by its signature alone, which is why any instance can check it and why nothing can take it back
early without adding state (a deny list, or short-lived tokens plus refresh).

### Load (k6)

`load-tests/api-design/measure.sh` against `bootRun`: 100 iterations a second for 30 s per strategy.

Apple M1 Pro, 32 GB, Java 25.0.1; Postgres and Keycloak in Docker Desktop. Venue 1 holds 10,000+ events (the
script creates them as manager-a).

Latency is per iteration, one thing a client does: a page, a GraphQL list, or a whole card (two requests in a row
for `rest-fixed`).

| Run | Served/s | Dropped | p50 | p99 | KB per iteration |
|---|---|---|---|---|---|
| card / `rest-fixed` | 100.0 | 0 | 11.7 ms | 35.2 ms | 172.0 |
| card / `rest-expand` | 100.0 | 0 | 5.2 ms | 14.8 ms | 0.4 |
| card / `graphql` | 100.0 | 0 | 5.8 ms | 18.8 ms | 0.4 |
| graph / `graphql-naive` | 100.0 | 0 | 88.9 ms | 289.5 ms | 7.4 |
| graph / `graphql-batched` | 100.0 | 0 | 7.5 ms | 18.2 ms | 7.4 |
| pages / `offset` | 100.0 | 0 | 5.9 ms | 11.8 ms | n/a |
| pages / `cursor` | 100.0 | 0 | 4.7 ms | 15.4 ms | n/a |

- **N+1 is the one that hurts under load**: 101 statements per request make `graphql-naive` 12 times slower at the
  median than `graphql-batched`. It is also the run that varies most: an earlier run on the same machine fell
  behind (71 iterations dropped, p99 1.4 s) when the pool saturated.
- **`rest-fixed` moves about 430 times the bytes** of the other two for the same card, and waits for two round
  trips.
- **Deep offset pages cost little at 10,000 rows**: the skipped rows come from an index in memory, and p50 moves
  from 4.7 ms to 5.9 ms (p99 is noise at this size). Offset's cost grows with depth (episode 1's contract counts
  9,951 rows read for page 200); its correctness problem (rows twice or never) does not need load to show.
  The pages runs' KB per iteration includes their setup (creating and walking 10,000 events), so it is left out.

## Things the lesson mentions that are conventions, not trade-offs

No contract here, but the module follows them and they are worth saying out loud in an interview:

- **Resources are nouns, methods are verbs.** `POST /events/{id}/bookings`, not `/bookEvent`. Plural collections.
  A required relationship goes in the path (`/events/{id}/bookings`), an optional filter in the query
  (`/events?venueId=7`), the thing you are creating in the body.
- **Method semantics** ([RFC 9110 §9.2](https://www.rfc-editor.org/rfc/rfc9110#name-method-properties)): GET is safe,
  PUT and DELETE are idempotent by definition, POST is neither. Idempotent is a promise the implementation has to
  keep: `DELETE /bookings/{id}` here cancels once and changes nothing the second time (`Bookings.cancel`). A PATCH
  that sets a field is idempotent, one that appends is not.
- **Status codes by class**: 2xx it worked, 4xx you sent something wrong, 5xx we failed. 201 + `Location` for a
  create, 204 for a delete, 404 rather than 403 for someone else's object (a 403 would confirm it exists).
- **Consistency**: one error envelope (episode 6), one pagination shape with a `next` link the client follows as is (episode 1), the same
  filter names everywhere.

## Covered elsewhere

Every idea in the lesson has an episode here. These modules go deeper:

| Idea | Here | Deeper treatment |
|---|---|---|
| Idempotency keys | Episode 5 | [long-running-tasks](../../engineering-patterns/long-running-tasks) episode 5 (three clicks, one job); [multi-step-processes](../../engineering-patterns/multi-step-processes) (idempotent steps) |
| Retrying only idempotent methods | Episode 5 | [api-gateway](../../key-technologies/api-gateway) episode 6 (a gateway that retries POST charges twice) |
| Rate limiting | Episode 9 (one instance, in memory) | [api-gateway](../../key-technologies/api-gateway) episode 5 (buckets shared by three gateways in Redis); [redis](../../key-technologies/redis) episode 6 (fixed vs sliding windows) |
| Validating JWTs at the edge | Episode 8 | [api-gateway](../../key-technologies/api-gateway) episode 3 (a gateway that forwards a spoofable identity header) |
| State in one instance | Episode 10 | [real-time-updates](../../engineering-patterns/real-time-updates) episode 6 (subscribers on another instance miss messages) |
| N+1 behind REST | Episode 3 (GraphQL) | [scaling-reads](../../engineering-patterns/scaling-reads) episode 1 |
| Deep pagination in a search engine | Episode 1 (Postgres) | [elasticsearch](../../key-technologies/elasticsearch) episode 7 (`from`/`size`, `search_after`, point in time) |
| WebSockets, SSE, long polling | Not here | [real-time-updates](../../engineering-patterns/real-time-updates) |

## Known limits

- Episode 9's buckets live in one instance's memory; behind several instances a caller gets the limit once per
  instance (that is api-gateway's episode 5).
- Episode 5 stores replies for successful bookings only. A booking that fails (sold out) rolls its key back, so the
  client may retry it; Stripe instead stores and replays failures too. Stored keys never expire here.
- Episode 10's session cookie relies on `SameSite=Strict` instead of a CSRF token. Fine for this API's own clients;
  a browser app on another site would need CORS and CSRF decisions this module doesn't make.
- Keycloak runs in dev mode (`start-dev`, H2, HTTP) with `sslRequired: none` (Docker's port forwarding makes every
  request look external) and direct grants turned on, so tests and k6 can log in with a password. A real app logs
  users in with the authorization code flow and PKCE.
- The gRPC server has its own `ServiceKey` interceptor; Boot's gRPC security auto-configuration is excluded because,
  with a JWT resource server configured, it would ask every internal call for a user's token.
- The protobuf Gradle plugin (0.10.1) cannot be stored in Gradle's configuration cache, so builds that generate the
  stubs skip the cache.
- GraphQL failures follow GraphQL's convention (200 with an `errors` array), not episode 6's envelope.
- GraphQL's `Event.tickets` is an uncapped list (up to 2,000 seats per event); `events` is capped at 100 like the
  REST list. A schema meant for the public would paginate `tickets` too.

## Run it

```bash
./gradlew :core-concepts:api-design:test          # the passing options (Docker: Postgres + Keycloak)
./gradlew :core-concepts:api-design:knownBroken   # watch the twelve ❌ options fail
./gradlew :core-concepts:api-design:benchmark     # episode 4's numbers
./gradlew :core-concepts:api-design:bootRun       # compose project ewsb-api-design: Postgres 5453, Keycloak 8180, gRPC 9190
load-tests/api-design/measure.sh                  # k6, with bootRun running
```

With `bootRun` running:

```bash
B=http://localhost:8080
TOKEN=$(curl -s localhost:8180/realms/ewsb/protocol/openid-connect/token \
  -d grant_type=password -d client_id=ticketing-app -d username=alice -d password=password | jq -r .access_token)

curl "$B/events?strategy=cursor&limit=2"                                  # follow .next
curl -s "$B/events/1" | wc -c                                             # the fixed shape: every seat
curl "$B/events/1?fields=name,startsAt,lowestPrice&expand=venue"
curl -X POST "$B/graphql" -H 'Content-Type: application/json' \
  -d '{"query":"{ event(id: 1) { name startsAt lowestPrice venue { name } } }"}'

curl -i -X POST "$B/events/2/bookings" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: demo-1' -d '{"section":"VIP","quantity":2}'        # run it twice: one booking
curl "$B/events/999"; curl "$B/events/999?errors=ad-hoc"                  # problem details vs ad hoc
curl -i "$B/tickets/1"; curl -H 'API-Version: 2' "$B/tickets/1"           # v1 with Deprecation/Sunset, then v2
curl "$B/bookings?user=bob&access=role-only" -H "Authorization: Bearer $TOKEN"   # ❌ alice reads bob's
curl -H 'X-Api-Key: partner-test-key-1' "$B/reports/sales"
for i in $(seq 25); do curl -s -o /dev/null -w '%{http_code} ' "$B/bookings?limiter=per-caller" -H "Authorization: Bearer $TOKEN"; done
```

## Further reading

- Hello Interview, [API Design](https://www.hellointerview.com/learn/system-design/core-concepts/api-design): the
  lesson this module is built from (study material; nothing here is copied from it).
- [RFC 9110](https://www.rfc-editor.org/rfc/rfc9110), HTTP semantics: safe and idempotent methods, status codes.
- [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457), problem details for HTTP APIs.
- [The Idempotency-Key HTTP header field](https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/)
  (IETF draft), and Stripe's [idempotent requests](https://docs.stripe.com/api/idempotent_requests).
- [RFC 9745](https://www.rfc-editor.org/rfc/rfc9745) (`Deprecation`) and [RFC 8594](https://www.rfc-editor.org/rfc/rfc8594)
  (`Sunset`); Spring Framework's [API versioning](https://docs.spring.io/spring-framework/reference/web/webmvc-versioning.html).
- PostgreSQL, [LIMIT and OFFSET](https://www.postgresql.org/docs/18/queries-limit.html) ("the rows skipped by an
  OFFSET clause still have to be computed inside the server") and [pg_stat_statements](https://www.postgresql.org/docs/18/pgstatstatements.html).
- [DataLoader](https://github.com/graphql/dataloader), the batching pattern behind episode 3.
- Protocol Buffers, [encoding](https://protobuf.dev/programming-guides/encoding/): varints, packed repeated fields.
- OWASP API Security Top 10 (2023): [API1 broken object level authorization](https://owasp.org/API-Security/editions/2023/en/0xa1-broken-object-level-authorization/),
  [API4 unrestricted resource consumption](https://owasp.org/API-Security/editions/2023/en/0xa4-unrestricted-resource-consumption/).
- [RFC 6750](https://www.rfc-editor.org/rfc/rfc6750) (bearer tokens, `WWW-Authenticate`), [RFC 6585 §4](https://www.rfc-editor.org/rfc/rfc6585#section-4) (429).
- Keycloak, [configuring the hostname](https://www.keycloak.org/server/hostname) (why compose sets `KC_HOSTNAME`).
