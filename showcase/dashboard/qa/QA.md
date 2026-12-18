# QA summary: dashboard

**Latest run:** 2026-12-18 01:46–01:50 UTC, local, after the third review round on #64
([report](reports/2026-12-18-0346-local/)). **6 of 6 journeys pass** (D1–D6, 3.3 min); nothing is left running.

## Third review round (PR #64)

Six items, one line each in the commit message. Checked on the real machine as well as by tests: with webhooks running
locally, a Start with "Rebuild images" was cancelled while the images were building; the action ended `cancelled`
without a cleanup, and the same containers kept running, healthy.

## Second review round (PR #64)

**Run:** 2026-12-18 01:11–01:15 UTC, local ([report](reports/2026-12-18-0311-local/)): 6 of 6 journeys passed (3.6 min);
`deploy/k3d.sh up` then `down` outside the dashboard left the namespace empty.

Nine new comments and four follow-ups, all fixed; one line each in the commit message. Checked beyond the tests:
`k3d.sh down` against stand-in helm/kubectl (a release that isn't installed counts as done; any other helm error
fails `down`, both uninstalls tried; a failed topic deletion keeps `webhooks-data` for a retry), and a red run of the
new shutdown-during-cleanup test, whose leftover processes were stopped by their recorded pids.

## First review round (PR #64: CodeRabbit, security review)

**Run:** 2026-12-18 00:33–00:36 UTC, local ([report](reports/2026-12-18-0233-local/)): 6 of 6 journeys passed (3.2 min),
the exploratory check passed, nothing was left running.

33 items, all assessed; the fixes and their guards are listed in the commit message. What the reruns found:

- **`k3d.sh down` really failed, and used to say it succeeded.** With failures now reported (CodeRabbit's first
  inline comment), D3 and D4 failed on the first rerun: `helm uninstall webhooks-data --wait` deleted the Strimzi
  `KafkaTopic`s together with their Kafka cluster, the topic operator could no longer finalize them, and they stayed
  `Terminating` (the uninstall hit its deadline after 5 min). The old `|| true` had hidden it and left the topics
  behind. Fixed: `down` deletes the topics first, while Kafka still runs; `up` then `down` leaves the namespace empty
  (checked by hand and through D3, D4 and a cancelled start).
- **D1 read the command log of the whole dashboard process:** on a second run in the same process its locator matched
  four rows (Playwright's strict mode). It now takes the newest matching row (the log is newest first): the same check
  of this run's action.
- **A cancelled k3d start, for real:** the exploratory script, run once without its precondition (webhooks running
  locally), clicked Start on k3d. Cancel ended the action `cancelled` only after its tree was stopped, the cleanup
  ran `k3d.sh down` (exit 0), and the namespace emptied.
- **`.env` and old volumes:** with the project's volumes present and `.env` moved aside, `run.sh up` refused before
  starting anything and named the two ways out.

### Earlier run (2026-12-17, before the review round)

**Run:** 2026-12-17 23:43–23:47 UTC, local, against the real machine (Docker Desktop, k3d cluster `showcase`,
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
