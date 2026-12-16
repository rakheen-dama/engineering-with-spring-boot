"""Episode 4: each policy's own threshold catches >= RECALL_BOUND of the policies two-policy posts break."""

import pytest

from ewsb_ml_harmful_content import policies


def contract(world, option):
    m = policies.measure(world, option)
    print(f"{option}: policy recall on two-policy posts {m['two_policy_recall']:.3f} "
          f"(one-policy posts {m['one_policy_recall']:.3f}), precision per policy "
          + ", ".join(f"{k} {v:.3f}" for k, v in m["precision"].items()))
    assert m["two_policy_recall"] >= policies.RECALL_BOUND
    assert m["min_precision"] >= policies.MIN_POLICY_PRECISION


@pytest.mark.known_broken
def test_softmax(world):
    contract(world, "softmax")


def test_sigmoid_heads(world):
    contract(world, "sigmoid-heads")
