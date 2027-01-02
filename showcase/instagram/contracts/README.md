# Contracts

What Halfstop's parts promise each other. `PLAN.md` says what and why; this folder says exactly how, so that every part can be built without talking. Where the plan left something open, it was decided here ("Decided here"). Nothing is shared as Java: each service has its own records.
Request fields that aren't listed are refused; everybody ignores answer and message fields they don't know.

| File | What | For |
|---|---|---|
| `openapi/public-api.yaml` | `/api` at the gateway | all |
| `openapi/internal-api.yaml` | what services ask each other, and storage's event | post-, follow-, feed-, processing-service |
| `drafts.md` | from a file to a post: every status, who may move it, what a repeated call answers, what finds a lost message | post-service, processing-service, UI |
| `feeds.md` | fan-out, following and unfollowing, a page, partial pages, how the page learns of new posts | feed-service, UI |
| `media.md` | limits, the upload door, published files, the edge, the workflow and its failures | processing-service, post-service, UI, edge |
| `dynamodb.md` | every table, key, index, condition and transaction; the relay's lease | post-, follow-, feed-service, QA |
| `events.md` | the three queues, retries and dead letters, storage's event | the same, and processing-service |
| `redis.md` | the three copies of read posts | post-service |
| `schemas/`, `examples/`, `vectors/` | JSON: test your code against them | all |

`ContractsTest` and `VectorsTest` (`g.sh :instagram:e2e-tests:contractsTest`, seconds, no containers) check that all of this parses, that the examples fit, that the vectors hold, and that the tables below are the code's.

## Who owns what

The gateway sends each path to one service, **unchanged** (except the docs).

| At the gateway | Goes to | Who may |
|---|---|---|
| `/api/people`, `/api/people/{personId}`, `/api/people/{personId}/follow` | follow-service | a person |
| `/api/people/{personId}/posts`, `/api/posts/{postId}` | post-service | a person |
| `/api/drafts`, `/api/drafts/{draftId}`, `/api/drafts/{draftId}/upload`, `/api/drafts/{draftId}/addresses`, `/api/drafts/{draftId}/parts/{part}`, `/api/drafts/{draftId}/finish` | post-service | the draft's owner, else 404 |
| `/api/drafts/{draftId}/steps` | processing-service | the draft's owner, else 404 |
| `/api/feed`, `/api/feed/newest`, `/api/posts/{postId}/copies` | feed-service | a person |
| `/api/docs/<service>` | that service, as `/v3/api-docs` | anyone |
| `/api/meta`, `/api/system/health`, `/api/docs/gateway`, `/swagger-ui/**` | the gateway itself | anyone |
| anything else under `/api` | nobody: 404 `not-found` | – |
| the rest | the UI's files from the jar; a path that isn't a file gets the page | – |

`/internal/**` and `/storage-events` are never routed. feed-service's paths go to feed-api; no route leads to feed-worker. A route's id is `<service>:<what>`.

| Data | Owner |
|---|---|
| drafts, posts, the copies of read posts | post-service |
| who follows whom; names, counts, who is popular | follow-service |
| which post is in whose feed, when each reader was last here; the queues | feed-service |
| runs, the work files and the published files | processing-service |
| the uploaded file | post-service lets it in, processing-service reads it, and removes it when it is refused |

**The page's needs from the gateway:** a Content-Security-Policy with `connect-src 'self'` and the two bases, `img-src 'self' data: blob:` and the edge, `media-src blob:` and the edge, `worker-src 'self' blob:` (hls.js); no cache outside `/assets`.

## Who is calling

**The switcher stands in for a sign-in.** The UI sends `X-Acting-As`: a person's id. In the gateway one class (`PersonSwitcher`) turns it into who is calling; a verified token would replace that class. It knows the five people below and nobody else, so a service behind it can take whoever calls for somebody. *(Decided here: without asking follow-service, which
may be down.)* Anyone who can open the page can act as anyone, which is the stated limit.

| | |
|---|---|
| The demo is off, or the header is missing, sent twice or not `[a-z][a-z0-9-]{1,31}` | gateway: 401 `not-signed-in` |
| An id that isn't one of the five | gateway: 401 `person-unknown`. So is a caller without an account, at follow-service |
| Somebody else's draft | 404 `not-found`, as if it weren't there |

On every route the gateway drops what the client sent as `X-Acting-As`, `X-User-Id`, `X-Caller-Token`, `Cookie` and `Authorization`, and sets `X-Caller-Token` and, where somebody is needed, `X-User-Id`. A service believes `X-User-Id` because only the gateway's token opens its `/api`; missing where it is needed, it is a 400. *(Gap 2.)*

### The people

| Id | Name | |
|---|---|---|
| `ana` | Ana | |
| `ben` | Ben | |
| `cleo` | Cleo | |
| `dan` | Dan | |
| `the-gallery` | The Gallery | 60 seeded followers, `fan-01` to `fan-60`, so it is popular |

With `DEMO_PEOPLE=true` follow-service puts these accounts in at its start, in the background and again until it works: an account only if it isn't there, and the 60 follows in the way any follow is made, so that the counts and the flag are right. Saying it again changes nothing, and nothing a visitor did is undone. The fans aren't `listed`:
the People page and the switcher show the five. Nobody else follows anybody at first. The variable is off by default, in both services; without it there are no accounts at all (signing up isn't part of this app).

**Names** come from follow-service. Posts carry only ids; while it is away the page uses the names it has, `/api/meta`'s, or the id.

## Caller tokens

One secret per caller and callee, compared in constant time, in `X-Caller-Token`. None or an unknown one is 401 `caller-unknown`, a known caller on a path that isn't its own 403 `caller-not-allowed`. **A path without a rule is refused** (`web/CallerRules`), so add the rule with the path. Management ports need none, and no route reaches them. *(Gap 2.)*

| Variable | Callee | Opens |
|---|---|---|
| `GATEWAY_TO_POST_TOKEN` | post-service | `/api`, `/v3/api-docs` |
| `FEED_TO_POST_TOKEN` | post-service | `/internal/posts`, `/internal/authors` |
| `PROCESSING_TO_POST_TOKEN` | post-service | `/internal/drafts` |
| `GATEWAY_TO_FOLLOW_TOKEN` | follow-service | `/api`, `/v3/api-docs` |
| `FEED_TO_FOLLOW_TOKEN` | follow-service | `/internal/people` |
| `GATEWAY_TO_FEED_TOKEN` | feed-service | `/api`, `/v3/api-docs` |
| `GATEWAY_TO_PROCESSING_TOKEN` | processing-service | `/api`, `/v3/api-docs` |
| `STORAGE_EVENTS_TOKEN` | processing-service | `/storage-events`; storage can only send it as `Authorization: Bearer <token>` |

## Error codes

Every error is a ProblemDetail (`application/problem+json`) with a `code`; `detail` is the text here. Programs read the code, people the detail. Nothing repeats a value, path or method that was sent.

| Code | Status | From | Text |
|---|---|---|---|
| `invalid-request` | 400 | any | Something in the request is not right. *(and `errors: [{field, message}]`)* |
| `path-not-plain` | 400 | any | This address can't be used. |
| `not-signed-in` | 401 | gateway | Choose who you are first. |
| `person-unknown` | 401 | gateway, follow-service | Nobody has this name here. |
| `caller-unknown` | 401 | services | Unknown caller. |
| `caller-not-allowed` | 403 | services | This caller may not do this. |
| `not-found` | 404 | any | There is nothing here. |
| `method-not-allowed` | 405 | any | This can't be done here. |
| `too-many-drafts` | 409 | post-service | You have 10 unfinished uploads. Finish or discard one first. |
| `different-file` | 409 | post-service | This isn't the same file. |
| `part-not-stored` | 409 | post-service | This part didn't arrive whole. Send it again. |
| `parts-missing` | 409 | post-service | Some parts haven't arrived yet. *(with `missing`: their numbers)* |
| `draft-finished` | 409 | post-service | This upload is finished already. |
| `draft-closed` | 409 | post-service | This draft is closed. *(internal; with its `draftStatus`)* |
| `draft-not-uploaded` | 409 | post-service | This draft's file isn't complete. *(internal; with its `draftStatus`)* |
| `body-too-large` | 413 | any | The request is too large. |
| `unsupported-media-type` | 415 | any | Send JSON. |
| `headers-too-large` | 431 | any | The request's headers are too large. |
| `unexpected` | 500 | any | Something went wrong on our side. |
| `upstream-unavailable` | 502 | gateway | A part of Halfstop can't be reached. *(with `service`)* |
| `busy` | 503 | any | Too much at once. Try again shortly. |
| `database-unavailable` | 503 | post-service, follow-service, feed-service | The database isn't answering. Try again shortly. |
| `storage-unavailable` | 503 | post-service | Storage isn't answering. Try again shortly. |
| `posts-unavailable` | 503 | feed-service | The posts can't be loaded right now. |
| `temporal-unavailable` | 503 | processing-service | Processing isn't answering. Try again shortly. |
| `upstream-timeout` | 504 | gateway | A part of Halfstop took too long. *(with `service`)* |

Every 503 has `Retry-After: 1`. `busy`: too many requests at once (refused before anything else and before anything is recorded, so without `X-Trace-Id`; at the gateway also more than one service's share, which `service` then names), or two writers of the same row who got in each other's way too often. Every call may be repeated.

## Requests at once

*(Gap 7.)* The gateway takes 200 at once, of which one service may hold 45, and at most 36 of these for requests with a body: with all four standing still, 20 are left for what the gateway answers itself. Files have places of their own beside the 200: 30 for the page, 60 for its assets, 10 for Swagger UI, so whoever fetches files without reading them shuts nobody out of anything else. Each service takes 100. One more is 503 `busy` at once. Bodies: 16 KB at most everywhere, but 40 KB for `POST /internal/authors/posts`, whose 1,000 ids can need more than 16; files never come through here. The gateway gives a body 6 s (a last silence can make it 11), and the exchange with a service, the body included, 12 s: so a slow sender is never taken for a slow service.

## When something is down

| Down | What answers | What the page says |
|---|---|---|
| follow-service | feed: what is stored, `partial`. Posting, profiles' grids. People and follow: 502/504. Fan-outs wait | "Some posts are missing right now"; on People and on counts "Not available right now" |
| post-service | everything of it: 502/504. Feed: 503 `posts-unavailable`. People | feed: what it has, and "Your feed isn't answering" |
| feed-api | feed: 502/504. The rest | the same |
| feed-worker | everything. New posts and follows wait in the queues | nothing |
| processing-service, Temporal | everything. Files wait, uploaded. `steps`: 502/504, or 503 `temporal-unavailable` | "Uploaded. We'll go on as soon as processing is back." |
| DynamoDB | 503 `database-unavailable` within 4 s, everywhere but at processing-service | what it has, and "isn't answering" |
| SQS | everything. Posts and follows wait in the tables' streams | nothing |
| a Redis server, or all | everything, from DynamoDB | nothing |
| storage | announcing, `upload`, reports, finish: 503 `storage-unavailable` within 8 s. The edge: what it has. Runs wait | upload: "Storage isn't answering. Nothing is lost, try again." |
| the edge | everything but files and uploads | previews instead of pictures; uploads wait with *Try again* |

**Readiness:** post-, follow- and feed-service: `dynamodb` (it answers, and the service's tables are there); processing-service: `temporal`; the gateway: itself. Redis, SQS and storage are in none. All services *start* whatever is down (gap 6). `/api/system/health` asks six: gateway, post-service, follow-service, feed-api, feed-worker, processing-service.

## Timeouts

| Call | Limit | Tries |
|---|---|---|
| page → gateway | 14 s; a part to the upload door: 30 s without a byte moving, 2 min for the answer | the page shows a button; parts again by themselves, 3 times |
| gateway → services | 2 s to connect, 10 s read | none |
| post-, follow-, feed-service → DynamoDB | 1 s to connect, 1 s a try, 3 s in all | the SDK's |
| everybody → SQS | 1 s to connect, 5 s; long polls 5 s more | the relay's, the worker's |
| post-service → Redis | 200 ms a command; connecting 2 s, beside the readers | none |
| post-service → storage | 2 s a try, 5 s in all; finishing 8 s in all | the SDK's |
| feed-service → follow-service, for a page | 200 ms to connect, 300 ms read | none |
| feed-service → post-service, for a page | 200 ms to connect; popular accounts' posts 300 ms, the posts 1 s, building 3 s | none |
| feed-worker → follow-, post-service | 1 s to connect, 3 s read | the message comes again |
| processing-service → post-service | 1 s to connect, 5 s read | Temporal's |
| processing-service → Temporal (events, steps) | 3 s | storage sends the event again |
| event relay → processing-service | 2 s to connect, 10 s read | storage sends the event again |
| edge → storage | 2 s to connect, 10 s between bytes | none |
| a name that couldn't be looked up | forgotten after 1 s (`networkaddress.cache.negative.ttl`), also for Temporal's client | – |
| stopping | workers finish the message they have (a long poll 5 s, a message 20 s); leases are given back | – |

**Polling by the page:** the feed every 3 s (`feeds.md`); a draft that is in progress every 2 s, a video's steps every 2 s, each while it is on the screen. Nothing while the tab is hidden, at once when it is shown again.

## Facts

What the backend says it did, for "Behind the scenes": `{key, text}`, in `facts` on the answer, ready to show. Never an address that is a permission, a token or another person's data.

| Key | From, on | Text, for example |
|---|---|---|
| `feed-stored` | feed-service, `feed` | "Stored feed: 20 entries read, 2 popular accounts asked" |
| `feed-built` | feed-service, `feed` | "Built on the spot from 4 accounts: the stored feed ended here" |
| `feed-first-visit` | feed-service, `feed` | "First visit in a while: 34 posts put into your feed" |
| `feed-partial` | feed-service, `feed` | "follow-service didn't answer: popular accounts may be missing" |
| `cache` | post-service, a post; feed-service passes it on | "Cache server 2 of 3: 18 posts found, 2 from DynamoDB", "No cache: 20 posts from DynamoDB" |
| `same-request` | post-service, announcing with 200 | "Same request again: this draft already existed" |
| `straight-to-storage` | post-service, a draft from `finishing` on | "41.9 MB went straight to storage, in 8 parts" |
| `one-transaction` | post-service, a draft that is `posted` | "Draft closed and post written in one transaction" |
| `copied` | feed-service, `copies` | "Copied to 3 feeds", "Popular account: copied to nobody, fetched on reading" |
| `announced` | processing-service, `steps` | "Storage announced the file 5.1 s after it was complete", "Nobody announced this file: found by asking" |
| `pieces` | processing-service, `steps` | "45 pieces, 46 tries: one was running when a worker died" |
| `waiting-for` | processing-service, `steps` | "Storage isn't answering; next try at 14:03:22" |

The page adds what it sees: the file the browser chose, its bytes, and the edge's `Server-Timing`.

## Where each gap is closed

| Gap | Service | The rule |
|---:|---|---|
| 1 | post-service, UI | `drafts.md`, "The draft's id"; `drafts.md`, "Announcing" |
| 2 | gateway, all services | "Who is calling", "Caller tokens" |
| 3 | compose | volumes for DynamoDB and the queues; `events.md`, "The queues" |
| 4 | post-service, follow-service | `dynamodb.md`, "The relay, in post-service and follow-service" |
| 5 | feed-service | `events.md`, "The workers" |
| 6 | post-, follow-, feed-service | `dynamodb.md`, first section; `database-unavailable`, above; "When something is down" |
| 7 | gateway, all services | "Requests at once" |

| New here | Service | The rule |
|---:|---|---|
| 1 | post-service, processing-service | `drafts.md`, "Ready" |
| 2 | processing-service | `media.md`, "The published files" |
| 3 | processing-service, UI | `media.md`, "The published files" |
| 4 | follow-service, feed-service, UI | `feeds.md`, "Following and unfollowing" |

## Names QA relies on

Containers: `showcase-instagram-<service>-1`: `gateway`, `post-service`, `follow-service`, `feed-api`, `feed-worker`, `processing-service`, `dynamodb`, `sqs`, `redis-1`, `redis-2`, `redis-3`, `rustfs`, `storage-events`, `edge`, `temporal`, `jaeger`; `storage-setup` has ended.

**Ports** (all on 127.0.0.1): 31100 gateway, 31101 post-service, 31102 follow-service, 31103 feed-service, 31104 processing-service (these four with `bootRun` only); management 31150 to 31154 in the same order; 31121, 31142, 31143 Redis; 31123 upload door; 31126 Temporal, 31127 its UI; 31130 Jaeger, 31131 OTLP; 31140 edge; 31141 storage's API
(with `run.sh infra` only); 31144 DynamoDB; 31145 SQS; 31190 Vite.

```bash
# who has a copy of a post (J5: nobody), with feed-service's key
AWS_ACCESS_KEY_ID=feedservice AWS_SECRET_ACCESS_KEY=local aws dynamodb scan --region eu-west-1 --endpoint-url http://127.0.0.1:31144 \
  --table-name feed-entries --filter-expression 'post_id = :p' --expression-attribute-values '{":p": {"S": "<post id>"}}'
# a person's posts (J3: one), with post-service's
AWS_ACCESS_KEY_ID=postservice AWS_SECRET_ACCESS_KEY=local aws dynamodb query --region eu-west-1 --endpoint-url http://127.0.0.1:31144 \
  --table-name posts --index-name by-author --key-condition-expression 'author_id = :a' --expression-attribute-values '{":a": {"S": "ben"}}'
# runs
docker exec showcase-instagram-temporal-1 temporal workflow list --query 'WorkflowId="media-<draft id>"' -o json
```

**The page:** `/` (feed), `/new`, `/drafts`, `/people`, `/people/<person>` (profile), `/posts/<post>`.

**`data-testid`s** are between the UI and QA: `switcher`; `feed` (with `data-source`, `data-revision`), `post-<post>` (with `data-author`), `caption`, `picture` (the `img`), `video` (with `data-playing`), `new-posts` (with `data-count`), `feed-changed`, `feed-partial`, `feed-end`, `feed-empty`, `not-answering`; `new-file`, `new-caption`, `new-post`, `part-<n>` (with
`data-state` = `waiting`, `sending`, `sent`), `go-on` (its file input), `not-the-same-file`; `draft-<draft>` (with `data-status`, `data-post` once posted), `pieces` (with `data-done`, `data-total`), `refusal`, `discard`; `person-<person>`, `follow`, `unfollow`, `followers`, `following`, `posts-count`, `grid`; `not-here` (a post that isn't there);
`behind-the-scenes`. The UI may add more, not rename these. `switcher` is a native `<select>` of the people's ids. *Post* leads to `/drafts`, where the `part-<n>` are. Whoever has left `/new` by then stays where they are, and a failure shows there as `not-posted`. *Finish* is asked again by itself (after 1, 2, 4, 8, 16, then every 30 s) for as long as the page is open; My drafts says so as `still-asking`. An upload that has stopped is said on every other screen as `unfinished-uploads` (with `data-count`): at once in the browser that sent it, after 2.5 minutes without a sign of life in another. The grid's tiles are `post-<post>` too, so look inside `feed` or `grid`. `discard` asks a second time for an unfinished upload, not for a refused draft. The second press counts after 0.5 s; until then the button is `aria-disabled`. While an upload of this page runs, choosing somebody else in `switcher` first opens `switch-sure`, with `switch-go` and `switch-stay`. One video plays at a time, the topmost in view, and none by itself with reduced motion.

**Samples:** the integrator's `samples.py`, through the public API, once everything is healthy: a few photos and short videos made with processing-service's image, then follows among the five. Only in an app nobody has used: none of the five follows anybody, and there is no draft and no post but the samples' own. Each sample has an `Idempotency-Key` of its own that never changes, so a run that was broken off goes on, and no sample is there twice. The follows come last: once they are there, it never does anything again. Journeys don't rely on any of it: each sets the follows it needs.

## The journeys against this

| Journey | Possible and observable through |
|---|---|
| J1 | the page's requests (bytes only to 31123); `new-posts`, `post-<post>`; every file named in the post, fetched from the edge and searched for EXIF; `picture`'s `currentSrc`; `X-Cache-Status` |
| J2 | `drafts` `processing`; `GET /api/posts/<draft id>` and the edge's `master.m3u8` 404; the order of `post-…` in the page |
| J3 | `draft-…` `uploading`; the door's log or the page's requests name the parts; `finish` 202 twice, same `postId`; `posts` by author |
| J4 | `revision`; the order of ids; `post-…` with `data-author="dan"`; `GET /api/feed` |
| J5 | `feed-entries` by `post_id`; `copies` with `popular: true`; `new-posts` of three pages |
| J6 | `GET /api/feed` with `partial: true` and its time; `feed-partial`; a draft that gets `posted` |
| J7 | `posts` by author; `feed-entries` by `post_id`; `post-…` once in each page |
| J8 | `refusal` (`not-a-photo`, `picture-too-large`, `too-long`); no `postId`; nothing under `media/` |

## Decided here (the plan left it open)

What a user notices:

- New posts don't push themselves in: "3 new posts" is there within seconds, and pressing it shows them. Nothing moves while somebody reads. A follow or an unfollow changes the feed by itself, if they are at its top.
- Nobody sees their own posts in their own feed, only on their profile.
- The uploaded original is kept in private storage once it is posted, and nobody can fetch it. A refused file is removed.
- Videos larger than 1920 × 1080 are refused (so 4K from a phone is), photos over 50 megapixels too. Small pictures are never enlarged.
- At most 10 unfinished uploads at a time; one without a sign of life for a day is discarded. A draft can be discarded while it uploads and after a refusal, not while it is processed.
- A caption has 0 to 2,000 characters, is written before the upload starts, and can't be changed afterwards.
- A profile counts up to 999 posts exactly, and says "1000+" from 1,000 on.
- Transparent pictures get a white ground, animated PNGs show their first picture, animated WebP is refused. Wide-gamut photos may look slightly paler (`media.md`).
- Posts older than 30 days are still there when scrolling; they take a little longer.

What only builders notice:

- `opening` and `discarded` are statuses nobody is shown; the move to `finishing` comes before storage is told.
- `revision` in `readers`, and a handler that asks how things stand **before and after** its work (`feeds.md`): without the second question, following again during a clearing out leaves a hole.
- `GET /api/feed/newest` answers ids, not a count: the page finds posts that came late.
- `fan-outs`, a third table of feed-service.
- The gateway knows the five people itself.
- One slot for photos, one for videos.

**Known limits:** signing in; posts can't be taken down or changed; the stored feed may keep one post of somebody who was unfollowed if something was away for over two minutes just then; a fan-out that waited more than about 2 h 45 min needs a person; SQS away for more than a day loses fan-outs; an upload that storage opened and we never noted (two
equal requests, one crash) stays in storage (in production, a lifecycle rule). Clocks of services are assumed to agree within a second.
