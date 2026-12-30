# CLAUDE.md

Guidance for Claude (and any other contributor) working in this repository.

## What this repo is

**Engineering with Spring Boot** is a series of runnable, tested implementations
of system-design patterns and key technologies. Each module backs a blog post and
a YouTube video. The point of every module is to **show a problem happening for
real, then fix it in measurable steps**. Prose explains; code proves.

## Stack (do not deviate without asking)

- Java 25 (toolchain). Use modern Java: records, sealed interfaces, pattern
  matching `switch`, `var` where it reads better, virtual threads.
- Spring Boot 4.x (Spring Framework 7). Version lives in `gradle/libs.versions.toml`.
- Gradle (Kotlin DSL) via the wrapper. Shared build config is the convention
  plugin `build-logic/src/main/kotlin/ewsb.spring-boot-module.gradle.kts`; the test tasks every Java project shares
  (knownBroken, verifyKnownBroken, timingTest) live in `ewsb.java-conventions`, also applied by `ewsb.java-library`.
- PostgreSQL 18, Redis 8, Kafka 4 (KRaft). Local infra: root `compose.yaml` for
  `engineering-patterns/` modules; every `key-technologies/<tech>/` module has its
  **own named `compose.yaml`** (see "Key-technology modules").
- Tests: JUnit 5 + AssertJ + **Testcontainers** (real databases, never H2 or
  mocks for persistence behaviour).
- Schema: Flyway migrations. `spring.jpa.hibernate.ddl-auto=validate`.
- Load tests: k6 scripts under `load-tests/<module>/`.

## Repository layout

```
core-concepts/<concept>/        api-design, data-modeling, consistent-hashing, ... (concept-module skill)
ml-system-design/<topic>/       feature-engineering, embeddings, ..., bot-detection (ml-module skill; Java + Python)
engineering-patterns/<pattern>/ contention, scaling-reads, real-time-updates, ...
key-technologies/<tech>/        dynamodb, redis, kafka, ... (lowercase; each has its own compose.yaml)
system-designs/<design>/        ticketmaster, webhooks, ... (design-module skill; several services per design)
showcase/<app>/                 final, best version per design/pattern: React UI, Helm plan; separate Gradle build, not in CI (see showcase/CLAUDE.md)
load-tests/<module>/            k6 scripts
articles/<area>/<module>/       blog series per module (module-article skill; voice in articles/STYLE.md)
build-logic/                    Gradle convention plugin(s)
```

A folder only becomes a Gradle module when it gets code: add it to
`settings.gradle.kts` and give it a `build.gradle.kts` that applies
`id("ewsb.spring-boot-module")`.

Java base package: `com.engineeringwithspringboot.<module>`.

## The shape of every pattern module

1. **Problem** - a small concrete scenario (README "The problem").
2. **Naive implementation** - plausible code that looks correct.
3. **Proof it breaks** - a test tagged `@Tag("known-broken")` that fails, plus
   a k6 script that shows the failure under load.
4. **Fixes as separate strategies** - one class per approach behind a common
   interface, each selectable at runtime (e.g. `?strategy=pessimistic`).
5. **Measurements** - correctness + throughput + p99 for each strategy,
   recorded in the module README.
6. **Write-up** - the module README, which becomes the blog post / video outline.

### Strategy + contract-test pattern

- Every approach implements the module's strategy interface and is a Spring
  bean named by its URL key (`@Component("naive")`).
- One abstract **contract test** holds the correctness assertions. Each strategy
  gets a tiny subclass. A strategy that is wrong on purpose gets
  `@Tag("known-broken")`.
- `./gradlew build` excludes `known-broken`. `./gradlew knownBroken` runs only
  those and is expected to fail (for people and videos: watch the naive version fail). CI runs `verifyKnownBroken`
  instead: `knownBrokenResults` runs the same tests and records their failures without failing, then the verify task
  checks that every class tagged `known-broken` ran and failed at least one test (and in ML modules every marked
  Python test failed; `.github/scripts/check-known-broken.py`). Both are cached, so only affected modules rerun; a demo
  that stops failing fails its module's `verifyKnownBroken`.
- Contracts with a wall-clock bound (a p99 latency) are tagged `timing`: `test` leaves them out, `timingTest` runs
  them, and `check` includes it, so `./gradlew build` still runs everything. Prefer counts; use `timing` only when
  the time is the lesson.
- CI (`.github/workflows/ci.yml`): two jobs on separate runners, in parallel (one after the other in a single job,
  a full run took 47 of its 60 minutes). `build`: `build -x timingTest --max-workers=2 --continue` for every module
  (the build cache skips unchanged ones), then `timingTest --no-parallel` on its own. Two test tasks at a time: four,
  each with its own containers, starved the 4-core runner when every module ran (2026-12-12 to 12-14). Containers
  that are slow to start under load get an explicit startup timeout (Elasticsearch: 3 min). `known-broken`:
  `verifyKnownBroken --continue` for every module, in its own job; the build cache reruns only the modules a change can
  affect (code, dependencies, declared test inputs). The nightly run (02:00 UTC) and manual runs with `no_cache` turn
  the build cache off, so every test and every known-broken suite really runs. Each job times out after 60 minutes, and the
  known-broken step logs memory and container counts (summary in the next step) to show the runner's headroom.

## Key-technology modules

Built with the `tech-module` skill (`.claude/skills/tech-module/SKILL.md`). Differences
from pattern modules:

- Episodes explore one technology's behaviour (data model, access patterns,
  consistency, concurrency primitives, scaling limits). Each ❌ strategy is a natural
  misuse of the technology, paired with the right way to do it.
- Contracts assert what the technology itself reports (consumed capacity, offsets,
  `EXPLAIN`, `INFO`, `_stats`), never wall-clock timings.
- **Own compose project:** `key-technologies/<tech>/compose.yaml` starts with
  `name: ewsb-<tech>` and holds only that module's services. `application.yaml`
  sets `spring.docker.compose.file: compose.yaml` (bootRun runs in the module
  directory). Never add a key-technology service to the root `compose.yaml`.
- Host ports must not clash with the root compose (5432, 6379, 9000, 9001, 9092,
  7233, 8233) or any other module's compose. Comment each port in the file.
- Testcontainers use the same image tags as the module's `compose.yaml`.
- Every module README has an **emulator fidelity** table: what the local image
  does differently from the managed service, with sources. Don't build an episode
  whose proof depends on behaviour the emulator lacks.
- Folder names are lowercase (`git mv` the old camelCase folders when a module starts).

## Core-concept modules

Built with the `concept-module` skill (`.claude/skills/concept-module/SKILL.md`).

- Each concept module is about a trade-off: 3–6 episodes comparing options against a
  stated requirement. The ❌ option is one that breaks that requirement.
- Contracts assert counts and bounds (rows scanned, keys moved, round trips,
  bytes), never wall-clock times. Timing-based lessons (numbers to know) use a
  benchmark harness and record results in the README with the hardware.
- **Overlap first, and every module stands alone:** an idea an earlier module already
  teaches still gets a small episode, sized to what this lesson says about it. The README's
  "Covered elsewhere" table links the earlier module as the deeper treatment. The overlap
  check keeps the episode small; it doesn't decide whether the idea gets one
  (`tasks/lessons.md`, "Every module stands alone").
- Infra only if needed. A module that uses Docker gets its own named
  `compose.yaml` (`name: ewsb-<concept>`), with the same rules as key-technology modules.
- Folders are lowercase kebab-case (`data-modeling`, `numbers-to-know`).

## ML system design modules

Built with the `ml-module` skill (`.claude/skills/ml-module/SKILL.md`). The subject is ML
*systems* (features, training/serving parity, honest evaluation, serving, freshness),
not model architecture. Models stay small and simple.

- **Two languages per module:**
  - `python/` (a `uv` project): synthetic data, offline features, training,
    evaluation. Exports artifacts (ONNX model, golden files) to `build/ml/`.
  - `src/` (Spring Boot): online features and serving, with ONNX Runtime for Java
    running inside the JVM.
- Convention plugin `ewsb.python-ml` (created with the first ML module):
  - `pythonSync`, `pythonTest` (wired into `check`) and `train`, which runs
    before the Java tests;
  - `pythonKnownBroken`, wired into `knownBroken`.

  `uv` must be installed locally and in CI.
- Feature definitions live in one file that both languages read. A Python→Java
  **parity test** replays a golden file through the online path.
- Contracts are deterministic: synthetic data with planted signal, fixed seeds,
  and assertions on **gaps and bounds** (leak gap, recall@k, parity tolerance),
  never exact scores. Thresholds come from runs with at least 5 seeds, recorded
  in the README. Each test stays under ~60 s on a laptop CPU.
- Known-broken: `@Tag("known-broken")` in Java, `@pytest.mark.known_broken` in Python.
- Own named `compose.yaml` (`name: ewsb-ml-<topic>`) only if needed, with the
  key-technology rules.

## System-design modules

Full designs (Hello Interview problem breakdowns such as Ticketmaster, or other
sources such as a webhook-delivery write-up), built with the `design-module` skill
(`.claude/skills/design-module/SKILL.md`). A design is **several Spring Boot
services**, not one app.

- **Layout:** `system-designs/<design>/` holds:
  - `gateway/` (Spring Cloud Gateway);
  - one subproject per service (`ewsb.spring-boot-module`);
  - `contracts/` (OpenAPI / JSON Schema files, not shared Java classes);
  - `system-tests/` (`ewsb.java-library`);
  - one named `compose.yaml` (`name: ewsb-<design>`).
- **Every split has a written reason** (different data, scaling, failure isolation
  or ownership). Usually 2–5 services plus the gateway; merge what has no reason
  to be separate.
- **One database per service, enforced:** one Postgres container with a database
  and a user per service, each user allowed into its own database only. Data
  another service needs is copied by events, an outbox or CDC, with its staleness
  stated.
- **Every sync call has a timeout;** retries are bounded. No service reads another's database.
- **Config per service:** each service names its config file after itself
  (`spring.config.name=booking-service`), so several services can run in one test JVM.
- **Episode 1 is the baseline:** the high-level design working end to end. Later
  episodes are the deep dives, each a ❌ / fix pair chosen by a configuration
  property on the service it changes, with contracts in `system-tests/` that
  assert state across services.
- **System tests** start each service as its own Spring context on a random port
  in one JVM (as real-time-updates does for multiple instances), with
  Testcontainers infra, and can stop or restart one service mid-test.
- **Compose:**
  - `docker compose up` starts infra and the trace viewer;
  - `docker compose --profile app up` adds the services, built with `bootBuildImage`;
  - every container has `mem_limit`, and every JVM an `-Xmx`;
  - only the gateway's port is published.
- **Memory budget:** planned per design and measured with `docker stats`. It
  must fit on a laptop that is also running an IDE. Heavy infra (Elasticsearch,
  Kafka) only where an episode needs it.
- **Tracing:** every service and the gateway export OpenTelemetry traces to a
  local viewer in the design's compose file: `spring-boot-starter-opentelemetry`,
  `management.opentelemetry.tracing.export.otlp.endpoint` (Jaeger 2.x on OTLP/HTTP 4318),
  `management.otlp.metrics.export.enabled: false` (the starter also pushes metrics, which Jaeger doesn't take),
  Kafka `template.observation-enabled` / `listener.observation-enabled`. A trace crosses an outbox or a job table
  only if the row stores the `traceparent` and the worker continues it (webhooks' `TraceContexts`).
- **Shared test classpath:** each service's config file and Flyway location are named after it
  (`db/<service>`, never `db/migration`); `SystemUnderTest` excludes JDBC/Flyway auto-configuration from the gateway.
- **Images:** Paketo's memory calculator refuses a JVM whose fixed regions don't fit `mem_limit` (240 MB code cache
  by default): `JAVA_TOOL_OPTIONS` sets `-Xmx`, `MaxMetaspaceSize`, `ReservedCodeCacheSize` and `-Xss`.
- For sources that aren't primary (blogs, course write-ups), technical claims are
  checked against RFCs, official docs or the engineering blogs of companies that
  run such systems before the build relies on them.

## Showcase (final versions)

`showcase/` holds the final, best version of each system design and engineering pattern:
only the approach the lessons concluded is right, with production defaults, a React UI,
`run.sh`, and a Helm deployment plan verified on a local k3d cluster.

- **It is a separate Gradle build** (`./gradlew -p showcase …`). CI and the root build
  never see it.
- **Its rules are in `showcase/CLAUDE.md`,** and they replace this file's lesson rules
  there: no ❌ strategies, no strategy switches, no demo hooks.
- **Skills:** `showcase-app`, `qa-run`, `deploy-plan`, `showcase-orchestrator`
  (catalog, batches, worktrees, sweeps, portal) and `showcase-refresh`.
- **One showcase app runs at a time** (locally or on k3d). The dashboard
  (`showcase/dashboard/`, 127.0.0.1:31000) shows what's running and starts or stops apps
  from `showcase/catalog.yaml`.
- Every app uses the same ports (entry at 31100). Host ports from 31000 up belong to the
  showcase; lesson modules stay below 30000.

## Articles

Each finished module gets a blog series, built with the `module-article` skill.

- Posts live in `articles/<area>/<module>/<nn>-<slug>.md`: Markdown with YAML
  frontmatter and Mermaid diagrams, 2,000–3,000 words of prose each.
- `articles/<area>/<module>/series.md` maps the module's episodes (which are
  really chapters) to posts. The same arcs will later become video episodes.
  Code, test names and strategy keys keep their episode numbers.
- Voice and pacing rules live in `articles/STYLE.md`: warm, curious, nuggets
  rather than an onslaught, real linked stories, analogies that say where they
  break. Update its feedback log when the user's feedback applies beyond one post.
- Backend mechanics (SQL, Redis commands, Kafka config) first; Java only when
  unavoidable. Every number of ours comes from this repo; numbers from published case
  studies are labelled, linked and kept apart from ours (`articles/STYLE.md`).
- Published on the personal site first (canonical URL), then imported to Medium.

## Commands

```bash
./gradlew build                                        # compile + all passing tests
./gradlew :engineering-patterns:contention:test        # one module
./gradlew :engineering-patterns:contention:knownBroken # watch the naive version fail
./gradlew verifyKnownBroken --continue                 # CI's check: every demo still fails (cached per module)
./gradlew timingTest --no-parallel                     # wall-clock contracts (tag `timing`), on an idle machine
./gradlew :engineering-patterns:contention:bootRun     # starts compose.yaml automatically
k6 run load-tests/contention/book-tickets.js           # load test (app must be running)
```

Docker must be running for tests (Testcontainers) and `bootRun` (compose).

## Rules when writing code here

- Make the failing test exist **before** the fix. Never weaken a contract test
  to make a strategy pass. If a strategy legitimately trades off (e.g. undersells
  under contention), document it rather than loosen the assertion silently.
- Concurrency tests: release all workers together with a `CountDownLatch`, use
  `Executors.newVirtualThreadPerTaskExecutor()`, and assert on database state
  afterwards, not on return values alone.
- No `Thread.sleep` to "make the race happen" in production code. If a demo
  needs a wider race window, make it an explicit, documented, test-only knob.
- Keep each strategy class small and self-explanatory - it will be shown on screen.
- Prefer explicit SQL (`@Query`, `JdbcClient`) when the SQL *is* the lesson.
- A test that reads a file from the module folder rather than the classpath (a script, Dockerfile or config copied
  into a container) declares its folder as a test input: `tasks.withType<Test>().configureEach { inputs.dir("…") }`.
  Otherwise the build cache reuses the test's results after that file changes. CI checks it
  (`.github/scripts/check-test-inputs.py`).
- `open-in-view` is off. Transactions belong in the strategy/service layer.

## Rules when writing content (READMEs, posts, scripts)

- Write in our own words. Paid course material (e.g. Hello Interview) is study
  material: do **not** copy or closely paraphrase its text or diagrams. Credit
  and link to it as further reading where it helped.
- Cite primary sources (PostgreSQL docs, Kafka docs, Redis docs, papers) for
  technical claims.
- Every claim about performance must come from a measurement in this repo,
  with the hardware/setup noted.

## Measurement conventions (design modules to produce useful numbers)

Everything runs in small local containers, so absolute throughput isn't the story.

- **Contracts and headline results are hardware-independent counts:** keys moved,
  rows scanned, WAL bytes, round trips, recall. Counts that depend on timing
  (oversold items, retries, lag) are reported with their setup, like ratios.
- **Timing measurements are sweeps, not single points.** Vary concurrency, added
  latency or data size, and report ratios between strategies and where curves
  bend or cross. A measurement script should output a table across the sweep.
- **Constrain resources on purpose** so bottlenecks show: `cpus:` / `mem_limit:`
  in compose, small connection pools, injected network latency (Toxiproxy or
  `tc`). Record the constraints next to the results.
- Where a simple relationship predicts the result (e.g. hot-row throughput ≈
  1 / lock-hold-time), put the prediction next to the measurement.
- **Real-scale runs are optional and rare.** At plan time, a module may flag one
  capstone for a cloud run (large VM or managed service) to show which ratios hold
  at scale. Never extrapolate a laptop number into a production claim.

## Current state

- **`contention`** (episodes 1–9): build green. `knownBroken` fails in exactly
  five classes (Naive, SeatCounterOnly, BlockNoLock, LimitNaive, RedisLeaseCrash).
  Tables live in schema `contention` (the compose Postgres is shared). `TransactionRetrier` counts
  `contention.retries{strategy,reason}`; contracts print retries. `for-update` is the pessimistic twin of
  `optimistic` (episode 5); `SerializableWriteSkewDemoTest` shows SSI catching write skew with no shared row
  (the limit strategies' 40001s are all "concurrent update" on the event row). Results and the concurrency
  sweep are in its README (`load-tests/contention/measure.sh`). Article series in `articles/engineering-patterns/contention/`.
- **`scaling-reads`** (episodes 1–8): build green. `knownBroken` fails in exactly
  four classes (DenormalizedStale, StaleCache, StampedeNaive, HotKeyNaive).
  Strategies: naive → indexed → denormalized (stale/live) → cache (stale/versioned)
  → stampede (naive/coalesced) → hot-key (naive/fanout). Stampede races go through `stampede/CacheMissGate`
  (no-op in the app; test `HeldMissGate` holds readers after their miss); without it the race depended on the
  scheduler and the ❌ demo sometimes passed in CI.
- **`blob-storage`** (episodes 1–6): build green. `knownBroken` fails in exactly
  one class (`DirectNaiveServerLearnsOfUploadTest`, both tests: the record stays
  PENDING). `UploadContractTest` checks database state and accepts `Completed` or
  `AlreadyCompleted` from the callback, so `direct-evented` runs it with events on.
  Smoke-tested with `bootRun`. Strategies: proxy → direct-naive (relies on the client callback)
  → direct-evented (RustFS bucket event → `POST /storage-events`) → reconciliation
  → multipart → signed downloads. Storage is RustFS (`rustfs/rustfs:1.0.7`) in
  Testcontainers and `compose.yaml`; event tests tunnel RustFS to the app's random
  port via `host.testcontainers.internal:18080`.
- **`multi-step-processes`** (episodes 1–11): build green. `knownBroken` fails in exactly
  eight classes (NaiveCrash, NaiveCompensation, CheckpointedExactlyOnce, InMemoryWaitExternalEvent,
  ChoreographyDualWriteCrash, UnversionedWorkflowReplay, UnboundedLoyaltyWorkflow, UnpatchedDbosVersioning). Strategies: naive → checkpointed
  (+ lease/`SKIP LOCKED` recovery poller) → idempotent → saga (+ pick wait) → choreography
  on Kafka (dual-write vs outbox) → temporal (+ `Workflow.getVersion`) → loyalty workflow
  (Continue-As-New; its test runs a second Temporal container with lowered history limits)
  → dbos (DBOS 1.4.0 wired by hand on Spring's DataSource, patching on, executor id per instance;
  it raises Jackson 3 to 3.2.3 for the module) → choreography-cdc (embedded Debezium 3.7.1 reads
  `cdc_outbox` from the WAL; one relay instance per slot, `multistep.cdc.enabled`; the module pins
  all `org.apache.kafka` jars to Boot's Kafka version, 4.4.0 with Boot 4.2.0). Postgres needs `wal_level=logical` (compose.yaml and
  this module's Testcontainers set it; an older compose Postgres must be recreated). k6 results are
  in its README (`load-tests/multi-step-processes/measure.sh` and `chaos.sh`); only `naive` lost
  orders under kill -9. Compose and tests use `apache/kafka:4.2.2` (4.1.0 hit KAFKA-19888).
  Follow-ups planned in `tasks/todo.md` (DBOS, embedded Debezium, k6). Tests run Postgres,
  Kafka and a `temporalio/temporal` dev server in Testcontainers; the external-event contract
  boots a second app context ("instance B"). Temporal is wired by hand, not via its starter.
- **`scaling-writes`** (episodes 1–9 + 4b, 9b): build green. `knownBroken` fails in exactly twelve classes
  (NaiveWriteCost, SplitBurst, QueuedBatching, BatchMemoryCrash, AsyncCommitDurability, BatchLogOverload,
  ByCountryPlacement, ByPostPlacement, ModuloReshard, BatchLogHotKey, FlatLiveAggregation, HierarchicalLiveCrash).
  Episode 9b (`live-exactly-once`): write processors in Kafka transactions (producer/template/tx manager are
  deliberately not beans), root reads `read_committed`; compose Kafka sets the transaction-log replication to 1. Episode 4b
  (`async-commit`, `SET LOCAL synchronous_commit = off`) is proven lossy by SIGKILLing a test-only Postgres
  container (`KillablePostgres`). Contracts assert costs Postgres and
  Kafka report (WAL bytes, HOT ratio, row writes, scans, end offsets, lag), not timings; `PgStats` evicts
  the pool so backends publish their stats. Its test Postgres keeps fsync ON (autovacuum off,
  checkpoint_timeout=1h). Strategies: naive → split → queued → async-commit → batch-memory/batch-log (offsets in PG, same tx)
  → shed → placement by-country/by-post/by-user (shard DBs on one server) → modulo/slot-migration reshard
  → hot-split → live-flat/live-hierarchical. The burst contract runs in its own context (4-connection pool). Tables live in schema
  `scaling_writes` (the compose DB's `public` Flyway history belongs to multi-step-processes).
  k6 results are in its README (`load-tests/scaling-writes/measure.sh` + burst/overload/hot-post scripts).
  Offsets in Postgres carry the Kafka topic id; offsets from a recreated topic are forgotten on assignment.
  `TopicsReady` holds the app's start until every partition's leader answers ListOffsets: a burst onto a just-created
  topic wedged the idempotent producer in CI (2026-12-21). long-running-tasks and multi-step-processes have the same class;
  relays that send one record at a time don't need it.
- **`long-running-tasks`** (episodes 1–8): build green. `knownBroken` fails in exactly eight classes
  (SyncAcceptance, QueuedNoSweeperHandoff, QueuedLiveness, FixedLeaseLiveness, HeartbeatPoison, DlqDuplicate,
  IdempotentBackpressure, BoundedMixedWorkload). Jobs live in Postgres (schema `long_running_tasks`); Redis carries
  only ids: a `pending` list and an `inflight` sorted set scored by lease deadline (Lua scripts with `#!lua`, so Redis
  refuses them whole when out of memory). Strategies: sync → queued (+ sweeper; the job row is the outbox) → fixed-lease
  / heartbeat → dlq (attempts counted at claim) → idempotent (`Idempotency-Key`) → bounded (503 above `max-pending`)
  → split-queues (fast/slow, overrun moves a job) → buffered (Kafka in front of Redis, relay keeps ≤ `window`, after
  Slack). Overload tests cap Redis at used + 32 KB; the test Redis runs `--latency-tracking no` (per-command histograms
  would eat the headroom). Workers are platform threads; `longtasks.workers.enabled=false` makes a web-only instance.
  k6 results are in its README (`load-tests/long-running-tasks/measure.sh`); in k6 the workers never stall, so the
  unbounded burst limps (OOM refusals, slower drain) rather than locking up; the lockup is shown by the contract test.
- **`real-time-updates`** (episodes 1–7): build green. `knownBroken` fails in exactly seven classes
  (NaivePollDelivery, PollLatency, NaiveSseResume, PlainSocketZombie, InProcessMultiInstance, PubSubOwnership,
  ModuloPlacement). Two interfaces for the two hops: `Delivery` (hop 1, `?strategy=`: poll-naive → poll → long-poll
  → sse-naive/sse → websocket-naive/websocket) and `Fanout` (hop 2, `realtime.fanout`: in-process → pubsub → modulo/ring).
  Postgres is the log; each room's `seq` is bumped under its row lock, and `SeqCursor` (subscribe first, then replay
  after the cursor) makes reordered or lost pushes harmless. Episodes 6–7 start extra app contexts (`AppInstance`,
  pool size 5); clients must close before instances. Ring membership is a Redis sorted set (stand-in for ZooKeeper).
  Measured with a Java driver (`measure` task, `load-tests/real-time-updates/measure.sh`), not k6: k6 can't read SSE.
- **`key-technologies/elasticsearch`** (episodes 1–9): build green. `knownBroken` fails in exactly ten classes
  (DynamicMapping, ObjectReviews, SearchAfterWrite, RefreshEveryWrite, BlindPut, PerEventUpdate, FromSize,
  SearchAfter, LatLonBox, DualWrite). Compose project `ewsb-elasticsearch`: Elasticsearch 9.5.6 on 9200
  (single node, security off, replicas 0) and Postgres 18 on 5442 (episode 9 only). Plain `ElasticsearchClient`
  (elasticsearch-java 9.5.6, Boot-managed), no Spring Data. Strategies: mapping dynamic/explicit → object/nested
  → refresh (search-after-write, refresh-every-write, wait-for, get-by-id) → OCC (blind-put, seq-no, partial-update)
  → likes (per-event-update, buffered-bulk) → pagination (from-size, search-after, pit) → geo (lat-lon-box, geo-point)
  → Postgres sync (dual-write, outbox-external with `version_type=external`). Contracts read `_mapping`, `_stats`,
  `_version` and `_nodes/stats`. Episode 4's index sets `refresh_interval` explicitly (search-idle shards hide the
  stale read), and `ClientPool` raises the Rest5Client pool (default 10 per node throttles `wait_for` writes).
  Episode 9's crash/pause seam is `IndexingHook`, implemented only by the test bean `Faults`. k6 results are in its README
  (`load-tests/elasticsearch/measure.sh`).
- **`key-technologies/kafka`** (episodes 1–10): build green. `knownBroken` fails in exactly twelve classes
  (Unkeyed, MerchantKey, SharedGroup, CommitOnReceive, CommitAfter, AcksOne, NoIdempotence, SendEach,
  RetryInPlace, ConsumerGroupWorkers, DeleteRetention, AtLeastOnce). Compose project `ewsb-kafka`: three KRaft nodes
  (broker + controller each) `apache/kafka:4.4.0` on 19092–19094 and Postgres 18 on 5443; auto topic creation
  is off, so topics are `NewTopic` beans or `Topics.create` (RF 3, `min.insync.replicas=2`, waits for a full ISR and serving
  leaders: writing to a just-created topic wedged the idempotent producer). Tests use `KafkaCluster` (three
  `KafkaContainer`s in one quorum; `pause`/`kill`, paused nodes left out of the bootstrap list). Plain
  `KafkaProducer`/`KafkaConsumer`/`KafkaShareConsumer`/`Admin` where the setting is the lesson; Spring Kafka for
  `KafkaTemplate`, listeners and `@RetryableTopic`. Strategies: keys (unkeyed/merchant/parcel) → group layout →
  commit timing (+ `ApplyHook` crash seam) → acks (own throwaway cluster; followers `docker pause`d, leader
  SIGKILLed; replication throttling cannot do it, it skips in-sync replicas) → producer retries through
  Toxiproxy (test-only, `ghcr.io/shopify/toxiproxy:2.13.0`) → batching → poison (retry-in-place vs retry topics +
  DLT, `DeliveryHook` seam) → share groups (4.4 share-group DLQ, `share.version=2` default) → delete vs
  compacted rebuild (`parcels.status.*` compresses retention to seconds in tests) → exactly-once with the raw
  transaction API (`sendOffsetsToTransaction`, stable `transactional.id` per instance, `CommitHook` crash seam;
  `Topics.readAll` reads `read_committed`). Test fault hooks are all in `@KafkaIntegrationTest`, so one context. k6 results in its README
  (`load-tests/kafka/measure.sh`).
- **`key-technologies/redis`** (episodes 1–10): build green. `knownBroken` fails in exactly eleven classes
  (GetSetCounter, NoEviction, DelRelease, RdbDefault, AsyncLock, FixedWindowNaive, ScanSortLeaderboard,
  NoClaimWorker, PubSubFeed, UntaggedQueue, SingleKeyReads). Compose project `ewsb-redis`: `redis:8.12.1-alpine`
  primary on 6381, replica on 6382 (episode 5), and a three-primary cluster in one container on 7101–7103
  (`cluster/start-cluster.sh`, announces 127.0.0.1, ports published 1:1; needs `cluster-bus-port-protected-mode no`
  since 8.12). Plain Lettuce (Boot-managed 7.8.0), no Spring Data Redis; endpoints in `ewsb.redis.*`, filled by a
  `DynamicPropertyRegistrar` in tests, where a `@Primary` `ClientResources` with `MappingSocketAddressResolver`
  maps the cluster's announced 127.0.0.1:710x to Testcontainers' ports. Strategies: get-set/incr → noeviction/
  allkeys-lru → del-release/token-release → rdb-default/aof-always (test-only `KillableRedis`, SIGKILL) →
  async-lock/wait-ack (test-only `ReplicatedPair`, failover by `REPLICAOF NO ONE`) → fixed-naive/fixed/sliding →
  scan-sort/zset (+ geo) → no-claim/autoclaim (streams) → pubsub/stream → untagged/hash-tag + hot-single/hot-copies.
  `8.12.2-alpine` had an empty platform list on Docker Hub on 2026-12-08; bump once it is whole. k6 results are in its README
  (`load-tests/redis/measure.sh`); in k6 the hot key does not slow its node at 2,000 reads/s, it only shows where the load lands.
- **`key-technologies/flink`** (episodes 1–9 + 5b, 9b): build green. `knownBroken` fails in exactly thirteen classes
  (FieldState, ProcessingTime, MonotonousOutOfOrder, BoundedStraggler, BoundedIdlePartition, ProcessWindow,
  FixedSessions, DedupForever, IncrementSink, RestartFresh, HotKey, VelocityTumbling, RulesConnect). Compose project `ewsb-flink`: Kafka
  `apache/kafka:4.2.2` on 9095 (listens on 9095 inside too, so transactions can reach the broker) and Postgres 18
  on 5444. Flink 2.3.1 runs embedded: a `MiniCluster` bean (`FlinkCluster`, 2 TaskManagers × 4 slots, RocksDB,
  incremental checkpoints to `build/flink`), dashboard/REST on 8081 under bootRun. Contracts read Flink's REST API
  (`FlinkRest`: checkpoint stats, restored checkpoint, `numRestarts`, per-subtask metrics, watermarks,
  `numLateRecordsDropped`, RocksDB `estimate-num-keys`). The module pins `org.apache.kafka` to **4.2.0**:
  `flink-connector-kafka` 5.1.0-2.3's exactly-once sink breaks on Boot's 4.4.0, so no Spring Kafka here. Tests set
  `checkpoint-interval=1h` and the min pause equal to it, so checkpoints happen only when a test triggers one; a
  crash is `crashTaskManagers()` (all TaskManagers closed, new ones started). Event time is synthetic; ticks
  (pseudo-user `~tick`) move the watermark on every partition. Strategies: tumbling → field/keyed-state →
  processing/event-time → monotonous/bounded/bounded-late-output/idleness → process-window/aggregate →
  fixed-sessions/session-gap (5b) → dedup-forever/expiring → increment-sink/upsert-sink/kafka-2pc → restart-fresh/savepoint-rescale +
  hot-key/salted → fraud capstone velocity-tumbling/sliding (CEP, `connect` enrichment, 2PC alerts) →
  rules-connect/rules-broadcast (9b: the threshold from a rules topic; broadcast state reaches every subtask). Runs on Java
  25 although Flink documents 17/21. Test event time starts 3 h ago: Kafka sinks stamp records with event time, and
  older than 7 days the broker's retention deletes them. k6 results are in its README (`load-tests/flink/measure.sh`).
  `SaltedTest` once lost part of one partition's clicks in CI (not reproduced; cause unknown). Its
  assertion message reports Flink's source record count and each window stage's late drops, so a
  repeat names the cause.
- **`key-technologies/postgres`** (episodes 1–9 + 2b, 6b, 7b, 9b): build green. `knownBroken` fails in exactly fourteen
  classes (Autocommit, NoIndex, PartialPredicateMissing, Ilike, JsonbArrow, Haversine, ReadCheckWrite, ReadCommitted,
  RepeatableRead, ConnectionPerRequest, DirectInstances, DeleteRetention, ReplicaReads, AsyncReplication). Compose project
  `ewsb-postgres`: one image `ewsb-postgres:18.7-postgis`, built from `docker/Dockerfile` by compose and by
  Testcontainers (`ImageFromDockerfile`): Docker Official `postgres:18.7-trixie` + PostGIS and PgBouncer from the
  signed apt.postgresql.org repo (only trusted sources; the prebuilt multi-arch PostGIS image shipped different
  PG versions per arch and broke CI, `postgis/postgis` is amd64-only, no verified PgBouncer image exists) as `primary` on 5446 (`max_connections=30`, labelled as a Postgres service
  connection) and a hot standby `replica` on 5447 (`replication/replica-start.sh`: `pg_basebackup -R`, named
  `replica1`; `replication/primary-init.sh` sets `synchronous_standby_names` via ALTER SYSTEM so initdb does not
  hang), and `pgbouncer` on 6432 (same image, `docker/pgbouncer.ini`, transaction mode, pool 10, role `app` from
  `V8__app_role.sql`; also in the shared Testcontainers setup on a Docker network). JdbcClient + Flyway, no JPA. Read strategies (eps 2–5) return a `Query`; `Explain` runs it under
  `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` and contracts assert plan nodes, index names and buffers. Seed data
  comes from ApplicationRunners (`ProfileData`, `PostsData`, `EventsData`), then VACUUM ANALYZE. Strategies:
  autocommit/transaction → no-index/composite/covering, partial → ilike/tsvector-gin → jsonb-arrow/containment →
  haversine/postgis-gist → read-check-write/for-update/serializable-retry/occ-version → isolation levels →
  connection-per-request/pooled → direct/pgbouncer (four Hikari pools in the test) → delete-retention/partition-drop → replica-reads/lsn-check → async/sync
  (`SET LOCAL synchronous_commit`). Eps 9/9b use test-only `ReplicatedPostgres` (own pair; standby cut off by
  clearing `primary_conninfo`, primary SIGKILLed, `pg_promote()`), not the shared context. The `Replica` bean is
  not a DataSource (a second one would turn off Boot's). k6 results are in its README (`load-tests/postgres/measure.sh`): in k6 the auction race forks rarely (1 in 10 accepted), the contract shows it reliably.
- **`key-technologies/temporal`** (episodes 1–10): build green. `knownBroken` fails in exactly nine classes
  (WallClock, ChargeNaive, HoldInActivity, PollCarrier, SignalAddress, Sequential, CacheTiny, DispatcherSingleton, RollingDeploy).
  Compose project `ewsb-temporal`: a **self-hosted** cluster, not the dev server (which has one shard and SQLite):
  `postgres:18-alpine` on 5448 (databases `shop` for the app, `temporal`/`temporal_visibility` for the server),
  a one-off `temporalio/admin-tools:1.32.3` job running `temporal/setup-schema.sh`, `temporalio/server:1.32.3`
  on 7243 with `NUM_HISTORY_SHARDS=16`, and `temporalio/ui:2.60.0` on 8243. Testcontainers starts the same three
  images on one network (schema job via `OneShotStartupCheckStrategy`). The app registers the `default` namespace
  (`NamespaceSetup`); a self-hosted cluster has none. Plain `temporal-sdk` 1.42.0 wired by hand; every strategy is
  its own task queue (`WorkerSpec`, one `Workers` factory; `restart()` is a deploy). Contracts read the history,
  `DescribeWorkflowExecution`, `DescribeTaskQueue` backlog, SDK Tally counters (`SdkCounters`, episode 8: the
  server records sticky tasks whatever the worker's cache holds) and Temporal's own tables via `TemporalStore`
  (a JdbcClient, not a DataSource bean: `executions.shard_id`, `history_node`, `timer_info_maps`). Test-only seams
  are in `TestHooks` (`HoldStep`, `StallFirstCharge`). Strategies: workflow → wall-clock/workflow-clock →
  charge-naive/idempotent → hold-in-activity/durable-timer → poll-carrier/signal → signal-address/update-address
  (`@WorkflowInit` sets state before handlers run) → sequential/parallel (+ `transcode` queue) →
  cache-tiny/cache-default (own WorkerFactory and stubs each) → dispatcher-singleton/ride-per-workflow
  → rolling-deploy/pinned-deploy (Worker Deployments; each test opens its own `Release`: task queue + deployment,
  one WorkerFactory per release; `Deployments` wraps the raw gRPC; dynamic config drops drainage refresh to 5 s).
  k6 results are in its README (`load-tests/temporal/measure.sh`).
- **`key-technologies/timescaledb`** (episodes 1–9, the time-series databases lesson): build green. `knownBroken` fails in
  exactly ten classes (RowstoreChunks, SegmentByRequest, NoBloom, RawScan, AvgOfAvgs, MaterializedOnly, DeleteRows,
  OversizedChunks, RefreshAll, SingleTier). Compose project `ewsb-timescaledb`: `timescale/timescaledb:2.32.2-pg18`
  (Community Edition, not `-oss`: columnstore and continuous aggregates need it; telemetry off) on 5449, labelled as a
  Postgres service connection. JdbcClient + Flyway, no JPA. Data comes from SQL generator functions (`V1__fleet.sql`:
  `fleet_usage`, `fleet_reports`, `fleet_request_id`); tests load fixed days from `Fleet.START` (2026-01-08 UTC) and
  recompute every expected answer from the same functions (`support/Truth`). Contracts read `EXPLAIN ANALYZE` scans per
  chunk and per compressed chunk (`<chunk>_compressed`, one row per batch), `hypertable_size`,
  `_timescaledb_catalog.compression_chunk_size` and WAL positions. 2.32 adds a columnstore policy to every new
  hypertable with the columnstore on: the migrations remove it, and tests run with `ewsb.policies.enabled=false`
  (calling `convert_to_columnstore`, `refresh_continuous_aggregate`, `drop_chunks` with fixed times); `bootRun`
  registers the capstone's real policies, and a replay holds them (`Jobs.held`). The test container runs with
  autovacuum off: episode 7 counts the server's WAL. Strategies: plain-table/hypertable → rowstore/columnstore →
  segment-by-request/segment-by-host → no-bloom/bloom → raw-scan/avg-of-avgs/rollup (caggs) →
  materialized-only/real-time → delete-rows/oversized-chunks/drop-chunks → refresh-all/refresh-recent (a refresh over
  dropped raw data deletes rollups) → single-tier/tiered (capstone: a month replayed day by day). k6 results in its
  README (`load-tests/timescaledb/measure.sh`).
- **`key-technologies/change-data-capture`** (episodes 1–8): build green. `knownBroken` fails in exactly eight classes
  (DualWrite, PollUpdatedAt, BatchCopy, CopyThenStream, RowTrigger, RowDedup, CdcInvalidate, CdcTimer). Compose project
  `ewsb-change-data-capture`: Postgres `shop` (`wal_level=logical`) on 5450, a second Postgres `target` (databases
  `warehouse`, `shop_v2`) on 5451, `apache/kafka:4.4.0` on 9096 (listener `kafka:9092` inside), Kafka Connect
  `quay.io/debezium/connect:3.7.1.Final` on 8083, Elasticsearch 9.5.6 on 9201, Redis 8.12.1 on 6383. Debezium runs in
  Connect, not in the app (no Debezium jars, no Kafka pin); `ShopConnector` PUTs connector `shop` (slot `shop`, one topic
  per table, JSON without schemas, `poll.interval.ms=50`) at startup and waits for the slot to be active. `Target` holds
  the second server's pools (not DataSource beans) and runs its Flyway (`db/warehouse`, `db/shop_v2`). Every consumer
  always runs (own group); tests use fresh rows, never truncate. Test barrier `Pipeline.awaitApplied`: after the writes, commit a `cdc_markers` row
  → Connect's saved offset reaches its WAL position → group lag 0. Strategies: dual-write/poll-updated-at/cdc (ES external version =
  row version, rebuild by incremental snapshot via `public.debezium_signal`) → batch-copy/cdc-history (cost from
  `pg_stat_user_tables`) → copy-then-stream/stream-first (Debezium source + JDBC sink per run, torn down after) →
  row-trigger/row-dedup/outbox → cdc-invalidate/write-invalidate/ttl → cdc-timer/durable-job. Test-only seams are
  implemented by `Faults`. k6 results in its README (`load-tests/change-data-capture/measure.sh`).
- **`key-technologies/vector-databases`** (episodes 1–10 + 9b): build green. `knownBroken` fails in exactly twelve classes
  (Keyword, Exact, SimilarityDesc, L2Distance, IvfEarly, HnswOnly, SemanticOnly, IvfInPlace, InPlace, BinaryOnly,
  ThresholdInWhere, QdrantUnindexedFilter). Compose project `ewsb-vector-databases`: `pgvector/pgvector:1.0.0-pg18`
  on 5452 (`maintenance_work_mem=512MB`, `shm_size: 1g` for parallel HNSW builds) and `qdrant/qdrant:v1.20.3` on
  6333 (REST/UI) and 6334 (gRPC), hardware reporting on. JdbcClient + Flyway, vectors as `?::vector` text, no pgvector
  JDBC jar; Qdrant via `io.qdrant:client` 1.20.0, no service connection (`ewsb.qdrant.*`, a `DynamicPropertyRegistrar`
  in tests). Embeddings in-process with LangChain4j's ONNX jars only (all-MiniLM-L6-v2; bge-small-en-v1.5 for episode 8;
  both 384 dims). Two datasets: `catalog` (4,800 generated items, embedded at startup by `CatalogData`) and `points`
  (100,000 seeded synthetic unit vectors in 100 clusters of low intrinsic dimension, `V1__points.sql`; `points_flat`
  has no vector index). HNSW is built with `ef_construction = 128`: the default 64 stranded ~5% of queries on this
  data. Contracts read EXPLAIN buffers/index names, `pg_relation_size`, recall@10 against Postgres's exact answer,
  and Qdrant's `indexed_vectors_count` and per-query `payload_io_read`. `Recall.exact` gives the truth query its own
  SQL text and `plan_cache_mode = force_custom_plan` (a cached generic plan once answered "exact" through HNSW;
  `RecallTest`). Strategies: keyword/semantic → exact/hnsw → similarity-desc/l2-distance/distance-asc →
  ivf-early/ivf → hnsw-only/filter-index → semantic/hybrid-rrf → ivf-in-place/hot-cold → in-place/versioned →
  binary-only/binary-rerank → threshold-in-where/materialized-cte (9b) → qdrant-unindexed-filter/qdrant-payload-index.
  k6 results are in its README (`load-tests/vector-databases/measure.sh`).
- **`key-technologies/api-gateway`** (episodes 1–10 + 9b): build green. `knownBroken` fails in exactly twelve classes
  (CatchAllFirst, PassThrough, ForwardIdentityHeader, LeftmostXff, LocalBucket, IpKey, RetryEverything, StaticList,
  CacheRoute, LocalCache, SharedCacheRefill, SharedCacheStampede; `shared-cache` passes episode 9's contract and fails
  9b's and 10's). Compose project `ewsb-api-gateway`: `redis:8.12.1-alpine` on 6384 (shared token buckets and shared response cache) and
  `nginx:1.30.9-alpine` on 8090 (`nginx/nginx.conf`, round robin over gateways on host 8080/8081). Spring Cloud
  Gateway Server Web MVC from Spring Cloud 2026.0.0 (`libs.spring.cloud.bom`, built against Boot 4.2.0); routes are
  Java `RouterFunction`s, one `GatewayStrategy` bean per `?strategy=`, nested under `param("strategy", name)` by
  `StrategyRoutes`, which also reports the route id in `X-Gateway-Route` (filters build rejections with
  `GatewayServerResponse`: a plain `ServerResponse`'s headers are read-only). Behind it run stand-in services
  (`Backend`: JDK HTTP servers that record every request; contracts assert on what each received), on free ports
  in tests (`ewsb.backends.free-ports`) and 18101–18113 under bootRun; `GET /backends` shows counts. Strategies:
  catch-all-first/specific-first → pass-through/validate-at-edge → forward-identity-header/jwt (in-process RSA
  `IdentityProvider`, Nimbus decoder, no Spring Security chain) → leftmost-xff/trusted-hops (episode 4's `Edge`:
  nginx and a workstation container on a Docker network with a random `10.77.x.0/24`, office = its upper /25;
  `X-Forwarded-For` is read only from `ewsb.admin.proxy-networks`, loopback by default, proven by unit test `ClientIpTest`) →
  local-bucket/ip-key/redis-per-client (Bucket4j; `GatewayFleet` starts two more gateway contexts behind one nginx)
  → retry-everything/retry-idempotent (`UpstreamErrors` maps timeouts to 504, unreachable to 502; the retry filter
  does not retry read timeouts; `cacheBody` needs `adaptCachedBody`) → static-list/health-checked (Spring Cloud
  LoadBalancer, one `@LoadBalancerClient` per strategy) → cache-route/cache-public (`localResponseCache`; its key
  ignores `X-Api-Key`) → local-cache/shared-cache (`ResponseCaching`, this module's filter: Caffeine or Redis store,
  evicts on `PUT`, reports `X-Cache`; captures the proxied body via `CLIENT_RESPONSE_INPUT_STREAM_ATTR`) →
  shared-cache/generation-fill (9b: `gen:<key>` counters, never expiring, bumped on write; a Lua set-if-generation;
  the catalog's `holdReads()` holds a reply already computed) →
  shared-cache/coalesced (per-gateway in-flight futures; the catalog stand-in's `holdReads()` knob, test settle
  wait stays under the 2 s read timeout). k6 results in its README (`load-tests/api-gateway/measure.sh` starts a second gateway on 8081).
- **`core-concepts/api-design`** (episodes 1–10): build green. `knownBroken` fails in exactly twelve classes
  (UnboundedPagination, OffsetPagination, RestFixedFetch, GraphqlNaiveNPlusOne, RestJsonInternal, NoKeyRetry, AdHocErrors,
  InPlaceChange, AuthenticatedOnly, RoleOnly, PerIpLimit, MemorySession). Compose project `ewsb-api-design`:
  `postgres:18.7-alpine` on 5453 (`pg_stat_statements` preloaded) and `quay.io/keycloak/keycloak:26.8.2` on 8180 (`start-dev`,
  realm `ewsb` imported from `keycloak/realm-ewsb.json`, `sslRequired: none` because Docker's port forwarding looks external,
  `KC_HOSTNAME` pinned so the issuer matches `issuer-uri`); gRPC server on 9190. JdbcClient + Flyway. Spring Security resource
  server, deny by default (`PublicEndpoints`); `KeycloakRoles` maps `realm_access.roles`; API keys (SHA-256 in `api_keys`) via
  `X-Api-Key`. Boot's gRPC security auto-configs are excluded (they would demand a user JWT); `ServiceKey` checks a service
  key. Spring Boot 4.2's own gRPC starters; the protobuf plugin pins protoc/codegen to Boot's protobuf/grpc versions
  (catalog `boot-protobuf`, `boot-grpc`) and is marked not configuration-cache compatible. Strategies: `?strategy=` per
  endpoint; cross-cutting episodes use `?errors=`, `?access=`, `?limiter=` and `?session=` at login. `?access=`/`?limiter=`
  are honoured only with the demo knob `ewsb.demo.client-selects-policies=true` (application.yaml; absent `?limiter=` then
  means no limit); without it the app always uses role-and-owner and per-caller.
  unbounded/offset/cursor → rest-fixed/rest-expand/graphql (client-side `CardFetch` + `Wire`) → graphql-naive/batched
  (`pg_stat_statements` via test `Statements`) → rest-json/grpc (test `ByteProxy` counts socket bytes; `benchmark` task,
  tag `benchmark`, excluded from `test`) → no-key/idempotency-key (test `StallingObserver` holds a reply after commit) →
  ad-hoc/problem-details (`ApiErrors` + `SecurityErrors`) → in-place/versioned (Spring 7 `ApiVersionConfigurer`,
  `API-Version` header, Deprecation/Sunset) → authenticated-only/role-only/role-and-owner (+ `DenyByDefaultTest` sweep of
  every MVC route) → per-ip/per-caller (Bucket4j in memory) → memory/jdbc/jwt sessions (test `AppInstance`). k6 results in
  its README (`load-tests/api-design/measure.sh`).
- **`core-concepts/data-modeling`** (episodes 1–7 + 4b, 7b): build green. `knownBroken` fails in exactly ten classes
  (EmailKey, AppChecks, NoIndex, SellerIdIndex, CopiedName, LivePrice, Embedded, ByTime, SqlShaped, SellerPartition).
  Compose project `ewsb-data-modeling`: `postgres:18.7-alpine` on 5454 (database `marketplace`) and `cassandra:5.0.9`
  on 9042 (512 MB heap; episodes 7/7b). JdbcClient + Flyway, no JPA; each option
  has its own Postgres schema named after it (`email_key`, `surrogate_key`, `app_checks`, `db_constraints`, ...).
  `db/Cost` measures rows written (`pg_stat_xact_user_tables`, read at the start of the transaction and subtracted:
  the view keeps unflushed counts of the connection's earlier transactions) and WAL bytes across the commit; `db/Explain`
  reads plans. WAL is server-wide, so exact only when nothing else writes. Races go through `race/WriteGate` (no-op in
  the app; test `HeldGate` holds writes). Test Postgres runs `autovacuum=off`, `checkpoint_timeout=1h`,
  `max_wal_size=10GB` (episode 5 counts WAL). Strategies: email-key/surrogate-key →
  app-checks/db-constraints (+ `ForeignKeyCostTest`: one PK lookup per FK per row) → no-index/seller-id/seller-id-created-at
  → copied-name/normalized → live-price/snapshot-price (4b) → embedded (JSONB array)/referenced → by-time/by-seller over
  four shard databases on one server (`Shards`, `db/shard`, created at startup; reads go through `Shards.reader`, which
  counts them, and the contract counts shards read). Episode 6 has no endpoint. Endpoints: `web/ApiErrors` (404 `NotFound`,
  409 duplicate), `web/Params` (page 1–100, seeds ≤ 10,000), `spring.web.error.include-message: always`. No k6:
  every lesson here is a count. Episodes 7/7b (package `widecolumn`): plain driver via `spring-boot-starter-cassandra`
  (Boot 4.2: Apache driver 4.19.4 + `CqlSession`, no Spring Data); one keyspace per option, created by `CassandraSchema`
  from `cql/schema.cql` (an ApplicationRunner; it logs "Cassandra schema ready"). `Cql.traced` turns on query tracing;
  test `Trace` reads `system_traces` (waits until events settle) and counts single-partition queries, seq scans and
  "Read N live rows". Strategies: sql-shaped/table-per-query → seller-partition/seller-month (`seller_months` set per seller, written in
  the same logged batch; the page reads it, then only months that have rows). Tests start Postgres and
  Cassandra in parallel (`spring.testcontainers.beans.startup=parallel`); Cassandra takes about 50 s. Boot skips
  `docker compose up` when any service of the project is already running, so an old Postgres-only project needs
  `up -d` once to gain Cassandra.
- **`core-concepts/consistent-hashing`** (episodes 1–5): build green. `knownBroken` fails in exactly eight classes
  (ModuloMovement, RingBalance, RingVnodesExactBalance, PlainHotReads, PlainHotWrites, HotReplicasWrites, HotSaltedReads,
  NextPointsReplication). Compose project `ewsb-consistent-hashing`: six standalone `redis:8.12.1-alpine` nodes
  (no persistence) on 6391–6396, named `node-1`..`node-6` by order in `ewsb.nodes`; Testcontainers starts the same six
  in parallel (`CacheNodeContainers`, a `Startable`). Plain Lettuce, one client per node (`CacheNodes`; sync timeout
  from `ewsb.command-timeout`, `REJECT_COMMANDS` when disconnected); the app is the router, no Redis Cluster.
  `Placement` beans (`modulo`, `ring` = 1 point, `ring-vnodes` = 128 points, `slots` = 16,384-entry table with Redis's
  CRC16 via Lettuce `SlotHash`) return a `Layout`; hashes are the first 8 bytes of MD5 (`Hashes`). Contracts count what
  each node reports: `keyspace_misses` after a cache-aside `MGET` read of every key (keys that changed owner), `DBSIZE`,
  `INFO commandstats`; each prints its numbers (`Report.line`). Episode 4 (`Counters`: `plain`, `hot-replicas`,
  `hot-salted`; hot keys from `ewsb.hot.keys`) bounds commands per node against client requests, so read/write
  amplification fails. Episode 5 (`Replication`: `next-points`, `distinct-nodes`) `docker pause`s node-3, then points the
  name `node-3` at node-6's server and repairs with `DUMP`/`RESTORE`. `simulate` task (tag `simulation`, no Docker):
  200,000-key sweep tables in its README, with predictions (N/(N+1), 1/(N+1), √((N−1)/(N·v+1)), (v−1)/(N·v−1)). No k6:
  every lesson is a count.
- **`key-technologies/dynamodb`** (episodes 1–8): build green. `knownBroken` fails in exactly eight classes
  (TimestampKey, ScanFilter, SortInApp, EmbeddedReviews, ReadThenPut, TwoWrites, SingleCounter, DualWrite). Compose
  project `ewsb-dynamodb`: `amazon/dynamodb-local:3.3.2` (`-inMemory -sharedDb -disableTelemetry`) on 8000. Low-level
  AWS SDK v2 `DynamoDbClient` (catalog `aws-sdk` 2.60.4, shared with blob-storage; Apache 5 HTTP client, pool 256), no
  Enhanced Client or Spring Cloud AWS. No service connection: `ewsb.dynamodb.*`, a `DynamicPropertyRegistrar` in tests.
  Tables are `CreateTableRequest` beans created by `support/Tables` (a `SmartInitializingSingleton`, so before the
  episode 8 projector starts). Tests share one context and one DynamoDB and never empty tables: each uses fresh
  partition keys. Contracts read `ConsumedCapacity` (`TOTAL`/`INDEXES`), `Count`/`ScannedCount`, conditional failures,
  `CancellationReasons`, stream stats; test-only seams are `TestClock` (`@Primary InstantSource`) and `Faults`
  (`BookingHook`, `ChatLogHook`, `ProjectorHook`). Strategies: timestamp-key/uuidv7-key → scan-filter/gsi-query →
  sort-in-app/lsi → embedded-reviews/separate-reviews → read-then-put/conditional → two-writes/transact →
  single-counter/sharded-counter (`ewsb.views.shards`, 10; contract sums WCU per partition key against 1,000/s:
  Local doesn't throttle) → dual-write/stream (`StreamProjector`: raw Streams API, checkpoints in
  `stream-checkpoints`; idempotent apply by a marker item per message in `chat-summaries-applied`, written in one
  transaction with the count; last message moves forward only by UUIDv7 id). `timestamp-key` has its own table
  (`messages-timestamp-key`): its ids don't sort with UUIDv7s. Opening an event is conditional (409 if open); unknown
  events/businesses are 404 (`support/NotFound`; ALL_OLD on a failed seat condition tells "no event"). The lesson's consistency episode is folded into
  1, 2, 3 and 6 (Local can't serve a stale read). Local quirks found: stream sequence numbers are global across
  tables, and an iterator taken on an empty shard goes stale (`TrimmedDataAccessException`) once other tables'
  writes move them on; a transaction reports one item's doubled cost per table (2.0 WCU for 1, 2 or 4 small puts
  in one table, 2.0 per table across tables), not 2 per item. k6 results in its README
  (`load-tests/dynamodb/measure.sh`).
- **`key-technologies/cassandra`** (episodes 1–9 + 8b): build green. `knownBroken` fails in exactly ten classes
  (TimestampKey, AllowFiltering, SimpleStrategyProfiles, One, ReadOne, ReadThenWrite, DeleteAndScan, EventPartition,
  UnloggedBatchLoader, ChannelPartition). Compose project `ewsb-cassandra`: three real `cassandra:5.0.9` nodes, all
  seeds, CQL on 9043–9045 (each node's own `native_transport_port`, `broadcast_rpc_address` 127.0.0.1, so the host
  driver reaches all three from `system.peers_v2`), racks r1/r1/r2 (GossipingPropertyFileSnitch), 16 **given**
  tokens each (`initial_token`, interleaved: seeds starting together sometimes chose clashing tokens and the ring never
  converged), `dynamic_snitch=false`, `max_hint_window=20s` (via `-Dcassandra.settings.*` +
  `allow_system_properties`). Services carry `org.springframework.boot.ignore`; `spring.cassandra.contact-points` lists
  them. Tests: `CassandraCluster` (same three containers on a network; `outage(...)` in try-with-resources
  pauses and restores, probing the driver until each node answers; `nodetool`, `exec`) and `PortMapTranslator` (a driver `AddressTranslator`, test only). Plain `CqlSession`
  (driver 4.19.4), **protocol V4** pinned in `DriverConfig` (under V5 Cassandra adds a 2-byte contention count to CAS write
  timeouts that native-protocol 1.5.2 doesn't read, so the next frame is misread: "Unexpected error on channel"). Contracts read traces (`support/Trace`: complete once every replica sent a
  read has logged it; per-replica counts because of speculative retry), the token map, `ExecutionInfo`, `nodetool tablestats` and the `hints` directory
  (`pending_hints` doesn't list the open file). `system_traces` raised to RF 3 in `cql/schema.cql`. Strategies:
  timestamp/timeuuid-key → allow-filtering/sai/by-author → simple-strategy/network-topology → one/quorum →
  read-one/read-quorum (+ `HintedHandoffTest`; `accounts.display_names` has `speculative_retry = 'NONE'`) →
  read-then-write/lwt (CAS timeout = unknown outcome, settled by a SERIAL read) → delete-and-scan/cursor (cursor reads
  only ids older than `ewsb.jobs.settle`, 5 s, so a late insert isn't skipped) → event-partition/section-summary → unlogged-batch/token-aware (8b) →
  channel-partition/channel-bucket (Snowflake ids, 10-day buckets). k6 results in its README (`load-tests/cassandra/measure.sh`).
- **`ml-system-design/feature-engineering`** (episodes 1–10): module build green (Java + Python). `knownBroken` fails in
  exactly three Java classes (DailyBatch, Duplicated, Unguarded) and eight Python tests (test_ep02_scalars.test_raw,
  test_ep02_scalars.test_log_standardized, test_ep03_rates.test_raw_rate, test_ep04_sparse_ids.test_vocab,
  test_ep05_leakage.test_all_time, test_ep07_cold_start.test_mean_impute, test_ep09_feedback.test_reviewed_only,
  test_ep10_adversarial.test_content_only). First ML module: it added the `ewsb.python-ml` convention plugin
  (`pythonSync`, cacheable `train` -> `build/ml/{main,test}` onto the classpath under `ml/`, `pythonTest` in `check`,
  `pythonKnownBroken` finalizes `knownBroken`; uv's absolute path is resolved from the build's PATH, `__pycache__`
  excluded from inputs), `astral-sh/setup-uv` in CI, and the Python half of `check-known-broken.py` (pytest JUnit XML,
  module-level functions only). Compose project `ewsb-ml-feature-engineering`: `redis:8.12.1-alpine` on 6385 (online
  store). World: "will this post be taken down?", decision 1 h after upload; synthetic, numpy only (`data.py`, seed 7
  in tests). `features.yaml` (module root) is the shared spec: Python `features.inputs_as_of`/`columns`, Java
  `OnlineStore.read` (ZCOUNT windows, Lua decayed counter) + `Vectorizer`; `train` copies it next to `model.onnx`
  (logistic regression, skl2onnx, `zipmap` off) and `feature_params.json`, and exports `golden.json` (200 parity
  cases, some with events on the window edges) and `traffic.json` + `traffic-sweep.json` (episode 8, run on the
  served model's world and five others). Java strategies: `?source=`
  streaming/daily-batch (ep 1), `?features=` shared-spec/duplicated (ep 6), `?guard=` unguarded/guarded (ep 8, PSI
  over the last 300 values of `content_score`; tripped input served as missing, which the model learned via
  `train_dropout`). Python episodes are modules with `OPTIONS` (`encodings`, `rates`, `hashing`, `leakage`,
  `coldstart`, `feedback`, `adversarial`); each has a passing "the pitfall is real" gap test. Thresholds come from
  `evaluate.py` over seeds 0–4 and 7 (README). Python 3.14.5, numpy 2.5.5, scikit-learn 1.10.0, skl2onnx 1.21.0
  (works with 1.10; it warns about an experimental import), onnxruntime 1.32.0 (Python and Java). Device membership
  in the online store is a sorted set scored by registration time (read as of T); followers and creator decisions are
  current values (README "Known limits").
- **`ml-system-design/harmful-content`** (episodes 1–13 + 11b; Hello Interview's harmful-content breakdown, the first
  problem breakdown): module build green (Java + Python). `knownBroken` fails in exactly five Java classes (OnCreate,
  PerScore, HeavyOnly, LightOnly, NoCache) and eleven Python tests (test_ep01_objective.test_accuracy,
  test_ep01_objective.test_max_removals, test_ep02_imbalance.test_balanced_threshold, test_ep03_weak_labels.test_gold_only,
  test_ep03_weak_labels.test_reports_as_labels, test_ep04_policies.test_softmax, test_ep05_modalities.test_unimodal_max,
  test_ep06_creators.test_id_embedding, test_ep06_creators.test_transductive, test_ep13_online_eval.test_uniform,
  test_ep13_online_eval.test_flagged_only). Episodes 7 (view-weighted loss), 8 (final vs trigger snapshots) and 12
  (positive suppression) are measured findings with no ❌/fix pair: 7's effect is absent here, 8's reverses (final
  snapshots win), 12's is real (a passing test checks the gap) but its fix, a holdout, isn't buildable at this scale
  (README "The three measured findings"). Compose project `ewsb-ml-harmful-content`: `redis:8.12.1-alpine` on 6389.
  World: 4 weeks, 25,000 posts/day, 1.5% harmful, 4 policies (scam only in text+image together), brigaded benign posts,
  30 creator communities, behaviour on a 15-point age grid (`data.AGE_SECONDS`), 15% reposts. Heavy model: a numpy
  late-fusion MLP (`mlp.py`; text/image towers = encoder.onnx, head.onnx with harm, policies, report/hide-rate heads),
  exported by hand with `onnx.helper`; light model: Ridge distilled from the heavy harm logit (skl2onnx). Scores are
  harm logits; thresholds aim at 97.5% precision on the calibration week (`per_score` at upload, `sequence` on each
  post's highest re-score, light filter keeping 99% of heavy removals). `features.yaml` holds the head's columns and the
  trigger rule (upload, report doublings, 1-2-5 view milestones). Java `Moderation` + Redis `OnlineStore` (Lua: atomic post creation; activity
  updates that stop once removed, written with the score they make due only if the counters are unchanged since read;
  `due`/`done` generations, so a failed score is completed by the next request about the post); options per request (`?trigger=`, `?threshold=`, `?scoring=`, `?embeddings=`). Java
  contracts replay a weighted sample of the test week (`replay.json`, 6,275 posts) through `Moderation` and also assert
  that Java removed exactly what Python's replay of the same options removed (Python scores through ONNX for that).
  Thresholds from `evaluate.py` over seeds 0–4 and 7 (README). No k6: every lesson is a count or a replay.
- **`system-designs/webhooks`** (episodes 1–10 + 9b): build green. `knownBroken` fails in exactly eleven classes
  (DualWritePublish, SyncLookup, InlinePipeline, ImmediateRetry, UnjitteredBackoff, NoBreaker, NoDedupe, ArrivalOrder,
  BodyHmac, ImmediateRotation, RegistrationCheck), all in `system-tests`. First design module: it added
  `ewsb.java-conventions` + `ewsb.java-library` and the `System designs` block in settings. Source: System Design
  Handbook's webhook guide, checked against Standard Webhooks 1.0, Stripe, GitHub, Shopify and AWS (README table).
  Compose project `ewsb-webhooks`: `postgres:18.7-alpine` on 5455 (`postgres/init.sql`: a user and a database per
  service, `CONNECT` revoked from PUBLIC), `apache/kafka:4.4.0` on 9097 (INTERNAL `kafka:9092`), `jaegertracing/jaeger:2.23.0`
  (UI 16686, OTLP 4318); `--profile app` adds gateway 8400 (published), orders-service 8401, subscription-service
  8402, delivery-service 8403 (`cpus: 1.0`, `DELIVERY_*` options passed through), receiver 8404 (the customer
  stand-in, published), images from `./gradlew -p system-designs/webhooks bootBuildImage`. Measured 1.5 GiB in use
  (1.9 GiB after the load sweeps; 3.7 GB of limits). Sweep results in its README (`measure.py` starts each run once the
  `delivery-service` group's lag is 0, then sends a warm-up event). Services: orders (outbox → `orders.events`, key order id, version per order), subscriptions
  (handshake, `whsec_` secrets, rotation, outbox → compacted `webhook.subscriptions`, `/internal` lookups; both
  relays run one at a time under `pg_try_advisory_xact_lock`: compaction keeps a key's last record by offset),
  delivery (dispatcher + workers merged: replica upsert by version, `events`, `deliveries` claimed by one poller per
  instance with a per-endpoint cap and leases; a `claim` counter that a replay never resets decides who may record an
  outcome or touch endpoint health, `LateWorkerTest`), breaker in `endpoint_health`, Standard Webhooks signer, HttpClient 5
  with a guarded `DnsResolver`, no redirects), receiver (rules per hook: fail/hold, verifier, dedupe and version check
  in one transaction). Options are per-service properties (`orders.publish`, `delivery.subscriptions|pipeline|retry|
  breaker|signing|egress`, `receiver.dedupe|apply`, `subscriptions.rotation|egress`; `egress` is an enum
  defaulting to `CONNECT_TIME`, so a misspelt value can't turn the SSRF guard off). `SystemUnderTest` gives each
  test class fresh databases (`<service>_s<n>`) and topics (`.s<n>`) on shared containers; seams are beans:
  `CommitHook`, `AttemptHook`, and for episode 10 `TestInternet` (a `DnsResolver` + `DetachedSocketFactory`: names
  resolve to the addresses they'd have, each routed to a local stand-in; HttpClient 5.6 needs a
  `PoolingHttpClientConnectionManagerBuilder` subclass for the socket factory). k6 + sweeps in
  `load-tests/webhooks/measure.sh` (`measure.py`). One unexplained run: `NoDedupeTest` once got a 404 from
  `createOrder`; `Api` errors now print the request and response headers.
- **`system-designs/news-aggregator`** (episodes 1–8 + 7b; Hello Interview's Google News breakdown, bonus deep dives
  6–7 left out by choice): build green. `knownBroken` fails in exactly twelve classes (Offset, TimestampCursor, NoCache,
  TtlCache, FixedSlow, FixedFast, PushOnly, PerDiscovery, InlineThumbnails, DbBlob, ByArticleKey, PrimaryReads), all in
  `system-tests`. Compose project `ewsb-news-aggregator`: `postgres:18.7-alpine` on 5456 (databases ingestion, media,
  feed), `apache/kafka:4.4.0` on 9098, `redis:8.12.1-alpine` primary 6386 + replicas 6387/6388, `rustfs/rustfs:1.0.7`
  on 9010, edge `nginx:1.30.9-alpine` on 8510 (the CDN: `edge/default.conf.template`, `X-Cache-Status`), Jaeger UI 16687
  / OTLP 4319; `--profile app` adds gateway 8500 (published), ingestion-service 8501, feed-service 8502 (`cpus: 1.0`),
  media-service 8503, and `publishers` 8504 (the outside world: RSS with ETag/Last-Modified, JPEGs with a hold knob, a
  W3C WebSub hub; published, demo publishers register themselves). Services: ingestion (publishers, lease-claimed poll
  loop, tiered conditional polling, WebSub subscriber with lease renewal, canonical identity, outbox → compacted
  `news.articles`), media (thumbnails in 3 sizes to RustFS behind the edge, outbox → `news.thumbnails`), feed (read
  model + per-region Redis sorted sets, all scores 0, members `<ms>|<uuid>` read with `ZRANGE … BYLEX REV` = the
  `(published_at, id)` keyset; Lua upsert guarded by the read model's `rev`, trimmed to 1,000; deeper pages from
  Postgres; Lettuce static `MasterReplica` with `ANY_REPLICA`). Options: `feed.pagination|cache|redis.reads` (`primary` ❌ | `replicas` | `near-cache`, a 1 s per-instance page
  cache on the replicas),
  `ingestion.polling.option|push.option|identity|thumbnails.option`, `media.store`. Egress: feed, hub and image URLs
  come from publishers, so http(s) only, no private addresses unless `*.egress.allowed-hosts`, no redirects, size
  caps. `SystemUnderTest` reserves every port up front (the hub's callback is the gateway, which starts last), binds
  every service to 127.0.0.1 (another process once answered on a wildcard-bound port with "503 Proxy key is
  incorrect"; maybe webhooks' unexplained 404) and restarts the system on a bind failure; outside the gateway it sets
  `spring.cloud.gateway.server.webmvc.form-filter.enabled=false` (on the shared classpath the gateway's FormFilter
  emptied the hub's form parameters). Episodes 4–5 share a `TestClock` between the stand-in and ingestion and drive
  `Poller.pollDue()`; episode 8 starts a second feed instance, reads `INFO commandstats` per node and `docker pause`s
  the primary. RestClient.Builder needs `spring-boot-starter-restclient` in Boot 4 (the shared test classpath hid its
  absence). Run the design with `./gradlew -p system-designs/news-aggregator build` (`:system-designs:news-aggregator:build`
  resolves to `buildEnvironment`). Measured 1.75 GiB in use with `--profile app` (4.5 GB of limits). Measurements
  in its README (`load-tests/news-aggregator/measure.sh`: `EXPLAIN` rows per page depth; a k6 read sweep counting
  Postgres transactions, read 11 s after each run since idle backends publish stats late, and Redis reads per node).
  On the laptop Postgres answers a warm region faster than the cached feed (feed-service on 1 CPU is the bottleneck),
  so the read results are counts: where the load lands, and the TTL stampede at a 5 s TTL.
- **`system-designs/payment-system`** (episodes 1–10; Hello Interview's Stripe-like breakdown, plus a ledger): build green.
  `knownBroken` fails in exactly ten classes (ApiKey, MerchantServer, HostedFields, CheckThenAct, InTransactionCall,
  AuditTable, TimeoutFails, InquiryOnly, InRequestNotify, BalanceTable), all in `system-tests`. Compose project `ewsb-payment-system`:
  `postgres:18.7-alpine` on 5457 (`wal_level=logical`; databases payments, vault, reconciliation, webhooks; role
  `payments_cdc` with REPLICATION for Debezium), `apache/kafka:4.4.0` on 9099, `quay.io/debezium/connect:3.7.1.Final`
  on 8084 (1 GiB: idle it used 743 MiB of a 768 MiB limit), `redis:8.12.1-alpine` on 6390 (gateway nonces), Jaeger UI 16688 / OTLP 4320; `--profile app` adds gateway
  8600 (published), payment-service 8601 (`cpus: 1.0`), card-vault 8602, reconciliation-service 8603, webhook-service
  8604, and the stand-ins network 8605 (card network: faults, inquiries, reversals, settlement files; published) and
  merchant 8606 (the shop: a real checkout page with card-vault's iframe; published). Services: gateway (signed
  requests, AWS-style HMAC + timestamp + nonce, or Stripe's bearer secret key; credentials from payment-service cached
  30 s), payment-service (the source's PaymentIntent and Transaction services merged; registers its own Debezium
  connector at startup and waits until Connect has saved a position: heartbeats, or a connector killed before its first
  change snapshots again; `heartbeat.action.query` updates the one-row `cdc_heartbeat` (V2, in the publication, in no
  topic), or a quiet payments database lets the slot hold the other databases' WAL (`QuietDatabaseTest`); topics `payments.public.*` keyed by PaymentIntent id via `message.key.columns`, created as
  NewTopics), card-vault (the PCI zone: tokens, AES-GCM card numbers, RSA-OAEP key for browser encryption, which needs
  `OAEPParameterSpec` with MGF1-SHA256 in Java; the only service connected to the network), reconciliation-service
  (append-only history from the stream, inquiries for `unknown` transactions, settlement-file matching, discrepancies,
  and episode 10's double-entry ledger: journals unique by (kind, transaction), a deferred constraint trigger refusing
  an unbalanced journal at commit, so every journal posts in one database transaction; `network_receivable` is the
  clearing account; `GET /v1/balance`),
  webhook-service (endpoints, stored deliveries with backoff, `Payments-Signature`). Options: `gateway.auth`,
  `merchant.checkout`, `payments.idempotency|network-call|audit|on-timeout|notifications`, `reconciliation.sources|ledger`,
  `webhooks.source` (set with `payments.notifications`: the stream consumer exists only with `stream`).
  `SystemUnderTest` gives each test class its own databases, slot, connector and topics (`payments.s<n>`), drops the
  connector and slot on close; `Infra` can kill Kafka Connect and start a new one (`ConnectorOutageTest`);
  `ConsumerGroups` rewinds a stopped group to replay the stream (episode 10). Seams:
  `Gate`/`Crash` (payment-service `ChargeHooks`), `WireTap` (gateway `ExchangeObserver`), `TestClock` (gateway). Static
  files are served from `classpath:card-vault/elements` and `classpath:merchant/` (never `static/`: shared classpath).
  Run with `./gradlew -p system-designs/payment-system build`. Measured 2.6 GiB in use with `--profile app` (5.3 GB of
  limits). Results in its README (`load-tests/payment-system/measure.sh`; in k6 a
  tagged submetric is exported only when a threshold names it): in-transaction charges cap at pool ÷ latency, `fail`
  double-charges about one order per lost answer, a 60 s Connect outage loses nothing. Jaeger 2.x's query API is
  `/api/v3` (no `/api/traces`).
- **`system-designs/digital-wallet`** (episodes 1–12 + 4b, 7b, 8b; SpaceComplexity's digital-wallet walkthrough, a free
  blog checked against the PostgreSQL docs, Stripe and Modern Treasury; capstone 12 = sharding by user): build green.
  `knownBroken` fails in exactly eighteen classes (TwoCommits, NoLock, RequestOrder, RepeatableRead, NoIdempotency,
  CheckFirst, InlineNotify, CreditOnAccept, PerAttemptKey, NaiveWebhooks, EventIdDedupe, NoReconcile, PayoutFirst,
  CompensateOnTimeout, LockedHotAccount, ReplicaReads, CrossShardTwoCommits, TwoPhaseCommit; all `*Test`, in
  `system-tests`). Compose project `ewsb-digital-wallet`: `postgres:18.7-alpine` on 5458 (databases wallet,
  wallet_shard_1..3, funding, notification; `max_prepared_transactions=64`), profile `replica` adds a hot standby on 5459
  (`postgres/replica-start.sh`: `pg_basebackup --checkpoint=fast`, then postgres with the primary's settings: a
  standby refuses lower `max_connections`/`max_prepared_transactions`), `apache/kafka:4.4.0` on 9100, Jaeger UI 16689 /
  OTLP 4321; `--profile app` adds gateway 8700 (published), wallet-service 8701 (`cpus: 1.0`), funding-service 8702,
  notification-service 8703 and the `payment-network` stand-in 8704 (published: faults). Services: wallet (the
  ledger: accounts, transactions with idempotency keys, append-only `ledger_entries` (its own user has UPDATE/DELETE
  revoked, so `pending_postings` has no FK to it: FK checks lock with FOR KEY SHARE), cached balances, outbox →
  `wallet.transactions`, `LedgerCheck` at `/internal/ledger/check`; system accounts `sys:funding`, `sys:in-transit`,
  `sys:paid-out`, `sys:due-to|from:<n>`), funding (top-ups, cash-out saga, signed webhooks, reconciler), notification
  (one row per transaction and account; declares the topic too, or its consumer auto-creates it with one partition).
  Options are `wallet.*` and `funding.*` properties (`WalletProperties`, `FundingProperties`). Every contract ends with
  `Books`: the ledger adds up and agrees with the network's totals. Races and crashes go through `Seams` (one object
  implementing `WalletHooks`, `FundingHooks`, `NotificationHooks`: gate, hold, crash by point name). Hikari
  `connection-init-sql: SET lock_timeout = '3s'` (gates time out at 1 s, under it). Measured 1.5 GiB in use with
  `--profile app` (4.0 GB of limits). Results in its README (`load-tests/digital-wallet/measure.sh`: hot-account,
  isolation and deadlock sweeps).
- **`system-designs/youtube`** (episodes 1–9 + 4b; Hello Interview's YouTube breakdown): build green. `knownBroken` fails
  in exactly thirteen classes (OriginalOnly, WholeRenditions, SingleBitrate, SingleJob, BytesHandoff, SinglePut,
  RandomWorkflowId, VideoIdReuse, NoCache, TtlCache, Origin, PerReport, LastArrival; all `*Test`, in `system-tests`).
  Episode 9 (resume where you left off) is in video-service: `video.progress.store` per-report/write-behind (Redis hash
  + dirty set; a flush moves marks to an in-flight set in Lua, writes each viewer at most once, sets the hash's TTL only
  once Postgres has it; compose Redis is `volatile-lru`), `video.progress.order` last-arrival/
  session-sequence (server-issued session from a Postgres sequence + the player's seq; Lua compare-and-set); viewer =
  `X-Viewer-Id` header. Claims checked against
  AWS (S3 events at least once, not "exactly once" as the source says; ListParts only to verify; multipart limits),
  Temporal (2 MB payload, workflow id unique among open runs only) and RFC 8216. Compose project `ewsb-youtube`:
  `postgres:18.7-alpine` on 5460 (database `videos`), `redis:8.12.1-alpine` on 6397, `rustfs/rustfs:1.0.7` on 9020
  (published under `--profile app`: presigned uploads), edge `nginx:1.30.9-alpine` on 8810 (the CDN: `secure_link`
  token in the path `/v/<token>/<expires>/<bucket>/<id>/...`, cache key = object path), `storage-events` relay
  (nginx, `storage-events/nginx.conf`: RustFS 1.0.7 puts its whole notification runtime in degraded mode if any
  webhook target is unreachable at its start, so its one target is this relay, up first; `queue_dir` replays events
  until a 2xx), `temporalio/temporal:1.10.1` dev server on 7253 / UI 8253 (SQLite in `/home/temporal`: the image's
  user can't write a new volume's root), Jaeger UI 16690 / OTLP 4322; `--profile app` adds gateway 8800 (published),
  video-service 8801, processing-service 8802 (`cpus: 2.0`). Services: video-service (metadata, presigned single PUT
  or multipart with part reports checked by ListParts and completed from its own record (claimed UPLOADING →
  COMPLETING first), abandoned-upload sweep (conditional on the row as read; failed aborts retried, `UploadHooks` seams),
  playback URLs, Redis cache-aside, demo page with vendored hls.js 1.7.5 under `classpath:/video-service/web/`),
  processing-service (bucket-event webhook → Temporal workflow `process-<videoId>`: probe, split at keyframes, one
  `Transcode` activity per chunk × rung, at most `max-pending-transcodes` (500) scheduled at once (Temporal refuses past
  2,000 pending per run), package HLS or MP4, publish to video-service from an activity, delete `work/`; Temporal
  tracing via `temporal-opentracing` + OTel's OpenTracing shim, so one trace per video). **ffmpeg** is a system
  dependency (`brew install ffmpeg`; CI installs it with apt; the system-tests' Gradle build passes the absolute
  paths): bytedeco's bundled binary needs libxcb/libpulse/libasound/libva that no Paketo run image has, so
  processing-service's image is a Dockerfile (eclipse-temurin JRE + Ubuntu's ffmpeg) built by compose from the boot
  jar, and its `bootBuildImage` is disabled. Options (validated at startup): `processing.output|pipeline|handoff|dedupe`,
  `video.upload.mode`, `video.cache.mode` (env `VIDEO_CACHE_MODE`: `VIDEO_CACHE` would bind to the group and be
  ignored), `video.playback.mode`. video-service's `/internal/**` needs `video.internal-token` (processing-service
  sends it; `GatewayRoutesTest` checks that no path spelling reaches it through the gateway). System tests: `SystemUnderTest` (bucket, database, task queue, Redis prefix per
  system), `StorageEvents` (a relay in the test JVM on a port fixed before RustFS starts; tests redeliver events
  from it), `Hooks` (counts every ffmpeg run across instances, holds one), `Player` (simulated-time player on the
  real published sizes), heartbeat timeout 10 s in tests (a held transcode doesn't heartbeat). Measured 0.96 GiB in
  use with `--profile app` (3.3 GB of limits). Results in its README (`load-tests/youtube/measure.sh`: the
  `measure` task's sweeps, k6 views and viewers).
- **`system-designs/top-k`** (episodes 1–11 + 8b; Hello Interview's YouTube Top K breakdown): build green. `knownBroken`
  fails in exactly twelve classes (OnDemandReads, CacheAsideReads, ExpiringSnapshot, PerViewWrites, KafkaCommitCrash,
  ArrivalTime, ViewerKeyShards, HourRowsQuery, TumblingRollingHour, MinuteSum, UndersizedSketch, IndependentSends; all
  `*Test`, in `system-tests`). Compose project `ewsb-top-k`: `timescale/timescaledb:2.32.2-pg18` on 5461
  (`postgres/init.sql`: TimescaleDB created in `template1`, user `counter` owning shard databases `counter_0..3`; the
  image is Postgres 18), `apache/kafka:4.4.0` on 9101 (auto topic creation off: topics are `NewTopic` beans, `views`
  declared by both its producer and its consumer), `redis:8.12.1-alpine` on 6398 with two ACL users (`topk` → `~topk:*`,
  `counter` → `~approx:*`, both `-@admin -@dangerous`, default off; `RedisOwnershipTest`), Jaeger UI 16691 / OTLP 4323;
  `--profile app` adds gateway 8900 (published), view-ingest 8901, counter-service 8902 (`cpus: 1.0`), topk-service
  8903. Services: view-ingest (views topic, key by `ingest.key`), counter-service (a plain `KafkaConsumer` on one
  thread, `Ingest` per-view/batched, offsets per partition in the shard's `offsets` table in the flush's transaction;
  Boot's DataSource/Flyway auto-config off, `ShardDatabases` makes a Hikari pool per shard (5 s connection timeout) and
  runs Flyway `db/counter` on each; `SnapshotPublisher` publishes every window's top 1,000 to compacted
  `topk.snapshots`; `/internal/top-k|explain|stats`), topk-service (Reads on-demand/ cache-aside/precomputed;
  `SnapshotListener` with a group per instance copies snapshots to Redis). Options are `counter.*` (`ingest`, `offsets`,
  `time`, `windows` hour-rows/rollups/continuous-aggregates, `rolling-hour` tumbling/minute-sum/running, `mode`
  exact/cms, `dedupe` none/request-key), `topk.reads`, `topk.on-stale`, `ingest.key`, `ingest.requests`
  (independent/transactional). Episode 11 (a review finding): view-ingest sends a request as one Kafka transaction (its
  own producer factory copied from Boot's `ProducerFactory`, not a bean; transactional-id prefix random per instance;
  its template is handed the app's `ObservationRegistry`, or records carry no trace) with headers `request-key`
  (`Idempotency-Key`, required: 400 without, + `:` + a SHA-256 fingerprint of the views as sent, so a key reused with
  other views is a new request) and `copy` (per attempt); counter-service reads `read_committed` and, in the flush's
  transaction, claims each key for the first copy it sees in `counted_requests` (V4, one row per request per shard,
  deleted after `counter.dedupe-window`), counting only that copy. Commit markers take offsets, so the consumer reports
  and commits its position once nothing is pending (`Stats.reached`), or the tests' `awaitApplied` never reaches the end
  offset. On lost partitions (`onPartitionsLost`) pending views are dropped and the rest rewound; records returned by
  the poll that lost them are discarded, and every rewind resets the buffer. The rolling hour
  slides and is read in one transaction holding the slide row (`RollingHour.read`). Sketch candidates are scored with
  the estimate negated (ties keep the lower id), buckets past retention are not written, every window's cells are
  8 bytes (`SketchMechanicsTest`: colliding big videos can overflow 4 bytes in any window; 1.6 MB a sketch at 0.01%).
  Shard pools have a 30 s `socketTimeout`; view-ingest uses one 2 s deadline
  (`ingest.send-timeout`) for sending and acknowledging, checked before each send: a send started just before it, then
  the commit or abort, can each block `max.block.ms` (1 s), so ≤ 4 s, under the gateway's 5 s read timeout; its
  producer factory closes a producer whose `initTransactions()` failed within 1 s (default 30 s). System
  tests turn tracing off (`management.tracing.export.enabled=false`), which also stops trace propagation;
  `RequestOnceTest` turns it on for view-ingest with sampling 0. A failed write or position lookup makes the consumer
  rewind to the stored positions and retry (`DatabaseOutageTest`). Connect timeouts are 2 s (above TCP's 1 s first
  SYN retransmission: at 500 ms a burst of 256 new connections overflowing topk-service's accept queue became failed
  reads), topk-service and the
  gateway run `server.tomcat.accept-count: 1024` (the gateway's at 100 dropped SYNs from k6 bursts too: a 1 s
  retransmission each, behind Docker Desktop's port forwarder), and the gateway's `UpstreamErrors` answers 502/504
  instead of 500 (`GatewayUpstreamTest`). view-ingest reads bodies with its own streaming parser (4 MiB
  `maxDocumentLength`, refused at the 10,001st view), and 503s carry no internal hosts or paths (`ErrorResponsesTest`).
  `V3__aggregate_indexes.sql` drops TimescaleDB's bucket-only index on each continuous aggregate: with statistics that
  miss the newest day (estimated at 1 row) it won the plan and read the whole day (`NewestDayStatisticsTest`). Episode
  9's `RunningSum` keeps `views_last_hour` = sum of `views_by_minute` over [slide − 60 min, slide); flushes and slides
  lock the `slide` row first. Episode 10: Redis CMS + capped sorted set per window bucket in one Lua script (`#!lua`)
  fenced by the partitions' offsets; bucket keys expire after their window; Redis sizes width 2/error, depth
  ⌈log₂(1/p)⌉, and 8.12 accepts negative `CMS.INCRBY` (the source says it can't). System tests: `SystemUnderTest`
  creates shard databases `counter_s<n>_<i>` from template1 and topics `.s<n>`; a `TestClock` goes to view-ingest,
  counter-service and topk-service; seams `HeldMisses` (cache misses) and `CrashAfterCommit` (flushes); truth computed
  by the test (`Truth`, `Windows`), rows written from `pg_stat_user_tables` incl. chunks (`PgStats`), rows read from
  `/internal/explain`. Measured 1.3 GiB in use with `--profile app` (3.6 GB of limits). Results in its README
  (`load-tests/top-k/measure.sh`: write and read k6 sweeps, EXPLAIN by data size, the sketch inside Redis).
- **`system-designs/strava`** (episodes 1–12 + 7b, 8b, 11b; Hello Interview's Strava breakdown): build green. `knownBroken`
  fails in exactly sixteen classes (EndpointStats, OffsetFeed, OnlineRecording, MemoryRecording, AppendSync, RowRoutes,
  DaySharding, DeleteFirstArchive, FullRoutePoll, LatestPlayback, LiveRouteSource, DirectPublish, QueryTotals,
  NightlyTotals, IncrementUpdates, ActivityScanWindow; all `*Test`, in `system-tests`). The source argues for one
  service; the split follows its live-sharing and leaderboard extensions. Compose project `ewsb-strava`:
  `postgres:18.7-alpine` on 5462 (`cpus: 1.0`; users `activity`: databases `activity_0..3`, `leaderboard`),
  `apache/kafka:4.4.0` on 9102, `redis:8.12.1-alpine` on 6399 (ACL users `live` → `live:*`, `leaderboard` → `board:*`, no
  persistence), `rustfs/rustfs:1.0.7` on 9030, Jaeger UI 16692 / OTLP 4324; `--profile app` adds gateway 8300 (published;
  demo page `/demo/`), activity-service 8301 (`cpus: 1.0`), live-service 8302, leaderboard-service 8303 and the `phone`
  stand-in 8304 (published: start, pause, stop, network, crash). `TRACE_SAMPLING` (default 1.0) sets every service's
  sampling: load runs use 0.01, or a request per GPS point fills Jaeger's memory. Services: activity (athlete in the path
  = the shard key, MD5 mod shards; UUIDv7 ids made on the phone; `upload_chunks` by position → one transaction on one
  shard for stats, route, state and outbox; `routes` partitioned by month, `RouteCodec`; a deleted activity stays as a
  row; `ArchiveJob`), live (Lua `live-add.lua`; the cursor counts arrivals, not positions; friendships from a compacted
  topic, newest offset per pair; nobody follows anybody until the copy is whole), leaderboard (`efforts` = its own copy; boards written before the transaction commits; `Rebuild` from `efforts`
  when `board:built` is missing, under an advisory lock that every event shares), phone (plain Java: `Recorder`,
  `Journal`, `Uploader`, `Protocol`, `Playback`). Options: `activity.stats|feed|routes|sharding|archive|route-source|
  publish`, `live.poll`, `leaderboard.read|apply|window`, `phone.recording|sync|upload-route|playback`
  (`recording=online` needs `sync=append`; `route-source=live` goes with `upload-route=false`). `SystemUnderTest` as in
  top-k; GPS and buttons carry simulated times; seams `LoseReplies` (phone `ReplyHook`), `CrashAtStep` (`ArchiveHook`),
  `TestClock`, an inline `LiveChannel`; `Redis` has a tests-only ACL user for INFO. Sweeps: the `measure` task
  (`SweepsTest`); k6 in `load-tests/strava/measure.sh`. `UploadSweep` forgets uploads without a new
  chunk for 30 days. **Gateway stall:** streaming a request body of 30 KB or more through Spring Cloud Gateway MVC on the
  JDK client hangs about 1 in 3,000 until the read timeout (a missed wake-up in `OutputStreamPublisher`,
  spring-framework#37905, open as of 7.1.1; bodies up to 8 KB never did). Gateways that take such bodies (strava, top-k,
  news-aggregator) have `httpclient5` on the classpath, which Boot then uses, and a `ProxyClient` that turns off its cookie
  store, retries, decompression and 5-connection limit, and checks a pooled connection before every reuse (else the first
  requests after a service restarts fail: strava's `GatewayRestartTest`); `ExchangeDeadline`
  bounds the write too (the read timeout doesn't: `StuckServiceTest`). Don't cure it with `bufferContent`: whole bodies ran a 128 MB
  gateway out of memory. The others take small JSON and keep the JDK client. Every time the server keeps is cut to the
  millisecond (`StateChange`, like `RouteCodec`): a finer start time once made each segment lose its first stretch.
  `X-Athlete-Id` is trusted, but an athlete may write only their own data (403). An activity is (athlete, id) in every table,
  archive key and event consumer, never the id alone (phones make ids, friends see them); a friendship needs both sides to
  accept. Measured 1.6 GiB in use with
  `--profile app` (4.2 GiB of limits).
- **`system-designs/news-feed`** (episodes 1–11 + 4b, 7b, 10b; Hello Interview's FB News Feed breakdown): build green.
  `knownBroken` fails in exactly fourteen classes (TimestampCursor, OnRead, InlinePublish, AfterSave, ListLayout, WholeJob,
  PushEverything, FlagOnFollow, NoBackfill, Everyone, NoCache, ShardedCache, DayExpiry, FailOnOutage; all `*Test`, in
  `system-tests`). Compose project `ewsb-news-feed`: `amazon/dynamodb-local:3.3.2` on 8010 **without `-sharedDb`** (each
  access key has its own tables: that is the ownership, and in tests a key per system is the isolation; `OwnershipTest`),
  `softwaremill/elasticmq-native:1.7.1` (SQS API) on 9324, three standalone `redis:8.12.1-alpine` on 6400–6402, Jaeger UI 16693 /
  OTLP 4325; `--profile app` adds gateway 8100 (published), post-service 8101, follow-service 8102, feed-api and feed-worker (one
  image, `feed.roles=api|worker`, 8103; feed-api `cpus: 1.0`). Low-level AWS SDK v2 clients; `DynamoMeter` (an
  `ExecutionInterceptor`, a copy per service) asks for `ReturnConsumedCapacity` and makes each request a span: contracts and
  `/internal/stats` read it. Post ids are UUIDv7 = sort key = cursor. Services: post (`posts` + index `by-author`, `StreamRelay`
  → queue `feed-fanout`, Redis caches), follow (`follows` + `by-followee`, `accounts` with counts in the follow's transaction and
  a sticky `celebrity` flag, `StreamRelay` → `feed-follows`), feed (`feed-entries`, `readers`; it reads the queues, so it
  creates them: it starts first). `PrecomputedFeed` is the read path: the stored feed is complete down to `readers.complete_from`
  (the floor), celebrities' posts are merged in, and a page that isn't full or reaches below the floor is built on read.
  **That fallback repairs short feeds, so contracts must read pages no larger than what is stored** (`top(user, n)`,
  `stored(user)`), or a ❌ option passes. A reader must have read once to be active (`activeReader`). `awaitWorkers()` waits
  for follows and posts; it writes feed entries of its own, so count a post's copies with `stored`, not write units. Options: `posts.publish|cache|cache-expiry`, `follows.flag`,
  `feed.cursor|build|layout|jobs|celebrities|on-follow|fanout-to|on-outage`. Seams: `PublishHook`, `CacheHook`, `FeedHooks`
  (`Workers`), `TestClock`, `FreezableProxy`. post-service builds at most `posts.feed-reads-at-once` feeds at a time (without
  it, on-read overload ran it out of memory). **Needs JDK 25.0.3 or newer:** on 25.0.1/25.0.2 virtual threads' timed waits can be
  lost (JDK-8370887), and the gateways' check of pooled connections (news-feed, strava, top-k, news-aggregator) then hangs now and
  then. Measured 1.2 GiB idle, 1.5 GiB after load with `--profile app` (3.7 GB of limits). Results in its README
  (`load-tests/news-feed/measure.sh`: the `measure` task's sweeps, k6 pages and viral).
- **`system-designs/uber`** (episodes 1–11 + 3b, 5b, 7b; Hello Interview's Uber breakdown; episodes 7b, resting silent drivers, and
  11, batched matching as Uber does it, are not in the source): build green. `knownBroken` fails in exactly nineteen classes (InsertRequest, Table, GistBatched, NoExpiry,
  FixedPings, DistanceOnlyPings, MemoryLock, StatusLock, TrustLock, DirectHandoff, CommitAfterMatch, ThreadEngine, DelayQueueNaive, AskAgain,
  IgnoreAvailability, GiveUp, ByDriver, HomeCell, Greedy; all `*Test`, in `system-tests`). Compose project `ewsb-uber`:
  `postgres:18.7-alpine` on 5463 (databases `rides`, `locations`; `earthdistance` goes into template1: only a superuser may install
  it), `apache/kafka:4.4.0` on 9103, three independent `redis:8.12.1-alpine` on 6403–6405 (ACL users `location` → `geo:*`, on the
  first also `matching` → `match:*`), `temporalio/temporal:1.10.1` dev server **in memory** on 7263 / UI 8263 (with a file on a
  volume it took 5–10 signals a second), Jaeger UI 16694 / OTLP 4326; `--profile app` adds gateway 8200 (published), ride-service 8201 and
  location-service 8202 (`cpus: 1.0` each), matching-service 8203 and the `city` stand-in 8204 (published: drivers' phones, push,
  maps). Services: ride (fares, rides, offers, `drivers` rows with the offer lease `offer_until` and the ride; every change locks the
  ride's row, then the driver's; outbox → `uber.ride-requests`, `uber.ride-updates`, `uber.drivers`), location (Lua scripts; a region =
  one H3 cell of resolution 5 = one GEO key + one seen-times sorted set on one shard; a hash per driver, on a shard of its own
  choosing, knows their region and whether they are on a ride; `com.uber:h3` ships native code), matching (no data: `Engine`
  thread/delay queue/workflow over the same `Steps`; `Hunt` = asked, busy, radius; a full refusal looks further down the list at once,
  only an empty search widens). Options: `rides.request|assign|handoff|no-answer` (`rest`: a lease still in the row after its time was never answered, so the
  driver is left out for `rides.rest`, 2 min; only with the lease), `location.store|expiry|availability|sharding`,
  `matching.engine|intake|offer-lock|on-empty|assignment` (`commit-after-match` needs engine `thread`; `batched` is ignored by engines
  other than `workflow`), `city.pings`. Batches: one `BatchWorkflow` per region; riders send their place, the `pair` activity searches
  for as many drivers as there are riders and leaves out whom ride-service says are taken (`/internal/drivers/taken`).
  Signalling a workflow that has ended throws an `ApplicationFailure` (NOT_FOUND), not `SignalExternalWorkflowException`: catch
  `TemporalException`. The gateway passes on at most 200 requests at once (`InFlight`) and has 256 MB of heap. System tests:
  assignment `greedy` unless a test says otherwise, offers last 2–3 s, `TestClock` for location-service only, `MATCHING_2` = a
  second instance. In load runs wait 32 s after sending drivers home (`surge.js`), or offers go to ghosts. Measured 1.7 GiB in use with
  `--profile app`, 2.7 GiB after the bursts (4.3 GiB of limits). Results in its README (`load-tests/uber/measure.sh`).
- **`system-designs/job-scheduler`** (episodes 1–12 + 2b, 3b, 3c, 4b, 7b, 12b; Hello Interview's Job Scheduler breakdown; 3b, 3c, 5, 6,
  7b, 11 and 12b are not in the source): build green. `knownBroken` fails in exactly twenty-two classes (EvaluateAll, Scan, OnCompletion, Utc,
  AtHandOver, NoSpread, RandomSpread, PollAndRun, LookAhead, InWorker, MarkThenSend, IgnoreFailed, CurrentHour, Hour, AllReadAll, Short, Long, ReSend, None, CheckTable,
  LastArrival, Shared; all `*Test`, in `system-tests`). Compose project `ewsb-job-scheduler`: `amazon/dynamodb-local:3.3.2` on 8011
  (no `-sharedDb`: an access key per service), `softwaremill/elasticmq-native:1.7.1` on 9325, Jaeger UI 16695 / OTLP 4327;
  `--profile app` adds gateway 7400 (published), schedule-api and schedule-watcher (one image, `schedule.roles=api|watcher`, 7401),
  worker-service 7403 and the `outside` stand-in 7404 (published: make a task fail or hang, `/calls`, `/stats`). Services: schedule
  (`jobs`; `runs`: key `due_hour` = UTC hour + `#shard`, shard = job id's hash, sort key `due_job` = epoch ms + `.` + job id, index
  `by-user`; `watcher-shards`: a lease, cursor and `polled_at` per shard, a heartbeat item per watcher), worker (`job-locks`: for jobs with `overlap: skip`, a lease per job held by
  the run's SQS message id across its attempts and extended by the heartbeat; the ❌ `done-runs`; creates the `runs-*` queues, schedule creates `outcomes`). A run's id is `<jobId>@<due ms>`: written twice is
  written once, and it is the idempotency key. A poll reads from the shard's cursor (last poll less `slack`) to `look-ahead`
  (6 min, polls every 5); `HandOver` writes a recurring job's next run before it sends this one. Whoever writes a run to send it at once
  claims it (`claimed_until`, 10 s); a poll that finds claimed or refused runs keeps its cursor before them and comes back soon.
  Lost runs of recurring jobs: only the latest missed one runs, the first is marked MISSED. `outcomes` are applied by one number
  (`news`: attempt, then step; DONE is final); FAILED comes from the dead-letter queue. `bucket` is a reserved word in DynamoDB
  expressions. Spring's `CronExpression` returns 02:30 twice in the night the clocks go back (`Timing`). SQS refuses some
  characters (U+FFFF), so message bodies are escaped to ASCII. A job's `windowMinutes` moves its runs by an offset hashed from its id (`Timing`): anything random there forks the job
  after a crash. Options: `schedule.due|by-user|next-run|zone|overlap|spread|dispatch|waiting|
  hand-over|catch-up|run-key|watchers|outcomes`, `worker.visibility|retry|effects|queues`. System tests: `SimulatedTime` (a clock only
  the test moves, `Watcher.tick()` by hand, `tick-every: 0s` = no loop) for contracts about minutes and hours; `Sent` (an
  `SqsInterceptor`) records what SQS took and makes batches fail; `Deaths` throws an `Error` where a worker dies; `Node` lists
  instances. Measured 1.1 GiB in use with `--profile app`, 1.5 GiB after the bursts (3.4 GB of limits). Results in its README (`load-tests/job-scheduler/measure.sh`).
- Never "fix" a failing contract test by weakening it. Fix the strategy, or document
  a real trade-off in the module README.
- Next: key-technologies module ZooKeeper, with the `tech-module` skill (its own named compose project);
  core-concepts modules with the `concept-module` skill; ML modules (embeddings next) with the `ml-module` skill. README results tables still to fill from k6 runs.
- Follow-ups noted: Kafka-partitioned `queue` (contention ep 8), MySQL comparison
  for the contention capstone (ep 9). Flink: `dedup-expiring` vs `dedup-forever` checkpoint
  bytes over a run long enough for RocksDB compaction; a real JobManager/TaskManager cluster with
  ZooKeeper leader election (in the ZooKeeper module).
