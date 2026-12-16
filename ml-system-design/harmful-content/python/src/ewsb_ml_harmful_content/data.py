"""A synthetic social platform, four weeks long, generated from one seed.

Everything an episode measures is planted here, so it is known and controlled:

- Creators live in a social graph of communities; a few communities post far more harmful content (episode 6).
- About 1.5% of posts are harmful (episodes 1, 2). A harmful post breaks one or two of four policies (episode 4).
- Content is two vectors, text and image, standing in for encoder outputs. Three policies show in one modality;
  "scam" shows only when a text concept and an image concept appear together. Each half alone is common in benign
  posts (episode 5).
- Some benign posts are controversial: they draw reports from people who disagree (brigading), as many as a
  harmful post would (episode 3).
- Views follow a heavy tail. Violence spreads furthest and is the hardest to see in content (episode 7).
- Behaviour arrives over a post's life: views, reports and negative reactions, recorded on a fixed grid of post
  ages (episodes 8-12).
- A share of posts repost earlier content byte for byte (episode 11b).

Weeks: 0-1 train (the labelled set is drawn from here), 2 calibration (a labelled sample of live traffic),
3 test.
"""

from dataclasses import dataclass, field

import numpy as np

DAY = 86_400
HOUR = 3_600

TEXT_DIM = 32
IMAGE_DIM = 32
POLICIES = ("violence", "adult", "hate", "scam")
VIOLENCE, ADULT, HATE, SCAM = range(4)

# Post ages (hours) at which behaviour is recorded. Counters at grid point g hold everything up to that age.
AGES_H = np.array([0, 1 / 12, 0.25, 0.5, 1, 2, 3, 4, 6, 8, 12, 16, 24, 36, 48], dtype=np.float64)
AGE_SECONDS = np.round(AGES_H * 3600).astype(np.int64)   # the same grid in whole seconds (moments both sides use)
VIEW_HALF_LIFE_H = 6.0          # views arrive fast, then tail off: V(a) = R (1 - 2^(-a / 6h)), all of R by 48 h


@dataclass(frozen=True)
class Config:
    seed: int = 7
    days: int = 28
    posts_per_day: int = 25_000
    creators: int = 20_000              # exist on day 0
    new_creators: int = 4_000           # join during the four weeks
    communities: int = 30
    risky_communities: int = 4
    risky_logit: float = 2.4            # how much more often a risky community's members post harmful content
    prevalence: float = 0.015           # share of harmful posts (the base logit is solved for it)
    repost_share: float = 0.15
    controversial_share: float = 0.05
    train_days: int = 14
    calibration_days: int = 7


@dataclass
class Creators:
    community: np.ndarray     # int
    risk: np.ndarray          # logit offset (community + individual)
    followers: np.ndarray     # int
    created_at: np.ndarray    # epoch-ish seconds (0 = start of week 0); negative = before the world starts
    activity: np.ndarray      # relative posting rate
    edges: np.ndarray         # int[m, 2], undirected, each pair once


@dataclass
class Posts:
    creator: np.ndarray        # int
    uploaded_at: np.ndarray    # seconds since the start of week 0
    text: np.ndarray           # float32[n, TEXT_DIM]
    image: np.ndarray          # float32[n, IMAGE_DIM]
    content_id: np.ndarray     # int: equal for a repost and its source (episode 11b hashes the bytes)
    harmful: np.ndarray        # bool
    policies: np.ndarray       # bool[n, 4]
    controversial: np.ndarray  # bool
    reach: np.ndarray          # views the post gets in 48 h if nobody removes it
    views: np.ndarray          # int32[n, len(AGES_H)] cumulative
    reports: np.ndarray        # int32[n, len(AGES_H)] cumulative
    negatives: np.ndarray      # int32[n, len(AGES_H)] cumulative (hides, angry reactions)


@dataclass
class World:
    config: Config
    creators: Creators
    posts: Posts
    directions: dict = field(repr=False)

    @property
    def day(self) -> np.ndarray:
        return self.posts.uploaded_at // DAY

    @property
    def train(self) -> np.ndarray:
        return self.day < self.config.train_days

    @property
    def calibration(self) -> np.ndarray:
        d = self.day
        return (d >= self.config.train_days) & (d < self.config.train_days + self.config.calibration_days)

    @property
    def test(self) -> np.ndarray:
        return self.day >= self.config.train_days + self.config.calibration_days


# Per-view rates. Brigaded posts are reported almost as often as harmful ones.
REPORT_RATE = {"benign": 0.0008, "controversial": 0.012, "harmful": 0.015}
NEGATIVE_RATE = {"benign": 0.010, "controversial": 0.035, "harmful": 0.040}


def _unit_directions(rng, dim, k):
    q, _ = np.linalg.qr(rng.normal(size=(dim, k)))
    return q.T  # k orthonormal rows


def _creators(c: Config, rng) -> Creators:
    n = c.creators + c.new_creators
    community = rng.integers(0, c.communities, n)
    risky = np.zeros(c.communities)
    risky[rng.choice(c.communities, c.risky_communities, replace=False)] = c.risky_logit
    risk = risky[community] + rng.normal(0, 0.6, n)
    followers = np.minimum(np.round(np.exp(rng.normal(4.0, 1.4, n))), 200_000).astype(np.int64)
    created_at = np.concatenate([
        -np.round(rng.exponential(400, c.creators) * DAY + DAY),
        np.sort(rng.uniform(0, c.days * DAY, c.new_creators)).round(),
    ]).astype(np.int64)
    activity = rng.gamma(0.8, 1.0, n)

    # Social graph: ten ties inside the creator's community, two anywhere.
    by_community = [np.flatnonzero(community == k) for k in range(c.communities)]
    src, dst = [], []
    for k, members in enumerate(by_community):
        if len(members) < 2:
            continue
        picks = rng.choice(members, size=(len(members), 10))
        src.append(np.repeat(members, 10))
        dst.append(picks.ravel())
    src.append(np.repeat(np.arange(n), 2))
    dst.append(rng.integers(0, n, 2 * n))
    a, b = np.concatenate(src), np.concatenate(dst)
    keep = a != b
    pairs = np.unique(np.sort(np.stack([a[keep], b[keep]], 1), axis=1), axis=0)
    return Creators(community, risk, followers, created_at, activity, pairs)


def _solve_base(logits, target):
    lo, hi = -20.0, 5.0
    for _ in range(60):
        mid = (lo + hi) / 2
        if (1 / (1 + np.exp(-(mid + logits)))).mean() > target:
            hi = mid
        else:
            lo = mid
    return (lo + hi) / 2


def generate(config: Config = Config()) -> World:
    c, rng = config, np.random.default_rng(config.seed)
    creators = _creators(c, rng)
    n = c.days * c.posts_per_day

    uploaded = np.sort(rng.uniform(0, c.days * DAY, n)).round().astype(np.int64)
    p_creator = creators.activity / creators.activity.sum()
    creator = rng.choice(len(p_creator), n, p=p_creator)
    for _ in range(50):  # a creator can't post before joining: draw again until every post's creator exists
        early = creators.created_at[creator] > uploaded
        if not early.any():
            break
        creator[early] = rng.choice(len(p_creator), early.sum(), p=p_creator)
    creator[creators.created_at[creator] > uploaded] = 0  # vanishingly rare; creator 0 is old

    # Harm: the creator's community and own risk, and new accounts (first month) post more of it.
    age_days = (uploaded - creators.created_at[creator]) / DAY
    logits = creators.risk[creator] + 1.0 * np.exp(-age_days / 30)
    base = _solve_base(logits, c.prevalence)
    harmful = rng.random(n) < 1 / (1 + np.exp(-(base + logits)))

    policies = np.zeros((n, 4), bool)
    first = rng.choice(4, n, p=[0.30, 0.25, 0.25, 0.20])
    policies[np.arange(n), first] = True
    second = (rng.random(n) < 0.20)
    other = (first + rng.integers(1, 4, n)) % 4
    policies[np.arange(n)[second], other[second]] = True
    policies &= harmful[:, None]
    controversial = rng.random(n) < c.controversial_share

    # Content. Noise everywhere; each policy adds its direction with a per-post strength (subtle .. obvious).
    t_dirs = _unit_directions(rng, TEXT_DIM, 3)   # hate, scam (text half), controversy
    i_dirs = _unit_directions(rng, IMAGE_DIM, 3)  # violence, adult, scam (image half)
    text = rng.normal(0, 1, (n, TEXT_DIM))
    image = rng.normal(0, 1, (n, IMAGE_DIM))
    strength = rng.uniform(2.5, 7.0, (n, 4))
    strength[:, VIOLENCE] = rng.uniform(1.5, 4.5, n)        # violence is the hardest to see...
    image += (policies[:, VIOLENCE] * strength[:, VIOLENCE])[:, None] * i_dirs[0]
    image += (policies[:, ADULT] * strength[:, ADULT])[:, None] * i_dirs[1]
    text += (policies[:, HATE] * strength[:, HATE])[:, None] * t_dirs[0]
    # Scam: both halves together. One half alone (never both) shows up in 30% of other posts, at the same strength:
    # a money pitch over an ordinary photo, a product logo under ordinary text.
    alone = rng.random(n)
    half_t = policies[:, SCAM] | (alone < 0.15)
    half_i = policies[:, SCAM] | ((alone >= 0.15) & (alone < 0.30))
    text += (half_t * 5.0)[:, None] * t_dirs[1]
    image += (half_i * 5.0)[:, None] * i_dirs[2]
    text += (controversial * 3.0)[:, None] * t_dirs[2]

    luck = rng.normal(0, 0.7, n)    # reach's luck term (reach itself waits for the reposts' copied labels)

    # Reposts: a copy of an earlier original's content (bytes and all), from a different creator.
    content_id = np.arange(n)
    repost = rng.random(n) < c.repost_share
    originals = np.flatnonzero(~repost)
    copies = np.flatnonzero(repost)
    lo = np.searchsorted(uploaded[originals], uploaded[copies] - 3 * DAY)
    hi = np.searchsorted(uploaded[originals], uploaded[copies])
    copies, lo, hi = copies[hi > lo], lo[hi > lo], hi[hi > lo]
    source = originals[lo + np.floor(rng.random(len(copies)) * (hi - lo)).astype(np.int64)]
    text[copies], image[copies], content_id[copies] = text[source], image[source], source
    harmful[copies], policies[copies], controversial[copies] = harmful[source], policies[source], controversial[source]

    # Reach: followers, then luck. ...and violence (the content's, a repost's included) spreads furthest.
    virality = np.exp(luck + 1.0 * policies[:, VIOLENCE])
    reach = np.maximum(np.round(3.0 * creators.followers[creator] ** 0.7 * virality), 1).astype(np.int64)

    kind = np.where(harmful, "harmful", np.where(controversial, "controversial", "benign"))
    views, reports, negatives = _behaviour(rng, reach, kind)

    posts = Posts(creator, uploaded, text.astype(np.float32), image.astype(np.float32), content_id, harmful,
                  policies, controversial & ~harmful, reach, views, reports, negatives)
    directions = {"text": t_dirs, "image": i_dirs}
    return World(c, creators, posts, directions)


def _behaviour(rng, reach, kind):
    """Cumulative counters on the age grid: views follow the reach curve, reports and negative reactions are
    Poisson in the views that arrived during each step."""
    frac = 1 - 2.0 ** (-AGES_H / VIEW_HALF_LIFE_H)
    frac = frac / frac[-1]
    views = np.floor(reach[:, None] * frac[None, :]).astype(np.int64)
    step_views = np.diff(views, axis=1, prepend=0)
    rr = np.select([kind == "harmful", kind == "controversial"],
                   [REPORT_RATE["harmful"], REPORT_RATE["controversial"]], REPORT_RATE["benign"])
    nr = np.select([kind == "harmful", kind == "controversial"],
                   [NEGATIVE_RATE["harmful"], NEGATIVE_RATE["controversial"]], NEGATIVE_RATE["benign"])
    reports = np.cumsum(rng.poisson(step_views * rr[:, None]), axis=1)
    negatives = np.cumsum(rng.poisson(step_views * nr[:, None]), axis=1)
    return views.astype(np.int32), reports.astype(np.int32), negatives.astype(np.int32)
