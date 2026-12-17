# QA summary: dashboard

**Latest run:** 2026-12-17 23:43–23:47 UTC, local, against the real machine (Docker Desktop, k3d cluster `showcase`,
webhooks as the app) ([report](reports/2026-12-18-0143-local/)). **6 of 6 journeys pass** (D1–D6, 3.5 min), the exploratory check
passes, nothing is left running.

- **Journeys:**
  - D1: webhooks started locally from the page in 24 s;
  - D2: the move to k3d asked first, Cancel created nothing, the confirmed move stopped local first, and sampling
    the state every 2 s never saw two apps;
  - D3: stop on k3d;
  - D4: a terminal's `run.sh up/down` showed on the page within 10 s, with no action of the dashboard's;
  - D5: every refused request was a 4xx ProblemDetail and ran no script; 31000 listens on 127.0.0.1 only;
  - D6: with 31120 held, the start failed on compose's own "bind: address already in use" and the same action
    captured the logs and ran `run.sh down` (exit 0); with the port free, the same Start succeeded.
- **Exploratory** (`exploratory/console-and-log-tail.mjs`): every screen and document loads with no console error
  or failed request (CSP included); a log tail streams, and its process ends after the viewer leaves.
- **Observer:** the dashboard logged 14 lines in the run window, all INFO, all JSON (one per action start and end).
  Afterwards no `showcase-*` compose project, no release in a `showcase-*` namespace, no `run.sh`/`k3d.sh`, no
  log tail and no port holder was left. The dashboard's JVM used 83–172 MiB (`-Xmx128m`).

### Earlier run (same day)

**Run:** 2026-12-17 23:34 UTC, local ([report](reports/2026-12-18-0134-local/)). 6 of 6 journeys passed. The exploratory pass that
followed found two problems, fixed before the latest run:
- **Documents answered 406 to the page:** it asks for JSON first, and the endpoint produced only `text/markdown`. The
  integration test had missed it (its client sends no `Accept`). Fixed: the endpoint sets its content type
  whatever the client accepts; `documentsAreMarkdownWhateverThePageAccepts` guards it.
- **A log tail outlived its viewer by 30–35 s:** a closed socket's first write can still succeed into its buffer, so
  with a heartbeat every 15 s the second one noticed. Now every 5 s; `aLogTailEndsWhenItsViewerGoesAway` guards
  the kill.

Reports (screenshots, videos, each journey's actions with their output, the dashboard's log) stay on this machine:
`qa/reports/` is git-ignored.
