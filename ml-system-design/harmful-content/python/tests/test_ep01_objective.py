"""Episode 1: removals at upload must be 95% right and prevent at least a quarter of harmful views."""

import pytest

from ewsb_ml_harmful_content import metrics as M
from ewsb_ml_harmful_content import objective


def contract(world, served, option):
    m = objective.measure(world, served, option)
    print(f"{option}: precision {m['precision']:.3f}, recall {m['recall']:.3f}, accuracy {m['accuracy']:.4f}, "
          f"{m['removals']} removals, harmful views prevented {m['views_prevented']:.3f}")
    assert m["precision"] >= M.PRECISION_TARGET, f"{option}: only {m['precision']:.3f} of removals were harmful"
    assert m["views_prevented"] >= objective.MIN_VIEWS_PREVENTED


@pytest.mark.known_broken
def test_accuracy(world, served):
    contract(world, served, "accuracy")


@pytest.mark.known_broken
def test_max_removals(world, served):
    contract(world, served, "max-removals")


def test_precision_guardrail(world, served):
    contract(world, served, "precision-guardrail")


def test_removing_nothing_is_98_percent_accurate(world):
    assert objective.remove_nothing_accuracy(world) >= 0.98
