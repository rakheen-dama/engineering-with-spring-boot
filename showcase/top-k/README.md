# Dueslip: what the libraries lend most, right now

The final version of the [top-k lesson](../../system-designs/top-k/README.md): only the approaches the lesson concluded are right, built as a product,
with a UI and one-command startup.

Every time a desk, a kiosk or a library van lends a book, Dueslip counts it. Anyone can watch which titles go out most: in the last 60 minutes, today, this month, ever. The counts are exact, because
authors are paid by them, and the board always says how far counting got.

The library network, its 600 titles and their authors are made up by us.

| | | |
|---|---|---|
| ![The board](docs/screens/board.png) | ![A title's panel](docs/screens/title.png) | ![A day's sheet](docs/screens/sheet.png) |
| **Board:** the first titles, and how far counting got | A title, in every window and on the last seven days | **Sheets:** an hour, day or month that is over |
| ![The counting room](docs/screens/counting.png) | ![The desks](docs/screens/desks.png) | ![Counting has stopped](docs/screens/stopped.png) |
| **Counting room:** does counting keep up? | **The desks:** not Dueslip, they play the libraries | Counting has stopped, and the board says since when |

![The wall screen](docs/screens/wall.png)
**The wall screen** changes the window every 15 seconds. On a phone the same list is [one column](docs/screens/phone.png).

![Behind the scenes](docs/screens/behind-the-scenes.png)
**Behind the scenes,** on every screen: what the backend did, the last calls, and a link to each one's trace.

The pictures were taken by `qa/exploratory/screens.ts` on the running app; the journeys keep videos and a last picture of every page with their report (`qa/reports/`).

## Run it

```bash
cd showcase/top-k
./run.sh up              # builds the images, starts everything, waits until ready, prints the URLs
./run.sh up --no-build   # the same with the images already there
./run.sh down            # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| Dueslip | http://localhost:31100 (`/?wall=1` for a big screen) |
| API docs (every service) | http://localhost:31100/swagger-ui.html |
| Jaeger (traces) | http://localhost:31130 |
| Postgres, Redis, Kafka | 127.0.0.1:31120, 31121, 31122 (passwords in `.env`, generated on the first `up`) |

Needs Docker, Python 3 (for `run.sh`), a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`).
Only one showcase app runs at a time: `up` refuses while another is running and names it; `./run.sh up --replace` stops it first.

**Try it:** open *The desks*, lend 200 books a second, and watch the board. Take the van out of reach for a minute and bring it back. Lose the next five answers: the desks hand the same loans in
again, and the counting room shows the repeats. Then press *Compare the books*. `docker kill showcase-top-k-loan-counter-1` stops counting: the board says so, and goes on where it was after
`docker start showcase-top-k-loan-counter-1`.

**On Kubernetes:** `deploy/k3d.sh up` installs it on the local k3d cluster, at http://top-k.localhost:38080, with one pod of each service and Valkey in Redis' place.
[`deploy/DEPLOYMENT.md`](deploy/DEPLOYMENT.md) has the charts, what was and wasn't tried there, the production plan (never installed), a runbook and a cost estimate.

## Architecture

```mermaid
flowchart LR
  D["desks (stand-in)<br/>40 branches and a van"] -- loans, with a pass --> GW[gateway :31100]
  P[Pages] -- every 2 s --> GW
  GW --> LI[loan-ingest]
  GW --> TT[top-titles]
  LI -- "a request is one transaction" --> K[(Kafka<br/>loans)]
  K --> LC[loan-counter]
  LC --- PG[("TimescaleDB<br/>loans_0 to loans_3")]
  LC -- the lists, every 2 s --> K2[(Kafka<br/>top-titles.snapshots)]
  K2 --> TT
  TT --- R[("Redis<br/>top:*")]
```

| Part | Owns | Does |
|---|---|---|
| **gateway** | – | The one entry point: the UI from its jar, and the API |
| **loan-ingest** | the topic `loans` | Checks a desk's pass and its loans, and writes them down, all or none. Goes on while counting is down |
| **loan-counter** | four shard databases, the topic `top-titles.snapshots` | Counts, and publishes every list. Nobody calls it |
| **top-titles** | Redis `top:*`, the catalogue | Answers readers, one read each. Goes on with the last figures while counting is down |
| **desks** | database `desks` | Not part of Dueslip: lends books, and keeps its own books of them |

[`contracts/`](contracts/README.md) has every path, event, key, table, error code and limit.

**From a desk to the board.** A request of up to 500 loans is one Kafka transaction, and its 202 means that they are all there. loan-counter adds up what it reads for a second, then writes each shard
once: the counts, which requests they came from and how far it read, in one transaction. Every 2 s it merges the four shards' first thousand titles and sends the lists on. A reader costs one read from Redis.

**Counted once.** A desk that got no answer sends the same request again under the same key. Each shard counts the first copy it sees, for 8 days. Nothing older than 7 days is taken, so no repeat outlives its key.

**"Counted up to 14:03:07"** means: every loan that was answered before that moment is in the figures. loan-counter notes the time, asks Kafka where each partition ends, open transactions included, and
claims that time only once it has read and written up to there. If anything holds it up, the time stands still.

**A sheet is final** a week after its hour, day or month ended. Until then it says how many loans came in late.

## The choices (in short)

Each is the lesson's tested answer; [ORIGIN.md](ORIGIN.md) has the assumptions, when to switch, and the 17 gaps closed on the way.

| Concern | Kept | Lesson |
|---|---|---|
| Many readers | lists computed once, kept in Redis | episode 2 |
| Counting is down | the last figures, with their time | episode 3 |
| Write cost | summed for a second | episode 4 |
| A crash | the position is saved with the counts | episode 5 |
| Late loans | counted when they were lent | episode 6 |
| Shards | by title, four databases, merged | episode 7 |
| Day, month, ever | rollup tables | episode 8 |
| The last 60 minutes | a running sum | episode 9 |
| The same request again | one transaction in, one copy counted | episode 11 |

## Production defaults

- Config from environment variables only ([`.env.example`](.env.example)); `run.sh` generates every secret into `.env`.
- Errors are ProblemDetails with a `code`; bad input is named, never repeated back.
- Liveness, readiness and Prometheus on a management port of each service's own; JSON logs with the trace id; traces to Jaeger.
- Waiting is bounded: 1 s for a Kafka producer or a database connection, 0.5 s for Redis, 4 s for handing in, 8 s for anything through the gateway.
- Requests at once are limited, handing in and reading apart, so a burst of desks can't take the board away. One more is refused with 503 `busy`, before anything is read or written.
- A desk's pass and the services' tokens are in no log, trace or error.
- An outage is one line in the log when it begins and one when it ends. loan-counter's names the shards that don't answer, or Kafka, and the cause.
- A database user for each service, and one Redis user that may touch `top:*` only. The desks reach nothing but the front door.
- The desks' screen and the counting room are off unless `DEMO` and `COUNTING_ROOM` are on, as compose sets them.

## Measured

Apple M1 Pro, Docker Desktop (13 GB, 10 CPUs), everything on this one machine, other projects' work stopped meanwhile (`quiet.sh`), 2027-01-01. Single runs unless it says otherwise;
the scripts are in `qa/`. "Counted" is the time until the board has every loan, after the last answer or, where something was away, after its return.

| | |
|---|---|
| `up` on an empty system with the images there | ready after 25 to 33 s, the stand-in's first loans included (8 times); twice, when the laptop was slower, after 43 and 53 s |
| `down` / `up` with kept data | 10 s / 17 s |
| The journeys J1 to J8 | each passed alone; then all eight in one run on a fresh system three times, 8 of 8 each time: 10.4, 9.7 and 10.7 min |

**What the journeys measured on the way** (alone, then the three full runs):

| | Limit | |
|---|---:|---|
| 20,000 loans of 2,000 titles in 1,000 requests over 50 connections (J1) | – | handed in within 8.5, 5.9, 6.0 and 10.6 s, none told `busy` |
| loan-ingest killed under 2,000 loans a second, and started at once (J5.3) | – | the last answer other than 202 came 14.6, 13.4, 15.5 and 20.0 s after the kill; then exact |
| One shard closed for 30 s under 500 loans a second (J6.1) | 60 s | counted 13.0, 13.1, 12.9 and 13.1 s after it was open again |
| Postgres killed for 40 s (J6.2) | 60 s | counted 13.3, 12.6, 12.8 and 12.7 s after its start |

**Beyond the journeys** (`qa/exploratory/`, `qa/load/`), starting from a fresh system. Every time the board was exact, the shards' tables agreed with each other (`audit.ts`), nothing was
`incomplete`, and no container was killed for memory:

| Under 500 loans a second | Meanwhile | Counted |
|---|---|---:|
| Postgres frozen for 30 s | every request gets its 202; the board says `stopped` after 9.5 s | 3.9 s |
| Kafka frozen for 30 s | 503 `not-recorded` within 5 s; `stopped` after 8.7 s | 3.0 s |
| Redis frozen for 30 s | every request gets its 202; the board is a 503 | 3.1 s |
| loan-counter frozen for 30 s | every request gets its 202; `stopped` after 8.7 s | 2.5 s |
| loan-counter killed ten times, 2 to 11 s apart | every request gets its 202 | 17.4 s |
| loan-ingest killed ten times, 2 to 12 s apart | 502 and 503, sent again until they got a 202 | 3.3 s |
| Kafka killed ten times, 5 and 20 s apart | 503, sent again | 2.2 s |
| Two copies of every service but the desks, the second ones killed under 1,000 loans a second | one 502, sent again | 1.6 s |
| `down` and `up` in the middle of 2,000 loans a second | away for 30.5 and 37.4 s (twice) | 2.0 and 3.1 s |

- **100,000 loans at once** (1,000 requests over 50 connections): handed in within 6.8 s, 14,700 a second, none told `busy`; a 202 took 311 ms in the median and 594 ms for the slowest
  hundredth; counted 3.9 s after the last one. The board was never more than 4.4 s behind.
- **A gap** of an hour three days ago makes that day, its month and *ever* `incomplete`, and nothing else. A record that nobody can read makes everything `incomplete` that the last 7 days are in, and
  counting goes on behind it.
- **Midnight** with 200 loans a second coming in: the new day was on the board 1.7 s after it, every loan was on the day it was lent, and 30 more from yesterday's last second came in later on yesterday's sheet. (In a zone
  where it was midnight at a full hour, `exploratory/compose.other-zone.yaml`.)
- No password, token or pass was in any log or trace: 51 secrets looked for in all of them after every run.

**Do the indexes on changing counts grow?** Every loan moves its title in the order of five tables, so old index entries pile up. 35 minutes at 1,000 loans a second over 20,000 titles, popular
ones far more often: 200 rounds of autovacuum per table and shard, enough for the curve to go flat. 2,100,000 handed in, 2,100,000 counted.

| Minute | A publication takes | The day's index by count, all shards | Ever's | Dead rows, each table |
|---:|---:|---:|---:|---:|
| 5 | 47 ms | 2.2 MB, 22,000 rows | 1.6 MB | 1,700 |
| 15 | 52 ms | 2.9 MB, 23,500 rows | 2.2 MB | 2,300 |
| 25 | 46 ms | 3.0 MB | 2.3 MB | 4,600 |
| 34 | 45 ms | 3.1 MB | 2.3 MB | 3,900 |

It levels off, so nothing was tuned: TimescaleDB's image already has autovacuum look every 10 s. Minutes 5 and 34 had the laptop to themselves; the slowest publications around them took 105 and 113 ms.
While other builds ran beside it, one took 2.9 s, and the board was 4 s behind.

## Ports and memory

| Port | |
|---|---|
| 31100 | gateway: UI, `/v1`, `/api` |
| 31120 / 31121 / 31122 | Postgres / Redis / Kafka |
| 31130 / 31131 | Jaeger UI / OTLP |
| 31101–31103, 31140 | loan-ingest, loan-counter, top-titles, desks (`bootRun` only) |
| 31150–31154 | management ports (inside the compose network) |
| 31190 | Vite dev server |

All on 127.0.0.1.

| Container | `mem_limit` | JVM heap | Right after `up` | After the journeys | Highest seen |
|---|---|---|---|---|---|
| gateway | 448m | 192m | 218 MiB | 351 MiB | 382 MiB |
| loan-ingest | 448m | 192m | 260 MiB | 297 MiB | 362 MiB |
| loan-counter | 640m | 320m | 271 MiB | 245 MiB | 298 MiB |
| top-titles | 384m | 160m | 230 MiB | 267 MiB | 282 MiB |
| desks | 384m | 128m | 222 MiB | 244 MiB | 247 MiB |
| postgres | 512m | – | 132 MiB | 131 MiB | 285 MiB |
| kafka | 768m | 384m | 399 MiB | 431 MiB | 748 MiB |
| redis | 128m | – | 13 MiB | 14 MiB | 15 MiB |
| jaeger | 384m | – | 15 MiB | 74 MiB | 238 MiB |
| **Total** | **4 GiB of limits** | | **1.7 GiB** | **2.0 GiB** | |

Measured with `docker stats`: averages of the fresh starts and of the first two full runs; the highest of what was seen every 10 s in everything under "Measured". The gateway's grows in the first burst of 2,000
loans a second, while its heap does, and then stays: over the 35 minutes above it reached 381 MiB after 15 and didn't move again. Kafka's highest is mostly the system's file cache, which it gives back
(Kafka itself had 515 MiB). A second copy of a service needs as much again.

## Development

```bash
./run.sh infra                                          # everything but the five services
set -a; . ./.env; set +a
export DEMO=true COUNTING_ROOM=true TRACING_SAMPLING=1.0 OPENING_FIGURES=../contracts/data/opening.csv
./gradlew -p showcase :top-k:loan-ingest:bootRun        # from the repo root; each service in its own terminal
cd ui && npm run dev                                    # http://localhost:31190;  npm run dev:mock needs no backend
```

Tests: `./gradlew -p showcase :top-k:<module>:build`, with Docker running. The services are tested against real TimescaleDB, Redis and Kafka, with the others played by stubs; `e2e-tests` checks the
contracts (`contractsTest`) and runs the main flow once through everything. The user journeys are Playwright specs in [`qa/`](qa/README.md), from [ACCEPTANCE.md](ACCEPTANCE.md).

## Known limits

**Not in the product**
- Returns and renewals aren't counted, and a wrong loan can't be taken back.
- No sign-in. The board and the sheets are public; the counting room shows numbers only, and should stay off elsewhere.
- A desk's pass has no end. A single desk can be blocked (`BLOCKED_DESKS`); a new key ends every pass at once.
- Lists hold 1,000 titles. Below that a title says "not among the first 1,000".
- Boards and sheets that lost loans say `incomplete` for good. Putting that right is the office's work, outside this app.
- Tried in Chromium only.
- On a network that says nothing at all (not one that is cut), a press on another window shows only a pale line until the page gives up after 5 s.
- With the keyboard, "Behind the scenes" comes after all 100 rows of the board.
- A day or month from before Dueslip began is a sheet with 0 loans that says "final".
- The wall shows 20 titles, on a 4K screen too.

**Counting**
- A desk that seals one loan into two requests has it counted twice. A refused request must not be split and sent under a new key: an earlier copy may already count.
- **The number of shards is fixed by the first loan,** and so is the time zone. loan-counter doesn't start with others.
- With another number of partitions, loan-ingest goes on taking loans, and loan-counter isn't ready and says why in its log.
- A very popular title has one partition and one shard. Reading that partition is the limit.
- One shard down stops the whole board, and counting on the other three.
- The shards are read one after the other: titles on different ones may be a second apart. `countedUpTo` holds for all.
- A sheet's `countedUpTo` can go back by about a second between two answers of the same revision. Both are true, and the figures are the same.
- `countedUpTo` holds while the servers' clocks agree to 250 ms. A clock of loan-counter's that jumps ahead and back leaves it in the future until real time catches up; by more than 8 days, it also clears keys that are still needed.
- A first start on a topic that has already lost records marks everything `incomplete`.
- If Kafka loses the end of its log, and new loans have passed the old position before loan-counter looks, nothing notices.
- Readiness stays up if counting stands still for another reason than Kafka or a shard; the board says so all the same.

**When parts fail**
- After a crash of loan-counter nobody counts for up to 10 s, until Kafka gives its partitions away.
- A loan-ingest that starts under 2,000 loans a second on one CPU needs 13 to 20 s until it takes them: 7 to 12 s to start, and its first questions to Kafka take longer than the second they
  have. It then logs once that Kafka isn't answering, which isn't Kafka's fault. A start without load can log that too (once, for 4.6 s).
- Right after such a start, answers to desks can take up to 4.7 s, close to the 5 s after which the gateway gives up with a 504.
- After a crash of loan-ingest without a restart, counting waits 10 to 12 s for Kafka to end what was left open.
- Two loan-ingests need numbers of their own (`INGEST_INSTANCE`). With the same one they end each other's transactions, and desks get 503.
- If the shards are wiped, wipe Redis too: revisions begin at 1 again, and Redis takes only higher ones. `./run.sh reset` does both, and an open page has to be loaded again.
- With two top-titles and a Redis that restarted between them, a direct reader of the API can see one step back until the next list. The page drops it.
- top-titles works on 16 title pages at once, and one more is told `busy`. A title page is a 503 if one of the seven days is missing in Redis.
- A desk line that was cut for about three hours at 2,000 loans a second can't be sealed within a minute any more (an estimate; 8.6 s were measured after 30 minutes).
- A press on *The desks* that is carried out after its 5 s could undo a newer one; the page shows it at its next question.
- An answer through the gateway can take 8 s to its first byte, and more to its last.
- loan-counter's line names what didn't answer when the outage began. What else goes away before it is over mostly isn't said, and if a shard takes connections but fails at its work, the line has the cause and not the shard. If counting already waits for a reason of its own,
  publishing that then fails for another one isn't said either. With two copies of loan-counter, one that isn't publishing can say late or not at all that an outage is over, and then leaves out the next one of the same shard. The board itself always says `stopped`.
- A Kafka that is there but far too slow isn't one line: loan-counter logs an error for every record that ran out of time (37 in one run).
- top-titles answers 503 for the first 1 or 2 s after a start, until it is connected to Redis, and logs nothing about it.
- The desks log that their database isn't answering when only their five connections are all in use, as in the first second of a fresh start.
- At the first start, Kafka logs some `OutOfOrderSequenceException`s and Postgres a few errors of TimescaleDB's scheduler. No loan was lost by it.
- What a client puts into the query of an address is in the traces as it came. Nothing of Dueslip's belongs there; a desk's pass goes into its header.
- The desks' readiness checks their database, not their tables.

**Locally**
- One Kafka node: a lost disk loses loans that weren't counted yet. The four shards share one server and one CPU: they show the merge, not more speed.
- Kafka's broker is 4.2.2, on purpose: [ORIGIN.md](ORIGIN.md), "Changed on purpose".
- Copies of `.env` and the volumes belong together: a volume keeps the passwords it was made with.
- The journeys fit twice into the first 1,000 places of a board, not a third time without `reset`.
- Jaeger keeps the newest 5,000 traces; of the desks' loans one in a hundred is traced.

## Lesson and sources

- Lesson module: [`system-designs/top-k`](../../system-designs/top-k/README.md), with its episodes, contracts, measurements and sources.
- [ORIGIN.md](ORIGIN.md): what was kept, dropped and fixed. [PLAN.md](PLAN.md): the plan this was built from.
