# QA for Fellmark (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), from `showcase/templates/qa`. They need the app and `docker` on the PATH.

```bash
npm ci && PLAYWRIGHT_SKIP_BROWSER_GC=1 npx playwright install --only-shell chromium ffmpeg      # once; without the variable it deletes other projects' browsers
../run.sh up
npx playwright test                              # J1 to J8, about 15 minutes (estimated)
npx playwright test j4                           # one
```

- **On a quiet machine,** under `caffeinate -is`. J4 watches a marker by the second, and a button must be pressed between two positions. A page that drew no frame for 0.4 s
  is noted on the test ("slow"); an error that begins with `setup:` is the machine's or the test's fault, not the app's.
- **One at a time, no retries.** They share the app, and J5 to J7 kill parts of it.
- Reports, with a video and a last picture of every device, are in `reports/<date>-local/` (`QA_RUN` names another one).
- On compose, or with `QA_ENV=k3d` on the k3d cluster (`../deploy/k3d.sh up`): `support/stack.ts` breaks and reads things through docker, `support/cluster.ts` the same
  through kubectl. The other scripts in `exploratory/` know compose only, and `k3d-*.sh` k3d only. `QA_PROJECT` and `BASE_URL` name another project or address.

## What they leave behind

Before each journey every container of the project must run and be healthy, Kafka and storage too: else it fails with `setup:`. Afterwards, passed or not, what was killed is started again first, then
the friendships are put back (ada with ben, ada with dunja), then the browsers are closed. Then every journey checks **the books**: each activity saved on
the shards is in `efforts` once and as it is, and all 40 boards are the sums of it. And that **no container ended by itself**: compose brings a crashed one back, so `RestartCount` and `StartedAt` are compared,
also of those the journey killed, from its own start of them on. The rides stay: Ada gets about a dozen, Ben one. `../run.sh reset` removes them.
If a run was ended from outside: `docker start showcase-strava-<service>-1`.

## How it is measured

| File | What |
|---|---|
| `support/rider.ts` | gives the browser a position every 2 s, presses buttons 0.6 s after one, stands still around each, and **remembers what it gave**: the truth for "lost" and "saved". `lost`, `lostInCrash` compare a copy with it, point by point |
| `support/journal.ts` | the phone's IndexedDB, read beside the app |
| `support/live.ts` | Ben's poll answers as his page got them; every place the marker was at, written down in the page; `notOnce`, `longestStill` |
| `support/boards.ts` | the boards added up here from rows (`efforts`, or the shards' `activities`). `Watch` asks for all 40 all the time and holds each answer against the rows of that moment, so a partial board is found however short it was there |
| `support/geo.ts` | distance and time by `contracts/recording.md`, held against its vectors |
| `support/clock.ts` | a phone whose clock is wrong: `Date` and the positions' time |
| `support/screen.ts` | **everything assumed about the pages.** What the contracts leave open is marked `ASSUMED` |
| `support/fixtures.ts` | `journey`: devices (a browser context each), killing and starting, the end |
| `support/api.ts`, `stack.ts`, `wait.ts`, `ready.ts`, `env.ts` | the API as an athlete; docker, psql, storage; deadlines; is everything there; addresses |
| `support/capture.sh` | every container's log and memory, for the observer: `APP_ID=strava support/capture.sh start\|stop <report-dir>` |

How a criterion is read where that isn't obvious:

- **J5.3** until 30 s after the start, week and month may be what the rows were up to 5 s before: they are merged and kept that long (`contracts/redis.md`). Day and all-time get no such allowance, and at 30 s nobody does:
  then all 40 equal the sums of the shards' `activities`, with what was saved while Redis was away. Once a board has answered 200, anything else it answers is wrong.
- **J8.2** the server may answer 413 and hang up while the 2 MB are still on their way, and then the answer is sometimes lost with the connection. After a connection
  that was reset within 2 s it is asked again, twice at most, and the log says how often. A hang isn't repeated.
- **J8.3** "the browser's clock" is `Date` and the time of its positions; the service worker's and `performance.timeOrigin` stay right.

J3.1 loses answers with Playwright's `route`: it sees the page's `/api` calls beside a service worker **as long as the worker doesn't answer them itself** (`checks/worker.spec.ts` tries both).

## Can they fail?

- `npm run checks`: the support code by itself, with what is right and what isn't. Seconds.
- `npm run checks:journeys`: the journeys themselves against `checks/fake/`, a small Fellmark after the contracts with a stand-in for `docker`. Whole, all eight pass; with one thing broken
  (a lost point, an event counted twice, a partial board, a marker that hangs, a stranger who can look, …: the list is in `checks/journeys.ts`) the journey about it must fail, for that reason,
  and leave nothing stopped. It says nothing about the app.

## Not journeys

On the running app, nothing beside them. Each ends with 1 if something was wrong. The scripts first look for the same as the journeys (the app, its project, everything healthy) and refuse otherwise, with 2.

| | |
|---|---|
| `node load/crowd.ts [phones] [seconds] [what to kill] [seconds away]` | many phones save (twice, cut off, chunks in any order), share live and follow; then the books, point by point. People of its own, `qa-crowd-…`, who stay: `../run.sh reset` |
| `node exploratory/postgres-away.ts` | Postgres away for 20 s: 503s, following and boards go on, half a ride stays |
| `node exploratory/copies.ts` | two copies of activity-, live- and leaderboard-service under the crowd; the second ones die in the middle |
| `node exploratory/stalled-phones.ts` | 60 uploads that fall silent, then 60 readers that stop reading: does everybody else get feed and boards |
| `node exploratory/kafka-lost.ts` | Kafka loses all it has while friendships change, then Redis does too: nobody withdrawn sees a friend, each ride counts once. Leaves Kafka on an empty folder until the next `../run.sh up` |
| `node exploratory/started-without.ts` | every service started while Redis, then Kafka, then Postgres is away |
| `node exploratory/archive-killed.ts` | activity-service killed again and again while it archives, and activities deleted meanwhile |
| `npm run explore` | two tabs recording; `run.sh down` and `up` in the middle of a ride (`npm run explore -- two-tabs`) |
