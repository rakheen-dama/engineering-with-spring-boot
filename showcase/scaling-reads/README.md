# Thistlewick: a catalogue that is quick, and never out of date

The final version of the [scaling-reads lesson](../../engineering-patterns/scaling-reads/README.md): only the approaches
the lesson concluded are right, combined and built as a product, with a UI and one-command startup.

Thistlewick is a small shop for garden tools, seeds and pots. Shoppers browse, open a product, read its reviews and
leave one of their own; the shopkeeper adds products and changes prices. Almost everything that happens is reading, and
now and then everybody opens the same page. The database should hardly notice, and yet a new price or review must be
there for the next person who looks. **Demo visitors**, labelled as outside the shop, play such a crowd.

Screenshots are taken during QA and kept with its report (`qa/reports/`).

## Run it

```bash
cd showcase/scaling-reads
./run.sh up          # builds the images, starts everything, waits until ready
./run.sh down        # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| UI | http://localhost:31100 |
| API docs | http://localhost:31100/swagger-ui.html |
| Jaeger (traces) | http://localhost:31130 |
| Actuator (health, Prometheus) | http://localhost:31150/actuator/health |
| Postgres | localhost:31120, user and database `thistlewick` (password in `.env`, generated on the first `up`) |
| Redis | localhost:31121 (password in `.env`) |

Needs Docker, a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`). Only one showcase
app runs at a time: `up` refuses while another is running and names it; `./run.sh up --replace` stops it first.

**Try it:** open *The Thistlewick trowel* (product 1, 20,000 reviews) in two windows as two shoppers, the name at the
top right, and review it in one. Then *Visitors*: let 300 people in at once, or a steady stream with a review every
second, and watch the eight copies. Open *Behind the scenes* at the bottom for what each request cost. Locally a page is
kept for a minute, so you can watch it expire.

## Architecture

```mermaid
flowchart LR
  B[Browser] --> A[app :31100<br/>UI + /api]
  A -- finished pages,<br/>8 copies of each --> R[(Redis<br/>product:id:1 … 8)]
  A -- what is true --> P[(Postgres: thistlewick<br/>products, product_summaries,<br/>reviews, pending_refreshes)]
  A -. demo route, local only .-> V[visitors<br/>simulated shoppers,<br/>not the product]
  V -. reads and reviews through<br/>the public API .-> A
  A & V -. traces .-> J[Jaeger]
```

An instance keeps nothing that another one would miss, so any number can run side by side.

**Reading a page.** Pick one of its 8 copies: one Redis command, no database connection. If it isn't there, one reader
rebuilds it for everybody who is waiting, here and in the other instances, with one statement that reads 7 rows whatever
the number of reviews, and stores all 8 copies.

**Changing something** (a review, a price). One transaction makes the change, raises the product's version and leaves a
note. After the commit, every copy is marked with the new version, the note is deleted, and only then is the change
answered: *every read that begins after the answer shows it.*

**Three rules make that hold** when reads, writes and failures overlap:

1. **A copy never goes back to a lower version.** A change leaves a mark ("there is a version 8"), which refuses the
   page that a slower rebuild read before the change.
2. **Nobody joins a rebuild that has already begun to read.** Someone who has just sent a review waits for the next one.
3. **Notes before trust.** A Redis that was away may still hold old pages, so an instance reads from it again only when
   every open note has been applied.

### What the eight copies do here, and what they don't

With one Redis server, as here and in the lesson, 8 copies spread the reads of a popular product over 8 **keys, not over
servers**: the same process still answers all of them. They take load off a machine only in a Redis Cluster, where they
land on different nodes. The app is written for that (no command touches two keys, and no key name ties copies together),
but it has not been tried on one.

## The choices (in short)

Every choice is the lesson's tested answer; [ORIGIN.md](ORIGIN.md) has the assumptions, when to switch, and what
combining them needed.

| Concern | Kept | Lesson |
|---|---|---|
| One product | one statement, an index for each lookup | [episodes 1–2](../../engineering-patterns/scaling-reads/README.md#episode-roadmap) |
| Rating, number of reviews | a summary row, changed in the same transaction | episode 4 |
| Pages read again and again | Redis, with the version in the value | episode 6 |
| Many readers miss at once | one rebuild, the others wait | episode 7 |
| Everybody reads one key | 8 copies | episode 8 |

## When a store is away

| | Product page | Lists, older reviews | Review, price |
|---|---|---|---|
| **Redis stopped or frozen** | from Postgres, one query per product at a time, at most 14 reads at once. The first readers of a frozen Redis wait 200 ms | as always | saved. "It may take a few seconds to show everywhere" |
| **Postgres stopped or frozen** | cached pages go on until they expire; the others 503 `database-unavailable` | 503 | 503, nothing half done; sending it again is safe |

Nothing has to be restarted afterwards. The badge in the top bar says what is away.

**What can still be old, and for how long:**

- A change whose mark failed: up to 3 s, at *other* instances than the one that made it. Its answer says so.
- If a mark disappears in the few milliseconds in which a rebuild overlaps a change (`FLUSHALL` by hand, memory
  pressure, a Redis frozen for longer than a page lives): until the page expires. Accepted.
- A database restored from a backup: its versions go back while Redis remembers higher ones. Empty Redis as part of the
  restore.

## Production defaults

- Config from environment variables only; [`.env.example`](.env.example) lists them. Passwords for both stores.
- Errors are RFC 9457 ProblemDetails. `sku-taken` (409); `database-unavailable` and `busy` (503, with `Retry-After`).
  Redis is never the reason for an error.
- **A crowd can't starve the rest.** Per instance: 512 requests at once, of which at most 400 may wait for Postgres, so
  cached pages always find a way through; at most 14 reads at the database, so writes, the sweeper and the health check
  always find one of the pool's 20 connections.
- Timeouts: Redis 200 ms; 1 s for a turn, a connection or a lock; 2 s for a statement; 3 s for a silent socket.
- Everything can be sent twice: one review per shopper and product, a unique SKU.
- Liveness; `traffic` for a load balancer (without the stores, because an instance without Postgres still serves cached
  pages); readiness with the database. All on a management port of their own, with Prometheus.
- JSON logs with the trace id; traces to Jaeger; `X-Trace-Id` on every API response; answers say `no-store`.
- Request bodies up to 64 KB; only plain paths; graceful shutdown. Demo data and the demo route are off unless set.

## Ports and memory

| Port | |
|---|---|
| 31100 | app: UI and `/api` |
| 31101 | visitors (`bootRun` only; not published by compose) |
| 31120 / 31121 | Postgres / Redis |
| 31130 / 31131 | Jaeger UI / OTLP HTTP |
| 31140 / 31152 | `front` and the second instance's actuator (two-instance check only) |
| 31150 / 31151 | actuators of app / visitors (the latter `bootRun` only) |
| 31190 | Vite dev server (`cd ui && npm run dev`; proxies `/api` to 31100) |

| Container | mem_limit | JVM heap | After the journeys | After the exploratory checks |
|---|---|---|---|---|
| app | 640m | 256m | 271 MiB | 363 MiB |
| visitors | 384m | 128m | 261 MiB | 178 MiB |
| postgres | 512m | – | 58 MiB | 60 MiB |
| redis | 128m | – (`maxmemory` 64 MB) | 16 MiB | 13 MiB |
| jaeger | 384m | – | 42 MiB | 60 MiB |
| **Total** | **2.0 GB of limits** | | **0.63 GiB** | **0.66 GiB** |

Measured with `docker stats` on 2026-12-18 (Apple M1 Pro laptop, Docker Desktop). The two-instance check adds 672 MB of
limits; with it, 0.80 GiB were in use.

## Development

```bash
./run.sh infra                                    # Postgres, Redis and Jaeger only
set -a; . ./.env; set +a                          # the generated passwords
DEMO_DATA=true CACHE_TTL=60s DEMO_VISITORS_URL=http://localhost:31101 ./gradlew -p showcase :scaling-reads:app:bootRun     # from the repo root
./gradlew -p showcase :scaling-reads:visitors:bootRun   # in another terminal
cd ui && npm run dev                              # http://localhost:31190
```

Tests: `./gradlew -p showcase :scaling-reads:app:build :scaling-reads:visitors:build` (Testcontainers Postgres and
Redis). The user journeys are Playwright specs in `qa/` (see [ACCEPTANCE.md](ACCEPTANCE.md) and [qa/README.md](qa/README.md)).

## Known limits

- **No accounts.** A shopper is a name typed in the top bar, and anybody may open the Stock room. To be solved before
  production.
- **Made-up product numbers** each cost an index lookup. They share the 14 turns, so they can slow rebuilds down, but not
  cached pages or changes. Limiting a caller is an API gateway's job.
- **Both stores away at once:** an instance that loses Redis while Postgres is away can't look for open notes, so it
  doesn't read cached pages again until Postgres is back.
- **In the first seconds of a Postgres freeze** some requests may be told `busy` instead of `database-unavailable`: until
  the first calls time out, a frozen database looks like a crowded one.
- **Categories can't be renamed:** every page in one would need a new version.
- No HTTP caching and no CDN: they aren't part of the lesson.
- The demo visitors keep their runs in memory (the last 20) and play one at a time.

## Lesson and sources

- Lesson module: [`engineering-patterns/scaling-reads`](../../engineering-patterns/scaling-reads/README.md), its episodes
  and contracts.
- The danger that marks prevent is described as "stale sets" in Facebook's
  [memcache paper](https://www.usenix.org/system/files/conference/nsdi13/nsdi13-final170_update.pdf), section 3.2.1.
- PostgreSQL 18: [generated columns](https://www.postgresql.org/docs/18/ddl-generated-columns.html),
  [indexes and ORDER BY](https://www.postgresql.org/docs/18/indexes-ordering.html),
  [pg_stat_statements](https://www.postgresql.org/docs/18/pgstatstatements.html). Redis:
  [eviction](https://redis.io/docs/latest/develop/reference/eviction/),
  [Lua scripts](https://redis.io/docs/latest/develop/programmability/lua-api/).
