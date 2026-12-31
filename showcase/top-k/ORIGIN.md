# Origin

**Source:** [`system-designs/top-k`](../../system-designs/top-k/README.md), last changed in commit `45c3862f`, read at `4cd73ef6`. Planned and approved on
2026-12-31 ([PLAN.md](PLAN.md), with the decisions and the risk checks at its end).

The code started from the lesson's services and was reshaped. It does not depend on lesson code.

## The scenario these choices assume

One country's library network: a few hundred loans a second, bursts of 10,000 a second when desks reconnect, up to a few million titles, and far more readers
than desks. A wrong count costs money, because authors are paid per loan. A count that is ten seconds old costs nothing, as long as the board says so.

## Choices kept

| Concern | Kept | From the lesson | Switch to … if |
|---|---|---|---|
| Taking loans in | a request is one Kafka transaction | ep 11, `RequestOnceTest` | – |
| Where a loan goes | the title is the key | ep 7, `VideoKeyShardsTest` | a single title outgrows one partition: split its loans over several keys, add them up when reading |
| The same request again | each shard counts the first copy it sees | ep 11; one row per request, not per loan | desks can't keep a sealed request: an id per loan, and its row |
| Write cost | summed for a second, one write per shard | ep 4; measured: 0.7 to 1.7 rows a view at 16,000/s | – |
| A crash between counting and the position | the position is in the same transaction as the counts | ep 5, `OffsetsInDbCrashTest` | – |
| Which time counts | when the book was lent | ep 6, `EventTimeTest` | – |
| Shards | four databases, one for each partition; their lists are merged | ep 7, `ShardMergeContract` | – |
| Day, month, ever | rollup tables, written with the hour | ep 8; measured: a top 10 reads 10 rows at any size | many more grains: TimescaleDB's continuous aggregates (ep 8b) |
| The last 60 minutes | a running sum, moved every minute | ep 9; measured: 407 rows read for a move, against 13,212 | – |
| Exact or nearly | exact | ep 10 | the things counted have no bound and a little too much is fine: the 0.01% sketch, 1.6 MB a window |
| Serving readers | computed once, sent through a compacted topic, kept in Redis | ep 2, `PrecomputedReadsTest` | a board for each reader or branch |
| Counting is down | the last figures, with their time | ep 3, `ServeStaleTest` | – |

The measurements are the lesson's; its README has their setup. This app's own are in [README.md](README.md).

## Names

| | Lesson | Here |
|---|---|---|
| Services | gateway, view-ingest, counter-service, topk-service | gateway, loan-ingest, loan-counter, top-titles |
| The callers | k6 scripts | desks, the stand-in, with books of its own |
| What is counted | a view of a video | a loan of a title |
| Topics | `views`, `topk.snapshots` | `loans`, `top-titles.snapshots` |
| Shards | `counter_0` to `counter_3` | `loans_0` to `loans_3` |
| Tables | `views_by_minute`, `views_by_hour`, `views_by_day`, `views_by_month`, `views_total` | `loans_by_minute`, `loans_by_hour`, `loans_by_day`, `loans_by_month`, `loans_ever` |
| | `views_last_hour`, `slide`, `offsets`, `counted_requests` | `loans_last_hour`, `window_position`, `positions`, `request_keys` |
| | – | `window_totals`, `tallies`, `set_aside`, `gaps`, `shard_identity`, `imports`, `published` |
| Redis | user `topk`, keys `topk:*` | user `titles`, keys `top:*` |
| Handing in | `ViewsController`, `TransactionalSends`, `Senders`, `ViewEvent` | `LoansController`, `Recorder`, `Producers`, `LoanEvent` |
| Reading | `ViewConsumer`, `BatchedIngest`, `Deltas`, `Flush` | `Reader` and `Session`, `Second`, `Sums`, `Flush` and `FlushWriter` |
| Counting | `Rollups`, `RunningSum`, `RequestKeys`, `ShardDatabases` | `Additions`, `LastHourMove`, `RequestKeys`, `Shards` |
| Publishing | `SnapshotPublisher`, `Snapshot` | `PublishingLoop` and `Publisher`, `Publication` with `Board`, `Sheet`, `CountingFigures` |
| Serving | `SnapshotListener`, `PrecomputedReads`, `TopKController` | `Copying`, `Snapshots`, `Figures`, `BoardController` |

## Dropped

- Every ❌ option: a write per view, loans sent one by one, arrival time, the position in Kafka, hour rows, the last hour from its minutes or as a fixed hour, the viewer as key, computing for
  every reader, cache-aside, snapshots that expire.
- The working alternatives that are off by default: the sketch in Redis with its user, and the continuous aggregates.
- What is then without a user: `CounterClient`, `/internal/top-k`, `/internal/explain`, `/internal/stats`, the option properties, the test seams, the interfaces left with one
  implementation. QA kills containers instead.

## Changed on purpose

- **`countedUpTo` instead of `asOf`.** The lesson says when a list was computed. This says how far counting got: every loan answered before that moment is in.
- **The last 60 minutes include the minute under way.** The lesson's end at the last full one, so a loan showed up to a minute late.
- **A list goes out every 2 s,** not 5.
- **The lesson's closed windows are the sheets,** and say how many loans came in after they closed. They travel like the board: no other call, service or store.
- **Days and months are the network's,** not UTC's.
- **No borrower.** The lesson's events carry a viewer's id that counting never uses. Here nobody sends one.
- **Kafka's broker is 4.2.2,** while the client stays Spring Boot's 4.4.0. Killed twice with transactions open, a 4.4.0 broker lost commit markers and counting stood still for good: 6 of 6
  runs, against 0 of 3 on 4.2.2. It is [KAFKA-20734](https://issues.apache.org/jira/browse/KAFKA-20734), fixed in 4.3.3 and 4.4.1, neither released on 2026-12-31. Move to 4.4.1 once it is.

## Gaps in the lesson's code, closed here

Each has a test. PLAN.md numbers them the same way; [`contracts/README.md`](contracts/README.md) says where each rule stands.

1. One loan dated in the year 0000 stopped all counting. Loans are at most 7 days old, and a request that a shard refuses is set aside.
2. Old figures looked fresh. See `countedUpTo`.
3. The consumer could die without a word. It is made inside the loop that tries again, and readiness says when nobody reads.
4. Topics were made only if Kafka was up at the start. Now whenever it comes.
5. A restarted reader service took everybody's board back in time. Every list has a revision, and Redis takes only a higher one.
6. A crash in the middle of a transaction held up counting for a minute. The successor ends it; without one Kafka does, after 10 to 12 s.
7. A repeat after an hour counted twice. Keys live 8 days, longer than a loan may be late.
8. Records lost by Kafka were skipped in silence. The gap is noted, and boards and sheets that it touches say `incomplete`.
9. Two counting instances could count twice. A position moves only from where the write began.
10. Every instance published. Now one at a time.
11. Publishing hung for a minute without Kafka. Now 1 s.
12. A closed day never ended. A sheet is final a week after its end.
13. Anybody could report anything. Each desk has a pass.
14. As many Kafka producers as requests. Now sixteen, and first come, first served.
15. The code claimed keys before it locked the position. The position first, always.
16. Redis without its memory stayed empty until the next list. top-titles fills it again from the topic.
17. The shards and the merge sorted equal counts in two orders. Both go by the bytes of the id.

## Decided while building

- **The mark asks for the end of the partition with uncommitted records.** The consumer's own idea of the end would have called loans counted that weren't (wrong in 21 of 21 runs with transactions held open).
- **Which copy counts is each shard's own decision.** So a request can count from its first copy on one shard and from its second on another; the loans are the same.
- **Any "I don't know you" between our own services is a 502 for the desk,** never a 401: a desk would give its loans up for good.
- **An answer that got lost is asked for again,** by the desks, the page and QA alike.

## Added beyond the lesson

- The React UI: the board, the wall screen, a title, the sheets with their CSV, the counting room, the desks.
- A catalogue of 600 made-up titles, opening figures from before Dueslip, and the comparison with the desks' own books.
- What the backend did, as facts next to its answers, with links to the traces.
- The showcase's production defaults (README).
