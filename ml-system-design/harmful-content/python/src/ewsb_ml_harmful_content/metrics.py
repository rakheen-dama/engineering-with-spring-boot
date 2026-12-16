"""The metrics the contracts use. The guardrail is precision: an automatic removal must be right 95% of the time."""

import numpy as np
from sklearn.metrics import average_precision_score, roc_auc_score

PRECISION_TARGET = 0.95


def auc(labels, scores, weights=None) -> float:
    return float(roc_auc_score(labels, scores, sample_weight=weights))


def pr_auc(labels, scores, weights=None) -> float:
    return float(average_precision_score(labels, scores, sample_weight=weights))


def threshold_for_precision(labels, scores, target: float = PRECISION_TARGET, weights=None) -> float:
    """The lowest score threshold whose removals are at least `target` precise on these rows: walk the scores from
    the top, keep the deepest cut where precision still holds. inf if no cut does (remove nothing)."""
    labels = np.asarray(labels, bool)
    scores = np.asarray(scores, float)
    w = np.ones(len(labels)) if weights is None else np.asarray(weights, float)
    order = np.argsort(-scores, kind="stable")
    s, y, w = scores[order], labels[order], w[order]
    tp, total = np.cumsum(w * y), np.cumsum(w)
    # A cut can only sit between distinct scores: the last row of each run of equal scores.
    last = np.r_[s[1:] != s[:-1], True]
    ok = np.flatnonzero(last & (tp / total >= target))
    return float(s[ok[-1]]) if len(ok) else float("inf")


def precision_recall(labels, removed, weights=None) -> tuple[float, float]:
    labels, removed = np.asarray(labels, bool), np.asarray(removed, bool)
    w = np.ones(len(labels)) if weights is None else np.asarray(weights, float)
    tp = (w * (labels & removed)).sum()
    precision = tp / (w * removed).sum() if removed.any() else 1.0
    recall = tp / max((w * labels).sum(), 1e-12)
    return float(precision), float(recall)


def recall_at_precision(labels, scores, target: float = PRECISION_TARGET, weights=None) -> float:
    """In-sample: the recall of the deepest cut that still holds `target` precision on these rows."""
    t = threshold_for_precision(labels, scores, target, weights)
    return precision_recall(labels, np.asarray(scores) >= t, weights)[1]
