# Plan: top-k

Source: `system-designs/top-k` (episodes 1–11 + 8b, all ✅), read at `145e476`. Status: approved by the user 2026-12-31 (see Decisions, at the end).
Second version: the architecture is the lesson's finished one, cleaned up, not redesigned (the user's rule, 2026-12-18).

**Scope of this pass:** code, running on Docker Compose, and QA on Compose. Kubernetes, Helm, `DEPLOYMENT.md` and the cost
estimate come in a second pass ("Deferred to the second pass"); nothing about them weighed for or against a choice below.

Claims about external software marked **[docs]** were checked against the official documentation on 2026-12-18 (Kafka's
pages for 4.1; we run 4.4). **[unchecked]** means I didn't confirm it. *Measured* numbers are the lesson's own (Apple M1
Pro, Docker Desktop, the counting service and Postgres on one CPU each); **[estimate]** marks mine. Nothing was run for
this plan.

## Product

**Dueslip**, the live loan board of a library network. Every time a desk, a self-service kiosk or a library van lends a
book, the loan is counted, and anyone can watch which titles are going out most: in the last 60 minutes, today, this
month, ever. Three kinds of people use it:
- **readers**, on the big screen in the entrance hall or on their phone;
- **the loan fund's office**, which pays authors per loan and needs each day's figures to be right and, at some point, final;
- **the network's operator**, who wants to know whether counting keeps up.

The subject gives each hard part of the design a reason:
- **Exact counts.** Authors are paid per loan. (Real schemes work this way: in the UK, authors are paid from library loan
  data **[docs: gov.uk]**. Dueslip models no particular scheme.)
- **Late events.** A van lends books in villages without signal and hands the loans in when it is back.
- **Repeated requests.** A desk that never got an answer sends the same loans again.
- **Bursts.** When a regional line comes back, every desk on it hands in at once.

**Original on purpose.** No videos, views, thumbnails or channels, and nothing in common with the video app Benchreel. The
wording is our own: *loan*, *title*, *desk*, *hand in*, *sheet*, *counted up to*. The look is the UI kit's, with one motif:
each title has a plain coloured spine with its initials. The network (Harrowmere Libraries), its 600 titles and their
authors are made up by us, and the README says so. (A quick search found no product called Dueslip; it's a working name.)

**No borrower, anywhere.** A loan is a title and a time. The lesson's events carry a viewer id that counting never uses;
here it isn't sent at all, because what someone reads is nobody's business.

## Choices

The scenario: one country's library network, a few hundred loans a second, bursts of 10,000 a second when desks reconnect,
up to a few million titles, and far more readers than desks. A loan handed in should be on the board within seconds. A
wrong count costs money; a count that is 10 seconds old costs nothing, as long as the board says so.

**Kept** is what the lesson runs by default. **Fix** marks what we mend inside that design (numbers: "Gaps" below).

| Concern | Options in the lesson | Kept | Why (episode / contract / measurement) | Assumptions | Switch to … if |
|---|---|---|---|---|---|
| Taking loans in | `independent` ❌ / `transactional` | **a request is one Kafka transaction**, a record per loan, with the request's key and an id for this attempt. **Fix:** 16 producers with fixed names, a 10 s limit (6, 14) | ep 11 `RequestOnceTest`: whole or not at all, so a 503 can be sent again | ≤ 500 loans a request | – |
| Record key | `viewer` ❌ / `video` | **the title** | ep 7 `VideoKeyShardsTest`: all of a title's loans land on one shard, which makes merging exact | no single title outgrows one partition | one does: split its loans over several keys and add them up when reading (`scaling-writes` ep 8) |
| The same request again | `none` ❌ / `request-key` | **each shard claims the key for the first copy it sees**, in the transaction that counts it. **Fix:** kept 8 days; the key belongs to a desk (7, 13) | ep 11: one row per request, not per loan | a desk seals a request once and resends it unchanged | desks can't keep a sealed request: an id per loan, and its row |
| Write cost | `per-view` ❌ / `batched` | **summed for 1 s, one write per shard** | ep 4 `BatchedWritesTest`; measured at 16,000/s: no lag, 0.7–1.7 rows per view; unbatched managed about 850/s | 1 s of delay is fine | – |
| A crash between counting and noting how far we read | `kafka` ❌ / `database` | **the position in the same transaction as the counts. Fix:** it moves only from where the flush started (9) | ep 5 `OffsetsInDbCrashTest`, `DatabaseOutageTest` | – | – |
| Which time counts | `arrival` ❌ / `event` | **when the book was lent. Fix:** at most 7 days back (1, 12) | ep 6 `EventTimeTest` | desks' clocks are roughly right | – |
| Shards | one or four | **four databases, partition *p* on shard *p***, top lists merged | ep 7 `ShardMergeContract` | the number is fixed before the first loan (see "What this design can't do") | – |
| Day, month and ever | `hour-rows` ❌ / `rollups` / `continuous-aggregates` | **rollup tables, written in the same transaction** | ep 8 `RollupsQueryTest`: a top 10 reads 10 rows at any size (measured up to 200,000 videos; hour rows took 3.1 s) | five tables to write per flush is fine | many more grains: TimescaleDB's continuous aggregates (ep 8b passes the same contract; figures are right only after a refresh) |
| The last 60 minutes | `tumbling` ❌ / `minute-sum` ❌ / `running` | **a running sum, moved every minute**. **Fix:** it includes the minute under way | ep 9 `RunningSumTest`: 407 rows read per move instead of 13,212. The lesson's window ends at the last full minute, so a loan shows up to 60 s late; on a live board that looks broken | – | – |
| Exact or sketched | `exact` / `cms` at 1% ❌ / at 0.01% | **exact** | ep 10: a sketch may overcount, can't tell a repeat, and keeps no sliding hour. Authors are paid on these counts | titles number in the millions | counts may be a little high and the things counted have no bound: the 0.01% sketch, 1.6 MB a window |
| Serving readers | `on-demand` ❌ / `cache-aside` ❌ / `precomputed` | **computed on a schedule, sent through a compacted topic, kept in Redis**; a read is one `GET`. **Fix:** an older snapshot never replaces a newer one (5) | ep 2 `PrecomputedReadsTest`: 100 readers cause no computation; on-demand stopped below 500 reads/s | one board for everybody | boards per reader or branch |
| Counting is down | `expire` ❌ / `serve` | **serve the last snapshot. Fix:** it says how far counting got (2) | ep 3 `ServeStaleTest` | an old figure with its time beats none | – |

**Which windows.** Same tables, read for two purposes:
- the **board** shows what is under way: the last 60 minutes, today, this month, ever;
- the **sheets** are the lesson's own closed windows: the last 24 full hours, 8 full days and 2 full months. They travel exactly
  like the board, as more keys on the same topic and in the same Redis. No new call, service or store.
- Days and months follow the network's time zone (a setting, whole hours from UTC), because "today" ending at one in the morning
  is wrong for a reader. Hours are the same everywhere.

**Dropped:**
- every ❌ option: `PerViewIngest`, `IndependentSends`, arrival time, Kafka-held positions, `HourRows`, `MinuteSum`,
  `TumblingRollingHour`, the viewer key, `OnDemandReads`, `CacheAsideReads`, expiring snapshots;
- proven, but not what the lesson runs by default, so only in ORIGIN.md as "switch to": `SketchCounts` with its Lua and its Redis
  user, `ContinuousAggregates` with its two migrations;
- what is left without a user: `CounterClient`, `/internal/top-k`, `/internal/explain` (a test runs `EXPLAIN` itself),
  `/internal/stats`, `FlushHooks`, `SendHooks`, `CacheMissHook`, option properties, interfaces with one implementation,
  `spring-boot-docker-compose`, load-test code.

### Freshness: the one number the board must get right

The lesson stamps a snapshot with the time it was *computed*, which says nothing about how much was counted (gap 2). Here it
carries **`countedUpTo`: every loan answered with 202 before that moment is in the figures.** It is a lower bound: later loans may
be in already.

With transactions the obvious way is wrong. A reader of committed records sees only up to the *last stable offset*, just before
the oldest transaction still open **[docs]**, and that is also what its own `endOffsets` answers. A request committed behind
somebody else's open transaction has its 202, but lies beyond that offset. Asking the reader would call it counted. So:
1. Once a second loan-counter notes the time *t* and then asks for each partition's end **including uncommitted records** (the
   admin client takes the isolation level **[docs]**). Everything answered before *t* lies before that end, since a commit first
   flushes its records **[docs]**.
2. When the shard's written position has passed that end, *t* is the partition's mark. It is saved beside the position. Passing it
   means that every transaction below has ended and been counted or skipped. Only then is the next end asked for.
3. The written position counts commit markers too (they take offsets, as the lesson found), so it does get there.
4. `countedUpTo` is the oldest of the four marks, each read in the same transaction as that shard's counts.

If Kafka, a shard, loan-counter or an abandoned transaction holds things up, the mark stands still. It can't claim more than
is true. On a healthy system it is 1–4 s old when published.

### Gaps in the lesson code the product must close

Found by reading the code, not by running it. Each gets a test that fails first. None needs another architecture.

1. **One bad date stops all counting.** view-ingest refuses times in the future but none in the past. `0000-01-01T00:00:00Z` is
   valid for Java and answered 202; Postgres's range starts at 4713 BC and, as far as I know, its input refuses year 0000
   **[range: docs; year 0000 unchecked]**. The write fails, the consumer goes back and tries the same record every
   second, for ever. Old dates also create a table chunk per week each. Fix: loans at most 7 days old; and when a shard refuses a
   flush *for its content*, the flush is tried request by request, and the bad one goes to a table `set_aside` with its position.
2. **Old figures look fresh.** The publisher keeps stamping "now" when the consumer is stuck or dead. Fix: `countedUpTo`.
3. **The consumer can die quietly.** Its Kafka client is created outside the retry loop. If Kafka's name doesn't resolve at
   that moment, the thread ends for good while the service stays UP. Fix: inside the loop; readiness is DOWN while nothing reads.
4. **Topics are created only if Kafka is up when a service starts.** Otherwise never, and every request gets 503 until a
   restart. Fix: create them in the background until it works.
5. **A restarted topk-service goes back in time, for everyone.** Kafka never compacts the file it is writing **[docs]**, and that
   file holds 1 GiB by default **[docs]**. So hours of snapshots are replayed, oldest first, over the newest in the Redis that all
   instances share. Fix: a revision in every snapshot (a sequence on shard 0); Redis takes one only if its revision is higher,
   compared and set in one Lua script; files of 16 MB or 1 minute, so there is little to replay.
6. **If view-ingest dies in the middle of a transaction, counting waits for up to a minute,** because the transaction stays open
   until Kafka gives up on it, 60 s by default **[docs]**, and no committed-only reader can pass it. Its successor has a new random
   name, so it closes nothing. Fix: names that stay the same per instance (`loan-ingest-<instance>-0` to `-15`). At its start an
   instance opens all 16, and Kafka then aborts whatever its predecessor left open **[docs]**. If no successor comes: a 10 s limit.
7. **A repeat after an hour counts twice.** Keys live for 1 hour, but any age is accepted. A van that loses the answer at noon and
   has signal again at six sends its request again. Fix: nothing older than 7 days is accepted, and keys live 8 days,
   measured against the shard's `countedUpTo`, so a long backlog can't outlive them.
8. **Lost records are skipped without a word.** If counting is down longer than Kafka keeps records, reading goes on at the oldest
   one left; if the topic was recreated, an old position may skip new records. Fix: remember the topic's id, notice both
   cases, record the gap and show it. A sheet touched by a gap never becomes final by itself.
9. **Two counting instances could count twice.** One that was frozen while its partitions moved on still writes what it had
   summed, and sets the position back. The request key doesn't help: it is the same copy. Fix: on each shard the position moves only
   from the value the flush started at; otherwise everything rolls back and the consumer reads the position again.
10. **Every instance publishes.** Fix: one at a time, under an advisory lock on shard 0, held until the snapshots are sent.
11. **With Kafka down, publishing hangs** for up to 60 s per window, the producer's default **[docs]**. Fix: 1 s.
12. **A closed day never ends.** The README calls a snapshot final a minute after its window, yet a view from any past day still
    changes it. Fix: with the 7-day limit, a sheet is final once `countedUpTo` is 7 days (and 5 minutes for clocks) past its end.
13. **Anyone may report anything.** Fix: each desk has a pass (see "Who may hand in").
14. **As many Kafka producers as requests at once.** Spring makes a new one whenever none is free **[docs]**, each with its own
    thread and buffer. 200 desks at once are 200 producers. Fix: 16 per instance **[docs: a fixed range of names]**; a request
    waits for one within its 2 s, else 503 `busy`.
15. **Keys are claimed before the window position is locked,** although the code's comment says the lock comes first. Two instances
    could wait for each other. Fix: the position first, always.
16. **When Redis loses its memory,** it stays empty until the next publication; with counting down, for ever. Fix: top-titles
    notices the missing marker and reads the compacted topic again from the start.

## Services

Names follow the product; each is the lesson's service of the same role. ORIGIN.md holds this table, and one for classes, topics,
tables and keys.

| Service | Lesson | Owns | What changes |
|---|---|---|---|
| **gateway** | gateway | – | the UI from its jar, the API for desks and readers |
| **loan-ingest** | view-ingest | the topic `loans` (4 partitions, 14 days) | passes, the age limit, the fixed set of producers. Takes loans while counting is behind or down |
| **loan-counter** | counter-service | shard databases `loans_0` … `loans_3`; the topic `top-titles.snapshots` (compacted) | the sheets, set-aside requests, gaps noticed, the marks. The only one that can count |
| **top-titles** | topk-service | Redis keys `top:*` | revisions, refilling Redis, the catalogue (titles and authors, from a file). Scales with readers, and goes on when counting is down |
| **desks** *(stand-in)* | the k6 scripts' role | database `desks` | **outside the product,** and labelled so. 40 branches and a van that lend books and keep **their own books** of what they lent |

Nothing is merged or split. As in the lesson's default run, the only calls between services are the gateway's; everything else goes
through the two topics. What the operator's page needs (loans per second, waiting, repeats, set aside, gaps) travels as one more
key on the snapshot topic, so loan-counter needs no public door.

**Data ownership.** One Postgres server: user `counter` owns the four shard databases, user `desks` its own, `CONNECT` revoked
from everyone else. Redis: the default user is off; user `titles` may touch `top:*` only, without administrative or dangerous
commands (`RedisOwnershipTest`). The comparison with the desks' books goes through the public API.

**On each shard, one transaction, always in this order:** lock the window position · claim the request keys · minute rows and
running sum · hour, day, month, ever, and each window's total · position and mark. Publishing takes the same lock, moves the
window to the same minute on every shard, then reads that shard's lists, so on one shard *today ≤ this month ≤ ever* always
holds. If any shard can't be read, nothing is published: **a board with a quarter of the titles missing is never shown.**

### What TimescaleDB, Kafka and Redis are here for, and what they cost

| | In use (measured) | Limit | Its job |
|---|---|---|---|
| **TimescaleDB** | 109 MiB | 512 MB | the minute rows (a chunk per hour) and hour rows (a chunk per week) are hypertables: old ones leave as whole chunks instead of row by row. Days, months and ever are plain tables |
| **Kafka** | 386 MiB | 768 MB | takes loans while counting or its databases are down, evens out bursts, carries the snapshots. The largest part |
| **Redis** | 13 MiB | 128 MB | the newest snapshots, shared by all reader instances; a new one can answer at once |

## Production defaults

Everything the finished apps have: config from the environment, `ProblemDetail` errors with a `code`, OpenAPI, JSON logs with
the trace id, `X-Trace-Id`, Prometheus, graceful shutdown, Flyway (on every shard), the Tomcat error valve, 502/504 for failing
services, actuator on a port of its own with liveness and readiness groups, caller tokens between services, the corrected green.
Copied from Pennywell and Copperbell: `RequestLimit`, `PlainPaths`, `CallerRules`, `DatabaseHealth`.

**Planned away from the start** (what QA found in earlier apps):
- **Requests at once are limited.** gateway: 120 for handing in and, counted apart, 120 for reading, so a burst of desks can't
  blank the board; loan-ingest 128, top-titles 128. One more is a 503 `busy` with `Retry-After`, before the body is read.
- **At most 1 s waiting** for a database connection or a producer in anything a caller waits for. loan-counter has no callers; its
  pools (4 per shard) give up after 2 s, and it tries again every second.
- `restart: on-failure`; failed DNS lookups forgotten after 1 s; accept queues of 1,024 and 2 s to connect (the lesson measured
  why).
- **Errors name the real cause;** 5xx spans carry an error status; probes, polling and jobs leave no traces; one log line when a
  dependency goes and one when it returns.
- Jaeger keeps 5,000 traces. Desk traffic is sampled at 1%, as Pennywell's rush.
- Access rules on the decoded path. Three compose networks as in Pennywell: `product`, `outside` (the stand-in), `ports`.
- Text that also fits a phone; titles checked for control and direction characters.

**Honest errors when something is down or frozen**

| Down | Still works | Says so |
|---|---|---|
| loan-counter, a shard, or Postgres | the board (last figures), handing in | "Counting has stopped. Figures as of 14:03:07" |
| Kafka | the board (last figures) | the same; desks get 503 `not-recorded`, "hand it in again with the same key" |
| loan-ingest | the board | desks get 502 and keep their requests |
| Redis or top-titles | handing in, counting | 503 `figures-unavailable`; the page keeps its last figures: "Can't reach the board. Figures from 14:03:07" |

Readiness means "can do its job": Kafka for loan-ingest, Kafka and all shards for loan-counter, Redis with figures in it for
top-titles (it stays ready while they are old). While Redis is away, commands fail at once instead of queueing.

**The API for desks.** `POST /v1/loans` with `Idempotency-Key` and up to 500 `{titleId, loanedAt}`; at most 64 KB.
- 202 once the transaction has committed, with the time. 400 malformed, 401 no valid pass, 413, 503 `not-recorded` or `busy`.
- 422 `too-old` (over 7 days) or `clock-ahead` (over 1 minute). **Whole request or nothing.** The contract says: a refused request
  is never split and sent under a new key, since an earlier copy may already count; it goes to the office by hand (outside this
  app).
- `loanedAt` is required. The lesson's default of "now" isn't needed by desks, which always know the time.
- The key counts together with the desk and a fingerprint of the loans, as in the lesson: the same key with other loans is a new
  request and counts. Dropping loans silently is worse.

**Who may hand in.** Each desk has a pass: its id plus an HMAC over it with one secret key, so loan-ingest checks it without a
database. Single desks can be blocked by configuration. Locally the stand-in is given the key and makes its own passes; in
production an office tool would. **Stated limit:** no expiry.

**Who may look.** Board and sheets are public. *Counting room* shows numbers only, is open locally and switched off by default
elsewhere. There is no sign-in, because there is nothing to do here that needs a name.

**Timeouts** (each layer longer than the one inside it):

| Call | Limit | Tries |
|---|---|---|
| loan-ingest → Kafka | 2 s for the whole request, + up to 1 s for a send in progress, + up to 1 s to commit or abort = 4 s (the lesson's) | the producer's own |
| gateway → loan-ingest / top-titles | 2 s to connect + 5 s / 2 s | none |
| top-titles → Redis | 500 ms | none; copying from the topic: every second, for ever |
| loan-counter → a shard | 2 s for a connection, 10 s without an answer | every second, for ever |
| loan-counter → Kafka, ends and publishing | 1 s | next time |
| an open transaction | 10 s, then Kafka looks for it every 2 s (set on the broker; its default is 10 s **[unchecked]**) | – |
| desk → gateway | 10 s | from 2 s doubling to 10 s, same key |

**More than one instance.** loan-ingest: an instance number from the environment keeps the producers' names apart. loan-counter:
partitions, and with them shards, are shared out by the consumer group; one publishes. top-titles: all write the same Redis, the
revision decides. One each under Compose; an integration test runs two counters and two readers. A dead counter is noticed after
10 s instead of the default 45 s **[docs]**.

**Connections:** 4 per shard = 16, desks 5, of 60 allowed. **Retention:** minute chunks 2 hours behind the window; hour chunks 5
weeks; request keys 8 days; day, month and ever are kept; `loans` 14 days.

**Opening figures.** A network that starts using Dueslip brings its old totals. loan-counter imports them once from a file into
*ever*, each title on its shard. Locally the file is made up; it is also why *Ever* differs from *This month* on the first day.

**Secrets** (from `run.sh`, no defaults): three database passwords (superuser, `counter`, `desks`), the Redis password, the key for
passes, one caller token per pair of services.

**Known limits** (README): returns and renewals aren't counted; no correction of a wrong loan; a desk that seals the same loan
into two requests is counted twice; snapshots hold 1,000 titles; one Kafka node, so a lost disk loses loans not yet counted;
changing the time zone or the number of shards needs a recount, so loan-counter refuses to start with others; no sign-in.

### What this design can't do

These belong to the architecture itself. They are stated in the README, not worked around:
- **The number of shards is fixed by the first loan.** With more partitions, titles would move to other shards and leave their
  counts behind. Choose enough partitions on day one; several may share a shard.
- **A very popular title has one partition and one shard.** Summing for a second makes that one row per second, so writing isn't the
  limit; reading its partition would be.
- **One shard down stops the whole board.** A merged list without it would be wrong, so the last complete one stays. loan-counter
  also reads for all shards on one thread, so counting on the others waits too.
- **The four shards are read one after the other,** milliseconds apart. Each title's figures are exact and belong together; two
  titles on different shards may be a flush apart. `countedUpTo` holds for both.
- **Locally the shards share one server and one CPU.** They show the merge, not more speed.

## Screens

Top bar: environment badge, theme toggle, the lesson link. The stand-in's screen is set apart and named as such.

1. **Board** (the showpiece). Tabs *Last 60 minutes · Today · This month · Ever*, each with its exact span ("since 13:08"). The ten
   first titles large, up to 100 below: rank, spine, title, author, loans. A freshness line always in the same place. A title
   opens a side panel: its rank and loans in the four windows and on the last 7 day sheets, or "not among the first 1,000".
   `?wall=1` fills a screen and rotates the tabs.
2. **Sheets.** A closed hour, day or month: its top list, the total, and how many loans came in after it closed. Status `open until
   25 December` or `final`, as a word. Download as CSV.
3. **Counting room** (operator). Per partition and shard: loans counted per second, about how many are waiting, the mark. Repeats
   skipped, requests set aside with the reason, gaps.
4. **The desks** (stand-in; banner: "This is not Dueslip. It plays the libraries."). Loans per second (0–2,000), start and stop;
   *take the van out of reach* and *bring it back*; *lose the next answers*; *cut the line for everyone* and *reconnect*, which
   hands in everything at once; and **Compare the books**: it pauses the desks, waits until `countedUpTo` has passed their last
   answer, and compares title by title: "Desks lent 48,213. Board counted 48,213. 0 titles differ."

**How the board moves without flicker**
- The page asks every 2 s (with a little jitter) and gets about 2 KB. Not a held connection: figures change every 2 s, any
  instance can answer, a cut line needs no special handling, and a screen holds no place in the gateway between questions.
- Rows are kept by title, never redrawn. If the order changes, they glide to their new places in 250 ms. Row height and the number
  of rows are fixed, digits are equally wide, so nothing jumps.
- **A number goes straight from one counted value to the next,** with a short tint. Never a rolling counter: the values in
  between would be invented.
- While the pointer or the focus is on the list, rows hold their places and only the numbers change, so nobody clicks the wrong
  title. Let go, and they sort.
- Answers with an older revision than the one shown are ignored. Equal counts are ordered by title id on every shard and in the
  merge, so they never swap back and forth.
- On a failure the last figures stay, dimmed, with their time. Never an empty board or a spinner over numbers.
- Reduced motion: no gliding, no tint. Screen readers get a short summary on request, not every change. A hidden tab stops asking.

**The freshness line**, by word, colour and time:

| State | When | Text |
|---|---|---|
| `live` | `countedUpTo` at most 10 s old | "Every loan handed in up to 4 seconds ago is counted" |
| `catching up` | older, and new figures keep coming | "Counted up to 14:03:07; about 18,200 loans waiting" |
| `stopped` | no new figures for 10 s | "Counting has stopped. Figures as of 14:03:07" |
| `offline` | the page gets no answer | "Can't reach the board. Figures from 14:03:07" |

Ages use the server's clock, sent with each answer. One more honest line under *Today*: "Vans and desks without signal can hand in
loans up to 7 days later."

**Behind the scenes:** the last 20 calls with trace links, and facts the backend returns on purpose:
- "computed once for everyone, 0.4 s ago; this answer was one Redis read";
- "merged from 4 shards: 3 + 1 + 4 + 2 of these ten titles";
- "1,840 loans of the last second became 212 row updates";
- "the window moved at 14:08: 13:08 left, 14:08 came in";
- "3 requests were repeats and not counted again";
- "counted up to 14:03:07 because a transaction on partition 2 is still open".

## ACCEPTANCE.md draft

**Shared setup:** `run.sh up` on a fresh stack (`reset`); journeys run in order; the desks are stopped unless a step starts them.
Each journey lends its **own new titles** (`qa-<run>-…`, shown as "not in the catalogue"), at least 20 loans each, with a valid
pass. A request answered 502 or 503 is sent again with its key until it gets 202.
- **The truth** is the test's own list of every loan it sent, counted per window by code in `qa/support` that shares nothing with
  the product.
- **Counted** means the first snapshot whose `countedUpTo` is later than the last 202. Figures are compared **once, with that
  snapshot**, not retried until they fit.
- **Exact** means: in all four windows, the board's 1,000 titles hold each of the journey's titles with exactly the truth's count,
  in the truth's order.

"Within N s" runs from the step's action. Don't start a journey in the 5 minutes before midnight in the network's time zone.

**J1. A burst over four shards reads like one list.**
1. Check that *last 60 minutes* is empty. Hand in 20,000 loans of 2,000 titles in 1,000 requests of 20, over 50 connections, popular
   titles far more often, lent at times spread over the last 50 minutes.
   - Counted within 30 s of the last 202.
   - *Last 60 minutes* equals the truth's first 1,000: the same titles, in the same order, with the same counts, many of them equal
     at the cut. *Today*, *this month* and *ever* are right for each of these titles that they list.
2. Look into the four databases.
   - Each of the 2,000 titles is on exactly one shard, each shard holds at least 300 of them, and the first ten come from at least
     two shards. Nothing in the API's answer tells which.
3. Watch the open board during step 1.
   - Rows were never missing or blank, and a title kept its element as it moved. The revision never fell, `countedUpTo` never went
     back.

**J2. The van comes back.**
1. Hand in 60 loans of one title lent 3 hours ago, 40 of it lent yesterday at 15:20, and 5 lent now.
   - Within 15 s: *last 60 minutes* 5; *today*, *this month* and *ever* as the truth says.
   - The sheet of the hour 3 hours ago grew by exactly 60, yesterday's day sheet by exactly 40, "came in later" grew with them, and
     yesterday is `open until` a date 7 days after it.
2. Hand in a request with one loan 8 days old among 9 good ones; then one 5 minutes in the future; then one dated
   `0000-01-01T00:00:00Z`.
   - 422 `too-old`, 422 `clock-ahead`, 422 `too-old`. None of their loans counts.
   - A good request right afterwards is counted within 15 s: nothing is stuck.

**J3. The same request, again and again.**
1. Hand in 100 loans of 8 titles; when counted, send the request again. Then send it 10 times at the same moment.
   - 202 each time. When counted: still 100. *Counting room* shows more repeats.
2. Stop loan-counter, send the request twice more, start loan-counter.
   - Counted within 60 s of the start; still 100.
3. Send the same loans under a new key, then other loans under the old key.
   - Both count, as new requests.
4. Send it with another desk's pass and the same key; without a pass; with one letter of the pass changed.
   - Counts as that desk's own request; 401; 401.

**J4. The hour moves on.** No clock is touched: desks say when a loan was made, so the test hands in loans that are already old.
1. Within the first 15 s of a minute *m*: with L the first title's loans in the last 60 minutes, hand in A with L+300 loans
   lent in minute *m*−59, B with L+200 in *m*−58, C with L+100 now.
   - Within 15 s the board reads A, B, C, "since" minute *m*−59.
2. Wait for minute *m*+1.
   - Within 10 s of it A is off that board, B leads, "since" moved one minute. B's row is the same element as before.
3. Wait for minute *m*+2.
   - Within 10 s B is gone too and C leads. A, B and C have kept *today* and *ever* as the truth says.

**J5. Killed in the middle, on both sides of Kafka.** Triggered from outside.
1. Hand in 2,000 loans a second for 20 s. After 8 s, and with between 10% and 90% of them counted, kill loan-counter (SIGKILL).
   - Every request still gets its 202. The board keeps answering, and within 15 s says `stopped` with a time before the kill.
2. Once that was seen and the last request is in, start loan-counter.
   - Counted within 60 s of the start; until then never `live`. Then **exact**.
3. Hand in 2,000 loans a second for 20 s again. After 8 s kill loan-ingest, and start it at once.
   - Requests fail with 502 or 503 for a while; each ends in 202 under its own key.
   - Counted within 45 s of the last 202, then **exact**: what the dead process had half sent counts not at all or once.

**J6. A shard is gone, then all of them.** Triggered from outside.
1. While 500 loans a second come in, close database `loans_2` to new connections and end its sessions. Open it again after 30 s.
   - Every request gets its 202. Within 15 s the board says `stopped`. Its lists still hold the titles of all four shards: never a
     list with a quarter missing.
   - Without anyone touching loan-counter: counted within 60 s of reopening, then **exact**.
2. The same with Postgres killed for 40 s.
   - The same.

**J7. Kafka is gone; the desks remember.** Triggered from outside.
1. Start the stand-in's desks at 200 loans a second, with *lose the next answers* for 5 requests. After 10 s kill Kafka.
   - A request sent by the test gets 503 `not-recorded` within 5 s. The board still answers and says `stopped` within 15 s.
   - *The desks* shows requests waiting to be handed in.
2. Start Kafka after 30 s, and stop new lending.
   - Within 90 s no request is waiting. The test's own request, sent again with its key, gets 202 and counts once.
3. *Compare the books.*
   - *Ever*: all 600 titles compared, 0 differ. *Today* and *this month*: 0 of the listed ones differ.

**J8. The board never goes back in time.** Triggered from outside.
1. With the desks at 200 loans a second and a page open, kill top-titles; start it when the page says `offline`.
   - `offline` within 8 s, with the last figures and their time. Ready within 60 s of the start.
   - From its first answer on, read every 100 ms for 20 s, no revision is lower than the last one the page saw. The page is
     `live` again within 15 s of ready, without a reload.
2. Stop loan-counter, then kill Redis. Start Redis after 20 s.
   - Meanwhile the page says `offline`. Within 20 s of the start the last figures are back, with the same revision as before Redis
     died, sheets included, and the line says `stopped`.
3. Start loan-counter.
   - `live` within 60 s.

### The journeys against the plan's own limits and timings

A loan needs at most 1 s (summing) + 2 s (next publication) + 2 s (the page asks) + about 1 s of work: **6 s to the screen**.

| Journey | Adds up as | Allowed |
|---|---|---|
| J1.1 | 16 producers at about 20–40 ms a transaction **[estimate]** = 400–800 requests a second: 1–3 s; 50 connections, under the gateway's 120. Writing 20,000 loans at the measured 16,000/s: 2 s, + mark and publication 4 s | 30 s |
| J1.1 | loans at most 50 minutes old can't leave the 60-minute window for 9 minutes. The first-start loans of the stand-in end 2 hours before now, so that window starts empty | – |
| J1.1 | **the merge is really cut:** 2,000 titles, snapshot of 1,000, each shard's own list cut at 1,000 too. With popularity 1/rank, rank 1,000 has 2–3 loans, so many tie there; ties go by title id | – |
| J1.2 | 2,000 titles spread by a hash over 4 partitions: about 500 each, hardly under 400 | 300 |
| later journeys | their titles have ≥ 20 loans. Above them can be at most the 600 catalogue titles, about 120 of J1's, and some 60 of other journeys: 780, under 1,000. J2's 5 loans in the last hour beat rank 500 of J1 | – |
| J2.1 | 6 s; a changed sheet goes out with the next publication | 15 s |
| J2.1 | between midnight and 03:00, "3 hours ago" is yesterday; on the 1st, yesterday is last month. The truth has the same rule, written separately | – |
| J3.1 | 10 at once need 10 of 16 producers | – |
| J3.2 | a clean stop leaves the group at once; start about 5 s (other apps measured 3.8–5.1 s) + 3 s joining + 4 s | 60 s |
| J4.1 | minute *m*−59 is the oldest inside: the window is *m*−59 … *m*. Started by second 15 and allowed 15 s, it ends by second 30 | 15 s |
| J4.1 | after J1, L is about 2,500: 3 × 2,700 loans = 17 requests of 500, about 1 s | – |
| J4.2 | next publication 2 s + moving the window on 4 shards under 1 s + the page 2 s = 5 s | 10 s |
| J5.1 | kill at second 8 of 20: about 35% counted | 10–90% |
| J5.1 | `stopped` after 10 s without new figures + 2 s = 12 s. It needs sending to go on past the kill only for 12 s, as it does | 15 s |
| J5.2 | start 5 s; the dead one's partitions are free 10 s after the *kill*, long gone; + 3 s joining + 26,000 loans at 16,000/s = 2 s + 4 s = 14 s | 60 s |
| J5.3 | the successor closes the open transactions as it starts, 5 s after the kill; if not, Kafka does after 10 + 2 s. Counting stands still that long, then 40,000 loans at most = 3 s + 4 s = 19 s | 45 s |
| J6 | `stopped`: 12 s, with a 2 s wait for the shard's connection inside | 15 s |
| J6.1 | reopened: next try ≤ 1 s + 2 s; 500/s × 40 s = 20,000 loans, 2 s; + 4 s | 60 s |
| J6.2 | crash recovery about 5 s **[estimate]**, names looked up again after 1 s; the same 9 s after it. The test keeps the truth, since the stand-in's books are in that Postgres too | 60 s |
| J7.1 | loan-ingest gives up after 4 s at most, under the gateway's 5 s | 5 s |
| J7.2 | Kafka up about 10 s **[estimate]** + open transactions 12 s at worst + clients and desks try again within 10 s + 8,000 loans handed in, 2 s = 34 s | 90 s |
| J7.3 | comparing pauses the desks and waits about 4 s for the mark. *Ever* lists all 600 titles, since each has at least 50 opening loans, counted on the desks' side too | – |
| J8.1 | the page's next question fails within 2 s, or after the gateway's 2 + 2 s: 6 s. Reading every 100 ms is far under the limit of 120 at once | 8 s |
| J8.1 | Redis still has the newest figures, so ready is the start, 5 s. Replayed old ones lose against its revision | 60 s |
| J8.2 | Redis up 1 s + noticed within 2 s + reading the topic: 16 MB files and what isn't compacted yet, tens of MB **[estimate]**, 3–5 s | 20 s |

The rule that a sheet becomes `final` needs 7 days, so no journey shows it. An integration test does, with the clock handed to
the service's constructor, as is usual for time; nothing in the running product can move it. SIGKILL can't be aimed between two
statements, so the exact moments (after a commit, before the position) are integration tests too. Frozen (not killed) Postgres,
Kafka, Redis and loan-counter, ten kills in a row, 100,000 loans at once, two instances of each service, `down` and `up` in the
middle of a burst, the change of day and of summer time are exploratory checks for QA.

### Local-only timings

| Setting | Local (Compose) | Production | Why |
|---|---|---|---|
| Trace sampling | 100%, desk traffic 1% | 10%, 0.1% | Jaeger keeps traces in memory |
| The desks and `/api/demo/**` | on | off | – |
| *Counting room* | on | off unless set | no sign-in |
| Desk's pause between tries | 2 s to 10 s | 5 s to 5 min | the stand-in's, J7 |

**The same everywhere,** so QA tests what would ship: sum 1 s, publish 2 s (the lesson: 5 s; a live board wants less), page 2 s,
`live` up to 10 s, late limit 7 days, keys 8 days, 4 partitions and shards, all timeouts.

## Ports and memory

All ports are bound to `127.0.0.1`. Published: the entry point and the infra ports.

| Slot | Port | Use |
|---|---|---|
| +00 | 31100 | gateway: UI, `/v1`, `/api` |
| +01 … +03 | 31101–31103 | loan-ingest, loan-counter, top-titles (`bootRun` only) |
| +20 | 31120 | TimescaleDB |
| +21 | 31121 | Redis |
| +22 | 31122 | Kafka (host listener) |
| +30 / +31 | 31130 / 31131 | Jaeger UI / OTLP HTTP |
| +40 | 31140 | desks (stand-in; `bootRun` only) |
| +50 … +54 | 31150–31154 | management ports: gateway, loan-ingest, loan-counter, top-titles, desks |
| +90 | 31190 | Vite dev server |

| Container | `mem_limit` | JVM heap | CPUs | Lesson measured (in use) |
|---|---|---|---|---|
| gateway (+ UI) | 448m | 192m | 2 | 182 MiB |
| loan-ingest | 448m | 192m (16 producers) | 1 | 175 MiB |
| loan-counter | 640m | 320m (the lesson's) | 1 | 212 MiB |
| top-titles | 384m | 160m | 1 | 220 MiB |
| desks (stand-in) | 384m | 128m | 1 | – ; about 180 MiB **[estimate]** |
| postgres (TimescaleDB, 4 shards + desks) | 512m | – | 1 | 109 MiB |
| kafka | 768m | 384m | 1 | 386 MiB |
| redis | 128m | – | 0.5 | 13 MiB |
| jaeger | 384m | – | 0.5 | 19 MiB |
| **Total** | **4.0 GB of limits** | | 9 allowed, **about 4–5 used** in a burst **[estimate]** | **1.3 GiB without desks; expect 1.5 GiB idle, 2.1 GiB under load [estimate]** |

Docker Desktop has 13.5 GB and 10 CPUs here, so it fits next to an IDE and the showcase dashboard.

## Deferred to the second pass

Nothing here was researched or decided; it is the list to start from: Helm charts and k3d; the shards on servers of their own, and
TimescaleDB there; Kafka topics through the operator, several Kafka nodes and what 202 promises then; fixed instance numbers for
loan-ingest; replicas and scaling; network rules; a CDN in front of the board; where passes and a sign-in come from;
`DEPLOYMENT.md`, SLOs, the runbook and the cost; QA there with the timings measured again.

## Risks and build order

| # | Risk | Cheapest early check |
|---|---|---|
| 1 | **`countedUpTo` over transactions is new,** and a wrong one is worse than none | an integration test with loans handed in from many threads, some transactions held open or aborted: at each published value, every loan answered before it is in the figures. A second test shows the obvious way (the reader's own end) failing. Repeat with Kafka killed and loan-counter frozen |
| 2 | **Fixed producer names after a crash** (gaps 6, 14): the successor must really open all 16 and free the readers, and 16 must be enough for a burst | loan-ingest and Kafka only: kill it with transactions open ten times, note the seconds until a committed-only reader moves; then 1,000 requests of 20 over 50 connections |
| 3 | **loan-counter after a SIGKILL:** how long until a new one gets the partitions, with the 10 s limit | kill and start it ten times under load and write down the seconds; correct J5 |
| 4 | **The indexes on changing counts grow.** Every update of a popular title moves its index entry, on five tables and four shards sharing a CPU; and publishing now reads 1,000 rows per window and shard every 2 s instead of 5 | an hour at 1,000 loans a second: time of a publication, size of the day and ever indexes, dead rows. If needed, stricter autovacuum on these tables, or 3 s |
| 5 | **The board's motion** (100 rows, a change every 2 s) on a phone and a wall screen, without a jump | one page with canned answers before the backend exists: frame times, layout shift 0, rows keep their element |

**Build order** (→ = waits for; ∥ = can run in parallel, by separate people in separate folders)
1. Skeleton (`settings.gradle.kts`, `.env.example`, Compose infra, `init.sh` with the shards). ∥ Risk check 5.
2. → `contracts/`: the desks' API, the board's API, the two topics with their headers, the caller tokens, the window rules in words
   with test vectors (time zones, summer time, the edges of a minute). One person; everything after depends on it.
3. → ∥ `loan-counter/` ∥ `loan-ingest/` ∥ `top-titles/` with the catalogue file ∥ `desks/` ∥ `gateway/` ∥ `ui/` with canned
   answers ∥ `qa/` with its own truth, written by someone who isn't writing `loan-counter/`.
4. → risk checks 1 to 3 as soon as loan-counter and loan-ingest run; they may change the timings above.
5. → Compose with everything, `run.sh` with the first days' loans, the end-to-end test, risk 4, memory measured.
6. → README and ORIGIN, then QA on Compose.

loan-counter is the longest piece and can be split in two: reading and counting; publishing, sheets and marks. In step 3 nobody
writes outside their own folder, and changes to a contract go through whoever owns step 2. Tests that need Docker run one at a
time, and nothing else runs while risks 2 to 4 are timed.

**First start:** the stand-in hands in about 30,000 loans from 6 days ago to 2 hours ago through the front door, so the sheets
have something to show. Nothing writes into the shards from outside.

**Regression tests ported from the lesson's contracts** (the passing halves): `BaselineTest`, `ErrorResponsesTest`,
`GatewayUpstreamTest`, `RedisOwnershipTest`, `PrecomputedReadsTest`, `ServeStaleTest`, `BatchedWritesTest`,
`OffsetsInDbCrashTest`, `DatabaseOutageTest`, `EventTimeTest`, `VideoKeyShardsTest` (with a list of 3, so that the merge is cut
hard), `RollupsQueryTest`, `RunningSumTest`, `RequestOnceTest`. New: gaps 1–16, two counters, two readers, summer time.

## Scope options

Compared on this pass only: code, Compose and QA. Services and stores are the same in all.

| | Leaves out | Saves | The product loses |
|---|---|---|---|
| **A. As planned** (recommended) | – | – | – |
| **B. No sheets** (the smaller version) | screen 2, "came in later", the `final` rule, the sheet half of J2 | about a seventh of the work **[estimate]**; no memory | the office, and with it the reason for exact counts; hour rows would be written and never read |
| **C. A smaller stand-in** | the line cut, the van, *Compare the books* | a few hundred lines; hardly any memory | the proof on screen that nothing is lost or counted twice; QA's own truth stays |

If it must shrink, take **C** first, then B; keep the 7-day limit, which the repeats need anyway.

## Open questions (as asked)

1. **How late may a loan be handed in?**
   - *Recommended:* 7 days. It covers a van's week, and it is what lets a sheet become final and keys be forgotten. Longer costs
     rows (one per request and shard) and makes the office wait longer.
   - Alternative: 31 days, so a month closes one month later.
2. **Full version, or B (without sheets)?**
   - *Recommended:* the full version. The live board is what people look at; the sheet is why it must be exact, and it costs no
     service, call or store.

## Decisions (orchestrator, 2026-12-18, under the user's delegation)

Approved after a revision the user asked for: the architecture is the lesson's finished version, not a new design. Recommended
answers taken: (1) loans may be handed in up to 7 days late; (2) the full version, with the sheets. First pass: code,
Compose and QA on Compose.

## Decisions (user, 2026-12-31)

The user approved the plan, shown again with six additions, and took the recommendations: the full version with the sheets; loans at most 7 days late.
Where this section differs from the text above, this section wins. The lesson was read again at `4cd73ef6` (last changed in `45c3862f`).

1. **Gap 17: ties are cut in two orders.** Each shard cuts its list in the database's collation (`en_US.utf8`), the merge sorts in Java's order. They agree today only because
   the Alpine image's C library sorts by bytes (seen in `timescale/timescaledb:2.32.2-pg18`); elsewhere the wrong titles could be cut at rank 1,000. Every title id column is
   `COLLATE "C"`, title ids are ASCII, and the merge compares the same bytes. A test reads the columns' collation, so it fails whatever the image does.
2. **Gap 1 is confirmed:** Postgres refuses `0000-01-01T00:00:00Z` ("date/time field value out of range").
3. **The gateway forwards with Apache HttpClient** (the lesson's `ProxyClient` since #72: no cookies, retries or decompression, enough connections, each checked before it is used again).
   The JDK's client sometimes hung on bodies of 30 KB and more.
4. **One exchange through the gateway takes at most 8 s in all** (`ExchangeDeadline`; the read timeout doesn't run while a body is written). That is under the desk's 10 s.
5. **loan-ingest is ready once** every partition of `loans` answers and its 16 producers are open. With Kafka away it starts, isn't ready, and goes on trying.
6. **A desk's pass and the caller tokens never appear in logs, traces or errors.**
7. **Tests and scripts use `127.0.0.1`,** not `localhost`, whose lookup sometimes takes 5 s on this Mac.

This pass: code, Docker Compose, QA on Compose; one fix round, major findings only, then the code is frozen. A pull request at the end; merging waits for the user's word.
Before the builders start, risks 1 and 2 are checked with throwaway code. If one fails, it goes back to the user before `ACCEPTANCE.md` is frozen.

### What the risk checks said (2026-12-31)

Throwaway code against real brokers, on the laptop, without HTTP, passes or Spring; the shards were in memory.

1. **`countedUpTo` holds:** 0 wrong marks of 3,726 in 32 runs, with Kafka killed or frozen, the reader frozen, and two readers. The obvious way claimed too much in all 21 runs that had transactions held open.
2. **Kafka 4.4.0 doesn't.** Killed twice with transactions open, it lost commit markers and counting stood still for good: 6 of 6 runs, against 0 of 3 on 4.2.2 and 0 of 1 on 4.4.1-rc1. It is [KAFKA-20734](https://issues.apache.org/jira/browse/KAFKA-20734), a blocker, fixed in 4.3.3 and 4.4.1, neither of them released.
   **Decided by the user: the broker is `apache/kafka:4.2.2`,** in Compose and in every test; the Java client stays Spring Boot's 4.4.0. Move to 4.4.1 once it is out.
3. **Sixteen producers with fixed names hold,** opened side by side (a reader moves on 1.0 to 1.6 s after the successor's first call; without a successor 9.5 to 11.1 s after the kill), with a fair queue in front, and a broken one opened again after the answer, not during it.
   1,000 requests of 20 over 50 connections: 1.5 to 5.2 s. Their memory: 2.5 MB more heap.
4. **The position to save is the consumer's own** (`position()`), not "the last record + 1", or the mark stops when the loans do.
5. Kafka's port opens 14 to 16 s after a start, not 10: J7.2 adds up to 42 s of its 90.

## Kubernetes (second pass)

Planned, built and tried on 2027-01-01. `deploy/DEPLOYMENT.md` is the guide; this is what was decided and why. Copied from `digital-wallet/deploy` (charts, guide), `scaling-reads/deploy` and
`strava/deploy` (Valkey).

**Scope.** The user, 2027-01-01: on k3d it is enough to show that the app can be deployed; intense resilience testing doesn't belong there, and the laptop hasn't the resources. So on k3d: a fresh install with one pod of each
service, J1, J2 and J4 in one run, the audit of the shards, odd requests through the Gateway, the network policies, one upgrade and rollback, a clean uninstall. J3 and J5 to J8 stop or kill a part, or close a shard: on compose only, skipped on k3d with that
reason (`qa/support/fixtures.ts`; no journey file changed). No helpers that kill or freeze on k3d.

### Decisions
| | Decided | Why |
|---|---|---|
| A. Kafka | `apache/kafka:4.2.2` as a StatefulSet in the data chart | No released Kafka newer than 4.2 has the fix for KAFKA-20734, and Strimzi 1.4.0 takes only 4.3.0 to 4.3.2 and 4.4.0. An older Strimzi would break the apps on 4.4.0. Ends with a Strimzi that lists 4.3.3 or 4.4.1 |
| B. Postgres | CloudNativePG with our own image, TimescaleDB 2.32.2 | As in compose. CloudNativePG's own image has 2.32.0, whose background jobs fail on Postgres 18.7 |
| C. `timescaledb.license: apache` | Yes | It shows that the app needs nothing of the Community Edition |
| D. Envoy closes idle connections after 30 s | Yes, on k3d | The gateway service does so after 60 s, and a request at that moment would be lost |
| E. Pods | One each on k3d; two or more in the production values | Two of each but the desks ran on compose |
| F. First request | loan-ingest and top-titles get none until their producers are open, or they have figures | Otherwise a rollout sends desks to a pod that can't write |
| G. Production's Postgres | In the cluster, two instances, asynchronous | No managed Postgres on AWS has TimescaleDB. What a failover loses is read from Kafka again |
| Tests of two pods, kills, rollouts under load, a new judge | Dropped | Resilience tests, outside the scope |

### How it is built
- **loan-ingest is a StatefulSet,** `Parallel`: `INGEST_INSTANCE` is the label `apps.kubernetes.io/pod-index`. No change of code.
- **Kafka's listeners:** clients on 9092 through the Service `kafka`; the broker to itself (commit markers) and the controller on the pod's loopback, so neither the Service nor a policy can stop the counting.
- **Kafka's volume goes with the release.** Kept beside new shards, its loans would be counted a second time; gone beside old ones, every figure would say `incomplete`.
- **The services make the topics,** as in compose: without an operator there is nobody else.
- **The extension is made by the operator,** so `counter` has no more rights than in compose. `allowConnections` is never set: the operator would open a shard again that J6 closes.
- **Readiness without Kafka, Valkey and Postgres** (health group `traffic`); loan-counter's own says whether it counts.
- **The opening figures** are a ConfigMap from `contracts/data/opening.csv` (`--set-file`). With the stand-in on, the chart doesn't render without them.
- **Connections:** (pods + 1 + leaving) × 20 for loan-counter, 7 for the stand-in, 15 others: 82 of 120 on k3d, 115 of 150 in production. The chart refuses more.
- **QA:** address, SQL, pods and the desks' key go through kubectl with `QA_ENV=k3d` (`qa/support/cluster.ts`).

### What came out differently, and what was found
- **With the licence `apache`, TimescaleDB's own job for old job history fails** and logs one error per shard, every few hours. Harmless: there are no other jobs.
- **Settings compared by `SHOW`:** the plan's list lacked `wal_buffers`, `min_wal_size`, `effective_io_concurrency` and `default_toast_compression`; they are set. `timescaledb.max_background_workers` is the default on both.
- **loan-counter exports no consumer lag,** and its group's place in Kafka isn't the real one. So "counting falls behind" has no alert; a probe has to ask the board (DEPLOYMENT.md, "SLOs and alerts").
- **Production's connection sum counts every leaving pod,** so a third loan-counter needs a higher `max_connections` than 150.

### The risks that were checked
| | Outcome |
|---|---|
| T1. Our image, the extension or the migration fail under the operator | They work, at the first try. A shard closed by hand stayed closed |
| T5. Envoy answers for the app | It passes on the 413, both keys and the missing length. It makes odd paths plain, as in the other apps |
