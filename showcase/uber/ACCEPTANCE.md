# Acceptance: Kerbline (uber)

**Shared setup:** `run.sh up` with compose's local values, and `GET /api/city` says `ready: true`. Ada, Ben and Cas are riders, Dee, Eli and Finn drivers, Gwen the dispatcher; each has a browser context of their own.
Each journey takes place in its own area (`contracts/vectors/regions.json`, J1 to J8: 40 km apart, a search reaches 10 km), and the city's own drivers are sent home first, except in J8. Before each journey nobody has a ride under way, and the three drivers have pressed
"I'm back". Destinations are 3 to 8 km away. Distances are from the pickup, in a straight line. "On duty" means that the driver's page has sent a position and it was taken. "Matched" means the rider's screen shows it. "Within N s" runs from the step's action. "Asked" means
that the driver's screen shows the offer, or `offers` has it; where they differ, both must hold. Drivers who answer do so within 1 s.

**J1. A ride.**
1. Dee is on duty 400 m away. Ada gets a price and requests.
   - Dee sees the offer within 6 s.
2. Dee accepts.
   - Within 4 s Ada sees Dee's name, car and plate. The car on Ada's map moves towards the pickup as Dee drives.
3. Dee picks up and finishes.
   - Both see the same trip under Trips, at the price Ada was told. Ada requests again, and Dee is asked.

**J2. The double tap.** Dee is on duty.
1. As Ada, request, and lose the answer after the server has handled it. The app asks again by itself.
   - One ride in `rides`; one driver asked, once.
2. Through the API, send ten requests at once for one new fare of Ben's.
   - One 201 and nine 200, all with the same ride. One row in `rides`.
3. As Ada, whose ride goes on, get a second price in another tab and request.
   - 409 `ride-active`, and the tab shows the ride that is there. No second row.
4. Close Ada's page and open it again.
   - The ride is still there, without anything pressed.

**J3. Silence isn't a no.** On duty: Eli (100 m) stays silent, Dee (300 m) declines, Finn (500 m) accepts.
1. Ada requests.
   - They are asked in that order, and never two at once: no offer begins before the one before it was answered or had expired. Ada is matched within 30 s.
2. Less than 2 minutes after Eli's offer ran out, Ben requests from the same place.
   - Dee is asked. Eli isn't.
3. Ben cancels, Eli presses "I'm back", and Cas requests from the same place.
   - Eli is asked.

**J4. Too late, and not yours.** Dee is the only driver on duty.
1. Ada requests, and cancels while Dee has the offer.
   - It leaves Dee's screen within 4 s. Ben requests at once, and Dee is asked without a rest.
2. Dee lets that offer run out, and accepts it after its end.
   - "Too late": 409. Ben's ride isn't Dee's.
3. Ada requests; Dee accepts; Ada cancels.
   - Dee is told within 4 s and is free: the next request reaches Dee.
4. Twelve times, with a new ride each: Dee's acceptance and Ada's cancellation of the *search* are sent at the same moment.
   - Exactly one wins each time: either 200 and 409, and the ride is matched with Dee; or 409 and 200, and it is cancelled without a driver.
5. As Ben, read, cancel, pick up and finish Ada's ride, once as it is and once with a forged `X-User-Id: ada`.
   - 404 each time, and the ride's row hasn't changed.

**J5. Matching-service dies.** Triggered from outside. Eli (100 m, silent) and Dee (300 m, accepts) are on duty.
1. Ada requests. Kill matching-service while Eli has the offer, and start it again at once.
   - Eli isn't asked twice. Ada is matched with Dee before the ride's minute is over.
2. Kill matching-service, then request as Ben.
   - Within 65 s Ben reads that nobody was found.
3. Start it again, and wait until `/api/system/health` says it is up and 15 s more.
   - Nobody was offered that old ride.

**J6. Redis forgets everybody.** Triggered from outside. Dee and Finn are on duty.
1. Ada is on her way with one of the two. Kill all three Redis servers.
   - Pickup and finish still work. Ada's page says that it doesn't know where the car is, and goes on.
2. Ada requests again; 10 s later start the three servers, which are empty.
   - Ada is matched within 20 s of that start.

**J7. Partners fail.** Triggered from outside, with the city's switches. Dee is on duty.
1. Ben has a ride under way with Finn. The maps stop answering, and Ada asks for a price.
   - "We can't price this right now." Ben's ride can be picked up and finished. When the maps are back, Ada gets a price.
2. The push provider refuses everything. Ada requests; 10 s later it takes pushes again.
   - Ada is matched within 12 s of that. No driver was put to rest: `restingUntil` is null for Dee throughout.

**J8. The concert is over.** 150 of the city's drivers are within 1.5 km, a fifth of them silent; 100 riders request at the same moment.
- Every ride is settled (matched, or told that nobody was found) within 65 s. At least 90 are matched.
- In `offers` and `rides`, no driver ever had two rides at once or two offers open at once, and no ride two offers open at once.

**QA also explores:** Postgres, Kafka and Temporal down, one Redis server down, `down` and `up` in the middle of a search, two copies of each service (not of the city, which is a stand-in), a driver's page in a hidden tab.

## How the limits add up

From the settings in `contracts/`. "An offer's way" is: relay 200 ms, Kafka and the start of the search 300 ms, the search 100 ms, the batch 2 s, choosing and writing the offer 200 ms, push and the phone's look 200 ms: 3 s. From one offer
to the next in the same search it is 2.5 s.

| Limit | Made of | Sum |
|---|---|---:|
| J1.1, 6 s | an offer's way (measured with the lesson's code, 100 riders at once: the first offers after 3.5 and 4.9 s, median) | 3 s |
| J1.2, 4 s | Ada's next look 2 s, the answer | 2.5 s |
| J1.2, the car moves | at 12 m/s a ping every 8 s (`vectors/pings.json`), Ada's next look 2 s | 10 s between two moves |
| J3.1, 30 s | an offer's way 3 s, Eli's 10 s, the next offer 2.5 s, Dee's no 1 s and its event 0.5 s, the next offer 2.5 s, Finn's yes 1 s, Ada's look 2 s | 22.5 s |
| J3.2, 2 min | the rest is counted from the end of the offer; Ada's match comes 9.5 s after that | 110 s left |
| J4.1 and J4.3, 4 s | Dee's next look 2 s (while a card or a ride is on the screen), the answer | 2.5 s |
| J5.1, Ada's minute | 3 s to Eli, his 10 s go on during the restart (the service starts in 4 to 5 s), then 2.5 s, 1 s, 2 s. At worst Temporal waits 10 s for the dead worker once more. Measured: 16.7 s | 29 s |
| J5.2, 65 s | the search's 60 s, ride-service's next round 1 s, Ben's next look 2 s, the answers | 63.5 s |
| J5.3, 15 s | the old request is read again after the dead instance's session, 10 s at most, and the search ends at its first look | 11 s |
| J6.2, 20 s | Redis starts 1 s, location-service is connected again after 1 s at most, a refused ping is repeated after 2 s, the search's next look 1 s, the next offer 2.5 s, the yes 1 s, Ada's look 2 s | 10.5 s |
| J7.2, 12 s | the pause after a round without anybody 1 s, the next offer 2.5 s, push and look 0.2 s, the yes 1 s, Ada's look 2 s; one more round of 2.5 s if one had just failed | 9.5 s |
| J8, 65 s | as J5.2: nobody waits longer than the search's 60 s | 63.5 s |
| J8, 90 of 100 | measured with the lesson's code and this Temporal: 100 matched, twice of two, the last after 31.6 s | – |
| a driver is forgotten after 30 s | heartbeat 20 s, then a try every 2 s: at 20, 22, 24, 26 and 28 s. Four in a row may get lost | 28 s |
| the rest, 2 min | longer than any search (60 s), so no rider meets a driver who left somebody else waiting during the same search | 60 s left |
| an offer has at least 5 s | made only while 5 s are left; push and look 0.2 s | 4.8 s to answer |
| new requests after a crash | matching-service's session in Kafka 10 s (measured: 9 s, twice of two), its start 5 s meanwhile, an offer's way 3 s | 13 s |
