"""The head's non-content inputs, built from features.yaml (the spec Java reads too), and the trigger rule.

A *row* is a post at a moment: (post index, grid index). Grid index g means the post's age is data.AGES_H[g] and
its counters are views[:, g], reports[:, g], negatives[:, g].
"""

from dataclasses import dataclass
from pathlib import Path

import numpy as np
import yaml

from . import graph
from .data import AGE_SECONDS, DAY, World

SPEC_PATH = Path(__file__).resolve().parents[3] / "features.yaml"


def load_spec(path: Path = SPEC_PATH) -> dict:
    return yaml.safe_load(path.read_text())


# -- triggers --------------------------------------------------------------------------------------------------------

def report_milestones(spec: dict, upto: int) -> np.ndarray:
    rule = spec["triggers"]["report_counts"]
    assert rule == "doubling", rule
    return 2 ** np.arange(0, int(np.log2(max(upto, 1))) + 2)


def fired(spec: dict, views: np.ndarray, reports: np.ndarray) -> np.ndarray:
    """bool[n, G]: grid points at which the served model scores the post again. Always at upload (g = 0); then
    whenever, since the previous grid point, the report count reached a power of two or the views reached a
    milestone. (Counters move in steps between grid points: crossing several milestones in one step is one score.)"""
    t = spec["triggers"]
    out = np.zeros(views.shape, bool)
    out[:, 0] = t["on_create"]
    for milestones, counts in ((np.array(t["view_counts"]), views),
                               (report_milestones(spec, int(reports.max())), reports)):
        reached = np.searchsorted(milestones, counts, side="right")  # milestones reached so far
        out[:, 1:] |= reached[:, 1:] > reached[:, :-1]
    return out


# -- inputs ----------------------------------------------------------------------------------------------------------

@dataclass
class Rows:
    post: np.ndarray
    grid: np.ndarray

    @staticmethod
    def of(mask: np.ndarray) -> "Rows":
        """Rows for every True in a bool[n, G] mask, post by post."""
        post, grid = np.nonzero(mask)
        return Rows(post, grid)

    @staticmethod
    def at(posts: np.ndarray, g: int | np.ndarray) -> "Rows":
        posts = np.asarray(posts)
        return Rows(posts, np.broadcast_to(np.asarray(g), posts.shape).copy())

    def __len__(self):
        return len(self.post)

    def subset(self, index) -> "Rows":
        return Rows(self.post[index], self.grid[index])


def graph_embeddings(world: World) -> np.ndarray:
    """One vector per creator, published by the graph service: the inductive embedding (episode 6), built on the
    graph as it stood at the end of the training weeks. A creator who joins later gets theirs when they join."""
    cutoff = world.config.train_days * DAY
    base = graph.transductive(world, cutoff)
    return graph.inductive(world, base, cutoff, at=world.config.days * DAY + 1).astype(np.float32)


def inputs(world: World, rows: Rows, embeddings: np.ndarray) -> dict:
    p, c = world.posts, world.creators
    creator = p.creator[rows.post]
    at = p.uploaded_at[rows.post] + AGE_SECONDS[rows.grid]
    return {
        "creator.followers": c.followers[creator].astype(float),
        "creator.account_age_days": (at - c.created_at[creator]) / DAY,
        "creator.graph_embedding": embeddings[creator],
        "post.views": p.views[rows.post, rows.grid].astype(float),
        "post.reports": p.reports[rows.post, rows.grid].astype(float),
        "post.negatives": p.negatives[rows.post, rows.grid].astype(float),
    }


# -- columns ---------------------------------------------------------------------------------------------------------

def _raw(spec: dict, f: dict, x: dict, params: dict | None):
    v = x[f["input"]]
    if f.get("smoothed"):
        prior = params[f["name"]]["prior"]
        m = spec["smoothing"]["pseudo_views"]
        v = (v + prior * m) / (x[f["per"]] + m)
    t = f.get("transform")
    v = np.log1p(v) if t == "log1p" else np.log(v) if t == "log" else v
    return v


def fit_params(spec: dict, x: dict) -> dict:
    params = {}
    for f in spec["features"]:
        if "passthrough" in f:
            continue
        entry = {}
        if f.get("smoothed"):   # the prior: the mean rate over the rows' views
            per, v = x[f["per"]], x[f["input"]]
            if per.sum() <= 0:
                raise ValueError(f"{f['name']}: no {f['per']} in the rows, so no rate prior can be fitted")
            entry["prior"] = float(v.sum() / per.sum())
        raw = _raw(spec, f, x, {f["name"]: entry})
        if f.get("standardize"):
            std = float(raw.std())   # a constant column (std 0, or rounding residue) would blow up: keep it, centred, as 0
            entry["mean"], entry["std"] = float(raw.mean()), std if std > 1e-9 else 1.0
        params[f["name"]] = entry
    return params


def columns(spec: dict, x: dict, params: dict) -> np.ndarray:
    cols = []
    for f in spec["features"]:
        if "passthrough" in f:
            cols.append(np.asarray(x[f["input"]], float).reshape(-1, f["passthrough"]))
            continue
        v = _raw(spec, f, x, params)
        if f.get("standardize"):
            v = (v - params[f["name"]]["mean"]) / params[f["name"]]["std"]
        cols.append(v[:, None])
    return np.concatenate(cols, axis=1).astype(np.float32)


def column_names(spec: dict) -> list[str]:
    names = []
    for f in spec["features"]:
        n = f.get("passthrough")
        names += [f"{f['name']}_{i}" for i in range(n)] if n else [f["name"]]
    return names
