# QA for Halfstop (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md). They need the app, **Google Chrome** (Playwright's own Chromium has no video codecs), and `ffmpeg`, `ffprobe` and `docker` on the PATH. The checks without the app also need `cwebp`, and the HEIC photo is made by macOS' `sips`.

```bash
npm ci && PLAYWRIGHT_SKIP_BROWSER_GC=1 npx playwright install ffmpeg      # once; for the videos of the runs. Without the variable it deletes other projects' browsers
../run.sh up
npx playwright test                              # J0 to J8, one after the other
npx playwright test /j4-                         # one
```

- **On a quiet machine,** under `caffeinate -is`: some limits leave a second or two (ACCEPTANCE.md, "How the limits add up"). An error that contains `setup:` is the machine's or the test's fault, not the app's, and what each limit really took is printed.
- **One at a time, no retries.** They share the app, and J6 and J7 stop and kill parts of it.
- Reports, with a video and a last picture of every person's screen, are in `reports/<date>-local/` (`QA_RUN` names another one). Traces of failed runs hold addresses of the upload door, which are permissions for an hour.
- J0 isn't of ACCEPTANCE.md: the page and the API are there.

## Before and after each journey

**Before the first:** the samples that `run.sh up` makes in the background are over (`../build/samples.log`, if it is from this start); they would hold the one slot for photos. **Before each:** every container runs and is healthy; the readers' feeds are opened once; the follows among the five are exactly the journey's; The Gallery has its 60 seeded followers and those of the five, and is popular; each reader's feed shows all of that
(every change adds one to its `revision`). **Afterwards,** passed or not: the browsers are closed, what was stopped is started, uploads that broke off are discarded, and nothing is in progress. And **no container ended by itself**: compose brings a crashed one
back, so `RestartCount` and `StartedAt` are compared. What a journey kills must end with 137.

**The follows among the five stay as the last journey set them:** whatever somebody had set up by hand is gone. **Posts stay,** because Halfstop can't take one down: about 90 for a full run. Each has the journey, the run and "QA" in its caption, so that no run takes another's for its own. `../run.sh reset` removes them, with everything else. If a run was ended from outside:
`docker start showcase-instagram-<service>-1`.

## The parts

| File | What |
|---|---|
| `support/screen.ts` | **everything the journeys know about the pages**: the contracts' test ids, and what is `ASSUMED` where those leave something open |
| `support/fixtures.ts`, `follows.ts`, `people.ts` | `journey`: the shared setup, a browser context for each person, stopping, killing, starting, the end |
| `support/watching.ts` | what a feed showed **at every moment**, written down by the page itself; whether a video plays, and plays to its end |
| `support/traffic.ts` | what a page asked the network for, by Chrome's own account: bytes sent, files fetched, the edge's `X-Cache-Status` |
| `support/cable.ts` | the cable between one browser and the upload door, which J3 cuts |
| `support/door.ts` | the upload door's own log, between two marks |
| `support/files.ts`, `exif.ts` | the test files, made once and kept in `files/` (git-ignored, about 200 MB; `checks/` keep what the fake makes of them in `files/fake/`); EXIF, GPS and XMP data: written into the photos, and looked for in what is published |
| `support/rows.ts`, `storage.ts`, `infra.ts` | rows of DynamoDB with each service's key; files in storage; docker |
| `support/posting.ts`, `api.ts`, `raw.ts` | posting through the API, the whole feed, the API as one person |
| `support/console.ts` | errors in the browsers' consoles, for the report; the one that Playwright's trace recorder causes itself is left out |
| `support/wait.ts`, `ready.ts`, `samples.ts`, `env.ts`, `chrome.ts` | deadlines; is everything there; addresses |
| `support/capture.sh` | every container's log and memory, for the observer: `APP_ID=instagram support/capture.sh start\|stop <report-dir>` |

## How a criterion is read, and kept from being met by accident

| Criterion | |
|---|---|
| through the API | one `partial` answer is allowed whenever a neighbour was slow for a moment (`contracts/feeds.md`): all pages are asked for again, and only if it lasts for 5 s the journey fails. How often that happened is printed, and in the report |
| "N new posts" | pressed once, as soon as it shows; the post counts once it is on the page, and how long that took from the press is printed. A second press makes the page ask all over again |
| everywhere | "Your feed has changed" is pressed like "N new posts": somebody who has scrolled down gets it after a follow or an unfollow, and until it is pressed the page speaks of no new posts (`contracts/feeds.md`) |
| a post on the page | always inside `feed`: a profile's grid has `post-<post>` too |
| J1.1 upright | on the screen: the colours of the picture's four corners, where the picture is inside its box |
| J1.1 bytes only to the upload address | every request of Ben's page and of its workers, and every message over a socket, with its size: the parts are all of the file, and nothing else has more than 2,000 bytes. A worker that several pages share can't be listened to, so there must be none |
| J1.1 no EXIF or GPS data | every file storage has under `media/<draft>/`, named by the API or not, and one too many is a failure. XMP too, which can hold a place. The same look finds all three in the file that was posted. Done last, because looking at a file puts it into the edge's cache |
| J1.2 | each look is a new context with an empty cache. That the edge can also say `MISS` shows at the JPEGs, which no browser asked for |
| J2.1 in nobody's feed | looked for twice a second in all five feeds and on Ana's page; a look counts if the draft still says `processing` **after** it. The playlist is asked for as long as pieces are to be made: it is stored a moment before the post exists. Once it is posted, the same looks find all three |
| J2.1 scrolls past | four older posts of Ben's are made first, or the page would end there |
| J3.1 four parts | the cable lets four parts through and only half of any other; the door has logged one that broke off before the browser opens again. That is a new one with an empty profile |
| J3.2 still one post | looked at for 20 s: a second run would begin with storage's event, which took between 0.3 and 5.5 s |
| J4.2 while Ben posts | she stops after the first page until the new post is in her feed, then goes on. What the API says is compared with the rows of `posts`, too |
| J4.3 at once | what the page showed at every moment from 1 s after the answer on, until she follows him again. "Never appears later" ends there, because all 31 must be back then |
| J4.3 also when she scrolls on | she has only her first page when she unfollows, and at least one later page must still have had posts of Dan's, which hers hid |
| J4.3 his new post isn't there | Ben posts right after him, and his comes |
| J4, also the rows | a page that the stored feed doesn't fill is built from whom she follows now, and is right whatever is stored (`contracts/feeds.md`). So the rows of `feed-entries` are looked at, too, and her feed has over 40 posts |
| J5.1 in its place | the three also follow Dan, who posts before and after. His post has three rows in `feed-entries` by the same look, and the worker has dealt with The Gallery's |
| J6.1 `partial` | which popular accounts somebody follows is kept for 5 s (`contracts/feeds.md`), and so long a feed is rightly whole: the API is asked until it says `partial`, at most 10 s after the stop, and **every** answer on the way must come within 1 s with the stored posts. Then Ana opens the page |
| J6.2 whole | the new photo, and below it every post that was there before, in order: on the page to its end, and through the API |
| J7.1 killed in the middle | `steps` right before the kill, and the pieces in storage right after it |
| J7.1 to its end | in real time, in one go, with at least 90 % of its 1,500 pictures |
| J7.2 exactly once | looked at for 32 s more: a message that was handled but not deleted comes back after 30 s |
| J8.1 | each file is watched from the press of its own button. The same looks at the table, storage and the edge find the good photo |

**Not made by ffmpeg:** the photo of 20,000 × 20,000 pixels. ffmpeg refuses to write or read one ("Picture size 20000x20000 is invalid"), so `files.ts` writes the PNG itself.

## Can they fail?

- `npm run checks`: the support code by itself, with what is right and what isn't. Seconds.
- `npm run checks:journeys`: the journeys and the scripts below against `checks/fake/`, a small Halfstop after the contracts with stand-ins for `docker` and DynamoDB. Whole, all pass; with one thing broken (the video below the photos, a GPS block left in, a part sent
  twice, entries for a popular account, …: the list is in `checks/journeys.ts`) the journey about it must fail, for that reason, and leave nothing stopped. It says nothing about the app. About 25 minutes, two at a time (`QA_AT_ONCE`).
- `npm run checks:ui`: the whole journeys with the real page (`../ui/dist`, built before) on the fake's API: do the names of both fit? About 6 minutes.

## Not journeys

On the running app, nothing beside them. Each ends with 1 if something was wrong; if the app isn't there or isn't whole they refuse, with 2.

| | |
|---|---|
| `node exploratory/away.ts [stores]` | DynamoDB, SQS, each Redis server, storage and Temporal, one after the other: what people are told and how soon, what goes on, what is still there afterwards |
| `node exploratory/kills.ts [services]` | every other container killed once, while photos are on their way and somebody says *finish* |
| `node exploratory/accounts.ts` | last, after the others: no draft stuck, each post once, each reader has every post of those they follow and nobody else's, nothing left in the queues, in Temporal or among the work files. Not run against the fake; tried on the real app by taking one row out of `feed-entries` |
| `node exploratory/down-up.ts` | `run.sh down` and `up` in the middle of a video |
| `node exploratory/copies.ts [posts=10]` | two copies of post-, follow- and feed-service; each copy is killed once while posts are on their way |
| `node exploratory/again.ts [times=5]` | unfollowing and following again within a second, and while feed-worker is down; then the second looks, two minutes later |
| `node exploratory/access.ts` | a forged `X-User-Id`, somebody else's draft, inner addresses, originals, the door without a signature |
| `node exploratory/photos.ts` | the eight orientations, HEIC; also that no published file has a comment or a colour profile (`contracts/media.md`) |
| `node exploratory/same-moment.ts [rounds=3]` | ten equal announcements at once, then ten times *finish* |
| `node exploratory/screens.ts` | takes the pictures for `../README.md`, best on a fresh system with the samples |
| `node exploratory/hidden-tab.ts [seconds=20]` | a feed page in a hidden tab of a real Chrome (`CHROME`) |
| `node load/feed-pages.ts [readers=1,5,20,40] [seconds=15]` | readers who scroll as fast as they are answered, and a table: pages a second, p50, p95, p99. Every page is checked. PLAN.md asks for 500 ms a page |
