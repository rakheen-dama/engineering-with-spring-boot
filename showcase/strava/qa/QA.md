# QA summary: strava (Fellmark)

## Run 2: k3d

**Run:** 2026-12-22 (13:03 to 13:20 UTC), k3d cluster `showcase`, namespace `showcase-strava`, charts and images from branch `showcase/strava-k3d`
(not committed then). Run by the agent that wrote the charts, so **not independent**, unlike run 1. Reports, logs and stats:
`qa/reports/2026-12-22-k3d/` (local, not committed).

**8 of 8 journeys pass (10.5 min in two halves, once, no retries).** `ACCEPTANCE.md` and the journeys are the ones of run 1; only how things are broken
from outside is new (`support/cluster.ts`).

| | Result | Key numbers (compose, run 1) |
|---|---|---|
| J1 a ride with a pause | ✅ 1.9 min | |
| J2 no signal, and the phone dies | ✅ 1.4 min | 1 of 30 positions not in the journal after the crash (1 of 30) |
| J3 the answer gets lost | ✅ 20 s | |
| J4 following live | ✅ 1.9 min | the marker moved after 11.3 s, then never still for more than 53 ms; again 3.3 s after the network was back (11.4 s, 40 ms, 2.9 s) |
| J5 live-service, then Redis, dies | ✅ 1.7 min | the first board 13.8 s after the cache's start (1.9 s); never a partial board |
| J6 Kafka is away; corrections | ✅ 1.4 min | counted 34.2 s after Kafka's start (18.5 s); all 16 boards right 5.3 s after a correction, 5.1 s after deleting |
| J7 the phone from the drawer | ✅ 1.1 min | archived after 42 s; figures, outline and notice after 1.4 s; the full route 4.1 s after storage's start |
| J8 not yours, not possible | ✅ 40 s | 2 MB: 413, no connection reset |

**In that run the cache wasn't killed but shut down** (found by a review of the helpers, confirmed in Valkey's log): Kubernetes' SIGTERM came before the SIGKILL. `support/cluster.ts` freezes
the process first now; Valkey and RustFS then end with exit code 137 and no word of a shutdown. **J5, J6 and J7 again with that: 3 of 3.** The first board came 5.2 s after the cache's start (its probes look
every 1 to 2 s now instead of 10; 4.1 s in a run between), a ride counted 27.9 s after Kafka's start, the full route was back 4.2 s after storage's.

**Besides:** network policies (56 of 56 connections as they should be), two pods of each service with one of each pair killed (1,687 rides in four runs, each there and counted once), and what two
pods share: `../deploy/DEPLOYMENT.md`, "Verified". No container ended by itself, no secret in a log.

**Not checked on k3d:** Postgres away, `down` and `up` in the middle of a ride, Kafka's data lost, stalled phones, two tabs; more than one node; the production values (rendered
and checked against schemas only); `REDIS_TLS` against a managed cache (tested against a Redis that speaks TLS only).

## Run 1: local, independent

**Run:** 2026-12-22 (08:40 to 09:30 UTC), local (Docker Compose), commit `ca260fa`, the five images built anew (`bootBuildImage`), after
`run.sh reset` and `up --no-build`. QA agent and observer in one; it built, reviewed and integrated none of the app. Everything ran alone
on the machine (`quiet.sh`). The report folders `qa/reports/qa-indep-*/` (logs, stats, videos, pictures) are local and not committed; the
scripts written for this run are `qa/exploratory/qa-*.ts`.

**8 of 8 journeys pass (10.0 min, once, no retries). No blocker, no major finding, 6 minor.** After about 45 kills and outages, 14 of them two parts
at once, more than 3,500 rides from crowds of 15 and 60 phones and a ride of 50,000 points, every ride was there point by point, each counted once,
all 40 boards were the sums of what was saved, every outbox was empty, and nothing restarted by itself or ran out of memory.

### Journeys (08:41:56–08:52:00 UTC)

| | Result | Key numbers |
|---|---|---|
| J1 a ride with a pause | ✅ 1.9 min | |
| J2 no signal, and the phone dies | ✅ 1.4 min | 1 of 30 positions not in the journal after the crash |
| J3 the answer gets lost | ✅ 19 s | |
| J4 following live | ✅ 1.9 min | the marker moved 11.4 s after Ben opened the page, then never still for more than 40 ms; again 2.9 s after the network was back |
| J5 live-service, then Redis, dies | ✅ 1.6 min | the first board 1.9 s after Redis' start; 188 answers of 503 before it, 3,372 in all, never a partial board |
| J6 Kafka is away; corrections | ✅ 1.1 min | counted 18.5 s after Kafka's start; a ride now, and all 16 boards right, after 5.2 s; deleted after 5.0 s |
| J7 the phone from the drawer | ✅ 1.1 min | archived after 46 s; figures, outline and the notice 2.4 s after storage was killed; the full route 2.0 s after its start |
| J8 not yours, not possible | ✅ 39 s | 2 MB: 413, no connection reset |

`up` on an empty system: ready after 24 s.

### Findings

No blocker, no major finding.

**Minor**

- **m1. A phone clock that is set back silently drops the ride for as long as the jump.** Positions that aren't later than the last point are
  dropped, as `contracts/recording.md` says, so after the clock goes back the page goes on saying "Recording" while nothing is kept. Set back 5 s
  in the middle of a 24 s ride: 2 of 12 positions lost. Set back an hour: the rest of the ride is lost, and the page says "Saved: a ride of
  0.08 km" for about 0.19 km ridden (11 s of 24). Not among the README's limits. Seen 2 of 2 times each. Reproduce:
  `npx playwright test -c exploratory/playwright.config.ts qa-phone -g "back"`.
- **m2. A phone clock that jumps forward adds the jump to the ride's times.** Forward 10 minutes in the middle of a 24 s ride: every point
  saved, distance right, but moving and elapsed time 624 s; moving time is "from STARTED to the end" by the phone's clock (recording.md),
  so the page shows 10 minutes at 0.3 km/h. Boards count metres, so they are right. Seen 2 of 2. Reproduce: `… qa-phone -g "forward"`.
- **m3. Offline, rides that wait their turn say "being saved".** Ten rides finished without a network: 7 said "On this phone, waiting for
  signal.", the last 3 "On this phone, being saved." although nothing can be sent (a new ride starts as `saving` in `ui/src/recorder/saver.ts`,
  `add`, and stays so until the saver, one ride after the other with its pauses, reaches it). Seen 2 of 2 (the first time a check expecting
  "waiting" failed on it). Once online, all ten were saved 0.9 s after the signal, every point. Picture:
  `qa/reports/qa-indep-phone-2/artifacts/qa-phone-ten-finished-ride-*/ten-waiting.png`. Reproduce: `… qa-phone -g "ten"`.
- **m4. A friend whose friendship was withdrawn while live-service was away sees the ride again for about 3 s once it is back.** Ada shares,
  Ben follows; kill live-service, Ada withdraws Ben, start live-service 8 s later: Ben's polls answered 502 and 503, then **200 for 6 and 7 polls
  (from 10.2 and 11.3 s after the start)**, then 404 13.3 and 15.0 s after the start. With Kafka away as well, 200 for 29 and 30 polls (~15 s), 404
  after 26 s. With Kafka alone away Ben keeps following until 16 s after Kafka's start: that one the contract states (friendships wait in the
  outbox). The README's limit covers a live-service that dies while it copies the friendships, not this. Seen 2 of 2. Reproduce:
  `node exploratory/qa-friends.ts live-service,kafka,live-service+kafka`.
- **m5. A WARN about an outage that wasn't one, on a fresh start.** live-service, 08:41:48, 13 s after `up` on an empty system: "Kafka, for the
  copy of the friendships, isn't answering; trying on quietly (KafkaException: the topic isn't there yet)", and "is back" 2 s later. Nothing
  was down: the topic is made by activity-service at its start. Seen once (the one fresh start). Reproduce: `run.sh reset`, `run.sh up`,
  `run.sh logs live-service`.

- **m6. Using it as a person would** (`qa-look.spec.ts`: every screen at 390×844 and 1440×900, light and dark, and the keyboard alone;
  pictures in `qa/reports/qa-indep-look/artifacts/`). Dark mode reads well, nothing is wider than the screen, every stop of the keyboard has a
  visible ring, and a ride can be chosen, started and finished with Tab, Enter and Space. What is wrong or confusing:
  - On "follow", the route's start can lie under the scale in the corner: the marker covers "a square is 50 m" (`light-phone-_follow_ada.png`,
    `*-desktop-_follow_ada.png`; 3 of 4 pictures).
  - The activity page has no "Back to the feed" (the follow page has one), and the route shows a ring at one end and nothing at the other,
    without saying which way it went (`*-activity.png`).
  - The board jumps from place 20 to "56 Ben (you)" with nothing between them to say places are left out (`*-_boards.png`).
  - Ten waiting rides are ten near-identical lines ("Ada, run of 22 Dec, 09:02"), without distance or length (`ten-waiting.png`; see m3).
  Times follow the browser's language and zone (en-GB: "Today 09:14"; en-US: "11:24 AM"): the pictures that differ came from contexts with
  different settings, so that is not a finding.

### What held

- **Rides, lost or doubled** (`qa-saving.ts`, twice): activity-service, Postgres, leaderboard-service and Kafka killed 0 to 60 ms after the
  completing request was sent (first answers 200, 502 `upstream-unavailable`, 503 `database-unavailable`); a correction with
  leaderboard-service killed right after, a deletion with Kafka killed right after: every ride saved once, counted once, every board right.
  A ride of 50,000 points saved in 1.0 s, its route whole; 50,001 refused with 400 on the chunk and on completing. Two tabs (twice) and
  `down`/`up` in the middle of a shared ride (twice): passed. Ten rides waiting at once: all saved 0.9 s after the signal.
- **Not yours** (`qa-access.ts`, twice): as a stranger (cleo), as one who only asked (goran), as a friend withdrawn by Ada and as one who
  withdrew: ride, route and live 404, feed and "who is out" without Ada, six writes under Ada's path 403 `not-yours`, Ada's ride and name
  unchanged. `X-Acting-As` twice, as a list, in capitals, lower-case header beside it: 401. Forged `X-Athlete-Id`, `X-Caller-Token`,
  `Authorization`, `X-Original-URL`, `X-HTTP-Method-Override`: ignored. 20 odd paths sent byte for byte (`%61da`, `%2F`, `..`, `;`, `//`,
  `%2e`, `%00`, backslashes, absolute form, upper-case UUID): 400 or 404, or the page itself for `/API/…`; never Ada's route, never a 5xx,
  never an internal name. Bad ids and values: 400/404, nothing repeated back. Live points sent by cleo under Ada's activity id don't reach
  Ben. Actuator, `/v3/api-docs` and the management ports don't answer through the gateway; the public docs name no internal path.
- **Two parts away at once, under 15 phones** (`load/crowd.ts 15 24 <a>,<b> 10`, twice each): Redis+Kafka, Postgres+Redis, live-service+Kafka,
  leaderboard-service+Redis: only answers the contract promises, every ride point by point, each once, all 40 boards right, one log line per
  outage and one when it ended.
- **Friendships while a part is away** (`qa-friends.ts`, twice each for live-service, Redis, Kafka, live-service+Kafka, Redis+Kafka): after each,
  the withdrawn friend ends at 404 and stays there, and once friends again follows within 0.5 s (m4 is the window before).
- **Many phones** (`load/crowd.ts 60 60`): 1,737 rides, p99 420 ms for points, 595 ms for polls; with Postgres away 15 s: 1,254 rides, 190 chunks
  told `database-unavailable` and sent again. Both: books, points and boards right, every live point once.
- **The books at the end** (`qa-books.ts`): 4,353 saved activities, each counted once and as it is; all 40 boards the sums; every outbox empty,
  no unfinished upload left.
- **Observer:** no ERROR line from any service in any run; every WARN tied to an outage that QA caused, with its "is back" line (m5 apart).
  No restart, no OOM (Docker's events). None of the 11 secrets of `.env` in any log; no name or position in a log. Jaeger, the journeys'
  window (1,581 traces): error spans only for the killed parts (live polls 502/503 in J4/J5, the route 503 in J7, two Kafka events while
  Redis was away); the slowest spans the two routes asked while storage was away, 3.1 s (trace `4d6d09f343abb89862cc7fc371acc0ff`) and
  2.1 s (`ebe91fc44aad488016bb950582c81bbe`), within the contract's 5 s. Gateway's live-service outage: trace `e43cc7bbb52dc026fcf1825861df4364`.
- **Memory**, highest over every run against the limit: gateway 349 of 448 MiB (78%, the README says 328), live-service 282 of 384 (73%),
  activity-service 349 of 512 (68%, the README 313), leaderboard-service 302 of 448, kafka 412 of 768, postgres 130, jaeger 78, redis 14. In
  the journeys the sum was at most 1.8 GiB.

### Not checked

- **A full storage quota:** Chrome's `Storage.overrideQuotaForOrigin` didn't take (the estimate still said 10.7 GB), so the ride was recorded
  and saved as usual; a phone that can't write its journal wasn't tried.
- Safari, Firefox, a real phone, a screen reader; k3d (not yet built); Jaeger beyond 1,000 traces per service and window.
- `exploratory/kafka-lost.ts`, `started-without.ts`, `archive-killed.ts`, `stalled-phones.ts`, `copies.ts` were not run again.
