"""Episode 13: measuring a new system online.

An A/B test: half the test week's posts are moderated by the control system (one score at upload), half by the
candidate (re-scoring as behaviour arrives, episode 9). The business metric is the prevalence of harmful views:
of all the views each arm served, the share that were of harmful posts. Nobody knows it: it has to be estimated by
labelling a sample of impressions, LABELS of them per arm. Each option is run REPEATS times; the contract asks that
the estimate be unbiased and usually close.

- uniform ❌: label impressions drawn uniformly. About 1% of views are harmful: 1,000 labels find a dozen, and the
  estimate swings by a third from one sample to the next.
- flagged-only ❌: label only impressions of posts the arm's own model flagged for review (calibrated probability of
  at least REVIEW_PROBABILITY), count every other view as benign. Cheap and steady, and wrong: the harm the model
  missed is exactly what it can't see.
- importance-sampled: draw impressions with probability proportional to max(calibrated probability, FLOOR), label,
  and weight each label by (uniform probability / sampling probability), the Hansen-Hurwitz estimator. Likely-harmful
  impressions are sampled often and count for little each; the rest are still sampled, so nothing is assumed.

Probabilities are the served model's logit shifted to the live prior (episode 2), for each post as it stood when it
left the feed (removed, or 48 h old): labels are drawn after the test, when that score is available.
"""

import numpy as np

from . import features as fx
from .data import World
from .models import FINAL, Served, replay

OPTIONS = ("uniform", "flagged-only", "importance-sampled")
LABELS = 1_000
REPEATS = 200
REVIEW_PROBABILITY = 0.5
FLOOR = 0.002
MAX_BIAS = 0.05                  # |mean estimate / truth - 1|
WITHIN = 0.25                    # an estimate within 25% of the truth...
MIN_SHARE_WITHIN = 0.85          # ...in at least 85% of repeats
ARMS = {"control": dict(trigger="on-create", threshold="per-score"),
        "candidate": dict(trigger="retrigger", threshold="sequence")}


def arms(world: World, served: Served, seed: int = 13) -> dict:
    """Per arm: its posts, the views each served, harm, and the probability its model gave each post last."""
    rng = np.random.default_rng(seed)
    test = np.flatnonzero(world.test)
    candidate = rng.random(len(test)) < 0.5
    out = {}
    for name, posts in (("control", test[~candidate]), ("candidate", test[candidate])):
        r = replay(world, served, posts, **ARMS[name])
        # Labels are sampled after the test, so each post can be scored as it stood when it left the feed:
        # at its removal, or at 48 h. (That score predicts harm far better than the arm's own upload-time score.)
        last = np.where(r.removed_at >= 0, r.removed_at, FINAL)
        logit = served.heavy_logit(world, fx.Rows(posts, last))
        out[name] = {"views": r.views_served.astype(float), "harmful": world.posts.harmful[posts],
                     "probability": 1 / (1 + np.exp(-(logit + served.prior_shift)))}
    return out


def estimates(arm: dict, option: str, seed: int = 0) -> np.ndarray:
    rng = np.random.default_rng(seed)
    views, y, prob = arm["views"], arm["harmful"], arm["probability"]
    uniform = views / views.sum()
    if option == "uniform":
        return np.array([y[rng.choice(len(y), LABELS, p=uniform)].mean() for _ in range(REPEATS)])
    if option == "flagged-only":
        flagged = prob >= REVIEW_PROBABILITY
        share = views[flagged].sum() / views.sum()
        if share == 0:
            return np.zeros(REPEATS)
        within = views * flagged / (views * flagged).sum()
        return np.array([y[rng.choice(len(y), LABELS, p=within)].mean() * share for _ in range(REPEATS)])
    q = views * np.maximum(prob, FLOOR)
    q /= q.sum()
    weight = np.divide(uniform, q, out=np.zeros_like(q), where=q > 0)   # posts removed at upload: never drawn
    return np.array([(y * weight)[rng.choice(len(y), LABELS, p=q)].mean() for _ in range(REPEATS)])


def measure(world: World, served: Served, option: str, the_arms: dict | None = None) -> dict:
    out = {}
    for name, arm in (the_arms or arms(world, served)).items():
        truth = float((arm["views"] * arm["harmful"]).sum() / arm["views"].sum())
        e = estimates(arm, option, seed=0 if name == "control" else 1)
        out[name] = {"truth": truth, "mean": float(e.mean()), "bias": float(e.mean() / truth - 1),
                     "share_within": float((np.abs(e / truth - 1) <= WITHIN).mean())}
    return out
