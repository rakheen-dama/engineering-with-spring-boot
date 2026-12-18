# Thistlewick's QA project (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), from the shared template (`showcase/templates/qa`).
Journeys find elements by `data-testid`. J3 waits for a page to expire, about a minute; J6 plays a minute of visitors.

```bash
cd showcase/scaling-reads/qa
npm ci && npx playwright install chromium        # once
BASE_URL=http://localhost:31100 QA_ENV=local npx playwright test
```

- `playwright.config.ts`: reads `BASE_URL`, `JAEGER_URL`, `QA_ENV`, `QA_RUN`; screenshots and videos for every test;
  reports in `reports/<date>-<env>/` (html, results.json, artifacts).
- `support/api.ts`: API checks that record each call's `X-Trace-Id` on the test, and `eventually()` for "within N s".
- `support/thistlewick.ts`: this app's own helpers: products, reviews and visitors through the UI; the books; statements
  counted by Postgres (`pg_stat_statements`), commands seen by Redis, open notes; containers killed, frozen and started.
  It uses docker, so the failure journeys run against compose only.
- `support/infra.ts`, `support/capture.sh`: the template's, for the observer.
- One worker, no retries: journeys share the running app and count what it does, so nothing else may use it meanwhile,
  not even an open product page (it reads every 2 s).

`exploratory/`, beyond the journeys, against a running app:

| | |
|---|---|
| `node exploratory/stores.mjs` | 1,000 visitors at once, 20 reviews at once, made-up numbers, `FLUSHALL` under load, Postgres frozen |
| `exploratory/two-instances.sh up`, `node exploratory/two-instances.mjs`, `… down` | two instances behind one address |
| `node exploratory/after-a-freeze.mjs`, `two-staleness.mjs`, `staleness.mjs`, … | QA's own, described in [QA.md](QA.md) |
| `node exploratory/killed-rebuild.mjs` | J7 step 3, taken apart: whose statement is each of the counted ones |
| `npx playwright test -c exploratory/playwright.config.ts` | what people do to the UI; both themes, contrast, keyboard |
