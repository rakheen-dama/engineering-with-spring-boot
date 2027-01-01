# The two topics

JSON as in `events/*.schema.json`; readers ignore fields they don't know. Keys and headers are UTF-8 text.

| | `loans` | `top-titles.snapshots` |
|---|---|---|
| Written by | loan-ingest | loan-counter |
| Read by | loan-counter, group `loan-counter`, `read_committed` | top-titles, every instance all of it from the start, no group |
| Partitions | 4 | 1 |
| Key | `titleId` | see below |
| Kept | 14 days (`retention.ms` 1209600000) | compacted (`cleanup.policy=compact`) |
| Other settings | – | `segment.bytes` 16777216, `segment.ms` 60000, `max.message.bytes` 1048576 |
| Declared by | loan-ingest and loan-counter, whoever comes first | loan-counter |

**Declaring** happens in the background, again every second until Kafka answers (gap 4), and only if `INGEST_CREATE_TOPICS` / `COUNTER_CREATE_TOPICS` is true. No service waits for Kafka to start. A topic that is there with another number of partitions is left alone, and loan-counter doesn't count: it isn't ready and says why.

## `loans`

One record per loan, **a request is one Kafka transaction**, in the request's order. The record's timestamp is the time of sending (never `loanedAt`: retention goes by it). The partition is the producer's own choice for the key.

| Header | What |
|---|---|
| `request-key` | `<deskId>:<Idempotency-Key>:<fingerprint>` |
| `copy` | a UUID, new for each attempt |
| `first` | `1`, on the request's first loan only. Every other record doesn't have it. *(Decided here: so that a repeated request counts as one repeat, not once per shard.)* |
| `traceparent` | the trace of the request |

**The fingerprint** is the first 16 bytes, in hex, of SHA-256 over each loan in order: the text of `titleId` (UTF-8), 0x00, the text of `loanedAt` **as it was sent**, 0x01. So the same key with other loans, or the same loans in another order, is another request, and counts. Test vectors: `vectors/handing-in.json`.

**Sixteen producers** per instance with the transactional ids `loan-ingest-<INGEST_INSTANCE>-0` to `-15`, all opened at the start, **side by side** (measured: 1.0 to 1.6 s until a reader moves on; one after the other 4 to 5 s), which ends what a predecessor left open (gap 6). `transaction.timeout.ms` 10,000; the broker looks for transactions past it every 2 s.

- **First come, first served:** requests waiting for a producer get one in the order they came. (Measured: in an unfair queue 34 of 50 connections were starved past their limit. Spring's own strategy for fixed names doesn't wait at all, it throws.)
- A request waits for a free producer for **at most 1 s**, and that second is part of its 2 s for sending. Nothing free by then: 503 `busy` if any transaction of this instance was committed during that second, else 503 `not-recorded`. *(Decided here: when Kafka dies, the desks' requests hold all sixteen for up to 4 s, and "too much at once" would be the wrong reason.)* *(The plan says both "within its 2 s" and "at most 1 s"; the shorter one holds.)*
- The 2 s cover waiting and sending. A send that began in time can take 1 s more, the commit or abort another: 4 s in all, then 503 `not-recorded`.
- A producer whose transaction ended in doubt is closed and opened again under the same id **after** the answer, not during it, once a second until it works. None open: 503 `not-recorded` at once.
- **202 only after the commit has returned.** `acceptedAt` is taken after that.

## `top-titles.snapshots`

One publication is one **revision**: a number that only grows, in the header `revision` of every record (as decimal text, on tombstones too) and in the JSON. `counting.md`, "Publishing", says what goes when and in which order.

| Key | Value | When |
|---|---|---|
| `board:last-60-minutes`, `board:today`, `board:this-month`, `board:ever` | `events/board.schema.json` | every publication |
| `sheet:hour:<id>`, `sheet:day:<id>`, `sheet:month:<id>` | `events/sheet.schema.json` | when the sheet changed; at the latest after 10 minutes |
| `sheet:…` | null, a tombstone | when the sheet has left the list |
| `sheets` | `events/sheets.schema.json`: the list, without titles | every publication |
| `counting` | `events/counting.schema.json`: the operator's figures | every publication |

**A sheet's own `countedUpTo` is that of when it was sent.** The list in `sheets` is new every 2 s and names each sheet's `revision`. Is that the revision of the sheet at hand, nothing has changed since, and the list's `countedUpTo` holds for it too. top-titles answers that way (`redis.md`, "Reading").

The producer waits at most 1 s for anything (`max.block.ms`, `request.timeout.ms`, `delivery.timeout.ms` 1,000; `linger.ms` 0) and is idempotent: one partition, so what was sent first is there first. No traces: nobody asked for a publication.

## The operator's figures

`counting`. Everything comes from the shards and from Kafka, so it doesn't matter which instance publishes.

| Field | What |
|---|---|
| `partitions[].position`, `.end` | `next_offset`, and the partition's end with uncommitted records, asked for by the publisher (1 s; no answer: no publication) |
| `.waiting` | `end − position`, at least 0. Commit markers count, so it is "about" |
| `.countedUpTo` | the partition's mark |
| `.loansPerSecond`, `.rowsPerSecond` | from `tallies`, over the time since this instance's publication about 10 s ago; its first one: 0 |
| `.held` | true if `waiting` > 0 and the position is the partition's end for `read_committed`: a transaction is open, and nothing can be read |
| `repeats.requests`, `.lastMinute` | requests that were repeats and not counted again: ever, and in the last 60 s (or since this instance began to publish) |
| `setAside.count`, `.latest` | rows in `set_aside`, the latest 20 of them. `deskId` is the part of the key before the first `:`; null if unreadable |
| `gaps.count`, `.latest` | rows in `gaps`, the latest 20 |

A board's `waiting` is the sum of all partitions'.
