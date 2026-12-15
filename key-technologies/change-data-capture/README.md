# Change data capture: when a copy of your data should follow the log

Change data capture (CDC) reads the log a database already writes for crash recovery and replication, and
turns it into a stream of row changes that other systems consume. Here the database is Postgres, the reader
is [Debezium](https://debezium.io/) running in Kafka Connect, and the stream is a Kafka topic per table.

The lesson, in one line: **CDC is the right tool when the consumer wants a copy of the data, and the wrong one
when the consumer wants to know what happened.** Episodes 1–5 build the copies (a search index, a warehouse, a
migrated database) and show why the alternatives lose data. Episodes 6–8 use CDC as a trigger for business
actions and show where that breaks.

## The pipeline

```
 app ──writes──▶ Postgres (shop) ──WAL──▶ replication slot "shop" ──▶ Debezium (in Kafka Connect)
                                                                          │
                                                 shop.public.products, .orders, .outbox_events, ...
                                                                          ▼
                    ┌──────────────────────┬──────────────────────┬───────────────────┐
              search-cdc            warehouse-cdc            row-trigger / outbox   profiles / reservations
           (Elasticsearch)        (target: warehouse)       (email queue)          (Redis, timers)
```

- The application only writes to Postgres. It never produces to Kafka and does not know who is listening.
- `ShopConnector` registers the `shop` connector through Kafka Connect's REST API at startup.
- Each consumer is its own Kafka consumer group, so adding one changes no application code. Episode 4's
  warehouse is that second consumer.
- A change event (JSON, schemas off) looks like this:
  ```json
  {"op": "u",
   "before": {"id": 7, "price": "9.99", "version": 1, ...},
   "after":  {"id": 7, "price": "12.00", "version": 2, ...},
   "source": {"lsn": 29413880, "txId": 757, "table": "products", "snapshot": "false", ...}}
  ```
  - `op` is `c`, `u`, `d`, or `r` (a row read by a snapshot).
  - `lsn` is where the change sits in the write-ahead log.
  - A delete is followed by a tombstone (null value), so log compaction can drop the key.

## Episode roadmap

| # | Episode | Strategies (❌ = broken on purpose) | What it shows | Status |
|---|---|---|---|---|
| 1 | Dual write | `dual-write` ❌ | Commit to Postgres, then index into Elasticsearch. A crash in between leaves the search copy at v1 (9.99) while Postgres says v2 (12.00), until something touches that product again | ✅ |
| 2 | Polling | `poll-updated-at` ❌ | Poll `WHERE updated_at > :watermark`. A deleted row has no `updated_at` to find, so its document stays searchable. A transaction that stamps `now()` (its *start* time) but commits after a poll has moved the watermark past it is never seen. Every poll queries the table, changes or not | ✅ |
| 3 | CDC | `cdc` | Debezium reads every committed change from the WAL (deletes and late commits included), in commit order. Each write carries the row version as an Elasticsearch **external** version, so a replay gets 409. Delete the index, send one signal row, and Debezium re-reads the table (an incremental snapshot) while writes continue | ✅ |
| 4 | Warehouse copy | `batch-copy` ❌, `cdc-history` | The nightly batch even diffs to find deletes, but sees only each product's state at run time: a price that changed three times overnight shows one change. Each run reads every row of the table to load one change (220 when the test class runs alone; `pg_stat_user_tables`). The CDC consumer records every version and every delete, and reads nothing from `products` | ✅ |
| 5 | Zero-downtime migration | `copy-then-stream` ❌, `stream-first` | Copy, then stream "from now": writes landing between the copy and the slot's creation exist in neither half (7 rows differ when the test class runs alone). Stream first: Debezium creates the slot, snapshots the table at the slot's position, then streams. Debezium's JDBC sink writes into `shop_v2`. Zero lines of migration code in the app | ✅ |
| 6 | Shipping email | `row-trigger` ❌, `row-dedup` ❌, `outbox` | Emailing on "status became SHIPPED" fires for a data repair, and fires twice on a redelivery. Deduplicating by LSN stops the redelivery but not the repair, which is a different write at a different log position. An `OrderShipped` outbox row, written in the shipping transaction and deduplicated by `event_id`, is the event; CDC only carries it | ✅ |
| 7 | Cache invalidation | `cdc-invalidate` ❌, `write-invalidate`, `ttl` ⚖️ | CDC deletes the Redis key eventually: the user who just renamed themselves reads the old name. The writer already has the id, so it deletes the key itself. `ttl` (5 s): no invalidation, bounded staleness, read-your-writes given up | ✅ |
| 8 | Delayed cleanup | `cdc-timer` ❌, `durable-job` | A consumer that sees the reservation INSERT and starts an in-memory timer forgets it on restart (Kafka already committed the offset): the stock stays held. Write the job down instead (`expiry_jobs`, same transaction) and run it with `FOR UPDATE SKIP LOCKED` | ✅ |

### Episode 1: the dual write, step by step

| Step | Postgres | Elasticsearch |
|---|---|---|
| reprice Dune to 12.00 | `UPDATE ... version = 2` **committed** | still v1, 9.99 |
| process dies (test seam `SyncHook`) | v2, 12.00 | v1, 9.99 |
| restart; nothing writes Dune again | v2, 12.00 | **v1, 9.99, for good** |

### Episode 2: the late commit

| Time | T1 (reprice Dune) | T2 (reprice Emma) | Poller |
|---|---|---|---|
| t1 | `BEGIN; UPDATE ... updated_at = now()` → t1, still open | | |
| t2 | | `UPDATE ... updated_at = now()` → t2; `COMMIT` | |
| t3 | | | sees Emma (t2), watermark := t2 |
| t4 | `COMMIT` (Dune's `updated_at` is t1 < t2) | | |
| t5 | | | `WHERE updated_at > t2`: Dune is never found |

`now()` is the transaction's start time ([Postgres docs](https://www.postgresql.org/docs/18/functions-datetime.html#FUNCTIONS-DATETIME-CURRENT)).
The WAL holds T1's change at the position where it committed, so CDC sees it in commit order.

## Contracts

| Contract | Asserts | Strategies |
|---|---|---|
| `IndexSyncContract` | After creates, reprices, a delete, a crash between the writes, and a transaction that commits late: within 20 s every row has a document with the same name, price and version, and a deleted row has none | dual-write ❌, poll-updated-at ❌, cdc |
| `CdcIndexerTest` (extra) | The document's `_version` equals the row's version. Rewinding the consumer group to offset 0 and replaying every change leaves the copy unchanged. While the connector is paused, the slot's `confirmed_flush_lsn` stays before the change (Postgres keeps that WAL) and moves past it after resume. A rebuild (empty index + incremental snapshot) during concurrent reprices and deletes converges | cdc |
| `WarehouseContract` | `product_history` holds every committed version plus a delete tombstone. Loading 1 changed row reads ≤ 1 row from `products`, per `pg_stat_user_tables` (`seq_tup_read + idx_tup_fetch`) | batch-copy ❌, cdc-history |
| `MigrationContract` | Writes land at each strategy's most exposed moment (copy-then-stream: between backfill and stream; stream-first: while Debezium creates the slot and snapshots) and after the start. Once caught up, `shop_v2` and the source have the same ids and the same md5 of (name, price, version) per row | copy-then-stream ❌, stream-first |
| `ShipmentEmailContract` | Exactly one email per shipped order, also when the consumer dies after queueing it (redelivery). No email for a legacy order whose status a repair normalises. The barrier for each test: after the writes, commit a marker row; wait until Debezium's saved offset reaches it (it publishes in commit order, so everything before is in Kafka); then until the group's committed offset reaches the topic's end offset | row-trigger ❌, row-dedup ❌, outbox |
| `ProfileCacheContract` | A read right after a rename returns the new name; an old name is gone within 15 s | cdc-invalidate ❌, write-invalidate |
| `TtlTest` | States `ttl`'s trade-off: the old name is still served right after the rename, and the new one within one TTL (5 s) | ttl |
| `ReservationExpiryContract` | An expired hold gives its stock back (available returns to 10, one reservation released), also when the process restarts while the hold is running (asserted: still held at the restart). A restart is simulated by dropping in-memory state, which durable-job has none of. One runner per test; `SKIP LOCKED` between runners is not exercised | cdc-timer ❌, durable-job |

`./gradlew :key-technologies:change-data-capture:knownBroken` fails in exactly eight classes: `DualWriteTest`,
`PollUpdatedAtTest`, `BatchCopyTest`, `CopyThenStreamTest`, `RowTriggerTest`, `RowDedupTest`,
`CdcInvalidateTest` and `CdcTimerTest`.

### Test-only seams

These are interfaces in `src/main`, implemented only by the test bean `Faults`:

| Seam | Used by | What the test does with it |
|---|---|---|
| `SyncHook.beforeIndex` | eps 1–3 | throws once: the process dies before Elasticsearch hears of a version |
| `CatalogHook.beforeCommit` | ep 2 | holds a repricing transaction open after its UPDATE, so it commits late |
| `MigrationHook.whileStarting` | ep 5 | runs the application's writes at each strategy's most exposed moment |
| `DeliveryHook.afterHandled` | ep 6 | throws once after the email is queued and before the offset is committed |
| `InvalidationHook.beforeInvalidate` | ep 7 | holds the CDC invalidator before it deletes the key |

## Local image fidelity

| Piece | Local | Managed / production | How the episodes stay honest |
|---|---|---|---|
| Postgres 18 (`postgres:18-alpine`, `wal_level=logical`) | Logical decoding with `pgoutput`, slots and publications, the same as any Postgres 10+ | RDS and Aurora need `rds.logical_replication = 1` ([AWS docs](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/PostgreSQL.Concepts.General.FeatureSupport.LogicalReplication.html)). A replica can host a slot only from Postgres 16 | Nothing depends on a managed-only feature |
| Kafka (`apache/kafka:4.4.0`), 1 broker | No replication; topics RF 1 | RF 3, `min.insync.replicas=2` | The lessons are about ordering and offsets, which one broker shows the same way. Durability is key-technologies/kafka's subject |
| Kafka Connect (`quay.io/debezium/connect:3.7.1.Final`), 1 worker | Distributed mode with one worker: no task failover to another worker | Several workers; a task moves when a worker dies | Restarts are shown with pause/resume and offset rewind, not worker failover |
| Elasticsearch 9.5.6, single node | Replicas 0 | Replicas ≥ 1 | Only versioning and `get` are used; both behave the same |
| Warehouse | A second Postgres database | Snowflake, BigQuery, ... (columnar, loaded with Snowpipe, Kafka connectors, ...) | The claims are about which versions arrive and what the *source* pays, not about warehouse queries |
| Redis 8.12.1 | Single node | Any | Plain GET/SET/DEL/EX |

## Things worth knowing that the episodes turned up

- **`pg_current_wal_lsn()` is not "before my write".** It is the WAL write position, and the next record can
  start exactly there. A test that waited for "Debezium's offset > position before the write" sometimes hung,
  because the change's LSN *was* that position. `pg_current_wal_insert_lsn()` with `>=` is the right barrier
  ([WAL functions](https://www.postgresql.org/docs/18/functions-admin.html#FUNCTIONS-ADMIN-BACKUP)).
- **Debezium confirms a position to the slot only after Kafka Connect flushes offsets.** The default flush is
  every 60 s, and until then Postgres must keep that WAL. Compose and the tests set `OFFSET_FLUSH_INTERVAL_MS=1000`.
- **`poll.interval.ms` was most of the lag.** With Debezium's default of 500 ms, the search copy lagged
  p50 547 ms; with 50 ms, p50 86 ms (Results). `ShopConnector` sets 50.
- **`signal.data.collection` for Postgres is `schema.table`** (`public.debezium_signal`). With
  `db.schema.table` the signal row was streamed but silently ignored.
- **`REPLICA IDENTITY FULL`** on `products` and `orders`. Without it, an update's `before` is null and a
  delete's `before` holds only the key: no old status to compare (episode 6), no version for the delete (episode 3)
  ([ALTER TABLE](https://www.postgresql.org/docs/18/sql-altertable.html#SQL-ALTERTABLE-REPLICA-IDENTITY)).
- **`action.auto_create_index=false`.** During a rebuild, a change applied between "delete index" and "create
  index" would otherwise create the index with guessed mappings. With it off, that write fails, retries and
  lands once the index exists.
- **A failed change is retried forever, never skipped** (`KafkaSetup.retryForever`). Spring Kafka's default
  gives up after 10 attempts. A skipped change is a copy that differs silently; a stuck one shows up as lag.
- **A WAL position taken before a write is not a "published" barrier.** Debezium saves an offset per change, so
  a transaction's first change can be published (and its offset saved) before its last. The tests commit a
  marker row after the writes (`cdc_markers`) and wait for Debezium's offset to reach it.
- **Kafka Connect keeps a deleted connector's offsets.** A new source with the same name finds them and skips its
  snapshot, so every migration run gets a fresh name (`Run.next`).
- **The JDBC sink needs schemas in the messages.** The migration connectors use the JSON converter with
  `schemas.enable=true`; the `shop` connector turns them off for readable payloads.

## Known limits

- `KafkaConnect` calls have no request timeout of their own. If Connect accepts a request and never answers,
  startup waits past `awaitRunning`'s one-minute limit.
- `ReservationExpiryContract` checks that the hold is still running just before `restart()`. The 6 s timer could
  in principle fire in the moment between that check and the restart, and the test would then not exercise a
  pending timer. A test-controlled timer would close the gap.
- A restart is simulated by dropping in-memory state. `durable-job` has none, so its restart test does not restart
  a process; restarting the shared Spring context mid-test is not done.
- `load-tests/change-data-capture/measure.sh` removes every `sync-lag-*` file in its output folder and summarises
  every `*.json` there. Point `OUT` only at a folder the script owns (the default, `results/`, is gitignored).
- An external-version delete leaves a tombstone that Elasticsearch keeps for `index.gc_deletes` (60 s). An
  older version arriving after that would re-create the document.
- The migration copies one table and stops at "caught up". Moving reads and then writes over, and checking
  sequences, is not shown.
- `write-invalidate` still has the classic race: a reader that loaded the old value before the commit can
  put it back after the delete. api-gateway episode 9b shows it and its fix (`generation-fill`).
- `cdc-timer` is not repaired with CDC. Making it work (store the timer, recover it, retry it) is the job
  system the lesson says not to build. episode 8's fix is the job row; long-running-tasks and temporal go further.
- One partition per topic. Keys are primary keys, so per-row order would survive more partitions.

## Run it

```bash
./gradlew :key-technologies:change-data-capture:test          # 19 passing tests (~1.5 min, 6 containers)
./gradlew :key-technologies:change-data-capture:knownBroken   # watch the 8 broken strategies fail
./gradlew :key-technologies:change-data-capture:bootRun       # starts compose project ewsb-change-data-capture
```

Docker must be running. The compose project is `ewsb-change-data-capture`:

| Service | Image | Host port |
|---|---|---|
| postgres (shop, `wal_level=logical`) | `postgres:18-alpine` | 5450 |
| target (warehouse, shop_v2) | `postgres:18-alpine` | 5451 |
| kafka | `apache/kafka:4.4.0` | 9096 |
| connect (Debezium) | `quay.io/debezium/connect:3.7.1.Final` | 8083 |
| elasticsearch | `elasticsearch:9.5.6` | 9201 |
| redis | `redis:8.12.1-alpine` | 6383 |

```bash
docker compose -f key-technologies/change-data-capture/compose.yaml up -d
docker compose -f key-technologies/change-data-capture/compose.yaml down -v
curl -s localhost:8083/connectors/shop/status          # Kafka Connect: connector and task state
curl -s localhost:8083/connectors/shop/offsets         # the WAL position Debezium has saved
psql -h localhost -p 5450 -U shop shop -c "select slot_name, active, confirmed_flush_lsn from pg_replication_slots"
```

### API

| Endpoint | Episode |
|---|---|
| `POST /products?strategy=&name=&price=`, `PUT /products/{id}/price?strategy=&price=`, `DELETE /products/{id}?strategy=` | 1–3 |
| `GET /products/{id}/search-copy?strategy=`: the strategy's Elasticsearch document and `_version` | 1–3 |
| `POST /products/rebuild`: empty `products-cdc` and ask Debezium for an incremental snapshot | 3 |
| `POST /warehouse/load?strategy=`, `GET /warehouse/products/{id}/history?strategy=` | 4 |
| `POST /migration/start?strategy=`, `GET /migration/diff`, `POST /migration/reset?strategy=` | 5 |
| `POST /orders?email=`, `POST /orders/{id}/ship`, `POST /orders/legacy?email=`, `POST /orders/repair`, `GET /orders/{id}/emails?strategy=` | 6 |
| `POST /profiles?name=`, `PUT /profiles/{id}?strategy=&name=`, `GET /profiles/{id}?strategy=` | 7 |
| `PUT /stock/{sku}?available=`, `GET /stock/{sku}`, `POST /reservations?strategy=&sku=&qty=&hold=PT30S`, `POST /reservations/restart?strategy=` | 8 |

Strategies: `dual-write`, `poll-updated-at`, `cdc` · `batch-copy`, `cdc-history` · `copy-then-stream`,
`stream-first` · `row-trigger`, `row-dedup`, `outbox` · `cdc-invalidate`, `write-invalidate`, `ttl` ·
`cdc-timer`, `durable-job`. With `bootRun`, the episode 2 poller and the episode 8 job runner run every second.

## Results

Lag from a price change to the strategy's search copy showing it: k6 `sync-lag.js`, 20 repricings/s for 30 s,
via `load-tests/change-data-capture/measure.sh`. Apple M1 Pro (10 cores, 32 GB), everything in Docker Desktop
on the same machine, 2026-12-10.

| Strategy | Synced | Never synced | Lag p50 | Lag p99 | Reprice request p99 |
|---|---|---|---|---|---|
| `dual-write` | 601 | 0 | 13 ms | 44 ms | 32.7 ms |
| `poll-updated-at` (poll every 1 s) | 601 | 0 | 616 ms | 1,115 ms | 19.1 ms |
| `cdc`, Debezium `poll.interval.ms` = 500 (default) | 601 | 0 | 547 ms | 987 ms | 15.6 ms |
| `cdc`, `poll.interval.ms` = 50 | 601 | 0 | 86 ms | 144 ms | n/a |

How to read it:
- **dual-write** is the fastest, because the request itself writes the index, and it is the slowest request
  (it waits for Elasticsearch). Its failure (episode 1) is not a latency problem.
- In this run no update was lost by any strategy: the k6 load never deletes, never crashes and never commits
  late. The contracts show those cases.
- **Polling's lag** is set by its interval, and it queries `products` once a second, changes or not.
- **CDC's lag** is mostly Debezium's poll interval.

## Used in / links to the pattern modules

- **key-technologies/elasticsearch** episode 9 fixed the same dual write with a polled outbox and
  `version_type=external`. Episode 3 here keeps the external version and replaces the relay with the WAL.
- **engineering-patterns/multi-step-processes** episode 11 runs Debezium *embedded* in the app to relay an
  outbox. Here it runs in Kafka Connect and reads ordinary tables, and episode 6 shows why the outbox is still
  the contract for business events.
- **key-technologies/api-gateway** episode 9b: the evict-then-refill race and its fix, a write generation per
  item (`generation-fill`; episode 7's known limit).
- **engineering-patterns/long-running-tasks** and **key-technologies/temporal**: durable jobs and workflows,
  what episode 8 points to.

## Further reading

- Hello Interview, [Change Data Capture](https://www.hellointerview.com/learn/system-design/deep-dives/change-data-capture)
  (the lesson this module follows; premium content, summarised in our own words).
- PostgreSQL: [logical decoding concepts](https://www.postgresql.org/docs/18/logicaldecoding-explanation.html),
  [replication slots](https://www.postgresql.org/docs/18/warm-standby.html#STREAMING-REPLICATION-SLOTS),
  [`pg_stat_user_tables`](https://www.postgresql.org/docs/18/monitoring-stats.html#MONITORING-PG-STAT-ALL-TABLES-VIEW).
- Debezium: [PostgreSQL connector](https://debezium.io/documentation/reference/stable/connectors/postgresql.html)
  (snapshot modes, `poll.interval.ms`), [signals and incremental snapshots](https://debezium.io/documentation/reference/stable/configuration/signalling.html),
  [JDBC sink connector](https://debezium.io/documentation/reference/stable/connectors/jdbc.html).
- Andreas Andreakis and Ioannis Papapanagiotou, [DBLog: A Watermark Based Change-Data-Capture Framework](https://arxiv.org/abs/2010.12597)
  (the algorithm behind incremental snapshots).
- Apache Kafka: [Kafka Connect REST API](https://kafka.apache.org/documentation/#connect_rest), including
  `GET /connectors/{name}/offsets` ([KIP-875](https://cwiki.apache.org/confluence/display/KAFKA/KIP-875%3A+First-class+offsets+support+in+Kafka+Connect)).
- Elasticsearch: [index API, versioning](https://www.elastic.co/docs/api/doc/elasticsearch/operation/operation-index)
  (`version_type=external`).
