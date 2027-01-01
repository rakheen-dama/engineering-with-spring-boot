# QA for Benchreel (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), from `showcase/templates/qa`. They need the app, **Google Chrome** (Playwright's own
Chromium can't play H.264), and `ffmpeg`, `ffprobe`, `curl` and `docker` on the PATH.

```bash
npm ci && npx playwright install ffmpeg          # once; Playwright's ffmpeg is only for the videos of the runs
../run.sh up
npx playwright test                              # J1 to J8, 12 to 20 minutes
npx playwright test j4                           # one; J3 to J7 first upload clip A, about a minute
```

- **Run them on a quiet machine,** under `caffeinate -is`. J3 limits the bandwidth and watches the clip's clock; a build beside it would be
  what it measures. Every clip is played in real time.
- **One at a time, no retries.** They share the app, and J4 to J7 stop or kill Redis, processing-service and storage.
- Reports, with a video and a last picture of every browser, are in `reports/<date>-<env>/` (`QA_RUN` names another one). Traces of failed runs hold
  signed addresses: don't pass them on.
- **On the k3d cluster** (`../deploy/k3d.sh up`): `QA_ENV=k3d npx playwright test` runs J1, J2, J3 and J8. J4 to J7 stop or kill something and are skipped, with the reason in the report: that is tried on
  compose only. `kubectl` is needed too. `exploratory/k3d-network-policy.sh` tries who reaches whom there. The other scripts below know compose only.

## What they leave behind

Everything that was stopped is started in a `finally`, and once more at the end of the journey, which then waits until every service is ready and none
of its clips is in progress. Unfinished uploads of the journey are discarded. **Its clips stay** ("QA …" on the shelf), because Benchreel can't take a
clip down: roughly 400 MB in storage for a full run (estimated from the files' sizes). `../run.sh reset` removes them, with everything else. If a run was ended from outside, look with
`docker ps -a` and start what is down: `docker start showcase-youtube-<redis|rustfs|processing-service>-1`.

## The parts

| File | What |
|---|---|
| `support/screen.ts` | everything the journeys assume about the pages. What the contracts' test ids leave open is marked `ASSUMED` |
| `support/fixtures.ts` | `journey`: the four people, devices (each a Chrome of its own), breaking things, putting them back, clip A |
| `support/watching.ts` | the video element: events written down from before the page's first script, stalls, buffer, sound, black bars |
| `support/traffic.ts` | what a page asked the edge and the upload door, by Chrome's own clock, and the bandwidth limit |
| `support/stack.ts`, `cluster.ts` | from outside: the logs of the edge and the relay, storage, its events, Temporal, the database, the 401 counter; with docker, and on k3d with kubectl |
| `support/files.ts` | the test files, made by ffmpeg once, kept in `files/` (git-ignored, about 230 MB) and checked at every use |
| `support/api.ts`, `infra.ts`, `wait.ts`, `ready.ts`, `env.ts` | the API as a person; stop, kill, start; deadlines; is the app there; addresses |
| `support/capture.sh` | every container's log and memory, for the observer: `APP_ID=youtube support/capture.sh start\|stop <report-dir>` |

**How a criterion is kept from being met by accident**

| Criterion | Also checked |
|---|---|
| J1.1 Ines can't find the clip | she is asked first and Mara after her, until it is ready; at least one look was before that |
| J1.2 with sound | the player's output is listened to: it must be the file's own tone, 440 Hz |
| J1.3 storage can't be reached | its addresses and usual ports are tried from this machine, and the same addresses answer inside the network |
| J1.5 no black bars | all four edges, of the picture and of the player on the page |
| J1.4, J7.2 from the edge's cache | the edge's log: `HIT`, and storage wasn't asked; J7 also that storage was down from beginning to end |
| J2.1 the connection is cut | parts are half way to the door then, and the door's log has them as broken off |
| J2.2 nothing is sent | the upload door's log, over the whole step; its next lines are parts 5 to 8 |
| J2.5 404 for Tomas | Mara gets an answer to the same request |
| J2.4, J5, J6.2 one run in Temporal | Temporal's list is watched until 15 s after the last thing that could have started another: events take about 5 s |
| J3.2 only 240p after 15 s | pieces were asked for in that time |
| J3.3 the trail | compared twice a second with the pictures that reached the screen, as the browser reports them, and those with the pieces that were fetched. Where a piece was fetched in two qualities, only that tells which was shown |
| J4 jumps | with the mouse on the page's own timeline |
| J4.2 no offer for Wil | his page has had two answers about positions by then |
| J4.3 offers 1:11 | browser 2 is paused at 1:11 first (the step doesn't say so): playing on, it would rightly be past 1:14 by the time browser 1, which reports every 5 s, has heard |
| J4.5 from Postgres | the page got an answer that says so after the kill, and it is the row in the table |
| J5.2 two more events | the relay's log says that processing-service answered; `steps` counts both as announced again; fewer than 45 pieces were done after the second |
| J5.3 already published | the same made-up event starts a run once Temporal has forgotten the first; the clip's `version` is unchanged |
| J6.1 killed in the middle | storage is counted after the kill: 5 to 25 pieces |
| J6.1 the map keeps what it showed | the map at the kill against the map while the page says that processing isn't answering |
| J6.2 started again at once | the next thing after the kill; clip A has been playing since before it, and the notice is looked for while the service comes up |
| J8.1 within 60 s | each file is watched from the press of its own button, all at the same time. No wait anywhere takes an answer that comes after its deadline |
| J8.1 no request from the playlist | the same request by hand, from the network ffmpeg is on, adds exactly one to the count. `npm run checks` shows that a reader without limits does ask for that address |
| J8.2 storage has no such part | 5 MiB to the same address go in, and are found |

## Checks of the support code, without the app

`npm run checks`: the test files against ffprobe, and how names, texts, test ids and the player's events are read. Seconds, once the files are made.

## Not journeys

- `npm run more`: on the running app, like the journeys, but not of ACCEPTANCE.md. Somebody else sits down during an upload and while a clip
  plays; the watching address expires while a clip plays; after an upgrade, a clip from before plays where somebody left off. About 4 minutes.
- `exploratory/recovery.mjs`: every container killed once and started again, with the seconds until what it does works.
- `exploratory/down-up.mjs`: `run.sh down` and `up` in the middle of a clip. `exploratory/two-processing.mjs`: a second processing-service joins and dies.
- `load/watchers.mjs`: viewers who really fetch what they watch, first at a player's pace, then flat out, with uploads beside them, and the edge's memory. `viewers.mjs` and
  `outage.mjs` never fetch a piece, which is how an edge that was killed for memory went unnoticed. It wants a full shelf (`load/full-shelf.mjs` copies the ready clips,
  about a minute; `../run.sh reset` takes them away) and a fresh `down` and `up`. Two minutes.
- `load/viewers.mjs [viewers] [seconds] [pause]`: many viewers open clips and report positions. It looks for wrong or lost answers; its times mean
  something on a quiet machine only. Never beside a journey.
- `load/outage.mjs [container] [seconds away] [viewers] [seconds]`: the same viewers while a clip is transcoded and Postgres (or Redis, or video-service)
  is killed for a while: what people were told, memory, restarts, log lines, and whether anything was lost.
- `exploratory/storage.mjs`: storage, the upload door, the keys, the edge, the events and Temporal's file, without our services:
  `../run.sh infra`, then `node exploratory/storage.mjs [door|keys|watching|events|address|temporal …]`. About 3 minutes; it kills storage and
  restarts Temporal, so never beside anything else. `exploratory/s3.mjs` signs the calls.
