# QA summary: instagram (Halfstop)

## After the pull request's review: the images as they are now, local

2027-01-02, 13:53 to 14:30 UTC, by the orchestrator, after the fixes that the review of pull request #98 led to. Fresh system, the shared queue held, load 17 to 43. **J0 to J8, 9 of 9, in one go, without a retry (7.3 min):** J1.1 2.0 s, J2.2 4.1 s, J4 4.4, 2.3 and 4.2 s, J5.1 6.1 s, J6.2 17.5 s, J7 37.9 and 31.7 s, J8 5.7 and 4.5 s.

- **The photos that hung for a day** (7616 x 5728, 5776 and 5808, and one with noise): refused as too demanding after 1.1 to 6.7 s. A good photo sent right behind them was posted after 6.8 s.
- `kills.ts`, all nine: 36 photos, each one post with one copy for each follower. `accounts.ts`: 147 posts for 147 posted drafts, every feed right, nothing left in the queues; its one complaint is the upload that `ind-finish.ts` leaves open.
- `access`, `ind-api`, `ind-discard`, `ind-drawer`, `ind-finish`: nothing wrong. `ind-files` (86 checks right) and `ind-look` (62 right) say what they said in run 1: `random.jpg` is "not a photo" and not "damaged", small targets in the drawer, and no outline on the body. They were known to run 1 and aren't counted as findings.

## Release round: the images before that review, local

2027-01-02, 12:03 to 12:10 UTC, by the orchestrator, because J2 had failed once in run 2. Fresh system (`reset`, `up --no-build`), the shared queue held so that no other project's build ran beside it, load 24 to 43. **J0 to J8, 9 of 9, in one go, without a retry (7.8 min).** J1.1 2.6 s, J2.2 2.7 s, J4 4.6, 2.6 and 4.2 s, J5.1 6.2 s, J6.2 14.4 s, J7 38.2 and 31.6 s, J8 5.8 and 5.0 s.
In J2, five feed answers were `partial` and whole when asked again, which the contracts allow; the integration runs had none. Chrome itself had to be started a second time once, before J3.

## Run 2: after the fixes, local, independent

**Run:** 2027-01-02 (10:41 to 12:00 UTC), local (Docker Compose), the app as it is uncommitted on `8a5add70`, after `run.sh down`, `reset` and `up --no-build` (29 s). By the same agent, who still fixed nothing. The five images hold exactly the compiled classes and the page that were built after the last change of each source.
Report folder: `qa/reports/2027-01-02-1241-local/`; new scripts: `qa/exploratory/ind-*-around.ts`, `ind-hundred.ts`, `ind-open.ts`.

**All six fixes hold (M1, M2, M3, m1, m3, O1). No post was lost or doubled. J2 failed in the full round and passed when repeated; the machine was starved of processor time, see below. One new minor finding, n1.**

| Finding | Status | Tries |
|---|---|---|
| M1 one request breaks a file for everybody | **fixed, holds** | `ind-edge-query.ts`: 9 of 9 photos and the video. `ind-edge-around.ts`: 23 other ways, each on a fresh file and then compared with what storage has (`??`, `%3F`, `%253F`, `;`, `%0A`, `%00`, HEAD, ranges, headers, an address with a host, a client that hangs up), and all playlists and pieces of a film: nobody else ever got anything but the file. The door refused 4 of 4 changed addresses |
| M2 a post isn't made, and its owner isn't told | **fixed, holds** | `ind-finish.ts`: 6 of 6; five were posted by themselves, and the one whose parts didn't get through is said on the feed. post-service away for 75 s: posted by itself 59 s after its start, and 20 s with the tab behind another (the next asking may be 30 s away). Page closed and opened again: said after 0.2 s, to Ben only. Discarded elsewhere: no more asking, no notice. Two tabs: one post. Four uploads that went well, seen from three windows: no false notice. But see n1 |
| M3 somebody followed again stays hidden | **fixed, holds** | `ind-two-tabs.ts`: 5 of 5 rounds. `ind-feed-around.ts`, Dan and The Gallery: followed and unfollowed again elsewhere (at once, after 0.7 s, after 2.5 s), 24 of 24 never shown, not for a moment; followed again while she reads further down: nothing jumps, a notice, and they are back after the press, 7 of 8. In the eighth The Gallery's posts weren't there within 10 s; in those seconds feed-api had no answer from follow-service, and then popular accounts are missing by design |
| m1 "Posted" and "didn't answer" at once | **fixed, holds** | `ind-upload.ts` 4, the answer to *finish* lost: 3 of 3, asked twice, "Posted" and nothing else. If another tab finishes the draft, the first one goes on saying "isn't answering" until it asks again, 30 s at most |
| m3 unfinished uploads vanish from the list | **fixed, holds** | nine behind 108 later posts and a tenth: all ten listed, each discarded on the page, and posting works again. Once. *Ten* behind more than 100 can't be: with ten nobody can post |
| O1 an outage of Temporal is in no log | **fixed, holds** | nobody using the app, Temporal killed three times for 25 s: one line within 1 s and one after 10 s, each time |
| m2, m4, m5, m6, m7 | left, by decision | known limits in the README; not tried again |

**New, minor**

- **n1. "An upload has stopped" in another browser, while it is being sent.** On a slow line a part takes longer than the 2.5 minutes after which another browser believes that nobody sends it. Ben sends 35 MB at 60 kB/s; 151 and 152 s later his other browser says that an upload has stopped, while the sending page shows 8.7 of 34.9 MB and goes on. 2 of 2.
  Three parts go at once, so it takes a line below about 100 kB/s (reckoned: 15 MiB in 150 s). Nothing is lost by it, unless he believes it and discards the upload, which asks twice. The reason given in `ui/src/logic/unfinished.ts` ("a part is given up after 30 s without a byte …") doesn't cover a part that is slow but moves. Repeat: `node exploratory/ind-finish-around.ts G`. Pictures: `hands/shots/g-*.png`.

### Journeys and kills

The machine was overloaded by work of other projects outside the queue: a load of 75 to 295 on 10 processors. So the times here say little.

| | Full round (10:42:49 to 10:52) | J0 to J3 again (11:37, load 60 to 110) |
|---|---:|---:|
| J1.1 | 8.1 s of 15 | 2.7 s |
| J2 | ❌ one `GET /api/feed` of the test got 503 `posts-unavailable` | ✅ J2.2 3.6 s of 15 |
| J3 | ✅ | ✅ |
| J4.1 / J4.3 none left / back | 6.1 / 2.4 / 4.6 s of 10 | |
| J5.1 | 6.3 s of 20 | |
| J6.1 / J6.2 | 43 ms of 1 s / 17.0 s of 30 | |
| J7.1 / J7.2 | 41.8 s of 180 / 33.9 s of 60 | |
| J8 refusals / the good photo | 6.2 s of 60 / 4.1 s of 30 | |

**J2's failure:** at 10:44:47.9 feed-api had waited 1 s for post-service in vain and said so, as `contracts/feeds.md` has it (trace `69b46b94266f5e29ebc015788fa4239c`). In the same second Redis logged 113 ms without a processor and post-service's command to it ran out of its 200 ms. The journey takes any 503 for a failure. The video's own way wasn't at fault.

`kills.ts`, all nine: 36 photos, each one post with a copy for each of the two followers, and still half a minute later. Seconds until all were there: gateway 12.4, post-service 15.7, follow-service 19.8, feed-api 9.9, feed-worker 30.7, processing-service 13.7, event relay 2.7, edge 5.5, Jaeger 0.5.
`accounts.ts`, after the kills: 293 posts for 293 posted drafts, and as right once more at the very end, every feed right, nothing in the queues, the dead letters or Temporal. Its one complaint was an upload that `ind-finish.ts` leaves open; it is discarded. Memory: 2.3 GiB at most. No container ended by itself.
Once, before the run, `run.sh down` and `reset` failed: Docker couldn't end the DynamoDB container ("did not receive an exit event") at a load of about 100, and the `up` after it waited for a container that was gone. The second time everything worked.

Three of my own scripts broke off under that load and were run again, whole: `ind-finish.ts` and `ind-upload.ts` at their start (a service or a feed didn't answer in time), and `ind-two-tabs.ts` in its second round, after that round's checks, because the page's end didn't come within 60 s. `ind-upload.ts` ran last, after `down` and `up` with kept data: all 11 scenarios as in run 1, nothing wrong.

**Corrections to run 1:** two uploads were left open, not one (the observer's O3): `0dc1bbd7-e812-844c-b012-fe565d40593d` and `b4ca16e3-030c-8773-94c0-bd9daebff073`. And m3 said that ten hidden uploads could shut somebody out: they couldn't, because there can't be more than nine behind later posts.

**Not tried in this run:** whether a closed browser on a real phone is noticed; Chrome without its locks (an address without TLS); load. The app is down; its volumes and `.env` are kept.

## Run 1: local, independent

**Run:** 2027-01-02 (09:03 to 10:06 UTC), local (Docker Compose), branch `showcase/instagram` at `8a5add70` plus the uncommitted app, after `run.sh reset` and `run.sh up --no-build` (20 s; the five images hold exactly the classes of the sources). By an agent that built, reviewed and
integrated none of the app. Runs went one at a time through `quiet.sh`. Report folder: `qa/reports/2027-01-02-1104-local/` (logs, stats, videos, pictures, what each script said in `hands/`; local, not committed). The scripts written for this run are `qa/exploratory/ind-*.ts`.

**All journeys pass (J0 to J8, 9 of 9), twice, without a retry. No blocker, 3 major findings, 7 minor.** No post was lost on the server or doubled, nobody saw or changed what isn't theirs, no published file says where or with what it was taken. Nothing was fixed by me.

### Journeys

| | First (09:04:58 to 09:12:26) | Again (09:57:34 to 10:06:26) | Limit |
|---|---:|---:|---:|
| J1.1 a photo on top of a follower's feed | 2.7 s | 3.1 s | 15 s |
| J2.2 a finished video in the feed, and playing | 4.1 s | 4.2 s | 15 s |
| J3 an upload breaks off | ✅ | ✅ | |
| J4.1 all 30 posts / J4.3 none left / all 31 back | 4.2 / 2.4 / 4.1 s | 4.4 / 3.4 / 4.1 s | 10 s each |
| J5.1 a popular account's photo, the last of three | 8.2 s | 8.8 s | 20 s |
| J6.1 slowest answer / J6.2 whole again | 50 ms / 14.5 s | 73 ms / 16.6 s | 1 s / 30 s |
| J7.1 a video after the kill / J7.2 a photo after the kill | 37.5 / 33.5 s | 43.0 / 33.5 s | 180 / 60 s |
| J8 the slowest of three refusals / the good photo | 5.8 / 5.3 s | 6.6 / 6.1 s | 60 / 30 s |

Memory: 2.2 GiB at most for all containers together (samples every 10 s and more, so short peaks may be missing); highest against its limit: follow-service 255 of 384 MiB. No container ended by itself. None of the 14 secrets of `.env` and no signed address is in the containers' logs.

### Findings

**Major**

- **M1. One request by anybody breaks a photo or a video for everybody, for as long as the edge keeps the file.** The edge passes the query of an address on to storage, but keeps the answer under the file's name alone (`edge/default.conf.template:60`, `rewrite ^ /halfstop/media/$media/$file break;` keeps the arguments; `:73`, `proxy_cache_key $media/$file;`).
  Storage obeys `response-content-encoding`, `response-content-type` and the like. Whoever asks for a file before the edge has it decides what all others get, and with `immutable` their browsers keep it too. The edge keeps a file for a year at most, or until nobody has asked for it for seven days. Files of older posts that nobody has fetched yet are open to it at any time; for a new post one has to be quicker than its first reader.
  1. `curl -o /dev/null "http://localhost:31140/media/<draft>/640.webp?response-content-encoding=gzip"` right after the post exists (or `hands/repro-edge.sh <address>`).
  2. Open the post as Ana: a blurred preview that never gets sharp, and no word about it. Chrome: `net::ERR_CONTENT_DECODING_FAILED`. The plain address now answers `content-encoding: gzip`, `X-Cache-Status: HIT`.

  Seen in Chrome 3 of 3 with `response-content-encoding=gzip` and 3 of 3 with `response-content-type=text/html`; the same photo left alone, 3 of 3 fine. A video whose `master.m3u8` was asked for so: "The video can't be loaded right now", 1 of 1. `partNumber=1` leaves a 206 in the cache (the picture still shows).
  **Smallest fix (not tried):** send no query on, for example `set $args "";` before `proxy_pass`. What was already kept stays wrong until the edge's cache is emptied. Repeat: `node exploratory/ind-edge-query.ts`. Pictures: `hands/shots/edge-*.png`. The edge's log doesn't show the query.
- **M2. A post that isn't made, and its owner isn't told.** *Finish*, the last step, is asked once. If that one request meets an outage of a second, the upload stops for good, though all of the file is there; a part that fails is at least sent again for 13 s. My drafts says so, with *Try again*; no other screen does. Ben presses Post, goes back to his feed, and believes that it is posted.
  After 24 h without a sign of life the draft is discarded, and it is gone. Only a network that the *browser* notices as gone makes it go on by itself (2 of 2).
  1. As Ben, post a photo and go to the feed at once. 2. `docker kill` and `docker start` post-service as *finish* arrives. 3. 20 s later, with post-service long back: the draft is `uploading`, no post, and nothing on the feed says so.

  Seen 12 of 12 times, in two rounds of six: post-service killed and started at once (4, 5), one 503 `busy` (1, 2) and one missing answer (3), both put in by the test between the page and the gateway; and the upload door away for 30 s (6). *Try again* made the post every time it was pressed (10 of 10). Traces of the two real ones in the second round: `b002b55f386496057f4e26efec829070` (09:55:49) and `8903cb5890d22f0a417cd6ef7566c8e0` (09:56:13), draft `157dca34-1674-8255-82ef-9a4c99414788`: `POST …/finish` -> 502, and no second one.
  **Cause (read):** `sendAndFinish` in `ui/src/logic/uploadJob.ts:130` tries again only for `parts-missing`, `online()` in `ui/src/app/uploading.ts:90` only after the browser's own event, and `NotPostedElsewhere` (`ui/src/screens/NewPost.tsx`) knows failed announcements, not stopped uploads. *Finish* may be repeated as often as one likes (`contracts/drafts.md`).
  Repeat: `node exploratory/ind-finish.ts`. Pictures: `hands/shots/finish-*-feed.png`, `finish-*-drafts.png`.
- **M3. Somebody Ana follows is hidden from her, and the page says "You've seen it all."** Ana unfollows Dan in one window and follows him again in another (or on her phone). The first window leaves his posts out until it is loaded again or People or his profile is opened: none of his posts, no "new post" when he posts, and at the end "You've seen it all." with 119 posts of 173.
  Seen 3 of 3, looked at 20 s and about 35 s after the follow. The page had the same `revision` as the API, so it had loaded the whole feed, with Dan in it, and hid him. `contracts/feeds.md` says "until it is loaded again or they are followed again".
  **Cause (read):** `hidden` in `ui/src/logic/circle.ts` is only cleared by an answer about people, and the feed asks for none. Repeat: `node exploratory/ind-two-tabs.ts`. Picture: `hands/shots/two-tabs-first.png`.

**Minor**

- **m1. "Posted" and "Halfstop didn't answer. Nothing is lost, try again." on the same draft,** with a full progress bar, when only the answer to *finish* was lost. It stays until *Try again* is pressed. 1 of 1. `hands/shots/4-finish-lost.png`.
- **m2. An open feed doesn't say that posts may be missing.** With follow-service away, a page that was opened before says nothing (looked at after 12 s), though new posts of popular accounts can't be found then; one that is opened during it does (J6). With post-service away it says nothing either, where `contracts/README.md`, "When something is down", promises "Your feed isn't answering". 1 of 1 each.
- **m3. An unfinished upload can vanish from My drafts and still count.** The list is the newest 100 drafts of any kind, filtered afterwards (`DraftTable.newestOf`), the limit of ten counts all. After about 100 later posts Ben's upload from 09:18 wasn't listed (`GET /api/drafts`, trace `7542e59a1b8fa2938b068b7a441db385`), while `GET /api/drafts/0dc1bbd7-e812-844c-b012-fe565d40593d` still said
  `uploading`. Only for people who post very much. *(Corrected in run 2: nobody could be shut out by it.)*
- **m4. The limit of ten unfinished uploads doesn't hold for announcements at the same moment:** 14 of 14 got a 201 (once). `contracts/drafts.md` says that two may make 11; it is any number. Only through the API.
- **m5. With the gateway away,** a draft that is being made says "Uploaded. We'll go on as soon as processing is back." Processing was there, and went on. 2 of 2.
- **m6. The still of an HDR video isn't converted.** A clip marked as HLG/BT.2020, as iPhones make them, keeps its marks as a video, so a browser can show it right. Its stills are written without either, so they will look paler than the video (reckoned from the files' marks; a synthetic clip, not an iPhone's, and the colours weren't measured).
- **m7. Small things:** a refused file without a caption is "No caption" in My drafts, without its name, so with several one can't tell which. "Behind the scenes" on My drafts lists the same two lines for every draft, without saying whose they are. "1 followers".

### What was tried and held

| | |
|---|---|
| A post twice, or never (`ind-upload.ts`) | Post pressed five times at once; the answer to the announcement or to *finish* lost; no network for 20 s before *finish* and for 25 s in the middle of 8 parts; reload, then the same file in two tabs at once; going back while announcing; another person chosen in the middle; discarded in another tab: one post each, or none where it was discarded |
| Discard against *finish* (`ind-api.ts`, `ind-discard.ts`) | 54 races: one of the two won, never both (*finish* 38, discard 16) |
| A wrong feed (`ind-feed.ts`) | ten quick follows and unfollows in two tabs; to the end of 186 posts while three people post; a video and five photos finishing together; The Gallery followed and unfollowed three times: the page is what the API says. Back from a post: the same place |
| Files (`ind-files.ts`) | 42: an iPhone's kind of MOV (turned, with its place, H.264 and HEVC), portrait, no sound, 90.4 and 91 s, 120 and 1 pictures a second, one picture, WebM, 4K, sound only, cut off; 1 pixel, panorama, strip, 16 bit, palette, transparent, animated, HEIC, a camera's thumbnail, two pictures in one file, a motion photo, EXIF in PNG and WebP. Each posted or refused as `contracts/media.md` says. All published files were searched for the place and the camera: nothing |
| Somebody else's things (`ind-api.ts`, `access.ts`) | forged headers, others' drafts, 13 odd addresses at the edge and 12 at the door, an upload address for another part, draft, time, size or method, and after *finish*: refused |
| 13 parts killed once each for 12 s or more (`ind-outage.ts`) | with a film being made, a feed open and Post pressed at that moment: each film and photo became one post and reached the open feed. Where the announcement itself had failed, after one press, as the page says. Pages recovered by themselves |
| Screens (`ind-look.ts`, `ind-drawer.ts`) | nine screens on a phone and a desktop, light and dark, at 200 % and 320 wide: nothing too wide, no contrast below 4.5 (3 for large text). A photo posted by keyboard only. HTML, Arabic, emoji and 1,992 characters in a caption come back as written. With less motion no video starts. What the drawer says about copies, parts and pieces is what the rows and the edge's log say |
| The given scripts | `access`, `photos`, `same-moment`, `hidden-tab`, `again`, `copies`: nothing wrong. `accounts`, last: 302 posts for 302 posted drafts, every feed right, nothing left in the queues. Its one complaint is about three uploads that my own scripts had left open |

**Not tried:** an upload address after an hour (only one made longer, which is refused); `down` and `up` in the middle (it would have taken the traces along); load; Safari, Firefox and real phones; a real iPhone's file.

### For the observer

Look at 09:55 to 10:06 (the second round: `second/`, with its own logs and stats) UTC. Jaeger keeps 5,000 traces, which was less than the last 20 minutes here, so the traces of the first round are gone; its logs and trace ids are in the report folder (`journeys-*/results.json`). Containers were killed on purpose in `hands/outage-*.txt`, `finish.txt` and J6, J7. About twenty published files in the edge's cache are broken on purpose (M1): posts with "edge, round" in their
caption, and some `.jpg` of Cleo's, Dan's and The Gallery's. Two open uploads of Ben's are left: `0dc1bbd7-e812-844c-b012-fe565d40593d` (m3) and `b4ca16e3-030c-8773-94c0-bd9daebff073` (`ind-finish.ts`, second round).
