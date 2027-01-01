# Deploying Kerbline (the uber showcase)

How the uber showcase runs on Kubernetes. The local plan is **installed and verified** on the k3d cluster `showcase`
(`showcase/k3d`). The production plan is **documented only**: nothing in this repository deploys anywhere but that local cluster.

| File | What it is |
|---|---|
| `helm/uber/` | The app chart: gateway, ride-service, location-service, matching-service, and the stand-in (the city) when `city.enabled` is on. Installs no data store. |
| `helm/uber-data/` | Local only: a CloudNativePG cluster with ride-service's database and Temporal's two, a one-node Strimzi Kafka with its three topics, the network policies in front of the stores, and every Secret. |
| `values-valkey.yaml` | Local only: the official Valkey chart, installed three times: the three shards. |
| `values-temporal.yaml` | Local only: Kerbline's part of its Temporal server. The rest, and the script that installs Temporal's official chart, are shared: `showcase/k3d/temporal.sh`, `temporal-values.yaml`. |
| `values-local.yaml` | The app chart on k3d (installed). |
| `values-production.yaml` | The app chart in production (documentation; placeholders in `<ANGLE_BRACKETS>`). |
| `k3d.sh` | The local commands as one script: `up [--replace] [--no-build]`, `down`, `reset`, `status`. |

> **Before production.** `values-production.yaml` is not deployable as it is:
> 1. **There is no sign-in.** A switcher stands in for one. With these values it is off, and then every call that needs a person is 401.
>    One class in the gateway, `PersonSwitcher`, has to be replaced by one that checks a token.
> 2. **Nothing answers for the maps and the push provider.** `partners.url` needs an adapter that speaks `contracts/openapi/internal-api.yaml`,
>    and drivers' phones need its push instead of the city's stream, which is off without the demo.
> 3. **Nothing limits one caller,** and calls between the pods aren't encrypted.
> 4. **A ride whose driver vanished after the pickup never ends.** A support desk needs a way to end it.
> 5. **Clocks must agree within a second** (README, "Known limits"). One k3d node has one clock, so this can't show there. Watch time sync, and alert at 500 ms.

## Architecture

```mermaid
flowchart LR
  subgraph edge[envoy-gateway-system]
    EG[Gateway 'showcase'<br/>Envoy, *.localhost:80]
  end
  subgraph ns[namespace showcase-uber]
    GW[gateway<br/>UI, /api] --> R[ride-service] & L[location-service]
    R -- where is the car? --> L
    R --> PG[(uber-pg<br/>rides)]
    R -- outbox --> K[(Kafka)] --> M[matching-service]
    K --> L --> V[(valkey-1, -2, -3)]
    M --> R & L
    M --> T[Temporal: frontend,<br/>history, matching, worker] --> PG2[(uber-pg<br/>temporal)]
    subgraph world[stand-in, local only]
      C[city]
    end
    R -- maps --> C
    M -- push --> C
    GW -- buttons, push stream --> C
    C -- 200 phones --> GW
  end
  P[People] -- uber.localhost:38080 --> EG --> GW
  ns -. OTLP .-> J[Jaeger]
```

- **Entry:** one `HTTPRoute`, `uber.localhost` to the gateway service, with two rules. **`/api/driver/push` has no time limit:** a driver's phone listens there for up to ten
  minutes, and any limit would cut it. Everything else has 45 s, above the gateway's own limits (30 s for an exchange), so the app's answer comes first.
  Nothing is retried on the way. Every actuator is on a port of its own (8081) that no route reaches. The city's phones call the gateway's Service directly.
- **Idle connections:** Envoy gives one up after 30 s, the gateway after 60 s. The other way round a request can meet a connection that is just closing, and people get a bare 503.
- **NetworkPolicies,** made from the `calls` lists in `values.yaml`, for both ends of every call, and closed otherwise. The city reaches the public API and nothing else.
  matching-service reaches Temporal, but neither Postgres nor the caches. Nobody reaches the internet; in production ride-service and matching-service reach the partners' addresses.
  The stores call nobody but the Kubernetes API (CloudNativePG's instance manager, Strimzi's topic operator, Kafka for its certificates). A list of peers
  that is needed and empty stops the rendering: Kubernetes would read it as "anywhere".
- **Probes:** started and not shutting down, without the stores. All pods share those, so an outage would take every pod out of its Service, and people would get a bare 503
  instead of the app's own. matching-service is the exception: nobody calls it, so it is ready only with Temporal, and a rollout waits for that. `/actuator/health/readiness` has the stores: watch that one.
- **Security:** non-root, read-only root filesystem, no capabilities, `RuntimeDefault` seccomp, no service-account token, Temporal's pods included.
- **Stopping:** a pod serves for 5 s more, then finishes what it has begun. matching-service stops its listeners first, then its workers. Cut off earlier, nothing is lost: Temporal gives the step to another pod, under the same id.

### Temporal

A search is a workflow, so its state is the Temporal server's. On k3d each app that needs Temporal has a server of its own, in its own namespace, with its two databases in the app's Postgres, as on Compose: `down` then
forgets the searches together with the rides. It is the same version as on Compose (1.32.3), but its four services are four pods, which find each other by the addresses they write into Postgres.
On a new and empty database one or two of them restart once: all four write the cluster's record, one wins, and the others end and are started again. The same can happen to one that is replaced together with the other three: it first looks for those that are gone. It starts again after about a minute, and searches go on.

**In production** the same chart, with a values file of its own (not written here, and not tried):
- a namespace of its own, `temporal`, and **its own Postgres**; two each of frontend, history and matching, one worker; `numHistoryShards: 512`, which can't be changed later;
- it has **no authorizer:** a NetworkPolicy in front of port 7233 is the only thing that decides who may call, and the UI, which can end any search, belongs behind the team's sign-in;
- keep `history.hostLevelCacheMaxSize` and `GOMEMLIMIT` from `temporal-values.yaml`: each search leaves about 17 KB in history's memory (README, "Known limits");
- upgrade one minor version at a time, the tables first, which the chart's Job does. Server 1.32.4 (2026-12-18, security fixes) is out and wasn't tried.

**Its data needs no backup for Kerbline.** If all of it is lost, ride-service closes the open requests when their minute is over, and the next request begins a new search (read in the code, not rehearsed).
**Temporal Cloud** instead needs TLS and a key or a certificate, and matching-service can set neither yet.

### Postgres

Locally there is one instance. In production there must be a **synchronous** standby, which is what an RDS Multi-AZ instance
[has](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZSingleStandby.html). After a failover to an asynchronous one, a driver's yes could be forgotten after the driver was told,
and the rider could get a second driver. **A failover was never tried.**

### The three caches

They are shards, not copies: which one a region is on is worked out from its place in `cache.nodes`. **Never change the order.** A fourth node moves most regions, and for up to 20 s their drivers aren't found.
They need no replicas and no disk: an empty one is right again with the next pings.

## Environments

| | Local (k3d, verified) | Production (documented, never run) |
|---|---|---|
| Cluster | k3d `showcase`, one node, k3s v1.36.8 | Amazon EKS, 4 nodes across 3 AZs |
| Routing | Envoy Gateway v1.10.1, plain HTTP | The platform team's Gateway (TLS terminates there), `kerbline.example.com` |
| PostgreSQL | CloudNativePG 1.31, Postgres 18.7, one instance for all, `max_connections` 180 | Amazon RDS for PostgreSQL 18, Multi-AZ, TLS with its certificate checked, `max_connections` 200; a second one for Temporal |
| Caches | 3 × Valkey 9.2.2 (official chart) | 3 × ElastiCache for Valkey, single nodes, TLS |
| Kafka | Strimzi 1.4, one KRaft node (Kafka 4.4.0), RF 1, `KafkaTopic` resources | Amazon MSK, 3 brokers, RF 3, `min.insync.replicas` 2, SASL/SCRAM over TLS; topics by Terraform |
| Temporal | Chart 1.9.0, server 1.32.3, one pod of each service, 16 shards | The same chart in a namespace of its own, two of each but the worker, 512 shards |
| Secrets | Made once by the data chart, kept on upgrades | AWS Secrets Manager, synced by External Secrets Operator |
| Traces | Jaeger, 100% sampled | OpenTelemetry Collector to the team's backend, 10% sampled |
| Pods | 1 each | gateway 2–3, ride- and location-service 3–4 (HPA), matching-service 2 |
| The city, the switcher, API docs | On | Off |

### Run it locally

```bash
showcase/k3d/platform.sh up        # once: the cluster and its operators
showcase/uber/deploy/k3d.sh up     # images, data stores, Temporal, app chart; prints the URLs
showcase/uber/deploy/k3d.sh reset  # uninstall everything and delete the namespace (data included)
```

Kerbline is then at http://uber.localhost:38080, every search at http://temporal.localhost:38080, and Jaeger at http://jaeger.localhost:38080. `k3d.sh up` refuses while another
showcase app runs (locally or on k3d); `--replace` stops it first. The same by hand, from this folder:

```bash
../../../gradlew -p ../.. :uber:{gateway,ride-service,location-service,matching-service,city}:bootBuildImage
k3d image import -c showcase showcase-uber/{gateway,ride-service,location-service,matching-service,city}:latest
k() { kubectl --context k3d-showcase -n showcase-uber "$@"; }; h() { helm --kube-context k3d-showcase -n showcase-uber "$@"; }
curl -fsSLo valkey.tgz https://github.com/valkey-io/valkey-helm/releases/download/valkey-1.1.1/valkey-1.1.1.tgz
echo "89b798eca9e9aac3a7cd5e168bd4c79131210fbcffb10a8548f8ac46665bf106  valkey.tgz" | shasum -a 256 -c -
h upgrade --install uber-data helm/uber-data --create-namespace
for n in 1 2 3; do h upgrade --install valkey-$n valkey.tgz -f values-valkey.yaml; done
k wait --for=condition=Ready cluster.postgresql.cnpg.io --all --timeout=300s
k wait --for=jsonpath='{.status.applied}'=true database.postgresql.cnpg.io --all --timeout=120s
../../k3d/temporal.sh up showcase-uber values-temporal.yaml
k wait --for=condition=Ready kafka.kafka.strimzi.io/uber --timeout=300s
k wait --for=condition=Ready kafkatopic.kafka.strimzi.io --all --timeout=120s
h upgrade --install uber helm/uber -f values-local.yaml --wait --timeout 8m
```

To uninstall by hand, delete the topics (`k delete kafkatopic --all --wait`) before `uber-data`: once Kafka is gone, nobody can finish deleting them.

### What was tried on k3d (2027-01-01, once each)

- `helm lint` with both values files; `kubeconform -strict` against Kubernetes 1.36 and the CRD schemas (datree's CRDs-catalog): 23 app resources with the local values, 25 with
  production's, 20 in the data chart, 6 for a cache, 23 of Temporal's, all valid.
- **Temporal's chart on CloudNativePG's Postgres:** its Job made the tables, as the owner `temporal`. A second `temporal.sh up` took 12 s, and changed no pod and no running workflow. After `down` and `up` no workflow was left.
- **A fresh install** in 95 s (images already built), every pod ready. One or two of Temporal's four restarted once (see "Temporal").
- **The journeys J1, J2, J3, J4 and J7: 5 of 5 in one run** (3.2 min). Afterwards `../qa/exploratory/qa-audit.ts` over all 27 rides and 31 offers: nobody had two at once.
- **The push stream through the Gateway:** open for 135 s, three times the other route's limit, until the client ended it.
- **Who reaches whom** (`../qa/exploratory/k3d-network-policy.sh`): 157 connections. Those that should open do, the others don't, and every closed address was opened by somebody who may.
- **An upgrade** (14 s) that changed every service's configuration and made ride-service check Postgres' certificate (`verify-full`, the CA mounted), **and its rollback** (13 s). A new ride had its driver 3 to 4 s after the request, before, in between and after.
- **A restart of Temporal's history service** (`kubectl rollout restart`, back after 3 s): the next two rides each had a driver after 3.0 s.
- `k3d.sh down` in 22 s. It left an empty namespace: no pod, volume, Secret or topic.

**What was not tried on k3d,** because the laptop has no room for it: more than one pod of anything, pods or stores that are killed or frozen, a rollout under load, a crowd through the
Gateway, a failover, and the production values. J5 and J6 kill matching-service and all three caches, and J8 is a crowd of 250: they passed on Compose. There every container was also killed once in a burst, and two copies
of ride-, location- and matching-service ran side by side, the second ones killed in the middle (`../README.md`, "Measured").

**Memory** (`kubectl top`, right after the journeys): **2.5 GiB** for the namespace, of 6.5 GiB of limits. The k3d node used 5.1 GiB in all, with the platform.

| Pod | In use | Limit |
|---|---|---|
| gateway | 240 MiB | 512 MiB |
| ride-service | 256 MiB | 512 MiB |
| location-service | 255 MiB | 448 MiB |
| matching-service | 331 MiB | 640 MiB |
| city (stand-in) | 214 MiB | 448 MiB |
| uber-pg | 239 MiB | 768 MiB |
| Kafka, its topic operator | 631 + 141 MiB | 1 GiB + 384 MiB |
| valkey-1, -2, -3 | 16 + 17 + 15 MiB | 128 MiB each |
| Temporal: history; frontend, matching, worker | 61; 54 + 55 + 34 MiB | 512 MiB; 256 MiB each |
| Temporal's UI, its tools | 7 + 0 MiB | 128 MiB each |

**Differences from Compose:** Valkey instead of Redis (nothing here uses what only Redis has). Temporal is four pods. Every service listens on 8080, its actuator on 8081. No store has a port on the host. Policies take the place
of the networks. The topics are resources. matching-service has 640 MiB instead of 576: there is no swap here, and what goes over its limit is killed. Envoy resolves `..` in a path before the app sees it; on Compose the app refuses it itself.

## Configuration and secrets

Every value reaches the services as an environment variable from the workload's ConfigMap (`templates/configmaps.yaml`), under the names
of `.env.example`. A changed ConfigMap rolls the Deployments (checksum annotation). Temporal's chart does **not** restart its pods when its `dynamicConfig` changes, and they read the cache's size only at their start: `k rollout restart` them.

| Secret | Keys | Read by |
|---|---|---|
| `kerbline-db-ride` | `username`, `password` | ride-service |
| `kerbline-db-temporal` | `username`, `password` | Temporal's four services and its Job for the tables |
| `kerbline-cache` | `LOCATION_REDIS_PASSWORD` (and, locally, `DEFAULT_USER_PASSWORD` for the probes) | location-service, the caches |
| `kerbline-callers` | one token per caller and callee, all different | each service the keys of its own links only |
| `kerbline-kafka` | `sasl.jaas.config` | production only: ride-, location- and matching-service |

Locally the data chart makes them, at random. In production External Secrets Operator syncs them from AWS Secrets Manager. `kerbline-callers` then needs no `GATEWAY_TO_CITY_TOKEN`; `RIDE_TO_CITY_TOKEN` and
`MATCHING_TO_CITY_TOKEN` are for the partners' adapter. The CA's certificates, which are public, are in the ConfigMap that `database.caConfigMap` names, under the key `ca.pem`. (`sslmode=require` would encrypt, but take any server's certificate.)

## Scaling, and what to watch

| Workload | Scales how | Why two are safe | Watch |
|---|---|---|---|
| gateway | HPA on CPU (70%), 2–3 | It keeps nothing. Each has 200 places for push streams | 5xx, `api_requests_refused_total` |
| ride-service | HPA on CPU (70%), 3–4 | Row locks decide; one relay at a time holds an advisory lock; the sweep skips locked rows. Two ran on Compose | `hikaricp_connections_pending` |
| location-service | HPA on CPU (70%), 3–4 | Everything is in the caches, judged by time and version. Two ran on Compose | the caches' memory |
| matching-service | Fixed 2: it waits for answers, which CPU doesn't show. At most 4, one for each partition | Temporal hands out the work. Two ran on Compose | requests without offers (below) |
| city | Never more than one | **Not safe:** its drivers and switches are in its memory, so it is stopped before it is replaced | – |
| Temporal's four | By hand | Its own affair. Two of each weren't tried here | history's memory |
| Postgres | Vertical | One writer | connections, lock waits |

- **Connections:** ride-service (most pods + 1 new + as many that are leaving) × 10, and 20 for others: 110 of 200 in production, 50 here. Temporal may use 4 × (20 + 5), which here come from the same server: 152 of 180 in all. This is
  the worst case worked out, not measured. The chart refuses to render values of ride-service that could ask for more than `database.maxConnections`.
- **The gateway must not outgrow the others.** Each of its pods may have 150 requests at one service, and a pod of ride- or location-service takes 200: 3 × 150 of 3 × 200, with 150 left for matching-service.
- **HPA:** scale-up waits for 180 s of sustained load, so a JVM's start adds no pod. `minAvailable: 1` wherever there are two pods.
- **No CPU limits,** only requests (`../../payment-system/deploy/DEPLOYMENT.md`, "CPU limits"). matching-service needs two CPUs to start quickly.
- **Metrics:** `networkPolicy.metrics` names who may read the actuators. Without it Prometheus gets nothing.

## SLOs and alerts

These are proposals. No target was tested over time.

| SLO | Target (30 days) | Alert |
|---|---|---|
| People are served | 99.9% of requests not 5xx and not refused | 2% of the budget in an hour (14.4×), and still going on; or no pod of a service reports anything for 2 min |
| A request is taken quickly | 99% under 500 ms | more than 1% slower for 10 min |
| Somebody is asked | – | riders request, and for 5 min no driver is offered anything |

Tried with `promtool test rules` (Prometheus 3.17.0, 2027-01-01): silent when all is well, and each fires on its own trouble. The labels are the running app's and Temporal's;
`namespace` and `service` (the workload's name) are the scraper's.

```yaml
groups:
  - name: kerbline
    rules:
      # The share of requests that weren't served. `busy` from the gateway's own limit is counted apart: it is said before a request is measured.
      - record: kerbline:unserved:ratio5m
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="kerbline", service="gateway", status=~"5.."}[5m]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="kerbline", service="gateway"}[5m])))
            / (sum(rate(http_server_requests_seconds_count{namespace="kerbline", service="gateway"}[5m])) + sum(rate(api_requests_refused_total{namespace="kerbline", service="gateway"}[5m])))
      - record: kerbline:unserved:ratio1h
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="kerbline", service="gateway", status=~"5.."}[1h]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="kerbline", service="gateway"}[1h])))
            / (sum(rate(http_server_requests_seconds_count{namespace="kerbline", service="gateway"}[1h])) + sum(rate(api_requests_refused_total{namespace="kerbline", service="gateway"}[1h])))
      - alert: KerblineNotServing            # 2% of the month's budget in an hour
        expr: kerbline:unserved:ratio1h > 14.4 * 0.001 and kerbline:unserved:ratio5m > 14.4 * 0.001
        labels: { severity: page }
      - alert: KerblineServiceGone           # no pod of it reports anything: the other rules are silent about it then
        expr: |
          absent(process_uptime_seconds{namespace="kerbline", service="gateway"})
            or absent(process_uptime_seconds{namespace="kerbline", service="ride-service"})
            or absent(process_uptime_seconds{namespace="kerbline", service="location-service"})
            or absent(process_uptime_seconds{namespace="kerbline", service="matching-service"})
        for: 2m
        labels: { severity: page }
      - alert: KerblineNobodyIsAsked         # riders request, and no offer is made: Kafka, matching-service, Temporal or the caches
        expr: |
          sum(increase(http_server_requests_seconds_count{namespace="kerbline", service="gateway", method="POST", uri="/api/rides", status="201"}[5m])) > 10
            and sum(increase(http_server_requests_seconds_count{namespace="kerbline", service="ride-service", method="PUT", uri="/internal/rides/{rideId}/offers/{offerId}", status="200"}[5m]) or vector(0)) < 1
        labels: { severity: page }
      - alert: KerblineRequestsSlow
        expr: |
          1 - sum(rate(http_server_requests_seconds_bucket{namespace="kerbline", service="gateway", method="POST", uri="/api/rides", le="0.5"}[15m]))
            / sum(rate(http_server_requests_seconds_count{namespace="kerbline", service="gateway", method="POST", uri="/api/rides"}[15m])) > 0.01
        for: 10m
        labels: { severity: page }
      - alert: KerblineWaitsForPostgres      # requests that wait for one of a pod's connections
        expr: max(hikaricp_connections_pending{namespace="kerbline", service="ride-service"}) > 10
        for: 2m
        labels: { severity: page }
      - alert: KerblineTemporalGone
        expr: |
          absent(memory_heapinuse{namespace="temporal", service_name="frontend"}) or absent(memory_heapinuse{namespace="temporal", service_name="history"})
            or absent(memory_heapinuse{namespace="temporal", service_name="matching"}) or absent(memory_heapinuse{namespace="temporal", service_name="worker"})
        for: 2m
        labels: { severity: page }
      - alert: KerblineTemporalHistoryFull   # it grows with every search; a restart frees it, and searches go on (GOMEMLIMIT is 450 MiB)
        expr: max(memory_heapinuse{namespace="temporal", service_name="history"}) > 380 * 1024 * 1024
        for: 15m
        labels: { severity: ticket }
```

**Gaps:** nothing counts the riders who got no driver, the age of the oldest outbox row, or rides that are still open after their minute. Until something does, ask the tables on a schedule. The first is the one that tells how good the service is.
A Temporal server outside Kerbline's namespace is scraped by whoever runs it; the two rules about it expect its metrics in the same Prometheus.

## Runbook

Define both commands first, with the cluster and the namespace in them. In production:

```bash
k() { kubectl --context <CLUSTER> -n kerbline "$@"; }; h() { helm --kube-context <CLUSTER> -n kerbline "$@"; }
```

On k3d they are the two in "Run it locally". The steps marked ✓ were tried on k3d with the local values (2027-01-01). **The others were worked out from the code and the documentation:
rehearse them before relying on them.**

**Every `h upgrade` names the image that should run,** `--set image.tag=<GIT_SHA>`: in production's values file the tag is a placeholder, and no pod can start with it.

| Task | How |
|---|---|
| Before the first install | On the database server: the role `ride`, the database `rides` and the `REVOKE`s of `../postgres/init.sh`. RDS's master user isn't a superuser: before `CREATE DATABASE rides OWNER ride` it needs `GRANT ride TO <master>`. Temporal, with its own databases, and in it the namespace `kerbline` with 24 h of retention. The caches, each with the user `location` (`~geo:* +@all -@admin -@dangerous`) and `noeviction`. The cluster must enforce NetworkPolicies and have a Metrics Server: on EKS the network plugin does the first only with [`enableNetworkPolicy`](https://docs.aws.amazon.com/eks/latest/userguide/cni-network-policy-configure.html), and the [Metrics Server](https://docs.aws.amazon.com/eks/latest/userguide/metrics-server.html), which the HPAs need, isn't installed. The Secrets. The topics `uber.ride-requests` and `uber.ride-updates` (1 hour) and `uber.drivers` (24 hours), 4 partitions each. The ConfigMap with Amazon's CAs: download [`global-bundle.pem`](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/UsingWithRDS.SSL.html), then `k create configmap kerbline-db-ca --from-file=ca.pem=global-bundle.pem`. |
| Deploy ✓ | `h upgrade --install uber helm/uber -f values-production.yaml --set image.tag=<GIT_SHA> --wait`. Flyway migrates on start; keep migrations additive (expand, then contract in a later release). **If the code of a workflow changed, first do the next row.** |
| Deploy new workflow code ✓ | A running search must not meet it (`../contracts/matching.md`), and only a running matching-service can end a search. So leave it running and stop what is new: 1. `k scale deployment/gateway --replicas=0`, and wait a minute. 2. No request may still be on its way to becoming a search: `SELECT count(*) FROM outbox` in `rides` is 0, and the consumer group `matching-service` has read everything (`kafka-consumer-groups.sh --bootstrap-server <BROKER>:9096 --command-config <FILE_WITH_THE_SASL_SETTINGS> --describe --group matching-service`, on k3d in the broker's pod with `uber-kafka-bootstrap:9092` and without the file: every `LAG` is 0). 3. Then nothing may be open any more: `k exec deployment/temporal-admintools -- temporal workflow list -n kerbline --query 'ExecutionStatus="Running"'` (in production in Temporal's namespace) shows no workflow. If it does, wait and ask again. 4. Deploy as above. 5. `k scale deployment/gateway --replicas=2`. For that minute and the deployment Kerbline is closed; to avoid it, the code itself has to know both versions (`Workflow.getVersion`). The same before a rollback. (Tried with the code as it is, not with changed code; step 2 was added afterwards and not tried.) |
| Roll back ✓ | `h rollback uber <revision> --wait`. Safe while the older release works with the newer schema. |
| Change the number of pods | In the values file, then `h upgrade` as under *Deploy*, with the tag that runs now. After a `k scale` Helm may refuse the next upgrade (`../../scaling-reads/deploy/DEPLOYMENT.md`, "Runbook"). |
| Rotate a password or a caller token | The new one into the Secret, then `k rollout restart` its readers, both ends of a token together. **First the store has to know it.** The database: `ALTER ROLE ride PASSWORD …` (on k3d CloudNativePG does that). The caches: each one's user `location` takes two passwords at once, so give it the new one beside the old ([`modify-user`](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/Clusters.RBAC.html)), then the Secret and `k rollout restart deployment/location-service`, then take the old one away. On k3d the caches read the Secret when they start: restart them, too. Until both ends of a token have rolled, calls between an old and a new pod are 401, and a search that meets one goes on without that answer. |
| Restart Temporal's history ✓ | `kubectl --context <CLUSTER> -n temporal rollout restart deployment/temporal-history`. Searches go on afterwards. |
| Close Kerbline | `k scale deployment/gateway --replicas=0`. People get the Gateway's 503; searches that have begun end by themselves within their minute. To open again: `k scale deployment/gateway --replicas=2`. At 0 the HPA [pauses](https://kubernetes.io/docs/concepts/workloads/autoscaling/horizontal-pod-autoscale/#implicit-maintenance-mode-deactivation) and afterwards takes over again. An `h upgrade` in between leaves it closed: where there is an HPA (gateway, ride-, location-service) the chart states no number. On k3d there is no HPA and the chart states the number, so there every `h upgrade` opens it again. |
| **Restore Postgres** | **Never under running traffic.** 1. `k scale deployment/{gateway,matching-service,ride-service} --replicas=0`, and wait until their pods are gone: `k wait --for=delete pod -l 'app.kubernetes.io/name in (gateway,matching-service,ride-service)' --timeout=90s`. If that times out, something still writes: don't go on. 2. location-service has read every event by now: `k scale deployment/location-service --replicas=0`, and wait for it the same way. Then restart the three cache nodes, which empties them: they remember each driver's state by a version that is now ahead of the database, and would believe nothing new for a day. 3. Restore, put the new address into `database.host`, and `h upgrade` as under *Deploy*, which brings back matching-service. 4. `k scale deployment/{ride-service,location-service} --replicas=3`. 5. Look at the rides that are under way again: some were finished or cancelled after that moment, and their driver can't get another one until somebody ends them. 6. `k scale deployment/gateway --replicas=2`. (On k3d the `h upgrade` of step 3 brings back all of them, the gateway too, so there scale it to 0 again at once.) |
| Postgres failed over | With a synchronous standby nothing to do: the pool reconnects, and every page repeats what wasn't answered. If commits may have been lost: as after a restore. |
| Temporal is down, or its data is gone | An open offer can still be accepted. New requests end after their minute with "nobody was found". Bring it back, with the namespace `kerbline`; nothing to repair in Kerbline. |
| Kafka is down | Requests are taken and wait in the outbox, for a minute at most. Nothing to repair. |
| A cache is down or came back empty | Searches in its regions wait. Full again 20 s after its return. Nothing to repair. |
| A pod doesn't start | `k logs deployment/<service>`. Without Postgres ride-service's Flyway fails, and the pod is restarted with growing pauses. A missing or repeated caller token stops a service, too. matching-service that runs but isn't ready has no Temporal. |
| "busy" for minutes | Look for what is slow first: waiting connections, then the maps. More ride-service pods don't help when Postgres is the end of it. |

## Monthly cost estimate (production)

Amazon Web Services, US East (N. Virginia), on-demand, 730 hours a month, **checked on 2027-01-01** in AWS's public price files, which back the
pages linked here (EKS, EC2, load balancer, NAT, addresses, secrets and KMS: in the table of `../../digital-wallet/deploy/DEPLOYMENT.md`, checked the same day).

| Item | Size | Unit price | Monthly |
|---|---|---|---|
| EKS cluster (standard support) | 1 | $0.10 per hour ([EKS](https://aws.amazon.com/eks/pricing/)) | $73.00 |
| EC2 worker nodes, with Temporal's pods | 4 × m7g.large (2 vCPU, 8 GiB; Arm, so the images must be built for arm64) | $0.0816 per hour ([EC2](https://aws.amazon.com/ec2/pricing/on-demand/)) | $238.27 |
| RDS for PostgreSQL: rides | db.m7g.large, Multi-AZ | $0.337 per hour ([RDS](https://aws.amazon.com/rds/postgresql/pricing/)) | $246.01 |
| RDS for PostgreSQL: Temporal | db.m7g.large, Multi-AZ | $0.337 per hour | $246.01 |
| their storage | 2 × 100 GB gp3, Multi-AZ | $0.23 per GB-month | $46.00 |
| Amazon MSK brokers | 3 × kafka.m7g.large | $0.204 per broker-hour ([MSK](https://aws.amazon.com/msk/pricing/)) | $446.76 |
| MSK storage | 3 × 100 GB | $0.10 per GB-month | $30.00 |
| ElastiCache for Valkey | 3 × cache.t4g.small | $0.0256 per node-hour ([ElastiCache](https://aws.amazon.com/elasticache/pricing/)) | $56.06 |
| Network Load Balancer | 1, about 1 NLCU | $0.0225 per hour + $0.006 per NLCU-hour ([ELB](https://aws.amazon.com/elasticloadbalancing/pricing/)) | $20.81 |
| NAT gateways (to the maps and the push provider) | 3, one per AZ, 100 GB | $0.045 per hour + $0.045 per GB ([VPC](https://aws.amazon.com/vpc/pricing/)) | $103.05 |
| Public IPv4 addresses | 6 (load balancer 3, NAT 3) | $0.005 per hour | $21.90 |
| Secrets Manager | 5 secrets | $0.40 each ([Secrets Manager](https://aws.amazon.com/secrets-manager/pricing/)) | $2.00 |
| KMS | 1 key, which MSK [asks for](https://docs.aws.amazon.com/msk/latest/developerguide/msk-password-tutorial.html) | $1 each ([KMS](https://aws.amazon.com/kms/pricing/)) | $1.00 |
| **Total** | | | **about $1,530** |

**Assumptions:** the cluster is Kerbline's alone. At the HPAs' maximum its pods request 3.25 CPUs and 6.5 GiB; for Temporal's, 2 CPUs and 4 GiB are assumed. With one of the four nodes down the other three still hold both. **Which traffic these sizes carry hasn't been measured.**
**Not priced:** the maps and the push provider, CloudWatch, the tracing backend and the registry; backups beyond RDS's free retention; data transfer out; an identity provider; a
staging environment; per-request charges of KMS and Secrets Manager.

**Temporal Cloud instead** of its own RDS and a node (about $330): the Business plan is the greater of $500 a month or 10% of the usage, with 2.5 million actions, then $50 for each of the first 5 million more, $45 for the next 5
([pricing](https://docs.temporal.io/cloud/pricing), read 2027-01-01). A search is perhaps 15 actions (an estimate from the workflow's steps, not counted), so a million rides a month would be about $1,100.
**Where the money goes:** almost a third is MSK, for three small streams. A Kafka that the company already runs, or smaller brokers, is the first saving.
