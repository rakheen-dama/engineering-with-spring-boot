# Plan: the showcase dashboard

Spec: `showcase/CLAUDE.md` ("The dashboard") and the orchestrator's `dashboard` command. Status: plan, waiting for a
decision on the open questions. Local only, never deployed, never containerised.

## 1. Purpose

One page at `http://127.0.0.1:31000` that answers "what showcase app is running, where, and is it healthy?" and starts
or stops any app in `catalog.yaml`, locally (its `run.sh`) or on the k3d cluster (its `deploy/k3d.sh`). It holds the
one-app-at-a-time rule for people who don't want to remember it, and it is where you go from an app to its UI,
Jaeger, lesson module, `DEPLOYMENT.md` and latest QA report. It runs scripts on the host, so it is built as a small,
locked-down control plane: an allow-list of commands, loopback only, no state of its own beyond the actions it ran.

## 2. Guarantees and how each is enforced

| Guarantee | How |
|---|---|
| **Only one app running** | `POST …/start` without `replace=true` while any other app runs (local or k3d) is answered **409** with what is running; nothing is executed. The UI turns that 409 (and the state it already shows) into a confirmation dialog: "webhooks is running locally. It will be stopped first." Confirm sends `replace=true`, which maps to the script's own `--replace` (the scripts refuse without it too: defence in depth). After every action the dashboard re-reads the state; if more than one app shows up (started outside it), a red banner names them with a Stop button each. |
| **Runs only the app's scripts and the documented k3d/Helm commands** | A fixed allow-list in one class (`Commands`): each verb maps to an argv **array** built from a template, executed with `ProcessBuilder` (no shell, no string concatenation into a command line). Action verbs: `run.sh up [--replace] [--no-build] | down | reset`, `deploy/k3d.sh up [--replace] [--no-build] | down | reset`, `k3d/platform.sh up | down`. Read-only probes (also fixed argv): `docker info`, `docker compose ls/ps/logs`, `docker stats --no-stream`, `docker images`, `helm list`, `kubectl get/top/logs`, `k3d cluster list`, every Kubernetes call with `--context k3d-showcase` / `--kube-context k3d-showcase`. |
| **App ids and paths can't be smuggled** | `id` must match `^[a-z0-9-]{1,40}$` **and** be an id in `catalog.yaml`; `env` is an enum (`local`, `k3d`); flags are booleans. Script paths are built as `<root>/showcase/<id>/run.sh` (or `deploy/k3d.sh`), resolved with `toRealPath()`, and must stay under `<root>/showcase/<id>/`, be a regular executable file and exist; otherwise 404/422 and nothing runs. |
| **Reads state, stores none** | Running apps, health, containers, pods and memory come from the probes above on every `GET /api/state` (cached 2 s so several tabs don't multiply calls). The catalogue is re-read when `catalog.yaml`'s mtime changes. The only memory it keeps is the last 20 actions it ran (their output), which is lost on restart, and nothing depends on it. |
| **Loopback only** | `server.address=127.0.0.1`, `server.port=31000`. |
| **DNS-rebinding and CSRF protection** | A filter before everything (UI and API): `Host` must be `127.0.0.1:31000` or `localhost:31000`, else **421**. Every non-GET request must carry `Origin: http://127.0.0.1:31000` or `http://localhost:31000` **and** the header `X-Showcase-Dashboard: 1`, else **403**. The custom header forces a CORS preflight from any other origin, and no CORS mapping exists, so the preflight fails. No cookies or sessions to steal. GETs change nothing. `X-Frame-Options: DENY` and a strict CSP (`default-src 'self'`) against clickjacking a Start button. |
| **One action at a time** | A single lock: a second action while one runs gets **409** naming the running action. The UI disables every action button while one runs. |
| **Bounded commands** | Every process has a timeout (`up` local 15 min, `up` k3d 25 min, `down`/`reset` 5 min, platform `up` 15 min, `down` 5 min, probes 5–10 s). On timeout or Cancel the whole process tree is destroyed (`ProcessHandle.descendants()`, then the parent, TERM then KILL after 10 s). Output is streamed line by line over SSE and kept in a ring buffer capped at 2 MB per action (older lines dropped with a marker). |
| **A failed start leaves nothing half-running** | If `up` exits non-zero, times out or is cancelled, the same action first captures the last 200 lines of the app's logs (`docker compose -p showcase-<id> logs --no-color --tail 200`, or `kubectl logs --tail 200` per pod) into its output, then runs the matching `down` as a cleanup step, shown in the action's log and in "Behind the scenes". |
| **Docker or the cluster down** | `docker info` failing turns every Start off with the reason ("Docker is not running"). k3d buttons show "the cluster is stopped: Start on k3d starts it" when `k3d cluster list` shows it stopped. |

## 3. Shape

```
showcase/dashboard/
  README.md  ACCEPTANCE.md  run.sh
  app/   Spring Boot (com.engineeringwithspringboot.showcase.dashboard), :dashboard:app
  ui/    React + Vite + TS, Tailwind, shadcn/ui, tokens.css copied from ui-kit (built into app's jar)
  qa/    Playwright, copied from templates/qa
```

- **`app/` next to `ui/`** because `showcase.ui` builds `../ui` into the applying project's jar (the same layout a
  pattern app uses: `app/` + `ui/`). Plugins: `ewsb.spring-boot-module`, `showcase.service` (actuator, validation,
  springdoc; tracing export is turned off: there is no Jaeger of its own), `showcase.ui`. `bootBuildImage` is
  disabled for it. `settings.gradle.kts` gets `include(":dashboard:app")`.
- **Libraries:** `spring-boot-starter-webmvc`, SnakeYAML (managed by Boot) for the catalogue, JDK `ProcessBuilder`
  and `HttpClient`, Jackson for the probes' JSON. Nothing else. UI adds `react-markdown` + `remark-gfm` (pinned) to
  show the docs.
- **Runs on the host, not in a container: confirmed.** It must run `docker`, `helm`, `kubectl`, `k3d` and the apps'
  scripts, and those scripts run Gradle (`bootBuildImage` talks to the Docker daemon), read the user's kubeconfig and
  use the host's Node and Java. A container would need the Docker socket, the kubeconfig, the repo, the Gradle and
  npm caches and every CLI baked into its image: more privilege and more drift, and no isolation gained, since the
  socket alone is root on the host. Its health probes also target host addresses (`localhost:31100`,
  `127.0.0.1:38080`).
- **`run.sh up [--build] | down | status | logs`:** its own small script (the app template is compose-specific).
  `up` builds the jar (`./gradlew -p showcase :dashboard:app:bootJar -q`) when it is missing or with `--build`, then
  starts `java -Xmx128m -jar …` in the background with `SHOWCASE_ROOT` set, writes the PID to
  `dashboard/app/build/dashboard.pid` and logs to `dashboard/app/build/dashboard.log`, waits for
  `/actuator/health`, prints the URL. `down` stops that PID (and only if it is our java process). It refuses to start
  when 31000 is taken.
- **Finding the repo:** `SHOWCASE_ROOT` (set by `run.sh` to the repo root), else walk up from the working
  directory to the first folder holding `showcase/catalog.yaml`; fail at startup with a clear message if neither.
- **Versions:** Java 25 (the lessons' toolchain), Node 24 (`ui/.nvmrc`, the same rule as webhooks), the same
  Vite/React/Tailwind/shadcn pins as webhooks unless a newer patch exists at build time.
- **Child process environment:** inherits the user's environment (PATH with docker/helm/kubectl/k3d, HOME,
  KUBECONFIG), working directory = the script's folder. The PATH used is logged once at startup and shown in the
  panel, so "command not found" is diagnosable.
- **Health on k3d:** Java on macOS doesn't resolve `*.localhost` the way browsers and curl do, so k3d health goes to
  `127.0.0.1:38080` with `Host: <id>.localhost` (the JDK `HttpClient` needs
  `-Djdk.httpclient.allowRestrictedHeaders=host`, set in `run.sh`). Verify at build time.

## 4. Endpoints

All JSON; errors are `ProblemDetail`. Everything below `/api`.

| Method | Path | What |
|---|---|---|
| GET | `/catalog` | Apps from `catalog.yaml`: id, title, type, catalog status, source, lesson link, `canRunLocal` (`run.sh` exists), `canRunK3d` (`deploy/k3d.sh` exists), images present (`docker images showcase-<id>/*`), QA summary (first "Latest run" paragraph of `qa/QA.md`, plus `8 of 8` parsed into a badge when it is there), the docs that exist. |
| GET | `/state` | `docker` (up?), `k3d` (cluster exists/running, platform releases `eg`/`cnpg`/`strimzi` deployed?, node memory), `running`: a list of `{id, env, health (UP/DOWN/unreachable + body), since, containers or pods: [name, state, health, restarts, memMiB, limitMiB], links: {ui, jaeger, apiDocs}}`, and `violation` when the list has more than one entry. Cached 2 s; memory sampled every 10 s. |
| POST | `/apps/{id}/start` | Body `{env, replace, build}`. 202 `{actionId}`; 409 if another app runs and `replace` is false (body lists them); 409 if an action runs; 404 unknown id; 422 if the env isn't available for this app. |
| POST | `/apps/{id}/stop` | Body `{env}`. 202 `{actionId}`. Stopping something not running is a 202 that runs the idempotent `down` (the scripts tolerate it). |
| POST | `/apps/{id}/reset` | Body `{env}`. `run.sh reset` or `k3d.sh reset` (deletes the app's data). The UI asks for the id to be typed. |
| POST | `/platform/{up\|down}` | `k3d/platform.sh up` (create or start the cluster and operators) or `down` (stop the cluster, keeps data). Refused with 409 while an app runs on k3d (for `down`). |
| GET | `/actions` | The last 20: id, app, env, verb, argv, cwd, started, ended, exit code, duration, state (running, succeeded, failed, timed-out, cancelled), cleanup ran?. |
| GET | `/actions/{id}` | One action with its captured output. |
| GET | `/actions/{id}/stream` | SSE: `line` events (the output so far, then live), then one `end` event with exit code and duration. |
| POST | `/actions/{id}/cancel` | Destroys the process tree; a cancelled `up` then runs its cleanup. |
| GET | `/apps/{id}/logs/stream?env=&service=` | SSE log tail of the running app: local `docker compose -p showcase-<id> logs -f --tail 200 [service]`; k3d `kubectl logs -f --tail 100 --prefix -l app.kubernetes.io/name[=service] --all-containers --max-log-requests 12`. The process is killed when the client disconnects; at most 2 streams at once; lines capped at 8 KB. |
| GET | `/apps/{id}/docs/{doc}` | `text/markdown` of a whitelisted file: `README`, `ORIGIN`, `ACCEPTANCE`, `QA` (`qa/QA.md`), `DEPLOYMENT` (`deploy/DEPLOYMENT.md`). |
| GET | `/apps/{id}/qa/latest` | The newest `qa/reports/<yyyy-mm-dd-hhmm>-<env>/report.md` (folder name must match that pattern; reports are local-only). |
| GET | `/actuator/health` | Its own health (used by `run.sh`). |

## 5. Screens

One page with a header (title "Showcase", a `dashboard` badge, theme toggle, link to `showcase/README.md`), using
the UI kit.

1. **Banners** (only when true): "Docker is not running"; "2 apps are running: … " with Stop buttons; "an action is
   running: Start webhooks (k3d), 3:12" with a link to it.
2. **Running now** card: app title, env badge (`local` / `k3d`), health badge (word + colour), uptime; a table of
   containers or pods (name, state, health, restarts, memory / limit with a small bar); the total memory; links:
   Open UI, API docs, Jaeger, lesson module, DEPLOYMENT.md, latest QA report; Stop and Logs buttons. "Nothing
   running" when empty.
3. **Catalogue** table: app (title + id), type, lesson, catalog status badge, QA (badge `8/8` plus the date, link to
   QA.md), **Local** column (Start / Stop, "Rebuild images" checkbox), **k3d** column (Start / Stop), Docs menu
   (README, ORIGIN, ACCEPTANCE, DEPLOYMENT, QA). Buttons that can't act say why in a tooltip ("no run.sh yet:
   planned", "Docker is not running", "an action is running").
4. **Action** drawer: opens on every action; the argv, live output (monospace, auto-scroll, cap marker), exit code,
   duration, cleanup step if it ran; Cancel while running.
5. **Logs** view: the running app's log tail with a service/pod filter and pause.
6. **Docs** view: the chosen Markdown file rendered (tables included), with its path.
7. **Platform** card (small): k3d cluster running/stopped/absent, the three operator releases, node memory;
   Start cluster / Stop cluster.

**Behind the scenes** panel (bottom drawer, as in every app): every command the dashboard ran, actions and probes,
newest first, with argv, exit code, duration and the action it belonged to (probes are collapsed into one row per
poll); the PATH in use; the repo root it resolved. No environment values beyond PATH.

## 6. ACCEPTANCE draft

Setup: the dashboard up (`showcase/dashboard/run.sh up`), the webhooks app built once (its images exist), the k3d
cluster created (`showcase/k3d/platform.sh up`), nothing running. "Within N" counts from the click.

**D1. Start an app locally from the dashboard.**
1. Click Start (Local) on webhooks with "Rebuild images" off.
   - The action drawer shows the argv `showcase/webhooks/run.sh up --no-build` and its output as it arrives.
   - Within 4 min the action ends with exit code 0, and Running now shows `webhooks · local · Healthy` with 8
     containers, each with memory.
   - `docker compose ls` lists `showcase-webhooks` running; Open UI answers 200 at `http://localhost:31100`.
   - Behind the scenes lists the command with exit 0 and its duration.

**D2. Move it to k3d: confirmation, local stopped first, never both.**
1. With webhooks running locally, `POST /api/apps/webhooks/start {"env":"k3d","replace":false}` (with Origin and
   header).
   - 409 naming `webhooks (local)`; `GET /api/actions` has no new action.
2. Click Start (k3d) on webhooks.
   - A dialog says webhooks is running locally and will be stopped first. Cancel: no action is created and the
     local app keeps running.
3. Click Start (k3d) again and confirm.
   - The argv is `showcase/webhooks/deploy/k3d.sh up --replace --no-build`.
   - Within 10 min the action ends with exit 0; Running now shows `webhooks · k3d · Healthy` with its pods.
   - `docker compose ls` shows no running `showcase-*` project.
   - Sampling `/api/state` every 2 s during the action, `running` never has 2 entries and `violation` is never set.

**D3. Stop.**
1. Click Stop on the running card, confirm.
   - The argv is `showcase/webhooks/deploy/k3d.sh down`; exit 0 within 3 min.
   - Running now says "Nothing running"; `helm list -A --kube-context k3d-showcase` lists no release in a
     `showcase-*` namespace; the Platform card still shows the cluster running.

**D4. State stays right when the app is driven outside the dashboard.**
1. In a terminal, `showcase/webhooks/run.sh up --no-build`.
   - Without a reload, within 10 s of the app answering healthy, Running now shows `webhooks · local · Healthy`.
   - The Actions list has no new entry (the dashboard didn't run it).
2. In the terminal, `showcase/webhooks/run.sh down`.
   - Within 10 s Running now says "Nothing running".

**D5. Refused requests run nothing.** Each is checked with `GET /api/actions` unchanged and no child process
(`pgrep -f 'showcase/.*/(run|k3d)\.sh'` empty).
1. `POST /api/apps/nope/start` → 404 ProblemDetail.
2. `POST /api/apps/..%2Fwebhooks/start` and `POST /api/apps/webhooks/start {"env":"prod"}` → 4xx ProblemDetail.
3. A POST with `Origin: http://evil.example` → 403; a POST without `X-Showcase-Dashboard` → 403.
4. `GET /api/state` with `Host: evil.localhost:31000` → 421.
5. A second Start while an action runs → 409 naming the running action.
6. `lsof -nP -iTCP:31000 -sTCP:LISTEN` shows only `127.0.0.1:31000`.

**D6. A failing start leaves nothing half-running.**
1. Hold the Postgres slot: `python3 -m http.server 31120 --bind 127.0.0.1` in a terminal.
2. Click Start (Local) on webhooks.
   - The action ends failed (exit ≠ 0) and shows compose's port error.
   - The same action shows a "cleanup" step running `showcase/webhooks/run.sh down` with exit 0.
   - Afterwards `docker compose ls -a` shows no `showcase-webhooks` containers, and Running now says "Nothing
     running".
3. Stop the port holder and click Start (Local) again.
   - It ends with exit 0 and the app is healthy (then Stop it).

## 7. Testing

- **Unit:**
  - `Commands`: every verb/env maps to exactly the expected argv; unknown ids, ids not in the catalogue, `..`,
    symlinks pointing outside the app folder, a missing or non-executable script are refused.
  - `CatalogReader`: parses today's `catalog.yaml`; tolerates unknown keys; picks up changes by mtime.
  - State parsing from captured fixtures (saved real outputs): `docker compose ls/ps --format json`,
    `docker stats --no-stream --format json`, `docker images`, `helm list -o json`, `kubectl get pods -o json`,
    `kubectl top pods --no-headers`, `k3d cluster list -o json`; the violation rule.
  - `RequestGuard`: the Host / Origin / custom-header matrix.
  - `ActionRunner`: the lock, timeout kills the whole tree (a fake script that spawns a sleeping child), the output
    cap, cleanup after a failed `up`.
  - QA summary extraction from the webhooks `QA.md`.
- **Integration** (`@SpringBootTest`, random port, no Docker): a temp `SHOWCASE_ROOT` fixture with a catalogue, fake
  `run.sh`/`k3d.sh`/`platform.sh`, and fake `docker`/`helm`/`kubectl`/`k3d` executables first on the PATH
  (`dashboard.path` property) that answer from fixtures and record every argv to a file. Asserts: the exact argv
  run for start/stop/replace, 409s, SSE streams (`line` then `end`), cleanup after failure, refused requests run
  nothing, the state endpoint follows the fakes' changing answers.
- **Playwright** (copied from `templates/qa`, `BASE_URL=http://127.0.0.1:31000`): D1–D6 against the real Docker and
  k3d with webhooks as the app; slow, run locally, one at a time like every QA run.

## 8. Ports and memory

- `127.0.0.1:31000` only; the Vite dev server on `127.0.0.1:31090` (the +90 slot relative to the dashboard),
  proxying `/api` to 31000.
- One JVM with `-Xmx128m`; expect about 200 MiB resident. It runs next to any one app and isn't counted in an app's
  budget (`showcase/CLAUDE.md`).

## 9. Open questions

1. **Rebuilding images on Start.** *Recommended:* a "Rebuild images" checkbox, off when the app's images exist
   (`docker images showcase-<id>/*`), on when they don't; the argv gets `--no-build` when it's off. Alternative:
   always build (minutes per start).
2. **Lesson module links.** *Recommended:* add `defaults.repo_url` to `catalog.yaml` (the orchestrator's edit) and
   link `…/tree/main/<source>` on GitHub, with the local path shown as copyable text next to it (browsers won't open
   `file://` from an http page). Alternative: local path only.
3. **Cleanup after a failed start.** *Recommended:* automatic, as in D6: capture the last 200 log lines into the
   action's output, then run `down`. Alternative: leave the containers for inspection and offer a "Clean up" button,
   which breaks "nothing half-running" until someone clicks it.

## Decisions (orchestrator, 2026-12-17, under the user's delegation)

1. Rebuild on Start: a "Rebuild images" checkbox, default off when the app's images exist, on when they don't (off = `--no-build`).
2. Lesson links: `defaults.repo_url` in `catalog.yaml`; link the module on GitHub, show the local path as copyable text.
3. Failed start: automatic cleanup (`down`) after capturing the last 200 log lines into the action's output.
