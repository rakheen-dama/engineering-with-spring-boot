# Acceptance: Fellmark (strava)

**Shared setup:** `run.sh up` with compose's local values (archiving runs every minute, not nightly), and `GET /api/companions` says `seeded: true`. Ada and Ben are friends; Cleo is a stranger to both. Each athlete has a browser context of their own, opened online
once before a journey. The test feeds the browser a position every 2 s along a course at 8 m/s, and **presses every button 0.5 to 0.9 s after a position**. At start, pause, resume and finish the athlete stands still: the position before the button and the one after it are the same place (a browser may report the current place once more when it is asked to watch). "Lost" and "saved" compare the server's points
(`GET …/route`) with those fed while recording. "Within N s" runs from the step's action. Activities made through the API have ids and times of their own (`contracts/recording.md`).

**J1. A ride with a pause.**
1. As Ada, choose ride, start, ride 40 s, pause for 20 s while moving 500 m, go on for 20 s, finish.
   - Moving time is 60 s (±2 s), elapsed 80 s (±2 s).
   - The distance is within 1% of the fed course's two ridden parts together; the 500 m aren't in it.
2. Open the feed as Ben, then the activity's address as Cleo.
   - Within 10 s Ben sees it, with the same distance and times. Cleo gets 404.
   - Within 15 s Ada's all-time metres (RIDE, world and GB) have risen by exactly that distance.

**J2. No signal, and the phone dies.**
1. As Ada, start, ride 20 s, go offline, ride 40 s, kill the tab, and open the page again, still offline.
   - The page opens and the ride is there, still recording. Every fed position is there, except at most the last 5, and none that is missing is older than 10 s before the kill.
2. Ride 20 s more and finish.
   - "On this phone, waiting for signal."
3. Go online.
   - Within 10 s it is saved. The server has exactly the points the phone had, and the journal in IndexedDB is empty.

**J3. The answer gets lost.**
1. Record a ride of 10 s as Ada and lose the answer to the first try of every request that saves it, after the server has handled it.
   - Within 15 s it is saved: one activity, counted once on the board.
2. Through the API, send 2,500 points in chunks of 1,000, 1,000 and 500, leaving out the second, then complete.
   - 409 `points-missing` with `missingFrom: 1000`. Nothing is in the feed.
3. Send the missing chunk and complete twice.
   - 200 both times; one activity with 2,500 points, the same version both times.

**J4. Following live.**
1. Ada starts a ride that she shares; Ben opens "follow" within 5 s and watches for 60 s.
   - The marker moves within 15 s of Ben's opening, and from then on it never stands still for more than 1 s.
   - No point came twice: every `seq` is in exactly one of Ben's poll answers.
2. Cut Ada's network for 30 s.
   - Ben reads "no signal since …" within 15 s of the cut. The marker moves again within 15 s of the network's return, and the points of the hole arrive.
3. Ada withdraws the friendship.
   - Within 5 s Ben's polls answer 404. Cleo's have answered 404 all along.

**J5. live-service, then Redis, dies.** Triggered from outside. Ada and Ben are friends again; before it starts, Ada and Dunja are not (withdrawn in this journey's setup).
1. Ada rides and shares, Ben follows. Kill live-service, and 20 s later finish the ride.
   - Within 10 s of the kill Ada reads "Friends can't see you right now". The recording goes on.
   - Within 10 s of finishing it is saved with no point lost.
2. Start live-service, and once it is ready kill Redis.
   - The feed works, and another ride can be saved. The leaderboards say that they aren't available (503), within 10 s.
3. Start Redis, which is empty.
   - Until a board is whole it answers 503. From the first 200 on, and at the latest 30 s after the start, every board (both types; world, GB, NO, ZA, KE; all four windows) equals the sums in Postgres.
   - Within 30 s Ben can follow a ride that Ada starts now. Dunja still can't.

**J6. Kafka is away; corrections.** Triggered from outside.
1. Kill Kafka and save a run as Ada.
   - It is saved as fast as usual (within 10 s of finishing) and in Ben's feed. After 10 s the board still doesn't have it.
2. Start Kafka.
   - Within 60 s the board has it, counted exactly once.
3. Change it to a ride, then, once the boards are right, delete it.
   - Each time all boards (both types, all four windows, world and GB) are right within 15 s.

**J7. The phone from the drawer.** Triggered from outside.
1. Through the API, save a ride of Ada's dated five months ago.
   - Within 2 minutes its route is in object storage and its month's partition is gone from Postgres. The page shows the same points as were sent, and says that they come from the archive.
2. Kill storage and open the activity again.
   - Within 10 s: figures and outline, and "The full route can't be loaded right now". A new ride still saves within 10 s.
3. Start storage.
   - Within 30 s the full route is back, without a reload.

**J8. Not yours, not possible.**
1. As Ben: save, correct and delete under Ada's path; then read the feed with a forged `X-Athlete-Id: ada`; then save a ride of his own under an id that Ada has used.
   - 403 `not-yours` three times, and Ada's activity is unchanged. Ben's own feed. Two separate activities.
2. Through the API as Ada, each with an id of its own: a ride dated tomorrow, one whose points are from the year 1, one with points out of order, and one whose points are a body of 2 MB.
   - 400, 400, 400, 413 for the points. Completing the first is 400 as well. No row of them in `activities` or `upload_chunks`.
3. Set the browser's clock to tomorrow, record 10 s and finish; then set it right again and wait 15 s.
   - The phone shows the server's reason and sends nothing more for this ride. The copy is still in the journal, also after a reload, and can be saved as a file. A new ride saves as usual.

**QA also explores:** Postgres down, `down` and `up` in the middle of a ride, two copies of activity-, live- and leaderboard-service, two tabs recording.

## How the limits add up

| Limit | Made of | Sum |
|---|---|---:|
| J1.2, 10 s | the first try right after finishing (under 1 s); the feed is read when Ben opens it | 2 s |
| J1.2 and J6.3, 15 s | relay 200 ms, the event, the merged board 5 s old, the page's next look 10 s (QA reads the API: 0 s) | 6 s |
| J2.1, 10 s / 5 positions | the journal is written with the first position that comes 8 s or more after the last write, so at most 10 s after it; the first position that can be missing comes 1.1 to 2 s after that write | 9 s |
| J2.3 and J5.1, 10 s | the `online` event, or the next try at 5 s; two requests | 6 s |
| J3.1, 15 s | two requests, each lost once: a pause of up to 500 ms, if the loss shows at once. If the test never answers instead of breaking the connection, 15 s each: **so it must break it** | 3 s |
| J4.1, 15 s to move | the first position 2 s, drawn 10 s later, the page's first poll 2 s (while that runs) | 12 s |
| J4.1, 1 s still | 2 s to the next position, the update, 2 s to the next poll: 5 s of the 10 s delay | 5 s left |
| J4.2, 15 s to "no signal" | silent for 10 s, then the next poll 2 s | 12 s |
| J4.2, 15 s to move again | the next position 2 s (or 5 s without one), the poll 2 s; the marker then runs between both sides of the hole | 5 s |
| J4.3, 5 s | relay 200 ms, the event, the next poll 2 s | 3 s |
| J5.1, 10 s to the notice | the next update 2 s, given up after 2 s (2 s to connect at the gateway) | 4 s |
| J5.3, 30 s | Redis starts 2 s, reconnecting at most 1 s, the check 2 s, waiting for running events 10 s at worst, the rebuild 2 s, the merged board 5 s (it is made anew) | 22 s |
| J6.2, 60 s | Kafka starts in about 10 s, a consumer's session 10 s, the producer's next try 5 s | 25 s |
| J7.1, 2 min | the next minute, then one round over four shards | 70 s |
| J7.2, 10 s | storage's 4 s | 5 s |
| J7.3, 30 s | storage starts in about 5 s, the page asks every 5 s, up to 4 s per answer | 14 s |
