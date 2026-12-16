"""Episode 3: with 600 labels and plentiful report rates, recall at the guardrail >= RECALL_BOUND."""

import pytest

from ewsb_ml_harmful_content import metrics as M
from ewsb_ml_harmful_content import weak_labels


def contract(world, option):
    m = weak_labels.measure(world, option)
    print(f"{option}: precision {m['precision']:.3f}, recall {m['recall']:.3f}, "
          f"brigaded posts removed {m['brigaded_removed']}")
    assert m["recall"] >= weak_labels.RECALL_BOUND, f"{option} removes {m['recall']:.3f} of harmful posts"
    assert m["precision"] >= M.PRECISION_TARGET, f"{option}: removals {m['precision']:.3f} precise"


@pytest.mark.known_broken
def test_gold_only(world):
    contract(world, "gold-only")


@pytest.mark.known_broken
def test_reports_as_labels(world):
    contract(world, "reports-as-labels")


def test_multi_task(world):
    contract(world, "multi-task")
