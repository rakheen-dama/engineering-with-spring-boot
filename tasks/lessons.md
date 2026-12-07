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
