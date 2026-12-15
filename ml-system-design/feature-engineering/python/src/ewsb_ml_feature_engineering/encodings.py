"""Episode 2: numbers a linear model can use.

The static signals (known at upload: followers, account age, upload hour) go into a logistic regression three
ways. The world plants harm as log-linear in followers and account age, and as a daily cycle in the hour.

- raw:              the numbers as stored. A linear model gets one slope per raw count, so a follower count
                    spanning 0 to millions is dominated by its largest values.
- log-standardized: ln(1 + x), then (x - mean) / std fitted on training rows. Fixes the counts; the hour stays
                    one slope, and a slope can't describe "high at night, low at noon".
- bucketed-hour:    the hour one-hot in six 4-hour buckets (the spec's edges), so each part of the day has its own
                    weight.

Contract: the model's test AUC comes within ORACLE_MARGIN of the planted static logit's AUC, the best ranking
these three signals allow.
"""

import numpy as np

from . import data
from . import features as fx
from .metrics import auc
from .train import fit_logistic

OPTIONS = ("raw", "log-standardized", "bucketed-hour")
# Seeds 0-4 and 7, AUC minus the oracle's: raw -0.088 to -0.109, log-standardized -0.019 to -0.029,
# bucketed-hour +0.005 to +0.007 (it can beat the oracle: low follower counts also point at the spam ring).
ORACLE_MARGIN = 0.005
HOUR_EDGES = np.array([4, 8, 12, 16, 20], dtype=np.float64)


def static_inputs(world: data.World) -> dict:
    spec = fx.load_spec()
    log = fx.Log.of(world)
    inputs = fx.inputs_as_of(spec, log, fx.decision_times(spec, log))
    return {k: inputs[k] for k in ("followers", "account_age_days", "upload_hour")}


def _standardize(x, train):
    return (x - x[train].mean()) / x[train].std()


def design(option: str, inputs: dict, train: np.ndarray) -> np.ndarray:
    followers, age, hour = inputs["followers"], inputs["account_age_days"], inputs["upload_hour"]
    match option:
        case "raw":
            return np.column_stack([followers, age, hour])
        case "log-standardized":
            return np.column_stack([_standardize(np.log1p(followers), train), _standardize(np.log1p(age), train),
                                    _standardize(hour, train)])
        case "bucketed-hour":
            bucket = np.searchsorted(HOUR_EDGES, hour, side="right")
            one_hot = [(bucket == i).astype(np.float64) for i in range(len(HOUR_EDGES) + 1)]
            return np.column_stack([_standardize(np.log1p(followers), train), _standardize(np.log1p(age), train),
                                    *one_hot])
    raise ValueError(option)


def planted_static_logit(inputs: dict) -> np.ndarray:
    """The part of the world's harm logit these three signals determine."""
    return (data.FOLLOWERS_EFFECT * np.log1p(inputs["followers"])
            + data.NIGHT_EFFECT * np.cos(2 * np.pi * (inputs["upload_hour"] - 2) / 24)
            + data.AGE_EFFECT * np.log1p(inputs["account_age_days"]))


def measure(world: data.World, option: str) -> dict:
    inputs = static_inputs(world)
    train, test, y = world.train, world.test, world.posts.harmful
    X = design(option, inputs, train)
    model = fit_logistic(X[train], y[train])
    return {"auc": auc(y[test], model.predict_proba(X[test])[:, 1]),
            "oracle_auc": auc(y[test], planted_static_logit(inputs)[test])}
