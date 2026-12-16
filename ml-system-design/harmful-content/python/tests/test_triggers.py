"""features.yaml's trigger rule, on hand-made counters (Java's Milestones implements the same rule)."""

import numpy as np

from ewsb_ml_harmful_content import features as fx


def spec():
    return {"triggers": {"on_create": True, "report_counts": "doubling", "view_counts": [10, 100]}}


def test_upload_always_scores():
    views = np.zeros((1, 3), int)
    assert fx.fired(spec(), views, views).tolist() == [[True, False, False]]


def test_reports_trigger_at_powers_of_two_and_several_in_one_step_score_once():
    views = np.zeros((1, 6), int)
    reports = np.array([[0, 1, 2, 3, 4, 9]])
    assert fx.fired(spec(), views, reports).tolist() == [[True, True, True, False, True, True]]


def test_views_trigger_at_milestones():
    views = np.array([[0, 9, 10, 99, 250, 260]])
    reports = np.zeros((1, 6), int)
    assert fx.fired(spec(), views, reports).tolist() == [[True, False, True, False, True, False]]

