"""Episode 9: a model that chooses its own labels.

Moderators can review REVIEW_SHARE of each day's posts, and they review what the model flags. Their decisions are
the next training set. So a kind of harm the model scores low never gets reviewed, never gets labelled, and the
retrained model keeps scoring it low: the loop closes on itself.

The world here is small and its own: each post has a content score and an early report signal, both informative
for the topics the model was first trained on, plus a topic. From round 1 a new topic appears (a community in a
language the content classifier wasn't trained on, whose viewers rarely report): half its posts are harmful, but
its content and report signals look benign. Only the topic column could reveal it, and only labels can teach it.

- reviewed-only: review the top REVIEW_SHARE by score; retrain on everything reviewed so far.
- explore-ipw:   spend EXPLORE_SHARE of the review budget on posts picked uniformly at random from the rest, log
                 each review's probability of being chosen (its propensity: 1 for the top, n_random / n_rest for the
                 others), and retrain with weights 1 / propensity (inverse propensity weighting), so the reviewed
                 set stands for the whole day's posts.

Contract: after ROUNDS rounds, on a fresh fully-labelled day, the model flags (top REVIEW_SHARE) at least
RECALL_BOUND of the new topic's harmful posts.
"""

from dataclasses import dataclass

import numpy as np

from .metrics import recall_at
from .train import fit_logistic

OPTIONS = ("reviewed-only", "explore-ipw")
ROUNDS = 5
DAY_POSTS = 10_000
REVIEW_SHARE = 0.10
EXPLORE_SHARE = 0.20
TOPICS = 8                     # known topics 0..7; topic 8 is new
NEW_TOPIC_SHARE = 0.06
# Seeds 0-4 and 7 after 5 rounds: reviewed-only 0.050-0.081, explore-ipw 0.476-0.589. Within the new topic
# nothing tells harmful from benign, so with a 10% review budget about half is the ceiling.
RECALL_BOUND = 0.35


@dataclass(frozen=True)
class Day:
    X: np.ndarray
    harmful: np.ndarray
    new_topic: np.ndarray


def day(rng, with_new_topic: bool) -> Day:
    n = DAY_POSTS
    new = (rng.random(n) < NEW_TOPIC_SHARE) if with_new_topic else np.zeros(n, dtype=bool)
    topic = np.where(new, TOPICS, rng.integers(0, TOPICS, n))
    harmful = rng.random(n) < np.where(new, 0.5, 0.10)
    signal = np.where(new, 0.0, 1.2 * (2 * harmful - 1))      # the new topic's signals carry no information
    content = signal + rng.normal(0, 1.2, n) - 0.8 * new        # ...and look benign
    reports = signal + rng.normal(0, 1.5, n) - 0.8 * new
    one_hot = np.eye(TOPICS + 1)[topic]
    return Day(np.column_stack([content, reports, one_hot]), harmful, new)


def review(option: str, scores: np.ndarray, rng) -> tuple[np.ndarray, np.ndarray]:
    """Indices moderators review and the weight each label gets in training."""
    n, budget = len(scores), int(REVIEW_SHARE * len(scores))
    order = np.argsort(-scores, kind="stable")
    if option == "reviewed-only":
        return order[:budget], np.ones(budget)
    explore = int(EXPLORE_SHARE * budget)
    top, rest = order[:budget - explore], order[budget - explore:]
    random = rng.choice(rest, explore, replace=False)
    propensity = explore / len(rest)
    return np.concatenate([top, random]), np.concatenate([np.ones(len(top)), np.full(explore, 1 / propensity)])


def simulate(option: str, seed: int) -> dict:
    rng = np.random.default_rng(seed)
    history = day(rng, with_new_topic=False)                     # fully labelled history, before the new topic
    X, y, w = [history.X], [history.harmful], [np.ones(DAY_POSTS)]
    model = fit_logistic(history.X, history.harmful)
    reviewed_new = 0
    for _ in range(ROUNDS):
        today = day(rng, with_new_topic=True)
        chosen, weight = review(option, model.predict_proba(today.X)[:, 1], rng)
        reviewed_new += int(today.new_topic[chosen].sum())
        X.append(today.X[chosen]), y.append(today.harmful[chosen]), w.append(weight)
        model = fit_logistic(np.vstack(X), np.concatenate(y), sample_weight=np.concatenate(w))
    fresh = day(rng, with_new_topic=True)
    scores = model.predict_proba(fresh.X)[:, 1]
    flagged = scores >= np.quantile(scores, 1 - REVIEW_SHARE)
    target = fresh.new_topic
    return {"new_topic_recall": recall_at(fresh.harmful[target], flagged[target]),
            "known_topic_recall": recall_at(fresh.harmful[~target], flagged[~target]),
            "new_topic_reviews": reviewed_new}
