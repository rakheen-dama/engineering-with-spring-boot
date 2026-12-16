"""Episode 13: with 1,000 labels per arm, the prevalence estimate is unbiased (within 5%) and within 25% of the
truth in at least 90% of repeats, in both arms of the A/B test."""

import pytest

from ewsb_ml_harmful_content import online_eval as oe


@pytest.fixture(scope="module")
def arms(world, served):
    return oe.arms(world, served)


def contract(world, served, arms, option):
    m = oe.measure(world, served, option, arms)
    for name, r in m.items():
        print(f"{option} {name}: truth {r['truth']:.4f}, mean estimate {r['mean']:.4f} (bias {r['bias']:+.3f}), "
              f"within 25% in {r['share_within']:.2f} of {oe.REPEATS} repeats")
    for name, r in m.items():
        assert abs(r["bias"]) <= oe.MAX_BIAS, f"{option} {name}: biased by {r['bias']:+.3f}"
        assert r["share_within"] >= oe.MIN_SHARE_WITHIN, f"{option} {name}: within 25% only {r['share_within']:.2f}"


@pytest.mark.known_broken
def test_uniform(world, served, arms):
    contract(world, served, arms, "uniform")


@pytest.mark.known_broken
def test_flagged_only(world, served, arms):
    contract(world, served, arms, "flagged-only")


def test_importance_sampled(world, served, arms):
    contract(world, served, arms, "importance-sampled")


def test_the_candidate_arm_serves_fewer_harmful_views(world, served, arms):
    m = oe.measure(world, served, "uniform", arms)
    assert m["candidate"]["truth"] < 0.8 * m["control"]["truth"]
