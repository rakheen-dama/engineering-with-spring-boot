"""Episode 4: an ID with a long tail.

The device a post was uploaded from is a categorical with one value per account, except for the spam ring's
few shared devices. The model learns a weight per device (one-hot columns, a sparse logistic regression).

- vocab:  one row per device seen in training. The table grows with every new device, without bound; a device
          first seen after training has no row.
- hashed: the hashing trick (Weinberger et al., 2009): a stable hash of the ID, modulo a fixed number of rows.
          Long-tail devices share rows; a ring device has so many posts that it dominates its row anyway.

Contract: the table fits ROW_BUDGET rows (under a third of the devices seen in training), and test AUC is at
most AUC_TOLERANCE below the vocabulary's. What the long tail loses is per-account memory: in this world a
device is an account, and a shared row blurs accounts together. Getting within 0.01 of the vocabulary takes
2^15 rows here, more than the vocabulary has (README sweep): hashing buys a fixed table, not free accuracy.
Collisions follow the birthday bound: with n IDs in m rows, an ID shares its row with probability
1 - (1 - 1/m)^(n - 1), about 1 - e^(-n/m).
"""

import numpy as np
from scipy import sparse

from . import data
from .metrics import auc
from .train import fit_logistic

OPTIONS = ("vocab", "hashed")
ROW_BUDGET = 2**12
AUC_TOLERANCE = 0.05           # seeds 0-4 and 7: hashed is 0.026-0.034 below vocab (13.4k-13.7k rows)
COLLISION_TOLERANCE = 0.01     # measured vs birthday-bound prediction: within 0.002 on the same seeds


def stable_hash(ids: np.ndarray) -> np.ndarray:
    """splitmix64's finalizer: the same 64-bit value on every run and machine (Python's hash() is salted)."""
    z = ids.astype(np.uint64) + np.uint64(0x9E3779B97F4A7C15)
    z = (z ^ (z >> np.uint64(30))) * np.uint64(0xBF58476D1CE4E5B9)
    z = (z ^ (z >> np.uint64(27))) * np.uint64(0x94D049BB133111EB)
    return z ^ (z >> np.uint64(31))


def rows(option: str, device: np.ndarray, train: np.ndarray) -> tuple[np.ndarray, int]:
    """Each post's row in the table (-1: no row) and the table's size."""
    match option:
        case "vocab":
            vocabulary, index = np.unique(device[train], return_inverse=True)
            row = np.full(len(device), -1, dtype=np.int64)
            row[train] = index
            position = np.searchsorted(vocabulary, device[~train])
            known = (position < len(vocabulary)) & (vocabulary[np.minimum(position, len(vocabulary) - 1)] == device[~train])
            row[np.flatnonzero(~train)[known]] = position[known]
            return row, len(vocabulary)
        case "hashed":
            return (stable_hash(device) % np.uint64(ROW_BUDGET)).astype(np.int64), ROW_BUDGET
    raise ValueError(option)


def one_hot(row: np.ndarray, size: int) -> sparse.csr_matrix:
    present = row >= 0
    return sparse.csr_matrix((np.ones(present.sum()), (np.flatnonzero(present), row[present])),
                             shape=(len(row), size))


def collision_share(device: np.ndarray) -> tuple[float, float]:
    """Share of distinct IDs that share their row with another ID, measured and predicted."""
    ids = np.unique(device)
    counts = np.bincount((stable_hash(ids) % np.uint64(ROW_BUDGET)).astype(np.int64), minlength=ROW_BUDGET)
    measured = float((counts[counts > 1]).sum() / len(ids))
    predicted = 1 - (1 - 1 / ROW_BUDGET) ** (len(ids) - 1)
    return measured, predicted


def measure(world: data.World, option: str) -> dict:
    device = world.creators.device[world.posts.creator]
    train, test, y = world.train, world.test, world.posts.harmful
    row, size = rows(option, device, train)
    X = one_hot(row, size)
    model = fit_logistic(X[train], y[train])
    return {"rows": size, "auc": auc(y[test], model.predict_proba(X[test])[:, 1]),
            "distinct_train_devices": int(len(np.unique(device[train])))}
