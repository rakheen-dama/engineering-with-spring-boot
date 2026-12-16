"""Episode 6: who posted it.

A creator's community says a lot about what they post: a few communities post most of the harmful content. The
question is how to represent the creator so that it still works for creators who joined after the model was trained.
Each option gives the creator a vector; a logistic regression on that vector alone predicts harm, trained on the
training weeks, judged by AUC on the posts that creators who joined later make in the following two weeks.

- id-embedding ❌: one learned weight per creator (one-hot creator id). It memorises the creators it saw; a new
  creator is all zeros.
- transductive ❌: a spectral embedding of the social graph at training time. Every creator in that graph gets a good
  vector; a creator who joined later isn't in it and gets the average.
- inductive: the mean of the creator's neighbours' vectors (GraphSAGE's mean aggregator, one layer). It is computed
  from the graph at serving time, so a new creator has one as soon as they have ties.
"""

import numpy as np
import scipy.sparse as sp
from sklearn.linear_model import LogisticRegression

from . import graph
from . import metrics as M
from .data import DAY, World

OPTIONS = ("id-embedding", "transductive", "inductive")
NEW_CREATOR_AUC_BOUND = 0.62


def vectors(world: World, option: str):
    cutoff = world.config.train_days * DAY
    n = len(world.creators.community)
    if option == "id-embedding":
        return sp.identity(n, format="csr")
    base = graph.transductive(world, cutoff)
    return base if option == "transductive" else graph.inductive(world, base, cutoff, at=world.config.days * DAY + 1)


def measure(world: World, option: str) -> dict:
    p = world.posts
    z = vectors(world, option)
    train = np.flatnonzero(world.train)
    model = LogisticRegression(max_iter=2_000).fit(z[p.creator[train]], p.harmful[train])
    joined_later = world.creators.created_at[p.creator] >= world.config.train_days * DAY
    new = np.flatnonzero(~world.train & joined_later)
    old = np.flatnonzero(world.test & ~joined_later)
    score = lambda i: model.predict_proba(z[p.creator[i]])[:, 1]
    return {"new_creator_auc": M.auc(p.harmful[new], score(new)),
            "old_creator_auc": M.auc(p.harmful[old], score(old)),
            "train_auc": M.auc(p.harmful[train], score(train)),
            "new_creator_posts": int(len(new)), "new_creator_harmful": int(p.harmful[new].sum())}
