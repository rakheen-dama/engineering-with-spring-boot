"""Episode 2: a threshold chosen on 50/50 labelled data must still hold 95% precision on 1.5% live traffic."""

import pytest

from ewsb_ml_harmful_content import imbalance


def contract(world, served, option):
    m = imbalance.measure(world, served, option)
    print(f"{option}: threshold {m['threshold']:.2f}, live precision {m['precision']:.3f}, recall {m['recall']:.3f}")
    assert m["precision"] >= imbalance.PRECISION_BOUND


@pytest.mark.known_broken
def test_balanced_threshold(world, served):
    contract(world, served, "balanced-threshold")


def test_prior_corrected(world, served):
    contract(world, served, "prior-corrected")
