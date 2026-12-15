"""The webhook system's sweeps (see measure.sh). Everything it reports comes from the system itself: when each
event happened (its timestamp) and when the customer received it (the receiver's log), and how many requests the
receiver saw. k6 only drives the order API."""
import json
import os
import pathlib
import re
import subprocess
import sys
import time
import urllib.request
import uuid
from datetime import datetime

HERE = pathlib.Path(__file__).resolve().parent
COMPOSE = ["docker", "compose", "-f", str(HERE.parents[1] / "system-designs/webhooks/compose.yaml"), "--profile", "app"]
GATEWAY = "http://127.0.0.1:8400"
RECEIVER = "http://127.0.0.1:8404"
OUT = pathlib.Path(sys.argv[1])


def call(method, url, body=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(url, data=data, method=method, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as response:
        text = response.read().decode()
        return json.loads(text) if text else None


def delivery(**options):
    """Recreates delivery-service with these DELIVERY_* options, waits until it has consumed every event already on
    orders.events (an earlier run's backlog would otherwise be measured as this run's lag), and sends one event
    through it end to end (the consumer group's rebalance after the restart, and the first requests' warm-up)."""
    env = {**os.environ, **{"DELIVERY_" + k.upper(): v for k, v in options.items()}}
    subprocess.run(COMPOSE + ["up", "-d", "--force-recreate", "delivery-service"], env=env, check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(120):
        try:
            call("GET", f"{GATEWAY}/accounts/ready/deliveries")
            break
        except Exception:
            time.sleep(1)
    else:
        raise SystemExit("delivery-service did not come up")
    if not wait_until(lambda: lag() == 0, 600):
        raise SystemExit("delivery-service did not catch up with orders.events")
    account, name = "acct_warm" + uuid.uuid4().hex[:6], "warm" + uuid.uuid4().hex[:6]
    endpoint(account, name)
    time.sleep(2)
    call("POST", f"{GATEWAY}/accounts/{account}/orders", {"amountCents": 1})
    if not wait_until(lambda: len(applied(name)) == 1, 60):
        raise SystemExit("the warm-up event was not delivered")


def lag():
    """Events on orders.events that delivery-service's consumer group hasn't processed yet (None: no answer)."""
    out = subprocess.run(["docker", "exec", "ewsb-webhooks-kafka-1", "/opt/kafka/bin/kafka-consumer-groups.sh",
                          "--bootstrap-server", "localhost:9092", "--describe", "--group", "delivery-service"],
                         capture_output=True, text=True).stdout
    rows = [line.split() for line in out.splitlines() if line.startswith("delivery-service ")]
    if not rows or any(len(r) < 5 or not r[4].isdigit() for r in rows):
        return None
    # CURRENT-OFFSET is "-" until the group commits on a partition: then everything up to LOG-END-OFFSET is lag.
    return sum(int(r[4]) - (int(r[3]) if r[3].isdigit() else 0) for r in rows)


def hook(name, secrets=(), rules=()):
    call("PUT", f"{RECEIVER}/admin/hooks/{name}", {"secrets": list(secrets), "rules": list(rules), "refuseChallenge": False})


def endpoint(account, name, rules=()):
    """Registers http://receiver:8404/hooks/<name> for order.created and arms the hook with its secret."""
    hook(name)
    registration = call("POST", f"{GATEWAY}/accounts/{account}/endpoints",
                        {"url": f"http://receiver:8404/hooks/{name}", "eventTypes": ["order.created"]})
    assert registration["endpoint"]["status"] == "ACTIVE", registration
    hook(name, [registration["secret"]], rules)
    return registration["secret"]


def orders(account, rate, duration, tag):
    subprocess.run(["k6", "run", "-q", "-e", f"ACCOUNT={account}", "-e", f"RATE={rate}", "-e", f"DURATION={duration}",
                    "--summary-export", str(OUT / f"{tag}.json"), str(HERE / "orders.js")],
                   check=True, stdout=open(OUT / f"{tag}.log", "w"), stderr=subprocess.STDOUT)
    return len(call("GET", f"{GATEWAY}/accounts/{account}/orders"))


def dead(account):
    return sum(1 for d in call("GET", f"{GATEWAY}/accounts/{account}/deliveries") if d["status"] == "DEAD")


def requests(name):
    return [r for r in call("GET", f"{RECEIVER}/admin/hooks/{name}/requests") or []
            if r.get("type") and r["type"] != "endpoint.verification"]


def applied(name):
    return [r for r in requests(name) if r.get("verdict") == "applied"]


def lags(names):
    """Seconds from each event's timestamp to its arrival at the customer, over the given hooks."""
    out = []
    for name in names:
        for r in applied(name):
            event = json.loads(r["body"])
            out.append((parse(r["at"]) - parse(event["timestamp"])))
    return sorted(out)


def parse(stamp):
    """ISO-8601 from Java (0 to 9 fraction digits); Python 3.10 parses exactly 0, 3 or 6."""
    stamp = stamp.replace("Z", "+00:00")
    stamp = re.sub(r"\.(\d+)", lambda m: "." + (m.group(1) + "000000")[:6], stamp)
    return datetime.fromisoformat(stamp).timestamp()


def pct(values, p):
    return values[min(len(values) - 1, int(len(values) * p))] if values else float("nan")


def wait_until(condition, seconds):
    deadline = time.time() + seconds
    while time.time() < deadline:
        if condition():
            return True
        time.sleep(1)
    return False


def sweep_slow():
    print("\n## 1. Slow endpoints: lag of the healthy endpoints (10 orders/s for 20 s, 10 endpoints, timeout 2 s)")
    print(f"{'pipeline':10} {'slow':>4} {'orders':>7} {'delivered':>10} {'lag p50 s':>10} {'lag p99 s':>10}")
    for pipeline in ["staged", "inline"]:
        for slow in [0, 1, 3]:
            delivery(pipeline=pipeline, timeout="2s")
            account, run = "acct_" + uuid.uuid4().hex[:8], uuid.uuid4().hex[:6]
            names = [f"s{run}-{i}" for i in range(10)]
            for i, name in enumerate(names):
                endpoint(account, name, [{"action": "hold"}] if i < slow else [])
            time.sleep(2)   # the endpoints reach delivery-service's replica
            created = orders(account, 10, "20s", f"slow-{pipeline}-{slow}")
            healthy = names[slow:]
            wait_until(lambda: all(len(applied(n)) >= created for n in healthy), 60)
            values = lags(healthy)
            print(f"{pipeline:10} {slow:4} {created:7} {len(values):10} {pct(values, .5):10.2f} {pct(values, .99):10.2f}")
            for name in names[:slow]:
                call("POST", f"{RECEIVER}/admin/hooks/{name}/release")


def sweep_outage():
    print("\n## 2. An outage: one endpoint answers 503, then recovers (10 orders/s until it recovers)")
    print(f"{'retry':15} {'breaker':13} {'outage s':>8} {'orders':>7} {'requests in outage':>19} {'drain s':>8} {'dead':>5}")
    for outage in [10, 30]:
        for retry, breaker in [("backoff", "none"), ("backoff-jitter", "none"), ("backoff-jitter", "per-endpoint")]:
            delivery(retry=retry, breaker=breaker)
            account, name = "acct_" + uuid.uuid4().hex[:8], "o" + uuid.uuid4().hex[:6]
            secret = endpoint(account, name, [{"action": "fail", "status": 503}])
            time.sleep(2)
            created = orders(account, 10, f"{outage}s", f"outage-{retry}-{breaker}-{outage}")
            during = len(requests(name))
            hook(name, [secret])   # the endpoint is back (its log starts again)
            start = time.time()
            done = wait_until(lambda: len(applied(name)) + dead(account) >= created, 300)
            drain = time.time() - start if done else float("nan")
            print(f"{retry:15} {breaker:13} {outage:8} {created:7} {during:19} {drain:8.1f} {dead(account):5}")


def sweep_fanout():
    print("\n## 3. Fan-out width (10 orders/s for 20 s, healthy endpoints)")
    print(f"{'endpoints':>9} {'orders':>7} {'deliveries':>11} {'per s':>7} {'lag p50 s':>10} {'lag p99 s':>10}")
    delivery()
    for width in [1, 10, 50]:
        account, run = "acct_" + uuid.uuid4().hex[:8], uuid.uuid4().hex[:6]
        names = [f"f{run}-{i}" for i in range(width)]
        for name in names:
            endpoint(account, name)
        time.sleep(2)
        start = time.time()
        created = orders(account, 10, "20s", f"fanout-{width}")
        wait_until(lambda: sum(len(applied(n)) for n in names) >= created * width, 120)
        values = lags(names)
        elapsed = time.time() - start
        print(f"{width:9} {created:7} {len(values):11} {len(values) / elapsed:7.1f} "
              f"{pct(values, .5):10.2f} {pct(values, .99):10.2f}")


SWEEPS = {"slow": sweep_slow, "outage": sweep_outage, "fanout": sweep_fanout}
try:
    for name in (sys.argv[2:] or SWEEPS):
        SWEEPS[name]()
finally:
    delivery()   # back to the defaults
