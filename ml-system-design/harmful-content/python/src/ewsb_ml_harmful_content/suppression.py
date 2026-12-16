"""Episode 12 (measured, no ❌): positive suppression when retraining on the system's own logs.

The served system (v1) runs over the first four days of the calibration week, re-scoring and removing. The next
model (v2) is trained on what was logged: each labelled post as it stood when it left the feed. A post v1 removed was logged at its removal,
usually young and with little behaviour; a post v1 kept was logged at 48 h. So in the logs, harmful posts with a lot
of reports and views are mostly the ones v1 missed, and posts with rich behaviour are mostly benign.

- logged: v2 trained on those logged snapshots.
- full-information: v2 trained on the same posts at 48 h, as if nothing had been removed (only knowable from a
  holdout, a slice of traffic the system scores but never acts on).

Both options' thresholds are recalibrated on the last three days of the calibration week, posts v2 never trained on.

What we measured (README): v2 from logs catches fewer of the harmful posts that only behaviour can catch (judged on
posts that reach REACHED views), by at least MIN_GAP on every seed. There is no ❌/fix pair: full information is
only knowable from a holdout (a slice of traffic the system scores but never acts on), and a holdout big enough to
train on costs a lot of exposure: a 10% holdout of one week has about 250 harmful posts.
"""

import numpy as np

from . import features as fx
from .data import World
from .mlp import Head, Mlp, Shape
from .models import FINAL, Served, outcome, replay, with_heavy

OPTIONS = ("logged", "full-information")
REACHED = 200
MIN_GAP = 0.04                   # the pitfall-is-real test's bound
LOGGED_DAYS = 4                  # of the calibration week; the remaining days calibrate v2


def split(world: World) -> tuple[np.ndarray, np.ndarray]:
    """bool per post: the days v1's logs come from, and the days v2 is calibrated on."""
    logged = world.calibration & (world.day < world.config.train_days + LOGGED_DAYS)
    return logged, world.calibration & ~logged


def training_posts(world: World, seed: int = 9) -> np.ndarray:
    rng = np.random.default_rng(seed)
    week = np.flatnonzero(split(world)[0])
    harmful = week[world.posts.harmful[week]]
    return np.sort(np.r_[harmful, rng.choice(week[~world.posts.harmful[week]], len(harmful), replace=False)])


def measure(world: World, served: Served, option: str) -> dict:
    p = world.posts
    posts = training_posts(world)
    if option == "logged":
        removed_at = replay(world, served, posts).removed_at
        grid = np.where(removed_at >= 0, removed_at, FINAL)
    else:
        grid = np.full(len(posts), FINAL)
    rows = fx.Rows(posts, grid)
    other = served.other(world, rows)
    net = Mlp(Shape(p.text.shape[1], p.image.shape[1], other.shape[1]), [Head("harm")]).fit(
        {"harm": p.harmful[posts]}, p.text[posts], p.image[posts], other, epochs=40)
    out = outcome(world, with_heavy(world, served, net, calibration=split(world)[1]))
    r = out.pop("replay")
    test = np.flatnonzero(world.test)
    reached = p.harmful[test] & (p.views[test, FINAL] >= REACHED)
    out["recall_reached"] = float((r.removed_at[reached] >= 0).mean())
    out["logged_young"] = float((grid[p.harmful[posts]] < FINAL).mean()) if option == "logged" else 0.0
    return out
