"""The news feed design's load runs (see measure.sh)."""
import concurrent.futures
import json
import os
import pathlib
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
COMPOSE = ["docker", "compose", "-f", str(ROOT / "system-designs/news-feed/compose.yaml"), "--profile", "app"]
GATEWAY = "http://127.0.0.1:8100"
OUT = pathlib.Path(sys.argv[1])
NODES = ["redis-1", "redis-2", "redis-3"]
SECONDS = 20


def call(method, path, user, body=None):
    """(status, body); any status, never an exception for 4xx/5xx. 0: no answer."""
    request = urllib.request.Request(GATEWAY + path, method=method,
                                     data=None if body is None else json.dumps(body).encode(),
                                     headers={"Content-Type": "application/json", "X-User-Id": user})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            text = response.read()
            return response.status, json.loads(text) if text else None
    except urllib.error.HTTPError as e:
        return e.code, None
    except (urllib.error.URLError, ConnectionError, TimeoutError):
        return 0, None


def must(method, path, user, body=None):
    status, answer = call(method, path, user, body)
    if status // 100 != 2:
        raise SystemExit(f"{method} {path} as {user} answered {status}")
    return answer


def at_once(work, inputs):
    with concurrent.futures.ThreadPoolExecutor(16) as threads:
        return list(threads.map(work, inputs))


def system(**options):
    """Every service with these options, recreated where they differ from what is running."""
    subprocess.run(COMPOSE + ["up", "-d"], env={**os.environ, **options}, check=True, stdout=subprocess.DEVNULL,
                   stderr=subprocess.DEVNULL)
    deadline = time.time() + 180
    # A feed alone proves little: an empty one is answered without the other two services.
    while not (call("GET", "/feed", "nobody")[0] == 200 and call("PUT", "/users/up/follow", "nobody")[0] == 204
               and call("POST", "/posts", "up", {"content": "ready?"})[0] == 201):
        if time.time() > deadline:
            raise SystemExit("the system did not come up")
        time.sleep(0.5)


def inside(container, *command):
    return subprocess.run(COMPOSE + ["exec", "-T", container, *command], check=True, capture_output=True, text=True).stdout


def table_reads():
    """Requests for posts by id that reached DynamoDB, as post-service counts them."""
    stats = json.loads(inside("redis-1", "wget", "-qO-", "http://post-service:8101/internal/stats"))
    return stats.get("BatchGetItem posts", {"requests": 0})["requests"]


def node_reads():
    counts = []
    for node in NODES:
        found = re.search(r"cmdstat_mget:calls=(\d+)", inside(node, "redis-cli", "info", "commandstats"))
        counts.append(int(found.group(1)) if found else 0)
    return counts


def k6(name, vus, seconds, **env):
    summary = OUT / f"{name}.json"
    args = ["k6", "run", "--quiet", "--summary-export", str(summary), "-e", f"VUS={vus}", "-e", f"DURATION={seconds}s",
            "-e", f"GATEWAY={GATEWAY}"]
    for key, value in env.items():
        args += ["-e", f"{key}={value}"]
    with open(OUT / f"{name}.log", "w") as log:                         # says why a request failed
        subprocess.run(args + [str(HERE / "feed.js")], check=True, stdout=log, stderr=subprocess.STDOUT)
    logs = subprocess.run(COMPOSE + ["logs", "--since", f"{seconds + 10}s"], capture_output=True, text=True).stdout
    (OUT / f"{name}.services.log").write_text("\n".join(l for l in logs.splitlines() if " WARN " in l or " ERROR " in l))
    metrics = json.loads(summary.read_text())["metrics"]
    failed = metrics.get("requests_failed", {}).get("count", 0)
    answered = metrics.get("http_req_duration{expected_response:true}", {})         # without the failed ones
    ms = lambda p: f"{answered[p]:.1f}" if failed < metrics["http_reqs"]["count"] else "–"
    return {"answered": metrics["http_reqs"]["count"] - failed, "failed": failed, "p50": ms("p(50)"), "p99": ms("p(99)")}


def sweeps():
    subprocess.run(["./gradlew", ":system-designs:news-feed:system-tests:measure", "-q"], cwd=ROOT, check=True,
                   stdout=subprocess.DEVNULL)
    for table in sorted((ROOT / "system-designs/news-feed/system-tests/build/measurements").glob("*.md")):
        print(f"\n## {table.stem}\n\n{table.read_text()}", flush=True)


def wait_for(what, done):
    deadline = time.time() + 120
    while not done():
        if time.time() > deadline:
            raise SystemExit(f"waited two minutes for {what}")
        time.sleep(0.5)


def pages():
    system()
    for follows in (10, 1_000):
        authors = [f"author-{i}" for i in range(follows)]
        reader = f"follows-{follows}-0"
        must("GET", "/feed", reader)                                    # active, so posts are copied to the feed
        at_once(lambda a: must("PUT", f"/users/{a}/follow", reader), authors)
        for _ in range(3 if follows == 10 else 1):
            at_once(lambda a: must("POST", "/posts", a, {"content": f"hello from {a}"}), authors)
        newest = must("POST", "/posts", authors[0], {"content": "the last one"})["postId"]
        wait_for("the copies", lambda: must("GET", "/feed?pageSize=1", reader)["items"][0]["postId"] == newest)
    print("\n## pages\n")
    print("| option | accounts followed | readers at once | pages/s | p50 ms | p99 ms | failed |")
    print("|---|---:|---:|---:|---:|---:|---:|")
    for option in ("on-read", "precomputed"):
        system(FEED_BUILD=option)
        for follows in (10, 1_000):                                     # both ways through the code, after a restart
            k6(f"warmup-{option}-{follows}", 4, 30, PREFIX=f"follows-{follows}-", READERS=1, PAGE=20)
        for follows in (10, 1_000):
            for vus in (1, 4, 16):
                r = k6(f"pages-{option}-{follows}-{vus}", vus, SECONDS, PREFIX=f"follows-{follows}-", READERS=1, PAGE=20)
                print(f"| {option} | {follows:,} | {vus} | {r['answered'] / SECONDS:.1f} | {r['p50']} | {r['p99']} | "
                      f"{r['failed']} |", flush=True)


def viral():
    system()
    readers = [f"viral-{i}" for i in range(500)]

    def ready(reader):
        must("GET", "/feed", reader)
        must("PUT", "/users/viral-author/follow", reader)

    at_once(ready, readers)
    newest = must("POST", "/posts", "viral-author", {"content": "did you see this?"})["postId"]
    wait_for("the copies", lambda: all(at_once(
        lambda r: [i["postId"] for i in must("GET", "/feed?pageSize=1", r)["items"]] == [newest], readers)))
    print("\n## viral\n")
    print("| option | reads/s | p50 ms | p99 ms | reads that reached DynamoDB | reads per cache node | busiest node | failed |")
    print("|---|---:|---:|---:|---:|---|---:|---:|")
    for option in ("none", "sharded", "redundant"):
        system(POSTS_CACHE=option)
        env = {"PREFIX": "viral-", "READERS": 500, "PAGE": 1}
        k6(f"warmup-{option}", 32, 30, **env)
        before, nodes = table_reads(), node_reads()
        r = k6(f"viral-{option}", 32, SECONDS, **env)
        spread = [b - a for a, b in zip(nodes, node_reads())]
        busiest = f"{max(spread) / sum(spread):.0%}" if sum(spread) else "–"
        print(f"| {option} | {r['answered'] / SECONDS:.0f} | {r['p50']} | {r['p99']} | {table_reads() - before:,} "
              f"| {' · '.join(f'{s:,}' for s in spread)} | {busiest} | {r['failed']} |", flush=True)


if __name__ == "__main__":
    chosen = sys.argv[2:] or ["sweeps", "pages", "viral"]
    loaded = set(chosen) - {"sweeps"}
    try:
        if loaded:
            os.environ["TRACE_SAMPLING"] = "0.01"                  # compose.yaml: a load run would fill Jaeger
        for name in chosen:
            {"sweeps": sweeps, "pages": pages, "viral": viral}[name]()
    finally:
        if loaded:                                                 # back to the defaults
            del os.environ["TRACE_SAMPLING"]
            system()
