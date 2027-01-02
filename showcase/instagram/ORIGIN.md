# Origin

**There is no lesson called instagram, and so no one source.** The user chose to build it straight from finished lessons, all read at commit `8a5add70` (2027-01-01):

| For | Lesson | Last changed in |
|---|---|---|
| Feeds, follows, posts | [`system-designs/news-feed`](../../system-designs/news-feed/README.md) | `2e756f1b` |
| Uploads, video | [`system-designs/youtube`](../../system-designs/youtube/README.md) and [`engineering-patterns/blob-storage`](../../engineering-patterns/blob-storage/README.md) | `f0ba253b`, `cb585705` |
| Pictures in several sizes behind an edge | [`system-designs/news-aggregator`](../../system-designs/news-aggregator/README.md) | `9ad56992` |

Uploading and processing started from [`showcase/youtube`](../youtube/ORIGIN.md), the finished version of that lesson, in which 17 gaps are closed already. Everything was copied and reshaped; nothing depends on lesson code
or on another app. Planned and approved on 2027-01-02 ([PLAN.md](PLAN.md), with the decisions and the risk checks at its end).

The requirements are those of Hello Interview's [Instagram breakdown](https://www.hellointerview.com/learn/system-design/problem-breakdowns/instagram) (paid), which is worth reading beside this. Nothing is copied from it.

## The scenario these choices assume

Very many people who read much more than they post. A feed page within half a second, a finished post in its followers' feeds within a minute. Most accounts have few followers, a few have very many. Phones on
poor connections, and files that only a phone could have made. Something a few seconds old, or a word that something may be missing, is better than an error.

## Choices kept

| Concern | Kept | From | Switch to … if |
|---|---|---|---|
| Building a feed | copied when a post is made; built on the spot where the stored one ends | news-feed ep 3; measured: 2 requests to DynamoDB for a page, against 1,002 at 1,000 follows | – |
| The cursor | the post's id, a UUIDv7 | ep 2, `PostIdCursorTest` | – |
| Where feeds live | an item for each reader and post, in DynamoDB | ep 5; measured: 1 write unit an entry, against 18 for a list of 200 | reads must be faster: Redis with a log |
| Very popular accounts | copied to nobody, fetched on reading; the flag is on the account, and stays | ep 7, 7b | the threshold: news-feed's table in "Where to put the threshold" |
| Fan-out | the table's change stream, SQS, 500 followers to a message | ep 4, 4b, 6; measured after a crash: 200 entries written twice, against 1,700 | – |
| A new follow, absent readers | the newest 200 put in; nothing after 30 days away | ep 8, 9 | – |
| A viral post | three Redis servers, each with a copy, for a minute | ep 10, 10b; measured: 600 reads cost DynamoDB 3 | posts can be edited: the minute is then how old one may be |
| follow-service away | the stored feed, marked `partial` | ep 11, `PartialOnOutageTest` | – |
| Uploading | signed parts straight to storage, which reports the end | blob-storage ep 3, 5; youtube ep 5, `MultipartTest` | – |
| Photos | WebP and JPEG, 320, 640 and 1080 wide; the browser picks | news-aggregator ep 7 for several sizes | traffic costs dominate: AVIF beside them |
| Videos | HLS in 720p, 480p and 240p; a task for each piece and quality, on Temporal | youtube ep 2 to 4b, `DagTest` | – |
| Serving files | an nginx edge; what an address holds never changes, so it is kept for a year | news-aggregator ep 7b; youtube ep 8, `CdnTest` | private accounts: signed addresses, as in youtube. In production a CDN |

The measurements are the lessons'; their READMEs have the setup. This app's own are in [README.md](README.md).

## Dropped

- Every ❌ option: feeds built only on reading, a timestamp as cursor, a feed as one list, copying to everybody, a flag for each follow, writing feeds before answering, a message sent after saving, one job for all followers, nothing for a new follow, no cache or
  a sharded one, failing without follow-service, relying on the browser to say that an upload is done, one PUT, the original as the only size, files from storage or from the database.
- The option properties, the interfaces left with one implementation, every test seam, `/internal/stats`. QA kills containers instead.
- From news-feed: editing a post. From youtube: saved positions, and with them Postgres; its signed addresses for watching, as every post is public. Drafts are single rows with conditions, which DynamoDB does, so one kind of database is enough.

## New here, proven by no lesson

1. **A post exists only once its media is ready.** The usual way writes the post first and marks its media as pending. Here a feed is sorted by post ids, which hold their time, so a video that takes three minutes would land below what its readers have
   scrolled past. So an upload is a draft with an id of its own, and one transaction closes the draft and writes the post, whose id is made in that moment. Said twice, it is done once.
2. **No metadata in a published photo.** Made anew from its pixels, upright, without EXIF or place.
3. **Something shows at once.** A post brings its width, its height and a tiny blurred preview, so nothing jumps and nothing is blank.
4. **Unfollowing.** The entries are cleared out by a worker, and a second time two minutes later, for a fan-out that had read the followers just before. Every handler asks how the two stand now, before its work and after it, so the order of messages doesn't matter.

## Gaps in the lessons' code, closed here

Each has a test. PLAN.md numbers them the same way; [`contracts/README.md`](contracts/README.md) says where each rule stands.

1. A repeated request made a second post. A draft's id comes from the person and their `Idempotency-Key`.
2. `X-User-Id` was believed from outside, and `/internal` had no check. Only the gateway sets it, and every service asks for its caller's token.
3. DynamoDB Local and ElasticMQ forgot everything at `down`. Both have a volume.
4. Two copies of a service both sent the whole change stream. A lease for each shard, kept with the position.
5. An outage of about five minutes sent messages to the dead letters for good. Now they are tried for 2 h 46 min, and only one that can't be read goes there at once.
6. A store that was away was a 500, and services couldn't start without it. It is a 503, and they start.
7. Nothing limited requests at once. The gateway and every service do, and one service can't use up the gateway.

## Decided while building

- **Photos and videos have a queue and a slot each,** so a photo never waits behind a video.
- **A worker makes the feed fit how things stand when a message comes a second time,** whatever the message says: the try before may have died half-way through (found in review).
- **Six ways to keep the photo slot busy with a small file are closed,** among them a JPEG of 75,000 scans: limits on scans, on unpacked bytes and on time, and no second try for a photo that ran out of it (found in review).
- **A refusal is recorded before any file is removed,** not after, as in youtube. The other way round, a run that gave up could take the files of a post that another one had just made (found in the pull request's review).
- **A failure we take for our own counts against the file, if others get through meanwhile.** Waiting a day is right for a full disk, and wrong for the one photo that always fails: one of 44 megapixels kept coming back to the only slot (found in the pull request's review).
- **An upload address is signed for the exact length of its part.** Real S3 would otherwise take up to 5 GiB at each.
- **Posted drafts are kept for good.** With its draft gone, the same person and key would make the same id again, and write over the old post's files.
- **"Forbidden" from storage means "not there"** when a service asks for one file: real S3 says so to whoever may not list. RustFS doesn't, so this was found by reading, not by running.
- **An outage is over after ten seconds without a failure.** A store that is only slow fails and answers in turns, and filled the log.
- **Connecting to Redis has its own two seconds.** The handshake had a command's 200 ms, which the first one of a cold JVM sometimes missed: post-service then logged that Redis wasn't answering, although it was (found by integration).
- **processing-service has 1,408 MB.** With 1,280 the worst photo beside the worst piece of video came to 1,230 MiB.
- **J4 looks at the stored rows, too.** A page that what is stored doesn't fill is built from whom somebody follows now, and is right even if the worker did nothing. The journey passed without them, and would have with the worker broken.

## Added beyond the lessons

- The React UI: an endless feed, new post, my drafts with the pieces of a video, profiles, whom to follow.
- "N new posts" without anything moving by itself; going on with an upload after a break; reasons for a refusal in plain words.
- What the backend did, as facts next to its answers, with links to the trace and to the run in Temporal.
- The showcase's production defaults (README).
