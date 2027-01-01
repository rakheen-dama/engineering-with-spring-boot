# QA for Dueslip (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), with its limits as they stand there. They need the app on a fresh stack, and `docker` on the PATH.

```bash
npm ci && PLAYWRIGHT_SKIP_BROWSER_GC=1 npx playwright install --only-shell chromium ffmpeg      # once; without the variable it deletes other projects' browsers
../run.sh reset && ../run.sh up
npx playwright test                              # J1 to J8, one after the other, about 10 minutes
npx playwright test j4                           # one
QA_ENV=k3d npx playwright test                   # on the k3d cluster (../deploy/k3d.sh up): J1, J2 and J4
```

- **On a quiet machine,** under `caffeinate -is`: the limits are seconds. An error that begins with `setup:` is the machine's or the test's fault, not the app's.
- **In order, one at a time, no retries.** They share the app, and J5 to J8 kill parts of it. J1 needs an empty last hour: a second run needs a `reset`, or an hour without loans, and a third one never fits into the 1,000 places (ACCEPTANCE.md, "How the limits add up").
- Not in the 5 minutes before midnight in London: a journey that would begin then waits until it is over.
- **On k3d** the report shows J3 and J5 to J8 as skipped, with the reason: they stop or kill a part, or close a shard, and that is tried on compose only. Kubectl takes docker's place for the shards and for looking at the
  pods, and the desks' key comes from the cluster's Secret. Start again with `../deploy/k3d.sh down` and `up`: J1 needs an empty last hour there, too.
- Reports, with a video and a last picture of every page, are in `reports/<date>-<env>/` (`QA_RUN` names another one). `BASE_URL`, `QA_PROJECT` and `QA_ZONE` name another address, project or time zone; the desks' key comes from `../.env` or `DESK_PASS_KEY`.

## Before, during and after each journey

**Before:** every container runs and is healthy, every service is ready, the desks lend nothing and have handed in everything, and the board is live.
**During:** somebody asks for all four boards twice a second. Whatever a journey is about, no answer may go back in revision or `countedUpTo`, tell two stories under one revision, name a state that its own times deny, cover another span than its `computedAt` says, have its rows out of order, or a total that isn't theirs.
**Afterwards,** passed or not: what was killed is started again, a closed shard is opened, the desks are put to rest. Then the journey's loans are compared **once more**, so that a loan that is counted again later is noticed too; the totals of boards and sheets must have grown by exactly what the journey and the desks handed in; no board and no sheet may be `incomplete`; the sheets must be those of the network's calendar; and **no container may have ended by itself**: compose brings a crashed one back, so `RestartCount` and `StartedAt` are compared.

If a run was ended from outside: `docker start showcase-top-k-<service>-1`, and for J6 `ALTER DATABASE loans_2 WITH ALLOW_CONNECTIONS true` as postgres.

## How it is measured

| File | What |
|---|---|
| `support/truth.ts` | **the truth:** every loan that was handed in, counted per window by code that shares nothing with the product; what a snapshot says that isn't so |
| `support/times.ts` | the windows, sheets, states and lines in the network's time, worked out again from the contracts' words and held against their vectors |
| `support/board-watch.ts` | the four boards, twice a second. **"Counted"**: of each window the first snapshot whose `countedUpTo` is later than the last 202's `acceptedAt`. It is compared **once**, never until it fits |
| `support/page-watch.ts` | a script in the page that looks after every change and ten times a second: rows missing, blank or in another element, a board that goes back. What the page should show is what it was told: the same revision's answer |
| `support/desk.ts` | a desk: passes, requests, 502 and 503 sent again with the same key and the same text. `Rush`: so many loans a second, each due at its time, whatever becomes of the ones before |
| `support/shards.ts` | psql in its container: who holds which title, closing and opening a shard; and Kafka's hash, to choose titles on every shard |
| `support/infra.ts`, `cluster.ts`, `fixtures.ts`, `screen.ts` | docker, and on k3d kubectl; `journey`; **everything the journeys know about the pages** |
| `support/loans.ts`, `api.ts`, `wait.ts`, `ready.ts`, `env.ts` | which titles and how many loans; the API; deadlines; is everything there; addresses |
| `support/capture.sh` | every container's log and memory, for the observer: `APP_ID=top-k support/capture.sh start\|stop <report-dir>` |

How a criterion is read where that isn't obvious:

- **"The board says `stopped`"** (J5 to J7) means the API's answer and the open page, both within the limit, and the page's line word for word.
- **"Every request still gets its 202"** (J5.1, J6): while the part is away, not once it is back. 5 s are allowed for one answer.
- **J1.1, "right for each of these titles that they list":** a title may be missing from a full list only if it belongs below its last row. Else a list that has lost a shard would pass.
- **J1.3:** if the whole burst came with one publication, no title had a chance to move. Then one overtakes others afterwards, and the page is watched as before. The run says so.
- **J3.1, "when counted":** without a limit there; 30 s, as in J1. So is J7.2's "counts once": 60 s.
- **J5.1, "between 10% and 90%":** from the shards themselves, right after the kill.
- **J6, "never a list with a quarter missing":** in every answer of the outage and after it, each shard has titles, and at least half as many as before.
- **J7.3:** the stand-in's word isn't enough. The board's 600 titles must also add up to the opening figures and what the desks say they handed in.
- **J8.2, "the last figures":** whole answers, the four boards, the list and every sheet, are compared with those from before; also the first ones that come.
- **Beyond ACCEPTANCE.md,** and marked so in the code: J1 also looks for the loans of the 1,000 titles that no board shows; J3 also sends a *new* request ten times at once, because the one it repeats has long been counted by then.

## Can they fail?

- `npm run checks`: the support code by itself, with what is right and what isn't, and the contracts' vectors. Seconds.
- `npm run checks:journeys`: the journeys against `checks/fake/`, a small Dueslip after the contracts with a stand-in for `docker`. Whole, all pass; with one thing broken (it counts twice, loses a loan, goes back a revision, drops a shard's titles, says `live` while it stands still, …: the list is
  [`checks/cases.ts`](checks/cases.ts)) the journey about it must fail, **for that reason**, and leave nothing stopped. The scripts below are tried the same way. It says nothing about the app. About 35 minutes, three at a time (`QA_AT_ONCE`); names choose some: `node checks/journeys.ts j5 "j1 whole"`; `change-of-day` runs only when it is named, a few minutes before a full hour.
- `npm run checks:ui`: the journeys with the real page (`../ui/dist`, built before) on the fake's API: do the names of both fit? About 3 minutes.
- `npm run checks:shards`: QA's SQL and the closing of a shard, on a TimescaleDB of its own in the app's image, with loan-counter's own migrations. Half a minute. `node checks/shards.ts checks/fake/V999__other-names.sql` changes them, and must fail.

## Not journeys

On the running app, nothing beside them. Each ends with 1 if something was wrong; if the app isn't there or isn't whole they refuse, with 2. They need free places on the boards: after a `reset`, not after the journeys, if several are run.

| | |
|---|---|
| `node exploratory/frozen.ts [postgres,kafka,redis,loan-counter] [seconds=30]` | frozen instead of killed, under 500 loans a second |
| `node exploratory/ten-kills.ts [loan-counter,loan-ingest,kafka] [times=10]` | ten kills in a row, some before the service is ready again |
| `node load/burst.ts [loans=100000] [connections=50] [loans a request=100] [readers=0]` | 100,000 loans at once; several sizes by commas; a table |
| `node exploratory/copies.ts` | two of each service but the desks; the second ones die in the middle |
| `node exploratory/down-up.ts` | `run.sh down` and `up` in the middle of a burst |
| `node exploratory/change-of-day.ts` | midnight with loans coming in; its head says how to have one at any full hour |
| `node exploratory/incomplete.ts [unreadable]` | a gap makes the right boards and sheets `incomplete`, and no others; `unreadable` puts a record into Kafka that nobody can read, and needs a `reset` afterwards |
| `node exploratory/screens.ts` | the README's pictures (`../docs/screens/`) |
| `node exploratory/audit.ts` | the shards' own tables agree with each other. After everything else. Also on k3d (`QA_ENV=k3d`) |
| `node exploratory/qa-handing-in.ts` | odd requests, sizes, keys, passes and bodies, and that each loan taken is counted once. Also on k3d, through the Gateway |
| `exploratory/k3d-network-policy.sh` | k3d only: who reaches whom, and who must not |
