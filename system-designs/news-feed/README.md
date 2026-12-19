# News feed: Facebook's feed, service by service

People post, follow each other (one way), and scroll a feed of what those they follow have posted, newest first. Built
from Hello Interview's FB News Feed breakdown (see "Further reading"), with the claims the build relies on checked
against primary sources. Three Spring Boot services and a gateway, on DynamoDB, SQS and Redis.

**Requirements.** Post; follow; read the feed; page through it. A post may take up to a minute to show up
(availability over consistency). Posting and reading answer within 500 ms. Two billion users, and no limit on how many
accounts somebody follows, or how many follow them. Out of scope, as in the source: unfollowing, likes, comments,
private posts, ranking.

**The question behind all of it.** A feed can be put together when it is read (ask everybody the reader follows) or when
a post is made (copy it to everybody who follows the author). The first is slow for somebody who follows thousands, the
second for somebody followed by millions. The finished design does both: it copies for most authors and asks for the few
with a great many followers.

## The services

```mermaid
flowchart LR
  U((user)) --> GW[gateway :8100]
  GW -->|POST /posts| P[post-service]
  GW -->|PUT /users/id/follow| F[follow-service]
  GW -->|GET /feed| A[feed-service: api]
  P --> PD[(DynamoDB: posts)]
  P --> C[(Redis: 3 separate caches)]
  PD -. change stream .-> P
  P -->|feed-fanout| Q[[SQS]]
  F --> FD[(DynamoDB: follows, accounts)]
  F -->|feed-follows| Q
  Q --> W[feed-service: worker]
  W --> E[(DynamoDB: feed-entries, readers)]
  A --> E
  W -->|followers, celebrity?| F
  W -->|recent posts of an author| P
  A -->|which celebrities do they follow?| F
  A -->|posts by id, by author| P
```

| Service | Owns (data) | Exposes | Calls (sync) / sends, consumes (async) | Why it's separate |
|---|---|---|---|---|
| gateway | – | the four public requests | all three | one entry point; every `/internal/**` stays off the edge |
| post-service | `posts` (with an index by author), the Redis caches | `POST /posts`, `PUT /posts/{id}`; `/internal`: posts by id, by author | sends `feed-fanout` from its table's change stream | takes the reads of a post that goes viral, which have nothing to do with how many feeds are read or written |
| follow-service | `follows` (with the reverse index), `accounts` (follower counts, the celebrity flag) | `PUT /users/{id}/follow`; `/internal`: followers, followees, celebrities | sends `feed-follows` from its table's change stream | the graph: long range reads by the workers, hardly any by readers |
| feed-service | `feed-entries`, `readers` | `GET /feed` | calls the other two; consumes both queues | read-heavy, with an access pattern of its own |

**Merged, where the source has two:** it draws the workers that write feeds as a fleet of their own. They write the very
table the feed is read from, so as two services they would share a database. Here it is one service with two roles
(`feed.roles`), and compose.yaml runs a container of each: they scale, and run out of CPU, separately.

### Data ownership and copies

- **DynamoDB Local** keeps a separate set of tables for every access key (as long as it runs without `-sharedDb`), and
  each service has its own key. A service that asks for another's table gets a `ResourceNotFoundException`
  (`OwnershipTest`). On AWS, IAM policies do this.
- **The three Redis nodes** are post-service's, and only caches: no persistence, least recently used posts go first.

| Copy | How it gets there | How old it may be |
|---|---|---|
| which posts are in whose feed (id and author, never the text) → feed-service | change stream → queue → worker | a relay run (100 ms), the queue, and the fan-out (see "Results") |
| an author's recent posts → a new follower's feed | change stream → queue (delivered after 2 s) → worker | the same |
| post texts → Redis | on the first read | one minute, whatever happens (episode 10b) |
| which accounts are celebrities → follow-service's memory, feed-service's memory | read again every 5 s and 10 s | 15 s |
| the top of a celebrity's posts → feed-service's memory | on the first read | 5 s |

### Calls

| Arrow | Kind | Timeout / retries |
|---|---|---|
| gateway → services | sync | 2 s connect, 5 s read, no retry; 502 if the service can't be reached, 504 if it is too slow |
| feed api → follow-service, post-service, for celebrities' posts | sync | 200 ms, no retry: without them the page is partial (episode 11) |
| feed api → post-service, for the texts | sync | 1 s, no retry; 503 without them |
| feed api → follow-service, whom a reader follows, to build their feed | sync | 200 ms a page of 1,000, no retry: the stored feed is the alternative |
| feed api → post-service, the newest posts of all those | sync | 3 s, no retry |
| worker → follow-service, post-service | sync | 3 s; the message comes back after its visibility timeout |
| post-service, follow-service → worker | async (SQS) | at least once; hidden for 30 s while a worker has it; after 10 attempts it goes to `feed-dead-letters` |

Posting is asynchronous from there on because the author has no use for knowing that every follower's feed is written.
Everything a page needs is a call, because the reader is waiting for it.

## Episodes

| # | Episode | Service | Options (❌ = broken on purpose) | Status |
|---|---|---|---|---|
| 1 | Baseline: post, follow, read, page | all | – | ✅ |
| 2 | The cursor | feed | `feed.cursor`: timestamp ❌, post-id | ✅ |
| 3 | Following a thousand people (deep dive 1) | feed | `feed.build`: on-read ❌, precomputed | ✅ |
| 4 | Posting to many followers (deep dive 2) | post | `posts.publish`: inline ❌, stream | ✅ |
| 4b | The post nobody sees (cross-service failure) | post | `posts.publish`: after-save ❌, stream | ✅ |
| 5 | What a feed entry is (deep dive 1) | feed | `feed.layout`: list ❌, entries | ✅ |
| 6 | One huge job (deep dive 2) | feed | `feed.jobs`: whole ❌, chunks | ✅ |
| 7 | Celebrities (deep dive 2) | feed | `feed.celebrities`: push ❌, hybrid | ✅ |
| 7b | Becoming a celebrity (deep dive 2) | follow | `follows.flag`: on-follow ❌, on-account | ✅ |
| 8 | Following somebody new | feed | `feed.on-follow`: nothing ❌, backfill | ✅ |
| 9 | Readers who are away | feed | `feed.fanout-to`: everyone ❌, active-only | ✅ |
| 10 | A viral post (deep dive 3) | post | `posts.cache`: none ❌, sharded ❌, redundant | ✅ |
| 10b | Editing it (deep dive 3) | post | `posts.cache-expiry`: day ❌, staleness | ✅ |
| 11 | follow-service hangs (cross-service failure) | feed | `feed.on-outage`: fail ❌, partial | ✅ |

Episodes 4b, 8, 9 and 11 aren't in the source; they are failures its design implies.

### What each episode shows

**1. Baseline.** Ada follows Bob and Cleo; their posts show up in her feed, newest first, and page by page. Following
twice is following once. Only an author edits their post. Nothing internal can be reached through the gateway,
and it passes on no body over 8 KB or of unknown length (`BodySizeTest`).

**2. The cursor.** Bob imports 25 posts in one millisecond; Ada scrolls in pages of 10.
- *timestamp* ❌, the source's cursor: the next page is "older than the last post's time", which also leaves out the other
  posts of that millisecond. 10 of 25 are ever shown.
- *post-id*: a UUIDv7 starts with the time and ends in random bits. Ids sort by time, no two are the same, and the next
  page starts exactly after the last post. The id is also the sort key of every table and index here.

**3. Following a thousand people.** One page of 20, for a reader who follows 10 accounts and one who follows 1,000.
- *on-read* ❌: whom do they follow, and what has each of those posted? 11 requests to DynamoDB for the first reader,
  1,002 for the second.
- *precomputed*: the posts were copied to the feed when they were made. 3 requests for either (who is this, which posts,
  their texts), 2 once a cache has the texts.
- On-read stays, as the way to build a feed that isn't stored and to read on where the stored one ends. It is slow and
  always right, which is what a fallback should be. It has a cost for the tests, too: it quietly repairs a short feed, so
  the contracts read pages small enough to come from what the workers wrote.

**4. Posting to many followers.** feed-service is down; later, it is up but can't write a single feed.
- *inline* ❌: post-service has the feeds written before it answers. Bob's post is refused with a 503, although it was
  saved. Nobody can post without feed-service.
- *stream*: saved, answered, and copied when the workers are back.

**4b. The post nobody sees.** post-service dies right after saving.
- *after-save* ❌: save, then put a message on the queue. Two writes to two systems, and the crash comes between them. The
  post is on Bob's own list and in nobody's feed, for good.
- *stream*: DynamoDB writes a change record together with the item. A relay reads the records and sends the messages; it
  saves how far it got, and after the restart it goes on from there. On AWS that is a Lambda trigger or EventBridge Pipes.
- Bob got a 500 for a post that exists. If he tries again there are two: creating a post has no idempotency key here
  ([api-design, episode 5](../../core-concepts/api-design) adds one).

**5. What a feed entry is.** Ada's feed holds 200 posts, and one more comes.
- *list* ❌, the source's table: one item per reader, with a list of ids, the new one put in front. DynamoDB charges an
  update for the whole item: with 36-character ids and author names, 9 write units to add the post and 9 to cut the list
  back to 200. Updates can't be batched, so it is a request per follower. A message that comes twice puts the post in
  twice, and one that is overtaken ends up in the wrong place.
- *entries*: an item per reader and post. One write unit however long the feed is, 25 in a request, sorted by the key.
  Writing it again changes nothing.
- **The other side:** DynamoDB adds [100 bytes of storage](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/CapacityUnitCalculations.html)
  to every item. The source's 2 KB for 200 posts (10 bytes an id) become roughly 40 KB as items of their own, so its 4 TB
  for two billion feeds would be some 80 TB (an estimate, not a measurement). Entries older than 30 days delete themselves
  (`expires_at`, free of charge), and readers who are away have none (episode 9).

**6. One huge job.** 2,000 followers; the worker dies after writing 1,700 feeds.
- *whole* ❌: the message stands for all the work, so all of it is done again: 3,700 entries written. A job that takes
  longer than its message stays hidden is even given to a second worker while the first is still at it. And with one
  worker, Bob's post to a single follower waits behind it.
- *chunks*: the message is only dealt out, 500 followers to a message on a second queue with workers of its own. The crash
  costs 200 entries written twice, and Bob's post doesn't wait.
- This is why the queue is SQS: a message belongs to one worker for a while, and comes back on its own if that worker goes
  quiet. In Kafka a huge job would hold up its whole partition.

**7. Celebrities.** An account with 150 followers, where 100 is the limit; two posts.
- *push* ❌: 300 feed entries.
- *hybrid*: none. The worker sees that the author is a celebrity and stops. Every reader's page is put together from the
  stored feed and the newest posts of the celebrities they follow, in the right order.
- Now every follower asks for the same celebrity's posts, from one partition of one index. The source doesn't mention it.
  The top of each celebrity's posts is the same for everybody, so feed-service keeps it for 5 s: 60 followers reading cost
  at most one query (`CelebrityReadsTest`).

**7b. Becoming a celebrity.** Nineteen people follow an account; the twentieth makes it a celebrity.
- *on-follow* ❌, the source's flag: the follow says "fetch these posts, they aren't copied". The twentieth follower's
  says so; the nineteen earlier ones don't. From then on those nineteen see nothing new. Correcting their follows is a write
  for each: for a real celebrity, the very fan-out the flag was to avoid.
- *on-account*: one write, for all followers, whenever they came. Few accounts are celebrities, so follow-service keeps the
  list in memory and picks out those a reader follows.
- Once a celebrity, always one: their posts since were copied to nobody, and would vanish with the flag.

**8. Following somebody new.** Ada follows Cleo, who has been posting for a while.
- *nothing* ❌: fan-out covers what comes next. Cleo's earlier posts never appear.
- *backfill*: a worker puts Cleo's recent posts into Ada's feed. If Cleo posts at that very moment, both the fan-out and
  the backfill write the post, and it is there once (episode 5).
- Only the newest 200 are put in. Below the last of them Ada's stored feed has a hole, so the feed remembers from which
  post on it is complete, and scrolling on from there is built on read (`BackfillEndTest`). That mark is set before the
  entries are stored and looked at after a page is read, or a page in between would skip posts (`PrecomputedFeedRaceTest`).
- **Not provable here:** DynamoDB's indexes follow their table with a short delay. A post could be missed by the fan-out
  (the follower isn't in the index yet) *and* by the backfill (the post isn't). So follow messages are delivered 2 s late,
  an SQS delay. DynamoDB Local has no such lag.

**9. Readers who are away.** Ada hasn't opened the app for 31 days; Bob posts 30 times.
- *everyone* ❌: 30 entries written for nobody.
- *active-only*: none. The worker looks up who was here in the last 30 days (a read unit each, a fifth of the price of the
  write unit for an entry). When Ada returns, her feed is built on read, once, and kept up to date from then on.
- The order matters. First she is marked as active, then the feed is built. The other way round, a post made in between
  would be in neither. For the same reason the worker's lookup is a consistent read. And if the build fails halfway, the
  next visit does it again (`InterruptedBuildTest`): otherwise her feed would fill up from the top and hide the hole.
- Twitter did the same in 2013: timelines were kept for users who had logged in within 30 days.

**10. A viral post.** 600 reads of one post, three cache nodes.
- *none* ❌: 600 reads of one item. A partition gives 3,000 read units a second, however large the table.
- *sharded* ❌: one read reaches DynamoDB, and the node that the post's id leads to gets all 600. Three nodes hold three
  times as many posts; for this one it makes no difference.
- *redundant*: each read asks a node at random. About 200 each, and 3 reads of DynamoDB. The price is that the nodes hold
  the same posts.
- A node that hangs costs one timeout a second, not the feed (`CacheNodeHangsTest`).

**10b. Editing it.** The caches are told to forget the post. Twice it goes wrong: the message doesn't arrive, and a reader
who fetched the old text just before the edit puts it into a cache just after.
- *day* ❌: "posts are rarely edited, so keep them for long" (the source). The old text stays for a day.
- *staleness*: copies live for the minute the requirements allow. Telling the caches is then an improvement, not something
  that has to work.

**11. follow-service hangs.** It takes connections and answers nothing.
- *fail* ❌: the feed needs the list of celebrities; 503.
- *partial*: 200 ms for that question, then the stored feed without the celebrities' posts, and `"partial": true`. It stays
  within the 500 ms, also for somebody who returns and whose feed can't be built now (`OutageLatencyTest`).
- post-service is different: without it there are ids and no texts, so that is a 503.

## Contracts

API and message specs are in [`contracts/`](contracts/README.md). The tests are in `system-tests/`: every service in its
own Spring context, on its own port, in one JVM, with DynamoDB Local, ElasticMQ and three Redis nodes in Testcontainers.
They count what DynamoDB says each request cost (`ReturnConsumedCapacity`) and what each Redis node counted itself.

| Contract | Asserts |
|---|---|
| `PagingContract` | 25 posts of one millisecond shown once each; a post made while scrolling moves nothing |
| `PageCostContract` | at most 8 requests to DynamoDB for a page, following 10 or 1,000 |
| `PostingContract` | 201 with feed-service down, and with every feed write held; the post arrives afterwards |
| `CrashAfterSaveContract` | a post that was saved reaches its followers |
| `FeedEntryContract` | 1 write unit per entry in a feed of 200; a repeated and an overtaken message |
| `LargeFanoutContract` | after a crash at most one chunk is written again; a small author's post isn't held up |
| `CelebrityContract` | no entries for a celebrity's posts, and every follower sees them in order |
| `BecomingACelebrityContract` | earlier followers see the next post; at most 3 writes to become one |
| `NewFollowContract` | an author's recent posts appear; a post made meanwhile is there once |
| `AbsentReaderContract` | nothing written for somebody away; everything there on return |
| `ViralPostContract` | no cache node gets more than 45% of one post's reads; at most one read of DynamoDB per node |
| `EditContract` | after the allowed staleness, 40 reads all show the new text |
| `OutageContract` | 200 with the stored posts and `partial`, and whole again afterwards |

```bash
./gradlew -p system-designs/news-feed build                          # everything that must pass
./gradlew :system-designs:news-feed:system-tests:knownBroken         # watch the 14 ❌ options fail
```

**Use JDK 25.0.3 or newer.** Up to 25.0.2, the timer behind virtual threads' timeouts can lose its order
([JDK-8370887](https://bugs.openjdk.org/browse/JDK-8370887)), and a thread that meant to wait a millisecond waits for
seconds. Checking a pooled connection before its next use is such a wait, so on 25.0.1 a read of the feed sometimes hangs
(see "A read that hung").

## Run it

```bash
# Infra only (DynamoDB Local, ElasticMQ, Redis, Jaeger); then run the service you're working on from the IDE or bootRun
docker compose -f system-designs/news-feed/compose.yaml up -d
./gradlew :system-designs:news-feed:feed-service:bootRun

# The whole system
./gradlew -p system-designs/news-feed bootBuildImage
docker compose -f system-designs/news-feed/compose.yaml --profile app up -d
docker compose -f system-designs/news-feed/compose.yaml --profile app down -v
```

Who is asking is the `X-User-Id` header, trusted as it is: signing in is out of scope, as in the source.

```bash
G=http://localhost:8100; J='Content-Type: application/json'
curl -X PUT -H 'X-User-Id: ada' $G/users/bob/follow
curl -H 'X-User-Id: ada' $G/feed                                             # empty; from now on ada is active
curl -X POST -H 'X-User-Id: bob' -H "$J" -d '{"content":"hello"}' $G/posts
curl -H 'X-User-Id: ada' "$G/feed?pageSize=10"                               # the post, within a second or so
```

| What | Where |
|---|---|
| gateway | 8100 (published) |
| post / follow / feed-service | 8101 / 8102 / 8103 (bootRun only) |
| DynamoDB Local, ElasticMQ, Redis | 8010, 9324, 6400–6402 |
| Jaeger | http://localhost:16693 (OTLP/HTTP 4325) |

### Memory budget

| Container | Limit | JVM `-Xmx` | Idle | After the load runs |
|---|---:|---:|---:|---:|
| DynamoDB Local (data in memory) | 768 MB | 256 MB | 137 MiB | 415 MiB |
| post-service | 448 MB | 192 MB | 226 MiB | 207 MiB |
| feed-api | 448 MB | 192 MB | 194 MiB | 190 MiB |
| feed-worker | 448 MB | 192 MB | 195 MiB | 184 MiB |
| follow-service | 384 MB | 128 MB | 188 MiB | 189 MiB |
| gateway | 384 MB | 128 MB | 181 MiB | 182 MiB |
| Jaeger (traces in memory) | 512 MB | – | 19 MiB | 85 MiB |
| ElasticMQ (a native binary) | 128 MB | – | 23 MiB | 29 MiB |
| 3 × Redis | 3 × 64 MB | – | 40 MiB | 40 MiB |
| **Sum** | **3.7 GB** | | **1.2 GiB** | **1.5 GiB** |

Up and answering 14 s after `docker compose up`.

### One post, one trace

Neither a change stream nor a queue carries a trace. The post's item and every message hold the W3C `traceparent`, and
whoever takes one up goes on from there. In Jaeger a post to one follower, 14 spans over four services:

```
   0.0 ms  gateway: http post /posts
   4.5 ms      post-service: http post /posts
   5.6 ms        post-service: dynamodb PutItem
  13.6 ms  ── the author has the answer ──
  55.2 ms        post-service: relay post                        (from the change stream, polled every 100 ms)
  60.0 ms          feed-service: new-post                        (from the queue)
  62.8 ms              follow-service: GET /internal/users/{id}             a celebrity?
  73.4 ms              follow-service: GET /internal/users/{id}/followers
  80.2 ms            feed-service: dynamodb BatchGetItem                    who was here lately?
  83.8 ms            feed-service: dynamodb BatchWriteItem                  the feed entry
```

With `FEED_BUILD=on-read` the trace of one page has a `dynamodb Query` span for every account followed (episode 3). A
follow's trace shows the 2 s its backfill waits (episode 8).

## Results

Apple M1 Pro (10 cores, 32 GB), Docker Desktop. Everything below comes from `load-tests/news-feed/measure.sh`.

### Counts

Requests and capacity units as DynamoDB reports them: the same on any machine. Times are from one laptop.

**What a page of 20 costs (episode 3).** Every account followed has posted. On-read is one query for each, half a read
unit apiece, plus one per thousand follows to list them.

| Accounts followed | on-read ❌: requests | read units | median | precomputed: requests | read units | median |
|---:|---:|---:|---:|---:|---:|---:|
| 10 | 11 | 5.5 | 18 ms | 2 | 1.5 | 8 ms |
| 100 | 101 | 51 | 30 ms | 2 | 1.5 | 8 ms |
| 1,000 | 1,002 | 506 | 139 ms | 2 | 1.5 | 7 ms |
| 5,000 | 5,006 | 2,530 | 672 ms | 2 | 1.5 | 7 ms |

At 5,000 accounts, on-read misses the 500 ms with a single reader and an idle database.

**What a post costs (episodes 5 and 6)**, if it is copied to everybody. One worker process, four threads per queue.

| Followers | Chunk messages | Feed entries (write units) | Read units (who is active) | Until the last follower has it |
|---:|---:|---:|---:|---:|
| 100 | – | 100 | 100 | 0.5 s |
| 1,000 | 2 | 1,000 | 1,000 | 0.4 s |
| 10,000 | 20 | 10,000 | 10,000 | 2.2 s |
| 100,000 | 200 | 100,000 | 100,000 | 12.0 s |

From 10,000 on, the time grows with the followers, if not quite as fast. A minute is a budget of that many feeds, whatever the hardware does in a
second: that is what a threshold is for.

### Where to put the threshold

A day of a synthetic network, counted rather than run (`ThresholdSweepTest`): 100,000 accounts follow 100 others each, the
popular ones far more often, and post once a day on average. Costs in millions of read units, a write unit counted as five
(the ratio of their [on-demand prices](https://aws.amazon.com/dynamodb/pricing/)). "Cached": the top of a celebrity's posts
is read at most once in 5 s, as feed-service does.

| Threshold | Accounts fetched | Largest fan-out | 3 reads a day | cached | 10 reads a day | cached | 30 reads a day | cached |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 300 | 3,828 | 299 | 30.6 | 30.6 | 50.3 | 50.3 | 106.5 | 55.3 |
| 1,000 | 997 | 998 | 35.9 | 35.9 | 50.5 | 38.3 | 92.3 | 38.3 |
| 3,000 | 290 | 2,995 | 39.9 | 37.9 | 50.5 | 37.9 | 80.6 | 37.9 |
| 10,000 | 73 | 9,825 | 43.8 | 41.6 | 50.5 | 41.6 | 69.5 | 41.6 |
| none: always copy | 0 | 99,242 | 51.5 | 51.5 | 51.5 | 51.5 | 51.5 | 51.5 |
| per pair (the paper) | – | – | 11.5 | – | 24.6 | – | 38.0 | – |

- **Without a cache, the number of followers is the wrong question.** Copying a post costs 5, fetching costs 0.5 for each
  read, so a pair breaks even at ten reads a post. Who reads less should fetch, who reads more should get copies, and how
  many others follow the author doesn't come into it. Deciding per pair is cheapest in every column, down to a fifth.
- **With the cache it is the right question.** Every follower reads the same few posts, so the more followers, the cheaper
  each fetch. Then some threshold beats always copying at any reading rate, by about a quarter here.
- **And it bounds the worst case**, which no average shows: the largest fan-out is the threshold, so the minute holds.
- The network is made up. Take the shape from this table, not the place of the minimum.

### Under load

k6 against the whole system in compose, each reader waiting for the answer. feed-api has one CPU (`compose.yaml`), one request
in a hundred is traced. Single runs of 20 s: read the ratios, not the last digit.

**Reading pages (episode 3).** Latencies are those of the pages that were answered.

| Accounts followed | Readers at once | on-read ❌: pages/s | p50 | p99 | refused | precomputed: pages/s | p50 | p99 |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 10 | 1 | 61 | 16 ms | 24 ms | 0 | 107 | 9 ms | 16 ms |
| 10 | 4 | 215 | 18 ms | 28 ms | 0 | 473 | 8 ms | 13 ms |
| 10 | 16 | 597 | 25 ms | 54 ms | 0 | 1,240 | 11 ms | 35 ms |
| 1,000 | 1 | 8 | 112 ms | 285 ms | 0 | 119 | 8 ms | 13 ms |
| 1,000 | 4 | 9 | 407 ms | 955 ms | 0 | 476 | 8 ms | 14 ms |
| 1,000 | 16 | 9 | 893 ms | 1,226 ms | 283 of 471 | 1,168 | 13 ms | 32 ms |

Nine pages a second are about 9,000 queries a second, and that is all there is, however many readers ask.

**A viral post (episode 10).** 500 followers, 32 reading at a time, the same post on top of every feed.

| Option | Reads/s | p99 | Reads that reached DynamoDB | Reads per cache node | Busiest node |
|---|---:|---:|---:|---|---:|
| none ❌ | 1,530 | 58 ms | 30,609 | – | – |
| sharded ❌ | 1,667 | 44 ms | 0 | 0 · 0 · 33,340 | 100% |
| redundant | 1,708 | 40 ms | 0 | 11,405 · 11,322 · 11,434 | 33% |

On a laptop all three are about equally fast: feed-api's one CPU is the limit, and DynamoDB Local has no partitions to overload. What
differs is where the reads land. `none` sends 1,530 a second to one item, half a unit each: a quarter of what a partition on
AWS gives, from one small feed-api. (The caches were filled during the warm-up; a copy is loaded again once a minute per node.)

### The fallback that took everything down

The first load runs of `on-read` ended with post-service gone, and with it every feed, also the precomputed ones: they need
their posts' texts. With 16 readers following 1,000 accounts, each page missed its 3 s timeout, but post-service didn't know
that nobody was waiting any more. Each request had started a thousand threads and went on with its queries while new ones
came in, until the 192 MB heap was full.

It matters beyond a ❌ option, because the finished design builds feeds on read too, as its fallback. So now an instance builds
at most four at a time (`posts.feed-reads-at-once`), each with 32 queries at once, and refuses the rest after half a second
(`PostStoreLoadTest`). A refused reader gets what is stored, marked `partial`. In the same run as before, post-service keeps
building its nine pages a second and answers everybody else.

### A read that hung

While this was built, a read of a celebrity's followers now and then hung until a timeout. Nothing was
logged, no service was busy. A dump of all threads at such a moment showed 16 virtual threads inside HttpClient's check
whether a pooled connection is still open: a read with a timeout of one millisecond, two seconds old. The threads that
run virtual threads were idle. Only the timer that should have woken the 16 hadn't.

- On JDK 25.0.1 the stress test hung within seconds, both times it ran. On JDK 26 it made 112,200 reads
  without a hang.
- JDK-8370887 describes it: replacing a cancelled timer could break the order of the heap that holds them. The source of
  `DelayScheduler` is the same in 25.0.1 and 25.0.2; the correction came with 25.0.3.
- The link between the two is the evidence above, not a proof: a small program with nothing but timers did not show the
  hang on 25.0.1.
- Every timed wait of a virtual thread uses this timer. The check makes it visible because it is the one wait that is
  *meant* to run out, on every request.

## Emulator fidelity

| Feature | Here | On AWS | How the episodes stay honest |
|---|---|---|---|
| Capacity units | DynamoDB Local reports them per request, sized like the service ([dynamodb module](../../key-technologies/dynamodb), probed) | [the same rules](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/read-write-operations.html) | episodes 3, 5, 6, 7 and 9 count them |
| Throttling | none, and no partitions | [3,000 read and 1,000 write units a second](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-partition-key-design.html) per partition | episode 10 counts reads of one item; no test waits for a throttle |
| Index lag | none | global indexes are [eventually consistent](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GSI.html) | episode 8's delay is explained, not proven |
| Deleting by TTL | accepted, not carried out | within a few days | reads look no further back than the entries are kept |
| A queue's visibility timeout, long polls, delays, dead-letter queue | ElasticMQ has them (probed: hidden for 2.02 s with a timeout of 2 s) | [the same](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-visibility-timeout.html) | episode 6 |
| Duplicates out of nowhere | never | [on rare occasions](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/standard-queues-at-least-once-delivery.html) | episode 5 sends the message twice itself |

## Claims checked

| The source says | What we found | What we built |
|---|---|---|
| A timestamp as the cursor | loses posts that share a millisecond (episode 2) | the post id, a UUIDv7 |
| A feed is an item with a list of about 200 ids; a new post is put in front | right about the 2 KB of storage; but DynamoDB [charges an update for the whole item](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/read-write-operations.html), and a repeated message adds the post again | an item per entry |
| A flag on the follow marks accounts that aren't copied | leaves out everybody who followed earlier (episode 7b) | a flag on the account |
| Whether to copy depends on the number of followers | [Silberstein et al.](https://sns.cs.princeton.edu/assets/papers/2010-sigmod-silberstein.pdf) decide per pair, by how often the reader reads and the author posts. See "Where to put the threshold" | the number of followers, for another reason than cost |
| Keep cached posts for long, invalidate on edit | an invalidation can get lost, or overtaken by a reader filling the cache (episode 10b) | at most a minute |
| SQS delivers at least once | [yes](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/standard-queues-at-least-once-delivery.html), "design your applications to be idempotent" | entries that can be written twice |

From companies that run one: [Twitter in 2013](https://highscalability.com/the-architecture-twitter-uses-to-deal-with-150m-active-users/)
copied tweets to timelines of at most 800 entries in Redis, only for users active in the last 30 days, and was about to stop
copying for its largest accounts. [Facebook's Multifeed](https://engineering.fb.com/2015/03/10/production-engineering/serving-facebook-multifeed-efficiency-performance-gains-through-redesign/)
went the other way: recent actions sit in the memory of a set of leaf servers, and a feed is put together when it is read.

## Known limits

- The follower count is one item per account, changed in a transaction with the follow. An account that thousands follow in
  the same second is a hot item (a write unit limit of 1,000 a second, two units per transactional write). Counting in shards
  would help ([dynamodb, episode 7](../../key-technologies/dynamodb)).
- Two instances of post-service would both relay the whole stream: twice the messages, the same feeds.
- The stream keeps its records for 24 hours. If post-service is down for longer, posts are missing from feeds (it logs this).
- A message that fails 10 times goes to `feed-dead-letters`, where an operator has to send it back. An outage of
  follow-service of more than about five minutes does that to the posts made in its first minutes.
- A feed with less than a page in the last 30 days is built on read every time. Whoever has one follows few people who post
  little, so that is cheap.
- Readers see a celebrity's posts missing for up to 15 s after the account became one, until both lists are read again.
- A reader who returns at the very moment somebody posts can miss that post on AWS: if the fan-out came just before they were
  marked as active, and the index by author is still behind when their feed is built. It takes an index lag longer than the
  relay and the queue together (60 ms here), and DynamoDB Local has none to test with.
- Several readers who miss the cache together each read DynamoDB ([scaling-reads, episode 7](../../engineering-patterns/scaling-reads)
  lets one do it for all).

## Built in more depth in

| Idea | Module |
|---|---|
| Keyset pagination | [news-aggregator](../news-aggregator), [elasticsearch](../../key-technologies/elasticsearch) |
| Precomputed reads, caches, hot keys, stampedes | [scaling-reads](../../engineering-patterns/scaling-reads), [redis](../../key-technologies/redis), [consistent-hashing](../../core-concepts/consistent-hashing) |
| Partition keys, conditional writes, streams | [dynamodb](../../key-technologies/dynamodb) |
| Outbox and change streams | [change-data-capture](../../key-technologies/change-data-capture), [webhooks](../webhooks) |
| Queues, leases, poison messages | [long-running-tasks](../../engineering-patterns/long-running-tasks), [kafka](../../key-technologies/kafka) |
| Spreading writes to a hot key | [scaling-writes](../../engineering-patterns/scaling-writes) |

## Further reading

- [Hello Interview: Design Facebook's News Feed](https://www.hellointerview.com/learn/system-design/problem-breakdowns/fb-news-feed),
  the breakdown this is built from
- Silberstein, Terrace, Cooper, Ramakrishnan: [Feeding Frenzy: Selectively Materializing Users' Event Feeds](https://sns.cs.princeton.edu/assets/papers/2010-sigmod-silberstein.pdf) (SIGMOD 2010)
