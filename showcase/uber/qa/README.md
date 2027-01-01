# QA for Kerbline (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), from `showcase/templates/qa`. They need the app and `docker` on the PATH.

```bash
npm ci && PLAYWRIGHT_SKIP_BROWSER_GC=1 npx playwright install --only-shell chromium ffmpeg      # once; without the variable it deletes other projects' browsers
../run.sh up
npx playwright test                              # J0 to J8, one after the other
npx playwright test j4                           # one
QA_ENV=k3d npx playwright test                   # on the k3d cluster (../deploy/k3d.sh up): J0 to J4, and J7
```

- **On a quiet machine,** under `caffeinate -is`: several limits are 4 to 6 s. An error that contains `setup:` is the machine's or the test's fault, not the app's.
- **One at a time, no retries.** They share the app, and J5 and J6 kill parts of it.
- **On k3d** nothing is killed and there is no crowd: the report shows J5, J6 and J8 as skipped, with the reason. The journeys look at the pods and the database through `kubectl`.
- Reports, with a video and a last picture of every person's screen, are in `reports/<date>-local/` (`QA_RUN` names another one). `QA_PROJECT` and `BASE_URL` name another project or address.
- J0 isn't of ACCEPTANCE.md: the page and the API are there.

## Before and after each journey

**Before:** every container runs and is healthy, both partners answer, the city's drivers are at home, nobody has a ride, the three drivers have pressed "I'm back", and nobody is on duty in
the journey's area any more (a page that was closed is forgotten after 30 s). **Afterwards,** passed or not: what was killed is started again, the browsers are closed, the road is cleared. Then every journey checks **the books**, over all its offers and
rides: nobody had two at once. And that **no container ended by itself**: compose brings a crashed one back, so `RestartCount` and `StartedAt` are compared.

If a run was ended from outside: `docker start showcase-uber-<service>-1`.

## How it is measured

| File | What |
|---|---|
| `support/books.ts` | **"never two at once"**, from the times in the database: an offer is open from `offered_at` to the earlier of `answered_at` and `expires_at`, a driver has a ride from `matched_at` to `ended_at` |
| `support/infra.ts` | docker, or on k3d kubectl (`cluster.ts`), and `rides`, `offers`, `drivers` through psql. The database's times are compared with each other only, never with this machine's clock |
| `support/api.ts` | the API as one person; `sameMoment`: every request has a connection of its own and has sent all but its last byte, then the last bytes go out in one go |
| `support/people.ts` | riders, drivers and the dispatcher at their screens. "On duty": a position was answered with 204; "asked": the screen shows the offer **and** `offers` has it; "matched": the rider's screen shows it with the driver |
| `support/screen.ts` | **everything the journeys know about the pages**: the contracts' test ids, and what the UI does where those leave something open |
| `support/fixtures.ts` | `journey`: a browser context for each person, killing and starting, the end |
| `support/road.ts` | clearing the road, and a driver's phone without a screen for the scripts |
| `support/geo.ts`, `wait.ts`, `ready.ts`, `env.ts` | places by `vectors/regions.json`; deadlines; is everything there; addresses |
| `support/capture.sh` | every container's log and memory, for the observer: `APP_ID=uber support/capture.sh start\|stop <report-dir>` |

How a criterion is read where that isn't obvious:

- **J2.3:** the second tab was open before the ride: a new one shows the ride at once and has no form.
- **A limit is watched from the press,** not from the answer to it; one that is over when it is looked at fails, whatever the screen shows.
- **J3.2:** Eli stands nearest, so he would have been asked first. Then Dee declines and 6 s pass: he isn't asked last, either.
- **J5.3:** that nobody was offered Ben's old ride says something only if matching-service works again: after the 15 s Ada requests, and Eli or Dee, both free, is asked within J1.1's 6 s.
- **J4.2:** first through the API, after the offer's end, because its card has left the screen by then. Then on the screen: Dee presses in the last second, and the network brings it 0.2 s after the end.
- **J4.4:** which of the two last bytes goes out first alternates.
- **J7.2:** `restingUntil` and the driver's row are looked at every 250 ms, from before the outage until after the match.
- **J8:** judged by the city's `startedAt` and `settledAt`, and again by the rows of `rides`; "ever" is until the last ride is over. The 100 requests came "at the same moment" if their `requested_at` lie within 3 s: an estimate, reasoned in the spec; the run prints what it was.

## Can they fail?

- `npm run checks`: the support code by itself, with what is right and what isn't. Seconds.
- `npm run checks:ui`: the journeys with the real page (`../ui/dist`, built before) on the fake's API: do the names of both fit? About 3 minutes.
- `npm run checks:journeys`: the journeys themselves against `checks/fake/`, a small Kerbline after the contracts with a stand-in for `docker`. Whole, all pass; with one thing broken (a second open offer, a doubled ride, an offer
  that stays on the screen, …: the list is in `checks/journeys.ts`) the journey about it must fail, for that reason, and leave nothing stopped. It says nothing about the app. The scripts below are tried the same way. About 15 minutes, four at a time (`QA_AT_ONCE`).

## Not journeys

On the running app, nothing beside them. Each ends with 1 if something was wrong; if the app isn't there or isn't whole they refuse, with 2.

| | |
|---|---|
| `node load/burst.ts [riders=25,50,100] [drivers=150] [silent %=20] [what to kill] [seconds away]` | bursts, one after the other, and a small table: matched, first offer, p50, p95, last; then never two at once |
| `node exploratory/postgres-away.ts` | Postgres away for 20 s, with a ride and a search open |
| `node exploratory/kafka-away.ts [seconds]` | Kafka away: requests wait |
| `node exploratory/temporal-away.ts` | Temporal away: an open offer can be accepted, a new request is closed after its minute |
| `node exploratory/one-redis-away.ts` | one of three servers away: what needs it waits, the rest goes on |
| `node exploratory/matching-crash.ts [times=2]` | a request at the moment of a crash of matching-service reaches a driver within 13 s (gap 15) |
| `node exploratory/new-address.ts [temporal,postgres,ride-service]` | each comes back at another address: a search reaches a driver within 15 s of its start |
| `node exploratory/copies.ts [riders=60]` | two copies of each service but the city; the second ones die in the middle of a burst |
| `node exploratory/hidden-tab.ts [seconds=75]` | a driver's page in a hidden tab of a real Chrome (`CHROME`) |
| `npm run explore -- down-up` | `run.sh down` and `up` in the middle of a search; and after them a search reaches a driver within 13 s |
| `npm run explore -- screens` | takes the README's pictures |
| `node exploratory/qa-audit.ts [minutes back=60]` | the tables as a whole: what is wrong in them, if anything. Also on k3d (`QA_ENV=k3d`); the other scripts know compose only |
| `exploratory/k3d-network-policy.sh` | k3d only: who reaches whom, and who must not |
