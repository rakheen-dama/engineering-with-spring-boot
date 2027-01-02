# Halfstop: a photo in every follower's feed within seconds

A photo and video sharing app, built as a product, with a UI and one-command startup. There is no lesson called instagram: it is put together from
what several lessons concluded ([ORIGIN.md](ORIGIN.md)), and adds what none of them has, such as a post that exists only once its media is ready.

People post one photo or one video with a caption, follow others, and scroll through what those have posted, newest first. Often on a phone, and often on a
poor connection: an upload that breaks off goes on where it was, a video gets coarser instead of stopping, and a slow video never ends up below what its readers have already seen.

> **Not for production as it is: there is no sign-in.** A switcher between five people stands in for one, and whoever can open the
> page can act as any of them. It is off unless `DEMO_PEOPLE=true` (which compose sets); then every call that needs a person is
> refused. One class in the gateway, `PersonSwitcher`, has to be replaced by one that checks a token from an identity provider.

| | | |
|---|---|---|
| ![The feed on a phone](docs/screens/feed.png) | ![A photo and its caption, before it is posted](docs/screens/new-post.png) | ![Three drafts: posted, refused, being made](docs/screens/drafts.png) |
| **Feed:** newest first, without an end | **New post:** one photo or one video | **My drafts:** what has become of each file |

![A profile with its grid](docs/screens/profile.png)
**Profile:** everything somebody has posted, and whether you follow them.

![Behind the scenes](docs/screens/behind-the-scenes.png)
**Behind the scenes,** on every screen: what the backend did, which file the browser chose and whether the edge had it, the last calls, and a link to each one's trace.

The pictures were taken by `qa/exploratory/screens.ts` on the running app. Everything in them was drawn by ffmpeg, so nobody's photo is in here.

## Run it

```bash
cd showcase/instagram
./run.sh up              # builds the images, starts everything, waits until ready, prints the URLs
./run.sh up --no-build   # the same with the images already there
./run.sh down            # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| Halfstop | http://localhost:31100 |
| API docs (every service) | http://localhost:31100/swagger-ui.html |
| Temporal (each file's run) | http://localhost:31127 |
| Jaeger (traces) | http://localhost:31130 |
| DynamoDB, SQS | http://localhost:31144 (access keys `postservice`, `followservice`, `feedservice`; region `eu-west-1`), http://localhost:31145 |

Needs Docker, Python 3 (for `run.sh`), a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`).
Only one showcase app runs at a time: `up` refuses while another is running and names it; `./run.sh up --replace` stops it first.

**Samples.** An empty app gets six photos and three short videos, and some of the five follow each other, within a minute or two of `up` and without holding it up
(`build/samples.log` says how far it is). `samples.py` draws them with ffmpeg's own test sources and posts them the way the page does.

**Try it:** open the page as Ana and leave it open. In a second browser, as Ben, post a photo of your own: seconds later Ana reads "1 new post". Post a video, and while
it is being made post a photo as Cleo: the video comes out *above* it. Close the tab in the middle of an upload, come back and choose the same file: only the rest is sent. Then post
something that isn't a photo. *Behind the scenes* says what happened each time.

## Architecture

```mermaid
flowchart LR
  B[The page] -- page, /api --> GW[gateway :31100]
  B -- the file, in parts --> D[upload door :31123]
  B -- photos, pieces of video --> E[edge :31140<br/>keeps what it has served]
  GW --> PS[post-service<br/>drafts, posts]
  GW --> FS[follow-service<br/>who follows whom]
  GW --> FA[feed-api]
  GW -- how far a file is --> P
  D --> S[(storage<br/>RustFS, S3 API)]
  E --> S
  S -- a file is complete --> P[processing-service<br/>ffmpeg, on Temporal]
  P -- may I? it's ready --> PS
  PS --- DP[("DynamoDB<br/>posts, drafts")]
  PS --- R[("Redis x3<br/>posts read a lot")]
  FS --- DF[("DynamoDB<br/>follows, accounts")]
  PS -- change stream --> Q[[SQS]]
  FS -- change stream --> Q
  Q --> FW[feed-worker]
  FW --- DE[("DynamoDB<br/>feed-entries")]
  FA --- DE
  FA -- popular accounts' posts --> PS
```

| Part | Owns | Does |
|---|---|---|
| **gateway** | – | The one entry point: the UI from its jar, the API, limits, and who is calling |
| **post-service** | `posts`, `drafts`; the three Redis copies | Takes uploads, and makes a post out of a draft in one transaction |
| **follow-service** | `follows`, `accounts` | Who follows whom, the counts, and who is popular |
| **feed-service**, as api and as worker | `feed-entries`, `readers`, `fan-outs`; the queues | The worker puts new posts into feeds; the api reads them. One image, two roles that scale apart |
| **processing-service** | its runs in Temporal, the published files | Opens strangers' files with ffmpeg, on a network with no way out |

[`contracts/`](contracts/README.md) has every path, table, message, key, error code and limit.

**From a file to a post.** An upload is a *draft* with an id of its own. Its parts go straight to storage. When the file is whole, storage says so, and a run begins in Temporal: a photo is made
anew from its pixels in up to three widths, as WebP and JPEG; a video becomes HLS in up to three qualities, piece by piece. Only then does one transaction close the draft and
write the post, and only then does the post get its id. Feeds are sorted by that id, so a video that took three minutes stands where its readers are, not three minutes further down.

**From a post to a feed.** The table's change stream is the outbox: nothing has to be sent when a post is written, so nothing can be forgotten. A relay passes each record on to a queue, and a worker
puts one row into the feed of every follower who was here in the last 30 days. Whoever has very many followers is left out: their posts are fetched when somebody reads.

**Following and unfollowing** fill a feed up or clear it out. Messages may come twice, late and in any order, so a worker never believes one: it asks how the two stand *now*, does the work,
and asks again. The page hides somebody who was unfollowed at once, without waiting for any of that.

## The choices (in short)

[ORIGIN.md](ORIGIN.md) has where each comes from, its assumptions, and when to switch.

| Concern | Kept | From |
|---|---|---|
| A feed for each reader | stored, a row per post; built on the spot where the stored one ends | news-feed, episodes 3, 5 |
| The order, and going on | the post's id, which holds its time | news-feed, episode 2 |
| Getting posts into feeds | the change stream, a queue, 500 followers at a time | news-feed, episodes 4, 4b, 6 |
| Very popular accounts | nobody gets a copy | news-feed, episodes 7, 7b |
| A new follow; people who stay away | fill the feed up; stop after 30 days | news-feed, episodes 8, 9 |
| A post that everybody opens | three Redis servers with the same copies | news-feed, episodes 10, 10b |
| follow-service is away | the stored feed, and a word that some may be missing | news-feed, episode 11 |
| Uploads | signed parts straight to storage, which says when a file is whole | blob-storage, episodes 3, 5; youtube, episode 5 |
| Photos | three widths in two formats; the browser picks | news-aggregator, episode 7 |
| Videos | pieces in three qualities, a task for each | youtube, episodes 2 to 4b |
| Serving files | an edge that keeps them; an address never changes what it holds | news-aggregator, episode 7b; youtube, episode 8 |
| When a post exists | once its media is ready | new here |

## Files from strangers

- What a file is, its first bytes say, never its name. JPEG, PNG and WebP; MP4/MOV, Matroska/WebM, AVI and MPEG-TS. HEIC is refused with a sentence that says what to do.
- Every published file is made anew from the pixels: no EXIF, no place, no comment. The original is kept in private storage, and nobody can fetch it.
- Size, pixels, length, time and memory are limited, and everything that can be checked is checked before anything is decoded. ffmpeg starts with an empty environment.
- processing-service runs without root, without capabilities and with a read-only file system, where neither DynamoDB nor the queues nor Redis can be reached.

## Production defaults

- Config from environment variables only ([`.env.example`](.env.example)); `run.sh` generates every secret into `.env`.
- Errors are ProblemDetails with a `code`; bad input is named, never repeated back.
- Liveness, readiness and Prometheus on a management port of each service's own; JSON logs with the trace id; traces to Jaeger.
- Waiting is bounded, and each layer waits longer than the one inside it: DynamoDB 3 s, the gateway 10 s, the page 14 s.
- The gateway works on 200 requests at once, 45 for each service, and the services on 100 each. One more is refused with 503 `busy` before anything is written down.
- A store that is away is a 503 with `Retry-After`, never a 500. Every service starts whatever is down.
- **An outage isn't a failure:** messages are tried for hours, files for a day. Only a message that can't be read goes to the dead letters at once.
- An outage is one line in the log when it begins and one when it ends, from whoever notices.
- A token for each pair of caller and callee, and each opens only its own paths. A DynamoDB key per service, so each sees its own tables only; one Redis user for `post:*`.
- Every request may be repeated: a draft's id comes from the person and their key, so the same announcement is the same draft.
- No upload address and no token is in a log or a trace.

## Measured

Apple M1 Pro, Docker Desktop (13 GB, 10 CPUs), everything on this one machine, other projects' builds kept away meanwhile (`quiet.sh`),
2027-01-02. Single runs unless it says otherwise; the scripts are in `qa/`.

| | |
|---|---|
| `up` on an empty system with the images there | 19 to 27 s (6 times) |
| `down`, and `up` with kept data | 14 s and 20 s; posts, feeds and follows as before |
| The journeys J1 to J8 | each passed alone; then all of them on a fresh system three times, in three parts each time; after QA's fixes, and again after the pull request's review, once more in one go. Independent QA ran them three times as well: in the last, under a load of 75 to 295 from other programs, J2 failed on one 503 and passed when repeated ([qa/QA.md](qa/QA.md)) |

**From pressing *Post* to the photo in an open feed:** 1.8 to 7.0 s, half of them within 5.5 s (15 times). A popular account's photo, until the last of three readers has it: 3.0 to 6.7 s (15 times). Most of the difference is
storage's event, 0.0 to 3.7 s after the upload, and the page's look, every 3 s. Making the photo's six files took 0.4 to 0.7 s. Measured before the last changes to processing-service, and up to 1 s too long, which is the measuring page's own.

**What the journeys measured on the way** (alone, then the three full runs):

| | Limit | |
|---|---:|---|
| A photo on top of a follower's feed (J1.1) | 15 s | 2.7, 2.7, 2.5 and 2.4 s |
| A finished video in the feed, and playing (J2.2) | 15 s | 2.0, 2.0, 3.0 and 3.5 s |
| All 30 posts after a new follow (J4.1) | 10 s | 4.2, 4.1, 4.1 and 4.1 s |
| None left after an unfollow, through the API (J4.3) | 10 s | 2.3, 2.6 and 2.6 s (the full runs) |
| A popular account's photo, the last of three readers (J5.1) | 20 s | 8.3, 8.6, 6.1 and 6.2 s |
| The feed is whole after follow-service is started (J6.2) | 30 s | 17.3, 17.5, 14.2 and 17.3 s |
| A video after processing-service was killed in the middle (J7.1) | 180 s | 37.6, 37.7, 36.0 and 40.1 s |
| A photo after feed-worker was killed (J7.2) | 60 s | 31.2, 31.8, 31.5 and 13.6 s: three times the killed worker had taken the message with it |
| Three bad files are refused; a good one right after them (J8) | 60 s; 30 s | 6.4, 6.0, 5.5 and 6.0 s; 5.3, 5.3, 4.9 and 5.3 s |

**Every container killed once** (SIGKILL) while four photos were on their way, and started again. Each photo became one post with one copy for each follower, and still was half a minute later. The seconds from its
start until all of them were there, or for the stores until a new photo had reached a follower:

| gateway | post-service | follow-service | feed-api | feed-worker | processing-service | event relay | edge | jaeger |
|---|---|---|---|---|---|---|---|---|
| 8.4 | 10.0 | 14.7 | 7.8 | 32.5 | 7.7 | 3.5 | 4.7 | 0.3 |

| DynamoDB | SQS | Redis, each server | storage | Temporal |
|---|---|---|---|---|
| 4.0 | 3.6 | 4.8 to 5.1 | 4.8 | 5.1 |

**More, beyond the journeys** (`qa/exploratory/`):

| | |
|---|---|
| `down` and `up` in the middle of a video | 34 s away; the video was posted 23 s after everything was ready |
| Two copies of post-, follow- and feed-service, api and worker, then each copy killed once | 30 posts, each there once for both followers |
| Unfollowed and followed again at once, five times, and with feed-worker down | right each time, also after the second look two minutes later |
| Ten equal announcements at the same moment, then *finish* ten times (3 rounds) | one draft, one post |
| A feed page in a hidden tab | asks for nothing, and at once when it is shown again |
| The accounts at the end | 173 posts for 173 posted drafts, none missing from a feed and none too many, nothing left in the queues |

**Readers who scroll as fast as they are answered** (`qa/load/feed-pages.ts`), 15 s each, pages of 20. Each of the 1,531 feeds they read to the end was the right one:

| Readers at once | Pages a second | Median | 95% | 99% | Slowest |
|---:|---:|---:|---:|---:|---:|
| 1 | 30 | 31 ms | 51 ms | 88 ms | 159 ms |
| 5 | 106 | 38 ms | 92 ms | 137 ms | 316 ms |
| 20 | 236 | 81 ms | 164 ms | 241 ms | 365 ms |
| 40 | 354 | 104 ms | 210 ms | 294 ms | 372 ms |

The requirement is a page within 500 ms.

## Ports and memory

| Port | |
|---|---|
| 31100 | gateway: UI and `/api` |
| 31123 | the upload door: signed parts, nothing else |
| 31140 | the edge: published photos and videos |
| 31144 / 31145 | DynamoDB / SQS |
| 31121, 31142, 31143 | the three Redis servers |
| 31126 / 31127 | Temporal / its UI |
| 31130 / 31131 | Jaeger UI / OTLP |
| 31101–31104, 31141 | the services and storage's API (`bootRun` and `./run.sh infra` only) |
| 31150–31154 | management ports (inside the compose networks) |
| 31190 | Vite dev server |

All on 127.0.0.1.

| Container | `mem_limit` | JVM heap | After the samples | After the journeys | Highest seen |
|---|---|---|---|---|---|
| gateway | 448m | 192m | 209 MiB | 238 MiB | 268 MiB |
| post-service | 512m | 224m | 265 MiB | 307 MiB | 330 MiB |
| follow-service | 384m | 128m | 218 MiB | 217 MiB | 249 MiB |
| feed-api | 448m | 192m | 228 MiB | 249 MiB | 330 MiB |
| feed-worker | 448m | 192m | 216 MiB | 216 MiB | 232 MiB |
| processing-service | 1408m | 256m, and ffmpeg twice | 316 MiB | 321 MiB | 473 MiB |
| dynamodb | 768m | 256m | 139 MiB | 188 MiB | 208 MiB |
| sqs | 128m | – | 28 MiB | 28 MiB | 33 MiB |
| redis x3 | 3 × 64m | – | 35 MiB | 36 MiB | 48 MiB |
| rustfs (storage) | 384m | – | 41 MiB | 60 MiB | 69 MiB; later its limit, see below |
| temporal | 384m | – | 102 MiB | 138 MiB | 157 MiB |
| edge, with the upload door | 256m | – | 4 MiB | 5 MiB | 6 MiB |
| storage-events | 32m | – | 9 MiB | 9 MiB | 10 MiB |
| jaeger | 512m | – | 18 MiB | 43 MiB | 111 MiB |
| **Total** | **6.2 GiB of limits** | | **1.8 GiB** | **2.0 GiB** | |

Measured with `docker stats`, every 3 to 15 s during the journeys, the kills and the load above; what came and went in between isn't in it. With files made to need much it came to about
1,230 MiB, which is why it has so much. In the independent QA's run storage came to its limit of 384 MiB without being killed: 57 MiB were its own, most of the
rest files that the kernel keeps in memory and gives back when it has to. A second copy of a service needs as much again. `storage-setup` (64 MiB) ends within seconds.

## Development

```bash
./run.sh infra                                            # everything but the five services; storage's API on 31141
set -a; . ./.env; set +a
export DEMO_PEOPLE=true POPULAR_FROM=50 MAX_VIDEO_SIZE=200MB MAX_VIDEO_LENGTH=90s RETRY_PAUSE_MAX=30s TRACING_SAMPLING=1.0
export PRLIMIT= CHOOM=                                    # on a Mac, which has neither: ffmpeg then runs without limits
./gradlew -p showcase :instagram:post-service:bootRun     # from the repo root; each service in its own terminal
cd ui && npm run dev                                      # http://localhost:31190;  npm run dev:mock needs no backend
```

On a Mac, processing-service needs an ffmpeg that can write WebP; Homebrew's couldn't. The image has Debian's.

Tests: `./gradlew -p showcase :instagram:<module>:build`, with Docker running and `ffmpeg` on the PATH. The services are tested against real DynamoDB Local, ElasticMQ, Redis, RustFS and
Temporal, with the others played by stubs; `e2e-tests` checks the contracts (`contractsTest`) and runs the main flow once through
everything. Its `test` needs Docker Desktop: on Linux the containers can't reach services that listen on 127.0.0.1. The user journeys are Playwright specs in [`qa/`](qa/README.md), from [ACCEPTANCE.md](ACCEPTANCE.md).

## Known limits

**Not in the product**
- **No sign-in** (see the top). Every post is public.
- **A post can't be taken down or changed.** It is the first thing to add, and more than a button: copies are in feeds, in Redis, at the edge and in browsers, which keep a file for a year.
- No likes, comments, search, stories or private accounts.

**Files**
- **Videos larger than 1920 × 1080 are refused,** so 4K from a phone is. So are photos over 50 megapixels, and HEIC, which is what an iPhone takes unless told otherwise.
- **Originals are kept, and may hold where a photo was taken.** They are never served, and no address of one leaves the services. New sizes later need them. Whoever gets into the storage has them.
- **Colours:** Adobe RGB and other wide profiles look slightly pale. Display P3, an iPhone's, is converted.
- A file that was made on purpose to be incomplete can be published partly black.
- ffmpeg runs in the service's own container. Somebody who broke out of it could reach storage, Temporal and post-service. A sandbox for each file is still missing.
- Photos share one slot and videos another, so one very demanding file holds up those behind it.
- The still of an HDR video isn't converted, so it will probably look paler than the video (judged from how the files are marked, not measured).
- The limit of ten unfinished uploads doesn't hold for announcements at the same moment: through the API, 14 at once were all accepted.
- Going on with an upload compares the size and the first and last MiB. A file that differs only in between passes for the same one.
- On a line below about 100 kB/s [estimate; seen at 60], another browser of the same person says "An upload has stopped" after two and a half minutes, although it goes on. Nothing is lost, unless they believe it and discard the upload.
- An upload that storage opened while post-service died stays there, empty, and on real S3 a part that was on its way when its upload was aborted may stay, too. In production a lifecycle rule removes both.
- A file's address works a moment before its post exists. It holds the draft's id, which only its owner knows.

**Feeds**
- **One post of somebody who was unfollowed can stay in the stored feed** if something was away for over two minutes at just that moment.
- **A new post that couldn't be put into feeds for 2 h 46 min** goes to the dead letters, and a person has to send it back. Without SQS for over a day, posts of that time are missing from the stored feeds.
- A popular account stays one, also when its followers leave.
- A feed that is already open doesn't say that posts may be missing while follow-service is away; one that is opened then does. While post-service is away it says nothing either.
- Posts older than 30 days are built on the spot, and take a little longer.

**My drafts**
- A refused file without a caption is listed as "No caption", without its name, so several can't be told apart.
- *Behind the scenes* lists the same lines for every draft, without saying whose they are. And a profile says "1 followers".
- While the gateway is away, a draft that is being made says that it waits for processing, which goes on.

**When parts fail**
- A killed worker can take a message with it: then that post comes 30 s later. J7 met this in three of four runs.
- A killed post-service or follow-service keeps its place in the stream for up to 10 s.
- Without storage the edge has only what it kept, and an edge that restarts has nothing.
- Clocks of the services are assumed to agree within a second.

**Locally**
- **DynamoDB Local didn't answer for 3 s, three times,** while nobody was using the app. Only background work noticed, and nothing was lost. The third time the whole machine stood still: SQS timed out in the same second, and
  Redis logged 1.26 s without a processor. For the first two that isn't shown; a probe that asked four times a second for 24 minutes didn't see it again.
- It runs with Docker Compose only; there is no Kubernetes deployment yet.
- Temporal is its development server, DynamoDB and SQS are emulators, there is one storage node, plain HTTP, and the secrets are in `.env`.
- Copies of `.env` and the volumes belong together: a volume keeps the passwords it was made with.
- Jaeger keeps the newest 5,000 traces.

**Not tried:** Safari, Firefox, and real phones (only Google Chrome, also in a phone's size); real AWS, whose S3 answers some questions differently from RustFS; a sign-in in place of the switcher; more than two copies of a
service, or two of processing-service; more than 40 readers at once.

## Sources

- [ORIGIN.md](ORIGIN.md): the lessons it is built from, what was kept, dropped and new. [PLAN.md](PLAN.md): the plan this was built from.
- Further reading: Hello Interview, [Design Instagram](https://www.hellointerview.com/learn/system-design/problem-breakdowns/instagram), where the requirements come from.
