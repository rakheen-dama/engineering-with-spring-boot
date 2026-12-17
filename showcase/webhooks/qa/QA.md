# QA summary: webhooks

## Review round (PR #63): CodeRabbit and security review

**Runs:** 2026-12-17, local 19:42 UTC ([folder](reports/2026-12-17-2342-local-review/)) and k3d 21:53 UTC ([folder](reports/2026-12-17-2353-k3d-review/)), after the
fixes from the local CodeRabbit review (14 findings) and the automated security review (2). **8 of 8 journeys pass in
both environments; every exploratory check passes** (local: 12 Playwright checks, 4 scripts, 68 API probes; k3d: the
same plus `k3d-replicas.sh` and `k3d-one-replica-killed.sh`). No ERROR lines and no `whsec_` in any log; the
delivery-service HPA stayed at 2. `./gradlew -p showcase build`: 69 tests, all green (19 new).

- **Security S2 (reproduced):** the gateway forwarded `/api/accounts/a/orders/..;/..;/..;/actuator/env` and seven
  other dot-segment, path-parameter and encoded-dot paths to the service unchanged (`PathConfinementTest`, red
  before the fix). It now refuses them with a 400 before routing (`PlainPaths`), and every service's actuator moved to
  its own management port. On k3d, Envoy already normalizes dot segments (a 404 for no route); path parameters still
  reach the gateway and get its 400.
- **Security S1:** merchant authentication is a production blocker in `DEPLOYMENT.md` and `values-production.yaml`
  (the account-in-path design stays, as approved).
- **Fixed from CodeRabbit:** Kafka's log on a named volume (compose), breaker with threshold 1, a whole-attempt
  deadline (trickling endpoints), NUL bytes in answers, a dead-letter topic for records that can never be processed,
  dead-lettering a last attempt that recorded nothing, the restore runbook, configurable NetworkPolicy ports, one
  booking per account and event, the merchant's history write, verification before rules, field-owned hook updates,
  undecodable secrets, and keeping the one-time secret when installing it in the demo merchant fails.

**Latest runs:** 2026-12-17, after fix round 2: **k3d** 20:52 UTC ([report](reports/2026-12-17-2252-k3d/report.md)) and
**local** 21:03 UTC ([report](reports/2026-12-17-2303-local/report.md)). **8 of 8 journeys pass in both environments,
every exploratory reproduction passes, no open blocker, major or minor finding.**

- **Fixed in round 2** (each in one round, the log capture in two): K2 Envoy's escaped-slash redirect (shared
  `ClientTrafficPolicy`), K3 the HPA scaling on JVM start-up (CPU request from measured idle use, scale-up
  stabilization), K4 Kafka's memory (1 Gi), K5 oversized headers (431 ProblemDetail), O1 the lease-reclaim warning
  (in its trace, naming event and endpoint), O2 slow DNS on registration (2 s bound, its own span, `ndots: 2`), and the
  QA log-capture gap (`support/capture.sh`).
- **Known limits added:** Tomcat-level 431s carry no `X-Trace-Id`; on k3d, headers over 60 KiB get Envoy's
  plain-text 431.
- **Memory:** k3d peaks 221-264 Mi per app pod, Kafka 646 Mi of 1 Gi; local sum of peaks 1.77 GiB (limits 3.6 GB).

### Earlier run: k3d, first run

**Run:** 2026-12-17 20:11 UTC, **k3d** ([report](reports/2026-12-17-2211-k3d/report.md)). QA agent only so far (observer
and fixes follow). **8 of 8 journeys pass** after a QA-harness fix: J5 failed on the first run because the k3d "kill"
was a graceful stop, not a SIGKILL (K1); with a real SIGKILL through containerd it passed. New minor findings K2-K5
(Envoy's escaped-slash redirect, the HPA scaling on JVM start-up, Kafka at 82% of its limit, header-size errors).

- **Journeys:** J1-J4 and J6-J8 passed on the first run (5.7 min, 3 delivery-service replicas); J5 passed on re-run (34 s).
- **k3d checks:** no duplicate claims across 3 replicas (40 of 40 once), the per-endpoint cap held (4 in flight), one
  replica SIGKILLed mid-burst lost nothing, concurrent replay 202/409/409, NetworkPolicies match the architecture.
- **Memory:** app pods peak 221-271 Mi (limits 384-448 Mi); Postgres 282 of 512 Mi; Kafka 629 of 768 Mi.

### Earlier run: local, after fix round 1

**Run:** 2026-12-17 19:33 UTC, local, after fix round 1 ([report](reports/2026-12-17-2133-local/report.md)). **All 8 journeys
pass, all exploratory reproductions pass, no open blocker or major finding.**

- **Journeys:** 8 of 8 passed (5.0 min), including J3/J4 (timing) and J5/J8 (outside failures).
- **Fixed in round 1:** E1 (major, fractional money truncated), O1 (major, attempt spans said nothing), and the minors
  E2–E6, O2–O4. Details and the tests guarding each: the round's report.
- **Known limits added:** Paketo's plain-text launcher lines; Tomcat-level 400s carry no `X-Trace-Id`.
- **Memory:** 1.75 GiB in use after the run (limits 3.6 GB); no container above 68% of its limit.

### Earlier run

**Run:** 2026-12-17 16:32 UTC, local ([report](reports/2026-12-17-1632-local/report.md)). The first run: QA agent
and observer; its findings were fixed in round 1.

- **Journeys:** 8 of 8 passed (J1–J8, 4.9 min, one worker, no retries), including the timing journeys J3 (circuit)
  and J4 (dead letter after 8 attempts) and the outside failures J5 (`docker kill` delivery-service) and J8
  (`docker stop` subscription-service).
- **Exploratory:** SSRF guard, tenant isolation, order state machine, gateway surface, concurrent replay and the UI's
  reload/back/two-tab behaviour all held. Findings: 1 major (E1, a fractional `amountCents` is silently truncated),
  5 minor (E2 amount field rewrites input, E3 double-submit creates two orders, E4 validation errors name no
  field, E5 `%2F` gets Tomcat's HTML 400, E6 unbounded request bodies). Reproductions are in `qa/exploratory/`.
- **Memory:** sum of per-container peaks 1.77 GiB (limits 3.6 GB); no container above 70% of its limit.
