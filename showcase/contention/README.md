# Frontrow: selling the last seat once

The final version of the [contention lesson](../../engineering-patterns/contention/README.md): only the approaches
the lesson concluded are right, built as a product, with a UI, one-command startup and a deployment plan.

Frontrow is a small ticketing site. An organiser puts an event on sale with rows of numbered seats, a standing tier,
or both. Buyers pick seats on a live map, ask for the best ones available next to each other, or take standing
tickets. What they choose is held for them for a few minutes while they pay. When a popular event goes on sale,
hundreds of people press Buy in the same second, and every ticket must be sold exactly once: no seat to two people, no
more standing tickets than there are, and at most four to a customer, however many tabs they open. A **demo crowd**,
labelled as outside the product, plays that rush on demand.

Screenshots are taken during QA and kept with its report (`qa/reports/`).

## Run it

```bash
cd showcase/contention
./run.sh up          # builds the images, starts everything, waits until ready
./run.sh down        # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| UI | http://localhost:31100 |
| API docs | http://localhost:31100/swagger-ui.html |
| Jaeger (traces) | http://localhost:31130 |
| Actuator (health, Prometheus) | http://localhost:31150/actuator/health |
| Postgres | localhost:31120, user and database `frontrow` (password in `.env`, generated on the first `up`) |

Needs Docker, a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`). Only one showcase
app runs at a time: `up` refuses while another is running and names it; `./run.sh up --replace` stops it first.

**Try it:** Events → *Create event*. Pick seats and hold them, then open the event in a second window as another buyer
(the name at the top right) and watch the map. Let a hold run out: locally that takes 2 minutes. Then *Send a crowd*:
fifty buyers for one seat, or a thousand for the whole event. Open *Behind the scenes* at the bottom for the API calls,
their traces, and what the database did.

**On Kubernetes:** `showcase/k3d/platform.sh up` once, then `deploy/k3d.sh up`: the same app on the local k3d
cluster at http://contention.localhost:38080. The Helm charts, the production values and the plan are in
[deploy/DEPLOYMENT.md](deploy/DEPLOYMENT.md).

## Architecture

```mermaid
flowchart LR
  B[Browser] --> A[app :31100<br/>UI + /api]
  A --> P[(Postgres: frontrow<br/>events, seats, orders, tickets,<br/>standing_tiers, reservation_units,<br/>customer_limits)]
  A -. demo route, local only .-> C[crowd<br/>simulated buyers,<br/>not the product]
  C -. buys through the public API .-> A
  A & C -. traces .-> J[Jaeger]
```

The app keeps nothing in memory, so any number of instances can run on the one database. Its packages follow the
product: `events`, `seats`, `standing`, `orders`, `limits`, and `support` for transactions, the clock and errors.

| Step | One transaction that |
|---|---|
| **Hold** | locks the buyer's limit row and counts their tickets; locks and claims the seats, all or none; takes standing tickets from the pool; writes the order with its deadline |
| **Pay** | locks the limit row, the order, its seats and the standing ledger; reads the database's clock; sells everything, or nothing if the deadline has passed |
| **Release** | gives everything back |

A hold is data with a deadline. Nothing has to happen for it to end: the moment the deadline passes, the seats are free
to the next buyer, the tickets count as available again and the buyer's limit has room. A sweeper marks such orders
`expired` later, for tidiness only.

**Lock order.** Every path takes its locks in one order, written down in
[`support/LockOrder`](app/src/main/java/com/engineeringwithspringboot/showcase/contention/app/support/LockOrder.java):
limit row, order, seats in seat order, standing ledger. That is why no two paths can deadlock. It also says why paying
reads the clock last.

## The choices (in short)

Every choice is the lesson's tested answer; [ORIGIN.md](ORIGIN.md) has the assumptions and when to switch.

| Concern | Kept | Lesson |
|---|---|---|
| One seat | conditional write on the seat row | [episode 3](../../engineering-patterns/contention/README.md#episode-roadmap) |
| Several seats, best available | `SELECT … ORDER BY … FOR UPDATE`, then claim all or none | episode 4 |
| Four per customer | one row per (event, buyer) to lock, then count | episode 6 |
| Holds | a deadline on the row, in the same database as the sale | episode 7 |
| Seats left | counted, no hot counter | episode 8 |
| Standing tickets | a capped pool of rows, `SKIP LOCKED` | episode 9 |

## Production defaults

- Config from environment variables only; [`.env.example`](.env.example) lists them.
- Errors are RFC 9457 ProblemDetails. The rules answer with a `code`: `seat-taken`, `sold-out` (409), `limit-reached`
  (422), `hold-expired` (409), `not-yours` (403); also `hold-released`, `already-paid` (409). A database that is away
  answers 503 `database-unavailable`; too many requests for the same thing, 503 `busy` with `Retry-After`.
- **A rush can't starve the rest.** Best-available requests take turns on an event's seats, so at most 4 per instance
  are at the database at once (`BEST_AVAILABLE_TURNS`); the others wait up to 3 s before they take a connection.
- Timeouts: 5 s for a connection from the pool, 3 s for a lock, 5 s for a statement, 10 s for a silent socket.
- Paying and releasing can be repeated safely. Deadlocks and serialization failures are retried at most twice and
  counted (`frontrow_retries_total`; it should stay 0).
- Liveness and readiness (readiness includes the database) and Prometheus on a management port of their own.
- JSON logs with the trace id; traces to Jaeger; `X-Trace-Id` on every API response.
- Request bodies up to 64 KB; only plain paths; graceful shutdown.
- Released and expired orders are deleted after 30 days.

## Ports and memory

| Port | |
|---|---|
| 31100 | app: UI and `/api` |
| 31101 | crowd (`bootRun` only; not published by compose) |
| 31120 | Postgres |
| 31130 / 31131 | Jaeger UI / OTLP HTTP |
| 31150 | the app's actuator |
| 31151 | the crowd's actuator (`bootRun` only) |
| 31190 | Vite dev server (`cd ui && npm run dev`; proxies `/api` to 31100) |

| Container | mem_limit | JVM heap | After the journeys | After heavy load |
|---|---|---|---|---|
| app | 640m | 256m | 235 MiB | 454 MiB |
| crowd | 384m | 128m | 265 MiB | 305 MiB |
| postgres | 512m | – | 55 MiB | 157 MiB |
| jaeger | 384m | – | 27 MiB | 91 MiB |
| **Total** | **1.9 GB of limits** | | **0.57 GiB** | **0.98 GiB** |

Measured with `docker stats` on 2026-12-18 (Apple M1 Pro laptop, Docker Desktop). *Heavy load* is 108 crowd runs in a
row, about 79,000 buyers: no failed request, no seat sold twice, no retry, and memory level from the first rounds on.
The crowd needs its heap: a thousand connections at once keep about 75 MB alive, and with 96 MB it ran out.

## Development

```bash
./run.sh infra                                    # Postgres and Jaeger only
set -a; . ./.env; set +a                          # the generated password
DEMO_CROWD_URL=http://localhost:31101 HOLD_TTL=2m ./gradlew -p showcase :contention:app:bootRun     # from the repo root
./gradlew -p showcase :contention:crowd:bootRun   # in another terminal
cd ui && npm run dev                              # http://localhost:31190
```

Tests: `./gradlew -p showcase :contention:app:build :contention:crowd:build` (Testcontainers Postgres). The user
journeys are Playwright specs in `qa/` (see [ACCEPTANCE.md](ACCEPTANCE.md)).

## Known limits

- **No authentication.** A buyer is a name typed in the top bar, so "four per customer" means "four per name", and
  anyone can create an event. `DEPLOYMENT.md` makes accounts a blocker before production.
- **The payment is a demo step.** No card is charged. With a real processor, authorise first, then pay here, and void
  the authorisation when the hold has lapsed.
- **Best-available requests for one event take turns,** because each locks the event's open seats. Fine for a few
  thousand seats; a large arena should lock by section. In a rush, most of those waiting are told `busy`.
- **A standing hold for several tickets can make a smaller one miss.** While a buyer asking for three has the last two
  rows locked, another asking for one finds none and is told "sold out", although the first is then refused as well.
  Trying again works.
- **A database that hangs** (rather than going away) while every connection is in use reads as `busy`, and as ready,
  until those calls time out after 10 s.
- **The demo crowd keeps its runs in memory** (the last 20) and plays one at a time.

## Lesson and sources

- Lesson module: [`engineering-patterns/contention`](../../engineering-patterns/contention/README.md), its episodes,
  contracts and measurements.
- PostgreSQL documentation: [explicit locking](https://www.postgresql.org/docs/18/explicit-locking.html),
  [`SELECT … FOR UPDATE SKIP LOCKED`](https://www.postgresql.org/docs/18/sql-select.html#SQL-FOR-UPDATE-SHARE),
  [current date/time functions](https://www.postgresql.org/docs/18/functions-datetime.html#FUNCTIONS-DATETIME-CURRENT)
  (`now()` is the start of the transaction, `clock_timestamp()` is not).
