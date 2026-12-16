"""What the episodes share: the labelled set, the served models, calibration, and the trigger replay.

The served system:
- heavy model: the late-fusion network (mlp.Mlp) over text, image and the spec's other columns. Heads: harm (the
  decision), the four policies (multi-label, episode 4), and the report and negative-reaction rates every post has
  (multi-task weak labels, episode 3). Trained on the labelled set, each post as it stood when labelled (48 h).
- light model: a linear model distilled from the heavy model's harm logit on unlabelled posts (episode 11). It reads
  the content vectors directly, without the encoder.
- thresholds: a removal needs 95% precision. Thresholds are set on a labelled sample of live traffic (the calibration
  week), aiming at 97.5%: the 2.5 points of margin absorb the sampling error between one week and the next.

Scores are harm logits (the network's pre-sigmoid output): near-certain posts would all be 1.0 as float32
probabilities, and thresholds need to tell them apart.
"""

from dataclasses import dataclass

import numpy as np
from sklearn.linear_model import Ridge

from . import features as fx
from . import metrics as M
from .data import AGES_H, World
from .mlp import Head, Mlp, Shape

FINAL = len(AGES_H) - 1          # grid index of the 48 h snapshot
CALIBRATION_TARGET = 0.975       # thresholds aim here; contracts hold the 0.95 guardrail
WEAK_POSTS = 60_000              # unlabelled posts whose rates train the auxiliary heads
DISTILL_ROWS = 150_000           # unlabelled score requests the light model learns the heavy model's logit from
CASCADE_KEEP = 0.99              # the light filter passes 99% of the score requests the heavy model removes on
EPOCHS = 15
POLICY_NAMES = ("violence", "adult", "hate", "scam")
HEADS = [Head("harm"), Head("policies", 4), Head("reports", loss="mse", weight=0.5),
         Head("negatives", loss="mse", weight=0.5)]


def labelled_set(world: World, seed: int = 1) -> np.ndarray:
    """The labelled training set: every harmful post of the training weeks and as many benign ones (balanced
    sampling; episode 2 is what it does to the meaning of a score)."""
    rng = np.random.default_rng(seed)
    train = np.flatnonzero(world.train)
    harmful = train[world.posts.harmful[train]]
    benign = rng.choice(train[~world.posts.harmful[train]], len(harmful), replace=False)
    return np.sort(np.r_[harmful, benign])


def rate_target(world: World, counts: np.ndarray) -> np.ndarray:
    """A weak label every post has: its 48 h count per view, smoothed, logged, standardized. The prior, mean and
    standard deviation come from training posts only."""
    v = world.posts.views[:, FINAL].astype(float)
    c = counts[:, FINAL].astype(float)
    t = world.train
    prior = c[t].sum() / max(v[t].sum(), 1)
    r = np.log((c + prior * 30) / (v + 30))
    return ((r - r[t].mean()) / r[t].std()).astype(np.float32)


def sequence_threshold(labels_by_post: np.ndarray, rows: fx.Rows, scores: np.ndarray, posts: np.ndarray,
                       target: float = CALIBRATION_TARGET) -> float:
    """The threshold whose *removals* are `target` precise: a post is removed when its highest score crosses it,
    so calibrate on each post's highest score, not on every score."""
    top = np.full(len(labels_by_post), -np.inf)
    np.maximum.at(top, rows.post, scores)
    return M.threshold_for_precision(labels_by_post[posts], top[posts], target)


@dataclass
class Served:
    spec: dict
    params: dict
    embeddings: np.ndarray       # creator graph vectors (episode 6's inductive embedding)
    heavy: Mlp
    light: Ridge
    fired: np.ndarray            # bool[posts, grid]: when the served system scores each post
    per_score: float             # harm logit, calibrated for one score per post (at upload): episode 10's ❌ under re-scoring
    sequence: float              # calibrated on removals, each post's highest score over its re-scores (episode 10's fix)
    light_sequence: float        # the light model's own removal threshold (episode 11, light-only)
    light_filter: float          # cascade: score requests whose light score is below this skip the heavy model
    prior_shift: float           # logit + prior_shift = log-odds at live prevalence (episode 2)

    def other(self, world: World, rows: fx.Rows) -> np.ndarray:
        return fx.columns(self.spec, fx.inputs(world, rows, self.embeddings), self.params)

    def heavy_logit(self, world: World, rows: fx.Rows) -> np.ndarray:
        p = world.posts
        return self.heavy.logit("harm", p.text[rows.post], p.image[rows.post], self.other(world, rows))

    def light_score(self, world: World, rows: fx.Rows) -> np.ndarray:
        return self.light.predict(light_inputs(world, rows, self.other(world, rows)))


def check_calibrated(served: Served) -> None:
    """Every removal threshold must exist: inf (no cut reaches the target) can't be served, nor written as JSON."""
    for name in ("per_score", "sequence", "light_sequence"):
        if not np.isfinite(getattr(served, name)):
            raise ValueError(f"calibration: no {name} threshold makes removals {CALIBRATION_TARGET:.1%} precise "
                             f"on the calibration week")


def light_inputs(world: World, rows: fx.Rows, other: np.ndarray) -> np.ndarray:
    p = world.posts
    return np.c_[p.text[rows.post], p.image[rows.post], other].astype(np.float32)


def fit_heavy(world: World, spec: dict, params: dict, embeddings: np.ndarray, labelled: np.ndarray,
              weak: np.ndarray, heads: list[Head] = HEADS, seed: int = 0, epochs: int = EPOCHS) -> Mlp:
    """The late-fusion network: harm and policies from the labelled posts, rates from the labelled and `weak` posts
    (each post at 48 h). Heads not in `heads` are skipped."""
    p = world.posts
    post = np.r_[labelled, weak]
    is_labelled = np.r_[np.ones(len(labelled), bool), np.zeros(len(weak), bool)]
    rows = fx.Rows.at(post, FINAL)
    other = fx.columns(spec, fx.inputs(world, rows, embeddings), params)
    targets = {"harm": p.harmful[post], "policies": p.policies[post],
               "reports": rate_target(world, p.reports)[post], "negatives": rate_target(world, p.negatives)[post]}
    names = {h.name for h in heads}
    net = Mlp(Shape(p.text.shape[1], p.image.shape[1], other.shape[1]), heads, seed=seed)
    return net.fit({k: v for k, v in targets.items() if k in names}, p.text[post], p.image[post], other,
                   masks={"harm": is_labelled, "policies": is_labelled}, epochs=epochs, seed=seed)


def fit_served(world: World, spec: dict | None = None) -> Served:
    spec = spec or fx.load_spec()
    p = world.posts
    rng = np.random.default_rng(world.config.seed + 11)
    embeddings = fx.graph_embeddings(world)
    labelled = labelled_set(world)
    params = fx.fit_params(spec, fx.inputs(world, fx.Rows.at(labelled, FINAL), embeddings))
    train = np.flatnonzero(world.train)
    weak = rng.choice(np.setdiff1d(train, labelled), WEAK_POSTS, replace=False)
    heavy = fit_heavy(world, spec, params, embeddings, labelled, weak)
    fired = fx.fired(spec, p.views, p.reports)

    served = Served(spec, params, embeddings, heavy, Ridge(), fired, 0, 0, 0, 0, 0)

    # Distil: the light model learns the heavy model's logit on unlabelled score requests from the training weeks.
    requests = fx.Rows.of(fired & world.train[:, None])
    requests = requests.subset(np.sort(rng.choice(len(requests), min(DISTILL_ROWS, len(requests)), replace=False)))
    served.light = Ridge(alpha=1.0).fit(light_inputs(world, requests, served.other(world, requests)),
                                        served.heavy_logit(world, requests))

    # Calibrate on the calibration week: every score request the served system would make there.
    week = np.flatnonzero(world.calibration)
    cal = fx.Rows.of(fired & world.calibration[:, None])
    heavy_scores, light_scores = served.heavy_logit(world, cal), served.light_score(world, cal)
    y = p.harmful
    served.per_score = M.threshold_for_precision(y[week], served.heavy_logit(world, fx.Rows.at(week, 0)),
                                                 CALIBRATION_TARGET)
    served.sequence = sequence_threshold(y, cal, heavy_scores, week)
    served.light_sequence = sequence_threshold(y, cal, light_scores, week)
    check_calibrated(served)
    served.light_filter = float(np.quantile(light_scores[heavy_scores >= served.sequence], 1 - CASCADE_KEEP))
    prevalence = y[week].mean()
    served.prior_shift = float(np.log(prevalence / (1 - prevalence)))   # the labelled set is 50/50: log-odds 0
    return served


# -- the trigger replay (what the Java side does, request by request) --------------------------------------------------

@dataclass
class Replay:
    posts: np.ndarray            # replayed posts
    removed_at: np.ndarray       # grid index of the removal, or -1
    views_served: np.ndarray     # views the post got before removal (all 48 h of them if never removed)
    requests: np.ndarray         # score requests per post
    heavy_calls: np.ndarray      # heavy-model runs per post
    light_calls: np.ndarray


def replay(world: World, served: Served, posts: np.ndarray, trigger: str = "retrigger",
           threshold: str = "sequence", scoring: str = "heavy-only") -> Replay:
    """Scores each post at its trigger moments (only at upload with trigger="on-create") until one crosses the
    threshold, then removes it. scoring: heavy-only | light-only | cascade."""
    p = world.posts
    mask = np.zeros_like(served.fired)
    mask[posts] = served.fired[posts]
    if trigger == "on-create":
        mask[:, 1:] = False
    rows = fx.Rows.of(mask)
    light = served.light_score(world, rows) if scoring != "heavy-only" else None
    if scoring == "light-only":
        scores, t, heavy_used = light, served.light_sequence, np.zeros(len(rows), bool)
    else:
        heavy_used = np.ones(len(rows), bool) if scoring == "heavy-only" else light >= served.light_filter
        scores = np.full(len(rows), -np.inf)
        scores[heavy_used] = served.heavy_logit(world, rows.subset(heavy_used))
        t = served.sequence if threshold == "sequence" else served.per_score
    crossing = scores >= t
    first = np.full(len(p.harmful), FINAL + 1)
    np.minimum.at(first, rows.post[crossing], rows.grid[crossing])
    asked = rows.grid <= first[rows.post]                   # nothing is scored after the removal
    count = lambda m: np.bincount(rows.post[m], minlength=len(p.harmful))[posts]
    removed_at = np.where(first[posts] <= FINAL, first[posts], -1)
    views_served = np.where(removed_at >= 0, p.views[posts, np.maximum(removed_at, 0)], p.views[posts, FINAL])
    return Replay(posts, removed_at, views_served, count(asked), count(asked & heavy_used),
                  count(asked) if scoring != "heavy-only" else np.zeros(len(posts), int))


def at_upload(world: World, score, labels: np.ndarray | None = None) -> dict:
    """A content model judged at upload: threshold 97.5% precise on the calibration week, applied to the test week.
    score(post indices) -> scores; labels default to harm (pass a policy's column to judge one policy)."""
    y = world.posts.harmful if labels is None else labels
    cal, test = np.flatnonzero(world.calibration), np.flatnonzero(world.test)
    t = M.threshold_for_precision(y[cal], score(cal), CALIBRATION_TARGET)
    removed = score(test) >= t
    precision, recall = M.precision_recall(y[test], removed)
    return {"precision": precision, "recall": recall, "removed": removed, "threshold": t}


def with_heavy(world: World, served: Served, heavy: Mlp, calibration: np.ndarray | None = None) -> Served:
    """The served system with another heavy model, its thresholds recalibrated on the posts of `calibration` (a bool
    per post; default the calibration week)."""
    calibration = world.calibration if calibration is None else calibration
    other = Served(**{**served.__dict__, "heavy": heavy})
    week = np.flatnonzero(calibration)
    cal = fx.Rows.of(served.fired & calibration[:, None])
    y = world.posts.harmful
    other.per_score = M.threshold_for_precision(y[week], other.heavy_logit(world, fx.Rows.at(week, 0)),
                                                CALIBRATION_TARGET)
    other.sequence = sequence_threshold(y, cal, other.heavy_logit(world, cal), week)
    return other


def outcome(world: World, served: Served, posts: np.ndarray | None = None, **options) -> dict:
    """Precision and recall of removals, and the share of harmful views served, over a replay of `posts`
    (default: the test week)."""
    posts = np.flatnonzero(world.test) if posts is None else posts
    r = replay(world, served, posts, **options)
    y = world.posts.harmful[posts]
    precision, recall = M.precision_recall(y, r.removed_at >= 0)
    final_views = world.posts.views[posts, FINAL]
    return {"precision": precision, "recall": recall,
            "harmful_views_served": float(r.views_served[y].sum() / final_views[y].sum()),
            "heavy_share": float(r.heavy_calls.sum() / max(r.requests.sum(), 1)),
            "requests_per_post": float(r.requests.mean()), "replay": r}
