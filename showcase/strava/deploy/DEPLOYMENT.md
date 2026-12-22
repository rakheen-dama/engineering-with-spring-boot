# Deploying Fellmark (the strava showcase)

How the strava showcase runs on Kubernetes. The local plan is **installed and verified** on the k3d cluster `showcase`
(`showcase/k3d`). The production plan is **documented only**: nothing in this repository deploys anywhere but that local
cluster.

| File | What it is |
|---|---|
| `helm/strava/` | The app chart: gateway, activity-service, live-service, leaderboard-service, and the companions when `demo` is on. Installs no data store. |
| `helm/strava-data/` | Local only: a CloudNativePG cluster with five databases, a single-node Strimzi Kafka with the two topics, RustFS and the Job that prepares it, the network policies in front of them, and every Secret the app chart reads. |
| `values-valkey.yaml` | Local only: the cache, the official Valkey chart (1.1.1, Valkey 9.2.2) as a release of its own. |
| `values-local.yaml` | The app chart on k3d (installed). |
| `values-production.yaml` | The app chart in production (documentation; placeholders in `<ANGLE_BRACKETS>`). |
| `k3d.sh` | The local commands as one script: `up [--replace] [--no-build]`, `down`, `reset`, `status`. |

> **Before production.** `values-production.yaml` is not deployable as it is:
> 1. **There is no sign-in.** The switcher between people stands in for one, and `demo: false` turns it off: every call that
>    needs a person is then 401. `AthleteSwitcher` in the gateway has to be replaced by a class that checks an identity
>    provider's token.
> 2. **Storage takes a fixed access key.** activity-service can't use the pod's own identity (EKS Pod Identity), so it needs an
>    IAM user with a long-lived key.
> 3. **Encryption between pods.** Calls inside the namespace are plain HTTP, positions and caller tokens included. The answer
>    is mTLS from a service mesh, or TLS in the services.
> 4. **The phone is a web page,** which stops recording when the screen goes off (`../README.md`, "Known limits").

## Architecture

```mermaid
flowchart LR
  subgraph edge[envoy-gateway-system]
    EG[Gateway 'showcase'<br/>Envoy, *.localhost:80]
  end
  subgraph ns[namespace showcase-strava]
    GW[gateway<br/>UI, /api]
    GW --> A[activity-service]
    GW --> L[live-service]
    GW --> B[leaderboard-service]
    A --- PG[(strava-pg<br/>activity_0-3, leaderboard)]
    B --- PG
    A -- old routes --> S[(RustFS)]
    A -- outbox --> K[(Strimzi Kafka)]
    K -- friendships --> L
    K -- activities --> B
    L --- V[(Valkey<br/>live:*, board:*)]
    B --- V
    subgraph world[stand-in, local only]
      C[companions<br/>journals on a volume]
    end
    C -- like any phone --> GW
    GW -- the demo's routes --> C
  end
  subgraph obs[observability]
    J[Jaeger]
  end
  P[Athletes and friends] -- strava.localhost:38080 --> EG --> GW
  ns -. OTLP .-> J
```

- **Entry:** one `HTTPRoute`, `strava.localhost` to the gateway service. Browsers take `*.localhost` for a safe address, and
  a page may record on no other; in production that means https. Every actuator is on a management port (8081) that no route
  reaches. The route's timeout is 65 s, above the gateway's own limits (30 s to an answer's first byte, 30 s more to its last).
- **NetworkPolicies:** made from the `calls` lists and store flags in `values.yaml`, for both ends of every call, and closed
  otherwise. The data chart adds the same from the stores' side. No service can call another (they meet in Kafka), the companions
  reach the gateway and nothing behind it, and no pod reaches the internet. A list of allowed peers that is needed and empty
  stops the rendering: Kubernetes would read it as "anywhere".
- **Probes:** `startupProbe` and `livenessProbe` on `/actuator/health/liveness`, `readinessProbe` on `/actuator/health/traffic`:
  started, and not shutting down. The databases and the cache are left out on purpose. All pods share them, so an outage would
  take every pod out of its Service, and phones would get the Gateway's bare 503 instead of an answer they understand
  (`leaderboards-unavailable`, `being-rebuilt`). `/actuator/health/readiness` still has them: `/api/system/health` shows it.
- **Two users in the cache,** each allowed its own keys only, as in compose. The Valkey chart's probes sign in as the user
  `default`, so that one can't be switched off as compose does: it has a random password and may `PING`, nothing else.
- **Security:** non-root, read-only root filesystem with emptyDirs, no capabilities, `RuntimeDefault` seccomp, no service-account
  token, no variables for every Service (`enableServiceLinks: false`).

## Environments

| | Local (k3d, verified) | Production (documented) |
|---|---|---|
| Cluster | k3d `showcase`, one node, k3s v1.36.8 | Amazon EKS, 3 nodes across 3 AZs |
| Routing | Envoy Gateway v1.10.1, plain HTTP | The platform team's Gateway (TLS terminates there), `fellmark.example.com` |
| PostgreSQL | CloudNativePG 1.31, Postgres 18.7, one instance, five databases | Amazon RDS for PostgreSQL 18, Multi-AZ, TLS; a shard can move to a server of its own |
| Kafka | Strimzi 1.4, one KRaft node (Kafka 4.4.0), RF 1, `KafkaTopic` resources | Amazon MSK, 3 brokers, RF 3, `min.insync.replicas` 2, SASL/SCRAM over TLS; topics by Terraform |
| Cache | Valkey 9.2.2, 96 MB, `noeviction`, nothing on disk | ElastiCache for Valkey, two nodes in two AZs, TLS (`REDIS_TLS`), users, `noeviction`, **cluster mode off**: the scripts use several keys at once |
| Storage | RustFS 1.0.7, one node, a volume | Amazon S3, a private bucket |
| Secrets | Made once by the data chart, kept on upgrades | AWS Secrets Manager, synced by External Secrets Operator |
| Traces | Jaeger, 100% sampled | OpenTelemetry Collector to the team's backend, 10% sampled |
| Replicas | 1 each | gateway, activity-, live-service 2-4 (HPA); leaderboard-service 2 |
| Archiving | Every minute | Nightly, 03:30 UTC |
| Switcher, companions, simulated course, API docs | On | Off |

### Run it locally

```bash
showcase/k3d/platform.sh up          # once: the cluster and its operators
showcase/strava/deploy/k3d.sh up     # images, data stores, app chart; prints the URLs
showcase/strava/deploy/k3d.sh reset  # uninstall everything and delete the namespace (data included)
```

Fellmark is then at http://strava.localhost:38080, and Jaeger at http://jaeger.localhost:38080. `k3d.sh up` refuses while another
showcase app runs (locally or on k3d); `--replace` stops it first. The same by hand, from this folder:

```bash
../../../gradlew -p ../.. :strava:{gateway,activity-service,live-service,leaderboard-service,companions}:bootBuildImage
k3d image import -c showcase showcase-strava/{gateway,activity-service,live-service,leaderboard-service,companions}:latest
alias h='helm --kube-context k3d-showcase -n showcase-strava' k='kubectl --context k3d-showcase -n showcase-strava'
h upgrade --install strava-data helm/strava-data --create-namespace --set-file storage.setupScript=../storage-setup/setup.sh
# k3d.sh checks this archive's digest first; a `helm` that reads the address directly doesn't
h upgrade --install valkey https://github.com/valkey-io/valkey-helm/releases/download/valkey-1.1.1/valkey-1.1.1.tgz -f values-valkey.yaml
k wait --for=condition=Ready cluster.postgresql.cnpg.io --all --timeout=300s
k wait --for=jsonpath='{.status.applied}'=true database.postgresql.cnpg.io --all --timeout=120s
k wait --for=condition=Ready kafka.kafka.strimzi.io/strava --timeout=300s
k wait --for=condition=Ready kafkatopic.kafka.strimzi.io --all --timeout=120s
k rollout status deployment/valkey --timeout=120s
k rollout status deployment/rustfs --timeout=120s
k wait --for=condition=Complete job -l app.kubernetes.io/name=storage-setup --timeout=180s
h upgrade --install strava helm/strava -f values-local.yaml --wait --timeout 8m
```

### Verified on 2026-12-22

- `helm lint` on both charts (local and production values); `helm template | kubeconform -strict` against Kubernetes 1.36 and the CRD
  schemas (datree's CRDs-catalog): 23 app resources with the local values, 25 with production's, 23 in the data chart, 6 of Valkey, all valid.
- Installed from an empty namespace in 101 s (images already built), every pod ready without a restart, the companions' ten days of
  history there 4 s later. `k3d.sh down` takes 16 s and leaves no pod, volume or topic.
- **The acceptance journeys: 8 of 8,** once, no retries. `../qa/QA.md` has the numbers.
- **Who reaches whom:** 56 connections tried from inside every kind of pod and from one of nobody's
  (`../qa/exploratory/k3d-network-policy.sh`): the 16 that should open do, the 40 others don't.
- **Two pods of each service, one of each pair killed** while 20 phones saved, shared and followed (`../qa/exploratory/k3d-two-pods.sh`, two runs of
  each part): activity-, live- and leaderboard-service together, 394 and 428 rides; the gateway, 425 and 440 rides. Every ride was there point by
  point, each counted once, all 40 boards right. Phones were told little: 8 calls of about 2,700 got a 502 in the second run. In the first, 47 of 920 calls to
  live-service got a 503: the pod that was left had a cache call time out, probably because three JVMs were starting on the same laptop, and was back 0.9 s later.
- **A run that was cut off** with Kafka and Postgres switched off: `k3d.sh down` switches them on again and leaves nothing behind (102 s).
- **Two pods share the work:** in 60 s with 15 phones, activity-service's two answered 886 and 1,383 requests, live-service's 355 and
  545, leaderboard-service's 18 and 242 (few connections, each lives up to 30 s). A pod that comes back gets its share only as connections end.
- None of the 11 generated secrets is in any pod's log of the journeys, and every warning there belongs to an outage that a check caused, or to
  the first seconds of the install.

**Memory on k3d** (`kubectl top`, right after the journeys): **2.2 GiB** for the namespace, of 4.5 GiB of limits. The k3d node used
5.1 GiB in all, with the platform.

| Pod | In use | Limit |
|---|---|---|
| gateway | 250 MiB | 448 MiB |
| activity-service | 274 MiB | 512 MiB |
| live-service | 247 MiB | 384 MiB |
| leaderboard-service | 302 MiB | 448 MiB |
| companions (stand-in) | 192 MiB | 384 MiB |
| strava-pg | 172 MiB | 512 MiB |
| Kafka, its topic operator | 618 + 147 MiB | 1 GiB + 384 MiB |
| RustFS | 21 MiB | 384 MiB |
| Valkey | 4 MiB | 128 MiB |

**Differences from compose:**
- Valkey 9.2.2 takes the place of Redis 8.12.1. The user `default` may `PING` there; in compose it is off.
- Services listen on 8080, each actuator on 8081. The two topics are `KafkaTopic` resources (`*_CREATE_TOPICS=false`).
- **Things come back a little later:** Kubernetes looks at a pod every few seconds before it sends anything there. After Kafka's start a
  ride counted after 28 and 34 s (compose: 15 to 19 s; the limit is 60 s). After the cache's start the first board was there after 13.8 s, because the Valkey
  chart looks every 10 s; with the probes in `values-valkey.yaml` it took 4.1 and 5.2 s (compose: 2 to 3 s).
- A killed service is started again by Kubernetes; compose leaves one that was ended by `docker kill` down.

## Configuration and secrets

Every value reaches the services as an environment variable from the workload's ConfigMap (`templates/configmaps.yaml`), under the
names of `.env.example`. A changed ConfigMap rolls the Deployments (checksum annotation).

| Secret | Keys | Read by |
|---|---|---|
| `fellmark-db-activity`, `fellmark-db-leaderboard` | `username`, `password` | the databases' own service |
| `fellmark-cache` | `LIVE_REDIS_PASSWORD`, `LEADERBOARD_REDIS_PASSWORD` (locally also `DEFAULT_USER_PASSWORD`, for the probes) | live-service, leaderboard-service, each its own |
| `fellmark-storage` | `ACTIVITY_STORAGE_SECRET` (locally also `STORAGE_ADMIN_SECRET`, for RustFS and its setup Job) | activity-service |
| `fellmark-callers` | one token for each link from the gateway | the gateway, and each service its own |
| `fellmark-kafka` | `sasl.jaas.config` | production only: the three services that use Kafka |

Locally the data chart makes them, at random, and keeps them on upgrades. In production External Secrets Operator syncs them from AWS
Secrets Manager. Where people were is personal data: the databases, the bucket, the topics' storage and the backups are to be
encrypted at rest, and a deleted activity stays in backups until they expire.

**The shards' order is configuration that must never change.** `database.activityShards` is a list, and an athlete's shard is a hash
modulo its length. Moving a shard to another server is safe (change its `host`); adding, removing or reordering entries makes athletes'
activities disappear from view. Adding shards needs a migration, or consistent hashing (`../ORIGIN.md`).

## Scaling, and what to watch

| Workload | Scales how | Why it can | Watch |
|---|---|---|---|
| gateway | HPA on CPU, 2-4 | It keeps nothing | `http_server_requests_seconds`: the share above 500 ms, and 5xx; `api_requests_refused_total` |
| activity-service | HPA on CPU, 2-4 | Saving may be repeated anywhere; the relay, archiving and the sweep each hold a lock per shard | refused requests, `hikaricp_connections_pending` |
| live-service | HPA on CPU, 2-4 | Sessions are in the cache. One pod reads the friendships' one partition and writes for all | refused requests, consumer lag |
| leaderboard-service | Fixed 2 | Four partitions, two consumers a pod: a third pod would only answer reads | consumer lag, 503 `being-rebuilt` |
| Postgres | Vertical, then a server per shard | One writer | connections: up to 4 × 20 + 2 × 8 = 96, more while pods are replaced |
| Cache | Vertical | One primary | memory: at `maxmemory` it refuses writes, so following and the boards stop. It never evicts |

- **HPA behaviour:** scale-up waits for 180 s of sustained load, so a JVM's start adds no pod; scale-down waits 300 s.
- **Rollouts:** a stopped pod goes on serving for 5 s (`preStopSeconds`), until nobody sends it requests any more, and then has 35 s to
  finish. A phone repeats what failed, so a rollout costs athletes nothing.
- **Where pods go:** two pods of a service prefer different nodes and zones (`topologySpreadConstraints`, as a wish).
- **Disruption budgets:** `minAvailable: 1` for every workload with two or more pods. Single pods get none, so a drain never blocks.
- **No CPU limits,** only requests: a limit of one CPU throttled payment-system's services in 18-26% of the scheduler's periods
  (`../../payment-system/deploy/DEPLOYMENT.md`, "CPU limits").
- **Metrics:** `networkPolicy.metrics` names who may read the actuators. Without it Prometheus gets nothing.

## SLOs and alerts

These are proposals. No target was tested over time.

| SLO | Target (30 days) | Measured from | Alert |
|---|---|---|---|
| Saving works (`PUT` of points and of an activity) | 99.95% not 5xx | `http_server_requests_seconds_count` on the gateway, by method and status | 2% of the budget in 1 h (14.4×), 5% in 6 h (6×) |
| Reading works (feed, activity, boards) | 99.9% not 5xx | the same | the same rates |
| Latency, all but routes | 99% under 500 ms | the gateway's `http_server_requests_seconds_bucket{le="0.5"}` against its count (the chart asks for the buckets) | more than 1% above 500 ms for 15 min |
| Following | 99.5% of polls not 5xx | the same, `/live` | below 98% for 10 min |
| Boards are fresh | 99% of saves counted within 15 s | consumer lag of the group `leaderboard-service` | lag growing for 10 min |

Saving comes first: a phone keeps its copy and repeats, so a short outage loses nothing, but athletes see "waiting" and worry.

**Gaps.** No metric shows how old the oldest event in the outbox is, how many routes wait to be archived, or when archiving last ran.
Until something exports them, they need a scheduled SQL check on each shard. An event that Kafka refuses for good holds up its shard's
events behind it, and only that check would show it.

## Runbook

The steps marked † were worked out from the code and the documentation. They have not been rehearsed: do that before relying on them.

| Task | How |
|---|---|
| Before the first install † | On the database server: the roles `activity` and `leaderboard`, the five databases with these owners, and `REVOKE CONNECT … FROM PUBLIC` on each. `../postgres/init.sh` has the statements; Flyway makes tables, not databases. Also the topics (names and settings: `../contracts/events.md`), the bucket, the cache's users, and the Secrets above. |
| Deploy | `helm upgrade --install strava helm/strava -n fellmark -f values-production.yaml --set image.tag=<GIT_SHA> --wait`. Flyway migrates all four shards on start; keep migrations additive (expand, then contract in a later release). |
| Roll back | `helm rollback strava <revision> -n fellmark --wait`. Safe while the older release works with the newer schema. |
| Rotate a database password † | `ALTER ROLE … PASSWORD` on RDS, the new value in Secrets Manager, then `kubectl rollout restart` the service once it is synced. Open connections go on working meanwhile; new ones are refused, so do the steps together. |
| Rotate a cache password † | An ElastiCache user can have two passwords: add the new one, sync, restart the service, remove the old one. |
| Rotate the storage key † | Make a second access key, put its id into the values and its secret into Secrets Manager, roll activity-service, delete the first. |
| Rotate a caller token † | Both ends read the same key and a service accepts one token. Restart both together in a quiet hour: calls between an old and a new pod are 401 until both have rolled. Phones repeat a save after a 401. |
| Postgres fails over or is down | Saving and the feed answer 503 `database-unavailable`, and phones repeat. Nothing to repair. A save that broke during its commit may have worked; repeating it is safe. |
| The cache lost its memory | Nothing to do. The boards are made again from `efforts` and the friendships' copy from Kafka; until then readers get 503 `being-rebuilt`, never a part of a board. Friends see a ride again with its next update. |
| The cache is full | Writes are refused (`noeviction`). Give it more memory; look for athletes who aren't real, since live-service doesn't know people. |
| Kafka is down | Saving goes on; events wait in the outbox, and boards and friendships lag. They catch up by themselves. |
| Kafka lost its data † | Make the topics again with the same settings. activity-service sees within a minute that `fellmark.friendships` is another topic, by its id, and tells it every friendship again. Activities that leaderboard-service hadn't read are **not** told again: they count on no board until they are changed. |
| Storage is down | Routes older than three months can't be shown (the page shows figures and an outline). Archiving goes on when it is back; a month is dropped from Postgres only after its copies were read back. |
| Restore a shard † | RDS restores a whole server to a new one, never one database in place. Restore to a new server, point **only the damaged shard's** `host` at it and roll activity-service; leave the others and `leaderboard` where they are. Before it takes requests, move its sequence `friendship_versions` well past the highest version ever given (the topic `fellmark.friendships` has it): otherwise later changes look older than those live-service knows, and it ignores them. What was saved on that shard since is gone, and phones have forgotten their copies. The boards go on counting it, because `efforts` has it: delete the rows of that shard's activities that it no longer has, then empty the cache so that the boards are made again. **Don't restore `leaderboard` to the same moment:** it would lose the other shards' activities since, and Kafka's offsets don't go back with it. |
| Restore `leaderboard` † | Restore to a new server, point `database.leaderboard` at it. Stop leaderboard-service, reset the group `leaderboard-service` to a little before the restore point (events repeat harmlessly; the topic keeps 7 days), start it, and empty the cache. |
| Restore the bucket † | From S3's versions. Routes in it exist nowhere else: turn versioning on, and never expire current versions. |
| "busy" for minutes | More requests than places. Look for what is slow: the database pools, then the cache. |

## Monthly cost estimate (production)

Amazon Web Services, US East (N. Virginia), on-demand, 730 hours a month. EKS, ElastiCache, MSK, S3 and Secrets Manager were **checked on
2026-12-22** in AWS's public price files, which back the pages linked here; the others on 2026-12-20 for payment-system (EC2's on 2026-12-17).

| Item | Size | Unit price | Monthly |
|---|---|---|---|
| EKS cluster (standard support) | 1 | $0.10 per hour ([EKS](https://aws.amazon.com/eks/pricing/)) | $73.00 |
| EC2 worker nodes | 3 × m7g.large (2 vCPU, 8 GiB; Arm, so the images must be built for arm64) | $0.0816 per hour ([EC2](https://aws.amazon.com/ec2/pricing/on-demand/)) | $178.70 |
| RDS for PostgreSQL | db.m7g.large, Multi-AZ | $0.337 per hour ([RDS](https://aws.amazon.com/rds/postgresql/pricing/)) | $246.01 |
| its storage | 200 GB gp3, Multi-AZ | $0.23 per GB-month | $46.00 |
| ElastiCache for Valkey | 2 × cache.t4g.small | $0.0256 per node-hour ([ElastiCache](https://aws.amazon.com/elasticache/pricing/)) | $37.38 |
| Amazon MSK brokers | 3 × kafka.m7g.large | $0.204 per broker-hour ([MSK](https://aws.amazon.com/msk/pricing/)) | $446.76 |
| MSK storage | 3 × 100 GB | $0.10 per GB-month | $30.00 |
| S3 storage | 260 GB, a year of old routes | $0.023 per GB-month ([S3](https://aws.amazon.com/s3/pricing/)) | $5.98 |
| S3 requests | 3 million PUTs | $0.005 per 1,000 | $15.00 |
| Network Load Balancer | 1, about 1 NLCU | $0.0225 per hour + $0.006 per NLCU-hour ([ELB](https://aws.amazon.com/elasticloadbalancing/pricing/)) | $20.81 |
| NAT gateway (the nodes' images; no pod uses it) | 1, 20 GB | $0.045 per hour + $0.045 per GB ([VPC](https://aws.amazon.com/vpc/pricing/)) | $33.75 |
| Public IPv4 addresses | 4 (load balancer 3, NAT 1) | $0.005 per hour | $14.60 |
| Secrets Manager | 6 secrets | $0.40 each ([Secrets Manager](https://aws.amazon.com/secrets-manager/pricing/)) | $2.40 |
| **Total** | | | **about $1,150** |

**Assumptions:** 100,000 activities a day of an hour each with a point every 2 s, at about 4 bytes a point (the lesson's measurement), so
0.7 GB of routes a day: three to four months of them in Postgres, the rest in S3 through its free gateway endpoint. The
cluster is Fellmark's alone. Three nodes hold the HPAs' maximum (14 pods, requests of 3.5 CPUs and 6.1 GiB); with one node down, the
two others still do. **Whether these sizes carry that load hasn't been measured.**
**Not priced:** CloudWatch, the tracing backend and the registry; backups beyond RDS's free retention; data transfer out, which grows with
how many routes people open; an identity provider; a staging environment; KMS and per-request charges of Secrets Manager.

**Where the money goes:** MSK is two fifths of it, for two topics that carry little. The smallest brokers (kafka.t3.small, about $100 for
three) are meant for development; Savings Plans and reserved instances cut the nodes and the database without a trade-off in design.
