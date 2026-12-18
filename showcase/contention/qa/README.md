# Frontrow's QA project (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), from the shared template (`showcase/templates/qa`).
Journeys find elements by `data-testid`. J7 waits for a hold to run out, about 2 minutes.

```bash
cd showcase/contention/qa
npm ci && npx playwright install chromium        # once
BASE_URL=http://localhost:31100 QA_ENV=local npx playwright test
BASE_URL=http://contention.localhost:38080 JAEGER_URL=http://jaeger.localhost:38080 QA_ENV=k3d npx playwright test
```

- `playwright.config.ts`: reads `BASE_URL`, `JAEGER_URL`, `QA_ENV`, `QA_RUN`; screenshots and videos for every
  test; reports in `reports/<date>-<env>/` (html, results.json, artifacts). The `qa-run` skill writes the summary to
  `qa/QA.md`.
- `support/api.ts`: API checks that record each call's `X-Trace-Id` on the test (for the observer), and
  `eventually()` for "within N s" criteria.
- `support/infra.ts`: failure injection from outside (stop, kill, start a service) with docker locally and kubectl
  on k3d. Every kubectl call names the context (`KUBE_CONTEXT`, default `k3d-showcase`), never the current one; on k3d
  a service is a Deployment in namespace `showcase-<app>` with pod label `app.kubernetes.io/name=<service>`.
- `support/frontrow.ts`: this app's own helpers: holds through the UI, the crowd, the ledger check, the retry counter,
  and stopping the database (locally its container; on k3d CloudNativePG's hibernation annotation).
- `support/capture.sh start|stop <report-dir>` (env `APP_ID`, `QA_ENV`): the evidence for the observer, every
  container's log and `docker stats` / `kubectl top` every 10 s. It follows containers, not pods, so a restarted
  container or a pod created mid-run (a kill, the HPA) gets its own `logs/<pod>.<id>.log`; on stop, a restarted
  container's previous instance is saved too. Start it before the journeys, stop it after the exploratory pass.
- One worker, no retries: journeys share the running app, and a flaky journey is a finding.
