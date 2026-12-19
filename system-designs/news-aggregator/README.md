# News aggregator: Google News, service by service

A news aggregator collects stories from thousands of publishers (their RSS feeds, and push notifications where a
publisher offers them) and shows readers a regional feed they can scroll without end. A click takes the reader to
the publisher's own page. Thumbnails are copied, resized and served from the aggregator's own storage. This design
builds that system as four Spring Boot services and a gateway, then breaks it on purpose, one deep dive at a time.

**Requirements** (from the source, checked against primary sources below):

- Readers see an aggregated feed for their region, newest first, and scroll it "infinitely".
- A click goes on to the publisher's site; the aggregator hosts no article text.
- An article is in the feed **within 30 minutes** of publication.
- Availability over consistency: a slightly stale feed beats no feed.
- Source's scale targets (not reproduced on a laptop): 100M daily readers, spikes to 10M concurrent during
  breaking news, a feed page in **under 200 ms**.

The bottleneck is the read path: news consumption vastly outweighs news creation, and every reader in a region
reads the same short, constantly changing list.

## The services

```mermaid
flowchart LR
  reader((reader)) --> GW[gateway :8500]
  reader -- thumbnails --> EDGE[edge cache<br/>nginx :8510]
  EDGE --> S3[(RustFS<br/>thumbnails bucket)]
  PUB[[publishers stand-in<br/>RSS · images · WebSub hub]]
  GW -- /feed, /articles/id --> F[feed-service]
  PUB -- WebSub POST --> GW
  GW -- /websub/* --> I[ingestion-service]
  I -- poll RSS, conditional GET --> PUB
  I --> IDB[(pg: ingestion)]
  I -- outbox relay --> KA[(Kafka: news.articles<br/>key = article id, compacted)]
  KA --> F
  KA --> M[media-service]
  M -- GET image --> PUB
  M --> S3
  M --> MDB[(pg: media)]
  M -- outbox relay --> KT[(Kafka: news.thumbnails)]
  KT --> F
  F --> FDB[(pg: feed<br/>read model)]
  F --> R[(Redis primary<br/>+ 2 replicas)]
```

| Service | Owns (data) | Exposes | Calls (sync) / consumes (async) | Why it's a separate service |
|---|---|---|---|---|
| **ingestion-service** | publishers (feed URL, tier, ETag/Last-Modified, next poll, WebSub lease and secret), canonical articles, outbox | `/websub/{publisher}` (hub verification and pushes, through the gateway); `/publishers` (operators, internal) | polls publishers' feeds; publishes `news.articles` | Background, write-heavy, talks to the untrusted outside world on its own schedule; nothing here serves readers. The source draws the same line (different scaling and operations). |
| **media-service** | images (source URL, content hash, sizes, status), outbox | `POST /thumbnails` and `GET /thumbnails/...` (❌ options only) | consumes `news.articles`; GETs images; writes RustFS; publishes `news.thumbnails` | CPU-heavy resizing, waits on slow or broken image hosts: kept apart so none of that delays an article (episode 7). |
| **feed-service** | read model of every article (deep pages, the DB options), the regional feeds in Redis | `GET /feed`, `GET /articles/{id}` (302 to the publisher) | consumes `news.articles` and `news.thumbnails` | User-facing and read-heavy; stateless, so it scales out on its own (episode 8). |
| gateway | – | routes `/feed`, `/articles/{id}`, `/websub/{publisher}` (and `/thumbnails/...` for 7b's ❌) | – | One entry point with timeouts; internal endpoints stay off the edge. |

Not part of the system: **publishers** (`publishers/`), the stand-in for the outside world, like the webhooks
design's receiver. It serves RSS 2.0 for any number of publishers (with ETag and Last-Modified), 1200x800 JPEGs
(with a knob that holds image requests), and a W3C WebSub hub; it counts every request and byte it serves. The
**edge** is nginx caching what RustFS serves: the stand-in for a CDN.

Merged rather than split: polling, push and identity are one service (they share the publishers and articles
tables and change together). Bonus deep dives 6 and 7 of the source (category feeds, personalization) were left out
of this build by choice, and with them a profile service.

### Data ownership and copies

One Postgres container, a database and a user per service (`postgres/init.sql`); each user may connect to its own
database only, so no service can read another's.

| Data | Owner | Copied to | How | Staleness |
|---|---|---|---|---|
| Articles | ingestion-service | feed-service (Postgres read model + Redis feeds); media-service (image URL only) | outbox → `news.articles`: the full article at each version; consumers keep the highest version | outbox relay + consumer: about a second |
| Thumbnails | media-service | feed-service | outbox → `news.thumbnails`, applied only while the article still has that image | fetch + resize: seconds; a placeholder until then |
| Regional feeds | feed-service | Redis replicas | Redis replication (asynchronous) | replica lag; the docs give no typical figure |

### Calls

| From → to | Kind | Timeout / retries |
|---|---|---|
| reader → gateway → feed-service | HTTP | gateway: connect 1 s, read 5 s; no retry |
| hub → gateway → ingestion-service | HTTP (WebSub) | as above; the hub doesn't retry (a lost push is episode 5) |
| ingestion → publisher feed / hub | HTTP | connect and read 5 s; no retry: the next poll is the retry |
| ingestion → media (`inline` ❌ only) | HTTP | connect and read 10 s |
| media → image host | HTTP | connect and read 5 s, 3 attempts (500 ms, 1 s pauses), 5 MB cap |
| feed-service → Redis | Lettuce | 500 ms per command; a timeout answers 503 |
| outbox relays → Kafka, consumers | Kafka | relay retries next run; consumers retry a record in place until it succeeds |

The gateway forwards with Apache HttpClient (`ProxyClient`). With the JDK client, about one body of 30 KB or more in a few
thousand stopped halfway, and a push can be up to 1 MB: [strava, "A stall in the gateway"](../strava/README.md#a-stall-in-the-gateway).
The hub wouldn't send it again.

## Episodes

| # | Episode | Services | Option (property) | ❌ | ✅ | Status |
|---|---|---|---|---|---|---|
| 1 | Baseline: publish → poll → feed → click, thumbnails through the edge | all | – | – | – | ✅ |
| 2 | Pagination drift | feed | `feed.pagination` | `offset`, `timestamp` | `keyset` | ✅ |
| 3 | Sub-200 ms feeds | feed | `feed.cache` | `none`, `ttl` | `precomputed` | ✅ |
| 4 | Freshness by polling | ingestion | `ingestion.polling.option` | `fixed-slow`, `fixed-fast` | `tiered-conditional` | ✅ |
| 5 | Push, with a fallback | ingestion | `ingestion.push.option` | `push-only` | `push-fallback` | ✅ |
| 6 | The same story twice | ingestion | `ingestion.identity` | `per-discovery` | `canonical` | ✅ |
| 7 | Thumbnails off the critical path | ingestion, media | `ingestion.thumbnails.option` | `inline` | `async` | ✅ |
| 7b | Thumbnails at the edge | media | `media.store` | `db-blob`, `by-article-key` | `content-hash` | ✅ |
| 8 | Breaking-news spike | feed, Redis | `feed.redis.reads` | `primary` | `replicas`, `near-cache` | ✅ |

### What each episode shows

**1. Baseline.** A publisher publishes three stories; ingestion-service polls its feed, stores each article and
writes it to the outbox in one transaction; the relay sends it to `news.articles`; feed-service applies it to its
read model and its region's feed in Redis; the reader gets it through the gateway, newest first. A click answers
302 to the publisher's page, without the feed's `utm_*` tracking parameters. media-service makes the thumbnails
(150x100, 300x200, 600x400), and the reader loads them through the edge.

**2. Pagination drift.** A reader scrolls ten at a time. Two contracts: articles sharing one publication second
across a page boundary must all be shown, and articles landing at the top mid-scroll must not repeat or hide
older ones. `offset` repeats exactly the 7 articles that arrived (they push every later page down). `timestamp`
(`published_at < cursor`) loses the rest of a batch that shares the last article's second: RSS dates have
one-second resolution, so a batch import shares one. `keyset` compares `(published_at, id)` and shows every
article once. The same contract runs against the precomputed feed with the cache's end inside the tied batch, so
the hand-over from Redis to Postgres happens between two articles of the same second.

**3. Sub-200 ms feeds.** Three contracts: a new article is on page one within seconds; cached pages cost no
database query (100 reads, counted by feed-service); scrolling past the cache's end shows every article once.
`none` queries Postgres for every page. `ttl` (cache-aside, 30 minutes) serves from Redis but hides a new
article until the cached feed expires; and when it expires, every reader that misses loads it again (the
stampede, in the measurements). `precomputed` writes each article into its region's sorted set as the consumer
applies it (a Lua script: newer revision only, move if the publication time changed, trim to 1,000), so reads
never wait for a load and nothing expires. Pages deeper than the cache come from Postgres with the same cursor.

**4. Freshness by polling.** Six simulated hours on a clock the publishers and ingestion-service share; the test
drives the poll loop minute by minute. Two wire services publish every 20 minutes, three dailies every 3 hours,
five weeklies once. Contracts: wire and daily stories found within 30 minutes; everything within 3 hours; a
weekly asked for its feed at most once an hour; a feed downloaded in full only when it changed. `fixed-slow`
(every 3 h, the high-level design) finds wire stories up to 160 minutes late. `fixed-fast` (every 5 min) is
fresh, but asks each weekly 73 times and downloads 73 full feeds for 18 changes. `tiered-conditional` polls
each publisher as often as its feed's last day says (5 min, 15 min, 2 h) and sends `If-None-Match`: an unchanged
feed costs a bodiless 304.

**5. Push, with a fallback.** A publisher with a WebSub hub: on the first poll ingestion-service subscribes (a
callback through the gateway, a lease, a secret); the hub checks intent with a challenge we echo, then POSTs every
new item signed with `X-Hub-Signature: sha256=...`. Contracts: a pushed story arrives with no poll; a push the hub
lost is found within 30 minutes; pushes keep coming after the first 2-hour lease ends. `push-only` stops polling
and never renews: the lost story is never seen, and after the lease the publisher goes silent. `push-fallback`
still polls every 30 minutes, and those polls renew the lease when it ends within the hour. Building it found a
real bug: renewal read the hub from the fetched feed, so after a 304 (no body) it never renewed.

**6. The same story twice.** With push and polling both on, every story from a WebSub publisher arrives twice, its
link tagged per channel (`utm_source=websub`, `=rss`); and publishers correct headlines. Contracts: a story found
both ways is one article; a corrected headline replaces the old one; replaying `news.articles` from the start
changes nothing. `per-discovery` (a "seen" set of links, as a scraper's fingerprint database would be) shows the
story twice, and after a correction shows both headlines. `canonical` keys an article by its `<guid>` (else its
link without tracking parameters) and turns a changed sighting into a new version; consumers keep the highest.

**7. Thumbnails off the critical path.** Contracts: with one publisher's image host held, both publishers' stories
reach the feed while it is held (thumbnails follow); with media-service stopped, stories keep flowing (thumbnails
catch up after the restart). `inline` makes each new article wait for a synchronous call to media-service: the
held host fails the poll (the article waits with it), and the poll loop waits behind it; media-service down means
no articles. `async` publishes at once; media-service makes thumbnails from `news.articles` in its own time.

**7b. Thumbnails at the edge.** Contracts: no image bytes in the database; 20 readers of one thumbnail reach the
origin at most once (`X-Cache-Status`); after a publisher replaces an image, readers get the new one. `db-blob`
stores 42 KB of thumbnails per image in Postgres and serves every view through the application. `by-article-key`
puts them in object storage behind the edge, but at a key named after the article: the new image overwrites the old
at the same URL, and the edge serves the old one for a day. `content-hash` names the key after the image's bytes,
cacheable for a year (`immutable`); a new image is a new URL, and nothing needs purging.

**8. Breaking-news spike.** Two feed-service instances read the same precomputed feeds. Contracts: for 200 page
reads, no Redis node serves more than 60 % of the 400 commands they ask for (counted by `INFO commandstats` on each
node); with the primary paused (`docker pause`), the first page still comes from Redis, with no Postgres query.
`primary` sends every read to one process (400 of 400) and answers 503 while it is down. `replicas` (Lettuce's
static primary/replica connection, `ReadFrom.ANY_REPLICA`) spreads reads over the two replicas and keeps serving;
writes wait for the primary, so new articles pause until it is back: availability over consistency. `near-cache`
adds a one-second page cache in each instance on top of the replicas (concurrent misses wait for one read): in a
spike every reader asks for the same first pages, so Redis sees one read per page per instance per second, whatever
the number of readers, for up to a second more staleness.

## Contracts

All in `system-tests/`, which starts every service as its own Spring context in one JVM (`SystemUnderTest`, ports
reserved up front so services can name each other in any order), against Testcontainers: Postgres with the compose
init script, Kafka, Redis primary + 2 replicas, RustFS and the edge. Each test class gets fresh databases, topics,
a Redis key prefix and a bucket. Episodes 4 and 5 hand the stand-in and ingestion-service one `TestClock`.

| Episode | Contract | Options (❌ tagged `known-broken`) |
|---|---|---|
| 1 | `BaselineTest` | – |
| 2 | `PaginationContract` | `OffsetTest` ❌, `TimestampCursorTest` ❌, `KeysetTest`; `PrecomputedPaginationTest` (ep 3's cache) |
| 3 | `FeedCacheContract` | `NoCacheTest` ❌, `TtlCacheTest` ❌, `PrecomputedTest` |
| 4 | `PollingContract` | `FixedSlowTest` ❌, `FixedFastTest` ❌, `TieredConditionalTest` |
| 5 | `PushContract` | `PushOnlyTest` ❌, `PushWithFallbackTest` |
| 6 | `IdentityContract` | `PerDiscoveryTest` ❌, `CanonicalTest` |
| 7 | `ThumbnailContract` | `InlineThumbnailsTest` ❌, `AsyncThumbnailsTest` |
| 7b | `ThumbnailStoreContract` | `DbBlobTest` ❌, `ByArticleKeyTest` ❌, `ContentHashTest` |
| 8 | `RedisReadsContract` | `PrimaryReadsTest` ❌, `ReplicaReadsTest`, `NearCacheReadsTest` |

## Claims checked against primary sources

| Source's claim | Primary source | What we built |
|---|---|---|
| Page a Redis sorted set with `ZREVRANGEBYSCORE` and the timestamp as cursor | Redis docs: `ZREVRANGEBYSCORE` deprecated since 6.2 (use `ZRANGE ... BYSCORE REV`); equal scores sort by member | A score-only cursor skips or repeats ties, the source's own timestamp flaw. Members are `<ms>|<id>` with score 0, read with `ZRANGE key (cursor - BYLEX REV LIMIT 0 n` (BYLEX is defined only when all scores are equal) |
| Monotonic ids (auto-increment, ULIDs) make the simplest cursor, since "newer articles always have higher ids" | PG 18 docs: sequences have gaps, and say nothing of commit order; `uuidv7()` is documented as time-sortable, not monotonic | An id orders by *discovery*, not publication. Keyset on `(published_at, id)` (row comparison, B-tree index) |
| Redis replication lag "typically under 200 ms" | Redis replication docs: asynchronous by default; no typical figure given | Not quoted; replicas may be behind, by design (episode 8) |
| Webhooks with fallback polling for publishers who opt in | W3C WebSub (Recommendation): hub, verification of intent, `X-Hub-Signature` (sha1/256/384/512), leases | Built as WebSub rather than a home-made endpoint |
| Track `Last-Modified` and ETags to skip unchanged feeds | RFC 9110 §13: `If-None-Match` / `If-Modified-Since`, 304 has no content; `If-None-Match` wins when both are sent | `tiered-conditional` sends both; the stand-in implements the precedence |
| Detect new articles by GUIDs or timestamps | RSS 2.0 spec: `<guid>` "uniquely identifies the item"; `pubDate` is RFC 822 (second resolution) | `canonical` identity is the guid; ties in `pubDate` are the episode 2 demo |

## Running it

```bash
# Infra only (Postgres 5456, Kafka 9098, Redis 6386-6388, RustFS 9010, edge 8510, Jaeger UI 16687 / OTLP 4319),
# then any service from the IDE or bootRun (each one's docker-compose support starts this project if needed):
docker compose -f system-designs/news-aggregator/compose.yaml up -d
./gradlew :system-designs:news-aggregator:feed-service:bootRun

# The whole system: images first, then the app profile. Nine demo publishers in US, UK and IN register
# themselves and keep publishing.
./gradlew -p system-designs/news-aggregator bootBuildImage
docker compose -f system-designs/news-aggregator/compose.yaml --profile app up -d
curl -s 'localhost:8500/feed?region=US&limit=5' | jq '.articles[] | {title, publishedAt, thumbnails}'
curl -sI "localhost:8500/articles/$(curl -s 'localhost:8500/feed?region=US&limit=1' | jq -r '.articles[0].id')"

# An episode's options, per run (FEED_*, INGESTION_*, MEDIA_* in compose.yaml):
FEED_CACHE=ttl docker compose -f system-designs/news-aggregator/compose.yaml --profile app up -d feed-service

# Contracts:
./gradlew -p system-designs/news-aggregator build                       # every service and the passing contracts
./gradlew :system-designs:news-aggregator:system-tests:knownBroken   # watch the ❌ options fail
```

The demo's article links point at `http://publishers:8504/...`, the stand-in's name inside the compose network:
`curl -I` shows the redirect, a browser on the host can't follow it.

## Memory budget

`docker stats` with the whole system up (`--profile app`), the demo publishing, a few minutes after start, on an
Apple Silicon MacBook Pro (Docker Desktop):

| Container | `mem_limit` | JVM | Used |
|---|---|---|---:|
| gateway | 384m | `-Xmx160m` | 179 MiB |
| ingestion-service | 384m | `-Xmx160m` | 215 MiB |
| feed-service | 448m | `-Xmx224m` | 224 MiB |
| media-service | 448m | `-Xmx224m` | 319 MiB |
| publishers (stand-in) | 384m | `-Xmx160m` | 267 MiB |
| postgres | 512m | – | 97 MiB |
| kafka | 768m | heap 384m | 384 MiB |
| redis primary + 2 replicas | 3 × 128m | – | 3 × 14 MiB |
| rustfs | 256m | – | 30 MiB |
| edge (nginx) | 64m | – | 10 MiB |
| jaeger | 512m | – | 25 MiB |
| **Total** | **4.5 GB** | | **1.75 GiB** |

media-service is the largest JVM: decoding a 1200x800 image and drawing three sizes takes a few megabytes per
article, on three consumer threads.

## A trace

Jaeger (<http://localhost:16687>) shows one trace per poll and one per push. A poll of `in-daily-3` right after
start, 30 spans across four services: ingestion-service's `poll in-daily-3` GETs the feed from the stand-in (3 ms);
three `outbox relay` → `news.articles send` spans continue it (the row stored the poll's `traceparent`);
media-service's `news.articles process` fetches each image from the stand-in and sends `news.thumbnails`; feed-service
processes both topics. The seconds between the steps are the consumers joining their groups at startup; afterwards
an article is in the feed about a second after its poll. A push adds the fifth service: the hub's POST goes through
the gateway to `/websub/{publisher}`, and the trace continues the same way. Scheduled-task observations are off in
ingestion and media (`management.observations.enable.tasks.scheduled: false`): with relays every 100 ms they would
start a trace ten times a second.

## Results

### Pagination depth (episode 2: `EXPLAIN (ANALYZE, BUFFERS)`)

`load-tests/news-aggregator/measure.sh depth`: one region of 5,000 articles in feed-service's read model, pages of
20, the index `(region, published_at DESC, id DESC)`. Rows the scan produced for one page, and the buffers it
touched:

| page | offset: rows read | offset: buffers | keyset: rows read | keyset: buffers |
|---:|---:|---:|---:|---:|
| 1 | 20 (index scan) | 3 | 20 (index scan) | 3 |
| 10 | 200 (index scan) | 12 | 20 (index scan) | 4 |
| 100 | 2,000 (index scan) | 113 | 20 (index scan) | 4 |
| 250 | 5,000 (seq scan; an index scan, 255 buffers, in another run) | 127 | 20 (index scan) | 6 |

Offset reads and throws away every row before the page (prediction: `20 × page`); near the end the planner may
give up on the index and sort the whole table. Keyset reads 20 rows at any depth.

### Feed reads (episodes 2, 3, 8: k6 through the gateway)

`load-tests/news-aggregator/measure.sh reads`: readers scrolling three pages of 20 in the 5,000-article region, 20 s
per run, swept over virtual users. feed-service runs on one CPU (`cpus: 1.0`); everything else in Docker Desktop on
an Apple M1 Pro (10 cores, 32 GB). "Postgres queries" are transactions in feed-service's database over the run
(read 11 s after it, when every backend has published its counts; about 2 per run are feed-service's own).
"Redis reads" are `ZRANGE` + `HMGET` calls per node from `INFO commandstats` (two per page).

| configuration | VUs | req/s | p50 ms | p99 ms | Postgres queries | Redis reads (primary / replica 1 / replica 2) |
|---|---:|---:|---:|---:|---:|---|
| postgres, offset ❌ | 1 | 275 | 2.8 | 10.4 | 5,499 | 0 / 0 / 0 |
| | 8 | 2,475 | 2.3 | 14.3 | 49,543 | 0 / 0 / 0 |
| | 32 | 4,588 | 5.9 | 23.6 | 91,858 | 0 / 0 / 0 |
| | 64 | 4,961 | 11.4 | 36.6 | 99,330 | 0 / 0 / 0 |
| postgres, keyset (`none` ❌) | 1 | 270 | 2.8 | 10.6 | 5,409 | 0 / 0 / 0 |
| | 8 | 2,350 | 2.4 | 19.5 | 47,020 | 0 / 0 / 0 |
| | 32 | 4,678 | 5.9 | 20.1 | 93,669 | 0 / 0 / 0 |
| | 64 | 5,084 | 11.4 | 32.8 | 101,889 | 0 / 0 / 0 |
| ttl cache, 30 min ❌ | 1 | 215 | 3.5 | 30.1 | 2 | 0 / 4,242 / 4,356 |
| | 8 | 1,055 | 3.7 | 64.6 | 2 | 0 / 21,203 / 21,079 |
| | 32 | 2,103 | 8.6 | 60.9 | 0 | 0 / 42,291 / 42,051 |
| | 64 | 2,300 | 17.0 | 82.1 | 0 | 0 / 46,035 / 46,269 |
| ttl cache, 5 s ❌ | 1 | 218 | 3.4 | 25.9 | **9** | 0 / 4,331 / 4,395 |
| | 8 | 1,040 | 3.8 | 65.4 | **71** | 0 / 20,848 / 20,771 |
| | 32 | 1,941 | 8.8 | 73.6 | **177** | 0 / 38,902 / 38,910 |
| | 64 | 2,345 | 16.0 | 80.0 | **242** | 0 / 47,052 / 47,038 |
| precomputed, primary ❌ | 1 | 241 | 3.0 | 15.2 | 0 | 9,642 / 0 / 0 |
| | 8 | 1,456 | 3.2 | 54.9 | 2 | 58,290 / 0 / 0 |
| | 32 | 3,017 | 7.1 | 45.2 | 2 | 120,762 / 0 / 0 |
| | 64 | 3,315 | 14.2 | 59.5 | 0 | **132,822 / 0 / 0** |
| precomputed, replicas | 1 | 227 | 3.1 | 20.6 | 0 | 0 / 4,568 / 4,528 |
| | 8 | 1,324 | 3.2 | 60.0 | 2 | 0 / 26,519 / 26,539 |
| | 32 | 2,551 | 7.4 | 56.4 | 2 | 0 / 51,139 / 51,263 |
| | 64 | 2,851 | 15.1 | 66.7 | 0 | **0 / 56,929 / 57,281** |
| precomputed, near-cache (1 s) | 1 | 247 | 3.2 | 11.4 | 2 | 0 / 60 / 60 |
| | 8 | 2,552 | 2.1 | 19.4 | 2 | 0 / 69 / 51 |
| | 32 | 4,441 | 5.5 | 28.2 | 0 | 0 / 48 / 72 |
| | 64 | 4,866 | 10.9 | 41.1 | 0 | **0 / 58 / 62** |

What it shows, and what it doesn't:

- **Where the load lands** (counts, hardware-independent): without a cache every page is a Postgres query (about
  100,000 in 20 s at 64 readers); the precomputed feed takes Postgres out of the read path entirely. Reading from
  the primary puts all 132,822 reads on one process; reading from replicas splits them evenly and leaves the primary
  to writes.
- **The near-cache** keeps Redis reads flat: about 120 per run whatever the readers (prediction: 3 pages × 2
  commands × 20 s × 1 instance = 120), against 114,000 for plain replica reads at 64 readers. It is also the fastest
  cached configuration here (4,866 req/s), since feed-service no longer parses the cached JSON for every request.
- **The stampede** (episode 3's ❌, made visible by expiring every 5 s instead of every 30 min): each expiry, every
  reader that misses loads the 1,001 newest articles itself. About 4 expiries per run cost 9 queries with one reader
  and 242 with 64 (prediction: up to one per concurrent reader per expiry, so it grows with readers, not with
  expiries). The 30-minute TTL hides it, and hides new articles for up to 30 minutes instead (the contract).
- **Not latency.** On this laptop a warm 5,000-row region answers from Postgres faster than the cached feed does
  (p99 33 ms vs 59–67 ms at 64 readers): Postgres has spare cores, while feed-service, held to one CPU, spends it
  parsing the cached JSON from two Redis round trips. The source's latency argument is about a database serving 100M
  readers, which this setup doesn't reach; no claim about it is made from these numbers.

### Polling (episode 4: counts from the contract's run)

Six simulated hours, `PollingContract` (each run prints these lines). Two wire services publish every 20 minutes,
three dailies every 3 hours, five weeklies once. A full feed is 50 items, about 17 KB; a 304 has no body. "Latest"
is the most a story waited to be found (publications and polls fall on whole minutes, so 0 means found by the poll
in the same minute).

| polling | kind (count) | requests | 304s | body bytes | latest (min) |
|---|---|---:|---:|---:|---:|
| fixed-slow (3 h) ❌ | wire (2) | 6 | 0 | 104,074 | **160** |
| | daily (3) | 9 | 0 | 139,626 | 120 |
| | weekly (5) | 15 | 0 | 231,229 | 177 |
| fixed-fast (5 min) ❌ | wire (2) | 146 | 0 | 2,567,870 | 0 |
| | daily (3) | 219 | 0 | 3,408,084 | 3 |
| | weekly (5) | **365** | 0 | **5,625,223** | 4 |
| tiered-conditional | wire (2) | 146 | 108 | 669,926 | 0 |
| | daily (3) | 75 | 66 | 139,626 | 8 |
| | weekly (5) | 20 | 10 | 154,030 | 90 |

Tiered-conditional asks for 241 feeds where fixed-fast asks for 730 (a third), and downloads 0.96 MB of bodies
instead of 11.6 MB (a twelfth); weeklies, most of the publishers, go from 73 requests each to 4. Its price is the
weeklies' lateness (90 minutes, inside their 3-hour bound). A prediction, not a measurement: the source's 10,000
publishers in the same mix would make about 40,000 requests an hour with tiers (241 / 10 publishers / 6 h x
10,000) against 122,000 with every-5-minutes polling, which is the source's "100,000+".

## Known limits

- **Redis losing its data while feed-service runs** is not repaired: the warmer rebuilds missing regional feeds at
  startup only (before the consumers start, so a consumer write can't hide a missing feed). Restart feed-service.
- **Egress checks happen before the request**, on the resolved addresses (an exemption names one `host:port`, the
  stand-in's): DNS rebinding between the check and the
  connection isn't covered (the webhooks design's episode 10 checks at connect time). Redirects aren't followed, so
  a publisher whose feed moved (301) must be re-registered.
- **The poll loop is sequential per instance**, ten publishers per claim. More instances poll in parallel (claims
  use `FOR UPDATE SKIP LOCKED`); thousands of publishers would want more instances or concurrent polls per instance.
- **A hub that forgets a subscription** (the stand-in keeps it in memory, so a restart does) gets no new request until
  the lease nears its end; the fallback poll finds articles in the meantime, every 30 minutes.
- **The stand-in's hub never retries a push**: a dropped push is lost, the worst case a real hub ends in. Real hubs
  retry failed deliveries for a while (WebSub, section 7).
- **Pages past the cached 1,000 articles** of a region are Postgres queries; the precomputed feed only makes the
  newest pages free.
- **Not built:** web scraping for publishers without feeds (legal and maintenance costs, and it is a web crawler's
  design), regional deployments (each region a copy of this system), the source's bonus deep dives (category feeds,
  personalization).

## Built in more depth in

| Idea here | Deeper treatment |
|---|---|
| Offset vs cursor pagination (ep 2) | [core-concepts/api-design](../../core-concepts/api-design), episode 1 |
| `EXPLAIN`, composite indexes, row comparisons (ep 2) | [key-technologies/postgres](../../key-technologies/postgres) |
| Caches, freshness, stampedes, hot keys (eps 3, 8) | [engineering-patterns/scaling-reads](../../engineering-patterns/scaling-reads) |
| Sorted sets, replicas, failover, Lua (eps 3, 8) | [key-technologies/redis](../../key-technologies/redis) |
| CDC instead of an outbox (the source's choice for ep 3) | [key-technologies/change-data-capture](../../key-technologies/change-data-capture) |
| Outboxes, leases, `SKIP LOCKED` pollers (eps 1, 4) | [engineering-patterns/multi-step-processes](../../engineering-patterns/multi-step-processes), [engineering-patterns/long-running-tasks](../../engineering-patterns/long-running-tasks) |
| Signed callbacks, verification handshakes, duplicates, SSRF (eps 5, 6) | [system-designs/webhooks](../webhooks) |
| Compacted topics, consumer groups (ep 1) | [key-technologies/kafka](../../key-technologies/kafka) |
| Object storage, signed URLs (eps 7, 7b) | [engineering-patterns/blob-storage](../../engineering-patterns/blob-storage) |
| Hot keys spread over nodes (ep 8) | [core-concepts/consistent-hashing](../../core-concepts/consistent-hashing) |

## Further reading

- Evan King, [Design a News Aggregator like Google News](https://www.hellointerview.com/learn/system-design/problem-breakdowns/google-news),
  Hello Interview (premium): the design this module builds, summarised and re-derived here in our own words.
- [RSS 2.0 Specification](https://www.rssboard.org/rss-specification), RSS Advisory Board: `<guid>`, `<pubDate>`,
  `<category>`, `<enclosure>`, `<ttl>`.
- [WebSub](https://www.w3.org/TR/websub/), W3C Recommendation: discovery, subscription, verification of intent,
  signed content distribution, leases.
- [RFC 9110, HTTP Semantics](https://www.rfc-editor.org/rfc/rfc9110), section 13: conditional requests.
- Redis, [ZRANGE](https://redis.io/docs/latest/commands/zrange/) (BYLEX, REV, LIMIT) and
  [Replication](https://redis.io/docs/latest/operate/oss_and_stack/management/replication/).
- PostgreSQL 18, [Row constructor comparison](https://www.postgresql.org/docs/18/functions-comparisons.html) and
  [Sequence functions](https://www.postgresql.org/docs/18/functions-sequence.html).
- Lettuce, [Master/Replica and ReadFrom](https://redis.github.io/lettuce/ha-sharding/).
- OWASP, [API7:2023 Server Side Request Forgery](https://owasp.org/API-Security/editions/2023/en/0xa7-server-side-request-forgery/).
