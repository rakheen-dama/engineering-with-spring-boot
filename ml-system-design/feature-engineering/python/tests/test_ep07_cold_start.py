"""Episode 7: on creators with no decided post yet, predicted takedowns within CALIBRATION_TOLERANCE of observed."""

import pytest

from ewsb_ml_feature_engineering import coldstart


def contract(world, served, option):
    m = coldstart.measure(world, served, option)
    error = m["cold_predicted"] / m["cold_observed"] - 1
    print(f"{option}: cold slice ({m['cold_share']:.0%} of posts) observed {m['cold_observed']:.3f}, "
          f"predicted {m['cold_predicted']:.3f} ({error:+.1%}); recall cold {m['cold_recall']:.2f}, "
          f"warm {m['warm_recall']:.2f}")
    assert abs(error) <= coldstart.CALIBRATION_TOLERANCE, f"{option} misjudges newcomers by {error:+.1%}"


@pytest.mark.known_broken
def test_mean_impute(world, served):
    contract(world, served, "mean-impute")


def test_missing_sentinel(world, served):
    contract(world, served, "missing-sentinel")


def test_the_indicator_flags_at_least_5_points_more_newcomers(world, served):
    sentinel = coldstart.measure(world, served, "missing-sentinel")["cold_recall"]
    mean = coldstart.measure(world, served, "mean-impute")["cold_recall"]
    assert sentinel - mean >= 0.05
