"""The digital wallet's sweeps (see measure.sh). k6 drives transfers through the gateway; the counts are the wallet's
answers (201, or a 503 carrying the SQL state Postgres refused with), and throughput is what completed."""
import concurrent.futures
import json
import os
import pathlib
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

HERE = pathlib.Path(__file__).resolve().parent
COMPOSE = ["docker", "compose", "-f", str(HERE.parents[1] / "system-designs/digital-wallet/compose.yaml"), "--profile", "app"]
GATEWAY = "http://127.0.0.1:8700"
OUT = pathlib.Path(sys.argv[1])
CONCURRENCY = [1, 4, 16, 64]
DURATION = os.environ.get("DURATION", "15s")


def call(method, url, body=None, headers=None, timeout=60):
    """(status, parsed body); any status, never an exception for 4xx/5xx."""
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(url, data=data, method=method,
                                     headers={"Content-Type": "application/json", **(headers or {})})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            text = response.read().decode()
            return response.status, (json.loads(text) if text else None)
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        try:
            return e.code, json.loads(text) if text else None
        except ValueError:
            return e.code, text
    except (urllib.error.URLError, ConnectionError, TimeoutError):
        return 0, None


def wallet(**options):
    """Recreates wallet-service with these WALLET_* options and waits until it answers through the gateway."""
    env = {**os.environ, **{"WALLET_" + k.upper(): v for k, v in options.items()}}
    subprocess.run(COMPOSE + ["up", "-d", "--force-recreate", "wallet-service"], env=env, check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(180):
        status, _ = call("POST", GATEWAY + "/accounts", {"userId": "probe-" + uuid.uuid4().hex})
        if status == 201:
            return
        time.sleep(1)
    raise SystemExit("wallet-service did not come up")


def account(hot=False):
    _, body = call("POST", GATEWAY + "/accounts", {"userId": "load-" + uuid.uuid4().hex, "hot": hot})
    return body["id"]


def fund(account_id, amount):
    """A top-up through funding-service and the network; returns once the money is in the account."""
    _, topup = call("POST", GATEWAY + "/top-ups", {"accountId": account_id, "amount": amount, "card": "4242424242424242"},
                    {"Idempotency-Key": str(uuid.uuid4())})
    for _ in range(300):
        _, now = call("GET", f"{GATEWAY}/top-ups/{topup['id']}")
        if now["status"] == "CREDITED":
            return
        time.sleep(0.1)
    raise SystemExit(f"top-up {topup['id']} not credited")


def accounts(payers, target_hot=None):
    """`payers` funded accounts (in parallel), and a target (hot or not) unless target_hot is None."""
    ids = [account() for _ in range(payers)]
    with concurrent.futures.ThreadPoolExecutor(16) as pool:
        list(pool.map(lambda a: fund(a, 10_000_000), ids))
    return {"payers": ids, "target": None if target_hot is None else account(hot=target_hot)}


def k6(name, vus, accounts_file):
    summary = OUT / f"{name}-{vus}.json"
    subprocess.run(["k6", "run", "--quiet", "--summary-export", str(summary), "-e", f"VUS={vus}",
                    "-e", f"DURATION={DURATION}", "-e", f"ACCOUNTS={accounts_file}", "-e", f"GATEWAY={GATEWAY}",
                    str(HERE / "transfers.js")], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    metrics = json.loads(summary.read_text())["metrics"]
    seconds = float(DURATION.rstrip("s"))
    count = lambda m: metrics.get(m, {}).get("count", 0)
    latency = metrics.get("http_req_duration{name:transfer}", {})
    return {"per_s": count("transfers_completed") / seconds, "p50": latency.get("p(50)", 0),
            "p99": latency.get("p(99)", 0), "40001": count("refused_40001"), "40P01": count("refused_40P01"),
            "55P03": count("refused_55P03"), "no conn": count("refused_no_connection"), "other": count("refused_other")}


def sweep(name, options, payers, target_hot, columns):
    print(f"\n## {name}\n")
    print("| option | clients | transfers/s | p50 ms | p99 ms | " + " | ".join(columns) + " |")
    print("|---|---:|---:|---:|---:|" + "---:|" * len(columns))
    results = {}
    for label, opts in options:
        wallet(**opts)
        file = OUT / f"{name}-{label}-accounts.json"
        file.write_text(json.dumps(accounts(payers, target_hot)))
        for vus in CONCURRENCY:
            r = k6(f"{name}-{label}", vus, file)
            results[(label, vus)] = r
            print(f"| {label} | {vus} | {r['per_s']:.0f} | {r['p50']:.1f} | {r['p99']:.1f} | "
                  + " | ".join(str(r[c]) for c in columns) + " |", flush=True)
    return results


def hot():
    results = sweep("hot", [("locked", {"hot_accounts": "locked"}), ("sub-accounts", {"hot_accounts": "sub-accounts"}),
                            ("async-balance", {"hot_accounts": "async-balance"})],
                    max(CONCURRENCY), True, ["55P03", "no conn", "other"])
    ceiling = max(results[("locked", c)]["per_s"] for c in CONCURRENCY)
    print(f"\nlocked: one transfer at a time holds the merchant's row, from its lock to its commit, so throughput is at "
          f"most 1 / (that hold time). It levels off at {ceiling:.0f}/s: each transfer holds the row about "
          f"{1000 / ceiling:.1f} ms. The other two options never lock the merchant's row and aren't bound by it.")


def isolation():
    sweep("isolation", [("repeatable-read", {"isolation": "repeatable-read"}),
                        ("read-committed", {"isolation": "read-committed"})],
          max(CONCURRENCY), False, ["40001", "no conn", "other"])


def deadlock():
    sweep("deadlock", [("request", {"lock_order": "request"}), ("sorted", {"lock_order": "sorted"})],
          4, None, ["40P01", "55P03", "no conn", "other"])


if __name__ == "__main__":
    chosen = sys.argv[2:] or ["hot", "isolation", "deadlock"]
    try:
        for s in chosen:
            {"hot": hot, "isolation": isolation, "deadlock": deadlock}[s]()
    finally:
        wallet()          # back to the defaults
