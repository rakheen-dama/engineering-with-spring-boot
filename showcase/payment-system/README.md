# Copperbell: card payments that are charged once

The final version of the [payment-system lesson](../../system-designs/payment-system/README.md): only the approaches
the lesson concluded are right, built as a product, with a UI and one-command startup.

Copperbell is a card processor for small online shops. A shop's server asks it to collect an amount and puts
Copperbell's card fields in its checkout page. The customer types the card into those fields, and the shop never sees
the number. Copperbell charges the card through the card network, tells the shop the outcome by signed webhook, and
checks afterwards that every cent it booked was paid. The dashboard has two kinds of users: a **merchant's** staff
(payments, webhook deliveries, balance) and Copperbell's own **finance operator** (settlement files, discrepancies, the
ledger).

Two stand-ins play the outside world, and are labelled so everywhere: the **card network**, which can lose answers and
settle wrong amounts on demand, and a **demo shop**, Demo Mugs, with its checkout page.

Screenshots are taken during QA and kept with its report (`qa/reports/`).

## Run it

```bash
cd showcase/payment-system
./run.sh up          # builds the images, starts everything, waits until ready, prints the URLs and the sign-ins
./run.sh up --no-build   # the same with the images already there
./run.sh down        # stop;  ./run.sh reset also deletes the data;  ./run.sh status;  ./run.sh logs [service]
```

| | |
|---|---|
| Dashboard | http://localhost:31100 |
| Demo shop | http://127.0.0.1:31140 (not `localhost`: cookies ignore ports, so the shop would get the dashboard's) |
| API docs (every service) | http://localhost:31100/swagger-ui.html |
| Jaeger (traces) | http://localhost:31130 |
| Postgres / Redis / Kafka | localhost:31120 / 31121 / 31122 (passwords in `.env`, generated on the first `up`) |

Needs Docker, a JDK for Gradle (the build uses Java 25), and Node 24 for the UI build (`ui/.nvmrc`). Only one showcase
app runs at a time: `up` refuses while another is running and names it; `./run.sh up --replace` stops it first.

| Account | Is | Sees |
|---|---|---|
| `demo` | the demo shop's staff | Payments, Developers |
| `other` | another merchant, Other Prints | the same screens, and nothing of `demo`'s |
| `operator` | Copperbell's finance | Reconciliation, Ledger, Outside world |

Their passwords are generated, and printed by `up`.

| Test card | The network |
|---|---|
| `4242 4242 4242 4242` | approves |
| `4000 0000 0000 0002` | declines (`card_declined`) |
| `4000 0000 0000 9995` | declines (`insufficient_funds`) |

Any other valid number is approved too. Use an expiry in the future and any three digits.

**Try it:** open the demo shop and pay for a mug, then find the payment in the dashboard as `demo`: its attempt, its
history from the write-ahead log, and the webhooks about it. As `operator`, go to *Outside world*, *Lose the next
answer*, and pay again: the shop says it doesn't know yet, and about 20 seconds later it knows. Then leave a payment out
of the settlement file, wait half a minute, and *Run today's file* on Reconciliation. *Behind the scenes* at the bottom
shows the API calls, their traces, and what the backend did.

**On Kubernetes:** `../k3d/platform.sh up` once, then `deploy/k3d.sh up` (both from this folder): the same app on the local k3d
cluster, at http://payment-system.localhost:38080, with the shop at http://demo-mugs.localhost:38080. The card vault has a
database server of its own there, and Valkey takes Redis's place. [deploy/DEPLOYMENT.md](deploy/DEPLOYMENT.md) has the
production plan: environments, secrets, scaling, SLOs, a runbook and a cost estimate.

## Architecture

```mermaid
flowchart LR
  B[Dashboard users] -- session --> GW[gateway :31100<br/>UI, /api, /v1]
  C[Customer's browser<br/>card fields in an iframe] -- encrypted card --> GW
  C --> SH[demo-shop :31140<br/>stand-in]
  SH -- signed requests --> GW
  GW --- R[(Redis<br/>sessions, nonces)]
  GW --> P[payment-service]
  GW --> V[card-vault]
  GW --> RC[reconciliation-service]
  GW --> W[webhook-service]
  P -- token --> V
  V -- card number --> N[card-network<br/>stand-in]
  P --- PP[(pg: payments)]
  PP -- write-ahead log --> D[Debezium on<br/>Kafka Connect] --> K[(Kafka)]
  K --> RC
  K --> W
  RC -- inquiries, reversals,<br/>settlement files --> N
  RC -- verdicts --> P
  W -- signed webhooks --> SH
```

| Service | Owns | Does |
|---|---|---|
| **gateway** | Redis | The one entry point. Serves the dashboard, and establishes who is calling: merchants' servers by signed request on `/v1`, people by sign-in on `/api`. Neither login opens the other's paths |
| **payment-service** | `payments` | Payments and their attempts, idempotency keys, the sweeper for charges whose process died, and the Debezium connector's registration |
| **card-vault** | `vault` | The only process that can read a card number, and the only one that sends it to the network. Tokens for one use |
| **reconciliation-service** | `reconciliation` | What happens after the charge: the history, inquiries, settlement files, discrepancies, the ledger |
| **webhook-service** | `webhooks` | Merchants' endpoints and the deliveries to them |
| **card-network**, **demo-shop** | `cardnetwork`, `shop` | Not Copperbell: the world around it, with controls to make it misbehave |

One Postgres server, with a database and a user per service (`postgres/init.sh`); no service can connect to another's.
What another service needs travels on the change stream, or is asked for with a caller token of its own.
[`contracts/`](contracts/README.md) has every path, event, error code and header.

**A charge:** payment-service claims the payment and records a `pending` attempt, commits, and only then asks the vault,
holding no database connection. The vault sends the card to the network, erases it, and the outcome is recorded. No
answer within 8 seconds makes the attempt `unknown`; reconciliation-service then asks the network what became of it. If
payment-service dies in between, a sweeper turns the attempt into `unknown` after a minute, and the same path settles it.

## The choices (in short)

Each is the lesson's tested answer; [ORIGIN.md](ORIGIN.md) has the assumptions and when to switch.

| Concern | Kept | Lesson |
|---|---|---|
| Merchants' requests | signed, good for 5 minutes and one use | episode 2 |
| Card numbers | encrypted in the browser for the vault, erased after one charge | episode 3 |
| The same charge twice | a conditional claim and an idempotency key, in one transaction | episode 4 |
| The network call | after the commit, with no connection held | episode 5 |
| Audit trail | Debezium reads the write-ahead log, so a change made in psql is in it too | episode 6 |
| A lost answer | unknown until the network is asked; never charged again meanwhile | episode 7 |
| Dying mid-charge | the sweeper, with the settlement file behind it | episode 8 |
| Telling merchants | stored deliveries from the change stream, retried with backoff | episode 9 |
| Money | double entry, append-only; the database refuses an unbalanced journal | episode 10 |

## Production defaults

- Config from environment variables only ([`.env.example`](.env.example)); `run.sh` generates every secret into `.env`.
- Errors are ProblemDetails with a `code`; bad input is named, never repeated back.
- Liveness, readiness and Prometheus on a management port of each service's own; JSON logs with the trace id; traces to
  Jaeger, where one trace runs from the request through the inquiry that settled it.
- Every timeout is a deadline for the whole call: the network 8 s, the vault 10 s, the gateway 15 s, the shop 20 s.
- Waiting is bounded. Each service works on so many requests at once (128 to 300) and refuses one more with 503 `busy`
  before anything is written down; a request waits 1 s for a database connection. With Postgres gone for 35 s at 20 new
  customers a second, the app used to run out of heap; now it refuses them clearly and is back within seconds.
- A container that crashes is started again; one that is stopped or killed from outside stays down.
- Background jobs are claimed with leases, so more than one instance of a service may run.
- Keys at rest are encrypted (AES-GCM). Logs of the vault mask anything that looks like a card number.

## Ports and memory

| Port | |
|---|---|
| 31100 | gateway: dashboard, `/api`, `/v1` |
| 31140 | demo shop |
| 31120 / 31121 / 31122 | Postgres / Redis / Kafka |
| 31130 / 31131 | Jaeger UI / OTLP |
| 31101–31104, 31141 | the services and the card network (`bootRun` only) |
| 31142 | Kafka Connect's REST API (`run.sh infra` only) |
| 31150–31156 | management ports (inside the compose networks) |
| 31190 | Vite dev server |

| Container | `mem_limit` | JVM heap | In use (measured) |
|---|---|---|---|
| gateway | 512m | 192m | 296 MiB |
| payment-service | 512m | 224m | 255 MiB |
| card-vault | 448m | 160m | 225 MiB |
| reconciliation-service | 384m | 160m | 238 MiB |
| webhook-service | 384m | 160m | 257 MiB |
| card-network (stand-in) | 352m | 128m | 221 MiB |
| demo-shop (stand-in) | 352m | 128m | 225 MiB |
| postgres | 512m | – | 148 MiB |
| kafka | 768m | 384m | 412 MiB |
| connect (Debezium) | 1024m | 384m | 639 MiB |
| redis | 64m | – | 12 MiB |
| jaeger | 384m | – | 53 MiB |
| **Total** | **5.6 GB of limits** | | **2.91 GiB in use** |

Measured with `docker stats` right after all eight journeys, on 2026-12-18 (Docker Desktop, 13 GB). `up` took
62 s on an empty database with the image builds, and 19 s with `--no-build` (Gradle and the base images were cached).

## Development

```bash
./run.sh infra                                          # Postgres, Redis, Kafka, Kafka Connect, Jaeger
set -a; . ./.env; set +a
export DEMO_NETWORK_URL=http://localhost:31141 DEMO_SHOP_URL=http://localhost:31140 SESSION_COOKIE_SECURE=false \
       PAYMENTS_SEED_DEMO_MERCHANTS=true WEBHOOKS_ALLOWED_HOSTS=localhost:31140
./gradlew -p showcase :payment-system:card-network:bootRun     # from the repo root; each service in its own terminal
cd ui && npm run dev                                           # http://localhost:31190
```

Tests: `./gradlew -p showcase :payment-system:<module>:build`. Each service has unit tests and integration tests against
real Postgres, Kafka and Redis; `e2e-tests` checks the contracts and runs the main flow once through every service.
Two tests of the card fields and the checkout page in a browser run only with `BROWSER_TESTS=true`. The
user journeys are Playwright specs in [`qa/`](qa/README.md), from [ACCEPTANCE.md](ACCEPTANCE.md).

## Known limits

**Not in the product**
- No refunds, disputes, fees, payouts or saved cards. Merchants are onboarded by an operator's API call, without a
  screen, and can't rotate their keys. Dashboard users come from configuration.
- The card network speaks JSON, not ISO 8583.

**Security, locally**
- Plain HTTP between services, and encryption keys in the environment rather than an HSM or a KMS.
- Redis keeps nothing on disk. A restart signs everyone out, and a captured request could be replayed until
  it is 5 minutes old; a charge with its idempotency key still can't happen twice.
- Browsers keep cookies per host, not per port ([RFC 6265](https://www.rfc-editor.org/rfc/rfc6265.html#section-8.5), sections
  8.5 and 8.6). Any other server on `localhost` that you visit while signed in is sent the
  dashboard's session cookie, and could act with it until you sign out. Its page can't make changes by itself (it can't send the
  CSRF header), but it can plant cookies: its own session, so that the dashboard shows somebody else's account until you sign in
  again, or a wrong `XSRF-TOKEN`, so that every change, the sign-out too, is refused until you clear the cookies. So run
  nothing on `localhost` that you don't trust; the demo shop is on `127.0.0.1` for this reason. In production the dashboard
  needs a host of its own.
- The gateway keeps merchants' keys for 30 seconds, so a disabled one works that much longer.
- An erased card's ciphertext can stay in the write-ahead log and in dead rows until Postgres reuses them.

**When things are down**
- With Redis down or standing still, nobody is let in: signed requests and the dashboard get a 503 until it answers again.
- While the change stream is down, payments work, but the history, webhooks, inquiries and the balance wait for it. Past
  512 MB of write-ahead log (about 48 minutes at 25 payments per second) Postgres drops the slot, and the history has
  a gap.
- Settlement compares the payments it knows from the change stream. A payment whose changes arrive after its day's run
  is missed by it: after an outage, run that day again.
- A nightly settlement run that failed or was missed isn't retried by itself; the dashboard shows it, and the operator
  runs it again.
- A charge that is already recorded when card-vault or the network turns it away (their databases just gone, say) isn't
  failed at once: it is `unknown` until an inquiry finds that nothing was charged, about 20 seconds, and the customer can
  then pay again.
- If card-vault were overloaded, it would turn new cards away before charges that are already recorded; a merchant who
  floods the API takes places from the others, since the limits aren't per merchant.
- With a slow database, a charge could take longer than the gateway's 15 seconds. The attempt is recorded all the same.

**Smaller ones**
- If a settlement run and an inquiry settle the same charge at the same moment with different verdicts, it shows as a
  `settled_differently` discrepancy.
- An attempt settled by an inquiry no longer says how many seconds the network was waited for.
- The ledger's totals are summed on every read: fine for this data, a stored balance per day for much more.
- A change webhook-service can't read is logged as an error and skipped.
- The network stand-in and Jaeger share a network with card-vault, since compose has no one-way links. The vault's ports
  aren't bound there, so neither can call it.
- Jaeger keeps the newest 5,000 traces: under load, minutes.
- Faults waiting at the card network are forgotten when it restarts.

## Lesson and sources

- Lesson module: [`system-designs/payment-system`](../../system-designs/payment-system/README.md), with its episodes,
  contracts, measurements and sources.
- [ORIGIN.md](ORIGIN.md): what was kept, dropped and fixed. [PLAN.md](PLAN.md): the plan this was built from, with the
  documentation it was checked against.
