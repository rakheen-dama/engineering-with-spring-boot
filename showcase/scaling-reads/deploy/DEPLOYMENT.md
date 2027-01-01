# Deploying Thistlewick (the scaling-reads showcase)

How the scaling-reads showcase runs on Kubernetes. The local plan is **installed and verified** on the k3d cluster `showcase`
(`showcase/k3d`). The production plan is **documented only**: nothing in this repository deploys anywhere but that local
cluster.

| File | What it is |
|---|---|
| `helm/scaling-reads/` | The app chart: the app, and the demo's visitors when `visitors.enabled` is on. Installs no data store. |
| `helm/scaling-reads-data/` | Local only: a CloudNativePG cluster with the app's database, the network policies in front of both stores, and the two Secrets the app chart reads. |
| `values-valkey.yaml` | Local only: the cache, the official Valkey chart (1.1.1, Valkey 9.2.2) as a release of its own. |
| `values-local.yaml` | The app chart on k3d (installed). |
| `values-production.yaml` | The app chart in production (documentation; placeholders in `<ANGLE_BRACKETS>`). |
| `k3d.sh` | The local commands as one script: `up [--replace] [--no-build]`, `down`, `reset`, `status`. |

> **Before production.** `values-production.yaml` is not deployable as it is:
> 1. **There is no sign-in.** A shopper is a name typed in the top bar, and anybody may open the Stock room and change a price.
> 2. **Nothing limits one caller.** A script can take all 512 places of a pod, or ask for made-up product numbers without end, and
>    everybody else is told `busy`. That limit belongs at the edge.
> 3. **The Gateway must let a crowd through.** Envoy's own limit is 1,024 requests at once for all pods together. Whatever the
>    Gateway is, it needs more than all pods take (6 × 512), or its bare 503 replaces the app's answer ("Entry", below).

## Architecture

```mermaid
flowchart LR
  subgraph edge[envoy-gateway-system]
    EG[Gateway 'showcase'<br/>Envoy, *.localhost:80]
  end
  subgraph ns[namespace showcase-scaling-reads]
    A[app<br/>UI, /api]
    A -- finished pages,<br/>8 copies of each --> R[(Valkey<br/>one pod, nothing on disk)]
    A -- what is true --> PG[(scaling-reads-pg<br/>thistlewick)]
    subgraph world[demo, local only]
      V[visitors<br/>simulated shoppers]
    end
    A -. demo route .-> V
    V -. the public API .-> A
  end
  subgraph obs[observability]
    J[Jaeger]
  end
  P[Shoppers] -- scaling-reads.localhost:38080 --> EG --> A
  ns -. OTLP .-> J
```

- **Entry:** one `HTTPRoute`, `scaling-reads.localhost` to the app. The actuator is on a port of its own (8081), which no route
  reaches, and neither are the visitors. The route's timeout is 20 s, above the app's own limits. Nothing is retried on the way: a
  503 `busy` is an answer. On k3d a `BackendTrafficPolicy` (`route.envoyLimits`) raises Envoy's limits to 4,096, so that it is the app that says `busy`, with
  a `code` and a `Retry-After`.
- **The visitors call the app's Service directly,** as in compose. Their crowds don't pass the Gateway; browsers and API calls do.
- **NetworkPolicies,** for both ends of every call, and closed otherwise: the Gateway reaches the app; the app reaches
  Postgres, the cache and the visitors; the visitors reach the app and neither store; nobody reaches the internet. The data chart adds
  the same from the stores' side: the cache calls nobody, and Postgres' pod only the Kubernetes API, which CloudNativePG's instance manager needs. A list of allowed peers that is needed and empty stops the rendering: Kubernetes would read it as "anywhere".
- **Probes:** `startupProbe` and `livenessProbe` on `/actuator/health/liveness`, `readinessProbe` on `/actuator/health/traffic`: started,
  and not shutting down. Both stores are left out on purpose. All pods share them, so an outage would take every pod out of the
  Service, and the Gateway would answer 503 for cached pages too. `/actuator/health/readiness` has the database: watch that one.
- **Security:** non-root, read-only root filesystem with an emptyDir for `/tmp`, no capabilities, `RuntimeDefault` seccomp, no
  service-account token, no variables for every Service (`enableServiceLinks: false`).
- **When an app pod dies** nothing is lost. A change that was saved but not yet marked in the cache has left a note in Postgres; any
  other pod applies it, and a new pod does so before its port opens.

### One cache, on purpose

There is one cache node, here and in production: **no replica, no snapshots, nothing on disk.** That looks less available than it should,
and it is what keeps the promise "every read after a confirmed change shows it". The promise rests on a cache that is *empty* after a
failure, never *old*. Replication is asynchronous: a replica that takes over may lack the last marks. The notes for those changes
are already deleted, so it would serve the old page until it expires, up to 5 minutes.

The price: while the cache is away (a minute or more for a new node), pages come from Postgres, one query per product at a time and at most 14 per
pod. The shop is slower, not down. Postgres is sized for those minutes, not for a normal day.

For the same reason the cache's Deployment is `Recreate`: a second cache beside the first would take marks that the other never
hears of. ElastiCache's "durability" might allow a replica one day; nobody has tried it with this app.

## Environments

| | Local (k3d, verified) | Production (documented) |
|---|---|---|
| Cluster | k3d `showcase`, one node, k3s v1.36.8 | Amazon EKS, 3 nodes across 3 AZs |
| Routing | Envoy Gateway v1.10.1, plain HTTP | The platform team's Gateway (TLS terminates there), `thistlewick.example.com` |
| PostgreSQL | CloudNativePG 1.31, Postgres 18.7, one instance, `max_connections` 120 | Amazon RDS for PostgreSQL 18, Multi-AZ, TLS with its certificate checked, `max_connections` 300 |
| Cache | Valkey 9.2.2, 64 MB, `allkeys-lru`, nothing on disk | ElastiCache for Valkey, **one node**, `allkeys-lru`, TLS and AUTH, cluster mode off, no snapshots |
| A page is kept | 60 s | 5 minutes |
| Secrets | Made once by the data chart, kept on upgrades | AWS Secrets Manager, synced by External Secrets Operator |
| Traces | Jaeger, 100% sampled (the visitors' reads 2%) | OpenTelemetry Collector to the team's backend, 10% sampled |
| App pods | 1 | 2–6 (HPA) |
| Visitors, demo data, API docs | On | Off |

### Run it locally

```bash
showcase/k3d/platform.sh up                  # once: the cluster and its operators
showcase/scaling-reads/deploy/k3d.sh up      # images, data stores, app chart; prints the URLs
showcase/scaling-reads/deploy/k3d.sh reset   # uninstall everything and delete the namespace (data included)
```

Thistlewick is then at http://scaling-reads.localhost:38080, and Jaeger at http://jaeger.localhost:38080. `k3d.sh up` refuses while
another showcase app runs (locally or on k3d); `--replace` stops it first. The same by hand, from this folder:

```bash
../../../gradlew -p ../.. :scaling-reads:{app,visitors}:bootBuildImage
k3d image import -c showcase showcase-scaling-reads/{app,visitors}:latest
alias h='helm --kube-context k3d-showcase -n showcase-scaling-reads' k='kubectl --context k3d-showcase -n showcase-scaling-reads'
h upgrade --install scaling-reads-data helm/scaling-reads-data --create-namespace
# k3d.sh checks this archive's digest first; a `helm` that reads the address directly doesn't
h upgrade --install valkey https://github.com/valkey-io/valkey-helm/releases/download/valkey-1.1.1/valkey-1.1.1.tgz -f values-valkey.yaml
k wait --for=condition=Ready cluster.postgresql.cnpg.io --all --timeout=300s
k wait --for=jsonpath='{.status.applied}'=true database.postgresql.cnpg.io --all --timeout=120s
k rollout status deployment/valkey --timeout=120s
h upgrade --install scaling-reads helm/scaling-reads -f values-local.yaml --wait --timeout 8m
```

### Verified on 2027-01-01, by the builder

- `helm lint` on both charts (local and production values); `helm template | kubeconform -strict` against Kubernetes 1.36 and the CRD
  schemas (datree's CRDs-catalog): 11 app resources with the local values, 8 with production's, 6 in the data chart, 6 of Valkey, all valid.
- Installed from an empty namespace in 64, 67 and 70 s (images already built), every pod ready without a restart. `k3d.sh down` takes 8 s and
  leaves no pod or volume, `reset` 15 s. `up` over what a cut-off test left (app and cache scaled to 0, Postgres switched off) brings all of it back.
- **The acceptance journeys: 8 of 8 in one run** on a fresh install, no retries.
- **Who reaches whom:** 52 connections tried from inside the pods (the stores' too), from a pod of nobody's and from the operator's namespace
  (`../qa/exploratory/k3d-network-policy.sh`): the 19 that should open do, the 33 others don't, and every closed address was opened by somebody who may.
  With its calls closed but for the Kubernetes API, Postgres could still be installed from nothing, switched off and on, killed, and its pod deleted (once each): serving again after 15 s at most.
- **The database's certificate:** with `verify-full` the app connected to the local Postgres when the ConfigMap held its CA, and refused it when it held another one. With `require` it took both.
- **Two pods** (`k3d-two-pods.mjs`): changes at one and reads at the other, both ways, 80,405 reads; one killed in a stream of 4,000 reads that don't pass the Gateway, without an error (people who come through it got Envoy's bare 503 for 0.5 and 1.1 s, two kills); a rebuild's holder
  killed, the other answered after 1.0 s. No page older than a confirmed change.
- **The cache's pod deleted ten times** under changes at two pods: 65,855 reads, none older than a confirmed change.
- **A restart, an upgrade and its rollback** with 42 readers and writers at once through the Gateway (`k3d-rollout.mjs`): 71,871 reads and 9,691 changes, none lost, none older.
- **1,000 people at once** through the Gateway, seven times, and 1,600 once with Postgres frozen: each got the page or a 503 of the app's own. Nothing broke on the way.

**Memory on k3d** (`kubectl top`, right after the last two runs of the journeys): **0.7 GiB** for the namespace, of 1.6 GiB of limits. The k3d node used 2.5 GiB in all, with
the platform.

| Pod | In use | Limit |
|---|---|---|
| app | 300 MiB | 640 MiB |
| visitors (demo) | 253 MiB | 384 MiB |
| scaling-reads-pg | 128 MiB | 512 MiB |
| Valkey | 17 MiB | 128 MiB |

**Measured in QA** (2027-01-01, `../qa/QA.md`, run 3):
- Highest memory over 2¾ hours of journeys, crowds and outages: app 506 MiB (with 3,000 people at once), visitors 299, Postgres 268, Valkey 24.
- After a freeze of the cache the open note was applied after 0.2 to 1.0 s (J6 step 5, five times). After a kill of the only pod the first page came 12 to 14 s after the one before it (J7 step 2, five times).
- 1,100 to 3,000 people at once on two pods, 16 crowds: every answer was the app's, a page or `busy`. Once, with 3,000, 434 connections timed out without an answer.
- A crowd of 1,000 on one pod cost more than one query in 6 of 6 tries just after a start (17 to 85 queries), 3 of 3 on a pod that was minutes old and had never had a crowd (116 to 159), and 1 of 6 right after another crowd (69). With 300 people: 0 of 9.

**Differences from compose:**
- Valkey 9.2.2 takes the place of Redis 8.12.1. The journeys and the hardest exploratory checks passed with it on compose first.
- The app listens on 8080, its actuator on 8081. No store has a port on the host.
- **A killed app is away longer:** Kubernetes starts a new pod, and until it is ready the Gateway answers its own bare 503. In J7 the first page came 12 and 13 s after the one before the kill (compose: 6 s).
- **Odd paths:** Envoy resolves `.` and `..` before the app sees a path, and answers `%00` with its own bare 400. The app refuses these itself on compose. Nothing private can be reached that way.
- **A crowd on a quiet app** can wait more than 200 ms for the cache, which then counts as away for up to a second: more queries, no old page (numbers above, and the README's known limits).
- A Postgres that stands still for 30 s is restarted: frozen for 90 s, it was killed after 37 and served again after 40. Compose leaves it frozen. A frozen cache
  stays frozen on both (90 s, no restart): its probes run inside its container, and can't start there.

## Configuration and secrets

Every value reaches the services as an environment variable from the workload's ConfigMap (`templates/configmaps.yaml`), under the
names of `.env.example`. A changed ConfigMap rolls the Deployments (checksum annotation). `INSTANCE_NAME` is the pod's name: a page
says which instance built it.

| Secret | Keys | Read by |
|---|---|---|
| `thistlewick-db` | `username`, `password` | the app (locally also CloudNativePG, which applies a changed password) |
| `thistlewick-cache` | `REDIS_PASSWORD` | the app (locally also the Valkey chart) |

Locally the data chart makes them, at random, and keeps them on upgrades. In production External Secrets Operator syncs them from AWS
Secrets Manager.

In production the app also checks who the database is (`sslmode=verify-full`). The CA's certificates, which are public, are in the ConfigMap that
`database.caConfigMap` names, under the key `ca.pem`. (`sslmode=require` would encrypt, but take any server's certificate.)

**Don't change without reading:** `cache.ttl` (the chart refuses less than 30 s, as the app does: a mark must outlive every rebuild
it has to refuse), and the app's `javaToolOptions` (64 MB of direct memory and G1 each closed a finding, `../qa/QA.md`).

## Scaling, and what to watch

| Workload | Scales how | Why it can | Watch |
|---|---|---|---|
| app | HPA on CPU (70%), 2–6 | It keeps nothing that another pod would miss | `http_server_requests_seconds` (5xx, share above 250 ms), `api_requests_refused_total`, `thistlewick_database_waiting` |
| Postgres | Vertical | One writer. On a normal day it has little to do | connections, and `thistlewick_database_reads` while the cache is away |
| Cache | Vertical | One node, see above | `evicted_keys`, memory. Pages it drops are made again |

- **The limits are per pod:** 14 reads at the database, 400 requests waiting for it, 512 in all. With the cache away, six pods may have 84 reads at Postgres.
- **Connections:** (most pods + 1 new + as many that are leaving) × 20 + 20 for others: 280 of 300 in production, 120 of 120 here with two pods. Kubernetes
  doesn't count a leaving pod any more and goes on to the next, but a pod may keep its connections for up to 35 s, and a new one can be ready after 10. So several can be leaving at once,
  at most all the old ones. This is the worst case worked out, not measured. The chart refuses to render values that could ask for more. RDS' own default would be enough too:
  [memory / 9,531,392](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/CHAP_Limits.html#RDS_Limits.MaxConnections), about 830 on a db.m7g.large (worked out from AWS's example for that size, 2027-01-01).
- **A rush is over before an HPA acts:** scale-up waits for 180 s of sustained load, so that a JVM's start adds no pod. Before a day in the papers, raise `minReplicas`.
- **Roll out in a quiet hour.** A crowd on a new pod can make it count the cache as away for up to a second ("Differences from compose"). Nobody sees anything wrong.
- **Rollouts:** one pod more at a time. A stopped pod goes on serving for 5 s (`preStopSeconds`), until nobody sends it requests any more, then has 20 s to finish.
- **Where pods go:** pods prefer different nodes and zones (`topologySpreadConstraints`, as a wish). `minAvailable: 1` with two or more pods; a single pod gets no disruption budget, so a drain never blocks.
- **No CPU limits,** only requests: a limit of one CPU throttled payment-system's services in 18–26% of the scheduler's periods
  (`../../payment-system/deploy/DEPLOYMENT.md`, "CPU limits").
- **Metrics:** `networkPolicy.metrics` names who may read the actuators. Without it Prometheus gets nothing.

## SLOs and alerts

These are proposals. No target was tested over time.

| SLO | Target (30 days) | Measured from | Alert |
|---|---|---|---|
| People are served | 99.9% of requests not 5xx and not refused | `http_server_requests_seconds_count`, `api_requests_refused_total` | 2% of the budget in an hour (14.4×), and still going on; or no pod reports anything for 2 min |
| Product pages are quick | 99% under 250 ms | `http_server_requests_seconds_bucket{le="0.25"}` against the count | more than 1% slower for 10 min |
| The cache is used | — | `thistlewick_cache_open` of every pod | 0 on any pod for 2 min |
| Nobody queues for Postgres | — | `thistlewick_database_waiting` | above 200 of 400 places on any pod for 2 min |

The limit on requests refuses before a request is measured, so those `busy` answers are only in `api_requests_refused_total`: without it the
first SLO would look best in the worst minute. The rules, tried with `promtool test rules` (Prometheus 3.17.0, 2027-01-01: silent when all is
well; each fires on its own trouble), with the labels the app on k3d has; `namespace` is the scraper's:

```yaml
groups:
  - name: thistlewick
    rules:
      # The share of requests that weren't served. `busy` from the limit on requests is counted apart: it is said before a request is measured.
      - record: thistlewick:unserved:ratio5m
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="thistlewick", status=~"5.."}[5m]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="thistlewick"}[5m])))
            / (sum(rate(http_server_requests_seconds_count{namespace="thistlewick"}[5m])) + sum(rate(api_requests_refused_total{namespace="thistlewick"}[5m])))
      - record: thistlewick:unserved:ratio1h
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="thistlewick", status=~"5.."}[1h]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="thistlewick"}[1h])))
            / (sum(rate(http_server_requests_seconds_count{namespace="thistlewick"}[1h])) + sum(rate(api_requests_refused_total{namespace="thistlewick"}[1h])))
      - alert: ThistlewickNotServing         # 2% of the month's budget in an hour
        expr: thistlewick:unserved:ratio1h > 14.4 * 0.001 and thistlewick:unserved:ratio5m > 14.4 * 0.001
        labels: { severity: page }
      - alert: ThistlewickGone               # no pod reports anything: every other rule here is silent then
        expr: absent(thistlewick_cache_open{namespace="thistlewick"})
        for: 2m
        labels: { severity: page }
      - alert: ThistlewickPagesSlow
        expr: |
          1 - sum(rate(http_server_requests_seconds_bucket{namespace="thistlewick", method="GET", uri="/api/products/{id}", le="0.25"}[15m]))
            / sum(rate(http_server_requests_seconds_count{namespace="thistlewick", method="GET", uri="/api/products/{id}"}[15m])) > 0.01
        for: 10m
        labels: { severity: page }
      - alert: ThistlewickWithoutCache
        expr: min(thistlewick_cache_open{namespace="thistlewick"}) == 0
        for: 2m
        labels: { severity: ticket }
      - alert: ThistlewickWaitsForPostgres   # more than half of a pod's 400 places
        expr: max(thistlewick_database_waiting{namespace="thistlewick"}) > 200
        for: 2m
        labels: { severity: page }
```

**Gap: the promise itself has no metric.** Whether anybody saw an older page can't be told by the app. `GET /api/products/{id}/check` compares one
product's books with its cached copies; ask it once a minute for a few popular products, and page on any `agrees: false` that lasts.

## Runbook

First say which cluster and namespace both tools mean: `alias kubectl='kubectl --context <CLUSTER> -n thistlewick' helm='helm --kube-context <CLUSTER>'`, on k3d
`alias kubectl='kubectl --context k3d-showcase -n showcase-scaling-reads' helm='helm --kube-context k3d-showcase -n showcase-scaling-reads'` (and leave out `-n thistlewick` below).

The steps marked † need the production services and were worked out from their documentation. The others were tried on k3d on 2027-01-01 (the restore with `pg_dump` and `pg_restore --clean`).

| Task | How |
|---|---|
| Before the first install † | On the database server: the role `thistlewick`, the database it owns, `REVOKE CONNECT … FROM PUBLIC`, and the extension `pg_stat_statements` if you want to count rebuilds (`../postgres/init.sh` has the statements; RDS's master user isn't a superuser and needs `GRANT thistlewick TO <master>` before the `CREATE DATABASE`). The cluster must enforce NetworkPolicies and have a Metrics Server: on EKS the network plugin does the first only with [`enableNetworkPolicy`](https://docs.aws.amazon.com/eks/latest/userguide/cni-network-policy-configure.html), and the [Metrics Server](https://docs.aws.amazon.com/eks/latest/userguide/metrics-server.html), which the HPAs need, isn't installed. The cache with the settings above, and the two Secrets. The ConfigMap with Amazon's CAs: download [`global-bundle.pem`](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/UsingWithRDS.SSL.html), then `kubectl create configmap thistlewick-db-ca -n thistlewick --from-file=ca.pem=global-bundle.pem`. |
| Deploy | `helm upgrade --install scaling-reads helm/scaling-reads -n thistlewick -f values-production.yaml --set image.tag=<GIT_SHA> --wait`. Flyway migrates on start; keep migrations additive (expand, then contract in a later release). |
| Roll back | `helm rollback scaling-reads <revision> -n thistlewick --wait`. Safe while the older release works with the newer schema and the older page format. |
| Change the number of pods | In the values file, then `helm upgrade` as under *Deploy*, with `--set image.tag=` and the tag that runs now (in production's file it is a placeholder). After `kubectl scale` to 2, Helm refused the next upgrade, rollback or `k3d.sh up` with a conflict over `.spec.replicas` (10 of 11 times; the app goes on as it was); `--force-conflicts` gets past it. With an HPA the chart sets no number, so this shouldn't happen (not tried). |
| Empty the cache | `kubectl exec deployment/valkey -- sh -c 'REDISCLI_AUTH="$VALKEY_PROBE_PASSWORD" valkey-cli FLUSHALL'`. Under load it costs one query for each product somebody asks for. In production, where no pod has a shell: † `aws elasticache reboot-cache-cluster --cache-cluster-id <ID> --cache-node-ids-to-reboot 0001`, which [clears the node](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/nodes.rebooting.html). |
| Restore the database | The cache remembers higher versions than a restored database has, and goes on showing what was undone (tried: the undone price came from the cache). So, in this order: `kubectl scale deployment/app --replicas=0`; `kubectl wait --for=delete pod -l app.kubernetes.io/name=app --timeout=60s` (a pod that is still leaving could put an old page back); restore (RDS: † to a new server, then put its address into `database.host` and upgrade with `helm`, naming the running image's tag); **empty the cache**; `kubectl scale deployment/app --replicas=2` (without an HPA the next `helm upgrade` needs `--force-conflicts`, see above). Emptied while old pods still run, it fills with the old pages again. |
| Postgres failed over | † RDS Multi-AZ copies every commit [synchronously](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZSingleStandby.html), so nothing to do. After a failover that may have lost commits (a replica promoted by hand): as after a restore. |
| Rotate the database password | Put the new one into the Secret, then `kubectl rollout restart deployment/app`. On k3d CloudNativePG gives it to the role by itself (after 1 s); in production † `ALTER ROLE thistlewick PASSWORD …` first. Open connections go on working meanwhile; new ones are refused, so do the steps together. |
| Rotate the cache's password | On k3d: the new one into the Secret, then `kubectl rollout restart deployment/valkey deployment/app`. Pages come from Postgres until both are back. In production † without a gap: [`modify-replication-group --auth-token … --auth-token-update-strategy ROTATE`](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/auth.html) (both work), sync the Secret, restart the app, then the same with `SET`. |
| The cache is away | Nothing to repair: pages come from Postgres, and a pod uses the cache again within seconds of its return, once every open note is applied. Look at `thistlewick_database_waiting`. If it grows, people are told `busy`: a bigger Postgres helps, more app pods don't. |
| The cache comes back, pages still from Postgres | `cache: AWAY` in `/api/system/health` with a healthy cache. The pod's log says why it counts as away. An instance looks for open notes first, so it also needs Postgres. |
| Postgres is down | Cached pages go on until they expire; the rest is 503 `database-unavailable`. Nothing to repair, sending a change again is safe. |
| A pod doesn't start | `kubectl logs deployment/app`. Without Postgres, Flyway fails and the pod is restarted with growing pauses until the database is back. Running pods go on. |
| "busy" for minutes | `api_requests_refused_total` grows: more than 512 requests at once on a pod. Few waiting for the database: add pods. Many: look for what is slow there first. |

## Monthly cost estimate (production)

Amazon Web Services, US East (N. Virginia), on-demand, 730 hours a month, **checked on 2027-01-01** in AWS's public price files, which back the
pages linked here.

| Item | Size | Unit price | Monthly |
|---|---|---|---|
| EKS cluster (standard support) | 1 | $0.10 per hour ([EKS](https://aws.amazon.com/eks/pricing/)) | $73.00 |
| EC2 worker nodes | 3 × m7g.large (2 vCPU, 8 GiB; Arm, so the images must be built for arm64) | $0.0816 per hour ([EC2](https://aws.amazon.com/ec2/pricing/on-demand/)) | $178.70 |
| RDS for PostgreSQL | db.m7g.large, Multi-AZ | $0.337 per hour ([RDS](https://aws.amazon.com/rds/postgresql/pricing/)) | $246.01 |
| its storage | 50 GB gp3, Multi-AZ | $0.23 per GB-month | $11.50 |
| ElastiCache for Valkey | 1 × cache.t4g.small | $0.0256 per node-hour ([ElastiCache](https://aws.amazon.com/elasticache/pricing/)) | $18.69 |
| Network Load Balancer | 1, about 1 NLCU | $0.0225 per hour + $0.006 per NLCU-hour ([ELB](https://aws.amazon.com/elasticloadbalancing/pricing/)) | $20.81 |
| NAT gateway (the nodes' images; no pod uses it) | 1, 20 GB | $0.045 per hour + $0.045 per GB ([VPC](https://aws.amazon.com/vpc/pricing/)) | $33.75 |
| Public IPv4 addresses | 4 (load balancer 3, NAT 1) | $0.005 per hour | $14.60 |
| Secrets Manager | 2 secrets | $0.40 each ([Secrets Manager](https://aws.amazon.com/secrets-manager/pricing/)) | $0.80 |
| **Total** | | | **about $600** |

**Assumptions:** a few thousand products. 2,000 products × 8 copies × 1.5 KB are about 24 MB of cache; the smallest sensible node has 1.37 GiB. The cluster is
Thistlewick's alone. Three nodes hold the HPA's maximum (6 pods: requests of 3 CPUs and 4.5 GiB); with one node down, the two others still
do. **Which traffic these sizes carry hasn't been measured.**
**Not priced:** CloudWatch, the tracing backend and the registry; backups beyond RDS's free retention; data transfer out; an identity provider; the rate
limit at the edge; a staging environment; KMS and per-request charges of Secrets Manager.

**Where the money goes:** two fifths of it is a database that is nearly idle on a normal day. It is sized for the minutes without a cache. A smaller
one is a fair choice if a slow shop in those minutes is acceptable. Savings Plans and reserved instances cut the nodes and the database without a trade-off in design.
