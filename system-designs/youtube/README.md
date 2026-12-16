# YouTube: upload, process, stream

A video platform in three Spring Boot services, built from Hello Interview's YouTube breakdown (see "Further reading"),
with every claim the build relies on checked against primary sources. People upload large videos; the system turns
each into an adaptive-bitrate ladder; viewers stream it from a CDN.

**Requirements.** Upload videos (tens of GB, resumable) and stream them with low latency, even on a slow or changing
network. Highly available (availability over consistency). Sized for about 1M uploads and 100M views a day: reads
outnumber writes by a hundred to one, and every read is a point lookup by video id.

**The shape of the answer.** The bytes never pass through the services. A client uploads straight to object storage on
presigned URLs, in parts. Storage announces the finished object; a Temporal workflow cuts it into 2 s chunks and
transcodes every chunk into every rung of the ladder in parallel (ffmpeg), then writes HLS playlists. Viewers fetch the
video's metadata, then stream segments from the edge (the CDN), switching rungs as their bandwidth changes.

## The services

```mermaid
flowchart LR
  C[client / player] -->|REST| GW[gateway :8800]
  GW --> VS[video-service]
  C -->|presigned PUT, in parts| S3[(object storage<br/>RustFS)]
  S3 -->|bucket event, at least once| R[storage-events relay] --> PS[processing-service]
  PS <-->|workflow, activities| T[(Temporal)]
  PS -->|ffmpeg: chunks and segments by key| S3
  PS -->|activity: status, published media| VS
  VS --> PG[(Postgres: videos)]
  VS --> RD[(Redis: metadata cache)]
  C -->|playlists and segments, token in the path| E[edge = CDN] --> S3
```

| Service | Owns (data) | Exposes | Calls (sync) / consumes (async) | Why it's separate |
|---|---|---|---|---|
| gateway | – | `/videos/**`, the demo page | video-service (1 s connect, 5 s read) | one entry point for clients; nothing internal is routed |
| video-service | database `videos` (videos, upload parts), Redis cache, bucket prefix `uploads/` | create, presigned upload URLs, part reports, resume, complete, `GET /videos/{id}` with playback URLs; `/internal/**` for processing | object storage (presign, ListParts, complete, abort: 2 s per attempt, 8 s per call) | the read path: 100M point lookups a day in milliseconds, which must not slow down when transcoding backs up |
| processing-service | its Temporal namespace (workflow state), bucket prefixes `work/` and `media/` | `POST /storage-events` | Temporal; object storage; video-service from activities (1 s connect, 2 s read, retried by Temporal: 10 attempts, backoff to 10 s) | CPU-bound and scaled by uploads, not views; needs ffmpeg; a backlog or a crash here never touches playback |

**Merged on purpose:** the workflow and the transcode workers run in one service, on one task queue. More instances
are more workers, and nothing else differs between them. **Not services:** the player is a client (the system tests'
`Player`, the demo page); the edge and the storage-events relay are infrastructure (nginx).

### Data ownership and copies

| Data | Owner | Copied to | How | Stale for |
|---|---|---|---|---|
| A video's row (title, status, upload id, parts) | video-service | – | – | – |
| The published media (paths, rungs, bandwidth, codecs) | processing-service writes it | the video's row in video-service | an activity's idempotent `PUT /internal/videos/{id}/media`, retried | until that activity succeeds; the video says PROCESSING until then |
| Viewers' playback positions | video-service | Redis (write-behind) → Postgres `watch_progress` | the latest per viewer and video, every flush (episode 9) | Postgres: one flush interval; a Redis loss loses that much |
| A hot video's row | video-service | Redis | cache-aside, deleted on every change (episode 7) | the race the eviction doesn't close: a reader that loaded the old row stores it after the delete; the 60 s TTL bounds it |
| Segments and playlists | object storage | the edge's cache | pull-through, keyed by object path | never for segments (written once); playlists are cached 60 s |

Storage is one bucket with an owner per prefix: `uploads/` (video-service hands out the URLs; the original is
kept), `work/` and `media/` (processing-service writes them; the workflow's last step deletes its `work/` files). Only `uploads/` raises events: if processing's own writes did, each would start
processing again (AWS warns about exactly that loop).

### Calls

- **Client → gateway → video-service:** sync HTTP; the client is waiting.
- **Client → storage:** presigned PUTs (one per part); the services never see the bytes.
- **Storage → processing-service:** a bucket event (webhook), delivered at least once; processing answers 2xx only
  once the video has a workflow, so a failure means storage tries again.
- **processing-service → video-service:** sync HTTP from activities, each with a timeout, retried by Temporal with
  backoff. Both calls are idempotent, so a retry is harmless. The internal API takes a shared token
  (`video.internal-token`): the gateway doesn't route it, but that alone wouldn't stop a caller on the network.
  Published media paths must be plain relative paths under the video's own `media/<id>/`.
- **Workers → storage:** by key. Nothing larger than a key goes through Temporal (episode 4b).

## Episodes

| # | Episode | Services | Options (❌ = broken on purpose) | System contract | Status | Deep treatment in |
|---|---|---|---|---|---|---|
| 1 | Baseline: upload → process → stream | all | defaults | A camcorder upload becomes a 3-rung HLS ladder; every rung plays through the edge; H.264 + AAC; forged or missing tokens refused | ✅ | – |
| 2 | Store formats, not the upload | processing | `processing.output` = `original` ❌ / `renditions` / `segments` / `abr` | Every device in a matrix (browser, TV, phone on 3G) finds a stream it plays, by ffprobe | ✅ | engineering-patterns/blob-storage |
| 3 | Stream in segments, switch bitrate | processing | `renditions` ❌, `segments` ❌, `abr` | The player model, on the real published sizes, over a network that drops to 500 kbit/s: starts within one piece, never stalls | ✅ | – |
| 4 | Processing as a DAG | processing | `processing.pipeline` = `single-job` ❌ / `dag` | Transcodes overlap; a worker killed mid-transcode costs at most its in-flight transcodes | ✅ | multi-step-processes, key-technologies/temporal |
| 4b | Pass keys, not bytes | processing | `processing.handoff` = `bytes` ❌ / `urls` | A 30 s video becomes READY and its workflow history stays under 256 KB | ✅ | key-technologies/temporal |
| 5 | Resumable uploads | video | `video.upload.mode` = `single-put` ❌ / `multipart` | Dropped at 75%, resumed by a new client with only the id: at most one part sent twice; an abandoned upload is aborted | ✅ | engineering-patterns/blob-storage |
| 6 | Duplicate upload events | processing | `processing.dedupe` = `random-id` ❌ / `video-id` ❌ / `video-id-once` | The event delivered twice more, during processing and after the run finished: one run, 18 transcodes | ✅ | system-designs/webhooks, multi-step-processes |
| 7 | Hot video metadata | video | `video.cache.mode` = `none` ❌ / `ttl` ❌ / `evict-on-update` | 1,000 views cost Postgres at most 2 reads; the first view after processing says READY | ✅ | engineering-patterns/scaling-reads |
| 8 | A CDN for segments | video (URLs), edge | `video.playback.mode` = `origin` ❌ / `cdn` | 20 viewers cost the origin one request per file | ✅ | system-designs/news-aggregator (its edge), engineering-patterns/scaling-reads |
| 9 | Resume where you left off | video | `video.progress.store` = `per-report` ❌ / `write-behind`; `video.progress.order` = `last-arrival` ❌ / `session-sequence` | 6,000 reports from 50 viewers: Postgres writes ≤ one per viewer per flush, the last positions kept; a late or reordered report never moves a viewer back, a seek back is kept | ✅ | engineering-patterns/scaling-writes, key-technologies/redis |

`./gradlew knownBroken` fails in exactly thirteen classes: OriginalOnly, WholeRenditions, SingleBitrate, SingleJob,
BytesHandoff, SinglePut, RandomWorkflowId, VideoIdReuse, NoCache, TtlCache, Origin, PerReport, LastArrival (all
`*Test`, in `system-tests`).

### What each episode shows

**1. Baseline.** `BaselineTest` uploads a 12 s "camcorder" file (MPEG-4 Part 2 and MP3 in AVI, made by ffmpeg from
its own test pattern) in parts, waits for READY, loads the multivariant playlist from the edge and fetches every
playlist and segment of every rung. The 360p segment ffprobe reads is H.264 Main with AAC, 360 pixels tall. A
forged token gets 403 from the edge, a path without one 404.

**2. What to store.** `original` ❌ publishes the upload as it is: no device in the matrix plays MPEG-4 Part 2 in AVI
("devices with no stream they can play: desktop browser, smart TV, phone on a 3G connection"). The three transcoding
outputs pass: each device finds an H.264 + AAC stream it takes, the phone the 144p rung (under its 600 kbit/s).

**3. How to stream.** The `Player` (system-tests) models a player on the real published sizes over a stated network,
in simulated time: 4 Mbit/s, then from 2 s in, 500 kbit/s (the top rung's peak is about 930 kbit/s, the lowest's
240). It picks a rung at the start and, only when there is a multivariant playlist, switches before each segment by
the throughput it measured on the last. `renditions` ❌ (whole MP4s, a progressive download) stalls 10 times, 11 s
frozen; `segments` ❌ (HLS per rung, no ladder manifest) 13 times, 20 s; `abr` steps 360p → 240p → 144p right after
the drop and never stalls. All three start within one 2 s piece. The source calls whole-file download the bad option
because playback waits for the whole file; a faststart MP4 plays as it downloads, so that isn't what fails here.
What fails is that no single stream survives a lasting drop below its bitrate: segments cut at the same points in
every rung, and a playlist that lists the rungs' bandwidths, are what let a player move.

**4. The DAG.** With 4 transcode slots, `single-job` ❌ never runs two of a video's transcodes at once ("the most
that ran at once: 1"). The crash test holds the 15th of 18 transcodes, stops the instance running it and starts
another: the DAG redid 1 transcode (19 for 18 tasks); single-job redid 15 (33), because Temporal knew only that its
one activity had started. The test's heartbeat timeout is 10 s; a held transcode doesn't heartbeat, so a shorter one
would retry it while its worker is alive.

**4b. The handoff.** With `bytes` ❌ each transcode returns its segment and packaging receives all 45 of a 30 s video:
Temporal refuses the command ("payloads with size that exceeded the error limit (size=8356909, limit=2097152,
path=commands[0].schedule_activity_task_command_attributes.input)") and retries the workflow task forever. The video
stays PROCESSING; the history has grown to 8.4 MB. With `urls` the same video's history is 85 KB.

**5. Resumable uploads.** An 18 MB upload, parts of 5 MiB (S3's minimum). The connection drops at 75%; a new client,
knowing only the video's id, asks where the upload stands and sends the rest. `single-put` ❌ sent 31.0 MB for the
17.7 MB file (1.75x: storage keeps nothing of an unfinished request); `multipart` 20.5 MB (1.16x). The second test
starts an upload, sends one part and walks away: the sweep aborts it (`abandon-after`, 15 s in the test) and
ListMultipartUploads no longer lists it. `UploadRacesTest` builds the races around the sweep with seams: a client
completes after the sweep read its upload as stale (the completion claims it first, UPLOADING → COMPLETING, and the
sweep's change is conditional on the row as it read it, so the completion wins); and an abort that fails is retried
(an ABANDONED row keeps its upload id until the abort succeeds).

**6. Duplicate events.** The test delivers the upload's event twice more, the way storage would after losing
processing-service's answer: while the first transcode is held, and after the run has finished. `random-id` ❌ started
three runs; `video-id` ❌ refused the first duplicate (one open run per id) and started a second run for the late one,
36 transcodes; `video-id-once` (reuse policy Allow Duplicate Failed Only) started one run, 18 transcodes. A completed
run's id can't start again while the namespace keeps it (its retention); a failed one can, so a redelivered event
retries it. video-service never moves a READY video back to PROCESSING, so a late run would cost CPU, not a wrong
status.

**7. Hot metadata.** `none` ❌: 1,000 views, 1,000 Postgres reads. `ttl` ❌ (60 s) caches a view during processing, and
the first view after processing finishes still says PROCESSING. `evict-on-update` deletes the entry after every
committed change: 0 reads for 1,000 views, READY at once.

**8. CDN.** Twenty viewers each get their own URLs and fetch the 22 files of a 12 s video. `origin` ❌: 440 requests
reach object storage. `cdn`: 22, though the viewers' URLs carried two different tokens: the edge checks the token
(nginx `secure_link`) and caches by object path. The token is in the path, not the query string, so the playlists'
relative URIs carry it to every segment.

**9. Resume where you left off.** One of the source's additional deep dives. A player starts a viewing (`POST
/me/progress/{id}/sessions`: where to resume, and a session number from a Postgres sequence) and reports its position
every few seconds (`PUT`, numbered within the viewing); the viewer is the `X-Viewer-Id` header, since this design has
no accounts. Fifty viewers send 120 reports each at once: `per-report` ❌ writes 6,000 Postgres rows; `write-behind`
(a Redis hash per viewer and video, a dirty set, a flush every 500 ms in the test that writes each dirty position
once) wrote 250 over 5 flushes, at most one per viewer per flush, and Postgres ends with every viewer's last position.
Its cost is stated, not hidden: what Redis held since the last flush is lost with Redis; the test deletes the keys
after a flush and the viewer still resumes at the flushed position. Short of losing Redis, nothing is lost:
`WriteBehindMechanicsTest` shows that a flusher killed mid-flush leaves its marks in an in-flight set the next flush
writes, and that a position gets a TTL only once Postgres has it (compose's Redis evicts with `volatile-lru`, so
only keys with a TTL: cache entries and flushed positions). Order: a phone reports to 50 s, the TV takes
over and reports to 120 s, then the phone's last report arrives late. `last-arrival` ❌ puts the viewer back at 55 s,
and lets report 5 overwrite report 6; `session-sequence` orders reports by (session, seq) in a Lua compare-and-set
(a row comparison in SQL for the per-report store), so a later viewing on any device wins. A seek back within a
viewing is kept: the latest position isn't the furthest. Sequences from two devices can't be compared, hence the
server-issued session (the plan said "client sequence").

## Contracts

| Contract | Asserts | Options |
|---|---|---|
| `ep01/BaselineTest` | READY, 3 rungs covering the video, H.264/AAC by ffprobe, edge token checks | defaults |
| `ep01/GatewayRoutesTest` | no spelling of `/videos/..` reaches `/internal/**` through the gateway; video-service refuses it without the token; published paths stay under the video | defaults |
| `ep02/PlayableFormatsContract` | every device finds a playable stream (ffprobe of what was published) | OriginalOnly ❌, Renditions, Segments, Abr |
| `ep03/StreamingContract` | startup ≤ playlists + one piece; zero stalls after the drop | WholeRenditions ❌, SingleBitrate ❌, AdaptiveBitrate |
| `ep04/PipelineContract` | peak transcodes ≥ 2; redone after a crash ≤ 4 (the slots) | SingleJob ❌, Dag |
| `ep04/DagWindowTest` | at most `max-pending-transcodes` scheduled at once (2 here, with 4 free slots); all 18 run | dag |
| `ep04b/HandoffContract` | READY; history < 256 KB (Temporal's DescribeWorkflowExecution) | BytesHandoff ❌, UrlHandoff |
| `ep05/ResumableUploadContract` | bytes sent ≤ size + one part; abandoned upload aborted in storage | SinglePut ❌, Multipart |
| `ep05/UploadRacesTest` | a completion after the sweep read the upload wins; a failed abort is retried | multipart |
| `ep06/DuplicateEventContract` | 18 transcodes and one run, whatever the duplicates | RandomWorkflowId ❌, VideoIdReuse ❌, VideoIdOnce |
| `ep07/MetadataCacheContract` | ≤ 2 reads per 1,000 views; READY at once | NoCache ❌, TtlCache ❌, EvictOnUpdate |
| `ep08/PlaybackOriginContract` | origin requests ≤ files of one viewing, for 20 viewers | Origin ❌, Cdn |
| `ep09/ProgressStoreContract` | Postgres writes ≤ viewers × flushes; last positions in Postgres; a Redis loss after a flush loses nothing flushed | PerReport ❌, WriteBehind |
| `ep09/WriteBehindMechanicsTest` | a dead flusher's in-flight marks are flushed by the next; an unflushed position has no TTL | write-behind |
| `ep09/ProgressOrderContract` | a late report from an earlier viewing, or an earlier one of the same viewing, changes nothing; a seek back is kept | LastArrival ❌, SessionSequence |

Counts come from what each part reports: ffprobe, Temporal, object storage, the edge's `X-Cache-Status`, the
`Hooks` test seam (every ffmpeg run, on any instance), video-service's own read count. The spec files are in
`contracts/` (OpenAPI and JSON Schema).

## Claims checked against primary sources

| Claim (source) | Primary source | Verdict |
|---|---|---|
| S3 emits the CompleteMultipartUpload notification exactly once | [AWS: event notifications](https://docs.aws.amazon.com/AmazonS3/latest/userguide/EventNotifications.html): "designed to be delivered at least once", sometimes "a minute or longer" | **Disagrees.** Episode 6 builds on at-least-once. |
| Multipart: client relays each part's ETag; server verifies with S3 | [AWS: multipart upload](https://docs.aws.amazon.com/AmazonS3/latest/userguide/mpuoverview.html): keep your own list of parts and ETags for the complete request; use ListParts "only for verification" | Agrees; video-service checks with ListParts and completes from its own record. |
| Parts of 5–10 MB | [AWS: limits](https://docs.aws.amazon.com/AmazonS3/latest/userguide/qfacts.html): 5 MiB to 5 GiB, no minimum for the last, at most 10,000 parts | Agrees; parts are 5 MiB, bigger for files over 48.8 GiB. |
| Unfinished uploads | AWS: parts are stored and billed until completed or aborted (lifecycle `AbortIncompleteMultipartUpload`) | Not in the source; the sweep in episode 5. |
| Use Temporal for the DAG; pass URLs between workers | [Temporal: limits](https://docs.temporal.io/cloud/limits): a payload is at most 2 MB, a history 50 MB | The source says URLs avoid moving files; Temporal makes it a hard limit (episode 4b). |
| Dedupe by workflow id (implied) | [Temporal: workflow id](https://docs.temporal.io/workflow-execution/workflowid-runid): unique among *open* runs; default reuse policy Allow Duplicate | A finished run's id starts again by default (episode 6). |
| Manifests: a primary playlist pointing at media playlists of segments | [RFC 8216](https://www.rfc-editor.org/rfc/rfc8216.html) 4.3.4.2: every variant has BANDWIDTH (peak); 6.2.4: variants must have matching timestamps to switch | Agrees; segments are cut at the same points in every rung. |
| Whole-file download: playback waits for the whole file | A faststart MP4 plays while it downloads | Partly: the stalls in episode 3 come from not switching, not from waiting. |

## Running it

Needs Docker and ffmpeg (`brew install ffmpeg`; `apt-get install ffmpeg`): processing-service runs it, and the
system tests make and probe videos with it.

```bash
# Infra only (Postgres 5460, Redis 6397, RustFS 9020, edge 8810, Temporal 7253 / UI 8253, Jaeger UI 16690 /
# OTLP 4322), then any service from the IDE or bootRun (each one's docker-compose support starts this project):
docker compose -f system-designs/youtube/compose.yaml up -d
./gradlew :system-designs:youtube:processing-service:bootRun

# The whole system: images first (Paketo for gateway and video-service; processing-service's Dockerfile adds
# ffmpeg to a JRE and needs the boot jar), then the app profile. The demo page is http://localhost:8800.
./gradlew -p system-designs/youtube bootBuildImage bootJar
docker compose -f system-designs/youtube/compose.yaml --profile app up -d --build

# An episode's options, per run (VIDEO_* and PROCESSING_* in compose.yaml):
VIDEO_CACHE_MODE=ttl PROCESSING_OUTPUT=segments docker compose -f system-designs/youtube/compose.yaml --profile app up -d

# Contracts:
./gradlew -p system-designs/youtube build                       # everything that passes
./gradlew :system-designs:youtube:system-tests:knownBroken      # watch the eleven ❌ options fail
load-tests/youtube/measure.sh                                   # the results below
```

Under `--profile app` three ports face the client: the gateway (8800), object storage (9020: uploads go straight
there on presigned URLs) and the edge (8810: viewers stream from it). Everything else is on the compose network.

**Storage events in compose.** RustFS 1.0.7 checks every webhook target when it starts; one it can't reach puts its
whole notification runtime in degraded mode, and no target gets events (its log: "Notification runtime failed to
start; continuing in degraded mode"). So its one target is `storage-events`, an nginx relay that is up before RustFS
and forwards to processing-service in compose, or to one under bootRun on the host. The target queues each event on
disk (`queue_dir`) and replays it until processing answers 2xx: an upload finished while processing-service was down
became READY once it came back. The system tests run their own relay in the test JVM.

## Memory budget

`docker stats` with the whole system up (`--profile app`), after a few uploads, on an Apple Silicon MacBook Pro
(10 cores, Docker Desktop):

| Container | `mem_limit` | JVM | Used |
|---|---|---|---:|
| gateway | 384m | `-Xmx128m` | 192 MiB |
| video-service | 448m | `-Xmx160m` | 254 MiB |
| processing-service | 1g, `cpus: 2.0` | `-Xmx256m` (+ ffmpeg processes) | 281 MiB |
| postgres | 256m | – | 50 MiB |
| redis | 64m | – | 13 MiB |
| rustfs | 256m | – | 52 MiB |
| temporal (dev server) | 256m | – | 116 MiB |
| edge (nginx) | 64m | – | 10 MiB |
| storage-events (nginx) | 32m | – | 3 MiB |
| jaeger | 512m | – | 18 MiB |
| **Total** | **3.3 GB** | | **0.96 GiB** |

## A trace

Jaeger (<http://localhost:16690>) shows one trace per request through the gateway (gateway → video-service), and one
per video's processing: processing-service's `POST /storage-events` → `StartWorkflow:ProcessVideoWorkflow` →
`MarkProcessing`, `Probe`, `Split`, then 18 `Transcode` activities side by side (a 12 s video, 6 chunks × 3 rungs) →
`PackageMedia` → `Publish` → `CleanUp`; the calls of `MarkProcessing` and `Publish` continue into video-service (`PUT /internal/videos/{id}/status` and
`/media`, each followed by the cache eviction in Redis). Temporal's tracing interceptor (OpenTracing) runs on Boot's
OpenTelemetry through OTel's OpenTracing shim, so the workflow's spans and the HTTP calls are one trace. The
upload's trace ends at storage: RustFS doesn't carry `traceparent` into its events.

## Results

### Player stalls against bandwidth (episode 3: the `Player` model, simulated time, real published sizes)

A 120 s video; 4 Mbit/s, then from 2 s in, the bandwidth below.

| after the drop | renditions: stalls / frozen | segments: stalls / frozen | abr: stalls / frozen / mean kbit/s played |
|---|---|---|---|
| 3000 kbit/s | 0 / 0 s | 0 / 0 s | 0 / 0 s / 931 |
| 2000 kbit/s | 0 / 0 s | 0 / 0 s | 0 / 0 s / 931 |
| 1200 kbit/s | 0 / 0 s | 0 / 0 s | 0 / 0 s / 931 |
| 1000 kbit/s | 0 / 0 s | 0 / 0 s | 0 / 0 s / 575 |
| 800 kbit/s | 0 / 0 s | 36 / 9 s | 0 / 0 s / 569 |
| 600 kbit/s | 46 / 30 s | 51 / 51 s | 0 / 0 s / 302 |
| 400 kbit/s | 52 / 102 s | 54 / 136 s | 0 / 0 s / 297 |
| 300 kbit/s | 55 / 176 s | 55 / 220 s | 0 / 0 s / 297 |
| 250 kbit/s | 55 / 234 s | 55 / 287 s | 0 / 0 s / 297 |

Peak bandwidth: 360p 930 kbit/s, 144p 239 kbit/s. Prediction: a player that can't switch stalls once the bandwidth
is below the rung it started on, frozen for about (rung's rate ÷ bandwidth − 1) × the rest of the video, less its
buffer: at 400 kbit/s, (930 ÷ 400 − 1) × 118 s ≈ 156 s, minus up to 30 s buffered, against 136 s measured for
segments. Whole renditions are modelled at their average rate (pieces of equal size), hence fewer stalls than
segments at 800 kbit/s. ABR switches down as soon as one segment arrives slowly and stays within the lowest rung's
240 kbit/s down to 250 kbit/s.

### Time to READY against transcode slots (episode 4: wall clock, one processing instance)

A 60 s video: 30 chunks × 3 rungs = 90 transcodes. In the test JVM, 10-core Apple Silicon MacBook Pro, nothing else
running. The time includes the upload and the event.

| pipeline | transcode slots | seconds | peak transcodes at once | speed-up vs 1 slot |
|---|---|---|---|---|
| single-job | 4 | 13.4 | 1 | – |
| dag | 1 | 14.6 | 1 | 1.00x |
| dag | 2 | 11.2 | 2 | 1.30x |
| dag | 4 | 9.9 | 4 | 1.48x |
| dag | 8 | 9.9 | 8 | 1.48x |

A fixed part plus 90 × t ÷ slots fits the first two rows with t ≈ 75 ms and a fixed 7.8 s (upload, event, probe,
split, packaging, publish); it predicts 9.5 s at 4 slots (measured 9.9). These test segments are tiny (2 s at 360p):
a transcode is little more than its overhead (an activity round trip, a download and an upload), so the DAG on one
slot is slower than single-job, and the fixed part caps the speed-up (Amdahl). Real uploads (1080p and up, minutes
long) make each transcode seconds of CPU and the fixed part small beside them; and the DAG's other gain doesn't depend
on size: a crash costs what was in flight (episode 4's contract).

### Bytes sent against where an upload drops (episode 5)

An 17.7 MB upload, 5 MiB parts; the connection drops once, a new client resumes.

| drops at | single-put: sent / file | multipart: sent / file | prediction single-put / multipart (at most) |
|---|---|---|---|
| 10% | 1.10x | 1.10x | 1.10x / 1.30x |
| 30% | 1.30x | 1.00x | 1.30x / 1.30x |
| 50% | 1.50x | 1.20x | 1.50x / 1.30x |
| 70% | 1.70x | 1.11x | 1.70x / 1.30x |
| 90% | 1.90x | 1.01x | 1.90x / 1.30x |

Single PUT: 1 + f, exactly. Multipart: what was sent of the part in flight, at most one part (5 MiB, 0.30 of this
file); 1.00x when the drop falls just after a part finished.

### Views of one popular video (episode 7: k6 through the gateway, compose)

10 s at each rate, one READY video; Postgres reads are scans of the `videos` table (`pg_stat_user_tables`).

| video.cache.mode | views/s | views served | p50 ms | p99 ms | Postgres reads | per 1,000 views |
|---|---|---|---|---|---|---|
| none | 100 | 1000 | 3.7 | 24.5 | 1000 | 1000.0 |
| none | 500 | 5000 | 2.5 | 30.4 | 5001 | 1000.2 |
| none | 1000 | 10001 | 1.5 | 7.1 | 10001 | 1000.0 |
| ttl | 100 | 1001 | 4.5 | 60.6 | 0 | 0.0 |
| ttl | 500 | 5001 | 2.4 | 19.0 | 1 | 0.2 |
| ttl | 1000 | 10000 | 1.5 | 7.1 | 11 | 1.1 |
| evict-on-update | 100 | 1000 | 4.3 | 36.9 | 0 | 0.0 |
| evict-on-update | 500 | 5000 | 2.5 | 39.3 | 1 | 0.2 |
| evict-on-update | 1000 | 10000 | 1.6 | 8.4 | 15 | 1.5 |

With the cache, reads are the entry's refills, not the views. The 11–15 reads in the 1,000/s runs fit the 60 s TTL
running out mid-run: every view that arrives while one of them refills the entry misses too (a stampede;
engineering-patterns/scaling-reads coalesces them). Latency here is a laptop's and not the point: the rows are counts.

### Viewers of one new video (episode 8: k6, compose)

Each viewer fetches the multivariant playlist, the top rung's playlist and all 15 segments of a 30 s video (17 files);
a new video per run, so the edge starts cold.

| video.playback.mode | viewers | media requests | reached the origin | per viewer |
|---|---|---|---|---|
| origin | 1 | 17 | 17 | 17.00 |
| origin | 10 | 170 | 170 | 17.00 |
| origin | 50 | 850 | 850 | 17.00 |
| origin | 100 | 1700 | 1700 | 17.00 |
| cdn | 1 | 17 | 17 | 17.00 |
| cdn | 10 | 170 | 17 | 1.70 |
| cdn | 50 | 850 | 17 | 0.34 |
| cdn | 100 | 1700 | 17 | 0.17 |

Prediction: origin = viewers × files; edge = files, whatever the audience (`proxy_cache_lock` makes concurrent
misses for one object wait for one fetch). Both hold exactly.

### Playback positions (episode 9: k6 through the gateway, compose)

Each viewer starts a viewing (spread over the first second) and reports its position every second for 30 s; the
first column is `video.progress.store`. Postgres rows are `watch_progress` inserts and updates
(`pg_stat_user_tables`); WAL bytes are the server's (`pg_current_wal_lsn`), nothing else writing.

| store | flush every | viewers | reports | failed | Postgres rows written | per 1,000 reports | WAL bytes | per report |
|---|---|---|---|---|---|---|---|---|
| per-report | – | 100 | 3,000 | 0 | 3,000 | 1,000 | 689,824 | 230 |
| per-report | – | 500 | 15,000 | 0 | 15,000 | 1,000 | 3,393,576 | 226 |
| per-report | – | 1,000 | 30,000 | 0 | 30,000 | 1,000 | 7,939,056 | 265 |
| write-behind | 5 s | 100 | 3,000 | 0 | 700 | 233 | 195,832 | 65 |
| write-behind | 5 s | 500 | 15,000 | 0 | 3,000 | 200 | 994,416 | 66 |
| write-behind | 5 s | 1,000 | 30,000 | 0 | 4,841 | 161 | 1,635,096 | 55 |
| write-behind | 1 s | 500 | 15,000 | 0 | 8,843 | 590 | 2,375,248 | 158 |
| write-behind | 15 s | 500 | 15,000 | 0 | 1,500 | 100 | 473,528 | 32 |

Prediction: per-report writes one row per report, exactly. Write-behind writes each viewer once per flush:
viewers × (30 s ÷ the time between flushes), which is the interval plus the flush itself (the flusher runs with a
fixed delay). At 5 s, 6-7 rows per viewer, as measured for 100 and 500 viewers; with 1,000, a flush of 1,000 rows took
1-2 s, flushes came about 6.5 s apart, and 4,841 rows is 4.8 per viewer. At 1 s, the 500-row flushes came about 1.7 s
apart (8,843 rows, not 15,000). At 15 s, three flushes of 500. The interval is the trade: at 15 s, a tenth of the
rows and a seventh of the WAL, and up to 15 s of positions lost with Redis.

A first run started all viewers in the same instant: with per-report and 1,000 viewers, 5-7% of the requests failed
between the gateway and video-service (`ClosedChannelException` connecting), and a viewer whose first request
failed sent 30 reports without a session (refused). Spread over the first second, as above, none failed. Not
investigated further: the lesson is the counts, and 1,000 players pressing play in one millisecond isn't a viewing
pattern.

## Known limits

- **One bucket, public `media/`.** The edge and episode 8's ❌ read published media without credentials. In
  production the bucket stays private and only the CDN can read it (origin access control).
- **Chunks are cut at the source's keyframes,** without re-encoding: a source with keyframes far apart makes long,
  uneven chunks. The test uploads have one every 2 s. Each chunk's audio is encoded on its own, so there can be a
  few milliseconds of silence at chunk boundaries.
- **The ladder is three small rungs** (360p and below), sized for tests; real ladders go to 1080p and 4K, with more
  codecs (VP9, AV1) and fMP4 segments.
- **The player is a model:** it decides by the last segment's throughput only (hls.js also uses buffer level and a
  moving average), and the network is a stated schedule, not a measured one.
- **The cache's eviction race** (a reader that loaded the old row stores it after the delete) is bounded by the TTL,
  not closed; engineering-patterns/scaling-reads closes it with versions.
- **`video-id-once` holds for the namespace's retention** (how long Temporal keeps closed runs, set per namespace).
  video-service also refuses to move a READY video back to PROCESSING.
- **Very long videos.** A run keeps at most 500 transcodes scheduled at once (`max-pending-transcodes`: Temporal
  refuses an activity past 2,000 pending in one run and recommends 500 or fewer), but every activity still adds
  events to the run's history, which Temporal caps at 51,200 events and 50 MB. Each transcode adds at least three
  (scheduled, started, completed), so a run stops short of about 17,000 transcodes: under three hours of video at 2 s
  segments and three rungs, less once the workflow's own task events count. Past that, the transcodes would go into
  child workflows (one per batch of chunks).
- **Viewers are a header,** not accounts: anyone can report a position for any viewer id. Real players sit behind
  sign-in.
- **View counts, search, comments and recommendations** are out of scope, as in the source.

## Built in more depth in

- `engineering-patterns/blob-storage`: presigned uploads, multipart, bucket events and reconciliation.
- `engineering-patterns/multi-step-processes` and `key-technologies/temporal`: durable workflows, activities,
  retries, workflow ids.
- `engineering-patterns/scaling-reads`: caches, staleness, stampedes, hot keys.
- `engineering-patterns/long-running-tasks`: queues, leases and heartbeats for long jobs.
- `system-designs/webhooks`: at-least-once delivery and deduplication.
- `system-designs/news-aggregator`: the same nginx edge as a CDN, for thumbnails.

## Further reading

- Hello Interview, [Design a video streaming platform like YouTube](https://www.hellointerview.com/learn/system-design/problem-breakdowns/youtube)
  (Evan King): the breakdown this design follows.
- R. Pantos, [RFC 8216: HTTP Live Streaming](https://www.rfc-editor.org/rfc/rfc8216.html).
- AWS, [Uploading objects using multipart upload](https://docs.aws.amazon.com/AmazonS3/latest/userguide/mpuoverview.html)
  and [Amazon S3 event notifications](https://docs.aws.amazon.com/AmazonS3/latest/userguide/EventNotifications.html).
- Temporal, [Workflow Id and Run Id](https://docs.temporal.io/workflow-execution/workflowid-runid) and
  [limits](https://docs.temporal.io/cloud/limits).
- nginx, [ngx_http_secure_link_module](https://nginx.org/en/docs/http/ngx_http_secure_link_module.html).
