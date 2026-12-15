"""Episode 10: test AUC under the ring's content attack is at most ATTACK_TOLERANCE below the clean AUC."""

import pytest

from ewsb_ml_feature_engineering import adversarial


def contract(world, served, option):
    m = adversarial.measure(world, served, option)
    print(f"{option}: clean AUC {m['clean_auc']:.3f}, attacked {m['attacked_auc']:.3f}")
    assert m["clean_auc"] - m["attacked_auc"] <= adversarial.ATTACK_TOLERANCE, (
        f"{option} falls from AUC {m['clean_auc']:.3f} to {m['attacked_auc']:.3f} under attack")


@pytest.mark.known_broken
def test_content_only(world, served):
    contract(world, served, "content-only")


def test_mixed_groups(world, served):
    contract(world, served, "mixed-groups")


def test_content_alone_loses_at_least_0_15(world, served):
    m = adversarial.measure(world, served, "content-only")
    assert m["clean_auc"] - m["attacked_auc"] >= 0.15
