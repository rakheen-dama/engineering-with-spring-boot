"""Episode 4: posts that break two policies.

Every harmful post breaks one or more of four policies; a fifth of them break two. The content network learns the
policies (labelled set), and each policy gets its own threshold, 97.5% precise for that policy on the calibration week.

- softmax ❌: one distribution over benign + four policies. A post that breaks two policies has to split its
  probability between them, and neither half clears a threshold set on posts that break one.
- sigmoid-heads: four independent yes/no heads (multi-label). Breaking violence says nothing against breaking hate.
"""

import numpy as np

from .data import POLICIES, World
from .mlp import Head, Mlp, Shape
from .models import at_upload, labelled_set

OPTIONS = ("softmax", "sigmoid-heads")
RECALL_BOUND = 0.20              # share of the policies broken by two-policy test posts that their thresholds catch
# Each policy's threshold aims at 97.5% on the calibration week, but a policy has about 600 harmful test posts: over
# six seeds the least precise policy lands at 0.948-0.982. Asserting 0.95 per policy would test sampling noise.
MIN_POLICY_PRECISION = 0.93


def fit(world: World, option: str) -> Mlp:
    p = world.posts
    rows = labelled_set(world)
    shape = Shape(p.text.shape[1], p.image.shape[1], 0)
    Y = p.policies[rows]
    if option == "softmax":
        target = np.c_[~p.harmful[rows], Y].astype(float)
        target /= target.sum(1, keepdims=True)              # a two-policy post is half one, half the other
        return Mlp(shape, [Head("policy", 5, "softmax")]).fit({"policy": target}, p.text[rows], p.image[rows], epochs=40)
    return Mlp(shape, [Head("policy", 4)]).fit({"policy": Y}, p.text[rows], p.image[rows], epochs=40)


def measure(world: World, option: str) -> dict:
    p = world.posts
    net = fit(world, option)

    judged = np.flatnonzero(world.calibration | world.test)
    out = net.predict(p.text[judged], p.image[judged])["policy"]
    probability = np.zeros((len(p.harmful), 4))
    probability[judged] = out[:, 1:] if option == "softmax" else out

    test = np.flatnonzero(world.test)
    two = p.policies[test].sum(1) == 2
    one = p.policies[test].sum(1) == 1
    caught_two = caught_one = 0
    precision = {}
    for k, name in enumerate(POLICIES):
        r = at_upload(world, lambda i, k=k: probability[i, k], labels=p.policies[:, k])
        precision[name] = r["precision"]
        caught_two += int((r["removed"] & p.policies[test, k] & two).sum())
        caught_one += int((r["removed"] & p.policies[test, k] & one).sum())
    return {"two_policy_recall": caught_two / int(p.policies[test][two].sum()),
            "one_policy_recall": caught_one / int(p.policies[test][one].sum()),
            "two_policy_posts": int(two.sum()), "precision": precision, "min_precision": min(precision.values())}
