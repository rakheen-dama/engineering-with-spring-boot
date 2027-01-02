# Plan: instagram

Sources: three finished lessons, read at `8a5add70`: `system-designs/news-feed` (feeds, follows, posts), `engineering-patterns/blob-storage` and `system-designs/youtube` (uploads,
video), `system-designs/news-aggregator` (pictures in several sizes behind an edge). Requirements: Hello Interview's Instagram breakdown (paid; credited, never copied).
Status: **approved by the user on 2027-01-02** with the three recommendations (Decisions). No lesson called instagram exists; the user chose to build without one.

**Scope of this pass:** code, Docker Compose, QA on Compose. Kubernetes, Helm and `DEPLOYMENT.md` only on the user's word.
The gaps were found by reading, not by running the lessons.

## Product

**Halfstop** (a working name, not checked for clashes) is a photo and video sharing app. People post one photo or one video with a caption, follow others (one way), and scroll a feed of what
those they follow have posted, newest first. Somebody on a phone, often on a poor connection. Out of scope, as in the source: likes, comments, search, stories, live video, private accounts.

**Requirements:** a feed page within 500 ms; a finished post in its followers' feeds within a minute (the source allows two); photos up to 8 MB, videos up to 4 GB in production (locally
200 MB and 90 s); available rather than consistent.

## Choices

| Concern | Options compared | Kept | Why | Switch to … if |
|---|---|---|---|---|
| Building a feed | on-read ❌ / precomputed | precomputed, on-read as the fallback | news-feed ep 3: 2 requests a page against 1,002 at 1,000 follows | – |
| Cursor | timestamp ❌ / post id | post id, a UUIDv7 | ep 2 | – |
| Where feeds live | list ❌ / entries; the source: a Redis sorted set | an item per entry in DynamoDB | ep 5: a repeated message changes nothing, a restart loses nothing | reads must be faster: Redis with a log |
| Very popular accounts | push ❌ / hybrid; flag per follow ❌ / per account | fetched on read; the flag on the account | ep 7, 7b | – |
| Fan-out | inline ❌, after-save ❌ / stream; whole ❌ / chunks | change stream, SQS, chunks of 500 | ep 4, 4b, 6 | – |
| New follows, absent readers | nothing ❌ / backfill; everyone ❌ / active-only | backfill, active-only | ep 8, 9 | – |
| A viral post | none ❌, sharded ❌ / redundant; day ❌ / staleness | three Redis copies, a minute | ep 10, 10b | – |
| follow-service down | fail ❌ / partial | a partial feed | ep 11 | – |
| Uploading | proxy; client callback ❌ / storage event; single PUT ❌ / parts | signed parts straight to storage, storage reports the end | blob-storage ep 3, 5; youtube ep 5 | – |
| Photos | original only ❌ / several sizes | WebP and JPEG, 320, 640 and 1080 wide; the browser picks | the source's best option; news-aggregator ep 7 | – |
| Videos | one file ❌ / adaptive; one job ❌ / a task per piece | HLS in 720p, 480p, 240p, on Temporal | youtube ep 2 to 4b | – |
| Serving media | storage ❌ / edge | an nginx edge; what an address holds never changes, so it is kept for a year | news-aggregator ep 7b, youtube ep 8 | private accounts: signed addresses |

**Dropped:** every ❌ option, option property and one-implementation interface, test hooks, `/internal/stats`; youtube's saved positions, its Postgres and its signed watching addresses (every post is public).

**Started from `showcase/youtube`, not its lesson,** for uploading and processing: 17 gaps are already closed there (its ORIGIN.md). Copied and reshaped, never imported.

## New here, proven by no lesson

1. **A post exists only when its media is ready.** The source writes the post first and marks its media pending. Our feeds are sorted by post id, which holds its time: a video that takes three
   minutes would land below what readers have scrolled past. So an upload is a **draft** with an id of its own. When the media is ready, one DynamoDB transaction closes the draft
   (condition: still open) and writes the post, whose id is made then. Said twice, it is done once, with the same post id in the answer.
2. **No metadata in a published photo.** Made anew from its pixels, rotation applied first, EXIF and GPS gone.
3. **Something shows at once.** A post carries its width, height and a tiny blurred preview (a data URI of at most 1 KB), so nothing jumps and nothing is blank.
4. **Unfollowing.** See Decisions.

## Gaps to close (each with a test that fails first)

1. Posting has no idempotency key: a repeated request makes a second post.
2. `X-User-Id` is believed from outside, and `/internal/**` has no check. Only the gateway sets the identity; a caller token per link.
3. DynamoDB Local and ElasticMQ keep everything in memory: `down` loses it. Both get a volume.
4. Two instances of post-service or follow-service both relay the whole stream. A lease per shard, kept with the position.
5. An outage of about five minutes sends messages to the dead letters for good. An outage isn't a failure: the message is tried again for hours; only one that can't be read goes there.
6. A store that is down answers 500 instead of 503, and services can't start without it.
7. Nothing limits concurrent requests; a frozen neighbour can take the rest down.

## Shape

| Service | Owns | Why it is separate |
|---|---|---|
| **gateway** | – | UI, identity, limits, the only public API |
| **post-service** | DynamoDB `posts`, `drafts`; the three Redis caches | the reads of a viral post. Uploads stay here, so that draft to post is one transaction |
| **follow-service** | DynamoDB `follows`, `accounts` | the graph |
| **feed-service**, api and worker | DynamoDB `feed-entries`, `readers`; the queues | read-heavy; two roles of one image that scale apart |
| **processing-service** | its runs in Temporal, the published files | opens strangers' files with ffmpeg; much CPU; no way out to the internet |

Infrastructure: DynamoDB Local 3.3.2 (an access key per service, no `-sharedDb`), ElasticMQ 1.7.1, Redis 8.12.1 x3, RustFS 1.0.7, nginx 1.30.9 (edge, upload door, event relay), Temporal's dev server
1.10.1, Jaeger 2.23.0. No Postgres: drafts are single rows with conditions, which DynamoDB does, and one kind of database is enough.

**Production defaults the feed services lack:** OpenAPI, validation, ProblemDetails with a `code`, JSON logs, `X-Trace-Id`, management ports, `RequestLimit`, `PlainPaths`, `UiFiles`, Retry-After.

## Screens

- **Feed:** endless, newest first; "3 new posts" at the top; video plays muted when it is in view; a notice when the feed is partial.
- **New post:** a file, a caption, progress, going on after a break.
- **My drafts:** uploading, processing (with pieces for video), refused with the reason in plain words.
- **Profile:** grid, counts, follow and unfollow. **People:** whom to follow.
- A **person switcher** stands in for signing in (`DEMO_PEOPLE`, off by default).
- **Behind the scenes:** calls with trace links; the feed stored, built or partial; entries read; which cache node; which size the browser chose, edge hit or miss; how many feeds a post was copied to.

## Ports and memory

31100 gateway; 31101 to 31104 post, follow, feed, processing; 31121, 31142, 31143 Redis; 31123 upload door; 31126, 31127 Temporal and its UI; 31130, 31131 Jaeger UI and OTLP; 31140 edge; 31141 storage's API;
31144 DynamoDB; 31145 SQS; 31150 to 31154 management; 31190 Vite.

| Container | Limit (heap) |
|---|---|
| gateway | 448 MB (192) |
| post-service | 512 MB (224) |
| follow-service | 384 MB (128) |
| feed-api, feed-worker | 448 MB each (192) |
| processing-service | 1,408 MB (256, and ffmpeg twice; 1,280 at first, which the worst case filled to 1,230) |
| dynamodb | 768 MB (256) |
| jaeger | 512 MB |
| rustfs, temporal | 384 MB each |
| edge with the upload door | 256 MB |
| redis x3 | 64 MB each |
| sqs | 128 MB |
| event relay | 32 MB |
| **Sum** | **about 6.2 GiB; 1.95 GiB in use after the first measurements** |

## Deployment shape (second pass)

Production: DynamoDB, SQS, S3 and a CDN. feed-api, feed-worker and processing-service scale; post- and follow-service too, one of each holding a shard's lease at a time.

## Decisions (2027-01-02)

**By the user:** (1) build directly, without a lesson first; (2) unfollow is in, deleting a post is out and named as a known limit; (3) one photo or one video per post.

**By the orchestrator, where the plan left it open:**
- **Unfollow.** The follow goes and the count falls in one transaction; the celebrity flag stays. The change stream sends `unfollowed` to `feed-follows`. A worker then deletes that author's entries from that reader's
  feed, and does it a second time two minutes later, for a fan-out that had read the followers just before. Every handler of a follow or an unfollow asks follow-service first (consistent read) how things stand
  **now** and does nothing if that has changed, so the order of messages doesn't matter. Deleting entries makes no hole: the feed is still complete for whom the reader follows, and the floor stays.
  The page hides the author at once. Known limit: a fan-out that is repeated more than two minutes later can leave one post there.
- **Outages and dead letters.** A handler that can't reach a neighbour or a store hides its message for 2, 4, 8, then 10 s (15 at first; changed for J6's limit), and goes on for hours (`maxReceiveCount` 1,000, the most SQS takes). A message that can't be read
  goes to `feed-dead-letters` at once, sent there by the worker.
- **Draft ids** come from the person and their `Idempotency-Key`, so a repeated announcement finds the first one.
- **Photos and videos wait in separate queues,** so a photo never waits behind a video.
- **Kinds of photo:** JPEG, PNG and WebP. HEIC is refused with a sentence that says what to do.
- **Local values:** popular from 50 followers (10,000 in production); 60 seeded followers for one account.
- **J4 gains a step for unfollowing,** which the approved draft had left untested.

**After reading the contracts (2027-01-02):** originals of posts are kept privately (the contract had them deleted); the longest pause of a message is 10 s. Everything else marked "Decided here" in `contracts/` stands.
**To measure as soon as it runs:** J1.1 (14.1 s of 15 by the sums; 5.5 s of it is storage's own delay) and J5.1 (16.6 s of 20).

### What the risk checks said (2027-01-02, once each, throwaway containers)

1. **DynamoDB Local on a volume:** after SIGKILL and a new container the rows were there, the stream had the same address and shard, and reading on from a saved position gave exactly the records after it. 98 MiB in use.
2. **ElasticMQ with `messages-storage`** (`WRITE_DELAY=0`): after SIGKILL the queue, its timeout, the waiting message and the one in flight were there; the latter came back after its 30 s. 22 MiB in use.
3. **ffmpeg 7.1.6 (Debian):** writes WebP; orientations 1, 3, 6 and 8 come out upright in both formats, checked by the corners' colours; no EXIF block left.
   Not tried: the mirrored orientations, PNG and WebP with EXIF, CMYK, 16-bit and animated files. processing-service's tests cover them.

## ACCEPTANCE.md

The approved draft, in the form of uber's, is in [ACCEPTANCE.md](ACCEPTANCE.md).
