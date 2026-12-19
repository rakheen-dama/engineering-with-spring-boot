# Contracts

What Benchreel's parts promise each other. `PLAN.md` says what and why; this folder says exactly how, so that every part can
be built without talking. Where the plan left something open, it was decided here ("Decided here"). Nothing is shared as
Java: each service has its own records, the public API refuses request fields it doesn't know, and everybody ignores response,
event and internal fields they don't know.

| File | What |
|---|---|
| `openapi/public-api.yaml` | `/api` at the gateway: what the UI and QA call |
| `openapi/internal-api.yaml` | `/internal` at video-service, `/storage-events` at processing-service |
| `storage.md` | the bucket, who may touch what, the upload door, the fingerprint, storage's events, the published files |
| `edge.md` | watching: the signed path, its answers, its headers and log |
| `positions.md` | viewing numbers, order, which report counts |
| `schemas/`, `examples/` | storage's event, and what is reported when a clip is published |
| `vectors/` | `watching.json`, `positions.json`, `fingerprint.json`: test your code against them |

`ContractsTest` (`g.sh :youtube:e2e-tests:contractsTest`, seconds, no containers) checks that all of this parses, that the
examples fit the schemas, that the vectors hold, and that the tables of routes, error codes and tokens below are the code's.
`../docs-media.md` is as binding for what it covers: the ffmpeg commands, their limits and the file formats (processing-service), hls.js's
settings (the UI), how clip A is made (QA). Where its wording differs from the reasons below, the reasons below count: a file with sound
only is `no-picture`.

## Who owns what

The gateway sends each path to one service, **unchanged** (except the docs).

| At the gateway | Goes to | Who may |
|---|---|---|
| `GET /api/people` | video-service | anyone, with the switcher on |
| `/api/shelf`, `/api/benches/{bench}/clips`, `/api/positions`, `/api/clips/{id}`, `/api/clips/{id}/watch`, `/api/clips/{id}/viewings`, `/api/clips/{id}/position` | video-service | a person |
| `/api/bench/clips`, `/api/uploads`, `/api/uploads/{id}`, `/api/uploads/{id}/addresses`, `/api/uploads/{id}/parts/{part}`, `/api/uploads/{id}/finish` | video-service | a maker (video-service decides) |
| `GET /api/clips/{id}/steps` | processing-service | the clip's maker (processing-service decides) |
| `/api/docs/<service>` | that service, as `/v3/api-docs` | anyone |
| `/api/meta`, `/api/system/health`, `/api/docs/gateway`, `/swagger-ui/**` | the gateway itself | anyone |
| anything else under `/api` | nobody: 404 `not-found` | – |
| the rest | the UI's files from the jar; a path that isn't a file gets the page | – |

`/internal/**` and `/storage-events` are never routed. A route's id is `<service>:<what>`.

| Data | Owner |
|---|---|
| people, benches, clips, uploads, positions, viewing numbers | video-service |
| runs: which step, which piece, how many tries | processing-service (in Temporal); video-service keeps the finished run with the clip |
| the uploaded file | video-service writes it (through signed addresses); processing-service reads it |
| work files, published files | processing-service |

## Who is calling

**The switcher stands in for a sign-in.** The UI sends `X-Acting-As`: a person's id. In the gateway one class
(`PeopleSwitcher`) turns it into who is calling; a verified token would replace that class. Ids are no secret here: anyone
who can open the page can act as anyone, which is the stated limit.

| Id | Name | Role | Bench |
|---|---|---|---|
| `mara` | Mara | maker | `kiln-lane`, "Kiln Lane Pottery" |
| `tomas` | Tomas | maker | `spoke-and-chain`, "Spoke & Chain" |
| `ines` | Ines | learner | – |
| `wil` | Wil | learner | – |

video-service seeds them in its first migration. A maker can do all a learner can.

| | |
|---|---|
| The switcher is off, or the header is missing, sent twice or not `[a-z]{2,20}` | gateway: 401 `not-signed-in` |
| An id nobody has | video-service: 401 `person-unknown`; the UI goes back to the switcher |
| A learner on a maker's path | video-service: 403 `makers-only` |
| Somebody else's upload, or their clip that isn't ready | 404 `not-found`, as if it weren't there |

On every route the gateway drops what the client sent as `X-Acting-As`, `X-User-Id`, `X-Caller-Token`, `Cookie` and
`Authorization`, and sets `X-Caller-Token` and, where somebody is needed, `X-User-Id` (the id). A service believes
`X-User-Id` because only the gateway's token opens the paths that read it; missing there, it is a 400. processing-service
compares it with the owner that video-service named when the run started, and knows nothing else about people.

## Caller tokens

One secret per caller and callee, compared in constant time. None or an unknown one is 401 `caller-unknown`, a known caller on
a path that isn't its own 403 `caller-not-allowed`. **A path without a rule is refused** (`web/CallerRules`), so add the rule
with the path.

| Variable | Callee | Opens |
|---|---|---|
| `GATEWAY_TO_VIDEO_TOKEN` | video-service | `/api`, `/v3/api-docs` |
| `PROCESSING_TO_VIDEO_TOKEN` | video-service | `/internal` |
| `GATEWAY_TO_PROCESSING_TOKEN` | processing-service | `/api`, `/v3/api-docs` |
| `STORAGE_EVENTS_TOKEN` | processing-service | `/storage-events`; storage can only send it as `Authorization: Bearer <token>` |

The others in `X-Caller-Token`. Management ports need none, and no route reaches them.

## A clip's status

| Status | Means | Set by | Next |
|---|---|---|---|
| `unfinished` | announced; parts are on their way | opening the upload | `finishing`, *discarded* |
| `finishing` | the maker said "that was all", and storage is putting the file together | finish, before it calls storage | `uploaded`, `processing` |
| `uploaded` | storage has the file; nobody has started on it | finish, when storage has answered; or the sweep | `processing` |
| `processing` | a run has asked and may start | `start` | `ready`, `refused` |
| `ready` | published: everybody sees it | `published` | – |
| `refused` | won't become a clip; `refusal` says why | `refused` | – |

- *Discarded* (by the maker, or after 24 h without a sign of life) is no status anybody sees: the clip is gone from every
  answer.
- **Every change happens only from a status in the table's left column, in one statement,** and adds one to `version`. `start`
  from `processing` changes nothing and still answers yes.
- **The sweep** (video-service, every 10 s) looks at clips that have been `finishing` for over 10 s: storage has the file →
  `uploaded`; it has only the parts → asks again to put it together. If it has neither, nothing can be saved: discarded.
- The row is written before the upload is opened in storage. If opening it fails, the row goes again before the 503; one that stays
  behind (a crash in between) is shown nowhere and is removed after a minute.
- An upload counts as unfinished, for the limit of 3, until it is finished or discarded.

### Why a file is refused

The reason and a text that is ready to show, both from processing-service. Nothing of ffmpeg's own goes in.

| Reason | Text |
|---|---|
| `not-a-video` | This isn't a video we can read. |
| `no-picture` | There is only sound in this file, no picture. |
| `too-long` | This is longer than 10 minutes. *(the limit, from `MAX_CLIP_LENGTH`)* |
| `picture-too-large` | The picture is larger than 1920 × 1080. |
| `too-demanding` | This file needs more time or memory than we give one clip. |
| `damaged` | The file begins well, but part of it can't be read. |
| `gave-up` | Something on our side kept going wrong with this clip. Please upload it again. |

A clip that is refused has no published files: what was written to `media/` is removed **before** `refused` is reported, and so are
the work files.

## Runs in Temporal

| | |
|---|---|
| Namespace, task queue, workflow type | `default`, `clips` (any other queue begins with `clips-`), `ProcessClip` |
| Workflow id | `process-<clip id>` |
| Starting one | reuse policy "allow duplicate, failed only": a running or completed id is refused, and that is fine. Temporal may have forgotten the id (it keeps finished runs 24 h); then a new run starts, asks, and is told no |
| Its result | `{"outcome": "published"}`, `{"outcome": "refused", "reason": "too-long"}`, `{"outcome": "nothing-to-do", "reason": "already-published"}`: all three end as *completed*. The UI says "already published" for the last |
| Failed | only for a bug, or an error that repeating can't cure |
| Steps | 1 ask (`start`), 2 check (probe), 3 cut, 4 transcode each (piece, quality), the sound and the still, 5 report `published`, 6 remove `work/<clip id>/`. What becomes of 6 doesn't change the result |
| When something is away | storage, video-service: again for up to 24 h, at most `RETRY_PAUSE_MAX` apart, then `gave-up`; if even that can't be reported the run fails, and `waiting` gets it started again, five runs at most. A file ffmpeg refuses: 3 tries for a piece, none for the check |
| One clip at a time has | at most 12 pieces waiting or running |

**Pieces.** Every 4 s of the clip is one piece, and a remainder of at least 1 s is one more (a shorter one belongs to the piece before):
12 s → 3, 60 s → 15, 90 s → 23 pieces. (Exactly: 4 s in whole pictures, 4.004 s at 23.976 a second; `docs-media.md`.) `pieces.total` is pieces × qualities, so 9, 45, 69. Sound and still aren't counted.
**`tries`** counts the times transcoding a piece was started, the first included: a piece a killed worker had is 2 when done.

## Error codes

Every error is a ProblemDetail (`application/problem+json`) with a `code`. Programs read the code, people the detail. A
message never repeats a value that was sent.

| Code | Status | From | When |
|---|---|---|---|
| `invalid-request` | 400 | any | the body, a header or a parameter is wrong; `errors: [{field, message}]` |
| `path-not-plain` | 400 | any | dot segments, `;`, encoded dots; at the gateway also `//`, and any `%` under `/api` |
| `not-found` | 404 | any | no such thing, or not yours |
| `method-not-allowed` | 405 | any | |
| `body-too-large` | 413 | any | over 64 KB; at video-service's `/internal` over 256 KB, because the report on an hour-long clip has every piece |
| `unsupported-media-type` | 415 | any | |
| `headers-too-large` | 431 | any | from Tomcat, before our code |
| `unexpected` | 500 | any | a bug; the log has it |
| `busy` | 503 | any | too many requests at once (refused before anything else, so without `X-Trace-Id`; at the gateway also more than one service's share, which `service` then names), or a lock, a query or a free connection took too long. Nothing was done: send it again |
| `database-unavailable` | 503 | video-service | |
| `storage-unavailable` | 503 | video-service | nothing was changed |
| `positions-unavailable` | 503 | video-service | Redis isn't answering, so the position wasn't saved |
| `temporal-unavailable` | 503 | processing-service | |
| `caller-unknown` | 401 | services | see "Caller tokens" |
| `caller-not-allowed` | 403 | services | see "Caller tokens" |
| `upstream-unavailable` | 502 | gateway | `service` names who couldn't be reached |
| `upstream-timeout` | 504 | gateway | `service` names who didn't answer in 10 s |
| `not-signed-in` | 401 | gateway | see "Who is calling" |
| `person-unknown` | 401 | video-service | nobody has this id |
| `makers-only` | 403 | video-service | |
| `too-many-unfinished` | 409 | video-service | three already |
| `different-file` | 409 | video-service | the fingerprint isn't the announced file's |
| `part-not-stored` | 409 | video-service | send the part again |
| `parts-missing` | 409 | video-service | `missing` has their numbers |
| `upload-finished` | 409 | video-service | it is a clip now: look at `/api/clips/{id}` |
| `clip-ready` | 409 | video-service | internal |
| `clip-not-processing` | 409 | video-service | internal |

Every 503 has `Retry-After`.

## When something is down

| Down | What answers | What the page says |
|---|---|---|
| processing-service, Temporal | `steps`: 502/504 `upstream-…` with `service`, or 503 `temporal-unavailable`. Everything else as always | `uploaded`: "Uploaded. Processing starts when it is back." `processing`: the map as it was, and "Processing isn't answering" |
| storage | opening an upload, its state, reports, finish: 503 `storage-unavailable` within 8 s. The edge: what it has, 200; the rest 502 or 504. `steps`: `trouble.what` = `storage` | upload: "Storage isn't answering, nothing was uploaded." Player, after 3 tries of a file (about 15 s): "This clip can't be loaded right now." Map: "Storage isn't answering. This goes on by itself when it is back." |
| Redis | `position`: 503 `positions-unavailable`. `viewings`, `positions`, `clips/{id}`: from Postgres, with a fact | "Your position isn't being saved right now", from the first report that fails until one is saved |
| Postgres | 503 `database-unavailable`, also from `viewings`. `clips/{id}` and `watch` while Redis has the clip: 200. `position` while Redis has the position: 200 | what is playing plays on |
| video-service | 502/504 at the gateway; `steps`: `trouble.what` = `video-service` | |

**Readiness** means "can do its job": the database for video-service, Temporal for processing-service. Storage and Redis
aren't in it: while storage is away `/api/system/health` stays UP.

## Timeouts

Each layer is longer than the one inside it. From PLAN.md, "Timeouts".

| Call | Limit | Tries |
|---|---|---|
| browser → gateway | 12 s; a part to the upload door: given up after 30 s in which no byte moved, however long it takes in all; once all of it is handed to the system, after 2 min without an answer | the page shows a button; parts are sent again by themselves, 3 times |
| gateway → services | 1 s to connect, 10 s | none |
| video-service → storage | 2 s a try, 5 s in all; putting the file together: 8 s, then 202 | the SDK's |
| video-service → Redis, a database connection | 500 ms, 1 s | none |
| processing-service → video-service | 1 s + 2 s | Temporal's |
| processing-service → storage, one file | 2 min | Temporal's |
| processing-service → Temporal (events, steps) | 3 s | storage sends the event again |
| the relay → processing-service | 2 s + 10 s | storage sends the event again |
| the edge → storage | 2 s + 10 s between bytes | none |
| a step without a sign of life | 10 s | Temporal's, elsewhere |

**Polling by the page:** a clip that is `finishing`, `uploaded` or `processing`: itself and its steps every second. My bench: the list every 2 s while a clip on it is in progress. The shelf:
`/api/positions` every 3 s, `/api/shelf` every 10 s. Nothing while the tab is hidden; at once when it is shown again.

## Facts

What the backend says it did, for the "Behind the scenes" panel: `{key, text}`, in a `facts` list on the answer. The text is
ready to show; the UI may pick an icon by key. Never a token, a signed address, a storage key's secret or another person's
position.

| Key | From, on | Text, for example |
|---|---|---|
| `details-from-cache` | video-service, `clips/{id}` | "clip details from cache, version 6" |
| `details-from-postgres` | video-service, `clips/{id}` | "clip details from Postgres, now cached, version 6", "… from Postgres: Redis isn't answering" |
| `straight-to-storage` | video-service, `finish`, and the maker's `clips/{id}` | "41.2 MB went straight to storage; our services handled 11 small requests" (those that named this upload, counted in its row) |
| `finishing` | video-service, `finish` | "storage is still putting the file together; we look again every 10 s" |
| `position-saved` | video-service, `position` | "position saved in Redis; in Postgres within 5 s" |
| `position-late` | video-service, `position` | "report ignored: report 12 of this viewing was here first" |
| `position-superseded` | video-service, `position` | "report ignored: viewing 12 is newer than 11" |
| `position-from-redis`, `position-from-postgres` | video-service, `viewings`, `positions` | "position from Redis", "position from Postgres: Redis isn't answering" |
| `announced` | processing-service, `steps` | "storage announced the file 4.9 s after it was complete", "nobody announced this file: found by asking video-service" |
| `announced-again` | processing-service, `steps` | "announced again 2 times: already under way, ignored" (while the instance that heard it lives; not kept) |
| `pieces` | processing-service, `steps` | "45 pieces, 47 tries: 2 were running when a worker died" |
| `waiting-for` | processing-service, `steps` | "storage isn't answering; the next try is at 14:03:22" |

The UI adds its own from what it sees: the edge's `X-Cache-Status`, the quality and bandwidth hls.js measured.

## Names QA relies on

| Where | Names |
|---|---|
| Containers | `showcase-youtube-<service>-1`: `gateway`, `video-service`, `processing-service`, `postgres`, `redis`, `rustfs`, `storage-events`, `edge`, `temporal`, `jaeger`; `storage-setup` has ended |
| Database `videos` | `people`, `benches`, `clips` (`id`, `maker`, `status`, `version`, `title`, `size_bytes`, `fingerprint`, `uploaded_at`, `ready_at`, `length_seconds`), `upload_parts` (`clip_id`, `part`, `etag`, `bytes`), `positions` (`person`, `clip_id`, `viewing`, `ordering`, `position`, `reported_at`), sequence `viewings`; as `postgres` with `POSTGRES_PASSWORD` |
| Logs | the edge: one JSON line per piece and per part (edge.md, storage.md); the relay: one per event, with the answer |

From inside, because storage isn't published under `run.sh up` (all tried, with the infra):

```bash
# what storage has (the rustfs container has curl, and the administrator's key in its environment)
docker exec showcase-youtube-rustfs-1 sh -c 'curl -s --aws-sigv4 aws:amz:us-east-1:s3 \
  --user "$RUSTFS_ACCESS_KEY:$RUSTFS_SECRET_KEY" "http://localhost:9000/clips?list-type=2&prefix=media/<clip id>/"'
# storage's event once more, through the relay: prints the status
sed "s/6f1c9d3e-2b4a-4c8d-9e0f-1a2b3c4d5e6f/<clip id>/g" contracts/examples/storage-event.json |
  docker exec -i showcase-youtube-rustfs-1 sh -c 'curl -s -o /dev/null -w "%{http_code}\n" -H "Content-Type: application/json" \
  -H "Authorization: Bearer $RUSTFS_NOTIFY_WEBHOOK_AUTH_TOKEN_PROCESSING" --data-binary @- http://storage-events:8080/storage-events'
# runs
docker exec showcase-youtube-temporal-1 temporal workflow list --query 'WorkflowId="process-<clip id>"' -o json
docker exec showcase-youtube-temporal-1 temporal workflow delete --yes --workflow-id process-<clip id>    # takes 3 s to a minute: wait until
                                                  # `temporal workflow describe --workflow-id …` says "workflow not found"
# requests that video-service refused because nobody known sent them (J8: the playlist's address)
docker exec showcase-youtube-redis-1 wget -qO- http://video-internal:31151/actuator/prometheus | grep 'http_server_requests_seconds_count.*status="401"'
```

**`data-testid`s** are between the UI and QA: `switcher`, `shelf`, `pick-up-<clip id>`, `clip-<clip id>`, `clip-status` (with
`data-status`), `player` (the video element), `quality-trail` (each stretch inside it with `data-quality`, `data-from`, `data-to` in seconds), `quality-choice`, `carried-on`, `position-not-saved`, `cant-load`,
`upload-file`, `upload-title`, `upload-summary`, `upload-start`, `part-<n>` (with `data-state` = `waiting`, `sending`, `sent`),
`unfinished-<clip id>`, `not-the-same-file`, `piece-<quality>-<n>` (`n` from 1, like the parts; with `data-state`, `data-tries`), `step-<step>`, `refusal`,
`processing-away`, `storage-away`. The UI may add more, not rename these.

## Sample clips

`run.sh up`, once everything is healthy and when `clips` has no row: four clips made with processing-service's own image
(it has ffmpeg), uploaded through the public API as Mara and Tomas, two each, in the background; `up` doesn't wait. Titles say
what they are: "Test pattern, 90 s", "Colour bars, 20 s", "Mandelbrot zoom, 30 s", "Cellular automaton, 12 s". The integrator
writes it, next to `run.sh`.

## The journeys against this

| Journey | Possible and observable through |
|---|---|
| J1.1 | Ines: `shelf`, `clips/{id}` 404. Mara: `steps` (9 pieces, 9 tries), then the clip's `processing`. Bytes: the page's requests |
| J1.2–1.4 | `watch`, the edge's answers and `X-Cache-Status`, its log. Alter a token's **first** character (edge.md says why not its last) |
| J1.5 | `watch.qualities[0].width` = 720 |
| J2.1–2.3 | `PUT …/parts/4` lost in the browser; `bench/clips` `unfinished`; fingerprint compared before any request; `uploads/{id}` `stored` = 1–4; the door's log names the parts sent |
| J2.4, 2.5 | `finish` 202 twice; `workflow list` has one; Tomas: 404 |
| J3 | the page's requests, `quality-trail`, the edge's log; clip A made as in `docs-media.md`, or 480p fits into 1.2 Mbit/s |
| J4.1–4.4 | `positions`, `viewings.startAt`, `position` → `superseded` |
| J4.5, 4.6 | 503 `positions-unavailable`; `positions` from Postgres; Redis empty after its start: the next report finds the row in Postgres first |
| J5 | status `uploaded` with `steps` 502; the relay's 204s; run result `nothing-to-do`; `LastModified` in storage's list |
| J6 | `steps` every 250 ms; `pieces.tries`; one run |
| J7 | the edge's HITs and 504; `storage-unavailable`; `trouble`; health stays UP |
| J8 | `refusal` (`not-a-video` for the text **and** the playlist, `too-long`, `picture-too-large`; the last needs a *video* of 4000×3000); no `media/` files; the 401 counter; 400 on `sizeBytes`; 413 at the door, `uploads/{id}` without the part |

## Decided here (the plan left it open)

- Three caller tokens and the event token: one per caller **and callee**, as in the other apps (the plan counts "the gateway's" as one).
- `uploads/{id}/addresses` hands out at most 20 at a time, and wants the fingerprint: so another file is refused by the server too,
  not only by the page.
- The finished run is kept with the clip in the same shape as `steps`, so the page has one piece map.
- A run asks first, so `steps` answers 404 until video-service has said whose clip it is.
- A position is worth picking up from 3 s in to 5 s before the end (positions.md).
- Storage reads need a secret header from the edge, so `media/` isn't open even inside the network (storage.md).
- `waiting` lists `processing` clips too: if Temporal lost a run, it is started again.
- `refused` is accepted for a clip that is `processing`, and once more for one that is `refused` already; from any other status but `ready`
  it is 409 `clip-not-processing`.
- A clip's `stillUrl` stays the same for 10 minutes, so that browsers can cache the picture; it is therefore valid for 6 hours to 6 hours 10.
- Opening an upload takes an `Idempotency-Key` (added after the UI was built: Chrome repeats a `POST` by itself when a reused connection breaks
  before the answer, which left two unfinished uploads).
