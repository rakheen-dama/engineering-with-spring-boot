# QA summary: scaling-reads (Thistlewick)

## Run 3: k3d, independent

**Run:** 2027-01-01, 10:16 to 13:01 UTC, k3d cluster `showcase`, commit `5c9e2d8e`, images built from it, after `deploy/k3d.sh reset` and `up --no-build` (66 s). By an agent
that built, reviewed and fixed none of it. Everything in `qa/reports/2027-01-01-1017-k3d/` (local, not committed): videos and traces of the full run, `observer/`, and `qa/` with the output of every check below.

**8 of 8 journeys pass in one run (3.5 min, no retries). No blocker, no major finding, 4 minor.** After the full run J6 and J7 passed five times each on their own. **J3 failed once in its eight runs on one pod** (m1).
Nobody was given a page older than an answered change.

**Scope.** On 2027-01-01 the user cut the Kubernetes pass down to "the app deploys and works". The checks below had been run by then; nothing was repeated or looked into further after that. What that leaves open is under "Not checked".

**Conditions.** The laptop was shared. Other programs took part of the CPU even during the quiet runs, and from about 12:07 to 12:27 UTC it was so short of CPU that one app took 111 s to start instead of 4. Times are this laptop's, and some are worse than they need be.

### Journeys (10:19:08–10:22:41 UTC)

| | Result | Key numbers |
|---|---|---|
| J1 browse and read | ✅ 4.7 s | |
| J2 a review shows up at once | ✅ 5.2 s | |
| J3 a hot page expires | ✅ 60.5 s | 300 answers: 1 rebuilt, 88 waited, 211 from the cache; again: 300 from the cache |
| J4 spread over the copies | ✅ 11.4 s | 2,000 `HMGET`s on 8 keys, 237 to 276 each |
| J5 reviews while reading | ✅ 21.5 s | 4,000 reads, 21 queries, 20 reviews, 0 older |
| J6 Redis dies, then freezes | ✅ 73.0 s | 12,000 answers, no error, no `busy`; from the cache again 0.5 s after it was healthy; the note gone after 0.3 s |
| J7 the app is killed | ✅ 24.7 s | first page 12 s after the one before the kill; 1 query of the dead app, 1 of the new one |
| J8 Postgres goes away | ✅ 7.4 s | |

Five times each on their own, all passed: **J6 step 5**, the note gone 0.18, 0.24, 0.34, 1.00 and 1.04 s after the thaw (limit 5 s); **J7 step 2**, the first page 12, 12, 13, 13 and 14 s after the one before the kill (limit 50 s).

### Findings

- *Status: m1's README limit is widened, m2's trap is in the runbook, m3's sentence is corrected; m4 and the observer's four are left, by decision.*
- **m1 (minor). A big crowd often makes a healthy cache count as away, at any time, not only in the first second after a start.** The README's known limit is too narrow. A product nobody has cached should cost one query:

  | People at once, one pod | The pod | Crowds that cost more than 1 query | Queries |
  |---|---|---|---|
  | 1,000, Gateway | just started (6–8 s) | **6 of 6** | 17 to 85 |
  | | 4 to 9 minutes old, never had a crowd | **3 of 3** | 116, 118, 159 |
  | | had crowds, then 8 quiet minutes | 1 of 1 | 43 |
  | | just started, then 3,000 gentle reads | 2 of 3 | 45, 40 |
  | | seconds after another crowd | 1 of 6 | 69 |
  | 300, visitors | just started; 9 to 10 minutes old; warm | 0 of 3; 0 of 2; 0 of 4 | 1 each |

  Two pods, just started: 2 of 2 with 1,000 (55, 42), 1 of 2 with 300 (7); warm: 0 of 4. **J3:** on one pod 7 of 8 passed; the eighth, on a pod a minute and a half old, had 8 rebuilds in step 3 instead of 0. On two pods that had just started,
  which isn't the journey's set-up, it failed 3 of 3 (2, 2 and 6 rebuilds).
  *Harm:* more queries, one after the other. Everybody got the right page or the app's own `busy`, within 2 s.
  *What happens:* in every bad crowd of 1,000 the log says `Redis is away (RedisCommandTimeoutException: Command timed out after 200 millisecond(s))`, and pages come from Postgres until the next look, up to a second later. Valkey was not slow: 2.7 µs per `HMGET`
  on average, nothing in its slow log. In the traces of the crowd that cost 159, the first `HMGET` went out after 45 ms and had no answer 239 ms later, and neither had the others sent in that time. So the answers wait inside the app.
  *Probable causes, not proven by changing them:* (1) all commands share one connection and one client thread, which used 140 to 210 ms of CPU in such a crowd and waited 50 to 210 ms more for a CPU, while code that isn't compiled yet
  keeps all CPUs busy; (2) on a warm pod, the collector: the bad warm crowd had 178 ms of pauses, 98 of them one full collection of the 256 MB heap. Tracing isn't it: crowds nobody traced cost 17 and 75.
  *J3's helper* (it takes "the cache is away" for "expired") was not the reason in any failure: the waits before the crowds fit the pages' age.
  Reproduce: `QA_ENV=k3d node exploratory/k3d-crowds.mjs started 1000 3 gateway`.
- **m2 (minor). After `kubectl scale` to 2, Helm refuses to upgrade or roll back.** `conflict with "kubectl" with subresource "scale" … .spec.replicas` (Helm 4.3.3): the runbook's `helm upgrade` and `helm rollback`, and `k3d.sh up`, which ends with an
  error. The app goes on as it was. Seen 10 of 11 times; why one upgrade went through isn't known. After a scale to 0 it worked (2 of 2). `--force-conflicts` gets past it. The runbook's restore ends with exactly such a scale. In production the HPA is on and the chart
  sets no number of pods, so it shouldn't happen there (read in the chart, not tried).
- **m3 (minor, documentation). One of two pods killed: through the Gateway people do get errors for about a second.** 81 of 2,503 reads and 52 of 3,811 (two kills) were Envoy's bare 503, for 1.1 and 0.5 s. `DEPLOYMENT.md` says "without an error";
  that was measured with the visitors, who don't pass the Gateway. Nothing answered was lost.
- **m4 (minor). With a single pod, `kubectl delete pod` left 23 readers waiting for 10 s** before Envoy's bare 503 (seen once, tried once). Production has two pods or more.

### What held

**The promise, against my own record.** `exploratory/k3d-truth.mjs` writes down every change with the moment it was answered and every read with the moment it began, through the Gateway and at each pod by name. Afterwards it compares version, price and
stars with its own books, and every answered change with Postgres. 46 runs: **503,085 pages and 79,970 answered changes: 0 older, 0 lost, 0 doubled, 0 of another product.** After "may take a few seconds" the last older page at the other pod came 0.63 s later (3 s allowed), at the
same pod never. **Corrected after the review of #93:** in 19 of the 46 runs some changes were refused or got no answer, and the script then left out the price (not the version, not the stars) for the products concerned. *Would it notice?* An old page put back into the cache by hand was seen 6 times, and a review deleted by hand was missed at once.

| Trouble, under 42 readers and writers | Times | What happened |
|---|---|---|
| Two pods, no trouble | 1 | both answered about half |
| Rolling restart, upgrade, rollback | 12 (6 with two pods; two more rollbacks, which Helm refused (m2), aren't counted here, but are among the 46 runs) | every answer through the Gateway was the app's. Longest time without a page 0.2 to 2.6 s, while the new pod was cold; 5 changes were told `busy` |
| App pod SIGKILLed (137) | 2 of two pods, 2 of one | see m3; with one pod away for 9 and 25 s, the second time so soon after the first that Kubernetes waited |
| Cache SIGKILLed (137) | 4 | no error; used again after 2.2 to 5.3 s, once 14.7 s (a second kill within a minute) |
| Postgres SIGKILLed (137) | 3 | 503 `database-unavailable` for what wasn't cached; back after 1.8 to 11.8 s |
| `kubectl delete pod`, with and without `--force` | 12: cache, app, Postgres, with one and two pods | the same. With Postgres' pod gone by force some waited up to 6.0 s for their 503 |
| Out of memory (`OOMKilled`) | cache 2, Postgres 2 | the same; back after 1.2 and 15.6 s, 3.0 and 28.4 s |

- **More than 1,024 at once on two pods** (1,100, 1,600, 2,000 and 3,000, cached and not, twice): every answer that came was the app's, a page or `busy`; none was Envoy's. Once, with 3,000, 434 connections timed out without any answer; where isn't known. One pod, 1,100 and 1,600: all the app's.
- **Network policies:** the app's script 52 of 52, twice. My own 58 of 58: pods in the Gateway's, the operator's and Jaeger's namespaces, pods elsewhere that carry the app's or the Gateway's labels, the stores by pod address, the kubelet, DNS to the internet over UDP. Each closed address was opened by somebody who may.
- **Runbook, as written:** empty the cache (five times under load), rotate both passwords (twice each, no error, nothing older), restore the database (twice; without emptying the cache the undone price came back, as it warns), an app that starts without Postgres (ready 18 s after it was back), rollback (but m2).
- **Books at the end:** 2,383 products and 63,681 reviews, no open note; one summary differs, the one whose review I had deleted by hand. No password in a log. No mixed-up answer, and no container out of memory but for the four on purpose.

**Memory, highest seen in 2¾ hours** (working set, every 3 s or so): app **506 MiB** of 640 (with 3,000 at once), visitors 299 of 384, Postgres 268 of 512, Valkey 24 of 128.

### Not checked
- **Left out after the user's decision:** m1's causes tried out (a bigger heap, more connections, a longer limit, a warm-up before "ready"), more crowds on quiet pods, the unexplained upgrade of m2 and the 434 connections, and the rollouts again on a laptop that isn't starved.
- The app itself out of memory; long freezes of a store under my own record (J6 and J7 freeze for seconds); two pods and J4 to J8; the UI beyond the journeys; the exploratory scripts of earlier runs, but for the network policies.
- More than one node, the HPA, the production values.

### Observer

Another agent, from the full run's folder only (`observer.md` there). **No blocker, no major, four minor:**
- **While Postgres is away, each look at the health logs a stack trace of about 11 KB,** and every open page looks every 2 s. Two in J8's 5 s. The same on compose.
- **A shopper's name is in the traces,** because it is part of the path (`/reviews/alice`). Not in the logs.
- **`/copies` still asks the cache while it is away:** 7 of 21 calls took 233 to 296 ms. No product page did.
- **Documentation:** about half of J7's "12 s without the app" is the journey's way of killing (5.5 s until a new pod is asked for); the app itself needs about 5 s.

Otherwise: no error line from the app, the visitors or Valkey; no container restarted; three failed traces, all J8's 503s; no password in logs, events or the traces read.

## After the review of #93: what the k3d scripts could let pass

2027-01-01, by an agent that fixed them. CodeRabbit's points about the scripts were true. Each was held against the recorded output of run 3; the big runs weren't repeated.

| Script | What it could let pass | Run 3 |
|---|---|---|
| `k3d-trouble.mjs` | a command that failed: a rollback Helm refused was followed by "ok" | happened twice, with two pods. Run 3 had seen it (m2), didn't count them, and did two real ones instead |
| `k3d-truth.mjs` | a wrong price, once any change of that product had failed; a run in which every change failed | the first in 19 of 46 runs: corrected above. The second never: every run has at least 410 answered changes |
| `k3d-rollout.mjs` | with two pods, an upgrade or a rollback that ends with one; it could wait for ever | not used in run 3. The builder's run in `DEPLOYMENT.md` has no output left to look at; a refused command did stop this script |
| `k3d-crowds.mjs` | nothing, but with two pods it added up their longest times | the sums are in the local files only, no number here comes from them |
| `cached-crowd.mjs`, `many-products.mjs`, `inputs.mjs`, the app's log | with two pods, what only one of them says | not used in run 3 |
| `support/`: freeze, kill, health, `MONITOR` | a container left frozen after an error, a pod that doesn't run, an end that is waited for without limit | nothing: one pod, no error, and J4's count was complete (2,000 of 2,000) |

Afterwards, on a fresh install with one pod: J1, J2, J4 and J8 pass, each corrected script ran once in a short form and passed, and the cache was frozen and killed once through the helpers. Not run again: two pods, and the out-of-memory part of `k3d-trouble.mjs`.

## Review round: checks that could say "ok" for nothing

**Run:** 2026-12-18, local, 17:14–18:36 UTC, after a fresh `run.sh reset`, done by the builder. **8 of 8 journeys pass (3.4 min).** CodeRabbit read run 2's
changes and found nothing in the cache itself, but showed that several of the scripts behind "B1 and B2 are gone" could pass without
having shown anything. All nine points were true. The scripts were corrected and everything that rests on them was run again:

| Script | What it let pass | With the corrected script |
|---|---|---|
| `after-a-freeze.mjs` | a crowd check that was killed; "writers" who changed nothing | six troubles four times each, up to 133,207 changes in a freeze: 24 of 24, 0 foreign pages, 0 needless queries |
| `cached-crowd.mjs` | people who got no page; pages that weren't cached beforehand | 50 to 500 people, 12 times each: 18,600 reads, all from the cache, 0 queries |
| `race.mjs` (used by three scripts) | an older page at the very instance that made the change; a race in which nothing was read or changed | 44 races, 1.9 million reads: 0 older pages at that instance, 0 older than a confirmed change anywhere |
| `two-staleness.mjs asleep` | products nobody had asked for, or none at all; it could leave app-2 frozen | 0 of 90 old pages in all six parts, **but that shows little:** see below |
| `inputs.mjs` | judged one answer and printed another | 142 of 142, with the new cases |
| `after-a-start.mjs` | nothing, but it could wait for ever | 4 starts: a change was "everywhere" within 91 ms of the first answer, and the read after it found Redis in use |

**Looking back:** in all 54 earlier races the number of older pages at the instance that made the change was printed, and it was 0 every time. So this was
a gap in the verdict, not a hidden finding about the app.

**`asleep` never reached the rule it was meant to show.** The script now prints how many late pages Redis refused: none, in all six parts. On waking,
some command to Redis that was under way has timed out, and the gate is closed before app-2 can store anything. So a new part, `caught`, stops
app-2 with the old pages already waiting in its socket. With the 6 s limit switched off (a build for this check only) **14 of 14** products showed the
old page at the other instance; with it, three times, all 14 were refused and 0 showed it.

**A mistake of the fix round, found here.** m8 had been given a limit of 3 s for a change's statements together. It didn't help with m8, and with
Postgres frozen it made the slowest change take **12 s** instead of 3: the limit becomes a query timeout of the JDBC driver, which asks the same
frozen server to cancel and waits up to 10 s for that. `outages.mjs` printed the 12 s and said "ok". The limit is gone, a test shows the difference
(13.0 s before), the script now fails beyond what the README promises, and the slowest change in a freeze is 3.0 s again.

**Two findings in the app,** each with a test that failed first: a product's name or description could consist of letters that nobody can see (U+3164, U+FFA0
and a few more); and older reviews that arrived after the list had begun anew were added to it all the same, which left a gap (12 of 20 reviews shown).

The journeys, `outages.mjs`, the fourth round of freezes and everything with two instances ran on the final build; the rest on the one before, which differs
only in the limit that was taken out. Another project's tests kept the machine busy in between (load up to 69 on 10 CPUs). No check failed for that.

## Run 2: local, after the fix round

**Run:** 2026-12-18, local (Docker Compose), 16:02–16:51 UTC, after a fresh `run.sh reset`. Done by the builder, who also made the
fixes: not an independent run. **8 of 8 journeys pass in one run (3.4 min), and J3 five more times.**

| Finding | | What was done, and how it was shown |
|---|---|---|
| B1 mixed-up answers | fixed | See below. `after-a-freeze.mjs`: all six troubles five times each, with 4,967 to 139,352 changes in those that write: no foreign page, no needless query, always back within 10 s |
| B2 an old page comes back | fixed | A page is stored within 6 s of Redis's time before Postgres was read, or not at all; judged by Redis, in the script. `two-staleness.mjs asleep`: five times, frozen and cut off from Redis for 66 s each: 0 of 90 products showed an old page, all ten times |
| M1 long words, M2 vanishing reviews | fixed | `mischief.spec.ts` |
| m1 half a character, m2 invisible names and text turned around | fixed | refused with a 400 that says so; `inputs.mjs` |
| m3 `0x10`, m4 strange addresses, m5 360 px | fixed | `mischief.spec.ts` |
| m6 why Redis counts as away | fixed | the log names the cause, e.g. `RedisCommandTimeoutException: Command timed out after 200 millisecond(s)` |
| m7 stack traces of broken changes | fixed | one line by `ApiErrors` instead |
| m8 a change that takes 10 s | **open** | a limit for all its statements together was tried and taken out again (see the review round); each step has its own limit and they add up: 9.6 s in this run, with Postgres at 3% of a CPU. Every refusal was honest (README, known limits) |

**B1, the cause.** The marks that piled up used the 10 MB of direct memory, but the mix-up happened on the other side: the client
(Lettuce's `CommandHandler.channelRead`) then had no memory to read an answer *into*, dropped the bytes it held, failed one
command, said so at DEBUG level only, and left the connection open. From there on every answer was taken for another
question's; in the log, `Invalid first byte: 114 (r)`, the middle of somebody's page. The shortage is the process's, so a new
connection had it too.

What closes it: nothing is sent while Redis counts as away (with that alone, and still 10 MB, 109,242 changes in a freeze of 25 s
did no harm); a connection on which anything failed is never used again (squeezed to 2 MB, the client lost 24 answers: every time
the app noticed, opened a new connection and found back; no foreign page); a reader checks that the page is the one it asked for
(never needed in any run; a unit test shows it works). The app also has 64 MB of direct memory now.

**Found on the way.** In the first attempt at this run J3 failed: one `HMGET` took more than 200 ms in a rush of 300, with Redis well,
and 34 of 300 people didn't get the page from the cache. The container was so small that the JVM had chosen the Serial collector,
which stood still for up to 135 ms while the app warmed up. With G1 the longest stop was 47 ms. What is left is a really cold app:
1,000 people 0.7 s after a start cost 49 queries instead of 1 (README, known limits).

**Two of QA's checks were wrong about the app** and were corrected, their assertions unchanged: `outages.mjs cost` sent 600 requests and
counted 500, and took products for cached whose only readers had been told "busy". Both were then run again: 250 queries for 250
products, then 0. `stores.mjs` was also repeated on an app that had been running for 18 minutes: 1 query for 1,000 people.

Memory, highest seen: app 502 MiB of 640, visitors 297 of 384, Postgres 161 of 512, Redis 16 of 128, Jaeger 152 of 384.

## Run 1: local, the first run

**Run:** 2026-12-18, local (Docker Compose), 14:44–15:31 UTC, after `run.sh reset` and `up` (which built both images), commit
`702c897`. QA agent and observer in one. The report folder `qa/reports/2026-12-18-1444-local/` (logs, stats, videos, every
script's output) is local and not committed.

**8 of 8 journeys pass (3.2 min, no retries). 2 blockers, 2 major findings, 8 minor.** The books agreed at the end: 2,647 products,
67,202 reviews, no summary that differs, no open note. No review was lost or counted twice. The first blocker breaks more than
the promise: after a long freeze of Redis, people can be given **another product's page**.

### Journeys (14:44:50–14:48:05 UTC, nothing else running)

| | Result | Key numbers |
|---|---|---|
| J1 browse and read | ✅ 4.4 s | |
| J2 a review shows up at once | ✅ 5.0 s | |
| J3 a hot page expires | ✅ 58.9 s | 300 answers: 1 rebuilt, 61 waited, 238 from the cache; again: 300 from the cache |
| J4 spread over the copies | ✅ 11.2 s | 2,000 `HMGET`s on 8 keys, 229 to 270 each |
| J5 reviews while reading | ✅ 21.1 s | 4,000 reads, 21 queries, 20 reviews, 0 older |
| J6 Redis dies, then freezes | ✅ 1.2 min | 12,000 answers, all 200; at most 12 reads at the database; 30 reviews, 0 older; the note gone after 0.4 s |
| J7 the app is killed | ✅ 12.4 s | first read after the start 200 in 1.1 s; queries: 1 of the dead app, 1 of the new one |
| J8 Postgres goes away | ✅ 7.6 s | a page that isn't cached: 503 after 1.0 s |

### Findings

**Blocker**

- **B1 (fixed in run 2). After a long freeze of Redis under many changes, the app mixes up Redis' answers, until it is restarted.** Redis is
  well again, nobody writes, every page is cached, and then 100 or more people open different products at once:
  - **they are given another product's page:** 127 readers in one run of 18,600 (asked for 257, got 103, `from: cache`), 5 in another;
  - **the app gives up on a healthy Redis:** thousands of reads go to Postgres, in nearly every round from 200 people on;
  - **sometimes it never finds back:** `cache: AWAY` for 2 min 50 s (15:16:21–15:19:10) with both stores healthy, no note open
    and nobody asking. `MONITOR` shows its `PING` every second, answered at once, and the app waits for an answer it can't
    match. Nothing is in the log meanwhile. It came back 1 s after its connection was closed from outside.

  In the traces `HMGET` fails with `UnsupportedOperationException` in `KeyValueListOutput.set`: the rest of one answer is read as
  the next command's, and from there on each command gets somebody else's. A new connection doesn't cure it, a new process does.

  *Why:* a change is marked even while Redis is away, so the marks pile up unsent in the client, outside the heap. The image's
  memory calculator allows 10 MB there (`MaxDirectMemorySize=10M`; `JAVA_TOOL_OPTIONS` sizes every region but this one).
  **With 64 MB and nothing else changed, the same two freezes did no harm.** More memory moves the limit; what is queued while
  Redis is away still has none.

  *How much it takes:* 3,500 to 4,600 changes in a freeze of 10 s were enough, twice out of twice; 617 in 5 s weren't. The first
  `OutOfDirectMemoryError` came in a freeze of 90 s with 30 changes a second. Killing Redis instead did no harm.
  In the sick app no page *older* than a confirmed change was seen (147,044 reads).

  Reproduce: `node exploratory/after-a-freeze.mjs "Redis frozen 10 s, 60 writers"` (1 min); all six troubles: 4 min. The wrong
  pages come by chance: 5, 0 and 0 in the three runs of this kind; the needless queries came every time.

- **B2 (fixed in run 2). An instance that stands still in the middle of a rebuild brings an old page back, for everybody.** app-2 was frozen
  (`docker pause`) while it rebuilt pages. app-1 then confirmed new prices, "everybody sees it now". 66 s later, when the marks
  had expired, app-2 went on and stored what it had read before: **app-1 showed the old price for 65 s**, for 2 of the 90
  products (asked for 1482: version 2 and 7.77, with version 3 confirmed). PLAN.md says that marks live "far longer than any rebuild
  that could still try to store something older"; that isn't so for a process that was suspended, and the README's list of what
  can still be old doesn't have the case. It is rare: the pause must outlast a page (54 to 66 s here, about 5 minutes in production), fall
  into the milliseconds of a rebuild, and nobody may read the product meanwhile. A blocker by the rule, not by its likelihood.
  Reproduce: `node exploratory/two-staleness.mjs asleep` (4 min, needs two instances). With app-2 only cut off from Redis for as
  long: 0 of 90.

**Major**

- **M1. One review with a long word pushes the page apart, for everybody.** 200 letters without a blank, and on a desktop (1280 px) the
  form for a review begins at 2,779 px, outside the window; with 1,000 letters at 13,497 px. A product's name does the same. On a phone a link
  of 85 characters is enough (87 px too wide at 360 px). `break-words` is there, but the grid's column grows with its content.
  Reproduce: `mischief.spec.ts`, "phone: long names and words stay inside".
- **M2. Reviews disappear from an open page.** With "Older reviews" open, each new review pushes one out of the newest five, and
  that one is shown nowhere: 12 on the page, 4 arrive, 4 of the others are gone. The button isn't offered any more, so only a
  reload brings them back. Reproduce: `mischief.spec.ts`, "older reviews are open, others arrive".

**Minor**

- m1. Half a character in a review (`"\ud800"`) is accepted and stored as `?`. `inputs.mjs`.
- m2. A name may be only U+200B (an empty-looking product), or hold U+202E, which turns the text after it around. `inputs.mjs`.
- m3. Stock room: a price of `0x10` is taken as £16.00 and `0b11` as £3.00. `mischief.spec.ts`.
- m4. The addresses `#/product?id=1/check` and `1/copies` say "Loading…" for ever, without an error. `mischief.spec.ts`.
- m5. At 360 px every screen is 12 px wider than the phone; at 390 px it fits.
- m6. "Redis is away (RedisSystemException)" doesn't say what happened: B1's cause is only in the traces.
- m7. 17 ERROR lines with a stack trace ("Application exception overridden by rollback exception") when Postgres was killed or slow in the middle of a
  change. The callers got an honest 503.
- m8. With Postgres slowed down to 3% of a CPU one change took 10 s to be answered (the limits are per statement). Refusals were
  honest.

### What held

About 1.8 million reads were compared with what had been confirmed before they began: **0 older pages**, but for B2.

- **Races, one instance** (`staleness.mjs`): 20 writers without a pause on 2 products; 40 products at once; 300 readers with 100
  writers; price and reviews mixed. Redis frozen for 0.15, 0.3, 1, 3, 10, 75 and 90 s; answering late, or taking no writes;
  killed and started 10 times; full, with 101,000 keys evicted in two runs; the app killed 8 times in the middle of writes (3
  notes left once, applied before the first reader).
- **2,000 open notes** after a freeze in which every product changed: the cache in use 1.7 s after the thaw, the last note gone after
  1.8 s, none of 2,000 reads meanwhile was older.
- **Two instances** (`two-staleness.mjs`, `two-instances.mjs`): writer and reader on different ones, both ways; one frozen for 1, 4 and 10 s,
  three times each; one killed; Redis frozen, killed, or refusing writes; Redis out of reach for one of them for 20 s. Only there did others
  see an older page, after answers that said "may take a few seconds": for 1.8 s at most, where the README allows 3.
- **Cost** (`outages.mjs cost`, `many-products.mjs`, on a healthy app): 500 cached reads are 500 `HMGET`s, and no connection but the sweeper's. 500
  people at once on 50, 100 and 250 uncached products: 50, 100 and 250 queries, then 0. 300 people on an expired page with two instances: 1 query. Made-up numbers,
  16,874 in a second or two: cached pages within 25 ms, nothing of them in Redis. `FLUSHALL` ten times under 200 reads a second: no error.
- **Outages** (`outages.mjs`, `stores.mjs`): Postgres killed, frozen or crawling, and both stores away with 1,000 visitors at once: nothing but the
  page, `busy` or `database-unavailable`, after 5 s at most for a reader. With both back, all was well by itself. 600 people waiting for a frozen Postgres
  didn't shut out cached pages.
- **Inputs** (`inputs.mjs`): some 110 odd ids, paths, bodies and texts: each a 4xx with a reason, but for m1 and m2. The demo route can't be
  aimed elsewhere; the actuator isn't on the public port; one SKU sent 20 times at once was added once.
- **The page** (`ui.spec.ts`, `mischief.spec.ts`): double clicks, two tabs, reload and back, the name switched while a review is on its way, keyboard
  only, contrast in both themes, and the words stay in the form when a review is refused.

### Observer

During the journeys: no ERROR; the WARNs match what was killed or frozen. In the whole run: ERROR lines are m7 and three
`OutOfDirectMemoryError` (B1). No container of `up` restarted by itself, no OOM kill. In the traces read (the newest at 15:22 and 15:31; Jaeger keeps 5,000)
no 2xx carries an error, every 5xx has one, and there is no flood of empty traces. None of the three passwords is in a log or in the traces
searched. Published ports are on 127.0.0.1 only.

**Memory peaks** (MiB; during the journeys / the whole run, of the limit): app 352 / 505 of 640, visitors 250 / 255 of 384, Postgres 91 / 156 of 512,
Redis 17 / 86 of 128, Jaeger 46 / 245 of 384. Highest sum at one moment, with two instances: 1,473.

### Not checked

k3d; Redis Cluster; the production lifetime of 5 minutes; B1 with two instances; a smaller number of changes over a longer freeze, to find B1's
exact limit; a database restored from a backup; a full disk; Safari, Firefox and screen readers.

The scripts run from `qa/`: `node exploratory/<name>.mjs [part …]`, `npx playwright test -c exploratory/playwright.config.ts`. `two-staleness.mjs` needs
`exploratory/two-instances.sh up` and then, so that app-2 can be asked directly on 31141, from the app's folder:

```bash
docker compose -p showcase-scaling-reads -f compose.yaml -f compose.two.yaml -f qa/exploratory/compose.direct.yaml --env-file .env up -d app-2
```

In run 1 `after-a-freeze.mjs` (B1), `two-staleness.mjs asleep` (B2), four tests of `mischief.spec.ts` (M1, M2, m3, m4) and three lines of `inputs.mjs`
(m1, m2) failed; since run 2 they pass.
