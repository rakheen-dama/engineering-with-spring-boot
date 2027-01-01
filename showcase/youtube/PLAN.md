# Plan: youtube

Source: `system-designs/youtube` (episodes 1–9 + 4b, all ✅; last changed in `f0ba253`), read at `e45821e`.
Status: approved 2026-12-18 (see Decisions).

**Scope of this pass:** code, running on Docker Compose, and QA on Compose. Kubernetes, Helm, `DEPLOYMENT.md` and the
cost estimate come in a second pass ("Deferred to the second pass"); nothing about them weighed for or against a
choice below.

Claims about external software marked **[docs]** were checked against the official documentation on 2026-12-18.
**[unchecked]** means I couldn't confirm it. Numbers called *measured* are the lesson's own (Apple M1 Pro, 10 cores,
Docker Desktop); numbers marked **[estimate]** are mine. Nothing was run for this plan.

## Product

**Benchreel**, short how-to clips from small workshops. A potter, a bike mechanic or a joiner films a step at the bench
and uploads it. People learning the craft watch at home, then carry on at the bench, on another device and often on poor
wifi. Two kinds of people use it: **makers**, who upload and want to know what is happening to their file, and
**learners**, who want a picture that never freezes and a clip that starts where they stopped.

That setting gives every part of the design a reason: big files from a phone over a shaky connection (resumable
uploads), files in any format (processing), bad wifi in the workshop (several qualities), and two devices (the saved
position). (A quick search found nothing called Benchreel; it's a working name.)

**Original on purpose.** No thumbnail wall, no red, no sidebar of suggestions, no views, likes or subscribers. The home
page is a *shelf*: wide rows grouped by bench, each with a still, a one-line "what you'll learn" and the length. Wording
is our own: *clip*, *bench*, *shelf*, *pick up at 1:12*.

**Sample clips** are made by us with ffmpeg's own test sources (a moving test pattern, colour bars, a Mandelbrot zoom, a
cellular automaton, with plain tones), so they are nobody's content. Their titles say so ("Test pattern, 90 s"), and the
README states the source. `run.sh up` generates and uploads four of them when the shelf is empty, and doesn't wait for
them: the first thing you see is clips being processed.

## Choices

The scenario: clips of up to 10 minutes and 500 MB, many more views than uploads, learners on slow and changing
networks, and makers who close the laptop halfway through an upload. Playing must go on when anything behind it is down;
a new clip may take a minute to appear.

| Concern | Options in the lesson | Kept | Why (episode / contract / measurement) | Assumptions | Switch to … if |
|---|---|---|---|---|---|
| What to publish | `original` ❌ / `renditions` / `segments` / `abr` | **several qualities** of H.264 + AAC, as HLS: 720p, 480p, 240p. **Changes:** never larger than the source, and upright clips stay upright | ep 2 `AbrFormatsTest`: every device finds a stream it plays | today's browsers all play H.264 | storage or traffic costs dominate: add AV1 or VP9 beside it |
| Changing network | `renditions` ❌ / `segments` ❌ / `abr` | **cut into pieces, with one playlist that lists all qualities** | ep 3 `AdaptiveBitrateTest`; measured with a drop to 400 kbit/s: 0 stalls, against 54 stalls and 136 s frozen | the player measures its own bandwidth (hls.js) | – |
| Sound | encoded again with every piece and quality | **encoded once for the whole clip, as a stream of its own** (change) | the lesson names a few ms of silence at every cut as a known limit; with a tone or speech that is a click every few seconds. Apple advises separate audio streams **[docs]** | – | risk 1 fails: the lesson's way, and the limit is stated |
| Shape of the work | `single-job` ❌ / `dag` | **one task per (piece, quality)**, on Temporal, three at a time | ep 4 `DagTest`: a crash redoes at most what was running; 1 of 18 in the test, against 15 | – | clips of hours: child workflows per batch (Temporal stops a run at 51,200 events or 50 MB **[docs]**) |
| Tasks waiting per clip | at most 500 | **at most 12** (change) | ep 4 `DagWindowTest`. All clips share one queue: with 500, a long clip holds up every short one behind it. 12 keeps 3 slots busy | – | one clip should use many workers: raise it with the slots |
| Handing files on | `bytes` ❌ / `urls` | **keys only**, files stay in storage | ep 4b `UrlHandoffTest`: 85 KB of history for a 30 s video, against a run that never finishes | – | – |
| Uploading | `single-put` ❌ / `multipart` | **parts of 5 MiB, straight to storage**, three at a time, resumed from what storage really holds | ep 5 `MultipartTest`, `UploadRacesTest`; measured: 1.16× the file sent after a drop at 75%, against 1.75× | files over 5 MiB; S3's smallest part is 5 MiB **[docs]** | – |
| The same event twice | `random-id` ❌ / `video-id` ❌ / `video-id-once` | **one run per clip id. Change:** the first step also asks video-service whether there is anything to do | ep 6 `VideoIdOnceTest`. Temporal can refuse a finished id only while it keeps the record **[docs]**; the clip's own row never forgets | – | – |
| Clip details | `none` ❌ / `ttl` ❌ / `evict-on-update` | **cached in Redis. Change:** a change writes the new version instead of deleting the old one, and an older version never replaces a newer one | ep 7 `EvictOnUpdateTest`; measured: 1.5 Postgres reads per 1,000 views. The change closes the lesson's known race (a slow reader puts "processing" back for up to 60 s) | – | few views: drop the cache, not Redis (it holds positions) |
| Serving video | `origin` ❌ / `cdn` | **an nginx edge with a signed, expiring path** | ep 8 `CdnTest`; measured: 100 viewers, 17 requests to storage instead of 1,700 | the edge and video-service share a secret | a real CDN: its own signed URLs or cookies |
| Saving positions | `per-report` ❌ / `write-behind` | **Redis first, Postgres every 5 s.** **Change:** written in batches, one statement per 500 | ep 9 `WriteBehindTest`; measured: 200 rows per 1,000 reports at 500 viewers, against 1,000. A flush of 1,000 rows took 1–2 s, one row at a time | losing 5 s of position is fine | it isn't fine: Redis with an append-only file |
| Which report counts | `last-arrival` ❌ / `session-sequence` | **a viewing number from the server, then the order within it** | ep 9 `SessionSequenceTest`: a late report never moves you back, seeking back is kept | – | – |

**Dropped:**
- every ❌ option and its class or branch: `NoCache`, `TtlCache`, `PerReportStore`, `publishOriginal`, `transcodeAll`,
  `concat`, the `bytes` handoff, single PUT, origin playback, last-arrival ordering;
- good code this product doesn't need: the `renditions` and `segments` outputs;
- every option property and its check, interfaces left with one implementation, `ProcessingHooks`, `UploadHooks`,
  `/internal/stats` and its counters (Prometheus has them), the demo page, `video.cache.prefix`;
- `spring-boot-docker-compose`, and all load-test code.

### Gaps in the lesson code the product must close

Found by reading the code, not by running it. Each gets a test that fails first.

1. **An outage of about a minute fails a clip for good.** Every step gets 10 tries over roughly 65 s of waiting. Storage
   away for two minutes marks every clip in progress `FAILED`, and nothing starts it again. Fix: an unreachable storage or
   service is retried for 24 h; only a file ffmpeg refuses counts as failed.
2. **If video-service is away that long, the clip stays `PROCESSING` for ever:** publishing fails, and so does the call
   that would mark it failed. Same fix.
3. **A lost event strands a clip.** If storage never announces a finished upload, the sweep sees the file and leaves it
   alone "for processing", which never hears of it. Fix: processing-service asks every 30 s for uploads that have waited
   over a minute, and starts them the same way as an event does.
4. **A run whose last step (deleting work files) fails counts as failed,** although the clip is published. A repeated
   event then transcodes everything again. Fix: the clean-up's outcome doesn't decide the run's; the question in
   "The same event twice" catches the rest.
5. **An event for an unknown clip is transcoded in full.** Updating no row isn't noticed. Same question, same fix.
6. **A piece ffmpeg refuses is tried 10 times,** for up to 30 minutes each, and the clip's other pieces carry on after it
   has failed, writing files nobody will clean up. Fix: 3 tries, then the rest is cancelled before cleaning up.
7. **ffmpeg opens whatever it is given.** The input format is guessed from the content, so an upload can be a playlist
   that names other files or addresses. There are no limits on resolution, length, threads or memory, and ffmpeg inherits
   the service's environment with every secret in it. See "Untrusted uploads".
8. **Signed addresses protect nothing while storage is open.** `media/` is readable by anyone and the storage port is
   published, so the edge's token can be walked around (the lesson README says the bucket should be private). Fix:
   storage isn't published at all; uploads go through a door in the edge that allows nothing but signed part uploads.
9. **Any size may be announced,** and a part address accepts more bytes than agreed: the size is only checked afterwards,
   with the bytes already stored. Fix: limits when the upload is created, and a body limit at the door.
10. **A missing title leaves an upload behind in storage for ever:** the upload is opened first, then the database
    refuses the row (500), and the sweep knows only rows. Fix: check, write the row, then open the upload.
11. **Finishing an upload isn't repeatable.** If the answer is lost, the second try gets 409 although it worked. And the
    gateway gives up after 5 s while the service may work on it for 5 minutes (a part report: 8 s). Fix: 202 for every
    repeat; see "Timeouts".
12. **Resuming with another file of the same size makes a broken clip.** Fix: a fingerprint (size plus a hash of the first
    and last MiB) is compared before anything is sent.
13. **Sources with few keyframes become a few very long pieces,** which is no use on a bad network. Fix: pieces for
    playing are cut while transcoding, every 4 s, whatever the source looks like (risk 1).
14. **The edge looks up storage's address once, at its start,** and waits up to 60 s for it. Fix: look it up again every
    few seconds, 2 s to connect. Playlists are cached for 60 s only, so an outage would stop clips the edge has in full;
    they never change, so they may be kept like the pieces.
15. **With Redis down, opening a clip and saving a position answer 500,** and each read logs a warning. With Postgres down,
    a flush waits up to 30 s for **each** position. Fix: "Honest errors" below.
16. **Positions are accepted for clips that don't exist,** beyond the clip's end, and fill Redis with keys that never
    expire. Fix: the clip must be ready, and the position is cut to its length.
17. **Work files of a killed worker stay for an hour.** Fix: each instance empties its own folder when it starts.

## Services

| Service | From the lesson | Owns | Verdict and reason |
|---|---|---|---|
| **gateway** | gateway | – | **Keep.** The one entry point: the UI from its jar, `/api/**`, and who is calling (the switcher). Video bytes never pass through it |
| **video-service** | video-service | database `videos`; Redis; bucket prefix `uploads/` | **Keep, and keep whole.** Clips, uploads and positions. Positions could be a service of their own, but they share Redis, the same readers and the same peaks, and checking that a clip exists would become a call. New: people and benches, the shelf, "pick up where you left off" |
| **processing-service** | processing-service | Temporal namespace; bucket prefixes `work/`, `media/` | **Keep, never merge.** It opens strangers' files with ffmpeg, uses all the CPU it gets, and may crash. None of that may touch playing. New: the steps of one clip as an API, sound as its own stream, one still per clip |

No stand-ins: nothing here plays an outside company. Workflow and transcoding stay in one service, as in the lesson.

**Data ownership.** One Postgres instance with a database and a user for video-service, the only service that needs one
(`CONNECT` revoked from everyone else). processing-service deliberately has none: what it knows is in Temporal and in
storage. After a clip is ready, a short summary of its processing is saved with the clip, so the screen doesn't depend on
how long Temporal keeps records.

**Calls.** gateway → both services. processing-service → video-service, never the other way: it asks "may I start this
clip?" (the answer says yes with owner and size, or no with a reason), reports *published* or *failed*, and collects
uploads that wait too long.

### Do Temporal, the edge, the relay and RustFS earn their place?

| | In use (measured) | Limit here | Verdict |
|---|---|---|---|
| **Temporal** (dev server) | 116 MiB | 384 MB | **Yes.** It is what makes a killed worker cost three pieces instead of the clip. Writing that ourselves means a table of tasks with leases, retries, timeouts and cancellation; `long-running-tasks` shows how much that is |
| **Edge** (nginx) | 10 MiB | 64 MB | **Yes.** Without it every viewer reads from storage, and there is no signed address |
| **Event relay** (nginx) | 3 MiB | 32 MB | **Yes, locally.** RustFS 1.0.7 checks its event target once, at its start; if it can't be reached, no events are sent until a restart (found by the lesson). The relay is always up first. It could live in the edge, but the edge faces the public, and in production the two become different things (a CDN; a queue) |
| **RustFS** | 52 MiB | 384 MB | **Yes.** Presigned part uploads, part listings and bucket events are the design. The code speaks plain S3 |

**Temporal's data.** The same image as the lesson (`temporalio/temporal:1.10.1`), `server start-dev` with
`--db-filename` on a named volume. Without that option, runs are lost when the process ends **[docs]**. So `down` and `up`
in the middle of a clip must carry on with it; only `reset` deletes it. Temporal says this server isn't meant for
production **[docs]**; here it plays the part Compose's single Postgres plays. The alternative is the real server on our
Postgres, as `key-technologies/temporal` runs it: three more containers (server, schema job, UI) and two more databases
for nothing a user of this app would notice. The service knows only an address and a namespace, so changing it later is
configuration. How long this server keeps finished runs isn't documented **[unchecked]**; nothing depends on it.

## Production defaults

Everything the finished apps have: config from the environment, `ProblemDetail` errors with a `code`, OpenAPI, JSON logs
with the trace id, `X-Trace-Id`, Prometheus, graceful shutdown, Flyway. Copied from them: the plain-path filter, the 64 KB
body limit, the Tomcat error valve, 502/504 for failing services, the corrected green, and the readiness check that stays
UP when the pool is merely busy. Actuator runs on a port of its own in all three services.

**Planned away from the start** (what QA found in the earlier apps):
- **Requests at once are limited:** 200 in the gateway, 100 in video-service; past that a 503 `busy` with `Retry-After`.
  Waiting for a database connection ends after 1 s, not 5.
- **Restart policy** `unless-stopped` on every container but the one-off. As far as Docker's source shows, a container ended with
  `docker kill` counts as stopped by hand and isn't restarted, so journeys start it again themselves; a crash from inside
  does restart.
- **Errors name the real cause:** `busy` is never called `database-unavailable`.
- **Spans of 5xx answers carry an error status;** health checks, polling and scheduled jobs make no traces.
- **Jaeger keeps at most 5,000 traces** (`max_traces`; the default has no limit **[docs]**). The limit is a first guess
  against its 384 MB; measure it under a burst of uploads.

**Honest errors when something is down**

| Down | Still works | Says so |
|---|---|---|
| processing-service or Temporal | playing, uploading, positions | "Uploaded. Processing starts when it is back" |
| storage | playing whatever the edge holds | new uploads: 503 `storage-unavailable`, nothing is created; a clip the edge lacks: "can't be loaded right now" |
| Redis | playing; clip details and the last saved position, from Postgres | "Your position isn't being saved right now" |
| Postgres | playing what is open or cached | 503 `database-unavailable` |

While Redis is away, commands fail at once instead of waiting (Lettuce's `REJECT_COMMANDS`), and the log gets one line
when it goes and one when it returns. Reports aren't sent to Postgres instead: that would turn the saving into a flood at
the worst moment. Readiness means "can do its job": the database for video-service, Temporal for processing-service.

### Untrusted uploads

| Limit | Value | Where it is enforced |
|---|---|---|
| File size | 500 MB locally, 5 GB in production | when the upload is created; parts over 6 MB are refused at the upload door (413) |
| Unfinished uploads | 3 per person | when created |
| Formats it may open | MP4/MOV, Matroska/WebM, AVI, MPEG-TS | ffmpeg's `format_whitelist` **[docs]**. Playlist formats aren't on it |
| Protocols | `file` only | `protocol_whitelist` **[docs]**. MP4's links to other files are off by default **[docs]** |
| Length | 10 minutes locally, 60 in production | after probing, and `-t` as a second wall **[docs]** |
| Picture | 1920×1080 in either orientation | after probing, and `max_pixels` in the decoder **[docs]** |
| Time | probe 30 s; cutting 2 min; one piece 20 s + 10 × its length | the service kills the process |
| Memory, CPU time, output size, open files | 350 MB, as time, 2× the source, 64 | `prlimit`, around every run **[docs]**; the numbers need measuring (risk 2) |
| Threads | 1 per process | `-threads`, `-filter_threads`; otherwise each process takes as many as the laptop has cores |

- **A whitelist of protocols isn't enough alone.** ffmpeg's own developers found playlist attacks that got past it in
  2017, and Red Hat lists a new playlist flaw this year. That is why playlists can't be opened at all here.
- **The image changes from Ubuntu to Debian 13** with the same Temurin Java copied in. On Ubuntu 24.04, fixes for ffmpeg
  arrive through Ubuntu Pro, which the lesson's image doesn't have; Debian ships 7.1.6 from its ordinary security
  archive. The build prints the version.
- **Not root, no capabilities, no new privileges, a read-only system** except the work folder and `/tmp`. ffmpeg starts
  with an **empty environment**, so no password reaches it that way, and is the first to be ended when memory runs out.
- **Network:** processing-service sits on networks without a way out, and reaches storage, Temporal, video-service and
  Jaeger only. **Stated limit:** ffmpeg shares the container's network and user with the service. A flaw in a decoder that
  runs an attacker's code could reach those four and read the service's memory. Hard separation (a sandbox or a small
  virtual machine per file) belongs to the second pass; Docker's default rules don't let a process drop its own network
  **[unchecked]**.
- **Failure messages** to makers come from a fixed list ("not a video we can read", "longer than 10 minutes"); ffmpeg's
  own text, which can hold paths, stays in the log.

### Signed addresses

- **Uploading:** one address per part, valid 1 hour, for one part number of one upload. It is a bearer token and works
  until it expires **[docs]**. The address is `localhost:31123`, the *upload door* in the edge: it passes on only `PUT`
  (and the browser's preflight) under `uploads/`, streams without buffering, and keeps the host name, because the
  signature covers it. In production this is the storage service itself.
- **Watching:** `/v/<token>/<expires>/…` on `localhost:31140`, for one clip, valid 6 hours. The player asks for a fresh
  one when it gets 403 or 410. nginx's module knows only MD5 **[docs]**; fine for a short-lived address, stated as a
  limit. Tokens aren't tied to a person, and aren't logged.
- The edge tells the page which qualities came from its cache (`X-Cache-Status`, which the lesson doesn't expose to
  scripts). The page's content policy allows those two addresses and nothing else.

### What `/internal/**` exposes

On video-service, to processing-service only: start a clip (yes or no), publish it, mark it failed, and the list of waiting
uploads. Publishing accepts only plain paths below the clip's own folder, as in the lesson. Every service wants a caller
token on everything but its management port, compared in constant time. video-service has two: the gateway's opens the
public API, processing-service's opens `/internal/**`, neither opens the other. processing-service has the gateway's and
storage's event token. The gateway routes `/api/**` by a list and nothing else.

**Secrets** (generated by `run.sh`, no defaults): the Postgres superuser's and video-service's passwords, Redis's, the
storage administrator's, one storage key per service (video-service: `uploads/`; processing-service: read `uploads/`,
write `work/` and `media/`), the edge secret, the event token, two caller tokens. A one-off `storage-setup` container
creates the bucket, the two keys, the event rule and the read rule for the edge, so no service needs an administrator's
key. RustFS documents users and rules per prefix **[docs]**, not tried here (risk 3).

**Who is calling: a switcher, not a sign-in.** Four seeded people: two makers with a bench each, two learners. The UI
sends the chosen one in a header, the gateway turns it into `X-User-Id`, and the services check ownership themselves.
"Another device" is the same person in another browser. Only "who are you" is faked, in one class. With the switcher off
(the default outside `run.sh`) every call is refused. **Stated limit, and a production blocker:** anyone who can open the
page can act as anyone.

**Validation:** titles 1–100 characters and summaries up to 200, no NUL; sizes as sent, 1 to the limit; content type
ignored; positions from 0 to the clip's length; page size 1–50; a clip that isn't ready is a 404 for everyone but its maker.

**Timeouts** (each layer longer than the one inside it):

| Call | Limit | Tries |
|---|---|---|
| video-service → storage | 2 s a try, 5 s in all | the SDK's, inside the 5 s |
| video-service → storage, *finish the upload* | 8 s, then answer 202 anyway | S3 may take minutes **[docs]**; the sweep (every 10 s) checks and finishes it |
| video-service → Redis / a database connection | 500 ms / 1 s | none |
| processing-service → video-service | 1 s + 2 s | by Temporal, for 24 h, at most 30 s apart |
| processing-service → storage, one file | 2 min | the same |
| processing-service → Temporal (events, steps) | 3 s | storage sends the event again |
| gateway → services | 1 s + 10 s | none |
| edge → storage | 2 s to connect, 10 s between bytes | none |

A step that stops giving signs of life is retried elsewhere after 10 s, as in the lesson.

**Connections:** one pool of 10, of 30 allowed. **Retention:** part records go when a clip is ready; abandoned uploads
after 24 h, their rows after 30 days; positions after a year; originals are kept (Open question 2).

**Known limits** (README): no sign-in; no way to take a clip down or change it; every ready clip is public; no
subtitles; three qualities up to 720p at 30 frames a second; HDR colours look flat; MD5 tokens; one storage node; plain
HTTP locally.

## Screens

The top bar has the switcher, the environment badge, the theme toggle and the lesson link.

1. **Shelf.** On top, *Pick up where you left off*: the person's unfinished clips with the minute they stopped. Below, the
   benches, newest clip first, in pages. Empty: how to add the sample clips.
2. **Watch.** The player, title and summary, "Picked up at 1:12 · start over", and a **quality trail**: a strip along the
   time axis, coloured and labelled by the quality each stretch was shown in. Quality can be fixed or automatic. If
   another device takes over: "You carried on on another device."
3. **Upload** (makers). Choose a file, title, summary. A bar made of the real parts (sent, sending, waiting). Unfinished
   uploads are listed with "choose the same file to go on", and Discard. The limits are written next to the button and
   checked before anything is sent.
4. **My bench** (makers). Their clips with status. The detail is the **piece map**: one row per quality, one cell per
   piece, filling as they finish, with cells that were done twice marked. Around it the steps with times: `uploaded →
   checked → cut → transcoded → published`, or why it was refused, or "storage isn't answering, trying again".

**Behind the scenes:** the last 20 calls with trace links, a link to the clip's run in Temporal's UI, and facts the
backend returns on purpose:
- "41.2 MB went straight to storage; our services handled 9 small requests";
- "storage announced the file 140 ms after it was complete" or "announced again: already processed, ignored";
- "45 pieces, 47 tries: two were running when a worker died";
- "clip details from cache, version 6" or "from Postgres: Redis isn't answering";
- "this piece came from the edge (HIT); 480p, 1.3 Mbit/s measured";
- "position saved in Redis; in Postgres within 5 s" or "report ignored: viewing 12 is newer than 11".

Never a token, a signed address or another person's positions.

## ACCEPTANCE.md draft

**Shared setup:** `run.sh up` with the local values below. The people are Mara and Tomas (makers), Ines and Wil
(learners). Test files are made by ffmpeg in `qa/support`, 1280×720 at 25 frames a second with a keyframe every 2 s and
a tone unless stated. Each journey uploads its own, except the 90 s clip **A**, uploaded once before J3. "Within N s" runs
from the step's action. *Stalls* are the player's `waiting` events after the first picture. *Pieces* and *tries* are
those shown on the piece map. The browser is **Google Chrome**, not Playwright's own Chromium, which lacks the codecs.

**J1. From a file to a clip that plays.**
1. As Mara, upload a 12 s clip.
   - Until it is ready, Ines can't find it: not on the shelf, and 404 by its address.
   - Within 60 s it is `ready`, with 3 qualities of 3 pieces each, 9 tries. The map filled while it ran.
   - The page sent the file's bytes to the upload address only.
2. As Ines, play it.
   - The picture runs within 5 s and the clip plays to the end without stalls, with sound.
3. Change one character of the token in a piece's address; ask for a piece without one; ask the upload address for that
   piece with `GET`.
   - 403, 404, 403. Storage itself can't be reached from outside.
4. As Wil, play the same clip.
   - Every piece Ines's player had asked for comes from the edge's cache.
5. As Mara, upload an upright 8 s clip (720×1280).
   - Within 60 s it plays upright, without black bars, and its largest quality is 720 wide.

**J2. The laptop closes halfway through an upload.**
1. As Mara, start uploading a 40 MB file (8 parts). Let four parts arrive, but lose the report of the fourth; cut the
   connection and close the browser.
   - The clip is on My bench as *unfinished*.
2. In a new browser, as Mara, choose a different file of exactly the same size for it.
   - "That isn't the same file." Nothing is sent.
3. Choose the right file.
   - "4 of 8 parts are already here." Exactly parts 5 to 8 are sent.
   - Within 60 s of the last part it is `ready`, with the length of the original.
4. Send *finish the upload* again through the API, twice.
   - 202 both times; one run in Temporal.
5. As Tomas, ask for that upload's addresses.
   - 404.

**J3. The network gets slow; the picture gets coarser, and never stops.**
1. As Ines, with the browser limited to 20 Mbit/s, play clip A with automatic quality.
   - The trail shows 720p within 10 s.
2. As soon as 15 s are buffered, limit the browser to 1.2 Mbit/s.
   - Every piece **first asked for** later than 15 s after the drop is 240p.
   - Up to second 30: no stalls, and the clip's clock has kept pace with the wall clock to within 2 s.
3. At second 30, go back to 20 Mbit/s.
   - Within 20 s pieces of 480p or 720p are asked for. The clip plays to its end: 0 stalls in all.
   - The trail shows the three stretches, and they match the pieces the edge was asked for.

**J4. Carry on on another device, even when Redis dies.**
1. As Ines in browser 1, play clip A, jump to 0:40, watch for 8 s, pause.
2. In browser 2, as Ines, open the shelf, then the clip.
   - Within 10 s the shelf offers it at 0:48 (±3 s), and it starts there. As Wil there is no such offer.
3. Jump to 1:05 in browser 2 and watch 6 s. Then press play in browser 1.
   - Browser 1 says that you carried on elsewhere. Within 10 s the shelf in browser 1 offers 1:11 (±3 s).
4. In browser 2, jump back to 0:20, watch 6 s, pause and wait 10 s. Open the clip there again.
   - 0:26 (±3 s): going back counts.
5. Play on in browser 2 and kill Redis at once.
   - Within 15 s: "Your position isn't being saved". The clip plays on for 20 s more without a stall.
   - The shelf in another browser offers 0:26 (±8 s), from Postgres.
6. Start Redis, and let browser 2 play 15 s more.
   - The notice is gone, and the clip opened again starts where browser 2 is (±8 s).

**J5. Storage tells us twice, and nobody is there the first time.** Triggered from outside.
1. Stop processing-service. As Tomas, upload a 60 s clip.
   - The upload finishes as always. The clip says "uploaded, waiting for processing". Clip A still plays.
2. Start processing-service.
   - Without anyone pressing anything, the clip is `ready` within 3 minutes.
   - While it is being transcoded, send storage's event for it twice more, through the relay.
   - Both are answered 204. In the end there is one run in Temporal, and 45 pieces took 45 tries.
3. Send the event again. Then delete the finished run in Temporal and send it once more.
   - 204 both times. Within 10 s the new run ends with "already published". Every published file has the same time
     stamp as before, and the clip never stopped being `ready`.

**J6. processing-service is killed in the middle of a clip.** Triggered from outside.
1. As Tomas, upload a 60 s clip. When at least 5 and at most 25 of its 45 pieces are done, kill processing-service
   (SIGKILL).
   - Clip A still plays. The map keeps what it showed and says processing isn't answering.
2. Start it again at once.
   - Ready within 60 s; the clip is `ready` within 3 minutes of the start.
   - At most 48 tries for 45 pieces: no more than the three that were running were done twice. One run in Temporal.
   - It plays from start to end; its length is 60 s (±0.5 s).

**J7. Storage is gone for two minutes.** Triggered from outside.
1. Fetch every file of clip A once through the edge. Upload a clip B (12 s) and don't play it. Upload a clip C (60 s),
   and when at least 5 of its pieces are done, kill storage.
2. With storage down, as Wil, play clip A for 30 s.
   - 0 stalls; every piece comes from the edge's cache.
3. Open clip B, then try to upload something.
   - Within 20 s: "can't be loaded right now". The upload: 503 `storage-unavailable` within 8 s, and nothing on My bench.
   - Clip C says storage isn't answering and that it will go on. Both services stay ready.
4. Start storage 120 s after the kill.
   - Without anyone pressing anything, clip C is `ready` within 3 minutes. Clip B plays after a reload.

**J8. Files that aren't what they claim.**
1. As Mara, upload each of these, named `.mp4`:
   - a text file; a playlist that names a local file and an address on video-service; a video of 11 minutes; a picture
     of 4000×3000 pixels.
   - Within 60 s each is `refused`, with its own reason in plain words, and has no published files.
   - video-service never received a request for the address in the playlist. The same request sent by hand is counted, so
     the check can find one.
2. Announce a file of 600 MB. Then send 7 MB to the address of a 5 MiB part.
   - 400 naming the limit; 413, and storage has no such part.
3. Right after step 1, as Tomas, upload a good 12 s clip.
   - `ready` within 90 s: bad files don't hold up good ones.

### The journeys against the plan's own limits and timings

**How long transcoding takes.** The lesson measured 14.6 s for a 60 s clip on one slot, 9.9 s on four: about 7.8 s of
fixed work (upload, event, cutting, publishing) and 75 ms per 2 s piece, averaged over 360p, 240p and 144p, **without a
CPU limit on a 10-core laptop**. It never timed a clip under its 2-CPU limit, nor 720p. Scaled by pixels, our three
qualities cost about 0.44 s of work per second of clip. If those 75 ms hid work on several cores, it is up to three times
that: 1.3 s. With 3 CPUs:

| Clip | Transcoding **[estimate]** | + 8 s fixed, + 2 s sound and still |
|---|---|---|
| 12 s | 2–5 s | 12–15 s |
| 60 s | 9–26 s | 19–36 s |
| 90 s | 13–39 s | 23–49 s |

**Measure this first** (risk 2); the allowances below are for the slow end.

| Journey | Adds up as | Allowed |
|---|---|---|
| J1.1 | 12 s clip: 15 s. 12 s in pieces of 4 s = 3 × 3 qualities = 9 | 60 s |
| J1.5 | 8 s clip: under 15 s | 60 s |
| J2.1 | 40,000,000 bytes ÷ 5 MiB = 7.6, so 8 parts; under the 500 MB limit. The file is a 12 s clip with padding, so it is ready as fast as J1's | 60 s |
| J2.3 | part 4 was stored but not reported: resuming asks storage, so 4 count | parts 5–8 |
| J3.1 | 720p needs about 2.9 Mbit/s with sound: 20 Mbit/s fills 15 s in about 2–3 s. The player keeps at most 20 s ahead (hls.js's default is 30 **[docs]**), or the clip would be loaded before the drop | 10 s |
| J3.2 | a 720p piece on its way at the drop: 4 s ≈ 11.4 Mbit, at 1.2 Mbit/s 9.5 s, less than the 15 s buffered, even if the player doesn't give it up | 0 stalls |
| J3.2 | 480p needs about 1.36 Mbit/s, over 95% of 1.2; 240p about 0.55, under it (hls.js's factors **[docs]**) | 240p |
| J3.3 | at second 30 at most 50 s are loaded, so 10 pieces of the 90 s are left to show the rise | 20 s |
| J4.3–5 | looking at the shelf starts no viewing. Opening the clip does, and would make browser 2's later reports too old, so these steps read the shelf | – |
| J4.2 | a report every 5 s and at every pause and jump, so a paused position is exact; ±3 s covers the player's own start | ±3 s |
| J4.4 | Postgres has it 5 s after the report, plus the flush; the step waits 10 s | – |
| J4.5 | the last flushed report is at most 5 s + 5 s of playing old, but Redis dies right at the start of playing | ±8 s |
| J4.5 | the notice follows the next report, at most 5 s later, which fails at once | 15 s |
| J4.5 | going on to 0:46 needs no new clip details, and storage and edge are up | 0 stalls |
| J5.2 | start up to 60 s + storage's next try (seen by the lesson: every few seconds) or our own question every 30 s, after a minute of waiting + 36 s = about 126 s | 3 min |
| J5.2 | two events must land while it is transcoding: 9 s or more, and the sender waits for the first finished piece | – |
| J6.1 | 45 pieces in 9–26 s are 2–5 a second. The test looks every 250 ms and the kill is one command, so a kill asked for at 5 lands by about 10 | 5–25 |
| J6.2 | start up to 60 s + 10 s until the lost pieces are noticed + up to 26 s + 5 s = 101 s | 3 min |
| J6.2 | 3 slots, so at most 3 in flight: 45 + 3 | 48 |
| J7.2 | the edge keeps 512 MB; all of clip A is about 55 MB. Playlists no longer expire (gap 14) | HIT |
| J7.3 | the player gives up after 3 tries, about 15 s | 20 s |
| J7.3 | opening an upload gives up after 5 s | 8 s |
| J7.4 | storage up in about 10 s **[estimate]** + the longest pause between tries 30 s + 36 s = 76 s. The lesson's code would have given up after about 65 s of the outage | 3 min |
| J8.1 | an 11-minute file at 1 frame a second is small; it is refused right after probing. Four files in turn, at most 30 s each, usually under 2 | 60 s |
| J8.3 | in the worst case behind those four; only their checking is in the way, never transcoding | 90 s |

J3 and J4 play in real time (about 100 s and 110 s). J5, J6 and J7 need the longer test limit (8 minutes). Postgres down,
Temporal down, two copies of each service, `down` and `up` in the middle of a clip, a crash from inside and damaged
files that begin well are exploratory checks for QA.

### Local-only timings

| Setting | Local (Compose) | Production | Why |
|---|---|---|---|
| Largest file / longest clip | 500 MB / 10 min | 5 GB / 60 min | the laptop's disk and CPU |
| Transcoding slots | 3, on 3 CPUs | one per CPU, on many workers | – |
| Longest pause between tries when something is down | at most 30 s | at most 5 min | J7 |
| `DEMO_PEOPLE` (the switcher) | on | off | – |
| Trace sampling | 100% | 10% | – |

The same everywhere: pieces of 4 s with a keyframe every 2 s, reports and flushes every 5 s, part addresses 1 h, watching
addresses 6 h, abandoned after 24 h, all timeouts.

## Ports and memory

All ports are bound to `127.0.0.1`.

| Slot | Port | Use |
|---|---|---|
| +00 | 31100 | gateway: UI and `/api` |
| +01 / +02 | 31101 / 31102 | video-service, processing-service (`bootRun` only) |
| +20 | 31120 | Postgres |
| +21 | 31121 | Redis |
| +23 | 31123 | the upload door (in the edge): signed part uploads, nothing else |
| +26 / +27 | 31126 / 31127 | Temporal / its UI |
| +30 / +31 | 31130 / 31131 | Jaeger UI / OTLP HTTP |
| +40 | 31140 | the edge: where clips are watched from |
| +41 | 31141 | storage's S3 API (`run.sh infra` only, for `bootRun`) |
| +50 … +52 | 31150–31152 | management ports: gateway, video, processing |
| +90 | 31190 | Vite dev server |

| Container | `mem_limit` | JVM heap | CPUs | Lesson measured (in use) |
|---|---|---|---|---|
| gateway (+ UI) | 448m | 192m | 1 | 192 MiB |
| video-service | 512m | 224m | 1 | 254 MiB |
| processing-service | 1536m | 256m, + up to 3 × 350 MB of ffmpeg | **3** | 281 MiB, idle |
| postgres | 384m | – | 1 | 50 MiB |
| redis | 96m | – | 0.5 | 13 MiB |
| rustfs | 384m | – | 1 | 52 MiB |
| temporal | 384m | – | 1 | 116 MiB |
| edge (nginx) | 64m | – | 0.5 | 10 MiB |
| storage-events (nginx) | 32m | – | 0.25 | 3 MiB |
| jaeger | 384m | – | 0.5 | 18 MiB |
| **Total** | **4.2 GB of limits** | | 9.75 allowed, **about 4 used** while transcoding **[estimate]** | **0.96 GiB; expect about 1.1 GiB idle, 1.8 GiB while transcoding [estimate]** |

`storage-setup` runs for a few seconds and exits. Docker Desktop has 13.5 GB and 10 CPUs here, so it fits next to an IDE
and the showcase dashboard. Disk: a 500 MB file needs up to 1 GB of work space while it is cut, one file at a time.

## Deferred to the second pass

Nothing here was researched or decided; it is the list to start from.

- Temporal there (its chart or a managed one), how long it keeps runs, and the old workflow code during an update.
- Real object storage and CDN: a private bucket, the CDN's own signing, clean-up rules, events through a queue.
- Hard separation for ffmpeg (a sandbox or a virtual machine per file), and network rules.
- Scaling processing-service by waiting work; replicas, spread and disruption for the rest.
- The two public addresses besides the app (uploads, watching), and where the sign-in comes from.
- `DEPLOYMENT.md`, SLOs, the runbook, the cost estimate, and QA there with the timings measured again.

## Risks and build order

| # | Risk | Cheapest early check |
|---|---|---|
| 1 | **The new way of cutting:** sound as one stream, and 4 s pieces made from source chunks of any length. If times drift, sound and picture part, or the switch between qualities shows | Two shell scripts with ffmpeg and one HTML page with hls.js, before any Java: a 90 s clip with a beep and a flash every second, sources with a keyframe every 2, 10 and 60 s, and one at 23.976 frames a second. Beep and flash stay within 50 ms at the end. ffmpeg can write each chunk's exact start and end to a list **[docs]**; the lesson adds up rounded lengths |
| 2 | **Transcoding times and memory** rest on estimates, and the limits of a hostile file on guesses | In the new image with 3 CPUs: time a 12, 60 and 90 s clip, three at once, and note the largest memory of one ffmpeg with a 1080p source; then run J8's four files with the limits on. Correct the tables before writing the journeys |
| 3 | **Storage behind the edge:** signatures through the door, the browser's preflight and `ETag`, two keys with prefixes, the one-off container with `up --wait` (reported to fail unless another service waits for it) | Compose infra only and `curl`: one signed part through the door, a `GET` refused, 7 MB refused, each key refused outside its prefix, an event after `docker kill` and start. If the keys don't work, one key for both, as a stated limit |
| 4 | **Chrome in QA.** Playwright says its Chromium lacks some codecs **[docs]**; the template uses it. Chrome is installed here | The template with `channel: "chrome"`, a clip from risk 1, and the bandwidth limit: do pieces get slower, and does the player switch? |
| 5 | **`down` and `up` in the middle of a clip:** Temporal's file, storage's kept events and a container name with a new address | As soon as Compose runs: do it once, and kill each container once. Write down the seconds until ready |

**Build order** (→ = waits for; ∥ = can run in parallel, by separate people in separate folders)
1. Risk checks 1 to 4, as throwaway scripts. ∥ Skeleton (`settings.gradle.kts`, `.env.example`, Compose infra).
2. → `contracts/`: the public API, the internal one, the event, what is published, the caller tokens. One person;
   everything after this depends on it.
3. → ∥ `video-service/` ∥ `processing-service/` with its image, against a fake video-service ∥ `gateway/` ∥ `edge/`,
   `storage-events/` and `storage-setup/` ∥ `ui/` with canned answers and a clip from risk 1 ∥ `qa/`, files and journeys.
4. → Compose with everything, `run.sh` with the sample clips, the end-to-end test, risk 5, memory measured.
5. → README and ORIGIN, then QA on Compose.

processing-service is the longest piece. It can be split between two people: `media/` (ffmpeg, limits, cutting) and the
workflow. In step 3 nobody writes outside their own folder, and a change to a contract goes through whoever owns step 2.
Tests that need Docker run one at a time, and nothing else runs while transcoding is timed.

The image of processing-service needs a Dockerfile (Paketo's images have no ffmpeg), so this app's `run.sh` builds that
one with Docker after `bootJar`; the shared template knows only `bootBuildImage`.

## Scope options

Compared on this pass only: code, Compose and QA.

| | Leaves out | Saves | The product loses |
|---|---|---|---|
| **A. As planned** (recommended) | – | – | – |
| **B. The lesson's way of cutting** (the smaller version) | sound as its own stream, cutting while transcoding | the hardest new code and risk 1; no memory | an audible click every few seconds, and clips with few keyframes play badly on slow networks. Both become stated limits |
| **C. No saved positions** | Redis (the clip-details cache goes with it), episode 9, "pick up where you left off", J4 | 96 MB of limits, 13 MiB in use, about 400 lines | half of the product's reason: carrying on at the bench |

If it must shrink, take **B**, and only if risk check 1 goes badly. Don't take C.

## Open questions (as asked)

1. **May a maker take a clip down?**
   - *Recommended:* not in this pass; say so in the README and make it the first thing added. It needs more than a
     button: addresses already handed out work for up to 6 h, the edge keeps copies, and a run may be under way.
   - Alternative: hide it from the shelf at once, and delete the files a day later.
2. **Do we keep the original file once a clip is ready?**
   - *Recommended:* yes. New qualities or formats later need it, and no maker should have to upload twice. It costs more
     space than the published clip.
   - Alternative: delete it after 30 days.
3. **Full version, or B?**
   - *Recommended:* the full version, with B as the way out if risk check 1 fails. A video product whose sound clicks
     isn't finished.

## Decisions (orchestrator, 2026-12-18, under the user's delegation)

Approved with the recommended answers: (1) no taking clips down in this pass, a stated limit and the first thing to add;
(2) originals are kept; (3) the full version, scope option A, with B (the lesson's way of cutting) as the way out if risk
check 1 fails. First pass: code, Compose and QA on Compose.

Corrected from payment-system's experience: the restart policy is `on-failure`, not `unless-stopped` (checked there against
`docker kill` and `docker stop`). Also from there: failed DNS lookups forgotten after 1 s, few compose networks, access rules on
the decoded path, no unbounded cache for made-up page addresses. Transcoding is timed with nothing else running.

### After the foundation (orchestrator, 2026-12-18)

Risk checks 1 to 4 passed (`docs-media.md`, `qa/exploratory/storage.mjs`), so scope option A stands. Where the plan's text differs from
`docs-media.md` ("Corrections to the plan") or `contracts/`, those two win.

`ACCEPTANCE.md` is **frozen** as of now. Corrected first, before any code was written against it:

| Journey | Draft | Now | Why |
|---|---|---|---|
| J3 | any clip A | its 480p must need more than 1.2 Mbit/s | a plain test pattern needs 0.7, and staying at 480p would be right |
| J3.3 | "the three stretches" | falls from 720p to 240p and rises again | measured: 480p for one piece on the way down, and 480p before 720p on the way up |
| J1.3 | any character of the token | the first | nginx ignores 4 bits of the last one |
| J5.3 | 10 s, start not stated | 10 s from the last event, sent once the run is gone | Temporal took 3 to 53 s to delete a run |
| J8.1 | a "picture" of 4000×3000; a reason each | a video; the text and the playlist share a reason | a JPEG isn't a video at all, and to ffmpeg the playlist isn't one either |

## Kubernetes (second pass)

Planned, built and installed on 2027-01-01. [`deploy/DEPLOYMENT.md`](deploy/DEPLOYMENT.md) is the guide; this is what was decided, and why.

**Scope.** The user, 2027-01-01: on k3d it is enough to show that the app can be deployed. So there: a fresh install with one pod of each, the journeys that break nothing (J1, J2, J3, J8), a check of the network policies and of the logs,
one upgrade and rollback, each store's pod replaced once in the ordinary way, a clean uninstall. Kills and outages (J4 to J7), pairs, hungry files and a full cache stay on Compose. Dropped from the first plan with that: freeze and kill
helpers, rollouts under load, and a judge made from makers' and viewers' own records.

| Need | On k3d | Why |
|---|---|---|
| Postgres | CloudNativePG, **two** single instances: `youtube-pg` (`videos`) and `temporal-pg` | Compose promises that transcoding goes on while Postgres is away. With Temporal's tables in the same server it wouldn't. About 190 MiB |
| Cache | The official Valkey chart, 48 MB, `volatile-lru`, nothing on disk | The scripts use nothing that only Redis has |
| Storage | RustFS 1.0.7 as strava runs it, with its events and a Job that runs Compose's `setup.sh` | The same file for both |
| Temporal | uber's recipe (`showcase/k3d/temporal.sh`), namespace `default` | The contracts and QA's commands call it `default`, as the development server does |
| CDN, upload door | The edge, one pod, with Compose's rules | The chart has its own `nginx.conf` for what differs: no root, a read-only disk, a port for the probes |

**Decisions**
- **A. The event relay is a sidecar of storage,** not a Deployment. RustFS looks for its target once, at its start, and after a cluster's restart all pods start together. In one pod Kubernetes keeps the order at every start.
- **B. Temporal has a Postgres of its own.** See the table.
- **C. The shared proxy doesn't log the two hosts of the edge.** By default Envoy Gateway logs whole addresses, and here they are permissions. A CEL rule in `showcase/k3d/manifests/gateway.yaml` leaves them out; every other app's lines stay. `k3d.sh up`
  applies that file each time, because a cluster from before doesn't have the rule.
- **D. One pod of each on k3d.** Production values have two or more, and the edge is always one: each has a cache of its own.
- **E. processing-service has 2,304 MiB,** not Compose's 1,536. With cgroup v2 Kubernetes ends the whole container when one process goes over the limit, so ffmpeg can't be the one that dies. Such a death isn't among the five after which a clip is refused,
  so one hungry file could take the service down again and again. 3 × 477 MiB and the JVM stay below the new limit.
- **F. No product code** for Temporal's pollers, which may pause up to a minute after an outage: nobody waits for that minute here.
- **G. Two sample clips on k3d,** the short ones. The journeys need none, but an empty shelf shows nothing. `samples.py` takes the address and the way into Postgres from the environment.
- **H. The CDN's function and the event Lambda are sketches** in the guide, marked "not tried".

**Details worth keeping**
- **Three names, not one with paths.** The page's policy, the door's rules and QA's traffic counts go by origin. An upload's signature covers the host **with its port**, and the Gateway passes it on unchanged.
- **The edge's routes have no limit on a whole request,** only on standing still (150 s). Envoy's default of 15 s cuts a slow download. It is set in a `BackendTrafficPolicy`: a `0s` in the HTTPRoute would switch the idle limit off as well.
- **The relay starts before processing-service's Service exists,** and nginx would end if it looked the name up at its start. So it asks the cluster's DNS at run time, as on Compose. The chart takes Compose's file and replaces the address of the DNS server in it.
- **Checking a slow download needs a large file:** between Envoy and a client on this Mac about 25 MB disappear into buffers. With 30 MB the check passed without the setting, too.
- **Storage's own pod may not call storage through its Service.** QA's "storage answers inside" is asked from the edge's pod.
- **ffmpeg's pod** reaches storage, Temporal, video-service, Jaeger and DNS. DNS is the one way out that is left: production needs a DNS firewall.
- **Readiness without the stores,** so an outage is the app's own answer. processing-service asks for as little CPU as the others on k3d, so that transcoding doesn't go before the page.

**What came out:** `up` from nothing 3 min 11 s to 3 min 26 s (twice; two minutes of it copy images), `down` 14 to 16 s; J1, J2, J3 and J8 in one run of 6.2 min; 166 checks of the policies, none wrong; no secret, token or usable signature in any log; upgrade and rollback
about half a minute each; after storage's and Postgres' pods were replaced an old clip played whole from storage and a new one was ready in 7 s; 1.9 GiB in use at most. No product code was changed.

**Not tried:** production values, more than one pod on Kubernetes, failovers, kills and load there. Two copies of video-service have never run anywhere. Production's chart still lacks a way for the Lambda to reach processing-service, the two IAM key ids
and a `runtimeClassName` for a sandbox.
