# QA summary: scaling-reads (Thistlewick)

## Review round: checks that could say "ok" for nothing

**Run:** 2026-12-18, local, 17:14–18:36 UTC, after a fresh `run.sh reset`, done by the builder. **8 of 8 journeys pass (3.4 min).** CodeRabbit read run 2's
changes and found nothing in the cache itself, but showed that several of the scripts behind "B1 and B2 are gone" could pass without
having shown anything. All nine points were true. The scripts were corrected and everything that rests on them was run again:

| Script | What it let pass | With the corrected script |
|---|---|---|
| `after-a-freeze.mjs` | a crowd check that was killed; "writers" who changed nothing | six troubles four times each, up to 133,207 changes in a freeze: 24 of 24, 0 foreign pages, 0 needless queries |
| `cached-crowd.mjs` | people who got no page; pages that weren't cached beforehand | 50 to 500 people, 12 times each: 18,600 reads, all from the cache, 0 queries |
| `race.mjs` (used by three scripts) | an older page at the very instance that made the change; a race in which nothing was read or changed | 44 races, 1.9 million reads: 0 older pages at that instance, 0 older than a confirmed change anywhere |
| `two-staleness.mjs asleep` | products nobody had asked for, or none at all; it could leave app-2 frozen | 0 of 90 old pages in all six parts, **but that shows little:** see below |
| `inputs.mjs` | judged one answer and printed another | 142 of 142, with the new cases |
| `after-a-start.mjs` | nothing, but it could wait for ever | 4 starts: a change was "everywhere" within 91 ms of the first answer, and the read after it found Redis in use |

**Looking back:** in all 54 earlier races the number of older pages at the instance that made the change was printed, and it was 0 every time. So this was
a gap in the verdict, not a hidden finding about the app.

**`asleep` never reached the rule it was meant to show.** The script now prints how many late pages Redis refused: none, in all six parts. On waking,
some command to Redis that was under way has timed out, and the gate is closed before app-2 can store anything. So a new part, `caught`, stops
app-2 with the old pages already waiting in its socket. With the 6 s limit switched off (a build for this check only) **14 of 14** products showed the
old page at the other instance; with it, three times, all 14 were refused and 0 showed it.

**A mistake of the fix round, found here.** m8 had been given a limit of 3 s for a change's statements together. It didn't help with m8, and with
Postgres frozen it made the slowest change take **12 s** instead of 3: the limit becomes a query timeout of the JDBC driver, which asks the same
frozen server to cancel and waits up to 10 s for that. `outages.mjs` printed the 12 s and said "ok". The limit is gone, a test shows the difference
(13.0 s before), the script now fails beyond what the README promises, and the slowest change in a freeze is 3.0 s again.

**Two findings in the app,** each with a test that failed first: a product's name or description could consist of letters that nobody can see (U+3164, U+FFA0
and a few more); and older reviews that arrived after the list had begun anew were added to it all the same, which left a gap (12 of 20 reviews shown).

The journeys, `outages.mjs`, the fourth round of freezes and everything with two instances ran on the final build; the rest on the one before, which differs
only in the limit that was taken out. Another project's tests kept the machine busy in between (load up to 69 on 10 CPUs). No check failed for that.

## Run 2: local, after the fix round

**Run:** 2026-12-18, local (Docker Compose), 16:02–16:51 UTC, after a fresh `run.sh reset`. Done by the builder, who also made the
fixes: not an independent run. **8 of 8 journeys pass in one run (3.4 min), and J3 five more times.**

| Finding | | What was done, and how it was shown |
|---|---|---|
| B1 mixed-up answers | fixed | See below. `after-a-freeze.mjs`: all six troubles five times each, with 4,967 to 139,352 changes in those that write: no foreign page, no needless query, always back within 10 s |
| B2 an old page comes back | fixed | A page is stored within 6 s of Redis's time before Postgres was read, or not at all; judged by Redis, in the script. `two-staleness.mjs asleep`: five times, frozen and cut off from Redis for 66 s each: 0 of 90 products showed an old page, all ten times |
| M1 long words, M2 vanishing reviews | fixed | `mischief.spec.ts` |
| m1 half a character, m2 invisible names and text turned around | fixed | refused with a 400 that says so; `inputs.mjs` |
| m3 `0x10`, m4 strange addresses, m5 360 px | fixed | `mischief.spec.ts` |
| m6 why Redis counts as away | fixed | the log names the cause, e.g. `RedisCommandTimeoutException: Command timed out after 200 millisecond(s)` |
| m7 stack traces of broken changes | fixed | one line by `ApiErrors` instead |
| m8 a change that takes 10 s | **open** | a limit for all its statements together was tried and taken out again (see the review round); each step has its own limit and they add up: 9.6 s in this run, with Postgres at 3% of a CPU. Every refusal was honest (README, known limits) |

**B1, the cause.** The marks that piled up used the 10 MB of direct memory, but the mix-up happened on the other side: the client
(Lettuce's `CommandHandler.channelRead`) then had no memory to read an answer *into*, dropped the bytes it held, failed one
command, said so at DEBUG level only, and left the connection open. From there on every answer was taken for another
question's; in the log, `Invalid first byte: 114 (r)`, the middle of somebody's page. The shortage is the process's, so a new
connection had it too.

What closes it: nothing is sent while Redis counts as away (with that alone, and still 10 MB, 109,242 changes in a freeze of 25 s
did no harm); a connection on which anything failed is never used again (squeezed to 2 MB, the client lost 24 answers: every time
the app noticed, opened a new connection and found back; no foreign page); a reader checks that the page is the one it asked for
(never needed in any run; a unit test shows it works). The app also has 64 MB of direct memory now.

**Found on the way.** In the first attempt at this run J3 failed: one `HMGET` took more than 200 ms in a rush of 300, with Redis well,
and 34 of 300 people didn't get the page from the cache. The container was so small that the JVM had chosen the Serial collector,
which stood still for up to 135 ms while the app warmed up. With G1 the longest stop was 47 ms. What is left is a really cold app:
1,000 people 0.7 s after a start cost 49 queries instead of 1 (README, known limits).

**Two of QA's checks were wrong about the app** and were corrected, their assertions unchanged: `outages.mjs cost` sent 600 requests and
counted 500, and took products for cached whose only readers had been told "busy". Both were then run again: 250 queries for 250
products, then 0. `stores.mjs` was also repeated on an app that had been running for 18 minutes: 1 query for 1,000 people.

Memory, highest seen: app 502 MiB of 640, visitors 297 of 384, Postgres 161 of 512, Redis 16 of 128, Jaeger 152 of 384.

## Run 1: local, the first run

**Run:** 2026-12-18, local (Docker Compose), 14:44–15:31 UTC, after `run.sh reset` and `up` (which built both images), commit
`702c897`. QA agent and observer in one. The report folder `qa/reports/2026-12-18-1444-local/` (logs, stats, videos, every
script's output) is local and not committed.

**8 of 8 journeys pass (3.2 min, no retries). 2 blockers, 2 major findings, 8 minor.** The books agreed at the end: 2,647 products,
67,202 reviews, no summary that differs, no open note. No review was lost or counted twice. The first blocker breaks more than
the promise: after a long freeze of Redis, people can be given **another product's page**.

### Journeys (14:44:50–14:48:05 UTC, nothing else running)

| | Result | Key numbers |
|---|---|---|
| J1 browse and read | ✅ 4.4 s | |
| J2 a review shows up at once | ✅ 5.0 s | |
| J3 a hot page expires | ✅ 58.9 s | 300 answers: 1 rebuilt, 61 waited, 238 from the cache; again: 300 from the cache |
| J4 spread over the copies | ✅ 11.2 s | 2,000 `HMGET`s on 8 keys, 229 to 270 each |
| J5 reviews while reading | ✅ 21.1 s | 4,000 reads, 21 queries, 20 reviews, 0 older |
| J6 Redis dies, then freezes | ✅ 1.2 min | 12,000 answers, all 200; at most 12 reads at the database; 30 reviews, 0 older; the note gone after 0.4 s |
| J7 the app is killed | ✅ 12.4 s | first read after the start 200 in 1.1 s; queries: 1 of the dead app, 1 of the new one |
| J8 Postgres goes away | ✅ 7.6 s | a page that isn't cached: 503 after 1.0 s |

### Findings

**Blocker**

- **B1 (fixed in run 2). After a long freeze of Redis under many changes, the app mixes up Redis' answers, until it is restarted.** Redis is
  well again, nobody writes, every page is cached, and then 100 or more people open different products at once:
  - **they are given another product's page:** 127 readers in one run of 18,600 (asked for 257, got 103, `from: cache`), 5 in another;
  - **the app gives up on a healthy Redis:** thousands of reads go to Postgres, in nearly every round from 200 people on;
  - **sometimes it never finds back:** `cache: AWAY` for 2 min 50 s (15:16:21–15:19:10) with both stores healthy, no note open
    and nobody asking. `MONITOR` shows its `PING` every second, answered at once, and the app waits for an answer it can't
    match. Nothing is in the log meanwhile. It came back 1 s after its connection was closed from outside.

  In the traces `HMGET` fails with `UnsupportedOperationException` in `KeyValueListOutput.set`: the rest of one answer is read as
  the next command's, and from there on each command gets somebody else's. A new connection doesn't cure it, a new process does.

  *Why:* a change is marked even while Redis is away, so the marks pile up unsent in the client, outside the heap. The image's
  memory calculator allows 10 MB there (`MaxDirectMemorySize=10M`; `JAVA_TOOL_OPTIONS` sizes every region but this one).
  **With 64 MB and nothing else changed, the same two freezes did no harm.** More memory moves the limit; what is queued while
  Redis is away still has none.

  *How much it takes:* 3,500 to 4,600 changes in a freeze of 10 s were enough, twice out of twice; 617 in 5 s weren't. The first
  `OutOfDirectMemoryError` came in a freeze of 90 s with 30 changes a second. Killing Redis instead did no harm.
  In the sick app no page *older* than a confirmed change was seen (147,044 reads).

  Reproduce: `node exploratory/after-a-freeze.mjs "Redis frozen 10 s, 60 writers"` (1 min); all six troubles: 4 min. The wrong
  pages come by chance: 5, 0 and 0 in the three runs of this kind; the needless queries came every time.

- **B2 (fixed in run 2). An instance that stands still in the middle of a rebuild brings an old page back, for everybody.** app-2 was frozen
  (`docker pause`) while it rebuilt pages. app-1 then confirmed new prices, "everybody sees it now". 66 s later, when the marks
  had expired, app-2 went on and stored what it had read before: **app-1 showed the old price for 65 s**, for 2 of the 90
  products (asked for 1482: version 2 and 7.77, with version 3 confirmed). PLAN.md says that marks live "far longer than any rebuild
  that could still try to store something older"; that isn't so for a process that was suspended, and the README's list of what
  can still be old doesn't have the case. It is rare: the pause must outlast a page (54 to 66 s here, about 5 minutes in production), fall
  into the milliseconds of a rebuild, and nobody may read the product meanwhile. A blocker by the rule, not by its likelihood.
  Reproduce: `node exploratory/two-staleness.mjs asleep` (4 min, needs two instances). With app-2 only cut off from Redis for as
  long: 0 of 90.

**Major**

- **M1. One review with a long word pushes the page apart, for everybody.** 200 letters without a blank, and on a desktop (1280 px) the
  form for a review begins at 2,779 px, outside the window; with 1,000 letters at 13,497 px. A product's name does the same. On a phone a link
  of 85 characters is enough (87 px too wide at 360 px). `break-words` is there, but the grid's column grows with its content.
  Reproduce: `mischief.spec.ts`, "phone: long names and words stay inside".
- **M2. Reviews disappear from an open page.** With "Older reviews" open, each new review pushes one out of the newest five, and
  that one is shown nowhere: 12 on the page, 4 arrive, 4 of the others are gone. The button isn't offered any more, so only a
  reload brings them back. Reproduce: `mischief.spec.ts`, "older reviews are open, others arrive".

**Minor**

- m1. Half a character in a review (`"\ud800"`) is accepted and stored as `?`. `inputs.mjs`.
- m2. A name may be only U+200B (an empty-looking product), or hold U+202E, which turns the text after it around. `inputs.mjs`.
- m3. Stock room: a price of `0x10` is taken as £16.00 and `0b11` as £3.00. `mischief.spec.ts`.
- m4. The addresses `#/product?id=1/check` and `1/copies` say "Loading…" for ever, without an error. `mischief.spec.ts`.
- m5. At 360 px every screen is 12 px wider than the phone; at 390 px it fits.
- m6. "Redis is away (RedisSystemException)" doesn't say what happened: B1's cause is only in the traces.
- m7. 17 ERROR lines with a stack trace ("Application exception overridden by rollback exception") when Postgres was killed or slow in the middle of a
  change. The callers got an honest 503.
- m8. With Postgres slowed down to 3% of a CPU one change took 10 s to be answered (the limits are per statement). Refusals were
  honest.

### What held

About 1.8 million reads were compared with what had been confirmed before they began: **0 older pages**, but for B2.

- **Races, one instance** (`staleness.mjs`): 20 writers without a pause on 2 products; 40 products at once; 300 readers with 100
  writers; price and reviews mixed. Redis frozen for 0.15, 0.3, 1, 3, 10, 75 and 90 s; answering late, or taking no writes;
  killed and started 10 times; full, with 101,000 keys evicted in two runs; the app killed 8 times in the middle of writes (3
  notes left once, applied before the first reader).
- **2,000 open notes** after a freeze in which every product changed: the cache in use 1.7 s after the thaw, the last note gone after
  1.8 s, none of 2,000 reads meanwhile was older.
- **Two instances** (`two-staleness.mjs`, `two-instances.mjs`): writer and reader on different ones, both ways; one frozen for 1, 4 and 10 s,
  three times each; one killed; Redis frozen, killed, or refusing writes; Redis out of reach for one of them for 20 s. Only there did others
  see an older page, after answers that said "may take a few seconds": for 1.8 s at most, where the README allows 3.
- **Cost** (`outages.mjs cost`, `many-products.mjs`, on a healthy app): 500 cached reads are 500 `HMGET`s, and no connection but the sweeper's. 500
  people at once on 50, 100 and 250 uncached products: 50, 100 and 250 queries, then 0. 300 people on an expired page with two instances: 1 query. Made-up numbers,
  16,874 in a second or two: cached pages within 25 ms, nothing of them in Redis. `FLUSHALL` ten times under 200 reads a second: no error.
- **Outages** (`outages.mjs`, `stores.mjs`): Postgres killed, frozen or crawling, and both stores away with 1,000 visitors at once: nothing but the
  page, `busy` or `database-unavailable`, after 5 s at most for a reader. With both back, all was well by itself. 600 people waiting for a frozen Postgres
  didn't shut out cached pages.
- **Inputs** (`inputs.mjs`): some 110 odd ids, paths, bodies and texts: each a 4xx with a reason, but for m1 and m2. The demo route can't be
  aimed elsewhere; the actuator isn't on the public port; one SKU sent 20 times at once was added once.
- **The page** (`ui.spec.ts`, `mischief.spec.ts`): double clicks, two tabs, reload and back, the name switched while a review is on its way, keyboard
  only, contrast in both themes, and the words stay in the form when a review is refused.

### Observer

During the journeys: no ERROR; the WARNs match what was killed or frozen. In the whole run: ERROR lines are m7 and three
`OutOfDirectMemoryError` (B1). No container of `up` restarted by itself, no OOM kill. In the traces read (the newest at 15:22 and 15:31; Jaeger keeps 5,000)
no 2xx carries an error, every 5xx has one, and there is no flood of empty traces. None of the three passwords is in a log or in the traces
searched. Published ports are on 127.0.0.1 only.

**Memory peaks** (MiB; during the journeys / the whole run, of the limit): app 352 / 505 of 640, visitors 250 / 255 of 384, Postgres 91 / 156 of 512,
Redis 17 / 86 of 128, Jaeger 46 / 245 of 384. Highest sum at one moment, with two instances: 1,473.

### Not checked

k3d; Redis Cluster; the production lifetime of 5 minutes; B1 with two instances; a smaller number of changes over a longer freeze, to find B1's
exact limit; a database restored from a backup; a full disk; Safari, Firefox and screen readers.

The scripts run from `qa/`: `node exploratory/<name>.mjs [part …]`, `npx playwright test -c exploratory/playwright.config.ts`. `two-staleness.mjs` needs
`exploratory/two-instances.sh up` and then, so that app-2 can be asked directly on 31141, from the app's folder:

```bash
docker compose -p showcase-scaling-reads -f compose.yaml -f compose.two.yaml -f qa/exploratory/compose.direct.yaml --env-file .env up -d app-2
```

In run 1 `after-a-freeze.mjs` (B1), `two-staleness.mjs asleep` (B2), four tests of `mischief.spec.ts` (M1, M2, m3, m4) and three lines of `inputs.mjs`
(m1, m2) failed; since run 2 they pass.
