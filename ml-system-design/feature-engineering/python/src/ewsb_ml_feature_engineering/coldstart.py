"""Episode 7: a newcomer is not an average creator.

A creator's removal rate needs decided posts. On a creator's first posts there are none, and in this world
those first posts are riskier: spammers post from bought, aged accounts, so account age doesn't give them away.

- mean-impute:      a missing removal rate becomes the training mean. The model can't tell "no history" from
                    "an average history", so it scores newcomers like everyone else.
- missing-sentinel: the spec's rule: value 0 (the mean, standardized) plus an indicator column, 1 when the
                    rate is missing. The model learns its own weight for "no history yet".

Contract, on the cold slice (test-week posts whose creator has no decided post at T): the model's mean predicted
takedown probability is within CALIBRATION_TOLERANCE (relative) of the slice's observed takedown rate. Within the
slice both options rank alike (the column is constant there); what goes wrong is the slice's level, which decides
how many newcomers cross the flag threshold.
"""

import numpy as np

from . import data
from . import features as fx
from .metrics import recall_at
from .train import Served, fit_logistic

OPTIONS = ("mean-impute", "missing-sentinel")
# Seeds 0-4 and 7, predicted / observed - 1 on the cold slice: mean-impute -0.131 to -0.200,
# missing-sentinel -0.018 to +0.066.
CALIBRATION_TOLERANCE = 0.10


def measure(world: data.World, served: Served, option: str) -> dict:
    spec, train, test, y = served.spec, world.train, world.test, world.posts.harmful
    keep = np.ones(served.X.shape[1], dtype=bool)
    if option == "mean-impute":
        keep[fx.column_names(spec).index("creator_removal_rate_missing")] = False
    dropout = np.random.default_rng(world.config.seed + 1)
    X_train = fx.columns(spec, {k: v[train] for k, v in served.inputs.items()}, served.params, dropout)
    model = fit_logistic(X_train[:, keep], y[train])
    train_scores = model.predict_proba(served.X[train][:, keep])[:, 1]
    threshold = np.quantile(train_scores, 0.9)
    scores = model.predict_proba(served.X[test][:, keep])[:, 1]
    cold = served.inputs["creator_decided"][test] == 0
    observed = y[test][cold].mean()
    return {"cold_observed": float(observed), "cold_predicted": float(scores[cold].mean()),
            "cold_recall": recall_at(y[test][cold], scores[cold] >= threshold),
            "warm_recall": recall_at(y[test][~cold], scores[~cold] >= threshold),
            "cold_share": float(cold.mean())}
