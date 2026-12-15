# DynamoDB: a key-value store where the key is the design

DynamoDB is AWS's managed key-value and document database: you give each table a primary key, and it spreads
the items over partitions by hashing that key, so reads and writes by key stay fast however big the table gets.
Everything else (which queries are cheap, what a read costs, how hot one item can get) follows from the key you chose.

Each episode below takes one property of DynamoDB, shows the natural way to get it wrong (❌, a test tagged
`known-broken`), and the way to get it right. The proof is what DynamoDB itself reports: `ConsumedCapacity`
(`ReturnConsumedCapacity` `TOTAL` and `INDEXES`), `Count` vs `ScannedCount`, `ConditionalCheckFailed`,
`CancellationReasons`, stream records, and its own refusals.

## The data model

| Term | What it is | Here |
|---|---|---|
| Table | A set of items with one primary key; no other schema | `messages`, `reviews`, `ticket-events`, ... (15 tables, created at startup by `Tables`) |
| Item | Up to 400 KB of attributes (string, number, set, list, map) | a message, a business, a review, a counter |
| Partition key | Hashed to choose the partition the item lives in | `chat_id`, `business_id`, `event_id`, `pk` (episode 7) |
| Sort key | Orders the items that share a partition key; `Query` reads a range of it | `message_id` (a UUIDv7), `review_id`, `buyer_id` |
| GSI | A copy of the table under a different key, updated asynchronously, eventually consistent | `by-user` (`user_id`, `message_id`), episode 2 |
| LSI | Same partition key, another sort key; lives with the table's items; declared at creation only | `by-attachments` (`chat_id`, `attachments`), episode 3 |
| Capacity unit | The bill: 1 write unit per 1 KB written, 1 read unit per 4 KB read strongly (half for eventually) | every response, `X-Consumed-Capacity` |
| Stream | An ordered log of every change to a table, kept 24 hours, read shard by shard | `chat-log`, episode 8 |

## Episode roadmap

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Data model and the sort key | `timestamp-key` ❌, `uuidv7-key` | Messages keyed `chat_id` + `message_id`, paged newest first with one `Query`. Two messages in the same millisecond under a millisecond-timestamp sort key: both `PutItem`s succeed and **1** item is stored (the second silently replaced the first). A UUIDv7 keeps the time order and both messages. A write costs its size in 1 KB units, rounded up (10 B → 1, 9 KB → 9); a strongly consistent read costs **2×** an eventual one | ✅ |
| 2 | Query vs Scan: a GSI | `scan-filter` ❌, `gsi-query` | "Messages user X sent": Scan + filter returns the right 3 messages after reading the whole table (`ScannedCount` **79** in one run; it grows with every test before it). A Query on the `by-user` GSI reads 3. Every write is charged again for each index it lands in (`INDEXES`: table 1 + GSI 1 + LSI 1 = 3). `ConsistentRead` on the GSI is refused | ✅ |
| 3 | LSI | `sort-in-app` ❌, `lsi` | Top 3 messages of a 40-message chat by attachment count: querying the chat and sorting in Java reads all **40**; the `by-attachments` LSI read backwards with `Limit 3` reads 3. The LSI accepts a strongly consistent read, at twice the price | ✅ |
| 4 | Item size | `embedded-reviews` ❌, `separate-reviews` | A business with 50 reviews of ~2 KB in a list attribute: reading just its name and city (with a projection) costs **13** read units instead of 0.5; appending the 50th review costs **103** write units instead of 3; review **195** is refused (`Item size to update has exceeded the maximum allowed size`). One item per review keeps all three flat | ✅ |
| 5 | Conditional writes | `read-then-put` ❌, `conditional` | 50 buyers race for 10 seats. GetItem (strongly consistent) then PutItem: **50** told yes, **1** buyer stored, `seats_left` 9. One `UpdateItem ... SET seats_left = seats_left - 1 ADD buyers :b` with `ConditionExpression seats_left > 0`: 10 yes, 10 stored, 0 left | ✅ |
| 6 | Transactions | `two-writes` ❌, `transact` | Seat, booking and confirmation code as three requests: a crash after the seat leaves **3** seats taken for **2** bookings, and a repeat booking costs a seat. One `TransactWriteItems` applies all three or none; `CancellationReasons` says which condition failed (sold out or already booked). The confirmation code is the key of its own item, so the confirmation page can read it strongly consistent right after booking, which a GSI could not | ✅ |
| 7 | Hot partition: write sharding | `single-counter` ❌, `sharded-counter` | 5,000 views of one video, treated as one second's burst. One item: **5,000** write units on one partition key, against DynamoDB's documented 1,000 per partition per second. Ten keys (`video#0..9`, picked at random): each takes about 500. The count then costs one read per shard (10 × 0.5) | ✅ |
| 8 | Streams (change data capture) | `dual-write` ❌, `stream` | A chat summary (message count, last message) kept in a second table. Writing message then summary, a crash in between leaves the summary at **4** for 5 logged messages. Writing only the message and projecting the table's stream catches up; when the projector itself crashes after applying a record and before checkpointing, the re-read record finds the marker its first pass wrote (in the same transaction as the count) and is not counted twice | ✅ |

Not built: DAX and Global Tables (no local equivalent), TTL (DynamoDB Local accepts it but did not delete an
expired item), point-in-time recovery (not supported locally), and the internals (Multi-Paxos replication,
partition splits). The original lesson's consistency episode is folded into episodes 1, 2, 3 and 6: locally a
stale read cannot be produced (see fidelity), so the module shows what can be proven: the price of a strong
read and where DynamoDB refuses one.

## Contracts

| Contract | Rules (asserted on what DynamoDB reports) | Strategies |
|---|---|---|
| `ChatMessagesContractTest` | Two posts in one (frozen) millisecond: `Query Select=COUNT` = 2. A page of 3 comes back newest first with `ScannedCount` 3 | timestamp-key ❌, uuidv7-key |
| `ReadWriteCostTest` | Table write units = item size in 1 KB units rounded up (predicted by `ItemSize`); eventual read units = ⌈size / 4 KB⌉ / 2; strong = 2 × eventual | — |
| `SentMessagesContractTest` | The user's 3 messages come back, and `ScannedCount` = `Count` | scan-filter ❌, gsi-query |
| `GlobalIndexTest` | `INDEXES` breakdown: table 1, `by-user` 1, `by-attachments` 1; a message without attachments is not in the LSI (sparse); `ConsistentRead` on the GSI throws `ValidationException` | — |
| `MostAttachedContractTest` | The top 3 by attachments (39, 38, 37) with `ScannedCount` ≤ 3 | sort-in-app ❌, lsi |
| `LocalIndexTest` | A strongly consistent Query on the LSI is accepted and costs 2 × the eventual one | — |
| `LsiQueryTest` (extra) | A top 130 of 150 messages of 9 KB (more than one 1 MB response) still returns 130, reading 130 | lsi |
| `BusinessesContractTest` | With 50 reviews the header read costs ≤ 0.5 read units; the 50th review costs ≤ 3 write units; 250 reviews can be added | embedded-reviews ❌, separate-reviews |
| `TicketSalesContractTest` | After 50 racing buyers: buyers stored = buyers told yes = 10, `seats_left` = 0 (read back strongly consistent) | read-then-put ❌, conditional |
| `BookingsContractTest` | After a crash between seat and booking: seats taken = bookings stored; a repeat booking takes no seat; sold out says so; 30 racers for 10 seats leave 10 bookings and 0 seats; the confirmation reads strongly right after booking, at 2 × the eventual price | two-writes ❌, transact |
| `ViewCounterContractTest` | 5,000 views counted; no partition key took more than 1,000 write units of the burst | single-counter ❌, sharded-counter |
| `SeparateReviewsTest` (extra) | 600 reviews of ~2 KB (more than one 1 MB response) all come back | separate-reviews |
| `ShardedCounterTest` (extra) | Reading the count costs 0.5 read units per shard | sharded-counter |
| `CounterKeysTest` | The two counters never share a partition key (a single-counter video named `demo#0` is not shard 0 of `demo`); the shard count is 1–100, what one BatchGetItem takes | — |
| `ChatLogContractTest` | After a crash between log and summary, and after a projector crash between apply and checkpoint: summary `message_count` = messages in the log (`Select=COUNT`, strongly consistent), last message = the log's newest. For `stream`, the projector restarted once and refused at least one replayed record | dual-write ❌, stream |
| `ChatSummariesTest` | A newer message applied before an older one (sibling shards after a split): both counted, the newer stays last; the same record again is refused. A chat id of 2,048 bytes (the partition-key limit) can still be counted | — |
| `RequestsTest` | `k < 1` and negative attachments are 400; negative seats are 400; opening an open event is 409 and keeps its seats; an event never opened is 404; under `embedded-reviews`, a review for a business that doesn't exist is 404 and creates nothing (`separate-reviews` accepts it, see known limits) | — |

`./gradlew :key-technologies:dynamodb:knownBroken` fails in exactly these classes: `TimestampKeyTest`,
`ScanFilterTest`, `SortInAppTest`, `EmbeddedReviewsTest`, `ReadThenPutTest`, `TwoWritesTest`,
`SingleCounterTest`, `DualWriteTest`. Some of their tests pass: `two-writes` never oversells (its seat update
is episode 5's conditional write) and `dual-write` has no stream to replay; their bugs are elsewhere.

## Emulator fidelity

The local image is DynamoDB Local (`amazon/dynamodb-local:3.3.2`), AWS's own downloadable version: same API,
SQLite underneath, one process. Rows marked *probed* were checked against the image before the episodes were planned.

| Feature | DynamoDB Local | The service | How the episode stays honest |
|---|---|---|---|
| Capacity units | Reported per request, sized like the service: 9 KB put = 9, get = 1.5 eventual / 3.0 strong, a projection still 1.5, `INDEXES` itemised (probed) | [Read and write operations](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/read-write-operations.html): sizes rounded to 1 KB / 4 KB, "request a subset of attributes ... has no impact on the item size calculations", `UpdateItem` charged on the whole item | Episodes 1, 2, 4, 7 assert on them |
| `Count` / `ScannedCount`, 1 MB pages | As the service (probed). One difference: for an index query Local counts the whole item toward 1 MB, the service only the projected attributes ([usage notes](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/DynamoDBLocal.UsageNotes.html)) | [Scan](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Scan.html) | Indexes here project `ALL`, so both count the same |
| Throttling | None: provisioned throughput is ignored and there are no partitions ([usage notes](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/DynamoDBLocal.UsageNotes.html)) | "Every partition ... a maximum capacity of 3,000 read units per second and 1,000 write units per second" ([partition key design](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-partition-key-design.html)); burst and adaptive capacity soften it ([burst and adaptive capacity](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-use-burst-adaptive-capacity.html)) | Episode 7 adds up the write units DynamoDB reports per partition key and compares them with the limit. No test waits for a throttle |
| Eventual consistency | "Most reads appear to be strongly consistent" ([usage notes](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/DynamoDBLocal.UsageNotes.html)); GSI reads after a write were never stale | Eventually consistent reads and GSI reads can be stale ([read consistency](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.ReadConsistency.html), [GSI](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GSI.html)) | No contract depends on a stale read. The module shows the price of a strong read (2×) and DynamoDB's refusal of one on a GSI |
| `ConsistentRead` on a GSI / LSI | GSI refused with `ValidationException`, LSI accepted (probed) | The same ([LSI](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/LSI.html)) | Episodes 2 and 3 |
| 400 KB item limit | Enforced (probed) | [Quotas](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/ServiceQuotas.html) | Episode 4 |
| Conditional writes under a race | Atomic: 40 parallel conditional decrements of 10 seats, exactly 10 succeeded (probed) | Atomic per item ([condition expressions](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Expressions.ConditionExpressions.html)) | Episode 5 |
| Transactions | All-or-nothing with `CancellationReasons`. Reports one item's doubled cost per table, not per item: **2.0** write units for 1, 2 or 4 small puts in one table, 2.0 per table when the puts span tables (AWS CLI against `3.3.2`, 2026-12-15), and never throws `TransactionConflict` ([usage notes](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/DynamoDBLocal.UsageNotes.html)) | Two write units per item, prepare and commit, even when cancelled; concurrent transactions on one item can be cancelled with `TransactionConflict` ([transactions](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/transaction-apis.html)) | Episode 6 asserts stored state, not transaction capacity. `transact` retries `TransactionConflict` up to 3 times; that path never runs locally |
| Streams | Records delivered in order with sequence numbers (probed). Sequence numbers come from one counter shared by every table, and an iterator taken on an empty shard goes stale once other tables' writes move that counter on: the next `GetRecords` throws `TrimmedDataAccessException` (probed; not in the usage notes, which only say shard creation differs) | Records kept 24 hours; per item, records appear in the order of the changes ([Streams](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Streams.html)); iterators expire after 15 minutes | The projector treats a stale or expired iterator as stale (asks again from its checkpoint), not as a crash |
| TTL | `UpdateTimeToLive` accepted; an item expired a day earlier was still returned (probed) | Expired items deleted in the background, typically within a few days | Not used |
| DAX, Global Tables, PITR | Not available | Managed features | Not built |

## Things worth knowing that the episodes turned up

- `PutItem` is an upsert. A sort key that can collide (a timestamp) loses data without an error; nothing in the
  response says an item was replaced unless you ask for `ReturnValues=ALL_OLD`.
- Mixing id formats in one partition breaks the order: a millisecond timestamp `1796993990171` sorts after a
  UUIDv7 `01a26530-...` because `'1' > '0'`. Pick one sort-key format per item type (`timestamp-key` has a table
  of its own, `messages-timestamp-key`, for that reason).
- `PutItem` and `UpdateItem` create what isn't there. Opening an event twice would reset its seats and keep its
  bookings, and a review for a business that doesn't exist would create a business with no name; a condition
  (`attribute_not_exists` / `attribute_exists`) refuses both. `ReturnValuesOnConditionCheckFailure=ALL_OLD`
  tells "sold out" from "no such event" without another read.
- A strongly consistent read does not make read-then-write safe. In episode 5 all 50 buyers read `seats_left = 10`
  before any of them wrote; consistency is about seeing the latest write, not about stopping the next one.
- Every index is a second write. With a GSI and an LSI, a 100-byte message costs 3 write units, not 1, and an
  index projecting `ALL` pays the full item size again. An item without the index's key attribute is not in the
  index and costs it nothing (a sparse index).
- `UpdateItem` is charged on the whole item. Appending a 2 KB review to a 100 KB business costs 103 write units.
- Sharding a counter moves the cost to the read. Ten shards: ten times the write ceiling, ten items per count.
- A stream is at-least-once, and ordered per item only. The projector's checkpoint comes after its write, so a
  crash in between replays a record; and after a partition split, two messages of one chat can arrive newest
  first from sibling shards. A marker item per message, written in the same transaction as the count, handles
  both; the last message moves forward only (`last_message_id < :id`), so arrival order doesn't matter.
- One response stops at 1 MB read. A Query for "the top 130" or "1,000 reviews" must follow `LastEvaluatedKey`,
  asking each time only for what is still missing.

## Run it

```bash
./gradlew :key-technologies:dynamodb:test          # every passing contract (Testcontainers)
./gradlew :key-technologies:dynamodb:knownBroken   # watch the eight misuses fail
./gradlew :key-technologies:dynamodb:bootRun       # starts this module's compose project, then the app on :8080
```

Infrastructure is this module's own compose project, `ewsb-dynamodb`:

```bash
docker compose -f key-technologies/dynamodb/compose.yaml up -d
docker compose -f key-technologies/dynamodb/compose.yaml down -v
aws dynamodb list-tables --endpoint-url http://localhost:8000   # any access key of letters and digits works
```

| Service | Image | Host port |
|---|---|---|
| `dynamodb` | `amazon/dynamodb-local:3.3.2`, `-inMemory -sharedDb -disableTelemetry` | 8000 (its default; no other compose file here uses it) |

Tests start the same image with the same flags in Testcontainers. Spring Boot has no service connection for
DynamoDB, so the endpoint is `ewsb.dynamodb.endpoint`, filled from the container by a `DynamicPropertyRegistrar`.
The app uses the low-level AWS SDK v2 `DynamoDbClient` (2.60.4, Apache 5 HTTP client), not the Enhanced Client
or Spring Cloud AWS: `ReturnConsumedCapacity`, expressions and stream records are the lesson. DynamoDB Local
keeps everything in memory, so a restart of the container empties every table (the app recreates them).

A few requests (`?strategy=` picks the bean; costs come back in `X-Consumed-Capacity` and `X-Scanned-Count`):

```bash
curl -i -X POST "localhost:8080/chats/c1/messages?strategy=uuidv7-key" -H 'Content-Type: application/json' \
     -d '{"userId":"ana","text":"hi","attachments":2}'
curl -i "localhost:8080/users/ana/messages?strategy=scan-filter"
curl -i "localhost:8080/chats/c1/most-attached?strategy=lsi&k=3"
curl -X PUT "localhost:8080/ticket-events/e1?seats=10"
curl -X POST "localhost:8080/ticket-events/e1/tickets?strategy=conditional&buyer=ana"
curl -X PUT "localhost:8080/booking-events/e2?seats=1"
curl -X POST "localhost:8080/booking-events/e2/bookings?strategy=transact&buyer=ana"   # {"outcome":"booked","code":...}
curl -X POST "localhost:8080/videos/v1/views?strategy=sharded-counter"                # {"partitionKey":"v1#3",...}
curl -X POST "localhost:8080/chat-log/c9/messages?strategy=stream" -H 'Content-Type: application/json' -d '{"userId":"ana","text":"hi"}'
curl "localhost:8080/chat-summaries/c9"
```

| Endpoint | Episode |
|---|---|
| `POST /chats/{chatId}/messages?strategy=` (body `userId`, `text`, `attachments` ≥ 0), `GET /chats/{chatId}/messages?strategy=&limit=` | 1 |
| `GET /users/{userId}/messages?strategy=` | 2 |
| `GET /chats/{chatId}/most-attached?strategy=&k=` (k ≥ 1) | 3 |
| `PUT /businesses/{id}?strategy=` (body `name`, `city`), `POST /businesses/{id}/reviews?strategy=`, `GET /businesses/{id}?strategy=`, `GET /businesses/{id}/reviews?strategy=&limit=` | 4 |
| `PUT /ticket-events/{id}?seats=` (seats ≥ 0; 409 if already open), `POST /ticket-events/{id}/tickets?strategy=&buyer=`, `GET /ticket-events/{id}` | 5 |
| `PUT /booking-events/{id}?seats=` (seats ≥ 0; 409 if already open), `POST /booking-events/{id}/bookings?strategy=&buyer=`, `GET /confirmations/{code}` | 6 |
| `POST /videos/{id}/views?strategy=`, `GET /videos/{id}/views?strategy=` | 7 |
| `POST /chat-log/{chatId}/messages?strategy=`, `GET /chat-summaries/{chatId}`, `GET /stream-projector` | 8 |

## Results

k6 scripts are in [`load-tests/dynamodb`](../../load-tests/dynamodb): `reads.js` (2), `reviews.js` (4),
`views.js` (7). `measure.sh` runs the three sweeps and prints one table each; every cost column is what DynamoDB
reported (`ConsumedCapacity`, `ScannedCount`), passed through by the app in response headers.

Measured 2026-12-11 with `measure.sh` (20 s per run) against `bootRun` and a fresh compose project, on an Apple M1
Pro (10 cores, 32 GB), macOS 26.5.2, Docker Desktop with 10 CPUs and 12.7 GB, JDK 25.0.1, k6 2.4.0, DynamoDB Local
3.3.2. App, DynamoDB Local and k6 share the one machine. Every k6 check passed in every run, and every setup wrote
its whole fixture (the scripts stop on a failed write). The rate columns are requests completed inside the 20 s
window ÷ 20 s: the scenarios stop at the window (`gracefulStop: '0s'`), and k6's own rate would divide by the
whole run, setup (seeding, adding reviews) included. The cost columns are the stable result; the latency and rate
columns move from sweep to sweep on a shared laptop.

**Episode 2**: "the 5 messages user k6-reader sent", 50 reads/s, as the table grows.

| Table size | Strategy | reads/s | p50 ms | p99 ms | Items read per request | Read units per request |
|---|---|---|---|---|---|---|
| ~1,000 | `scan-filter` ❌ | 50.0 | 6.8 | 21.4 | 1,005 | 23.0 |
| ~1,000 | `gsi-query` | 50.0 | 4.3 | 17.8 | 5 | 0.5 |
| ~4,000 | `scan-filter` ❌ | 50.0 | 14.1 | 29.6 | 4,005 | 90.5 |
| ~4,000 | `gsi-query` | 50.0 | 4.3 | 79.1 | 5 | 0.5 |
| ~16,000 | `scan-filter` ❌ | **3.2** | **13,663** | 18,304 | 16,005 | **361.0** |
| ~16,000 | `gsi-query` | 38.9 | 2,953 | 12,647 | 5 | 0.5 |

The scan's cost grows with the table (≈ 0.0226 read units per item: 100-byte messages, summed and rounded per
4 KB, halved for eventual consistency) and the GSI's doesn't. At 16,000 items each scan is two 1 MB pages: the app
completed 65 in the 20 s window (3.2 a second of the 50 asked for) and k6 never started 444. The GSI run that
followed is slow for a reason that isn't the GSI: the scans k6 stopped waiting for at the window's end were still
running in the app, and every GSI read queued behind them. Its read units stayed at 0.5.

**Episode 4**: read a business's name and city, 200 reads/s, as reviews (~2 KB each) are added.

| Reviews | Strategy | reads/s | p50 ms | p99 ms | Read units per header read |
|---|---|---|---|---|---|
| 10 | `embedded-reviews` ❌ | 200.0 | 2.5 | 13.0 | 3.0 |
| 10 | `separate-reviews` | 200.0 | 2.4 | 37.2 | 0.5 |
| 50 | `embedded-reviews` ❌ | 200.0 | 2.8 | 20.3 | 13.0 |
| 50 | `separate-reviews` | 200.0 | 2.3 | 12.3 | 0.5 |
| 150 | `embedded-reviews` ❌ | 199.2 | 3.0 | 82.2 | **38.5** |
| 150 | `separate-reviews` | 200.0 | 2.3 | 14.2 | 0.5 |

The bill grows linearly with the reviews (one more read unit per ~8 KB of them, eventual) while the latency on
DynamoDB Local barely moves: locally, reading 300 KB is cheap. On AWS the read units are what you pay for and what
counts against the partition's 3,000 per second.

**Episode 7**: views of one video at a target of 2,000/s; the most write units any one partition key took in any
one wall-clock second.

| Strategy | views/s | p50 ms | p99 ms | Partition keys | Max write units on one key in one second | Views counted |
|---|---|---|---|---|---|---|
| `single-counter` ❌ | 1,476.1 | 1,096.9 | 1,912.1 | 1 | **1,955** | 31,256 |
| `sharded-counter` | 1,382.8 | 423.4 | 3,347.7 | 10 | 228 | 29,467 |

On AWS the single item would be throttled past 1,000 write units a second; here it peaked at 1,955 and kept going,
because DynamoDB Local doesn't throttle. Ten shards kept every key near a tenth of the load. Neither run reached
2,000 views/s: one laptop running the app, DynamoDB Local and k6 is the bottleneck, and k6 dropped what it couldn't
start (8,492 and 10,349 views). "Views counted" (the counter's own total) is above the completed requests because
the app finished views k6 had stopped waiting for at the window's end. Across three sweeps the views/s ranged from
1,383 to 1,950 and the one-item counter's p50 from 231 ms to 1,097 ms, so read those columns loosely; the per-key
write units are the result.

## Used in / links to the pattern modules

- **contention**: episode 5 is its conditional `UPDATE ... WHERE seats > 0` (the `conditional-write` strategy),
  as a DynamoDB `ConditionExpression`; episode 6 is the same booking with the related rows written atomically.
- **data-modeling**: episode 1 is its key choice (natural vs surrogate) with a sort key; episodes 2–3 are its
  indexes (`seller-id`, `seller-id-created-at`); episode 4 is its embedded (JSONB array) vs referenced episode,
  where DynamoDB bills the difference on every request. Its Cassandra episodes (7, 7b) are the same
  "partition by the access pattern" idea.
- **scaling-reads**: episode 2 is its `indexed` strategy, in DynamoDB's terms.
- **scaling-writes**, **consistent-hashing** (episode 4, `hot-salted`), **redis** (`hot-copies`): episode 7 is
  their hot-key split, here for writes, against a documented per-partition limit.
- **change-data-capture**: episode 8 is its dual-write vs CDC lesson with DynamoDB Streams in place of Debezium;
  its episode 1 syncs Postgres into Elasticsearch with external versions, the same idempotence trick.
- **multi-step-processes**: episode 6's crash between writes is its saga problem in one table store; episode 8's
  projector is its outbox relay, with the stream as the outbox.

## Known limits

- Stale reads are not shown: DynamoDB Local's reads, GSI reads included, are effectively consistent.
- Episode 7 models a one-second burst; nothing is throttled locally, and the service's burst and adaptive
  capacity (and splitting a hot partition by sort key) are not modelled.
- `transact`'s `TransactionConflict` retry never runs locally, and Local under-reports transaction capacity.
- The projector is one instance: no shard leases, so two app instances would both project the stream (the
  per-message markers keep the counts right, at the cost of double reads).
- The markers (`chat-summaries-applied`) are never deleted. On AWS a TTL attribute would expire them after the
  stream's 24 hours; DynamoDB Local didn't delete an expired item (fidelity), so the module leaves them.
- `separate-reviews` accepts a review for a business that doesn't exist (an item no header points to);
  refusing it would need a read or a transaction per review, which is the cost episode 4 is measuring.
- `awaitDrained` (a test barrier) relies on DynamoDB Local writing the stream record with the item.
- A projector down for more than 24 hours loses stream records; it logs this and carries on from the oldest left.
  A rebuild from the table is not built.
- UUIDv7s minted in the same millisecond sort in arbitrary order.

## Further reading

- [Hello Interview: DynamoDB deep dive](https://www.hellointerview.com/learn/system-design/deep-dives/dynamodb)
  — the lesson this module was planned from (study material; nothing here is copied from it).
- Elhemali et al., [Amazon DynamoDB: A Scalable, Predictably Performant, and Fully Managed NoSQL Database Service](https://www.usenix.org/conference/atc22/presentation/elhemali) (USENIX ATC 2022).
- DynamoDB developer guide: [read and write operations](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/read-write-operations.html),
  [read consistency](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.ReadConsistency.html),
  [GSIs](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GSI.html),
  [LSIs](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/LSI.html),
  [condition expressions](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Expressions.ConditionExpressions.html),
  [transactions](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/transaction-apis.html),
  [partition key design](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-partition-key-design.html),
  [write sharding](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-partition-key-sharding.html),
  [Streams](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Streams.html),
  [Streams and Lambda](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Streams.Lambda.html),
  [DynamoDB Local usage notes](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/DynamoDBLocal.UsageNotes.html).
- [RFC 9562](https://www.rfc-editor.org/rfc/rfc9562) — UUID version 7.
