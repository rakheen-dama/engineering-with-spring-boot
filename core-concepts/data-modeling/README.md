# Data modeling: decisions that are hard to undo

A schema decides what a change costs, what can go wrong when two requests meet, and which queries stay cheap as the
data grows. This module takes the schema choices a design makes (the key, the constraints, the indexes, whether to
store a fact once or copy it, embed or reference, the shard key, a wide-column table's keys) and measures where each
wrong option breaks a stated requirement.

The scenario is a small marketplace in Postgres: users who sell and buy, listings, reviews, favourites and orders.
Each option has its own Postgres schema (`email_key.users`, `surrogate_key.users`, ...), so the SQL on screen names
the option it belongs to. Episodes 7 and 7b model the same listings in Cassandra, a wide-column store, with one
keyspace per option in the same way.

## Episodes

Each episode states a requirement, puts the options behind one interface (selected with `?strategy=`), and checks
every option against the same contract. ❌ options break the requirement on purpose; their tests are tagged
`known-broken`.

| # | Episode | Options | Requirement (the contract's bound) | Status |
|---|---|---|---|---|
| 1 | Which key? | `email-key` ❌, `surrogate-key` | A user changes their email: **1 row** written, and their 300 listings and 200 reviews still belong to them | ✅ |
| 2 | Let the database say no | `app-checks` ❌, `db-constraints` | 50 concurrent "favourite" clicks leave **exactly 1** favourite. A review written while its listing is deleted leaves **0** orphans. An import job writing plain SQL adds **0** invalid listings (price ≤ 0, unknown seller) | ✅ |
| 3 | Index the endpoint | `no-index` ❌, `seller-id` ❌, `seller-id-created-at` | `GET /sellers/{id}/listings` (20 newest of a seller's 2,000) reads **≤ 21 rows** and needs **no Sort** | ✅ |
| 4 | Store it once | `copied-name` ❌, `normalized` | A seller with 500 listings renames themselves: **1 row** written, and a listing created during the rename shows the new name (**0** stale cards) | ✅ |
| 4b | Copy on purpose: snapshots | `live-price` ❌, `snapshot-price` | After a price change, an earlier order still totals **what the buyer paid** | ✅ |
| 5 | Embed or reference | `embedded` ❌, `referenced` | Adding a review costs **≤ 2 kB of WAL** on a listing with 10 reviews and on one with 1,000 | ✅ |
| 6 | Pick the shard key | `by-time` ❌, `by-seller` | The last hour's 2,000 new listings spread so the busiest of 4 shards takes **≤ 1.5×** the average, and a seller's shop asks **1 shard** | ✅ |
| 7 | Wide-column: a table per query | `sql-shaped` ❌, `table-per-query` | In Cassandra, the shop page and the category page (20 newest of 10,000 listings) are each **one single-partition query reading ≤ 21 rows**, no scan | ✅ |
| 7b | Wide-column: a partition that never stops growing | `seller-partition` ❌, `seller-month` | One seller posts 120,000 listings in a year: **no partition holds more than 20,000 rows**, and their shop page still reads **≤ 2 partitions** | ✅ |

## How it is built

- **Measured by Postgres itself.** `db/Cost` runs a piece of work in one transaction and reports:
  - **rows written** in the option's schema, from
    [`pg_stat_xact_user_tables`](https://www.postgresql.org/docs/18/monitoring-stats.html). That view also keeps
    the counts of the connection's earlier transactions until they are flushed, so `Cost` takes a reading at the
    start of the transaction and reports the difference. Foreign-key cascades count too: they run as ordinary updates.
  - **bytes of WAL**, the difference in `pg_current_wal_insert_lsn()` across the commit. That position belongs to
    the whole server, so the figure is exact only when nothing else writes: the tests run one thing at a time with
    autovacuum off. The `walBytes` the endpoints return under `bootRun` are approximate.

  `db/Explain` runs a query under `EXPLAIN (ANALYZE, FORMAT JSON)` and reports the rows each scan read and whether
  there was a Sort.
- **Races happen every run.** `race/WriteGate` is called by an option just before it writes. In the app it does
  nothing. The test bean `HeldGate` holds the write until the test lets it go, so "check, then something else
  happens, then write" happens on every run instead of now and then. Both options in an episode wait at the same
  point.
- **No timings.** Every contract asserts a count: rows, WAL bytes, plan nodes, shards asked.
- **Test Postgres** runs with `autovacuum=off`, `checkpoint_timeout=1h` and `max_wal_size=10GB`. Background writes
  would add to episode 5's WAL count, and so would a checkpoint, which makes the next change to each page log a full
  8 kB copy of it.
  Migrations `ANALYZE` what they load.
- **Episode 6's shards** are four databases (`data_modeling_shard_0` to `_3`) on the same server, each with its own
  pool and Flyway run (`db/shard`). The app creates them at startup, as scaling-writes does. Every read a request
  makes goes through `Shards.reader(shard)`, which counts it, so the contract counts the shards actually read rather
  than the ones an option says it needs. Where rows land and how many shards a query reads are real; the separate
  machines are not.
- **Episodes 7 and 7b run on Cassandra 5.0** (one node), through the plain Java driver: Boot's `CqlSession`, no
  Spring Data, so the CQL is on screen. There is no Flyway for Cassandra; `CassandraSchema` runs `cql/schema.cql` at
  startup (every statement `IF NOT EXISTS`). Options run their CQL through `widecolumn/Cql`, whose `traced(...)`
  turns on Cassandra's [query tracing](https://cassandra.apache.org/doc/5.0/cassandra/managing/tools/cqlsh.html#tracing)
  for the statements a piece of work runs. The test helper `Trace` reads the events from `system_traces` and counts
  what Cassandra did: "Executing single-partition query" (one partition), "Executing seq scan" (a scan over
  partitions) and "Read N live rows". Episode 7b's partition sizes are `count(*)` per partition, also computed by
  Cassandra. Tests start Postgres and Cassandra side by side; Cassandra takes about 50 s to accept CQL.

## Results

Measured by the contract tests and the endpoints on an Apple M1 Pro (32 GB, macOS 26.5), Postgres 18.7 in Docker.
All numbers are counts, so they don't depend on the machine.

| # | Option | What happened |
|---|---|---|
| 1 | `email-key` ❌ | Changing one address wrote **501 rows** (the user, 300 listings, 200 reviews: `ON UPDATE CASCADE` rewrites every row that holds the old address) and **200 kB** of WAL. Without the cascade the change is refused outright (`foreign_key_violation`) |
| 1 | `surrogate-key` | **1 row**, **408 bytes** of WAL. The address is in one row; everything else points at the id |
| 2 | `app-checks` ❌ | 50 held clicks all passed "not yet favourited": **50 rows**, every caller told ADDED. The review passed "listing exists", the listing was deleted, the review was written: **1 orphan**. The import job added **both** invalid listings |
| 2 | `db-constraints` | **1** favourite (the `(user_id, listing_id)` primary key, `ON CONFLICT DO NOTHING`). The review got `foreign_key_violation`: REFUSED, **0** orphans. The import job's rows were refused by the CHECK and the foreign key |
| 2 | price of a foreign key | Inserting 1,000 reviews made **1,000** primary-key lookups on `listings` and **1,000** on `users` (`ForeignKeyCostTest`): one per foreign key per row |
| 3 | `no-index` ❌ | Parallel Seq Scan of **200,000 rows**, then a Sort |
| 3 | `seller-id` ❌ | Bitmap Index Scan finds the seller's **2,000 rows**, all read, all sorted, 20 returned |
| 3 | `seller-id-created-at` | Index Scan on `(seller_id, created_at DESC)`: **20 rows**, no Sort |
| 4 | `copied-name` ❌ | A rename wrote **501 rows** (153 kB of WAL). A listing that read the name before the rename committed was written with the old name; the rename's `UPDATE` could not see a row that didn't exist yet. Its transaction didn't help (READ COMMITTED: each statement sees what was committed when it started) |
| 4 | `normalized` | **1 row**, 120 bytes of WAL (via the endpoint on a quiet server); every card joins to the one name |
| 4b | `live-price` ❌ | An order of 2 lamps at 25.00 totals **60.00** once the price is 30.00 |
| 4b | `snapshot-price` | Still **50.00**; a new order is 60.00 |
| 5 | `embedded` ❌ | WAL per added review: **5.0 kB** on a listing with 10 reviews, **160 kB** with 1,000. Each append writes a new version of the whole (TOASTed) document |
| 5 | `referenced` | Under 2 kB either way (**352 bytes** for one review on a listing with 1,000, via the endpoint on a quiet server): one small row and two index entries |
| 6 | `by-time` ❌ | The last hour's writes per shard: **[0, 0, 0, 2000]**, 4.0× the average. A seller's shop asks **4** shards (their listings span every quarter) |
| 6 | `by-seller` | **[534, 478, 489, 499]**, 1.07× the average. A seller's shop asks **1** shard. The trade-off, also tested: "newest listings anywhere" asks all **4** and merges |
| 7 | `sql-shaped` ❌ | Each page is a scan: "Executing seq scan" over every partition, **10,000 rows read** to find one seller's 50 (or one category's ~1,000), then sorted in Java. `ALLOW FILTERING` is the warning sign: Cassandra only finds rows by partition key |
| 7 | `table-per-query` | Each page: **1** single-partition query, **20 rows** read, already in page order. The price: each listing is written to two tables (a logged batch) |
| 7b | `seller-partition` ❌ | The bot's partition holds all **120,000 rows** (about 4.9 MB, `nodetool tablestats`). The shop page still reads one partition and 20 rows: the problem is the partition itself, which lives whole on one node, is compacted and repaired whole, and has nothing to stop it growing |
| 7b | `seller-month` | **12** partitions, the largest **10,830 rows** (about 455 kB); December, 10 days in, 3,318. The shop page reads **2** partitions: the seller's months record (`seller_months`, a set of the months they have listings in) and December, which has 20. A page that spans a month boundary reads one more month; a seller who went quiet still gets their newest listings, however long ago they were |

### What the numbers say

- **A key is copied wherever something points at it.** A business value as the key (email, username) turns one
  change into a write to every row that refers to it. A generated id never changes, so nothing is copied twice.
- **A rule the database doesn't know is a rule only some writers follow.** Checking in Java and then writing leaves a
  gap between the two statements, and any other writer (an import, a script, a second service) never runs the check.
  Constraints close both, at the price of one index lookup per foreign key per write.
- **Index for the query, not the column.** An index on `seller_id` matches the `WHERE` but not the `ORDER BY ... LIMIT`,
  so the page still reads and sorts everything the seller has. The composite index is the page, in order.
- **Copy a value only when the copy means something different.** A seller's name on a listing is the *current* name:
  a copy goes stale and every rename rewrites it. The price on an order line is the price *at the time*: that copy is
  the fact, and the normalized model gets it wrong.
- **An embedded list makes every append rewrite the list.** Postgres never changes a row in place, and a JSONB value
  is stored as one piece, so the cost of adding a review grows with the reviews already there (measured here in
  Postgres only). MongoDB's own docs warn against the same shape, as the
  [unbounded array](https://www.mongodb.com/docs/manual/data-modeling/design-antipatterns/unbounded-arrays/)
  anti-pattern, and cap a document at [16 MB](https://www.mongodb.com/docs/manual/reference/limits/). Embed what is
  small and bounded; reference what grows.
- **Shard by what the main query asks for.** Time ranges put all of today's writes on one shard and scatter each
  seller across all of them. A hash of the seller spreads the writes and keeps a seller's shop on one shard. The
  queries that cross sellers now ask every shard, which is the cost to accept knowingly.
- **In a wide-column store, design the table from the query.** Cassandra finds rows by partition key and keeps a
  partition's rows in clustering order, so a table whose key matches the question answers it by reading one
  partition from the top. A table shaped like SQL answers the same question by scanning everything. Two questions
  mean two tables and every write done twice: the copying episode 4 warned against is the normal design here.
- **Then bound the partition.** A key that only names the owner (the seller) lets one busy owner grow one partition
  forever. Cassandra's [hard limit](https://cassandra.apache.org/doc/5.0/cassandra/developing/data-modeling/data-modeling_refining.html)
  is 2 billion cells per partition, and its docs warn performance suffers well before that; 5.0 also has a
  [`partition_size_warn_threshold`](https://cassandra.apache.org/doc/5.0/cassandra/managing/configuration/cass_yaml_file.html#partition_size_warn_threshold)
  guardrail, off by default. Adding a time bucket to the key (here the month) caps each partition at one bucket's
  worth. A page then has to know which buckets hold rows: a small per-seller record of months (a set, so adding to it
  needs no read) lets it step from one non-empty month to the next, only as far as it needs.

## Choosing the kind of database

The lesson's advice is to start relational and move only when a requirement calls for it. This module stays in
Postgres for episodes 1–6. It shows the document model through JSONB (episode 5) because that is where the modeling
choice (embed or reference) shows up as a cost, and the wide-column model in Cassandra (episodes 7 and 7b) because
there the table is designed from the query. The other kinds of store each have a module:

| Store | When it fits | Where it is in this repo |
|---|---|---|
| Key-value | Lookups by one key, caches, counters, sessions | [redis](../../key-technologies/redis) (hashes, atomic counters, eviction) |
| Search index | Text search and facets over a copy of the data | [elasticsearch](../../key-technologies/elasticsearch) |
| Time-series / columnar | Append-mostly data queried by time ranges | [timescaledb](../../key-technologies/timescaledb) |
| Vectors | Similarity search over embeddings | [vector-databases](../../key-technologies/vector-databases) |
| Wide-column (partition key + sort key) | Very high write volume with known access patterns | Episodes 7 and 7b (Cassandra); [key-technologies/dynamodb](../../key-technologies/dynamodb) for DynamoDB |
| Graph | Deep traversals of relationships | Not built: most "graph" questions (followers, friends of friends) are joins on an edge table |

## Covered elsewhere

Every idea in the lesson has an episode here. These modules go deeper:

| Idea | Here | Deeper treatment |
|---|---|---|
| Foreign keys refuse bad rows | Episode 2 | [postgres](../../key-technologies/postgres) episode 1 (a DM to a user who doesn't exist, and why the three inserts need one transaction) |
| Check-then-write races | Episode 2 | [contention](../../engineering-patterns/contention) episodes 1–6 (lost updates, locks, write skew) |
| Composite and covering indexes | Episode 3 | [postgres](../../key-technologies/postgres) episodes 2 and 2b (covering and partial indexes, buffers); [scaling-reads](../../engineering-patterns/scaling-reads) episode 2 |
| Denormalized read models and keeping them fresh | Episode 4 | [scaling-reads](../../engineering-patterns/scaling-reads) episodes 3–6 (precomputed summary, then caches) |
| Querying JSONB | Episode 5 (write cost) | [postgres](../../key-technologies/postgres) episode 4 (`->>` vs containment with a GIN index) |
| Choosing a shard key | Episode 6 (time vs seller) | [scaling-writes](../../engineering-patterns/scaling-writes) episodes 6–7 (by country, post, user; resharding live) |
| Partitioning inside one database | Not here | [postgres](../../key-technologies/postgres) episode 8 (`PARTITION BY`, dropping a month) |
| Hot keys on a shard | Not here | [scaling-writes](../../engineering-patterns/scaling-writes) episode 8; [redis](../../key-technologies/redis) episode 10 |
| Bucketing data by time | Episode 7b (a month in the partition key) | [timescaledb](../../key-technologies/timescaledb) episodes 1 and 7 (time chunks made and dropped for you) |

## Known limits

- Episodes 7 and 7b run one Cassandra node with one replica. A real cluster spreads partitions over nodes and
  replicates each; that is what makes a hot or huge partition hurt one node more than the rest, and it isn't shown
  here (scaling-writes and redis cover hot keys). Episode 7b's bound (20,000 rows) is scaled down so the test loads
  in seconds.
- Episode 7's `listings_by_category` has the same flaw as episode 7b's seller partition: a popular category grows
  without bound. It would get the same fix (a time bucket in the key).

- Episode 2's races are forced by `HeldGate`, which holds each request just before it writes. Without it, the same
  interleavings happen only now and then (more often under load). The gate shows the worst case, not how often it
  happens.
- Episode 4's `copied-name` could narrow its race by copying the name inside the `INSERT` (`INSERT ... SELECT name`),
  or close it by locking the seller row (`FOR SHARE`). That makes every listing write wait on renames. scaling-reads
  covers keeping copies up to date.
- Episode 5 uses JSONB as a stand-in for a document database. The bytes measured are Postgres's (each update writes
  the whole value); a document database writes differently and wasn't measured here. What carries over is MongoDB's
  own advice above: arrays that grow without bound make every read and write of the document bigger.
- Episode 6's shards share one server, and its `by-time` option keeps a fixed set of quarters. A real time-sharded
  system adds a new range (and a new hot shard) as time moves on.
- The demo endpoints that seed data (`POST /copies/sellers`, `/documents/listings`) write in several transactions; a
  failure halfway leaves a partial seller or listing behind. If a shard's migration fails at startup, the pools already
  opened are not closed (the app doesn't start anyway).
- Episode 1's email-key schema is a deliberate anti-example. Keeping a natural key that never changes (an ISO country
  code, say) is fine.

## Run it

```bash
./gradlew :core-concepts:data-modeling:test          # every ✅ option, plus the cost of a foreign key
./gradlew :core-concepts:data-modeling:knownBroken   # the ❌ options fail (10 classes)
./gradlew :core-concepts:data-modeling:bootRun       # starts compose.yaml (ewsb-data-modeling: Postgres on 5454, Cassandra on 9042)
```

If the compose project is already running from before episode 7, Spring Boot sees running services and doesn't
start the new Cassandra one. Start it once with `docker compose -f core-concepts/data-modeling/compose.yaml up -d`.

With the app running:

```bash
# 1. Keys: create a user with 500 listings and 200 reviews, then change their email
curl -X POST 'localhost:8080/keys/users?strategy=email-key&email=ada@example.com'
curl -X POST 'localhost:8080/keys/change-email?strategy=email-key&from=ada@example.com&to=ada@example.org'
# 2. Integrity: a listing with a negative price
curl -X POST 'localhost:8080/integrity/users?strategy=db-constraints&name=Seller'
curl -X POST 'localhost:8080/integrity/listings?strategy=db-constraints&sellerId=1&title=Free&priceCents=-1'
# 3. Indexes: what Postgres did for the shop page
curl 'localhost:8080/indexes/sellers/42/listings/plan?strategy=seller-id'
# 4. Copies: a seller with 500 listings renames themselves
curl -X POST 'localhost:8080/copies/sellers?strategy=copied-name&name=Ada'
curl -X PUT 'localhost:8080/copies/sellers/1/name?strategy=copied-name&name=Ada%20%26%20Co'
# 4b. Snapshots: order, change the price, read the order
curl -X POST 'localhost:8080/snapshots/products?strategy=live-price&name=Lamp&priceCents=2500'
curl -X POST 'localhost:8080/snapshots/orders?strategy=live-price&productId=1&quantity=2'
curl -X PUT 'localhost:8080/snapshots/products/1/price?strategy=live-price&priceCents=3000'
curl 'localhost:8080/snapshots/orders/1?strategy=live-price'
# 5. Documents: a listing with 1,000 reviews, then the WAL one more costs
curl -X POST 'localhost:8080/documents/listings?strategy=embedded&title=Chair'
curl -X POST -H 'Content-Type: application/json' -d '{"author":"bo","rating":5,"body":"Sturdy."}' \
  'localhost:8080/documents/listings/1/reviews?strategy=embedded'
```

Episodes 6, 7 and 7b have no endpoint; their contract tests are the demo. The ids above assume a fresh database
(`docker compose -f core-concepts/data-modeling/compose.yaml down -v`).

## Further reading

- Hello Interview, [Data Modeling](https://www.hellointerview.com/learn/system-design/core-concepts/data-modeling):
  the lesson this module is built from (study material; nothing here is copied from it).
- PostgreSQL 18: [constraints](https://www.postgresql.org/docs/18/ddl-constraints.html) (foreign keys, `ON UPDATE
  CASCADE`, CHECK), [indexes and ORDER BY](https://www.postgresql.org/docs/18/indexes-ordering.html),
  [TOAST](https://www.postgresql.org/docs/18/storage-toast.html), [WAL](https://www.postgresql.org/docs/18/wal-intro.html),
  [transaction isolation](https://www.postgresql.org/docs/18/transaction-iso.html) (why episode 4's transaction
  doesn't prevent the stale copy), [cumulative statistics](https://www.postgresql.org/docs/18/monitoring-stats.html)
  (`pg_stat_xact_user_tables`), [table partitioning](https://www.postgresql.org/docs/18/ddl-partitioning.html).
- Apache Cassandra 5.0: [evaluating and refining data models](https://cassandra.apache.org/doc/5.0/cassandra/developing/data-modeling/data-modeling_refining.html)
  (partition size), [`ALLOW FILTERING`](https://cassandra.apache.org/doc/5.0/cassandra/developing/cql/dml.html#allow-filtering),
  [tracing in cqlsh](https://cassandra.apache.org/doc/5.0/cassandra/managing/tools/cqlsh.html#tracing).
- MongoDB, [unbounded arrays](https://www.mongodb.com/docs/manual/data-modeling/design-antipatterns/unbounded-arrays/)
  and [limits](https://www.mongodb.com/docs/manual/reference/limits/) (16 MB per document).
