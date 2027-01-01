# QA summary: uber (Kerbline)

## Run on k3d, with a review of the charts, independent

**Run:** 2027-01-01 (16:41 to 17:10 UTC), k3d cluster `showcase`, branch `showcase/uber-k3d` at `cc884f61`, the images that were there (`up --no-build`), one pod of each service. By an agent that built none of it. The journeys ran alone (`quiet.sh`); 14.9 GB were swapped out on the laptop when they began.
Report folder: `qa/reports/2027-01-01-1841-k3d/` (the journeys' report and videos, `pages/`, `logs/`; local, not committed).

**The app deploys and works: J0, J1, J2, J3, J4 and J7 pass (6 of 6, once). No blocker, 1 major (a step of the runbook), 2 minor.**

| What | Result |
|---|---|
| `k3d.sh reset` with nothing there, then `up --no-build` | 1 s and 133 s; all 17 pods ready, no restart |
| J0, J1, J2, J3, J4, J7 (4.1 min) | ✅ 0.5 s, 34 s, 13 s, 56 s, 1.6 min, 42 s. J5, J6 and J8 skipped, by decision. J4.4: the yes won 4 of 12. J7: matched 4.4 s after the pushes were back (12) |
| `qa-audit.ts`, right after, and again at the end | nothing wrong: 27 rides and 32 offers, then 44 and 42 |
| `k3d-network-policy.sh` | 157 connections, 0 wrong, 26 s |
| The route's two rules | the push stream was still open after 100 s, when the client ended it; a body that trickled in on the other rule got the app's own 408 after 16 s, before Envoy's 45 s, which was therefore not seen itself |
| The page and Temporal's UI, light and dark at 1440×900 | no error in the console; three of the seven pictures were looked at |
| `helm upgrade` (another sampling rate), then `helm rollback` | both came through; the next ride had its driver after 7.0 s and 8.8 s (3.3 s before) |
| `kubectl rollout restart` of Temporal's four | all 67 workflows still there, the next ride matched after 4.6 s. Its worker ended once more 53 s later: m1 |
| `kubectl delete pod uber-pg-1` | ready after 16 s with the same rides and workflows; next ride 3.3 s. Nothing else restarted |
| `kubectl delete pod uber-dual-role-0` (Kafka) | ready after 24 s with the same records; next ride 3.3 s |
| Where the data is (`/proc/mounts`) | Postgres' and Kafka's data directories are on their claims |
| The production values | render (25 resources); the API server takes them in a dry run. The gateway's code drops the city without the demo, so its missing token stops nothing (read, not run) |
| The metrics the alerts name | present on the running gateway, ride-service and history, with those labels. The rules themselves weren't run again |
| `k3d.sh up --no-build` over the install, with the gateway scaled to 0 before | 71 s, the gateway is back, next ride 5.4 s |
| `k3d.sh down`, then `reset` | 24 s; no pod, volume, Secret, topic or release left, then no namespace |

Memory right after the journeys: 2.5 GiB (Kafka 626 MiB, matching-service 331, ride-service 261, location-service 259, Postgres 231, gateway 226, city 198). No secret's value is in any log. Warnings of Kerbline's own services: one line for each outage that J7 or a replaced pod made.
Temporal logged some hundred errors while Postgres' pod was away, and none of its pods restarted for it.

### Findings

*All three are corrected, as are four points of CodeRabbit's (#96): the same M1, an alert that counted refused offers as offers, a password rotation that forgot the caches, and a failed Job of Temporal's that `down` left behind.*

**Major**

- **M1. "Deploy new workflow code" lets old searches meet the new code** (`deploy/DEPLOYMENT.md:289`). It scales matching-service to 0, waits a minute, and says that "every open search is over by then". The *rides* are; the *workflows* aren't: only a worker can end them, and there is none. The new code then goes on with the old histories, which is what the step is there to prevent.
  Seen 2 of 2. 66 s after the stop all three rides were `NO_DRIVERS` and all three `MatchWorkflow`s `Running`. The second time a `batch-<region>` was open too: Temporal ended the searches after their 5 min, but the batch has no time limit (`OutsideSteps.java:52`) and was still `Running` after 6 min. Waiting longer doesn't help, then.
  What a changed workflow does with such a history wasn't tried. If the batch gets stuck, its id stays taken, and each search in that region should wait 10 s for it and then go on alone (read in the code).
  **Smallest fix, tried once:** close the gateway instead and leave matching-service running: `k scale deployment/gateway --replicas=0`, wait a minute, and `k exec deployment/temporal-admintools -- temporal workflow list -n kerbline --query 'ExecutionStatus="Running"'` (in production in Temporal's namespace) must be empty. It was, 66 s later, with three searches open at the stop. Then deploy, or roll back, and open the gateway again with `--replicas=2`.
  Logs: `logs/runbook-workflow-code.txt`, `runbook-open-batch.txt`, `runbook-other-order.txt`.

**Minor**

- **m1. Temporal's worker also restarts when all four are replaced together,** not only "on a new and empty database" (`deploy/DEPLOYMENT.md:69`, `:140`, `showcase/k3d/temporal-values.yaml:23`). `failed to start ringpop … join duration of 52.9s exceeded max 30s`, exit code 1, 53 s after its start; the next start was fine. Likely it was still trying the addresses of the pods that were gone. Searches went on. On the empty database none restarted this time. Fix: say so there.
- **m2. On k3d the restore opens Kerbline too early** (`deploy/DEPLOYMENT.md:295`, and *Close Kerbline*, `:294`). The steps are right for production, and each service has a command that brings it back: matching-service step 3, ride- and location-service step 4, the gateway step 6. But `values-local.yaml` states a number for every service, so there the `h upgrade` of step 3 starts all of them, the gateway too, before anybody has looked at the rides (seen with `k3d.sh up` after the gateway was at 0). Fix: one sentence.

**Temporal for the next app.** Rendered with values as youtube would have (namespace `default`, a Postgres `temporal-pg`, its own Secret and caller), nothing of uber's is in the result. Two things to know: the container that waits for Postgres is in uber's own values file, so youtube needs its own copy; and the cache of 2,000 workflows was measured with uber's short searches.
**Helm and `k scale`:** after a scale to 0 a plain `h upgrade` brought matching-service back, without a conflict (once, Helm 4.3.3).

**Not tried, and why:** J5, J6, J8, kills, load and several pods (on Compose, by decision); a restore itself; the production values beyond the dry run; `promtool` and `kubeconform` again; changed workflow code; the images weren't built anew (no product code changed in this commit).

## Run 1: local, independent

**Run:** 2026-12-31 (00:24 to 02:17 UTC), local (Docker Compose), branch `showcase/uber` at `8e8c4639`, after `run.sh reset` and `run.sh up` with the five images built anew. By an agent
that built, reviewed and integrated none of the app. Everything ran alone on the machine (`quiet.sh`). Report folder: `qa/reports/2026-12-31-0225-local/` (logs, stats, traces, videos, pictures; local, not committed);
the scripts written for this run are `qa/exploratory/qa-*.ts`.

**All journeys pass (J0 to J8, 9 of 9, 6.4 min, once, no retries). No blocker, 2 major findings, 5 minor.** In 54 outages with 113 containers killed, 50 of the 54 with two or more parts away at once, and 13,518 rides, nobody ever had two rides or two
open offers, no rider had two rides under way, no search was left open after its minute, and the outbox was empty afterwards.

### Journeys (00:25:41 to 00:32:07 UTC)

| | Result | Key numbers |
|---|---|---|
| J1 a ride | ✅ 29 s | |
| J2 the double tap | ✅ 9 s | |
| J3 silence isn't a no | ✅ 36 s | |
| J4 too late, and not yours | ✅ 1.3 min | the yes won 6 of the 12 races, the cancellation the other 6 |
| J5 matching-service dies | ✅ 1.9 min | nobody was found after 60.8 s (65) |
| J6 Redis forgets everybody | ✅ 30 s | matched 4.3 s after the start (20) |
| J7 partners fail | ✅ 30 s | matched 2.3 s after the pushes were back (12); three offers withdrawn before |
| J8 the concert is over | ✅ 57 s | 100 of 100 matched, all told after 30.7 s (65); the requests came within 0.36 s |

`up` on an empty system, with building the images: 46 s. Memory in this run: 2.3 GiB at most.

### Findings

No blocker.

**Major**

- **M1 (fixed, see "The fix round").** **A rider whose answer got lost has a ride and isn't told.** Ada presses "Find me a driver", the server saves the ride, and then her network is away for 5 s. The page asks four times within about 3.5 s, gives up, and from then on shows the price, "Kerbline didn't answer." and
  the button. The network is back, Dee accepts and drives to her, and Ada's page still says so 15 s later: nothing on it looks for a ride again until she presses the button or reloads. If she takes the message at its word and goes away, Dee is driving to nobody.
  Seen 6 of 6 times: 5, 20 and 40 s, twice each. It needs no bad network either: with the gateway killed after it had passed the request on, and started again at once, she was matched 9.1 s after the press and the page showed no ride 15 s later (the second time 10.4 s, and the same: 2 of 2).
  `contracts/phone.md` ("Asking again … Then a button") says no more than that; `GET /api/rides/current` is asked only until it has been answered once (`ui/src/app/rider.ts`, the `useRepeat` with the key `current`).
  Traces of the requests that were answered 201 into nothing: `b39aaf3e911a248a646c4459d1ecb7d3` (01:48:34, 5 s), `e192208a5e191e54efe8c96c52bb9958` (01:49:25, 20 s), `6be343dfc0b8e13ee8e695ec762be00f` (01:50:23, 40 s).
  **Cause, as far as seen (read in the code, no fix tried):** `insist` in `ui/src/app/api.ts` ends after four tries (`persist` in `ui/src/logic/http.ts`: pauses of 0.5, 1 and 2 s). `request` in `rider.ts` then keeps the price and shows the error, and nothing asks for the current ride any more. No answer (or a 502, 503, 504)
  doesn't say that there is no ride; as long as that isn't known, the page would have to go on asking `/api/rides/current`, or the same `POST`, which is safe: the same fare is the same ride.
  Pictures: `pages-rider-2/artifacts/*/ada-after.png`. Repeat, in `qa/` with the app up: `npx playwright test -c exploratory/playwright.config.ts qa-pages -g "answer to a request|gateway dies"` (4 tests, about 4 min; all fail now).
- **M2 (partly fixed: a sixth of the growth is left, see "The fix round").** **The Temporal server's memory grows with every search, up to its limit.** With 200 riders at once again and again, it rises by roughly 75 to 100 KB for each search and doesn't go down when nothing happens. The limit is 512 MiB.

  | Temporal started at | Searches since then | Memory of its container |
  |---|---:|---|
  | 01:17:31 | about 5,700 (after the ten minutes without an outage) | 97.6% of the limit |
  | | about 7,100 (01:41) | 511 MiB, and 259 MiB more in swap; by 01:42:31 it had run into its limit 30,043 times |
  | 01:42:41 | 0 | 140 MiB |
  | | 1,400 (01:46:37) | 286 MiB |
  | | 1,450 (02:10, after 23 min with next to nothing to do) | 309 MiB |
  | | 4,850 (02:16:38) | 495 MiB, 97% |

  It is the server's own memory (`anon` 500 of 512 MiB), not cache of files. **It was not killed here:** Docker Desktop's swap took what was too much, and searches went on (5,600 of 5,600 matched). The swap ends at another 512 MiB, and where there is none (Kubernetes) I expect the kernel to kill the server at its limit; neither was tried.
  Then every search waits until it is back. The README's "Highest seen" says 209 MiB.
  **Cause, likely and not proven** (no heap profile was taken): the history service's cache of workflows. In the source of the version used ([constants.go, v1.32.3](https://github.com/temporalio/temporal/blob/v1.32.3/common/dynamicconfig/constants.go)) it is limited by number and not by size (`history.cacheSizeBasedLimit` false), to 128,000
  workflows (`history.hostLevelCacheMaxSize`), and keeps each for an hour (`history.cacheTTL`). `temporal/dynamicconfig.yaml` sets none of them and compose no `GOMEMLIMIT`, while a search is over after a minute. These settings need a restart of the server. To see whether a fix holds: the same load for ten minutes, and the memory levels off below the limit with no swap.
  Repeat: `run.sh up`, in `qa/` `node exploratory/qa-load.ts 10` (5,600 searches; it prints the highest memory of each container), and `docker exec showcase-uber-temporal-1 sh -c 'cd /sys/fs/cgroup; cat memory.current memory.swap.current; grep max memory.events'`. Seen in 2 of 2 lifetimes of the server under this load. Series: `checks/temporal-memory.txt`.

**Minor** (m1 to m5: left, by decision)

- **m1. A driver to whom nothing was ever sent rests.** The push provider hangs (`docker pause` of the city), an offer is written down, matching-service dies while it waits for the push, and is started again after the ride's minute. The search ends without withdrawing the offer (its time to try
  is over: `MatchWorkflowImpl.ask`), so the driver reads "You missed an offer" and is left alone for two minutes from the offer's end. `contracts/rides.md`: "nobody rests for a push that never came". Seen 2 of 2: Eli `restingUntil` 01:21:59.698 at 01:21:10, Finn 01:24:23.574 at 01:23:34. Started again after 12 s instead, the offer is withdrawn and nobody rests (2 of 2).
  "I'm back" ends it. Repeat: `node exploratory/qa-unpushed.ts`.
- **m2. An outage that is logged as a mistake, and not tried again.** ride-service was killed in the middle of an answer to matching-service: `ERROR ride-service refused: an answer that can't be read` (01:38:14.046, trace `82a8df14f72e987fbd27e0915f45d920`, activity `Offer`, attempt 1, workflow
  `ride-14f0b99d-5552-42af-88c1-73d9aff8615b`). `Peer.ask` takes half an answer for "a mistake of ours", which isn't repeated, so the search went on with the next round; it was matched 14 s later. Had that answer been a yes, the offer would have run out without a push and the driver would rest, as in m1.
  Seen once, in the load with outages (`node exploratory/qa-load.ts 10 ride-service,redis-2 10`); it depends on the moment, and not repeated on purpose.
- **m3. Without a network an offer stays on the driver's screen at "0 s", with both buttons.** Dee's network is away for 20 or 40 s while she has an offer: the card says "Ada needs a ride, 0 s", "Accept" can be pressed, and "That didn't get through. Try again." stands below it, until the network is back. It is right within
  0.7 s then. Seen 8 of 8 (cut and stalled, 20 and 40 s, twice each). Repeat: `… qa-pages -g "Dee presses yes"`.
- **m4. "Nobody was found" is gone after a reload.** The clear no of the first screen is only told to a page that is open at that moment: opened again, it has an empty form, without the trip or a word about it (it is under Trips). `17-nobody-then-reload-phone-light.png`. Seen 2 of 2.
- **m5. Using it as a person would** (`qa-look.spec.ts`: 23 screens at 390×844 and 1440×900, light and dark; pictures in `look/artifacts/` and `look-2/artifacts/`). It reads well in both themes, nothing is wider than the screen. What is confusing or in the way:
  - Resting, the driver's page is headed "You are on duty. Offers come here.", and below it twice what is one thing: "This offer has ended." and "You missed an offer. No new ones until 00:50." On a phone "Go off duty" is then below the fold (`15-resting-phone-*.png`).
  - On a phone the dispatcher's own list, the searches, comes after the city's buttons, which aren't part of Kerbline (`22-dispatch-concert-phone-*.png`).
  - With the keyboard alone a ride can be asked for, accepted, driven and finished, and every stop has a visible ring. But after "Find me a driver" the focus is lost (it is on the body), so the next Tab begins at the top of the page (seen once).

### What held

- **Two or more parts at once** (`qa-faults.ts`; the tables looked at after each with `qa-audit.ts`).
  - While somebody had an offer, twice each, 8 s away: ride-service + Temporal, Postgres + Kafka, matching- + location-service, city + matching-service, gateway + all Redis. Matched within the minute 10 of 10, 16.7 to 25.6 s after the request.
  - Right after a yes was sent, three times each: ride-service + Kafka, Postgres + gateway, ride- + matching-service. What the driver heard last was what the tables say, 9 of 9, and she never rested.
  - Between pickup and finish, twice each: Postgres + Kafka, ride- + location-service, gateway + Temporal, all Redis + Kafka. The finish was heard, and the next rider got the same driver, 8 of 8.
- **In the middle of a burst of 60 riders** (`load/burst.ts`), seven groups of parts, twice each: 839 of 840 matched, one told that nobody was found (Postgres + Temporal away for 15 s); all settled within 61.2 s.
- **200 riders at once and 200 drivers for ten minutes** (`qa-load.ts`): 5,600 of 5,600 matched, half of them within 6 s, 95% within 14 s, the last after 24 s; a look at the ride page took 9 ms (median), 145 ms at most, and none failed. The same with four outages of two parts, 10 s each: 3,386 matched, 14 told that nobody was found; the 200 of
  one more round got no price because Postgres was away. Highest memory: matching-service 94% of its limit (it stayed at 544 MiB both times), location-service 89%, gateway 84%; Temporal: M2.
- **The tables** (`qa-audit.ts`, over all 13,518 rides and 13,998 offers): no driver with two rides or two open offers, no rider with two rides, nobody asked twice for one ride or while resting, no offer shorter than 5 s, longer than 10 s or past the ride's minute, no search closed more than 3 s after its minute, no driver's row that disagrees
  with its ride, nobody resting who had answered, and location-service's copy the same as the rows.
- **Pages** (`qa-pages.spec.ts`), twice each unless it says otherwise: two tabs of one driver (the second takes over when the first is closed in the middle of a ride), one driver in two browsers saying yes and no at once, two tabs of one rider pressing at once (one ride), a reload at every state, clocks an hour wrong either way, a price that ran
  out unnoticed (once), somebody else chosen during a search, an offer, a yes and a ride, networks cut or stalled for 5 to 40 s, answers 3 s late. Except for M1 and m3 the page and the tables agreed within a few seconds of the network's return.
- **Not yours** (`qa-access.ts`, twice): 91 calls by the wrong people, and 277 odd requests (headers twice or forged, also with every real caller token; odd paths byte for byte; wrong methods and bodies; two lengths in one request). Refused with a 4xx (`CONNECT`: 501), never a 500, nothing of the inside told, neither ride changed.
- **Slow phones** (`qa-slow.ts`, once): 600 connections that send a header or a byte a second: nobody noticed. 600 that ask and never read: 3 of 33 looks were told `busy`, and a ride was matched in 3.1 s meanwhile.
- No container was killed for memory, none ended by itself in any check that looked for it (Temporal did while Postgres was away on purpose, and compose brought it back), and no secret of `.env` is in any log.

### Not checked

- Temporal at its limit without swap, and a load longer than ten minutes: whether and when it is killed (M2).
- m2 wasn't repeated on purpose.
- `down` and `up`, two copies of each service, the hidden tab, and parts back at another address: done by the integrator, not repeated here.
- Firefox, Safari, a real phone, a screen reader; k3d.
- Logs and traces beyond what a finding needed: that is the observer's.

### Observer

From the first run's logs, traces and statistics only (`observer.md` in its report folder). No blocker.

- **Major, R1: riders' places are in the traces.** matching-service's calls to location-service carried `lat` and `lng` in `http.url`: 328 of 328 spans, in 131 traces with the gateway's one, for the dispatcher's map. Status: fixed, below.
- Minor, left by decision:
  - A waiting event is one INFO line a second while Redis is away (13 lines in J6), from Spring's listener container, though an outage should be one line.
  - matching-service's death is in no service's log.
  - Closing a page makes its push stream a failed trace: 12 of the 23 failed ones.
  - In a burst 97 of 100 riders' traces don't show the pairing: it is in the trace of whoever opened the batch, without a link.
  - A driver's answer is a trace of its own, without a link to the ride's.
- Nothing else: no ERROR line, no restart, no container killed for memory, no secret, retries bounded, no activity run twice. Not seen: the traces of J5's searches (not exported), and leaks (six minutes are too short).

## The fix round (2026-12-31)

Major findings only, by decision; the minor ones stay as they are.

| | Test, failing before | Before | After | Status |
|---|---|---|---|---|
| R1 riders' places in the traces | gateway `TracesTest.whereSomebodyLooksIsNotInTheTrace`, matching-service `TraceTest.oneTracePerRide` | 328 of 328 exported searches for drivers | none with a query in 1,332 after the load and 329 after the journeys; none of the gateway's 46 | fixed |
| M1 the lost answer | `ui/tests/browser/rider.spec.ts`, "no answer to a request at all"; `qa-pages` | not shown 15 s later, 6 of 6 and 2 of 2 | shown 0.9, 1.9 and 1.9 s after a network that was away for 5, 20 and 40 s was back, and with the match when the gateway had died (once each) | fixed |
| M2 Temporal's memory | the load of `qa-load.ts`, below | about 100 KB a search | about 17 KB a search | **partly fixed** |

**M2.** `history.hostLevelCacheMaxSize: 2000` in `temporal/dynamicconfig.yaml` (the default is 128,000). Memory of the container, one lifetime of the server each:

| Searches since the start | Without the limit | With it |
|---:|---:|---:|
| 0 | 126 MiB | 77 MiB |
| 1,000 | 276 | 214 |
| 1,600 | 314 | 239 |
| 2,600 | 383 | 262 |
| 2,800 | 383 (end) | |
| 4,000 | | 293 |
| 5,200 | | 314 |
| 6,400 | | 338 |
| 7,600 | | 349 (end), no swap; the first run was at its limit, with 259 MiB in swap, after about 7,100 |

So the cache was most of it, but the memory **doesn't level off**: something else keeps about 17 KB a search. If that goes on evenly, 512 MiB are reached after some 17,000 searches (an estimate). Its cause isn't known: no heap profile was taken and no other setting tried.

**The journeys on the finished code: 9 of 9 (J0 to J8), once, 6.7 min, no retries,** after `run.sh reset`. J5.2 after 62.8 s of 65, J6.2 after 4.3 s of 20, J7.2 after 4.3 s of 12; J8: 100 of 100 matched, all told after 34.8 s of 65. Just before, J4's race with made-up ids: 737 pairs, no 408.

**J4 failed in 2 of 4 runs of this round, and the app wasn't the cause.** Its helper sends two requests except for their last bytes, and then both last bytes together. On this Mac, looking up the name `localhost` took 5 s now and then (7 of 180 pairs), so one request stood there half sent while the other one's name was
looked up, and the gateway gave it up after its 5 s for a silent phone: 408, as it should. With `127.0.0.1` it happened in 0 of 756 pairs, at the same time on the same app. The helper (`support/api.ts`) connects to the address now; the journey and its check are unchanged.

Tests of what was touched: gateway 385, matching-service 73, the page's 55 and 35 in the browser, all pass.

## A last review of the fixes (2026-12-31)

Two agents that had written none of them reviewed everything that was fixed after the first reviews. Backend and QA: nothing major. The page: **one major finding, fixed.** A driver could lose the ride they had just accepted: a look at `GET /api/driver` that was read just before the acceptance was saved, and came after
its answer, took the ride off the screen, and the page asked no more. Shown with the real phone code against a fake server, not seen on the running app. The page asks again now when the missing ride turns out to be under way (`ui/src/phone/phone.ts`; `overtaken.test.ts`, "a look that was read just before the acceptance
was saved", fails without it).

**The journeys after that, with new images on an empty system: 9 of 9, once, 6.6 min.** J5.2 after 62.9 s of 65, J6.2 after 5.4 s of 20, J7.2 after 4.3 s of 12; J8: 100 of 100 matched, all told after 31.2 s of 65.
