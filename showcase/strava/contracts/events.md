# Events

Both topics are activity-service's: a row in the shard's `outbox`, written in the transaction of the change, then Kafka. JSON as in
`events/*.schema.json`, header `traceparent` (the trace of the request that made the change).

| | `fellmark.activities` | `fellmark.friendships` |
|---|---|---|
| Read by | leaderboard-service, group `leaderboard-service` | live-service, group `live-service`; and whole, when it makes its copy (redis.md) |
| Partitions | 4 | 1 |
| Key | `athleteId`: one athlete's events stay in order | `athleteId\|friendId` |
| Kept | 7 days | compacted: the newest event of every pair, for good |
| Sent when | an activity is saved, gets another type, or is deleted | somebody says yes, or no longer |
| Not sent when | nothing changed (the same request again, the same type) | nothing changed (yes again) |

- **Declared by** activity-service and the reader, both with these settings, in the background and again every 5 s until Kafka answers
  (`*_CREATE_TOPICS`): whoever comes first. No service waits for Kafka to start.
- **The relay** (activity-service, every 200 ms, each shard by itself) holds `pg_try_advisory_xact_lock(hashtext('outbox-relay'))` for a batch of
  at most 500 rows in id order, sends them, deletes those Kafka has taken, and commits; a full batch is followed by the next at once, ten at
  most before the next shard's turn. A send gives up after 5 s. So events come **at least once**. While Kafka is away: one log line, and one when it is back.
- **An event that can't be applied now** (Redis or Postgres is away) is tried every second until it can, and its partition waits. One that can't
  be read (no JSON, not the schema) is logged without its content and skipped.

## A topic that was made anew

`fellmark.friendships` is where live-service gets its copy from, so it must never be a part of the truth only. Each shard remembers the Kafka **topic
id** (`describeTopics(...).topicId()`) it has told everything to: table `told_topics (topic text primary key, topic_id text)`. At startup
and every minute activity-service compares. If the topic's id is another one (Kafka's data was lost, or the topic made again), one transaction
per shard puts **every row** of `friendships`, withdrawn ones too, into the outbox with the version it has, and notes the new id. The first start is the
same case with nothing to tell. Told twice does no harm: the version decides. *(Decided here: PLAN.md says "looks whether the topic is empty". A
crash after the first shard's rows would leave a topic that is neither empty nor whole.)*

**The readers** notice it too: each compares the topic's id every 5 s and at its start, and goes back to the beginning when it is another one. Its old position says nothing about the new topic, and the
versions make reading again harmless.

`fellmark.activities` isn't told again: an activity that Kafka lost before leaderboard-service had read it counts on no board until it is changed (a known limit).

What stays open: if Kafka **and** Redis lose everything together, live-service may take the new topic for whole before it is, so friends
read "not out" for up to a minute, until the events come.
