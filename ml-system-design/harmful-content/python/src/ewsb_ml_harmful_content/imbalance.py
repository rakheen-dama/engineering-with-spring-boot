"""Episode 2: balanced labels, rare harm.

The labelled data is 50/50 (balanced sampling), live traffic is 1.5% harmful. The removal threshold is chosen on a
held-out balanced labelled set (every harmful calibration-week post and as many benign ones) and used on live traffic.

- balanced-threshold ❌: the deepest cut that is 97.5% precise on the balanced set. On that set a removal at score s
  faces one benign post for every harmful one; live, it faces 65. Precision falls apart.
- prior-corrected: shift every logit by log(pi / (1 - pi)), pi the live prevalence (what a labelled random sample of
  traffic says, episode 13): the score becomes the probability that a *live* post is harmful (Elkan 2001; Saerens et
  al. 2002). Then remove at probability >= 0.975: if the probabilities are right, removals are at least 97.5% right.
  (Searching the balanced set for a threshold with benign rows reweighted by the same ratio is the same correction,
  but each benign row then stands for 65 live posts, and the handful near the threshold decide it: too noisy.)
"""

import numpy as np

from . import features as fx
from . import metrics as M
from .data import World
from .models import CALIBRATION_TARGET, Served

OPTIONS = ("balanced-threshold", "prior-corrected")
PRECISION_BOUND = M.PRECISION_TARGET
RECALL_BOUND = 0.20              # ...while still removing harmful posts (removing nothing is always precise)


def balanced_holdout(world: World, seed: int = 3) -> np.ndarray:
    rng = np.random.default_rng(seed)
    week = np.flatnonzero(world.calibration)
    harmful = week[world.posts.harmful[week]]
    return np.sort(np.r_[harmful, rng.choice(week[~world.posts.harmful[week]], len(harmful), replace=False)])


def measure(world: World, served: Served, option: str) -> dict:
    p = world.posts
    test = np.flatnonzero(world.test)
    if option == "balanced-threshold":
        held = balanced_holdout(world)
        t = M.threshold_for_precision(p.harmful[held], served.heavy_logit(world, fx.Rows.at(held, 0)),
                                      CALIBRATION_TARGET)
    else:
        live = p.harmful[world.calibration].mean()
        t = np.log(CALIBRATION_TARGET / (1 - CALIBRATION_TARGET)) - np.log(live / (1 - live))
    removed = served.heavy_logit(world, fx.Rows.at(test, 0)) >= t
    precision, recall = M.precision_recall(p.harmful[test], removed)
    return {"precision": precision, "recall": recall, "removals": int(removed.sum()), "threshold": float(t)}
