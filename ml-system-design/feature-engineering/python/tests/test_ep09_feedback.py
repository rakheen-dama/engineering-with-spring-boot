"""Episode 9: after ROUNDS retrains on its own reviews, the model flags RECALL_BOUND of the new topic's harm."""

import pytest

from ewsb_ml_feature_engineering import feedback

SEED = 7


def contract(option):
    m = feedback.simulate(option, SEED)
    print(f"{option}: new-topic recall {m['new_topic_recall']:.2f} ({m['new_topic_reviews']} new-topic posts "
          f"reviewed in {feedback.ROUNDS} rounds), known-topic recall {m['known_topic_recall']:.2f}")
    assert m["new_topic_recall"] >= feedback.RECALL_BOUND, (
        f"{option} flags {m['new_topic_recall']:.0%} of the new topic's harmful posts")


@pytest.mark.known_broken
def test_reviewed_only(world):
    contract("reviewed-only")


def test_explore_ipw(world):
    contract("explore-ipw")


def test_the_loop_really_closes():
    assert feedback.simulate("reviewed-only", SEED)["new_topic_recall"] <= 0.15
