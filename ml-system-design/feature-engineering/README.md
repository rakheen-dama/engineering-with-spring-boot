# Feature engineering: getting signal to a model, honestly

A model is only as good as the numbers it is handed, and those numbers are produced twice: once offline, from
history, to train it, and again online, in the request path, to serve it. This module builds both halves for one
small model and shows, episode by episode, the ways those numbers go wrong: stale, badly shaped, leaky, computed
two different ways, missing, drifting, self-reinforcing or gamed.

The question is a trust-and-safety one: **an hour after a short video is uploaded, will moderators take it down?**
Python generates a synthetic platform, builds the training table and trains a logistic regression. Spring Boot
serves it: Redis holds the online features, ONNX Runtime runs the exported model inside the JVM, and one file,
[`features.yaml`](features.yaml), defines every feature for both languages.

## The synthetic world

[`data.py`](python/src/ewsb_ml_feature_engineering/data.py) generates a month of a short-video platform from one
seed: 25,000 creators, 60,000 posts, about 1.5 million view and report events, and a moderator decision on every
post 6–24 hours after upload. Posts from the first three weeks train; the last week tests. Each effect an episode
measures is planted, so it is known and controlled:

| Planted | What it sets up |
|---|---|
| Harm falls log-linearly with followers (a power-law count) and with account age | Episode 2: raw counts vs log-scaling |
| Harm peaks at 02:00 UTC and bottoms out in the afternoon | Episode 2: a non-monotonic number needs buckets |
| Viewers report harmful posts 5% of views, benign ones 1%; the median post has 8 views in its first hour | Episode 3: rates over small denominators |
| A spam ring of 5% of accounts shares 30 devices; everyone else has their own | Episodes 4 and 10: a long-tail ID, a network signal |
| A creator's first post is riskier, whatever the account's age (the ring buys aged accounts) | Episode 7: no history is not average history |
| Lifetime totals and every moderator decision exist after the decision time | Episode 5: leakage |
| An upstream classifier's `content_score` arrives with each upload | Episodes 8 and 10: drift and attack |

Episode 9 has its own small world (a new topic the first model has never seen), described with it.

## Episodes

Each episode states a requirement and checks every option against the same contract. ❌ options break it on
purpose: their tests are tagged `known-broken` in Java and marked `known_broken` in Python.

| # | Episode | Side | Options | Requirement (the contract's bound) | Status |
|---|---|---|---|---|---|
| 1 | Freshness tiers | Java | `daily-batch` ❌, `streaming` | A borderline post (score ~0.01) starts drawing reports at 02:00; last night's batch ran at 00:00. At most **20 views** are served after the first report (simulated clock, one view a minute) | ✅ |
| 2 | Numbers a linear model can use | Python | `raw` ❌, `log-standardized` ❌, `bucketed-hour` | With the static signals (followers, account age, upload hour), test AUC within **0.005** of the planted logit's AUC | ✅ |
| 3 | Rates over small denominators | Python | `raw-rate` ❌, `smoothed-rate` | Ranking test posts by the first hour's report rate alone, AUC **≥ 0.68** | ✅ |
| 4 | A long-tail ID | Python | `vocab` ❌, `hashed` | The device table fits **4,096 rows** (under a third of the devices seen) and loses at most **0.05 AUC** against one row per device. Collisions match the birthday bound within 0.01 | ✅ |
| 5 | Leakage | Python | `all-time` ❌, `point-in-time` | Offline test AUC within **0.02** of the same model's AUC on inputs as the server sees them at T | ✅ |
| 6 | Training/serving skew | both | `duplicated` ❌, `shared-spec` | 200 golden cases exported by Python, replayed into Redis and scored through the online path and ONNX: every score within **1e-5** of Python's | ✅ |
| 7 | Cold start | both | `mean-impute` ❌, `missing-sentinel` | On posts whose creator has no decided post yet, predicted takedown rate within **10%** (relative) of the observed rate. Java serves a newcomer as missing, like training did | ✅ |
| 8 | Drift | Java | `unguarded` ❌, `guarded` | Halfway through a test week of traffic, the upstream classifier starts reporting percentages (31.0 for 0.31). Afterwards the flag rate stays within **1.5×** of before; the guard trips within **100** values of the change and never on clean traffic. Checked on six traffic sets: the served model's world (seed 7) and five others (seeds 0–4) | ✅ |
| 9 | Feedback loop | Python | `reviewed-only` ❌, `explore-ipw` | After 5 rounds of retraining on its own moderators' reviews, the model flags **≥ 35%** of a new topic's harmful posts | ✅ |
| 10 | Features an attacker controls | Python | `content-only` ❌, `mixed-groups` | When the spam ring makes its content score look benign, test AUC drops by at most **0.08** | ✅ |

Java options are Spring beans named by their key and chosen per request (`?source=`, `?features=`, `?guard=`).
Python options are named in each episode module's `OPTIONS`.

## How it is built

**Two halves, one definition.** [`features.yaml`](features.yaml) lists the inputs (what the online store reads
for a post at time T: fields, window counts, a decayed count, the creator's record, accounts per device) and the
features (transform, smoothed rate, buckets, standardization, missing rule), plus the conventions both sides
follow (a one-hour window at T holds events with T − 3600 < ts ≤ T, and so on). Nothing fitted is written there:
`train` fits the smoothing priors, means and standard deviations on training rows and exports them in
`feature_params.json`, next to the model and a copy of the spec.

- **Python** (`python/`, a [uv](https://docs.astral.sh/uv/) project, Python 3.14): `features.inputs_as_of` computes
  point-in-time inputs from the event log for every post at once (numpy), `features.columns` applies the spec.
  [`train.py`](python/src/ewsb_ml_feature_engineering/train.py) fits the served model (scikit-learn
  `LogisticRegression`), exports it with skl2onnx, and writes the golden cases and a week of traffic for Java's
  tests. One module per Python episode (`encodings`, `rates`, `hashing`, `leakage`, `coldstart`, `feedback`,
  `adversarial`).
- **Java** (`src/`): [`OnlineStore`](src/main/java/com/engineeringwithspringboot/ml/featureengineering/store/OnlineStore.java)
  takes writes as they happen (creators, posts, views, reports, decisions) and reads a post's inputs as of T: window
  counts are `ZCOUNT` over a sorted set of event times, the decayed count is a Lua script that decays the stored
  value to each event's time and adds 1. [`Vectorizer`](src/main/java/com/engineeringwithspringboot/ml/featureengineering/serving/Vectorizer.java)
  applies the spec with the fitted numbers; nothing in it is specific to a feature.
  [`TakedownModel`](src/main/java/com/engineeringwithspringboot/ml/featureengineering/model/TakedownModel.java) runs
  the ONNX model with ONNX Runtime 1.32.0.
- **Gradle** (`ewsb.python-ml`, this repo's convention plugin for ML modules): `pythonSync` (`uv sync --frozen`),
  `train` (cacheable; Java's `processResources` and tests depend on it, so Java always tests the artifacts Python just
  built), `pythonTest` (part of `check`) and `pythonKnownBroken` (runs after `knownBroken`). CI's
  `check-known-broken.py` reads both languages' JUnit XML.

**The model.** Logistic regression on 16 columns, the same model in every episode. With a linear model the
encoding choices show; trees would hide most of them. It scores test-week posts with AUC 0.970, and flags the top
10% of training scores (threshold 0.661).

**Contracts.** Python contracts assert gaps and bounds on fixed-seed synthetic data, never exact scores. Each
episode also has a passing test that the pitfall is real (for example, the leak flatters offline AUC by at least
0.15), so a ❌ demo can't quietly shrink into a pass. Java contracts count: views served, flags, scores against the
golden file.

## Results

Apple M1 Pro (10 cores, 32 GB), Python 3.14.5, numpy 2.5.5, scikit-learn 1.10.0. Six seeds (0–4 and 7; the tests
run seed 7), from `uv run python -m ewsb_ml_feature_engineering.evaluate`. Thresholds sit between the ranges with a
margin.

| Episode | Option | Metric | Seeds 0–4, 7 (min – max) | Seed 7 | Bound |
|---|---|---|---|---|---|
| served model | | test AUC | 0.969 – 0.973 | 0.970 | |
| 2 scalars | `raw` ❌ | AUC − planted logit's AUC | −0.109 – −0.088 | −0.088 | ≥ −0.005 |
| 2 scalars | `log-standardized` ❌ | AUC − planted logit's AUC | −0.029 – −0.019 | −0.020 | ≥ −0.005 |
| 2 scalars | `bucketed-hour` | AUC − planted logit's AUC | +0.005 – +0.007 | +0.007 | ≥ −0.005 |
| 3 rates | `raw-rate` ❌ | AUC of the rate alone | 0.549 – 0.569 | 0.569 | ≥ 0.68 |
| 3 rates | `smoothed-rate` | AUC of the rate alone | 0.723 – 0.734 | 0.733 | ≥ 0.68 |
| 3 rates | both | precision@100 | 0.58 – 0.71 (raw), 0.63 – 0.71 (smoothed) | 0.63, 0.64 | (reported) |
| 4 sparse IDs | `vocab` ❌ | rows | 13,408 – 13,687 | 13,478 | ≤ 4,096 |
| 4 sparse IDs | `hashed` | AUC − vocab | −0.034 – −0.026 | −0.026 | ≥ −0.05 |
| 4 sparse IDs | `hashed` | collision share − predicted | −0.002 – +0.001 | −0.001 | ± 0.01 |
| 5 leakage | `all-time` ❌ | offline / replay AUC | 1.000 / 0.715 – 0.740 | 1.000 / 0.722 | gap ≤ 0.02 |
| 5 leakage | `point-in-time` | offline / replay AUC | 0.969 – 0.973, equal | 0.970 / 0.970 | gap ≤ 0.02 |
| 7 cold start | `mean-impute` ❌ | cold slice predicted / observed − 1 | −0.200 – −0.131 | −0.159 | ± 0.10 |
| 7 cold start | `missing-sentinel` | cold slice predicted / observed − 1 | −0.018 – +0.066 | +0.039 | ± 0.10 |
| 7 cold start | `mean-impute` / `missing-sentinel` | recall, cold slice | 0.64 – 0.69 / 0.73 – 0.78 | 0.65 / 0.75 | (gap ≥ 0.05) |
| 7 cold start | `mean-impute` / `missing-sentinel` | recall, everyone else | 0.72 – 0.75 / 0.63 – 0.67 | 0.74 / 0.65 | (reported) |
| 9 feedback | `reviewed-only` ❌ | new-topic recall after 5 rounds | 0.050 – 0.081 | 0.081 | ≥ 0.35 |
| 9 feedback | `explore-ipw` | new-topic recall after 5 rounds | 0.476 – 0.589 | 0.589 | ≥ 0.35 |
| 9 feedback | `reviewed-only` / `explore-ipw` | known-topic recall | 0.74 – 0.77 / 0.58 – 0.64 | 0.77 / 0.59 | (reported) |
| 10 adversarial | `content-only` ❌ | AUC drop under attack | 0.253 – 0.271 | 0.261 | ≤ 0.08 |
| 10 adversarial | `mixed-groups` | AUC drop under attack | 0.052 – 0.057 | 0.052 | ≤ 0.08 |

Episode 4's table size against AUC (seeds 0, 1, 2; AUC minus the one-row-per-device vocabulary's):

| Rows | 256 | 1,024 | 4,096 | 8,192 | 16,384 | 32,768 | 65,536 |
|---|---|---|---|---|---|---|---|
| AUC − vocab | −0.072 – −0.082 | −0.044 – −0.052 | −0.033 – −0.034 | −0.021 – −0.025 | −0.013 – −0.016 | −0.007 – −0.008 | −0.003 – −0.004 |

The Java episodes are deterministic (fixed traffic, simulated clock), so one run is the result. Episode 8 runs on
six traffic sets, the served model's own world (seed 7) and five others (seeds 0–4, `traffic-sweep.json`):

| Episode | Option | Result |
|---|---|---|
| 1 freshness | `streaming` | flagged 10 minutes after the first report: **10** views served after it |
| 1 freshness | `daily-batch` ❌ | never flagged in 24 h: **1,200** views served after the first report |
| 6 skew | `shared-spec` | max \|Java − Python\| **0.0** over 200 cases; Redis inputs equal Python's to 1e-9 |
| 6 skew | `duplicated` ❌ | worst case off by **0.64**; **17 of 200** flag decisions flip |
| 7 cold start | `shared-spec` | all 40+ newcomer cases served with the missing indicator set, scores within 1e-5 |
| 8 drift | `unguarded` ❌ | seed 7: flagged **8.6%** of posts before the unit change, **99.9%** after; across the six sets 99.7–100% after, **10.7–13.4×** before |
| 8 drift | `guarded` | seed 7: **8.6%** before, **8.4%** after. Across the six sets the ratio after/before is **0.84–1.16×** (bound 1.5×); the guard tripped **55–70** values after the change (bound 100; PSI 8.3 against a 0.25 threshold), never on clean traffic |

Runtime on the same machine: `train` 2.5 s, the Python suite 1.7 s, the Java suite about 12 s (one Redis container).

### What the numbers say

- **Episode 1.** Streaming isn't better because it is newer; it's better for this signal. A batch can only see
  what happened before it ran, and a one-hour window computed at midnight says nothing about 02:00. For a post the
  model is already sure about, freshness barely matters. It matters for borderline posts, where a few reports decide.
- **Episode 2.** With a linear model, a follower count spanning 0 to millions is dominated by its largest values:
  log-scaling recovers 0.07–0.08 AUC. The hour needs buckets: one slope can't say "high at night, low in the
  afternoon". Bucketed beats the planted logit slightly because low follower counts also point at the spam ring.
- **Episode 3.** Smoothing doesn't change the very top of the list much: both rankings put lucky small posts there
  (precision@100 overlaps). What it fixes is everything below: zero reports on 3 views and zero on 300 views are not
  the same evidence, and a raw rate scores both 0.
- **Episode 4.** Hashing buys a fixed-size table, not free accuracy. What the long tail loses is per-account memory:
  here a device is an account, and a shared row blurs accounts together. The ring's devices, each with hundreds of
  posts, still dominate their rows. Getting within 0.01 of the vocabulary takes 32,768 rows, more than the
  vocabulary has: at this scale the vocabulary is affordable. The trick pays when the ID space keeps growing.
- **Episode 5.** The leaky model isn't just flattered offline (AUC 1.000). When served, it is far worse than the honest
  model (0.72 vs 0.97), because it learned to lean on numbers that look different at T.
- **Episode 7.** The cost of the fix, at a fixed review capacity (the top 10%): the indicator moves review slots to
  newcomers, whose takedown rate is higher, so recall on everyone else drops from about 0.74 to 0.65. That's the
  right trade if newcomers really are riskier, which is what the model learned.
- **Episode 8.** The guard doesn't make the model right about the new scale; it stops using the input. That works
  because training dropped the content score at random 5% of the time (`train_dropout`), so the model knows what
  "absent" means. Without that, serving an input as missing would be a new kind of skew.
- **Episode 9.** Exploration has a cost: a fifth of the review budget goes to random posts, and known-topic recall
  falls from about 0.76 to 0.60. The new topic's recall can't go much above one half here: inside it, nothing tells
  harmful posts from benign ones, so labels teach the model the topic is risky, not which of its posts are.
- **Episode 10.** Offline, the content score alone looks strong (AUC 0.92). Under attack it drops to 0.66. The mixed
  model still loses about 0.05 because it leans on content too; signals the ring would have to pay to fake
  (behaviour, shared devices) carry the rest.

## Covered elsewhere

Every idea the lesson teaches that can be shown has an episode here. These modules go deeper on the machinery:

| Idea | Here | Deeper treatment |
|---|---|---|
| Windowed and decayed counts over an event stream | Episode 1 (Redis sorted sets, a Lua decayed counter) | [flink](../../key-technologies/flink) episodes 1, 3, 5 (tumbling/sliding windows, event time, late data); [redis](../../key-technologies/redis) episode 6 (sliding windows) |
| An online store in Redis | Episodes 1, 6 | [redis](../../key-technologies/redis) |
| Feeding features from a database's change stream | Not built (events are written directly) | [change-data-capture](../../key-technologies/change-data-capture) |
| Embeddings and nearest-neighbour search | Not built | [vector-databases](../../key-technologies/vector-databases); the next ML module, embeddings |
| Learned embedding tables, sequence models over user history (transformers, DIN, BST) | Not built: model architecture, not systems | The embeddings module |

## Known limits

- The world is synthetic and small. Every effect is planted on purpose, so the numbers show mechanisms, not the size
  of real effects.
- The online store keeps every event in a sorted set and never trims it. A real store would expire events older
  than the longest window, or keep pre-aggregated buckets.
- The decayed counter handles a late event exactly (decayed to the stored time). A read at a T *before* the counter's
  last update can't use the counter, which already holds later events: it sums the event log up to T instead, exact
  but O(events).
- `daily-batch` snapshots every post on each run; a real batch tier would partition and write incrementally.
- The drift guard watches one input and latches until reset. A production guard would watch every input, alert,
  and recover when the input comes back.
- The online store answers some inputs as of T and some as of now. As of T: event windows, decayed counts and
  accounts per device (a sorted set scored by registration time); a decayed count for a T before its last update comes
  from the event log. As of now: the creator's followers (the world keeps
  them constant) and their decided/removed counters (counters, not a log). Serving scores at "now", where the two agree;
  `GET /posts/{id}/score?at=` with a past T is exact only for the first group. The offline side has the full log.
- Episode 9's propensities are known exactly because the review policy is written down here. In production they have
  to be logged with every decision.

## Run it

```bash
./gradlew :ml-system-design:feature-engineering:check         # train, Python tests, Java tests (Redis via Testcontainers)
./gradlew :ml-system-design:feature-engineering:knownBroken   # the ❌ options: 3 Java classes, then 8 Python tests
./gradlew :ml-system-design:feature-engineering:bootRun       # starts compose.yaml (ewsb-ml-feature-engineering: Redis on 6385)

cd ml-system-design/feature-engineering/python
uv run pytest                                                  # Python contracts (known-broken skipped)
uv run pytest -m known_broken                                  # just the Python ❌ options
uv run python -m ewsb_ml_feature_engineering.evaluate          # the results table above, six seeds (~10 s)
uv run python -m ewsb_ml_feature_engineering.train --out ../build/ml
```

Requires [uv](https://docs.astral.sh/uv/getting-started/installation/) (`brew install uv`); it installs Python 3.14 if
needed. With the app running, a post by hand (times are epoch seconds):

```bash
NOW=$(date +%s); UP=$((NOW-1800)); J='Content-Type: application/json'
curl -X POST localhost:8080/creators -H "$J" -d "{\"id\":\"c1\",\"followers\":50,\"createdAt\":$((NOW-30*86400)),\"device\":\"d1\"}"
curl -X POST localhost:8080/posts -H "$J" -d "{\"id\":\"p1\",\"creator\":\"c1\",\"uploadedAt\":$UP,\"contentScore\":0.4}"
curl -X POST localhost:8080/posts/p1/events -H "$J" -d "{\"kind\":\"view\",\"at\":$((UP+60))}"
curl -X POST localhost:8080/posts/p1/events -H "$J" -d "{\"kind\":\"report\",\"at\":$((NOW-60))}"
curl "localhost:8080/posts/p1/score?source=streaming"          # or source=daily-batch, features=duplicated, guard=guarded
```

Under bootRun, a post like this (50 followers, 30 views, then 12 reports) scored 0.0027 before the reports and 0.61
after with `streaming`, 0.01 with `daily-batch`, and 0.83 with `duplicated`, which flags a post the shared spec
doesn't.

## Further reading

- [Hello Interview: Feature Engineering (ML system design)](https://www.hellointerview.com/learn/ml-system-design/core-concepts/feature-engineering):
  the lesson this module is built from (study material; nothing here is copied from it).
- Weinberger et al., [*Feature Hashing for Large Scale Multitask Learning*](https://arxiv.org/abs/0902.2206), ICML 2009:
  the hashing trick (episode 4).
- He et al., [*Practical Lessons from Predicting Clicks on Ads at Facebook*](https://research.facebook.com/publications/practical-lessons-from-predicting-clicks-on-ads-at-facebook/),
  ADKDD 2014: data freshness (a model trained on yesterday's data already loses accuracy) and normalized entropy.
- Sculley et al., [*Hidden Technical Debt in Machine Learning Systems*](https://papers.nips.cc/paper/2015/hash/86df7dcfd896fcaf2674f757a2463eba-Abstract.html),
  NeurIPS 2015: feedback loops, unstable data dependencies, training/serving skew.
- Zinkevich, [*Rules of Machine Learning*](https://developers.google.com/machine-learning/guides/rules-of-ml) (Google):
  the rules on training/serving skew, including reusing code between training and serving (episode 6).
- Bottou et al., [*Counterfactual Reasoning and Learning Systems*](https://jmlr.org/papers/v14/bottou13a.html),
  JMLR 2013: logged propensities and importance weighting in an ad system (episode 9).
- Meta Engineering, [*Machine learning prediction robustness at Meta*](https://engineering.fb.com/2024/07/10/data-infrastructure/machine-learning-ml-prediction-robustness-meta/),
  2024: automated guards on feature anomalies (episode 8).
- Stripe, [*How we built it: Stripe Radar*](https://stripe.dev/blog/how-we-built-it-stripe-radar): network signals
  across merchants that a fraudster can't fake alone (episode 10).
- Cloudflare, [*Residential proxy bot detection using machine learning*](https://blog.cloudflare.com/residential-proxy-bot-detection-using-machine-learning/):
  behavioural and network features against an adaptive adversary (episode 10).
- Cheng et al., [*Wide & Deep Learning for Recommender Systems*](https://arxiv.org/abs/1606.07792), 2016, and Naumov et
  al., [*DLRM*](https://arxiv.org/abs/1906.00091), 2019: embedding tables for sparse IDs, the learned alternative to
  episode 4's one-hot rows.
