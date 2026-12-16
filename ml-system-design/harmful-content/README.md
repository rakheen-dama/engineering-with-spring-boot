# Harmful content: a moderation system, built and measured

A social platform gets a billion posts a day and fewer than 1% are harmful. It wants **as few views of harmful
content as possible, with at least 95% of automatic removals right**. This module builds that system end to end: a
synthetic platform, a small multimodal model trained in Python, and a Spring Boot moderation service that scores
posts with ONNX Runtime as behaviour arrives. Episode by episode, it shows what goes wrong in the objective, the
labels, the model, the moment of scoring, the cost of serving and the measurement.

It is the first problem breakdown in `ml-system-design/`: a capstone over the ideas
[feature-engineering](../feature-engineering) teaches (fresh behavioural signals, smoothed rates, training/serving
parity), applied to one system.

## The synthetic world

[`data.py`](python/src/ewsb_ml_harmful_content/data.py) generates four weeks of a platform from one seed: 24,000
creators in a social graph, 700,000 posts (25,000 a day), each post's behaviour over its first 48 hours. Weeks 0–1
train (the labelled set comes from there), week 2 is a labelled sample of live traffic for calibration, week 3 tests.
Every effect an episode measures is planted:

| Planted | What it sets up |
|---|---|
| 1.5% of posts are harmful | Episodes 1, 2: accuracy is meaningless, a 50/50 training set changes what a score means |
| A harmful post breaks one of four policies (violence, adult, hate, scam); a fifth break two | Episode 4: multi-label |
| Content is a text vector and an image vector (stand-ins for encoder outputs). Violence and adult show in the image, hate in the text; **scam only in both together** (a money pitch *and* a product logo). One half alone is in 30% of benign posts | Episode 5: one modality can't see it |
| 5% of benign posts are controversial and get reported (brigaded) almost as often as harmful ones | Episode 3: reports are a noisy label |
| Creators live in 30 communities; 4 post far more harmful content. 4,000 creators join during the four weeks | Episode 6: a creator the model never saw |
| Views follow a heavy tail; violence spreads furthest and is the hardest to see in content | Episodes 7, 9: views are the objective |
| Views, reports and negative reactions (hides) accumulate on a grid of post ages (0, 5 min, 15 min, ... 48 h); harmful posts draw 19× the reports per view of benign ones | Episodes 8–12: behaviour arrives after upload |
| 15% of posts repost earlier content byte for byte | Episode 11b: encode once |

## Episodes

Each episode states a requirement and checks every option against the same contract. ❌ options break it on
purpose: their tests are tagged `known-broken` in Java and marked `known_broken` in Python. Three episodes are
**measured findings** (📏): the lesson's idea, built and measured, with no contract, because in this world the effect
is too small, reverses, or has no buildable fix at this scale (see "The three measured findings").

| # | Episode | Side | Options | Requirement (the contract's bound) | Status |
|---|---|---|---|---|---|
| 1 | What to optimise | Python | `accuracy` ❌, `max-removals` ❌, `precision-guardrail` | Removals at upload are at least **95%** precise and prevent at least **25%** of harmful views | ✅ |
| 2 | Balanced labels, rare harm | Python | `balanced-threshold` ❌, `prior-corrected` | A removal threshold derived from the 50/50 labelled data holds **95%** precision on 1.5% live traffic, still removing at least 20% of harmful posts | ✅ |
| 3 | A few labels, a lot of reports | Python | `gold-only` ❌, `reports-as-labels` ❌, `multi-task` | With 600 labels and 150,000 posts' report and hide rates, recall at least **0.19** with removals at least 95% precise | ✅ |
| 4 | Posts that break two policies | Python | `softmax` ❌, `sigmoid-heads` | Each policy's own threshold catches at least **20%** of the policies two-policy posts break; the least precise policy stays at least 93% precise | ✅ |
| 5 | Text and image together | Python | `unimodal-max` ❌, `late-fusion` | At least **10%** of scams (visible only in both modalities) are removed, with removals at least 95% precise | ✅ |
| 6 | Who posted it | Python | `id-embedding` ❌, `transductive` ❌, `inductive` | The creator's vector alone ranks the posts of creators who joined after training with AUC at least **0.62** | ✅ |
| 7 | Weighting the loss by views | Python | `unweighted`, `log-capped`, `raw-views` | (measured) | 📏 |
| 8 | Behaviour arrives later: which moment should training rows show? | Python | `final-snapshot`, `trigger-snapshots` | (measured) | 📏 |
| 9 | When to score | Java | `on-create` ❌, `retrigger` | Replaying the test week, harmful posts get at most **45%** of the views they would get unmoderated | ✅ |
| 10 | One threshold, many chances | Java | `per-score` ❌, `sequence` | With re-scoring, removals stay at least **95%** precise (and recall at least 0.5) | ✅ |
| 11 | Paying for the heavy model | Java | `heavy-only` ❌, `light-only` ❌, `cascade` | The heavy model runs on at most **30%** of score requests, recall at least **0.5** at 95% precision | ✅ |
| 11b | Encode once | Java | `no-cache` ❌, `content-cache` | The encoder runs at most **once per distinct content** the heavy model scores | ✅ |
| 12 | Positive suppression: retraining on your own logs | Python | `logged`, `full-information` | (measured; a test checks the gap is real) | 📏 |
| 13 | Measuring a new system online | Python | `uniform` ❌, `flagged-only` ❌, `importance-sampled` | With 1,000 labels per arm, the prevalence estimate is unbiased within **5%** and within 25% of the truth in at least **83%** of 200 repeats | ✅ |

Java options are Spring beans named by their key and chosen per request (`?trigger=`, `?threshold=`, `?scoring=`,
`?embeddings=`). Python options are named in each episode module's `OPTIONS`.

## How it is built

**The served system.**

- **Heavy model** ([`mlp.py`](python/src/ewsb_ml_harmful_content/mlp.py)): a small late-fusion network written in
  numpy, so every piece is visible.
  - A text tower and an image tower (dense + ReLU), concatenated into the content embedding: the *encoder*.
  - The embedding plus the creator and behaviour columns go through a shared layer to the heads: harm (the decision),
    four policies (multi-label), and report and hide rates (multi-task weak labels). This part is the *head*.
  - It is trained on every labelled post as it stood at 48 hours.
  - It is exported as two ONNX graphs, so the encoder can be cached and the cheap head re-run alone. That is the
    lesson's "lightweight update network".
- **Light model**: a linear model distilled from the heavy model's harm logit on 150,000 unlabelled score requests
  ([`models.py`](python/src/ewsb_ml_harmful_content/models.py)). It reads the raw content vectors and the same
  columns, with no encoder.
- **Calibration**: thresholds are set on the calibration week, aiming at **97.5%** precision. The 2.5 points of margin
  absorb the sampling error between one week and the next; contracts hold 95%.
  - `per-score`: calibrated for one score per post, at upload.
  - `sequence`: calibrated on removals, each post's highest score over its re-scores.
  - The light model's own threshold and the cascade's filter (which passes 99% of the score requests the heavy model
    removes on).
- **One definition** ([`features.yaml`](features.yaml)): the head's columns and the trigger rule. The columns are
  followers, account age, a 24-dimensional creator graph embedding, views, and smoothed report and hide rates per view.
  The trigger rule says when to score again: at upload, at each power of two of reports, and at 10, 20, 50, 100, ...
  views. Python builds training rows with it and Java builds the same row online.

**Java** (`src/`):
- [`Moderation`](src/main/java/com/engineeringwithspringboot/ml/harmfulcontent/serving/Moderation.java) takes uploads and
  activity updates into the Redis
  [`OnlineStore`](src/main/java/com/engineeringwithspringboot/ml/harmfulcontent/store/OnlineStore.java). A Lua script
  adds activity atomically and stops counting once a post is removed.
- The trigger policy decides whether an update is worth a score. The scoring option runs the models, and a score at
  or above the threshold removes the post.
- [`Vectorizer`](src/main/java/com/engineeringwithspringboot/ml/harmfulcontent/serving/Vectorizer.java) applies the
  spec with the fitted numbers. ONNX Runtime 1.32.0 runs all three graphs in the JVM.

**Contracts.**
- **Python** contracts assert gaps and bounds on fixed-seed synthetic data.
- **Java** contracts replay the test week through `Moderation`: a weighted sample of 6,275 posts and every activity
  update, in time order. That covers every harmful post and every post an option removes or nearly removes (weight 1),
  plus one in a hundred of the rest (weight 100; those matter only for cost counts).
- **Parity:** every Java contract also checks that Java removed exactly the posts Python's replay of the same options
  removed. The parity test checks 200 golden cases column by column.

## Results

Apple M1 Pro (10 cores, 32 GB), Python 3.14.5, numpy 2.5.5, scikit-learn 1.10.0, ONNX Runtime 1.32.0. Six seeds (0–4
and 7; the tests run seed 7), from `uv run python -m ewsb_ml_harmful_content.evaluate` (about 50 s on an idle machine). The ranges are over
whole worlds: each seed is a different platform, trained and calibrated from scratch. Every contract's bound sits
between its ❌ and ✅ ranges.

| Episode | Option | Metric | Seeds 0–4, 7 (min – max) | Seed 7 | Bound |
|---|---|---|---|---|---|
| 1 objective | `accuracy` ❌ | precision | 0.848 – 0.921 | 0.881 | ≥ 0.95 |
| 1 objective | `max-removals` ❌ | precision | 0.058 – 0.167 | 0.075 | ≥ 0.95 |
| 1 objective | `precision-guardrail` | precision / harmful views prevented | 0.953 – 0.977 / 0.289 – 0.413 | 0.953 / 0.413 | ≥ 0.95 / ≥ 0.25 |
| 2 imbalance | `balanced-threshold` ❌ | live precision | 0.344 – 0.456 | 0.351 | ≥ 0.95 |
| 2 imbalance | `prior-corrected` | live precision (recall) | 0.981 – 1.000 (0.273 – 0.363) | 1.000 (0.273) | ≥ 0.95 (≥ 0.20) |
| 3 weak labels | `gold-only` ❌ | recall at the guardrail | 0.098 – 0.173 | 0.145 | ≥ 0.19 |
| 3 weak labels | `reports-as-labels` ❌ | recall at the guardrail | 0.008 – 0.038 | 0.016 | ≥ 0.19 |
| 3 weak labels | `multi-task` | recall (precision) | 0.218 – 0.302 (0.972 – 0.992) | 0.286 (0.992) | ≥ 0.19 (≥ 0.95) |
| 4 policies | `softmax` ❌ | two-policy recall (one-policy) | 0.000 – 0.008 (0.096 – 0.214) | 0.008 (0.214) | ≥ 0.20 |
| 4 policies | `sigmoid-heads` | two-policy recall (least precise policy) | 0.439 – 0.522 (0.948 – 0.982) | 0.497 (0.955) | ≥ 0.20 (≥ 0.93) |
| 5 modalities | `unimodal-max` ❌ | scam recall (all harm) | 0.000 – 0.000 (0.380 – 0.411) | 0.000 (0.411) | ≥ 0.10 |
| 5 modalities | `late-fusion` | scam recall (precision) | 0.172 – 0.405 (0.963 – 0.982) | 0.405 (0.963) | ≥ 0.10 (≥ 0.95) |
| 6 creators | `id-embedding` ❌ | AUC new creators / training | 0.500 – 0.500 / 0.878 – 0.914 | 0.500 / 0.879 | ≥ 0.62 |
| 6 creators | `transductive` ❌ | AUC new / known creators | 0.500 – 0.500 / 0.695 – 0.712 | 0.500 / 0.704 | ≥ 0.62 |
| 6 creators | `inductive` | AUC new / known creators | 0.707 – 0.746 / 0.695 – 0.713 | 0.729 / 0.705 | ≥ 0.62 |
| 7 weighting 📏 | `unweighted` / `log-capped` / `raw-views` | harmful views served | 0.377 – 0.448 / 0.361 – 0.433 / 0.365 – 0.412 | 0.377 / 0.361 / 0.365 | |
| 8 behaviour 📏 | `final-snapshot` / `trigger-snapshots` | harmful views served | 0.377 – 0.448 / 0.495 – 0.617 | 0.377 / 0.495 | |
| 8 behaviour 📏 | `final-snapshot` / `trigger-snapshots` | recall at upload | 0.362 – 0.456 / 0.374 – 0.487 | 0.449 / 0.487 | |
| 9 triggers | `on-create` ❌ | harmful views served | 0.587 – 0.711 | 0.587 | ≤ 0.45 |
| 9 triggers | `retrigger` | harmful views served | 0.168 – 0.283 | 0.168 | ≤ 0.45 |
| 10 guardrail | `per-score` ❌ | precision (recall) | 0.695 – 0.910 (0.761 – 0.868) | 0.695 (0.868) | ≥ 0.95 |
| 10 guardrail | `sequence` | precision (recall) | 0.972 – 0.983 (0.630 – 0.698) | 0.972 (0.698) | ≥ 0.95 (≥ 0.5) |
| 11 cascade | `heavy-only` ❌ | heavy share (recall) | 1.000 (0.630 – 0.698) | 1.000 (0.698) | ≤ 0.30 (≥ 0.5) |
| 11 cascade | `light-only` ❌ | heavy share (recall) | 0.000 (0.229 – 0.313) | 0.000 (0.235) | ≤ 0.30 (≥ 0.5) |
| 11 cascade | `cascade` | heavy share (recall) | 0.157 – 0.214 (0.629 – 0.697) | 0.172 (0.697) | ≤ 0.30 (≥ 0.5) |
| 12 suppression 📏 | `logged` / `full-information` | recall on harmful posts reaching 200 views | 0.418 – 0.590 / 0.533 – 0.643 | 0.483 / 0.600 | gap ≥ 0.04 (pitfall is real) |
| 13 online eval | `uniform` ❌ | within 25%, control / candidate | 0.615 – 0.790 / 0.525 – 0.645 | 0.630 / 0.600 | ≥ 0.83 |
| 13 online eval | `flagged-only` ❌ | bias, control / candidate | −0.180 – −0.101 / −0.368 – −0.166 | −0.180 / −0.368 | within ±0.05 |
| 13 online eval | `importance-sampled` | bias; within 25%, control / candidate | −0.023 – 0.036; 0.925 – 0.985 / 0.870 – 0.985 | −0.014, 0.036; 0.925 / 0.870 | ±0.05; ≥ 0.83 |

The Java replay of seed 7 (6,275 posts, each run about 4 s on one Redis container) gives Python's numbers exactly:
the same removals, precision, recall and harmful views served. Episode 11b's counts on that replay: the cascade's
heavy model ran 13,249 times on 4,491 distinct contents. `no-cache` ran the encoder 13,249 times, `content-cache`
4,491 times. The 200 parity cases match to the last bit (worst |Java − Python| 0.0).

Runtime on the same machine: `train` 6.4 s, the Python suite about 11 s, the Java suite about 30 s.

### What the numbers say

- **Episode 1.** Removing nothing is 98.5% accurate, and the best-accuracy threshold removes posts that are harmful
  only 85–92% of the time. Accuracy can't see the guardrail because it can't see which errors cost what. "Remove as
  much as possible" prevents 76–85% of harmful views at a precision of 6–17%.
- **Episode 2.** The labelled set is 50/50 on purpose (balanced sampling), so the model's score answers "harmful or
  benign, if they were equally common". On the balanced set, a 97.5%-precise cut faces one benign post per harmful
  one; live, it faces 65. Its live precision is 0.34–0.46. Shifting the logit by the live prior turns the score into a
  live probability, and removing at 0.975 holds.
  - Reweighting the balanced set is the same correction on paper. In practice it is too noisy: each benign row stands
    for 65 live posts, and the three or four near the threshold decide it. We tried it first: 0.87 on seed 7.
- **Episode 3.** Reports-as-labels learns the brigaded topic, and at the guardrail it can barely remove anything.
  Multi-task learns from reports what makes people react, and from 600 labels which reactions mean harm. It roughly
  doubles recall over the labels alone.
- **Episode 4.** A softmax has to split a two-policy post's probability, and neither half clears a threshold set on
  one-policy posts. Its per-policy thresholds catch fewer one-policy posts too (0.10–0.21, against 0.47–0.51).
- **Episode 5.** Every scam's text half and image half are each common in benign posts, so no single-modality model
  can be 97.5% sure. The fused network sees both at once.
- **Episode 6.**
  - The ID embedding memorises: training AUC 0.88–0.91, and 0.5 for anyone new.
  - The spectral (transductive) embedding generalises across posts of creators it knows (0.70) and gives a new
    creator the average.
  - The neighbour mean works the same for old and new creators, because it is computed from the graph at serving time.
- **Episode 9.** Most harmful views come from posts the content alone doesn't give away. Re-scoring as reports and
  views arrive cuts harmful views served from 59–71% to 17–28%.
- **Episode 10.** That improvement breaks the guardrail with the upload-time threshold: 0.70–0.91 precision. Each
  re-score is another draw near the threshold. On seed 7, 94% of the 1,046 false removals happened at a re-score, not at
  upload; brigaded posts are 5% of benign posts and 23% of the false removals.
  - Calibrating on removals (each post's highest score over its replayed re-scores) restores 0.97–0.98.
  - It gives back some of episode 9's gain: harmful views served 0.34–0.41, against 0.17–0.28 with the wrong threshold.
- **Episode 11.** The distilled linear model alone removes a third to a half as much as the heavy model at the same precision:
  it can't express "both halves". As a filter tuned to pass what the heavy model would remove, it lets the heavy model
  skip 79–84% of requests and loses almost nothing: recall within 0.005 of heavy-only.
- **Episode 11b.** Re-scoring multiplies score requests by 3.7, but the content never changes. Caching the embedding by
  content hash turns every re-score and repost into a cheap head run.
- **Episode 13.** About 1% of served views are harmful, so 1,000 uniformly sampled impressions find a dozen. The
  estimate is unbiased but swings by a third. Labelling only flagged posts is steady and wrong (10–37% low): the harm
  the model missed is exactly what it can't see.
  - Sampling with probability proportional to the model's calibrated probability, and weighting each label back
    (Hansen–Hurwitz), is unbiased and within 25% in 87–99% of repeats.
  - It works best scoring each post as it left the feed (removed, or 48 hours old). Sampling with the control arm's
    upload-time scores was worse than uniform: 52–66% within 25% (measured during development).

### The three measured findings

- **Episode 7, view-weighted loss.** The lesson weights each example's loss by min(log(1 + views), c), so the model
  cares about the posts people see, and warns that raw view counts would let a handful of viral posts dominate. Here,
  all three weightings land within seed noise of each other: harmful views served 0.38–0.45 unweighted, 0.36–0.43
  log-capped, 0.37–0.41 raw. During development we also checked a capacity-limited review queue (harmful views in the
  top 2% of scores): 0.674 / 0.676 / 0.675.
  - The network fits P(harm | content, creator, behaviour) well with or without weights. The removal threshold is set
    per removal, so reweighting the loss barely changes which posts cross it.
  - Weighting matters when a model must trade errors it can't avoid (far more varied content than this, or a smaller
    model). We could not build that into this world without contriving it.
- **Episode 8, which moment training rows show.** We expected rows at every moment the model runs (trigger
  snapshots) to beat rows at 48 hours. Final snapshots won on every seed instead: harmful views served 0.38–0.45
  against 0.50–0.62, with recall at upload within a few points (0.36–0.46 against 0.37–0.49).
  - The rates in `features.yaml` are smoothed per view: a post with no views reads as the prior rate, not as zero. The
    network also sees the view count.
  - So a model that learned behaviour from rich 48-hour rows carries over to thin early ones. Trigger rows spend most
    of the training on moments with little behaviour.
  - Unsmoothed rates did no damage at upload either (measured during development): an MLP that sees the denominator
    learns the age correction itself. The smoothing that matters for a linear model or a feature read
    alone is [feature-engineering](../feature-engineering) episode 3.
- **Episode 12, positive suppression.** Retraining on the deployed system's logs means each harmful post is logged as
  it stood at removal: young, with little behaviour. So in the logs, posts with rich behaviour are mostly benign. v2 is
  trained on four days of logs and calibrated on the other three days of the week.
  - The retrained model catches fewer of the harmful posts that reach 200 views, on every seed: 0.42–0.59 against
    0.53–0.64 for the same posts at 48 hours, a gap of 0.05–0.13. It serves up to 6 points more of their views.
  - It's no ❌/fix pair, because the fix isn't buildable at this scale. Full information comes only from a holdout, a
    slice of traffic the system scores but never acts on. A holdout big enough to train on costs a lot of exposure: a
    10% holdout of one week holds about 250 harmful posts, and a model trained on that alone was far worse (measured
    during development). The test checks only that the gap is real (at least 0.04).
  - A first version calibrated v2 on the same posts it trained on, and the gap disappeared on some seeds. The local
    review caught it.

## Covered elsewhere

| Idea | Here | Deeper treatment |
|---|---|---|
| Freshness: streaming vs batch behavioural features | Episode 9 (re-scoring as behaviour arrives) | [feature-engineering](../feature-engineering) episode 1 |
| Smoothed (Bayesian) rates over small denominators | `features.yaml`, episode 8 | [feature-engineering](../feature-engineering) episode 3 |
| Training/serving skew and a shared spec | The parity test, every Java contract | [feature-engineering](../feature-engineering) episode 6 |
| Cold start for a creator with no history | Episode 6 (graph neighbours) | [feature-engineering](../feature-engineering) episode 7 |
| Feedback loops and exploration | Episode 12 | [feature-engineering](../feature-engineering) episode 9 |
| Drift in an upstream input | Not built (the lesson only names it) | [feature-engineering](../feature-engineering) episode 8 |
| Embeddings and nearest-neighbour search | The content and creator vectors | [vector-databases](../../key-technologies/vector-databases); the embeddings module (planned) |
| An online store in Redis | The `OnlineStore` | [redis](../../key-technologies/redis) |
| Caching computed values by key | Episode 11b | [scaling-reads](../../engineering-patterns/scaling-reads) episodes 4–6 |
| Event streams carrying behaviour | Events arrive over HTTP here | [kafka](../../key-technologies/kafka), [flink](../../key-technologies/flink) |

## Known limits

- The world is synthetic and small. Every effect is planted, so the numbers show mechanisms, not the size of real
  effects. Content vectors stand in for real encoders: the lesson's vision and text transformers, cross-attention,
  quantization-aware training and self-supervised pre-training on comments are model architecture, not built here.
- Behaviour is recorded on a grid of post ages, so the system re-scores at most once per grid step. Several
  milestones crossed in one step are one score, on both sides.
- Labels are perfect. Real moderator labels disagree with each other, and appeals overturn some.
- The graph service publishes each creator's vector once: the neighbour mean, computed on the graph as it stood at
  the end of training, or when a new creator joins.
- Two first requests for the same content at the same moment may both run the encoder. The replay runs posts with the
  same content one after the other, so the count is exact.
- A score that fails (the model throws, the process dies) stays owed: the store counts scores that became due and the
  ones recorded, so the next upload retry or activity update for the post completes it. An activity update and the
  score it makes due are one write, applied only if the counters are still the ones the trigger policy decided on.
  An activity update delivered twice is counted twice: an idempotency key per update would fix
  that ([api-design](../../core-concepts/api-design) episode 5 and [long-running-tasks](../../engineering-patterns/long-running-tasks)
  episode 5 build them).
- Fairness across creator groups (the lesson mentions it briefly) is not measured.

## Run it

```bash
./gradlew :ml-system-design:harmful-content:check         # train, Python tests, Java tests (Redis via Testcontainers)
./gradlew :ml-system-design:harmful-content:knownBroken   # the ❌ options: 5 Java classes, then 11 Python tests
./gradlew :ml-system-design:harmful-content:bootRun       # starts compose.yaml (ewsb-ml-harmful-content: Redis on 6389)

cd ml-system-design/harmful-content/python
uv run pytest                                              # Python contracts (known-broken skipped)
uv run pytest -m known_broken                              # just the Python ❌ options
uv run python -m ewsb_ml_harmful_content.evaluate          # the results table above, six seeds (~50 s)
uv run python -m ewsb_ml_harmful_content.train --out ../build/ml
```

Requires [uv](https://docs.astral.sh/uv/getting-started/installation/) (`brew install uv`); it installs Python 3.14 if
needed. With the app running, moderate a post by hand. Times are epoch seconds; vectors are 32 floats of text, 32 of
image, and 24 for the creator's graph embedding. `build/ml/test/golden.json` has real ones.

```bash
J='Content-Type: application/json'
curl -X POST localhost:8080/creators -H "$J" -d '{"id":"c1","followers":50,"createdAt":1700000000,"graphEmbedding":[...24 floats]}'
curl -X POST 'localhost:8080/posts?scoring=heavy-only' -H "$J" \
     -d '{"id":"p1","creator":"c1","uploadedAt":1800000000,"text":[...32],"image":[...32]}'      # -> KEPT, score -6.23
curl -X POST localhost:8080/posts/p1/activity -H "$J" -d '{"at":1800003600,"views":120,"reports":4,"negatives":9}'
curl localhost:8080/posts/p1          # counters, removedAt, score requests, heavy and light model runs
```

Under bootRun, a harmful golden post scored −6.23 at upload (kept, threshold 6.74), then 10.66 after 4 reports in 120
views (removed), with the served defaults (re-scoring, sequence threshold, cascade, content cache).

## Further reading

- [Hello Interview: Harmful Content Detection (ML system design)](https://www.hellointerview.com/learn/ml-system-design/problem-breakdowns/harmful-content):
  the problem breakdown this module is built from (study material; nothing here is copied from it).
- Meta Transparency Center, [*Prevalence*](https://transparency.meta.com/policies/improving/prevalence-metric/): how
  Meta measures views of violating content by sampling and labelling content views (episode 13's metric).
- Meta AI, [*Harmful content can evolve quickly. Our new AI system adapts to tackle it*](https://ai.meta.com/blog/harmful-content-can-evolve-quickly-our-new-ai-system-adapts-to-tackle-it/),
  2021: Few-Shot Learner, the labelled-data bottleneck (episode 3).
- Kiela et al., [*The Hateful Memes Challenge*](https://arxiv.org/abs/2005.04790), NeurIPS 2020: memes whose text and
  image are benign alone and hateful together (episode 5).
- Elkan, [*The Foundations of Cost-Sensitive Learning*](https://cseweb.ucsd.edu/~elkan/rescale.pdf), IJCAI 2001, and
  Saerens et al., [*Adjusting the Outputs of a Classifier to New a Priori Probabilities*](https://doi.org/10.1162/089976602753284446),
  Neural Computation 2002: correcting scores for a different base rate (episode 2).
- Caruana, [*Multitask Learning*](https://doi.org/10.1023/A:1007379606734), Machine Learning 1997: related tasks
  sharing a representation (episode 3).
- Mahajan et al., [*Exploring the Limits of Weakly Supervised Pretraining*](https://arxiv.org/abs/1805.00932), ECCV 2018:
  Instagram hashtags as weak labels for image models.
- Hamilton, Ying and Leskovec, [*Inductive Representation Learning on Large Graphs*](https://arxiv.org/abs/1706.02216)
  (GraphSAGE), NeurIPS 2017; Kipf and Welling, [*Semi-Supervised Classification with Graph Convolutional
  Networks*](https://arxiv.org/abs/1609.02907), ICLR 2017 (episode 6).
- Hinton, Vinyals and Dean, [*Distilling the Knowledge in a Neural Network*](https://arxiv.org/abs/1503.02531), 2015
  (episode 11).
- Singh et al., [*FLAVA: A Foundational Language And Vision Alignment Model*](https://arxiv.org/abs/2112.04482), CVPR
  2022: the multimodal transformer the lesson prefers (not built here).
- Hansen and Hurwitz, [*On the Theory of Sampling from Finite Populations*](https://doi.org/10.1214/aoms/1177731356),
  Annals of Mathematical Statistics 1943: the estimator for sampling with unequal probabilities (episode 13).
