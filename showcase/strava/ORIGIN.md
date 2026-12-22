# Origin

**Source:** [`system-designs/strava`](../../system-designs/strava/README.md), last changed in commit `9ad5699`, read at
`2e756f1`. Planned and approved on 2026-12-20 ([PLAN.md](PLAN.md), with the decisions at its end).

The code started from the lesson's services and was reshaped. It does not depend on lesson code.

## The scenario these choices assume

Many athletes record for an hour where the signal is poor, and upload once. A few friends look at each activity, and some follow live.
Nobody may lose a ride. Losing the last ten seconds to a dead battery is fine, and so are a friend's marker that runs ten seconds behind and
a leaderboard that is some seconds old.

## Choices kept

| Concern | Kept | From the lesson | Switch to … if |
|---|---|---|---|
| Time and distance | the route is cut at each pause; what lies between two parts doesn't count | ep 2, `SegmentStatsTest` | – |
| Feed | "what comes after this activity", asked of every shard that has a friend, and merged | ep 3, `KeysetFeedTest` | people follow thousands: a feed made in advance, as in [news-feed](../../system-designs/news-feed/README.md) |
| Recording | a journal on the phone, button presses at once, points every 8 to 10 s | ep 4, `JournalRecordingTest`; measured: 4.5 s lost on average, 8 s at most | ten seconds are too much: every 5 s, for twice the writes |
| Saving | the id is made on the phone; points have positions; completing says how many there must be, and hears of the first gap | ep 5, `IdempotentSyncTest` | – |
| Storing a route | packed into one value, partitioned by month | ep 6; measured: about 4 bytes a point, against 119 in rows | single points are searched for: PostGIS |
| Shard key | the athlete, four databases | ep 7; measured: 27% of a day on the busiest of four shards, against 100% by day | shards are added: consistent hashing, or a table that says who is where |
| Old routes | copied, read back, switched to, and only then dropped with their month | ep 7b, `CopyThenSwitchArchiveTest` | – |
| Following live | a poll every 2 s, with a cursor that counts arrivals | ep 8; measured: 720 points sent in an hour, against 259,560 | updates faster than one a second: WebSockets |
| The friend's screen | drawn 10 s behind | ep 8b, `BufferedPlaybackTest` | slow networks: 12 s |
| Which copy counts | the phone's | ep 9, `DeviceRouteSourceTest` | – |
| Telling the boards | an event in the transaction of the save, then Kafka | ep 10, `OutboxPublishTest`, `KafkaDownTest` | – |
| Boards | sorted sets in Redis | ep 11; measured: 5,816 reads/s at 20,000 activities, against 151 | – |
| Updating them | an athlete's sum is made again from a table, and written before the commit | ep 11b, `RecomputeUpdatesTest` | very long histories: a subtotal per day |
| Last 7 and 30 days | a board per day, merged in Redis and kept for 5 s | ep 12; measured: 4 commands a read, against 12,401 | – |
| The gateway's client | Apache HttpClient, with a deadline on the whole exchange | "A stall in the gateway": the JDK's client hung on about one in 3,000 bodies of 30 KB | spring-framework#37905 is fixed |

The measurements are the lesson's; its README has their setup. This app's own are in [README.md](README.md).

## Dropped

- Every ❌ option: end minus start, offsets, recording online or in memory only, adding instead of naming, a row per point, sharding by day,
  deleting before copying, sending the whole route at every poll, the newest point as the marker, live points as the record, calling the leaderboard
  from a save, adding up at every read or once a night, counting events.
- The option properties, the interfaces left with one implementation, the test seams and the demo page. QA kills containers instead.
- The API that names things on the server (`POST …/activities`, `POST …/points`), `/internal/live`, `/internal/activities`, and the tables behind
  them.

## Changed on purpose

- **The browser is the athlete's phone.** The recorder is in the page, with its journal in IndexedDB and a service worker that opens it without a network. The
  lesson's Java phone stays and plays the friends. Both keep to the same [contracts](contracts/recording.md), with the same test vectors.
- **Two people are friends only while both say yes.** In the lesson a one-sided yes already lets the other look, so asking somebody would show them where one lives.
- **A live update carries what earlier ones lost.** The lesson drops it, and friends would see a straight line through the hole. One without a point goes out
  every 5 s, so that a pause doesn't look like no signal.
- **The journal is written 8 s after the last time, not 10,** with the next point. Waiting 10 s would lose up to 12.

## Gaps in the lesson's code, closed here

Each has a test. PLAN.md explains them.

1. Nothing survived `down`. Volumes now; and if Kafka's data is lost all the same, every friendship is told again. The new topic is recognised by its id, not by being empty: a
   crash halfway through would leave one that is neither empty nor whole.
2. Friendships were ordered by their place in Kafka, so after a loss newer changes looked older. Each has a version from its shard now, and a withdrawn one stays as a row.
3. Any date was accepted: a run from the year 9999 headed every friend's feed for ever. Ten minutes ahead and a year back at most, points in order and inside the activity.
4. Boards were served half made after Redis had lost its memory. 503 `being-rebuilt` until they are whole, checked in the same script as the read.
   The same for live-service's copy of the friendships.
5. Two services couldn't start while Redis was away. They start, and aren't ready.
6. Postgres away was a 500, and so was a cursor that made no sense. 503 and 400.
7. An old activity couldn't be opened while storage was away. An outline of 64 points is saved with each one, and the page shows that.
8. A phone repeated a permanent refusal for ever. It stops, says why, keeps the copy and offers it as a file.
9. `X-Athlete-Id` was believed from outside. Only the gateway sets it, and the services ask for the gateway's token.

## Decided while building

- **A phone gives up only on Fellmark's own refusal:** a 4xx with a `code`. A hotel's sign-in page answers 4xx as well, and a ride mustn't be refused for good by it.
- **The end of a shared ride is told again after saving,** if it wasn't heard and is less than an hour old. Otherwise friends would read "no signal" for an hour after a ride that finished in a valley.
- **A live session holds at most 50,000 points,** like a recording. Without a limit one athlete could fill the Redis that everybody's boards are in.
- **The readers of both topics notice a topic that was made anew** and begin at its start. Kafka's client may go on at the old position, and then misses what came before it.
- **Saving may hold half of a service's places in the gateway.** Thirty phones that lose their signal in the middle of an upload leave room for everybody who reads.
- **An activity keeps the country it was saved with,** in every later event, so a correction can't count it twice.
- **The open board looks again every 5 s,** not every 10 s like the feed. Integration found that at 10 s the page could take longer than the 10 s of J5.2 to say
  that the boards are away.
- **Copies of a service share the work.** The gateway sends each new connection to one of a service's addresses at random, a
  connection lives 30 s at most, and a new copy is known after 5 s. Integration found a second live-service that got none of 800 requests.
- **Requests for a route get half of a service's places,** like requests with a body. A route can be 1.7 MB, and 60 phones that
  stopped reading in the middle of one made the feed busy for 5 s.
- **Kafka's own client logs only errors** in every service. It wrote a line per fetch while a topic was made anew, and its settings every few seconds;
  the services say once when Kafka goes and when it is back.
- **`database-unavailable` doesn't say that nothing was changed.** A connection that breaks during a commit leaves that open. Everything may be repeated, so nobody needs to know.

## Added beyond the lesson

- The React UI: recorder, feed, following, an activity with its route, leaderboards, friends.
- Display names, asking and accepting friends, one's own place on every board, the outline, refusals in plain words.
- The companions: they introduce eight people through the public API, give them ten days of history, and can be sent out.
- What the backend did, as facts next to its answers.
- The showcase's production defaults (README).
