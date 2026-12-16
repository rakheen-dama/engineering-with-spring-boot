"""Train the served system and export what the Java side needs.

    python -m ewsb_ml_harmful_content.train --out ../build/ml

build/ml/main/ (served, on the app's classpath under ml/):
  encoder.onnx          content towers: text float32[n, 32], image float32[n, 32] -> embedding float32[n, 32]
  head.onnx             embedding + other float32[n, columns] -> logits, scores float32[n, heads] (harm first)
  light.onnx            the distilled linear model: X float32[n, 32 + 32 + columns] -> variable float32[n, 1]
  features.yaml         the spec these models were trained with
  feature_params.json   fitted priors/means/stds, column and head names, thresholds, prior shift
build/ml/test/ (Java tests' classpath under ml/):
  golden.json           parity cases: a post's state at a moment -> columns, embedding, harm logit, light score
  replay.json           a weighted sample of the test week, as events, and what Python's replay of each option did
"""

import argparse
import json
import shutil
import warnings
from pathlib import Path

import numpy as np
import yaml

from . import features as fx
from . import metrics as M
from .data import AGE_SECONDS, Config, World, generate
from .models import FINAL, Served, fit_served, light_inputs, replay

GOLDEN_CASES = 200
REST_SAMPLE_EVERY = 100          # replay: benign posts no option could remove, 1 in 100 (weight 100)
NEAR_MISS = 1.0                  # ...posts within this many logits of a threshold are always replayed
RUNS = {                         # the Java episodes' option combinations, replayed by Python for the expected results
    "on-create": dict(trigger="on-create", threshold="per-score", scoring="heavy-only"),
    "retrigger": dict(trigger="retrigger", threshold="per-score", scoring="heavy-only"),
    "sequence": dict(trigger="retrigger", threshold="sequence", scoring="heavy-only"),
    "light-only": dict(trigger="retrigger", threshold="sequence", scoring="light-only"),
    "cascade": dict(trigger="retrigger", threshold="sequence", scoring="cascade"),
}


class OnnxServed(Served):
    """The served system scoring through the exported ONNX graphs (float32), as Java does."""

    def __init__(self, served: Served, encoder: bytes, head: bytes, light: bytes):
        super().__init__(**served.__dict__)
        import onnxruntime as rt
        options = dict(providers=["CPUExecutionProvider"])
        self._encoder = rt.InferenceSession(encoder, **options)
        self._head = rt.InferenceSession(head, **options)
        self._light = rt.InferenceSession(light, **options)

    def embedding(self, world: World, posts: np.ndarray) -> np.ndarray:
        p = world.posts
        return self._encoder.run(["embedding"], {"text": p.text[posts], "image": p.image[posts]})[0]

    def heavy_logit(self, world: World, rows: fx.Rows) -> np.ndarray:
        embedding = self.embedding(world, rows.post)
        other = self.other(world, rows)
        return self._head.run(["logits"], {"embedding": embedding, "other": other})[0][:, 0].astype(np.float64)

    def light_score(self, world: World, rows: fx.Rows) -> np.ndarray:
        X = light_inputs(world, rows, self.other(world, rows))
        return self._light.run(None, {"X": X})[0][:, 0].astype(np.float64)


def write_spec(spec: dict, path: Path) -> None:
    """The spec the models were trained with: features.yaml itself (comments and all) when that's the one used."""
    if spec == fx.load_spec():
        shutil.copyfile(fx.SPEC_PATH, path)
    else:
        path.write_text(yaml.safe_dump(spec, sort_keys=False))


def light_onnx(served: Served, n_inputs: int) -> bytes:
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")   # skl2onnx imports a sklearn experimental module that 1.10 made stable
        from skl2onnx import to_onnx
    return to_onnx(served.light, np.zeros((1, n_inputs), dtype=np.float32), target_opset=17).SerializeToString()


def export(world: World, served: Served, out: Path) -> dict:
    main, test = out / "main", out / "test"
    main.mkdir(parents=True, exist_ok=True)
    test.mkdir(parents=True, exist_ok=True)
    p = world.posts
    columns = fx.column_names(served.spec)
    encoder, head = served.heavy.encoder_onnx(), served.heavy.head_onnx()
    light = light_onnx(served, p.text.shape[1] + p.image.shape[1] + len(columns))
    (main / "encoder.onnx").write_bytes(encoder)
    (main / "head.onnx").write_bytes(head)
    (main / "light.onnx").write_bytes(light)
    write_spec(served.spec, main / "features.yaml")
    params = {
        "columns": columns, "features": served.params,
        "text_dim": int(p.text.shape[1]), "image_dim": int(p.image.shape[1]),
        "heads": [{"name": h.name, "size": h.size} for h in served.heavy.heads],
        "thresholds": {"per_score": served.per_score, "sequence": served.sequence,
                       "light_sequence": served.light_sequence, "light_filter": served.light_filter},
        "prior_shift": served.prior_shift,
    }
    (main / "feature_params.json").write_text(json.dumps(params, indent=2))

    onnx = OnnxServed(served, encoder, head, light)
    (test / "golden.json").write_text(json.dumps(golden_cases(world, onnx)))
    replay_doc = replay_sample(world, onnx)
    (test / "replay.json").write_text(json.dumps(replay_doc))
    return {"golden": GOLDEN_CASES, "replay_posts": len(replay_doc["posts"]), "runs": replay_doc["expected"]}


def f32(values) -> list[float]:
    """float32 values as their shortest decimal: parsed back to float32 (Java's (float) Double.parseDouble), each is
    the same float32 again."""
    return [float(str(v)) for v in np.asarray(values, dtype=np.float32).ravel()]


def _creator(world: World, served: Served, c: int) -> dict:
    cr = world.creators
    return {"id": f"c{c}", "followers": int(cr.followers[c]), "created_at": int(cr.created_at[c]),
            "graph_embedding": f32(served.embeddings[c])}


def _post(world: World, i: int) -> dict:
    p = world.posts
    return {"id": f"p{i}", "creator": f"c{int(p.creator[i])}", "uploaded_at": int(p.uploaded_at[i]),
            "text": f32(p.text[i]), "image": f32(p.image[i])}


def golden_cases(world: World, served: OnnxServed) -> dict:
    """A post at a moment (a grid point of its life): what the online store holds then, and what Python computes."""
    rng = np.random.default_rng(world.config.seed + 2)
    test = np.flatnonzero(world.test)
    posts = np.r_[rng.choice(test[world.posts.harmful[test]], GOLDEN_CASES // 4, replace=False),
                  rng.choice(test, GOLDEN_CASES - GOLDEN_CASES // 4, replace=False)]
    rows = fx.Rows(posts, rng.integers(0, FINAL + 1, len(posts)))
    rows.grid[: GOLDEN_CASES // 10] = 0                      # some at upload: no views, rates at the prior
    other = served.other(world, rows)
    embedding = served.embedding(world, rows.post)
    heavy, light = served.heavy_logit(world, rows), served.light_score(world, rows)
    p = world.posts
    cases = []
    for k, (i, g) in enumerate(zip(rows.post, rows.grid)):
        cases.append({**_post(world, int(i)), "creator": _creator(world, served, int(p.creator[i])),
                      "at": int(p.uploaded_at[i] + AGE_SECONDS[g]),
                      "views": int(p.views[i, g]), "reports": int(p.reports[i, g]), "negatives": int(p.negatives[i, g]),
                      "columns": f32(other[k]), "embedding": f32(embedding[k]),
                      "harm_logit": float(heavy[k]), "light_score": float(light[k])})
    return {"cases": cases}


def replay_sample(world: World, served: OnnxServed) -> dict:
    """The test week as Java replays it. Every harmful post, every post any option removes or nearly removes
    (weight 1), and 1 in REST_SAMPLE_EVERY of the rest (weight REST_SAMPLE_EVERY): only cost counts need those."""
    p = world.posts
    rng = np.random.default_rng(world.config.seed + 3)
    test = np.flatnonzero(world.test)
    rows = fx.Rows.of(served.fired & world.test[:, None])
    heavy, light = served.heavy_logit(world, rows), served.light_score(world, rows)
    top_heavy = np.full(len(p.harmful), -np.inf)
    top_light = np.full(len(p.harmful), -np.inf)
    np.maximum.at(top_heavy, rows.post, heavy)
    np.maximum.at(top_light, rows.post, light)
    t = served
    near = (top_heavy[test] >= min(t.per_score, t.sequence) - NEAR_MISS) | \
           (top_light[test] >= t.light_sequence - NEAR_MISS) | p.harmful[test]
    always = test[near]
    rest = test[~near]
    sampled = rest[rng.random(len(rest)) < 1 / REST_SAMPLE_EVERY]
    posts = np.sort(np.r_[always, sampled])
    weight = np.where(np.isin(posts, always), 1, REST_SAMPLE_EVERY)

    expected = {}
    for name, options in RUNS.items():
        r = replay(world, served, posts, **options)
        scored_contents = len(np.unique(p.content_id[posts[r.heavy_calls > 0]]))
        expected[name] = summary(world, r, weight)
        expected[name]["removed"] = {f"p{int(i)}": int(g) for i, g in zip(posts, r.removed_at) if g >= 0}
        expected[name]["encoder_runs_cached"] = int(scored_contents)
        expected[name]["encoder_runs_uncached"] = int(r.heavy_calls.sum())

    creators = sorted(set(p.creator[posts].tolist()))
    out_posts = []
    for i, w in zip(posts, weight):
        events = []
        for g in range(1, FINAL + 1):
            d = [int(p.views[i, g] - p.views[i, g - 1]), int(p.reports[i, g] - p.reports[i, g - 1]),
                 int(p.negatives[i, g] - p.negatives[i, g - 1])]
            if any(d):
                events.append([int(p.uploaded_at[i] + AGE_SECONDS[g]), *d])
        out_posts.append({**_post(world, int(i)), "harmful": bool(p.harmful[i]), "weight": int(w),
                          "final_views": int(p.views[i, FINAL]), "events": events})
    return {"creators": [_creator(world, served, c) for c in creators], "posts": out_posts, "expected": expected}


def summary(world: World, r, weight: np.ndarray) -> dict:
    """The contracts' numbers over a weighted replay (weights only matter for posts no option removes)."""
    y = world.posts.harmful[r.posts]
    removed = r.removed_at >= 0
    precision, recall = M.precision_recall(y, removed, weight)
    final = world.posts.views[r.posts, FINAL]
    return {"precision": precision, "recall": recall,
            "harmful_views_served": float(r.views_served[y].sum() / final[y].sum()),
            "requests": int((weight * r.requests).sum()), "heavy_calls": int((weight * r.heavy_calls).sum()),
            "light_calls": int((weight * r.light_calls).sum())}


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--seed", type=int, default=Config().seed)
    args = parser.parse_args()
    world = generate(Config(seed=args.seed))
    served = fit_served(world)
    summary_ = export(world, served, args.out)
    print(f"served system trained on seed {args.seed}; replay of {summary_['replay_posts']} test-week posts:")
    for name, r in summary_["runs"].items():
        print(f"  {name:10s} precision {r['precision']:.3f} recall {r['recall']:.3f} "
              f"harmful views served {r['harmful_views_served']:.3f} heavy calls {r['heavy_calls']}/{r['requests']}")
    print(f"-> {args.out}")


if __name__ == "__main__":
    main()
