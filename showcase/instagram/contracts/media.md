# Media

One bucket, `halfstop` (S3's API; RustFS locally). `storage-setup/setup.sh` makes the bucket, the keys and the rules at every `up`. Test vectors: `vectors/variants.json`, `vectors/fingerprint.json`.

| Prefix | What | Who may |
|---|---|---|
| `uploads/<draft id>` | the original as uploaded: **kept, privately, once it is posted**; removed when its draft is refused | `post-service`: open, list, finish and abort the multipart upload, `HEAD`. `processing-service`: read, delete |
| `work/<draft id>/…` | in between; gone when the run ends | `processing-service`: read, write, delete, list |
| `media/<draft id>/…` | what is published | `processing-service`: the same. The edge: read, showing `EDGE_STORAGE_SECRET` in `Referer` |

*(Orchestrator, 2027-01-02: originals of posts are kept, as in youtube: larger sizes and new formats later need them, and deleting can't be undone. They may hold where a photo was taken, so neither the edge nor the door ever serves one, and no address of one leaves the services. A refused file goes as the run's last step, after* refused *was answered.)* The key ids are the services' names, the secrets `POST_STORAGE_SECRET` and `PROCESSING_STORAGE_SECRET`. Path-style addresses, region
`us-east-1`. Listing needs a prefix that begins with `work/` or `media/`.

## Limits

| | Photo | Video |
|---|---|---|
| file, at most | `MAX_PHOTO_SIZE`, 8 MB | `MAX_VIDEO_SIZE`, 200 MB locally, 4 GB in production |
| formats | JPEG, PNG, WebP | MP4/MOV, Matroska/WebM, AVI, MPEG-TS |
| picture, at most | 51,200,000 pixels ("50 megapixels"), 16,000 on a side | 1920 × 1080, in either orientation |
| length, at most | – | `MAX_VIDEO_LENGTH`, 90 s locally, 60 min in production; half a second more passes |
| time for one try | 15 s of ffmpeg (the slowest honest photo took 3.6 s), and one try only if it runs out; 60 s for the whole task, storage included | youtube's `docs-media.md` |

**What a file is, its first bytes say,** never its name or what the sender claims: `FF D8 FF` JPEG; `89 50 4E 47 0D 0A 1A 0A` PNG; `RIFF….WEBP` WebP; `….ftyp` with a brand `heic`, `heix`, `heim`, `heis`, `hevc`, `hevx`, `mif1`, `msf1` HEIC. Only then is it opened, by the decoder for just that format. The size of the picture is read and checked before anything is decoded.
The draft's `kind` decides which rules hold: a video announced as a photo is `not-a-photo`.

ffmpeg runs as in `youtube/docs-media.md`: empty environment, no network, `--data` 500 MB, time, file size and open files limited, one decoding thread. That page is as binding here for video: the check, the cut, pieces, sound, playlists, whose failure is whose.

## The upload door

`UPLOAD_BASE_URL`, locally `http://localhost:31123`, in the edge's nginx. In production, the storage service itself.

- An address is an S3 presigned `UploadPart`, signed by post-service for that host, valid 1 hour: `<UPLOAD_BASE_URL>/halfstop/uploads/<draft id>?partNumber=<n>&uploadId=…&X-Amz-…`. Only `host` and `content-length` are signed: a body of another length than that part's is 403.
- The page `PUT`s `file.slice((n - 1) * 5242880, n * 5242880)` and reads `ETag`. Parts are numbered from 1. Three at a time.

| Answer | When |
|---|---|
| 200 | stored; `ETag` |
| 403 | any method but `PUT` and the preflight; not a signed part address; a signature that is wrong or has expired (ask for a new one); `x-amz-copy-source` |
| 404 | storage knows no such upload any more |
| 413 | over 6 MiB; storage never sees it |
| 502, 504 | storage isn't answering |

Every answer has `Access-Control-Allow-Origin: *` and exposes `ETag`. An address is a permission: never logged, shown or traced.

## The fingerprint

```
first = the file's first 1 MiB (or all of it)      last = its last 1 MiB (or all of it; they may overlap)
fingerprint = hex( sha256( <size in bytes, decimal> + "\n" + first + last ) )
```

The page computes it, post-service compares. Files that differ only in their middle pass: a stated limit.

## The published files

Below `media/<draft id>/`, written once, never changed, all with `Cache-Control: public, max-age=31536000, immutable`.

| File | Content type | What |
|---|---|---|
| `<width>.webp`, `<width>.jpg` | `image/webp`, `image/jpeg` | the photo, or a still from a third into the video, in each width below. Quality about 80 |
| `master.m3u8`, `<quality>/…`, `sound/…` | as in `youtube/contracts/storage.md`, "The published files" | a video only: HLS in `720p`, `480p`, `240p`, pieces of 4 s, sound once. No `still.jpg` |

**Widths.** The picture upright, that is with its rotation applied (all eight orientations, the mirrored ones too), is `w` × `h`. `own` = `w` rounded down to an even number, at least 2. The widths are `own` or 1080, whichever is less, and before it 320 and 640 if they are smaller. Height = `width × h / w`, rounded to the nearest even
number, at least 2. So never larger than the source, but for the one row that rounding to an even number can add, and always at least one. `vectors/variants.json`.

**Made anew from the pixels** (new thing 2): no EXIF, no GPS, no XMP, no comment, no colour profile, in no file, pieces of a video included. What is transparent becomes white. An animated PNG gives its first picture. Colours are written as sRGB; Display P3 (many iPhones') is recognised by us and converted first. Other wide profiles, Adobe RGB for one, aren't, and look slightly paler: a known limit. Near 50 megapixels, a 16-bit photo with transparency and a progressive JPEG without colour subsampling (4:4:4) are `too-demanding`. So is a JPEG of more than 200 scans, whatever its size (honest ones have about ten): it is refused before it is decoded, or one file could hold up everybody's for a minute. For the same reason ffmpeg gets only those parts of a file that make the picture (no EXIF, no texts), a JPEG with a second frame header is `damaged`, and a PNG with more than 16 MB of data beyond its picture is `too-demanding`. A PNG or WebP crafted to be valid with rows missing is published as it decodes, with a black part: a known limit.

**The preview** (new thing 3): the picture at 24 pixels on its longer side, WebP, as `data:image/webp;base64,…`, **1,024 characters at most in all**. Too long: lower quality, then 16 pixels. The page shows it blurred and stretched to `width` × `height` until the file is there.

What `ready` reports is `schemas/ready.schema.json`: names relative to the folder. post-service makes addresses of them: `<MEDIA_BASE_URL>/media/<draft id>/<file>`.

**The page lets the browser choose:** `<picture>` with a WebP `srcset` and a JPEG one, by width, and `sizes="(min-width: 720px) 680px, 100vw"` in the feed, `320px` at most in the grid. The column is **680 CSS pixels** on a wide window: with 640 or less a desktop would fetch the phone's file (J1.2).

## The edge

nginx at `MEDIA_BASE_URL`, locally `http://localhost:31140`: `GET` and `HEAD` of `/media/<draft id>/<file>`, letters, digits, `_`, `-`, single dots and slashes in `<file>`. Every post is public, so the address is all it takes. **The query of an address is ignored:** it isn't sent on to storage, and what is kept depends on the file's name alone; or one odd request would decide what everybody gets. In production a CDN, set up the same way.

| Answer | When |
|---|---|
| 200 | `X-Cache-Status`: `HIT`, `MISS`, `STALE`, `UPDATING` |
| 403 | another method |
| 404 | not such an address, or storage has no such file. **Never kept:** the same address may be good a second later |
| 502, 504 | storage isn't answering, and the edge hasn't got it |

| Header | Value | For |
|---|---|---|
| `Cache-Control` | from storage, a year, immutable | browsers, and the edge itself |
| `Access-Control-Allow-Origin`, `Timing-Allow-Origin` | `*` | hls.js; what the browser fetched, and how many bytes |
| `Access-Control-Expose-Headers` | `X-Cache-Status` | scripts |
| `Server-Timing` | `edge;desc="HIT"` | the page reads it from the browser's resource timing, also for an `<img>`, whose headers no script sees |

Errors have the last four too. One JSON line per request: `{"at":"edge","status":200,"media":"…","file":"640.webp","cache":"HIT",…}`; the door: `{"at":"upload-door","draft":"…","part":"3",…}`.

A file can be fetched by whoever knows its address from when it is stored, a moment before the post exists. The address holds the draft's id, which only its owner knows. `master.m3u8` is stored last of all, so until then a video can't be played by anybody.

## The workflow

| | |
|---|---|
| Namespace, type, id | `default`, `PrepareMedia`, `media-<draft id>` |
| Starting | by storage's event, or by the question for waiting drafts. Reuse policy "allow duplicate, failed only": a running or completed id is refused, and that is fine |
| Task queue `steps` | the workflow, and everything that only talks: ask, report, tidy up |
| Task queue `photos` | one task for a photo: fetch, check, make all files and the preview, store them. `PHOTO_SLOTS`, 1 |
| Task queue `videos` | check, cut, each piece in each quality, the sound, the stills. `VIDEO_SLOTS`, 1. At most 4 tasks of one video wait or run, so that the next video's check isn't far behind |

*(Decided here: one slot each, which is the plan's "ffmpeg twice". So a photo waits behind other photos only.)*

**The steps:** 1 ask (`start`), which also says the kind; 2 make; 3 report `ready`; 4 remove `work/<draft id>/`. The original stays. What becomes of 4 doesn't change the result; it is tried for a day.

**Refused:** report `refused` **first**; once post-service has said 200, remove `media/<draft id>/`, `work/<draft id>/` and the upload. If the draft turns out to be posted, remove nothing but `work/`: deleting first could take a post's files away from it.

| Result | When |
|---|---|
| `{"outcome": "posted", "postId": …}` | also when `ready` says that it was posted before |
| `{"outcome": "refused", "reason": …}` | |
| `{"outcome": "nothing-to-do", "reason": …}` | `start` said no, or `ready` or `refused` was answered 409 `draft-closed` or 404 |
| *failed* | `draft-not-uploaded`, or a bug. The id is free again, and the question for waiting drafts starts the next run, five at most |

### Failures

| What | Then |
|---|---|
| storage or post-service is away, answers 5xx, or is `busy` | again after 1, 2, 4 … `RETRY_PAUSE_MAX` s (30 s locally, 5 min in production), for 24 h; then `gave-up` |
| a file ffmpeg can't read or refuses | a photo and a video's check: once, refused. A piece: three tries, then `damaged` |
| ffmpeg is killed or runs out of its limits | again; after five kills, or at its limit: `too-demanding` |
| our own trouble: disk full, a file of ours is gone | as "away". But if others of its kind got through since its last try and the disk had room (16 MB), it counts against the file; the fifth time: `gave-up`. If nobody else gets through, it waits the whole day |
| ffmpeg can't start a thread | its memory limit, so `too-demanding`; unless the container itself had refused threads meanwhile, which is our own trouble |
| the uploaded file isn't there (404, or 403: real S3 says that to whoever may not list `uploads/`) | three tries, then `gave-up`. If our key may not even list `work/`, it is an outage, as "away" |
| a worker dies | no sign of life for 10 s: its task is given to another |
| Temporal is away | events are answered 503 and come again; runs go on where they were |

A task may run twice, also at the same time (a worker everybody thought dead). Both write the same names with the same content.

### Why a file is refused

The reason, and a text that is ready to show. Nothing of ffmpeg's own goes in.

| Reason | For | Text |
|---|---|---|
| `not-a-photo` | photo | This isn't a photo we can read. JPEG, PNG and WebP work, without animation. |
| `heic` | photo | This photo is in Apple's HEIC format, which we can't read. Export it as JPEG, or set the iPhone's camera to "Most Compatible". |
| `not-a-video` | video | This isn't a video we can read. |
| `no-picture` | video | There is only sound in this file, no picture. |
| `too-long` | video | This video is longer than 90 seconds. |
| `picture-too-large` | photo | This photo is too large: 50 megapixels and 16,000 pixels on a side at most. |
| `picture-too-large` | video | This video is larger than 1920 × 1080. |
| `too-demanding` | both | This file needs more time or memory than we give one post. |
| `damaged` | both | Part of this file can't be read. |
| `gave-up` | both | Something on our side kept going wrong with this file. Please post it again. |

`too-long` names the limit that is set. A photo that is cut off is `damaged`, not published with a grey half.
