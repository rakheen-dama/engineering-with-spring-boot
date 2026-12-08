# Redis: what an in-memory data structure server really does

Redis keeps every key in memory and runs commands one at a time on one thread, so each command is atomic
and fast. That makes it a good cache, lock, counter, rate limiter, leaderboard, geo index or small queue.
The same design is why it is not a durable system of record by default, and why one hot key can swamp one node.

Each episode below takes one property of Redis, shows the natural way to get it wrong (❌, a test tagged
`known-broken`), and the way to get it right. The proof is always what Redis itself reports: `INFO`
(`commandstats`, `errorstats`, `stats`, `persistence`, `replication`), `PTTL`, `XPENDING`, `PUBSUB NUMSUB`,
`CLUSTER KEYSLOT`, `TYPE`, `OBJECT ENCODING`, and its own error replies.

## The data model

| Term | What it is | Here |
|---|---|---|
| Key | A binary-safe string; the only way to reach a value | `product:42`, `lock:concert:343`, `{queue}:pending` |
| String | Bytes, or an integer that `INCR` can change in place | view counters (1), cache entries (2), locks (3, 5) |
| Hash | Field → value map under one key | a product (1), a leaderboard done wrong (7) |
| Sorted set | Members ordered by a numeric score, O(log N) updates | leaderboard (7), sliding window (6), geo index (7) |
| List | Ordered values, push/pop at both ends | the cluster job queue (10) |
| Stream | An append-only log of entries with ids, read by consumer groups | work queue (8), resumable feed (9) |
| TTL | A key's remaining life (`PTTL`, ms); Redis deletes it when it runs out | cache entries, locks, rate windows |
| Hash slot | `CRC16(key) mod 16384`; in a cluster each slot lives on one node | episode 10 |

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Data model and atomic commands | `get-set` ❌, `incr` | A product is one hash (`HSET`/`HGETALL`; `OBJECT ENCODING` listpack). 200 concurrent views: GET-then-SET leaves the count at **2** although Redis ran all 200 SETs; `INCR` counts 200 | ✅ |
| 2 | A cache when memory is full | `noeviction` ❌, `allkeys-lru` | With `maxmemory` 2 MB above current use and 5 MB of 1 KB entries (all with a TTL): the default policy refuses **3,513** writes (`errorstat_OOM`), evicts none. `allkeys-lru` refuses none and evicts to make room | ✅ |
| 3 | Lock release | `del-release` ❌, `token-release` | `SET lock NX PX` acquires. A holds a 200 ms lease, stalls, Redis expires it, B acquires; A's late `DEL` deletes **B's** lock. A Lua compare-and-delete leaves B's lock alone | ✅ |
| 4 | What a crash keeps | `rdb-default` ❌, `aof-always` | 1,000 acknowledged writes, then `docker kill` (SIGKILL) and restart. The image's defaults (RDB snapshots only; `rdb_changes_since_last_save=1000`) come back with **0** keys. `--appendonly yes --appendfsync always` comes back with 1,000. A process kill proves the AOF, not the fsync: `everysec` would pass too (see known limits) | ✅ |
| 5 | A lock across a failover | `async-lock` ❌, `wait-ack` | Primary + replica. The replica is promoted (`REPLICAOF NO ONE`) while the old primary still answers a client: A gets the lock on the old primary, B on the new one, **two holders**. `wait-ack` holds the lock only once `WAIT 1 200` says a replica has it, so neither does | ✅ |
| 6 | Rate limiting | `fixed-naive` ❌, `fixed`, `sliding` | 5 per second. `INCR` + `PEXPIRE` on every request lets each refused retry push the window's end out again (PTTL 775 → **999** ms), so a client that keeps retrying is locked out for as long as it retries. A Lua script that sets the expiry only on the first request keeps the end fixed; a sorted set of timestamps gives a true sliding window | ✅ |
| 7 | Sorted sets: leaderboard and geo | `scan-sort` ❌, `zset`; `NearbyPlaces` | Top 10 of 10,000 players: `HGETALL` + sort in Java makes Redis send **288,902** bytes per read; `ZRANGE 0 9 REV WITHSCORES` sends a few hundred. `GEOSEARCH BYRADIUS` finds the places within 5 km; the geo key's `TYPE` is `zset` | ✅ |
| 8 | Streams as a work queue | `no-claim` ❌, `autoclaim` | Worker A takes 10 entries with `XREADGROUP` and stalls before `XACK`. Reading only new entries, worker B never sees them: after 5 s `XPENDING` still shows 10, owned by A. `XAUTOCLAIM` takes over entries idle longer than `min-idle`; when A wakes up and finishes too, the idempotent job still counts once (`jobs:attempts` 2, `jobs:done` 10) | ✅ |
| 9 | Pub/Sub vs streams for fan-out | `pubsub` ❌, `stream` | A subscriber drops off while messages 2 and 3 are published (`PUBSUB NUMSUB` 0) and comes back: Pub/Sub delivered **1 and 4** only. A stream read with `XREAD` from the last id it saw gets 1, 2, 3, 4 | ✅ |
| 10 | **Capstone:** a cluster, its slots and a hot key | `untagged` ❌, `hash-tag`; `hot-single` ❌, `hot-copies` | Three primaries. (a) `LMOVE queue:pending queue:inflight` crosses slots 8406 and 10983: `CROSSSLOT`. `{queue}:pending` / `{queue}:inflight` share a slot. (b) 3,000 reads of one product: per-node `INFO commandstats` shows **3000/0/0**. Twelve copies under different keys spread the GETs over all three nodes (5/4/3 copies per node) | ✅ |

## Contracts

| Contract | Rules (asserted on what Redis reports) | Strategies |
|---|---|---|
| `ViewCounterContractTest` | After 200 concurrent views the counter is 200 (the message shows `cmdstat_set` / `cmdstat_incr` calls) | get-set ❌, incr |
| `ProductCatalogTest` | A product round-trips; `TYPE product:42` is `hash`, `OBJECT ENCODING` is `listpack` | — |
| `EvictionContractTest` | Writing twice `maxmemory` of cache entries: no write refused, `errorstat_OOM` absent, `evicted_keys` > 0, the newest entry is present | noeviction ❌, allkeys-lru |
| `LockContractTest` | 20 racers: one holder. After A's lease expires (`EXISTS` 0) and B acquires, A's release leaves `GET lock` = B's token | del-release ❌, token-release |
| `PersistenceContractTest` | 1,000 `SET`s answered OK, SIGKILL, restart: `DBSIZE` = 1,000 | rdb-default ❌, aof-always |
| `ReplicatedLockContractTest` | On a healthy pair the lock is granted and reaches the replica; across a failover at most one client holds it | async-lock ❌, wait-ack |
| `RateLimiterContractTest` | 10 concurrent requests: exactly 5 allowed; a refused retry does not raise the key's `PTTL`; once the key expires the client is allowed again | fixed-naive ❌, fixed, sliding |
| `LeaderboardContractTest` | The top 10 of 10,000 is right, and Redis sent < 2 KB for the read (`total_net_output_bytes` delta, less one `INFO` reply) | scan-sort ❌, zset |
| `NearbyPlacesTest` | Only the places within 5 km; `TYPE places` is `zset` | — |
| `StreamWorkerContractTest` | With 10 entries held by a stalled worker, another worker brings `XPENDING` to 0 within 5 s; after the stalled one finishes too, 10 jobs done, job-0 ran twice | no-claim ❌, autoclaim |
| `FeedContractTest` | A subscriber offline for messages 2 and 3 ends up with 1, 2, 3, 4 | pubsub ❌, stream |
| `StreamListenerCloseTest` | A stream listener can close itself from inside its own callback | — |
| `JobQueueContractTest` | `CLUSTER KEYSLOT` of the two queue keys is equal; claiming moves the job to in-flight | untagged ❌, hash-tag |
| `CrossSlotTest` | Only the hash tag is hashed; an `LMOVE` across slots is refused with `CROSSSLOT` | — |
| `HotKeyContractTest` | Of 3,000 reads of one product, no node serves more than 60% (`INFO commandstats` on each primary) | hot-single ❌, hot-copies |

`./gradlew :key-technologies:redis:knownBroken` fails in exactly these classes: `GetSetCounterTest`,
`NoEvictionTest`, `DelReleaseTest`, `RdbDefaultTest`, `AsyncLockTest`, `FixedWindowNaiveTest`,
`ScanSortLeaderboardTest`, `NoClaimWorkerTest`, `PubSubFeedTest`, `UntaggedQueueTest`, `SingleKeyReadsTest`.
(Some of their tests pass, e.g. `FixedWindowNaiveTest` does allow exactly 5: its bug is only the window's end.)

## Local image fidelity

The local image is real Redis Open Source (`redis:8.12.1-alpine`), not an emulator: every command behaves
as it does anywhere. What differs is the setup around it, and what managed services change.

| Feature | Locally | Managed services | How the episode stays honest |
|---|---|---|---|
| Default persistence | No config file: `save 3600 1 300 100 60 10000`, `appendonly no`, `appendfsync everysec` ([redis.conf 8.12](https://raw.githubusercontent.com/redis/redis/8.12/redis.conf), [persistence](https://redis.io/docs/latest/operate/oss_and_stack/management/persistence/)) | Configured by the provider. AWS MemoryDB acknowledges a write only once it is in a multi-AZ transaction log ([MemoryDB consistency](https://docs.aws.amazon.com/memorydb/latest/devguide/consistency.html)), so episodes 4 and 5 do not lose writes there | Episode 4 uses exactly the image's defaults and passes the persistence flags at startup |
| Failover | No Sentinel; the test promotes the replica by hand (`REPLICAOF NO ONE`) | ElastiCache promotes the least-lagging replica itself, and documents that with asynchronous replication "a small amount of data might be lost" ([auto failover](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/AutoFailover.html)) | The scenario is a partition: the promoted replica never got A's write. A paused container is no substitute: its kernel still buffers the replication stream and the replica applies it on resume |
| `WAIT` | As documented | Redis Cloud supports it only on some plans ([WAIT](https://redis.io/docs/latest/commands/wait/)) | The README and `WaitAckLock` quote the docs: `WAIT` "does not make Redis a strongly consistent store" |
| `CONFIG SET` (episode 2) | Allowed | ElastiCache and MemoryDB block `CONFIG`; the eviction policy goes in a parameter group ([restricted commands](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/ClientConfig.RestrictedCommands.html)) | The strategy is the one config line; where it is set differs |
| Cluster | Three primaries in one container, talking over its loopback, each announcing `127.0.0.1:<port>` ([cluster spec](https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/)) | Nodes on separate machines with replicas. Redis Cloud fronts a cluster with a proxy and allows `MGET`/`MSET` across slots ([Redis Cloud clustering](https://redis.io/docs/latest/operate/rc/databases/configuration/clustering/)) | `CROSSSLOT` is checked per slot, not per node, so one container reproduces it; the hot-key contract counts commands per node, which needs no network |
| Cluster bus | Redis 8.12 refuses to start a node whose cluster bus is unauthenticated unless `cluster-bus-port-protected-mode no` (or `tls-cluster yes`) | Managed | The bus ports are never published, so the script turns protected mode off and says why |
| Redis 8 | Bundled modules load on amd64/arm64 ([image Dockerfile](https://github.com/redis/docker-library-redis)) | ElastiCache stops at Redis OSS 7.1 (newer versions are Valkey) ([engine versions](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/engine-versions.md)) | No episode uses a Redis 8-only command; all ten would run on 7.x or Valkey |
| Image tag | `8.12.1-alpine`. On 2026-12-08 the `8.12.2-alpine` tag on Docker Hub listed no platforms (a rebuild in progress), so nothing could pull it | — | Pinned to the newest complete patch; bump when 8.12.2 is whole again |

## Things worth knowing that the episodes turned up

- Lettuce shares one connection across all threads and pipelines their commands. That is fast, and it is
  also why GET-then-SET from 200 threads keeps only 2 views: almost every GET runs before any SET.
- `noeviction` is the default for a reason: Redis may be your only copy. It is wrong only for a cache.
- A rate limiter that is wrong in this way still allows exactly N per window. It fails only for clients that keep retrying.
- XAUTOCLAIM's idle threshold is a guess about death. A slow worker is indistinguishable from a dead
  one, so processing must be idempotent; episode 8 shows the job running twice and counting once.
- `PUBLISH` returns how many subscribers got the message. A 0 means it is gone.
- Hash tags trade spread for atomicity: everything tagged `{queue}` lives on one node.
- A hash tag can come from your data. An id like `{42}` turns `product:{42}:copy:0` ... `:copy:11` into one slot,
  and the copies stop spreading. Keep user input out of key positions where braces count, or refuse `{` and `}` in ids.
- `WAIT` blocks the connection it runs on. Here that is the app's one shared Lettuce connection, so while
  `wait-ack` waits (up to 200 ms when no replica answers), every other request on it waits too. A real lock
  would run `SET` and `WAIT` on a connection of its own: `WAIT` counts that connection's writes.

## Run it

```bash
./gradlew :key-technologies:redis:test          # every passing contract (Testcontainers)
./gradlew :key-technologies:redis:knownBroken   # watch the eleven misuses fail
./gradlew :key-technologies:redis:bootRun       # starts this module's compose project, then the app on :8080
```

Infrastructure is this module's own compose project, `ewsb-redis`:

```bash
docker compose -f key-technologies/redis/compose.yaml up -d
docker compose -f key-technologies/redis/compose.yaml down -v
```

| Service | Image | Host port |
|---|---|---|
| `redis` (episodes 1-9) | `redis:8.12.1-alpine` | 6381 (6379 is the root compose's) |
| `redis-replica` (episode 5) | `redis:8.12.1-alpine`, `--replicaof redis 6379` | 6382 |
| `redis-cluster` (episode 10) | `redis:8.12.1-alpine`, [cluster/start-cluster.sh](cluster/start-cluster.sh) | 7101, 7102, 7103 (published 1:1; 7000 is macOS AirPlay's) |

Tests use Testcontainers with the same image: a shared primary and cluster, plus their own containers for
episode 4 (one it can SIGKILL) and episode 5 (a primary/replica pair on a Docker network). The cluster's
nodes announce `127.0.0.1:710x`; in tests a Lettuce `MappingSocketAddressResolver` maps those addresses to
Testcontainers' random ports.

A few requests (`?strategy=` picks the bean):

```bash
curl -X POST "localhost:8080/products/42/views?strategy=get-set"
curl "localhost:8080/products/42"
curl -X POST "localhost:8080/locks/concert:343?strategy=token-release"            # 200 + token, or 409
curl "localhost:8080/persistence"                                                 # the running server's save/appendonly
curl -i "localhost:8080/limited?strategy=sliding&client=bob"                      # 429 + Retry-After past 5/s
curl -X POST "localhost:8080/cluster/queue/j1?strategy=untagged"
curl -X POST "localhost:8080/cluster/queue/claim?strategy=untagged"               # 502: CROSSSLOT ...
curl "localhost:8080/cluster/keyslot?key=%7Bqueue%7D:pending"
redis-cli -p 6382 info replication                                                # the replica's view
```

| Endpoint | Episode |
|---|---|
| `PUT /products/{id}?name=&price=`, `GET /products/{id}`, `POST /products/{id}/views?strategy=` | 1 |
| `POST /cache/policy?strategy=&maxmemory=`, `PUT /cache/products/{id}`, `GET /cache/products/{id}` | 2 |
| `POST /locks/{name}?strategy=&ttlMs=`, `DELETE /locks/{name}?strategy=&token=` | 3 |
| `GET /persistence` | 4 (the kill -9 itself is in the test) |
| `POST /replicated-locks/{name}?strategy=`, `GET /replicated-locks/replication` | 5 |
| `GET /limited?strategy=&client=` | 6 |
| `POST /leaderboard/{player}?strategy=&points=`, `GET /leaderboard?strategy=&k=` (k ≥ 1), `PUT /places/{name}?lon=&lat=`, `GET /places?lon=&lat=&km=` (lon ±180, lat ±85.05112878, km ≥ 0) | 7 |
| `POST /jobs/{id}?strategy=`, `POST /jobs/work?strategy=&consumer=`, `GET /jobs/pending` | 8 |
| `POST /feed/{channel}?strategy=` (watch with `redis-cli -p 6381 SUBSCRIBE orders`) | 9 |
| `POST /cluster/queue/{job}?strategy=`, `POST /cluster/queue/claim?strategy=`, `GET /cluster/keyslot?key=`, `PUT`/`GET /cluster/products/{id}?strategy=`, `GET /cluster/gets`, `DELETE /cluster/stats` | 10 |
| `GET /info/{section}` | `INFO` of the primary, for the k6 scripts |

## Results

k6 scripts are in [`load-tests/redis`](../../load-tests/redis): `counter.js` (1), `rate-limit.js` (6),
`leaderboard.js` (7), `hot-key.js` (10). `measure.sh` runs each strategy and prints throughput, p50/p99 and
what Redis reported (views kept, allowed per second, bytes per read, GETs per node).

Measured 2026-12-09 with `measure.sh` (30 s per strategy) against `bootRun` and the compose project, on an
Apple M1 Pro (10 cores, 32 GB), macOS 26.5.2, Docker Desktop with 10 CPUs and 12.7 GB, JDK 25.0.1, k6 2.4.0.
App, Redis and k6 share the one machine. Every k6 check passed in every run.

| Run | Load | req/s | p50 ms | p99 ms | What Redis reported |
|---|---|---|---|---|---|
| counter `get-set` ❌ | 2,000 views/s on one product | 1,993.6 | 1.1 | 6.9 | the app counted 59,953 views; the key holds **47,800** (12,153 lost, 20%) |
| counter `incr` | same | 1,999.5 | 0.6 | 3.2 | counted 60,000; holds 60,000 |
| rate-limit `fixed-naive` ❌ | 400 req/s spread over 20 clients, limit 5/s each (≤ 100/s allowed) | 400.0 | 2.3 | 7.8 | **3.3 allowed/s**: each client got its first 5 and nothing more, because every refused retry reset its window |
| rate-limit `fixed` | same | 400.0 | 1.8 | 8.7 | 96.4 allowed/s |
| rate-limit `sliding` | same | 399.9 | 1.8 | 8.8 | 95.1 allowed/s |
| leaderboard `scan-sort` ❌ | 500 top-10 reads/s of 10,000 players | **166.5** | **7,365.8** | 7,618.2 | **207,792 bytes** sent per read; k6 dropped 10,009 of the 15,000 planned reads |
| leaderboard `zset` | same | 500.0 | 1.6 | 9.4 | 226 bytes per read |
| hot-key `hot-single` ❌ | 2,000 reads/s of one product, 3-node cluster | 1,993.8 | 0.6 | 4.0 | GETs per node: 0 / 0 / **59,937** |
| hot-key `hot-copies` | same | 1,998.2 | 0.6 | 3.5 | GETs per node: 15,001 / 24,897 / 20,102 (25% / 41% / 34%; the nodes hold 3, 5 and 4 of the 12 copies) |

Read with care:
- The hot-key latencies are the same for both strategies: at 2,000 reads/s one node is nowhere near its limit
  on this machine. What the run shows is where the load lands, not a node falling over; the bottleneck comes at
  a rate one machine running k6, the app and all three nodes cannot generate.
- `fixed` and `sliding` allow a little under 100/s because clients are picked at random: in some windows a
  client is asked for fewer than 5.

## Used in / links to the pattern modules

- **contention**: episode 1's `INCR` is the atomic `UPDATE ... SET n = n - 1`; episodes 3 and 5 are the
  `lease-redis` strategy (`RedisLeaseCrash`), taken further. A Redis lock is an efficiency tool; fence the
  write at the data layer (contention's version column / conditional update) when correctness matters.
- **scaling-reads**: episode 2 is its cache, when memory runs out; episode 10b is its hot-key fan-out, done
  with cluster slots and measured per node.
- **scaling-writes**: episode 4 is the `async-commit` lesson (4b) for Redis: an acknowledged write that a
  crash takes back. Episode 10 is its placement/hot-split, in Redis Cluster's terms.
- **long-running-tasks**: episode 8 is its pending list + in-flight sorted set + sweeper, built into
  streams (the PEL and `XAUTOCLAIM`); episode 10a is its `LMOVE` handoff in a cluster.
- **real-time-updates**: episode 9 is its Pub/Sub fan-out and `SeqCursor` replay; a stream is the log and the
  cursor in one.

## Known limits

- No Sentinel and no cluster replicas: failover is done by hand in episode 5, and episode 10 has primaries only.
- `wait-ack` trades availability for safety: with no replica in reach, no client gets the lock. It is still not
  consensus (see fidelity). It also does not check the lease is still alive after `WAIT`: with a lease shorter than
  the wait (`ttlMs=20`) it can report a lock that has already expired. That is the lease-vs-pause problem again (any
  holder can lose its lease right after acquiring), which is why the fencing token belongs at the data layer.
- Episode 4 kills the Redis process, not the machine. Redis writes each command to the AOF before replying and the
  OS keeps those writes, so the test separates AOF from RDB-only but not `appendfsync always` from `everysec`. The
  difference (`everysec` can lose about the last second) shows only when the host itself fails, which a container
  kill cannot show.
- `fixed` allows up to 2N across a window boundary (N at the end of one window, N at the start of the next);
  documented, not asserted. `sliding` does not.
- The stream feed grows without bound; a real one would cap it (`XADD ... MAXLEN ~`).
- `hot-copies` writes N copies one by one. While it does, readers can see different versions; and two writers
  saving the same product at once can interleave and leave the copies disagreeing until the next save. A real
  system would version the value or give each product one writer.
- The episode 6 contract tests use a 1 s window and wait for Redis to expire keys, so they take a few seconds.

## Further reading

- [Hello Interview: Redis deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/redis)
  — the lesson this module was planned from (paid study material; nothing here is copied from it).
- Redis docs: [persistence](https://redis.io/docs/latest/operate/oss_and_stack/management/persistence/),
  [key eviction](https://redis.io/docs/latest/develop/reference/eviction/),
  [distributed locks](https://redis.io/docs/latest/develop/clients/patterns/distributed-locks/),
  [WAIT](https://redis.io/docs/latest/commands/wait/),
  [Pub/Sub](https://redis.io/docs/latest/develop/pubsub/),
  [XAUTOCLAIM](https://redis.io/docs/latest/commands/xautoclaim/),
  [XPENDING](https://redis.io/docs/latest/commands/xpending/),
  [cluster specification](https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/),
  [INFO](https://redis.io/docs/latest/commands/info/).
- Martin Kleppmann, [How to do distributed locking](https://martin.kleppmann.com/2016/02/08/how-to-do-distributed-locking.html)
  — why a lease lock needs a fencing token.
