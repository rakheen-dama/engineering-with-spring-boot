"""Every episode's numbers over several seeds: the evidence behind the contracts' bounds (README "Results").

    python -m ewsb_ml_harmful_content.evaluate [--seeds 0 1 2 3 4 7] [--jobs 3]

Prints a Markdown table: for each episode, option and metric, the range over the seeds and the default seed's value.
"""

import argparse
import time
import warnings
from concurrent.futures import ProcessPoolExecutor

from . import (behaviour, creators, data, imbalance, modalities, models, objective, online_eval, policies,
               suppression, train, weak_labels, weighting)

SEEDS = (0, 1, 2, 3, 4, 7)


def one_seed(seed: int) -> list[tuple[str, str, str, float]]:
    warnings.simplefilter("ignore")
    world = data.generate(data.Config(seed=seed))
    served = models.fit_served(world)
    rows = []

    def add(episode, option, metrics, keys):
        rows.extend((episode, option, k, float(metrics[k])) for k in keys)

    for o in objective.OPTIONS:
        add("1 objective", o, objective.measure(world, served, o), ("precision", "views_prevented"))
    for o in imbalance.OPTIONS:
        add("2 imbalance", o, imbalance.measure(world, served, o), ("precision", "recall"))
    for o in weak_labels.OPTIONS:
        add("3 weak labels", o, weak_labels.measure(world, o), ("recall", "precision"))
    for o in policies.OPTIONS:
        add("4 policies", o, policies.measure(world, o), ("two_policy_recall", "one_policy_recall", "min_precision"))
    for o in modalities.OPTIONS:
        add("5 modalities", o, modalities.measure(world, o), ("scam_recall", "recall", "precision"))
    for o in creators.OPTIONS:
        add("6 creators", o, creators.measure(world, o), ("new_creator_auc", "old_creator_auc", "train_auc"))
    for o in weighting.OPTIONS:
        add("7 weighting", o, weighting.measure(world, served, o), ("harmful_views_served", "recall", "precision"))
    for o in behaviour.OPTIONS:
        add("8 behaviour", o, behaviour.measure(world, served, o), ("harmful_views_served", "recall", "upload_recall"))
    for name, options in train.RUNS.items():
        add("9-11 replay", name, models.outcome(world, served, **options),
            ("precision", "recall", "harmful_views_served", "heavy_share"))
    for o in suppression.OPTIONS:
        add("12 suppression", o, suppression.measure(world, served, o), ("recall_reached", "harmful_views_served"))
    arms = online_eval.arms(world, served)
    for o in online_eval.OPTIONS:
        for arm, r in online_eval.measure(world, served, o, arms).items():
            add("13 online eval", f"{o} ({arm})", r, ("bias", "share_within"))
    return [(seed, *r) for r in rows]


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--seeds", type=int, nargs="+", default=list(SEEDS))
    parser.add_argument("--jobs", type=int, default=3)
    args = parser.parse_args()
    start = time.time()
    with ProcessPoolExecutor(args.jobs) as pool:
        results = [r for rows in pool.map(one_seed, args.seeds) for r in rows]
    default = data.Config().seed
    table: dict[tuple, dict[int, float]] = {}
    for seed, episode, option, metric, value in results:
        table.setdefault((episode, option, metric), {})[seed] = value
    others = [s for s in args.seeds if s != default]
    print(f"| Episode | Option | Metric | Seeds {', '.join(map(str, args.seeds))} (min – max) | Seed {default} |")
    print("|---|---|---|---|---|")
    for (episode, option, metric), by_seed in table.items():
        values = list(by_seed.values())
        here = f"{by_seed[default]:.3f}" if default in by_seed else ""
        print(f"| {episode} | {option} | {metric} | {min(values):.3f} – {max(values):.3f} | {here} |")
    print(f"\n{len(args.seeds)} seeds in {time.time() - start:.0f} s ({len(others)} besides the default)")


if __name__ == "__main__":
    main()
