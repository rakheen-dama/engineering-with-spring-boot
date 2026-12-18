# Showcase dashboard

One page at **http://127.0.0.1:31000** that answers "which showcase app is running, where, and is it healthy?" and
starts or stops any app in [`../catalog.yaml`](../catalog.yaml): locally (its `run.sh`) or on the k3d cluster (its
`deploy/k3d.sh`). It keeps the showcase's one-app-at-a-time rule for you, and links each app to its UI, Jaeger,
lesson module, `DEPLOYMENT.md` and latest QA report. It is never deployed.

```bash
showcase/dashboard/run.sh up        # builds the jar the first time (or with --build), starts it, prints the URL
showcase/dashboard/run.sh down      # stops it (and an action it is running, with everything that action started)
showcase/dashboard/run.sh status
showcase/dashboard/run.sh logs
```

It needs Java 25 and the tools the apps use (docker, and for k3d: k3d, helm, kubectl) on the PATH of the shell you
start it from: every command it runs inherits that environment. It also needs `lsof` (port checks), and `perl` and an
external `kill` (every command runs in a process group of its own, so Cancel, a timeout or a shutdown also stops what it
left behind); macOS and most Linux distributions ship all three. `run.sh up` refuses without them, and the dashboard
itself won't start without `perl` and `kill`, however it is launched.

## What it shows

- **Running now:** the app, where (`local` or `k3d`), its health (the entry point's `/api/system/health`), its
  containers or pods with state, health, restarts and memory against the limit, and links (UI, API docs, Jaeger, the
  lesson module, `DEPLOYMENT.md`, the latest local QA report). Stop and Logs (a live tail).
- **Catalogue:** every app with its status, last QA result (`qa/QA.md`), Start/Stop for local and k3d, "Rebuild
  images" (off when the app's images exist), Reset (type the id), and its documents rendered.
- **k3d platform:** the cluster and its operators (Envoy Gateway, CloudNativePG, Strimzi), node memory, start/stop.
- **Action drawer:** every action's argv, its output live, exit code and duration, the cleanup after a failed start,
  and Cancel.
- **Behind the scenes:** every command the dashboard ran (actions and probes), with exit codes and durations; the PATH
  and the repo it resolved.

It reads the state from the tools every time (`docker compose ls`, `docker compose ps`, `docker inspect`, `docker stats`,
`helm list`, `kubectl get pods`/`top pods`, `k3d cluster list`, every Kubernetes command naming `k3d-showcase`), so it
stays right when apps are started or stopped from a terminal. The only thing it remembers is the last 20 actions'
output, lost on restart.

## Security

It runs commands on this machine, so the threat is a web page elsewhere making it do so.

| Guarantee | How | Test |
|---|---|---|
| Runs only an allow-list | Every command is an argv array built in `exec.Commands` (an app's `run.sh` / `deploy/k3d.sh` with `up [--replace] [--no-build]`, `down`, `reset`; `k3d/platform.sh up/down`; read-only probes), run with `ProcessBuilder`, never a shell. Tools resolve to absolute paths. | `CommandsTest` |
| Ids and paths can't be smuggled | An id must match `^[a-z0-9-]{1,40}$` and be in the catalogue; a script is the app's folder plus a fixed name, resolved with `toRealPath()` and refused unless it stays inside that folder, is a regular file and is executable. Documents come from a fixed list. Paths with dot segments, `;` or encoded dots are refused (400), encoded slashes too. | `CommandsTest`, `AppFilesTest`, `refusedRequestsRunNothing` |
| Loopback only | `server.address: 127.0.0.1` (and the actuator on 127.0.0.1:31001). | `itListensOnLoopbackOnly` |
| DNS rebinding | Every request must say `Host: 127.0.0.1:31000` or `localhost:31000`, else 421. | `RequestGuardTest` |
| Cross-site requests | Anything but GET needs the dashboard's own `Origin` and `X-Showcase-Dashboard: 1`, else 403. A custom header forces a CORS preflight, and there is no CORS configuration. No cookies. | `RequestGuardTest`, `refusedRequestsRunNothing` |
| Framing, injected scripts | `X-Frame-Options: DENY`, `Content-Security-Policy` with scripts from the dashboard only (styles may be inline: Radix's dialogs inject one), `nosniff`, no referrer. | `securityHeadersOnEveryAnswer` |
| One action at a time | One lock: an action requested while one runs gets 409 naming it, before anything is checked or run. | `oneActionAtATime` |
| One app at a time | A start while another app runs is 409 unless `replace` (the UI asks first; replace becomes the script's own `--replace`, which refuses without it too). Two apps running (started outside) is shown as a violation with Stop buttons. | `anotherAppRunningMeansConfirmFirstThenReplace`, `twoAppsRunningAtOnceIsShownAsAViolation` |
| Bounded commands | A timeout per command (up: 15 min local, 25 min k3d; down 5 min; probes 10 s). On timeout or Cancel the command's process group gets SIGTERM, then SIGKILL after 10 s; a stop that can't be confirmed is reported. Output is capped at 2 MB per action, lines at 8 KB. | `ProcessRunnerTest`, `cancelStopsTheStartAndCleansUp`, `OutputTest` |
| Nothing half-running | A start that fails, times out or is cancelled captures the last 200 log lines into its output, then runs the app's `down`, in the same action. Only an app that already ran there is left alone, and only if the start ended before its script printed the deploy marker (`showcase/CLAUDE.md`). | `aStartThatFailsIsCleanedUpInTheSameAction`, `aStartThatFailsBeforeItDeploysLeavesTheRunningAppAlone`, `AppScriptsTest` |

## Why it runs on the host

It must run docker, helm, kubectl, k3d and the apps' scripts, which run Gradle (`bootBuildImage` talks to the Docker
daemon), read the kubeconfig and use the host's Java and Node. In a container it would need the Docker socket (root on
the host anyway), the kubeconfig, the repo and every CLI: more privilege, no isolation gained.

## Layout

```
app/   Spring Boot (com.engineeringwithspringboot.showcase.dashboard): catalog/, exec/ (the allow-list, the runner),
       actions/, state/ (probes, health), web/ (API, SSE, guards)
ui/    React + Vite + TypeScript, Tailwind, shadcn/ui (built into app's jar); dev server on 127.0.0.1:31090
qa/    Playwright: the journeys of ACCEPTANCE.md (D1-D6), against the real machine
```

API: `GET /api/catalog | state | actions | actions/{id} | actions/{id}/stream (SSE) | commands | meta`,
`POST /api/apps/{id}/start {env, replace, build} | stop {env} | reset {env}`, `POST /api/platform/up|down`,
`POST /api/actions/{id}/cancel`, `GET /api/apps/{id}/logs/stream?env=&service=` (SSE),
`GET /api/apps/{id}/docs/{README|ORIGIN|ACCEPTANCE|DEPLOYMENT|QA}`, `GET /api/apps/{id}/qa/latest`. OpenAPI at
`/swagger-ui.html`.

## Tests

```bash
./gradlew -p showcase :dashboard:app:test                # unit + integration, no Docker: fake docker/helm/kubectl/k3d
cd showcase/dashboard/qa && npm ci && npx playwright test   # D1-D6 against the real machine (dashboard up, k3d created)
```

The integration tests run the whole app against a fake machine (`FakeShowcase`): a fixture repo with app scripts and
fake `docker`, `helm`, `kubectl` and `k3d` that answer from files and record every argv. Probe parsing is tested
against output captured from the real tools while webhooks ran locally and on k3d (trimmed of secrets). Results:
[`qa/QA.md`](qa/QA.md).

## Known limits

- The k3d health check sends `Host: <id>.localhost` to `127.0.0.1:38080` (Java on macOS doesn't resolve `*.localhost`),
  which needs `-Djdk.httpclient.allowRestrictedHeaders=host` (set by `run.sh` and `main`).
- Memory comes from `docker stats` / `kubectl top`, sampled every 10 s: right after a start it shows "–" for a moment.
- An app counts as running on k3d while it has a Helm release in `showcase-<id>`, even if its pods are failing (its
  health then says so).
