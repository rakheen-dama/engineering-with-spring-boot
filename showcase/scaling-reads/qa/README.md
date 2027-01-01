# Thistlewick's QA project (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), from the shared template (`showcase/templates/qa`).
Journeys find elements by `data-testid`. J3 waits for a page to expire, about a minute; J6 plays a minute of visitors.

```bash
cd showcase/scaling-reads/qa
npm ci && npx playwright install chromium        # once
npx playwright test                              # on compose (../run.sh up)
QA_ENV=k3d npx playwright test                   # on the k3d cluster (../deploy/k3d.sh up)
```

- `playwright.config.ts`: reads `QA_ENV`, `BASE_URL` (if it is elsewhere), `QA_RUN`; screenshots and videos for every test;
  reports in `reports/<date>-<env>/` (html, results.json, artifacts).
- `support/api.ts`: API checks that record each call's `X-Trace-Id` on the test, and `eventually()` for "within N s".
- `support/thistlewick.ts`: this app's own helpers: products, reviews and visitors through the UI; the books; open notes.
- `support/stack.ts`: what only the outside can see and do: statements counted by Postgres (`pg_stat_statements`), commands seen
  by Redis, containers killed, frozen and started. Through docker on compose; `support/cluster.ts` does the same on k3d through kubectl,
  and freezes and kills through containerd on the node.
- `support/env.ts`: where the app is. It answers `*.localhost` for Node itself: macOS can take 5 s to.
- `support/capture.sh`: the template's, for the observer.
- One worker, no retries: journeys share the running app and count what it does, so nothing else may use it meanwhile,
  not even an open product page (it reads every 2 s).

`exploratory/`, beyond the journeys, against a running app. With `QA_ENV=k3d` on the cluster, unless the table says otherwise:

| | |
|---|---|
| `node exploratory/stores.mjs` | 1,000 visitors at once, 20 reviews at once, made-up numbers, `FLUSHALL` under load, Postgres frozen |
| `exploratory/two-instances.sh up`, `node exploratory/two-instances.mjs`, `… down` | compose only: two instances behind one address |
| `exploratory/k3d-network-policy.sh` | k3d only: who reaches whom, and who must not |
| `QA_ENV=k3d node exploratory/k3d-two-pods.mjs [part …]` | k3d only: two pods of the app; one killed; the cache's pod deleted ten times |
| `QA_ENV=k3d node exploratory/k3d-rollout.mjs [pods]` | k3d only: a restart, an upgrade and a rollback under reads and changes |
| `QA_ENV=k3d node exploratory/k3d-trouble.mjs <part> [pods]` | k3d only: one trouble at a time (kills, deleted pods, rollouts, out of memory, the runbook) under reads and changes, judged by QA's own record, `k3d-truth.mjs` |
| `QA_ENV=k3d node exploratory/k3d-crowds.mjs started 1000 3 gateway` | k3d only: what a crowd on an uncached product costs, and what the app was busy with |
| `node exploratory/after-a-freeze.mjs`, `two-staleness.mjs`, `staleness.mjs`, … | QA's own, described in [QA.md](QA.md). Compose only: `two-staleness.mjs`, and the part `slow` of `outages.mjs` |
| `node exploratory/killed-rebuild.mjs` | J7 step 3, taken apart: whose statement is each of the counted ones |
| `npx playwright test -c exploratory/playwright.config.ts` | what people do to the UI; both themes, contrast, keyboard |

On k3d Postgres is frozen for 20 s at most: Kubernetes restarts it after about 35. The cache can be frozen for as long as on compose. Leave 30 s between two runs of J8, or switching Postgres off takes
up to 25 s instead of 0.4 (CloudNativePG). Killing and starting a pod holds up the script that does it for seconds, so its "slowest read" is not the app's:
read `http_server_requests_seconds` for that.
