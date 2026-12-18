# Storage

One bucket, `clips`, in RustFS (S3's API). `storage-setup/setup.sh` makes the bucket, the keys and the rules at every `up`.

| Prefix | What | Who may |
|---|---|---|
| `uploads/<clip id>` | the file as uploaded; kept | `video-service`: open, list, finish and abort multipart uploads, look at it (`HEAD`). `processing-service`: read |
| `work/<clip id>/…` | in between; gone when the run ends | `processing-service`: read, write, delete, list |
| `media/<clip id>/…` | what is published | `processing-service`: the same. The edge: read, showing `EDGE_STORAGE_SECRET` in `Referer` |

- Key ids are `video-service` and `processing-service`; the secrets `VIDEO_STORAGE_SECRET` and `PROCESSING_STORAGE_SECRET`. No
  service has the administrator's key, makes a bucket or sets a rule.
- video-service can't list or delete. `processing-service` must name a prefix that begins with `work/` or `media/` to list.
- A missing file is 404 to `HEAD` here. S3 itself would answer 403 to a key that may not list: in production, give video-service
  `s3:ListBucket`.
- Path-style addresses, region `us-east-1`.

## The upload door

`http://localhost:31123` (`UPLOAD_BASE_URL`), in the edge. In production, the storage service itself.

- An address is an S3 presigned `UploadPart`, signed by video-service with its own key for that host, valid 1 hour:
  `<UPLOAD_BASE_URL>/clips/uploads/<clip id>?partNumber=<n>&uploadId=…&X-Amz-…&X-Amz-Signature=…`. Only `host` is signed
  (`X-Amz-SignedHeaders=host`): the page sends no headers of its own.
- The page `PUT`s the bytes of the part, `file.slice((n - 1) * 5242880, n * 5242880)`, and reads `ETag` from the answer.
- Parts are numbered from 1; every part has 5 MiB but the last. Three at a time.

| Answer | When |
|---|---|
| 200 | stored; `ETag` |
| 403 | any method but `PUT` and the preflight; not a signed part address; a signature that is wrong or has expired (ask for a new address); `x-amz-copy-source`, which would fetch another file |
| 404 | storage knows no such upload any more (finished or discarded) |
| 413 | over 6 MiB; storage never sees it |
| 502, 504 | storage isn't answering |

Every answer, errors too, has `Access-Control-Allow-Origin: *` and exposes `ETag`. None of the sender's headers reaches storage. The door logs one JSON line per request: `{"at":
"upload-door","method":"PUT","status":200,"clip":"6f1c…","part":"3","storage":"200","bytes":5242880,…}`, without the address.

## The fingerprint

So that going on with another file of the same size is noticed before anything is sent.

```
first = the file's first 1 MiB (or all of it)      last = its last 1 MiB (or all of it; they may overlap)
fingerprint = hex( sha256( <size in bytes, decimal> + "\n" + first + last ) )
```

`vectors/fingerprint.json`. The page computes it (`crypto.subtle`), video-service only compares. The page compares with
`upload.fingerprint` before it asks for addresses, and video-service once more when it hands them out. Files that differ only in their
middle pass; that is a stated limit.

## Events

When a file under `uploads/` is complete, RustFS posts `schemas/storage-event.schema.json` (a real one: `examples/storage-event.json`) to the
relay, `http://storage-events:8080/storage-events`, which passes it on to processing-service.

- **At least once.** Each event is kept on storage's disk until somebody answers 2xx, also across a kill, and sent again about every 5 s.
- **A first delivery takes about 5 s too** (4.9 to 5.5 s each of the four times it was measured, with RustFS 1.0.7): storage looks at its queue every 5 s, and no
  setting for that was found.
- **Any other answer, 400 and 401 included, makes storage send it again for ever.** So processing-service answers 204 to what it
  can't read or isn't an upload, and logs one line.
- `s3.object.key` is URL-encoded (`uploads%2F…`); decode it.
- `eventTime` is when the file was complete: the `uploaded` step's end, and what `announced` is measured from.

| processing-service answers | When |
|---|---|
| 204 | a run was started; or there is one already; or nothing is to be done |
| 401 `caller-unknown` | not storage's token |
| 503 `temporal-unavailable`, `busy` | it can't start a run now |

The relay answers 502 or 504 when processing-service isn't there. Nobody hears the event at all? processing-service asks
video-service every 30 s for clips that have waited over a minute (`/internal/clips/waiting`).

## The published files

Below `media/<clip id>/`. Written once and never changed; all with `Cache-Control: public, max-age=31536000, immutable`.

| File | Content type | What |
|---|---|---|
| `master.m3u8` | `application/vnd.apple.mpegurl` | all qualities, the largest first, and the sound as a group of its own |
| `<quality>/index.m3u8` | `application/vnd.apple.mpegurl` | one quality's pieces, `#EXT-X-PLAYLIST-TYPE:VOD` |
| `<quality>/init.mp4` | `video/mp4` | what the player needs before any piece of this quality; not a piece. Every piece's task makes the same one; piece 0's stores it |
| `<quality>/00000.m4s`, `00001.m4s`, … | `video/mp4` | one piece (fragmented MP4): H.264, no sound |
| `sound/index.m3u8`, `sound/init.mp4`, `sound/00000.m4s`, … | playlist as above, the rest `audio/mp4` | AAC, once for the whole clip. Not there when the source has no sound |
| `still.jpg` | `image/jpeg` | one picture, in the largest quality's size |

- **Qualities:** `720p` fits into 1280×720, `480p` into 854×480, `240p` into 426×240; for an upright clip the box is turned (720×1280, …).
  Never larger than the source; a quality that the next smaller box would hold as well is left out, so a small source has fewer.
- All qualities are cut at the same times; the sound's pieces are its own, about as long. Playlists name files relatively, so the edge's token carries over.
- **Order:** pieces, sound and still, then the playlists, `master.m3u8` last, then the report. A repeated step writes the same names.
- The report (`PUT /internal/clips/{id}/published`) is `schemas/published.schema.json`; example in `examples/published.json`.
  `bitsPerSecond` is the playlist's `BANDWIDTH`: the largest piece's, with sound.
