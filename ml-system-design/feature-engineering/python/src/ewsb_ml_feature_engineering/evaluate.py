"""Every episode's numbers across seeds: the evidence behind each contract's threshold (README tables).

    uv run python -m ewsb_ml_feature_engineering.evaluate              # seeds 0-4 and 7 (the tests' seed)
    uv run python -m ewsb_ml_feature_engineering.evaluate --seeds 0 1 2
"""

import argparse
import platform
import time

import numpy as np

from . import adversarial, coldstart, data, encodings, feedback, hashing, leakage, rates, train
from .metrics import auc


def rows_for(seed: int) -> list[tuple[str, str, str, float]]:
    """(episode, option, metric, value)."""
    world = data.generate(data.Config(seed=seed))
    served = train.fit_served(world)
    out = [("served", "model", "test AUC",
            auc(world.posts.harmful[world.test], served.model.predict_proba(served.X[world.test])[:, 1]))]
    for o in encodings.OPTIONS:
        m = encodings.measure(world, o)
        out.append(("2 scalars", o, "AUC - oracle", m["auc"] - m["oracle_auc"]))
    for o in rates.OPTIONS:
        m = rates.measure(world, served, o)
        out += [("3 rates", o, "AUC of the rate alone", m["auc"]), ("3 rates", o, "precision@100", m["precision"])]
    vocab = hashing.measure(world, "vocab")
    for o in hashing.OPTIONS:
        m = hashing.measure(world, o)
        out += [("4 sparse IDs", o, "rows", m["rows"]), ("4 sparse IDs", o, "AUC - vocab", m["auc"] - vocab["auc"])]
    measured, predicted = hashing.collision_share(world.creators.device[world.posts.creator][world.train])
    out.append(("4 sparse IDs", "hashed", "collisions - predicted", measured - predicted))
    for o in leakage.OPTIONS:
        m = leakage.measure(world, served, o)
        out += [("5 leakage", o, "offline AUC", m["offline_auc"]), ("5 leakage", o, "replay AUC", m["replay_auc"])]
    for o in coldstart.OPTIONS:
        m = coldstart.measure(world, served, o)
        out += [("7 cold start", o, "cold predicted / observed - 1", m["cold_predicted"] / m["cold_observed"] - 1),
                ("7 cold start", o, "cold recall", m["cold_recall"]),
                ("7 cold start", o, "warm recall", m["warm_recall"])]
    for o in feedback.OPTIONS:
        m = feedback.simulate(o, seed)
        out += [("9 feedback", o, "new-topic recall", m["new_topic_recall"]),
                ("9 feedback", o, "known-topic recall", m["known_topic_recall"])]
    for o in adversarial.OPTIONS:
        m = adversarial.measure(world, served, o)
        out.append(("10 adversarial", o, "AUC drop under attack", m["clean_auc"] - m["attacked_auc"]))
    return out


def hashing_sweep(seed: int) -> list[tuple[int, float]]:
    world = data.generate(data.Config(seed=seed))
    device = world.creators.device[world.posts.creator]
    train_, test, y = world.train, world.test, world.posts.harmful
    vocab = hashing.measure(world, "vocab")["auc"]
    out = []
    for bits in (8, 10, 12, 13, 14, 15, 16):
        row = (hashing.stable_hash(device) % np.uint64(2**bits)).astype(np.int64)
        X = hashing.one_hot(row, 2**bits)
        model = train.fit_logistic(X[train_], y[train_])
        out.append((2**bits, auc(y[test], model.predict_proba(X[test])[:, 1]) - vocab))
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--seeds", type=int, nargs="+", default=[0, 1, 2, 3, 4, 7])
    args = parser.parse_args()
    started = time.perf_counter()
    table: dict[tuple[str, str, str], list[float]] = {}
    for seed in args.seeds:
        for episode, option, metric, value in rows_for(seed):
            table.setdefault((episode, option, metric), []).append(float(value))
    print(f"Seeds {args.seeds}; {platform.machine()} {platform.system()}, Python {platform.python_version()}\n")
    print("| Episode | Option | Metric | Min | Max | Seed 7 |")
    print("|---|---|---|---|---|---|")
    seed7 = args.seeds.index(7) if 7 in args.seeds else None
    for (episode, option, metric), values in table.items():
        at7 = f"{values[seed7]:.3f}" if seed7 is not None else "-"
        print(f"| {episode} | {option} | {metric} | {min(values):.3f} | {max(values):.3f} | {at7} |")
    print("\nEpisode 4 sweep, AUC - vocab by table rows (seeds " + ", ".join(map(str, args.seeds[:3])) + "):\n")
    sweeps = [hashing_sweep(s) for s in args.seeds[:3]]
    print("| Rows | " + " | ".join(f"seed {s}" for s in args.seeds[:3]) + " |")
    print("|---|" + "---|" * len(sweeps))
    for i, (rows, _) in enumerate(sweeps[0]):
        print(f"| {rows:,} | " + " | ".join(f"{sweep[i][1]:+.3f}" for sweep in sweeps) + " |")
    print(f"\n({time.perf_counter() - started:.0f} s)")


if __name__ == "__main__":
    main()
