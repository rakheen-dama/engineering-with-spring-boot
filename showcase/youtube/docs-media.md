# Media: how a clip is cut, checked and played

Measured 2026-12-18 with ffmpeg 7.1.6-0+deb13u1 in the image of `processing-service/Dockerfile`, on an Apple M1 Pro with
Docker Desktop, before any Java existed. Numbers without a mark were measured; **[estimate]** marks the rest.
Nothing here went through storage, the edge or Temporal: transfers come on top of every time.

**Verdicts:** the new way of cutting works (risk 1), so scope option B isn't needed. Times and memory are well inside the plan's
(risk 2), but `prlimit`'s memory limit must be another one. Chrome shows the quality switch (risk 4), with clip A made as below.

## The idea

- Pieces are a grid of **frames** on the published timeline, not cuts in the source. At rate `R`: `G = round(2 × R)` frames between
  keyframes, `P = 2 × G` frames a piece. 25 fps: 100 frames, 4 s. 23.976 fps: 96 frames, 4.004 s.
- The source is cut at its own keyframes, without re-encoding, into **chunks that overlap**. A piece reads exactly one chunk: from the
  last keyframe at or before the piece, to half a second after it. Pieces that start from the same keyframe share a chunk.
- A piece's task decodes from that keyframe, throws away what comes before its first frame and encodes exactly its frames. So a task
  needs one file, knows nothing of the others, and gives the same bytes when run again (checked: two runs, all files identical).
- Every file's timestamps carry 10 s extra, so that nothing (the AAC encoder starts 21 ms early) is ever below zero. Players take it off.

## Options in every run

Start each process with an **empty environment** and absolute paths; stdin closed.

```
/usr/bin/choom -n 1000 --                    first to go when memory runs out
/usr/bin/prlimit --data=500000000 --cpu=<s> --fsize=<bytes> --nofile=64 --core=0 --
/usr/bin/ffmpeg -hide_banner -nostdin -loglevel error -y -filter_threads 1
```

`OPEN` goes before every `-i`, and before the file of every ffprobe:

```
-protocol_whitelist file                     no network, no pipes
-format_whitelist mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,avi,mpegts    no playlists, no pictures
-max_pixels 2088960                          1920 × 1088 (H.264 stores 1080 rows as 1088); in the probe 67108864
-threads 1                                   one decoding thread
```

The whitelists compare whole names, so keep them in full (`mov,mp4,…` and `matroska,webm` are one format each). Call the downloaded file
`source`, without an ending: the HLS reader goes by the file's name too.

## The commands

`T0` is the first picture's time in `whole.mkv` (about 10), `R` the published rate, `i` the piece, `S = i × P / R` its start.
Numbers with six decimals; `R` as a fraction (`24000/1001`).

**1. Check** (30 s limit)

```
/usr/bin/ffprobe -v error OPEN(max_pixels 67108864) -of json -show_entries \
 format=format_name,duration:stream=index,codec_type,codec_name,width,height,sample_aspect_ratio,avg_frame_rate,r_frame_rate,duration:stream_disposition=attached_pic:stream_side_data=rotation  source
```

- Exit code not 0: `not-a-video`. Exit code 0 but no video stream other than an `attached_pic` (a cover picture): `no-picture`.
- Longer side over 1920 or shorter over 1080: `picture-too-large`. With 2088960 here the probe fails and there is no size to name, hence the
  larger limit; a message `exceeds specified max pixel count` also means too large.
- `duration` over the limit + 0.5 s: `too-long`. It can be missing (a browser's recording) or a lie, so step 3 checks again.
- Sound: the first audio stream whose `codec_name` is known. None: no sound at all in the result.
- **Rate:** `avg_frame_rate` within 0.2% of `r_frame_rate`: take `r_frame_rate`, halved until it is at most 30.1 (60 → 30, 50 → 25,
  59.94 → 29.97). Anything else, or `0/0`, is a variable rate: 30.
- **Size:** width × sample aspect ratio; swap the sides when `rotation` is ±90. Scale down (never up) to fit the box, 1280×720, 854×480,
  426×240, turned for upright clips; round both sides to even numbers. Leave a quality out when the next smaller box holds the whole source.

**2. Tidy up** (with 3 and 4: 2 min)

```
ffmpeg … -fflags +genpts OPEN -display_rotation 0 -i source -map 0:<video index> -map 0:<sound index> -c copy \
  -map_metadata -1 -map_chapters -1 -output_ts_offset 10 -t <limit + 5> -f matroska whole.mkv
ffmpeg … OPEN -copyts -i whole.mkv -map 0:a:0 -c copy -f matroska sound.mka
```

- `+genpts`: fill in missing times (AVI). `-display_rotation 0`: forget the rotation flag; we turn the picture ourselves, and fragmented MP4
  would otherwise carry the flag along and players would turn it twice. `-output_ts_offset 10`: picture and sound keep their distance,
  whatever the source's start time. `-t`: a wall against a lying duration.
- The source can be deleted now. Everything after this opens only files that our own ffmpeg wrote.

**3. Keyframes, and where the clip ends**

```
ffprobe -v error OPEN -select_streams v:0 -show_entries packet=pts_time,flags -of csv=p=0 whole.mkv
ffprobe -v error OPEN -fflags +genpts -select_streams <video index> -show_entries packet=pts_time,duration_time -of csv=p=0 source    before step 2
the same with a:0 of sound.mka
```

One line per picture; flags that begin with `K` are keyframes. Sort the times. `T0` = the smallest.

**The end** is the later of three: the last picture's time plus one source frame (`1 / r_frame_rate`, or 1/30 s at a variable rate), the
last picture's time plus its own length, and the end of the last packet of sound. The last two count only when they are over 0.1 s later than
the first: the sound's last packet is always 10 to 40 ms too long, and without that every ordinary clip would get a picture more. The last picture's
length has to be read from the source: `whole.mkv` doesn't keep it. What a header says about the length is never used here.
`frames = round((end − T0) × R)`.

**Cut off:** ffmpeg says in step 2, with exit code 0, `partial file` (MP4: the index names data after the file's end) or `File ended prematurely`
(Matroska), **and** the file says it is more than 1 s longer than it is (the longer of the two streams' `duration`, else the file's): `damaged`. Both,
because a few missing kilobytes give the first alone, and a wrong header the second. Tried: damage in the middle of each format, streams of unequal length,
trimmed files, headers that say 0, 3 or 500 s, a recording without a length: none is caught. AVI, MPEG-TS, fragmented MP4 and browser recordings
don't know what they have lost: cut off, they are shorter clips. A stated limit.

Pieces: `n = max(1, frames / P)`, plus one if the rest is at least `G / 2` frames (1 s); a smaller rest goes to the last piece, which is
therefore 1 to 5 s long. Length = `frames / R`; over the limit: too long.

**3b. Only when two keyframes are more than 20 s apart:** encode the picture once with a keyframe every 4 s, then read the keyframes again and go on
with `spaced.mkv` instead of `whole.mkv`; the end stays.

```
ffmpeg … OPEN -copyts -i whole.mkv -map 0:v:0 \
  -vf "scale=w='if(gte(iw,ih),min(iw,1280),min(iw,720))':h='if(gte(iw,ih),min(ih,720),min(ih,1280))':force_original_aspect_ratio=decrease:force_divisible_by=2,format=yuv420p" \
  -fps_mode passthrough -c:v libx264 -preset ultrafast -crf 16 -maxrate 20M -bufsize 20M -threads 1 -force_key_frames "expr:gte(t,n_forced*4)" \
  -avoid_negative_ts disabled -f matroska spaced.mkv
```

**4. Chunks.** For piece `i`: `first = i × P`; `K` = the last keyframe with `round((keyframe − Z) × R) ≤ first`, where
`Z = T0 + 1 / (16 × R)`. `seek = K + min(0.15, half the distance to the next keyframe)`. One chunk per different `K`, to the end of the
last piece that uses it:

```
ffmpeg … OPEN -copyts -seek_timestamp 1 -ss <seek> -i whole.mkv -map 0:v:0 -c copy -to <T0 + end of the last piece + 0.5> \
  -avoid_negative_ts disabled -f matroska chunk-00000.mkv
```

- `-copyts`, `-seek_timestamp 1`, `-avoid_negative_ts disabled`: times stay those of `whole.mkv` everywhere.
- `seek` is a little after `K` because ffmpeg aims 0.13 s early when a file has B-frames, and would land one keyframe too early. That is
  only wasteful; landing too late would lose pictures, hence "half the distance".
- The half second at the end brings the pictures that are stored after the next keyframe but shown before it (open GOP).

**5. One piece in one quality: the task** (20 s + 10 × its length)

```
ffmpeg … OPEN -copyts -seek_timestamp 1 -noaccurate_seek -ss <seek> -i chunk-00000.mkv -map 0:v:0 \
  -vf "tpad=stop_mode=clone:stop_duration=1,setpts=PTS-<Z>/TB,fps=fps=<R>:start_time=<S>:round=near,<turn>scale=<w>:<h>:flags=bicubic,setsar=1,format=yuv420p,tpad=stop_mode=clone:stop=-1" \
  -frames:v <frames of this piece> -fps_mode passthrough \
  -c:v libx264 -preset veryfast -profile:v main -level:v 3.1 -threads 1 \
  -crf 23 -maxrate <k>k -bufsize <k>k -g <G> -keyint_min <G> -sc_threshold 0 \
  -output_ts_offset 10 -f hls -hls_segment_type fmp4 -hls_time 1000 -hls_playlist_type vod -start_number <i> \
  -hls_fmp4_init_filename init.mp4 -hls_segment_filename <dir>/%05d.m4s \
  -hls_segment_options movflags=+negative_cts_offsets+frag_discont <dir>/piece.m3u8
```

- `-noaccurate_seek`: hand over everything from the keyframe on; the `fps` filter drops what is before `S`, and so also knows which picture
  is showing at `S` when the rate varies. `Z`, not `T0`: a sixteenth of a frame keeps 60 → 30 from rounding either way.
- `<turn>`: rotation 90 (from ffprobe) `transpose=2,`; −90 or 270 `transpose=1,`; 180 `hflip,vflip,`; else nothing.
- The second `tpad` + `-frames:v`: always exactly that many frames; a damaged end repeats the last picture, and so does a picture that stands still while the
  sound goes on.
- A piece that begins after the source's last picture (number `L = round((last − Z) × R)`) has nothing to begin with: then `setpts` takes
  `Z − (i × P − L) / R` instead of `Z`, so that the last picture falls where the piece begins.
- The first `tpad` shows the source's last picture for a second more. Without it: `fps` shows a picture from the published one nearest to
  its begin to the one nearest to its end, and above 30 fps these can be the same. Then it shows nothing, the second `tpad` has nothing to repeat, and
  ffmpeg ends with 0 and leaves a piece of 24 bytes. It has to stand before `setpts`: after it 7.1.6 no longer knows the source's rate, and
  `tpad` adds nothing without a word (in 9.1 either order works, so try commands in the image).
  Tried with 7.1.6: 24, 23.976, 25, 30, 50, 59.94, 60, 120 fps and a variable rate, an even and an odd number of pictures, the sound 0, 0.3, 4 and 9 s longer.
  Of 239 pieces and stills 202 have the same bytes as without it, among them all up to 30 fps; 30 were empty before; 7 lacked the source's last picture.
- **Check every piece before it is published,** whatever ffmpeg's exit code: the boxes end where the file ends (else the disk was full:
  ours), and the `trun`s of its `moof` count exactly `<frames of this piece>` (else the file's: `damaged`). A sound piece has to have at least one
  sample, the still has to end with JPEG's end mark.
- `<k>` = 2500 (720p), 1050 (480p), 350 (240p). `-crf 23` under that cap: pieces encoded apart look alike, and simple pictures stay small.
- `-g`, `-keyint_min`, `-sc_threshold 0`: keyframes exactly every `G` frames, at the same times in all qualities.
- `-hls_time 1000`: one file. `frag_discont`: the piece keeps its place on the timeline. `negative_cts_offsets`: it starts exactly at `S`.
- Publish `<i as 00000>.m4s`, throw `piece.m3u8` away. Every piece of a quality writes **the same** `init.mp4` (checked for every piece
  here); let piece 0's task publish it.

**6. Sound: one task for the whole clip**

```
ffmpeg … OPEN -copyts -i sound.mka -map 0:a:0 \
  -af "asetpts=PTS-<Z>/TB,aresample=48000:async=1:min_hard_comp=0.02:first_pts=0,apad,atrim=end=<length>" \
  -c:a aac -b:a 128k -ar 48000 -ac 2 -threads 1 -output_ts_offset 10 -f hls -hls_segment_type fmp4 \
  -hls_time <(length + 0.1) / n> -hls_playlist_type vod -hls_fmp4_init_filename init.mp4 \
  -hls_segment_filename <dir>/%05d.m4s -hls_segment_options movflags=+frag_discont <dir>/index.m3u8
```

`aresample … first_pts=0`: silence where the source has gaps or starts late. `apad,atrim`: exactly as long as the picture.
`-hls_time` slightly more than `length / n`: as many sound pieces as picture pieces; with plain 4 s a last one of 20 ms appeared.
`index.m3u8` can be published as ffmpeg wrote it.

**7. One still:** the chunk of piece `n / 3` (rounded down), filters of step 5 up to `setsar=1`, but `scale=<w>:<h>:flags=bicubic:out_range=full`,
then `format=yuvj420p`; `-frames:v 1 -q:v 4 -f mjpeg still.jpg`, largest quality.

## Published files

As `contracts/storage.md` has them: one folder per clip, `master.m3u8`, `<quality>/index.m3u8`, `<quality>/init.mp4`,
`<quality>/00000.m4s` …, `sound/` the same, `still.jpg`.

`master.m3u8` (the 90 s clip A):

```
#EXTM3U
#EXT-X-VERSION:7
#EXT-X-INDEPENDENT-SEGMENTS
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="sound",NAME="Sound",DEFAULT=YES,AUTOSELECT=YES,CHANNELS="2",URI="sound/index.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=2969027,AVERAGE-BANDWIDTH=2889768,RESOLUTION=1280x720,FRAME-RATE=25.000,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="sound"
720p/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=1348563,AVERAGE-BANDWIDTH=1285489,RESOLUTION=854x480,FRAME-RATE=25.000,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="sound"
480p/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=543963,AVERAGE-BANDWIDTH=518133,RESOLUTION=426x240,FRAME-RATE=25.000,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="sound"
240p/index.m3u8
```

`BANDWIDTH` = the largest `8 × bytes / seconds` of any piece of the quality + the same of the sound. Without sound: no `EXT-X-MEDIA`, no `AUDIO=`,
no `mp4a.40.2`. `avc1.4d401f` is main profile, level 3.1, the same for all.

`720p/index.m3u8` (23.976 fps; `sound/index.m3u8` is the same without `INDEPENDENT-SEGMENTS`):

```
#EXTM3U
#EXT-X-VERSION:7
#EXT-X-TARGETDURATION:4
#EXT-X-MEDIA-SEQUENCE:0
#EXT-X-PLAYLIST-TYPE:VOD
#EXT-X-INDEPENDENT-SEGMENTS
#EXT-X-MAP:URI="init.mp4"
#EXTINF:4.004000,
00000.m4s
…
#EXT-X-ENDLIST
```

`EXTINF` = frames of the piece / `R`. `TARGETDURATION` = the longest, rounded (5 when the last piece took a rest).

## Risk 1: what came out

Every source had a beep and a white flash each second, a frame number in the picture and a steady tone on the other channel. For every clip
and every quality the frame numbers came out complete and in order, all steps between pictures were equal (also across pieces), and the
steady tone had no break.

| Source | Pieces × qualities | Chunks | Length out | Beep minus flash, ms: start / middle / end |
|---|---|---|---|---|
| 90 s, keyframe every 2 s | 23 × 3 = 69 | 23 | 90.000 | 0 / −2 / −2 |
| 90 s, every 10 s | 69 | 9 | 90.000 | 0 / −2 / −2 |
| 90 s, every 60 s, step 3b | 69 | 23 | 90.000 | 0 / −2 / −2 |
| 90 s, every 60 s, without 3b | 69 | 2 | 90.000 | 0 / −2 / −2 |
| 90 s, 23.976 fps | 69 | 23 | 89.965 | −14 / −6 / −8 (worst −43, because no picture of the source falls on the second) |
| 90 s, variable rate, sound starts 0.3 s late | 69 | 23 | 90.000 | no beep / −3 / −36 (that picture is missing in the source) |
| 30 s MPEG-TS, starts at 100 s, open GOP | 8 × 3 = 24 | 8 | 30.000 | 0 / −2 / −2 |
| 20 s upright 720×1280; and landscape + rotation flag | 5 × 3 = 15 each | 5 | 20.000 | 0 / −2 / −2; 720×1280, 480×854, 240×426 |
| 20 s without sound | 15 | 5 | 20.080 | – |
| 20 s 1080p60 H.264; 1080p60 HEVC 10 bit | 15 each | 5 | 20.000 | 0 / −2 / −2; every second picture |
| 12 s 640×360 | 3 × **2** = 6 | 3 | 12.000 | 0 / −2 / −2 |
| 12 s WebM VP8 + Opus; 12 s AVI MPEG-4 + MP3 | 9 each | 2; 3 | 12.000 | 0 / −3 / −3; 0 / −19 / −19 |
| 60 s; 12 s | 15 × 3 = 45; 3 × 3 = 9 | 15; 3 | 60.000; 12.000 | 0 / −2 / −2 |

**The counts hold whatever the source's keyframes are** (9 for 12 s, 45 for 60 s, 69 for 90 s), with three qualities.

**What few keyframes cost** (90 s, 720p25, three at once, one run each): keyframes every 2 s 22.3 s in all; every 10 s 26.0 s; every 60 s
45.9 s without step 3b, 28.8 s with it. Without 3b the cost grows with the square of the distance: 10 minutes with one keyframe would take
hours of CPU **[estimate]**, so 3b is also a defence. It costs one more (good) generation of quality, and runs on one slot.

**In Chrome 159** with hls.js 1.7.5: nine clips played to the end without stalls and without player errors (two reported one
short stall, not seen as `waiting`, while the laptop's sound device was in use; both were clean again without it); the first piece starts at
exactly 0 and pieces join without a gap. Beep minus flash *as played*: median 7 to 16 ms with ffmpeg's result, 20 ms for the source file
played directly, measured the same way. **MPEG-TS pieces were tried first and dropped:** hls.js started them 80 ms late, jumped over the hole
and reported an error at each start.

## Risk 2: times, memory, limits

Image with `--cpus 3 -m 1536m --read-only --cap-drop ALL --security-opt no-new-privileges`, no network, limits on (`--data` 500 MB, `--cpu` 120, `--fsize` 1 GB, 64 files), three tasks at once,
work folder on a Docker volume, no JVM beside it. No build ran beside it, but the compose infra was up (idle) and the laptop wasn't empty.

| Clip | Runs | Check and cut | Sound, still, pieces | In all (lowest–highest) | Plan **[estimate]** |
|---|---|---|---|---|---|
| 12 s, 720p | 3 | 0.5 s | 2.9 s | **3.4 s** (3.35–3.40) | 4–7 s |
| 60 s, 720p | 3 | 1.4 s | 13.3 s | **14.7 s** (14.6–14.8) | 11–28 s |
| 90 s, clip A (heavy noise) | 3 | 2.4 s | 32.6 s | **34.9 s** (34.8–35.2) | 15–41 s |
| 90 s, light noise | 1 | 2.3 s | 20.1 s | 22.3 s | 15–41 s |
| 30 s, 1080p30 | 1 | 0.8 s | 12.9 s | 13.6 s | – |
| 20 s, 1080p60 HEVC 10 bit | 1 | 0.6 s | 16.2 s | 16.7 s | – |

One piece: 720p 1.3 s (2.1 s with heavy noise), 480p 0.75 s (1.1), 240p 0.4 s (0.95); from 1080p60 HEVC up to 3.6 s. Cutting a 529 MB source of
535 s: 16.6 s for 134 chunks. Step 3b: 0.10 s per second of clip at 720p25, 0.13 at 1080p30, 0.41 at 1080p60 HEVC.

**Largest real memory of one ffmpeg (MiB):**

| Step | from 720p | from 1080p |
|---|---|---|
| 720p piece | 161 | 183; **260** from H.264 10 bit with 16 reference pictures |
| 480p / 240p piece | 115 / 86 | 144 / 122; 222 / 200 |
| step 3b | 111 | 132 |
| check, cut | 62 | 62 |
| sound | 79 | 62 |

Three at their worst are 780 MiB beside the JVM, so 1536 MB is enough. The container's own counter reaches its limit anyway: that is the
file cache; nothing was killed.

**`prlimit`:**
- `--as=350000000` (the plan's number as address space) **stops the encoder from starting.** Address space is mostly libraries that are mapped and
  never touched: the smallest limits that worked were 412 to 613 MB. Use **`--data`**, which counts private writable memory: the
  smallest that worked was 233 MB for 1080p. **500 MB** leaves room for the worst case above; 350 also passed.
- `--fsize`: ends the process (signal 25). "2 × the source" is wrong for tiny sources: a simple picture can grow. Use the larger of 64 MB and 2 × the source
  while cutting, 20 MB for a piece (the largest here was under 2). For 3b 64 MB + 3 MB for each second of the clip, with its rate capped at
  20 Mbit/s (added while building: without the cap ten minutes of 1080p60 came to about 1 GB, and noisy ones would need 3 to 4 **[estimate]**).
- `--cpu`: ends it: signal 24 at the limit and again each second, signal 9 five seconds later. ffmpeg ends with 255 when it can stop at the first, and
  with 123 at the fourth when it is in the middle of something long; both mean a limit. 60 s for a piece and for the sound of 10 minutes (more for 60 minutes: sound took 2.4 s of CPU for 90 s); largest seen 4.2 s. For 3b 60 s + 2 × the clip's length.
- `--nofile=64` is plenty (8 worked). The environment was empty, `oom_score_adj` 1000.
- **Time limit for 3b:** 30 s + the clip's length; 2 minutes are too few for 10 minutes of 1080p60 HEVC (about 250 s **[estimate]**).

**Whose failure is it?** The file's is tried three times and then refused; ours is tried again for a day. So ours is only what can't be the file's:

- exit 126 and 127, and whatever `prlimit` or `choom` say themselves (a line of theirs comes before anything of ffmpeg's);
- `pthread_create() failed`;
- a line that ends with `No space left on device`, `Disk quota exceeded`, `Read-only file system`, `No such file or directory`, `Permission denied`,
  `Too many open files` or `Stale file handle`, unless it is about decoding. In 7.1.6's source only the system says these, or a decoder (`ENOSPC` in DTS).
  `Input/output error` only when we can't read the file ourselves;
- not `Operation not permitted`: it is the text for −1, which old decoders (MS-MPEG4, H.263) return for data they can't read. Nor
  `Resource temporarily unavailable`, which libraries also use for "not yet";
- exit 137, killed, usually because the container's memory ran out: an accident at first, so it is tried again, but after **five** kills of the same task
  the clip is `too-demanding`. Kills have a counter of their own.

**Hostile files** (the check's command with `--data` 350 MB, `--cpu` 60, `--fsize` 100 MB, under `strace`, with a listener called `video-service` on the same network):

| File, named `.mp4` | Refused as | Time | Opened besides itself | Network |
|---|---|---|---|---|
| text | not a video | 0.07 s | nothing | nothing |
| playlist with a local file and an address | not a video | 0.07 s | nothing | nothing |
| the same, named `.m3u8` | not a video (`Format not on whitelist`) | 0.08 s | nothing | nothing |
| ffconcat script; DASH manifest | not a video (`Format not on whitelist`) | 0.07 s | nothing | nothing |
| 11 minutes | too long | 0.07 s | nothing | nothing |
| video of 4000×3000 | picture too large | 0.10 s | nothing | nothing |
| **JPEG** of 4000×3000 | **not a video** | 0.06 s | nothing | nothing |
| begins as 1280×720, goes on as 3840×2160 | accepted by the check; its second piece fails (exit 234, `max_pixels`): `damaged` | – | – | – |
| 400 kB of garbage in the middle | accepted, published, 12 s long with a frozen stretch | – | – | – |

**The controls:** without our options ffprobe did open the local file named in the playlist, and with `http` allowed the listener got
`GET /internal/from-playlist.ts` and `/internal/from-dash.mp4`. With ours it got nothing. Each whitelist stopped the address on its
own; only `format_whitelist` also stopped the local file. Not tried: an MP4 that links to other files (`enable_drefs` is off in this version).

## Risk 4: the bandwidth limit in Chrome

Playwright 1.66 with `channel: "chrome"`, headless, and `Network.emulateNetworkConditions` through CDP (`latency: 0`,
`downloadThroughput: mbit * 1e6 / 8`). hls.js settings needed:

```js
{ maxBufferLength: 20, maxMaxBufferLength: 20, backBufferLength: 30, startLevel: -1, abrEwmaFastVoD: 2 }
```

- `maxBufferLength` 20: asks for the next piece below 20 s, so **20 s plus up to one piece** are ahead (measured 24.0 at most).
- `startLevel: -1`: the first piece is a small one that measures the network. By default it starts with the first quality in the playlist, 720p,
  which takes about 10 s at 1.2 Mbit/s.
- `abrEwmaFastVoD: 2` (default 3): forgets the fast network sooner. See the table.
- Chrome needs `--autoplay-policy=no-user-gesture-required`, or a real click. `--disable-audio-output` keeps the laptop's sound device out of it
  (one run moved by 150 ms in the middle, very likely when the device changed).

Journey J3 with clip A, seconds after the drop to 1.2 Mbit/s, back to 20 at 30 s. All runs: **0 stalls**, clip's clock within 0.01 s of the wall
clock, never less than 9.1 s ahead.

| Settings | Runs | 720p piece on its way takes | 480p still asked at | 240p from | First 480p after the return | 720p again |
|---|---|---|---|---|---|---|
| default speeds | 3 | 9.7 s | 9.7 and **14.0** | 18.2 | 13.4 s | never |
| `abrEwmaFastVoD: 2` | 3 | 9.7 s | 9.7 | 14.0 | 9.1–9.4 s | 33 s |

A 480p piece takes 4.3 s at 1.2 Mbit/s and a 240p piece 1.7 s; at 20 Mbit/s 0.6 s (720p), 0.2 s (480p).

**Clip A must be hard to compress,** or 480p fits into 1.2 Mbit/s and the player rightly stays there (the plain test pattern needs only 0.7). Make it with:

```
ffmpeg -f lavfi -i testsrc2=s=1280x720:r=25:d=90 -f lavfi -i sine=frequency=440:sample_rate=48000:duration=90 \
  -vf "noise=alls=60:allf=t,format=yuv420p" -c:v libx264 -preset veryfast -b:v 8M -maxrate 8M -bufsize 8M \
  -g 50 -keyint_min 50 -sc_threshold 0 -c:a aac -b:a 160k -shortest clip-a.mp4
```

(Run as written: 720p 3.11, 480p 1.40, 240p 0.55 Mbit/s, 69 tasks. The clip A in the J3 table had a flash, a beep and a frame number as well: 2.97, 1.35, 0.54.) It must come out with 480p's `BANDWIDTH` above 1.2 million; check that in the test.

## Corrections to the plan

| Plan | Measured | So |
|---|---|---|
| 350 MB with `prlimit` | address space fails, see above | `--data=500000000` |
| output 2 × the source | wrong for tiny sources | larger of 64 MB and 2 × |
| a 500 MB file needs up to 1 GB of work space | 529 MB source: 1.24 GB besides the source, 1.8 GB in all | delete the source after step 2 and each chunk once stored: about 1.1 GB **[estimate]** |
| cutting 2 min | 17 s for 529 MB | fine; 3b needs its own limit |
| 720p 2.9, 480p 1.36, 240p 0.55 Mbit/s with sound | 2.97, 1.35, 0.54 for clip A; 1.78, 0.71, 0.31 for a plain pattern | only clip A fits J3 |
| all of clip A about 55 MB | 48 MB | fits the edge |
| at most 20 s ahead | up to 24.0 s | "20 s plus one piece" |
| J3.2: the 720p piece takes 9.5 s | 9.7 s | fine |
| J3.2: later than 15 s after the drop only 240p | with default speeds 480p was asked for at 14.0 s: 1 s to spare; with `abrEwmaFastVoD: 2` 240p from 14.0 | set it |
| J3.3: 480p within 20 s | 9.1–9.4 s | fine |
| J3.3: "the three stretches" | 720p, **480p for 4 s**, 240p, 480p, and 720p for the last 7 s | expect: falls to 240p, rises again |
| J5, J6: 45 pieces in 9–26 s | 13.3 s, 3.4 pieces a second | 5–25 and 3 min hold |
| J8.1: "a picture of 4000×3000" | a JPEG is "not a video"; only a **video** of that size is "too large" | make the test file a video |
| J8.1: "each with its own reason" | text and playlist both are "not a video we can read" | three reasons for four files |

**Not measured:** step 3b with its 20 Mbit/s cap on a whole 10-minute clip (36 s were tried). `--cpu` and `--fsize` together were checked while building; the bandwidth
limit through the real edge. **Not tested:** Safari and Firefox, HDR, a mirrored front-camera flag (treated as rotation only), clips of 60 minutes, everything with storage and the JVM running.
