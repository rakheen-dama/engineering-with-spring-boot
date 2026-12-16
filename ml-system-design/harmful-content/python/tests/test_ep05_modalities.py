"""Episode 5: at the guardrail, >= SCAM_RECALL_BOUND of scams (visible only in text and image together) removed."""

import pytest

from ewsb_ml_harmful_content import metrics as M
from ewsb_ml_harmful_content import modalities


def contract(world, option):
    m = modalities.measure(world, option)
    print(f"{option}: precision {m['precision']:.3f}, recall {m['recall']:.3f}, "
          f"scam recall {m['scam_recall']:.3f} of {m['scam_posts']}")
    assert m["scam_recall"] >= modalities.SCAM_RECALL_BOUND
    assert m["precision"] >= M.PRECISION_TARGET, f"{option}: removals {m['precision']:.3f} precise"


@pytest.mark.known_broken
def test_unimodal_max(world):
    contract(world, "unimodal-max")


def test_late_fusion(world):
    contract(world, "late-fusion")
