"""Episode 7 (measured, no ❌): weighting the loss by views.

The business objective counts views, not posts, so the lesson suggests weighting each training example's loss by
the views it gets, capped on a log scale (raw view counts are power-law distributed: a handful of posts would carry
the loss). Each option retrains the served network's harm head with different weights and runs the served system
(re-scoring, thresholds recalibrated) over the test week.

- unweighted: every labelled post counts once.
- log-capped: min(log(1 + views), CAP), the lesson's loss.
- raw-views: the view count itself.

In this world the three end up within a few points of each other on the business metric (README, "What the numbers
say"): the network fits P(harm | content, creator, behaviour) well with or without weights, and the thresholds are set
per removal, so reweighting the loss barely changes which posts get removed. evaluate.py reports it; no contract.
"""

import numpy as np

from . import features as fx
from .data import World
from .mlp import Head, Mlp, Shape
from .models import FINAL, Served, labelled_set, outcome, with_heavy

OPTIONS = ("unweighted", "log-capped", "raw-views")
CAP = 8.0


def measure(world: World, served: Served, option: str) -> dict:
    p = world.posts
    rows = labelled_set(world)
    views = p.views[rows, FINAL].astype(float)
    weights = {"unweighted": np.ones(len(rows)), "log-capped": np.minimum(np.log1p(views), CAP),
               "raw-views": np.maximum(views, 1)}[option]
    other = served.other(world, fx.Rows.at(rows, FINAL))
    net = Mlp(Shape(p.text.shape[1], p.image.shape[1], other.shape[1]), [Head("harm")]).fit(
        {"harm": p.harmful[rows]}, p.text[rows], p.image[rows], other, weights=weights, epochs=40)
    out = outcome(world, with_heavy(world, served, net))
    out.pop("replay")
    return out
