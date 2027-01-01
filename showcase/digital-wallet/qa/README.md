# Pennywell QA (Playwright)

One spec per journey of [`../ACCEPTANCE.md`](../ACCEPTANCE.md), from `showcase/templates/qa`. They need the app:

```bash
npm ci && npx playwright install chromium        # once
../run.sh up
npx playwright test                              # all of J1-J8
npx playwright test j4                           # one
QA_ENV=k3d npx playwright test                   # on the k3d cluster (../deploy/k3d.sh up): J1-J4 and J8
```

Run unattended ones under `caffeinate -is`: a Mac that sleeps stops the containers' clocks, not the tests'. J2, J6 and J8 read
the databases with `docker exec`, on k3d with `kubectl exec`. J5, J6 and J7 stop, kill and start containers, so they run on compose
only, and on k3d the report shows them as skipped, with the reason; those three have a limit of 7 minutes. The network's secret (J8)
comes from `../.env`, on k3d from the cluster's Secret.

After each journey, passed or not, `support/fixtures.ts` starts what it had stopped, switches every fault off, waits until
nothing of the journey is in progress, and presses "Check now" as the finance operator: the check every journey ends with.

Two smaller suites run **without the app**:

| Command | What | Port that must be free |
|---|---|---|
| `npm run checks` | the support code: the network's signature against `contracts/vectors`, requests sent at once, deadlines, SQL and containers through a pretend docker, the API clients against canned answers | 31192 |
| `npm run screens` | the built UI (`npm run build` in `../ui` first) with canned answers (`../ui/dev/mock-server.ts`) and the gateway's page policy: keys and lost answers, amounts, pending to paid, switching person, the bell away, polling, a service down, keyboard, contrast of every text in both themes, a phone's width | 31191 |

`exploratory/` has scripts for a person who looks further, with the app up: `node exploratory/<name>.mjs`.

| Script | What |
|---|---|
| `smoke` | the main flow on the real page, with everything the page policy, the network or a script complained about |
| `rush [times]` | the lunch rush: payments per second, memory, how far the outbox falls behind |
| `outage <container> [seconds] [kill\|pause]` | a container gone under a steady load (`RATE=20` new people a second): who dies, what people are told, whether everything catches up, and an audit of the books from the tables themselves |
| `keys` | idempotency keys across people, kinds and bodies, and odd requests. Also on k3d (`QA_ENV=k3d`), through the Gateway; the other scripts know compose only |
| `k3d-network-policy.sh` | k3d only: who reaches whom, and who must not |

| In `support/` | What |
|---|---|
| `fixtures.ts` | what a journey works with: its people, browsers of their own, what it stopped, the books at the end |
| `people.ts` | an API client that acts as somebody: pays, tops up, cashes out, reads what they have |
| `world.ts` | the stand-in's faults, records and crowd |
| `page.ts` | the pages by their test ids: **every assumption about the UI is here** |
| `together.ts` | requests that arrive at once: each on its own connection, all but the last byte sent, then the last bytes together |
| `stack.ts` | SQL through `docker exec` or `kubectl exec`, Postgres's deadlock counter, a shop's books from three places |
| `signing.ts` | the network's signature |
| `api.ts` | calls with their trace ids on the test; `by()` for "within N s" |
| `env.ts`, `cluster.ts` | where the app is, and its secrets: compose or k3d |
| `infra.ts`, `capture.sh` | stop, kill and start a service (compose only); the observer's evidence |
