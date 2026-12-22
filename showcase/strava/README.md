# Fellmark: record where there is no signal, follow a friend, see who went furthest

The final version of the [strava lesson](../../system-designs/strava/README.md): only the approaches the lesson concluded
are right, built as a product, with a UI and one-command startup.

Runners and cyclists press start, put the phone away, and expect the run to be there afterwards, whatever the network did. Friends can
follow live, and leaderboards show who went furthest today, this week, this month and ever.

> **Not for production as it is: there is no sign-in.** A switcher between a few people stands in for one, and whoever can open the
> page can act as any of them. It is off unless `DEMO=true` (which compose sets); then every call that needs a person is
> refused. One class in the gateway, `AthleteSwitcher`, has to be replaced by one that checks a token from an identity provider.

| | |
|---|---|
| ![Recording a ride on the phone](docs/screens/record.png) | ![Following a friend, 10 s behind](docs/screens/follow.png) |
| **Record:** the phone's own figures, and whether friends can follow | **Follow:** the marker runs 10 s behind, so it never jumps or stops |
| ![The feed](docs/screens/feed.png) | ![An activity with its route](docs/screens/activity.png) |
| **Feed:** friends who are out on top, then activities with their outlines | **Activity:** the route, the figures, and what the backend did |
| ![The leaderboards](docs/screens/boards.png) | ![Friends](docs/screens/friends.png) |
| **Boards:** run or ride, a region, a window, and one's own place | **Friends:** ask, accept, withdraw; send a companion out |

The pictures were taken by `qa/exploratory/screens.spec.ts` on the running app; the journeys keep videos and a last picture of every
browser with their report (`qa/reports/`).

## Run it

```bash
cd showcase/strava
./run.sh up              # builds the images, starts everything, waits until ready, prints the URLs
./run.sh up --no-build   # the same with the images already there
./run.sh down            # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| Fellmark | http://localhost:31100 |
| API docs (every service) | http://localhost:31100/swagger-ui.html |
| Jaeger (traces) | http://localhost:31130 |
| Postgres | localhost:31120 (passwords in `.env`, generated on the first `up`) |

Needs Docker, Python 3 (for `run.sh`), a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`).
Only one showcase app runs at a time: `up` refuses while another is running and names it; `./run.sh up --replace` stops it first.

**Try it:** record a ride as Ada, with the simulated course if you aren't moving. Open a second browser as Ben and follow her: the marker runs ten seconds
behind, and never stops. Then switch the first browser offline in its developer tools, close the tab, open it again: the ride goes on.
Finish it, and it says "On this phone, waiting for signal" until you are online. As Ben, send a companion out under *Friends* and follow them.
*Behind the scenes* at the bottom shows the API calls, their traces, and what phone and backend did.

**On Kubernetes:** `deploy/k3d.sh up` installs it on the local k3d cluster, at http://strava.localhost:38080. [`deploy/DEPLOYMENT.md`](deploy/DEPLOYMENT.md) has the
charts, the production plan (never installed), a runbook and a cost estimate.

## Architecture

```mermaid
flowchart LR
  P["Athletes' phones<br/>the page: recorder, journal"] -- the finished ride, in chunks --> GW[gateway :31100]
  P -. live points, best effort .-> GW
  F[Friends] -- feed, following, boards --> GW
  C["companions<br/>(stand-in: other phones)"] --> GW
  GW --> A[activity-service]
  GW --> L[live-service]
  GW --> B[leaderboard-service]
  A --- PG[("Postgres<br/>4 shards")]
  A -- routes older than 3 months --> S[("storage<br/>RustFS, S3 API")]
  A -- outbox --> K[(Kafka)]
  K -- friendships --> L
  K -- activities --> B
  L --- R1[("Redis live:*")]
  B --- R2[("Redis board:*")]
  B --- PG2[("Postgres<br/>leaderboard")]
```

| Part | Owns | Does |
|---|---|---|
| **The page** | its journal, until the server has answered | Records without asking anybody, and saves when it can. [`contracts/recording.md`](contracts/recording.md) |
| **gateway** | – | The one entry point: the UI from its jar, the API, and who is calling |
| **activity-service** | databases `activity_0` to `activity_3`, bucket `routes` | The lasting record: people, friendships, activities, routes |
| **live-service** | Redis `live:*` | Who is out and where. Disposable: a ride loses nothing when it is down |
| **leaderboard-service** | database `leaderboard`, Redis `board:*` | Adds up who went how far. It may lag, and never shows half a board |
| **companions** | journals on a volume | Not part of Fellmark: the other athletes, with the same contract as the page |

No service calls another: they hear of each other through Kafka. [`contracts/`](contracts/README.md) has every path, event, key, error code and limit.

**From a ride to the feed.** The page writes each button press to IndexedDB at once, and the points every 8 to 10 seconds. When the ride is
finished it sends them in chunks of 1,000, each with its position, and then says how many there must be. Every request may be repeated, in any
order. The server adds up time and distance itself, packs the route to a few bytes a point, and saves it with an event in one transaction. Only after
that answer does the phone forget its copy.

**From the feed to a board.** The event goes from the outbox to Kafka. leaderboard-service keeps its own small copy of each activity, adds the athlete's sums up again, and writes
them to Redis. So an event that comes twice, a ride that becomes a run, and a deleted one all end in the right sum.

**Following.** The phone sends its newest points when it has them, and friends poll every 2 seconds with a cursor: each point comes once, also one that was overtaken on
its way. The marker is drawn where the friend was 10 seconds ago, between two points that are both there.

## The choices (in short)

Each is the lesson's tested answer; [ORIGIN.md](ORIGIN.md) has the assumptions and when to switch.

| Concern | Kept | Lesson |
|---|---|---|
| Pauses | the route is cut at each | episode 2 |
| The friends' feed | a cursor, merged over the shards | episodes 3, 7 |
| No signal, a dead battery | a journal on the phone; the phone's copy counts | episodes 4, 9 |
| A lost answer | ids and positions from the phone; every request may be repeated | episode 5 |
| Millions of points | packed routes, months as partitions, old ones in object storage | episodes 6, 7b |
| Following live | polling with a cursor, drawn 10 s behind | episodes 8, 8b |
| Telling other services | an outbox, then Kafka | episode 10 |
| Leaderboards | sorted sets, made again from a table, a board per day | episodes 11, 11b, 12 |

## Production defaults

- Config from environment variables only ([`.env.example`](.env.example)); `run.sh` generates every secret into `.env`.
- Errors are ProblemDetails with a `code`; bad input is named, never repeated back.
- Liveness, readiness and Prometheus on a management port of each service's own; JSON logs with the trace id; traces to Jaeger.
- Waiting is bounded: 1 s for a database connection, Redis, or a try at storage; 5 s for a service; 30 s for a whole exchange. The gateway works on 200 requests at once, the
  services on 100 each, and one more is refused with 503 `busy` before anything is written down. One service may hold 60 of the gateway's places, and requests
  that can take long (with a body, or for a route) 30 of those.
- Copies of a service share the work: the gateway picks one at random for each new connection, and a connection lives 30 s at most.
- A phone that goes silent in the middle of a request gives its place back after 5 s, one that trickles after 15 s.
- An outage is one line in the log when it begins and one when it ends, from whoever notices.
- A token per link between the gateway and a service. A database user per service, Redis keys by user, and one storage key for one bucket.
- The stand-ins reach the gateway like any phone, and nothing behind it. Fellmark's own network has no way out.
- Dates, sizes, orders and counts of everything a phone sends are checked before anything is written down.

## Measured

Apple M1 Pro, Docker Desktop (13 GB, 10 CPUs), everything on this one machine, other projects' work stopped meanwhile
(`quiet.sh`), 2026-12-20, and again on the final images on 2026-12-22. Single runs unless it says otherwise; the scripts are in `qa/`.

| | |
|---|---|
| `up` on an empty system with the images there | ready after 18 to 26 s, the people and their ten days seeded 2 to 7 s later (10 times) |
| `up` with kept data / `down` | 15 to 21 s / 12 to 13 s (3 s when it is already running). Seeding finds everything there and adds nothing |
| The journeys J1 to J8 | each passed alone; then all eight in one run on a fresh system four times, 8 of 8 each time: 9.7 and 9.3 min, and on the final images 10.1 and 9.2 min |
| `down` and `up` in the middle of a shared ride | 31 s away; the ride goes on, friends follow again, no point lost |

**What the journeys measured on the way** (the four full runs):

| | |
|---|---|
| A crash in the middle of a ride (J2) | 1 of 30 positions not in the journal, and that one comes back from the browser when the page opens again |
| A friend's marker (J4) | moves 11.2 to 11.4 s after the friend opens the page, then never still for more than 71 ms; again 1.3 to 2.9 s after the network is back |
| Redis back, empty (J5) | the first board 2.0 to 3.1 s after its start; 207 to 278 answers of 503 before it, never a partial board |
| Kafka back (J6) | the ride counted 15.3 to 16.5 s after Kafka's start; a correction on all 16 boards after 4.9 to 5.3 s |
| Archiving (J7) | 4 to 50 s after saving (the job runs every minute); with storage away, figures and outline after 2.4 s; the full route 2.0 to 2.2 s after storage is back |

**Every container killed once** (SIGKILL), with 15 phones saving, sharing and following, and started again 8 s later
(`qa/load/crowd.ts 15 24 <container> 8`): in all ten runs every ride was there point by point, each counted once, all 40
boards were the sums, and each outage was one line in the log of each service that noticed it. Nothing ended by itself and
nothing was killed for memory.

| Killed | What phones were told meanwhile |
|---|---|
| gateway | nothing (no connection) |
| activity-service | saving and the feed: 502; following and boards went on |
| live-service | following: 502; saving went on |
| leaderboard-service | boards: 502 |
| Postgres | saving and the feed: 503 `database-unavailable`; following and boards went on |
| Kafka | nothing: events waited in the outbox |
| Redis | following: 503 `live-unavailable`; boards: 503, then `being-rebuilt` |
| storage, Jaeger, companions | nothing |

**More outages, beyond the journeys** (`qa/exploratory/`, `qa/load/`): each with every ride there, counted once, and every board right afterwards.

| | |
|---|---|
| Postgres away for 20 s under 60 phones | 1,157 rides saved, 488 chunks told `database-unavailable` and sent again; back 0.5 s after its start |
| activity-service killed while 40 phones save | 571 rides, 333 requests answered 502 and sent again |
| activity-service killed 4 times while it archives, activities deleted meanwhile | 180 old routes in storage, no old partition left, no copy of a deleted one |
| Kafka loses all it has while friendships change, then Redis too | nobody who was withdrawn could follow (288 polls); those accepted meanwhile could after 8.7 s; Redis' copy whole 24.7 to 29.7 s after its start |
| Every service started while Redis, Kafka or Postgres was away | without Redis or Kafka every service starts; without Postgres the two with a database end and compose starts them again (3 and 2 times). All ready 0.2 s (Kafka), 1.8 s (Redis), 16 s (Postgres) after it is back |
| Two copies of activity-, live- and leaderboard-service, then the second ones killed in the middle (twice: kept data, a fresh system) | 369 and 398 rides on two copies, 400 and 406 with the second ones killed; both copies of live-service answered 385 to 415 of 800 polls and updates, both of activity-service 798 to 1,532 requests. Before the gateway spread connections, the second live-service got none |
| 60 uploads stalled halfway at the gateway | 30 took every place there is for uploads and got 408 after 5.0 to 5.1 s, the other 30 `busy` at once; feed, friends, boards and who is out were never refused, the slowest answer 166 ms |
| 60 readers that stopped in the middle of a route of 50,000 points | feed, friends, boards and who is out never refused; the slowest answer 435 ms (feed), boards and who is out at most 64 ms. Before the gateway gave routes half of a service's places, the feed was `busy` for up to 5.1 s |

## Ports and memory

| Port | |
|---|---|
| 31100 | gateway: UI and `/api` |
| 31120 / 31121 | Postgres / Redis |
| 31122 | Kafka |
| 31123 | storage's S3 API |
| 31130 / 31131 | Jaeger UI / OTLP |
| 31101–31104 | the services (`bootRun` only) |
| 31150–31154 | management ports (inside the compose network) |
| 31190 | Vite dev server |

All on 127.0.0.1.

| Container | `mem_limit` | JVM heap | Right after `up` | After the journeys | Highest seen |
|---|---|---|---|---|---|
| gateway | 448m | 160m | 208 MiB | 259 MiB | 349 MiB |
| activity-service | 512m | 256m | 250 MiB | 264 MiB | 313 MiB |
| live-service | 384m | 128m | 229 MiB | 243 MiB | 274 MiB |
| leaderboard-service | 448m | 192m | 249 MiB | 287 MiB | 291 MiB |
| companions | 384m | 128m | 207 MiB | 190 MiB | 209 MiB |
| postgres | 512m | – | 104 MiB | 111 MiB | 178 MiB |
| kafka | 768m | 384m | 345 MiB | 387 MiB | 419 MiB |
| redis | 128m | – | 12 MiB | 5 MiB | 15 MiB |
| rustfs (storage) | 384m | – | 17 MiB | 17 MiB | 27 MiB |
| jaeger | 384m | – | 17 MiB | 49 MiB | 74 MiB |
| **Total** | **4.25 GiB of limits** | | **1.6 GiB** | **1.8 GiB** | |

Measured with `docker stats` every 3 to 10 s in 15 runs: the journeys and every outage above; the gateway's highest, 349 MiB, came later, in
QA's runs with 60 phones (`qa/QA.md`). The highest is at most 78% of its limit (gateway).
A second copy of a service needs as much again.

## Development

```bash
./run.sh infra                                          # everything but the five services
set -a; . ./.env; set +a
export DEMO=true ARCHIVE_CRON='0 * * * * *' TRACING_SAMPLING=1.0
./gradlew -p showcase :strava:activity-service:bootRun  # from the repo root; each service in its own terminal
cd ui && npm run dev                                    # http://localhost:31190;  npm run dev:mock needs no backend
```

Tests: `./gradlew -p showcase :strava:<module>:build`, with Docker running. The services are tested against real Postgres, Redis, Kafka and
RustFS, with the others played by stubs; `e2e-tests` checks the contracts (`contractsTest`) and runs the main flow once through
everything. The user journeys are Playwright specs in [`qa/`](qa/README.md), from [ACCEPTANCE.md](ACCEPTANCE.md).

## Known limits

**Not in the product**
- **No sign-in** (see the top).
- **The phone is a web page.** A browser stops getting positions once the screen is off, and after five minutes in a hidden tab Chrome may slow live updates and saving to one a minute. A real product
  would be a native app with the same contract. Tried in Chromium only, with simulated positions: no Safari, no Firefox, no real phone.
- No privacy zone around home, and no check for a car ride saved as a run.
- No map behind the route: it is drawn on squares, and nothing is fetched from elsewhere.
- Days are UTC days, on every board.

**Recording and saving**
- A crash costs up to the last ten seconds.
- Times are the phone's clock. If it is set back during a ride, positions are dropped until it has caught up again, and the page goes on saying
  "Recording" (set back an hour: the rest of the ride is lost). If it jumps forward, the jump counts as moving time; distance and boards stay right.
  A native app would count time with the phone's monotonic clock (`qa/QA.md`, m1 and m2).
- A ride that Fellmark refused stays on the phone as a file to save; the page can't remove it.
- At most 50,000 points and 1,000 button presses in one activity, not older than a year.
- Many routes of 50,000 points opened at the same moment may get `busy` for a while.
- A save that answers `database-unavailable` may have worked: if the connection broke during the commit nobody knows. The phone repeats it, which is safe.

**Following**
- A friend's phone whose clock is off by more than a few seconds is drawn too early or too late. After a pause the marker glides to where the ride went on.
- If live-service dies while it copies the friendships, following can stay "being put together" for up to a minute.
- A withdrawn friendship reaches live-service through Kafka. Until live-service has read it, the friend can go on following: about 3 s after a
  restart of live-service, about 15 s if Kafka was away too (`qa/QA.md`, m4). Activities and routes are never shown meanwhile: activity-service decides those.
- live-service doesn't know people. As long as there is no sign-in, somebody who invents ids could fill the Redis that the boards are in too.
- If Kafka and Redis lose everything together, friends may read "not out" for up to a minute.

**Leaderboards**
- An athlete who moves keeps their old activities on the old country's board.
- An activity that Kafka lost before leaderboard-service had read it counts on no board until it is changed.
- An event that Kafka refuses for good holds up the events of its shard behind it.

**When parts fail**
- One shard that is away fails the feeds that need it.
- The gateway has room for three services that don't answer at once. With four, the page itself may be refused.
- Each failed start without Postgres (activity- and leaderboard-service end, and compose starts them again) logs an `ERROR` with its stack trace.
- A phone that reads at 16 KB/s or less can look silent and be cut off. The gateway looks at its time limits when bytes move, so they can run up to 5 s over.

**Locally**
- Archiving runs every minute, not nightly.
- One Postgres, one Kafka and one storage node, plain HTTP, and the secrets in `.env`. All four shards are in the one Postgres.
- Copies of `.env` and the volumes belong together: a volume keeps the passwords it was made with.
- Jaeger keeps the newest 5,000 traces.
- The gateway finds copies of a service by compose's DNS, not by their readiness: a copy that has just started can be asked before it is
  ready, and `/api/system/health` may read DOWN for about a second meanwhile (seen once, 2026-12-22). On Kubernetes a Service lists ready copies only.
- A new build of the page shows on the second load: the first comes from the page's own cache.

## Lesson and sources

- Lesson module: [`system-designs/strava`](../../system-designs/strava/README.md), with its episodes, contracts, measurements and sources.
- [ORIGIN.md](ORIGIN.md): what was kept, dropped and fixed. [PLAN.md](PLAN.md): the plan this was built from.
