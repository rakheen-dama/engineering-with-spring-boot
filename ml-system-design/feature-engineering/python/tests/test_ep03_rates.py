"""Episode 3: ranking test-week posts by the first hour's report rate alone, AUC >= AUC_BOUND."""

import pytest

from ewsb_ml_feature_engineering import rates


def contract(world, served, option):
    m = rates.measure(world, served, option)
    print(f"{option}: AUC {m['auc']:.3f}, precision@{rates.PRECISION_K} {m['precision']:.2f}, "
          f"median views in the top {rates.PRECISION_K}: {m['median_views_in_top']:.0f}")
    assert m["auc"] >= rates.AUC_BOUND, f"{option} ranks posts with AUC {m['auc']:.3f}"


@pytest.mark.known_broken
def test_raw_rate(world, served):
    contract(world, served, "raw-rate")


def test_smoothed_rate(world, served):
    contract(world, served, "smoothed-rate")


def test_smoothing_is_worth_at_least_0_12_auc(world, served):
    gain = rates.measure(world, served, "smoothed-rate")["auc"] - rates.measure(world, served, "raw-rate")["auc"]
    assert gain >= 0.12
