"""Episode 2: the model's AUC comes within ORACLE_MARGIN of the planted static logit's."""

import pytest

from ewsb_ml_feature_engineering import encodings


def contract(world, option):
    m = encodings.measure(world, option)
    print(f"{option}: AUC {m['auc']:.3f}, oracle {m['oracle_auc']:.3f}")
    assert m["auc"] >= m["oracle_auc"] - encodings.ORACLE_MARGIN, (
        f"{option} ranks with AUC {m['auc']:.3f}; the planted shape allows {m['oracle_auc']:.3f}")


@pytest.mark.known_broken
def test_raw(world):
    contract(world, "raw")


@pytest.mark.known_broken
def test_log_standardized(world):
    contract(world, "log-standardized")


def test_bucketed_hour(world):
    contract(world, "bucketed-hour")
