# Deploying Dueslip (the top-k showcase)

How the top-k showcase runs on Kubernetes. The local plan is **installed and tried** on the k3d cluster `showcase`
(`showcase/k3d`). The production plan is **documented only**: nothing in this repository deploys anywhere but that local cluster.

| File | What it is |
|---|---|
| `helm/top-k/` | The app chart: gateway, loan-ingest, loan-counter, top-titles, and the stand-in when `desks.enabled` is on. Installs no data store. |
| `helm/top-k-data/` | Local only: a CloudNativePG cluster with TimescaleDB (four shards and the stand-in's database), a one-node Kafka, the network policies in front of the stores, and the Secrets the app chart reads. |
| `../postgres/Dockerfile` | The image of that Postgres. |
| `values-valkey.yaml` | Local only: the official Valkey chart's values. |
| `values-local.yaml` | The app chart on k3d (installed). |
| `values-production.yaml` | The app chart in production (documentation; placeholders in `<ANGLE_BRACKETS>`). |
| `k3d.sh` | The local commands as one script: `up [--replace] [--no-build]`, `down`, `reset`, `status`. |

> **Before production.** `values-production.yaml` is not deployable as it is:
> 1. **The counting room has no sign-in,** so it is off here. Operators need one, or a way to it that isn't public.
> 2. **A desk's pass never expires,** and nothing makes passes: here the stand-in does. One desk can be blocked (`blockedDesks`).
> 3. **Nothing limits one desk,** and calls between the pods aren't encrypted.
> 4. **That counting stands still has no metric.** Somebody has to ask the board from outside ("SLOs and alerts").

## Architecture

```mermaid
flowchart LR
  subgraph edge[envoy-gateway-system]
    EG[Gateway 'showcase'<br/>Envoy, *.localhost:80]
  end
  subgraph ns[namespace showcase-top-k]
    GW[gateway<br/>UI, /v1, /api] --> LI[loan-ingest<br/>StatefulSet]
    GW --> TT[top-titles]
    LI -- loans --> K[(Kafka 4.2.2)]
    K --> LC[loan-counter]
    LC --> PG[(top-k-pg<br/>loans_0 to loans_3)]
    LC -- lists --> K --> TT --> V[(Valkey)]
    subgraph world[stand-in, local only]
      D[desks]
    end
    D -- loans, with a pass --> GW
    D --> PG
  end
  P[People] -- top-k.localhost:38080 --> EG --> GW
  ns -. OTLP .-> J[Jaeger]
```

- **Entry:** one `HTTPRoute`, `top-k.localhost` to the gateway service. Every actuator is on a port of its own (8081) that no route reaches. The
  route's timeout is 30 s, above the gateway's own limits (6 s for a body, 8 s until an answer begins, 8 s until it ends), so the app's answer comes first.
  Nothing is retried on the way. The desks go to the gateway's Service directly, as in compose, so their loans don't pass Envoy.
- **Envoy keeps idle connections for an hour,** the gateway service for 60 s. A request sent at the moment it hangs up would be lost, so a `BackendTrafficPolicy` makes Envoy
  hang up first, after 30 s (`route.envoyIdleTimeout`).
- **loan-ingest is a StatefulSet.** Its Kafka producers are named after the pod's number (`INGEST_INSTANCE`, from the label `apps.kubernetes.io/pod-index`). A pod that comes back has its old number, and ends at
  once what it had left open; until then nobody's later loans are counted. Two pods with one number would end each other's transactions.
- **NetworkPolicies,** made from the `calls` lists in `values.yaml`, for both ends of every call, and closed otherwise. The stand-in reaches the public API and its
  own database, and no other part of Dueslip. loan-counter is called by nobody; the gateway reads its health. The data chart adds the same from the stores' side. The stores call nobody, except that
  CloudNativePG's instance manager, in Postgres' pod, needs the Kubernetes API. A list of peers that is needed and empty stops the rendering: Kubernetes would read it as "anywhere".
- **Probes.** *Ready* means: started, and not shutting down. Kafka, the cache and Postgres are left out. All pods share them, so an outage would take every pod out of its Service, and desks and
  readers would get a bare 502 instead of the app's own answer. Two exceptions: **loan-ingest and top-titles get their first request only once their producers are open, or they have figures** (the startup
  probe asks that); and loan-counter's readiness says whether it counts, because nobody sends it requests and a rollout should wait for it.
- **Security:** non-root, read-only root filesystem, no capabilities, `RuntimeDefault` seccomp, no service-account token.
- **Stopping:** who is called serves for 5 s more, then finishes what it has begun. loan-counter gets 40 s to write what it has added up. Cut off earlier, nothing is lost: it reads the same loans again.

### Kafka 4.2.2, and not by Strimzi

The other showcase apps have Strimzi run their Kafka. This one doesn't, because of [KAFKA-20734](https://issues.apache.org/jira/browse/KAFKA-20734): killed while transactions are open, Kafka can lose
their commit markers. Every loan here comes in a transaction, and loan-counter reads only up to the oldest open one, so **counting would stand still for good**. That happened on 4.4.0 in 6 of 6 tries, and on 4.2.2 in none of 3 (`../ORIGIN.md`).

Checked on 2027-01-01: the fix is in 4.3.3, 4.4.1 and 4.5.0, and none of them is released. Strimzi 1.4.0, the newest, takes 4.3.0 to 4.3.2 and 4.4.0 only. An older Strimzi takes 4.2.2, but not the 4.4.0 that other
apps on this cluster use. So the data chart has a plain StatefulSet with the image and the settings of compose.

**This ends** when a Strimzi release lists 4.3.3, 4.4.1 or newer. Then use a `Kafka` resource as in `../../digital-wallet/deploy`, and repeat J5 and J7 on compose with that version first.

### Postgres in the cluster, and not RDS

Dueslip's minute and hour rows are hypertables, which need TimescaleDB. It isn't among [the extensions of RDS for PostgreSQL](https://docs.aws.amazon.com/AmazonRDS/latest/PostgreSQLReleaseNotes/postgresql-extensions.html) in any
edition, nor among [Cloud SQL's](https://cloud.google.com/sql/docs/postgres/extensions). So in production CloudNativePG runs Postgres, as it does here. Other ways: Azure's managed Postgres, which has an older TimescaleDB (2.24.0) than was tried here;
TimescaleDB's own cloud; or Postgres' own partitions on RDS, which is a change of code.

- **Our own image.** CloudNativePG has [one with TimescaleDB](https://github.com/cloudnative-pg/postgres-extensions-containers), but with 2.32.0, whose background jobs fail on Postgres 18.7. Ours has 2.32.2, as compose does. Go over to theirs once it has that version.
- **Only Apache-2 features are used.** On k3d `timescaledb.license` is `apache`, which switches everything else off, and the app doesn't notice. The price is an error per shard in Postgres' log, at the install and at each later try (the next was set for an hour later): TimescaleDB's own job
  that clears old job history isn't in that edition. There are no other jobs, so there is next to nothing to clear.
- **The settings are compose's,** read there with `SHOW`. What still differs is CloudNativePG's own: `wal_level`, archiving, `max_worker_processes` 32, TLS.
- **A standby may lag.** Counts, keys and how far was read are one transaction in each shard. If a failover loses the last commits, loan-counter reads those loans from Kafka again. So an asynchronous standby is enough, as long as Kafka
  still has the loans (14 days). **A failover was never tried.**

## Environments

| | Local (k3d, tried) | Production (documented, never run) |
|---|---|---|
| Cluster | k3d `showcase`, one node, k3s v1.36.8 | Amazon EKS, 3 nodes across 3 AZs, and 2 more for Postgres |
| Routing | Envoy Gateway v1.10.1, plain HTTP | The platform team's Gateway (TLS terminates there), `dueslip.example.com` |
| PostgreSQL | CloudNativePG 1.31, Postgres 18.7 with TimescaleDB 2.32.2, one instance, `max_connections` 120 | The same with two instances, backups to S3, its certificate checked, `max_connections` 150 |
| Kafka | `apache/kafka:4.2.2`, one KRaft node, RF 1; the services make the topics | Amazon MSK **4.2.x**, 3 brokers, RF 3, `min.insync.replicas` 2, SASL/SCRAM over TLS; topics by Terraform. Never 4.3.0 to 4.3.2 or 4.4.0 |
| Cache | Valkey 9.2.2, 96 MB, `noeviction`, nothing on disk | ElastiCache for Valkey, one node, `noeviction`, TLS, the user `titles` |
| Secrets | Made once by the data chart, kept on upgrades | AWS Secrets Manager, synced by External Secrets Operator |
| Traces | Jaeger, 100% sampled (the desks' loans 1%) | OpenTelemetry Collector to the team's backend, 10% sampled |
| Pods | 1 each | gateway, loan-ingest and top-titles 2–4 (HPA), loan-counter 2 |
| Opening figures | `../contracts/data/opening.csv` | none, or the network's own file |
| Stand-in, `/api/demo`, counting room, API docs | On | Off |

### Run it locally

```bash
showcase/k3d/platform.sh up          # once: the cluster and its operators
showcase/top-k/deploy/k3d.sh up      # images, data stores, app chart; prints the URLs
showcase/top-k/deploy/k3d.sh reset   # uninstall everything and delete the namespace (data included)
```

Dueslip is then at http://top-k.localhost:38080, and Jaeger at http://jaeger.localhost:38080. `k3d.sh up` refuses while another
showcase app runs (locally or on k3d); `--replace` stops it first. The same by hand, from this folder:

```bash
../../../gradlew -p ../.. :top-k:{gateway,loan-ingest,loan-counter,top-titles,desks}:bootBuildImage
docker build -t showcase-top-k/postgres:18.7-timescaledb-2.32.2 ../postgres
k3d image import -c showcase showcase-top-k/postgres:18.7-timescaledb-2.32.2 showcase-top-k/{gateway,loan-ingest,loan-counter,top-titles,desks}:latest
k() { kubectl --context k3d-showcase -n showcase-top-k "$@"; }; h() { helm --kube-context k3d-showcase -n showcase-top-k "$@"; }
h upgrade --install top-k-data helm/top-k-data --create-namespace
mkdir -p .charts && curl -fsSLo .charts/valkey-1.1.1.tgz https://github.com/valkey-io/valkey-helm/releases/download/valkey-1.1.1/valkey-1.1.1.tgz
echo "89b798eca9e9aac3a7cd5e168bd4c79131210fbcffb10a8548f8ac46665bf106  .charts/valkey-1.1.1.tgz" | shasum -a 256 -c - &&
  h upgrade --install valkey .charts/valkey-1.1.1.tgz -f values-valkey.yaml
k wait --for=condition=Ready cluster.postgresql.cnpg.io --all --timeout=300s
k wait --for=jsonpath='{.status.applied}'=true database.postgresql.cnpg.io --all --timeout=120s
k rollout status statefulset/kafka --timeout=300s
h upgrade --install top-k helm/top-k -f values-local.yaml --set-file openingFigures=../contracts/data/opening.csv --wait --timeout 8m
```

To start over, uninstall all three: an empty Postgres beside an old Kafka or cache gives wrong boards ("Runbook", *Start over*).

### What was tried on k3d (2027-01-01, once each unless it says otherwise)

- `helm lint` with both values files; `helm template | kubeconform -strict` against Kubernetes 1.36 and the CRD schemas (datree's
  CRDs-catalog): 24 app resources with the local values, 25 with production's, 16 in the data chart and 6 of Valkey's, all valid.
- **The database image,** with the data chart alone: TimescaleDB 2.32.2 in the four shards and not in `desks`; the migration and a `drop_chunks` as `counter`, under the licence `apache`; no role
  could connect to another's database; and a shard that was closed by hand stayed closed for a minute, until it was opened by hand.
- **A fresh install:** every pod ready 80 s after the data chart went in, without a restart (importing the images took some minutes more, on a busy laptop).
- **The journeys J1, J2 and J4: 3 of 3 in one run** (3.1 min): 20,000 loans were handed in through the Gateway within 4.0 s. Then **the audit of the shards** (`../qa/exploratory/audit.ts`): all tables agree with each other, each of 2,605 titles is
  on one shard, nothing was set aside, no gap. It was run again at the end.
- **Odd requests through the Gateway** (`../qa/exploratory/qa-handing-in.ts`, twice): a body one byte too large is the app's 413, two `Idempotency-Key` headers are its 400, and so is a body without a length. Each of 134 titles had exactly the loans that were
  taken. The script's one complaint is known from compose: a client's query string is in the traces (`../qa/QA.md`, m4).
- **Who reaches whom** (`../qa/exploratory/k3d-network-policy.sh`): 117 connections, those that should open do, the others don't, and every closed address was opened by somebody who may.
- **An upgrade** (18 s) that made every service restart and the two with a database check Postgres' certificate (`verify-full`, the CA mounted), **and its rollback** (15 s). The board said `live` with the same number of loans after both.
- `k3d.sh down` in 11 s. It left an empty namespace: no pod, volume or Secret.
- **Kafka's pod replaced** (`kubectl rollout restart`) while 20 loans a second came in: nothing lost, no gap. The first version of the chart failed this, because the volume was mounted one folder too high (`../qa/QA.md`, B1).

**What was not tried on k3d,** because the laptop has no room for it: more than one pod of anything, pods or stores that are killed or frozen, a rollout under load, a standby and a failover, a restore, and the production values.
J3 and J5 to J8 stop or kill a part, or close a shard. They passed on compose, where services, Kafka and Postgres were also killed and frozen under load (`../README.md`, "Measured").
How loan-ingest's numbers behave when a node is lost is Kubernetes' documentation, not something seen here.

**Memory** (`kubectl top`, right after the journeys): **2.0 GiB** for the namespace, of 4.1 GiB of limits. The k3d node used 4.4 GiB in all, with the platform.

| Pod | In use | Limit |
|---|---|---|
| gateway | 291 MiB | 448 MiB |
| loan-ingest | 274 MiB | 448 MiB |
| loan-counter | 299 MiB | 640 MiB |
| top-titles | 248 MiB | 384 MiB |
| desks (stand-in) | 232 MiB | 384 MiB |
| top-k-pg | 210 MiB | 768 MiB |
| Kafka | 496 MiB | 1 GiB |
| Valkey | 16 MiB | 128 MiB |

**Differences from compose:** every service listens on 8080, its actuator on 8081. No store has a port on the host. Policies take the place of the networks. Valkey stands in for Redis. Postgres is another build of the same versions.
Envoy makes `/v1/./loans`, `/v1/%6coans` and the like plain before the app sees them, so such a request is taken; on compose the app refuses it. While an only pod of loan-ingest restarts, desks get 502 and send again.

## Configuration and secrets

Every value reaches the services as an environment variable from the workload's ConfigMap (`templates/configmaps.yaml`), under the names
of `.env.example`. A changed ConfigMap rolls the pods (checksum annotation).

| Secret | Keys | Read by |
|---|---|---|
| `dueslip-db-counter` | `username`, `password` | loan-counter, CloudNativePG |
| `dueslip-cache` | `TITLES_REDIS_PASSWORD` (locally also `DEFAULT_USER_PASSWORD`, for the chart's probes) | top-titles, the cache |
| `dueslip-passes` | `DESK_PASS_KEY`, at least 32 characters: what desks' passes are signed with | loan-ingest (locally also the stand-in) |
| `dueslip-callers` | one token per service the gateway calls, all different | both ends, the keys of their own links only |
| `dueslip-db-desks` | `username`, `password` | the stand-in (local only) |
| `dueslip-kafka` | `sasl.jaas.config` | production only: loan-ingest, loan-counter, top-titles |
| `dueslip-pg-ca` | `ca.crt`, made by CloudNativePG | production: loan-counter checks the database's certificate with it. The CA's own key is in the same Secret, and isn't mounted |

Locally the data chart makes them, at random. In production External Secrets Operator syncs them from AWS Secrets Manager.

**Two settings are for ever:** the order of `database.shards` and `timeZone`. loan-counter writes both into each shard at its first start, and doesn't start with others.

## Scaling, and what to watch

| Workload | Scales how | Why two are safe | Watch |
|---|---|---|---|
| gateway | HPA on CPU (70%), 2–4 | It keeps nothing. Its limits are per pod | 5xx, `api_requests_refused_total` |
| loan-ingest | HPA on CPU (70%), 2–4; the highest number goes first | Each pod has producers of its own; each request is one transaction | `ingest_producers_open`, 503s |
| loan-counter | Fixed 2, at most 4: one partition each | They share the partitions, and how far was read moves only from where a write began. One publishes, under a lock in `loans_0` | `counter_publication_seconds`, `hikaricp_connections_pending` |
| top-titles | HPA on CPU (70%), 2–4 | They write the same lists into the same cache, and the revision decides | `api_requests_refused_total` |
| desks | Never more than one | **Not safe:** what it lends is in its memory | – |
| Postgres | Vertical | Four shards on one server show the merge, not more speed | dead rows, connections |

Two of each but the desks ran **on compose**, and the second ones were killed under 1,000 loans a second: one 502, sent again, and the board exact after 1.6 s (`../README.md`). On Kubernetes two were never run.

- **Connections:** a loan-counter may open 20: 4 in each shard, and 4 to migrate them and to look whether they answer. (2 pods + 1 new + 2 that are leaving) × 20 + 15 for others = 115 of 150. Here 1 pod and the stand-in: 82 of 120. This is the worst
  case worked out, not measured. The chart refuses to render values that could ask for more: for a third loan-counter raise `max_connections` first (155), for a fourth again (195).
- **The gateway must not outgrow the others.** Each of its pods may have 120 requests at loan-ingest and 120 at top-titles, which take 128 a pod. If it scales and they don't, some hear `busy`, and desks send again.
- **HPA:** scale-up waits for 180 s of sustained load, so a JVM's start adds no pod. `minAvailable: 1` wherever there are two pods.
- **No CPU limits,** only requests (`../../payment-system/deploy/DEPLOYMENT.md`, "CPU limits").
- **Clocks.** "Counted up to" is true while the clocks of loan-ingest's and loan-counter's nodes agree to 250 ms. Alert at 100 ms (node exporter: `node_timex_offset_seconds`). Here everything shares one clock, so this can't be tried.
- **Metrics:** `networkPolicy.metrics` names who may read the actuators. Without it Prometheus gets nothing.

## SLOs and alerts

These are proposals. No target was tested over time.

| SLO | Target (30 days) | Alert |
|---|---|---|
| Desks and readers are served | 99.9% of requests not 5xx and not refused | 2% of the budget in an hour (14.4×), and still going on; or no pod of a service reports anything for 2 min |
| The board is live | 99.9% of the minutes | nothing published for about 3 min; `state` not `live` for 1 min, asked from outside |
| Handing in is quick | 99% under 1 s | more than 1% slower for 10 min |

Tried with `promtool test rules` (Prometheus 3.17.0, 2027-01-01): silent when all is well, and each fires on its own trouble. The labels are the running app's;
`namespace`, `service` (the workload's name) and `pod` are the scraper's.

```yaml
groups:
  - name: dueslip
    rules:
      # The share of requests that weren't served. `busy` from the gateway's own limit is counted apart: it is said before a request is measured.
      - record: dueslip:unserved:ratio5m
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="dueslip", service="gateway", status=~"5.."}[5m]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="dueslip", service="gateway"}[5m])))
            / (sum(rate(http_server_requests_seconds_count{namespace="dueslip", service="gateway"}[5m])) + sum(rate(api_requests_refused_total{namespace="dueslip", service="gateway"}[5m])))
      - record: dueslip:unserved:ratio1h
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="dueslip", service="gateway", status=~"5.."}[1h]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="dueslip", service="gateway"}[1h])))
            / (sum(rate(http_server_requests_seconds_count{namespace="dueslip", service="gateway"}[1h])) + sum(rate(api_requests_refused_total{namespace="dueslip", service="gateway"}[1h])))
      - alert: DueslipNotServing             # 2% of the month's budget in an hour
        expr: dueslip:unserved:ratio1h > 14.4 * 0.001 and dueslip:unserved:ratio5m > 14.4 * 0.001
        labels: { severity: page }
      - alert: DueslipServiceGone            # no pod of it reports anything: the other rules are silent about it then
        expr: |
          absent(api_requests_refused_total{namespace="dueslip", service="gateway"})
            or absent(api_requests_refused_total{namespace="dueslip", service="loan-ingest"})
            or absent(counter_publication_seconds_count{namespace="dueslip", service="loan-counter"})
            or absent(api_requests_refused_total{namespace="dueslip", service="top-titles"})
        for: 2m
        labels: { severity: page }
      - alert: DueslipPublishesNothing       # a shard or Kafka is away, and the board says `stopped`. Any one of the pods publishes
        expr: sum(rate(counter_publication_seconds_count{namespace="dueslip", service="loan-counter"}[2m])) == 0
        for: 1m
        labels: { severity: page }
      - alert: DueslipCantRecord             # a pod of loan-ingest with none of its 16 producers open: it answers 503 to every desk
        expr: min by (pod) (ingest_producers_open{namespace="dueslip", service="loan-ingest"}) == 0
        for: 1m
        labels: { severity: page }
      - alert: DueslipHandingInSlow
        expr: |
          1 - sum(rate(http_server_requests_seconds_bucket{namespace="dueslip", service="gateway", method="POST", uri="/v1/loans", le="1.0"}[15m]))
            / sum(rate(http_server_requests_seconds_count{namespace="dueslip", service="gateway", method="POST", uri="/v1/loans"}[15m])) > 0.01
        for: 10m
        labels: { severity: ticket }
```

**Gap: counting that falls behind has no metric.** loan-counter's consumer exports none, and its group's place in Kafka says nothing, because the real one is in the shards: lag monitors show nothing useful. So have a probe ask `/v1/board/ever?limit=1`
every 30 s from outside. Its `state` says `live` or `stopped`, and `incomplete` that loans are missing.

**Page at once on two log lines** of loan-counter: `loans are missing on partition` (ERROR), and `they are set aside` (WARN). Authors are paid by these figures.

## Runbook

Define both commands first, with the cluster and the namespace in them. In production:

```bash
k() { kubectl --context <CLUSTER> -n dueslip "$@"; }; h() { helm --kube-context <CLUSTER> -n dueslip "$@"; }
```

On k3d they are the two in "Run it locally". The steps marked ✓ were tried on k3d with the local values (2027-01-01). **The others were worked out from the code and the documentation:
rehearse them before relying on them.**

**Every `h upgrade` names the image that should run,** `--set image.tag=<GIT_SHA>`: in production's values file the tag is a placeholder, and no pod can start with it. If the network has opening figures, every one also has `--set-file openingFigures=<FILE>`.

| Task | How |
|---|---|
| Before the first install | Postgres: below. Kafka: an MSK cluster of version 4.2.x and [a SCRAM user](https://docs.aws.amazon.com/msk/latest/developerguide/msk-password-tutorial.html); the topics `loans` and `top-titles.snapshots` with the settings in `../contracts/events.md`, RF 3, 4 partitions and 1: for ever. The cache: `noeviction`, and [a user](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/Clusters.RBAC.html) `titles` with `~top:* +@all -@admin -@dangerous`. The cluster must enforce NetworkPolicies and have a Metrics Server: on EKS the network plugin does the first only with [`enableNetworkPolicy`](https://docs.aws.amazon.com/eks/latest/userguide/cni-network-policy-configure.html), and the [Metrics Server](https://docs.aws.amazon.com/eks/latest/userguide/metrics-server.html), which the HPAs need, isn't installed. Volumes need the [EBS CSI driver](https://docs.aws.amazon.com/eks/latest/userguide/ebs-csi.html). The Secrets. |
| Deploy ✓ | `h upgrade --install top-k helm/top-k -f values-production.yaml --set image.tag=<GIT_SHA> --wait --timeout 15m`. loan-ingest goes one pod after the other, from the highest number down. loan-counter migrates the shards on start; keep migrations additive. |
| Roll back ✓ | `h rollback top-k <revision> --wait --timeout 15m`. Safe while the older release works with the newer tables. |
| Change the number of pods | In the values file, then `h upgrade` as under *Deploy*, with the tag that runs now. loan-counter's number is stated by the chart, so after a `k scale` of it Helm may refuse the next upgrade over `.spec.replicas`; `--force-conflicts` gets past that (seen after a scale to 2, not after one to 0, in `../../scaling-reads/deploy/DEPLOYMENT.md`, "Runbook"). |
| Block a desk | `blockedDesks: "<id>,<id>"` in the values file, then `h upgrade` as under *Deploy*. It gets 401 once loan-ingest has rolled. |
| A new key for passes | Every pass ends at once: make the new passes first. Then the key into `dueslip-passes`, and `k rollout restart statefulset/loan-ingest`. |
| Rotate the database's password | The new one into `dueslip-db-counter` (CloudNativePG gives it to the role by itself), then `k rollout restart deployment/loan-counter`. In between new connections are refused and the board may say `stopped`; no loan is lost. |
| Stop counting | `k scale deployment/loan-counter --replicas=0`. Desks are still served, and the board says since when it stands still. Again: `--replicas=2`; it goes on where it was, and if Helm refuses the next `h upgrade`, see *Change the number of pods*. Never for longer than Kafka keeps the loans (14 days). |
| The board says `stopped` | loan-counter's log names what doesn't answer, Kafka or the shard. Nothing has to be repaired afterwards. If every part answers and it stands still all the same, look for a transaction that never ends: `kafka-transactions.sh --bootstrap-server … find-hanging --broker-id <n>`. |
| A node with a loan-ingest pod is gone | The others go on, and Kafka ends what it left open: counting waits about 12 s here, up to 20 s on MSK, which [doesn't let one set](https://docs.aws.amazon.com/msk/latest/developerguide/msk-configuration-properties.html) how often Kafka looks. Kubernetes [doesn't replace the pod](https://kubernetes.io/docs/tasks/run-application/force-delete-stateful-set-pod/) while the node might come back. **Never `k delete pod --force`** unless the node is really off: two pods with one number end each other's transactions, and desks get 503. Nothing would count twice. |
| **Restore Postgres** | Stop who writes, `k scale deployment/loan-counter --replicas=0`, and wait until it is gone: `k wait --for=delete pod -l app.kubernetes.io/name=loan-counter --timeout=90s`. Desks can go on. Restore into a new cluster ([`bootstrap.recovery`](https://cloudnative-pg.io/docs/1.31/recovery/) with the backup as its source, not tried), to a moment that Kafka still has (14 days): what came after it is counted again from there. Put the new name into `database.host`, `caSecret` and `networkPolicy.postgres`. **Then the revisions:** the restored ones are lower than those in the topic and the cache, and top-titles would ignore every new list. Read the cache's, as the user `titles`: `valkey-cli --user titles HGET top:board:ever revision` (on k3d in the pod: `k exec deploy/valkey -- sh -c 'REDISCLI_AUTH=<password> valkey-cli …'`; in production from a pod that the cache's policy lets in). If top-titles was behind, the topic has higher ones, so add a million, which is 23 days of lists: only their order matters. Then `k exec <NEW_CLUSTER>-1 -c postgres -- psql -U postgres -d loans_0 -c "SELECT setval('snapshot_revision', <THAT> + 1000000)"`. Only then `h upgrade` as under *Deploy*, which brings loan-counter back with its two pods (if Helm refuses, `--force-conflicts`). ✓ but for the restore itself. |
| The cache is empty | Nothing to do: top-titles copies the lists from Kafka (J8, on compose). |
| **Kafka lost its data, or a topic was made again** | Loans that were answered but not counted are gone, and every figure from then on says `incomplete` for good. Don't delete the topics or their volume alone. |
| Start over | Postgres, Kafka **and** the cache, all three. Revisions begin at 1 again, and the cache takes only higher ones. On k3d: `k3d.sh down` ✓. In production, by hand and not tried: stop all four services (`k scale`), make the Postgres cluster anew, delete and make both topics again with their settings (`../contracts/events.md`), delete the cache's keys `top:*`, then start as at the first install. |
| A pod doesn't start | `k logs deployment/<service>`, or `statefulset/loan-ingest`. loan-ingest waits for Kafka and top-titles for the first figures, for up to 10 minutes; then they are started again. A missing key or token, other shards or another time zone stop a service at once. |

**Postgres for production,** next to the app in the namespace `dueslip`. Not tried: it is `helm/top-k-data/templates/postgres.yaml` with a standby, nodes of its own and [backups](https://cloudnative-pg.io/plugin-barman-cloud/docs/intro/).

```yaml
apiVersion: postgresql.cnpg.io/v1
kind: Cluster
metadata: { name: dueslip-pg }
spec:
  instances: 2                                   # the second follows asynchronously: see "Postgres in the cluster"
  imageName: <ACCOUNT>.dkr.ecr.<REGION>.amazonaws.com/dueslip/postgres:18.7-timescaledb-2.32.2
  storage: { size: 100Gi, storageClass: gp3 }
  resources: { requests: { cpu: "1500m", memory: 6Gi }, limits: { memory: 6Gi } }
  affinity: { nodeSelector: { pool: postgres }, podAntiAffinityType: required, topologyKey: topology.kubernetes.io/zone }
  postgresql:
    shared_preload_libraries: [timescaledb]
    parameters: { max_connections: "150", shared_buffers: 1536MB, effective_cache_size: 4GB }   # the rest as in helm/top-k-data/values.yaml
    pg_hba: ["hostssl loans_0,loans_1,loans_2,loans_3 counter all scram-sha-256", "host all counter all reject"]
  managed: { roles: [{ name: counter, ensure: present, login: true, passwordSecret: { name: dueslip-db-counter } }] }
  plugins: [{ name: barman-cloud.cloudnative-pg.io, isWALArchiver: true, parameters: { barmanObjectName: dueslip-backups } }]
```

With it: the four `Database` resources, the store's own NetworkPolicy, an `ObjectStore` for the bucket, and a `ScheduledBackup`.

## Monthly cost estimate (production)

Amazon Web Services, US East (N. Virginia), on-demand, 730 hours a month, **checked on 2027-01-01** in AWS's public price files, which back the
pages linked here.

| Item | Size | Unit price | Monthly |
|---|---|---|---|
| EKS cluster (standard support) | 1 | $0.10 per hour ([EKS](https://aws.amazon.com/eks/pricing/)) | $73.00 |
| EC2 worker nodes | 3 × m7g.large for the app, 2 × for Postgres (2 vCPU, 8 GiB; Arm, so the images must be built for arm64) | $0.0816 per hour ([EC2](https://aws.amazon.com/ec2/pricing/on-demand/)) | $297.84 |
| their disks | 2 × 100 GB for Postgres, 5 × 20 GB for the nodes, gp3 | $0.08 per GB-month ([EBS](https://aws.amazon.com/ebs/pricing/)) | $24.00 |
| S3, for backups | 100 GB | $0.023 per GB-month ([S3](https://aws.amazon.com/s3/pricing/)) | $2.30 |
| Amazon MSK brokers | 3 × kafka.m7g.large | $0.204 per broker-hour ([MSK](https://aws.amazon.com/msk/pricing/)) | $446.76 |
| MSK storage | 3 × 100 GB | $0.10 per GB-month | $30.00 |
| ElastiCache for Valkey | 1 × cache.t4g.small | $0.0256 per node-hour ([ElastiCache](https://aws.amazon.com/elasticache/pricing/)) | $18.69 |
| Network Load Balancer | 1, about 1 NLCU | $0.0225 per hour + $0.006 per NLCU-hour ([ELB](https://aws.amazon.com/elasticloadbalancing/pricing/)) | $20.81 |
| NAT gateways (the nodes to the registry and AWS) | 3, one per AZ, 100 GB | $0.045 per hour + $0.045 per GB ([VPC](https://aws.amazon.com/vpc/pricing/)) | $103.05 |
| Public IPv4 addresses | 6 (load balancer 3, NAT 3) | $0.005 per hour | $21.90 |
| Secrets Manager | 5 secrets | $0.40 each ([Secrets Manager](https://aws.amazon.com/secrets-manager/pricing/)) | $2.00 |
| KMS | 1 key, which MSK [asks for](https://docs.aws.amazon.com/msk/latest/developerguide/msk-password-tutorial.html) | $1 each ([KMS](https://aws.amazon.com/kms/pricing/)) | $1.00 |
| **Total** | | | **about $1,040** |

**Assumptions:** the cluster is Dueslip's alone. At the HPAs' maximum its pods ask for 3.5 CPUs and 6.3 GiB. Three nodes have that; with one node down two hold the usual eight pods, and not quite the maximum. 14 days of 300 loans a second,
day and night, are about 70 GB in each broker (200 bytes a loan, estimated). **Which traffic these sizes carry hasn't been measured.**
**Not priced:** CloudWatch, the tracing backend and the registry; S3 requests; data transfer out and between zones; a sign-in; a staging environment; per-request charges of KMS and Secrets Manager.

**Where the money goes:** nearly half of it is MSK. A Kafka that the company already runs is the first saving, if it isn't 4.3.0 to 4.3.2 or 4.4.0.
