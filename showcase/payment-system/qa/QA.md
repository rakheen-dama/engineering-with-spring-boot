# QA summary: payment-system (Copperbell)

## Kubernetes: k3d, 2026-12-20

**Run:** 2026-12-20, 10:38–11:20 UTC, on the k3d cluster `showcase`, by the agent that wrote the charts, observer pass
included. Another agent reviewed the charts by reading; nobody else has run them. App code as merged in #69, images rebuilt. Reports (local, not committed):
`qa/reports/2026-12-20-k3d/` (first run, exploratory scripts) and `2026-12-20-k3d-final/` (the final charts).

**8 of 8 journeys pass on the final charts (5.5 min, no retries), after a reset and an install from empty.** In the first run J8
failed, because of the QA helper (k1). No payment was charged twice in any run, and the books agreed after each.

| | Final run | Key numbers |
|---|---|---|
| J1 | ✅ 48.7 s | |
| J2 | ✅ 34.7 s | 13 pods' logs, six databases on two servers |
| J3 | ✅ 1.5 s | |
| J4 | ✅ 50.4 s | |
| J5 | ✅ 1.5 min | killed 776 ms after Pay, ready 10.7 s after the start, succeeded 73 s after Pay |
| J6 | ✅ 53.7 s | |
| J7 | ✅ 23.9 s | payment-service ready after 6.7 s, caught up 9 s after Connect's start |
| J8 | ✅ 26.2 s | |

| Also on k3d | |
|---|---|
| `races`, `kills`, `access`, `signout`, 11 UI checks | pass (`access` after k3) |
| Every service on two pods: `races`, `signout`, and one pod of each pair killed at 10 customers/s | pass. Two runs: 1,216 of 1,219 and 1,247 of 1,247 paid, median 0.2 and 0.3 s; the 3 others were told "failed" and not charged |
| NetworkPolicies, 81 connections from inside the pods | all as intended |
| Valkey frozen for 60 s at 20 customers/s | one run each: 2,267 of 2,533 paid with a CPU limit, 2,963 of 2,963 without (k2) |
| 25 secret values searched in every log and in Connect's API | none found |
| **Not run on k3d** | `cards.mjs` (J2 covers its core), Postgres and Kafka outages under load, a database failover |

**Findings**

| | |
|---|---|
| k0. Connect never started the change stream, so payment-service never got ready | fixed: CloudNativePG lets only the owner connect; the data chart now grants it to `payments_cdc` |
| k1. J8: no error on the dashboard after reconciliation-service was stopped | the helper: `kubectl scale` returns before the pod has ended, `docker stop` after. It now waits for the pod to go, here and in `templates/qa`. The journey is unchanged |
| k2. Slow recovery from the frozen cache, 266 customers not paid in the end (and not charged) | fixed: no CPU limits. Throttled periods went from 18-26% to none. Some calls are still refused for about 40 s (compose: 8 s); cause of the rest not looked into |
| k3. `//demo/requests` answered 401 instead of 404: Envoy merged the slashes | fixed in the shared Gateway's policy: paths arrive as they were sent |
| k4. The cluster's Jaeger was OOM-killed twice under load | fixed: the newest 5,000 traces, as on compose; J4 repeated after it |
| k5. `k3d.sh down` returned while volumes were still being deleted | fixed: it waits. Down and up twice in a row: healthy both times (123 and 104 s), the slot streaming, nothing left after |
| k6, minor. The gateway logs "Failure in @ExceptionHandler" when a session ends under other requests of it (106 lines in `signout`) | open, and on compose too (35 lines in its first run). Callers get the right 401 |

**After an independent review of the charts** (by reading; one round of fixes), and all eight journeys again on the changed
chart (8 of 8, 6.8 min, `2026-12-20-k3d-after-review/`):

| | |
|---|---|
| r1. webhook-service accepts an endpoint on any port, but could reach 80 and 443 only | fixed: any port, public addresses only; port 853 added to the network checks |
| r2. Nothing could scrape the metrics | fixed: `networkPolicy.metrics` |
| r3. `up --replace` uninstalled another app's Kafka before its topics, which can leave them stuck | fixed in `k3d.sh` of all three apps and in `templates/run.sh`: the other app's own `k3d.sh down` is called. Tried with contention, both ways, and between compose and k3d |
| r4. Calls lost while pods are replaced | better, not gone: 4 of about 4,800 calls got a 502 with a 5 s delay before shutdown, 8 of about 4,900 without (`k3d-rollout.mjs`, one run each) |
| r5. Two pods of a service could share a node | fixed: they prefer different nodes and zones. Not testable on one node |
| r6. A misspelt `QA_ENV` ran against compose | fixed: refused |

**After the review of the pull request:** the first two-pod run (378 of 378 paid) proved less than it said. The script waited for each
killed pod in a way that stopped its own customers, so nobody paid during the recoveries. Corrected, it gave the figures above
(`2026-12-20-k3d-pr-review/`), and `kills` and J3 were repeated with the changed helpers. A run in between isn't counted: all 1,114
customers were paid, but the script didn't wait for each pod to be back.

The helpers that compose shares were changed, so J2, J5, J7, J8 and `races` were repeated there: all pass.

## Redis freeze and lost answers: local, 2026-12-18

A check of the gateway's one connection to Redis, which carries everyone's sessions, nonces and sign-in counts, after the
same client (Lettuce) had mixed up answers in another showcase app. Redis stood still (`docker pause`) while 200 signed-in
users asked who they were, at most 300 at once; every answer was compared with the cookie that had asked.

| The gateway's image, compose's settings (10 MB of direct memory, Paketo's default) | Before | After |
|---|---|---|
| Frozen for 60 s | **the process died after about 30 s, its heap full**: each question to Redis holds on to its request until it is answered, and 300 more a second were kept | lives; 132,593 honest 503s; everyone served again within 3 s |
| Frozen for 10 s; or every connection cut three times a second for 20 s | nobody got another's session | not repeated |
| 250 strangers sending 7 KB session cookies, 20 freezes | direct memory full at 10 MB; nobody got another's session: the client closed the connection each time | peak 7.4 MB of 32 (5 freezes of 12 s) |

**Shown with squeezed or faked memory only.** With its limit squeezed to 2 MB, the gateway gave 4,123 answers with **somebody
else's session**: the client had no memory to read an answer into, dropped it, said so at DEBUG only and kept the connection,
so every later answer went to the wrong question. Spring Session doesn't notice: it puts the id that was asked for on whatever
comes back. After the fix, also with 2 MB: none. With five answers made to go missing (`SwappedAnswersTest`, 4 s), 4,645
captured requests were accepted a second time and a guesser got 538 tries instead of 10; now none and 10. With the real
limit it never happened in any run, which doesn't prove that it can't.

**The fix.**
- At most 400 questions wait for Redis; one more is refused at once (`RedisClient`, `FrozenRedisTest`).
- A connection on which an answer wasn't read, or anything else failed, is closed, and what is still open is asked again on a
  new one (`LostAnswers`).
- 32 MB of direct memory instead of 10.

**The full app:** after `run.sh reset` and `up`, **8 of 8 journeys pass (5.5 min)**. Then Redis frozen for 60 s at 20 customers
a second (`RATE=20 node exploratory/outage.mjs redis 60 pause`), with the fix and with the gateway's image from before it:

| | Before | After |
|---|---|---|
| The gateway | answers slower and slower, up to 17 s, from 44 s into the freeze; silent after 51 s; `OutOfMemoryError`; after 61 s Docker started it again | lives, no restart |
| Calls that broke off without an answer | 2,184 of merchants and the dashboard | none: each call during the freeze was a 503, after 1.2 s at the most |
| Every service UP after Redis was back | 7.3 s | at once |
| Customers paid in the end, once each | 1,665 of 1,665 | 1,529 of 1,529 |
| gateway, memory at the start / peak, of 512 MiB | 290 / 430 | 311 / 415 |

In both, all the waiting customers came back at once: for some 8 s the services answered a part of them with 503 `busy` or
`database-unavailable`, and 80 charges of the second run were `unknown` until the inquiries settled them. The audit of every
payment found nothing wrong. A dashboard page that was reloaded during the freeze keeps its 503
until its "Try again" is pressed.

Memory after the journeys: 2.85 GiB. The gateway's limits add up to 425 of its 512 MB: heap 192, metaspace 128, code cache 48,
50 thread stacks 25, direct memory 32.

Nothing of this has been tried with TLS to Redis.

**CSRF, checked at the same time: no change got through.** Every changing method on every `/api` path, read from the running
gateway, is a 403 without the token and forwards nothing (`EveryChangeNeedsTheCsrfTokenTest`). In a real Chromium, a page on
another port of `localhost` got nothing through with three kinds of form and four of `fetch`. What another app on `localhost`
can do is in the README's known limits.

## Review round: local, after CodeRabbit and the security check

**Run:** 2026-12-18, local (Docker Compose), by the integrator, on commit `9bb824f` plus the fixes below, after `run.sh reset`
and `up`. Report: `qa/reports/2026-12-18-review/` (local, not committed). **8 of 8 journeys
pass (5.1 min)**, and so do `access`, `signout`, `races`, `cards` and the 11 UI checks.

| Finding | |
|---|---|
| demo-shop: `/%64emo/requests` answered 200 without a caller token, as did every other way to encode the controls' addresses and the API docs | fixed: every service decides its rules on the decoded path, as Spring finds the handler. The other five refused such a path already, since a path without a rule is nobody's. New checks in `access.mjs` |
| card-vault: any path under `/internal/` took a place kept for charges | fixed: the one charge path |
| gateway: each made-up address of a screen stayed in a cache without a bound | fixed: not cached |
| reconciliation: a charge whose line came with yesterday's file, read by today's run, wasn't compared: failed here, or another amount, went unreported | fixed: compared like any other |
| demo-shop: a late failure of one attempt could decline the next, begun in the same second | fixed: it decides neither, and the shop asks |
| gateway: a sign-out that Redis refused took the cookie and left the session | fixed: the session is deleted first, so it can be tried again |
| card fields: a request that never ended left the checkout without an answer | fixed: an error after 20 s |
| Tests that would hang rather than fail | fixed: bounded waits, releases in `finally`, a deadline that runs while the browser script does |
| card-vault: fractions of an amount cut off | not so: 400 before the token is spent; now with a test |

## Run 2: local, after the fix round

**Run:** 2026-12-18, local (Docker Compose), by the integrator, on commit `35abf46` plus the fixes below, each time after
`run.sh reset` and `up`. **8 of 8 journeys pass; every exploratory script passes.** Reports:
`qa/reports/2026-12-18-round2/` and `2026-12-18-round2b/` (local, not committed).

| | Final run | Key numbers |
|---|---|---|
| J1 | ✅ 36.2 s | |
| J2 | ✅ 32.8 s | |
| J3 | ✅ 1.0 s | |
| J4 | ✅ 48.5 s | |
| J5 | ✅ 1.6 min | killed 374 ms after Pay, ready 3.8 s after the start, succeeded 75 s after Pay |
| J6 | ✅ 52.7 s | |
| J7 | ✅ 19.0 s | payment-service ready after 3.8 s, caught up 7 s after Connect's start |
| J8 | ✅ 20.1 s | |

`races`, `kills`, `cards`, `access` and the 11 UI checks ran once, before one last fix in the gateway (the second half of
m1); the journeys, `signout` and the 20/s Postgres outage were repeated after it. Memory after the journeys: 2.91 GiB, no
container above 67% of its limit.

### M1, fixed

**The cause.** Nothing limited how many requests a service worked on, and each waited up to 5 s for a database connection.
Class histograms of payment-service during the outage show the unfinished requests, about 0.15 MB of live heap each: 97
after 6 s, 361 after 24 s. Then the gateway's 30 s copy of the shop's key ran out, and every request looked the key up
again: it gave up after 500 ms and asked once more, while payment-service went on waiting for the abandoned ones. In 10 s
the requests went from 315 to 1,270 and the live heap from 86 to 218 MB of 224. The next one was an `OutOfMemoryError`.

**The fix.**
- Every service works on so many requests at once (`web/RequestLimit`: gateway 300, payment-service and the network 256, the
  others 128; card-vault has 256 more places for charges). One more is a 503 `busy` with Retry-After, before its body is read
  or anything is written down.
- A request waits 1 s for a database connection instead of 5 s.
- The gateway asks for a key once at a time, however many requests need it.
- A name that didn't resolve is looked up again after 1 s instead of Java's 10. While Postgres was down its name was gone,
  and each service found it again at another moment, so recorded charges failed further down: 395 of 1,219 customers in
  the first try of this fix.
- `restart: on-failure` on every container. Docker leaves one alone that was ended by `docker kill` or `docker stop`
  (checked), so the journeys still decide when it comes back.

| Postgres gone for 35 s | 20/s before | 20/s after (two runs) | 5/s after |
|---|---|---|---|
| Processes that died | payment-service, Jaeger | none | none |
| Every service UP after Postgres was back | never (a person had to start it) | 2.5 and 4.6 s | 1.9 s |
| Customers paid in the end | 96 of 3,148 | 1,093 of 1,093; 1,132 of 1,135 | 277 of 277 |
| payment-service, memory at the start / peak | 244 / 421 MiB of 448, then dead | 277 / 319, 260 / 350 of 512 | 270 / 277 of 512 |
| gateway | 277 / 415 of 448 | 336 / 372, 301 / 411 of 512 | 302 / 335 of 512 |
| Jaeger | 19 / 384 of 384, then dead | 251 / 268, 63 / 170 of 384 | 143 / 174 of 384 |

The 3 others of the second run weren't charged: the inquiry found nothing at the network, and they may pay again.

At 20/s with Redis gone for 35 s, 1,074 of 1,074 customers were paid, and with Kafka gone 972 of 972 (nobody noticed).

### The others

| | |
|---|---|
| m1 sign-out with requests under way | fixed: half a session is none, and an answer that has gone out stays whole |
| m2 500 at the edge of an outage | fixed: a rollback that failed because the connection broke is a 503 |
| m3 "couldn't read the card" | fixed: "Copperbell can't take cards right now. Try again in a moment." |
| m4 Jaeger's memory | fixed: the newest 5,000 traces |
| m5 5xx without error status | fixed in every service of Copperbell's; the stand-in's deliberate 504 stays unmarked |
| m6 traces of the Redis probe | fixed |
| m7 webhook exemption | fixed: `host:port` |
| m8 a card number in an address | fixed: 400 at the gateway, masked in its trace |
| m9 a stack trace at every poll | fixed: one line when the database goes, one when it is back |

The load script read a payment's `attempts`, which the API calls `transactions`, so it never saw an unknown charge settle;
corrected.

## Run 1: local, the first run

**Run:** 2026-12-18, local (Docker Compose), 07:42:37–08:24:28 UTC, after `run.sh reset` and `up --no-build` (images newer
than the sources), commit `35abf46`. QA agent and observer in one. The report folder `qa/reports/2026-12-18-0742-local/`
(logs, stats, videos, screenshots, every script's output) is local and not committed.

**8 of 8 journeys pass (5.1 min, no retries). No blocker, 1 major finding, 9 minor.** No payment was charged twice, and the
ledger was right after every failure: 2,109 payments and 1,863 approvals, each compared with the card network's records.

### Journeys (07:42:43–07:47:50 UTC, nothing else running)

| | Result | Key numbers |
|---|---|---|
| J1 a customer pays, the shop hears | ✅ | 37.5 s, the shop's 20 s outage included |
| J2 the card number goes nowhere | ✅ | 33.0 s |
| J3 the same request, twice | ✅ | 1.2 s |
| J4 the network's answer is lost | ✅ | 47.3 s |
| J5 payment-service killed mid-charge | ✅ | killed 347 ms after Pay, ready 3.8 s after the start, succeeded 76 s after Pay |
| J6 the settlement file disagrees | ✅ | 52.7 s |
| J7 the change stream is down | ✅ | payment-service ready after 3.7 s; histories caught up 8 s after Connect's start |
| J8 every change delivered twice | ✅ | 19.7 s |

### Findings

**Major**

- **M1. With Postgres away for 35 s and 20 new customers a second, payment-service runs out of heap, exits, and stays
  down.** 2 of 2 runs, the second on a freshly started app with customers who honour `Retry-After` and back off from 1 to
  10 s. Postgres was killed at 08:15:49; payment-service ended at 08:16:21 (`Terminating due to java.lang.OutOfMemoryError:
  Java heap space`, exit 3), while it was refusing about 70 requests a second. Postgres was back three seconds later, but
  payments stayed down until somebody ran `docker start` at 08:21; no container has a restart policy. In the first run, whose
  customers retried every second, the gateway died the same way 27 s after payment-service, and again 24 s after it was
  started by hand. The plan expects "a few dozen payments per second". At 5 customers a second the app came through three
  such outages and one with Postgres frozen, but payment-service went from 276 to 434 of 448 MiB in the first and stayed
  between 425 and 444. Seen, not proven as the cause: each request waits up to 5 s for a connection on a virtual thread,
  and neither service states a limit on requests at once. Nothing was charged twice or lost. Reproduce:
  `RATE=20 node exploratory/outage.mjs postgres 35`.

**Minor**

- m1. A dashboard session that ends while another request of it is under way: 500s without a code or dropped connections,
  ERROR lines with stack traces, and half a session left in Redis for 8 hours (only `lastAccessedTime`), whose cookie then
  gets 500 instead of 401. A browser isn't stuck, because signing out clears its cookie (`ui.spec.ts`, "signing out
  while…"). Reproduce: `node exploratory/signout.mjs`.
- m2. Postgres killed in the middle of a request: 1 or 2 answers per outage are 500 `unexpected` (the rollback failed too)
  instead of 503 `database-unavailable`. The same request sent again works.
- m3. With Postgres down the card fields say "Copperbell couldn't read the card. Try again.", which blames the card.
- m4. Jaeger has no limit on the traces it keeps: under the 20/s outage it was OOM-killed at 384 MiB, twice. Payments don't
  need it, but the traces of the incident are gone and every service logs export errors.
- m5. Server spans answering 502, 503 or 504 have no error status in the gateway and card-vault, so a search for errors
  finds only the client span beside them.
- m6. The Redis health check makes one-span traces (`info`, 134 in 20 min).
- m7. `WEBHOOKS_ALLOWED_HOSTS` exempts every port of the host, for every merchant: a second merchant registered
  `http://demo-shop:31156/actuator/env` (the shop's management port) and read in its delivery log that it answers 404.
  Only the local setup has an exempted host.
- m8. A card number that a merchant wrongly puts in a URL path (`/v1/payment-intents/<number>`) is in the traces of the gateway
  and payment-service. No log, database or topic has it.
- m9. Scheduled jobs of reconciliation-service log ERROR with a stack trace at every poll while Postgres is away;
  payment-service and webhook-service log a WARN for the same.

### What held

- **Races** (`races.mjs`): 20 charges of one payment at once (a key each, one key, none), one token for ten payments, the
  same key at two merchants, another merchant's token, 30 payments canceled and charged at once, and 12 lost answers with
  nine settlement runs started while the inquiries fell due: never a second approval.
- **Kills** (`kills.mjs`): payment-service, card-vault, card-network and the gateway with 8 to 13 charges under way, the same
  key sent until the end: 1 approval for every `succeeded`, 0 for every `failed`. reconciliation-service killed while its
  verdicts were on their way: all six settled 8 s later.
- **Outages at 5 customers/s** (`outage.mjs`, 35 s each): Postgres killed or frozen, Redis, Kafka: every customer ended
  `succeeded`, and nobody had to repair anything. The dashboard names the cause. With Kafka down, payments didn't notice,
  and the panel said the change stream was down after 13 s. After Redis everybody signs in again (a stated limit).
- **Card data** (`cards.mjs`): 25 fresh numbers in malformed, oversized, chunked and misplaced requests and in five failure
  paths, searched in every log, database, topic, Redis and trace: only m8. No used card kept its number.
- **Access** (`access.mjs`): another merchant's payments, histories, deliveries, endpoints and cursors; both roles' and both
  logins' paths; forged `X-Merchant-Id`, `X-User` and a real caller token from outside; one captured charge sent 10 times
  at once; 27 odd paths; 29 webhook addresses, with names that resolve inwards: only m7.
- **UI** (`ui.spec.ts`): double click on Pay, reload and back mid-payment, two charges of one order, another user in a
  second tab, an expired session (which then goes on where it was), a canceled order, keyboard only, dark theme.
- **Secrets:** none of the 26 in `.env` is in a log, trace, change topic or open endpoint. Published ports are on
  127.0.0.1 only.

### Observer

Apart from M1, m1, m2 and m9, the ERROR lines are failed span exports after Jaeger died. WARNs match the kills and
outages. No container restarted by itself. OOM kills: Jaeger only (m4). No span of a 2xx answer carries an error.

**Memory peaks** (MiB; during the journeys / the whole run, of the limit): payment-service 254 / 448 of 448, gateway 296 /
439 of 448, card-vault 214 / 296 of 384, reconciliation-service 261 / 278 of 384, webhook-service 261 / 278 of 384,
card-network 202 / 222 of 352, demo-shop 215 / 242 of 352, connect 584 / 678 of 1024, Kafka 480 / 522 of 768, Postgres 149 / 168
of 512, Redis 12 / 13 of 64, Jaeger 48 / 384 of 384. Highest sum at one moment: 2,887 in the journeys, 3,735 in the run.

### Not checked

k3d; a webhook endpoint that redirects (read in the code: redirects are off); a card-vault database of its own; a change
stream down for so long that the slot is lost; the nightly run and a change of day; Redis and Kafka outages at 20/s;
Safari, Firefox, small screens and screen readers.

The scripts run from `qa/`: `node exploratory/<name>.mjs`, `npx playwright test -c exploratory`. `signout.mjs`, `access.mjs`
(m7), `cards.mjs` (m8) and the 20/s outage fail until their findings are fixed.
