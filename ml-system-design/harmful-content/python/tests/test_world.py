"""The synthetic platform has the properties the episodes rely on."""

import numpy as np

from ewsb_ml_harmful_content import data


def test_harm_is_rare(world):
    assert 0.012 <= world.posts.harmful.mean() <= 0.018


def test_a_fifth_of_harmful_posts_break_two_policies(world):
    p = world.posts
    two = (p.policies[p.harmful].sum(1) == 2).mean()
    assert 0.12 <= two <= 0.25
    assert not p.policies[~p.harmful].any()


def test_scam_halves_alone_are_common_and_never_together_in_benign_posts(world):
    p, d = world.posts, world.directions
    text_half = p.text @ d["text"][1] > 2.5
    image_half = p.image @ d["image"][2] > 2.5
    benign = ~p.harmful
    assert text_half[benign].mean() > 0.10 and image_half[benign].mean() > 0.10
    assert (text_half & image_half)[benign].mean() < 0.01
    assert (text_half & image_half)[p.policies[:, data.SCAM]].mean() > 0.8


def test_reposts_copy_content_bytes_and_harm(world):
    p = world.posts
    repost = np.flatnonzero(p.content_id != np.arange(len(p.content_id)))
    assert 0.12 <= len(repost) / len(p.content_id) <= 0.16
    source = p.content_id[repost]
    assert (p.text[repost] == p.text[source]).all() and (p.harmful[repost] == p.harmful[source]).all()


def test_counters_are_cumulative_and_start_at_zero(world):
    p = world.posts
    for counters in (p.views, p.reports, p.negatives):
        assert (counters[:, 0] == 0).all()
        assert (np.diff(counters, axis=1) >= 0).all()


def test_brigaded_posts_are_reported_like_harmful_ones(world):
    p = world.posts
    rate = lambda m: p.reports[m, -1].sum() / p.views[m, -1].sum()
    benign = ~p.harmful & ~p.controversial
    assert rate(p.controversial) > 10 * rate(benign)
    assert rate(p.controversial) > 0.6 * rate(p.harmful)
