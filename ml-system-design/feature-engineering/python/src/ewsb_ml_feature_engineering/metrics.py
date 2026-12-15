"""The few metrics the contracts use."""

import numpy as np
from sklearn.metrics import roc_auc_score


def auc(labels, scores) -> float:
    return float(roc_auc_score(labels, scores))


def precision_at_k(labels, scores, k: int) -> float:
    """Share of positives among the k highest scores; ties broken by position (stable, so deterministic)."""
    top = np.argsort(-np.asarray(scores), kind="stable")[:k]
    return float(np.asarray(labels)[top].mean())


def recall_at(labels, flagged) -> float:
    labels = np.asarray(labels, dtype=bool)
    return float((labels & np.asarray(flagged, dtype=bool)).sum() / max(labels.sum(), 1))
