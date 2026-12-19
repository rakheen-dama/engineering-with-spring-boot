# Origin

**Source:** [`system-designs/youtube`](../../system-designs/youtube/README.md), last changed in commit `f0ba253`, read at
`e45821e`. Planned and approved on 2026-12-18 ([PLAN.md](PLAN.md), with the decisions at its end).

The code started from the lesson's services and was reshaped. It does not depend on lesson code.

## The scenario these choices assume

A few makers with files up to 500 MB (5 GB in production) over connections that break, many more people watching, often on
poor wifi and on two devices. A picture that gets coarser is better than one that stops, a clip that is ready a minute
later is fine, and losing five seconds of a saved position is fine.

## Choices kept

| Concern | Kept | From the lesson | Switch to … if |
|---|---|---|---|
| What to publish | 720p, 480p and 240p in H.264 and AAC, as HLS. Never larger than the source; upright clips stay upright | ep 2, `AbrFormatsTest` | storage or traffic costs dominate: AV1 or VP9 beside it |
| A network that changes | pieces of 4 s, and one playlist that lists every quality | ep 3, `AdaptiveBitrateTest`; measured with a drop to 400 kbit/s: 0 stalls, against 54 and 136 s frozen | – |
| Shape of the work | one task per piece and quality, on Temporal | ep 4, `DagTest`: a crash redoes at most what was running | clips of hours: child workflows per batch, since Temporal stops a run at 51,200 events |
| Tasks waiting per clip | 12, not the lesson's 500: all clips share a queue, and a long one shouldn't hold up the short ones behind it | ep 4, `DagWindowTest` | one clip should use many workers: raise it with the slots |
| Handing files on | keys only; the files stay in storage | ep 4b, `UrlHandoffTest` | – |
| Uploading | parts of 5 MiB, straight to storage, three at a time; going on from what storage really has | ep 5, `MultipartTest`; measured after a drop at 75%: 1.16 times the file sent, against 1.75 | – |
| The same event twice | one run per clip id, and the first step asks the clip's own row whether there is anything to do | ep 6, `VideoIdOnceTest` | – |
| Clip details | cached in Redis. A change writes the new version, and an older one never replaces a newer one | ep 7, `EvictOnUpdateTest`; measured: 1.5 Postgres reads per 1,000 views | few views: drop the cache, not Redis (it holds the positions) |
| Serving video | an nginx edge with a signed, expiring path | ep 8, `CdnTest`; measured: 17 requests to storage for 100 viewers, against 1,700 | in production a real CDN, with its own signed addresses |
| Saving positions | Redis first, Postgres every 5 s, 500 rows a statement | ep 9, `WriteBehindTest`; measured: 200 rows per 1,000 reports, against 1,000 | five seconds may not be lost: Redis with an append-only file |
| Which report counts | a viewing number from the server, then the order within it | ep 9, `SessionSequenceTest` | – |

The measurements are the lesson's; its README has their setup. This app's own are in [README.md](README.md) and
[docs-media.md](docs-media.md).

## Dropped

- Every ❌ option: no cache, a cache that only expires, a row per report, publishing the original, whole files per quality,
  one job per clip, bytes handed from step to step, a single PUT, playing from storage, the last report to arrive wins.
- Good code this product doesn't need: the `renditions` and `segments` outputs.
- The option properties, the interfaces left with one implementation, every test seam, the demo page, `/internal/stats` (Prometheus
  has the numbers). QA kills containers instead.

## Changed on purpose

- **Sound is a stream of its own,** encoded once for the whole clip. The lesson encodes it with every piece, which leaves a
  few milliseconds of silence at each cut: a click every few seconds.
- **Pieces are cut while transcoding, every 4 s of the result,** whatever keyframes the source has. The lesson cuts the source
  at its keyframes, so a file with few of them gave a few very long pieces. [docs-media.md](docs-media.md) has how, and what it was
  checked against.

## Gaps in the lesson's code, closed here

Each has a test. PLAN.md explains them.

1. An outage of about a minute failed every clip in progress for good. An unreachable storage or service is now tried again for
   24 hours; only a file that ffmpeg refuses ends a clip.
2. With video-service away that long, a clip stayed "processing" for ever. The same answer.
3. A lost event stranded a clip. processing-service asks every 30 s for clips that have waited over a minute.
4. A failed clean-up made a finished run count as failed, and the next event did all of it again. The clean-up decides nothing.
5. An event for a clip nobody knows was transcoded in full. The first step asks.
6. A piece that ffmpeg refuses was tried 10 times while the rest went on. Three tries, then the rest is cancelled.
7. ffmpeg opened whatever it was given, playlists included, with the service's passwords in its environment. Four file formats,
   no network, limits on size, length, time and memory, and an empty environment.
8. Anybody could read storage, so the signed addresses protected nothing. Storage isn't published; parts go in through a door
   that takes nothing else.
9. Any size could be announced and any number of bytes sent. Both are limited before storage sees them.
10. A missing title left an upload behind in storage for ever. Check, write the row, then open the upload.
11. Finishing an upload twice was refused although the first had worked. 202 for every repeat.
12. Going on with another file of the same size made a broken clip. A fingerprint is compared before anything is sent.
13. Few keyframes, long pieces: see above.
14. The edge looked up storage's address once, and forgot playlists after a minute. Now it asks again every 5 s and keeps them,
    so a clip it has plays on without storage.
15. With Redis down, opening a clip was a 500. Now clips play, and the page says that the position isn't being saved.
16. Positions were accepted for clips that don't exist. The clip must be ready, and the position is cut to its length.
17. A killed worker's files stayed for an hour. Each instance has a locked folder of its own, and one that starts removes the folders
    of those that are gone.

## Decided while building

- **The edge keeps what it has for as long as there is room, and storage's address for 5 s.** Published files don't change, so a copy
  is as good as the original.
- **The edge has 256 MB, far more than nginx needs,** because pieces on their way into its cache pile up in memory
  before the disk has them. QA found it killed at 64 MB. It begins empty at every start: nginx doesn't count what is left from before for a minute,
  and an edge that was killed again and again filled 1.5 GB.
- **The upload door passes none of the sender's headers on.** A part's signature covers the host and nothing else. Storage refuses
  `x-amz-*` headers that aren't signed, so nobody could have had it copy somebody else's file; the door doesn't leave that to storage.
- **Up to three uploads are cut at the same time,** not one, as the plan has it. Cutting needs a little over twice the file in work
  space, so three files of 500 MB need about 3.3 GB [estimate]. In production the volume is sized by slots times the largest file.
- **Our own trouble never refuses a file.** A full disk, a file that is gone or a process that somebody ended is tried again, like an
  outage, and every piece is checked for completeness before it is published: ffmpeg ends without an error when the disk is full.
- **A clip gets five runs at most,** counted in its own row. One whose runs keep failing is refused with "something on our side kept going
  wrong", instead of being transcoded for ever.
- **A slow source is encoded once more before it is cut** when its keyframes are over 20 s apart. Without that, the cost grows
  with the square of the distance, so one file could keep a worker busy for hours.
- **Jumping before the first picture starts a new player.** Told to load from somewhere else while it is still beginning, hls.js 1.7.5 mixes
  the sound piece it was waiting with into the new one and never goes on. The first full run of the journeys found it.
- **One service may hold 90 of the gateway's 200 places,** so one that stopped answering can't shut the other out.
- **Announcing a file takes an idempotency key.** Chrome repeats a `POST` by itself when a reused connection breaks before the
  answer, which left two unfinished uploads on the bench.
- **Four caller tokens instead of two,** one per caller and callee, so nobody sees one that is meant for somebody else.

## Added beyond the lesson

- The React UI: the shelf, the player with its quality trail, uploading, My bench with the piece map.
- People and benches, a still per clip, "pick up where you left off", reasons for a refusal in plain words.
- Live steps of one clip as an API, and what the backend did as facts next to its answers.
- The showcase's production defaults (README).
