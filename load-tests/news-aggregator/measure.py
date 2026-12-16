"""Drives measure.sh's sweeps against the compose system and prints Markdown tables (see measure.sh)."""
import json
import os
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
COMPOSE = ["docker", "compose", "-f", os.path.join(HERE, "../../system-designs/news-aggregator/compose.yaml"),
           "--profile", "app"]
GATEWAY = "http://localhost:8500"
REGION = "BENCH"
ARTICLES = 5000
VUS = [1, 8, 32, 64]

CONFIGS = [
    ("postgres, offset", {"FEED_CACHE": "none", "FEED_PAGINATION": "offset"}),
    ("postgres, keyset", {"FEED_CACHE": "none", "FEED_PAGINATION": "keyset"}),
    ("ttl cache (30 min)", {"FEED_CACHE": "ttl", "FEED_PAGINATION": "keyset", "FEED_TTL": "30m"}),
    # Expiring every 5 s: each expiry, every reader that misses loads the feed from Postgres (the stampede).
    ("ttl cache (5 s)", {"FEED_CACHE": "ttl", "FEED_PAGINATION": "keyset", "FEED_TTL": "5s"}),
    ("precomputed, primary", {"FEED_CACHE": "precomputed", "FEED_PAGINATION": "keyset", "FEED_REDIS_READS": "primary"}),
    ("precomputed, replicas", {"FEED_CACHE": "precomputed", "FEED_PAGINATION": "keyset",
                               "FEED_REDIS_READS": "replicas"}),
    ("precomputed, near-cache", {"FEED_CACHE": "precomputed", "FEED_PAGINATION": "keyset",
                                 "FEED_REDIS_READS": "near-cache"}),
]


def sh(args, env=None, check=True, inherit_feed=True):
    """Runs a command. inherit_feed=False drops FEED_* from this shell's environment, so compose's defaults apply."""
    base = os.environ if inherit_feed else {k: v for k, v in os.environ.items() if not k.startswith("FEED_")}
    return subprocess.run(args, env={**base, **(env or {})}, check=check, capture_output=True, text=True).stdout


def psql(sql, user="feed", db="feed"):
    return sh(COMPOSE + ["exec", "-T", "postgres", "psql", "-U", user, "-d", db, "-At", "-c", sql]).strip()


def redis(node, *args):
    return sh(COMPOSE + ["exec", "-T", node, "redis-cli", *args])


def seed():
    """5,000 articles in region BENCH, written straight into feed-service's read model (the pipeline isn't measured
    here), three to each second of publication time (as a batch shares one pubDate)."""
    if psql(f"SELECT count(*) FROM articles WHERE region = '{REGION}'") != str(ARTICLES):
        # Anything else than exactly the benchmark's articles (an interrupted seed) is replaced, in one transaction.
        psql(f"""
        BEGIN;
        DELETE FROM articles WHERE region = '{REGION}';
        INSERT INTO articles (id, publisher_id, region, category, title, summary, url, published_at, version, rev)
        SELECT gen_random_uuid(), 'bench-' || (i % 50), '{REGION}', 'world', 'Bench story ' || i, 'About story ' || i,
               'http://publishers:8504/p/bench/articles/' || i,
               date_trunc('second', now()) - make_interval(secs => i / 3), 1, nextval('article_rev')
        FROM generate_series(1, {ARTICLES}) AS i;
        COMMIT;""")
    # Statistics now, not when autovacuum gets to it: without them the planner sorts the whole table.
    psql("VACUUM ANALYZE articles")


def wait_ready():
    for _ in range(120):
        try:
            with urllib.request.urlopen(f"{GATEWAY}/feed?region={REGION}&limit=1", timeout=2) as r:
                if r.status == 200:
                    return
        except Exception:
            pass
        time.sleep(1)
    raise SystemExit("feed not ready through the gateway")


def explain_rows(sql):
    plan = json.loads(psql("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + sql))[0]["Plan"]
    # The scan under the Limit: every row it produced, skipped by OFFSET or not.
    node = plan
    while node.get("Plans"):
        node = node["Plans"][0]
    return (f"{int(node['Actual Rows'])} ({node['Node Type']})",
            plan.get("Shared Hit Blocks", 0) + plan.get("Shared Read Blocks", 0))


def depth():
    seed()
    print("\n### Rows read per page (page size 20, region of 5,000 articles)\n")
    print("| page | offset: rows read | offset: buffers | keyset: rows read | keyset: buffers |")
    print("|---:|---:|---:|---:|---:|")
    order = "ORDER BY published_at DESC, id DESC"
    for page in [1, 10, 100, 250]:
        offset = (page - 1) * 20
        o_rows, o_buf = explain_rows(f"SELECT * FROM articles WHERE region = '{REGION}' {order} LIMIT 20 OFFSET {offset}")
        if page == 1:
            k_rows, k_buf = explain_rows(f"SELECT * FROM articles WHERE region = '{REGION}' {order} LIMIT 20")
        else:
            at, aid = psql(f"SELECT published_at, id FROM articles WHERE region = '{REGION}' {order} "
                           f"LIMIT 1 OFFSET {offset - 1}").split("|")
            k_rows, k_buf = explain_rows(f"SELECT * FROM articles WHERE region = '{REGION}' "
                                         f"AND (published_at, id) < ('{at}', '{aid}') {order} LIMIT 20")
        print(f"| {page} | {o_rows} | {o_buf} | {k_rows} | {k_buf} |")


def redis_reads():
    out = {}
    for node in ["redis-primary", "redis-replica-1", "redis-replica-2"]:
        stats = redis(node, "info", "commandstats")
        calls = 0
        for line in stats.splitlines():
            if line.startswith(("cmdstat_zrange:", "cmdstat_hmget:")):
                calls += int(line.split("calls=")[1].split(",")[0])
        out[node] = calls
    return out


def feed_transactions():
    """Transactions committed in feed-service's database. Backends publish their counts when they go idle, at most
    about every 10 s (PostgreSQL 15+), so this waits 11 s first: every earlier query is counted, none is late."""
    time.sleep(11)
    return int(psql("SELECT xact_commit FROM pg_stat_database WHERE datname = 'feed'", user="postgres",
                    db="postgres"))


def reads(run):
    seed()
    print("\n### Feed reads (k6, 3 pages of 20 per iteration, 20 s per run; feed-service on 1 CPU)\n")
    print("| configuration | VUs | req/s | p50 ms | p99 ms | errors | Postgres queries | Redis reads (primary / r1 / r2) |")
    print("|---|---:|---:|---:|---:|---:|---:|---|")
    try:
        sweep(run)
    finally:
        try:
            # back to compose.yaml's defaults, whatever FEED_* this shell exports
            sh(COMPOSE + ["up", "-d", "--no-deps", "--force-recreate", "feed-service"], inherit_feed=False)
        except subprocess.CalledProcessError as e:     # don't hide the sweep's own error behind this one
            print(f"could not restore feed-service's defaults: {e}", file=sys.stderr)


def sweep(run):
    only = os.environ.get("ONLY", "")
    for name, env in CONFIGS:
        if only not in name:
            continue
        # Each configuration starts from a cold cache-aside copy: one left by the previous run would hide its loads.
        for key in redis("redis-primary", "--scan", "--pattern", "ttl:*").split():
            redis("redis-primary", "del", key)
        sh(COMPOSE + ["up", "-d", "--no-deps", "--force-recreate", "feed-service"], env=env)
        wait_ready()
        for vus in VUS:
            for node in ["redis-primary", "redis-replica-1", "redis-replica-2"]:
                redis(node, "config", "resetstat")
            commits = feed_transactions()
            summary = os.path.join(run, f"{name.replace(' ', '_').replace(',', '')}-{vus}.json")
            sh(["k6", "run", "-q", "-e", f"VUS={vus}", "-e", "DURATION=20s", "-e", f"SUMMARY={summary}",
                os.path.join(HERE, "feed.js")], check=False)
            queries = feed_transactions() - commits
            m = json.load(open(summary))["metrics"]
            d = m["http_req_duration"]["values"]
            per_node = redis_reads()
            print(f"| {name} | {vus} | {m['http_reqs']['values']['rate']:.0f} | {d['p(50)']:.1f} | {d['p(99)']:.1f} | "
                  f"{m['http_req_failed']['values']['passes']} | {queries} | "
                  f"{per_node['redis-primary']} / {per_node['redis-replica-1']} / {per_node['redis-replica-2']} |",
                  flush=True)


if __name__ == "__main__":
    run_dir = sys.argv[1]
    which = sys.argv[2:] or ["depth", "reads"]
    if "depth" in which:
        depth()
    if "reads" in which:
        reads(run_dir)
