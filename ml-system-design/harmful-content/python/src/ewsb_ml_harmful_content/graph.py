"""Creator representations from the social graph (episode 6).

- transductive: a spectral embedding of the graph as it stood at training time (the top eigenvectors of the
  normalized adjacency). Every creator in that graph gets a vector; a creator who joined later has none and gets
  the average.
- inductive: a creator's vector is computed from their neighbours, the way GraphSAGE's mean aggregator does: the
  mean of the neighbours' transductive vectors. It's a function of the neighbourhood, not a lookup, so it works for a
  creator who joined after training, as soon as they have ties. Old and new creators go through the same function.
"""

import numpy as np
import scipy.sparse as sp
from scipy.sparse.linalg import eigsh

from .data import World

EMBEDDING_DIM = 24


def adjacency(world: World, members: np.ndarray) -> sp.csr_matrix:
    """Ties between creators where both ends are in `members` (bool per creator)."""
    n = len(world.creators.community)
    e = world.creators.edges
    keep = members[e[:, 0]] & members[e[:, 1]]
    a, b = e[keep, 0], e[keep, 1]
    m = sp.coo_matrix((np.ones(2 * len(a)), (np.r_[a, b], np.r_[b, a])), shape=(n, n))
    return m.tocsr()


def transductive(world: World, cutoff: int, dim: int = EMBEDDING_DIM) -> np.ndarray:
    """float[creators, dim]; creators who joined after `cutoff` (seconds) get the mean of the others."""
    known = world.creators.created_at < cutoff
    adj = adjacency(world, known)
    deg = np.asarray(adj.sum(1)).ravel()
    inv = np.where(deg > 0, 1 / np.sqrt(np.maximum(deg, 1)), 0)
    norm = sp.diags(inv) @ adj @ sp.diags(inv)
    _, vecs = eigsh(norm, k=dim + 1, which="LA", v0=np.random.default_rng(0).random(adj.shape[0]))
    z = vecs[:, :-1] * np.sqrt(adj.shape[0])    # drop the top (degree) eigenvector; unit variance-ish
    z[~known] = z[known].mean(axis=0)
    return z


def inductive(world: World, base: np.ndarray, cutoff: int, at: int) -> np.ndarray:
    """Mean of each creator's neighbours' `base` vectors, over neighbours who joined before `cutoff` (those have a
    trained vector) and before `at` (the graph as it stands when the score is asked for)."""
    created = world.creators.created_at
    adj = adjacency(world, created < at)
    has_vector = (created < cutoff).astype(float)
    weights = adj @ sp.diags(has_vector)
    deg = np.asarray(weights.sum(1)).ravel()
    out = (weights @ base) / np.maximum(deg, 1)[:, None]
    out[deg == 0] = base[created < cutoff].mean(axis=0)
    return out
