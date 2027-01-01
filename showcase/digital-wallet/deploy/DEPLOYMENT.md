# Deploying Pennywell (the digital-wallet showcase)

How the digital-wallet showcase runs on Kubernetes. The local plan is **installed and verified** on the k3d cluster `showcase`
(`showcase/k3d`). The production plan is **documented only**: nothing in this repository deploys anywhere but that local cluster.

| File | What it is |
|---|---|
| `helm/digital-wallet/` | The app chart: gateway, wallet-service, funding-service, notification-service, and the stand-in when `outsideWorld.enabled` is on. Installs no data store. |
| `helm/digital-wallet-data/` | Local only: a CloudNativePG cluster with a database per service, a one-node Strimzi Kafka with its two topics, the network policies in front of both, and the Secrets the app chart reads. |
| `values-local.yaml` | The app chart on k3d (installed). |
| `values-production.yaml` | The app chart in production (documentation; placeholders in `<ANGLE_BRACKETS>`). |
| `k3d.sh` | The local commands as one script: `up [--replace] [--no-build]`, `down`, `reset`, `status`. |

> **Before production.** `values-production.yaml` is not deployable as it is:
> 1. **There is no sign-in.** An account switcher stands in for one. With these values it is off, and then every call that needs a
>    person is 401. One class in the gateway, `AccountSwitcher`, has to be replaced by one that checks a token.
> 2. **The payment network is a stand-in's own protocol.** A real one needs an adapter, refunds and disputes included.
> 3. **Nothing limits one caller,** and calls between the pods aren't encrypted.
> 4. **`wallet_owner`'s password is in the running wallet-service,** which migrates at its start. Migrations as a Job would end that.
> 5. **The books are read in full at every check,** which stops after 20 s. A large ledger needs daily closing totals.

## Architecture

```mermaid
flowchart LR
  subgraph edge[envoy-gateway-system]
    EG[Gateway 'showcase'<br/>Envoy, *.localhost:80]
  end
  subgraph ns[namespace showcase-digital-wallet]
    GW[gateway<br/>UI, /api, /webhooks] --> W[wallet-service]
    GW --> F[funding-service]
    GW --> N[notification-service]
    F --> W
    W & F & N --> PG[(digital-wallet-pg<br/>a database each)]
    W -- outbox --> K[(Kafka)] --> N
    subgraph world[stand-in, local only]
      O[outside-world]
    end
    F -- charges, payouts --> O
    O -- events, the crowd --> GW
    O --> PG
  end
  P[People] -- digital-wallet.localhost:38080 --> EG --> GW
  ns -. OTLP .-> J[Jaeger]
```

- **Entry:** one `HTTPRoute`, `digital-wallet.localhost` to the gateway service. Every actuator is on a port of its own (8081) that no
  route reaches. The route's timeout is 30 s, above the gateway's own 25 s, so the app's answer comes first. Nothing is retried on the
  way. The stand-in's crowd and events go to the gateway's Service directly, as in compose, so a lunch rush doesn't pass Envoy.
- **NetworkPolicies,** made from the `calls` lists in `values.yaml`, for both ends of every call, and closed otherwise. The stand-in
  reaches the public API and its own database, and no other part of Pennywell. Nobody reaches the internet; in production
  funding-service reaches the network's addresses, and nothing else outside. The data chart adds the same from the
  stores' side. They call nobody but the Kubernetes API (CloudNativePG's instance manager, Strimzi's topic operator, and Kafka, which
  reads its certificates there). A list of allowed peers that is needed and empty stops the rendering: Kubernetes would read it as "anywhere".
- **Probes:** started and not shutting down, without the database. All pods share it, so an outage would take every pod out of its Service,
  and people would get a bare 503 instead of the app's own. `/actuator/health/readiness` has the database: watch that one.
- **Security:** non-root, read-only root filesystem, no capabilities, `RuntimeDefault` seccomp, no service-account token.
- **Stopping:** a pod serves for 5 s more, then finishes what it has begun. funding-service gets 60 s: its worker stops first (up to 22 s),
  then its requests (up to 25 s). Cut off earlier, nothing is lost: every step is repeated under its own key.

### One Postgres

Locally there is one instance. In production there must be a **synchronous** standby, which is what an RDS Multi-AZ instance
[has](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZSingleStandby.html). After a failover to an asynchronous one, payments that
people were told about would be gone. Commits take longer that way, and so does the time a lock is held: the README's payments per
second are one laptop's, not a promise. **A failover was never tried.**

`wallet_owner` owns the ledger's tables and runs the migrations. wallet-service works as `wallet`, which can add entries but not change or delete
them. The migrations grant to a role of that name, so it is called `wallet` everywhere, and must exist before the first start.

## Environments

| | Local (k3d, verified) | Production (documented, never run) |
|---|---|---|
| Cluster | k3d `showcase`, one node, k3s v1.36.8 | Amazon EKS, 3 nodes across 3 AZs |
| Routing | Envoy Gateway v1.10.1, plain HTTP | The platform team's Gateway (TLS terminates there), `pennywell.example.com` |
| PostgreSQL | CloudNativePG 1.31, Postgres 18.7, one instance, `max_connections` 130 | Amazon RDS for PostgreSQL 18, Multi-AZ, TLS with its certificate checked, `max_connections` 300 |
| Kafka | Strimzi 1.4, one KRaft node (Kafka 4.4.0), RF 1, `KafkaTopic` resources | Amazon MSK, 3 brokers, RF 3, `min.insync.replicas` 2, SASL/SCRAM over TLS; topics by Terraform |
| Secrets | Made once by the data chart, kept on upgrades | AWS Secrets Manager, synced by External Secrets Operator |
| Traces | Jaeger, 100% sampled | OpenTelemetry Collector to the team's backend, 10% sampled |
| Pods | 1 each | gateway and wallet-service 2–4 (HPA), funding- and notification-service 2 |
| Longest wait between two questions to the network | 1 min | 1 h |
| Stand-in, `/api/demo`, account switcher, API docs | On | Off |

### Run it locally

```bash
showcase/k3d/platform.sh up                  # once: the cluster and its operators
showcase/digital-wallet/deploy/k3d.sh up     # images, data stores, app chart; prints the URLs
showcase/digital-wallet/deploy/k3d.sh reset  # uninstall everything and delete the namespace (data included)
```

Pennywell is then at http://digital-wallet.localhost:38080, and Jaeger at http://jaeger.localhost:38080. `k3d.sh up` refuses while another
showcase app runs (locally or on k3d); `--replace` stops it first. The same by hand, from this folder:

```bash
../../../gradlew -p ../.. :digital-wallet:{gateway,wallet-service,funding-service,notification-service,outside-world}:bootBuildImage
k3d image import -c showcase showcase-digital-wallet/{gateway,wallet-service,funding-service,notification-service,outside-world}:latest
k() { kubectl --context k3d-showcase -n showcase-digital-wallet "$@"; }; h() { helm --kube-context k3d-showcase -n showcase-digital-wallet "$@"; }
h upgrade --install digital-wallet-data helm/digital-wallet-data --create-namespace
k wait --for=condition=Ready cluster.postgresql.cnpg.io --all --timeout=300s
k wait --for=jsonpath='{.status.applied}'=true database.postgresql.cnpg.io --all --timeout=120s
k wait --for=condition=Ready kafka.kafka.strimzi.io/digital-wallet --timeout=300s
k wait --for=condition=Ready kafkatopic.kafka.strimzi.io --all --timeout=120s
h upgrade --install digital-wallet helm/digital-wallet -f values-local.yaml --wait --timeout 8m
```

To uninstall by hand, delete the topics (`k delete kafkatopic --all --wait`) before `digital-wallet-data`: once Kafka is gone, nobody can finish deleting them.

### What was tried on k3d (2027-01-01, once each)

- `helm lint` with both values files; `helm template | kubeconform -strict` against Kubernetes 1.36 and the CRD schemas (datree's
  CRDs-catalog): 22 app resources with the local values, 24 with production's, 19 in the data chart, all valid.
- **The database's roles,** with the data chart alone: the three migrations ran as `wallet_owner`; `wallet` could not change or delete an entry, switch a trigger
  off, or make a table, temporary or not; no role could connect to another's database.
- **A fresh install** in 2 minutes (images already built, a busy laptop), every pod ready without a restart.
- **The journeys J1, J2, J3, J4 and J8: 5 of 5 in one run.** The ledger's own check afterwards: 232 movements, all in balance, and in agreement with the network.
- **Idempotency keys through the Gateway** (`../qa/exploratory/keys.mjs`): all checks passed. Two `Idempotency-Key` headers arrive as two and are refused; joined
  by a comma they would have been one valid key.
- **Who reaches whom** (`../qa/exploratory/k3d-network-policy.sh`): 98 connections, 38 that should open do, 60 others don't, and every closed address was
  opened by somebody who may.
- **An upgrade** (30 s) that changed the configuration of every service and made them check Postgres' certificate (`verify-full`, the CA mounted), **and its
  rollback** (26 s). The books were right after both.
- `k3d.sh down` in 18 s. It left an empty namespace: no pod, volume, Secret or topic.

**What was not tried on k3d,** because the laptop has no room for it: more than one pod of anything, pods or stores that are killed or frozen, a rollout under load, a crowd through the
Gateway, a failover, and the production values. J5, J6 and J7 kill services and Kafka: they passed on compose, where services were
also killed again and again and Postgres was frozen under load (`../qa/QA.md`). **Two instances of a service have not run anywhere yet.** "Scaling" below says why they should be safe; that was read in the code.

**Memory** (`kubectl top`, right after the journeys): **2.1 GiB** for the namespace, of 4.0 GiB of limits. The k3d node used 4.7 GiB in all, with the platform.

| Pod | In use | Limit |
|---|---|---|
| gateway | 249 MiB | 448 MiB |
| wallet-service | 261 MiB | 512 MiB |
| funding-service | 234 MiB | 448 MiB |
| notification-service | 251 MiB | 384 MiB |
| outside-world (stand-in) | 228 MiB | 384 MiB |
| digital-wallet-pg | 220 MiB | 512 MiB |
| Kafka, its topic operator | 592 + 142 MiB | 1 GiB + 384 MiB |

**Differences from compose:** every service listens on 8080, its actuator on 8081. No store has a port on the host. Policies take the place of the two
networks. The topics are resources. Envoy resolves `..` in a path before the app sees it; on compose the app refuses it itself.

## Configuration and secrets

Every value reaches the services as an environment variable from the workload's ConfigMap (`templates/configmaps.yaml`), under the names
of `.env.example`. A changed ConfigMap rolls the Deployments (checksum annotation).

| Secret | Keys | Read by |
|---|---|---|
| `pennywell-db-wallet`, `pennywell-db-wallet-owner` | `username`, `password` | wallet-service |
| `pennywell-db-funding`, `pennywell-db-notification` | `username`, `password` | the database's own service |
| `pennywell-callers` | one token per caller and callee, all different | each service the keys of its own links only |
| `pennywell-network` | `NETWORK_WEBHOOK_SECRET` | funding-service (locally also the stand-in) |
| `pennywell-db-outside` | `username`, `password` | the stand-in (local only) |
| `pennywell-kafka` | `sasl.jaas.config` | production only: wallet-service, notification-service |

Locally the data chart makes them, at random. In production External Secrets Operator syncs them from AWS Secrets Manager. The CA's certificates, which
are public, are in the ConfigMap that `database.caConfigMap` names, under the key `ca.pem`. (`sslmode=require` would encrypt, but take any server's certificate.)

## Scaling, and what to watch

| Workload | Scales how | Why two should be safe (from the code) | Watch |
|---|---|---|---|
| gateway | HPA on CPU (70%), 2–4 | It keeps nothing | 5xx, `api_requests_refused_total` |
| wallet-service | HPA on CPU (70%), 2–4 | Locks and keys are Postgres'. The outbox relay and the ledger check each hold an advisory lock | `hikaricp_connections_pending` |
| funding-service | Fixed 2: it waits for the network, which CPU doesn't show | Rows are claimed with `SKIP LOCKED` and put off before anybody is asked; each step has its own key | open cash-outs, by age |
| notification-service | Fixed 2: three partitions | One consumer group; the movement's id is the primary key | consumer lag |
| outside-world | Never more than one | **Not safe:** a starting copy ends the other's runs, so it is stopped before it is replaced | – |
| Postgres | Vertical | One writer | connections, lock waits |

- **Connections:** per service (most pods + 1 new + as many that are leaving) × its pool, and 20 for others. Production 180 + 50 + 25 + 20 = 275 of 300, here 130 of 130. This is
  the worst case worked out, not measured. The chart refuses to render values that could ask for more.
- **The gateway must not outgrow the others.** Each of its pods may have 120 requests at one service, and two pods of wallet- or funding-service take 2 × 256: 4 × 120 fit. notification-service takes 128 a pod, so two of them can be too few for four full gateways: then the bell says `busy`, and payments go on.
- **HPA:** scale-up waits for 180 s of sustained load, so a JVM's start adds no pod. `minAvailable: 1` wherever there are two pods.
- **No CPU limits,** only requests (`../../payment-system/deploy/DEPLOYMENT.md`, "CPU limits").
- **Metrics:** `networkPolicy.metrics` names who may read the actuators. Without it Prometheus gets nothing.

## SLOs and alerts

These are proposals. No target was tested over time.

| SLO | Target (30 days) | Alert |
|---|---|---|
| People are served | 99.9% of requests not 5xx and not refused | 2% of the budget in an hour (14.4×), and still going on; or no pod of a service reports anything for 2 min |
| Payments are quick | 99% under 500 ms | more than 1% slower for 10 min |
| People are told | – | more than 1,000 movements behind for 5 min |

Tried with `promtool test rules` (Prometheus 3.17.0, 2027-01-01): silent when all is well, and each fires on its own trouble. The labels are the running app's;
`namespace` and `service` (the workload's name) are the scraper's.

```yaml
groups:
  - name: pennywell
    rules:
      # The share of requests that weren't served. `busy` from the gateway's own limit is counted apart: it is said before a request is measured.
      - record: pennywell:unserved:ratio5m
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="pennywell", service="gateway", status=~"5.."}[5m]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="pennywell", service="gateway"}[5m])))
            / (sum(rate(http_server_requests_seconds_count{namespace="pennywell", service="gateway"}[5m])) + sum(rate(api_requests_refused_total{namespace="pennywell", service="gateway"}[5m])))
      - record: pennywell:unserved:ratio1h
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="pennywell", service="gateway", status=~"5.."}[1h]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="pennywell", service="gateway"}[1h])))
            / (sum(rate(http_server_requests_seconds_count{namespace="pennywell", service="gateway"}[1h])) + sum(rate(api_requests_refused_total{namespace="pennywell", service="gateway"}[1h])))
      - alert: PennywellNotServing           # 2% of the month's budget in an hour
        expr: pennywell:unserved:ratio1h > 14.4 * 0.001 and pennywell:unserved:ratio5m > 14.4 * 0.001
        labels: { severity: page }
      - alert: PennywellServiceGone          # no pod of it reports anything: the other rules are silent about it then
        expr: |
          absent(api_requests_refused_total{namespace="pennywell", service="gateway"})
            or absent(api_requests_refused_total{namespace="pennywell", service="wallet-service"})
            or absent(api_requests_refused_total{namespace="pennywell", service="funding-service"})
            or absent(api_requests_refused_total{namespace="pennywell", service="notification-service"})
        for: 2m
        labels: { severity: page }
      - alert: PennywellPaymentsSlow
        expr: |
          1 - sum(rate(http_server_requests_seconds_bucket{namespace="pennywell", service="gateway", method="POST", uri="/api/transfers", le="0.5"}[15m]))
            / sum(rate(http_server_requests_seconds_count{namespace="pennywell", service="gateway", method="POST", uri="/api/transfers"}[15m])) > 0.01
        for: 10m
        labels: { severity: page }
      - alert: PennywellWaitsForPostgres     # requests that wait for one of a pod's connections
        expr: max by (service) (hikaricp_connections_pending{namespace="pennywell"}) > 10
        for: 2m
        labels: { severity: page }
      - alert: PennywellNotificationsBehind  # money still moves; people are told late
        expr: sum(kafka_consumer_fetch_manager_records_lag{namespace="pennywell", topic="wallet.movements"}) > 1000
        for: 5m
        labels: { severity: ticket }
```

**Page at once on two log lines,** both at level ERROR: `THE LEDGER DOESN'T ADD UP` (wallet-service) and `the books don't agree with the network` (funding-service).
**Gap:** they have no metric, and neither have the cash-outs that need a person or the age of the oldest outbox row. Until they do, ask the tables on a schedule.

## Runbook

Define both commands first, with the cluster and the namespace in them. In production:

```bash
k() { kubectl --context <CLUSTER> -n pennywell "$@"; }; h() { helm --kube-context <CLUSTER> -n pennywell "$@"; }
```

On k3d they are the two in "Run it locally". The steps marked ✓ were tried on k3d with the local values (2027-01-01). **The others were worked out from the code and the documentation:
rehearse them before relying on them.**

**Every `h upgrade` names the image that should run,** `--set image.tag=<GIT_SHA>`: in production's values file the tag is a placeholder, and no pod can start with it.

| Task | How |
|---|---|
| Before the first install | On the database server: the roles, databases and grants of `../postgres/init.sh`, without `outside`. RDS's master user isn't a superuser: before each `CREATE DATABASE … OWNER <owner>` it needs `GRANT <owner> TO <master>`. The cluster must enforce NetworkPolicies and have a Metrics Server: on EKS the network plugin does the first only with [`enableNetworkPolicy`](https://docs.aws.amazon.com/eks/latest/userguide/cni-network-policy-configure.html), and the [Metrics Server](https://docs.aws.amazon.com/eks/latest/userguide/metrics-server.html), which the HPAs need, isn't installed. The Secrets. The topics `wallet.movements` (7 days) and `wallet.movements.dlt` (30 days), 3 partitions each. The ConfigMap with Amazon's CAs: download [`global-bundle.pem`](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/UsingWithRDS.SSL.html), then `k create configmap pennywell-db-ca --from-file=ca.pem=global-bundle.pem`. |
| Deploy ✓ | `h upgrade --install digital-wallet helm/digital-wallet -f values-production.yaml --set image.tag=<GIT_SHA> --wait`. Flyway migrates on start; keep migrations additive (expand, then contract in a later release). |
| Roll back ✓ | `h rollback digital-wallet <revision> --wait`. Safe while the older release works with the newer schema. |
| Change the number of pods | In the values file, then `h upgrade` as under *Deploy*, with the tag that runs now. After a `k scale` Helm may refuse the next upgrade (`../../scaling-reads/deploy/DEPLOYMENT.md`, "Runbook"). |
| Rotate a database password ✓ | The new one into the Secret, then `k rollout restart deployment/<service>`. On k3d CloudNativePG gives it to the role by itself; in production `ALTER ROLE … PASSWORD` first. In between new connections are refused, so do the steps together. |
| Rotate a caller token ✓ | The new one into `pennywell-callers`, then `k rollout restart` both ends together. Until both have rolled, calls between an old and a new pod are 401, which funding-service takes as "no answer" (read in the code): nothing is given back or declared lost. |
| Close Pennywell | `k scale deployment/gateway --replicas=0`. People get the Gateway's 503; what has begun still settles. To open again: `k scale deployment/gateway --replicas=2`. At 0 the HPA [pauses](https://kubernetes.io/docs/concepts/workloads/autoscaling/horizontal-pod-autoscale/#implicit-maintenance-mode-deactivation) and afterwards takes over again, and an `h upgrade` in between leaves it closed. That holds for gateway and wallet-service, which have an HPA: the chart states no number of pods for them, so an upgrade alone never brings them back from 0. On k3d there is no HPA and the chart does state it, so there every `h upgrade` opens it again. (✓ with a stand-in Deployment and HPA on k3d, 2027-01-01, not with Pennywell.) |
| **The ledger doesn't add up** | Close Pennywell first. The check's result (`ledger_checks` in `wallet`) names the movements and accounts. Nobody corrects an entry by hand: find the cause before opening again. |
| **We don't agree with the network** | Books lists each difference with its reference and why. Unexplained money needs a person; the rest settles by itself. |
| **Restore Postgres** | All databases to **one** moment, never one alone; they share a server, so one point-in-time restore does it. Closing isn't enough here: three services would go on writing. Stop all four, `k scale deployment/{gateway,wallet-service,funding-service,notification-service} --replicas=0`, and wait until their pods are gone: `k wait --for=delete pod -l app.kubernetes.io/part-of=digital-wallet --timeout=90s`. If that times out, something still writes: don't go on. Restore, put the new address into `database.host`, and `h upgrade` as under *Deploy*, which brings back funding- and notification-service. Then `k scale deployment/wallet-service --replicas=2`. The gateway stays closed for now. **The network remembers more than we do now:** a cash-out that it paid after that moment is unknown here, its money is back in the balance, and the same request sent again would pay it a second time. So compare with the network, let a person settle what we don't know, and only then open the gateway. **Notifications don't go back with the rest:** Kafka keeps its place, so a movement that was on its way at that moment may have none, and one may tell of a movement that the restore undid. The ledger is right either way, and so is each person's history. To find them, compare the ids in `wallet`'s `movements` with `movement_id` in `notification`'s table, and put them right by hand. Moving Kafka's place back alone doesn't help: it would also tell of everything that was undone. |
| Postgres failed over | With a synchronous standby nothing to do: the pools reconnect, and people repeat with their keys. If commits may have been lost: as after a restore. |
| Kafka is down | Money still moves and notifications wait in the outbox (J7, on compose). Nothing to repair. |
| The network is silent | Cash-outs stay `unconfirmed` with the money on hold, and the worker goes on asking (J4). Don't give anything back by hand: the payout may have gone through. |
| A pod doesn't start | `k logs deployment/<service>`. Without Postgres, Flyway fails and the pod is restarted with growing pauses. A missing or repeated caller token stops it too. |
| "busy" for minutes | Look for what is slow first: waiting connections, then the network. More wallet-service pods don't help when Postgres is the end of it. |

## Monthly cost estimate (production)

Amazon Web Services, US East (N. Virginia), on-demand, 730 hours a month, **checked on 2027-01-01** in AWS's public price files, which back the
pages linked here.

| Item | Size | Unit price | Monthly |
|---|---|---|---|
| EKS cluster (standard support) | 1 | $0.10 per hour ([EKS](https://aws.amazon.com/eks/pricing/)) | $73.00 |
| EC2 worker nodes | 3 × m7g.large (2 vCPU, 8 GiB; Arm, so the images must be built for arm64) | $0.0816 per hour ([EC2](https://aws.amazon.com/ec2/pricing/on-demand/)) | $178.70 |
| RDS for PostgreSQL | db.m7g.large, Multi-AZ | $0.337 per hour ([RDS](https://aws.amazon.com/rds/postgresql/pricing/)) | $246.01 |
| its storage | 100 GB gp3, Multi-AZ | $0.23 per GB-month | $23.00 |
| Amazon MSK brokers | 3 × kafka.m7g.large | $0.204 per broker-hour ([MSK](https://aws.amazon.com/msk/pricing/)) | $446.76 |
| MSK storage | 3 × 100 GB | $0.10 per GB-month | $30.00 |
| Network Load Balancer | 1, about 1 NLCU | $0.0225 per hour + $0.006 per NLCU-hour ([ELB](https://aws.amazon.com/elasticloadbalancing/pricing/)) | $20.81 |
| NAT gateways (funding-service to the network) | 3, one per AZ, 100 GB | $0.045 per hour + $0.045 per GB ([VPC](https://aws.amazon.com/vpc/pricing/)) | $103.05 |
| Public IPv4 addresses | 6 (load balancer 3, NAT 3) | $0.005 per hour | $21.90 |
| Secrets Manager | 7 secrets | $0.40 each ([Secrets Manager](https://aws.amazon.com/secrets-manager/pricing/)) | $2.80 |
| KMS | 1 key, which MSK [asks for](https://docs.aws.amazon.com/msk/latest/developerguide/msk-password-tutorial.html) | $1 each ([KMS](https://aws.amazon.com/kms/pricing/)) | $1.00 |
| **Total** | | | **about $1,150** |

**Assumptions:** the cluster is Pennywell's alone. Three nodes hold the HPAs' maximum (requests of 3 CPUs and 5.4 GiB); with one node down, the two others still
do. **Which traffic these sizes carry hasn't been measured.**
**Not priced:** the network's fees, CloudWatch, the tracing backend and the registry; backups beyond RDS's free retention; data transfer out; an identity provider; a
staging environment; per-request charges of KMS and Secrets Manager.

**Where the money goes:** two fifths of it is MSK, for a stream that only tells people what happened. A Kafka that the company already runs, or smaller brokers, is the first saving.
