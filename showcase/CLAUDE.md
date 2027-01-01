# showcase/CLAUDE.md

Rules for everything under `showcase/`. They **replace** the lesson rules in the root
`CLAUDE.md` wherever the two differ (Claude Code loads this file when working here).

## What the showcase is

For each system design and engineering pattern in this repo, the **final, best version**:
only the approach the lessons concluded is right, built the way a team would ship it, with
a React UI and a deployment plan. The lesson modules are the *story*; the showcase is the
*product*.

- **Local only.** Not in CI, never deployed. It must run on the laptop with one command.
- **One app runs at a time,** locally or on k3d, never both and never two. The **showcase
  dashboard** (`dashboard/`, at `http://127.0.0.1:31000`) is the single place that shows
  what's running and starts or stops any app from the catalogue. Starting an app stops the
  running one first. `run.sh` enforces the same rule from the command line.
- **A separate Gradle build** (`showcase/settings.gradle.kts`). The root build and CI never
  see it. Run it with the root wrapper: `./gradlew -p showcase ...`.
- **`catalog.yaml`** lists every app, its status, its source lesson and its port block.
  Keep it current.
- **Shared tooling, not shared code:**
  - `ui-kit/` (look and tokens);
  - `templates/` (`run.sh`, the Playwright `qa/` project);
  - `build-logic/` (showcase-only Gradle plugins);
  - `k3d/` (the local cluster and its operators);
  - `dashboard/` (start, stop and watch apps).

  The pilot creates `templates/`, `build-logic/`, `k3d/` and then `dashboard/`. Apps copy templates; they
  never import from each other.

## Build plugins and templates (created by the pilot, webhooks)

- **`build-logic/`** is an included build (named `showcase-build-logic`; the repo's own `build-logic` keeps
  `:build-logic`). Every service applies `id("ewsb.spring-boot-module")` (the lessons' Java 25 + Boot BOM
  convention) and then:
  - `id("showcase.service")`: the production-default dependencies (actuator, Prometheus registry, the
    OpenTelemetry starter, validation, springdoc; Testcontainers for tests) and the image name
    `showcase-<app>/<service>` for `bootBuildImage`. Versions only the showcase uses are in `ShowcaseVersions.kt`.
  - `id("showcase.ui")`, on the entry service only: `uiInstall` (`npm ci`) and `uiBuild` (`npm run build`,
    cacheable) for `../ui`, with `ui/dist` put into the jar under `static/`. Node is the `showcase.nodeDir`
    property, else `SHOWCASE_NODE_HOME` / `NODE_HOME`, else nvm's install of `ui/.nvmrc`, else PATH. Its version is
    checked against `engines.node` in `ui/package.json` before npm runs.
- **`templates/run.sh`**: the shared logic of `run.sh` (`up [--replace] [--no-build]`, `down`, `status`, `logs`,
  `reset`, `infra`). An app's `run.sh` sets `APP_ID`, `APP_DIR`, `IMAGES`, `HEALTH_URL`, `INFRA`, `URLS`,
  `SECRET_VARS` and sources it (see `webhooks/run.sh`). It counts as running: a compose project `showcase-*`, or a
  Helm release in a namespace `showcase-*` on the `k3d-showcase` context. A listing that fails stops `up` ("can't
  tell" never reads as "nothing runs"). Whether the cluster runs is asked of Docker (containers labelled
  `k3d.cluster=showcase`), so k3d needn't be on the PATH; a running cluster must then be listed by helm.
  **Deploy marker:** right before its first change to this app's own containers or releases, `up` prints
  `showcase:deploy-begins <id> local` (`... k3d` in `deploy/k3d.sh`) alone on a line; every app's scripts must. The
  dashboard cleans up a failed start with `down`, except when the app already ran there and the marker never came.
  `up` generates `.env` from `.env.example` with random secrets on the first run, and refuses when the project's
  volumes already exist without their `.env` (they keep the old passwords): copy that `.env`, or `reset`.
- **`templates/qa/`**: the Playwright project (one worker, no retries; screenshots and video for every test;
  reports in `qa/reports/<date>-<env>/`). `support/api.ts` records each call's `X-Trace-Id` on the test;
  `support/infra.ts` stops, kills (SIGKILL) or starts a service with docker locally or kubectl on k3d.
  `support/capture.sh start|stop <dir>` records every container's log (restarts and new pods included) and
  stats for the observer.
- **`k3d/`** (the local cluster, shared by every app):
  - `cluster.yaml`: k3d cluster `showcase`, one node, k3s pinned, Traefik disabled, host `127.0.0.1:38080` → the
    node's port 80. It adds the context `k3d-showcase` without switching to it: every command names it.
  - `platform.sh up | status | down | delete`: creates or starts the cluster, then installs (OCI charts, versions
    pinned with the date checked) **Envoy Gateway** (the Gateway implementation, chosen by the pilot: a conformant
    implementation installed by its own chart, independent of the Traefik version k3s bundles; it brings the
    Gateway API CRDs), CloudNativePG, Strimzi (watching every namespace) and Jaeger (`manifests/jaeger.yaml`, OTLP at
    `jaeger.observability:4318`, UI at `http://jaeger.localhost:38080`). ECK is added by the first app
    that needs it.
  - `temporal.sh up <namespace> <the app's values> | down <namespace>`: **one Temporal per app that needs it,** in the app's namespace, with its
    two databases in the app's own Postgres, so that `down` forgets the workflows and the other apps don't pay for it. Temporal's official chart
    (pinned, its digest checked) with `temporal-values.yaml`, which every app shares; an app's own part is its `deploy/values-temporal.yaml`.
    UI at `http://temporal.localhost:38080`. uber's `deploy/` is the example.
  - `manifests/gateway.yaml`: GatewayClass `envoy` and the one Gateway, `showcase` in `envoy-gateway-system`, port 80
    for `*.localhost`, routes from every namespace. Each app adds an `HTTPRoute` for `<id>.localhost`. Its
    `ClientTrafficPolicy` `showcase-clients` keeps escaped slashes (`%2F`) unchanged, so the app refuses them itself
    as it does under compose (Envoy's default answered a 307 to the unescaped, normalized path), does the same for
    doubled slashes, and states the
    header limit (60 KiB, above an app's 8 KB, so the app answers its own 431). The proxy's access log leaves out youtube's `upload.` and
    `watch.` hosts, whose addresses are permissions: an app that puts a token in an address adds its host there.
- **An app on k3d:** namespace `showcase-<id>`; charts `helm/<id>` (the app) and `helm/<id>-data` (local data
  stores, which also creates the Secrets the app chart reads); `deploy/k3d.sh up [--replace] [--no-build] | down |
  reset | status` runs the documented commands (images, `k3d image import`, data chart, app chart, health) and
  refuses while another showcase app runs, like `run.sh`. Pods carry `app.kubernetes.io/name=<service>`, which the
  QA template's `infra.ts` uses. Learned with payment-system (its `deploy/` is the fullest example):
  - **No CPU limits,** only requests (and memory limits). A limit of one CPU throttled the services in up to 26% of the periods.
  - **Readiness without the database and the cache** (health group `traffic`, set from the chart), so an outage is
    answered by the app and not by the Gateway.
  - **CloudNativePG gives `CONNECT` on a database to its owner only:** any other role (Debezium's) needs
    `permissions.connect` on the `Database` resource.
  - **`enableServiceLinks: false`.** Kubernetes' `<SERVICE>_PORT` variables collide with images that read their settings
    from variables (Kafka Connect's `CONNECT_*`).
  - **Valkey** is a release of its own, from the official chart's archive (pinned, its digest checked by `k3d.sh`). Its probes sign in as
    the user `default`: with that user `off` the pod never gets ready. Give it `resetkeys resetchannels -@all +ping` (strava).
  - **A latency alert needs buckets,** which Spring Boot exports only when asked: `MANAGEMENT_METRICS_DISTRIBUTION_SLO_HTTP_SERVER_REQUESTS` on the
    entry service, from the chart. `DEPLOYMENT.md` has the query itself; try it with `promtool test rules`, and check its labels on the running app.
  - **Killing things from QA** (strava's `qa/support/cluster.ts`): freeze the process through containerd, scale down, then SIGKILL it.
    Killed first, the kubelet has started it again before the scale-down arrives; scaled down first, Valkey shuts down politely on SIGTERM.
    A real kill ends with exit code 137. Kafka: `strimzi.io/pause-reconciliation` counts on the `Kafka` resource, but not on its
    `StrimziPodSet`; empty the set's `spec.pods` too, and put them back. The label `strimzi.io/kind=Kafka` is on the topic operator as well;
    `strimzi.io/component-type=kafka` is the broker alone.
  - Learned with scaling-reads (newest example): the stores' policies limit what they call, too (Postgres: only the Kubernetes API); production checks the
    database's certificate (`sslmode=verify-full` with the CA mounted, not `require`); an alert for "every pod gone" needs `absent(...)`; connection sums count a
    rollout's extra pod and one that is leaving; `k3d.sh up --no-build` restarts the pods of an existing install. Strava's `kill()` has a race (the kubelet may restart the pod first).
  - **On k3d an app only has to show that it deploys and works** (the user, 2027-01-01): a fresh install, the journeys that don't break anything, an upgrade and a
    rollback, a clean uninstall. Killing, freezing, load and several pods are tested on Compose.
- **Health for `run.sh`:** containers built by Paketo have no shell tools, so compose healthchecks cover only the
  infra. The entry point answers `/api/system/health` from every service's readiness probe; `up` waits for it.

## What changes from the lesson modules

**The architecture is the lesson's finished version, not a new design.** Start from what the lesson runs by default (the
options in its yaml files and `compose.yaml`): the same services, data stores and flows. Strip the ❌ options and the
switches, then do it cleanly, as it should look in production: close the gaps found in the code, add the production defaults.
A part is left out only if the lesson uses it for nothing but a ❌ option or an alternative that is off by default. Being able
to do without something at this size is a "switch to … if" note in `ORIGIN.md`, not a reason to leave it out.

| Lessons | Showcase |
|---|---|
| Several strategies behind `?strategy=` or config switches | **Only the chosen approach.** No strategy switches |
| ❌ strategies and `@Tag("known-broken")` tests | **None** |
| Demo hooks (`FailureInjector`, crash switches, test-only knobs) | **None** in main code. QA breaks things from the outside (stop a container, cut a network link, make a fake partner fail) |
| Contracts prove a point | Tests protect the product: unit tests, a few integration tests, Playwright journeys. Run locally |

**Stand-alone.** An app never depends on lesson code. It may start from a copy and is then
reshaped. `ORIGIN.md` records:
- the source module and its commit;
- the strategies kept, and the scenario assumptions behind each choice (scale,
  consistency, latency);
- "if X, switch to Y" notes linking back to the lesson episode.

## App layout

```
showcase/<id>/
  README.md          what it is, screenshots, how to run, architecture, links to the lesson
  ORIGIN.md          source module + commit, choices kept and why
  ACCEPTANCE.md      user journeys + acceptance criteria (approved with the plan; fix agents may not edit it)
  run.sh             up | down | status | logs [service] | reset   (one command, prints the URLs)
  compose.yaml       name: showcase-<id>
  <service>/ ...     Spring Boot services (system designs), or app/ (patterns)
  ui/                React + Vite + TypeScript
  qa/                Playwright project (journeys from ACCEPTANCE.md), QA reports
  deploy/            Helm chart, values-local.yaml (k3d), values-production.yaml, DEPLOYMENT.md
```

Java package: `com.engineeringwithspringboot.showcase.<id>.<service>` (no hyphens).

## Production defaults (every service)

- Config from environment variables only. `.env.example` lists them; nothing secret is committed.
- Actuator health groups wired to liveness/readiness, plus metrics (Prometheus endpoint), on a **management port of
  its own** in every service, never the port the entry point forwards to.
- The entry point **refuses paths that aren't plain** (dot segments, `;` path parameters, encoded dots) with a 400
  before routing: routes match the raw path and forward it, and the service behind would normalize it into a path
  the route never matched (webhooks' `PlainPaths`, security review of #63).
- The entry point serves the UI **by content, never by date** (`UiFiles`): an `ETag` made from the file, no `Last-Modified`, `no-cache` for the page,
  a year for `/assets`. In an image every file is dated 1980, so by date a browser keeps the old page after an upgrade, even after a reload. Spring Boot's
  defaults do it by date.
- Structured JSON logs (Spring Boot structured logging) carrying the trace id.
- OpenTelemetry traces exported over OTLP (as the lessons do: `spring-boot-starter-opentelemetry`
  to Jaeger).
- Validated inputs, and errors as `ProblemDetail`.
- OpenAPI docs for every public API.
- Timeouts on every outbound call; retries bounded and only for idempotent operations.
- Graceful shutdown. Flyway migrations. One database per service (system designs).
- Container images via `bootBuildImage`. Every JVM gets a memory limit.

## Ports

Only one app runs at a time, so **every app uses the same ports**: the base is **31100**
(`defaults.port_base` in `catalog.yaml`). "The showcase" is always at
`http://localhost:31100`. The dashboard uses 31000 (127.0.0.1 only) and can run alongside
any app.

| Slot | Use |
|---|---|
| +00 (31100) | entry point: UI + API (gateway for system designs, the app for patterns) |
| +01 … +19 | each service's `bootRun` port, in catalog order |
| +20 | Postgres (or TimescaleDB) |
| +21 | Valkey / Redis |
| +22 | Kafka |
| +23 / +24 | object storage S3 API / console |
| +25 | Elasticsearch |
| +26 / +27 | Temporal frontend / UI |
| +30 / +31 | Jaeger UI / OTLP HTTP |
| +40 … +79 | anything else (Debezium Connect, fake partners), listed in the app's README |
| +90 | Vite dev server (proxies `/api` to +00) |

## UI

React + Vite + TypeScript, Tailwind, shadcn/ui components. Follow `ui-kit/README.md`
(the shared look; copy `ui-kit/tokens.css` into each app).

- In normal use, the built UI is served by the entry point from inside its jar. One process,
  one URL. `ui/` builds into the entry service's static resources during the Gradle build.
- In development, the Vite dev server runs on +90.
- Every screen has the collapsible **"Behind the scenes" panel** described in `ui-kit/README.md`.
- Check current versions of Vite, React, Tailwind and shadcn/ui when creating an app's `ui/`;
  pin them in its `package.json` and lockfile.

## Running locally

- `run.sh up` refuses to start if another showcase app is running (any compose project
  named `showcase-*` that isn't this one, or a showcase release on k3d), and names it.
  `run.sh up --replace` stops that one first. `up` builds images, starts `compose.yaml`,
  waits for health checks and prints the URLs (UI, Jaeger, any consoles). `run.sh down`
  stops it; `run.sh reset` also removes volumes; `run.sh status` reports health.
- `compose.yaml` sets `mem_limit` on every container, and the README states the total.
  One app at a time means the budget is per app: it must fit next to an IDE and the dashboard.

## The dashboard

`showcase/dashboard/` is a small Spring Boot + React app (same UI kit), bound to
`127.0.0.1:31000` only, and never deployed. It reads `catalog.yaml` and shows:
- **what's running:** which app, where (`local` or `k3d`), its health, its containers or
  pods, and memory in use;
- **every app in the catalogue:** status, last QA result, and **Start / Stop** buttons.
  Start runs the app's `run.sh up --replace` (locally), or installs its charts on k3d after
  uninstalling whatever is there. Stop runs `run.sh down` or uninstalls the charts;
- **links** to the app's UI, its Jaeger, its lesson module, `DEPLOYMENT.md` and the latest
  QA report;
- a log tail for the running app.

It runs only the app's `run.sh` and the documented Helm/k3d commands, nothing else.
It is the first thing the pilot phase builds after the pilot app.

**As built** (`dashboard/README.md`): `dashboard/run.sh up` runs the jar on the host (it needs the host's docker,
helm, kubectl, k3d and the apps' scripts), actuator on 127.0.0.1:31001. Actions per app: `run.sh up [--replace]
[--no-build] | down | reset` locally, `deploy/k3d.sh` with the same verbs on k3d, and `k3d/platform.sh up | down`.
For a new app to appear runnable it needs only those scripts and a catalogue entry; its health is read from
`/api/system/health` on its entry point (locally `localhost:31100`, on k3d `127.0.0.1:38080` with
`Host: <id>.localhost`), and its containers from compose project `showcase-<id>` or namespace `showcase-<id>`.

## Deployment (Kubernetes + Helm; planned, verified locally, never deployed)

- One local cluster for all apps: **k3d cluster `showcase`**, with one app installed at a
  time, entry at `http://<id>.localhost:38080`, routed by **Gateway API** (`HTTPRoute` per app) with **Envoy
  Gateway** (k3s's Traefik is disabled). The cluster and platform are in `showcase/k3d/` (see "Build plugins and
  templates").
- **App charts never install data stores.** They take connection details from values and
  Secrets, so the same chart works locally and in production.

| Need | `values-local.yaml` (k3d, installed and verified) | `values-production.yaml` (documented only) |
|---|---|---|
| PostgreSQL | CloudNativePG `Cluster`; a database + role per service | Managed Postgres (RDS/Aurora, Cloud SQL, Azure), or CloudNativePG |
| Cache | Valkey (official chart). If an app uses Redis-only commands, a small StatefulSet with the lesson's `redis` image | Managed Valkey/Redis |
| Kafka | Strimzi (`v1` API, KRaft) | Managed Kafka (MSK, Confluent), or Strimzi |
| Search | ECK | Elastic Cloud, or ECK |
| Object storage | The lesson's RustFS image | S3 / GCS / Azure Blob (same S3 API) |
| Temporal | Temporal's Helm chart, a server per app (`k3d/temporal.sh`) | Temporal Cloud, or self-hosted |
| Traces | Jaeger | OpenTelemetry Collector to the team's tracing backend |

- **Never use Bitnami charts or images,** and **never use ingress-nginx** (retired). Use
  Gateway API.
- Operators (CloudNativePG, Strimzi, ECK, Gateway implementation) are installed **once per
  cluster** by `showcase/k3d/platform.sh`, not by app charts.
- Images reach k3d with `k3d image import`; no registry is needed.
- Every chart has resource requests/limits, liveness/readiness probes, ConfigMaps and
  Secrets, and a PodDisruptionBudget, plus an HPA where scaling makes sense. `DEPLOYMENT.md`
  covers architecture, environments, secrets (production: an external secrets manager),
  scaling, SLOs, a runbook and a monthly cost estimate.
- Verify with `helm lint`, `helm template | kubeconform`, then a real install on k3d and the
  QA journeys against it.

## QA, observer and fix agents

- **QA agent:** runs `run.sh up` (or the k3d install), then the Playwright journeys from
  `ACCEPTANCE.md` and API checks. It saves screenshots, short videos and a report to
  `qa/reports/<date>-<env>/` and a summary to `qa/QA.md`.
- **Observer agent:** during the same run, watches container logs (errors, exceptions), Jaeger
  (failed or slow spans, via its HTTP API), actuator metrics and container health
  (restarts, memory). It links what it finds to QA steps by trace id.
- **Fix agent:** gets one finding with its evidence, fixes it in the app's worktree, and asks
  QA to re-run that journey.
- **Limits:**
  - fix agents never edit `ACCEPTANCE.md` and never weaken a journey or test to make it pass;
  - at most 3 fix rounds per finding, then escalate to the user;
  - **one app at a time,** through build, QA and deployment, so there's never more than
    one app running.

## Rules carried over from the lessons

- `tasks/lessons.md` applies here too.
- Content rules apply to READMEs: own words, credit sources, no copied course material.
- Don't commit or push unless the user asks. One app per branch and pull request.
