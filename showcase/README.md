# Showcase

The **final, best version** of each system design and engineering pattern in this repo:
only the approach the lessons concluded is right, built the way a team would ship it, with
a React UI and a Kubernetes deployment plan. The lesson modules next door show *how we got
here*; this folder shows *where we ended up*.

- Runs **locally** with one command per app. Not built by CI, never deployed.
- Each app links back to the lesson module (and the episodes) behind every choice it makes.

## Apps

See [`catalog.yaml`](catalog.yaml) for status and ports.

| App | From | Status |
|---|---|---|
| Webhooks: a delivery system (pilot) | `system-designs/webhooks` | 🟢 done ([app](webhooks/README.md)) |
| Payment system | `system-designs/payment-system` | 🟢 done ([app](payment-system/README.md)) |
| Digital wallet | `system-designs/digital-wallet` | 🟡 runs locally ([app](digital-wallet/README.md)); Kubernetes later |
| YouTube: upload, process, stream | `system-designs/youtube` | 🟡 runs locally ([app](youtube/README.md)); Kubernetes later |
| Top K: what the libraries lend most | `system-designs/top-k` | 🟡 runs locally ([app](top-k/README.md)); Kubernetes later |
| Strava: record, follow, compare | `system-designs/strava` | 🟢 done ([app](strava/README.md)) |
| Uber: a driver for every rider | `system-designs/uber` | 🟡 runs locally ([app](uber/README.md)); Kubernetes later |
| News aggregator | `system-designs/news-aggregator` | ⚪ planned |
| Ticket booking | `engineering-patterns/contention` | 🟢 done ([app](contention/README.md)) |
| Report exports | `engineering-patterns/long-running-tasks` | ⚪ planned |
| Chat rooms | `engineering-patterns/real-time-updates` | ⚪ planned |
| File uploads | `engineering-patterns/blob-storage` | ⚪ planned |
| Order fulfilment | `engineering-patterns/multi-step-processes` | ⚪ planned |
| Product catalogue | `engineering-patterns/scaling-reads` | 🟡 runs locally ([app](scaling-reads/README.md)); Kubernetes later |
| Likes and engagement | `engineering-patterns/scaling-writes` | ⚪ planned |

## Running an app

One app runs at a time. The easiest way is the **dashboard**
(`http://127.0.0.1:31000`), which shows what's running and starts or stops any app from the
catalogue. From the command line:

```bash
cd showcase/<app>
./run.sh up            # refuses if another showcase app is running; --replace stops it first
./run.sh down
```

The running app is always at `http://localhost:31100`.

Needs Docker, a JDK 17+ for Gradle (the build uses Java 25), and Node for the UI build.
Deployment plans live in each app's `deploy/` and are verified on a local k3d cluster.
