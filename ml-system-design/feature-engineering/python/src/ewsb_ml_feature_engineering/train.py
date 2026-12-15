"""Train the served takedown model and export what the Java side needs.

    python -m ewsb_ml_feature_engineering.train --out ../build/ml

build/ml/main/ (served, on the app's classpath under ml/):
  model.onnx            logistic regression, input "X" float32[n, columns], output "probabilities"
  feature_params.json   fitted priors/means/stds, column names, flag threshold, drift reference
  features.yaml         the spec this model was trained with
build/ml/test/ (Java tests' classpath under ml/):
  golden.json           cases (raw log -> inputs -> columns -> score) for the parity contract (episode 6)
  traffic.json          inputs and scores of test-week posts, for the drift contract (episode 8)
  traffic-sweep.json    the same from worlds with seeds 0-4 (except the served one), scored by this model
"""

import argparse
import json
import shutil
import warnings
from dataclasses import dataclass
from pathlib import Path

import numpy as np
from sklearn.linear_model import LogisticRegression

from . import features as fx
from .data import REPORT, VIEW, World, generate, Config
from .metrics import auc

FLAG_SHARE = 0.10              # the operating point: moderators review the top 10% of scores
GOLDEN_CASES = 200
TRAFFIC_POSTS = 4_000
SWEEP_SEEDS = (0, 1, 2, 3, 4)  # traffic-sweep.json: other worlds' test weeks, for episode 8's bounds
DRIFT_FEATURE = "content_score"


@dataclass
class Served:
    spec: dict
    params: dict
    inputs: dict                # every post, at its decision time
    X: np.ndarray               # every post, no dropout (for scoring)
    model: LogisticRegression
    threshold: float


def fit_logistic(X, y, sample_weight=None) -> LogisticRegression:
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")   # raw, unscaled columns (episode 2) converge slowly on purpose
        return LogisticRegression(C=1.0, max_iter=2_000).fit(X, y, sample_weight=sample_weight)


def fit_served(world: World, spec: dict | None = None) -> Served:
    spec = spec or fx.load_spec()
    log = fx.Log.of(world)
    inputs = fx.inputs_as_of(spec, log, fx.decision_times(spec, log))
    train = world.train
    params = fx.fit_params(spec, {k: v[train] for k, v in inputs.items()})
    dropout = np.random.default_rng(world.config.seed + 1)
    X_train = fx.columns(spec, {k: v[train] for k, v in inputs.items()}, params, dropout_rng=dropout)
    model = fit_logistic(X_train, world.posts.harmful[train])
    X = fx.columns(spec, inputs, params)
    scores = model.predict_proba(X[train])[:, 1]
    threshold = float(np.quantile(scores, 1 - FLAG_SHARE))
    return Served(spec, params, inputs, X, model, threshold)


def to_onnx_bytes(model: LogisticRegression, n_columns: int) -> bytes:
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")   # skl2onnx imports a sklearn experimental module that 1.10 made stable
        from skl2onnx import to_onnx
    onx = to_onnx(model, np.zeros((1, n_columns), dtype=np.float32), options={id(model): {"zipmap": False}})
    return onx.SerializeToString()


def onnx_scores(model_bytes: bytes, X: np.ndarray) -> np.ndarray:
    import onnxruntime as rt
    session = rt.InferenceSession(model_bytes, providers=["CPUExecutionProvider"])
    return session.run(["probabilities"], {"X": X.astype(np.float32)})[0][:, 1]


def drift_reference(served: Served, train: np.ndarray) -> dict:
    """Decile edges of the raw input on training rows and the share of rows in each bin (PSI reference)."""
    values = served.inputs[DRIFT_FEATURE][train]
    edges = np.quantile(values, np.linspace(0.1, 0.9, 9))
    expected = np.bincount(np.searchsorted(edges, values, side="right"), minlength=10) / len(values)
    return {"input": DRIFT_FEATURE, "edges": edges.tolist(), "expected": expected.tolist()}


def export(world: World, served: Served, out: Path) -> dict:
    main, test = out / "main", out / "test"
    main.mkdir(parents=True, exist_ok=True)
    test.mkdir(parents=True, exist_ok=True)
    model_bytes = to_onnx_bytes(served.model, served.X.shape[1])
    (main / "model.onnx").write_bytes(model_bytes)
    shutil.copyfile(fx.SPEC_PATH, main / "features.yaml")
    params = {"columns": fx.column_names(served.spec), "features": served.params,
              "threshold": served.threshold, "drift_reference": drift_reference(served, world.train)}
    (main / "feature_params.json").write_text(json.dumps(params, indent=2))

    golden = golden_cases(world, served, model_bytes)
    (test / "golden.json").write_text(json.dumps(golden))
    (test / "traffic.json").write_text(json.dumps(traffic(world, served, model_bytes)))
    (test / "traffic-sweep.json").write_text(json.dumps(traffic_sweep(served, model_bytes, world.config.seed)))
    return {"golden_cases": len(golden["cases"])}


def traffic(world: World, served: Served, model_bytes: bytes) -> dict:
    """Test-week posts in upload order, as the online store would see them at decision time."""
    index = np.flatnonzero(world.test)[:TRAFFIC_POSTS]
    scores = onnx_scores(model_bytes, served.X[index])
    return {"seed": world.config.seed,
            "inputs": {k: v[index].tolist() for k, v in served.inputs.items()}, "scores": scores.tolist()}


def traffic_sweep(served: Served, model_bytes: bytes, served_seed: int) -> dict:
    """The same served model on the test week of other worlds (episode 8's bounds, checked on more than one seed),
    keyed by each world's seed. The served model's own world is in traffic.json, so it is skipped here."""
    out = {}
    for seed in (s for s in SWEEP_SEEDS if s != served_seed):
        world = generate(Config(seed=seed))
        log = fx.Log.of(world)
        inputs = fx.inputs_as_of(served.spec, log, fx.decision_times(served.spec, log))
        index = np.flatnonzero(world.test)[:TRAFFIC_POSTS]
        X = fx.columns(served.spec, {k: v[index] for k, v in inputs.items()}, served.params)
        out[str(seed)] = {"inputs": {k: v[index].tolist() for k, v in inputs.items()},
                          "scores": onnx_scores(model_bytes, X).tolist()}
    return out


def golden_cases(world: World, served: Served, model_bytes: bytes) -> dict:
    """Parity cases. Each holds the raw log the online store needs (the post's events, the creator's earlier
    decisions, the other accounts on its device), and what Python computed from it. Some cases get extra
    events exactly on the window's edges (T - 3600 is outside a one-hour window, T is inside)."""
    spec, rng = served.spec, np.random.default_rng(world.config.seed + 2)
    log = fx.Log.of(world)
    at = fx.decision_times(spec, log)
    inputs = served.inputs
    test = np.flatnonzero(world.test)
    small = test[np.bincount(log.event_post, minlength=len(at))[test] <= 300]
    cold = small[inputs["creator_decided"][small] == 0]
    ring = small[inputs["device_creators"][small] > 1]
    # Category quotas first (cold, ring overlap: a post can count for both), then the rest from posts not chosen yet,
    # so there are always exactly GOLDEN_CASES.
    chosen = list(dict.fromkeys(np.concatenate([
        rng.choice(cold, 40, replace=False), rng.choice(ring, 30, replace=False)]).tolist()))
    rest = np.setdiff1d(small, chosen)
    chosen += rng.choice(rest, GOLDEN_CASES - len(chosen), replace=False).tolist()
    edged = set(chosen[-30:])

    # Extra events on the window edges, then recompute those posts' inputs from the amended log.
    extra_post, extra_at, extra_kind = [], [], []
    for p in edged:
        t = int(at[p])
        extra_post += [p, p, p]
        extra_at += [t - 3600, t - 3600, t]
        extra_kind += [VIEW, REPORT, REPORT]
    amended = fx.Log(**{**log.__dict__,
                        "event_post": np.concatenate([log.event_post, extra_post]),
                        "event_at": np.concatenate([log.event_at, extra_at]),
                        "event_kind": np.concatenate([log.event_kind, np.array(extra_kind, np.int8)])})
    amended_inputs = fx.inputs_as_of(spec, amended, at)
    X = fx.columns(spec, amended_inputs, served.params)
    scores = onnx_scores(model_bytes, X[chosen])

    c = world.creators
    cases = []
    for i, p in enumerate(chosen):
        t = int(at[p])
        creator = int(log.post_creator[p])
        mine = (amended.event_post == p) & (amended.event_at <= t)
        decided = (log.decision_creator == creator) & (log.decision_at <= t)
        peers = np.flatnonzero((c.device == c.device[creator]) & (c.created_at <= t) & (np.arange(len(c.device)) != creator))
        cases.append({
            "post": f"p{p}", "at": t,
            "creator": {"id": f"c{creator}", "followers": int(c.followers[creator]),
                        "created_at": int(c.created_at[creator]), "device": f"d{int(c.device[creator])}"},
            "uploaded_at": int(log.post_uploaded_at[p]), "content_score": float(log.post_content_score[p]),
            "events": [["view" if k == VIEW else "report", int(a)]
                       for k, a in zip(amended.event_kind[mine], amended.event_at[mine])],
            "creator_decisions": [[int(a), bool(r)] for a, r in
                                  zip(log.decision_at[decided], log.decision_removed[decided])],
            "device_peers": [[f"c{int(q)}", int(c.created_at[q])] for q in peers],
            "inputs": {k: float(v[p]) for k, v in amended_inputs.items()},
            "columns": X[p].astype(np.float32).tolist(),
            "score": float(scores[i]),
            "flagged": bool(scores[i] >= served.threshold),
        })
    return {"threshold": served.threshold, "cases": cases}


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--seed", type=int, default=Config().seed)
    args = parser.parse_args()
    world = generate(Config(seed=args.seed))
    served = fit_served(world)
    summary = export(world, served, args.out)
    test = world.test
    print(f"trained on {world.train.sum()} posts; test-week AUC "
          f"{auc(world.posts.harmful[test], served.model.predict_proba(served.X[test])[:, 1]):.3f}; "
          f"flag threshold {served.threshold:.4f}; {summary['golden_cases']} golden cases -> {args.out}")


if __name__ == "__main__":
    main()
