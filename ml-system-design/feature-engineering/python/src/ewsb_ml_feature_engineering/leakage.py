"""Episode 5: features that know the future.

Same model, same columns; what differs is when the inputs were counted.

- all-time:      the training table was exported a month later. Views and reports are lifetime totals, and the
                 creator's record counts every decision on their posts, including this post's own takedown.
                 Online, at the decision point, none of that exists yet: the server sees the first hour's counts
                 and the decisions made before it.
- point-in-time: every input is computed as of the decision time T, in training exactly as in serving.

The test asks of each input: could it be known at request time?

Contract: the offline AUC (test week, inputs as the training pipeline built them) is within REPLAY_TOLERANCE of
the replay AUC (the same posts, inputs as the server sees them at T). The replay is what users get.
"""

import numpy as np

from . import data
from . import features as fx
from .metrics import auc
from .train import Served, fit_logistic

OPTIONS = ("all-time", "point-in-time")
# Seeds 0-4 and 7: all-time offline 1.000, replay 0.715-0.740; point-in-time offline = replay, 0.969-0.973.
REPLAY_TOLERANCE = 0.02


def all_time_inputs(world: data.World, at_t: dict) -> dict:
    """The inputs as a later export would hold them."""
    p = world.posts
    inputs = dict(at_t)
    inputs["views_1h"] = p.views_total.astype(np.float64)
    inputs["reports_1h"] = p.reports_total.astype(np.float64)
    inputs["reports_decayed"] = p.reports_total.astype(np.float64)
    decided = np.bincount(p.creator, minlength=len(world.creators.device)).astype(np.float64)
    removed = np.bincount(p.creator, weights=p.harmful, minlength=len(world.creators.device))
    inputs["creator_decided"] = decided[p.creator]
    inputs["creator_removed"] = removed[p.creator]
    return inputs


def measure(world: data.World, served: Served, option: str) -> dict:
    spec, train, test, y = served.spec, world.train, world.test, world.posts.harmful
    served_inputs = served.inputs                                   # what the server sees at T
    exported = all_time_inputs(world, served_inputs) if option == "all-time" else served_inputs
    params = fx.fit_params(spec, {k: v[train] for k, v in exported.items()})
    dropout = np.random.default_rng(world.config.seed + 1)
    model = fit_logistic(fx.columns(spec, {k: v[train] for k, v in exported.items()}, params, dropout), y[train])
    offline = model.predict_proba(fx.columns(spec, {k: v[test] for k, v in exported.items()}, params))[:, 1]
    replay = model.predict_proba(fx.columns(spec, {k: v[test] for k, v in served_inputs.items()}, params))[:, 1]
    return {"offline_auc": auc(y[test], offline), "replay_auc": auc(y[test], replay)}
