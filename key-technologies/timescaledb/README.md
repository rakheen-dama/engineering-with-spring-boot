# TimescaleDB: what a time-series database really does

A time-series database stores measurements stamped with a time (CPU usage, request latency, sensor readings)
and answers questions over time ranges: the last hour per minute, the last month per hour. It is built for a
workload that writes almost only new rows, reads ranges rather than single rows, and stops caring about the
details of old data, so it can lay data out by time, compress it, roll it up and throw it away in whole pieces.

TimescaleDB does this inside PostgreSQL, as an extension. Each episode takes one building block of a
time-series database, shows the natural way to misuse it (❌, a test tagged `known-broken`), and then the way to
use it well. The proof is always what TimescaleDB and Postgres report themselves:
- `EXPLAIN (ANALYZE, BUFFERS)`: which chunks were read, how many rows a `ColumnarScan` decompressed, and how many
  batches (rows of a compressed chunk) it opened;
- `hypertable_size`, `show_chunks` and `timescaledb_information.chunks`;
- `_timescaledb_catalog.compression_chunk_size`: rows in and batches out of each columnstore conversion;
- WAL positions (`pg_current_wal_insert_lsn`);
- and the answers themselves, recomputed from the data generator.

## From the lesson to TimescaleDB

The lesson explains a generic engine (InfluxDB-style: an LSM tree with tags, fields and an in-memory tag index).
TimescaleDB has the same building blocks under other names, and a few that work differently:

| Building block | In TimescaleDB | Episode |
|---|---|---|
| Measurement, tags, fields, series | A hypertable; tag columns are what `segmentby` and indexes use; a series is one segment's run of rows | 1, 3 |
| Partitioning by time | Chunks: one table per `chunk_interval`, pruned by the planner (chunk exclusion) | 1 |
| Append-only writes, flushed to immutable compressed files | New rows go to an ordinary rowstore chunk; a policy later converts old chunks to the columnstore (batches of up to 1,000 rows of one segment, each column compressed) | 2 |
| Delta-of-delta timestamps, XOR floats (Gorilla) | The columnstore's own algorithms: XOR for floats; since 2.32 integers and timestamps use the Adaptive Integer Compressor, which picks the cheapest of six encodings per block (delta-of-delta only with `timescaledb.enable_aic_compression` off) ([compression methods](https://www.tigerdata.com/docs/use-timescale/latest/hypercore/compression-methods)) | 2 |
| Cardinality | The number of segments: a unique `segmentby` makes one-row batches | 3 |
| Block metadata, bloom filters | Per-batch first/last values of the `orderby` columns, and optional `bloom(...)` sparse indexes | 4 |
| Downsampling, rollups | Continuous aggregates, incrementally refreshed, real-time or materialized-only, stackable | 5, 6 |
| Retention by dropping partitions | `drop_chunks` / `add_retention_policy` | 7, 8 |
| LSM compaction, in-memory tag index | **Not how TimescaleDB works**: no LSM, no in-memory inverted index. Tag lookups are B-tree indexes and segments. The episodes don't pretend otherwise. | - |

## The data model

One synthetic fleet of hosts, built up episode by episode (`src/main/resources/db/migration`). Every value comes
from SQL functions in `V1__fleet.sql`: `fleet_usage(t, host)` is a six-hour wave per host, rounded to 0.1, and
`fleet_reports(t, host)` makes an overloaded agent back off (at 70 % or more it reports every 30 s instead of every
10 s). The tests recompute every expected answer from the same functions, without reading any table.

| Table | What it holds | Episode |
|---|---|---|
| `cpu_plain`, `cpu` | The `cpu` measurement (`time`, `host` the tag, `usage` the field): a plain table and a hypertable of one-day chunks | 1 |
| `cpu_rowstore`, `cpu_columnstore` | The same; the second has the columnstore on (`segmentby host`, `orderby time DESC`) | 2 |
| `requests_by_request`, `requests_by_host`, `requests_bloom` | The `requests` measurement: every request has a unique `request_id`. Segmented by request id, by host, and by host with `bloom(request_id)` | 3, 4 |
| `cpu_dash` + `cpu_dash_1m`, `cpu_dash_1h_avg`, `cpu_dash_1h` | Backing-off agents, rolled up per minute (min, max, sum, count, avg) and per hour two ways | 5 |
| `cpu_live` + `cpu_live_1m_materialized`, `cpu_live_1m_realtime` | The same per-minute rollup, materialized-only and real-time | 6 |
| `cpu_delete`, `cpu_month_chunks`, `cpu_drop` | Fourteen days to keep seven of: one-day chunks, 30-day chunks, one-day chunks | 7 |
| `cpu_tier` + `cpu_tier_1h` | Raw samples kept seven days, hourly rollups kept for good | 8 |
| `mon_single`; `mon_raw` + `mon_1m`, `mon_1h` | The capstone: one tier, or raw + per-minute + hourly tiers | 9 |

Tests load fixed days from `Fleet.START` (2026-01-08, midnight UTC), so chunk boundaries and answers never move.

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Data model and time partitioning | `plain-table`, `hypertable` | Both give the same per-host averages; the lesson's advice is to stretch plain Postgres first. The hypertable has one chunk per day, and a one-hour query reads only that day's chunk: 2,880 rows (8 hosts × 360 samples), nothing else. | ✅ |
| 2 | Rowstore → columnstore | `rowstore` ❌, `columnstore` | Three days of 8 hosts every 10 s (207,360 samples). As rows with two indexes: **126.7 bytes per sample** on disk. Converted to the columnstore: **6.8 bytes**, below the 16 raw bytes of a timestamp and a double. Steady 10 s timestamps cost **0.025 bytes** a sample (every step the same, which 2.32's Adaptive Integer Compressor stores in almost nothing); the usage values 3.98 bytes (Gorilla XOR). | ✅ |
| 3 | Cardinality | `segment-by-request` ❌, `segment-by-host` | A unique request id as the segment is the lesson's "user id as a tag". Every batch holds **1 row** (103,680 batches), and "compressing" makes the table **3.2× bigger**: 11.9 MB as rows, 37.5 MB as columns. Segmented by host: 960 rows a batch, 4.1 MB. | ✅ |
| 4 | Skipping blocks: min/max and bloom | `no-bloom` ❌, `bloom` | Finding one request in a day: without a bloom filter every batch in the day is decompressed, **54 batches, 51,840 rows**, to return 1. With `bloom(request_id)`: **1 batch**, 1,000 rows; the filter cost 5 % more disk. A one-hour query on one host opens at most 2 batches, from their first/last timestamps alone. | ✅ |
| 5 | Downsampling with continuous aggregates | `raw-scan` ❌, `avg-of-avgs` ❌, `rollup` | The 3-day hourly chart (576 points). `raw-scan` reads **171,468 samples**. `avg-of-avgs` reads one row a point but averages the minutes' averages: busy minutes held 2 samples and quiet ones 6, so **192 of 576 points are wrong**, all too high, by up to 2.97 points of CPU (host-06: 71.74 charted, 68.77 real). `rollup` keeps sums and counts: 576 rows read, every point exact. | ✅ |
| 6 | Freshness: real-time aggregates | `materialized-only` ❌, `real-time` | Two hours rolled up, then 10 more minutes arrive. Materialized-only (the default since 2.13) misses **80 of 320 points**, the 10 newest minutes. Real-time is the materialized buckets UNION ALL the raw rows past the watermark: all 320 points, and only those 480 raw rows are read. | ✅ |
| 7 | Retention | `delete-rows` ❌, `oversized-chunks` ❌, `drop-chunks` | Fourteen days, keep seven. `DELETE` writes **4.5 MB of WAL** and the table stays at 11.9 MB. With 30-day chunks, `drop_chunks` finds **nothing** to drop: all fourteen days share one chunk, and **80,640** expired samples stay. One-day chunks dropped whole: **32 kB of WAL**, 11.9 → 6.0 MB. | ✅ |
| 8 | Rollups outlive their raw data | `refresh-all` ❌, `refresh-recent` | Fourteen days rolled up hourly, the first week's raw chunks dropped, a fifteenth day arrives, the refresh runs. Refreshing the whole range recomputes the expired week from no rows: **1,344 of 2,880 hourly points deleted**. Refreshing only where raw data still exists keeps all fifteen days and adds the new one. | ✅ |
| 9 | **Capstone:** the lesson's monitoring system | `single-tier` ❌, `tiered` | 30 days of 4 hosts every 10 s, with the jobs replayed at the end of every day. "Keep 10 s samples for a year" taken literally charts a month from **877,560 samples** to draw 2,880 points. Negotiated into tiers (raw 2 days → minutes 14 days → hours for good): 2,880 rows, every point exact, raw kept 2 days. | ✅ |

## Contracts

| Contract | Rules (asserted on what TimescaleDB and Postgres report) | Strategies |
|---|---|---|
| `MetricsContractTest` | Per-host averages equal the generator's, to 1e-9; a batch written through the ingest path reads back. | plain-table, hypertable |
| `ChunksTest` | Three days make three chunks; a one-hour query's plan reads exactly one chunk and 8 × 360 rows. | - |
| `CompressionContractTest` | Bytes on disk (`hypertable_size`) per sample < 16, the raw size of a timestamp and a double. Sealed samples read back the same averages. | rowstore ❌, columnstore |
| `ColumnBytesTest` | In the compressed chunk, timestamps cost < 1 byte a sample and values < 8 (`pg_column_size`). | - |
| `CardinalityContractTest` | ≥ 100 rows per batch (`numrows_post_compression`); the columnstore is smaller than the rows it replaced. | segment-by-request ❌, segment-by-host |
| `LookupContractTest` | Finds the one request; decompresses ≤ 3 batches (the one holding it, plus bloom false positives). | no-bloom ❌, bloom |
| `MinMaxPruningTest` | One host's hour opens ≤ 2 batches and looks at ≤ 2,000 samples. | - |
| `DashboardContractTest` | Every hourly point equals its raw average to 1e-9; 0 raw samples read; ≤ 1 row read per point. | raw-scan ❌, avg-of-avgs ❌, rollup |
| `FreshnessContractTest` | Every minute up to the newest is charted and exact; raw rows read ≤ the 480 not yet rolled up. | materialized-only ❌, real-time |
| `RetentionContractTest` | The kept week is whole and ≤ one day's samples older than the cut-off remain; < 256 kB of WAL; at least half the bytes freed. | delete-rows ❌, oversized-chunks ❌, drop-chunks |
| `RollupRefreshContractTest` | After raw expiry and a refresh, every hourly point of all fifteen days is charted and exact. | refresh-all ❌, refresh-recent |
| `MonitoringContractTest` | The month's hourly chart and the last hour's per-minute chart are exact; the month's chart reads ≤ 1 row per point. `TieredTest` also checks raw samples are kept 2 days and per-minute rollups exactly 14. | single-tier ❌, tiered |
| `HeldPoliciesTest` | While a replay holds the tiered policies, all five are unscheduled; afterwards, even when the replay fails, all five are scheduled again. | - |
| `TimescaledbApplicationTests` | TimescaleDB 2.32.2 on PG 18, Community Edition, telemetry off, and no policy job touches the test data. | - |

`./gradlew :key-technologies:timescaledb:knownBroken` fails in exactly these 10 classes:
`RowstoreChunksTest`, `SegmentByRequestTest`, `NoBloomTest`, `RawScanTest`, `AvgOfAvgsTest`,
`MaterializedOnlyTest`, `DeleteRowsTest`, `OversizedChunksTest`, `RefreshAllTest` and `SingleTierTest`.

Several of their tests pass on purpose. `raw-scan`, `no-bloom` and `single-tier` give the right answer at the wrong
cost; `avg-of-avgs` and `materialized-only` are cheap and wrong; `delete-rows` does keep exactly the right week.

## Local image fidelity

The image is the real engine, not an emulator: `timescale/timescaledb:2.32.2-pg18`, the Community Edition built
by the TimescaleDB project (multi-arch, arm64 and amd64), the same tag in compose and Testcontainers.

| Feature | Locally | Tiger Cloud (managed) | How the episode stays honest |
|---|---|---|---|
| Hypertables, columnstore, continuous aggregates, bloom sparse indexes, retention | Community Edition, under the [Timescale License](https://github.com/timescale/timescaledb/blob/main/tsl/LICENSE-TIMESCALE). The `-oss` (Apache 2) tags have none of the columnstore or continuous aggregates ([editions](https://docs.tigerdata.com/about/latest/timescaledb-editions/)) | Same engine | `TimescaledbApplicationTests` checks `timescaledb.license = timescale` |
| Background jobs (policies) | The same job scheduler runs them on a wall-clock schedule ([add_columnstore_policy](https://docs.tigerdata.com/api/latest/hypercore/add_columnstore_policy/)) | Same | Tests call the procedures a policy's job calls (`convert_to_columnstore`, `refresh_continuous_aggregate`, `drop_chunks`) with fixed times; `bootRun` registers the capstone's real policies |
| Automatic columnstore policy | Since 2.23, `CREATE TABLE ... WITH (tsdb.hypertable)` with the columnstore on also creates a columnstore policy ([changelog, #8588](https://github.com/timescale/timescaledb/pull/8588)); here it compresses after one chunk interval | Same | The migrations remove it, or it would convert the tests' January data in mid-test. `TimescaledbApplicationTests` checks no policy job is left |
| Tiered storage to S3 | Not in the self-hosted build | [Data tiering](https://docs.tigerdata.com/use-timescale/latest/data-tiering/) moves old chunks to object storage | Not demoed: episode 9's tiers are resolutions, not storage classes |
| Replicas, HA, multi-node | One server. Multi-node was removed in 2.14 ([changelog, 2.14.0](https://github.com/timescale/timescaledb/blob/main/CHANGELOG.md)) | Managed replicas and HA | The lesson only partitions by time; no episode depends on more than one node |
| Storage speed | Docker Desktop on macOS, through a VM | Cloud disks | Contracts count bytes, rows, batches and WAL, never time |
| Autovacuum | Off in the tests' container (`-c autovacuum=off`); on in compose, as in production | On | Episode 7 counts the whole server's WAL around a retention run. Autovacuum on any table an earlier test loaded would land in that count (PG 18's initdb turns data checksums on, [release notes](https://www.postgresql.org/docs/18/release-18.html), so even hint bits are logged as full pages). |

## Things worth knowing that the episodes turned up

- **New hypertables compress themselves (since 2.23).** `CREATE TABLE ... WITH (tsdb.hypertable)` turns the
  columnstore on and schedules a columnstore policy (`compress_after` = the chunk interval). Turn it off with
  `tsdb.enable_columnstore = false`, or remove the policy, wherever you want to control conversion yourself.
- **A refresh deletes what it can't recompute.** `refresh_continuous_aggregate` recomputes its window from the raw
  rows below; buckets whose raw rows were dropped are recomputed as empty and removed. Keep a refresh policy's
  `start_offset` within the raw retention (episode 8). The docs say so on
  [data retention with continuous aggregates](https://docs.tigerdata.com/use-timescale/latest/data-retention/data-retention-with-continuous-aggregates/).
- **Retention is as coarse as the chunk.** `drop_chunks` only drops a chunk whose whole range is older than the
  cut-off. Size chunks for retention as well as for memory (episode 7).
- **A continuous aggregate's chunks are 10× its source's.** The capstone's per-minute tier, over one-day raw chunks,
  got 10-day chunks, so its 14-day retention kept up to 24 days. An independent review caught it.
  `set_chunk_time_interval('mon_1m', INTERVAL '1 day')` (`V7__rollup_chunks.sql`) fixes it, and
  `TieredTest.perMinuteRollupsAreKeptFourteenDays` now fails without it.
- **A rollup must keep what can be combined again.** Sums and counts roll up into hours exactly; averages don't
  (episode 5). The lesson's min/max/sum/count is the right set.
- **"Compression" can make a table bigger.** A unique `segmentby` gives one-row batches, each carrying its own
  metadata and compressed-array headers: 3.2× the rowstore (episode 3).
- **`refresh_continuous_aggregate` can't run in a transaction**; creating an aggregate `WITH NO DATA` can, so
  Flyway creates them and the app refreshes them.
- **`convert_to_columnstore` is a procedure** (`CALL`), and in 2.32 a chunk's compressed twin is the table
  `_timescaledb_internal.<chunk>_compressed`. Older catalog columns (`chunk.compressed_chunk_id`) are gone.
- **An empty answer equals an empty answer.** An early contract compared two maps that were never filled (a
  two-argument lambda made JdbcClient build a row mapper that never ran) and passed. Every comparison now asserts
  the expected answer is non-empty first.

## Known limits

- Episode 9 replays a month day by day, with the jobs run at each day's end. It shows what the policies do, not
  how the scheduler times them; the late-data window is the refresh's 2 days.
- Under `bootRun` a replay holds the strategy's scheduled policies (`Jobs.held`: `alter_job(..., scheduled =>
  false)`, then back), so a wall-clock refresh or retention run can't act on the tables halfway through. A job
  already running when the replay starts finishes its run first.
- A late sample stamped more than 2 days back never reaches a rollup: every refresh covers only the last 2 days.
  When it leaves the raw tier depends on its chunk. Retention drops a one-day chunk only once all of it is older
  than the cut-off, and the policy runs once a day, so a sample can sit in the raw tier for up to about a day longer.
- Charts expect bucket-aligned ranges (whole hours, or whole minutes). A rollup stores whole buckets, so a range
  starting at 00:30 gets the 01:00 bucket and drops the 00:00 one, while a raw query aggregates both partial hours.
  The episodes and k6 only ask for aligned ranges.
- The retention demo (`POST /retention`) reloads and measures one table; two requests at once can disturb each
  other's numbers.
- Samples inserted into a chunk already in the columnstore are not covered; they land uncompressed in that chunk
  until it is converted again.
- `PUT /monitoring/reset` and `/dashboard/reset` replay or reload from scratch; don't call them while k6 runs.
- Top-K across hosts (which the lesson calls a weak spot of time-series databases) isn't an episode.
- Under `bootRun` the capstone's policies run against the wall clock, so `mon_raw` keeps only the last two to three
  days of whatever k6 or a reset wrote (two days, rounded out to whole one-day chunks, checked once a day).

## Run it

```bash
./gradlew :key-technologies:timescaledb:test          # every passing contract (Testcontainers)
./gradlew :key-technologies:timescaledb:knownBroken   # watch the ten misuses fail
./gradlew :key-technologies:timescaledb:bootRun       # starts this module's compose project, then the app on :8080
```

Infrastructure is this module's own compose project, `ewsb-timescaledb`:

```bash
docker compose -f key-technologies/timescaledb/compose.yaml up -d
docker compose -f key-technologies/timescaledb/compose.yaml down -v
```

| Service | Image | Host port |
|---|---|---|
| `timescaledb` | `timescale/timescaledb:2.32.2-pg18`, database/user/password `metrics`, telemetry off | 5449 (5432 is the root compose's; 5442-5444 and 5446-5448 belong to the other key-technology modules) |

A few requests (`?strategy=` picks the bean; reads have a `/plan` twin that returns what EXPLAIN ANALYZE read):

```bash
curl -XPUT localhost:8080/cpu/reset
curl 'localhost:8080/cpu/averages/plan?strategy=hypertable&from=2026-01-09T10:00:00Z&to=2026-01-09T11:00:00Z'
curl -XPUT 'localhost:8080/storage/reset?strategy=columnstore'          # bytes per sample
curl -XPUT localhost:8080/requests/reset
curl 'localhost:8080/requests/layout?strategy=segment-by-request'       # rows per batch
ID=$(curl -s 'localhost:8080/requests/id?host=3&at=2026-01-09T05:00:00Z')
curl "localhost:8080/requests/$ID/plan?strategy=no-bloom&from=2026-01-09T00:00:00Z&to=2026-01-10T00:00:00Z"
curl -XPUT localhost:8080/dashboard/reset
curl 'localhost:8080/dashboard/hourly?strategy=avg-of-avgs&from=2026-01-08T00:00:00Z&to=2026-01-08T02:00:00Z'
curl -XPUT localhost:8080/live/reset && curl -XPOST 'localhost:8080/live/samples?minutes=10'
curl 'localhost:8080/live/minutes?strategy=materialized-only&from=2026-01-08T01:55:00Z&to=2026-01-08T02:10:00Z'
curl -XPOST 'localhost:8080/retention?strategy=oversized-chunks'        # WAL bytes, sizes, chunks left
curl -XPOST 'localhost:8080/tiering?strategy=refresh-all'               # raw rows and hourly rows left
curl -XPUT 'localhost:8080/monitoring/reset?strategy=tiered&days=30'    # a month up to today, about a minute
curl 'localhost:8080/monitoring/footprint?strategy=tiered'
```

| Endpoint | Episode |
|---|---|
| `PUT /cpu/reset`, `POST /cpu/samples?strategy=`, `GET /cpu/averages[/plan]?strategy=&from=&to=` | 1 |
| `PUT /storage/reset?strategy=`, `GET /storage/footprint?strategy=` | 2 |
| `PUT /requests/reset`, `GET /requests/layout?strategy=`, `GET /requests/id?host=&at=`, `GET /requests/{id}[/plan]?strategy=&from=&to=` | 3, 4 |
| `PUT /dashboard/reset`, `GET /dashboard/hourly[/plan]?strategy=&from=&to=` | 5 |
| `PUT /live/reset`, `POST /live/samples?minutes=`, `GET /live/minutes[/plan]?strategy=&from=&to=` | 6 |
| `POST /retention?strategy=` | 7 |
| `POST /tiering?strategy=` | 8 |
| `PUT /monitoring/reset?strategy=&days=`, `POST /monitoring/samples?strategy=`, `GET /monitoring/chart[/plan]?strategy=&from=&to=`, `GET /monitoring/footprint?strategy=` | 9 |

## Results

The k6 scripts are in [`load-tests/timescaledb`](../../load-tests/timescaledb):
- `charts.js`, with `CHART=hourly` (episode 5) or `CHART=month` (episode 9);
- `lookups.js` for episode 4;
- `ingest.js` for episode 9's write path: by default 100 batches/s of 500 samples, the lesson's 50,000 samples a second,
  over its 500,000 series (100,000 servers × 5 metrics, each reporting every 10 s).

`measure.sh` runs each strategy and prints throughput, p50/p99, failed checks, and the capstone's bytes per tier.

Measured 2026-12-10 with `measure.sh` (30 s per strategy) against `bootRun` and the compose project, on an Apple
M1 Pro (10 cores, 32 GB), macOS 26.5.2, Docker Desktop 28.5.1 with 10 CPUs and 12.7 GB, JDK 25.0.1, k6 2.4.0.
App, TimescaleDB and k6 share the one machine. Each strategy ran once, so p99 gaps of a few tens of milliseconds
are noise. Served/s is the requests k6 completed divided by the 30 s it sent them in. (k6's own req/s also counts
the setup, and the month's setup replays 30 days.) Dropped is what k6 couldn't start because every virtual user was
still waiting.

| Run | Load | served/s | dropped | p50 ms | p99 ms | What it shows |
|---|---|---|---|---|---|---|
| hourly `raw-scan` ❌ | 50 charts/s, 3 days × 8 hosts | 50.0 | 0 | 32.5 | 60.9 | every chart aggregates 171,468 samples |
| hourly `avg-of-avgs` ❌ | same | 50.0 | 0 | 7.9 | 21.4 | as fast as the rollup, and a third of its points wrong |
| hourly `rollup` | same | 50.0 | 0 | 8.2 | 22.2 | 4× faster than raw at the median, every point exact |
| lookup `no-bloom` ❌ | 100 lookups/s, random request id | 99.0 | 32 | 5.0 | **840.7** | 54 batches decompressed per lookup; at the tail requests queue |
| lookup `bloom` | same | 100.0 | 0 | 4.8 | 33.5 | one batch per lookup; the median is the same, the tail is 25× shorter |
| month `single-tier` ❌ | 50 charts/s, 30 days × 4 hosts | **39.2** | **323** | **6,860** | **13,291** | 877,560 samples per chart: it can't keep up, and requests queue for seconds |
| month `tiered` | same | 50.0 | 0 | 13.4 | 49.2 | 2,880 rows per chart |
| ingest `tiered` | 100 batches/s × 500 samples, 500,000 series | 100.0 | 0 | 9.7 | 33.2 | the lesson's 50,000 samples a second, sustained, every batch stored (1.5 million samples, all 500,000 series) |

The ingest row was measured again on its own after `ingest.js` moved from a new host name per sample slot to the
lesson's bounded 500,000 series; with the per-minute refresh policy rolling those series up every minute, the
median rose from 5.9 to 9.7 ms.

Bytes on disk (`/monitoring/footprint`, `hypertable_size`) after replaying 30 and 90 days, each on a freshly created
database, with `mon_1m` in one-day chunks (`V7__rollup_chunks.sql`):

| Strategy | Days | Raw | Per-minute | Hourly | Total |
|---|---|---|---|---|---|
| `single-tier` | 30 | 9.7 MB (all 30 days, columnstore) | - | - | **9.7 MB** |
| `tiered` | 30 | 2.6 MB (2 days) | 12.6 MB (14 days, 80,640 rows) | 0.7 MB (30 days) | **15.9 MB** |
| `single-tier` | 90 | 24.9 MB (all 90 days) | - | - | **24.9 MB** |
| `tiered` | 90 | 2.6 MB (2 days) | 12.7 MB (14 days, 80,640 rows) | 2.0 MB (90 days, 8,640 rows) | **17.3 MB** |

What the numbers say, beyond the contracts:

- **Tiers buy reads, not disk, at first.** After 30 days the tiered layout is *bigger*; after 90 it is 31 % smaller.
  A compressed raw sample costs about 11 bytes here (4 hosts, and backing-off agents make the timestamps irregular;
  episode 2's steady 8-host fleet got 6.8), while a rollup row (bucket, host, min, max, sum, count, plus its index)
  is a plain heap row of about 160 bytes, and 14 days of per-minute rows add up. Between the two replays the single
  tier grew 0.25 MB a day and the tiered layout 0.02 MB (the hourly rows): from then on, only the hourly tier grows.
  What tiers win at once is the read: 13 ms against 7 s. Converting the rollups' own chunks to the columnstore would
  shrink them too; this module doesn't.
- **Measure rollups on a fresh database.** A 90-day replay over a database that had already replayed the same
  recent dates measured the same 14 days of per-minute rows at 16.6 MB, against 12.7 MB fresh. Most likely it reused
  chunks holding space from the earlier run's rows; this was not investigated further.
- **The broken lookups look fine at the median.** `no-bloom` decompresses 54 batches in about the same time as
  `bloom` opens one, while the data is hot in memory. The cost shows in the tail, once lookups queue behind each
  other.
- **A month from raw samples can't be served at dashboard rates.** Each `single-tier` chart aggregates 877,560
  samples, and at 50 a second the requests pile up: the median request took 6.9 s and k6 dropped 323 it couldn't
  start. (That is request latency under load; CPU time wasn't measured.) That is the requirement negotiation in
  the lesson, measured.

## Used in / links to the pattern modules

- **postgres**: episode 1 is its episode 8 (partitioning and retention), with the partitions made and dropped
  for you; episode 7's WAL accounting is that episode's contract.
- **scaling-reads**: episodes 5 and 9 are its denormalization, kept up to date by the database: a rollup is a
  precomputed read. Episode 6's materialized-only view is its stale denormalized copy.
- **scaling-writes**: episode 9's ingest path batches a whole request into one `INSERT ... SELECT unnest(...)`,
  its batching episode in one statement; episode 7's retention by `drop_chunks` is its WAL-cost lesson again.
- **flink**: episode 5's per-minute and hourly rollups are its tumbling windows, computed in the database instead
  of in a stream processor; episode 6's watermark is a different watermark (the end of the last refresh, not event
  time).
- **real-time-updates**: episode 6 is what a live dashboard polls.

## Further reading

- [Hello Interview: time-series databases deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/time-series-databases)
  — the lesson this module was planned from (study material; nothing here is copied from it).
- Pelkonen et al., [Gorilla: A Fast, Scalable, In-Memory Time Series Database](https://www.vldb.org/pvldb/vol8/p1816-teller.pdf)
  (VLDB 2015): delta-of-delta timestamps and XOR-encoded floats.
- TimescaleDB docs: [hypertables](https://docs.tigerdata.com/use-timescale/latest/hypertables/),
  [hypercore (rowstore and columnstore)](https://docs.tigerdata.com/use-timescale/latest/hypercore/),
  [compression methods](https://docs.tigerdata.com/use-timescale/latest/hypercore/compression-methods/),
  [real-time aggregates](https://docs.tigerdata.com/use-timescale/latest/continuous-aggregates/real-time-aggregates/),
  [hierarchical continuous aggregates](https://docs.tigerdata.com/use-timescale/latest/continuous-aggregates/hierarchical-continuous-aggregates/),
  [data retention with continuous aggregates](https://docs.tigerdata.com/use-timescale/latest/data-retention/data-retention-with-continuous-aggregates/).
- [Time-series compression algorithms, explained](https://www.tigerdata.com/blog/time-series-compression-algorithms-explained)
  (TigerData blog).
