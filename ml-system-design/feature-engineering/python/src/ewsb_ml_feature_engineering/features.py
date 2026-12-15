"""Offline features, driven by features.yaml: the same file the Java online path reads.

Two steps, as in the spec:
- `inputs_as_of`: what the online store would hold for each post at its time T, computed from a log of what
  happened (point-in-time: only events, decisions and accounts at or before T count).
- `columns`: inputs -> model columns (transforms, smoothed rates, buckets, standardization, missing indicators),
  with parameters fitted on training rows by `fit_params`.
"""

from dataclasses import dataclass
from pathlib import Path

import numpy as np
import yaml

from .data import DAY, HOUR, REPORT, VIEW, World

SPEC_PATH = Path(__file__).resolve().parents[3] / "features.yaml"
EVENT_KINDS = {"view": VIEW, "report": REPORT}
_KEY = 10**10                  # composite (id, time) keys: id * _KEY + epoch seconds stays well inside int64


def load_spec(path: Path = SPEC_PATH) -> dict:
    return yaml.safe_load(path.read_text())


@dataclass(frozen=True)
class Log:
    """Everything that happened, in the shape the online store receives it."""
    post_creator: np.ndarray        # per post: creator index
    post_uploaded_at: np.ndarray
    post_content_score: np.ndarray  # NaN when the upstream score is absent
    creator_created_at: np.ndarray  # per creator
    creator_followers: np.ndarray
    creator_device: np.ndarray
    event_post: np.ndarray          # per event (view or report)
    event_at: np.ndarray
    event_kind: np.ndarray
    decision_creator: np.ndarray    # per moderator decision on a post
    decision_at: np.ndarray
    decision_removed: np.ndarray

    @staticmethod
    def of(world: World) -> "Log":
        c, p, e = world.creators, world.posts, world.events
        return Log(p.creator, p.uploaded_at, p.content_score.astype(np.float64),
                   c.created_at, c.followers, c.device,
                   e.post, e.at, e.kind,
                   p.creator, p.decided_at, p.harmful)


def decision_times(spec: dict, log: Log) -> np.ndarray:
    return log.post_uploaded_at + spec["decision_delay_seconds"]


def inputs_as_of(spec: dict, log: Log, at: np.ndarray) -> dict[str, np.ndarray]:
    """Point-in-time inputs for every post at its own time `at` (float64; NaN = absent)."""
    n = len(log.post_creator)
    creator = log.post_creator
    out = {}
    for name, source in spec["inputs"].items():
        if "field" in source:
            match source["field"]:
                case "creator.followers":
                    out[name] = log.creator_followers[creator].astype(np.float64)
                case "post.content_score":
                    out[name] = log.post_content_score.astype(np.float64)
                case other:
                    raise ValueError(f"unknown field {other}")
        elif "age_days_of" in source:
            out[name] = (at - log.creator_created_at[creator]) / DAY
        elif "utc_hour_of" in source:
            out[name] = ((log.post_uploaded_at // HOUR) % 24).astype(np.float64)
        elif "count" in source:
            out[name] = _window_count(log, at, EVENT_KINDS[source["count"]], source["window_seconds"], n)
        elif "decayed" in source:
            out[name] = _decayed_count(log, at, EVENT_KINDS[source["decayed"]], source["half_life_seconds"], n)
        elif "creator_decisions" in source:
            decided, removed = _creator_decisions(log, at)
            out[name] = {"decided": decided, "removed": removed}[source["creator_decisions"]]
        elif "device_creators" in source:
            out[name] = _device_creators(log, at)
        else:
            raise ValueError(f"unknown input source for {name}: {source}")
    return out


def _window_count(log: Log, at, kind, window, n):
    t = at[log.event_post]
    hit = (log.event_kind == kind) & (log.event_at > t - window) & (log.event_at <= t)
    return np.bincount(log.event_post[hit], minlength=n).astype(np.float64)


def _decayed_count(log: Log, at, kind, half_life, n):
    t = at[log.event_post]
    hit = (log.event_kind == kind) & (log.event_at <= t)
    weight = np.exp2(-(t[hit] - log.event_at[hit]) / half_life)
    return np.bincount(log.event_post[hit], weights=weight, minlength=n)


def _creator_decisions(log: Log, at):
    """How many of the creator's posts moderators had decided by T, and how many of those they took down."""
    keys = log.decision_creator * _KEY + log.decision_at
    order = np.argsort(keys, kind="stable")
    keys = keys[order]
    removed_cum = np.concatenate([[0], np.cumsum(log.decision_removed[order].astype(np.int64))])
    lo = np.searchsorted(keys, log.post_creator * _KEY, side="left")
    hi = np.searchsorted(keys, log.post_creator * _KEY + at, side="right")
    return (hi - lo).astype(np.float64), (removed_cum[hi] - removed_cum[lo]).astype(np.float64)


def _device_creators(log: Log, at):
    """Accounts registered on the post's creator's device by T (the creator's own included)."""
    keys = np.sort(log.creator_device * _KEY + log.creator_created_at)
    device = log.creator_device[log.post_creator]
    lo = np.searchsorted(keys, device * _KEY, side="left")
    hi = np.searchsorted(keys, device * _KEY + at, side="right")
    return (hi - lo).astype(np.float64)


# --- inputs -> columns ----------------------------------------------------------------------------------------

def _raw_value(feature: dict, inputs: dict, params: dict) -> np.ndarray:
    """The feature before standardization; NaN where it is absent."""
    if "rate" in feature:
        rate = feature["rate"]
        num, den = inputs[rate["numerator"]], inputs[rate["denominator"]]
        prior, c = params[feature["name"]]["prior"], rate["pseudo_count"]
        value = (num + prior * c) / (den + c)
        if feature.get("missing") == "indicator":
            value = np.where(den == 0, np.nan, value)
    else:
        value = inputs[feature["input"]].astype(np.float64)
    match feature.get("transform"):
        case "log1p":
            value = np.log1p(value)
        case "log":
            value = np.log(value)
        case None:
            pass
        case other:
            raise ValueError(f"unknown transform {other}")
    return value


def column_names(spec: dict) -> list[str]:
    names = []
    for f in spec["features"]:
        if "buckets" in f:
            names += [f"{f['name']}_{i}" for i in range(len(f["buckets"]) + 1)]
        else:
            names.append(f["name"])
            if f.get("missing") == "indicator":
                names.append(f"{f['name']}_missing")
    return names


def fit_params(spec: dict, inputs: dict) -> dict:
    """Smoothing priors, means and standard deviations, fitted on training rows only."""
    params = {}
    for f in spec["features"]:
        p = params.setdefault(f["name"], {})
        if "rate" in f:
            num, den = inputs[f["rate"]["numerator"]], inputs[f["rate"]["denominator"]]
            p["prior"] = float(num.sum() / den.sum())
        if f.get("standardize"):
            value = _raw_value(f, inputs, params)
            value = value[~np.isnan(value)]
            p["mean"], p["std"] = float(value.mean()), float(max(value.std(), 1e-12))
    return params


def columns(spec: dict, inputs: dict, params: dict, dropout_rng=None) -> np.ndarray:
    """The model's columns, float64. With `dropout_rng` (training only), rows are dropped to missing at each
    feature's `train_dropout` rate, so the model learns what the missing indicator means."""
    cols = []
    for f in spec["features"]:
        value = _raw_value(f, inputs, params)
        if "buckets" in f:
            index = np.searchsorted(np.asarray(f["buckets"], dtype=np.float64), value, side="right")
            cols += [(index == i).astype(np.float64) for i in range(len(f["buckets"]) + 1)]
            continue
        if f.get("standardize"):
            value = (value - params[f["name"]]["mean"]) / params[f["name"]]["std"]
        if f.get("missing") == "indicator":
            missing = np.isnan(value)
            if dropout_rng is not None and f.get("train_dropout"):
                missing |= dropout_rng.random(len(value)) < f["train_dropout"]
            cols += [np.where(missing, 0.0, value), missing.astype(np.float64)]
        else:
            if np.isnan(value).any():
                raise ValueError(f"{f['name']} is absent in some rows but has no missing rule")
            cols.append(value)
    return np.column_stack(cols)
