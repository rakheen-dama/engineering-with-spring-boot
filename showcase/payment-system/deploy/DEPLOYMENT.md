# Deploying Copperbell (the payment-system showcase)

How the payment-system showcase runs on Kubernetes. The local plan is **installed and verified** on the k3d cluster
`showcase` (`showcase/k3d`). The production plan is **documented only**: nothing in this repository deploys anywhere but
that local cluster.

| File | What it is |
|---|---|
| `helm/payment-system/` | The app chart: gateway, payment-service, card-vault, reconciliation-service, webhook-service, Kafka Connect with Debezium, and the two stand-ins when `standIns.enabled`. Installs no data store. |
| `helm/payment-system-data/` | Local only: two CloudNativePG clusters (the card vault's apart), a single-node Strimzi Kafka with the two change topics, the network policies in front of them, and every Secret the app chart reads. |
| `values-valkey.yaml` | Local only: the cache, the official Valkey chart (1.1.1, Valkey 9.2.2) as a release of its own. |
| `values-local.yaml` | The app chart on k3d (installed). |
| `values-production.yaml` | The app chart in production (documentation; placeholders in `<ANGLE_BRACKETS>`). |
| `k3d.sh` | The local commands as one script: `up [--replace] [--no-build]`, `down`, `reset`, `status`. |

> **Before production.** `values-production.yaml` is not deployable as it is:
> 1. **The dashboard's accounts.** Three fixed users with passwords from the environment. Replace them with the company's
>    identity provider (OIDC), with roles and a second factor, above all for the operator.
> 2. **Encryption keys.** The vault's data key and the two secrets keys are environment variables. They belong in a KMS or
>    an HSM, with envelope encryption. Only the vault's can be changed today (runbook).
> 3. **The card network.** card-vault and reconciliation-service speak the stand-in's JSON. A real acquirer needs an
>    adapter, its certification and its settlement format.
> 4. **Encryption between pods.** Calls inside the namespace are plain HTTP, the card number's last hop before the
>    network's included when an adapter runs in the cluster. Use a service mesh with mutual TLS, or certificates per service.
> 5. **PCI DSS.** Card numbers pass through card-vault. Its scope has to be assessed by a qualified assessor; a namespace,
>    a database server and a network of its own make that scope small, they don't replace the assessment.
> 6. **One slow or greedy merchant.** The request limits are per pod, not per merchant. Add a rate limit at the edge.

## Architecture

```mermaid
flowchart LR
  subgraph edge[envoy-gateway-system]
    EG[Gateway 'showcase'<br/>Envoy, *.localhost:80]
  end
  subgraph ns[namespace showcase-payment-system]
    GW[gateway<br/>UI, /api, /v1]
    GW --- VK[(Valkey<br/>sessions, nonces)]
    GW --> P[payment-service]
    GW --> V[card-vault]
    GW --> R[reconciliation-service]
    GW --> W[webhook-service]
    P --> V
    P -- registers the connector --> C[connect<br/>Debezium]
    P --- PG[(payments-pg)]
    R --- PG
    W --- PG
    V --- VPG[(vault-pg)]
    PG -- write-ahead log --> C --> K[(Strimzi Kafka)]
    K --> R
    K --> W
    R -- verdicts --> P
    subgraph world[stand-ins, local only]
      N[card-network]
      S[demo-shop]
    end
    V --> N
    R --> N
    W -- webhooks --> S
    S -- signed requests --> GW
  end
  subgraph obs[observability]
    J[Jaeger]
  end
  B[Dashboard users] -- payment-system.localhost:38080 --> EG --> GW
  X[Customers] -- demo-mugs.localhost:38080 --> EG --> S
  ns -. OTLP .-> J
```

- **Entry:** two `HTTPRoute`s on two hosts. `payment-system.localhost` goes to the gateway service, `demo-mugs.localhost` to
  the stand-in shop. The shop is a merchant's site, so it must not share the dashboard's host, whose session cookie it
  would be sent; the chart refuses to render if they are equal. Browsers take each `*.localhost` name as a secure
  context, which the card fields' encryption in the browser needs. Every actuator is on a management port (8081) that no
  route reaches.
- **NetworkPolicies:** made from the `calls` lists in `values.yaml`, for both ends of every call, and closed otherwise. The
  data chart adds the same from the data stores' side, so that a pod without any policy is kept out too. What it comes to:
  - card-vault can be called by the gateway and payment-service only. It reaches its own database server, the card
    network, DNS and the trace collector, and nothing else, the internet included.
  - Kafka Connect's REST API has no login. Only payment-service can reach it.
  - Only webhook-service may call the internet, on any port (merchants may register one), with every private range excluded. Its own check when it
    connects refuses the same addresses: two walls.
  - A list of allowed peers that is needed and empty stops the rendering: Kubernetes would read it as "anywhere".
- **Kafka Connect is a plain Deployment** with Debezium's own image, the one compose runs. payment-service registers the
  connector through Connect's REST API, watches it and restarts it when it fails. Strimzi's `KafkaConnect` would do the same
  work a second way, and needs the plugin as an image of its own. Connect keeps everything in Kafka, so its pod can be
  replaced at any time. It is one pod, replaced by stopping first (`Recreate`): the connector has one task.
- **Probes:** `startupProbe` and `livenessProbe` on `/actuator/health/liveness`, `readinessProbe` on
  `/actuator/health/traffic`: started, and not shutting down. The database and the cache are left out of it on purpose.
  Every pod shares them, so an outage would take all pods out of their Service at once, and callers would get a refused
  connection or the Gateway's bare 503 instead of the app's own answer. `/actuator/health/readiness` still has them: it is
  what `/api/system/health` shows. payment-service also waits, once in its life, for the change stream's first saved
  position, so the very first start needs Kafka Connect.
- **Security:** non-root, read-only root filesystem with emptyDirs, no capabilities, `RuntimeDefault` seccomp, no
  service-account token. No pod gets Kubernetes' variables for every Service (`enableServiceLinks: false`). For Connect that
  is needed: its image turns every variable `CONNECT_*` into a setting, and a Service named `connect` would add several.

## Environments

| | Local (k3d, verified) | Production (documented) |
|---|---|---|
| Cluster | k3d `showcase`, one node, k3s v1.36.8 | Amazon EKS, 3 nodes across 3 AZs |
| Routing | Envoy Gateway v1.10.1, plain HTTP | The platform team's Gateway (TLS terminates there), `pay.example.com`, a host with nothing else on it |
| PostgreSQL | CloudNativePG 1.31, Postgres 18.7: `payments-pg` (five databases) and `vault-pg`, one instance each | Two Amazon RDS for PostgreSQL 18 instances, Multi-AZ, TLS; the vault's in subnets of its own |
| Change stream | Debezium 3.7.1 in one Connect pod, `max_slot_wal_keep_size` 512 MB | The same pod in the cluster. Not MSK Connect: that is managed through an AWS API, and payment-service registers the connector over Connect's own |
| Kafka | Strimzi 1.4, one KRaft node (Kafka 4.4.0), RF 1, `KafkaTopic` resources | Amazon MSK, 3 brokers, RF 3, `min.insync.replicas` 2, SASL/SCRAM over TLS; topics by Terraform |
| Cache | Valkey 9.2.2, 48 MB, `noeviction`, nothing on disk | ElastiCache for Valkey, two nodes in two AZs, TLS and an AUTH token, `noeviction` |
| Secrets | Made once by the data chart, kept on upgrades | AWS Secrets Manager, synced by External Secrets Operator |
| Traces | Jaeger, 100% sampled | OpenTelemetry Collector to the team's backend, 10% sampled |
| Replicas | 1 each | gateway, payment-service, card-vault, webhook-service 2-4 (HPA); reconciliation-service 2; connect 1 |
| Settlement margin | 30 s | 10 min |
| Webhook retries | 12 tries from 5 s, cap 1 h | 15 tries from 30 s, cap 6 h |
| Stand-ins, `/api/demo`, demo merchants, API docs | On | Off |

### Run it locally

```bash
showcase/k3d/platform.sh up                  # once: the cluster and its operators
showcase/payment-system/deploy/k3d.sh up     # images, data stores, app chart; prints the URLs and the sign-ins
showcase/payment-system/deploy/k3d.sh reset  # uninstall everything and delete the namespace (data included)
```

| | |
|---|---|
| Dashboard | http://payment-system.localhost:38080 |
| Demo shop | http://demo-mugs.localhost:38080 |
| Jaeger | http://jaeger.localhost:38080 |

`k3d.sh up` refuses while another showcase app runs (locally or on k3d); `--replace` stops it first. The same by hand, from
this folder:

```bash
../../../gradlew -p ../.. :payment-system:{gateway,payment-service,card-vault,reconciliation-service,webhook-service,card-network,demo-shop}:bootBuildImage
k3d image import -c showcase showcase-payment-system/{gateway,payment-service,card-vault,reconciliation-service,webhook-service,card-network,demo-shop}:latest
alias h='helm --kube-context k3d-showcase -n showcase-payment-system' k='kubectl --context k3d-showcase -n showcase-payment-system'
h upgrade --install payment-system-data helm/payment-system-data --create-namespace
# k3d.sh checks this archive's digest first; a `helm` that reads the address directly doesn't
h upgrade --install valkey https://github.com/valkey-io/valkey-helm/releases/download/valkey-1.1.1/valkey-1.1.1.tgz -f values-valkey.yaml
k wait --for=condition=Ready cluster.postgresql.cnpg.io --all --timeout=300s
k wait --for=jsonpath='{.status.applied}'=true database.postgresql.cnpg.io --all --timeout=120s
k wait --for=condition=Ready kafka.kafka.strimzi.io/payment-system --timeout=300s
k wait --for=condition=Ready kafkatopic.kafka.strimzi.io --all --timeout=120s
k rollout status deployment/valkey --timeout=120s
h upgrade --install payment-system helm/payment-system -f values-local.yaml --wait --timeout 8m
```

### Verified on 2026-12-20

- `helm lint` on both charts (local and production values); `helm template | kubeconform -strict` against Kubernetes 1.36
  and the CRD schemas (datree's CRDs-catalog): 34 app resources with either values file, 29 in the data chart, 6 of Valkey,
  all valid.
- Installed from an empty namespace in 97 s (images already built), every pod ready without a restart.
- **The acceptance journeys: 8 of 8** on that install, and the exploratory checks (races, kills of every service, access,
  sign-out, the UI, a frozen cache). See `../qa/QA.md`.
- **Who reaches whom:** 81 connections tried from inside every kind of pod and from one of nobody's
  (`../qa/exploratory/k3d-network-policy.sh`): the 26 that should open do, the 55 others don't.
- **Two pods of each of Copperbell's services,** one of each pair killed in turn while 10 customers a second paid
  (`k3d-two-pods.mjs`): in two runs 1,216 of 1,219 and 1,247 of 1,247 paid, once each; median 0.2 and 0.3 s, longest 75 s.
  The 3 others were told "failed" and weren't charged: the kill had cut their charge off before it reached the network.
- None of the 25 generated secret values is in any pod's log or in Connect's REST API.

**Memory on k3d** (`kubectl top`, right after the journeys): **3.2 GiB** for the namespace, of 6.2 GiB of limits (3.5 GiB after a later, longer run). The k3d
node used 6.5 GiB in all, with the platform.

| Pod | In use | Limit |
|---|---|---|
| gateway | 292 MiB | 512 MiB |
| payment-service | 240 MiB | 512 MiB |
| card-vault | 218 MiB | 448 MiB |
| reconciliation-service | 242 MiB | 384 MiB |
| webhook-service | 262 MiB | 384 MiB |
| connect | 529 MiB | 1 GiB |
| card-network, demo-shop (stand-ins) | 205 + 225 MiB | 352 MiB each |
| payments-pg, vault-pg | 164 + 71 MiB | 512 + 384 MiB |
| Kafka, its topic operator | 653 + 145 MiB | 1 GiB + 384 MiB |
| Valkey | 13 MiB | 96 MiB |

**Differences from compose:**
- The vault's database is on a server of its own, and Valkey 9.2.2 takes the place of Redis 8.12.1.
- Services listen on 8080, each actuator on 8081. The two change topics are `KafkaTopic` resources (`PAYMENTS_CREATE_TOPICS=false`).
- A killed service is ready again in about 7 to 17 s instead of 4: the probes look every 5 s.
- **It recovers more slowly from an overload.** After the cache had stood still for 60 s at 20 customers a second, some calls
  were refused (503 `busy` or `database-unavailable`) for about 40 s; compose needed about 8 s. Everybody was paid in the
  end, once. Part of the first version's trouble was its CPU limit ("CPU limits" below); the rest wasn't looked into.
- CloudNativePG grants `CONNECT` on a database to nobody but its owner. Debezium's role gets it from the data chart
  (`permissions` in `postgres.yaml`); without it the change stream never starts, and payment-service never gets ready.

## Configuration and secrets

Every value reaches the services as an environment variable from the workload's ConfigMap (`templates/configmaps.yaml`), under
the names of `.env.example`. A changed ConfigMap rolls the Deployments (checksum annotation).

| Secret | Keys | Read by |
|---|---|---|
| `copperbell-db-<database>` (`payments`, `reconciliation`, `webhooks`, `vault`) | `username`, `password` | the database's own service |
| `copperbell-db-payments-cdc` | `username`, `password` | connect |
| `copperbell-cache` | `REDIS_PASSWORD` | gateway |
| `copperbell-vault` | `VAULT_DATA_KEY` | card-vault |
| `copperbell-payments` | `PAYMENTS_SECRETS_KEY` | payment-service |
| `copperbell-webhooks` | `WEBHOOKS_SECRETS_KEY` | webhook-service |
| `copperbell-callers` | one token per caller and callee | each service the keys of its own links only |
| `copperbell-dashboard` | `DASHBOARD_*_PASSWORD` | gateway |
| `copperbell-shop` | `SHOP_SECRET_KEY` | the demo shop, and payment-service to seed its merchant (local only) |
| `copperbell-kafka` | `sasl.jaas.config` | production only: the services that use Kafka, and connect |

Locally the data chart makes them, at random, and keeps them on upgrades. In production External Secrets Operator syncs them
from AWS Secrets Manager. The vault's data key deserves a policy of its own there: card-vault's deployment reads it, and no
person does.

**On RDS**, two things differ for the change stream. Logical replication is switched on by the parameter
`rds.logical_replication` (static: it needs a restart), and Debezium's user is given the role `rds_replication` instead of
the `REPLICATION` attribute ([RDS user guide](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/PostgreSQL.Concepts.General.FeatureSupport.LogicalReplication.html)).
The same page warns that a slot nobody reads can fill the disk: set `max_slot_wal_keep_size`.

## Scaling, and what to watch

| Workload | Scales how | Why it can | Watch |
|---|---|---|---|
| gateway | HPA on CPU, 2-4 | Sessions, nonces and sign-in counts are in the cache | `http_server_requests_seconds`: the share above 500 ms, and 5xx; `api_requests_refused_total` |
| payment-service | HPA on CPU, 2-4 | A charge is claimed by a conditional update and its idempotency key; the sweeper claims with `SKIP LOCKED`. Registering the connector twice changes nothing | refused requests, `hikaricp_connections_pending`, charges `pending` for over a minute |
| card-vault | HPA on CPU, 2-4 | One key pair for all pods, made under a lock | refused charges: they were recorded already |
| webhook-service | HPA on CPU, 2-4 | Deliveries are claimed with leases | oldest pending delivery, consumer lag |
| reconciliation-service | Fixed 2 | Three partitions; inquiries are claimed with leases, one settlement run per day at a time | consumer lag, inquiries out of tries, failed runs |
| connect | Fixed 1 | One connector with one task | the slot's waiting WAL (below) |
| Postgres | Vertical | One writer | connections: up to 4 × 10 + 2 × 8 + 4 × 8 + 3 = 91 on the main server, 4 × 5 = 20 on the vault's; more while pods are replaced |
| Cache | Vertical | – | memory: at `maxmemory` it refuses writes, and the gateway then refuses everybody |

- **card-vault must be able to hold what payment-service can send.** A charge that the vault turns away is already recorded,
  and stays unknown until an inquiry settles it. payment-service works on 256 requests per pod, so 4 pods send at most
  1,024; `values-production.yaml` gives the vault 512 places per pod with at least 2 pods. Change them together.
- **HPA behaviour:** scale-up waits for 180 s of sustained load, so a JVM's start adds no pod; scale-down waits 300 s.
- **Where pods go:** two pods of a service prefer different nodes and zones (`topologySpreadConstraints`, as a wish: a full
  cluster still starts them).
- **Rollouts:** a stopped pod goes on serving for 5 s (`preStopSeconds`), until nobody sends it requests any more. With all
  five services restarted in turn at 10 customers a second, two pods each, one run each on k3d: 4 of about 4,800 calls got a 502
  with it, and 8 without. It isn't zero, and merchants should send a call again with its idempotency key, as they must anyway.
- **Metrics:** the actuators answer the gateway only. `networkPolicy.metrics` names who else may read them; without it
  Prometheus gets nothing, and the SLOs below have no data.
- **Disruption budgets:** `minAvailable: 1` for every workload with two or more pods. Single pods get none, so a node drain
  never blocks; draining connect's node pauses the change stream until the pod is back.

### CPU limits

The pods have CPU requests and memory limits, but **no CPU limit**. With a limit of one CPU each, the first version of this
chart was throttled in 18-26% of the scheduler's periods (gateway, payment-service and card-vault), and it recovered
badly from a 60 s freeze of the cache at 20 customers a second:

| One run each, on k3d | CPU limit 1 | No CPU limit |
|---|---|---|
| Throttled periods: gateway / payment-service / card-vault | 20% / 18% / 26% | none |
| Customers paid in the end | 2,267 of 2,533 | 2,963 of 2,963 |
| Time to the final outcome, median | 24.5 s | 15.7 s |
| Charged twice, or lost | none | none |

The 266 others weren't charged and may pay again. On a shared cluster, requests keep the pods' share when a node is busy;
if the platform's rules demand a limit, start from 2 CPUs and measure.

## SLOs and alerts

| SLO | Target (30 days) | Measured from | Alert |
|---|---|---|---|
| API availability (gateway, `/v1` and `/api`) | 99.95% of requests not 5xx | `http_server_requests_seconds_count{status=~"5.."}` on the gateway | 2% of the budget in 1 h (14.4×), 5% in 6 h (6×) |
| API latency, all but charges | 99% under 500 ms | `http_server_requests_seconds_bucket{le="0.5"}` on the gateway against the count (below) | more than 1% above 500 ms for 15 min |
| Charges get an answer | 99.5% end `succeeded` or `failed` at once, not `unknown` | `transactions` settled by `network` against all | below 98% for 10 min: look at the card network first |
| Unknown charges are settled | 99% within 5 min | `inquiries` still open, by age | any open for over 15 min |
| Change-stream freshness | 99% of changes in the history within 5 s | consumer lag of the two groups; the slot's waiting bytes | lag above 30 s for 10 min |
| Webhooks | 99% of first attempts within 10 s | `deliveries`: due and not attempted | oldest over 1 min for 10 min |

The share of slow calls, for the latency alert:

```promql
1 - sum(rate(http_server_requests_seconds_bucket{le="0.5", uri!~"UNKNOWN|/v1/payment-intents/[{]id[}]/transactions"}[15m]))
  / sum(rate(http_server_requests_seconds_count{uri!~"UNKNOWN|/v1/payment-intents/[{]id[}]/transactions"}[15m])) > 0.01
```

The chart asks the gateway for buckets at 100, 250 and 500 ms, 1 s and 5 s; without that Spring Boot exports counts and sums only. Charges wait for the card network, so they are left out.
`UNKNOWN` is what the gateway refused before it chose a route (a bad signature, `busy`): quick answers that would hide slow ones. The query takes the gateway's series only: add the label your scraper gives it.

**Not a budget, but a page at once:** a payment with two approvals; a ledger whose total isn't zero; a `failed` settlement run;
the slot's waiting WAL above 256 MB, half of what is kept (about 24 minutes at 25 payments a second). Past 512 MB Postgres
drops the slot, and the history has a gap that nothing fills.

**Gap:** the services export HTTP, pool, JVM and Kafka client metrics and the count of refused requests. Nothing exports the
ages above (`inquiries`, `deliveries`, the slot's bytes); until something does, they need a scheduled SQL check. On RDS,
CloudWatch has the slot's lag.

## Runbook

The steps marked † were worked out from the code and the documentation. They have not been rehearsed: do that before relying
on them.

| Task | How |
|---|---|
| Deploy | `helm upgrade --install payment-system helm/payment-system -n copperbell -f values-production.yaml --set image.tag=<GIT_SHA> --wait`. Flyway migrates on start; keep migrations additive (expand, then contract in a later release). |
| Roll back | `helm rollback payment-system <revision> -n copperbell --wait`. Safe while the older release works with the newer schema. |
| Rotate a database or cache password † | The server has to take the new password first, then the Secret, then the pods: `ALTER ROLE … PASSWORD` on RDS, or rotate the AUTH token on ElastiCache (it can accept the old one beside the new). Put it in Secrets Manager; once External Secrets has synced it, `kubectl rollout restart` the service (for Debezium's, connect: the connector's config holds only a placeholder). Between the change on RDS and the restart, open connections go on working and new ones are refused, so do the steps together. |
| Rotate a caller token † | Both ends read the same key, and a service accepts one token per caller. Restart both ends together, in a quiet hour: calls between an old and a new pod get 401 until both have rolled. |
| Rotate the vault's data key † | Change `VAULT_DATA_KEY` and restart card-vault. It makes a new key pair. Cards that were typed but not yet charged can't be read any more: those customers type them again. |
| Rotate `PAYMENTS_SECRETS_KEY` or `WEBHOOKS_SECRETS_KEY` | **Not possible today.** Every merchant's signing key (or every endpoint's secret) is encrypted with it, and there is no re-encryption. Changing it locks out every merchant. Part of moving the keys to a KMS. |
| The change stream is down | Payments go on; history, webhooks, inquiries and balances wait. The dashboard's panel names the cause. Connect down: look at its pod. Connector failed: payment-service restarts it every few seconds, so fix what it complains of (its log). It catches up by itself, as long as the slot's WAL was kept. |
| The slot is lost (`wal_status = lost`) † | The changes since then are gone from the stream, though not from the `payments` database. Scale connect to 0, drop the slot, delete the connector's saved offsets, start connect: Debezium takes a new snapshot, which brings the current state of every row but not the steps in between. Then run the settlement of every affected day again. |
| Postgres fails over (RDS) | The connection pools and the connector reconnect. **Check the slot first in a drill:** AWS describes the standby of a Multi-AZ instance as a synchronous copy, but the pages we read don't say that a logical slot survives the failover. For a Multi-AZ *cluster*, or CloudNativePG with standbys, slots must be synchronised, which needs the connector's `slot.failover=true`; the app doesn't set it yet. |
| Restore the payments database † | Restore `payments` and `reconciliation` **to the same moment**: they share a server, so one point-in-time restore does it. reconciliation-service applies a change only if its WAL position is newer than the last one, so an older `payments` beside a newer `reconciliation` would have its changes ignored. A restored instance has no slot: continue as for a lost one. Then run the settlement of every day since the restore point. Charges that were lost show up as discrepancies, since the network knows them. |
| Restore the vault | Nothing to keep: it holds numbers for minutes. An empty `vault` database works; open checkouts type their cards again. The last four digits of old payments are in `payments`. |
| A settlement run failed or was missed | It isn't retried by itself. Reconciliation → the day → run it again. A second run of a day changes nothing that the first one settled. |
| A discrepancy | Reconciliation → *Mark reviewed* with a note. Nothing in the product moves money; the clearing account shows the open amount until the network settles it. |
| The cache is down | Nobody is let in: signed requests and the dashboard get 503 until it answers. Nothing to repair afterwards but signing in again if its memory was lost. |
| "busy" for minutes | More requests than places. Look for what is slow: the database pools, then the card network. Add pods of payment-service **and** card-vault. |

## Monthly cost estimate (production)

Amazon Web Services, US East (N. Virginia), on-demand, 730 hours a month. **Prices checked on 2026-12-20** in AWS's public
price files, which back the pages linked here; EC2's on 2026-12-17.

| Item | Size | Unit price | Monthly |
|---|---|---|---|
| EKS cluster (standard support) | 1 | $0.10 per hour ([EKS](https://aws.amazon.com/eks/pricing/)) | $73.00 |
| EC2 worker nodes | 3 × m7g.large (2 vCPU, 8 GiB) | $0.0816 per hour ([EC2](https://aws.amazon.com/ec2/pricing/on-demand/)) | $178.70 |
| RDS for PostgreSQL, main | db.m7g.large, Multi-AZ | $0.337 per hour ([RDS](https://aws.amazon.com/rds/postgresql/pricing/)) | $246.01 |
| its storage | 100 GB gp3, Multi-AZ | $0.23 per GB-month | $23.00 |
| RDS for PostgreSQL, vault | db.t4g.medium, Multi-AZ | $0.129 per hour | $94.17 |
| its storage | 20 GB gp3, Multi-AZ | $0.23 per GB-month | $4.60 |
| ElastiCache for Valkey | 2 × cache.t4g.small | $0.0256 per node-hour ([ElastiCache](https://aws.amazon.com/elasticache/pricing/)) | $37.38 |
| Amazon MSK brokers | 3 × kafka.m7g.large | $0.204 per broker-hour ([MSK](https://aws.amazon.com/msk/pricing/)) | $446.76 |
| MSK storage | 3 × 100 GB | $0.10 per GB-month | $30.00 |
| Network Load Balancer | 1, about 1 NLCU | $0.0225 per hour + $0.006 per NLCU-hour ([ELB](https://aws.amazon.com/elasticloadbalancing/pricing/)) | $20.81 |
| NAT gateways (webhooks, the card network) | 3, one per AZ, 100 GB | $0.045 per hour + $0.045 per GB ([VPC](https://aws.amazon.com/vpc/pricing/)) | $103.05 |
| Public IPv4 addresses | 6 (load balancer 3, NAT 3) | $0.005 per hour | $21.90 |
| Secrets Manager | 12 secrets | $0.40 each ([Secrets Manager](https://aws.amazon.com/secrets-manager/pricing/)) | $4.80 |
| KMS | 3 customer managed keys | $1 each ([KMS](https://aws.amazon.com/kms/pricing/)) | $3.00 |
| **Total** | | | **about $1,290** |

**Assumptions:** the few dozen payments a second at peak that the design is for, and far fewer on average; the cluster
dedicated to Copperbell. Three nodes hold the HPAs' maximum (requests of 4.75 CPUs and 9.5 GiB); with one node down, the
two others hold every service's minimum.
**Not priced:** the card network's and acquirer's fees, which would dwarf all of this; PCI assessments; CloudWatch,
the tracing backend and the registry; backups beyond RDS's free retention; a staging environment; per-request charges of
KMS and Secrets Manager.

**Where the money goes:** MSK is a third of it, for a stream that carries little. Cheaper ways, each a trade-off: the smallest
brokers (kafka.t3.small at $0.0456 per hour, about $100 for three), which AWS means for development; Savings Plans and
reserved instances. Putting the vault's database on the main server would save about $99 and give up the isolation it is there for.
