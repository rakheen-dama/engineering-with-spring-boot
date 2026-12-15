"""Episode 5: offline AUC within REPLAY_TOLERANCE of what the same model scores on inputs as served at T."""

import pytest

from ewsb_ml_feature_engineering import leakage


def contract(world, served, option):
    m = leakage.measure(world, served, option)
    print(f"{option}: offline AUC {m['offline_auc']:.3f}, replay AUC {m['replay_auc']:.3f}")
    assert abs(m["offline_auc"] - m["replay_auc"]) <= leakage.REPLAY_TOLERANCE, (
        f"{option}: offline says {m['offline_auc']:.3f}, serving gets {m['replay_auc']:.3f}")


@pytest.mark.known_broken
def test_all_time(world, served):
    contract(world, served, "all-time")


def test_point_in_time(world, served):
    contract(world, served, "point-in-time")


def test_the_leak_flatters_offline_by_at_least_0_15(world, served):
    m = leakage.measure(world, served, "all-time")
    assert m["offline_auc"] - m["replay_auc"] >= 0.15


def test_the_leaky_model_is_also_worse_when_served(world, served):
    leaky = leakage.measure(world, served, "all-time")["replay_auc"]
    honest = leakage.measure(world, served, "point-in-time")["replay_auc"]
    assert honest - leaky >= 0.10
