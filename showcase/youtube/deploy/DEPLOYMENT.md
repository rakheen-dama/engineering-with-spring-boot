# Deploying Benchreel (the youtube showcase)

How the youtube showcase runs on Kubernetes. The local plan is **installed and verified** on the k3d cluster `showcase`
(`showcase/k3d`). The production plan is **documented only**: nothing in this repository deploys anywhere but that local cluster.

| File | What it is |
|---|---|
| `helm/youtube/` | The app chart: gateway, video-service, processing-service, and the edge (nginx) when `edge.enabled` is on. Installs no data store. |
| `helm/youtube-data/` | Local only: two CloudNativePG clusters (video-service's database, Temporal's two), RustFS with the event relay beside it and the Job that prepares it, the network policies in front of the stores, and every Secret. |
| `values-valkey.yaml` | Local only: the official Valkey chart, for the cache. |
| `values-temporal.yaml` | Local only: Benchreel's part of its Temporal server. The rest, and the script that installs Temporal's official chart, are shared: `showcase/k3d/temporal.sh`, `temporal-values.yaml`. |
| `values-local.yaml` | The app chart on k3d (installed). |
| `values-production.yaml` | The app chart in production (documentation; placeholders in `<ANGLE_BRACKETS>`). |
| `k3d.sh` | The local commands as one script: `up [--replace] [--no-build]`, `down`, `reset`, `status`. |

> **Before production.** `values-production.yaml` is not deployable as it is:
> 1. **There is no sign-in.** A switcher stands in for one. With these values it is off, and then every call that needs a person is 401.
>    One class in the gateway, `PeopleSwitcher`, has to be replaced by one that checks a token.
> 2. **The CDN's function and the event Lambda are sketches** (below). Nobody has run them.
> 3. **A clip can't be taken down,** and if it could, the CDN would keep its copies.
> 4. **ffmpeg opens strangers' files in the service's own container.** It wants a sandbox (gVisor or a small virtual machine, through a `runtimeClassName`, which the chart doesn't have yet).
> 5. **Fixed keys for storage.** The code knows no IAM roles. Calls between the pods aren't encrypted, and nothing limits one caller.

## Architecture

```mermaid
flowchart LR
  subgraph eg[envoy-gateway-system]
    EG[Gateway 'showcase'<br/>Envoy, *.localhost:80]
  end
  subgraph ns[namespace showcase-youtube]
    GW[gateway<br/>UI, /api] --> V[video-service] & P[processing-service<br/>ffmpeg]
    E[edge<br/>8080 watching, 8081 upload door] --> S
    subgraph pod[storage's pod]
      S[(RustFS)] -- a file is complete --> L[event relay]
    end
    L --> P
    V --> PG[(youtube-pg)] & R[(valkey)] & S
    P --> S & V
    P --> T[Temporal: frontend,<br/>history, matching, worker] --> PG2[(temporal-pg)]
  end
  B[Browsers] -- youtube.localhost:38080 --> EG --> GW
  B -- upload. and watch.youtube.localhost --> EG --> E
  ns -. OTLP .-> J[Jaeger]
```

- **Three public names.** `youtube.localhost` is the page and `/api`; `upload.youtube.localhost` and `watch.youtube.localhost` go to the edge's two ports, whole, so the edge's own
  rules decide. They are names and not paths because the page's policy tells them apart by origin. **An upload's signature covers the name and the port** that the browser sends,
  so `uploadBaseUrl` must be exactly that.
- **Time limits.** The page has 30 s, above the gateway's own 10 s. **The edge's two routes have no limit on a whole request,** only on one that stands still for 150 s: Envoy's own limit of 15 s cut a slow download in the middle
  (see "What was tried"). Envoy gives an idle connection up after 30 s, before nginx or the gateway closes it. Nothing is retried on the way: page and player repeat by themselves.
- **The shared proxy doesn't log the edge's requests.** Their addresses are permissions. `showcase/k3d/manifests/gateway.yaml` leaves these two hosts out and every other line as it was; `k3d.sh up` applies it each time, because
  an older cluster doesn't have the rule. The edge logs them itself, without the address. If Envoy answers by itself there (a 503 while the edge starts), nobody writes it down.
- **Storage's events.** RustFS looks for its event target once, when it starts. So the relay is a [sidecar](https://kubernetes.io/docs/concepts/workloads/pods/sidecar-containers/) in storage's pod: Kubernetes starts storage only when the
  relay answers, at every start of the pod. Events wait on storage's volume until processing-service has answered. Before the app is installed the relay logs that it can't find processing-service: harmless.
- **Two Postgres servers.** Compose promises that clips go on being transcoded while Postgres is away; with Temporal's tables in the same server they wouldn't.
- **NetworkPolicies,** for both ends of every call, and closed otherwise. They matter most for processing-service, where ffmpeg opens strangers' files: it reaches storage, Temporal and video-service's API, the trace collector and DNS, but no database, no cache, no
  actuator and not the internet. **One way out is left: names.** The cluster's DNS asks the internet for those it doesn't know, so data could leave inside questions. In production a DNS firewall closes that.
- **Probes:** started and not shutting down, without the stores. All pods share those, so an outage would take every pod out of its Service, and people would get a bare 503 instead of the app's own. `/actuator/health/readiness` has the database or Temporal: watch that one.
- **Memory of processing-service: 2,304 MiB,** where Compose has 1,536. With cgroup v2, Kubernetes [ends the whole container](https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/) when one process in it goes over the limit, and not ffmpeg alone. Three ffmpeg may have 477 MiB each,
  and the JVM takes about 450, so together they stay under it (a sum, not measured here).
- **Security:** non-root, read-only root filesystem, no capabilities, `RuntimeDefault` seccomp, no service-account token, in every pod.
- **Stopping:** a pod serves for 5 s more, then finishes what it has begun. ffmpeg isn't waited for: its piece goes to another pod, so a rollout has at most three pieces per pod done again.

### Temporal

Each clip is a workflow, so how far it is is the Temporal server's. On k3d it is a server of Benchreel's own, in its namespace, with its databases on `temporal-pg`: `down` forgets the runs together with the clips. Compose has Temporal's development
server instead, one process with a file. The namespace is called `default` there, and the chart's Job makes one of that name here. On a new and empty database one or two of the four servers restart once: each wants to write the cluster's record, and one wins.

**In production** the same chart, with a values file of its own (not written here, and not tried): a namespace of its own and its own Postgres, two each of frontend, history and matching, `numHistoryShards: 512`, a NetworkPolicy in front of port 7233
(it has no authorizer) and the UI behind the team's sign-in. What uber's guide says about it holds here too (`../../uber/deploy/DEPLOYMENT.md`, "Temporal"). **Temporal Cloud** needs TLS and a key, which processing-service can't set yet, and every heartbeat is a paid action: a
running task sends one a second.

**If its data is lost,** nothing that is published is: processing-service asks video-service every 30 s for clips that wait, and begins them again (read in the code, not rehearsed on Kubernetes).

### The CDN (a sketch, not tried)

In production there is no edge. Browsers send parts to S3 itself, and watch through CloudFront, with the bucket closed to everybody else (origin access control). The signed address stays as it is, and a
[CloudFront Function](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/functions-javascript-runtime-20.html) on *viewer request* checks it:

```js
import cf from 'cloudfront';
const crypto = require('crypto');
const secrets = cf.kvs();                 // the function's key value store, with EDGE_SECRET in it
const ADDRESS = /^\/v\/([A-Za-z0-9_-]{22})\/([0-9]{1,12})\/([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\/([A-Za-z0-9_-]+(?:[.\/][A-Za-z0-9_-]+)*)$/;
const no = (statusCode) => ({ statusCode, headers: { 'access-control-allow-origin': { value: '*' } } });

async function handler(event) {
    const request = event.request;
    const found = ADDRESS.exec(request.uri);
    if (!found) return no(404);
    const expires = found[2], clip = found[3];
    const text = `${expires}/${clip} ${await secrets.get('EDGE_SECRET')}`;
    if (crypto.createHash('md5').update(text).digest('base64url') !== found[1]) return no(403);
    if (Number(expires) * 1000 < Date.now()) return no(410);
    request.uri = `/media/${clip}/${found[4]}`;      // no token in the cache's key: all viewers share one copy
    return request;
}
```

Its logic gave the right answer to the 9 cases of `../contracts/vectors/watching.json` in Node. **It never ran in CloudFront.** `EDGE_SECRET` is in the function's key value store, and changes together with video-service's. A response headers policy has to add
`Access-Control-Allow-Origin: *` to what S3 answers.

### The event Lambda (a sketch, not tried)

S3 tells an SQS queue that a file is complete, and a small function in the VPC passes it on, in the relay's place:

```js
export const handler = async ({ Records }) => {
    const again = [];
    for (const { messageId, body } of Records) {
        const answer = await fetch(`${process.env.PROCESSING_URL}/storage-events`, {
            method: 'POST', body, signal: AbortSignal.timeout(10_000),
            headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${process.env.STORAGE_EVENTS_TOKEN}` },
        }).catch(() => null);
        if (!answer?.ok) again.push({ itemIdentifier: messageId });      // stays in the queue
    }
    return { batchItemFailures: again };
};
```

It needs `ReportBatchItemFailures`, a dead-letter queue, and a way to processing-service from outside the cluster, such as an internal load balancer, which the chart doesn't have. **Without it everything still works, later:** processing-service
asks for clips that have waited for a minute.

## Environments

| | Local (k3d, verified) | Production (documented, never run) |
|---|---|---|
| Cluster | k3d `showcase`, one node, k3s v1.36.8 | Amazon EKS, 3 nodes for the services and 2 for transcoding, more of those when it is busy |
| Routing | Envoy Gateway v1.10.1, plain HTTP, three names | The platform team's Gateway (TLS terminates there) for the page; S3 and CloudFront for the rest |
| PostgreSQL | CloudNativePG 1.31, Postgres 18.7, two single instances | Amazon RDS for PostgreSQL 18, Multi-AZ, TLS with its certificate checked; a second one for Temporal |
| Cache | Valkey 9.2.2 (official chart), nothing on disk | ElastiCache for Valkey with a replica, TLS |
| Storage | RustFS 1.0.7, one pod, 10 GiB asked for | Amazon S3, one private bucket |
| Watching | The edge: nginx, 512 MB of cache | CloudFront |
| Storage's events | RustFS, its relay | S3, SQS, a Lambda |
| Temporal | Chart 1.9.0, server 1.32.3, one pod of each service, 16 shards | The same chart in a namespace of its own, two of each but the worker, 512 shards |
| Secrets | Made once by the data chart, kept on upgrades | AWS Secrets Manager, synced by External Secrets Operator |
| Traces | Jaeger, 100% sampled | OpenTelemetry Collector to the team's backend, 10% sampled |
| Pods | 1 each | gateway and video-service 2–4, processing-service 2–10 (HPA) |
| Largest file, longest clip | 500 MB, 10 minutes | 5 GB, 60 minutes |
| The switcher, API docs | On | Off |

### Run it locally

```bash
showcase/k3d/platform.sh up           # once: the cluster and its operators
showcase/youtube/deploy/k3d.sh up     # images, data stores, Temporal, app chart; prints the URLs
showcase/youtube/deploy/k3d.sh reset  # uninstall everything and delete the namespace (data included)
```

Benchreel is then at http://youtube.localhost:38080, every clip's run at http://temporal.localhost:38080, and Jaeger at http://jaeger.localhost:38080. Two short sample clips appear within a minute. `k3d.sh up` refuses while another
showcase app runs (locally or on k3d); `--replace` stops it first. The same by hand, from this folder:

```bash
../../../gradlew -p ../.. :youtube:{gateway,video-service}:bootBuildImage :youtube:processing-service:bootJar
docker build -t showcase-youtube/processing-service ../processing-service
k3d image import -c showcase showcase-youtube/{gateway,video-service,processing-service}:latest
k() { kubectl --context k3d-showcase -n showcase-youtube "$@"; }; h() { helm --kube-context k3d-showcase -n showcase-youtube "$@"; }
k apply -f ../../k3d/manifests/gateway.yaml
curl -fsSLo valkey.tgz https://github.com/valkey-io/valkey-helm/releases/download/valkey-1.1.1/valkey-1.1.1.tgz
echo "89b798eca9e9aac3a7cd5e168bd4c79131210fbcffb10a8548f8ac46665bf106  valkey.tgz" | shasum -a 256 -c -
h upgrade --install youtube-data helm/youtube-data --create-namespace --set-file storage.setupScript=../storage-setup/setup.sh \
  --set-file storage.relayTemplate=../storage-events/nginx.conf.template
h upgrade --install valkey valkey.tgz -f values-valkey.yaml
k wait --for=condition=Ready cluster.postgresql.cnpg.io --all --timeout=300s
k wait --for=jsonpath='{.status.applied}'=true database.postgresql.cnpg.io --all --timeout=120s
../../k3d/temporal.sh up showcase-youtube values-temporal.yaml
k wait --for=condition=Complete job -l app.kubernetes.io/name=storage-setup --timeout=180s
h upgrade --install youtube helm/youtube -f values-local.yaml --set-file edge.rules=../edge/default.conf.template \
  --set-file edge.emptyCacheScript=../edge/empty-cache.sh --wait --timeout 8m
```

The `--set-file` options pass in the files that Compose mounts (the edge's rules, the relay's, storage's setup): one copy of each, for both.

### What was tried on k3d (2027-01-01, once each unless it says otherwise)

- `helm lint` with both values files; `kubeconform -strict` against Kubernetes 1.36 and the CRD schemas (datree's CRDs-catalog): 22 app resources with the local values, 20 with production's, 22 in the data chart, 6 for the cache, 23 of Temporal's, all valid.
- **A fresh install** from images already built: 3 min 26 s and 3 min 11 s (twice), about two minutes of it copying the images into the cluster (processing-service's has 804 MB). Every pod ready. One or two of Temporal's four restarted once (see "Temporal").
- **The journeys J1, J2, J3 and J8: 4 of 4 in one run** (6.2 min), on a laptop that was busy with other work. The clip of 12 s was ready 14 s after its upload began. In a run before it J2, J3 and J8 passed, and J1 failed through its own check, which asked for storage from a pod that may not; the check was corrected.
- **A part through the Gateway:** its signature holds with the port in it. 7 MB are answered 413, 10 of 10 times, and 5 MiB then go in.
- **A slow download:** 120 MB in 40 s, 31 s of them in the Gateway: whole. With Envoy's own limit in place of ours it was cut after 15.0 s.
- **Storage's events:** answered 204 after a fresh start, and after `k rollout restart deployment/rustfs`, where the file was announced 3.5 s after it was complete.
- **Who reaches whom** (`../qa/exploratory/k3d-network-policy.sh`): 166 checks. Those connections that should open do, the others don't, and every closed address was opened by somebody who may. From processing-service's pod 13 addresses are closed, the internet, both databases and the cache among them.
- **Logs:** none of the 12 secrets, no watching token and no usable signature in any pod's log or the shared proxy's. Storage writes the address of a slow upload, with the signature blacked out. Requests to other names are logged as before.
- **An upgrade** (28 s) that changed every service's configuration and made video-service check Postgres' certificate (`verify-full`, the CA mounted), **and its rollback** (about as long). A clip from before played whole each time, and a new one was ready 8 to 9 s after its upload.
- **Storage's pod and both Postgres pods replaced** (`rollout restart`, `restartedAt`; the databases were ready again after 14 s), then the edge's, so that its cache was empty: the old clip came from storage, whole, and a new one was ready after 7 s.
- `k3d.sh down` in 14 to 16 s. It left an empty namespace: no pod, volume or Secret.

**What was not tried on k3d,** because the laptop has no room for it: more than one pod of anything, pods or stores that are killed or frozen, a rollout while people upload and watch, a crowd through the Gateway, three hungry files at once, a cache that fills up, a failover, and the production values.
J4 to J7 kill or stop the cache, processing-service and storage, so they are skipped there; they passed on Compose, as did two copies of processing-service. **Two copies of video-service have never run anywhere.**

**Memory** (`kubectl top`, every 5 s during the journeys): **1.9 GiB** for the namespace at its highest, of 6.7 GiB of limits. The k3d node used 4.6 GiB with the platform after them, and 5.4 GiB at the end of the upgrade, when old and new pods stood side by side.

| Pod | Highest in the journeys | Limit |
|---|---|---|
| gateway | 238 MiB | 512 MiB |
| video-service | 300 MiB | 512 MiB |
| processing-service | 709 MiB | 2,304 MiB |
| edge | 5 MiB | 256 MiB |
| storage and its relay | 120 MiB | 512 + 32 MiB |
| youtube-pg; temporal-pg | 98; 190 MiB | 512 MiB each |
| valkey | 14 MiB | 128 MiB |
| Temporal: history; frontend, matching, worker | 76; 59 + 66 + 44 MiB | 512 MiB; 256 MiB each |
| Temporal's UI, its tools | 15 + 5 MiB | 128 MiB each |

**Differences from Compose:** Valkey instead of Redis (nothing here uses what only Redis has). Temporal is four pods with a Postgres of its own. The relay is in storage's pod. Every service listens on 8080, its actuator on 8081. No store has a port on the host. Policies take the
place of the networks, and are tighter: on Compose processing-service could also reach the gateway and the edge. processing-service has 2,304 MiB instead of 1,536, a work folder for each pod, and no limit on its number of processes (512 on Compose). Envoy resolves `..` in a path before the app sees it.
`down` deletes the clips.

## Configuration and secrets

Every value reaches the services as an environment variable from the workload's ConfigMap (`templates/configmaps.yaml`), under the names
of `.env.example`. A changed ConfigMap rolls the Deployments (checksum annotation). Temporal's chart does **not** restart its pods when its `dynamicConfig` changes.

| Secret | Keys | Read by |
|---|---|---|
| `benchreel-db-videos` | `username`, `password` | video-service |
| `benchreel-db-temporal` | `username`, `password` | local only: Temporal's four services and its Job for the tables |
| `benchreel-cache` | `REDIS_PASSWORD` | video-service, the cache |
| `benchreel-storage` | `VIDEO_STORAGE_SECRET`, `PROCESSING_STORAGE_SECRET`; locally also `STORAGE_ADMIN_SECRET`, `EDGE_STORAGE_SECRET` | each service its own; storage and its setup; the edge |
| `benchreel-callers` | `EDGE_SECRET`, `STORAGE_EVENTS_TOKEN`, one token per caller and callee | each pod the keys of its own links only |

Locally the data chart makes them, at random. In production External Secrets Operator syncs them from AWS Secrets Manager; the two storage secrets are then those of two IAM users, whose key ids go into `VIDEO_STORAGE_KEY` and `PROCESSING_STORAGE_KEY`, **which the chart doesn't set yet.**
The CA's certificates, which are public, are in the ConfigMap that `database.caConfigMap` names, under the key `ca.pem`. (`sslmode=require` would encrypt, but take any server's certificate.)

## Scaling, and what to watch

| Workload | Scales how | Why two are safe | Watch |
|---|---|---|---|
| gateway | HPA on CPU (70%), 2–4 | It keeps nothing | 5xx, `api_requests_refused_total` |
| video-service | HPA on CPU (70%), 2–4 | By design: rows in Postgres decide, and its jobs may run in every pod. **Two have never run anywhere,** not on Compose either | `hikaricp_connections_pending` |
| processing-service | HPA on CPU (70%), 2–10 | Temporal hands out the work. Two ran on Compose, one of them killed: 48 tries for 45 pieces | clips that wait, the work folder |
| edge | Never more than one | It would be right, but each has its own cache. In production a CDN | its memory |
| Temporal's four | By hand | Its own affair. Two of each weren't tried here | history's memory |
| Postgres | Vertical | One writer | connections, lock waits |

- **Connections:** video-service (most pods + 1 new + as many that are leaving) × 10, and 20 for others: 110 of 200 in production, 50 of 70 here. Temporal may use 4 × (20 + 5), and 12 for others: 112 of 120. This is the worst case worked out, not
  measured. The chart refuses to render values that could ask for more than `database.maxConnections`.
- **A slot is a CPU.** processing-service runs three ffmpeg with one thread each, so full slots are full CPUs and the HPA sees them. It goes down only after 10 calm minutes: every pod that goes has up to three pieces done again. Scaling by the length of Temporal's
  queue ([KEDA's Temporal scaler](https://keda.sh/docs/latest/scalers/temporal/)) would be the better signal, and one more operator.
- **The work folder** is an emptyDir for each pod: 50 GiB in production (an estimate: three files of 5 GB with what is cut from them are 33), 4 GiB here. A pod that goes over it is evicted, where Compose says that the disk is full and tries again.
- **No CPU limits,** only requests (`../../payment-system/deploy/DEPLOYMENT.md`, "CPU limits"). On k3d processing-service asks for as little as the others: where CPU is short it is shared by what was asked for, and transcoding must not go before the page.
- **Metrics:** `networkPolicy.metrics` names who may read the actuators. Without it Prometheus gets nothing.

## SLOs and alerts

These are proposals. No target was tested over time.

| SLO | Target (30 days) | Alert |
|---|---|---|
| People are served | 99.9% of requests not 5xx and not refused | 2% of the budget in an hour (14.4×), and still going on; or no pod of a service reports anything for 2 min |
| A clip opens quickly | 99% of the answers about where to watch it under 500 ms | more than 1% slower for 10 min |
| Files become clips | – | more than three files arrive in 30 min, and none is published or refused |

Tried with `promtool test rules` (Prometheus 3.17.0, 2027-01-01): silent when all is well, and each fires on its own trouble. The labels are the running app's;
`namespace`, `service` (the workload's name) and `pod` are the scraper's.

```yaml
groups:
  - name: benchreel
    rules:
      # The share of requests that weren't served. `busy` from the gateway's own limit is counted apart: it is said before a request is measured.
      - record: benchreel:unserved:ratio5m
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="benchreel", service="gateway", status=~"5.."}[5m]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="benchreel", service="gateway"}[5m])))
            / (sum(rate(http_server_requests_seconds_count{namespace="benchreel", service="gateway"}[5m])) + sum(rate(api_requests_refused_total{namespace="benchreel", service="gateway"}[5m])))
      - record: benchreel:unserved:ratio1h
        expr: |
          (sum(rate(http_server_requests_seconds_count{namespace="benchreel", service="gateway", status=~"5.."}[1h]) or vector(0)) + sum(rate(api_requests_refused_total{namespace="benchreel", service="gateway"}[1h])))
            / (sum(rate(http_server_requests_seconds_count{namespace="benchreel", service="gateway"}[1h])) + sum(rate(api_requests_refused_total{namespace="benchreel", service="gateway"}[1h])))
      - alert: BenchreelNotServing           # 2% of the month's budget in an hour
        expr: benchreel:unserved:ratio1h > 14.4 * 0.001 and benchreel:unserved:ratio5m > 14.4 * 0.001
        labels: { severity: page }
      - alert: BenchreelServiceGone          # no pod of it reports anything: the other rules are silent about it then
        expr: |
          absent(process_uptime_seconds{namespace="benchreel", service="gateway"})
            or absent(process_uptime_seconds{namespace="benchreel", service="video-service"})
            or absent(process_uptime_seconds{namespace="benchreel", service="processing-service"})
        for: 2m
        labels: { severity: page }
      - alert: BenchreelNothingIsPublished   # files arrive, and none is published or refused: storage, Temporal or processing-service
        expr: |
          sum(increase(http_server_requests_seconds_count{namespace="benchreel", service="video-service", method="POST", uri="/api/uploads/{id}/finish", status="202"}[30m])) > 3
            and sum(increase(http_server_requests_seconds_count{namespace="benchreel", service="video-service", method="PUT", uri=~"/internal/clips/{id}/(published|refused)", status=~"2.."}[30m]) or vector(0)) < 1
        labels: { severity: page }
      - alert: BenchreelWatchingSlow         # "where is this clip", asked before every play
        expr: |
          1 - sum(rate(http_server_requests_seconds_bucket{namespace="benchreel", service="gateway", uri="/api/clips/{id}/watch", le="0.5"}[15m]))
            / sum(rate(http_server_requests_seconds_count{namespace="benchreel", service="gateway", uri="/api/clips/{id}/watch"}[15m])) > 0.01
        for: 10m
        labels: { severity: page }
      - alert: BenchreelWaitsForPostgres     # requests that wait for one of a pod's connections
        expr: max(hikaricp_connections_pending{namespace="benchreel", service="video-service"}) > 10
        for: 2m
        labels: { severity: page }
      - alert: BenchreelProcessingRestarts   # a file that takes the whole container down would do so again at every try
        expr: max(changes(process_start_time_seconds{namespace="benchreel", service="processing-service"}[1h])) > 2
        labels: { severity: page }
      - alert: BenchreelWithoutCache         # clips play; positions aren't saved
        expr: min(benchreel_redis_open{namespace="benchreel", service="video-service"}) < 1
        for: 5m
        labels: { severity: ticket }
```

**Gaps:** nothing counts the clips that wait, or for how long, and a run that Temporal gave up on is in its UI only. Until something does, ask the table on a schedule for clips that are `uploaded` or `processing` for more than 30 minutes. A 60-minute clip may need longer: measure that first.
CloudFront, S3 and SQS have metrics of their own, in CloudWatch: errors at the CDN and the age of the oldest message are the two to alert on.

## Runbook

Define both commands first, with the cluster and the namespace in them. In production:

```bash
k() { kubectl --context <CLUSTER> -n benchreel "$@"; }; h() { helm --kube-context <CLUSTER> -n benchreel "$@"; }
```

On k3d they are the two in "Run it locally". The steps marked ✓ were tried on k3d with the local values (2027-01-01). **The others were worked out from the code and the documentation:
rehearse them before relying on them.**

**Every `h upgrade` names the image that should run,** `--set image.tag=<GIT_SHA>`: in production's values file the tag is a placeholder, and no pod can start with it. On k3d it needs the two `--set-file` options of "Run it locally" instead.

| Task | How |
|---|---|
| Before the first install | **Database:** the role `videos`, the database `videos` and the `REVOKE`s of `../postgres/init.sh`. RDS's master user isn't a superuser: before `CREATE DATABASE videos OWNER videos` it needs `GRANT videos TO <master>`. **Bucket:** private; CORS for the page's origin with `PUT` and `ETag` exposed; a lifecycle rule that [ends abandoned uploads](https://docs.aws.amazon.com/AmazonS3/latest/userguide/mpu-abort-incomplete-mpu-lifecycle-config.html); two IAM users with the rights of `../storage-setup/setup.sh`, and for video-service `s3:ListBucket` too, or a missing file is a 403, which it takes for an outage; events for `uploads/` only. **Cache:** `volatile-lru`, and its user must be called `default`: video-service sends a password and no name. On ElastiCache that is [a new user with that name](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/Clusters.RBAC.html) and an id of its own. **Temporal,** with its own database and the namespace `benchreel` (24 h of retention). **CloudFront** and the Lambda. **The cluster** must enforce NetworkPolicies and have a Metrics Server: on EKS the network plugin does the first only with [`enableNetworkPolicy`](https://docs.aws.amazon.com/eks/latest/userguide/cni-network-policy-configure.html), and the [Metrics Server](https://docs.aws.amazon.com/eks/latest/userguide/metrics-server.html) isn't installed. Nodes for transcoding with the label and the taint `benchreel.example.com/role=transcoding`, **and something that adds such nodes when a pod doesn't fit** ([Karpenter, Cluster Autoscaler or EKS Auto Mode](https://docs.aws.amazon.com/eks/latest/userguide/autoscaling.html); EKS has none by itself). One pod fills a node, and a rollout starts a new one before it ends an old one: without a third node every deployment stops halfway, and the HPA's 2 to 10 pods stay 2. The Secrets. The ConfigMap with Amazon's CAs: download [`global-bundle.pem`](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/UsingWithRDS.SSL.html), then `k create configmap benchreel-db-ca --from-file=ca.pem=global-bundle.pem`. |
| Deploy ✓ | `h upgrade --install youtube helm/youtube -f values-production.yaml --set image.tag=<GIT_SHA> --wait --timeout 20m`. The time is for new transcoding nodes. Flyway migrates on start; keep migrations additive (expand, then contract in a later release). **If the code of the workflow changed, first do the next row.** |
| Deploy new workflow code | A run that is under way must not meet it, and only a running processing-service can end one. So keep that, and stop what starts runs: 1. `k scale deployment/gateway --replicas=0`: nobody can ask for anything new. An upload that was just being finished is still completed, by video-service itself. Clips play on for those who have them open. 2. Wait until no clip waits for a run or has one: in `videos`, `SELECT count(*) FROM clips WHERE status IN ('finishing', 'uploaded', 'processing')` is 0. With the gateway closed it stays 0. Then nothing may be open in Temporal either: `k exec deployment/temporal-admintools -- temporal workflow list -n default --query 'ExecutionStatus="Running"'` (in production in Temporal's namespace, `-n benchreel`) shows no run. (An event that storage repeats can still begin one; it finds nothing to do and ends at once.) While storage is away both can take up to 24 h. 3. Deploy as above. 4. `k scale deployment/gateway --replicas=2`. On k3d step 3 opens the gateway again by itself, a few seconds before the old processing-service is gone: don't upload until it has ended. To avoid closing, the code itself has to know both versions (`Workflow.getVersion`). The same before a rollback. |
| Roll back ✓ | `h rollback youtube <revision> --wait`. Safe while the older release works with the newer schema and the workflow's code is the same. |
| Change the number of pods | In the values file, then `h upgrade` as under *Deploy*, with the tag that runs now. After a `k scale` Helm may refuse the next upgrade (`../../scaling-reads/deploy/DEPLOYMENT.md`, "Runbook"). |
| Replace storage's or Postgres' pod (k3d) ✓ | `k rollout restart deployment/rustfs`; `k annotate cluster.postgresql.cnpg.io youtube-pg kubectl.kubernetes.io/restartedAt="$(date -u +%FT%TZ)" --overwrite`. The data is on their volumes. |
| Rotate a password or a caller token | The new one into the Secret, then `k rollout restart` its readers, both ends of a token together. **First the store has to know it.** The database: `ALTER ROLE videos PASSWORD …` (on k3d CloudNativePG does that). The cache: its user takes two passwords at once ([`modify-user`](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/Clusters.RBAC.html)), so give it the new one beside the old, and take that away afterwards. Storage: an IAM user may have two keys. On k3d RustFS learns the services' keys from the Job storage-setup alone: after the Secret, `h upgrade youtube-data helm/youtube-data` with the two `--set-file` options of "Run it locally", then the restart; without it every upload is a 503. `EDGE_SECRET`: every address that was given out stops working, and open players ask for a new one. |
| Close Benchreel | `k scale deployment/gateway --replicas=0`, and to open again `--replicas=2`. At 0 the HPA [pauses](https://kubernetes.io/docs/concepts/workloads/autoscaling/horizontal-pod-autoscale/#implicit-maintenance-mode-deactivation) and afterwards takes over again. An `h upgrade` in between leaves it closed, because with an HPA the chart states no number. On k3d the chart states it, so there every `h upgrade` opens it again. |
| **Restore Postgres** | **Never under running traffic.** 1. `k scale deployment/{gateway,processing-service,video-service} --replicas=0`, and wait until their pods are gone: `k wait --for=delete pod -l 'app.kubernetes.io/name in (gateway,processing-service,video-service)' --timeout=90s`. If that times out, something still writes: don't go on. 2. Empty the cache (restart its nodes): it may hold clips and positions newer than the backup. 3. Restore, put the new address into `database.host`, and `h upgrade` as under *Deploy*. 4. `k scale deployment/{video-service,processing-service} --replicas=2`. Clips that were published after that moment are in storage and not on the shelf; those the backup knows as waiting are begun again, but not while Temporal still knows their finished run, which is 24 h: `temporal workflow delete --workflow-id process-<clip id>` lets one go at once. 5. Look at the shelf, then `k scale deployment/gateway --replicas=2`. (On k3d the `h upgrade` of step 3 brings back all three, so there scale the gateway to 0 again at once.) |
| Storage is away | Clips that the CDN has go on. New ones wait, for up to 24 hours, and go on by themselves. Nothing to repair. |
| Temporal is away, or its data is gone | Watching and uploading work. Clips wait. Bring it back, with its namespace; nothing to repair. After a longer outage the workers may need up to a minute to ask again. |
| The cache is away or came back empty | Clips play; "your position isn't being saved". Nothing to repair. |
| A clip doesn't get ready | Its run in Temporal (`process-<clip id>`) says which step, and why it is tried again. |
| processing-service restarts again and again | `k describe pod`: `OOMKilled` means a file that needs too much. Each try takes the other clips' pieces with it. Find the clip in Temporal (the task with the most tries). Raising the memory limit is the way out: a run that is ended by hand is begun again, and nothing in Benchreel can refuse a clip by hand yet. |
| A pod doesn't start | `k logs deployment/<service>`. Without Postgres video-service's Flyway fails, and the pod is restarted with growing pauses. A missing or repeated caller token stops a service, too. |

## Monthly cost estimate (production)

Amazon Web Services, US East (N. Virginia), on-demand, 730 hours a month, **checked on 2027-01-01** in AWS's public price files, which back the
pages linked here (EKS, RDS, ElastiCache, load balancer, NAT, addresses and secrets: in the tables of `../../digital-wallet/deploy/DEPLOYMENT.md` and uber's, checked the same day).
Free allowances aren't taken off, except where a price begins above one.

| Item | Size | Unit price | Monthly |
|---|---|---|---|
| **CloudFront: what people watch** | 9,000 GB: 10,000 hours at 2 Mbit/s | $0.085 per GB for the first 10 TB ([CloudFront](https://aws.amazon.com/cloudfront/pricing/)) | $765.00 |
| CloudFront: requests | 18.5 million | $0.01 per 10,000 | $18.50 |
| CloudFront: the function and its store | 18.5 million, 2 million of each free | $0.10 and $0.03 per million | $2.15 |
| **S3 storage** | 10,800 GB: a year of originals and published clips | $0.023 per GB-month ([S3](https://aws.amazon.com/s3/pricing/)) | $248.40 |
| S3 requests | 1.3 million PUT, 3 million GET | $0.005 per 1,000, $0.0004 per 1,000 | $7.70 |
| S3 interface endpoint | 3 zones, 2,100 GB | $0.01 per hour and zone + $0.01 per GB ([PrivateLink](https://aws.amazon.com/privatelink/pricing/)) | $42.90 |
| EKS cluster (standard support) | 1 | $0.10 per hour | $73.00 |
| EC2 nodes: the services and Temporal | 3 × m7g.large (2 vCPU, 8 GiB; Arm, so the images must be built for arm64) | $0.0816 per hour ([EC2](https://aws.amazon.com/ec2/pricing/on-demand/)) | $178.70 |
| EC2 nodes: transcoding | 2 × c7g.xlarge (4 vCPU, 8 GiB) | $0.145 per hour | $211.70 |
| RDS for PostgreSQL: videos | db.m7g.large, Multi-AZ | $0.337 per hour | $246.01 |
| RDS for PostgreSQL: Temporal | db.m7g.large, Multi-AZ | $0.337 per hour | $246.01 |
| their storage | 2 × 100 GB gp3, Multi-AZ | $0.23 per GB-month | $46.00 |
| ElastiCache for Valkey | 2 × cache.t4g.small | $0.0256 per node-hour | $37.38 |
| Network Load Balancers | the page's, about 1 NLCU, and an internal one for the Lambda | $0.0225 per hour + $0.006 per NLCU-hour | $37.24 |
| NAT gateway (the nodes' images; no pod uses it) | 1, 20 GB | $0.045 per hour + $0.045 per GB | $33.75 |
| Public IPv4 addresses | 4 (load balancer 3, NAT 1) | $0.005 per hour | $14.60 |
| Secrets Manager | 5 secrets | $0.40 each | $2.00 |
| SQS, Lambda | 3,000 events | $0.40 and $0.20 per million requests | under $0.01 |
| **Total** | | | **about $2,210** |

**Assumptions, all of them guesses:** 3,000 new clips a month of 5 minutes and 200 MB, published in another 100 MB; 10,000 hours watched, at 2 Mbit/s on average, two requests for every 4 seconds. Each further hour watched costs about 8 cents until 10 TB, then a little less.
The cluster is Benchreel's alone. Two transcoding pods are the minimum; each further one is a node more, by the hour. **Which traffic these sizes carry hasn't been measured.**
**Not priced:** the nodes' disks (a work folder of 50 GiB needs room there), CloudWatch, the tracing backend and the registry; backups beyond RDS's free retention; an identity provider; a staging environment; a DNS firewall.

**Where the money goes:** what people watch, a third of it, and it grows with them, while the rest hardly does. Then two databases that are mostly idle: one server for both would save $246, and clips would wait whenever it is away.
Originals are two thirds of the storage; a colder class for those older than a month is the next saving.
