"""The payment system's sweeps (see measure.sh). Counts come from the system itself: the network stand-in's record of
what it approved per order, Postgres's replication slot (WAL bytes behind), reconciliation-service's history, and the
API's statuses. k6 only drives load in the latency sweep; Python plays the customers in the timeout sweep."""
import concurrent.futures
import hashlib
import hmac
import json
import os
import pathlib
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid

HERE = pathlib.Path(__file__).resolve().parent
COMPOSE = ["docker", "compose", "-f", str(HERE.parents[1] / "system-designs/payment-system/compose.yaml"), "--profile", "app"]
GATEWAY = "http://127.0.0.1:8600"
NETWORK = "http://127.0.0.1:8605"
# The demo merchant's test keys (payment-service.yaml and merchant.yaml): a local stand-in account, not a secret.
PK = os.environ.get("PK", "pk_test_demo00000000000000000000")
SK = os.environ.get("SK", "sk_test_demo0000000000000000000000000000")
OUT = pathlib.Path(sys.argv[1])
CARD = {"number": "4242424242424242", "expMonth": 12, "expYear": 2030, "cvc": "123"}


# ── HTTP ─────────────────────────────────────────────────────────────────

def call(method, url, body=None, headers=None, timeout=60):
    """(status, parsed body); any status, never an exception for 4xx/5xx."""
    data = body.encode() if isinstance(body, str) else (json.dumps(body).encode() if body is not None else None)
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


def api(method, path, body=None):
    """A signed request from the demo merchant's server, as the gateway expects it."""
    text = json.dumps(body) if body is not None else ""
    timestamp, nonce = str(int(time.time())), uuid.uuid4().hex
    canonical = "\n".join([timestamp, nonce, method, path, hashlib.sha256(text.encode()).hexdigest()])
    headers = {"X-Api-Key": PK, "X-Timestamp": timestamp, "X-Nonce": nonce,
               "X-Signature": "v1=" + hmac.new(SK.encode(), canonical.encode(), hashlib.sha256).hexdigest()}
    return call(method, GATEWAY + path, text if body is not None else None, headers)


def conditions(latency_ms=0, lost=0.0):
    call("POST", f"{NETWORK}/admin/conditions", {"latencyMillis": latency_ms, "lostResponseRate": lost})


def charged(order):
    """Approvals not reversed at the network for one order (our PaymentIntent)."""
    _, authorizations = call("GET", f"{NETWORK}/admin/authorizations?order={order}")
    return sum(1 for a in authorizations if a["status"] == "APPROVED")


# ── Compose ──────────────────────────────────────────────────────────────

def payment_service(**options):
    """Recreates payment-service with these PAYMENTS_* options and waits until the API answers through it."""
    env = {**os.environ, **{"PAYMENTS_" + k.upper(): v for k, v in options.items()}}
    subprocess.run(COMPOSE + ["up", "-d", "--force-recreate", "payment-service"], env=env, check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(180):
        status, _ = api("POST", "/v1/payment-intents", {"amount": 1, "currency": "usd"})
        if status == 201:
            return
        time.sleep(1)
    raise SystemExit("payment-service did not come up")


def psql(sql):
    return subprocess.run(["docker", "exec", "ewsb-payment-system-postgres-1", "psql", "-U", "postgres", "-d", "payments",
                           "-tAc", sql], capture_output=True, text=True, check=True).stdout.strip()


def slot_lag():
    """WAL bytes the change stream hasn't confirmed yet."""
    value = psql("SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), confirmed_flush_lsn) FROM pg_replication_slots "
                 "WHERE slot_name = 'payments'")
    return int(float(value)) if value else 0


# ── 1. latency (episode 5) ───────────────────────────────────────────────

def k6(tag, **env):
    args = ["k6", "run", "-q", "--summary-export", str(OUT / f"{tag}.json")]
    for k, v in env.items():
        args += ["-e", f"{k}={v}"]
    subprocess.run(args + [str(HERE / "charges.js")], stdout=open(OUT / f"{tag}.log", "w"), stderr=subprocess.STDOUT)
    return json.loads((OUT / f"{tag}.json").read_text())


def check_rate(summary, name):
    check = summary["root_group"]["checks"].get(name, {"passes": 0, "fails": 0})
    return check["passes"], check["fails"]


def latency_sweep():
    rate, reads, duration = 30, 20, "20s"
    print(f"\n1. Network latency, {rate} charges/s and {reads} status reads/s for {duration}, pool of 10 connections")
    print("| network call | latency | charges done/s | predicted ceiling/s | status reads failed | status read p99 |")
    print("|---|---:|---:|---:|---:|---:|")
    for call_option in ["in-transaction", "record-then-call"]:
        payment_service(network_call=call_option)
        for latency in [0, 100, 250, 500, 1000]:
            conditions(latency_ms=latency)
            summary = k6(f"latency-{call_option}-{latency}", CHARGES=rate, READS=reads, DURATION=duration)
            ok, _ = check_rate(summary, "charge succeeded")
            read_ok, read_failed = check_rate(summary, "status read")
            p99 = summary["metrics"].get("http_req_duration{name:status read}", {}).get("p(99)")
            if p99 is None:
                p99 = summary["metrics"]["http_req_duration"]["p(99)"]
            ceiling = "-" if call_option != "in-transaction" or latency == 0 else f"{10 / (latency / 1000):.0f}"
            print(f"| {call_option} | {latency} ms | {ok / 20:.1f} | {ceiling} | {read_failed} of {read_ok + read_failed} "
                  f"| {p99:.0f} ms |", flush=True)
    conditions()
    payment_service()


# ── 2. timeouts (episode 7) ──────────────────────────────────────────────

def customer(results):
    """One purchase: pay; whenever the order is back to awaiting a card (told it failed), pay again; give up after
    90 s. Returns (intent id, attempts, seconds until succeeded or None)."""
    started = time.time()
    _, intent = api("POST", "/v1/payment-intents", {"amount": 2499, "currency": "usd"})
    path = f"/v1/payment-intents/{intent['id']}"
    attempts = 0
    while time.time() - started < 90:
        _, now = api("GET", path)
        if now["status"] == "succeeded":
            results.append((intent["id"], attempts, time.time() - started))
            return
        if now["status"] == "requires_payment_method":
            attempts += 1
            api("POST", path + "/transactions", {"type": "charge", "card": CARD})
        else:
            time.sleep(0.5)                                       # processing: wait for the outcome
    results.append((intent["id"], attempts, None))


def finished(futures, run):
    """Raises the first worker's exception: a purchase or charge that failed half-way would otherwise be missing from
    the counts (an order charged twice, uncounted), and a table printed without it would look complete."""
    failed = [f.exception() for f in futures if f.exception() is not None]
    if failed:
        raise SystemExit(f"{len(failed)} of {len(futures)} workers failed in {run}, nothing printed for it: {failed[0]!r}")


def timeout_sweep():
    purchases = 300
    print(f"\n2. Lost network answers, {purchases} purchases by customers who pay again when told it failed")
    print("| on-timeout | answers lost | double-charged orders | orders paid | extra attempts | p50 s to paid | max s to paid |")
    print("|---|---:|---:|---:|---:|---:|---:|")
    for option in ["fail", "inquire", "reverse"]:
        payment_service(on_timeout=option)
        for lost in [0.01, 0.05]:
            conditions(lost=lost)
            results = []
            with concurrent.futures.ThreadPoolExecutor(max_workers=30) as pool:
                customers = [pool.submit(customer, results) for _ in range(purchases)]
            conditions()
            finished(customers, f"{option} at {lost:.0%}")
            doubles = sum(1 for order, _, _ in results if charged(order) > 1)
            paid = [secs for _, _, secs in results if secs is not None]
            extra = sum(a - 1 for _, a, _ in results if a > 1)
            paid.sort()
            print(f"| {option} | {lost:.0%} | {doubles} | {len(paid)} of {purchases} | {extra} "
                  f"| {paid[len(paid) // 2]:.1f} | {paid[-1]:.1f} |", flush=True)
    payment_service()


# ── 3. cdc (episode 6) ───────────────────────────────────────────────────

def charges_for(seconds, rate, stop):
    """Charges at about {rate}/s for {seconds} (or until stop is set), from a small pool; returns intent ids."""
    ids, lock = [], threading.Lock()

    def one():
        status, intent = api("POST", "/v1/payment-intents", {"amount": 500, "currency": "usd"})
        if status == 201:
            api("POST", f"/v1/payment-intents/{intent['id']}/transactions", {"type": "charge", "card": CARD})
            with lock:
                ids.append(intent["id"])

    submitted = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=50) as pool:
        end = time.time() + seconds
        while time.time() < end and not stop.is_set():
            tick = time.time()
            for _ in range(rate):
                submitted.append(pool.submit(one))
            time.sleep(max(0.0, 1 - (time.time() - tick)))
    finished(submitted, f"charging at {rate}/s")
    return ids


def sample_lag(stop, samples):
    while not stop.is_set():
        samples.append(slot_lag())
        time.sleep(0.5)


def history_complete(ids, within):
    deadline = time.time() + within
    pending = list(ids)
    while pending and time.time() < deadline:
        pending = [i for i in pending if api("GET", f"/v1/payment-intents/{i}/history")[0] != 200]
        if pending:
            time.sleep(1)
    return len(ids) - len(pending)


def cdc_sweep():
    print("\n3. The change stream: slot lag while charging for 20 s (WAL bytes not yet confirmed by Debezium)")
    print("| charges/s | p50 lag | max lag | histories complete 30 s later |")
    print("|---:|---:|---:|---:|")
    for rate in [25, 50, 100]:
        stop, samples = threading.Event(), []
        sampler = threading.Thread(target=sample_lag, args=(stop, samples))
        sampler.start()
        ids = charges_for(20, rate, threading.Event())
        stop.set()
        sampler.join()
        samples.sort()
        done = history_complete(ids[-50:], 30)
        print(f"| {rate} | {samples[len(samples) // 2] / 1024:.0f} KiB | {samples[-1] / 1024:.0f} KiB "
              f"| {done} of {min(50, len(ids))} sampled |", flush=True)

    print("\nKafka Connect stopped for 60 s while charging at 25/s, then started again")
    subprocess.run(COMPOSE + ["stop", "connect"], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    ids = charges_for(60, 25, threading.Event())
    retained = slot_lag()
    started = time.time()
    subprocess.run(COMPOSE + ["start", "connect"], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    while slot_lag() > 64 * 1024 and time.time() - started < 300:
        time.sleep(1)
    drained = time.time() - started
    done = history_complete(ids, 120)
    print("| payments while down | WAL retained | s from start to lag < 64 KiB | histories complete |")
    print("|---:|---:|---:|---:|")
    print(f"| {len(ids)} | {retained / 1024 / 1024:.1f} MiB | {drained:.0f} | {done} of {len(ids)} |", flush=True)


SWEEPS = {"latency": latency_sweep, "timeouts": timeout_sweep, "cdc": cdc_sweep}

if __name__ == "__main__":
    for name in (sys.argv[2:] or list(SWEEPS)):
        SWEEPS[name]()
