# Acceptance: Halfstop (instagram)

**Shared setup:** `run.sh up` with compose's local values: popular from 50 followers, photos to 8 MB, videos to 200 MB and 90 s. Everybody is ready in `/api/system/health`, and `the-gallery` has its 60 seeded followers and is `popular`. The people are Ana, Ben, Cleo and Dan, each in a browser context of their own, and The Gallery, who
posts through the API. Each journey first sets the follows it needs and no others among the five (through the API), and opens the readers' feeds once, so that they are active. Test files are made by ffmpeg in `qa/support`, different for each journey. "Within N s" runs from the step's action. "In somebody's feed" means the feed page that
is open: as soon as "N new posts" shows, the test presses it, and that time counts. "Through the API" means `GET /api/feed`, all pages. The browser is **Google Chrome**, which has the video codecs.

**J1. A photo reaches a follower.** Ana follows Ben, and has her feed open.
1. Ben posts a photo of 4000 × 3000 pixels as stored, with GPS data and a rotation flag that turns it by a quarter.
   - Within 15 s it tops Ana's feed, upright (taller than wide, the right corner at the top left), with its caption.
   - The page sent the file's bytes to the upload address only.
   - No published file (every width, WebP and JPEG) contains EXIF or GPS data.
2. Ana opens it in a window 390 wide, then, in a new context, in one 1,280 wide, both with one pixel per CSS pixel.
   - The phone fetches a smaller file than the desktop.
   - Then Cleo looks at it at the same width: her copy comes from the edge's cache (`X-Cache-Status: HIT`).

**J2. A slow video doesn't get lost.** Ana follows Ben and Cleo, and has her feed open.
1. Ben posts a video of 60 s. While it is processing, Cleo posts two photos and Ana scrolls past them.
   - The video is in nobody's feed. Its draft's id, as a post's address, answers 404, and so does its playlist at the edge.
2. Processing finishes (Ben's draft says `posted`).
   - Within 15 s it is in Ana's feed ABOVE Cleo's two photos, exactly once, and it plays.

**J3. An upload breaks off.**
1. As Ben, post a video file of 40 MB (8 parts). When four parts have arrived, cut the connection and close the browser. Open it again and choose the same file under My drafts.
   - Only parts 5 to 8 are sent. One post results.
2. Send *finish* for that draft twice more through the API.
   - 202 both times, with the same `postId`. Still one post of Ben's with this caption.

**J4. Following, scrolling and unfollowing.** Dan has 30 posts of this journey. Ana follows Ben, not Dan.
1. Ana follows Dan on his profile, and goes back to her feed.
   - Within 10 s all 30 are in her feed, newest first, between Ben's where their times put them.
2. She scrolls to the end while Ben posts.
   - No post is repeated or missing: what she has seen, with the new one left out, is what the API says.
3. Ana unfollows Dan.
   - His posts leave her page at once (within 1 s of the answer), also when she scrolls on. Within 10 s the feed through the API has none.
   - Dan posts again. 15 s after that post exists it is in neither, and never appears later in the journey.
   - She follows him again: within 10 s his posts are back, all 31.

**J5. A popular account.** Ana, Ben and Cleo follow The Gallery, and have their feeds open.
1. The Gallery posts a photo.
   - No row in `feed-entries` has this post. Ana, Ben and Cleo each have it within 20 s, in the place its time gives it among the others.

**J6. follow-service is stopped.** Triggered from outside. Ana follows Ben, and her stored feed has at least 20 posts.
1. Stop follow-service. Ana opens her feed.
   - The API answers within 1 s, with the stored posts and `partial`. The page shows them and says that some posts are missing.
   - Posting still works: a photo of Ben's gets `posted`.
2. Start it again.
   - Within 30 s the feed is whole: the notice is gone, and Ben's photo from meanwhile is on top.

**J7. Crashes.** Triggered from outside, with SIGKILL. Ana and Cleo follow Ben.
1. Kill processing-service while a 60 s video of Ben's is being made (at least 5 and at most 30 of its 45 pieces are done), then start it.
   - Within 3 minutes of the start there is one post, and it plays to its end.
2. Kill feed-worker. Ben posts a photo. When it is `posted`, start feed-worker.
   - Within 60 s of the start Ana and Cleo each have it exactly once: one row in `feed-entries`, one post on the page.

**J8. Files that aren't what they claim.**
1. As Ben, post a text file named `.jpg`, a photo of 20,000 × 20,000 pixels (well under 8 MB) and a video of 3 minutes (well under 200 MB).
   - Within 60 s each is refused, with the reason that fits it in plain words (not a photo we can read; too large; too long). None becomes a post, and nothing of them is published.
   - A good photo, sent right after them, is posted within 30 s.

**QA also explores:** DynamoDB, SQS, each Redis server, storage and Temporal down, one at a time; `down` and `up` in the middle of a video; two copies of post-, follow- and feed-service; unfollowing and following again within a second, and while feed-worker is down; a forged `X-User-Id`; a HEIC photo; a photo in each of the eight
orientations; ten equal announcements at once; a feed page in a hidden tab.

## How the limits add up

From the settings in `contracts/`. **A photo's way** to `posted`, 9.9 s: announcing, one or two parts, the reports and *finish* 1 s; storage's event 5.5 s (measured for youtube, 4.9 to 5.5 s, four times); the run's start and its question 0.3 s; fetching and checking 0.4 s; making six files and the preview, storing them 2.5 s **[estimate]**;
*ready* 0.2 s. **From there to a feed,** 0.5 s: the relay looks every 0.1 s, the queue, the follower's entries. **The page's look,** 3.7 s: it asks every 3 s, answers 0.2 s; pressing the notice and loading 0.5 s. **A service's start,** 8 s **[estimate]**; uber's took 4 to 5 s.

| Limit | Made of | Sum |
|---|---|---:|
| J1.1, 15 s | a photo's way 9.9 s, to the feed 0.5 s, the page's look 3.7 s | 14.1 s |
| J1.2, the phone's file | 390 CSS pixels want 640, the desktop's column of 680 wants 1080. With a column of 640 or less both would fetch the same | – |
| J2.1, two photos in the meantime | the video: 5.5 s for the event, then about 40 s of ffmpeg in one slot (youtube: 13.3 s in three) **[estimate]**. Cleo's two photos at once: 9.9 s and 2.5 s for the second, to Ana's page 4.2 s | 16.6 s of about 45 s |
| J2.2, 15 s | to the feed 0.5 s, the page's look 3.7 s | 4.2 s |
| J4.1, 10 s | the follow 0.1 s, the relay 0.1 s, the queue's delay 2 s, filling up 0.5 s, the page's look (`revision`) 3.7 s | 6.4 s |
| J4.3, at once | the page hides the author itself | 0.1 s |
| J4.3, through the API, 10 s | the unfollow 0.1 s, the relay 0.1 s, the delay 2 s, clearing out 0.5 s | 2.7 s |
| J4.3, 15 s | Dan's post is sent out 0.5 s after it exists, to those who follow him then | 14.5 s left |
| J4.3, back in 10 s | as J4.1 | 6.4 s |
| J5.1, 20 s | a photo's way 9.9 s, the kept top of a popular account 3 s, the page's look 3.7 s. No fan-out | 16.6 s |
| J6.1, 1 s | a stopped container's name isn't found, or 0.2 s to connect and 0.3 s to read; the rows 0.1 s, the posts 0.1 s, the way 0.1 s. No second question to follow-service | 0.8 s |
| J6.2, 30 s | the start 8 s, a name that wasn't found is forgotten after 1 s. **The fan-out of Ben's photo** was tried just before: hidden 10 s, and it comes 0.5 s late; written 0.3 s. The page's look 3.7 s | 23.5 s |
| J6.2, if follow-service was away for a short time only | the message waits 2, 4 or 8 s, not 10 | 21.5 s at most |
| J7.1, 3 min | the start 8 s; the dead worker's task is missed after 10 s, and Temporal may wait 10 s for the worker it knew; all pieces again at worst 40 s, the sound, stills and playlists 5 s, *ready* 0.2 s | 73 s |
| J7.2, 60 s | the start 8 s, the message at once, written 0.3 s, the page's look 3.7 s | 12 s |
| J7.2, if the killed worker's last poll swallowed the message | it is hidden for 30 s from then. It can't be, unless the photo took under 5 s: the poll had ended by then | 34 s |
| J8.1, 60 s | the event 5.5 s, sending 1 s. The video's check waits for one slot and up to 4 tasks of a video before it, 2 s each; the check 1 s, removing and telling 0.5 s, the drafts' page asks every 2 s. The photo: one after the other, under 1 s each | 18 s |
| J8.1, 30 s | a photo's way 9.9 s, behind two bad ones 2 s, the drafts' page 2 s | 13.9 s |
| a message is tried for hours | 2 + 4 + 8 + 997 × 10 s | 2 h 46 min |
| a lost event costs | unchanged for 60 s, asked every 30 s | 90 s |
| a post after post-service was killed | the shard's lease 10 s | 10 s later, once |
