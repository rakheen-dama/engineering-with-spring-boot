# Vector databases: finding similar things, fast

A vector database stores embeddings (arrays of floats that a model produces for a text, an image or a user) and
answers "which stored vectors are nearest to this one?". Exact answers cost a comparison with every row, so every
practical vector store builds an approximate index and trades a little recall for a lot less work.

This module does it the way the lesson advises: first with **pgvector** inside the Postgres you already run, then
with a purpose-built engine, **Qdrant**, for one comparison. Each episode takes one property of vector search,
shows the natural way to misuse it (❌, a test tagged `known-broken`), and then the way to use it well. The proof is
always what the database reports itself:
- `EXPLAIN (ANALYZE, BUFFERS)`: which index (if any) a query used, how many 8 KB pages it touched, and how many rows
  an HNSW scan visited and threw away;
- `pg_relation_size` of tables and indexes;
- **recall@10**, measured against Postgres's own exact answer: the same query with index scans switched off;
- Qdrant's collection info (`indexed_vectors_count`, payload indexes) and its per-query hardware usage report
  (`payload_io_read`).

## From the lesson to this module

| Lesson idea | Here | Episode |
|---|---|---|
| Embeddings: similar things get nearby vectors | all-MiniLM-L6-v2 (384 dimensions) run in the JVM; a 4,800-item shop catalogue embedded for real | 1 |
| Similarity metrics: L2, cosine, dot product | pgvector's `<->`, `<=>`, `<#>`; on unit vectors they rank identically, but an index serves one | 3 |
| Exact KNN is O(n); ANN trades recall for speed | `points_flat` (no index) against an HNSW graph, over 100,000 synthetic vectors | 2 |
| HNSW | `USING hnsw (... vector_cosine_ops)`; `ef_construction` while building, `hnsw.ef_search` while querying | 2, 3 |
| IVF, `nprobe` | `USING ivfflat ... WITH (lists = 100)`; `ivfflat.probes` (1.0 default: sqrt(lists)) | 4, 7 |
| Pre- vs post-filtering | an HNSW scan with a `WHERE` (post-filter, with 1.0's iterative scan) against a B-tree the planner picks (pre-filter) | 5 |
| Hybrid search: keywords + vectors | Postgres full-text search + pgvector, merged with Reciprocal Rank Fusion in one SQL statement | 6 |
| Inserts degrade the index; a hot index for recent rows | new kinds of item added to a trained IVF index, against a small unindexed hot table merged into the results | 7 |
| Embedding drift: a new model invalidates old vectors | re-embedding with bge-small-en-v1.5 (also 384 dimensions) in place, against one column per model | 8 |
| Memory: vectors are big; two-stage retrieval | binary quantization (1 bit per dimension, Hamming distance) with and without re-ranking by the full vectors | 9 |
| Deduplication: everything within a threshold | a distance limit in `WHERE` against pgvector 1.0's recommended materialized CTE | 9b |
| Purpose-built databases filter inside the index | Qdrant with and without a payload index on the filtered field | 10 |
| LSH, Annoy | **Not demonstrated.** pgvector has neither, and the lesson calls them largely superseded by HNSW. | - |

## The data model

Two datasets, both created by the app (`src/main/resources/db/migration`, `catalog/CatalogData`):

| Table | What it holds | Episodes |
|---|---|---|
| `catalog` | 4,800 generated shop items (24 kinds × 10 brands × 10 colours × 2 phrasings), each with a model number like `AH-9623`, a `tsvector` for keyword search and a MiniLM `vector(384)`. Each kind has one labelled shopper query that shares no word with the catalogue ("somewhere cozy for my kitten to nap" for cat beds). | 1, 6, 8 |
| `points` | 100,000 unit vectors of 384 dimensions, generated in SQL from a fixed seed (`V1__points.sql`): 100 clusters, each a centre plus a random mix of 16 directions of its own plus a little noise everywhere, because real embeddings vary along a few directions per topic, not all 384. `seller = id % 1000`, so a seller's 100 points sit in one cluster. HNSW and binary-quantized indexes. | 2, 3, 5, 9, 9b |
| `point_queries` | 100 query vectors drawn the same way (one per cluster) but not stored in `points` | 2-5, 9, 10 |
| `points_flat` | The same rows with no vector index: exact search, and the truth for recall | 2, 7, 9 |
| `points_ivf_early`, `points_ivf`, `points_by_seller`, `points_growing`, `points_cold` + `points_hot` | Per-strategy copies the strategies build themselves | 4, 5, 7 |
| `catalog_in_place`, `catalog_versioned` | Episode 8's two ways of moving to a new model | 8 |

Embedding 100,000 texts with a real model takes minutes on a laptop CPU, so the index episodes use the synthetic set,
and the episodes about meaning use the real catalogue. Every recall figure here is about this data; measure your own.

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Similar, not equal | `keyword` ❌, `semantic` | Each kind's labelled query in the shopper's own words. Full-text search finds **nothing** for any of the 24 (it needs every word). Exact cosine search over MiniLM vectors: mean precision@10 **0.90**; 22 kinds at 0.9-1.0, and two misses (the desk-lamp and umbrella queries land on other kinds). | ✅ |
| 2 | Exact vs approximate | `exact` ❌, `hnsw` | 100,000 vectors. Exact search reads the whole table, **20,076 pages** per query. HNSW reads about **950-1,200** at `hnsw.ef_search = 100` (it varies between builds; 640-910 at the default 40, which stranded queries on some builds) and finds **0.98** of the true 10 nearest. With pgvector's default `ef_construction` (64) the graph left about 1 query in 20 stranded in the wrong cluster (0.93, some queries 0); 128 cut that to about 1 in 100 at the same size, and `ef_search = 200` reaches the last one. | ✅ |
| 3 | Write queries the index can use | `similarity-desc` ❌, `l2-distance` ❌, `distance-asc` | All three return the same rows. `ORDER BY 1 - (e <=> q) DESC` and `ORDER BY e <-> q` against a `vector_cosine_ops` index both fall back to a **sequential scan** of all 100,000 rows; only `ORDER BY e <=> q LIMIT k` uses the index. | ✅ |
| 4 | IVF: when you build it matters | `ivf-early` ❌, `ivf` | The same `ivfflat` index (100 lists) created before the data is loaded: k-means had nothing to learn from, recall **0.86** (worst query 0.3). Created after: ≥ 0.95. Either IVF index is smaller than the HNSW graph. | ✅ |
| 5 | Filtered search | `hnsw-only` ❌, `filter-index` | "The 10 nearest that seller s sells", for a seller whose items are far from the query. Post-filtering through HNSW: the iterative scan walks **~19,000** rows to `hnsw.max_scan_tuples`, reads **44,000 pages** (more than a sequential scan) and returns **2.6 rows** on average, recall 0.1. A B-tree on `seller`: the planner fetches the seller's 100 rows and sorts them, exact, ~100 pages. | ✅ |
| 6 | Hybrid search | `semantic` ❌, `hybrid-rrf` | Typing a model number from the box: semantic search puts the item in the top 5 for **7 of 24** codes. Keyword + vector merged with Reciprocal Rank Fusion: **24 of 24**, and the synonym queries keep precision ≥ 0.8. | ✅ |
| 7 | Writes: drift and the hot/cold index | `ivf-in-place` ❌, `hot-cold` | An IVF index trained on clusters 0-89, then 10,000 points of 10 new kinds inserted. In place, "more like this new item" finds **0.85** of the true neighbours: the new kinds are filed under old centroids. In a hot table searched exactly and merged with the cold index: ≥ 0.95 at once, and after compaction (copy, `REINDEX CONCURRENTLY`, then forget). | ✅ |
| 8 | Changing the embedding model | `in-place` ❌, `versioned` | Halfway through re-embedding in place, of the 12 kinds already migrated, 11 drop to precision **0.0** and laptop to 0.1 (mean 0.45 over all 24 kinds): old-model queries against new-model vectors, and `vector(384)` accepted both without a word. One column per model, cut over when the backfill is complete: relevant throughout. | ✅ |
| 9 | Two-stage retrieval (memory) | `binary-only` ❌, `binary-rerank` | One bit per dimension: the HNSW index over bits is **< 1/4** the size of the float one. Ranked by Hamming distance alone, recall **0.60**. The bits propose 100 candidates (searched with `hnsw.ef_search` = 200, twice the candidates) and the full vectors re-rank them: ≥ 0.95. | ✅ |
| 9b | Near-duplicate detection | `threshold-in-where` ❌, `materialized-cte` | "Anything within 0.05 of this new listing?" Usually nothing is. With the limit in `WHERE`, pgvector 1.0's iterative scan keeps walking to prove it: **44,000 pages**. The k nearest in a materialized CTE, then the limit: ~700. Same rows. | ✅ |
| 10 | A purpose-built engine: Qdrant | `qdrant-unindexed-filter` ❌, `qdrant-payload-index` | Episode 5's question in Qdrant. Both return the right 10 points: Qdrant filters inside the engine, no B-tree needed. Without a payload index it reads **3.3 MB** of payloads per query (every point's) to evaluate `seller = s`; with one, under 1 KB. Qdrant's `indexed_vectors_count` shows its built-in hot index: in one test run the newest 5,000 points sat in a segment under `indexing_threshold`, searched exhaustively (episode 7's pattern, built in). | ✅ |

## Contracts

| Contract | Rules (asserted on what Postgres or Qdrant report) | Strategies |
|---|---|---|
| `SearchContractTest` | Mean precision@10 ≥ 0.8 over the 24 labelled queries. | keyword ❌, semantic |
| `AnnContractTest` | Pages read ≤ 10% of the table's; recall@10 ≥ 0.95. | exact ❌, hnsw |
| `ShapeContractTest` | The plan reads `points_embedding_hnsw` and no sequential scan of `points`; the rows are the cosine nearest (recall ≥ 0.95). | similarity-desc ❌, l2-distance ❌, distance-asc |
| `MetricsTest` | On unit vectors, `<->`, `<=>` and `<#>` return the same exact top 10. | - |
| `IvfContractTest` | Recall@10 ≥ 0.95 through the strategy's IVF index; the index is smaller than the HNSW graph. | ivf-early ❌, ivf |
| `FilterContractTest` | 10 rows returned when the seller has 100; recall ≥ 0.95; pages read ≤ 10% of the table's. | hnsw-only ❌, filter-index |
| `HybridContractTest` | Every sampled model number finds its item in the top 5; mean precision@10 ≥ 0.8 on the labelled queries. | semantic ❌, hybrid-rrf |
| `DriftContractTest` | Recall ≥ 0.95 for new kinds right after they arrive and after compaction, and for old kinds; truth from `points_flat`. `HotColdTest` also checks the plan: cold through `points_cold_embedding_ivf`, hot by a sequential scan. | ivf-in-place ❌, hot-cold |
| `ModelMigrationContractTest` | Mean precision@10 ≥ 0.8 halfway through the backfill and after the cut-over. | in-place ❌, versioned |
| `QuantizeContractTest` | The plan reads `points_embedding_bq`, at most 1/4 the size of the HNSW index; recall ≥ 0.95. | binary-only ❌, binary-rerank |
| `DedupContractTest` | Finds a listing already in the table; when nothing is within 0.05, the same (empty) answer as exact search, reading ≤ 10% of the pages. | threshold-in-where ❌, materialized-cte |
| `QdrantContractTest` | 10 points returned, recall ≥ 0.95 against Qdrant's `exact: true`; `payload_io_read` ≤ 1 KB for the query. | qdrant-unindexed-filter ❌, qdrant-payload-index |
| `RecallTest` | The truth every recall is measured against never comes from the index under test (see "worth knowing"). | - |
| `VectorDatabasesApplicationTests` | PG 18 with pgvector 1.0.0 and its 1.0 defaults; the generator's 100,000 unit vectors; MiniLM embeds in-process, cat ≈ feline ≠ stocks. | - |

## Local image fidelity

| Feature | Locally | Managed services | How the episode stays honest |
|---|---|---|---|
| pgvector HNSW, IVFFlat, `halfvec`/`bit`, `binary_quantize`, iterative scans | `pgvector/pgvector:1.0.0-pg18`: the extension itself, as Amazon RDS, Cloud SQL, Azure, Supabase and Neon ship it | Same code, but **each provider ships its own version**, often behind. pgvector 1.0 (2026-12-08) changed two defaults: iterative HNSW scans on, `ivfflat.probes` = sqrt(lists) ([CHANGELOG](https://github.com/pgvector/pgvector/blob/master/CHANGELOG.md), [1.0 upgrade notes](https://github.com/pgvector/pgvector#10)) | `VectorDatabasesApplicationTests` pins the version and the defaults. On 0.8.x (iterative scans off) pgvector's docs say an HNSW scan stops after `hnsw.ef_search` candidates, so episode 5's post-filter returns fewer rows without walking further and episode 9b's threshold query stops early; not measured here. Check `SELECT extversion FROM pg_extension WHERE extname = 'vector'` on your provider ([Amazon RDS extension versions](https://docs.aws.amazon.com/AmazonRDS/latest/PostgreSQLReleaseNotes/postgresql-extensions.html)) |
| HNSW build speed | Parallel build in Docker Desktop; `maintenance_work_mem=512MB` and `shm_size: 1g` so the graph fits and parallel workers get shared memory ([Index build time](https://github.com/pgvector/pgvector#index-build-time)) | Instance-dependent | Contracts never time anything. Parallel builds are not deterministic, so recall varies a little between builds; thresholds leave room |
| Recall | Measured on this module's data | - | Synthetic clusters behave like embeddings only roughly. Every recall claim names its data. |
| Qdrant: HNSW, payload indexes, filtering, segments, optimizers | `qdrant/qdrant:v1.20.3`, one node: the open-source engine Qdrant Cloud runs ([indexing](https://qdrant.tech/documentation/concepts/indexing/), [optimizer](https://qdrant.tech/documentation/concepts/optimizer/)) | Same engine; Cloud adds sharding, replicas and managed nodes | Episode 10 shows single-node behaviour only. Hardware reporting is switched on with `QDRANT__SERVICE__HARDWARE_REPORTING=true` in compose and the test container |
| Pinecone's filter effort, serverless indexes, S3 Vectors, 100M+ vectors across nodes | Not available locally | - | Described in the lesson, not demonstrated |

## Things worth knowing that the episodes turned up

- **Recall needs a truth that doesn't come from the index.** The first recall helper ran the strategy's own SQL with
  `SET LOCAL enable_indexscan = off`. For episode 5's query (`WHERE seller = ? ... LIMIT ?`), after a few executions
  the JDBC driver prepared the statement on the server, Postgres switched to a cached generic plan made while the
  index was allowed, and the "exact" answer came back through HNSW: recall **0.755** where the truth was **0.09**.
  `Recall.exact` now gives the truth query its own SQL text and `plan_cache_mode = force_custom_plan`, and
  `RecallTest` (which failed before the fix) guards it.
- **Build parameters matter on clustered data.** pgvector's default `ef_construction = 64` left about 5% of queries
  with recall 0 (the greedy walk ended in the wrong cluster) and `ef_search` up to 200 didn't rescue them all. 128
  cut it to about 1 query in 100, at the same index size; that one needs `ef_search = 200`. Over 16 rebuilds of the
  index (2026-12-15), mean recall@10 at the default `ef_search` 40 was 0.940-1.000, under 0.95 once (CI hit it), and
  0.979-1.000 at 100 for 960-1,190 pages instead of 640-910. `hnsw` and `distance-asc` search with 100
  (`Points.HNSW_EF_SEARCH`); `binary-rerank` gives its candidate stage twice the candidates it asks for.
- **The same index, built twice, is not the same graph.** pgvector's parallel HNSW builds are not deterministic:
  pages read per search ranged from 680 to 1,215 across this session's builds, and recall from 0.98 to 0.99. The
  first page cap (5% of the table) failed on one build; the contracts allow 10%, still a tenth of an exact scan.
- **pgvector 1.0's iterative scans change failures from "too few rows" to "too much work".** On 0.8.x, episode 5's
  post-filter returned what the first 40 candidates held. On 1.0 it keeps walking up to `hnsw.max_scan_tuples`
  (20,000), so a far-away filter costs more pages than a sequential scan, and can still return too few.
- **A NOTICE nobody reads.** Postgres warns "ivfflat index created with little data" for episode 4's ❌, then
  accepts every insert into it.
- **Model numbers and full-text search.** The `english` parser splits `AH-9623` at the hyphen, keeps `-9623` as a
  signed number and drops a prefix that is a stop word (`AN-`, `AS-`). The digits still identify one item here. A real catalogue would index
  codes with the `simple` configuration or a separate column.
- **Qdrant's client drops the usage report.** `QdrantClient.queryAsync` returns only the points; the raw gRPC stub
  (`grpcClient().points().query(...)`) returns `usage.hardware` too.

## Known limits

- Episode 1's two missed kinds (desk lamp, umbrella) are left as measured; the queries were not tuned to pass.
- Under `bootRun` the catalogue is embedded by an `ApplicationRunner` after Spring logs "Started": wait for
  "Embedded 4800 catalogue items" (about 20 s) before calling the catalogue endpoints.
- The catalogue is generated from templates: real product text is messier, and MiniLM's precision on it will differ.
- Episode 6's model-number query relies on full-text search tokenising the digits; see above.
- Episode 7's hot table is scanned exactly on every query, which only works while it stays small; compaction is a
  manual endpoint here, not a schedule.
- Episode 8's reader switch is an in-memory flag per strategy bean; a real deployment would switch by configuration
  across instances.
- Deletes and HNSW vacuuming (the lesson's soft deletes) are not an episode; pgvector's docs recommend
  `REINDEX INDEX CONCURRENTLY` before `VACUUM` on large HNSW indexes.
- The demo endpoints are not hardened: `k` has no upper bound, a cut-over racing a reset of the same strategy can
  leave the reader on an empty column, a stalled Qdrant status call has no deadline, and database errors are passed
  through verbatim (the app listens on loopback only).
- Qdrant collections are loaded by a test or by `PUT /qdrant`, not kept in sync with Postgres; the
  change-data-capture module shows how a derived index is kept up to date.

## Run it

```bash
./gradlew :key-technologies:vector-databases:test          # every passing contract (Testcontainers)
./gradlew :key-technologies:vector-databases:knownBroken   # watch the twelve misuses fail
./gradlew :key-technologies:vector-databases:bootRun       # starts this module's compose project, then the app on :8080
```

The first start runs the migrations (100,000 points, an HNSW and a binary-quantized index) and embeds the
catalogue: about a minute. Infrastructure is this module's own compose project, `ewsb-vector-databases`:

```bash
docker compose -f key-technologies/vector-databases/compose.yaml up -d
docker compose -f key-technologies/vector-databases/compose.yaml down -v
```

| Service | Image | Host port |
|---|---|---|
| `postgres` | `pgvector/pgvector:1.0.0-pg18`, database/user/password `vectors`, `maintenance_work_mem=512MB`, `shm_size: 1g` | 5452 (5432 is the root compose's; 5442-5451 belong to the other key-technology modules) |
| `qdrant` | `qdrant/qdrant:v1.20.3`, hardware reporting on | 6333 (REST and the web UI at `/dashboard`), 6334 (gRPC, what the app uses) |

A few requests (`?strategy=` picks the bean; most reads have a `/plan` twin that returns what EXPLAIN ANALYZE read):

```bash
curl 'localhost:8080/catalog/search?strategy=keyword&q=somewhere+cozy+for+my+kitten+to+nap'
curl 'localhost:8080/catalog/search?strategy=semantic&q=somewhere+cozy+for+my+kitten+to+nap'
curl 'localhost:8080/points/nearest/plan?strategy=exact&qid=7'
curl 'localhost:8080/points/nearest/recall?strategy=hnsw&ef=20'
curl 'localhost:8080/points/shape/plan?strategy=similarity-desc&qid=7'
curl -XPUT 'localhost:8080/points/ivf?strategy=ivf-early' && curl 'localhost:8080/points/ivf/recall?strategy=ivf-early'
curl 'localhost:8080/points/filtered/plan?strategy=hnsw-only&qid=1&seller=387'
curl 'localhost:8080/catalog/search?strategy=hybrid-rrf&q=AH-9623'
curl -XPUT 'localhost:8080/points/growing/reset?strategy=ivf-in-place'
curl -XPUT 'localhost:8080/points/growing/new-arrivals?strategy=ivf-in-place'
curl -XPUT 'localhost:8080/catalog/models/reset?strategy=in-place'
curl -XPUT 'localhost:8080/catalog/models/backfill?strategy=in-place&fraction=0.5'
curl 'localhost:8080/catalog/models/search?strategy=in-place&q=a+comfy+couch'
curl 'localhost:8080/points/compact/sizes'
curl 'localhost:8080/points/duplicates/plan?strategy=threshold-in-where&qid=1'
curl -XPUT 'localhost:8080/qdrant?strategy=qdrant-unindexed-filter'       # copies the points in, ~1.5 min
curl 'localhost:8080/qdrant/nearest?strategy=qdrant-unindexed-filter&qid=1&seller=387'
```

| Endpoint | Episode |
|---|---|
| `GET /catalog/search[/plan]?strategy=&q=&k=` | 1, 6 |
| `GET /points/nearest[/plan]?strategy=&qid=&k=`, `GET /points/nearest/recall?strategy=&ef=` | 2 |
| `GET /points/shape[/plan]?strategy=&qid=` | 3 |
| `PUT /points/ivf?strategy=`, `GET /points/ivf/nearest?strategy=&qid=`, `GET /points/ivf/recall?strategy=&probes=` | 4 |
| `PUT /points/filtered?strategy=`, `GET /points/filtered[/plan]?strategy=&qid=&seller=` | 5 |
| `PUT /points/growing/{reset,new-arrivals,compact}?strategy=` | 7 |
| `PUT /catalog/models/{reset,backfill,cut-over}?strategy=[&fraction=]`, `GET /catalog/models/search?strategy=&q=` | 8 |
| `GET /points/compact[/plan]?strategy=&qid=`, `GET /points/compact/recall?strategy=`, `GET /points/compact/sizes` | 9 |
| `GET /points/duplicates[/plan]?strategy=&qid=` | 9b |
| `PUT /qdrant?strategy=`, `GET /qdrant?strategy=`, `GET /qdrant/nearest?strategy=&qid=&seller=&exact=` | 10 |

## Results

The k6 script is [`load-tests/vector-databases/search.js`](../../load-tests/vector-databases/search.js), with
`SEARCH=` one of `catalog`, `nearest`, `shape`, `ivf`, `filtered`, `compact`, `duplicates`, `qdrant` and `STRATEGY=` one
of that episode's keys. `measure.sh` builds the strategies' tables and Qdrant collections, sweeps the recall knobs
through the app's `/recall` endpoints, then runs every strategy at a fixed arrival rate.

Measured 2026-12-10 with `measure.sh` (30 s per strategy, 100 searches a second) against `bootRun` and the compose
project, on an Apple M1 Pro (10 cores, 32 GB), macOS 26.5.2, Docker Desktop 28.5.1 with 10 CPUs and 12.7 GB,
JDK 25.0.1, k6 2.4.0. App, Postgres, Qdrant and k6 share the one machine. Each strategy ran once, so p99 gaps of a
few milliseconds are noise. Served/s is requests completed over the 30 s; dropped is what k6 couldn't start because
every virtual user was still waiting; failed is requests that timed out (k6's 30 s limit).

| Run | served/s | dropped | failed | p50 ms | p99 ms | What it shows |
|---|---|---|---|---|---|---|
| catalog `keyword` ❌ | 100.0 | 0 | 0 | 5.1 | 20.2 | fast, and finds nothing for the shopper's words |
| catalog `semantic` | 100.0 | 0 | 0 | 5.8 | 13.5 | embedding the query in-process plus an exact scan of 4,800 rows: no measurable difference at this load |
| catalog `hybrid-rrf` | 100.0 | 0 | 0 | 6.0 | 12.7 | two searches and a fusion in one statement, no slower |
| nearest `exact` ❌ | 81.6 | 260 | 0 | **1,510** | **7,953** | 20,000 pages per search: it can't keep up with 100 a second |
| nearest `hnsw` | 100.0 | 0 | 0 | 6.7 | 23.3 | 700-1,200 pages per search (measured at the default `ef_search` 40; now 100) |
| shape `similarity-desc` ❌ | 80.2 | 278 | 0 | **1,705** | **9,398** | the same sequential scan as `exact`, with the index sitting unused |
| shape `l2-distance` ❌ | 80.5 | 272 | 0 | **1,561** | **8,582** | likewise |
| shape `distance-asc` | 100.0 | 0 | 0 | 6.8 | 21.8 | the index scan (measured at the default `ef_search` 40; now 100) |
| ivf `ivf-early` ❌ | 100.0 | 0 | 0 | 9.1 | 28.2 | as fast as `ivf`; the damage is recall (0.86), not speed |
| ivf `ivf` | 100.0 | 0 | 0 | 8.1 | 26.6 | |
| filtered `hnsw-only` ❌ | **36.3** | **1,425** | 5 | **7,144** | **28,979** | 44,000 pages per search to return a few rows: the worst run here |
| filtered `filter-index` | 100.0 | 0 | 0 | 6.7 | 16.6 | ~100 pages |
| compact `binary-only` ❌ | 100.0 | 0 | 0 | 6.7 | 21.9 | fast, and 0.60 recall |
| compact `binary-rerank` | 100.0 | 0 | 0 | 7.0 | 27.4 | re-ranking 100 full vectors: no measurable difference at this load (measured with the default beam of 40) |
| duplicates `threshold-in-where` ❌ | **36.1** | **1,438** | 15 | **7,235** | **30,004** | proving "no duplicate" walks to `max_scan_tuples` every time |
| duplicates `materialized-cte` | 100.0 | 0 | 0 | 6.9 | 23.1 | ~700 pages |
| qdrant `qdrant-unindexed-filter` ❌ | 99.9 | 1 | 0 | **35.7** | **463.6** | right answers, 3.3 MB of payloads read per search: 4× the median, 16× the tail |
| qdrant `qdrant-payload-index` | 100.0 | 0 | 0 | 8.2 | 29.1 | |

Recall@10 over the 100 query vectors (`measure.sh`, the same run):

| Knob | Values → recall@10 (mean; worst query) |
|---|---|
| HNSW `hnsw.ef_search` (index built with `ef_construction = 128`) | 10 → 0.942; 20 → 0.969; **40 (default) → 0.980** (worst 0); 100 → 0.990 (worst 0); 200 → 1.000 |
| IVFFlat `ivfflat.probes`, 100 lists built after loading | 1 → 0.972 (worst 0.2); 3 → 1.000; **10 (1.0's default, sqrt(lists)) → 1.000**; 30 → 1.000 |
| IVFFlat built before loading, probes 10 | 0.861 (worst 0.4) |
| Binary quantization, Hamming only / with 10× re-rank | 0.597 / 0.987 (beam 40, one build). Over 18 builds of the bit index, re-rank recall with the default beam of 40 was 0.917–0.998 (below 0.95 in 4 builds: Hamming ties strand 0–8 whole queries); with a beam of 200, 0.998 in every build. `binary-rerank` now searches with 200 |

Index sizes: the HNSW graph over full vectors **204.8 MB**, the one over bits **34.9 MB** (1/5.9; the graph's links
don't shrink with the vectors). The table itself is 156 MB.

What the numbers say, beyond the contracts:

- **The misuses that cost recall are as fast as the right way.** `ivf-early`, `binary-only` and `keyword` serve
  100 searches a second at a normal median; only recall, measured against an exact answer, shows they are wrong.
  An evaluation set is not optional.
- **The misuses that cost work are worse than no index.** A post-filter or a distance threshold that walks the HNSW
  graph to `max_scan_tuples` reads twice the pages of a sequential scan, and served less than half the requests
  `exact` did.
- **IVF is very forgiving on well-clustered data.** One probe already finds 0.97 here, because 100 lists line up with
  100 clusters. On real embeddings, with fuzzier clusters, expect to need more probes; measure yours.
- **Qdrant without a payload index stays correct, and the cost moves to the tail.** At 100 searches a second it
  kept up, but every search read every point's payload.
- **Qdrant's indexed count moves.** After this run's load all 100,000 vectors were in HNSW graphs; in one test run
  the newest 5,000 sat in a segment below `indexing_threshold` (95,000 indexed), searched exhaustively until the
  optimizer merged it: episode 7's hot index, built in.

## Used in / links to the pattern modules

- **postgres**: episodes 2-5 are its index episodes with a new kind of index: the same `EXPLAIN (ANALYZE, BUFFERS)`
  contracts, and episode 5's B-tree is its composite-index lesson. Episode 1's keyword search is its episode 3
  (`tsvector` + GIN).
- **elasticsearch**: episode 6 is what its BM25 search adds to vectors; Elasticsearch's own `knn` search does both
  in one engine.
- **scaling-reads**: episode 2's index is its "indexed" step; episode 9's two-stage retrieval is the same move as a
  cache in front of the expensive read.
- **timescaledb**: episode 7's hot table and cold index are its rowstore and columnstore: recent rows kept simple,
  older rows reorganised in bulk.
- **change-data-capture**: a vector index is a derived copy of the system of record (episode 10 copies Postgres into
  Qdrant once). Keeping it in sync is that module's lesson; episode 8's backfill-then-cut-over is its
  copy-then-stream migration.

## Further reading

- [Hello Interview: vector databases deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/vector-databases)
  — the lesson this module was planned from (study material; nothing here is copied from it).
- [pgvector README](https://github.com/pgvector/pgvector): HNSW and IVFFlat options, filtering, iterative index
  scans, binary quantization, hybrid search, and the 1.0 upgrade notes.
- Malkov and Yashunin, [Efficient and robust approximate nearest neighbor search using Hierarchical Navigable Small
  World graphs](https://arxiv.org/abs/1603.09320) (2016/2018).
- Jégou, Douze and Schmid, [Product quantization for nearest neighbor search](https://ieeexplore.ieee.org/document/5432202)
  (TPAMI 2011): the inverted-file (IVF) index.
- Cormack, Clarke and Büttcher, [Reciprocal rank fusion outperforms Condorcet and individual rank learning
  methods](https://dl.acm.org/doi/10.1145/1571941.1572114) (SIGIR 2009).
- Qdrant docs: [indexing and filterable HNSW](https://qdrant.tech/documentation/concepts/indexing/),
  [optimizer and indexing threshold](https://qdrant.tech/documentation/concepts/optimizer/),
  [search and exact search](https://qdrant.tech/documentation/concepts/search/).
- Models: [all-MiniLM-L6-v2](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2),
  [bge-small-en-v1.5](https://huggingface.co/BAAI/bge-small-en-v1.5), run through
  [LangChain4j's in-process ONNX embedding models](https://docs.langchain4j.dev/integrations/embedding-models/in-process).
