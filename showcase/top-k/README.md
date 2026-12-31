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
- An outage is one line in the log when it begins and one when it ends.
- A database user for each service, and one Redis user that may touch `top:*` only. The desks reach nothing but the front door.
- The desks' screen and the counting room are off unless `DEMO` and `COUNTING_ROOM` are on, as compose sets them.

## Measured

<!-- DRAFT: to be filled by the integration. -->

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

<!-- DRAFT: memory table to be filled by the integration. -->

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

**Counting**
- A desk that seals one loan into two requests has it counted twice. A refused request must not be split and sent under a new key: an earlier copy may already count.
- **The number of shards is fixed by the first loan,** and so is the time zone. loan-counter doesn't start with others.
- With another number of partitions, loan-ingest goes on taking loans, and loan-counter isn't ready and says why in its log.
- A very popular title has one partition and one shard. Reading that partition is the limit.
- One shard down stops the whole board, and counting on the other three.
- The shards are read one after the other: titles on different ones may be a second apart. `countedUpTo` holds for all.
- `countedUpTo` holds while the servers' clocks agree to 250 ms. A clock of loan-counter's that jumps ahead and back leaves it in the future until real time catches up.
- A first start on a topic that has already lost records marks everything `incomplete`.
- If Kafka loses the end of its log, and new loans have passed the old position before loan-counter looks, nothing notices.
- Readiness stays up if counting stands still for another reason than Kafka or a shard; the board says so all the same.

**When parts fail**
- After a crash of loan-counter nobody counts for up to 10 s, until Kafka gives its partitions away.
- After a crash of loan-ingest without a restart, counting waits 10 to 12 s for Kafka to end what was left open.
- Two loan-ingests need numbers of their own (`INGEST_INSTANCE`). With the same one they end each other's transactions, and desks get 503.
- If the shards are wiped, wipe Redis too: revisions begin at 1 again, and Redis takes only higher ones. `./run.sh reset` does both, and an open page has to be loaded again.
- With two top-titles and a Redis that restarted between them, a direct reader of the API can see one step back until the next list. The page drops it.
- top-titles works on 16 title pages at once, and one more is told `busy`. A title page is a 503 if one of the seven days is missing in Redis.
- A desk line that was cut for about three hours at 2,000 loans a second can't be sealed within a minute any more (an estimate; 8.6 s were measured after 30 minutes).
- A press on *The desks* that is carried out after its 5 s could undo a newer one; the page shows it at its next question.
- An answer through the gateway can take 8 s to its first byte, and more to its last.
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
