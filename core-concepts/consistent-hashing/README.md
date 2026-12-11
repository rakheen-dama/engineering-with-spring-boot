# Consistent hashing: where a key lives when the cluster changes

Once data is spread over several servers, every key needs a rule that names its server, and that rule has to survive
servers joining and leaving. This module measures how much each rule moves when the membership changes, how evenly
it spreads keys and traffic, and whether a dead server takes data with it.

The scenario is a cache of product pages spread over six standalone Redis servers (`node-1` .. `node-6`). The servers
know nothing about each other: the app decides which one holds each key, the way client-side sharded caches
(memcached clients, Twemproxy) do. This isn't Redis Cluster; episode 3 borrows its slot idea.

## Episodes

Each episode states a requirement, puts the options behind one interface (selected with `?strategy=`), and checks
every option against the same contract. ❌ options break the requirement; their tests are tagged `known-broken`.

| # | Episode | Options | Requirement (the contract's bound) | Status |
|---|---|---|---|---|
| 1 | Growing and shrinking | `modulo` ❌, `ring`, `ring-vnodes`, `slots` | When the membership changes, a key changes owner only if it moves **to** the node that joined (4 → 5) or **from** the node that left (4 → 3). Nodes that stay **never swap keys** | ✅ |
| 2 | Virtual nodes | `ring` ❌, `ring-vnodes`, `slots` | With 5 nodes, the busiest holds **≤ 1.25×** the mean. When a node leaves, no survivor takes **more than half** of its keys, and **at least 3 of 4** survivors take some | ✅ |
| 3 | Fixed slots instead of a ring | `ring-vnodes` ❌, `slots` | Every node holds its fair share **to within ±5%**, with 4 nodes and again after growing to 5. The price, reported: a **16,384-entry table** that every client must hold and agree on | ✅ |
| 4 | Hot keys: keys are balanced, traffic isn't | `plain` ❌, `hot-replicas` (✅ reads, ❌ writes), `hot-salted` (✅ writes, ❌ reads) | 10,000 requests, 90% on one counter: no node handles more commands than **40% of the requests**, so one request turned into many commands counts against the option. Every count read back is exact | ✅ |
| 5 | Copies on the ring: a node dies, nothing moves | `next-points` ❌, `distinct-nodes` | Two copies of every key; node-3 stops answering (`docker pause`). **Every key** is still readable and **no node is written to**. An empty server then takes node-3's place: the repair copies it **exactly the keys node-3 held** and writes nowhere else | ✅ |

Episode 4's ❌ option is called `plain`, not `ring-vnodes` as in the plan: bean names are shared across the whole
application context, and `ring-vnodes` is already the episode 1–3 placement. It is that same placement, with no
hot-key handling.

## How it is built

- **Placements are pure functions.** `Placement.layout(members)` returns a `Layout` that answers `owner(key)`;
  `resize(current, members)` gives the layout after a change. Every hash is the first 8 bytes of MD5, as ketama
  does, so placements are the same in every JVM and every run.
  - `modulo`: `hash(key) mod N`.
  - `ring`: `HashRing` with one point per node at `hash("node-1#0")`. A key belongs to the first point at or after
    its own hash, wrapping around.
  - `ring-vnodes`: the same ring with 128 points per node (`node-1#0` .. `node-1#127`).
  - `slots`: a 16,384-entry table. The key's slot is `CRC16(key) mod 16384`, the function Redis Cluster uses (taken
    from Lettuce's `SlotHash`). Slots start as contiguous ranges. On a change, each member keeps its slots up to its
    new fair share, and the rest are dealt round-robin to members below theirs.
- **Measured by the nodes themselves.** After a change, each contract reads every key once, cache-aside: one `MGET`
  per batch from the key's new owner, with misses loaded from the "database" and `MSET` back. Redis counts every key
  of an `MGET` as a hit or a miss, so each node's `keyspace_misses` (`INFO stats`) is the number of keys that are
  not where the new layout looks for them. Balance is `DBSIZE` per node. Episode 4 counts `get` and `incr` calls
  per node (`INFO commandstats`); episode 5 counts `set`, `mset` and `restore`. Each contract starts from `FLUSHALL`
  and `CONFIG RESETSTAT`.
- **A real failure.** Episode 5 pauses node-3's container (`docker pause`): the server stops answering but its
  connections stay open, which is what a crashed or cut-off machine looks like to a client. A command to it fails
  after `ewsb.command-timeout` (1 s in tests), and the caller then marks the node down (`CacheNodes.markDown`), as
  a failure detector would. For the replacement, the name `node-3` (and so its 128 points on the ring) is pointed at
  node-6's empty server, as Cassandra does when you replace a dead node under its old identity. `ReplicatedStore.repair`
  then scans the survivors and copies (`DUMP` / `RESTORE`) each key whose replicas include node-3, from its first live
  copy only.
- **No timings.** Every contract asserts a count. Each one also prints its numbers (`[result] ...`, kept in the
  test-results XML), so the passing options' numbers below come from the same runs.
- **The simulation** (`./gradlew :core-concepts:consistent-hashing:simulate`, tag `simulation`, no Docker) routes
  200,000 keys in memory and sweeps cluster size and points per node. Its assertions only check the shape of the
  results; the tables below are its output.

## Results

Contract numbers from the test runs on an Apple M1 Pro (32 GB, macOS 26.5.2), Redis 8.12.1 in Docker, 20,000 keys.
All numbers are counts, so they don't depend on the machine. Placement is deterministic, so they repeat exactly.

| # | Option | What happened |
|---|---|---|
| 1 | `modulo` ❌ | 4 → 5: **15,903 of 20,000 keys missed (79.5%)**, about 3,000 on *each* old node: keys moving between nodes that were already there. 4 → 3: **15,011 missed (75.1%)** although the node that left held only 4,974 |
| 1 | `ring` | 4 → 5: misses only on node-5, but **11,029 (55.1%)**: its one point landed with a huge arc behind it. 4 → 3: exactly node-2's **1,242** keys, all to node-4 |
| 1 | `ring-vnodes` | 4 → 5: **3,929 (19.6%)**, all on node-5. 4 → 3: exactly node-2's **5,341**, spread over the three survivors (1,736 / 2,312 / 1,293) |
| 1 | `slots` | 4 → 5: **3,973 (19.9%)**, all on node-5. 4 → 3: exactly node-2's **5,000**, spread 1,588 / 1,720 / 1,692 |
| 2 | `ring` ❌ | Keys per node **5,574 / 1,242 / 284 / 1,871 / 11,029**: the busiest holds **2.76×** the mean. node-3 leaves with 284 keys and **all 284** go to node-1 |
| 2 | `ring-vnodes` | 4,063 / 3,961 / 4,265 / 3,782 / 3,929: busiest **1.07×** the mean. node-3's 4,265 keys go 727 / 1,280 / 1,430 / 828 to the four survivors |
| 2 | `slots` | 4,006 / 3,997 / 4,016 / 3,981 / 4,000: **1.00×**. node-3's 4,016 keys go 999 / 992 / 1,014 / 1,011 |
| 3 | `ring-vnodes` ❌ | 4 nodes, fair share 5,000: **5,015 / 5,341 / 5,288 / 4,356**. node-4 is **12.9%** short and node-2 6.8% over. Routing entries: 4 names |
| 3 | `slots` | 4 nodes: **5,000** each. 5 nodes: 4,006 / 4,002 / 4,006 / 4,013 / 3,973, all within 0.7%. Routing entries: **16,384** |
| 4 | `plain` ❌ | Read-heavy and write-heavy alike, **9,170 of 10,000** commands land on node-2, the hot counter's owner |
| 4 | `hot-replicas`, reads | 3 copies on distinct nodes, reads round-robin: **3,170 / 3,250 / 3,190** on the copies' nodes, 10,000 commands for 10,000 requests |
| 4 | `hot-replicas` ❌ writes | Every like goes to all 3 copies: **10,000 requests become 28,000 commands**, and each copy's node handles about **9,200** |
| 4 | `hot-salted`, writes | 16 sub-keys, one per like round-robin: busiest node **3,566** (it holds 6 of the 16 sub-keys); 10,000 commands; the total adds up to exactly 9,000 |
| 4 | `hot-salted` ❌ reads | Every read fetches all 16 sub-keys: **10,000 requests become 145,000 commands**, and node-4 alone handles **54,190** |
| 5 | `next-points` ❌ | node-3 (7,296 keys) stops answering: **942 keys (4.7%) cannot be read**: both of their "copies" were on node-3 (e.g. `product:6`, replicas `[node-3, node-3]`). The repair can copy only **6,354** to the replacement; the other 942 are gone |
| 5 | `distinct-nodes` | node-3 (8,124 keys) stops answering: **0** unreadable, and **0** writes on the survivors (nothing in the read path writes, so that check guards the design rather than catching a bug). The repair writes **8,124** keys to the replacement and **0** anywhere else |

### The sweep: 200,000 keys, in memory

**Keys moved when N grows to N + 1.** Modulo matches its prediction to the decimal; so do slots. `ring-vnodes` is
close. One point per node is a lottery: 66%, 9%, 56%, 0.3%.

| N → N+1 | modulo | predicted N/(N+1) | ring | ring-vnodes | slots | predicted 1/(N+1) |
|---|---|---|---|---|---|---|
| 2 → 3 | 66.5% | 66.7% | 66.3% | 31.9% | 33.3% | 33.3% |
| 3 → 4 | 75.0% | 75.0% | 9.2% | 21.9% | 24.9% | 25.0% |
| 4 → 5 | 80.0% | 80.0% | 55.7% | 19.6% | 20.0% | 20.0% |
| 8 → 9 | 88.9% | 88.9% | 0.3% | 11.2% | 11.1% | 11.1% |
| 16 → 17 | 94.1% | 94.1% | 4.8% | 5.2% | 5.9% | 5.9% |

**Balance with 5 nodes against points per node.** A node's share of the ring is the sum of the arcs ending at its
points. With N nodes of v points each at random positions, that sum follows a Beta(v, (N−1)v) distribution, whose
spread (standard deviation over mean) is √((N−1)/(N·v+1)): roughly 1/√v. Five nodes are too few to estimate a spread
from, so those columns average 100 clusters with different node names. The second column is this module's own cluster.
The averages sit a little under the prediction: a spread estimated from only five nodes comes out slightly low
on average.

| points per node | node-1..5, busiest / mean | 100 clusters: mean busiest / mean | 100 clusters: mean spread | predicted spread |
|---|---|---|---|---|
| 1 | 2.79 | 2.35 | 82.0% | 81.6% |
| 4 | 1.33 | 1.64 | 41.6% | 43.6% |
| 16 | 1.11 | 1.31 | 21.5% | 22.2% |
| 64 | 1.17 | 1.16 | 10.5% | 11.2% |
| 128 | 1.08 | 1.10 | 7.3% | 7.9% |
| 256 | 1.08 | 1.07 | 5.2% | 5.6% |
| 1,024 | 1.04 | 1.04 | 2.6% | 2.8% |
| slots (16,384), sequential ids | 1.00 | – | 0.2% | – |
| slots (16,384), random UUIDs | 1.01 | – | 0.4% | – |

The slot table's evenness isn't luck with sequential ids: random UUIDs spread just as well. The 0.4% that is left is
the randomness of 40,000 keys per node (√(1/40,000) = 0.5%).

**`next-points`: keys whose two copies land on one node.** With v points per node, the point after a key's first
point belongs to the same node with probability (v−1)/(N·v−1), about 1/N. With one point per node it never does,
which is why this bug appears only once you add virtual nodes.

| nodes | points per node | both copies on one node | predicted |
|---|---|---|---|
| 5 | 1 | 0.0% | 0.0% |
| 5 | 16 | 21.1% | 19.0% |
| 5 | 128 | 20.4% | 19.9% |
| 5 | 1,024 | 21.2% | 20.0% |
| 10 | 1 | 0.0% | 0.0% |
| 10 | 16 | 7.8% | 9.4% |
| 10 | 128 | 10.2% | 9.9% |
| 10 | 1,024 | 9.9% | 10.0% |

At 5 nodes and 128 points, about a fifth of the keys have both copies on one node. A fifth of *those* live on any
given node, so losing one node loses about 4% of all keys: episode 5's 942 of 20,000.

**What every client must hold and agree on, 5 nodes.**

| option | routing entries | derived locally |
|---|---|---|
| modulo | 5 | – |
| ring | 5 | 5 ring points from the names |
| ring-vnodes | 5 | 640 ring points from the names |
| slots | 16,384 | – |

### What the numbers say

- **Modulo ties every key to N.** Change N and a key keeps its node only if `hash mod N` and `hash mod N+1` happen
  to agree, which is 1 time in N+1. The rest move, mostly between servers that were there all along. For a cache that
  means about 80% misses at once, all landing on the database.
- **A ring ties a key to its neighbourhood.** A joining node takes keys only from the arcs it lands in; a leaving node
  gives away only its own. Nothing else changes owner, whatever the cluster size.
- **One point per node gives you the property but not the balance.** The arcs are random, so one node can own 55% of
  the ring and another 1.4%. When a node leaves, its whole arc goes to the one node clockwise of it.
- **Virtual nodes shrink the spread by roughly 1/√v.** The spread is a standard deviation (relative to the mean), not a
  bound: at 128 points it is about 7–8%, and single nodes land further out (episode 3's node-4 is 12.9% short). A
  leaving node's keys spread over every survivor. Bringing the spread down to 2.6% (measured; 2.8% predicted) takes
  1,024 points per node, and every extra point is one more range to track (Cassandra's docs discuss this cost when
  choosing `num_tokens`).
- **A slot table makes balance a decision, not a probability.** The price is state: a ring is derived from a list of
  names, while a slot table is 16,384 entries that every client and server must hold and agree on, and must update in
  step when a slot moves. Redis Cluster keeps that table in every node and redirects clients that are behind
  (`MOVED`); the [redis](../../key-technologies/redis) module shows it.
- **Even keys are not even traffic.** No placement helps when 90% of requests name one key. For a key that is read a
  lot, keep copies on several nodes and spread the reads; for a counter that is written a lot, split it into sub-keys
  and spread the writes. Each fix is wrong for the other job: copies multiply writes (28,000 commands), and sub-keys
  multiply reads (145,000).
- **Copies are what make failures cheap.** With two copies on distinct nodes, a dead node costs nothing but a timeout:
  reads use the other copy and no data moves. Data moves only when capacity is restored, and then only the dead node's
  share. The copies must be on distinct *servers*: with virtual nodes, "the next point on the ring" is the same server
  about 1 time in N.

## Covered elsewhere

Every idea in the lesson has an episode here. These modules go deeper:

| Idea | Here | Deeper treatment |
|---|---|---|
| Modulo moves almost everything | Episode 1 | [real-time-updates](../../engineering-patterns/real-time-updates) episode 7 (3 → 4 app instances moves 142 of 200 rooms' owners); [scaling-writes](../../engineering-patterns/scaling-writes) episode 7 (resharding live: in what order to route and move the data) |
| A hash ring with virtual nodes | Episodes 1–2 | [real-time-updates](../../engineering-patterns/real-time-updates) episode 7 (ring-based room ownership, with redirects to the owner) |
| Fixed hash slots | Episode 3 | [redis](../../key-technologies/redis) episode 10 (a real Redis Cluster: slots, `CROSSSLOT`, hash tags); [scaling-writes](../../engineering-patterns/scaling-writes) episode 7 (`slot-migration`) |
| Hot keys: copies and splitting | Episode 4 | [redis](../../key-technologies/redis) episode 10 (`hot-copies`); [scaling-reads](../../engineering-patterns/scaling-reads) episode 8 (fan-out); [scaling-writes](../../engineering-patterns/scaling-writes) episode 8 (`hot-split`); [flink](../../key-technologies/flink) episode 8 (`salted`) |
| Replicas and failover | Episode 5 (placement of copies) | [redis](../../key-technologies/redis) episode 5 and [postgres](../../key-technologies/postgres) episode 9 (primary/replica: what an asynchronous copy loses) |
| Adaptive rebalancing (moving a hot range off a node) | Not built | Operational; DynamoDB does it for you. One line in the lesson |

## Known limits

- Membership is a list the app is given (`ewsb.members`, `POST /cluster/members`). Real systems must agree on it
  (gossip, ZooKeeper, a config service); a planned ZooKeeper module covers that agreement.
- Failure detection is minimal: the first failed command marks a node down, and only `replace` brings it back.
- The repair runs only when a replacement takes a dead node's name. Adding a *new* name would also shift which nodes
  hold copies near its points, and that re-replication isn't built.
- After a membership change the old owners keep stale copies of moved keys. A real cache would let them expire (TTL)
  or be evicted; none is set here.
- Hot keys are configured (`ewsb.hot.keys`), not detected. `hot-replicas` writes its copies one after another: a
  failure in between leaves them unequal.
- The ring's numbers depend on the node names. Every run is the same, but another set of names gives other lumps;
  the sweep's 100-cluster averages show the typical case.

## Run it

```bash
./gradlew :core-concepts:consistent-hashing:test          # every ✅ option
./gradlew :core-concepts:consistent-hashing:knownBroken   # the ❌ options fail (8 classes)
./gradlew :core-concepts:consistent-hashing:simulate      # the sweep tables above, no Docker
./gradlew :core-concepts:consistent-hashing:bootRun       # starts compose.yaml (ewsb-consistent-hashing: Redis on 6391-6396)
```

With the app running, episode 1 by hand (swap `modulo` for `ring`, `ring-vnodes` or `slots`):

```bash
curl -X POST 'localhost:8080/cluster/fill?strategy=modulo&keys=20000'          # 4 nodes, 20,000 product pages
curl -X POST 'localhost:8080/cluster/members?strategy=modulo' \
  -H 'Content-Type: application/json' -d '["node-1","node-2","node-3","node-4","node-5"]'
curl -X POST 'localhost:8080/cluster/read-all?strategy=modulo&keys=20000'      # misses per node
curl 'localhost:8080/cache/product:7?strategy=slots'                           # which node owns one key
```

Measured with these endpoints under bootRun: modulo **15,903** misses spread over all five nodes, `ring-vnodes`
**3,929** and `slots` **3,973**, all on node-5. These are the contracts' numbers.

## Further reading

- [Hello Interview: Consistent Hashing](https://www.hellointerview.com/learn/system-design/core-concepts/consistent-hashing):
  the lesson this module is built from (study material; nothing here is copied from it).
- Karger et al., *Consistent Hashing and Random Trees*, STOC 1997: the original ring.
- DeCandia et al., [*Dynamo: Amazon's Highly Available Key-value Store*](https://www.allthingsdistributed.com/files/amazon-dynamo-sosp2007.pdf),
  SOSP 2007: virtual nodes (section 4.2) and the preference list that skips positions so copies land on distinct
  physical nodes (section 4.3), episode 5's `distinct-nodes`.
- [Redis Cluster specification: key distribution and hash slots](https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/).
- [Apache Cassandra: Dynamo-style data distribution and virtual nodes](https://cassandra.apache.org/doc/latest/cassandra/architecture/dynamo.html).
- Martin Kleppmann, *Designing Data-Intensive Applications*, chapter 6 (Partitioning): why "consistent hashing" is
  used loosely, and fixed partitions as the common alternative.
