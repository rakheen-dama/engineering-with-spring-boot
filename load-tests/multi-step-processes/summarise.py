"""Median of each number across a strategy's runs, as a Markdown table: summarise.py <dir> <strategy>..."""
import glob
import json
import statistics
import sys

out_dir, strategies = sys.argv[1], sys.argv[2:]
print("| Strategy | Runs | Place p99 (ms) | Completion p50 (ms) | Completion p99 (ms) | Completed / s | Not completed | Unfinished |")
print("|---|---|---|---|---|---|---|---|")
for strategy in strategies:
    runs = [json.load(open(f)) for f in sorted(glob.glob(f"{out_dir}/{strategy}-[0-9]*.json"))]
    if not runs:
        continue
    med = lambda key: statistics.median(r[key] for r in runs)
    print(f"| `{strategy}` | {len(runs)} | {med('placeP99Ms'):.0f} | {med('completionP50Ms'):.0f} | "
          f"{med('completionP99Ms'):.0f} | {med('completedPerSecond'):.0f} | "
          f"{sum(r['notCompleted'] for r in runs)} | {sum(r['unfinished'] for r in runs)} |")
