# Messages

Between the services there are three queues (SQS), all read by feed-service's workers. Storage's event is an HTTP call, last on this page. Bodies are JSON as in `schemas/`, one message each; the attribute `traceparent` (String) continues the trace, and may be missing. Nothing in a body is secret, and no body is logged.

| Queue | Sent by | When | Body | Delay |
|---|---|---|---|---|
| `feed-fanout` | post-service's relay | a post was written | `post-created` | 0 |
| `feed-fanout-chunks` | feed-worker | an author has more than 500 followers | `fanout-chunk` | 0 |
| `feed-follows` | follow-service's relay; feed-worker for the second look | somebody followed or unfollowed | `follow-changed` | 2 s; the second look 120 s |
| `feed-dead-letters` | feed-worker, and SQS itself after 1,000 tries | a message can't be read | as it came | – |

**At least once, in no particular order.** Every handler bears a second time and a late time.

## The queues

feed-service makes them, whichever role starts first: in the background, again every 2 s until SQS answers. They live on a volume, so **one that is there is kept and given these attributes** (`SetQueueAttributes`; `CreateQueue` with other attributes than it has is refused). Whoever sends to a queue that isn't there yet tries again.

| Attribute | `feed-fanout`, `feed-fanout-chunks` | `feed-follows` | `feed-dead-letters` |
|---|---|---|---|
| `VisibilityTimeout` | 30 | 30 | 30 |
| `DelaySeconds` | 0 | 2 | 0 |
| `MessageRetentionPeriod` | 345600 (4 days) | 345600 | 1209600 (14 days) |
| `RedrivePolicy` | `feed-dead-letters`, `maxReceiveCount` 1000 | the same | – |

The delay of `feed-follows` gives the index `by-author` time: a post whose fan-out hadn't seen the new follower yet must be found by the backfill.

## The workers

Four threads for each queue, one message at a time, long polls of 5 s. Only instances with the role `worker` have them. A handler has 20 s in all, less than the message stays hidden, then it gives up as if something were away.

**What becomes of a message** (gap 5):

| What happened | Then |
|---|---|
| done, or nothing to do | deleted |
| a neighbour or a store can't be reached, is too slow, throttles, or answers 5xx, 401 or 403 | **hidden again** (`ChangeMessageVisibility`) for 2, 4, 8, then always 10 s, by its `ApproximateReceiveCount`: `vectors/retries.json`. An outage isn't a failure |
| anything else goes wrong | the same, with one `ERROR` line: it may be our bug, and the next version can handle it |
| it can't be read: no JSON, or not its schema | sent to `feed-dead-letters` at once by the worker, with the attributes `queue` and `reason` (`not-json`, `not-the-schema`), then deleted; one `ERROR` line without its content. If that can't be sent, hidden again |
| the worker dies | it comes back after the 30 s |

1,000 tries are 2 h 46 min. Then SQS moves the message to the dead letters by itself; they are for a person, who sends them back when the cause is gone. One log line when a neighbour goes, one when it is back, none for each message.

**A killed worker's last poll can swallow a message:** the queue hands it to a connection whose other end is gone, and it stays hidden for 30 s. Seen with ElasticMQ 1.7.1 (2027-01-02). A poll that is waiting gets a hidden message within half a second of its time (the same check), so the pauses above aren't made longer by the 5 s.

What each handler does is in `feeds.md`.

## Storage's event

When a file under `uploads/` is complete, RustFS posts `schemas/storage-event.schema.json` (a real one: `examples/storage-event.json`) to the relay, `http://storage-events:8080/storage-events`, which passes it on to processing-service with storage's `Authorization: Bearer <STORAGE_EVENTS_TOKEN>`.

- **At least once.** Each event is on storage's disk until somebody answers 2xx, also across a kill, and is sent again about every 5 s.
- **The first delivery takes about 5 s too:** 4.9 to 5.5 s, each of the four times it was measured for youtube with RustFS 1.0.7. No setting for it was found.
- **Any other answer, 400 and 401 included, makes storage send it for ever.** So processing-service answers 204 to what it can't read or what isn't an upload, and logs one line.
- `s3.object.key` is URL-encoded (`uploads%2F…`): decode it. What follows `uploads/` is the draft's id.

| processing-service answers | When |
|---|---|
| 204 | a run was started; or there is one, or was; or there is nothing to do |
| 401 `caller-unknown` | not storage's token |
| 503 `temporal-unavailable`, `busy` | it can't start a run now, after 3 s at most |

The relay answers 502 or 504 when processing-service isn't there. And if nobody ever hears it: `drafts.md`, "When storage's event gets lost".
