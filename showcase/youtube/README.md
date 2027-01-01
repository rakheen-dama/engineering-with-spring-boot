# Benchreel: clips from the workbench that keep playing

The final version of the [youtube lesson](../../system-designs/youtube/README.md): only the approaches the lesson concluded
are right, built as a product, with a UI and one-command startup.

A potter, a bike mechanic or a joiner films a step at the bench and uploads it. People learning the craft watch at home, then
carry on at the bench, on another device and often on poor wifi. Two kinds of people use it: **makers**, who upload and want to
know what is happening to their file, and **learners**, who want a picture that never freezes and a clip that starts where
they stopped.

> **Not for production as it is: there is no sign-in.** A switcher between four people stands in for one, and whoever can open the
> page can act as any of them. It is off unless `DEMO_PEOPLE=true` (which compose sets); then every call that needs a person is
> refused. One class in the gateway, `PeopleSwitcher`, has to be replaced by one that checks a token from an identity provider.

Pictures of every screen, and videos of every browser, are taken during the journeys and kept with their report (`qa/reports/`).

## Run it

```bash
cd showcase/youtube
./run.sh up              # builds the images, starts everything, waits until ready, prints the URLs
./run.sh up --no-build   # the same with the images already there
./run.sh down            # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| Benchreel | http://localhost:31100 |
| API docs (every service) | http://localhost:31100/swagger-ui.html |
| Temporal (each clip's run) | http://localhost:31127 |
| Jaeger (traces) | http://localhost:31130 |
| Postgres | localhost:31120 (password in `.env`, generated on the first `up`) |

Needs Docker, Python 3 (for `run.sh`), a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`).
Only one showcase app runs at a time: `up` refuses while another is running and names it; `./run.sh up --replace` stops it first.

**Sample clips.** An empty shelf gets four, within a few minutes of `up` and without holding it up (`build/samples.log` says how far it is).
`samples.py` makes them with ffmpeg's own test sources (a test pattern, colour bars, a Mandelbrot zoom, a cellular automaton), with
processing-service's image, and uploads them the way the page does. So nobody's film is in here, and there is no rights question.

**Try it:** open the test pattern as Ines, and slow the browser down in its developer tools: the picture gets coarser and goes on, and
the trail under it shows where. Stop somewhere, open a second browser as Ines, and the shelf offers to go on there. Then become Mara, upload
a video of your own, and watch the piece map fill. Close the tab in the middle of an upload, come back and choose the same file: only the
rest is sent. *Behind the scenes* at the bottom shows the API calls, their traces, and what the backend did.

**On Kubernetes:** `deploy/k3d.sh up` installs it on the local k3d cluster, at http://youtube.localhost:38080, with one pod of each service and Temporal from its own chart
(http://temporal.localhost:38080). [`deploy/DEPLOYMENT.md`](deploy/DEPLOYMENT.md) has the charts, what was and wasn't tried there, the production plan (never installed; S3 and a CDN in place of storage and the edge), a runbook and a cost estimate.

## Architecture

```mermaid
flowchart LR
  B[Makers and learners] -- page, /api --> GW[gateway :31100]
  B -- the file, in parts --> D[upload door :31123]
  B -- playlists, pieces --> E[edge :31140<br/>keeps what it has served]
  GW --> V[video-service<br/>clips, uploads, positions]
  GW -- how far a clip is --> P[processing-service<br/>ffmpeg]
  D --> S[(storage<br/>RustFS, S3 API)]
  E --> S
  V --- DB[(Postgres)]
  V --- R[(Redis)]
  V -- opens and finishes uploads --> S
  S -- a file is complete --> L[event relay] --> P
  P <-- which step is next --> T[Temporal]
  P -- reads the file,<br/>writes the pieces --> S
  P -- may I start? published --> V
```

The upload door and the edge are one nginx container; they face the public and are the only ways to storage.

| Part | Owns | Does |
|---|---|---|
| **gateway** | – | The one entry point: the UI from its jar, the API, and who is calling. No video passes through it |
| **video-service** | database `videos`, Redis | Clips and their status, signed addresses for uploading and watching, saved positions |
| **processing-service** | the runs in Temporal, the published files | Opens strangers' files with ffmpeg: checks, cuts, transcodes, publishes. On networks without a way out |
| **edge**, **event relay** | a cache | Stand in for a CDN and a queue |

[`contracts/`](contracts/README.md) has every path, status, event, error code and header. [`docs-media.md`](docs-media.md) has the ffmpeg
commands and what they were checked against.

**From a file to a clip.** video-service signs an address for each part of 5 MiB, and the browser sends the parts straight to
storage. When the last is in, storage announces the file, and processing-service starts one run for it. The run asks video-service
whether there is anything to do, checks the file, cuts it, and makes each piece of 4 seconds in each quality as a task of its own,
three at a time. If the service dies, the tasks that were running are done again, and no others.

**From a clip to a screen.** The page gets one signed address that opens every file of one clip for six hours. The player picks a
quality for each piece by the bandwidth it measures. Every 5 seconds it reports where it is, to Redis; Postgres gets it within 5 more.

## The choices (in short)

Each is the lesson's tested answer; [ORIGIN.md](ORIGIN.md) has the assumptions and when to switch.

| Concern | Kept | Lesson |
|---|---|---|
| What to publish | three qualities, in pieces of 4 s, sound once on its own | episodes 2, 3 |
| A worker that dies | one task per piece and quality, on Temporal | episode 4 |
| Handing files on | keys, never bytes | episode 4b |
| An upload that breaks off | parts straight to storage; going on from what storage has | episode 5 |
| The same event twice, or never | one run per clip, which asks first; and a look every 30 s for clips nobody announced | episode 6 |
| Many people opening one clip | details in Redis, replaced at every change | episode 7 |
| Many people watching one clip | an edge that keeps published files, behind signed addresses | episode 8 |
| Two devices | a viewing number from the server decides which report counts | episode 9 |

## Files from strangers

- Four kinds of file are opened (MP4/MOV, Matroska/WebM, AVI, MPEG-TS), never a playlist, and ffmpeg may read files only, no addresses.
- At most 500 MB, 10 minutes and 1920×1080, all checked before anything is cut. Time, memory, output size and threads are limited for every
  run of ffmpeg, which starts with an empty environment.
- processing-service runs without root, without capabilities and with a read-only file system, on a network with no way out, where neither
  Postgres nor Redis is.

## Production defaults

- Config from environment variables only ([`.env.example`](.env.example)); `run.sh` generates every secret into `.env`.
- Errors are ProblemDetails with a `code`; bad input is named, never repeated back.
- Liveness, readiness and Prometheus on a management port of each service's own; JSON logs with the trace id; traces to Jaeger.
- Each layer waits longer than the one inside it: storage 5 s, the gateway 10 s, the browser 12 s.
- Waiting is bounded. The gateway works on 200 requests at once, the services on 100 each, and refuse one more with 503 `busy` before
  anything is written down. One service may hold 90 of the gateway's places.
- A caller token per link between two services, and each opens only its own paths. Every service has its own key to storage, for its own
  prefixes.
- An outage isn't a failure: while storage or video-service is away, a clip waits, for up to 24 hours. Trouble of our own, such as a full
  disk, is tried again as well. Only a file that ffmpeg refuses, or a clip whose step was killed or whose runs failed five times, ends with a refusal.
- An outage is one line in the log when it begins and one when it ends, from whoever notices, however many requests see it.
- No signed address and no token is in a log or a trace.

## Measured

Apple M1 Pro, Docker Desktop (13 GB, 10 CPUs), everything on this one machine, 2026-12-19. Single runs, unless it says otherwise; the
scripts are in `qa/`.

| | |
|---|---|
| `up` on an empty system with the images there | 16 to 19 s (5 times) |
| From the end of an upload until the clip can be watched: 12 s / 60 s / 90 s of video | about 5 s / 16 s / 26 to 40 s |
| `down` and `up` in the middle of a clip | every service ready 17.5 to 17.7 s after `up` began, the clip 25.2 to 27.1 s; 47 tries for 45 pieces (twice) |
| processing-service killed in the middle of a clip | ready after 5.4 to 6.3 s, the clip after 23.4 to 26.4 s, with 46 to 48 tries for 45 pieces (4 times) |
| Storage gone for two minutes in the middle of a clip | the clip is ready 23 to 31 s after it is back (5 times) |

About 5 s of the second line are storage's: it looks at its events every 5 s.

**Every container killed once** (SIGKILL) and started again after 3 s; the seconds from its start until what it does worked again:

| gateway | video-service | processing-service | temporal | postgres | redis | storage | edge, relay, jaeger |
|---|---|---|---|---|---|---|---|
| 8.1 | 9.2 | 4.0 | 1.0 | 1.2 | 0.6 | 0.3 for uploads, 3.3 through the edge | 0.3 or less |

**A second processing-service** that shares the work volume joined in the middle of a clip: no piece was lost. Both worked on the next clip, and
when one was killed, the other finished it with 48 tries for 45 pieces.

**200 viewers** open clips and report where they are every 5 s, while a clip of 60 s is transcoded:

| | Nothing wrong, 60 s, nothing transcoded | Postgres gone for 35 s of 150 | Redis gone for 20 s of 100 |
|---|---|---|---|
| Clips opened | 1,207 | 2,314, and 1,069 told `database-unavailable` | 1,623 |
| Positions reported | 2,400 | 4,715, all answered: Redis has them | 3,990, of them 851 told `positions-unavailable` |
| Median / 95 of 100 within, for a report | 7 / 15 ms | 4 / 12 ms | 4 / 10 ms |
| Processes that died or restarted | none | none | none |
| The clip | – | ready 14.5 s after Postgres was back, 45 tries for 45 pieces | ready before Redis was back, 45 tries |
| Lines in the logs about it | – | 8 from all services | 2 |
| Every saved position is the newest viewing's last one | yes | yes | yes |

## Ports and memory

| Port | |
|---|---|
| 31100 | gateway: UI and `/api` |
| 31123 | the upload door: signed parts, nothing else |
| 31140 | the edge: signed watching |
| 31120 / 31121 | Postgres / Redis |
| 31126 / 31127 | Temporal / its UI |
| 31130 / 31131 | Jaeger UI / OTLP |
| 31101, 31102, 31141 | the services and storage's API (`bootRun` and `./run.sh infra` only) |
| 31150–31152 | management ports (inside the compose networks) |
| 31190 | Vite dev server |

| Container | `mem_limit` | JVM heap | After the journeys | Highest seen |
|---|---|---|---|---|
| gateway | 448m | 192m | 244 MiB | 292 MiB |
| video-service | 512m | 224m | 340 MiB | 383 MiB |
| processing-service | 1536m | 256m, and ffmpeg three times | 341 to 608 MiB | 657 MiB; more with files made to need it ("Known limits") |
| postgres | 384m | – | 54 MiB | 54 MiB |
| redis | 96m | – | 12 MiB | 13 MiB |
| rustfs (storage) | 384m | – | 41 MiB | 169 MiB, with 20 viewers and then flat out |
| temporal | 384m | – | 138 MiB | 154 MiB |
| edge | 256m | – | 34 MiB | all of it, 93 MiB of which it needs (below) |
| storage-events | 32m | – | 9 MiB | 9 MiB |
| jaeger | 384m | – | 79 MiB | 110 MiB |
| **Total** | **4.3 GiB of limits** | | **1.3 to 1.5 GiB** | |

Measured with `docker stats`, every 10 s during the journeys and about every 3 s under load.

**Why the edge has 256 MB when nginx needs 4.** What it writes into its cache waits in memory until it is on the disk, and the kernel can't take that
back. In a burst it lets 60 to 70 MB pile up before the first of it is written. With a limit of 64 MB the edge was killed for that in some runs, and
the uploads on their way went with it. `qa/load/watchers.mjs` has 20 viewers fetch what they watch at a player's pace and then everything, 16 files at once, from more clips than
the cache holds, with files of 40 MB going up through the same container:

| Edge | Memory it can't give back, at most | Files fetched | Asked for twice | Uploads of 40 MB | Killed |
|---|---|---|---|---|---|
| 64 MB | 37 to 47 MiB of 64 | 8,307 to 9,783 | 0 | 76 to 114 | not in these 3 runs, but 4 and 6 times within a minute in two others |
| 256 MB | 61 to 76 MiB of 256 | 10,850 to 14,024 | 0 | 79 to 122, none broke off | never: 6 runs, and 5 rounds of the two others |

"The two others" are a minute at that pace and then every file once, as `qa/exploratory/edge-full.mjs` fetches them. Whether an edge dies is luck; how much it holds isn't, so the
check fails when that is over half of the limit. Hardest of all, 64 files at once, held 93 MiB of 256. The rest of the limit fills with copies of files, which the kernel gives back.

**Disk.** The edge's cache has 512 MB, and more for some seconds: nginx makes room every 10 s, so a burst of
50 MB/s took it to 1,050 MB at most.
Storage keeps the original and the published files: a full run of the journeys leaves about 0.7 GB. The work volume needs about 1.1 GB
for one file of 500 MB while it is cut, and up to three are cut at a time, so allow 3.3 GB [estimate]; it is empty in between. In production,
size that volume by slots times the largest file.

## Development

```bash
./run.sh infra                                          # everything but the three services; storage's API on 31141
set -a; . ./.env; set +a
export DEMO_PEOPLE=true MAX_FILE_SIZE=500MB MAX_CLIP_LENGTH=10m RETRY_PAUSE_MAX=30s TRACING_SAMPLING=1.0
export PRLIMIT= CHOOM=                                  # on a Mac, which has neither: ffmpeg then runs without limits
./gradlew -p showcase :youtube:video-service:bootRun    # from the repo root; each service in its own terminal
cd ui && npm run dev                                    # http://localhost:31190
```

Tests: `./gradlew -p showcase :youtube:<module>:build`, with Docker running and `ffmpeg` on the PATH. The services are tested against real Postgres, Redis,
RustFS and Temporal, with the others played by stubs; `e2e-tests` checks the contracts and runs the main flow once through
everything. The user journeys are Playwright specs in [`qa/`](qa/README.md), from [ACCEPTANCE.md](ACCEPTANCE.md).

## Known limits

**Not in the product**
- **No sign-in** (see the top).
- **A clip can't be taken down or changed.** It is the first thing to add, and more than a button: addresses that were handed out work for up to
  six hours, the edge keeps copies, and a run may be under way.
- Every ready clip is public. No subtitles. At most 720p and 30 pictures a second; HDR looks flat.
- Originals are kept, next to what is published. New qualities later need them.

**Uploads**
- Going on with an upload compares the size and the first and last MiB. A file that differs only in between passes for the same one.
- If storage opens an upload but its answer is lost, that upload stays there, empty. In production a lifecycle rule removes such ones.

**Watching**
- The edge begins with an empty cache whenever it starts. If it dies while storage is away, clips stop until storage is back.
- A signed address works for whoever has it, until it expires. The token is MD5, which is what nginx's module knows.
- A position that was saved less than 5 seconds before Redis died is lost.
- Viewing numbers come from the server, but a report isn't checked against the numbers that were given out. Somebody who calls the API with a made-up
  huge one blocks their own position in that clip: every real report after it counts as older. With a sign-in, it's only ever their own.

**Processing**
- When something on our side goes wrong, or storage is away, a clip is tried again for 24 hours before anybody is told. Until then My bench says
  what it's waiting for, and nobody is alerted.
- ffmpeg runs in the service's own container. Somebody who broke out of ffmpeg could reach storage, Temporal and video-service. A sandbox
  or a small virtual machine per file is still missing.
- A maker with a very large file can make others wait: clips share three slots. Each clip has at most 12 pieces in the queue, so they take turns.
- AVI, MPEG-TS, fragmented MP4 and browser recordings don't say how long they should be. One that was cut off is published as a shorter clip, without a word.
- Three files at once that are made to need much memory bring processing-service close to its limit: 1,480 of 1,536 MiB, with nothing killed.
- A clip whose step is killed five times, for example because another file used up the memory, is refused as too demanding, although it is fine.

**Locally**
- Temporal is its development server, which isn't meant for production. One storage node, plain HTTP, and the secrets in `.env`.
- Copies of `.env` and the volumes belong together: a volume keeps the passwords it was made with.
- If `up` is interrupted while the sample clips are made, the rest isn't made later. `./run.sh reset` starts over.
- Jaeger keeps the newest 5,000 traces.

## Lesson and sources

- Lesson module: [`system-designs/youtube`](../../system-designs/youtube/README.md), with its episodes, contracts, measurements and sources.
- [ORIGIN.md](ORIGIN.md): what was kept, dropped and fixed. [PLAN.md](PLAN.md): the plan this was built from, with the documentation it was
  checked against.
