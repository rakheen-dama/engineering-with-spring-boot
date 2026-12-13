import numpy as np

from ewsb_ml_feature_engineering import data


def test_same_seed_same_world(world):
    again = data.generate(data.Config())
    assert np.array_equal(again.posts.harmful, world.posts.harmful)
    assert np.array_equal(again.events.at, world.events.at)


def test_planted_signals_are_there(world):
    p = world.posts
    assert 0.10 <= p.harmful.mean() <= 0.18
    assert p.harmful[p.first_post].mean() > 1.5 * p.harmful[~p.first_post].mean()
    spam = world.creators.spammer[p.creator]
    assert p.harmful[spam].mean() > 3 * p.harmful[~spam].mean()
