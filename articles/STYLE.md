# Writing style for articles

Read by the `module-article` skill before every outline and draft. Update this
file when Rakheen gives feedback on a draft (only with his OK), so the voice gets
sharper over time. Newest notes go at the bottom under "Feedback log".

## Voice

- **Warm and approachable.** A fellow engineer who is still learning, sharing what
  they built and what surprised them. Not a lecturer, not a know-it-all.
- Use "I" for what I built and found ("I expected the lock to be the slow one.
  It wasn't."). Use "we" when walking the reader through something together.
- Admit uncertainty and surprises honestly: "this tripped me up", "I didn't expect
  this", "I'm still not sure this is the best answer, but here's what the numbers say".
- Respect the reader's intelligence. Explain from first principles without talking down.
- No hype words ("blazing", "game-changer", "simply", "just", "obviously").
  Nothing is obvious the first time you see it.

## Pacing: nuggets, not an onslaught

- **One idea per section.** Each section should leave the reader with one thing
  they could explain to a colleague.
- Alternate between explanation and a breather: an analogy, a real-world story,
  a diagram, or the actual output of a failing test.
- Short paragraphs (2–4 sentences). Vary sentence length. White space is fine.
- Highlight the nuggets: a one-line bolded takeaway at the end of a section, or
  a short "The nugget" callout. At most one per section, or they stop standing out.
- End sections with a question or a small cliffhanger that pulls into the next one,
  when it's natural. Don't force it.

## Analogies and real-world examples

- **Analogies** only where the mechanism genuinely maps. Always say where the
  analogy breaks ("unlike a library hold slip, nobody tells you when a lease expires").
  One or two per post is plenty.
- **Real-world examples** break up the theory and show it matters: incidents,
  postmortems, engineering blog posts where a company hit or solved this problem.
  - They must be **real and linked**: postmortems, official engineering blogs,
    talks, papers.
  - Never invent or embellish an incident. If you can't find a source, leave the
    example out.
  - Summarise in your own words, with at most one short quote.

## What the article is about

- **Backend engineering, not Java.** The reader may use any language.
  - Lead with the language-neutral parts: the SQL, Redis commands, Kafka
    configuration, HTTP requests and responses, isolation levels, data layouts.
  - Show Java only when the point can't be made otherwise, keep it short, and link
    to the full file in the repo.
- **First principles:** start from what must be true for the system to be correct,
  then derive the approach. Never announce a solution before the reader feels the problem.
- **Evidence over assertion:** failing test output, measured numbers, `EXPLAIN`
  plans, Redis `INFO`, Kafka offsets, all taken from this repo. Note the hardware
  next to timings.

## Numbers from a laptop

Everything is measured in small local containers. That's fine, as long as the
article never pretends otherwise. In order of preference:

1. **Lead with counts that don't depend on hardware:** keys moved, rows
   scanned, WAL bytes, round trips per request, a leak gap, recall@k. These are
   the headline numbers. They'd be the same on a 64-core server. Counts that a
   race decides, that depend on how operations overlap in time (tickets
   oversold, retries per success, consumer lag), depend on the machine less
   than throughput does, but not zero: they are still good headlines, given
   with the setup, like a ratio. When a result has a worst case next to its
   mean (worst-query recall, the slowest shard), quote both: the mean hides
   the unlucky user.
2. **Present timings as ratios and curves, not absolute throughput.** "4× faster
   at low contention, 3× slower at high contention, crossing over at ~N
   concurrent buyers" teaches more than an absolute number. Ratios and crossover
   points can still shift with the relative cost of CPU, database and network,
   so name the setup they came from. Prefer a chart or table across a range
   (concurrency, added latency, data size) to a single point. Absolute req/s go
   in a small "on my machine" note.
3. **Name the setup, and say it's deliberately small.** CPU and memory limits,
   pool size, injected latency. Constraining resources so a bottleneck shows up
   clearly is a teaching choice, so say so.
4. **Explain the relationship that lets readers predict their own numbers**, e.g.
   a hot row's throughput is about 1 / lock-hold-time, so adding 2 ms of
   network round trip caps it near 500/s. Then show the measurement agreeing (or
   not, and why).
5. **Borrow scale from real sources, clearly labelled.** Published case studies
   and engineering blogs show what happens at production scale; link them. Keep
   our numbers and theirs visibly separate.
6. **Never extrapolate** a laptop number into a production claim.
7. **Reproducibility is the pitch:** "clone it, run one command, see 137 tickets
   sold on your own machine."
8. **Real-scale runs:** when a series has a cloud run (a large VM, or a managed
   service), show it next to the laptop run and talk about which *ratios* held.
   Label it with the instance type and date.

## Format

- Markdown with YAML frontmatter (see the skill for the fields).
- Diagrams in Mermaid (` ```mermaid ` blocks): sequence diagrams for races and
  timelines, flowcharts for decisions. 1–3 per post. Each one earns its place.
- Code blocks are labelled with a language (`sql`, `bash`, `redis`, `yaml`, `http`, `java`).
- Mermaid: no `;` inside sequence-diagram messages or notes. Mermaid reads it as the end of a statement and the
  diagram fails to render; use a comma or a dash.
- Length: **2,000–3,000 words** of prose per post. Code and diagrams don't count.
- Headings are plain and descriptive; avoid clickbait.

## Feedback log

<!-- Date - what Rakheen said - what changed in this guide -->

- 2026-12-11 - Agreed a PR #25 review point: retries and lag are timing-sensitive, not hardware-independent - "Numbers
  from a laptop" items 1 and 2 now say so, and ask for the setup next to ratios and crossovers.
- 2026-12-15 - Agreed two rules proposed while writing every module's series: no `;` in Mermaid sequence-diagram
  text (Format), and quote the worst case next to the mean (Numbers from a laptop, item 1).
