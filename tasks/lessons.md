# Lessons

Rules learned from corrections. Read at the start of a session.

## This repo teaches; it is not production software (2026-12-07)

**What happened:** PR #7 (blob-storage) went through several rounds of hardening driven by an
automated reviewer (CodeRabbit): slow presigned uploads, multipart races, a cleanup flag added
then removed. Each finding was technically valid, but most went beyond what any lesson teaches.
I also proposed follow-ups (write-once uploads) that no lesson calls for.

**Rule:**
- Before fixing a review finding or proposing a follow-up, ask: does this serve the module's
  lesson (an episode, a contract, a measured claim)? If not, note it in the README as a known
  limit in one line and move on.
- ~~Automated-review findings on edge cases are not a mandate.~~ Replaced on 2026-12-11, see
  "Every posted review comment gets assessed" below.
- Scope follow-ups to the lesson they belong to (e.g. "late viewers" is real-time-updates,
  not scaling-writes).

## Every module stands alone (2026-12-10)

**What happened:** Planning `core-concepts/api-design`, I put idempotency keys under "Covered
elsewhere" because `long-running-tasks` episode 5 already shows them. The user said that each
module is independent, so a lesson's idea is worth a small episode even when another module covers it.

**Rule:**
- When a lesson teaches an idea that another module already covers, give it a small episode in
  this module anyway, sized to what this lesson says about it. Link the other module as a deeper
  treatment instead of dropping the idea.
- The overlap check still matters: it keeps the episode small and avoids rebuilding the other
  module's depth. It no longer decides whether the idea gets an episode at all.

## Never `git checkout` a file to undo a temporary edit (2026-12-11)

**What happened:** To capture serialization-failure messages, I added a temporary print to `TransactionRetrier`,
then "reverted" it with `git checkout -- <file>`. The file also held uncommitted work from the same session (the new
retry counter), so the checkout threw that away too. I noticed from the diff and re-applied it.

**Rule:**
- Undo a temporary diagnostic by removing exactly the lines you added (a targeted edit), not with `git checkout`,
  unless `git diff <file>` shows the file had no other uncommitted changes.
- Better still, put diagnostics in a test file the session hasn't otherwise touched, or read server logs instead
  (the compose Postgres logs every serialization failure).

## Every posted review comment gets assessed (2026-12-11)

**What happened:** On the consistent-hashing PR, CodeRabbit posted 10 comments. I sorted them by
"does a lesson need this?", proposed fixing five, and set the rest aside as hardening or out of scope,
citing the rule above. The user said the lesson was wrong: if comments are posted, they need to be assessed.

**Rule:**
- Assess every posted review comment on its merits: is the claim true (check the code and the
  docs it cites)? If it is, fix it, whether or not an episode depends on it. Teaching scope is not
  a reason to leave a real bug, a wrong statement or an inconsistency in place.
- If a comment is wrong, or already handled, say why, comment by comment.
- A comment on a line this PR didn't change is still assessed; fix it if it is true and small.
- Teaching scope still applies to work nobody asked for: follow-ups and new episodes I propose
  myself (see "This repo teaches" above).

## Reproduce a flaky race before choosing a fix, and check what the fix hides (2026-12-12)

**What happened:** `scaling-reads`' known-broken stampede demo passed in CI (1 DB read instead of ~20). I explained it
as "a busy runner" without reproducing it and proposed a 200 ms "slow database" knob. The user asked whether I was
fixing the problem or hiding it. I was partly hiding it: the same contract guards the passing `coalesced` strategy,
and a long fixed delay would have made its own race (a reader that misses just before the fill and arrives after the
load has left) practically impossible to hit. Reproducing first (200 races, `-XX:ActiveProcessorCount=1`, CPU
saturated) showed both: naive made 1 read in 2 races, coalesced made 2 reads in 2 races.

**Rule:**
- Reproduce a flaky test and measure its distribution before proposing a cause or a fix. Saying "probably" isn't
  a diagnosis.
- Prefer a gate that constructs the interleaving the lesson is about (hold every reader after its miss, release
  together) over a delay that makes it likely. Then ask what the knob does to the *passing* strategy's test: if it
  makes that strategy's own race less likely, it hides a bug.
- A test that pins the passing strategy's edge case (here, the late reader) is worth writing whenever the gate
  makes one constructible.

## Check that an action's tag exists before pinning it (2026-12-13)

**What happened:** Adding uv to CI for the first ML module, I wrote `astral-sh/setup-uv@v10` to match how the other
actions are pinned (`actions/checkout@v7`). setup-uv stopped publishing moving major tags after v7, so GitHub couldn't
resolve the action and the PR's CI failed at "Set up job", before any code ran.

**Rule:**
- Before adding or bumping a `uses:` line, list the action's tags
  (`gh api repos/<owner>/<action>/git/matching-refs/tags/<prefix>`) and pin one that exists. Don't infer the
  convention from other actions.
- Workflow changes can't be tested locally: after pushing one, watch the run until it gets past "Set up job".

## Read review comments before merging, never in the same command (2026-12-14)

**What happened:** Merging the CI fixes for the user, I ran one command that printed how many review comments PR #39
had and then merged it. It reported one inline comment and one review, and the merge went through before I had read
them. The comment was right (the new timing step was skipped after any earlier failure); it became a follow-up PR.

**Rule:**
- Read every comment on a PR, and settle it (fixed, or answered with the reason it doesn't apply), before merging.
- A check and the action it guards never go in one command: look at the result, then decide.

## Stage only your own changes, and read the staged diff before committing (2026-12-15)

**What happened:** Committing PR #39 (timing tests), I staged CLAUDE.md whole with `git add`. The working tree also held
someone else's uncommitted edit to it (a "System-design modules" section), and it went to main inside a CI commit.

**Rule:**
- Before `git add` on a file that isn't new, run `git diff <file>` and check every hunk is from this session. If some
  aren't, stage with `git add -p` (or leave the file and ask).
- Before every commit, read `git diff --cached` for every staged file: an added (`+`) or removed (`-`) line you
  didn't write means stop. Unchanged context lines don't count.

## Validate workflow edits with actionlint before pushing, not just a YAML parse (2026-12-15)

**What happened:** Moving the known-broken steps into a cacheable task (#50), I deleted the `fetch-depth` line under a
checkout step and left an empty `with:`. Ruby's YAML parse (my only check) read it as null and passed; GitHub rejected
the workflow file, so the run failed before any job started ("likely failed because of a workflow file issue").

**Rule:**
- Before pushing a change to `.github/workflows/`, run actionlint:
  `docker run --rm -v "$PWD:/repo" --workdir /repo rhysd/actionlint:latest -no-color`. It caught this exact error.
- A check inside the workflow can't catch it: an invalid workflow file runs no steps at all.

## Doc fixes stay in the docs: don't touch Java comments or Javadoc (2026-12-15)

**What happened:** Asked to fix README discrepancies across modules, I had an agent also correct the same claims in
Java comments and Javadoc (`JobQueue`, `CdcRelay`, `ChoreographyCdcStrategy`, `WriteInvalidate`, `ColumnstoreChunks`,
`ColumnBytesTest`). The user said not to make those changes, and they were reverted.

**Rule:**
- A README or documentation fix changes README/Markdown files only. If the same wrong claim also sits in a Java
  comment or Javadoc, list it in the report and leave the code alone unless the user asks for it.

## Compare the files on disk with the index before committing a new module (2026-12-16)

**What happened:** The news-aggregator PR (#53) went up without its two `articles` Java packages: `.gitignore`'s
`articles/` rule (meant for the blog posts) matched them too. My pre-commit check listed untracked files, and ignored
files aren't untracked, so it looked complete. CI failed to compile; CodeRabbit flagged the missing packages.

**Rule:**
- Before committing a new module, compare what is on disk with what git will commit:
  `comm -3 <(find <dirs> -type f -not -path '*/build/*' | sort) <(git ls-files -c <dirs> | sort)` after `git add`.
  Any line is a file that won't be in the commit.
- Don't name a package or folder `articles` (or anything else `.gitignore` lists without a leading `/`).

## Keep gitignored QA evidence before removing a worktree (2026-12-18)

**What happened:** After merging the webhooks showcase (#63), I ran `git worktree remove` on its worktree. That also
deleted `showcase/webhooks/qa/reports/` (screenshots, videos, logs, observer reports), which is gitignored and so never
reached the main checkout. `qa/QA.md` survived, but its links now point to reports that no longer exist.

**Rule:**
- Before removing a showcase app's worktree, copy its gitignored evidence into the main checkout:
  `rsync -a .claude/worktrees/<wt>/showcase/<id>/qa/reports/ showcase/<id>/qa/reports/`.
- In general, before `git worktree remove`, list what only the worktree holds:
  `git -C <wt> status --ignored --short | grep '^!!'`, and keep what is evidence (not build output).

## Stop processes by PID, never by pattern (2026-12-18)

**What happened:** An agent of mine stopped its own Vite dev server with `pkill -f "node.*vite"`. Other sessions share
this machine, and the pattern matches any Vite server on it; afterwards there was no way to tell whether one was hit.

**Rule:**
- Record the PID of every process you start (`$!` or a PID file) and stop only that PID or its process group.
- Never `pkill -f` or `killall`. The same goes for containers: stop them by the project or name you started.

## A showcase app keeps its lesson's finished architecture (2026-12-18)

**What happened:** The plan for the top-k showcase replaced the lesson's four TimescaleDB shards, Kafka transactions and
Redis with one plain Postgres and memory, because at that size they add no capacity. The user asked whether the apps are
designed from scratch: the finished module, stripped of its ❌ options, should *be* the architecture, done cleanly, as it
should look in production.

**Rule:**
- Before planning, list what the lesson runs by default (options in the yaml files, services in `compose.yaml`). The plan
  keeps all of it, and says for each part what is cleaned up.
- Simplifying further is a note in `ORIGIN.md`, never the plan's choice. A plan that drops a default part needs the user's word.
