"""Episode 1: what to optimise.

Every option picks the removal threshold for the served model's score at upload, on the labelled calibration week,
and is judged on the test week by the business objective: fewer views of harmful content, with at least 95% of
removals right (the guardrail).

- accuracy ❌: the threshold with the best accuracy. With 1.5% of posts harmful, accuracy barely notices a wrong
  removal: the best-accuracy cut sits where a removal is right only a little more often than wrong.
- max-removals ❌: catch 90% of harmful posts, whatever it takes. Nothing in the objective says stop.
- precision-guardrail: the deepest cut whose removals are 97.5% right on the calibration week (2.5 points of margin).
"""

import numpy as np

from . import features as fx
from . import metrics as M
from .data import World
from .models import CALIBRATION_TARGET, Served

OPTIONS = ("accuracy", "max-removals", "precision-guardrail")
MIN_VIEWS_PREVENTED = 0.25       # share of harmful views prevented by removals at upload
RECALL_TARGET = 0.90             # max-removals


def threshold(option: str, labels: np.ndarray, scores: np.ndarray) -> float:
    if option == "accuracy":
        order = np.argsort(-scores, kind="stable")
        s, y = scores[order], labels[order]
        correct = np.cumsum(y) + ((~y).sum() - np.cumsum(~y))   # right decisions when the top k + 1 are removed
        cut = np.flatnonzero(np.r_[s[1:] != s[:-1], True])      # "score >= t" removes a whole run of equal scores
        k = cut[int(np.argmax(correct[cut]))]
        return float(s[k]) if correct[k] > (~y).sum() else float("inf")   # else removing nothing is best
    if option == "max-removals":
        return float(np.quantile(scores[labels], 1 - RECALL_TARGET))
    return M.threshold_for_precision(labels, scores, CALIBRATION_TARGET)


def measure(world: World, served: Served, option: str) -> dict:
    p = world.posts
    cal, test = np.flatnonzero(world.calibration), np.flatnonzero(world.test)
    t = threshold(option, p.harmful[cal], served.heavy_logit(world, fx.Rows.at(cal, 0)))
    removed = served.heavy_logit(world, fx.Rows.at(test, 0)) >= t
    y, views = p.harmful[test], p.views[test, -1]
    precision, recall = M.precision_recall(y, removed)
    return {"precision": precision, "recall": recall, "removals": int(removed.sum()),
            "accuracy": float((removed == y).mean()),
            "views_prevented": float(views[removed & y].sum() / views[y].sum())}


def remove_nothing_accuracy(world: World) -> float:
    return float(1 - world.posts.harmful[world.test].mean())
