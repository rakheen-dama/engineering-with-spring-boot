# Cassandra: a ring of equals, where the partition key and the consistency level are the design

Apache Cassandra is a distributed wide-column database: every node is equal, data is spread around a token ring by
hashing each row's partition key, and every partition is copied to several nodes. It is built for heavy writes
and staying up, and it lets each request choose how many copies must answer, trading consistency for availability
one statement at a time.

Each episode below takes one property of Cassandra, shows the natural way to get it wrong (❌, a test tagged
`known-broken`), and the way to get it right. The proof is what Cassandra itself reports, read from a real
**three-node cluster**: query traces (`system_traces`: rows and tombstones read per replica, SSTables merged, range
requests, digest mismatches, Paxos phases), the driver's token map (which nodes hold a key), `ExecutionInfo`
(coordinator, warnings), `WRITETIME`, `nodetool status` and `tablestats`, hint files, and Cassandra's own refusals
(`Unavailable`).

## The data model

| Term | What it is | Here |
|---|---|---|
| Keyspace | Holds tables and decides replication: how many copies, and where | `chat`, `accounts`, `jobs` (3 copies, one per node), `tickets` (2 copies, different racks), `placement_simple` / `placement_racks` (episode 3) |
| Table | Rows with a schema; a row needn't set every column | `chat.messages`, `tickets.event_sections`, ... (`cql/schema.cql`, run at startup) |
| Partition key | Hashed (Murmur3) to a token; the token's place on the ring decides which nodes hold the partition | `channel_id`, `(event_id, section_id)`, `(channel_id, bucket)` |
| Clustering key | Orders rows inside a partition; a page is a slice of it | `message_id` (newest first), `seat_id`, `job_id` |
| Primary key | Partition key + clustering key. An `INSERT` with an existing key overwrites it (upsert) | episode 1 |
| Token ring, vnodes | Each node owns 16 tokens here; the copies of a key go to the next nodes clockwise (per the replication strategy) | episode 3 |
| Consistency level | Per request: how many copies must answer (`ONE`, `QUORUM` = 2 of 3, `ALL`, `SERIAL` for Paxos) | episodes 4–6 |
| Write timestamp | Every cell carries one; when copies disagree, the latest wins | episodes 1, 4, 6 |
| Memtable, SSTable, tombstone | Writes go to a commit log and a memtable, flushed to immutable SSTables; a delete is a write (a tombstone) | episode 7 |

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Keys, and inserts that overwrite | `timestamp-key` ❌, `timeuuid-key` | 50 messages posted to one channel in the same millisecond (frozen clock). Keyed by the timestamp, all 50 `INSERT`s succeed and **1 row** is stored: an insert is an upsert, and the latest `WRITETIME` won. A `timeuuid` read from the same frozen clock (100 ns ticks counted within the millisecond) keeps all 50. The latest page is one partition, newest first, 3 rows read by each replica asked | ✅ |
| 2 | Query-first tables vs filtering vs SAI | `allow-filtering` ❌, `sai`, `by-author` | "An author's latest messages, any channel" (the author wrote 40 of 400). `ALLOW FILTERING` reads the whole ring: each replica read **800** rows (every row in the table: this test's 400 and the 400 another test of the class wrote) to keep 40. A Storage-Attached Index reads only the author's rows, but is still a range read over the whole ring. A table partitioned by author reads one partition: **10** rows per replica for a page of 10 | ✅ |
| 3 | Where copies live: ring, vnodes, racks | `simple-strategy` ❌, `network-topology` | Two copies of 200 profiles; racks r1 = {cassandra-1, cassandra-2}, r2 = {cassandra-3}. `SimpleStrategy` puts both copies of about a third (**60–68** of 200) in r1, and with r1 paused **65–75** of 200 can't be read at ONE ("1 required but only 0 alive"). `NetworkTopologyStrategy`: **0** keys in one rack only, **all 200** readable | ✅ |
| 4 | Tunable consistency | `one` ❌, `quorum` | cassandra-3 is paused while Ada is renamed to Ada Lovelace, hinted handoff is off, then it comes back. Reading through each node: ONE/ONE returns **Ada** through cassandra-3; QUORUM/QUORUM (2 + 2 > 3) returns Ada Lovelace through all three. The price: with two of three nodes down QUORUM is refused ("2 required but only 1 alive") while ONE still answers | ✅ |
| 5 | Gossip, hinted handoff, read repair | `read-one` ❌, `read-quorum` | A short outage: the coordinator keeps the write as a hint file for cassandra-3 and delivers it when gossip says it's back (cassandra-3 is current before anyone reads). An outage longer than `max_hint_window` (20 s here): **0** hint files. Reads at ONE never compare copies: cassandra-3 serves **Ada** and keeps it. One QUORUM read through cassandra-3 finds a digest mismatch, answers with the newest and writes it back: cassandra-3's own copy is then Ada Lovelace | ✅ |
| 6 | Lightweight transactions | `read-then-write` ❌, `lwt` | 50 buyers race for one seat. A QUORUM read then a QUORUM write: **42–50** of 50 are told the seat is theirs; the row names one. `INSERT ... IF NOT EXISTS`: exactly **1** `[applied]`; a refused insert returns the row, so the holder asking again is told yes. Its trace shows the Paxos round: prepare/promise, read, propose/accept, commit. Under that contention some rounds time out with an *unknown* outcome; the buyer reads the seat at SERIAL to find out, and asks again if nobody holds it | ✅ |
| 7 | Deletes are writes: tombstones and the LSM | `delete-and-scan` ❌, `cursor` | A queue table: take the oldest job, delete it. After 1,200 takes, the next one reads **1,200 tombstones** on each replica ("see tombstone_warn_threshold"). Reading from a cursor (`job_id > ?`) skips them: **0**. The cursor never passes a job that may not have landed yet (ids are minted before the insert): it reads only ids older than `ewsb.jobs.settle` (5 s). Underneath: a flushed insert and a flushed delete are two SSTables that one read merges, finding a tombstone, not a row | ✅ |
| 8 | Ticketmaster: shape tables after the pages | `event-partition` ❌, `section-summary` | A 10,000-seat event (40 sections × 250), 100 sold. One partition per event: the venue map reads **9,900** rows on a replica to add them up. Partitions per section plus an `event_sections` summary (kept in step by a logged batch when a seat sells): **≤ 40** rows, one per section; a section page reads only its seats | ✅ |
| 8b | Batch per partition, not across | `unlogged-batch` ❌, `token-aware` | Loading those 10,000 tickets. Unlogged batches of 50 rows in file order span many sections: each goes to one coordinator, which forwards **2,140–2,601** rows to nodes it isn't a replica for, and every batch comes back with Cassandra's warning about batches across partitions. Grouped by partition first (50 rows of one section per batch), each batch goes straight to a replica of its partition: **0** forwarded, no warnings | ✅ |
| 9 | Capstone: Discord's messages | `channel-partition` ❌, `channel-bucket` | A channel 60 days old with 250 messages a day. One partition per channel grows to **2,816,159 bytes** (`nodetool tablestats`), past the 1 MiB budget, and keeps growing with the channel. `(channel_id, bucket)` with 10-day buckets keeps every partition under it. Both scroll back through every message newest first, at most **2** partition reads per page of 100 | ✅ |

Not built: materialized views (experimental and off by default in 5.0, `materialized_views_enabled: false`;
`by-author` in episode 2 is the hand-made version), multiple datacenters (`LOCAL_QUORUM`, `EACH_QUORUM`), repair
(`nodetool repair`), Lucene/Solr search plugins.

## Contracts

| Contract | Rules (asserted on what Cassandra reports) | Strategies |
|---|---|---|
| `ChatMessagesContractTest` | 50 posts in one frozen millisecond (checked: every key carries that millisecond): 50 rows (read at ALL). Latest page of 3: newest first, no range scans, 3 rows read by any one replica | timestamp-key ❌, timeuuid-key |
| `AuthorHistoryContractTest` | The author's 10 newest, newest first; the most rows any one replica read ≤ the 40 the author wrote | allow-filtering ❌, sai, by-author |
| `SaiTest` (extra) | The trace shows range requests over the ring and a read "using index posts_indexed_author" | sai |
| `ByAuthorTest` (extra) | No range requests; each replica reads exactly the page (10) | by-author |
| `ProfilesContractTest` | No profile has both copies in one rack (driver token map); with r1 paused, all 200 read at ONE through cassandra-3 | simple-strategy ❌, network-topology |
| `TunableConsistencyContractTest` | After a rename that cassandra-3 missed (handoff off), a read through each of the three nodes returns the new name | one ❌, quorum |
| `QuorumTest` (extra) | With two nodes paused, QUORUM is refused (`Unavailable`, 2 required, 1 alive) and ONE answers | quorum |
| `HintedHandoffTest` | A write during a short outage leaves a hint file for cassandra-3 on cassandra-1; it is delivered (file gone) and cassandra-3's own copy is current before any read | read-quorum |
| `ReadRepairContractTest` | After an outage past the hint window (0 hint files), one read through each node: every read returns the new name, and cassandra-3's own copy is the new name | read-one ❌, read-quorum |
| `SeatHoldsContractTest` | 50 racing buyers: exactly one told yes, and it is the holder in the table; the holder asking again is told yes, another buyer no | read-then-write ❌, lwt |
| `LightweightTransactionTest` (extra) | One uncontended hold's trace shows the CAS precondition step of a Paxos round | lwt |
| `JobQueueContractTest` | 1,500 jobs, 1,200 taken in order; taking the next reads ≤ 10 tombstones on any replica. A job that lands after a later-minted one was taken is still taken, once | delete-and-scan ❌, cursor |
| `DeletesAreWritesTest` | Insert, flush, delete, flush: the read merges 2 SSTables and reads 1 tombstone, 0 rows | — |
| `TicketBrowsingContractTest` | The venue map equals the truth after 100 sales and reads ≤ 40 rows on any replica; a section page reads exactly its seats | event-partition ❌, section-summary |
| `TicketLoaderContractTest` | 10,000 rows stored; 0 rows sent to a coordinator that isn't one of their replicas; no warnings | unlogged-batch ❌, token-aware |
| `ChannelHistoryContractTest` | Scrolling back returns every message newest first, ≤ 2 partition reads per page; the largest partition (`nodetool tablestats`, after a flush and a major compaction) ≤ 1 MiB | channel-partition ❌, channel-bucket |

Rows and tombstones are counted **per replica** (the busiest one), not summed: Cassandra's speculative retry
(`speculative_retry = '99p'`, the table default) sometimes asks one more replica when one is slower than usual
("speculating read retry" in the trace), so a sum over replicas isn't a fixed number. A trace is read only once it is
complete: its duration is set and every replica sent a read has written its "Read N live rows" line (replicas write
their events in the background). A trace with no such line fails the test instead of counting as zero.

## Emulator fidelity

This isn't an emulator: it's Apache Cassandra 5.0.9 (`cassandra:5.0.9`, the Docker Official Image), three real
nodes. What differs from a production cluster is the setting, and a few knobs the episodes need:

| What | Here | In production | How the episode stays honest |
|---|---|---|---|
| Nodes, racks | Three containers on one machine, one datacenter (`dc1`); racks are labels (`GossipingPropertyFileSnitch` reads `cassandra-rackdc.properties`) | Racks map to real failure domains (switches, power) | Episode 3 asserts placement from the token map and refusals from Cassandra, not timings |
| Tokens | Given (`initial_token`, 16 per node, interleaved), so each node owns a third. Three seeds starting at once chose their own tokens, and in about one start in six the ring never converged (a node never saw another as up); with given tokens, none in 20+ starts | Chosen at bootstrap by the allocator (`allocate_tokens_for_local_replication_factor`), nodes joining one at a time ([adding nodes](https://cassandra.apache.org/doc/5.0/cassandra/managing/operating/topo_changes.html)) | Placement is still decided by Cassandra from the tokens; consistent hashing itself is the consistent-hashing module's lesson |
| A node failing | `docker pause`: the process stops answering; gossip's failure detector convicts it (DN) in about 10–20 s | Crashes, network partitions between groups of nodes | One node unreachable to all others; no partial partitions |
| Reading "cassandra-3's own copy" | `dynamic_snitch: false`, so a coordinator that holds a copy reads its own first ([`AbstractNetworkTopologySnitch`](https://github.com/apache/cassandra/blob/cassandra-5.0/src/java/org/apache/cassandra/locator/AbstractNetworkTopologySnitch.java)); and `speculative_retry = 'NONE'` on `accounts.display_names`, so a slow local read isn't answered by another replica | The dynamic snitch routes reads by recent latency; speculative retry is on (`99p`) | Episodes 4–5 pick the coordinator (`?via=`) and read through each node in turn |
| Hint window | `max_hint_window: 20s` (via `-Dcassandra.settings.max_hint_window`, which needs `-Dcassandra.config.allow_system_properties=true`) | 3 h by default ([hints](https://cassandra.apache.org/doc/5.0/cassandra/managing/operating/hints.html)) | Episode 5 waits the window out (about 25 s) instead of 3 h |
| Hinted handoff off | Episode 4 runs `nodetool disablehandoff` on every node for the test, then re-enables it | On | So the missed write stays missed, as after an outage past the window |
| Pending hints | `system_views.pending_hints` and `nodetool listpendinghints` listed nothing while a hint file sat in `hints/` (observed: they list finished files, not the one being written) | Same software | Episode 5 lists the `hints` directory itself |
| Read repair | Blocking, on a digest mismatch, at consistency above ONE; never at ONE (chance-based background repair was removed in 4.0, [NEWS.txt](https://github.com/apache/cassandra/blob/cassandra-5.0/NEWS.txt), [read repair](https://cassandra.apache.org/doc/5.0/cassandra/managing/operating/read_repair.html)) | Same | Episode 5 |
| Lightweight transactions | `paxos_variant: v1`, the 5.0 default | v2 is available (`cassandra_latest.yaml`) and takes fewer round trips | Episode 6 asserts outcomes, not round trips |
| SAI | Needs `USING 'sai'`: in 5.0 a plain `CREATE INDEX` still makes a legacy index (`default_secondary_index: legacy_local_table`) | Same | Episode 2 says `USING 'sai'` |
| Partition size | `system_views.max_partition_size` reports whole MiB, too coarse here; `partition_size_warn_threshold` is off by default and only logs at flush/compaction | Same | Episode 9 reads `nodetool tablestats` ("Compacted partition maximum bytes") after a flush, against a 1 MiB budget scaled down for test data |
| Latency | Nodes share one machine: inter-node round trips are ~0.1 ms, CPU and disk are shared | Separate machines, real network | Contracts are counts; k6 numbers are ratios and curves |
| Native protocol | **V4**, pinned in `DriverConfig` (see below) | V5 negotiated by default | Nothing here uses V5's additions |

## Things worth knowing that the episodes turned up

- **Protocol V5 and LWT timeouts.** With the driver's default protocol V5, the 50-buyer race sometimes closed a
  connection ("Unexpected error on channel", `IndexOutOfBoundsException` in `FrameCodec.readStreamId`), failing
  every request on it. Cause: under V5, Cassandra 5.0 appends a 2-byte contention count to every CAS write timeout
  ([`ErrorMessage`](https://github.com/apache/cassandra/blob/cassandra-5.0/src/java/org/apache/cassandra/transport/messages/ErrorMessage.java),
  any `CasWriteTimeoutException`), the driver's decoder (native-protocol 1.5.2, `WriteTimeout`) doesn't read it, and
  `FrameCodec` decodes in place, so the 2 bytes are taken for the start of the next frame. `DriverConfig` pins
  protocol V4, which has no contention count; the race then passed 9 runs of 9.
- **A timed-out LWT may have won.** A timeout in the commit phase comes after Paxos has chosen the winner; under V5
  it is even reported as `WriteType.SIMPLE` (`StorageProxy.commitPaxos`). `lwt` settles any timeout with a SERIAL
  read instead of trusting the error.
- **A SERIAL read is a Paxos round too.** Under the same contention it can time out, and in its prepare phase it
  times out as a CAS *write* timeout. `lwt` retries it (a read is safe to repeat).
- **Every replica answers the trace.** `system_traces` is kept with replication factor 2 by default; the schema
  raises it to 3 so a trace can be read at QUORUM while one node is paused.
- **After `docker pause`, wait for the driver too.** Gossip can say "UN" before the driver has a working connection
  again; the test support (`CassandraCluster.restore`) probes each node until three requests in a row succeed.
- **"Range requests on 48 ranges", sent as one.** A query with no partition key covers all 48 token ranges
  (16 tokens × 3 nodes); with three copies on three nodes any two nodes hold every range, so the coordinator merges
  them into one range request per replica. The cost of `ALLOW FILTERING` shows as rows read, not as nodes asked.

## Run it

```bash
./gradlew :key-technologies:cassandra:test          # every passing contract (Testcontainers: three nodes)
./gradlew :key-technologies:cassandra:knownBroken   # watch the ten misuses fail
./gradlew :key-technologies:cassandra:bootRun       # starts this module's compose project, then the app on :8080
```

Infrastructure is this module's own compose project, `ewsb-cassandra`:

```bash
docker compose -f key-technologies/cassandra/compose.yaml up -d --wait
docker compose -f key-technologies/cassandra/compose.yaml down -v
docker compose -f key-technologies/cassandra/compose.yaml exec cassandra-1 nodetool status
docker compose -f key-technologies/cassandra/compose.yaml exec cassandra-1 cqlsh 127.0.0.1 9043
```

| Service | Image | Rack | Host port (CQL) |
|---|---|---|---|
| `cassandra-1` | `cassandra:5.0.9` | r1 | 9043 (9042 is the data-modeling module's) |
| `cassandra-2` | `cassandra:5.0.9` | r1 | 9044 |
| `cassandra-3` | `cassandra:5.0.9` | r2 | 9045 |

All three are seeds (none bootstraps, so they start together), 512 MB heap each, about 3.4 GB of Docker memory in
all. Each serves CQL on its own port and announces `127.0.0.1` (`broadcast_rpc_address`), so the driver on the host
learns all three from `system.peers_v2`. The services carry `org.springframework.boot.ignore`: three Cassandra
service connections would clash, so `spring.cassandra.contact-points` lists them. Tests start the same three
containers (`CassandraCluster`) on a Docker network; a driver `AddressTranslator` (`PortMapTranslator`, tests only)
maps the announced `127.0.0.1:904x` to Testcontainers' ports. The app uses the plain Apache Cassandra Java driver
(4.19.4, Boot-managed `CqlSession`), no Spring Data: consistency levels, coordinators, tracing and the token map are
set and read per statement.

A few requests (`?strategy=` picks the bean; `?via=cassandra-3` picks the coordinator where it matters):

```bash
curl -X POST "localhost:8080/channels/1/messages?strategy=timeuuid-key" -H 'Content-Type: application/json' -d '{"authorId":7,"content":"hi"}'
curl "localhost:8080/authors/7/posts?strategy=by-author"
curl "localhost:8080/profiles/42/replicas?strategy=simple-strategy"            # [{"node":"cassandra-1","rack":"r1"},...]
curl -X PUT "localhost:8080/users/9/display-name?strategy=quorum" -H 'Content-Type: text/plain' -d 'Grace'
curl "localhost:8080/users/9/display-name?strategy=one&via=cassandra-3"
curl -X POST "localhost:8080/events/5/seats/A-1/hold?strategy=lwt" -H 'Content-Type: application/json' -d '{"buyer":1}'   # 201, then 409
curl -X POST "localhost:8080/queues/q1/take?strategy=cursor"
curl "localhost:8080/events/77/venue?strategy=section-summary"
curl -X POST "localhost:8080/channels/synthetic?strategy=channel-bucket&days=40"  # a made-up 40-day channel; returns its id
```

| Endpoint | Episode |
|---|---|
| `POST /channels/{id}/messages?strategy=` (body `authorId`, `content`), `GET /channels/{id}/messages?strategy=&limit=` | 1 |
| `POST /authors/{id}/posts?strategy=` (body `channelId`, `content`), `GET /authors/{id}/posts?strategy=&limit=` | 2 |
| `PUT /profiles/{id}?strategy=` (body: name), `GET /profiles/{id}?strategy=&via=`, `GET /profiles/{id}/replicas?strategy=` | 3 |
| `PUT /users/{id}/display-name?strategy=&via=` (body: name), `GET /users/{id}/display-name?strategy=&via=` | 4, 5 |
| `POST /events/{id}/seats/{seat}/hold?strategy=` (body `buyer`; 201 or 409), `GET /events/{id}/seats/{seat}/hold?strategy=` | 6 |
| `POST /queues/{id}/jobs?strategy=` (body: payload), `POST /queues/{id}/take?strategy=` (204 when empty) | 7 |
| `POST /events/{id}/tickets?strategy=`, `POST /events/{id}/sections/{s}/seats/{seat}/sell?strategy=`, `GET /events/{id}/venue?strategy=`, `GET /events/{id}/sections/{s}?strategy=` | 8 |
| `POST /events/{id}/load?strategy=` (body: tickets; returns requests, warnings, coordinators) | 8b |
| `POST /channels`, `POST /channels/{id}/history?strategy=`, `GET /channels/{id}/history?strategy=&before=&limit=`, `POST /channels/synthetic?strategy=&days=&perDay=` | 9 |

## Results

k6 scripts are in [`load-tests/cassandra`](../../load-tests/cassandra): `consistency.js` (4), `seats.js` (6),
`jobs.js` (7), `load.js` (8b), `channels.js` (9). `measure.sh` runs the sweeps and prints one table each; partition
sizes are what `nodetool tablestats` reports after a flush.

Measured 2026-12-12 with `measure.sh` (20 s per run) against `bootRun` and a fresh compose project, on an Apple M1
Pro (10 cores, 32 GB), macOS 26.5.2, Docker Desktop with 10 CPUs and 12.7 GB, JDK 25.0.1, k6 2.4.0. Three Cassandra
nodes with 512 MB heaps, the app and k6 all share the machine, so read ratios and trends, not absolute numbers. The
1-minute load average was 7.9 before `bootRun` started and 19 when the sweep did (other apps were running).
Throughput counts only requests that finished inside the 20 s (`done_in_window`): k6 lets requests in flight finish
afterwards, so that none runs into the next measurement. Four earlier sweeps (earlier versions of the scripts) gave
the same ratios; their range is noted per table. A sweep at load average 47 disagreed with all of them and isn't used.

**Episode 4: rename, then read straight back, every node up** (closed loop; a cycle is one write and one read)

| users | strategy | cycles/s | vs `one` | write p50 / p99 ms | read p50 / p99 ms | stale reads |
|---:|---|---:|---:|---:|---:|---:|
| 8 | `one` | 847 | 1.00 | 3.5 / 20.8 | 3.6 / 20.8 | 286 (**1.69%**) |
| 8 | `quorum` | 845 | 1.00 | 3.8 / 14.0 | 4.1 / 15.8 | 0 |
| 32 | `one` | 3,445 | 1.00 | 4.0 / 13.8 | 4.1 / 13.7 | 706 (**1.02%**) |
| 32 | `quorum` | 2,510 | 0.73 | 5.1 / 22.8 | 5.5 / 25.9 | 0 |
| 128 | `one` | 5,242 | 1.00 | 10.3 / 40.9 | 10.4 / 39.7 | 1,296 (**1.23%**) |
| 128 | `quorum` | 3,594 | 0.69 | 13.1 / 66.4 | 14.5 / 78.0 | 0 |

No node was down. At ONE/ONE about one read in a hundred still missed the write the same user had just made
(0.9–1.7% in every sweep): the write was acknowledged by one replica, and the read went to another before the mutation
reached it. QUORUM/QUORUM never did. Its price: 0.69–0.84 of `one`'s throughput at 32 and 128 users over the sweeps;
at 8 users the machine's noise is as large as the difference (0.58–1.00).

**Episode 6: hold a fresh seat** (no contention: every hold is a new partition)

| users | `read-then-write` holds/s | `lwt` holds/s | `lwt` ÷ `read-then-write` | `lwt` p50 / p99 ms |
|---:|---:|---:|---:|---:|
| 8 | 938 | 672 | 0.72 | 10.6 / 28.7 |
| 32 | 2,917 | 2,328 | 0.80 | 11.9 / 39.2 |
| 128 | 5,114 | 3,413 | 0.67 | 31.0 / 126.6 |

An uncontended LWT costs a fifth to nearly half of the throughput (0.55–0.81 over five sweeps, the gap widest at 128
users). Its trace shows why: four exchanges between the replicas (prepare/promise, the read for the condition,
propose/accept, commit) where `read-then-write` has two requests. On one machine those exchanges are cheap (~0.1 ms),
so most of each request is the app and the client round trip. How the ratio moves with real network latency between
the replicas isn't measured here (added latency with Toxiproxy or `tc` would be the way to find out).

**Episode 7: one consumer takes 5,000 jobs** (take p50 in ms, by jobs already taken)

| strategy | 0–1k | 1k–2k | 2k–3k | 3k–4k | 4k–5k |
|---|---:|---:|---:|---:|---:|
| `delete-and-scan` | 9.6 | 11.6 | 12.1 | 12.9 | 13.6 |
| `cursor` | 18.0 | 17.9 | 18.0 | 18.2 | 18.4 |

`delete-and-scan` slows by about 1 ms per 1,000 tombstones behind the head; `cursor` stays flat. At this size the
cursor is still slower: it makes four requests per take (read cursor, read job, move cursor, delete) to the other's
two. From the slope the lines cross at about 8,000–9,000 jobs taken, and from 100,000 tombstones
(`tombstone_failure_threshold`) Cassandra refuses `delete-and-scan`'s read outright, until compaction drops the
tombstones after `gc_grace_seconds` (10 days). (The cursor also waits out its 5 s settle time before a job can be
taken; the script lets the queue settle before it starts taking.)

**Episode 8b: load a 10,000-ticket venue into a fresh event**

| loaders | strategy | rows/s | request p50 / p99 ms | warnings |
|---:|---|---:|---:|---:|
| 1 | `unlogged-batch` | 95,000 | 85 / 315 | 38,000 (every batch) |
| 1 | `token-aware` | **145,500** | 52 / 193 | 0 |
| 4 | `unlogged-batch` | 100,500 | 358 / 688 | 40,200 |
| 4 | `token-aware` | **220,000** | 162 / 353 | 0 |

Batching itself is fast here (a first version of `token-aware` sent one insert per row and loaded only 24,500–36,000
rows/s). What matters is what is in the batch: grouped by partition, batches load **1.5–2.2×** faster than the same
batches cut across partitions (1.5–1.7× with one loader, 1.7–2.2× with four, over three sweeps), with nothing
forwarded and no warnings.

**Episode 9: the latest page of 50, as the channel ages** (250 messages a day, 8 users)

| channel age | strategy | pages/s | p50 / p99 ms | largest partition |
|---:|---|---:|---:|---:|
| 10 days | `channel-partition` | 1,358 | 4.7 / 26.4 | 444 KiB |
| 10 days | `channel-bucket` | 1,458 | 4.6 / 17.7 | 308 KiB |
| 40 days | `channel-partition` | 1,511 | 4.6 / 16.5 | 1,592 KiB |
| 40 days | `channel-bucket` | 1,519 | 4.5 / 16.7 | 444 KiB |
| 160 days | `channel-partition` | 1,488 | 4.6 / 18.3 | **6,843 KiB** |
| 160 days | `channel-bucket` | 1,550 | 4.4 / 17.1 | **444 KiB** |

The latest page costs the same either way: a slice from the top of a partition reads 50 rows however big the
partition is. What grows is the partition: one per channel grows with the channel's age (6.8 MB at 160 days, and on
without end), while a 10-day bucket stops at ten days of messages. The cost of a big partition shows up in
compaction, repair, streaming and heap, none of which a page read measures; Discord hit them at hundreds of
megabytes. (Sizes are `nodetool tablestats` histogram buckets after a major compaction, so they move in steps.)

## Used in / links to the pattern modules

- **data-modeling**: episodes 7 and 7b are its Cassandra episodes (table per query, month buckets) on one node;
  episode 2 here is the same query-first design, and episode 9 is its 7b bucketing in Discord's form.
- **consistent-hashing**: episode 3 is its episode 5 (`next-points` vs `distinct-nodes`) done by Cassandra's
  replication strategies, with racks as the thing to keep apart; its episodes 1–3 are the ring and vnodes.
- **contention**: episode 6 is its conditional-write and `for-update` lesson as an LWT; episode 6's
  `read-then-write` is its naive strategy.
- **dynamodb**: episode 1 is its `timestamp-key` / `uuidv7-key`; episode 6 is its `ConditionExpression`; episode 4
  shows the stale read DynamoDB Local could not.
- **postgres** (episodes 9, 9b) and **scaling-reads**: episode 4 is the stale replica read, with the overlap rule
  (R + W > N) instead of an LSN check.
- **long-running-tasks**: episode 7 is why a job queue doesn't belong in a Cassandra table.
- **scaling-writes**: episode 8b is its batching lesson with the opposite conclusion for Cassandra: batch per
  partition, not across them.

## Known limits

- One datacenter: `LOCAL_QUORUM`, `EACH_QUORUM` and cross-DC replication are not shown.
- `section-summary`'s summary row is recomputed from the section on each sale; two sales in one section at once can
  race on it (a lost update). Browsing tolerates it (the lesson's point); checkout uses an LWT.
- `cursor` assumes one consumer per queue, and that minting a job's id, inserting it and the clock skew between
  producers take less than `ewsb.jobs.settle` (5 s); a job takes that long to become takeable.
- `channel-bucket` steps back one bucket at a time, so a channel silent for months costs one read per empty bucket.
  data-modeling 7b keeps a set of non-empty months to jump over them.
- No anti-entropy repair (`nodetool repair`): episode 5 repairs one key by reading it.
- Protocol V5 is avoided rather than explained (see above).

## Further reading

- [Hello Interview: Cassandra deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/cassandra)
  — the lesson this module was planned from (study material; nothing here is copied from it).
- Lakshman and Malik, [Cassandra: A Decentralized Structured Storage System](https://dl.acm.org/doi/10.1145/1773912.1773922) (2010).
- Apache Cassandra 5.0 docs: [data modeling](https://cassandra.apache.org/doc/5.0/cassandra/developing/data-modeling/index.html),
  [dynamo architecture (ring, replication, consistency)](https://cassandra.apache.org/doc/5.0/cassandra/architecture/dynamo.html),
  [storage engine](https://cassandra.apache.org/doc/5.0/cassandra/architecture/storage-engine.html),
  [hints](https://cassandra.apache.org/doc/5.0/cassandra/managing/operating/hints.html),
  [read repair](https://cassandra.apache.org/doc/5.0/cassandra/managing/operating/read_repair.html),
  [compaction and tombstones](https://cassandra.apache.org/doc/5.0/cassandra/managing/operating/compaction/index.html),
  [SAI](https://cassandra.apache.org/doc/5.0/cassandra/developing/cql/indexing/sai/sai-overview.html),
  [lightweight transactions](https://cassandra.apache.org/doc/5.0/cassandra/developing/cql/dml.html).
- Discord, [How Discord stores billions of messages](https://discord.com/blog/how-discord-stores-billions-of-messages) (2017).
