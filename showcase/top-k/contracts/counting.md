# Counting

loan-counter's rules: how loans become counts on four shards, how far it says it has counted, and how the lists go out. Test vectors: `vectors/counting.json`, `vectors/merge.json`, `vectors/shards.json`. "The clock" is loan-counter's own, handed to it as an `InstantSource`.

## The shards

Partition *p* of `loans` is counted on shard *p* modulo the number of shards: with four of each, on `loans_p`. A title's partition is what Kafka's producer makes of its key (`vectors/shards.json`), so all of a title's loans are on one shard. All four databases have the same schema; what is marked "shard 0"
is used there only. Every `title_id` is `text COLLATE "C"` (gap 17). Times are `timestamptz`.

| Table | Key | Other columns | |
|---|---|---|---|
| `shard_identity` | `id` = 1 | `shard`, `shards`, `partitions`, `time_zone` | written at the first start. **Any other value later: the service doesn't start**, and says which one |
| `imports` | `name` | `imported_at` | `opening`: see "Opening figures" |
| `window_position` | `id` = 1 | `minute` | the minute the last 60 minutes stand at; the row every writer locks first |
| `request_keys` | `request_key` | `copy`, `received_at` | which copy of a request counts here |
| `loans_by_minute` | `title_id`, `minute` | `loans` | hypertable, a chunk per hour |
| `loans_last_hour` | `title_id` | `loans` | the running sum of the minutes in the window; no row with 0 |
| `loans_by_hour` | `title_id`, `hour` | `loans` | hypertable, a chunk per week |
| `loans_by_day`, `loans_by_month` | `title_id`, `day` / `month` | `loans` | `day`, `month`: the first moment of the day or month in the network's zone (`windows.md`) |
| `loans_ever` | `title_id` | `loans` | |
| `window_totals` | `kind`, `start` | `loans`, `came_in_later` | `kind`: `minute`, `hour`, `day`, `month`, `ever` (its `start` is 1970-01-01T00:00:00Z) |
| `positions` | `partition` | `topic_id`, `next_offset`, `counted_up_to` | the next offset to read, and the mark; null before the first mark |
| `tallies` | `id` = 1 | `loans`, `repeats`, `row_updates` | what this shard has ever counted, skipped and written |
| `set_aside` | `id` (generated) | `partition`, `first_offset`, `last_offset`, `request_key`, `copy`, `loans`, `reason`, `loaned_from`, `loaned_to`, `set_aside_at` | |
| `gaps` | `id` (generated) | `partition`, `reason`, `from_offset`, `to_offset`, `loaned_from`, `loaned_to`, `noticed_at` | |
| `published` | `key` | `revision`, `loans`, `came_in_later`, `status`, `sent_at` | shard 0: the sheets that have been sent |

Shard 0 also has the sequence `snapshot_revision`. Each table of loans has the index its top list is read from: (`<time>`, `loans DESC`, `title_id`), or (`loans DESC`, `title_id`).

## Reading

One thread, one consumer, group `loan-counter`: `isolation.level` `read_committed`, no auto-commit, `auto.offset.reset` **`none`**, `session.timeout.ms` 10,000, `heartbeat.interval.ms` 3,000. The client is made inside the loop that tries again (gap 3).

- **For one second** the loans that were read are summed in memory, per shard, **kept apart by copy** (the header `copy`): loans per title and minute, `came_in_later` per sheet (`windows.md`), and whether this part has the request's first loan (header `first`). 50,000 loans end the second early. Then each shard gets one write, a *flush*.
- **A flush goes from one position to the next.** `from` is where the partition stood after the flush before, `to` is the consumer's own position after the last poll, not "the last record + 1": commit markers and aborted transactions take offsets too. A second without loans is a flush all the same: it moves position and mark.
- **After any failure** (a shard, Kafka, a position that isn't where it should be) and after losing partitions, everything in memory is dropped and the thread goes back to "Where to go on", every second, for ever. Meanwhile it goes on polling with its partitions paused, so that the group doesn't throw it out after 5 minutes.
- Partitions handed over in good order are flushed first. A clean stop flushes, then leaves the group.

## The flush

One transaction on one shard, **always in this order**:

1. **The window position:** `SELECT minute FROM window_position FOR UPDATE`. Null: set it to the clock's minute.
2. **The request keys:** each key in the flush is claimed for the first copy seen (`INSERT … ON CONFLICT DO NOTHING`, then read). Only the claimed copy's loans count, also those of a copy that is spread over two flushes. A part of another copy is skipped, and is one *repeat* if it has the request's first loan: so the repeats of all shards add up to requests.
3. **Minutes and the running sum:** a loan whose minute is older than the window's first gets no minute row (that minute never comes back). Minutes after the window's are written and wait. The running sum gets what lies inside.
4. **Hour, day, month, ever, and `window_totals`** of each and of the minute, with `came_in_later`.
5. **Position and mark:** `UPDATE positions SET next_offset = :to … WHERE partition = :p AND topic_id = :topic AND next_offset = :from`. **Not exactly one row: everything rolls back** (gap 9). Then the mark, and `tallies`.

Every other transaction that writes to a shard begins with step 1 too: moving the window, clearing up, noting a gap.

**A shard that refuses the flush for its content** (SQLSTATE class 22 or 23) gets it once more in one transaction, copy by copy, each behind a savepoint. A copy that is refused again is rolled back to its savepoint, its claim too, and noted in `set_aside` (`refused-by-database`). Position and mark move once, at the end. A record that can't be read (no JSON, not the schema, a header missing)
is set aside before that (`unreadable`). Any other failure isn't about the content: everything is tried again. The records themselves stay in Kafka for 14 days under the offsets noted.

## The mark

What `countedUpTo` rests on: *every loan that was answered with 202 before the mark is in the counts beside it*.

1. After each flush, for every partition without an open question: take the clock's time, then ask Kafka for the partition's end **including uncommitted records** (`listOffsets`, latest, `READ_UNCOMMITTED`, 1 s). The question is that end, with the time **less 250 ms**.
2. A flush whose `to` has reached the question's end answers it: `counted_up_to` becomes the question's time, unless it is later already. In the same transaction as the position.
3. One question at a time per partition. A new one would move the goal on for ever while loans come in.

*Decided here:* the 250 ms. The 202's time is by loan-ingest's clock, the mark by loan-counter's. As long as the two agree to 250 ms the mark claims nothing that isn't true; further apart it could, which is a stated limit. Never ask the consumer for its end (`endOffsets`): it answers with the last stable offset, and a request committed behind somebody else's open transaction would be called counted.

## Where to go on

When partitions are assigned, and after every failure, for each of them: the stored row, the topic's id, its earliest offset, its end (uncommitted records included).

| Stored | Go on at | Gap |
|---|---|---|
| nothing | as if 0 were stored for this topic | – |
| this topic, from earliest to end | the stored position | – |
| this topic, before the earliest | the earliest | `records-expired`: from the stored position to the earliest |
| this topic, after the end | the end | `log-shorter`: from the end to the stored position. Never from the start: what was counted would count again |
| another topic id | the earliest | `topic-recreated`: from the stored position, end unknown (null) |

The row in `positions` is made here, the first time, with the topic's id. A gap and the new position are written in one transaction, conditional on the old one. The missing loans can have been lent between `counted_up_to` − 7 days − 5 minutes (`loaned_from`; without a mark: 1970) and the moment it was noticed + 1 minute (`loaned_to`). For something set aside it is the span of its own loans (the latest + 1 ms) if they can be read, else the record's time − 7 days to + 1 minute.

## Status

A window or sheet `[start, end)` is **incomplete** if a gap or something set aside, on any shard, overlaps it: `loaned_from < end` and `loaned_to > start` (`loaned_to` is excluded, like every end). *Ever* is incomplete with any. Nothing here ends that by itself; what the office does then is outside this app.

A sheet is `incomplete`, else `final` once `countedUpTo` ≥ its end + 7 days + 5 minutes, else `open`. *(Decided here: `incomplete` as a third status, and the board says it too. The plan only says that such a sheet never becomes final.)*

## Publishing

Every 2 s, by one instance at a time.

1. On a connection to shard 0, in a transaction that stays open to the end: `pg_try_advisory_xact_lock(hashtext('snapshots'))`. Not free: this round is somebody else's (gap 10).
2. A new revision from `snapshot_revision`. `computedAt` is the clock now; it decides the minute, today and this month for all four shards.
3. Shard by shard, in order, a transaction each: lock the window position; move it to that minute (it never goes back; it is further already: end this round); read the four windows' first 1,000, their totals, all listed sheets' totals, marks, gaps and what was set aside.
4. **Any shard fails, or a partition has no mark yet: nothing is sent.**
5. The four lists are merged: most loans first, equal counts by the bytes of the title id, cut at 1,000. `countedUpTo` is the oldest of all marks.
6. A sheet goes out if it was never sent, if `loans`, `cameInLater` or `status` differ from `published`, or if it was last sent 10 minutes ago or more. Its lists, total and marks are read in a second transaction per shard, and it carries what that one says.
7. Send, in this order: changed sheets, the four boards, `sheets`, `counting`, then tombstones for sheets that have left the list. Wait for all, 1 s at most (gap 11). `published` gets what was taken; commit, which frees the lock.

Moving the window from *a* to *b*: add the minutes that come in, take away those that leave, delete what is 0; by 60 minutes or more: from the minute rows. Every record is right by itself, so a round of which only a part arrived does no harm. *(Decided here: the ten minutes. They put right a sheet that an instance sent after it had lost its lock, and keep the topic short.)*

If the lock's connection breaks while records are being sent, another instance can publish at the same time: the revisions decide (`redis.md`).

## Opening figures

`OPENING_FIGURES` names a file (`data/opening.csv` is the local one; default: none): `titleId,loans` with that header line, loans from 1 up, each title once. Before the first flush each shard takes its own titles into `loans_ever` and `window_totals`, with a row in `imports`, in one transaction. With that row there, the file is never read again.
Each loan in it counts in *ever* and nowhere else.

## Clearing up

Once a minute, per shard, beginning with the window position:

| What | Kept |
|---|---|
| `loans_by_minute`, `window_totals` of minutes | 2 hours behind the window's first minute; whole chunks |
| `loans_by_hour`, `window_totals` of hours | 5 weeks; whole chunks |
| `request_keys` | until the shard's oldest mark is **8 days** past `received_at` (gap 7), 10,000 rows at a time. No mark: nothing goes |
| days, months, ever, `gaps`, `set_aside` | for good |

8 days are enough: a loan is refused 7 days after it was lent, so the last copy that is taken comes at most 7 days and a minute after the first. By the mark and not by the clock, because a copy may wait in Kafka for as long as counting is down.

## Connections

A pool of 4 per shard: reading, publishing (two on shard 0), clearing up. 2 s for a connection, 10 s for an answer (`socketTimeout`), `idle_in_transaction_session_timeout` 15 s, so that a frozen instance doesn't hold the window's lock for ever. The service starts without its databases and without Kafka, and goes on trying: connect, migrate (`db/counter`), check the identity, import.
Ready once all four shards answer, Kafka answers, and the reading thread has been round within the last 10 s.
