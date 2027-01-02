# showcase/instagram (showcase-app skill)

Status: **plan approved 2027-01-02** (built without a lesson of its own; unfollow in, delete out; one photo or video per post). Plan and decisions: `showcase/instagram/PLAN.md`.
Worktree `.claude/worktrees/showcase-instagram`. The user, 2027-01-02: "commit and open a PR once QA passes".

- [x] Risk checks: DynamoDB Local and ElasticMQ survive a kill; ffmpeg writes upright photos without metadata
- [x] Foundation: contracts and ACCEPTANCE.md (checked, frozen 2027-01-02); skeleton, compose, run.sh
- [x] post-service (drafts, uploads, posts, caches) (reviewed, fixed)
- [x] follow-service (with unfollow) and feed-service (api, worker) (reviewed, fixed)
- [x] processing-service (photos, videos) (reviewed, fixed)
- [x] gateway, samples, e2e test (reviewed, fixed; MainFlowTest passes)
- [x] UI (reviewed, fixed)
- [x] Journeys in qa/ (reviewed, fixed)
- [x] Each part reviewed by somebody who didn't build it
- [x] Integration on Compose (J1 to J8 three full runs, kills, outages); README, ORIGIN, the whole build
- [x] Independent QA (qa-run, env=local), observer, one fix round; final build verified, release round 9 of 9
- [ ] Report to the user

# system-designs/job-scheduler (design-module skill)

Status: **approved 2026-12-30** (all 16 episodes; DynamoDB and SQS as in the source; Uber #88 merged first).
Source: Hello Interview "Job Scheduler"; claims checked against the SQS and DynamoDB docs, Google's SRE book, Kubernetes
CronJob, EventBridge Scheduler and RabbitMQ. Base package `com.engineeringwithspringboot.jobscheduler.<service>`. Worktree
`.claude/worktrees/job-scheduler`. Ports 7400-7404, 8011, 9325, 16695, 4327.

- [x] Skeleton: compose, gateway, schedule-service (api, watcher), worker-service, outside, system-tests harness
- [x] Ep 1 baseline; ownership; the real two seconds (`timing`)
- [x] Ep 2 `schedule.due`; 2b `schedule.by-user`
- [x] Ep 3 `schedule.next-run`; 3b `schedule.zone`
- [x] Ep 4 `schedule.dispatch`; 4b `schedule.waiting`
- [x] Ep 5 `schedule.hand-over`; ep 6 `schedule.catch-up`
- [x] Ep 7 `schedule.run-key`; 7b `schedule.watchers`
- [x] Ep 8 `worker.visibility`; ep 9 `worker.retry`; ep 10 `worker.effects`
- [x] Ep 11 `schedule.outcomes`; ep 12 `worker.queues`
- [x] Measurements: poll interval, shards, watchers; k6 burst due in one second
- [x] Review (one round), then freeze
- [x] Verify: the design's build, the whole repo compiled (its full test run is CI's), knownBroken (exactly 19 classes), compose smoke test, memory, one trace
- [x] Docs: README, contracts, root README, CLAUDE.md current state

## Review (2026-12-30)

- As planned: 16 episodes, 19 ❌ classes, ports, services. Nothing merged or split differently. No new library.
- Wrong in the plan: "polling often costs little, the same runs are read either way". Every poll reads the slack again, so
  polling every 2 s reads each run 30 times (README "Results").
- Found by a failing contract: the API and a poll could both send the same run (eight attempts instead of four); a claim of
  10 s prevents it.
- Found by the trace: the API read its new job back with an eventually consistent read, which DynamoDB Local always answers.
- Follow-ups, asked for on the same day: episode 3c `schedule.overlap` (jobs that want one run at a time) and 12b
  `schedule.spread` (a window, for jobs that are all due at midnight). 22 ❌ classes with them. Their review found four things, all
  fixed, tests first: the lock could lapse before a retry, a second message could release it, and two tests didn't test their fix.
- Found by the review (nine, all fixed, a failing test first where one could be written): that claim made a refused run of a job for every minute MISSED; two
  watchers catching up at once could end a recurring job; `@daily` was a 500; a redirect counted as success; U+FFFF in the
  parameters could have blocked a shard; one contract depended on thread timing.
- Found after the PR was opened, fixed with a failing test first: a slow sender held one of the gateway's places, and users saw
  internal addresses in a run's error (security review); a late worker could release the next one's lock, workers didn't start on
  queues with other settings, and `evaluate-all` ❌ dropped a run with every poll (CodeRabbit CLI).
- system-designs/uber's gateway had the same slow-sender gap, for as long as its 5 s timeout: fixed on this branch too.

# system-designs/news-feed (design-module skill)

Status: **approved 2026-12-19** (ElasticMQ as the queue; all 14 episodes, four of them beyond the source).
Source: Hello Interview "FB News Feed"; claims checked against the DynamoDB and SQS docs, Silberstein et al. (SIGMOD 2010),
Twitter 2013 and Facebook Multifeed. Base package `com.engineeringwithspringboot.newsfeed.<service>`. Worktree
`.claude/worktrees/news-feed`.

- [x] Skeleton: compose, gateway, three services, system-tests harness
- [x] Ep 1 baseline; ownership, restart
- [x] Ep 2 `feed.cursor`; ep 3 `feed.build`
- [x] Ep 4, 4b `posts.publish` inline ❌ / after-save ❌ / stream (one option; planned as two)
- [x] Ep 5 `feed.layout`; ep 6 `feed.jobs`
- [x] Ep 7 `feed.celebrities`; 7b `follows.flag`
- [x] Ep 8 `feed.on-follow`; ep 9 `feed.fanout-to`
- [x] Ep 10 `posts.cache`; 10b `posts.cache-expiry`
- [x] Ep 11 `feed.on-outage`
- [x] Measurements: `measure` sweeps + k6
- [x] Review findings (one round: four true, fixed; one not reachable; one about code already replaced)
- [x] Verify: module and repo build, knownBroken (exactly 14 classes), compose smoke test
- [x] Docs: README, contracts, root README, CLAUDE.md current state

## Review (2026-12-19)

- Deviations from the plan: episodes 4 and 4b share one option (`posts.publish` inline / after-save / stream); DynamoDB Local
  got 768 MB (its data lives outside the heap), so the limits add up to 3.7 GB, not 3.4.
- Found by running it, not by reading it: JDK 25.0.1 loses virtual threads' timers (JDK-8370887, fixed in 25.0.3); on-read
  overload ran post-service out of memory, which the finished design's fallback could have done too; feed-worker was killed
  on shutdown.
- Found by the review: the worker's "who is active" lookup has to be a consistent read; readers queued up behind a cache
  node that was down at startup; the celebrity flag wasn't made up for after a crash.
- Found after the PR was opened, all fixed with a test first: a chunked body got past the gateway's size limit (security review);
  a backfill during a page read could make a reader skip posts, and a returning reader waited 3 s for a hung follow-service
  (CodeRabbit CLI).
- Follow-up: strava, top-k and news-aggregator have the same connection check in their gateways, so they need JDK 25.0.3 too.

# Follow-ups of system-designs/strava (2026-12-19)

- [x] Which gateways stall on request bodies: all share the client; by size, 0 of 600,000 up to 8 KB, 75 of 200,000 at 30 KB
- [x] Upstream: spring-framework#37905, open, no release to upgrade to
- [x] First cure (whole bodies in memory, merged in #71) runs the gateway out of memory at 64 x 1 MB: replaced
- [x] Apache HttpClient 5 in the strava, top-k and news-aggregator gateways, its browser defaults off
- [x] ExchangeDeadline: a service that stops reading no longer holds the gateway (CodeRabbit);
      a cancelled alarm leaves the scheduler at once (100,006 were left after 100,000 requests), and an answer and the deadline
      can't both win (`ExchangeDeadlineTest`)
- [x] strava `UploadSweep`: abandoned uploads are forgotten after 30 days; a phone that comes back starts again
- [x] strava README: load figures of the final build (checking a pooled connection before use costs about 1 ms)
- [x] `RowsRead` (test helper) had the pool hand out dead connections now and then: the pool closes them itself now

# system-designs/uber (design-module skill)

Status: **approved 2026-12-30** (offer hold in Postgres by default, the Redis TTL lock stays as a passing option; batched
matching added as episode 11 at the user's request). Source: Hello Interview "Uber" breakdown; claims checked against Redis
(distributed locks, GEOSEARCH), Kafka (committed position), PostGIS, AWS (DynamoDB price cut), Temporal, and Uber
Engineering (fulfillment platform, H3, matching). Base package `com.engineeringwithspringboot.uber.<service>`.
Worktree `.claude/worktrees/uber`.

Ports: gateway 8200, ride-service 8201, location-service 8202, matching-service 8203, city (stand-in) 8204, Postgres 5463,
Kafka 9103, Redis 6403-6405, Temporal 7263 / UI 8263, Jaeger 16694 / OTLP 4326.

- [x] Skeleton: compose, init.sql, gateway, four services, system-tests harness; build green
- [x] Ep 1 baseline: estimate, request, offer, accept, complete
- [x] Ep 2 `rides.request` insert ❌ / fare-once
- [x] Ep 3 `location.store` table ❌ / gist-batched ❌ / redis-geo; 3b `location.expiry` none ❌ / last-seen
- [x] Ep 4 `city.pings` fixed ❌ / distance-only ❌ / adaptive
- [x] Ep 5 `matching.offer-lock` memory ❌ / status ❌ / redis-ttl / lease; 5b `rides.assign` trust-lock ❌ / conditional
- [x] Ep 6 handoff and intake: direct ❌ / commit-after-match ❌ / commit-after-start
- [x] Ep 7 `matching.engine` thread ❌ / delay-queue-naive ❌ / delay-queue / workflow
- [x] Ep 7b `rides.no-answer` ask-again ❌ / rest (added 2026-12-30 at the user's request, from the load runs' finding)
- [x] Ep 8 `location.availability` ignore ❌ / events
- [x] Ep 9 `matching.on-empty` give-up ❌ / keep-looking
- [x] Ep 10 `location.sharding` by-driver ❌ / home-cell ❌ / cell-and-neighbours
- [x] Ep 11 `matching.assignment` greedy ❌ / batched
- [x] Measurements: `measure` task sweeps + k6
- [x] Verify: build, knownBroken (exactly 19 classes), compose --profile app (docker stats, curl, traces)
- [x] Docs: README, contracts, root README, CLAUDE.md current state

## Review (2026-12-30)

- All 11 episodes + 3b, 5b as planned, and 7b. Every ❌ option fails for its own reason (messages read), 19 classes.
- Deviations: episode 6's first ❌ is `rides.handoff=direct` on ride-service (the call that gets lost is its call), and ride events are two
  topics, so that commit-after-match fails for its reason only. Not in the plan: `/internal/drivers/taken`, a limit on requests in
  flight in the gateway, 256 MB of heap for it, Temporal's dev server in memory in compose.
- Found by contracts: a search whose nearest ten all refuse asked the same ten again; earthdistance needs a superuser.
- Found by the load runs, not by contracts: batches served ten riders per window (now `aCrowdIsServedInAFewRounds`), one
  cancellation ended a region's batch (`whoeverLeavesDoesNotHoldUpTheLine`), the gateway ran out of memory at 500 requests.
- Found by review: an endless batch history (continue-as-new), the delay queue recorded an offer after sending it, three contracts
  that could pass without testing their claim.
- After the PR was opened (#88): a price that overflowed on the longest trips and chunked bodies past the size limit (security review), an
  offer that failed on its way lost the driver with `delay-queue`, a failed pairing looked like "nobody for you" (CodeRabbit CLI),
  and two batch tests that asserted seconds failed on CI: they now count failed batches and rounds, as Temporal reports them.
- Episode 7b came out of the bursts: with `rest`, 100 of 100 and 498 of 500 riders are matched (83 and 398 before).

# system-designs/strava (design-module skill)

Status: **approved 2026-12-19** (three services although the source argues for one; the full ladder; a demo page).
Source: Hello Interview "Strava" breakdown; claims checked against Strava Engineering (segment and challenge leaderboards,
stream storage), Strava's upload API / moving-time / Beacon pages, PostgreSQL (LIMIT/OFFSET, partitioning) and Redis docs.
Base package `com.engineeringwithspringboot.strava.<service>`. Worktree `.claude/worktrees/strava`.

Ports: gateway 8300, activity-service 8301, live-service 8302, leaderboard-service 8303, phone (stand-in) 8304,
Postgres 5462, Kafka 9102, Redis 6399, RustFS 9030, Jaeger 16692 / OTLP 4324.

- [x] Skeleton: compose, init.sql, gateway, four services, system-tests harness; build green
- [x] Ep 1 baseline: record online, save, a friend opens it; ownership tests
- [x] Ep 2 `activity.stats` endpoints ❌ / segments
- [x] Ep 3 `activity.feed` offset ❌ / keyset
- [x] Ep 4 `phone.recording` online ❌ / memory ❌ / journal
- [x] Ep 5 `phone.sync` append ❌ / idempotent (planned as `activity.sync`; the protocol is the phone's choice)
- [x] Ep 6 `activity.routes` rows ❌ / packed
- [x] Ep 7 `activity.sharding` day ❌ / athlete; 7b `activity.archive` delete-first ❌ / copy-then-switch
- [x] Ep 8 `live.poll` full-route ❌ / since-cursor; 8b `phone.playback` latest ❌ / buffered
- [x] Ep 9 `activity.route-source` live ❌ / device
- [x] Ep 10 `activity.publish` direct ❌ / outbox
- [x] Ep 11 `leaderboard.read` query ❌ / nightly ❌ / sorted-set; 11b `leaderboard.apply` increment ❌ / recompute
- [x] Ep 12 `leaderboard.window` activity-scan ❌ / day-buckets
- [x] Demo page (follow a friend live, latest vs buffered)
- [x] Measurements: `measure` task sweeps + k6
- [x] Verify: build, knownBroken (exactly 16 classes), compose --profile app (docker stats, curl, traces)
- [x] Docs: README, contracts, root README, CLAUDE.md current state

## Review (2026-12-19)

- All 12 episodes + 7b, 8b, 11b: 53 contracts pass, `knownBroken` fails in exactly the 16 planned classes. Full repo build and
  every module's `verifyKnownBroken` green, except one top-k test that failed while three container suites shared the
  machine and passed alone.
- Compose `--profile app`: up in 10 s, 1.6 GiB in use; a ride with a dead zone and a crash saved whole but for one point; one
  trace from the phone's sync to the leaderboard; demo page checked in a browser.
- Deviations: the episode 5 option is `phone.sync` (the protocol is the phone's choice), episode 7's ❌ is named `day` and
  uses the start day in the UUIDv7, and the demo page shows both playbacks side by side instead of a switch.
- Found by measuring, not by tests: the gateway stall (README) and a distance bug with sub-millisecond start times (now
  a test). Found by review: live-service's friendship copy didn't survive a Redis restart; athletes could write for others, use
  another's activity id to get into their route, or make themselves somebody's friend.
- CodeRabbit (local CLI, the PR limit was reached): 11 comments, all true, all fixed.
- Follow-ups: the other gateways stream bodies with the same client; a sweep for abandoned `upload_chunks`.

# system-designs/youtube (design-module skill)

Status: **approved 2026-12-16** (Postgres for metadata, not Cassandra; Temporal dev server for the DAG; demo page with
vendored hls.js). Source: Hello Interview "YouTube" breakdown; claims checked against AWS S3 docs (events at-least-once,
multipart limits, ListParts only for verification), Temporal docs (2 MB payload, 50 MB history, workflow id unique among
open runs, reuse policy default Allow Duplicate) and RFC 8216. Base package `com.engineeringwithspringboot.youtube.<service>`.
ffmpeg: bytedeco's bundled binary needs libxcb/libpulse/libasound/libva missing from Paketo run images, so system
ffmpeg (brew locally, apt in CI) and a Dockerfile image for processing-service (eclipse-temurin JRE + Ubuntu ffmpeg).

Ports: gateway 8800, video-service 8801, processing-service 8802, edge 8810, Postgres 5460, Redis 6397, RustFS 9020,
Temporal 7253 / UI 8253, Jaeger 16690 / OTLP 4322.

- [x] Skeleton: compose, init.sql, edge, gateway, video-service, processing-service, system-tests (SystemUnderTest,
      Infra, storage-event relay), settings, CI ffmpeg step; build green
- [x] Ep 1 baseline: multipart upload → event → DAG → HLS ladder → READY → player plays every variant via the edge
- [x] Ep 2 `processing.output` original ❌ / renditions / segments / abr: device matrix by ffprobe
- [x] Ep 3 player model on real segment sizes under a bandwidth drop: renditions ❌, segments ❌, abr
- [x] Ep 4 `processing.pipeline` single-job ❌ / dag: crash mid-transcode, redone work; peak parallelism
- [x] Ep 4b `processing.handoff` bytes ❌ / urls: 2 MB payload limit, history size
- [x] Ep 5 `video.upload.mode` single-put ❌ / multipart: resume from a fresh client; abandoned-upload sweeper
- [x] Ep 6 `processing.dedupe` random-id ❌ / video-id ❌ / video-id-once (Allow Duplicate Failed Only): duplicate events during and after
- [x] Ep 7 `video.cache` none ❌ / ttl ❌ / evict-on-update: DB reads for a hot video; READY seen at once
- [x] Ep 8 `video.playback` origin ❌ / cdn (path token, nginx secure_link, cache key = object path): origin GETs
- [x] Measurements: player bandwidth sweep, processing time vs workers, bytes vs interruption, k6 reads/viewers
- [x] Demo page (upload + hls.js player)
- [x] Verify: build, knownBroken (exactly 11 classes; CdnPresigned dropped: per-viewer signed segment URLs can't work with relative HLS URIs, the token went into the path), compose --profile app (docker stats, curl, trace)
- [x] Docs: README, root README, CLAUDE.md current state

## Review (2026-12-16)

- All 9 episodes built as planned; `verifyKnownBroken`: 11 of 11 known-broken classes fail, each for the episode's reason
  (failure messages read). Passing options and `BaselineTest` green; the design builds in about 3 minutes.
- Deviations: 11 known-broken classes, not 12 (no `cdn-presigned`: S3-presigned segment URLs can't ride relative HLS
  URIs; the token went into the path, and `CdnTest` shows two tokens sharing one cache entry). `video-id-once` uses
  reuse policy Allow Duplicate Failed Only (a failed run can be retried), not Reject Duplicate. A `storage-events`
  nginx relay in compose (not in the plan): RustFS 1.0.7 degrades its whole notification runtime if a webhook target
  is unreachable at its start. ffmpeg from the system (bytedeco's binary needs libraries Paketo images lack);
  processing-service's image is a Dockerfile.
- Found while building: nginx needs a quoted regex with `{36}`; the edge must own CORS (RustFS echoes the Origin and a
  cached response carried two Access-Control-Allow-Origin headers); `VIDEO_CACHE` binds to the `video.cache` group,
  so the env var is `VIDEO_CACHE_MODE`; a held transcode outlived a 3 s heartbeat timeout (tests use 10 s, and
  activities heartbeat from a side thread through all their I/O).
- Code review: 11 findings, all true, all fixed (sweep race and activity-based abandon clock, heartbeats through I/O,
  only a non-zero ffprobe exit is unreadable media, idempotent complete, Redis outage falls back to Postgres, `work/`
  deleted at the end of the workflow, stale scratch dirs removed, longer transfer timeouts, hook reports failed
  transcodes, part size checked at startup). The clean-up step made the workflow close after READY, which
  `verifyKnownBroken` caught (VideoIdReuse passed): episode 6's late duplicate now waits for the run to close.
- Measured: 0.96 GiB in use with `--profile app`; demo page checked in Chrome (a MediaRecorder WebM uploaded in parts,
  played with hls.js from the edge).

## Follow-ups (planned 2026-12-16)

Decided 2026-12-16: build F3 only, after the module's PR merges. F1 and F2 not now; if F2 is built later, it gets its
own views-service (chosen over putting counts in video-service).

Prerequisite: the module's PR merged first (merge, don't stack: the follow-ups touch its README and CLAUDE.md entry).

### F1. Processing at a realistic size (measurement only; no new episode)
Why: on the laptop the DAG gains only 1.48x at 4 slots, because 2 s 360p test segments are mostly overhead. The
README says why; this measures where parallelism pays. Primary source for segment length: Apple's HLS authoring spec
(7.5 "Target durations SHOULD be 6 seconds", 1.13 IDR every 2 s, 8.22 aligned boundaries).
- [ ] `Media.source1080p(seconds)`: a 1920x1080 testsrc2 camcorder upload (keyframe every 2 s)
- [ ] Sweep (tag `measurement`): ladder {360p small, 1080p/720p/480p/360p} x segment {2 s, 6 s} x slots {1, 2, 4, 8, 16}
      x pipeline; seconds to READY, peak transcodes at once
- [ ] Time breakdown from Temporal's own history (per activity type: schedule-to-start = queueing,
      start-to-close = work) and ffmpeg's share from `Hooks` (time inside ffmpeg per transcode); table: overhead vs
      ffmpeg seconds per transcode, per configuration
- [ ] Prediction next to each row: fixed + N x t / min(slots, cores); say where the curve bends (cores) and what
      segment length does to N and to the overhead share
- [ ] Episode 3's stall sweep rerun with 6 s segments: longer segments, fewer tasks, slower ABR reaction (count stalls)
- [ ] The same 1080p run against compose (`cpus: 2.0` on processing-service): the cap moves to 2 cores
- [ ] README: results tables + hardware; Known limits updated

### F2. View counts: episodes 9 and 9b (the source's "additional deep dive")
- [ ] Decide: a new `views-service` (own Redis keys + Postgres table `view_counts`; reason: every view is a write at
      read scale, and a counting outage must never touch playback or metadata) vs inside video-service
- [ ] `POST /videos/{id}/views {viewId, viewerId}` (the player reports a view after N seconds of playback);
      `GET /videos/{id}/stats` -> views, unique viewers
- [ ] Ep 9 `views.count` = `row-update` ❌ / `incr` ❌ / `incr-dedupe`. Contract: 1,000 reports for a hot video (50 of
      them retried, as a client does after a timeout): count = 950 exactly; Postgres rows written <= flushes
      (write-behind every `views.flush`); episode 7's metadata reads stay <= 2 per 1,000 views.
      row-update fails on the metadata cache (every view is a change: evict-on-update empties it) and on row writes;
      incr double-counts the retries; incr-dedupe = one Lua script: SET view:<viewId> NX EX, then INCR.
      Trade-off stated, not hidden: counts in Redis since the last flush are lost if Redis dies (AOF everysec bounds it)
- [ ] Ep 9b `views.unique` = `set` ❌ / `hll`. Contract: 10,000 distinct viewers (3 views each): estimate within 3% of
      10,000 (Redis docs: standard error 0.81%), and the key's `MEMORY USAGE` <= 12 KB (docs: at most 12 KB);
      a SET is exact and grows with every viewer
- [ ] k6: report rate sweep per option (Postgres writes, Redis commands per view from INFO commandstats)
- [ ] Deep treatment in: key-technologies/redis (INCR, persistence), key-technologies/dynamodb (sharded counter),
      engineering-patterns/scaling-writes (batching, hot keys); HyperLogLog has no module yet

### F3. Resume where you left off: episode 9 (approved 2026-12-16; numbered 9, F2 would become 10/10b)
In video-service (its Redis and Postgres), package `progress`. Viewer identity: header `X-Viewer-Id` (no users here).
- [x] `POST /me/progress/{videoId}/sessions` -> {session, positionSeconds}: starts a viewing (session = Redis INCR,
      increasing across instances) and says where to resume; `PUT /me/progress/{videoId}` {session, seq, positionSeconds}
- [x] Ep 9 `video.progress.store` = `per-report` ❌ (a Postgres upsert per report) / `write-behind` (Redis hash per
      viewer and video + a dirty set; a flusher every `flush-every` SPOPs it and upserts the latest positions)
- [x] Ep 9 `video.progress.order` = `last-arrival` ❌ / `session-sequence` (ordered by (session, seq): a Lua
      compare-and-set in Redis, a row comparison in the per-report upsert)
- [x] Contract (store): 50 viewers x 120 reports at once -> Postgres writes <= viewers x flushes, Postgres ends with each
      viewer's last position; after a flush, losing Redis's keys loses nothing flushed
- [x] Contract (order): a delayed report from an older viewing (phone, after the TV took over) doesn't move the position
      back; a reordered report within a viewing is ignored; a rewind within a viewing is kept
- [x] Gateway route `/me/**`; demo page reports every 5 s and resumes; k6 sweep (reports/s vs Postgres writes, WAL)
- [x] Docs: README (episode, contracts, results), CLAUDE.md (13 known-broken classes), root README

Review (2026-12-16): built as planned, numbered episode 9. Contracts green; PerReport and LastArrival fail for their
reasons (6,000 writes for 6,000 reports; resumed at 55 s instead of 120 s); 13 of 13 known-broken classes in the
design. The store contract caught my first flusher writing a viewer many times in one flush (fixed: at most once per
flush). Code review: 9 findings, all fixed (in-flight set for taken marks, TTL only once flushed and compose Redis
volatile-lru, comparison inside the Lua script on a cold key, 2^53 bounds, bounded flush, flush counted when it
starts, malformed marks dropped, k6 session check); `WriteBehindMechanicsTest` covers the first two. k6: a burst of
1,000 simultaneous starts made 5-7% of per-report requests fail at the gateway hop (noted in the README; starts now
spread over a second). Demo page resumes in Chrome; its static files now revalidate (no-cache + ETag): the jar's 1980
timestamps had Chrome caching an old demo.js.

### Not planned (listed in the source, larger than its lesson)
- Pipelined upload + processing (the client segments while uploading): needs a segmenting client and garbage
  collection of half-uploaded segments; worth its own plan if wanted.


# system-designs/payment-system (design-module skill)

Status: **approved 2026-12-16** (payment-service = intents + transactions merged; card-vault = PCI zone with the network
link; reconciliation-service also holds the audit history; webhook-service owns endpoints; Debezium on Kafka Connect;
request signing kept, labelled AWS-style; real browser checkout page). Ledger (double-entry, clearing accounts that net
to zero, Stripe's Ledger post) is a possible follow-up. Source: Hello Interview "Payment System" breakdown; claims checked
against Stripe docs (auth, idempotency, PaymentIntent lifecycle, webhooks, security), AWS SigV4, PCI SSC, Adyen JWE,
Worldpay ISO 8583 (timeout reversal), Cybersource timeouts, Debezium and PostgreSQL docs. Base package
`com.engineeringwithspringboot.paymentsystem.<service>`.

Services (bootRun ports): gateway 8600 (published), payment-service 8601, card-vault 8602, reconciliation-service 8603,
webhook-service 8604; stand-ins network 8605 and merchant 8606 (the outside world, published). Compose
`ewsb-payment-system`: Postgres 18.7 (5457, `wal_level=logical`; databases payments, vault, reconciliation, webhooks;
role `payments_cdc` with REPLICATION for Debezium), Kafka 4.4.0 (9099), Debezium Connect 3.7.1.Final (8084), Redis
8.12.1 (6389, gateway nonces), Jaeger 2.23.0 (16688, OTLP 4320).

Data: payment-service owns merchants (pk_/sk_ keys), payment_intents (requires_payment_method → processing → succeeded
| canceled), transactions (pending | succeeded | failed | unknown; traceparent), idempotency_keys, audit_log (ep 6 ❌).
Publication `payments` FOR TABLE payment_intents, transactions (REPLICA IDENTITY FULL), created by Flyway; payment-service
registers the connector (slot `payments`, topics `payments.public.<table>`, `message.key.columns` = payment_intent_id,
3 partitions). card-vault owns tokens (PAN AES-GCM, key from config = HSM stand-in) and the RSA-OAEP key pair.
reconciliation-service: history (from CDC, ordered by source LSN), transactions copy, inquiries, settlement lines,
discrepancies. webhook-service: endpoints (url, whsec_ secret), deliveries.

- [x] Skeleton: 5 services + 2 stand-ins, contracts/, system-tests (SystemUnderTest, Infra with Connect), compose.yaml,
      init.sql, tracing; build green
- [x] Ep 1 baseline: create intent → merchant server charges card → network → status; declined → requires_payment_method
- [x] Ep 2 `gateway.auth` api-key ❌ / signed (HMAC-SHA256 over ts, nonce, method, path, body hash; 5 min; Redis nonce)
- [x] Ep 3 `merchant.checkout` merchant-server ❌ / hosted-fields ❌ (only-vault check) / encrypted-fields (RSA-OAEP-256
      in the browser; Java needs OAEPParameterSpec with MGF1-SHA256); real checkout page + iframe
- [x] Ep 4 `payments.idempotency` check-then-act ❌ / key (unique (merchant,key), answered from the attempt as it is now, 409 in flight, 422
      different body, conditional status change)
- [x] Ep 5 `payments.network-call` in-transaction ❌ / record-then-call (network hold, pool 5, status reads succeed)
- [x] Ep 6 `payments.audit` audit-table ❌ / cdc (operator's psql fix shows only in CDC history) + ConnectorOutageTest
- [x] Ep 7 `payments.on-timeout` fail ❌ / inquire / reverse (drop-response and drop-request)
- [x] Ep 8 `reconciliation.sources` inquiry-only ❌ / settlement-file (crash after approval; crash before the call)
- [x] Ep 9 `payments.notifications` + `webhooks.source` in-request ❌ / stream (merchant endpoint down, then up; Stripe-style signature)
- [x] Ep 10 `reconciliation.ledger` balance-table ❌ / double-entry (in reconciliation-service, no fees; replay by
      rewinding the consumer group; clearing account `network_receivable`; balanced journals enforced at commit)
- [x] Measurements: latency sweep (ep 5), dropped-response sweep (ep 7), CDC lag and outage (ep 6)
- [x] Verify: build, knownBroken (exactly 9 classes), compose --profile app (docker stats, curl, browser, trace)
- [x] Docs: README, root README, CLAUDE.md current state

## Review (2026-12-16)

- All 9 episodes built as planned; `verifyKnownBroken`: 9 of 9 known-broken classes fail, each for the episode's
  reason (failure messages read). Passing options and `BaselineTest`, `ConnectorOutageTest`, `QuietDatabaseTest` green.
- Deviations: ep 9's option spans two services (`payments.notifications` + `webhooks.source`: the stream consumer
  must not exist in the ❌ option, else it delivers anyway); Kafka Connect 1 GiB, not 768 MiB.
- Found while building: a connector killed before its first change re-snapshots (heartbeats + wait for a saved
  position); a quiet captured database holds every other database's WAL (`heartbeat.action.query`); the gateway's
  auth filter could be skipped by a path the router normalises (`/%761/...`; found by the security review, test first).
- Code review: 13 findings, 11 fixed, 2 documented (signature doesn't cover `Idempotency-Key`; duplicate deliveries
  with two webhook-service instances).
- Compose: 2.6 GiB in use; browser checkout with encrypted fields paid; a 19-span trace across 7 processes.
- Ledger added as episode 10 on 2026-12-16 (plan approved: in reconciliation-service, no fees).

# system-designs/news-aggregator (design-module skill)

Status: **approved 2026-12-15** (outbox relay, bonus deep dives 6/7 dropped, episode 8 replicas only). Source: Hello
Interview "News Aggregator" (Google News) breakdown; claims checked against Redis docs, PG 18 docs, RFC 9110, RSS 2.0,
W3C WebSub. Base package `com.engineeringwithspringboot.newsaggregator.<service>`.

Services: gateway (8500), ingestion-service (8501), feed-service (8502), media-service (8503), publishers stand-in
(8504, the outside world: RSS, images, WebSub hub; not part of the system). Compose `ewsb-news-aggregator`: Postgres
18.7 (5456; databases ingestion, media, feed), Kafka 4.4.0 (9098), Redis 8.12.1 primary 6386 + replicas 6387/6388,
RustFS 1.0.7 (9010), edge nginx 1.30.9 (8510, the CDN), Jaeger 2.23.0 (16687, OTLP 4319).

Topics: `news.articles` (key article id, full state + version, compacted), `news.thumbnails` (key article id).
Redis: `feed:{region}` zset, all scores 0, members `<publishedAt epoch ms, 13 digits>|<uuid>` read with
`ZRANGE … BYLEX REV LIMIT` (exact keyset); `feed:{region}:items` hash id → article JSON; capped at 1,000, deeper
pages from the feed read model (Postgres, keyset on (published_at, id)).

- [x] Skeleton: 4 services + stand-in, contracts/, system-tests (`SystemUnderTest` with ports reserved up front,
      shared `TestClock` seam), compose.yaml, init.sql, tracing; build green
- [x] Ep 1 baseline: stand-in RSS → poll → outbox → `news.articles` → feed read model → `GET /feed?region=` (offset)
      via gateway; `GET /articles/{id}` 302 to the publisher's link
- [x] Ep 2 `feed.pagination` offset ❌ / timestamp ❌ (a pubDate batch straddles a page) / keyset
- [x] Ep 3 `feed.cache` none ❌ (added: every read a query) / ttl ❌ (freshness) / precomputed (consumer ZADD + trim, DB below the cap);
      ep 2's contract also runs against precomputed
- [x] Ep 4 `ingestion.polling` fixed-slow ❌ / fixed-fast ❌ (publisher budget) / tiered-conditional (ETag, 304);
      test clock, stand-in counts requests and bytes
- [x] Ep 5 `ingestion.push` push-only ❌ / push-fallback (WebSub: verify intent, X-Hub-Signature sha256, lease renew;
      dropped delivery and expired lease caught by the fallback poll)
- [x] Ep 6 `ingestion.identity` per-discovery ❌ (utm_* per channel, corrections lost) / canonical (guid or
      normalized link, upsert + version; replay harmless)
- [x] Ep 7 `ingestion.thumbnails` inline ❌ (sync call to media in the poll loop) / async (media consumes
      `news.articles`, 3 sizes, `news.thumbnails`); image host held, media-service stopped
- [x] Ep 7b `media.store` db-blob ❌ (bytes in the database) / by-article-key ❌ (edge serves the old image) /
      content-hash (immutable keys)
- [x] Ep 8 `feed.redis-reads` primary ❌ / replicas (Lettuce MasterReplica, static topology) / near-cache; two feed instances,
      reads per node from INFO commandstats; primary paused → still served from Redis, 0 DB queries
- [x] k6 + sweeps under load-tests/news-aggregator
- [x] Verify: build, knownBroken (exactly 12: Offset, TimestampCursor, NoCache, TtlCache, FixedSlow, FixedFast,
      PushOnly, PerDiscovery, InlineThumbnails, DbBlob, ByArticleKey, PrimaryReads), compose --profile app, docker
      stats, trace
- [x] Docs: module README, root README, CLAUDE.md current state

## Review (2026-12-15)

- Built as planned with the agreed changes (outbox relay, bonus deep dives dropped, episode 8 without Sentinel): 4
  services + publishers stand-in, 8 episodes + 7b, 29 passing contracts, exactly 12 known-broken classes. Deviations:
  `none` ❌ added to episode 3 (12 known-broken, not 11); the stand-in is on 8504 (profile-service's port freed);
  episode 8's `near-cache` option came in a follow-up (same branch); episode 4's sweep is the contract's printed counts
  plus a labelled prediction, not a separate simulator.
- Found while building: Boot 4 needs `spring-boot-starter-restclient` for `RestClient.Builder` (the shared test
  classpath hid it); the gateway's FormFilter emptied form parameters in other contexts on the shared classpath;
  WebSub renewal never ran after a 304; a pending subscription waited for its tier's poll; the stand-in couldn't
  draw text in its container (no fonts); `:system-designs:news-aggregator:build` ran `buildEnvironment`.
- Review (code-reviewer agent + security hook) fixed: cache write skipped on retry after a Redis failure, MULTI on a
  shared connection, replica-mismatch pages ending the feed, warmer racing consumers, bad links blocking a feed,
  unbounded reads, image bombs, media swallowing storage errors, claim size vs lease, push/poll insert race,
  verify accepting any lease, SSRF (egress check, no redirects), port collisions in the harness (bind 127.0.0.1).

# system-designs/webhooks (design-module skill)

Status: **approved 2026-12-15**. Source: System Design Handbook, "Design a Webhook System" (claims checked against
Standard Webhooks 1.0, Stripe, GitHub, Shopify docs, AWS Builders' Library). Services: gateway (8400), orders-service
(8401), subscription-service (8402), delivery-service (8403; dispatcher + workers merged), receiver (8404, the
customer stand-in). Compose `ewsb-webhooks`: Postgres 18.7 (5455, a database and user per service), Kafka 4.4.0
(9097), Jaeger (16686, OTLP 4318). Multi-tenant: orders and endpoints belong to an account; fan-out matches
(account_id, event_type).

- [x] One-time setup: `ewsb.java-conventions` (shared test tasks), `ewsb.java-library`, settings block
- [x] Skeleton: five services, contracts/, system-tests (`SystemUnderTest`), compose.yaml, init script, tracing; build green
- [x] Ep 1 baseline: register + challenge handshake, order created/paid/shipped delivered signed; tenant isolation
- [x] Ep 2 orders.publish dual-write ❌ / outbox
- [x] Ep 3 delivery.subscriptions sync-lookup ❌ / replica
- [x] Ep 4 delivery.pipeline inline ❌ / staged (per-endpoint concurrency cap)
- [x] Ep 5 delivery.retry immediate ❌ / backoff ❌ (no jitter) / backoff-jitter (+ DEAD, replay, 410)
- [x] Ep 6 delivery.breaker none ❌ / per-endpoint
- [x] Ep 7 receiver.dedupe none ❌ / webhook-id (delivery crash seam after 2xx)
- [x] Ep 8 receiver.apply arrival-order ❌ / version-check
- [x] Ep 9 delivery.signing body-hmac ❌ / standard-webhooks
- [x] Ep 9b subscriptions.rotation immediate ❌ / overlap
- [x] Ep 10 delivery.egress registration-check ❌ / connect-time (SSRF; test network seam maps names to addresses)
- [x] k6 + sweeps under load-tests/webhooks
- [x] Verify: build, knownBroken (exact classes), compose --profile app, docker stats, trace
- [x] Docs: module README, root README, CLAUDE.md current state

## Review (2026-12-15)

- Built as planned: 5 services, 10 episodes + 9b, 21 passing contracts, exactly 11 known-broken classes (local and
  CI, PR #51). Deviations: episode 10's test network is a resolver + socket factory (TestInternet), not a Docker
  network; 9b's contract became "rotate, deploy the new secret later, nothing rejected" (the planned "receiver
  switches at once while the replica lags" would fail with the overlap too); retries continue the event's trace
  rather than starting linked ones; JVM heaps 160/224 MB (Paketo's calculator needs the fixed regions sized).
- Review fixes (independent code review, then an automated security review): Retry-After capped, replay refused for
  gone endpoints, bounded handshake read, verify can't reactivate a disabled endpoint, malformed signature is a 401,
  receiver dedupes per hook, SSRF: no default exemptions, IPv6 global unicast only, no IP in messages.
- Measurement method had two flaws in its first run (backlog from earlier runs, receiver dedupe across hooks);
  fixed, numbers in the README match simple predictions (inline throughput, outage request counts).
- Open: one unexplained 404 in NoDedupeTest (not reproduced; Api errors now name the request).

# CI: known-broken suites from the build cache (approved 2026-12-15)

The `known-broken` job reruns all ~22 suites on every push (~19 min) because a failing task is never cached and
`known-broken-scope.sh` guesses by path. Spike (2026-12-15): a Test task whose tests fail under `ignoreFailures`
*is* cached (`FROM-CACHE` on the second run), so the suites can come from the build cache like any test.

- [x] Spike: ignoreFailures Test task is cached
- [ ] PR 1: declare the files tests read from the module folder (api-design keycloak/, api-gateway nginx/, postgres
      docker/ + replication/, redis cluster/, temporal temporal/); CI guard `check-test-inputs.py`; proven: changing
      cluster/start-cluster.sh reruns redis' tests, an unchanged rerun comes FROM-CACHE. Also renormalize gradlew.bat.
- [x] PR 2: `knownBrokenResults` (Test, ignoreFailures, cached) + `verifyKnownBroken` (cached; check-known-broken.py
      per module, Java and Python) in the convention plugins; `pythonKnownBrokenResults` for ML modules;
      `knownBroken` unchanged (fails, for people and videos). CI runs `verifyKnownBroken --continue`
      (`--no-build-cache` nightly); delete known-broken-scope.sh and the scope step.
- [ ] Verify: second run all FROM-CACHE; one module's change reruns only it; a declared input reruns its module;
      a ❌ demo that passes fails verify (not cached); CI timings for a one-module PR and a catalog bump vs ~19 min.

# ml-system-design/feature-engineering (ml-module skill)

Status: **approved 2026-12-13** (lesson: Hello Interview ML system design, core concepts, feature engineering).
World: "will this post be taken down?" on a short-video platform, scored one hour after upload. 10 episodes,
logistic regression exported with skl2onnx, served in the JVM by ONNX Runtime. Compose project
`ewsb-ml-feature-engineering`: `redis:8.12.1-alpine` on 6385 (online store). First ML module, so it also adds the
`ewsb.python-ml` convention plugin, `setup-uv` in CI and the Python half of `check-known-broken.py`.

- [x] One-time setup: `ewsb.python-ml` (pythonSync, pythonTest -> check, pythonKnownBroken <- knownBroken, train ->
      processResources/test), CI setup-uv, check-known-broken.py reads pytest JUnit XML, .gitignore, settings
- [x] Skeleton: uv project (Python 3.14), data.py world, features.yaml shared spec, train/export (model.onnx,
      feature_params.json, golden.json, traffic.jsonl), Spring app + Redis online store, build green
- [x] Ep 1 freshness tiers (Java): daily-batch ❌ / streaming; views served between report burst and flag
- [x] Ep 2 scalars (Py): raw ❌ / log-standardized ❌ / bucketed-hour; AUC within bound of the planted oracle
- [x] Ep 3 rates (Py): raw-rate ❌ / smoothed-rate; precision@100 of the rate alone
- [x] Ep 4 sparse IDs (Py): vocab ❌ / hashed; row budget, AUC within 0.01, collisions vs 1 - e^(-n/m)
- [x] Ep 5 leakage (Py): all-time ❌ / point-in-time; |offline - replay AUC|
- [x] Ep 6 training/serving skew (both): duplicated ❌ / shared-spec; golden replay max |dscore| <= 1e-5
- [x] Ep 7 cold start (both): mean-impute ❌ / missing-sentinel; cold slice vs global threshold; Java serves sentinel
- [x] Ep 8 drift (Java): unguarded ❌ / guarded (PSI, tripped feature served as missing); flag rate after unit change
- [x] Ep 9 feedback loop (Py): reviewed-only ❌ / explore-ipw; blind-spot recall after 5 rounds
- [x] Ep 10 adversarial (Py): content-only ❌ / mixed-groups; AUC drop under attack
- [x] Seed sweep (>= 5 seeds) for every statistical threshold; evaluate.py summary
- [x] Verify (module): check + knownBroken (exact Java classes + Python tests), bootRun + curl a score
- [ ] Verify (whole repo): `./gradlew build` and `knownBroken` for every module (held back: needs the user's OK to
      start ~25 modules' containers; `assemble testClasses` for every module passed)
- [x] Docs: module README, root README, CLAUDE.md current state

## Review (2026-12-13)

- Python: 20 tests pass in ~2 s; `-m known_broken` fails in exactly the 8 planned tests, each for its episode's
  reason. Java (one Redis Testcontainer, ~12 s): 8 tests pass; `knownBroken` fails in exactly DailyBatch (1,200 views,
  never flagged), Duplicated (worst case off by 0.78, 24/200 flags flip), Unguarded (8.6% -> 99.9% flagged).
  `check-known-broken.py` reports 3/3 Java classes and 8/8 Python tests. Golden parity is exact (max diff 0.0).
  bootRun + curl: a post scored before/after reports with every strategy; compose Redis taken down afterwards.
- Docker only with the user's OK (capacity needed elsewhere): module tests + bootRun approved; whole-repo build not run.
- Code review (feature-engineering:code-reviewer): parity, leakage, IPW, PSI guard traced and found consistent. One
  true finding fixed: `__pycache__` in the Gradle inputs of train/pythonTest (cache key per machine, extra reruns);
  now excluded, second run UP-TO-DATE. Checker limit documented (markers on module-level functions only).
- Deviations from the plan, each with seed evidence in the README:
  - World retuned while measuring: benign posts get reported too (1% vs 5% per view), stronger night cycle (1.5) and
    first-post effect (1.8); with the first values episodes 2, 3 and 7 had no robust gap.
  - Ep 3 contract is the AUC of the rate alone, not precision@100: at the top of the list both rankings hold lucky
    small posts (precision@100 overlaps, reported).
  - Ep 4 bound: 4,096 rows, AUC within 0.05 of vocab (measured 0.026-0.034), not 0.01: within 0.01 takes 32,768
    rows, more than the vocabulary has. Sweep in the README.
  - Ep 7 contract is calibration on the cold slice (within 10%), not AUC on it: within the slice both options rank
    alike (the column is constant there). Java side checks the newcomer is served as missing.
  - Ep 9 bound 0.35 (measured 0.48-0.59), not 0.6: inside the new topic nothing separates harmful from benign, so
    about half is the ceiling at a 10% review budget.
  - Ep 10 bound 0.08 (mixed measured 0.052-0.057), not 0.05.
  - Ep 1 scenario: a borderline post (50 followers, 22:00 upload). With an established creator at midday the model
    never flagged even 30 reports (base logit about -9): freshness matters for posts the model is unsure about.
  - The plugin resolves uv's absolute path: a daemon started without ~/.local/bin on its PATH couldn't exec `uv`.


# key-technologies/dynamodb (tech-module skill)

Status: **approved 2026-12-11** (lesson: Hello Interview DynamoDB deep dive). Episode 5 (consistency) folded into
1, 2 and 6; AWS SDK bumped 2.29.45 -> 2.60.4 (blob-storage re-tested); episode 8 syncs into a second DynamoDB table.
Image `amazon/dynamodb-local:3.3.2`, compose project `ewsb-dynamodb`, host port 8000. Plain SDK v2 `DynamoDbClient`.

- [x] Skeleton: folder rename, settings, build.gradle.kts, compose.yaml, application.yaml, Tables, test support; build green
- [x] Ep 1 data model + sort key: timestamp-key ❌ / uuidv7-key; write-unit rounding, strong read = 2x eventual
- [x] Ep 2 GSI: scan-filter ❌ / gsi-query; per-index write cost; GSI refuses ConsistentRead
- [x] Ep 3 LSI: sort-in-app ❌ / lsi; LSI accepts ConsistentRead
- [x] Ep 4 item size: embedded-reviews ❌ / separate-reviews (header RCU flat, append WCU flat, 400 KB limit)
- [x] Ep 5 conditional writes: read-then-put ❌ / conditional
- [x] Ep 6 transactions: two-writes ❌ / transact (+ confirmation item read strongly by key)
- [x] Ep 7 hot key: single-counter ❌ / sharded-counter (max WCU per partition-key value <= 1,000 in a modelled 1 s burst)
- [x] Ep 8 streams: dual-write ❌ / stream (projector, idempotent apply by sequence number, replay after crash)
- [x] Verify: whole build, knownBroken exactly 8 classes, compose config, bootRun smoke test
- [x] Docs: module README (fidelity table with sources), root README, CLAUDE.md, k6 + measure.sh

## Review (2026-12-11)

- Module `test` green five runs in a row; `knownBroken` fails in exactly TimestampKey, ScanFilter, SortInApp,
  EmbeddedReviews, ReadThenPut, TwoWrites, SingleCounter, DualWrite (11 tests), each for its episode's reason.
  Whole-repo build green with SDK 2.60.4 (blob-storage re-tested). bootRun starts `ewsb-dynamodb`; one curl per family.
- Code review (feature-dev:code-reviewer), four findings, all true and fixed: flaky last-message assertion (UUIDv7
  order inside a millisecond), replay test that could pass without replaying (now asserts restarts/refusals for
  `stream`), projector failure loop without backoff and with a cached stream ARN, Javadoc overstating stream order.
- The stricter replay assertion then caught a DynamoDB Local quirk (2 of 3 runs): sequence numbers are global across
  tables, and an iterator taken on an empty shard throws TrimmedDataAccessException once other writes move them on.
  Reproduced with the AWS CLI; the projector now treats stale/expired iterators as stale, not as a crash.
- Deviations: ApacheHttpClient is deprecated in 2.60 -> apache5-client. Ticket/booking tables declared as static
  @Bean methods on their store components rather than a separate *Schema class.
- k6 sweep done (README Results). Neither view counter reached 2,000/s on one laptop; reported as such.
- PR #27 CodeRabbit round (17 comments, all true, all fixed; replies not posted, per memory): 1 MB paging in the LSI
  and review reads (`Queries.firstN`); conditional event open (409) and 404 for unknown events/businesses (ALL_OLD on a
  failed seat condition); per-message markers replace the per-chat `last_seq` watermark (stream order is per item);
  counter keys namespaced per strategy, shards 1-100; `timestamp-key` in its own table; GSI contract polls; `Race`
  cancels on interrupt; k6 setups stop on failed writes and rates exclude setup (sweep rerun). The 10 new regression
  tests were run against the pre-fix commit in a worktree: all 10 failed for their bug.
- Second CodeRabbit pass (on f92e733), 4 comments, all true, fixed: marker table keyed like the log (a 2,048-byte
  chat id made a 2,085-byte marker key and wedged the projector), negative seats are 400, README row names
  `embedded-reviews`, and the k6 window (`gracefulStop: '0s'`; 16.6 reads/s had counted grace-period completions,
  the window rate is 3.2). Sweep rerun.

# engineering-patterns/contention: retry counts + measure.sh (for article Post 3)

Status: **asked for 2026-12-11** ("build the retry counter and measure.sh, then draft post 3").
Why: Post 3 compares lock vs optimistic vs SERIALIZABLE; the hardware-independent cost is retries per booking,
which nothing counts yet. The contention README results table is empty and the module has no measure.sh.

- [x] Test first: `TransactionRetrierTest` (retries counted per strategy and reason; non-retryable errors not counted)
- [x] `TransactionRetrier.execute(strategy, ...)` records `contention.retries{strategy,reason}`; callers pass their key
- [x] Contract tests print retries for strategies that retry (separate line; existing summary lines unchanged)
- [x] Own schema `contention` (Hikari `schema` + `flyway.schemas`), like scaling-writes: the compose Postgres is shared
- [x] k6 `book-tickets.js`: p99 in the summary, fix the comment naming a non-existent `pessimistic` booking strategy
- [x] `load-tests/contention/measure.sh`: sweep VUs x {conditional-write, for-update, optimistic, queue, limit-customer-counter,
      limit-serializable}; table of bookings/s, ratio to conditional-write, p99, retries per booking (from actuator)
- [x] Added (not in the first plan): `for-update` counter strategy (the fair pessimistic comparison for episode 5) and
      `SerializableWriteSkewDemoTest` (SSI catching write skew with no shared row)
- [x] Verify: `test` green, `knownBroken` still exactly five classes, bootRun + measure.sh run
- [x] Docs: README results table + pool-size sweep + hardware; CLAUDE.md current state

## Review (2026-12-11)

- `test`: 16 classes, 40 tests green; `knownBroken` fails in exactly Naive, SeatCounterOnly, BlockNoLock, LimitNaive,
  RedisLeaseCrash. Sweep run three times (twice with `for-update`), results in the module README.
- Surprises: on one hot row optimistic never beat the lock (1.7–2.8x slower above 1 VU); every `limit-serializable`
  abort was "concurrent update" on the event row, so the read-tracking (SSI) never did the catching in that strategy;
  the unlocked block strategy deadlocks too (`UPDATE ... IN` has no lock order).
- Code review (feature-dev:code-reviewer): no high-confidence issues. Fixed its minor point: the retrier counted a
  booking's final abandoned attempt as a retry (test added); README notes the ≤0.05 effect on the published sweep.
- PR #25 CodeRabbit round (agreed with Rakheen): retries/lag reworded as timing-sensitive (STYLE.md, CLAUDE.md, README);
  plateau claim limited to `optimistic` 50-200 VUs; measure.sh stops on failed metric reads (404 = 0) and reports
  successful bookings/s (limit-serializable ratios at 50/200 VUs recomputed from saved runs). Skipped: tracking skills.
- Mistake: reverted a temporary diagnostic with `git checkout`, which dropped uncommitted work; re-applied. Lesson added.

# core-concepts/api-design: build plan

Status: **approved 2026-12-10**, with gRPC (ep 4), idempotency keys (ep 5), RBAC on Keycloak (ep 8), and episodes 9
(rate limits) and 10 (stateless sessions) added. Lesson: Hello Interview "API Design" (public page; summarised in the
session, not copied).

- [x] Skeleton: settings, build, compose (ewsb-api-design: Postgres 5453, Keycloak 8180, gRPC 9190), Testcontainers
- [x] Ep 1 pagination: unbounded ❌ / offset ❌ / cursor
- [x] Ep 2 fetch shape: rest-fixed ❌ / rest-expand / graphql
- [x] Ep 3 N+1: graphql-naive ❌ / graphql-batched
- [x] Ep 4 internal calls: rest-json ❌ / grpc (+ benchmark harness)
- [x] Ep 5 retries: no-key ❌ / idempotency-key
- [x] Ep 6 errors: ad-hoc ❌ / problem-details
- [x] Ep 7 versioning: in-place ❌ / versioned
- [x] Ep 8 access: authenticated-only ❌ / role-only ❌ / role-and-owner (+ deny-by-default sweep, partner API key)
- [x] Ep 9 rate limits: per-ip ❌ / per-caller
- [x] Ep 10 sessions: memory ❌ / jdbc / jwt
- [x] Verify: build, knownBroken, compose config, bootRun smoke, k6
- [x] Docs: module README, root README, CLAUDE.md

## Review (2026-12-10)

- All 10 episodes built. Module: 36 passing tests; `knownBroken` fails in exactly UnboundedPagination, OffsetPagination,
  RestFixedFetch, GraphqlNaiveNPlusOne, RestJsonInternal, NoKeyRetry, AdHocErrors, InPlaceChange, AuthenticatedOnly,
  RoleOnly, PerIpLimit, MemorySession, each for its episode's reason. compose config valid; bootRun smoke-tested
  (booking + replay, 403 on someone else's list, session cookie, v1/v2 tickets, partner key); benchmark and k6 in README.
- Surprises: Keycloak answers "HTTPS required" through Docker's port forwarding (realm `sslRequired: none`); the issuer
  follows the host a client used unless `KC_HOSTNAME` is pinned; Boot 4.2's gRPC security auto-config demands a user JWT
  on gRPC once a resource server is configured (excluded); the protobuf Gradle plugin needs explicit generator versions
  and is not configuration-cache compatible; Spring Security 7 adds a `FACTOR_BEARER` authority.
- Code review (subagent) changes: `?access=`/`?limiter=` honoured only with the demo knob `ewsb.demo.client-selects-policies`;
  access contract now checks allowed actions too (own cancel, own list, admin list); `IllegalArgumentException` no longer
  maps to a 400 echoing its message (known cases are `ApiException.badRequest`); limiter matches the servlet path; only a
  bearer token can open a session.
- Deviation from the plan: episode 10's sessions are hand-written (`MemorySessions`, `JdbcSessions`) instead of
  `spring-session-jdbc`, so the per-request choice and the lookup are visible on screen.

# key-technologies/vector-databases: build plan

Status: **approved 2026-12-10** with the recommended answers: pgvector **1.0.0** (`pgvector/pgvector:1.0.0-pg18`),
Qdrant episode 10 included (`qdrant/qdrant:v1.20.3`), real in-process MiniLM embeddings for the catalog episodes
(1, 2, 6, 8) and a seeded synthetic 100k x 384 set for the index episodes.
Lesson: Hello Interview "Vector Databases" (public page; summarised in the session, not copied).

- [x] Skeleton: settings, build, compose (ewsb-vector-databases: 5452, 6333, 6334), Testcontainers, embeddings
- [x] Ep 1 search: keyword ❌ / semantic
- [x] Ep 2 ann: exact ❌ (cost) / hnsw   (swapped with 3: the index exists before the episode on bypassing it)
- [x] Ep 3 query shape: similarity-desc ❌ / l2-distance ❌ (was "opclass-mismatch") / distance-asc
- [x] Ep 4 ivf: ivf-early ❌ / ivf
- [x] Ep 5 filter: hnsw-only ❌ / filter-index
- [x] Ep 6 hybrid: semantic ❌ (episode 1's bean, no duplicate `vector-only`) / hybrid-rrf
- [x] Ep 7 writes: ivf-in-place ❌ / hot-cold
- [x] Ep 8 models: in-place ❌ / versioned
- [x] Ep 9 quantize: binary-only ❌ / binary-rerank; 9b dedup: threshold-in-where ❌ / materialized-cte
- [x] Ep 10 qdrant: qdrant-unindexed-filter ❌ / qdrant-payload-index (❌ is cost, payload_io_read: Qdrant stays correct without the index)
- [x] Verify: build, knownBroken, compose config, bootRun smoke
- [x] Docs: module README, root README, CLAUDE.md, k6

## Review (2026-12-10)

- All episodes built (1-10 + 9b). Module: 30 passing tests; `knownBroken` fails in exactly Keyword, Exact,
  SimilarityDesc, L2Distance, IvfEarly, HnswOnly, SemanticOnly, IvfInPlace, InPlace, BinaryOnly, ThresholdInWhere,
  QdrantUnindexedFilter, each for its episode's reason. Whole-repo `./gradlew build` green.
- Spikes changed the plan: synthetic data needed low intrinsic dimension (16 directions per cluster) for realistic
  HNSW/quantization behaviour; HNSW needed `ef_construction = 128` (default stranded ~5% of queries); Qdrant filters
  correctly without a payload index, so episode 10's ❌ is the cost it reports (`payload_io_read`, 3.3 MB/query).
- Bug found and fixed: recall truth came back through HNSW via a cached generic plan (0.755 vs true 0.09);
  `RecallTest` reproduces it.
- Page caps raised from 5% to 10% of the table after one HNSW build read 1,215 pages (parallel builds vary 680-1,215);
  every ❌ still reads 20,000-44,000.
- Independent review: no correctness bugs; README wording on ef_construction and sub-ms differences fixed; HotCold
  plan assertion added.
- bootRun smoke on compose project `ewsb-vector-databases` (5452, 6333, 6334); k6 results in the module README.

# key-technologies/change-data-capture: build plan

Status: **approved 2026-12-10** (Kafka Connect + Debezium, own compose project, episode "WAL retention" dropped).
Lesson: Hello Interview "Change Data Capture" (read signed in; summarised in the session, not copied).

Spike (2026-12-10, module compose): `quay.io/debezium/connect:3.7.1.Final` (Kafka 4.3.1 inside) streams
`pgoutput` changes to `apache/kafka:4.4.0`; `GET /connectors/x/offsets` gives `lsn`; the bundled JDBC sink
(`collection.name.format=${source.table}`, upsert, `delete.enabled`) copies into a second Postgres; incremental
snapshots work with `signal.data.collection=public.debezium_signal` (schema.table, not db.schema.table).

- [x] Skeleton: settings, build, compose (ewsb-change-data-capture: 5450, 5451, 9096, 8083, 9201, 6383), Testcontainers
- [x] Ep 1 dual-write ❌ (IndexSyncContract)
- [x] Ep 2 poll-updated-at ❌ (deletes, late commit)
- [x] Ep 3 cdc ✅ (+ external version, connector pause/resume, rebuild by incremental snapshot)
- [x] Ep 4 warehouse: batch-copy ❌ / cdc-history
- [x] Ep 5 migration: copy-then-stream ❌ / stream-first (Debezium source + JDBC sink)
- [x] Ep 6 shipping email: row-trigger ❌ / row-dedup ❌ / outbox
- [x] Ep 7 profile cache: cdc-invalidate ❌ / write-invalidate / ttl (trade-off)
- [x] Ep 8 reservation expiry: cdc-timer ❌ / durable-job
- [x] Verify: build, knownBroken (8 classes: row-dedup is broken on purpose too), bootRun smoke
- [x] Docs: module README, root README, CLAUDE.md, k6

## Review (2026-12-10)

- All 8 episodes built as planned. Module: 19 passing tests; `knownBroken` fails in exactly DualWrite, PollUpdatedAt,
  BatchCopy, CopyThenStream, RowTrigger, RowDedup, CdcInvalidate, CdcTimer, each for its episode's reason.
- Whole-repo `./gradlew build` green (other modules' tests from the build cache: their inputs are unchanged).
- bootRun smoke: one request per strategy family against compose project `ewsb-change-data-capture`.
- k6: dual-write p50 13 ms, poll (1 s) p50 616 ms, cdc p50 547 ms with Debezium's default `poll.interval.ms`
  (500), 86 ms with 50 (now set in `ShopConnector`).
- Deviations: none in scope. Findings worth keeping are in the module README ("Things worth knowing").

---

# multi-step-processes: follow-ups plan

Status: **approved as recommended** (loyalty scenario, embedded Debezium episode, one k6 pass at the end).
Spikes S1–S3 are done (see below). Episodes 9, 10 and 11 are built and the k6 pass is done. Remaining: the change-data-capture module (separate `/pattern-module` run).

The order is deliberate:
1. Three cheap spikes first, to retire the risky unknowns.
2. Then episodes 9–11, built one at a time, because they all touch the same module's
   build file, migrations, test config and README.
3. Then a single k6 measurement pass covering every strategy.

---

## 0. Spikes (throwaway, scratch dir; can run in parallel as subagents)

Each answers yes/no and records versions. No repo changes.

- [x] **S1 Temporal limits.** Does `temporalio/temporal:1.10.1 server start-dev
      --dynamic-config-value limit.historyCount.error=300` (plus `.warn`,
      `.suggestContinueAsNew`) take effect? Check that a looping workflow is
      `TERMINATED` with "history count exceeds limit", and that
      `Workflow.getInfo().isContinueAsNewSuggested()` turns true at about 100 events.
- [x] **S2 DBOS.** Does `dev.dbos:transact:1.4.0` run on Boot 4.1.2 + Java 25 +
      Postgres 18 with programmatic wiring (`DBOSConfig` → `new DBOS(config)` →
      `registerProxy` → `launch`)? Also check:
      - two `DBOS` instances in one JVM;
      - `shutdown()` then a fresh instance with the same executor id resumes a workflow
        blocked in `recv`;
      - `recoverWorkflows(List.of("dead-executor"))` from a second instance;
      - an unpatched code change: is the workflow stuck (app-version hash) or does it
        throw `DBOSUnexpectedStepException`?
- [x] **S3 Debezium embedded.** Does `debezium-embedded` +
      `debezium-connector-postgres` 3.7.1.Final run on Java 25 when Boot 4.1 pins
      Kafka/connect-runtime to 4.2.2? Test against Postgres 18 with `wal_level=logical`,
      `plugin.name=pgoutput`, the Outbox Event Router SMT and `JdbcOffsetBackingStore`.
      Measure engine startup time.

### Spike results (2026-12-06; throwaway projects under the session scratchpad, no repo changes)

**S1 Temporal: GO.**
- These flags work on `temporalio/temporal:1.10.1`: `server start-dev --ip 0.0.0.0 --headless --dynamic-config-value limit.historyCount.error=300 --dynamic-config-value limit.historyCount.warn=150 --dynamic-config-value limit.historyCount.suggestContinueAsNew=100`.
- A workflow that loops forever is `TERMINATED` between 297 and 348 events. The reason is `Workflow history count exceeds limit.`, and later signals are rejected with `INVALID_ARGUMENT`. So assert the TERMINATED status and the reason, not an exact event count.
- `isContinueAsNewSuggested()` turns true at 100–107 events.
- **Handlers must only queue signals; the main loop calls the activity.** Then each run waits until every handler has finished and continues as new with the queue in its state. Result: 100 of 100 signals counted, sum exact, 8 runs, at most 109 events per run.
- If the handlers call the activity themselves, a burst of signals still gets the workflow terminated (about 300 events, 39 signals rejected). That is worth one line in the README.
- Use `@WorkflowInit` so handlers see the carried state before `run()`.
- Timing: container start 2.5 s; each test takes 1–8 s.

**S2 DBOS 1.4.0: GO with caveats.** All 12 spike tests pass on Boot 4.1.2 BOM, Java 25 and Postgres 18 with programmatic wiring.
- Confirmed API: `DBOSConfig.defaults(..).withDataSource/withExecutorId/withAppVersion/withEnablePatching`, `new DBOS(cfg)`, `registerProxy`, `launch`/`shutdown`, `startWorkflow(.., new StartWorkflowOptions(id))`, and `send`/`recv(topic, Duration)`/`sleep`/`patch` as instance methods. `@WorkflowClassName` keeps the class name stable across versions.
- **There is no public `recoverWorkflows`.** Use `dbos.resumeWorkflow(id)`. `send` from instance B to a workflow running on A works (31 ms).
- **Restart:** a new instance with the same executor id resumes the workflow with no duplicate steps. The `recv` deadline survives the restart: it times out from the original start.
- **Versioning:**
  - With the default version (a bytecode hash), a code change leaves in-flight workflows stuck PENDING, silently.
  - With a pinned version and no patch, the workflow fails with `DBOSUnexpectedStepException` and ends in ERROR status. This one is clearer on camera.
  - With patching on, old workflows take the old path and new ones the new path.
- **Retries:** steps default to `maxAttempts=1`, and the backoff has no ceiling. Use `StepOptions.withMaxAttempts(...)` with `withBackoffRate(1.0)`, or a retry loop using `dbos.sleep`.
- **Shared pool:** pass Spring's pool with `withDataSource`; DBOS leaves it open on shutdown. Waiting in `recv` uses a virtual thread, plus a few platform threads per instance.
- **Version bumps across the whole module:** Jackson 3 goes 3.1.7→3.2.3, Hikari 7.0.2→7.1.0, kotlin-stdlib 2.3→2.4. Run the full module test suite after adding it.

**S3 Debezium 3.7.1 embedded: GO with caveats.**
- Runs on Java 25.
- **Kafka version:** `platform()` lets Debezium raise every Kafka jar to 4.3.1, and forcing 4.2.2 also passes. **Plan: force `org.apache.kafka:*` to 4.2.2**, so Spring Kafka stays on Boot's tested version.
- **Dependencies:** `debezium-api`, `-embedded`, `-connector-postgres` and `-storage-jdbc`, plus **`debezium-storage-common` declared explicitly** (otherwise `NoClassDefFoundError`).
- **Record format:** use `DebeziumEngine.create(KeyValueHeaderChangeEventFormat.of(SimpleString.class, Json.class, SimpleString.class))` to get a raw key and the headers (`id`, `eventType`). A plain `Json.class` gives a quoted key and no headers.
- **Working properties:** `plugin.name=pgoutput`, `publication.autocreate.mode=filtered`, `table.include.list=public.cdc_outbox`, `snapshot.mode=no_data`, `tombstones.on.delete=false`, `transforms.outbox.route.topic.replacement=order-events` (a literal topic name works), `table.fields.additional.placement=type:header:eventType`, `table.expand.json.payload=true`, and `JdbcOffsetBackingStore` (offset table auto-created).
- **Results:**
  - First record about 0.9 s after the engine starts. Insert to Kafka about 430 ms warm.
  - 100 delete-after-insert transactions: all 100 delivered, in order per key; deletes ignored.
  - A clean restart mid-stream: 0 lost, 0 duplicates with the JDBC store (1 duplicate with the in-memory store).
- **Watch out for:**
  - An inactive slot holds WAL (about 1.7 MB per 2,000 transactions). Add `heartbeat.action.query`, set `max_slot_wal_keep_size` in compose, and drop the slot on teardown.
  - **Only one engine per `topic.prefix` per JVM.** A second one hits a JMX name clash and stalls for 60 s. The engine must close with the Spring context.

If a spike fails, fall back as follows and come back with options before building
that episode:
- S2: DBOS via its Spring Boot starter.
- S3: Kafka Connect container (`quay.io/debezium/connect:3.7.1.Final`).

---

## 1. Episode 9: workflow history size and Continue-As-New (Temporal) ✅ done 2026-12-06

**Gap it closes:** a workflow that lives for months collects an unbounded history.
The server warns, then terminates it.

**Scenario (recommended):** a per-customer `LoyaltyWorkflow` (`loyalty-{customerId}`):
- Every completed order sends it `orderCompleted(orderId, amountCents)`.
- It awards points through an idempotent activity.
- It upgrades tiers.
- Points expire on a durable timer.

The alternative, a per-warehouse pick-wave workflow, is listed under the questions.

- [x] V2 migration: add `orders.customer_id` (default `'guest'`) and a
      `loyalty_accounts` table (balance, tier, written by the activity, for assertions).
- [x] `loyalty-unbounded` ❌: an endless `while (true)` loop handling signals.
- [x] `loyalty`: handlers only queue signals. When `isContinueAsNewSuggested()`,
      it does `Workflow.await(Workflow::isEveryHandlerFinished)`, then
      `Workflow.continueAsNew(new LoyaltyState(balance, tier, pending))`.
- [x] The order workflow ends by calling an activity that does `signalWithStart` on
      the customer's loyalty workflow.
- [x] Test infra: a **second, dedicated** Temporal dev-server container with lowered
      limits (error 300 / warn 150 / suggest 100), so the order tests are untouched.
- [x] `LoyaltyContractTest`:
  - 100 concurrent `orderCompleted` signals;
  - balance in `loyalty_accounts` = sum of all orders;
  - no signal lost or double-counted;
  - the workflow is still running;
  - more than one run id;
  - every run's history under the limit.

  The known-broken subclass ends `TERMINATED`.
- [x] A time-skipping test using `TestWorkflowEnvironment`: points expire after
      365 days. (The in-process server never terminates on history size, so the limit
      test needs the container.)

## 2. Episode 10: durable execution on Postgres only (DBOS) ✅ done 2026-12-06

**Gap it closes:** Temporal is another distributed system to operate. DBOS stores
the same checkpoints in the Postgres we already run.

- [x] `dbos` strategy: `@Workflow` with `@Step` (or `runStep`), reusing episode 3's
      idempotent steps.
  - Start with `startWorkflow(…, new StartWorkflowOptions("order-" + id))`.
  - The pick is `recv("picked", deadline)`; the controller calls
    `send(workflowId, …, "picked")`.
  - Compensation is a hand-written undo list (no Saga helper).
  - Retries need an explicit `maxAttempts` (the default is 1).
- [x] Wiring: programmatic `DBOS` bean plus `SmartLifecycle`, like `TemporalWorkers`.
      Not the starter, if S2 passes. DBOS keeps its own `dbos` schema, out of Flyway's.
- [x] The existing Crash, ExactlyOnce, Compensation and ExternalEvent contracts run
      unchanged on `dbos`. Instance B in the external-event test needs
      `recoverWorkflows` or the same executor id; decide this from S2's result.
- [x] `DbosRestartTest`: shut DBOS down mid-`recv`, launch a new instance, and the
      pick still completes the order with one charge.
- [x] Versioning, mirroring episode 8:
  - `dbos-unpatched` ❌: the fraud check is inserted unconditionally, so an
    in-flight order is stuck or throws `DBOSUnexpectedStepException`.
  - `dbos`: `dbos.patch("fraud-check")` with `enable-patching` on from day one.
- [x] README comparison table, `saga` vs `temporal` vs `dbos`:
  - infrastructure;
  - recovery model (history replay vs checkpointed step outputs);
  - who resumes a dead instance's work;
  - cost of waiting (DBOS holds a virtual thread per waiting workflow; Temporal
    holds nothing);
  - versioning;
  - testing (no time skipping in DBOS).

## 3. Episode 11: the outbox without a poller (Debezium, embedded) ✅ done 2026-12-06

**Gap it closes:** `OutboxRelay` polls every 100 ms, writes `published_at` for every
event, and adds up to one poll interval of latency per hop. CDC reads the WAL instead.

- [x] Postgres `wal_level=logical`:
  - in `compose.yaml` (`command: ["postgres","-c","wal_level=logical"]`), which
    affects all modules but is harmless;
  - in this module's Testcontainers (`withCommand("postgres","-c","fsync=off","-c","wal_level=logical")`).
- [x] V3 migration: a separate `cdc_outbox` table (`id` uuid, `aggregatetype`,
      `aggregateid`, `type`, `payload` jsonb), so the polling relay and CDC never
      publish the same rows. Rows are deleted after insert in the same transaction;
      the SMT still sees the INSERT.
- [x] `choreography-cdc` strategy: same workers, and a publisher that writes to
      `cdc_outbox`. An embedded `DebeziumEngine` runs the Outbox Event Router and
      writes to `order-events` through `OrderEvents`, with offsets in Postgres.
- [x] The Crash, ExactlyOnce and Compensation contracts run on `choreography-cdc`.
      One more test: restart the engine mid-stream; duplicates are absorbed by the
      inbox and no event is lost.
- [x] README: replication slot and WAL retention (an abandoned slot keeps WAL on
      disk), and at-least-once delivery after a restart.
- [ ] The full **change-data-capture module** (Kafka Connect container, snapshots,
      slot growth, connector restarts) stays a separate `/pattern-module` run. This
      episode is its teaser.

## 4. Measurements (k6), after episodes 9–11 ✅ done 2026-12-07

Setup: Apple M1 Pro (10 cores, 32 GB), Docker Desktop with 10 CPUs and 8 GB, k6 v2.4.0,
`bootRun` against compose.

- [x] Small fix: `place-orders.js` counts any final status other than COMPLETED
      separately (FAILED / COMPENSATED), not as "unfinished".
- [x] For each of `naive`, `idempotent`, `saga`, `choreography`, `choreography-cdc`,
      `temporal` and `dbos`: run 1,000 orders at 50 VUs, three runs each, and record
      the median of:
  - place p99;
  - completion p50/p99;
  - completed orders per second.
- [x] Chaos run per strategy:
  - 5,000 orders;
  - `kill -9` the app JVM about halfway through (not Ctrl-C, which shuts down cleanly);
  - restart `bootRun`;
  - let k6 finish;
  - record `GET /audit`: double charges, charged but unfulfilled, duplicate emails,
    unfinished.

  Expect `naive` to show unfinished, charged orders and the others to show zeros.
  Verify that rather than assume it.
- [x] Fill the README results table, noting hardware, versions and the date, and
      update `CLAUDE.md` "Current state".

---

## Verification (each episode)

- [ ] `./gradlew :engineering-patterns:multi-step-processes:test` is green.
- [ ] `knownBroken` lists exactly the planned classes. That is 6 today, +1 after ep 9
      (`LoyaltyUnboundedTest`) and +1 after ep 10 (`DbosUnpatched…`).
- [ ] `./gradlew build` for the whole repo, plus a code-review subagent pass.
- [ ] A `bootRun` smoke test per new strategy.

## Questions before building

1. Episode 9 scenario: **loyalty account** (recommended; needs `customer_id` on
   orders) or a **warehouse pick wave**? The pick wave needs no schema change and
   would send `picked()` to the order workflows itself.
2. Episode 11: an embedded-Debezium episode here (recommended), or skip it and go
   straight to the change-data-capture module with Kafka Connect?
3. k6: one pass at the end (recommended), or a baseline for today's strategies now?

## Review

### Episode 9 (2026-12-06)
- **Tests:** `./gradlew build` is green for the whole repo. Multi-step-processes `knownBroken` fails in exactly
  7 classes (`UnboundedLoyaltyWorkflowTest` is new); the other modules are unchanged.
- **Unbounded workflow:** terminated after about 300 events with about 1,250 of 5,050 points credited. Every
  signal was accepted, then lost when the server terminated the run.
- **Continue-As-New version:** 100 of 100 orders credited, several runs, every run under the limit.
- **Order workflow:** `creditLoyalty` is behind `getVersion("loyalty")`. A replay of a *completed* episode-7
  history was added to the replay contract; it covers that change point.
- **Code review:** found no high-confidence defects. Acted on four lower-confidence notes:
  - a race in `TemporalLoyaltyTest`;
  - guest orders no longer credit loyalty;
  - `customerId` is validated (1–64 characters from `[A-Za-z0-9_-]`);
  - the visibility lag and failure-message robustness in `LoyaltyContractTest`.
- **Bug found by the smoke test, from episode 1:** Jackson 3 rejects a missing primitive `boolean`
  (`FAIL_ON_NULL_FOR_PRIMITIVES`), so `pickRequired` was silently mandatory. It is now a `Boolean` that
  defaults to false, covered by `OrderRequestJsonTest`.
- **`bootRun` smoke test:** temporal orders for "ada" (€600 + €500) gave 1,100 points and SILVER. A bad
  `customerId` returns 400. `/audit` is clean.

### Episode 10 (2026-12-06)
- **Tests:** the four shared contracts (Crash, ExactlyOnce, Compensation, ExternalEvent) and `DbosRestartTest`
  passed on `dbos` on the first run.
- **Versioning:** `DbosVersioningContractTest` uses plain DBOS instances on their own Postgres, no Spring.
  - The patched version finishes an in-flight order on the old path, running only `sendConfirmation` and `finish`.
  - The unpatched version fails with `DBOSUnexpectedStepException` ("step 1, function screenForFraud was
    attempted but reserve was executed").
- **Builds:** `./gradlew build` is green. `knownBroken` fails in exactly 8 multi-step classes; the other modules
  are unchanged. All Jackson 3 modules move to 3.2.3 together (via `jackson-bom`).
- **Code review:** found nothing at 80% confidence or above. Acted on:
  - `DbosRuntime` phase: it now starts before the web server and stops after it;
  - the versioning test waits for DBOS to *save* the step, not just run it;
  - `DbosCrashTest`'s javadoc;
  - the comment on the executor id in `application.yaml`.

  Accepted as is: the 4 s pick deadline in the restart tests (they finish well inside it), and catching
  `RuntimeException` broadly while undoing.
- **`bootRun` smoke test:** a plain `dbos` order completed. A pick-required order survived `kill -9` and a
  restart; the pick then completed it with 1 charge, reservation, label and email.
- **For the k6 chaos run:** after a `kill -9`, the restarted app's Kafka consumers wait for the dead members'
  session timeout, so a graceful stop soon afterwards hangs about 30 s (the Spring lifecycle timeout). A
  clean start and stop takes 2 s. This is expected, not a bug.

### Episode 11 (2026-12-06)
- **Contracts:** `choreography-cdc` passed the Crash, ExactlyOnce and Compensation contracts on the first run.
  `CdcRelayRestartTest` restarts the relay 3 times while 30 orders arrive: all fulfilled once, and the relay
  is still streaming. Tests use a 1 s heartbeat, and there were no Debezium warnings.
- **Builds:** `./gradlew build` is green. `knownBroken` is unchanged at 8 multi-step classes (this episode adds
  no known-broken class: the gap it closes is polling cost and latency, which k6 will measure). Every Kafka jar
  resolves to 4.2.2.
- **Code review, important findings (both fixed test-first with `CdcRelayStartupTest`):**
  - a relay that couldn't stream hung startup for 60 s with a generic message, and could die later unnoticed;
  - a failed start left half-set state.

  Now:
  - startup fails within seconds with Postgres's reason;
  - a relay that dies after starting logs an ERROR and reports not running;
  - `stop()` waits for the engine thread;
  - payloads are parsed outside the retry loop.
- **Restart test strengthened** to 3 restarts with orders trickling in. A check that passed trivially
  (`cdc_outbox` empty) was removed.
- **Smoke test** (`bootTestRun`, not compose): a cdc order completed, an out-of-stock cdc order was compensated,
  `/audit` was clean.
- **Your compose Postgres:** it is still running with `wal_level=replica`. `bootRun` needs it recreated:
  `docker compose up -d --force-recreate postgres`. It has no volume, so this wipes its data. Left for you to do.

### k6 pass (2026-12-06/07)
- **Harness:** `place-orders.js` (rewritten), `measure.sh`, `summarise.py` and `chaos.sh` are in
  `load-tests/multi-step-processes/`; raw JSON goes to `results/`, which the root `.gitignore` excludes (`load-tests/**/results/`). `/audit?sku=` reports
  one run, and a new `unfinishedButCharged` column counts orders charged but never finished.
- **Script bug caught in a dry run:** a SKU made in k6's init code differs per VU, so most orders went out
  of stock. It is now made in `setup()`.
- **Kafka broker:** the first `choreography` runs stalled because the compose broker (`apache/kafka:4.1.0`)
  hit KAFKA-19888 (group coordinator wedged after a clock step). Compose and Testcontainers moved to
  `apache/kafka:4.2.2`; the module suite is green on it (119 tests).
- **Debezium tuning:** `poll.interval.ms` defaults to 500 ms, which made CDC slower than polling
  (2.6 s against 1.1 s one at a time). With 50 ms it came out ahead (0.36 s; 23 against 16 orders/s under
  load). The 500 ms runs are kept.
- **Chaos (kill -9 halfway):** only `naive` lost orders: 41 unfinished, 35 of them charged. Every other
  strategy finished every saved order, with no double charges or duplicate emails.
- **Not rerun:** the whole-repo `./gradlew build` after the 50 ms change. The CDC tests were rerun
  (green); other modules are untouched.


---

# scaling-writes (2026-12-07)

Status: **approved as recommended** (shards = databases on one server, resharding kept here,
Postgres only). Built episode by episode; known-broken failures checked by reading each assertion.

- [x] Skeleton: module, Testcontainers (fsync ON, autovacuum off, checkpoint_timeout=1h), Kafka
- [x] Ep 1-2 write cost: naive ❌ 450 B/event, 0% HOT; split 178 B, 100% HOT
- [x] Ep 3 burst: split ❌ 1,957/2,000 rejected (4-conn pool); queued 0
- [x] Ep 4 batching: queued ❌ 1,000 row writes; batch-memory 20 but ❌ crash loses 500/500; batch-log 36, survives crash before and after commit (after-commit test proven to bite: 650/500 with dedupe removed)
- [x] Ep 5 overload: batch-log ❌ backlog 4,225; shed 645
- [x] Ep 6 placement: by-country ❌ 1.62x; by-post ❌ 200 shard reads/50; by-user passes
- [x] Ep 7 reshard: modulo ❌ 2,768 missed reads; slot-migration 0
- [x] Ep 8 hot key: batch-log ❌ 91.8% on one partition; hot-split 13.8% (deviation: plan said `shed` ❌; `batch-log` isolates the hot-key problem from admission control)
- [x] Ep 9 live: live-flat ❌ 20,000 root messages; live-hierarchical 3
- [x] k6 scripts + measure.sh (not run yet)
- [x] Verify: full `./gradlew build` green; `./gradlew knownBroken` fails in exactly 28 classes repo-wide
      (18 existing + 10 new); bootRun smoke test of every endpoint family; short k6 + measure.sh run
- [x] Code review fixes: likes on unknown posts parked in `unknown_post_events` (was: acknowledged then
      dropped); RootMerger republishes current totals on redelivery; throttle clock init; write-cost
      sanity check on stats arrival; module moved to schema `scaling_writes` for bootRun next to other modules
- [x] Ep 4b async-commit (side session): split keeps all, async-commit ❌ keeps 1 of 1,001 acknowledged likes after SIGKILL; 0 vs ~320 WAL fsyncs per 1,000 likes. Re-verified here: test green, knownBroken = 11 classes
- [x] k6 results (2026-12-07): steady/burst/overload/hot-post in the module README. The first overload run exposed
      a DrainThrottle bug (booked sleeps survived `off()`, stalling the next run); fixed, rerun clean
- [x] Ep 9b live-exactly-once: Kafka transactions; hierarchical ❌ double-counts the redelivered window (382/200)
- [x] Stale offsets after a recreated topic: `RecreatedTopicTest` failed first (203 of 250 counted), fixed by storing
      the topic id with each offset row (V7) and forgetting other incarnations on assignment; existing rows adopt the id
      (checked on the compose DB: no replay)
- [ ] Follow-ups: late viewers get current totals on join; Cassandra/Scylla comparison in key-technologies/

---

# key-technologies/kafka (2026-12-09)

Plan agreed in chat (tech-module skill): 9 episodes, parcel-tracking scenario, compose project `ewsb-kafka`
(3 KRaft nodes on 19092-19094, Postgres on 5443), Toxiproxy approved for episode 5.

- [x] Skeleton: module, compose, `KafkaCluster` (3 `KafkaContainer`s in one quorum)
- [x] Ep 1 keys · Ep 2 groups · Ep 3 commit timing · Ep 4 acks · Ep 5 producer retries (Toxiproxy)
- [x] Ep 6 batching · Ep 7 poison (retry topics + DLT) · Ep 8 share groups · Ep 9 compacted rebuild
- [x] Verify: whole-repo build, module knownBroken (11 classes), bootRun smoke, k6 measured
- [x] Docs: module README, root README, CLAUDE.md
- [x] Ep 10 (follow-up, asked 2026-12-09): exactly-once with Kafka transactions + zombie fencing

## Review

- Deviation: episode 4 was planned with Kafka's replication throttle; it cannot hold back in-sync followers
  (`ReplicaManager.shouldLeaderThrottle`), so it uses `docker pause` on the followers (the planned fallback),
  still with three combined nodes.
- Found while building: producing to a just-created topic wedged the idempotent producer
  (`OUT_OF_ORDER_SEQUENCE_NUMBER` until delivery timeout) → `Topics.create` waits for a full ISR and for every
  leader to answer ListOffsets; a code review merged three test contexts (three clusters) into one; a listener
  auto-created `parcel-scans` with 1 partition → auto-creation off, topics declared as beans; a paused node in
  the bootstrap list hung new clients → `KafkaCluster.bootstrapServers()` skips paused nodes; `acks-1` sometimes
  lost nothing because a fetch parked at the leader delivered the records into the paused follower's socket
  buffer → the test waits out `replica.fetch.wait.max.ms` after pausing (5/5 runs then lost 100 of 100).

---

# key-technologies/cassandra (2026-12-11)

Plan agreed in chat (tech-module skill): 9 episodes + 8b, chat (Discord) and tickets (Ticketmaster) scenarios,
compose project `ewsb-cassandra` (three `cassandra:5.0.9` nodes, all seeds, CQL on 9043-9045, racks r1/r1/r2),
plain `CqlSession`, ~3.5 GB Docker memory approved. Branch `key-technologies/cassandra`.

- [x] Skeleton: module, compose (prove the parallel all-seed start), `CassandraCluster` test support with an
      `AddressTranslator`, `@CassandraIntegrationTest`, `Trace`
- [x] Ep 1 keys: `timestamp-key` ❌ / `timeuuid-key`
- [x] Ep 2 query-first: `allow-filtering` ❌ / `sai` / `by-author`
- [x] Ep 3 placement: `simple-strategy` ❌ / `network-topology`
- [x] Ep 4 consistency: `one` ❌ / `quorum`
- [x] Ep 5 hints + read repair: `read-one` ❌ / `read-quorum`
- [x] Ep 6 LWT: `read-then-write` ❌ / `lwt`
- [x] Ep 7 tombstones: `delete-and-scan` ❌ / `cursor`
- [x] Ep 8 Ticketmaster: `event-partition` ❌ / `section-summary`
- [x] Ep 8b batches: `unlogged-batch` ❌ / `token-aware`
- [x] Ep 9 Discord capstone: `channel-partition` ❌ / `channel-bucket`
- [x] Verify: whole-repo build, knownBroken (exactly the 10 ❌ classes), compose config, bootRun smoke
- [x] k6 + measure.sh sweeps
- [x] Docs: module README (fidelity table), root README, CLAUDE.md

## Review

- Verified: `./gradlew build` green (whole repo); `./gradlew knownBroken` fails in 204 classes repo-wide, none passes;
  cassandra exactly the ten planned (`check-known-broken.py` agrees); `compose config` valid; bootRun started
  project `ewsb-cassandra` and every strategy family answered over HTTP; k6 sweeps in the module README.
- Deviations: tokens are given (`initial_token`, interleaved), because three seeds starting at once chose clashing
  tokens in about one start in six. The driver is pinned to protocol V4: under V5, Cassandra 5.0 appends a contention
  count to CAS write timeouts that native-protocol 1.5.2 doesn't read, and the next frame is misread. `token-aware`
  (8b) batches per partition, as the plan said, after a first version with one insert per row measured slower than
  the ❌ cross-partition batches.
- Found while building: speculative retry (`99p`) makes summed trace counts vary, so contracts count per replica;
  `pending_hints` doesn't list the hint file being written (tests read the `hints` directory); a SERIAL read times out
  as a CAS write in its prepare phase, and a commit-phase LWT timeout is `SIMPLE` under V5, so `lwt` settles any
  timeout with a SERIAL read; at ONE/ONE about 1% of read-your-writes were stale with every node up (k6).
- Code review (feature-dev:code-reviewer): one real bug (the commit-phase timeout above), fixed; README wording on
  episode 2's 800 rows and the 48 ranges clarified; same-millisecond timeuuid tie-break fixed.


# Article series for every finished module (module-article skill)

Started 2026-12-15 on branch `articles/module-series` (off main). One writer subagent per module; the coordinator
session approves outlines. Phase 1 (tests + outline) runs at most 4 modules at a time, at most one heavy-container module.
Done already: engineering-patterns/contention (posts 1–3 drafted, 4–5 not yet). No code yet, skipped: core-concepts
caching/partitioning/sharding, key-technologies/zookeeper.

- [x] core-concepts/api-design (6 posts, 2,251–2,814 words)
- [x] core-concepts/consistent-hashing (4 posts, 2,061–2,532 words)
- [x] core-concepts/data-modeling (4 posts, 2,111–2,506 words)
- [x] engineering-patterns/blob-storage (3 posts, 2,625–2,948 words)
- [x] engineering-patterns/long-running-tasks (4 posts, 2,484–2,813 words)
- [x] engineering-patterns/multi-step-processes (5 posts, 2,222–2,747 words)
- [x] engineering-patterns/real-time-updates (5 posts, 2,220–2,584 words)
- [x] engineering-patterns/scaling-reads (3 posts, 2,298–2,855 words)
- [x] engineering-patterns/scaling-writes (5 posts, 2,337–2,875 words)
- [x] key-technologies/api-gateway (5 posts, 2,121–2,828 words)
- [x] key-technologies/cassandra (5 posts, 2,111–2,433 words)
- [x] key-technologies/change-data-capture (4 posts, 2,211–2,747 words)
- [x] key-technologies/dynamodb (4 posts, 2,441–2,701 words)
- [x] key-technologies/elasticsearch (4 posts, 2,438–2,823 words)
- [x] key-technologies/flink (6 posts, ~2,100–2,330 words)
- [x] key-technologies/kafka (5 posts, 2,336–2,788 words)
- [x] key-technologies/postgres (6 posts, 2,319–2,844 words)
- [x] key-technologies/redis (5 posts, ~2,040–2,600 words)
- [x] key-technologies/temporal (4 posts, 2,088–2,460 words)
- [x] key-technologies/timescaledb (5 posts, 2,190–2,881 words)
- [x] key-technologies/vector-databases (5 posts, 2,380–2,533 words)

## Review (2026-12-15)

- 21 series written (97 posts + 21 `series.md`), all `status: draft`, 2,000–3,000 words of prose each, frontmatter
  consistent (series_total/part, module path, lesson credit). Each writer re-ran its module's `test` (green) and
  `knownBroken` (exactly the expected classes) before outlining; every outline was approved by the coordinator.
- `articles/` stays gitignored; nothing committed. Laptop hit a thermal-emergency sleep (~15 min, 02:27) while several
  heavy test suites ran at once; no result changed, two runs got slower.
- Module findings (README/test discrepancies, unmeasured gaps) were collected for the user, not fixed.

## Follow-ups agreed 2026-12-15 ("yes to all")

- [x] STYLE.md: Mermaid `;` rule (Format) and worst-case-next-to-mean (Numbers, item 1), feedback log entry
- [x] contention `series.md`: mirroring guard wording un-inverted
- [x] contention posts 4–5 (episodes 7–9), ~2,780 and ~2,770 words; Shopify hook corrected to their post (gap 8)
- [x] Module doc fixes (all 10 verified true; dynamodb and api-gateway needed different wording): change-data-capture (wrong scaling-reads reference), dynamodb (transaction WCU), timescaledb
      (avg-of-avgs error size, timestamp encoder), postgres (race-count ranges), scaling-writes ("fivefold"),
      vector-databases (ep 8 count), multi-step-processes (outbox interval, versions), api-gateway (hop-by-hop),
      long-running-tasks (Lua shebang wording), scaling-reads (table row, strategy-name notes); CLAUDE.md where repeated
      (README and CLAUDE.md only: the Java comment/Javadoc edits were reverted at the user's request)
