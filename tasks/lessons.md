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
- Automated-review findings on edge cases are not a mandate. After one round that only finds
  narrower races, stop and ask the user whether it is worth teaching.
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
