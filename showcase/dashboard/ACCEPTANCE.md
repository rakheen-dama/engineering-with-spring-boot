# Acceptance: the showcase dashboard

The journeys QA runs against the dashboard (Playwright, `qa/journeys/d1-…` to `d6-…`), approved with the plan
(`PLAN.md`, section 6). Fix agents may not edit this file or weaken a journey.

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
