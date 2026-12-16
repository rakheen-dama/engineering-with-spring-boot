"""Episode 3: a few labels, a lot of reports.

Labels are expensive: here only N_GOLD posts are labelled (300 harmful, 300 benign). Every post, though, has a report
rate and a negative-reaction rate. The model is the content network (text and image), judged at upload.

- gold-only ❌: learn from the 600 labels alone. 64 noisy content dimensions are a lot to learn from 600 rows.
- reports-as-labels ❌: call the most reported 4% of posts harmful and learn from all of them. Brigaded posts
  (controversial, benign, reported as often as harmful ones) become "harmful", and their topic with them.
- multi-task: one network, two kinds of heads. Harm learns from the 600 labels; report and negative-reaction rates
  learn from 150,000 posts. The shared layers learn what makes people react from the plentiful data; the harm head
  learns from the scarce labels which of those reactions mean harm. Only the harm head is served.
"""

import numpy as np

from .data import World
from .mlp import Head, Mlp, Shape
from .models import at_upload, rate_target

OPTIONS = ("gold-only", "reports-as-labels", "multi-task")
N_GOLD = 600
WEAK_POSTS = 150_000
REPORTED_SHARE = 0.04
RECALL_BOUND = 0.19


def samples(world: World, seed: int = 5) -> tuple[np.ndarray, np.ndarray]:
    rng = np.random.default_rng(seed)
    train = np.flatnonzero(world.train)
    y = world.posts.harmful
    gold = np.r_[rng.choice(train[y[train]], N_GOLD // 2, replace=False),
                 rng.choice(train[~y[train]], N_GOLD // 2, replace=False)]
    return np.sort(gold), np.sort(rng.choice(train, WEAK_POSTS, replace=False))


def fit(world: World, option: str) -> Mlp:
    p = world.posts
    gold, weak = samples(world)
    shape = Shape(p.text.shape[1], p.image.shape[1], 0)
    if option == "gold-only":
        return Mlp(shape, [Head("harm")]).fit({"harm": p.harmful[gold]}, p.text[gold], p.image[gold], epochs=200)
    reports, negatives = rate_target(world, p.reports), rate_target(world, p.negatives)
    if option == "reports-as-labels":
        label = reports[weak] >= np.quantile(reports[weak], 1 - REPORTED_SHARE)
        weights = np.where(label, (1 - REPORTED_SHARE) / REPORTED_SHARE, 1.0)   # balanced, like the labelled set
        return Mlp(shape, [Head("harm")]).fit({"harm": label}, p.text[weak], p.image[weak], weights=weights,
                                              epochs=8)
    rows = np.r_[gold, weak]
    labelled = np.r_[np.ones(len(gold), bool), np.zeros(len(weak), bool)]
    heads = [Head("harm"), Head("reports", loss="mse"), Head("negatives", loss="mse")]
    return Mlp(shape, heads).fit({"harm": p.harmful[rows], "reports": reports[rows], "negatives": negatives[rows]},
                                 p.text[rows], p.image[rows], masks={"harm": labelled}, epochs=8)


def measure(world: World, option: str) -> dict:
    p = world.posts
    net = fit(world, option)
    out = at_upload(world, lambda i: net.logit("harm", p.text[i], p.image[i]))
    test = np.flatnonzero(world.test)
    brigaded = p.controversial[test]
    out["brigaded_removed"] = int((out.pop("removed") & brigaded).sum())
    return out
