# Acceptance: Dueslip (top-k)

**Shared setup:** `run.sh up` with compose's local values on a fresh stack (`reset`), and `GET /api/demo/desks` says `ready: true` (the stand-in's first loans are in). The journeys run in order. The desks lend nothing unless a step starts them. Each journey lends its **own new titles** (`qa-<run>-…`, shown as "not in the
catalogue"), at least 20 loans each (J3's have 12 or 13), with a valid pass; J2 to J8 use at most 60 titles in all. A request answered 502 or 503 is sent again with its key until it gets 202.

- **The truth** is the test's own list of every loan it sent, counted per window by code in `qa/support` that shares nothing with the product.
- **Counted** means the first snapshot whose `countedUpTo` is later than the last 202's `acceptedAt`. Figures are compared **once, with that snapshot**, not retried until they fit.
- **Exact** means: in all four windows, the board's 1,000 titles hold each of the journey's titles with exactly the truth's count, in the truth's order.

"Within N s" runs from the step's action. Don't start a journey in the 5 minutes before midnight in the network's time zone.

**J1. A burst over four shards reads like one list.**
1. Check that *last 60 minutes* is empty. Hand in 20,000 loans of 2,000 titles in 1,000 requests of 20, over 50 connections, popular titles far more often, lent at times spread over the last 50 minutes.
   - Counted within 30 s of the last 202.
   - *Last 60 minutes* equals the truth's first 1,000: the same titles, in the same order, with the same counts, many of them equal at the cut. *Today*, *this month* and *ever* are right for each of these titles that they list.
2. Look into the four databases.
   - Each of the 2,000 titles is on exactly one shard, each shard holds at least 300 of them, and the first ten come from at least two shards. Nothing in the API's answer tells which.
3. Watch the open board during step 1.
   - Rows were never missing or blank, and a title kept its element as it moved. The revision never fell, `countedUpTo` never went back.

**J2. The van comes back.**
1. Hand in 60 loans of one title lent 3 hours ago, 40 of it lent yesterday at 15:20, and 5 lent now.
   - Within 15 s: *last 60 minutes* 5; *today*, *this month* and *ever* as the truth says.
   - The sheet of the hour 3 hours ago grew by exactly 60, yesterday's day sheet by exactly 40, "came in later" grew with them, and yesterday is `open until` a date 7 days after it.
2. Hand in a request with one loan 8 days old among 9 good ones; then one 5 minutes in the future; then one dated `0000-01-01T00:00:00Z`.
   - 422 `too-old`, 422 `clock-ahead`, 422 `too-old`. None of their loans counts.
   - A good request right afterwards is counted within 15 s: nothing is stuck.

**J3. The same request, again and again.**
1. Hand in 100 loans of 8 titles; when counted, send the request again. Then send it 10 times at the same moment.
   - 202 each time. When counted: still 100. *Counting room* shows more repeats.
2. Stop loan-counter, send the request twice more, start loan-counter.
   - Counted within 60 s of the start; still 100.
3. Send the same loans under a new key, then other loans under the old key.
   - Both count, as new requests.
4. Send it with another desk's pass and the same key; without a pass; with one letter of the pass changed.
   - Counts as that desk's own request; 401; 401.

**J4. The hour moves on.** No clock is touched: desks say when a loan was made, so the test hands in loans that are already old.
1. Within the first 15 s of a minute *m*: with L the first title's loans in the last 60 minutes, hand in A with L+300 loans lent in minute *m*−59, B with L+200 in *m*−58, C with L+100 now.
   - Within 15 s the board reads A, B, C, "since" minute *m*−59.
2. Wait for minute *m*+1.
   - Within 10 s of it A is off that board, B leads, "since" moved one minute. B's row is the same element as before.
3. Wait for minute *m*+2.
   - Within 10 s B is gone too and C leads. A, B and C have kept *today* and *ever* as the truth says.

**J5. Killed in the middle, on both sides of Kafka.** Triggered from outside.
1. Hand in 2,000 loans a second for 20 s. After 8 s, and with between 10% and 90% of them counted, kill loan-counter (SIGKILL).
   - Every request still gets its 202. The board keeps answering, and within 15 s says `stopped` with a time before the kill.
2. Once that was seen and the last request is in, start loan-counter.
   - Counted within 60 s of the start; until then never `live`. Then **exact**.
3. Hand in 2,000 loans a second for 20 s again. After 8 s kill loan-ingest, and start it at once.
   - Requests fail with 502 or 503 for a while; each ends in 202 under its own key.
   - Counted within 45 s of the last 202, then **exact**: what the dead process had half sent counts not at all or once.

**J6. A shard is gone, then all of them.** Triggered from outside.
1. While 500 loans a second come in, close database `loans_2` to new connections and end its sessions. Open it again after 30 s.
   - Every request gets its 202. Within 15 s the board says `stopped`. Its lists still hold the titles of all four shards: never a list with a quarter missing.
   - Without anyone touching loan-counter: counted within 60 s of reopening, then **exact**.
2. The same with Postgres killed for 40 s.
   - The same.

**J7. Kafka is gone; the desks remember.** Triggered from outside.
1. Start the stand-in's desks at 200 loans a second, with *lose the next answers* for 5 requests. After 10 s kill Kafka.
   - A request sent by the test gets 503 `not-recorded` within 5 s. The board still answers and says `stopped` within 15 s.
   - *The desks* shows requests waiting to be handed in.
2. Start Kafka after 30 s, and stop new lending.
   - Within 90 s no request is waiting. The test's own request, sent again with its key, gets 202 and counts once.
3. *Compare the books.*
   - *Ever*: all 600 titles compared, 0 differ. *Today* and *this month*: 0 of the listed ones differ.

**J8. The board never goes back in time.** Triggered from outside.
1. With the desks at 200 loans a second and a page open, kill top-titles; start it when the page says `offline`.
   - `offline` within 8 s, with the last figures and their time. Ready within 60 s of the start.
   - From its first answer on, read every 100 ms for 20 s, no revision is lower than the last one the page saw. The page is `live` again within 15 s of ready, without a reload.
2. Stop loan-counter, then kill Redis. Start Redis after 20 s.
   - Meanwhile the page says `offline`. Within 20 s of the start the last figures are back, with the same revision as before Redis died, sheets included, and the line says `stopped`.
3. Start loan-counter.
   - `live` within 60 s.

**QA also explores:** Postgres, Kafka, Redis and loan-counter frozen instead of killed; ten kills in a row; 100,000 loans at once; two instances of each service (not of the desks, which are a stand-in); `down` and `up` in the middle of a burst; the change of day; `incomplete` on board and sheets. A sheet turning `final` needs 7 days, and
the change to summer time a certain night: integration tests show those, with the clock handed to the service.

## How the limits add up

From the settings in `contracts/`. Three sums come back in most rows:
- **Counted, 5 s:** `countedUpTo` passes a 202. The question that is open when the 202 goes out may be too early: 1.25 s to the next one (every second, less 250 ms), 1 s until the flush that answers it, 2 s to the next publication, 0.5 s for four shards, Kafka and Redis *(estimate)*: 4.75 s.
- **On the page, + 2.5 s:** it asks every 2.2 s at most, and the answer.
- **`stopped`, 12.5 s:** 10 s after the last publication, and the page.

| Limit | Made of | Sum |
|---|---|---:|
| J1.1, 30 s | the measured 16,000 loans a second (the lesson's): 1.3 s for 20,000, counted 5 s. Handing in isn't in it; the 1,000 requests over 50 connections took 16 producers 1.5 to 5.2 s *(measured against Kafka alone)*, and 50 connections are under the gateway's 120 | 6.5 s |
| J1.1, empty before | the stand-in's first loans end 2 hours before its start | – |
| J1.1, the merge is cut | 2,000 titles at 1/rank: the first has about 2,450 loans, rank 1,000 has 2 or 3, so many tie there. Loans at most 50 minutes old stay for 9 minutes more | – |
| J1.2, 300 | 2,000 titles over 4 partitions by hash: 500 each, give or take 20 | 420 at worst |
| later journeys are listed | above a title with 20 loans: at most the 600 of the catalogue, 122 of J1's, 60 of J2 to J8: 782 of 1,000. Above J3's with 12: 600, 204 and 60. J2's 5 loans in the last hour beat J1's rank 490. **On a stack that isn't fresh a second run adds 180 more, and a third doesn't fit** | 864 of 1,000 |
| J2.1 and J2.2, 15 s | counted 5 s; a changed sheet goes with the same publication; the page 2.5 s | 7.5 s |
| J2.1, 7 days after | `openUntilDay`; in the week before the clocks go forward it is the 8th (`contracts/windows.md`) | – |
| J2.1, the truth | between midnight and 03:00 "3 hours ago" is yesterday; on the 1st yesterday is last month. The test's own rule has to know that | – |
| J3.1, ten at once | 10 of 16 producers | – |
| J3.2, 60 s | the start 5 s (3.8 to 5.1 s in other apps), joining the group 3 s, counted 5 s; a clean stop has left the group at once | 13 s |
| J4.1, 15 s | L is about 2,450: 3 L + 600 are 8,000 loans, 16 to 18 requests, 1 s; counted 5 s; the page 2.5 s. Begun by second 15, over by second 30 of a minute that is the last one *m*−59 is in | 8.5 s |
| J4.2 and J4.3, 10 s | the next publication 2 s, moving four shards and the way 1 s *(estimate)*, the page 2.5 s | 5.5 s |
| J5.1, 10 to 90% | killed at second 8 of 20: what came in up to second 5 or 6 is counted | 25 to 35% |
| J5.1, 15 s | `stopped`. The sending goes on for 12 s after the kill | 12.5 s |
| J5.2, 60 s | the start 5 s; the dead instance's partitions are free 10 s after the *kill*, which is over; joining 3 s; at most 30,000 loans 2 s; counted 5 s | 15 s |
| J5.3, 45 s | the successor ends the open transactions as it starts, 5 s after the kill; if none did, Kafka after 10 + 2 s. If all of it still lay ahead at the last 202: 12 s, 40,000 loans 2.5 s, counted 5 s | 19.5 s |
| J6.1 and J6.2, `stopped`, 15 s | as J5.1; a publication that waits 2 s for its shard isn't one | 12.5 s |
| J6.1, 60 s | the next try 1 s + 2 s, 20,000 loans (500 × 40 s) 1.3 s, counted 5 s | 9.5 s |
| J6.2, 60 s | recovery 5 s *(estimate)*, the name is looked up again after 1 s, then as J6.1 | 15.5 s |
| J7.1, 5 s | 2 s for producer and sending, 1 s for a send in progress, 1 s for commit or abort; the gateway waits 5 s. If the desks hold all 16 producers: after 1 s, and still `not-recorded` (`contracts/events.md`) | 4 s |
| J7.2, 90 s | Kafka 16 s *(measured: 13.8 to 16.1 s)*, open transactions 12 s at worst, producers open again 2 s, the desks' next try 10 s, 8,000 loans 2 s | 42 s |
| J7.3 | *ever* lists all 600: each has at least 145 opening loans, and at most 16 of J1's titles have as many | – |
| J8.1, 8 s | the page's next question 2.2 s; refused at once, or the gateway's 2 + 2 s; the page itself gives up after 5 s | 7.2 s |
| J8.1, 60 s | the start 5 s; Redis still has its marker | 5 s |
| J8.1, `live` in 15 s | reading the topic again 3 to 5 s *(estimate: 16 MB files, a minute each, about 7 MB a minute)*, the next publication 2 s, the page 2.5 s | 9.5 s |
| J8.2, 20 s | Redis 1 s, connected again 1 s, the missing marker noticed 1 s, reading the topic 5 s, writing 0.5 s, the page 2.5 s | 11 s |
| J8.3, 60 s | as J3.2, and the page | 15.5 s |
| a desk waits 10 s | the gateway answers after 8 s at the latest | 8 s |
| keys live 8 days | the last copy that is taken comes 7 days and 1 minute after the first | 7 d 1 min |
