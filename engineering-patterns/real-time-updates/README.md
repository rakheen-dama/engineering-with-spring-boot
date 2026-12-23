# Real-time updates: tell the client the moment something changes

> Status: 🧪 7 episodes, build green. `knownBroken` fails in exactly seven classes
> (NaivePollDelivery, PollLatency, NaiveSseResume, PlainSocketZombie, InProcessMultiInstance,
> PubSubOwnership, ModuloPlacement). Measured once (single run, numbers in [Results](#results)).

## The problem

A chat room. Someone posts a message, and everyone else in the room should see it now, not
whenever they next refresh. HTTP is request/response: the server can only answer a question the
client asked. So "now" takes two separate pieces of work:

- **Hop 1, server → client.** How does a server get a message to a browser that didn't ask for
  it? Polling, long polling, Server-Sent Events (SSE), WebSockets.
- **Hop 2, source → server.** The message was written on whichever instance took the POST. The
  reader's connection may be on another one. How does it get there? Pull from the database,
  pub/sub, or route to an owner (consistent hashing).

Postgres is the source of truth in every episode. A transport only tells a client what is already
committed, and every client keeps a **cursor** (the last message it has) so it can always ask
"what came after this?". Most of the module is about keeping that cursor honest.

## The naive version and why it breaks

[`NaivePolling`](src/main/java/com/engineeringwithspringboot/realtimeupdates/polling/NaivePolling.java)
polls `GET /rooms/{id}/messages?after=<last id I saw>` every second. Ids come from a `bigserial`.
That looks airtight, but an id is handed out when the `INSERT` runs, and the row becomes visible
when its transaction commits. Those two orders differ:

| Time | Writer A | Writer B | Client (cursor) | Postgres, visible rows |
|------|----------|----------|-----------------|------------------------|
| t0 | `INSERT` → id 101 | | 0 | – |
| t1 | (still in its transaction) | `INSERT` → id 102, `COMMIT` | | 102 |
| t2 | | | polls `after=0` → gets 102, cursor = **102** | 102 |
| t3 | `COMMIT` | | | 101, 102 |
| t4 | | | polls `after=102` → nothing | 101, 102 |

Message 101 is in the database and will never reach this client. A timestamp cursor has the same
hole. `NaivePollDeliveryTest` makes it happen on demand with a test-only knob
([`CommitGate`](src/main/java/com/engineeringwithspringboot/realtimeupdates/messages/CommitGate.java))
that holds writer A just before its commit: the client ends with `[102]`, Postgres has `[101, 102]`.

The fix (episode 2) gives each room its own counter, bumped by an upsert that holds the room's
row lock until commit
([`MessageStore.append`](src/main/java/com/engineeringwithspringboot/realtimeupdates/messages/MessageStore.java)).
Writer B now waits for A, so within a room **seq order is commit order**, and "after seq n" can't
skip anything. It costs one serialized writer per room, which is the "send everything for a key
through one place" answer to ordering. Every later episode builds on that seq.

## See it fail

```bash
./gradlew :engineering-patterns:real-time-updates:knownBroken   # seven classes fail, each for its episode's reason
./gradlew :engineering-patterns:real-time-updates:test          # every fix passes
```

## The design

```
                     hop 2 (realtime.fanout)                         hop 1 (?strategy=)
POST /messages ──► Postgres: rooms.last_seq++ and INSERT (one tx)
                      │ after commit
                      ▼
            in-process │ pubsub (Redis rooms:<id>) │ modulo/ring (forward to the room's owner)
                      ▼
            LocalSubscribers: this instance's connections, by room ──► SeqCursor per connection ──► poll / long poll / SSE / WebSocket
```

- **Two interfaces for two hops.** `Delivery` (hop 1) is one bean per `?strategy=` key, with a
  read side per transport: `Polling`, `LongPolling`, `Streaming`, `Socket`. `Fanout` (hop 2) is
  one per instance, chosen by `realtime.fanout`.
- **[`SeqCursor`](src/main/java/com/engineeringwithspringboot/realtimeupdates/delivery/SeqCursor.java)**
  sits between the fan-out and each push connection. It sends seq `last + 1`, drops anything
  `≤ last`, and on a jump reads the gap from Postgres. Pushes arrive out of order (each listener
  runs on its own virtual thread) or not at all (Redis Pub/Sub keeps nothing), and the cursor
  makes both harmless.
- **Subscribe first, then replay.** A new connection registers with the fan-out *before* reading
  the backlog after its cursor. A message that commits in between is then either in the backlog
  or pushed, never neither.
- **Deployments.** On shutdown an instance refuses new streams (503) and ends its open ones, so
  graceful shutdown doesn't wait on them. Clients reconnect elsewhere and resume from their cursor.

## Episode roadmap

❌ = broken on purpose, tagged `known-broken`.

| # | Episode | Strategy keys | What it shows | Status |
|---|---|---|---|---|
| 1 | Poll "newer than my last id" | `poll-naive` ❌ | Ids are handed out at insert, visible at commit. A message that commits after a higher id is skipped for good (`[102]` instead of `[101, 102]`). | ✅ |
| 2 | Poll with a per-room sequence | `poll` (❌ on latency) | A seq bumped under the room's row lock: commit order = seq order, nothing skipped. But not real-time: at 1 s, p99 ≈ 1 s **and** 50 idle clients read the table ~56×/s; at 200 ms, latency fits and the idle cost is ~5 reads per client per second. No interval passes both rules. | ✅ |
| 3 | Long polling | `long-poll` | Same cursor question; the server parks the request (`DeferredResult`) and answers when a message commits, or `[]` after 25 s. Real-time at 50 clients, and an idle client costs almost no reads. Gap: one full HTTP request (and a read) per delivery per client; at 1,000 clients that is 6,400 requests/s and p99 467 ms. | ✅ |
| 4 | Server-Sent Events + resume | `sse-naive` ❌, `sse` | One long response, one `id:`/`data:` event per message. Streams end all the time; the browser reconnects with `Last-Event-ID`. `sse-naive` ignores it and loses the 5 messages posted while the client was away; `sse` replays after that id. | ✅ |
| 5 | WebSockets + heartbeats | `websocket-naive` ❌, `websocket` | Both directions on one connection (post over the socket, get an ack with the seq). A client that goes silent without closing (a phone in a tunnel) stays registered forever on `websocket-naive`; `websocket` pings every interval and drops a connection that hasn't answered within the timeout. | ✅ |
| 6 | Hop 2: pub/sub across instances | fan-out `in-process` ❌, `pubsub` | Two instances. With the in-process fan-out, clients on B never see a message posted on A. Redis Pub/Sub (channel per room) reaches every instance with a client in the room. Then B is shut down mid-stream: its clients resume on A without losing anything. | ✅ |
| 7 | Hop 2: one owner per room (consistent hashing) | fan-out `pubsub` ❌, `modulo` ❌, `ring` | Per-room state (presence) is only whole if all of a room's connections are on one instance. With `pubsub` each instance knows 1 of 3 users. `modulo` gives each room one owner, but 3 → 4 instances moves about 75% of the rooms (142 of 200 in one live run). A hash ring with 100 points per instance moves about 25% (2,496 of 10,000; 32–52 of 200 in 10 live runs, where the instances' random ports change the placement each time). Either way only the rooms that move are cut, and no messages are lost. A stream or long poll on the wrong instance gets a `307` to the owner; a WebSocket can't count on that (RFC 6455 allows a client to follow a redirect during the handshake but doesn't require it, and browsers fail on anything but 101), so it is accepted and closed with code `4307` and the owner's address as the reason. | ✅ |

Not built: WebRTC (peer-to-peer media between browsers; there is nothing a JVM test can show
about it), and the L4 vs L7 load balancer discussion. Celebrity fan-out (one update to millions)
is [scaling-writes episode 9](../scaling-writes/README.md) (`live-hierarchical`).

## Contracts

| Contract | Rules (asserted on Postgres and on what clients actually received) | Strategies |
|---|---|---|
| `DeliveryContractTest` | Every subscriber receives exactly the room's committed messages, once each, in the room's order: (a) when a message commits after a later one (`CommitGate`); (b) with 4 writers posting 100 messages at once across 3 rooms, 4 subscribers each | poll-naive ❌, poll, long-poll, sse, websocket |
| `LatencyContractTest` | 50 subscribers, 20 messages 100 ms apart: p99 from POST to arrival ≤ 250 ms; then 5 s idle: ≤ 0.1 reads of `messages` per client per second (Postgres's own count). Tagged `timing`: it runs in `timingTest`, alone in CI (with the JVM on 2 CPUs and every core busy, long-poll's p99 over 30 rounds was 34–370 ms against 15–61 ms idle; the late messages were late for all 50 clients at once, a stalled process) | poll ❌ (1 s and 200 ms), long-poll, sse, websocket |
| `ResumeContractTest` | Receive 5, lose the connection, 5 are posted, come back, 1 more: all 11, once each, in order | sse-naive ❌, poll, long-poll, sse, websocket |
| `ZombieContractTest` | A client that completes the handshake then never reads or answers a ping again: the server stops counting it within 5 s; the healthy client is never dropped and still receives | websocket-naive ❌, websocket |
| `MultiInstanceContractTest` | Two instances, two SSE clients on each. 10 posts to A reach all four within 5 s; B shuts down, its clients reconnect to A while 10 more are posted: all four have all 20, in order | in-process ❌, pubsub |
| `OwnershipContractTest` | (a) 3 instances, 30 rooms, 3 users per room each on a different instance: any instance reports all 3 as present. (b) 200 rooms, messages flowing, a 4th instance starts: the server cuts exactly the rooms whose owner changed, and every client ends with every message | pubsub ❌ (a), modulo, ring |
| `PlacementContractTest` | The placement alone, 10,000 rooms and fixed instance names (so the same answer every run): 3 → 4 instances changes the owner of ≤ 35% of rooms, and the 4th instance gets ≥ 15% | modulo ❌, ring |
| `MembershipTest` | A heartbeat still under way when its instance leaves doesn't add the instance back | modulo, ring |
| `RingRedirectTest` | Under `ring`, 10 rooms, every client starting on one instance (which owns only some rooms): long polls and WebSockets end up on each room's owner (each socket held by the owner, none elsewhere) and every client has its messages within 2 s (asserted), well under the 25 s long-poll timeout; 300 ms later still exactly the committed ones, in order. The first room is chosen so its owner is another instance | long-poll, websocket |
| `WebSocketTwoWayTest` | A message sent over the socket is stored, acked with its seq, and reaches the other client | websocket |

## Results

The [measurement driver](src/test/java/com/engineeringwithspringboot/realtimeupdates/measure/Measure.java)
drives a running app (`bootRun`) with the same clients the contracts use, one transport at a time:
N subscribers on one room, M messages per second for 30 s, then 30 s of nothing. It reads
latency on one clock (POST sent → event read), HTTP requests the server completed (actuator),
and reads of `messages` (Postgres's `pg_stat_user_tables`). A Java driver rather than k6, because
k6 can't read SSE without a custom build (xk6-sse).

```bash
./gradlew :engineering-patterns:real-time-updates:bootRun   # in another terminal
load-tests/real-time-updates/measure.sh                     # clients=1000 rate=10 active=30 idle=30
```

Single run, 2026-12-07. Apple M1 Pro (10 cores, 32 GB). App, driver, and the compose Postgres 18
and Redis 8 (Docker Desktop) all on that one machine. 1,000 clients on one room, 10 messages/s for
30 s (300,000 deliveries expected), then 30 s idle. Fan-out `in-process`, polling every 1 s.

| Strategy | p50 | p99 | Delivered | HTTP req/s (active) | DB reads/s (active) | HTTP req/s (idle) | DB reads/s (idle) |
|---|---|---|---|---|---|---|---|
| `poll` | 539 ms | 1,052 ms | 300,000 / 300,000 | 1,009 | 971 | 967 | 967 |
| `long-poll` | 184 ms | 467 ms | 300,000 / 300,000 | 6,401 | 14,574 | 33 | 244 |
| `sse` | 18 ms | 37 ms | 300,000 / 300,000 | 43 | 33 | 33 | 2 |
| `websocket` | 19 ms | 39 ms | 300,000 / 300,000 | 10 | 32 | 33 | 0 |

What it shows:

- **Polling costs the same whether anything happens or not**: ~1,000 requests and ~1,000 reads a
  second, idle or busy, for a p99 of one interval.
- **Long polling is real-time at 50 clients (the contract) but not at 1,000.** Every message
  completes 1,000 held requests, and each one comes straight back: 6,400 requests/s. Each
  wake-up reads the backlog, and so does each new request: ~1,500 reads per message. The queueing
  shows in the tail (p99 467 ms, over the contract's 250 ms). This is the lesson's "one request per
  delivery" cost, measured.
- **SSE and WebSockets hold the connection**: p99 under 40 ms, a few reads per message (gap fills
  when two pushes overtake each other), and almost nothing while idle.
- Caveats on the idle columns: the request counter (actuator `http.server.requests`) counts a
  long-lived request when it *ends*, so ~33/s for `sse`/`websocket` is streams closing (SSE's 60 s
  `sse-timeout`, and the previous run's streams), not new traffic. Postgres publishes a backend's
  read counts a little after the fact, so `long-poll`'s idle reads include some from the busy
  phase (1,000 clients re-asking every 25 s would be ~40/s).

## API

| Endpoint | What |
|---|---|
| `POST /rooms/{id}/messages?strategy=…` | Post `{"author", "body"}`. `201` with the stored message (`seq` = the cursor value) |
| `GET /rooms/{id}/messages?strategy=poll\|poll-naive&after=n` | Messages after cursor `n`, now |
| `GET /rooms/{id}/messages?strategy=long-poll&after=n` | The same, held until there is one (or `[]` after `realtime.long-poll-timeout`). `307` to the owner (episode 7) |
| `GET /rooms/{id}/stream?strategy=sse\|sse-naive&user=…` | SSE. Header `Last-Event-ID: n` resumes after seq `n`. `307` to the owner (episode 7), `503` while shutting down |
| `ws://…/rooms/{id}/socket?strategy=websocket\|websocket-naive&after=n` | WebSocket. Send `{"author", "body"}`, receive `{"type":"ack","seq",…}` and `{"type":"message","message":{…}}`. Closed with `4307` when another instance owns the room (episode 7): the reason is the owner's HTTP origin (e.g. `http://localhost:8081`); reconnect to `ws://<owner host:port>/rooms/{id}/socket?strategy=…&after=<last seq>` |
| `GET /rooms/{id}/subscribers` | Push connections this instance holds for the room |
| `GET /rooms/{id}/presence` | Who is connected to the room (as this instance sees it; `307` to the owner in episode 7) |
| `POST /internal/rooms/{id}/deliver`, `GET /internal/members` | Episode 7, instance to instance: forward a message to the owner; the membership view |

Settings (`realtime.*` in `application.yaml`): `fanout` (`in-process`, `pubsub`, `modulo`, `ring`),
`long-poll-timeout` (25 s), `sse-timeout` (60 s), `heartbeat.interval`/`timeout` (5 s/15 s),
`membership.interval`/`ttl` (1 s/3 s), `ring-vnodes` (100). The test profile scales heartbeats and
membership down to 250 ms/1 s and 200 ms/1 s.

## Known limits

- **Publish after commit isn't durable.** If an instance dies between commit and publish, no one
  is pushed that message; clients get it with the next message (gap fill) or on reconnect. Making
  the hand-off durable is the outbox, in [multi-step-processes](../multi-step-processes/README.md).
- **Redis Pub/Sub is at-most-once.** A message lost while an instance's subscription blips isn't
  redelivered. The seq turns it into a gap the next message fills; a room that goes quiet right
  after a loss stays one message behind until the client reconnects.
- **Episode 7's moves are not dual-sent.** While instances disagree on membership (up to one
  interval), a message can be forwarded to the old owner after its clients left. The lesson's
  answer is to send to both owners during a move; here the next message's gap fill covers it,
  and the contract posts one last message per room after the move.
- **Membership lives in Redis**, polled every interval, standing in for ZooKeeper or etcd
  (ephemeral nodes and watches). Instances advertise `http://localhost:<port>`, which only works
  on one machine.
- **Presence stands in for heavier per-room state** (a document being edited, a game). Presence
  alone could live in Redis; the episode is about state that is expensive to share.
- **A failed push leaves the client connected but silent.** If a gap fill's read from Postgres
  fails, the fan-out drops that listener, but the stream or socket stays open: the client hears
  nothing until its connection ends (SSE's timeout) or it reconnects. Closing the connection on
  failure would let it resume at once. A server-side cousin of episode 5's zombie.
- **A Redis subscription that is never confirmed leaks.** If Redis doesn't confirm a new
  channel subscription within 5 s, the request fails but its listener stays registered.
- **The `4307` reason carries an instance's own address**, which only works on one machine. A
  real deployment would put a public route there (or route sockets at the load balancer).
- **SSE connections are not heartbeated.** A dead SSE client is found on the next write. A
  comment line every interval (`: ping`) would do for SSE what episode 5 does for WebSockets.

## Further reading

- Hello Interview, [Real-time Updates](https://www.hellointerview.com/learn/system-design/patterns/realtime-updates):
  the lesson this module follows (the two hops, the transport ladder, pub/sub vs consistent
  hashing). Paid; studied, not copied.
- PostgreSQL: [sequence functions](https://www.postgresql.org/docs/current/functions-sequence.html)
  (values are handed out at `nextval` and never given back),
  [Read Committed](https://www.postgresql.org/docs/current/transaction-iso.html#XACT-READ-COMMITTED)
  (a query sees only rows committed before it began),
  [`INSERT … ON CONFLICT DO UPDATE`](https://www.postgresql.org/docs/current/sql-insert.html#SQL-ON-CONFLICT)
  (atomic, and the updated row stays locked until commit),
  [cumulative statistics](https://www.postgresql.org/docs/current/monitoring-stats.html).
- WHATWG HTML, [Server-sent events](https://html.spec.whatwg.org/multipage/server-sent-events.html):
  `id`, `retry`, and `Last-Event-ID` on reconnect.
- [RFC 6455](https://www.rfc-editor.org/rfc/rfc6455), the WebSocket protocol: the upgrade handshake
  (§4) and Ping/Pong (§5.5.2–5.5.3), which every endpoint must answer.
- Redis, [Pub/Sub](https://redis.io/docs/latest/develop/pubsub/): at-most-once delivery, only to
  current subscribers.
- Karger et al., "Consistent Hashing and Random Trees", STOC 1997: the hash ring.
- Spring Framework, [asynchronous requests](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html)
  (`DeferredResult`, `SseEmitter`) and [WebSockets](https://docs.spring.io/spring-framework/reference/web/websocket.html).
