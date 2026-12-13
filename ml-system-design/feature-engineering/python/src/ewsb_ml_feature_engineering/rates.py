"""Episode 3: a rate over a small denominator.

The first hour's report rate ranks posts for moderators. Most posts have a handful of views by then.

- raw-rate:      reports / views. One report on one view scores 1.0 and outranks 30 reports on 300 views; no
                 reports on 3 views and none on 300 both score 0, the same.
- smoothed-rate: (reports + prior * C) / (views + C), the spec's report_rate_1h: the prior is the training
                 report rate, C the pseudo-count. A rate needs about C views before it moves far from the prior,
                 and a clean record over many views scores lower than one over a few.

Contract: ranking every test-week post by the rate alone, AUC >= AUC_BOUND. The gain is across the whole
ranking; at the very top (precision@100, also reported) both rankings hold lucky small posts.
"""

import numpy as np

from . import data
from . import features as fx
from .metrics import auc, precision_at_k
from .train import Served

OPTIONS = ("raw-rate", "smoothed-rate")
PRECISION_K = 100
AUC_BOUND = 0.68               # seeds 0-4 and 7: smoothed 0.723-0.734, raw 0.549-0.569


def rate(option: str, reports: np.ndarray, views: np.ndarray, prior: float, pseudo_count: float) -> np.ndarray:
    match option:
        case "raw-rate":
            return np.divide(reports, views, out=np.zeros_like(reports), where=views > 0)
        case "smoothed-rate":
            return (reports + prior * pseudo_count) / (views + pseudo_count)
    raise ValueError(option)


def measure(world: data.World, served: Served, option: str) -> dict:
    spec_rate = next(f for f in served.spec["features"] if f["name"] == "report_rate_1h")["rate"]
    prior = served.params["report_rate_1h"]["prior"]
    test = world.test
    reports, views = served.inputs["reports_1h"][test], served.inputs["views_1h"][test]
    score = rate(option, reports, views, prior, spec_rate["pseudo_count"])
    top = np.argsort(-score, kind="stable")[:PRECISION_K]
    y = world.posts.harmful[test]
    return {"auc": auc(y, score), "precision": precision_at_k(y, score, PRECISION_K),
            "median_views_in_top": float(np.median(views[top]))}
