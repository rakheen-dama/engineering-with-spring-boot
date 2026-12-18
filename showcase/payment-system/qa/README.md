# Copperbell QA (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), from `showcase/templates/qa`. They need the app:

```bash
npm ci && npx playwright install chromium        # once
../run.sh up
npx playwright test                              # all of J1-J8, about 10 minutes
npx playwright test j4                           # one
```

Run unattended ones under `caffeinate -is`: a Mac that sleeps stops the containers' clocks, not the tests'. Passwords and
the shop's signing key come from `../.env`. J2, J5, J7 and J8 use `docker exec`, `kill`, `stop` and `start`, so they run
on compose only. J6 waits by itself when it is within 5 minutes of midnight UTC.

After each journey, passed or not, `support/fixtures.ts` starts whatever it had stopped, clears the faults, and makes the
check every journey ends with: the ledger's totals are 0, and no payment has two approvals.

Three smaller suites run **without the app**:

| Command | What | Ports that must be free |
|---|---|---|
| `npm run checks` | the support code: signing and encryption against `contracts/vectors`, the searches, the parsers, how docker is called, and the shop's helper on the shop's real page | 31191 |
| `npm run screens` | the dashboard's built UI (`npm run build` in `../ui` first) with canned answers: sign-in, CSRF, an ended session, what is left of another user, live refresh, errors, keyboard, contrast in both themes | 31191 |
| `npx playwright test -c card-frame/playwright.config.ts` | the card fields in a real browser across two origins; run it after changing them | 31100, 31140 |

| In `support/` | What |
|---|---|
| `fixtures.ts` | what a journey works with: an API client per account, browsers, the shop, what it stopped |
| `merchant.ts`, `signing.ts`, `cards.ts` | a merchant's server: signed requests, tokens from encrypted cards |
| `dashboard.ts` | the dashboard as an API and as a page |
| `shop.ts` | the demo shop's page: **every assumption about it is here** |
| `stack.ts` | SQL, logs, Kafka's tools (with a small heap), Jaeger |
| `api.ts` | calls with their trace ids on the test; `by()` for "within N s" |
| `infra.ts`, `capture.sh` | stop, kill and start a service; the observer's evidence |
