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
  plugin `build-logic/src/main/kotlin/ewsb.spring-boot-module.gradle.kts`.
- PostgreSQL 18, Redis 8, Kafka 4 (KRaft). Local infra: root `compose.yaml`.
- Tests: JUnit 5 + AssertJ + **Testcontainers** (real databases, never H2 or
  mocks for persistence behaviour).
- Schema: Flyway migrations. `spring.jpa.hibernate.ddl-auto=validate`.
- Load tests: k6 scripts under `load-tests/<module>/`.

## Repository layout

```
core-concepts/<topic>/          caching, sharding, partitioning, ...
engineering-patterns/<pattern>/ contention, scaling-reads, real-time-updates, ...
key-technologies/<tech>/        postgreSQL, redis, kafka, dynamoDB, ...
load-tests/<module>/            k6 scripts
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
  those and is expected to fail. CI fails if a known-broken test ever passes.

## Commands

```bash
./gradlew build                                        # compile + all passing tests
./gradlew :engineering-patterns:contention:test        # one module
./gradlew :engineering-patterns:contention:knownBroken # watch the naive version fail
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
- `open-in-view` is off. Transactions belong in the strategy/service layer.

## Rules when writing content (READMEs, posts, scripts)

- Write in our own words. Paid course material (e.g. Hello Interview) is study
  material: do **not** copy or closely paraphrase its text or diagrams. Credit
  and link to it as further reading where it helped.
- Cite primary sources (PostgreSQL docs, Kafka docs, Redis docs, papers) for
  technical claims.
- Every claim about performance must come from a measurement in this repo,
  with the hardware/setup noted.

## Current state

- **`contention`** (episodes 1–9): build green. `knownBroken` fails in exactly
  five classes (Naive, SeatCounterOnly, BlockNoLock, LimitNaive, RedisLeaseCrash).
- **`scaling-reads`** (episodes 1–8): build green. `knownBroken` fails in exactly
  four classes (DenormalizedStale, StaleCache, StampedeNaive, HotKeyNaive).
  Strategies: naive → indexed → denormalized (stale/live) → cache (stale/versioned)
  → stampede (naive/coalesced) → hot-key (naive/fanout).
- **`blob-storage`** (episodes 1–6): build green. `knownBroken` fails in exactly
  one class (`DirectNaiveServerLearnsOfUploadTest`, both tests: the record stays
  PENDING). `UploadContractTest` checks database state and accepts `Completed` or
  `AlreadyCompleted` from the callback, so `direct-evented` runs it with events on.
  Smoke-tested with `bootRun`. Strategies: proxy → direct-naive (relies on the client callback)
  → direct-evented (RustFS bucket event → `POST /storage-events`) → reconciliation
  → multipart → signed downloads. Storage is RustFS (`rustfs/rustfs:1.0.7`) in
  Testcontainers and `compose.yaml`; event tests tunnel RustFS to the app's random
  port via `host.testcontainers.internal:18080`.
- Never "fix" a failing contract test by weakening it. Fix the strategy, or document
  a real trade-off in the module README.
- Next: fill README results tables from k6 runs; move to `scaling-writes` or
  another pattern module.
- Follow-ups noted: Kafka-partitioned `queue` (contention ep 8), MySQL comparison
  for the contention capstone (ep 9).
