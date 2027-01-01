# QA summary: digital-wallet (Pennywell)

## Run 3: k3d, independent review and run

**Run:** 2027-01-01, 14:16 to 14:24 UTC, k3d cluster `showcase`, commit `745b9b47`, with the images of 13:49 to 13:51 UTC (no product code has changed since). By an agent that built none of it.
Everything is in `qa/reports/2027-01-01-1616-k3d/` (local, not committed): the journeys' report and videos, `screens/`, `prom/` and `logs/`, with the output of every check below.

**5 of 5 journeys pass in one run (2.9 min, no retries); J5, J6 and J7 are skipped on k3d by decision. No blocker, 1 major finding, 3 minor, all four in `deploy/DEPLOYMENT.md`.** They are about production, which was never installed.

| | Result | Key numbers |
|---|---|---|
| J1 | ✅ 22.2 s | |
| J2 | ✅ 41.6 s | 200 payments back and forth in 2.9 s, none sent again |
| J3 | ✅ 12.1 s | |
| J4 | ✅ 34.4 s | `unconfirmed` after 5.6 s, `paid` 4 s after the bank was back |
| J8 | ✅ 1.1 min | credited by lookup after 32 s |

The books after each: nothing out of balance, nothing unexplained.

### Findings

*After the review of #94 the runbook closes and stops services with `kubectl scale`: M1's file `closed.yaml` is gone. Opening again with it would have left the gateway at 0 pods even with the right image, because of its HPA (seen with a stand-in Deployment on k3d). All four are corrected in `DEPLOYMENT.md`, and the three that are true there too in `../../scaling-reads/deploy/DEPLOYMENT.md`.*

- **M1 (major). The runbook's "Close Pennywell" puts every service on an image that doesn't exist, and "to open again" leaves the gateway unable to start.** `DEPLOYMENT.md:255`. *Deploy* gives the image's tag with `--set image.tag=<GIT_SHA>`; the
  command to close doesn't, so the tag is the placeholder in `values-production.yaml:28`. Rendered with the values file and `closed.yaml`: `image: …/pennywell/wallet-service:<GIT_SHA>` for all four, which isn't a valid image name. Closing: the gateway goes to 0, the
  others' old pods stay, and `--wait` ends with an error. Opening the same way: no old gateway pod is left, and the new ones can't start. *Restore Postgres* (258) builds on it, and *Change the number of pods* (252) has the same gap.
  Found by rendering, not tried on a cluster. Fix: the running tag in each of these commands (`--set image.tag=<GIT_SHA>`).
- **m1 (minor). On RDS the first step before an install stops with an error.** `DEPLOYMENT.md:249` says to run the statements of `postgres/init.sh`. They were written for a superuser, which RDS' master user isn't. Tried on this run's Postgres 18.7, with a role that may only create roles and databases:
  `CREATE DATABASE … OWNER …` → `ERROR: must be able to SET ROLE`. After `GRANT <owner> TO <master>` it works. Fix: say so there.
- **m2 (minor). Two things that EKS doesn't do by itself aren't mentioned.** Its network plugin enforces NetworkPolicies only once `enableNetworkPolicy` is set ([AWS](https://docs.aws.amazon.com/eks/latest/userguide/cni-network-policy-configure.html)): until then "closed otherwise" (line 50) isn't true, and nothing says so.
  The Metrics Server [isn't installed](https://docs.aws.amazon.com/eks/latest/userguide/metrics-server.html), and without it the HPAs never add a pod. Fix: both in "Before the first install".
- **m3 (minor). "Takes 256 a pod" (line 175) isn't true of notification-service,** which takes 128 (`api.max-concurrent-requests`). Four gateway pods may send it 480, and two of its pods take 256; the rest hear `busy`, so the bell fails. Payments don't pass it. `values.yaml` has it right. Fix: name the two services.

### What held

- **Fresh install:** `k3d.sh reset`, then `up --no-build` in 98 s. Every pod ready, no restart during the whole run.
- **Charts:** `helm lint`; `kubeconform -strict` for Kubernetes 1.36: 22 resources with the local values, 24 with production's, 19 in the data chart, all valid.
- **Network policies:** 98 connections tried, 0 wrong.
- **`keys.mjs` through the Gateway:** all checks passed, and so did its audit of the tables: 342 movements, all in balance; 17 top-ups and 16 cash-outs agree with the network, and one top-up waits for a person, as J8 wants it.
- **The page,** light and dark, five screens each: as it should be; no error in the console.
- **`helm upgrade`** (every service's configuration) in 24 s, **rollback** in 18 s; the books were right after both.
- **The alerts' metrics and labels** are on the running app, the counter of refused requests from the start.
- **Logs:** none of the 34 secret values is in any log. The one ERROR of the app is J8's wrong charge. Twice wallet-service said `busy` while `keys.mjs` sent copies at once: all 20 connections were taken for a second. CloudNativePG logged one conflict while it created a database, and tried again.
  Events: only probes of pods that were starting or stopping.
- **Memory right after the journeys:** 2.1 GiB in the namespace (gateway 244 MiB, wallet 255, funding 238, notification 245, stand-in 232, Postgres 209, Kafka 571 and 145); the node 4.9 GiB.
- **`k3d.sh down`** in 12 s: no pod, volume, Secret, topic or release left. The empty namespace was deleted afterwards.
- **`qa/` against the commit before:** no journey and no limit changed; on compose nothing is skipped. The 8 support checks and the type check pass.

### Not tried

Kills, freezes, load, two pods of anything and a failover: outside k3d's scope, by the user's decision. The production values: rendered only. `k3d.sh up` over an install, `--replace`, and a failure in the middle: read, not run. Rotating secrets and the alert rules under `promtool`: the builder's results, not repeated.

## Run 2: local, after the fix round

**Run:** 2026-12-18, local (Docker Compose), by the integrator, on commit `bf99bb1` plus the fixes below. Two parts, each after
`run.sh reset` and `up`: first the journeys and every exploratory script, one after another; then, after a last fix to the
page (the rest of m2), the journeys, `ui.spec.ts` and `keys.mjs` again. Reports: `qa/reports/2026-12-18-fixround/` and
`2026-12-18-fixround-final/` (local, not committed). **8 of 8 journeys pass both times (4.1 min), and every exploratory script
passes.**

| | Final run | Key numbers |
|---|---|---|
| J1 | ✅ 21.6 s | |
| J2 | ✅ 34.8 s | 200 payments back and forth in 1.7 s, no deadlock |
| J3 | ✅ 11.7 s | |
| J4 | ✅ 34.7 s | `unconfirmed` after 5.5 s, `paid` 4 s after the bank was back |
| J5 | ✅ 14.3 s | killed 558 ms after the button, ready 4.2 s and `paid` 5 s after the start |
| J6 | ✅ 34.2 s | ready after 4.6 s; 7,792 payments, each made once, 3 heard that they had been paid |
| J7 | ✅ 31.0 s | everybody told 20 s after Kafka's start |
| J8 | ✅ 60 s | credited by lookup after 32 s |

| Script | |
|---|---|
| `mischief` (all parts) | passes. **B1:** both payouts that were sent back unheard were `returned` 64 s after funding-service was back, with nobody pressing anything |
| `twice 30` | passes. **M1:** wallet-service frozen 60 times, 720 cash-outs and top-ups: 600 `paid`, 120 `credited`, none waits for a person, and the books agree |
| `outage postgres 35` | 1,434 of 1,434 people all the way through; nobody died; every refusal a 503; every service ready 5.8 s after Postgres |
| `rush` | 19,027 payments, 1,266 a second; the outbox empty 0.1 s and everybody told 5.0 s after the last answer |
| `access`, `races`, `smoke`, `keys`, `ui.spec.ts` | pass. `keys.mjs` now expects two keys on one request, and half a character, to be refused |

**The logs of the first part** (journeys, rush, outage, `mischief`'s 12 kills and its freezes, the 60 stalls of `twice`): no user id, and no stack trace about a
broken transaction (m4). New and left alone: twice the stand-in logged an error because it wanted to take back an answer it had
already sent, to a caller that had gone in the middle of its request.

Memory after the journeys: 1.85 GiB. Highest in the first part (MiB): wallet-service 396 of 512, funding-service 367 of 448,
gateway 382 of 448, notification-service 263 of 384, outside-world 275 of 384, Kafka 425 of 768, Postgres 271 of 512, Jaeger 167
of 384.

**One thing without an explanation.** In one of the module builds 9 of the gateway's 223 tests stalled for exactly 10 or 30 s,
and 8 of them failed (a connection closed, or a read timed out, without an answer). The other modules' tests ran beside
it without a stall. Three runs of the gateway's tests alone and the same parallel build again didn't repeat it, and neither did
any run of the app.

### What was fixed

B1, M1, the finished movements, the cash-out without a hold, the crowd's last look, the storage, the left form, half an
answer and the long name have tests that were seen to fail before the fix. The others have tests written with the fix, or
none where it says so; m1 and m2 also had QA's failing checks in `ui.spec.ts`.

| Finding | |
|---|---|
| **B1** a payout sent back unheard is missed for good | fixed: the comparison of the books (a minute after a start, every 10 minutes, and *Check now*) has every unexplained top-up or cash-out asked about once more, and the worker books what the network answers. A difference that stays isn't asked about again until the network says something else. `BooksTest` |
| **M1** a paid cash-out ends with a person after a stall | fixed twice. In the wallet, the insert names no constraint any more, so a copy that meets `one_outcome` before the key gets the first one's answer; the other outcome is still refused. Eight copies at once, 25 rounds, for every kind, on real Postgres: `TwinsTest` (each kind with a step index failed before). In funding-service, `movement-recorded` is looked into before it is believed: `RecordedTest` |
| m1 a name can turn the handle around | fixed: such characters are refused in every text, and names are isolated on the page |
| m2 a long name sticks out on a phone | fixed: the payment's heading, its details and its entries break it |
| m3 user ids in traces | fixed: cut out of every span of wallet-service and funding-service |
| m4 stack traces when Postgres breaks off | fixed by log levels, without a test: the one line about what failed stays |
| m5 two `Idempotency-Key` headers | fixed: 400 at the gateway |
| m6 half a character | fixed: 400 |
| m7 500s in the gateway's first moment | fixed: 503 `busy` until it can forward |

From the reviews, fixed as well: a finished movement takes no more entries, not even a set that cancels out (`WallsTest`,
migration V3); a cash-out without a hold no longer counts as money on hold; a browser that blocks storage or has none left;
an account opened after its form was left; a crowd's run whose last look at the ledger failed; callers that share a token;
codes and column names under a Turkish locale; an empty cursor; the body limit through `getReader()`; the crowd's preparation
deadline (no test of its own); half an answer in the request log; the stand-in's graceful shutdown (no test of its own); funding-service and the gateway's management
port are out of the stand-in's reach; three tests that could hang, count twice or depend on timing.

Not changed: rules on the context path (none is configured, and the services are reached by their own address only).

## Run 1: local, the first run

**Run:** 2026-12-18, local (Docker Compose), 11:35:45–12:28 UTC, after `run.sh reset` and `up --no-build` (images newer than the
sources), commit `bf99bb1`. QA agent and observer in one. The report folder `qa/reports/2026-12-18-1135-local/` (logs, stats,
videos, screenshots, every script's output) is local and not committed.

**8 of 8 journeys pass (4.1 min, no retries). 1 blocker, 1 major finding, 7 minor.** The ledger added up after every failure,
and nobody was charged, credited or paid twice: 58,660 movements, 5,866 charges and 5,884 payouts (counted at 12:25), each
compared with the network's records. The blocker is money that the bank sent back and the person never gets; the major one, a
cash-out that went well and waits for a person for ever.

### Journeys (11:35:45–11:39:52 UTC, nothing else running)

| | Result | Key numbers |
|---|---|---|
| J1 money in, across and out | ✅ | 23.1 s |
| J2 two people at the same moment | ✅ | 35.3 s; 200 payments back and forth in 1.9 s, no deadlock |
| J3 the same request, twice | ✅ | 11.0 s |
| J4 the bank goes quiet | ✅ | `unconfirmed` after 5.5 s, `paid` 5 s after the bank was back |
| J5 funding-service killed mid-cash-out | ✅ | killed 565 ms after the button, ready 4.2 s and `paid` 5 s after the start |
| J6 wallet-service killed in the rush | ✅ | ready after 5.1 s; 5,434 payments, 200 calls sent again, 3 heard that they had been paid |
| J7 nobody is listening | ✅ | everybody told 21 s after Kafka's start |
| J8 the network gets it wrong | ✅ | credited by lookup after 32 s |

The books at the end of each: 0 out of balance, 0 differing, total 0, on hold = open cash-outs, unexplained 0.

### Findings

**Blocker**

- **B1. A payout that the bank sends back is missed for good when its event doesn't arrive, and the person's money stays
  gone.** Once a cash-out is `paid`, only an event makes Pennywell ask again (`Requests.rest` takes it off the worker's list).
  The network tries an event 8 times, for 60 s. Two cash-outs, both sent back by the bank: one while the network was quiet,
  one while funding-service was stopped (11:43:26; the event was `given_up` at 11:44:26). 100 s after everything was healthy
  both still said `paid`, "Your bank has 12.00", and 23.00 was missing from the balance. *Send lost events now* brought
  the first back; nothing on any screen brings back the second. "Check now" sees it (unexplained 23.00, each named: there 0,
  booked 11.00 and 12.00), but does nothing about it, and Books has no button. One more question is enough: any signed event
  about that cash-out made it `returned` within 2 s. ORIGIN.md says that such a payout "is booked back by itself", and Known
  limits doesn't mention the case. A minute without funding-service at the wrong moment is all it takes.
  Reproduce: `node exploratory/mischief.mjs returns` (4 min).

**Major**

- **M1. After the wallet stalls for more than 8 s, a cash-out that was paid can end as `needs_person`, for good, and the books
  never agree again.** funding-service gives the wallet 8 s and then asks a second time under the same key. When the wallet
  goes on, both are there. `INSERT … ON CONFLICT ON CONSTRAINT one_movement_per_key DO NOTHING` (`Movements.claim`) allows for a
  twin on that one constraint only: when the two insert at the same moment, the later one runs into `one_outcome` instead, the
  wallet answers 409 `movement-recorded`, and funding-service takes that for a final no. Seen 3 times (12:14:12, 12:21–12:25:
  `co_3QkoJ1L0RpYLo8tMnLNw3szX`, `co_1hFc2tStf8DAjUDvexFMdcCW`, `co_JRAZAQNHgqj1P7BmMlQbJBI1`; the first in trace
  `c657ee0ae20d9389aebb2fde4634fb9d`), each time with wallet-service frozen for 12 s. The network had paid, the ledger had
  booked it, and the bell said "has been paid to your bank", while the page says "20.00 stays on hold until a person has
  found out what happened", with 0.00 on hold. Books: unexplained 20.00 each, on hold 0.00 against 20.00. Nothing asks again
  (`next_check_at` is empty), and no button mends it.
  The same shape of index guards holds, top-ups and returns. Postgres refused one hold on `one_hold` too (12:25:10), but that
  answer had nobody left to read it. Had it been read, the money would stay on hold without a payout; by reading the code, not
  seen. The two indexes alone, with 8 clients on the same keys: 1,968 made, 1,418 refused.
  Reproduce: `node exploratory/twice.mjs` (2 min; by chance, about 1 cash-out in 3 rounds: give it more, `twice.mjs 10`).

**Minor**

- m1. A name may hold U+202E (right-to-left override), and it turns around the text after it: the payment's page shows
  `@shop-mxsy2fee` as `eef2ysxm-pohs@`. So the one who is paid can disguise their handle. `ui.spec.ts`, "a name can't turn the
  handle beside it around".
- m2. A long name without a blank sticks out of the payment's page on a phone (by 548 px at 375 px wide). `ui.spec.ts`, "a
  name and a note as long as allowed".
- m3. User ids are in the traces: the address of `GET /internal/accounts/{userId}`, in the spans of funding-service and
  wallet-service, at every top-up, cash-out and link. The contracts call a user id a secret, since it opens an account
  here. No log has one.
- m4. ERROR lines with a stack trace when Postgres freezes or its connections break in the middle of a transaction
  ("Application exception overridden by rollback exception", "Commit exception …", 22 in the run), and the pool's WARN with one for
  each broken connection. The callers got an honest 503.
- m5. Two `Idempotency-Key` headers on one request are accepted, and the first counts. `X-Acting-As` twice is refused.
- m6. Half a character in a note (`"\ud800"`) is accepted and stored as `?`.
- m7. The gateway takes requests a moment before it can forward them: in the first 0.2 s after one of its starts under load
  (12:11:20), 14 were answered 500 `unexpected`, each with an ERROR and a stack trace
  (`UnsupportedOperationException` in `ProxyExchangeHandlerFunction`). Sent again with their keys they went through. Once in
  six kills of the gateway.

### What held

- **One balance, every mix at once** (`races.mjs`): 100.00 spent by 40 transfers and cash-outs at once while 20 payments come
  in, 5 times; a shop that sends and cashes out all it has while ten people pay it 600 times; 900 requests of 14 people in
  every direction, 60 at once. Each balance was what its owner had been told, to the cent; no deadlock, no part below zero.
- **Keys** (`keys.mjs`): one key for two people and three kinds of request; changed amounts, payees and notes; the service's own
  keys (`top-up:<id>`, `cash-out-returned:<id>`); after refusals; 20 copies at once of each kind; 60 payments and 10 cash-outs
  whose caller hung up after 1 to 80 ms. 37 malformed requests: each a 4xx with a code, nothing recorded.
- **Faults together** (`mischief.mjs faults`): a refused payout hidden by *Quiet*; 1.00 too much with a repeated, a lost and
  a withheld event; six payouts sent back at the moment they were paid (hold, paid, returned: all six).
- **Frozen in the middle** (`mischief.mjs frozen`): wallet-service, outside-world, Postgres and funding-service frozen for 12 or
  30 s a few ms after a cash-out began (in ten of fifteen tries it had its answer by then, and the steps after it were
  hit), and the network's process stopped for 40 s, twice: one cash-out and one payout each time (and M1 once). With wallet-service frozen for 30 s in the very middle of a hold: 202 `requested` after 16 s, then paid by itself.
- **Kills** (`mischief.mjs kills`): 24 rounds over funding-service, wallet-service, outside-world and the gateway, at 0 to
  330 ms, alone, with a payout to fail and with *Quiet*; 26 requests under way each time, the same keys sent until the end.
  Every balance right. `down` and `up` in the middle of 12 open cash-outs: each paid once.
- **Frozen under load** (`outage.mjs … 35 pause`, 20 new people a second, each all the way through):

  | Frozen for 35 s | People | All the way through | Slowest | What they were told meanwhile |
  |---|---|---|---|---|
  | Kafka | 1,308 | all | 10.5 s | nothing: nobody noticed |
  | Postgres | 1,313 | all | 70.5 s | 503, after 10 s at first, then within 1.4 s |
  | outside-world | 1,307 | all | 68.9 s | 503 when linking a card; the rest waited and went on |
  | wallet-service | 1,314 | all | 68.0 s | 504 after 25 s at first, then 503 `busy` at once |

  Nothing died, every service was UP again within 0.4 s, and the books agreed each time. Other services' screens stayed up
  while wallet-service was frozen.
- **Two lunch rushes after the worker's fix** (`rush.mjs 2`): 12,337 and 15,956 payments, each told, in the ledger and in the
  shop's balance once; the outbox empty 0.2 s and everybody told 3.4 s after the last answer. In the second no commit in
  Postgres finished for 10 s (11:59:16–11:59:26, all databases at once, nobody had touched anything; cause unknown, perhaps
  the disk of the machine). 120 calls were sent again, 8 heard that they had been paid, and the sum was right. The rates (821
  and 696 a second) are below the README's because of that, and because the services had just been started.
- **Access** (`access.mjs`): another person's movements, steps, top-ups, cash-outs, cards and cursors; both roles' paths; ten
  forged identities; a real caller token from outside; 39 odd or encoded paths, GET and POST; the network's webhook with ten
  bad signatures, signed lies, and a real event 20 times at once; what each database user may do.
- **The page** (`ui.spec.ts`): Enter four times, triple clicks, reload, back and another person in the middle of a payment, two
  tabs spending the same money, 18 amounts that aren't (`1,005.5`, `0.001`, `1e3`, `1 000`, `٣`), keyboard only, dark theme.

### Observer

The ERROR lines are M1, m4, m7, the overcharged cards (one line each), one Kafka consumer's goodbye during `down`, and what
`access.mjs` tried in Postgres. WARNs match what was killed or frozen. During the journeys: no ERROR but J8's overcharge, no
stack trace. No container restarted by itself, no OOM kill. In the traces of the journeys no 2xx answer carries an error,
every 5xx of a Pennywell service has one, and there is no flood of one-span traces. None of the 13 secrets in `.env`, no card
or bank number and no token of the network is in a log, or in the traces read (the journeys and the last outage; Jaeger keeps
the newest 5,000). Published ports are on 127.0.0.1 only.

**Memory peaks** (MiB; during the journeys / the whole run, of the limit): wallet-service 267 / 378 of 512,
funding-service 250 / 374 of 448, gateway 262 / 384 of 448, notification-service 238 / 266 of 384, outside-world 240 / 286 of
384, Kafka 397 / 427 of 768, Postgres 174 / 303 of 512, Jaeger 29 / 188 of 384. Highest sum at one moment: 1,836 in the
journeys, 2,568 in the run.

### Not checked

k3d; two instances of a service; the 12 hours after which a person is needed; retention and other nightly jobs; a disk that
is full; Postgres frozen during a check of the books; Safari, Firefox and screen readers.

The scripts run from `qa/`: `node exploratory/<name>.mjs`, `npx playwright test -c exploratory`. `mischief.mjs returns` (B1) and two
tests of `ui.spec.ts` (m1, m2) fail until their findings are fixed, `twice.mjs` and `mischief.mjs frozen` now and then (M1). The
volumes were left as they are, with the three cash-outs of M1: start the next run with `reset`.
