"""Prints a Markdown table from the files measure.sh (and the scenario scripts) leave in a results folder.

    python3 summarise.py results naive split ...
"""
import json
import os
import sys


def metric(m, name, field, default=0):
    return m.get(name, {}).get(field, default)


def main(folder, strategies):
    print("| Strategy | Offered | Accepted | Not sent (k6 out of VUs) | p50 / p99 like (ms) | Refused (429) | Failed | WAL B / event | Row writes / event |")
    print("|---|---|---|---|---|---|---|---|---|")
    for strategy in strategies:
        path = os.path.join(folder, f"{strategy}.json")
        if not os.path.exists(path):
            continue
        m = json.load(open(path))["metrics"]
        dropped = metric(m, "dropped_iterations", "count")
        offered = metric(m, "iterations", "count") + dropped
        accepted = metric(m, "likes_accepted", "count") + metric(m, "views_accepted", "count")
        like = "http_req_duration{name:like}"
        refused = metric(m, "likes_refused_429", "count")
        failed = metric(m, "likes_failed", "count") + metric(m, "views_failed", "count")
        wal = rows = "-"
        cost_path = os.path.join(folder, f"{strategy}.cost.json")
        if os.path.exists(cost_path):
            cost = json.load(open(cost_path))
            if cost["events"]:
                wal = f"{cost['wal'] / cost['events']:.0f}"
                rows = f"{cost['rows'] / cost['events']:.2f}"
        print(f"| `{strategy}` | {offered:,.0f} | {accepted:,.0f} | {dropped:,.0f} | "
              f"{metric(m, like, 'med'):.1f} / {metric(m, like, 'p(99)'):.1f} | {refused:,.0f} | {failed:,.0f} | {wal} | {rows} |")

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2:])
