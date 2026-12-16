"""Episode 5: text and image together.

Three policies show in one modality. Scam shows only in the combination: a money pitch in the text *and* a product
logo in the image. Each half alone is common in benign posts (a pitch over an ordinary photo, a logo under ordinary
text), so neither modality alone can tell.

- unimodal-max ❌: a text model and an image model, each trained on harm, the post scored by the higher of the two.
- late-fusion: text and image towers, concatenated, then a shared layer that can see both at once.
"""

import numpy as np

from .data import SCAM, World
from .mlp import Head, Mlp, Shape
from .models import at_upload, labelled_set

OPTIONS = ("unimodal-max", "late-fusion")
SCAM_RECALL_BOUND = 0.10


def scorer(world: World, option: str):
    p = world.posts
    rows = labelled_set(world)
    y = {"harm": p.harmful[rows]}
    if option == "late-fusion":
        net = Mlp(Shape(p.text.shape[1], p.image.shape[1], 0), [Head("harm")]).fit(y, p.text[rows], p.image[rows], epochs=40)
        return lambda i: net.logit("harm", p.text[i], p.image[i])
    text = Mlp(Shape(p.text.shape[1], 0, 0), [Head("harm")]).fit(y, p.text[rows], None, epochs=40)
    image = Mlp(Shape(0, p.image.shape[1], 0), [Head("harm")]).fit(y, None, p.image[rows], epochs=40)
    return lambda i: np.maximum(text.logit("harm", p.text[i]), image.logit("harm", None, p.image[i]))


def measure(world: World, option: str) -> dict:
    p = world.posts
    out = at_upload(world, scorer(world, option))
    test = np.flatnonzero(world.test)
    scam_only = p.policies[test, SCAM] & (p.policies[test].sum(1) == 1)
    removed = out.pop("removed")
    out["scam_recall"] = float((removed & scam_only).sum() / scam_only.sum())
    out["scam_posts"] = int(scam_only.sum())
    return out
