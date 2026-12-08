---
name: pattern-module
description: Turn a system-design lesson link (an engineering-pattern, core-concept or "in the wild" case-study page, e.g. from Hello Interview) into a new module in the engineering-with-spring-boot repo - read it, agree an episode plan with the user, then build and verify it. Use when the user posts such a link or asks to plan/build the next pattern module. For key-technology deep dives (DynamoDB, Redis, Kafka, ...) use the tech-module skill instead.
---

# Pattern → module

The user posts a link to a lesson (an engineering pattern, a core concept, or
an "in the wild" case study; key technologies have their own `tech-module` skill). You turn it into a runnable,
tested module in this repo, in three phases with a hard stop between plan and build:

1. **Read**: understand the lesson.
2. **Plan**: propose an episode ladder and agree on it with the user. **Then stop and wait.**
3. **Build**: implement episode by episode, running the build after each one.

Read `CLAUDE.md` first, every time. It holds the stack, the six-step module
shape, the strategy + contract-test pattern and the rules. This skill adds the
workflow on top. Where they differ, `CLAUDE.md` wins.

---

## Phase 1: Read

1. **Get the content.**
   - Try fetching the URL.
   - Paid lessons usually come back as a preview or a sign-in page. If browser
     tools signed in as the user are available (e.g. Claude in Chrome), open the
     page with them.
   - Otherwise, tell the user what you could see and ask them to paste the
     relevant sections, or summarise them in their own words.
   - Never guess what a locked section says.
2. **Extract, in your own words:**
   - the core problem and the concrete scenario used;
   - the failure modes (what goes wrong, and why);
   - the techniques, in the order the lesson escalates through them, and the gap
     each one closes;
   - trade-offs, deep dives and named case studies;
   - which key technologies the lesson leans on (Postgres, Redis, Kafka, DynamoDB, ...).
3. **Check the repo.** Look at:
   - which modules already exist (`settings.gradle.kts`, the module READMEs);
   - which concepts earlier modules already teach, so you can reference them
     instead of rebuilding them;
   - which folder this belongs in: `engineering-patterns/` or `core-concepts/`. Folders already exist for most topics.

**Content rule.** The lesson is paid study material. Summarise it in the
conversation; never copy its text, code listings or diagrams into the repo. In
the module README, credit and link it under "Further reading". Cite primary
sources (official docs, papers) for technical claims.

## Phase 2: Plan, then stop

Present the plan in the chat, not in a file. Include:

1. **One-paragraph summary** of the lesson, in your own words.
2. **Module location and name**, e.g. `engineering-patterns/scaling-reads`,
   with base package `com.engineeringwithspringboot.<module>` (no hyphens).
3. **Episode ladder.** A table with one row per episode:

   | # | Episode | What gets built | Strategy keys (❌ = broken on purpose) | Contract that proves it | Infra |

   Rules for the ladder:
   - Episode 1 is always a plausible naive version plus a test that proves it breaks.
   - Every later episode closes a gap the previous one left. Say what the gap is.
   - Every fix gets its own strategy bean behind a shared interface, selectable
     with `?strategy=`.
   - Every "this fails" claim needs a `@Tag("known-broken")` test that fails for
     the right reason.
   - If a case study exists, make it the capstone and say which earlier episodes
     it depends on.
   - Usually 4–9 episodes. Fewer is fine if the topic is small.
4. **Contracts.** For each abstract contract test, list the rules it asserts.
   Assert on database or system state, not on return values alone.
5. **Measurements.** What k6 (or another tool) will measure, and the scenario.
6. **New dependencies and infrastructure**: starters, Testcontainers modules,
   `compose.yaml` services.
7. **Risks and open questions.** Anything ambiguous, anything that will be hard
   to show reliably in a test (timing, flakiness), anything where Postgres
   behaves differently from the database the lesson uses.
8. **Questions for the user**, at most 3, only the ones that change the plan.

Then **stop and wait**. Don't create files or edit code until the user approves.
"Looks good", "go", "approved" or similar counts as approval. If they change the
plan, show the revised ladder and wait again. If they only want the plan, stop there.

## Phase 3: Build

Track one task per episode, plus "verify" and "docs".

### 3a. Module skeleton (once)
- Add `include(":<area>:<module>")` to `settings.gradle.kts`.
- Create `build.gradle.kts` applying `id("ewsb.spring-boot-module")` with only
  the starters this module needs.
- Create `src/main/resources/application.yaml`, pointing
  `spring.docker.compose.file` at `../../compose.yaml`.
- Add Flyway `V1__...sql`; Hibernate is set to `ddl-auto: validate`.
- Add the `@SpringBootApplication` class.
- Add test support: a `TestcontainersConfiguration` with `@ServiceConnection`
  beans and a meta-annotation like `@<Module>IntegrationTest`. Copy the shape
  from `engineering-patterns/contention`.
- Add any new services to the root `compose.yaml`.
- Run `./gradlew :<area>:<module>:build` so the empty module compiles before going further.

### 3b. Per episode, in order
1. Write the strategy interface (episode 1) and the abstract contract test.
2. Write the naive or broken strategy and its `@Tag("known-broken")` subclass.
   Run `./gradlew :<area>:<module>:knownBroken` and **confirm it fails for the
   reason the episode is about**. Read the assertion message. A failure for some
   other reason (wiring, SQL error) is a bug to fix.
3. Write the fixed strategy and its contract subclass. Run
   `./gradlew :<area>:<module>:test` until it's green.
4. If the episode needs it, add or extend the endpoint and the k6 script under
   `load-tests/<module>/`.
5. Keep each strategy class small and commented for the screen: what it does,
   why it works, what it costs.

### Rules while building
- **Never weaken a contract test** to make a strategy pass. Fix the strategy.
  If the trade-off is real (e.g. optimistic undersells without retries), keep the
  assertion and document the trade-off in the README.
- If a test is flaky, find out why: timing, pool size, retry limits. Don't just
  rerun it until it passes.
- Write out SQL when the SQL is the lesson (`JdbcClient`, native queries).
- Demo-only knobs (like `FailureInjector`) must be explicit and documented.
- Ask before adding any service or dependency that wasn't in the agreed plan.

### 3c. Verify
- `./gradlew build` for the whole repo, so no other module breaks.
- `./gradlew knownBroken`: list exactly which classes failed. They must be the
  known-broken ones from the plan and nothing else.
- If the app has endpoints, start it with `bootRun` and smoke-test one request
  per strategy family with `curl`.

### 3d. Docs
- **Module `README.md`:**
  - problem;
  - naive version and why it breaks (a timeline table works well);
  - "see it fail" commands;
  - episode roadmap with statuses;
  - contracts table;
  - an empty results table for k6 numbers;
  - API table;
  - further reading, crediting the lesson link.
- **Root `README.md`:** update the module status row.
- **`CLAUDE.md`:** update "Current state", keeping it short.

## Finish

Report back:
- the episode table with ✅ / ❌ (broken on purpose) / ⚠️ (problems);
- the verify results: green build, and which known-broken classes failed;
- anything you deviated from in the plan, and why;
- follow-ups worth a future episode.

Don't commit or push unless the user asks.
