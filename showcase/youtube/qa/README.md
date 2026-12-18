# QA for Benchreel (Playwright)

A copy of `showcase/templates/qa`; one spec per journey of `../ACCEPTANCE.md` goes into `journeys/` (`j1-<slug>.spec.ts`, …).
What to look at and the commands from outside are in `../contracts/README.md`, "Names QA relies on".

```bash
cd showcase/youtube/qa && npm ci
BASE_URL=http://localhost:31100 QA_ENV=local npx playwright test
```

- `support/` (from the template): `api.ts` records each call's `X-Trace-Id` on the test, `infra.ts` stops, kills and starts a
  service, `capture.sh start|stop <report-dir>` keeps every container's log and memory for the observer.
- `exploratory/storage.mjs`: storage, the upload door, the keys, the edge, the events and Temporal's file, without our services:
  `./run.sh infra`, then `node exploratory/storage.mjs [door|keys|watching|events|address|temporal …]`. About 3 minutes; it kills
  storage and restarts Temporal, so never beside anything else. `exploratory/s3.mjs` signs the calls.
- One worker, no retries: journeys share the running app, and a flaky journey is a finding.
