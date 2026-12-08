# Elasticsearch: how a search engine really behaves

Elasticsearch is a search engine: it keeps a copy of your data arranged for finding things (full text,
filters, sorting, distance, ranking) and spreads that copy over many Lucene indexes on many machines.
It is not where your data should live: the source of truth stays in a database, and Elasticsearch is
kept in step with it.

Each episode below takes one property of Elasticsearch, shows the natural way to get it wrong (❌, a test
tagged `known-broken`), and the way to get it right, proven by what Elasticsearch itself reports:
`_mapping`, `_stats`, `_version`, `_nodes/stats`, its own error messages.

## The data model

| Term | What it is | Here |
|---|---|---|
| Document | A JSON object with an `_id` | a book, a listing, a restaurant |
| Index | A collection of documents, searched together | `books`, `listings`, `catalog`, ... (one per episode) |
| Mapping | The index's schema: which fields exist, their type, how they are indexed | written out as JSON in each strategy |
| `text` / `keyword` | Analysed into words for full-text search / kept whole for exact filters, sorting, aggregations | `title` is `text`, `author` is `keyword` |
| Shard | One Lucene index holding part of an Elasticsearch index | 1 per index, 3 in episode 7 |
| Segment | An immutable piece of a shard. Writes create new ones, a refresh makes them searchable, merges combine them | counted in `_stats` |
| Replica | A copy of a shard on another node | 0 here: one node (see fidelity) |
| `_seq_no`, `_primary_term`, `_version` | Per-document markers the primary shard assigns to every change | episodes 1, 5, 9 |

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Data model and the core path | — (`BookCatalog`) | Create an index with an explicit mapping; `PUT`, `GET`, `_search` with `match` + a `range` filter. Every write reports `_seq_no` 0, 1, 2..., `_primary_term` 1, `_version` 1, and `_shards.total` 1 | ✅ |
| 2 | Mapping: text vs keyword, and mapping explosion | `dynamic` ❌, `explicit` | With no mapping, Elasticsearch guesses: `author` becomes `text`, so a `term` filter on "F. Scott Fitzgerald" finds nothing; 50 new seller attribute keys grow the mapping from 9 to 109 fields; 1,200 keys hit `index.mapping.total_fields.limit` and 704 listings are refused. `explicit` maps `author` as `keyword`, sets `dynamic: strict`, and puts attributes in one `flattened` field | ✅ |
| 3 | Nested vs object | `object` ❌, `nested` | Reviews inside a book. As plain objects, Lucene keeps `reviews.user` and `reviews.rating` as two unrelated lists, so reader1's 2 stars plus reader2's 5 stars match "reader1 rated it 4+". `nested` indexes each review as its own hidden document | ✅ |
| 4 | Near-real-time reads | `search-after-write` ❌, `refresh-every-write` ❌, `wait-for`, `get-by-id` | A search sees only refreshed segments: save-then-search misses the book. `refresh=true` is correct but costs one refresh per write (200 for 200 writes). `refresh=wait_for` rides the next scheduled refresh; `GET` by id is real-time and needs no refresh | ✅ |
| 5 | Optimistic concurrency | `blind-put` ❌, `seq-no`, `partial-update` | 50 buyers each take one of 100 copies. Read-modify-PUT leaves 99 in stock (`_version` 51: every write accepted, all but one lost). `if_seq_no` + `if_primary_term` gets a 409 and retries; a scripted `_update` with `retry_on_conflict` does the read-modify-write on the shard | ✅ |
| 6 | Fields that change all the time | `per-event-update` ❌, `buffered-bulk` | A like counter. One `_update` per like is correct, but each re-indexes the whole book: 500 likes = 500 index operations (187 soft-deleted copies still waiting for a merge). Summing in memory and flushing one `_bulk` per second: ≤ 1 per book per flush | ✅ |
| 7 | Deep pagination | `from-size` ❌, `search-after` ❌, `pit` | `from`/`size` is refused past 10,000 (`Result window is too large`) and repeats books when writes land between pages. `search_after` goes deep cheaply but sees the index as it is now: books added mid-walk appear, one repriced behind the bookmark is never seen. A point in time + `search_after` walks one snapshot, and is closed afterwards | ✅ |
| 8 | Geo search | `lat-lon-box` ❌, `geo-point` | Two `double` fields and two `range` filters make a square: a restaurant 2.5 km away (in the corner) matches "within 2 km". `geo_point` + `geo_distance` is a real circle | ✅ |
| 9 | **Capstone:** keeping the search copy in step with Postgres | `dual-write` ❌, `outbox-external` | Commit to Postgres, then index: a crash in between leaves Elasticsearch at 9.99 while Postgres says 12.00, and two updates that reach Elasticsearch out of order leave the older price (both sides even report version 3). An outbox row in the same transaction, copied by a relay with `version_type=external` (the row's version), survives both: Elasticsearch answers 409 to anything older than what it has | ✅ |

## Contracts

| Contract | Rules (asserted on what Elasticsearch / Postgres report) | Strategies |
|---|---|---|
| `BookCatalogTest` | `_seq_no`, `_primary_term`, `_version`, `_shards` of each write; `GET` finds a document at once; search matches title words within a price; `GET _mapping` shows the declared types | — |
| `ListingMappingContractTest` | A `term` filter on the exact author finds both books; the number of fields in `GET _mapping` is the same after 50 new attribute keys; 1,200 distinct keys are all accepted and searchable | dynamic ❌, explicit |
| `ReviewSearchContractTest` | "reader1 rated it ≥ 4" returns only the book where one review satisfies both conditions | object ❌, nested |
| `FreshWritesContractTest` | 5 times: save, then the strategy's read finds the book. 200 concurrent saves cost fewer than 20 refreshes (`refresh.external_total`) | search-after-write ❌, refresh-every-write ❌, wait-for, get-by-id |
| `StockContractTest` | 50 concurrent sales of one copy: stock 100 → 50 and `_version` 51 | blind-put ❌, seq-no, partial-update |
| `LikeCounterContractTest` | 500 concurrent likes on 5 books: each book has 100; `indexing.index_total` grew by ≤ 25 | per-event-update ❌, buffered-bulk |
| `PagerContractTest` | Walking 10,500 books (3 shards, pages of 1,000) returns each once; with 50 books added and 1 repriced between pages, the walk returns exactly the 1,000 that existed when it began; no search context is left open (`indices.search.open_contexts` = 0; `EsStatsTest` checks that an open PIT does show up there, one context per shard) | from-size ❌, search-after ❌, pit |
| `NearbySearchContractTest` | Within 2 km returns the restaurants 0 and 1.5 km away, not the one 2.5 km away in the box's corner | lat-lon-box ❌, geo-point |
| `BookStoreContractTest` | After any of (a) creates and updates, (b) a simulated crash after the Postgres commit, then the next `sync()` (a retry in the same app, standing in for the restart), (c) an older update arriving after a newer one: every row has a document with the same price and `_version` = row version, and the counts match | dual-write ❌, outbox-external |

`./gradlew :key-technologies:elasticsearch:knownBroken` fails in exactly these classes:
`DynamicMappingTest`, `ObjectReviewsTest`, `SearchAfterWriteTest`, `RefreshEveryWriteTest`, `BlindPutTest`,
`PerEventUpdateTest`, `FromSizeTest`, `SearchAfterTest`, `LatLonBoxTest`, `DualWriteTest`.

## Local image fidelity

The local image is real Elasticsearch (`docker.elastic.co/elasticsearch/elasticsearch:9.5.6`, the same version
as the Java client Spring Boot 4.2.0 manages), not an emulator. What differs from a production cluster or a
managed service is the shape: one node, security off.

| Feature | Same locally? | Source | How the module handles it |
|---|---|---|---|
| Replicas and spreading searches over them | ❌ A replica is never placed on the node that holds its primary, so on one node replicas stay unassigned (health yellow) | [Shard allocation](https://www.elastic.co/docs/deploy-manage/distributed-architecture/shard-allocation-relocation-recovery), [discovery settings](https://www.elastic.co/docs/reference/elasticsearch/configuration-reference/discovery-cluster-formation-settings) (`discovery.type: single-node`) | Every index sets `number_of_replicas: 0`. No episode depends on replicas |
| Node roles (master, data, ingest, coordinating) | ❌ One node does all of them | [Node roles](https://www.elastic.co/docs/deploy-manage/distributed-architecture/clusters-nodes-shards/node-roles) | Described, not demonstrated |
| Several primary shards, query-then-fetch across them | ✅ | [Index settings](https://www.elastic.co/docs/reference/elasticsearch/index-settings/index-modules) | Episode 7 uses 3 shards, so every page is merged from all three |
| Refresh / near-real-time | ✅, with a catch: a shard with no searches for `index.search.idle.after` (30 s) skips scheduled refreshes unless `refresh_interval` is set explicitly, and the next search waits for one | [`index.refresh_interval`](https://www.elastic.co/docs/reference/elasticsearch/index-settings/index-modules), [refresh parameter](https://www.elastic.co/docs/reference/elasticsearch/rest-apis/refresh-parameter) | Episode 4 sets `refresh_interval: 1s` explicitly, otherwise the stale read would sometimes not happen. On Elastic Cloud Serverless the default and minimum is 5 s |
| Optimistic concurrency, external versions | ✅ | [Optimistic concurrency control](https://www.elastic.co/docs/reference/elasticsearch/rest-apis/optimistic-concurrency-control), [index API](https://www.elastic.co/docs/api/doc/elasticsearch/operation/operation-index) | — |
| `max_result_window`, point in time, `flattened`, `nested`, `geo_point` | ✅ All in the free licence | [Paginate search results](https://www.elastic.co/docs/reference/elasticsearch/rest-apis/paginate-search-results), [flattened](https://www.elastic.co/docs/reference/elasticsearch/mapping-reference/flattened), [nested](https://www.elastic.co/docs/reference/elasticsearch/mapping-reference/nested), [geo_point](https://www.elastic.co/docs/reference/elasticsearch/mapping-reference/geo-point) | — |
| Security | ⚠️ Off locally (`xpack.security.enabled=false`); on by default since 8.0 | [Security settings](https://www.elastic.co/docs/reference/elasticsearch/configuration-reference/security-settings), [Docker install](https://www.elastic.co/docs/deploy-manage/deploy/self-managed/install-elasticsearch-docker-basic) | Plain HTTP, no password, in compose and Testcontainers |
| Disk watermarks | ⚠️ Off locally (`cluster.routing.allocation.disk.threshold_enabled=false`). Above the high watermark (90% disk used) Elasticsearch stops placing shards, so new indices never become active and every request on them gets 503; a laptop's Docker disk reaches that easily | [Disk-based shard allocation settings](https://www.elastic.co/docs/reference/elasticsearch/configuration-reference/cluster-level-shard-allocation-routing-settings) | Turned off in compose and Testcontainers; production keeps it on |
| `_disk_usage` (per-field index size) | ⚠️ Technical preview | [Analyze index disk usage](https://www.elastic.co/docs/api/doc/elasticsearch/operation/operation-indices-disk-usage) | Not used; episode 2 counts fields in `_mapping` instead |
| Serverless | ❌ Different: shards, many settings and the refresh floor are managed for you | [Differences from other offerings](https://www.elastic.co/docs/deploy-manage/deploy/elastic-cloud/differences-from-other-elasticsearch-offerings) | Out of scope |

## Things worth knowing that the episodes turned up

- **The `?version=N` check is gone.** A write with `?version=1` and internal versioning is refused outright
  (400, "internal versioning can not be used for optimistic concurrency control. Please use `if_seq_no` and
  `if_primary_term` instead"). Those two are the check now, and a stale one gets a 409
  `version_conflict_engine_exception`. `version` is still accepted with `version_type=external`, which is what
  episode 9 uses. [Optimistic concurrency control](https://www.elastic.co/docs/reference/elasticsearch/rest-apis/optimistic-concurrency-control).
- **`refresh=wait_for` holds a client connection until the refresh.** The `Rest5Client` pool allows 10
  connections per node by default (`Rest5ClientBuilder.DEFAULT_MAX_CONN_PER_ROUTE`), so with a 1 s refresh
  interval at most ~10 such writes complete per second, however many threads send them: the first run of
  episode 4 took 21 s and 20 refreshes for 200 writes. This module raises the pool to 200
  (`bookstore.elasticsearch.max-connections`, applied by `ClientPool`).
- **An update is a delete plus an insert.** Segments are immutable, so `_update` writes a new copy and marks
  the old one deleted until a merge (`docs.deleted` in `_stats`). See
  [near real-time search](https://www.elastic.co/docs/manage-data/data-store/near-real-time-search).

## Run it

```bash
./gradlew :key-technologies:elasticsearch:test          # every passing contract (Testcontainers)
./gradlew :key-technologies:elasticsearch:knownBroken   # watch the ten misuses fail
./gradlew :key-technologies:elasticsearch:bootRun       # starts this module's compose project, then the app on :8080
```

Infrastructure is this module's own compose project, `ewsb-elasticsearch`:

```bash
docker compose -f key-technologies/elasticsearch/compose.yaml up -d     # Elasticsearch on :9200, Postgres on :5442
docker compose -f key-technologies/elasticsearch/compose.yaml down -v
```

| Service | Image | Host port |
|---|---|---|
| Elasticsearch | `docker.elastic.co/elasticsearch/elasticsearch:9.5.6` | 9200 |
| Postgres (episode 9) | `postgres:18-alpine` | 5442 (5432 is the root compose's) |

A few requests (`?strategy=` picks the bean):

```bash
curl -X POST localhost:8080/books/index
curl -X PUT  localhost:8080/books/gatsby -H 'Content-Type: application/json' \
     -d '{"title":"The Great Gatsby","author":"F. Scott Fitzgerald","price":10.99,"publishDate":"1925-04-10","categories":["classic"]}'
curl "localhost:8080/books/gatsby"
curl -X POST "localhost:8080/fresh-books/index?strategy=search-after-write"
curl -i -X PUT "localhost:8080/fresh-books/b1?strategy=search-after-write" -H 'Content-Type: application/json' \
     -d '{"title":"Dune","author":"Frank Herbert","price":9.99,"publishDate":"1965-08-01","categories":[]}'   # almost always 404: not visible until the next refresh
curl -X POST "localhost:8080/catalog/seed?books=12000"
curl "localhost:8080/catalog/walk?strategy=from-size&pageSize=1000"   # 400: Result window is too large
curl "localhost:8080/catalog/walk?strategy=pit&pageSize=1000"
```

| Endpoint | Episode |
|---|---|
| `POST /books/index`, `PUT /books/{id}`, `GET /books/{id}`, `GET /books?title=&maxPrice=` | 1 |
| `POST /listings/index?strategy=`, `POST /listings?strategy=` (returns `mappedFields`), `GET /listings?strategy=&author=` | 2 |
| `POST /reviewed-books/index?strategy=`, `POST /reviewed-books?strategy=`, `GET /reviewed-books?strategy=&user=&minRating=` | 3 |
| `POST /fresh-books/index?strategy=`, `PUT /fresh-books/{id}?strategy=` (200 if the read-back saw it, 404 if not), `GET /fresh-books/stats` | 4 |
| `POST /stock/index?strategy=`, `PUT /stock/{id}?strategy=&copies=`, `POST /stock/{id}/sell?strategy=` | 5 |
| `POST /likes/index?strategy=&books=`, `POST /likes/{id}?strategy=`, `POST /likes/flush?strategy=`, `GET /likes/stats` | 6 |
| `POST /catalog/seed?books=`, `GET /catalog/walk?strategy=&pageSize=` | 7 |
| `POST /restaurants/index?strategy=`, `POST /restaurants?strategy=`, `GET /restaurants?strategy=&lat=&lon=&km=` | 8 |
| `POST /synced-books/index?strategy=`, `POST /synced-books?strategy=&title=&price=`, `PUT /synced-books/{id}/price?strategy=&price=` | 9 (the outbox relay runs every 500 ms) |

## Results

`load-tests/elasticsearch/measure.sh` runs three k6 scripts against a running app and prints throughput and
latency. `fresh-writes.js` and `likes.js` also print what Elasticsearch reported for the run (refreshes, index
operations, deleted docs, segments); `deep-pages.js` reports only latency and whether every walk saw every book once.

Measured 2026-12-08, 30 s per strategy (`DURATION=30s`, the defaults below), one run each.

**Episode 4: save, then read straight back** (`fresh-writes.js`, 200 saves/s offered). Every request read back
its own write in all three runs (`saw_own_write` 100%); `search-after-write` is left out because it doesn't.

| Strategy | Saves | p50 | p95 | p99 | Refreshes (`refresh.external_total`) | Segments at end |
|---|---|---|---|---|---|---|
| `refresh-every-write` | 5,969 | 13.4 ms | 1,659 ms | 1,786 ms | **5,974** | 8 |
| `wait-for` | 5,943 | 990.6 ms | 1,631 ms | 1,754 ms | 30 | 18 |
| `get-by-id` | 6,002 | 4.6 ms | 10.7 ms | 22.3 ms | 29 | 5 |

`refresh-every-write` paid one refresh per write and a long tail: most saves were quick, but the slowest 5% took
over 1.6 s (k6 also dropped 32 iterations it couldn't start on time; `wait-for` dropped 57). `wait-for` paid one
refresh per second and about a second of latency per save, as designed. Reading back by id needed neither.

**Episode 6: a like storm** (`likes.js`, 1,000 likes/s on 10 books, 30,000 likes in total). Both counted every like.

| Strategy | p50 | p95 | p99 | Index operations (`indexing.index_total`) | `docs.deleted` at end |
|---|---|---|---|---|---|
| `per-event-update` | 2.8 ms | 19.5 ms | 96.1 ms | **30,000** | 29,768 |
| `buffered-bulk` | 0.3 ms | 1.3 ms | 3.7 ms | 300 | 290 |

One re-index per like left almost 30,000 dead copies of 10 books waiting for merges; one flush per second wrote
10 books x 30 flushes.

**Episode 7: walk 9,500 books** (`deep-pages.js`, 3 shards, pages of 500 = 19 pages a walk, 4 walkers in a loop).
9,500 keeps `from-size` just under `max_result_window`, so it can run at all. Every walk saw every book once.

| Strategy | Walks/s | p50 | p95 | p99 |
|---|---|---|---|---|
| `from-size` | 36.8 | 100.1 ms | 136.0 ms | 215.3 ms |
| `search-after` | 45.8 | 82.6 ms | 102.4 ms | 160.2 ms |
| `pit` | 42.7 | 89.0 ms | 107.0 ms | 165.7 ms |

At this depth `from-size` costs ~20% more per walk; its real limit is the hard stop at 10,000 and the shifting
offsets (episode 7's contract), not speed. Opening and closing a PIT costs `pit` a little against `search-after`.

Hardware: Apple M1 Pro (10 cores, 32 GB), macOS; Docker Desktop 28.5.1 (VM: 10 CPUs, 7.7 GB); Elasticsearch 9.5.6,
single node, 512 MB heap; JDK 25.0.1; k6 2.4.0. k6, the app and the containers all ran on the same laptop.
Raw summaries: `load-tests/elasticsearch/results/` (git-ignored); re-run with `load-tests/elasticsearch/measure.sh`.

## Used in / links to the pattern modules

- **scaling-reads**: Elasticsearch is a denormalised read model; episode 4's stale search is that module's
  stale read model, and episode 2's mapping is its indexing episode, for a search engine.
- **contention** episode 2 (version column, compare-and-set): episode 5's `if_seq_no` is the same idea.
- **scaling-writes** (batching, `batch-memory`): episode 6 buffers likes the same way, with the same
  trade-off (likes still in memory are lost if the process dies).
- **multi-step-processes** (transactional outbox, `choreography-cdc` with Debezium): episode 9's relay is
  the outbox; Debezium reading the WAL would replace the relay without changing the external-version rule.
- **real-time-updates** (`SeqCursor`): episode 7's `search_after` bookmark is a cursor; the point in time is
  what makes it stable.

## Known limits

- One node: no replica, failover or shard-relocation episodes (see fidelity).
- `buffered-bulk` loses likes still in memory on a crash, and a drained batch whose `_bulk` fails (at most once,
  never double-counted); that is the trade-off the episode names, not fixed.
- The outbox relay processes rows one by one inside its transaction; a real relay would `_bulk` them.
- Episode 7's from-size failure under concurrent writes is shown with writes between pages, not truly
  concurrent ones, so the test is deterministic.
- `POST /synced-books/index` drops and recreates the search copy. Books already relayed are not re-sent (their
  outbox rows are gone), so it is a reset for demos, not a re-index. A real re-index reads the `book` table.
- The episode 2, 3 and 8 searches return Elasticsearch's default 10 hits; the scenarios never match more.

## Further reading

- [Hello Interview: Elasticsearch deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/elasticsearch)
  — the lesson this module was planned from (paid study material; nothing here is copied from it).
- Elasticsearch docs: [near real-time search](https://www.elastic.co/docs/manage-data/data-store/near-real-time-search),
  [mapping explosion](https://www.elastic.co/docs/troubleshoot/elasticsearch/mapping-explosion),
  [mapping limits](https://www.elastic.co/docs/reference/elasticsearch/index-settings/mapping-limit),
  [dynamic mapping](https://www.elastic.co/docs/reference/elasticsearch/mapping-reference/dynamic),
  [update API](https://www.elastic.co/docs/reference/elasticsearch/rest-apis/update-document),
  [geo_distance query](https://www.elastic.co/docs/reference/query-languages/query-dsl/query-dsl-geo-distance-query),
  [get API (real-time)](https://www.elastic.co/docs/api/doc/elasticsearch/operation/operation-get),
  [open point in time](https://www.elastic.co/docs/api/doc/elasticsearch/operation/operation-open-point-in-time).
