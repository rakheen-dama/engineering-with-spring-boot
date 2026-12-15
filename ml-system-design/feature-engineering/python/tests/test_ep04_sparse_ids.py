"""Episode 4: the device table fits ROW_BUDGET rows and loses at most AUC_TOLERANCE against the vocabulary."""

import pytest

from ewsb_ml_feature_engineering import hashing


@pytest.fixture(scope="module")
def vocab_auc(world):
    return hashing.measure(world, "vocab")["auc"]


def contract(world, vocab_auc, option):
    m = hashing.measure(world, option)
    print(f"{option}: {m['rows']} rows for {m['distinct_train_devices']} devices, AUC {m['auc']:.3f} "
          f"(vocab {vocab_auc:.3f})")
    assert m["rows"] <= hashing.ROW_BUDGET, f"{option} needs {m['rows']} rows; the budget is {hashing.ROW_BUDGET}"
    assert m["auc"] >= vocab_auc - hashing.AUC_TOLERANCE


@pytest.mark.known_broken
def test_vocab(world, vocab_auc):
    contract(world, vocab_auc, "vocab")


def test_hashed(world, vocab_auc):
    contract(world, vocab_auc, "hashed")


def test_collisions_follow_the_birthday_bound(world):
    device = world.creators.device[world.posts.creator][world.train]
    measured, predicted = hashing.collision_share(device)
    print(f"share of devices sharing a row: measured {measured:.3f}, predicted {predicted:.3f}")
    assert abs(measured - predicted) <= hashing.COLLISION_TOLERANCE
