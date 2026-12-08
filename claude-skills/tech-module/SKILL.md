---
name: tech-module
description: Turn a key-technology deep-dive link (e.g. a Hello Interview page on DynamoDB, Redis, Kafka, PostgreSQL, Elasticsearch, ZooKeeper) into a module under key-technologies/ with its own named compose.yaml - read it, agree an episode plan with the user, then build and verify it. Use when the user posts a key-technology link or asks to plan/build a key-technologies module.
---

# Key technology → module

The user posts a deep-dive link about one technology. You turn it into a
runnable, tested module under `key-technologies/<tech>/`, in three phases with
a hard stop between plan and build:

1. **Read**: understand the lesson.
2. **Plan**: propose an episode ladder and agree on it with the user. **Then stop and wait.**
3. **Build**: implement episode by episode, running the build after each one.

Read `CLAUDE.md` and `tasks/lessons.md` first, every time. They hold the stack,
the strategy + contract-test pattern and the rules. This skill adds what is
different about key-technology modules. Where they differ, `CLAUDE.md` wins.

## How a key-technology module differs from a pattern module

| | Pattern module | Key-technology module |
|---|---|---|
| Question it answers | "How do I solve problem X?" | "How does technology T really behave, and how do I use it well?" |
| Episodes | escalating fixes for one problem | properties of T: data model, access patterns, consistency, concurrency primitives, scaling limits, failure modes |
| Broken on purpose | the naive fix | the natural misuse of T (scan instead of query, hot key, wrong consistency) |
| Contracts assert | correctness of the outcome | outcome **plus what T itself reports**: consumed capacity, offsets, `EXPLAIN` output, `INFO` counters, request counts. Never wall-clock timings |
| Infra | root `compose.yaml` | **its own named `compose.yaml` in the module directory** |

Connect each episode to the pattern modules already built. When T is the tool a
pattern module used, or could have used, say so: "this is contention episode 2's
conditional write, done with a DynamoDB `ConditionExpression`". Re-implement the
scenario inside this module; don't add a Gradle dependency on another module.

---

## Phase 1: Read

1. **Get the content.**
   - Try fetching the URL.
   - Paid lessons usually come back as a preview or a sign-in page. If browser
     tools signed in as the user are available (e.g. Claude in Chrome), use them.
   - Otherwise, ask the user to paste or summarise the sections you need.
   - Never guess what a locked section says.
2. **Extract, in your own words:**
   - the data model;
   - the core operations and what each one costs;
   - consistency guarantees;
   - concurrency primitives;
   - how T scales and where it stops scaling;
   - common misuses;
   - features the lesson singles out for interviews;
   - named case studies.
3. **Check the emulator.** For every feature you might demo, check the local
   image's official docs (usage notes, known differences from the managed
   service) to see whether it behaves the same. Examples of what to look for:
   - throughput limits or throttling that the emulator ignores;
   - TTL or background processes that don't run, or run differently;
   - replication or partitioning that doesn't exist on a single node;
   - features missing entirely.

   Write down the source for each finding.
4. **Check the repo.**
   - Which pattern modules used T, and how (`grep` the module READMEs and code).
   - Whether `key-technologies/<folder>` exists and is spelled in camelCase.
   - Which host ports are taken, in the root `compose.yaml` and in every
     `key-technologies/*/compose.yaml`.

**Content rule.** The lesson is paid study material. Summarise it in the
conversation; never copy its text, code or diagrams into the repo. Credit and
link it under "Further reading". Cite primary sources (official docs, papers)
for technical claims.

## Phase 2: Plan, then stop

Present the plan in the chat, not in a file:

1. **One-paragraph summary** of the lesson, in your own words.
2. **Module**:
   - folder `key-technologies/<tech>` in lowercase. If the folder is camelCase
     (e.g. `dynamoDB`), plan a `git mv` to lowercase. Docker Compose project
     names must be lowercase, and other modules use lowercase.
   - Gradle path `:key-technologies:<tech>`.
   - package `com.engineeringwithspringboot.<tech>`.
3. **Episode ladder.** A table with one row per episode:

   | # | Episode | What gets built | Strategy keys (❌ = broken on purpose) | Contract (what T reports that proves it) | Pattern module it links to |

   Rules for the ladder:
   - Episode 1 is the data model and the core read/write path, so the viewer has
     something running.
   - Every misuse episode pairs a ❌ strategy with the right one, behind a shared
     interface, selectable with `?strategy=`.
   - If the lesson has a case study, make it the capstone.
   - Usually 5–9 episodes.
4. **Emulator fidelity table.** For each feature the plan touches:
   - whether the local image reproduces it;
   - the source for that;
   - how the episode will show it honestly. If throttling isn't enforced, assert
     on the consumed capacity the API reports instead, and say so in the README.

   Don't plan an episode whose proof depends on behaviour the emulator lacks,
   unless the user explicitly chooses a different image (e.g. LocalStack).
5. **Infra**:
   - the module's `compose.yaml` services, images with pinned tags, and host
     ports, checked against every other compose file;
   - the Testcontainers containers, with the **same image tags**;
   - how the app connects (see "Connecting the app" below).
6. **Client library choice**, e.g. AWS SDK v2 Enhanced Client vs Spring Data vs
   Spring Cloud AWS. Prefer the lowest layer that keeps the lesson visible.
   Before you rely on a library, check that it's compatible with Spring Boot 4 /
   Spring Framework 7.
7. **Measurements.** What k6 or the measurement driver will show.
8. **Risks and questions**, at most 3 questions, only the ones that change the plan.

Then **stop and wait**. Don't create, move or edit files until the user
approves. If they change the plan, show the revised ladder and wait again.

## Phase 3: Build

Track one task per episode, plus "skeleton", "verify" and "docs".

### 3a. Skeleton (once)
1. If needed, `git mv key-technologies/<CamelCase> key-technologies/<lowercase>`.
2. Add `include(":key-technologies:<tech>")` to `settings.gradle.kts` under a
   "Key technologies" comment block.
3. Create `build.gradle.kts` applying `id("ewsb.spring-boot-module")`.
4. Create **`key-technologies/<tech>/compose.yaml`**, the module's own named
   compose project:
   ```yaml
   # Local infrastructure for the <tech> module only.
   #   docker compose -f key-technologies/<tech>/compose.yaml up -d
   #   docker compose -f key-technologies/<tech>/compose.yaml down -v
   # `./gradlew :key-technologies:<tech>:bootRun` starts it automatically.
   # Tests do NOT use this file - they use Testcontainers with the same image tags.
   name: ewsb-<tech>

   services:
     <service>:
       image: <image>:<pinned tag>
       ports:
         - "<free host port>:<container port>"
       healthcheck: ...
   ```
   - The `name:` line keeps this module's containers, networks and volumes
     together as their own project in Docker Desktop and `docker compose ls`.
   - Use host ports that no other compose file uses. Put a comment next to each
     one explaining what it's for.
   - Only the services this module needs. Never add services to the root
     `compose.yaml` for a key-technology module.
5. Create `src/main/resources/application.yaml`:
   ```yaml
   spring:
     docker:
       compose:
         file: compose.yaml        # this module's own file
         lifecycle-management: start-only
   ```
   Gradle runs `bootRun` with the module directory as its working directory.
   Confirm the app picks up the module's file by checking the startup log.
6. **Connecting the app.**
   - If Spring Boot has a service connection for the image (Postgres, Redis,
     Kafka, Elasticsearch, ...), use `@ServiceConnection` in tests and let
     docker-compose support do the rest.
   - If it doesn't (e.g. `amazon/dynamodb-local`):
     - define a small `@ConfigurationProperties` record (endpoint, region,
       credentials);
     - in `application.yaml`, point it at the fixed host port from `compose.yaml`;
     - in tests, register the container's mapped endpoint from the
       `TestcontainersConfiguration` (a `DynamicPropertyRegistrar` bean or
       `@DynamicPropertySource`).
     - Don't build custom `ConnectionDetails` factories unless that is itself
       part of the lesson.
7. Test support:
   - `TestcontainersConfiguration`, with image tags matching `compose.yaml`;
   - a meta-annotation `@<Tech>IntegrationTest`.

   Copy the shape from an existing module.
8. Run `./gradlew :key-technologies:<tech>:build` before writing any episode code.

### 3b. Per episode
1. Write the interface (first time only) and the abstract contract test.
   Assertions read what T reports, e.g.:
   - `ConsumedCapacity` from `ReturnConsumedCapacity.TOTAL`;
   - Kafka end offsets and consumer lag;
   - Postgres `EXPLAIN (ANALYZE, BUFFERS)` output and `pg_stat_*` views;
   - Redis `INFO` / `OBJECT` / `MEMORY USAGE`;
   - Elasticsearch `_stats` and `profile` output;
   - ZooKeeper znode versions.
2. Write the ❌ strategy and its `@Tag("known-broken")` subclass. Run
   `./gradlew :key-technologies:<tech>:knownBroken` and confirm it **fails for the
   reason the episode is about**. Read the assertion message.
3. Write the right strategy and its subclass. Run
   `./gradlew :key-technologies:<tech>:test` until it's green.
4. Add or extend the endpoints and `load-tests/<tech>/` as the plan says.

### Rules while building
- **Never weaken a contract** to make a strategy pass. If the emulator can't show
  something, say so in the README's fidelity section. Don't fake it with sleeps
  or mocks.
- Follow `tasks/lessons.md`: keep changes to what the lesson teaches. Edge cases
  outside the lesson get one line under "Known limits" in the README.
- Ask before adding any service, image or dependency that wasn't in the agreed plan.

### 3c. Verify
- `./gradlew build` for the whole repo, so no other module breaks.
- `./gradlew knownBroken`: list exactly which classes failed. They must be the
  known-broken ones from the plan and nothing else.
- `docker compose -f key-technologies/<tech>/compose.yaml config` validates the file.
- Run `./gradlew :key-technologies:<tech>:bootRun`, confirm in the log that it
  started **this module's** compose project (`ewsb-<tech>`), and smoke-test one
  request per strategy family with `curl`. Stop it afterwards.

### 3d. Docs
- **Module `README.md`:**
  - what T is for, in two sentences;
  - the data model;
  - episode roadmap with statuses;
  - contracts table;
  - **emulator fidelity table, with sources**;
  - "run it" commands, including the module's compose commands;
  - an empty results table;
  - "Used in" links to the pattern modules;
  - further reading, crediting the lesson link.
- **Root `README.md`:** update the module status row.
- **`CLAUDE.md`:**
  - add a short entry under "Current state": build status, the exact
    known-broken classes, the compose project name and ports;
  - remove anything it says that is no longer true.

## Finish

Report back:
- the episode table with ✅ / ❌ (broken on purpose) / ⚠️ (problems);
- the verify results;
- the compose project name and ports;
- any deviations from the plan, and why;
- follow-ups worth a future episode.

Don't commit or push unless the user asks.
