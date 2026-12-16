"""Episode 8 (measured, no ❌): behaviour arrives later. Which moment should a training row show?

The served model scores a post at upload (no behaviour yet) and again at every trigger. Its training rows could show
each labelled post as it stood at 48 h (final-snapshot) or at each moment the system would have scored it
(trigger-snapshots: the serving distribution exactly). Each option retrains the network and runs the served system
over the test week; at-upload recall is reported too (the moment with no behaviour at all).

What we measured (README): final snapshots do as well at upload and better later. The rates in features.yaml are
smoothed per view (a post with no views reads as the prior rate, not as zero), and the network sees the view count,
so a model that learnt behaviour from rich 48 h rows carries over to thin early ones. Trigger rows spend most of the
training on moments with little behaviour. evaluate.py reports it; no contract.
"""

import numpy as np

from . import features as fx
from .data import World
from .mlp import Head, Mlp, Shape
from .models import FINAL, Served, labelled_set, outcome, with_heavy

OPTIONS = ("final-snapshot", "trigger-snapshots")


def measure(world: World, served: Served, option: str) -> dict:
    p = world.posts
    labelled = labelled_set(world)
    if option == "final-snapshot":
        rows = fx.Rows.at(labelled, FINAL)
    else:
        mask = np.zeros_like(served.fired)
        mask[labelled] = served.fired[labelled]
        rows = fx.Rows.of(mask)
    other = served.other(world, rows)
    weights = 1 / np.bincount(rows.post, minlength=len(p.harmful))[rows.post]   # each post counts once
    net = Mlp(Shape(p.text.shape[1], p.image.shape[1], other.shape[1]), [Head("harm")]).fit(
        {"harm": p.harmful[rows.post]}, p.text[rows.post], p.image[rows.post], other, weights=weights, epochs=40)
    system = with_heavy(world, served, net)
    out = outcome(world, system)
    out.pop("replay")
    upload = outcome(world, system, trigger="on-create", threshold="per-score")
    out["upload_recall"] = upload["recall"]
    return out
