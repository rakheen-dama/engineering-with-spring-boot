# Contracts

What Copperbell's services, its merchants, the customer's browser and the two stand-ins promise each other. `PLAN.md`
says what and why; this folder says exactly how, so that both sides of a call can be built without talking. Where the
plan left something open, it was decided here ("Decided here"). Nothing is shared as Java: each service has its own
records, refuses request fields it doesn't know, and ignores response and event fields it doesn't know.

| File | What |
|---|---|
| `openapi/merchant-api.yaml` | `/v1`: the signed API for merchants' servers, and the card fields' endpoints |
| `openapi/dashboard-api.yaml` | `/api`: the dashboard (merchant and operator), the sign-in, meta and health |
| `openapi/demo-api.yaml` | `/api/demo`: the stand-ins' controls; and the demo shop's own page and API |
| `openapi/internal-api.yaml` | calls between services, and to the card network |
| `signing.md` | how a request is signed and checked |
| `events.md`, `events/*.schema.json` | the change stream, the Debezium connector, webhooks |
| `card-fields.md` | the iframe, its messages, the encrypted card |
| `vectors/*.json` | worked examples with fixed inputs: test your code against these |

`ContractsTest` (`./gradlew -p showcase :payment-system:e2e-tests:contractsTest`, a few seconds, no containers) checks that all of this parses, that the examples fit the schemas, that the vectors hold
(with Java's crypto; they were made with Node's), and that every error code in the code is in the table below.

## Who owns what

The gateway sends each path to one service. `x-service` in the OpenAPI files says the same per operation.

| At the gateway | Goes to | As | Login |
|---|---|---|---|
| `/v1/payment-intents`, `/{id}`, `/{id}/transactions`, `/{id}/cancel` | payment-service | unchanged | signed |
| `/v1/payment-intents/{id}/history`, `/v1/balance` | reconciliation-service | unchanged | signed |
| `/v1/webhook-endpoints`, `/{id}` | webhook-service | unchanged | signed |
| `/v1/tokens` | card-vault | unchanged | publishable key |
| `/v1/elements/card.html`, `card.js`, `card.css`, `key` | card-vault | unchanged | none |
| `/api/payments`, `/{id}`, `/{id}/cancel`, `/api/developers` | payment-service | `/dashboard/...` | merchant |
| `/api/change-stream` | payment-service | `/dashboard/change-stream` | either role |
| `/api/payments/{id}/history`, `/api/balance` | reconciliation-service | `/dashboard/...` | merchant |
| `/api/payments/{id}/webhooks`, `/api/webhook-endpoints/**`, `/api/webhook-deliveries/**` | webhook-service | `/dashboard/...` | merchant |
| `/api/operator/merchants` | payment-service | `/operator/merchants` | operator |
| `/api/operator/inquiries`, `settlement-runs`, `discrepancies/**`, `ledger/**` | reconciliation-service | `/operator/...` | operator |
| `/api/demo/network/**` | card-network | `/demo/**` | operator |
| `/api/demo/shop/**` | demo-shop | `/demo/**` | operator |
| `/api/docs/<service>` | that service | `/v3/api-docs` | none |
| `/api/session`, `/api/meta`, `/api/system/health`, `/api/docs/gateway`, `/swagger-ui/**` | the gateway itself | – | none |
| anything else under `/api` or `/v1` | nobody | 404 `not-found` once signed in, else 401 | – |
| the rest | the dashboard's files from the jar | – | none |

`/internal/**`, `/authorizations`, `/inquiries`, `/reversals` and `/settlement-files` are never routed. A route's id is
`<service>:<what>`: the gateway's `UpstreamErrors` names the service from it.

## Who is calling

**Two logins, and neither opens the other's paths.** `/v1` looks only at the signature (or the publishable key on
`/v1/tokens`); `/api` only at the session. The gateway drops `X-Caller-Token`, `X-Merchant-Id`, `X-User`, `Cookie`,
`Authorization`, `X-Api-Key`, `X-Signature`, `X-Nonce` and `X-Timestamp` from what a client sent, on every route, and then
sets its own:

| Header | From | Means |
|---|---|---|
| `X-Caller-Token` | every service that calls another | which service is calling |
| `X-Merchant-Id` | the gateway only | on behalf of this merchant: from the signed key, the publishable key, or the session |
| `X-User` | the gateway only, on `/dashboard` and `/operator` | the signed-in username (who reviewed, who ran) |
| `traceparent` | every service that calls another | the trace; never to a merchant's webhook endpoint |

A service needs `X-Merchant-Id` on `/v1/**` and `/dashboard/**` (except `/dashboard/change-stream`) and filters by it in
every query. Missing there, it is a 400: a bug of the gateway's.

**The session:** cookie `COPPERBELL_SESSION` (HttpOnly, SameSite=Strict, `Secure` in production), kept in Redis under
`copperbell:session`. Every POST, PUT and DELETE under `/api`, the sign-in included, needs the header `X-XSRF-TOKEN` with
the value of the cookie `XSRF-TOKEN`, else 403 `csrf`; `GET /api/session` hands that cookie out. The accounts are in the
gateway's config: `demo` (merchant `m_demo`, Demo Mugs), `other` (merchant `m_other`, Other Prints), `operator`.

## Caller tokens

One secret per caller and callee, so a token stolen from one link opens no other: the demo shop, which the gateway
calls too, never sees a token that payment-service would accept. Compared in constant time; none or an unknown one is
401 `caller-unknown`, a known caller on a path that isn't its own 403 `caller-not-allowed`. Every service has the filter
(`web/CallerTokens`) and its rules (`web/CallerRules`); **a path without a rule is refused**, so add the rule with the path.

| Variable | Callee | Opens |
|---|---|---|
| `GATEWAY_TO_PAYMENTS_TOKEN` | payment-service | `/v1`, `/dashboard`, `/operator`, `/internal/signing-keys` |
| `RECONCILIATION_TO_PAYMENTS_TOKEN` | payment-service | `/internal/transactions` |
| `GATEWAY_TO_VAULT_TOKEN` | card-vault | `/v1/tokens`, `/v1/elements` |
| `PAYMENTS_TO_VAULT_TOKEN` | card-vault | `/internal/authorizations` |
| `GATEWAY_TO_RECONCILIATION_TOKEN` | reconciliation-service | `/v1`, `/dashboard`, `/operator` |
| `GATEWAY_TO_WEBHOOKS_TOKEN` | webhook-service | `/v1`, `/dashboard` |
| `VAULT_TO_NETWORK_TOKEN` | card-network | `/authorizations` |
| `RECONCILIATION_TO_NETWORK_TOKEN` | card-network | `/inquiries`, `/reversals`, `/settlement-files` |
| `GATEWAY_TO_NETWORK_TOKEN` | card-network | `/demo` |
| `GATEWAY_TO_SHOP_TOKEN` | demo-shop | `/demo` (the shop's own pages are open) |

The gateway's tokens also open `/v3/api-docs`. Management ports need none, and no route reaches them.

## Error codes

Every error is a ProblemDetail (`application/problem+json`) with a `code`. Programs read the code, people the detail.

| Code | Status | From | When |
|---|---|---|---|
| `invalid-request` | 400 | any | the body or a parameter is wrong; `errors: [{field, message}]`, never with the value sent |
| `path-not-plain` | 400 | any | dot segments, `;`, encoded dots; under `/v1` also any `%` or `//` |
| `not-found` | 404 | any | no such thing, or not yours |
| `method-not-allowed` | 405 | any | |
| `body-too-large` | 413 | any | over 64 KB |
| `unsupported-media-type` | 415 | any | |
| `headers-too-large` | 431 | any | from Tomcat, before our code |
| `unexpected` | 500 | any | a bug; the log has it |
| `database-unavailable` | 503 | services | with Retry-After |
| `busy` | 503 | any | more requests at once than it takes on: refused before anything else, so without `X-Trace-Id`, and safe to send again. Or a lock or a query took too long. With Retry-After |
| `caller-unknown` | 401 | services | see "Caller tokens" |
| `caller-not-allowed` | 403 | services | see "Caller tokens" |
| `upstream-unavailable` | 502 | gateway | `service` names who couldn't be reached |
| `upstream-timeout` | 504 | gateway | `service` names who didn't answer in 15 s |
| `not-signed-in` | 401 | gateway | `/api` without a session |
| `bad-credentials` | 401 | gateway | the sign-in |
| `too-many-attempts` | 429 | gateway | the sign-in: more than 10 tries for one username in a minute, right or wrong; with Retry-After |
| `wrong-role` | 403 | gateway | a merchant on operator paths, or the reverse |
| `csrf` | 403 | gateway | see "Who is calling" |
| `signature-missing` | 401 | gateway | `signing.md` for this and the next five |
| `key-unknown` | 401 | gateway | also an unknown publishable key on `/v1/tokens` |
| `signature-mismatch` | 401 | gateway | |
| `timestamp-outside-window` | 401 | gateway | |
| `nonce-reused` | 401 | gateway | |
| `auth-unavailable` | 503 | gateway | Redis or payment-service can't be asked who is calling |
| `idempotency-key-reused` | 422 | payment-service | the key came with another path or body before |
| `idempotency-key-in-use` | 409 | payment-service | its first request is still running |
| `payment-not-awaiting-card` | 409 | payment-service | a charge is under way or unknown, or it is paid or canceled; `paymentStatus` says which |
| `payment-not-cancelable` | 409 | payment-service | processing or succeeded; `paymentStatus` |
| `transaction-settled-differently` | 409 | payment-service | internal: `transactionStatus` is what it has |
| `card-invalid` | 422 | card-vault | `errors` on `number`, `expiry` or `cvc` |
| `card-unreadable` | 400 | card-vault | can't be decrypted, or isn't a card |
| `card-too-old` | 400 | card-vault | encrypted more than 15 minutes ago |
| `parent-not-allowed` | 400 | card-vault | the card fields for a page that may not embed them |
| `token-unusable` | 422 | card-vault | internal: `reason` unknown, used, expired |
| `network-no-answer` | 504 | card-vault | internal: the outcome is unknown |
| `settlement-running` | 409 | reconciliation-service | `runId` |
| `card-network-unavailable` | 502 | reconciliation-service | also the `error` of a failed run, next to `payment-service-unavailable`, `interrupted` and `unexpected` |
| `discrepancy-reviewed` | 409 | reconciliation-service | |
| `discrepancy-closed` | 409 | reconciliation-service | |
| `webhook-endpoint-exists` | 409 | webhook-service | `endpointId` |
| `webhook-endpoint-limit` | 422 | webhook-service | 10 per merchant |
| `webhook-url-refused` | 422 | webhook-service | not a public http(s) address; the detail doesn't say which address it resolved to |
| `authorization-not-settling` | 409 | card-network | |
| `copperbell-unavailable` | 502 | demo-shop | an order couldn't be created |
| `order-not-payable` | 409 | demo-shop | it is processing or paid |

## Facts

What the backend says it did, for the "Behind the scenes" panel: `{key, text}`, in a `facts` list on the answer. The text
is ready to show; the UI may pick an icon by key. Never a card number, a key, a token or another merchant's data.

| Key | From, on | Text, for example |
|---|---|---|
| `recorded-first` | payment-service, attempt | "attempt recorded before the network was asked; no database connection held for 1,240 ms" (`updated_at − created_at`, settled by network only) |
| `idempotency-replayed` | payment-service, attempt | "answered from idempotency key: first used 12 s ago" |
| `no-answer` | payment-service, attempt | "no answer after 8 s: the network may or may not have charged"; once settled, without the seconds, which the row no longer has |
| `abandoned` | payment-service, attempt | "found abandoned after 60 s: the process that started this charge stopped" |
| `card-erased` | payment-service, attempt | "card number erased from the vault 3 ms after the answer" (the vault's `cardErasedAfterMs`) |
| `asking-network` | reconciliation-service, history | "no answer yet: asking the network at 14:03:22 (try 1 of 8)" |
| `network-answered` | reconciliation-service, history | "the network said approved, on try 1 of 8" |
| `history-lag` | reconciliation-service, history | "history arrived 180 ms after the commit" (the newest change) |
| `journal-posted` | reconciliation-service, history | "journal 812: +24.99 network receivable, −24.99 merchant payable, sum 0" |
| `delivery-retry` | webhook-service, delivery | "attempt 3 of 12 failed: 503; next at 14:03:40" |
| `stream-streaming` | payment-service, change stream | "change stream running: 0 bytes waiting" |
| `stream-behind` | payment-service, change stream | "change stream behind: connector down, 1.2 MB waiting" |

An attempt's facts are worked out from its row each time, so they are the same on `/v1` and `/api`.

## Discrepancies

One row per (reference, kind): seen again, it keeps its id and moves `lastSeenAt`. Before anything is called a
discrepancy, payment-service is asked for the charge (the stream may be behind).

| Kind | Ours / theirs | Closes when |
|---|---|---|
| `missing_at_network` | succeeded / null | a later file has the line: `found_in_a_later_file` |
| `amount_mismatch` | succeeded, 1300 / approved, 1250 | a later file has our amount: `agrees_now` |
| `unknown_reference` | null / approved | never by itself |
| `charged_but_failed` | failed / approved | never by itself |
| `settled_differently` | our status / the network's (from an inquiry) | never by itself |

A settlement line is posted to the ledger once per reference, with the amount it first had, discrepancy or not: that is
what leaves +0.50 open in J6. A run of date *D* covers payments created from *D* 00:00 minus the margin to the cutoff minus
the margin, and "no line" means no line in any stored file, not just this one. An open charge (pending or unknown) with
a line is settled succeeded; one without is reversed at the network first, then settled failed, `not_settled`.

## Names QA relies on

| Where | Names |
|---|---|
| Containers | `showcase-payment-system-<service>-1`: `payment-service`, `reconciliation-service`, `connect`, `kafka`, `postgres`, ... |
| Databases | `payments`, `vault`, `reconciliation`, `webhooks`, `cardnetwork`, `shop` |
| `payments` | `payment_intents`, `transactions` (the V1 migration) |
| `vault` | `cards`: `token`, `merchant_id`, `brand`, `last4`, `number_ciphertext`, `number_nonce`, `used_at`, `erased_at`, `reference`. Erased: both `number_*` are null |
| `reconciliation` | `history`, `journals`, `entries`, `inquiries`, `settlement_lines`, `settlement_runs`, `discrepancies` |
| `webhooks` | `endpoints`, `deliveries`, `delivery_attempts` |
| Redis keys | `copperbell:nonce:*`, `copperbell:session:*` |

## Rules for every service

- **Timeouts are deadlines of the whole call,** connection and body included (PLAN.md's table; the values are in each
  service's yaml). Spring's `JdkClientHttpRequestFactory` applies its read timeout that way; **`SimpleClientHttpRequestFactory` (the
  lesson's) doesn't**: against a body sent a byte at a time, 1 s ended the first after 1.05 s and let the second run all
  6.2 s. A deadline reached inside the body is a `RestClientException`, not a `ResourceAccessException`: treat both as no
  answer. No call is retried, except where the plan's table says so.
- **Waiting is bounded.** A service works on so many requests at once (`web/RequestLimit`) and a request waits 1 s for a
  database connection. Otherwise an outage fills the heap with waiting requests.
- **Errors** go through `web/ApiErrors`, refusals through `support/Refused` with a code from the table above.
- **Ids:** `m_`, `pi_`, `tx_`, `tok_`, `ord_` + 24 of `0-9A-Za-z`; `we_`, `evt_` + 24 hex digits; `whsec_` + 48. All random
  (SecureRandom) except `evt_`. Treat other services' ids as opaque.
- **JSON:** camelCase, times as ISO 8601 UTC, amounts as whole minor units, absent values as `null` rather than left out.
- **Keys at rest:** AES-GCM with a fresh 12-byte nonce per value, stored beside it; the key is 16 or 32 bytes in hex.
- **Background work** continues the `traceparent` stored with its row.

## Decided here

The plan left these open:

1. **Ten caller tokens,** one per link, instead of one per caller (reason under "Caller tokens").
2. **Service paths** `/dashboard` and `/operator` behind `/api`, so a service's rules can tell the two roles' paths from the
   signed API's.
3. **card-vault has no reversal endpoint.** The plan lists "authorize and reverse" for payment-service's token, but with
   the reverse-on-timeout policy dropped nothing would call it: reversals go from reconciliation-service to the network.
4. **CSRF tokens** on the dashboard's changes, on top of SameSite=Strict: every app on `localhost`, whatever its port, is the
   same site.
5. **A webhook endpoint's secret is shown once,** so registering its URL again is 409 (the lesson gave the secret
   back). The demo shop keeps its secret in its database; with none stored and the URL taken, it deletes that endpoint
   and registers again.
6. **The webhook headers** are `Copperbell-Signature` and `Copperbell-Event-Id`.
7. **A settlement run is 202** and goes on in the background: a full day could take longer than the gateway waits.
8. **Snapshot reads** make no webhooks (`events.md`).
9. **Unknown request fields are refused** everywhere, which is also what turns a plain `card` away.
10. **The encrypted card carries the vault's clock** (`issuedAt`), so a customer's wrong clock can't make a card too old.
11. **The connection between Connect and the rest:** one compose network per reason to talk (compose.yaml, "networks").
    card-vault has no way to the internet; webhook-service, the gateway and the shop have.
12. `m_other` gets a random secret key at seeding that nobody sees: it exists to be signed in as, not to call the API.

## Risk checks

Both on 2026-12-18, against real containers and a real browser.

**The change stream** (plan risk 1; Debezium 3.7.1, Kafka 4.4.0, Postgres 18.7, the config in `events.md`): passed.

| Question | Result |
|---|---|
| Registered by REST to streaming, with a saved position | 2.0 s (empty database, Connect already up) |
| An `UPDATE` in psql reaches the topic | yes, captured 1 to 42 ms after the commit |
| The password in Connect's REST API (config, tasks, status), its three topics, its log | 0 times; the placeholder only |
| Postgres restarted; Postgres killed and gone for 46 s | the task stays RUNNING, reads again 9 to 10 s and 5.5 s after Postgres answers, and misses nothing |
| One connector on the plugin path instead of 13 | 510 MiB in use instead of 579, and streaming 9.2 s after a start instead of 19.2 s. The path must name a folder that *holds* plugins: pointed at the connector's own folder, Connect finds no connector |

Debezium retried by itself each time, so a FAILED task was never seen from a Postgres outage. The background loop still
restarts one (gap 6): other causes exist.

**The card fields across two origins** (plan risk 3; the real `card.html` and `card.js` at `http://localhost:31100` inside a
page at `http://127.0.0.1:31140`, Chromium through Playwright 1.66): passed, 5 of 5. It is kept as `qa/card-frame/` and
runs without the app.

| Question | Result |
|---|---|
| WebCrypto in the frame | there: a secure context on plain http |
| The card becomes a token | yes, under the strict CSP with no violation; the number was in no message and no request to the shop |
| `frame-ancestors` | the same page under another origin (`http://localhost:31140`) gets no fields |
| Messages | another origin's `tokenize` gets no answer, and its forged token is ignored by a page that checks origin and source |
| The dashboard's cookie | is sent to a shop on `localhost:31140`, and not to `127.0.0.1:31140`: the plan's reason for that address holds |
