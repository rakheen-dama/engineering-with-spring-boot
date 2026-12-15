"""Episode 10: features an attacker controls.

After launch, the spam ring learns what the content classifier dislikes and edits its videos until they score
like benign ones. Its accounts still share devices, and viewers still report what they see: changing those
costs the ring real accounts, phones and audiences.

- content-only:  a model on the content score alone. Offline it looks strong.
- mixed-groups:  the served model: content plus behaviour (views, report rate, decayed reports), creator history
                 and the network signal (accounts per device).

The attack, in the test week: every post from a spam-ring account gets a content score drawn from benign posts'.

Contract: test AUC under attack is at most ATTACK_TOLERANCE below the clean test AUC.
"""

import numpy as np

from . import data
from . import features as fx
from .metrics import auc
from .train import Served, fit_logistic

OPTIONS = ("content-only", "mixed-groups")
# Seeds 0-4 and 7, clean minus attacked AUC: content-only 0.253-0.271, mixed-groups 0.052-0.057 (the served model
# still leans on content, so it loses something; a fifth of what content-only loses).
ATTACK_TOLERANCE = 0.08


def attacked_inputs(world: data.World, served: Served) -> dict:
    rng = np.random.default_rng(world.config.seed + 3)
    inputs = dict(served.inputs)
    benign = inputs["content_score"][world.train & ~world.posts.harmful]
    ring = world.creators.spammer[world.posts.creator] & world.test
    content = inputs["content_score"].copy()
    content[ring] = rng.choice(benign, ring.sum())
    inputs["content_score"] = content
    return inputs


def measure(world: data.World, served: Served, option: str) -> dict:
    spec, train, test, y = served.spec, world.train, world.test, world.posts.harmful
    names = fx.column_names(spec)
    keep = (np.array([n == "content_score" for n in names]) if option == "content-only"
            else np.ones(len(names), dtype=bool))
    dropout = np.random.default_rng(world.config.seed + 1)
    X_train = fx.columns(spec, {k: v[train] for k, v in served.inputs.items()}, served.params, dropout)
    model = fit_logistic(X_train[:, keep], y[train])
    attacked = fx.columns(spec, {k: v[test] for k, v in attacked_inputs(world, served).items()}, served.params)
    return {"clean_auc": auc(y[test], model.predict_proba(served.X[test][:, keep])[:, 1]),
            "attacked_auc": auc(y[test], model.predict_proba(attacked[:, keep])[:, 1])}
