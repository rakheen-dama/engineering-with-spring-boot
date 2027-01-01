# Pennywell: a wallet that keeps its own books

The final version of the [digital-wallet lesson](../../system-designs/digital-wallet/README.md): only the approaches the
lesson concluded are right, built as a product, with a UI and one-command startup.

You keep a balance, send money to a friend or pay a café in a second, top up from a linked card, and cash out to your bank.
Every movement is written as two entries that cancel out, in the same database transaction that moves the money. Three
kinds of people use it: a **person**, a **shop** that many people pay at once, and Pennywell's own **finance operator**,
who checks that the books add up and agree with the bank.

One stand-in plays the outside world and is labelled so everywhere: the **payment network** (cards and bank payouts), which
can go quiet, lose events and charge wrong sums on demand, together with a **simulated crowd** of customers.

> **Not for production as it is: there is no sign-in.** An account switcher stands in for one, and whoever can open the page
> can act as anyone. It is off unless `DEMO_ACCOUNT_SWITCHER=true` (which `run.sh` sets); then every call is refused. One
> class in the gateway, `AccountSwitcher`, has to be replaced by one that checks a token from an identity provider.

Screenshots are taken during QA and kept with its report (`qa/reports/`).

## Run it

```bash
cd showcase/digital-wallet
./run.sh up          # builds the images, starts everything, waits until ready, prints the URLs
./run.sh up --no-build   # the same with the images already there
./run.sh down        # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| Pennywell | http://localhost:31100 |
| API docs (every service) | http://localhost:31100/swagger-ui.html |
| Jaeger (traces) | http://localhost:31130 |
| Postgres / Kafka | localhost:31120 / 31122 (passwords in `.env`, generated on the first `up`) |

Needs Docker, a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`). Only one showcase
app runs at a time: `up` refuses while another is running and names it; `./run.sh up --replace` stops it first.

**Try it:** open two accounts, link the test card and bank, top one up, and watch the money arrive a few seconds later.
Send some to the other, open the payment, and see its two entries. Then go to *Outside world*, switch *Quiet* on, and cash
out: the money is on hold, and Pennywell says it is asking the bank. Switch *Quiet* off and it finishes by itself. Open a
shop and start a *Lunch rush* on it: the panel puts what forty customers were told next to what the ledger says. As the
finance operator, press *Check now* on Books. *Behind the scenes* at the bottom shows the API calls, their traces, and what
the backend did.

**On Kubernetes:** `deploy/k3d.sh up` installs it on the local k3d cluster, at http://digital-wallet.localhost:38080, with one pod of each service.
[`deploy/DEPLOYMENT.md`](deploy/DEPLOYMENT.md) has the charts, what was and wasn't tried there, the production plan (never installed), a runbook and a cost estimate.

## Architecture

```mermaid
flowchart LR
  B[People, shops,<br/>the operator] --> GW[gateway :31100<br/>UI, /api, /webhooks]
  GW --> W[wallet-service<br/>the ledger]
  GW --> F[funding-service<br/>money in and out]
  GW --> N[notification-service]
  F -- postings --> W
  F -- charges, payouts,<br/>lookups --> O[outside-world<br/>stand-in]
  O -- signed events,<br/>the crowd's payments --> GW
  W --- WD[(pg: wallet)]
  F --- FD[(pg: funding)]
  N --- ND[(pg: notification)]
  W -- outbox --> K[(Kafka)]
  K --> N
```

| Service | Owns | Does |
|---|---|---|
| **gateway** | – | The one entry point: the UI from its jar, who is calling, and the public address for the network's events |
| **wallet-service** | `wallet` | The ledger: people, accounts, balances, movements and their entries. Its outbox tells the others |
| **funding-service** | `funding` | Linked cards and banks, top-ups, cash-outs, and the worker that finds out how they ended. It waits for a network that is sometimes silent, so that the ledger never has to |
| **notification-service** | `notification` | What people are told. Money moves whether it runs or not |
| **outside-world** | `outside` | Not Pennywell: the network, the bank and the crowd, with controls to make them misbehave |

One Postgres server, with a database and a user per service (`postgres/init.sh`); no service can connect to another's.
[`contracts/`](contracts/README.md) has every path, event, error code and header.

**A payment** is one transaction in wallet-service: claim the key, lock every row it touches in account order, check, write
the entries, change the balances, leave the event in the outbox. A shop's balance is kept in eight rows, so its customers
don't queue for one.

**A cash-out** first puts the money on hold, commits, and then asks the bank. No answer within 5 seconds makes it
`unconfirmed`: the money stays on hold, and a worker asks until there is a clear answer. Only a clear no gives it back.
If funding-service dies anywhere in between, the same worker picks it up.

## The choices (in short)

Each is the lesson's tested answer; [ORIGIN.md](ORIGIN.md) has the assumptions and when to switch.

| Concern | Kept | Lesson |
|---|---|---|
| Moving money | one database transaction, two entries; the database refuses one that doesn't add up | episode 2 |
| Two spends at once | lock, then check | episode 3 |
| Paying each other at once | all locks in one statement, in account order | episodes 4, 4b |
| The same request twice | an idempotency key per person, claimed in the same transaction | episode 5 |
| Telling people | an outbox and Kafka | episode 6 |
| Money from a card | counts when the network says so, however often or late it says it | episodes 7, 7b, 8, 8b |
| A bank that doesn't answer | hold, ask, give back only on a clear no | episode 9 |
| An account everyone pays | eight sub-accounts | episode 10 |
| Replicas and shards | neither; one primary carries this many times over | episodes 11, 12 |

## Production defaults

- Config from environment variables only ([`.env.example`](.env.example)); `run.sh` generates every secret into `.env`.
- Errors are ProblemDetails with a `code`; bad input is named, never repeated back.
- Liveness, readiness and Prometheus on a management port of each service's own; JSON logs with the trace id; traces to
  Jaeger, where one trace runs from a cash-out's request through the question that settled it.
- Every timeout is a deadline for the whole call, and each layer waits longer than the one inside it: the network 5 s, a
  posting 8 s, the gateway 25 s.
- Waiting is bounded. Each service works on so many requests at once (128 to 300) and refuses one more with 503 `busy`
  before anything is written down; one service may hold 120 of the gateway's places; a request waits 1 s for a database
  connection.
- A caller token per link between two services, and each opens only its own paths.
- The wallet's service user can add movements and entries but not change or delete them; its migrations run as another role.
- A container that crashes is started again; one that is stopped or killed from outside stays down.
- Background jobs claim their rows or hold a lock, so more than one instance of a service may run.

## Measured

Apple M1 Pro, Docker Desktop (13 GB), everything on this one machine, 2026-12-18. The scripts are in `qa/exploratory/`.

| | |
|---|---|
| `up` on an empty database (the jars were built already, so it only made the images again) | 42 s |
| `up --no-build` with the data there | 10 s |
| A service killed (SIGKILL) and started again, until it is ready | 3.3 to 3.5 s each; up to 9.9 s in the middle of the journeys |
| Kafka killed and started again | healthy after 12.4 s; the outbox empty after 13.2 s |

**The lunch rush** (40 customers pay one shop as fast as they are answered, for 15 s), twice in a row:

| | First | Second |
|---|---|---|
| Payments per second | 1,532 | 1,801 |
| Payments, each made once | 23,015 | 27,066 |
| Waiting in the outbox at most | 378 | 342 |
| Outbox empty, after the last answer | 0.2 s | 0.0 s |
| Everybody told, after the last answer | 5.7 s | 6.0 s |

**Postgres gone for 35 s** while 20 new people a second open an account, top up, pay a shop and cash out:

| | |
|---|---|
| Processes that died or restarted | none |
| Every service ready after Postgres was back | 2.9 s |
| What people were told meanwhile | 503 `database-unavailable` or `busy`, within 2 s, and nothing else |
| People who got through all of it in the end | 1,373 of 1,373; the last ones took 73 s |
| The books afterwards | add up, and agree with the network; nobody charged or paid twice |

The first try of this found a fault: the worker that settles top-ups and cash-outs took four per poll, so four a second, and
only 282 of 1,374 people got through within four minutes. Now it takes the next one as soon as a worker is free. Repeated
after the fixes that followed QA: 1,434 of 1,434, with every service ready after 5.8 s, and a rush of 1,266 payments a second.

## Ports and memory

| Port | |
|---|---|
| 31100 | gateway: UI, `/api`, `/webhooks/payments` |
| 31120 / 31122 | Postgres / Kafka |
| 31130 / 31131 | Jaeger UI / OTLP |
| 31101–31103, 31140 | the services and the stand-in (`bootRun` only) |
| 31150–31154 | management ports (inside the compose networks) |
| 31190 | Vite dev server |

| Container | `mem_limit` | JVM heap | In use after the journeys | Highest seen |
|---|---|---|---|---|
| gateway | 448m | 192m | 276 MiB | 384 MiB |
| wallet-service | 512m | 224m | 280 MiB | 435 MiB |
| funding-service | 448m | 160m | 252 MiB | 374 MiB |
| notification-service | 384m | 160m | 234 MiB | 266 MiB |
| outside-world (stand-in) | 384m | 128m | 248 MiB | 287 MiB |
| postgres | 512m | – | 182 MiB | 303 MiB |
| kafka | 768m | 384m | 390 MiB | 427 MiB |
| jaeger | 384m | – | 31 MiB | 188 MiB |
| **Total** | **3.75 GiB of limits** | | **1.85 GiB** | |

Measured with `docker stats`: in use right after all eight journeys on a fresh database, and the highest in any
run so far (rushes, outages, and services frozen and killed under load).

## Development

```bash
./run.sh infra                                          # Postgres, Kafka, Jaeger
set -a; . ./.env; set +a
export DEMO_ACCOUNT_SWITCHER=true DEMO_OUTSIDE_URL=http://localhost:31140 SETTLE_CHECK_MAX=1m TRACING_SAMPLING=1.0
./gradlew -p showcase :digital-wallet:wallet-service:bootRun   # from the repo root; each service in its own terminal
cd ui && npm run dev                                           # http://localhost:31190
```

Tests: `./gradlew -p showcase :digital-wallet:<module>:build`. Each service has unit tests and integration tests against real
Postgres and Kafka, with the others played by stubs; `e2e-tests` checks the contracts and runs the main flow once through
every service. The user journeys are Playwright specs in [`qa/`](qa/README.md), from [ACCEPTANCE.md](ACCEPTANCE.md).

## Known limits

**Not in the product**
- **No sign-in** (see the top), no identity checks, no spending limits.
- One currency. Card refunds and disputes aren't handled: money charged back by the network shows as unexplained in Books.
- A payment can't be undone, only sent back. Nobody can correct an entry by hand: *needs a person* is a list without buttons.
- A shop is a shop because its account was opened as one. A person whom dozens pay at once works, but their payers queue for
  one row and some are told to try again.

**When things are down**
- A payout that the bank sends back while funding-service is away is found by the comparison of the books: a minute after it
  is back, then every 10 minutes, or at once with *Check now*. Until then the money is missing from the balance.
- If the wallet refuses to book a payout that the bank sent back, the cash-out stays `paid`. The log says so, and Books
  shows the difference as unexplained. The same goes for anything else the network changes its mind about: Pennywell asks once
  more, and then it is for a person.
- If the network answers nothing about a request for 12 hours, or after 12 hours has never heard of it, it waits for a
  person. It isn't sent again, but Pennywell goes on asking, and a clear answer still settles it.
- funding-service asks the network about four requests at a time. While the network is silent each question takes its 2
  seconds, so one instance gets through about two a second.
- While Kafka or notification-service is down, notifications are late; nothing else is.
- Books read every entry and every charge each time. A large ledger needs daily closing totals.

**On the page**
- A payment without an answer keeps its key through a reload, but not when somebody else is chosen in the switcher, nor in a
  browser that doesn't let the page store anything. There the page says so before anybody closes it.
- Of two things that happened to one person at the same moment, the later notification can appear below the earlier one.
- An idle page doesn't ask by itself: a payment that comes in shows on focus, on refresh, or after something is done.

**Locally**
- Plain HTTP between the services, and the secrets in `.env`.
- Jaeger keeps the newest 5,000 traces, and 1% of the crowd's payments.
- Anybody can have their request traced by sending a sampled `traceparent`. User ids are cut out of the traces.
- If the crowd couldn't read the shop's balance as its run ended, the run says so; nobody works it out later.
- Copies of `.env` and the volumes belong together: a volume keeps the passwords it was made with.

## Lesson and sources

- Lesson module: [`system-designs/digital-wallet`](../../system-designs/digital-wallet/README.md), with its episodes,
  contracts, measurements and sources.
- [ORIGIN.md](ORIGIN.md): what was kept, dropped and fixed. [PLAN.md](PLAN.md): the plan this was built from, with the
  documentation it was checked against.
