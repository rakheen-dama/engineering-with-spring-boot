# Kafka: how a distributed log really behaves

Kafka is a replicated, append-only log split into partitions. Producers append records and consumers read
them at their own pace, remembering their place as an offset. That one structure works as a queue (a consumer
group shares the work) and as a stream (many groups replay the same history).

Each episode takes one property of Kafka, shows the natural way to get it wrong (❌, a test tagged
`known-broken`), and the way to get it right. Each one is proven by what Kafka itself reports: which partition
and offset a record got, end offsets, committed offsets, the ISR, group members and their assignments, the
producer's own metrics, log-dir sizes and log start offsets.

The scenario is **parcel tracking**. Every parcel produces scans (picked up → in transit → out for delivery →
delivered). A tracking view, notification and analytics services, and label printers all read them.

## The data model

| Term | What it is | Here |
|---|---|---|
| Record | key, value, timestamp, headers | key = parcel id (mostly), value = the scan as JSON |
| Topic | A named log, split into partitions | `parcel-scans` (6 partitions), one fresh topic per contract test |
| Partition | An ordered, append-only sequence of records, each with an offset. **Order exists only within a partition** | 1, 3 or 6 per topic |
| Partitioner | Picks the partition: `toPositive(murmur2(serialized key bytes)) % partitions` for a keyed record, a "sticky" batch-by-batch choice for an unkeyed one | episode 1 |
| Broker | A server that stores partitions | 3, each also a KRaft controller |
| Replica, leader, ISR | Each partition has `replication.factor` copies. One leader takes writes; followers copy it. The in-sync replica set (ISR) is the copies that are caught up | 3 replicas, `min.insync.replicas=2` on every topic the module creates (Spring's retry topics get the broker default, 1) |
| Consumer group | Consumers sharing a `group.id`. Each partition has exactly one owner in the group; committed offsets are kept per group | episodes 2, 3, 7, 8 |
| Share group | (KIP-932) Consumers that share partitions record by record, with per-record acknowledgement and delivery counts | episode 8 |
| Cleanup policy | `delete` (drop old segments after `retention.ms`) or `compact` (keep the last record per key) | episode 9 |
| Transaction | A producer's writes to several partitions, plus a consumer group's offsets, made visible together or not at all; `read_committed` readers skip aborted ones | episode 10 |

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | The log and the key | `unkeyed` ❌, `merchant-key` ❌, `parcel-key` | Unkeyed, all 300 parcels had their four scans stored on 2–3 different partitions, so nothing orders "delivered" after "out for delivery". Keyed by merchant, order holds, but the shop with 60% of the parcels puts 1,378 of 2,000 scans on one partition (fair share 333). Keyed by parcel: one partition per parcel, scans in journey order, busiest partition within 1.5× its share | ✅ |
| 2 | Queue vs stream: consumer groups | `shared-group` ❌, `group-per-service` | Notifications and analytics both read the scans. Sharing a group id makes Kafka split the partitions between them: notifications got 401 of 600, no error anywhere. One group per service: each gets all 600 | ✅ |
| 3 | When to commit | `commit-on-receive` ❌, `commit-after` ❌, `idempotent-consumer` | The consumer dies before applying the 275th of 600 scans and restarts. Committing on receipt loses the rest of the batch (26 scans never applied). Committing after applying replays it (24 scans applied twice). Committing after, plus an event-id check in the same Postgres transaction: every scan exactly once | ✅ |
| 4 | acks and replication | `acks-1` ❌, `acks-all` | Both followers frozen (`docker pause`), 100 scans sent, leader SIGKILLed, followers woken. `acks=1`: 100 acknowledged, 0 on the new leader. `acks=all`: the sends wait, the producer retries to the new leader, all 100 acknowledged and stored. `MinInSyncReplicasTest` shows the price: with one replica in sync, `acks=all` gets `NotEnoughReplicasException` while `acks=1` still accepts | ✅ |
| 5 | Producer retries and idempotence | `no-idempotence` ❌, `idempotent-producer` | Toxiproxy holds back the broker's replies, so the producer times out and resends batches the broker already wrote (both producers retried 50 records). Without idempotence the topic holds 101 records for 51 sends; with it, 51 | ✅ |
| 6 | Batching and compression | `send-each` ❌, `batched` | 5,000 scans. `send().get()` per record: 5,006 requests, 208 bytes on disk per scan. Linger 20 ms + 256 KB batches + zstd: 19 requests, 33 bytes per scan | ✅ |
| 7 | A poison message | `retry-in-place` ❌, `retry-topics` | 300 scans, one record that is not JSON, five scans the mail gateway refuses twice. Retrying in place sticks on the bad record: 188 of 300 notified, 113 records of lag behind it. Spring Kafka's non-blocking retry topics + dead-letter topic: all 300 notified, lag 0, the bad record in `notify-retry-dlt` | ✅ |
| 8 | Queues for Kafka: share groups | `consumer-group` ❌, `share-group` | 6 label printers on a 3-partition topic. As a consumer group, 3 workers printed nothing (labels per worker `{38, 0, 50, 32, 0, 0}`). As a share group, all 6 share the partitions (`{18, 25, 15, 25, 20, 17}`); the bad record is released 3 times, then the broker puts it in the group's dead-letter topic (Kafka 4.4) | ✅ |
| 9 | **Capstone:** rebuild the tracking view | `delete-retention` ❌, `compacted` | 300 parcels' journeys, then new parcels keep arriving while the broker cleans up (clock compressed to seconds). Delete retention: 3 of 1,235 records left, the rebuilt view is missing 332 of 335 parcels. Compaction: 303 records left (one per parcel), every parcel rebuilt with its latest status | ✅ |
| 10 | Exactly-once processing | `at-least-once` ❌, `transactional` | A processor reads scans and writes a delivery confirmation per scan to another topic; it dies after writing its first batch and before committing the input offsets, then restarts as the same instance. At-least-once: the batch is written again, 81 of 300 scans confirmed twice. Transactional (`sendOffsetsToTransaction` + `commitTransaction`): `read_committed` readers see 300 confirmations, while the log holds 381 records (the aborted 81 are still there; `read_uncommitted` readers see them). `ZombieFencingTest`: a presumed-dead instance that commits after its replacement started gets `ProducerFencedException` | ✅ |

`./gradlew :key-technologies:kafka:knownBroken` fails in exactly these twelve classes:
`UnkeyedTest`, `MerchantKeyTest`, `SharedGroupTest`, `CommitOnReceiveTest`, `CommitAfterTest`, `AcksOneTest`,
`NoIdempotenceTest`, `SendEachTest`, `RetryInPlaceTest`, `ConsumerGroupWorkersTest`, `DeleteRetentionTest`,
`AtLeastOnceTest`.
`MerchantKeyTest` passes the ordering method and fails the balance one; `UnkeyedTest` fails ordering (and
usually balance too, see below).

## Contracts

| Contract | Asserts (on what Kafka / Postgres report) | Strategies |
|---|---|---|
| `KeyChoiceContractTest` | 300 parcels × 4 scans: each parcel's records all on one partition, in journey order when read back by offset. 2,000 parcels, one shop 60%: busiest partition ≤ 1.5 × fair share (end offsets) | unkeyed ❌, merchant-key ❌, parcel-key |
| `GroupLayoutContractTest` | Each service's group has committed to the end of the topic (lag 0), and each service received all 600 scans | shared-group ❌, group-per-service |
| `CommitTimingContractTest` | Crash before the 275th apply, restart, lag 0: scans never applied = 0, scans applied twice = 0 | commit-on-receive ❌, commit-after ❌, idempotent-consumer |
| `AcksContractTest` | Followers frozen, leader killed: every scan the producer had acknowledged is read back from the new leader | acks-1 ❌, acks-all |
| `MinInSyncReplicasTest` | (trade-off, not a contract) ISR = {leader}: `acks=all` → `NotEnoughReplicasException`, `acks=1` → stored | — |
| `RetryContractTest` | Replies held back until the broker has the batch (end offset) and the producer has retried (`record-retry-total`): no event id stored twice | no-idempotence ❌, idempotent-producer |
| `BatchingContractTest` | 5,000 scans: ≤ 250 requests (producer `request-total`), ≤ 100 bytes per scan per replica (`describeLogDirs`) | send-each ❌, batched |
| `PoisonContractTest` | All 300 scans notified; main-topic lag 0; exactly 1 record in the dead-letter topic | retry-in-place ❌, retry-topics |
| `QueueContractTest` | 6 workers, 3 partitions: no worker idle, no member without partitions (`describeConsumerGroups` / `describeShareGroups`), 120 labels printed, 1 record in the dead-letter topic | consumer-group ❌, share-group |
| `RebuildContractTest` | After the broker removed records (fewer stored than published), the view rebuilt from the topic knows every parcel, with its latest status | delete-retention ❌, compacted |
| `ExactlyOnceContractTest` | Crash after the first batch's output, before its offsets are committed; restart; lag 0: reading the output `read_committed`, every scan confirmed, none twice | at-least-once ❌, transactional |
| `ZombieFencingTest` | (Kafka behaviour, not a contract) A second producer with the same `transactional.id` calls `initTransactions()`: the first one's commit throws `ProducerFencedException`, and only the second one's record is visible | — |

## How the episodes connect to the pattern modules

- **scaling-writes**: episode 3 (`queued`) used Kafka as a write buffer. Episode 4 (`batch-log`) stored
  offsets in Postgres in the same transaction as the writes, the strongest form of this module's episode 3.
  Episode 8 (`hot-split`) spread a hot key over several partitions, a fix for this module's `merchant-key`.
  Episode 9b made its write processors exactly-once with Spring's `KafkaTransactionManager`; episode 10 here
  shows the same guarantee with the raw producer calls, plus zombie fencing. Episode 4b is this module's episode 4 told with
  Postgres: "acknowledged" is not "durable" when the ack comes too early.
- **multi-step-processes**: episode 6 (choreography) gives every worker its own consumer group (episode 2
  here), and its `Inbox` is the idempotent consumer of episode 3.
- **long-running-tasks**: episode 5's dead-letter queue and episode 8's Kafka buffer are what episodes 7 and 8
  here do with Kafka's own tools. A share group is a job queue with leases, the shape that module built by hand
  on Redis.
- **contention**: episode 8's queue follow-up (bookings serialized per seat through one partition) is this
  module's episode 1 key choice.

## Local image fidelity

The local image is real Kafka (`apache/kafka:4.4.0`, the same version as the `kafka-clients` Spring Boot 4.2.0
manages), not an emulator. What differs from a production cluster or a managed service is the shape and the
clock.

| Feature | Same locally? | Source | How the module handles it |
|---|---|---|---|
| Replication, ISR, leader election | ✅ Three real nodes, but on one Docker host: one disk, one kernel, one network. Killing a container is not losing a machine or a rack | [Replication](https://kafka.apache.org/documentation/#replication) | Episode 4 uses SIGKILL and `docker pause` on its own throwaway cluster |
| Combined broker + controller nodes | ⚠️ Each node is both. Kafka's docs say combined mode is not recommended for critical production deployments | [KRaft: process roles](https://kafka.apache.org/documentation/#kraft_role) | Fine for the episodes; pausing 2 of 3 nodes also pauses 2 of 3 controllers, which is why `MinInSyncReplicasTest` uses a 2-replica topic |
| Eligible Leader Replicas (KIP-966) | ✅ On by default for new clusters since 4.1 | [Eligible leader replicas](https://kafka.apache.org/documentation/#eligible_leader_replicas), [KIP-966](https://cwiki.apache.org/confluence/x/mpOzDw) | Visible in `describeTopics` (`elr=`). Episode 4's loss happens while both followers are still in the ISR, so ELR does not change it |
| Replication throttling as a fault | ❌ Not usable: the quota only applies to replicas that are *out* of sync (`ReplicaManager.shouldLeaderThrottle`) | [Kafka source, 4.4.0](https://github.com/apache/kafka/blob/4.4.0/core/src/main/scala/kafka/server/ReplicaManager.scala) | Episode 4 was planned with it and switched to `docker pause` |
| acks, idempotent producer | ✅ Clients default to `acks=all` and `enable.idempotence=true` (since 3.0) | [Producer configs](https://kafka.apache.org/documentation/#producerconfigs) | `acks-1` and `no-idempotence` turn them off on purpose |
| Retention and compaction | ⚠️ Both run on background timers and touch only closed segments. Defaults: retention checked every 5 min, cleaner wakes every 15 s, segments roll after 7 days | [Broker configs](https://kafka.apache.org/documentation/#brokerconfigs), [log compaction](https://kafka.apache.org/documentation/#compaction) | Compose and Testcontainers check every 1 s; episode 9's topics use `segment.ms=1s` and `retention.ms=3s` in tests (`parcels.status.*`, 1 h and 7 d in `application.yaml`) |
| Share groups and their dead-letter queue | ✅ Production-ready since 4.2; DLQ since 4.4, needs feature `share.version=2` (finalized by default on a new 4.4 cluster; `KafkaApplicationTests` checks it) | [Upgrade notes](https://kafka.apache.org/documentation/#upgrade), [KIP-932](https://cwiki.apache.org/confluence/x/4hA0Dw), [KIP-1191](https://cwiki.apache.org/confluence/x/fApJFg) | Confluent Cloud offers share groups on Dedicated and Enterprise clusters only ([share consumers](https://docs.confluent.io/cloud/current/client-apps/share-consumers.html)) |
| Managed-service defaults | ⚠️ Amazon MSK (3 AZs): `default.replication.factor` 3, `min.insync.replicas` 2. Confluent Cloud: replication factor 3 (not editable), `min.insync.replicas` 2 (1 or 2 only) | [MSK default configuration](https://docs.aws.amazon.com/msk/latest/developerguide/msk-default-configuration.html), [Confluent Cloud topic configs](https://docs.confluent.io/cloud/current/client-apps/topics/manage.html) | This module sets the same values on the topics it creates |
| Quotas and throughput limits | ❌ None locally; managed services cap per-cluster or per-partition throughput | — | Contracts assert counts, offsets and bytes, never throughput |
| Transactions | ✅ The transaction state log is replicated 3 ways with min ISR 2 (compose and Testcontainers; Kafka's defaults, 3 and 2, need 3 brokers anyway) | [Broker configs](https://kafka.apache.org/documentation/#brokerconfigs) (`transaction.state.log.*`), [KIP-447](https://cwiki.apache.org/confluence/display/KAFKA/KIP-447%3A+Producer+scalability+for+exactly+once+semantics) | — |
| Topic auto-creation | ⚠️ On by default in Kafka (1 partition, 1 replica); off here | [Broker configs](https://kafka.apache.org/documentation/#brokerconfigs) (`auto.create.topics.enable`) | A listener subscribing first once created `parcel-scans` with 1 partition and 1 replica, so topics are declared as beans and auto-creation is off |

## Things worth knowing that the episodes turned up

- **A burst of unkeyed records is lumpy too.** The sticky partitioner fills a batch for one partition before
  moving on, so 2,000 unkeyed scans sent at once landed 957 on one partition and 0 on two others in one run.
  Over a 30 s k6 run it evened out (busiest 20.9%). `UnkeyedTest`'s balance check is therefore not reliable;
  the class always fails on ordering.
- **Producing to a brand-new topic can wedge an idempotent producer.** Writing right after `createTopics`
  returned got `NOT_LEADER_OR_FOLLOWER`, then `OUT_OF_ORDER_SEQUENCE_NUMBER` on every retry until the 120 s
  delivery timeout. A full ISR in the metadata was not enough to prevent it: `Topics.create` now also waits
  until each partition's leader answers a `ListOffsets` request. Until then that request fails with
  `UNKNOWN_TOPIC_OR_PARTITION`, which the Admin client returns instead of retrying, so `Topics.create` retries
  it (`TopicsTest` creates 64 topics from 16 threads at once to keep that path honest; it failed on CI before).
- **`docker pause` freezes processes, not the network.** A follower long-polls the leader (a fetch waits up to
  `replica.fetch.wait.max.ms`, 500 ms). If one is parked when the records arrive, the leader answers it into the
  frozen follower's socket buffer and the follower applies it on wake-up: `acks-1` then lost 0 instead of 100,
  depending on timing. Episode 4 waits out that limit (read from the broker's config) after pausing.
- **On one host, `acks=all` is almost free.** k6 measured p50 6.0 ms vs 6.5 ms. The follower round trip is a
  local network hop here; across availability zones it is the cost that matters.
- **Spring Kafka's default error handler skips.** It makes 10 delivery attempts (9 retries), then logs the
  record and moves on.
  `retry-in-place` overrides that to retry forever, which is exactly how it blocks.

## Run it

```bash
./gradlew :key-technologies:kafka:test          # every passing contract (Testcontainers)
./gradlew :key-technologies:kafka:knownBroken   # watch the misuses fail
./gradlew :key-technologies:kafka:bootRun       # starts this module's compose project, then the app on :8080
```

Infrastructure is this module's own compose project, `ewsb-kafka`:

```bash
docker compose -f key-technologies/kafka/compose.yaml up -d     # 3 Kafka nodes on :19092-19094, Postgres on :5443
docker compose -f key-technologies/kafka/compose.yaml down -v
```

| Service | Image | Host port |
|---|---|---|
| `kafka-1`, `kafka-2`, `kafka-3` (broker + controller) | `apache/kafka:4.4.0` | 19092, 19093, 19094 (9092 is the root compose's) |
| Postgres | `postgres:18-alpine` | 5443 (5432 is the root compose's, 5442 the elasticsearch module's) |
| Toxiproxy (tests only, episode 5) | `ghcr.io/shopify/toxiproxy:2.13.0` | — |

The tests start the same cluster in Testcontainers (`KafkaCluster`: three `KafkaContainer`s in one KRaft quorum).
Episodes 4 and 5 start their own throwaway cluster or broker, because they kill, pause or proxy it.

| Endpoint | Episode |
|---|---|
| `POST /scans?strategy=` (JSON `{parcelId, merchantId, status}`, returns partition and offset), `GET /parcels/{id}`, `GET /scans/partitions` | 1 |
| `POST /acks/scans?strategy=&parcelId=` | 4 |
| `POST /imports?strategy=&count=` (returns the producer's request count) | 6 |
| Listeners `notify-in-place` and `notify-retry` on their topics | 7 |

```bash
curl -X POST "localhost:8080/scans?strategy=parcel-key" -H 'Content-Type: application/json' \
     -d '{"parcelId":"parcel-42","merchantId":"megamart","status":"OUT_FOR_DELIVERY"}'
curl localhost:8080/parcels/parcel-42
curl localhost:8080/scans/partitions
curl -X POST "localhost:8080/imports?strategy=send-each&count=500"   # {"records":500,"requests":503}
curl -X POST "localhost:8080/imports?strategy=batched&count=500"     # {"records":500,"requests":8}
```

Episodes 2, 3, 5, 8, 9 and 10 have no endpoints; their contract tests are the demo.

## Results

`load-tests/kafka/measure.sh` runs three k6 scripts against a running app (`bootRun`) and prints throughput and
latency; `scans.js` and `imports.js` also print what Kafka reported.

Measured 2026-12-09 on an Apple M1 Pro (10 cores, 32 GB; Docker given 10 CPUs and 12.7 GB), all three Kafka nodes
and Postgres on that one machine, 30 s per strategy, one run each.

**Episode 1: where 15,000 scans went** (`scans.js`, 500 scans/s, 60% from one shop)

| Strategy | Busiest partition's share (fair: 16.7%) | Scans per partition (end offsets) | p50 | p99 |
|---|---|---|---|---|
| `unkeyed` | 20.9% | 3136, 2832, 2196, 2298, 2453, 2087 | 6.4 ms | 13.6 ms |
| `merchant-key` | **69.0%** | 1331, 1110, 731, 511, 10347, 970 | 6.5 ms | 11.7 ms |
| `parcel-key` | 17.0% | 2536, 2498, 2519, 2545, 2487, 2415 | 6.5 ms | 11.9 ms |

**Episode 4: the cost of `acks=all`** (`acks.js`, 500 writes/s, each request waits for the acknowledgement)

| Strategy | p50 | p99 | Failed |
|---|---|---|---|
| `acks-1` | 6.0 ms | 10.3 ms | 0% |
| `acks-all` | 6.5 ms | 10.9 ms | 0% |

**Episode 6: importing 2,000 scans** (`imports.js`, 10 imports one after another)

| Strategy | Requests per import (producer `request-total`) | p50 per import | p99 per import |
|---|---|---|---|
| `send-each` | 2,003 | 2,060 ms | 2,128 ms |
| `batched` | 6 | 19.6 ms | 28.5 ms |

## Known limits

- One Docker host: no rack awareness, no cross-AZ latency, no disk failure (see fidelity).
- Episode 3's idempotent consumer remembers event ids forever; a real one would expire them after the topic's
  retention.
- Episode 7's retry topics give up per-parcel order for retried records; the episode names it, it does not fix it.
- Episode 8's printer is in memory (counters only); the lesson is who gets work, not where labels are stored.
- Episode 8 reuses an existing `dlq.<group>` topic without checking its configuration; only the module creates
  those topics, always with `errors.deadletterqueue.group.enable=true`.
- Episode 10's `transactional` processor closes its producer if `initTransactions()` fails, but not if the
  consumer then fails to start (e.g. a null topic name), which the module never does.
- Episode 9 compresses days into seconds. On a real cluster a segment only becomes eligible for cleanup once it
  is closed (`segment.ms` / `segment.bytes`), and that does not bound when cleanup finishes: compaction also waits
  for `min.cleanable.dirty.ratio`, and `max.compaction.lag.ms` is unbounded by default.
- Episode 10's exactly-once covers Kafka to Kafka only. A side effect outside Kafka (a database write, an
  email) is not in the transaction; for those, episode 3's idempotent consumer is the tool.
- Episode 10's crash happens after the first batch, whose size depends on the fetch (81 scans in the measured
  run), so the number of duplicates varies from run to run; the contract only requires zero.

## Further reading

- [Hello Interview: Kafka deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/kafka)
  — the lesson this module was planned from (paid study material; nothing here is copied from it). It predates
  share groups: since Kafka 4.2 there *is* a built-in per-record retry and, since 4.4, a dead-letter queue.
- Kafka docs: [design: the log, replication, consumer position](https://kafka.apache.org/documentation/#design),
  [producer configs](https://kafka.apache.org/documentation/#producerconfigs),
  [consumer configs](https://kafka.apache.org/documentation/#consumerconfigs),
  [log compaction](https://kafka.apache.org/documentation/#compaction),
  [KIP-932: Queues for Kafka](https://cwiki.apache.org/confluence/x/4hA0Dw),
  [KIP-98: idempotent producer and transactions](https://cwiki.apache.org/confluence/display/KAFKA/KIP-98+-+Exactly+Once+Delivery+and+Transactional+Messaging),
  [KIP-447: offsets in transactions with consumer group metadata](https://cwiki.apache.org/confluence/display/KAFKA/KIP-447%3A+Producer+scalability+for+exactly+once+semantics).
- Spring for Apache Kafka: [non-blocking retries](https://docs.spring.io/spring-kafka/reference/retrytopic.html),
  [Kafka queues (share consumer)](https://docs.spring.io/spring-kafka/reference/kafka/kafka-queues.html).
