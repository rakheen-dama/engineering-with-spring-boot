# QA summary: youtube (Benchreel)

## Run 3: k3d, a review and one run

**Run:** 2027-01-01 (19:05 to 19:33 UTC), the local k3d cluster, commit `c80728b3`, images built before (`up --no-build`). By an agent that built none of it. The scope is the small one for k3d: it deploys, it works, it goes
away. The report folder `qa/reports/2027-01-01-2115-k3d/` is local and not committed. The laptop was short of memory throughout (about 17.7 of 18.4 GB of swap in use when the journeys began).

**Everything meant for k3d passed. No blocker; 1 major finding, in the production guide; 3 minor ones.** No journey, limit or check was loosened: `journeys/` is unchanged, and `support/` only learned where things are on k3d.

### What ran

| | Result |
|---|---|
| `k3d.sh reset`; `down` with nothing there | 7 s; 0 s, exit 0 |
| `k3d.sh up --no-build` from nothing | 3 min 20 s, every pod ready. temporal-matching restarted once at its start (exit 1), as the guide says |
| J1, J2, J3, J8 in one run | 4 of 4, 11.0 min; J4 to J7 skipped by decision |
| J1 | a clip of 12 s ready after 17.1 s; picture 3.3 s after the click (Compose: 0.9 s) |
| J2 | ready 13.4 s after the last part |
| J3 | 720p, 480p, 240p, 480p, 720p; never stood still |
| J8 | refused after 4.2 to 11.2 s, the good one ready after 16.3 s |
| `exploratory/k3d-network-policy.sh` | 166 checks, 0 failed, 27 s |
| From ffmpeg's container, by hand | the node (its kubelet, API server and port 80), the Gateway's proxy, 169.254.169.254, 1.1.1.1, 8.8.8.8: all closed |
| Upgrade that changes the configuration, with the gateway scaled to 0 before | 14 s; the gateway is back, as the guide says for k3d |
| Rollback | 18 s. After each of the two an old clip of 48 MB played whole and a new one was ready (11.9 and 8.3 s) |
| `helm lint`, `kubeconform -strict` (1.36) | 22 local, 20 production, 22 data resources, all valid |
| The page, light and dark | shelf and a playing clip (720p), nothing in the browser's console |
| `k3d.sh down`, `reset` | 11 s. No pod, volume claim, Secret or release left; the volumes' folders are gone from the node |

- **Storage.** `/data` is the claim's folder (`/proc/self/mountinfo`), exactly where the image declares its volume. After `rollout restart` of storage and of the edge (so with an empty cache) the old clip came whole, 76 files, and the next upload's event was
  answered 204.
- **Time limits.** The proxy's own configuration: the edge's two routes have no limit on the request and 150 s on standing still; the page has 30 s; no retries anywhere. One part sent over 45.9 s went in whole. The slow download wasn't repeated.
- **The proxy's log.** Left out: the two hosts as they are, with a port, in upper and mixed case, with a dot at the end, with spaces or a tab before the name, as an absolute address, over HTTP/2. Logged: every other host, and requests with a broken or missing host. Two odd
  spellings are logged with their path (`x@watch.…`, `a.watch.…`): they lead nowhere (404), and no browser sends them.
- **The edge.** User 101, no capabilities, read-only; the rules with both secrets are on a tmpfs of 1 MiB; nginx keeps 512 MB at most, the folder may have 2 GiB.
- **Logs.** None of the 12 secrets, no watching token, no usable signature, in any pod's log or the proxy's. Storage logged the slow part's address with `X-Amz-Signature=redacted`. No warning from a service of Benchreel. **The services' logs of the journeys themselves are missing:**
  storage, the edge and the three services were replaced before the logs were saved, so those cover what came after (uploads, a slow and a broken-off one, altered addresses, two browsers). The proxy's log covers the journeys too.
- **Memory,** highest in the journeys (MiB): processing-service 641, video-service 306, gateway 218, temporal-pg 188, storage 96, youtube-pg 96; 1,788 together at one moment. No container was ended for memory.
- **Alerts:** each metric, label and bucket they ask for is there in the running app. `promtool` wasn't repeated.

### Findings

*All four are corrected in `DEPLOYMENT.md`.*

- **M1 (major, production guide). Every deploy of processing-service stops halfway, unless something adds nodes, and the guide doesn't say so.** A pod asks for 3 CPUs (`helm/youtube/values.yaml:183`), a rollout starts a third one before it ends an old one (`maxSurge: 1, maxUnavailable: 0`,
  `templates/deployments.yaml:17`), and there are two transcoding nodes of 4 vCPU (`DEPLOYMENT.md:129`, `:355`), each full with one pod. The third stays `Pending`, and `h upgrade --wait` (`DEPLOYMENT.md:324`) gives up. The HPA's 2 to 10 pods need the same. No file in `deploy/` names a node
  autoscaler, and EKS has none [unless it is set up](https://docs.aws.amazon.com/eks/latest/userguide/autoscaling.html). Worked out from the values, not run. Smallest fix: name one (Karpenter, Cluster Autoscaler or Auto Mode) in "Before the first install", and give the deploy a `--timeout` that leaves time for a new node.
- **m1 (minor). "Rotate a password" isn't complete for storage on k3d** (`DEPLOYMENT.md:329`). A new `VIDEO_STORAGE_SECRET` in the Secret, and storage and video-service restarted: every new upload is answered 503 `storage-unavailable` (`SignatureDoesNotMatch` in storage's log). Storage learns its keys from the Job
  storage-setup only. After `h upgrade youtube-data …` with its two `--set-file` options an upload went through. The same must hold for `PROCESSING_STORAGE_SECRET` and `EDGE_STORAGE_SECRET` (read in `storage-setup/setup.sh`, not tried). Fix: say so in that row.
- **m2 (minor). "Deploy new workflow code" on k3d opens the gateway again in its step 3** (`DEPLOYMENT.md:325`), while the old processing-service still runs: a clip finished in that moment begins with the old code. "Close" and "Restore Postgres" say this, this row doesn't.
- **m3 (minor, production guide). The cache's user must be called `default`,** because video-service sends a password and no name (`video-service.yaml:47`), and the chart can't set one. "Before the first install" (`DEPLOYMENT.md:323`) asks only for `volatile-lru`. On ElastiCache that is
  [a new user with that name and an id of its own](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/Clusters.RBAC.html).

The rest of the runbook was read against the code: the order in "Deploy new workflow code", "Close" and "Restore Postgres" is right, and each says what brings every service back.

### Not tried

Kills, freezes, cut links, pairs, load, a full cache and production values: not on k3d, by decision. `k3d.sh up` over an existing install (read only; the data chart's second run was tried by hand), a build from source, `--replace`, and the restore itself.
One mistake of the run's own: the first rotated key ended in a newline, so storage-setup refused it; the result above is from the second try.

## Run 2: local, after the fixes

**Run:** 2026-12-19 (03:42 to 04:23 UTC), local (Docker Compose), commit `91fe242`, three new images, after `run.sh reset`. By an agent that built none of the app and
none of the fixes. The report folder `qa/reports/2026-12-19-final/` is local and not committed.

**All findings of run 1 that were to be fixed are gone. 7 of 8 journeys passed in one run (12.4 min); J2 failed through its own check and passed alone once that was
corrected. No blocker, no major finding, 1 new minor one.**

### Journeys (03:56:43–04:09 UTC)

| | Result | Key numbers |
|---|---|---|
| J1 from a file to a clip that plays | ✅ 1.1 min | ready 6.9 s after the upload, picture after 917 ms, 9 tries |
| J2 the laptop closes | ❌ the test, then ✅ 33 s | parts 5 to 8 sent, ready 5.1 s after the last |
| J3 the network gets slow | ✅ 2.3 min | 720p, 480p, 240p, 480p, 720p; 0 stalls; only 240p from 16.0 s after the drop; 480p 8.1 s after the return |
| J4 carry on elsewhere | ✅ 1.6 min | "isn't being saved" 4.9 s after the kill; opened again at 1:05, browser 2 was at 1:07 |
| J5 storage tells us twice | ✅ 1.5 min | ready 28 s after the start, 45 tries |
| J6 killed in the middle | ✅ 2.2 min | service ready after 6.0 s, clip after 25.0 s, 48 tries: exactly the limit |
| J7 storage is gone | ✅ 3.2 min | upload refused after 86 ms; clip C ready 26.2 s after storage's start, 48 tries |
| J8 files that aren't | ✅ 20 s | refused after 1.5 to 6.4 s, the good one ready after 9.3 s |

**J2** asked Temporal for the run's result as soon as the clip was `ready`. The run still takes its work files away then, and it ended 239 ms after that: one run, "published". The
journey now waits up to 15 s for the run to end; what it requires is the same.

### The findings of run 1

| | Now | Shown by |
|---|---|---|
| M1 the edge is killed for memory | gone | 256 MB. 207 clips, 1,612 MiB, after a fresh `down` and `up`. `watchers.mjs`: 14,024 files, 83 uploads of 40 MB, at most 61 MiB that it couldn't give back, nothing asked for twice. `edge-full.mjs 1 16`: 6,880 files, none failed. No `oom` in Docker's events, no restart |
| M2 sound after the last picture is thrown away | gone | `slides` 20 s, `still-at-the-end` 20 s, `one-picture-and-a-talk` 30 s |
| the same at 50 and 60 pictures a second (found by a review) | right | four files with 301, 301, 51 and 61 pictures and 9 s more of sound: every picture after the last one shows it, 225 of 225 and 270 of 270, in all three qualities (44 to 53 dB; any other picture at most 10). The still isn't empty, and right also where it comes from that part |
| m1 a cut-off file is published | gone | refused as `damaged` (twice). Not for formats that don't know their length: README, "Known limits" |
| m2 `down` loses positions | gone | Ines's last report was 23, right before `down`; after `up` it is 23. The clip was ready 27.1 s after `up` began, with 47 tries and one run, and the half upload went on from its 4 parts |
| m3 tries disappear from the map | gone | `hungry.mjs 48`: 20 tries before the refusal, 20 after it |
| m4 three hungry files: 1,480 of 1,536 MiB | stays, a stated limit | one hungry file and an honest one: 1,255 MiB, nothing killed, the honest clips ready after 11 and 13 s with 9 tries. Three at once weren't tried again |
| m5 the cache isn't counted after a restart | gone | 82 MiB before a restart of the edge, 4 KiB once it answers again |

### New, and open

- **n1 (minor). A file that needs too much memory is sometimes refused as `damaged`, not `too-demanding`.** In this run the third refusal of one piece came from the encoder (`x264 [error]: malloc of size … failed`,
  exit 187), and `Tools` counts only `Cannot allocate memory` as a limit. In run 1 the third was such a line. The clip is refused either way; the maker reads the less fitting reason.
  Reproduce: `node exploratory/hungry.mjs 48`.

### What else was run

- **Tests, all forced:** 615 in Java, none failed or skipped (gateway 228, video-service 174, processing-service 185 and 13 in its image, contracts 14, the main flow 1); the page's 30 unit tests and 57 browser
  tests (4 more only take pictures, when asked to).
- **Odd files:** all 21 as they should be. **Run 1's two noise cases weren't noise:** the script wrote zeros. With real noise in the middle the clip is published whole (20 s), with noise to the end it is refused as `damaged`.
- **On the system after the last reset:** `access.mjs`, 166 checks, all as expected; `books.mjs --deep`: 13 clips ready, whole and decoded, 3 refused with a reason that fits, no work files, no open upload, the one saved position the same in Redis and Postgres.
- **Logs:** no ERROR from a service of Benchreel, and 7 warnings in the journeys, each about something that was stopped or a bad file. Storage wrote 8 about the altered signatures that `access.mjs` sends. One stack trace, at level INFO: Tomcat's own, about the
  header that `access.mjs` makes too large. None of the 12 secrets, no watching address and no usable signature in any log.
- **Memory peaks in the journeys** (MiB): processing-service 637, video-service 337, gateway 240, Temporal 136, storage 94, Jaeger 78, Postgres 55, Redis 13, relay 9, edge 8. Highest sum at one moment 1,504.

### Not done

Every check after the journeys ran once, the files at 50 and 60 a second and the cut-off one apart. Not repeated: the outages of `away.mjs`, `crowd.mjs`, `page.spec.ts`, two instances, traces; and what run 1 lists below under "Not checked" holds here too.
Known weaknesses of the scripts, from a review and not fixed: `upload()` takes a part for done although its report failed; `dockerLater` has no time limit, and a half-made test file would be used again; `edge-viewers.mjs` and `crowd.mjs` end
with an exception when an upload or a watch answer fails; `viewers.mjs` accepts `busy` with a 502 or 504.

## Run 1: local, the first run

**Run:** 2026-12-19 (2026-12-18 23:32 to 2026-12-19 00:57 UTC), local (Docker Compose), commit `b6c5ebe`, after `run.sh reset` and `up` with a
build. QA agent and observer in one; it built none of the app. The report folder `qa/reports/2026-12-19-qa/` (logs, stats, videos,
pictures, every script's output) is local and not committed.

**8 of 8 journeys pass (12.7 min, once, no retries). No blocker, 2 major findings, 5 minor.** After 16 outages, two restarts in the middle of
everything and 294 uploads, every clip that a maker had finished was ready and whole, or refused with a reason that fits, and nothing was
stuck. The major ones: the edge is killed for lack of memory while people watch, and a clip whose picture stands still at the end is cut
short without a word.

### Journeys (23:33:42–23:46:26 UTC)

| | Result | Key numbers |
|---|---|---|
| J1 from a file to a clip that plays | ✅ 1.1 min | ready 6.9 s after the upload, picture after 831 ms, 9 tries |
| J2 the laptop closes | ✅ 31 s | parts 5 to 8 sent, ready 4.9 s after the last |
| J3 the network gets slow | ✅ 2.2 min | 720p, 480p, 240p, 480p, 720p; 0 stalls; only 240p from 16.0 s after the drop (the criterion says 15 s after it) |
| J4 carry on elsewhere | ✅ 1.6 min | "isn't being saved" 4.8 s after the kill; opened again at 1:05, browser 2 was at 1:06 |
| J5 storage tells us twice | ✅ 1.7 min | ready 27 s after the start, 45 tries |
| J6 killed in the middle | ✅ 2.1 min | service ready after 5.4 s, clip after 24.3 s, 48 tries: exactly the limit |
| J7 storage is gone | ✅ 3.1 min | upload refused after 117 ms; clip C ready 22.7 s after storage's start |
| J8 files that aren't | ✅ 19 s | refused after 1.4 to 6.1 s, the good one ready after 9.2 s |

### Findings

**Major**

- **M1. The edge runs out of memory while people watch, and is killed.** `compose.yaml`, `edge`: `mem_limit: 64m`. While nginx fills its
  cache, the container is at 62 to 64 MiB all the time (nginx itself has 4; the rest is file cache and the kernel's), and the kernel kills it:
  `oom`, then `die exit=137` in Docker's events (00:30:56 UTC, first seen while `books.mjs` read the clips one file after another). It comes
  back by itself within a second, but everything on its way breaks off, and **that includes parts being uploaded: the upload door is
  the same container**. 22 restarts in this run. At the pace of real players (20 s at once, then a piece every 4 s), without an upload beside them:

  | Viewers, 60 s, different clips | | The edge died | Files asked for again | Given up after 3 tries | Slowest |
  |---|---|---|---|---|---|
  | 20 | 167 Mbit/s | 3 times | 69 of 3,039 | 0 | 4.8 s |
  | 50 | 332 Mbit/s | once | 79 of 6,025 | 0 | 4.6 s |

  So with 20 s in hand a viewer hardly notices; one who has just opened a clip or jumped waits. The README's 200 viewers didn't find it because
  `load/*.mjs` open clips and report positions, but never fetch a piece; its table says 34 MiB for the edge.
  Reproduce: `node exploratory/edge-viewers.mjs 20 60 0` (1 min), or `edge-full.mjs 1 16` (died in 3 of 3 runs, 10 times).
  **It takes more video than the cache already holds:** these runs had 117 to 254 clips, about 1.3 GB and more. On a fresh system with 13 clips the same 20 viewers
  did no harm, twice (all files within 83 ms), and neither did the journeys. Where between the two it begins wasn't measured, so the scripts fail
  only on a well-filled shelf.
- **M2. A clip ends with its last picture's beginning, whatever the file says, and the rest of the sound is thrown away.** The length is the last
  picture's time plus one picture (`docs-media.md`, step 3; `Cutter.pictures`, `Cut.of`). Slide shows, screen recordings and talks over one picture
  have no new picture while nothing moves. All are `ready`, and nobody is told:

  | File (its own length) | Published |
  |---|---|
  | `slides`: a picture every 5 s, with sound; the video track itself is 20 s long | 15.03 s |
  | `still-at-the-end`: nothing moves after 0:08, the sound goes on to 0:20 | 8 s |
  | `one-picture-and-a-talk`: one picture, 30 s of sound | 0.04 s |

  Each seen twice. Not among the README's limits. Reproduce: `node exploratory/odd-files.mjs slides still-at-the-end one-picture-and-a-talk`.

**Minor**

- m1. A file that was cut off (the first 55 % of a clip of 20 s, whose header still says 20 s) is published as 11 s and `ready`. The reason `damaged` ("part of
  it can't be read") would fit, or at least a word to the maker. Twice. `odd-files.mjs cut-off`.
- m2. `run.sh down` loses the position reports of the last seconds: Ines's went from 23 back to 14.8, both times. Compose stops Redis
  and video-service at the same moment, and nothing is brought to Postgres first. The README states this for a Redis that *dies*; here it is a planned stop.
  `restart.mjs`.
- m3. When a clip is refused, the tries of the pieces that were waiting for their next one disappear from the map: 22 became 15, and 89 became 25
  (`contracts/README.md`: "counts the times transcoding a piece was started"). `hungry.mjs 48`; `REFS=1 hungry.mjs 20` with less memory.
- m4. Three hungry files at once brought processing-service to 1,480 of its 1,536 MiB, not counting the file cache. Nothing was killed, but
  `docs-media.md` reckons with 260 MiB for the largest ffmpeg, and it was 390.
- m5. After a restart the edge doesn't count what its cache already holds until a minute later: 1,018 MiB on disk instead of 512.

### What held

- **Does a file that eats memory hold up honest clips? No.** A codec header of 20 to 48 MB makes each ffmpeg hold up to 390 MiB
  (`hungry.mjs`). With the real limit nothing was killed in 5 runs: each such clip was refused as `too-demanding` within a minute, and honest
  clips of 12 s beside them took 10 to 40 s instead of 4 to 5. To see what happens when memory does run out, the container's limit was lowered from outside to
  1,000 MiB, once: 71 ffmpegs killed, the service itself once (back after 5 s); 8 honest clips ready after 5 to 20 s with 9 tries each, the hungry one
  refused after 77 s. It wasn't tried for hours.
- **Outages** (`away.mjs`, 35 s each, with a clip being transcoded, 40 MB on their way and somebody watching). In all 16 runs the clip and the upload
  became ready, nobody got a 500, and the last position that was said to be saved was the one in Postgres:

  | | Frozen (`docker pause`): clip ready after its return | Stopped: clip ready after its return | What people were told |
  |---|---|---|---|
  | Postgres | 11.2 s | 10.2 s | 503 `database-unavailable` within 1.1 s; right again after 4.1 s at most |
  | Redis | ready before | ready before | 503 `positions-unavailable`; clips as always |
  | storage | 14.8 s | 37.5 s | the steps say that storage is away |
  | Temporal | 13.7 s | 18.8 s | 503 `temporal-unavailable` for the steps, 8.1 s longer after a stop |
  | event relay, edge | ready before | ready before | nothing; no answer from the edge |
  | processing-service | 13.7 s | J5, J6 | 504 for the steps |
  | video-service, gateway | 0.6 s, 0.1 s | – | 504 after 10 s; no answer |
- **`down` and `up` in the middle of everything** (`restart.mjs`, twice): ready after 16.6 and 18.9 s, the clip after 23.5 and 25.5 s with 48 tries for 45 and one run,
  the half upload went on from its 4 parts.
- **Limits** (`crowd.mjs`): 485 MiB ready after 74 s, with 821 MiB in the work folder; ten minutes after 161 s, 450 tries for 450, and a short clip of the other maker meanwhile
  after 16 s; 12 clips of both makers at once, each ready with no try too many, the last after 63 s, while a watcher's slowest answer took 164 ms.
- **Odd files** (`odd-files.mjs`): a phone's clip (1080p on its side with a flag, variable rate, sound 0.4 s late) came out upright and 21 s long; 0.48 s; a single picture;
  no sound; sound that starts 6 s late; 60 a second; a browser's WebM; noise in the middle. Refused with a fitting reason: a photo (twice), sound only, a file without its
  index, noise to the end.
- **The page** (`page.spec.ts`, 13 tests): five clicks and Enter six times make one clip; back, forward and reload while sending; the tab closed at the button, before *finish* and during it;
  one upload gone on with in two tabs, and discarded in another; two devices that take a clip from each other four times; 40 jumps, reload and close while playing;
  seven people in a row; keyboard only, always with a visible focus; six screens at 320, 375 and 1440 px in both themes; hard titles. Run twice, the second time on a fresh
  system. There the keyboard test failed once, because it looked for the focus at once after Escape: the menu hands it back 9 to 22 ms later. The test now waits for it, and passed 8 times.
- **Access** (`access.mjs`, 166 checks): other people's uploads and clips, learners on makers' paths, forged identities, 30 odd paths with four methods, about 30 bad announcements, 20 announcements at once under
  one key (one upload) and 12 more (three unfinished, no more), the door with 12 altered addresses, the edge with 12, 60 reports in any order (the last counts). processing-service has no way out and
  reaches neither Postgres, Redis nor an actuator.
- **The books** (`books.mjs`): 254 clips ready with every file that belongs to them in storage and right sizes (108 of them decoded from end to end), 19 refused with a reason that fits,
  none on its way, no work files, no open upload in storage. Redis was empty then, after `down`; on the fresh system at the end
  (13 clips, all decoded) the three saved positions were the same in Redis and Postgres.

### Observer

During the journeys: no ERROR, no stack trace, no restart, no OOM kill; 7 warnings, each about something that was stopped or a bad file. Every 5xx in the traces that could be read has its span marked. In the whole run no service of
Benchreel wrote an ERROR, and each outage was one line when it began and one when it ended. None of the 12 secrets in `.env`, no watching address and no usable upload address is in a log, a trace, the metrics or the page.
Storage's log has 21 lines with the query of a slow upload, with the signature blacked out by storage itself. Traces name no person and no position. Jaeger's 5,000 traces are 6 to 7 minutes
of journeys, so those of J1 to J3 could not be read afterwards.

**Memory peaks** in the journeys (MiB, of the limit): processing-service 618 of 1536, video-service 337 of 512, gateway 237 of 448, Temporal 139 of 384, Jaeger 89 of 384, storage 69 of 384, Postgres 53 of 384,
edge 34 of 64, Redis 12 of 96, relay 9 of 32. Highest sum at one moment 1,557, with the container that made the sample clips. The README's addresses, commands and closed ports are as it says.

### Not checked

k3d; Safari, Firefox, a real phone, screen readers; clips of an hour; a full disk; the 24 hours after which a clip is given up and an unfinished upload discarded; two instances of a service; HDR and a mirrored
front camera; real films from a phone (these were made with ffmpeg); what a browser shows while the edge is being killed (M1 was measured with a script that behaves like the player). The recovery times are from one run each, on a laptop where other programs used about two
CPUs.

The scripts run from `qa/`: `node exploratory/<name>.mjs`, `npx playwright test -c exploratory`. `odd-files.mjs` fails until M2 is fixed; `edge-viewers.mjs` and `edge-full.mjs`, on a
well-filled shelf, until M1 is. Their files (1.8 GB) are kept in `qa/files/odd/`, git-ignored.
The first run's data was removed with `reset` at 00:48 UTC, because Docker's disk was 94 % full: its clips and Temporal's runs are gone, the logs and scripts' outputs are kept.
