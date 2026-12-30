# Phones

For both kinds of drivers' phones (the page, and the city's), and for the rider's page.

## Going on duty

The driver's phone in the page runs in a **dedicated web worker**: position, pings, heartbeat and push stream. A hidden tab's own timers stood still for 40 s, and a driver is forgotten after 30. The page tells the worker where the driver is; the worker tells the page what it heard.

1. Take the Web Lock `kerbline-phone-<driver>`. Another tab has it: "You are on duty in another tab", and nothing to press.
2. Make a **session**: a random UUID. Every time on duty is a new one; `seq` starts at 1 and goes up by one with every ping sent, taken or not.
3. `POST /api/driver/back`, only if the driver pressed "On duty" (a rest is over: there is somebody). Its failure is ignored.
4. Open the push stream, and send the first ping at once.

The page remembers in `localStorage` (`kerbline.duty.<driver>`) that the driver is on duty and where. Opened again, it goes on by itself, with a new session and without step 3. Closing it sends nothing: the driver is forgotten after 30 s.

## Pings

`POST /api/driver/position {session, seq, lat, lng}`. Test vectors: `vectors/pings.json`. The worker looks once a second:

- **Due** if `off + step > 100 m` or the last ping that was taken was sent 20 s ago or more. `off`: metres from the place of that ping to here; `step`: metres moved since the look before. Great circles, radius 6,372,797.560856 m.
- One at a time, given up after 2 s. **204: taken.**
- **Anything else: not taken** (gap 8). The next one goes out **2 s after this one was sent**, with the place of then and the next `seq`; until one is taken the rule above doesn't count. *(Decided here: the lesson counts it as sent, and a parked driver is gone for 10 s.)*
- 400, 401 and 403 with a `code` won't get better: the phone goes off duty and shows `detail`. (401 `person-unknown` can't come from here.)
- 10 s without a taken ping: "Riders can't find you right now", until one is taken.

The 20 s belong to location-service's 30 s. On a ride the phone pings by the same rule: that is what moves the car on the rider's map.

**The page's drive:** after accepting, straight to the pickup at 12 m/s, and after "Picked up" straight to the destination; it stops there. The buttons work at any time.

## Going off duty

Not possible during a ride. An open offer is declined first. Then: no new ping; wait for the one that is under way (2 s at most); `POST /api/driver/off-duty {session}`, given up after 2 s, three tries. 204: no search finds the driver any more. If all three fail they are forgotten after 30 s.

The push stream stays open for 10 s more, and **an offer that still comes is declined at once, without a card**: a search may have chosen the driver a moment before. Choosing another person in the switcher goes off duty first; during a ride the phone just stops, and goes on when the driver is chosen again.

## Push

`GET /api/driver/push`, read with `fetch` (an `EventSource` can't send `X-Acting-As`), `text/event-stream`:

```
event: ready
data: {}

event: offer
data: {"offerId":"5f0c1c5e-7a0b-4a51-9d0c-3f1c2b7a9e10","expiresAt":"2026-12-30T09:00:13.250Z"}

: beat
```

- A `beat` every 2 s (the gateway gives up after 5 s without a byte). No byte for 6 s, or the end of the stream: open it again after 1 s.
- **After every `ready` and every `offer` the phone asks `GET /api/driver`** and shows the offer that is in it, once per `offerId`. So an offer pushed while the stream was down is found, one that was pushed twice is shown once, and one that has ended or was cancelled isn't shown.
- All of a driver's open streams get each push. The provider answers matching-service with 202 whether or not a phone is listening, as real ones do, and keeps nothing.

## What a driver's phone asks

| When | What |
|---|---|
| the page opens; after `ready`, `offer`, and every answer that failed | `GET /api/driver` |
| an offer or a ride is on the screen | `GET /api/driver` every 2 s |
| the offer is gone from the answer | "This offer has ended." If `restingUntil` is set: "You missed an offer. No new ones until 14:05", with "I'm back" |
| the ride is gone from the answer | `GET /api/rides/{rideId}` once: `CANCELLED` by the rider: "The rider has cancelled. You are free." |

The countdown is `expiresAt − serverTime` of the answer, and runs with `performance.now()`: a phone with a wrong clock shows the right seconds.

## What a rider's page asks

| When | What |
|---|---|
| the page opens | `GET /api/rides/current`: a ride under way is shown at once |
| a ride is under way | `GET /api/rides/{rideId}` every 2 s, until its status is one of the last three; between `MATCHED` and the end also `GET …/car`, on its own, so that the ride never waits for it |
| 409 `ride-active` | the ride with that `rideId` is shown |
| 409 `ride-changed` | the ride is asked for again, and "Your driver has just accepted" or what else has happened |

The car glides from where it is drawn to the new place within 2 s.

## Asking again

Every request here may be repeated. Estimates, requests, answers, cancellations, pickup and complete: no answer, 408, 429, 502, 503, 504: **again after 0.5, 1 and 2 s**, each try given up after 8 s, with the same body: the same `fareId` is the same ride. Then a button. An acceptance is no longer tried once its offer has ended. Any other answer is final. Polls aren't repeated: the next one is due.

## The city's phones

The same rules, without a worker, through the gateway with `X-Acting-As`. They get their pushes inside the city. A driver wanders at 8 m/s within their radius, rests up to 90 s, answers after 2 s (`ACCEPT`, or never if silent), picks up after half of `rideSeconds` and completes after all of it. "Drivers go home": who is on a ride finishes it first, then off duty.
At its start the city asks for each of `sim-0` to `sim-199` that ride-service knows whether they are on a ride, and finishes it: it has forgotten them, ride-service hasn't. *(Decided here.)*

The concert: each fan gets a price for a place 3 to 8 km away; when all have one, all request at the same moment, and poll as above. A fan with a ride under way is left out, and the next number takes their place.
