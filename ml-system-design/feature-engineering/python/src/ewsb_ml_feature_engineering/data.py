"""The synthetic world: creators upload short videos, viewers watch and report them, moderators take some down.

One seed generates everything. Each effect an episode measures is planted here, so it is known and controlled:

- harm falls log-linearly with the creator's follower count, a power-law number (episode 2);
- harm peaks at night: the upload hour matters, but not monotonically (episode 2);
- viewers report harmful posts five times as often per view (benign posts get reported too), and many posts have only a handful of views
  in their first hour (episode 3);
- a spam ring shares a few devices among many accounts (episodes 4 and 10);
- a creator's first post is riskier, whatever the account's age: spammers buy aged accounts (episode 7);
- what happens after the decision point exists too: lifetime totals and every moderator decision (episode 5).

The label is `harmful`: moderators take the post down `decided_at`, 6 to 24 hours after upload.
"""

from dataclasses import dataclass

import numpy as np

START = 1_767_225_600          # 2026-01-01T00:00:00Z
HOUR = 3_600
DAY = 86_400
EVENT_HORIZON = 2 * HOUR       # view and report events are generated for each post's first two hours
VIEW, REPORT = 0, 1

# The planted model of harm, on the logit scale.
INTERCEPT = -3.7
FOLLOWERS_EFFECT = -0.45        # per unit of ln(1 + followers)
NIGHT_EFFECT = 1.5              # amplitude of a daily cycle peaking at 02:00 UTC
AGE_EFFECT = -0.3               # per unit of ln(1 + account age in days)
SPAMMER_EFFECT = 1.8
FIRST_POST_EFFECT = 1.8
QUALITY_SD = 0.8                # a creator's persistent, unobserved tendency
REPORT_PROBABILITY = {True: 0.05, False: 0.01}    # per view: viewers report what they dislike, too


@dataclass(frozen=True)
class Config:
    seed: int = 7
    creators: int = 25_000
    posts: int = 60_000
    days: int = 28
    train_days: int = 21           # posts uploaded before day 21 train; the last week tests
    spammer_share: float = 0.05
    ring_devices: int = 30


@dataclass(frozen=True)
class Creators:
    created_at: np.ndarray         # int64 epoch seconds
    followers: np.ndarray          # int64
    device: np.ndarray             # int64; ring devices are 0..ring_devices-1, everyone else has their own
    spammer: np.ndarray            # bool, latent
    quality: np.ndarray            # float, latent


@dataclass(frozen=True)
class Posts:
    creator: np.ndarray            # int64 index into Creators
    uploaded_at: np.ndarray        # int64, sorted ascending
    content_score: np.ndarray      # float64 in (0, 1): an upstream classifier's output, known at upload
    harmful: np.ndarray            # bool: the label
    decided_at: np.ndarray         # int64: when moderators decided (taken down if harmful)
    first_post: np.ndarray         # bool, latent: the creator's first post
    views_total: np.ndarray        # int64: lifetime views, counted when the dataset is exported (a leak)
    reports_total: np.ndarray      # int64: lifetime reports, counted when the dataset is exported (a leak)


@dataclass(frozen=True)
class Events:
    post: np.ndarray               # int64 index into Posts
    at: np.ndarray                 # int64 epoch seconds
    kind: np.ndarray               # int8: VIEW or REPORT; sorted by (post, at)


@dataclass(frozen=True)
class World:
    config: Config
    creators: Creators
    posts: Posts
    events: Events

    @property
    def train(self) -> np.ndarray:
        return self.posts.uploaded_at < START + self.config.train_days * DAY

    @property
    def test(self) -> np.ndarray:
        return ~self.train


def sigmoid(z):
    return 1.0 / (1.0 + np.exp(-z))


def generate(config: Config = Config()) -> World:
    rng = np.random.default_rng(config.seed)
    creators = _creators(config, rng)
    posts, rate = _posts(config, creators, rng)
    events, reports_2h, views_2h = _events(posts, rate, rng)

    # Lifetime totals: a harmful post is visible until it is taken down, a benign one for three days.
    alive_hours = np.where(posts.harmful, (posts.decided_at - posts.uploaded_at) / HOUR, 72.0)
    extra_views = rng.poisson(rate * (alive_hours - EVENT_HORIZON / HOUR))
    p_report = np.where(posts.harmful, REPORT_PROBABILITY[True], REPORT_PROBABILITY[False])
    posts = Posts(**{**posts.__dict__,
                     "views_total": views_2h + extra_views,
                     "reports_total": reports_2h + rng.binomial(extra_views, p_report)})
    return World(config, creators, posts, events)


def _creators(config: Config, rng) -> Creators:
    n = config.creators
    spammer = rng.random(n) < config.spammer_share
    age_days = rng.exponential(400, n) + 1
    created_at = START - (age_days * DAY).astype(np.int64)
    # Half the ring's accounts are registered during the month, the other half are bought aged accounts.
    fresh = spammer & (rng.random(n) < 0.5)
    created_at[fresh] = START + rng.integers(-5 * DAY, (config.days - 1) * DAY, fresh.sum())
    followers = np.floor(rng.lognormal(5.0, 2.0, n)).astype(np.int64)
    followers[spammer] = np.floor(rng.lognormal(3.0, 1.5, spammer.sum())).astype(np.int64)
    device = 1_000_000 + np.arange(n, dtype=np.int64)
    device[spammer] = rng.integers(0, config.ring_devices, spammer.sum())
    quality = rng.normal(0.0, QUALITY_SD, n)
    return Creators(created_at, followers, device, spammer, quality)


def _posts(config: Config, creators: Creators, rng):
    n = config.posts
    weight = rng.gamma(0.7, 1.0, config.creators)
    weight[creators.spammer] *= 3
    creator = rng.choice(config.creators, size=n, p=weight / weight.sum())
    end = START + config.days * DAY
    earliest = np.maximum(START, creators.created_at[creator] + HOUR)
    uploaded_at = earliest + (rng.random(n) * (end - earliest)).astype(np.int64)
    order = np.argsort(uploaded_at, kind="stable")
    creator, uploaded_at = creator[order], uploaded_at[order]

    first_post = np.zeros(n, dtype=bool)
    first_post[np.unique(creator, return_index=True)[1]] = True

    followers = creators.followers[creator]
    hour = (uploaded_at // HOUR) % 24
    age_days = (uploaded_at - creators.created_at[creator]) / DAY
    z = (INTERCEPT
         + FOLLOWERS_EFFECT * (np.log1p(followers) - 5.0)
         + NIGHT_EFFECT * np.cos(2 * np.pi * (hour - 2) / 24)
         + AGE_EFFECT * (np.log1p(age_days) - 5.0)
         + SPAMMER_EFFECT * creators.spammer[creator]
         + creators.quality[creator]
         + FIRST_POST_EFFECT * first_post)
    harmful = rng.random(n) < sigmoid(z)
    content_score = sigmoid(1.1 * (2 * harmful - 1) + rng.normal(0.0, 1.1, n))
    decided_at = uploaded_at + 6 * HOUR + rng.integers(0, 18 * HOUR, n)
    views_per_hour = np.minimum(300.0, 1.5 + 0.6 * np.sqrt(followers))
    empty = np.zeros(n, dtype=np.int64)
    return Posts(creator.astype(np.int64), uploaded_at, content_score, harmful, decided_at, first_post,
                 empty, empty), views_per_hour


def _events(posts: Posts, views_per_hour, rng):
    n = len(posts.creator)
    views = rng.poisson(views_per_hour * EVENT_HORIZON / HOUR)
    view_post = np.repeat(np.arange(n, dtype=np.int64), views)
    view_at = posts.uploaded_at[view_post] + rng.integers(0, EVENT_HORIZON, len(view_post))
    p_report = np.where(posts.harmful, REPORT_PROBABILITY[True], REPORT_PROBABILITY[False])[view_post]
    reported = rng.random(len(view_post)) < p_report
    report_post = view_post[reported]
    report_at = view_at[reported] + rng.exponential(120.0, reported.sum()).astype(np.int64)

    post = np.concatenate([view_post, report_post])
    at = np.concatenate([view_at, report_at])
    kind = np.concatenate([np.full(len(view_post), VIEW, np.int8), np.full(len(report_post), REPORT, np.int8)])
    order = np.lexsort((kind, at, post))
    events = Events(post[order], at[order], kind[order])
    return events, np.bincount(report_post, minlength=n), views
