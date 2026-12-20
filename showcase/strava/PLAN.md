# Plan: strava

Source: `system-designs/strava` (episodes 1-12 + 7b, 8b, 11b, all ✅), read at `2e756f1`.
Status: approved by the user on 2026-12-20, with the recommended answers (see Decisions).

**Scope of this pass:** code, Docker Compose, and QA on Compose. Kubernetes, Helm and `DEPLOYMENT.md` come in a second pass.
The gaps below were found by reading the lesson's code, not by running it.

## Product

**Fellmark** (a working name, not checked for clashes): a recorder for runners and cyclists who train where the signal is poor.
They press start, put the phone away, and expect the run to be there afterwards. Friends can follow live, and a leaderboard
shows who went furthest. Its own look and wording: no orange, no kudos, no segments.

## Choices

Everything the lesson runs by default stays; its README has the measurements.

| Concern | Options in the lesson | Kept | Why | Switch to … if |
|---|---|---|---|---|
| Time and distance | endpoints ❌ / segments | segments: pauses cut the route | ep 2 `SegmentStatsTest` | – |
| Feed | offset ❌ / keyset | keyset, merged over the shards | ep 3 `KeysetFeedTest` | many followers: news-feed's precomputed feed |
| Recording | online ❌ / memory ❌ / journal | a journal written every 10 s, button presses at once | ep 4 `JournalRecordingTest`: at most 10 s lost | 10 s is too much: every 5 s, twice the writes |
| Saving | append ❌ / idempotent | id made on the phone (UUIDv7), chunks by position, complete with the count, 409 with the first gap | ep 5 `IdempotentSyncTest` | – |
| Route storage | rows ❌ / packed | packed (`RouteCodec`), partitioned by month | ep 6: about 4 bytes a point against 119 | single points are queried: PostGIS |
| Shard key | day ❌ / athlete | athlete, 4 databases | ep 7: busiest shard 27% against 100% | shards are added: consistent hashing |
| Old routes | delete-first ❌ / copy-then-switch | copy, read back, switch, drop the month | ep 7b `CopyThenSwitchArchiveTest` | – |
| Following live | full-route ❌ / since-cursor | poll every 2 s with a cursor that counts arrivals | ep 8: 720 points in an hour against 259,560 | updates faster than a second: WebSockets |
| Friend's screen | latest ❌ / buffered | drawn 10 s behind | ep 8b `BufferedPlaybackTest` | slow networks: 12 s |
| Record of truth | live ❌ / device | the device's copy | ep 9 `DeviceRouteSourceTest` | – |
| Telling others | direct ❌ / outbox | outbox → Kafka, traceparent kept | ep 10 `OutboxPublishTest`, `KafkaDownTest` | – |
| Boards | query ❌ / nightly ❌ / sorted-set | Redis sorted sets | ep 11 `SortedSetTotalsTest` | – |
| Updating boards | increment ❌ / recompute | recompute from `efforts`, written before the commit | ep 11b `RecomputeUpdatesTest` | huge histories: daily subtotals |
| Last 7 / 30 days | activity-scan ❌ / day-buckets | day boards, merged in Redis, kept 5 s | ep 12 `DayBucketWindowTest` | – |

**Dropped:** every ❌ class, option property, hook and one-implementation interface; the server-named API (`POST …/activities`,
`POST …/points`, state changes by PATCH); `/internal/live`, `/internal/activities`; tables `route_points`, `nightly_totals`; the demo page.

### Gaps to close (each with a test that fails first)

1. **Data doesn't survive `down`.** No named volumes. Losing Kafka is worst: its compacted topic is the only source for live-service's
   copy of friendships. Fix: volumes for Postgres, Kafka and RustFS; and activity-service looks at startup and every minute whether the
   friendship topic is empty while it has friendships, and then publishes them all again.
2. **Friendships are ordered by Kafka offset.** After the topic is made anew, newer changes look older and are ignored. Fix: a version from
   activity-service (a sequence on the athlete's shard; a withdrawn friendship stays as a row with `accepted = false`), in the event.
3. **Dates aren't checked.** A run dated 9999 heads every friend's feed for ever; any month creates a partition. Fix: nothing more than
   10 minutes ahead of the server or 1 year back; points in time order and inside the activity; at most 50,000 points and 1,000 state changes.
4. **Boards are served half-built** after Redis lost its memory, and if Redis restarts during a rebuild a partial board is marked whole. Fix:
   503 `being-rebuilt` until done, checked in the same script as the read; a random token is left in Redis when a rebuild starts, and the
   marker is set only if it is still there. The same for live-service's copy of friendships (a friend gets 503, not 404, until it is whole).
5. **live-service and leaderboard-service can't start while Redis is down** (they connect while starting). Fix: start, not ready, connect later.
6. **Postgres down answers 500** (no handler for `DataAccessException`), and so does a cursor with a malformed date. Fix: 503 and 400.
7. **An archived route takes its page down** when storage is away. Fix: an outline (at most 64 points) saved with the activity at completion; the
   page then shows figures and outline, and says the full route can't be loaded. Feed cards draw it too.
8. **A phone repeats a permanent refusal for ever.** Fix: 400, 403, 404, 411, 413, 422 stop it; it shows the reason, keeps the copy and offers it as a file.
   Network errors, 401, 408, 429 and 5xx are tried again.
9. **`X-Athlete-Id` is believed from outside.** Fix: only the gateway sets it, and services want a caller token.

## Shape

| Part | Owns | Reason |
|---|---|---|
| **gateway** | – | one entry: the UI from its jar, `/api/**`, who is calling. Keeps the lesson's `ProxyClient` (Apache HttpClient: the JDK client stalls on bodies of 30 KB and more, spring-framework#37905) and `ExchangeDeadline` |
| **activity-service** | databases `activity_0..3`, bucket `routes` | the lasting record |
| **live-service** | Redis `live:*` | disposable, many writes, may be down |
| **leaderboard-service** | database `leaderboard`, Redis `board:*` | a read model that may lag |
| **companions** (the lesson's `phone`) | journal files on a volume | stand-in: the other athletes. Seeds people, friendships and ten days of history through the public API (fixed ids, so a second start adds nothing) |

Postgres 18, Kafka, one Redis with two ACL users (no persistence, `noeviction`), RustFS, Jaeger: the lesson's images and versions. No merges, no splits.

**The browser is the athlete's phone.** The recorder lives in the UI: a journal in IndexedDB (`durability: "strict"`), a service worker that opens the app
without a network, a Web Lock so that one tab records. The Java phone stays and plays the friends one follows; both speak the same contract.
A web page can't record reliably with the screen off, so a real product would be a native app: a stated limit.

The position comes from `navigator.geolocation` or, where the demo is on, a simulated course in the page. Both feed the same recorder.

**New, because a UI needs it:** display names; friend requests (asking every shard: a new index on `friend_id`); a place in every window; outlines.

**Data ownership:** a Postgres user per service, `CONNECT` revoked from PUBLIC; Redis ACL by key prefix; a storage key for `routes` only (a one-off `storage-setup`).

## Production defaults

As in the finished apps: configuration from the environment, OpenAPI, validation, `ProblemDetail` with a `code`, JSON logs with the trace id,
`X-Trace-Id`, Prometheus, health groups on a management port of its own, graceful shutdown, Flyway, plain-path filter, request limits (503 `busy`) and a
share per upstream, at most 1 s waiting for a database connection, `restart: on-failure`, bounded Jaeger, no traces from health checks and schedulers, one log
line when a dependency goes and one when it returns, secrets generated by `run.sh`.

The athlete switcher stands in for a sign-in (`X-Acting-As`, turned into `X-Athlete-Id` by one class in the gateway). Off by default outside `run.sh`: then every
call is 401. A production blocker, and said so.

| Call | Limit | Tries |
|---|---|---|
| browser → gateway, saving | 15 s | 4, pauses doubling from 500 ms with jitter; then every 5 s |
| browser → gateway, live point / poll | 2 s / 4 s | none: the next one is due |
| gateway → services | 2 s connect, 5 s read, 30 s for the whole exchange | none |
| services → a database connection / Redis / storage | 1 s / 1 s / 1 s a try, 4 s in all | none / none / the SDK's |
| relay → Kafka | 5 s | again every 200 ms, from the outbox |
| consumers | – | an event that can't be applied now, every second until it can |

**Known limits** (README): no sign-in; UTC days; old activities stay on the old country's board; no privacy zone around home; no check for a car ride saved as a
run; one failed shard fails the feeds that need it; no map behind the route; the browser as a phone.

## Screens

1. **Record:** distance, moving time and the route, from the phone's own copy; start, pause, finish; "share live"; "on this phone, waiting for signal".
2. **Feed:** friends' activities with outlines; on top, friends who are out now; my own activities.
3. **Follow:** the moving marker, "10 s behind", "no signal since 14:02".
4. **Activity:** route, pauses, figures; correct the type, delete.
5. **Leaderboards:** run or ride, world or a country, day / week / month / all time, and my place.
6. **Friends:** ask, accept, withdraw; send a companion out (demo only).

**Behind the scenes:** the last 20 calls with trace links, and: "recorded 340 points, 2 requests", "journal written 4 s ago", "this poll brought 1 new point",
"route: 1.4 KB in Postgres" / "from the archive", "shard 2 of 4", "board merged 3 s ago".

The route is drawn on a plain canvas: no map tiles, no outside calls.

## ACCEPTANCE.md draft

Ada and Ben are friends; Cleo is a stranger. Rides give a point every 2 s. "Lost" and "saved" compare the server's points with those fed to the browser.

**J1. A ride with a pause.** 1. As Ada, ride 40 s, pause 20 s while moving 500 m, ride 20 s, finish. Moving time is 60 s (±2) and elapsed 80 s (±2); distance is
within 1% of the two ridden parts. 2. Open the feed as Ben, then the address as Cleo. Ben sees it within 10 s with the same figures; Cleo gets 404; Ada's all-time
metres rise by exactly that distance within 15 s.

**J2. No signal, and the phone dies.** 1. Ride 20 s, go offline, ride 40 s, kill the tab, reopen it still offline. The app opens and the ride is there; at most the
last 10 s are missing. 2. Ride 20 s more and finish. "On this phone, waiting for signal." 3. Go online. Saved within 10 s; the server has exactly the phone's
points, and the journal is empty.

**J3. The answer gets lost.** 1. Drop the first reply to every save request. One activity, counted once. 2. Through the API, send 2,500 points in three chunks (1,000,
1,000, 500) without the second, then complete. 409 with `missingFrom: 1000`. 3. Send the missing chunk, complete twice. 200 both times, one activity with 2,500 points.

**J4. Following live.** 1. Ben follows Ada for 60 s. The marker moves within 15 s, then is never still for more than 1 s; no point is sent twice. 2. Cut Ada's network
for 30 s. Ben sees "no signal" within 15 s; the marker moves again within 15 s of its return. 3. Ada withdraws the friendship. Ben's polls answer 404 within 5 s;
Cleo's always did.

**J5. live-service, then Redis, dies** (from outside). 1. Kill live-service mid-ride, then finish. Ada reads "friends can't see you right now"; the ride saves within
10 s with no point lost. 2. Start it and kill Redis. Feed and saving work; leaderboards say they are unavailable. 3. Start Redis, now empty. Within 30 s every board
equals the sums in Postgres; until then it answers 503, never a partial board. Ben's friends can be followed again; somebody withdrawn earlier still can't.

**J6. Kafka is away; corrections** (from outside). 1. Kill Kafka and save a run. Saved as usual; the board doesn't have it. 2. Start Kafka. Counted exactly once within
60 s. 3. Change it to a ride, then delete it. Each time, all boards are right within 15 s.

**J7. The phone from the drawer** (from outside). 1. Save a ride dated five months ago. Within 2 minutes its route is in object storage and its month is gone from Postgres;
the page shows the same points. 2. Kill storage and open it. Figures and outline, plus "the full route can't be loaded right now"; new rides still save. 3. Start storage.
The full route is back within 30 s.

**J8. Not yours, not possible.** 1. As Ben, write to Ada's activity; send a forged `X-Athlete-Id`; save under an id Ada already used. 403; ignored; two separate
activities. 2. Send a ride dated tomorrow, one from year 1, points out of order, and a 2 MB body. 400, 400, 400, 413; nothing is stored. 3. Let the phone hold a ride the
server refuses. It shows the reason, stops trying and keeps the copy.

QA also explores: Postgres down, `down` and `up` mid-ride, two copies of each service, two tabs recording.

**Local-only setting:** archiving runs every minute, not nightly.

## Ports and memory

All on 127.0.0.1. 31100 gateway; 31101-31103 activity, live, leaderboard and 31104 companions (`bootRun`); 31120 Postgres; 31121 Redis; 31122 Kafka; 31123 RustFS;
31130 / 31131 Jaeger UI / OTLP; 31150-31154 management; 31190 Vite. companions isn't published: the gateway routes `/api/companions/**` to it while the demo is on.

| Container | Limit | Heap | | Container | Limit |
|---|---:|---:|---|---|---:|
| gateway | 448 MiB | 160 | | Postgres | 512 MiB |
| activity-service | 512 MiB | 256 | | Kafka (heap 384) | 768 MiB |
| live-service | 384 MiB | 128 | | Redis | 128 MiB |
| leaderboard-service | 448 MiB | 192 | | RustFS | 384 MiB |
| companions | 384 MiB | 128 | | Jaeger | 384 MiB |

4.25 GiB of limits; the lesson used 1.6-1.7 GiB.

## For the second pass

Stateful: Postgres, Kafka, object storage; Redis can be rebuilt. live-service scales by request rate, activity-service by CPU, leaderboard-service up to 4 copies (one per partition).

## Decisions (2026-12-20)

The user approved the plan with its recommendations: (1) the browser is the athlete's phone, and the Java phone plays the companions; (2) a plain drawn route, no map; (3) PR #74 is merged first.

**Risk checks, run before any code** (throwaway page, Chromium 160 and Chrome 159): a strict IndexedDB write survives a killed tab; the page opens offline from its service
worker; a second tab doesn't get the recorder's lock, and gets it once the first has crashed; `setGeolocation` reaches `watchPosition`. Between two fixes Playwright also reports an
error with an empty message: the recorder must take position errors as passing, not as the end. The finished apps' images run JDK 25.0.5 (25.0.3 or newer is needed: JDK-8370887).

**Still to check:** whether Playwright's `route` sees the page's own `/api` calls while a service worker is active (J3). The worker must leave `/api` alone.

### After the foundation (2026-12-20)

`ACCEPTANCE.md` is **frozen**. Where this plan's text differs from `contracts/` or `ACCEPTANCE.md`, those win. What was settled there:

- **The journal is written 8 s after the last write,** with the next position, so that a crash costs at most the 10 s approved in J2. Waiting 10 s would have made it up to 12.
- **J1:** buttons are pressed 0.5 to 0.9 s after a position, with the athlete standing still: otherwise one extra step of 16 m breaks the 1%. **J3.1:** the test breaks the connection instead of
  leaving it open, which would cost 15 s a try. **J5:** Dunja is the friend withdrawn earlier.
- **Two are friends only while both say yes.** In the lesson a one-sided yes already lets the other look, so asking somebody would show them where one lives.
- **A live update carries the points that earlier ones lost,** and one without points goes out every 5 s, so friends can tell a pause from no signal.
- **A Kafka topic that was made anew is recognised by its id,** not by being empty (gap 1): a crash halfway through telling it would leave one that is neither empty nor whole.
- A known limit more: an activity event that Kafka lost before leaderboard-service read it isn't sent again.
