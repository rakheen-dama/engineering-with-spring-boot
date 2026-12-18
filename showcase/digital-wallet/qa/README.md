# Pennywell QA (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), from `showcase/templates/qa`. They need the app:

```bash
npm ci && npx playwright install chromium        # once
../run.sh up
npx playwright test                              # all of J1-J8
npx playwright test j4                           # one
```

J5, J6 and J7 stop, kill and start containers with docker, so they run on compose only, with a limit of 7 minutes.

| In `support/` | What |
|---|---|
| `api.ts` | calls with their trace ids on the test; `by()` for "within N s" |
| `infra.ts`, `capture.sh` | stop, kill and start a service; the observer's evidence |
