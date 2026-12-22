# Contracts

What Fellmark's parts promise each other. `PLAN.md` says what and why; this folder says exactly how, so that every part can be built without
talking. Where the plan left something open, it was decided here ("Decided here"). Nothing is shared as Java: each service has its own records.
The public API refuses request fields it doesn't know; everybody ignores answer and event fields they don't know.

| File | What | For |
|---|---|---|
| `openapi/public-api.yaml` | `/api` at the gateway: there is no other API between the parts | all |
| `recording.md` | the recorder, its journal, figures, the outline, saving, limits, what a phone does with each answer | UI, companions, activity-service |
| `live.md` | live updates, the cursor, playback, "no signal" | UI, companions, live-service |
| `redis.md` | keys, scripts, what is said while a copy is made again | live-service, leaderboard-service |
| `events.md`, `events/` | the two topics | activity-, live-, leaderboard-service |
| `examples/`, `vectors/` | JSON: test your code against them | all |

`ContractsTest` (`g.sh :strava:e2e-tests:contractsTest`, seconds, no containers) checks that all of this parses, that the examples fit, that the vectors hold, and that the
tables below are the code's. The vectors were made with the lesson's own code, except where their `about` says "Decided here".

## Who owns what

The gateway sends each path to one service, **unchanged** (except the docs). No service calls another: they hear of each other through Kafka.

| At the gateway | Goes to | Who may |
|---|---|---|
| `GET /api/people` | activity-service | anyone, with the demo on |
| `/api/athletes`, `/api/athletes/{athleteId}`, `/api/friends`, `/api/friends/{friendId}`, `/api/feed`, `/api/athletes/{athleteId}/activities/{activityId}`, `/api/athletes/{athleteId}/activities/{activityId}/points/{first}`, `/api/athletes/{athleteId}/activities/{activityId}/route` | activity-service | an athlete |
| `/api/live`, `/api/athletes/{athleteId}/live` | live-service | an athlete |
| `/api/leaderboards/{type}` | leaderboard-service | an athlete |
| `/api/companions`, `/api/companions/{athleteId}/outing` | companions | an athlete; only with the demo on, else 404 |
| `/api/docs/<service>` | that service, as `/v3/api-docs` | anyone |
| `/api/meta`, `/api/system/health`, `/api/docs/gateway`, `/swagger-ui/**` | the gateway itself | anyone |
| anything else under `/api` | nobody: 404 `not-found` | – |
| the rest | the UI's files from the jar; a path that isn't a file gets the page | – |

A route's id is `<service>:<what>`.

| Data | Owner |
|---|---|
| athletes, friendships, activities, outlines, routes, unfinished uploads | activity-service: databases `activity_0` … `activity_3`, bucket `routes` |
| who is out, and a **copy** of the friendships | live-service: Redis `live:*` |
| the boards, and a **copy** of what they need of each activity | leaderboard-service: database `leaderboard`, Redis `board:*` |
| a recording that isn't saved yet | the phone |

**Shards.** Everything of an athlete is on shard `MD5(athleteId)`, its first 8 bytes as an unsigned number, modulo 4. Object storage: `<yyyy-MM>/<athleteId>/<activityId>`, the month
of the start in UTC; a route that isn't there is a 404 of the storage.

**The page's needs from the gateway:** `Permissions-Policy: geolocation=(self)`; a Content-Security-Policy with `connect-src 'self'` and `worker-src 'self'`; `/sw.js` with `Cache-Control: no-cache`, as
everything outside `/assets`. The service worker keeps the page and its assets and **never touches `/api`**.

## Who is calling

**The switcher stands in for a sign-in.** The UI and the companions send `X-Acting-As`: an athlete's id. In the gateway one class (`AthleteSwitcher`) turns it into who is calling; a verified token would
replace that class. Anyone who can open the page can act as anyone, which is the stated limit.

| | |
|---|---|
| The demo is off, or the header is missing, sent twice or not `[a-z][a-z0-9-]{1,31}` | gateway: 401 `not-signed-in` |
| An id nobody has | activity-service: 401 `person-unknown` on everything but `PUT /api/athletes/{oneself}`. live- and leaderboard-service don't know people: nobody is out, no place |
| Writing under another athlete's path | 403 `not-yours`, before anything else is looked at |
| Reading what isn't yours or a friend's | 404 `not-found`, live 404 `not-live`, as if it weren't there |

On every route the gateway drops what the client sent as `X-Acting-As`, `X-Athlete-Id`, `X-Caller-Token`, `Cookie` and `Authorization`, and sets `X-Caller-Token` and, where somebody is needed, `X-Athlete-Id`.
A service believes `X-Athlete-Id` because only the gateway's token opens its paths; missing where it is needed, it is a 400.

401 `person-unknown` is an "again" for a phone (recording.md): after `reset` the people come back within seconds, and a ride must not be refused for good meanwhile. *(Decided here.)*

### Friends

Each athlete says yes or no about another, on their own shard: `friendships (athlete_id, friend_id, accepted, version, changed_at)`. A withdrawn yes stays as a row with `accepted = false`. `version` comes from a
sequence on that shard and goes up only when the answer changes.

**Two are friends while both say yes, and only friends see each other's activities and follow each other.** *(Decided here: in the lesson a one-sided yes already lets the other look. Then asking somebody would show them where one lives.)*

| I say | They say | I see |
|---|---|---|
| yes | yes | `friends` |
| yes | anything else | `asked` (a no isn't told) |
| nothing, or a no that is older than their yes (`changed_at`) | yes | `asks-you` |
| else | | not in the list |

### The people

The companions introduce them through the public API when they first start, and remember it on their volume (a file `seeded`), so a friendship that was withdrawn stays withdrawn.

| Id | Name | Country | Sport | Shard | Who |
|---|---|---|---|---|---|
| `ada` | Ada | GB | RIDE | 2 | you |
| `ben` | Ben | GB | RUN | 3 | you, as her friend |
| `cleo` | Cleo | KE | RUN | 1 | a stranger to both |
| `dunja` | Dunja | GB | RUN | 0 | companion |
| `emil` | Emil | NO | RIDE | 1 | companion |
| `farah` | Farah | ZA | RUN | 1 | companion |
| `goran` | Goran | NO | RIDE | 2 | companion |
| `hana` | Hana | ZA | RUN | 0 | companion |

Friends: ada–ben, ada–dunja, ada–emil, ben–dunja, ben–goran, cleo–hana. goran asks ada.

**History.** At every start, for each of the eight and each of the ten UTC days before today: `h` = the first 8 bytes of `MD5("<id>|<yyyy-MM-dd>")`, unsigned. If `h mod 10 < 6` there is one activity of their sport on that day:
start 06:00 UTC + `h / 10 mod 600` minutes, length 20 + `h / 6000 mod 41` minutes, a course seeded with `h`; its id is the UUIDv7 of the start whose random bits are the digest's other 8 bytes. So the same day always gives the same
activities: a second start adds nothing, one on a later day adds the days since. To save requests it asks with "complete" first: 200 means it is there, 409 `missingFrom: 0` that it isn't.
Courses start near Keswick (GB), Bergen (NO), Cape Town (ZA) and Iten (KE).

**After a crash** a companion that was out finishes its activity at the last entry of its journal, and saves it.

## Caller tokens

One secret per caller and callee, compared in constant time, in `X-Caller-Token`. None or an unknown one is 401 `caller-unknown`, a known caller on a path that isn't its own 403 `caller-not-allowed`. **A path without a rule is refused**
(`web/CallerRules`), so add the rule with the path. Management ports need none, and no route reaches them.

| Variable | Callee | Opens |
|---|---|---|
| `GATEWAY_TO_ACTIVITY_TOKEN` | activity-service | `/api`, `/v3/api-docs` |
| `GATEWAY_TO_LIVE_TOKEN` | live-service | `/api`, `/v3/api-docs` |
| `GATEWAY_TO_LEADERBOARD_TOKEN` | leaderboard-service | `/api`, `/v3/api-docs` |
| `GATEWAY_TO_COMPANIONS_TOKEN` | companions | `/api`, `/v3/api-docs` |

## Error codes

Every error is a ProblemDetail (`application/problem+json`) with a `code`; `detail` is the text here. Programs read the code, people the detail. Nothing repeats a value, path or method that was sent.

| Code | Status | From | Text |
|---|---|---|---|
| `invalid-request` | 400 | any | Something in the request is not right. *(and `errors: [{field, message}]`, e.g. `points.at[3]`: "must be later than the one before". The gateway says the same with **408** when a body stops coming; for a phone that is "again")* |
| `path-not-plain` | 400 | any | This address can't be used. |
| `not-signed-in` | 401 | gateway | Choose who you are first. |
| `person-unknown` | 401 | activity-service | Nobody has this name here yet. |
| `caller-unknown` | 401 | services | Unknown caller. |
| `caller-not-allowed` | 403 | services | This caller may not do this. |
| `not-yours` | 403 | activity-service, live-service | Only the athlete themself may do this. |
| `not-found` | 404 | any | There is nothing here. |
| `not-live` | 404 | live-service | Not out right now. |
| `method-not-allowed` | 405 | any | This can't be done here. |
| `points-missing` | 409 | activity-service | Some points of this activity never arrived. *(with `missingFrom`)* |
| `already-out` | 409 | companions | Already out. |
| `length-required` | 411 | gateway | The request must say how long it is. |
| `body-too-large` | 413 | any | The request is too large. |
| `unsupported-media-type` | 415 | any | Send JSON. |
| `headers-too-large` | 431 | any | The request's headers are too large. |
| `unexpected` | 500 | any | Something went wrong on our side. |
| `upstream-unavailable` | 502 | gateway | A part of Fellmark can't be reached. *(with `service`)* |
| `busy` | 503 | any | Too much at once. Try again shortly. |
| `database-unavailable` | 503 | activity-service, leaderboard-service | The database isn't answering. Try again shortly. *(It doesn't say that nothing was changed: a connection that breaks during the commit leaves that open. Everything may be repeated.)* |
| `storage-unavailable` | 503 | activity-service | The full route can't be loaded right now. |
| `live-unavailable` | 503 | live-service | Following isn't available right now. |
| `leaderboards-unavailable` | 503 | leaderboard-service | The leaderboards aren't available right now. |
| `being-rebuilt` | 503 | live-service, leaderboard-service | This is being put together again. Try again in a moment. |
| `upstream-timeout` | 504 | gateway | A part of Fellmark took too long. *(with `service`)* |

Every 503 has `Retry-After: 1` (seconds; `being-rebuilt`: 2). `busy`: too many requests at once (refused before anything else, so without `X-Trace-Id`; at the gateway also more than one service's share, which `service` then names), or a lock or a free connection took too long.

## When something is down

| Down | What answers | What the page says |
|---|---|---|
| no network at all | the page opens from the service worker and records | "On this phone, waiting for signal", per finished ride |
| activity-service, Postgres | everything of it: 502/504, 503 `database-unavailable`. Following goes on; so do boards read from Redis | saving: as without a network. Feed: "The feed can't be loaded right now" |
| live-service, Redis | `/api/live*`: 502, 503 `live-unavailable` | the athlete: "Friends can't see you right now". A friend: "Following isn't available right now" |
| leaderboard-service, Redis | 502, 503 `leaderboards-unavailable`, then `being-rebuilt` | the text of the code; never an old or partial board |
| Kafka | everything. Boards and friendships for live wait in the outbox | nothing |
| storage | only `route` of archived activities: 503 within 5 s. Deleting works | figures and outline, "The full route can't be loaded right now" |
| companions | `/api/companions`: 502 | "The companions aren't answering" |

**Readiness:** activity-service: all four shards (`shards`); live-service: `redis`; leaderboard-service: `db`, `redis`; the others: themselves. Kafka and storage are in none. All services *start* whatever is down, except that those with a database need it for their migrations (then they exit, and compose starts them again).

## Timeouts

| Call | Limit | Tries |
|---|---|---|
| page → gateway: saving | 15 s | recording.md, "Answers" |
| page → gateway: a live update / a poll / anything else | 2 s / 4 s / 8 s | none: the next one is due; a button |
| gateway → services | 2 s to connect, 5 s read, 30 s from the first byte sent until the answer begins | none |
| services → a database connection / Redis / storage | 1 s / 1 s / 1 s a try, 4 s in all | none / none / the SDK's |
| waiting for a lock: a request / an event | 3 s, then 503 `busy` / 10 s, then again | |
| relay → Kafka | 5 s | again every 200 ms |
| consumers | – | events.md |

**Polling by the page:** following, every 2 s; friends who are out and the companions, every 5 s; the feed and friends, every 10 s; the open board every 5 s, and every 2 s while it answers 503 (so that it says within 10 s that the boards are away, J5.2); a route that couldn't be loaded, every 5 s. Nothing while the tab is
hidden, at once when it is shown again. Recording, live updates and saving go on in a hidden tab.

## Facts

What the backend says it did, for "Behind the scenes": `{key, text}`, in `facts` on the answer. The text is ready to show. Sizes: up to 999 "640 bytes", then "1.4 KB" (1 KB = 1,000 bytes). Shards are counted from 1 in texts.

| Key | From, on | Text, for example |
|---|---|---|
| `shard` | activity-service: an activity, saving | "shard 3 of 4" |
| `saved` | activity-service, completing | "340 points as 1.4 KB, saved with one event in one transaction" |
| `saved-before` | activity-service, completing again | "saved before: this request changed nothing" |
| `route-from-postgres` | activity-service, `route` | "route: 1.4 KB in Postgres" |
| `route-from-archive` | activity-service, `route` | "route: 1.4 KB from the archive" |
| `shards-asked` | activity-service, `feed` | "3 friends on 2 of 4 shards" |
| `board-direct` | leaderboard-service: day, all-time | "board read as it stands, kept up with every event" |
| `board-merged` | leaderboard-service: week, month | "board merged from 7 days, 3 s ago" |

The page adds its own from what it sees: "recorded 340 points, 2 requests", "journal written 4 s ago", "this poll brought 1 new point", "the last live update carried 1 point".

## Names QA relies on

| Where | Names |
|---|---|
| Containers | `showcase-strava-<service>-1`: `gateway`, `activity-service`, `live-service`, `leaderboard-service`, `companions`, `postgres`, `kafka`, `redis`, `rustfs`, `jaeger`; `storage-setup` has ended |
| `activity_0` … `activity_3` | `athletes` (`id`, `name`, `country`), `friendships` (above), `activities` (`athlete_id`, `id`, `type`, `state`, `states`, `started_at`, `ended_at`, `distance_m`, `moving_s`, `elapsed_s`, `points`, `country` (the athlete's when it was saved), `outline`, `archived`, `copied`, `version`), `upload_chunks` (`athlete_id`, `activity_id`, `first`, `points`, `data`, `received_at`), `routes` with a partition `routes_<yyyy>_<mm>` per month, `outbox`, `told_topics` |
| `leaderboard` | `efforts` (`athlete_id`, `activity_id`, `country`, `type`, `ended_at`, `day`, `metres`, `counts`, `version`): a board is the sum of `metres` where `counts` |
| The page | addresses `/` (record), `/feed`, `/follow/<athlete>`, `/activities/<athlete>/<activity>`, `/boards`, `/friends`; the journal in IndexedDB (recording.md) |

Both databases as `postgres` with `POSTGRES_PASSWORD`. What storage has (tried with the infra):

```bash
docker exec showcase-strava-rustfs-1 sh -c 'curl -s --aws-sigv4 aws:amz:us-east-1:s3 \
  --user "$RUSTFS_ACCESS_KEY:$RUSTFS_SECRET_KEY" "http://localhost:9000/routes?list-type=2&prefix=<yyyy-MM>/"'
```

**`data-testid`s** are between the UI and QA: `switcher`; `type-RUN`, `type-RIDE`, `share`, `simulate`, `start`, `pause`, `resume`, `finish`, `recorder` (with `data-state` = `ready`, `RECORDING`, `PAUSED`, `elsewhere`), `distance` and `moving-time` (with `data-value`
in metres and seconds), `friends-cant-see-you`, `on-this-phone-<activity>` (with `data-status` = `waiting`, `saving`, `refused`), `refusal`, `save-as-file`; `out-<athlete>`, `activity-<activity>`, `feed-mine`, `feed-friends`; `marker` (with `data-lat`, `data-lon`, set
at every frame it moves), `follow-state` (with `data-state` = `RECORDING`, `PAUSED`, `FINISHED`, `no-signal`, `not-out`, `unavailable`); `route` (with `data-kind` = `full`, `outline`, and `data-points`), `route-unavailable`, `change-type`, `delete`; `board` (with
`data-state` = `there`, `being-rebuilt`, `unavailable`), `board-<athlete>`, `my-place`; `friend-<athlete>` (with `data-status`), `ask`, `accept-<athlete>`, `withdraw-<athlete>`, `send-out-<athlete>`; `behind-the-scenes`. The UI may add more, not rename these.

## The journeys against this

| Journey | Possible and observable through |
|---|---|
| J1 | the page; `feed`; `activity` 404 as Cleo; `me.metres` of the all-time RIDE board before and after |
| J2 | the service worker; `fellmark` in IndexedDB; `route` against the journal's points |
| J3.1 | the page's requests; `activities` has one row; the board once |
| J3.2, 3.3 | `putPoints`, `completeActivity`: 409 with `missingFrom`, then 200 twice |
| J4 | `marker`; the poll answers' `points.seq`; `follow-state`; `unfriend`, then `follow` 404 `not-live` |
| J5 | `friends-cant-see-you`; 502; 503 `leaderboards-unavailable`, `being-rebuilt`; boards against `efforts` |
| J6 | `outbox` holds the row; `correctActivity`, `deleteActivity`; boards |
| J7 | the storage list above; `routes_<yyyy>_<mm>` is gone; `archived`; `route` and its fact; `route-unavailable` |
| J8 | 403 `not-yours`; the same id under two athletes; 400, 413; no row in `activities` or `upload_chunks`; `refusal`, `save-as-file`, the journal |

## Decided here (the plan left it open)

- One switch, `DEMO`, for the switcher, the companions and the simulated course.
- Friends only if both say yes (above), and a no isn't told.
- The route has its own address, so the page of an activity never waits for storage.
- Points are columns with milliseconds everywhere; a server that finds points beyond the announced count ignores them.
- Deleting twice is 204 both times (the lesson: 404), because a phone may repeat it after a lost answer.
- The caller's place comes with the board, from the same script.
- A live update is also sent every 5 s without a point, and carries what earlier ones lost (live.md).
- A topic that was made anew is recognised by its id (events.md).
- Boards exist for `world` and every country. The page offers the world, the caller's country (`/api/athletes?ids=<oneself>`) and their friends' countries.
- An activity with fewer than two points is saved like any other: 0 metres, on no board.
