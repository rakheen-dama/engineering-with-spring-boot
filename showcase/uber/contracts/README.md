# Contracts

What Kerbline's parts promise each other. `PLAN.md` says what and why; this folder says exactly how, so that every part can be built without
talking. Where the plan left something open, it was decided here ("Decided here"). Nothing is shared as Java: each service has its own records.
Request fields that aren't listed are refused; everybody ignores answer and event fields they don't know.

| File | What | For |
|---|---|---|
| `openapi/public-api.yaml` | `/api` at the gateway | all |
| `openapi/internal-api.yaml` | what services ask each other, and the city's maps and push | ride-, location-, matching-service, city |
| `rides.md` | ride-service's rules: tables, locks, every step of a ride, offers, the rest, the sweep | ride-service, QA |
| `matching.md` | searches and batches in Temporal, each step, what each failure means | matching-service |
| `redis.md` | keys, scripts, regions and shards | location-service |
| `events.md`, `events/` | the three topics, the relay | ride-, matching-, location-service |
| `phone.md` | a driver's phone: pings, going off duty, push, what it asks and when; the rider's app | UI, city |
| `examples/`, `vectors/` | JSON: test your code against them | all |

`ContractsTest` and `VectorsTest` (`g.sh :uber:e2e-tests:contractsTest`, seconds, no containers) check that all of this parses, that the examples fit, that the vectors hold, and that the tables
below are the code's. The vectors were made with the lesson's own code, except where their `about` says "Decided here".

## Who owns what

The gateway sends each path to one service, **unchanged** (except the docs). "A rider" and "a driver" are checked by ride-service, "the dispatcher" by the gateway.

| At the gateway | Goes to | Who may |
|---|---|---|
| `/api/me` | ride-service | a person |
| `/api/fares` | ride-service | a rider |
| `/api/rides` | ride-service | a rider requests, a person lists their trips |
| `/api/rides/current` | ride-service | a rider |
| `/api/rides/{rideId}`, `/api/rides/{rideId}/cancel`, `/api/rides/{rideId}/car` | ride-service | the ride's rider or driver, else 404 |
| `/api/rides/{rideId}/pickup`, `/api/rides/{rideId}/complete` | ride-service | the ride's driver, else 404 |
| `/api/driver`, `/api/driver/back`, `/api/driver/offers/{offerId}` | ride-service | a driver |
| `/api/dispatch/rides` | ride-service | the dispatcher |
| `/api/driver/position`, `/api/driver/off-duty` | location-service | a person |
| `/api/dispatch/drivers` | location-service | the dispatcher |
| `GET /api/city/people` | city | anyone, with the demo on |
| `/api/driver/push` | city | a person; only with the demo on, else 404 |
| `/api/city`, `/api/city/drivers`, `/api/city/concert`, `/api/city/partners/{partner}` | city | the dispatcher; only with the demo on, else 404 |
| `/api/docs/<service>` | ride-, location-service or city, as `/v3/api-docs` | anyone |
| `/api/meta`, `/api/system/health`, `/api/docs/gateway`, `/swagger-ui/**` | the gateway itself | anyone |
| anything else under `/api` | nobody: 404 `not-found` | – |
| the rest | the UI's files from the jar; a path that isn't a file gets the page | – |

matching-service has no API: nobody calls it, and only its management port listens to the others. A route's id is `<service>:<what>`.

| Data | Owner |
|---|---|
| people, fares, rides, offers, what each driver is doing | ride-service: database `rides` |
| where every driver is, and a **copy** of who is on a ride | location-service: three Redis servers, `geo:*` |
| how far each search has got | matching-service, in Temporal: namespace `kerbline`, task queue `matching` |
| the simulated drivers and riders, maps, push | city, in memory |

**The page's needs from the gateway:** a Content-Security-Policy with `connect-src 'self'` and `worker-src 'self'`; no cache outside `/assets`. `/api/driver/push` is a stream: each piece is passed on at once, and it doesn't
count in a service's share but has 200 places of its own. No limit on a whole answer's time ends it: the city does, after 10 min, and the phone opens it again.

## Who is calling

**The switcher stands in for a sign-in.** The UI and the city send `X-Acting-As`: a person's id. In the gateway one class (`PersonSwitcher`) turns it into who is calling and says whether they are the dispatcher (`gwen` is; a token would carry it as a claim). A verified
token would replace that class. Anyone who can open the page can act as anyone, which is the stated limit.

| | |
|---|---|
| The demo is off, or the header is missing, sent twice or not `[a-z][a-z0-9-]{1,31}` | gateway: 401 `not-signed-in` |
| Anybody but the dispatcher, on a dispatcher's route | gateway: 403 `dispatchers-only` |
| An id nobody has | ride-service: 401 `person-unknown` on everything but `PUT /api/me`. location-service and the city's push don't know people: a position of somebody who isn't a driver is taken, and never gets an offer (`rides.md`) |
| A driver on a rider's route, a rider on a driver's | ride-service: 403 `riders-only`, `drivers-only` |
| Somebody else's ride, fare or offer | 404 `not-found`, as if it weren't there |

On every route the gateway drops what the client sent as `X-Acting-As`, `X-User-Id`, `X-Caller-Token`, `Cookie` and `Authorization`, and sets `X-Caller-Token` and, where somebody is needed, `X-User-Id`.
A service believes `X-User-Id` because only the gateway's token opens its `/api`; missing where it is needed, it is a 400. *(Gap 12.)*

### The people

A person has a name, and a car with a plate if they are a **driver**; everybody else is a **rider**. Which of the two is settled by the first `PUT /api/me`. *(Decided here: nobody is both, so nobody is offered their own ride.)*
The city introduces these through the public API at every start (saying the same again changes nothing), tries until it works, and then says `ready: true`.

| Id | Name | Who | Car | Plate | Shard |
|---|---|---|---|---|---:|
| `ada` | Ada | rider | – | – | – |
| `ben` | Ben | rider | – | – | – |
| `cas` | Cas | rider | – | – | – |
| `dee` | Dee | driver | Blue Toyota Corolla | KRB 104 | 1 |
| `eli` | Eli | driver | White VW Polo | KRB 217 | 2 |
| `finn` | Finn | driver | Red Kia Rio | KRB 388 | 1 |
| `gwen` | Gwen | dispatcher (and a rider like the others) | – | – | – |

The city's own drivers are `sim-0` to `sim-199` ("Sim 0", a car from a short list, `SIM 000`), its riders `fan-0` to `fan-199`. The switcher shows the seven above. Shards in this folder are counted from 0. The city lies around -26.2041, 28.0473.

## Caller tokens

One secret per caller and callee, compared in constant time, in `X-Caller-Token`. None or an unknown one is 401 `caller-unknown`, a known caller on a path that isn't its own 403 `caller-not-allowed`. **A path without a rule is refused**
(`web/CallerRules`), so add the rule with the path. Management ports need none, and no route reaches them.

| Variable | Callee | Opens |
|---|---|---|
| `GATEWAY_TO_RIDE_TOKEN` | ride-service | `/api`, `/v3/api-docs` |
| `MATCHING_TO_RIDE_TOKEN` | ride-service | `/internal` |
| `GATEWAY_TO_LOCATION_TOKEN` | location-service | `/api`, `/v3/api-docs` |
| `MATCHING_TO_LOCATION_TOKEN` | location-service | `/internal/drivers/nearby` |
| `RIDE_TO_LOCATION_TOKEN` | location-service | `/internal/drivers/{driverId}/position` |
| `GATEWAY_TO_CITY_TOKEN` | city | `/api`, `/v3/api-docs` |
| `RIDE_TO_CITY_TOKEN` | city | `/maps` |
| `MATCHING_TO_CITY_TOKEN` | city | `/push` |

## Error codes

Every error is a ProblemDetail (`application/problem+json`) with a `code`; `detail` is the text here. Programs read the code, people the detail. Nothing repeats a value, path or method that was sent.

| Code | Status | From | Text |
|---|---|---|---|
| `invalid-request` | 400 | any | Something in the request is not right. *(and `errors: [{field, message}]`)* |
| `path-not-plain` | 400 | any | This address can't be used. |
| `not-signed-in` | 401 | gateway | Choose who you are first. |
| `person-unknown` | 401 | ride-service | Nobody has this name here yet. |
| `caller-unknown` | 401 | services | Unknown caller. |
| `caller-not-allowed` | 403 | services | This caller may not do this. |
| `riders-only` | 403 | ride-service | Only riders can do this. |
| `drivers-only` | 403 | ride-service | Only drivers can do this. |
| `dispatchers-only` | 403 | gateway | Only the dispatcher can see this. |
| `not-found` | 404 | any | There is nothing here. |
| `method-not-allowed` | 405 | any | This can't be done here. |
| `fare-expired` | 409 | ride-service | This price has run out. Ask for a new one. |
| `ride-active` | 409 | ride-service | You already have a ride. *(with its `rideId`)* |
| `ride-changed` | 409 | ride-service | This ride has moved on. *(with its `rideStatus` now)* |
| `offer-over` | 409 | ride-service | Too late: this offer has ended. |
| `ride-closed` | 409 | ride-service | Too late: this ride isn't looking for a driver any more. |
| `driver-busy` | 409 | ride-service | This driver can't take a ride right now. |
| `offer-open` | 409 | ride-service | Somebody else is looking at this ride. *(internal)* |
| `too-late` | 409 | ride-service | Not enough time is left to ask anybody. *(internal)* |
| `concert-running` | 409 | city | The last concert's riders aren't settled yet. |
| `body-too-large` | 413 | any | The request is too large. |
| `unsupported-media-type` | 415 | any | Send JSON. |
| `headers-too-large` | 431 | any | The request's headers are too large. |
| `unexpected` | 500 | any | Something went wrong on our side. |
| `upstream-unavailable` | 502 | gateway | A part of Kerbline can't be reached. *(with `service`)* |
| `busy` | 503 | any | Too much at once. Try again shortly. |
| `database-unavailable` | 503 | ride-service | The database isn't answering. Try again shortly. *(Gap 9. It doesn't say that nothing was changed: a connection that breaks during the commit leaves that open. Every call may be repeated.)* |
| `price-unavailable` | 503 | ride-service | We can't price this right now. |
| `car-unavailable` | 503 | ride-service | We don't know where the car is right now. |
| `positions-unavailable` | 503 | location-service | We can't say where drivers are right now. |
| `maps-refused` | 503 | city | The maps aren't answering. *(internal)* |
| `push-refused` | 503 | city | The push provider takes nothing right now. *(internal)* |
| `upstream-timeout` | 504 | gateway | A part of Kerbline took too long. *(with `service`)* |

Every 503 has `Retry-After: 1`. `busy`: too many requests at once (refused before anything else, so without `X-Trace-Id`; at the gateway also more than one service's share, which `service` then names), or a lock or a free connection took too long.
**"I can't say" (503) is never "nobody is there"** (200 with an empty list).

## When something is down

| Down | What answers | What the page says |
|---|---|---|
| Postgres, ride-service | everything of ride-service: 503 `database-unavailable`, 502/504. Pings go on. Searches wait and go on; if they can't within the minute, ride-service closes the ride when it is back | "Kerbline isn't answering. Your ride isn't lost." and the last it knew |
| one Redis server | pings and searches that need it: 503. The rest goes on | driver, after 10 s without a taken ping: "Riders can't find you right now" |
| all Redis, location-service | the same for everybody. Rides under way go on; `car`: 503 `car-unavailable` | rider: "We don't know where the car is right now"; the rest of the page works |
| Kafka | everything. Requests wait in the outbox: found late, or closed after 60 s | nothing |
| matching-service, Temporal | everything. Nobody is asked. An offer that is open can be accepted | "Nobody was found", after 60 s |
| maps | `/api/fares`: 503 `price-unavailable` within 4 s | "We can't price this right now" |
| push | everything. Offers that can't be pushed are withdrawn (`matching.md`) | nothing |
| city | push and maps as above; `/api/city*`: 502 | "The city isn't answering" |

**Readiness:** ride-service: `db`; location-service: `redis` (all three servers); matching-service: `temporal`; gateway and city: themselves. Kafka is in none. All services *start* whatever is down (gap 10), except that
ride-service needs Postgres for its migrations (then it exits, and compose starts it again). `/api/system/health` reads all five.

## Timeouts

| Call | Limit | Tries |
|---|---|---|
| page → gateway | 8 s; a ping 2 s; push stream: 6 s without a byte | `phone.md` |
| gateway → services | 2 s to connect, 5 s read | none |
| ride-service → maps | 1 s to connect, 2 s read | a second one only if the first failed within 1 s, so 4 s at most *(Decided here: the lesson's two full tries take 6 s, longer than the gateway waits)* |
| ride-service → location-service, the car | 1 s to connect, 1 s read | none |
| matching-service → ride-, location-service | 1 s to connect, 2 s read | `matching.md` |
| matching-service → push | 1 s to connect, 2 s read | two |
| matching-service → Temporal | 3 s | the event again, every second |
| ride-service → a database connection / a lock / an answer | 1 s / 3 s, then `busy` / 3.5 s, then `database-unavailable` | none |
| location-service → Redis | 1 s a command | none |
| relay → Kafka | 5 s | again every 200 ms |
| stopping (gap 14) | matching-service: the listeners finish their event, the workers what they have begun, 10 s at most; then it lets go. Compose's `stop_grace_period` is longer | – |

**Polling by the page:** a ride under way, and its car, every 2 s; a driver with an offer or a ride on the screen, every 2 s, otherwise only when `phone.md` says; the dispatcher's lists and the city, every 2 s. Nothing while the tab is
hidden, at once when it is shown again; but the driver's worker goes on.

## Facts

What the backend says it did, for "Behind the scenes": `{key, text, at?}`, in `facts` on the answer. The text is ready to show; if it contains `{at}`, the page puts `at` there as a time in its own zone. Shards are counted from 1 in texts.

| Key | From, on | Text, for example |
|---|---|---|
| `handed-over` | ride-service, a new ride | "Ride and search saved in one transaction" |
| `same-fare` | ride-service, `POST /api/rides` with 200 | "Same fare again: this ride already existed" |
| `region` | ride-service, a ride with an offer | "Region 85bcc223fffffff, shard 2 of 3; 1 region asked" |
| `reserved` | ride-service, a ride with an open offer | "Driver reserved until {at}" |
| `asked` | ride-service, a ride with an offer | "2 drivers asked: 1 said no, 1 didn't answer" |
| `minute-over` | ride-service, a ride with `NO_DRIVERS` | "Closed by ride-service: the minute was over" |
| `resting` | ride-service, `GET /api/driver` | "Offer not answered: left alone until {at}" |
| `regions-asked` | location-service, `dispatch/drivers` | "4 regions on 2 of 3 shards asked" |

The page adds its own from what it sees: "14 pings instead of 60" (sent on this shift, against one every 5 s), and the link to the search: `<temporalUrl>/namespaces/kerbline/workflows/ride-<rideId>`.

## Where each gap is closed

| Gap | Service | The rule |
|---:|---|---|
| 1 | ride-service | `rides.md`, "The minute is over" |
| 2 | compose | volumes for Postgres and Kafka; Temporal keeps everything in Postgres. QA: `down` and `up` in the middle of a search |
| 3 | ride-service | `rides.md`, "Requesting": the index `rides_one_active` |
| 4 | ride-service, UI | `rides.md`, "Every step": cancel |
| 5 | ride-service, matching-service | `rides.md`, "Making an offer", `too-late`; `matching.md`, "A search" 2 |
| 6 | matching-service, ride-service | `matching.md`, `NOT_PUSHED`; `rides.md`, "Withdrawing" |
| 7 | matching-service | `matching.md`, "A search" 6 |
| 8 | UI, city | `phone.md`, "Pings" |
| 9 | ride-service | `database-unavailable`, above |
| 10 | location-service | `redis.md`, first paragraph |
| 11 | ride-service | `events.md`, "The relay" |
| 12 | gateway, ride-, location-service, city | "Who is calling", "Caller tokens" |
| 13 | ride-service | `rides.md`, "Fares" |
| 14 | matching-service | "Timeouts", stopping |
| 15 | matching-service, location-service | `events.md`, "The readers" |

## Names QA relies on

Containers: `showcase-uber-<service>-1`: `gateway`, `ride-service`, `location-service`, `matching-service`, `city`, `postgres`, `kafka`, `redis-1`, `redis-2`, `redis-3`, `temporal`, `temporal-ui`, `jaeger`; `temporal-schema` and
`temporal-namespace` have ended. Tables: `rides.md`; as `postgres` with `POSTGRES_PASSWORD`, database `rides`. Searches: `docker exec showcase-uber-temporal-1` has no CLI; use the UI on 31127, or `temporal` from the admin-tools image.

**Ports** (all on 127.0.0.1): 31100 gateway, 31101 ride-service, 31102 location-service, 31103 matching-service, 31104 city (these four with `bootRun` only); management 31150 to 31154 in the same order; 31120 Postgres; 31121, 31140, 31141 Redis; 31122 Kafka;
31126 Temporal, 31127 its UI; 31130 Jaeger, 31131 OTLP; 31190 Vite.

**The page:** `/` (ride), `/trips`, `/drive`, `/dispatch`. `?at=<lat>,<lng>` centres the map there. Places are chosen by a click on the map or typed as `lat, lng`.

**`data-testid`s** are between the UI and QA: `switcher`; `pickup`, `destination` (inputs), `estimate`, `price` (with `data-cents`), `price-expired`, `price-unavailable`, `request`, `ride` (with `data-ride`, `data-status`), `countdown`, `asked` (with `data-count`),
`driver-name`, `driver-car`, `driver-plate`, `car` (with `data-lat`, `data-lng`), `car-unavailable`, `cancel`, `nobody-found`, `not-answering`; `trip-<ride>` (with `data-status`, `data-cents`); `my-place` (input), `on-duty`, `off-duty`, `duty` (with `data-state` = `off`,
`on`, `not-found`, `elsewhere`, `refused`, and `data-pings`), `offer` (with `data-offer`, `data-ride`), `offer-countdown`, `accept`, `decline`, `too-late`, `offer-gone`, `ride-cancelled`, `resting`, `back`, `pick-up`, `finish`; `map-driver-<driver>`, `region-<region>`,
`search-<ride>` (with `data-status`), `search-offer-<offer>` (with `data-driver`, `data-outcome`); `send-drivers`, `drivers-home`, `concert`, `maps-switch`, `push-switch`; `behind-the-scenes`. The UI may add more, not rename these.

## The journeys against this

| Journey | Possible and observable through |
|---|---|
| J1 | the pages; `offers.offered_at`; `car` with `data-lat` changing; `GET /api/rides` of both |
| J2 | the page's requests; `rides` by `fare_id` and `rider_id`; 409 `ride-active` with `rideId`; `rides/current` |
| J3 | `offers` in order (`offered_at`, `expires_at`, `answered_at`, `outcome`); `restingUntil`; `back` |
| J4 | `offer` leaves the screen; 409 `offer-over`; cancel with `while` (`rides.md`), which is what makes J4.4 decidable; 404 |
| J5 | `offers` by driver; status `NO_DRIVERS`, `ended_at - requested_at`; no row in `offers` for the old ride |
| J6 | `pickup`, `complete`; `car-unavailable`; `matched_at` against the start of Redis |
| J7 | `PUT /api/city/partners/maps` and `/push`; 503 `price-unavailable`; `drivers.offer_until` null after each withdrawal, `restingUntil` |
| J8 | `POST /api/city/drivers`, `POST /api/city/concert`; `rides`, and overlaps in `offers` (each open from `offered_at` to the earlier of `answered_at` and `expires_at`) |

## Decided here (the plan left it open)

What a user notices:

- A cancellation says what it was meant for: the search, or the match. If a driver accepted a moment before "stop looking", the rider hears that, sees the driver, and can cancel once more.
- After a match, a cancellation by either side ends the ride; it doesn't look for somebody else. The rider asks for a new price.
- A driver sees where the pickup is, the price and the length of the trip; the destination only after accepting.
- Going on duty ends a rest, like "I'm back". A driver can't go off duty during a ride.
- Drivers place themselves on the map (a click, or typed), and the page drives them to the pickup and the destination at 12 m/s. The browser's real position isn't used: the city is drawn, and the visitor isn't in it.
- Prices are in US dollars, with the lesson's formula.
- The dispatcher's map shows free drivers; who is on a ride is in the list.

What only builders notice:

- ride-service decides an offer's window, and refuses a second open offer for the same ride.
- A push only says "look": the card comes from ride-service. So the push provider learns nothing about the rider, and a push that comes late shows nothing.
- `rides.md`'s order of checks; a search that ran over is closed at `match_by` to the second, without a grace period.
- Going off duty closes the phone's session, and leaves a mark that stops a ping that is still under way (`redis.md`).
- `back` also tells the copy in location-service again how the driver stands, so going on duty mends a copy that missed an event.

**Known limits.** After the pickup only the driver can end the ride. A driver whose phone never comes back leaves the rider with a ride that doesn't end, and with one active ride at a time they can't ask for another. In
production this is the support desk's; there is no screen for it here. Clocks of services are assumed to agree within a second.
