# Kerbline: a fixed price, and within a minute a driver or a clear no

The final version of the [uber lesson](../../system-designs/uber/README.md): only the approaches the lesson concluded are right, built as a product,
with a UI and one-command startup.

A rider asks what a trip costs and requests it. Drivers nearby are asked one after the other, each with ten seconds to answer. Within a minute the rider has a
driver on the way, or reads that nobody was found. A driver never has two offers or two rides, and a rider never two drivers, whatever breaks meanwhile.

> **Not for production as it is: there is no sign-in.** A switcher between a few people stands in for one, and whoever can open the
> page can act as any of them. It is off unless `DEMO=true` (which compose sets); then every call that needs a person is
> refused. One class in the gateway, `PersonSwitcher`, has to be replaced by one that checks a token from an identity provider.

| | | |
|---|---|---|
| ![A price for a trip](docs/screens/price.png) | ![Finding a driver, 58 seconds left](docs/screens/searching.png) | ![The driver on the way](docs/screens/ride.png) |
| **Ride:** a price that is good for ten minutes | The minute runs, a stone of the kerb for each second | Name, car, plate, and where the car is |
| ![An offer with its countdown](docs/screens/offer.png) | ![Past trips](docs/screens/trips.png) | |
| **Drive:** ten seconds for yes or no | **Trips:** what happened, and what it cost | |

![The dispatcher's map with regions, and the searches](docs/screens/dispatch.png)
**Dispatch:** free drivers, the regions and which Redis server each is on, and every search with its offers in order. Below: the city's buttons, which aren't part of Kerbline.

![Behind the scenes](docs/screens/behind-the-scenes.png)
**Behind the scenes,** on every screen: what the backend did, the last calls, and a link to each one's trace.

The pictures were taken by `qa/exploratory/screens.spec.ts` on the running app; the journeys keep videos and a last picture of every
screen with their report (`qa/reports/`).

## Run it

```bash
cd showcase/uber
./run.sh up              # builds the images, starts everything, waits until ready, prints the URLs
./run.sh up --no-build   # the same with the images already there
./run.sh down            # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| Kerbline | http://localhost:31100 |
| API docs (every service) | http://localhost:31100/swagger-ui.html |
| Temporal (every search with its history) | http://localhost:31127 |
| Jaeger (traces) | http://localhost:31130 |
| Postgres | localhost:31120 (passwords in `.env`, generated on the first `up`) |

Needs Docker, Python 3 (for `run.sh`), a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`).
Only one showcase app runs at a time: `up` refuses while another is running and names it; `./run.sh up --replace` stops it first.

**Try it:** open a browser as Dee, choose a place under *Drive* and go on duty. In a second one, as Ada, choose a pickup nearby and a destination, and request. Dee has ten
seconds. Say nothing once: the search goes on without Dee, who is left alone for two minutes, or until "I'm back". Then, as Gwen, send 150 drivers and press
"The concert is over". *In Temporal* opens a search's history; *Behind the scenes* has the calls and their traces.

**On Kubernetes:** `deploy/k3d.sh up` installs it on the local k3d cluster, at http://uber.localhost:38080, with one pod of each service and Temporal from its own chart
(http://temporal.localhost:38080). [`deploy/DEPLOYMENT.md`](deploy/DEPLOYMENT.md) has the charts, what was and wasn't tried there, the production plan (never installed), a runbook and a cost estimate.

## Architecture

```mermaid
flowchart LR
  R[Riders' pages] -- price, request, look --> GW[gateway :31100]
  D["Drivers' pages<br/>(a web worker is the phone)"] -- where I am, yes or no --> GW
  C["city (stand-in)<br/>other phones, push, maps"] -- the same --> GW
  GW --> RS[ride-service]
  GW --> LS[location-service]
  RS -- metres and seconds --> C
  RS --- PG[("Postgres<br/>rides")]
  RS -- outbox --> K[(Kafka)]
  K -- requests, answers --> MS[matching-service]
  K -- who is on a ride --> LS
  MS <--> T[Temporal]
  T --- PG2[("Postgres<br/>temporal")]
  MS -- who is near? --> LS
  MS -- offer it to them --> RS
  MS -- push: look --> C
  LS --- RD[("Redis x3<br/>geo:*")]
```

| Part | Owns | Does |
|---|---|---|
| **The page** | where its driver is | The phone of riders and drivers. [`contracts/phone.md`](contracts/phone.md) |
| **gateway** | – | The one entry point: the UI from its jar, the API, and who is calling |
| **ride-service** | database `rides` | Everything that must never be wrong: prices, rides, offers, and what each driver is doing |
| **location-service** | Redis `geo:*`, three servers | Where every driver is. It may lose everything, and is right again with the next pings |
| **matching-service** | nothing: a search is a workflow in Temporal | Asks one driver after the other until somebody says yes or the minute is over |
| **city** | – | Not part of Kerbline: the other drivers, the push provider, the maps, and the demo's buttons |

[`contracts/`](contracts/README.md) has every path, event, key, error code, lock and limit.

**From a tap to a driver.** The request and an event are saved in one transaction. The relay hands the event to Kafka, matching-service starts a workflow for it and only then
tells Kafka that it is done with it. The search asks location-service who is near, and joins the others of its region: whoever asks within two seconds is one
decision, for the fewest metres in all. ride-service writes the offer down, with its end; the push only tells the phone to look.

**Who decides.** The driver's row says until when it is taken, by the database's clock. Nobody has to release it. A yes is one transaction over the ride, the offer
and the driver, so whatever a search, a phone or a retry gets wrong, the second one is refused. An offer that is still in the row after its end is one that nobody answered: that
is how ride-service knows whom to leave alone.

**When the minute is over,** ride-service closes the ride itself. It doesn't need the search for that, nor Kafka, nor Temporal.

## The choices (in short)

Each is the lesson's tested answer; [ORIGIN.md](ORIGIN.md) has the assumptions and when to switch.

| Concern | Kept | Lesson |
|---|---|---|
| The double tap | a fare buys one ride | episode 2 |
| Who is nearby | Redis GEO; forgotten after 30 s of silence | episodes 3, 3b |
| Fewer pings | after 100 m, or 20 s | episode 4 |
| One driver, one offer; the late yes | a lease in the driver's row, one transaction | episodes 5, 5b |
| A surge | an outbox, Kafka, committed once the search has started | episode 6 |
| The silent driver | a workflow in Temporal, and two minutes of rest | episodes 7, 7b |
| Drivers on a ride | a copy from ride-service's events | episode 8 |
| Nobody there, yet | look again, further out | episode 9 |
| Very many drivers | H3 regions on three Redis servers | episode 10 |
| Everybody at once | batches of 2 s per region | episode 11 |

## Production defaults

- Config from environment variables only ([`.env.example`](.env.example)); `run.sh` generates every secret into `.env`.
- Errors are ProblemDetails with a `code`; bad input is named, never repeated back.
- Liveness, readiness and Prometheus on a management port of each service's own; JSON logs with the trace id; traces to Jaeger, one from the request through Kafka and Temporal to every offer.
- Waiting is bounded: 1 s for a database connection or Redis, 5 s for a service, 8 s for the page. The gateway works on 500 requests at once, 150 for each service, and one
  more is refused with 503 `busy` before anything is written down. Push streams have 200 places of their own.
- "I can't say" (503) is never "nobody is there".
- An outage is one line in the log when it begins and one when it ends, from whoever notices.
- A token for each caller of a service. A database user per service, and one Redis user that may touch `geo:*` only. The city reaches no data store, and only the
  published ports lead outside.
- Every request may be repeated: a price is a row, a fare is one ride, an offer has an id from the search.
- Stopping matching-service finishes what it has begun; a crash loses nothing.

## Measured

Apple M1 Pro, Docker Desktop (13 GB, 10 CPUs), everything on this one machine, other projects' work stopped meanwhile
(`quiet.sh`), 2026-12-31. Single runs unless it says otherwise; the scripts are in `qa/`.

| | |
|---|---|
| `up` on an empty system with the images there | ready after 15 to 19 s, the city's people included (3 times) |
| `down` and `up` with kept data | 20 s for the `up` |
| The journeys J1 to J8 | each passed alone; then all in one run on a fresh system twice, 8 of 8 both times, 6.7 min each |

**What the journeys measured on the way** (alone, then the two full runs):

| | Limit | |
|---|---:|---|
| Nobody was found, with matching-service dead (J5.2) | 65 s | 60.9, 62.8 and 60.8 s |
| Matched again after Redis came back empty (J6.2) | 20 s | 4.4, 6.3 and 4.3 s |
| Matched again after the pushes were back (J7.2) | 12 s | 2.3, 4.3 and 4.3 s; three offers withdrawn before, nobody put to rest |
| A yes and a cancellation at the same moment (J4.4) | one wins | in 36 races the yes won 21, the cancellation 15, never both |
| The concert, 100 riders and 150 drivers, 30 of them silent (J8) | 65 s, 90 matched | 100 matched each time, the last heard after 37.1, 30.8 and 34.4 s; the requests came within 0.76, 0.39 and 0.31 s |

**Bursts** (`qa/load/burst.ts`), 150 drivers within 1.5 km, a fifth silent; nobody ever had two rides or two open offers:

| Riders at once | Matched | First offer, median | Matched, median | 95% | Last |
|---:|---:|---:|---:|---:|---:|
| 25 | 25 | 2.6 s | 4.7 s | 16.6 s | 16.6 s |
| 50 | 50 | 3.0 s | 5.0 s | 16.9 s | 29.0 s |
| 100 | 100 | 3.1 s | 5.2 s | 16.9 s | 28.9 s |

The steps of about 12 s are the silent drivers: ten seconds, and the next batch.

**Every container killed once** (SIGKILL), two seconds after 60 riders had asked for one of 120 drivers, and started again five seconds later. In every run all 60 were matched within
their minute, nobody had two at once, nothing ended by itself and nothing was killed for memory. (The city, which is the 60 riders, wasn't killed.)

| Killed | First offer, median | Matched, median | Last |
|---|---:|---:|---:|
| nothing, two copies of each service | 3.9 s | 6.2 s | 29.6 s |
| gateway | 3.7 s | 19.2 s | 43.2 s |
| ride-service | 24.8 s | 26.9 s | 50.9 s |
| location-service | 21.7 s | 23.7 s | 48.1 s |
| matching-service | 15.8 s | 18.0 s | 41.7 s |
| Postgres | 16.2 s | 18.4 s | 42.2 s |
| Kafka (it had handed the requests over by then) | 3.3 s | 5.3 s | 29.9 s |
| Redis, the first server | 2.9 s | 5.0 s | 28.8 s |
| Temporal | 9.9 s | 12.0 s | 35.9 s |
| Redis' other two, Temporal's UI and Jaeger together | 13.8 s | 15.9 s | 27.9 s |

**More outages, beyond the journeys** (`qa/exploratory/`):

| | |
|---|---|
| Postgres away for 20 s, with a ride and a search open | 503 after 1 s at most; positions go on; rides back 2.9 s after its start, and the ride goes on |
| Kafka away for 20 s | requests are taken and wait; the one that waited was matched 23 s after Kafka's start, of which Kafka itself needs 14 |
| Temporal away for a minute | an open offer can be accepted; a new request is closed after 60.8 s; ready 1.9 s after its start, and a new search matched in 3.1 s |
| One Redis server away | searches that don't need it go on; the one that does waits, and is matched 5.1 and 5.2 s after its start |
| matching-service crashes as somebody requests | they reach a driver after 11.8 to 12.5 s (4 times) |
| `down` and `up` in the middle of a search | 35 s away; the search went on, and ended with a driver within its minute |
| Temporal, Postgres or ride-service back at another address | a search reaches a driver 6.5, 3.6 and 12.0 s after their start |
| Two copies of ride-, location- and matching-service, then the second ones killed in a burst | 60 of 60 matched both times; both copies did their share |
| 200 push streams open | none broke in 30 s; other calls at most 72 ms; the 201st is told `busy` |
| A driver's page in a hidden tab for 75 s | found in all of 74 looks; the last ping never older than 20 s |

## Ports and memory

| Port | |
|---|---|
| 31100 | gateway: UI and `/api` |
| 31120 | Postgres |
| 31121, 31140, 31141 | the three Redis servers |
| 31122 | Kafka |
| 31126 / 31127 | Temporal / its UI |
| 31130 / 31131 | Jaeger UI / OTLP |
| 31101–31104 | the services (`bootRun` only) |
| 31150–31154 | management ports (inside the compose network) |
| 31190 | Vite dev server |

All on 127.0.0.1.

| Container | `mem_limit` | JVM heap | Right after `up` | After the journeys | Highest seen |
|---|---|---|---|---|---|
| gateway | 512m | 256m | 216 MiB | 299 MiB | 416 MiB |
| ride-service | 512m | 224m | 228 MiB | 297 MiB | 314 MiB |
| location-service | 448m | 192m | 233 MiB | 278 MiB | 316 MiB |
| matching-service | 576m | 256m | 263 MiB | 365 MiB | 418 MiB |
| city | 448m | 160m | 194 MiB | 237 MiB | 336 MiB |
| postgres | 512m | – | 163 MiB | 228 MiB | 281 MiB |
| kafka | 768m | 384m | 356 MiB | 416 MiB | 428 MiB |
| redis x3 | 3 × 96m | – | 35 MiB | 37 MiB | 39 MiB |
| temporal | 512m | – | 74 MiB | 134 MiB | 349 MiB, after 7,600 searches |
| temporal-ui | 128m | – | 8 MiB | 10 MiB | 11 MiB |
| jaeger | 384m | – | 14 MiB | 47 MiB | 150 MiB |
| **Total** | **5 GiB of limits** | | **1.7 GiB** | **2.3 GiB** | |

Measured with `docker stats` every 5 to 10 s during the full runs of the journeys, the kills and the bursts above. The highest is 81% of its limit (gateway).
Two setup jobs for Temporal (128 MiB each) end within seconds. A second copy of a service needs as much again.

## Development

```bash
./run.sh infra                                          # everything but the five services
set -a; . ./.env; set +a
export DEMO=true TRACING_SAMPLING=1.0
./gradlew -p showcase :uber:ride-service:bootRun        # from the repo root; each service in its own terminal
cd ui && npm run dev                                    # http://localhost:31190;  npm run dev:mock needs no backend
```

Tests: `./gradlew -p showcase :uber:<module>:build`, with Docker running. The services are tested against real Postgres, Redis, Kafka and
Temporal, with the others played by stubs; `e2e-tests` checks the contracts (`contractsTest`) and runs the main flow once through
everything. The user journeys are Playwright specs in [`qa/`](qa/README.md), from [ACCEPTANCE.md](ACCEPTANCE.md).

## Known limits

**Not in the product**
- **No sign-in** (see the top). Whoever can open the page can also say where a driver is.
- **The phone is a web page,** and its driver is put on a drawn map: no real position, no streets, nothing fetched from elsewhere. Tried in Chromium only (the hidden tab in Chrome).
- **After the pickup only the driver can end the ride.** If their phone never comes back the ride doesn't end, and the rider can't ask for another one. In production that is the
  support desk's; there is no screen for it.
- No payment, no ratings, and one kind of car.

**Searching**
- A rider pays up to two seconds for the batch, also when nobody else asks.
- Five drivers who don't answer use up a rider's minute: 3 s until the first offer, then 12.5 s for each.
- After a match either side can cancel, and the ride is over: nobody else is looked for by itself.
- A push that is taken but never arrives looks like a driver who doesn't answer.
- The dispatcher's map shows free drivers. Who is on a ride is in the list.

**Positions**
- A driver who goes off duty while an earlier ping is delayed in another region can be found there for up to 30 s more. For ten seconds the phone declines what still comes; a later offer runs out.
- Going on duty in the same moment as an "off duty" that is still on its way can hide the driver until their next ping, 20 s at most.
- After Redis has forgotten everything, drivers on a ride look free until their next event. ride-service refuses the offer.

**When parts fail**
- After a crash of matching-service new requests wait 10 s, until Kafka gives its partitions away. If Kafka restarts in the same moment it was 21 s.
- `database-unavailable` may come although the change was made: if the connection broke during the commit nobody knows. Everything may be repeated, so nobody needs to.
- A phone that hangs up holds its place among the 200 push streams for up to 9 s. Beyond 200 phones in one gateway a phone is told `busy`, and tries again every second.
- With the connections of ride-service used up, each refused request is a line in its log.
- Clocks of the services are assumed to agree within a second.

**Locally**
- One Postgres (Temporal's store too), one Kafka and one Temporal server, plain HTTP, and the secrets in `.env`. Temporal has 16 history shards, which can't be changed later; production wants 512 or more.
- Copies of `.env` and the volumes belong together: a volume keeps the passwords it was made with.
- matching-service's log says that Temporal is back when somebody next asks whether the service is ready. Under Compose that is only `run.sh`, QA or `/api/system/health`; until then a second outage
  isn't a line of its own.
- Jaeger keeps the newest 5,000 traces. The phones' pings and polls of the city's drivers aren't traced.
- Temporal's memory grows with the number of searches: about 17 KB each with the limit on its cache (`temporal/dynamicconfig.yaml`; 100 KB without it), so its 512 MiB would last for some 17,000 searches (an estimate). The rest of the cause isn't known. A restart frees it, and searches go on after one.
- Temporal writes an `ERROR` about `namespaces_pkey` into Postgres' log at every start, and warns that it has no authorizer. Both are harmless here.

## Lesson and sources

- Lesson module: [`system-designs/uber`](../../system-designs/uber/README.md), with its episodes, contracts, measurements and sources.
- [ORIGIN.md](ORIGIN.md): what was kept, dropped and fixed. [PLAN.md](PLAN.md): the plan this was built from.
