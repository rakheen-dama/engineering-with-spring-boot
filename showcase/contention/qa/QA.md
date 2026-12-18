# QA summary: contention (Frontrow)

## Run 2: k3d, two app pods, after the fixes

**Run:** 2026-12-18, 04:57–05:31 UTC, fresh namespace (`deploy/k3d.sh reset`, `up --no-build`; images newer than the
sources). The report folder `qa/reports/2026-12-18-0502-k3d/` is local and not committed. **No blocker, no major finding;
both major findings of run 1 are fixed. Nothing was sold wrongly.**

**Journeys: 7 of 8 passed in the one full run; J7 failed, and passed when run again on its own.** The Mac went to sleep
for 270 s in the middle of J7 (power log: 07:02:49–07:07:19 local time), which pauses the cluster but not the test's
time limit: by the database's clock about 19 s of the hold had gone, and the page rightly said 1:41. The re-run, the
rushes, the rollout and the kills ran under `caffeinate -is`; do the same for any unattended run. The other checks fell in
18 s in which the Mac was awake and the clocks agreed.

| Checked on k3d | Result |
|---|---|
| One seat, 40 buyers over two pods, 10 rounds | 1 held and 39 taken every time; both pods won rounds (6 and 4) |
| One buyer, 30 tabs over two pods | 4 held, 26 limit reached |
| 25 standing, 80 buyers over two pods, each order paid three times over both | 25 held, 55 sold out, 25 tickets |
| App pod SIGKILLed in a rush (twice) | 952 and 951 orders told paid, the same ones paid in the database; no half order. Answers were lost only from 0.3 to 1.0 s after the kill (timed the second time), as Envoy's plain-text 503 |
| Rolling restart in a rush | 21 s; 34,175 holds and 950 payments, not one lost answer or 5xx |
| 1,500 buyers for best available (twice) | 756 and 858 held, 723 and 600 `busy`, 0 `database-unavailable`; readiness UP in all 60 checks, slowest 0.34 s |
| NetworkPolicy, from inside the pods | crowd reaches the app; not Postgres, the app's actuator or the internet. The app reaches Postgres |
| Every event by SQL (40 events, 4,835 orders, 4,450 tickets) | no seat twice, no half order, every ledger right, nobody over 4 |

**New, minor**

- k1. In the two 1,500-buyer rushes 21 answers were 503s without the app's `code`, and 42 connections failed. The app logged
  no such errors, so they arose in front of it (Gateway, port forwarding or this laptop); the cause was not found.
- k2. `probes.mjs` fails 4 path checks on k3d: Envoy resolves dot segments before the app sees them (`/api/events/./1` is
  event 1, `/api/../actuator/env` a 404), and answers `%00` itself with a 400 that is no ProblemDetail. Nothing private
  is reachable. The checks describe the local setup.

**Observer.** No ERROR line. The WARNs are `busy` in the rushes, J8's outage and one 405 probe. Every hold and payment line has a
trace id; no database password in any log; 0 retries, 0 deadlocks, 0 pool timeouts. Failed spans now carry an error
status and the reason. The only container restarts are the two kills (exit 137), no OOM kill. The HPA stayed at 2 pods, also
when a restarted pod's start-up read as 407–777% CPU. Warning events: probes during start-up, missing CPU metrics for new
pods, and one `Unauthorized` while creating the rollout's ReplicaSet, which Kubernetes retried by itself. **Memory peaks:** app pod
424 of 640 Mi, Postgres 237 of 512, crowd 269 of 384; highest sum at one moment 1,172 Mi.

**Not checked:** the fixes on the local compose setup, three app pods, the retention job.

## Run 1: local, the first run

**Run:** 2026-12-18, local, 02:28:50–02:39:06 UTC, fresh database, uncommitted work on `showcase/contention` (based on
`20f4902`). QA agent and observer in one. The report folder `qa/reports/2026-12-18-0229-local/` (logs, stats, videos,
screenshots) is local and not committed.

**8 of 8 journeys pass (2.5 min, no retries). No blocker, 2 major findings, 6 minor.** No ticket was sold wrongly in any
race.

### Journeys

| | Result | Key numbers |
|---|---|---|
| J1 create an event | ✅ | 200 seats, 500 standing; 0 rows answers 400 naming `rows` |
| J2 hold, pay, others see it | ✅ | countdown starts at 120 s; the replayed Pay gives the same 3 tickets |
| J3 fifty buyers, one seat | ✅ | 1 held, 49 taken; 1,000 buyers: 199 held and paid, 801 taken, 0 errors, 0 sold twice |
| J4 best available together | ✅ | 50 groups held, 10 sold out; 0 retries, 0 deadlocks |
| J5 standing rush | ✅ | 10 held and paid, 40 sold out, 0 errors |
| J6 four per customer | ✅ | 4 held, 16 limit reached |
| J7 a hold runs out | ✅ | `hold-expired`, no ticket, everything can be held again |
| J8 app killed, database stopped | ✅ | healthy 4 s after `docker start`, same deadline; 503 banner, then recovery |

### Findings (all fixed or re-checked in run 2)

**Major**

- **M1. Fixed (run 2).** **A rush for best available uses up the connection pool, and the answer blames the database.** 1,500 buyers at
  once ask for the best 2 of 3,000 seats (the largest event allowed). In two runs 1,203 and 1,191 of them got 503
  `database-unavailable`, "the database is unavailable", although it was healthy: every one of the 20 connections was
  waiting its turn for the same seat locks, and the rest ran out of the 5 s wait for a connection. `busy` would be the
  true answer, and the runbook sends the operator to check the database first. Another event's page took 5.5–5.8 s; in
  the first run one request for it got the same 503, and readiness (which needs a connection from the same pool) was
  DOWN once. Neither repeated in the second run. At 200 and 400 buyers there were no errors; at 800, 15 `busy`. The
  sizes depend on this laptop. Reproduce: `node exploratory/best-available-rush.mjs 1500 2`.
- **M2. Fixed (run 2).** **Paid tickets disappear from My tickets.** The screen asks for the buyer's newest 50 orders of any status and
  then keeps the paid ones. After 50 later checkouts that were released or ran out, a buyer with a paid ticket reads
  "No tickets yet." The ticket is still in the database. Reproduce: `ui.spec.ts`, "paid tickets stay on My tickets…".

**Minor**

- m1. Fixed. Asking for more than 4 at once (4 seats + 2 standing) is refused with "You have 0 of 4 tickets for this event",
  which doesn't say what is wrong (`ui.spec.ts`, "the refusal says why").
- m2. Fixed. An event name with a NUL character answers 500 and logs an ERROR; it should be a 400 (`probes.mjs`).
- m3. Fixed. An event name sent as the number 5 is accepted as "5", though the API says it takes values as sent (`probes.mjs`).
- m4. Fixed. Spans of 500 and 503 answers have no error status and say `exception: none`, so looking for errors in Jaeger
  finds none of them; `status` and `outcome` are right.
- m5. Fixed. Light theme: the green of available seats and of the health badge has a contrast of 4.37:1, under 4.5:1
  (`ui.spec.ts`, dark theme test, which checks both themes).
- m6. On k3d the limit is 640 Mi and the peak was 424 (66%); local not measured again. The app peaked at 455 of 512 MiB (89%) during the rushes; no restart, no OOM kill.

### What held

- **Races** (`races.mjs`), each checked against the rows by SQL and against `/stats`, which always agreed: 30 pays of one
  order (one set of tickets); pay against release on 40 orders (24 paid, 16 released, never both); one buyer's limit
  split over seats, best available and standing in 24 requests (exactly 4); overlapping seat pairs in opposite orders.
- **The deadline** (`expiry-race.mjs`): paying and re-holding within ±150 ms of it on 30 orders: 15 paid, 15 expired and
  re-held, never both. A payment sent 0.8 s before its deadline that got its lock after it was refused.
- **Every event of the run, by SQL** (38 events, 2,169 orders, 351 tickets, before the last rush): no seat with two
  tickets, no sold seat without one, every standing ledger right, no pool over its cap, nobody with more than 4.
- **UI** (`ui.spec.ts`): double click on Hold and Pay, two tabs, switching buyer mid-checkout, reload and back, a
  selection not following to another event, keyboard only from seat to ticket, dark theme.
- **Inputs and paths** (`probes.mjs`): apart from m2 and m3 every odd input, `%2F`, dot path and oversized body got a
  4xx ProblemDetail.
- **Logs:** the only ERROR is m2's. The WARNs come from J8's outage, the rushes and one 405 probe. Request lines carry
  trace ids, no password appears, no deadlock or retry. Health probes and scheduled jobs leave no traces.

### Memory

Peaks: app 455 of 512 MiB, crowd 247 of 384, Postgres 99 of 512, Jaeger 49 of 384. Highest sum at one moment: 849 MiB.

### Not checked

k3d; other browsers and small screens; screen readers; several app instances on one database; the retention job.

The scripts run from `qa/`: `node exploratory/<name>.mjs`, `npx playwright test -c exploratory`. Those that reproduce an
open finding fail until it is fixed.
