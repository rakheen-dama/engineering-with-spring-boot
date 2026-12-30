# Engineering with Spring Boot

Runnable, tested implementations of system-design patterns, built with
**Spring Boot 4** and **Java 25**.

Every module follows the same arc:

1. Describe a real problem.
2. Build the naive version that looks correct.
3. **Prove it breaks** with a concurrency test and a load test.
4. Fix it several ways, and measure each one.

## Modules

| Area | Module | Status |
|---|---|---|
| Engineering patterns | [Contention: ticket booking](engineering-patterns/contention) | 🧪 9 episodes written, not yet run |
| Engineering patterns | [Scaling reads](engineering-patterns/scaling-reads) | 🧪 10 episodes, build green |
| Engineering patterns | [Scaling writes](engineering-patterns/scaling-writes) | 🧪 11 episodes, build green, k6 measured |
| Engineering patterns | [Real-time updates](engineering-patterns/real-time-updates) | 🧪 7 episodes, build green, measured |
| Engineering patterns | [Long-running tasks](engineering-patterns/long-running-tasks) | 🧪 8 episodes, build green, k6 measured |
| Engineering patterns | [Multi-step processes](engineering-patterns/multi-step-processes) | 🧪 11 episodes, build green |
| Engineering patterns | [Blob storage](engineering-patterns/blob-storage) | 🧪 6 episodes, build green |
| Core concepts | [API design](core-concepts/api-design) (REST, GraphQL, gRPC, Keycloak) | 🧪 10 episodes, build green, k6 measured |
| Core concepts | [Data modeling](core-concepts/data-modeling) (keys, constraints, indexes, copies, documents, shard keys) | 🧪 9 episodes (1–7 + 4b, 7b; Postgres and Cassandra), build green, measured |
| Core concepts | [Consistent hashing](core-concepts/consistent-hashing) (modulo, ring, virtual nodes, slots, hot keys, copies) | 🧪 5 episodes, build green, measured (contracts + simulation sweep) |
| Core concepts | Caching, sharding, partitioning | ⚪ planned |
| Key technologies | [Elasticsearch](key-technologies/elasticsearch) | 🧪 9 episodes, build green, k6 measured |
| Key technologies | [Redis](key-technologies/redis) | 🧪 10 episodes, build green, k6 measured |
| Key technologies | [Kafka](key-technologies/kafka) | 🧪 10 episodes, build green, k6 measured |
| Key technologies | [Flink](key-technologies/flink) | 🧪 11 episodes (1–9, 5b, 9b), build green, k6 measured |
| Key technologies | [PostgreSQL](key-technologies/postgres) | 🧪 9 episodes (+2b, 6b, 7b, 9b), build green, k6 measured |
| Key technologies | [Temporal](key-technologies/temporal) | 🧪 10 episodes, build green, k6 measured |
| Key technologies | [TimescaleDB](key-technologies/timescaledb) (time-series databases) | 🧪 9 episodes, build green, k6 measured |
| Key technologies | [Change data capture](key-technologies/change-data-capture) (Debezium + Kafka Connect) | 🧪 8 episodes, build green, k6 measured |
| Key technologies | [Vector databases](key-technologies/vector-databases) (pgvector + Qdrant) | 🧪 10 episodes + 9b, build green, k6 measured |
| Key technologies | [API gateway](key-technologies/api-gateway) (Spring Cloud Gateway + nginx) | 🧪 10 episodes + 9b, build green, k6 measured |
| Key technologies | [DynamoDB](key-technologies/dynamodb) (DynamoDB Local) | 🧪 8 episodes, build green, k6 measured |
| Key technologies | [Cassandra](key-technologies/cassandra) (three-node cluster) | 🧪 9 episodes + 8b, build green, k6 measured |
| Key technologies | ZooKeeper | ⚪ planned |
| ML system design | [Feature engineering](ml-system-design/feature-engineering) (freshness, encodings, leakage, skew, cold start, drift, feedback loops; Python + Spring Boot + ONNX Runtime) | 🧪 10 episodes, module build green, measured (6 seeds) |
| ML system design | [Harmful content](ml-system-design/harmful-content) (problem breakdown: precision guardrail, prior shift, multi-task weak labels, multi-label, late fusion, graph embeddings, re-scoring, distilled cascade, encoder cache, importance-sampled evaluation; Python + Spring Boot + ONNX Runtime) | 🧪 13 episodes + 11b (3 measured findings), module build green, measured (6 seeds) |
| ML system design | Embeddings, generalization, evaluation, other problem breakdowns | ⚪ planned |
| System designs | [Webhooks](system-designs/webhooks) (gateway, orders, subscriptions, delivery and a customer stand-in; Postgres, Kafka, Jaeger) | 🧪 10 episodes + 9b, build green, measured |
| System designs | [News aggregator](system-designs/news-aggregator) (Google News: gateway, ingestion with polling and WebSub, media with an edge cache, feed with precomputed Redis feeds and a publishers stand-in; Postgres, Kafka, Redis primary + 2 replicas, RustFS, nginx, Jaeger) | 🧪 8 episodes + 7b, build green, measured |
| System designs | [Payment system](system-designs/payment-system) (Stripe-like: gateway with signed requests, payments, a PCI card vault with an iframe checkout, reconciliation from a Debezium change stream, webhooks, a double-entry ledger; network and shop stand-ins; Postgres, Kafka, Kafka Connect, Redis, Jaeger) | 🧪 10 episodes, build green, measured |
| System designs | [Digital wallet](system-designs/digital-wallet) (a double-entry ledger: gateway, wallet, funding with a card/bank stand-in and signed webhooks, notifications; locks, idempotency, a cash-out saga, hot accounts, replica reads, sharding with a cross-shard saga; Postgres + replica, Kafka, Jaeger) | 🧪 12 episodes + 4b, 7b, 8b, build green, measured |
| System designs | [YouTube](system-designs/youtube) (upload, process, stream: gateway, video metadata with presigned multipart uploads and a Redis cache, processing as a Temporal DAG over ffmpeg into an HLS ladder, an nginx CDN with path tokens; Postgres, Redis, RustFS, Temporal, Jaeger; resume-where-you-left-off with write-behind) | 🧪 9 episodes + 4b, build green, measured |
| System designs | [YouTube top K](system-designs/top-k) (most viewed videos per hour, day, month and all time: gateway, view ingest, a hand-written Kafka counter over four TimescaleDB shards publishing precomputed snapshots, a read service on Redis; batching with offsets in the same transaction, event time, rollups and continuous aggregates, a sliding hour by running sums, a Count-Min Sketch, resends counted once by request key; Kafka, TimescaleDB, Redis, Jaeger) | 🧪 11 episodes + 8b, build green, measured |
| System designs | [Strava](system-designs/strava) (record a run anywhere, follow a friend live, leaderboards: gateway, activities on four Postgres shards with routes packed and archived to object storage, live sessions in Redis, a leaderboard read model, and phones with a journal and repeatable uploads as a stand-in; demo page; Postgres, Kafka, Redis, RustFS, Jaeger) | 🧪 12 episodes + 7b, 8b, 11b, build green, measured |
| System designs | [News feed](system-designs/news-feed) (Facebook's feed: gateway, posts, follows, and a feed service whose workers copy posts into followers' feeds; fan-out in chunks, celebrities fetched on read, backfill, readers who are away, a cache that survives a viral post, partial answers in an outage; DynamoDB Local, SQS on ElasticMQ, three Redis caches, Jaeger) | 🧪 11 episodes + 4b, 7b, 10b, build green, measured |
| System designs | [Uber](system-designs/uber) (a driver for every rider, one offer at a time: gateway, rides with offer leases in Postgres, driver positions on three Redis shards by H3 cell, matching as Temporal workflows with batched pairing, silent drivers left to rest, and a city stand-in with drivers' phones, push and maps; Postgres, Kafka, Redis, Temporal, Jaeger) | 🧪 11 episodes + 3b, 5b, 7b, build green, measured |
| System designs | [Job scheduler](system-designs/job-scheduler) (run this now, on Friday, or every day at ten: gateway, a schedule service whose watchers look a few minutes ahead and hand runs to delayed queues, workers with heartbeats, retries and idempotency keys, and a stand-in for the systems the jobs call; leased shards, catching up after an outage, time zones and clock changes, one run at a time, midnight spread over a window; DynamoDB Local, SQS on ElasticMQ, Jaeger) | 🧪 12 episodes + 2b, 3b, 3c, 4b, 7b, 12b, build green, measured |
| System designs | Ticketmaster and others | ⚪ planned |

## Prerequisites

- Docker (for Testcontainers and local infrastructure)
- JDK 17+ to launch Gradle (Java 25 recommended). The build compiles with a **Java 25 toolchain**
  and downloads one automatically if it is missing.
- [uv](https://docs.astral.sh/uv/getting-started/installation/) for the ML modules' Python half (`ml-system-design/`); it
  installs the Python version a module pins
- Optional: [k6](https://k6.io) for load tests

## Quick start

```bash
./gradlew build                                         # all passing tests
./gradlew :engineering-patterns:contention:knownBroken  # watch the naive version oversell
./gradlew :engineering-patterns:contention:bootRun      # run the app (starts Postgres via compose)
```

## Stack

Spring Boot 4 · Spring Framework 7 · Java 25 (virtual threads) · PostgreSQL 18 ·
Redis 8 · Kafka 4 · Flyway · Testcontainers · Gradle Kotlin DSL · k6 ·
ML modules: Python 3.14 (uv) · numpy · scikit-learn · skl2onnx · ONNX Runtime (in the JVM)

## Showcase

The [`showcase/`](showcase/) folder holds the **final, best version** of each system design and
engineering pattern: production-shaped services, a React UI, one-command local runs, and a
Kubernetes deployment plan verified on a local cluster. Each one links back to the lessons that
led to its design.
