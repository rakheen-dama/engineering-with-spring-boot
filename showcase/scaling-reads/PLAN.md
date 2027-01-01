# Plan: scaling-reads

Source: `engineering-patterns/scaling-reads` (episodes 1–8), read at `145e476`; the module last changed in `e6eeb05`
(2026-12-15). Status: approved 2026-12-18 (see Decisions).

**Scope of this pass:** code, Docker Compose, and QA on Compose. Kubernetes comes later ("Deferred").

Marks on claims about outside software: **[docs]** read in the official documentation today; **[source]** read in the
library's source (Lettuce 7.8.0); **[QA]** measured by an earlier showcase app; **[unchecked]** from memory, to be
checked in the build. Everything said about the lesson's code was found by **reading it, not by running it**.

## 1. Product

**Thistlewick**, a small shop for garden tools, seeds and pots, shown through its catalogue. Shoppers browse a category,
open a product, read what others thought of it and leave a review of their own. The shopkeeper adds products and changes
prices. Almost everything that happens is reading, and now and then one product is in the papers and everybody opens the
same page. The catalogue must stay quick for the database to serve, and yet a new price or review must be there for the
next person who looks. A **visitor generator**, clearly labelled as outside the product, plays such a crowd.

(A quick search found no shop of that name. It is a working name.)

## 2. Choices

The scenario: thousands of reads for one write, a few thousand products, very uneven interest (one product can draw half
of all reads), and readers who expect a review they just sent to be there. One Postgres, one Redis, several app instances.

**The lesson has no measurements:** its results table is empty and there is no `load-tests/scaling-reads`. The reasons
below are its contracts, which count, and not speed.

| Concern | Options in the lesson | Kept | Why (episode / contract) | Assumptions | Switch to … if |
|---|---|---|---|---|---|
| Reading one product | `naive` (3 queries) / `indexed` (one join) | **one statement**, and an index for each thing it looks up | ep 1–2, `ProductReadContractTest`: same answer, 1 round trip instead of 3 | the page needs one product | – |
| Rating and number of reviews | counted from all reviews at each read / `denormalized-stale` ❌ / `denormalized` | **a summary row per product, changed in the same transaction as the review** | ep 4 `DenormalizedLiveStrategyTest`; ep 3 without the update stays at the old figures | reviews of one product arrive a few per second at most: they queue for its row | hundreds of reviews a second on one product: collect them first (scaling-writes) |
| Pages read again and again | `stale-cache` ❌ / `versioned-cache` | **Redis in front; a write makes the cached page unusable at once.** Every page carries its version (see below) | ep 6 `VersionedCacheStrategyTest`: the next read shows the change; ep 5 ❌ doesn't | a page is read many times between two changes | a product changes nearly as often as it is read: let the writer put the new page in itself |
| Many readers miss at once | `stampede-naive` ❌ (20 readers, 20 queries) / `coalesced` (1) | **one rebuild at a time, the others wait for it**, also across app instances | ep 7 `StampedeContractTest`, `CoalescedCacheStrategyTest` (the late reader) | – | a few instances and cheap rebuilds: drop the turn in Redis, accept one query per instance |
| Everybody reads one key | `hotkey-naive` ❌ / `fanout` (8 copies, one picked at random) | **8 copies of every page** | ep 8 `FanoutCacheStrategyTest`: 100 reads use all 8 keys | a page is about 1.5 KB, so 8 copies of 2,000 pages are about 24 MB | a far larger catalogue: copies only for products that are hot right now; or a short-lived copy inside each instance |
| Expiry | fixed 5 min | 5 min, **±10% per product** | lesson's value; the spread keeps pages that were cached together from expiring together | changes don't rely on expiry: it is the safety net and keeps unread pages out of Redis | – |
| The list of a category | – (the lesson's summary table, unused by its cached reads) | **read from the summary table, 24 rows by index, not cached** | this is what the summary is made for: no join, no counting | lists are opened far less often than products | lists become the hot page: cache the first page the same way |

**One honest remark about the copies.** With one Redis server, 8 copies spread the reads over 8 *keys*, not over servers:
the same process still answers all of them. The lesson's contract counts keys too. The copies take load off a machine only
when Redis is a cluster and they land on different nodes. The app is built for that (no script touches two keys, no key
names tie copies together), and the README says what is and isn't gained here. See open question 1.

### What the version means here

The lesson's `versioned-cache` deletes the key and has a `product.version` column that no read uses. Its README names keys
that carry the version as the alternative. Here **the version goes into the value, not into the key's name.** With the
version in the name, a reader must first ask which version is current. That answer would itself be one key that every reader
asks for: the hot key is back, and the 8 copies are useless. With fixed names a hit stays **one command on one key**.

Each copy is a small Redis hash, `product:{id}:{copy}`: field `v` is the version, field `view1` the page as JSON. A copy
with `v` but no page is a **mark**: "there is a version 8; anything older is worthless". One short Lua script does all the
writing: a copy never goes back to a lower version, and a mark never wipes a page of its own version. Marks live as long as
pages do, which is at least 30 s and so far longer than any rebuild that could still try to store something older.

### The read path

`GET /api/products/{id}`
1. Pick one of the 8 copies at random. `HMGET product:42:5 v view1`. **A page: done.** One command, no database
   connection, no transaction.
2. Nothing there, or only a mark: join this product's **rebuild** in this instance. A reader never uses a rebuild that was
   already reading the database when the reader arrived. It waits for the next one, which starts by looking in Redis, and
   normally finds what the first one left there. So 300 readers cause one query, and nobody gets an answer older than
   their own question.
3. The one that rebuilds takes one of 14 **database turns**, then the product's turn across instances
   (`SET product:42:rebuild <token> NX PX 6000`), and looks at its copy once more (the lesson's late reader). If another
   instance has the turn, it looks every 25 ms for up to 1 s, then rebuilds anyway.
4. One statement: the product, its summary row, the newest 5 reviews. One statement sees one moment, so version and
   content belong together. 7 rows at most, whatever the number of reviews.
5. Write all 8 copies, unless a copy already knows a newer version. Give the turn back, then let the waiting ones go.

### The write path

`PUT /api/products/{id}/reviews/{shopper}` (and, the same way, a price)
1. One transaction: lock the product's summary row; insert or change the review; add it to count and sum; raise the
   version; note "product 42 must be refreshed, version 8" in `pending_refreshes`. Commit. From here on it is true.
2. Put the mark for version 8 on all 8 copies (one trip). *(Changed after QA, 2026-12-18: not while Redis counts as away. The
   marks piled up in the client until it had no memory to read answers into; the note is there for that.)*
3. Delete the note. Answer 201 with the new page's figures. **Every read that starts after this answer shows the review.**
4. If step 2 fails or the app dies: the note is still there. Every instance looks every second for notes older than 1 s
   and does steps 2–3. The answer then says so: "in, may take a few seconds to show everywhere".

A shopper has one review per product; sending it again changes it. So a repeat after a lost answer counts nothing twice.

### Problems that appear only when the episodes are combined

| # | Problem | Solution |
|---|---|---|
| 1 | **Version in the key × copies.** Asking for the current version is a new hot key | version in the value (above) |
| 2 | **Copies × stampede.** Each copy misses by itself: an expired hot page could cost 8 rebuilds, not 1 | the rebuild belongs to the product, and fills all 8 |
| 3 | **A write during a rebuild.** The rebuild has read version 7, the write deletes the key, the rebuild then stores 7: old for up to 5 min. A delete leaves nothing that could stop it | the mark: version 8 stays behind and refuses 7. (The same danger, "stale sets", is described in Facebook's [memcache paper](https://www.usenix.org/system/files/conference/nsdi13/nsdi13-final170_update.pdf), section 3.2.1 **[docs]**) |
| 4 | **One-at-a-time × fresh.** A shopper sends a review and reloads; the read joins a rebuild that began before the review, and gets the page without it | join only a rebuild that hasn't read yet (step 2 of the read path) |
| 5 | **Copies × fresh.** Eight copies can't change in the same instant | the writer answers only when all 8 are marked; readers in between were concurrent with the write. The page in the browser never replaces a version with a lower one |
| 6 | **Several instances.** The lesson's waiting list is inside one JVM: N instances, N queries | the product's turn in Redis. It only saves work; correctness rests on the version. So a holder that dies costs 1 s of waiting, nothing else |
| 7 | **Two stores, no common transaction.** App killed, or Redis away, between commit and mark: 5 min of old pages (in the lesson's summary table: for ever) | the note in `pending_refreshes`, written with the change |
| 8 | **Redis back after a freeze** still holds the pages from before | an instance that lost Redis doesn't trust it again until every open note has been applied |
| 9 | **Redis restarts empty during a rebuild,** and the mark is gone with it | every lost connection raises a counter; a rebuild that began under another count isn't stored |
| 10 | **Cache hits that need the database.** The lesson's `versioned-cache` opens a transaction before it looks in Redis | no transaction on the read path, so cached pages outlive a database outage |
| 11 | **Two releases at once** (rolling update) with different page formats | the format is the field's name (`view1`, later `view2`) in the same key, so either release's mark stops both. The number of copies is a constant in the code: raising it takes two releases, first mark more, then read more |

**What can still be old, and how long:**
- A write whose mark failed: up to 3 s at *other* instances (note 1 s old + look every 1 s + margin). Its answer says so.
- Someone empties Redis by hand (`FLUSHALL`, no lost connection), or memory pressure evicts a mark, in the few ms in which a
  rebuild overlaps a write: up to the expiry. Accepted, in the README.
- Postgres restored from a backup: versions go back while Redis remembers higher ones. The runbook empties Redis.

### Dropped

- every ❌ option (`DenormalizedStale`, `StaleCache`, `StampedeNaive`, `HotKeyNaive`) and the early steps the later ones
  replace (`Naive`, the all-reviews join);
- `ProductReadStrategy`, `?strategy=`, `ReadMetrics`, `CacheMissGate`/`OpenMissGate`/`HeldMissGate` (a hook in main code;
  tests replace an ordinary collaborator instead), `spring-boot-docker-compose`;
- JPA: every read and write here is explicit SQL through `JdbcClient`.

Nothing the lesson runs is dropped: Postgres and Redis both stay.

### Gaps in the lesson code to close (found by reading)

1. An old page can be stored after the delete (problem 3) in `versioned-cache`, `coalesced` and `fanout`. The freshness
   contract writes and reads one after the other, so it can't see it. `coalesced` also has problem 4.
2. `VersionedCacheStrategy.getProduct` is `@Transactional`: a hit takes a database connection.
3. The change and `onProductUpdated` are two steps with nothing in between to repair them. If the second never runs, the
   cache is old for 5 min and the summary until the next write to that product. If Redis is away, a price that was saved
   answers with an error.
4. Two refreshes of one summary at once can end with the older figures: each counts first and then waits for the row.
   Review counts can be lost until the next write.
5. `fanout` doesn't coalesce; `coalesced` has one key. No class does both.
6. A failing Redis fails the read; nothing falls back to Postgres. No timeout is set for Redis (Lettuce's default is 60 s
   **[source]**).
7. `DenormalizedLiveStrategy` answers without a description. No endpoint adds a review. A price below zero or too large
   isn't checked (the column's overflow would be a 500). `ReadMetrics` keeps an entry for every key, for ever.
8. Unknown products are asked of the database every time. Kept so on purpose: see "Known limits".

## 3. App shape

| Module | From the lesson | Owns | Notes |
|---|---|---|---|
| **app** | the whole module, reshaped | Postgres `thistlewick`, Redis keys `product:*` | Entry at 31100: UI from its jar and `/api`. Packages: `catalogue` (lists, products, prices), `reviews`, `pages` (the read path: `ProductPages`, `Rebuilds`, `Copies`, `RedisGate`), `changes` (the one door for every write: transaction, version, mark, note, sweeper), `support`, `web` |
| **visitors** | plays k6's role | – | **Outside the product.** A small Spring Boot service that reads and reviews through the public API: "everybody at once" and "steady stream". Tallies what each visitor was told, and how many answers were older than a review already confirmed. Reached through `/api/demo-visitors/**`, which exists only where its address is configured, as in contention |

**Data model** (Flyway, one database and one user):
- `categories (id, slug, name)`: fixed set;
- `products (id, sku unique, name, description, price, category_id, created_at)`;
- `product_summaries (product_id pk, category_id, name, price, category_name, rating_sum, review_count, avg_rating stored
  generated, version)`: what a list row shows, plus the version of everything on the page. Count and sum instead of the
  lesson's average, so a review is one addition and not a recount of 20,000 rows. `STORED` must be written out: Postgres
  18 makes generated columns virtual by default **[docs]**, and a virtual one can't be indexed **[unchecked]**;
- `reviews (id, product_id, shopper, rating 1–5, comment, created_at, edited_at)`, unique `(product_id, shopper)`;
- `pending_refreshes (product_id pk, version, noted_at)`: normally empty.

**Indexes, each for one query:** `reviews (product_id, id DESC)`: the newest 5 are read directly, without sorting
the other 19,995 **[docs]**; `product_summaries (category_id, avg_rating DESC, product_id DESC)` and `(category_id, price,
product_id)` for the two list orders. Paging goes by the last row seen, not by offset.

**Redis:** `redis:8.12.1-alpine`, password, nothing kept on disk (a restarted cache is an empty cache, never an old one),
`maxmemory 64mb` with `allkeys-lru`, the documented default advice for uneven reading **[docs]**. Spring's
`StringRedisTemplate`, as in the lesson.

**Demo data** (only with `DEMO_DATA=true`, its own Flyway folder): 6 categories, 2,000 products, 60,000 reviews, 20,000 of
them on one trowel. Without the summary, each rebuild of that page would read them all.

## 4. Production defaults

Copied and adapted from Frontrow and Copperbell, all from the first commit: configuration from the environment and
`.env.example`; `ProblemDetail` with a `code`; validation (price 0.01–99,999.99 with at most 2 decimals, comment ≤ 1,000 and
description ≤ 2,000 characters, no NUL characters, numbers taken as sent); bodies ≤ 64 KB; OpenAPI; JSON logs with the trace
id; `X-Trace-Id`; Prometheus; graceful shutdown; the Tomcat error valve; accept queue of 1,024.

**Planned away from the start:**

| Problem in an earlier app | Here |
|---|---|
| No limit on requests at once filled the heap | 512 requests per instance (`RequestLimit`), of which at most 400 may be waiting for Postgres, so stuck misses can't shut out cached pages. One more: 503 `busy` with `Retry-After`, before any work |
| A rush emptied the connection pool | pool of 20 per instance; reads share 14 database turns, so writes, the sweeper and the health check always find a connection. 1 s for a turn or a connection, then 503 |
| Nothing restarted a dead process | `restart: on-failure` everywhere |
| Wrong blame in errors | `database-unavailable` and `busy` are told apart; Redis is never the reason for an error |
| 5xx spans without error status; traces of probes | both handled in `Observations`; sweeper, Redis probe and actuator untraced |
| Jaeger grew without end | newest 5,000 traces, `GOMEMLIMIT` |
| Rules fooled by encoded paths | `PlainPaths`; the demo route is decided on the decoded path Spring matches |
| Memory for made-up addresses | unknown products are cached nowhere; the map of running rebuilds empties itself; metric labels use route patterns |
| DNS failures remembered for 10 s | 1 s in the JVM (Postgres). Lettuce brings a resolver of its own **[source]**: check that it forgets quickly too |
| Redis client waited up to 30 s to reconnect | 30 s is Lettuce's default upper bound **[source]**: set to 1 s. Commands fail at once while disconnected (`REJECT_COMMANDS`), 200 ms timeout otherwise |

**Health:** liveness; `traffic` (this instance has started: what a load balancer asks), without either store, because an
instance without Postgres still serves cached pages; `readiness` (also the database) for `/api/system/health`, which lists
app, database, cache and visitors. Redis is shown but never makes the app "not ready".

### What readers and writers see when a store is away

| | Product page | List, older reviews | Review, price |
|---|---|---|---|
| **Redis stopped** | comes from Postgres, one query per product at a time, at most 14 at once. No error unless 14 turns are taken for 1 s: `busy` | as always | saved: 201. "May take a few seconds to show everywhere" |
| **Redis frozen** | the first readers wait 200 ms, then as above. One timeout closes the gate to Redis; a probe each second opens it again, after the open notes have been applied | as always | saved, 200 ms slower, same remark |
| **Redis emptied** | each product is rebuilt once when someone asks for it | as always | as always |
| **Postgres stopped** | cached pages keep working until they expire (5 min); the others 503 `database-unavailable` | 503, the page keeps what it shows | 503; nothing half done |
| **Postgres frozen** | as above; the others get an answer after at most 5 s (1 s each for a turn, the other instance and a connection, or 3 s for a silent socket) | 503 after at most 4 s | 503 after at most 4 s; it may or may not have been saved, sending it again is safe |

**Timeouts:** Redis 200 ms; connection 1 s; lock 1 s and statement 2 s (Postgres' side); silent socket 3 s; waiting for
somebody's rebuild 4 s; turn across instances 6 s (longer than the longest rebuild: 1 + 3 + 0.2 s); visitors' requests 10 s.
Flyway uses a connection without the statement limit.

**Known limits:**
- no accounts (open question 2); categories can't be renamed (a rename would have to raise every version in it);
- made-up product numbers each cost one index lookup. They share the 14 turns, so they can slow down rebuilds, but not
  cached pages or writes. Remembering unknown numbers would fill Redis; limiting a caller is an API gateway's job;
- HTTP caching and a CDN aren't part of the lesson; answers say `no-store`.

## 5. Screens

Top bar: name switcher (`alice`, `bob`, `carol`, or type one), environment badge, theme, link to the lesson. Tokens with the
corrected green from Frontrow.

1. **Catalogue:** category tabs, products with price, stars and number of reviews; order by rating or price; "Show more".
2. **Product:** description, price, rating, the newest 5 reviews, "Older reviews", and the shopper's own review (write or
   change). Asks again every 2 s while visible; a new review or price flashes.
3. **Stock room** (the shopkeeper's): add a product, change a price.
4. **Visitors** (demo, labelled "simulated, outside the shop"): "Everybody at once" (product, number up to 300) and "Steady
   stream" (product, reads per second up to 300, share on that product, a review every N s, seconds up to 120). Live tally:
   from the cache / waited for a rebuild / rebuilt / busy / error, a bar per copy, rebuilds, **answers older than a
   confirmed review: 0**. Beside it the 8 copies of the product: version, page or mark, seconds left.

**Behind the scenes panel:** the last 20 calls with trace links, and facts, for example:
- "From the cache: copy 5 of 8, version 12. Built by app-1 at 14:03:07. 1 Redis command, 0 queries";
- "Not in the cache (expired). You rebuilt it: 1 query, 7 rows read instead of 20,000 reviews; 8 copies written";
- "Waited for the rebuild of another reader / of another instance";
- "Review saved as version 13. 8 of 8 copies marked; the next reader rebuilds" or "Redis didn't answer: noted, will be done
  within seconds";
- "Redis is away: straight from Postgres";
- "The rebuild read version 12, but 13 exists by now: not stored".

## 6. ACCEPTANCE.md draft

Set-up: `run.sh up` (pages expire after 60 s ± 10% locally). Each journey makes its own products (except where it says
*the trowel*) and closes product pages it no longer needs, since an open one reads every 2 s. How things are counted:
- **Queries:** `calls` of the product-page statement in `pg_stat_statements`, before and after. It counts only statements
  that succeeded **[docs]**.
- **Commands per key:** `HMGET` lines of `redis-cli MONITOR`, without those marked `lua` **[docs]**. MONITOR slows Redis, so it
  runs only in J4.
- **Copies:** `GET /api/products/{id}/copies`. **Books:** `GET /api/products/{id}/check` counts the reviews and compares them
  with the summary and every cached copy; it must agree at the end of every journey.

**J1. Browse and read.**
1. On Catalogue, open "Hand tools", order by rating. → 24 products, best first; "Show more" brings 24 others, none twice.
2. In the Stock room add a product "J1 …" for 24.50. → Listed in its category with no reviews. A price of −1 or 1.999: 400
   naming `price`, nothing added.
3. Open it, then read it 20 more times. → The first says "rebuilt, 1 query", the other 20 "from the cache". Queries: +1.

**J2. A review shows up at once, everywhere.**
1. alice and bob have the same product open, all 8 copies hold version n.
2. alice sends 4 stars and a comment. → 201 "8 of 8 copies marked"; her page shows it; version n + 1.
3. Right after the answer, read the page 40 times through the API. → All 40 show the review and version n + 1. Queries: +1.
4. → bob's page shows it within 3 s without a reload. The list shows the new rating and count on its next load.
5. alice sends the same review again (the answer was "lost"). → Same figures, count unchanged.
6. Shopkeeper changes the price. → 40 of 40 reads show it.

**J3. A hot page expires, and 300 people want it.**
1. Read the trowel once, close the page, wait until no copy is left (at most 66 s).
2. "Everybody at once", 300 visitors. → 300 answers, all 200 and the same version; exactly 1 "rebuilt". Queries: +1.
3. Run it again at once. → 300 from the cache. Queries: +0.

**J4. A hot product is spread over its copies.**
1. Read a product once. Start MONITOR. "Steady stream": 200 reads/s for 10 s, all on it, no reviews.
2. → 2,000 answers, all from the cache. MONITOR: 2,000–2,010 `HMGET`s on 8 different keys, each of them 170 to 330 (250
   expected). Queries: +0.

**J5. Reviews while everybody is reading.**
1. "Steady stream": 200 reads/s for 20 s on one product, a review every second by 20 different visitors.
2. → 4,000 answers, no error. **Answers older than a confirmed review: 0.** Queries: at least 1 and at most 41, for 4,000 reads.
3. → Count = before + 20; `pending_refreshes` is empty; all copies agree with the books.

**J6. Redis dies under load, then freezes.**
1. "Steady stream": 200 reads/s for 60 s, half on one product, the rest over 500, a review every 2 s. After 10 s
   `docker kill` Redis; 20 s later `docker start` it.
2. → Every answer is 200 or 503 `busy`, at most 1% `busy`. Answers older than a confirmed review: 0. While Redis is away never
   more than 14 reads at the database at once, and no request ran out of connections. The badge says the cache is away.
3. → Within 5 s of Redis being healthy, answers come from the cache again. All 30 reviews are counted.
4. `docker pause` Redis. alice reviews a cached product. → 201 within 2 s, "may take a few seconds"; `pending_refreshes` has 1 row.
   bob's reads show the review although Redis still holds the old page.
5. `docker unpause`. → For the next 10 s every read shows the review; within 5 s the row is gone and the copies agree.

**J7. The app is killed in the middle.**
1. *A write.* Read a product; pause Redis; alice reviews it; `docker kill` the app. → The review is in Postgres, 1 row in
   `pending_refreshes`: the state a death between commit and mark leaves behind.
2. Unpause Redis, start the app, within 50 s of the first read. → Healthy within 60 s. **The very first read shows the
   review**; within 5 s the row is gone.
3. *A rebuild.* Pause Postgres; ask for a product that isn't cached; as soon as `product:<id>:rebuild` exists in Redis,
   `docker kill` the app. Unpause Postgres, start the app. → The first read answers 200 within 3 s; queries +1; 8 copies.

**J8. Postgres goes away.**
1. Read product A; B was never read. `docker stop` Postgres.
2. Within 40 s: → 20 of 20 reads of A are 200 from the cache. B: 503 `database-unavailable` within 5 s; its screen says so.
   A review of A: 503, and it is in no copy. `traffic` is UP, `readiness` DOWN, the banner names the database.
3. Start it. → Within 60 s B loads, the same review goes through, and the books agree. No process restarted by itself.

### Checked against the plan's own limits and timings

| Journey | What could contradict it | Holds because |
|---|---|---|
| J1 | 21 reads within the expiry | seconds, against at least 54 s |
| J2 | +1 query in step 3: alice's and bob's pages read too; the copies could expire in between | the product is new, so expiry is at least 54 s away and the journey takes seconds. Whoever comes first rebuilds and fills all 8 copies; the rest are hits. bob: page asks every 2 s, +1 s |
| J3 | 300 at once against 512 requests, 400 waiting, accept queue 1,024. Waiting ≤ 4 s | 300 < 400; one rebuild takes ms. Late ones are hits, so only "rebuilt = 1" is exact. An open page would refill the copies: closed. Trowel reads by others: none, journeys run one at a time |
| J4 | expiry during the run | read just before: 10 s + start < 54 s. 2,000 random picks of 8: 250 ± 15, the bounds are 5 standard deviations away. 2,000–2,010 allows for the first read |
| J5 | two rebuilds for one review | one is normal; a second only if a review lands during a rebuild: at most 2 × 20, and 1 for a product not yet cached. 20 visitors, one review each |
| J6 | 200 reads/s without Redis: 14 turns, 1 s wait | at 5 ms a query 14 turns do 2,800/s (an estimate; the first thing to measure). Reconnect ≤ 1 s + probe ≤ 1 s + notes < 5 s. Step 4: 200 ms + commit < 2 s. bob and alice use one instance, whose gate is closed |
| J7 | the cached page might expire before the check, which would prove nothing | the 50 s limit (54 s at the earliest); else start again with a new product. Step 3: the turn exists for at least 1 s (waiting for a connection), polled every 50 ms. It may outlive the restart by up to 6 s; the new instance waits 1 s at most |
| J8 | A expires | 40 s < 54 s. B: at most two failed connection attempts of 1 s each. Books need Postgres: checked after step 3 |

**Beyond the journeys** (`qa/exploratory`): two instances behind one address (below); Postgres frozen; `FLUSHALL` under load;
1,000 visitors at once (`busy`, no death); made-up product numbers; 20 reviews of one product at once; odd paths and inputs; UI
checks as in Frontrow.

**Two instances.** `compose.two.yaml` adds `app-2` and `front`, a plain nginx that takes turns, at 31140. Not part of `up`.
Checks: 300 visitors on an expired page → 1 query; J5's stream → 0 old answers, both instances in the tally; one instance
killed in the stream → the other goes on, any lost answers are only from that moment; a rebuild's holder killed → the other
answers within 3 s.

**Tests** (Testcontainers Postgres and Redis): the lesson's passing contracts (right page, freshness, stampede, late reader,
all copies used); each problem of section 2 by number, with two app contexts where it needs them; the plan of every query
(`EXPLAIN`: index used, at most 7 rows of 20,000); 30 reviews at once against the count; kill and freeze of Redis. A rebuild is
held between reading and storing by a test stand-in for `Copies`, not by a hook.

## 7. Local-only timings, ports, memory

| Setting | Local | Production |
|---|---|---|
| `CACHE_TTL` (at least 30 s, checked at start) | 60 s | 5 min (the lesson's) |
| `DEMO_DATA`, `DEMO_VISITORS_URL` | on | unset |
| `TRACING_SAMPLING` | 1.0; visitors start 1 trace in 50 | 0.1 |

All other numbers above are the same everywhere.

| Slot | Port (127.0.0.1) | Use |
|---|---|---|
| +00 | 31100 | app: UI and `/api` |
| +01 | 31101 | visitors (`bootRun` only) |
| +20 / +21 | 31120 / 31121 | Postgres / Redis |
| +30 / +31 | 31130 / 31131 | Jaeger UI / OTLP |
| +40 | 31140 | `front`, two-instance check only |
| +50 / +51 | 31150 / 31151 | actuators of app / visitors |
| +90 | 31190 | Vite |

| Container | `mem_limit` | Heap | Note |
|---|---|---|---|
| app | 640m | 256m | as Frontrow, which peaked at 454 MiB **[QA]**; 512 requests at 0.15 MB each (Copperbell's figure) are 77 MB |
| visitors | 384m | 128m | as Frontrow's crowd |
| postgres | 512m | – | `max_connections=60` (2 × 20 and some), `pg_stat_statements` loaded |
| redis | 128m | – | `maxmemory` 64 MB |
| jaeger | 384m | – | newest 5,000 traces |
| **Total** | **2.0 GB of limits** | | expect 0.6–1.1 GiB in use (estimate) |

The two-instance check adds 672 MB (`app-2` 640, `front` 32).

## 8. Risks, cheapest check first, and who builds it

1. **The read path's races.** Everything rests on three small rules: versions never go back, join only a rebuild that hasn't
   read yet, notes before trust. *Check:* `Copies`, `Rebuilds` and `RedisGate` with tests for problems 2–9 **before** any
   screen or endpoint. If one can't be made to hold simply, stop and re-plan.
2. **Redis frozen.** Whether 200 ms, one shared connection and the probe really behave as in the table. *Check:* a small test with
   Testcontainers, `docker pause` and 200 reads/s. Also how soon Lettuce finds a restarted container by name.
3. **200 reads/s from Postgres alone on this laptop** (J6's 1%). *Check:* J6 step 1 as soon as `visitors` runs. If it fails, the
   cause is fixed; the bound isn't raised.
4. **The kill in J7 step 3** must fall into a window of about 1 s. *Check:* script it ten times early.
5. **Counting by `pg_stat_statements`:** the statement must be found reliably by its text. *Check:* one test, starting from the
   api-design lesson's test helper `Statements`, which already counts this way.
6. **A stored generated column in an index, and the demo data's start-up time.** *Check:* the first migration.

**One builder is enough,** as for contention: the hard part is about 400 lines that one person should hold in their head. If
it must go faster, after risk 1 is settled and the OpenAPI file is written: (a) app and stores, (b) UI, visitors and the
Playwright project.

## 9. A smaller version

Leave out, in this order: the two-instance compose file (a test with two contexts stays); the turn across instances (then one
query per instance; J3 is unchanged with one); the second list order; the Stock room screen (the API stays). **Not** worth leaving out: marks, notes and the gate. Without them the cache can be wrong,
which is the one thing this app is about.

## 10. Open questions (as asked)

1. **One Redis, or a cluster of three?** With one, the copies spread keys, not load. *Recommended:* one, as in the lesson, with
   that said plainly in the README; the app is ready for a cluster, which belongs to the Kubernetes pass if you want it.
2. **Accounts?** *Recommended:* none, as in Frontrow: a name in the top bar, and anyone may open the Stock room. Stated as a
   known limit and as something to solve before production.
3. **One review per shopper and product, which can be changed?** The lesson has nameless reviews, any number. *Recommended:* yes. It
   is what shoppers expect, and it makes sending a review twice harmless.

## Deferred to the second pass

Helm charts, k3d, `DEPLOYMENT.md`, production values, cost. Already right for it: no state in the app, any number of
instances, `traffic` and liveness probes on their own port, visitors and demo data switched by the environment. To settle
then: pool size × instances against `max_connections`, managed Redis with or without a cluster, its network rules, the
runbook (Redis emptied, database restored).

## Sources

PostgreSQL 18: [generated columns](https://www.postgresql.org/docs/18/ddl-generated-columns.html),
[indexes and ORDER BY](https://www.postgresql.org/docs/18/indexes-ordering.html),
[pg_stat_statements](https://www.postgresql.org/docs/18/pgstatstatements.html). Redis:
[eviction](https://redis.io/docs/latest/develop/reference/eviction/), [MONITOR](https://redis.io/docs/latest/commands/monitor/),
[Lua scripts](https://redis.io/docs/latest/develop/programmability/lua-api/). Lettuce 7.8.0 sources: `Delay`, `ClientOptions`,
`DefaultClientResources`, `RedisConnectionStateListener`.

## Decisions (orchestrator, 2026-12-18, under the user's delegation)

Approved with the recommended answers: (1) one Redis, as in the lesson, with the README saying plainly that the copies spread keys
and not load there; (2) no accounts, a stated limit and something to solve before production; (3) one review per shopper and
product, which can be changed. Checked against the user's rule: every working part of the finished lesson is kept (one indexed
statement, the live summary, the versioned cache, one rebuild at a time, the copies), with Postgres and Redis.

Corrected on 2026-12-18, after the build: J7 step 3 asked for "queries +1" over the whole step. The killed app's statement is
already in frozen Postgres's socket, and Postgres runs it after the thaw, with no app running (shown three times out of three by
`qa/exploratory/killed-rebuild.mjs`). ACCEPTANCE.md now counts the two apart: at most 1 while no app runs, exactly 1 for the
first read.

## Kubernetes (second pass)

Planned 2027-01-01 by reading only: nothing below was run, except a look at the cluster's load balancer and a one-line try in Node (section 8). Copied from `contention/deploy` (app + demo pod + Postgres) and `strava/deploy`
(Valkey, `qa/support/cluster.ts`). Marks: **[docs]** official documentation, **[source]** read in the source of the pinned version, **[repo]** measured or written by an earlier app here, **[unchecked]** not verified.

### 1. Workloads (namespace `showcase-scaling-reads`; releases `scaling-reads-data`, `valkey`, `scaling-reads`)

| | app | visitors (demo only, `visitors.enabled`) |
|---|---|---|
| Kind, ports | Deployment; 8080, actuator 8081 | the same |
| Replicas | k3d **1, no HPA** (decision A); QA scales to 2. Production 2–6 (HPA) | k3d 1; production: none, and no demo route |
| Strategy | RollingUpdate, `maxSurge 1`, `maxUnavailable 0` (the connection sum counts on it) | Recreate: runs are kept in its memory, a second pod would answer "no run" |
| Startup, liveness | `/actuator/health/liveness`; startup every **2 s**, 90 tries (J7 needs the app back within 50 s of a read) | the same |
| Readiness | `/actuator/health/traffic`: already in `application.yaml`, without either store | `/actuator/health/readiness` |
| Stopping | `preStop` sleep 5 s + Spring's 20 s + 10 s spare = grace **35 s** | grace 30 s |

- Both: non-root, read-only root, `/tmp` emptyDir, `enableServiceLinks: false`, no service-account token, no CPU limit. PodDisruptionBudget `minAvailable 1` and spread only with 2 or more app pods.
- **An app pod dies:** nothing is lost. A change between commit and mark left a note; any pod applies it, a new pod before its port opens (`BeforeTheFirstReader`). Its turn in the cache runs out after 6 s, and others wait 1 s at most.
  With one pod the Gateway answers its own bare 503 until the new one is ready.
- **Postgres away while a pod starts:** Flyway fails and the pod restarts with growing pauses until the database is back (as in contention **[repo]**). Running pods go on.

### 2. Data stores

**Postgres: CloudNativePG**, one instance, `ghcr.io/cloudnative-pg/postgresql:18.7-minimal-trixie`, database and role `thistlewick`, 1Gi volume.
- Compose sets `max_connections=60`, `shared_preload_libraries=pg_stat_statements`, `log_lock_waits=on`. Here: `max_connections: "80"` (section 5), `log_lock_waits: "on"`, `shared_buffers: 128MB` (Postgres' default, which compose runs with).
- `shared_preload_libraries` isn't set by hand. A parameter `pg_stat_statements.max: "5000"` makes the operator load the library and create the extension in every database **[docs: postgresql_conf, 1.31]**. The `Database` also lists it
  under `extensions` **[docs: declarative_database_management]**, so that `status.applied`, which `k3d.sh` waits for, covers it. That `minimal` has the library is **[unchecked]** (it installs Debian's `postgresql-18` **[source]**): check T2.
- `permissions.connect` isn't needed: the only role owns the database, and the operator takes `CONNECT` from everybody else **[docs]**. `pg_hba` rules as in strava. `smartShutdownTimeout: 1`.

**Cache: Valkey 9.2.2, official chart 1.1.1** with strava's pinned archive and digest (downloaded and compared today: same digest). Not the lesson's image, because nothing used is Redis' own:

| Used | By | In Valkey |
|---|---|---|
| `HMGET`, `HGETALL`, `TTL`, `TIME`, `PING`, `SET NX PX`, `EVAL`, `EVALSHA` | `Copies.java` | all from before the fork; `EVALSHA` falls back on the code `NOSCRIPT`, which Valkey sends too **[source: server.c]** |
| Scripts with `#!lua`; inside: `redis.call`, `TIME`, `HGET`, `HSET`, `DEL`, `PEXPIRE` | `Copies.WRITE`, `GIVE_BACK` | the first line is read as `#!<engine>` **[source: eval.c]**; running them is T1 |
| `MONITOR` lines `time [db address] "HMGET" …`, scripts marked `lua` | J4 | same format and mark **[source: replication.c]** |
| `INFO` `evicted_keys`, `used_memory_human`, `cmdstat_*`, `total_commands_processed`; `CLIENT PAUSE`, `FLUSHALL`, `--scan` | `qa/exploratory` | **[unchecked]**, T1 |

`values-valkey.yaml`: `maxmemory 64mb`, `maxmemory-policy allkeys-lru`, `save ""`, `appendonly no`, limit 128Mi, one user `default` with all rights (the app sends a password and no user name; QA needs `MONITOR`), password from our Secret.
- **`deploymentStrategy: Recreate`, written out although it is the chart's default [source].** Two caches at once would break the promise: a change marked in one and its note deleted, an old page alive in the other.
- **Probes.** The chart's run `valkey-cli ping` inside the container: liveness every 10 s, 1 s limit, 3 failures **[source]**. So a freeze of more than about 20–30 s becomes a restart with an empty cache. That is safe, but no longer the
  trouble that was asked for. Readiness: every 1 s but 20 failures. It is back at once after a start, and a short freeze doesn't take it out of its Service, which would only add seconds to J6's "within 5 s".

**Try before building, with throwaway files in scratch**
- **T1, Valkey under this app, on Compose (about 10 min):** an override file with `image: valkey/valkey:9.2.2-alpine3.25` for `redis`, then J1–J8, `inputs.mjs`, `after-a-freeze.mjs "Redis frozen 10 s, 60 writers"`, `staleness.mjs kills full`.
  (If that image has no `redis-server`/`redis-cli` names, say `valkey-…` in the override.) A failure here is Valkey's, not Kubernetes'. If one can't be explained: a StatefulSet of one pod with `redis:8.12.1-alpine`.
- **T2, the data chart alone on k3d (10 min):** the view `pg_stat_statements` answers in `thistlewick`; fence and lift the fence, timed; freeze Postgres for 10 and 20 s, no restart; freeze Valkey for 10 s, no restart; kill it, `DBSIZE` is 0.
- **T3, the way in (5 min, as soon as the app runs):** `stores.mjs`' 1,000 at once and `outages.mjs crowd` (1,600) through `127.0.0.1:38080`.

### 3. Secrets and configuration

| Variable | k3d | Production |
|---|---|---|
| `THISTLEWICK_DB_PASSWORD` | Secret `thistlewick-db` (`username`, `password`; `cnpg.io/reload`), made once by the data chart, kept on upgrades | the same name, synced by External Secrets from Secrets Manager |
| `REDIS_PASSWORD` | Secret `thistlewick-cache`, likewise; the Valkey chart reads it too | the cache's AUTH token |
| `INSTANCE_NAME` | **the pod's name** (`metadata.name`): must differ, a page says who built it | the same |
| `THISTLEWICK_DB_URL`, `_USER`, `_POOL` | `scaling-reads-pg-rw:5432/thistlewick`, `thistlewick`, 20 | RDS, `?sslmode=require`, 20 |
| `REDIS_HOST`, `_PORT`, `REDIS_SSL` | `valkey`, 6379, false | the cache's primary endpoint, 6379, **true** |
| `CACHE_TTL` | 60s (the journeys wait for it) | 5m |
| `DEMO_DATA`, `DEMO_VISITORS_URL`, `DEMO_VISITORS_HEALTH_URL`; visitors' `APP_URL` | true, `http://visitors:8080`, `:8081`; `http://app:8080` | unset |
| `READ_TURNS`, `WAITING_ROOM`, `API_MAX_CONCURRENT_REQUESTS`, `API_MAX_BODY_SIZE`; `PORT`, `MANAGEMENT_PORT`, `LOG_FORMAT` | 14, 400, 512, 64KB; 8080, 8081, ecs | the same |
| `SHOWCASE_ENV`, `JAEGER_URL`, `OTLP_TRACES_ENDPOINT`, `TRACING_SAMPLING`; `API_DOCS_ENABLED`, `SWAGGER_UI_ENABLED` | k3d, the cluster's Jaeger, 1.0 (visitors 0.02); true | production, the team's collector, 0.1; false |
| `JAVA_TOOL_OPTIONS`, `BPL_JVM_THREAD_COUNT` | compose's, letter by letter: 64 MB direct memory and G1 each closed a finding (`qa/QA.md`) | heap 384m, limit 768Mi |
| `MANAGEMENT_METRICS_DISTRIBUTION_SLO_HTTP_SERVER_REQUESTS` | 50ms,100ms,250ms,500ms,1s,5s on the app, for the latency alert | the same |

`POSTGRES_PASSWORD` falls away: the operator has its own access, and QA uses the socket in the pod. The chart refuses a `CACHE_TTL` under 30 s, as the app does, and a connection sum over `maxConnections` (contention's helper).

### 4. Routes, and what Envoy can change

One `HTTPRoute`, `scaling-reads.localhost` → `app:8080`. No route reaches 8081 or the visitors. The visitors call the Service `app` directly, as in compose, so **J3–J6's crowds don't pass Envoy**; browsers and API checks do.
- **Retries: none** unless a policy asks for them **[source: EG v1.10.1 route.go]**, so the app's 503s arrive as they are, once. Don't add any: the default set would repeat 503 `busy`.
- **More than 1,024 at once:** Envoy allows 1,024 connections, waiting requests and requests per backend **[docs: circuit_breaker.proto]**, Envoy Gateway changes none of these **[source: cluster.go]**. Beyond that Envoy answers a 503 of its own, without
  `code`. One pod works on 512 and refuses the rest at once, so it stays below that; two full pods reach it, six go far beyond, and so does a script with 1,600. Decision B.
- **The way to Envoy:** k3d's load balancer is an nginx with 1,024 connections per worker, two for each client; 10 workers here (read from the running container). Enough for 1,000 if spread evenly, which nobody promises: T3.
- **Timeout of the route: 20 s.** The app's own answers must come first: a read 5 s, a change normally 4 s, but 9.6 s was measured with a starved Postgres, and its limits add up to about 15 s (estimate from the code).
- **Body limit:** Envoy sets none; 413 stays the app's. Check both forms (declared, chunked) with `inputs.mjs`.
- **Odd paths:** `%2F` and `//` pass unchanged (the platform's policy). Envoy resolves `.`, `..` and `%2e` itself **[source: listener.go]** and answers `%00` with its own 400 **[repo: contention k2]**. So some lines of `inputs.mjs` get a 404, a page or
  a plain 400 instead of the app's ProblemDetail. Nothing private is reachable that way. Known difference, written down, not "fixed".

### 5. Scaling

- **HPA: the app only,** on CPU (70%), 2–6, scale-up after 180 s so that a JVM's start doesn't count. A cached read is JSON work, no query. Postgres and the cache grow in size, not in number. A rush is over before an HPA acts: raise `minReplicas` first. A cold pod is slow in its first second (README): roll out in a quiet hour.
- **Connections:** (most pods + 1 surge) × 20 + 20 for others. k3d, for QA's two pods: (2 + 1) × 20 + 20 = **80**. Production: (6 + 1) × 20 + 20 = 160, `max_connections` **200**.
- **Limits are per pod:** 14 reads at the database, 400 waiting, 512 requests. With the cache away two pods may have 28 reads at Postgres, six 84.
- **Clocks:** no pod's clock decides anything. Lateness is judged by the cache's clock (asked before and after), a note's age by Postgres', and waits use the JVM's monotonic time. `Instant.now()` is only shown.
- **What does depend on one instance: the cache.** "A cache that restarts is empty, never old" is the promise's ground. **A replica that takes over breaks it:** replication is asynchronous and acknowledged writes can be lost in a failover
  **[docs: Valkey replication; ElastiCache AutoFailover]**. The mark is gone, its note is already deleted, and the promoted copy serves the old page for up to 5 min. So in production: no replicas, no snapshots, no append-only file.
- The same the other way round: a Postgres that fails over to a replica without the last commits goes back in versions while the cache remembers higher ones. RDS Multi-AZ copies synchronously **[unchecked]**. Runbook: after a restore or a lossy failover, empty the cache.

### 6. Network policies (both ends; everything else closed)

| From | To | Port |
|---|---|---|
| namespace `envoy-gateway-system` | app | 8080 |
| app | `scaling-reads-pg` (label `cnpg.io/cluster`); `valkey` | 5432; 6379 |
| app; visitors (demo only) | visitors; app | 8080, and 8081 for the app's health view; 8080 |
| app, visitors | CoreDNS; Jaeger | 53 UDP + TCP (the cache client has its own resolver); 4318 |
| namespace `cnpg-system`; `networkPolicy.metrics` (production only) | `scaling-reads-pg`; app | 8000, 5432; 8081 |

The store side is in the data chart. Visitors → stores and visitors → internet must fail. QA reads the actuators through the API server (`kubectl get --raw …:8081/proxy/…`), as contention does **[repo]**.

### 7. Memory

| Pod | Request = limit | Expected in use |
|---|---|---|
| app | 640Mi (100m CPU on k3d; production 500m, 768Mi) | 280–500 MiB (compose's peak: 505) |
| visitors | 384Mi | 250–300 |
| scaling-reads-pg | request 256Mi, limit 512Mi | 120–200 |
| valkey | request 32Mi, limit 128Mi | 5–90 |
| **Total** | **1.6 GiB of limits**, 2.3 with a second app pod | **about 0.8–1.1 GiB** (estimate) |

Platform (k3s, Envoy, CloudNativePG, Strimzi, Jaeger): strava's node used 5.1 GiB with 2.2 GiB in its namespace **[repo]**, so about 2.9. **Together about 4 GiB, 4.5 with two pods,** of Docker's 13.5 GB. No squeeze. Strimzi isn't needed, but belongs to the platform.

### 8. What differs from Compose, and the journeys

Valkey for Redis; ports 8080/8081; no published store ports; Envoy in front; a killed pod is started again by Kubernetes unless it was scaled to 0; probes add seconds before a pod gets requests. ACCEPTANCE.md isn't touched, no limit changes.

| Step | Compose | k3d |
|---|---|---|
| J1–J8 queries, notes | `docker exec … psql` | `kubectl exec <pg pod> -c postgres -- psql -U postgres` |
| J4 MONITOR | `docker exec -i … redis-cli MONITOR`, ended through stdin | `kubectl exec -i` with the same shell line, `valkey-cli`, password from the container's `VALKEY_PROBE_PASSWORD` **[source: chart]** |
| J6 kill and start the cache | `docker kill`, `start` | strava's `kill()`: freeze, scale to 0, SIGKILL; `start()`: scale to 1. "Healthy" = pod Ready |
| J6, J7 freeze the cache; J7.3 freeze Postgres | `docker pause` | `ctr -n k8s.io task pause / resume` on the node. Postgres' instance manager freezes too: three missed probes (about 30 s) restart it **[docs]**, a lost lease doesn't matter with one instance **[docs]**. Each freeze stays under 20 s |
| J6 "at most 14", connection timeouts; J8 `traffic`, `readiness` | `localhost:31150` | `kubectl get --raw` for each app pod, summed; a group is UP if it is on every pod |
| J7 kill the app | `docker kill` | `kill()`, all its pods. Until the new pod is ready the Gateway answers a bare 503: the helper must count that as "no answer yet" (today it does, because the body isn't JSON) |
| J8 stop and start Postgres | `docker stop`, `start` | `cnpg.io/fencedInstances`: a fast shutdown, the pod stays **[docs]**. Must take under 10 s, or A's page expires within the step |
| J8 "no process restarted" | `StartedAt`, `RestartCount` | pod names, `startedAt` and `restartCount` of every app pod |

**Files to change in `qa/`:** new `support/env.ts` (BASE_URL, K3D, names) and `support/cluster.ts` (strava's, without Kafka, plus freeze and thaw); `support/thistlewick.ts` (`containers`, `sql`, `redis`, `metric`, `probe`, a new `monitor()`);
`journeys/j4` (its `spawn` moves into `monitor()`); `playwright.config.ts` (default address); `README.md`. `support/infra.ts` is imported by nobody and can't freeze: drop it. Keep the helpers **synchronous**, so the other journeys stay as they are.
`exploratory/lib.mjs`, `race.mjs`, `inputs.mjs`, `stores.mjs`, `outages.mjs`, `staleness.mjs` take address, names and metrics from one place. Only on Compose: `outages.mjs slow`, `staleness.mjs freeze` above 15 s, `two-staleness.mjs`, `two-instances.*`.
**New for k3d:** `k3d-network-policy.sh`; `k3d-two-pods.mjs` (`two-instances.mjs`' parts with 2 pods, and `race.mjs` with one port-forward per pod, as contention does); `k3d-rollout.mjs` (restart and rollback under reads and writes through the Gateway).
**Names:** `scaling-reads.localhost` in Node's `fetch` goes through macOS' lookup, which can take 5 s and would break J7's "within 3 s". `env.ts` answers `*.localhost` with 127.0.0.1 itself, by replacing `dns.lookup` (tried today with Node 24: `fetch` uses it).

### 9. values-production (documentation only)

- **Postgres:** RDS for PostgreSQL 18, db.m7g.large, Multi-AZ, 50 GB gp3, `max_connections` 200. A normal day needs far less. It is sized for the minutes in which the cache is away and every page comes from it.
- **Cache:** ElastiCache for Valkey, **one** cache.t4g.small, TLS and AUTH, cluster mode off, no replica, Multi-AZ off, no snapshots, `allkeys-lru`. 2,000 products × 8 copies × 1.5 KB are about 24 MB. If it dies, a new one starts empty **[docs]**; meanwhile the shop
  is slower, not down. Cluster mode is out: the client is set up for one server, and failover can't be switched off there **[docs]**. ElastiCache's "durability" (Valkey 9) might allow a replica **[docs]**: not tried, a note in DEPLOYMENT.md.
- **App:** 2–6 pods on 3 × m7g.large. No visitors, no demo data, no API docs.
- **"Before production":** sign-in for shoppers and the shopkeeper (today anybody may change a price), rate limits at the edge, Envoy's 1,024.
- **Needs a price and a date:** EKS cluster, m7g.large, RDS db.m7g.large Multi-AZ and its storage, one cache.t4g.small (Valkey), load balancer and its units, NAT gateway, public IPv4, 2 secrets. strava's table (2026-12-22) has all of these; look them up again.

### 10. Risks, and decisions for the coordinator

| # | Risk | Cheap check |
|---|---|---|
| 1 | Valkey behaves differently under this client's "one failure ends a connection" | T1, before any chart |
| 2 | Two caches for a moment: a pod deleted by hand or evicted, its successor ready before the old one is gone. Recreate covers upgrades only | two app pods, `race.mjs`, `kubectl delete pod` on Valkey 10 times: 0 older pages. If not: a StatefulSet |
| 3 | `pg_stat_statements` missing in `minimal`, or later than the database | T2; else the `standard` image |
| 4 | J6 step 5 (5 s after the thaw) and J7 step 2 (50 s) lose time to probes | each five times as soon as the app runs; print the times |
| 5 | Freezing or fencing takes longer than the journey's own clocks allow | T2 |
| 6 | 1,000 at once break in k3d's nginx or Envoy, before the app | T3. nginx: `settings.workerConnections` in `k3d/cluster.yaml` **[docs]**, which means making the cluster anew |
| 7 | Requests lost in a rollout (kept-alive connections to the old pod) | `k3d-rollout.mjs`: count answers without a `code` |
| 8 | Background cache calls fill Jaeger: `Observations` looks for a blank parent, which probably comes as zeros (youtube's has the fix) | after a cache outage, look for traces of one client span |

**Decisions**
- **A. One app pod on k3d for the journeys?** *Recommended: yes,* as strava. J6 says "never more than 14 reads", which is one pod's limit, and steps 4 and 5 assume alice and bob on one instance: with two, the README allows others 3 s of old pages. Two pods get checks of their own.
- **B. A `BackendTrafficPolicy` in the app chart** that raises Envoy's three limits to 4,096, so that the app is always the one who says `busy`? *Recommended: yes,* about 20 lines, behind `route.envoyLimits` (on for k3d, off where the Gateway isn't Envoy Gateway).
- **C. Valkey, or the lesson's Redis?** *Recommended: Valkey,* if T1 passes.
- **D. One cache node without a replica in production?** *Recommended: yes.* It looks less available and is the only tried setup that keeps the promise. DEPLOYMENT.md must say so plainly.
- **E. Fix risk 8 in the app?** *Recommended: only if the check shows it.* One line, but product code, so its tests and the journeys on Compose run again.

### Decided by the coordinator (2027-01-01)

The user approved this pass in advance and asked for decisions to be made here, with their reasons. Checked against `compose.yaml` and the README's limits: every variable, store and port of Compose has its place above, and nothing is dropped.

- **A: yes, one app pod for the journeys.** Their numbers are one instance's. Two pods get checks of their own.
- **B: yes.** The app must be the one that says `busy`; an answer without `code` breaks its contract.
- **C: Valkey, if T1 passes.** It is the showcase's standard, and the app uses nothing that is Redis' own. If T1 fails and can't be explained: one StatefulSet pod with Compose's Redis image.
- **D: yes, one cache node in production.** The promise (no answer older than a confirmed change) weighs more than a cache that is never away; the app is built to work without it. `DEPLOYMENT.md` says so plainly.
- **E: look first, during T1 on Compose.** If background cache calls do fill Jaeger, it is fixed in the build with a test that fails first, because an observer can't read such traces; then the journeys run on Compose again with the final code.
- **Two caches for a moment (risk 2):** the check with ten deletions decides. An older page seen even once means a StatefulSet, which never runs two.
- **If k3d's own nginx breaks at 1,000 (risk 6):** its limit goes up in `k3d/cluster.yaml`, and the cluster is made anew; nothing lives in it yet.
- **Order:** T1 and T2 before any chart is finished, T3 as soon as the app runs.
- **Corrected after the review (2027-01-01).** Sections 2 and 8 say that a cache frozen for more than 20–30 s is restarted. It isn't: its probes are commands in the paused container, and a probe that can't start
  doesn't count (frozen for 90 s: the same process, no restart). So the freezes of 25, 75 and 90 s run on k3d too. It is true of Postgres (frozen for 90 s: killed after 37 s). Section 5's sum forgot the pods that are
  leaving, which can be all the old ones at once: (2 + 1 + 2) × 20 + 20 = 120 connections here, (6 + 1 + 6) × 20 + 20 = 280 of 300 in production. Section 6: the stores' own calls are closed as well, but for Postgres' to the Kubernetes API. Section 3: `sslmode=verify-full`, not `require`.
