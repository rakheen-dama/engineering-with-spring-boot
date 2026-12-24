# Scaling Reads: from naive queries to cached, sharded reads

> Status: all 8 episodes have code and tests. Build green; known-broken
> strategies fail as expected.

## The problem

A product catalogue page fetches one product's details, its category name,
and review statistics. Under load — thousands of reads per second for
popular products — the naive approach falls apart in predictable stages:
N+1 queries, stale data, cache stampedes, and hot keys on a single Redis
node.

## The naive version

[`NaiveReadStrategy`](src/main/java/com/engineeringwithspringboot/scalingreads/read/NaiveReadStrategy.java)
fires three separate queries: product, category by id, review aggregate.
It works at low volume but wastes round-trips.

## See it fail

```bash
# Every test tagged known-broken: the naive/stale versions, all expected to fail.
./gradlew :engineering-patterns:scaling-reads:knownBroken

# Everything else: the fixes, all expected to pass.
./gradlew :engineering-patterns:scaling-reads:test
```

## Episode roadmap

Each episode closes a gap the previous one left.

| # | Episode | Strategy key | What it proves | Known-broken? |
|---|---------|-------------|----------------|:---:|
| 1 | Naive (N+1 queries) | `naive` | Baseline — works but wasteful | |
| 2 | Indexed (single JOIN) | `indexed` | One round-trip; fresh on every read | |
| 3 | Denormalized (stale) | `denormalized-stale` | Pre-computed summary is fast but goes stale on update | ❌ |
| 4 | Denormalized (live) | `denormalized` | UPSERT on write keeps summary fresh | |
| 5 | Cache (stale) | `stale-cache` | Cache-aside with Redis; no invalidation → stale | ❌ |
| 6 | Cache (versioned) | `versioned-cache` | Evict on update → fresh reads from cache | |
| 7a | Stampede (naive) | `stampede-naive` | Cold-cache thundering herd: N readers → N DB hits | ❌ |
| 7b | Stampede (coalesced) | `coalesced` | In-flight request coalescing: N readers → 1 DB hit. A reader that wins the in-flight slot looks at the cache again before loading, for the reader that missed just before the previous load filled it | |
| 8a | Hot key (naive) | `hotkey-naive` | All reads hit one Redis key | ❌ |
| 8b | Hot key (fanout) | `fanout` | Reads spread across 8 replica keys | |

`idx_review_product` is created in `V1`, so `naive` and `indexed` read with the same indexes: what
episode 2 changes is the number of round trips, from 3 queries to 1. `versioned-cache` evicts the key
on update rather than versioning it; `product.version` exists, and keys that carry it are the alternative.

## Contracts

| Contract | Asserts |
|----------|---------|
| `ProductReadContractTest` | Correct `ProductView` fields; `ProductNotFoundException` for unknown id |
| `FreshnessContractTest` | With the old answer already read (so a cache holds it): after price update + `onProductUpdated`, reader sees new price; after new review, count and average update |
| `VersionedCacheStrategyTest` (extra) | A second read is served by the cache: it still shows the old price when the row changed without an eviction |
| `StampedeContractTest` | 20 readers, held at `CacheMissGate` until all of them have missed the cold cache, hit the DB at most `maxDbReadsOnStampede()` times (1 for both; `stampede-naive` makes 20) |
| `CoalescedCacheStrategyTest` (extra) | A reader held between its cache miss and the in-flight map while another reader loads, fills and leaves: 1 DB read in all |
| `HotKeyContractTest` | 100 reads for one product use at least `minDistinctKeys()` distinct cache keys |
| `FanoutCacheStrategyTest` (extra) | With all 8 copies filled, an update leaves none of them |

The stampede races go through `stampede/CacheMissGate`, called right after a cache miss: it does nothing in the app;
the tests' `HeldMissGate` holds readers there. Without it the race depended on the scheduler: with one CPU (CI
runners have four, shared by parallel suites), in 200 races of 20 readers `stampede-naive` made a single DB read 2
times (the ❌ demo passed) and `coalesced` made 2 reads 2 times (the late reader above, now fixed).

## Results

| Strategy | Avg latency | p99 latency | Throughput (rps) | Notes |
|----------|------------|-------------|-----------------|-------|
| `naive` | — | — | — | |
| `indexed` | — | — | — | |
| `versioned-cache` | — | — | — | |
| `coalesced` | — | — | — | |
| `fanout` | — | — | — | |

*Fill after k6 runs.*

## API

```
GET  /products/{id}?strategy=naive|indexed|denormalized|versioned-cache|coalesced|fanout
PUT  /products/{id}/price?strategy=...&price=49.99
```

## Further reading

- [Scaling Reads — Hello Interview](https://www.hellointerview.com/learn/system-design/patterns/scaling-reads)
  (paid lesson; this module was designed around the same progression)
- [PostgreSQL: Indexes](https://www.postgresql.org/docs/current/indexes.html)
- [Redis: Cache-aside pattern](https://redis.io/docs/latest/develop/use/client-side-caching/)
